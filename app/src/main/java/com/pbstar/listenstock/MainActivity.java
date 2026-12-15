package com.pbstar.listenstock;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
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
    private boolean awaitingNotifications;
    private String quoteView = "mine";
    private OnBackInvokedCallback back;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        awaitingNotifications = saved != null && saved.getBoolean("awaitingNotifications");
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
        page.setBackgroundColor(PAGE_COLOR);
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

    private void setNotifications(boolean enabled) {
        if (!resumed || awaitingNotifications) return;
        try {
            awaitingNotifications = enabled && !engine.alerts.request(this);
            if (!awaitingNotifications) engine.alerts.setEnabled(enabled);
        } catch (ActivityNotFoundException | SecurityException e) {
            emit("window.portError('请在系统设置中允许摸鱼听盘发送行情提醒')");
        }
        engine.publish();
    }

    private void emit(String script) {
        if (page != null) page.evaluateJavascript(script, null);
    }

    private void onPage(Runnable action) {
        runOnUiThread(() -> {
            if (page != null) action.run();
        });
    }

    private final class Bridge {
        @JavascriptInterface public void ready() {
            onPage(() -> {
                ready = true;
                engine.publish();
                if (backgroundFailed) warnBackground();
                openMessages();
            });
        }

        @JavascriptInterface public void screen(boolean handleBack, String view) {
            onPage(() -> {
                setHandlesBack(handleBack);
                if (quoteView.equals(view)) return;
                quoteView = view;
                if (resumed) engine.viewChanged();
            });
        }

        @JavascriptInterface public void screenOff(boolean enabled, boolean confirmed) {
            onPage(() -> {
                if (!resumed) return;
                if (!enabled || engine.screenOffAllowed()) engine.screenOff(enabled);
                else if (confirmed) openBatterySettings();
                else emit("window.portBattery()");
            });
        }

        @JavascriptInterface public void notifications(boolean enabled) {
            onPage(() -> setNotifications(enabled));
        }

        @JavascriptInterface public void refresh() { onPage(engine::refresh); }

        @JavascriptInterface public void change(String id, String action, String data) {
            onPage(() -> {
                String response = null;
                try {
                    boolean monitoring = engine.needsBackground();
                    response = engine.change(action, data);
                    if (monitoring != engine.needsBackground() && (monitoring || resumed)) syncBackground();
                } catch (JSONException | RuntimeException e) {
                    Log.w("ListenStock", "页面操作失败", e);
                }
                result(id, response);
            });
        }

        @JavascriptInterface public void query(String id, String type, String key) {
            try {
                io.execute(() -> result(id, engine.query(type, key)));
            } catch (RejectedExecutionException e) {
                result(id, null);
            }
        }
    }

    private void result(String id, String value) {
        onPage(() -> emit("window.portResult && window.portResult(" + JSONObject.quote(id) + ","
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

    private void backInPage() { emit("window.portBack()"); }

    // 部分系统仍会分发旧版返回事件，弹窗和子页都交给页面处理。
    @SuppressLint("GestureBackNavigation")
    @Override public void onBackPressed() {
        if (handlesBack) backInPage();
        else super.onBackPressed();
    }

    private void openBatterySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            awaitingBattery = true;
        } catch (ActivityNotFoundException | SecurityException e) {
            emit("window.portError('请在系统设置中为摸鱼听盘选择「不优化」或「允许后台耗电」，再开启此开关')");
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("awaitingNotifications", awaitingNotifications);
        state.putBoolean("awaitingBattery", awaitingBattery);
        super.onSaveInstanceState(state);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        ListenService.showLastTimeout(this);
        if (awaitingNotifications) {
            awaitingNotifications = false;
            if (!engine.alerts.confirm()) emit("window.portError('未获得行情提醒权限，系统通知未开启')");
        }
        engine.attach(this);
        if (awaitingBattery) {
            awaitingBattery = false;
            if (!engine.screenOff(true)) emit("window.portError('未检测到后台耗电授权，锁屏持续监听未开启')");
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
        try {
            startForegroundService(service);
        } catch (IllegalStateException | SecurityException e) {
            backgroundFailed = true;
            if (ready) warnBackground();
        }
    }

    private void warnBackground() { emit("window.portError('系统限制了后台运行，当前仅前台更新')"); }

    @Override protected void onPause() {
        resumed = false;
        if (ready) emit("window.portVisibility(false)");
        engine.detach(this);
        super.onPause();
    }

    @Override protected void onDestroy() {
        io.shutdownNow();
        page.removeJavascriptInterface("AndroidPort");
        if (page.getParent() instanceof ViewGroup) ((ViewGroup) page.getParent()).removeView(page);
        page.destroy();
        page = null;
        super.onDestroy();
    }
}
