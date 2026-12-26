package com.dsh.douyuassist.novel;

import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Novel text normalization + sentence chunking (5..20 code points, punctuation aware),
 * chapter-title detection and chunk index mapping.
 */
public class Chunker {
    public static final String PUNCT = "。！？!?；;，,、…：:";
    public static final String CLOSERS = "”’」』）)】》\"'";
    public static final String SECONDARY = "，,、；;：:";
    private static final Pattern CHAPTER = Pattern.compile(
            "^\\s*(第[0-9零一二三四五六七八九十百千万两〇]{1,8}[章回节卷]|Chapter\\s+\\d+).{0,30}$");

    public static class Rule {
        public int minLen = 5;
        public int maxLen = 20;
        public boolean keepPunct = true;
        public boolean skipTitles = true;
        public String punct = PUNCT;

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("minLen", minLen);
                o.put("maxLen", maxLen);
                o.put("keepPunct", keepPunct);
                o.put("skipTitles", skipTitles);
                o.put("punct", punct == null ? PUNCT : punct);
            } catch (Exception ignored) {}
            return o;
        }

        public static Rule fromJson(JSONObject o) {
            Rule r = new Rule();
            if (o == null) return r;
            r.minLen = o.optInt("minLen", 5);
            r.maxLen = o.optInt("maxLen", 20);
            r.keepPunct = o.optBoolean("keepPunct", true);
            r.skipTitles = o.optBoolean("skipTitles", true);
            r.punct = o.optString("punct", PUNCT);
            return r;
        }
    }

    public static class Result {
        public String[] chunks = new String[0];
        public int[] starts = new int[0];
        public List<Integer> chapterChunks = new ArrayList<Integer>();
        public List<String> chapterTitles = new ArrayList<String>();
    }

    private static class Seg {
        String s;
        int start;
        Seg(String s, int start) { this.s = s; this.start = start; }
    }

    public static boolean isChapterTitle(String line) {
        if (line == null) return false;
        return CHAPTER.matcher(line).matches();
    }

    /** Normalize: BOM/CRLF -> LF, trim lines, collapse inner spaces, drop empty lines. */
    public static String normalize(String raw) {
        if (raw == null) return "";
        String s = raw;
        if (s.length() > 0 && s.charAt(0) == '\uFEFF') s = s.substring(1);
        s = s.replace("\r\n", "\n").replace('\r', '\n');
        StringBuilder sb = new StringBuilder(s.length());
        int start = 0;
        for (int i = 0; i <= s.length(); i++) {
            if (i == s.length() || s.charAt(i) == '\n') {
                String line = s.substring(start, i).trim();
                if (line.length() > 0) {
                    StringBuilder lb = new StringBuilder(line.length());
                    boolean sp = false;
                    for (int k = 0; k < line.length(); k++) {
                        char c = line.charAt(k);
                        if (c == ' ' || c == '\t' || c == '\u3000') {
                            if (!sp) { lb.append(' '); sp = true; }
                        } else {
                            lb.append(c);
                            sp = false;
                        }
                    }
                    sb.append(lb).append('\n');
                }
                start = i + 1;
            }
        }
        if (sb.length() > 0 && sb.charAt(sb.length() - 1) == '\n') sb.setLength(sb.length() - 1);
        return sb.toString();
    }

    public static Result chunk(String text, Rule rule) {
        Rule rl = rule == null ? new Rule() : rule;
        int min = clamp(rl.minLen, 1, 50);
        int max = clamp(rl.maxLen, min, 50);
        String punct = rl.punct == null ? PUNCT : rl.punct;

        List<Seg> segs = new ArrayList<Seg>();
        List<Integer> chapterOffsets = new ArrayList<Integer>();
        List<String> chapterTitles = new ArrayList<String>();

        int n = text == null ? 0 : text.length();
        int pos = 0;
        while (pos < n) {
            int end = text.indexOf('\n', pos);
            if (end < 0) end = n;
            int lead = pos;
            while (lead < end && isSpace(text.charAt(lead))) lead++;
            int trail = end;
            while (trail > lead && isSpace(text.charAt(trail - 1))) trail--;
            if (trail > lead) {
                String line = text.substring(lead, trail);
                boolean chap = isChapterTitle(line);
                if (chap) {
                    chapterOffsets.add(lead);
                    chapterTitles.add(line);
                }
                if (!chap || !rl.skipTitles) {
                    int i = 0;
                    int L = line.length();
                    while (i < L) {
                        int j = i;
                        while (j < L) {
                            char ch = line.charAt(j);
                            j++;
                            if (punct.indexOf(ch) >= 0) {
                                while (j < L && (punct.indexOf(line.charAt(j)) >= 0
                                        || CLOSERS.indexOf(line.charAt(j)) >= 0)) j++;
                                break;
                            }
                        }
                        String raw = line.substring(i, j);
                        int segStart = lead + i;
                        i = j;
                        if (!rl.keepPunct) raw = stripPunct(raw, punct);
                        if (raw.trim().length() == 0) continue;
                        splitToMax(segs, raw, segStart, max, punct);
                    }
                }
            }
            pos = end + 1;
        }

        // Merge segments into 5..20 chunks.
        List<String> chunks = new ArrayList<String>();
        List<Integer> starts = new ArrayList<Integer>();
        ArrayDeque<Seg> q = new ArrayDeque<Seg>(segs);
        StringBuilder buf = new StringBuilder();
        int bufStart = -1;
        while (!q.isEmpty()) {
            Seg sg = q.pollFirst();
            if (buf.length() == 0) {
                bufStart = sg.start;
                buf.append(sg.s);
                continue;
            }
            int bl = cpLen(buf);
            if (bl < min) {
                int room = max - bl;
                if (cpLen(sg.s) <= room) {
                    buf.append(sg.s);
                    continue;
                }
                int prefixChars = charLenCps(sg.s, 0, room);
                if (prefixChars > 0) buf.append(sg.s, 0, prefixChars);
                emit(chunks, starts, buf, bufStart);
                String rest = prefixChars < sg.s.length() ? sg.s.substring(prefixChars) : "";
                if (rest.length() > 0) q.addFirst(new Seg(rest, sg.start + prefixChars));
                buf.setLength(0);
                bufStart = -1;
                continue;
            }
            if (bl + cpLen(sg.s) <= max) {
                buf.append(sg.s);
                continue;
            }
            emit(chunks, starts, buf, bufStart);
            buf.setLength(0);
            bufStart = sg.start;
            buf.append(sg.s);
        }
        if (buf.length() > 0) emit(chunks, starts, buf, bufStart);

        // Last chunk shorter than min: merge back or borrow chars from previous.
        while (chunks.size() > 1) {
            int li = chunks.size() - 1;
            String last = chunks.get(li);
            int ll = cpLen(last);
            if (ll >= min) break;
            String prev = chunks.get(li - 1);
            int pl = cpLen(prev);
            int need = min - ll;
            if (pl + ll <= max) {
                chunks.set(li - 1, prev + last);
                chunks.remove(li);
                starts.remove(li);
            } else {
                int take = Math.min(need, pl - min);
                if (take <= 0) break;
                int cutChars = charLenCps(prev, 0, pl - take);
                String head = prev.substring(0, cutChars);
                String tail = prev.substring(cutChars);
                chunks.set(li - 1, head);
                chunks.set(li, tail + last);
                starts.set(li, starts.get(li - 1) + cutChars);
            }
        }

        Result r = new Result();
        r.chunks = chunks.toArray(new String[0]);
        r.starts = new int[starts.size()];
        for (int i = 0; i < r.starts.length; i++) r.starts[i] = starts.get(i);

        for (int k = 0; k < chapterOffsets.size(); k++) {
            int off = chapterOffsets.get(k);
            int idx;
            if (rl.skipTitles) {
                idx = lowerBound(r.starts, off);
            } else {
                int ub = upperBound(r.starts, off);
                idx = Math.max(0, ub - 1);
            }
            if (r.chunks.length > 0 && idx >= r.chunks.length) idx = r.chunks.length - 1;
            if (idx >= 0 && idx < r.chunks.length) {
                r.chapterChunks.add(idx);
                r.chapterTitles.add(chapterTitles.get(k));
            }
        }
        return r;
    }

    private static void splitToMax(List<Seg> segs, String s, int start, int max, String punct) {
        if (cpLen(s) <= max) {
            segs.add(new Seg(s, start));
            return;
        }
        int off = 0;
        while (off < s.length()) {
            int rem = cpLen(s, off);
            if (rem <= max) {
                segs.add(new Seg(s.substring(off), start + off));
                break;
            }
            int cut = off + charLenCps(s, off, max);
            int best = -1;
            for (int k = cut - 1; k > off + 2; k--) {
                if (punct.indexOf(s.charAt(k - 1)) >= 0) {
                    best = k;
                    break;
                }
            }
            if (best > off) cut = best;
            String piece = s.substring(off, cut);
            if (piece.trim().length() > 0) segs.add(new Seg(piece, start + off));
            off = cut;
        }
    }

    private static void emit(List<String> chunks, List<Integer> starts, StringBuilder buf, int start) {
        String s = buf.toString().trim();
        if (s.length() == 0) return;
        chunks.add(s);
        starts.add(start);
    }

    private static String stripPunct(String s, String punct) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (punct.indexOf(c) < 0 && CLOSERS.indexOf(c) < 0) sb.append(c);
        }
        return sb.toString();
    }

    private static boolean isSpace(char c) {
        return c <= ' ' || c == '\u3000' || c == '\u00a0';
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    public static int cpLen(CharSequence s) {
        int n = 0;
        int i = 0;
        while (i < s.length()) {
            int cp = Character.codePointAt(s, i);
            n++;
            i += Character.charCount(cp);
        }
        return n;
    }

    public static int cpLen(String s, int from) {
        int n = 0;
        int i = from;
        while (s != null && i < s.length()) {
            int cp = Character.codePointAt(s, i);
            n++;
            i += Character.charCount(cp);
        }
        return n;
    }

    /** Number of Java chars covering {@code cps} code points starting at {@code from}. */
    public static int charLenCps(String s, int from, int cps) {
        int i = from;
        int cnt = 0;
        while (s != null && i < s.length() && cnt < cps) {
            int cp = Character.codePointAt(s, i);
            i += Character.charCount(cp);
            cnt++;
        }
        return i - from;
    }

    private static int lowerBound(int[] a, int v) {
        int lo = 0, hi = a.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (a[mid] < v) lo = mid + 1; else hi = mid;
        }
        return lo;
    }

    private static int upperBound(int[] a, int v) {
        int lo = 0, hi = a.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (a[mid] <= v) lo = mid + 1; else hi = mid;
        }
        return lo;
    }
}
