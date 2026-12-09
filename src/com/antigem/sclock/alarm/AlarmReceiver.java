package com.antigem.sclock.alarm;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import com.antigem.sclock.BridgeConfig;
import com.antigem.sclock.data.ClockDatabase;
import com.antigem.sclock.model.Alarm;
import com.antigem.sclock.ui.AlarmRingActivity;

import java.util.ArrayList;
import java.util.List;

public class AlarmReceiver extends BroadcastReceiver {
    public static final String ACTION_ALARM_TRIGGER = "com.antigem.sclock.ALARM_TRIGGER";
    public static final String ACTION_DISMISS = "com.antigem.sclock.ALARM_DISMISS";
    public static final String ACTION_SNOOZE = "com.antigem.sclock.ALARM_SNOOZE";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();

        if (ACTION_DISMISS.equals(action)) {
            if (AlarmRingingService.isCurrentlyRinging()) {
                try {
                    Intent stop = new Intent(context, AlarmRingingService.class);
                    stop.setAction(AlarmRingingService.ACTION_STOP_DISMISS);
                    context.startService(stop);
                    return;
                } catch (Exception ignored) {}
            }
            cancelStaleAlarmUi(context);
            return;
        }
        if (ACTION_SNOOZE.equals(action)) {
            long alarmId = intent.getLongExtra("alarm_id", -1);
            if (AlarmRingingService.isCurrentlyRinging()) {
                try {
                    Intent snz = new Intent(context, AlarmRingingService.class);
                    snz.setAction(AlarmRingingService.ACTION_STOP_SNOOZE);
                    snz.putExtra("alarm_id", alarmId);
                    context.startService(snz);
                    return;
                } catch (Exception ignored) {}
            }
            cancelStaleAlarmUi(context);
            if (alarmId > 0) {
                AlarmRingingService.performSnoozeStatic(context, alarmId);
            }
            return;
        }

        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action)
                || "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED".equals(action)) {
            AlarmScheduler.rescheduleAll(context);
            return;
        }

        if (ACTION_ALARM_TRIGGER.equals(action)) {
            long now = System.currentTimeMillis();
            long targetMs = intent.getLongExtra("trigger_ms", now);
            ClockDatabase db = ClockDatabase.get(context);
            List<Alarm> enabled = db.listEnabledAlarms();
            List<Alarm> due = new ArrayList<>();

            for (Alarm a : enabled) {
                long t = a.nextTriggerMs > 0 ? a.nextTriggerMs : a.computeNextTriggerMs(now - 60000);
                if (t > 0 && Math.abs(t - targetMs) <= 60000 && t <= now + 10000) {
                    due.add(a);
                }
            }

            if (!due.isEmpty()) {
                Alarm primary = due.get(0);
                for (Alarm a : due) {
                    a.snoozeUntilMs = 0;
                    if (a.daysMask == 0) {
                        // One-shot alarm: disable unless snoozed later by user
                        a.enabled = false;
                        a.nextTriggerMs = 0;
                    } else {
                        a.nextTriggerMs = a.computeNextTriggerMs(now + 61000);
                    }
                    db.upsertAlarm(a);
                }

                Intent svc = new Intent(context, AlarmRingingService.class);
                svc.setAction(AlarmRingingService.ACTION_START_RING);
                svc.putExtra("alarm_id", primary.id);
                if (Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(svc);
                } else {
                    context.startService(svc);
                }
            }

            AlarmScheduler.rescheduleAll(context);
            Intent refresh = new Intent(BridgeConfig.ACTION_UI_REFRESH);
            refresh.setPackage(context.getPackageName());
            context.sendBroadcast(refresh);
        }
    }

    private static void cancelStaleAlarmUi(Context context) {
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(AlarmRingingService.NOTIF_ID);
        } catch (Exception ignored) {}
        AlarmRingActivity.finishIfOpen();
    }
}
