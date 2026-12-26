'use strict';

const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright-core');
const HELPERS = require('./helpers');

const UA = 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36';
const LOGIN_URL = 'https://www.douyu.com/member/login';

const STOP_VIDEO_JS = "(function(){try{document.querySelectorAll('video').forEach(function(v){try{v.pause();v.muted=true;}catch(e){}});if(!window.__dshVidGuard){window.__dshVidGuard=setInterval(function(){document.querySelectorAll('video').forEach(function(v){try{if(!v.paused)v.pause();}catch(e){}});},1000);}}catch(e){}})()";
const RELEASE_VIDEO_JS = "(function(){try{if(window.__dshVidGuard){clearInterval(window.__dshVidGuard);window.__dshVidGuard=null;}}catch(e){}})()";

function clip(s, n) {
  if (s == null) return '';
  s = String(s).replace(/[\n\r]/g, ' ');
  return s.length <= n ? s : s.substring(0, n) + '…';
}

// 页面卡死时 page.evaluate 可能永远不返回，用超时兜底，避免任务一直挂在「发送中」
function withTimeout(p, ms, label) {
  return new Promise((resolve, reject) => {
    let settled = false;
    const timer = setTimeout(() => {
      if (!settled) { settled = true; reject(new Error((label || 'evaluate') + ' timeout ' + ms + 'ms')); }
    }, ms);
    p.then((v) => { if (!settled) { settled = true; clearTimeout(timer); resolve(v); } },
      (e) => { if (!settled) { settled = true; clearTimeout(timer); reject(e); } });
  });
}

class Engine {
  constructor(opts) {
    this.dataDir = opts.dataDir;
    this.logs = opts.logs;
    this.onEvent = opts.onEvent || function () {};
    this.browser = null;
    this.context = null;
    this.pages = new Map();
    this.mediaEnabled = false;
    this.keepAlive = false;
    this.storagePath = path.join(this.dataDir, 'storage.json');
    this._routed = false;
    this.isLoggedInCached = false;
  }

  async start() {
    this.browser = await chromium.launch({
      executablePath: process.env.CHROME_PATH || '/usr/bin/chromium-browser',
      headless: true,
      args: ['--no-sandbox', '--disable-dev-shm-usage', '--disable-gpu',
        '--autoplay-policy=no-user-gesture-required', '--window-size=1280,800']
    });
    const opts = { viewport: { width: 1280, height: 800 }, userAgent: UA, locale: 'zh-CN' };
    if (fs.existsSync(this.storagePath)) {
      try { opts.storageState = this.storagePath; } catch (e) { /* ignore */ }
    }
    this.context = await this.browser.newContext(opts);
    this.pages = new Map();
    await this.ensurePage('main');
    await this._applyMediaRoute();
  }

  pageLabel(key) {
    return key === 'main' ? '' : String(key).replace(/^room:/, '');
  }

  logFor(key, text) {
    const lb = this.pageLabel(key);
    this.logs.add(lb ? '[' + lb + '] ' + text : text);
  }

  async ensurePage(key) {
    if (this.pages.has(key)) return this.pages.get(key).page;
    const page = await this.context.newPage();
    page.on('console', (m) => {
      try {
        const msg = m.text();
        if (msg.startsWith('[DSH]')) this.logFor(key, msg);
        else if (/禁言|发送|登录|chatres|MuteStatus/.test(msg)) this.logFor(key, '页面console: ' + clip(msg, 120));
        this.onEvent('console', { key, msg });
      } catch (e) { /* ignore */ }
    });
    page.on('load', () => {
      const url = page.url();
      this.logFor(key, '页面已加载: ' + url);
      this._inject(key).catch(() => {});
      this.onEvent('pageFinished', { key, url });
    });
    page.on('crash', () => this.logFor(key, '页面崩溃'));
    this.pages.set(key, { page });
    return page;
  }

  pageOf(key) {
    const e = this.pages.get(key || 'main');
    return e ? e.page : null;
  }

  async closePage(key) {
    const e = this.pages.get(key);
    if (!e) return;
    this.pages.delete(key);
    try { await e.page.close(); } catch (err) { /* ignore */ }
  }

  async closeRoomPages() {
    for (const key of Array.from(this.pages.keys())) {
      if (key !== 'main') await this.closePage(key);
    }
  }

