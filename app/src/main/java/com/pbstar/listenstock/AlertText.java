package com.pbstar.listenstock;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalTime;

final class AlertText {
    private AlertText() {}

    static String daily(double pct) {
        if (pct == 0) return "当前持平";
        return (pct > 0 ? "当前涨幅" : "当前跌幅") + number(Math.abs(pct)) + "%";
    }

    static String direction(double move) {
        return move > 0 ? "快速拉升" : "快速下挫";
    }

    static String group(String key) {
        return "indices".equals(key) ? "大盘" : "sectors".equals(key) ? "板块" : "自选";
    }

    static String opening(long timestamp) {
        LocalTime time = Instant.ofEpochMilli(timestamp).atZone(MarketTime.CHINA).toLocalTime();
        int hour = time.getHour(), minute = time.getMinute();
        String clock = hour < 12 ? "上午" + hour : hour == 12 ? "中午12" : "下午" + (hour - 12);
        String minutes = minute == 0 ? "" : (minute < 10 ? "零" : "") + minute + "分";
        return clock + "点" + minutes + "，行情播报。";
    }

    static String alarm(boolean above, double target, double price, boolean index) {
        String unit = index ? "点" : "元";
        String level = number(target) + unit;
        if (price == target) return (above ? "已涨至" : "已跌至") + level;
        return (above ? "已突破" : "已跌破") + level + (index ? "，现报" : "，现价") + number(price) + unit;
    }

    static String money(double value) {
        boolean useYi = value >= 1e8;
        BigDecimal amount = BigDecimal.valueOf(value).movePointLeft(useYi ? 8 : 4);
        return amount.setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + (useYi ? "亿" : "万");
    }

    private static String number(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }
}
