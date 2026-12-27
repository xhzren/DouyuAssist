'use strict';

const STATE_IDLE = 0, STATE_PREPARING = 1, STATE_RUNNING = 2, STATE_WAITING = 3,
  STATE_PAUSED = 4, STATE_BLOCKED = 5, STATE_DONE = 6;
const KIND_CAP = 'cap', KIND_LOGIN = 'login';

function clipV(s, n) {
  if (s == null) return '';
  s = String(s).replace(/\n/g, ' ');
  return s.length <= n ? s : s.substring(0, n) + '…';
}
function fmtDuration(ms) {
  const s = Math.max(0, Math.floor(ms / 1000));
  const m = Math.floor(s / 60), hh = Math.floor(m / 60);
  const pad = (x) => String(x).padStart(2, '0');
  return hh > 0 ? `${hh}:${pad(m % 60)}:${pad(s % 60)}` : `${pad(m)}:${pad(s % 60)}`;
}
function normalizeRooms(x) {
  const arr = Array.isArray(x) ? x : String(x == null ? '' : x).split(/[,，、\s]+/);
  const out = [];
  for (const s of arr) {
    const r = String(s || '').replace(/[^0-9a-zA-Z]/g, '');
    if (r && out.indexOf(r) < 0) out.push(r);
  }
  return out;
}
function sameRooms(a, b) {
  if (a.length !== b.length) return false;
  for (let i = 0; i < a.length; i++) if (a[i] !== b[i]) return false;
  return true;
}
const { setTimeout: sleep } = require('node:timers/promises');

function isRoom(url, room) {
  try {
    const u = new URL(url);
    return ['www.douyu.com', 'douyu.com'].includes(u.hostname) &&
      u.pathname.replace(/^\/|\/$/g, '') === room;
  } catch { return false; }
}
// 直播页刚打开时弹幕长连接还没完全就绪，立刻发送会被服务器丢弃（实测加载后 20 秒内发送容易丢），
// 所以新加载/重载的页面先预热等待再发。
const WARM_MS = 25000;

class Worker {
  constructor(session, room) {
    this.session = session;
    this.room = room;
    this.key = 'room:' + room;
    this.state = 'idle';       // idle | preparing | sending | done | waiting | blocked
    this.message = '';
    this.awaiting = false;
    this.consecutiveFail = 0;
    this.unconfirmed = 0;
    this.sentOk = 0;
    this.failed = 0;
    this.lastSentAt = 0;
    this.lastFailReason = '';
    this.disabled = false;
    this.disabledMsg = '';
  }
  log(msg) { this.session.core.logs.add('[' + this.room + '] ' + msg); }
  snap() {
    return {
      room: this.room, state: this.state, message: this.message,
      awaiting: this.awaiting, sentOk: this.sentOk, unconfirmed: this.unconfirmed, failed: this.failed,
      consecutiveFail: this.consecutiveFail, disabled: this.disabled,
      disabledMsg: this.disabledMsg, lastSentAt: this.lastSentAt
    };
  }
}

class Session {
  constructor(core) {
    this.core = core;
    this.state = STATE_IDLE;
    this.message = '';
    this.task = null;
    this.taskRooms = [];
    this.workers = [];
    this.novelIdx = 0;
    this.unconfirmed = 0;
    this.sentOk = 0;        // 已处理轮数，沿用旧的 API 字段名
    this.failed = 0;        // 没有任何直播间成功的轮数
    this.consecutiveFail = 0;
    this.startedAt = 0;
    this.lastSentAt = 0;
    this.hourStart = 0;
    this.sentThisHour = 0;
    this.nextText = '';
    this.blockKind = '';
    this.plannedIntervalMs = 30000;
    this.roundStartAt = 0;
    this.round = null;
    this.pendingProgress = false;
    this.trial = null;
    this.roundUnconfirmed = 0;
    this.roundDone = 0;
    this.roundTotal = 0;
    this.roundText = '';
    this.pendingTimer = null;
    this.hourTimer = null;
  }

