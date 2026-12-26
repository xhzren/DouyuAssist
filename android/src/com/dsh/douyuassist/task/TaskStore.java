package com.dsh.douyuassist.task;

import android.content.Context;

import com.dsh.douyuassist.util.Logs;

import org.json.JSONArray;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/** tasks.json persistence. */
public class TaskStore {
    private final File file;
    private final Logs logs;
    private final List<Task> tasks = new ArrayList<Task>();

    public TaskStore(Context ctx, Logs logs) {
        this.logs = logs;
        this.file = new File(ctx.getFilesDir(), "tasks.json");
        load();
    }

    private void load() {
        tasks.clear();
        if (!file.exists()) return;
        try {
            JSONArray arr = new JSONArray(readText(file));
            for (int i = 0; i < arr.length(); i++) tasks.add(Task.fromJson(arr.getJSONObject(i)));
        } catch (Exception e) {
            logs.add("读取任务失败: " + e.getMessage());
        }
    }

    public void save() {
        try {
            JSONArray arr = new JSONArray();
            for (Task t : tasks) arr.put(t.toJson());
            writeText(file, arr.toString());
        } catch (Exception e) {
            logs.add("保存任务失败: " + e.getMessage());
        }
    }

    public List<Task> all() {
        return tasks;
    }

    public Task get(String id) {
        for (Task t : tasks) if (t.id.equals(id)) return t;
        return null;
    }

    public void add(Task t) {
        tasks.add(t);
        save();
    }

    public void remove(Task t) {
        tasks.remove(t);
        save();
    }

    public JSONArray exportJson() {
        JSONArray arr = new JSONArray();
        try {
            for (Task t : tasks) arr.put(t.toJson());
        } catch (Exception ignored) {}
        return arr;
    }

    public void replaceFromJson(JSONArray arr) {
        tasks.clear();
        for (int i = 0; i < arr.length(); i++) {
            try { tasks.add(Task.fromJson(arr.getJSONObject(i))); } catch (Exception ignored) {}
        }
        save();
    }

    /** Very small file helpers so we don't depend on AndroidX. */
    public static String readText(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), "UTF-8");
        } finally {
            try { in.close(); } catch (Exception ignored) {}
        }
    }

    public static void writeText(File f, String s) throws Exception {
        File parent = f.getParentFile();
        if (parent != null) parent.mkdirs();
        FileOutputStream out = new FileOutputStream(f);
        try {
            out.write(s.getBytes("UTF-8"));
        } finally {
            try { out.close(); } catch (Exception ignored) {}
        }
    }
}
