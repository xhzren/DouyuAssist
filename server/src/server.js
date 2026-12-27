'use strict';

// Keep the same entry point for npm, direct Node and systemd. The supervisor
// never accepts commands from HTTP. Only a deliberate worker exit can restart it.
const RESTART_EXIT = 75;
const worker = require.main === module && process.argv[2] === '--web-worker' && !!process.send;
if (require.main === module && !worker) {
  const { fork } = require('node:child_process');
  let child, stopping = false;
  function launch() {
    child = fork(__filename, ['--web-worker'], { stdio: 'inherit' });
    child.once('error', e => console.error('Web 服务进程异常', e.message));
    child.once('close', code => {
      if (!stopping && code === RESTART_EXIT) launch();
      else process.exitCode = stopping ? 0 : (code ?? 1);
    });
  }
  function stop() {
    if (stopping) return;
    stopping = true;
    child.kill('SIGTERM');
  }
  process.on('SIGTERM', stop);
  process.on('SIGINT', stop);
  launch();
  return;
}

const http = require('http');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { Logs, TaskStore, NovelStore, TASK_DEFAULT, NOVEL_DEFAULT, uid } = require('./store');
const { Engine } = require('./engine');
const { Session, normalizeRooms } = require('./session');
const { BrowserMonitor } = require('./monitor');

const ROOT = path.join(__dirname, '..');
const DATA = process.env.DATA_DIR || path.join(ROOT, 'data');
const PORT = Number(process.env.PORT || 8899);
const instanceId = crypto.randomUUID();
let closing = false;
fs.mkdirSync(DATA, { recursive: true });

// ---- config & auth ----
const cfgPath = path.join(DATA, 'config.json');
let cfg = {};
try { if (fs.existsSync(cfgPath)) cfg = JSON.parse(fs.readFileSync(cfgPath, 'utf8')); } catch (e) { /* ignore */ }
if (!process.env.APP_PASSWORD && !cfg.password) {
  cfg.password = crypto.randomBytes(6).toString('base64url');
  fs.writeFileSync(cfgPath, JSON.stringify(cfg, null, 1));
  console.log('生成访问密码: ' + cfg.password);
}
const PASSWORD = process.env.APP_PASSWORD || cfg.password;
const TOKEN = crypto.createHash('sha256').update('dsh:' + PASSWORD).digest('hex').slice(0, 32);

function parseCookies(req) {
  const out = {};
  const h = req.headers.cookie || '';
  for (const part of h.split(';')) {
    const i = part.indexOf('=');
    if (i > 0) out[part.slice(0, i).trim()] = decodeURIComponent(part.slice(i + 1).trim());
  }
  return out;
}
function authed(req) {
  return parseCookies(req).auth === TOKEN;
}

const logs = new Logs(800);
const tasks = new TaskStore(path.join(DATA, 'tasks.json'), logs);
const novels = new NovelStore(path.join(DATA, 'novels'), path.join(DATA, 'novels.json'), logs);

const core = {
  logs, tasks, novels, engine: null, session: null, onChange: null,
  isLoggedIn: () => !!(core.engine && core.engine.isLoggedInCached)
};
core.session = new Session(core);
core.onChange = () => { /* 前端轮询 snapshot，无需推送 */ };

const engine = new Engine({
  dataDir: DATA, logs,
  onEvent: name => {
    if (name === 'disconnected') monitor.disconnected();
  }
});
core.engine = engine;
const monitor = new BrowserMonitor(engine, core.session, logs);

function novelInUse(n) {
  return core.session.isActive() && core.session.task?.type === 'novel' &&
    core.session.task.novelIds?.includes(n.id);
}

function send(res, code, obj) {
  const body = Buffer.from(JSON.stringify(obj));
  res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' });
  res.end(body);
}
function fail(res, code, msg) { send(res, code, { ok: false, error: msg }); }