  stateLabel() {
    switch (this.state) {
      case STATE_PREPARING: return '准备中';
      case STATE_RUNNING: return '运行中';
      case STATE_WAITING: return '等待下一次';
      case STATE_PAUSED: return '已暂停';
      case STATE_BLOCKED: return '受阻';
      case STATE_DONE: return '已完成';
      default: return '空闲';
    }
  }
  isActive() { return this.state !== STATE_IDLE && this.state !== STATE_DONE; }
  statsText() {
    const dur = this.startedAt > 0 ? Date.now() - this.startedAt : 0;
    const note = this.unconfirmed ? '（其中 ' + this.unconfirmed + ' 轮未确认）' : '';
    return '已处理 ' + this.sentOk + ' 轮' + note + ' · 失败 ' + this.failed + ' 轮 · ' + fmtDuration(dur);
  }
  snapshot() {
    const t = this.task;
    const n = this.currentNovel();
    return {
      state: this.state, stateLabel: this.stateLabel(), message: this.message,
      taskId: t ? t.id : null, taskName: t ? t.name : '', taskType: t ? t.type : '',
      novelId: n ? n.id : null, novelTitle: n ? n.title : '',
      progressChunk: n ? n.progressChunk : 0, chunkCount: n ? n.chunkCount : 0,
      sentOk: this.sentOk, unconfirmed: this.unconfirmed, failed: this.failed, nextText: this.nextText,
      stats: this.statsText(), lastSentAt: this.lastSentAt,
      active: this.isActive(), blockKind: this.blockKind,
      workers: this.workers.map((w) => w.snap()),
      workerCount: this.workers.length
    };
  }

  currentNovel() {
    if (!this.task || this.task.type !== 'novel') return null;
    const ids = this.task.novelIds || [];
    if (this.novelIdx < 0 || this.novelIdx >= ids.length) return null;
    return this.core.novels.get(ids[this.novelIdx]);
  }

  roomsForTask(t) {
    let r = normalizeRooms(t.rooms && t.rooms.length ? t.rooms : t.room);
    if (!r.length && t.type === 'novel') {
      for (const id of t.novelIds || []) {
        const n = this.core.novels.get(id);
        const nr = normalizeRooms(n && n.room);
        if (nr.length) return nr;
      }
    }
    return r;
  }

  // ---------- control ----------

  async start(task) {
    if (!task) return;
    this.stopInternal();
    // Snapshot the configuration. A PUT must not change a round in flight.
    this.task = structuredClone(task);
    this.novelIdx = 0;
    this.consecutiveFail = 0;
    this.sentThisHour = 0;
    this.startedAt = this.hourStart = Date.now();
    if (task.type === 'novel' && !task.novelIds?.length) {
      this.block('novel', '任务没有选择小说'); return;
    }
    if (task.type !== 'novel' && !String(task.payload || '').trim()) {
      this.block('content', '任务内容为空'); return;
    }
    this.taskRooms = normalizeRooms(task.rooms?.length ? task.rooms : task.room);
    if (!this.roomsForTask(task).length) { this.block('room', '没有填写直播间号'); return; }
    if (!this.core.isLoggedIn()) { this.block(KIND_LOGIN, '未登录，请先扫码登录'); return; }
    this.prepare();
  }

  prepare() {
    if (this.task.type === 'novel' && this.task.startMode === 'start') {
      for (const id of this.task.novelIds) {
        const n = this.core.novels.get(id);
        if (n) n.progressChunk = 0;
      }
      try { this.core.novels.save(); }
      catch (e) { this.block('storage', '无法保存起始进度：' + e.message); return; }
    }
    this.state = STATE_PREPARING;
    this.message = '准备中…';
    this.changed();
    // Room pages are opened lazily by the round that owns them.
    this.core.engine.setMediaEnabled(false).catch(e => this.core.logs.add('切换画面失败：' + e.message));
    this.scheduleStep(400);
  }

  async startNovel(n) {
    if (!n) return;
    const t = {
      id: require('crypto').randomUUID(), name: n.title, type: 'novel', novelIds: [n.id],
      room: '', rooms: normalizeRooms(n.room), payload: '',
      intervalSec: n.intervalSec <= 0 ? 30 : n.intervalSec,
      jitterPct: n.jitterPct, hourlyCap: n.hourlyCap,
      endCondition: n.endCondition || 'book', count: n.endCount,
      startMode: n.startMode || 'progress', confirmSend: n.confirmSend, enabled: true
    };
    await this.start(t);
  }

