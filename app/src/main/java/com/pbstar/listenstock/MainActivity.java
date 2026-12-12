package com.pbstar.listenstock;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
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
    private final ExecutorService io = Executors.newFixedThreadPool(3);
    private WebView page;
    private int defaultOverScroll;
    private MarketEngine engine;
    private boolean inner;
    private boolean ready;
    private boolean backgroundFailed;
    private boolean resumed;
    private boolean needsUs;
    private OnBackInvokedCallback back;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        engine = ((ListenApp) getApplication()).engine;
        page = new WebView(this);
        defaultOverScroll = page.getOverScrollMode();
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        getWindow().setStatusBarColor(0xfff6f7fc);
        getWindow().setNavigationBarColor(0xfff6f7fc);
        configurePage();
        setContentView(pageContainer());
        page.loadUrl("https://" + HOST + "/index.html");
    }

    private View pageContainer() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xfff6f7fc);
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

        @JavascriptInterface public void screen(String name, boolean showUs) {
            runOnUiThread(() -> {
                page.setOverScrollMode("detail".equals(name) ? View.OVER_SCROLL_NEVER : defaultOverScroll);
                setInner(!"home".equals(name));
                if (needsUs == showUs) return;
                needsUs = showUs;
                if (resumed) engine.updateUsPolling();
            });
        }

        @JavascriptInterface public void refresh() {
            runOnUiThread(engine::refresh);
        }

        @JavascriptInterface public void change(String id, String action, String data) {
            runOnUiThread(() -> {
                try {
                    boolean monitoring = engine.needsBackground();
                    engine.change(action, data);
                    if (resumed && monitoring != engine.needsBackground()) syncBackground();
                    result(id, "ok");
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

    @Override public boolean needsUsQuotes() { return needsUs; }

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

    private void setInner(boolean enabled) {
        if (inner == enabled) return;
        inner = enabled;
        if (Build.VERSION.SDK_INT < 33) return;
        if (back == null) back = this::backInPage;
        if (inner) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT, back);
        else getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(back);
    }

    private void backInPage() {
        emit("window.portBack()");
    }

    // 部分系统仍会分发旧版返回事件，子页都应先交给页面栈。
    @SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() {
        if (inner) backInPage();
        else super.onBackPressed();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        engine.attach(this);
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
