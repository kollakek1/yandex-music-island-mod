package com.kolla.ymisland;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Точка входа прямого smali-мода Яндекс Музыки 2026.12.2 для OriginOS Island.
 *
 * Вызывается из пропатченных smali-методов:
 *   ixm.<init>(Lhxm;)V               -> onBuildMetadata(Object hxm)
 *   twm.<init>(...)V                 -> onSessionCreated(Object twm)
 *   b14.invoke(...) (OAuth-интерцептор)-> onAuthHeader(String "OAuth <token>")
 *
 * Никаких AndroidX/Xposed зависимостей: только android.jar, org.json и рефлексия по
 * обфусцированным классам приложения (hxm/ixm/zvm/twm/exm). Любая ошибка глотается и
 * пишется в logcat с тегом YandexIslandMod, хост-приложение падать не должно.
 */
public final class IslandPatch {
    public static final String TAG = "YandexIslandMod";

    private static final long TICK_MS = 750L;
    private static final long FAIL_RETRY_MS = 10L * 60L * 1000L; // повторный поиск текста для трека не чаще раза в 10 мин
    private static final int LRC_CACHE_MAX = 40;
    private static final long ERROR_LOG_INTERVAL_MS = 5000L;

    private static final String KEY_SUPPORT_EVENT = IslandProtocol.KEY_SUPPORT_EVENT;
    private static final long SUPPORT_EVENT_ALL = IslandProtocol.SUPPORT_EVENT_ALL;
    private static final String KEY_LOOP_MODE = IslandProtocol.KEY_LOOP_MODE;

    // Player.REPEAT_MODE_* (Media3): OFF=0, ONE=1, ALL=2.
    private static final int REPEAT_MODE_OFF = 0;
    private static final int REPEAT_MODE_ONE = 1;
    private static final int REPEAT_MODE_ALL = 2;
    private static final String[] TRACK_ID_EXTRA_KEYS = {
            "originalTrackId",
            "com.yandex.music.media.metadata.track_id",
            "com.yandex.music.media.metadata.trackId",
            "trackId",
            "track_id"
    };

    private IslandPatch() {}

    // ====================================================================== hxm / ixm

    private static final class HxmFields {
        final Class<?> type;
        final boolean ok;
        final Field a, e, h, H, i, j, r;

        private HxmFields(Class<?> type, boolean ok, Field a, Field e, Field h, Field H, Field i, Field j, Field r) {
            this.type = type;
            this.ok = ok;
            this.a = a;
            this.e = e;
            this.h = h;
            this.H = H;
            this.i = i;
            this.j = j;
            this.r = r;
        }

        static HxmFields resolve(Class<?> c) {
            try {
                return new HxmFields(c, true,
                        field(c, "a"), field(c, "e"), field(c, "h"), field(c, "H"),
                        field(c, "i"), field(c, "j"), field(c, "r"));
            } catch (Throwable t) {
                Log.w(TAG, "hxm fields not resolved: " + describe(t));
                return new HxmFields(c, false, null, null, null, null, null, null, null);
            }
        }
    }

    private static volatile HxmFields hxmFields;

    /**
     * Вызывается в самом начале ixm.<init>(Lhxm;)V.
     * 1) copy-on-write в hxm.H: support_event = 4095L (Long) для playable-метаданных;
     * 2) зеркало рейтинга hxm.j = hxm.i (framework RATING читает j, а Яндекс пишет только i).
     */
    public static void onBuildMetadata(Object hxm) {
        try {
            if (hxm == null) return;
            Class<?> c = hxm.getClass();
            HxmFields f = hxmFields;
            if (f == null || f.type != c) {
                synchronized (FIELD_LOCK) {
                    f = hxmFields;
                    if (f == null || f.type != c) {
                        f = HxmFields.resolve(c);
                        hxmFields = f;
                    }
                }
            }
            if (f == null || !f.ok) return;

            // Папки (isPlayable=false) не трогаем.
            if (Boolean.FALSE.equals(f.r.get(hxm))) return;

            Object a = f.a.get(hxm);
            Object e = f.e.get(hxm);
            Object h = f.h.get(hxm);
            Object H = f.H.get(hxm);
            Object i = f.i.get(hxm);
            Object j = f.j.get(hxm);

            // Пустой builder (ixm.K и подобные) не трогаем.
            if (a == null && e == null && h == null && H == null && i == null && j == null) return;

            if (j == null && i != null) {
                f.j.set(hxm, i);
            }

            Bundle old = (H instanceof Bundle) ? (Bundle) H : null;
            int loopMode = currentVivoLoopMode;
            if (old != null) {
                try {
                    Object sv = old.get(KEY_SUPPORT_EVENT);
                    Object lv = old.get(KEY_LOOP_MODE);
                    if (sv instanceof Long && ((Long) sv).longValue() == SUPPORT_EVENT_ALL
                            && lv instanceof Integer && ((Integer) lv).intValue() == loopMode) {
                        return; // уже проставлено — не копируем Bundle повторно
                    }
                } catch (Throwable ignored) {}
            }
            Bundle nb = old != null ? new Bundle(old) : new Bundle();
            nb.putLong(KEY_SUPPORT_EVENT, SUPPORT_EVENT_ALL);
            // OriginPlayer (CooperateController) читает режим повтора только из MediaMetadata.extras.
            nb.putInt(KEY_LOOP_MODE, loopMode);
            f.H.set(hxm, nb);
        } catch (Throwable t) {
            logErrorThrottled("onBuildMetadata", t);
        }
    }

    // ====================================================================== session / ticker

    private static final Object FIELD_LOCK = new Object();
    private static final Object SESSION_LOCK = new Object();
    private static final Object STATE_LOCK = new Object();
    private static final Object TOKEN_LOCK = new Object();

