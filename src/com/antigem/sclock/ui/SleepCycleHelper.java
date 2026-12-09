package com.antigem.sclock.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.antigem.sclock.R;
import com.antigem.sclock.ui.view.WheelPickerView;

import java.util.Calendar;
import java.util.Locale;

/**
 * Sleep-cycle helper panel ("Правильный сон") calculating wake times as:
 * now + fallAsleepMin (default 20) + cycles * 90 minutes, for 1..6 cycles.
 */
public final class SleepCycleHelper {
    private static final String PREFS = "sclock_ui";
    private static final String KEY_FALL_ASLEEP = "sleep_fall_asleep_min";

    public interface OnCycleSelectedListener {
        void onCycleSelected(int hour, int minute, int cycles, int fallAsleepMin);
    }

    private SleepCycleHelper() {}

    public static View createPanel(
            Context ctx,
            WheelPickerView wheelHour,
            WheelPickerView wheelMinute,
            OnCycleSelectedListener listener) {
        return createPanel(ctx, wheelHour, wheelMinute, 0, listener);
    }

    public static View createPanel(
            Context ctx,
            WheelPickerView wheelHour,
            WheelPickerView wheelMinute,
            int initialCycles,
            OnCycleSelectedListener listener) {
        float d = ctx.getResources().getDisplayMetrics().density;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        final int[] fallAsleepMin = {clampFallAsleep(sp.getInt(KEY_FALL_ASLEEP, 20))};
        final int[] selectedCycles = {0};

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Math.round(12 * d), Math.round(10 * d), Math.round(12 * d), Math.round(10 * d));
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setCornerRadius(16 * d);
        cardBg.setColor(Color.parseColor("#232633"));
        cardBg.setStroke(Math.max(1, Math.round(1 * d)), Color.parseColor("#33384D"));
        card.setBackground(cardBg);

        // Top header row + fall-asleep stepper
        LinearLayout topRow = new LinearLayout(ctx);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        topRow.setPadding(0, 0, 0, Math.round(8 * d));

        LinearLayout titleCol = new LinearLayout(ctx);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText(R.string.sleep_title);
        tvTitle.setTextColor(Color.parseColor("#F5F6FA"));
        tvTitle.setTextSize(14f);
        tvTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

        TextView tvSub = new TextView(ctx);
        tvSub.setText(R.string.sleep_subtitle);
        tvSub.setTextColor(Color.parseColor("#99A0B0"));
        tvSub.setTextSize(11f);
        titleCol.addView(tvTitle);
        titleCol.addView(tvSub);
        topRow.addView(titleCol);

        LinearLayout stepper = new LinearLayout(ctx);
        stepper.setOrientation(LinearLayout.HORIZONTAL);
        stepper.setGravity(Gravity.CENTER_VERTICAL);

        TextView btnMinus = makeStepperButton(ctx, "−", d);
        TextView tvFall = new TextView(ctx);
        tvFall.setTextColor(Color.parseColor("#DCE2FF"));
        tvFall.setTextSize(12f);
        tvFall.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tvFall.setPadding(Math.round(7 * d), 0, Math.round(7 * d), 0);
        TextView btnPlus = makeStepperButton(ctx, "+", d);

        stepper.addView(btnMinus);
        stepper.addView(tvFall);
        stepper.addView(btnPlus);
        topRow.addView(stepper);
        card.addView(topRow);

        // Horizontal scroll row of 6 cycle chips
        HorizontalScrollView hsv = new HorizontalScrollView(ctx);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout chipsRow = new LinearLayout(ctx);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        hsv.addView(chipsRow);
        card.addView(hsv);

        TextView tvStatus = new TextView(ctx);
        tvStatus.setTextColor(Color.parseColor("#8FA0FF"));
        tvStatus.setTextSize(11.5f);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = Math.round(6 * d);
        tvStatus.setLayoutParams(stLp);
        tvStatus.setVisibility(View.GONE);
        card.addView(tvStatus);

        final TextView[] timeViews = new TextView[6];
        final TextView[] cycleViews = new TextView[6];
        final TextView[] durViews = new TextView[6];
        final LinearLayout[] chipContainers = new LinearLayout[6];

        final Runnable refreshChips = new Runnable() {
            @Override
            public void run() {
                tvFall.setText(ctx.getString(R.string.sleep_fall_asleep, fallAsleepMin[0]));
                long nowMs = System.currentTimeMillis();
                for (int i = 0; i < 6; i++) {
                    int cycles = i + 1;
                    Calendar cal = Calendar.getInstance();
                    cal.setTimeInMillis(nowMs);
                    cal.add(Calendar.MINUTE, fallAsleepMin[0] + cycles * 90);
                    int wh = cal.get(Calendar.HOUR_OF_DAY);
                    int wm = cal.get(Calendar.MINUTE);

                    timeViews[i].setText(String.format(Locale.US, "%02d:%02d", wh, wm));
                    boolean optimal = (cycles >= 5);
                    cycleViews[i].setText(formatCyclesWord(ctx, cycles) + (optimal ? " ★" : ""));
                    cycleViews[i].setTextColor(Color.parseColor(optimal ? "#8FA0FF" : "#B4BAC8"));
                    durViews[i].setText(formatSleepDuration(ctx, cycles));

                    boolean selected = (selectedCycles[0] == cycles);
                    styleChip(chipContainers[i], d, selected, optimal);
                }
            }
        };

