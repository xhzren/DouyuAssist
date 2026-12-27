'use strict';

// Port of Chunker.java (novel text normalization + sentence chunking).
const PUNCT = '。！？!?；;，,、…：:.';
const CLOSERS = '”’」』）)】》〉〕］｝]}"\'';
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

// Inspect the original code points, even when punctuation will be hidden.
// Boundaries and progress always refer to UTF-16 offsets in the source text.
function nextCut(line, start, min, max, punct) {
  let end = start, best = -1;
  for (let count = 0; end < line.length && count < max; count++) {
    const ch = String.fromCodePoint(line.codePointAt(end));
    const boundary = punct.has(ch) || (end === best && CLOSERS.includes(ch));
    end += ch.length;
    if (boundary) best = end;
  }
  if (end === line.length) return end;
  if (best > start) return best;

  // Only balance a short tail when there is no natural break to undo.
  // Never count a whole unbounded suffix on every pass.
  if (line.length - end < 2 * min) {
    const tail = cpLenAt(line, end);
    if (tail < min && max > min) {
      return start + charLenCps(line, start, Math.max(min, max + tail - min));
    }
  }
  return end;
}

function spacePunctuation(raw, punct) {
  let out = '', pendingSpace = false;
  for (const ch of raw) {
    if (punct.has(ch) || /\p{P}/u.test(ch) || isSpaceCh(ch.codePointAt(0))) {
      pendingSpace = true;
    } else {
      if (pendingSpace && out) out += ' ';
      out += ch;
      pendingSpace = false;
    }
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
  const max = clampInt(rl.maxLen, 1, 50);
  const min = clampInt(rl.minLen, 1, max);
  const punct = new Set(rl.punct == null ? PUNCT : String(rl.punct));
  const chunks = [], starts = [];
  let previousLength = 0;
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
      if (chap) {
        chapterOffsets.push(lead);
        chapterTitles.push(line);
        previousLength = 0;
      }
      if (!chap || !rl.skipTitles) {
        let start = 0;
        while (start < line.length) {
          const cut = nextCut(line, start, min, max, punct);
          const raw = line.substring(start, cut);
          const piece = rl.keepPunct ? javaTrim(raw) : spacePunctuation(raw, punct);
          if (piece) {
            const length = cpLen(raw);
            // Join whole short lines only. Never take a prefix of the next
            // sentence to pad a chunk, or cross a chapter boundary.
            if (start === 0 && cut === line.length && previousLength > 0 &&
                previousLength < min && previousLength + 1 + length <= max) {
              chunks[chunks.length - 1] += ' ' + piece;
              previousLength += 1 + length;
            } else {
              chunks.push(piece);
              starts.push(lead + start);
              previousLength = length;
            }
          }
          start = cut;
          while (start < line.length && isSpaceCh(line.charCodeAt(start))) start++;
        }
        if (chap) previousLength = 0;
      }
    }
    pos = end + 1;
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
