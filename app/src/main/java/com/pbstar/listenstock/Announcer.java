package com.pbstar.listenstock;

import android.content.Context;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import java.util.ArrayDeque;
import java.util.Deque;
import org.json.JSONArray;
import org.json.JSONObject;

final class Announcer extends AudioDeviceCallback implements SpeechOutput.Events {
    private final AudioManager audio;
    private final SpeechOutput speech;
    private final Runnable update;
    private final Deque<Line> alerts = new ArrayDeque<>();
    private final Deque<Line> reports = new ArrayDeque<>();
    private Line playing;
    private boolean initialized;
    String status = "";

    private static final class Line {
        final JSONObject message, item;

        Line(JSONObject message, JSONObject item) {
            this.message = message;
            this.item = item;
        }

        boolean allowed(WatchBook book) {
            return book.allows(message, item.optString("code"));
        }
    }

    Announcer(Context context, Runnable update) {
        this.update = update;
        audio = context.getSystemService(AudioManager.class);
        audio.registerAudioDeviceCallback(this, null);
        speech = new SpeechOutput(context, this);
    }

    void accept(JSONArray messages) {
        if (!status.isEmpty()) return;
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.optJSONObject(i);
            JSONArray items = message.optJSONArray("items");
            if (items == null) {
                alerts.add(new Line(message, message));
                continue;
            }
            // 新一期到达时，上一期没读完的行情已经过时。
            String group = message.optString("group");
            reports.removeIf(line -> group.equals(line.message.optString("group")));
            for (int j = 0; j < items.length(); j++) reports.add(new Line(message, items.optJSONObject(j)));
        }
        next();
    }

    // 关闭某一类监控时，只撤掉这一类待播和正在播报的提醒。
    void retain(WatchBook book) {
        alerts.removeIf(line -> !line.allowed(book));
        reports.removeIf(line -> !line.allowed(book));
        if (playing != null && !playing.allowed(book)) {
            stopCurrent();
            next();
        }
    }

    @Override public void initialized() {
        initialized = true;
        next();
    }

    private void next() {
        if (!initialized || playing != null) return;
        // 逐只播报，价格闹钟和异动提醒可在两只之间优先插入。
        playing = alerts.isEmpty() ? reports.poll() : alerts.remove();
        if (playing != null) speech.speak(playing.item.optString("name") + "，" + playing.item.optString("body"));
    }

    @Override public void result(boolean success) {
        playing = null;
        if (success) next();
        else interrupted("播报暂停，请检查中文语音引擎或音频占用");
    }

    private void stopCurrent() {
        playing = null;
        speech.stop();
    }

    @Override public void interrupted(String reason) {
        alerts.clear();
        reports.clear();
        stopCurrent();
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
        alerts.clear();
        reports.clear();
        playing = null;
        audio.unregisterAudioDeviceCallback(this);
        speech.close();
    }
}
