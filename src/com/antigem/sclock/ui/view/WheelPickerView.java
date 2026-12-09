package com.antigem.sclock.ui.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.widget.OverScroller;

import java.util.Locale;

public class WheelPickerView extends View {
    public interface OnValueChangeListener {
        void onValueChanged(int newValue);
    }

    private int minVal = 0;
    private int maxVal = 59;
    private int value = 0;
    private int animatingTarget = -1;
    private float scrollOffsetPx = 0f;
    private float itemHeightPx = 1f;
    private OverScroller scroller;
    private boolean wasFlinging = false;
    private VelocityTracker velocityTracker;
    private float lastY = 0f;
    private boolean dragging = false;
    private int lastReportedValue = -1;
    private OnValueChangeListener listener;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public WheelPickerView(Context ctx) {
        super(ctx);
        init(ctx);
    }

    public WheelPickerView(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        init(ctx);
    }

    private void init(Context ctx) {
        scroller = new OverScroller(ctx);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
    }

    public void setRange(int min, int max) {
        this.minVal = min;
        this.maxVal = max;
        setValue(Math.max(min, Math.min(max, value)));
    }

    public void setValue(int v) {
        int count = maxVal - minVal + 1;
        int norm = ((v - minVal) % count + count) % count + minVal;
        this.value = norm;
        this.lastReportedValue = norm;
        this.animatingTarget = -1;
        if (itemHeightPx > 1f) {
            scrollOffsetPx = (norm - minVal) * itemHeightPx;
        }
        invalidate();
    }

    public void animateToValue(int targetVal) {
        int count = maxVal - minVal + 1;
        int norm = ((targetVal - minVal) % count + count) % count + minVal;
        if (itemHeightPx <= 1f) {
            setValue(norm);
            return;
        }
        int curIdx = Math.round(scrollOffsetPx / itemHeightPx);
        int curNorm = ((curIdx % count) + count) % count + minVal;
        int diff = norm - curNorm;
        if (diff > count / 2) diff -= count;
        if (diff < -count / 2) diff += count;
        if (diff == 0) {
            setValue(norm);
            return;
        }
        if (!scroller.isFinished()) scroller.abortAnimation();
        wasFlinging = false;
        animatingTarget = norm;
        int startY = Math.round(scrollOffsetPx);
        int targetY = Math.round((curIdx + diff) * itemHeightPx);
        scroller.startScroll(0, startY, 0, targetY - startY, 320);
        postInvalidateOnAnimation();
    }

    public int getValue() {
        if (animatingTarget >= minVal && animatingTarget <= maxVal) {
            return animatingTarget;
        }
        return value;
    }

    public void setOnValueChangeListener(OnValueChangeListener l) {
        this.listener = l;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        itemHeightPx = Math.max(40f, h / 3f);
        scrollOffsetPx = (value - minVal) * itemHeightPx;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0 || itemHeightPx <= 1f) return;

        int count = maxVal - minVal + 1;
        float centerY = h / 2f;
        float exactIdx = scrollOffsetPx / itemHeightPx;
        int baseIdx = (int) Math.floor(exactIdx);
        float frac = exactIdx - baseIdx;

        float density = getResources().getDisplayMetrics().density;
        float maxTextPx = 44f * density;
        float minTextPx = 27f * density;

        for (int rel = -2; rel <= 2; rel++) {
            int idx = baseIdx + rel;
            float dist = (rel - frac);
            float y = centerY + dist * itemHeightPx;
            if (y < -itemHeightPx || y > h + itemHeightPx) continue;

            float absDist = Math.min(1.5f, Math.abs(dist));
            float t = Math.max(0f, 1f - absDist);
            float textSize = minTextPx + (maxTextPx - minTextPx) * (t * t);
            int alpha = Math.round(70 + 185 * (t * t));

            int wrapped = ((idx % count) + count) % count + minVal;
            String label = String.format(Locale.US, "%02d", wrapped);

            paint.setTextSize(textSize);
            paint.setColor(Color.argb(alpha, 245, 246, 250));
            Paint.FontMetrics fm = paint.getFontMetrics();
            float baseline = y - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(label, w / 2f, baseline, paint);
        }
    }

    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollOffsetPx = scroller.getCurrY();
            updateCurrentFromOffset();
            postInvalidateOnAnimation();
        } else if (wasFlinging) {
            wasFlinging = false;
            snapToNearest();
        } else if (animatingTarget >= minVal && animatingTarget <= maxVal) {
            value = animatingTarget;
            animatingTarget = -1;
        }
    }

    private void updateCurrentFromOffset() {
        if (itemHeightPx <= 1f) return;
        int count = maxVal - minVal + 1;
        int idx = Math.round(scrollOffsetPx / itemHeightPx);
        int wrapped = ((idx % count) + count) % count + minVal;
        if (wrapped != value) {
            value = wrapped;
            if (wrapped != lastReportedValue) {
                lastReportedValue = wrapped;
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                if (listener != null) listener.onValueChanged(value);
            }
        }
    }

    private void snapToNearest() {
        if (itemHeightPx <= 1f) return;
        int idx = Math.round(scrollOffsetPx / itemHeightPx);
        int targetY = Math.round(idx * itemHeightPx);
        int curY = Math.round(scrollOffsetPx);
        if (targetY != curY) {
            scroller.startScroll(0, curY, 0, targetY - curY, 180);
            postInvalidateOnAnimation();
        } else {
            updateCurrentFromOffset();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain();
        velocityTracker.addMovement(event);

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                if (!scroller.isFinished()) scroller.abortAnimation();
                animatingTarget = -1;
                wasFlinging = false;
                lastY = event.getY();
                dragging = false;
                return true;

            case MotionEvent.ACTION_MOVE:
                float dy = lastY - event.getY();
                if (Math.abs(dy) > 3f) dragging = true;
                scrollOffsetPx += dy;
                lastY = event.getY();
                updateCurrentFromOffset();
                invalidate();
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                velocityTracker.computeCurrentVelocity(1000, 8000);
                float vy = velocityTracker.getYVelocity();
                velocityTracker.recycle();
                velocityTracker = null;

                if (!dragging && event.getActionMasked() == MotionEvent.ACTION_UP) {
                    float relY = event.getY() - getHeight() / 2f;
                    if (Math.abs(relY) > itemHeightPx * 0.45f) {
                        int step = relY > 0 ? 1 : -1;
                        int curIdx = Math.round(scrollOffsetPx / itemHeightPx);
                        int targetY = Math.round((curIdx + step) * itemHeightPx);
                        scroller.startScroll(0, Math.round(scrollOffsetPx), 0, targetY - Math.round(scrollOffsetPx), 200);
                        postInvalidateOnAnimation();
                        return true;
                    }
                }

                if (Math.abs(vy) > 250f) {
                    int startY = Math.round(scrollOffsetPx);
                    wasFlinging = true;
                    scroller.fling(0, startY, 0, Math.round(-vy), 0, 0,
                            startY - Math.round(itemHeightPx * 30),
                            startY + Math.round(itemHeightPx * 30));
                    postInvalidateOnAnimation();
                } else {
                    snapToNearest();
                }
                return true;
        }
        return super.onTouchEvent(event);
    }
}
