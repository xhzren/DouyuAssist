package com.dsh.douyuassist.session;

import android.net.TrafficStats;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;

import com.dsh.douyuassist.AppCore;
import com.dsh.douyuassist.novel.Novel;
import com.dsh.douyuassist.task.Task;
import com.dsh.douyuassist.web.SendEngine;

import org.json.JSONTokener;

import java.util.List;
import java.util.Locale;

/** The single active session: state machine, pacing, caps, retries and progress. */
public class SessionController {
    public static final int STATE_IDLE = 0;
    public static final int STATE_PREPARING = 1;
    public static final int STATE_RUNNING = 2;
    public static final int STATE_WAITING = 3;
    public static final int STATE_PAUSED = 4;
    public static final int STATE_BLOCKED = 5;
    public static final int STATE_DONE = 6;

    private static final String KIND_CAP = "cap";
    private static final String KIND_LOGIN = "login";

    private final AppCore core;
    private final Handler h = new Handler(Looper.getMainLooper());

    private int state = STATE_IDLE;
    private String message = "";
    private Task task;
    private int novelIdx = 0;
    private int sentOk;
    private int unconfirmed;
    private int failed;
    private int consecutiveFail;
    private long startedAt;
    private long lastSentAt;
    private long hourStart;
    private int sentThisHour;
    private long startTraffic = -1;
    private String nextText = "";
    private boolean awaiting = false;
    private long generation;
    private int loadFailures;
    private String blockKind = "";
    private boolean waitingLoad = false;
    private int grayReloads = 0;
    private long plannedIntervalMs = 30000;
    private long sendStartedAt = 0;
    private String waitRoom = "";
    private Runnable pendingRun;
    private Runnable hourTimer;

    public SessionController(AppCore core) {
        this.core = core;
    }

    // ---------- getters ----------

    public int state() { return state; }
    public String message() { return message == null ? "" : message; }
    public Task task() { return task; }
    public String nextText() { return nextText; }
    public int sentOk() { return sentOk; }
    public int failed() { return failed; }
    public long lastSentAt() { return lastSentAt; }

    public boolean isActive() {
        return state != STATE_IDLE && state != STATE_DONE;
    }

    public String stateLabel() {
        switch (state) {
            case STATE_PREPARING: return "准备中";
            case STATE_RUNNING: return "运行中";
            case STATE_WAITING: return "等待下一次";
            case STATE_PAUSED: return "已暂停";
            case STATE_BLOCKED: return "受阻";
            case STATE_DONE: return "已完成";
            default: return "空闲";
        }
    }

    public Novel currentNovel() {
        if (task == null || !Task.TYPE_NOVEL.equals(task.type)) return null;
        if (task.novelIds == null || novelIdx < 0 || novelIdx >= task.novelIds.size()) return null;
        return core.novels().get(task.novelIds.get(novelIdx));
    }

    public String statsText() {
        long dur = startedAt > 0 ? System.currentTimeMillis() - startedAt : 0;
        StringBuilder sb = new StringBuilder();
        sb.append("已处理 ").append(sentOk);
        if (unconfirmed > 0) sb.append("（其中未确认 ").append(unconfirmed).append("）");
        sb.append(" · 失败 ").append(failed);
        sb.append(" · ").append(fmtDuration(dur));
        long tr = trafficBytes();
        if (tr >= 0) sb.append(" · 流量 ").append(fmtBytes(tr));
        return sb.toString();
    }

    public String notificationText() {
        if (task == null) return "空闲";
        StringBuilder sb = new StringBuilder();
        sb.append(task.name == null || task.name.length() == 0 ? "任务" : task.name);
        sb.append(" · ").append(stateLabel());
        sb.append(" · 已处理 ").append(sentOk);
        if (unconfirmed > 0) sb.append(" · 未确认 ").append(unconfirmed);
        Novel n = currentNovel();
        if (n != null && n.chunkCount > 0) {
            sb.append(" (").append(n.progressChunk).append("/").append(n.chunkCount).append(")");
        }
        if (state == STATE_BLOCKED && message.length() > 0) sb.append(" · ").append(message);
        return sb.toString();
    }

    // ---------- control ----------

