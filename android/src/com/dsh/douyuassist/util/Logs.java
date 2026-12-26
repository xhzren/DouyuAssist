package com.dsh.douyuassist.util;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** In-memory ring log (last 200 lines). */
public class Logs {
    public interface Listener { void onLog(); }

    public static final int MAX = 200;
    private final ArrayDeque<String> lines = new ArrayDeque<String>();
    private final List<Listener> listeners = new ArrayList<Listener>();
    private final SimpleDateFormat fmt = new SimpleDateFormat("HH:mm:ss", Locale.US);

    public void add(String msg) {
        if (msg == null) msg = "";
        lines.addLast("[" + fmt.format(new Date()) + "] " + msg);
        while (lines.size() > MAX) lines.removeFirst();
        for (int i = 0; i < listeners.size(); i++) {
            try { listeners.get(i).onLog(); } catch (Exception ignored) {}
        }
    }

    public void addListener(Listener l) {
        if (l != null && !listeners.contains(l)) listeners.add(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    public String text() {
        StringBuilder sb = new StringBuilder();
        for (String s : lines) sb.append(s).append('\n');
        return sb.toString();
    }

    public List<String> snapshot() {
        return new ArrayList<String>(lines);
    }

    public void clear() {
        lines.clear();
        for (int i = 0; i < listeners.size(); i++) {
            try { listeners.get(i).onLog(); } catch (Exception ignored) {}
        }
    }
}
