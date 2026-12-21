package com.kolla.ymisland;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * IslandDownloads — реально скачанные треки Яндекс Музыки для вкладки Download list
 * (vivomusicmix_local_list) в OriginPlayer.
 *
 * <p>Источник — локальная база приложения (Room, файл {@code ymusic.sqlite_<account>}):
 * таблица {@code tracks_cache_mirror} с {@code is_permanent = 1} (ручные загрузки; {@code 0} —
 * авто-кэш/временные). Метаданные (название, исполнитель, альбом, длительность, обложка, лайк)
 * читаются из тех же локальных таблиц {@code track_view}/{@code track}/{@code artist_track}/
 * {@code album_track}/{@code album}/{@code playlist_track}. Сеть не используется, поэтому список
 * работает и в офлайне.</p>
 *
 * <p>Класс компилируется только против android.jar (Java 8), без AndroidX/Kotlin. Все ошибки
 * чтения БД/запуска глотаются и логируются с тегом {@code YandexIslandDownloads}.</p>
 */
public final class IslandDownloads {

    private static final String TAG = "YandexIslandDownloads";

    private static final String DB_PREFIX = "ymusic.sqlite_";
    private static final String DB_ANON = "ymusic.sqlite";

    private static final String URL_ACTIVITY_CLASS = "ru.yandex.music.url.ui.UrlActivity";
    private static final String TRACK_DEEPLINK = "https://music.yandex.ru/track/";

    private static final int MAX_ITEMS = 500;
    private static final long TTL_CACHE_MS = 5000L;

    /** Один скачанный трек (поля читает IslandBrowse.loadDownloadsZvm). */
    public static final class Item {
        public String trackId = "";
        public String title = "";
        public String artist = "";
        public String album = "";
        public String coverUrl = "";
        public long durationMs;
        public boolean liked;
    }

    private static final class CacheEntry {
        final long expiresAt;
        final List<Item> items;

        CacheEntry(long expiresAt, List<Item> items) {
            this.expiresAt = expiresAt;
            this.items = items;
        }
    }

    private static volatile CacheEntry cache;

    private IslandDownloads() {
    }

    /** Сбросить кэш списка (например, при пересоздании сессии). */
    public static void clearCache() {
        cache = null;
    }

