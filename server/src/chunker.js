'use strict';

// Port of Chunker.java (novel text normalization + sentence chunking).
const PUNCT = '。！？!?；;，,、…：:';
const CLOSERS = '”’」』）)】》"\'';
const CHAPTER_RE = /^\s*(第[0-9零一二三四五六七八九十百千万两〇]{1,8}[章回节卷]|Chapter\s+\d+).{0,30}$/;

function isChapterTitle(line) {
  return typeof line === 'string' && CHAPTER_RE.test(line);
}

function javaTrim(s) {
  let a = 0, b = s.length;
  while (a < b && s.charCodeAt(a) <= 32) a++;
  while (b > a && s.charCodeAt(b - 1) <= 32) b--;
  return s.substring(a, b);
}

function isSpaceCh(c) {
  return c <= 32 || c === 0x3000 || c === 0x00a0;
}

function normalize(raw) {
  if (raw == null) return '';
  let s = String(raw);
  if (s.length > 0 && s.charCodeAt(0) === 0xFEFF) s = s.substring(1);
  s = s.replace(/\r\n/g, '\n').replace(/\r/g, '\n');
  let out = '';
  let start = 0;
  for (let i = 0; i <= s.length; i++) {
    if (i === s.length || s.charAt(i) === '\n') {
      const line = javaTrim(s.substring(start, i));
      if (line.length > 0) {
        let lb = '';
        let sp = false;
        for (let k = 0; k < line.length; k++) {
          const c = line.charAt(k);
          if (c === ' ' || c === '\t' || c === '\u3000') {
            if (!sp) { lb += ' '; sp = true; }
          } else { lb += c; sp = false; }
        }
        out += lb + '\n';
      }
      start = i + 1;
    }
  }
  if (out.length > 0 && out.charAt(out.length - 1) === '\n') out = out.substring(0, out.length - 1);
  return out;
}

function clampInt(v, lo, hi) {
  const n = Number.isFinite(+v) ? Math.trunc(+v) : lo;
  return n < lo ? lo : (n > hi ? hi : n);
}

function cpLenAt(s, from) {
  let n = 0, i = from;
  while (i < s.length) {
    const cp = s.codePointAt(i);
    n++;
    i += cp > 0xFFFF ? 2 : 1;
  }
  return n;
}
function cpLen(s) { return cpLenAt(s, 0); }
function charLenCps(s, from, cps) {
  let i = from, cnt = 0;
  while (i < s.length && cnt < cps) {
    const cp = s.codePointAt(i);
    i += cp > 0xFFFF ? 2 : 1;
    cnt++;
  }
  return i - from;
}

function splitToMax(segs, s, start, max, punct) {
  if (cpLen(s) <= max) { segs.push({ s, start }); return; }
  let off = 0;
  while (off < s.length) {
    const rem = cpLenAt(s, off);
    if (rem <= max) { segs.push({ s: s.substring(off), start: start + off }); break; }
    let cut = off + charLenCps(s, off, max);
    let best = -1;
    for (let k = cut - 1; k > off + 2; k--) {
      if (punct.indexOf(s.charAt(k - 1)) >= 0) { best = k; break; }
    }
    if (best > off) cut = best;
    const piece = s.substring(off, cut);
    if (javaTrim(piece).length > 0) segs.push({ s: piece, start: start + off });
    off = cut;
  }
}

function stripPunct(s, punct) {
  let out = '';
  for (let i = 0; i < s.length; i++) {
    const c = s.charAt(i);
    if (punct.indexOf(c) < 0 && CLOSERS.indexOf(c) < 0) out += c;
  }
  return out;
}

function lowerBound(a, v) {
  let lo = 0, hi = a.length;
  while (lo < hi) { const m = (lo + hi) >>> 1; if (a[m] < v) lo = m + 1; else hi = m; }
  return lo;
}
function upperBound(a, v) {
  let lo = 0, hi = a.length;
  while (lo < hi) { const m = (lo + hi) >>> 1; if (a[m] <= v) lo = m + 1; else hi = m; }
  return lo;
}

