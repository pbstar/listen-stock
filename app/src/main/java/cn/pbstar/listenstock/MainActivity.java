package cn.pbstar.listenstock;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import org.json.JSONObject;

public final class MainActivity extends Activity implements MarketEngine.Listener {
    private static final String HOST = "appassets.androidplatform.net";
    private static final int PAGE_COLOR = 0xfff6f7fc;
    private PageBridge bridge;
    private WebView page;
    private MarketEngine engine;
    private AppUpdater updater;
    private boolean handlesBack;
    private boolean ready;
    private boolean backgroundFailed;
    private boolean resumed;
    private AlertPermissions permissions;
    private String quoteView = "mine";
    private final OnBackInvokedCallback back = () -> emit("window.portBack()");

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        engine = ((ListenApp) getApplication()).engine;
        updater = ((ListenApp) getApplication()).updater;
        permissions = new AlertPermissions(this, engine, this::emit, saved);
        page = new WebView(this);
        getWindow().setStatusBarColor(PAGE_COLOR);
        getWindow().setNavigationBarColor(PAGE_COLOR);
        configurePage();
        setContentView(pageContainer());
        int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        getWindow().getInsetsController().setSystemBarsAppearance(lightBars, lightBars);
        page.loadUrl("https://" + HOST + "/index.html");
    }

    private View pageContainer() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(PAGE_COLOR);
        root.addView(page);
        // 让外层布局缩小 WebView 的实际可视区域，网页滚动时也不会进入状态栏。
        getWindow().setDecorFitsSystemWindows(false);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return WindowInsets.CONSUMED;
        });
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
        bridge = new PageBridge(this, engine, permissions);
        page.addJavascriptInterface(bridge, "AndroidPort");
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

    void emit(String script) {
        if (page != null) page.evaluateJavascript(script, null);
    }

    void onPage(Runnable action) {
        runOnUiThread(() -> {
            if (page != null) action.run();
        });
    }

    boolean resumed() { return resumed; }

    void pageReady() {
        emit("window.portConfig(" + JSONObject.quote(engine.config()) + ")");
        ready = true;
        engine.publish();
        if (backgroundFailed) warnBackground();
        openMessages();
        if (resumed) updater.attach(this);
    }

    void update(String action) {
        if (ready && resumed) updater.action(this, action);
    }

    void screen(boolean handleBack, String view) {
        setHandlesBack(handleBack);
        if (quoteView.equals(view)) return;
        quoteView = view;
        if (resumed) engine.viewChanged();
    }

    @Override public String quoteView() { return quoteView; }

    void updateState(String state) {
        if (ready && resumed) emit("window.portUpdate(" + JSONObject.quote(state) + ")");
    }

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
        if (enabled) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT, back);
        else getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(back);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        permissions.save(state);
        super.onSaveInstanceState(state);
    }

    @Override protected void onStart() {
        super.onStart();
        engine.floating.pageStarted();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        ListenService.showLastTimeout(this);
        permissions.confirm();
        engine.attach(this);
        openMessages();
        if (ready) emit("window.portVisibility(true)");
        if (ready) updater.attach(this);
        syncBackground();
    }

    void syncBackground() {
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
        updater.detach(this);
        if (ready) emit("window.portVisibility(false)");
        engine.detach(this);
        super.onPause();
    }

    @Override protected void onStop() {
        engine.floating.pageStopped(isChangingConfigurations());
        super.onStop();
    }

    @Override protected void onDestroy() {
        bridge.close();
        page.removeJavascriptInterface("AndroidPort");
        if (page.getParent() instanceof ViewGroup) ((ViewGroup) page.getParent()).removeView(page);
        page.destroy();
        page = null;
        super.onDestroy();
    }
}
