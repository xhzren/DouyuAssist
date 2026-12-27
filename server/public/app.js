const $ = (id) => document.getElementById(id);
const S = { tasks: [], novels: [], editingTask: null, novelId: null, lastSeq: 0, tab: 'home', media: false, overview: null, logLines: [] };

function esc(s) { return String(s == null ? '' : s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c])); }

async function api(path, opts) {
  opts = opts || {};
  const o = Object.assign({ credentials: 'same-origin' }, opts);
  if (typeof AbortSignal !== 'undefined' && AbortSignal.timeout && !o.method) o.signal = AbortSignal.timeout(15000);
  if (o.body && typeof o.body === 'string') {
    o.headers = Object.assign({ 'Content-Type': 'application/json' }, o.headers || {});
  }
  const r = await fetch(path, o);
  if (r.status === 401) { showLogin(); throw new Error('未登录'); }
  const j = await r.json().catch(() => ({}));
  if (j.error) throw new Error(j.error);
  return j;
}

function showLogin() {
  S.overview = null;
  endRestart();
  restartedId = null;
  restartHint(restartHelp);
  clearInterval(timerOv); clearInterval(timerLog); clearInterval(timerPv);
  timerOv = timerLog = timerPv = null;
  $('loginView').classList.remove('hidden');
  $('app').classList.add('hidden');
}
function showApp() {
  $('loginView').classList.add('hidden');
  $('app').classList.remove('hidden');
  startPolling();
  refreshTasks(); refreshNovels();
}

// ---------- auth ----------
$('pwBtn').onclick = async () => {
  try {
    await api('/api/auth', { method: 'POST', body: JSON.stringify({ password: $('pw').value }) });
    $('pwErr').textContent = '';
    showApp();
  } catch (e) { $('pwErr').textContent = e.message; }
};
$('pw').addEventListener('keydown', (e) => { if (e.key === 'Enter') $('pwBtn').click(); });

// ---------- tabs ----------
document.querySelectorAll('nav.tabs button').forEach((b) => {
  b.onclick = () => {
    S.tab = b.dataset.tab;
    document.querySelectorAll('nav.tabs button').forEach((x) => x.classList.toggle('on', x === b));
    ['home', 'preview', 'tasks', 'novels', 'me'].forEach((t) => $('tab-' + t).classList.toggle('active', t === S.tab));
    if (S.tab === 'novels') refreshNovels();
    if (S.tab === 'tasks') refreshTasks();
    if (S.tab === 'preview') refreshPreview();
  };
});

// ---------- polling ----------
let timerOv = null, timerLog = null, timerPv = null;
let loadingOverview = false, loadingLogs = false, loadingPreview = false;
function startPolling() {
  if (!timerOv) timerOv = setInterval(loadOverview, 1500);
  if (!timerLog) timerLog = setInterval(loadLogs, 1200);
  if (!timerPv) timerPv = setInterval(() => { if (S.tab === 'preview') refreshPreview(); }, 2500);
  loadOverview(); loadLogs();
}

async function loadOverview() {
  if (loadingOverview) return;
  loadingOverview = true;
  try {
    const j = await api('/api/overview');
    if (!j.ok || !j.session) throw new Error('控制台正在重新连接');
    serviceStatus(j);
    S.overview = j; S.media = !!j.mediaEnabled;
    $('loginChip').textContent = j.loggedIn ? '已登录' : '未登录';
    $('loginChip').className = 'chip ' + (j.loggedIn ? 'ok' : 'bad');
    const ready = j.browserStatus === 'ready';
    $('loginHint').textContent = ready
      ? (j.loggedIn ? '已检测到登录信息' : '未登录，请点「扫码登录」') + ' · 页面数 ' + j.pageCount
      : (j.browserStatus === 'starting' ? '正在启动浏览器…' : '浏览器正在恢复，请查看日志');
    $('qrBtn').disabled = !ready;
    $('sResume').disabled = !ready || j.session.blockKind === 'cap';
    $('stateChip').textContent = j.session.stateLabel + (j.session.taskName ? ' · ' + j.session.taskName : '');
    $('stateChip').className = 'chip' + (j.session.state === 2 || j.session.state === 3 ? ' ok' : '');
    $('pvUrl').textContent = j.url || '';
    $('pvMedia').textContent = S.media ? '画面：开' : '画面：关';
    renderSession();
    if ($('qrModal').classList.contains('show') && j.loggedIn) closeQr();
  } catch (e) {
    $('loginHint').textContent = '控制台连接中断，正在重试…';
  } finally { loadingOverview = false; }
}

