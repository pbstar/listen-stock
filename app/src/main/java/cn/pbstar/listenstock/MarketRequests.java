package cn.pbstar.listenstock;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import cn.pbstar.listenstock.MarketFeed.Market;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import org.json.JSONException;
import org.json.JSONObject;

final class MarketRequests {
    enum Trigger { POLL, ENTER, RESUME, MANUAL }

    interface Consumer {
        void accept(JSONObject rows, MarketTime now, Set<String> requested) throws JSONException;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Executor workers;
    private final MarketFeed feed;
    private final WatchBook book;
    private final Supplier<String> view;
    private final Consumer process;
    private final Runnable publish;
    private final JSONObject state;
    private boolean active;
    private final EnumMap<Market, Set<String>> pending = new EnumMap<>(Market.class);
    private final EnumMap<Market, Trigger> followUp = new EnumMap<>(Market.class);

    MarketRequests(Executor workers, MarketFeed feed, WatchBook book, JSONObject state,
                   Supplier<String> view, Consumer process, Runnable publish) {
        this.workers = workers;
        this.feed = feed;
        this.book = book;
        this.state = state;
        this.view = view;
        this.process = process;
        this.publish = publish;
    }

    void sync(boolean running, boolean visible) {
        active = running;
        if (!visible) followUp.clear();
    }

    void refresh(Trigger trigger, MarketTime now) {
        for (Market market : Market.values()) request(market, trigger, now);
    }

    // 手动刷新只取当前页面，其他监控分组仍按原来的节奏轮询。
    private Set<String> codes(Market market, Trigger trigger, MarketTime now) {
        boolean poll = trigger == Trigger.POLL;
        String view = this.view.get();
        if (market == Market.CHINA) {
            if (poll && !now.open) return Collections.emptySet();
            return feed.chinaCodes(book, view, poll);
        }
        if (market == Market.US) {
            if (poll && "休市".equals(now.us)) return Collections.emptySet();
            return feed.usCodes(view);
        }
        boolean refresh = now.weekday || trigger == Trigger.ENTER || trigger == Trigger.MANUAL;
        return refresh && "global".equals(view) ? feed.global : Collections.emptySet();
    }

    private void request(Market market, Trigger trigger, MarketTime now) {
        if (!active) return;
        Set<String> wanted = codes(market, trigger, now);
        if (wanted.isEmpty()) return;
        Set<String> running = pending.get(market);
        if (running != null) {
            if (!running.containsAll(wanted)) followUp.put(market, trigger);
            return;
        }
        pending.put(market, wanted);
        workers.execute(() -> {
            JSONObject rows = feed.fetch(market, wanted, now);
            main.post(() -> received(market, rows, now));
        });
    }

    private void received(Market market, JSONObject rows, MarketTime now) {
        Set<String> requested = pending.remove(market);
        Trigger next = followUp.remove(market);
        if (!active) return;
        MarketTime end = new MarketTime();
        boolean stale = market == Market.CHINA ? !now.sameChinaSession(end)
                : market == Market.US ? !now.us.equals(end.us) : !now.date.equals(end.date);
        if (stale) {
            // 时段切换后丢弃旧响应，休市时只允许可见页面补一次行情。
            publish.run();
            boolean poll = view.get().isEmpty() || (market == Market.CHINA && end.open);
            request(market, poll ? Trigger.POLL : Trigger.ENTER, end);
            return;
        }
        try {
            if (market == Market.CHINA) rows = chinaSnapshot(rows, requested, end);
            else cache(market, rows, requested, end);
            if (market == Market.CHINA && rows.length() > 0) process.accept(rows, end, requested);
        } catch (JSONException e) {
            Log.w("ListenStock", "行情格式异常", e);
        }
        publish.run();
        // 请求期间可能又切换了页面，只补当前仍缺少的范围。
        if (next != null && !requested.containsAll(codes(market, next, end))) request(market, next, end);
    }

    // 缓存可以展示旧价，只有本轮时间有效、未倒退的行情才交给监控。
    private JSONObject chinaSnapshot(JSONObject rows, Set<String> requested, MarketTime now) throws JSONException {
        JSONObject saved = state.getJSONObject("quotes");
        JSONObject fresh = new JSONObject();
        long start = now.sessionStart == null ? 0 : now.cn.with(now.sessionStart).toInstant().toEpochMilli();
        long current = now.cn.toInstant().toEpochMilli();
        for (String code : requested) {
            JSONObject old = saved.optJSONObject(code);
            JSONObject q = rows.optJSONObject(code);
            long stamp = q == null ? 0 : q.optLong("timestamp");
            if (!QuoteTime.accept(stamp, current, old == null ? 0 : old.optLong("timestamp"))) {
                if (old != null) old.put("stale", true);
                continue;
            }
            boolean usable = !now.open || QuoteTime.fresh(stamp, current, start);
            if (usable) fresh.put(code, q);
            saved.put(code, q.put("stale", !usable));
        }
        if (requested.containsAll(feed.indices.keySet())) {
            boolean ok = feed.indices.keySet().stream().anyMatch(fresh::has);
            state.put("cnError", !ok);
            if (ok) state.put("cnTime", now.clock);
        }
        return fresh;
    }

    private void cache(Market market, JSONObject rows, Set<String> requested, MarketTime end) throws JSONException {
        if (market == Market.US) {
            if (requested.containsAll(feed.usCodes("sectors"))) {
                state.put("weighted", rows).put("usError", rows.length() == 0);
            } else {
                // 详情页只更新请求过的板块。成分全部失效时移除旧值。
                JSONObject saved = state.getJSONObject("weighted");
                for (String code : feed.sectors.keySet()) {
                    if (requested.containsAll(feed.usCodes(code))) saved.put(code, rows.opt(code));
                }
            }
            return;
        }
        JSONObject saved = state.getJSONObject("world");
        for (Iterator<String> it = rows.keys(); it.hasNext();) {
            String code = it.next();
            saved.put(code, rows.get(code));
        }
        if (rows.length() > 0) {
            state.put("globalDate", end.date).put("globalVersion", state.optInt("globalVersion") + 1);
        }
    }
}
