package cn.pbstar.listenstock;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

// 自选、闹钟和消息只在主线程修改。按操作提交，避免页面编辑时把后台已触发的闹钟写回。
final class WatchBook {
    static final String[] GROUPS = {"indices", "sectors", "mine"};
    static final List<Integer> INTERVALS = Arrays.asList(5, 15, 30);
    private final SharedPreferences prefs;
    private Set<String> codes;
    private final JSONObject data;
    private final JSONArray messages;

    WatchBook(Context context) {
        prefs = context.getSharedPreferences("listen", Context.MODE_PRIVATE);
        try {
            String initial = "{\"stocks\":[{\"code\":\"sh000001\",\"name\":\"上证指数\"}],"
                    + "\"voice\":false,\"alarms\":[],\"unread\":0}";
            data = new JSONObject(prefs.getString("book", initial));
            // 旧版将消息嵌在 book 内。迁移与闹钟消费均使用同一批偏好写入。
            JSONArray legacy = data.optJSONArray("messages");
            messages = legacy != null ? legacy : new JSONArray(prefs.getString("messages", "[]"));
            data.remove("messages");
            if (legacy != null) saveMessages();
            codes = stockCodes();
            initMonitor();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private Set<String> stockCodes() throws JSONException {
        Set<String> stored = new LinkedHashSet<>();
        for (int i = 0; i < stocks().length(); i++) stored.add(stocks().getJSONObject(i).getString("code"));
        return Collections.unmodifiableSet(stored);
    }

    void disableVoice() {
        try {
            data.put("voice", false);
            save();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    JSONArray stocks() { return data.optJSONArray("stocks"); }
    Set<String> codes() { return codes; }
    JSONArray alarms() { return data.optJSONArray("alarms"); }
    boolean voice() { return data.optBoolean("voice"); }
    JSONObject group(String key) { return data.optJSONObject("monitor").optJSONObject(key); }
    boolean enabled(String key) { return group(key).optBoolean("enabled"); }

    boolean watches(String key, String type) {
        return enabled(key) && group(key).optBoolean(type);
    }

    boolean allows(JSONObject message, String code) {
        String key = message.optString("group");
        if ("timed".equals(message.optString("type")) && message.optLong("time") < group(key).optLong("since")) {
            return false;
        }
        return watches(key, message.optString("type")) && (!"mine".equals(key) || codes().contains(code));
    }

    private boolean watchesAll(String key) {
        JSONObject rule = group(key);
        return rule.optBoolean("rapid") || rule.optBoolean("timed") ||
                ("mine".equals(key) && (rule.optBoolean("large") || rule.optBoolean("lock")));
    }

    boolean monitors(String key) {
        boolean mine = "mine".equals(key);
        if (!enabled(key) || (mine && codes.isEmpty())) return false;
        return watchesAll(key) || (mine && group(key).optBoolean("alarm") && alarms().length() > 0);
    }

    void addMonitoredStocks(Set<String> target) {
        if (!monitors("mine")) return;
        if (watchesAll("mine")) {
            target.addAll(codes);
            return;
        }
        // 闹钟只能关联自选标的，移出自选时会同步删除。
        JSONArray pending = alarms();
        for (int i = 0; i < pending.length(); i++) target.add(pending.optJSONObject(i).optString("code"));
    }

    boolean needsBackground() {
        for (String key : GROUPS) if (monitors(key)) return true;
        return false;
    }

    JSONObject summary() throws JSONException {
        return new JSONObject(data, new String[]{"stocks", "voice", "alarms", "monitor", "unread"});
    }

    private void initMonitor() throws JSONException {
        if (!data.has("monitor")) {
            JSONObject monitor = new JSONObject();
            for (String key : GROUPS) {
                monitor.put(key, new JSONObject().put("enabled", false).put("rapid", true));
            }
            monitor.getJSONObject("mine").put("large", false).put("lock", false).put("alarm", true);
            data.put("monitor", monitor);
        }
        boolean changed = false;
        for (String key : GROUPS) {
            JSONObject rule = group(key);
            if (!rule.has("timed")) rule.put("timed", false);
            if (INTERVALS.contains(rule.opt("interval"))) continue;
            rule.put("interval", 15);
            changed = true;
        }
        if (changed) save();
    }

    private String readMessages() throws JSONException {
        String result = new JSONObject().put("messages", messages).put("unread", data.optInt("unread")).toString();
        if (data.optInt("unread") > 0) {
            data.put("unread", 0);
            save();
        }
        return result;
    }

    private void configure(JSONObject patch) throws JSONException {
        String key = patch.getString("group"), option = patch.getString("option");
        JSONObject target = group(key);
        if (target == null) throw new JSONException("监控分组无效");
        Object value = patch.get("value");
        if ("interval".equals(option)) {
            if (!INTERVALS.contains(value)) throw new JSONException("播报间隔仅支持 5、15 或 30 分钟");
        } else if (!(target.opt(option) instanceof Boolean) || !(value instanceof Boolean)) {
            throw new JSONException("监控选项无效");
        }
        if (value.equals(target.opt(option))) return;
        target.put(option, value);
        if ("enabled".equals(option) || "timed".equals(option) || "interval".equals(option)) {
            target.put("since", System.currentTimeMillis());
        }
    }

    String change(String action, String json) throws JSONException {
        switch (action) {
            case "addStock":
            case "removeStock":
            case "moveStock":
                updateStocks(action, new JSONObject(json));
                break;
            case "voice":
                data.put("voice", new JSONObject(json).getBoolean("enabled"));
                break;
            case "monitor":
                configure(new JSONObject(json));
                break;
            case "alarm":
                addAlarm(new JSONObject(json));
                break;
            case "cancel":
                for (int i = alarms().length() - 1; i >= 0; i--) {
                    if (json.equals(alarms().getJSONObject(i).getString("id"))) alarms().remove(i);
                }
                break;
            case "read":
                return readMessages();
            default:
                throw new JSONException("未知操作");
        }
        save();
        return "ok";
    }

    private void updateStocks(String action, JSONObject item) throws JSONException {
        String code = item.getString("code");
        if (!MarketApi.valid(code)) throw new JSONException("代码无效");
        JSONArray rows = stocks();
        int index = 0;
        while (index < rows.length() && !code.equals(rows.getJSONObject(index).getString("code"))) index++;
        if ("addStock".equals(action)) {
            if (index < rows.length()) return;
            rows.put(new JSONObject().put("code", code).put("name", item.getString("name")));
        } else if (index == rows.length()) {
            return;
        } else if ("removeStock".equals(action)) {
            rows.remove(index);
            for (int i = alarms().length() - 1; i >= 0; i--) {
                if (code.equals(alarms().getJSONObject(i).getString("code"))) alarms().remove(i);
            }
        } else {
            int delta = item.getInt("delta");
            int next = index + delta;
            if ((delta != 1 && delta != -1) || next < 0 || next >= rows.length()) return;
            Object stock = rows.get(index);
            rows.put(index, rows.get(next));
            rows.put(next, stock);
        }
        codes = stockCodes();
    }

    private void addAlarm(JSONObject alarm) throws JSONException {
        String code = alarm.getString("code");
        double price = alarm.getDouble("target");
        boolean above = alarm.getBoolean("above");
        if (!enabled("mine") || !codes().contains(code) || !Double.isFinite(price) || price <= 0) {
            throw new JSONException("闹钟无效");
        }
        String id = code + ":" + above + ":" + price;
        JSONArray pending = alarms();
        for (int i = 0; i < pending.length(); i++) {
            if (id.equals(pending.getJSONObject(i).getString("id"))) throw new JSONException("闹钟重复");
        }
        pending.put(alarm.put("id", id).put("createdAt", System.currentTimeMillis()));
    }

    void record(JSONArray alerts) throws JSONException {
        if (alerts.length() == 0) return;
        for (int i = 0; i < alerts.length(); i++) messages.put(alerts.get(i));
        while (messages.length() > 200) messages.remove(0);
        data.put("unread", Math.min(messages.length(), data.optInt("unread") + alerts.length()));
        saveMessages();
    }

    private void saveMessages() {
        prefs.edit().putString("book", data.toString()).putString("messages", messages.toString()).apply();
    }

    private void save() {
        prefs.edit().putString("book", data.toString()).apply();
    }
}
