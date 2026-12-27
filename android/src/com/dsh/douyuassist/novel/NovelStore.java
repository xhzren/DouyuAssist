package com.dsh.douyuassist.novel;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import com.dsh.douyuassist.task.TaskStore;
import com.dsh.douyuassist.util.Logs;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Novels on disk: novels.json metadata, &lt;id&gt;.txt (normalized text), &lt;id&gt;.idx (chunks + starts). */
public class NovelStore {
    private final File dir;
    private final File metaFile;
    private final Logs logs;
    private final List<Novel> list = new ArrayList<Novel>();

    private Novel cacheNovel;
    private String cacheText;
    private String[] cacheChunks;
    private int[] cacheStarts;

    public NovelStore(Context ctx, Logs logs) {
        this.logs = logs;
        this.dir = new File(ctx.getFilesDir(), "novels");
        this.dir.mkdirs();
        this.metaFile = new File(ctx.getFilesDir(), "novels.json");
        load();
    }

    private void load() {
        list.clear();
        if (!metaFile.exists()) return;
        try {
            JSONArray arr = new JSONArray(TaskStore.readText(metaFile));
            for (int i = 0; i < arr.length(); i++) list.add(Novel.fromJson(arr.getJSONObject(i)));
        } catch (Exception e) {
            logs.add("读取小说列表失败: " + e.getMessage());
        }
    }

    public void save() {
        try {
            JSONArray arr = new JSONArray();
            for (Novel n : list) arr.put(n.toJson());
            TaskStore.writeText(metaFile, arr.toString());
        } catch (Exception e) {
            logs.add("保存小说列表失败: " + e.getMessage());
        }
    }

    public List<Novel> all() {
        return list;
    }

    public Novel get(String id) {
        for (Novel n : list) if (n.id.equals(id)) return n;
        return null;
    }

    // ---------- cache ----------

    private void ensureNovel(Novel n) {
        if (n == null) return;
        if (cacheNovel != n) {
            cacheNovel = n;
            cacheText = null;
            cacheChunks = null;
            cacheStarts = null;
        }
    }

    public String text(Novel n) {
        ensureNovel(n);
        if (cacheText == null) {
            try {
                byte[] b = Files.readAllBytes(new File(dir, n.file).toPath());
                cacheText = new String(b, "UTF-8");
            } catch (Exception e) {
                cacheText = "";
                logs.add("读取小说文本失败: " + e.getMessage());
            }
        }
        return cacheText;
    }

    public String[] chunks(Novel n) {
        ensureNovel(n);
        if (cacheChunks == null) loadChunkFile(n);
        return cacheChunks;
    }

    public int[] starts(Novel n) {
        chunks(n);
        return cacheStarts;
    }

    public String chunkAt(Novel n, int idx) {
        String[] c = chunks(n);
        if (idx < 0 || idx >= c.length) return "";
        return c[idx];
    }

