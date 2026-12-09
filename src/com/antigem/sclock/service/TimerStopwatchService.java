package com.antigem.sclock.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import com.antigem.sclock.LocaleHelper;
import com.antigem.sclock.R;
import com.antigem.sclock.ui.MainActivity;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

public class TimerStopwatchService extends Service {
    public static final String ACTION_SYNC = "com.antigem.sclock.TIMER_SYNC";
    public static final String ACTION_STOP_ALL_RINGING = "com.antigem.sclock.TIMER_STOP_RING";
    public static final String ACTION_TIMER_TOGGLE_SOONEST = "com.antigem.sclock.TIMER_TOGGLE_SOONEST";
    public static final String ACTION_TIMER_PLUS1_SOONEST = "com.antigem.sclock.TIMER_PLUS1_SOONEST";
    public static final String ACTION_SW_TOGGLE = "com.antigem.sclock.SW_TOGGLE";
    public static final String ACTION_SW_RESET = "com.antigem.sclock.SW_RESET";

    private static final String CHANNEL_LIVE_ID = "sclock_live_chip_v2";
    private static final int NOTIF_ID_TIMER = 9101;
    private static final int NOTIF_ID_STOPWATCH = 9104;

    private static final int METRIC_TIMER_RUN = 1;
    private static final int METRIC_TIMER_PAUSE = 2;
    private static final int METRIC_SW_RUN = 3;
    private static final int METRIC_SW_PAUSE = 4;

    public static class ActiveTimer {
        public final long id;
        public String label;
        public long totalMs;
        public long remainingMs;
        public long endWallMs;
        public boolean running;
        public boolean paused;
        public boolean ringing;

        public ActiveTimer(long id, String label, long totalMs) {
            this.id = id;
            this.label = label;
            this.totalMs = totalMs;
            this.remainingMs = totalMs;
            this.endWallMs = System.currentTimeMillis() + totalMs;
            this.running = true;
            this.paused = false;
            this.ringing = false;
        }

        public long currentRemainingMs(long nowMs) {
            if (ringing) return 0;
            if (paused || !running) return Math.max(0, remainingMs);
            return Math.max(0, endWallMs - nowMs);
        }
    }

    public static class SwLapItem {
        public final int idx;
        public final long delta;
        public final long total;

        public SwLapItem(int idx, long delta, long total) {
            this.idx = idx;
            this.delta = delta;
            this.total = total;
        }
    }

    private static final List<ActiveTimer> TIMERS = new ArrayList<>();
    private static long nextTimerId = 1;

    private static boolean swActive = false;
    private static boolean swRunning = false;
    private static long swStartElapsed = 0;
    private static long swAccumulatedMs = 0;
    private static long swLastLapTotal = 0;
    private static final List<SwLapItem> SW_LAPS = new ArrayList<>();
    private static volatile Boolean lastPromotableCheck = null;

    public static Boolean getLastPromotableCheck() {
        return lastPromotableCheck;
    }

    public static synchronized List<ActiveTimer> getTimersSnapshot() {
        return new ArrayList<>(TIMERS);
    }

    public static synchronized ActiveTimer startNewTimer(Context ctx, String label, long totalMs) {
        if (totalMs <= 0) return null;
        String title = (label != null && !label.trim().isEmpty())
                ? label.trim()
                : LocaleHelper.wrap(ctx).getString(R.string.timer_default_name, nextTimerId);
        ActiveTimer t = new ActiveTimer(nextTimerId++, title, totalMs);
        TIMERS.add(t);
        syncService(ctx);
        return t;
    }

    public static synchronized void pauseOrResumeTimer(Context ctx, long id) {
        long now = System.currentTimeMillis();
        for (ActiveTimer t : TIMERS) {
            if (t.id == id) {
                if (t.ringing) {
                    t.ringing = false;
                    t.running = false;
                    TIMERS.remove(t);
                } else if (!t.paused) {
                    t.remainingMs = t.currentRemainingMs(now);
                    t.paused = true;
                } else {
                    t.endWallMs = now + t.remainingMs;
                    t.paused = false;
                }
                break;
            }
        }
        syncService(ctx);
    }

