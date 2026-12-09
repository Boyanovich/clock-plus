package com.antigem.sclock.widget;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.widget.ImageView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import com.antigem.sclock.LocaleHelper;
import com.antigem.sclock.R;

public class WidgetConfigActivity extends Activity {
    private int widgetId = AppWidgetManager.INVALID_APPWIDGET_ID;
    private ImageView previewBg;
    private TextView previewTime;
    private RadioButton rbLight;
    private SeekBar sbAlpha;
    private TextView tvAlpha;
    private Switch swDate;
    private Switch swAlarm;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setResult(RESULT_CANCELED);
        setContentView(R.layout.activity_widget_config);

        Bundle extras = getIntent().getExtras();
        if (extras != null) {
            widgetId = extras.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        }
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish();
            return;
        }

        previewBg = findViewById(R.id.preview_bg_img);
        previewTime = findViewById(R.id.preview_time);
        RadioGroup rgTheme = findViewById(R.id.rg_widget_theme);
        rbLight = findViewById(R.id.rb_w_light);
        sbAlpha = findViewById(R.id.sb_widget_alpha);
        tvAlpha = findViewById(R.id.tv_widget_alpha);
        swDate = findViewById(R.id.sw_widget_show_date);
        swAlarm = findViewById(R.id.sw_widget_show_alarm);

        SharedPreferences sp = getSharedPreferences(WidgetUpdater.PREFS, MODE_PRIVATE);
        boolean isLight = "light".equals(sp.getString("theme_" + widgetId, sp.getString("default_theme", "dark")));
        int alpha = sp.getInt("alpha_" + widgetId, sp.getInt("default_alpha", 0));
        rbLight.setChecked(isLight);
        sbAlpha.setProgress(alpha);
        swDate.setChecked(sp.getBoolean("show_date_" + widgetId, sp.getBoolean("default_show_date", false)));
        swAlarm.setChecked(sp.getBoolean("show_alarm_" + widgetId, sp.getBoolean("default_show_alarm", false)));

        refreshPreview();

        rgTheme.setOnCheckedChangeListener((g, id) -> refreshPreview());
        sbAlpha.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) { refreshPreview(); }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        findViewById(R.id.btn_widget_save).setOnClickListener(v -> {
            sp.edit()
                    .putString("theme_" + widgetId, rbLight.isChecked() ? "light" : "dark")
                    .putInt("alpha_" + widgetId, sbAlpha.getProgress())
                    .putBoolean("show_date_" + widgetId, swDate.isChecked())
                    .putBoolean("show_alarm_" + widgetId, swAlarm.isChecked())
                    .apply();

            WidgetUpdater.updateAll(this);

            Intent result = new Intent();
            result.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
            setResult(RESULT_OK, result);
            finish();
        });
    }

    private void refreshPreview() {
        boolean light = rbLight.isChecked();
        int alpha = sbAlpha.getProgress();
        tvAlpha.setText(alpha + "%");
        previewBg.setImageBitmap(WidgetUpdater.renderPillBackground(light, alpha, 440, 180));
        previewTime.setTextColor(light ? Color.parseColor("#181A20") : Color.WHITE);
    }
}