  pause() {
    if (this.state === STATE_PREPARING || this.state === STATE_RUNNING || this.state === STATE_WAITING) {
      const uncertain = this.hasPendingDelivery();
      this.cancelPending();
      this.cancelRound();
      for (const w of this.workers) { w.awaiting = false; if (w.state === 'sending' || w.state === 'preparing') { w.state = 'waiting'; w.message = '已暂停'; } }
      this.state = STATE_PAUSED;
      this.blockKind = uncertain ? 'unknown' : '';
      this.message = uncertain ? '本轮可能已发送，请先核对进度，继续会重试当前句' : '已暂停';
      this.core.logs.add('任务已暂停');
      this.changed();
    }
  }

  async resume() {
    if (!this.task) return;
    if (this.state === STATE_PAUSED) {
      if (!this.core.isLoggedIn()) { this.message = '请先扫码登录，再继续'; this.changed(); return; }
      this.blockKind = '';
      this.state = STATE_WAITING; this.message = '继续…';
      this.changed(); this.scheduleStep(300);
    } else if (this.state === STATE_BLOCKED) {
      if (this.blockKind === KIND_CAP || ['content', 'room', 'novel'].includes(this.blockKind)) return;
      if (!this.core.isLoggedIn()) { this.message = '请先扫码登录，再核对进度并继续'; this.changed(); return; }
      if (this.blockKind === KIND_LOGIN && !this.workers.length) {
        this.blockKind = ''; this.prepare(); return;
      }
      if (this.blockKind === 'storage') {
        try { this.core.novels.save(); }
        catch (e) { this.block('storage', '无法保存进度：' + e.message); return; }
        if (this.pendingProgress) {
          this.pendingProgress = false;
          this.blockKind = '';
          this.state = STATE_WAITING;
          this.afterSuccess();
          return;
        }
      }
      for (const w of this.workers) {
        if (w.disabled) { w.disabled = false; w.disabledMsg = ''; w.consecutiveFail = 0; w.state = 'idle'; w.message = ''; }
      }
      this.blockKind = ''; this.consecutiveFail = 0;
      this.state = STATE_WAITING; this.message = '继续…';
      this.changed(); this.scheduleStep(300);
    }
  }

  stop() {
    const had = !!this.task || !!this.trial;
    const closing = this.stopInternal();
    if (had) this.core.logs.add('任务已停止');
    this.changed();
    return closing;
  }

  stopInternal() {
    this.cancelPending();
    this.cancelRound();
    this.trial?.abort();
    this.trial = null;
    this.pendingProgress = false;
    if (this.hourTimer) { clearTimeout(this.hourTimer); this.hourTimer = null; }
    // Detach synchronously before any close resolves. A subsequent start can
    // safely reuse room keys without an old stop clearing the new workers.
    this.task = null;
    this.taskRooms = [];
    this.workers = [];
    this.state = STATE_IDLE; this.message = ''; this.blockKind = '';
    this.unconfirmed = 0;
    this.sentOk = 0; this.failed = 0; this.nextText = ''; this.startedAt = 0;
    this.lastSentAt = 0;
    return this.core.engine.closeRoomPages();
  }

  setWorkers(rooms) {
    const existing = new Map(this.workers.map(w => [w.room, w]));
    this.workers = rooms.map(r => existing.get(r) || new Worker(this, r));
    for (const [room, w] of existing) {
      if (!rooms.includes(room)) this.core.engine.closePage(w.key);
    }
  }

  // ---------- flow ----------

  scheduleStep(ms) {
    this.cancelPending();
    this.pendingTimer = setTimeout(() => {
      this.pendingTimer = null;
      try { this.step(); }
      catch (e) { this.block('storage', '无法读取或保存进度：' + e.message); }
    }, ms);
  }
  cancelPending() {
    if (this.pendingTimer) { clearTimeout(this.pendingTimer); this.pendingTimer = null; }
  }
  cancelRound() {
    if (!this.round) return;
    clearTimeout(this.round.timer);
    this.round.controller.abort();
    this.round = null;
    for (const w of this.workers) w.awaiting = false;
  }
  hasPendingDelivery() {
    return !!this.round && (this.roundDone > 0 || this.workers.some(w => w.state === 'sending' || w.state === 'unknown'));
  }
  changed() { if (this.core.onChange) this.core.onChange(); }