    public void start(Task t) {
        if (t == null) return;
        stopInternal(false);
        task = t;
        loadFailures = 0;
        novelIdx = 0;
        sentOk = unconfirmed = 0;
        failed = 0;
        consecutiveFail = 0;
        sentThisHour = 0;
        startedAt = System.currentTimeMillis();
        lastSentAt = 0;
        hourStart = startedAt;
        startTraffic = trafficNow();
        message = "";
        blockKind = "";
        nextText = "";
        awaiting = false;

        if (Task.TYPE_NOVEL.equals(t.type)) {
            if (t.novelIds == null || t.novelIds.isEmpty()) {
                block("novel", "任务没有选择小说");
                return;
            }
            if (Task.START_FROM_BEGIN.equals(t.startMode)) {
                for (String id : t.novelIds) {
                    Novel n = core.novels().get(id);
                    if (n != null) n.progressChunk = 0;
                }
                core.novels().save();
            }
        }
        if (!core.isLoggedIn()) {
            block(KIND_LOGIN, "未登录，请先扫码登录");
            return;
        }
        if (Task.TYPE_TEXT.equals(t.type) && (t.payload == null || t.payload.trim().length() == 0)) {
            block("content", "弹幕内容为空");
            return;
        }
        if (Task.TYPE_JS.equals(t.type) && (t.payload == null || t.payload.trim().length() == 0)) {
            block("content", "JS 内容为空");
            return;
        }
        boolean reloaded = false;
        if (core.engine() != null) {
            reloaded = core.engine().isMediaEnabled();
            core.engine().setMediaEnabled(false);
        }
        grayReloads = 0;
        state = STATE_PREPARING;
        message = "准备中…";
        waitingLoad = reloaded;
        waitRoom = t.room == null ? "" : t.room;
        notifyChanged();
        schedule(stepRunnable(), reloaded ? 12000 : 600);
    }

    public void startNovel(Novel n) {
        if (n == null) return;
        Task t = new Task();
        t.name = n.title;
        t.type = Task.TYPE_NOVEL;
        t.novelIds.add(n.id);
        t.room = n.room == null ? "" : n.room;
        t.intervalSec = n.intervalSec <= 0 ? 30 : n.intervalSec;
        t.jitterPct = n.jitterPct;
        t.hourlyCap = n.hourlyCap;
        t.endCondition = n.endCondition == null ? Task.END_BOOK : n.endCondition;
        t.count = n.endCount;
        t.startMode = n.startMode == null ? Task.START_PROGRESS : n.startMode;
        t.confirmSend = n.confirmSend;
        start(t);
    }

    public void pause() {
        if (state == STATE_PREPARING || state == STATE_RUNNING || state == STATE_WAITING) {
            boolean unknown = awaiting;
            invalidateAttempt();
            waitingLoad = false;
            state = STATE_PAUSED;
            message = unknown ? "本轮可能已发送，请核对后继续，继续会重试当前句" : "已暂停";
            core.logs().add("任务已暂停");
            notifyChanged();
        }
    }

    public void resume() {
        if (task == null) return;
        if (core.engine() == null || KIND_CAP.equals(blockKind)) return;
        if (!core.isLoggedIn()) {
            message = "请先登录，核对进度后继续";
            notifyChanged();
            return;
        }
        if (state == STATE_PAUSED) {
            state = STATE_WAITING;
            message = "继续…";
            notifyChanged();
            schedule(stepRunnable(), 300);
        } else if (state == STATE_BLOCKED) {
            grayReloads = 0;
            loadFailures = 0;
            blockKind = "";
            consecutiveFail = 0;
            state = STATE_WAITING;
            message = "继续…";
            notifyChanged();
            schedule(stepRunnable(), 300);
        }
    }

    public void stop() {
        boolean had = task != null;
        stopInternal(true);
        if (had) core.logs().add("任务已停止");
        notifyChanged();
    }

    private void stopInternal(boolean clearStats) {
        invalidateAttempt();
        if (hourTimer != null) {
            h.removeCallbacks(hourTimer);
            hourTimer = null;
        }
        awaiting = false;
        waitingLoad = false;
        waitRoom = "";
        state = STATE_IDLE;
        message = "";
        blockKind = "";
        task = null;
        if (clearStats) {
            sentOk = unconfirmed = 0;
            failed = 0;
            nextText = "";
            startedAt = 0;
        }
    }

