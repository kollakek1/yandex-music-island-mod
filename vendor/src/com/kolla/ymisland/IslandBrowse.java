package com.kolla.ymisland;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * IslandBrowse — browse-дерево OriginOS Island для прямого мода Яндекс Музыки 2026.12.2.
 *
 * <p>Класс полностью автономен: компилируется только против android.jar + org.json, все обращения
 * к обфусцированным классам приложения (exm/qwm/hxm/ixm/zvm/wkk/aki/nwm/…) и к
 * {@code com.kolla.ymisland.IslandPatch} идут через рефлексию. Поэтому класс можно собирать в
 * отдельный dex и класть рядом с dex-ом helper-а.</p>
 *
 * <p>Точки входа (вызываются из smali-трамплинов, см. apply-browse-patches.ps1):</p>
 * <ul>
 *   <li>{@link #onGetLibraryRoot(Object, Object)} — хук в начале {@code qwm.b(Lu0n;Lswm;)Lwkk;}</li>
 *   <li>{@link #onGetItem(Object, Object, String)} — хук в начале {@code qwm.e(Ltwm;Lu0n;Ljava/lang/String;)Lkji;}</li>
 *   <li>{@link #onGetChildren(Object, String, int, Object)} — хук в начале {@code exm.H(Lu0n;Ljava/lang/String;ILswm;)Lu1l;}</li>
 *   <li>{@link #onSubscribe(Object, String, Object)} — хук в начале {@code exm.J(Lu0n;Ljava/lang/String;Lswm;)Lkji;}</li>
 *   <li>{@link #onAddMediaItems(Object, Object, List)} — хук в начале {@code qwm.c(Ltwm;Lu0n;Ljava/util/List;)Lu1l;}</li>
 * </ul>
 * <p>Каждый метод возвращает {@code null}, если запрос не наш — тогда smali-трамплин проваливается в
 * оригинальный код Яндекс Музыки (Android Auto и штатное дерево не ломаются).</p>
 */
public final class IslandBrowse {

    private static final String TAG = "YandexIslandBrowse";

    // ------------------------------------------------------------------ mediaId / ids

    /** Корень нашего дерева (отдаётся в onGetLibraryRoot). */
    public static final String ROOT_ID = "yandex_music_root";
    /** Штатные id корней Яндекса (для vivo-вызывающих трактуем как синонимы ROOT_ID). */
    public static final String MEDIA_BROWSER_ROOT_ID = "media_browser_root_id";
    public static final String MEDIA_SUGGESTED_ROOT_ID = "media_suggested_browser_root_id";

    public static final String CURRENT_LIST_ID = "vivomusicmix_current_list";
    public static final String FAVORITE_LIST_ID = "vivomusicmix_favorite_list";
    public static final String LOCAL_LIST_ID = "vivomusicmix_local_list";
    public static final String PLAYLISTS_ID = "yandex_island_playlists";

    /** Папка плейлиста: island:playlist:<ownerUid>:<kind>. */
    public static final String PLAYLIST_PREFIX = "island:playlist:";
    /** Трек из API: island:track:<trackId>. */
    public static final String TRACK_PREFIX = "island:track:";
    /** Скачанный трек из Download list: island:dl:<trackId>. */
    public static final String DL_PREFIX = "island:dl:";
    /** Совместимость с префиксом bridge-версии. */
    private static final String BRIDGE_TRACK_PREFIX = "ytrack:";

    private static final String TITLE_CURRENT = "Сейчас играет";
    private static final String TITLE_FAVORITE = "Мне нравится";
    private static final String TITLE_LOCAL = "Локальное";
    private static final String SUBTITLE_LOCAL = "Скачанные треки";
    private static final String TITLE_PLAYLISTS = "Плейлисты";
    private static final String TITLE_PLAYLIST_FALLBACK = "Плейлист";
    private static final String TITLE_TRACK_FALLBACK = "Аудиозапись";

    // ------------------------------------------------------------------ extras / metadata keys

    private static final String KEY_SUPPORT_EVENT = "vivomusicmix.media.metadata.support_event";
    private static final long SUPPORT_EVENT_ALL = 4095L;
    private static final String KEY_DURATION = "com.yandex.music.media.metadata.duration";
    private static final String KEY_LIKE_STATE = "com.yandex.music.media.metadata.like_state";
    private static final String KEY_LIKE_SUPPORT = "com.yandex.music.media.metadata.like_support";
    private static final String KEY_DISLIKE_SUPPORT = "com.yandex.music.media.metadata.dislike_support";
    /** Наши служебные ключи в extras (CharSequence → переживают конвертацию hjk). */
    private static final String KEY_ISLAND_TRACK_ID = "island.track_id";
    private static final String KEY_ISLAND_ALBUM_ID = "island.album_id";
    /** Ключи стиля контента, как в штатном корне Яндекса (ve00.a). */
    private static final String KEY_STYLE_BROWSABLE = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT";
    private static final String KEY_STYLE_PLAYABLE = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT";

    // ------------------------------------------------------------------ Yandex API

    private static final String API = "https://api.music.yandex.net";
    private static final String YM_CLIENT = "YandexMusicAndroid/24026621";
    private static final String UA = "YandexMusicAndroid/24026621 (OriginIslandDirect)";
    private static final int CONNECT_TIMEOUT_MS = 4000;
    private static final int READ_TIMEOUT_MS = 9000;
    private static final int LIKED_CONNECT_TIMEOUT_MS = 4000;
    private static final int LIKED_READ_TIMEOUT_MS = 10000;

    private static final long TTL_UID_MS = 30L * 60_000L;
    private static final long TTL_LIKED_MS = 30_000L;
    private static final long TTL_LIKED_EMPTY_MS = 4000L;
    private static final long TOKEN_WAIT_MS = 6000L;
    private static final long TTL_PLAYLISTS_MS = 60_000L;
    private static final long TTL_PLAYLIST_TRACKS_MS = 60_000L;
    private static final long TTL_DOWNLOADS_MS = 10_000L;
    private static final long TTL_NEGATIVE_MS = 10_000L;

    private static final int MAX_CHILDREN = 500;
    private static final int MAX_TRACK_CACHE = 4000;
    private static final int MAX_PLAYLIST_META = 1000;

    private static final String URL_ACTIVITY_CLASS = "ru.yandex.music.url.ui.UrlActivity";
    private static final String TRACK_DEEPLINK = "https://music.yandex.ru/track/";

    private static final Pattern PLAYLIST_OWNER = Pattern.compile("\\d{1,32}");
    private static final Pattern PLAYLIST_KIND = Pattern.compile("[A-Za-z0-9_.\\-]{1,64}");
    private static final Pattern NATIVE_TRACK_PREFIX = Pattern.compile("track_playable_base_prefix_(\\d+)");
    private static final Pattern LONG_DIGITS = Pattern.compile("(\\d{5,})");
    private static final Pattern COVER_SIZE = Pattern.compile("/(m?)([5-9]\\d{2}|\\d{4,})x([5-9]\\d{2}|\\d{4,})$");

    // ------------------------------------------------------------------ caches / executor

    private static final class CacheEntry {
        final long expiresAt;
        final Object value;

        CacheEntry(long expiresAt, Object value) {
            this.expiresAt = expiresAt;
            this.value = value;
        }
    }

    private static final ConcurrentHashMap<String, CacheEntry> CACHE = new ConcurrentHashMap<String, CacheEntry>();
    private static final ConcurrentHashMap<String, TrackInfo> TRACKS = new ConcurrentHashMap<String, TrackInfo>();
    private static final ConcurrentHashMap<String, PlaylistInfo> PLAYLIST_META = new ConcurrentHashMap<String, PlaylistInfo>();
    private static final ConcurrentHashMap<String, TrackContext> TRACK_CONTEXT = new ConcurrentHashMap<String, TrackContext>();
    private static final Set<String> LOGGED_CALLERS = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    /** Playlist (owner + kind) that produced a track mediaId; used to start its native Yandex queue. */
    private static final class TrackContext {
        final String owner;
        final String kind;

        TrackContext(String owner, String kind) {
            this.owner = owner == null ? "" : owner;
            this.kind = kind == null ? "" : kind;
        }
    }

    private static void rememberTrackContext(String trackId, String owner, String kind) {
        try {
            if (trackId == null || trackId.isEmpty() || owner == null || owner.isEmpty() || kind == null || kind.isEmpty()) return;
            if (TRACK_CONTEXT.size() > MAX_TRACK_CACHE) TRACK_CONTEXT.clear();
            TRACK_CONTEXT.put(trackId, new TrackContext(owner, kind));
        } catch (Throwable ignored) {
        }
    }

    private static TrackContext trackContext(String trackId) {
        try {
            return trackId == null || trackId.isEmpty() ? null : TRACK_CONTEXT.get(trackId);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "YandexIslandBrowse");
            t.setDaemon(true);
            return t;
        }
    });

    /** Отдельный поток для «Мне нравится»: ожидание токена/сеть не блокируют остальные списки. */
    private static final ExecutorService LIKED_EXECUTOR = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "YandexIslandLikes");
            t.setDaemon(true);
            return t;
        }
    });

    private static final Object LIKED_LOCK = new Object();
    private static volatile List<Object> lastLikedItems;
    private static volatile boolean likedPrefetchRunning;

    private static volatile Object rootZvmCache;

    private IslandBrowse() {
    }

    /** Сброс кэшей (например, при пересоздании сессии; не обязательно). */
    public static void clearCaches() {
        try {
            CACHE.clear();
            TRACKS.clear();
            PLAYLIST_META.clear();
            TRACK_CONTEXT.clear();
            synchronized (LIKED_LOCK) {
                lastLikedItems = null;
            }
            rootZvmCache = null;
        } catch (Throwable ignored) {
        }
    }

    // ============================================================================================
    //  Публичные точки входа для smali-трамплинов
    // ============================================================================================

    /**
     * onGetLibraryRoot: {@code qwm.b(Lu0n;Lswm;)Lwkk;}.
     * Возвращает наш корневой {@code wkk} для vivo-вызывающего, иначе {@code null} (оригинал).
     */
    public static Object onGetLibraryRoot(Object u0n, Object swm) {
        try {
            String pkg = callerPackage(u0n);
            boolean vivo = isVivoCaller(pkg);
            logI("onGetLibraryRoot: caller=" + pkg + " vivo=" + vivo + " u0n=" + (u0n == null ? "null" : u0n.getClass().getName()));
            if (!vivo) return null;
            Object swmSafe = swm != null ? swm : newSwm();
            Object z = rootZvm();
            if (z == null) {
                logW("onGetLibraryRoot: rootZvm returned null (swmSafe=" + swmSafe + ")");
                return null;
            }
            Object wkk = itemWkk(z, swmSafe);
            logI("onGetLibraryRoot: itemWkk=" + (wkk == null ? "null" : wkk.getClass().getName()));
            prefetchLikedIfPossible();
            return wkk;
        } catch (Throwable t) {
            logError("onGetLibraryRoot", t);
            return null;
        }
    }

    /**
     * onGetItem / legacy subscribe-resolve: {@code qwm.e(Ltwm;Lu0n;Ljava/lang/String;)Lkji;}.
     * Возвращает {@code lda.C(wkk)} (готовый future) для наших mediaId, иначе {@code null}.
     */
    public static Object onGetItem(Object twm, Object u0n, String mediaId) {
        try {
            if (mediaId == null || mediaId.isEmpty()) return null;
            boolean vivo = isVivoCaller(callerPackage(u0n));
            Object z;
            if (ROOT_ID.equals(mediaId)
                    || (vivo && (MEDIA_BROWSER_ROOT_ID.equals(mediaId) || MEDIA_SUGGESTED_ROOT_ID.equals(mediaId)))) {
                z = rootZvm();
            } else if (CURRENT_LIST_ID.equals(mediaId)) {
                z = folderZvm(CURRENT_LIST_ID, TITLE_CURRENT, "Очередь Яндекс Музыки", null, null);
            } else if (FAVORITE_LIST_ID.equals(mediaId)) {
                z = folderZvm(FAVORITE_LIST_ID, TITLE_FAVORITE, "Лайкнутые треки", null, null);
            } else if (LOCAL_LIST_ID.equals(mediaId)) {
                z = folderZvm(LOCAL_LIST_ID, TITLE_LOCAL, SUBTITLE_LOCAL, null, null);
            } else if (PLAYLISTS_ID.equals(mediaId)) {
                z = folderZvm(PLAYLISTS_ID, TITLE_PLAYLISTS, "Плейлисты Яндекс Музыки", null, null);
            } else if (mediaId.startsWith(PLAYLIST_PREFIX)) {
                String[] ok = parsePlaylistId(mediaId);
                if (ok == null) return null;
                PlaylistInfo p = PLAYLIST_META.get(ok[0] + ":" + ok[1]);
                String title = p != null && !p.title.isEmpty() ? p.title : TITLE_PLAYLIST_FALLBACK;
                String sub = p != null && p.trackCount > 0 ? (p.trackCount + " трек(ов)") : TITLE_PLAYLIST_FALLBACK;
                z = folderZvm(mediaId, title, sub, p != null ? p.coverUrl : null, null);
            } else if (mediaId.startsWith(DL_PREFIX)) {
                String id = cleanTrackId(mediaId.substring(DL_PREFIX.length()));
                if (id.isEmpty()) return null;
                TrackInfo t = TRACKS.get(id);
                if (t == null) {
                    t = new TrackInfo();
                    t.id = id;
                    t.title = TITLE_TRACK_FALLBACK;
                }
                z = trackZvmWithId(DL_PREFIX + id, t, t.liked);
            } else if (mediaId.startsWith(TRACK_PREFIX)) {
                String id = cleanTrackId(mediaId.substring(TRACK_PREFIX.length()));
                if (id.isEmpty()) return null;
                TrackInfo t = TRACKS.get(id);
                if (t == null) {
                    t = new TrackInfo();
                    t.id = id;
                    t.title = TITLE_TRACK_FALLBACK;
                }
                z = trackZvm(t, t.liked);
            } else {
                return null;
            }
            if (z == null) return null;
            Object wkk = itemWkk(z, newSwm());
            if (wkk == null) return null;
            return ldaC(wkk);
        } catch (Throwable t) {
            logError("onGetItem", t);
            return null;
        }
    }

    /**
     * onGetChildren: {@code exm.H(Lu0n;Ljava/lang/String;ILswm;)Lu1l;}.
     * Возвращает future {@code u1l} ({@code kji} для мгновенных списков или {@code a100} для сетевых),
     * либо {@code null} для чужих parentId.
     */
    public static Object onGetChildren(Object u0n, String parentId, int page, Object swm) {
        try {
            if (parentId == null || parentId.isEmpty()) return null;
            String pkg = callerPackage(u0n);
            boolean vivo = isVivoCaller(pkg);
            noteCaller("onGetChildren", pkg, vivo);
            Object swmSafe = swm != null ? swm : newSwm();

            if (ROOT_ID.equals(parentId)
                    || (vivo && (MEDIA_BROWSER_ROOT_ID.equals(parentId) || MEDIA_SUGGESTED_ROOT_ID.equals(parentId)))) {
                return childrenResult(buildRootChildren(), swmSafe);
            }
            if (CURRENT_LIST_ID.equals(parentId)) {
                return childrenResult(buildQueueItems(), swmSafe);
            }
            if (FAVORITE_LIST_ID.equals(parentId)) {
                return likedChildren(swmSafe);
            }
            if (LOCAL_LIST_ID.equals(parentId)) {
                // Download list: только реально скачанные треки (IslandDownloads, is_permanent=1).
                // Без сети; чтение локальной БД — в фоне через cachedChildren, ключ не зависит от настроек.
                return cachedChildren("downloads", TTL_DOWNLOADS_MS, new Loader() {
                    @Override
                    public List<Object> load() {
                        return loadDownloadsZvm();
                    }
                }, swmSafe);
            }
            if (PLAYLISTS_ID.equals(parentId)) {
                final String token = patchToken();
                if (token.isEmpty()) return childrenResult(Collections.emptyList(), swmSafe);
                return cachedChildren("playlists:" + tokenKey(token), TTL_PLAYLISTS_MS, new Loader() {
                    @Override
                    public List<Object> load() {
                        return loadPlaylistsZvm(token);
                    }
                }, swmSafe);
            }
            if (parentId.startsWith(PLAYLIST_PREFIX)) {
                final String[] ok = parsePlaylistId(parentId);
                if (ok == null) return childrenResult(Collections.emptyList(), swmSafe);
                final String token = patchToken();
                if (token.isEmpty()) return childrenResult(Collections.emptyList(), swmSafe);
                return cachedChildren("playlist:" + ok[0] + ":" + ok[1] + ":" + tokenKey(token),
                        TTL_PLAYLIST_TRACKS_MS, new Loader() {
                            @Override
                            public List<Object> load() {
                                return loadPlaylistTracksZvm(token, ok[0], ok[1]);
                            }
                        }, swmSafe);
            }
            return null;
        } catch (Throwable t) {
            logError("onGetChildren", t);
            return null;
        }
    }

    /**
     * onSubscribe (Media3-ветка): {@code exm.J(Lu0n;Ljava/lang/String;Lswm;)Lkji;}.
     * Для наших parentId сразу возвращает успешный void-{@code wkk} в {@code kji}, иначе {@code null}.
     */
    public static Object onSubscribe(Object u0n, String parentId, Object swm) {
        try {
            if (parentId == null || parentId.isEmpty()) return null;
            String pkg = callerPackage(u0n);
            boolean vivo = isVivoCaller(pkg);
            boolean ours = ROOT_ID.equals(parentId) || CURRENT_LIST_ID.equals(parentId)
                    || FAVORITE_LIST_ID.equals(parentId) || LOCAL_LIST_ID.equals(parentId)
                    || PLAYLISTS_ID.equals(parentId) || parentId.startsWith(PLAYLIST_PREFIX)
                    || parentId.startsWith(DL_PREFIX) || parentId.startsWith(TRACK_PREFIX)
                    || (vivo && (MEDIA_BROWSER_ROOT_ID.equals(parentId) || MEDIA_SUGGESTED_ROOT_ID.equals(parentId)));
            if (!ours) return null;
            noteCaller("onSubscribe", pkg, vivo);
            Object swmSafe = swm != null ? swm : newSwm();
            Object wkk = voidWkk(swmSafe);
            if (wkk == null) return null;
            if (FAVORITE_LIST_ID.equals(parentId)) {
                prefetchLikedIfPossible();
            }
            return ldaC(wkk);
        } catch (Throwable t) {
            logError("onSubscribe", t);
            return null;
        }
    }

    /**
     * onAddMediaItems: {@code qwm.c(Ltwm;Lu0n;Ljava/util/List;)Lu1l;}.
     *
     * <p>Клик по нашему треку/папке: запускаем deeplink Яндекс Музыки (UrlActivity) и возвращаем
     * future с пустым списком (штатный плеер-адаптер сессии lns всё равно no-op, а реальное
     * воспроизведение стартует сам Яндекс). Для чужих mediaId возвращаем {@code null} — оригинал.</p>
     */
    public static Object onAddMediaItems(Object twm, Object u0n, List<?> items) {
        try {
            if (items == null || items.isEmpty()) return null;
            String mediaId = firstMediaId(items);
            if (mediaId.isEmpty()) return null;

            String pkg = callerPackage(u0n);
            boolean vivo = isVivoCaller(pkg);
            noteCaller("onAddMediaItems", pkg, vivo);
            final Object w = twm != null ? twm : session();

            if (mediaId.startsWith(DL_PREFIX)) {
                // Download list: нативный запуск скачанного трека через IslandDownloads;
                // если он вернул false — deeplink-fallback (UrlActivity). Не проваливаемся
                // в ветки TRACK_PREFIX/vivo. Всё в EXECUTOR, чтобы не блокировать колбэк.
                final String dlTrackId = cleanTrackId(mediaId.substring(DL_PREFIX.length()));
                if (dlTrackId.isEmpty()) {
                    logW("onAddMediaItems: empty downloaded trackId mediaId=" + mediaId);
                    return ldaC(new ArrayList<Object>());
                }
                EXECUTOR.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            boolean started = false;
                            try {
                                started = IslandDownloads.playDownloaded(dlTrackId);
                            } catch (Throwable t) {
                                logError("onAddMediaItems/playDownloaded", t);
                            }
                            if (started) {
                                logI("onAddMediaItems: downloaded track started=" + dlTrackId);
                                return;
                            }
                            // Fallback: deeplink в UrlActivity (obtainContext сначала пробует
                            // IslandPatch.getAppContext через рефлексию, затем twm.a.f).
                            Context ctx = obtainContext(w);
                            if (ctx != null) {
                                boolean launched = launchTrack(ctx, dlTrackId);
                                logI("onAddMediaItems: playDownloaded=false, deeplink fallback track="
                                        + dlTrackId + " launched=" + launched);
                            } else {
                                logW("onAddMediaItems: downloaded track=" + dlTrackId + " not started — no context");
                            }
                        } catch (Throwable t) {
                            logError("onAddMediaItems/dl", t);
                        }
                    }
                });
                return ldaC(new ArrayList<Object>());
            }
            if (mediaId.startsWith(TRACK_PREFIX)) {
                final String trackId = cleanTrackId(mediaId.substring(TRACK_PREFIX.length()));
                if (trackId.isEmpty()) return null;
                // 1) Track already in the current Yandex queue: seek + play natively (no deeplink/BAL).
                final int idxExisting = findQueueIndexByTrackId(w, trackId);
                if (idxExisting >= 0 && playQueueIndex(w, idxExisting)) {
                    logI("onAddMediaItems: native seek in current queue track=" + trackId + " index=" + idxExisting);
                    return ldaC(new ArrayList<Object>());
                }
                // 2) Start the native Yandex playlist/favorites queue and seek to the clicked track.
                final TrackContext tc = trackContext(trackId);
                if (tc != null) {
                    logI("onAddMediaItems: native playlist launch " + tc.owner + ":" + tc.kind + " track=" + trackId);
                    EXECUTOR.execute(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                playTrackFromPlaylist(w, tc.owner, tc.kind, trackId);
                            } catch (Throwable t) {
                                logError("onAddMediaItems/playTrack", t);
                            }
                        }
                    });
                    return ldaC(new ArrayList<Object>());
                }
                // 3) Last resort: deeplink (may be blocked by background activity launch restrictions).
                Context ctx = obtainContext(w);
                if (ctx != null) launchTrack(ctx, trackId);
                return ldaC(new ArrayList<Object>());
            }
            if (mediaId.startsWith(BRIDGE_TRACK_PREFIX)) {
                String trackId = cleanTrackId(mediaId.substring(BRIDGE_TRACK_PREFIX.length()));
                if (trackId.isEmpty()) return null;
                Context ctx = obtainContext(w);
                if (ctx == null) return null;
                launchTrack(ctx, trackId);
                return ldaC(new ArrayList<Object>());
            }
            if (mediaId.startsWith(PLAYLIST_PREFIX)) {
                final String[] ok = parsePlaylistId(mediaId);
                if (ok == null) return null;
                final String owner = ok[0];
                final String kind = ok[1];
                logI("onAddMediaItems: native playlist folder launch " + owner + ":" + kind);
                EXECUTOR.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            launchPlaylistQueue(w, owner, kind);
                        } catch (Throwable t) {
                            logError("onAddMediaItems/playlist", t);
                        }
                    }
                });
                return ldaC(new ArrayList<Object>());
            }
            if (vivo) {
                // Playlist tab (vivomusicmix_current_list): items carry the queue's own mediaId.
                int idx = findQueueIndexByMediaId(w, mediaId);
                String trackId = trackIdForQueueMediaId(mediaId);
                if (idx < 0 && trackId != null && !trackId.isEmpty()) {
                    idx = findQueueIndexByTrackId(w, trackId);
                }
                if (idx >= 0 && playQueueIndex(w, idx)) {
                    logI("onAddMediaItems: native seek in current queue mediaId=" + mediaId + " index=" + idx);
                    return ldaC(new ArrayList<Object>());
                }
                if (trackId == null) trackId = "";
                if (!trackId.isEmpty()) {
                    final String tid = trackId;
                    final TrackContext tc = trackContext(tid);
                    if (tc != null) {
                        logI("onAddMediaItems: native playlist launch " + tc.owner + ":" + tc.kind + " track=" + tid);
                        EXECUTOR.execute(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    playTrackFromPlaylist(w, tc.owner, tc.kind, tid);
                                } catch (Throwable t) {
                                    logError("onAddMediaItems/queueTrack", t);
                                }
                            }
                        });
                        return ldaC(new ArrayList<Object>());
                    }
                    Context ctx = obtainContext(w);
                    if (ctx != null) launchTrack(ctx, tid);
                }
                return ldaC(new ArrayList<Object>());
            }
            return null;
        } catch (Throwable t) {
            logError("onAddMediaItems", t);
            return null;
        }
    }

    // ============================================================================================

    private interface Loader {
        /** Возвращает список готовых zvm; {@code null} — ошибка/сеть (будет негативный кэш). */
        List<Object> load();
    }

    /**
     * Надёжная отдача «Мне нравится»:
     * - если есть свежий кэш — отдаём сразу;
     * - если кэш истёк, но есть прошлый успешный список — отдаём его (stale-while-error)
     *   и обновляем в фоне;
     * - иначе запускаем асинхронную загрузку в отдельном LIKED_EXECUTOR (с ожиданием токена).
     * Ошибки сети/API не кэшируются как пустой список.
     */
    private static Object likedChildren(final Object swm) {
        final String token = patchToken();
        final String key = token.isEmpty() ? "" : "liked:" + tokenKey(token);
        if (!key.isEmpty()) {
            Object cached = cacheGet(key);
            if (cached instanceof List) {
                List<?> cachedList = (List<?>) cached;
                if (!cachedList.isEmpty()) return childrenResult(cachedList, swm);
                // Пустой список кэшируется только на TTL_LIKED_EMPTY_MS; отдаём его.
                return childrenResult(cachedList, swm);
            }
            final List<Object> stale = lastLikedItems;
            if (stale != null && !stale.isEmpty()) {
                prefetchLikedIfPossible();
                return childrenResult(stale, swm);
            }
        }
        final Object future;
        try {
            future = newA100();
        } catch (Throwable t) {
            logError("likedChildren/newA100", t);
            return childrenResult(Collections.emptyList(), swm);
        }
        try {
            LIKED_EXECUTOR.execute(new Runnable() {
                @Override
                public void run() {
                    List<Object> items = loadLikedWithWait(token, key);
                    if (items == null) {
                        List<Object> st = lastLikedItems;
                        items = st != null ? st : new ArrayList<Object>();
                    }
                    completeA100(future, items, swm);
                }
            });
        } catch (Throwable t) {
            logError("likedChildren/execute", t);
            completeA100(future, Collections.emptyList(), swm);
        }
        return future;
    }

    /** Ждём токен (если ещё не перехвачен), затем грузим лайкнутые треки; null — ошибка. */
    private static List<Object> loadLikedWithWait(String initialToken, String key) {
        String token = initialToken == null ? "" : initialToken;
        String cacheKey = key == null ? "" : key;
        if (token.isEmpty()) {
            long deadline = SystemClock.elapsedRealtime() + TOKEN_WAIT_MS;
            while (token.isEmpty() && SystemClock.elapsedRealtime() < deadline) {
                try {
                    Thread.sleep(150L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
                token = patchToken();
            }
            if (token.isEmpty()) {
                logI("liked: token not captured yet, skip without negative cache");
                return null;
            }
            cacheKey = "liked:" + tokenKey(token);
            Object cached = cacheGet(cacheKey);
            if (cached instanceof List && !((List<?>) cached).isEmpty()) {
                return asObjectList((List<?>) cached);
            }
        }
        try {
            List<Object> items = loadLikedZvm(token);
            if (items == null) {
                logW("liked: load failed (network/API), keep stale=" + (lastLikedItems != null));
                return null;
            }
            if (!items.isEmpty()) {
                synchronized (LIKED_LOCK) {
                    lastLikedItems = items;
                }
                cachePut(cacheKey, items, TTL_LIKED_MS);
                logI("liked: loaded items=" + items.size());
            } else {
                cachePut(cacheKey, items, TTL_LIKED_EMPTY_MS);
                logI("liked: empty response cached briefly");
            }
            return items;
        } catch (Throwable t) {
            logError("loadLikedWithWait", t);
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asObjectList(List<?> list) {
        return (List<Object>) list;
    }

    /** Фоновый прогрев «Мне нравится» (вызывается из onSubscribe/onGetLibraryRoot/при stale-кэше). */
    private static void prefetchLikedIfPossible() {
        if (likedPrefetchRunning) return;
        String token = patchToken();
        String key = token.isEmpty() ? "" : "liked:" + tokenKey(token);
        if (!key.isEmpty()) {
            Object cached = cacheGet(key);
            if (cached instanceof List && !((List<?>) cached).isEmpty()) return;
        }
        likedPrefetchRunning = true;
        try {
            LIKED_EXECUTOR.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        String t = patchToken();
                        String k = t.isEmpty() ? "" : "liked:" + tokenKey(t);
                        loadLikedWithWait(t, k);
                    } catch (Throwable t) {
                        logError("prefetchLiked", t);
                    } finally {
                        likedPrefetchRunning = false;
                    }
                }
            });
        } catch (Throwable t) {
            likedPrefetchRunning = false;
            logError("prefetchLiked/execute", t);
        }
    }

    private static List<Object> loadLikedZvm(String token) {
        List<TrackInfo> tracks = fetchLikedTracks(token);
        if (tracks == null) return null;
        String uid = resolveUid(token);
        List<Object> out = new ArrayList<Object>();
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < tracks.size() && out.size() < MAX_CHILDREN; i++) {
            TrackInfo t = tracks.get(i);
            if (t == null || t.id.isEmpty() || !seen.add(t.id)) continue;
            rememberTrack(t);
            rememberTrackContext(t.id, uid, "3");
            Object z = trackZvm(t, true);
            if (z != null) out.add(z);
        }
        return out;
    }

    private static List<Object> loadPlaylistsZvm(String token) {
        List<PlaylistInfo> pls = fetchPlaylists(token);
        if (pls == null) return null;
        if (PLAYLIST_META.size() > MAX_PLAYLIST_META) PLAYLIST_META.clear();
        List<Object> out = new ArrayList<Object>();
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < pls.size() && out.size() < MAX_CHILDREN; i++) {
            PlaylistInfo p = pls.get(i);
            if (p == null || p.kind.isEmpty() || !seen.add(p.id())) continue;
            PLAYLIST_META.put(p.id(), p);
            Object z = playlistFolderZvm(p);
            if (z != null) out.add(z);
        }
        return out;
    }

    private static List<Object> loadPlaylistTracksZvm(String token, String owner, String kind) {
        List<TrackInfo> tracks = fetchPlaylistTracks(token, owner, kind);
        if (tracks == null) return null;
        List<Object> out = new ArrayList<Object>();
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < tracks.size() && out.size() < MAX_CHILDREN; i++) {
            TrackInfo t = tracks.get(i);
            if (t == null || t.id.isEmpty() || !seen.add(t.id)) continue;
            rememberTrack(t);
            rememberTrackContext(t.id, owner, kind);
            Object z = trackZvm(t, false);
            if (z != null) out.add(z);
        }
        return out;
    }

    /** Download list: реально скачанные треки из IslandDownloads (без сети; вызывается в executor-е). */
    private static List<Object> loadDownloadsZvm() {
        List<IslandDownloads.Item> items;
        try {
            items = IslandDownloads.listDownloaded();
        } catch (Throwable t) {
            logError("loadDownloadsZvm/listDownloaded", t);
            return null;
        }
        if (items == null) return null;
        List<Object> out = new ArrayList<Object>();
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < items.size() && out.size() < MAX_CHILDREN; i++) {
            IslandDownloads.Item dl;
            try {
                dl = items.get(i);
            } catch (Throwable t) {
                continue;
            }
            if (dl == null) continue;
            String id = cleanTrackId(dl.trackId);
            if (id.isEmpty() || !seen.add(id)) continue;
            TrackInfo t = new TrackInfo();
            t.id = id;
            t.title = dl.title == null || dl.title.trim().isEmpty() ? TITLE_TRACK_FALLBACK : dl.title.trim();
            t.artist = dl.artist == null ? "" : dl.artist;
            t.album = dl.album == null ? "" : dl.album;
            t.coverUrl = normalizeCover(dl.coverUrl);
            t.durationMs = dl.durationMs > 0 ? dl.durationMs : 0L;
            t.liked = dl.liked;
            rememberTrack(t);
            Object z = trackZvmWithId(DL_PREFIX + id, t, t.liked);
            if (z != null) out.add(z);
        }
        return out;
    }

    private static void rememberTrack(TrackInfo t) {
        try {
            if (t == null || t.id.isEmpty()) return;
            if (TRACKS.size() > MAX_TRACK_CACHE) TRACKS.clear();
            TRACKS.put(t.id, t);
        } catch (Throwable ignored) {
        }
    }

    /** Первый trackId плейлиста: сначала из кэша, иначе сеть (вызывается в executor-е). */
    private static String firstTrackIdOfPlaylist(String token, String owner, String kind) {
        try {
            if (!token.isEmpty()) {
                Object cached = cacheGet("playlist:" + owner + ":" + kind + ":" + tokenKey(token));
                if (cached instanceof List) {
                    List<?> list = (List<?>) cached;
                    for (int i = 0; i < list.size(); i++) {
                        Object z = list.get(i);
                        if (z == null) continue;
                        Object id = getField(z, "a");
                        if (id instanceof String && ((String) id).startsWith(TRACK_PREFIX)) {
                            String tid = cleanTrackId(((String) id).substring(TRACK_PREFIX.length()));
                            if (!tid.isEmpty()) return tid;
                        }
                    }
                }
                List<TrackInfo> tracks = fetchPlaylistTracks(token, owner, kind);
                if (tracks != null) {
                    for (int i = 0; i < tracks.size(); i++) {
                        TrackInfo t = tracks.get(i);
                        if (t != null && !t.id.isEmpty()) return t.id;
                    }
                }
            }
        } catch (Throwable t) {
            logError("firstTrackIdOfPlaylist", t);
        }
        return "";
    }

    // ============================================================================================
    //  Построение zvm (только рефлексия)
    // ============================================================================================

    private static List<Object> buildRootChildren() {
        List<Object> out = new ArrayList<Object>();
        addIfNotNull(out, folderZvm(CURRENT_LIST_ID, TITLE_CURRENT, "Очередь Яндекс Музыки", null, null));
        addIfNotNull(out, folderZvm(FAVORITE_LIST_ID, TITLE_FAVORITE, "Лайкнутые треки", null, null));
        addIfNotNull(out, folderZvm(LOCAL_LIST_ID, TITLE_LOCAL, SUBTITLE_LOCAL, null, null));
        addIfNotNull(out, folderZvm(PLAYLISTS_ID, TITLE_PLAYLISTS, "Плейлисты Яндекс Музыки", null, null));
        return out;
    }

    private static void addIfNotNull(List<Object> out, Object z) {
        if (z != null) out.add(z);
    }

    /** Корневой zvm (кэшируется): browsable-папка с подсказками стиля, как в ve00.a. */
    private static Object rootZvm() {
        Object cached = rootZvmCache;
        if (cached != null) return cached;
        try {
            Bundle b = new Bundle();
            b.putInt(KEY_STYLE_BROWSABLE, 1);
            b.putInt(KEY_STYLE_PLAYABLE, 1);
            Object z = folderZvm(ROOT_ID, "Яндекс Музыка", "Медиатека", null, b);
            if (z != null) rootZvmCache = z;
            return z;
        } catch (Throwable t) {
            logError("rootZvm", t);
            return null;
        }
    }

    /** Папка: hxm.q=TRUE, hxm.r=FALSE. */
    private static Object folderZvm(String mediaId, String title, String subtitle, String iconUrl, Bundle extras) {
        try {
            Object hxm = newHxm();
            if (hxm == null) return null;
            String t = title == null || title.isEmpty() ? mediaId : title;
            setField(hxm, "a", t);
            setField(hxm, "e", t);
            if (subtitle != null && !subtitle.isEmpty()) setField(hxm, "f", subtitle);
            if (iconUrl != null && !iconUrl.isEmpty()) {
                try {
                    setField(hxm, "m", Uri.parse(iconUrl));
                } catch (Throwable ignored) {
                }
            }
            setField(hxm, "q", Boolean.TRUE);
            setField(hxm, "r", Boolean.FALSE);
            if (extras != null) setField(hxm, "H", extras);
            Object ixm = newIxm(hxm);
            if (ixm == null) return null;
            return newZvm(mediaId, ixm);
        } catch (Throwable t) {
            logError("folderZvm", t);
            return null;
        }
    }

    private static Object playlistFolderZvm(PlaylistInfo p) {
        if (p == null) return null;
        String mediaId = PLAYLIST_PREFIX + p.ownerUid + ":" + p.kind;
        String title = p.title == null || p.title.isEmpty() ? TITLE_PLAYLIST_FALLBACK : p.title;
        String sub = p.trackCount > 0 ? (p.trackCount + " трек(ов)") : TITLE_PLAYLIST_FALLBACK;
        return folderZvm(mediaId, title, sub, p.coverUrl, null);
    }

    /** Playable-трек из API: mediaId = island:track:<id>, hxm.q=FALSE, hxm.r=TRUE, HeartRating. */
    private static Object trackZvm(TrackInfo t, boolean favorite) {
        if (t == null || t.id == null || t.id.isEmpty()) return null;
        return trackZvmWithId(TRACK_PREFIX + t.id, t, favorite);
    }

    /** Playable-трек с заданным mediaId (island:track:<id> или island:dl:<id>), HeartRating. */
    private static Object trackZvmWithId(String mediaId, TrackInfo t, boolean favorite) {
        if (mediaId == null || mediaId.isEmpty() || t == null) return null;
        try {
            Object hxm = newHxm();
            if (hxm == null) return null;
            String title = t.title == null || t.title.isEmpty() ? TITLE_TRACK_FALLBACK : t.title;
            String artist = t.artist == null ? "" : t.artist;
            String album = t.album == null ? "" : t.album;
            setField(hxm, "a", title);
            setField(hxm, "e", title);
            setField(hxm, "f", artist);
            setField(hxm, "b", artist);
            setField(hxm, "d", artist);
            if (!album.isEmpty()) setField(hxm, "c", album);
            if (t.durationMs > 0) setField(hxm, "h", Long.valueOf(t.durationMs));
            if (t.coverUrl != null && !t.coverUrl.isEmpty()) {
                try {
                    setField(hxm, "m", Uri.parse(t.coverUrl));
                } catch (Throwable ignored) {
                }
            }
            boolean liked = favorite || t.liked;
            Object heart = newHeart(liked);
            if (heart != null) {
                setField(hxm, "i", heart);
                setField(hxm, "j", heart);
            }
            setField(hxm, "q", Boolean.FALSE);
            setField(hxm, "r", Boolean.TRUE);

            Bundle b = new Bundle();
            b.putLong(KEY_SUPPORT_EVENT, SUPPORT_EVENT_ALL);
            if (t.durationMs > 0) b.putLong(KEY_DURATION, t.durationMs);
            b.putString(KEY_LIKE_STATE, liked ? "liked" : "neutral");
            b.putBoolean(KEY_LIKE_SUPPORT, true);
            b.putBoolean(KEY_DISLIKE_SUPPORT, true);
            if (t.id != null && !t.id.isEmpty()) b.putString(KEY_ISLAND_TRACK_ID, t.id);
            if (t.albumId != null && !t.albumId.isEmpty()) b.putString(KEY_ISLAND_ALBUM_ID, t.albumId);
            setField(hxm, "H", b);

            Object ixm = newIxm(hxm);
            if (ixm == null) return null;
            return newZvm(mediaId, ixm);
        } catch (Throwable e) {
            logError("trackZvm", e);
            return null;
        }
    }

    // ------------------------------------------------------------------ очередь «Сейчас играет»

    private static List<Object> buildQueueItems() {
        List<Object> out = new ArrayList<Object>();
        Object twm = session();
        if (twm == null) return out;
        Object player = null;
        try {
            player = twm.getClass().getMethod("f").invoke(twm);
        } catch (Throwable ignored) {
        }
        if (player == null) return out;

        Object timeline = null;
        try {
            timeline = player.getClass().getMethod("W").invoke(player);
        } catch (Throwable t) {
            logError("buildQueueItems/W", t);
        }
        if (timeline != null) {
            try {
                Class<?> v040c = cls("v040");
                Method hM = timeline.getClass().getMethod("h");
                Method mM = timeline.getClass().getMethod("m", int.class, v040c, long.class);
                Object sizeObj = hM.invoke(timeline);
                int n = sizeObj instanceof Integer ? ((Integer) sizeObj).intValue() : 0;
                if (n > MAX_CHILDREN) n = MAX_CHILDREN;
                for (int i = 0; i < n; i++) {
                    try {
                        Object window = v040c.getConstructor().newInstance();
                        mM.invoke(timeline, Integer.valueOf(i), window, Long.valueOf(0L));
                        Object z = v040c.getField("b").get(window);
                        if (z == null) continue;
                        Object idObj = getField(z, "a");
                        String mediaId = idObj instanceof String ? (String) idObj : "";
                        if (mediaId.isEmpty()) continue;
                        Object ixm = getField(z, "d");
                        Bundle over = new Bundle();
                        String tid = queueTrackId(timeline, i);
                        if (!tid.isEmpty()) over.putString(KEY_ISLAND_TRACK_ID, tid);
                        Object wrapped = wrapForBrowse(ixm, mediaId, false, true, over, null);
                        if (wrapped != null) out.add(wrapped);
                    } catch (Throwable ignored) {
                        // пропускаем битый элемент таймлайна
                    }
                }
            } catch (Throwable t) {
                logError("buildQueueItems/timeline", t);
            }
        }
        if (out.isEmpty()) {
            // Очередь пуста/недоступна — отдаём хотя бы текущий трек (lns.L0()).
            Object cur = null;
            try {
                cur = player.getClass().getMethod("L0").invoke(player);
            } catch (Throwable ignored) {
            }
            if (cur != null) {
                try {
                    Object idObj = getField(cur, "a");
                    String mediaId = idObj instanceof String ? (String) idObj : "";
                    if (!mediaId.isEmpty()) {
                        Object ixm = getField(cur, "d");
                        Bundle over = new Bundle();
                        String tid = "";
                        try {
                            Object idxObj = player.getClass().getMethod("v0").invoke(player);
                            if (idxObj instanceof Integer && timeline != null) tid = queueTrackId(timeline, ((Integer) idxObj).intValue());
                        } catch (Throwable ignored) {
                        }
                        if (tid.isEmpty()) tid = extractTrackIdFromString(mediaId);
                        if (!tid.isEmpty()) over.putString(KEY_ISLAND_TRACK_ID, tid);
                        Object wrapped = wrapForBrowse(ixm, mediaId, false, true, over, null);
                        if (wrapped != null) out.add(wrapped);
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return out;
    }

    /**
     * Копия ixm из очереди/текущего трека в новый browse-элемент с q/r и support_event.
     * teamId/albumId и прочие extras сохраняются (поверх — extraOverrides).
     */
    private static Object wrapForBrowse(Object srcIxm, String mediaId, boolean browsable, boolean playable,
                                        Bundle extraOverrides, Boolean forceFavorite) {
        if (mediaId == null || mediaId.isEmpty()) return null;
        try {
            Object hxm = newHxm();
            if (hxm == null) return null;
            if (srcIxm != null) copyIxmToHxm(srcIxm, hxm);
            setField(hxm, "q", Boolean.valueOf(browsable));
            setField(hxm, "r", Boolean.valueOf(playable));

            Object base = null;
            if (srcIxm != null) {
                try {
                    base = getField(srcIxm, "I");
                } catch (Throwable ignored) {
                }
            }
            Bundle b = base instanceof Bundle ? new Bundle((Bundle) base) : new Bundle();
            if (playable) {
                b.putLong(KEY_SUPPORT_EVENT, SUPPORT_EVENT_ALL);
                if (forceFavorite != null) {
                    boolean liked = forceFavorite.booleanValue();
                    b.putString(KEY_LIKE_STATE, liked ? "liked" : "neutral");
                    b.putBoolean(KEY_LIKE_SUPPORT, true);
                    b.putBoolean(KEY_DISLIKE_SUPPORT, true);
                }
                if (!b.containsKey(KEY_DURATION)) {
                    Object h = null;
                    try {
                        h = getField(srcIxm, "h");
                    } catch (Throwable ignored) {
                    }
                    if (h instanceof Long) b.putLong(KEY_DURATION, ((Long) h).longValue());
                }
            }
            if (extraOverrides != null) b.putAll(extraOverrides);
            setField(hxm, "H", b);

            Object ixm = newIxm(hxm);
            if (ixm == null) return null;
            return newZvm(mediaId, ixm);
        } catch (Throwable t) {
            logError("wrapForBrowse", t);
            return null;
        }
    }

    /** Копирование полей ixm → hxm (с перестановкой H/G/I, см. отчёт §4.1). */
    private static void copyIxmToHxm(Object srcIxm, Object hxm) {
        String[] direct = {
                "a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l", "m", "n", "o", "p",
                "q", "r", "s", "t", "u", "v", "w", "x", "y", "z",
                "A", "B", "C", "D", "E", "F", "G"
        };
        for (int i = 0; i < direct.length; i++) copyField(srcIxm, hxm, direct[i], direct[i]);
        copyField(srcIxm, hxm, "I", "H"); // extras Bundle
        copyField(srcIxm, hxm, "H", "G"); // mediaTypeCompat Integer
        copyField(srcIxm, hxm, "J", "I"); // custom browser actions aki
    }

    private static void copyField(Object src, Object dst, String srcName, String dstName) {
        try {
            Field fs = src.getClass().getField(srcName);
            Field fd = dst.getClass().getField(dstName);
            Object v = fs.get(src);
            if (v == null || fd.getType().isInstance(v)) fd.set(dst, v);
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ рефлексия: конструкторы

    private static Object newHxm() {
        try {
            return cls("hxm").getConstructor().newInstance();
        } catch (Throwable t) {
            logError("newHxm", t);
            return null;
        }
    }

    private static Object newIxm(Object hxm) {
        try {
            Class<?> ixmC = cls("ixm");
            Class<?> hxmC = cls("hxm");
            return ixmC.getConstructor(hxmC).newInstance(hxm);
        } catch (Throwable t) {
            logError("newIxm", t);
            return null;
        }
    }

    private static Object newHeart(boolean liked) {
        try {
            return cls("izh").getConstructor(boolean.class).newInstance(Boolean.valueOf(liked));
        } catch (Throwable t) {
            logError("newHeart", t);
            return null;
        }
    }

    /** zvm(mediaId, qvm.p, null, new uvm(new tvm()), ixm, wvm.d) — как в z0b0.l / y03. */
    private static Object newZvm(String mediaId, Object ixm) {
        try {
            Class<?> zvmC = cls("zvm");
            Class<?> qvmC = cls("qvm");
            Class<?> vvmC = cls("vvm");
            Class<?> uvmC = cls("uvm");
            Class<?> tvmC = cls("tvm");
            Class<?> ixmC = cls("ixm");
            Class<?> wvmC = cls("wvm");
            Object q = qvmC.getField("p").get(null); // у qvm нет своего <init>, берём готовый qvm.p
            Object tvm = tvmC.getConstructor().newInstance();
            Object uvm = uvmC.getConstructor(tvmC).newInstance(tvm);
            Object wvm = wvmC.getField("d").get(null);
            Constructor<?> ctor = zvmC.getConstructor(String.class, qvmC, vvmC, uvmC, ixmC, wvmC);
            return ctor.newInstance(mediaId, q, null, uvm, ixm, wvm);
        } catch (Throwable t) {
            logError("newZvm", t);
            return null;
        }
    }

    private static Object newSwm() {
        try {
            Class<?> swmC = cls("swm");
            return swmC.getConstructor(Bundle.class, boolean.class, boolean.class, boolean.class)
                    .newInstance(Bundle.EMPTY, Boolean.FALSE, Boolean.FALSE, Boolean.FALSE);
        } catch (Throwable t) {
            logError("newSwm", t);
            return null;
        }
    }

    /** wkk(0, elapsedRealtime(), swm, null, zvm, 2) — LibraryResult.ofItem. */
    private static Object itemWkk(Object zvm, Object swm) {
        try {
            Class<?> wkkC = cls("wkk");
            Constructor<?> ctor = wkkC.getConstructor(int.class, long.class, cls("swm"), cls("iwz"),
                    Object.class, int.class);
            return ctor.newInstance(Integer.valueOf(0), Long.valueOf(SystemClock.elapsedRealtime()), swm,
                    null, zvm, Integer.valueOf(2));
        } catch (Throwable t) {
            logError("itemWkk", t);
            return null;
        }
    }

    /** wkk(0, elapsedRealtime(), swm, null, null, 1) — LibraryResult.ofVoid. */
    private static Object voidWkk(Object swm) {
        try {
            Class<?> wkkC = cls("wkk");
            Constructor<?> ctor = wkkC.getConstructor(int.class, long.class, cls("swm"), cls("iwz"),
                    Object.class, int.class);
            return ctor.newInstance(Integer.valueOf(0), Long.valueOf(SystemClock.elapsedRealtime()), swm,
                    null, null, Integer.valueOf(1));
        } catch (Throwable t) {
            logError("voidWkk", t);
            return null;
        }
    }

    private static Object errorWkk() {
        try {
            return cls("wkk").getMethod("b", int.class).invoke(null, Integer.valueOf(-1));
        } catch (Throwable t) {
            logError("errorWkk", t);
            return null;
        }
    }

    private static Object akiR(List<?> items) throws Exception {
        Class<?> akiC = cls("aki");
        return akiC.getMethod("r", java.util.Collection.class).invoke(null, items);
    }

    /** lda.C(Object) → kji (готовый future). */
    private static Object ldaC(Object value) throws Exception {
        return cls("lda").getMethod("C", Object.class).invoke(null, value);
    }

    /** a100.o() → пустой SettableFuture (h7). */
    private static Object newA100() throws Exception {
        return cls("a100").getMethod("o").invoke(null);
    }

    private static void completeA100(Object future, List<?> items, Object swm) {
        try {
            Object wkk = buildChildrenWkk(items, swm);
            if (wkk == null) wkk = errorWkk();
            if (wkk == null) return;
            Method l = cls("h7").getMethod("l", Object.class);
            l.invoke(future, wkk);
        } catch (Throwable t) {
            logError("completeA100", t);
        }
    }

    /** wkk.c(aki.r(items), swm) — список детей; при любой ошибке — пустой список / error-wkk. */
    private static Object buildChildrenWkk(List<?> items, Object swm) {
        try {
            List<?> list = items != null ? items : Collections.emptyList();
            Object aki = akiR(list);
            Object wkk = cls("wkk").getMethod("c", cls("aki"), cls("swm")).invoke(null, aki, swm);
            if (wkk != null) return wkk;
        } catch (Throwable t) {
            logError("buildChildrenWkk", t);
        }
        try {
            Object emptyAki = akiR(Collections.emptyList());
            Object wkk = cls("wkk").getMethod("c", cls("aki"), cls("swm")).invoke(null, emptyAki, swm);
            if (wkk != null) return wkk;
        } catch (Throwable t) {
            logError("buildChildrenWkk/empty", t);
        }
        return errorWkk();
    }

    /** Мгновенный future Lu1l/kji со списком детей. */
    private static Object childrenResult(List<?> items, Object swm) {
        try {
            Object wkk = buildChildrenWkk(items, swm);
            if (wkk == null) return null;
            return ldaC(wkk);
        } catch (Throwable t) {
            logError("childrenResult", t);
            return null;
        }
    }

    /**
     * Сетевой список: если в кэше свежий результат — мгновенный kji; иначе a100, который заполнит
     * фоновый executor (Media3Looper не блокируется на HTTP).
     */
    private static Object cachedChildren(final String key, final long ttlMs, final Loader loader, final Object swm) {
        Object cached = cacheGet(key);
        if (cached instanceof List) return childrenResult((List<?>) cached, swm);

        final Object future;
        try {
            future = newA100();
        } catch (Throwable t) {
            logError("cachedChildren/newA100", t);
            return childrenResult(Collections.emptyList(), swm);
        }
        try {
            EXECUTOR.execute(new Runnable() {
                @Override
                public void run() {
                    List<Object> items = null;
                    try {
                        items = loader.load();
                    } catch (Throwable t) {
                        logError("loader/" + key, t);
                        items = null;
                    }
                    if (items == null) {
                        items = new ArrayList<Object>();
                        cachePut(key, items, TTL_NEGATIVE_MS);
                    } else {
                        cachePut(key, items, items.isEmpty() ? TTL_NEGATIVE_MS : ttlMs);
                    }
                    completeA100(future, items, swm);
                }
            });
        } catch (Throwable t) {
            logError("cachedChildren/execute", t);
            completeA100(future, Collections.emptyList(), swm);
        }
        return future;
    }

    // ------------------------------------------------------------------ кэш

    private static Object cacheGet(String key) {
        try {
            CacheEntry e = CACHE.get(key);
            if (e == null) return null;
            if (SystemClock.elapsedRealtime() > e.expiresAt) {
                CACHE.remove(key);
                return null;
            }
            return e.value;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void cachePut(String key, Object value, long ttlMs) {
        try {
            CACHE.put(key, new CacheEntry(SystemClock.elapsedRealtime() + ttlMs, value));
        } catch (Throwable ignored) {
        }
    }

    private static String tokenKey(String token) {
        if (token == null) return "0";
        return token.length() + ":" + Integer.toHexString(token.hashCode());
    }

    // ============================================================================================
    //  Сеть: Yandex API (короткие таймауты, никогда не бросает)
    // ============================================================================================

    private static String httpGet(String path, String token) {
        return httpGet(path, token, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
    }

    private static String httpGet(String path, String token, int connectMs, int readMs) {
        HttpURLConnection c = null;
        try {
            String url = path.startsWith("http") ? path : API + path;
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod("GET");
            c.setConnectTimeout(connectMs);
            c.setReadTimeout(readMs);
            c.setInstanceFollowRedirects(true);
            c.setUseCaches(false);
            c.setRequestProperty("Accept", "application/json, text/plain, */*");
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("X-Yandex-Music-Client", YM_CLIENT);
            c.setRequestProperty("Accept-Language", "ru");
            if (token != null && !token.isEmpty()) c.setRequestProperty("Authorization", "OAuth " + token);
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) return null;
            InputStream is = c.getInputStream();
            if (is == null) return "";
            StringBuilder sb = new StringBuilder();
            BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"));
            try {
                char[] buf = new char[8192];
                int n;
                while ((n = br.read(buf)) > 0) sb.append(buf, 0, n);
            } finally {
                try {
                    br.close();
                } catch (Throwable ignored) {
                }
            }
            return sb.toString();
        } catch (Throwable t) {
            logW("httpGet failed: " + path + " → " + t.getClass().getSimpleName());
            return null;
        } finally {
            if (c != null) {
                try {
                    c.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** uid: helper.getUid() → waitForUid → кэш → /account/status → /account/about. */
    private static String resolveUid(String token) {
        if (token == null || token.isEmpty()) return "";
        String key = "uid:" + tokenKey(token);
        try {
            String hu = patchUid();
            if (hu != null && hu.matches("\\d+")) {
                cachePut(key, hu, TTL_UID_MS);
                return hu;
            }
        } catch (Throwable ignored) {
        }
        try {
            String wu = patchWaitUid(2000L);
            if (wu != null && wu.matches("\\d+")) {
                cachePut(key, wu, TTL_UID_MS);
                return wu;
            }
        } catch (Throwable ignored) {
        }
        Object cached = cacheGet(key);
        if (cached instanceof String && !((String) cached).isEmpty()) return (String) cached;

        String uid = "";
        JSONObject o = parseObj(httpGet("/account/status", token, LIKED_CONNECT_TIMEOUT_MS, LIKED_READ_TIMEOUT_MS));
        if (o != null) {
            JSONObject result = o.optJSONObject("result");
            JSONObject account = result != null ? result.optJSONObject("account") : null;
            uid = firstDigits(optStr(account, "uid"));
            if (uid.isEmpty()) uid = firstDigits(optStr(result, "uid"));
        }
        if (uid.isEmpty()) {
            JSONObject about = parseObj(httpGet("/account/about", token, LIKED_CONNECT_TIMEOUT_MS, LIKED_READ_TIMEOUT_MS));
            if (about != null) {
                JSONObject result = about.optJSONObject("result");
                uid = firstDigits(optStr(result, "uid"));
                if (uid.isEmpty()) {
                    JSONObject account = result != null ? result.optJSONObject("account") : null;
                    uid = firstDigits(optStr(account, "uid"));
                }
            }
        }
        if (!uid.isEmpty()) {
            cachePut(key, uid, TTL_UID_MS);
            return uid;
        }
        return "";
    }

    /** «Мне нравится»: GET /users/{uid}/playlists/3?rich-tracks=true, fallback /users/{uid}/likes/tracks. */
    private static List<TrackInfo> fetchLikedTracks(String token) {
        try {
            String uid = resolveUid(token);
            if (uid.isEmpty()) {
                logW("liked: uid is empty, cannot load favorites");
                return null;
            }
            String body1 = httpGetWithRetry("/users/" + uid + "/playlists/3?rich-tracks=true", token,
                    LIKED_CONNECT_TIMEOUT_MS, LIKED_READ_TIMEOUT_MS, 2);
            List<TrackInfo> out = parseLikedBody(body1, true);
            if (out != null && !out.isEmpty()) return out;
            String body2 = httpGetWithRetry("/users/" + uid + "/likes/tracks", token,
                    LIKED_CONNECT_TIMEOUT_MS, LIKED_READ_TIMEOUT_MS, 1);
            List<TrackInfo> alt = parseLikedBody(body2, true);
            if (alt != null && !alt.isEmpty()) return alt;
            if (alt == null) {
                String body3 = httpGetWithRetry("/users/" + uid + "/likes/tracks?rich-tracks=true", token,
                        LIKED_CONNECT_TIMEOUT_MS, LIKED_READ_TIMEOUT_MS, 1);
                alt = parseLikedBody(body3, true);
                if (alt != null && !alt.isEmpty()) return alt;
            }
            if (out != null) return out;
            return alt;
        } catch (Throwable t) {
            logError("fetchLikedTracks", t);
            return null;
        }
    }

    private static String httpGetWithRetry(String path, String token, int connectMs, int readMs, int attempts) {
        String res = null;
        int n = attempts < 1 ? 1 : attempts;
        for (int i = 0; i < n; i++) {
            res = httpGet(path, token, connectMs, readMs);
            if (res != null) return res;
            if (i + 1 < n) {
                try {
                    Thread.sleep(350L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return res;
    }

    /** Плейлисты: GET /users/{uid}/playlists?rich-tracks=false&withLikesCount=true, fallback /playlists/list. */
    private static List<PlaylistInfo> fetchPlaylists(String token) {
        try {
            String uid = resolveUid(token);
            if (uid.isEmpty()) return null;
            List<PlaylistInfo> out = parsePlaylistsBody(
                    httpGet("/users/" + uid + "/playlists?rich-tracks=false&withLikesCount=true", token), uid, false);
            if (out != null && !out.isEmpty()) return out;
            List<PlaylistInfo> alt = parsePlaylistsBody(
                    httpGet("/users/" + uid + "/playlists/list", token), uid, true);
            if (alt != null && !alt.isEmpty()) return alt;
            if (out != null) return out;
            return alt;
        } catch (Throwable t) {
            logError("fetchPlaylists", t);
            return null;
        }
    }

    /** Треки плейлиста: GET /users/{owner}/playlists/{kind}?rich-tracks=true, fallback без rich-tracks. */
    private static List<TrackInfo> fetchPlaylistTracks(String token, String owner, String kind) {
        try {
            if (owner == null || owner.isEmpty() || kind == null || kind.isEmpty()) return null;
            List<TrackInfo> out = parsePlaylistTracksBody(
                    httpGet("/users/" + owner + "/playlists/" + kind + "?rich-tracks=true", token));
            if (out != null && !out.isEmpty()) return out;
            List<TrackInfo> alt = parsePlaylistTracksBody(
                    httpGet("/users/" + owner + "/playlists/" + kind, token));
            if (alt != null && !alt.isEmpty()) return alt;
            if (out != null) return out;
            return alt;
        } catch (Throwable t) {
            logError("fetchPlaylistTracks", t);
            return null;
        }
    }

    // ============================================================================================
    //  Разбор JSON (чистые функции; покрыты JVM-тестом)
    // ============================================================================================

    static final class TrackInfo {
        String id = "";
        String title = "";
        String artist = "";
        String album = "";
        String albumId = "";
        String coverUrl = "";
        long durationMs;
        boolean liked;
    }

    static final class PlaylistInfo {
        String ownerUid = "";
        String kind = "";
        String title = "";
        String coverUrl = "";
        int trackCount;

        String id() {
            return ownerUid + ":" + kind;
        }
    }

    static JSONObject parseObj(String s) {
        if (s == null || s.isEmpty()) return null;
        try {
            return new JSONObject(s);
        } catch (Throwable t) {
            return null;
        }
    }

    static String optStr(JSONObject o, String... keys) {
        if (o == null) return "";
        for (int i = 0; i < keys.length; i++) {
            String k = keys[i];
            if (!o.has(k) || o.isNull(k)) continue;
            Object v = o.opt(k);
            if (v != null && v != JSONObject.NULL) {
                String s = String.valueOf(v);
                if (!s.isEmpty() && !"null".equals(s)) return s;
            }
        }
        return "";
    }

    static JSONObject optObj(JSONObject o, String... keys) {
        if (o == null) return null;
        for (int i = 0; i < keys.length; i++) {
            JSONObject x = o.optJSONObject(keys[i]);
            if (x != null) return x;
        }
        return null;
    }

    static int optInt(JSONObject o, int def, String... keys) {
        if (o == null) return def;
        for (int i = 0; i < keys.length; i++) {
            String k = keys[i];
            if (o.has(k) && !o.isNull(k)) {
                try {
                    return (int) Double.parseDouble(String.valueOf(o.opt(k)));
                } catch (Throwable ignored) {
                }
            }
        }
        return def;
    }

    static long optLong(JSONObject o, long def, String... keys) {
        if (o == null) return def;
        for (int i = 0; i < keys.length; i++) {
            String k = keys[i];
            if (o.has(k) && !o.isNull(k)) {
                try {
                    return (long) Double.parseDouble(String.valueOf(o.opt(k)));
                } catch (Throwable ignored) {
                }
            }
        }
        return def;
    }

    static String firstDigits(String s) {
        if (s == null) return "";
        Matcher m = Pattern.compile("(\\d+)").matcher(s);
        return m.find() ? m.group(1) : "";
    }

    /** Нормализация обложки Яндекса: https, размер ~460px (%% → 460x460, /NNNxNNN → /460x460). */
    static String normalizeCover(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        int scheme = s.indexOf("://");
        if (scheme >= 0 && !s.startsWith("http://") && !s.startsWith("https://")) return "";
        if (s.startsWith("//")) s = "https:" + s;
        else if (!s.startsWith("http://") && !s.startsWith("https://")) s = "https://" + s;
        if (s.contains("%%")) s = s.replace("%%", "460x460");
        Matcher m = COVER_SIZE.matcher(s);
        if (m.find()) {
            String prefix = m.group(1) == null ? "" : m.group(1);
            s = s.substring(0, m.start()) + "/" + prefix + "460x460";
        }
        if (s.startsWith("http://")) s = "https://" + s.substring(7);
        if (!s.startsWith("https://")) return "";
        return s;
    }

    static String coverFrom(JSONObject o) {
        if (o == null) return "";
        JSONObject cover = optObj(o, "cover", "covers");
        if (cover != null) {
            String uri = optStr(cover, "uri", "url");
            if (!uri.isEmpty()) return uri;
        }
        JSONArray covers = o.optJSONArray("covers");
        if (covers != null) {
            for (int i = 0; i < covers.length(); i++) {
                JSONObject c = covers.optJSONObject(i);
                if (c != null) {
                    String uri = optStr(c, "uri", "url");
                    if (!uri.isEmpty()) return uri;
                }
            }
        }
        return optStr(o, "coverUri", "cover_uri", "ogImage", "socialImage", "image");
    }

    static TrackInfo parseTrack(JSONObject src, boolean forceLiked) {
        if (src == null) return null;
        JSONObject wrapped = src.optJSONObject("track");
        JSONObject o = wrapped != null ? wrapped : src;

        String idRaw = optStr(o, "id", "realId", "trackId");
        if (idRaw.isEmpty()) idRaw = optStr(src, "id", "realId", "trackId");
        String id = firstDigits(idRaw);
        if (id.isEmpty()) return null;

        TrackInfo t = new TrackInfo();
        t.id = id;
        t.title = optStr(o, "title", "name");
        if (t.title.isEmpty()) t.title = optStr(src, "title");

        StringBuilder artists = new StringBuilder();
        JSONArray ar = o.optJSONArray("artists");
        if (ar != null) {
            for (int i = 0; i < ar.length(); i++) {
                Object a = ar.opt(i);
                String name = "";
                if (a instanceof JSONObject) name = optStr((JSONObject) a, "name", "title");
                else if (a != null && a != JSONObject.NULL) name = String.valueOf(a);
                if (!name.isEmpty()) {
                    if (artists.length() > 0) artists.append(", ");
                    artists.append(name);
                }
            }
        }
        t.artist = artists.toString();

        String cover = optStr(o, "coverUri", "cover_uri");
        JSONArray albums = o.optJSONArray("albums");
        if (albums != null && albums.length() > 0) {
            JSONObject al = albums.optJSONObject(0);
            if (al != null) {
                t.album = optStr(al, "title", "name");
                String aid = optStr(al, "id");
                if (!aid.isEmpty()) t.albumId = firstDigits(aid);
                if (cover.isEmpty()) cover = coverFrom(al);
            }
        }
        if (t.album.isEmpty()) {
            JSONObject albumObj = o.optJSONObject("album");
            if (albumObj != null) {
                t.album = optStr(albumObj, "title", "name");
                if (t.albumId.isEmpty()) t.albumId = firstDigits(optStr(albumObj, "id"));
                if (cover.isEmpty()) cover = coverFrom(albumObj);
            }
        }
        if (t.album.isEmpty()) t.album = optStr(o, "albumTitle");
        if (cover.isEmpty()) cover = coverFrom(o);
        t.coverUrl = normalizeCover(cover);

        t.durationMs = optLong(o, 0L, "durationMs", "duration_ms");
        if (t.durationMs <= 0) {
            long sec = optLong(o, 0L, "duration");
            if (sec > 0) t.durationMs = sec * 1000L;
        }
        boolean liked = o.optBoolean("liked", false);
        if (o.has("likeState")) liked = "liked".equals(optStr(o, "likeState"));
        if (!liked && wrapped != null) {
            liked = src.optBoolean("liked", false);
            if (src.has("likeState")) liked = "liked".equals(optStr(src, "likeState"));
        }
        t.liked = forceLiked || liked;
        return t;
    }

    static List<TrackInfo> parseTracks(JSONArray arr, boolean forceLiked) {
        List<TrackInfo> out = new ArrayList<TrackInfo>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            TrackInfo t = parseTrack(o, forceLiked);
            if (t != null) out.add(t);
        }
        return out;
    }

    /** Ответ /users/{uid}/playlists/3?rich-tracks=true или /users/{uid}/likes/tracks; null — не JSON/ошибка. */
    static List<TrackInfo> parseLikedBody(String body, boolean forceLiked) {
        JSONObject o = parseObj(body);
        if (o == null) return null;
        JSONObject result = o.optJSONObject("result");
        if (result == null) {
            JSONArray arrResult = o.optJSONArray("result");
            if (arrResult != null) return parseTracks(arrResult, forceLiked);
            return null;
        }
        JSONArray arr = result.optJSONArray("tracks");
        if (arr == null) {
            JSONObject lib = result.optJSONObject("library");
            if (lib != null) arr = lib.optJSONArray("tracks");
        }
        if (arr == null) arr = result.optJSONArray("items");
        if (arr == null) return null;
        return parseTracks(arr, forceLiked);
    }

    static PlaylistInfo parsePlaylist(JSONObject o, String fallbackUid) {
        if (o == null) return null;
        String kind = optStr(o, "kind");
        if (kind.isEmpty()) return null;
        PlaylistInfo p = new PlaylistInfo();
        JSONObject owner = o.optJSONObject("owner");
        p.ownerUid = optStr(owner, "uid");
        if (p.ownerUid.isEmpty()) p.ownerUid = fallbackUid == null ? "" : fallbackUid;
        p.kind = kind;
        p.title = optStr(o, "title", "name");
        if (p.title.isEmpty()) p.title = TITLE_PLAYLIST_FALLBACK;
        p.trackCount = optInt(o, 0, "trackCount", "track_count", "tracksCount");
        JSONObject cover = optObj(o, "cover", "covers");
        String uri = cover != null ? optStr(cover, "uri", "url") : "";
        if (uri.isEmpty()) uri = coverFrom(o);
        p.coverUrl = normalizeCover(uri);
        return p;
    }

    /**
     * Ответ /users/{uid}/playlists?rich-tracks=false&withLikesCount=true (result.playlists|items)
     * или /users/{uid}/playlists/list (result — массив). null — не JSON/ошибка.
     */
    static List<PlaylistInfo> parsePlaylistsBody(String body, String fallbackUid, boolean listAtRoot) {
        JSONObject o = parseObj(body);
        if (o == null) return null;
        JSONArray arr = null;
        JSONObject result = o.optJSONObject("result");
        if (result != null) {
            arr = result.optJSONArray("playlists");
            if (arr == null) arr = result.optJSONArray("items");
        }
        if (arr == null && listAtRoot) arr = o.optJSONArray("result");
        if (arr == null) return null;
        List<PlaylistInfo> out = new ArrayList<PlaylistInfo>();
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < arr.length(); i++) {
            PlaylistInfo p = parsePlaylist(arr.optJSONObject(i), fallbackUid);
            if (p == null || p.ownerUid.isEmpty()) continue;
            if (!seen.add(p.id())) continue;
            out.add(p);
        }
        return out;
    }

    /** Ответ /users/{owner}/playlists/{kind}[?rich-tracks=true]: result.tracks. */
    static List<TrackInfo> parsePlaylistTracksBody(String body) {
        JSONObject o = parseObj(body);
        if (o == null) return null;
        JSONObject result = o.optJSONObject("result");
        if (result == null) return null;
        JSONArray arr = result.optJSONArray("tracks");
        if (arr == null) return null;
        return parseTracks(arr, false);
    }

    // ============================================================================================
    //  mediaId-утилиты
    // ============================================================================================

    /** "island:playlist:<owner>:<kind>" → [owner, kind] или null. */
    static String[] parsePlaylistId(String mediaId) {
        if (mediaId == null || !mediaId.startsWith(PLAYLIST_PREFIX)) return null;
        String rest = mediaId.substring(PLAYLIST_PREFIX.length());
        int c = rest.indexOf(':');
        if (c <= 0 || c >= rest.length() - 1) return null;
        String owner = rest.substring(0, c);
        String kind = rest.substring(c + 1);
        if (!PLAYLIST_OWNER.matcher(owner).matches()) return null;
        if (!PLAYLIST_KIND.matcher(kind).matches()) return null;
        return new String[]{owner, kind};
    }

    static String cleanTrackId(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        if (s.matches("\\d+")) return s;
        return firstDigits(s);
    }

    /** Извлечение trackId из нативного/составного mediaId (track_playable_base_prefix_… и т.п.). */
    static String extractTrackIdFromString(String mediaId) {
        if (mediaId == null) return "";
        String s = mediaId.trim();
        if (s.isEmpty()) return "";
        Matcher m = NATIVE_TRACK_PREFIX.matcher(s);
        if (m.find()) return m.group(1);
        if (s.matches("\\d{4,}")) return s;
        m = LONG_DIGITS.matcher(s);
        if (m.find()) return m.group(1);
        return "";
    }

    /** Синтетические id очереди Яндекса — короткие порядковые номера ("1","2",…). */
    static boolean isShortSyntheticId(String mediaId) {
        return mediaId != null && mediaId.matches("\\d{1,4}");
    }

    private static String firstMediaId(List<?> items) {
        for (int i = 0; i < items.size(); i++) {
            Object it = items.get(i);
            if (it == null) continue;
            Object id = null;
            try {
                id = getField(it, "a");
            } catch (Throwable ignored) {
            }
            if (id instanceof String && !((String) id).isEmpty()) return (String) id;
        }
        return "";
    }

    /**
     * Настоящий trackId элемента очереди по его mediaId: сверяем mediaId с таймлайном (nwm)
     * и берём id из модели очереди (z0b0: awm.f[i] → u8s.a() → Track.a).
     */
    private static String trackIdForQueueMediaId(String mediaId) {
        if (mediaId == null || mediaId.isEmpty()) return "";
        try {
            Object twm = session();
            if (twm == null) return "";
            Object player = twm.getClass().getMethod("f").invoke(twm);
            if (player == null) return "";
            Object timeline = null;
            try {
                timeline = player.getClass().getMethod("W").invoke(player);
            } catch (Throwable ignored) {
            }
            if (timeline != null) {
                try {
                    Class<?> v040c = cls("v040");
                    Method hM = timeline.getClass().getMethod("h");
                    Method mM = timeline.getClass().getMethod("m", int.class, v040c, long.class);
                    Object sizeObj = hM.invoke(timeline);
                    int n = sizeObj instanceof Integer ? ((Integer) sizeObj).intValue() : 0;
                    if (n > 2000) n = 2000;
                    for (int i = 0; i < n; i++) {
                        try {
                            Object window = v040c.getConstructor().newInstance();
                            mM.invoke(timeline, Integer.valueOf(i), window, Long.valueOf(0L));
                            Object z = v040c.getField("b").get(window);
                            if (z == null) continue;
                            if (mediaId.equals(getField(z, "a"))) {
                                String tid = queueTrackId(timeline, i);
                                if (!tid.isEmpty()) return tid;
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            // Текущий элемент (lns.L0) — если mediaId совпал с ним.
            try {
                Object cur = player.getClass().getMethod("L0").invoke(player);
                if (cur != null && mediaId.equals(getField(cur, "a"))) {
                    Object idxObj = player.getClass().getMethod("v0").invoke(player);
                    if (idxObj instanceof Integer && timeline != null) {
                        String tid = queueTrackId(timeline, ((Integer) idxObj).intValue());
                        if (!tid.isEmpty()) return tid;
                    }
                }
            } catch (Throwable ignored) {
            }
        } catch (Throwable t) {
            logError("trackIdForQueueMediaId", t);
        }
        return "";
    }

    /** trackId i-го элемента очереди через модель nwm.e (z0b0 → awm.f / b → u8s.a() → Track.a). */
    private static String queueTrackId(Object timeline, int index) {
        try {
            Object model = getField(timeline, "e"); // nwm.e = mwm (обычно z0b0)
            if (model == null) return "";
            Object listObj = null;
            try {
                Object c = getField(model, "c"); // z0b0.c = awm
                if (c != null) listObj = getField(c, "f"); // awm.f = List<u8s>
            } catch (Throwable ignored) {
            }
            if (!(listObj instanceof List)) {
                try {
                    listObj = getField(model, "b"); // z0b0.b = List<u8s>
                } catch (Throwable ignored) {
                }
            }
            if (!(listObj instanceof List)) return "";
            List<?> list = (List<?>) listObj;
            if (index < 0 || index >= list.size()) return "";
            Object u8s = list.get(index);
            if (u8s == null) return "";
            Object track = u8s.getClass().getMethod("a").invoke(u8s);
            if (track == null) return "";
            Object id = getField(track, "a");
            if (id instanceof String && !((String) id).isEmpty()) return (String) id;
        } catch (Throwable ignored) {
        }
        return "";
    }

    // ============================================================================================
    //  Запуск воспроизведения (deeplink в UrlActivity)
    // ============================================================================================

    // ------------------------------------------------------------------ native Yandex playback helpers

    private static final long TIME_UNSET_MS = -9223372036854775807L;

    private static Object playerOf(Object twm) {
        if (twm == null) return null;
        try {
            return twm.getClass().getMethod("f").invoke(twm);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object timelineOf(Object player) {
        if (player == null) return null;
        try {
            return player.getClass().getMethod("W").invoke(player);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object windowZvm(Object timeline, Class<?> v040c, Method mM, int index) throws Exception {
        Object window = v040c.getConstructor().newInstance();
        mM.invoke(timeline, Integer.valueOf(index), window, Long.valueOf(0L));
        return v040c.getField("b").get(window);
    }

    private static int timelineSize(Object timeline) {
        if (timeline == null) return 0;
        try {
            Object n = timeline.getClass().getMethod("h").invoke(timeline);
            return n instanceof Integer ? ((Integer) n).intValue() : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    private static int findQueueIndexByMediaId(Object twm, String mediaId) {
        if (twm == null || mediaId == null || mediaId.isEmpty()) return -1;
        try {
            Object player = playerOf(twm);
            Object timeline = timelineOf(player);
            if (timeline == null) return -1;
            Class<?> v040c = cls("v040");
            Method hM = timeline.getClass().getMethod("h");
            Method mM = timeline.getClass().getMethod("m", int.class, v040c, long.class);
            Object nObj = hM.invoke(timeline);
            int n = nObj instanceof Integer ? ((Integer) nObj).intValue() : 0;
            if (n > 2000) n = 2000;
            for (int i = 0; i < n; i++) {
                try {
                    Object z = windowZvm(timeline, v040c, mM, i);
                    if (z != null && mediaId.equals(getField(z, "a"))) return i;
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            logError("findQueueIndexByMediaId", t);
        }
        return -1;
    }

    private static int findQueueIndexByTrackId(Object twm, String trackId) {
        if (twm == null || trackId == null || trackId.isEmpty()) return -1;
        try {
            Object player = playerOf(twm);
            Object timeline = timelineOf(player);
            if (timeline == null) return -1;
            int n = timelineSize(timeline);
            if (n > 2000) n = 2000;
            for (int i = 0; i < n; i++) {
                try {
                    String tid = queueTrackId(timeline, i);
                    if (trackId.equals(tid)) return i;
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            logError("findQueueIndexByTrackId", t);
        }
        return -1;
    }

    /**
     * Native track switch inside the current Yandex queue: xls.d0(index, TIME_UNSET) sends
     * SetQueuePositionCommand, xls.L(true) sends PlayCommand. No activity launch, no BAL.
     */
    private static boolean playQueueIndex(final Object twm, final int index) {
        if (twm == null || index < 0) return false;
        try {
            Object player = playerOf(twm);
            if (player == null) return false;
            Object timeline = timelineOf(player);
            int n = timelineSize(timeline);
            if (index >= n) return false;
            if (Looper.myLooper() != Looper.getMainLooper()) {
                final boolean[] ok = new boolean[1];
                final Object mLock = new Object();
                // Post to the main looper: Media3/lns player methods should be called from the app thread.
                boolean posted = new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        boolean r = playQueueIndexOnMain(twm, index);
                        synchronized (mLock) {
                            ok[0] = r;
                            mLock.notifyAll();
                        }
                    }
                });
                if (posted) {
                    // Do not block long; the command is queued on the main thread.
                    synchronized (mLock) {
                        try {
                            mLock.wait(800L);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                }
                return posted;
            }
            return playQueueIndexOnMain(twm, index);
        } catch (Throwable t) {
            logError("playQueueIndex", t);
            return false;
        }
    }

    private static boolean playQueueIndexOnMain(Object twm, int index) {
        try {
            Object player = playerOf(twm);
            if (player == null) return false;
            Object timeline = timelineOf(player);
            int n = timelineSize(timeline);
            if (index >= n) return false;
            player.getClass().getMethod("d0", int.class, long.class)
                    .invoke(player, Integer.valueOf(index), Long.valueOf(TIME_UNSET_MS));
            player.getClass().getMethod("L", boolean.class).invoke(player, Boolean.TRUE);
            logI("playQueueIndexOnMain: index=" + index);
            return true;
        } catch (Throwable t) {
            logError("playQueueIndexOnMain", t);
            return false;
        }
    }

    /**
     * Starts an Android Auto style Yandex queue for playlist owner/kind without any UI:
     * builds kr0(m67(owner, kind), false) and launches ezj(q3n, kr0, null, 7) via vca0.w on q3n.c.
     */
    private static boolean launchPlaylistQueue(Object twm, String owner, String kind) {
        if (owner == null || owner.isEmpty() || kind == null || kind.isEmpty()) return false;
        try {
            Object w = twm != null ? twm : session();
            if (w == null) return false;
            Object exm = getField(w, "a"); // twm.a = exm
            Object qwm = exm != null ? getField(exm, "H") : null; // exm.H = qwm
            Object q3n = qwm != null ? getField(qwm, "b") : null; // qwm.b = q3n
            if (q3n == null) return false;
            Class<?> m67c = cls("m67");
            Object m67 = m67c.getConstructor(String.class, String.class).newInstance(owner, kind);
            Object kr0 = cls("kr0").getConstructor(m67c, boolean.class).newInstance(m67, Boolean.FALSE);
            Object ezj = cls("ezj").getConstructor(Object.class, Object.class, cls("kotlin.coroutines.Continuation"), byte.class)
                    .newInstance(q3n, kr0, null, Byte.valueOf((byte) 7));
            Object scope = getField(q3n, "c"); // jr8 (CoroutineScope)
            Method launch = cls("vca0").getMethod("w", cls("f09"), cls("kotlin.coroutines.CoroutineContext"), cls("j09"),
                    cls("kotlin.jvm.functions.Function2"), int.class);
            launch.invoke(null, scope, null, null, ezj, Integer.valueOf(3));
            logI("launchPlaylistQueue: started native queue " + owner + ":" + kind);
            return true;
        } catch (Throwable t) {
            logError("launchPlaylistQueue", t);
            return false;
        }
    }

    private static boolean playTrackFromPlaylist(Object twm, String owner, String kind, String trackId) {
        if (trackId == null || trackId.isEmpty()) return false;
        int idx = findQueueIndexByTrackId(twm, trackId);
        if (idx >= 0 && playQueueIndex(twm, idx)) {
            logI("playTrackFromPlaylist: seek existing queue track=" + trackId + " index=" + idx);
            return true;
        }
        if (!launchPlaylistQueue(twm, owner, kind)) {
            Context ctx = obtainContext(twm);
            if (ctx != null) launchTrack(ctx, trackId);
            return false;
        }
        for (int attempt = 0; attempt < 150; attempt++) {
            try {
                Thread.sleep(120L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
            idx = findQueueIndexByTrackId(twm, trackId);
            if (idx >= 0 && playQueueIndex(twm, idx)) {
                logI("playTrackFromPlaylist: queue " + owner + ":" + kind + " loaded, seek track=" + trackId + " index=" + idx);
                return true;
            }
        }
        logW("playTrackFromPlaylist: timeout playlist=" + owner + ":" + kind + " track=" + trackId);
        // Last-resort fallback (may be blocked by BAL when the app is in background).
        Context ctx = obtainContext(twm);
        if (ctx != null) launchTrack(ctx, trackId);
        return false;
    }

    private static Context obtainContext(Object twm) {
        try {
            Context c = patchContext();
            if (c != null) return c;
        } catch (Throwable ignored) {
        }
        try {
            Object w = twm != null ? twm : session();
            if (w != null) {
                Object exm = getField(w, "a"); // twm.a = exm
                Object ctx = getField(exm, "f"); // androidx.media3.session.j.f = Context
                if (ctx instanceof Context) return (Context) ctx;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * Запуск трека: ACTION_VIEW на https://music.yandex.ru/track/<id> в нашу же UrlActivity
     * (явный компонент; fallback — implicit c setPackage). UrlActivity (singleTask, translucent)
     * обрабатывает deeplink и запускает воспроизведение в Яндекс Музыке.
     */
    static boolean launchTrack(Context ctx, String trackId) {
        if (ctx == null || trackId == null || trackId.isEmpty()) return false;
        String url = TRACK_DEEPLINK + trackId;
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.setClassName(ctx, URL_ACTIVITY_CLASS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            logD("deeplink track " + trackId);
            return true;
        } catch (Throwable t) {
            logW("explicit UrlActivity launch failed: " + t);
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.setPackage(ctx.getPackageName());
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            logD("implicit deeplink track " + trackId);
            return true;
        } catch (Throwable t2) {
            logError("launchTrack", t2);
            return false;
        }
    }

    // ============================================================================================
    //  IslandPatch bridge (рефлексия, чтобы не зависеть от компиляции helper-а)
    // ============================================================================================

    private static Object patchCall(String method) {
        try {
            Class<?> c = Class.forName("com.kolla.ymisland.IslandPatch", false, cl());
            return c.getMethod(method).invoke(null);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String patchToken() {
        Object o = patchCall("getToken");
        return o instanceof String ? (String) o : "";
    }

    private static String patchUid() {
        Object o = patchCall("getUid");
        return o instanceof String ? (String) o : "";
    }

    private static String patchWaitUid(long timeoutMs) {
        try {
            Class<?> c = Class.forName("com.kolla.ymisland.IslandPatch", false, cl());
            Object o = c.getMethod("waitForUid", long.class).invoke(null, Long.valueOf(timeoutMs));
            return o instanceof String ? (String) o : "";
        } catch (Throwable t) {
            return "";
        }
    }

    private static Context patchContext() {
        Object o = patchCall("getAppContext");
        return o instanceof Context ? (Context) o : null;
    }

    private static Object patchSession() {
        return patchCall("getSessionWrapper");
    }

    /** twm: из IslandPatch.getSessionWrapper(), иначе static twm.c[""]. */
    private static Object session() {
        Object t = patchSession();
        if (t != null) return t;
        try {
            Object map = cls("twm").getField("c").get(null);
            if (map instanceof Map) {
                Object v = ((Map<?, ?>) map).get("");
                if (v != null) return v;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    // ============================================================================================
    //  Мелкие утилиты (рефлексия/лог/вызывающие)
    // ============================================================================================

    private static ClassLoader cl() {
        ClassLoader c = IslandBrowse.class.getClassLoader();
        return c != null ? c : ClassLoader.getSystemClassLoader();
    }

    private static Class<?> cls(String name) throws Exception {
        return Class.forName(name, true, cl());
    }

    private static Object getField(Object target, String name) throws Exception {
        if (target == null) return null;
        return target.getClass().getField(name).get(target);
    }

    private static void setField(Object target, String name, Object value) {
        if (target == null) return;
        try {
            target.getClass().getField(name).set(target, value);
        } catch (Throwable t) {
            logError("setField " + name, t);
        }
    }

    private static String callerPackage(Object u0n) {
        if (u0n == null) return "";
        try {
            Object r = u0n.getClass().getMethod("c").invoke(u0n);
            return r instanceof String ? (String) r : "";
        } catch (Throwable t) {
            logW("callerPackage reflection failed: " + t.getClass().getSimpleName() + ": " + t.getMessage());
            return "";
        }
    }

    /** Пакеты из res/xml/android_auto_allowed_callers.xml — им отдаём штатное дерево Яндекса. */
    private static boolean isYandexAllowlistedCaller(String pkg) {
        if (pkg == null) return false;
        String p = pkg.toLowerCase(Locale.ROOT);
        return p.equals("com.google.android.projection.gearhead")
                || p.equals("com.google.android.wearable.app")
                || p.equals("com.google.android.autosimulator")
                || p.equals("com.google.android.googlequicksearchbox")
                || p.equals("com.google.android.carassistant")
                || p.equals("com.yandex.music.sdk.demo");
    }

    /**
     * «Наш» вызывающий (OriginOS Island / vivo и любой не-allowlist клиент).
     *
     * <p>Штатный {@code qwm.a} пускает в дерево Яндекса только allowlist Android Auto (по пакету и
     * подписи); для всех остальных оригинал всё равно возвращает ошибку -6. Поэтому наше дерево
     * отдаём всем, КРОМЕ allowlist-пакетов (они продолжают получать штатное дерево Яндекса), и
     * кроме пустого/неизвестного пакета.</p>
     */
    static boolean isVivoCaller(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        return !isYandexAllowlistedCaller(pkg);
    }

    private static void noteCaller(String where, String pkg, boolean vivo) {
        try {
            String p = pkg == null || pkg.isEmpty() ? "<unknown>" : pkg;
            if (LOGGED_CALLERS.size() < 200 && LOGGED_CALLERS.add(where + "|" + p)) {
                logI(where + ": caller=" + p + " ours=" + vivo);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void logD(String msg) {
        try {
            Log.d(TAG, msg);
        } catch (Throwable ignored) {
        }
    }

    private static void logI(String msg) {
        try {
            Log.i(TAG, msg);
        } catch (Throwable ignored) {
        }
    }

    private static void logW(String msg) {
        try {
            Log.w(TAG, msg);
        } catch (Throwable ignored) {
        }
    }

    private static void logError(String where, Throwable t) {
        try {
            Throwable c = t;
            int guard = 0;
            while (c instanceof java.lang.reflect.InvocationTargetException && ((java.lang.reflect.InvocationTargetException) c).getCause() != null && guard < 8) {
                c = ((java.lang.reflect.InvocationTargetException) c).getCause();
                guard++;
            }
            Log.e(TAG, where + ": " + c.getClass().getSimpleName() + ": " + c.getMessage());
        } catch (Throwable ignored) {
        }
    }
}
