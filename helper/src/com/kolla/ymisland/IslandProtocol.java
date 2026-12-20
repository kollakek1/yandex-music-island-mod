package com.kolla.ymisland;

import android.os.Bundle;

/**
 * Константы протокола OriginOS Island (原子随身听 / атомный плеер vivo).
 * Написания ключей и опечатки (meida/meidia) взяты из прошивки vivo — менять нельзя.
 */
public final class IslandProtocol {
    private IslandProtocol() {}

    /** Маска возможностей карточки (1|2|4|8|16|32|64|128|256|512|1024). */
    public static final long SUPPORT_EVENT_ALL = 4095L;
    public static final String KEY_SUPPORT_EVENT = "vivomusicmix.media.metadata.support_event";

    /** Стандартные id списков, которые опрашивает атомный плеер. */
    public static final String CURRENT_LIST_ID = "vivomusicmix_current_list";
    public static final String FAVORITE_LIST_ID = "vivomusicmix_favorite_list";
    public static final String LOCAL_LIST_ID = "vivomusicmix_local_list";

    /** В ключах ниже vivo опечаталась — так и должно быть. */
    public static final String EXTRA_ACTION_KEY = "vivomusicmix.meida.extra.key.action";
    public static final String EXTRA_ACTION_LRC_CHANGE = "vivomusicmix.extra.lrc_change";
    public static final String EXTRA_LYRIC_KEY = "vivomusicmix.extra.key.lyric";
    public static final String EXTRA_MEDIA_ID_KEY = "vivomusicmix.extra.key.meidia_id";

    /** Служебные extras Яндекса в MediaMetadata. */
    public static final String YM_DURATION = "com.yandex.music.media.metadata.duration";
    public static final String YM_LIKE_STATE = "com.yandex.music.media.metadata.like_state";
    public static final String YM_LIKE_SUPPORT = "com.yandex.music.media.metadata.like_support";
    public static final String YM_DISLIKE_SUPPORT = "com.yandex.music.media.metadata.dislike_support";
    public static final String YM_MEDIA_ID = "com.yandex.music.session.MEDIA_ID";

    /** Период переотправки непустого LRC (мс). */
    public static final long LRC_RESEND_MS = 25_000L;

    public static Bundle lrcExtras(String mediaId, String lrc) {
        Bundle b = new Bundle();
        // Пустой Bundle затирает extras — всегда кладём все три ключа.
        b.putString(EXTRA_ACTION_KEY, EXTRA_ACTION_LRC_CHANGE);
        b.putString(EXTRA_LYRIC_KEY, lrc == null ? "" : lrc);
        b.putString(EXTRA_MEDIA_ID_KEY, mediaId == null ? "" : mediaId);
        return b;
    }

    public static Bundle supportExtras(Bundle base) {
        Bundle b = base == null ? new Bundle() : new Bundle(base);
        b.putLong(KEY_SUPPORT_EVENT, SUPPORT_EVENT_ALL);
        return b;
    }
}
