package com.pbstar.listenstock;

import android.content.Context;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Deque;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

final class Announcer extends AudioDeviceCallback implements SpeechOutput.Events {
    private final AudioManager audio;
    private final SpeechOutput speech;
    private final Runnable update;
    private final Deque<String> alerts = new ArrayDeque<>();
    private final Deque<String> reports = new ArrayDeque<>();
    private long lastReport = -1;
    private long sequence;
    private String current;
    private boolean reporting;
    private boolean initialized;
    String status = "";

    Announcer(Context context, Runnable update) {
        this.update = update;
        audio = context.getSystemService(AudioManager.class);
        audio.registerAudioDeviceCallback(this, null);
        speech = new SpeechOutput(context, this);
    }

    void accept(WatchBook book, JSONObject market, JSONObject quotes, JSONArray messages, MarketTime now) {
        JSONObject voice = book.voice();
        if (!voice.optBoolean("enabled") || !status.isEmpty()) return;
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.optJSONObject(i);
            if (voice.optBoolean(message.optString("type"))) {
                alerts.add(message.optString("name") + "，" + message.optString("body"));
            }
        }
        if (now.open && now.cn.toEpochSecond() / 60 != lastReport) {
            report(book, market, quotes, now);
        }
        if (!alerts.isEmpty() && reporting) stopCurrent();
        next();
    }

    private void report(WatchBook book, JSONObject market, JSONObject quotes, MarketTime now) {
        JSONObject voice = book.voice();
        reports.clear();
        if (voice.optBoolean("indices")) append(market.optJSONArray("indices"), quotes, now.date, false);
        if (voice.optBoolean("sectors")) append(leaders(market, quotes, now.date), quotes, now.date, true);
        if (voice.optBoolean("mine")) append(book.stocks(), quotes, now.date, false);
        if (!reports.isEmpty()) lastReport = now.cn.toEpochSecond() / 60;
    }

    private JSONArray leaders(JSONObject market, JSONObject quotes, String date) {
        JSONArray sectors = market.optJSONArray("sectors");
        List<JSONObject> rows = new ArrayList<>();
        for (int i = 0; i < sectors.length(); i++) {
            JSONObject item = sectors.optJSONObject(i);
            JSONObject q = quotes.optJSONObject(item.optString("cn"));
            if (q != null && q.optString("time").startsWith(date)) rows.add(item);
        }
        rows.sort((a, b) -> Double.compare(quotes.optJSONObject(b.optString("cn")).optDouble("pct"),
                quotes.optJSONObject(a.optString("cn")).optDouble("pct")));
        return new JSONArray(rows.subList(0, Math.min(rows.size(), 3)));
    }

    private void append(JSONArray list, JSONObject quotes, String date, boolean sector) {
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            JSONObject q = quotes.optJSONObject(item.optString(sector ? "cn" : "code"));
            if (q == null || !q.optString("time").startsWith(date)) continue;
            String name = item.optString("alias");
            if (name.isEmpty()) name = item.optString("name", q.optString("name"));
            double pct = q.optDouble("pct");
            String move = pct == 0 ? "平盘" : (pct > 0 ? "涨" : "跌") + "百分之"
                    + String.format(Locale.ROOT, "%.2f", Math.abs(pct));
            reports.add(name + "，" + (sector ? "" : q.optString("price") + "，") + move);
        }
    }

    @Override public void initialized() {
        initialized = true;
        next();
    }

    private void next() {
        if (!initialized || current != null || (alerts.isEmpty() && reports.isEmpty())) return;
        reporting = alerts.isEmpty();
        current = String.valueOf(++sequence);
        speech.speak(current, reporting ? reports.remove() : alerts.remove(), System.currentTimeMillis());
    }

    @Override public void result(String id, String outcome) {
        if (!id.equals(current)) return;
        current = null;
        reporting = false;
        if ("done".equals(outcome)) next();
        else interrupted("播报暂停，请检查中文语音引擎或音频占用");
    }

    private void stopCurrent() {
        current = null;
        reporting = false;
        speech.stop();
    }

    void reset() {
        reports.clear();
        alerts.clear();
        status = "";
        lastReport = -1;
        stopCurrent();
    }

    @Override public void interrupted(String reason) {
        reset();
        status = reason + "，重新开启语音可恢复";
        update.run();
    }

    @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
        for (AudioDeviceInfo device : removed) {
            int type = device.getType();
            if (device.isSink() && (type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                    || type == AudioDeviceInfo.TYPE_WIRED_HEADSET || type == AudioDeviceInfo.TYPE_USB_HEADSET
                    || type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || type == AudioDeviceInfo.TYPE_BLE_HEADSET)) {
                interrupted("耳机已断开");
                return;
            }
        }
    }

    void close() {
        reset();
        audio.unregisterAudioDeviceCallback(this);
        speech.close();
    }
}
