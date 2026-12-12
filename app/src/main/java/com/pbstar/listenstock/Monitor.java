package com.pbstar.listenstock;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class Monitor {
    private final Map<String, JSONObject> prior = new HashMap<>();
    private final Map<String, List<JSONObject>> history = new HashMap<>();
    private String date = "";

    void reset() {
        prior.clear();
        history.clear();
    }

    void retain(JSONArray stocks) throws JSONException {
        Set<String> locks = new HashSet<>(), large = new HashSet<>();
        for (int i = 0; i < stocks.length(); i++) {
            JSONObject item = stocks.getJSONObject(i);
            if (item.optBoolean("lock")) locks.add(item.getString("code"));
            if (item.optBoolean("large")) large.add(item.getString("code"));
        }
        prior.keySet().retainAll(locks);
        history.keySet().retainAll(large);
    }

    JSONArray check(WatchBook book, JSONObject quotes, MarketTime now) throws JSONException {
        if (!now.date.equals(date)) reset();
        date = now.date;
        JSONArray alerts = new JSONArray();
        if (!now.open) return alerts;
        for (int i = 0; i < book.stocks().length(); i++) {
            JSONObject item = book.stocks().getJSONObject(i);
            String code = item.getString("code");
            JSONObject q = quotes.optJSONObject(code);
            if (q == null || !q.optString("time").startsWith(date) || !q.optBoolean("traded", true)) continue;
            String name = item.optString("alias");
            if (name.isEmpty()) name = q.getString("name");
            alarms(book.alarms(), alerts, code, name, q.getDouble("price"));
            if (now.auction || !q.has("side")) continue;
            if (item.optBoolean("lock")) add(alerts, code, name, "lock", lock(prior.put(code, q), q));
            if (item.optBoolean("large") && now.stable) add(alerts, code, name, "large", large(code, q));
        }
        book.record(alerts);
        return alerts;
    }

    private void alarms(JSONArray alarms, JSONArray alerts, String code, String name, double price)
            throws JSONException {
        for (int i = alarms.length() - 1; i >= 0; i--) {
            JSONObject alarm = alarms.getJSONObject(i);
            if (!code.equals(alarm.getString("code"))) continue;
            boolean above = alarm.getBoolean("above");
            double target = alarm.getDouble("target");
            if (above ? price < target : price > target) continue;
            add(alerts, code, name, "alarm", "现价 " + price + (above ? "，已涨至 " : "，已跌至 ") + target);
            alarms.remove(i);
        }
    }

    private void add(JSONArray alerts, String code, String name, String type, String body)
            throws JSONException {
        if (body.isEmpty()) return;
        alerts.put(new JSONObject().put("type", type).put("code", code).put("name", name)
                .put("body", body).put("time", System.currentTimeMillis()));
    }

    private String lock(JSONObject prev, JSONObject q) {
        if (prev == null) return "";
        String before = prev.optString("side"), side = q.optString("side");
        double amount = q.optDouble("locked"), old = prev.optDouble("locked");
        if (!before.equals(side)) {
            return side.isEmpty() ? before + "已开板" : side + "，封单 " + money(amount);
        }
        double change = Math.abs(amount - old);
        if (side.isEmpty() || change <= 7e6 || (old > 0 && Math.round(change * 100 / old) <= 7)) return "";
        return (amount > old ? "封单增加 " : "封单减少 ") + money(change);
    }

    private String large(String code, JSONObject q) {
        List<JSONObject> samples = history.computeIfAbsent(code, key -> new ArrayList<>());
        if (!q.optString("side").isEmpty() || q.optDouble("amount") <= 0) {
            samples.clear();
            return "";
        }
        if (!samples.isEmpty() && seconds(q) <= seconds(samples.get(samples.size() - 1))) return "";
        samples.add(q);
        if (samples.size() < 7) return "";
        if (samples.size() > 7) samples.remove(0);
        JSONObject first = samples.get(0), prev = samples.get(5);
        long span = seconds(q) - seconds(first);
        if (span < 25 || span > 35) return "";
        double last = q.optDouble("amount") - prev.optDouble("amount");
        double avg = (prev.optDouble("amount") - first.optDouble("amount")) / 5;
        double delta = last - avg;
        double move = Math.round((q.optDouble("price") - prev.optDouble("price")) * 1000) / 1000.0;
        if (avg < 0 || last < 2e6 || delta < Math.max(1e6, avg)
                || Math.abs(move) < prev.optDouble("price") * 0.001) return "";
        double ratio = last / avg;
        boolean huge = (ratio > 5 && delta > 7e6) || (ratio > 9 && delta > 3e6);
        return (huge ? "超大单" : "大单") + (move > 0 ? "买入" : "卖出") + "约 " + money(delta);
    }

    private long seconds(JSONObject q) {
        try {
            return LocalDateTime.parse(q.optString("time").replace(' ', 'T')).toLocalTime().toSecondOfDay();
        } catch (DateTimeParseException e) {
            return 0;
        }
    }

    private String money(double value) {
        return String.format(Locale.ROOT, "%.1f", value >= 1e8 ? value / 1e8 : value / 1e4)
                + (value >= 1e8 ? "亿" : "万");
    }
}
