'use strict';

const { test } = require('node:test');
const assert = require('node:assert/strict');
const { setImmediate: flush } = require('node:timers/promises');
const { Session, STATE_BLOCKED, STATE_IDLE, STATE_DONE, STATE_WAITING, STATE_PAUSED } = require('../src/session');
const { TASK_DEFAULT } = require('../src/store');

function fixture(t, changes = {}) {
  const book = { id: 'book', room: '99', progressChunk: 0, chunkCount: 2000 };
  const core = {
    logs: { add() {} },
    isLoggedIn: () => true,
    novels: { get: () => book, save() {}, chunkAt: (_, i) => 'test-' + i },
    engine: {
      currentUrl: k => 'https://www.douyu.com/' + k.slice(5),
      closeRoomPages: async () => {}, closePage: async () => {},
      setMediaEnabled: async () => {}, probe: async () => true,
      sendDanmu: async () => 'clicked', ...changes
    }
  };
  const session = new Session(core);
  const task = { ...TASK_DEFAULT, id: 'job', type: 'novel', novelIds: ['book'], rooms: ['1'], jitterPct: 0 };
  t.after(() => session.stop());
  async function step() {
    session.cancelPending();
    session.step();
    await flush();
  }
  return { core, book, session, task, step };
}

test('1,000 simulated multi-room rounds advance once per round and release timers', async t => {
  const { session, task, book, step } = fixture(t);
  await session.start({ ...task, rooms: ['1', '2', '1'], hourlyCap: 0, endCondition: 'count', count: 1000 });
  for (let i = 1; i <= 1000; i++) {
    await step();
    assert.equal(book.progressChunk, i);
    assert.equal(session.round, null);
    assert.equal(session.workers.length, 2);
  }
  assert.equal(session.state, STATE_DONE);
  assert.equal(session.pendingTimer, null);
  assert.deepEqual(session.workers.map(w => w.sentOk), [1000, 1000]);
});

test('first pre-click failure does not settle another room and explicit rooms override book defaults', async t => {
  const { session, task, book, step } = fixture(t, { sendDanmu: async k => k === 'room:1' ? 'missing' : 'clicked' });
  await session.start({ ...task, rooms: ['1', '2'] });
  await step();
  assert.deepEqual(session.workers.map(w => [w.room, w.sentOk]), [['1', 0], ['2', 1]]);
  assert.equal(book.progressChunk, 1);
  assert.equal(session.state, STATE_WAITING);
});

for (const status of ['unknown', 'unseen', 'ERR: no response']) {
  test('no automatic replay or progress for ' + status, async t => {
    const { session, book, task, step } = fixture(t, { sendDanmu: async () => status });
    await session.start(task);
    await step();
    assert.equal(session.state, STATE_BLOCKED);
    assert.equal(session.blockKind, 'unknown');
    assert.equal(book.progressChunk, 0);
    assert.equal(session.pendingTimer, null);
    session.onLoginChanged(false); session.onLoginChanged(true);
    assert.equal(session.state, STATE_BLOCKED);
  });
}

test('stop while probing never clicks or revives the task', async t => {
  let resolve, clicks = 0;
  const { session, task, step } = fixture(t, {
    probe: () => new Promise(r => { resolve = r; }),
    sendDanmu: async () => { clicks++; return 'clicked'; }
  });
  await session.start(task);
  await step();
  await session.stop();
  resolve(true); await flush();
  assert.equal(clicks, 0);
  assert.equal(session.workers.length, 0);
  assert.equal(session.state, STATE_IDLE);
});

test('pause, replace task and ignore old in-flight callback', async t => {
  let resolve, signal;
  const { session, book, task, step } = fixture(t, {
    sendDanmu: (k, text, ms, s) => new Promise(r => { signal = s; resolve = r; })
  });
  await session.start(task); await step();
  session.pause();
  assert.equal(session.state, STATE_PAUSED);
  assert.ok(signal.aborted);
  await session.start({ ...task, id: 'new' });
  resolve('clicked'); await flush();
  assert.equal(session.task.id, 'new');
  assert.equal(book.progressChunk, 0);
  assert.equal(session.sentOk, 0);
});

test('browser loss mid-click requires manual review even after login returns', async t => {
  const { session, task, step } = fixture(t, { sendDanmu: async () => new Promise(() => {}) });
  await session.start(task); await step();
  session.onBrowserDisconnected();
  session.onLoginChanged(true);
  assert.equal(session.blockKind, 'unknown');
  assert.equal(session.state, STATE_BLOCKED);
});

test('hourly cap survives resume, stop clears the timer', async t => {
  const { session, task, step } = fixture(t);
  await session.start({ ...task, hourlyCap: 1 });
  await step(); await session.resume();
  assert.equal(session.blockKind, 'cap');
  assert.equal(session.state, STATE_BLOCKED);
  await session.stop();
  assert.equal(session.hourTimer, null);
});

test('a failed room load never sends on the previous page', async t => {
  let clicks = 0;
  const { session, task, step } = fixture(t, {
    currentUrl: () => 'https://www.douyu.com/123',
    loadUrl: async () => false, sendDanmu: async () => { clicks++; }
  });
  await session.start(task); await step();
  assert.equal(clicks, 0);
  assert.equal(session.failed, 1);
});

test('a failed progress write blocks further rounds', async t => {
  const { core, session, task, step } = fixture(t);
  core.novels.save = () => { throw Error('disk full'); };
  await session.start({ ...task, endCondition: 'count', count: 1 }); await step();
  assert.equal(session.blockKind, 'storage');
  assert.equal(session.pendingTimer, null);
  await session.resume();
  assert.equal(session.state, STATE_BLOCKED);
  core.novels.save = () => {};
  await session.resume();
  assert.equal(session.state, STATE_DONE);
  assert.equal(session.sentOk, 1);
  assert.equal(session.pendingTimer, null);
});