    // ---------- engine events ----------

    private void invalidateAttempt() {
        generation++;
        cancelPending();
        if (core.engine() != null) core.engine().cancelPending();
        awaiting = false;
    }

    public void onRendererLost() {
        if (awaiting) unknownResult("渲染进程已停止");
        else if (state == STATE_PREPARING || state == STATE_WAITING) {
            block("renderer", "页面已关闭，请核对直播间后继续");
        } else invalidateAttempt();
    }

    public void onLoadError(String msg) {
        if (waitingLoad && state == STATE_PREPARING) {
            waitingLoad = false;
            fail("页面加载失败：" + clipV(msg, 90));
        }
    }

    private void unknownResult(String reason) {
        block("unknown", reason + "，结果未知。请核对进度，继续会重试当前句");
    }

    public void onLoginChanged(boolean logged) {
        if (!logged) {
            if (awaiting) unknownResult("登录中断");
            else if (task != null && (state == STATE_PREPARING || state == STATE_WAITING)) {
                block(KIND_LOGIN, "登录已失效，请重新扫码登录");
            }
        } else if (state == STATE_BLOCKED && KIND_LOGIN.equals(blockKind)) {
            blockKind = "";
            consecutiveFail = 0;
            state = STATE_WAITING;
            message = "已恢复登录，继续…";
            notifyChanged();
            schedule(stepRunnable(), 500);
        }
    }

    /** 页面加载完成事件：等直播间页真正加载好再发送，避免 __dshSend 还没注入。 */
    public void onPageFinished(String url) {
        if (state != STATE_PREPARING || !waitingLoad) return;
        if (!waitRoom.isEmpty() && !isOnRoom(waitRoom)) return;
        waitingLoad = false;
        cancelPending();
        schedule(stepRunnable(), 1200);
        core.logs().add("页面加载完成，准备发送");
    }

    // ---------- flow ----------

    private Runnable stepRunnable() {
        return new Runnable() { public void run() { step(); } };
    }

    private void schedule(Runnable r, long delayMs) {
        cancelPending();
        final Runnable inner = r;
        pendingRun = new Runnable() {
            public void run() {
                pendingRun = null;
                inner.run();
            }
        };
        h.postDelayed(pendingRun, delayMs);
    }

    private void cancelPending() {
        if (pendingRun != null) {
            h.removeCallbacks(pendingRun);
            pendingRun = null;
        }
    }

    private void step() {
        if (task == null) return;
        if (state == STATE_PAUSED || state == STATE_BLOCKED || state == STATE_IDLE || state == STATE_DONE) return;
        if (core.engine() == null) { block("renderer", "请打开应用并检查直播间"); return; }
        core.checkLogin();
        if (state == STATE_BLOCKED) return;
        if (!core.isLoggedIn()) {
            block(KIND_LOGIN, "登录已失效，请重新扫码登录");
            return;
        }

        if (System.currentTimeMillis() - hourStart >= 3600000L) {
            hourStart = System.currentTimeMillis();
            sentThisHour = 0;
        }
        boolean isJs = false;
        String text;
        String room;
        if (Task.TYPE_NOVEL.equals(task.type)) {
            Novel n = currentNovel();
            int guard = 0;
            while ((n == null || n.progressChunk >= n.chunkCount) && guard++ < 200) {
                if (!advanceNovel()) return;
                n = currentNovel();
            }
            if (n == null) {
                block("novel", "小说不存在或未选择");
                return;
            }
            text = core.novels().chunkAt(n, n.progressChunk);
            room = (n.room != null && n.room.length() > 0) ? n.room : task.room;
            if (text == null || text.length() == 0) {
                block("storage", "当前句为空，请检查小说索引");
                return;
            }
        } else if (Task.TYPE_JS.equals(task.type)) {
            text = task.payload;
            room = task.room;
            isJs = true;
        } else {
            text = task.payload;
            room = task.room;
        }
        if (text == null) text = "";
        nextText = isJs ? "（JS）" : text;

        if (room != null && room.length() > 0 && !isOnRoom(room)) {
            if (++loadFailures > 3) { block("room", "多次打开指定直播间失败"); return; }
            state = STATE_PREPARING;
            message = "打开直播间 " + room;
            waitingLoad = true;
            waitRoom = room;
            notifyChanged();
            core.engine().loadUrl(roomUrl(room));
            schedule(stepRunnable(), 12000);
            return;
        }
        loadFailures = 0;
        waitingLoad = false;
        waitRoom = room == null ? "" : room;
        plannedIntervalMs = nextIntervalMs();
        sendTry(text, isJs, 0);
    }

