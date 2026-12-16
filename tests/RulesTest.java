package cn.pbstar.listenstock;

import java.time.ZonedDateTime;

public final class RulesTest {
    public static void main(String[] args) {
        quoteAge();
        usQuoteAge();
        alarms();
        output();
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
