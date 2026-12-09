package com.antigem.sclock;

import android.app.LocaleManager;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;
import android.os.LocaleList;

import java.util.Locale;

public final class LocaleHelper {
    private static final String PREFS = "sclock_prefs";
    private static final String KEY_LANG = "app_lang";

    public static final String[] LANG_CODES = {"", "en", "ru", "it", "es", "de", "fr", "uk"};
    public static final String[] NATIVE_NAMES = {
            "", "English", "Русский", "Italiano", "Español", "Deutsch", "Français", "Українська"
    };

    private LocaleHelper() {}

    public static String getSavedLanguage(Context ctx) {
        if (ctx == null) return "";
        String v = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LANG, "");
        return v != null ? v.trim() : "";
    }

    public static Context wrap(Context base) {
        if (base == null) return null;
        String lang = getSavedLanguage(base);
        if (lang.isEmpty()) return base;
        Locale loc = Locale.forLanguageTag(lang);
        Configuration cfg = new Configuration(base.getResources().getConfiguration());
        cfg.setLocale(loc);
        cfg.setLocales(new LocaleList(loc));
        return base.createConfigurationContext(cfg);
    }

    public static Locale getEffectiveLocale(Context ctx) {
        if (ctx == null) return Locale.getDefault();
        String saved = getSavedLanguage(ctx);
        if (!saved.isEmpty()) {
            return Locale.forLanguageTag(saved);
        }
        LocaleList locales = ctx.getResources().getConfiguration().getLocales();
        return !locales.isEmpty() ? locales.get(0) : Locale.getDefault();
    }

    public static void setLanguage(Context ctx, String langTag) {
        if (ctx == null) return;
        String clean = langTag != null ? langTag.trim() : "";
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LANG, clean)
                .apply();
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                LocaleManager lm = ctx.getSystemService(LocaleManager.class);
                if (lm != null) {
                    lm.setApplicationLocales(clean.isEmpty()
                            ? LocaleList.getEmptyLocaleList()
                            : LocaleList.forLanguageTags(clean));
                }
            } catch (Throwable ignored) {}
        }
    }

    public static String[] getDisplayLabels(Context ctx) {
        String[] labels = new String[LANG_CODES.length];
        labels[0] = ctx.getString(R.string.lang_system);
        for (int i = 1; i < LANG_CODES.length; i++) {
            labels[i] = NATIVE_NAMES[i];
        }
        return labels;
    }
}
