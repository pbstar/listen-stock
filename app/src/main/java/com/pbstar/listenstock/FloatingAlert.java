package com.pbstar.listenstock;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;

import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;

final class FloatingAlert {
    private static final String KEY = "floatingAlert";
    private final Context app;
    private final SharedPreferences prefs;
    private final FloatingSchedule schedule;
    private WindowManager windows;
    private LinearLayout card;
    private TickerText content;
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
            card = createCard(context);
            windows.addView(card, params());
            render();
        } catch (RuntimeException e) {
            Log.w("ListenStock", "浮窗播报显示失败", e);
            dismiss();
        }
    }

    private Context windowContext() {
        if (Build.VERSION.SDK_INT < 30) return app;
        Display display = app.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        return app.createDisplayContext(display).createWindowContext(TYPE_APPLICATION_OVERLAY, null);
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

    private LinearLayout createCard(Context context) {
        LinearLayout row = new Card(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(context);
        // 桌面图标的形状由系统决定，浮窗单独使用圆形背景。
        GradientDrawable circle = (GradientDrawable) context.getDrawable(R.drawable.launcher_background).mutate();
        circle.setShape(GradientDrawable.OVAL);
        icon.setBackground(circle);
        icon.setImageResource(R.drawable.quote_mark);
        int inset = dp(5);
        icon.setPadding(inset, inset, inset, inset);
        icon.setContentDescription("摸鱼听盘");
        row.addView(icon, dp(38), dp(38));
        content = new TickerText(context);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
        layout.setMargins(dp(8), dp(5), dp(14), dp(5));
        row.addView(content, layout);
        return row;
    }

    private GradientDrawable background() {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(0xffffffff);
        shape.setCornerRadius(dp(24));
        shape.setStroke(dp(1), 0xffe9eaf3);
        return shape;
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
        if (card != null && !folded) content.follow(offset);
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
        card.setBackground(expanded ? background() : null);
        card.setContentDescription(text == null ? "查看听盘消息" : folded ? "展开播报" : "折叠播报");
        content.setVisibility(expanded ? View.VISIBLE : View.GONE);
        if (expanded) content.show(text, startedAt, duration, position);
        else content.clear();
        WindowManager.LayoutParams layout = (WindowManager.LayoutParams) card.getLayoutParams();
        int gravity = Gravity.TOP | (expanded ? Gravity.CENTER_HORIZONTAL : Gravity.END);
        if (layout.gravity != gravity) {
            layout.gravity = gravity;
            layout.x = expanded ? 0 : dp(12);
            update(layout);
        }
    }

    private final class Card extends LinearLayout {
        private final int slop;
        private float start;
        private int top;
        private boolean moved, dragging;

        Card(Context context) {
            super(context);
            slop = ViewConfiguration.get(context).getScaledTouchSlop();
            setClickable(true);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            // 折叠后只保留图标的触摸区域，展开时留出两侧边距。
            int width = Math.min(MeasureSpec.getSize(widthSpec) - dp(24), dp(460));
            if (text != null && !folded && width > dp(60)) {
                widthSpec = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY);
            }
            super.onMeasure(widthSpec, heightSpec);
        }

        @Override public boolean performClick() {
            super.performClick();
            toggle();
            return true;
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            WindowManager.LayoutParams layout = (WindowManager.LayoutParams) getLayoutParams();
            float y = event.getRawY();
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                start = y;
                top = layout.y;
                moved = false;
                dragging = folded || text == null;
            } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                int dy = Math.round(y - start);
                if (!moved && Math.abs(dy) < slop) return true;
                moved = true;
                if (dragging) move(layout, top + dy);
                else if (text != null && !folded && dy < -dp(20)) toggle();
            } else if (event.getActionMasked() == MotionEvent.ACTION_UP && !moved) performClick();
            return true;
        }
    }

    private void move(WindowManager.LayoutParams layout, int y) {
        if (card == null) return;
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
        content.clear();
        try {
            windows.removeView(card);
        } catch (RuntimeException ignored) {
            // 权限被收回时窗口可能已由系统移除。
        }
        card = null;
        content = null;
        windows = null;
    }

    private int dp(int value) {
        return Math.round(value * app.getResources().getDisplayMetrics().density);
    }
}
