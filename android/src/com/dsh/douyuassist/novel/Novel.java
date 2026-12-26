package com.dsh.douyuassist.novel;

import com.dsh.douyuassist.task.Task;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** One imported novel (text file + chunk index + progress + bound room). */
public class Novel {
    public String id = UUID.randomUUID().toString();
    public String title = "";
    public String file = "";
    public int chunkCount = 0;
    public int progressChunk = 0;
    public String room = "";
    public long lastSentAt = 0;
    public int minLen = 5;
    public int maxLen = 20;
    public boolean keepPunct = true;
    public boolean skipTitles = true;
    public String punct = Chunker.PUNCT;
    public int intervalSec = 30;
    public int jitterPct = 20;
    public int hourlyCap = 120;
    public String endCondition = Task.END_BOOK;
    public int endCount = 100;
    public String startMode = Task.START_PROGRESS;
    public boolean confirmSend = true;
    public List<Integer> chapterChunks = new ArrayList<Integer>();
    public List<String> chapterTitles = new ArrayList<String>();
    public long charLength = 0;

    public Chunker.Rule rule() {
        Chunker.Rule r = new Chunker.Rule();
        r.minLen = minLen;
        r.maxLen = maxLen;
        r.keepPunct = keepPunct;
        r.skipTitles = skipTitles;
        r.punct = punct == null ? Chunker.PUNCT : punct;
        return r;
    }

    public void setRule(Chunker.Rule r) {
        if (r == null) return;
        minLen = r.minLen;
        maxLen = r.maxLen;
        keepPunct = r.keepPunct;
        skipTitles = r.skipTitles;
        punct = r.punct == null ? Chunker.PUNCT : r.punct;
    }

    public int percent() {
        if (chunkCount <= 0) return 0;
        int p = (int) (100L * progressChunk / chunkCount);
        return p < 0 ? 0 : (p > 100 ? 100 : p);
    }

    public String chapterOfProgress() {
        if (chapterChunks.isEmpty()) return "";
        int idx = -1;
        for (int i = 0; i < chapterChunks.size(); i++) {
            if (chapterChunks.get(i) <= progressChunk) idx = i; else break;
        }
        if (idx < 0) return "";
        String t = idx < chapterTitles.size() ? chapterTitles.get(idx) : "";
        return "第 " + (idx + 1) + " 章 · " + t;
    }

    public JSONObject toJson() throws Exception {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("title", title);
        o.put("file", file);
        o.put("chunkCount", chunkCount);
        o.put("progressChunk", progressChunk);
        o.put("room", room);
        o.put("lastSentAt", lastSentAt);
        o.put("minLen", minLen);
        o.put("maxLen", maxLen);
        o.put("keepPunct", keepPunct);
        o.put("skipTitles", skipTitles);
        o.put("punct", punct == null ? Chunker.PUNCT : punct);
        o.put("intervalSec", intervalSec);
        o.put("jitterPct", jitterPct);
        o.put("hourlyCap", hourlyCap);
        o.put("endCondition", endCondition);
        o.put("endCount", endCount);
        o.put("startMode", startMode);
        o.put("confirmSend", confirmSend);
        o.put("charLength", charLength);
        JSONArray cc = new JSONArray();
        for (Integer i : chapterChunks) cc.put(i.intValue());
        o.put("chapterChunks", cc);
        JSONArray ct = new JSONArray();
        for (String s : chapterTitles) ct.put(s);
        o.put("chapterTitles", ct);
        return o;
    }

    public static Novel fromJson(JSONObject o) {
        Novel n = new Novel();
        n.id = o.optString("id", n.id);
        if (n.id == null || n.id.length() == 0) n.id = UUID.randomUUID().toString();
        n.title = o.optString("title", "");
        n.file = o.optString("file", n.id + ".txt");
        n.chunkCount = o.optInt("chunkCount", 0);
        n.progressChunk = o.optInt("progressChunk", 0);
        n.room = o.optString("room", "");
        n.lastSentAt = o.optLong("lastSentAt", 0);
        n.minLen = o.optInt("minLen", 5);
        n.maxLen = o.optInt("maxLen", 20);
        n.keepPunct = o.optBoolean("keepPunct", true);
        n.skipTitles = o.optBoolean("skipTitles", true);
        n.punct = o.optString("punct", Chunker.PUNCT);
        n.intervalSec = o.optInt("intervalSec", 30);
        n.jitterPct = o.optInt("jitterPct", 20);
        n.hourlyCap = o.optInt("hourlyCap", 120);
        n.endCondition = o.optString("endCondition", Task.END_BOOK);
        n.endCount = o.optInt("endCount", 100);
        n.startMode = o.optString("startMode", Task.START_PROGRESS);
        n.confirmSend = o.optBoolean("confirmSend", true);
        n.charLength = o.optLong("charLength", 0);
        JSONArray cc = o.optJSONArray("chapterChunks");
        if (cc != null) for (int i = 0; i < cc.length(); i++) n.chapterChunks.add(cc.optInt(i, 0));
        JSONArray ct = o.optJSONArray("chapterTitles");
        if (ct != null) for (int i = 0; i < ct.length(); i++) n.chapterTitles.add(ct.optString(i, ""));
        return n;
    }
}
