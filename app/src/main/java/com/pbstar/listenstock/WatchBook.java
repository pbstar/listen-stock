package com.pbstar.listenstock;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.LinkedHashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

// 自选、闹钟和消息只在主线程修改。按操作提交，避免页面编辑时把后台已触发的闹钟写回。
final class WatchBook {
    private final SharedPreferences prefs;
    final JSONObject data;

    WatchBook(Context context) {
        prefs = context.getSharedPreferences("listen", Context.MODE_PRIVATE);
        try {
            String initial = "{\"stocks\":[{\"code\":\"sh000001\",\"name\":\"上证指数\"}],"
                    + "\"voice\":{\"enabled\":false,\"mine\":true,\"alarm\":true,\"large\":true,"
                    + "\"lock\":true},\"alarms\":[],\"messages\":[],\"unread\":0}";
            data = new JSONObject(prefs.getString("book", initial));
            // 兼容旧版自选配置，历史消息保持触发时的原文。
            for (int i = 0; i < stocks().length(); i++) stocks().getJSONObject(i).remove("alias");
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    JSONArray stocks() { return data.optJSONArray("stocks"); }
    JSONArray alarms() { return data.optJSONArray("alarms"); }
    JSONObject voice() { return data.optJSONObject("voice"); }

    Set<String> codes() {
        Set<String> codes = new LinkedHashSet<>();
        for (int i = 0; i < stocks().length(); i++) codes.add(stocks().optJSONObject(i).optString("code"));
        return codes;
    }

    void change(String action, String json) throws JSONException {
        switch (action) {
            case "stocks":
                replaceStocks(new JSONArray(json));
                break;
            case "voice":
                data.put("voice", new JSONObject(json));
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
                data.put("unread", 0);
                break;
            default:
                throw new JSONException("未知操作");
        }
        save();
    }

    private void replaceStocks(JSONArray next) throws JSONException {
        Set<String> keep = new LinkedHashSet<>();
        for (int i = 0; i < next.length(); i++) {
            String code = next.getJSONObject(i).getString("code");
            if (!MarketApi.valid(code) || !keep.add(code)) throw new JSONException("代码无效或重复");
        }
        data.put("stocks", next);
        for (int i = alarms().length() - 1; i >= 0; i--) {
            if (!keep.contains(alarms().getJSONObject(i).getString("code"))) alarms().remove(i);
        }
    }

    private void addAlarm(JSONObject alarm) throws JSONException {
        String code = alarm.getString("code");
        double price = alarm.getDouble("target");
        boolean above = alarm.getBoolean("above");
        if (!codes().contains(code) || !Double.isFinite(price) || price <= 0) {
            throw new JSONException("闹钟无效");
        }
        String id = code + ":" + above + ":" + price;
        for (int i = 0; i < alarms().length(); i++) {
            if (id.equals(alarms().getJSONObject(i).getString("id"))) throw new JSONException("闹钟重复");
        }
        alarms().put(alarm.put("id", id));
    }

    void record(JSONArray alerts) throws JSONException {
        if (alerts.length() == 0) return;
        JSONArray messages = data.getJSONArray("messages");
        for (int i = 0; i < alerts.length(); i++) messages.put(alerts.get(i));
        while (messages.length() > 200) messages.remove(0);
        data.put("unread", Math.min(messages.length(), data.optInt("unread") + alerts.length()));
        save();
    }

    private void save() {
        prefs.edit().putString("book", data.toString()).apply();
    }
}
