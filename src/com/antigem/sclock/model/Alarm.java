package com.antigem.sclock.model;

import android.content.Context;

import com.antigem.sclock.LocaleHelper;
import com.antigem.sclock.R;

import org.json.JSONException;
import org.json.JSONObject;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.Locale;

public class Alarm {
    public long id = -1;
    public int hour = 7;
    public int minute = 0;
    public String label = "";
    public boolean enabled = true;
    public int daysMask = 0; // bit 0 = Mon ... bit 6 = Sun
    public long specificEpochDay = -1;
    public long groupId = -1;

    public boolean soundEnabled = true;
    public String soundMode = "ringtone"; // ringtone | custom_audio | simpmusic_genre | local_random
    public String soundUri = "";
    public String soundTitle = "Homecoming";
    public String musicGenre = "hiphop";
    public boolean ttsAnnounce = false;
    public int volume = 80;
    public boolean gradualVolume = true;

    public boolean vibrateEnabled = true;
    public String vibratePattern = "Basic call";

    public boolean snoozeEnabled = true;
    public int snoozeInterval = 5;
    public int snoozeCount = 3; // -1 = infinite
    public int snoozeRemaining = 0;
    public long snoozeUntilMs = 0;

    public String bgStyle = "aurora";
    public long nextTriggerMs = 0;
    public int sortOrder = 0;

    public Alarm() {}

    public String formatTime() {
        return String.format(Locale.US, "%02d:%02d", hour, minute);
    }

    public long computeNextTriggerMs(long nowMs) {
        if (!enabled) return 0;
        if (snoozeUntilMs > nowMs) return snoozeUntilMs;

        ZoneId zone = ZoneId.systemDefault();
        LocalDateTime nowDt = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zone);
        LocalDate today = nowDt.toLocalDate();

        if (daysMask == 0) {
            LocalDate targetDate;
            if (specificEpochDay > 0) {
                targetDate = LocalDate.ofEpochDay(specificEpochDay);
                LocalDateTime dt = targetDate.atTime(hour, minute);
                long ts = dt.atZone(zone).toInstant().toEpochMilli();
                if (ts <= nowMs) {
                    // Fallback to next occurrence if specific date passed while re-enabling
                    targetDate = today;
                    dt = targetDate.atTime(hour, minute);
                    if (!dt.isAfter(nowDt)) dt = dt.plusDays(1);
                    return dt.atZone(zone).toInstant().toEpochMilli();
                }
                return ts;
            } else {
                LocalDateTime dt = today.atTime(hour, minute);
                if (!dt.isAfter(nowDt)) dt = dt.plusDays(1);
                return dt.atZone(zone).toInstant().toEpochMilli();
            }
        }

