package com.antigem.sclock.ipc;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.service.notification.StatusBarNotification;

import com.antigem.sclock.BridgeConfig;
import com.antigem.sclock.alarm.AlarmScheduler;
import com.antigem.sclock.alarm.GenreMusicCatalog;
import com.antigem.sclock.data.ClockDatabase;
import com.antigem.sclock.model.Alarm;
import com.antigem.sclock.model.AlarmGroup;
import com.antigem.sclock.service.TimerStopwatchService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class CommandHandler {
    public static JSONObject handle(Context ctx, String cmd, String payloadStr) {
        JSONObject res = new JSONObject();
        try {
            ClockDatabase db = ClockDatabase.get(ctx);
            JSONObject payload = (payloadStr != null && !payloadStr.trim().isEmpty())
                    ? new JSONObject(payloadStr) : new JSONObject();

            boolean mutated = false;
            switch (cmd) {
                case "ping": {
                    res.put("ok", true);
                    res.put("app", "com.antigem.sclock");
                    break;
                }
                case "live_status": {
                    res.put("ok", true);
                    NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                    boolean canPromote = true;
                    int chImp = -1;
                    JSONArray actArr = new JSONArray();
                    if (nm != null) {
                        if (Build.VERSION.SDK_INT >= 36) {
                            try {
                                Object v = NotificationManager.class.getMethod("canPostPromotedNotifications").invoke(nm);
                                if (v instanceof Boolean) canPromote = (Boolean) v;
                            } catch (Throwable ignored) {}
                        }
                        if (Build.VERSION.SDK_INT >= 26) {
                            NotificationChannel ch = nm.getNotificationChannel("sclock_live_chip_v2");
                            if (ch != null) chImp = ch.getImportance();
                        }
                        if (Build.VERSION.SDK_INT >= 23) {
                            for (StatusBarNotification sbn : nm.getActiveNotifications()) {
                                Notification n = sbn.getNotification();
                                JSONObject jo = new JSONObject();
                                jo.put("id", sbn.getId());
                                jo.put("title", String.valueOf(n.extras.get(Notification.EXTRA_TITLE)));
                                jo.put("template", String.valueOf(n.extras.get("android.template")));
                                jo.put("flags", n.flags);
                                try {
                                    jo.put("is_request_promoted_ongoing",
                                            Notification.class.getMethod("isRequestPromotedOngoing").invoke(n));
                                } catch (Throwable t) {
                                    jo.put("is_request_promoted_ongoing_err", String.valueOf(t));
                                }
                                try {
                                    jo.put("has_promotable_characteristics",
                                            Notification.class.getMethod("hasPromotableCharacteristics").invoke(n));
                                } catch (Throwable t) {
                                    jo.put("has_promotable_characteristics_err", String.valueOf(t));
                                }
                                try {
                                    jo.put("is_promoted_ongoing",
                                            Notification.class.getMethod("isPromotedOngoing").invoke(n));
                                } catch (Throwable t) {
                                    jo.put("is_promoted_ongoing_err", String.valueOf(t));
                                }
                                try {
                                    jo.put("short_critical_text",
                                            String.valueOf(Notification.class.getMethod("getShortCriticalText").invoke(n)));
                                } catch (Throwable t) {
                                    jo.put("short_critical_text_err", String.valueOf(t));
                                }
                                actArr.put(jo);
                            }
                        }
                    }
                    res.put("can_post_promoted", canPromote);
                    res.put("channel_importance", chImp);
                    res.put("last_promotable_check", TimerStopwatchService.getLastPromotableCheck());
                    res.put("last_pick_debug", GenreMusicCatalog.getLastPickDebug(ctx));
                    res.put("active_notifications", actArr);
                    break;
                }
                case "list":
                case "get_state": {
                    res.put("ok", true);
                    res.put("state", buildStateJson(db));
                    break;
                }
                case "add_alarm": {
                    Alarm a = parseAlarm(payload, db, null);
                    long id = db.upsertAlarm(a);
                    mutated = true;
                    res.put("ok", true);
                    res.put("id", id);
                    res.put("alarm", db.getAlarm(id).toJson());
                    break;
                }
                case "batch_add_alarms": {
                    JSONArray arr = payload.getJSONArray("alarms");
                    List<Alarm> batch = new ArrayList<>(arr.length());
                    for (int i = 0; i < arr.length(); i++) {
                        batch.add(parseAlarm(arr.getJSONObject(i), db, null));
                    }
                    List<Long> ids = db.insertAlarmsBatch(batch);
                    mutated = true;
                    res.put("ok", true);
                    res.put("count", ids.size());
                    JSONArray jIds = new JSONArray();
                    for (Long id : ids) jIds.put(id);
                    res.put("ids", jIds);
                    break;
                }
                case "update_alarm": {
                    long id = payload.getLong("id");
                    Alarm existing = db.getAlarm(id);
                    if (existing == null) {
                        res.put("ok", false);
                        res.put("error", "Alarm not found: " + id);
                        break;
                    }
                    Alarm updated = parseAlarm(payload, db, existing);
                    db.upsertAlarm(updated);
                    mutated = true;
                    res.put("ok", true);
                    res.put("alarm", db.getAlarm(id).toJson());
                    break;
                }
                case "toggle_alarm": {
                    long id = payload.getLong("id");
                    Alarm existing = db.getAlarm(id);
                    if (existing == null) {
                        res.put("ok", false);
                        res.put("error", "Alarm not found: " + id);
                        break;
                    }
                    boolean nextState = payload.has("enabled") ? payload.getBoolean("enabled") : !existing.enabled;
                    db.setAlarmEnabled(id, nextState);
                    mutated = true;
                    res.put("ok", true);
                    res.put("id", id);
                    res.put("enabled", nextState);
                    break;
                }
                case "delete_alarm": {
                    if (payload.has("ids")) {
                        JSONArray arr = payload.getJSONArray("ids");
                        List<Long> ids = new ArrayList<>();
                        for (int i = 0; i < arr.length(); i++) ids.add(arr.getLong(i));
                        int n = db.deleteAlarms(ids);
                        mutated = true;
                        res.put("ok", true);
                        res.put("deleted", n);
                    } else {
                        long id = payload.getLong("id");
                        db.deleteAlarm(id);
                        mutated = true;
                        res.put("ok", true);
                        res.put("deleted", 1);
                    }
                    break;
                }
                case "set_all_enabled": {
                    boolean en = payload.getBoolean("enabled");
                    db.setAllAlarmsEnabled(en);
                    mutated = true;
                    res.put("ok", true);
                    res.put("enabled", en);
                    break;
                }
                case "create_group": {
                    String name = payload.getString("name");
                    AlarmGroup existing = db.findGroupByName(name);
                    long gid = existing != null ? existing.id : db.createGroup(name);
                    if (payload.has("alarm_ids")) {
                        JSONArray arr = payload.getJSONArray("alarm_ids");
                        List<Long> ids = new ArrayList<>();
                        for (int i = 0; i < arr.length(); i++) ids.add(arr.getLong(i));
                        db.assignGroupToAlarms(ids, gid);
                    }
                    mutated = true;
                    res.put("ok", true);
                    res.put("group_id", gid);
                    break;
                }
                case "toggle_group": {
                    AlarmGroup g = resolveGroup(payload, db);
                    if (g == null) {
                        res.put("ok", false);
                        res.put("error", "Group not found");
                        break;
                    }
                    boolean nextState = payload.has("enabled") ? payload.getBoolean("enabled") : !g.enabled;
                    db.setGroupEnabled(g.id, nextState);
                    mutated = true;
                    res.put("ok", true);
                    res.put("group_id", g.id);
                    res.put("enabled", nextState);
                    break;
                }
                case "rename_group": {
                    AlarmGroup g = resolveGroup(payload, db);
                    if (g == null) {
                        res.put("ok", false);
                        res.put("error", "Group not found");
                        break;
                    }
                    db.renameGroup(g.id, payload.getString("new_name"));
                    mutated = true;
                    res.put("ok", true);
                    break;
                }
                case "delete_group": {
                    AlarmGroup g = resolveGroup(payload, db);
                    if (g == null) {
                        res.put("ok", false);
                        res.put("error", "Group not found");
                        break;
                    }
                    boolean deleteAlarms = payload.optBoolean("delete_alarms", false);
                    db.deleteGroup(g.id, deleteAlarms);
                    mutated = true;
                    res.put("ok", true);
                    break;
                }
                default:
                    res.put("ok", false);
                    res.put("error", "Unknown command: " + cmd);
                    break;
            }

            if (mutated) {
                AlarmScheduler.rescheduleAll(ctx);
                Intent refresh = new Intent(BridgeConfig.ACTION_UI_REFRESH);
                refresh.setPackage(ctx.getPackageName());
                ctx.sendBroadcast(refresh);
            }
        } catch (Throwable e) {
            try {
                res.put("ok", false);
                res.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
            } catch (Throwable ignored) {}
        }
        return res;
    }

    private static AlarmGroup resolveGroup(JSONObject p, ClockDatabase db) throws Exception {
        if (p.has("group_id")) return db.getGroup(p.getLong("group_id"));
        if (p.has("id")) return db.getGroup(p.getLong("id"));
        if (p.has("name")) return db.findGroupByName(p.getString("name"));
        return null;
    }

    private static Alarm parseAlarm(JSONObject p, ClockDatabase db, Alarm base) throws Exception {
        Alarm a = base != null ? base : new Alarm();
        if (p.has("time")) {
            String[] parts = p.getString("time").trim().split(":");
            a.hour = Integer.parseInt(parts[0]);
            a.minute = Integer.parseInt(parts[1]);
        }
        if (p.has("hour")) a.hour = p.getInt("hour");
        if (p.has("minute")) a.minute = p.getInt("minute");
        if (p.has("label")) a.label = p.getString("label");
        if (p.has("enabled")) a.enabled = p.getBoolean("enabled");
        if (p.has("days")) a.daysMask = Alarm.parseDaysString(p.getString("days"));
        if (p.has("days_mask")) a.daysMask = p.getInt("days_mask");
        if (p.has("group_id")) a.groupId = p.getLong("group_id");
        if (p.has("group_name")) {
            String gname = p.getString("group_name").trim();
            if (gname.isEmpty()) {
                a.groupId = -1;
            } else {
                AlarmGroup g = db.findGroupByName(gname);
                a.groupId = g != null ? g.id : db.createGroup(gname);
            }
        }
        if (p.has("sound_enabled")) a.soundEnabled = p.getBoolean("sound_enabled");
        if (p.has("sound_mode")) a.soundMode = p.getString("sound_mode");
        if (p.has("sound_uri")) a.soundUri = p.getString("sound_uri");
        if (p.has("sound_title")) a.soundTitle = p.getString("sound_title");
        if (p.has("music_genre")) a.musicGenre = p.getString("music_genre");
        if (p.has("tts_announce")) a.ttsAnnounce = p.getBoolean("tts_announce");
        if (p.has("volume")) a.volume = p.getInt("volume");
        if (p.has("vibrate_enabled")) a.vibrateEnabled = p.getBoolean("vibrate_enabled");
        if (p.has("snooze_enabled")) a.snoozeEnabled = p.getBoolean("snooze_enabled");
        if (p.has("snooze_interval")) a.snoozeInterval = p.getInt("snooze_interval");
        if (p.has("snooze_count")) a.snoozeCount = p.getInt("snooze_count");
        if (p.has("bg_style")) a.bgStyle = p.getString("bg_style");
        return a;
    }

    private static JSONObject buildStateJson(ClockDatabase db) throws Exception {
        List<Alarm> alarms = db.listAlarms();
        List<AlarmGroup> groups = db.listGroups();

        Map<Long, Integer> totalByGroup = new HashMap<>();
        Map<Long, Integer> enabledByGroup = new HashMap<>();
        for (Alarm a : alarms) {
            totalByGroup.put(a.groupId, totalByGroup.getOrDefault(a.groupId, 0) + 1);
            if (a.enabled) enabledByGroup.put(a.groupId, enabledByGroup.getOrDefault(a.groupId, 0) + 1);
        }

        JSONArray gArr = new JSONArray();
        for (AlarmGroup g : groups) {
            gArr.put(g.toJson(totalByGroup.getOrDefault(g.id, 0), enabledByGroup.getOrDefault(g.id, 0)));
        }

        JSONArray aArr = new JSONArray();
        for (Alarm a : alarms) {
            aArr.put(a.toJson());
        }

        JSONObject state = new JSONObject();
        state.put("total_alarms", alarms.size());
        state.put("total_groups", groups.size());
        state.put("groups", gArr);
        state.put("alarms", aArr);
        return state;
    }
}
