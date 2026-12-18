package cn.pbstar.listenstock;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.IBinder;
import android.util.Log;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;

public final class ListenService extends Service {
    private static final String STOP = BuildConfig.APPLICATION_ID + ".action.STOP";
    private static final String CHANNEL = "background";
    private static final String TIMEOUT = "monitorTimeout";
    private static final int TIMEOUT_ID = 3;
    private MarketEngine engine;

    static boolean start(Context context) {
        try {
            context.startForegroundService(new Intent(context, ListenService.class));
            return true;
        } catch (IllegalStateException | SecurityException e) {
            Log.w("ListenStock", "系统拒绝启动后台监听", e);
            Toast.makeText(context, "系统限制了后台运行，请打开摸鱼听盘", Toast.LENGTH_LONG).show();
            return false;
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "后台运行",
                NotificationManager.IMPORTANCE_LOW));
        engine = ((ListenApp) getApplication()).engine;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) {
            engine.pauseToday();
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } catch (IllegalStateException | SecurityException e) {
            Log.w("ListenStock", "系统拒绝后台监听", e);
            stopSelf();
            Toast.makeText(this, "系统限制了后台运行，当前仅前台更新", Toast.LENGTH_LONG).show();
            return START_NOT_STICKY;
        }
        engine.serviceChanged(this);
        return START_NOT_STICKY;
    }

    private static PendingIntent open(Context context, boolean messages) {
        Intent intent = new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("messages", messages);
        return PendingIntent.getActivity(context, messages ? 1 : 0, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification notification() {
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, ListenService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setContentTitle("摸鱼听盘").setContentText("交易时段监控已开启的分组")
                .setSmallIcon(R.drawable.quote_mark).setContentIntent(open(this, false))
                .setOnlyAlertOnce(true).setOngoing(true).setShowWhen(false).setCategory(Notification.CATEGORY_SERVICE)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.quote_mark), "今日停止", stop).build())
                .build();
    }

    static void notifyAlerts(Context context, JSONArray messages) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(AlertNotifications.CHANNEL, "行情提醒",
                NotificationManager.IMPORTANCE_DEFAULT));
        JSONObject last = messages.optJSONObject(messages.length() - 1);
        String title = messages.length() > 1 ? messages.length() + " 条行情提醒" : "行情提醒";
        Notification.Builder note = new Notification.Builder(context, AlertNotifications.CHANNEL)
                .setSmallIcon(R.drawable.quote_mark).setContentTitle(title)
                .setContentText(last.optString("name") + " · " + last.optString("body"))
                .setContentIntent(open(context, true)).setAutoCancel(true);
        if (messages.length() > 1) {
            Notification.InboxStyle lines = new Notification.InboxStyle();
            for (int i = 0; i < messages.length(); i++) {
                JSONObject item = messages.optJSONObject(i);
                lines.addLine(item.optString("name") + " · " + item.optString("body"));
            }
            note.setStyle(lines);
        }
        try {
            manager.notify(AlertNotifications.ID, note.build());
        } catch (SecurityException ignored) {
            // 系统权限被收回后仍保留应用内消息。
        }
    }

    @Override public void onTimeout(int startId, int type) {
        // 系统只给几秒钟退出，先停止服务。行情通知关闭时仍可通过后台运行渠道告知中断。
        stopSelf();
        MarketTime now = new MarketTime();
        String time = now.date + " " + now.clock;
        getSharedPreferences("listen", MODE_PRIVATE).edit().putString(TIMEOUT, time).apply();
        Log.w("ListenStock", "后台监听达到系统时限，已停止，类型 " + type);
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (!manager.areNotificationsEnabled()) return;
        Notification note = new Notification.Builder(this, CHANNEL)
                .setContentTitle("后台监听已停止")
                .setContentText("已达到系统后台运行时限，点此打开应用恢复监听")
                .setSmallIcon(R.drawable.quote_mark).setAutoCancel(true)
                .setContentIntent(open(this, false)).build();
        try {
            manager.notify(TIMEOUT_ID, note);
        } catch (SecurityException ignored) {
            // 返回应用时仍会提示。
        }
    }

    static void showLastTimeout(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("listen", MODE_PRIVATE);
        String time = prefs.getString(TIMEOUT, null);
        if (time == null) return;
        context.getSystemService(NotificationManager.class).cancel(TIMEOUT_ID);
        Toast.makeText(context, "上次监听于 " + time + " 达到系统后台时限，已中断", Toast.LENGTH_LONG).show();
        prefs.edit().remove(TIMEOUT).apply();
    }

    @Override public void onDestroy() {
        engine.serviceChanged(null);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
