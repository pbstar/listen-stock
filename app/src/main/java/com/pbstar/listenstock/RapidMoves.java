package com.pbstar.listenstock;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

// 每个代码独立维护真实报价时间的滑动窗口，重复轮询同一笔报价不计作新样本。
final class RapidMoves {
    static final double INDEX = 0.3, SECTOR = 0.8, STOCK = 1.5;
    private static final int WINDOW = 60, COOLDOWN = 300;
    private final Deque<Sample> samples = new ArrayDeque<>();
    private Sample baseline;
    private int lastRise = -COOLDOWN, lastFall = -COOLDOWN;

    private static class Sample {
        final int time;
        final double price;
        Sample(int time, double price) {
            this.time = time;
            this.price = price;
        }
    }

    static JSONObject thresholds() throws JSONException {
        return new JSONObject().put("indices", INDEX).put("sectors", SECTOR).put("mine", STOCK);
    }

    String check(int time, double price, double threshold) {
        if (time <= 0 || price <= 0) return "";
        Sample last = samples.peekLast();
        if (last != null && time <= last.time) return "";
        // 网络中断、午休后重新积累样本，不把缺失区间的变化算成快速涨跌。
        if (last != null && time - last.time > 15) {
            samples.clear();
            baseline = null;
        }
        samples.addLast(new Sample(time, price));
        // 取一分钟前最后一笔报价，允许一个轮询周期的时间差。
        while (time - samples.getFirst().time >= WINDOW) baseline = samples.removeFirst();
        if (baseline == null || time - baseline.time > WINDOW + 5) return "";
        double move = (price - baseline.price) * 100 / baseline.price;
        if (Math.abs(move) + 1e-9 < threshold) return "";
        boolean up = move > 0;
        if (time - (up ? lastRise : lastFall) < COOLDOWN) return "";
        if (up) lastRise = time;
        else lastFall = time;
        return String.format(Locale.ROOT, "近1分钟快速%s%.2f%%，现价 %s",
                up ? "上涨" : "下跌", Math.abs(move), price);
    }
}
