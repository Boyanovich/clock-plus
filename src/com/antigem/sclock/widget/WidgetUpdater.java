package com.antigem.sclock.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.view.View;
import android.widget.RemoteViews;

import com.antigem.sclock.LocaleHelper;
import com.antigem.sclock.R;
import com.antigem.sclock.alarm.AlarmScheduler;
import com.antigem.sclock.data.ClockDatabase;
import com.antigem.sclock.model.Alarm;
import com.antigem.sclock.model.WorldCity;
import com.antigem.sclock.ui.MainActivity;

import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;

public class WidgetUpdater {
    public static final String PREFS = "sclock_widgets";

    public static void updateAll(Context ctx) {
        AppWidgetManager awm = AppWidgetManager.getInstance(ctx);
        if (awm == null) return;

        int[] digitalIds = awm.getAppWidgetIds(new ComponentName(ctx, DigitalClockWidgetProvider.class));
        for (int id : digitalIds) updateDigital(ctx, awm, id);

        int[] alarmIds = awm.getAppWidgetIds(new ComponentName(ctx, AlarmWidgetProvider.class));
        for (int id : alarmIds) updateAlarm(ctx, awm, id);

        int[] dualIds = awm.getAppWidgetIds(new ComponentName(ctx, DualClockWidgetProvider.class));
        for (int id : dualIds) updateDual(ctx, awm, id);

        int[] analogIds = awm.getAppWidgetIds(new ComponentName(ctx, AnalogClockWidgetProvider.class));
        for (int id : analogIds) updateAnalog(ctx, awm, id);
    }

    public static void applyGlobalDefaultsToAll(Context ctx, boolean light, int alphaPct, boolean showDate, boolean showAlarm) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        SharedPreferences.Editor ed = sp.edit()
                .putString("default_theme", light ? "light" : "dark")
                .putInt("default_alpha", alphaPct)
                .putBoolean("default_show_date", showDate)
                .putBoolean("default_show_alarm", showAlarm);