  async _inject(key) {
    const page = this.pageOf(key);
    if (!page) return;
    try {
      await page.evaluate(HELPERS);
      if (key === 'main') {
        if (this.keepAlive) await page.evaluate("(typeof window.__dshKeep==='function')?window.__dshKeep():'no'");
        await page.evaluate(this.mediaEnabled ? RELEASE_VIDEO_JS : STOP_VIDEO_JS);
      } else {
        await page.evaluate(STOP_VIDEO_JS);
      }
    } catch (e) { /* ignore */ }
  }

  async _applyMediaRoute() {
    try {
      if (this._routed) { await this.context.unroute('**/*'); this._routed = false; }
      if (!this.mediaEnabled) {
        await this.context.route('**/*', (route) => {
          const u = route.request().url().toLowerCase();
          const p = u.split('?')[0];
          if (/\.(flv|m3u8|ts|mp4|webm)$/.test(p)) return route.abort();
          return route.continue();
        });
        this._routed = true;
      }
    } catch (e) { /* ignore */ }
  }

  currentUrl(key) {
    const page = this.pageOf(key || 'main');
    return page ? page.url() : '';
  }

  async loadUrl(url, key) {
    const k = key || 'main';
    try {
      const page = await this.ensurePage(k);
      this.logFor(k, '打开页面: ' + url);
      await page.goto(url, { waitUntil: 'domcontentloaded', timeout: 60000 });
      return true;
    } catch (e) {
      this.logFor(k, '加载失败: ' + (e && e.message ? e.message : e));
      return false;
    }
  }

  async waitLoad(key, timeoutMs) {
    const page = this.pageOf(key || 'main');
    if (!page) return;
    try { await page.waitForLoadState('load', { timeout: timeoutMs || 25000 }); } catch (e) { /* ignore */ }
  }

  async checkLoggedIn() {
    try {
      const cookies = await this.context.cookies('https://www.douyu.com');
      const m = {};
      for (const c of cookies) m[c.name] = c.value;
      return !!m.acf_auth || (!!m.acf_uid && !!m.acf_username);
    } catch (e) { return false; }
  }

  async saveState() {
    try { await this.context.storageState({ path: this.storagePath }); } catch (e) { /* ignore */ }
  }

  async logout() {
    try {
      await this.context.clearCookies();
      await this.closeRoomPages();
      const page = this.pageOf('main');
      if (page) {
        try { await page.goto('https://www.douyu.com/', { waitUntil: 'domcontentloaded', timeout: 30000 }); } catch (e) { /* ignore */ }
      }
      await this.saveState();
    } catch (e) { /* ignore */ }
  }

  async setMediaEnabled(enabled) {
    if (this.mediaEnabled === enabled) return;
    this.mediaEnabled = enabled;
    this.logs.add(enabled ? '直播画面：开（会加载视频）' : '直播画面：关');
    await this._applyMediaRoute();
    try { if (this.pageOf('main')) await this.pageOf('main').reload({ waitUntil: 'domcontentloaded', timeout: 60000 }); } catch (e) { /* ignore */ }
  }

  async setKeepAlive(on) {
    if (this.keepAlive === on) return;
    this.keepAlive = on;
    this.logs.add(on ? '后台保活脚本：开' : '后台保活脚本：关');
    try {
      if (this.pageOf('main')) await this.pageOf('main').evaluate("(typeof window.__dshKeep==='function')?window.__dshKeep():'no'");
    } catch (e) { /* ignore */ }
  }

  async getQr() {
    try {
      const u = this.currentUrl('main');
      if (!(u.indexOf('passport.douyu.com') >= 0 || u.indexOf('/member/login') >= 0)) {
        await this.loadUrl(LOGIN_URL, 'main');
        await this.waitLoad('main', 15000);
      }
      for (let i = 0; i < 24; i++) {
        const data = await this.pageOf('main').evaluate(() => {
          const sels = ['.qrcode-img canvas', '.scancode-login canvas', '.js-qrcode-con canvas', 'canvas'];
          for (const s of sels) {
            const c = document.querySelector(s);
            if (c && c.width > 40) {
              try { return c.toDataURL('image/png'); } catch (e) { /* ignore */ }
            }
          }
          return null;
        }).catch(() => null);
        if (data) return data;
        await new Promise((r) => setTimeout(r, 600));
      }
    } catch (e) { /* ignore */ }
    return null;
  }

