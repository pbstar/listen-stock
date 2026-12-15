package com.pbstar.listenstock;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.io.IOException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import org.json.JSONException;

final class TradingCalendar {
    // 行情线程也会构造 MarketTime，整份日历替换后不再修改。
    private static volatile Map<YearMonth, String> months = Collections.emptyMap();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs;
    private String checked;
    private boolean loading;
    private long retryAt;

    TradingCalendar(Context context) {
        prefs = context.getSharedPreferences("tradingCalendar", Context.MODE_PRIVATE);
        YearMonth current = YearMonth.now(MarketTime.CHINA);
        Map<YearMonth, String> cached = new HashMap<>();
        restore(cached, current);
        restore(cached, current.plusMonths(1));
        months = cached;
        checked = cached.containsKey(current) ? prefs.getString("checked", "") : "";
    }

    private void restore(Map<YearMonth, String> cached, YearMonth month) {
        String days = prefs.getString(month.toString(), null);
        if (valid(month, days)) cached.put(month, days);
    }

    // 未发布的月份和首次离线时沿用周一至周五，避免因日历缺失停止监控。
    static boolean isTradingDay(LocalDate date) {
        if (date.getDayOfWeek().getValue() > 5) return false;
        String days = months.get(YearMonth.from(date));
        return days == null || days.charAt(date.getDayOfMonth() - 1) == '1';
    }

    private static boolean valid(YearMonth month, String days) {
        if (days == null || days.length() != month.lengthOfMonth() || !days.contains("1")) return false;
        for (int i = 0; i < days.length(); i++) {
            char flag = days.charAt(i);
            if (flag != '0' && flag != '1') return false;
            if (flag == '1' && month.atDay(i + 1).getDayOfWeek().getValue() > 5) return false;
        }
        return true;
    }

    // 每天更新一次，月末一周同时预取次月，避免跨月长假期间每天误唤醒。
    void refresh(MarketTime now, Executor workers, Runnable changed) {
        if (loading || now.date.equals(checked) || SystemClock.elapsedRealtime() < retryAt) return;
        loading = true;
        YearMonth month = YearMonth.from(now.cn);
        workers.execute(() -> {
            String current = load(month);
            boolean prefetch = current != null && month.lengthOfMonth() - now.cn.getDayOfMonth() < 7;
            String next = prefetch ? load(month.plusMonths(1)) : null;
            main.post(() -> finish(now.date, month, current, next, changed));
        });
    }

    private String load(YearMonth month) {
        try {
            String days = MarketApi.tradingDays(month);
            if (valid(month, days)) return days;
        } catch (IOException | JSONException | RuntimeException error) {
            Log.w("ListenStock", "交易日历更新失败 " + month, error);
        }
        return null;
    }

    private void finish(String date, YearMonth month, String current, String next, Runnable changed) {
        loading = false;
        if (current == null) {
            retryAt = SystemClock.elapsedRealtime() + 3_600_000L;
            return;
        }
        checked = date;
        YearMonth following = month.plusMonths(1);
        Map<YearMonth, String> updated = new HashMap<>();
        updated.put(month, current);
        if (next == null) next = months.get(following);
        if (next != null) updated.put(following, next);
        SharedPreferences.Editor edit = prefs.edit().clear().putString("checked", checked);
        updated.forEach((key, value) -> edit.putString(key.toString(), value));
        edit.apply();
        if (months.equals(updated)) return;
        months = updated;
        changed.run();
    }
}
