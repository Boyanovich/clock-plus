package com.antigem.sclock.ui;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.ViewFlipper;

import com.antigem.sclock.BridgeConfig;
import com.antigem.sclock.LocaleHelper;
import com.antigem.sclock.R;
import com.antigem.sclock.alarm.AlarmRingingService;
import com.antigem.sclock.alarm.AlarmScheduler;
import com.antigem.sclock.alarm.GenreMusicCatalog;
import com.antigem.sclock.data.ClockDatabase;
import com.antigem.sclock.model.Alarm;
import com.antigem.sclock.model.AlarmGroup;
import com.antigem.sclock.model.WorldCity;
import com.antigem.sclock.service.TimerStopwatchService;
import com.antigem.sclock.ui.view.StopwatchDialView;
import com.antigem.sclock.ui.view.TimerRingView;
import com.antigem.sclock.ui.view.WheelPickerView;
import com.antigem.sclock.widget.WidgetUpdater;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

public class MainActivity extends Activity {
    private static final String PREFS_UI = "sclock_ui";

    private ViewFlipper tabFlipper;
    private int currentTab = 0;

    private final FrameLayout[] navTabs = new FrameLayout[4];
    private final ImageView[] navIcons = new ImageView[4];

    // Alarms Tab
    private ListView listAlarms;
    private View emptyAlarmsView;
    private TextView tvNextCountdown, tvAlarmHeader, tvEmptyTitle, tvEmptySub;
    private ImageButton btnScrollTop, btnAlarmBack;
    private LinearLayout selectionBar, groupDetailBar;
    private Switch swOpenGroupEnabled;
    private TextView tvSelectedCount, btnSelAll;
    private long openGroupId = -1;
    private boolean selectionMode = false;
    private final Set<Long> selectedAlarmIds = new HashSet<>();
    private final List<ListRow> alarmRows = new ArrayList<>();
    private AlarmListAdapter alarmAdapter;

    // World Tab
    private TextView tvWorldLiveTime, tvWorldLocalTz;
    private ListView listWorld;
    private final List<WorldCity> worldCities = new ArrayList<>();
    private WorldAdapter worldAdapter;

    // Stopwatch Tab (backed by TimerStopwatchService for status bar Live Chip)
    private StopwatchDialView stopwatchDial;
    private ListView listLaps;
    private Button btnSwLapReset, btnSwStartStop;
    private final List<TimerStopwatchService.SwLapItem> laps = new ArrayList<>();
    private LapAdapter lapAdapter;
    private int lastSwLapCount = -1;
    private boolean livePromptShownThisSession = false;

    // Multi-Timer Tab
    private WheelPickerView wheelTimerH, wheelTimerM, wheelTimerS;
    private LinearLayout timerPresetsRow, timerPickerContainer, timerRunningContainer;
    private TextView tvSingleTimerLabel, btnTimerBackToList;
    private TimerRingView timerRing;
    private ListView listActiveTimers;
    private ActiveTimersAdapter activeTimersAdapter;
    private Button btnTimerSecondary, btnTimerPrimary;
    private long lastSelectedPresetSec = 180;
    private long focusedTimerId = -1;
    private int lastRenderedTimerMode = -1;
    private int lastTimerStructHash = 0;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private AlertDialog activeRingDialog;

