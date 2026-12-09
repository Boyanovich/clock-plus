package com.antigem.sclock.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.widget.EditText;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Switch;

import com.antigem.sclock.LocaleHelper;
import com.antigem.sclock.R;

public class SnoozeSettingsActivity extends Activity {
    private boolean snoozeEnabled;
    private int snoozeInterval;
    private int snoozeCount;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_snooze_settings);

        snoozeEnabled = getIntent().getBooleanExtra("snooze_enabled", true);
        snoozeInterval = getIntent().getIntExtra("snooze_interval", 5);
        snoozeCount = getIntent().getIntExtra("snooze_count", 3);

        Switch sw = findViewById(R.id.sw_snooze_master);
        sw.setChecked(snoozeEnabled);
        sw.setOnCheckedChangeListener((b, c) -> snoozeEnabled = c);

        RadioGroup rgInt = findViewById(R.id.rg_snooze_interval);
        RadioButton rbCustom = findViewById(R.id.rb_int_custom);
        if (snoozeInterval == 5) rgInt.check(R.id.rb_int_5);
        else if (snoozeInterval == 10) rgInt.check(R.id.rb_int_10);
        else if (snoozeInterval == 15) rgInt.check(R.id.rb_int_15);
        else if (snoozeInterval == 30) rgInt.check(R.id.rb_int_30);
        else {
            rgInt.check(R.id.rb_int_custom);
            rbCustom.setText(getString(R.string.snooze_custom_val, snoozeInterval));
        }

        rgInt.setOnCheckedChangeListener((g, id) -> {
            if (id == R.id.rb_int_5) snoozeInterval = 5;
            else if (id == R.id.rb_int_10) snoozeInterval = 10;
            else if (id == R.id.rb_int_15) snoozeInterval = 15;
            else if (id == R.id.rb_int_30) snoozeInterval = 30;
            else if (id == R.id.rb_int_custom) {
                EditText et = new EditText(this);
                et.setInputType(InputType.TYPE_CLASS_NUMBER);
                et.setText(String.valueOf(snoozeInterval));
                new AlertDialog.Builder(this)
                        .setTitle(R.string.snooze_custom_dialog_title)
                        .setView(et)
                        .setPositiveButton(R.string.action_ok, (d, w) -> {
                            try {
                                int v = Integer.parseInt(et.getText().toString().trim());
                                snoozeInterval = Math.max(1, Math.min(120, v));
                                rbCustom.setText(getString(R.string.snooze_custom_val, snoozeInterval));
                            } catch (Exception ignored) {}
                        })
                        .setNegativeButton(R.string.action_cancel, null)
                        .show();
            }
        });

        RadioGroup rgRep = findViewById(R.id.rg_snooze_repeat);
        if (snoozeCount == 3) rgRep.check(R.id.rb_rep_3);
        else if (snoozeCount == 5) rgRep.check(R.id.rb_rep_5);
        else rgRep.check(R.id.rb_rep_inf);

        rgRep.setOnCheckedChangeListener((g, id) -> {
            if (id == R.id.rb_rep_3) snoozeCount = 3;
            else if (id == R.id.rb_rep_5) snoozeCount = 5;
            else snoozeCount = -1;
        });

        findViewById(R.id.btn_snooze_back).setOnClickListener(v -> finishWithResult());
    }

    private void finishWithResult() {
        Intent out = new Intent();
        out.putExtra("snooze_enabled", snoozeEnabled);
        out.putExtra("snooze_interval", snoozeInterval);
        out.putExtra("snooze_count", snoozeCount);
        setResult(RESULT_OK, out);
        finish();
    }

    @Override
    public void onBackPressed() {
        finishWithResult();
    }
}
