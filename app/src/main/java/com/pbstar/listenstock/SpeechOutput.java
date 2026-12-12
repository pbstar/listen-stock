package com.pbstar.listenstock;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;
import java.util.Locale;

final class SpeechOutput {
    interface Events {
        void initialized();
        void result(String id, String result);
        void interrupted(String reason);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Events events;
    private final AudioManager audio;
    private final AudioFocusRequest focus;
    private TextToSpeech engine;
    private String current;
    private long requestedAt;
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
        Log.i("ListenStockTTS", "engine=" + engine.getDefaultEngine() + " zh=" + ready);
        engine.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            public void onStart(String id) {
                main.post(() -> {
                    if (id.equals(current)) Log.i("ListenStockTTS", "start " + id
                            + " callbackDelayMs=" + (System.currentTimeMillis() - requestedAt));
                });
            }
            public void onDone(String id) { main.post(() -> finish(id, "done")); }
            public void onError(String id) { main.post(() -> finish(id, "error")); }
            public void onStop(String id, boolean interrupted) {
                main.post(() -> finish(id, "interrupted"));
            }
        });
        events.initialized();
    }

    void speak(String id, String text, long created) {
        if (!ready || closed) { events.result(id, "unavailable"); return; }
        if (current != null) stop();
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            events.result(id, "interrupted");
            return;
        }
        current = id;
        requestedAt = created;
        if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.ERROR) {
            finish(id, "error");
        }
    }

    private void finish(String id, String result) {
        if (!id.equals(current)) return;
        current = null;
        audio.abandonAudioFocusRequest(focus);
        events.result(id, result);
    }

    void stop() {
        if (current == null) return;
        String id = current;
        engine.stop();
        finish(id, "interrupted");
    }

    void close() {
        closed = true;
        stop();
        engine.shutdown();
    }
}