    private final BroadcastReceiver uiRefreshReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            reloadAlarms();
            reloadWorldClocks();
        }
    };

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tabFlipper = findViewById(R.id.tab_flipper);
        btnScrollTop = findViewById(R.id.btn_scroll_top);

        navTabs[0] = findViewById(R.id.nav_alarm);
        navTabs[1] = findViewById(R.id.nav_world);
        navTabs[2] = findViewById(R.id.nav_stopwatch);
        navTabs[3] = findViewById(R.id.nav_timer);
        navIcons[0] = findViewById(R.id.nav_alarm_icon);
        navIcons[1] = findViewById(R.id.nav_world_icon);
        navIcons[2] = findViewById(R.id.nav_stopwatch_icon);
        navIcons[3] = findViewById(R.id.nav_timer_icon);

        for (int i = 0; i < 4; i++) {
            final int idx = i;
            navTabs[i].setOnClickListener(v -> selectTab(idx));
        }

        if (savedInstanceState != null) {
            openGroupId = savedInstanceState.getLong("open_group_id", -1);
            currentTab = savedInstanceState.getInt("current_tab", 0);
        }

        setupAlarmTab();
        setupWorldTab();
        setupStopwatchTab();
        setupTimerTab();

        int reqTab = savedInstanceState != null ? currentTab : getIntent().getIntExtra("tab", 0);
        selectTab(reqTab);

        requestNeededPermissions();
        AlarmScheduler.rescheduleAll(this);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("current_tab", currentTab);
        outState.putLong("open_group_id", openGroupId);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && intent.hasExtra("tab")) {
            selectTab(intent.getIntExtra("tab", 0));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(BridgeConfig.ACTION_UI_REFRESH);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(uiRefreshReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(uiRefreshReceiver, f);
        }
        reloadAlarms();
        reloadWorldClocks();
        syncStopwatchUi();
        syncTimerTabUi(false);
        checkActiveRingingAlarm();
        handler.post(tickerRunnable);
    }

    private void checkActiveRingingAlarm() {
        if (AlarmRingingService.isCurrentlyRinging()) {
            if (activeRingDialog == null || !activeRingDialog.isShowing()) {
                String summary = AlarmRingingService.getActiveAlarmSummary();
                String msg = (summary != null && !summary.isEmpty())
                        ? summary
                        : getString(R.string.active_alarm_msg_default);
                activeRingDialog = new AlertDialog.Builder(this)
                        .setTitle(R.string.active_alarm_title)
                        .setMessage(msg)
                        .setPositiveButton(R.string.action_dismiss, (d, w) -> {
                            Intent stop = new Intent(this, AlarmRingingService.class);
                            stop.setAction(AlarmRingingService.ACTION_STOP_DISMISS);
                            try { startService(stop); } catch (Exception ignored) {}
                        })
                        .setNeutralButton(R.string.action_snooze, (d, w) -> {
                            Intent snz = new Intent(this, AlarmRingingService.class);
                            snz.setAction(AlarmRingingService.ACTION_STOP_SNOOZE);
                            try { startService(snz); } catch (Exception ignored) {}
                        })
                        .setNegativeButton(R.string.action_hide, null)
                        .show();
            }
        } else if (activeRingDialog != null && activeRingDialog.isShowing()) {
            activeRingDialog.dismiss();
            activeRingDialog = null;
        }
    }

    @Override
    public void onBackPressed() {
        if (currentTab == 0 && selectionMode) {
            exitSelectionMode();
            return;
        }
        if (currentTab == 0 && openGroupId > 0) {
            closeOpenGroup();
            return;
        }
        if (currentTab == 3 && focusedTimerId > 0 && TimerStopwatchService.getTimersSnapshot().size() > 1) {
            focusedTimerId = -1;
            syncTimerTabUi(false);
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onPause() {
        super.onPause();
        try { unregisterReceiver(uiRefreshReceiver); } catch (Exception ignored) {}
        handler.removeCallbacks(tickerRunnable);
        if (activeRingDialog != null) {
            try {
                if (activeRingDialog.isShowing()) activeRingDialog.dismiss();
            } catch (Exception ignored) {}
            activeRingDialog = null;
        }
    }

    private void selectTab(int idx) {
        currentTab = Math.max(0, Math.min(3, idx));
        tabFlipper.setDisplayedChild(currentTab);
        for (int i = 0; i < 4; i++) {
            boolean active = (i == currentTab);
            navTabs[i].setBackgroundResource(active ? R.drawable.bg_pill_active : 0);
            navIcons[i].setAlpha(active ? 1.0f : 0.6f);
        }
        if (currentTab != 0) btnScrollTop.setVisibility(View.GONE);
        if (currentTab == 2) syncStopwatchUi();
        if (currentTab == 3) syncTimerTabUi(false);
    }

    private final Runnable tickerRunnable = new Runnable() {
        @Override
        public void run() {
            int delay = 250;
            if (currentTab == 0) {
                updateCountdownSubtitle();
            } else if (currentTab == 1) {
                updateWorldTimes();
            } else if (currentTab == 2) {
                syncStopwatchUi();
                if (TimerStopwatchService.isStopwatchRunning()) {
                    delay = 16;
                }
            } else if (currentTab == 3) {
                List<TimerStopwatchService.ActiveTimer> active = TimerStopwatchService.getTimersSnapshot();
                if (!active.isEmpty()) {
                    syncTimerTabUi(true);
                    delay = 33;
                }
            }
            handler.postDelayed(this, delay);
        }
    };

    // ================= TAB 0: ALARMS & COMPACT SQUARE GROUPS =================

    private void setupAlarmTab() {
        listAlarms = findViewById(R.id.list_alarms);
        emptyAlarmsView = findViewById(R.id.empty_alarms_view);
        tvNextCountdown = findViewById(R.id.tv_next_alarm_countdown);
        tvAlarmHeader = findViewById(R.id.tv_alarm_header);
        btnAlarmBack = findViewById(R.id.btn_alarm_back);
        groupDetailBar = findViewById(R.id.group_detail_bar);
        swOpenGroupEnabled = findViewById(R.id.sw_open_group_enabled);
        tvEmptyTitle = findViewById(R.id.tv_empty_alarms_title);
        tvEmptySub = findViewById(R.id.tv_empty_alarms_sub);
        selectionBar = findViewById(R.id.alarm_selection_bar);
        tvSelectedCount = findViewById(R.id.tv_selected_count);
        btnSelAll = findViewById(R.id.btn_sel_all);

        alarmAdapter = new AlarmListAdapter();
        listAlarms.setAdapter(alarmAdapter);

        btnAlarmBack.setOnClickListener(v -> closeOpenGroup());

        listAlarms.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int scrollState) {}
            @Override public void onScroll(AbsListView view, int firstVisibleItem, int visibleItemCount, int totalItemCount) {
                if (currentTab == 0) {
                    btnScrollTop.setVisibility(firstVisibleItem > 2 ? View.VISIBLE : View.GONE);
                }
            }
        });
        btnScrollTop.setOnClickListener(v -> listAlarms.smoothScrollToPosition(0));

        findViewById(R.id.btn_alarm_add_10).setOnClickListener(v -> showBatchAddAlarmsDialog(openGroupId));

        findViewById(R.id.btn_alarm_add).setOnClickListener(v -> {
            Intent it = new Intent(this, AlarmEditActivity.class);
            if (openGroupId > 0) it.putExtra("group_id", openGroupId);
            startActivity(it);
        });

        findViewById(R.id.btn_alarm_more).setOnClickListener(this::showAlarmMoreMenu);

        btnSelAll.setOnClickListener(v -> {
            List<Alarm> scope = getVisibleSelectionScope();
            boolean allSelected = !scope.isEmpty();
            for (Alarm a : scope) {
                if (!selectedAlarmIds.contains(a.id)) {
                    allSelected = false;
                    break;
                }
            }
            if (allSelected) {
                selectedAlarmIds.clear();
            } else {
                selectedAlarmIds.clear();
                for (Alarm a : scope) selectedAlarmIds.add(a.id);
            }
            updateSelectionUi();
            alarmAdapter.notifyDataSetChanged();
        });
        findViewById(R.id.btn_sel_cancel).setOnClickListener(v -> exitSelectionMode());
        findViewById(R.id.btn_sel_delete).setOnClickListener(v -> {
            if (!selectedAlarmIds.isEmpty()) {
                ClockDatabase.get(this).deleteAlarms(new ArrayList<>(selectedAlarmIds));
                AlarmScheduler.rescheduleAll(this);
            }
            exitSelectionMode();
            reloadAlarms();
        });
        findViewById(R.id.btn_sel_toggle).setOnClickListener(v -> {
            ClockDatabase db = ClockDatabase.get(this);
            boolean anyOff = false;
            for (Long id : selectedAlarmIds) {
                Alarm a = db.getAlarm(id);
                if (a != null && !a.enabled) { anyOff = true; break; }
            }
            for (Long id : selectedAlarmIds) db.setAlarmEnabled(id, anyOff);
            AlarmScheduler.rescheduleAll(this);
            exitSelectionMode();
            reloadAlarms();
        });
        findViewById(R.id.btn_sel_group).setOnClickListener(v -> showAssignGroupToSelectedDialog());
    }

    private void openGroup(long gid) {
        openGroupId = gid;
        exitSelectionMode();
        reloadAlarms();
        listAlarms.setSelection(0);
    }

    private void closeOpenGroup() {
        openGroupId = -1;
        exitSelectionMode();
        reloadAlarms();
    }

    private void showAlarmMoreMenu(View anchor) {
        PopupMenu pm = new PopupMenu(this, anchor);
        if (openGroupId > 0) {
            AlarmGroup cur = ClockDatabase.get(this).getGroup(openGroupId);
            if (cur == null) {
                closeOpenGroup();
                return;
            }
            pm.getMenu().add(0, 101, 0, R.string.menu_group_enable_all);
            pm.getMenu().add(0, 102, 1, R.string.menu_group_disable_all);
            pm.getMenu().add(0, 103, 2, R.string.menu_group_add_series);
            pm.getMenu().add(0, 104, 3, R.string.menu_select_alarms);
            pm.getMenu().add(0, 105, 4, R.string.menu_group_rename);
            pm.getMenu().add(0, 106, 5, R.string.menu_group_delete_only);
            pm.getMenu().add(0, 107, 6, R.string.menu_group_delete_with_alarms);
            pm.setOnMenuItemClickListener(item -> {
                switch (item.getItemId()) {
                    case 101:
                        ClockDatabase.get(this).setGroupEnabled(cur.id, true);
                        AlarmScheduler.rescheduleAll(this);
                        reloadAlarms();
                        return true;
                    case 102:
                        ClockDatabase.get(this).setGroupEnabled(cur.id, false);
                        AlarmScheduler.rescheduleAll(this);
                        reloadAlarms();
                        return true;
                    case 103:
                        showBatchAddAlarmsDialog(cur.id);
                        return true;
                    case 104:
                        enterSelectionMode();
                        return true;
                    case 105:
                        showRenameGroupDialog(cur);
                        return true;
                    case 106:
                        ClockDatabase.get(this).deleteGroup(cur.id, false);
                        closeOpenGroup();
                        return true;
                    case 107:
                        ClockDatabase.get(this).deleteGroup(cur.id, true);
                        AlarmScheduler.rescheduleAll(this);
                        closeOpenGroup();
                        return true;
                }
                return false;
            });
            pm.show();
            return;
        }

        pm.getMenu().add(0, 1, 0, R.string.menu_create_group);
        pm.getMenu().add(0, 7, 1, R.string.menu_add_series);
        pm.getMenu().add(0, 2, 2, R.string.menu_select_alarms);
        pm.getMenu().add(0, 3, 3, R.string.menu_enable_all);
        pm.getMenu().add(0, 4, 4, R.string.menu_disable_all);
        pm.getMenu().add(0, 8, 5, R.string.menu_widget_appearance);
        pm.getMenu().add(0, 9, 6, R.string.menu_language);
        pm.getMenu().add(0, 5, 7, R.string.menu_permissions);
        pm.getMenu().add(0, 6, 8, R.string.menu_bridge_status);
        pm.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: showCreateGroupDialog(); return true;
                case 7: showBatchAddAlarmsDialog(-1); return true;
                case 8: showWidgetAppearanceDialog(); return true;
                case 9: showLanguageDialog(); return true;
                case 2:
                    enterSelectionMode();
                    return true;
                case 3:
                    ClockDatabase.get(this).setAllAlarmsEnabled(true);
                    AlarmScheduler.rescheduleAll(this);
                    reloadAlarms();
                    return true;
                case 4:
                    ClockDatabase.get(this).setAllAlarmsEnabled(false);
                    AlarmScheduler.rescheduleAll(this);
                    reloadAlarms();
                    return true;
                case 5:
                    showPermissionsCheckDialog();
                    return true;
                case 6:
                    showBridgeInfoDialog();
                    return true;
            }
            return false;
        });
        pm.show();
    }

    private void showLanguageDialog() {
        String current = LocaleHelper.getSavedLanguage(this);
        int checked = 0;
        for (int i = 0; i < LocaleHelper.LANG_CODES.length; i++) {
            if (LocaleHelper.LANG_CODES[i].equalsIgnoreCase(current)) {
                checked = i;
                break;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.lang_dialog_title)
                .setSingleChoiceItems(LocaleHelper.getDisplayLabels(this), checked, (d, which) -> {
                    String picked = LocaleHelper.LANG_CODES[which];
                    d.dismiss();
                    if (!picked.equalsIgnoreCase(current)) {
                        LocaleHelper.setLanguage(this, picked);
                        WidgetUpdater.updateAll(this);
                        recreate();
                    }
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private List<Alarm> getVisibleSelectionScope() {
        List<Alarm> scope = new ArrayList<>();
        for (Alarm a : ClockDatabase.get(this).listAlarms()) {
            if (openGroupId > 0) {
                if (a.groupId == openGroupId) scope.add(a);
            } else if (a.groupId <= 0) {
                scope.add(a);
            }
        }
        return scope;
    }

    private void updateSelectionUi() {
        if (tvSelectedCount != null) {
            tvSelectedCount.setText(getString(R.string.sel_count, selectedAlarmIds.size()));
        }
        if (btnSelAll != null) {
            List<Alarm> scope = getVisibleSelectionScope();
            boolean allSelected = !scope.isEmpty();
            for (Alarm a : scope) {
                if (!selectedAlarmIds.contains(a.id)) {
                    allSelected = false;
                    break;
                }
            }
            btnSelAll.setText(allSelected ? R.string.sel_deselect_all : R.string.sel_select_all);
        }
    }

    private void enterSelectionMode() {
        selectionMode = true;
        selectedAlarmIds.clear();
        selectionBar.setVisibility(View.VISIBLE);
        updateSelectionUi();
        alarmAdapter.notifyDataSetChanged();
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
                        ClockDatabase.get(this).createGroup(name);
                        reloadAlarms();
                    }
                })
                .show();
    }

    private void showAssignGroupToSelectedDialog() {
        ClockDatabase db = ClockDatabase.get(this);
        List<AlarmGroup> groups = db.listGroups();
        List<String> names = new ArrayList<>();
        names.add(getString(R.string.group_none));
        for (AlarmGroup g : groups) names.add(g.name);
        new AlertDialog.Builder(this)
                .setTitle(R.string.dialog_pick_group_title)
                .setItems(names.toArray(new String[0]), (d, which) -> {
                    long gid = which == 0 ? -1 : groups.get(which - 1).id;
                    db.assignGroupToAlarms(new ArrayList<>(selectedAlarmIds), gid);
                    exitSelectionMode();
                    reloadAlarms();
                })
                .show();
    }

    private void exitSelectionMode() {
        selectionMode = false;
        selectedAlarmIds.clear();
        selectionBar.setVisibility(View.GONE);
        alarmAdapter.notifyDataSetChanged();
    }

    private void reloadAlarms() {
        ClockDatabase db = ClockDatabase.get(this);
        List<AlarmGroup> groups = db.listGroups();
        List<Alarm> alarms = db.listAlarms();

        AlarmGroup openGroup = (openGroupId > 0) ? db.getGroup(openGroupId) : null;
        if (openGroup == null) {
            openGroupId = -1;
        }

        alarmRows.clear();

        if (openGroup != null) {
            btnAlarmBack.setVisibility(View.VISIBLE);
            tvAlarmHeader.setText(openGroup.name);
            tvAlarmHeader.setTextSize(26f);
            groupDetailBar.setVisibility(View.VISIBLE);

            List<Alarm> members = new ArrayList<>();
            int enCount = 0;
            for (Alarm a : alarms) {
                if (a.groupId == openGroup.id) {
                    members.add(a);
                    if (a.enabled) enCount++;
                }
            }

            boolean groupOn = members.isEmpty() ? openGroup.enabled : (enCount > 0);
            swOpenGroupEnabled.setOnCheckedChangeListener(null);
            swOpenGroupEnabled.setChecked(groupOn);
            swOpenGroupEnabled.setOnCheckedChangeListener((btn, checked) -> {
                ClockDatabase.get(this).setGroupEnabled(openGroup.id, checked);
                AlarmScheduler.rescheduleAll(this);
                reloadAlarms();
            });

            for (Alarm m : members) {
                alarmRows.add(ListRow.alarm(m, false));
            }

            if (members.isEmpty()) {
                tvEmptyTitle.setText(R.string.group_empty_title);
                tvEmptySub.setText(getString(R.string.group_empty_sub, openGroup.name));
                emptyAlarmsView.setVisibility(View.VISIBLE);
            } else {
                emptyAlarmsView.setVisibility(View.GONE);
            }
        } else {
            btnAlarmBack.setVisibility(View.GONE);
            tvAlarmHeader.setText(R.string.alarm_header_default);
            tvAlarmHeader.setTextSize(32f);
            groupDetailBar.setVisibility(View.GONE);

            SharedPreferences sp = getSharedPreferences(PREFS_UI, MODE_PRIVATE);
            boolean hideBanner = sp.getBoolean("banner_dismissed", false);
            if (!hideBanner) {
                alarmRows.add(ListRow.banner());
            }

            Map<Long, List<Alarm>> byGroup = new HashMap<>();
            List<Alarm> ungrouped = new ArrayList<>();
            for (Alarm a : alarms) {
                if (a.groupId > 0) {
                    byGroup.computeIfAbsent(a.groupId, k -> new ArrayList<>()).add(a);
                } else {
                    ungrouped.add(a);
                }
            }

            // Pack groups into compact 3-column rows of rounded square tiles; tap any tile to enter the group
            if (!groups.isEmpty()) {
                for (int i = 0; i < groups.size(); i += 3) {
                    List<GroupSlot> slots = new ArrayList<>(3);
                    for (int j = 0; j < 3 && (i + j) < groups.size(); j++) {
                        AlarmGroup g = groups.get(i + j);
                        List<Alarm> mem = byGroup.getOrDefault(g.id, new ArrayList<>());
                        int en = 0;
                        for (Alarm m : mem) if (m.enabled) en++;
                        slots.add(new GroupSlot(g, mem.size(), en));
                    }
                    alarmRows.add(ListRow.groupGridRow(slots));
                }
            }

            for (Alarm a : ungrouped) {
                alarmRows.add(ListRow.alarm(a, false));
            }

            tvEmptyTitle.setText(R.string.alarms_empty_title);
            tvEmptySub.setText(R.string.alarms_empty_sub);
            emptyAlarmsView.setVisibility(alarms.isEmpty() && groups.isEmpty() ? View.VISIBLE : View.GONE);
        }

        alarmAdapter.notifyDataSetChanged();
        updateCountdownSubtitle();
    }

    private void updateCountdownSubtitle() {
        if (openGroupId > 0) {
            List<Alarm> all = ClockDatabase.get(this).listAlarms();
            long now = System.currentTimeMillis();
            int totalInGroup = 0;
            int enabledInGroup = 0;
            long bestTs = Long.MAX_VALUE;
            for (Alarm a : all) {
                if (a.groupId == openGroupId) {
                    totalInGroup++;
                    if (a.enabled) {
                        enabledInGroup++;
                        long ts = a.computeNextTriggerMs(now);
                        if (ts > now && ts < bestTs) bestTs = ts;
                    }
                }
            }
            if (totalInGroup == 0) {
                tvNextCountdown.setText(R.string.group_no_alarms);
            } else if (enabledInGroup == 0) {
                tvNextCountdown.setText(getString(R.string.group_all_off_total, totalInGroup));
            } else if (bestTs < Long.MAX_VALUE) {
                tvNextCountdown.setText(getString(R.string.group_enabled_of_with_next,
                        enabledInGroup, totalInGroup, AlarmScheduler.formatCountdown(this, bestTs)));
            } else {
                tvNextCountdown.setText(getString(R.string.group_enabled_of, enabledInGroup, totalInGroup));
            }
            return;
        }

        Alarm next = AlarmScheduler.getNextUpcomingAlarm(this);
        if (next == null) {
            int total = ClockDatabase.get(this).listAlarms().size();
            tvNextCountdown.setText(total > 0
                    ? getString(R.string.alarms_all_off_total, total)
                    : getString(R.string.alarms_none_active));
        } else {
            tvNextCountdown.setText(AlarmScheduler.formatCountdown(this, next.nextTriggerMs));
        }
    }

    private static class GroupSlot {
        final AlarmGroup group;
        final int total, enabled;
        GroupSlot(AlarmGroup g, int t, int e) {
            this.group = g;
            this.total = t;
            this.enabled = e;
        }
    }

    private static class ListRow {
        static final int TYPE_BANNER = 0;
        static final int TYPE_GROUP_GRID_ROW = 1;
        static final int TYPE_SECTION_LABEL = 2;
        static final int TYPE_ALARM = 3;

        final int type;
        final List<GroupSlot> groupSlots;
        final String sectionLabel;
        final Alarm alarm;
        final boolean inGroup;

        private ListRow(int type, List<GroupSlot> groupSlots, String sectionLabel, Alarm alarm, boolean inGroup) {
            this.type = type;
            this.groupSlots = groupSlots;
            this.sectionLabel = sectionLabel;
            this.alarm = alarm;
            this.inGroup = inGroup;
        }

        static ListRow banner() { return new ListRow(TYPE_BANNER, null, null, null, false); }
        static ListRow groupGridRow(List<GroupSlot> slots) { return new ListRow(TYPE_GROUP_GRID_ROW, slots, null, null, false); }
        static ListRow groupSectionLabel(String label) { return new ListRow(TYPE_SECTION_LABEL, null, label, null, true); }
        static ListRow alarm(Alarm a, boolean inGroup) { return new ListRow(TYPE_ALARM, null, null, a, inGroup); }
    }

    private class AlarmListAdapter extends BaseAdapter {
        @Override public int getCount() { return alarmRows.size(); }
        @Override public ListRow getItem(int pos) { return alarmRows.get(pos); }
        @Override public long getItemId(int pos) { return pos; }
        @Override public int getViewTypeCount() { return 4; }
        @Override public int getItemViewType(int pos) { return alarmRows.get(pos).type; }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            ListRow row = getItem(pos);
            LayoutInflater inf = LayoutInflater.from(MainActivity.this);
            float d = getResources().getDisplayMetrics().density;

            if (row.type == ListRow.TYPE_BANNER) {
                View v = convertView != null ? convertView : inf.inflate(R.layout.item_banner, parent, false);
                v.findViewById(R.id.btn_banner_close).setOnClickListener(b -> {
                    getSharedPreferences(PREFS_UI, MODE_PRIVATE).edit().putBoolean("banner_dismissed", true).apply();
                    reloadAlarms();
                });
                v.findViewById(R.id.btn_banner_create_group).setOnClickListener(b -> showCreateGroupDialog());
                return v;
            }

            if (row.type == ListRow.TYPE_GROUP_GRID_ROW) {
                LinearLayout gridRow = (LinearLayout) (convertView != null
                        ? convertView : inf.inflate(R.layout.item_group_row, parent, false));
                gridRow.removeAllViews();
                for (int col = 0; col < 3; col++) {
                    if (col < row.groupSlots.size()) {
                        GroupSlot slot = row.groupSlots.get(col);
                        AlarmGroup g = slot.group;
                        View tile = inf.inflate(R.layout.item_group_tile, gridRow, false);
                        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) tile.getLayoutParams();
                        lp.setMargins(col == 0 ? 0 : Math.round(4 * d), 0, col == 2 ? 0 : Math.round(4 * d), 0);
                        tile.setLayoutParams(lp);
                        Switch swTog = tile.findViewById(R.id.sw_tile_toggle);
                        boolean isGroupOn = slot.total > 0 ? (slot.enabled > 0) : g.enabled;
                        tile.setBackgroundResource(isGroupOn ? R.drawable.bg_group_tile_active : R.drawable.bg_group_tile);

                        ((TextView) tile.findViewById(R.id.tv_tile_name)).setText(g.name);
                        ((TextView) tile.findViewById(R.id.tv_tile_count)).setText(slot.enabled + "/" + slot.total);

                        swTog.setOnCheckedChangeListener(null);
                        swTog.setChecked(isGroupOn);
                        swTog.setOnCheckedChangeListener((btn, checked) -> {
                            ClockDatabase.get(MainActivity.this).setGroupEnabled(g.id, checked);
                            AlarmScheduler.rescheduleAll(MainActivity.this);
                            reloadAlarms();
                        });

                        tile.setOnClickListener(c -> openGroup(g.id));
                        tile.setOnLongClickListener(c -> {
                            showGroupOptionsDialog(g);
                            return true;
                        });
                        gridRow.addView(tile);
                    } else {
                        View spacer = new View(MainActivity.this);
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Math.round(100 * d), 1f);
                        lp.setMargins(Math.round(4 * d), 0, col == 2 ? 0 : Math.round(4 * d), 0);
                        gridRow.addView(spacer, lp);
                    }
                }
                return gridRow;
            }

            if (row.type == ListRow.TYPE_SECTION_LABEL) {
                TextView tv = convertView != null ? (TextView) convertView : new TextView(MainActivity.this);
                tv.setPadding(Math.round(12 * d), Math.round(6 * d), Math.round(12 * d), Math.round(4 * d));
                tv.setText(getString(R.string.group_section_prefix, row.sectionLabel));
                tv.setTextColor(Color.parseColor("#8FA0FF"));
                tv.setTextSize(12f);
                return tv;
            }

            View v = convertView != null ? convertView : inf.inflate(R.layout.item_alarm, parent, false);
            Alarm a = row.alarm;

            FrameLayout outer = v.findViewById(R.id.alarm_item_outer);
            LinearLayout card = v.findViewById(R.id.card_alarm_root);
            View accent = v.findViewById(R.id.view_group_accent);

            if (row.inGroup) {
                outer.setPadding(Math.round(8 * d), 0, 0, Math.round(4 * d));
                card.setPadding(Math.round(14 * d), Math.round(10 * d), Math.round(14 * d), Math.round(10 * d));
                accent.setVisibility(View.VISIBLE);
            } else {
                outer.setPadding(0, 0, 0, Math.round(8 * d));
                card.setPadding(Math.round(18 * d), Math.round(14 * d), Math.round(16 * d), Math.round(14 * d));
                accent.setVisibility(View.GONE);
            }

            CheckBox cb = v.findViewById(R.id.cb_alarm_select);
            cb.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
            cb.setOnCheckedChangeListener(null);
            cb.setChecked(selectedAlarmIds.contains(a.id));
            cb.setOnCheckedChangeListener((b, ch) -> {
                if (ch) selectedAlarmIds.add(a.id); else selectedAlarmIds.remove(a.id);
                updateSelectionUi();
            });

            TextView tvLabel = v.findViewById(R.id.tv_alarm_label);
            if (a.label != null && !a.label.isEmpty()) {
                tvLabel.setVisibility(View.VISIBLE);
                tvLabel.setText(a.label);
            } else {
                tvLabel.setVisibility(View.GONE);
            }

            TextView tvTime = v.findViewById(R.id.tv_alarm_time);
            tvTime.setText(a.formatTime());
            tvTime.setTextSize(row.inGroup ? 30f : 36f);
            tvTime.setTextColor(a.enabled ? Color.parseColor("#F5F6FA") : Color.parseColor("#6A7080"));

            TextView tvSched = v.findViewById(R.id.tv_alarm_schedule);
            tvSched.setText(a.formatSchedule(MainActivity.this, System.currentTimeMillis()));
            tvSched.setTextColor(a.enabled ? Color.parseColor("#99A0B0") : Color.parseColor("#555B68"));

            TextView tvBadge = v.findViewById(R.id.tv_alarm_sound_badge);
            if ("simpmusic_genre".equals(a.soundMode)) {
                tvBadge.setVisibility(View.VISIBLE);
                tvBadge.setText("♪ SimpMusic");
            } else if ("local_random".equals(a.soundMode)) {
                tvBadge.setVisibility(View.VISIBLE);
                tvBadge.setText(R.string.badge_folder);
            } else {
                tvBadge.setVisibility(View.GONE);
            }

            Switch sw = v.findViewById(R.id.sw_alarm_enabled);
            sw.setOnCheckedChangeListener(null);
            sw.setChecked(a.enabled);
            sw.setOnCheckedChangeListener((btn, checked) -> {
                ClockDatabase.get(MainActivity.this).setAlarmEnabled(a.id, checked);
                AlarmScheduler.rescheduleAll(MainActivity.this);
                reloadAlarms();
            });

            v.setOnClickListener(c -> {
                if (selectionMode) {
                    cb.setChecked(!cb.isChecked());
                } else {
                    Intent it = new Intent(MainActivity.this, AlarmEditActivity.class);
                    it.putExtra("alarm_id", a.id);
                    startActivity(it);
                }
            });
            v.setOnLongClickListener(c -> {
                if (!selectionMode) {
                    selectionMode = true;
                    selectedAlarmIds.clear();
                    selectedAlarmIds.add(a.id);
                    selectionBar.setVisibility(View.VISIBLE);
                    updateSelectionUi();
                    notifyDataSetChanged();
                }
                return true;
            });
            return v;
        }
    }

    private void showGroupOptionsDialog(AlarmGroup g) {
        String[] opts = {
                getString(R.string.group_opt_new_alarm),
                getString(R.string.group_opt_rename),
                getString(R.string.group_opt_delete_only),
                getString(R.string.group_opt_delete_both)
        };
        new AlertDialog.Builder(this)
                .setTitle(g.name)
                .setItems(opts, (d, which) -> {
                    if (which == 0) {
                        Intent it = new Intent(this, AlarmEditActivity.class);
                        it.putExtra("group_id", g.id);
                        startActivity(it);
                    } else if (which == 1) {
                        showRenameGroupDialog(g);
                    } else if (which == 2) {
                        ClockDatabase.get(this).deleteGroup(g.id, false);
                        reloadAlarms();
                    } else if (which == 3) {
                        ClockDatabase.get(this).deleteGroup(g.id, true);
                        AlarmScheduler.rescheduleAll(this);
                        reloadAlarms();
                    }
                })
                .show();
    }

    private void showRenameGroupDialog(AlarmGroup g) {
        EditText et = new EditText(this);
        et.setText(g.name);
        et.setSelectAllOnFocus(true);
        et.setPadding(48, 32, 48, 24);
        new AlertDialog.Builder(this)
                .setTitle(R.string.dialog_rename_group_title)
                .setView(et)
                .setPositiveButton(R.string.action_save, (d2, w2) -> {
                    String n = et.getText().toString().trim();
                    if (!n.isEmpty()) {
                        ClockDatabase.get(this).renameGroup(g.id, n);
                        reloadAlarms();
                    }
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    // ================= TAB 1: WORLD CLOCK =================

    private void setupWorldTab() {
        tvWorldLiveTime = findViewById(R.id.tv_world_live_time);
        tvWorldLocalTz = findViewById(R.id.tv_world_local_tz);
        listWorld = findViewById(R.id.list_world_clocks);
        worldAdapter = new WorldAdapter();
        listWorld.setAdapter(worldAdapter);

        findViewById(R.id.btn_world_add).setOnClickListener(v -> showAddCityDialog());
        findViewById(R.id.btn_world_converter).setOnClickListener(v -> showTimeConverterDialog());

        listWorld.setOnItemLongClickListener((p, v, pos, id) -> {
            WorldCity c = worldCities.get(pos);
            new AlertDialog.Builder(this)
                    .setTitle(c.name)
                    .setMessage(R.string.world_delete_city_msg)
                    .setPositiveButton(R.string.action_delete, (d, w) -> {
                        ClockDatabase.get(this).deleteWorldClock(c.id);
                        reloadWorldClocks();
                    })
                    .setNegativeButton(R.string.action_cancel, null)
                    .show();
            return true;
        });
    }

    private void reloadWorldClocks() {
        worldCities.clear();
        worldCities.addAll(ClockDatabase.get(this).listWorldClocks());
        updateWorldTimes();
    }

    private void updateWorldTimes() {
        if (tvWorldLiveTime == null) return;
        ZonedDateTime now = ZonedDateTime.now();
        tvWorldLiveTime.setText(now.format(DateTimeFormatter.ofPattern("HH:mm:ss")));
        String tzName = TimeZone.getDefault().getDisplayName(LocaleHelper.getEffectiveLocale(this));
        tvWorldLocalTz.setText(tzName);
        worldAdapter.notifyDataSetChanged();
    }

    private class WorldAdapter extends BaseAdapter {
        @Override public int getCount() { return worldCities.size(); }
        @Override public WorldCity getItem(int p) { return worldCities.get(p); }
        @Override public long getItemId(int p) { return worldCities.get(p).id; }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            View v = convertView != null ? convertView : LayoutInflater.from(MainActivity.this)
                    .inflate(R.layout.item_world_clock, parent, false);
            WorldCity city = getItem(pos);
            ZoneId zid = ZoneId.of(city.zoneId);
            ZonedDateTime local = ZonedDateTime.now();
            ZonedDateTime target = local.withZoneSameInstant(zid);

            ((TextView) v.findViewById(R.id.tv_city_name)).setText(city.name);
            ((TextView) v.findViewById(R.id.tv_city_time)).setText(
                    target.format(DateTimeFormatter.ofPattern("HH:mm")));

            int diffSec = target.getOffset().getTotalSeconds() - local.getOffset().getTotalSeconds();
            String diffText;
            if (diffSec == 0) {
                diffText = getString(R.string.world_local_tz);
            } else {
                double hrs = diffSec / 3600.0;
                String absStr = (hrs == Math.rint(hrs)) ? String.valueOf((int) Math.abs(hrs)) : String.format(Locale.US, "%.1f", Math.abs(hrs));
                diffText = diffSec > 0
                        ? getString(R.string.world_hours_ahead, absStr)
                        : getString(R.string.world_hours_behind, absStr);
            }
            ((TextView) v.findViewById(R.id.tv_city_diff)).setText(diffText);

            int hr = target.getHour();
            boolean day = hr >= 6 && hr < 20;
            ((ImageView) v.findViewById(R.id.iv_city_daynight)).setImageResource(
                    day ? R.drawable.ic_sun : R.drawable.ic_moon);
            return v;
        }
    }

    private void showAddCityDialog() {
        final String[][] cities = {
                {"London", "Europe/London"}, {"Rome", "Europe/Rome"}, {"Paris", "Europe/Paris"},
                {"Berlin", "Europe/Berlin"}, {"Madrid", "Europe/Madrid"}, {"Warsaw", "Europe/Warsaw"},
                {"Istanbul", "Europe/Istanbul"}, {"Moscow", "Europe/Moscow"}, {"Saint Petersburg", "Europe/Moscow"},
                {"Kyiv", "Europe/Kyiv"}, {"Minsk", "Europe/Minsk"}, {"Almaty", "Asia/Almaty"},
                {"Tashkent", "Asia/Tashkent"}, {"Tbilisi", "Asia/Tbilisi"}, {"Yerevan", "Asia/Yerevan"},
                {"Dubai", "Asia/Dubai"}, {"New York", "America/New_York"}, {"Los Angeles", "America/Los_Angeles"},
                {"Chicago", "America/Chicago"}, {"Toronto", "America/Toronto"}, {"São Paulo", "America/Sao_Paulo"},
                {"Tokyo", "Asia/Tokyo"}, {"Seoul", "Asia/Seoul"}, {"Shanghai", "Asia/Shanghai"},
                {"Singapore", "Asia/Singapore"}, {"Bangkok", "Asia/Bangkok"}, {"Mumbai", "Asia/Kolkata"},
                {"Sydney", "Australia/Sydney"}, {"Auckland", "Pacific/Auckland"}, {"Cairo", "Africa/Cairo"}
        };

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(32, 24, 32, 16);
        EditText search = new EditText(this);
        search.setHint(R.string.world_search_hint);
        wrap.addView(search);

        ListView lv = new ListView(this);
        List<String[]> filtered = new ArrayList<>();
        for (String[] c : cities) filtered.add(c);
        BaseAdapter adp = new BaseAdapter() {
            @Override public int getCount() { return filtered.size(); }
            @Override public Object getItem(int i) { return filtered.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View cv, ViewGroup p) {
                TextView tv = cv != null ? (TextView) cv : new TextView(MainActivity.this);
                tv.setPadding(16, 26, 16, 26);
                tv.setTextSize(16f);
                tv.setText(filtered.get(i)[0] + " (" + filtered.get(i)[1] + ")");
                return tv;
            }
        };
        lv.setAdapter(adp);
        wrap.addView(lv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(320 * getResources().getDisplayMetrics().density)));

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(R.string.world_add_city)
                .setView(wrap)
                .setNegativeButton(R.string.action_cancel, null)
                .create();

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                String q = s.toString().trim().toLowerCase(Locale.ROOT);
                filtered.clear();
                for (String[] c2 : cities) {
                    if (c2[0].toLowerCase(Locale.ROOT).contains(q) || c2[1].toLowerCase(Locale.ROOT).contains(q)) {
                        filtered.add(c2);
                    }
                }
                adp.notifyDataSetChanged();
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        lv.setOnItemClickListener((p, v, pos, id) -> {
            String[] picked = filtered.get(pos);
            ClockDatabase.get(this).addWorldClock(picked[0], picked[1]);
            reloadWorldClocks();
            dlg.dismiss();
        });
        dlg.show();
    }

    private void showTimeConverterDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 24, 40, 24);
        TextView tvInfo = new TextView(this);
        tvInfo.setTextSize(15f);
        android.widget.SeekBar sb = new android.widget.SeekBar(this);
        sb.setMax(23);
        ZonedDateTime base = ZonedDateTime.now();
        sb.setProgress(base.getHour());

        Runnable update = () -> {
            int h = sb.getProgress();
            ZonedDateTime ref = base.withHour(h).withMinute(0);
            StringBuilder s = new StringBuilder();
            for (WorldCity c : worldCities) {
                ZonedDateTime t = ref.withZoneSameInstant(ZoneId.of(c.zoneId));
                s.append(c.name).append(": ").append(t.format(DateTimeFormatter.ofPattern("HH:mm (dd MMM)"))).append("\n");
            }
            tvInfo.setText(s.toString());
        };
        update.run();
        sb.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar s, int p, boolean u) { update.run(); }
            @Override public void onStartTrackingTouch(android.widget.SeekBar s) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar s) {}
        });
        box.addView(sb);
        box.addView(tvInfo);
        new AlertDialog.Builder(this)
                .setTitle(R.string.world_converter_title)
                .setView(box)
                .setPositiveButton(R.string.action_close, null)
                .show();
    }

    // ================= TAB 2: STOPWATCH =================

    private void setupStopwatchTab() {
        stopwatchDial = findViewById(R.id.stopwatch_dial);
        listLaps = findViewById(R.id.list_laps);
        btnSwLapReset = findViewById(R.id.btn_sw_lap_reset);
        btnSwStartStop = findViewById(R.id.btn_sw_start_stop);

        lapAdapter = new LapAdapter();
        listLaps.setAdapter(lapAdapter);

        btnSwStartStop.setOnClickListener(v -> {
            animateButtonPress(v);
            boolean wasRunning = TimerStopwatchService.isStopwatchRunning();
            TimerStopwatchService.toggleStopwatch(this);
            if (!wasRunning && TimerStopwatchService.isStopwatchRunning()) {
                maybePromptLiveUpdatesPermission();
                handler.removeCallbacks(tickerRunnable);
                handler.post(tickerRunnable);
            }
            syncStopwatchUi();
        });

        btnSwLapReset.setOnClickListener(v -> {
            animateButtonPress(v);
            TimerStopwatchService.lapOrResetStopwatch(this);
            syncStopwatchUi();
        });

        syncStopwatchUi();
    }

    private void syncStopwatchUi() {
        if (stopwatchDial == null) return;
        boolean running = TimerStopwatchService.isStopwatchRunning();
        long elapsed = TimerStopwatchService.getStopwatchElapsedMs();
        stopwatchDial.setState(elapsed, running);

        if (running) {
            btnSwStartStop.setText(R.string.action_stop);
            btnSwLapReset.setText(R.string.sw_lap);
        } else if (TimerStopwatchService.isStopwatchActive() || elapsed > 0) {
            btnSwStartStop.setText(R.string.action_resume);
            btnSwLapReset.setText(R.string.action_reset);
        } else {
            btnSwStartStop.setText(R.string.action_start);
            btnSwLapReset.setText(R.string.sw_lap);
        }

        List<TimerStopwatchService.SwLapItem> snap = TimerStopwatchService.getStopwatchLapsSnapshot();
        if (snap.size() != lastSwLapCount) {
            lastSwLapCount = snap.size();
            laps.clear();
            laps.addAll(snap);
            lapAdapter.notifyDataSetChanged();
        }
    }

    private void animateButtonPress(View v) {
        v.animate().scaleX(0.93f).scaleY(0.93f).setDuration(70)
                .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f).setDuration(110).start()).start();
    }

    private class LapAdapter extends BaseAdapter {
        @Override public int getCount() { return laps.size(); }
        @Override public TimerStopwatchService.SwLapItem getItem(int p) { return laps.get(p); }
        @Override public long getItemId(int p) { return laps.get(p).idx; }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            View v = convertView != null ? convertView : LayoutInflater.from(MainActivity.this)
                    .inflate(R.layout.item_lap, parent, false);
            TimerStopwatchService.SwLapItem l = getItem(pos);
            ((TextView) v.findViewById(R.id.tv_lap_index)).setText(String.format(Locale.US, "%02d", l.idx));
            ((TextView) v.findViewById(R.id.tv_lap_delta)).setText(formatSwMs(l.delta));
            ((TextView) v.findViewById(R.id.tv_lap_total)).setText(formatSwMs(l.total));
            return v;
        }
    }

    private String formatSwMs(long ms) {
        long cs = (ms / 10) % 100;
        long sec = (ms / 1000) % 60;
        long min = (ms / 60000);
        return String.format(Locale.US, "%02d:%02d,%02d", min, sec, cs);
    }

    // ================= TAB 3: MULTI-TIMER (TOUCH-SAFE & EXPANDABLE) =================

    private void setupTimerTab() {
        wheelTimerH = findViewById(R.id.wheel_timer_h);
        wheelTimerM = findViewById(R.id.wheel_timer_m);
        wheelTimerS = findViewById(R.id.wheel_timer_s);
        timerPresetsRow = findViewById(R.id.timer_presets_row);
        timerPickerContainer = findViewById(R.id.timer_picker_container);
        timerRunningContainer = findViewById(R.id.timer_running_container);
        tvSingleTimerLabel = findViewById(R.id.tv_single_timer_label);
        btnTimerBackToList = findViewById(R.id.btn_timer_back_to_list);
        timerRing = findViewById(R.id.timer_ring);
        listActiveTimers = findViewById(R.id.list_active_timers);
        btnTimerSecondary = findViewById(R.id.btn_timer_secondary);
        btnTimerPrimary = findViewById(R.id.btn_timer_primary);

        activeTimersAdapter = new ActiveTimersAdapter();
        listActiveTimers.setAdapter(activeTimersAdapter);

        wheelTimerH.setRange(0, 99);
        wheelTimerM.setRange(0, 59);
        wheelTimerS.setRange(0, 59);
        wheelTimerH.setValue(0);
        wheelTimerM.setValue(3);
        wheelTimerS.setValue(0);

        reloadTimerPresets();

        findViewById(R.id.btn_timer_add_preset).setOnClickListener(v -> showNewTimerDialog());

        btnTimerBackToList.setOnClickListener(v -> {
            focusedTimerId = -1;
            syncTimerTabUi(false);
        });

        btnTimerPrimary.setOnClickListener(v -> {
            animateButtonPress(v);
            List<TimerStopwatchService.ActiveTimer> active = TimerStopwatchService.getTimersSnapshot();
            TimerStopwatchService.ActiveTimer single = resolveFocusedTimer(active);
            if (active.isEmpty()) {
                long sec = wheelTimerH.getValue() * 3600L + wheelTimerM.getValue() * 60L + wheelTimerS.getValue();
                if (sec <= 0) return;
                TimerStopwatchService.ActiveTimer nt = TimerStopwatchService.startNewTimer(this, null, sec * 1000L);
                if (nt != null) focusedTimerId = nt.id;
                maybePromptLiveUpdatesPermission();
                syncTimerTabUi(false);
            } else if (single != null) {
                TimerStopwatchService.pauseOrResumeTimer(this, single.id);
                syncTimerTabUi(false);
            } else {
                showNewTimerDialog();
            }
        });

        btnTimerSecondary.setOnClickListener(v -> {
            animateButtonPress(v);
            List<TimerStopwatchService.ActiveTimer> active = TimerStopwatchService.getTimersSnapshot();
            TimerStopwatchService.ActiveTimer single = resolveFocusedTimer(active);
            if (single != null) {
                if (!single.paused && !single.ringing) {
                    TimerStopwatchService.addMinute(this, single.id);
                } else {
                    TimerStopwatchService.cancelTimer(this, single.id);
                    focusedTimerId = -1;
                }
                syncTimerTabUi(false);
            } else if (active.size() > 1) {
                for (TimerStopwatchService.ActiveTimer t : active) {
                    TimerStopwatchService.cancelTimer(this, t.id);
                }
                focusedTimerId = -1;
                syncTimerTabUi(false);
            }
        });
    }

    private TimerStopwatchService.ActiveTimer resolveFocusedTimer(List<TimerStopwatchService.ActiveTimer> active) {
        if (active.isEmpty()) return null;
        if (active.size() == 1) return active.get(0);
        if (focusedTimerId > 0) {
            for (TimerStopwatchService.ActiveTimer t : active) {
                if (t.id == focusedTimerId) return t;
            }
        }
        return null;
    }

    private void showNewTimerDialog() {
        float d = getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Math.round(20 * d), Math.round(14 * d), Math.round(20 * d), Math.round(8 * d));

        EditText etName = new EditText(this);
        etName.setHint(R.string.timer_name_hint);
        box.addView(etName);

        LinearLayout wheelsRow = new LinearLayout(this);
        wheelsRow.setOrientation(LinearLayout.HORIZONTAL);
        wheelsRow.setGravity(Gravity.CENTER);
        wheelsRow.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(180 * d)));

        WheelPickerView wH = new WheelPickerView(this);
        WheelPickerView wM = new WheelPickerView(this);
        WheelPickerView wS = new WheelPickerView(this);
        wH.setRange(0, 99);
        wM.setRange(0, 59);
        wS.setRange(0, 59);
        wH.setValue(0);
        wM.setValue(5);
        wS.setValue(0);

        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(Math.round(76 * d), ViewGroup.LayoutParams.MATCH_PARENT);
        TextView col1 = new TextView(this); col1.setText(":"); col1.setTextSize(28f); col1.setGravity(Gravity.CENTER);
        TextView col2 = new TextView(this); col2.setText(":"); col2.setTextSize(28f); col2.setGravity(Gravity.CENTER);
        wheelsRow.addView(wH, wp);
        wheelsRow.addView(col1, new LinearLayout.LayoutParams(Math.round(18 * d), ViewGroup.LayoutParams.WRAP_CONTENT));
        wheelsRow.addView(wM, wp);
        wheelsRow.addView(col2, new LinearLayout.LayoutParams(Math.round(18 * d), ViewGroup.LayoutParams.WRAP_CONTENT));
        wheelsRow.addView(wS, wp);
        box.addView(wheelsRow);

        new AlertDialog.Builder(this)
                .setTitle(R.string.timer_new)
                .setView(box)
                .setNegativeButton(R.string.action_cancel, null)
                .setNeutralButton(R.string.timer_to_presets, (dlg, which) -> {
                    long sec = wH.getValue() * 3600L + wM.getValue() * 60L + wS.getValue();
                    if (sec > 0) {
                        ClockDatabase.get(this).addTimerPreset(sec);
                        lastSelectedPresetSec = sec;
                        reloadTimerPresets();
                        wheelTimerH.animateToValue(wH.getValue());
                        wheelTimerM.animateToValue(wM.getValue());
                        wheelTimerS.animateToValue(wS.getValue());
                    }
                })
                .setPositiveButton(R.string.timer_launch, (dlg, which) -> {
                    long sec = wH.getValue() * 3600L + wM.getValue() * 60L + wS.getValue();
                    if (sec > 0) {
                        ClockDatabase.get(this).addTimerPreset(sec);
                        reloadTimerPresets();
                        TimerStopwatchService.ActiveTimer nt = TimerStopwatchService.startNewTimer(
                                this, etName.getText().toString(), sec * 1000L);
                        // Show list when 2+ timers running, or expand if first
                        if (TimerStopwatchService.getTimersSnapshot().size() == 1 && nt != null) {
                            focusedTimerId = nt.id;
                        } else {
                            focusedTimerId = -1;
                        }
                        maybePromptLiveUpdatesPermission();
                        syncTimerTabUi(false);
                    }
                })
                .show();
    }

    private void reloadTimerPresets() {
        timerPresetsRow.removeAllViews();
        List<Long> presets = ClockDatabase.get(this).listTimerPresetsSeconds();
        float d = getResources().getDisplayMetrics().density;
        for (Long sec : presets) {
            TextView pill = new TextView(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(40 * d));
            lp.setMargins(Math.round(6 * d), 0, Math.round(6 * d), 0);
            pill.setLayoutParams(lp);
            boolean selected = (sec == lastSelectedPresetSec);
            pill.setBackgroundResource(selected ? R.drawable.bg_btn_primary : R.drawable.bg_card_elevated);
            pill.setPadding(Math.round(18 * d), 0, Math.round(18 * d), 0);
            pill.setGravity(Gravity.CENTER);
            pill.setTextColor(selected ? Color.WHITE : Color.parseColor("#E5E7F0"));
            pill.setTextSize(14f);

            long h = sec / 3600;
            long m = (sec % 3600) / 60;
            long s = sec % 60;
            pill.setText(String.format(Locale.US, "%02d:%02d:%02d", h, m, s));

            pill.setOnClickListener(v -> {
                animateButtonPress(v);
                lastSelectedPresetSec = sec;
                reloadTimerPresets();
                wheelTimerH.animateToValue((int) Math.min(99, h));
                wheelTimerM.animateToValue((int) m);
                wheelTimerS.animateToValue((int) s);
            });
            pill.setOnLongClickListener(v -> {
                ClockDatabase.get(this).deleteTimerPresetBySeconds(sec);
                reloadTimerPresets();
                return true;
            });
            timerPresetsRow.addView(pill);
        }
    }

    private void syncTimerTabUi(boolean tickOnly) {
        List<TimerStopwatchService.ActiveTimer> active = TimerStopwatchService.getTimersSnapshot();
        long now = System.currentTimeMillis();
        TimerStopwatchService.ActiveTimer focused = resolveFocusedTimer(active);

        if (active.isEmpty()) focusedTimerId = -1;
        int mode = active.isEmpty() ? 0 : (focused != null ? 1 : 2);

        if (mode != lastRenderedTimerMode) {
            lastRenderedTimerMode = mode;
            if (mode == 0) {
                timerRunningContainer.setVisibility(View.GONE);
                timerPickerContainer.setVisibility(View.VISIBLE);
                timerPickerContainer.setAlpha(0f);
                timerPickerContainer.animate().alpha(1f).setDuration(200).start();
                btnTimerSecondary.setVisibility(View.GONE);
                btnTimerPrimary.setText(R.string.action_start);
            } else if (mode == 1) {
                timerPickerContainer.setVisibility(View.GONE);
                timerRunningContainer.setVisibility(View.VISIBLE);
                tvSingleTimerLabel.setVisibility(View.VISIBLE);
                timerRing.setVisibility(View.VISIBLE);
                listActiveTimers.setVisibility(View.GONE);
                timerRing.setAlpha(0f);
                timerRing.setScaleX(0.92f);
                timerRing.setScaleY(0.92f);
                timerRing.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).start();
                btnTimerSecondary.setVisibility(View.VISIBLE);
            } else {
                timerPickerContainer.setVisibility(View.GONE);
                timerRunningContainer.setVisibility(View.VISIBLE);
                tvSingleTimerLabel.setVisibility(View.GONE);
                btnTimerBackToList.setVisibility(View.GONE);
                timerRing.setVisibility(View.GONE);
                listActiveTimers.setVisibility(View.VISIBLE);
                btnTimerSecondary.setVisibility(View.VISIBLE);
                btnTimerSecondary.setText(R.string.timer_stop_all);
                btnTimerPrimary.setText(R.string.timer_add_another);
            }
        }

        if (mode == 1 && focused != null) {
            long rem = focused.currentRemainingMs(now);
            tvSingleTimerLabel.setText(focused.ringing
                    ? getString(R.string.timer_done_suffix, focused.label) : focused.label);
            btnTimerBackToList.setVisibility(active.size() > 1 ? View.VISIBLE : View.GONE);
            btnTimerBackToList.setText(getString(R.string.timer_all_timers_count, active.size()));
            timerRing.setProgress(focused.totalMs, rem, !focused.paused && !focused.ringing);
            if (!tickOnly || focused.ringing) {
                if (focused.ringing) {
                    btnTimerPrimary.setText(R.string.action_stop);
                    btnTimerSecondary.setText("+1:00");
                } else if (focused.paused) {
                    btnTimerPrimary.setText(R.string.action_resume);
                    btnTimerSecondary.setText(R.string.action_dismiss);
                } else {
                    btnTimerPrimary.setText(R.string.action_pause);
                    btnTimerSecondary.setText("+1:00");
                }
            }
        } else if (mode == 2) {
            int structHash = active.size();
            for (TimerStopwatchService.ActiveTimer t : active) {
                structHash = structHash * 31 + (int) t.id;
                structHash = structHash * 31 + (t.paused ? 1 : 0) + (t.ringing ? 2 : 0);
            }
            if (!tickOnly || structHash != lastTimerStructHash) {
                lastTimerStructHash = structHash;
                activeTimersAdapter.updateData(active);
            } else {
                // Smooth 30fps update in-place WITHOUT calling notifyDataSetChanged() so touch clicks NEVER cancel!
                Map<Long, TimerStopwatchService.ActiveTimer> map = new HashMap<>();
                for (TimerStopwatchService.ActiveTimer t : active) map.put(t.id, t);
                for (int i = 0; i < listActiveTimers.getChildCount(); i++) {
                    View row = listActiveTimers.getChildAt(i);
                    Object tag = row.getTag();
                    if (tag instanceof Long) {
                        TimerStopwatchService.ActiveTimer t = map.get((Long) tag);
                        if (t != null) {
                            long rem = t.currentRemainingMs(now);
                            TimerRingView ring = row.findViewById(R.id.item_timer_mini_ring);
                            TextView tvRem = row.findViewById(R.id.item_timer_remaining);
                            if (ring != null) ring.setProgress(t.totalMs, rem, !t.paused && !t.ringing);
                            if (tvRem != null) tvRem.setText(TimerStopwatchService.formatRemaining(rem));
                        }
                    }
                }
            }
        }
    }

    private class ActiveTimersAdapter extends BaseAdapter {
        private final List<TimerStopwatchService.ActiveTimer> items = new ArrayList<>();

        void updateData(List<TimerStopwatchService.ActiveTimer> list) {
            items.clear();
            items.addAll(list);
            notifyDataSetChanged();
        }

        @Override public int getCount() { return items.size(); }
        @Override public TimerStopwatchService.ActiveTimer getItem(int pos) { return items.get(pos); }
        @Override public long getItemId(int pos) { return items.get(pos).id; }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            View v = convertView != null ? convertView : LayoutInflater.from(MainActivity.this)
                    .inflate(R.layout.item_active_timer, parent, false);
            TimerStopwatchService.ActiveTimer t = getItem(pos);
            v.setTag(t.id);
            long rem = t.currentRemainingMs(System.currentTimeMillis());

            TimerRingView ring = v.findViewById(R.id.item_timer_mini_ring);
            ring.setCompact(true);
            ring.setProgress(t.totalMs, rem, !t.paused && !t.ringing);

            TextView tvLbl = v.findViewById(R.id.item_timer_label);
            tvLbl.setText(t.ringing ? getString(R.string.timer_done_suffix, t.label) : t.label);

            TextView tvRem = v.findViewById(R.id.item_timer_remaining);
            tvRem.setText(TimerStopwatchService.formatRemaining(rem));

            TextView btnPlus = v.findViewById(R.id.item_timer_plus1);
            btnPlus.setOnClickListener(c -> {
                TimerStopwatchService.addMinute(MainActivity.this, t.id);
                syncTimerTabUi(false);
            });

            TextView btnToggle = v.findViewById(R.id.item_timer_toggle);
            btnToggle.setText(t.ringing ? R.string.action_stop : (t.paused ? R.string.action_resume : R.string.action_pause));
            btnToggle.setOnClickListener(c -> {
                TimerStopwatchService.pauseOrResumeTimer(MainActivity.this, t.id);
                syncTimerTabUi(false);
            });

            v.findViewById(R.id.item_timer_cancel).setOnClickListener(c -> {
                TimerStopwatchService.cancelTimer(MainActivity.this, t.id);
                if (focusedTimerId == t.id) focusedTimerId = -1;
                syncTimerTabUi(false);
            });

            // Tap card to expand timer to full screen!
            v.setOnClickListener(c -> {
                focusedTimerId = t.id;
                syncTimerTabUi(false);
            });

            return v;
        }
    }

    // ================= PERMISSIONS & BRIDGE INFO =================

    private void requestNeededPermissions() {
        List<String> perms = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.POST_NOTIFICATIONS);
            }
            if (checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.READ_MEDIA_AUDIO);
            }
        } else {
            if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.READ_EXTERNAL_STORAGE);
            }
        }
        if (!perms.isEmpty()) {
            requestPermissions(perms.toArray(new String[0]), 701);
        }
    }

    private void showPermissionsCheckDialog() {
        AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        boolean exact = am == null || AlarmScheduler.canScheduleExact(am);
        boolean fullScreen = Build.VERSION.SDK_INT < 34 || (nm != null && nm.canUseFullScreenIntent());
        boolean overlay = Settings.canDrawOverlays(this);

        String allowPrompt = getString(R.string.perm_tap_allow);
        List<String> itemList = new ArrayList<>();
        itemList.add(getString(R.string.perm_exact_alarms, exact ? "OK" : allowPrompt));
        itemList.add(getString(R.string.perm_fullscreen, fullScreen ? "OK" : allowPrompt));
        itemList.add(getString(R.string.perm_overlay, overlay ? "OK" : allowPrompt));
        if (Build.VERSION.SDK_INT >= 36) {
            boolean promoted = canPostPromotedNotificationsCompat(nm);
            Boolean promotable = TimerStopwatchService.getLastPromotableCheck();
            String fmt = promotable != null ? getString(promotable ? R.string.perm_fmt_ok : R.string.perm_fmt_rejected) : "";
            itemList.add(getString(R.string.perm_live_updates, promoted ? "OK" : allowPrompt, fmt));
            itemList.add(getString(R.string.perm_now_bar));
        }

        new AlertDialog.Builder(this)
                .setTitle(R.string.perms_title)
                .setItems(itemList.toArray(new String[0]), (d, which) -> {
                    if (which == 0 && Build.VERSION.SDK_INT >= 31) {
                        startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                Uri.parse("package:" + getPackageName())));
                    } else if (which == 1 && Build.VERSION.SDK_INT >= 34) {
                        startActivity(new Intent("android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT",
                                Uri.parse("package:" + getPackageName())));
                    } else if (which == 2) {
                        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + getPackageName())));
                    } else if (which == 3 && Build.VERSION.SDK_INT >= 36) {
                        openPromotedNotificationsSettings();
                    } else if (which == 4 && Build.VERSION.SDK_INT >= 36) {
                        openDevLiveNotificationsSettings();
                    }
                })
                .setPositiveButton(R.string.action_close, null)
                .show();
    }

    private void openDevLiveNotificationsSettings() {
        Toast.makeText(this, R.string.perm_dev_toast, Toast.LENGTH_LONG).show();
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Throwable ignored) {}
        }
    }

    private boolean canPostPromotedNotificationsCompat(NotificationManager nm) {
        if (Build.VERSION.SDK_INT < 36 || nm == null) return true;
        try {
            Object res = NotificationManager.class.getMethod("canPostPromotedNotifications").invoke(nm);
            if (res instanceof Boolean) return (Boolean) res;
        } catch (Throwable ignored) {}
        return true;
    }

    private void openPromotedNotificationsSettings() {
        try {
            Intent it = new Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS");
            it.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(it);
        } catch (Throwable t) {
            try {
                Intent fallback = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                fallback.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
                startActivity(fallback);
            } catch (Throwable ignored) {}
        }
    }

    private void maybePromptLiveUpdatesPermission() {
        if (Build.VERSION.SDK_INT < 36 || livePromptShownThisSession) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (canPostPromotedNotificationsCompat(nm)) return;
        livePromptShownThisSession = true;
        new AlertDialog.Builder(this)
                .setTitle(R.string.live_prompt_title)
                .setMessage(R.string.live_prompt_msg)
                .setNegativeButton(R.string.live_prompt_later, null)
                .setPositiveButton(R.string.live_prompt_settings, (d, w) -> openPromotedNotificationsSettings())
                .show();
    }

    private void showBatchAddAlarmsDialog() {
        showBatchAddAlarmsDialog(openGroupId);
    }

    private void showBatchAddAlarmsDialog(long preselectedGroupId) {
        float d = getResources().getDisplayMetrics().density;
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Math.round(20 * d), Math.round(12 * d), Math.round(20 * d), Math.round(12 * d));
        sv.addView(box);

        TextView tvStart = new TextView(this);
        tvStart.setText(R.string.batch_start_from);
        tvStart.setTextSize(14f);
        box.addView(tvStart);

        LinearLayout wheelsRow = new LinearLayout(this);
        wheelsRow.setOrientation(LinearLayout.HORIZONTAL);
        wheelsRow.setGravity(Gravity.CENTER);
        wheelsRow.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(150 * d)));

        Calendar cal = Calendar.getInstance();
        WheelPickerView wH = new WheelPickerView(this);
        WheelPickerView wM = new WheelPickerView(this);
        wH.setRange(0, 23);
        wM.setRange(0, 59);
        wH.setValue(cal.get(Calendar.HOUR_OF_DAY));
        wM.setValue(cal.get(Calendar.MINUTE));
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(Math.round(86 * d), ViewGroup.LayoutParams.MATCH_PARENT);
        TextView colon = new TextView(this); colon.setText(":"); colon.setTextSize(32f); colon.setGravity(Gravity.CENTER);
        wheelsRow.addView(wH, wp);
        wheelsRow.addView(colon, new LinearLayout.LayoutParams(Math.round(22 * d), ViewGroup.LayoutParams.WRAP_CONTENT));
        wheelsRow.addView(wM, wp);
        box.addView(wheelsRow);

        View sleepPanel = SleepCycleHelper.createPanel(this, wH, wM, 5, null);
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spLp.topMargin = Math.round(4 * d);
        spLp.bottomMargin = Math.round(10 * d);
        sleepPanel.setLayoutParams(spLp);
        box.addView(sleepPanel);

        LinearLayout countRow = new LinearLayout(this);
        countRow.setOrientation(LinearLayout.HORIZONTAL);
        countRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView lblCount = new TextView(this); lblCount.setText(R.string.batch_count); lblCount.setTextSize(14f);
        lblCount.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        EditText etCount = new EditText(this);
        etCount.setInputType(InputType.TYPE_CLASS_NUMBER);
        etCount.setText("10");
        etCount.setGravity(Gravity.CENTER);
        etCount.setLayoutParams(new LinearLayout.LayoutParams(Math.round(80 * d), ViewGroup.LayoutParams.WRAP_CONTENT));
        countRow.addView(lblCount);
        countRow.addView(etCount);
        box.addView(countRow);

        LinearLayout intRow = new LinearLayout(this);
        intRow.setOrientation(LinearLayout.HORIZONTAL);
        intRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView lblInt = new TextView(this); lblInt.setText(R.string.batch_interval); lblInt.setTextSize(14f);
        lblInt.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        EditText etInterval = new EditText(this);
        etInterval.setInputType(InputType.TYPE_CLASS_NUMBER);
        etInterval.setText("1");
        etInterval.setGravity(Gravity.CENTER);
        etInterval.setLayoutParams(new LinearLayout.LayoutParams(Math.round(80 * d), ViewGroup.LayoutParams.WRAP_CONTENT));
        intRow.addView(lblInt);
        intRow.addView(etInterval);
        box.addView(intRow);

        LinearLayout quickIntRow = new LinearLayout(this);
        quickIntRow.setOrientation(LinearLayout.HORIZONTAL);
        quickIntRow.setPadding(0, Math.round(4 * d), 0, Math.round(8 * d));
        for (int min : new int[]{1, 2, 5, 10, 15, 30}) {
            TextView chip = new TextView(this);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, Math.round(32 * d), 1f);
            clp.setMargins(Math.round(2 * d), 0, Math.round(2 * d), 0);
            chip.setLayoutParams(clp);
            chip.setBackgroundResource(R.drawable.bg_btn_tonal);
            chip.setGravity(Gravity.CENTER);
            chip.setText(getString(R.string.chip_plus_min, min));
            chip.setTextSize(12f);
            chip.setTextColor(Color.WHITE);
            chip.setOnClickListener(v -> etInterval.setText(String.valueOf(min)));
            quickIntRow.addView(chip);
        }
        box.addView(quickIntRow);

        EditText etLabel = new EditText(this);
        etLabel.setHint(R.string.batch_label_hint);
        box.addView(etLabel);

        ClockDatabase db = ClockDatabase.get(this);
        List<AlarmGroup> groups = db.listGroups();
        List<String> gNames = new ArrayList<>();
        gNames.add(getString(R.string.batch_group_auto));
        for (AlarmGroup g : groups) gNames.add(g.name);
        gNames.add(getString(R.string.group_none));

        LinearLayout grpRow = new LinearLayout(this);
        grpRow.setOrientation(LinearLayout.HORIZONTAL);
        grpRow.setGravity(Gravity.CENTER_VERTICAL);
        grpRow.setPadding(0, Math.round(8 * d), 0, Math.round(4 * d));
        TextView lblGrp = new TextView(this);
        lblGrp.setText(R.string.batch_group_label);
        lblGrp.setTextSize(14f);
        lblGrp.setTextColor(Color.parseColor("#99A0B0"));
        lblGrp.setLayoutParams(new LinearLayout.LayoutParams(Math.round(88 * d), ViewGroup.LayoutParams.WRAP_CONTENT));
        Spinner spGroup = new Spinner(this);
        spGroup.setAdapter(makeDarkSpinnerAdapter(gNames));
        if (preselectedGroupId > 0) {
            for (int i = 0; i < groups.size(); i++) {
                if (groups.get(i).id == preselectedGroupId) {
                    spGroup.setSelection(i + 1);
                    break;
                }
            }
        } else {
            spGroup.setSelection(0);
        }
        spGroup.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        grpRow.addView(lblGrp);
        grpRow.addView(spGroup);
        box.addView(grpRow);

        List<String> modes = java.util.Arrays.asList(
                getString(R.string.batch_sound_default),
                getString(R.string.batch_sound_simp),
                getString(R.string.batch_sound_folder)
        );
        LinearLayout sndRow = new LinearLayout(this);
        sndRow.setOrientation(LinearLayout.HORIZONTAL);
        sndRow.setGravity(Gravity.CENTER_VERTICAL);
        sndRow.setPadding(0, Math.round(4 * d), 0, Math.round(8 * d));
        TextView lblSnd = new TextView(this);
        lblSnd.setText(R.string.batch_sound_label);
        lblSnd.setTextSize(14f);
        lblSnd.setTextColor(Color.parseColor("#99A0B0"));
        lblSnd.setLayoutParams(new LinearLayout.LayoutParams(Math.round(88 * d), ViewGroup.LayoutParams.WRAP_CONTENT));
        Spinner spSound = new Spinner(this);
        spSound.setAdapter(makeDarkSpinnerAdapter(modes));
        spSound.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sndRow.addView(lblSnd);
        sndRow.addView(spSound);
        box.addView(sndRow);

        new AlertDialog.Builder(this)
                .setTitle(R.string.batch_title)
                .setView(sv)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_create, (dlg, which) -> {
                    int count = 10;
                    int step = 1;
                    try { count = Math.max(1, Math.min(1000, Integer.parseInt(etCount.getText().toString().trim()))); } catch (Exception ignored) {}
                    try { step = Math.max(1, Math.min(720, Integer.parseInt(etInterval.getText().toString().trim()))); } catch (Exception ignored) {}

                    int startTotalMin = wH.getValue() * 60 + wM.getValue();
                    String lbl = etLabel.getText().toString().trim();

                    long gid = -1;
                    int gPos = spGroup.getSelectedItemPosition();
                    if (gPos == 0) {
                        String autoName = getString(R.string.batch_auto_group_name, startTotalMin / 60, startTotalMin % 60);
                        String gName = lbl.isEmpty() ? autoName : lbl;
                        gid = db.createGroup(gName);
                    } else if (gPos >= 1 && gPos <= groups.size()) {
                        gid = groups.get(gPos - 1).id;
                    }

                    int sPos = spSound.getSelectedItemPosition();
                    List<Alarm> batch = new ArrayList<>(count);
                    for (int i = 0; i < count; i++) {
                        int mTotal = (startTotalMin + i * step) % (24 * 60);
                        Alarm a = new Alarm();
                        a.hour = mTotal / 60;
                        a.minute = mTotal % 60;
                        a.label = lbl;
                        a.enabled = true;
                        a.groupId = gid;
                        if (sPos == 1) {
                            a.soundMode = "simpmusic_genre";
                            a.musicGenre = "hiphop";
                            a.soundTitle = GenreMusicCatalog.getGenre("hiphop").getDisplayName(this);
                        } else if (sPos == 2) {
                            a.soundMode = "local_random";
                            a.soundTitle = getString(R.string.sound_local_folder_short);
                        }
                        batch.add(a);
                    }
                    db.insertAlarmsBatch(batch);
                    AlarmScheduler.rescheduleAll(this);
                    reloadAlarms();
                    Toast.makeText(this, getString(R.string.batch_added_toast, count), Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private ArrayAdapter<String> makeDarkSpinnerAdapter(List<String> items) {
        float d = getResources().getDisplayMetrics().density;
        return new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView tv = (TextView) super.getView(position, convertView, parent);
                tv.setTextColor(Color.parseColor("#F5F6FA"));
                tv.setTextSize(14f);
                tv.setPadding(Math.round(8 * d), Math.round(10 * d), Math.round(8 * d), Math.round(10 * d));
                return tv;
            }

            @Override
            public View getDropDownView(int position, View convertView, ViewGroup parent) {
                TextView tv = (TextView) super.getDropDownView(position, convertView, parent);
                tv.setTextColor(Color.parseColor("#F5F6FA"));
                tv.setBackgroundColor(Color.parseColor("#252730"));
                tv.setTextSize(15f);
                tv.setPadding(Math.round(16 * d), Math.round(14 * d), Math.round(16 * d), Math.round(14 * d));
                return tv;
            }
        };
    }

    private void showWidgetAppearanceDialog() {
        float d = getResources().getDisplayMetrics().density;
        SharedPreferences sp = getSharedPreferences(WidgetUpdater.PREFS, MODE_PRIVATE);
        boolean curLight = "light".equals(sp.getString("default_theme", "dark"));
        int curAlpha = sp.getInt("default_alpha", 0);
        boolean curDate = sp.getBoolean("default_show_date", false);
        boolean curAlarm = sp.getBoolean("default_show_alarm", false);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Math.round(22 * d), Math.round(16 * d), Math.round(22 * d), Math.round(12 * d));

        TextView tvAlpha = new TextView(this);
        tvAlpha.setText(getString(R.string.widget_opacity_pct, curAlpha));
        tvAlpha.setTextSize(14f);
        box.addView(tvAlpha);

        SeekBar sb = new SeekBar(this);
        sb.setMax(100);
        sb.setProgress(curAlpha);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean u) {
                tvAlpha.setText(getString(R.string.widget_opacity_pct, p));
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        box.addView(sb);

        RadioGroup rg = new RadioGroup(this);
        rg.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton rbDark = new RadioButton(this); rbDark.setText(R.string.widget_theme_dark);
        RadioButton rbLight = new RadioButton(this); rbLight.setText(R.string.widget_theme_light);
        rg.addView(rbDark); rg.addView(rbLight);
        if (curLight) rbLight.setChecked(true); else rbDark.setChecked(true);
        box.addView(rg);

        CheckBox cbDate = new CheckBox(this);
        cbDate.setText(R.string.widget_show_date_widget);
        cbDate.setChecked(curDate);
        box.addView(cbDate);

        CheckBox cbAlarm = new CheckBox(this);
        cbAlarm.setText(R.string.widget_show_next_alarm);
        cbAlarm.setChecked(curAlarm);
        box.addView(cbAlarm);

        new AlertDialog.Builder(this)
                .setTitle(R.string.widget_appearance_dialog_title)
                .setView(box)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.widget_apply_all, (dlg, w) -> {
                    WidgetUpdater.applyGlobalDefaultsToAll(
                            this, rbLight.isChecked(), sb.getProgress(), cbDate.isChecked(), cbAlarm.isChecked());
                    Toast.makeText(this, R.string.widget_updated_toast, Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private void showBridgeInfoDialog() {
        int total = ClockDatabase.get(this).listAlarms().size();
        int groups = ClockDatabase.get(this).listGroups().size();
        new AlertDialog.Builder(this)
                .setTitle(R.string.bridge_info_title)
                .setMessage(getString(R.string.bridge_info_msg, getPackageName(), total, groups))
                .setPositiveButton(R.string.action_ok, null)
                .show();
    }
}
