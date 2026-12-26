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