function sessionHtml(s) {
  let h = '<div class="small">状态：' + esc(s.stateLabel) + (s.message ? ' · ' + esc(s.message) : '') + '</div>';
  h += '<div class="small">' + esc(s.stats) + (s.taskName ? ' · 任务 ' + esc(s.taskName) : '') + '</div>';
  if (s.novelTitle) h += '<div class="small">小说：' + esc(s.novelTitle) + ' ' + s.progressChunk + '/' + s.chunkCount + '</div>';
  if (s.nextText) h += '<div class="next" style="margin-top:6px">下一句：' + esc(s.nextText) + '</div>';
  if (s.workers && s.workers.length) {
    h += '<div class="small" style="margin-top:4px">' + s.workers.map((w) =>
      '房间 ' + esc(w.room) + '：' + esc(w.state) + ' 已处理' + w.sentOk +
      (w.unconfirmed ? '（其中未确认 ' + w.unconfirmed + '）' : '') + ' 失败' + w.failed + (w.message ? ' · ' + esc(w.message) : '')
    ).join('<br>') + '</div>';
  }
  return h;
}
function renderSession() {
  if (!S.overview) return;
  const s = S.overview.session;
  $('homeSession').innerHTML = sessionHtml(s);
  $('taskSession').innerHTML = sessionHtml(s);
}

// ---------- logs ----------
async function loadLogs() {
  if (loadingLogs) return;
  loadingLogs = true;
  try {
    const j = await api('/api/logs?since=' + S.lastSeq);
    if (j.seq < S.lastSeq) { S.lastSeq = 0; S.logLines = []; return; }
    if (j.logs && j.logs.length) {
      S.lastSeq = j.seq;
      for (const e of j.logs) S.logLines.push(e);
      if (S.logLines.length > 2000) S.logLines = S.logLines.slice(-2000);
      const cls = ['homeLogs', 'allLogs'];
      for (const id of cls) {
        const el = $(id); const stick = el.scrollTop + el.clientHeight >= el.scrollHeight - 30;
        el.innerHTML = S.logLines.slice(id === 'homeLogs' ? -5 : 0).map((e) => esc(new Date(e.t).toLocaleTimeString('zh-CN', { hour12: false }) + '  ' + e.text)).join('\n');
        if (stick) el.scrollTop = el.scrollHeight;
      }
    }
  } catch (e) { /* retry next poll */ }
  finally { loadingLogs = false; }
}
$('logClear').onclick = async () => { await api('/api/logs/clear', { method: 'POST' }); S.logLines = []; S.lastSeq = 0; $('allLogs').innerHTML = ''; $('homeLogs').innerHTML = ''; };

// ---------- service restart ----------
let restartPending = null;
let restartedId = null;
const restartHelp = $('restartHint').textContent;

function restartHint(text, kind = '') {
  $('restartHint').textContent = text;
  $('restartHint').dataset.kind = kind;
}

function endRestart() {
  if (restartPending) clearTimeout(restartPending.timer);
  restartPending = null;
  $('restartLabel').textContent = '重启服务';
  $('restartBtn').disabled = !S.overview?.canRestart;
}

function serviceStatus(j) {
  const previousId = S.overview?.instanceId;
  if (previousId && previousId !== j.instanceId) {
    S.lastSeq = 0;
    S.logLines = [];
    $('homeLogs').textContent = $('allLogs').textContent = '';
    refreshTasks();
    refreshNovels();
  }
  if (!j.canRestart || !j.instanceId) {
    endRestart();
    $('restartBtn').disabled = true;
    restartHint('当前服务不支持网页重启，请检查启动方式。', 'error');
    return;
  }
  if (restartPending) {
    if (j.instanceId === restartPending.id) return;
    endRestart();
    restartedId = j.instanceId;
  }
  $('restartBtn').disabled = false;
  if (restartedId === j.instanceId) {
    const ready = j.browserStatus === 'ready';
    restartHint(ready ? '服务已重启，浏览器已就绪。请核对进度后再启动任务。' :
      '服务已重启，' + (j.browserStatus === 'starting' ? '浏览器正在启动…' : '浏览器正在恢复，请查看日志。'),
      ready ? 'ok' : '');
    if (ready) restartedId = null;
  }
}

