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
    // Offline copy of the fan-color control states. A delayed palette must
    // never cause duplicate sends or clicks on locked items / upgrade links.
    for (const mode of ['available', 'locked', 'disabled', 'missing', 'absent', 'already', 'unchanged', 'open']) {
      await page.evaluate(mode => {
        document.body.innerHTML = `
          <div class="Chat">
          <div class="ChatToolBar"><div class="ChatFansBarrage">
            <div class="FansBarrageSwitcher is-color00" title="粉丝弹幕">粉</div>
            <div class="AssembleExpressHeader" hidden>
              <button class="AssembleExpressHeader-close">×</button>
              <div class="ChatFansBarragePop">
                <ul class="FansBarrageColor">
                  <li class="FansBarrageColor-item is-index1"><div class="FansBarrageColor-item-colorwrap is-color03">绿</div></li>
                  <li class="FansBarrageColor-item is-index2"><div class="FansBarrageColor-item-colorwrap is-color02">蓝</div></li>
                </ul>
                <a class="upgrade">了解粉丝特权</a>
              </div>
            </div>
          </div></div>
          <textarea class="ChatSend-txt"></textarea>
          <button class="ChatSend-button">发送</button></div>`;
        const get = s => document.querySelector(s);
        const toggle = get('.FansBarrageSwitcher');
        const panel = get('.AssembleExpressHeader');
        const item = get('.is-color02').parentElement;
        const box = get('.ChatSend-txt');
        const send = get('.ChatSend-button');
        send.__reactPropsTest = { onClick() {} };
        window.trace = [];
        if (mode === 'locked') item.classList.add('is-lock');
        if (mode === 'disabled') item.setAttribute('aria-disabled', 'true');
        if (mode === 'already') toggle.className = 'FansBarrageSwitcher is-color02';
        if (mode === 'missing') item.remove();
        if (mode === 'open') panel.hidden = false;
        toggle.onclick = () => {
          window.trace.push('open');
          setTimeout(() => { panel.hidden = false; }, 25);
        };
        get('.AssembleExpressHeader-close').onclick = () => {
          window.trace.push('close');
          panel.hidden = true;
        };
        get('.upgrade').onclick = get('.is-color03').onclick = () => window.trace.push('wrong');
        item.onclick = () => {
          window.trace.push('blue');
          if (mode !== 'unchanged') setTimeout(() => {
            item.classList.add('is-selected');
            toggle.className = 'FansBarrageSwitcher is-color02';
          }, 25);
        };
        if (mode === 'absent') get('.ChatFansBarrage').remove();
        send.onclick = () => {
          window.trace.push(box.value + (toggle.classList.contains('is-color02') ? ':blue' : ':original'));
          box.value = '';
        };
      }, mode);
      for (const text of ['first', 'next']) {
        assert.equal(await engine.sendDanmu('room:test', text, 0), 'unchecked', mode);
      }
      const color = ['available', 'already', 'open'].includes(mode) ? ':blue' : ':original';
      const steps = ['already', 'absent'].includes(mode) ? [] :
        mode === 'open' ? ['blue'] :
        ['available', 'unchanged'].includes(mode) ? ['open', 'blue', 'close'] : ['open', 'close'];
      assert.deepEqual(await page.evaluate(() => window.trace), [...steps, 'first' + color, 'next' + color], mode);
    }
    console.log('Verified 8 fan-color states in Chromium, two messages per fixture');
    await engine.closeRoomPages();
    assert.equal(engine.context.pages().length, 1);
    await engine.browser.close();
    assert.equal(engine.pages.size, 0);
    await engine.start();
    assert.ok(engine.pageOf('main'));
    // Use the production web entry point and two real browser instances.
    // The local service has a temporary data dir and no Douyu account.
    const service = await require('./local-service').startService(process.env.CHROME_PATH);
    try {
      const ui = engine.pageOf('main');
      await ui.setViewportSize({ width: 360, height: 740 });
      await ui.goto(service.url);
      await ui.locator('#pw').fill(service.password);
      await ui.locator('#pwBtn').click();
      await ui.getByRole('button', { name: '我的', exact: true }).click();
      await ui.waitForFunction(() => !document.querySelector('#restartBtn').disabled);
      assert.ok(await ui.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
      const button = ui.getByRole('button', { name: '重启服务', exact: true });
      const oldId = (await service.waitForService()).instanceId;
      let requests = 0;
      ui.on('request', req => {
        if (req.url().endsWith('/api/service/restart')) requests++;
      });
      ui.once('dialog', dialog => dialog.dismiss());
      await button.click();
      assert.equal(requests, 0);
      assert.equal((await service.waitForService()).instanceId, oldId);
      ui.once('dialog', dialog => dialog.accept());
      const ack = ui.waitForResponse(r => r.url().endsWith('/api/service/restart'));
      await button.click();
      assert.equal((await ack).status(), 202);
      await ui.getByText('服务已重启，浏览器已就绪', { exact: false }).waitFor({ timeout: 40000 });
      assert.equal(requests, 1);
      assert.ok(await button.isEnabled());
      const after = await service.waitForService(oldId);
      assert.equal(after.browserStatus, 'ready');
      assert.equal(after.session.active, false);
      console.log('Verified mobile restart button, cancel, single restart, browser recovery and auto-reconnect');
    } finally {
      await service.stop();
    }
    console.log('Chromium smoke test passed');
  } finally {
    await engine.close();
    fs.rmSync(dataDir, { recursive: true, force: true });
  }
})().catch(error => { console.error(error); process.exitCode = 1; });