  step() {
    if (!this.task || this.round) return;
    if (this.state === STATE_PAUSED || this.state === STATE_BLOCKED || this.state === STATE_IDLE || this.state === STATE_DONE) return;
    if (!this.core.isLoggedIn()) { this.block(KIND_LOGIN, '登录已失效，请重新扫码登录'); return; }

    if (Date.now() - this.hourStart >= 3600000) {
      this.sentThisHour = 0;
      this.hourStart = Date.now();
    }
    let text, isJs = false, rooms = null;
    if (this.task.type === 'novel') {
      let n = this.currentNovel();
      let remaining = this.task.novelIds.length + 1;
      while (!n || n.progressChunk >= n.chunkCount) {
        if (--remaining < 0) { this.block('novel', '没有可用的小说内容'); return; }
        if (!this.advanceNovel()) return;
        n = this.currentNovel();
      }
      text = this.core.novels.chunkAt(n, n.progressChunk);
      rooms = this.taskRooms.length ? this.taskRooms : normalizeRooms(n.room);
      if (!text) { this.block('storage', '当前句为空，请检查小说索引'); return; }
    } else if (this.task.type === 'js') {
      text = this.task.payload; isJs = true; rooms = this.taskRooms;
    } else {
      text = this.task.payload; rooms = this.taskRooms;
    }
    if (!rooms || !rooms.length) { this.block('room', '没有填写直播间号'); return; }
    if (!sameRooms(rooms, this.workers.map((w) => w.room))) {
      this.setWorkers(rooms);
    }
    const active = this.workers.filter((w) => !w.disabled);
    if (!active.length) {
      this.block('send', '所有直播间都已停用（点「继续」恢复重试）');
      return;
    }
    this.nextText = isJs ? '（JS）' : text;
    this.roundText = text;
    this.plannedIntervalMs = this.nextIntervalMs();
    this.roundStartAt = Date.now();
    const round = { controller: new AbortController(), unknown: false };
    this.round = round;
    this.roundUnconfirmed = 0;
    this.roundDone = 0;
    this.roundTotal = active.length;
    this.state = STATE_RUNNING;
    this.message = '发送中…（' + active.length + ' 个直播间）';
    for (const w of active) {
      w.awaiting = true;
      w.state = 'preparing';
      w.message = '准备中';
    }
    this.changed();
    round.timer = setTimeout(() => {
      if (this.round !== round) return;
      for (const w of active) {
        if (w.awaiting) this.completeWorker(round, w, w.state === 'sending' ? 'unknown' : '准备超时');
      }
    }, Math.max(180000, this.plannedIntervalMs + 120000));
    for (const w of active) {
      this.runWorker(w, text, isJs, round.controller.signal)
        .catch(e => w.state === 'sending' ? 'unknown' : '页面异常：' + clipV(e.message, 120))
        .then(result => this.completeWorker(round, w, result));
    }
  }

  async openRoom(w, signal) {
    const engine = this.core.engine;
    w.state = 'preparing'; w.message = '打开直播间'; this.changed();
    // Do not let a cancelled navigation look like a warmed-up room on resume.
    const discard = () => { engine.closePage(w.key); };
    signal.addEventListener('abort', discard, { once: true });
    try {
      if (!await engine.loadUrl('https://www.douyu.com/' + w.room, w.key, signal)) {
        if (!signal.aborted) discard();
        return false;
      }
      if (signal.aborted) return false;
      await engine.waitLoad(w.key, 25000);
      if (signal.aborted || !isRoom(engine.currentUrl(w.key), w.room)) return false;
      w.message = '页面预热 ' + Math.round(WARM_MS / 1000) + ' 秒（等弹幕连接就绪）';
      this.changed();
      await sleep(WARM_MS, undefined, { signal });
      return !signal.aborted && isRoom(engine.currentUrl(w.key), w.room);
    } finally {
      signal.removeEventListener('abort', discard);
    }
  }

