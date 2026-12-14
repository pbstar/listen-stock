package com.pbstar.listenstock;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONException;
import org.json.JSONObject;

public final class MainActivity extends Activity implements MarketEngine.Listener {
    private static final String HOST = "appassets.androidplatform.net";
    private static final int PAGE_COLOR = 0xfff6f7fc;
    private final ExecutorService io = Executors.newFixedThreadPool(3);
    private WebView page;
    private MarketEngine engine;
    private boolean handlesBack;
    private boolean ready;
    private boolean backgroundFailed;
    private boolean resumed;
    private boolean awaitingBattery;
    private String quoteView = "mine";
    private OnBackInvokedCallback back;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        awaitingBattery = saved != null && saved.getBoolean("awaitingBattery");
        engine = ((ListenApp) getApplication()).engine;
        page = new WebView(this);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        getWindow().setStatusBarColor(PAGE_COLOR);
        getWindow().setNavigationBarColor(PAGE_COLOR);
        configurePage();
        setContentView(pageContainer());
        page.loadUrl("https://" + HOST + "/index.html");
    }

    private View pageContainer() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(PAGE_COLOR);
        root.addView(page);
        // 让外层布局缩小 WebView 的实际可视区域，网页滚动时也不会进入状态栏。
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        return root;
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configurePage() {
        page.setOverScrollMode(View.OVER_SCROLL_NEVER);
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

    private void askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED && !getPreferences(MODE_PRIVATE).getBoolean("asked", false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("asked", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    private void emit(String script) {
        if (!isDestroyed()) page.evaluateJavascript(script, null);
    }

    private final class Bridge {
        @JavascriptInterface public void ready() {
            runOnUiThread(() -> {
                ready = true;
                engine.publish();
                if (backgroundFailed) warnBackground();
                openMessages();
            });
        }

        @JavascriptInterface public void screen(boolean handleBack, String view) {
            runOnUiThread(() -> {
                setHandlesBack(handleBack);
                if (quoteView.equals(view)) return;
                quoteView = view;
                if (resumed) engine.viewChanged();
            });
        }

        @JavascriptInterface public void screenOff(boolean enabled) {
            runOnUiThread(() -> {
                if (!resumed) return;
                if (!enabled || engine.screenOffAllowed()) engine.screenOff(enabled);
                else guideBattery();
            });
        }

        @JavascriptInterface public void refresh() {
            runOnUiThread(engine::refresh);
        }

        @JavascriptInterface public void change(String id, String action, String data) {
            runOnUiThread(() -> {
                try {
                    boolean monitoring = engine.needsBackground();
                    String response = engine.change(action, data);
                    if (resumed && monitoring != engine.needsBackground()) syncBackground();
                    result(id, response);
                } catch (JSONException e) {
                    result(id, null);
                }
            });
        }

        @JavascriptInterface public void query(String id, String type, String key) {
            io.execute(() -> {
                try {
                    result(id, queryData(type, key));
                } catch (IOException | JSONException | RuntimeException e) {
                    result(id, null);
                }
            });
        }
    }

    private String queryData(String type, String key) throws IOException, JSONException {
        if ("search".equals(type) && key.length() <= 40) return MarketApi.search(key).toString();
        if ("previous".equals(type)) return engine.previousChange(key);
        if (!MarketApi.valid(key)) return null;
        if ("minutes".equals(type)) return MarketApi.minutes(key).toString();
        if ("detail".equals(type)) {
            return MarketApi.quotes(Collections.singleton(key), true, new MarketTime())
                    .getJSONObject(key).toString();
        }
        return null;
    }

    private void result(String id, String value) {
        runOnUiThread(() -> emit("window.portResult && window.portResult(" + JSONObject.quote(id) + ","
                + (value == null ? "null" : JSONObject.quote(value)) + ")"));
    }

    @Override public String quoteView() { return quoteView; }

    @Override public void changed(String state) {
        if (ready) emit("window.portState(" + JSONObject.quote(state) + ")");
    }

    private void openMessages() {
        if (!ready || !resumed || !getIntent().getBooleanExtra("messages", false)) return;
        getIntent().removeExtra("messages");
        emit("window.portMessages()");
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        openMessages();
    }

    private void setHandlesBack(boolean enabled) {
        if (handlesBack == enabled) return;
        handlesBack = enabled;
        if (Build.VERSION.SDK_INT < 33) return;
        if (back == null) back = this::backInPage;
        if (enabled) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT, back);
        else getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(back);
    }

    private void backInPage() {
        emit("window.portBack()");
    }

    // 部分系统仍会分发旧版返回事件，弹窗和子页都交给页面处理。
    @SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() {
        if (handlesBack) backInPage();
        else super.onBackPressed();
    }

    private void guideBattery() {
        new AlertDialog.Builder(this).setTitle("允许锁屏持续监听")
                .setMessage("请在电池优化中选择「所有应用」，找到「摸鱼听盘」，选择「不优化」并确认。"
                        + "返回后会自动检查。交易时段持续刷新会增加耗电。")
                .setNegativeButton("取消", null)
                .setPositiveButton("去设置", (dialog, which) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                        awaitingBattery = true;
                    } catch (ActivityNotFoundException | SecurityException e) {
                        emit("window.portError('请在系统电池优化中将摸鱼听盘设为不优化，再开启此开关')");
                    }
                }).show();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("awaitingBattery", awaitingBattery);
        super.onSaveInstanceState(state);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        engine.attach(this);
        if (awaitingBattery) {
            awaitingBattery = false;
            if (!engine.screenOff(true)) emit("window.portError('未获得电池优化豁免，锁屏持续监听未开启')");
        }
        openMessages();
        if (ready) emit("window.portVisibility(true)");
        syncBackground();
    }

    private void syncBackground() {
        backgroundFailed = false;
        Intent service = new Intent(this, ListenService.class);
        if (!engine.needsBackground()) {
            stopService(service);
            return;
        }
        askNotifications();
        try {
            startForegroundService(service);
        } catch (IllegalStateException | SecurityException e) {
            backgroundFailed = true;
            if (ready) warnBackground();
        }
    }

    private void warnBackground() {
        emit("window.portError('系统限制了后台运行，当前仅前台更新')");
    }

    @Override protected void onPause() {
        resumed = false;
        if (ready) emit("window.portVisibility(false)");
        engine.detach(this);
        super.onPause();
    }

    @Override protected void onDestroy() {
        io.shutdownNow();
        page.removeJavascriptInterface("AndroidPort");
        page.destroy();
        super.onDestroy();
    }
}
