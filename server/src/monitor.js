'use strict';

// One poll at a time. HTTP remains available even if Chromium cannot start.
class BrowserMonitor {
  constructor(engine, session, logs) {
    this.engine = engine;
    this.session = session;
    this.logs = logs;
    this.status = 'starting';
    this.failures = 0;
    this.stopped = true;
    this.timer = null;
    this.pending = null;
    this.loggingOut = null;
  }

  start() {
    this.stopped = false;
    return this.poll();
  }

  poll() {
    if (this.stopped || this.loggingOut) return;
    if (this.pending) return this.pending;
    clearTimeout(this.timer);
    this.pending = this.check().catch(async e => {
      if (this.stopped || this.loggingOut) return;
      this.failures++;
      this.status = 'recovering';
      this.logs.add('浏览器检查失败：' + String(e.message).split('\n')[0]);
      // One slow cookie read is not evidence that the user logged out.
      if (this.failures >= 3 && this.engine.context) {
        this.session.onBrowserDisconnected();
        await this.engine.close();
      }
    }).finally(() => {
      this.pending = null;
      if (!this.stopped && !this.loggingOut) {
        const delay = Math.min(60000, 3000 * 2 ** Math.min(5, Math.max(0, this.failures - 1)));
        this.timer = setTimeout(() => this.poll(), delay);
      }
    });
    return this.pending;
  }

  async check() {
    const engine = this.engine;
    if (!engine.context) await engine.start();
    else await engine.ensurePage('main');
    const context = engine.context;
    const loggedIn = await engine.checkLoggedIn();
    if (this.stopped || this.loggingOut || !context || context !== engine.context) return;
    if (this.status !== 'ready') this.logs.add('浏览器已就绪');
    this.status = 'ready';
    this.failures = 0;
    if (loggedIn === engine.isLoggedInCached) return;
    engine.isLoggedInCached = loggedIn;
    this.logs.add(loggedIn ? '检测到登录成功' : '登录已失效');
    this.session.onLoginChanged(loggedIn);
    if (loggedIn) {
      try { await engine.saveState(); }
      catch (e) { this.logs.add('登录状态保存失败：' + e.message); }
    }
  }

  disconnected() {
    if (this.stopped || this.loggingOut) return;
    this.status = 'recovering';
    this.logs.add('浏览器连接已断开，等待重启');
    this.session.onBrowserDisconnected();
  }

  logout() {
    if (this.loggingOut) return this.loggingOut;
    clearTimeout(this.timer);
    this.status = 'starting';
    this.engine.isLoggedInCached = false;
    this.loggingOut = Promise.all([this.session.stop(), this.pending])
      .then(() => this.engine.logout())
      .finally(() => {
        this.loggingOut = null;
        if (!this.stopped) this.poll();
      });
    return this.loggingOut;
  }

  async stop() {
    this.stopped = true;
    clearTimeout(this.timer);
    await Promise.all([this.session.stop(), this.pending, this.loggingOut]);
    await this.engine.close();
  }
}

module.exports = { BrowserMonitor };