  async runWorker(w, text, isJs, signal) {
    const engine = this.core.engine;
    if (!isRoom(engine.currentUrl(w.key), w.room) && !await this.openRoom(w, signal)) {
      return '无法加载指定直播间';
    }
    let reloads = 0;
    for (let attempt = 0; attempt <= 30 && !signal.aborted; attempt++) {
      if (!await engine.probe(w.key, signal)) {
        if (signal.aborted) return 'cancelled';
        if (++reloads > 2 || !await this.openRoom(w, signal)) return '点击前页面无响应';
        continue;
      }
      if (signal.aborted) return 'cancelled';
      if (!isRoom(engine.currentUrl(w.key), w.room)) return '直播间已关闭或跳转';
      // Loading, warming and reconnecting do not count towards the send interval.
      this.roundStartAt = Date.now();
      w.state = 'sending'; w.message = '发送中…'; this.changed();
      if (isJs) {
        const r = await engine.evalJs(w.key, text);
        if (signal.aborted) return 'cancelled';
        w.log('JS → ' + clipV(r, 200));
        return String(r).startsWith('ERR:') ? 'unknown' : 'executed';
      }
      const verifyMs = this.task.confirmSend ? Math.max(5000, this.plannedIntervalMs) : 0;
      const result = await engine.sendDanmu(w.key, text, verifyMs, signal);
      if (signal.aborted) return 'cancelled';
      if (['clicked', 'cleared', 'unchecked', 'unknown', 'unseen'].includes(result)) return result;
      // Retry only known pre-click conditions. An ambiguous click is never retried automatically.
      w.state = 'preparing';
      let delay = 1200;
      if (result.startsWith('gray')) {
        const why = engine.diagnoseGray(this.stateTail(result));
        if (/禁言|未登录|验证手机号|粉丝专场|账号状态|信用分/.test(why)) return why;
        if (why.includes('冷却') && attempt < 10) delay = 2500;
        else if (/弹幕连接异常|弹幕连接已失效|处理中/.test(why) && reloads < 2) {
          reloads++;
          if (!await this.openRoom(w, signal)) return '直播间重载失败';
          continue;
        } else return why;
      } else if (result === 'reconnecting') delay = 1500;
      else if (result === 'reconnect') delay = 3000;
      else if (result === 'missing') return '直播间页面已关闭';
      else if (!['notfound', 'notready'].includes(result)) return 'unknown';
      if (attempt === 30) break;
      if (['notready', 'notfound'].includes(result) && (attempt + 1) % 10 === 0 && reloads < 2) {
        reloads++;
        w.log('聊天模块持续未就绪，点击前重载 ' + reloads + '/2');
        if (!await this.openRoom(w, signal)) return '聊天模块重载失败';
        continue;
      }
      w.message = '等待页面就绪（' + result + '）';
      this.changed();
      await sleep(delay, undefined, { signal });
    }
    return '页面尚未就绪，等待超时';
  }

  completeWorker(round, w, result) {
    if (this.round !== round || !w.awaiting) return;
    w.awaiting = false;
    if (['clicked', 'cleared', 'unchecked', 'executed'].includes(result)) {
      w.consecutiveFail = 0;
      w.sentOk++;
      w.lastSentAt = Date.now();
      w.state = 'done';
      w.message = {
        clicked: '列表已匹配', cleared: '输入框已清空，列表未匹配，未确认送达',
        unchecked: '已点击（未开启确认）', executed: '已执行'
      }[result];
      if (result === 'cleared' || result === 'unchecked') {
        this.roundUnconfirmed++;
        w.unconfirmed++;
        if (result === 'cleared') w.log(w.message + '，不重发');
      }
      this.roundDone++;
    } else if (result === 'unknown' || result === 'unseen') {
      round.unknown = true;
      w.state = 'unknown';
      w.message = result === 'unseen' ? '列表未匹配，结果未知' : '结果未知，未自动重发';
      w.log(w.message);
    } else {
      w.failed++;
      w.consecutiveFail++;
      w.disabled = w.consecutiveFail >= 3;
      w.disabledMsg = w.disabled ? result : '';
      w.state = w.disabled ? 'blocked' : 'waiting';
      w.message = (w.disabled ? '已停用：' : '本轮失败：') + result;
      w.log(w.message);
    }
    this.changed();
    if (this.workers.some(worker => worker.awaiting)) return;
    this.cancelRound();
    try {
      if (this.roundDone > 0) this.onRoundSuccess();
      else if (round.unknown) this.block('unknown', '本轮结果未知，进度未推进。请核对后再继续，继续会重试当前句');
      else this.onRoundFail();
    } catch (e) {
      this.block('storage', '进度保存失败，请检查存储后再继续：' + e.message);
    }
  }

