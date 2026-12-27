'use strict';

// Start the actual command-line entry point on a temporary port and data dir.
const { spawn } = require('node:child_process');
const crypto = require('node:crypto');
const { once } = require('node:events');
const fs = require('node:fs');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const { setTimeout: sleep } = require('node:timers/promises');

async function startService(chromePath) {
  const holder = net.createServer();
  holder.listen(0, '127.0.0.1');
  await once(holder, 'listening');
  const port = holder.address().port;
  await new Promise(resolve => holder.close(resolve));
  const data = fs.mkdtempSync(path.join(os.tmpdir(), 'douyu-restart-'));
  const password = crypto.randomUUID();
  const url = 'http://127.0.0.1:' + port;
  const parent = spawn(process.execPath, ['src/server.js'], {
    cwd: path.join(__dirname, '..'),
    env: { ...process.env, PORT: String(port), DATA_DIR: data, APP_PASSWORD: password,
      CHROME_PATH: chromePath || path.join(data, 'missing-chrome') },
    stdio: ['ignore', 'pipe', 'pipe']
  });
  let output = '';
  parent.stdout.on('data', b => { output += b; });
  parent.stderr.on('data', b => { output += b; });
  const exited = once(parent, 'exit');
  async function stop() {
    if (parent.exitCode === null && !parent.signalCode) parent.kill('SIGTERM');
    const [code] = await exited;
    fs.rmSync(data, { recursive: true, force: true });
    if (code !== 0) throw new Error('Service did not stop cleanly: ' + output);
  }
  async function waitForService(previousId) {
    const end = Date.now() + 20000;
    while (Date.now() < end && parent.exitCode === null) {
      try {
        const response = await request('/overview', { signal: AbortSignal.timeout(2000) });
        const data = await response.json();
        if (data.instanceId && data.instanceId !== previousId) return data;
      } catch { /* HTTP is unavailable briefly during a restart. */ }
      await sleep(80);
    }
    throw new Error('Service never returned: ' + output);
  }
  let cookie;
  function request(route, opts = {}) {
    return fetch(url + '/api' + route, { ...opts, headers: { cookie, ...opts.headers } });
  }
  try {
    const end = Date.now() + 12000;
    while (!output.includes('web listening') && parent.exitCode === null && Date.now() < end) await sleep(50);
    const r = await fetch(url + '/api/login', { method: 'POST', body: JSON.stringify({ password }) });
    cookie = r.headers.get('set-cookie').split(';')[0];
    return { url, password, request, waitForService, stop, data };
  } catch (e) {
    await stop();
    throw e;
  }
}

module.exports = { startService };
