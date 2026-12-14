package com.pbstar.listenstock;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;

final class AlertNotifications {
    static final String CHANNEL = "alerts";
    static final int ID = 2;
    private static final String KEY = "alertNotifications";
    private final SharedPreferences prefs;
    private final NotificationManager manager;

    AlertNotifications(Context context) {
        prefs = context.getSharedPreferences("listen", Context.MODE_PRIVATE);
        manager = context.getSystemService(NotificationManager.class);
        // 旧版首次启动即写入 book，须在 WatchBook 初始化之前迁移。
        if (!prefs.contains(KEY)) setEnabled(prefs.contains("book") && allowed());
    }

    private boolean channelBlocked() {
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
        return channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE;
    }

    private boolean allowed() {
        return manager.areNotificationsEnabled() && !channelBlocked();
    }

    boolean enabled() {
        return prefs.getBoolean(KEY, false) && allowed();
    }

    void setEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY, enabled).apply();
        if (!enabled) manager.cancel(ID);
    }

    boolean request(Activity activity) {
        if (allowed()) return true;
        SharedPreferences history = activity.getPreferences(Context.MODE_PRIVATE);
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED && (!history.getBoolean("asked", false)
                || activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
            history.edit().putBoolean("asked", true).apply();
            activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        } else {
            Intent settings = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            if (manager.areNotificationsEnabled() && channelBlocked()) {
                settings.setAction(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL);
            }
            activity.startActivity(settings.putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName()));
        }
        return false;
    }

    boolean confirm() {
        boolean granted = allowed();
        setEnabled(granted);
        return granted;
    }
}
