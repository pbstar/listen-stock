package cn.pbstar.listenstock;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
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
        String permission = Manifest.permission.POST_NOTIFICATIONS;
        if (activity.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED
                && (!history.getBoolean("asked", false)
                || activity.shouldShowRequestPermissionRationale(permission))) {
            history.edit().putBoolean("asked", true).apply();
            activity.requestPermissions(new String[]{permission}, 1);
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