    /**
     * Список реально скачанных треков (is_permanent = 1) из локальной БД Яндекс Музыки.
     * Никогда не возвращает {@code null}; при ошибке/отсутствии БД — пустой список.
     */
    public static List<Item> listDownloaded() {
        CacheEntry c = cache;
        long now = System.currentTimeMillis();
        if (c != null && c.expiresAt > now) {
            return copyItems(c.items);
        }
        List<Item> out = new ArrayList<Item>();
        try {
            Context ctx = IslandPatch.getAppContext();
            if (ctx == null) {
                Log.w(TAG, "listDownloaded: no app context");
                return out;
            }
            List<File> dbs = candidateDatabases(ctx);
            Set<String> seenIds = new HashSet<String>();
            for (int d = 0; d < dbs.size(); d++) {
                File db = dbs.get(d);
                SQLiteDatabase sql = null;
                try {
                    sql = openDatabase(db);
                    if (sql == null) continue;
                    List<String> ids = queryDownloadedIds(sql);
                    if (ids == null || ids.isEmpty()) continue;
                    for (int i = 0; i < ids.size() && out.size() < MAX_ITEMS; i++) {
                        String id = ids.get(i);
                        if (id == null || id.isEmpty() || !seenIds.add(id)) continue;
                        Item item = loadItem(sql, id);
                        if (item != null) out.add(item);
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "listDownloaded: db " + db.getName() + " failed: " + t);
                } finally {
                    if (sql != null) {
                        try {
                            sql.close();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
            cache = new CacheEntry(now + TTL_CACHE_MS, copyItems(out));
            Log.i(TAG, "listDownloaded: dbs=" + dbs.size() + " items=" + out.size());
        } catch (Throwable t) {
            Log.w(TAG, "listDownloaded failed: " + t);
        }
        return out;
    }

    /**
     * Запуск скачанного трека. Нативного queue-launch для произвольного скачанного трека без
     * контекста плейлиста нет, поэтому используется штатный deeplink UrlActivity
     * ({@code https://music.yandex.ru/track/<id>}); приложение играет трек из офлайн-кэша.
     * Возвращает true, если intent удалось отправить.
     */
    public static boolean playDownloaded(String trackId) {
        String id = cleanId(trackId);
        if (id.isEmpty()) return false;
        Context ctx = null;
        try {
            ctx = IslandPatch.getAppContext();
        } catch (Throwable ignored) {
        }
        if (ctx == null) {
            Log.w(TAG, "playDownloaded: no context for track=" + id);
            return false;
        }
        String url = TRACK_DEEPLINK + id;
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.setClassName(ctx, URL_ACTIVITY_CLASS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            Log.i(TAG, "playDownloaded: explicit deeplink track=" + id);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "playDownloaded: explicit failed: " + t);
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.setPackage(ctx.getPackageName());
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            Log.i(TAG, "playDownloaded: implicit deeplink track=" + id);
            return true;
        } catch (Throwable t2) {
            Log.w(TAG, "playDownloaded: implicit failed: " + t2);
            return false;
        }
    }

    // ====================================================================== database

    private static List<File> candidateDatabases(Context ctx) {
        List<File> out = new ArrayList<File>();
        Set<String> seen = new HashSet<String>();
        try {
            String uid = "";
            try {
                String u = IslandPatch.getUid();
                if (u != null && u.matches("\\d+")) uid = u;
            } catch (Throwable ignored) {
            }
            if (!uid.isEmpty()) {
                addCandidate(ctx, DB_PREFIX + uid, out, seen);
            }
            String[] names = null;
            try {
                names = ctx.databaseList();
            } catch (Throwable ignored) {
            }
            if (names != null) {
                for (int i = 0; i < names.length; i++) {
                    String n = names[i];
                    if (n == null) continue;
                    if (n.endsWith("-wal") || n.endsWith("-shm") || n.endsWith("-journal")) continue;
                    if (n.startsWith(DB_PREFIX) || DB_ANON.equals(n)) {
                        addCandidate(ctx, n, out, seen);
                    }
                }
            }
            if (out.isEmpty()) {
                addCandidate(ctx, DB_PREFIX + "0", out, seen);
                addCandidate(ctx, DB_ANON, out, seen);
            }
        } catch (Throwable t) {
            Log.w(TAG, "candidateDatabases failed: " + t);
        }
        return out;
    }

    private static void addCandidate(Context ctx, String name, List<File> out, Set<String> seen) {
        try {
            if (name == null || name.isEmpty() || !seen.add(name)) return;
            File f = ctx.getDatabasePath(name);
            if (f != null && f.exists() && f.isFile() && f.length() > 0) {
                out.add(f);
            }
        } catch (Throwable ignored) {
        }
    }

    private static SQLiteDatabase openDatabase(File db) {
        SQLiteDatabase sql = null;
        try {
            sql = SQLiteDatabase.openDatabase(db.getPath(), null, SQLiteDatabase.OPEN_READONLY);
            if (sql != null) return sql;
        } catch (Throwable t) {
            Log.w(TAG, "open READONLY failed for " + db.getName() + ": " + t);
        }
        try {
            return SQLiteDatabase.openDatabase(db.getPath(), null, SQLiteDatabase.OPEN_READWRITE);
        } catch (Throwable t2) {
            Log.w(TAG, "open READWRITE failed for " + db.getName() + ": " + t2);
            return null;
        }
    }

    private static List<String> queryDownloadedIds(SQLiteDatabase db) {
        List<String> ids = new ArrayList<String>();
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT track_id FROM tracks_cache_mirror WHERE is_permanent = 1", null);
            while (c.moveToNext()) {
                String id = c.isNull(0) ? "" : c.getString(0);
                id = cleanId(id);
                if (!id.isEmpty()) ids.add(id);
                if (ids.size() >= MAX_ITEMS) break;
            }
            return ids;
        } catch (Throwable t) {
            Log.w(TAG, "queryDownloadedIds failed: " + t);
            return null;
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static Item loadItem(SQLiteDatabase db, String trackId) {
        Item item = new Item();
        item.trackId = trackId;
        boolean fromView = false;
        try {
            fromView = loadFromTrackView(db, trackId, item);
        } catch (Throwable t) {
            Log.w(TAG, "loadFromTrackView failed for " + trackId + ": " + t);
        }
        if (!fromView) {
            try {
                loadFromTables(db, trackId, item);
            } catch (Throwable t) {
                Log.w(TAG, "loadFromTables failed for " + trackId + ": " + t);
            }
        }
        if (item.title == null || item.title.trim().isEmpty()) item.title = "Аудиозапись";
        if (item.artist == null) item.artist = "";
        if (item.album == null) item.album = "";
        if (item.coverUrl == null) item.coverUrl = "";
        item.liked = queryLiked(db, trackId);
        return item;
    }

    /** track_view — готовая view с названием, исполнителями, альбомом и обложками. */
    private static boolean loadFromTrackView(SQLiteDatabase db, String trackId, Item item) {
        Cursor c = null;
        try {
            c = db.rawQuery(
                    "SELECT name, version, duration, artist_name, album_name, cover_uri, cover_url "
                            + "FROM track_view WHERE original_id = ?",
                    new String[]{trackId});
            Set<String> artists = new HashSet<String>();
            String album = "";
            String cover = "";
            boolean any = false;
            int rows = 0;
            while (c.moveToNext() && rows < 40) {
                rows++;
                any = true;
                if (item.title.isEmpty()) {
                    String name = safeStr(c, 0);
                    String version = safeStr(c, 1);
                    item.title = joinVersion(name, version);
                }
                if (item.durationMs <= 0) {
                    long dur = safeLong(c, 2);
                    item.durationMs = normalizeDurationMs(dur);
                }
                String artist = safeStr(c, 3);
                if (!artist.isEmpty() && artists.add(artist)) {
                    // несколько строк track_view на разных исполнителей
                }
                if (album.isEmpty()) album = safeStr(c, 4);
                if (cover.isEmpty()) {
                    String cu = safeStr(c, 5);
                    String curl = safeStr(c, 6);
                    if (!curl.isEmpty()) cover = curl;
                    else if (!cu.isEmpty()) cover = cu;
                }
            }
            if (!any) return false;
            StringBuilder sb = new StringBuilder();
            for (String a : artists) {
                if (a.isEmpty()) continue;
                if (sb.length() > 0) sb.append(", ");
                sb.append(a);
            }
            item.artist = sb.toString();
            item.album = album;
            item.coverUrl = normalizeCover(cover);
            return !item.title.isEmpty() || item.durationMs > 0 || !item.artist.isEmpty();
        } catch (Throwable t) {
            return false;
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** Fallback без track_view: track + artist_track + album_track/album. */
    private static void loadFromTables(SQLiteDatabase db, String trackId, Item item) {
        Cursor c = null;
        try {
            c = db.rawQuery(
                    "SELECT name, version, duration, cover_url FROM track WHERE original_id = ? LIMIT 1",
                    new String[]{trackId});
            if (c != null && c.moveToFirst()) {
                String name = safeStr(c, 0);
                String version = safeStr(c, 1);
                item.title = joinVersion(name, version);
                long dur = safeLong(c, 2);
                item.durationMs = normalizeDurationMs(dur);
                item.coverUrl = normalizeCover(safeStr(c, 3));
            }
        } catch (Throwable t) {
            Log.w(TAG, "loadFromTables/track failed: " + t);
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
        }

        Cursor ac = null;
        try {
            ac = db.rawQuery(
                    "SELECT artist_name FROM artist_track WHERE track_id = ?", new String[]{trackId});
            Set<String> artists = new HashSet<String>();
            while (ac != null && ac.moveToNext()) {
                String a = safeStr(ac, 0);
                if (!a.isEmpty()) artists.add(a);
            }
            StringBuilder sb = new StringBuilder();
            for (String a : artists) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(a);
            }
            item.artist = sb.toString();
        } catch (Throwable t) {
            Log.w(TAG, "loadFromTables/artist failed: " + t);
        } finally {
            if (ac != null) {
                try {
                    ac.close();
                } catch (Throwable ignored) {
                }
            }
        }

        Cursor alc = null;
        try {
            alc = db.rawQuery(
                    "SELECT at.album_name, al.cover_uri FROM album_track at "
                            + "LEFT JOIN album al ON al.original_id = at.album_id "
                            + "WHERE at.track_id = ? LIMIT 1",
                    new String[]{trackId});
            if (alc != null && alc.moveToFirst()) {
                item.album = safeStr(alc, 0);
                if (item.coverUrl == null || item.coverUrl.isEmpty()) {
                    item.coverUrl = normalizeCover(safeStr(alc, 1));
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "loadFromTables/album failed: " + t);
        } finally {
            if (alc != null) {
                try {
                    alc.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static boolean queryLiked(SQLiteDatabase db, String trackId) {
        Cursor c = null;
        try {
            c = db.rawQuery(
                    "SELECT 1 FROM playlist_track pt JOIN playlist p ON p._id = pt.playlist_id "
                            + "WHERE p.original_id = '3' AND pt.track_id = ? LIMIT 1",
                    new String[]{trackId});
            return c != null && c.moveToFirst();
        } catch (Throwable t) {
            return false;
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    // ====================================================================== helpers

    private static String safeStr(Cursor c, int idx) {
        try {
            if (c == null || c.isNull(idx)) return "";
            String s = c.getString(idx);
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    private static long safeLong(Cursor c, int idx) {
        try {
            if (c == null || c.isNull(idx)) return 0L;
            return c.getLong(idx);
        } catch (Throwable t) {
            return 0L;
        }
    }

    private static long normalizeDurationMs(long raw) {
        if (raw <= 0) return 0L;
        // В БД Яндекса duration хранится в секундах; на всякий случай не умножим уже миллисекунды.
        if (raw < 50000L) return raw * 1000L;
        return raw;
    }

    private static String joinVersion(String name, String version) {
        String n = name == null ? "" : name.trim();
        String v = version == null ? "" : version.trim();
        if (n.isEmpty()) return "";
        if (v.isEmpty() || n.contains(v)) return n;
        return n + " (" + v + ")";
    }

    private static String cleanId(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        return s.matches("\\d{1,32}") ? s : "";
    }

    private static String normalizeCover(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        int scheme = s.indexOf("://");
        if (scheme >= 0 && !s.startsWith("http://") && !s.startsWith("https://")) return "";
        if (s.startsWith("//")) s = "https:" + s;
        else if (!s.startsWith("http://") && !s.startsWith("https://")) s = "https://" + s;
        if (s.contains("%%")) s = s.replace("%%", "600x600");
        if (s.startsWith("http://")) s = "https://" + s.substring(7);
        return s;
    }

    private static List<Item> copyItems(List<Item> src) {
        List<Item> out = new ArrayList<Item>();
        if (src == null) return out;
        for (int i = 0; i < src.size(); i++) {
            Item it = src.get(i);
            if (it == null) continue;
            Item cp = new Item();
            cp.trackId = it.trackId;
            cp.title = it.title;
            cp.artist = it.artist;
            cp.album = it.album;
            cp.coverUrl = it.coverUrl;
            cp.durationMs = it.durationMs;
            cp.liked = it.liked;
            out.add(cp);
        }
        return out;
    }
}
