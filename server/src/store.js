'use strict';

const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const Chunker = require('./chunker');

const now = () => Date.now();
const uid = () => crypto.randomUUID();

// Keep the previous complete file if the process or write fails mid-update.
function writeAtomic(file, data) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  const temp = file + '.' + uid() + '.tmp';
  try {
    fs.writeFileSync(temp, data, { flag: 'wx', mode: 0o600 });
    fs.renameSync(temp, file);
  } finally {
    try { fs.unlinkSync(temp); } catch { /* renamed or never created */ }
  }
}

class Logs {
  constructor(max) {
    this.max = max || 600;
    this.entries = [];
    this.seq = 0;
    this.listeners = new Set();
  }
  add(text) {
    const e = { seq: ++this.seq, t: now(), text: String(text) };
    this.entries.push(e);
    if (this.entries.length > this.max) this.entries.splice(0, this.entries.length - this.max);
    for (const fn of this.listeners) { try { fn(e); } catch (err) { /* ignore */ } }
    console.log('[log] ' + e.text);
  }
  since(seq) { return this.entries.filter((e) => e.seq > (seq || 0)); }
  all() { return this.entries.slice(); }
  clear() { this.entries = []; }
}

// ---------------- tasks ----------------

const TASK_DEFAULT = {
  id: '', name: '', type: 'text', novelIds: [], room: '', rooms: [], payload: '',
  intervalSec: 30, jitterPct: 20, hourlyCap: 120,
  endCondition: 'book', count: 0, startMode: 'progress',
  confirmSend: true, enabled: true
};

class TaskStore {
  constructor(file, logs) {
    this.file = file; this.logs = logs; this.list = [];
    this.load();
  }
  load() {
    try {
      if (fs.existsSync(this.file)) {
        const arr = JSON.parse(fs.readFileSync(this.file, 'utf8'));
        if (Array.isArray(arr)) this.list = arr.map((o) => Object.assign({}, TASK_DEFAULT, o, { id: o.id || uid() }));
      }
    } catch (e) { this.logs.add('读取任务失败: ' + e.message); }
  }
  save(list = this.list) {
    writeAtomic(this.file, JSON.stringify(list, null, 1));
    this.list = list;
  }
  get(id) { return this.list.find((t) => t.id === id) || null; }
  add(t) { this.save([...this.list, t]); }
  update(id, changes) {
    const task = { ...this.get(id), ...changes, id };
    this.save(this.list.map(t => t.id === id ? task : t));
    return task;
  }
  remove(id) { this.save(this.list.filter(t => t.id !== id)); }
  replaceAll(arr) {
    this.save((Array.isArray(arr) ? arr : []).map(o => ({ ...TASK_DEFAULT, ...o, id: o.id || uid() })));
  }
}

// ---------------- novels ----------------

const NOVEL_DEFAULT = {
  id: '', title: '', file: '', chunkCount: 0, progressChunk: 0, room: '', lastSentAt: 0,
  minLen: 5, maxLen: 20, keepPunct: true, skipTitles: true, punct: Chunker.PUNCT,
  intervalSec: 30, jitterPct: 20, hourlyCap: 120,
  endCondition: 'book', endCount: 100, startMode: 'progress', confirmSend: true,
  chapterChunks: [], chapterTitles: [], charLength: 0
};

function decodeBytes(buf) {
  if (buf.length >= 3 && buf[0] === 0xEF && buf[1] === 0xBB && buf[2] === 0xBF) return buf.slice(3).toString('utf8');
  if (buf.length >= 2 && buf[0] === 0xFF && buf[1] === 0xFE) return new TextDecoder('utf-16le').decode(buf.slice(2));
  if (buf.length >= 2 && buf[0] === 0xFE && buf[1] === 0xFF) return new TextDecoder('utf-16be').decode(buf.slice(2));
  try {
    return new TextDecoder('utf-8', { fatal: true }).decode(buf);
  } catch (e) { /* fallthrough */ }
  try { return new TextDecoder('gb18030').decode(buf); } catch (e) { return buf.toString('utf8'); }
}

