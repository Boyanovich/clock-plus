package com.antigem.sclock.alarm;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.view.KeyEvent;

import com.antigem.sclock.BridgeConfig;
import com.antigem.sclock.LocaleHelper;
import com.antigem.sclock.R;
import com.antigem.sclock.data.ClockDatabase;
import com.antigem.sclock.model.Alarm;
import com.antigem.sclock.ui.AlarmRingActivity;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

public class AlarmRingingService extends Service {
    public static final String ACTION_START_RING = "com.antigem.sclock.START_RING";
    public static final String ACTION_STOP_DISMISS = "com.antigem.sclock.STOP_DISMISS";
    public static final String ACTION_STOP_SNOOZE = "com.antigem.sclock.STOP_SNOOZE";
    private static final String CHANNEL_ID = "sclock_alarm_ring_v1";
    public static final int NOTIF_ID = 9001;

    private static final ExecutorService NET_EXEC = Executors.newSingleThreadExecutor();

    // Monotonic session generation prevents late async tasks (NET_EXEC, watchdog, TTS) from reviving a dismissed alarm
    private static final AtomicLong RING_SESSION_GEN = new AtomicLong(0);
    private static volatile boolean currentlyRinging = false;
    private static volatile boolean internalAudioPlaying = false;
    private static volatile String activeAlarmSummary = "";

    // Dedicated static handler for audio focus cleanup so handler.removeCallbacksAndMessages(null) NEVER leaks focus
    private static final Handler FOCUS_CLEANUP_HANDLER = new Handler(Looper.getMainLooper());
    private static final Object FOCUS_LOCK = new Object();
    private static AudioFocusRequest activeFocusReq = null;
    private static Runnable pendingFocusAbandon = null;

    private PowerManager.WakeLock wakeLock;
    private MediaPlayer mediaPlayer;
    private Vibrator vibrator;
    private TextToSpeech tts;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Alarm currentAlarm;
    private float currentRamp = 0.1f;
    private float targetVolume = 0.8f;

    private boolean simpModeActive = false;
    private int savedMediaVol = -1;
    private int targetMediaVol = -1;
    private boolean backupRingStarted = false;
    private boolean simpPlaybackConfirmed = false;
    private int simpPausedTicks = 0;
    private long simpLaunchedWallMs = 0;

    public static boolean isCurrentlyRinging() {
        return currentlyRinging;
    }

    public static boolean isInternalAudioPlaying() {
        return internalAudioPlaying;
    }

    public static String getActiveAlarmSummary() {
        return activeAlarmSummary;
    }

    private boolean isSessionActive(long gen) {
        return currentlyRinging && RING_SESSION_GEN.get() == gen && currentAlarm != null;
    }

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
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        String action = intent.getAction();
        if (ACTION_STOP_DISMISS.equals(action)) {
            RING_SESSION_GEN.incrementAndGet();
            currentlyRinging = false;
            boolean wasSimp = simpModeActive;
            stopRingingInternal(true);
            if (wasSimp) stopExternalMusic(this);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_STOP_SNOOZE.equals(action)) {
            RING_SESSION_GEN.incrementAndGet();
            currentlyRinging = false;
            Alarm toSnooze = currentAlarm;
            long fallbackId = intent.getLongExtra("alarm_id", -1);
            boolean wasSimp = simpModeActive;
            stopRingingInternal(true);
            if (wasSimp) stopExternalMusic(this);
            performSnoozeStatic(this, toSnooze != null ? toSnooze.id : fallbackId);
            stopSelf();
            return START_NOT_STICKY;
        }

