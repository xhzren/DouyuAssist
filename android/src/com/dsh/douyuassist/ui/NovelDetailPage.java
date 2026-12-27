package com.dsh.douyuassist.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.dsh.douyuassist.AppCore;
import com.dsh.douyuassist.novel.Chunker;
import com.dsh.douyuassist.novel.Novel;
import com.dsh.douyuassist.session.SessionController;
import com.dsh.douyuassist.task.Task;

/** One novel: progress, room binding, rules, chapters, start/try/dry-run. */
public class NovelDetailPage {
    private final Host host;
    private final Context ctx;
    private final AppCore core;
    private final Theme t;
    private final String novelId;

    private View root;
    private LinearLayout body;
    private TextView previewText;

    public NovelDetailPage(Host host, String novelId) {
        this.host = host;
        this.ctx = host.ctx();
        this.core = host.core();
        this.t = Theme.of(ctx);
        this.novelId = novelId;
    }

    private int d(float v) { return Ui.dp(ctx, v); }

    public View root() {
        if (root != null) return root;
        ScrollView sc = new ScrollView(ctx);
        sc.setBackgroundColor(t.bg);
        sc.setFillViewport(true);
        body = Ui.col(ctx);
        body.setPadding(d(16), d(10), d(16), d(28));
        sc.addView(body);
        root = sc;
        refresh();
        return root;
    }

