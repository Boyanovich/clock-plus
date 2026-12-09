package com.antigem.sclock.alarm;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import com.antigem.sclock.R;
import com.antigem.sclock.data.ClockDatabase;
import com.antigem.sclock.model.Alarm;
import com.antigem.sclock.ui.MainActivity;
import com.antigem.sclock.widget.WidgetUpdater;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

public class AlarmScheduler {
    private static final int MAX_SYSTEM_ALARMS = 32; // Well below Android's 500-alarm UID limit; chained dynamically!
    private static final int BASE_REQ_CODE = 41000;

    public static synchronized void rescheduleAll(Context ctx) {
        Context appCtx = ctx.getApplicationContext();
        ClockDatabase db = ClockDatabase.get(appCtx);
        AlarmManager am = (AlarmManager) appCtx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        // Cancel existing chained slots
        for (int i = 0; i < MAX_SYSTEM_ALARMS; i++) {
            Intent intent = new Intent(appCtx, AlarmReceiver.class);
            intent.setAction(AlarmReceiver.ACTION_ALARM_TRIGGER);
            PendingIntent pi = PendingIntent.getBroadcast(
                    appCtx,
                    BASE_REQ_CODE + i,
                    intent,
                    PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE
            );
            if (pi != null) {
                am.cancel(pi);
                pi.cancel();
            }
        }

        long now = System.currentTimeMillis();
        List<Alarm> enabled = db.listEnabledAlarms();
        TreeSet<Long> uniqueTimes = new TreeSet<>();
        Set<String> genresToWarm = new LinkedHashSet<>();

        for (Alarm a : enabled) {
            long next = a.computeNextTriggerMs(now);
            if (next != a.nextTriggerMs) {
                a.nextTriggerMs = next;
                db.upsertAlarm(a);
            }
            if (next > now) {
                uniqueTimes.add(next);
            }
            if (a.soundEnabled && "simpmusic_genre".equals(a.soundMode)
                    && (a.soundUri == null || (!a.soundUri.startsWith("http://") && !a.soundUri.startsWith("https://")))) {
                genresToWarm.add(a.musicGenre != null && !a.musicGenre.isEmpty() ? a.musicGenre : "hiphop");
            }
        }

        if (canScheduleExact(am)) {
            int slot = 0;
            Intent showIntent = new Intent(appCtx, MainActivity.class);
            showIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent showPi = PendingIntent.getActivity(
                    appCtx, 40999, showIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );

            for (Long triggerMs : uniqueTimes) {
                if (slot >= MAX_SYSTEM_ALARMS) break;
                Intent intent = new Intent(appCtx, AlarmReceiver.class);
                intent.setAction(AlarmReceiver.ACTION_ALARM_TRIGGER);
                intent.putExtra("trigger_ms", triggerMs);
                PendingIntent pi = PendingIntent.getBroadcast(
                        appCtx,
                        BASE_REQ_CODE + slot,
                        intent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                );
                am.setAlarmClock(new AlarmManager.AlarmClockInfo(triggerMs, showPi), pi);
                slot++;
            }
        }

        WidgetUpdater.updateAll(appCtx);
        for (String genre : genresToWarm) {
            GenreMusicCatalog.refreshGenreCacheAsync(appCtx, genre, false);
        }
    }

    public static boolean canScheduleExact(AlarmManager am) {
        if (Build.VERSION.SDK_INT >= 31) {
            return am.canScheduleExactAlarms();
        }
        return true;
    }

    public static Alarm getNextUpcomingAlarm(Context ctx) {
        long now = System.currentTimeMillis();
        List<Alarm> enabled = ClockDatabase.get(ctx).listEnabledAlarms();
        Alarm best = null;
        long bestTs = Long.MAX_VALUE;
        for (Alarm a : enabled) {
            long t = a.computeNextTriggerMs(now);
            if (t > now && t < bestTs) {
                bestTs = t;
                a.nextTriggerMs = t;
                best = a;
            }
        }
        return best;
    }

    public static String formatCountdown(Context ctx, long targetMs) {
        long diff = targetMs - System.currentTimeMillis();
        if (diff <= 0) return ctx.getString(R.string.countdown_less_than_min);
        long totalMin = (diff + 59999) / 60000;
        long days = totalMin / (24 * 60);
        long hours = (totalMin % (24 * 60)) / 60;
        long mins = totalMin % 60;
        StringBuilder sb = new StringBuilder(ctx.getString(R.string.countdown_prefix));
        if (days > 0) sb.append(days).append(ctx.getString(R.string.unit_day_short)).append(" ");
        if (hours > 0) sb.append(hours).append(ctx.getString(R.string.unit_hour_short)).append(" ");
        if (mins > 0 || (days == 0 && hours == 0)) sb.append(mins).append(ctx.getString(R.string.unit_min_short));
        return sb.toString().trim();
    }
}