    private void sendTry(final String text, final boolean isJs, final int attempt) {
        final long token = ++generation;
        state = STATE_PREPARING;
        message = "检查页面响应";
        notifyChanged();
        core.engine().probe(new SendEngine.EvalCallback() {
            @Override public void onResult(String value) {
                if (token != generation || state != STATE_PREPARING) return;
                if (!waitRoom.isEmpty() && !isOnRoom(waitRoom)) {
                    block("room", "直播间已变化，请检查后继续");
                    return;
                }
                if (!"complete".equals(value) && !"interactive".equals(value)) {
                    reloadBeforeClick("页面未就绪或 8 秒无响应");
                    return;
                }
                state = STATE_RUNNING;
                message = isJs ? "执行 JS" : "发送中…";
                sendStartedAt = SystemClock.elapsedRealtime();
                awaiting = true;
                notifyChanged();
                if (isJs) {
                    core.engine().evalJs(text, new SendEngine.EvalCallback() {
                        @Override public void onResult(String result) {
                            if (token != generation || !awaiting) return;
                            awaiting = false;
                            if (result == null || unquote(result).startsWith("ERR:")) unknownResult("脚本无响应或出错");
                            else succeed(text);
                        }
                    });
                    return;
                }
                long verifyMs = task.confirmSend ? Math.max(5000L, plannedIntervalMs) : 0L;
                core.engine().sendDanmu(text, verifyMs, new SendEngine.SendCallback() {
                    @Override public void onResult(String result) {
                        if (token != generation || !awaiting) return;
                        awaiting = false;
                        handleResult(text, attempt, unquote(result));
                    }
                });
            }
        });
    }

    private void reloadBeforeClick(String reason) {
        String url = core.engine().currentUrl();
        if (grayReloads >= 2 || url == null || !url.startsWith("https://www.douyu.com/")) {
            block("renderer", reason + "，请回到前台检查直播间");
            return;
        }
        grayReloads++;
        state = STATE_PREPARING;
        waitingLoad = true;
        message = reason + "，点击前重载 " + grayReloads + "/2";
        core.logs().add(message);
        notifyChanged();
        schedule(stepRunnable(), 25000);
        core.engine().loadUrl(url);
    }

    private void handleResult(final String text, final int attempt, String v) {
        if ("clicked".equals(v) || "unchecked".equals(v) || "cleared".equals(v)) {
            if ("cleared".equals(v)) core.logs().add("输入框已清空，页面状态正常，未确认送达，不重发");
            succeed(text, "clicked".equals(v));
            return;
        }
        long delay = 1200;
        if ("gray".equals(v) || v.startsWith("gray|")) {
            String why = com.dsh.douyuassist.web.WebViewEngine.diagnoseGray(stateTail(v));
            if (why.contains("禁言") || why.contains("未登录") || why.contains("验证手机号")
                    || why.contains("账号状态") || why.contains("粉丝专场") || why.contains("信用分")) {
                block("send", why); return;
            }
            if (why.contains("冷却") && attempt < 10) delay = 2500;
            else if (why.contains("弹幕连接异常") || why.contains("弹幕连接已失效") || why.contains("处理中")) {
                reloadBeforeClick(why); return;
            } else { fail("无法发送：" + why); return; }
        } else if ("reconnecting".equals(v)) delay = 1500;
        else if ("reconnect".equals(v)) delay = 3000;
        else if (!"notfound".equals(v) && !"notready".equals(v)) {
            unknownResult("unseen".equals(v) ? "列表未匹配" : "未取得有效的页面返回值");
            return;
        }
        if (attempt >= 30) { reloadBeforeClick("聊天模块未就绪"); return; }
        state = STATE_PREPARING;
        message = "等待页面就绪（" + clipV(v, 32) + "）";
        notifyChanged();
        schedule(new Runnable() {
            @Override public void run() { sendTry(text, false, attempt + 1); }
        }, delay);
    }

    private void succeed(String text) {
        succeed(text, true);
    }

