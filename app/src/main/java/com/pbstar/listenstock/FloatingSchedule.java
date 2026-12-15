package com.pbstar.listenstock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;

// 无有效监控时，后台行情轮询会停止，浮窗仍需按交易时段自动显隐。
final class FloatingSchedule extends BroadcastReceiver {
    private final Context app;
    private final Runnable changed;
    private boolean active;

    FloatingSchedule(Context app, Runnable changed) {
        this.app = app;
        this.changed = changed;
    }

    void setActive(boolean value) {
        if (active == value) return;
        if (value) {
            IntentFilter filter = new IntentFilter(Intent.ACTION_TIME_TICK);
            filter.addAction(Intent.ACTION_TIME_CHANGED);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            app.registerReceiver(this, filter);
        } else {
            app.unregisterReceiver(this);
        }
        active = value;
        changed.run();
    }

    boolean shouldShow(boolean playing) {
        return active && (playing || new MarketTime().open);
    }

    @Override public void onReceive(Context context, Intent intent) {
        changed.run();
    }
}
