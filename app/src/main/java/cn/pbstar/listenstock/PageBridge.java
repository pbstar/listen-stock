package cn.pbstar.listenstock;

import android.util.Log;
import android.webkit.JavascriptInterface;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import org.json.JSONException;
import org.json.JSONObject;

// 页面只提交业务动作。所有写入串行回到主线程，行情查询在后台执行。
final class PageBridge {
    private final MainActivity page;
    private final MarketEngine engine;
    private final AlertPermissions permissions;
    private final ExecutorService io = Executors.newFixedThreadPool(3);

    PageBridge(MainActivity page, MarketEngine engine, AlertPermissions permissions) {
        this.page = page;
        this.engine = engine;
        this.permissions = permissions;
    }

    void close() { io.shutdownNow(); }

    @JavascriptInterface public void ready() { page.onPage(page::pageReady); }

    @JavascriptInterface public void update(String action) {
        page.onPage(() -> page.update(action));
    }

    @JavascriptInterface public void screen(boolean handleBack, String view) {
        page.onPage(() -> page.screen(handleBack, view));
    }

    @JavascriptInterface public void screenOff(boolean enabled, boolean confirmed) {
        page.onPage(() -> {
            if (page.resumed()) permissions.screenOff(enabled, confirmed);
        });
    }

    @JavascriptInterface public void notifications(boolean enabled) {
        page.onPage(() -> {
            if (page.resumed()) permissions.notifications(enabled);
        });
    }

    @JavascriptInterface public void floating(boolean enabled) {
        page.onPage(() -> {
            if (page.resumed()) permissions.floating(enabled);
        });
    }

    @JavascriptInterface public void refresh() { page.onPage(engine::refresh); }

    @JavascriptInterface public void change(String id, String action, String data) {
        page.onPage(() -> {
            String response = null;
            try {
                boolean monitoring = engine.needsBackground();
                response = engine.change(action, data);
                if (monitoring != engine.needsBackground() && (monitoring || page.resumed())) page.syncBackground();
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

    private void result(String id, String value) {
        page.onPage(() -> page.emit("window.portResult(" + JSONObject.quote(id) + ","
                + (value == null ? "null" : JSONObject.quote(value)) + ")"));
    }
}
