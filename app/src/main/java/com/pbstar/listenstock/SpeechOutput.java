package com.pbstar.listenstock;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;
import java.util.Locale;
import java.util.function.Consumer;

final class SpeechOutput {
    interface Events {
        void next();
        void retry(String reason);
        void completed();
    }

    private static final int START_MS = 8_000;
    private static final AudioAttributes ATTRS = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
    private final Events events;
    private final Consumer<Boolean> playback;
    private final AudioManager audio;
    private final PowerManager.WakeLock wake;
    private final Runnable timeout = () -> recover("语音引擎超时");
    private TextToSpeech engine;
    private AudioFocusRequest focus;
    private boolean focused;
    private boolean ready;
    private boolean waiting;
    private boolean closed;
    private int generation;
    private int focusToken;
    private boolean ducking;
    private final Runnable afterDuck = this::resumeSpeech;
    private int failures;
    private String current;
    private long sequence;

    SpeechOutput(Context context, Events events, Consumer<Boolean> playback) {
        this.context = context;
        this.events = events;
        this.playback = playback;
        audio = context.getSystemService(AudioManager.class);
        wake = context.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ListenStock:Speech");
        wake.setReferenceCounted(false);
    }

    // 等引擎和焦点都可用后才出队，来电期间仍可合并、替换和淘汰待播内容。
    boolean prepare() {
        if (closed || waiting) return false;
        if (engine == null) {
            int token = ++generation;
            wake.acquire(START_MS + 1_000L);
            main.postDelayed(timeout, START_MS);
            engine = new TextToSpeech(context, status -> main.post(() -> initialize(token, status)));
        }
        if (!ready) return false;
        if (focus == null) requestFocus();
        return focused;
    }

    private void initialize(int token, int status) {
        if (closed || ready || token != generation) return;
        clearCurrent();
        if (status != TextToSpeech.SUCCESS
                || engine.setLanguage(Locale.SIMPLIFIED_CHINESE) < TextToSpeech.LANG_AVAILABLE) {
            recover("中文语音初始化失败");
            return;
        }
        engine.setAudioAttributes(ATTRS);
        engine.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { main.post(() -> started(id)); }
            @Override public void onDone(String id) { main.post(() -> finish(id, true)); }
            @Override public void onError(String id) { main.post(() -> finish(id, false)); }
            @Override public void onStop(String id, boolean interrupted) { main.post(() -> finish(id, false)); }
        });
        ready = true;
        events.next();
    }

    private void requestFocus() {
        // 丢弃已释放请求的迟到回调，避免打断下一轮。
        int token = ++focusToken;
        ducking = audio.isMusicActive();
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(ATTRS).setWillPauseWhenDucked(true).setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener(change -> {
                    if (focus != null && token == focusToken) changed(change);
                }, main).build();
        int result = audio.requestAudioFocus(focus);
        if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) gain();
        else {
            events.retry("等待音频焦点");
            if (result == AudioManager.AUDIOFOCUS_REQUEST_FAILED) defer();
        }
    }

    private void gain() {
        playback.accept(true);
        if (!ducking) {
            focused = true;
            return;
        }
        // 只在首次取得焦点时留出降音时间，连续播报之间不插入停顿。
        ducking = false;
        wake.acquire(1_000L);
        main.postDelayed(afterDuck, 200);
    }

    private void resumeSpeech() {
        focused = true;
        events.next();
    }

    private void cancelDuck() {
        main.removeCallbacks(afterDuck);
        if (current == null && wake.isHeld()) wake.release();
    }

    private void changed(int change) {
        if (change == AudioManager.AUDIOFOCUS_GAIN) {
            gain();
            events.next();
        } else if (change < 0) {
            cancelDuck();
            stop();
            focused = false;
            playback.accept(false);
            events.retry("音频被占用");
            // 永久丢失不会收到恢复回调，短暂丢失则等系统返还焦点。
            if (change == AudioManager.AUDIOFOCUS_LOSS) defer();
        }
    }

    void speak(String text) {
        current = String.valueOf(++sequence);
        wake.acquire(START_MS + 1_000L);
        main.postDelayed(timeout, START_MS);
        if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, current) == TextToSpeech.ERROR) {
            recover("提交播报失败");
        }
    }

    private void started(String id) {
        if (!id.equals(current)) return;
        main.removeCallbacks(timeout);
        wake.acquire(31_000L);
        main.postDelayed(timeout, 30_000);
    }

    private void finish(String id, boolean success) {
        if (!id.equals(current)) return;
        if (!success) {
            recover("语音播放失败");
            return;
        }
        clearCurrent();
        failures = 0;
        events.completed();
    }

    private void recover(String reason) {
        Log.w("ListenStock", reason + "，重建语音引擎");
        stop();
        shutdown();
        events.retry(reason);
        defer();
    }

    private void defer() {
        releaseFocus();
        waiting = true;
        long delay = Math.min(60_000L, 2_000L << Math.min(failures++, 5));
        main.postDelayed(() -> {
            waiting = false;
            events.next();
        }, delay);
    }

    private void clearCurrent() {
        current = null;
        main.removeCallbacks(timeout);
        if (wake.isHeld()) wake.release();
    }

    void stop() {
        if (current == null) return;
        clearCurrent();
        engine.stop();
    }

    void releaseFocus() {
        if (focus == null) return;
        cancelDuck();
        audio.abandonAudioFocusRequest(focus);
        focus = null;
        focused = false;
        playback.accept(false);
    }

    private void shutdown() {
        clearCurrent();
        generation++;
        ready = false;
        if (engine != null) engine.shutdown();
        engine = null;
    }

    void close() {
        closed = true;
        main.removeCallbacksAndMessages(null);
        stop();
        releaseFocus();
        shutdown();
    }
}
