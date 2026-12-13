package com.pbstar.listenstock;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

// 复用监控的 A 股快照，每组每轮合并为一条消息，语音再按标的拆开。
final class TimedReports {
    private final MarketFeed feed;
    private final WatchBook book;

    TimedReports(MarketFeed feed, WatchBook book) {
        this.feed = feed;
        this.book = book;
    }

    void append(JSONArray alerts, JSONObject quotes, MarketTime now) throws JSONException {
        if (!now.open || now.minute < 570) return;
        for (String group : WatchBook.GROUPS) {
            if (!book.watches(group, "timed")) continue;
            JSONObject rule = book.group(group);
            long due = deadline(rule, now);
            if (due <= rule.optLong("reportedAt")) continue;
            JSONArray items = rows(group, quotes, now);
            if (items.length() == 0) continue;
            String title = "indices".equals(group) ? "大盘" : "mine".equals(group) ? "自选" : "板块";
            JSONObject first = items.getJSONObject(0);
            String preview = first.getString("name") + "，" + first.getString("body");
            if (items.length() > 1) preview += " 等 " + items.length() + " 项";
            alerts.put(new JSONObject().put("type", "timed").put("group", group).put("items", items)
                    .put("name", title + "定时播报").put("body", preview).put("time", System.currentTimeMillis()));
            rule.put("reportedAt", due);
        }
    }

    // 以启用、改间隔和本场开盘中最晚的时刻为起点。轮询延迟不累积，断网恢复只取最近一期。
    private long deadline(JSONObject rule, MarketTime now) {
        int minute = now.minute >= 780 ? 780 : 570;
        long open = now.cn.toLocalDate().atStartOfDay(MarketTime.CHINA)
                .plusMinutes(minute).toInstant().toEpochMilli();
        long start = Math.max(open, rule.optLong("since"));
        long interval = rule.optInt("interval") * 60_000L;
        long elapsed = now.cn.toInstant().toEpochMilli() - start;
        return elapsed < interval ? 0 : start + elapsed / interval * interval;
    }

    private JSONArray rows(String group, JSONObject quotes, MarketTime now) throws JSONException {
        boolean sectors = "sectors".equals(group);
        Collection<String> codes = sectors ? feed.sectors.keySet()
                : "mine".equals(group) ? book.codes() : feed.indices;
        String open = now.date + (now.minute >= 780 ? " 13:00" : " 09:30");
        List<String> valid = new ArrayList<>();
        for (String code : codes) {
            JSONObject q = quotes.optJSONObject(code);
            if (q == null || !q.optBoolean("traded") || !Double.isFinite(q.optDouble("pct"))) continue;
            String time = q.optString("time");
            if (time.startsWith(now.date) && time.compareTo(open) >= 0) valid.add(code);
        }
        if (sectors) {
            valid.sort(Comparator.comparingDouble(code -> -quotes.optJSONObject(code).optDouble("pct")));
            if (valid.size() > 6) valid.subList(3, valid.size() - 3).clear();
        }
        JSONArray items = new JSONArray();
        for (String code : valid) {
            JSONObject q = quotes.getJSONObject(code);
            String name = sectors ? feed.sectors.get(code) + "板块" : q.getString("name");
            String body = movement(q.getDouble("pct"));
            if (!sectors) body = "现价 " + q.getDouble("price") + "，" + body;
            items.put(new JSONObject().put("name", name).put("code", code).put("body", body));
        }
        return items;
    }

    private String movement(double pct) {
        if (pct == 0) return "持平";
        return String.format(Locale.ROOT, "%s%.2f%%", pct > 0 ? "上涨" : "下跌", Math.abs(pct));
    }
}
