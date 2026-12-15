package com.pbstar.listenstock;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class Monitor {
    private final Map<String, Tick> prior = new HashMap<>();
    private final Map<String, OrderWindow> history = new HashMap<>();
    private final Map<String, RapidMoves> moves = new HashMap<>();
    private final MarketFeed feed;
    private final WatchBook book;
    private final TimedReports timed;
    private String date = "";

    // 只留监控需要的字段，避免反复解析历史报价时间和保留整份行情。
    private static final class Tick {
        final int time;
        final double price, amount, locked;
        final String side;

        Tick(JSONObject quote) {
            time = seconds(quote);
            price = quote.optDouble("price");
            amount = quote.optDouble("amount");
            locked = quote.optDouble("locked");
            side = quote.optString("side");
        }
    }

    Monitor(MarketFeed feed, WatchBook book) {
        this.feed = feed;
        this.book = book;
        timed = new TimedReports(feed, book);
    }

    void reset() {
        prior.clear();
        history.clear();
        moves.clear();
    }

    void retain() {
        if (book.watches("mine", "lock")) prior.keySet().retainAll(book.codes());
        else prior.clear();
        if (book.watches("mine", "large")) history.keySet().retainAll(book.codes());
        else history.clear();
        moves.keySet().removeIf(code -> rapidGroup(code) == null);
    }

    private boolean tradedToday(JSONObject q) {
        return q != null && q.optString("time").startsWith(date) && q.optBoolean("traded", true);
    }

    JSONArray check(JSONObject quotes, MarketTime now, Set<String> requested) throws JSONException {
        if (!now.date.equals(date)) reset();
        date = now.date;
        JSONArray alerts = new JSONArray();
        if (!now.open || !book.needsBackground()) return alerts;
        checkAlerts(alerts, quotes, now);
        timed.append(alerts, quotes, now, requested);
        book.record(alerts);
        return alerts;
    }

    private void checkAlerts(JSONArray alerts, JSONObject quotes, MarketTime now) throws JSONException {
        Map<String, List<String>> alarms = dueAlarms(quotes);
        boolean locks = !now.auction && book.watches("mine", "lock");
        boolean largeOrders = now.stable && book.watches("mine", "large");
        Iterator<String> codes = quotes.keys();
        while (codes.hasNext()) {
            String code = codes.next();
            JSONObject q = quotes.getJSONObject(code);
            if (!tradedToday(q)) continue;
            String group = "盘中".equals(now.cnSession) ? rapidGroup(code) : null;
            boolean orders = (locks || largeOrders) && book.codes().contains(code) && q.has("side");
            if (group == null && !orders && !alarms.containsKey(code)) continue;
            Tick tick = new Tick(q);
            if (group != null) rapid(alerts, group, code, q, tick);
            for (String body : alarms.getOrDefault(code, Collections.emptyList())) {
                addStock(alerts, code, q, "alarm", body);
            }
            if (!orders) continue;
            if (locks) addStock(alerts, code, q, "lock", lock(code, tick));
            if (largeOrders) addStock(alerts, code, q, "large", large(code, tick));
        }
    }

    // 指数或板块 ETF 同时在自选中时，采用更灵敏的专属阈值，只提醒一次。
    private String rapidGroup(String code) {
        if (feed.indices.containsKey(code) && book.watches("indices", "rapid")) return "indices";
        if (feed.sectors.containsKey(code) && book.watches("sectors", "rapid")) return "sectors";
        return book.codes().contains(code) && book.watches("mine", "rapid") ? "mine" : null;
    }

    private void rapid(JSONArray alerts, String group, String code, JSONObject quote, Tick tick) throws JSONException {
        RapidMoves window = moves.computeIfAbsent(code, key -> new RapidMoves());
        double move = window.check(tick.time, tick.price, group);
        if (move == 0) return;
        double pct = quote.getDouble("pct");
        String body = AlertText.direction(move) + "，" + AlertText.daily(pct);
        alerts.put(message(group, code, quote, "rapid", body).put("move", move).put("pct", pct));
    }

    // 闹钟只扫描一次，按标的归集后仍按原行情顺序播报。
    private Map<String, List<String>> dueAlarms(JSONObject quotes) throws JSONException {
        JSONArray alarms = book.alarms();
        if (alarms.length() == 0 || !book.watches("mine", "alarm")) return Collections.emptyMap();
        Map<String, List<String>> due = new HashMap<>();
        for (int i = alarms.length() - 1; i >= 0; i--) {
            JSONObject alarm = alarms.getJSONObject(i);
            String code = alarm.getString("code");
            JSONObject q = quotes.optJSONObject(code);
            if (!book.codes().contains(code) || !tradedToday(q)) continue;
            double price = q.getDouble("price");
            boolean above = alarm.getBoolean("above");
            double target = alarm.getDouble("target");
            if (above ? price < target : price > target) continue;
            String body = AlertText.alarm(above, target, price, feed.indices.containsKey(code));
            due.computeIfAbsent(code, key -> new ArrayList<>()).add(body);
            alarms.remove(i);
        }
        return due;
    }

    private void addStock(JSONArray alerts, String code, JSONObject quote, String type, String body) throws JSONException {
        if (!body.isEmpty()) alerts.put(message("mine", code, quote, type, body));
    }

    private JSONObject message(String group, String code, JSONObject quote, String type, String body)
            throws JSONException {
        return new JSONObject().put("group", group).put("type", type).put("code", code)
                .put("name", feed.alertName(code, quote)).put("body", body).put("time", System.currentTimeMillis());
    }

    private String lock(String code, Tick q) {
        Tick prev = prior.get(code);
        if (prev != null && q.time <= prev.time) return "";
        prior.put(code, q);
        if (prev == null) return "";
        if (!prev.side.equals(q.side)) {
            return q.side.isEmpty() ? prev.side + "开板" : q.side + "，封单" + AlertText.money(q.locked);
        }
        double change = Math.abs(q.locked - prev.locked);
        if (q.side.isEmpty() || change <= 7e6) return "";
        if (prev.locked > 0 && Math.round(change * 100 / prev.locked) <= 7) return "";
        boolean increase = q.locked > prev.locked;
        return q.side + (increase ? "封单增加" : "封单减少") + AlertText.money(change)
                + (increase ? "，现有" : "，剩余") + AlertText.money(q.locked);
    }

    private String large(String code, Tick q) {
        return history.computeIfAbsent(code, key -> new OrderWindow()).check(q);
    }

    private static final class OrderWindow {
        private static final int WINDOW_SECONDS = 30, TOLERANCE_SECONDS = 5, MAX_GAP_SECONDS = 10;
        private static final double MIN_AMOUNT = 2_000_000, MIN_DELTA = 1_000_000, MIN_PRICE_CHANGE = 0.001;
        private static final double HIGH_RATIO = 5, HIGH_DELTA = 7_000_000;
        private static final double EXTREME_RATIO = 9, EXTREME_DELTA = 3_000_000;
        private final Deque<Tick> samples = new ArrayDeque<>();
        private int latest;

        String check(Tick q) {
            if (q.time <= latest) return "";
            latest = q.time;
            if (!q.side.isEmpty() || !Double.isFinite(q.price) || q.price <= 0
                    || !Double.isFinite(q.amount) || q.amount <= 0) {
                samples.clear();
                return "";
            }
            Tick prev = samples.peekLast();
            if (prev != null && (q.time - prev.time > MAX_GAP_SECONDS || q.amount < prev.amount)) samples.clear();
            samples.addLast(q);
            int target = q.time - WINDOW_SECONDS;
            while (samples.getFirst().time < target - TOLERANCE_SECONDS) samples.removeFirst();
            if (samples.getFirst().time > target + TOLERANCE_SECONDS) return "";
            return detect(baseline(target), prev, q);
        }

        // 取最接近窗口起点的报价，避免手动刷新缩短统计时长。
        private Tick baseline(int target) {
            Tick first = samples.getFirst();
            for (Tick tick : samples) {
                if (Math.abs(tick.time - target) < Math.abs(first.time - target)) first = tick;
                if (tick.time >= target) break;
            }
            return first;
        }

        private String detect(Tick first, Tick prev, Tick q) {
            double last = q.amount - prev.amount;
            if (last < MIN_AMOUNT) return "";
            // 按此前每秒成交额折算末段基准（元），避免将报价延迟误判为放量。
            double expected = (prev.amount - first.amount) * (q.time - prev.time) / (prev.time - first.time);
            double delta = last - expected;
            double move = Math.round((q.price - prev.price) * 1000) / 1000.0;
            if (delta < Math.max(MIN_DELTA, expected) || Math.abs(move) < prev.price * MIN_PRICE_CHANGE) return "";
            boolean huge = (last > HIGH_RATIO * expected && delta > HIGH_DELTA)
                    || (last > EXTREME_RATIO * expected && delta > EXTREME_DELTA);
            return (huge ? "超大单" : "大单") + (move > 0 ? "买入" : "卖出") + "约" + AlertText.money(delta);
        }
    }

    private static int seconds(JSONObject q) {
        try {
            return LocalDateTime.parse(q.optString("time").replace(' ', 'T')).toLocalTime().toSecondOfDay();
        } catch (DateTimeParseException e) {
            return 0;
        }
    }
}