    public static synchronized void addMinute(Context ctx, long id) {
        long now = System.currentTimeMillis();
        for (ActiveTimer t : TIMERS) {
            if (t.id == id) {
                t.totalMs += 60000L;
                if (t.ringing) {
                    t.ringing = false;
                    t.running = true;
                    t.paused = false;
                    t.remainingMs = 60000L;
                    t.endWallMs = now + 60000L;
                } else if (t.paused) {
                    t.remainingMs += 60000L;
                } else {
                    t.endWallMs += 60000L;
                }
                break;
            }
        }
        syncService(ctx);
    }

    public static synchronized void cancelTimer(Context ctx, long id) {
        Iterator<ActiveTimer> it = TIMERS.iterator();
        while (it.hasNext()) {
            if (it.next().id == id) {
                it.remove();
                break;
            }
        }
        syncService(ctx);
    }

    public static synchronized void toggleStopwatch(Context ctx) {
        long elapsedNow = SystemClock.elapsedRealtime();
        if (!swRunning) {
            swActive = true;
            swRunning = true;
            swStartElapsed = elapsedNow;
        } else {
            swAccumulatedMs += (elapsedNow - swStartElapsed);
            swRunning = false;
        }
        syncService(ctx);
    }

    public static synchronized void lapOrResetStopwatch(Context ctx) {
        if (swRunning) {
            long total = swAccumulatedMs + (SystemClock.elapsedRealtime() - swStartElapsed);
            long delta = total - swLastLapTotal;
            swLastLapTotal = total;
            SW_LAPS.add(0, new SwLapItem(SW_LAPS.size() + 1, delta, total));
            syncService(ctx);
        } else {
            resetStopwatch(ctx);
        }
    }

    public static synchronized void resetStopwatch(Context ctx) {
        swActive = false;
        swRunning = false;
        swAccumulatedMs = 0;
        swStartElapsed = 0;
        swLastLapTotal = 0;
        SW_LAPS.clear();
        syncService(ctx);
    }

    public static synchronized boolean isStopwatchActive() {
        return swActive;
    }

    public static synchronized boolean isStopwatchRunning() {
        return swRunning;
    }

    public static synchronized long getStopwatchElapsedMs() {
        if (swRunning) {
            return swAccumulatedMs + (SystemClock.elapsedRealtime() - swStartElapsed);
        }
        return swAccumulatedMs;
    }

    public static synchronized List<SwLapItem> getStopwatchLapsSnapshot() {
        return new ArrayList<>(SW_LAPS);
    }

    private static void syncService(Context ctx) {
        Intent it = new Intent(ctx, TimerStopwatchService.class);
        if (TIMERS.isEmpty() && !swActive) {
            it.setAction(ACTION_STOP_ALL_RINGING);
            try {
                ctx.startService(it);
            } catch (Exception ignored) {}
        } else {
            it.setAction(ACTION_SYNC);
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(it);
            else ctx.startService(it);
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaPlayer ringPlayer;
    private int currentForegroundId = 0;
    private String lastTimerSig = "";
    private String lastSwSig = "";

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.wrap(newBase));
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP_ALL_RINGING.equals(action)) {
            synchronized (TimerStopwatchService.class) {
                boolean anyRinging = false;
                for (ActiveTimer t : TIMERS) {
                    if (t.ringing) { anyRinging = true; break; }
                }
                if (anyRinging) {
                    Iterator<ActiveTimer> it = TIMERS.iterator();
                    while (it.hasNext()) {
                        if (it.next().ringing) it.remove();
                    }
                } else {
                    TIMERS.clear();
                }
            }
        } else if (ACTION_TIMER_TOGGLE_SOONEST.equals(action)) {
            ActiveTimer target = findSoonestTimerLocked();
            if (target != null) pauseOrResumeTimer(this, target.id);
        } else if (ACTION_TIMER_PLUS1_SOONEST.equals(action)) {
            ActiveTimer target = findRingingOrSoonestLocked();
            if (target != null) addMinute(this, target.id);
        } else if (ACTION_SW_TOGGLE.equals(action)) {
            toggleStopwatch(this);
        } else if (ACTION_SW_RESET.equals(action)) {
            resetStopwatch(this);
        }

