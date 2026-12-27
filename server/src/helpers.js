'use strict';

// Keep this page script in sync with Android WebViewEngine.HELPERS_JS.
module.exports =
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
