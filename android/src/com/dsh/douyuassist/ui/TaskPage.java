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
import com.dsh.douyuassist.novel.Novel;
import com.dsh.douyuassist.novel.NovelStore;
import com.dsh.douyuassist.session.SessionController;
import com.dsh.douyuassist.task.Task;
import com.dsh.douyuassist.task.TaskStore;

import java.util.ArrayList;

/** Tab 3: task list, novel list, editors. */
public class TaskPage {
    private final Host host;
    private final Context ctx;
    private final AppCore core;
    private final Theme t;

    private View root;
    private LinearLayout body;
    private ScrollView scroll;

    public TaskPage(Host host) {
        this.host = host;
        this.ctx = host.ctx();
        this.core = host.core();
        this.t = Theme.of(ctx);
    }

    private int d(float v) { return Ui.dp(ctx, v); }

    public View root() {
        if (root != null) return root;
        ScrollView sc = new ScrollView(ctx);
        scroll = sc;
        sc.setBackgroundColor(t.bg);
        sc.setFillViewport(true);
        body = Ui.col(ctx);
        body.setPadding(d(16), d(12), d(16), d(28));
        sc.addView(body);
        root = sc;
        refresh();
        return root;
    }

    public void refresh() {
        if (body == null) return;
        final int y = scroll == null ? 0 : scroll.getScrollY();
        body.removeAllViews();

        // ---- tasks header ----
        LinearLayout h1 = Ui.row(ctx);
        h1.addView(Ui.text(ctx, "任务", 18, t.text, true));
        h1.addView(new View(ctx), Ui.lpWeight(1f, 1));
        TextView add = Ui.smallButton(ctx, t, "新建任务", true);
        add.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openEditor(null); }
        });
        h1.addView(add);
        body.addView(h1);
        body.addView(Ui.space(ctx, 8));

        ArrayList<Task> tasks = new ArrayList<Task>(core.tasks().all());
        if (tasks.isEmpty()) {
            LinearLayout card = Ui.card(ctx, t);
            card.addView(Ui.text(ctx, "还没有任务。点「新建任务」：固定文本 / 自定义 JS / 按小说自动切句发送。", 14, t.sub, false));
            body.addView(card);
        } else {
            for (Task task : tasks) body.addView(taskCard(task));
        }

        body.addView(Ui.space(ctx, 16));

        // ---- novels header ----
        LinearLayout h2 = Ui.row(ctx);
        h2.addView(Ui.text(ctx, "小说", 18, t.text, true));
        h2.addView(new View(ctx), Ui.lpWeight(1f, 1));
        TextView imp = Ui.smallButton(ctx, t, "导入 TXT", true);
        imp.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { host.pickNovel(); }
        });
        h2.addView(imp);
        body.addView(h2);
        body.addView(Ui.space(ctx, 8));

        ArrayList<Novel> novels = new ArrayList<Novel>(core.novels().all());
        if (novels.isEmpty()) {
            LinearLayout card = Ui.card(ctx, t);
            card.addView(Ui.text(ctx, "还没有小说。导入 txt 后自动按 5–20 字切句并生成进度。", 14, t.sub, false));
            body.addView(card);
        } else {
            for (Novel n : novels) body.addView(novelCard(n));
        }
        if (scroll != null) {
            scroll.post(new Runnable() {
                public void run() { scroll.scrollTo(0, y); }
            });
        }
    }

    // ---------- cards ----------

    private View taskCard(final Task task) {
        final SessionController s = core.session();
        LinearLayout card = Ui.card(ctx, t);
        LinearLayout r = Ui.row(ctx);
        String nm = task.name == null || task.name.length() == 0 ? "未命名任务" : task.name;
        r.addView(Ui.text(ctx, nm, 16, t.text, true), Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        r.addView(Ui.pill(ctx, t, task.typeLabel(), false));
        TextView en = Ui.pill(ctx, t, task.enabled ? "启用" : "停用", task.enabled);
        r.addView(en);
        Ui.margin(en, ctx, 4, 0, 0, 0);
        card.addView(r);
        card.addView(Ui.space(ctx, 4));
        TextView sum = Ui.text(ctx, Ui.clip(task.summary(), 90), 13, t.sub, false);
        card.addView(sum);
        card.addView(Ui.space(ctx, 8));

        LinearLayout br = Ui.row(ctx);
        boolean onThis = s.task() == task && s.isActive();
        String label;
        if (onThis) {
            int st = s.state();
            if (st == SessionController.STATE_PAUSED || st == SessionController.STATE_BLOCKED) label = "继续";
            else label = "暂停";
        } else {
            label = "开始";
        }
        TextView start = Ui.smallButton(ctx, t, label, true);
        start.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { toggleStart(task); }
        });
        br.addView(start, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView edit = Ui.smallButton(ctx, t, "编辑", false);
        edit.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openEditor(task); }
        });
        br.addView(edit, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margin(edit, ctx, 6, 0, 0, 0);
        TextView del = Ui.smallButton(ctx, t, "删除", false);
        del.setTextColor(t.danger);
        del.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmDeleteTask(task); }
        });
        br.addView(del, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margin(del, ctx, 6, 0, 0, 0);
        card.addView(br);
        return card;
    }

    private View novelCard(final Novel n) {
        LinearLayout card = Ui.card(ctx, t);
        LinearLayout r = Ui.row(ctx);
        r.addView(Ui.text(ctx, n.title == null || n.title.length() == 0 ? "未命名" : n.title, 16, t.text, true),
                Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        r.addView(Ui.pill(ctx, t, n.percent() + "%", n.percent() < 100));
        card.addView(r);
        card.addView(Ui.space(ctx, 6));
        ProgressBar bar = Ui.bar(ctx, t);
        bar.setMax(100);
        bar.setProgress(n.percent());
        card.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(8)));
        card.addView(Ui.space(ctx, 6));
        String info = "进度 " + n.progressChunk + "/" + n.chunkCount + " 句 · 房间 "
                + (n.room == null || n.room.length() == 0 ? "未绑定" : n.room);
        String ch = n.chapterOfProgress();
        if (ch != null && ch.length() > 0) info = ch + " · " + info;
        card.addView(Ui.text(ctx, info, 13, t.sub, false));
        String next = core.novels().chunkAt(n, n.progressChunk);
        if (next != null && next.length() > 0) {
            TextView nt = Ui.text(ctx, "下一句：" + Ui.clip(next, 36), 13, t.text, false);
            nt.setPadding(0, d(4), 0, 0);
            card.addView(nt);
        }
        card.addView(Ui.space(ctx, 8));
        LinearLayout br = Ui.row(ctx);
        TextView detail = Ui.smallButton(ctx, t, "详情", true);
        detail.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { host.pushNovelDetail(n.id); }
        });
        br.addView(detail, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView trial = Ui.smallButton(ctx, t, "试发", false);
        trial.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                core.session().trySendNext(n);
                host.toast("已试发下一句");
            }
        });
        br.addView(trial, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margin(trial, ctx, 6, 0, 0, 0);
        TextView start = Ui.smallButton(ctx, t, "开始", false);
        start.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { startNovel(n); }
        });
        br.addView(start, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margin(start, ctx, 6, 0, 0, 0);
        card.addView(br);
        return card;
    }

    // ---------- actions ----------

    private void toggleStart(final Task task) {
        final SessionController s = core.session();
        if (s.task() == task && s.isActive()) {
            int st = s.state();
            if (st == SessionController.STATE_PAUSED || st == SessionController.STATE_BLOCKED) s.resume();
            else s.pause();
            refresh();
            return;
        }
        if (s.isActive()) {
            new AlertDialog.Builder(ctx)
                    .setMessage("当前有任务在运行。停止并启动「" + (task.name == null ? "" : task.name) + "」？")
                    .setPositiveButton("启动", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            core.session().start(task);
                            refresh();
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
        } else {
            core.session().start(task);
            refresh();
        }
    }

    private void startNovel(final Novel n) {
        if (n.room == null || n.room.length() == 0) {
            host.toast("先在详情里绑定直播间");
            return;
        }
        final SessionController s = core.session();
        if (s.isActive()) {
            new AlertDialog.Builder(ctx)
                    .setMessage("当前有任务在运行。停止并开始《" + n.title + "》？")
                    .setPositiveButton("开始", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            core.session().startNovel(n);
                            refresh();
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
        } else {
            core.session().startNovel(n);
            refresh();
        }
    }

    private void confirmDeleteTask(final Task task) {
        new AlertDialog.Builder(ctx)
                .setMessage("删除任务「" + task.name + "」？")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (core.session().task() == task) core.session().stop();
                        core.tasks().remove(task);
                        refresh();
                        host.refreshPages();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------- task editor ----------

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

    private Chips chips(final String[] labels, int init, final Runnable onChange) {
        LinearLayout row = Ui.row(ctx);
        final TextView[] vs = new TextView[labels.length];
        final Chips result = new Chips(row, vs, init);
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView tv = Ui.smallButton(ctx, t, labels[i], i == init);
            vs[i] = tv;
            tv.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    result.sel = idx;
                    for (int j = 0; j < vs.length; j++) {
                        boolean on = j == result.sel;
                        vs[j].setBackground(Ui.round(ctx, on ? t.accent : t.surfaceAlt, 12));
                        vs[j].setTextColor(on ? t.onAccent : t.text);
                    }
                    if (onChange != null) onChange.run();
                }
            });
            row.addView(tv, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
            if (i > 0) Ui.margin(tv, ctx, 6, 0, 0, 0);
        }
        // apply initial styling
        for (int j = 0; j < vs.length; j++) {
            boolean on = j == init;
            vs[j].setBackground(Ui.round(ctx, on ? t.accent : t.surfaceAlt, 12));
            vs[j].setTextColor(on ? t.onAccent : t.text);
        }
        return result;
    }

    private LinearLayout labelRow(String label) {
        LinearLayout r = Ui.row(ctx);
        TextView l = Ui.text(ctx, label, 13, t.sub, false);
        l.setMinWidth(d(64));
        r.addView(l);
        return r;
    }

    private void openEditor(final Task existing) {
        final boolean isNew = existing == null;
        final Task task = isNew ? new Task() : existing;

        ScrollView sc = new ScrollView(ctx);
        final LinearLayout form = Ui.col(ctx);
        form.setPadding(d(20), d(8), d(20), d(8));
        sc.addView(form);

        // name
        LinearLayout nr = labelRow("名称");
        final EditText nameE = Ui.input(ctx, t, "任务名");
        nameE.setSingleLine(true);
        nameE.setText(task.name == null ? "" : task.name);
        nr.addView(nameE, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        form.addView(nr);
        form.addView(Ui.space(ctx, 8));

        // type
        LinearLayout tr = labelRow("类型");
        final String[] typeVals = new String[]{Task.TYPE_NOVEL, Task.TYPE_TEXT, Task.TYPE_JS};
        int initType = 0;
        for (int i = 0; i < typeVals.length; i++) if (typeVals[i].equals(task.type)) initType = i;
        final Chips typeChips = chips(new String[]{"小说", "固定文本", "自定义 JS"}, initType, null);
        form.addView(tr);
        // place chips under the label
        LinearLayout typeHolder = Ui.col(ctx);
        typeHolder.addView(typeChips.row);
        form.addView(typeHolder);
        form.addView(Ui.space(ctx, 8));

        // novels group
        final LinearLayout novelGroup = Ui.col(ctx);
        final ArrayList<CheckBox> novelBoxes = new ArrayList<CheckBox>();
        final ArrayList<String> novelIds = new ArrayList<String>();
        final ArrayList<Novel> novels = new ArrayList<Novel>(core.novels().all());
        if (novels.isEmpty()) {
            novelGroup.addView(Ui.text(ctx, "还没有导入小说（可在任务页导入 TXT）。", 13, t.sub, false));
        } else {
            novelGroup.addView(Ui.text(ctx, "勾选要发的小说（按列表顺序依次发送）：", 13, t.sub, false));
            for (Novel n : novels) {
                CheckBox cb = new CheckBox(ctx);
                cb.setText(n.title + "（" + n.percent() + "%，房间 "
                        + (n.room == null || n.room.length() == 0 ? "未绑定" : n.room) + "）");
                cb.setTextColor(t.text);
                cb.setTextSize(13);
                cb.setChecked(task.novelIds.contains(n.id));
                cb.setPadding(0, d(4), 0, d(4));
                novelBoxes.add(cb);
                novelIds.add(n.id);
                novelGroup.addView(cb);
            }
        }
        form.addView(novelGroup);
        form.addView(Ui.space(ctx, 8));

        // room
        LinearLayout rr = labelRow("直播间");
        final EditText roomE = Ui.input(ctx, t, "房间号");
        roomE.setInputType(InputType.TYPE_CLASS_NUMBER);
        roomE.setSingleLine(true);
        roomE.setText(task.room == null ? "" : task.room);
        rr.addView(roomE, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        form.addView(rr);
        form.addView(Ui.space(ctx, 8));

        // payload
        LinearLayout pr = labelRow("内容");
        final EditText payloadE = Ui.input(ctx, t, "弹幕内容 / JS 代码");
        payloadE.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        payloadE.setMinLines(2);
        payloadE.setText(task.payload == null ? "" : task.payload);
        pr.addView(payloadE, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        form.addView(pr);
        form.addView(Ui.space(ctx, 8));

        // numbers row: interval / jitter / cap
        LinearLayout nr2 = Ui.row(ctx);
        final EditText intE = numInput(nr2, "间隔秒", task.intervalSec <= 0 ? 30 : task.intervalSec);
        final EditText jitE = numInput(nr2, "抖动%", task.jitterPct);
        final EditText capE = numInput(nr2, "每小时上限", task.hourlyCap);
        form.addView(nr2);
        form.addView(Ui.space(ctx, 8));

        // end condition
        form.addView(labelRow("结束条件"));
        final String[] endVals = new String[]{Task.END_BOOK, Task.END_COUNT, Task.END_LOOP};
        int initEnd = 0;
        for (int i = 0; i < endVals.length; i++) if (endVals[i].equals(task.endCondition)) initEnd = i;
        final Chips endChips = chips(new String[]{"全书完成", "发 N 句", "一直轮"}, initEnd, null);
        form.addView(endChips.row);
        final LinearLayout countRow = labelRow("N");
        final EditText countE = Ui.input(ctx, t, "句数");
        countE.setInputType(InputType.TYPE_CLASS_NUMBER);
        countE.setSingleLine(true);
        countE.setText(String.valueOf(task.count <= 0 ? 100 : task.count));
        countRow.addView(countE, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        form.addView(countRow);
        form.addView(Ui.space(ctx, 8));

        // start mode
        form.addView(labelRow("起始位置"));
        final String[] startVals = new String[]{Task.START_PROGRESS, Task.START_FROM_BEGIN};
        int initStart = 0;
        for (int i = 0; i < startVals.length; i++) if (startVals[i].equals(task.startMode)) initStart = i;
        final Chips startChips = chips(new String[]{"当前进度", "从头开始"}, initStart, null);
        form.addView(startChips.row);
        form.addView(Ui.space(ctx, 8));

        final CheckBox confirmCb = new CheckBox(ctx);
        confirmCb.setText("确认发送（查弹幕列表是否出现；确认时间=发送间隔）");
        confirmCb.setTextColor(t.text);
        confirmCb.setTextSize(13);
        confirmCb.setChecked(task.confirmSend);
        form.addView(confirmCb);
        form.addView(Ui.space(ctx, 8));

        // enabled
        final CheckBox enabledCb = new CheckBox(ctx);
        enabledCb.setText("启用");
        enabledCb.setTextColor(t.text);
        enabledCb.setTextSize(14);
        enabledCb.setChecked(task.enabled);
        form.addView(enabledCb);
        form.addView(Ui.space(ctx, 12));

        final TextView hint = Ui.text(ctx, "", 12, t.sub, false);
        form.addView(hint);

        // visibility per type
        final Runnable applyType = new Runnable() {
            public void run() {
                String[] typeVals2 = new String[]{Task.TYPE_NOVEL, Task.TYPE_TEXT, Task.TYPE_JS};
                String tp = typeVals2[Math.max(0, Math.min(2, typeChips.sel))];
                novelGroup.setVisibility(Task.TYPE_NOVEL.equals(tp) ? View.VISIBLE : View.GONE);
                payloadE.setVisibility(Task.TYPE_NOVEL.equals(tp) ? View.GONE : View.VISIBLE);
                countRow.setVisibility(endChips.sel == 1 ? View.VISIBLE : View.GONE);
                if (Task.TYPE_NOVEL.equals(tp)) {
                    hint.setText("提示：小说模式用各小说绑定的房间；这里留空即可。");
                } else if (Task.TYPE_TEXT.equals(tp)) {
                    hint.setText("提示：固定文本任务需要填写直播间号。");
                } else {
                    hint.setText("提示：自定义 JS 在直播间页面里执行，返回 ERR: 开头视为失败。");
                }
            }
        };
        typeChips.sel = initType;
        // wire onChange after creation
        replaceChipsListener(typeChips, applyType);
        replaceChipsListener(endChips, applyType);
        applyType.run();

        AlertDialog dlg = new AlertDialog.Builder(ctx)
                .setTitle(isNew ? "新建任务" : "编辑任务")
                .setView(sc)
                .setPositiveButton("保存", null)
                .setNegativeButton("取消", null)
                .create();
        dlg.show();
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String name = nameE.getText().toString().trim();
                if (name.length() == 0) {
                    host.toast("先填任务名");
                    return;
                }
                String[] tv = new String[]{Task.TYPE_NOVEL, Task.TYPE_TEXT, Task.TYPE_JS};
                String type = tv[Math.max(0, Math.min(2, typeChips.sel))];
                String[] ev = new String[]{Task.END_BOOK, Task.END_COUNT, Task.END_LOOP};
                String end = ev[Math.max(0, Math.min(2, endChips.sel))];
                String[] sv = new String[]{Task.START_PROGRESS, Task.START_FROM_BEGIN};
                String sm = sv[Math.max(0, Math.min(1, startChips.sel))];
                String room = roomE.getText().toString().trim();
                if (!Task.TYPE_NOVEL.equals(type) && !Task.TYPE_JS.equals(type) && room.length() == 0) {
                    host.toast("固定文本任务要填直播间号");
                    return;
                }
                ArrayList<String> chosen = new ArrayList<String>();
                if (Task.TYPE_NOVEL.equals(type)) {
                    for (int i = 0; i < novelBoxes.size(); i++) {
                        if (novelBoxes.get(i).isChecked()) chosen.add(novelIds.get(i));
                    }
                    if (chosen.isEmpty()) {
                        host.toast("至少勾选一本小说");
                        return;
                    }
                }
                task.name = name;
                task.type = type;
                task.room = room;
                task.payload = payloadE.getText().toString();
                task.intervalSec = clamp(parse(intE, 30), 5, 3600);
                task.jitterPct = clamp(parse(jitE, 20), 0, 90);
                task.hourlyCap = clamp(parse(capE, 0), 0, 1000);
                task.endCondition = end;
                task.count = clamp(parse(countE, 100), 1, 1000000);
                task.startMode = sm;
                task.confirmSend = confirmCb.isChecked();
                task.enabled = enabledCb.isChecked();
                if (Task.TYPE_NOVEL.equals(type)) {
                    task.novelIds.clear();
                    task.novelIds.addAll(chosen);
                }
                if (isNew) core.tasks().add(task);
                else core.tasks().save();
                dlg.dismiss();
                refresh();
                host.refreshPages();
            }
        });
    }

    private void replaceChipsListener(final Chips c, final Runnable onChange) {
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
        col.addView(e, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(col, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margin(col, ctx, 0, 0, 6, 0);
        return e;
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
}
