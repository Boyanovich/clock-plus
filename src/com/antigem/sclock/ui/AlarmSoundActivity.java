package com.antigem.sclock.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.widget.EditText;
import android.widget.RadioButton;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.antigem.sclock.LocaleHelper;
import com.antigem.sclock.R;
import com.antigem.sclock.alarm.GenreMusicCatalog;

import java.util.List;
import java.util.concurrent.Executors;

public class AlarmSoundActivity extends Activity {
    private static final int REQ_RINGTONE = 201;
    private static final int REQ_AUDIO_FILE = 202;
    private static final int REQ_MUSIC_FOLDER = 203;

    private boolean soundEnabled;
    private String soundMode;
    private String soundUri;
    private String soundTitle;
    private String musicGenre;
    private boolean ttsAnnounce;
    private int volume;
    private boolean gradualVolume;

    private RadioButton rbSimp, rbLocal, rbRing;
    private TextView tvSimpSub, tvLocalSub, tvRingSub, tvVolPct;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_alarm_sound);

        Intent in = getIntent();
        soundEnabled = in.getBooleanExtra("sound_enabled", true);
        soundMode = in.getStringExtra("sound_mode");
        if (soundMode == null) soundMode = "ringtone";
        soundUri = in.getStringExtra("sound_uri");
        if (soundUri == null) soundUri = "";
        soundTitle = in.getStringExtra("sound_title");
        if (soundTitle == null) soundTitle = "Homecoming";
        musicGenre = in.getStringExtra("music_genre");
        if (musicGenre == null) musicGenre = "hiphop";
        ttsAnnounce = in.getBooleanExtra("tts_announce", false);
        volume = in.getIntExtra("volume", 80);
        gradualVolume = in.getBooleanExtra("gradual_volume", true);

        Switch swMaster = findViewById(R.id.sw_sound_master);
        Switch swTts = findViewById(R.id.sw_sound_tts);
        Switch swGradual = findViewById(R.id.sw_gradual_volume);
        SeekBar sbVol = findViewById(R.id.sb_sound_volume);

        rbSimp = findViewById(R.id.rb_simpmusic);
        rbLocal = findViewById(R.id.rb_local_random);
        rbRing = findViewById(R.id.rb_ringtone);
        tvSimpSub = findViewById(R.id.tv_simpmusic_sub);
        tvLocalSub = findViewById(R.id.tv_local_random_sub);
        tvRingSub = findViewById(R.id.tv_ringtone_sub);
        tvVolPct = findViewById(R.id.tv_sound_volume_pct);

        swMaster.setChecked(soundEnabled);
        swMaster.setOnCheckedChangeListener((b, c) -> soundEnabled = c);

        swTts.setChecked(ttsAnnounce);
        swTts.setOnCheckedChangeListener((b, c) -> ttsAnnounce = c);

        swGradual.setChecked(gradualVolume);
        swGradual.setOnCheckedChangeListener((b, c) -> gradualVolume = c);

        sbVol.setProgress(volume);
        tvVolPct.setText(volume + "%");
        sbVol.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int p, boolean fromUser) {
                volume = Math.max(5, p);
                tvVolPct.setText(volume + "%");
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        findViewById(R.id.opt_local_genre).setOnClickListener(v -> {
            soundMode = "local_random";
            updateUi();
        });

        findViewById(R.id.btn_pick_music_folder).setOnClickListener(v -> {
            soundMode = "local_random";
            updateUi();
            Intent tree = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            tree.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(tree, REQ_MUSIC_FOLDER);
        });

        findViewById(R.id.opt_simpmusic_genre).setOnClickListener(v -> {
            soundMode = "simpmusic_genre";
            updateUi();
            showGenrePicker();
        });

        findViewById(R.id.btn_test_simpmusic).setOnClickListener(v -> {
            final String q = (soundUri != null && soundUri.startsWith("http")) ? soundUri : musicGenre;
            if (q != null && q.startsWith("custom:") && !GenreMusicCatalog.hasCachedTracks(this, q)) {
                Toast.makeText(this, R.string.sound_fetching_artist, Toast.LENGTH_SHORT).show();
                Executors.newSingleThreadExecutor().execute(() -> {
                    String url = GenreMusicCatalog.pickDynamicOrStaticUrl(this, q);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        boolean ok = GenreMusicCatalog.launchSimpMusic(this, url);
                        if (!ok) Toast.makeText(this, R.string.sound_simp_open_err, Toast.LENGTH_SHORT).show();
                    });
                });
            } else {
                String url = GenreMusicCatalog.pickInstantUrl(this, q);
                boolean ok = GenreMusicCatalog.launchSimpMusic(this, url);
                if (!ok) Toast.makeText(this, R.string.sound_simp_open_err, Toast.LENGTH_SHORT).show();
            }
        });

        findViewById(R.id.opt_ringtone).setOnClickListener(v -> {
            soundMode = "ringtone";
            updateUi();
            openRingtonePicker();
        });

        findViewById(R.id.btn_pick_audio_file).setOnClickListener(v -> {
            soundMode = "custom_audio";
            updateUi();
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            pick.setType("audio/*");
            startActivityForResult(pick, REQ_AUDIO_FILE);
        });

        findViewById(R.id.btn_sound_back).setOnClickListener(v -> finishWithResult());
        updateUi();
    }

    private void showGenrePicker() {
        List<GenreMusicCatalog.GenreInfo> genres = GenreMusicCatalog.allGenres();
        String[] names = new String[genres.size() + 2];
        for (int i = 0; i < genres.size(); i++) names[i] = genres.get(i).getDisplayName(this);
        names[genres.size()] = getString(R.string.sound_custom_artists_opt);
        names[genres.size() + 1] = getString(R.string.sound_custom_url_opt);

        new AlertDialog.Builder(this)
                .setTitle(R.string.sound_genre_picker_title)
                .setItems(names, (d, which) -> {
                    if (which < genres.size()) {
                        musicGenre = genres.get(which).id;
                        soundUri = "";
                        soundTitle = genres.get(which).getDisplayName(this);
                        GenreMusicCatalog.refreshGenreCacheAsync(this, musicGenre, true);
                    } else if (which == genres.size()) {
                        EditText et = new EditText(this);
                        et.setHint("Playboi Carti, Young Thug, Yeat, Future");
                        if (musicGenre != null && musicGenre.startsWith("custom:")) {
                            et.setText(musicGenre.substring("custom:".length()));
                        } else {
                            et.setText("Playboi Carti, Young Thug, Yeat, Future");
                        }
                        et.setPadding(48, 32, 48, 24);
                        new AlertDialog.Builder(this)
                                .setTitle(R.string.sound_custom_artists_dialog_title)
                                .setView(et)
                                .setPositiveButton(R.string.action_ok, (d2, w2) -> {
                                    String txt = et.getText().toString().trim();
                                    if (!txt.isEmpty()) {
                                        musicGenre = "custom:" + txt;
                                        soundUri = "";
                                        soundTitle = getString(R.string.genre_custom_prefix, txt);
                                        GenreMusicCatalog.refreshGenreCacheAsync(this, musicGenre, true);
                                        updateUi();
                                    }
                                })
                                .setNegativeButton(R.string.action_cancel, null)
                                .show();
                    } else {
                        EditText et = new EditText(this);
                        et.setHint("https://music.youtube.com/watch?v=...");
                        if (soundUri != null && soundUri.startsWith("http")) et.setText(soundUri);
                        et.setPadding(48, 32, 48, 24);
                        new AlertDialog.Builder(this)
                                .setTitle(R.string.sound_custom_url_dialog_title)
                                .setView(et)
                                .setPositiveButton(R.string.action_ok, (d2, w2) -> {
                                    soundUri = et.getText().toString().trim();
                                    soundTitle = getString(R.string.sound_custom_url_label);
                                    updateUi();
                                })
                                .setNegativeButton(R.string.action_cancel, null)
                                .show();
                    }
                    updateUi();
                })
                .show();
    }

    private void openRingtonePicker() {
        Intent it = new Intent(RingtoneManager.ACTION_RINGTONE_PICKER);
        it.putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM);
        it.putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, getString(R.string.sound_ringtone_picker_title));
        it.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false);
        it.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true);
        if (soundUri != null && !soundUri.isEmpty() && !soundUri.startsWith("http") && !soundUri.contains("tree/")) {
            it.putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(soundUri));
        }
        startActivityForResult(it, REQ_RINGTONE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode == REQ_RINGTONE) {
            Uri uri = data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI);
            if (uri != null) {
                soundMode = "ringtone";
                soundUri = uri.toString();
                Ringtone r = RingtoneManager.getRingtone(this, uri);
                soundTitle = r != null ? r.getTitle(this) : getString(R.string.sound_ringtone_default_name);
                updateUi();
            }
        } else if (requestCode == REQ_AUDIO_FILE) {
            Uri uri = data.getData();
            if (uri != null) {
                try {
                    getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) {}
                soundMode = "custom_audio";
                soundUri = uri.toString();
                soundTitle = queryFileName(uri);
                updateUi();
            }
        } else if (requestCode == REQ_MUSIC_FOLDER) {
            Uri tree = data.getData();
            if (tree != null) {
                try {
                    getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) {}
                soundMode = "local_random";
                soundUri = tree.toString();
                String docId = DocumentsContract.getTreeDocumentId(tree);
                String folderName = docId.contains(":") ? docId.substring(docId.indexOf(':') + 1) : docId;
                soundTitle = folderName;
                updateUi();
            }
        }
    }

    private String queryFileName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {}
        return getString(R.string.sound_audio_file_default);
    }

    private void updateUi() {
        rbSimp.setChecked("simpmusic_genre".equals(soundMode));
        rbLocal.setChecked("local_random".equals(soundMode));
        rbRing.setChecked("ringtone".equals(soundMode) || "custom_audio".equals(soundMode));

        String simpLabel = (soundUri != null && soundUri.startsWith("http"))
                ? getString(R.string.sound_custom_url_label)
                : GenreMusicCatalog.getGenre(musicGenre).getDisplayName(this);
        tvSimpSub.setText(simpLabel);

        if ("local_random".equals(soundMode) && soundUri != null && soundUri.startsWith("content://")
                && soundTitle != null && !soundTitle.isEmpty()) {
            tvLocalSub.setText(getString(R.string.sound_local_sub_folder, soundTitle));
        } else {
            tvLocalSub.setText(R.string.sound_local_sub_music);
        }

        if ("ringtone".equals(soundMode) || "custom_audio".equals(soundMode)) {
            tvRingSub.setText(soundTitle != null && !soundTitle.isEmpty() ? soundTitle : "Homecoming");
        } else {
            tvRingSub.setText(R.string.sound_ringtone_sub_default);
        }
    }

    private void finishWithResult() {
        Intent out = new Intent();
        out.putExtra("sound_enabled", soundEnabled);
        out.putExtra("sound_mode", soundMode);
        out.putExtra("sound_uri", soundUri);
        out.putExtra("sound_title", soundTitle);
        out.putExtra("music_genre", musicGenre);
        out.putExtra("tts_announce", ttsAnnounce);
        out.putExtra("volume", volume);
        out.putExtra("gradual_volume", gradualVolume);
        setResult(RESULT_OK, out);
        finish();
    }

    @Override
    public void onBackPressed() {
        finishWithResult();
    }
}
