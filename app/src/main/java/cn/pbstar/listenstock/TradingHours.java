package cn.pbstar.listenstock;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.function.Predicate;

final class TradingHours {
    static final int AUCTION = 555, MORNING = 570, AFTERNOON = 780;
    static final int BREAK = 691, CLOSE = 901;

    private TradingHours() {}

    static boolean open(int minute) {
        return (minute >= AUCTION && minute < BREAK) || (minute >= AFTERNOON && minute < CLOSE);
    }

    static long sessionStart(ZonedDateTime now, int minute) {
        if (!open(minute) || minute < MORNING) return 0;
        return atMinute(now, minute < AFTERNOON ? MORNING : AFTERNOON);
    }

    private static long atMinute(ZonedDateTime date, int minute) {
        return date.with(LocalTime.ofSecondOfDay(minute * 60L)).toInstant().toEpochMilli();
    }

    // 盘中启用或改间隔后重新计时。轮询迟到时只播最近一期。
    static long deadline(long now, long sessionStart, long since, int minutes) {
        if (sessionStart == 0 || minutes <= 0) return 0;
        long start = Math.max(sessionStart, since);
        long interval = minutes * 60_000L;
        long elapsed = now - start;
        return elapsed < interval ? 0 : start + elapsed / interval * interval;
    }

    // 每次只预约下一场。早盘手动停止时，跳过当天午盘。
    static long nextOpening(ZonedDateTime now, boolean skipToday, Predicate<LocalDate> tradingDay) {
        int minute = now.toLocalTime().toSecondOfDay() / 60;
        if (!skipToday && minute < AFTERNOON && tradingDay.test(now.toLocalDate())) {
            return atMinute(now, minute < AUCTION ? AUCTION : AFTERNOON);
        }
        do { now = now.plusDays(1); } while (!tradingDay.test(now.toLocalDate()));
        return atMinute(now, AUCTION);
    }
}
