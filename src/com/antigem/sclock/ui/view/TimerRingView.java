package com.antigem.sclock.ui.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import java.util.Locale;

public class TimerRingView extends View {
    private long totalMs = 60000;
    private long remainingMs = 60000;
    private boolean running = false;
    private boolean compact = false;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint headPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();
    private final Matrix gradMatrix = new Matrix();

    public TimerRingView(Context ctx) {
        super(ctx);
        init();
    }

    public TimerRingView(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        init();
    }

    private void init() {
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setColor(Color.parseColor("#282B36"));

        progressPaint.setStyle(Paint.Style.STROKE);
        progressPaint.setStrokeCap(Paint.Cap.ROUND);

        headPaint.setStyle(Paint.Style.FILL);
        haloPaint.setStyle(Paint.Style.FILL);

        textPaint.setColor(Color.parseColor("#F5F6FA"));
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
    }

    public void setCompact(boolean compact) {
        this.compact = compact;
        invalidate();
    }

    public void setProgress(long totalMs, long remainingMs, boolean isRunning) {
        this.totalMs = Math.max(1, totalMs);
        this.remainingMs = Math.max(0, remainingMs);
        this.running = isRunning;
        invalidate();
    }

    public void setProgress(long totalMs, long remainingMs) {
        setProgress(totalMs, remainingMs, this.running);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float density = getResources().getDisplayMetrics().density;
        float stroke = (compact ? 4.5f : 8.5f) * density;
        float pad = stroke + (compact ? 4f : 14f) * density;
        float size = Math.min(w, h) - pad * 2f;
        float cx = w / 2f;
        float cy = h / 2f;
        float radius = size / 2f;
        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius);

        trackPaint.setStrokeWidth(stroke);
        progressPaint.setStrokeWidth(stroke);

        boolean urgent = running && remainingMs > 0 && remainingMs <= 10000;
        int cStart = urgent ? Color.parseColor("#FF8A65") : Color.parseColor("#5464F2");
        int cEnd = urgent ? Color.parseColor("#FF5252") : Color.parseColor("#8FA0FF");

        canvas.drawOval(arcRect, trackPaint);

        float frac = Math.max(0f, Math.min(1f, (float) remainingMs / (float) totalMs));
        float sweep = 360f * frac;

        if (sweep > 0.5f) {
            SweepGradient sg = new SweepGradient(cx, cy, new int[]{cStart, cEnd, cEnd}, new float[]{0f, 0.7f, 1f});
            gradMatrix.setRotate(-90f, cx, cy);
            sg.setLocalMatrix(gradMatrix);
            progressPaint.setShader(sg);
            canvas.drawArc(arcRect, -90f, sweep, false, progressPaint);

            if (!compact) {
                double tipRad = Math.toRadians(-90f + sweep);
                float tx = (float) (cx + Math.cos(tipRad) * radius);
                float ty = (float) (cy + Math.sin(tipRad) * radius);
                if (running) {
                    float pulse = (float) (1.0 + 0.28 * Math.sin(System.currentTimeMillis() / 170.0));
                    haloPaint.setColor(urgent ? Color.argb(75, 255, 82, 82) : Color.argb(75, 143, 160, 255));
                    canvas.drawCircle(tx, ty, 10f * density * pulse, haloPaint);
                }
                headPaint.setColor(cEnd);
                canvas.drawCircle(tx, ty, 5f * density, headPaint);
            }
        }

        if (!compact) {
            long sec = (remainingMs + 999) / 1000;
            long hr = sec / 3600;
            long m = (sec % 3600) / 60;
            long s = sec % 60;
            String label = String.format(Locale.US, "%02d:%02d:%02d", hr, m, s);

            textPaint.setTextSize(40f * density);
            textPaint.setColor(urgent ? Color.parseColor("#FF8A80") : Color.parseColor("#F5F6FA"));
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float y = cy - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(label, cx, y, textPaint);
        }
    }
}
