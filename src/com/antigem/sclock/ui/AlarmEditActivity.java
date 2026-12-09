package com.antigem.sclock.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import com.antigem.sclock.BridgeConfig;
import com.antigem.sclock.LocaleHelper;
import com.antigem.sclock.R;
import com.antigem.sclock.alarm.AlarmScheduler;
import com.antigem.sclock.alarm.GenreMusicCatalog;
import com.antigem.sclock.data.ClockDatabase;
import com.antigem.sclock.model.Alarm;
import com.antigem.sclock.model.AlarmGroup;
import com.antigem.sclock.ui.view.WheelPickerView;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

public class AlarmEditActivity extends Activity {
    private static final int REQ_SOUND = 101;
    private static final int REQ_SNOOZE = 102;

    private Alarm alarm;
    private WheelPickerView wheelHour;
    private WheelPickerView wheelMinute;
    private TextView tvDateSummary;
    private EditText etLabel;
    private Switch swSound, swVib, swSnooze;
    private TextView tvSoundSub, tvVibSub, tvSnoozeSub, tvGroupSub, tvBgSub;
    private final TextView[] dayBtns = new TextView[7];

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_alarm_edit);

        long alarmId = getIntent().getLongExtra("alarm_id", -1);
        long defaultGroupId = getIntent().getLongExtra("group_id", -1);
        if (alarmId > 0) {
            alarm = ClockDatabase.get(this).getAlarm(alarmId);
        }
        boolean isNewAlarm = (alarm == null);
        if (alarm == null) {
            alarm = new Alarm();
            Calendar cal = Calendar.getInstance();
            alarm.hour = cal.get(Calendar.HOUR_OF_DAY);
            alarm.minute = cal.get(Calendar.MINUTE);
            alarm.groupId = defaultGroupId;
        }

        wheelHour = findViewById(R.id.wheel_hour);
        wheelMinute = findViewById(R.id.wheel_minute);
        wheelHour.setRange(0, 23);
        wheelMinute.setRange(0, 59);
        wheelHour.setValue(alarm.hour);
        wheelMinute.setValue(alarm.minute);

        tvDateSummary = findViewById(R.id.tv_edit_date_summary);
        etLabel = findViewById(R.id.et_alarm_label);
        etLabel.setText(alarm.label);

        swSound = findViewById(R.id.sw_edit_sound);
        swVib = findViewById(R.id.sw_edit_vib);
        swSnooze = findViewById(R.id.sw_edit_snooze);
        tvSoundSub = findViewById(R.id.tv_edit_sound_sub);
        tvVibSub = findViewById(R.id.tv_edit_vib_sub);
        tvSnoozeSub = findViewById(R.id.tv_edit_snooze_sub);
        tvGroupSub = findViewById(R.id.tv_edit_group_sub);
        tvBgSub = findViewById(R.id.tv_edit_bg_sub);

        buildWeekdayButtons();

        wheelHour.setOnValueChangeListener(v -> { alarm.hour = v; refreshSummaries(); });
        wheelMinute.setOnValueChangeListener(v -> { alarm.minute = v; refreshSummaries(); });

        FrameLayout sleepContainer = findViewById(R.id.sleep_cycle_container);
        sleepContainer.addView(SleepCycleHelper.createPanel(this, wheelHour, wheelMinute, isNewAlarm ? 5 : 0, (h, m, cycles, fallMin) -> {
            alarm.hour = h;
            alarm.minute = m;
            alarm.specificEpochDay = -1;
            refreshSummaries();
        }));

        findViewById(R.id.btn_edit_calendar).setOnClickListener(v -> openDatePicker());

        swSound.setChecked(alarm.soundEnabled);
        swSound.setOnCheckedChangeListener((b, c) -> alarm.soundEnabled = c);
        findViewById(R.id.row_sound).setOnClickListener(v -> {
            Intent it = new Intent(this, AlarmSoundActivity.class);
            it.putExtra("sound_enabled", alarm.soundEnabled);
            it.putExtra("sound_mode", alarm.soundMode);
            it.putExtra("sound_uri", alarm.soundUri);
            it.putExtra("sound_title", alarm.soundTitle);
            it.putExtra("music_genre", alarm.musicGenre);
            it.putExtra("tts_announce", alarm.ttsAnnounce);
            it.putExtra("volume", alarm.volume);
            it.putExtra("gradual_volume", alarm.gradualVolume);
            startActivityForResult(it, REQ_SOUND);
        });

        swVib.setChecked(alarm.vibrateEnabled);
        swVib.setOnCheckedChangeListener((b, c) -> alarm.vibrateEnabled = c);
        findViewById(R.id.row_vibration).setOnClickListener(v -> showVibrationDialog());

        swSnooze.setChecked(alarm.snoozeEnabled);
        swSnooze.setOnCheckedChangeListener((b, c) -> alarm.snoozeEnabled = c);
        findViewById(R.id.row_snooze).setOnClickListener(v -> {
            Intent it = new Intent(this, SnoozeSettingsActivity.class);
            it.putExtra("snooze_enabled", alarm.snoozeEnabled);
            it.putExtra("snooze_interval", alarm.snoozeInterval);
            it.putExtra("snooze_count", alarm.snoozeCount);
            startActivityForResult(it, REQ_SNOOZE);
        });

        findViewById(R.id.row_group).setOnClickListener(v -> showGroupPickerDialog());
        findViewById(R.id.row_bg_style).setOnClickListener(v -> showBgStyleDialog());

        TextView btnDelete = findViewById(R.id.btn_delete_alarm);
        if (alarm.id > 0) {
            btnDelete.setVisibility(View.VISIBLE);
            btnDelete.setOnClickListener(v -> {
                ClockDatabase.get(this).deleteAlarm(alarm.id);
                AlarmScheduler.rescheduleAll(this);
                sendRefresh();
                finish();
            });
        }

        findViewById(R.id.btn_edit_cancel).setOnClickListener(v -> finish());
        findViewById(R.id.btn_edit_save).setOnClickListener(v -> saveAndFinish());

        refreshSummaries();
    }

    private void buildWeekdayButtons() {
        LinearLayout row = findViewById(R.id.row_weekdays);
        row.removeAllViews();
        String[] letters = getResources().getStringArray(R.array.weekday_letters);
        float d = getResources().getDisplayMetrics().density;
        for (int i = 0; i < 7; i++) {
            final int idx = i;
            TextView tv = new TextView(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Math.round(36 * d), 1f);
            lp.setMargins(Math.round(3 * d), 0, Math.round(3 * d), 0);
            tv.setLayoutParams(lp);
            tv.setGravity(Gravity.CENTER);
            tv.setText(letters[i]);
            tv.setTextSize(14f);
            tv.setOnClickListener(v -> {
                alarm.daysMask ^= (1 << idx);
                if (alarm.daysMask != 0) alarm.specificEpochDay = -1;
                updateWeekdayUi();
                refreshSummaries();
            });
            dayBtns[i] = tv;
            row.addView(tv);
        }
        updateWeekdayUi();
    }

    private void updateWeekdayUi() {
        for (int i = 0; i < 7; i++) {
            boolean sel = (alarm.daysMask & (1 << i)) != 0;
            TextView tv = dayBtns[i];
            if (sel) {
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.OVAL);
                bg.setColor(Color.parseColor("#2A2F4A"));
                bg.setStroke(2, i == 6 ? Color.parseColor("#FF6B6B") : Color.parseColor("#6373FA"));
                tv.setBackground(bg);
                tv.setTextColor(i == 6 ? Color.parseColor("#FF6B6B") : Color.parseColor("#8FA0FF"));
            } else {
                tv.setBackground(null);
                tv.setTextColor(i == 6 ? Color.parseColor("#FF6B6B") : Color.parseColor("#99A0B0"));
            }
        }
    }

    private void openDatePicker() {
        LocalDate base = alarm.specificEpochDay > 0 ? LocalDate.ofEpochDay(alarm.specificEpochDay) : LocalDate.now();
        DatePickerDialog dlg = new DatePickerDialog(this, (view, y, m, d) -> {
            LocalDate picked = LocalDate.of(y, m + 1, d);
            alarm.daysMask = 0;
            alarm.specificEpochDay = picked.toEpochDay();
            updateWeekdayUi();
            refreshSummaries();
        }, base.getYear(), base.getMonthValue() - 1, base.getDayOfMonth());
        dlg.getDatePicker().setMinDate(System.currentTimeMillis() - 1000);
        dlg.show();
    }

    private void showVibrationDialog() {
        final String[] patterns = {"Basic call", "Heartbeat", "Ticktock", "Waltz", "Zig-zag"};
        new AlertDialog.Builder(this)
                .setTitle(R.string.edit_vibration)
                .setItems(patterns, (d, which) -> {
                    alarm.vibratePattern = patterns[which];
                    alarm.vibrateEnabled = true;
                    swVib.setChecked(true);
                    refreshSummaries();
                })
                .show();
    }

    private void showGroupPickerDialog() {
        ClockDatabase db = ClockDatabase.get(this);
        List<AlarmGroup> groups = db.listGroups();
        List<String> names = new ArrayList<>();
        names.add(getString(R.string.group_none));
        for (AlarmGroup g : groups) names.add(g.name);
        names.add(getString(R.string.edit_create_group));

        new AlertDialog.Builder(this)
                .setTitle(R.string.edit_groups)
                .setItems(names.toArray(new String[0]), (d, which) -> {
                    if (which == 0) {
                        alarm.groupId = -1;
                        refreshSummaries();
                    } else if (which == names.size() - 1) {
                        showCreateGroupDialog();
                    } else {
                        alarm.groupId = groups.get(which - 1).id;
                        refreshSummaries();
                    }
                })
                .show();
    }

    private void showCreateGroupDialog() {
        EditText et = new EditText(this);
        et.setText(getString(R.string.dialog_group_default_name, ClockDatabase.get(this).listGroups().size() + 1));
        et.setSelectAllOnFocus(true);
        et.setPadding(48, 32, 48, 24);
        new AlertDialog.Builder(this)
                .setTitle(R.string.dialog_create_group_title)
                .setView(et)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_create, (d, w) -> {
                    String name = et.getText().toString().trim();
                    if (!name.isEmpty()) {
                        AlarmGroup existing = ClockDatabase.get(this).findGroupByName(name);
                        alarm.groupId = existing != null ? existing.id : ClockDatabase.get(this).createGroup(name);
                        refreshSummaries();
                    }
                })
                .show();
    }

    private void showBgStyleDialog() {
        final String[] keys = {"aurora", "midnight", "sunset", "ocean"};
        final String[] labels = {
                getString(R.string.bg_aurora),
                getString(R.string.bg_midnight),
                getString(R.string.bg_sunset),
                getString(R.string.bg_ocean)
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.edit_bg_style)
                .setItems(labels, (d, which) -> {
                    alarm.bgStyle = keys[which];
                    refreshSummaries();
                })
                .show();
    }

    private void refreshSummaries() {
        if (alarm.daysMask != 0) {
            tvDateSummary.setText(getString(R.string.repeat_prefix, alarm.formatSchedule(this, System.currentTimeMillis())));
        } else {
            LocalDateTime now = LocalDateTime.now();
            LocalDate target = alarm.specificEpochDay > 0
                    ? LocalDate.ofEpochDay(alarm.specificEpochDay)
                    : (now.toLocalDate().atTime(alarm.hour, alarm.minute).isAfter(now)
                    ? now.toLocalDate() : now.toLocalDate().plusDays(1));
            Locale loc = LocaleHelper.getEffectiveLocale(this);
            String dow = target.getDayOfWeek().getDisplayName(TextStyle.SHORT, loc);
            String mon = target.getMonth().getDisplayName(TextStyle.SHORT, loc);
            String prefix = target.equals(now.toLocalDate()) ? getString(R.string.date_today_prefix)
                    : (target.equals(now.toLocalDate().plusDays(1)) ? getString(R.string.date_tomorrow_prefix) : "");
            tvDateSummary.setText(prefix + dow + ", " + target.getDayOfMonth() + " " + mon);
        }

        String voiceSuffix = alarm.ttsAnnounce ? getString(R.string.sound_plus_voice) : "";
        if ("simpmusic_genre".equals(alarm.soundMode)) {
            tvSoundSub.setText("SimpMusic • " + GenreMusicCatalog.getGenre(alarm.musicGenre).getDisplayName(this) + voiceSuffix);
        } else if ("local_random".equals(alarm.soundMode)) {
            String sub = (alarm.soundUri != null && alarm.soundUri.startsWith("content://")
                    && alarm.soundTitle != null && !alarm.soundTitle.isEmpty())
                    ? alarm.soundTitle : getString(R.string.sound_local_folder_default);
            tvSoundSub.setText(sub + voiceSuffix);
        } else {
            tvSoundSub.setText((alarm.soundTitle != null && !alarm.soundTitle.isEmpty() ? alarm.soundTitle : "Homecoming") + voiceSuffix);
        }

        tvVibSub.setText(alarm.vibratePattern);
        tvSnoozeSub.setText(alarm.formatSnoozeSummary(this));

        if (alarm.groupId > 0) {
            AlarmGroup g = ClockDatabase.get(this).getGroup(alarm.groupId);
            tvGroupSub.setText(g != null ? g.name : getString(R.string.group_none));
            tvGroupSub.setTextColor(g != null ? Color.parseColor("#6373FA") : Color.parseColor("#99A0B0"));
        } else {
            tvGroupSub.setText(R.string.group_none);
            tvGroupSub.setTextColor(Color.parseColor("#99A0B0"));
        }

        String bgLabel = getString(R.string.bg_aurora);
        if ("midnight".equals(alarm.bgStyle)) bgLabel = getString(R.string.bg_midnight);
        else if ("sunset".equals(alarm.bgStyle)) bgLabel = getString(R.string.bg_sunset);
        else if ("ocean".equals(alarm.bgStyle)) bgLabel = getString(R.string.bg_ocean);
        tvBgSub.setText(bgLabel);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode == REQ_SOUND) {
            alarm.soundEnabled = data.getBooleanExtra("sound_enabled", alarm.soundEnabled);
            alarm.soundMode = data.getStringExtra("sound_mode");
            alarm.soundUri = data.getStringExtra("sound_uri");
            alarm.soundTitle = data.getStringExtra("sound_title");
            alarm.musicGenre = data.getStringExtra("music_genre");
            alarm.ttsAnnounce = data.getBooleanExtra("tts_announce", false);
            alarm.volume = data.getIntExtra("volume", 80);
            alarm.gradualVolume = data.getBooleanExtra("gradual_volume", true);
            swSound.setChecked(alarm.soundEnabled);
            refreshSummaries();
        } else if (requestCode == REQ_SNOOZE) {
            alarm.snoozeEnabled = data.getBooleanExtra("snooze_enabled", alarm.snoozeEnabled);
            alarm.snoozeInterval = data.getIntExtra("snooze_interval", 5);
            alarm.snoozeCount = data.getIntExtra("snooze_count", 3);
            swSnooze.setChecked(alarm.snoozeEnabled);
            refreshSummaries();
        }
    }

    private void saveAndFinish() {
        alarm.hour = wheelHour.getValue();
        alarm.minute = wheelMinute.getValue();
        alarm.label = etLabel.getText().toString().trim();
        alarm.enabled = true;
        alarm.snoozeUntilMs = 0;
        alarm.snoozeRemaining = alarm.snoozeCount;
        ClockDatabase.get(this).upsertAlarm(alarm);
        AlarmScheduler.rescheduleAll(this);
        sendRefresh();
        finish();
    }

    private void sendRefresh() {
        Intent refresh = new Intent(BridgeConfig.ACTION_UI_REFRESH);
        refresh.setPackage(getPackageName());
        sendBroadcast(refresh);
    }
}
