package com.pbstar.listenstock;

import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;

final class MarketTime {
    static final ZoneId CHINA = ZoneId.of("Asia/Shanghai");
    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT);
    private static final int AUCTION = 555, MORNING = 570, AFTERNOON = 780;
    final ZonedDateTime cn = ZonedDateTime.now(CHINA);
    final String date = cn.toLocalDate().toString();
    final String clock = cn.format(CLOCK);
    final boolean weekday = cn.getDayOfWeek().getValue() <= 5;
    private final int minute = TradingCalendar.isTradingDay(cn.toLocalDate()) ? minutes(cn) : -1;
    final boolean open = between(AUCTION, 690) || between(AFTERNOON, 900);
    final LocalTime sessionStart = !open || minute < MORNING ? null
            : LocalTime.ofSecondOfDay((minute < AFTERNOON ? MORNING : AFTERNOON) * 60L);
    final boolean morningAuction = between(AUCTION, 565);
    final boolean auction = morningAuction || between(897, 900);
    final boolean stable = between(572, 689) || between(781, 895);
    final String cnSession = chinaSession();
    final String us = session(cn.withZoneSameInstant(NEW_YORK));

    boolean sameChinaSession(MarketTime other) {
        // 早盘和午盘都显示“盘中”，还需比较本场起点。
        return date.equals(other.date) && cnSession.equals(other.cnSession)
                && Objects.equals(sessionStart, other.sessionStart);
    }

    long nextOpening() {
        int opening = between(AUCTION, AFTERNOON - 1) ? AFTERNOON : AUCTION;
        ZonedDateTime next = cn.with(LocalTime.ofSecondOfDay(opening * 60L));
        if (!next.isAfter(cn)) next = next.plusDays(1);
        while (!TradingCalendar.isTradingDay(next.toLocalDate())) next = next.plusDays(1);
        return next.toInstant().toEpochMilli();
    }

    private String chinaSession() {
        if (between(691, AFTERNOON - 1)) return "午休";
        if (!open) return "休市";
        if (auction) return "竞价";
        return sessionStart == null ? "盘前" : "盘中";
    }

    private boolean between(int start, int end) {
        return minute >= start && minute <= end;
    }

    private static int minutes(ZonedDateTime time) {
        return time.getHour() * 60 + time.getMinute();
    }

    private static String session(ZonedDateTime time) {
        int day = time.getDayOfWeek().getValue();
        int m = minutes(time);
        if (day == 6 || (day == 7 && m < 1260)) return "休市";
        if (m < 240) return "夜盘";
        if (m < 570) return "盘前";
        if (m < 960) return "盘中";
        if (m < 1200) return "盘后";
        return day != 5 && m >= 1260 ? "夜盘" : "休市";
    }
}