function chunk(text, rule) {
  const rl = Object.assign({ minLen: 5, maxLen: 20, keepPunct: true, skipTitles: true, punct: PUNCT }, rule || {});
  const min = clampInt(rl.minLen, 1, 50);
  const max = clampInt(rl.maxLen, min, 50);
  const punct = rl.punct == null ? PUNCT : String(rl.punct);

  const segs = [];
  const chapterOffsets = [];
  const chapterTitles = [];

  const n = text == null ? 0 : text.length;
  let pos = 0;
  while (pos < n) {
    let end = text.indexOf('\n', pos);
    if (end < 0) end = n;
    let lead = pos;
    while (lead < end && isSpaceCh(text.charCodeAt(lead))) lead++;
    let trail = end;
    while (trail > lead && isSpaceCh(text.charCodeAt(trail - 1))) trail--;
    if (trail > lead) {
      const line = text.substring(lead, trail);
      const chap = isChapterTitle(line);
      if (chap) { chapterOffsets.push(lead); chapterTitles.push(line); }
      if (!chap || !rl.skipTitles) {
        let i = 0;
        const L = line.length;
        while (i < L) {
          let j = i;
          while (j < L) {
            const ch = line.charAt(j);
            j++;
            if (punct.indexOf(ch) >= 0) {
              while (j < L && (punct.indexOf(line.charAt(j)) >= 0 || CLOSERS.indexOf(line.charAt(j)) >= 0)) j++;
              break;
            }
          }
          let raw = line.substring(i, j);
          const segStart = lead + i;
          i = j;
          if (!rl.keepPunct) raw = stripPunct(raw, punct);
          if (javaTrim(raw).length === 0) continue;
          splitToMax(segs, raw, segStart, max, punct);
        }
      }
    }
    pos = end + 1;
  }

  const chunks = [];
  const starts = [];
  const q = segs.slice();
  let buf = '';
  let bufStart = -1;
  const emit = () => {
    const s = javaTrim(buf);
    if (s.length === 0) return;
    chunks.push(s);
    starts.push(bufStart);
  };
  while (q.length > 0) {
    const sg = q.shift();
    if (buf.length === 0) { bufStart = sg.start; buf += sg.s; continue; }
    const bl = cpLen(buf);
    if (bl < min) {
      const room = max - bl;
      if (cpLen(sg.s) <= room) { buf += sg.s; continue; }
      const prefixChars = charLenCps(sg.s, 0, room);
      if (prefixChars > 0) buf += sg.s.substring(0, prefixChars);
      emit();
      const rest = prefixChars < sg.s.length ? sg.s.substring(prefixChars) : '';
      if (rest.length > 0) q.unshift({ s: rest, start: sg.start + prefixChars });
      buf = ''; bufStart = -1;
      continue;
    }
    if (bl + cpLen(sg.s) <= max) { buf += sg.s; continue; }
    emit();
    buf = sg.s; bufStart = sg.start;
  }
  if (buf.length > 0) emit();

  while (chunks.length > 1) {
    const li = chunks.length - 1;
    const last = chunks[li];
    const ll = cpLen(last);
    if (ll >= min) break;
    const prev = chunks[li - 1];
    const pl = cpLen(prev);
    const need = min - ll;
    if (pl + ll <= max) {
      chunks[li - 1] = prev + last;
      chunks.pop(); starts.pop();
    } else {
      const take = Math.min(need, pl - min);
      if (take <= 0) break;
      const cutChars = charLenCps(prev, 0, pl - take);
      const head = prev.substring(0, cutChars);
      const tail = prev.substring(cutChars);
      chunks[li - 1] = head;
      chunks[li] = tail + last;
      starts[li] = starts[li - 1] + cutChars;
    }
  }

  const r = { chunks, starts, chapterChunks: [], chapterTitles: [] };
  for (let k = 0; k < chapterOffsets.length; k++) {
    const off = chapterOffsets[k];
    let idx;
    if (rl.skipTitles) idx = lowerBound(starts, off);
    else { const ub = upperBound(starts, off); idx = Math.max(0, ub - 1); }
    if (chunks.length > 0 && idx >= chunks.length) idx = chunks.length - 1;
    if (idx >= 0 && idx < chunks.length) {
      r.chapterChunks.push(idx);
      r.chapterTitles.push(chapterTitles[k]);
    }
  }
  return r;
}

module.exports = { PUNCT, CLOSERS, CHAPTER_RE, isChapterTitle, normalize, chunk, cpLen, charLenCps, javaTrim };
