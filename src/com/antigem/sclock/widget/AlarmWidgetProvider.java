package com.antigem.sclock.widget;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;

import com.antigem.sclock.BridgeConfig;
import com.antigem.sclock.alarm.AlarmScheduler;
import com.antigem.sclock.data.ClockDatabase;
import com.antigem.sclock.model.Alarm;

public class AlarmWidgetProvider extends AppWidgetProvider {
    public static final String ACTION_TOGGLE = "com.antigem.sclock.WIDGET_TOGGLE_ALARM";

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        for (int id : appWidgetIds) {
            WidgetUpdater.updateAlarm(context, appWidgetManager, id);
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (intent != null && ACTION_TOGGLE.equals(intent.getAction())) {
            long alarmId = intent.getLongExtra("alarm_id", -1);
            if (alarmId > 0) {
                ClockDatabase db = ClockDatabase.get(context);
                Alarm a = db.getAlarm(alarmId);
                if (a != null) {
                    db.setAlarmEnabled(alarmId, !a.enabled);
                    AlarmScheduler.rescheduleAll(context);
                    Intent refresh = new Intent(BridgeConfig.ACTION_UI_REFRESH);
                    refresh.setPackage(context.getPackageName());
                    context.sendBroadcast(refresh);
                }
            }
        }
    }
}
