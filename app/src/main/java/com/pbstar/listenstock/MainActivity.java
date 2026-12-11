package com.pbstar.listenstock;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import org.json.JSONObject;

public final class MainActivity extends Activity implements SpeechOutput.Events {
    private static final String HOST = "appassets.androidplatform.net";
    private WebView page;
    private SpeechOutput speech;
    private boolean active;
    private final BroadcastReceiver unplugged = new BroadcastReceiver() {
        public void onReceive(Context context, Intent intent) { interrupted("耳机已断开"); }
    };

    // 后台服务每次更新状态后广播，页面在前台时直接刷新显示。
    private final BroadcastReceiver states = new BroadcastReceiver() {
        public void onReceive(Context context, Intent intent) {
            String state = intent.getStringExtra(ListenService.EXTRA_STATE);
            if (state != null) {
                emit("window.portState && window.portState(" + JSONObject.quote(state) + ")");
            }
        }
    };

    // 两轮之间没有持有音频焦点，仍需在耳机断开后阻止下一轮外放。
    private final AudioDeviceCallback devices = new AudioDeviceCallback() {
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
            for (AudioDeviceInfo device : removed) {
                int type = device.getType();
                if (device.isSink() && (type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                        || type == AudioDeviceInfo.TYPE_WIRED_HEADSET
                        || type == AudioDeviceInfo.TYPE_USB_HEADSET
                        || type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                        || type == AudioDeviceInfo.TYPE_BLE_HEADSET)) {
                    interrupted("耳机已断开");
                    return;
                }
            }
        }
    };

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        speech = new SpeechOutput(this, this);
        page = new WebView(this);
        page.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        getWindow().setStatusBarColor(0xfff6f6f2);
        getWindow().setNavigationBarColor(0xfff6f6f2);
        configurePage();
        setContentView(page);
        page.loadUrl("https://" + HOST + "/index.html");
        getSystemService(AudioManager.class).registerAudioDeviceCallback(devices, null);
        IntentFilter routes = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(unplugged, routes, Context.RECEIVER_EXPORTED);
        else registerReceiver(unplugged, routes);
        IntentFilter stateFilter = new IntentFilter(ListenService.ACTION_STATE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(states, stateFilter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(states, stateFilter);
    }

    private void configurePage() {
        page.getSettings().setJavaScriptEnabled(true);
        page.getSettings().setDomStorageEnabled(true);
        page.getSettings().setAllowFileAccess(false);
        page.getSettings().setAllowContentAccess(false);
        page.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                return true;
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                return asset(req.getUrl());
            }
        });
        page.addJavascriptInterface(new Bridge(), "AndroidPort");
    }

    private WebResourceResponse asset(Uri uri) {
        String path = uri.getPath();
        if ("https".equals(uri.getScheme()) && HOST.equals(uri.getAuthority())
                && path != null && path.matches("/[a-z]+\\.(html|js|css)")) {
            String mime = path.endsWith(".js") ? "application/javascript" :
                    path.endsWith(".css") ? "text/css" : "text/html";
            try {
                return new WebResourceResponse(mime, "UTF-8", getAssets().open(path.substring(1)));
            } catch (IOException ignored) { }
        }
        return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", null,
                new ByteArrayInputStream(new byte[0]));
    }

    private final class Bridge {
        @JavascriptInterface public void speak(String id, String text, long created) {
            runOnUiThread(() -> {
                if (active) speech.speak(id, text, created);
                else result(id, "interrupted");
            });
        }

        @JavascriptInterface public void stop() { runOnUiThread(() -> speech.stop()); }

        @JavascriptInterface public void backgroundStart(String id, String config) {
            runOnUiThread(() -> {
                try {
                    askNotifications();
                    startForegroundService(serviceIntent(ListenService.ACTION_START)
                            .putExtra(ListenService.EXTRA_CONFIG, config));
                    result(id, "ok");
                } catch (RuntimeException e) {
                    result(id, "error");
                }
            });
        }

        @JavascriptInterface public void backgroundStop(String id) {
            runOnUiThread(() -> {
                stopService(new Intent(MainActivity.this, ListenService.class));
                result(id, "ok");
            });
        }

        @JavascriptInterface public void backgroundSync(String id, String config) {
            runOnUiThread(() -> {
                try {
                    startService(serviceIntent(ListenService.ACTION_SYNC)
                            .putExtra(ListenService.EXTRA_CONFIG, config));
                    result(id, "ok");
                } catch (RuntimeException e) {
                    result(id, "error");
                }
            });
        }

        @JavascriptInterface public void backgroundState(String id) {
            runOnUiThread(() -> {
                SharedPreferences prefs = getSharedPreferences(ListenService.PREFS, MODE_PRIVATE);
                boolean running = prefs.getBoolean("running", false) && ListenService.alive();
                result(id, running ? prefs.getString("state", null) : null);
            });
        }
    }

    private Intent serviceIntent(String action) {
        return new Intent(this, ListenService.class).setAction(action);
    }

    private void askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    private void emit(String script) {
        if (!isDestroyed()) page.evaluateJavascript(script, null);
    }

    @Override public void result(String id, String value) {
        emit("window.portResult && window.portResult(" + JSONObject.quote(id) + ","
                + (value == null ? "null" : JSONObject.quote(value)) + ")");
    }

    @Override public void interrupted(String reason) {
        speech.stop();
        emit("window.portInterrupt && window.portInterrupt(" + JSONObject.quote(reason) + ")");
    }

    @Override protected void onResume() {
        super.onResume();
        active = true;
        emit("window.portVisibility && window.portVisibility(true)");
    }

    @Override protected void onPause() {
        active = false;
        emit("window.portVisibility && window.portVisibility(false)");
        speech.stop();
        super.onPause();
    }

    @Override protected void onDestroy() {
        getSystemService(AudioManager.class).unregisterAudioDeviceCallback(devices);
        unregisterReceiver(unplugged);
        unregisterReceiver(states);
        speech.close();
        page.removeJavascriptInterface("AndroidPort");
        page.destroy();
        super.onDestroy();
    }
}