  async refreshQr() {
    try {
      await this.pageOf('main').evaluate(() => {
        const b = document.querySelector('.js-qrcode-refresh') || document.querySelector('.fresh-btn');
        if (b) b.click();
      });
      await new Promise((r) => setTimeout(r, 1500));
    } catch (e) { /* ignore */ }
    return this.getQr();
  }

  async sendDanmu(key, text, verifyMs, cb) {
    const k = key || 'main';
    let s = '';
    try {
      const page = await this.ensurePage(k);
      s = String(await withTimeout(page.evaluate(([t, helpers]) => {
        try {
          if (typeof window.__dshSend !== 'function') { eval(helpers); }
          return String(window.__dshSend(t));
        } catch (e) { return 'ERR:' + (e && e.message ? e.message : e); }
      }, [text, HELPERS]), 15000, 'send-eval'));
    } catch (e) {
      const m = e && e.message ? e.message : String(e);
      if (/timeout/i.test(m)) s = 'timeout';
      else if (/Execution context|Cannot find context|navigat|Target closed|detached/i.test(m)) s = 'notready';
      else s = 'ERR:' + m;
    }
    this.logFor(k, '发送脚本 → ' + s);
    if (s.startsWith('clicked')) {
      let base = 0;
      const bar = s.indexOf('|');
      if (bar >= 0) { const n = parseInt(s.substring(bar + 1).trim(), 10); if (Number.isFinite(n)) base = n; }
      if (verifyMs <= 0) {
        this.logFor(k, '未开启发送确认，按发送间隔发送下一句');
        if (cb) cb('clicked');
        return;
      }
      const deadlineAt = Date.now() + verifyMs;
      const first = Math.min(5000, verifyMs);
      setTimeout(() => this._verifySend(k, cb, text, base, deadlineAt), first);
    } else if (cb) {
      cb(s);
    }
  }

  async _verifySend(key, cb, text, baseMatch, deadlineAt) {
    let raw = '';
    try {
      const page = await this.ensurePage(key);
      raw = String(await withTimeout(page.evaluate((t) => {
        try {
          const s = String(window.__dshState ? window.__dshState() : '');
          const m = (typeof window.__dshMatch === 'function') ? window.__dshMatch(t) : -1;
          return s + '@@' + m;
        } catch (e) { return 'ERR:' + (e && e.message ? e.message : e); }
      }, text), 10000, 'verify-eval'));
    } catch (e) {
      raw = 'ERR:' + (e && e.message ? e.message : e);
    }
    let st = raw;
    let matchedCount = -1;
    const at = raw.indexOf('@@');
    if (at >= 0) {
      st = raw.substring(0, at);
      const n = parseInt(raw.substring(at + 2).trim(), 10);
      if (Number.isFinite(n)) matchedCount = n;
    }
    const brief = this.describeState(st);
    let cleared = false;
    const err = !st || st.startsWith('ERR');
    if (!err) {
      try { const o = JSON.parse(st); cleared = String(o.txt == null ? '' : o.txt).length === 0; } catch (e) { /* ignore */ }
    }
    const matched = !err && matchedCount >= 0 && matchedCount > baseMatch;
    if (!matched && Date.now() < deadlineAt && (!err || Date.now() + 2000 < deadlineAt)) {
      const delay = Math.min(2000, Math.max(500, deadlineAt - Date.now()));
      setTimeout(() => this._verifySend(key, cb, text, baseMatch, deadlineAt), delay);
      return;
    }
    this.logFor(key, '发送后状态 → ' + brief + ' ｜列表命中 ' + matchedCount + '/' + baseMatch);
    if (!cb) return;
    if (matched) cb('clicked');
    else if (err) cb('blocked|' + brief);
    else if (cleared) cb('unseen|' + brief);
    else cb('blocked|' + brief);
  }

  async evalJs(key, code) {
    try {
      const page = await this.ensurePage(key || 'main');
      const r = await withTimeout(page.evaluate((c) => {
        try { return JSON.stringify(eval(c)); } catch (e) { return 'ERR: ' + (e && e.message ? e.message : e); }
      }, code), 15000, 'evaljs');
      return r;
    } catch (e) {
      return 'ERR: ' + (e && e.message ? e.message : e);
    }
  }

