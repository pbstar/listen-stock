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
    final BackgroundMonitor background;
    private final MarketFeed feed;
    private final Monitor monitor;
    private final Runnable tick = this::poll;
    private final JSONObject state = new JSONObject();
    private Listener listener;
    private ListenService service;
    private Announcer announcer;
    private boolean started, sessionOpen, starting;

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
        background = new BackgroundMonitor(context);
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

    void setAutoMonitor(boolean enabled) {
        background.setEnabled(enabled);
        lifecycle(new MarketTime(), listener != null);
        publish();
    }

    void pauseToday() {
        MarketTime now = new MarketTime();
        background.pause(now.date);
        lifecycle(now, false);
    }

    void restoreSchedule(boolean opening) {
        MarketTime now = new MarketTime();
        background.invalidate();
        lifecycle(now, opening);
        publish();
    }

    String config() { return config.toString(); }

    String query(String type, String key) { return feed.query(type, key); }

    void attach(Listener page) {
        listener = page;
        floating.sync();
        MarketTime now = new MarketTime();
        calendar.refresh(now, workers, this::calendarUpdated);
        lifecycle(now, true);
        requestVisible(Trigger.RESUME);
        publish();
    }

    void detach(Listener page) {
        if (listener != page) return;
        listener = null;
        lifecycle(new MarketTime(), false);
    }

    void serviceChanged(ListenService owner) {
        service = owner;
        starting = false;
        MarketTime now = new MarketTime();
        lifecycle(now, false);
        if (owner != null && started && now.open) requests.refresh(Trigger.POLL, now);
        publish();
    }

    private void lifecycle(MarketTime now, boolean mayStart) {
        sessionOpen = now.open;
        boolean wanted = background.sync(book.hasMonitors(), now);
        if (mayStart && wanted && service == null && !starting) {
            starting = ListenService.start(context);
        }
        boolean running = wanted && service != null;
        if (started && (!sessionOpen || (!running && listener == null))) monitor.reset();
        started = listener != null || running;
        requests.sync(started, listener != null);
        boolean finishing = shouldDrain(now);
        background.keepAwake(running || (finishing && service != null));
        if (finishing) {
            drain();
        } else {
            if (!running && service != null) service.stopSelf();
            floating.monitoring(running);
            syncOutput();
        }
        schedule();
    }

    private boolean shouldDrain(MarketTime now) {
        if (announcer == null) return false;
        if (now.open && (!announcer.draining() || book.hasMonitors())) return false;
        return listener != null || (service != null && background.enabled() && !background.paused(now));
    }

    private void schedule() {
        main.removeCallbacks(tick);
        if (started) main.postDelayed(tick, 5_000L);
    }

    private void calendarUpdated() {
        lifecycle(new MarketTime(), listener != null);
        publish();
    }

    void setFloating(boolean enabled) {
        floating.setEnabled(enabled);
        syncOutput();
    }

    private void syncOutput() {
        headset.sync(book.voice());
        if (announcer != null && announcer.draining() && (!sessionOpen || !book.hasMonitors())) {
            stopIdleService();
            return;
        }
        if (!started || !sessionOpen || (!book.voice() && !floating.enabled()) || !book.hasMonitors()) {
            closeOutput();
            return;
        }
        if (announcer == null) announcer = new Announcer(context, this::publish, floating);
        announcer.cancelDrain();
        announcer.retain(book);
    }

    private void closeOutput() {
        if (announcer != null) announcer.close();
        announcer = null;
    }

    private void drain() {
        if (announcer == null) stopIdleService();
        else if (!announcer.draining()) announcer.drain(this::stopIdleService);
    }

    private void stopIdleService() {
        closeOutput();
        if (service != null) service.stopSelf();
        publish();
    }

    private String view() { return listener == null ? "" : listener.quoteView(); }

    private void poll() {
        MarketTime now = new MarketTime();
        calendar.refresh(now, workers, this::calendarUpdated);
        boolean changed = sessionOpen != now.open || (service != null && !background.allowed());
        if (changed) {
            lifecycle(now, listener != null);
        } else if (service != null && sessionOpen) background.keepAwake(true);
        requests.refresh(Trigger.POLL, now);
        if (changed || !now.cnSession.equals(state.optString("cnSession")) || !now.us.equals(state.optString("usSession"))) {
            publish();
        }
        if (!changed) schedule();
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
            MarketTime now = new MarketTime();
            if ("cancel".equals(action) && !book.hasMonitors()) {
                background.sync(false, now);
                drain();
            } else lifecycle(now, listener != null);
        } else if ("voice".equals(action)) syncOutput();
        if ("addStock".equals(action) && "mine".equals(view())) requestVisible(Trigger.ENTER);
        publish();
        return result;
    }

    private void process(JSONObject quotes, MarketTime now, Set<String> requested) throws JSONException {
        JSONArray messages = monitor.check(quotes, now, requested);
        if (messages.length() == 0) return;
        if (alerts.enabled()) ListenService.notifyAlerts(context, messages);
        if (announcer != null) announcer.accept(messages);
        if (book.hasMonitors()) return;
        background.sync(false, now);
        drain();
    }

    void publish() {
        if (listener == null) return;
        MarketTime now = new MarketTime();
        try {
            state.put("book", book.summary()).put("open", now.open).put("monitoring", book.hasMonitors())
                    .put("cnSession", now.cnSession).put("usSession", now.us)
                    .put("autoMonitor", background.enabled()).put("pausedToday", background.paused(now))
                    .put("notifications", alerts.enabled())
                    .put("floating", floating.enabled())
                    .put("speechStatus", announcer == null ? "" : announcer.status);
            listener.changed(state.toString());
        } catch (JSONException e) {
            Log.w("ListenStock", "状态同步失败", e);
        }
    }
}