        boolean hasTimers;
        boolean hasSw;
        synchronized (TimerStopwatchService.class) {
            hasTimers = !TIMERS.isEmpty();
            hasSw = swActive;
        }

        if (!hasTimers && !hasSw) {
            stopAll();
            stopSelf();
            return START_NOT_STICKY;
        }

        ensureChannel();
        lastTimerSig = "";
        lastSwSig = "";
        updateNotifications(true);
        handler.removeCallbacksAndMessages(null);
        handler.post(tickRunnable);
        return START_NOT_STICKY;
    }

    private static synchronized ActiveTimer findSoonestTimerLocked() {
        long now = System.currentTimeMillis();
        ActiveTimer best = null;
        long bestRem = Long.MAX_VALUE;
        for (ActiveTimer t : TIMERS) {
            if (!t.paused) {
                long rem = t.currentRemainingMs(now);
                if (rem < bestRem) {
                    bestRem = rem;
                    best = t;
                }
            }
        }
        return (best != null || TIMERS.isEmpty()) ? best : TIMERS.get(0);
    }

    private static synchronized ActiveTimer findRingingOrSoonestLocked() {
        for (ActiveTimer t : TIMERS) {
            if (t.ringing) return t;
        }
        return findSoonestTimerLocked();
    }

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            boolean anyRinging = false;
            boolean anyRunningTimer = false;
            boolean hasTimers;
            boolean hasSw;
            boolean swIsRunning;
            long now = System.currentTimeMillis();

            synchronized (TimerStopwatchService.class) {
                hasTimers = !TIMERS.isEmpty();
                hasSw = swActive;
                swIsRunning = swRunning;
                for (ActiveTimer t : TIMERS) {
                    if (!t.paused && !t.ringing) {
                        long rem = t.endWallMs - now;
                        if (rem <= 0) {
                            t.remainingMs = 0;
                            t.ringing = true;
                        } else {
                            t.remainingMs = rem;
                            anyRunningTimer = true;
                        }
                    }
                    if (t.ringing) anyRinging = true;
                }
            }

            if (!hasTimers && !hasSw) {
                stopAll();
                stopSelf();
                return;
            }

            if (anyRinging) {
                startRingIfNeeded();
            } else {
                stopRingOnly();
            }

            updateNotifications(false);

            if (anyRunningTimer || anyRinging || swIsRunning) {
                handler.postDelayed(this, 500);
            }
        }
    };

    private void updateNotifications(boolean initial) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        boolean hasTimers;
        boolean hasSw;
        synchronized (TimerStopwatchService.class) {
            hasTimers = !TIMERS.isEmpty();
            hasSw = swActive;
        }

        if (hasTimers) {
            Notification timerNotif = buildTimerNotification();
            String sig = currentTimerSignature();
            if (initial || currentForegroundId != NOTIF_ID_TIMER) {
                if (currentForegroundId == NOTIF_ID_STOPWATCH && !hasSw) {
                    nm.cancel(NOTIF_ID_STOPWATCH);
                }
                startForeground(NOTIF_ID_TIMER, timerNotif);
                currentForegroundId = NOTIF_ID_TIMER;
                lastTimerSig = sig;
            } else if (!sig.equals(lastTimerSig)) {
                nm.notify(NOTIF_ID_TIMER, timerNotif);
                lastTimerSig = sig;
            }
        } else {
            nm.cancel(NOTIF_ID_TIMER);
            lastTimerSig = "";
        }

        if (hasSw) {
            Notification swNotif = buildStopwatchNotification();
            String sig = currentStopwatchSignature();
            if (!hasTimers && (initial || currentForegroundId != NOTIF_ID_STOPWATCH)) {
                startForeground(NOTIF_ID_STOPWATCH, swNotif);
                currentForegroundId = NOTIF_ID_STOPWATCH;
                lastSwSig = sig;
            } else if (!sig.equals(lastSwSig)) {
                nm.notify(NOTIF_ID_STOPWATCH, swNotif);
                lastSwSig = sig;
            }
        } else {
            nm.cancel(NOTIF_ID_STOPWATCH);
            lastSwSig = "";
        }
    }

    private String currentTimerSignature() {
        long now = System.currentTimeMillis();
        synchronized (TimerStopwatchService.class) {
            int count = TIMERS.size();
            int ringing = 0;
            boolean anyRunning = false;
            long soonestRem = Long.MAX_VALUE;
            for (ActiveTimer t : TIMERS) {
                if (t.ringing) ringing++;
                long rem = t.currentRemainingMs(now);
                if (!t.paused) anyRunning = true;
                if (rem < soonestRem) soonestRem = rem;
            }
            long sec = (soonestRem == Long.MAX_VALUE) ? 0 : Math.max(0, (soonestRem + 999) / 1000);
            return count + ":" + ringing + ":" + anyRunning + ":" + sec;
        }
    }

    private String currentStopwatchSignature() {
        synchronized (TimerStopwatchService.class) {
            long sec = Math.max(0, getStopwatchElapsedMs() / 1000);
            return swActive + ":" + swRunning + ":" + SW_LAPS.size() + ":" + sec;
        }
    }

    private Notification buildTimerNotification() {
        Context lctx = LocaleHelper.wrap(this);
        long now = System.currentTimeMillis();
        int count;
        int ringingCount = 0;
        boolean anyRunning = false;
        long soonestRem = Long.MAX_VALUE;
        long soonestEnd = 0;
        long soonestTotal = 60000L;
        long pausedRem = Long.MAX_VALUE;
        long pausedTotal = 60000L;
        String label = lctx.getString(R.string.tab_timer);

        synchronized (TimerStopwatchService.class) {
            count = TIMERS.size();
            for (ActiveTimer t : TIMERS) {
                if (t.ringing) ringingCount++;
                long rem = t.currentRemainingMs(now);
                if (!t.paused && !t.ringing) {
                    anyRunning = true;
                    if (rem < soonestRem) {
                        soonestRem = rem;
                        soonestEnd = t.endWallMs;
                        soonestTotal = Math.max(1L, t.totalMs);
                        label = t.label;
                    }
                } else if (t.paused && rem < pausedRem) {
                    pausedRem = rem;
                    pausedTotal = Math.max(1L, t.totalMs);
                    if (!anyRunning) label = t.label;
                }
            }
        }

        Intent open = new Intent(this, MainActivity.class);
        open.putExtra("tab", 3);
        PendingIntent pi = PendingIntent.getActivity(this, 9102, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent stopPi = PendingIntent.getService(this, 9103,
                new Intent(this, TimerStopwatchService.class).setAction(ACTION_STOP_ALL_RINGING),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent togglePi = PendingIntent.getService(this, 9105,
                new Intent(this, TimerStopwatchService.class).setAction(ACTION_TIMER_TOGGLE_SOONEST),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent plus1Pi = PendingIntent.getService(this, 9106,
                new Intent(this, TimerStopwatchService.class).setAction(ACTION_TIMER_PLUS1_SOONEST),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String title;
        String body;
        String shortText;
        int accentColor;
        int progressPct;
        boolean styled = false;

        Notification.Builder b = new Notification.Builder(this, CHANNEL_LIVE_ID)
                .setSmallIcon(R.drawable.ic_tab_timer)
                .setContentIntent(pi);

        if (ringingCount > 0) {
            title = lctx.getString(R.string.timer_finished_title);
            body = lctx.getString(R.string.timer_finished_body);
            shortText = lctx.getString(R.string.timer_done_short);
            accentColor = Color.parseColor("#FF5252");
            progressPct = 100;
            b.setCategory(Notification.CATEGORY_ALARM)
                    .setShowWhen(false)
                    .setUsesChronometer(false)
                    .addAction(new Notification.Action.Builder(null, lctx.getString(R.string.action_stop), stopPi).build())
                    .addAction(new Notification.Action.Builder(null, "+1:00", plus1Pi).build());
            styled = tryApplyProgressStyle(b, progressPct, false, accentColor);
        } else if (anyRunning) {
            title = count > 1 ? lctx.getString(R.string.timer_timers_count, count) : label;
            body = count > 1
                    ? lctx.getString(R.string.timer_active_count_until, count, formatClockHHMM(soonestEnd))
                    : lctx.getString(R.string.timer_ends_at, formatClockHHMM(soonestEnd));
            shortText = formatShortChipTime(soonestRem, true);
            accentColor = soonestRem <= 10000L ? Color.parseColor("#FF5252") : Color.parseColor("#6373FA");
            progressPct = (int) Math.round(((soonestTotal - soonestRem) * 100.0) / Math.max(1L, soonestTotal));
            b.setCategory(Notification.CATEGORY_STOPWATCH)
                    .setShowWhen(true)
                    .setUsesChronometer(true)
                    .setChronometerCountDown(true)
                    .setWhen(soonestEnd)
                    .addAction(new Notification.Action.Builder(null, "+1:00", plus1Pi).build())
                    .addAction(new Notification.Action.Builder(null, lctx.getString(R.string.action_pause), togglePi).build());
            styled = tryApplyMetricStyle(b, METRIC_TIMER_RUN, soonestRem, lctx.getString(R.string.timer_remaining_metric))
                    || tryApplyProgressStyle(b, progressPct, false, accentColor);
        } else {
            long remShow = pausedRem < Long.MAX_VALUE ? pausedRem : 0;
            title = count > 1 ? lctx.getString(R.string.timer_timers_paused_count, count) : label;
            body = lctx.getString(R.string.sw_paused_prefix, formatRemaining(remShow));
            shortText = formatShortChipTime(remShow, true);
            accentColor = Color.parseColor("#5C6478");
            progressPct = (int) Math.round(((pausedTotal - remShow) * 100.0) / Math.max(1L, pausedTotal));
            b.setCategory(Notification.CATEGORY_STOPWATCH)
                    .setShowWhen(false)
                    .setUsesChronometer(false)
                    .addAction(new Notification.Action.Builder(null, lctx.getString(R.string.action_resume), togglePi).build())
                    .addAction(new Notification.Action.Builder(null, lctx.getString(R.string.action_dismiss), stopPi).build());
            styled = tryApplyMetricStyle(b, METRIC_TIMER_PAUSE, remShow, lctx.getString(R.string.timer_paused_metric))
                    || tryApplyProgressStyle(b, progressPct, false, accentColor);
        }

        b.setContentTitle(title).setContentText(body);
        if (!styled) {
            b.setStyle(new Notification.BigTextStyle().bigText(body));
        }
        applyLiveChipConfig(b, shortText, accentColor);
        Notification n = b.build();
        try {
            Object p = Notification.class.getMethod("hasPromotableCharacteristics").invoke(n);
            if (p instanceof Boolean) lastPromotableCheck = (Boolean) p;
        } catch (Throwable ignored) {}
        return n;
    }

    private Notification buildStopwatchNotification() {
        long elapsedMs;
        boolean running;
        int lapCount;
        synchronized (TimerStopwatchService.class) {
            elapsedMs = getStopwatchElapsedMs();
            running = swRunning;
            lapCount = SW_LAPS.size();
        }

        Intent open = new Intent(this, MainActivity.class);
        open.putExtra("tab", 2);
        PendingIntent pi = PendingIntent.getActivity(this, 9107, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent togglePi = PendingIntent.getService(this, 9108,
                new Intent(this, TimerStopwatchService.class).setAction(ACTION_SW_TOGGLE),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent resetPi = PendingIntent.getService(this, 9109,
                new Intent(this, TimerStopwatchService.class).setAction(ACTION_SW_RESET),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Context lctx = LocaleHelper.wrap(this);
        String title = lctx.getString(R.string.tab_stopwatch);
        String body = running
                ? (lapCount > 0 ? lctx.getString(R.string.sw_laps_count, lapCount) : lctx.getString(R.string.sw_running))
                : lctx.getString(R.string.sw_paused_prefix, formatShortChipTime(elapsedMs, false));
        String shortText = formatShortChipTime(elapsedMs, false);
        int accentColor = running ? Color.parseColor("#3B82F6") : Color.parseColor("#5C6478");

        Notification.Builder b = new Notification.Builder(this, CHANNEL_LIVE_ID)
                .setSmallIcon(R.drawable.ic_tab_stopwatch)
                .setContentTitle(title)
                .setContentText(body)
                .setCategory(Notification.CATEGORY_STOPWATCH)
                .setContentIntent(pi)
                .addAction(new Notification.Action.Builder(null,
                        lctx.getString(running ? R.string.action_pause : R.string.action_resume), togglePi).build())
                .addAction(new Notification.Action.Builder(null, lctx.getString(R.string.action_reset), resetPi).build());

        if (running) {
            b.setShowWhen(true)
                    .setUsesChronometer(true)
                    .setChronometerCountDown(false)
                    .setWhen(System.currentTimeMillis() - elapsedMs);
        } else {
            b.setShowWhen(false).setUsesChronometer(false);
        }

        boolean styled = tryApplyMetricStyle(b, running ? METRIC_SW_RUN : METRIC_SW_PAUSE, elapsedMs, lctx.getString(R.string.sw_metric_label))
                || tryApplyProgressStyle(b, 0, true, accentColor);
        if (!styled) {
            b.setStyle(new Notification.BigTextStyle().bigText(body));
        }

        applyLiveChipConfig(b, shortText, accentColor);
        Notification n = b.build();
        try {
            Object p = Notification.class.getMethod("hasPromotableCharacteristics").invoke(n);
            if (p instanceof Boolean) lastPromotableCheck = (Boolean) p;
        } catch (Throwable ignored) {}
        return n;
    }

    /**
     * Android 17 (API 37) native MetricStyle for live timers & stopwatches.
     */
    private static boolean tryApplyMetricStyle(Notification.Builder b, int kind, long durationMs, String label) {
        if (Build.VERSION.SDK_INT < 37) return false;
        try {
            Class<?> msCls = Class.forName("android.app.Notification$MetricStyle");
            Class<?> mCls = Class.forName("android.app.Notification$Metric");
            Class<?> mvCls = Class.forName("android.app.Notification$Metric$MetricValue");
            Class<?> tdCls = Class.forName("android.app.Notification$Metric$TimeDifference");
            int fmtChrono = tdCls.getField("FORMAT_CHRONOMETER").getInt(null);

            Object td;
            long nowElapsed = SystemClock.elapsedRealtime();
            if (kind == METRIC_TIMER_RUN) {
                td = tdCls.getMethod("forTimer", long.class, int.class)
                        .invoke(null, nowElapsed + Math.max(0L, durationMs), fmtChrono);
            } else if (kind == METRIC_TIMER_PAUSE) {
                td = tdCls.getMethod("forPausedTimer", Duration.class, int.class)
                        .invoke(null, Duration.ofMillis(Math.max(0L, durationMs)), fmtChrono);
            } else if (kind == METRIC_SW_RUN) {
                td = tdCls.getMethod("forStopwatch", long.class, int.class)
                        .invoke(null, nowElapsed - Math.max(0L, durationMs), fmtChrono);
            } else {
                td = tdCls.getMethod("forPausedStopwatch", Duration.class, int.class)
                        .invoke(null, Duration.ofMillis(Math.max(0L, durationMs)), fmtChrono);
            }

            Object metric = mCls.getConstructor(mvCls, CharSequence.class).newInstance(td, label);
            Object ms = msCls.getConstructor().newInstance();
            msCls.getMethod("addMetric", mCls).invoke(ms, metric);
            msCls.getMethod("setCriticalMetric", int.class).invoke(ms, 0);
            b.setStyle((Notification.Style) ms);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean tryApplyProgressStyle(
            Notification.Builder b, int progressPct, boolean indeterminate, int accentColor) {
        if (Build.VERSION.SDK_INT < 36) return false;
        try {
            Class<?> psCls = Class.forName("android.app.Notification$ProgressStyle");
            Class<?> segCls = Class.forName("android.app.Notification$ProgressStyle$Segment");
            Object seg = segCls.getConstructor(int.class).newInstance(100);
            segCls.getMethod("setColor", int.class).invoke(seg, accentColor);
            Object ps = psCls.getConstructor().newInstance();
            psCls.getMethod("setProgressSegments", List.class).invoke(ps, Collections.singletonList(seg));
            if (indeterminate) {
                psCls.getMethod("setProgressIndeterminate", boolean.class).invoke(ps, true);
            } else {
                psCls.getMethod("setProgress", int.class).invoke(ps, Math.max(0, Math.min(100, progressPct)));
            }
            b.setStyle((Notification.Style) ps);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String formatClockHHMM(long wallMs) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(wallMs);
        return String.format(Locale.US, "%02d:%02d",
                cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE));
    }

    /**
     * Pure Android 16/17 Live Updates promotion configuration (no RemoteViews, no setColorized).
     */
    private static void applyLiveChipConfig(
            Notification.Builder b, String shortCriticalText, int accentColor) {
        b.setOngoing(true)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setColor(accentColor);

        Bundle extras = new Bundle();
        extras.putBoolean("android.requestPromotedOngoing", true);
        if (shortCriticalText != null && !shortCriticalText.isEmpty()) {
            extras.putString("android.shortCriticalText", shortCriticalText);
        }
        b.addExtras(extras);

        try {
            Method mReq = Notification.Builder.class.getMethod("setRequestPromotedOngoing", boolean.class);
            mReq.invoke(b, true);
        } catch (Throwable ignored) {}

        if (shortCriticalText != null && !shortCriticalText.isEmpty()) {
            try {
                Method mShort = Notification.Builder.class.getMethod("setShortCriticalText", String.class);
                mShort.invoke(b, shortCriticalText);
            } catch (Throwable t) {
                try {
                    Method mShortCs = Notification.Builder.class.getMethod("setShortCriticalText", CharSequence.class);
                    mShortCs.invoke(b, shortCriticalText);
                } catch (Throwable ignored) {}
            }
        }
    }

    public static String formatShortChipTime(long ms, boolean ceil) {
        long sec = Math.max(0, ceil ? (ms + 999) / 1000 : ms / 1000);
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    public static String formatRemaining(long ms) {
        long sec = Math.max(0, (ms + 999) / 1000);
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s);
    }

    private void startRingIfNeeded() {
        if (ringPlayer != null) return;
        try {
            Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            ringPlayer = new MediaPlayer();
            ringPlayer.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            ringPlayer.setDataSource(this, uri);
            ringPlayer.setLooping(true);
            ringPlayer.prepare();
            ringPlayer.start();
        } catch (Exception ignored) {}
    }

    private void stopRingOnly() {
        if (ringPlayer != null) {
            try {
                if (ringPlayer.isPlaying()) ringPlayer.stop();
                ringPlayer.release();
            } catch (Exception ignored) {}
            ringPlayer = null;
        }
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_LIVE_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_LIVE_ID,
                        LocaleHelper.wrap(this).getString(R.string.timer_channel_name),
                        NotificationManager.IMPORTANCE_DEFAULT
                );
                ch.setSound(null, null);
                ch.enableVibration(false);
                ch.setShowBadge(false);
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private void stopAll() {
        handler.removeCallbacksAndMessages(null);
        stopRingOnly();
        currentForegroundId = 0;
        lastTimerSig = "";
        lastSwSig = "";
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.cancel(NOTIF_ID_TIMER);
            nm.cancel(NOTIF_ID_STOPWATCH);
        }
        stopForeground(true);
    }

    @Override
    public void onDestroy() {
        stopAll();
        super.onDestroy();
    }
}
