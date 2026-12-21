package cn.pbstar.listenstock;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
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

    void append(JSONArray alerts, JSONObject quotes, MarketTime now, Set<String> requested) throws JSONException {
        for (String group : WatchBook.GROUPS) {
            if (!book.watches(group, "timed")) continue;
            JSONObject rule = book.group(group);
            long due = TradingHours.deadline(now.millis, now.sessionStart, rule.optLong("since"), rule.optInt("interval"));
            if (due <= rule.optLong("reportedAt")) continue;
            Collection<String> codes = "sectors".equals(group) ? feed.sectors.keySet()
                    : "mine".equals(group) ? book.codes() : feed.indices.keySet();
            // 手动刷新可能只覆盖自选中的一个指数，不能因此提前消耗整组播报。
            if (!requested.containsAll(codes)) continue;
            JSONArray items = rows("sectors".equals(group), codes, quotes);
            if (items.length() == 0) continue;
            String title = AlertText.group(group);
            JSONObject first = items.getJSONObject(0);
            String preview = first.getString("name") + first.getString("body");
            if (items.length() > 1) preview += " 等 " + items.length() + " 项";
            alerts.put(new JSONObject().put("type", "timed").put("group", group).put("items", items)
                    .put("name", title + "定时播报").put("body", preview).put("time", now.millis));
            rule.put("reportedAt", due);
        }
    }

    // MarketRequests 已按本场起点和报价时间过滤，未成交的标的不参加排名。
    private JSONArray rows(boolean sectors, Collection<String> codes, JSONObject quotes) throws JSONException {
        List<String> valid = new ArrayList<>();
        for (String code : codes) {
            JSONObject q = quotes.optJSONObject(code);
            if (q != null && q.optBoolean("traded") && Double.isFinite(q.optDouble("pct"))) valid.add(code);
        }
        if (sectors) {
            valid.sort(Comparator.comparingDouble(code -> -quotes.optJSONObject(code).optDouble("pct")));
            if (valid.size() > 6) valid.subList(3, valid.size() - 3).clear();
        }
        JSONArray items = new JSONArray();
        for (String code : valid) {
            JSONObject q = quotes.getJSONObject(code);
            items.put(new JSONObject().put("name", feed.alertName(code, q)).put("code", code)
                    .put("body", AlertText.daily(q.getDouble("pct"))));
        }
        return items;
    }
}
