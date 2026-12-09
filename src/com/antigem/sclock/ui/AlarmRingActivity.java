package com.antigem.sclock.ui;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.antigem.sclock.LocaleHelper;
import com.antigem.sclock.R;
import com.antigem.sclock.alarm.AlarmRingingService;
import com.antigem.sclock.alarm.GenreMusicCatalog;

import java.lang.ref.WeakReference;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.Locale;

public class AlarmRingActivity extends Activity {
    private static volatile WeakReference<AlarmRingActivity> activeRef;

    public static void finishIfOpen() {
        WeakReference<AlarmRingActivity> ref = activeRef;
        AlarmRingActivity act = ref != null ? ref.get() : null;
        if (act == null) return;
        new Handler(Looper.getMainLooper()).post(() -> {
            if (!act.isFinishing() && !act.isDestroyed()) {
                act.finish();
            }
        });
    }
    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
            KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            if (km != null) km.requestDismissKeyguard(this, null);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        Intent in = getIntent();
        if (in != null && in.getBooleanExtra("trampoline_simp", false)) {
            String simpUrl = in.getStringExtra("simpmusic_url");
            GenreMusicCatalog.launchSimpMusic(this, simpUrl);
            finish();
            return;
        }

        activeRef = new WeakReference<>(this);
        setContentView(R.layout.activity_alarm_ring);
        bindIntent(in);
    }

    @Override
    protected void onDestroy() {
        WeakReference<AlarmRingActivity> ref = activeRef;
        if (ref != null && ref.get() == this) {
            activeRef = null;
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (AlarmRingingService.isCurrentlyRinging()) {
            return;
        }
        finish();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && intent.getBooleanExtra("trampoline_simp", false)) {
            String simpUrl = intent.getStringExtra("simpmusic_url");
            GenreMusicCatalog.launchSimpMusic(this, simpUrl);
            finish();
            return;
        }
        setIntent(intent);
        bindIntent(intent);
    }

    private void bindIntent(Intent in) {
        if (in == null) return;
        String time = in.getStringExtra("time");
        String label = in.getStringExtra("label");
        String bgStyle = in.getStringExtra("bg_style");
        boolean snoozeEnabled = in.getBooleanExtra("snooze_enabled", true);
        int snoozeInt = in.getIntExtra("snooze_interval", 5);
        String soundMode = in.getStringExtra("sound_mode");

        FrameLayout rootBg = findViewById(R.id.ring_root_bg);
        applyBg(rootBg, bgStyle);

        LocalDate today = LocalDate.now();
        Locale loc = LocaleHelper.getEffectiveLocale(this);
        String dow = today.getDayOfWeek().getDisplayName(TextStyle.SHORT, loc);
        String mon = today.getMonth().getDisplayName(TextStyle.SHORT, loc);
        ((TextView) findViewById(R.id.tv_ring_date)).setText(dow + ", " + today.getDayOfMonth() + " " + mon);
        ((TextView) findViewById(R.id.tv_ring_time)).setText(time != null ? time : "07:00");
        ((TextView) findViewById(R.id.tv_ring_label)).setText(label != null && !label.isEmpty() ? label : getString(R.string.alarm_header_default));

        TextView tvMusic = findViewById(R.id.tv_ring_music_info);
        tvMusic.setText("local_random".equals(soundMode) ? getString(R.string.ring_local_random_info) : "");
        findViewById(R.id.btn_ring_open_simpmusic).setVisibility(View.GONE);

        long alarmId = in.getLongExtra("alarm_id", -1);

        Button btnSnooze = findViewById(R.id.btn_ring_snooze);
        if (snoozeEnabled) {
            btnSnooze.setVisibility(View.VISIBLE);
            btnSnooze.setText(getString(R.string.ring_snooze_btn, snoozeInt));
            btnSnooze.setOnClickListener(v -> {
                Intent svc = new Intent(this, AlarmRingingService.class);
                svc.setAction(AlarmRingingService.ACTION_STOP_SNOOZE);
                svc.putExtra("alarm_id", alarmId);
                try { startService(svc); } catch (Exception ignored) {}
                finish();
            });
        } else {
            btnSnooze.setVisibility(View.GONE);
        }

        findViewById(R.id.btn_ring_dismiss).setOnClickListener(v -> {
            Intent svc = new Intent(this, AlarmRingingService.class);
            svc.setAction(AlarmRingingService.ACTION_STOP_DISMISS);
            svc.putExtra("alarm_id", alarmId);
            try { startService(svc); } catch (Exception ignored) {}
            finish();
        });
    }

    private void applyBg(FrameLayout root, String style) {
        int c1 = Color.parseColor("#181E38");
        int c2 = Color.parseColor("#08090D");
        if ("sunset".equals(style)) {
            c1 = Color.parseColor("#4A1E30");
            c2 = Color.parseColor("#110D16");
        } else if ("ocean".equals(style)) {
            c1 = Color.parseColor("#103242");
            c2 = Color.parseColor("#071016");
        } else if ("midnight".equals(style)) {
            c1 = Color.parseColor("#0D0F18");
            c2 = Color.parseColor("#030407");
        }
        GradientDrawable gd = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{c1, c2});
        root.setBackground(gd);
    }
}
