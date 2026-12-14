package com.pbstar.listenstock;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.PowerManager;

final class ScreenOffMonitor {
    private static final String KEY = "screenOff";
    private final Context context;
    private final SharedPreferences prefs;
    private final PowerManager power;
    private final PowerManager.WakeLock wake;
    private final AlarmManager alarms;
    private final PendingIntent opening;
    private long scheduled;

    ScreenOffMonitor(Context context) {
        this.context = context;
        prefs = context.getSharedPreferences("listen", Context.MODE_PRIVATE);
        power = context.getSystemService(PowerManager.class);
        wake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ListenStock:Monitor");
        wake.setReferenceCounted(false);
        alarms = context.getSystemService(AlarmManager.class);
        opening = PendingIntent.getBroadcast(context, 0, new Intent(context, Opening.class),
                PendingIntent.FLAG_IMMUTABLE);
    }

    boolean allowed() {
        return power.isIgnoringBatteryOptimizations(context.getPackageName());
    }

    boolean enabled() {
        return prefs.getBoolean(KEY, false);
    }

    void setEnabled(boolean value) {
        prefs.edit().putBoolean(KEY, value && allowed()).apply();
    }

    void sync(boolean monitoring, MarketTime now) {
        if (enabled() && !allowed()) setEnabled(false);
        boolean active = monitoring && enabled();
        if (active && now.open) {
            // 轮询正常时续期，服务异常或主线程卡住也不会无限持锁。
            wake.acquire(30_000L);
        } else if (wake.isHeld()) {
            wake.release();
        }
        schedule(active && !now.open ? now.nextOpening() : 0);
    }

    private void schedule(long time) {
        if (scheduled == time) return;
        if (time == 0) alarms.cancel(opening);
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, opening);
        scheduled = time;
    }

    // 午休期间 CPU 可以休眠，开盘时只唤醒仍在监控的服务，不重启已停止的监控。
    public static final class Opening extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            ((ListenApp) context.getApplicationContext()).engine.resumePolling();
        }
    }
}
