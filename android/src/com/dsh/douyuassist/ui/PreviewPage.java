package com.dsh.douyuassist.ui;

import android.content.Context;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.dsh.douyuassist.AppCore;
import com.dsh.douyuassist.session.SessionController;

/** Tab 2: interaction page. Transparent overlay over the shared WebView (top/bottom bars only). */
public class PreviewPage {
    private final Host host;
    private final Context ctx;
    private final AppCore core;
    private final Theme t;

    private FrameLayout root;
    private EditText addr;
    private TextView status;
    private TextView liveBtn;
    private TextView loginBtn;
    private TextView showBtn;
    private LinearLayout topBar;
    private LinearLayout bottomBar;
    private LinearLayout closedBox;
    private boolean live = false;
    private boolean controls = true;

    public PreviewPage(Host host) {
        this.host = host;
        this.ctx = host.ctx();
        this.core = host.core();
        this.t = Theme.of(ctx);
    }

    private int d(float v) { return Ui.dp(ctx, v); }

    public View root() {
        if (root != null) return root;
        root = new FrameLayout(ctx);

        // 任务运行中默认关闭预览：只显示提示，不显示页面内容
        closedBox = Ui.col(ctx);
        closedBox.setGravity(Gravity.CENTER);
        closedBox.setPadding(d(24), d(24), d(24), d(24));
        closedBox.setBackgroundColor(t.bg);
        TextView closedTitle = Ui.text(ctx, "任务执行中，预览已关闭", 17, t.text, true);
        closedTitle.setGravity(Gravity.CENTER);
        closedBox.addView(closedTitle);
        TextView closedSub = Ui.text(ctx, "为节省流量，任务运行期间不显示页面内容", 13, t.sub, false);
        closedSub.setGravity(Gravity.CENTER);
        closedSub.setPadding(0, d(6), 0, d(14));
        closedBox.addView(closedSub);
        TextView showPreview = Ui.smallButton(ctx, t, "显示预览", true);
        showPreview.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { host.setPreviewVisible(true); }
        });
        closedBox.addView(showPreview);
        closedBox.setVisibility(View.GONE);
        root.addView(closedBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // top bar
        topBar = Ui.col(ctx);
        topBar.setBackgroundColor(t.surface);
        topBar.setPadding(d(8), d(6), d(8), d(6));
        LinearLayout r1 = Ui.row(ctx);
        addr = Ui.input(ctx, t, "直播间号或网址");
        addr.setSingleLine(true);
        addr.setInputType(InputType.TYPE_CLASS_TEXT);
        r1.addView(addr, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView go = Ui.smallButton(ctx, t, "打开", true);
        go.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openAddress(); }
        });
        r1.addView(go);
        Ui.margin(go, ctx, 6, 0, 0, 0);
        topBar.addView(r1);

        LinearLayout r2 = Ui.row(ctx);
        r2.setPadding(0, d(6), 0, 0);
        loginBtn = Ui.smallButton(ctx, t, "扫码登录", true);
        loginBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { host.qrLogin(); }
        });
        r2.addView(loginBtn, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView back = Ui.smallButton(ctx, t, "后退", false);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { if (host.web().canGoBack()) host.web().goBack(); }
        });
        r2.addView(back, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margin(back, ctx, 6, 0, 0, 0);
        TextView fwd = Ui.smallButton(ctx, t, "前进", false);
        fwd.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { if (host.web().canGoForward()) host.web().goForward(); }
        });
        r2.addView(fwd, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margin(fwd, ctx, 6, 0, 0, 0);
        TextView reload = Ui.smallButton(ctx, t, "刷新", false);
        reload.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { host.web().reload(); }
        });
        r2.addView(reload, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margin(reload, ctx, 6, 0, 0, 0);
        topBar.addView(r2);

        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        root.addView(topBar, tlp);

        // bottom bar
        bottomBar = Ui.col(ctx);
        bottomBar.setBackgroundColor(t.surface);
        bottomBar.setPadding(d(10), d(8), d(10), d(10));
        status = Ui.text(ctx, "", 13, t.sub, false);
        status.setSingleLine(true);
        bottomBar.addView(status);
        LinearLayout r3 = Ui.row(ctx);
        r3.setPadding(0, d(6), 0, 0);
        liveBtn = Ui.smallButton(ctx, t, "画面：关", false);
        liveBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { toggleLive(); }
        });
        r3.addView(liveBtn, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView hide = Ui.smallButton(ctx, t, "隐藏控制", false);
        hide.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { setControls(false); }
        });
        r3.addView(hide, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margin(hide, ctx, 6, 0, 0, 0);
        bottomBar.addView(r3);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        root.addView(bottomBar, blp);

        // floating "show controls" when hidden
        showBtn = Ui.smallButton(ctx, t, "显示控制", true);
        showBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { setControls(true); }
        });
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.RIGHT);
        slp.setMargins(0, d(8), d(8), 0);
        showBtn.setVisibility(View.GONE);
        root.addView(showBtn, slp);

        refresh();
        return root;
    }

    private void setControls(boolean v) {
        controls = v;
        int vis = v ? View.VISIBLE : View.GONE;
        topBar.setVisibility(vis);
        bottomBar.setVisibility(vis);
        showBtn.setVisibility(v ? View.GONE : View.VISIBLE);
    }

    /** Shell tells us whether the shared WebView page is shown; the hint fills the gap when hidden. */
    public void setPageVisible(boolean visible) {
        if (closedBox != null) closedBox.setVisibility(visible ? View.GONE : View.VISIBLE);
    }

    private void openAddress() {
        String s = addr.getText() == null ? "" : addr.getText().toString().trim();
        if (s.length() == 0) {
            host.toast("先填直播间号或网址");
            return;
        }
        String url;
        if (s.startsWith("http://") || s.startsWith("https://")) {
            url = s;
        } else {
            boolean digits = true;
            for (int i = 0; i < s.length(); i++) if (!Character.isDigit(s.charAt(i))) digits = false;
            if (digits) {
                core.setLastRoom(s);
                url = "https://www.douyu.com/" + s;
            } else {
                url = "https://www.douyu.com/" + s;
            }
        }
        core.engine().loadUrl(url);
        host.toast("已打开");
    }

    private void toggleLive() {
        if (!live) {
            SessionController s = core.session();
            int st = s.state();
            if (s.isActive() && st != SessionController.STATE_PAUSED
                    && st != SessionController.STATE_BLOCKED && st != SessionController.STATE_DONE) {
                host.toast("任务运行中，暂停后才能看直播画面");
                return;
            }
            live = true;
            core.engine().setMediaEnabled(true);
            host.toast("已开画面（本页临时）");
        } else {
            live = false;
            core.engine().setMediaEnabled(false);
        }
        refresh();
    }

    /** Leaving the preview tab: turn the live picture back off. */
    public void onLeave() {
        if (live) {
            live = false;
            core.engine().setMediaEnabled(false);
        }
    }

    /** A task resumed: the page must not play video. */
    public void forceLiveOff() {
        if (live) {
            live = false;
            core.engine().setMediaEnabled(false);
            refresh();
        }
    }

    public boolean isLive() { return live; }

    public void updateStatus() {
        if (status == null) return;
        SessionController s = core.session();
        StringBuilder sb = new StringBuilder();
        sb.append(core.isLoggedIn() ? "已登录" : "未登录");
        if (s.task() != null && (s.isActive() || s.state() == SessionController.STATE_DONE)) {
            sb.append(" · ").append(s.stateLabel());
            String m = s.message();
            if (m != null && m.length() > 0) sb.append(" · ").append(Ui.clip(m, 18));
        }
        status.setText(sb.toString());
        loginBtn.setText(core.isLoggedIn() ? "已登录" : "扫码登录");
    }

    public void refresh() {
        if (root == null) return;
        updateStatus();
        liveBtn.setText(live ? "画面：开" : "画面：关");
        liveBtn.setTextColor(live ? t.onAccent : t.text);
        liveBtn.setBackground(Ui.round(ctx, live ? t.accent : t.surfaceAlt, 12));
        String url = core.engine() == null ? "" : core.engine().currentUrl();
        if (addr != null && !addr.hasFocus() && url != null && url.length() > 0) {
            addr.setText(roomOf(url));
        }
    }

    public static String roomOf(String url) {
        if (url == null) return "";
        int i = url.indexOf("douyu.com/");
        if (i < 0) return url;
        String rest = url.substring(i + "douyu.com/".length());
        int j = 0;
        while (j < rest.length() && Character.isDigit(rest.charAt(j))) j++;
        if (j == 0) return url;
        return rest.substring(0, j);
    }
}