$('restartBtn').onclick = async () => {
  const j = S.overview;
  if (restartPending || !j?.canRestart || !j.instanceId) return;
  const active = j.session.active || j.trialActive;
  const warning = active ? '当前任务或试发将停止，尚未确认的内容可能已经发出。\n' : '';
  if (!confirm('确认重启斗鱼助手服务？\n' + warning +
      '网页会短暂断开。已保存的任务和小说进度将保留，重启后不会自动发送。')) return;
  const pending = restartPending = { id: j.instanceId };
  restartedId = null;
  $('restartBtn').disabled = true;
  $('restartLabel').textContent = '重启中…';
  restartHint('正在重启，网页会自动重新连接…');
  pending.timer = setTimeout(() => {
    if (restartPending !== pending) return;
    endRestart();
    restartHint('等待重启超时，请检查服务状态。网页仍在尝试连接。', 'error');
  }, 45000);
  try {
    const result = await api('/api/service/restart', {
      method: 'POST',
      headers: { 'X-DouyuAssist-Restart': pending.id, 'X-Stop-Active': active ? 'yes' : 'no' }
    });
    if (restartPending === pending && !result.restarting) {
      restartHint('未收到重启确认，正在检查服务状态…');
    }
  } catch (e) {
    if (restartPending !== pending) return;
    // A dropped connection may mean shutdown has already begun. Never resend.
    if (e instanceof TypeError) {
      restartHint('连接已中断，正在等待服务重新连接…');
      return;
    }
    endRestart();
    restartHint(e.message, 'error');
  }
};

// ---------- login / qr ----------
$('qrBtn').onclick = async () => {
  try {
    $('qrHint').textContent = '正在获取二维码…';
    $('qrModal').classList.add('show');
    const j = await api('/api/qr', { method: 'POST', body: JSON.stringify({}) });
    $('qrImg').src = j.qr;
    $('qrHint').textContent = '用斗鱼 App 扫码，成功后自动关闭';
  } catch (e) { $('qrHint').textContent = e.message; }
};
$('qrRefresh').onclick = async () => {
  try { const j = await api('/api/qr/refresh', { method: 'POST', body: '{}' }); $('qrImg').src = j.qr; $('qrHint').textContent = '二维码已刷新'; }
  catch (e) { $('qrHint').textContent = e.message; }
};
$('qrClose').onclick = closeQr;
function closeQr() { $('qrModal').classList.remove('show'); }

$('logoutBtn').onclick = async () => {
  if (!confirm('退出登录（清除服务器上的斗鱼 Cookie）？')) return;
  try {
    await api('/api/logout', { method: 'POST', body: '{}' });
    await loadOverview();
    alert('已退出登录');
  } catch (e) { alert(e.message); }
};

// ---------- room ----------
async function openRoom(inp) {
  const room = String(inp.value || '').trim();
  if (!room) { alert('请输入直播间号'); return; }
  try { await api('/api/room', { method: 'POST', body: JSON.stringify({ room }) }); }
  catch (e) { alert(e.message); return; }
  document.querySelector('nav.tabs button[data-tab="preview"]').click();
}
$('homeOpen').onclick = () => openRoom($('homeRoom'));
$('pvOpen').onclick = () => openRoom($('pvRoom'));
$('pvMedia').onclick = async () => {
  const j = await api('/api/media', { method: 'POST', body: JSON.stringify({ enabled: !S.media }) });
  S.media = !!j.mediaEnabled; $('pvMedia').textContent = S.media ? '画面：开' : '画面：关';
  refreshPreview();
};
function refreshPreview() {
  if (document.hidden || loadingPreview) return;
  loadingPreview = true;
  const view = $('view');
  view.onload = view.onerror = () => { loadingPreview = false; };
  view.src = '/api/preview.jpg?t=' + Date.now();
}

