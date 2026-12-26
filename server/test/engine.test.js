'use strict';

const { test } = require('node:test');
const assert = require('node:assert/strict');
const { EventEmitter } = require('node:events');
const { setImmediate: flush } = require('node:timers/promises');
const { Engine } = require('../src/engine');
const { BrowserMonitor } = require('../src/monitor');

const logs = { add() {} };
function fakePage() {
  return Object.assign(new EventEmitter(), {
    isClosed() { return !!this.closed; },
    async close() { this.closed = true; this.emit('close'); },
    evaluate: async () => 'clicked|0'
  });
}
function fakeEngine(newPage = async () => fakePage()) {
  const e = new Engine({ logs, dataDir: '.' });
  e.context = { newPage };
  return e;
}

test('one pending tab per key, crash invalidates it and late close cannot evict replacement', async () => {
  let opens = 0;
  const e = fakeEngine(async () => { opens++; return fakePage(); });
  const pages = await Promise.all(Array.from({ length: 100 }, () => e.ensurePage('room:1')));
  assert.equal(opens, 1);
  pages[0].emit('crash');
  const next = await e.ensurePage('room:1');
  pages[0].emit('close');
  assert.equal(e.pageOf('room:1'), next);
  assert.equal(opens, 2);
});

test('closing a pending tab discards the late page', async () => {
  let resolve;
  const e = fakeEngine(() => new Promise(r => { resolve = r; }));
  const ready = e.ensurePage('room:1');
  await e.closeRoomPages();
  const page = fakePage();
  resolve(page);
  await assert.rejects(ready, /取消/);
  assert.equal(e.pages.size, 0);
  assert.ok(page.closed);
});

test('old verification neither reopens a closed page nor reads a replacement', async () => {
  const e = fakeEngine();
  const page = await e.ensurePage('room:1');
  await e.closeRoomPages();
  assert.equal(await e._verifySend('room:1', page, 'text', 0, Date.now()), 'unknown');
  assert.equal(e.pages.size, 0);
  const next = await e.ensurePage('room:1');
  next.evaluate = async () => 1;
  assert.equal(await e._verifySend('room:1', page, 'text', 0, Date.now()), 'unknown');
});

test('long verification is cancelled immediately when a task stops', async () => {
  const e = fakeEngine();
  await e.ensurePage('room:1');
  const controller = new AbortController();
  const result = e.sendDanmu('room:1', 'text', 3600000, controller.signal);
  await flush();
  controller.abort();
  await assert.rejects(result, { name: 'AbortError' });
});

test('only matching counts advance confirmation and opt-out is labelled unchecked', async () => {
  const e = fakeEngine();
  const page = await e.ensurePage('room:1');
  assert.equal(await e.sendDanmu('room:1', 'text', 0), 'unchecked');
  page.evaluate = async () => 1;
  assert.equal(await e._verifySend('room:1', page, 'text', 0, Date.now()), 'clicked');
  assert.equal(await e._verifySend('room:1', page, 'text', 1, Date.now()), 'unseen');
  page.evaluate = async () => { throw Error('connection lost'); };
  assert.equal(await e.sendDanmu('room:1', 'text', 10000), 'unknown');
});

test('overlapping screenshots share a single render', async () => {
  const e = fakeEngine();
  let renders = 0;
  const page = await e.ensurePage('main');
  page.screenshot = async () => ++renders;
  await Promise.all(Array.from({ length: 40 }, () => e.screenshot()));
  assert.equal(renders, 1);
  assert.equal(await e.screenshot(), 2);
});

test('monitor serializes checks, recovers after launch failure and browser disconnect', async t => {
  let launches = 0, disconnected = 0;
  const session = { stop: async () => {}, onBrowserDisconnected: () => disconnected++, onLoginChanged() {} };
  const chromium = { async launch() {
    if (++launches === 1) throw Error('launch error');
    const context = Object.assign(new EventEmitter(), {
      newPage: async () => fakePage(), cookies: async () => [], route: async () => {}
    });
    return Object.assign(new EventEmitter(), {
      newContext: async () => context, isConnected: () => true, close: async () => {}
    });
  }};
  const engine = new Engine({ logs, chromium, dataDir: __dirname, onEvent: name => {
    if (name === 'disconnected') monitor.disconnected();
  }});
  const monitor = new BrowserMonitor(engine, session, logs);
  t.after(() => monitor.stop());
  await monitor.start();
  assert.equal(monitor.status, 'recovering');
  await Promise.all([monitor.poll(), monitor.poll(), monitor.poll()]);
  assert.equal(launches, 2);
  assert.equal(monitor.status, 'ready');
  const old = engine.browser;
  old.emit('disconnected');
  assert.equal(engine.pages.size, 0);
  assert.equal(disconnected, 1);
  await monitor.poll();
  assert.equal(monitor.status, 'ready');
  assert.notEqual(engine.browser, old);
  assert.equal(launches, 3);
});

test('a fixed-size chat list can replace a matching row without increasing its total', () => {
  const vm = require('node:vm');
  const fs = require('node:fs');
  const path = require('node:path');
  const script = require('../src/helpers');
  const source = fs.readFileSync(path.resolve(__dirname, '../../android/src/com/dsh/douyuassist/web/WebViewEngine.java'), 'utf8');
  const java = source.split('public static final String HELPERS_JS =')[1].split('private static final String STOP_VIDEO_JS')[0];
  const parts = java.split('\n').map(s => s.trim()).filter(s => s.startsWith('"'));
  assert.equal(parts.map(s => JSON.parse(s.slice(0, s.lastIndexOf('"') + 1))).join(''), script);

  const row = { nodeName: 'LI', innerText: 'test', textContent: 'test' };
  let notify, active = 0;
  const context = {
    window: {}, setTimeout, clearTimeout,
    document: { querySelector: () => ({}), querySelectorAll: () => [row] },
    MutationObserver: class {
      constructor(cb) { notify = cb; }
      observe() { active++; }
      disconnect() { active--; }
    }
  };
  vm.runInNewContext(script, context);
  const w = context.window;
  for (let i = 0; i < 100; i++) {
    w.__dshWatch('test', 1, 30000);
    assert.equal(active, 1);
  }
  assert.equal(w.__dshCheck('test'), 1);
  notify([{ addedNodes: [{ ...row, textContent: 'another line' }] }]);
  assert.equal(w.__dshCheck('test'), 1);
  notify([{ addedNodes: [{ ...row }] }]);
  assert.equal(w.__dshCheck('test'), 2);
  assert.equal(active, 0);
  w.__dshWatch('test', 1, 0);
  assert.equal(w.__dshCheck('test'), 1);
});
