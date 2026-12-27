package com.dsh.douyuassist;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.dsh.douyuassist.novel.Novel;
import com.dsh.douyuassist.session.SessionController;
import com.dsh.douyuassist.ui.HomePage;
import com.dsh.douyuassist.ui.Host;
import com.dsh.douyuassist.ui.NovelDetailPage;
import com.dsh.douyuassist.ui.PreviewPage;
import com.dsh.douyuassist.ui.ProfilePage;
import com.dsh.douyuassist.ui.TaskPage;
import com.dsh.douyuassist.ui.Theme;
import com.dsh.douyuassist.ui.Ui;
import com.dsh.douyuassist.util.Logs;
import com.dsh.douyuassist.web.WebViewEngine;

import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.ArrayList;

/** The app shell: 4-tab bottom navigation, shared WebView, pages, QR dialog, login polling. */
public class MainActivity extends Activity implements Host {
    private static final int REQ_NOVEL = 41;

    private static final String QR_JS =
            "(function(){try{"
                    + "var c=document.querySelector('.qrcode-img canvas')||document.querySelector('.scancode-login canvas')"
                    + "||document.querySelector('.js-qrcode-con canvas');"
                    + "if(c&&c.width>0){return JSON.stringify({ok:true,data:c.toDataURL('image/png')});}"
                    + "var img=document.querySelector('.qrcode-img img')||document.querySelector('.scancode-login img')"
                    + "||document.querySelector('.js-qrcode-con img');"
                    + "if(img&&img.src){return JSON.stringify({ok:true,data:img.src,img:true});}"
                    + "return JSON.stringify({ok:false,reason:'no-qr'});"
                    + "}catch(e){return JSON.stringify({ok:false,reason:String(e)});}})()";

    private static final String QR_REFRESH_JS =
            "(function(){try{var b=document.querySelector('.js-qrcode-refresh')||document.querySelector('.fresh-btn');"
                    + "if(b){b.click();return 'ok';}return 'nobtn';}catch(e){return 'err';}})()";

    private AppCore core;
    private Theme theme;
    private Handler h;
    private WebView web;
    private FrameLayout webBox;
    private View webBlocker;
    private FrameLayout pageBox;
    private LinearLayout nav;
    private final TextView[] navItems = new TextView[4];
    private int tab = -1;
    private boolean previewForceShow = false;
    private boolean previewShown = false;
    private boolean visible;

    private HomePage homePage;
    private PreviewPage previewPage;
    private TaskPage taskPage;
    private ProfilePage profilePage;
    private NovelDetailPage detailPage;

    private final ArrayList<Entry> stack = new ArrayList<Entry>();
    private Logs.Listener logListener;

    private AlertDialog qrDialog;
    private ImageView qrImage;
    private TextView qrStatus;
    private int qrAttempt = 0;

    private static class Entry {
        View view;
        Runnable refresh;

        Entry(View v, Runnable r) {
            view = v;
            refresh = r;
        }
    }

