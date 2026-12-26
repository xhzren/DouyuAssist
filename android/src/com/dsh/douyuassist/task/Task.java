package com.dsh.douyuassist.task;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** One task spec (novel sequence / fixed text / custom JS). */
public class Task {
    public static final String TYPE_NOVEL = "novel";
    public static final String TYPE_TEXT = "text";
    public static final String TYPE_JS = "js";

    public static final String END_BOOK = "book";
    public static final String END_COUNT = "count";
    public static final String END_LOOP = "loop";

    public static final String START_PROGRESS = "progress";
    public static final String START_FROM_BEGIN = "start";

    public String id = UUID.randomUUID().toString();
    public String name = "";
    public String type = TYPE_TEXT;
    public List<String> novelIds = new ArrayList<String>();
    public String room = "";
    public String payload = "";
    public int intervalSec = 30;
    public int jitterPct = 20;
    public int hourlyCap = 120;
    public String endCondition = END_BOOK;
    public int count = 0;
    public String startMode = START_PROGRESS;
    public boolean confirmSend = true;
    public boolean enabled = true;

    public String typeLabel() {
        if (TYPE_NOVEL.equals(type)) return "小说";
        if (TYPE_JS.equals(type)) return "JS";
        return "文本";
    }

    public String endLabel() {
        if (END_COUNT.equals(endCondition)) return "发 " + count + " 句";
        if (END_LOOP.equals(endCondition)) return "一直轮";
        return "全书完成";
    }

    public String summary() {
        StringBuilder sb = new StringBuilder();
        sb.append(typeLabel());
        if (TYPE_NOVEL.equals(type)) sb.append(" ").append(novelIds.size()).append(" 本");
        if (room != null && room.length() > 0) sb.append(" · 房间 ").append(room);
        sb.append(" · ").append(intervalSec).append("s");
        if (jitterPct > 0) sb.append("±").append(jitterPct).append("%");
        sb.append(" · 上限 ").append(hourlyCap > 0 ? hourlyCap + "/时" : "无");
        sb.append(" · ").append(endLabel());
        if (!confirmSend) sb.append(" · 不确认");
        return sb.toString();
    }

    public JSONObject toJson() throws Exception {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("name", name);
        o.put("type", type);
        JSONArray ids = new JSONArray();
        for (String s : novelIds) ids.put(s);
        o.put("novelIds", ids);
        o.put("room", room);
        o.put("payload", payload);
        o.put("intervalSec", intervalSec);
        o.put("jitterPct", jitterPct);
        o.put("hourlyCap", hourlyCap);
        o.put("endCondition", endCondition);
        o.put("count", count);
        o.put("startMode", startMode);
        o.put("confirmSend", confirmSend);
        o.put("enabled", enabled);
        return o;
    }

    public static Task fromJson(JSONObject o) {
        Task t = new Task();
        t.id = o.optString("id", t.id);
        if (t.id == null || t.id.length() == 0) t.id = UUID.randomUUID().toString();
        t.name = o.optString("name", "");
        t.type = o.optString("type", TYPE_TEXT);
        JSONArray ids = o.optJSONArray("novelIds");
        if (ids != null) {
            for (int i = 0; i < ids.length(); i++) t.novelIds.add(ids.optString(i, ""));
        }
        t.room = o.optString("room", "");
        t.payload = o.optString("payload", "");
        t.intervalSec = o.optInt("intervalSec", 30);
        t.jitterPct = o.optInt("jitterPct", 20);
        t.hourlyCap = o.optInt("hourlyCap", 120);
        t.endCondition = o.optString("endCondition", END_BOOK);
        t.count = o.optInt("count", 0);
        t.startMode = o.optString("startMode", START_PROGRESS);
        t.confirmSend = o.optBoolean("confirmSend", true);
        t.enabled = o.optBoolean("enabled", true);
        return t;
    }
}
