'use strict';

const { test } = require('node:test');
const assert = require('node:assert/strict');
const { chunk, cpLen } = require('../src/chunker');

const first = '此时，他正按照习俗，一手持蜡烛，一手持桃枝，照耀房梁、墙壁、木床等处，';
const second = '用桃枝敲敲打打，试图借此驱赶蛇蝎、蜈蚣等。';

test('the last punctuation inside 40 wins even when the minimum is also 40', () => {
  for (const minLen of [5, 35, 36, 40, 50]) {
    const rule = { minLen, maxLen: 40 };
    const kept = chunk(first + second, rule);
    assert.deepEqual(kept.chunks, [first, second]);
    assert.deepEqual(kept.starts, [0, 35]);
    const hidden = chunk(first + second, { ...rule, keepPunct: false });
    assert.deepEqual(hidden.chunks, [
      '此时 他正按照习俗 一手持蜡烛 一手持桃枝 照耀房梁 墙壁 木床等处',
      '用桃枝敲敲打打 试图借此驱赶蛇蝎 蜈蚣等'
    ]);
    assert.deepEqual(hidden.starts, kept.starts);
  }
});

test('the limit includes its last code point and a short tail never steals punctuation', () => {
  const text = '甲，' + '🌸'.repeat(37) + '。';
  const result = chunk(text + '乙', { minLen: 10, maxLen: 40 });
  assert.equal(cpLen(text), 40);
  assert.deepEqual(result.chunks, [text, '乙']);
  assert.deepEqual(result.starts, [0, text.length]);
  assert.deepEqual(chunk('甲乙，丙丁。’后半句', { minLen: 7, maxLen: 7 }).chunks, ['甲乙，丙丁。’', '后半句']);
});

test('rendering replaces all punctuation, including non-break punctuation and custom symbols', () => {
  const raw = '「甲」——（乙）...丙？！ 丁、戊：己;庚/辛_壬“癸”🌸';
  for (const punct of ['', '。']) {
    const rule = { maxLen: 50, punct };
    assert.deepEqual(chunk(raw, rule).chunks, [raw]);
    assert.deepEqual(chunk(raw, { ...rule, keepPunct: false }).chunks, ['甲 乙 丙 丁 戊 己 庚 辛 壬 癸 🌸']);
  }
  assert.deepEqual(chunk('，，！…\n甲★乙……丙', { punct: '★', keepPunct: false }).chunks, ['甲 乙 丙']);
});

test('empty and custom break sets take effect before formatting', () => {
  const text = '甲乙★丙，丁戊己';
  const rule = { minLen: 6, maxLen: 6, keepPunct: false };
  assert.deepEqual(chunk(text, { ...rule, punct: '' }).chunks, ['甲乙★丙 丁', '戊己']);
  assert.deepEqual(chunk(text, { ...rule, punct: '★' }).chunks, ['甲乙', '丙 丁戊己']);
  assert.deepEqual(chunk(text, { ...rule, punct: '★' }).starts, [0, 3]);
});

test('short lines can combine without crossing chapter headings or losing offsets', () => {
  const text = '第一章 开头\n甲\n乙\n第二章 结尾\n🌸丙。';
  const r = chunk(text, { minLen: 10, maxLen: 40, keepPunct: false });
  assert.deepEqual(r.chunks, ['甲 乙', '🌸丙']);
  assert.deepEqual(r.chapterChunks, [0, 1]);
  assert.deepEqual(r.starts, [text.indexOf('甲'), text.indexOf('🌸')]);
});

test('multiple windows preserve every source character and respect the hard maximum', () => {
  const text = '甲乙，丙丁戊。己🌸庚、辛壬癸'.repeat(90);
  for (let maxLen = 1; maxLen <= 50; maxLen++) {
    const r = chunk(text, { minLen: maxLen, maxLen });
    assert.equal(r.chunks.join(''), text);
    assert.ok(r.chunks.every(c => cpLen(c) <= maxLen));
    let start = 0;
    for (const [i, piece] of r.chunks.entries()) {
      assert.equal(r.starts[i], start);
      start += piece.length;
    }
    const plain = chunk(text, { minLen: maxLen, maxLen, keepPunct: false });
    assert.ok(plain.chunks.every(c => c.trim() === c && c && cpLen(c) <= maxLen));
    assert.equal(plain.chunks.join('').replaceAll(' ', ''), text.replace(/\p{P}/gu, ''));
  }
});
