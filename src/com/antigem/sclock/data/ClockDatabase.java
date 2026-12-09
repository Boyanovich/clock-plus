package com.antigem.sclock.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.antigem.sclock.model.Alarm;
import com.antigem.sclock.model.AlarmGroup;
import com.antigem.sclock.model.WorldCity;

import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

public class ClockDatabase extends SQLiteOpenHelper {
    private static final String DB_NAME = "sclock.db";
    private static final int DB_VERSION = 1;
    private static volatile ClockDatabase instance;

    public static ClockDatabase get(Context ctx) {
        if (instance == null) {
            synchronized (ClockDatabase.class) {
                if (instance == null) {
                    instance = new ClockDatabase(ctx.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private ClockDatabase(Context ctx) {
        super(ctx, DB_NAME, null, DB_VERSION);
        setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE alarm_groups (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "name TEXT NOT NULL," +
                "enabled INTEGER NOT NULL DEFAULT 1," +
                "collapsed INTEGER NOT NULL DEFAULT 0," +
                "sort_order INTEGER NOT NULL DEFAULT 0," +
                "created_at INTEGER NOT NULL DEFAULT 0)");

        db.execSQL("CREATE TABLE alarms (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "hour INTEGER NOT NULL," +
                "minute INTEGER NOT NULL," +
                "label TEXT NOT NULL DEFAULT ''," +
                "enabled INTEGER NOT NULL DEFAULT 1," +
                "days_mask INTEGER NOT NULL DEFAULT 0," +
                "specific_epoch_day INTEGER NOT NULL DEFAULT -1," +
                "group_id INTEGER NOT NULL DEFAULT -1," +
                "sound_enabled INTEGER NOT NULL DEFAULT 1," +
                "sound_mode TEXT NOT NULL DEFAULT 'ringtone'," +
                "sound_uri TEXT NOT NULL DEFAULT ''," +
                "sound_title TEXT NOT NULL DEFAULT 'Homecoming'," +
                "music_genre TEXT NOT NULL DEFAULT 'lofi'," +
                "tts_announce INTEGER NOT NULL DEFAULT 0," +
                "volume INTEGER NOT NULL DEFAULT 80," +
                "gradual_volume INTEGER NOT NULL DEFAULT 1," +
                "vibrate_enabled INTEGER NOT NULL DEFAULT 1," +
                "vibrate_pattern TEXT NOT NULL DEFAULT 'Basic call'," +
                "snooze_enabled INTEGER NOT NULL DEFAULT 1," +
                "snooze_interval INTEGER NOT NULL DEFAULT 5," +
                "snooze_count INTEGER NOT NULL DEFAULT 3," +
                "snooze_remaining INTEGER NOT NULL DEFAULT 0," +
                "snooze_until_ms INTEGER NOT NULL DEFAULT 0," +
                "bg_style TEXT NOT NULL DEFAULT 'aurora'," +
                "next_trigger_ms INTEGER NOT NULL DEFAULT 0," +
                "sort_order INTEGER NOT NULL DEFAULT 0)");

        db.execSQL("CREATE INDEX idx_alarms_group ON alarms(group_id)");
        db.execSQL("CREATE INDEX idx_alarms_time ON alarms(hour, minute)");
        db.execSQL("CREATE INDEX idx_alarms_next ON alarms(enabled, next_trigger_ms)");

        db.execSQL("CREATE TABLE world_clocks (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "name TEXT NOT NULL," +
                "zone_id TEXT NOT NULL," +
                "sort_order INTEGER NOT NULL DEFAULT 0)");

        db.execSQL("CREATE TABLE timer_presets (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "label TEXT NOT NULL DEFAULT ''," +
                "seconds INTEGER NOT NULL)");

        // Default presets matching video 00:26
        db.execSQL("INSERT INTO timer_presets (label, seconds) VALUES ('', 180), ('', 60), ('', 30)");

        // Seed local timezone + a second major world city
        String localId = TimeZone.getDefault().getID();
        String localCity = localId.contains("/") ? localId.substring(localId.lastIndexOf('/') + 1).replace('_', ' ') : "Local time";
        ContentValues cv1 = new ContentValues();
        cv1.put("name", localCity);
        cv1.put("zone_id", localId);
        cv1.put("sort_order", 0);
        db.insert("world_clocks", null, cv1);

        String secondName = "America/New_York".equals(localId) ? "London" : "New York";
        String secondZone = "America/New_York".equals(localId) ? "Europe/London" : "America/New_York";
        ContentValues cv2 = new ContentValues();
        cv2.put("name", secondName);
        cv2.put("zone_id", secondZone);
        cv2.put("sort_order", 1);
        db.insert("world_clocks", null, cv2);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {}

    private ContentValues alarmToValues(Alarm a) {
        ContentValues cv = new ContentValues();
        cv.put("hour", a.hour);
        cv.put("minute", a.minute);
        cv.put("label", a.label != null ? a.label : "");
        cv.put("enabled", a.enabled ? 1 : 0);
        cv.put("days_mask", a.daysMask);
        cv.put("specific_epoch_day", a.specificEpochDay);
        cv.put("group_id", a.groupId);
        cv.put("sound_enabled", a.soundEnabled ? 1 : 0);
        cv.put("sound_mode", a.soundMode != null ? a.soundMode : "ringtone");
        cv.put("sound_uri", a.soundUri != null ? a.soundUri : "");
        cv.put("sound_title", a.soundTitle != null ? a.soundTitle : "Homecoming");
        cv.put("music_genre", a.musicGenre != null ? a.musicGenre : "lofi");
        cv.put("tts_announce", a.ttsAnnounce ? 1 : 0);
        cv.put("volume", a.volume);
        cv.put("gradual_volume", a.gradualVolume ? 1 : 0);
        cv.put("vibrate_enabled", a.vibrateEnabled ? 1 : 0);
        cv.put("vibrate_pattern", a.vibratePattern != null ? a.vibratePattern : "Basic call");
        cv.put("snooze_enabled", a.snoozeEnabled ? 1 : 0);
        cv.put("snooze_interval", a.snoozeInterval);
        cv.put("snooze_count", a.snoozeCount);
        cv.put("snooze_remaining", a.snoozeRemaining);
        cv.put("snooze_until_ms", a.snoozeUntilMs);
        cv.put("bg_style", a.bgStyle != null ? a.bgStyle : "aurora");
        cv.put("next_trigger_ms", a.nextTriggerMs);
        cv.put("sort_order", a.sortOrder);
        return cv;
    }

    private Alarm cursorToAlarm(Cursor c) {
        Alarm a = new Alarm();
        a.id = c.getLong(c.getColumnIndexOrThrow("id"));
        a.hour = c.getInt(c.getColumnIndexOrThrow("hour"));
        a.minute = c.getInt(c.getColumnIndexOrThrow("minute"));
        a.label = c.getString(c.getColumnIndexOrThrow("label"));
        a.enabled = c.getInt(c.getColumnIndexOrThrow("enabled")) == 1;
        a.daysMask = c.getInt(c.getColumnIndexOrThrow("days_mask"));
        a.specificEpochDay = c.getLong(c.getColumnIndexOrThrow("specific_epoch_day"));
        a.groupId = c.getLong(c.getColumnIndexOrThrow("group_id"));
        a.soundEnabled = c.getInt(c.getColumnIndexOrThrow("sound_enabled")) == 1;
        a.soundMode = c.getString(c.getColumnIndexOrThrow("sound_mode"));
        a.soundUri = c.getString(c.getColumnIndexOrThrow("sound_uri"));
        a.soundTitle = c.getString(c.getColumnIndexOrThrow("sound_title"));
        a.musicGenre = c.getString(c.getColumnIndexOrThrow("music_genre"));
        a.ttsAnnounce = c.getInt(c.getColumnIndexOrThrow("tts_announce")) == 1;
        a.volume = c.getInt(c.getColumnIndexOrThrow("volume"));
        a.gradualVolume = c.getInt(c.getColumnIndexOrThrow("gradual_volume")) == 1;
        a.vibrateEnabled = c.getInt(c.getColumnIndexOrThrow("vibrate_enabled")) == 1;
        a.vibratePattern = c.getString(c.getColumnIndexOrThrow("vibrate_pattern"));
        a.snoozeEnabled = c.getInt(c.getColumnIndexOrThrow("snooze_enabled")) == 1;
        a.snoozeInterval = c.getInt(c.getColumnIndexOrThrow("snooze_interval"));
        a.snoozeCount = c.getInt(c.getColumnIndexOrThrow("snooze_count"));
        a.snoozeRemaining = c.getInt(c.getColumnIndexOrThrow("snooze_remaining"));
        a.snoozeUntilMs = c.getLong(c.getColumnIndexOrThrow("snooze_until_ms"));
        a.bgStyle = c.getString(c.getColumnIndexOrThrow("bg_style"));
        a.nextTriggerMs = c.getLong(c.getColumnIndexOrThrow("next_trigger_ms"));
        a.sortOrder = c.getInt(c.getColumnIndexOrThrow("sort_order"));
        return a;
    }

    public synchronized long upsertAlarm(Alarm a) {
        long now = System.currentTimeMillis();
        a.nextTriggerMs = a.computeNextTriggerMs(now);
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = alarmToValues(a);
        if (a.id > 0) {
            db.update("alarms", cv, "id=?", new String[]{String.valueOf(a.id)});
            return a.id;
        } else {
            a.id = db.insert("alarms", null, cv);
            return a.id;
        }
    }

    public synchronized List<Long> insertAlarmsBatch(List<Alarm> list) {
        long now = System.currentTimeMillis();
        List<Long> ids = new ArrayList<>(list.size());
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (Alarm a : list) {
                a.nextTriggerMs = a.computeNextTriggerMs(now);
                a.id = db.insert("alarms", null, alarmToValues(a));
                ids.add(a.id);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return ids;
    }

    public synchronized Alarm getAlarm(long id) {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery("SELECT * FROM alarms WHERE id=?", new String[]{String.valueOf(id)})) {
            if (c.moveToFirst()) return cursorToAlarm(c);
        }
        return null;
    }

    public synchronized List<Alarm> listAlarms() {
        List<Alarm> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery("SELECT * FROM alarms ORDER BY hour ASC, minute ASC, id ASC", null)) {
            while (c.moveToNext()) out.add(cursorToAlarm(c));
        }
        return out;
    }

    public synchronized List<Alarm> listEnabledAlarms() {
        List<Alarm> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery("SELECT * FROM alarms WHERE enabled=1 ORDER BY next_trigger_ms ASC", null)) {
            while (c.moveToNext()) out.add(cursorToAlarm(c));
        }
        return out;
    }

    public synchronized void setAlarmEnabled(long id, boolean enabled) {
        Alarm a = getAlarm(id);
        if (a == null) return;
        a.enabled = enabled;
        if (!enabled) {
            a.snoozeUntilMs = 0;
            a.snoozeRemaining = 0;
        }
        upsertAlarm(a);
        if (a.groupId > 0) {
            syncGroupEnabledFromAlarms(a.groupId);
        }
    }

    private void syncGroupEnabledFromAlarms(long groupId) {
        SQLiteDatabase db = getWritableDatabase();
        int enCount = 0;
        try (Cursor c = db.rawQuery(
                "SELECT COUNT(*) FROM alarms WHERE group_id=? AND enabled=1",
                new String[]{String.valueOf(groupId)})) {
            if (c.moveToFirst()) enCount = c.getInt(0);
        }
        ContentValues cv = new ContentValues();
        cv.put("enabled", enCount > 0 ? 1 : 0);
        db.update("alarm_groups", cv, "id=?", new String[]{String.valueOf(groupId)});
    }

    public synchronized void setAllAlarmsEnabled(boolean enabled) {
        long now = System.currentTimeMillis();
        List<Alarm> all = listAlarms();
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (Alarm a : all) {
                a.enabled = enabled;
                if (!enabled) {
                    a.snoozeUntilMs = 0;
                    a.snoozeRemaining = 0;
                }
                a.nextTriggerMs = a.computeNextTriggerMs(now);
                ContentValues cv = new ContentValues();
                cv.put("enabled", a.enabled ? 1 : 0);
                cv.put("snooze_until_ms", a.snoozeUntilMs);
                cv.put("snooze_remaining", a.snoozeRemaining);
                cv.put("next_trigger_ms", a.nextTriggerMs);
                db.update("alarms", cv, "id=?", new String[]{String.valueOf(a.id)});
            }
            db.execSQL("UPDATE alarm_groups SET enabled=" + (enabled ? 1 : 0));
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public synchronized void deleteAlarm(long id) {
        getWritableDatabase().delete("alarms", "id=?", new String[]{String.valueOf(id)});
    }

    public synchronized int deleteAlarms(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return 0;
        SQLiteDatabase db = getWritableDatabase();
        int count = 0;
        db.beginTransaction();
        try {
            for (Long id : ids) {
                count += db.delete("alarms", "id=?", new String[]{String.valueOf(id)});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return count;
    }

    public synchronized void assignGroupToAlarms(List<Long> ids, long groupId) {
        if (ids == null || ids.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues cv = new ContentValues();
            cv.put("group_id", groupId);
            for (Long id : ids) {
                db.update("alarms", cv, "id=?", new String[]{String.valueOf(id)});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    // ---- Groups (unlimited / 1000+) ----

    public synchronized long createGroup(String name) {
        ContentValues cv = new ContentValues();
        cv.put("name", name.trim());
        cv.put("enabled", 1);
        cv.put("collapsed", 0);
        cv.put("created_at", System.currentTimeMillis());
        return getWritableDatabase().insert("alarm_groups", null, cv);
    }

    public synchronized AlarmGroup findGroupByName(String name) {
        if (name == null) return null;
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT * FROM alarm_groups WHERE LOWER(name)=LOWER(?) LIMIT 1",
                new String[]{name.trim()})) {
            if (c.moveToFirst()) return cursorToGroup(c);
        }
        return null;
    }

    public synchronized AlarmGroup getGroup(long id) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT * FROM alarm_groups WHERE id=?", new String[]{String.valueOf(id)})) {
            if (c.moveToFirst()) return cursorToGroup(c);
        }
        return null;
    }

    public synchronized List<AlarmGroup> listGroups() {
        List<AlarmGroup> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT * FROM alarm_groups ORDER BY id ASC", null)) {
            while (c.moveToNext()) out.add(cursorToGroup(c));
        }
        return out;
    }

    private AlarmGroup cursorToGroup(Cursor c) {
        AlarmGroup g = new AlarmGroup();
        g.id = c.getLong(c.getColumnIndexOrThrow("id"));
        g.name = c.getString(c.getColumnIndexOrThrow("name"));
        g.enabled = c.getInt(c.getColumnIndexOrThrow("enabled")) == 1;
        g.collapsed = c.getInt(c.getColumnIndexOrThrow("collapsed")) == 1;
        g.sortOrder = c.getInt(c.getColumnIndexOrThrow("sort_order"));
        g.createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"));
        return g;
    }

    public synchronized void renameGroup(long groupId, String newName) {
        ContentValues cv = new ContentValues();
        cv.put("name", newName.trim());
        getWritableDatabase().update("alarm_groups", cv, "id=?", new String[]{String.valueOf(groupId)});
    }

    public synchronized void setGroupCollapsed(long groupId, boolean collapsed) {
        ContentValues cv = new ContentValues();
        cv.put("collapsed", collapsed ? 1 : 0);
        getWritableDatabase().update("alarm_groups", cv, "id=?", new String[]{String.valueOf(groupId)});
    }

    public synchronized void setGroupEnabled(long groupId, boolean enabled) {
        long now = System.currentTimeMillis();
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues gcv = new ContentValues();
            gcv.put("enabled", enabled ? 1 : 0);
            db.update("alarm_groups", gcv, "id=?", new String[]{String.valueOf(groupId)});

            List<Alarm> inGroup = new ArrayList<>();
            try (Cursor c = db.rawQuery("SELECT * FROM alarms WHERE group_id=?", new String[]{String.valueOf(groupId)})) {
                while (c.moveToNext()) inGroup.add(cursorToAlarm(c));
            }
            for (Alarm a : inGroup) {
                a.enabled = enabled;
                if (!enabled) {
                    a.snoozeUntilMs = 0;
                    a.snoozeRemaining = 0;
                }
                a.nextTriggerMs = a.computeNextTriggerMs(now);
                ContentValues acv = new ContentValues();
                acv.put("enabled", enabled ? 1 : 0);
                acv.put("snooze_until_ms", a.snoozeUntilMs);
                acv.put("snooze_remaining", a.snoozeRemaining);
                acv.put("next_trigger_ms", a.nextTriggerMs);
                db.update("alarms", acv, "id=?", new String[]{String.valueOf(a.id)});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public synchronized void deleteGroup(long groupId, boolean deleteAlarmsInside) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (deleteAlarmsInside) {
                db.delete("alarms", "group_id=?", new String[]{String.valueOf(groupId)});
            } else {
                ContentValues cv = new ContentValues();
                cv.put("group_id", -1);
                db.update("alarms", cv, "group_id=?", new String[]{String.valueOf(groupId)});
            }
            db.delete("alarm_groups", "id=?", new String[]{String.valueOf(groupId)});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    // ---- World Clocks ----

    public synchronized List<WorldCity> listWorldClocks() {
        List<WorldCity> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT * FROM world_clocks ORDER BY sort_order ASC, id ASC", null)) {
            while (c.moveToNext()) {
                out.add(new WorldCity(
                        c.getLong(c.getColumnIndexOrThrow("id")),
                        c.getString(c.getColumnIndexOrThrow("name")),
                        c.getString(c.getColumnIndexOrThrow("zone_id")),
                        c.getInt(c.getColumnIndexOrThrow("sort_order"))
                ));
            }
        }
        return out;
    }

    public synchronized long addWorldClock(String name, String zoneId) {
        ContentValues cv = new ContentValues();
        cv.put("name", name);
        cv.put("zone_id", zoneId);
        cv.put("sort_order", (int) (System.currentTimeMillis() / 1000));
        return getWritableDatabase().insert("world_clocks", null, cv);
    }

    public synchronized void deleteWorldClock(long id) {
        getWritableDatabase().delete("world_clocks", "id=?", new String[]{String.valueOf(id)});
    }

    // ---- Timer Presets ----

    public synchronized List<Long> listTimerPresetsSeconds() {
        List<Long> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT seconds FROM timer_presets ORDER BY id ASC", null)) {
            while (c.moveToNext()) out.add(c.getLong(0));
        }
        return out;
    }

    public synchronized void addTimerPreset(long seconds) {
        if (seconds <= 0) return;
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id FROM timer_presets WHERE seconds=? LIMIT 1",
                new String[]{String.valueOf(seconds)})) {
            if (c.moveToFirst()) return; // avoid duplicate presets
        }
        ContentValues cv = new ContentValues();
        cv.put("label", "");
        cv.put("seconds", seconds);
        getWritableDatabase().insert("timer_presets", null, cv);
    }

    public synchronized void deleteTimerPresetBySeconds(long seconds) {
        getWritableDatabase().delete("timer_presets", "seconds=?", new String[]{String.valueOf(seconds)});
    }
}
