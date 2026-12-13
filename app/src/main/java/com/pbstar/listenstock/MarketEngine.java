package com.pbstar.listenstock;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

// 页面与服务共用 A 股行情，美股对照只供前台页面使用。网络和解析在工作线程，状态在主线程更新。
final class MarketEngine {
    interface Listener {
        boolean needsUsQuotes();
        void changed(String state);
    }
    private static final int INTERVAL_MS = 5000;
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    private final WatchBook book;
    private final MarketFeed feed;
    private final Monitor monitor;
    private final Runnable tick = this::poll;
    private final Runnable usTick = () -> pollUs(false);
    private final JSONObject state = new JSONObject();
    private Listener listener;
    private ListenService service;
    private Announcer announcer;
    private boolean cnBusy, usBusy, repeat;
    private boolean started;
    private String previousUsSession = "休市";

    MarketEngine(Context context) {
        this.context = context;
        book = new WatchBook(context);
        feed = new MarketFeed(context);
        monitor = new Monitor(feed, book);
        try {
            state.put("catalog", feed.catalog).put("thresholds", RapidMoves.thresholds())
                    .put("intervals", new JSONArray(WatchBook.INTERVALS))
                    .put("quotes", new JSONObject()).put("weighted", new JSONObject());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    boolean needsBackground() { return book.needsBackground(); }

    // 只供可见页面按需查询，全球代码不进入中美轮询、监控或播报。
    String global(String code) throws IOException, JSONException {
        MarketTime now = new MarketTime();
        if (code.isEmpty()) {
            JSONObject rows = MarketApi.quotes(feed.global, false, now);
            if (rows.length() == 0) return null;
            return new JSONObject().put("rows", rows).put("date", now.date)
                    .put("time", new MarketTime().clock).toString();
        }
        if (!code.startsWith("hf_") || !feed.global.contains(code)) return null;
        return MarketApi.previousChange(code, now.date);
    }

    void attach(Listener page) {
        listener = page;
        lifecycle();
        refresh();
        publish();
    }

    void detach(Listener page) {
        if (listener != page) return;
        listener = null;
        main.removeCallbacks(usTick);
        lifecycle();
    }

    void background(ListenService owner) {
        service = owner;
        lifecycle();
        publish();
    }

    private void lifecycle() {
        boolean run = listener != null || (service != null && needsBackground());
        if (run == started) return;
        started = run;
        syncVoice();
        if (run) main.postDelayed(tick, INTERVAL_MS);
        else {
            main.removeCallbacks(tick);
            repeat = false;
            monitor.reset();
        }
    }

    private void syncVoice() {
        if (!started || !book.voice() || !needsBackground()) {
            if (announcer != null) announcer.close();
            announcer = null;
        } else if (announcer == null) {
            announcer = new Announcer(context, this::publish);
        } else {
            announcer.retain(book);
        }
    }

    private void poll() {
        MarketTime now = new MarketTime();
        if (now.open) request(false, now);
        if (listener != null && !now.cnSession.equals(state.optString("cnSession"))) publish();
        main.postDelayed(tick, INTERVAL_MS);
    }

    // 切换板块只调整美股请求，避免推迟 A 股监控和播报。
    void updateUsPolling() {
        main.removeCallbacks(usTick);
        pollUs(true);
    }

    private boolean usVisible() {
        return listener != null && listener.needsUsQuotes();
    }

    private void pollUs(boolean force) {
        if (!usVisible()) return;
        MarketTime now = new MarketTime();
        boolean changed = !now.us.equals(previousUsSession);
        if (force || changed || !"休市".equals(now.us)) request(true, now);
        if (changed) publish();
        previousUsSession = now.us;
        main.postDelayed(usTick, INTERVAL_MS);
    }

    private void refreshChina() {
        if (cnBusy) repeat = true;
        else request(false, new MarketTime());
    }

    void refresh() {
        // 回到前台时，进行中的后台请求可能只包含一个分组。
        refreshChina();
        updateUsPolling();
        main.removeCallbacks(tick);
        main.postDelayed(tick, INTERVAL_MS);
    }

    String change(String action, String json) throws JSONException {
        boolean stocks = "stocks".equals(action);
        Set<String> before = stocks ? book.codes() : null;
        String result = book.change(action, json);
        boolean rulesChanged = stocks || "monitor".equals(action);
        if (rulesChanged) monitor.retain();
        if (rulesChanged || "voice".equals(action)) syncVoice();
        if (stocks && !before.containsAll(book.codes())) refreshChina();
        publish();
        return result;
    }

    private void request(boolean us, MarketTime now) {
        if (!started || (us ? usBusy : cnBusy)) return;
        boolean foreground = listener != null;
        Set<String> codes = us ? feed.america : feed.chinaCodes(book, foreground);
        if (codes.isEmpty()) return;
        if (us) usBusy = true;
        else cnBusy = true;
        workers.execute(() -> {
            try {
                JSONObject rows = feed.fetch(us, codes, now);
                main.post(() -> received(us, rows, now, foreground));
            } catch (IOException | JSONException | RuntimeException e) {
                main.post(() -> received(us, new JSONObject(), now, foreground));
            }
        });
    }

    private void received(boolean us, JSONObject rows, MarketTime now, boolean foreground) {
        if (us) usBusy = false;
        else cnBusy = false;
        if (!started || (us && !usVisible())) return;
        MarketTime receivedAt = new MarketTime();
        // 扩展时段和休市取价不同，跨时段返回的旧请求不能覆盖收盘行情。
        if (us && !now.us.equals(receivedAt.us)) {
            updateUsPolling();
            return;
        }
        String key = us ? "us" : "cn";
        try {
            // 后台按组取行情，只供监控使用，不能用残缺的快照覆盖前台列表。
            if (foreground) {
                state.put(key + "Error", rows.length() == 0);
                if (rows.length() > 0) state.put(us ? "weighted" : "quotes", rows).put(key + "Time", receivedAt.clock);
            }
            if (!us && rows.length() > 0) process(rows, now);
        } catch (JSONException e) {
            Log.w("ListenStock", "行情格式异常", e);
        }
        if (!us && repeat) {
            repeat = false;
            if (listener != null || receivedAt.open) request(false, receivedAt);
        }
        publish();
    }

    private void process(JSONObject quotes, MarketTime now) throws JSONException {
        JSONArray messages = monitor.check(quotes, now);
        if (messages.length() == 0) return;
        ListenService.notifyAlerts(context, messages);
        if (announcer != null) announcer.accept(messages);
    }

    void publish() {
        if (listener == null) return;
        MarketTime now = new MarketTime();
        try {
            state.put("book", book.summary()).put("open", now.open)
                    .put("cnSession", now.cnSession).put("usSession", now.us)
                    .put("speechStatus", announcer == null ? "" : announcer.status);
            listener.changed(state.toString());
        } catch (JSONException e) {
            Log.w("ListenStock", "状态同步失败", e);
        }
    }
}