    private void succeed(String text, boolean confirmed) {
        if (task == null) return;
        awaiting = false;
        consecutiveFail = 0;
        grayReloads = 0;
        if (Task.TYPE_NOVEL.equals(task.type)) {
            Novel n = currentNovel();
            if (n != null) {
                n.progressChunk = Math.min(n.progressChunk + 1, n.chunkCount);
                n.lastSentAt = System.currentTimeMillis();
                core.novels().save();
            }
        }
        if (!confirmed) unconfirmed++;
        sentOk++;
        sentThisHour++;
        lastSentAt = System.currentTimeMillis();
        core.logs().add((confirmed ? "已发送(" : "已处理未确认(") + sentOk + "): " + clipV(text, 40));
        if (state == STATE_PAUSED || state == STATE_BLOCKED || state == STATE_IDLE || state == STATE_DONE) {
            notifyChanged();
            return;
        }
        afterSend();
    }

    private void fail(String reason) {
        consecutiveFail++;
        failed++;
        core.logs().add("发送失败: " + reason);
        if (state == STATE_PAUSED || state == STATE_BLOCKED || state == STATE_IDLE || state == STATE_DONE) {
            notifyChanged();
            return;
        }
        if (consecutiveFail >= 3) {
            block("send", reason);
            return;
        }
        state = STATE_WAITING;
        message = "重试中（" + reason + "）";
        notifyChanged();
        schedule(stepRunnable(), 3000L * consecutiveFail + 2000L);
    }

    private void afterSend() {
        if (task == null) return;
        if (Task.END_COUNT.equals(task.endCondition) && task.count > 0 && sentOk >= task.count) {
            finish("已处理 " + sentOk + " 句，任务完成");
            return;
        }
        if (task.hourlyCap > 0 && sentThisHour >= task.hourlyCap) {
            long wait = hourStart + 3600000L - System.currentTimeMillis();
            if (wait < 1000) wait = 1000;
            state = STATE_BLOCKED;
            blockKind = KIND_CAP;
            message = "已达每小时上限 " + task.hourlyCap + " 句，稍后自动继续";
            core.logs().add(message);
            notifyChanged();
            if (hourTimer != null) h.removeCallbacks(hourTimer);
            hourTimer = new Runnable() {
                public void run() {
                    hourTimer = null;
                    if (task == null || state != STATE_BLOCKED) return;
                    if (!KIND_CAP.equals(blockKind)) return;
                    sentThisHour = 0;
                    hourStart = System.currentTimeMillis();
                    blockKind = "";
                    state = STATE_WAITING;
                    message = "继续…";
                    notifyChanged();
                    step();
                }
            };
            h.postDelayed(hourTimer, wait);
            return;
        }
        long ms = plannedIntervalMs - (SystemClock.elapsedRealtime() - sendStartedAt);
        if (ms < 500) ms = 500;
        state = STATE_WAITING;
        message = "下一次 " + Math.round(ms / 1000.0) + " 秒后";
        notifyChanged();
        schedule(stepRunnable(), ms);
    }

    private long nextIntervalMs() {
        long base = Math.max(5, task.intervalSec) * 1000L;
        int j = Math.max(0, Math.min(90, task.jitterPct));
        double f = 1.0;
        if (j > 0) f = 1.0 + (Math.random() * 2 - 1) * (j / 100.0);
        return Math.max(3000L, Math.round(base * f));
    }

    private boolean advanceNovel() {
        if (task == null) return false;
        List<String> ids = task.novelIds;
        int next = novelIdx + 1;
        while (next < ids.size()) {
            Novel n = core.novels().get(ids.get(next));
            if (n != null && n.chunkCount > 0) {
                novelIdx = next;
                return true;
            }
            next++;
        }
        if (Task.END_LOOP.equals(task.endCondition)) {
            for (String id : ids) {
                Novel n = core.novels().get(id);
                if (n != null) n.progressChunk = 0;
            }
            core.novels().save();
            novelIdx = 0;
            return ids.size() > 0;
        }
        finish("全书已处理完毕");
        return false;
    }

