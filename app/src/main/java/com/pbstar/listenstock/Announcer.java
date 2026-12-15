package com.pbstar.listenstock;

import android.content.Context;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;

final class Announcer extends AudioDeviceCallback implements SpeechOutput.Events {
    private static final int TOP_MOVES = 3;
    private static final long DRAIN_TIMEOUT_MS = 60_000L;
    private final AudioManager audio;
    private final SpeechOutput speech;
    private final Runnable update;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Runnable drained;
    private final Deque<Line> queue = new ArrayDeque<>();
    private List<Line> playing = Collections.emptyList();
    private int round;
    private int lastReportRound;
    private String lastReportGroup;
    private boolean paused;
    String status = "";

    private static final class Line {
        final JSONObject message, item;
        final int round;
        final double move;

        Line(JSONObject message, JSONObject item, int round) {
            this.message = message;
            this.item = item;
            this.round = round;
            move = message.optDouble("move", 0);
        }

        boolean expired(long now) {
            String type = message.optString("type");
            if ("alarm".equals(type)) return false;
            long lifetime = "timed".equals(type) ? 60_000L : 30_000L;
            return now - message.optLong("time") > lifetime;
        }

        boolean allowed(WatchBook book) {
            return book.allows(message, item.optString("code"));
        }

        boolean supersededBy(Line other) {
            String type = message.optString("type");
            if (!type.equals(other.message.optString("type"))) return false;
            if (!item.optString("code").equals(other.item.optString("code"))) return false;
            return "large".equals(type) || "lock".equals(type) || sameMove(other);
        }

        boolean sameMove(Line other) {
            return move * other.move > 0
                    && message.optString("group").equals(other.message.optString("group"));
        }
    }

    Announcer(Context context, Runnable update, Consumer<Boolean> playback) {
        this.update = update;
        audio = context.getSystemService(AudioManager.class);
        audio.registerAudioDeviceCallback(this, null);
        speech = new SpeechOutput(context, this, playback);
    }

    void accept(JSONArray messages) {
        if (paused) return;
        round++;
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message.has("items")) enqueueReport(message);
            else enqueueAlert(message);
        }
        next();
    }

    boolean draining() { return drained != null; }

    void cancelDrain() {
        if (drained != null) main.removeCallbacks(drained);
        drained = null;
    }

    // 最后一个闹钟已移除，等语音播完再停服务。焦点或引擎持续不可用时避免无限等待。
    void drain(Runnable done) {
        cancelDrain();
        drained = done;
        if (queue.isEmpty() && playing.isEmpty()) done.run();
        else main.postDelayed(done, DRAIN_TIMEOUT_MS);
    }

    private void enqueueAlert(JSONObject message) {
        Line latest = new Line(message, message, round);
        queue.removeIf(line -> line.supersededBy(latest));
        queue.addLast(latest);
    }

    private void enqueueReport(JSONObject message) {
        // 每期排名和标的都可能变化，整组替换尚未播出的旧快照。
        String group = message.optString("group");
        queue.removeIf(line -> line.message.has("items") && group.equals(line.message.optString("group")));
        JSONArray items = message.optJSONArray("items");
        for (int i = 0; i < items.length(); i++) {
            queue.addLast(new Line(message, items.optJSONObject(i), round));
        }
    }

    // 关闭某一类监控时，只撤掉这一类待播和正在播报的提醒。
    void retain(WatchBook book) {
        queue.removeIf(line -> !line.allowed(book));
        if (playing.stream().anyMatch(line -> !line.allowed(book))) {
            stopCurrent();
        }
        next();
    }

    @Override public void next() {
        if (paused || !playing.isEmpty()) return;
        long now = System.currentTimeMillis();
        queue.removeIf(line -> line.expired(now));
        if (queue.isEmpty()) {
            speech.releaseFocus();
            setStatus("");
            if (draining()) drained.run();
            return;
        }
        if (!speech.prepare()) return;
        setStatus("");
        playing = take(queue.removeFirst());
        speech.speak(text(playing));
    }

    // 等到出队再合并，关闭监控或移除自选后，数量和排名仍与待播标的一致。
    private List<Line> take(Line first) {
        if (first.move == 0) return Collections.singletonList(first);
        List<Line> group = new ArrayList<>();
        group.add(first);
        for (Line line : queue) {
            if (first.sameMove(line)) group.add(line);
        }
        if (group.size() == 1) return group;
        queue.removeIf(first::sameMove);
        group.sort(Comparator.comparingDouble(line -> -Math.abs(line.move)));
        return group;
    }

    private String text(List<Line> lines) {
        Line first = lines.get(0);
        if (first.message.has("items")) return reportText(first);
        if (lines.size() == 1) return first.item.optString("name") + "，" + first.item.optString("body");
        String group = first.message.optString("group");
        String unit = "indices".equals(group) ? "个大盘指数" : "sectors".equals(group) ? "个板块" : "只自选标的";
        StringBuilder text = new StringBuilder().append(lines.size()).append(unit)
                .append(AlertText.direction(first.move)).append("，其中");
        for (int i = 0; i < Math.min(lines.size(), TOP_MOVES); i++) {
            Line line = lines.get(i);
            if (i > 0) text.append("，");
            text.append(line.item.optString("name")).append(AlertText.daily(line.message.optDouble("pct")));
        }
        return text.toString();
    }

    private String reportText(Line line) {
        String group = line.message.optString("group");
        boolean opening = line.round != lastReportRound;
        String prefix = opening ? AlertText.opening(line.message.optLong("time")) : "";
        if (opening || !group.equals(lastReportGroup)) prefix += AlertText.group(group) + "。";
        lastReportRound = line.round;
        lastReportGroup = group;
        return prefix + line.item.optString("name") + line.item.optString("body");
    }

    @Override public void completed() {
        playing = Collections.emptyList();
        if (draining() && !queue.isEmpty()) drain(drained);
        next();
    }

    private void setStatus(String value) {
        if (status.equals(value)) return;
        status = value;
        update.run();
    }

    @Override public void retry(String reason) {
        setStatus(reason + "，将自动重试");
        // 中断时同标的可能已有更新，不能让旧内容覆盖新行情。
        for (int i = playing.size() - 1; i >= 0; i--) {
            Line line = playing.get(i);
            if (line.message.has("items") && queue.stream().anyMatch(other ->
                    other.round > line.round && other.message.has("items")
                    && other.message.optString("group").equals(line.message.optString("group")))) continue;
            if (queue.stream().noneMatch(line::supersededBy)) queue.addFirst(line);
        }
        playing = Collections.emptyList();
        lastReportRound = 0;
    }

    private void stopCurrent() {
        playing = Collections.emptyList();
        speech.stop();
    }

    private void interrupted(String reason) {
        paused = true;
        queue.clear();
        stopCurrent();
        speech.close();
        setStatus(reason + "，重新开启语音可恢复");
        if (draining()) drained.run();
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
        cancelDrain();
        queue.clear();
        playing = Collections.emptyList();
        audio.unregisterAudioDeviceCallback(this);
        speech.close();
    }
}