        AppWidgetManager awm = AppWidgetManager.getInstance(ctx);
        if (awm != null) {
            for (Class<?> cls : new Class<?>[]{
                    DigitalClockWidgetProvider.class,
                    AlarmWidgetProvider.class,
                    DualClockWidgetProvider.class,
                    AnalogClockWidgetProvider.class}) {
                int[] ids = awm.getAppWidgetIds(new ComponentName(ctx, cls));
                for (int id : ids) {
                    ed.putString("theme_" + id, light ? "light" : "dark")
                            .putInt("alpha_" + id, alphaPct)
                            .putBoolean("show_date_" + id, showDate)
                            .putBoolean("show_alarm_" + id, showAlarm);
                }
            }
        }
        ed.apply();
        updateAll(ctx);
    }

    public static Bitmap renderPillBackground(boolean light, int alphaPct, int w, int h) {
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        if (alphaPct <= 0) return bmp; // 100% transparent, zero fill, zero stroke!

        Canvas c = new Canvas(bmp);
        int alpha = Math.round(Math.max(0, Math.min(100, alphaPct)) * 2.55f);
        int fill = light
                ? Color.argb(alpha, 244, 245, 250)
                : Color.argb(alpha, 28, 29, 36);

        float radius = Math.min(w, h) * 0.34f;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(fill);
        c.drawRoundRect(new RectF(0, 0, w, h), radius, radius, p);

        if (alphaPct > 8) {
            Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(2f);
            int strokeAlpha = Math.round(alphaPct * 0.35f);
            stroke.setColor(light ? Color.argb(strokeAlpha, 255, 255, 255) : Color.argb(strokeAlpha, 255, 255, 255));
            c.drawRoundRect(new RectF(1, 1, w - 1, h - 1), radius, radius, stroke);
        }
        return bmp;
    }

    private static void applyBgView(RemoteViews rv, int bgViewId, boolean light, int alpha, int w, int h) {
        if (alpha <= 0) {
            rv.setViewVisibility(bgViewId, View.INVISIBLE);
            rv.setImageViewBitmap(bgViewId, null);
        } else {
            rv.setViewVisibility(bgViewId, View.VISIBLE);
            rv.setImageViewBitmap(bgViewId, renderPillBackground(light, alpha, w, h));
        }
    }

    public static void updateDigital(Context ctx, AppWidgetManager awm, int widgetId) {
        Context lctx = LocaleHelper.wrap(ctx);
        SharedPreferences sp = lctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String defTheme = sp.getString("default_theme", "dark");
        int defAlpha = sp.getInt("default_alpha", 0);
        boolean defDate = sp.getBoolean("default_show_date", false);
        boolean defAlarm = sp.getBoolean("default_show_alarm", false);

        boolean light = "light".equals(sp.getString("theme_" + widgetId, defTheme));
        int alpha = sp.getInt("alpha_" + widgetId, defAlpha);
        boolean showDate = sp.getBoolean("show_date_" + widgetId, defDate);
        boolean showAlarm = sp.getBoolean("show_alarm_" + widgetId, defAlarm);

        Bundle opts = awm.getAppWidgetOptions(widgetId);
        int maxH = opts != null ? opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 60) : 60;

        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_digital);
        applyBgView(rv, R.id.widget_digital_bg, light, alpha, 440, 180);

        boolean darkText = light && alpha > 35;
        int fg = darkText ? Color.parseColor("#181A20") : Color.WHITE;
        int subFg = darkText ? Color.parseColor("#555A68") : Color.parseColor("#E6FFFFFF");
        rv.setTextColor(R.id.widget_digital_clock, fg);
        rv.setTextColor(R.id.widget_digital_sub, subFg);

        StringBuilder sub = new StringBuilder();
        if (showDate || maxH >= 115) {
            LocalDate today = LocalDate.now();
            Locale loc = LocaleHelper.getEffectiveLocale(lctx);
            String dow = today.getDayOfWeek().getDisplayName(TextStyle.SHORT, loc);
            String mon = today.getMonth().getDisplayName(TextStyle.SHORT, loc);
            sub.append(dow).append(", ").append(today.getDayOfMonth()).append(" ").append(mon);
        }
        if (showAlarm) {
            Alarm next = AlarmScheduler.getNextUpcomingAlarm(ctx);
            if (next != null) {
                if (sub.length() > 0) sub.append(" • ");
                sub.append("⏰ ").append(next.formatTime());
            }
        }
        if (sub.length() > 0) {
            rv.setViewVisibility(R.id.widget_digital_sub, View.VISIBLE);
            rv.setTextViewText(R.id.widget_digital_sub, sub.toString());
        } else {
            rv.setViewVisibility(R.id.widget_digital_sub, View.GONE);
        }

        Intent launch = new Intent(ctx, MainActivity.class);
        launch.putExtra("tab", 0);
        PendingIntent pi = PendingIntent.getActivity(ctx, 5000 + widgetId, launch,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        rv.setOnClickPendingIntent(R.id.widget_digital_root, pi);

        awm.updateAppWidget(widgetId, rv);
    }

    public static void updateAlarm(Context ctx, AppWidgetManager awm, int widgetId) {
        Context lctx = LocaleHelper.wrap(ctx);
        SharedPreferences sp = lctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        boolean light = "light".equals(sp.getString("theme_" + widgetId, sp.getString("default_theme", "dark")));
        int alpha = sp.getInt("alpha_" + widgetId, sp.getInt("default_alpha", 0));

        RemoteViews rv = new RemoteViews(lctx.getPackageName(), R.layout.widget_alarm);
        applyBgView(rv, R.id.widget_alarm_bg, light, alpha, 440, 180);

        Alarm target = AlarmScheduler.getNextUpcomingAlarm(lctx);
        if (target == null) {
            List<Alarm> all = ClockDatabase.get(lctx).listAlarms();
            if (!all.isEmpty()) target = all.get(0);
        }

        boolean darkText = light && alpha > 35;
        int fg = darkText ? Color.parseColor("#181A20") : Color.WHITE;
        int subFg = darkText ? Color.parseColor("#5C6270") : Color.parseColor("#D8DCE8");

        if (target == null) {
            rv.setTextViewText(R.id.widget_alarm_label, lctx.getString(R.string.widget_no_alarms));
            rv.setTextViewText(R.id.widget_alarm_time, "--:--");
            rv.setTextViewText(R.id.widget_alarm_date, lctx.getString(R.string.widget_tap_add));
            rv.setTextColor(R.id.widget_alarm_time, subFg);
            rv.setTextViewText(R.id.widget_alarm_toggle_btn, lctx.getString(R.string.widget_open));
        } else {
            String lbl = (target.label != null && !target.label.isEmpty())
                    ? target.label : lctx.getString(R.string.alarm_header_default);
            rv.setTextViewText(R.id.widget_alarm_label, lbl);
            rv.setTextViewText(R.id.widget_alarm_time, target.formatTime());
            rv.setTextViewText(R.id.widget_alarm_date, target.formatSchedule(lctx, System.currentTimeMillis()));
            rv.setTextColor(R.id.widget_alarm_time, target.enabled ? fg : subFg);
            rv.setTextColor(R.id.widget_alarm_label, subFg);
            rv.setTextColor(R.id.widget_alarm_date, subFg);
            rv.setTextViewText(R.id.widget_alarm_toggle_btn,
                    lctx.getString(target.enabled ? R.string.widget_on : R.string.widget_off));
            rv.setInt(R.id.widget_alarm_toggle_btn, "setBackgroundResource",
                    target.enabled ? R.drawable.bg_btn_primary : R.drawable.bg_btn_tonal);

            Intent toggleIntent = new Intent(ctx, AlarmWidgetProvider.class);
            toggleIntent.setAction(AlarmWidgetProvider.ACTION_TOGGLE);
            toggleIntent.putExtra("alarm_id", target.id);
            PendingIntent tPi = PendingIntent.getBroadcast(ctx, 6000 + widgetId, toggleIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            rv.setOnClickPendingIntent(R.id.widget_alarm_toggle_btn, tPi);
        }

        Intent launch = new Intent(ctx, MainActivity.class);
        launch.putExtra("tab", 0);
        PendingIntent pi = PendingIntent.getActivity(ctx, 5100 + widgetId, launch,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        rv.setOnClickPendingIntent(R.id.widget_alarm_root, pi);

        awm.updateAppWidget(widgetId, rv);
    }

    public static void updateDual(Context ctx, AppWidgetManager awm, int widgetId) {
        Context lctx = LocaleHelper.wrap(ctx);
        SharedPreferences sp = lctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        boolean light = "light".equals(sp.getString("theme_" + widgetId, sp.getString("default_theme", "dark")));
        int alpha = sp.getInt("alpha_" + widgetId, sp.getInt("default_alpha", 0));

        RemoteViews rv = new RemoteViews(lctx.getPackageName(), R.layout.widget_dual);
        applyBgView(rv, R.id.widget_dual_bg, light, alpha, 640, 180);

        boolean darkText = light && alpha > 35;
        int fg = darkText ? Color.parseColor("#181A20") : Color.WHITE;
        int subFg = darkText ? Color.parseColor("#5C6270") : Color.parseColor("#E0E4F0");
        rv.setTextColor(R.id.widget_dual_clock1, fg);
        rv.setTextColor(R.id.widget_dual_clock2, fg);
        rv.setTextColor(R.id.widget_dual_city1, subFg);
        rv.setTextColor(R.id.widget_dual_city2, subFg);

        List<WorldCity> cities = ClockDatabase.get(lctx).listWorldClocks();
        if (cities.size() >= 1) {
            rv.setTextViewText(R.id.widget_dual_city1, cities.get(0).name);
            rv.setString(R.id.widget_dual_clock1, "setTimeZone", cities.get(0).zoneId);
        }
        if (cities.size() >= 2) {
            rv.setTextViewText(R.id.widget_dual_city2, cities.get(1).name);
            rv.setString(R.id.widget_dual_clock2, "setTimeZone", cities.get(1).zoneId);
        }

        Intent launch = new Intent(lctx, MainActivity.class);
        launch.putExtra("tab", 1);
        PendingIntent pi = PendingIntent.getActivity(lctx, 5200 + widgetId, launch,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        rv.setOnClickPendingIntent(R.id.widget_dual_root, pi);
        awm.updateAppWidget(widgetId, rv);
    }

    public static void updateAnalog(Context ctx, AppWidgetManager awm, int widgetId) {
        Context lctx = LocaleHelper.wrap(ctx);
        SharedPreferences sp = lctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        boolean light = "light".equals(sp.getString("theme_" + widgetId, sp.getString("default_theme", "dark")));
        int alpha = sp.getInt("alpha_" + widgetId, sp.getInt("default_alpha", 0));

        RemoteViews rv = new RemoteViews(lctx.getPackageName(), R.layout.widget_analog);
        applyBgView(rv, R.id.widget_analog_bg, light, alpha, 320, 320);

        Intent launch = new Intent(lctx, MainActivity.class);
        launch.putExtra("tab", 0);
        PendingIntent pi = PendingIntent.getActivity(ctx, 5300 + widgetId, launch,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        rv.setOnClickPendingIntent(R.id.widget_analog_root, pi);
        awm.updateAppWidget(widgetId, rv);
    }
}
