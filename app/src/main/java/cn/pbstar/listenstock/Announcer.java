package cn.pbstar.listenstock;

import android.content.Context;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import cn.pbstar.listenstock.AlertQueue.Line;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;
import org.json.JSONArray;

final class Announcer implements SpeechOutput.Events {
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
    private final AlertQueue queue = new AlertQueue();
    private List<Line> playing = Collections.emptyList();
    private int lastReportRound;
    private String lastReportGroup;
    private boolean displaying;
    String status = "";

    Announcer(Context context, Runnable update, FloatingAlert floating) {
        this.context = context;
        this.floating = floating;
        this.update = update;
        audio = context.getSystemService(AudioManager.class);
    }

    private void setVoice(boolean enabled) {
        if (voice == enabled) return;
        voice = enabled;
        setStatus("");
        if (enabled) {
            speech = new SpeechOutput(context, this, audio);
        } else {
            closeSpeech();
            if (!playing.isEmpty() && !displaying) silent();
        }
    }

    void accept(JSONArray messages) {
        floating.incoming();
        queue.add(messages);
        next();
    }

    boolean draining() { return drained != null; }

    void cancelDrain() {
        if (drained != null) main.removeCallbacks(drained);
        drained = null;
    }

    // 休市或最后一个闹钟移除时，等本轮播完再停服务。通话或引擎持续不可用时避免无限等待。
    void drain(Runnable done) {
        cancelDrain();
        drained = done;
        if (queue.isEmpty() && playing.isEmpty()) done.run();
        else main.postDelayed(done, DRAIN_TIMEOUT_MS);
    }

    // 关闭某一类监控时，只撤掉这一类待播和正在播报的提醒。
    void retain(WatchBook book) {
        setVoice(book.voice());
        Predicate<Line> disabled = line -> !book.allows(line.message, line.item.optString("code"));
        queue.removeIf(disabled);
        if ((displaying && !floating.enabled()) || playing.stream().anyMatch(disabled)) stopCurrent();
        next();
    }

    @Override public void next() {
        if (!playing.isEmpty()) return;
        if (speech == null && !floating.enabled()) queue.clear();
        long now = System.currentTimeMillis();
        queue.removeIf(line -> line.expired(now));
        if (queue.isEmpty()) {
            setStatus("");
            floating.finish();
            if (draining()) drained.run();
            return;
        }
        boolean ready = speech != null && speech.prepare();
        Playback output = Playback.choose(speech != null, ready, speech != null && speech.unavailable(),
                floating.canDisplay());
        if (output == Playback.WAIT) {
            floating.finish();
            return;
        }
        if (ready) setStatus("");
        playing = queue.take();
        sentence = text(playing);
        if (output == Playback.DISPLAY) silent();
        else speech.speak(sentence);
    }

    private void silent() {
        displaying = true;
        long duration = Math.max(2400L, sentence.length() * 200L);
        floating.start(sentence, duration);
        main.removeCallbacks(silentDone);
        main.postDelayed(silentDone, duration);
    }

    @Override public void started() {
        floating.start(sentence, Math.max(1500L, sentence.length() * 165L));
    }

    @Override public void progress(int offset) { floating.progress(offset); }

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
        displaying = false;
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
        if (!playing.isEmpty() && floating.canDisplay()) {
            silent();
            return;
        }
        queue.retry(playing);
        displaying = false;
        playing = Collections.emptyList();
        lastReportRound = 0;
        if (floating.canDisplay()) main.post(this::next);
    }

    private void stopCurrent() {
        displaying = false;
        playing = Collections.emptyList();
        main.removeCallbacks(silentDone);
        if (speech != null) speech.stop();
        floating.finish();
    }

    private void closeSpeech() {
        if (speech == null) return;
        speech.close();
        speech = null;
    }

    void close() {
        cancelDrain();
        main.removeCallbacksAndMessages(null);
        queue.clear();
        stopCurrent();
        closeSpeech();
    }
}
