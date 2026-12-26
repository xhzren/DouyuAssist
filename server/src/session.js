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
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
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
    this.attempt = 0;
    this.grayReloads = 0;
    this.roundToken = -1;
    this.consecutiveFail = 0;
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
      awaiting: this.awaiting, sentOk: this.sentOk, failed: this.failed,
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
    this.sentOk = 0;        // 已发送的「轮」数（每轮把同一句发到所有直播间）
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
    this.roundSeq = 0;
    this.roundActive = false;
    this.roundDone = 0;
    this.roundTotal = 0;
    this.roundText = '';
    this.pendingTimer = null;
    this.roundTimer = null;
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
    return '已发 ' + this.sentOk + ' 轮 · 失败 ' + this.failed + ' 轮 · ' + fmtDuration(dur);
  }
  snapshot() {
    const t = this.task;
    const n = this.currentNovel();
    return {
      state: this.state, stateLabel: this.stateLabel(), message: this.message,
      taskId: t ? t.id : null, taskName: t ? t.name : '', taskType: t ? t.type : '',
      novelId: n ? n.id : null, novelTitle: n ? n.title : '',
      progressChunk: n ? n.progressChunk : 0, chunkCount: n ? n.chunkCount : 0,
      sentOk: this.sentOk, failed: this.failed, nextText: this.nextText,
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
    await this.stopInternal(false);
    this.task = task;
    this.novelIdx = 0;
    this.sentOk = 0; this.failed = 0; this.consecutiveFail = 0;
    this.sentThisHour = 0; this.startedAt = Date.now(); this.lastSentAt = 0;
    this.hourStart = this.startedAt;
    this.message = ''; this.blockKind = ''; this.nextText = '';

    if (task.type === 'novel') {
      if (!task.novelIds || task.novelIds.length === 0) { this.block('novel', '任务没有选择小说'); return; }
      if (task.startMode === 'start') {
        for (const id of task.novelIds) { const n = this.core.novels.get(id); if (n) n.progressChunk = 0; }
        this.core.novels.save();
      }
    }
    if (!this.core.isLoggedIn()) { this.block(KIND_LOGIN, '未登录，请先扫码登录'); return; }
    if (task.type === 'text' && (!task.payload || task.payload.trim().length === 0)) { this.block('content', '弹幕内容为空'); return; }
    if (task.type === 'js' && (!task.payload || task.payload.trim().length === 0)) { this.block('content', 'JS 内容为空'); return; }
    const rooms = this.roomsForTask(task);
    if (!rooms.length) { this.block('room', '没有填写直播间号'); return; }
    this.taskRooms = rooms;
    await this.setWorkers(rooms);
    if (this.core.engine) {
      try { await this.core.engine.setMediaEnabled(false); } catch (e) { /* ignore */ }
      try { await this.core.engine.setKeepAlive(true); } catch (e) { /* ignore */ }
    }
    this.state = STATE_PREPARING;
    this.message = '准备中…（' + rooms.length + ' 个直播间）';
    this.changed();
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
      this.cancelPending();
      this.cancelRound();
      for (const w of this.workers) { w.awaiting = false; if (w.state === 'sending' || w.state === 'preparing') { w.state = 'waiting'; w.message = '已暂停'; } }
      this.state = STATE_PAUSED; this.message = '已暂停';
      if (this.core.engine) this.core.engine.setKeepAlive(false);
      this.core.logs.add('任务已暂停');
      this.changed();
    }
  }

  async resume() {
    if (!this.task) return;
    if (this.core.engine) this.core.engine.setKeepAlive(true);
    if (this.state === STATE_PAUSED) {
      this.state = STATE_WAITING; this.message = '继续…';
      this.changed(); this.scheduleStep(300);
    } else if (this.state === STATE_BLOCKED) {
      if (!this.core.isLoggedIn()) { this.block(KIND_LOGIN, '登录已失效，请先扫码登录'); return; }
      if (this.blockKind === KIND_CAP) { this.sentThisHour = 0; this.hourStart = Date.now(); }
      for (const w of this.workers) {
        if (w.disabled) { w.disabled = false; w.disabledMsg = ''; w.consecutiveFail = 0; w.state = 'idle'; w.message = ''; }
      }
      this.blockKind = ''; this.consecutiveFail = 0;
      this.state = STATE_WAITING; this.message = '继续…';
      this.changed(); this.scheduleStep(300);
    }
  }

  stop() {
    const had = !!this.task;
    this.stopInternal(true);
    if (had) this.core.logs.add('任务已停止');
    this.changed();
  }

  async stopInternal(clearStats) {
    this.cancelPending();
    this.cancelRound();
    if (this.hourTimer) { clearTimeout(this.hourTimer); this.hourTimer = null; }
    for (const w of this.workers) w.awaiting = false;
    this.task = null;
    this.state = STATE_IDLE; this.message = ''; this.blockKind = '';
    if (this.core.engine) {
      try { this.core.engine.setKeepAlive(false); } catch (e) { /* ignore */ }
      for (const w of this.workers) { try { await this.core.engine.closePage(w.key); } catch (e) { /* ignore */ } }
    }
    this.workers = [];
    if (clearStats) {
      this.sentOk = 0; this.failed = 0; this.nextText = ''; this.startedAt = 0;
    }
  }

  // ---------- workers ----------

  async setWorkers(rooms) {
    const existing = new Map(this.workers.map((w) => [w.room, w]));
    const next = [];
    for (const r of rooms) {
      let w = existing.get(r);
      if (!w) {
        w = new Worker(this, r);
        try { await this.core.engine.ensurePage(w.key); } catch (e) { /* ignore */ }
      }
      next.push(w);
    }
    for (const w of this.workers) {
      if (next.indexOf(w) < 0 && this.core.engine) { try { await this.core.engine.closePage(w.key); } catch (e) { /* ignore */ } }
    }
    this.workers = next;
  }

  // ---------- flow ----------

  scheduleStep(ms) {
    this.cancelPending();
    this.pendingTimer = setTimeout(() => {
      this.pendingTimer = null;
      this.step();
    }, ms);
  }
  cancelPending() {
    if (this.pendingTimer) { clearTimeout(this.pendingTimer); this.pendingTimer = null; }
  }
  cancelRound() {
    this.roundActive = false;
    this.roundSeq++;
    if (this.roundTimer) { clearTimeout(this.roundTimer); this.roundTimer = null; }
  }
  changed() { if (this.core.onChange) this.core.onChange(); }

  async step() {
    if (!this.task) return;
    if (this.state === STATE_PAUSED || this.state === STATE_BLOCKED || this.state === STATE_IDLE || this.state === STATE_DONE) return;
    if (!this.core.isLoggedIn()) { this.block(KIND_LOGIN, '登录已失效，请重新扫码登录'); return; }

    let text, isJs = false, rooms = null;
    if (this.task.type === 'novel') {
      let n = this.currentNovel();
      let guard = 0;
      while ((!n || n.progressChunk >= n.chunkCount) && guard++ < 200) {
        if (!this.advanceNovel()) return;
        n = this.currentNovel();
      }
      if (!n) { this.block('novel', '小说不存在或未选择'); return; }
      text = this.core.novels.chunkAt(n, n.progressChunk);
      rooms = normalizeRooms(n.room);
      if (!rooms.length) rooms = this.taskRooms;
      if (!text) { n.progressChunk++; this.core.novels.save(); this.scheduleStep(200); return; }
    } else if (this.task.type === 'js') {
      text = this.task.payload; isJs = true; rooms = this.taskRooms;
    } else {
      text = this.task.payload; rooms = this.taskRooms;
    }
    if (!rooms || !rooms.length) { this.block('room', '没有填写直播间号'); return; }
    if (!sameRooms(rooms, this.workers.map((w) => w.room))) {
      await this.setWorkers(rooms);
      if (!this.task || this.state === STATE_IDLE) return;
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
    const token = ++this.roundSeq;
    this.roundActive = true;
    this.roundDone = 0;
    this.roundTotal = active.length;
    this.state = STATE_RUNNING;
    this.message = '发送中…（' + active.length + ' 个直播间）';
    this.changed();
    for (const w of active) this.startWorkerRound(w, token, text, isJs);
    if (this.roundTimer) clearTimeout(this.roundTimer);
    this.roundTimer = setTimeout(() => {
      this.roundTimer = null;
      if (!this.roundActive || token !== this.roundSeq) return;
      for (const w of this.workers) {
        if (w.roundToken === token && w.awaiting) {
          w.attempt = 999;
          this.workerRoundFail(w, token, '发送超时未确认');
        }
      }
    }, Math.max(180000, this.plannedIntervalMs + 120000));
  }

  startWorkerRound(w, token, text, isJs) {
    w.roundToken = token;
    w.awaiting = true;
    w.attempt = 0;
    w.state = 'preparing';
    w.message = '准备中';
    this.changed();
    const go = async () => {
      let fresh = false;
      try {
        const url = this.core.engine.currentUrl(w.key);
        if (!url || url.indexOf('douyu.com/' + w.room) < 0) {
          w.state = 'preparing'; w.message = '打开直播间'; this.changed();
          await this.core.engine.loadUrl('https://www.douyu.com/' + w.room, w.key);
          await this.core.engine.waitLoad(w.key, 25000);
          fresh = true;
        }
      } catch (e) { /* ignore */ }
      if (fresh) {
        w.message = '页面预热 ' + Math.round(WARM_MS / 1000) + ' 秒（等弹幕连接就绪）';
        w.log('页面刚打开，先预热 ' + Math.round(WARM_MS / 1000) + ' 秒再发送（避免弹幕连接未就绪时消息被吞）');
        this.changed();
        await sleep(WARM_MS);
      }
      if (w.roundToken !== token || !w.awaiting) return;
      if (this.state === STATE_PAUSED || this.state === STATE_IDLE || this.state === STATE_DONE || this.state === STATE_BLOCKED) return;
      w.state = 'sending'; w.message = '发送中…';
      this.changed();
      this.deliverWorker(w, token, text, isJs);
    };
    go();
  }

  deliverWorker(w, token, text, isJs) {
    if (isJs) {
      this.core.engine.evalJs(w.key, text).then((r) => {
        if (w.roundToken !== token || !w.awaiting) return;
        w.log('JS → ' + clipV(r, 200));
        if (String(r).startsWith('ERR:')) this.workerRoundFail(w, token, 'JS 出错: ' + clipV(r, 120));
        else this.workerRoundOk(w, token, true);
      });
      return;
    }
    this.sendTry(w, token, text, 0);
  }

  sendTry(w, token, text, attempt) {
    if (!w.awaiting || w.roundToken !== token || !this.task) return;
    if (this.state === STATE_PAUSED || this.state === STATE_IDLE || this.state === STATE_DONE || this.state === STATE_BLOCKED) return;
    const verifyMs = (this.task && this.task.confirmSend) ? Math.max(5000, this.plannedIntervalMs) : 0;
    this.core.engine.sendDanmu(w.key, text, verifyMs, (r) => this.onSendResult(w, token, text, attempt, r));
  }

  onSendResult(w, token, text, attempt, r) {
    if (!w.awaiting || w.roundToken !== token) return;
    const v = String(r == null ? '' : r);
    if (v.startsWith('clicked')) {
      this.workerRoundOk(w, token, true);
    } else if (v.startsWith('reconnect')) {
      if (attempt < 30) {
        w.log('检测到弹幕断线提示，已点击「重新连接弹幕」，稍后重试发送');
        setTimeout(() => this.sendTry(w, token, text, attempt + 1), 3000);
      } else this.workerRoundFail(w, token, '弹幕连接已断开，已多次点击重新连接仍未恢复');
    } else if (v.startsWith('reconnecting')) {
      if (attempt < 30) setTimeout(() => this.sendTry(w, token, text, attempt + 1), 1500);
      else this.workerRoundFail(w, token, '等待弹幕重新连接超时');
    } else if (v.startsWith('coolfix')) {
      w.log('发送按钮冷却状态卡住（页面剩余冷却 0 秒），已复位冷却，稍后重试');
      if (attempt < 30) setTimeout(() => this.sendTry(w, token, text, attempt + 1), 800);
      else this.workerRoundFail(w, token, '发送冷却状态复位失败（多次重试后仍未恢复）');
    } else if (v.startsWith('gray')) {
      const why = this.core.engine.diagnoseGray(this.stateTail(v));
      const transientCause = why.indexOf('冷却') >= 0;
      const connCause = why.indexOf('弹幕连接异常') >= 0 || why.indexOf('弹幕连接已失效') >= 0 || why.indexOf('处理中') >= 0;
      const curUrl = this.core.engine.currentUrl(w.key);
      if (transientCause && attempt < 10) {
        w.log('发送按钮灰色（' + why + '），稍后重试');
        setTimeout(() => this.sendTry(w, token, text, attempt + 1), 2500);
      } else if (connCause && attempt < 30 && w.grayReloads < 2 && curUrl && curUrl.indexOf('douyu.com') >= 0) {
        w.grayReloads++;
        w.log('弹幕连接异常（' + why + '），重新加载页面重连（第' + w.grayReloads + '次）');
        w.state = 'preparing'; w.message = '重新加载直播间重连弹幕…'; this.changed();
        this.core.engine.loadUrl('https://www.douyu.com/' + w.room, w.key).then(() => this.core.engine.waitLoad(w.key, 25000)).then(async () => {
          w.message = '页面预热 ' + Math.round(WARM_MS / 1000) + ' 秒（等弹幕连接就绪）';
          this.changed();
          await sleep(WARM_MS);
          if (w.roundToken === token && w.awaiting) {
            w.state = 'sending'; w.message = '发送中…';
            this.sendTry(w, token, text, attempt + 1);
          }
        });
      } else {
        this.workerRoundFail(w, token, '无法发送：' + why);
      }
    } else if (v.startsWith('unseen')) {
      w.log('未确认：确认时间（' + Math.round(this.plannedIntervalMs / 1000) + ' 秒）内弹幕列表没出现，按间隔发送下一句');
      this.workerRoundOk(w, token, false);
    } else if (v.startsWith('blocked')) {
      this.workerRoundFail(w, token, '页面未受理发送（点击后输入框未清空） ' + clipV(this.stateTail(v), 110));
    } else if (v.startsWith('timeout')) {
      if (attempt < 20 && w.grayReloads < 2) {
        w.grayReloads++;
        w.log('发送脚本超时（页面无响应），重新加载直播间（第' + w.grayReloads + '次）');
        w.state = 'preparing'; w.message = '页面无响应，重新加载…'; this.changed();
        this.core.engine.loadUrl('https://www.douyu.com/' + w.room, w.key).then(() => this.core.engine.waitLoad(w.key, 25000)).then(async () => {
          w.message = '页面预热 ' + Math.round(WARM_MS / 1000) + ' 秒（等弹幕连接就绪）';
          this.changed();
          await sleep(WARM_MS);
          if (w.roundToken === token && w.awaiting) {
            w.state = 'sending'; w.message = '发送中…';
            this.sendTry(w, token, text, attempt + 1);
          }
        }).catch(() => { this.workerRoundFail(w, token, '页面无响应（发送脚本超时）'); });
      } else {
        this.workerRoundFail(w, token, '页面无响应（发送脚本超时）');
      }
    } else if (v.startsWith('notready')) {
      if (attempt < 30) setTimeout(() => this.sendTry(w, token, text, attempt + 1), 1200);
      else this.workerRoundFail(w, token, '页面尚未就绪（聊天模块未加载完成或弹幕连接未建立，请稍后再试）');
    } else if (v.indexOf('notfound') >= 0 || v.length === 0) {
      if (attempt < 30) setTimeout(() => this.sendTry(w, token, text, attempt + 1), 1200);
      else this.workerRoundFail(w, token, '找不到聊天框（房间未开播/已关闭？）');
    } else if (v.startsWith('ERR:')) {
      this.workerRoundFail(w, token, '发送脚本出错: ' + clipV(v, 100));
    } else {
      if (attempt < 30) setTimeout(() => this.sendTry(w, token, text, attempt + 1), 1200);
      else this.workerRoundFail(w, token, '发送脚本无响应');
    }
  }

  workerRoundOk(w, token, confirmed) {
    if (!w.awaiting || w.roundToken !== token) return;
    w.awaiting = false;
    w.consecutiveFail = 0;
    w.grayReloads = 0;
    w.sentOk++;
    w.lastSentAt = Date.now();
    w.state = 'done';
    w.message = confirmed ? '已确认' : '未确认（按成功计）';
    this.roundDone++;
    this.changed();
    this.checkRoundComplete(token);
  }

  workerRoundFail(w, token, reason) {
    if (!w.awaiting || w.roundToken !== token) return;
    w.awaiting = false;
    w.consecutiveFail++;
    w.failed++;
    w.lastFailReason = reason;
    w.log('发送失败: ' + reason);
    if (w.consecutiveFail >= 3) {
      w.disabled = true;
      w.disabledMsg = reason;
      w.state = 'blocked';
      w.message = '已停用：' + reason;
      w.log('连续失败 3 次，已停用该直播间（任务「继续」可恢复重试）');
    } else {
      w.state = 'waiting';
      w.message = '本轮失败：' + reason;
    }
    this.changed();
    this.checkRoundComplete(token);
  }

  checkRoundComplete(token) {
    if (!this.roundActive || token !== this.roundSeq) return;
    for (const w of this.workers) {
      if (w.roundToken === token && w.awaiting) return; // 还有直播间没出结果
    }
    this.roundActive = false;
    if (this.roundTimer) { clearTimeout(this.roundTimer); this.roundTimer = null; }
    if (this.roundDone > 0) this.onRoundSuccess(token);
    else this.onRoundFail(token);
  }

  onRoundSuccess(token) {
    if (!this.task) return;
    this.consecutiveFail = 0;
    this.sentOk++;
    this.sentThisHour++;
    this.lastSentAt = Date.now();
    if (this.task.type === 'novel') {
      const n = this.currentNovel();
      if (n) {
        n.progressChunk = Math.min(n.progressChunk + 1, n.chunkCount);
        n.lastSentAt = Date.now();
        this.core.novels.save();
      }
    }
    this.core.logs.add('已发送(' + this.sentOk + '): ' + clipV(this.roundText, 40) + '（' + this.roundDone + '/' + this.roundTotal + ' 个直播间成功）');
    if (this.state === STATE_PAUSED || this.state === STATE_BLOCKED || this.state === STATE_IDLE || this.state === STATE_DONE) {
      this.changed(); return;
    }
    if (this.task.endCondition === 'count' && this.task.count > 0 && this.sentOk >= this.task.count) {
      this.finish('已发送 ' + this.sentOk + ' 句，任务完成'); return;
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
        this.message = '继续…'; this.changed(); this.step();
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

  onRoundFail(token) {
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
    const base = Math.max(5, this.task.intervalSec) * 1000;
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
    this.finish('全书已发送完毕');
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
    if (this.core.engine) {
      try { this.core.engine.setKeepAlive(false); } catch (e) { /* ignore */ }
      for (const w of this.workers) { this.core.engine.closePage(w.key).catch(() => {}); }
    }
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
    if (!n) return;
    if (this.isActive()) { this.core.logs.add('任务运行中，先暂停再试发'); return; }
    if (!this.core.isLoggedIn()) { this.core.logs.add('试发：请先扫码登录'); return; }
    const text = this.core.novels.chunkAt(n, n.progressChunk);
    if (!text) { this.core.logs.add('试发：没有下一句'); return; }
    let rooms = normalizeRooms(n.room);
    if (!rooms.length) rooms = this.taskRooms.length ? this.taskRooms : (this.task ? this.roomsForTask(this.task) : []);
    if (!rooms.length) {
      this.core.logs.add('试发: ' + clipV(text, 40));
      this.core.engine.sendDanmu('main', text, 5000, (r) => this.core.logs.add('试发结果: ' + clipV(r, 60)));
      return;
    }
    for (const room of rooms) {
      const key = 'room:' + room;
      const url = this.core.engine.currentUrl(key);
      if (!url || url.indexOf('douyu.com/' + room) < 0) {
        this.core.logs.add('[' + room + '] 试发：先打开直播间 ' + room);
        await this.core.engine.loadUrl('https://www.douyu.com/' + room, key);
        await this.core.engine.waitLoad(key, 25000);
        this.core.logs.add('[' + room + '] 页面刚打开，先预热 ' + Math.round(WARM_MS / 1000) + ' 秒再试发');
        await sleep(WARM_MS);
      }
      this.core.logs.add('[' + room + '] 试发: ' + clipV(text, 40));
      this.core.engine.sendDanmu(key, text, 5000, (r) => this.core.logs.add('[' + room + '] 试发结果: ' + clipV(r, 60)));
    }
  }

  // ---------- events ----------

  onConsole() { /* 发送结果直接由 evaluate 返回值给出 */ }

  onLoginChanged(logged) {
    if (!logged) {
      if (this.task && this.isActive() && this.state !== STATE_PAUSED) {
        this.block(KIND_LOGIN, '登录已失效，请重新扫码登录');
      }
    } else if (this.state === STATE_BLOCKED && this.blockKind === KIND_LOGIN) {
      this.blockKind = ''; this.consecutiveFail = 0;
      this.state = STATE_WAITING; this.message = '已恢复登录，继续…';
      this.changed(); this.scheduleStep(500);
    }
  }

  stateTail(v) {
    if (!v) return '';
    const i = String(v).indexOf('|');
    return i >= 0 ? String(v).substring(i + 1) : '';
  }
}

module.exports = { Session, normalizeRooms, STATE_IDLE, STATE_PREPARING, STATE_RUNNING, STATE_WAITING, STATE_PAUSED, STATE_BLOCKED, STATE_DONE };
