package com.pbstar.listenstock;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Icon;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import org.json.JSONException;
import org.json.JSONObject;

// 前台服务封装示例：常驻通知、周期任务、配置同步和状态广播。
public final class ListenService extends Service {
    static final String ACTION_START = "com.pbstar.listenstock.action.START";
    static final String ACTION_STOP = "com.pbstar.listenstock.action.STOP";
    static final String ACTION_SYNC = "com.pbstar.listenstock.action.SYNC";
    static final String ACTION_STATE = "com.pbstar.listenstock.action.STATE";
    static final String EXTRA_CONFIG = "config";
    static final String EXTRA_STATE = "state";
    static final String PREFS = "background";

    private static final int NOTIFICATION_ID = 1;
    private static final String CHANNEL = "background";
    private static final long TICK_INTERVAL = 15_000;

    private static volatile boolean alive;

    static boolean alive() {
        return alive;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::onTick;

    private SharedPreferences prefs;
    private int ticks;
    private String config = "{}";
    private String status = "后台运行中";
    private boolean foreground;

    @Override public void onCreate() {
        super.onCreate();
        alive = true;
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        load();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopForeground(true);
            broadcastState(false);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!foreground) {
            startForeground(NOTIFICATION_ID, notification());
            foreground = true;
        }
        switch (action) {
            case ACTION_SYNC:
                if (intent != null && intent.getStringExtra(EXTRA_CONFIG) != null) {
                    config = intent.getStringExtra(EXTRA_CONFIG);
                    save();
                }
                broadcastState(true);
                break;
            case ACTION_START:
            default:
                ticks = 0;
                config = intent == null || intent.getStringExtra(EXTRA_CONFIG) == null
                        ? "{}" : intent.getStringExtra(EXTRA_CONFIG);
                status = "后台运行中";
                save();
                broadcastState(true);
                schedule(0);
                break;
        }
        return START_NOT_STICKY;
    }

    private void schedule(long delay) {
        main.removeCallbacks(tick);
        main.postDelayed(tick, delay);
    }

    private void onTick() {
        ticks++;
        status = "后台运行中 · 已完成 " + ticks + " 个周期";
        broadcastState(true);
        schedule(TICK_INTERVAL);
    }

    private void broadcastState(boolean running) {
        JSONObject state = new JSONObject();
        try {
            state.put("running", running);
            state.put("ticks", ticks);
            state.put("time", System.currentTimeMillis());
            state.put("status", status);
            state.put("config", config);
        } catch (JSONException ignored) { }
        String json = state.toString();
        prefs.edit().putBoolean("running", running).putString("state", json).apply();
        sendBroadcast(new Intent(ACTION_STATE).setPackage(getPackageName())
                .putExtra(EXTRA_STATE, json));
    }

    private Notification notification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "后台运行",
                NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, ListenService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL);
        return builder.setContentTitle("摸鱼听盘")
                .setContentText("正在后台运行")
                .setSmallIcon(R.drawable.quote_mark)
                .setContentIntent(open)
                .setOngoing(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.quote_mark), "停止", stop).build())
                .build();
    }

    private void save() {
        prefs.edit().putString("config", config).putBoolean("running", true).apply();
    }

    private void load() {
        config = prefs.getString("config", "{}");
    }

    @Override public void onDestroy() {
        alive = false;
        main.removeCallbacks(tick);
        prefs.edit().putBoolean("running", false).apply();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