    private static final class Refs {
        final Class<?> twmClass;
        final boolean ok;
        final Field twmA;   // twm.a -> exm
        final Field exmF;   // androidx.media3.session.j.f -> Context
        final Field exmL;   // androidx.media3.session.j.l -> Handler (Media3Looper)
        final Method twmF;  // twm.f() -> xls (lns)
        final Method twmN;  // twm.n(Bundle) -> setSessionExtras
        final Field exmH;   // androidx.media3.session.j.h -> t2n (MediaSessionLegacyStub)
        final Field t2nJ;   // t2n.j -> r2n (мост метаданных legacy-сессии)
        final Field r2nA;   // r2n.a -> последний отправленный ixm (сбрасываем, чтобы форсировать отправку)
        final Method r2nE;  // r2n.E() -> перечитать метаданные и вызвать MediaSession.setMetadata

        private Refs(Class<?> twmClass, boolean ok, Field twmA, Field exmF, Field exmL, Method twmF, Method twmN,
                     Field exmH, Field t2nJ, Field r2nA, Method r2nE) {
            this.twmClass = twmClass;
            this.ok = ok;
            this.twmA = twmA;
            this.exmF = exmF;
            this.exmL = exmL;
            this.twmF = twmF;
            this.twmN = twmN;
            this.exmH = exmH;
            this.t2nJ = t2nJ;
            this.r2nA = r2nA;
            this.r2nE = r2nE;
        }

        static Refs resolve(Class<?> twmClass) {
            try {
                Field twmA = field(twmClass, "a");
                ClassLoader cl = twmClass.getClassLoader();
                Field exmF = null;
                Field exmL = null;
                Field exmH = null;
                Field t2nJ = null;
                Field r2nA = null;
                Method r2nE = null;

                Class<?> exmClass = null;
                try {
                    exmClass = Class.forName("exm", false, cl);
                } catch (Throwable ignored) {}
                if (exmClass != null) {
                    try { exmF = findField(exmClass, "f"); } catch (Throwable ignored) {}
                    try { exmL = findField(exmClass, "l"); } catch (Throwable ignored) {}
                    try {
                        exmH = findField(exmClass, "h");
                        t2nJ = findField(exmH.getType(), "j");
                        Class<?> r2nClass = t2nJ.getType();
                        r2nA = findField(r2nClass, "a");
                        r2nE = r2nClass.getMethod("E");
                        try { r2nE.setAccessible(true); } catch (Throwable ignored) {}
                    } catch (Throwable ignored) {}
                }
                if (exmF == null || exmL == null) {
                    try {
                        Class<?> jc = Class.forName("androidx.media3.session.j", false, cl);
                        if (exmF == null) exmF = findField(jc, "f");
                        if (exmL == null) exmL = findField(jc, "l");
                    } catch (Throwable ignored) {}
                }

                Method f = twmClass.getMethod("f");
                Method n = twmClass.getMethod("n", Bundle.class);
                try { f.setAccessible(true); } catch (Throwable ignored) {}
                try { n.setAccessible(true); } catch (Throwable ignored) {}
                return new Refs(twmClass, true, twmA, exmF, exmL, f, n, exmH, t2nJ, r2nA, r2nE);
            } catch (Throwable t) {
                Log.w(TAG, "session refs not resolved: " + describe(t));
                return new Refs(twmClass, false, null, null, null, null, null, null, null, null, null);
            }
        }
    }

    private static final class ItemFields {
        final Class<?> type;
        final boolean ok;
        final Field a; // mediaId
        final Field d; // ixm metadata

        private ItemFields(Class<?> type, boolean ok, Field a, Field d) {
            this.type = type;
            this.ok = ok;
            this.a = a;
            this.d = d;
        }

        static ItemFields resolve(Class<?> c) {
            try {
                return new ItemFields(c, true, field(c, "a"), field(c, "d"));
            } catch (Throwable t) {
                Log.w(TAG, "zvm fields not resolved: " + describe(t));
                return new ItemFields(c, false, null, null);
            }
        }
    }

    private static final class MetaFields {
        final Class<?> type;
        final boolean ok;
        final Field a; // title
        final Field b; // artist
        final Field h; // durationMs (Long, часто null)
        final Field I; // extras Bundle

        private MetaFields(Class<?> type, boolean ok, Field a, Field b, Field h, Field I) {
            this.type = type;
            this.ok = ok;
            this.a = a;
            this.b = b;
            this.h = h;
            this.I = I;
        }

        static MetaFields resolve(Class<?> c) {
            try {
                return new MetaFields(c, true, field(c, "a"), field(c, "b"), field(c, "h"), field(c, "I"));
            } catch (Throwable t) {
                Log.w(TAG, "ixm fields not resolved: " + describe(t));
                return new MetaFields(c, false, null, null, null, null);
            }
        }
    }

    private static volatile WeakReference<Object> sessionRef;
    private static volatile Refs refs;
    private static volatile Context appContext;
    private static volatile Method playerL0Method;
    private static volatile Method playerFMethod;  // xls.f() -> getRepeatMode()
    private static volatile Method playerW0Method; // xls.w0(int) -> setRepeatMode(int)
    private static volatile ItemFields itemFields;
    private static volatile MetaFields metaFields;

    /** Текущий режим петли в терминах OriginPlayer (1=all, 2=one, 3=off/shuffle). */
    private static volatile int currentVivoLoopMode = IslandProtocol.LOOP_MODE_OFF;
    /** Последний режим, про который OriginPlayer уже уведомлён (только session looper). */
    private static int lastReportedLoopMode = -1;

    private static Thread tickerThread;
    private static volatile boolean tickerRunning;
    private static final AtomicBoolean POLL_PENDING = new AtomicBoolean(false);

