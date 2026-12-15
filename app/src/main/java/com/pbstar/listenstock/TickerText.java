package com.pbstar.listenstock;

import android.animation.ValueAnimator;
import android.content.Context;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.animation.LinearInterpolator;
import android.widget.TextView;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// 每句话只走一遍。支持进度回调的语音引擎会校准位置，其余引擎按字数估算。
final class TickerText extends TextView {
    private static final Pattern DIRECTION = Pattern.compile(
            "(?:(拉升|涨幅|涨至|突破|买入|涨停)|下挫|跌幅|跌至|跌破|卖出|跌停)(?:约?[0-9.]+[%点元万亿]?)?");
    private final ValueAnimator scroll = new ValueAnimator();
    private boolean pending;
    private int position;
    private long start, duration;

    TickerText(Context context) {
        super(context);
        setSingleLine(true);
        setEllipsize(null);
        setTextSize(15);
        setTextColor(0xff262a43);
        setMaxWidth(Math.round(400 * getResources().getDisplayMetrics().density));
        scroll.setInterpolator(new LinearInterpolator());
        scroll.addUpdateListener(a -> scrollTo((int) a.getAnimatedValue(), 0));
    }

    private static CharSequence colors(String text) {
        SpannableString value = new SpannableString(text);
        Matcher matches = DIRECTION.matcher(text);
        while (matches.find()) {
            boolean up = matches.group(1) != null;
            value.setSpan(new ForegroundColorSpan(up ? 0xffc9324e : 0xff10764f),
                    matches.start(), matches.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return value;
    }

    void show(String text, long startedAt, long millis, int offset) {
        clear();
        start = startedAt;
        duration = millis;
        position = offset;
        pending = true;
        setText(colors(text));
        requestLayout();
    }

    void follow(int offset) {
        position = offset;
        if (!pending) align();
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (pending || changed) align();
        pending = false;
    }

    private void align() {
        if (getLayout() == null || getWidth() == 0 || length() == 0) return;
        int overflow = (int) Math.ceil(getLayout().getLineWidth(0)) - getWidth();
        scroll.cancel();
        if (overflow <= 0) {
            scrollTo(0, 0);
            return;
        }
        long elapsed = SystemClock.uptimeMillis() - start;
        long travel = Math.max(1, duration - 1000);
        int target = position > 0 ? Math.round(getLayout().getPrimaryHorizontal(position)) - getWidth() / 3
                : Math.round(overflow * Math.max(0, elapsed - 500) / (float) travel);
        target = Math.min(overflow, Math.max(0, target));
        scroll.setStartDelay(0);
        if (!pending && position > 0) {
            scroll.setIntValues(getScrollX(), Math.max(getScrollX(), target));
            scroll.setDuration(160);
        } else {
            scrollTo(target, 0);
            scroll.setIntValues(target, overflow);
            scroll.setStartDelay(Math.max(0, 500 - elapsed));
            scroll.setDuration(Math.max(1, travel - Math.max(0, elapsed - 500)));
        }
        scroll.start();
    }

    void clear() {
        pending = false;
        scroll.cancel();
        scrollTo(0, 0);
        setText("");
    }
}