    private void finish(String msg) {
        invalidateAttempt();
        if (hourTimer != null) {
            h.removeCallbacks(hourTimer);
            hourTimer = null;
        }
        awaiting = false;
        waitingLoad = false;
        waitRoom = "";
        state = STATE_DONE;
        message = msg;
        blockKind = "";
        core.logs().add(msg);
        notifyChanged();
    }

    private void block(String kind, String reason) {
        invalidateAttempt();
        if (hourTimer != null) {
            h.removeCallbacks(hourTimer);
            hourTimer = null;
        }
        awaiting = false;
        waitingLoad = false;
        waitRoom = "";
        state = STATE_BLOCKED;
        blockKind = kind == null ? "" : kind;
        message = reason == null ? "" : reason;
        core.logs().add("已暂停: " + message);
        notifyChanged();
    }

    // ---------- one-shot trial send ----------

    public void trySendNext(Novel n) {
        if (n == null) return;
        if (isActive()) {
            core.logs().add("请先停止任务再试发");
            return;
        }
        if (!core.isLoggedIn()) {
            core.logs().add("试发：请先扫码登录");
            return;
        }
        invalidateAttempt();
        final String text = core.novels().chunkAt(n, n.progressChunk);
        if (text == null || text.length() == 0) {
            core.logs().add("试发：没有下一句");
            return;
        }
        String room = n.room;
        if (room != null && room.length() > 0 && !isOnRoom(room)) {
            core.engine().loadUrl(roomUrl(room));
            core.logs().add("试发：先打开直播间 " + room);
            schedule(new Runnable() {
                @Override public void run() {
                    if (!isActive() && isOnRoom(room)) trialSend(text);
                }
            }, 6500);
        } else {
            trialSend(text);
        }
    }

    private void trialSend(final String text) {
        core.engine().sendDanmu(text, 5000L, new SendEngine.SendCallback() {
            public void onResult(String r) {
                core.logs().add("试发结果: " + clipV(unquote(r), 60));
            }
        });
        core.logs().add("试发: " + clipV(text, 40));
    }

    // ---------- helpers ----------

    private void notifyChanged() {
        core.fireSessionChanged();
    }

    private boolean isOnRoom(String room) {
        if (core.engine() == null) return false;
        String u = core.engine().currentUrl();
        if (u == null) return false;
        try {
            java.net.URI uri = java.net.URI.create(u);
            String host = uri.getHost();
            return ("www.douyu.com".equals(host) || "douyu.com".equals(host))
                    && (("/" + room).equals(uri.getPath()) || ("/" + room + "/").equals(uri.getPath()));
        } catch (IllegalArgumentException ignored) { return false; }
    }

    private static String roomUrl(String room) {
        return "https://www.douyu.com/" + room;
    }

    private long trafficNow() {
        long rx = TrafficStats.getUidRxBytes(Process.myUid());
        long tx = TrafficStats.getUidTxBytes(Process.myUid());
        if (rx == TrafficStats.UNSUPPORTED || tx == TrafficStats.UNSUPPORTED) return -1;
        return rx + tx;
    }

    public long trafficBytes() {
        long now = trafficNow();
        if (now < 0 || startTraffic < 0) return -1;
        long d = now - startTraffic;
        return d < 0 ? 0 : d;
    }

    public static String fmtDuration(long ms) {
        long s = Math.max(0, ms / 1000);
        long m = s / 60;
        long hh = m / 60;
        if (hh > 0) return hh + ":" + String.format(Locale.US, "%02d:%02d", m % 60, s % 60);
        return String.format(Locale.US, "%02d:%02d", m, s % 60);
    }

    public static String fmtBytes(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format(Locale.US, "%.1f KB", b / 1024.0);
        return String.format(Locale.US, "%.2f MB", b / 1024.0 / 1024.0);
    }

    private static String clipV(String s, int n) {
        if (s == null) return "";
        s = s.replace('\n', ' ');
        return s.length() <= n ? s : s.substring(0, n) + "…";
    }

    private static String unquote(String v) {
        if (v == null || v.equals("null")) return "";
        if (v.startsWith("\"")) {
            try {
                Object o = new JSONTokener(v).nextValue();
                if (o instanceof String) return (String) o;
            } catch (Exception ignored) {}
        }
        return v;
    }

    private static String stateTail(String v) {
        if (v == null) return "";
        int i = v.indexOf('|');
        return i >= 0 ? v.substring(i + 1) : "";
    }
}