class NovelStore {
  constructor(dir, file, logs) {
    this.dir = dir; this.file = file; this.logs = logs; this.list = [];
    this.cachedIndex = null;
    fs.mkdirSync(this.dir, { recursive: true });
    this.load();
  }
  load() {
    try {
      if (fs.existsSync(this.file)) {
        const arr = JSON.parse(fs.readFileSync(this.file, 'utf8'));
        if (Array.isArray(arr)) this.list = arr.map((o) => Object.assign({}, NOVEL_DEFAULT, o, { id: o.id || uid() }));
      }
    } catch (e) { this.logs.add('读取小说列表失败: ' + e.message); }
  }
  save() {
    writeAtomic(this.file, JSON.stringify(this.list, null, 1));
  }
  get(id) { return this.list.find((n) => n.id === id) || null; }
  text(n) {
    return fs.readFileSync(path.join(this.dir, n.file), 'utf8');
  }
  idxPath(n) { return path.join(this.dir, n.id + '.idx'); }
  loadIdx(n) {
    // Cache at most one book. A replacement or deletion must be visible immediately.
    const file = this.idxPath(n);
    const stat = fs.statSync(file);
    const key = [n.id, n.chunkCount, stat.ino, stat.size, stat.mtimeMs, stat.ctimeMs].join(':');
    if (this.cachedIndex?.key === key) return this.cachedIndex.value;
    const value = JSON.parse(fs.readFileSync(file, 'utf8'));
    if (!Array.isArray(value?.chunks) || !Array.isArray(value.starts) ||
        value.chunks.length !== n.chunkCount || value.starts.length !== n.chunkCount ||
        value.chunks.some(c => typeof c !== 'string' || !c.length)) {
      throw new Error('小说索引与进度不匹配，请检查备份');
    }
    this.cachedIndex = { key, value };
    return value;
  }
  writeIdx(n, r) {
    this.cachedIndex = null;
    writeAtomic(this.idxPath(n), JSON.stringify({ chunks: r.chunks, starts: r.starts }));
    n.chunkCount = r.chunks.length;
    n.chapterChunks = r.chapterChunks || [];
    n.chapterTitles = r.chapterTitles || [];
  }
  chunkAt(n, i) {
    const idx = this.loadIdx(n);
    return (i >= 0 && i < idx.chunks.length) ? idx.chunks[i] : '';
  }
  rule(n) {
    return { minLen: n.minLen, maxLen: n.maxLen, keepPunct: n.keepPunct, skipTitles: n.skipTitles, punct: n.punct };
  }
  importText(title, buf) {
    const raw = decodeBytes(buf);
    const text = Chunker.normalize(raw);
    if (text.length === 0) throw new Error('文件为空或无法解码');
    const n = Object.assign({}, NOVEL_DEFAULT, {
      id: uid(), title: title || '未命名', charLength: text.length, punct: Chunker.PUNCT, chapterChunks: [], chapterTitles: []
    });
    n.file = n.id + '.txt';
    writeAtomic(path.join(this.dir, n.file), text);
    this.writeIdx(n, Chunker.chunk(text, this.rule(n)));
    n.progressChunk = 0; n.room = ''; n.lastSentAt = 0;
    this.list.push(n);
    try { this.save(); } catch (e) { this.list.pop(); throw e; }
    return n;
  }
  advance(n) { if (n.progressChunk < n.chunkCount) n.progressChunk++; n.lastSentAt = now(); this.save(); }
  resetProgress(n) { n.progressChunk = 0; n.lastSentAt = 0; this.save(); }
  jumpTo(n, i) { n.progressChunk = Math.max(0, Math.min(Math.trunc(i), n.chunkCount)); this.save(); }
  rechunk(n) {
    const text = this.text(n);
    const old = this.loadIdx(n);
    const finished = n.chunkCount > 0 && n.progressChunk >= n.chunkCount;
    let off = 0;
    if (old.starts.length > 0) {
      const pi = Math.max(0, Math.min(n.progressChunk, old.starts.length - 1));
      off = old.starts[pi];
    }
    const r = Chunker.chunk(text, this.rule(n));
    this.writeIdx(n, r);
    let np = 0;
    for (let i = 0; i < r.starts.length; i++) { if (r.starts[i] <= off) np = i; else break; }
    if (r.chunks.length > 0 && np >= r.chunks.length) np = r.chunks.length - 1;
    if (r.chunks.length === 0) np = 0;
    n.progressChunk = finished ? n.chunkCount : np;
    this.save();
    return r;
  }
  delete(n) {
    const old = this.list;
    this.list = this.list.filter((x) => x.id !== n.id);
    try { this.save(); } catch (e) { this.list = old; throw e; }
    this.cachedIndex = null;
    try { fs.unlinkSync(path.join(this.dir, n.file)); } catch (e) { /* ignore */ }
    try { fs.unlinkSync(this.idxPath(n)); } catch (e) { /* ignore */ }
  }
  percent(n) { return n.chunkCount <= 0 ? 0 : Math.max(0, Math.min(100, Math.floor(100 * n.progressChunk / n.chunkCount))); }
}

module.exports = { Logs, TaskStore, NovelStore, TASK_DEFAULT, NOVEL_DEFAULT, uid, decodeBytes, writeAtomic };
