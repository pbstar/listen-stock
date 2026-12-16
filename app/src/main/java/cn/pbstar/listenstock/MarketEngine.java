package cn.pbstar.listenstock;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import cn.pbstar.listenstock.MarketFeed.Market;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

// 页面与服务共用 A 股行情，美股对照和全球行情只供前台页面使用。
final class MarketEngine {
    interface Listener {
        String quoteView();
        void changed(String state);
    }
    private enum Trigger { POLL, ENTER, RESUME, MANUAL }

    // 快速涨跌基准允许偏差 5 秒，大单监控在相邻报价超过 10 秒时重置。
    private static final int INTERVAL_MS = 5000;
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService workers = Executors.newFixedThreadPool(3);
    final AlertNotifications alerts;
    final FloatingAlert floating;
    private final WatchBook book;
    private final HeadsetMonitor headset;
    private final TradingCalendar calendar;
    private final ScreenOffMonitor screenOff;
    private final MarketFeed feed;
    private final Monitor monitor;
    private final Runnable tick = this::poll;
    private final EnumMap<Market, Set<String>> pending = new EnumMap<>(Market.class);
    private final EnumMap<Market, Trigger> followUp = new EnumMap<>(Market.class);
    private final JSONObject config = new JSONObject();
    private final JSONObject state = new JSONObject();
    private Listener listener;
    private ListenService service;
    private Announcer announcer;
    private boolean started;

    MarketEngine(Context context) {
        this.context = context;
        alerts = new AlertNotifications(context);
        floating = new FloatingAlert(context);
        book = new WatchBook(context);
        headset = new HeadsetMonitor(context, () -> {
            book.disableVoice();
            syncOutput();
            publish();
        });
        headset.sync(book.voice());
        calendar = new TradingCalendar(context);
        screenOff = new ScreenOffMonitor(context);
        feed = new MarketFeed(context);
        monitor = new Monitor(feed, book);
        initializeState();
    }

