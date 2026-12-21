package cn.pbstar.listenstock;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;
import java.util.Locale;

final class SpeechOutput {
    interface Events {
        void next();
        void retry(String reason);
        void started();
        void progress(int offset);
        void completed();
    }

    private static final int START_MS = 8_000;
    private static final AudioAttributes ATTRS = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context context;
    private final Events events;
    private final AudioManager audio;
    private final AudioManager.OnModeChangedListener listener = mode -> checkMode();
    private boolean inCall;
    private final PowerManager.WakeLock wake;
    private final Runnable timeout = () -> recover("语音引擎超时");
    private TextToSpeech engine;
    private boolean ready;
    private boolean waiting;
    private boolean closed;
    private int generation;
    private int failures;
    private String current;
    private long sequence;

    SpeechOutput(Context context, Events events) {
        audio = context.getSystemService(AudioManager.class);
        this.context = context;
        this.events = events;
        wake = context.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ListenStock:Speech");
        wake.setReferenceCounted(false);
        audio.addOnModeChangedListener(context.getMainExecutor(), listener);
    }

    // 播报开始和音频模式变化时重新确认通话状态，不申请音频焦点。
    private void checkMode() {
        if (closed || (current == null && !inCall)) return;
        if (audio.getMode() != AudioManager.MODE_NORMAL) {
            pauseForCall();
        } else if (inCall) {
            inCall = false;
            events.next();
        }
    }

    private void pauseForCall() {
        if (inCall) return;
        inCall = true;
        stop();
        events.retry("通话中");
    }

    boolean unavailable() { return waiting || inCall; }

    boolean prepare() {
        if (closed || waiting || inCall) return false;
        if (audio.getMode() != AudioManager.MODE_NORMAL) {
            pauseForCall();
            return false;
        }
        if (engine == null) {
            int token = ++generation;
            scheduleTimeout(START_MS);
            engine = new TextToSpeech(context, status -> main.post(() -> initialize(token, status)));
        }
        return ready;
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
            @Override public void onRangeStart(String id, int start, int end, int frame) {
                main.post(() -> {
                    if (id.equals(current)) events.progress(start);
                });
            }
            @Override public void onDone(String id) { main.post(() -> finish(id, true)); }
            @Override public void onError(String id) { main.post(() -> finish(id, false)); }
            @Override public void onStop(String id, boolean interrupted) { main.post(() -> finish(id, false)); }
        });
        ready = true;
        events.next();
    }

    private void scheduleTimeout(int millis) {
        main.removeCallbacks(timeout);
        wake.acquire(millis + 1_000L);
        main.postDelayed(timeout, millis);
    }

    void speak(String text) {
        current = String.valueOf(++sequence);
        scheduleTimeout(START_MS);
        if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, current) == TextToSpeech.ERROR) {
            recover("提交播报失败");
        }
    }

    private void started(String id) {
        if (!id.equals(current)) return;
        scheduleTimeout(30_000);
        checkMode();
        if (id.equals(current)) events.started();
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
        shutdown();
        defer();
        events.retry(reason);
    }

    private void defer() {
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

    private void shutdown() {
        if (current != null) stop();
        else clearCurrent();
        generation++;
        ready = false;
        if (engine != null) engine.shutdown();
        engine = null;
    }

    void close() {
        closed = true;
        audio.removeOnModeChangedListener(listener);
        main.removeCallbacksAndMessages(null);
        shutdown();
    }
}
