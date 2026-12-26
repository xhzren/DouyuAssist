'use strict';

const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { NovelStore, TaskStore } = require('../src/store');
const { chunk } = require('../src/chunker');

function dir(t) {
  const d = fs.mkdtempSync(path.join(os.tmpdir(), 'douyu-test-'));
  t.after(() => fs.rmSync(d, { recursive: true, force: true }));
  return d;
}

test('task edits preserve the id through reload and do not mutate the running spec', t => {
  const file = path.join(dir(t), 'tasks.json');
  const store = new TaskStore(file);
  const task = { id: 'x', name: 'original' };
  store.add(task);
  store.update('x', { id: 'y', name: 'edited' });
  assert.equal(task.name, 'original');
  assert.equal(new TaskStore(file).get('x').name, 'edited');
  assert.equal(store.get('y'), null);
});

test('index cache invalidates on rechunk and never silently reads past a corrupt index', t => {
  const data = dir(t);
  const store = new NovelStore(path.join(data, 'novels'), path.join(data, 'novels.json'));
  const book = store.importText('book', Buffer.from('一二三四五六七八九十。'.repeat(1000)));
  assert.equal(store.loadIdx(book), store.loadIdx(book));
  const original = store.loadIdx(book);
  book.minLen = 3; book.maxLen = 5;
  book.progressChunk = book.chunkCount;
  store.rechunk(book);
  assert.notEqual(store.loadIdx(book), original);
  assert.equal(book.progressChunk, book.chunkCount);
  fs.writeFileSync(store.idxPath(book), '{}');
  assert.throws(() => store.chunkAt(book, 0), /索引/);
});

test('large punctuation-free input keeps Unicode and offsets intact', () => {
  const input = '甲乙丙丁🌸'.repeat(30000);
  const { chunks, starts } = chunk(input, { minLen: 5, maxLen: 20 });
  assert.equal(chunks.length, 7500);
  assert.equal(chunks.join(''), input);
  assert.equal(starts[1], 24);
});

test('HTTP controls still work when the browser executable is unavailable', async t => {
  process.env.DATA_DIR = dir(t);
  process.env.APP_PASSWORD = 'offline-test';
  process.env.CHROME_PATH = path.join(process.env.DATA_DIR, 'missing');
  const { server, monitor } = require('../src/server');
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(async () => {
    await monitor.stop();
    server.close();
    server.closeAllConnections();
  });
  await monitor.start();
  const url = 'http://127.0.0.1:' + server.address().port + '/api/';
  let cookie = '';
  const call = (name, method = 'GET', body) => fetch(url + name, {
    method, headers: { cookie }, body: JSON.stringify(body)
  });
  const login = await call('login', 'POST', { password: 'offline-test' });
  cookie = login.headers.get('set-cookie').split(';')[0];
  const overview = await (await call('overview')).json();
  assert.equal(overview.browserStatus, 'recovering');
  assert.equal((await call('room', 'POST', { room: '1' })).status, 503);
  const { task } = await (await call('tasks', 'POST', { room: '123' })).json();
  const edited = await (await call('tasks/' + task.id, 'PUT', { room: '1', id: 'new' })).json();
  assert.equal(edited.task.id, task.id);
  assert.deepEqual(edited.task.rooms, ['1']);
  assert.equal((await call('session/stop', 'POST')).status, 200);
});
