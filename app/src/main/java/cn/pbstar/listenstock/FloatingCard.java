package cn.pbstar.listenstock;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import java.util.function.IntConsumer;

import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

final class FloatingCard extends LinearLayout {
    private final int slop;
    private final InsetDrawable expandedBackground;
    private float start;
    private int top;
    private boolean moved, dragging;

    private final TickerText content;
    private final ImageView collapse;
    private IntConsumer move;
    private Runnable toggle;

    FloatingCard(Context context) {
        super(context);
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        // 只缩小可见部分，保留 38dp 的点击和拖动区域。
        int inset = dp(2);
        expandedBackground = new InsetDrawable(background(), inset);
        setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(context);
        // 桌面图标的形状由系统决定，浮窗单独使用圆形背景。
        GradientDrawable circle = (GradientDrawable) context.getDrawable(R.drawable.launcher_background).mutate();
        circle.setShape(GradientDrawable.OVAL);
        icon.setBackground(new InsetDrawable(circle, inset));
        icon.setImageResource(R.drawable.quote_mark);
        int padding = inset + dp(4);
        icon.setPadding(padding, padding, padding, padding);
        icon.setContentDescription("摸鱼听盘");
        addView(icon, dp(38), dp(38));
        content = new TickerText(context);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1);
        layout.setMargins(dp(8) - inset, dp(5), 0, dp(5));
        addView(content, layout);
        collapse = new ImageView(context);
        collapse.setImageResource(R.drawable.collapse);
        collapse.setScaleType(ImageView.ScaleType.CENTER);
        addView(collapse, dp(38), dp(38));
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        // 折叠后只保留图标的触摸区域，展开时留出两侧边距。
        int width = Math.min(MeasureSpec.getSize(widthSpec) - dp(24), dp(460));
        if (expanded() && width > dp(60)) {
            widthSpec = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY);
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    void bind(Runnable toggle, IntConsumer move) {
        this.toggle = toggle;
        this.move = move;
        setClickable(true);
    }

    @Override public boolean performClick() {
        super.performClick();
        if (toggle == null) return false;
        toggle.run();
        return true;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        WindowManager.LayoutParams layout = (WindowManager.LayoutParams) getLayoutParams();
        float y = event.getRawY();
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            start = y;
            top = layout.y;
            moved = false;
            dragging = !expanded();
        } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            int dy = Math.round(y - start);
            if (!moved && Math.abs(dy) < slop) return true;
            moved = true;
            if (dragging && move != null) move.accept(top + dy);
            else if (expanded() && dy < -dp(20)) performClick();
        } else if (event.getActionMasked() == MotionEvent.ACTION_UP && !moved) performClick();
        return true;
    }

    private boolean expanded() { return content.getVisibility() == VISIBLE; }
    void follow(int offset) { content.follow(offset); }
    void clear() { content.clear(); }

    void render(String text, boolean folded, long startedAt, long duration, int position) {
        boolean expanded = text != null && !folded;
        setBackground(expanded ? expandedBackground : null);
        // 背景的内缩不计入布局，避免展开时把浮窗重新撑高。
        setPadding(0, 0, 0, 0);
        setContentDescription(text == null ? "查看听盘消息" : folded ? "展开播报" : "收起播报");
        content.setVisibility(expanded ? VISIBLE : GONE);
        collapse.setVisibility(content.getVisibility());
        if (expanded) content.show(text, startedAt, duration, position);
        else content.clear();
    }

    private GradientDrawable background() {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(0xb3ffffff);
        shape.setCornerRadius(dp(24));
        shape.setStroke(dp(1), 0xffe9eaf3);
        return shape;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
