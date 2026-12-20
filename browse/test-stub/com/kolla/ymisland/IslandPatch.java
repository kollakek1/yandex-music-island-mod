package com.kolla.ymisland;

import android.content.Context;

/**
 * ТЕСТОВАЯ ЗАГЛУШКА (в итоговый dex НЕ включается!).
 *
 * Повторяет публичные геттеры реального IslandPatch из work/direct-mod/helper/src,
 * чтобы в JVM-тестах можно было проверить рефлексию IslandBrowse → IslandPatch.
 */
public final class IslandPatch {
    private IslandPatch() {}

    public static String token = "";
    public static Context context = null;
    public static Object session = null;
    public static String uid = "";
    public static String currentMediaId = "";

    public static String getToken() { return token == null ? "" : token; }
    public static String getUid() { return uid == null ? "" : uid; }
    public static Context getAppContext() { return context; }
    public static Object getSessionWrapper() { return session; }
    public static String getCurrentMediaId() { return currentMediaId == null ? "" : currentMediaId; }
}
