package com.pbstar.listenstock;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import java.util.Locale;

final class SpeechOutput {
    interface Events {
        void initialized();
        void result(boolean success);
        void interrupted(String reason);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Events events;
    private final AudioManager audio;
    private final AudioFocusRequest focus;
    private final TextToSpeech engine;
    private String current;
    private long sequence;
    private boolean ready;
    private boolean closed;

    SpeechOutput(Context context, Events events) {
        this.events = events;
        audio = context.getSystemService(AudioManager.class);
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs).setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(change -> {
                    if (change < 0 && current != null) events.interrupted("音频被占用");
                }, main).build();
        engine = new TextToSpeech(context, status -> main.post(() -> initialize(status, attrs)));
    }

    private void initialize(int status, AudioAttributes attrs) {
        if (closed) return;
        if (status != TextToSpeech.SUCCESS) {
            events.initialized();
            return;
        }
        ready = engine.setLanguage(Locale.SIMPLIFIED_CHINESE) >= TextToSpeech.LANG_AVAILABLE;
        engine.setAudioAttributes(attrs);
        engine.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { }
            @Override public void onDone(String id) { main.post(() -> finish(id, true)); }
            @Override public void onError(String id) { main.post(() -> finish(id, false)); }
            @Override public void onStop(String id, boolean interrupted) { main.post(() -> finish(id, false)); }
        });
        events.initialized();
    }

    void speak(String text) {
        if (closed || !ready || audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            events.result(false);
            return;
        }
        current = String.valueOf(++sequence);
        if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, current) == TextToSpeech.ERROR) {
            finish(current, false);
        }
    }

    // 系统可能在下一条已开始时才回调上一条的停止事件。
    private void finish(String id, boolean success) {
        if (!id.equals(current)) return;
        current = null;
        audio.abandonAudioFocusRequest(focus);
        events.result(success);
    }

    void stop() {
        if (current == null) return;
        current = null;
        engine.stop();
        audio.abandonAudioFocusRequest(focus);
    }

    void close() {
        closed = true;
        stop();
        engine.shutdown();
    }
}
