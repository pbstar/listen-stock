package com.pbstar.listenstock;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

// 同进程内页面与服务共用一条轮询链路。只有网络和解析在工作线程，状态变更串行回到主线程。
final class MarketEngine {
    interface Listener { void changed(String state); }
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    private final WatchBook book;
    private final MarketFeed feed;
    private final Monitor monitor = new Monitor();
    private final Runnable tick = this::poll;
    private final JSONObject state = new JSONObject();
    private Listener listener;
    private ListenService service;
    private Announcer announcer;
    private boolean cnBusy, usBusy, repeat;
    private boolean started;
    private String previousSession = "";

    MarketEngine(Context context) {
        this.context = context;
        book = new WatchBook(context);
        feed = new MarketFeed(context);
        try {
            state.put("book", book.data).put("catalog", feed.catalog)
                    .put("quotes", new JSONObject()).put("weighted", new JSONObject());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    void attach(Listener page) {
        listener = page;
        lifecycle();
        refresh();
        publish();
    }

    void detach(Listener page) {
        if (listener == page) listener = null;
        lifecycle();
    }

    void background(ListenService owner) {
        service = owner;
        lifecycle();
        publish();
    }

    private void lifecycle() {
        boolean run = listener != null || service != null;
        if (run == started) return;
        started = run;
        if (run) {
            syncVoice();
            main.postDelayed(tick, 5000);
        } else {
            main.removeCallbacks(tick);
            monitor.reset();
            syncVoice();
        }
    }

    private void syncVoice() {
        if (!started || !book.voice().optBoolean("enabled")) {
            if (announcer != null) announcer.close();
            announcer = null;
        } else if (announcer == null) {
            announcer = new Announcer(context, this::publish);
        } else {
            announcer.reset();
        }
    }

    private void poll() {
        MarketTime now = new MarketTime();
        if (now.open) request(false, now);
        if (listener != null && (!"休市".equals(now.us) || !"休市".equals(previousSession))) request(true, now);
        if (!now.cnSession.equals(state.optString("cnSession")) || !previousSession.equals(now.us)) publish();
        previousSession = now.us;
        main.postDelayed(tick, 5000);
    }

    void refresh() {
        MarketTime now = new MarketTime();
        request(false, now);
        request(true, now);
        main.removeCallbacks(tick);
        main.postDelayed(tick, 5000);
    }

    void change(String action, String json) throws JSONException {
        Set<String> before = book.codes();
        book.change(action, json);
        if ("voice".equals(action)) syncVoice();
        if ("stocks".equals(action)) {
            monitor.retain(book.stocks());
            if (!before.containsAll(book.codes())) {
                if (cnBusy) repeat = true;
                else request(false, new MarketTime());
            }
        }
        publish();
    }

    private void request(boolean us, MarketTime now) {
        if (!started || (us ? usBusy : cnBusy)) return;
        if (us) usBusy = true;
        else cnBusy = true;
        Set<String> codes = new LinkedHashSet<>(feed.china);
        codes.addAll(book.codes());
        workers.execute(() -> {
            try {
                JSONObject rows = feed.fetch(us, codes, now);
                main.post(() -> received(us, rows, now));
            } catch (IOException | JSONException | RuntimeException e) {
                main.post(() -> received(us, new JSONObject(), now));
            }
        });
    }

    private void received(boolean us, JSONObject rows, MarketTime now) {
        if (us) usBusy = false;
        else cnBusy = false;
        if (!started) return;
        MarketTime receivedAt = new MarketTime();
        String key = us ? "us" : "cn";
        try {
            state.put(key + "Error", rows.length() == 0);
            if (rows.length() > 0) {
                state.put(us ? "weighted" : "quotes", rows).put(key + "Time", receivedAt.clock);
                if (!us) process(rows, now);
            }
        } catch (JSONException e) {
            Log.w("ListenStock", "行情格式异常", e);
        }
        if (!us && repeat) {
            repeat = false;
            request(false, new MarketTime());
        }
        publish();
    }

    private void process(JSONObject quotes, MarketTime now) throws JSONException {
        JSONArray messages = monitor.check(book, quotes, now);
        if (messages.length() > 0 && service != null) service.notifyAlerts(messages);
        if (announcer != null) announcer.accept(book, feed.catalog, quotes, messages, now);
    }

    void publish() {
        if (listener == null) return;
        MarketTime now = new MarketTime();
        try {
            state.put("open", now.open).put("cnSession", now.cnSession)
                    .put("usSession", now.us).put("date", now.date)
                    .put("speechStatus", announcer == null ? "" : announcer.status);
            listener.changed(state.toString());
        } catch (JSONException e) {
            Log.w("ListenStock", "状态同步失败", e);
        }
    }
}