        for (int i = 0; i < 6; i++) {
            final int cycles = i + 1;
            LinearLayout chip = new LinearLayout(ctx);
            chip.setOrientation(LinearLayout.VERTICAL);
            chip.setGravity(Gravity.CENTER_HORIZONTAL);
            chip.setMinimumWidth(Math.round(86 * d));
            chip.setPadding(Math.round(10 * d), Math.round(8 * d), Math.round(10 * d), Math.round(8 * d));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i < 5) clp.setMarginEnd(Math.round(8 * d));
            chip.setLayoutParams(clp);

            TextView tvTime = new TextView(ctx);
            tvTime.setTextColor(Color.WHITE);
            tvTime.setTextSize(16f);
            tvTime.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

            TextView tvCycles = new TextView(ctx);
            tvCycles.setTextSize(11f);
            tvCycles.setPadding(0, Math.round(2 * d), 0, Math.round(1 * d));

            TextView tvDur = new TextView(ctx);
            tvDur.setTextColor(Color.parseColor("#8C93A6"));
            tvDur.setTextSize(10.5f);

            chip.addView(tvTime);
            chip.addView(tvCycles);
            chip.addView(tvDur);

            timeViews[i] = tvTime;
            cycleViews[i] = tvCycles;
            durViews[i] = tvDur;
            chipContainers[i] = chip;

            chip.setOnClickListener(v -> {
                selectedCycles[0] = cycles;
                Calendar cal = Calendar.getInstance();
                cal.add(Calendar.MINUTE, fallAsleepMin[0] + cycles * 90);
                int wh = cal.get(Calendar.HOUR_OF_DAY);
                int wm = cal.get(Calendar.MINUTE);

                if (wheelHour != null) wheelHour.animateToValue(wh);
                if (wheelMinute != null) wheelMinute.animateToValue(wm);

                refreshChips.run();
                tvStatus.setVisibility(View.VISIBLE);
                tvStatus.setText(ctx.getString(R.string.sleep_selected_status,
                        wh, wm, formatCyclesWord(ctx, cycles), formatSleepDuration(ctx, cycles), fallAsleepMin[0]));

                if (listener != null) {
                    listener.onCycleSelected(wh, wm, cycles, fallAsleepMin[0]);
                }
            });

            chipsRow.addView(chip);
        }

        View.OnClickListener stepClick = v -> {
            int delta = (v == btnPlus) ? 5 : -5;
            int next = clampFallAsleep(fallAsleepMin[0] + delta);
            if (next != fallAsleepMin[0]) {
                fallAsleepMin[0] = next;
                sp.edit().putInt(KEY_FALL_ASLEEP, next).apply();
                if (selectedCycles[0] > 0) {
                    chipContainers[selectedCycles[0] - 1].performClick();
                } else {
                    refreshChips.run();
                }
            }
        };
        btnMinus.setOnClickListener(stepClick);
        btnPlus.setOnClickListener(stepClick);

        refreshChips.run();

        if (initialCycles >= 1 && initialCycles <= 6) {
            selectedCycles[0] = initialCycles;
            Calendar initCal = Calendar.getInstance();
            initCal.add(Calendar.MINUTE, fallAsleepMin[0] + initialCycles * 90);
            int wh = initCal.get(Calendar.HOUR_OF_DAY);
            int wm = initCal.get(Calendar.MINUTE);
            if (wheelHour != null) wheelHour.setValue(wh);
            if (wheelMinute != null) wheelMinute.setValue(wm);
            refreshChips.run();
            tvStatus.setVisibility(View.VISIBLE);
            tvStatus.setText(ctx.getString(R.string.sleep_selected_status,
                    wh, wm, formatCyclesWord(ctx, initialCycles), formatSleepDuration(ctx, initialCycles), fallAsleepMin[0]));
            if (listener != null) {
                listener.onCycleSelected(wh, wm, initialCycles, fallAsleepMin[0]);
            }
        }
        return card;
    }

    private static TextView makeStepperButton(Context ctx, String text, float d) {
        TextView btn = new TextView(ctx);
        int size = Math.round(28 * d);
        btn.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        btn.setBackgroundResource(R.drawable.bg_btn_tonal);
        btn.setGravity(Gravity.CENTER);
        btn.setText(text);
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(15f);
        btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return btn;
    }

    private static void styleChip(LinearLayout chip, float d, boolean selected, boolean optimal) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(12 * d);
        if (selected) {
            bg.setColor(Color.parseColor("#2E3660"));
            bg.setStroke(Math.max(2, Math.round(2 * d)), Color.parseColor("#6373FA"));
        } else {
            bg.setColor(Color.parseColor("#1B1D26"));
            bg.setStroke(Math.max(1, Math.round(1 * d)),
                    Color.parseColor(optimal ? "#445199" : "#2E3244"));
        }
        chip.setBackground(bg);
    }

    private static int clampFallAsleep(int min) {
        return Math.max(0, Math.min(60, min));
    }

    private static String formatCyclesWord(Context ctx, int c) {
        if (c == 1) return ctx.getString(R.string.sleep_cycle_one);
        if (c >= 2 && c <= 4) return ctx.getString(R.string.sleep_cycle_few, c);
        return ctx.getString(R.string.sleep_cycle_many, c);
    }

    private static String formatSleepDuration(Context ctx, int cycles) {
        int totalMin = cycles * 90;
        int h = totalMin / 60;
        int m = totalMin % 60;
        return m == 0 ? ctx.getString(R.string.sleep_dur_h, h) : ctx.getString(R.string.sleep_dur_hm, h, m);
    }
}
