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

    // 每次只预约下一场。早盘手动停止时，跳过当天午盘。
    static long nextOpening(ZonedDateTime now, boolean skipToday, Predicate<LocalDate> tradingDay) {
        LocalDate date = now.toLocalDate();
        int minute = now.toLocalTime().toSecondOfDay() / 60;
        int opening = AUCTION;
        if (skipToday || minute >= AFTERNOON || !tradingDay.test(date)) {
            do { date = date.plusDays(1); } while (!tradingDay.test(date));
        } else if (minute >= AUCTION) {
            opening = AFTERNOON;
        }
        return date.atTime(LocalTime.ofSecondOfDay(opening * 60L)).atZone(now.getZone()).toInstant().toEpochMilli();
    }
}
