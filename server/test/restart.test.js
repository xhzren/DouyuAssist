'use strict';

const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { startService } = require('./local-service');

test('web restart requires auth, explicit stop and current instance; preserves data without resuming', { timeout: 60000 }, async t => {
  const { request, waitForService, stop, data } = await startService();
  t.after(stop);
  const first = await waitForService();
  assert.equal(first.canRestart, true);
  const restart = (id, allowStop, auth = true) => request('/service/restart', {
    method: 'POST',
    headers: { 'X-DouyuAssist-Restart': id, 'X-Stop-Active': allowStop ? 'yes' : 'no',
      ...(auth ? {} : { cookie: '' }) }
  });
  assert.equal((await restart(first.instanceId, false, false)).status, 401);
  assert.equal((await request('/service/restart')).status, 405);
  assert.equal((await request('/service/restart', { method: 'POST' })).status, 409);
  const create = await request('/tasks', { method: 'POST', body: JSON.stringify({
    name: 'offline', type: 'text', payload: 'offline', rooms: ['1']
  }) });
  const { task } = await create.json();
  const book = await (await request('/novels/import', { method: 'POST', body: '测试文字。'.repeat(100) })).json();
  await request('/novels/' + book.novel.id + '/progress', { method: 'POST', body: '{"chunk":3}' });
  await request('/tasks/' + task.id + '/start', { method: 'POST' });
  assert.equal((await waitForService()).session.active, true);
  assert.equal((await restart(first.instanceId, false)).status, 409);
  const files = ['tasks.json', 'novels.json', 'novels/' + book.novel.id + '.idx', 'novels/' + book.novel.id + '.txt'];
  const contents = () => files.map(file => fs.readFileSync(path.join(data, file)));
  const original = contents();
  const accepted = await restart(first.instanceId, true);
  assert.equal(accepted.status, 202);
  assert.equal((await accepted.json()).restarting, true);
  const next = await waitForService(first.instanceId);
  assert.equal(next.session.active, false);
  assert.equal((await restart(first.instanceId, true)).status, 409);
  assert.equal((await (await request('/tasks')).json()).tasks[0].name, 'offline');
  assert.equal((await (await request('/novels')).json()).novels[0].progressChunk, 3);
  assert.deepEqual(contents(), original);
  assert.equal((await restart(next.instanceId, false)).status, 202);
  const last = await waitForService(next.instanceId);
  assert.equal(last.session.active, false);
  assert.deepEqual(contents(), original);
});