        long alarmId = intent.getLongExtra("alarm_id", -1);
        Alarm a = alarmId > 0 ? ClockDatabase.get(this).getAlarm(alarmId) : null;
        if (a == null) {
            a = new Alarm();
            a.label = LocaleHelper.wrap(this).getString(R.string.alarm_header_default);
        }
        startForegroundRing(a);
        return START_NOT_STICKY;
    }

    private void startForegroundRing(Alarm a) {
        stopRingingInternal(false);
        final long myGen = RING_SESSION_GEN.incrementAndGet();
        currentlyRinging = true;
        currentAlarm = a;
        activeAlarmSummary = a.formatTime() + (a.label != null && !a.label.isEmpty() ? " • " + a.label : "");

        simpModeActive = a.soundEnabled && "simpmusic_genre".equals(a.soundMode);
        backupRingStarted = false;
        simpPlaybackConfirmed = false;
        simpPausedTicks = 0;
        simpLaunchedWallMs = 0;

        acquireWakeLock();
        ensureChannel();

        boolean hadActiveMusic = false;
        if (simpModeActive) {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            hadActiveMusic = am != null && am.isMusicActive();
            if (hadActiveMusic) {
                // Pause any currently playing media (e.g. YouTube) so SimpMusic status is unambiguous; focus released at 120ms
                stopExternalMusic(this, 120);
            }
            computeAndApplyAlarmMediaVolume(a, true);
        }

        if (!simpModeActive) {
            Intent fullIntent = buildRingActivityIntent(a, false, null);
            startForeground(NOTIF_ID, buildAlarmNotification(a, true, false));
            try { startActivity(fullIntent); } catch (Exception ignored) {}
        } else {
            startForeground(NOTIF_ID, buildAlarmNotification(a, false, false));
        }

        if (a.vibrateEnabled) {
            startVibration(a.vibratePattern);
        }
        if (a.ttsAnnounce) {
            speakAnnouncement(a, myGen);
        }

        if (a.soundEnabled) {
            if (simpModeActive) {
                final String genreOrUrl = (a.soundUri != null && a.soundUri.startsWith("http")) ? a.soundUri : a.musicGenre;
                final Alarm aCopy = a;
                long launchDelay = hadActiveMusic ? 220L : 0L;
                Runnable launchTask = () -> {
                    if (!isSessionActive(myGen)) return;
                    if (genreOrUrl != null && genreOrUrl.startsWith("custom:")
                            && !GenreMusicCatalog.hasCachedTracks(AlarmRingingService.this, genreOrUrl)) {
                        launchSimpMusicFallbackUrl(aCopy, genreOrUrl, myGen);
                    } else {
                        String resolved = GenreMusicCatalog.pickInstantUrl(AlarmRingingService.this, genreOrUrl);
                        openSimpMusicNow(aCopy, resolved, myGen);
                    }
                };
                if (launchDelay > 0) {
                    handler.postDelayed(launchTask, launchDelay);
                } else {
                    handler.post(launchTask);
                }
            } else {
                startAudio(a, myGen);
            }
        }

        handler.postDelayed(() -> {
            if (!isSessionActive(myGen)) return;
            boolean wasSimp = simpModeActive;
            RING_SESSION_GEN.incrementAndGet();
            currentlyRinging = false;
            stopRingingInternal(true);
            if (wasSimp) stopExternalMusic(this);
            stopSelf();
        }, 10 * 60 * 1000L);
    }

    private void launchSimpMusicFallbackUrl(Alarm aCopy, String genreOrUrl, long myGen) {
        if (!isSessionActive(myGen)) return;
        NET_EXEC.execute(() -> {
            if (!isSessionActive(myGen)) return;
            String resolved = GenreMusicCatalog.pickDynamicOrStaticUrl(AlarmRingingService.this, genreOrUrl);
            if (!isSessionActive(myGen)) return;
            handler.post(() -> openSimpMusicNow(aCopy, resolved, myGen));
        });
    }

    private void openSimpMusicNow(Alarm aCopy, String resolved, long myGen) {
        if (!isSessionActive(myGen)) return;
        simpLaunchedWallMs = System.currentTimeMillis();
        computeAndApplyAlarmMediaVolume(aCopy, false);
        boolean canDrawOverlays = Settings.canDrawOverlays(this);
        boolean launched = false;
        if (canDrawOverlays) {
            launched = GenreMusicCatalog.launchSimpMusic(this, resolved);
        }
        if (!launched) {
            try {
                startActivity(buildRingActivityIntent(aCopy, true, resolved));
            } catch (Exception ignored) {
                GenreMusicCatalog.launchSimpMusic(this, resolved);
            }
        }
        handler.postDelayed(() -> {
            if (isSessionActive(myGen)) enforceMediaVolumeIfReset();
        }, 1500);
        handler.postDelayed(() -> {
            if (isSessionActive(myGen)) enforceMediaVolumeIfReset();
        }, 3500);
        scheduleSimpWatchdog(myGen, 1000);
    }

    private void activateBackupAlarm(long myGen) {
        if (!isSessionActive(myGen) || backupRingStarted) return;
        backupRingStarted = true;
        startAudio(currentAlarm, myGen);
        try {
            startForeground(NOTIF_ID, buildAlarmNotification(currentAlarm, true, true));
        } catch (Exception ignored) {}
        try {
            startActivity(buildRingActivityIntent(currentAlarm, false, null));
        } catch (Exception ignored) {}
    }

    private Notification buildAlarmNotification(Alarm a, boolean showFullScreenRing, boolean isBackup) {
        Context lctx = LocaleHelper.wrap(this);
        Intent dismissIntent = new Intent(this, AlarmReceiver.class).setAction(AlarmReceiver.ACTION_DISMISS);
        dismissIntent.putExtra("alarm_id", a.id);
        PendingIntent dismissPi = PendingIntent.getBroadcast(this, 9003, dismissIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent snoozeIntent = new Intent(this, AlarmReceiver.class).setAction(AlarmReceiver.ACTION_SNOOZE);
        snoozeIntent.putExtra("alarm_id", a.id);
        PendingIntent snoozePi = PendingIntent.getBroadcast(this, 9004, snoozeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String title = a.formatTime() + (a.label != null && !a.label.isEmpty() ? " • " + a.label : "");
        String body;
        if (isBackup) {
            body = lctx.getString(R.string.alarm_notif_backup);
        } else if (simpModeActive) {
            body = lctx.getString(R.string.alarm_notif_simp);
        } else {
            body = lctx.getString(R.string.alarm_notif_tap);
        }

        Notification.Builder nb = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tab_alarm)
                .setContentTitle(title)
                .setContentText(body)
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setAutoCancel(false)
                .addAction(new Notification.Action.Builder(null, lctx.getString(R.string.action_dismiss), dismissPi).build());

        if (isBackup) {
            nb.setOnlyAlertOnce(false);
        }

        if (a.snoozeEnabled) {
            nb.addAction(new Notification.Action.Builder(null, lctx.getString(R.string.alarm_notif_snooze_min, a.snoozeInterval), snoozePi).build());
        }

        if (showFullScreenRing) {
            Intent fullIntent = buildRingActivityIntent(a, false, null);
            PendingIntent fullPi = PendingIntent.getActivity(this, 9002, fullIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            nb.setFullScreenIntent(fullPi, true).setContentIntent(fullPi);
        } else {
            nb.setContentIntent(dismissPi);
        }
        return nb.build();
    }

    private void scheduleSimpWatchdog(long myGen, long delayMs) {
        handler.postDelayed(() -> runSimpWatchdog(myGen), delayMs);
    }

    private void runSimpWatchdog(long myGen) {
        if (!isSessionActive(myGen) || !simpModeActive || simpLaunchedWallMs <= 0) return;

        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        boolean musicPlaying = am != null && am.isMusicActive();
        long sinceLaunch = System.currentTimeMillis() - simpLaunchedWallMs;

        if (musicPlaying) {
            if (!simpPlaybackConfirmed && sinceLaunch < 800) {
                scheduleSimpWatchdog(myGen, 600);
                return;
            }
            simpPlaybackConfirmed = true;
            simpPausedTicks = 0;

            if (backupRingStarted || mediaPlayer != null) {
                stopInternalMediaPlayer();
                backupRingStarted = false;
                AlarmRingActivity.finishIfOpen();
                try {
                    startForeground(NOTIF_ID, buildAlarmNotification(currentAlarm, false, false));
                } catch (Exception ignored) {}
            }
            enforceMediaVolumeIfReset();
            scheduleSimpWatchdog(myGen, 1000);
            return;
        }

        if (!simpPlaybackConfirmed) {
            if (sinceLaunch >= 10000 && !backupRingStarted) {
                activateBackupAlarm(myGen);
            }
            scheduleSimpWatchdog(myGen, backupRingStarted ? 1000 : 600);
            return;
        }

        // SimpMusic stopped/paused while the alarm is STILL active (not dismissed/snoozed):
        // trigger backup alarm tone after ~3s of silence and keep service alive until dismissed.
        simpPausedTicks++;
        if (simpPausedTicks >= 3 && !backupRingStarted) {
            activateBackupAlarm(myGen);
        }
        scheduleSimpWatchdog(myGen, 1000);
    }

    private void computeAndApplyAlarmMediaVolume(Alarm a, boolean savePrevious) {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        int curMedia = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        if (savePrevious && savedMediaVol < 0) {
            savedMediaVol = curMedia;
        }
        int maxMedia = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int maxAlarm = am.getStreamMaxVolume(AudioManager.STREAM_ALARM);
        int curAlarm = am.getStreamVolume(AudioManager.STREAM_ALARM);
        float alarmRatio = maxAlarm > 0 ? (float) curAlarm / maxAlarm : 0.8f;
        float effectiveRatio = alarmRatio * Math.max(0.1f, Math.min(1.0f, a.volume / 100f));
        targetMediaVol = Math.max(1, Math.min(maxMedia, Math.round(maxMedia * effectiveRatio)));
        try {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, targetMediaVol, 0);
        } catch (Exception ignored) {}
    }

    private void enforceMediaVolumeIfReset() {
        if (targetMediaVol < 0 || !simpModeActive) return;
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        try {
            int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            if (cur == savedMediaVol && cur != targetMediaVol) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, targetMediaVol, 0);
            }
        } catch (Exception ignored) {}
    }

    private Intent buildRingActivityIntent(Alarm a, boolean trampolineSimp, String simpUrl) {
        Intent it = new Intent(this, AlarmRingActivity.class);
        it.putExtra("alarm_id", a.id);
        it.putExtra("time", a.formatTime());
        it.putExtra("label", a.label);
        it.putExtra("bg_style", a.bgStyle);
        it.putExtra("snooze_enabled", a.snoozeEnabled);
        it.putExtra("snooze_interval", a.snoozeInterval);
        it.putExtra("sound_mode", a.soundMode);
        it.putExtra("music_genre", a.musicGenre);
        it.putExtra("simpmusic_url", simpUrl);
        it.putExtra("trampoline_simp", trampolineSimp);
        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return it;
    }

    private static void abandonHeldAudioFocus(Context ctx) {
        synchronized (FOCUS_LOCK) {
            if (pendingFocusAbandon != null) {
                FOCUS_CLEANUP_HANDLER.removeCallbacks(pendingFocusAbandon);
                pendingFocusAbandon = null;
            }
            if (activeFocusReq != null && Build.VERSION.SDK_INT >= 26) {
                try {
                    AudioManager am = (AudioManager) ctx.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
                    if (am != null) {
                        am.abandonAudioFocusRequest(activeFocusReq);
                    }
                } catch (Exception ignored) {}
                activeFocusReq = null;
            }
        }
    }

    private static void stopExternalMusic(Context ctx) {
        stopExternalMusic(ctx, 200);
    }

    private static void stopExternalMusic(Context ctx, long abandonDelayMs) {
        final Context appCtx = ctx.getApplicationContext();
        AudioManager am = (AudioManager) appCtx.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        try {
            long now = SystemClock.uptimeMillis();
            am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE, 0));
            am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE, 0));

            if (Build.VERSION.SDK_INT >= 26) {
                abandonHeldAudioFocus(appCtx);
                synchronized (FOCUS_LOCK) {
                    AudioFocusRequest req = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                            .setAudioAttributes(new AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_MEDIA)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                    .build())
                            .setOnAudioFocusChangeListener(focusChange -> {})
                            .build();
                    am.requestAudioFocus(req);
                    activeFocusReq = req;
                    pendingFocusAbandon = () -> abandonHeldAudioFocus(appCtx);
                    FOCUS_CLEANUP_HANDLER.postDelayed(pendingFocusAbandon, abandonDelayMs);
                }
            }
        } catch (Exception ignored) {}
    }

    private void restoreMediaVolume() {
        if (savedMediaVol >= 0) {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                try {
                    int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                    // Only restore if the user didn't already manually adjust volume away from targetMediaVol
                    if (targetMediaVol < 0 || cur == targetMediaVol) {
                        am.setStreamVolume(AudioManager.STREAM_MUSIC, savedMediaVol, 0);
                    }
                } catch (Exception ignored) {}
            }
            savedMediaVol = -1;
            targetMediaVol = -1;
        }
    }

    private void stopInternalMediaPlayer() {
        if (mediaPlayer != null) {
            try {
                if (mediaPlayer.isPlaying()) mediaPlayer.stop();
            } catch (Exception ignored) {}
            try {
                mediaPlayer.release();
            } catch (Exception ignored) {}
            mediaPlayer = null;
        }
        internalAudioPlaying = false;
    }

    private void startAudio(Alarm a, long myGen) {
        stopInternalMediaPlayer();

        Uri uri = null;
        if ("local_random".equals(a.soundMode)) {
            uri = GenreMusicCatalog.pickRandomAudioFromFolder(this, a.soundUri, a.musicGenre);
        } else if (("ringtone".equals(a.soundMode) || "custom_audio".equals(a.soundMode))
                && a.soundUri != null && !a.soundUri.isEmpty()) {
            uri = Uri.parse(a.soundUri);
        }
        if (uri == null) {
            uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
        }

        targetVolume = Math.max(0.1f, Math.min(1.0f, a.volume / 100f));
        currentRamp = a.gradualVolume ? 0.08f : targetVolume;

        try {
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(backupRingStarted
                            ? AudioAttributes.CONTENT_TYPE_SONIFICATION
                            : AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            mediaPlayer.setDataSource(this, uri);
            mediaPlayer.setLooping(true);
            mediaPlayer.setVolume(currentRamp, currentRamp);
            mediaPlayer.prepare();
            mediaPlayer.start();
            internalAudioPlaying = true;

            if (a.gradualVolume) {
                scheduleRamp(myGen);
            }
        } catch (Exception e) {
            stopInternalMediaPlayer();
            try {
                Uri def = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
                if (def != null) {
                    mediaPlayer = new MediaPlayer();
                    mediaPlayer.setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build());
                    mediaPlayer.setDataSource(this, def);
                    mediaPlayer.setLooping(true);
                    mediaPlayer.setVolume(targetVolume, targetVolume);
                    mediaPlayer.prepare();
                    mediaPlayer.start();
                    internalAudioPlaying = true;
                }
            } catch (Exception ignored) {
                stopInternalMediaPlayer();
            }
        }
    }

    private void scheduleRamp(long myGen) {
        handler.postDelayed(() -> {
            if (!isSessionActive(myGen) || mediaPlayer == null) return;
            try {
                currentRamp = Math.min(targetVolume, currentRamp + 0.08f);
                mediaPlayer.setVolume(currentRamp, currentRamp);
                if (currentRamp < targetVolume) {
                    scheduleRamp(myGen);
                }
            } catch (Exception ignored) {}
        }, 800);
    }

    private void startVibration(String patternName) {
        vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        if (vibrator == null || !vibrator.hasVibrator()) return;
        long[] pattern;
        if ("Heartbeat".equals(patternName)) {
            pattern = new long[]{0, 150, 120, 150, 700};
        } else if ("Ticktock".equals(patternName)) {
            pattern = new long[]{0, 120, 380, 120, 380};
        } else if ("Waltz".equals(patternName)) {
            pattern = new long[]{0, 350, 180, 150, 180, 150, 450};
        } else if ("Zig-zag".equals(patternName)) {
            pattern = new long[]{0, 250, 150, 250, 150, 500, 350};
        } else {
            pattern = new long[]{0, 600, 500};
        }
        if (Build.VERSION.SDK_INT >= 26) {
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0));
        }
    }

    private void speakAnnouncement(Alarm a, long myGen) {
        Context lctx = LocaleHelper.wrap(this);
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS && tts != null && isSessionActive(myGen)) {
                tts.setLanguage(LocaleHelper.getEffectiveLocale(lctx));
                String msg = lctx.getString(R.string.tts_time_announcement, a.hour, a.minute)
                        + (a.label != null && !a.label.isEmpty() ? " " + a.label : "");
                if (mediaPlayer != null) {
                    try { mediaPlayer.setVolume(0.18f, 0.18f); } catch (Exception ignored) {}
                }
                tts.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "sclock_tts");
                handler.postDelayed(() -> {
                    if (isSessionActive(myGen) && mediaPlayer != null) {
                        try { mediaPlayer.setVolume(targetVolume, targetVolume); } catch (Exception ignored) {}
                    }
                }, 4500);
            }
        });
    }

    public static void performSnoozeStatic(Context ctx, long alarmId) {
        if (ctx == null || alarmId <= 0) return;
        Context appCtx = ctx.getApplicationContext();
        ClockDatabase db = ClockDatabase.get(appCtx);
        Alarm a = db.getAlarm(alarmId);
        if (a == null) return;
        int interval = Math.max(1, a.snoozeInterval);
        a.enabled = true;
        a.snoozeUntilMs = System.currentTimeMillis() + interval * 60_000L;
        if (a.snoozeCount > 0) {
            a.snoozeRemaining = Math.max(0, a.snoozeRemaining - 1);
        }
        db.upsertAlarm(a);
        AlarmScheduler.rescheduleAll(appCtx);
        Intent refresh = new Intent(BridgeConfig.ACTION_UI_REFRESH);
        refresh.setPackage(appCtx.getPackageName());
        appCtx.sendBroadcast(refresh);
    }

    private void stopRingingInternal(boolean cancelNotification) {
        handler.removeCallbacksAndMessages(null);
        restoreMediaVolume();
        stopInternalMediaPlayer();
        if (vibrator != null) {
            try { vibrator.cancel(); } catch (Exception ignored) {}
            vibrator = null;
        }
        if (tts != null) {
            try { tts.stop(); tts.shutdown(); } catch (Exception ignored) {}
            tts = null;
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            try { wakeLock.release(); } catch (Exception ignored) {}
            wakeLock = null;
        }
        AlarmRingActivity.finishIfOpen();
        currentAlarm = null;
        activeAlarmSummary = "";
        simpModeActive = false;
        simpLaunchedWallMs = 0;
        simpPlaybackConfirmed = false;
        simpPausedTicks = 0;
        backupRingStarted = false;
        if (cancelNotification) {
            stopForeground(true);
            try {
                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) nm.cancel(NOTIF_ID);
            } catch (Exception ignored) {}
        }
    }

    private void acquireWakeLock() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sclock:ring");
            wakeLock.acquire(10 * 60 * 1000L);
        }
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                        LocaleHelper.wrap(this).getString(R.string.alarm_channel_name),
                        NotificationManager.IMPORTANCE_HIGH);
                ch.setSound(null, null);
                ch.enableVibration(false);
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                nm.createNotificationChannel(ch);
            }
        }
    }

    @Override
    public void onDestroy() {
        RING_SESSION_GEN.incrementAndGet();
        currentlyRinging = false;
        stopRingingInternal(true);
        super.onDestroy();
    }
}