        for (int offset = 0; offset <= 7; offset++) {
            LocalDate d = today.plusDays(offset);
            int bit = d.getDayOfWeek().getValue() - 1; // Mon=0..Sun=6
            if ((daysMask & (1 << bit)) != 0) {
                LocalDateTime dt = d.atTime(hour, minute);
                if (dt.isAfter(nowDt)) {
                    return dt.atZone(zone).toInstant().toEpochMilli();
                }
            }
        }
        return 0;
    }

    public String formatSchedule(Context ctx, long nowMs) {
        if (snoozeUntilMs > nowMs) {
            LocalDateTime dt = LocalDateTime.ofInstant(Instant.ofEpochMilli(snoozeUntilMs), ZoneId.systemDefault());
            return ctx.getString(R.string.snoozed_until, dt.getHour(), dt.getMinute());
        }
        if (daysMask == 0) {
            ZoneId zone = ZoneId.systemDefault();
            LocalDateTime nowDt = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zone);
            LocalDate target;
            if (specificEpochDay > 0) {
                target = LocalDate.ofEpochDay(specificEpochDay);
                if (!target.atTime(hour, minute).isAfter(nowDt)) {
                    target = nowDt.toLocalDate();
                    if (!target.atTime(hour, minute).isAfter(nowDt)) target = target.plusDays(1);
                }
            } else {
                target = nowDt.toLocalDate();
                if (!target.atTime(hour, minute).isAfter(nowDt)) target = target.plusDays(1);
            }
            Locale loc = LocaleHelper.getEffectiveLocale(ctx);
            String dow = target.getDayOfWeek().getDisplayName(TextStyle.SHORT, loc);
            String mon = target.getMonth().getDisplayName(TextStyle.SHORT, loc);
            return dow + ", " + target.getDayOfMonth() + " " + mon;
        }
        if (daysMask == 127) return ctx.getString(R.string.repeat_everyday);
        if (daysMask == 31) return ctx.getString(R.string.repeat_weekdays);
        if (daysMask == 96) return ctx.getString(R.string.repeat_weekends);
        String[] names = ctx.getResources().getStringArray(R.array.weekday_short);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 7; i++) {
            if ((daysMask & (1 << i)) != 0) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(names[i]);
            }
        }
        return sb.toString();
    }

    public String formatSnoozeSummary(Context ctx) {
        String rep;
        if (snoozeCount < 0) {
            rep = ctx.getString(R.string.snooze_rep_forever_short);
        } else if (snoozeCount == 3) {
            rep = ctx.getString(R.string.snooze_rep_3_short);
        } else {
            rep = ctx.getString(R.string.snooze_rep_n_short, snoozeCount);
        }
        return ctx.getString(R.string.snooze_summary, snoozeInterval, rep);
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("time", formatTime());
        o.put("hour", hour);
        o.put("minute", minute);
        o.put("label", label != null ? label : "");
        o.put("enabled", enabled);
        o.put("days_mask", daysMask);
        o.put("days", daysMaskToString(daysMask));
        o.put("specific_epoch_day", specificEpochDay);
        o.put("group_id", groupId);
        o.put("sound_enabled", soundEnabled);
        o.put("sound_mode", soundMode);
        o.put("sound_uri", soundUri != null ? soundUri : "");
        o.put("sound_title", soundTitle != null ? soundTitle : "");
        o.put("music_genre", musicGenre != null ? musicGenre : "");
        o.put("tts_announce", ttsAnnounce);
        o.put("volume", volume);
        o.put("gradual_volume", gradualVolume);
        o.put("vibrate_enabled", vibrateEnabled);
        o.put("vibrate_pattern", vibratePattern);
        o.put("snooze_enabled", snoozeEnabled);
        o.put("snooze_interval", snoozeInterval);
        o.put("snooze_count", snoozeCount);
        o.put("bg_style", bgStyle);
        o.put("next_trigger_ms", nextTriggerMs);
        return o;
    }

    public static String daysMaskToString(int mask) {
        if (mask == 0) return "";
        String[] codes = {"mon", "tue", "wed", "thu", "fri", "sat", "sun"};
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 7; i++) {
            if ((mask & (1 << i)) != 0) {
                if (sb.length() > 0) sb.append(",");
                sb.append(codes[i]);
            }
        }
        return sb.toString();
    }

    public static int parseDaysString(String s) {
        if (s == null || s.trim().isEmpty()) return 0;
        String lower = s.trim().toLowerCase(Locale.US);
        if (lower.equals("daily") || lower.equals("everyday") || lower.equals("all")) return 127;
        if (lower.equals("weekdays") || lower.equals("workdays")) return 31;
        if (lower.equals("weekends")) return 96;
        int mask = 0;
        for (String part : lower.split("[,\\s]+")) {
            switch (part) {
                case "mon": case "mo": case "1": case "пн": mask |= 1; break;
                case "tue": case "tu": case "2": case "вт": mask |= 2; break;
                case "wed": case "we": case "3": case "ср": mask |= 4; break;
                case "thu": case "th": case "4": case "чт": mask |= 8; break;
                case "fri": case "fr": case "5": case "пт": mask |= 16; break;
                case "sat": case "sa": case "6": case "сб": mask |= 32; break;
                case "sun": case "su": case "7": case "0": case "вс": mask |= 64; break;
            }
        }
        return mask;
    }
}
