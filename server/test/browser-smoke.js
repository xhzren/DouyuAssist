'use strict';

// Optional integration test. No login, external navigation or live chat.
const assert = require('node:assert/strict');
const os = require('node:os');
const fs = require('node:fs');
const path = require('node:path');
const { Engine } = require('../src/engine');

(async () => {
  const dataDir = fs.mkdtempSync(path.join(os.tmpdir(), 'douyu-browser-'));
  const engine = new Engine({ dataDir, logs: { add() {} } });
  try {
    await engine.start();
    const [page, same] = await Promise.all([engine.ensurePage('room:test'), engine.ensurePage('room:test')]);
    assert.equal(page, same);
    await page.setContent('<main>Offline</main>');
    assert.equal(await engine.probe('room:test', new AbortController().signal), true);
    assert.ok((await engine.screenshot('room:test')).length);
    assert.equal(await engine.sendDanmu('room:test', 'test', 0), 'notfound');
    // Use a real DOM and MutationObserver. At capacity the total never grows,
    // even though each mutation inserts a new row and evicts an older one.
    await page.setContent('<ul class="Barrage-list"></ul>');
    await page.evaluate(require('../src/helpers'));
    const checked = await page.evaluate(async () => {
      const list = document.querySelector('.Barrage-list');
      function append() {
        const row = document.createElement('li');
        row.textContent = 'offline';
        list.appendChild(row);
      }
      for (let i = 0; i < 50; i++) append();
      for (let i = 0; i < 1000; i++) {
        const base = window.__dshMatch('offline');
        window.__dshWatch('offline', base, 30000);
        list.firstChild.remove();
        append();
        await Promise.resolve();
        if (base !== 50 || window.__dshCheck('offline') <= base || window.__dshStopWatch) return i;
      }
      return 1000;
    });
    assert.equal(checked, 1000);
    console.log('Verified 1000 rolling list replacements in Chromium');
    // Exercise the entire click and confirmation path on a local page.
    await page.setContent('<textarea class="ChatSend-txt"></textarea><button class="ChatSend-button"></button>' +
      '<ul class="Barrage-list"><li><span>old</span></li></ul>');
    await page.evaluate(require('../src/helpers'));
    assert.equal(await engine.sendDanmu('room:test', 'first', 12000), 'notready');
    await page.evaluate(() => {
      const button = document.querySelector('button');
      button.__reactPropsTest = { onClick() {} };
      window.__dshChat = () => ({ props: { status: 0 }, state: {}, chatSendServices: { isNormalStatus: true } });
      window.clicks = [];
      button.addEventListener('click', () => {
        const input = document.querySelector('textarea');
        const text = input.value;
        window.clicks.push(text);
        if (text !== 'retained') input.value = '';
        if (text === 'second') {
          const node = document.querySelector('li span').firstChild;
          node.data = 'se\u200bcond';
          queueMicrotask(() => node.parentElement.remove());
        }
      });
    });
    const started = Date.now();
    assert.equal(await engine.sendDanmu('room:test', 'first', 12000), 'cleared');
    assert.ok(Date.now() - started >= 12000, 'wait for a late echo before accepting a cleared input');
    assert.equal(await engine.sendDanmu('room:test', 'second', 300), 'clicked');
    assert.equal(await engine.sendDanmu('room:test', 'retained', 300), 'unseen');
    assert.deepEqual(await page.evaluate(() => window.clicks), ['first', 'second', 'retained']);
    console.log('Verified 12s missing echo, nested text replacement and retained input in Chromium');
    await engine.closeRoomPages();
    assert.equal(engine.context.pages().length, 1);
    await engine.browser.close();
    assert.equal(engine.pages.size, 0);
    await engine.start();
    assert.ok(engine.pageOf('main'));
    console.log('Chromium smoke test passed');
  } finally {
    await engine.close();
    fs.rmSync(dataDir, { recursive: true, force: true });
  }
})().catch(error => { console.error(error); process.exitCode = 1; });