  onRoundSuccess() {
    if (!this.task) return;
    this.consecutiveFail = 0;
    // The shared cursor advances once. A list match in any room confirms
    // the round, while individual rooms keep their own unconfirmed counts.
    if (this.roundUnconfirmed === this.roundDone) this.unconfirmed++;
    this.sentOk++;
    this.sentThisHour++;
    this.lastSentAt = Date.now();
    if (this.task.type === 'novel') {
      const n = this.currentNovel();
      if (n) {
        n.progressChunk = Math.min(n.progressChunk + 1, n.chunkCount);
        n.lastSentAt = Date.now();
        this.pendingProgress = true;
        this.core.novels.save();
        this.pendingProgress = false;
      }
    }
    this.afterSuccess();
  }

  afterSuccess() {
    const note = this.roundUnconfirmed ? '，其中 ' + this.roundUnconfirmed + ' 个未确认送达' : '';
    this.core.logs.add('已处理(' + this.sentOk + '): ' + clipV(this.roundText, 40) +
      '（' + this.roundDone + '/' + this.roundTotal + ' 个直播间' + note + '）');
    if (this.state === STATE_PAUSED || this.state === STATE_BLOCKED || this.state === STATE_IDLE || this.state === STATE_DONE) {
      this.changed(); return;
    }
    if (this.task.endCondition === 'count' && this.task.count > 0 && this.sentOk >= this.task.count) {
      this.finish('已处理 ' + this.sentOk + ' 句，任务完成'); return;
    }
    if (this.task.hourlyCap > 0 && this.sentThisHour >= this.task.hourlyCap) {
      let wait = this.hourStart + 3600000 - Date.now();
      if (wait < 1000) wait = 1000;
      this.state = STATE_BLOCKED; this.blockKind = KIND_CAP;
      this.message = '已达每小时上限 ' + this.task.hourlyCap + ' 句，稍后自动继续';
      this.core.logs.add(this.message);
      this.changed();
      if (this.hourTimer) clearTimeout(this.hourTimer);
      this.hourTimer = setTimeout(() => {
        this.hourTimer = null;
        if (!this.task || this.state !== STATE_BLOCKED) return;
        if (this.blockKind !== KIND_CAP) return;
        this.sentThisHour = 0; this.hourStart = Date.now();
        this.blockKind = ''; this.state = STATE_WAITING;
        this.message = '继续…'; this.changed(); this.scheduleStep(0);
      }, wait);
      return;
    }
    let ms = this.plannedIntervalMs - (Date.now() - this.roundStartAt);
    if (ms < 500) ms = 500;
    this.state = STATE_WAITING;
    this.message = '下一次 ' + Math.round(ms / 1000) + ' 秒后';
    this.changed();
    this.scheduleStep(ms);
  }

  onRoundFail() {
    if (!this.task) return;
    this.consecutiveFail++;
    this.failed++;
    this.core.logs.add('本轮没有任何直播间发送成功（第 ' + this.consecutiveFail + ' 次）');
    if (this.state === STATE_PAUSED || this.state === STATE_BLOCKED || this.state === STATE_IDLE || this.state === STATE_DONE) {
      this.changed(); return;
    }
    const enabled = this.workers.filter((w) => !w.disabled);
    if (!enabled.length) {
      this.block('send', '所有直播间都发送失败，任务已停止发送（点「继续」恢复重试）');
      return;
    }
    const backoff = Math.min(3000 * this.consecutiveFail + 2000, 15000);
    this.state = STATE_WAITING;
    this.message = '本轮失败，' + Math.round(backoff / 1000) + ' 秒后重试';
    this.changed();
    this.scheduleStep(backoff);
  }

  nextIntervalMs() {
    const base = Math.max(5, Math.min(3600, Number(this.task.intervalSec) || 30)) * 1000;
    const j = Math.max(0, Math.min(90, this.task.jitterPct));
    const f = j > 0 ? 1 + (Math.random() * 2 - 1) * (j / 100) : 1;
    return Math.max(3000, Math.round(base * f));
  }