// ---------- session buttons ----------
$('sPause').onclick = async () => { await api('/api/session/pause', { method: 'POST', body: '{}' }); loadOverview(); };
$('sResume').onclick = async () => {
  const { session } = await api('/api/session');
  if (session.blockKind === 'unknown' && !confirm('上轮可能已经发送。请先核对进度，确定要从当前句继续吗？')) return;
  await api('/api/session/resume', { method: 'POST', body: '{}' });
  loadOverview();
};
$('sStop').onclick = async () => { await api('/api/session/stop', { method: 'POST', body: '{}' }); loadOverview(); };

// ---------- tasks ----------
async function refreshTasks() {
  try {
    const j = await api('/api/tasks');
    S.tasks = j.tasks || [];
    const el = $('taskList');
    if (!S.tasks.length) { el.innerHTML = '<p class="small">还没有任务。在下方新建：固定文本 / 自定义 JS / 按小说自动切句发送。</p>'; }
    else {
      el.innerHTML = S.tasks.map((t) => {
        const typeLabel = t.type === 'novel' ? '小说' : (t.type === 'js' ? 'JS' : '文本');
        const novelNames = (t.novelIds || []).map((id) => (S.novels.find((n) => n.id === id) || {}).title || id).join('、');
        const rooms = (t.rooms && t.rooms.length ? t.rooms : (t.room ? [t.room] : []));
        return '<div class="item"><div class="t">' + esc(t.name || '未命名') + '</div>'
          + '<div class="s">' + typeLabel + (novelNames ? ' · ' + esc(novelNames) : '') + (rooms.length ? ' · 房间 ' + esc(rooms.join(', ')) : '')
          + ' · ' + t.intervalSec + 's' + (t.jitterPct ? '±' + t.jitterPct + '%' : '')
          + ' · 上限 ' + (t.hourlyCap > 0 ? t.hourlyCap + '/时' : '无') + ' · ' + esc(t.endCondition)
          + (t.confirmSend ? '' : ' · 不确认') + '</div>'
          + '<div class="acts"><button data-act="start" data-id="' + t.id + '">启动</button>'
          + '<button data-act="edit" data-id="' + t.id + '">编辑</button>'
          + '<button data-act="del" data-id="' + t.id + '" class="danger">删除</button></div></div>';
      }).join('');
    }
    renderNovelChecks();
  } catch (e) { /* ignore */ }
}
$('taskList').onclick = async (ev) => {
  const b = ev.target.closest('button'); if (!b) return;
  const id = b.dataset.id, act = b.dataset.act;
  const t = S.tasks.find((x) => x.id === id); if (!t) return;
  if (act === 'start') { await api('/api/tasks/' + id + '/start', { method: 'POST', body: '{}' }); loadOverview(); }
  else if (act === 'edit') { fillTaskForm(t); }
  else if (act === 'del') { if (confirm('删除任务「' + t.name + '」？')) { await api('/api/tasks/' + id, { method: 'DELETE' }); refreshTasks(); } }
};

function renderNovelChecks() {
  const wrap = $('tNovelChecks');
  wrap.innerHTML = S.novels.map((n) => '<label style="color:var(--fg)"><input type="checkbox" value="' + n.id + '" style="width:auto"> ' + esc(n.title) + ' （' + n.chunkCount + ' 句，' + n.percent + '%）</label>').join('') || '<p class="small">还没有导入小说（在「小说」页导入 TXT）。</p>';
}
$('tType').onchange = () => { $('tNovelWrap').classList.toggle('hidden', $('tType').value !== 'novel'); };

