package com.dsh.douyuassist.novel;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Novel text normalization + sentence chunking (bounded by code points, punctuation aware),
 * chapter-title detection and chunk index mapping.
 */
public class Chunker {
    public static final String PUNCT = "。！？!?；;，,、…：:.";
    public static final String CLOSERS = "”’」』）)】》〉〕］｝]}\"'";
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
        int max = clamp(rl.maxLen, 1, 50);
        int min = clamp(rl.minLen, 1, max);
        String punct = rl.punct == null ? PUNCT : rl.punct;
        List<String> chunks = new ArrayList<String>();
        List<Integer> starts = new ArrayList<Integer>();
        int previousLength = 0;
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
                    previousLength = 0;
                }
                if (!chap || !rl.skipTitles) {
                    int start = 0;
                    while (start < line.length()) {
                        int cut = nextCut(line, start, min, max, punct);
                        String raw = line.substring(start, cut);
                        String piece = rl.keepPunct ? raw.trim() : spacePunctuation(raw, punct);
                        if (!piece.isEmpty()) {
                            int length = cpLen(raw);
                            // Only join whole short lines within the same chapter.
                            if (start == 0 && cut == line.length() && previousLength > 0
                                    && previousLength < min && previousLength + 1 + length <= max) {
                                int last = chunks.size() - 1;
                                chunks.set(last, chunks.get(last) + " " + piece);
                                previousLength += 1 + length;
                            } else {
                                chunks.add(piece);
                                starts.add(lead + start);
                                previousLength = length;
                            }
                        }
                        start = cut;
                        while (start < line.length() && isSpace(line.charAt(start))) start++;
                    }
                    if (chap) previousLength = 0;
                }
            }
            pos = end + 1;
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

    // Match server/src/chunker.js. Find boundaries on the original text so
    // hiding punctuation cannot change the source offsets or split a surrogate pair.
    private static int nextCut(String line, int start, int min, int max, String punct) {
        int end = start, best = -1;
        for (int count = 0; end < line.length() && count < max; count++) {
            int cp = line.codePointAt(end);
            boolean boundary = punct.indexOf(cp) >= 0 || (end == best && CLOSERS.indexOf(cp) >= 0);
            end += Character.charCount(cp);
            if (boundary) best = end;
        }
        if (end == line.length()) return end;
        if (best > start) return best;
        // Balance short tails only if no natural break exists. Bound the scan.
        if (line.length() - end < 2 * min) {
            int tail = cpLen(line, end);
            if (tail < min && max > min) {
                return start + charLenCps(line, start, Math.max(min, max + tail - min));
            }
        }
        return end;
    }

    private static boolean isPunctuation(int cp) {
        switch (Character.getType(cp)) {
            case Character.CONNECTOR_PUNCTUATION:
            case Character.DASH_PUNCTUATION:
            case Character.START_PUNCTUATION:
            case Character.END_PUNCTUATION:
            case Character.INITIAL_QUOTE_PUNCTUATION:
            case Character.FINAL_QUOTE_PUNCTUATION:
            case Character.OTHER_PUNCTUATION:
                return true;
            default:
                return false;
        }
    }

    private static String spacePunctuation(String raw, String punct) {
        StringBuilder out = new StringBuilder(raw.length());
        boolean pendingSpace = false;
        for (int i = 0; i < raw.length();) {
            int cp = raw.codePointAt(i);
            i += Character.charCount(cp);
            if (punct.indexOf(cp) >= 0 || isPunctuation(cp) || (cp <= 0xffff && isSpace((char) cp))) {
                pendingSpace = true;
            } else {
                if (pendingSpace && out.length() != 0) out.append(' ');
                out.appendCodePoint(cp);
                pendingSpace = false;
            }
        }
        return out.toString();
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