    private void initializeState() {
        try {
            JSONObject groups = new JSONObject();
            for (String key : WatchBook.GROUPS) groups.put(key, AlertText.group(key));
            config.put("groups", groups).put("catalog", feed.catalog).put("thresholds", RapidMoves.thresholds())
                    .put("intervals", new JSONArray(WatchBook.INTERVALS));
            state.put("quotes", new JSONObject()).put("weighted", new JSONObject()).put("world", new JSONObject());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    boolean needsBackground() { return book.needsBackground() || (announcer != null && announcer.draining()); }

    boolean screenOffAllowed() { return screenOff.allowed(); }

    boolean screenOff(boolean enabled) {
        screenOff.setEnabled(enabled);
        syncScreenOff(new MarketTime());
        publish();
        return screenOff.enabled();
    }

    private void syncScreenOff(MarketTime now) {
        screenOff.sync(service != null && book.needsBackground(), now);
    }

    void resumePolling() {
        if (service == null || !screenOff.enabled() || !needsBackground()) return;
        main.removeCallbacks(tick);
        poll();
    }

    String config() { return config.toString(); }

    String query(String type, String key) { return feed.query(type, key); }

    void attach(Listener page) {
        listener = page;
        floating.sync();
        calendar.refresh(new MarketTime(), workers, this::calendarUpdated);
        lifecycle();
        requestVisible(Trigger.RESUME);
        publish();
    }

    void detach(Listener page) {
        if (listener != page) return;
        listener = null;
        followUp.clear();
        lifecycle();
    }

    void background(ListenService owner) {
        service = owner;
        lifecycle();
        publish();
    }

    private void lifecycle() {
        syncScreenOff(new MarketTime());
        boolean run = listener != null || (service != null && needsBackground());
        boolean changed = run != started;
        started = run;
        syncOutput();
        if (!changed) return;
        if (run) main.postDelayed(tick, INTERVAL_MS);
        else {
            main.removeCallbacks(tick);
            followUp.clear();
            monitor.reset();
        }
    }

    private void calendarUpdated() {
        floating.syncWindow();
        if (started) syncScreenOff(new MarketTime());
        publish();
    }

    void setFloating(boolean enabled) {
        floating.setEnabled(enabled);
        syncOutput();
    }

    private void syncOutput() {
        headset.sync(book.voice());
        if (!started || (!book.voice() && !floating.enabled()) || !needsBackground()) {
            if (announcer != null) announcer.close();
            announcer = null;
            if (service != null && !book.needsBackground()) service.stopSelf();
            return;
        }
        if (announcer == null) announcer = new Announcer(context, this::publish, floating);
        if (book.needsBackground()) announcer.cancelDrain();
        announcer.retain(book);
    }

    private void stopIdleService() {
        if (book.needsBackground()) return;
        if (announcer != null) announcer.close();
        announcer = null;
        if (service != null) service.stopSelf();
        publish();
    }

    private String view() { return listener == null ? "" : listener.quoteView(); }

    private void poll() {
        MarketTime now = new MarketTime();
        calendar.refresh(now, workers, this::calendarUpdated);
        syncScreenOff(now);
        for (Market market : Market.values()) request(market, Trigger.POLL, now);
        if (!now.cnSession.equals(state.optString("cnSession")) || !now.us.equals(state.optString("usSession"))) {
            publish();
        }
        main.postDelayed(tick, INTERVAL_MS);
    }

    void viewChanged() { requestVisible(Trigger.ENTER); }
    void refresh() { requestVisible(Trigger.MANUAL); }

    private void requestVisible(Trigger trigger) {
        if (listener == null) return;
        MarketTime now = new MarketTime();
        for (Market market : Market.values()) request(market, trigger, now);
    }

    // 手动刷新只取当前页面，其他监控分组仍按原来的节奏轮询。
    private Set<String> codes(Market market, Trigger trigger, MarketTime now) {
        boolean poll = trigger == Trigger.POLL;
        String view = view();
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

    String change(String action, String json) throws JSONException {
        boolean stocks = "addStock".equals(action) || "removeStock".equals(action) || "moveStock".equals(action);
        String result = book.change(action, json);
        boolean rulesChanged = stocks || "monitor".equals(action) || "alarm".equals(action) || "cancel".equals(action);
        if (rulesChanged) {
            monitor.retain();
            syncScreenOff(new MarketTime());
        }
        if ("cancel".equals(action) && !book.needsBackground() && announcer != null) {
            announcer.drain(this::stopIdleService);
        } else if (rulesChanged || "voice".equals(action)) syncOutput();
        if ("addStock".equals(action) && "mine".equals(view())) requestVisible(Trigger.ENTER);
        publish();
        return result;
    }

    private void request(Market market, Trigger trigger, MarketTime now) {
        if (!started) return;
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
        if (!started) return;
        MarketTime end = new MarketTime();
        boolean stale = market == Market.CHINA ? !now.sameChinaSession(end)
                : market == Market.US ? !now.us.equals(end.us) : !now.date.equals(end.date);
        if (stale) {
            // 时段切换后丢弃旧响应，休市时只允许可见页面补一次行情。
            publish();
            boolean poll = listener == null || (market == Market.CHINA && end.open);
            request(market, poll ? Trigger.POLL : Trigger.ENTER, end);
            return;
        }
        try {
            cache(market, rows, requested, end);
            if (market == Market.CHINA && rows.length() > 0) process(rows, end, requested);
        } catch (JSONException e) {
            Log.w("ListenStock", "行情格式异常", e);
        }
        publish();
        // 请求期间可能又切换了页面，只补当前仍缺少的范围。
        if (next != null && !requested.containsAll(codes(market, next, end))) request(market, next, end);
    }

    // 列表保留上一次成功报价，监控只能使用本轮返回的原始数据。
    private void cache(Market market, JSONObject rows, Set<String> requested, MarketTime end) throws JSONException {
        String key = market == Market.CHINA ? "quotes" : market == Market.US ? "weighted" : "world";
        JSONObject saved = state.getJSONObject(key);
        for (Iterator<String> it = rows.keys(); it.hasNext();) {
            String code = it.next();
            saved.put(code, rows.get(code));
        }
        if (market == Market.GLOBAL) {
            if (rows.length() > 0) {
                state.put("globalDate", end.date).put("globalVersion", state.optInt("globalVersion") + 1);
            }
            return;
        }
        boolean us = market == Market.US;
        Set<String> group = us ? feed.usCodes("sectors") : feed.indices.keySet();
        if (!requested.containsAll(group)) return;
        boolean ok = us ? rows.length() > 0 : group.stream().anyMatch(rows::has);
        state.put(us ? "usError" : "cnError", !ok);
        if (!us && ok) state.put("cnTime", end.clock);
    }

    private void process(JSONObject quotes, MarketTime now, Set<String> requested) throws JSONException {
        JSONArray messages = monitor.check(quotes, now, requested);
        if (messages.length() == 0) return;
        if (alerts.enabled()) ListenService.notifyAlerts(context, messages);
        if (announcer != null) announcer.accept(messages);
        if (book.needsBackground()) return;
        syncScreenOff(now);
        if (announcer == null) stopIdleService();
        else announcer.drain(this::stopIdleService);
    }

    void publish() {
        if (listener == null) return;
        MarketTime now = new MarketTime();
        try {
            state.put("book", book.summary()).put("open", now.open).put("monitoring", book.needsBackground())
                    .put("cnSession", now.cnSession).put("usSession", now.us)
                    .put("screenOff", screenOff.enabled()).put("notifications", alerts.enabled())
                    .put("floating", floating.enabled())
                    .put("speechStatus", announcer == null ? "" : announcer.status);
            listener.changed(state.toString());
        } catch (JSONException e) {
            Log.w("ListenStock", "状态同步失败", e);
        }
    }
}