async function readBody(req, max) {
  const chunks = [];
  let len = 0;
  for await (const c of req) {
    len += c.length;
    if (len > (max || 8 * 1024 * 1024)) throw new Error('请求体过大');
    chunks.push(c);
  }
  if (closing) throw new Error('服务正在重启或停止');
  return Buffer.concat(chunks);
}
async function readJson(req) {
  const b = await readBody(req, 2 * 1024 * 1024);
  if (b.length === 0) return {};
  try { return JSON.parse(b.toString('utf8')); } catch (e) { throw new Error('JSON 解析失败'); }
}

const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'application/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8', '.json': 'application/json', '.png': 'image/png' };

function serveStatic(res, rel) {
  const p = path.join(ROOT, 'public', rel);
  if (!p.startsWith(path.join(ROOT, 'public'))) { res.writeHead(403); res.end(); return; }
  fs.readFile(p, (err, buf) => {
    if (err) { res.writeHead(404); res.end('not found'); return; }
    res.writeHead(200, { 'Content-Type': MIME[path.extname(p)] || 'application/octet-stream', 'Cache-Control': 'no-store' });
    res.end(buf);
  });
}

function novelBrief(n) {
  return {
    id: n.id, title: n.title, chunkCount: n.chunkCount, progressChunk: n.progressChunk,
    room: n.room, percent: novels.percent(n), charLength: n.charLength,
    lastSentAt: n.lastSentAt, confirmSend: n.confirmSend,
    endCondition: n.endCondition, endCount: n.endCount, startMode: n.startMode,
    intervalSec: n.intervalSec, jitterPct: n.jitterPct, hourlyCap: n.hourlyCap
  };
}