    private static volatile String currentMediaId = "";
    private static volatile String currentTrackSig = "";
    private static volatile String currentTitle = "";
    private static volatile String currentArtist = "";
    private static volatile long currentDurationMs = 0L;
    private static volatile String currentLrc = "";
    private static long lastLrcPushAt = 0L; // guarded by STATE_LOCK
    private static final LinkedHashMap<String, String> lrcCache =
            new LinkedHashMap<String, String>(32, 0.75f, true) {
                private static final long serialVersionUID = 1L;

                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > LRC_CACHE_MAX;
                }
            }; // guarded by STATE_LOCK
    private static final HashMap<String, Long> failedAtMs = new HashMap<String, Long>(); // guarded by STATE_LOCK
    private static ExecutorService searchExecutor; // guarded by STATE_LOCK

    /**
     * Вызывается в конце twm.<init>(...)V (после this.a = new exm(...)).
     * Сохраняет сессию, достаёт Context и Handler Media3Looper, запускает фоновый тикер.
     */
    public static void onSessionCreated(Object twm) {
        try {
            if (twm == null) return;
            boolean started = false;
            synchronized (SESSION_LOCK) {
                sessionRef = new WeakReference<Object>(twm);
                Class<?> cls = twm.getClass();
                if (refs == null || refs.twmClass != cls) {
                    refs = Refs.resolve(cls);
                }
                if (appContext == null) {
                    Context ctx = readContext(twm, refs);
                    if (ctx != null) appContext = appContextOf(ctx);
                }
                // Новая сессия: заставим тикер заново отправить lrc_change (пустой + кэш/поиск).
                synchronized (STATE_LOCK) {
                    currentMediaId = "";
                    currentTrackSig = "";
                    currentLrc = "";
                    lastLrcPushAt = 0L;
                }
                if (refs != null && refs.ok) {
                    started = startTickerLocked();
                }
            }
            Log.i(TAG, "onSessionCreated: session captured (startedTicker=" + started
                    + ", context=" + (appContext != null) + ")");
        } catch (Throwable t) {
            logErrorThrottled("onSessionCreated", t);
        }
    }

    private static boolean startTickerLocked() {
        if (tickerThread != null && tickerThread.isAlive()) return false;
        tickerRunning = true;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                tickerLoop();
            }
        }, "YandexIslandTicker");
        t.setDaemon(true);
        tickerThread = t;
        t.start();
        return true;
    }

    private static void tickerLoop() {
        Log.i(TAG, "ticker started (interval=" + TICK_MS + " ms)");
        while (tickerRunning) {
            try {
                if (POLL_PENDING.compareAndSet(false, true)) {
                    boolean ok = runOnSessionLooper(POLL_TASK);
                    if (!ok) POLL_PENDING.set(false);
                }
            } catch (Throwable t) {
                POLL_PENDING.set(false);
                logErrorThrottled("ticker", t);
            }
            try {
                Thread.sleep(TICK_MS);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private static final Runnable POLL_TASK = new Runnable() {
        @Override
        public void run() {
            try {
                pollOnLooper();
            } catch (Throwable t) {
                logErrorThrottled("poll", unwrap(t));
            } finally {
                POLL_PENDING.set(false);
            }
        }
    };

    private static void pollOnLooper() {
        Object twm = getSessionWrapper();
        if (twm == null) return;
        Refs r = ensureRefs(twm);
        if (r == null || !r.ok) return;

        // Синхронизация режима повтора с OriginPlayer (MediaMetadata.extras -> LOOP_MODE).
        try {
            syncLoopMode();
        } catch (Throwable t) {
            logErrorThrottled("syncLoopMode", unwrap(t));
        }

        String mediaId = "";
        String title = "";
        String artist = "";
        long durationMs = 0L;
        String candidateTrackId = "";
        try {
            Object player = r.twmF.invoke(twm);
            if (player == null) return;
            Method l0 = getPlayerL0Method(player);
            if (l0 == null) return;
            Object item = l0.invoke(player);
            if (item == null) {
                synchronized (STATE_LOCK) {
                    if (!currentMediaId.isEmpty()) {
                        Log.i(TAG, "no current media item");
                    }
                    currentMediaId = "";
                    currentTrackSig = "";
                    currentLrc = "";
                    lastLrcPushAt = 0L;
                }
                return;
            }
            ItemFields zf = itemFields;
            if (zf == null || zf.type != item.getClass()) {
                zf = ItemFields.resolve(item.getClass());
                itemFields = zf;
            }
            if (!zf.ok) return;
            Object idObj = zf.a.get(item);
            mediaId = idObj instanceof String ? (String) idObj : "";
            Object meta = zf.d.get(item);
            if (meta != null) {
                MetaFields mf = metaFields;
                if (mf == null || mf.type != meta.getClass()) {
                    mf = MetaFields.resolve(meta.getClass());
                    metaFields = mf;
                }
                if (mf.ok) {
                    Object t = mf.a.get(meta);
                    if (t != null) title = t.toString();
                    Object ar = mf.b.get(meta);
                    if (ar != null) artist = ar.toString();
                    Object ex = mf.I.get(meta);
                    if (ex instanceof Bundle) {
                        Bundle eb = (Bundle) ex;
                        long d = bundleGetLong(eb, IslandProtocol.YM_DURATION, -1L);
                        if (d > 0) durationMs = d;
                        candidateTrackId = pickTrackId(eb);
                    }
                    if (durationMs <= 0) {
                        Object hv = mf.h.get(meta);
                        if (hv instanceof Long) durationMs = ((Long) hv).longValue();
                    }
                }
            }
        } catch (Throwable t) {
            logErrorThrottled("poll.read", unwrap(t));
            return;
        }

        // mediaId (playableId) может повторяться у разных треков (счётчик «1», «2», …),
        // поэтому идентичность трека для кэша/смены трека — mediaId + title + artist + duration.
        String sig = makeTrackSig(mediaId, title, artist, durationMs);
        String sendEmptyFor = null;
        String sendCached = null;
        String sendResend = null;
        long now = SystemClock.elapsedRealtime();
        synchronized (STATE_LOCK) {
            currentTitle = title;
            currentArtist = artist;
            currentDurationMs = durationMs;
            if (sig.equals(currentTrackSig)) {
                if (mediaId.isEmpty()) return;
                if (!currentLrc.isEmpty() && now - lastLrcPushAt >= IslandProtocol.LRC_RESEND_MS) {
                    lastLrcPushAt = now;
                    sendResend = currentLrc;
                }
            } else {
                currentMediaId = mediaId;
                currentTrackSig = sig;
                currentLrc = "";
                lastLrcPushAt = 0L;
                if (!mediaId.isEmpty()) {
                    sendEmptyFor = mediaId;
                    String cached = lrcCache.get(sig);
                    if (cached != null && !cached.isEmpty()) {
                        currentLrc = cached;
                        lastLrcPushAt = now;
                        sendCached = cached;
                    } else {
                        Long failedAt = failedAtMs.get(sig);
                        if (failedAt == null || now - failedAt.longValue() >= FAIL_RETRY_MS) {
                            scheduleSearchLocked(sig, mediaId, title, artist, durationMs, candidateTrackId);
                        }
                    }
                }
            }
        }
        // На смену трека всегда шлём пустой lyric (сброс старого текста), затем кэш/переотправку.
        if (sendEmptyFor != null) sendLrc(sendEmptyFor, "");
        if (sendCached != null) sendLrc(sendEmptyFor, sendCached);
        if (sendResend != null) sendLrc(mediaId, sendResend);
    }

    // ====================================================================== repeat / loop mode (OriginPlayer)

    private static int repeatToVivoLoopMode(int repeatMode) {
        if (repeatMode == REPEAT_MODE_ALL) return IslandProtocol.LOOP_MODE_ALL;
        if (repeatMode == REPEAT_MODE_ONE) return IslandProtocol.LOOP_MODE_ONE;
        return IslandProtocol.LOOP_MODE_OFF;
    }

    private static Method getPlayerFMethod(Object player) {
        Method f = playerFMethod;
        if (f != null && f.getDeclaringClass().isInstance(player)) return f;
        try {
            f = player.getClass().getMethod("f");
            try { f.setAccessible(true); } catch (Throwable ignored) {}
            playerFMethod = f;
            return f;
        } catch (Throwable t) {
            logErrorThrottled("resolve f()", t);
            return null;
        }
    }

    private static Method getPlayerW0Method(Object player) {
        Method w0 = playerW0Method;
        if (w0 != null && w0.getDeclaringClass().isInstance(player)) return w0;
        try {
            w0 = player.getClass().getMethod("w0", int.class);
            try { w0.setAccessible(true); } catch (Throwable ignored) {}
            playerW0Method = w0;
            return w0;
        } catch (Throwable t) {
            logErrorThrottled("resolve w0(int)", t);
            return null;
        }
    }

    /**
     * Вызывается из t2n.n(String, Bundle) — обработчика кастомных действий legacy MediaSession.
     * OriginPlayer (com.vivo.musicwidgetmix, CooperateController.N) шлёт
     * action="vivomusicmix.media.action.PLAY_MODE" с int extra "vivomusicmix.media.metadata.LOOP_MODE"
     * (1=Repeat all, 2=Repeat one, 3=Shuffle). Возвращает true, если действие обработано.
     */
    public static boolean onVivoCustomAction(String action, Bundle extras) {
        try {
            if (!IslandProtocol.ACTION_PLAY_MODE.equals(action)) return false;
            int vivoMode = 0;
            if (extras != null) {
                try { vivoMode = extras.getInt(KEY_LOOP_MODE, 0); } catch (Throwable ignored) {}
            }
            final int repeatMode;
            if (vivoMode == IslandProtocol.LOOP_MODE_ALL) {
                repeatMode = REPEAT_MODE_ALL;
            } else if (vivoMode == IslandProtocol.LOOP_MODE_ONE) {
                repeatMode = REPEAT_MODE_ONE;
            } else if (vivoMode == IslandProtocol.LOOP_MODE_OFF) {
                repeatMode = REPEAT_MODE_OFF;
            } else {
                Log.w(TAG, "vivo PLAY_MODE: unknown loopMode=" + vivoMode);
                return true;
            }
            Log.i(TAG, "vivo PLAY_MODE loopMode=" + vivoMode + " -> setRepeatMode(" + repeatMode + ")");
            boolean posted = runOnSessionLooper(new Runnable() {
                @Override
                public void run() {
                    applyRepeatModeOnLooper(repeatMode);
                }
            });
            if (!posted) Log.w(TAG, "vivo PLAY_MODE: failed to run on session looper");
            return true;
        } catch (Throwable t) {
            logErrorThrottled("onVivoCustomAction", t);
            return false;
        }
    }

    private static void applyRepeatModeOnLooper(final int repeatMode) {
        try {
            Object twm = getSessionWrapper();
            if (twm == null) {
                Log.w(TAG, "applyRepeatMode: no session");
                return;
            }
            Refs r = ensureRefs(twm);
            if (r == null || !r.ok) return;
            Object player = r.twmF.invoke(twm);
            if (player == null) {
                Log.w(TAG, "applyRepeatMode: no player");
                return;
            }
            Method w0 = getPlayerW0Method(player);
            if (w0 == null) {
                Log.w(TAG, "applyRepeatMode: w0(int) not found");
                return;
            }
            w0.invoke(player, repeatMode);
            Log.i(TAG, "setRepeatMode(" + repeatMode + ") invoked on SessionPlayerAdapter");
            // Состояние Яндекса обновляется асинхронно (Ynison); несколько отложенных проверок,
            // чтобы быстрее отправить OriginPlayer свежий LOOP_MODE.
            Handler h = getSessionHandler(twm, r);
            if (h == null) return;
            final Runnable sync = new Runnable() {
                @Override
                public void run() {
                    try {
                        syncLoopMode();
                    } catch (Throwable t) {
                        logErrorThrottled("syncLoopMode.delayed", unwrap(t));
                    }
                }
            };
            h.postDelayed(sync, 150L);
            h.postDelayed(sync, 500L);
            h.postDelayed(sync, 1200L);
        } catch (Throwable t) {
            logErrorThrottled("applyRepeatMode", unwrap(t));
        }
    }

    /**
     * Читает фактический repeat mode плеера (xls.f()), обновляет MediaMetadata.extras текущего
     * MediaItem (ixm.I -> KEY_LOOP_MODE) и при изменении форсирует переотправку метаданных в
     * legacy MediaSession (r2n.E -> MediaSession.setMetadata -> onMetadataChanged у OriginPlayer).
     * Выполняется на session looper.
     */
    private static void syncLoopMode() {
        Object twm = getSessionWrapper();
        if (twm == null) return;
        Refs r = ensureRefs(twm);
        if (r == null || !r.ok) return;
        Object player;
        try {
            player = r.twmF.invoke(twm);
        } catch (Throwable t) {
            logErrorThrottled("syncLoopMode.player", unwrap(t));
            return;
        }
        if (player == null) return;
        Method fm = getPlayerFMethod(player);
        if (fm == null) return;
        int repeatMode;
        try {
            Object v = fm.invoke(player);
            repeatMode = v instanceof Integer ? ((Integer) v).intValue() : REPEAT_MODE_OFF;
        } catch (Throwable t) {
            logErrorThrottled("syncLoopMode.repeat", unwrap(t));
            return;
        }
        int vivoMode = repeatToVivoLoopMode(repeatMode);
        currentVivoLoopMode = vivoMode;

        Object meta = null;
        try {
            Method l0 = getPlayerL0Method(player);
            if (l0 != null) {
                Object item = l0.invoke(player);
                if (item != null) {
                    ItemFields zf = itemFields;
                    if (zf == null || zf.type != item.getClass()) {
                        zf = ItemFields.resolve(item.getClass());
                        itemFields = zf;
                    }
                    if (zf.ok) meta = zf.d.get(item);
                }
            }
        } catch (Throwable t) {
            logErrorThrottled("syncLoopMode.item", unwrap(t));
        }
        // Очередь ещё пуста: сообщать OriginPlayer нечего (режим запомнен для onBuildMetadata).
        if (meta == null) return;

        boolean extrasChanged = false;
        MetaFields mf = metaFields;
        if (mf == null || mf.type != meta.getClass()) {
            mf = MetaFields.resolve(meta.getClass());
            metaFields = mf;
        }
        if (mf.ok) {
            try {
                Object ex = mf.I.get(meta);
                if (ex instanceof Bundle) {
                    Bundle eb = (Bundle) ex;
                    int old = Integer.MIN_VALUE;
                    try { old = eb.getInt(KEY_LOOP_MODE, Integer.MIN_VALUE); } catch (Throwable ignored) {}
                    if (old != vivoMode) {
                        eb.putInt(KEY_LOOP_MODE, vivoMode);
                        extrasChanged = true;
                    }
                }
            } catch (Throwable t) {
                logErrorThrottled("syncLoopMode.extras", t);
            }
        }

        boolean modeChanged = vivoMode != lastReportedLoopMode;
        if (modeChanged || extrasChanged) {
            lastReportedLoopMode = vivoMode;
            refreshLegacyMetadataOnLooper(twm, r);
            Log.i(TAG, "loop mode synced: repeat=" + repeatMode + " vivo=" + vivoMode
                    + " (modeChanged=" + modeChanged + ", extrasChanged=" + extrasChanged + ")");
        }
    }

    /** Форсирует r2n.E() — переотправку MediaMetadata в framework MediaSession (onMetadataChanged). */
    private static void refreshLegacyMetadataOnLooper(Object twm, Refs r) {
        try {
            if (twm == null || r == null || !r.ok) return;
            if (r.twmA == null || r.exmH == null || r.t2nJ == null || r.r2nA == null || r.r2nE == null) {
                Log.w(TAG, "refreshLegacyMetadata: legacy-stub refs unavailable");
                return;
            }
            Object exm = r.twmA.get(twm);
            if (exm == null) return;
            Object legacyStub = r.exmH.get(exm);
            if (legacyStub == null) return;
            Object bridge = r.t2nJ.get(legacyStub);
            if (bridge == null) return;
            // r2n.E() сравнивает текущий ixm с последним отправленным (equals игнорирует extras),
            // поэтому сбрасываем кэш, иначе метод выйдет без setMetadata.
            r.r2nA.set(bridge, null);
            r.r2nE.invoke(bridge);
        } catch (Throwable t) {
            logErrorThrottled("refreshLegacyMetadata", unwrap(t));
        }
    }

    private static String makeTrackSig(String mediaId, String title, String artist, long durationMs) {
        return (mediaId == null ? "" : mediaId) + '\u0001'
                + (title == null ? "" : title.trim()) + '\u0001'
                + (artist == null ? "" : artist.trim()) + '\u0001'
                + durationMs;
    }

    private static Method getPlayerL0Method(Object player) {
        Method l0 = playerL0Method;
        if (l0 != null && l0.getDeclaringClass().isInstance(player)) return l0;
        try {
            l0 = player.getClass().getMethod("L0");
            try { l0.setAccessible(true); } catch (Throwable ignored) {}
            playerL0Method = l0;
            return l0;
        } catch (Throwable t) {
            logErrorThrottled("resolve L0", t);
            return null;
        }
    }

    private static long bundleGetLong(Bundle b, String key, long def) {
        try {
            if (b != null && b.containsKey(key)) {
                Object v = b.get(key);
                if (v instanceof Long) return ((Long) v).longValue();
                if (v instanceof Integer) return ((Integer) v).longValue();
                if (v instanceof Number) return ((Number) v).longValue();
            }
        } catch (Throwable ignored) {}
        return def;
    }

    private static String pickTrackId(Bundle eb) {
        if (eb == null) return "";
        for (String k : TRACK_ID_EXTRA_KEYS) {
            try {
                Object v = eb.get(k);
                if (v instanceof String) {
                    String s = ((String) v).trim();
                    if (s.matches("\\d+")) return s;
                } else if (v instanceof Number) {
                    long n = ((Number) v).longValue();
                    if (n > 0) return String.valueOf(n);
                }
            } catch (Throwable ignored) {}
        }
        return "";
    }

    private static void scheduleSearchLocked(final String sig, final String mediaId, final String title,
                                             final String artist, final long durationMs, final String candidateTrackId) {
        if (searchExecutor == null) {
            final AtomicInteger seq = new AtomicInteger(1);
            searchExecutor = Executors.newFixedThreadPool(2, new ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "YandexIslandLyrics-" + seq.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                }
            });
        }
        searchExecutor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    boolean stillNeeded;
                    synchronized (STATE_LOCK) {
                        stillNeeded = sig.equals(currentTrackSig) && !lrcCache.containsKey(sig);
                    }
                    if (!stillNeeded) return;
                    Log.i(TAG, "lyrics search: \"" + title + "\" / \"" + artist + "\" (" + durationMs + " ms)");
                    LyricsFallback.Result res = findLyrics(title, artist, durationMs, candidateTrackId);
                    String lrc = (res == null || res.lrc == null) ? "" : Lrc.normalizeSynced(res.lrc);
                    if (!lrc.isEmpty()) {
                        synchronized (STATE_LOCK) {
                            lrcCache.put(sig, lrc);
                            failedAtMs.remove(sig);
                        }
                        Log.i(TAG, "lyrics found: source=" + res.source + " len=" + lrc.length());
                        deliverLyrics(sig, mediaId, lrc);
                    } else {
                        synchronized (STATE_LOCK) {
                            failedAtMs.put(sig, SystemClock.elapsedRealtime());
                            if (failedAtMs.size() > 300) failedAtMs.clear();
                        }
                        Log.i(TAG, "lyrics not found for mediaId=" + mediaId);
                    }
                } catch (Throwable t) {
                    logErrorThrottled("lyricsSearch", unwrap(t));
                    try {
                        synchronized (STATE_LOCK) {
                            failedAtMs.put(sig, SystemClock.elapsedRealtime());
                        }
                    } catch (Throwable ignored) {}
                }
            }
        });
    }

    private static LyricsFallback.Result findLyrics(String title, String artist, long durationMs, String candidateTrackId) {
        String token = authToken;
        boolean hasCandidate = candidateTrackId != null && candidateTrackId.matches("\\d+");
        if (token != null && !token.isEmpty() && (hasCandidate || (title != null && !title.isEmpty()))) {
            try {
                String trackId = hasCandidate ? candidateTrackId : YandexLyrics.findTrackIdBySearch(title, artist, durationMs);
                if (trackId != null && trackId.matches("\\d+")) {
                    String lrc = YandexLyrics.getLyricsLrc(token, trackId, durationMs);
                    if (!lrc.isEmpty()) return new LyricsFallback.Result(lrc, "Yandex");
                }
            } catch (Throwable t) {
                Log.w(TAG, "yandex lyrics error: " + describe(t));
            }
        }
        try {
            return LyricsFallback.find(artist, title, durationMs);
        } catch (Throwable t) {
            Log.w(TAG, "fallback lyrics error: " + describe(t));
            return null;
        }
    }

    private static void deliverLyrics(final String sig, final String mediaId, final String lrc) {
        runOnSessionLooper(new Runnable() {
            @Override
            public void run() {
                boolean stillCurrent;
                synchronized (STATE_LOCK) {
                    stillCurrent = sig.equals(currentTrackSig) && mediaId.equals(currentMediaId);
                    if (stillCurrent) {
                        currentLrc = lrc;
                        lastLrcPushAt = SystemClock.elapsedRealtime();
                    }
                }
                if (stillCurrent) sendLrc(mediaId, lrc);
            }
        });
    }

    private static void sendLrc(final String mediaId, final String lrc) {
        try {
            final Object twm = getSessionWrapper();
            if (twm == null) return;
            final Refs r = ensureRefs(twm);
            if (r == null || !r.ok || r.twmN == null) return;
            final Bundle extras = IslandProtocol.lrcExtras(mediaId, lrc);
            final Method nMethod = r.twmN;
            Handler handler = getSessionHandler(twm, r);
            Runnable task = new Runnable() {
                @Override
                public void run() {
                    Object s = getSessionWrapper();
                    if (s == null) s = twm;
                    try {
                        nMethod.invoke(s, extras);
                        Log.d(TAG, "sent lrc_change mediaId=" + mediaId + " lyricLen=" + (lrc == null ? 0 : lrc.length()));
                    } catch (Throwable t) {
                        logErrorThrottled("twm.n", unwrap(t));
                    }
                }
            };
            if (handler != null) {
                Looper my = Looper.myLooper();
                if (my != null && my == handler.getLooper()) {
                    task.run();
                } else if (!handler.post(task)) {
                    Log.w(TAG, "sendLrc: handler.post returned false (looper quit?)");
                }
            } else {
                Log.w(TAG, "sendLrc: no Media3 handler, calling directly");
                task.run();
            }
        } catch (Throwable t) {
            logErrorThrottled("sendLrc", unwrap(t));
        }
    }

    // ====================================================================== reflection helpers

    private static Refs ensureRefs(Object twm) {
        if (twm == null) return null;
        Class<?> c = twm.getClass();
        Refs r = refs;
        if (r != null && r.twmClass == c) return r;
        synchronized (SESSION_LOCK) {
            r = refs;
            if (r == null || r.twmClass != c) {
                r = Refs.resolve(c);
                refs = r;
            }
            return r;
        }
    }

    private static boolean runOnSessionLooper(Runnable task) {
        try {
            Object twm = getSessionWrapper();
            Handler h = null;
            if (twm != null) {
                Refs r = ensureRefs(twm);
                if (r != null && r.ok) h = getSessionHandler(twm, r);
            }
            if (h != null) {
                Looper my = Looper.myLooper();
                if (my != null && my == h.getLooper()) {
                    task.run();
                    return true;
                }
                return h.post(task);
            }
            task.run();
            return true;
        } catch (Throwable t) {
            logErrorThrottled("runOnSessionLooper", unwrap(t));
            try { task.run(); return true; } catch (Throwable ignored) { return false; }
        }
    }

    private static Handler getSessionHandler(Object twm, Refs r) {
        try {
            if (twm == null || r == null || !r.ok || r.twmA == null || r.exmL == null) return null;
            Object exm = r.twmA.get(twm);
            if (exm == null) return null;
            Object h = r.exmL.get(exm);
            return h instanceof Handler ? (Handler) h : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Context readContext(Object twm, Refs r) {
        try {
            if (twm == null || r == null || !r.ok || r.twmA == null || r.exmF == null) return null;
            Object exm = r.twmA.get(twm);
            if (exm == null) return null;
            Object ctx = r.exmF.get(exm);
            return ctx instanceof Context ? (Context) ctx : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Context appContextOf(Context ctx) {
        try {
            Context app = ctx.getApplicationContext();
            return app != null ? app : ctx;
        } catch (Throwable t) {
            return ctx;
        }
    }

    private static Field field(Class<?> c, String name) throws NoSuchFieldException {
        Field f = c.getDeclaredField(name);
        try { f.setAccessible(true); } catch (Throwable ignored) {}
        return f;
    }

    private static Field findField(Class<?> c, String name) throws NoSuchFieldException {
        Class<?> cur = c;
        while (cur != null) {
            try {
                return field(cur, name);
            } catch (NoSuchFieldException e) {
                cur = cur.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name + " in " + c.getName());
    }

    private static Throwable unwrap(Throwable t) {
        if (t instanceof InvocationTargetException) {
            Throwable c = ((InvocationTargetException) t).getTargetException();
            if (c != null) return c;
        }
        return t;
    }

    private static String describe(Throwable t) {
        if (t == null) return "null";
        Throwable u = unwrap(t);
        return u.getClass().getSimpleName() + ": " + u.getMessage();
    }

    private static final AtomicLong LAST_ERROR_LOG_AT = new AtomicLong(0L);

    private static void logErrorThrottled(String where, Throwable t) {
        try {
            long now = SystemClock.elapsedRealtime();
            long prev = LAST_ERROR_LOG_AT.get();
            if (prev != 0L && now - prev < ERROR_LOG_INTERVAL_MS) return;
            if (!LAST_ERROR_LOG_AT.compareAndSet(prev, now)) return;
        } catch (Throwable ignored) {}
        try {
            Log.w(TAG, where + " failed: " + describe(t));
        } catch (Throwable ignored) {}
    }

    // ====================================================================== OAuth token / uid

    private static volatile String authToken = "";
    private static volatile String uid = "";
    private static Thread uidThread;
    private static String uidResolvingFor = "";
    private static String uidResolvedFor = "";
    private static long uidAttemptAt = 0L;

    /**
     * Вызывается из b14 (OAuth-интерцептор) со строкой "OAuth <token>".
     * Сохраняет токен и асинхронно резолвит uid через api.music.yandex.net/account/status.
     */
    public static void onAuthHeader(String header) {
        try {
            if (header == null) return;
            String h = header.trim();
            String token;
            if (h.length() > 6 && h.regionMatches(true, 0, "OAuth ", 0, 6)) {
                token = h.substring(6).trim();
            } else {
                token = h;
            }
            if (token.isEmpty()) return;
            if (token.equals(authToken)) return;
            synchronized (TOKEN_LOCK) {
                if (token.equals(authToken)) return;
                authToken = token;
                uid = "";
                uidResolvedFor = "";
                uidResolvingFor = "";
                uidAttemptAt = 0L;
                TOKEN_LOCK.notifyAll();
                Log.i(TAG, "OAuth token captured (len=" + token.length() + ")");
            }
            ensureUidResolve();
        } catch (Throwable t) {
            logErrorThrottled("onAuthHeader", t);
        }
    }

    private static void ensureUidResolve() {
        final String token = authToken;
        if (token == null || token.isEmpty()) return;
        synchronized (TOKEN_LOCK) {
            if (!uid.isEmpty() && token.equals(uidResolvedFor)) return;
            if (token.equals(uidResolvingFor) && uidThread != null && uidThread.isAlive()) return;
            long now = SystemClock.elapsedRealtime();
            if (token.equals(uidResolvingFor) && uidThread != null && !uidThread.isAlive()
                    && now - uidAttemptAt < 60000L) {
                return;
            }
            uidResolvingFor = token;
            uidAttemptAt = now;
            Thread th = new Thread(new Runnable() {
                @Override
                public void run() {
                    String res = "";
                    try {
                        res = YandexLyrics.getUid(token);
                    } catch (Throwable t) {
                        Log.w(TAG, "uid resolve error: " + describe(t));
                    }
                    synchronized (TOKEN_LOCK) {
                        if (token.equals(authToken)) {
                            if (res != null && !res.isEmpty()) {
                                uid = res;
                                uidResolvedFor = token;
                                Log.i(TAG, "uid resolved: " + res);
                            } else {
                                Log.w(TAG, "uid resolve failed");
                            }
                        }
                        TOKEN_LOCK.notifyAll();
                    }
                }
            }, "YandexIslandUid");
            th.setDaemon(true);
            uidThread = th;
            th.start();
        }
    }

    // ====================================================================== public getters for IslandBrowse

    /** Текущий OAuth-токен без префикса "OAuth " ("" если ещё не перехвачен). */
    public static String getToken() {
        String t = authToken;
        return t == null ? "" : t;
    }

    /** uid аккаунта ("" если ещё не получен; резолв идёт в фоне после перехвата токена). */
    public static String getUid() {
        String u = uid;
        if (u != null && !u.isEmpty()) return u;
        try {
            ensureUidResolve();
        } catch (Throwable t) {
            logErrorThrottled("getUid", t);
        }
        u = uid;
        return u == null ? "" : u;
    }

    /** Дождаться uid (не вызывать на main-потоке!). Возвращает "" по таймауту/без токена. */
    public static String waitForUid(long timeoutMs) {
        try {
            if (authToken == null || authToken.isEmpty()) return "";
            ensureUidResolve();
            long deadline = System.currentTimeMillis() + Math.max(0L, timeoutMs);
            synchronized (TOKEN_LOCK) {
                long left = deadline - System.currentTimeMillis();
                while (uid.isEmpty() && left > 0) {
                    TOKEN_LOCK.wait(Math.min(left, 500L));
                    left = deadline - System.currentTimeMillis();
                }
                return uid == null ? "" : uid;
            }
        } catch (Throwable t) {
            String u = uid;
            return u == null ? "" : u;
        }
    }

    /** Application context (из exm.f / Media3LibraryService, fallback ActivityThread.currentApplication). */
    public static Context getAppContext() {
        Context c = appContext;
        if (c != null) return c;
        try {
            Object twm = getSessionWrapper();
            if (twm != null) {
                Refs r = ensureRefs(twm);
                if (r != null && r.ok) {
                    Context ctx = readContext(twm, r);
                    if (ctx != null) {
                        Context app = appContextOf(ctx);
                        appContext = app;
                        return app;
                    }
                }
            }
        } catch (Throwable ignored) {}
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object app = at.getMethod("currentApplication").invoke(null);
            if (app instanceof Context) {
                Context ctx = (Context) app;
                appContext = ctx;
                return ctx;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /** Обёртка MediaLibrarySession (twm) или null. */
    public static Object getSessionWrapper() {
        Object s = null;
        WeakReference<Object> ref = sessionRef;
        if (ref != null) s = ref.get();
        if (s != null) return s;
        try {
            Context c = appContext;
            ClassLoader cl = c != null ? c.getClassLoader() : IslandPatch.class.getClassLoader();
            if (cl == null) return null;
            Class<?> twmClass = twmLookupClass;
            if (twmClass == null) {
                twmClass = Class.forName("twm", false, cl);
                twmLookupClass = twmClass;
            }
            Field cf = twmClass.getField("c");
            Object map = cf.get(null);
            if (map instanceof Map) {
                Object v = ((Map<?, ?>) map).get("");
                if (v != null) {
                    sessionRef = new WeakReference<Object>(v);
                    return v;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static volatile Class<?> twmLookupClass;

    /** Текущий mediaId (zvm.a) или "" если очередь пуста/сессия ещё не создана. Никогда не null. */
    public static String getCurrentMediaId() {
        try {
            Object twm = getSessionWrapper();
            if (twm != null) {
                Refs r = ensureRefs(twm);
                if (r != null && r.ok) {
                    Object player = r.twmF.invoke(twm);
                    if (player != null) {
                        Method l0 = getPlayerL0Method(player);
                        if (l0 != null) {
                            Object item = l0.invoke(player);
                            if (item != null) {
                                ItemFields zf = itemFields;
                                if (zf == null || zf.type != item.getClass()) {
                                    zf = ItemFields.resolve(item.getClass());
                                    itemFields = zf;
                                }
                                if (zf.ok) {
                                    Object id = zf.a.get(item);
                                    if (id instanceof String) return (String) id;
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        String id = currentMediaId;
        return id == null ? "" : id;
    }

    // ====================================================================== HTTP helpers for IslandBrowse

    /** Универсальный HTTP-запрос; для URL с "yandex" добавляет заголовки Яндекс Музыки. Никогда не возвращает null. */
    public static Http.Result httpRequest(String method, String url, String token, String body, String contentType) {
        try {
            return Http.request(method, url, Http.genericHeaders(url, token), body, contentType, 15000, 20000);
        } catch (Throwable t) {
            return new Http.Result(-1, t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    public static Http.Result httpGet(String url, String token) {
        return httpRequest("GET", url, token, null, null);
    }

    /** GET к https://api.music.yandex.net (path начинается с "/") с OAuth-токеном и заголовками клиента. */
    public static Http.Result apiGet(String path, String token) {
        String url = (path != null && path.startsWith("http")) ? path : Http.API + (path == null ? "" : path);
        return httpGet(url, token);
    }
}
