package com.dsh.douyuassist.web;

import android.annotation.SuppressLint;
import android.os.Handler;
import android.os.Looper;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import com.dsh.douyuassist.util.Logs;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayInputStream;
import java.util.Locale;

/** The one and only WebView engine (login, preview, task sending share it). */
public class WebViewEngine implements SendEngine {
    public static final String HOME = "https://www.douyu.com/";
    public static final String LOGIN_URL = "https://www.douyu.com/member/login";
    public static final String UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36";

    public static final String HELPERS_JS =
            "(function(){" +
            "window.__dshSend=function(t){" +
            "var el=document.querySelector('.ChatSend-txt'),btn=document.querySelector('.ChatSend-button');" +
            "if(!el||!btn)return 'notfound';" +
            "var pk=null,ks=Object.keys(btn);" +
            "for(var i=0;i<ks.length;i++){if(ks[i].indexOf('__reactEventHandlers')===0||ks[i].indexOf('__reactProps')===0){pk=ks[i];break;}}" +
            "if(!pk||!btn[pk]||typeof btn[pk].onClick!=='function')return 'notready';" +
            "var ns=window.__dshChat();" +
            "if(!ns||!ns.chatSendServices||!ns.chatSendServices.isNormalStatus){" +
            "var pr0=(ns&&ns.props)?ns.props:{};" +
            "if(pr0&&pr0.status&&+pr0.status>0)return 'gray|'+window.__dshState();" +
            "return 'notready';" +
            "}" +
            "try{" +
            "var cn=String(btn.className||'');" +
            "if(cn.indexOf('is-gray')>=0){" +
            "var rc=document.querySelector('a.js-danmu-reconnect');" +
            "if(rc){var now=Date.now(),at=window.__dshRcAt||0;" +
            "if(now-at>8000){window.__dshRcAt=now;try{rc.click();}catch(e){}return 'reconnect';}" +
            "return 'reconnecting';}" +
            "var ci0=window.__dshChat();var pv=0,dv=0;" +
            "try{pv=(ci0&&ci0.chatSendServices&&ci0.chatSendServices.isPendingSend)?1:0;dv=(ci0&&ci0.props&&ci0.props.dataError)?1:0;}catch(e){}" +
            "if(pv||dv){return 'gray|'+window.__dshState();}" +
            "var fx=(typeof window.__dshFixCooldown==='function')?window.__dshFixCooldown():'none';" +
            "if(fx==='fixed')return 'coolfix';" +
            "return 'gray|'+window.__dshState();" +
            "}" +
            "var c0=(typeof window.__dshMatch==='function')?window.__dshMatch(t):0;" +
            "el.focus();" +
            "if(el.tagName==='TEXTAREA'||el.tagName==='INPUT'){el.value=t;el.dispatchEvent(new Event('input',{bubbles:true}));}" +
            "else{el.innerText=t;el.dispatchEvent(new InputEvent('input',{bubbles:true,inputType:'insertText',data:t}));}" +
            "btn.click();" +
            "return 'clicked|'+c0;" +
            "}catch(e){return 'ERR:'+(e&&e.message?e.message:e);}" +
            "};" +
            "window.__dshChat=function(){" +
            "try{" +
            "var b=document.querySelector('.ChatSend-button');if(!b)return null;" +
            "var ks=Object.keys(b),ik=null;" +
            "for(var i=0;i<ks.length;i++){if(ks[i].indexOf('__reactInternalInstance')===0||ks[i].indexOf('__reactFiber')===0){ik=ks[i];break;}}" +
            "if(!ik)return null;" +
            "var f=b[ik];" +
            "for(var d=0;f&&d<30;d++,f=f.return){" +
            "var sn=f.stateNode;" +
            "if(sn&&sn.props&&sn.state&&sn.state.cdTime!==undefined)return sn;}" +
            "return null;" +
            "}catch(e){return null;}" +
            "};" +
            "window.__dshMatch=function(t){" +
            "try{var k=String(t||'');if(!k)return 0;" +
            "var items=document.querySelectorAll('.Barrage-list li'),c=0;" +
            "for(var i=0;i<items.length;i++){if(String(items[i].innerText||'').indexOf(k)>=0)c++;}" +
            "return c;}catch(e){return -1;}" +
            "};" +
            "window.__dshFixCooldown=function(){" +
            "try{" +
            "var ci=window.__dshChat();" +
            "if(!ci||!ci.state||typeof ci.state.cdTime!=='number'||ci.state.cdTime<=0)return 'none';" +
            "var sv=null;try{sv=ci.chatSendServices||null;}catch(e){}" +
            "var rem=0;try{if(sv&&typeof sv.getRemainingCooldownSeconds==='function'){var rv=sv.getRemainingCooldownSeconds();rem=(typeof rv==='number')?rv:0;}}catch(e){rem=0;}" +
            "if(rem>0)return 'wait';" +
            "try{if(typeof ci.interval==='function'){ci.interval(0);}else{ci.setState({cdTime:0});}}catch(e){try{ci.setState({cdTime:0});}catch(e2){return 'ERR:'+(e2&&e2.message?e2.message:e2);}}" +
            "try{if(sv&&typeof sv.clearSharedCooldown==='function'){sv.clearSharedCooldown();}}catch(e){}" +
            "return 'fixed';" +
            "}catch(e){return 'ERR:'+(e&&e.message?e.message:e);}" +
            "};" +
            "window.__dshState=function(){" +
            "try{" +
            "var o={};" +
            "var el=document.querySelector('.ChatSend-txt');" +
            "o.txt=el?String(el.innerText||el.value||'').substring(0,50):null;" +
            "var btn=document.querySelector('.ChatSend-button');" +
            "o.btn=btn?String(btn.className||''):null;" +
            "var ms=document.querySelector('.MuteStatus');" +
            "o.mute=ms?String(ms.innerText||'').replace(/\\s+/g,' ').substring(0,60):'';" +
            "var pk=null,ks=Object.keys(btn||{});" +
            "for(var j=0;j<ks.length;j++){if(ks[j].indexOf('__reactEventHandlers')===0||ks[j].indexOf('__reactProps')===0){pk=ks[j];break;}}" +
            "o.h=(pk&&btn[pk]&&typeof btn[pk].onClick==='function')?1:0;" +
            "o.rc=document.querySelector('a.js-danmu-reconnect')?1:0;" +
            "var ci=window.__dshChat();" +
            "if(ci){" +
            "var pr=ci.props||{},stt=ci.state||{},sv=null;try{sv=ci.chatSendServices||null;}catch(e){}" +
            "o.st=pr.status;o.de=pr.dataError;o.cd=stt.cdTime||0;o.rm=stt.isRoomMute?1:0;" +
            "o.mt=pr.muteType||0;o.mtm=pr.muteTime||0;o.mr=String(pr.muteReason||'').substring(0,40);" +
            "var clm=pr.creditLimit||{};o.cl=(clm.limitType||0)+':'+(clm.scoreLimit||0)+':'+(pr.followed?1:0);" +
            "if(sv){o.pd=sv.isPendingSend?1:0;o.mm=sv.isMsgMute?1:0;o.ph=sv.phoneStatus;o.nr=sv.isNormalStatus?1:0;o.fm=sv.hasFansMedal?1:0;o.fs=sv.isSetFansSpeak?1:0;o.fe=sv.isFatalSocketError?1:0;" +
            "try{if(typeof sv.getRemainingCooldownSeconds==='function'){var rv=sv.getRemainingCooldownSeconds();o.cr=(typeof rv==='number'?rv:0);}}catch(e){}}" +
            "}" +
            "var ck=document.cookie||'';" +
            "o.ck=(/(?:^|;\\s*)acf_uid=[^;]+/.test(ck)?1:0)+(/(?:^|;\\s*)acf_username=[^;]+/.test(ck)?2:0)+(/(?:^|;\\s*)acf_auth=[^;]+/.test(ck)?4:0);" +
            "var items=document.querySelectorAll('.Barrage-list li');" +
            "o.n=items.length;" +
            "o.vs=String(document.visibilityState||'');" +
            "o.last=[];" +
            "for(var i=Math.max(0,items.length-4);i<items.length;i++){o.last.push(String(items[i].innerText||'').replace(/\\s+/g,' ').substring(0,50));}" +
            "return JSON.stringify(o);" +
            "}catch(e){return 'ERR:'+(e&&e.message?e.message:e);}" +
            "};" +
            "window.__dshClick=function(s){var e=document.querySelector(s);" +
            "if(!e){return 'not-found';}" +
            "e.click();return 'clicked';};" +
            "window.__dshKeep=function(){" +
            "try{" +
            "if(!window.__dshLockHeld&&navigator.locks&&navigator.locks.request){" +
            "window.__dshLockHeld=1;" +
            "navigator.locks.request('dsh-keep',function(){return new Promise(function(){});}).catch(function(){window.__dshLockHeld=0;});" +
            "}" +
            "if(!window.__dshAud){" +
            "var AC=window.AudioContext||window.webkitAudioContext;" +
            "if(AC){" +
            "var ac=new AC();window.__dshAud=ac;" +
            "var osc=ac.createOscillator();var gn=ac.createGain();" +
            "gn.gain.value=0.0001;osc.frequency.value=1;" +
            "osc.connect(gn);gn.connect(ac.destination);" +
            "try{osc.start();}catch(e){}" +
            "if(ac.state==='suspended'&&ac.resume){try{ac.resume();}catch(e){}}" +
            "}" +
            "}" +
            "return 'ok';" +
            "}catch(e){return 'ERR:'+(e&&e.message?e.message:e);}" +
            "};" +
            "})();";

