package cn.pbstar.listenstock;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.concurrent.TimeUnit;

final class QuoteTime {
    private static final long MAX_LAG_MS = 60_000L;
    private static final long CLOCK_SKEW_MS = 5_000L;

    private QuoteTime() {}

    static long parse(String timestamp, ZoneId zone) {
        try {
            return LocalDateTime.parse(timestamp.replace(' ', 'T')).atZone(zone).toInstant().toEpochMilli();
        } catch (DateTimeParseException e) {
            return 0;
        }
    }

    // 异常未来时间不能写进缓存，否则会阻止后续正常报价。
    static boolean accept(long quoted, long now, long previous) {
        return quoted > 0 && quoted - now <= CLOCK_SKEW_MS && (previous - now > CLOCK_SKEW_MS || quoted >= previous);
    }

    static boolean fresh(long quoted, long now, long sessionStart) {
        return quoted >= sessionStart && accept(quoted, now, 0) && now - quoted <= MAX_LAG_MS;
    }

    // 新浪美股第 4 列为北京时间。保留连休前的收盘价，排除长期停更的历史报价。
    static boolean recentUs(String timestamp, ZonedDateTime nowChina) {
        long quoted = parse(timestamp, nowChina.getZone());
        long age = nowChina.toInstant().toEpochMilli() - quoted;
        return quoted > 0 && age >= -TimeUnit.MINUTES.toMillis(5) && age <= TimeUnit.DAYS.toMillis(7);
    }

    static boolean reached(long quoted, long created, double price, double target, boolean above) {
        return quoted >= created && price > 0 && Double.isFinite(price) && (above ? price >= target : price <= target);
    }
}
