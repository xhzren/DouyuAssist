'use strict';

const fs = require('fs');
const path = require('path');
const { setTimeout: sleep } = require('node:timers/promises');
const { writeAtomic } = require('./store');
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
    this.chromium = opts.chromium;
    this.logs = opts.logs;
    this.onEvent = opts.onEvent || function () {};
    this.browser = null;
    this.context = null;
    this.pages = new Map();
    this.mediaEnabled = false;
    this.storagePath = path.join(this.dataDir, 'storage.json');
    this.isLoggedInCached = false;
  }

  async start() {
    if (this.context && this.browser?.isConnected()) return;
    const executablePath = process.env.CHROME_PATH ||
      ['/usr/bin/chromium-browser', '/usr/bin/chromium'].find(file => fs.existsSync(file));
    const chromium = this.chromium || require('playwright-core').chromium;
    const browser = await chromium.launch({
      executablePath, headless: true, timeout: 30000,
      args: ['--no-sandbox', '--disable-dev-shm-usage', '--disable-gpu',
        '--autoplay-policy=no-user-gesture-required', '--window-size=1280,800']
    });
    try {
      const opts = { viewport: { width: 1280, height: 800 }, userAgent: UA, locale: 'zh-CN' };
      if (fs.existsSync(this.storagePath)) {
        try {
          const data = JSON.parse(fs.readFileSync(this.storagePath, 'utf8'));
          if (!Array.isArray(data?.cookies) || !Array.isArray(data.origins)) throw new Error();
          opts.storageState = data;
        } catch {
          this.logs.add('登录状态文件无法解析，请重新扫码登录');
        }
      }
      const context = await withTimeout(browser.newContext(opts), 15000, 'newContext');
      this.browser = browser;
      this.context = context;
      browser.once('disconnected', () => this._disconnected(browser));
      context.once('close', () => this._disconnected(browser));
      await withTimeout(this._applyMediaRoute(), 15000, 'media route');
      await this.ensurePage('main');
      if (!browser.isConnected() || this.browser !== browser) throw new Error('浏览器断开');
    } catch (e) {
      if (this.browser === browser) this._reset();
      await withTimeout(browser.close(), 5000, 'close').catch(() => {});
      throw e;
    }
  }

  _reset() {
    this.browser = null;
    this.context = null;
    this.isLoggedInCached = false;
    this.pages.clear();
  }

  _disconnected(browser) {
    if (browser !== this.browser) return;
    this._reset();
    if (browser.isConnected()) browser.close().catch(() => {});
    this.onEvent('disconnected');
  }

  pageLabel(key) {
    return key === 'main' ? '' : String(key).replace(/^room:/, '');
  }

  logFor(key, text) {
    const lb = this.pageLabel(key);
    this.logs.add(lb ? '[' + lb + '] ' + text : text);
  }

  async ensurePage(key) {
    const existing = this.pages.get(key);
    if (existing && !existing.page?.isClosed()) return existing.ready;
    if (!this.context) throw new Error('浏览器未就绪');
    // Reserve the key before awaiting Playwright. Old page events must never
    // invalidate a replacement page that happens to have the same room key.
    const entry = {};
    this.pages.set(key, entry);
    entry.ready = withTimeout(this._openPage(key, entry), 15000, 'newPage').catch(e => {
      if (this.pages.get(key) === entry) this.pages.delete(key);
      throw e;
    });
    return entry.ready;
  }

  async _openPage(key, entry) {
    const page = await this.context.newPage();
    const current = () => this.pages.get(key) === entry;
    if (!current() || page.isClosed()) {
      await page.close().catch(() => {});
      throw new Error('页面已取消');
    }
    entry.page = page;
    page.once('close', () => {
      if (current()) this.pages.delete(key);
    });
    page.once('crash', () => {
      if (!current()) return;
      this.logFor(key, '页面崩溃，已移除');
      this.closePage(key);
    });
    page.on('console', (m) => {
      if (!current()) return;
      try {
        const msg = m.text();
        if (msg.startsWith('[DSH]')) this.logFor(key, msg);
        else if (/禁言|发送|登录|chatres|MuteStatus/.test(msg)) this.logFor(key, '页面console: ' + clip(msg, 120));
        this.onEvent('console', { key, msg });
      } catch (e) { /* ignore */ }
    });
    page.on('load', () => {
      if (!current()) return;
      const url = page.url();
      this.logFor(key, '页面已加载: ' + url);
      this._inject(key).catch(() => {});
      this.onEvent('pageFinished', { key, url });
    });
    return page;
  }

  pageOf(key) {
    const e = this.pages.get(key || 'main');
    return e?.page && !e.page.isClosed() ? e.page : null;
  }

  async closePage(key) {
    const e = this.pages.get(key);
    if (!e) return;
    this.pages.delete(key);
    if (e.page) await withTimeout(e.page.close(), 5000, 'page close').catch(() => {});
  }

  async closeRoomPages() {
    await Promise.all([...this.pages.keys()].filter(k => k !== 'main').map(k => this.closePage(k)));
  }

  async _inject(key) {
    const page = this.pageOf(key);
    if (!page) return;
    try {
      await page.evaluate(HELPERS);
      if (key === 'main') {
        await page.evaluate(this.mediaEnabled ? RELEASE_VIDEO_JS : STOP_VIDEO_JS);
      } else {
        await page.evaluate(STOP_VIDEO_JS);
      }
    } catch (e) { /* ignore */ }
  }

  async _applyMediaRoute() {
    // One route per context, and only for media. Preview settings must not
    // enable video in every worker tab or add a JS round-trip to every asset.
    await this.context.route(/\.(flv|m3u8|ts|mp4|webm)(?:\?|$)/i, route => {
      let preview = false;
      try { preview = this.mediaEnabled && route.request().frame().page() === this.pageOf('main'); }
      catch { /* request without a frame */ }
      return (preview ? route.continue() : route.abort()).catch(() => {});
    });
  }

  currentUrl(key) {
    const page = this.pageOf(key || 'main');
    return page ? page.url() : '';
  }

  async loadUrl(url, key, signal) {
    const k = key || 'main';
    try {
      if (signal?.aborted) return false;
      const page = await this.ensurePage(k);
      if (signal?.aborted || page !== this.pageOf(k)) return false;
      this.logFor(k, '打开页面: ' + url);
      const response = await page.goto(url, { waitUntil: 'domcontentloaded', timeout: 60000 });
      if (response && !response.ok()) throw new Error('HTTP ' + response.status());
      return !signal?.aborted && this.pageOf(k) === page;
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
    const cookies = await withTimeout(this.context.cookies('https://www.douyu.com'), 8000, 'cookies');
    const m = Object.fromEntries(cookies.map(c => [c.name, c.value]));
    return !!m.acf_auth || (!!m.acf_uid && !!m.acf_username);
  }

  async saveState() {
    const context = this.context;
    const data = await withTimeout(context.storageState(), 10000, 'storageState');
    if (context === this.context && this.isLoggedInCached) {
      writeAtomic(this.storagePath, JSON.stringify(data));
    }
  }

  async logout() {
    this.isLoggedInCached = false;
    fs.rmSync(this.storagePath, { force: true });
    await this.close();
  }

  async setMediaEnabled(enabled) {
    if (this.mediaEnabled === enabled) return;
    this.mediaEnabled = enabled;
    this.logs.add(enabled ? '直播画面：开（会加载视频）' : '直播画面：关');
    try { if (this.pageOf('main')) await this.pageOf('main').reload({ waitUntil: 'domcontentloaded', timeout: 60000 }); } catch (e) { /* ignore */ }
  }

  async getQr() {
    try {
      const u = this.currentUrl('main');
      if (!(u.indexOf('passport.douyu.com') >= 0 || u.indexOf('/member/login') >= 0)) {
        await this.loadUrl(LOGIN_URL, 'main');
        await this.waitLoad('main', 15000);
      }
      for (let i = 0; i < 24; i++) {
        const data = await withTimeout(this.pageOf('main').evaluate(() => {
          const sels = ['.qrcode-img canvas', '.scancode-login canvas', '.js-qrcode-con canvas', 'canvas'];
          for (const s of sels) {
            const c = document.querySelector(s);
            if (c && c.width > 40) {
              try { return c.toDataURL('image/png'); } catch (e) { /* ignore */ }
            }
          }
          return null;
        }), 5000, 'qr');
        if (data) return data;
        await new Promise((r) => setTimeout(r, 600));
      }
    } catch (e) { /* ignore */ }
    return null;
  }

  async refreshQr() {
    try {
      await withTimeout(this.pageOf('main').evaluate(() => {
        const b = document.querySelector('.js-qrcode-refresh') || document.querySelector('.fresh-btn');
        if (b) b.click();
      }), 5000, 'qr refresh');
      await new Promise((r) => setTimeout(r, 1500));
    } catch (e) { /* ignore */ }
    return this.getQr();
  }

  async probe(key, signal) {
    const page = this.pageOf(key);
    if (!page || signal.aborted) return false;
    try {
      const state = await withTimeout(page.evaluate(() => document.readyState), 8000, 'probe');
      return page === this.pageOf(key) && (state === 'complete' || state === 'interactive');
    } catch (e) {
      if (page === this.pageOf(key) && !signal.aborted) {
        this.logFor(key, '点击前页面无响应：' + clip(e.message, 100));
        await this.closePage(key);
      }
      return false;
    }
  }

  // A click can succeed before the renderer or the connection dies. Treat a
  // lost result as unknown, never as permission to click the same item again.
  async sendDanmu(key, text, verifyMs, signal) {
    const page = this.pageOf(key);
    if (signal?.aborted) return 'cancelled';
    if (!page) return 'missing';
    let result;
    try {
      for (let step = 0; step <= 2; step++) {
        if (signal?.aborted) return 'cancelled';
        if (page !== this.pageOf(key)) return 'missing';
        result = String(await withTimeout(page.evaluate(([t, helpers, ms, phase]) => {
          if (typeof window.__dshSend !== 'function') eval(helpers);
          return window.__dshSend(t, ms, phase);
        }, [text, HELPERS, verifyMs, step]), 15000, 'send-eval'));
        // Only the panel opening and color selection can request a wait.
        // Never schedule a second click after Send may have been pressed.
        if (result !== 'color-wait' || step === 2) break;
        await sleep(250, undefined, { signal });
      }
    } catch (e) {
      if (signal?.aborted) return 'cancelled';
      this.logFor(key, '发送结果未知：' + clip(e.message, 120));
      return 'unknown';
    }
    if (signal?.aborted) return 'cancelled';
    this.logFor(key, '发送脚本 → ' + result.split('|')[0]);
    if (!result.startsWith('clicked|')) return result;
    if (verifyMs <= 0) return 'unchecked';
    const base = Number(result.split('|')[1]);
    if (!Number.isInteger(base) || base < 0) return 'unknown';
    return this._verifySend(key, page, text, base, Date.now() + verifyMs, signal);
  }

  async _verifySend(key, page, text, base, deadline, signal) {
    let delay = 5000;
    while (!signal?.aborted) {
      await sleep(Math.min(delay, Math.max(0, deadline - Date.now())), undefined, { signal });
      if (signal?.aborted) return 'cancelled';
      // Verification belongs to the exact page that received the click.
      if (this.pageOf(key) !== page) return 'unknown';
      let receipt;
      try {
        receipt = await withTimeout(page.evaluate(([t, baseline]) => {
          return typeof window.__dshReceipt === 'function' ? window.__dshReceipt(t, baseline) : 'unknown';
        }, [text, base]), 10000, 'verify-eval');
      } catch {
        return 'unknown';
      }
      if (signal?.aborted) return 'cancelled';
      if (this.pageOf(key) !== page || !receipt || receipt === 'unknown') return 'unknown';
      if (receipt === 'matched') return 'clicked';
      if (Date.now() >= deadline) {
        if (receipt === 'cleared') return 'cleared';
        const reason = {
          changed: '页面或输入框已更换', retained: '输入框仍有内容', offline: '连接异常',
          restricted: '页面提示发言受限', pending: '页面仍在处理中', unavailable: '聊天模块不可用'
        }[receipt];
        this.logFor(key, '列表未匹配，' + (reason || '页面状态无法核实'));
        return 'unseen';
      }
      delay = 2000;
    }
    return 'cancelled';
  }

  async evalJs(key, code) {
    try {
      const page = this.pageOf(key);
      if (!page) return 'ERR: 页面已关闭';
      const r = await withTimeout(page.evaluate((c) => {
        try { return JSON.stringify(eval(c)); } catch (e) { return 'ERR: ' + (e && e.message ? e.message : e); }
      }, code), 15000, 'evaljs');
      return r;
    } catch (e) {
      return 'ERR: ' + (e && e.message ? e.message : e);
    }
  }

  async screenshot(key = 'main') {
    const entry = this.pages.get(key);
    if (!entry?.page) return null;
    if (!entry.screenshot) {
      entry.screenshot = entry.page.screenshot({ type: 'jpeg', quality: 60, timeout: 10000 })
        .then(buffer => this.pages.get(key) === entry ? buffer : null)
        .catch(e => { this.logFor(key, '截图失败: ' + e.message); return null; })
        .finally(() => { entry.screenshot = null; });
    }
    return entry.screenshot;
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
    const browser = this.browser;
    this._reset();
    if (browser) await withTimeout(browser.close(), 5000, 'browser close').catch(() => {});
  }
}

module.exports = { Engine, clip };
