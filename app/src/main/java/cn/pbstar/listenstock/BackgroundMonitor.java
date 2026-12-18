package cn.pbstar.listenstock;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.PowerManager;
import android.util.Log;

final class BackgroundMonitor {
    private static final String KEY = "autoMonitor";
    private static final String PAUSED = "monitorPausedDate";
    private static final String OPEN = BuildConfig.APPLICATION_ID + ".action.OPEN_SESSION";
    private final Context context;
    private final SharedPreferences prefs;
    private final PowerManager power;
    private final PowerManager.WakeLock wake;
    private final AlarmManager alarms;
    private final PendingIntent opening;
    // 冷启动时系统可能仍持有上一次进程预约的任务。
    private long scheduled = -1;

    BackgroundMonitor(Context context) {
        this.context = context;
        prefs = context.getSharedPreferences("listen", Context.MODE_PRIVATE);
        power = context.getSystemService(PowerManager.class);
        wake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ListenStock:Monitor");
        wake.setReferenceCounted(false);
        alarms = context.getSystemService(AlarmManager.class);
        Intent intent = new Intent(context, Opening.class).setAction(OPEN);
        opening = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE);
    }

    boolean batteryAllowed() { return power.isIgnoringBatteryOptimizations(context.getPackageName()); }
    boolean exactAllowed() { return alarms.canScheduleExactAlarms(); }
    boolean allowed() { return batteryAllowed() && exactAllowed(); }
    boolean enabled() { return prefs.getBoolean(KEY, false); }
    void invalidate() { scheduled = -1; }

    void setEnabled(boolean value) {
        prefs.edit().putBoolean(KEY, value).remove(PAUSED).apply();
    }

    void pause(String date) {
        prefs.edit().putString(PAUSED, date).apply();
    }

    boolean paused(MarketTime now) { return now.date.equals(prefs.getString(PAUSED, "")); }

    // 预约独立于服务生命周期，午休、收盘停服后仍可由系统唤醒。
    boolean sync(boolean monitoring, MarketTime now) {
        if (enabled() && !allowed()) setEnabled(false);
        if (!monitoring || !enabled()) {
            schedule(0);
            return false;
        }
        boolean skipToday = paused(now);
        schedule(TradingHours.nextOpening(now.cn, skipToday, TradingCalendar::isTradingDay));
        return enabled() && !skipToday && now.open;
    }

    private void schedule(long time) {
        if (scheduled == time) return;
        try {
            if (time == 0) alarms.cancel(opening);
            else alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, opening);
            scheduled = time;
        } catch (SecurityException e) {
            // 检查与预约之间，系统仍可能收回精确定时权限。
            Log.w("ListenStock", "无法预约开盘监听", e);
            setEnabled(false);
            alarms.cancel(opening);
            scheduled = 0;
        }
    }

    void keepAwake(boolean listening) {
        // 轮询正常时续期，服务异常或主线程卡住也不会无限持锁。
        if (listening) wake.acquire(30_000L);
        else if (wake.isHeld()) wake.release();
    }

    public static final class Opening extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            MarketEngine engine = ((ListenApp) context.getApplicationContext()).engine;
            // 开机广播只能恢复预约，不从中启动 dataSync 前台服务。
            engine.restoreSchedule(OPEN.equals(intent.getAction()));
        }
    }
}
