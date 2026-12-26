package com.dsh.douyuassist.web;

/** Abstraction over the sending engine (WebView today, direct HTTP possible later). */
public interface SendEngine {
    void loadUrl(String url);
    String currentUrl();
    boolean isLoggedIn();
    void setMediaEnabled(boolean enabled);
    boolean isMediaEnabled();
    void setKeepAliveJs(boolean on);
    void sendDanmu(String text, long verifyMs, SendCallback cb);
    void evalJs(String code, EvalCallback cb);
    void setEventListener(EventListener l);

    interface EvalCallback { void onResult(String result); }
    interface SendCallback { void onResult(String result); }

    interface EventListener {
        void onPageFinished(String url);
        void onConsole(String msg);
        void onLoadError(String msg);
    }
}
