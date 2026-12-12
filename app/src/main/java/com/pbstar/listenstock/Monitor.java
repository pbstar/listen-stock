package com.pbstar.listenstock;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class Monitor {
    private final Map<String, JSONObject> prior = new HashMap<>();
    private final Map<String, List<JSONObject>> history = new HashMap<>();
    private final Map<String, RapidMoves> moves = new HashMap<>();
    private final MarketFeed feed;
    private final WatchBook book;
    private String date = "";

    Monitor(MarketFeed feed, WatchBook book) {
        this.feed = feed;
        this.book = book;
    }

    void reset() {
        prior.clear();
        history.clear();
        moves.clear();
    }

    void retain() {
        Set<String> stocks = book.codes();
        if (!book.watches("mine", "lock")) prior.clear();
        if (!book.watches("mine", "large")) history.clear();
        prior.keySet().retainAll(stocks);
        history.keySet().retainAll(stocks);
        moves.keySet().removeIf(code -> rapidGroup(code, stocks) == null);
    }

    JSONArray check(JSONObject quotes, MarketTime now) throws JSONException {
        if (!now.date.equals(date)) reset();
        date = now.date;
        JSONArray alerts = new JSONArray();
        if (!now.open || !book.needsBackground()) return alerts;
        Set<String> stocks = book.codes();
        Iterator<String> codes = quotes.keys();
        while (codes.hasNext()) {
            String code = codes.next();
            JSONObject q = quotes.getJSONObject(code);
            if (!q.optString("time").startsWith(date) || !q.optBoolean("traded", true)) continue;
            String group = rapidGroup(code, stocks);
            if (group != null && "盘中".equals(now.cnSession)) rapid(alerts, group, code, q);
            if (book.enabled("mine") && stocks.contains(code)) watch(alerts, code, q, now);
        }
        book.record(alerts);
        return alerts;
    }

    // 指数或板块 ETF 同时在自选中时，采用更灵敏的专属阈值，只提醒一次。
    private String rapidGroup(String code, Set<String> stocks) {
        if (feed.indices.contains(code) && book.watches("indices", "rapid")) return "indices";
        if (feed.sectors.containsKey(code) && book.watches("sectors", "rapid")) return "sectors";
        return stocks.contains(code) && book.watches("mine", "rapid") ? "mine" : null;
    }

    private void rapid(JSONArray alerts, String group, String code, JSONObject q) throws JSONException {
        String name = q.getString("name");
        double threshold = RapidMoves.STOCK;
        if ("indices".equals(group)) threshold = RapidMoves.INDEX;
        if ("sectors".equals(group)) {
            name = feed.sectors.get(code) + "板块";
            threshold = RapidMoves.SECTOR;
        }
        RapidMoves window = moves.computeIfAbsent(code, key -> new RapidMoves());
        add(alerts, group, code, name, "rapid", window.check(seconds(q), q.getDouble("price"), threshold));
    }

    private void watch(JSONArray alerts, String code, JSONObject q, MarketTime now) throws JSONException {
        String name = q.getString("name");
        if (book.watches("mine", "alarm")) {
            alarms(book.alarms(), alerts, code, name, q.getDouble("price"));
        }
        if (now.auction || !q.has("side")) return;
        if (book.watches("mine", "lock")) {
            JSONObject previous = prior.get(code);
            if (previous == null || seconds(q) > seconds(previous)) {
                add(alerts, "mine", code, name, "lock", lock(prior.put(code, q), q));
            }
        }
        if (book.watches("mine", "large") && now.stable) {
            add(alerts, "mine", code, name, "large", large(code, q));
        }
    }

    private void alarms(JSONArray alarms, JSONArray alerts, String code, String name, double price)
            throws JSONException {
        for (int i = alarms.length() - 1; i >= 0; i--) {
            JSONObject alarm = alarms.getJSONObject(i);
            if (!code.equals(alarm.getString("code"))) continue;
            boolean above = alarm.getBoolean("above");
            double target = alarm.getDouble("target");
            if (above ? price < target : price > target) continue;
            add(alerts, "mine", code, name, "alarm", "现价 " + price + (above ? "，已涨至 " : "，已跌至 ") + target);
            alarms.remove(i);
        }
    }

    private void add(JSONArray alerts, String group, String code, String name, String type, String body)
            throws JSONException {
        if (body.isEmpty()) return;
        alerts.put(new JSONObject().put("group", group).put("type", type).put("code", code).put("name", name)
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
        double ratio = avg > 0 ? last / avg : Double.POSITIVE_INFINITY;
        boolean huge = (ratio > 5 && delta > 7e6) || (ratio > 9 && delta > 3e6);
        return (huge ? "超大单" : "大单") + (move > 0 ? "买入" : "卖出") + "约 " + money(delta);
    }

    private int seconds(JSONObject q) {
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
