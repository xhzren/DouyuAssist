package com.dsh.douyuassist;

import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.CookieManager;
import android.webkit.WebView;

import com.dsh.douyuassist.novel.NovelStore;
import com.dsh.douyuassist.session.SessionController;
import com.dsh.douyuassist.svc.KeepAliveService;
import com.dsh.douyuassist.task.TaskStore;
import com.dsh.douyuassist.util.Logs;
import com.dsh.douyuassist.web.SendEngine;
import com.dsh.douyuassist.web.WebViewEngine;

import org.json.JSONArray;
import org.json.JSONObject;

/** Process-wide state: one WebView engine, stores, session, logs. */
public class AppCore {
    public interface SessionListener { void onSessionChanged(); }

    private static AppCore inst;

    private final Context ctx;
    private final Logs logs = new Logs();
    private final SharedPreferences prefs;
    private final TaskStore tasks;
    private final NovelStore novels;
    private final SessionController session;
    private WebViewEngine engine;
    private boolean loggedIn;
    private SessionListener sessionListener;

    public static synchronized AppCore get(Context c) {
        if (inst == null) inst = new AppCore(c.getApplicationContext());
        return inst;
    }

    private AppCore(Context c) {
        ctx = c;
        prefs = c.getSharedPreferences("douyu_assist", Context.MODE_PRIVATE);
        tasks = new TaskStore(c, logs);
        novels = new NovelStore(c, logs);
        session = new SessionController(this);
    }

    public Context ctx() { return ctx; }
    public Logs logs() { return logs; }
    public SharedPreferences prefs() { return prefs; }
    public TaskStore tasks() { return tasks; }
    public NovelStore novels() { return novels; }
    public SessionController session() { return session; }
    public WebViewEngine engine() { return engine; }

    public void attachWeb(WebView web, Runnable rendererGone) {
        if (engine != null && engine.web() == web) return;
        if (engine != null) detachWeb(engine.web());
        engine = new WebViewEngine(web, logs, rendererGone);
        engine.setEventListener(new SendEngine.EventListener() {
            public void onPageFinished(String url) { session.onPageFinished(url); }
            public void onLoadError(String msg) { session.onLoadError(msg); }
        });
        loggedIn = engine.isLoggedIn();
    }

    public void detachWeb(WebView web) {
        if (engine == null || engine.web() != web) return;
        WebViewEngine old = engine;
        engine = null;
        old.destroy();
        session.onRendererLost();
    }

    public boolean isLoggedIn() { return loggedIn; }

    /** Poll target: returns true when the login state changed. */
    public boolean checkLogin() {
        if (engine == null) return false;
        boolean now = engine.isLoggedIn();
        if (now != loggedIn) {
            loggedIn = now;
            logs.add(now ? "检测到登录成功" : "检测到登录已失效");
            session.onLoginChanged(now);
            return true;
        }
        return false;
    }

    public void setSessionListener(SessionListener l) { sessionListener = l; }

    public void fireSessionChanged() {
        if (sessionListener != null) sessionListener.onSessionChanged();
        if (prefs.getBoolean("keepAlive", false)) KeepAliveService.refresh(ctx);
    }

    public boolean keepAlive() { return prefs.getBoolean("keepAlive", false); }
    public boolean keepScreenOn() { return prefs.getBoolean("keepScreenOn", true); }
    public String lastRoom() { return prefs.getString("lastRoom", "9999"); }
    public void setLastRoom(String room) { prefs.edit().putString("lastRoom", room).apply(); }

    public void logout() {
        CookieManager cm = CookieManager.getInstance();
        cm.removeAllCookies(null);
        cm.flush();
        loggedIn = false;
        session.stop();
        logs.add("已退出登录");
        if (engine != null) engine.loadUrl(WebViewEngine.HOME);
        fireSessionChanged();
    }

    // ---------- backup ----------

    public String exportBackup() throws Exception {
        JSONObject o = new JSONObject();
        o.put("app", "DouyuAssist");
        o.put("version", 2);
        o.put("exportedAt", System.currentTimeMillis());
        o.put("tasks", tasks.exportJson());
        o.put("novels", novels.exportMeta());
        return o.toString();
    }

    public String importBackup(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        JSONArray ta = o.optJSONArray("tasks");
        int nt = 0;
        if (ta != null) {
            tasks.replaceFromJson(ta);
            nt = ta.length();
        }
        JSONArray na = o.optJSONArray("novels");
        int nn = na == null ? 0 : novels.applyMeta(na);
        return "已恢复：任务 " + nt + " 个，小说进度 " + nn + " 本（不含小说原文）";
    }

    public void clearAll() {
        session.stop();
        tasks.replaceFromJson(new JSONArray());
        novels.clearAll();
        logs.add("已清空任务和小说数据");
    }
}
