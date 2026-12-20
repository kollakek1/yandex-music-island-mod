package com.kolla.ymisland;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Настройки мода для вкладки «Download list» (vivomusicmix_local_list) в OriginPlayer.
 *
 * <p>Хранятся в SharedPreferences основного процесса приложения (Media3LibraryService и
 * SettingsActivity/AboutActivity работают в одном процессе). Если включён режим «Моя волна»,
 * список показывает один трек «Моя волна», запускающий волну; иначе — треки выбранного
 * плейлиста (если он выбран); иначе список пуст.</p>
 */
public final class IslandSettings {
    private static final String PREFS = "ym_island_mod_settings";
    private static final String KEY_WAVE_ENABLED = "download_list_wave_enabled";
    private static final String KEY_PLAYLIST = "download_list_playlist";
    private static final String KEY_PLAYLIST_TITLE = "download_list_playlist_title";

    private IslandSettings() {
    }

    private static SharedPreferences prefs() {
        try {
            Context ctx = IslandPatch.getAppContext();
            if (ctx == null) return null;
            return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Включён ли показ трека «Моя волна» в Download list. */
    public static boolean isWaveEnabled() {
        SharedPreferences p = prefs();
        if (p == null) return false;
        try {
            return p.getBoolean(KEY_WAVE_ENABLED, false);
        } catch (Throwable t) {
            return false;
        }
    }

    public static void setWaveEnabled(boolean enabled) {
        SharedPreferences p = prefs();
        if (p == null) return;
        try {
            p.edit().putBoolean(KEY_WAVE_ENABLED, enabled).apply();
        } catch (Throwable ignored) {
        }
    }

    /** Выбранный плейлист в формате "owner:kind" или "" если не выбран. */
    public static String getPlaylistRef() {
        SharedPreferences p = prefs();
        if (p == null) return "";
        try {
            String s = p.getString(KEY_PLAYLIST, "");
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    /** Название выбранного плейлиста (для UI настроек) или "". */
    public static String getPlaylistTitle() {
        SharedPreferences p = prefs();
        if (p == null) return "";
        try {
            String s = p.getString(KEY_PLAYLIST_TITLE, "");
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    /** Сохранить выбранный плейлист; пустые owner/kind очищают выбор. */
    public static void setPlaylist(String owner, String kind, String title) {
        SharedPreferences p = prefs();
        if (p == null) return;
        try {
            boolean empty = owner == null || kind == null || owner.isEmpty() || kind.isEmpty();
            String ref = empty ? "" : owner + ":" + kind;
            p.edit()
                    .putString(KEY_PLAYLIST, ref)
                    .putString(KEY_PLAYLIST_TITLE, empty || title == null ? "" : title)
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    public static void clearPlaylist() {
        setPlaylist("", "", "");
    }
}
