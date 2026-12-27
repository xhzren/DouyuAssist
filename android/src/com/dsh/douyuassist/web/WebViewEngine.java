package com.dsh.douyuassist.web;

import android.annotation.SuppressLint;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import com.dsh.douyuassist.util.Logs;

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
            // A color-wait response occurs only before touching the input or Send.
            // The host owns the two short, cancellable waits for the panel and selection.
            "var fan = null; " +
            "function usable(node) { " +
            "  if (!node || !node.getClientRects().length || " +
            "      node.closest('.is-lock,.is-locked,.is-disabled,[disabled],[aria-disabled=true],[inert],[hidden]')) return false; " +
            "  var style = window.getComputedStyle(node); " +
            "  return style.visibility === 'visible' && style.pointerEvents !== 'none' && style.opacity !== '0'; " +
            "} " +
            "function finishColor(note) { " +
            "  if (fan) { " +
            "    fan.done = true; " +
            "    if (fan.opened && fan.root) { " +
            "      try { " +
            "        var close = fan.root.querySelector('.AssembleExpressHeader-close'); " +
            "        if (usable(close)) close.click(); " +
            "      } catch (ignore) {} " +
            "    } " +
            "  } " +
            "  try { console.log('[DSH] 粉丝弹幕：' + note); } catch (ignore) {} " +
            "  return false; " +
            "} " +
            "function preferBlue(input, step) { " +
            "  try { " +
            "    if (!step) { " +
            "      var chat = input.closest && input.closest('.Chat'); " +
            "      if (!chat) return false; " +
            "      var root = chat.querySelector('.ChatToolBar .ChatFansBarrage'); " +
            "      if (fan && fan.done && fan.root === root && fan.room === location.pathname) return false; " +
            "      fan = {input: input, root: root, room: location.pathname}; " +
            "    } " +
            "    var box = fan.root; " +
            "    var toggle = box && box.querySelector('.FansBarrageSwitcher[title=\"粉丝弹幕\"]'); " +
            "    if (!usable(toggle)) return finishColor('入口不可用，沿用当前颜色'); " +
            "    if (toggle.classList.contains('is-color02')) return finishColor('已选蓝色'); " +
            "    var list = box.querySelector('.ChatFansBarragePop .FansBarrageColor'); " +
            "    if (!step && !usable(list)) { " +
            "      fan.opened = true; " +
            "      toggle.click(); " +
            "      return true; " +
            "    } " +
            "    var blue = usable(list) && list.querySelector('.FansBarrageColor-item-colorwrap.is-color02'); " +
            "    var item = blue && blue.closest('.FansBarrageColor-item'); " +
            "    if (item && item.classList.contains('is-selected')) return finishColor('已选蓝色'); " +
            "    if (fan.picked) return finishColor('蓝色未确认，沿用当前颜色'); " +
            "    if (!item || !usable(item) || !usable(blue)) return finishColor('蓝色锁定或不可用，沿用当前颜色'); " +
            "    fan.picked = true; " +
            "    blue.click(); " +
            "    return true; " +
            "  } catch (ignore) { " +
            "    return finishColor('选色不可用，沿用当前颜色'); " +
            "  } " +
            "} " +
            "window.__dshSend=function(t,verifyMs,step){" +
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
            "return 'gray|'+window.__dshState();" +
            "}" +
            "if(step&&(!fan||fan.input!==el||fan.room!==location.pathname))return 'notready';" +
            "if(preferBlue(el,step))return 'color-wait';" +
            "var c0=(typeof window.__dshMatch==='function')?window.__dshMatch(t):0;" +
            "el.focus();" +
            "if(el.tagName==='TEXTAREA'||el.tagName==='INPUT'){el.value=t;el.dispatchEvent(new Event('input',{bubbles:true}));}" +
            "else{el.innerText=t;el.dispatchEvent(new InputEvent('input',{bubbles:true,inputType:'insertText',data:t}));}" +
            "window.__dshReceipt=null;" +
            "if(verifyMs)window.__dshTrackInput(el,t,c0);" +
            "window.__dshWatch(t,c0,verifyMs);" +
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
            "function clean(s){return String(s||'').replace(/[\\u200b\\ufeff]/g,'').replace(/\\s+/g,' ').trim();}" +
            "function value(el){return clean('value' in el?el.value:el.innerText);}" +
            "function contains(row,key){return !!key&&clean(row.textContent||row.innerText).indexOf(key)>=0;}" +
            "window.__dshMatch=function(t){" +
            "try{var key=clean(t),items=document.querySelectorAll('.Barrage-list li'),n=0;" +
            "for(var i=0;i<items.length;i++){if(contains(items[i],key))n++;}" +
            "return n;}catch(e){return -1;}" +
            "};" +
            // A fixed-length chat list may replace a matching row without changing
            // the total count. Watch row additions and nested text changes during this check.
            "window.__dshWatch=function(t,base,ms){" +
            "if(window.__dshStopWatch)window.__dshStopWatch();" +
            "window.__dshSeen=null;" +
            "var list=document.querySelector('.Barrage-list');" +
            "if(!ms||!list||typeof MutationObserver==='undefined')return;" +
            "var key=clean(t);" +
            "var stop=function(){observer.disconnect();clearTimeout(timer);window.__dshStopWatch=null;};" +
            "var observer=new MutationObserver(function(changes){" +
            "for(var i=0;i<changes.length;i++){" +
            "var change=changes[i],nodes=change.type==='characterData'?[change.target]:change.addedNodes;" +
            "for(var j=0;j<nodes.length;j++){" +
            "var node=nodes[j],item=node.nodeType===3?node.parentElement:node;" +
            "if(!item)continue;" +
            "var row=item.nodeName==='LI'?item:item.closest&&item.closest('li');" +
            "if(!row||!contains(row,key))continue;" +
            "if(item!==row&&!contains(node,key))continue;" +
            "window.__dshSeen={text:t,count:base+1};stop();return;" +
            "}}});" +
            "var timer=setTimeout(stop,ms);" +
            "window.__dshStopWatch=stop;" +
            "observer.observe(list,{childList:true,subtree:true,characterData:true});" +
            "};" +
            "window.__dshCheck=function(t){" +
            "var seen=window.__dshSeen;" +
            "return seen&&seen.text===t?seen.count:window.__dshMatch(t);" +
            "};" +
            // A cleared, previously filled input is weaker evidence than a list echo.
            // Only accept it on this document, in the same room, with a healthy chat.
            "window.__dshTrackInput=function(input,text,base){" +
            "var path=location.pathname,filled=!!clean(text)&&value(input)===clean(text);" +
            "window.__dshReceipt=function(t,b){" +
            "if(t!==text||b!==base||location.pathname!==path)return 'changed';" +
            "var count=window.__dshCheck(t);" +
            "if(count<0)return 'unknown';" +
            "if(count>base)return 'matched';" +
            "if(!filled||document.querySelector('.ChatSend-txt')!==input)return 'changed';" +
            "if(value(input))return 'retained';" +
            "var chat=window.__dshChat(),sv=chat&&chat.chatSendServices;" +
            "if(!sv||!chat.props||!chat.state||!document.querySelector('.ChatSend-button'))return 'unavailable';" +
            "if(+chat.props.dataError>0||sv.isFatalSocketError||document.querySelector('a.js-danmu-reconnect'))return 'offline';" +
            "var limit=+(chat.props.creditLimit||{}).limitType;" +
            "if(+chat.props.status>0||chat.state.isRoomMute||sv.isMsgMute||limit===4||" +
            "((limit===1||limit===3)&&!chat.props.followed))return 'restricted';" +
            "if(sv.isPendingSend)return 'pending';" +
            "return sv.isNormalStatus?'cleared':'unavailable';" +
            "};" +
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
    private volatile boolean mediaEnabled = false;
    private long generation;
    private boolean destroyed;

    @SuppressLint("SetJavaScriptEnabled")
    public WebViewEngine(WebView web, Logs logs, final Runnable rendererGone) {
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
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                if (destroyed) return true;
                logs.add(detail.didCrash() ? "WebView 渲染进程崩溃" : "系统已回收 WebView 渲染进程");
                cancelPending();
                rendererGone.run();
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (destroyed) return;
                super.onPageFinished(view, url);
                logs.add("页面已加载: " + url);
                if (url != null && url.startsWith("http")) {
                    view.evaluateJavascript(HELPERS_JS, null);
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
    public void cancelPending() {
        generation++;
        main.removeCallbacksAndMessages(null);
    }

    // This Handler only owns the active probe, evaluation and verification.
    // A late result must never complete the next attempt.
    private void evaluate(String script, long timeoutMs, final EvalCallback callback) {
        cancelPending();
        final long token = generation;
        final Runnable timeout = new Runnable() {
            @Override public void run() {
                if (generation != token) return;
                generation++;
                callback.onResult(null);
            }
        };
        main.postDelayed(timeout, timeoutMs);
        try {
            web.evaluateJavascript(script, new android.webkit.ValueCallback<String>() {
                @Override public void onReceiveValue(String value) {
                    if (generation != token || destroyed) return;
                    main.removeCallbacks(timeout);
                    generation++;
                    callback.onResult(value);
                }
            });
        } catch (RuntimeException e) {
            main.removeCallbacks(timeout);
            timeout.run();
        }
    }

    @Override
    public void probe(final EvalCallback cb) {
        evaluate("document.readyState", 8000L, new EvalCallback() {
            @Override public void onResult(String value) { cb.onResult(unquote(value)); }
        });
    }

    @Override
    public void sendDanmu(final String text, final long verifyMs, final SendCallback cb) {
        sendWithColor(text, verifyMs, cb, 0);
    }

    private void sendWithColor(final String text, final long verifyMs, final SendCallback cb, final int step) {
        String js = "(function(){try{"
                + "if(typeof window.__dshSend!=='function'){" + HELPERS_JS + "}"
                + "return String(window.__dshSend(" + JSONObject.quote(text) + "," + verifyMs + "," + step + "));"
                + "}catch(e){return 'ERR:'+(e&&e.message?e.message:e);}})()";
        evaluate(js, 15000L, new EvalCallback() {
            @Override public void onResult(String value) {
                String result = unquote(value);
                if (result.isEmpty()) result = "unknown";
                if ("color-wait".equals(result) && step < 2) {
                    // Cancelled with all other callbacks on pause, stop or navigation.
                    main.postDelayed(new Runnable() {
                        @Override public void run() { sendWithColor(text, verifyMs, cb, step + 1); }
                    }, 250L);
                    return;
                }
                logs.add("发送脚本 → " + clip(result, 120));
                if (!result.startsWith("clicked|")) {
                    cb.onResult(result);
                    return;
                }
                if (verifyMs <= 0) {
                    cb.onResult("unchecked");
                    return;
                }
                final int base;
                try { base = Integer.parseInt(result.substring(8)); }
                catch (NumberFormatException e) { cb.onResult("unknown"); return; }
                if (base < 0) { cb.onResult("unknown"); return; }
                final long deadline = SystemClock.elapsedRealtime() + verifyMs;
                main.postDelayed(new Runnable() {
                    @Override public void run() { verifySend(cb, text, base, deadline); }
                }, Math.min(5000L, verifyMs));
            }
        });
    }

    private void verifySend(final SendCallback cb, final String text, final int base, final long deadline) {
        String js = "(typeof window.__dshReceipt==='function')?window.__dshReceipt("
                + JSONObject.quote(text) + "," + base + "):'unknown'";
        evaluate(js, 10000L, new EvalCallback() {
            @Override public void onResult(String value) {
                String receipt = unquote(value);
                if ("matched".equals(receipt)) { cb.onResult("clicked"); return; }
                if (receipt.isEmpty() || "unknown".equals(receipt)) { cb.onResult("unknown"); return; }
                long remaining = deadline - SystemClock.elapsedRealtime();
                if (remaining <= 0) {
                    logs.add("列表未匹配，页面检查结果 " + clip(receipt, 24));
                    cb.onResult("cleared".equals(receipt) ? "cleared" : "unseen");
                    return;
                }
                main.postDelayed(new Runnable() {
                    @Override public void run() { verifySend(cb, text, base, deadline); }
                }, Math.min(2000L, remaining));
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
        evaluate(wrapped, 15000L, cb);
    }

    @Override
    public void setEventListener(SendEngine.EventListener l) {
        this.listener = l;
    }

    public void evalRaw(String js, android.webkit.ValueCallback<String> cb) {
        web.evaluateJavascript(js, cb);
    }

    public WebView web() {
        return web;
    }

    public void destroy() {
        if (destroyed) return;
        destroyed = true;
        cancelPending();
        listener = null;
        android.view.ViewParent parent = web.getParent();
        if (parent instanceof android.view.ViewGroup) ((android.view.ViewGroup) parent).removeView(web);
        web.destroy();
    }
}