function fillTaskForm(t) {
  S.editingTask = t ? t.id : null;
  $('taskFormTitle').textContent = t ? '编辑任务' : '新建任务';
  $('tName').value = t ? t.name : '';
  $('tType').value = t ? t.type : 'text';
  $('tRoom').value = t ? (t.rooms && t.rooms.length ? t.rooms.join(', ') : (t.room || '')) : '';
  $('tPayload').value = t ? t.payload : '';
  $('tInterval').value = t ? t.intervalSec : 30;
  $('tJitter').value = t ? t.jitterPct : 20;
  $('tCap').value = t ? t.hourlyCap : 120;
  $('tEnd').value = t ? t.endCondition : 'book';
  $('tCount').value = t ? t.count : 100;
  $('tStart').value = t ? t.startMode : 'progress';
  $('tConfirm').checked = t ? !!t.confirmSend : true;
  renderNovelChecks();
  document.querySelectorAll('#tNovelChecks input').forEach((c) => { c.checked = !!(t && (t.novelIds || []).includes(c.value)); });
  $('tType').onchange();
  $('taskFormCard').scrollIntoView({ behavior: 'smooth' });
}
$('tReset').onclick = () => fillTaskForm(null);
$('tSave').onclick = async () => {
  const roomStr = $('tRoom').value.trim();
  const rooms = roomStr.split(/[,，、\s]+/).map((x) => x.replace(/[^0-9a-zA-Z]/g, '')).filter(Boolean);
  const body = {
    name: $('tName').value.trim(), type: $('tType').value, room: rooms[0] || '', rooms,
    payload: $('tPayload').value, intervalSec: Number($('tInterval').value) || 30,
    jitterPct: Number($('tJitter').value) || 0, hourlyCap: Number($('tCap').value) || 0,
    endCondition: $('tEnd').value, count: Number($('tCount').value) || 0,
    startMode: $('tStart').value, confirmSend: $('tConfirm').checked,
    novelIds: Array.from(document.querySelectorAll('#tNovelChecks input:checked')).map((c) => c.value)
  };
  try {
    if (S.editingTask) await api('/api/tasks/' + S.editingTask, { method: 'PUT', body: JSON.stringify(body) });
    else await api('/api/tasks', { method: 'POST', body: JSON.stringify(body) });
    S.editingTask = null; fillTaskForm(null); refreshTasks();
  } catch (e) { alert(e.message); }
};

// ---------- novels ----------
async function refreshNovels() {
  try {
    const j = await api('/api/novels');
    S.novels = j.novels || [];
    const el = $('novelList');
    if (!S.novels.length) el.innerHTML = '<p class="small">还没有小说。导入 txt 后自动切句并生成进度。</p>';
    else el.innerHTML = S.novels.map((n) => '<div class="item"><div class="t">' + esc(n.title) + '</div>'
      + '<div class="s">' + n.progressChunk + '/' + n.chunkCount + ' 句 · ' + n.percent + '%' + (n.room ? ' · 房间 ' + esc(n.room) : '') + ' · ' + n.charLength + ' 字</div>'
      + '<div class="acts"><button data-nid="' + n.id + '">打开</button></div></div>').join('');
    renderNovelChecks();
  } catch (e) { /* ignore */ }
}
$('novelList').onclick = (ev) => {
  const b = ev.target.closest('button[data-nid]'); if (!b) return;
  openNovel(b.dataset.nid);
};
$('novelImport').onclick = async () => {
  const f = $('novelFile').files[0];
  if (!f) { alert('请选择 txt 文件'); return; }
  try {
    const buf = await f.arrayBuffer();
    const j = await api('/api/novels/import', { method: 'POST', body: buf, headers: { 'Content-Type': 'application/octet-stream', 'x-filename': encodeURIComponent(f.name) } });
    $('novelFile').value = '';
    await refreshNovels();
    alert('导入成功：' + j.novel.title + '，共 ' + j.novel.chunkCount + ' 句');
  } catch (e) { alert(e.message); }
};

async function openNovel(id) {
  S.novelId = id;
  const j = await api('/api/novels/' + id);
  const n = j.novel;
  $('novelDetail').classList.remove('hidden');
  $('ndTitle').textContent = n.title;
  $('ndMeta').textContent = n.progressChunk + '/' + n.chunkCount + ' 句 · ' + n.percent + '% · ' + n.charLength + ' 字';
  $('ndNext').textContent = j.preview && j.preview.find((x) => x.cur) ? j.preview.find((x) => x.cur).text : '（没有下一句）';
  $('ndMin').value = n.minLen; $('ndMax').value = n.maxLen;
  $('ndPunct').value = n.punct; $('ndKeep').checked = !!n.keepPunct; $('ndSkip').checked = !!n.skipTitles;
  $('ndRoom').value = n.room || '';
  $('ndInterval').value = n.intervalSec; $('ndJitter').value = n.jitterPct; $('ndCap').value = n.hourlyCap;
  $('ndEnd').value = n.endCondition; $('ndEndCount').value = n.endCount; $('ndStart').value = n.startMode;
  $('ndConfirm').checked = !!n.confirmSend;
  $('ndPreview').textContent = (j.preview || []).map((x) => (x.cur ? '▶ ' : '  ') + x.i + '. ' + x.text).join('\n');
  $('novelDetail').scrollIntoView({ behavior: 'smooth' });
  refreshNovels();
}

