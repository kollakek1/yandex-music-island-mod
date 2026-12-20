package com.egorcek.ymmod;

import android.content.Context;
import android.content.SharedPreferences;

/** Настройки мода. Пишутся в SharedPreferences приложения, в которое встроен модуль. */
public final class Config {
    public static final String PLUS = "plus_unlock";
    public static final String NO_ADS = "no_ads";
    public static final String BEST_QUALITY = "best_quality";
    public static final String AUTO_QUALITY = "auto_quality";

    private static volatile SharedPreferences sp;

    private Config() {
    }

    public static void init(Context ctx) {
        if (ctx == null || sp != null) return;
        try {
            sp = ctx.getSharedPreferences("ymmod", Context.MODE_PRIVATE);
        } catch (Throwable t) {
            Log.e("config init", t);
        }
    }

    private static SharedPreferences prefs() {
        return sp;
    }

    public static boolean get(String key, boolean def) {
        SharedPreferences p = prefs();
        if (p == null) return def;
        try {
            return p.getBoolean(key, def);
        } catch (Throwable t) {
            return def;
        }
    }

    public static void set(String key, boolean value) {
        SharedPreferences p = prefs();
        if (p == null) return;
        p.edit().putBoolean(key, value).apply();
    }

    public static String getStr(String key, String def) {
        SharedPreferences p = prefs();
        if (p == null) return def;
        return p.getString(key, def);
    }

    public static void setStr(String key, String value) {
        SharedPreferences p = prefs();
        if (p == null) return;
        p.edit().putString(key, value).apply();
    }

    // Токен перехватывается из заголовка Authorization любого запроса приложения.
    public static volatile String token;
}
