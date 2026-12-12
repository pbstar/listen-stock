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
    private final Deque<JSONObject> alerts = new ArrayDeque<>();
    private JSONObject playing;
    private long sequence;
    private String current;
    private boolean initialized;
    String status = "";

    Announcer(Context context, Runnable update) {
        this.update = update;
        audio = context.getSystemService(AudioManager.class);
        audio.registerAudioDeviceCallback(this, null);
        speech = new SpeechOutput(context, this);
    }

    void accept(JSONArray messages) {
        if (!status.isEmpty()) return;
        for (int i = 0; i < messages.length(); i++) alerts.add(messages.optJSONObject(i));
        next();
    }

    // 关闭某一类监控时，只撤掉这一类待播和正在播报的提醒。
    void retain(WatchBook book) {
        alerts.removeIf(message -> !book.allows(message));
        if (playing != null && !book.allows(playing)) {
            stopCurrent();
            next();
        }
    }

    @Override public void initialized() {
        initialized = true;
        next();
    }

    private void next() {
        if (!initialized || current != null || alerts.isEmpty()) return;
        playing = alerts.remove();
        current = String.valueOf(++sequence);
        String text = playing.optString("name") + "，" + playing.optString("body");
        speech.speak(current, text, System.currentTimeMillis());
    }

    @Override public void result(String id, String outcome) {
        if (!id.equals(current)) return;
        current = null;
        playing = null;
        if ("done".equals(outcome)) next();
        else interrupted("播报暂停，请检查中文语音引擎或音频占用");
    }

    private void stopCurrent() {
        current = null;
        playing = null;
        speech.stop();
    }

    @Override public void interrupted(String reason) {
        alerts.clear();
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
        stopCurrent();
        audio.unregisterAudioDeviceCallback(this);
        speech.close();
    }
}
