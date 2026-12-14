package com.pbstar.listenstock;

import java.util.ArrayDeque;
import java.util.Deque;
import org.json.JSONException;
import org.json.JSONObject;

// 每个代码独立维护真实报价时间的滑动窗口，重复轮询同一笔报价不计作新样本。
final class RapidMoves {
    private static final int SHORT = 30, LONG = 60, TOLERANCE = 5;
    private static final int COOLDOWN = 60;
    private static final Limits INDEX = new Limits(0.2, 0.3);
    private static final Limits SECTOR = new Limits(0.5, 0.8);
    private static final Limits STOCK = new Limits(1.0, 1.5);
    private final Deque<Sample> samples = new ArrayDeque<>();

    private int nextRise, nextFall;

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

    double check(int time, double price, String group) {
        if (time <= 0 || !Double.isFinite(price) || price <= 0) return 0;
        Sample last = samples.peekLast();
        if (last != null && time <= last.time) return 0;
        if (last != null && time - last.time > 15) samples.clear();
        samples.addLast(new Sample(time, price));
        while (time - samples.getFirst().time > LONG + TOLERANCE) samples.removeFirst();

        Limits limits = "indices".equals(group) ? INDEX : "sectors".equals(group) ? SECTOR : STOCK;
        // 同一笔报价最多提醒一次，两个窗口走势相反时也以最近 30 秒为准。
        double recent = detect(time, price, SHORT, limits.halfMinute);
        double move = recent != 0 ? recent : detect(time, price, LONG, limits.minute);
        // 冷却只限制提醒，仍持续采样，反向异动独立计时。
        if (move == 0 || time < (move > 0 ? nextRise : nextFall)) return 0;
        if (move > 0) nextRise = time + COOLDOWN;
        else nextFall = time + COOLDOWN;
        return move;
    }

    private double detect(int time, double price, int seconds, double threshold) {
        Sample baseline = null;
        for (Sample sample : samples) {
            int age = time - sample.time;
            if (age < seconds) break;
            if (age <= seconds + TOLERANCE) baseline = sample;
        }
        if (baseline == null) return 0;
        double move = (price - baseline.price) * 100 / baseline.price;
        return Math.abs(move) + 1e-9 >= threshold ? move : 0;
    }
}
