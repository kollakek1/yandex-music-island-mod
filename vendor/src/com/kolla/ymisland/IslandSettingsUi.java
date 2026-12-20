package com.kolla.ymisland;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.widget.ArrayAdapter;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * IslandSettingsUi — нативный (framework-only) UI мода для экранов настроек и «О приложении»
 * Яндекс Музыки (OriginOS Island direct mod).
 *
 * <p>Точка входа — {@link #onFragmentStart(Object)}; вызывается smali-хуком из
 * {@code e4f.onStart()V} для Compose-фрагментов {@code b200} (экран настроек) и {@code h5}
 * (экран «О приложении»). AndroidX/Kotlin в classpath helper-а нет, поэтому фрагмент
 * обрабатывается через рефлексию ({@code getView()}, {@code getActivity()}).</p>
 *
 * <ul>
 *   <li>Настройки: карточка внизу экрана с переключателем «Трек „Моя волна“ в Download list»
 *       ({@link IslandSettings#setWaveEnabled(boolean)}) и строкой выбора плейлиста
 *       ({@link IslandSettings#setPlaylist(String, String, String)} / {@link IslandSettings#clearPlaylist()});
 *       список плейлистов грузится в фоне через API Яндекс Музыки ({@link IslandPatch#apiGet(String, String)}).</li>
 *   <li>О приложении: заметный баннер «Сделано великим kollakek1».</li>
 * </ul>
 *
 * <p>Карточка добавляется в {@code android.R.id.content} (а не в {@code FragmentContainerView},
 * который запрещает чужие View), ComposeView фрагмента получает нижний отступ на высоту карточки,
 * чтобы не перекрывать контент. Все ошибки глотаются и логируются.</p>
 */
public final class IslandSettingsUi {

    private static final String TAG = "YandexIslandUi";

    /** Имена обфусцированных классов фрагментов (default package). */
    private static final String FRAGMENT_SETTINGS = "b200";
    private static final String FRAGMENT_ABOUT = "h5";

    private static final String TAG_SETTINGS_CARD = "ymisland_settings_card";
    private static final String TAG_ABOUT_BANNER = "ymisland_about_banner";

    private static final int COLOR_ACCENT = Color.parseColor("#FFDB4D");
    private static final int COLOR_CARD = Color.parseColor("#F2181B22");
    private static final int COLOR_CARD_STROKE = Color.parseColor("#59FFDB4D");
    private static final int COLOR_TEXT = Color.WHITE;
    private static final int COLOR_TEXT_DIM = Color.parseColor("#B3FFFFFF");
    private static final int COLOR_TEXT_FAINT = Color.parseColor("#99FFFFFF");
    private static final int COLOR_DIVIDER = Color.parseColor("#26FFFFFF");

    private static final String TEXT_WAVE_TITLE = "Трек „Моя волна“ в Download list";
    private static final String TEXT_WAVE_SUB = "Показывать «Мою волну» в списке загрузок";
    private static final String TEXT_PLAYLIST_TITLE = "Плейлист для Download list";
    private static final String TEXT_PLAYLIST_NONE = "Не выбран";
    private static final String TEXT_PLAYLIST_PICK = "Выбрать ›";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final WeakHashMap<View, Integer> ORIGINAL_BOTTOM_MARGIN = new WeakHashMap<View, Integer>();

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "YandexIslandSettingsUi");
            t.setDaemon(true);
            return t;
        }
    });

    private static Overlay settingsOverlay;
    private static Overlay aboutOverlay;

    private IslandSettingsUi() {
    }

    // ====================================================================== entry point (smali hook)

    /**
     * Вызывается из {@code e4f.onStart()V} (см. patcher/patch-smali.mjs).
     * Для фрагмента {@code b200} добавляет карточку настроек мода, для {@code h5} — баннер
     * «О приложении». Для остальных фрагментов ничего не делает.
     */
    public static void onFragmentStart(final Object fragment) {
        try {
            if (fragment == null) return;
            final String name = fragment.getClass().getName();
            if (!FRAGMENT_SETTINGS.equals(name) && !FRAGMENT_ABOUT.equals(name)) return;
            if (Looper.myLooper() != Looper.getMainLooper()) {
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        onFragmentStart(fragment);
                    }
                });
                return;
            }
            if (FRAGMENT_SETTINGS.equals(name)) {
                attachSettings(fragment);
            } else {
                attachAbout(fragment);
            }
        } catch (Throwable t) {
            Log.w(TAG, "onFragmentStart failed: " + t);
        }
    }

    // ====================================================================== host / activity / view lookup

    private static final class Host {
        Activity activity;
        View anchor;
        FrameLayout content;
    }

    private static Host resolveHost(Object fragment) {
        if (fragment == null) return null;
        Activity activity = null;
        try {
            Method m = fragment.getClass().getMethod("getActivity");
            try { m.setAccessible(true); } catch (Throwable ignored) {}
            Object a = m.invoke(fragment);
            if (a instanceof Activity) activity = (Activity) a;
        } catch (Throwable ignored) {}
        View anchor = null;
        try {
            Method m = fragment.getClass().getMethod("getView");
            try { m.setAccessible(true); } catch (Throwable ignored) {}
            Object v = m.invoke(fragment);
            if (v instanceof View) anchor = (View) v;
        } catch (Throwable ignored) {}
        if (anchor == null) return null;
        if (activity == null) activity = activityFromContext(anchor.getContext());
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return null;

        View contentView = null;
        try {
            contentView = activity.findViewById(android.R.id.content);
        } catch (Throwable ignored) {}
        if (!(contentView instanceof FrameLayout)) {
            try {
                View root = anchor.getRootView();
                if (root instanceof FrameLayout) contentView = root;
            } catch (Throwable ignored) {}
        }
        if (!(contentView instanceof FrameLayout)) return null;

        Host h = new Host();
        h.activity = activity;
        h.anchor = anchor;
        h.content = (FrameLayout) contentView;
        return h;
    }

    private static Activity activityFromContext(Context ctx) {
        try {
            Context cur = ctx;
            int guard = 0;
            while (cur != null && guard++ < 16) {
                if (cur instanceof Activity) return (Activity) cur;
                if (cur instanceof ContextWrapper) {
                    Context base = ((ContextWrapper) cur).getBaseContext();
                    if (base == cur) break;
                    cur = base;
                } else {
                    break;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    // ====================================================================== overlay lifecycle

    /** Состояние одной накладки (карточка настроек или баннер About). */
    private static final class Overlay {
        final String tag;
        final View anchor;
        final FrameLayout content;
        final View card;
        // только для карточки настроек:
        Switch waveSwitch;
        TextView playlistValue;
        TextView status;
        ViewTreeObserver.OnPreDrawListener preDraw;
        boolean adjusting;

        Overlay(String tag, View anchor, FrameLayout content, View card) {
            this.tag = tag;
            this.anchor = anchor;
            this.content = content;
            this.card = card;
        }
    }

    private static void removeTagged(FrameLayout content, String tag) {
        try {
            for (int i = content.getChildCount() - 1; i >= 0; i--) {
                View child = content.getChildAt(i);
                if (child != null && tag.equals(child.getTag())) {
                    content.removeViewAt(i);
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void removeOverlay(final Overlay o) {
        if (o == null) return;
        try {
            if (o.preDraw != null && o.card != null) {
                ViewTreeObserver vto = o.card.getViewTreeObserver();
                if (vto != null && vto.isAlive()) vto.removeOnPreDrawListener(o.preDraw);
            }
        } catch (Throwable ignored) {}
        try {
            ViewParent p = o.card.getParent();
            if (p instanceof ViewGroup) ((ViewGroup) p).removeView(o.card);
        } catch (Throwable ignored) {}
        boolean anchorBusy = (settingsOverlay != null && settingsOverlay != o && settingsOverlay.anchor == o.anchor)
                || (aboutOverlay != null && aboutOverlay != o && aboutOverlay.anchor == o.anchor);
        if (!anchorBusy) restoreAnchorBottom(o.anchor);
        if (settingsOverlay == o) settingsOverlay = null;
        if (aboutOverlay == o) aboutOverlay = null;
    }

    private static void attachOverlayToContent(final Overlay o) {
        Context ctx = o.card.getContext();
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        int m = dp(ctx, 10);
        lp.leftMargin = m;
        lp.rightMargin = m;
        lp.bottomMargin = m;
        o.card.setLayoutParams(lp);
        o.content.addView(o.card);

        // OnPreDraw — надёжный триггер: вызывается после layout/attach, когда уже известны
        // getRootWindowInsets() и реальная высота карточки (включая перенос строк).
        o.preDraw = new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                if (!o.adjusting) {
                    o.adjusting = true;
                    try {
                        updateOverlayLayout(o);
                    } finally {
                        o.adjusting = false;
                    }
                }
                return true;
            }
        };
        try {
            o.card.getViewTreeObserver().addOnPreDrawListener(o.preDraw);
        } catch (Throwable ignored) {}

        // Страховка на случай, если floating ViewTreeObserver не переедет при attach:
        // перевешиваем preDraw на живой observer окна.
        o.card.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                try {
                    ViewTreeObserver vto = o.card.getViewTreeObserver();
                    if (vto != null && vto.isAlive() && o.preDraw != null) {
                        vto.removeOnPreDrawListener(o.preDraw);
                        vto.addOnPreDrawListener(o.preDraw);
                    }
                } catch (Throwable ignored) {}
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        updateOverlayLayout(o);
                    }
                });
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
            }
        });

        // Уход с экрана: ComposeView фрагмента отцепляется/уничтожается — убираем накладку.
        o.anchor.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (o.anchor != v) return;
                        if (settingsOverlay == o || aboutOverlay == o) {
                            removeOverlay(o);
                        } else {
                            // Накладка уже заменена/убрана — просто не оставляем карточку в content.
                            try {
                                ViewParent p = o.card.getParent();
                                if (p instanceof ViewGroup) ((ViewGroup) p).removeView(o.card);
                            } catch (Throwable ignored) {}
                        }
                    }
                });
            }
        });

        MAIN.post(new Runnable() {
            @Override
            public void run() {
                updateOverlayLayout(o);
            }
        });
    }

    /**
     * Пересчитывает отступы карточки (снизу — системная навигация, если контент её не учёл)
     * и резервирует место внизу ComposeView фрагмента, чтобы карточка не перекрывала контент.
     */
    private static void updateOverlayLayout(Overlay o) {
        try {
            if (o == null || o.card == null || o.card.getParent() == null) return;
            Context ctx = o.card.getContext();
            int[] ins = systemBarInsets(o.anchor);
            int base = dp(ctx, 10);

            // android.R.id.content у Яндекса уже может иметь padding под системные бары
            // (ar8.b / edge-to-edge). Компенсируем только разницу.
            int padLeft = 0, padRight = 0, padBottom = 0;
            try {
                padLeft = o.content.getPaddingLeft();
                padRight = o.content.getPaddingRight();
                padBottom = o.content.getPaddingBottom();
            } catch (Throwable ignored) {}
            int extraLeft = Math.max(0, ins[0] - padLeft);
            int extraRight = Math.max(0, ins[2] - padRight);
            int extraBottom = Math.max(0, ins[3] - padBottom);

            ViewGroup.LayoutParams lpAny = o.card.getLayoutParams();
            if (lpAny instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) lpAny;
                int left = base + extraLeft;
                int right = base + extraRight;
                int bottom = base + extraBottom;
                if (lp.leftMargin != left || lp.rightMargin != right || lp.bottomMargin != bottom) {
                    lp.leftMargin = left;
                    lp.rightMargin = right;
                    lp.bottomMargin = bottom;
                    o.card.setLayoutParams(lp);
                }
            }

            int cardHeight = o.card.getHeight();
            if (cardHeight > 0) {
                int reserve = cardHeight + base + extraBottom + dp(ctx, 6);
                reserveAnchorBottom(o.anchor, reserve);
            }
        } catch (Throwable t) {
            Log.w(TAG, "updateOverlayLayout failed: " + t);
        }
    }

    /** [left, top, right, bottom] системных баров (без IME). */
    private static int[] systemBarInsets(View v) {
        try {
            WindowInsets wi = v != null ? v.getRootWindowInsets() : null;
            if (wi == null) return new int[]{0, 0, 0, 0};
            if (Build.VERSION.SDK_INT >= 30) {
                Insets in = wi.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                return new int[]{in.left, in.top, in.right, in.bottom};
            }
            return new int[]{
                    wi.getSystemWindowInsetLeft(), wi.getSystemWindowInsetTop(),
                    wi.getSystemWindowInsetRight(), wi.getSystemWindowInsetBottom()
            };
        } catch (Throwable ignored) {
            return new int[]{0, 0, 0, 0};
        }
    }

    private static void reserveAnchorBottom(View anchor, int extraPx) {
        try {
            if (anchor == null) return;
            ViewGroup.LayoutParams lpAny = anchor.getLayoutParams();
            if (!(lpAny instanceof ViewGroup.MarginLayoutParams)) return;
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) lpAny;
            Integer orig;
            synchronized (ORIGINAL_BOTTOM_MARGIN) {
                orig = ORIGINAL_BOTTOM_MARGIN.get(anchor);
                if (orig == null) {
                    orig = Integer.valueOf(lp.bottomMargin);
                    ORIGINAL_BOTTOM_MARGIN.put(anchor, orig);
                }
            }
            int desired = orig.intValue() + Math.max(0, extraPx);
            if (lp.bottomMargin != desired) {
                lp.bottomMargin = desired;
                anchor.setLayoutParams(lp);
            }
        } catch (Throwable ignored) {}
    }

    private static void restoreAnchorBottom(View anchor) {
        try {
            if (anchor == null) return;
            Integer orig;
            synchronized (ORIGINAL_BOTTOM_MARGIN) {
                orig = ORIGINAL_BOTTOM_MARGIN.remove(anchor);
            }
            if (orig == null) return;
            ViewGroup.LayoutParams lpAny = anchor.getLayoutParams();
            if (lpAny instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) lpAny;
                lp.bottomMargin = orig.intValue();
                anchor.setLayoutParams(lp);
            }
        } catch (Throwable ignored) {}
    }

    // ====================================================================== settings screen

    private static void attachSettings(Object fragment) {
        Host host = resolveHost(fragment);
        if (host == null) return;
        Overlay existing = settingsOverlay;
        if (existing != null && existing.anchor == host.anchor && existing.card.getParent() == host.content) {
            refreshSettings(existing);
            updateOverlayLayout(existing);
            return;
        }
        if (existing != null) removeOverlay(existing);
        removeTagged(host.content, TAG_SETTINGS_CARD);
        removeTagged(host.content, TAG_ABOUT_BANNER);

        Overlay o = buildSettingsOverlay(host);
        settingsOverlay = o;
        attachOverlayToContent(o);
        refreshSettings(o);
    }

    private static Overlay buildSettingsOverlay(final Host host) {
        final Context ctx = host.activity;

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, 16), dp(ctx, 11));
        card.setBackground(cardBackground(ctx, COLOR_CARD_STROKE));
        card.setElevation(dp(ctx, 8));
        card.setClickable(true);
        card.setTag(TAG_SETTINGS_CARD);

        final Overlay o = new Overlay(TAG_SETTINGS_CARD, host.anchor, host.content, card);

        // --- строка 1: переключатель «Моя волна»
        LinearLayout row1 = new LinearLayout(ctx);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout texts1 = new LinearLayout(ctx);
        texts1.setOrientation(LinearLayout.VERTICAL);
        texts1.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView title1 = textView(ctx, TEXT_WAVE_TITLE, 15f, COLOR_TEXT, true);
        texts1.addView(title1, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView sub1 = textView(ctx, TEXT_WAVE_SUB, 11.5f, COLOR_TEXT_DIM, false);
        LinearLayout.LayoutParams sub1Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sub1Lp.topMargin = dp(ctx, 2);
        texts1.addView(sub1, sub1Lp);

        final Switch sw = new Switch(ctx);
        sw.setShowText(false);
        styleSwitch(sw);
        sw.setChecked(IslandSettings.isWaveEnabled());
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                try {
                    IslandSettings.setWaveEnabled(isChecked);
                    refreshSettings(o);
                } catch (Throwable t) {
                    Log.w(TAG, "wave switch: " + t);
                }
            }
        });
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        swLp.leftMargin = dp(ctx, 10);

        row1.addView(texts1);
        row1.addView(sw, swLp);
        card.addView(row1, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // --- разделитель
        View divider = new View(ctx);
        divider.setBackgroundColor(COLOR_DIVIDER);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(ctx, 1)));
        divLp.topMargin = dp(ctx, 9);
        card.addView(divider, divLp);

        // --- строка 2: выбор плейлиста
        LinearLayout row2 = new LinearLayout(ctx);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setGravity(Gravity.CENTER_VERTICAL);
        row2.setPadding(0, dp(ctx, 9), 0, dp(ctx, 7));
        row2.setClickable(true);
        row2.setFocusable(true);
        applySelectableBackground(row2);

        LinearLayout texts2 = new LinearLayout(ctx);
        texts2.setOrientation(LinearLayout.VERTICAL);
        texts2.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView title2 = textView(ctx, TEXT_PLAYLIST_TITLE, 15f, COLOR_TEXT, true);
        texts2.addView(title2, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView value2 = textView(ctx, TEXT_PLAYLIST_NONE, 12.5f, COLOR_TEXT_DIM, false);
        LinearLayout.LayoutParams value2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        value2Lp.topMargin = dp(ctx, 2);
        texts2.addView(value2, value2Lp);

        TextView arrow = textView(ctx, TEXT_PLAYLIST_PICK, 13.5f, COLOR_ACCENT, true);
        LinearLayout.LayoutParams arrowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        arrowLp.leftMargin = dp(ctx, 10);

        row2.addView(texts2);
        row2.addView(arrow, arrowLp);
        row2.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    if (host.activity.isFinishing() || host.activity.isDestroyed()) return;
                    new PlaylistDialog(host.activity, o).show();
                } catch (Throwable t) {
                    Log.w(TAG, "playlist dialog: " + t);
                    try {
                        Toast.makeText(host.activity, "Не удалось открыть список плейлистов", Toast.LENGTH_SHORT).show();
                    } catch (Throwable ignored) {}
                }
            }
        });
        card.addView(row2, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // --- строка статуса (что реально показывает Download list)
        TextView status = textView(ctx, "", 11f, COLOR_TEXT_FAINT, false);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLp.topMargin = dp(ctx, 5);
        card.addView(status, statusLp);

        o.waveSwitch = sw;
        o.playlistValue = value2;
        o.status = status;
        return o;
    }

    private static void refreshSettings(Overlay o) {
        if (o == null || o.waveSwitch == null || o.playlistValue == null || o.status == null) return;
        try {
            boolean wave = IslandSettings.isWaveEnabled();
            if (o.waveSwitch.isChecked() != wave) {
                o.waveSwitch.setChecked(wave);
            }
            String ref = IslandSettings.getPlaylistRef();
            String title = IslandSettings.getPlaylistTitle();
            boolean has = ref != null && !ref.isEmpty();
            String shown;
            if (!has) {
                shown = TEXT_PLAYLIST_NONE;
            } else if (title != null && !title.isEmpty()) {
                shown = title;
            } else {
                shown = ref;
            }
            o.playlistValue.setText(shown);
            o.playlistValue.setTextColor(has ? COLOR_ACCENT : COLOR_TEXT_DIM);

            if (wave) {
                if (has) {
                    o.status.setText("Сейчас в Download list: «Моя волна» (приоритет; плейлист «"
                            + shown + "» сохранён)");
                } else {
                    o.status.setText("Сейчас в Download list: «Моя волна» (приоритет)");
                }
            } else if (has) {
                o.status.setText("Сейчас в Download list: " + shown);
            } else {
                o.status.setText("Download list пуст: выберите плейлист или включите «Мою волну»");
            }
        } catch (Throwable t) {
            Log.w(TAG, "refreshSettings failed: " + t);
        }
    }

    // ====================================================================== about screen

    private static void attachAbout(Object fragment) {
        Host host = resolveHost(fragment);
        if (host == null) return;
        Overlay existing = aboutOverlay;
        if (existing != null && existing.anchor == host.anchor && existing.card.getParent() == host.content) {
            updateOverlayLayout(existing);
            return;
        }
        if (existing != null) removeOverlay(existing);
        removeTagged(host.content, TAG_ABOUT_BANNER);
        removeTagged(host.content, TAG_SETTINGS_CARD);

        Overlay o = buildAboutOverlay(host);
        aboutOverlay = o;
        attachOverlayToContent(o);
    }

    private static Overlay buildAboutOverlay(Host host) {
        final Context ctx = host.activity;

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(ctx, 18), dp(ctx, 12), dp(ctx, 18), dp(ctx, 12));
        card.setBackground(cardBackground(ctx, COLOR_ACCENT));
        card.setElevation(dp(ctx, 8));
        card.setClickable(true);
        card.setTag(TAG_ABOUT_BANNER);

        Overlay o = new Overlay(TAG_ABOUT_BANNER, host.anchor, host.content, card);

        TextView title = textView(ctx, "★ Сделано великим kollakek1 ★", 17f, COLOR_ACCENT, true);
        title.setGravity(Gravity.CENTER);
        card.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView body = textView(ctx, "Этот мод создан великим мастером kollakek1. Восхищайтесь!",
                13f, COLOR_TEXT, false);
        body.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = dp(ctx, 4);
        card.addView(body, bodyLp);

        TextView sub = textView(ctx, "Величайший мод Яндекс Музыки для OriginOS Island",
                11f, COLOR_TEXT_DIM, false);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(ctx, 4);
        card.addView(sub, subLp);

        return o;
    }

    // ====================================================================== playlist picker dialog

    private static final class PlaylistEntry {
        String owner = "";
        String kind = "";
        String title = "";

        String id() {
            return owner + ":" + kind;
        }
    }

    private static final class PlaylistLoadResult {
        List<PlaylistEntry> items = new ArrayList<PlaylistEntry>();
        String error;
    }

    private static final class DialogEntry {
        static final int ACTION_CLEAR = 0;
        static final int ACTION_SELECT = 1;
        static final int ACTION_INFO = 2;
        static final int ACTION_RETRY = 3;

        final String label;
        final int action;
        final PlaylistEntry playlist;

        DialogEntry(String label, int action, PlaylistEntry playlist) {
            this.label = label;
            this.action = action;
            this.playlist = playlist;
        }
    }

    private static final class PlaylistDialog {
        final Activity activity;
        final Overlay overlay;
        final List<DialogEntry> entries = new ArrayList<DialogEntry>();
        final List<String> labels = new ArrayList<String>();
        final ArrayAdapter<String> adapter;
        AlertDialog dialog;
        int generation;

        PlaylistDialog(Activity activity, Overlay overlay) {
            this.activity = activity;
            this.overlay = overlay;
            this.adapter = new ArrayAdapter<String>(activity, android.R.layout.simple_list_item_1, labels);
        }

        void show() {
            setEntriesForLoading();
            AlertDialog.Builder b = new AlertDialog.Builder(activity);
            b.setTitle("Плейлист для Download list");
            b.setAdapter(adapter, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int which) {
                    onItemClick(which);
                }
            });
            b.setNegativeButton("Закрыть", null);
            b.setNeutralButton("Обновить", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int which) {
                    startLoad();
                }
            });
            try {
                dialog = b.create();
            } catch (Throwable t) {
                Log.w(TAG, "playlist dialog create failed: " + t);
                dialog = null;
                return;
            }
            dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
                @Override
                public void onDismiss(DialogInterface d) {
                    generation++;
                }
            });
            dialog.show();
            startLoad();
        }

        private void setEntries(List<DialogEntry> list) {
            entries.clear();
            entries.addAll(list);
            labels.clear();
            for (int i = 0; i < entries.size(); i++) {
                labels.add(entries.get(i).label);
            }
            adapter.notifyDataSetChanged();
        }

        private void setEntriesForLoading() {
            List<DialogEntry> list = new ArrayList<DialogEntry>();
            list.add(new DialogEntry(TEXT_PLAYLIST_NONE, DialogEntry.ACTION_CLEAR, null));
            list.add(new DialogEntry("Загрузка плейлистов…", DialogEntry.ACTION_INFO, null));
            setEntries(list);
        }

        void startLoad() {
            final int gen = ++generation;
            setEntriesForLoading();
            EXECUTOR.execute(new Runnable() {
                @Override
                public void run() {
                    final PlaylistLoadResult res = loadPlaylistsBlocking();
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            if (gen != generation || dialog == null || !dialog.isShowing()) return;
                            applyResult(res);
                        }
                    });
                }
            });
        }

        private void applyResult(PlaylistLoadResult res) {
            List<DialogEntry> list = new ArrayList<DialogEntry>();
            list.add(new DialogEntry(TEXT_PLAYLIST_NONE, DialogEntry.ACTION_CLEAR, null));
            if (res == null) {
                list.add(new DialogEntry("⚠ Не удалось загрузить плейлисты. Нажмите «Обновить».",
                        DialogEntry.ACTION_RETRY, null));
            } else if (res.error != null && !res.error.isEmpty()) {
                list.add(new DialogEntry("⚠ " + res.error, DialogEntry.ACTION_RETRY, null));
            } else if (res.items == null || res.items.isEmpty()) {
                list.add(new DialogEntry("Плейлисты не найдены", DialogEntry.ACTION_INFO, null));
            } else {
                String selected = IslandSettings.getPlaylistRef();
                for (int i = 0; i < res.items.size(); i++) {
                    PlaylistEntry p = res.items.get(i);
                    if (p == null) continue;
                    String label = p.title;
                    if (selected != null && selected.equals(p.id())) {
                        label = "✓ " + label;
                    }
                    list.add(new DialogEntry(label, DialogEntry.ACTION_SELECT, p));
                }
            }
            setEntries(list);
        }

        private void onItemClick(int which) {
            try {
                if (which < 0 || which >= entries.size()) return;
                DialogEntry e = entries.get(which);
                if (e.action == DialogEntry.ACTION_CLEAR) {
                    IslandSettings.clearPlaylist();
                    refreshSettings(overlay);
                    dismissQuietly();
                } else if (e.action == DialogEntry.ACTION_SELECT && e.playlist != null) {
                    IslandSettings.setPlaylist(e.playlist.owner, e.playlist.kind, e.playlist.title);
                    refreshSettings(overlay);
                    Toast.makeText(activity, "Выбран плейлист: " + e.playlist.title, Toast.LENGTH_SHORT).show();
                    dismissQuietly();
                } else if (e.action == DialogEntry.ACTION_RETRY) {
                    startLoad();
                }
            } catch (Throwable t) {
                Log.w(TAG, "playlist dialog click failed: " + t);
            }
        }

        private void dismissQuietly() {
            try {
                if (dialog != null) dialog.dismiss();
            } catch (Throwable ignored) {}
        }
    }

    private static PlaylistLoadResult loadPlaylistsBlocking() {
        PlaylistLoadResult res = new PlaylistLoadResult();
        try {
            String token = IslandPatch.getToken();
            if (token == null || token.isEmpty()) {
                res.error = "Нет доступа к аккаунту. Откройте Яндекс Музыку, включите любой трек и нажмите «Обновить».";
                return res;
            }
            String uid = IslandPatch.getUid();
            if (uid == null || uid.isEmpty()) {
                uid = IslandPatch.waitForUid(5000L);
            }
            if (uid == null || uid.isEmpty()) {
                res.error = "Не удалось определить аккаунт. Проверьте подключение к интернету и нажмите «Обновить».";
                return res;
            }

            Http.Result r1 = IslandPatch.apiGet(
                    "/users/" + uid + "/playlists?rich-tracks=false&withLikesCount=true", token);
            List<PlaylistEntry> first = null;
            String err1 = null;
            if (r1 != null && r1.code >= 200 && r1.code < 300) {
                first = parsePlaylists(r1.body, uid, false);
                if (first == null) err1 = "Не удалось разобрать ответ Яндекс Музыки. Нажмите «Обновить».";
            } else {
                err1 = describeHttpError(r1);
            }
            if (first != null && !first.isEmpty()) {
                res.items = first;
                return res;
            }

            Http.Result r2 = IslandPatch.apiGet("/users/" + uid + "/playlists/list", token);
            List<PlaylistEntry> second = null;
            String err2 = null;
            if (r2 != null && r2.code >= 200 && r2.code < 300) {
                second = parsePlaylists(r2.body, uid, true);
                if (second == null) err2 = "Не удалось разобрать ответ Яндекс Музыки. Нажмите «Обновить».";
            } else {
                err2 = describeHttpError(r2);
            }
            if (second != null && !second.isEmpty()) {
                res.items = second;
                return res;
            }
            if (first != null) {
                res.items = first; // пустой, но валидный список
                return res;
            }
            if (second != null) {
                res.items = second;
                return res;
            }
            res.error = err1 != null && !err1.isEmpty() ? err1 : err2;
            if (res.error == null || res.error.isEmpty()) {
                res.error = "Не удалось загрузить плейлисты. Нажмите «Обновить».";
            }
            return res;
        } catch (Throwable t) {
            Log.w(TAG, "loadPlaylists failed: " + t);
            res.error = "Не удалось загрузить плейлисты. Нажмите «Обновить».";
            return res;
        }
    }

    private static String describeHttpError(Http.Result r) {
        if (r == null) return "Нет ответа от сервера. Нажмите «Обновить».";
        if (r.code < 0) return "Нет подключения к интернету. Проверьте сеть и нажмите «Обновить».";
        if (r.code == 401 || r.code == 403) {
            return "Яндекс Музыка отклонила запрос (HTTP " + r.code + "). Войдите в аккаунт и нажмите «Обновить».";
        }
        return "Сервер Яндекс Музыки недоступен (HTTP " + r.code + "). Нажмите «Обновить».";
    }

    /**
     * Разбор ответа /users/{uid}/playlists?rich-tracks=false&withLikesCount=true (result.playlists|items)
     * или /users/{uid}/playlists/list (result — массив). null — не JSON/неожиданный формат.
     */
    private static List<PlaylistEntry> parsePlaylists(String body, String fallbackUid, boolean listAtRoot) {
        if (body == null || body.isEmpty()) return null;
        try {
            JSONObject root = new JSONObject(body);
            JSONArray arr = null;
            JSONObject resultObj = root.optJSONObject("result");
            if (resultObj != null) {
                arr = resultObj.optJSONArray("playlists");
                if (arr == null) arr = resultObj.optJSONArray("items");
            }
            if (arr == null && listAtRoot) arr = root.optJSONArray("result");
            if (arr == null) return null;

            List<PlaylistEntry> out = new ArrayList<PlaylistEntry>();
            Set<String> seen = new HashSet<String>();
            for (int i = 0; i < arr.length() && out.size() < 300; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String kind = optString(o, "kind");
                if (kind.isEmpty()) continue;
                String owner = "";
                JSONObject ow = o.optJSONObject("owner");
                if (ow != null) owner = optString(ow, "uid");
                if (owner.isEmpty()) owner = fallbackUid == null ? "" : fallbackUid;
                if (owner.isEmpty()) continue;
                PlaylistEntry p = new PlaylistEntry();
                p.owner = owner;
                p.kind = kind;
                p.title = optString(o, "title");
                if (p.title.isEmpty()) p.title = optString(o, "name");
                if (p.title.isEmpty()) p.title = "Плейлист";
                if (!seen.add(p.id())) continue;
                out.add(p);
            }
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String optString(JSONObject o, String key) {
        try {
            if (o == null || !o.has(key) || o.isNull(key)) return "";
            Object v = o.opt(key);
            if (v == null || v == JSONObject.NULL) return "";
            String s = String.valueOf(v);
            return "null".equals(s) ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    // ====================================================================== view helpers

    private static int dp(Context ctx, int value) {
        try {
            float d = ctx.getResources().getDisplayMetrics().density;
            return (int) (value * d + 0.5f);
        } catch (Throwable t) {
            return value;
        }
    }

    private static TextView textView(Context ctx, String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setLineSpacing(0f, 1.08f);
        return tv;
    }

    private static GradientDrawable cardBackground(Context ctx, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(COLOR_CARD);
        g.setCornerRadius(dp(ctx, 18));
        g.setStroke(Math.max(1, dp(ctx, 1)), strokeColor);
        return g;
    }

    private static void styleSwitch(Switch sw) {
        try {
            int[][] states = new int[][]{
                    new int[]{android.R.attr.state_checked},
                    new int[]{}
            };
            int[] thumbs = new int[]{COLOR_ACCENT, Color.parseColor("#CCFFFFFF")};
            int[] tracks = new int[]{Color.parseColor("#66FFDB4D"), Color.parseColor("#33FFFFFF")};
            sw.setThumbTintList(new ColorStateList(states, thumbs));
            sw.setTrackTintList(new ColorStateList(states, tracks));
        } catch (Throwable ignored) {}
    }

    private static void applySelectableBackground(View v) {
        try {
            TypedValue tv = new TypedValue();
            if (v.getContext().getTheme().resolveAttribute(
                    android.R.attr.selectableItemBackground, tv, true) && tv.resourceId != 0) {
                v.setBackgroundResource(tv.resourceId);
            }
        } catch (Throwable ignored) {}
    }
}