    private void loadChunkFile(Novel n) {
        File f = new File(dir, n.id + ".idx");
        int cnt = 0;
        String[] chunks;
        int[] starts;
        try {
            DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(new FileInputStream(f)));
            try {
                cnt = in.readInt();
                if (cnt < 0) cnt = 0;
                chunks = new String[cnt];
                starts = new int[cnt];
                for (int i = 0; i < cnt; i++) {
                    starts[i] = in.readInt();
                    chunks[i] = in.readUTF();
                }
            } finally {
                in.close();
            }
        } catch (Exception e) {
            logs.add("读取分块失败: " + e.getMessage());
            chunks = new String[0];
            starts = new int[0];
        }
        cacheChunks = chunks;
        cacheStarts = starts;
    }

    private void writeRules(Novel n, String[] chunks, int[] starts) {
        File f = new File(dir, n.id + ".idx");
        try {
            DataOutputStream out = new DataOutputStream(new java.io.BufferedOutputStream(new FileOutputStream(f)));
            try {
                out.writeInt(chunks.length);
                for (int i = 0; i < chunks.length; i++) {
                    out.writeInt(i < starts.length ? starts[i] : 0);
                    out.writeUTF(chunks[i]);
                }
            } finally {
                out.close();
            }
            ensureNovel(n);
            cacheChunks = chunks;
            cacheStarts = starts;
        } catch (Exception e) {
            logs.add("写入分块失败: " + e.getMessage());
        }
    }

    // ---------- import ----------

    public static String decode(byte[] d) {
        try {
            if (d.length >= 3 && (d[0] & 0xFF) == 0xEF && (d[1] & 0xFF) == 0xBB && (d[2] & 0xFF) == 0xBF) {
                return new String(d, 3, d.length - 3, "UTF-8");
            }
            if (d.length >= 2 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xFE) {
                return new String(d, 2, d.length - 2, "UTF-16LE");
            }
            if (d.length >= 2 && (d[0] & 0xFF) == 0xFE && (d[1] & 0xFF) == 0xFF) {
                return new String(d, 2, d.length - 2, "UTF-16BE");
            }
            if (isUtf8(d)) return new String(d, "UTF-8");
        } catch (Exception ignored) {}
        try { return new String(d, "GB18030"); } catch (Exception e) { return new String(d); }
    }

    private static boolean isUtf8(byte[] d) {
        try {
            CharsetDecoder dec = java.nio.charset.Charset.forName("UTF-8").newDecoder();
            dec.onMalformedInput(CodingErrorAction.REPORT);
            dec.onUnmappableCharacter(CodingErrorAction.REPORT);
            dec.decode(ByteBuffer.wrap(d));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static String titleFromUri(ContentResolver cr, Uri uri) {
        String name = null;
        Cursor c = null;
        try {
            c = cr.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) name = c.getString(0);
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        if (name == null) name = uri.getLastPathSegment();
        if (name == null) name = "未命名";
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        return name;
    }

    private static byte[] readAll(InputStream in) throws Exception {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        } finally {
            try { in.close(); } catch (Exception ignored) {}
        }
    }

    public Novel importUri(ContentResolver cr, Uri uri) throws Exception {
        byte[] data = readAll(cr.openInputStream(uri));
        String raw = decode(data);
        String text = Chunker.normalize(raw);
        if (text.length() == 0) throw new Exception("文件为空或无法解码");

        Novel n = new Novel();
        n.title = titleFromUri(cr, uri);
        n.file = n.id + ".txt";
        n.charLength = text.length();
        TaskStore.writeText(new File(dir, n.file), text);

        applyChunks(n, Chunker.chunk(text, n.rule()));
        n.progressChunk = 0;
        n.room = "";
        n.lastSentAt = 0;
        list.add(n);
        cacheNovel = n;
        cacheText = text;
        save();
        return n;
    }

    private void applyChunks(Novel n, Chunker.Result r) {
        writeRules(n, r.chunks, r.starts);
        n.chunkCount = r.chunks.length;
        n.chapterChunks = r.chapterChunks;
        n.chapterTitles = r.chapterTitles;
    }

    // ---------- progress / rules ----------

    public void advance(Novel n) {
        if (n == null) return;
        if (n.progressChunk < n.chunkCount) n.progressChunk++;
        n.lastSentAt = System.currentTimeMillis();
        save();
    }

    public void resetProgress(Novel n) {
        if (n == null) return;
        n.progressChunk = 0;
        n.lastSentAt = 0;
        save();
    }

    public void jumpTo(Novel n, int chunk) {
        if (n == null) return;
        n.progressChunk = Math.max(0, Math.min(chunk, n.chunkCount));
        save();
    }

    /** Change split rules and keep progress aligned by original-text offset. */
    public void rechunk(Novel n) {
        if (n == null) return;
        String text = text(n);
        int[] oldStarts = starts(n);
        boolean finished = n.chunkCount > 0 && n.progressChunk >= n.chunkCount;
        int off = 0;
        if (oldStarts.length > 0) {
            int pi = Math.max(0, Math.min(n.progressChunk, oldStarts.length - 1));
            off = oldStarts[pi];
        }
        Chunker.Result r = Chunker.chunk(text, n.rule());
        applyChunks(n, r);
        int np = 0;
        for (int i = 0; i < r.starts.length; i++) {
            if (r.starts[i] <= off) np = i; else break;
        }
        if (r.chunks.length > 0 && np >= r.chunks.length) np = r.chunks.length - 1;
        if (r.chunks.length == 0) np = 0;
        n.progressChunk = finished ? n.chunkCount : np;
        save();
    }

    public void delete(Novel n) {
        if (n == null) return;
        list.remove(n);
        //noinspection ResultOfMethodCallIgnored
        new File(dir, n.file).delete();
        //noinspection ResultOfMethodCallIgnored
        new File(dir, n.id + ".idx").delete();
        if (cacheNovel == n) {
            cacheNovel = null;
            cacheText = null;
            cacheChunks = null;
            cacheStarts = null;
        }
        save();
    }

    public void clearAll() {
        for (Novel n : new ArrayList<Novel>(list)) {
            //noinspection ResultOfMethodCallIgnored
            new File(dir, n.file).delete();
            //noinspection ResultOfMethodCallIgnored
            new File(dir, n.id + ".idx").delete();
        }
        list.clear();
        cacheNovel = null;
        cacheText = null;
        cacheChunks = null;
        cacheStarts = null;
        save();
    }

    // ---------- backup ----------

    public JSONArray exportMeta() {
        JSONArray arr = new JSONArray();
        for (Novel n : list) {
            try { arr.put(n.toJson()); } catch (Exception ignored) {}
        }
        return arr;
    }

    public int applyMeta(JSONArray arr) {
        int applied = 0;
        if (arr == null) return 0;
        for (int i = 0; i < arr.length(); i++) {
            try {
                JSONObject o = arr.getJSONObject(i);
                Novel src = Novel.fromJson(o);
                Novel local = get(src.id);
                if (local == null) {
                    for (Novel x : list) if (x.title.equals(src.title)) { local = x; break; }
                }
                if (local == null) continue;
                local.room = src.room;
                local.lastSentAt = src.lastSentAt;
                if (local.minLen != src.minLen || local.maxLen != src.maxLen
                        || local.keepPunct != src.keepPunct || local.skipTitles != src.skipTitles
                        || !equalsStr(local.punct, src.punct)) {
                    local.setRule(src.rule());
                    local.progressChunk = 0;
                    rechunk(local);
                }
                local.intervalSec = src.intervalSec;
                local.jitterPct = src.jitterPct;
                local.hourlyCap = src.hourlyCap;
                local.endCondition = src.endCondition;
                local.endCount = src.endCount;
                local.startMode = src.startMode;
                local.progressChunk = Math.max(0, Math.min(src.progressChunk, local.chunkCount));
                applied++;
            } catch (Exception ignored) {}
        }
        save();
        return applied;
    }

    private static boolean equalsStr(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }
}
