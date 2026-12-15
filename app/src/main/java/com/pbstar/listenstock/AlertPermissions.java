package com.pbstar.listenstock;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import java.util.function.Consumer;

// 系统设置可能重建页面，回到应用时只确认用户刚刚发起的授权。
final class AlertPermissions {
    private final Activity activity;
    private final MarketEngine engine;
    private final Consumer<String> emit;
    private boolean notifications, overlay, battery;

    AlertPermissions(Activity activity, MarketEngine engine, Consumer<String> emit, Bundle saved) {
        this.activity = activity;
        this.engine = engine;
        this.emit = emit;
        notifications = saved != null && saved.getBoolean("awaitingNotifications");
        overlay = saved != null && saved.getBoolean("awaitingOverlay");
        battery = saved != null && saved.getBoolean("awaitingBattery");
    }

    void save(Bundle state) {
        state.putBoolean("awaitingNotifications", notifications);
        state.putBoolean("awaitingOverlay", overlay);
        state.putBoolean("awaitingBattery", battery);
    }

    void notifications(boolean enabled) {
        if (notifications) return;
        try {
            notifications = enabled && !engine.alerts.request(activity);
            if (!notifications) engine.alerts.setEnabled(enabled);
        } catch (ActivityNotFoundException | SecurityException e) {
            emit.accept("window.portError('请在系统设置中允许摸鱼听盘发送行情提醒')");
        }
        engine.publish();
    }

    void floating(boolean enabled) {
        if (overlay) return;
        try {
            overlay = enabled && !engine.floating.request(activity);
            if (!overlay) engine.setFloating(enabled);
        } catch (ActivityNotFoundException | SecurityException e) {
            emit.accept("window.portError('请在系统设置中为摸鱼听盘开启「显示在其他应用上层」')");
        }
        engine.publish();
    }

    void screenOff(boolean enabled, boolean confirmed) {
        if (!enabled || engine.screenOffAllowed()) {
            engine.screenOff(enabled);
            return;
        }
        if (!confirmed) {
            emit.accept("window.portBattery()");
            return;
        }
        try {
            activity.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            battery = true;
        } catch (ActivityNotFoundException | SecurityException e) {
            emit.accept("window.portError('请在系统设置中为摸鱼听盘选择「不优化」或「允许后台耗电」，再开启此开关')");
        }
    }

    void confirm() {
        if (notifications && !engine.alerts.confirm()) {
            emit.accept("window.portError('未获得行情提醒权限，系统通知未开启')");
        }
        if (overlay) {
            boolean allowed = engine.floating.allowed();
            engine.setFloating(allowed);
            if (!allowed) emit.accept("window.portError('未获得悬浮窗权限，浮窗播报未开启')");
        }
        if (battery && !engine.screenOff(true)) {
            emit.accept("window.portError('未检测到后台耗电授权，锁屏持续监听未开启')");
        }
        notifications = overlay = battery = false;
    }
}