  async screenshot(key) {
    try {
      const page = this.pageOf(key || 'main');
      if (!page) return null;
      return await page.screenshot({ type: 'jpeg', quality: 60, timeout: 30000 });
    } catch (e) {
      this.logFor(key || 'main', '截图失败: ' + (e && e.message ? e.message : e));
      return null;
    }
  }

  describeState(st) {
    if (st == null) return '';
    try {
      const o = JSON.parse(st);
      let sb = '';
      const btn = o.btn == null ? '' : String(o.btn);
      if (btn.length > 0) sb += (btn.indexOf('is-gray') >= 0 ? '按钮灰色 ' : '按钮可用 ');
      if ('h' in o) sb += (o.h === 1 ? '页面已初始化 ' : '页面未初始化 ');
      const vs = o.vs == null ? '' : String(o.vs);
      if (vs.length > 0) sb += (vs === 'visible' ? '页面在前台 ' : '页面被隐藏 ');
      if ((o.rc || 0) === 1) sb += '有断线重连提示 ';
      if ((o.pd || 0) === 1) sb += '发送处理中 ';
      if ((o.de || 0) > 0) sb += 'dataError=' + o.de + ' ';
      if ((o.fe || 0) === 1) sb += 'socket失效 ';
      const mute = o.mute == null ? '' : String(o.mute);
      if (mute.length > 0) sb += '提示:' + mute + ' ';
      const txt = o.txt == null ? '' : String(o.txt);
      sb += (txt.length === 0 ? '输入框已清空 ' : ('输入框还有:' + clip(txt, 24) + ' '));
      sb += '列表' + (o.n || 0) + '条 ';
      sb += 'cookie标志' + (o.ck || 0) + ' ';
      const last = Array.isArray(o.last) ? o.last : [];
      for (let i = last.length - 1; i >= 0; i--) sb += '｜' + clip(last[i], 30);
      return clip(sb.trim(), 260);
    } catch (e) {
      return clip(st, 200);
    }
  }

  diagnoseGray(stateJson) {
    if (!stateJson) return '页面禁用发送（无状态）';
    const parts = [];
    try {
      const o = JSON.parse(stateJson);
      const st = o.st == null ? -1 : o.st;
      if (st === 1) parts.push('页面登录已失效（未登录），请重新扫码登录');
      else if (st === 2) parts.push('页面要求验证手机号');
      else if (st === 3) parts.push('直播间被禁言' + (o.mr ? '（' + clip(o.mr, 24) + '）' : ''));
      else if (st === 4) parts.push('粉丝专场，需粉丝牌/办卡');
      else if (st > 4) parts.push('账号状态异常（status=' + st + '）');
      if (o.rm === 1) parts.push('房间被禁言');
      if (o.mm === 1) parts.push('弹幕禁言（isMsgMute）');
      if ((o.de || 0) > 0) parts.push('弹幕连接异常（dataError=1，可能被顶号或断线）');
      if (o.fe === 1) parts.push('弹幕连接已失效（需重连）');
      if (o.pd === 1) parts.push('上一次发送仍在处理中');
      const cl = String(o.cl || '');
      if (cl.length > 0) {
        const a = cl.split(':');
        const lt = parseInt(a[0] || '0', 10) || 0;
        const sl = parseInt(a[1] || '0', 10) || 0;
        const fo = parseInt(a[2] || '0', 10) || 0;
        if (lt === 4) parts.push('当前信用分低，暂不可发言');
        else if ((lt === 1 || lt === 3) && fo === 0) parts.push('阳光信用分<' + sl + '，关注主播后可发言');
      }
      const cd = Math.max(o.cd || 0, o.cr || 0);
      if (cd > 0) parts.push('发送冷却中（剩' + cd + '秒）');
    } catch (e) {
      return '页面禁用发送（状态解析失败）';
    }
    if (parts.length === 0) return '页面禁用发送（未匹配到常见原因，查看日志里的状态）';
    return parts.join('；');
  }

  async close() {
    try { if (this.browser) await this.browser.close(); } catch (e) { /* ignore */ }
  }
}

module.exports = { Engine, clip };
