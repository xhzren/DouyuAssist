package com.dsh.douyuassist.session;

import android.net.TrafficStats;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;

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
    private int failed;
    private int consecutiveFail;
    private long startedAt;
    private long lastSentAt;
    private long hourStart;
    private int sentThisHour;
    private long startTraffic = -1;
    private String nextText = "";
    private boolean awaiting = false;
    private String attemptText = "";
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
        sb.append("已发 ").append(sentOk).append(" · 失败 ").append(failed);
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
        sb.append(" · 已发 ").append(sentOk);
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
        novelIdx = 0;
        sentOk = 0;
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
            core.engine().setKeepAliveJs(true);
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
            cancelPending();
            awaiting = false;
            waitingLoad = false;
            state = STATE_PAUSED;
            message = "已暂停";
            if (core.engine() != null) core.engine().setKeepAliveJs(false);
            core.logs().add("任务已暂停");
            notifyChanged();
        }
    }

    public void resume() {
        if (task == null) return;
        if (core.engine() != null) core.engine().setKeepAliveJs(true);
        if (state == STATE_PAUSED) {
            state = STATE_WAITING;
            message = "继续…";
            notifyChanged();
            schedule(stepRunnable(), 300);
        } else if (state == STATE_BLOCKED) {
            if (!core.isLoggedIn()) {
                block(KIND_LOGIN, "登录已失效，请先扫码登录");
                return;
            }
            if (KIND_CAP.equals(blockKind)) {
                sentThisHour = 0;
                hourStart = System.currentTimeMillis();
            }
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
        cancelPending();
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
        if (core.engine() != null) core.engine().setKeepAliveJs(false);
        if (clearStats) {
            sentOk = 0;
            failed = 0;
            nextText = "";
            startedAt = 0;
        }
    }

    // ---------- engine events ----------

    public void onConsole(String msg) {
        if (msg == null) return;
        if (msg.contains("[DSH] sent")) {
            if (awaiting) {
                awaiting = false;
                succeed(attemptText);
            }
        } else if (msg.contains("[DSH] chatbox not found")) {
            if (awaiting) {
                awaiting = false;
                fail("找不到聊天框（房间未开播/已关闭？）");
            }
        }
    }

    public void onLoginChanged(boolean logged) {
        if (!logged) {
            if (task != null && isActive() && state != STATE_PAUSED) {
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
        if (waitRoom != null && waitRoom.length() > 0 && (url == null || !url.contains("/" + waitRoom))) return;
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
        if (!core.isLoggedIn()) {
            block(KIND_LOGIN, "登录已失效，请重新扫码登录");
            return;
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
                n.progressChunk++;
                core.novels().save();
                schedule(stepRunnable(), 200);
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
            state = STATE_PREPARING;
            message = "打开直播间 " + room;
            waitingLoad = true;
            waitRoom = room;
            notifyChanged();
            core.engine().loadUrl(roomUrl(room));
            schedule(stepRunnable(), 12000);
            return;
        }
        deliver(text, isJs);
    }

    private void deliver(final String text, final boolean isJs) {
        if (task == null) return;
        if (state == STATE_PAUSED || state == STATE_IDLE || state == STATE_DONE || state == STATE_BLOCKED) return;
        waitingLoad = false;
        state = STATE_RUNNING;
        attemptText = text;
        plannedIntervalMs = nextIntervalMs();
        sendStartedAt = System.currentTimeMillis();
        if (isJs) {
            message = "执行 JS";
            notifyChanged();
            core.engine().evalJs(text, new SendEngine.EvalCallback() {
                public void onResult(String r) {
                    String v = unquote(r);
                    core.logs().add("JS → " + clipV(v, 200));
                    if (v.startsWith("ERR:")) fail("JS 出错: " + clipV(v, 120));
                    else succeed(text);
                }
            });
            return;
        }
        message = "发送中…";
        notifyChanged();
        awaiting = true;
        sendTry(text, 0);
        schedule(new Runnable() {
            public void run() {
                if (awaiting) {
                    awaiting = false;
                    fail("发送超时未确认");
                }
            }
        }, Math.max(180000L, plannedIntervalMs + 120000L));
    }

    /** 通过 evaluateJavascript 的返回值确认：clicked / notready / notfound / ERR:xxx。页面未初始化或找不到聊天框就每 1.2s 再试，最多 30 次。 */
    private void sendTry(final String text, final int attempt) {
        if (!awaiting || task == null) return;
        if (state == STATE_PAUSED || state == STATE_IDLE || state == STATE_DONE || state == STATE_BLOCKED) return;
        sendStartedAt = System.currentTimeMillis();
        long verifyMs = (task != null && task.confirmSend) ? Math.max(5000L, plannedIntervalMs) : 0L;
        core.engine().sendDanmu(text, verifyMs, new SendEngine.SendCallback() {
            public void onResult(String r) {
                if (!awaiting) return;
                String v = unquote(r);
                if (v.startsWith("clicked")) {
                    awaiting = false;
                    succeed(text, true);
                } else if (v.startsWith("reconnect")) {
                    if (attempt < 30) {
                        core.logs().add("检测到弹幕断线提示，已点击「重新连接弹幕」，稍后重试发送");
                        h.postDelayed(new Runnable() {
                            public void run() { sendTry(text, attempt + 1); }
                        }, 3000);
                    } else {
                        awaiting = false;
                        fail("弹幕连接已断开，已多次点击重新连接仍未恢复");
                    }
                } else if (v.startsWith("reconnecting")) {
                    if (attempt < 30) {
                        h.postDelayed(new Runnable() {
                            public void run() { sendTry(text, attempt + 1); }
                        }, 1500);
                    } else {
                        awaiting = false;
                        fail("等待弹幕重新连接超时");
                    }
                } else if (v.startsWith("coolfix")) {
                    core.logs().add("发送按钮冷却状态卡住（页面剩余冷却 0 秒），已复位冷却，稍后重试");
                    if (attempt < 30) {
                        h.postDelayed(new Runnable() {
                            public void run() { sendTry(text, attempt + 1); }
                        }, 800);
                    } else {
                        awaiting = false;
                        fail("发送冷却状态复位失败（多次重试后仍未恢复）");
                    }
                } else if (v.startsWith("gray")) {
                    final String why = com.dsh.douyuassist.web.WebViewEngine.diagnoseGray(stateTail(v));
                    boolean transientCause = why.contains("冷却");
                    boolean connCause = why.contains("弹幕连接异常") || why.contains("弹幕连接已失效")
                            || why.contains("处理中");
                    String curUrl = core.engine().currentUrl();
                    if (transientCause && attempt < 10) {
                        core.logs().add("发送按钮灰色（" + why + "），稍后重试");
                        h.postDelayed(new Runnable() {
                            public void run() { sendTry(text, attempt + 1); }
                        }, 2500);
                    } else if (connCause && attempt < 30 && grayReloads < 2 && curUrl != null && curUrl.indexOf("douyu.com") >= 0) {
                        grayReloads++;
                        awaiting = false;
                        core.logs().add("弹幕连接异常（" + why + "），重新加载页面重连（第" + grayReloads + "次）");
                        state = STATE_PREPARING;
                        message = "重新加载直播间重连弹幕…";
                        waitingLoad = true;
                        waitRoom = "";
                        notifyChanged();
                        core.engine().loadUrl(curUrl);
                        schedule(stepRunnable(), 12000);
                    } else {
                        awaiting = false;
                        fail("无法发送：" + why);
                    }
                } else if (v.startsWith("unseen")) {
                    core.logs().add("未确认：确认时间（" + Math.round(plannedIntervalMs / 1000.0) + " 秒）内弹幕列表没出现，按间隔发送下一句");
                    awaiting = false;
                    succeed(text, false);
                } else if (v.startsWith("blocked")) {
                    awaiting = false;
                    fail("页面未受理发送（点击后输入框未清空） " + clipV(stateTail(v), 110));
                } else if (v.startsWith("notready")) {
                    if (attempt < 30) {
                        h.postDelayed(new Runnable() {
                            public void run() { sendTry(text, attempt + 1); }
                        }, 1200);
                    } else {
                        awaiting = false;
                        fail("页面尚未就绪（聊天模块未加载完成或弹幕连接未建立，请稍后再试）");
                    }
                } else if (v.contains("notfound") || v.length() == 0) {
                    if (attempt < 30) {
                        h.postDelayed(new Runnable() {
                            public void run() { sendTry(text, attempt + 1); }
                        }, 1200);
                    } else {
                        awaiting = false;
                        fail("找不到聊天框（房间未开播/已关闭？）");
                    }
                } else if (v.startsWith("ERR:")) {
                    awaiting = false;
                    fail("发送脚本出错: " + clipV(v, 100));
                } else {
                    if (attempt < 30) {
                        h.postDelayed(new Runnable() {
                            public void run() { sendTry(text, attempt + 1); }
                        }, 1200);
                    } else {
                        awaiting = false;
                        fail("发送脚本无响应");
                    }
                }
            }
        });
        h.postDelayed(new Runnable() {
            public void run() {
                if (awaiting) core.logs().add("提示：等待页面响应超过 30 秒（后台可能被系统挂起），切回 App 前台即可恢复");
            }
        }, 30000);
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
        sentOk++;
        sentThisHour++;
        lastSentAt = System.currentTimeMillis();
        core.logs().add((confirmed ? "已发送(" : "已发送未确认(") + sentOk + "): " + clipV(text, 40));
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
            finish("已发送 " + sentOk + " 句，任务完成");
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
        long ms = plannedIntervalMs - (System.currentTimeMillis() - sendStartedAt);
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
        finish("全书已发送完毕");
        return false;
    }

    private void finish(String msg) {
        cancelPending();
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
        cancelPending();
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
            core.logs().add("任务运行中，先暂停再试发");
            return;
        }
        if (!core.isLoggedIn()) {
            core.logs().add("试发：请先扫码登录");
            return;
        }
        final String text = core.novels().chunkAt(n, n.progressChunk);
        if (text == null || text.length() == 0) {
            core.logs().add("试发：没有下一句");
            return;
        }
        String room = n.room;
        if (room != null && room.length() > 0 && !isOnRoom(room)) {
            core.engine().loadUrl(roomUrl(room));
            core.logs().add("试发：先打开直播间 " + room);
            h.postDelayed(new Runnable() {
                public void run() {
                    trialSend(text);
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
        return u != null && u.contains("douyu.com/" + room);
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
