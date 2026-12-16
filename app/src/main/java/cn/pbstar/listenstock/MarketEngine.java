package cn.pbstar.listenstock;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import cn.pbstar.listenstock.MarketRequests.Trigger;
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

    private final MarketRequests requests;
    private final JSONObject config = new JSONObject();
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
        requests = new MarketRequests(workers, feed, book, state, this::view, this::process, this::publish);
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
        lifecycle();
    }

    void background(ListenService owner) {
        service = owner;
        lifecycle();
        publish();
    }

    private void lifecycle() {
        MarketTime now = new MarketTime();
        syncScreenOff(now);
        boolean run = listener != null || (service != null && needsBackground());
        if (started && !run) monitor.reset();
        started = run;
        requests.sync(run, listener != null);
        syncOutput();
        schedule(now);
    }

    private void schedule(MarketTime now) {
        main.removeCallbacks(tick);
        if (!started) return;
        // 前台仍需跟进海外市场。后台休市时降低唤醒频率，临近开盘对齐下一场。
        long delay = listener != null || now.open ? 5_000L
                : Math.min(60_000L, Math.max(1, now.nextOpening() - now.cn.toInstant().toEpochMilli()));
        main.postDelayed(tick, delay);
    }

    private void calendarUpdated() {
        floating.syncWindow();
        if (started) {
            MarketTime now = new MarketTime();
            syncScreenOff(now);
            schedule(now);
        }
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
        requests.refresh(Trigger.POLL, now);
        if (!now.cnSession.equals(state.optString("cnSession")) || !now.us.equals(state.optString("usSession"))) {
            publish();
        }
        schedule(now);
    }

    void viewChanged() { requestVisible(Trigger.ENTER); }
    void refresh() { requestVisible(Trigger.MANUAL); }

    private void requestVisible(Trigger trigger) {
        if (listener == null) return;
        requests.refresh(trigger, new MarketTime());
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
