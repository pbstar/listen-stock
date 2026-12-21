package cn.pbstar.listenstock;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.function.Predicate;

public final class RulesTest {
    public static void main(String[] args) {
        quoteAge();
        usQuoteAge();
        alarms();
        output();
        sessions();
        timedReports();
        openings();
    }

    private static void sessions() {
        assert !TradingHours.open(-1);
        assert !TradingHours.open(9 * 60 + 14);
        assert TradingHours.open(9 * 60 + 15);
        assert TradingHours.open(11 * 60 + 30);
        assert !TradingHours.open(11 * 60 + 31);
        assert !TradingHours.open(12 * 60 + 59);
        assert TradingHours.open(13 * 60);
        assert TradingHours.open(15 * 60);
        assert !TradingHours.open(15 * 60 + 1);
    }

    private static void timedReports() {
        ZonedDateTime day = ZonedDateTime.parse("2026-12-18T00:00:00+08:00[Asia/Shanghai]");
        long morning = day.plusHours(9).plusMinutes(30).toInstant().toEpochMilli();
        long afternoon = day.plusHours(13).toInstant().toEpochMilli();
        assert TradingHours.sessionStart(day, -1) == 0;
        assert TradingHours.sessionStart(day, 9 * 60 + 29) == 0;
        assert TradingHours.sessionStart(day, 9 * 60 + 30) == morning;
        assert TradingHours.sessionStart(day, 12 * 60) == 0;
        assert TradingHours.sessionStart(day, 13 * 60) == afternoon;
        assert TradingHours.sessionStart(day, 15 * 60 + 1) == 0;
        long interval = 15 * 60_000L;
        assert TradingHours.deadline(morning, 0, 0, 15) == 0;
        assert TradingHours.deadline(morning, morning, 0, 0) == 0;
        assert TradingHours.deadline(morning + interval - 1, morning, 0, 15) == 0;
        assert TradingHours.deadline(morning + interval, morning, 0, 15) == morning + interval;
        assert TradingHours.deadline(morning + 3 * interval + 123, morning, 0, 15) == morning + 3 * interval;
        assert TradingHours.deadline(afternoon, afternoon, morning, 15) == 0;
        long changed = afternoon + 60_000;
        assert TradingHours.deadline(afternoon + interval, afternoon, changed, 15) == 0;
        assert TradingHours.deadline(changed + interval, afternoon, changed, 15) == changed + interval;
    }

    private static void openings() {
        ZonedDateTime day = ZonedDateTime.parse("2026-12-18T00:00:00+08:00[Asia/Shanghai]");
        Predicate<LocalDate> trading = date -> date.getDayOfWeek().getValue() <= 5
                && !date.equals(day.plusDays(3).toLocalDate());
        ZonedDateTime morning = day.plusHours(9).plusMinutes(15);
        ZonedDateTime afternoon = day.plusHours(13);
        long next = morning.plusDays(4).toInstant().toEpochMilli();
        assert TradingHours.nextOpening(morning.minusSeconds(1), false, trading) == morning.toInstant().toEpochMilli();
        assert TradingHours.nextOpening(morning, false, trading) == afternoon.toInstant().toEpochMilli();
        assert TradingHours.nextOpening(day.plusHours(12), false, trading) == afternoon.toInstant().toEpochMilli();
        assert TradingHours.nextOpening(morning, true, trading) == next;
        assert TradingHours.nextOpening(afternoon, false, trading) == next;
        assert TradingHours.nextOpening(day.plusHours(16), false, trading) == next;
        assert TradingHours.nextOpening(day.plusDays(1), false, trading) == next;
        assert TradingHours.nextOpening(day.plusDays(3).plusHours(10), false, trading) == next;
    }

    private static void quoteAge() {
        ZonedDateTime time = ZonedDateTime.parse("2026-12-16T13:00:30+08:00[Asia/Shanghai]");
        long now = time.toInstant().toEpochMilli();
        long opening = QuoteTime.parse("2026-12-16 13:00:00", time.getZone());
        assert opening == now - 30_000;
        assert !QuoteTime.accept(now - 1, now, now);
        assert QuoteTime.accept(now, now, now);
        assert QuoteTime.accept(now, now, now + 6_000);
        assert !QuoteTime.accept(now + 60_000, now, 0);
        assert QuoteTime.fresh(opening, now, opening);
        assert !QuoteTime.fresh(opening - 1, now, opening);
        assert QuoteTime.fresh(now - 60_000, now, 0);
        assert !QuoteTime.fresh(now - 60_001, now, 0);
        assert !QuoteTime.fresh(now + 5_001, now, 0);
        assert !QuoteTime.fresh(QuoteTime.parse("bad", time.getZone()), now, 0);
    }

    private static void usQuoteAge() {
        ZonedDateTime now = ZonedDateTime.parse("2027-01-04T10:00:00+08:00[Asia/Shanghai]");
        assert QuoteTime.recentUs("2026-12-31 23:30:00", now);
        assert QuoteTime.recentUs("2026-12-28 10:00:00", now);
        assert !QuoteTime.recentUs("2026-12-28 09:59:59", now);
        assert !QuoteTime.recentUs("2026-01-04 10:00:00", now);
        assert QuoteTime.recentUs("2027-01-04 10:05:00", now);
        assert !QuoteTime.recentUs("2027-01-04 10:05:01", now);
        assert !QuoteTime.recentUs("2026-12-32 10:00:00", now);
        assert !QuoteTime.recentUs("", now);
    }

    private static void alarms() {
        assert !QuoteTime.reached(999, 1000, 12, 10, true);
        assert QuoteTime.reached(1000, 1000, 10, 10, true);
        assert QuoteTime.reached(1001, 1000, 10, 10, false);
        assert !QuoteTime.reached(1001, 1000, 11, 10, false);
        assert !QuoteTime.reached(1001, 1000, 9, 10, true);
        assert !QuoteTime.reached(1001, 1000, Double.NaN, 10, false);
        assert QuoteTime.reached(1001, 0, 9, 10, false);
    }

    private static void output() {
        assert Playback.choose(true, true, false, true) == Playback.SPEAK;
        assert Playback.choose(true, false, false, true) == Playback.WAIT;
        assert Playback.choose(true, false, true, false) == Playback.WAIT;
        assert Playback.choose(true, false, true, true) == Playback.DISPLAY;
        assert Playback.choose(false, false, false, true) == Playback.DISPLAY;
    }
}