    public void refresh() {
        if (body == null) return;
        body.removeAllViews();
        final Novel n = core.novels().get(novelId);
        if (n == null) {
            body.addView(Ui.text(ctx, "小说不存在或已删除", 15, t.sub, false));
            return;
        }

        LinearLayout backRow = Ui.row(ctx);
        TextView back = Ui.smallButton(ctx, t, "← 返回", false);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { host.popPage(); }
        });
        backRow.addView(back);
        body.addView(backRow);
        body.addView(Ui.space(ctx, 8));

        body.addView(Ui.text(ctx, n.title == null || n.title.length() == 0 ? "未命名" : n.title, 20, t.text, true));
        body.addView(Ui.space(ctx, 6));

        // ---- progress card ----
        LinearLayout pc = Ui.card(ctx, t);
        String ch = n.chapterOfProgress();
        if (ch != null && ch.length() > 0) {
            pc.addView(Ui.text(ctx, Ui.clip(ch, 40), 14, t.sub, false));
            pc.addView(Ui.space(ctx, 4));
        }
        ProgressBar bar = Ui.bar(ctx, t);
        bar.setMax(100);
        bar.setProgress(n.percent());
        pc.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(10)));
        pc.addView(Ui.space(ctx, 6));
        pc.addView(Ui.text(ctx, "进度 " + n.progressChunk + "/" + n.chunkCount + " 句 · "
                + n.percent() + "% · 约 " + n.charLength + " 字", 13, t.sub, false));
        String next = core.novels().chunkAt(n, n.progressChunk);
        if (next != null && next.length() > 0) {
            TextView nt = Ui.text(ctx, "下一句：" + next, 14, t.text, false);
            nt.setPadding(0, d(6), 0, 0);
            pc.addView(nt);
        }
        pc.addView(Ui.space(ctx, 10));

        final SessionController s = core.session();
        LinearLayout br = Ui.row(ctx);
        boolean onThis = s.task() != null && s.isActive()
                && n.id.equals(s.task().novelIds.isEmpty() ? "" : s.task().novelIds.get(0));
        String startLabel;
        if (onThis) {
            int st = s.state();
            startLabel = (st == SessionController.STATE_PAUSED || st == SessionController.STATE_BLOCKED) ? "继续" : "暂停";
        } else {
            startLabel = "开始";
        }
        TextView start = Ui.smallButton(ctx, t, startLabel, true);
        start.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { toggleStart(n); }
        });
        br.addView(start, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView trial = Ui.smallButton(ctx, t, "试发", false);
        trial.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                core.session().trySendNext(n);
                host.toast("已试发下一句");
            }
        });
        br.addView(trial, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margin(trial, ctx, 6, 0, 0, 0);
        TextView dry = Ui.smallButton(ctx, t, "空跑", false);
        dry.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { dryRun(n); }
        });
        br.addView(dry, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margin(dry, ctx, 6, 0, 0, 0);
        pc.addView(br);
        pc.addView(Ui.space(ctx, 6));
        LinearLayout br2 = Ui.row(ctx);
        TextView reset = Ui.smallButton(ctx, t, "重置进度", false);
        reset.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                new AlertDialog.Builder(ctx).setMessage("把进度重置为第 0 句？")
                        .setPositiveButton("重置", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                core.novels().resetProgress(n);
                                refresh();
                                host.refreshPages();
                            }
                        }).setNegativeButton("取消", null).show();
            }
        });
        br2.addView(reset, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView del = Ui.smallButton(ctx, t, "删除小说", false);
        del.setTextColor(t.danger);
        del.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                new AlertDialog.Builder(ctx)
                        .setMessage("删除《" + n.title + "》？文件与进度都会删除。")
                        .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                core.novels().delete(n);
                                host.popPage();
                                host.refreshPages();
                            }
                        }).setNegativeButton("取消", null).show();
            }
        });
        br2.addView(del, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margin(del, ctx, 6, 0, 0, 0);
        pc.addView(br2);
        body.addView(pc);
        body.addView(Ui.space(ctx, 12));

        // ---- room card ----
        LinearLayout rc = Ui.card(ctx, t);
        rc.addView(Ui.section(ctx, t, "绑定直播间"));
        rc.addView(Ui.space(ctx, 6));
        LinearLayout rr = Ui.row(ctx);
        final EditText roomE = Ui.input(ctx, t, "直播间号");
        roomE.setInputType(InputType.TYPE_CLASS_NUMBER);
        roomE.setSingleLine(true);
        roomE.setText(n.room == null ? "" : n.room);
        rr.addView(roomE, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView saveRoom = Ui.smallButton(ctx, t, "保存", true);
        saveRoom.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String r = roomE.getText().toString().trim();
                n.room = r;
                core.novels().save();
                host.toast(r.length() == 0 ? "已解绑房间" : "已绑定房间 " + r);
                host.refreshPages();
            }
        });
        rr.addView(saveRoom);
        Ui.margin(saveRoom, ctx, 6, 0, 0, 0);
        rc.addView(rr);
        rc.addView(Ui.text(ctx, "本小说发送时使用的房间（任务里留空时生效）。", 12, t.sub, false));
        body.addView(rc);
        body.addView(Ui.space(ctx, 12));

        // ---- rule card ----
        LinearLayout ruc = Ui.card(ctx, t);
        ruc.addView(Ui.section(ctx, t, "切句规则"));
        ruc.addView(Ui.text(ctx, "超长时在上限内的最后一个断句标点处分段，允许短于最少字数。", 12, t.sub, false));
        ruc.addView(Ui.space(ctx, 6));
        LinearLayout nr = Ui.row(ctx);
        LinearLayout c1 = Ui.col(ctx);
        c1.addView(Ui.text(ctx, "最少字数（1–50）", 12, t.sub, false));
        final EditText minE = Ui.input(ctx, t, "");
        minE.setInputType(InputType.TYPE_CLASS_NUMBER);
        minE.setText(String.valueOf(n.minLen));
        c1.addView(minE);
        nr.addView(c1, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout c2 = Ui.col(ctx);
        c2.addView(Ui.text(ctx, "最多字数（1–50）", 12, t.sub, false));
        final EditText maxE = Ui.input(ctx, t, "");
        maxE.setInputType(InputType.TYPE_CLASS_NUMBER);
        maxE.setText(String.valueOf(n.maxLen));
        c2.addView(maxE);
        nr.addView(c2, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margin(c2, ctx, 8, 0, 0, 0);
        ruc.addView(nr);
        ruc.addView(Ui.space(ctx, 6));

        ruc.addView(Ui.text(ctx, "断句标点（可修改，留空=不按标点断句）", 12, t.sub, false));
        final EditText punctE = Ui.input(ctx, t, "。！？!?；;，,、…：:");
        punctE.setSingleLine(true);
        punctE.setInputType(InputType.TYPE_CLASS_TEXT);
        punctE.setText(n.punct == null ? Chunker.PUNCT : n.punct);
        ruc.addView(punctE);
        ruc.addView(Ui.space(ctx, 6));

        final CheckBox keepCb = new CheckBox(ctx);
        keepCb.setText("保留标点（关闭后用空格代替标点，连续空格合并）");
        keepCb.setTextColor(t.text);
        keepCb.setTextSize(13);
        keepCb.setChecked(n.keepPunct);
        ruc.addView(keepCb);
        final CheckBox skipCb = new CheckBox(ctx);
        skipCb.setText("跳过章节标题行（第 X 章 …）");
        skipCb.setTextColor(t.text);
        skipCb.setTextSize(13);
        skipCb.setChecked(n.skipTitles);
        ruc.addView(skipCb);
        ruc.addView(Ui.space(ctx, 8));

        TextView apply = Ui.smallButton(ctx, t, "保存并重切", true);
        apply.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Chunker.Rule r = n.rule();
                r.minLen = clamp(parse(minE, 5), 1, 50);
                r.maxLen = clamp(parse(maxE, 20), 1, 50);
                if (r.maxLen < r.minLen) r.minLen = r.maxLen;
                r.keepPunct = keepCb.isChecked();
                r.skipTitles = skipCb.isChecked();
                String p = punctE.getText() == null ? "" : punctE.getText().toString().trim();
                r.punct = p;
                n.setRule(r);
                core.novels().rechunk(n);
                host.toast("已重切 " + n.chunkCount + " 句，请核对下一句");
                refresh();
                host.refreshPages();
            }
        });
        ruc.addView(apply);
        ruc.addView(Ui.space(ctx, 6));
        previewText = Ui.text(ctx, "", 13, t.sub, false);
        ruc.addView(previewText);
        body.addView(ruc);
        body.addView(Ui.space(ctx, 12));

        // ---- send settings card ----
        LinearLayout ssc = Ui.card(ctx, t);
        ssc.addView(Ui.section(ctx, t, "发送设置"));
        ssc.addView(Ui.space(ctx, 6));
        LinearLayout sr = Ui.row(ctx);
        final EditText intE = numInput(sr, "间隔秒", n.intervalSec <= 0 ? 30 : n.intervalSec);
        final EditText jitE = numInput(sr, "抖动%", n.jitterPct);
        final EditText capE = numInput(sr, "每小时上限", n.hourlyCap);
        ssc.addView(sr);
        ssc.addView(Ui.space(ctx, 6));

        ssc.addView(Ui.text(ctx, "结束条件", 12, t.sub, false));
        final String[] endVals = new String[]{Task.END_BOOK, Task.END_COUNT, Task.END_LOOP};
        int initEnd = 0;
        for (int i = 0; i < endVals.length; i++) if (endVals[i].equals(n.endCondition)) initEnd = i;
        final Chips endChips = chips(new String[]{"全书完成", "发 N 句", "一直轮"}, initEnd);
        final LinearLayout countRow = Ui.row(ctx);
        countRow.addView(Ui.text(ctx, "N =", 12, t.sub, false));
        final EditText countE = Ui.input(ctx, t, "句数");
        countE.setInputType(InputType.TYPE_CLASS_NUMBER);
        countE.setSingleLine(true);
        countE.setText(String.valueOf(n.endCount <= 0 ? 100 : n.endCount));
        countRow.addView(countE, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        countRow.setVisibility(initEnd == 1 ? View.VISIBLE : View.GONE);
        wireChips(endChips, new Runnable() {
            public void run() {
                countRow.setVisibility(endChips.sel == 1 ? View.VISIBLE : View.GONE);
            }
        });
        ssc.addView(endChips.row);
        ssc.addView(Ui.space(ctx, 4));
        ssc.addView(countRow);
        ssc.addView(Ui.space(ctx, 6));

        ssc.addView(Ui.text(ctx, "起始位置", 12, t.sub, false));
        final String[] startVals = new String[]{Task.START_PROGRESS, Task.START_FROM_BEGIN};
        int initStart = 0;
        for (int i = 0; i < startVals.length; i++) if (startVals[i].equals(n.startMode)) initStart = i;
        final Chips startChips = chips(new String[]{"当前进度", "从头开始"}, initStart);
        ssc.addView(startChips.row);
        ssc.addView(Ui.space(ctx, 8));

        final CheckBox confirmCb = new CheckBox(ctx);
        confirmCb.setText("确认发送（查弹幕列表是否出现；确认时间=发送间隔）");
        confirmCb.setTextColor(t.text);
        confirmCb.setTextSize(13);
        confirmCb.setChecked(n.confirmSend);
        ssc.addView(confirmCb);
        ssc.addView(Ui.space(ctx, 6));

        TextView saveSet = Ui.smallButton(ctx, t, "保存发送设置", true);
        saveSet.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                n.intervalSec = clamp(parse(intE, 30), 5, 3600);
                n.jitterPct = clamp(parse(jitE, 20), 0, 90);
                n.hourlyCap = clamp(parse(capE, 0), 0, 1000);
                n.endCondition = endVals[Math.max(0, Math.min(2, endChips.sel))];
                n.endCount = clamp(parse(countE, 100), 1, 1000000);
                n.startMode = startVals[Math.max(0, Math.min(1, startChips.sel))];
                n.confirmSend = confirmCb.isChecked();
                core.novels().save();
                host.toast("已保存发送设置");
                host.refreshPages();
            }
        });
        ssc.addView(saveSet);
        ssc.addView(Ui.space(ctx, 4));
        ssc.addView(Ui.text(ctx, "在本页点「开始」时按这些设置发送；任务页里单独配置的任务不受影响。", 12, t.sub, false));
        body.addView(ssc);
        body.addView(Ui.space(ctx, 12));

        // ---- chapters card ----
        LinearLayout cc = Ui.card(ctx, t);
        cc.addView(Ui.section(ctx, t, "章节跳转"));
        cc.addView(Ui.space(ctx, 6));
        int count = n.chapterChunks.size();
        if (count == 0) {
            cc.addView(Ui.text(ctx, "未检测到章节标题。", 13, t.sub, false));
        } else {
            int limit = Math.min(count, 30);
            for (int i = 0; i < limit; i++) {
                final int cidx = i;
                final int startChunk = n.chapterChunks.get(i);
                String title = i < n.chapterTitles.size() ? n.chapterTitles.get(i) : "";
                TextView row = Ui.smallButton(ctx, t,
                        "第 " + (i + 1) + " 章 " + Ui.clip(title, 18) + "（第 " + (startChunk + 1) + " 句）", false);
                row.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
                row.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        core.novels().jumpTo(n, startChunk);
                        host.toast("已跳到第 " + (startChunk + 1) + " 句");
                        refresh();
                        host.refreshPages();
                    }
                });
                cc.addView(row, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                Ui.margin(row, ctx, 0, 3, 0, 0);
            }
            if (count > limit) {
                cc.addView(Ui.text(ctx, "共 " + count + " 章，仅列出前 " + limit + " 章。", 12, t.sub, false));
            }
        }
        body.addView(cc);

        previewText.setText(previewTextOf(n));
    }

    private String previewTextOf(Novel n) {
        StringBuilder sb = new StringBuilder("切句预览（当前进度附近 5 句）：\n");
        int start = Math.max(0, n.progressChunk - 1);
        int shown = 0;
        for (int i = start; i < n.chunkCount && shown < 5; i++) {
            String s = core.novels().chunkAt(n, i);
            if (s == null) continue;
            sb.append(i + 1).append(". ").append(s).append("\n");
            shown++;
        }
        if (shown == 0) sb.append("（暂无）");
        return sb.toString();
    }

    private void toggleStart(final Novel n) {
        final SessionController s = core.session();
        if (s.task() != null && s.isActive()
                && !s.task().novelIds.isEmpty()
                && !s.task().novelIds.get(0).equals(n.id)) {
            host.toast("当前运行的是别的任务");
            return;
        }
        if (s.task() != null && s.isActive()) {
            int st = s.state();
            if (st == SessionController.STATE_PAUSED || st == SessionController.STATE_BLOCKED) s.resume();
            else s.pause();
            refresh();
            return;
        }
        if (n.room == null || n.room.length() == 0) {
            host.toast("先绑定直播间");
            return;
        }
        s.startNovel(n);
        refresh();
    }

    private void dryRun(Novel n) {
        if (core.session().isActive()) {
            host.toast("任务运行中，先暂停或停止");
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("接下来 5 句（不会发送、不改进度）：\n\n");
        for (int i = 0; i < 5; i++) {
            int idx = n.progressChunk + i;
            if (idx >= n.chunkCount) break;
            String s2 = core.novels().chunkAt(n, idx);
            if (s2 == null) continue;
            sb.append(idx + 1).append(". ").append(s2).append("\n");
        }
        new AlertDialog.Builder(ctx).setTitle("空跑预览")
                .setMessage(sb.toString())
                .setPositiveButton("好", null)
                .show();
    }

    private static int parse(EditText e, int def) {
        try {
            String s = e.getText() == null ? "" : e.getText().toString().trim();
            if (s.length() == 0) return def;
            return Integer.parseInt(s);
        } catch (Exception ex) {
            return def;
        }
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static class Chips {
        final LinearLayout row;
        final TextView[] vs;
        int sel;

        Chips(LinearLayout row, TextView[] vs, int sel) {
            this.row = row;
            this.vs = vs;
            this.sel = sel;
        }
    }

    private Chips chips(String[] labels, int init) {
        LinearLayout row = Ui.row(ctx);
        final TextView[] vs = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            TextView tv = Ui.smallButton(ctx, t, labels[i], i == init);
            vs[i] = tv;
            boolean on = i == init;
            tv.setBackground(Ui.round(ctx, on ? t.accent : t.surfaceAlt, 12));
            tv.setTextColor(on ? t.onAccent : t.text);
            row.addView(tv, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
            if (i > 0) Ui.margin(tv, ctx, 6, 0, 0, 0);
        }
        return new Chips(row, vs, init);
    }

    private void wireChips(final Chips c, final Runnable onChange) {
        for (int i = 0; i < c.vs.length; i++) {
            final int idx = i;
            c.vs[i].setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    c.sel = idx;
                    for (int j = 0; j < c.vs.length; j++) {
                        boolean on = j == c.sel;
                        c.vs[j].setBackground(Ui.round(ctx, on ? t.accent : t.surfaceAlt, 12));
                        c.vs[j].setTextColor(on ? t.onAccent : t.text);
                    }
                    if (onChange != null) onChange.run();
                }
            });
        }
    }

    private EditText numInput(LinearLayout row, String label, int value) {
        LinearLayout col = Ui.col(ctx);
        col.addView(Ui.text(ctx, label, 12, t.sub, false));
        EditText e = Ui.input(ctx, t, "");
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setSingleLine(true);
        e.setText(String.valueOf(value));
        col.addView(e, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(col, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margin(col, ctx, 0, 0, 6, 0);
        return e;
    }
}
