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
import java.util.function.Predicate;
import org.json.JSONArray;
import org.json.JSONObject;

final class Announcer extends AudioDeviceCallback implements SpeechOutput.Events {
    private static final int TOP_MOVES = 3;
    private static final long DRAIN_TIMEOUT_MS = 60_000L;
    private final AudioManager audio;
    private final Context context;
    private final FloatingAlert floating;
    private final Runnable silentDone = this::completed;
    private SpeechOutput speech;
    private String sentence;
    private boolean voice;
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

    Announcer(Context context, Runnable update, FloatingAlert floating) {
        this.context = context;
        this.floating = floating;
        this.update = update;
        audio = context.getSystemService(AudioManager.class);
    }

    private void setVoice(boolean enabled) {
        if (voice == enabled) return;
        voice = enabled;
        paused = false;
        setStatus("");
        if (enabled) {
            if (!playing.isEmpty()) {
                for (int i = playing.size() - 1; i >= 0; i--) queue.addFirst(playing.get(i));
                stopCurrent();
                lastReportRound = 0;
            }
            audio.registerAudioDeviceCallback(this, main);
            speech = new SpeechOutput(context, this, audio);
        } else {
            closeSpeech();
            if (!playing.isEmpty()) silent();
        }
    }

    void accept(JSONArray messages) {
        if (paused && !floating.enabled()) return;
        floating.incoming();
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

    // 最后一个闹钟已移除，等本轮播完再停服务。通话或引擎持续不可用时避免无限等待。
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
        setVoice(book.voice());
        Predicate<Line> disabled = line -> !book.allows(line.message, line.item.optString("code"));
        queue.removeIf(disabled);
        if (playing.stream().anyMatch(disabled)) stopCurrent();
        next();
    }

    @Override public void next() {
        if (!playing.isEmpty()) return;
        if (speech == null && !floating.enabled()) queue.clear();
        long now = System.currentTimeMillis();
        queue.removeIf(line -> line.expired(now));
        if (queue.isEmpty()) {
            if (!paused) setStatus("");
            floating.finish();
            if (draining()) drained.run();
            return;
        }
        if (speech != null && !speech.prepare()) {
            floating.finish();
            return;
        }
        if (!paused) setStatus("");
        // 价格闹钟排在待播队列前面，不打断当前句，同类闹钟保持先后顺序。
        Line first = queue.stream().filter(line -> "alarm".equals(line.message.optString("type")))
                .findFirst().orElse(queue.getFirst());
        queue.remove(first);
        playing = take(first);
        sentence = text(playing);
        if (speech == null) silent();
        else speech.speak(sentence);
    }

    private void silent() {
        long duration = Math.max(2400L, sentence.length() * 200L);
        floating.start(sentence, duration);
        main.removeCallbacks(silentDone);
        main.postDelayed(silentDone, duration);
    }

    @Override public void started() {
        floating.start(sentence, Math.max(1500L, sentence.length() * 165L));
    }

    @Override public void progress(int offset) { floating.progress(offset); }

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
        floating.finish();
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
        main.removeCallbacks(silentDone);
        if (speech != null) speech.stop();
        floating.finish();
    }

    private void closeSpeech() {
        if (speech == null) return;
        audio.unregisterAudioDeviceCallback(this);
        speech.close();
        speech = null;
    }

    private void interrupted(String reason) {
        paused = true;
        closeSpeech();
        setStatus(reason + "，重新开启语音可恢复");
        if (floating.enabled() && !playing.isEmpty()) silent();
        else {
            stopCurrent();
            next();
        }
    }

    @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
        if (speech == null) return;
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
        stopCurrent();
        closeSpeech();
    }
}