  advanceNovel() {
    if (!this.task) return false;
    const ids = this.task.novelIds || [];
    let next = this.novelIdx + 1;
    while (next < ids.length) {
      const n = this.core.novels.get(ids[next]);
      if (n && n.chunkCount > 0) { this.novelIdx = next; return true; }
      next++;
    }
    if (this.task.endCondition === 'loop') {
      for (const id of ids) { const n = this.core.novels.get(id); if (n) n.progressChunk = 0; }
      this.core.novels.save();
      this.novelIdx = 0;
      return ids.length > 0;
    }
    this.finish('全书已处理完毕');
    return false;
  }

  finish(msg) {
    this.cancelPending();
    this.cancelRound();
    if (this.hourTimer) { clearTimeout(this.hourTimer); this.hourTimer = null; }
    for (const w of this.workers) {
      w.awaiting = false;
      if (w.state !== 'blocked') w.state = 'done';
    }
    this.state = STATE_DONE; this.message = msg; this.blockKind = '';
    this.core.logs.add(msg);
    this.core.engine.closeRoomPages();
    this.changed();
  }

  block(kind, reason) {
    this.cancelPending();
    this.cancelRound();
    if (this.hourTimer) { clearTimeout(this.hourTimer); this.hourTimer = null; }
    for (const w of this.workers) w.awaiting = false;
    this.state = STATE_BLOCKED;
    this.blockKind = kind || '';
    this.message = reason || '';
    this.core.logs.add('已暂停: ' + this.message);
    this.changed();
  }

  // ---------- trial send (all rooms of the novel / task) ----------

  async trySendNext(n) {
    if (!n || this.isActive() || this.trial) { this.core.logs.add('请先停止当前任务或等待试发结束'); return; }
    if (!this.core.isLoggedIn()) { this.core.logs.add('试发：请先扫码登录'); return; }
    const text = this.core.novels.chunkAt(n, n.progressChunk);
    if (!text) { this.core.logs.add('试发：没有下一句'); return; }
    const trial = this.trial = new AbortController();
    const { signal } = trial;
    const rooms = normalizeRooms(n.room);
    try {
      for (const room of rooms.length ? rooms : ['']) {
        const w = new Worker(this, room);
        if (!room) w.key = 'main';
        if (signal.aborted) return;
        if (room && !isRoom(this.core.engine.currentUrl(w.key), room) && !await this.openRoom(w, signal)) {
          if (!signal.aborted) w.log('试发：无法加载指定直播间');
          continue;
        }
        const result = await this.core.engine.sendDanmu(w.key, text, 5000, signal);
        if (!signal.aborted) w.log('试发结果: ' + (result === 'cleared' ? '输入框已清空，未确认送达' : clipV(result, 60)));
      }
    } catch (e) {
      if (!signal.aborted) throw e;
    } finally {
      if (this.trial === trial) {
        this.trial = null;
        await this.core.engine.closeRoomPages();
      }
    }
  }

  onLoginChanged(logged) {
    if (!logged) {
      this.trial?.abort();
      if (this.task && [STATE_PREPARING, STATE_RUNNING, STATE_WAITING].includes(this.state)) {
        if (this.hasPendingDelivery()) this.block('unknown', '登录中断，本轮结果未知。请重新登录并核对进度');
        else this.block(KIND_LOGIN, '登录已失效，请重新扫码登录');
      }
    } else if (this.state === STATE_BLOCKED && this.blockKind === KIND_LOGIN) {
      this.resume();
    }
  }

  onBrowserDisconnected() {
    this.trial?.abort();
    if (this.task && [STATE_PREPARING, STATE_RUNNING, STATE_WAITING].includes(this.state)) {
      this.block(this.hasPendingDelivery() ? 'unknown' : 'browser', '浏览器连接中断，恢复后请核对进度并手动继续');
    }
  }

  stateTail(v) {
    if (!v) return '';
    const i = String(v).indexOf('|');
    return i >= 0 ? String(v).substring(i + 1) : '';
  }
}

module.exports = { Session, normalizeRooms, STATE_IDLE, STATE_PREPARING, STATE_RUNNING, STATE_WAITING, STATE_PAUSED, STATE_BLOCKED, STATE_DONE };
