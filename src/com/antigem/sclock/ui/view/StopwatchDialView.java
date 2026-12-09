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

public class StopwatchDialView extends View {
    private long elapsedMs = 0;
    private boolean running = false;

    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trailPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bezelRect = new RectF();
    private final Matrix gradientMatrix = new Matrix();

    public StopwatchDialView(Context ctx) {
        super(ctx);
        init();
    }

    public StopwatchDialView(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        init();
    }

    private void init() {
        circlePaint.setColor(Color.parseColor("#21242D"));
        circlePaint.setStyle(Paint.Style.FILL);

        ringBorderPaint.setStyle(Paint.Style.STROKE);
        ringBorderPaint.setColor(Color.parseColor("#2E3240"));

        trailPaint.setStyle(Paint.Style.STROKE);
        trailPaint.setStrokeCap(Paint.Cap.ROUND);

        tickPaint.setStrokeCap(Paint.Cap.ROUND);

        handPaint.setColor(Color.parseColor("#8FA0FF"));
        handPaint.setStrokeCap(Paint.Cap.ROUND);

        dotPaint.setColor(Color.parseColor("#7C8EFF"));
        dotPaint.setStyle(Paint.Style.FILL);

        glowPaint.setColor(Color.argb(65, 99, 115, 250));
        glowPaint.setStyle(Paint.Style.FILL);

        textPaint.setColor(Color.parseColor("#F5F6FA"));
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
    }

    public void setState(long ms, boolean isRunning) {
        this.elapsedMs = Math.max(0, ms);
        this.running = isRunning;
        invalidate();
    }

    public void setElapsedMs(long ms) {
        this.elapsedMs = Math.max(0, ms);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float cx = w / 2f;
        float cy = h / 2f;
        float outerR = Math.min(w, h) * 0.455f;
        float innerR = outerR * 0.78f;
        float bezelR = (outerR + innerR) * 0.5f;
        float density = getResources().getDisplayMetrics().density;

        // Inner recessed dial (digits stay 100% clear inside!)
        canvas.drawCircle(cx, cy, innerR, circlePaint);
        ringBorderPaint.setStrokeWidth(1.2f * density);
        canvas.drawCircle(cx, cy, innerR, ringBorderPaint);

        double progressFrac = (elapsedMs % 60000L) / 60000.0;
        float angleDeg = (float) (progressFrac * 360.0 - 90.0);
        double secAngleRad = Math.toRadians(angleDeg);

        // 60 radial ticks with proximity glow around pointer
        for (int i = 0; i < 60; i++) {
            float tickDeg = i * 6f - 90f;
            double rad = Math.toRadians(tickDeg);
            boolean major = (i % 5 == 0);
            float diffDeg = Math.abs(((tickDeg - angleDeg + 540f) % 360f) - 180f);
            float prox = (elapsedMs > 0) ? Math.max(0f, 1f - diffDeg / 24f) : 0f;

            float r1 = outerR;
            float baseLen = (major ? 10f : 5.5f) * density;
            float r2 = outerR - baseLen - prox * 3.5f * density;
            tickPaint.setStrokeWidth((major ? 2.1f : 1.3f) * density);

            if (prox > 0.25f) {
                int r = Math.round(143 + 80 * (1f - prox));
                int g = Math.round(160 + 60 * (1f - prox));
                tickPaint.setColor(Color.rgb(r, g, 255));
            } else {
                tickPaint.setColor(major ? Color.parseColor("#B6BCCB") : Color.parseColor("#5A6070"));
            }
            canvas.drawLine(
                    (float) (cx + Math.cos(rad) * r1),
                    (float) (cy + Math.sin(rad) * r1),
                    (float) (cx + Math.cos(rad) * r2),
                    (float) (cy + Math.sin(rad) * r2),
                    tickPaint
            );
        }

        // Outer pointer strictly in bezel band (innerR .. outerR) — NEVER overlaps center digits!
        float pStart = innerR + 2f * density;
        float pEnd = outerR + 3f * density;
        float sx = (float) (cx + Math.cos(secAngleRad) * pStart);
        float sy = (float) (cy + Math.sin(secAngleRad) * pStart);
        float ex = (float) (cx + Math.cos(secAngleRad) * pEnd);
        float ey = (float) (cy + Math.sin(secAngleRad) * pEnd);

        handPaint.setStrokeWidth(2.8f * density);
        canvas.drawLine(sx, sy, ex, ey, handPaint);

        float dotX = (float) (cx + Math.cos(secAngleRad) * bezelR);
        float dotY = (float) (cy + Math.sin(secAngleRad) * bezelR);
        if (running) {
            float pulse = (float) (1.0 + 0.25 * Math.sin(System.currentTimeMillis() / 160.0));
            canvas.drawCircle(dotX, dotY, 8.5f * density * pulse, glowPaint);
        }
        canvas.drawCircle(dotX, dotY, 4.4f * density, dotPaint);

        // Digital readout cleanly inside inner circle
        long totalCs = elapsedMs / 10;
        long cs = totalCs % 100;
        long totalSec = totalCs / 100;
        long s = totalSec % 60;
        long m = (totalSec / 60) % 60;
        long hr = totalSec / 3600;
        String text = hr > 0
                ? String.format(Locale.US, "%d:%02d:%02d,%02d", hr, m, s, cs)
                : String.format(Locale.US, "%02d:%02d,%02d", m, s, cs);

        textPaint.setTextSize((hr > 0 ? 27f : 34f) * density);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float textY = cy - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(text, cx, textY, textPaint);
    }
}
