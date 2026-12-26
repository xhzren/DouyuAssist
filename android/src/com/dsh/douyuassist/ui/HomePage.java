package com.dsh.douyuassist.ui;

import android.content.Context;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.dsh.douyuassist.AppCore;
import com.dsh.douyuassist.R;
import com.dsh.douyuassist.novel.Novel;
import com.dsh.douyuassist.session.SessionController;
import com.dsh.douyuassist.task.Task;

/** Tab 1: status overview + quick actions. */
public class HomePage {
    private final Host host;
    private final Context ctx;
    private final AppCore core;
    private final Theme t;

    private View root;
    private TextView loginPill;
    private TextView statusTitle;
    private TextView statusMsg;
    private TextView statsText;
    private TextView nextText;
    private ProgressBar bar;
    private TextView pauseBtn;
    private TextView resumeBtn;
    private TextView stopBtn;
    private TextView taskSummary;
    private EditText roomInput;

    public HomePage(Host host) {
        this.host = host;
        this.ctx = host.ctx();
        this.core = host.core();
        this.t = Theme.of(ctx);
    }

    private int d(float v) { return Ui.dp(ctx, v); }

    public View root() {
        if (root != null) return root;
        ScrollView sc = new ScrollView(ctx);
        sc.setBackgroundColor(t.bg);
        sc.setFillViewport(true);
        LinearLayout b = Ui.col(ctx);
        b.setPadding(d(16), d(12), d(16), d(28));
        sc.addView(b);

        // header
        LinearLayout hr = Ui.row(ctx);
        hr.addView(Ui.text(ctx, "斗鱼助手", 22, t.text, true));
        hr.addView(new View(ctx), Ui.lpWeight(1f, 1));
        loginPill = Ui.pill(ctx, t, "未登录", false);
        loginPill.setPadding(d(10), d(6), d(10), d(6));
        loginPill.setClickable(true);
        loginPill.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!core.isLoggedIn()) host.qrLogin();
                else host.goTab(Host.TAB_ME);
            }
        });
        hr.addView(loginPill);
        b.addView(hr);
        b.addView(Ui.space(ctx, 12));

        // quick start
        LinearLayout quick = Ui.card(ctx, t);
        quick.addView(Ui.section(ctx, t, "快速开始"));
        quick.addView(Ui.space(ctx, 8));
        LinearLayout rr = Ui.row(ctx);
        roomInput = Ui.input(ctx, t, "直播间号，如 9999");
        roomInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        roomInput.setSingleLine(true);
        roomInput.setText(core.lastRoom());
        rr.addView(roomInput, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView open = Ui.smallButton(ctx, t, "打开直播间", true);
        open.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String room = roomInput.getText() == null ? "" : roomInput.getText().toString().trim();
                if (room.length() == 0) {
                    host.toast("先填直播间号");
                    return;
                }
                host.openRoom(room);
            }
        });
        rr.addView(open);
        Ui.margin(open, ctx, 8, 0, 0, 0);
        quick.addView(rr);
        quick.addView(Ui.space(ctx, 8));
        LinearLayout br = Ui.row(ctx);
        TextView qr = Ui.smallButton(ctx, t, "扫码登录", true);
        qr.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { host.qrLogin(); }
        });
        br.addView(qr, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView pv = Ui.smallButton(ctx, t, "预览页", false);
        pv.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { host.goTab(Host.TAB_PREVIEW); }
        });
        br.addView(pv, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margin(pv, ctx, 8, 0, 0, 0);
        quick.addView(br);
        b.addView(quick);
        b.addView(Ui.space(ctx, 12));

        // status card
        LinearLayout st = Ui.card(ctx, t);
        st.addView(Ui.section(ctx, t, "任务状态"));
        st.addView(Ui.space(ctx, 6));
        statusTitle = Ui.text(ctx, "空闲", 18, t.text, true);
        st.addView(statusTitle);
        statusMsg = Ui.text(ctx, "", 14, t.sub, false);
        statusMsg.setPadding(0, d(2), 0, 0);
        st.addView(statusMsg);
        st.addView(Ui.space(ctx, 6));
        bar = Ui.bar(ctx, t);
        bar.setMax(100);
        st.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(8)));
        st.addView(Ui.space(ctx, 6));
        statsText = Ui.text(ctx, "", 13, t.sub, false);
        st.addView(statsText);
        nextText = Ui.text(ctx, "", 13, t.text, false);
        nextText.setPadding(0, d(4), 0, 0);
        st.addView(nextText);
        st.addView(Ui.space(ctx, 8));
        LinearLayout sbr = Ui.row(ctx);
        pauseBtn = Ui.smallButton(ctx, t, "暂停", true);
        pauseBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { core.session().pause(); }
        });
        sbr.addView(pauseBtn, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        resumeBtn = Ui.smallButton(ctx, t, "继续", true);
        resumeBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { core.session().resume(); }
        });
        sbr.addView(resumeBtn, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margin(resumeBtn, ctx, 8, 0, 0, 0);
        stopBtn = Ui.smallButton(ctx, t, "停止", false);
        stopBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { core.session().stop(); }
        });
        sbr.addView(stopBtn, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margin(stopBtn, ctx, 8, 0, 0, 0);
        st.addView(sbr);
        b.addView(st);
        b.addView(Ui.space(ctx, 12));

        // tasks shortcut
        LinearLayout tc = Ui.card(ctx, t);
        tc.addView(Ui.section(ctx, t, "任务与小说"));
        tc.addView(Ui.space(ctx, 6));
        taskSummary = Ui.text(ctx, "", 14, t.text, false);
        tc.addView(taskSummary);
        tc.addView(Ui.space(ctx, 8));
        LinearLayout tbr = Ui.row(ctx);
        TextView manage = Ui.smallButton(ctx, t, "管理任务", true);
        manage.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { host.goTab(Host.TAB_TASK); }
        });
        tbr.addView(manage, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView me = Ui.smallButton(ctx, t, "我的", false);
        me.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { host.goTab(Host.TAB_ME); }
        });
        tbr.addView(me, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margin(me, ctx, 8, 0, 0, 0);
        tc.addView(tbr);
        b.addView(tc);
        b.addView(Ui.space(ctx, 12));

        // tip
        LinearLayout tip = Ui.card(ctx, t);
        tip.addView(Ui.text(ctx,
                "提示：扫码登录后可在「预览」页打开直播间并操作页面；任务运行时预览默认关闭（只显示提示，需要时点「显示预览」），并自动关闭直播画面，以省流量和内存。",
                13, t.sub, false));
        b.addView(tip);

        root = sc;
        refresh();
        return root;
    }

    public void refresh() {
        if (loginPill == null) return;
        boolean logged = core.isLoggedIn();
        loginPill.setText(logged ? "已登录" : "未登录");
        loginPill.setTextColor(logged ? t.onAccent : t.sub);
        loginPill.setBackground(Ui.round(ctx, logged ? t.accent : t.surfaceAlt, 98));

        SessionController s = core.session();
        Task task = s.task();
        statusTitle.setText(task == null ? "空闲" : s.stateLabel());
        if (task != null) {
            String nm = task.name == null || task.name.length() == 0 ? "任务" : task.name;
            String m = s.message();
            statusMsg.setText(m == null || m.length() == 0 ? nm : nm + " · " + m);
        } else {
            statusMsg.setText("还没有运行中的任务");
        }
        statsText.setText(task == null ? "" : s.statsText());
        String nt = s.nextText();
        nextText.setText(nt == null || nt.length() == 0 ? "" : "下一句：" + Ui.clip(nt, 40));
        nextText.setVisibility(nt == null || nt.length() == 0 ? View.GONE : View.VISIBLE);

        Novel n = s.currentNovel();
        if (task != null && n != null && n.chunkCount > 0) {
            bar.setVisibility(View.VISIBLE);
            bar.setProgress(n.percent());
        } else {
            bar.setVisibility(View.GONE);
        }

        int state = s.state();
        boolean active = s.isActive();
        pauseBtn.setVisibility(state == SessionController.STATE_PREPARING
                || state == SessionController.STATE_RUNNING
                || state == SessionController.STATE_WAITING ? View.VISIBLE : View.GONE);
        resumeBtn.setVisibility(state == SessionController.STATE_PAUSED
                || state == SessionController.STATE_BLOCKED ? View.VISIBLE : View.GONE);
        stopBtn.setVisibility(task != null && (active || state == SessionController.STATE_DONE)
                ? View.VISIBLE : View.GONE);

        int total = core.tasks().all().size();
        int enabled = 0;
        for (Task x : core.tasks().all()) if (x.enabled) enabled++;
        int novels = core.novels().all().size();
        taskSummary.setText("任务 " + total + " 个（启用 " + enabled + "） · 小说 " + novels + " 本");
    }
}
