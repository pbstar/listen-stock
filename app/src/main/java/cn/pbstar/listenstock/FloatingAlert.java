package cn.pbstar.listenstock;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.WindowManager;

import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;

final class FloatingAlert {
    private static final String KEY = "floatingAlert";
    private final Context app;
    private final SharedPreferences prefs;
    private final FloatingSchedule schedule;
    private WindowManager windows;
    private FloatingCard card;
    private boolean enabled;
    private int visiblePages;
    private int topOffset;
    private boolean folded;
    private String text;
    private int position;
    private long startedAt, duration;

    FloatingAlert(Context context) {
        app = context.getApplicationContext();
        prefs = app.getSharedPreferences("listen", Context.MODE_PRIVATE);
        schedule = new FloatingSchedule(app, this::syncWindow);
        topOffset = dp(63);
    }

    boolean allowed() { return Settings.canDrawOverlays(app); }

    boolean enabled() { return enabled; }

    boolean canDisplay() { return enabled && schedule.shouldShow(true) && allowed(); }

    void setEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY, enabled).apply();
        sync();
    }

    boolean request(Activity activity) {
        if (allowed()) return true;
        activity.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + activity.getPackageName())));
        return false;
    }

    // 休市只隐藏窗口，保留用户的开关和拖动位置。
    void sync() {
        enabled = prefs.getBoolean(KEY, false) && allowed();
        if (!enabled) {
            folded = false;
            schedule.setActive(false);
        }
    }

    void pageStarted() {
        visiblePages++;
        schedule.setActive(false);
    }

    // 权限弹窗和分屏都可能让页面暂停，等页面完全不可见再显示浮窗。
    void pageStopped(boolean changingConfigurations) {
        visiblePages--;
        if (visiblePages > 0 || changingConfigurations) return;
        sync();
        schedule.setActive(enabled);
    }

    void syncWindow() {
        if (!schedule.shouldShow(text != null)) dismiss();
        else if (card == null && allowed()) show();
    }

    private void show() {
        try {
            Context context = windowContext();
            windows = context.getSystemService(WindowManager.class);
            card = new FloatingCard(context);
            card.bind(this::toggle, this::move);
            windows.addView(card, params());
            render();
        } catch (RuntimeException e) {
            Log.w("ListenStock", "浮窗播报显示失败", e);
            dismiss();
        }
    }

    private Context windowContext() {
        Display display = app.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        return app.createWindowContext(display, TYPE_APPLICATION_OVERLAY, null);
    }

    private WindowManager.LayoutParams params() {
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(WRAP_CONTENT, WRAP_CONTENT,
                TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.END;
        params.x = dp(12);
        params.y = topOffset;
        params.windowAnimations = 0;
        return params;
    }

    // 手动折叠只影响已收到的内容，下一批提醒可重新展开。
    void incoming() {
        if (!folded) return;
        folded = false;
        render();
    }

    void start(String value, long millis) {
        text = value;
        position = 0;
        startedAt = SystemClock.uptimeMillis();
        duration = millis;
        if (card == null) syncWindow();
        else render();
    }

    void progress(int offset) {
        if (text == null || offset <= position || offset >= text.length()) return;
        position = offset;
        if (card != null && !folded) card.follow(offset);
    }

    void finish() {
        text = null;
        syncWindow();
        render();
    }

    private void toggle() {
        if (text == null) {
            openMessages();
            return;
        }
        folded = !folded;
        render();
    }

    private void render() {
        if (card == null) return;
        boolean expanded = text != null && !folded;
        card.render(text, folded, startedAt, duration, position);
        WindowManager.LayoutParams layout = (WindowManager.LayoutParams) card.getLayoutParams();
        int gravity = Gravity.TOP | (expanded ? Gravity.CENTER_HORIZONTAL : Gravity.END);
        if (layout.gravity != gravity) {
            layout.gravity = gravity;
            layout.x = expanded ? 0 : dp(12);
            update(layout);
        }
    }

    private void move(int y) {
        if (card == null) return;
        WindowManager.LayoutParams layout = (WindowManager.LayoutParams) card.getLayoutParams();
        int height = card.getResources().getDisplayMetrics().heightPixels;
        topOffset = Math.max(0, Math.min(y, height - card.getHeight()));
        layout.y = topOffset;
        update(layout);
    }

    private void update(WindowManager.LayoutParams layout) {
        try {
            windows.updateViewLayout(card, layout);
        } catch (RuntimeException e) {
            Log.w("ListenStock", "无法更新浮窗位置", e);
            dismiss();
        }
    }

    private void openMessages() {
        Intent intent = new Intent(app, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("messages", true);
        try {
            app.startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.w("ListenStock", "无法打开消息页", e);
        }
    }

    private void dismiss() {
        if (card == null) return;
        card.clear();
        try {
            windows.removeView(card);
        } catch (RuntimeException ignored) {
            // 权限被收回时窗口可能已由系统移除。
        }
        card = null;
        windows = null;
    }

    private int dp(int value) {
        return Math.round(value * app.getResources().getDisplayMetrics().density);
    }
}
