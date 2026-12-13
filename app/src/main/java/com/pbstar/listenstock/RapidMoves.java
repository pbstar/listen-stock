package com.pbstar.listenstock;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

// 每个代码独立维护真实报价时间的滑动窗口，重复轮询同一笔报价不计作新样本。
final class RapidMoves {
    private static final int SHORT = 30, LONG = 60, TOLERANCE = 5;
    private static final Limits INDEX = new Limits(0.2, 0.3);
    private static final Limits SECTOR = new Limits(0.5, 0.8);
    private static final Limits STOCK = new Limits(1.0, 1.5);
    private final Deque<Sample> samples = new ArrayDeque<>();

    private static final class Limits {
        final double halfMinute, minute;

        Limits(double halfMinute, double minute) {
            this.halfMinute = halfMinute;
            this.minute = minute;
        }

        JSONObject json() throws JSONException {
            return new JSONObject().put("halfMinute", halfMinute).put("minute", minute);
        }
    }

    static final class Hit {
        final int seconds;
        final double move;

        Hit(int seconds, double move) {
            this.seconds = seconds;
            this.move = move;
        }
    }

    private static final class Sample {
        final int time;
        final double price;
        Sample(int time, double price) {
            this.time = time;
            this.price = price;
        }
    }

    static JSONObject thresholds() throws JSONException {
        return new JSONObject().put("indices", INDEX.json()).put("sectors", SECTOR.json()).put("mine", STOCK.json());
    }

    Hit check(int time, double price, String group) {
        if (time <= 0 || !Double.isFinite(price) || price <= 0) return null;
        Sample last = samples.peekLast();
        if (last != null && time <= last.time) return null;
        if (last != null && time - last.time > 15) samples.clear();
        samples.addLast(new Sample(time, price));
        while (time - samples.getFirst().time > LONG + TOLERANCE) samples.removeFirst();

        Limits limits = "indices".equals(group) ? INDEX : "sectors".equals(group) ? SECTOR : STOCK;
        // 同一笔报价最多提醒一次，两个窗口走势相反时也以最近 30 秒为准。
        Hit recent = detect(time, price, SHORT, limits.halfMinute);
        return recent != null ? recent : detect(time, price, LONG, limits.minute);
    }

    private Hit detect(int time, double price, int seconds, double threshold) {
        Sample baseline = null;
        for (Sample sample : samples) {
            int age = time - sample.time;
            if (age < seconds) break;
            if (age <= seconds + TOLERANCE) baseline = sample;
        }
        if (baseline == null) return null;
        double move = (price - baseline.price) * 100 / baseline.price;
        return Math.abs(move) + 1e-9 >= threshold ? new Hit(seconds, move) : null;
    }

    static String describe(int seconds, double move) {
        return String.format(Locale.ROOT, "%s%s%.2f%%", seconds == SHORT ? "30秒" : "1分钟",
                move > 0 ? "拉升" : "下挫", Math.abs(move));
    }
}
