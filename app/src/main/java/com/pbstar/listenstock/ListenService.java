package com.pbstar.listenstock;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.IBinder;
import org.json.JSONArray;
import org.json.JSONObject;

public final class ListenService extends Service {
    private static final String STOP = "com.pbstar.listenstock.action.STOP";
    private static final String CHANNEL = "background";
    private static final String ALERTS = "alerts";
    private NotificationManager manager;
    private MarketEngine engine;

    @Override public void onCreate() {
        super.onCreate();
        manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "后台运行",
                NotificationManager.IMPORTANCE_LOW));
        manager.createNotificationChannel(new NotificationChannel(ALERTS, "自选提醒",
                NotificationManager.IMPORTANCE_DEFAULT));
        engine = ((ListenApp) getApplication()).engine;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        startForeground(1, notification());
        engine.background(this);
        return START_NOT_STICKY;
    }

    private PendingIntent open(boolean messages) {
        Intent intent = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("messages", messages);
        return PendingIntent.getActivity(this, messages ? 1 : 0, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification notification() {
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, ListenService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setContentTitle("摸鱼听盘").setContentText("交易时段自动更新行情与自选提醒")
                .setSmallIcon(R.drawable.quote_mark).setContentIntent(open(false))
                .setOngoing(true).setShowWhen(false).setCategory(Notification.CATEGORY_SERVICE)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.quote_mark), "停止", stop).build())
                .build();
    }

    void notifyAlerts(JSONArray messages) {
        if (!manager.areNotificationsEnabled()) return;
        JSONObject last = messages.optJSONObject(messages.length() - 1);
        String title = messages.length() > 1 ? messages.length() + " 条自选提醒" : "自选提醒";
        Notification note = new Notification.Builder(this, ALERTS)
                .setSmallIcon(R.drawable.quote_mark).setContentTitle(title)
                .setContentText(last.optString("name") + " · " + last.optString("body"))
                .setContentIntent(open(true)).setAutoCancel(true).build();
        try {
            manager.notify(2, note);
        } catch (SecurityException ignored) {
            // 系统权限被收回后仍保留应用内消息。
        }
    }

    @Override public void onTimeout(int startId, int type) { stopSelf(); }

    @Override public void onDestroy() {
        engine.background(null);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