    private static final String STOP_VIDEO_JS =
            "(function(){try{" +
            "document.querySelectorAll('video').forEach(function(v){try{v.pause();v.muted=true;}catch(e){}});" +
            "if(!window.__dshVidGuard){window.__dshVidGuard=setInterval(function(){" +
            "document.querySelectorAll('video').forEach(function(v){try{if(!v.paused)v.pause();}catch(e){}});" +
            "},1000);}" +
            "}catch(e){}})()";

    private static final String RELEASE_VIDEO_JS =
            "(function(){try{if(window.__dshVidGuard){clearInterval(window.__dshVidGuard);window.__dshVidGuard=null;}}catch(e){}})()";

    private final WebView web;
    private final Logs logs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private SendEngine.EventListener listener;
    private boolean mediaEnabled = false;
    private boolean keepAliveJs = false;

    @SuppressLint("SetJavaScriptEnabled")
    public WebViewEngine(WebView web, Logs logs) {
        this.web = web;
        this.logs = logs;
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(true);
        s.setUserAgentString(UA);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setAllowFileAccess(false);
        s.setBlockNetworkImage(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);

        web.setBackgroundColor(0xFF000000);
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                String msg = m == null ? null : m.message();
                if (msg != null && msg.startsWith("[DSH]")) logs.add(msg);
                else if (msg != null && (msg.indexOf("禁言") >= 0 || msg.indexOf("发送") >= 0
                        || msg.indexOf("登录") >= 0 || msg.indexOf("chatres") >= 0
                        || msg.indexOf("MuteStatus") >= 0)) {
                    logs.add("页面console: " + clip(msg, 120));
                }
                if (listener != null && msg != null) listener.onConsole(msg);
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                logs.add("页面已加载: " + url);
                if (url != null && url.startsWith("http")) {
                    view.evaluateJavascript(HELPERS_JS, null);
                    if (keepAliveJs) view.evaluateJavascript(
                            "(typeof window.__dshKeep==='function')?window.__dshKeep():'no'", null);
                    if (mediaEnabled) view.evaluateJavascript(RELEASE_VIDEO_JS, null);
                    else view.evaluateJavascript(STOP_VIDEO_JS, null);
                }
                if (listener != null) listener.onPageFinished(url);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request != null && request.isForMainFrame()) {
                    String d = error != null && error.getDescription() != null
                            ? error.getDescription().toString() : "?";
                    logs.add("加载失败: " + d);
                    if (listener != null) listener.onLoadError(d);
                }
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                try {
                    if (!mediaEnabled && request != null && request.getUrl() != null) {
                        String u = request.getUrl().toString().toLowerCase(Locale.US);
                        if (isBlockedMedia(u)) {
                            return new WebResourceResponse("text/plain", "utf-8",
                                    new ByteArrayInputStream(new byte[0]));
                        }
                    }
                } catch (Exception ignored) {}
                return null;
            }
        });
    }

    private static boolean isBlockedMedia(String u) {
        int q = u.indexOf('?');
        String path = q >= 0 ? u.substring(0, q) : u;
        return path.endsWith(".flv") || path.endsWith(".m3u8") || path.endsWith(".ts")
                || path.endsWith(".mp4") || path.endsWith(".webm")
                || path.endsWith(".woff") || path.endsWith(".woff2")
                || path.endsWith(".ttf") || path.endsWith(".otf");
    }

    @Override
    public void loadUrl(String url) {
        logs.add("打开页面: " + url);
        web.loadUrl(url);
    }

    @Override
    public String currentUrl() {
        return web.getUrl();
    }

    @Override
    public boolean isLoggedIn() {
        String c = CookieManager.getInstance().getCookie("https://www.douyu.com");
        if (c == null) return false;
        if (c.contains("acf_auth=")) return true;
        return c.contains("acf_uid=") && c.contains("acf_username=");
    }

    @Override
    public void setMediaEnabled(boolean enabled) {
        if (mediaEnabled == enabled) return;
        mediaEnabled = enabled;
        web.getSettings().setBlockNetworkImage(!enabled);
        String u = web.getUrl();
        if (u != null && u.startsWith("http")) {
            logs.add(enabled ? "直播画面：开（会加载视频）" : "直播画面：关");
            web.reload();
        }
    }

    @Override
    public boolean isMediaEnabled() {
        return mediaEnabled;
    }

    @Override
    public void setKeepAliveJs(boolean on) {
        if (keepAliveJs == on) return;
        keepAliveJs = on;
        logs.add(on ? "后台保活脚本：开（Web Locks + 静音音频，防后台冻结）" : "后台保活脚本：关");
        web.evaluateJavascript(on
                ? "(typeof window.__dshKeep==='function')?window.__dshKeep():'no'"
                : "null", null);
    }

    @Override
    public void sendDanmu(final String text, final long verifyMs, final SendCallback cb) {
        String js = "(function(){try{"
                + "if(typeof window.__dshSend!=='function'){" + HELPERS_JS + "}"
                + "return String(window.__dshSend(" + JSONObject.quote(text) + "));"
                + "}catch(e){return 'ERR:'+(e&&e.message?e.message:e);}})()";
        web.evaluateJavascript(js, new android.webkit.ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                String s = unquote(value);
                logs.add("发送脚本 → " + s);
                if (s.startsWith("clicked")) {
                    int base = 0;
                    int bar = s.indexOf('|');
                    if (bar >= 0) {
                        try { base = Integer.parseInt(s.substring(bar + 1).trim()); } catch (Throwable ignored) { }
                    }
                    final int baseMatch = base;
                    if (verifyMs <= 0) {
                        logs.add("未开启发送确认，按发送间隔发送下一句");
                        if (cb != null) cb.onResult("clicked");
                        return;
                    }
                    final long deadlineAt = System.currentTimeMillis() + verifyMs;
                    long first = Math.min(5000L, verifyMs);
                    main.postDelayed(new Runnable() {
                        @Override public void run() { verifySend(cb, text, baseMatch, deadlineAt); }
                    }, first);
                } else if (cb != null) {
                    cb.onResult(s);
                }
            }
        });
    }

    /**
     * 确认时间跟随发送间隔：点击后先等 min(5s, 间隔)，之后每 2s 查一次，直到间隔用尽。
     * 列表里出现这条消息 → clicked；到时间仍没出现 → unseen|原因；输入框没清空 → blocked|原因。
     */
    private void verifySend(final SendCallback cb, final String text, final int baseMatch, final long deadlineAt) {
        String js = "(function(){try{var s=String(window.__dshState?window.__dshState():'');"
                + "var m=(typeof window.__dshMatch==='function')?window.__dshMatch(" + JSONObject.quote(text) + "):-1;"
                + "return s+'@@'+m;}"
                + "catch(e){return 'ERR:'+(e&&e.message?e.message:e);}})()";
        web.evaluateJavascript(js, new android.webkit.ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                String raw = unquote(value);
                String st = raw;
                int matchedCount = -1;
                int at = raw.indexOf("@@");
                if (at >= 0) {
                    st = raw.substring(0, at);
                    try { matchedCount = Integer.parseInt(raw.substring(at + 2).trim()); } catch (Throwable ignored) { }
                }
                String brief = describeState(st);
                boolean cleared = false;
                boolean err = st == null || st.startsWith("ERR");
                if (!err) {
                    try {
                        JSONObject o = new JSONObject(st);
                        String t = o.optString("txt", "");
                        cleared = t.length() == 0;
                    } catch (Throwable ignored) {
                    }
                }
                boolean matched = !err && matchedCount >= 0 && matchedCount > baseMatch;
                long now = System.currentTimeMillis();
                if (!matched && !err && now < deadlineAt) {
                    long delay = Math.min(2000L, Math.max(500L, deadlineAt - now));
                    main.postDelayed(new Runnable() {
                        @Override public void run() { verifySend(cb, text, baseMatch, deadlineAt); }
                    }, delay);
                    return;
                }
                logs.add("发送后状态 → " + brief + " ｜列表命中 " + matchedCount + "/" + baseMatch);
                if (cb == null) return;
                if (matched) cb.onResult("clicked");
                else if (cleared && !err) cb.onResult("unseen|" + brief);
                else cb.onResult("blocked|" + brief);
            }
        });
    }

    /** 根据页面状态判定「发送按钮为什么是灰的」，给出明确原因。 */
    public static String diagnoseGray(String stateJson) {
        if (stateJson == null || stateJson.length() == 0) return "页面禁用发送（无状态）";
        StringBuilder sb = new StringBuilder();
        try {
            JSONObject o = new JSONObject(stateJson);
            int st = o.optInt("st", -1);
            if (st == 1) add(sb, "页面登录已失效（未登录），请重新扫码登录");
            else if (st == 2) add(sb, "页面要求验证手机号");
            else if (st == 3) {
                String mr = o.optString("mr", "");
                add(sb, "直播间被禁言" + (mr.length() > 0 ? "（" + clip(mr, 24) + "）" : ""));
            } else if (st == 4) add(sb, "粉丝专场，需粉丝牌/办卡");
            else if (st > 4) add(sb, "账号状态异常（status=" + st + "）");
            if (o.optInt("rm", 0) == 1) add(sb, "房间被禁言");
            if (o.optInt("mm", 0) == 1) add(sb, "弹幕禁言（isMsgMute）");
            if (o.optInt("de", 0) > 0) add(sb, "弹幕连接异常（dataError=1，可能被顶号或断线）");
            if (o.optInt("fe", 0) == 1) add(sb, "弹幕连接已失效（需重连）");
            if (o.optInt("pd", 0) == 1) add(sb, "上一次发送仍在处理中");
            String cl = o.optString("cl", "");
            if (cl.length() > 0) {
                String[] a = cl.split(":");
                int lt = a.length > 0 ? parseIntSafe(a[0]) : 0;
                int sl = a.length > 1 ? parseIntSafe(a[1]) : 0;
                int fo = a.length > 2 ? parseIntSafe(a[2]) : 0;
                if (lt == 4) add(sb, "当前信用分低，暂不可发言");
                else if ((lt == 1 || lt == 3) && fo == 0) add(sb, "阳光信用分<" + sl + "，关注主播后可发言");
            }
            int cd = Math.max(o.optInt("cd", 0), o.optInt("cr", 0));
            if (cd > 0) add(sb, "发送冷却中（剩" + cd + "秒）");
        } catch (Throwable e) {
            return "页面禁用发送（状态解析失败）";
        }
        if (sb.length() == 0) return "页面禁用发送（未匹配到常见原因，查看日志里的状态）";
        return sb.toString();
    }

    private static void add(StringBuilder sb, String part) {
        if (sb.length() > 0) sb.append('；');
        sb.append(part);
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable e) {
            return 0;
        }
    }

    private static String describeState(String st) {
        if (st == null) return "";
        try {
            JSONObject o = new JSONObject(st);
            StringBuilder sb = new StringBuilder();
            String btn = o.optString("btn", "");
            if (btn.length() > 0) sb.append(btn.indexOf("is-gray") >= 0 ? "按钮灰色 " : "按钮可用 ");
            if (o.has("h")) sb.append(o.optInt("h", 0) == 1 ? "页面已初始化 " : "页面未初始化 " );
            String vs = o.optString("vs", "");
            if (vs.length() > 0) sb.append("visible".equals(vs) ? "页面在前台 " : "页面被隐藏 ");
            if (o.optInt("rc", 0) == 1) sb.append("有断线重连提示 ");
            if (o.optInt("pd", 0) == 1) sb.append("发送处理中 ");
            if (o.optInt("de", 0) > 0) sb.append("dataError=").append(o.optInt("de", 0)).append(' ');
            if (o.optInt("fe", 0) == 1) sb.append("socket失效 ");
            String mute = o.optString("mute", "");
            if (mute.length() > 0) sb.append("提示:").append(mute).append(' ');
            String txt = o.optString("txt", "");
            sb.append(txt.length() == 0 ? "输入框已清空 " : ("输入框还有:" + clip(txt, 24) + " "));
            sb.append("列表").append(o.optInt("n", 0)).append("条 ");
            sb.append("cookie标志").append(o.optInt("ck", 0)).append(' ');
            JSONArray last = o.optJSONArray("last");
            if (last != null && last.length() > 0) {
                for (int i = last.length() - 1; i >= 0; i--) {
                    sb.append("｜").append(clip(last.optString(i, ""), 30));
                }
            }
            return clip(sb.toString().trim(), 260);
        } catch (Throwable e) {
            return clip(st, 200);
        }
    }

    private static String clip(String s, int n) {
        if (s == null) return "";
        s = s.replace('\n', ' ').replace('\r', ' ');
        return s.length() <= n ? s : s.substring(0, n) + "…";
    }

    private static String unquote(String raw) {
        if (raw == null || raw.equals("null")) return "";
        if (raw.startsWith("\"")) {
            try {
                Object o = new JSONTokener(raw).nextValue();
                if (o instanceof String) return (String) o;
            } catch (Throwable ignored) {
            }
        }
        return raw;
    }

    @Override
    public void evalJs(final String code, final EvalCallback cb) {
        String wrapped = "(function(){try{return eval(" + JSONObject.quote(code)
                + ");}catch(e){return 'ERR: ' + (e && e.message ? e.message : e);}})()";
        web.evaluateJavascript(wrapped, new android.webkit.ValueCallback<String>() {
            @Override
            public void onReceiveValue(String r) {
                if (cb != null) cb.onResult(r);
            }
        });
    }

    @Override
    public void setEventListener(SendEngine.EventListener l) {
        this.listener = l;
    }

    public void evalRaw(String js, android.webkit.ValueCallback<String> cb) {
        web.evaluateJavascript(js, cb);
    }

    public void _warm() {
        // touch main handler so it is never considered unused
        main.post(new Runnable() { @Override public void run() {} });
    }

    public WebView web() {
        return web;
    }

    public void destroy() {
        if (web != null) {
            try {
                web.stopLoading();
                web.destroy();
            } catch (Exception ignored) {}
        }
    }
}