    // ---------------- lifecycle ----------------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        core = AppCore.get(this);
        h = new Handler(Looper.getMainLooper());
        core.setSessionListener(new AppCore.SessionListener() {
            public void onSessionChanged() {
                if (!visible) return;
                if (Looper.myLooper() == Looper.getMainLooper()) onSession();
                else h.post(new Runnable() {
                    public void run() { onSession(); }
                });
            }
        });
        buildUi();
        logListener = new Logs.Listener() {
            public void onLog() {
                if (!visible || tab != Host.TAB_ME) return;
                h.post(new Runnable() {
                    public void run() {
                        if (profilePage != null) profilePage.onLog();
                    }
                });
            }
        };
        core.logs().addListener(logListener);
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                if (checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7);
                }
            } catch (Throwable ignored) {}
        }
        String cur = core.engine() == null ? null : core.engine().currentUrl();
        if (cur == null || cur.length() == 0) core.engine().loadUrl(WebViewEngine.HOME);
        setTab(Host.TAB_HOME, true);
    }

    @Override
    protected void onStart() {
        super.onStart();
        visible = true;
        onSession();
        h.removeCallbacks(loginPoll);
        h.post(loginPoll);
        if (core.session().isActive()) {
            core.logs().add("已回到前台，" + core.session().notificationText());
            if (core.keepAlive()) com.dsh.douyuassist.svc.KeepAliveService.refresh(this);
        }
    }

    @Override
    protected void onStop() {
        visible = false;
        h.removeCallbacks(loginPoll);
        if (core.session().isActive()) core.logs().add("已切到后台，前台服务设置：" + core.keepAlive());
        super.onStop();
    }

    @Override
    protected void onPause() {
        super.onPause();
        try { CookieManager.getInstance().flush(); } catch (Throwable ignored) {}
    }

    @Override
    protected void onDestroy() {
        if (h != null) h.removeCallbacksAndMessages(null);
        if (logListener != null) core.logs().removeListener(logListener);
        if (core.engine() != null && core.engine().web() == web) {
            core.setSessionListener(null);
            core.detachWeb(web);
        }
        web = null;
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (previewPage != null) previewPage.onLeave();
        int oldTab = tab;
        stack.clear();
        homePage = null;
        previewPage = null;
        taskPage = null;
        profilePage = null;
        detailPage = null;
        buildUi();
        tab = -1;
        setTab(oldTab < 0 ? Host.TAB_HOME : oldTab, true);
    }

    @Override
    public void onBackPressed() {
        if (stack.size() > 1) {
            popPage();
            return;
        }
        if (tab == Host.TAB_PREVIEW && web != null && web.canGoBack()) {
            web.goBack();
            return;
        }
        if (tab != Host.TAB_HOME) {
            setTab(Host.TAB_HOME, true);
            return;
        }
        super.onBackPressed();
    }

    // ---------------- UI shell ----------------

    private void applySystemBars() {
        getWindow().setStatusBarColor(theme.bg);
        getWindow().setNavigationBarColor(theme.bg);
        View dv = getWindow().getDecorView();
        int flags = dv.getSystemUiVisibility();
        if (theme.dark) {
            flags &= ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        } else {
            flags |= (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
        dv.setSystemUiVisibility(flags);
    }

    private final Runnable onRendererGone = new Runnable() {
        @Override public void run() { replaceRenderer(); }
    };

    private void replaceRenderer() {
        if (core.engine() == null || core.engine().web() != web) return;
        boolean wasVisible = visible;
        visible = false;
        core.detachWeb(web);
        web = new WebView(this);
        core.attachWeb(web, onRendererGone);
        webBox.addView(web, 0, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        visible = wasVisible;
        if (visible) onSession();
        core.logs().add("已重建 WebView，请检查进度和直播间后再继续");
    }

    private void buildUi() {
        theme = Theme.of(this);
        applySystemBars();

        if (web != null) {
            ViewGroup p = (ViewGroup) web.getParent();
            if (p != null) p.removeView(web);
        }
        if (web == null) {
            web = new WebView(this);
            core.attachWeb(web, onRendererGone);
        }

        FrameLayout content = new FrameLayout(this);
        webBox = new FrameLayout(this);
        webBox.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        webBlocker = new View(this);
        webBlocker.setClickable(true);
        webBlocker.setVisibility(View.GONE);
        webBox.addView(webBlocker, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(webBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pageBox = new FrameLayout(this);
        content.addView(pageBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout root = Ui.col(this);
        root.setBackgroundColor(theme.bg);
        root.setFitsSystemWindows(true);
        root.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        nav = buildNav();
        root.addView(nav, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);
    }

    private LinearLayout buildNav() {
        LinearLayout bar = Ui.row(this);
        bar.setBackgroundColor(theme.surface);
        bar.setPadding(Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4));
        final String[] labels = new String[]{"首页", "预览", "任务", "我的"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            TextView tv = Ui.text(this, labels[i], 14, theme.sub, false);
            tv.setGravity(Gravity.CENTER);
            tv.setMinHeight(Ui.dp(this, 48));
            tv.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6));
            tv.setClickable(true);
            tv.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { setTab(idx, false); }
            });
            navItems[i] = tv;
            bar.addView(tv, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return bar;
    }

    private void updateNav() {
        for (int i = 0; i < 4; i++) {
            if (navItems[i] == null) continue;
            boolean on = i == tab;
            navItems[i].setTextColor(on ? theme.onAccent : theme.sub);
            navItems[i].setBackground(on ? Ui.round(this, theme.accent, 12) : null);
            navItems[i].setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
        }
    }

    private void setTab(int t, boolean force) {
        if (!force && t == tab) {
            refreshTop();
            return;
        }
        if (tab == Host.TAB_PREVIEW && previewPage != null) previewPage.onLeave();
        if (tab == Host.TAB_PREVIEW && t != Host.TAB_PREVIEW) previewForceShow = false;
        tab = t;
        stack.clear();
        pageBox.removeAllViews();

        View v;
        Runnable r;
        if (t == Host.TAB_HOME) {
            if (homePage == null) homePage = new HomePage(this);
            v = homePage.root();
            r = new Runnable() { public void run() { homePage.refresh(); } };
        } else if (t == Host.TAB_PREVIEW) {
            if (previewPage == null) previewPage = new PreviewPage(this);
            v = previewPage.root();
            r = new Runnable() { public void run() { previewPage.refresh(); } };
        } else if (t == Host.TAB_TASK) {
            if (taskPage == null) taskPage = new TaskPage(this);
            v = taskPage.root();
            r = new Runnable() { public void run() { taskPage.refresh(); } };
        } else {
            if (profilePage == null) profilePage = new ProfilePage(this);
            v = profilePage.root();
            r = new Runnable() { public void run() { profilePage.refresh(); } };
        }
        Entry e = new Entry(v, r);
        stack.add(e);
        pageBox.addView(v, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        updateNav();
        e.refresh.run();
        syncPreviewWeb();
    }

    private void refreshTop() {
        if (stack.isEmpty()) return;
        Entry top = stack.get(stack.size() - 1);
        // 小说详情页里有正在编辑的输入框：会话状态变化时不整页重建，避免把输入清回默认值
        if (detailPage != null && top.view == detailPage.root()) return;
        top.refresh.run();
    }

    private void onSession() {
        SessionController s = core.session();
        int st = s.state();
        boolean busy = st == SessionController.STATE_PREPARING
                || st == SessionController.STATE_RUNNING
                || st == SessionController.STATE_WAITING;
        if (busy && previewPage != null) previewPage.forceLiveOff();
        syncPreviewWeb();
        applyKeepScreen();
        refreshTop();
        if (homePage != null && tab != Host.TAB_HOME) homePage.refresh();
    }

    /** 任务进行中（未完成/未停止）时预览默认关闭；只有用户点了「显示预览」才临时显示。 */
    private void syncPreviewWeb() {
        if (webBox == null) return;
        boolean onPreview = tab == Host.TAB_PREVIEW;
        boolean hiddenByTask = core.session().isActive() && !previewForceShow;
        boolean show = onPreview && !hiddenByTask;
        previewShown = show;
        // 不要把 WebView 设为 GONE/INVISIBLE：Chromium 会把页面当成后台，计时器被节流（1 秒/1 分钟一次），
        // 导致冷却不恢复、弹幕列表不及时刷新、弹幕连接掉线，也让「发送确认」误判成没发出去。
        // 这里让 WebView 留在视图树里保持可见，用上层页面盖住；要隐藏交互时由 webBlocker 拦触摸。
        webBox.setVisibility(View.VISIBLE);
        if (webBlocker != null) webBlocker.setVisibility(show ? View.GONE : View.VISIBLE);
        if (previewPage != null) previewPage.setPageVisible(show);
    }

    private void applyKeepScreen() {
        boolean on = core.keepScreenOn() && core.session().isActive();
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    // ---------------- login polling ----------------

    private final Runnable loginPoll = new Runnable() {
        public void run() {
            try {
                boolean changed = core.checkLogin();
                if (changed) {
                    if (core.isLoggedIn()) {
                        if (qrDialog != null && qrDialog.isShowing()) {
                            qrDialog.dismiss();
                            core.engine().loadUrl(WebViewEngine.HOME);
                        }
                        toast("登录成功");
                    } else {
                        toast("登录已失效");
                    }
                    refreshPages();
                }
                if (tab == Host.TAB_PREVIEW && previewPage != null) previewPage.updateStatus();
            } catch (Throwable ignored) {
            }
            if (visible) h.postDelayed(this, 1500);
        }
    };

    // ---------------- QR dialog ----------------

    public void qrLogin() {
        if (qrDialog != null && qrDialog.isShowing()) {
            fetchQr();
            return;
        }
        LinearLayout col = Ui.col(this);
        col.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        qrImage = new ImageView(this);
        qrImage.setAdjustViewBounds(true);
        qrImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        qrImage.setBackgroundColor(0xFFFFFFFF);
        qrImage.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        col.addView(qrImage, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 280)));
        qrStatus = Ui.text(this, "正在打开登录页…", 13, theme.sub, false);
        qrStatus.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 4));
        col.addView(qrStatus);
        TextView btn = Ui.smallButton(this, theme, "刷新二维码", true);
        btn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { refreshQr(); }
        });
        col.addView(btn);
        qrDialog = new AlertDialog.Builder(this)
                .setTitle("扫码登录（用斗鱼 App 扫）")
                .setView(col)
                .setNegativeButton("关闭", null)
                .create();
        qrDialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface d) { qrDialog = null; }
        });
        qrDialog.show();
        qrAttempt = 0;
        core.engine().loadUrl(WebViewEngine.LOGIN_URL);
        h.postDelayed(new Runnable() {
            public void run() { fetchQr(); }
        }, 3200);
    }

    private void refreshQr() {
        if (qrDialog == null || !qrDialog.isShowing()) return;
        qrStatus.setText("正在刷新二维码…");
        core.engine().evalRaw(QR_REFRESH_JS, new ValueCallback<String>() {
            public void onReceiveValue(String value) {
                h.postDelayed(new Runnable() {
                    public void run() { fetchQr(); }
                }, 1200);
            }
        });
    }

    private void fetchQr() {
        if (qrDialog == null || !qrDialog.isShowing()) return;
        qrAttempt++;
        core.engine().evalRaw(QR_JS, new ValueCallback<String>() {
            public void onReceiveValue(String raw) {
                if (qrDialog == null || !qrDialog.isShowing()) return;
                String s = unquote(raw);
                boolean ok = false;
                try {
                    JSONObject o = new JSONObject(s);
                    if (o.optBoolean("ok")) {
                        Bitmap bmp = decodeDataUrl(o.optString("data", ""));
                        if (bmp != null) {
                            qrImage.setImageBitmap(decorateQr(bmp));
                            qrStatus.setText("用斗鱼 App 扫码登录");
                            ok = true;
                        }
                    }
                } catch (Throwable ignored) {
                }
                if (!ok) {
                    if (qrAttempt < 8) {
                        qrStatus.setText("等待登录页加载…（" + qrAttempt + "/8）");
                        h.postDelayed(new Runnable() {
                            public void run() { fetchQr(); }
                        }, 1800);
                    } else {
                        qrStatus.setText("没取到二维码：检查网络，或点「刷新二维码」");
                    }
                }
            }
        });
    }

    private static Bitmap decodeDataUrl(String data) {
        if (data == null) return null;
        int comma = data.indexOf(',');
        if (!data.startsWith("data:image") || comma < 0) return null;
        try {
            byte[] bytes = Base64.decode(data.substring(comma + 1), Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (Throwable e) {
            return null;
        }
    }

    /** 斗鱼 canvas 里的二维码没有白色静区；补 4 个模块的白边并按整数倍硬边放大，保证能扫。 */
    private static Bitmap decorateQr(Bitmap src) {
        if (src == null) return null;
        int w = src.getWidth();
        int h = src.getHeight();
        if (w <= 0 || h <= 0) return src;
        int side = Math.max(w, h);
        int pad = (int) Math.ceil(side * 0.125f);
        int total = side + pad * 2;
        int scale = Math.max(1, 720 / total);
        int out = total * scale;
        Bitmap big = Bitmap.createBitmap(out, out, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(big);
        c.drawColor(0xFFFFFFFF);
        Paint p = new Paint();
        p.setFilterBitmap(false);
        p.setAntiAlias(false);
        int dx = (out - w * scale) / 2;
        int dy = (out - h * scale) / 2;
        c.drawBitmap(src, null, new Rect(dx, dy, dx + w * scale, dy + h * scale), p);
        return big;
    }

    private static String unquote(String raw) {
        if (raw == null) return "";
        if (raw.startsWith("\"")) {
            try {
                Object o = new JSONTokener(raw).nextValue();
                if (o instanceof String) return (String) o;
            } catch (Throwable ignored) {
            }
        }
        return raw;
    }

    // ---------------- navigation / host ----------------

    public AppCore core() { return core; }

    public android.content.Context ctx() { return this; }

    public Activity act() { return this; }

    public WebView web() { return web; }

    public void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    public void goTab(int t) {
        setTab(t, false);
    }

    public void setPreviewVisible(boolean visible) {
        previewForceShow = visible;
        syncPreviewWeb();
    }

    public boolean isPreviewVisible() {
        return previewShown;
    }

    public void openRoom(String room) {
        String r = room == null ? "" : room.trim();
        if (r.length() == 0) return;
        StringBuilder dg = new StringBuilder();
        for (int i = 0; i < r.length(); i++) {
            char c = r.charAt(i);
            if (c >= '0' && c <= '9') dg.append(c);
        }
        String digits = dg.toString();
        if (digits.length() > 0) core.setLastRoom(digits);
        core.engine().loadUrl("https://www.douyu.com/" + (digits.length() > 0 ? digits : r));
        if (tab == Host.TAB_PREVIEW) refreshTop();
        else setTab(Host.TAB_PREVIEW, false);
    }

    public void pickNovel() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_MIME_TYPES,
                    new String[]{"text/plain", "text/*", "application/octet-stream"});
            startActivityForResult(i, REQ_NOVEL);
        } catch (Throwable e) {
            toast("打不开文件选择器: " + e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_NOVEL || resultCode != RESULT_OK || data == null) return;
        final Uri uri = data.getData();
        if (uri == null) return;
        toast("正在导入…");
        new Thread(new Runnable() {
            public void run() {
                try {
                    final Novel n = core.novels().importUri(getContentResolver(), uri);
                    h.post(new Runnable() {
                        public void run() {
                            toast("已导入《" + n.title + "》 " + n.chunkCount + " 句");
                            core.logs().add("已导入小说《" + n.title + "》 " + n.chunkCount + " 句");
                            refreshPages();
                        }
                    });
                } catch (final Throwable e) {
                    h.post(new Runnable() {
                        public void run() { toast("导入失败: " + e.getMessage()); }
                    });
                }
            }
        }).start();
    }

    public void pushNovelDetail(String novelId) {
        detailPage = new NovelDetailPage(this, novelId);
        final NovelDetailPage dp = detailPage;
        View v = dp.root();
        Entry e = new Entry(v, new Runnable() {
            public void run() { dp.refresh(); }
        });
        stack.add(e);
        pageBox.removeAllViews();
        pageBox.addView(v, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    public void popPage() {
        if (stack.size() <= 1) return;
        stack.remove(stack.size() - 1);
        detailPage = null;
        pageBox.removeAllViews();
        Entry top = stack.get(stack.size() - 1);
        pageBox.addView(top.view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        refreshTop();
    }

    public void refreshPages() {
        if (homePage != null) homePage.refresh();
        if (taskPage != null) taskPage.refresh();
        if (profilePage != null) profilePage.refresh();
        if (previewPage != null) previewPage.updateStatus();
        if (detailPage != null) detailPage.refresh();
    }
}
