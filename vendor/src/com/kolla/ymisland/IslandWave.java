package com.kolla.ymisland;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Запуск «Моей волны» (My Wave / My Vibe) из мода Яндекс Музыки для OriginOS Island.
 *
 * <p>Два независимых пути:</p>
 * <ol>
 *   <li><b>Нативный запуск очереди волны (без Activity и без BAL)</b> — тот же playback control
 *   Яндекса, что использует Android Auto для «Моей волны»:
 *   {@code mr0(qhz(phz.a))} → {@code ezj(q3n, mr0, null, 7)} → {@code vca0.w(q3n.c, ...)}.
 *   Внутри {@code ezj} (ветка byte=7) {@code mr0} превращается в {@code as0(qhz)} и уходит в
 *   {@code eds.w(...)} — штатный старт волны по сиду {@code SeedUserWave} («user:onyourwave»).
 *   Это зеркало рабочего {@code launchPlaylistQueue} из {@code IslandBrowse}
 *   (там {@code kr0(m67(owner, kind), false)} → тот же {@code ezj}/{@code q3n}/{@code vca0.w}).
 *   Ничего не открывает на экране, не зависит от BAL и работает при вызове из фонового
 *   процесса (Media3 session / onAddMediaItems).</li>
 *   <li><b>Deeplink через {@code ru.yandex.music.url.ui.UrlActivity}</b> (exported=true,
 *   singleTask, translucent) — проверенный на устройстве путь:
 *   {@code yandexmusic://play-vibe/last} (официальный шорткат «Play My Vibe», см. {@code goo.java}:
 *   {@code f8s.YANDEXMUSIC} → {@code play-vibe/last} → {@code e8s.java} → {@code LastVibe} →
 *   MainScreenActivity + воспроизведение «Моя волна»). Из фонового процесса запуск Activity
 *   может блокироваться BAL (Android 14+ / OriginOS), поэтому deeplink — фолбэк, если нативный
 *   путь недоступен/бросил исключение.</li>
 * </ol>
 *
 * <p>Фолбэк-цепочка deeplink (проверена через adb на vivo V2425A, Android 17 / OriginOS 7):</p>
 * <ul>
 *   <li>{@code yandexmusic://play-vibe/last} → UrlActivity → MainScreenActivity, «Моя волна» играет;</li>
 *   <li>{@code https://music.yandex.ru/play-vibe/last} → то же самое (pathPrefix /play-vibe);</li>
 *   <li>{@code yandexmusic://myvibe} → запускает свежую «Мою волну» (vn50.java);</li>
 *   <li>{@code https://music.yandex.ru/myvibe} — НЕ использовать: на устройстве даёт NotFoundActivity.</li>
 * </ul>
 *
 * <p>Все intents — {@code ACTION_VIEW} + {@code FLAG_ACTIVITY_NEW_TASK}; сначала явный компонент
 * {@code UrlActivity} (надёжнее, не зависит от резолва/visibility), затем implicit с
 * {@code setPackage(ctx.getPackageName())}.</p>
 *
 * <p>Компилируется против {@code android.jar} + {@code org.json} (Java 8), без AndroidX/Kotlin;
 * к классам приложения и {@code IslandPatch} обращается только через рефлексию.</p>
 */
public final class IslandWave {

    private static final String TAG = "YandexIslandWave";

    /** Схемный deeplink официального шортката «Play My Vibe» (goo.java / e8s.java → LastVibe). */
    public static final String URI_PLAY_VIBE_LAST = "yandexmusic://play-vibe/last";
    /** HTTPS-вариант того же deeplink (intent-filter UrlActivity: pathPrefix "/play-vibe"). */
    public static final String URI_HTTPS_PLAY_VIBE_LAST = "https://music.yandex.ru/play-vibe/last";
    /** Схемный deeplink «My Vibe» (vn50.java): создаёт/перезапускает волну. */
    public static final String URI_MYVIBE = "yandexmusic://myvibe";

    /** Целевая Activity deeplink'ов (exported=true в AndroidManifest.xml). */
    public static final String URL_ACTIVITY_CLASS = "ru.yandex.music.url.ui.UrlActivity";

    /**
     * Порядок deeplink-фолбэков. {@code https://music.yandex.ru/myvibe} проверку не проходит
     * (UrlActivity → NotFoundActivity), поэтому его в списке нет.
     */
    private static final String[] WAVE_DEEPLINKS = {
            URI_PLAY_VIBE_LAST,
            URI_HTTPS_PLAY_VIBE_LAST,
            URI_MYVIBE
    };

    /**
     * true — {@link #launchMyWave(Context)} сначала пробует нативный запуск очереди волны
     * (без UI и без BAL), и только при неудаче отправляет deeplink через UrlActivity.
     * false — сразу deeplink (открывает MainScreenActivity, если запуск из фона не заблокирован BAL).
     */
    public static final boolean PREFER_NATIVE_PATH = true;

    private IslandWave() {
    }

    // ============================================================================================
    //  Public API
    // ============================================================================================

    /**
     * Запускает «Мою волну» из контекста приложения (в т.ч. фонового процесса/сервиса).
     *
     * <p>Сначала (при {@link #PREFER_NATIVE_PATH}) нативный запуск очереди волны; если он не
     * сработал/бросил исключение — deeplink-цепочка через {@link #launchWaveDeeplink(Context)}.</p>
     *
     * @param ctx контекст (activity/application/service); при {@code null} берётся
     *            {@code IslandPatch.getAppContext()}
     * @return {@code true}, если нативный запуск был отправлен или удалось отправить хотя бы один
     *         deeplink-intent; {@code false} — ничего не отправлено
     */
    public static boolean launchMyWave(Context ctx) {
        return launchMyWave(ctx, PREFER_NATIVE_PATH);
    }

    /**
     * Перегрузка с выбором приоритета пути.
     *
     * @param ctx         контекст (может быть {@code null})
     * @param preferNative {@code true} — сначала нативный playback control; {@code false} — сразу
     *                     deeplink через UrlActivity
     */
    public static boolean launchMyWave(Context ctx, boolean preferNative) {
        boolean nativeOk = false;
        if (preferNative) {
            try {
                nativeOk = launchNativeWave();
            } catch (Throwable t) {
                logW("launchMyWave: native path failed: " + t);
            }
        }
        if (nativeOk) {
            logI("launchMyWave: native wave queue dispatched (no UI, no BAL)");
            return true;
        }
        boolean sent = launchWaveDeeplink(ctx);
        logI("launchMyWave: deeplink sent=" + sent);
        return sent;
    }

    /**
     * Deeplink-запуск «Моей волны» через {@code UrlActivity} (явный компонент → implicit с
     * package). Проверенная цепочка: {@code yandexmusic://play-vibe/last} →
     * {@code https://music.yandex.ru/play-vibe/last} → {@code yandexmusic://myvibe}.
     *
     * @return {@code true}, если хотя бы один intent удалось отправить ({@code startActivity} не
     *         бросил исключение). Помнить: при запуске из фона система может молча заблокировать
     *         запуск Activity (BAL) — тогда исключения не будет, но и экран не откроется.
     */
    public static boolean launchWaveDeeplink(Context ctx) {
        Context c = resolveContext(ctx);
        if (c == null) {
            logW("launchWaveDeeplink: no context");
            return false;
        }
        String pkg = "";
        try {
            pkg = c.getPackageName();
        } catch (Throwable ignored) {
        }
        for (int i = 0; i < WAVE_DEEPLINKS.length; i++) {
            final String uri = WAVE_DEEPLINKS[i];
            if (sendExplicit(c, uri)) return true;
            if (pkg != null && !pkg.isEmpty() && sendImplicit(c, pkg, uri)) return true;
        }
        logE("launchWaveDeeplink: all deeplink variants failed", null);
        return false;
    }

    /**
     * Нативный запуск «Моей волны» через внутренний playback control Яндекс Музыки (тот же
     * механизм, что у Android Auto): {@code mr0(qhz(phz.a))} → {@code ezj(q3n, mr0, null, 7)} →
     * {@code vca0.w(q3n.c, null, null, ezj, 3)}. Activity не запускается, BAL не участвует.
     *
     * @return {@code true}, если корутина запуска отправлена без исключений; {@code false} —
     *         сессия/DI ещё не готовы или рефлексия не удалась (тогда нужен deeplink-фолбэк)
     */
    public static boolean launchNativeWave() {
        try {
            Object twm = session();
            if (twm == null) {
                logW("native: session wrapper is null");
                return false;
            }
            // twm.a = exm (Media3LibraryService-обвязка), exm.H = qwm (MediaBrowser-адаптер),
            // qwm.b = q3n (контейнер playback control: a=or0, b=gs0, c=CoroutineScope, d=d230<c9s>).
            Object exm = getField(twm, "a");
            Object qwm = getField(exm, "H");
            Object q3n = getField(qwm, "b");
            if (q3n == null) {
                logW("native: q3n is null (session not ready)");
                return false;
            }
            Object scope = getField(q3n, "c");
            if (scope == null) {
                logW("native: q3n.c (scope) is null");
                return false;
            }

            // SeedUserWave: type="user", tag="onyourwave" (тот же сид, что у "user:onyourwave" в g8s.f()).
            Class<?> phzCls = cls("phz");
            Object seedUserWave = phzCls.getField("a").get(null);
            if (seedUserWave == null) {
                logW("native: phz.a (SeedUserWave) is null");
                return false;
            }
            Class<?> qhzCls = cls("qhz");
            Object seeds = qhzCls.getConstructor(List.class)
                    .newInstance(Collections.singletonList(seedUserWave));
            // WaveAndroidAutoMediaId(seeds) — nr0-команда «Моя волна» для ezj (byte=7).
            Object waveMediaId = cls("mr0").getConstructor(qhzCls).newInstance(seeds);
            Object ezj = cls("ezj")
                    .getConstructor(Object.class, Object.class, cls("kotlin.coroutines.Continuation"), byte.class)
                    .newInstance(q3n, waveMediaId, null, Byte.valueOf((byte) 7));

            // vca0.w(scope, null, null, ezj, 3) — тот же запуск корутины, что в IslandBrowse.launchPlaylistQueue.
            Method launch = cls("vca0").getMethod("w",
                    cls("f09"),
                    cls("kotlin.coroutines.CoroutineContext"),
                    cls("j09"),
                    cls("kotlin.jvm.functions.Function2"),
                    int.class);
            launch.invoke(null, scope, null, null, ezj, Integer.valueOf(3));
            logI("launchNativeWave: dispatched mr0(SeedUserWave) via ezj/q3n");
            return true;
        } catch (Throwable t) {
            logW("launchNativeWave failed: " + t);
            return false;
        }
    }

    // ============================================================================================
    //  Deeplink helpers
    // ============================================================================================

    /** Явный компонент UrlActivity (singleTask, exported=true) + ACTION_VIEW + FLAG_ACTIVITY_NEW_TASK. */
    private static boolean sendExplicit(Context ctx, String uri) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(uri));
            i.setClassName(ctx, URL_ACTIVITY_CLASS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            logI("deeplink sent: explicit " + URL_ACTIVITY_CLASS + " uri=" + uri);
            return true;
        } catch (Throwable t) {
            logW("explicit UrlActivity failed (uri=" + uri + "): " + t);
            return false;
        }
    }

    /** Implicit VIEW с setPackage(свой пакет) — резолвится в UrlActivity по intent-filter. */
    private static boolean sendImplicit(Context ctx, String pkg, String uri) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(uri));
            i.setPackage(pkg);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            logI("deeplink sent: implicit pkg=" + pkg + " uri=" + uri);
            return true;
        } catch (Throwable t) {
            logW("implicit deeplink failed (pkg=" + pkg + ", uri=" + uri + "): " + t);
            return false;
        }
    }

    private static Context resolveContext(Context ctx) {
        Context c = ctx;
        if (c == null) {
            try {
                Object o = patchCall("getAppContext");
                if (o instanceof Context) c = (Context) o;
            } catch (Throwable ignored) {
            }
        }
        if (c == null) return null;
        try {
            Context app = c.getApplicationContext();
            if (app != null) return app;
        } catch (Throwable ignored) {
        }
        return c;
    }

    // ============================================================================================
    //  Рефлексия (без compile-time зависимостей от классов приложения и IslandPatch)
    // ============================================================================================

    private static Object patchCall(String method) {
        try {
            Class<?> c = Class.forName("com.kolla.ymisland.IslandPatch", false, cl());
            return c.getMethod(method).invoke(null);
        } catch (Throwable t) {
            return null;
        }
    }

    /** twm: из IslandPatch.getSessionWrapper(), иначе static twm.c[""]. */
    private static Object session() {
        try {
            Object t = patchCall("getSessionWrapper");
            if (t != null) return t;
        } catch (Throwable ignored) {
        }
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

    private static ClassLoader cl() {
        ClassLoader c = IslandWave.class.getClassLoader();
        return c != null ? c : ClassLoader.getSystemClassLoader();
    }

    private static Class<?> cls(String name) throws Exception {
        return Class.forName(name, true, cl());
    }

    private static Object getField(Object target, String name) throws Exception {
        if (target == null) return null;
        return target.getClass().getField(name).get(target);
    }

    // ============================================================================================
    //  Логи
    // ============================================================================================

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

    private static void logE(String msg, Throwable t) {
        try {
            Log.e(TAG, msg, t);
        } catch (Throwable ignored) {
        }
    }
}