$('ndSaveRule').onclick = async () => {
  try {
    const j = await api('/api/novels/' + S.novelId, { method: 'PUT', body: JSON.stringify({
      minLen: Number($('ndMin').value) || 5, maxLen: Number($('ndMax').value) || 20,
      rechunk: true, punct: $('ndPunct').value.trim(), keepPunct: $('ndKeep').checked, skipTitles: $('ndSkip').checked
    }) });
    await openNovel(S.novelId);
    alert(j.rechunked ? '已按原文位置重新切句，请核对下一句' : '规则未变化');
  } catch (e) { alert(e.message); }
};
$('ndSaveSet').onclick = async () => {
  try {
    await api('/api/novels/' + S.novelId, { method: 'PUT', body: JSON.stringify({
      room: $('ndRoom').value.trim(), intervalSec: Number($('ndInterval').value) || 30,
      jitterPct: Number($('ndJitter').value) || 0, hourlyCap: Number($('ndCap').value) || 0,
      endCondition: $('ndEnd').value, endCount: Number($('ndEndCount').value) || 0,
      startMode: $('ndStart').value, confirmSend: $('ndConfirm').checked
    }) });
    await openNovel(S.novelId);
    alert('发送设置已保存');
  } catch (e) { alert(e.message); }
};
$('ndStartBtn').onclick = async () => { await api('/api/novels/' + S.novelId + '/start', { method: 'POST', body: '{}' }); loadOverview(); };
$('ndTry').onclick = async () => { await api('/api/novels/' + S.novelId + '/try', { method: 'POST', body: '{}' }); };
$('ndReset').onclick = async () => { if (confirm('把进度重置为第 0 句？')) { await api('/api/novels/' + S.novelId + '/reset', { method: 'POST', body: '{}' }); openNovel(S.novelId); } };
$('ndJumpBtn').onclick = async () => { await api('/api/novels/' + S.novelId + '/progress', { method: 'POST', body: JSON.stringify({ chunk: Number($('ndJump').value) || 0 }) }); openNovel(S.novelId); };
$('ndDelete').onclick = async () => {
  if (!confirm('删除这本小说？文件与进度都会删除。')) return;
  await api('/api/novels/' + S.novelId, { method: 'DELETE' });
  $('novelDetail').classList.add('hidden'); S.novelId = null; refreshNovels();
};

for (const id of ['ndReset', 'ndJumpBtn', 'ndDelete', 'ndTry', 'ndStartBtn', 'sResume', 'sPause', 'sStop']) {
  const handle = $(id).onclick;
  $(id).onclick = async () => {
    try { await handle(); } catch (e) { alert(e.message); }
  };
}

// ---------- backup ----------
$('backupBtn').onclick = async () => {
  const j = await api('/api/backup');
  const blob = new Blob([JSON.stringify(j, null, 2)], { type: 'application/json' });
  const a = document.createElement('a');
  a.href = URL.createObjectURL(blob); a.download = 'douyu-backup.json'; a.click();
};
$('restoreBtn').onclick = () => {
  const inp = document.createElement('input'); inp.type = 'file'; inp.accept = '.json';
  inp.onchange = async () => {
    const f = inp.files[0]; if (!f) return;
    try {
      const txt = await f.text();
      await api('/api/restore', { method: 'POST', body: txt });
      refreshTasks(); refreshNovels(); alert('已导入备份');
    } catch (e) { alert(e.message); }
  };
  inp.click();
};

// ---------- boot ----------
(async () => {
  try {
    const r = await fetch('/api/auth', { credentials: 'same-origin' });
    const j = await r.json();
    if (j.authed) showApp(); else showLogin();
  } catch (e) { showLogin(); }
})();