const server = http.createServer(async (req, res) => {
  try {
    if (closing) return fail(res, 503, '服务正在重启或停止');
    const u = new URL(req.url, 'http://x');
    const p = u.pathname;
    if (p === '/api/login' && req.method === 'POST') {
      const b = await readJson(req);
      if (String(b.password || '') !== PASSWORD) return fail(res, 401, '密码错误');
      res.writeHead(200, {
        'Content-Type': 'application/json; charset=utf-8',
        'Set-Cookie': 'auth=' + TOKEN + '; Path=/; HttpOnly; Max-Age=2592000; SameSite=Lax'
      });
      return res.end(JSON.stringify({ ok: true }));
    }
    if (p === '/api/auth') {
      if (req.method === 'POST') {
        const b = await readJson(req);
        if (String(b.password || '') !== PASSWORD) return fail(res, 401, '密码错误');
        res.writeHead(200, {
          'Content-Type': 'application/json; charset=utf-8',
          'Set-Cookie': 'auth=' + TOKEN + '; Path=/; HttpOnly; Max-Age=2592000; SameSite=Lax'
        });
        return res.end(JSON.stringify({ ok: true }));
      }
      return send(res, 200, { authed: authed(req) });
    }
    if (!p.startsWith('/api/')) {
      if (p === '/' || p === '/index.html') return serveStatic(res, 'index.html');
      return serveStatic(res, p.replace(/^\/+/, ''));
    }
    if (!authed(req)) return fail(res, 401, '未登录');

    if (p === '/api/overview' && req.method === 'GET') {
      return send(res, 200, {
        ok: true, loggedIn: !!engine.isLoggedInCached, url: engine.currentUrl(), mediaEnabled: engine.mediaEnabled,
        session: core.session.snapshot(), port: PORT,
        instanceId, canRestart: worker && process.connected, trialActive: !!core.session.trial,
        browserStatus: monitor.status, pageCount: engine.pages.size
      });
    }
    if (p === '/api/service/restart') {
      if (req.method !== 'POST') return fail(res, 405, '请使用 POST');
      if (!worker || !process.connected) return fail(res, 503, '当前启动方式不支持网页重启');
      // The same-origin client must confirm this instance, never a later one.
      if (req.headers['x-douyuassist-restart'] !== instanceId) {
        return fail(res, 409, '服务状态已更新，请刷新后重试');
      }
      if ((core.session.isActive() || core.session.trial) && req.headers['x-stop-active'] !== 'yes') {
        return fail(res, 409, '有任务或试发正在进行，请核对后再次确认重启');
      }
      if (core.session.pendingProgress) {
        try { novels.save(); }
        catch { return fail(res, 503, '小说进度尚未保存，已取消重启，请检查存储'); }
      }
      res.setHeader('Connection', 'close');
      send(res, 202, { ok: true, restarting: true });
      return shutdown(true);
    }
    if (monitor.status !== 'ready' && ['/api/qr', '/api/qr/refresh', '/api/room', '/api/media', '/api/js'].includes(p)) {
      return fail(res, 503, '浏览器尚未就绪，请查看日志');
    }
    if (p === '/api/qr' && req.method === 'POST') {
      const data = await engine.getQr();
      if (!data) return fail(res, 500, '未找到二维码，稍后重试');
      return send(res, 200, { ok: true, qr: data, url: engine.currentUrl() });
    }
    if (p === '/api/qr/refresh' && req.method === 'POST') {
      const data = await engine.refreshQr();
      if (!data) return fail(res, 500, '未找到二维码，稍后重试');
      return send(res, 200, { ok: true, qr: data, url: engine.currentUrl() });
    }
    if (p === '/api/preview.jpg' && req.method === 'GET') {
      const room = String(u.searchParams.get('room') || '').replace(/[^0-9a-zA-Z]/g, '');
      const key = room ? 'room:' + room : 'main';
      const buf = await engine.screenshot(key);
      if (!buf) { res.writeHead(503); res.end(); return; }
      res.writeHead(200, { 'Content-Type': 'image/jpeg', 'Cache-Control': 'no-store' });
      return res.end(buf);
    }
    if (p === '/api/media' && req.method === 'POST') {
      const b = await readJson(req);
      await engine.setMediaEnabled(!!b.enabled);
      return send(res, 200, { ok: true, mediaEnabled: engine.mediaEnabled });
    }
    if (p === '/api/room' && req.method === 'POST') {
      const b = await readJson(req);
      const room = String(b.room || '').replace(/[^0-9a-zA-Z]/g, '');
      if (!room) return fail(res, 400, '房间号为空');
      if (!await engine.loadUrl('https://www.douyu.com/' + room)) return fail(res, 502, '打开直播间失败');
      return send(res, 200, { ok: true, room });
    }
    if (p === '/api/js' && req.method === 'POST') {
      const b = await readJson(req);
      if (!b.code) return fail(res, 400, '代码为空');
      const r = await engine.evalJs('main', String(b.code));
      logs.add('JS → ' + String(r).slice(0, 200));
      return send(res, 200, { ok: true, result: r });
    }
    // ---- tasks ----
    if (p === '/api/tasks' && req.method === 'GET') return send(res, 200, { ok: true, tasks: tasks.list });
    if (p === '/api/tasks' && req.method === 'POST') {
      const b = await readJson(req);
      const t = Object.assign({}, TASK_DEFAULT, b, { id: uid() });
      t.rooms = normalizeRooms(b.rooms && b.rooms.length ? b.rooms : b.room);
      t.room = t.rooms[0] || '';
      if (!t.name) t.name = (t.type === 'novel' ? '小说任务' : (t.type === 'js' ? 'JS 任务' : '文本任务'));
      tasks.add(t);
      return send(res, 200, { ok: true, task: t });
    }
    let m = p.match(/^\/api\/tasks\/([^/]+)$/);
    if (m) {
      const t = tasks.get(decodeURIComponent(m[1]));
      if (!t) return fail(res, 404, '任务不存在');
      if (req.method === 'PUT') {
        const b = await readJson(req);
        const hadRooms = (b.rooms !== undefined || b.room !== undefined);
        if (hadRooms) { b.rooms = normalizeRooms(b.rooms ?? b.room); b.room = b.rooms[0] || ''; }
        const task = tasks.update(t.id, b);
        return send(res, 200, { ok: true, task });
      }
      if (req.method === 'DELETE') {
        tasks.remove(t.id);
        if (core.session.task?.id === t.id) await core.session.stop();
        return send(res, 200, { ok: true });
      }
    }
    m = p.match(/^\/api\/tasks\/([^/]+)\/start$/);
    if (m && req.method === 'POST') {
      const t = tasks.get(decodeURIComponent(m[1]));
      if (!t) return fail(res, 404, '任务不存在');
      await core.session.start(t);
      return send(res, 200, { ok: true });
    }
    // ---- session ----
    if (p === '/api/session' && req.method === 'GET') return send(res, 200, { ok: true, session: core.session.snapshot() });
    if (p === '/api/session/pause' && req.method === 'POST') { core.session.pause(); return send(res, 200, { ok: true, session: core.session.snapshot() }); }
    if (p === '/api/session/resume' && req.method === 'POST') { await core.session.resume(); return send(res, 200, { ok: true, session: core.session.snapshot() }); }
    if (p === '/api/session/stop' && req.method === 'POST') { await core.session.stop(); return send(res, 200, { ok: true, session: core.session.snapshot() }); }
    if (p === '/api/logout' && req.method === 'POST') {
      await monitor.logout();
      logs.add('已退出登录（已清除服务器上的斗鱼 Cookie）');
      return send(res, 200, { ok: true, loggedIn: false });
    }
    // ---- novels ----
    if (p === '/api/novels' && req.method === 'GET') {
      return send(res, 200, { ok: true, novels: novels.list.map(novelBrief) });
    }
    if (p === '/api/novels/import' && req.method === 'POST') {
      const buf = await readBody(req, 20 * 1024 * 1024);
      const name = decodeURIComponent(req.headers['x-filename'] || 'novel.txt');
      const title = name.replace(/\.[^.]+$/, '') || '未命名';
      try {
        const n = novels.importText(title, buf);
        return send(res, 200, { ok: true, novel: novelBrief(n) });
      } catch (e) { return fail(res, 400, e.message); }
    }
    m = p.match(/^\/api\/novels\/([^/]+)$/);
    if (m) {
      const n = novels.get(decodeURIComponent(m[1]));
      if (!n) return fail(res, 404, '小说不存在');
      if (req.method === 'GET') {
        const idx = novels.loadIdx(n);
        const preview = [];
        for (let i = Math.max(0, n.progressChunk - 1); i < Math.min(idx.chunks.length, n.progressChunk + 6); i++) {
          preview.push({ i, text: idx.chunks[i], cur: i === n.progressChunk });
        }
        return send(res, 200, { ok: true, novel: Object.assign({}, n, { percent: novels.percent(n) }), preview: preview });
      }
      if (req.method === 'PUT') {
        const b = await readJson(req);
        if (novelInUse(n)) return fail(res, 409, '请先停止使用这本小说的任务');
        const shouldRechunk = b.rechunk === true || (b.minLen !== undefined && Number(b.minLen) !== n.minLen)
          || (b.maxLen !== undefined && Number(b.maxLen) !== n.maxLen)
          || (b.keepPunct !== undefined && !!b.keepPunct !== !!n.keepPunct)
          || (b.skipTitles !== undefined && !!b.skipTitles !== !!n.skipTitles)
          || (b.punct !== undefined && String(b.punct) !== String(n.punct));
        for (const k of ['title', 'intervalSec', 'jitterPct', 'hourlyCap', 'endCondition', 'endCount', 'startMode', 'confirmSend']) {
          if (b[k] !== undefined) n[k] = b[k];
        }
        if (b.room !== undefined) n.room = normalizeRooms(b.room).join(',');
        if (b.minLen !== undefined) n.minLen = Math.max(1, Math.min(50, Number(b.minLen)));
        if (b.maxLen !== undefined) n.maxLen = Math.max(1, Math.min(50, Number(b.maxLen)));
        if (b.minLen !== undefined || b.maxLen !== undefined) n.minLen = Math.min(n.minLen, n.maxLen);
        if (b.keepPunct !== undefined) n.keepPunct = !!b.keepPunct;
        if (b.skipTitles !== undefined) n.skipTitles = !!b.skipTitles;
        if (b.punct !== undefined) n.punct = String(b.punct);
        if (shouldRechunk) novels.rechunk(n);
        else novels.save();
        return send(res, 200, { ok: true, novel: novelBrief(n), rechunked: shouldRechunk });
      }
      if (req.method === 'DELETE') {
        if (novelInUse(n)) return fail(res, 409, '请先停止使用这本小说的任务');
        novels.delete(n);
        return send(res, 200, { ok: true });
      }
    }
    m = p.match(/^\/api\/novels\/([^/]+)\/(progress|reset|start|try|preview)$/);
    if (m) {
      const n = novels.get(decodeURIComponent(m[1]));
      if (!n) return fail(res, 404, '小说不存在');
      const act = m[2];
      if (req.method === 'POST') {
        if (act === 'progress') {
          const b = await readJson(req);
          if (novelInUse(n) && core.session.blockKind !== 'unknown') return fail(res, 409, '请先停止任务再跳转');
          novels.jumpTo(n, Number(b.chunk) || 0);
        } else if (act === 'reset') {
          if (novelInUse(n)) return fail(res, 409, '请先停止任务再重置');
          novels.resetProgress(n);
        } else if (act === 'start') {
          await core.session.startNovel(n);
        } else if (act === 'try') {
          await core.session.trySendNext(n);
        }
        return send(res, 200, { ok: true, novel: novelBrief(n) });
      }
      if (act === 'preview' && req.method === 'GET') {
        const idx = novels.loadIdx(n);
        const from = Math.max(0, Number(u.searchParams.get('from') || n.progressChunk));
        const count = Math.min(50, Number(u.searchParams.get('n') || 10));
        const out = [];
        for (let i = from; i < Math.min(idx.chunks.length, from + count); i++) out.push({ i, text: idx.chunks[i] });
        return send(res, 200, { ok: true, chunks: out, total: idx.chunks.length });
      }
    }
    // ---- logs & backup ----
    if (p === '/api/logs' && req.method === 'GET') {
      const since = Number(u.searchParams.get('since') || 0);
      return send(res, 200, { ok: true, logs: logs.since(since), seq: logs.seq });
    }
    if (p === '/api/logs/clear' && req.method === 'POST') { logs.clear(); return send(res, 200, { ok: true }); }
    if (p === '/api/backup' && req.method === 'GET') {
      return send(res, 200, { ok: true, tasks: tasks.list, novels: novels.list.map(novelBrief) });
    }
    if (p === '/api/restore' && req.method === 'POST') {
      const b = await readJson(req);
      if (core.session.isActive()) return fail(res, 409, '请先停止任务再恢复备份');
      if (Array.isArray(b.tasks)) tasks.replaceAll(b.tasks);
      if (Array.isArray(b.novels)) {
        for (const src of b.novels) {
          const n = novels.get(src.id) || novels.list.find((x) => x.title === src.title);
          if (!n) continue;
          for (const k of ['room', 'intervalSec', 'jitterPct', 'hourlyCap', 'endCondition', 'endCount', 'startMode', 'confirmSend']) {
            if (src[k] !== undefined) n[k] = src[k];
          }
          if (src.progressChunk !== undefined) n.progressChunk = Math.max(0, Math.min(Math.trunc(Number(src.progressChunk)) || 0, n.chunkCount));
        }
        novels.save();
      }
      return send(res, 200, { ok: true });
    }
    return fail(res, 404, '未知接口');
  } catch (e) {
    console.error(e);
    return fail(res, 500, e.message || String(e));
  }
});

async function shutdown(restart = false) {
  if (closing) return;
  closing = true;
  logs.add(restart ? '正在重启斗鱼助手服务' : '服务停止');
  const exitCode = restart ? RESTART_EXIT : 0;
  const forceExit = setTimeout(() => process.exit(restart ? RESTART_EXIT : 1), 12000);
  forceExit.unref();
  const drained = new Promise(resolve => server.close(resolve));
  server.closeIdleConnections?.();
  try {
    await Promise.all([drained, monitor.stop()]);
  } catch (e) {
    console.error('清理服务时发生错误', e.message);
  }
  process.exit(exitCode);
}

if (require.main === module) {
  process.on('SIGTERM', () => shutdown());
  process.on('SIGINT', () => shutdown());
  process.on('disconnect', () => shutdown());
  server.listen(PORT, '0.0.0.0', () => {
    console.log('DouyuAssist web listening on ' + PORT);
    monitor.start();
  });
}

module.exports = { server, monitor };
