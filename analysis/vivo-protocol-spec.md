# OriginOS Island (原子随身听 / атомный плеер vivo): протокол по эталону vivo-miniplayer и спецификация доработки Yandex Music

> Документ подготовлен по исходникам эталона `vivo-miniplayer` (MiniPlayer 2.0, Kotlin, Media3 1.5.1) и заметкам по реверсу протокола в `analysis/sources/`. Номера строк актуальны для файлов в этом рабочем каталоге.
> Протокол `vivomusicmix.*` официально не документирован vivo: ключи, опечатки и битовые флаги восстановлены из прошивки и практики (см. `vivo-miniplayer/docs/vivo-island.md:5-9,135-145`).

## 0. Источники

**Эталон (`vivo-miniplayer/`):**

| Файл | Что содержит |
|---|---|
| `app/src/main/java/com/klla/miniplayer/VivoIsland.kt` | Все константы/ключи/опечатки протокола (57 строк) |
| `app/src/main/java/com/klla/miniplayer/PlayerService.kt` | `MediaLibraryService`: ExoPlayer, `MediaLibrarySession`, browse-дерево, `onSetRating`, custom layout, `lrc_change` (532 строки) |
| `app/src/main/java/com/klla/miniplayer/Track.kt` | `Track`, `toMediaItem()`, `withFavorite()`, `isFavorite()`, `remoteArtworkUrl` |
| `app/src/main/java/com/klla/miniplayer/Models.kt` | `Album`, `Artist`, `Playlist` (виртуальный `favorites` в список не входит) |
| `app/src/main/java/com/klla/miniplayer/PlayerViewModel.kt` | UI-сторона: подключение `MediaController`, `setRating`, `CMD_RELOAD_LRC`, `CMD_PLAYLISTS_CHANGED`, синк лайка, загрузка текстов |
| `app/src/main/java/com/klla/miniplayer/online/LyricsClient.kt` | Поиск синхронизированного LRC в LRCLIB |
| `app/src/main/java/com/klla/miniplayer/LibraryStore.kt` | Хранение избранного, `.lrc`, плейлистов, онлайн-треков |
| `app/src/main/java/com/klla/miniplayer/ui/components/AlbumArtLoader.kt` | Байты обложки для `artworkData` (320 px JPEG q82), http-загрузка |
| `app/src/main/AndroidManifest.xml` | Permissions, Activity, `MediaLibraryService` с 3 action |
| `docs/vivo-island.md` | Шпаргалка по протоколу |
| `docs/ARCHITECTURE.md` | Контракты ядра (строки 30-49, 165-182, 241, 276) |
| `gradle.properties:5-9`, `app/build.gradle.kts:7-18,80-82` | `appId=com.apple.android.music`, `minSdk 26`, `compileSdk 35`, Media3 1.5.1 |
| `README.md:100-120,133-148` | Белый список пакетов, ограничения |

**Заметки по протоколу (`analysis/sources/`):**

- `lyrics/protocols.md` — таблица битов `support_event` (строки 61-74), ключи `lrc_change` (86-123), обложка (125-139), лайк (141-204).
- `lyrics/favorite-playlist.md` — почему `overallRating`, а не `userRating`; browse-дерево.
- `lyrics/card-cover.md` — 10 подводных камней обложки, нормализация URL.
- `lyrics/whitelist-packages.md` — проверенные пакеты-клоны.
- `lyrics/troubleshooting.md` — симптом → причина.
- `islandfix/README.md`, `islandfix/plan.md` — 3–4 гейта `com.vivo.musicwidgetmix`.
- `oritweaks/README.md` — список музыкальных приложений островка, generic `MediaController`.
- `vtmusic/README.md`, `vtmusic/AGENTS.md`, `vtmusic/MusicSourceLists.kt` — таблица «合作播放器» (`x7.v0.b`) vs список отображения (`x7.v0.d/e`, `MusicListUtils.s`).

**Yandex Music (`yandex-music-apk/`):**

- `README.md:3-5` — пакет `ru.yandex.music`, версия `2026.12.2 #177gpr` (`versionCode 24026621`), `minSdk 32`, `targetSdk 36`.
- `decompiled/apktool/AndroidManifest.xml:340-346` — уже есть `MediaLibraryService`.
- `decompiled/jadx/sources/com/yandex/music/shared/media/session/session/Media3LibraryService.java` — существующий сервис.
- `decompiled/jadx/sources/defpackage/wom.java:59-82` — обфусцированная обёртка `MediaSession3Wrapper.getOrCreateLibrarySession()`.
- `decompiled/apktool/smali/androidx/media3/session/MediaLibraryService.smali` — Media3 session уже в APK.

---

## 1. Все константы, ключи, опечатки и где они выставляются

### 1.1 Сводная таблица

| № | Что | Точное значение | Тип значения | Где выставляется в эталоне |
|---|---|---|---|---|
| 1 | Ключ возможностей карточки | `vivomusicmix.media.metadata.support_event` | `Long` (`putLong`) в `Bundle` → `MediaMetadata.Builder.setExtras(bundle)` | `VivoIsland.kt:19`, `:54-56`; вызывается в `Track.toMediaItem` (`Track.kt:61`) и `MediaItem.withFavorite` (`Track.kt:78`) |
| 2 | Маска «всё включено» | `4095L` (`0xFFF`; сумма `1+2+4+8+16+32+64+128+256+512+1024 = 4095`; `2048` не используется) | `Long` | `VivoIsland.kt:33`, `:55` |
| 3 | ID списка «текущая очередь» | `vivomusicmix_current_list` | `String` (`mediaId` папки и `parentId`) | `VivoIsland.kt:36`; `PlayerService.kt:433`, `:460`, `:486` |
| 4 | ID списка «избранное» | `vivomusicmix_favorite_list` | `String` | `VivoIsland.kt:37`; `PlayerService.kt:395`, `:434`, `:461`, `:483` |
| 5 | ID списка «локальные/скачанные» | `vivomusicmix_local_list` | `String` | `VivoIsland.kt:38`; `PlayerService.kt:435`, `:462`, `:481` |
| 6 | Ключ действия в session extras | `vivomusicmix.meida.extra.key.action` (**опечатка `meida`**, не `media`) | `String` (`putString`) | `VivoIsland.kt:41`, `:48` |
| 7 | Значение действия «смена текста» | `vivomusicmix.extra.lrc_change` | `String` | `VivoIsland.kt:42`, `:48` |
| 8 | Ключ текста LRC | `vivomusicmix.extra.key.lyric` | `String` (`putString`), весь LRC целиком (или `""`) | `VivoIsland.kt:43`, `:49` |
| 9 | Ключ id трека | `vivomusicmix.extra.key.meidia_id` (**опечатка `meidia`**, не `media_id`) | `String` (`putString`) | `VivoIsland.kt:44`, `:50` |
| 10 | Кнопка ❤️ в custom layout | `SessionCommand(SessionCommand.COMMAND_CODE_SESSION_SET_RATING)` = `SessionCommand(40010)` | `CommandButton` в `List<CommandButton>` → `MediaSession.setCustomLayout(list)` | `PlayerService.kt:372-380`; константа проверена в `media3-session-1.5.1.aar` (`COMMAND_CODE_SESSION_SET_RATING = 40010`) |
| 11 | Иконка/имя кнопки ❤️ | `displayName = "favorite"` + `R.drawable.ic_favorite`; `displayName = "unfavorite"` + `R.drawable.ic_favorite_filled` | `CharSequence`, `@DrawableRes Int` | `PlayerService.kt:375-376` |
| 12 | Состояние лайка в метаданных | `MediaMetadata.overallRating = HeartRating(isFavorite)` (framework `RATING`, **не** `userRating`) | `HeartRating` (Parcelable) | `Track.kt:57`, `:77` |
| 13 | Manifest action 1 | `androidx.media3.session.MediaLibraryService` | `<action>` в `<intent-filter>` сервиса | `AndroidManifest.xml:40` |
| 14 | Manifest action 2 | `android.media.browse.MediaBrowserService` | `<action>` | `AndroidManifest.xml:41` |
| 15 | Manifest action 3 (vivo) | `com.vivo.musicwidgetmix.support.service` | `<action>` | `AndroidManifest.xml:42` |
| 16 | Атрибуты сервиса | `android:exported="true"`, `android:foregroundServiceType="mediaPlayback"` | манифест | `AndroidManifest.xml:35-38` |

### 1.2 Внутренние константы эталона (не протокол, но нужны для повторения)

| Константа | Значение | Где | Назначение |
|---|---|---|---|
| `ROOT_ID` | `"miniplayer_root"` | `PlayerService.kt:527` | Корень browse-дерева (не фиксирован протоколом, эталон сам его придумал) |
| `PLAYLIST_PREFIX` | `"playlist:"` | `PlayerService.kt:528` | Id папки пользовательского плейлиста: `"playlist:<uuid>"` |
| `ROOT_STANDARD_FOLDERS` | `3` | `PlayerService.kt:529` | Три фиксированные папки в корне |
| `LRC_RESEND_MS` | `25_000L` мс | `PlayerService.kt:530` | Период/порог переотправки `lrc_change` |
| `CMD_RELOAD_LRC` | `"com.klla.miniplayer.RELOAD_LRC"` | `PlayerService.kt:497` | Кастомная session-команда: перечитать LRC текущего трека и отправить |
| `CMD_PLAYLISTS_CHANGED` | `"com.klla.miniplayer.PLAYLISTS_CHANGED"` | `PlayerService.kt:500` | Кастомная команда: плейлисты изменились → `notifyChildrenChanged` |
| `CMD_GET_EQ_STATE`, `CMD_SET_EQ_*` | `com.klla.miniplayer.*` | `PlayerService.kt:503-507` | Эквалайзер (к островку отношения не имеет; в Yandex Music не нужен) |
| Ключи EQ extras | `eq_available`, `eq_enabled`, `eq_presets`, `eq_preset_index`, `eq_bands`, `eq_min`, `eq_max`, `eq_freqs`, `eq_bass`; аргументы `enabled`, `index`, `band`, `level`, `strength` | `PlayerService.kt:510-525` | Только EQ |
| `FAVORITE_SYNC_GRACE_MS` | `2_000L` мс | `PlayerViewModel.kt:1729` | Окно защиты оптимистичного лайка от отката метаданными |
| `POSITION_TICK_MS` | `200L` мс | `PlayerViewModel.kt:1727` | Тикер позиции в UI (не для островка) |
| `LRC_MAX_BYTES` | `1_048_576` (1 МиБ) | `PlayerViewModel.kt:1731` | Лимит размера файла `.lrc` |
| Ключи SharedPreferences | `favorites` (StringSet), `lrc:<mediaId>` (String), `playlists_v2` (JSON-массив), `online_tracks_v1` (JSON), `recently_played`, `play_counts`, `recent_searches` | `LibraryStore.kt:610-625` | Локальное хранилище эталона |
| `FAVORITES_PLAYLIST_ID` | `"favorites"` | `LibraryStore.kt:623` | Виртуальный плейлист; в `playlists()` не возвращается (`LibraryStore.kt:269-271`) |

### 1.3 Важные уточнения по типам и каналам

- **`support_event` кладётся в `MediaMetadata.extras` (`Bundle.putLong`), а не в `MediaItem.extras` и не в session extras.** В эталоне `MediaItem.localConfiguration.extras` / `MediaItem.extras` не используются вообще. `MediaMetadata.extras` доезжает до framework `MediaMetadata` как extras (Media3 конвертирует `Bundle` метаданных), откуда его читает `com.vivo.musicwidgetmix`.
- **`support_event` должен быть в метаданных каждого playable-трека**, включая первый элемент очереди и после каждого `replaceMediaItem`/обновления метаданных (`withFavorite` заново ставит `metadataExtras()`, `Track.kt:78`). Папки browse-дерева (`folderItem`, `PlayerService.kt:410-421`) `support_event` не содержат — это допустимо, они не играются.
- **Каналы независимы:**
  - `MediaMetadata.overallRating` (framework `RATING`) — состояние ❤️ и другие рейтинги;
  - `MediaMetadata.extras["vivomusicmix.media.metadata.support_event"]` — какие кнопки/зоны показывает карточка;
  - `MediaSession.setSessionExtras(Bundle)` (framework `PlaybackState.extras` / session extras) — событие `lrc_change`;
  - `MediaSession.setCustomLayout(List<CommandButton>)` — кнопки, которые контроллер показывает как кастомные (в эталоне только ❤️).
- **Опечатки vivo (`meida`, `meidia`) обязательны к сохранению.** Исправление на `media`/`media_id` ломает приём (`docs/vivo-island.md:40,73-75`; `protocols.md:97-101`).

### 1.4 Биты `support_event` (маска `4095`)

Комментарий эталона (`VivoIsland.kt:21-32`) и расшифровка из реверса (`protocols.md:61-74`, `favorite-playlist.md:9-17`) совпадают:

| Бит | Значение | Что включает |
|---|---|---|
| 1 | 1 | Базовые кнопки (play/pause) |
| 2 | 2 | Базовые кнопки (next/prev) |
| 4 | 4 | Базовые кнопки; у неизвестных приложений дефолт `getSupportEvent() = 7` |
| 8 | 8 | Текст (`lrc_change`), зона lyrics |
| 16 | 16 | Прогресс/seek/время (`duration > 0 && has(16)`) |
| 32 | 32 | Свои цвета /互传 (в эталоне только бит, кода нет) |
| 64 | 64 | Кнопка ❤️ (лайк) |
| 128 | 128 | Кнопка повтора (циклическое переключение режима) |
| 256 | 256 | Кнопка «плейлист / текущий список» (`iv_list_current`) |
| 512 | 512 | Кнопка «любимое» (`iv_list_favorite`) |
| 1024 | 1024 | Кнопка «локальное / скачанное» (`iv_list_local`) |

Критичные следствия из заметок:
- Биты `256/512/1024` в `com.vivo.musicwidgetmix` читаются через `e1.a(pkgName)`: для официально белых пакетов возвращается `4095`, для остальных — fallback на `support_event` самого приложения. Поэтому не-whitelisted приложению (и клону `com.apple.android.music` в части проверок) нужно отдавать полные `4095` (`protocols.md:76-82`).
- `support_event` должен публиковаться **безусловно** при каждом обновлении метаданных, не только когда есть текст (`protocols.md:80`).
- `4095L` — рекомендуемое значение (а не `31L`/`223L`), см. `protocols.md:55-59`.

---

## 2. Как реализовано в эталоне

### 2.1 Карточка: метаданные, обложка

**Построение `MediaItem`** — `Track.kt:48-72`:

```kotlin
@UnstableApi
fun Track.toMediaItem(isFavorite: Boolean, artworkData: ByteArray? = null): MediaItem {
    val metadataBuilder = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(artist)
        .setAlbumTitle(album)
        .setDurationMs(durationMs)
        .setArtworkUri(artworkUri)                       // только URL для карточки
        .setOverallRating(HeartRating(isFavorite))       // RATING, не USER_RATING
        .setIsBrowsable(false)
        .setIsPlayable(true)
        .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
        .setExtras(VivoIsland.metadataExtras())          // support_event = 4095L
    if (artworkData != null && artworkData.isNotEmpty()) {
        metadataBuilder.setArtworkData(artworkData, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
    }
    val metadata = metadataBuilder.build()
    return MediaItem.Builder()
        .setMediaId(mediaId)
        .setUri(uri)
        .setMediaMetadata(metadata)
        .build()
}
```

**`withFavorite`** — `Track.kt:74-83`:

```kotlin
@UnstableApi
fun MediaItem.withFavorite(isFavorite: Boolean): MediaItem {
    val metadata = mediaMetadata.buildUpon()
        .setOverallRating(HeartRating(isFavorite))
        .setExtras(VivoIsland.metadataExtras())
        .build()
    return buildUpon()
        .setMediaMetadata(metadata)
        .build()
}
```

`isFavorite()` — `Track.kt:86-87`: `(mediaMetadata.overallRating as? HeartRating)?.isHeart == true`.

**Обложка (две независимые дорожки):**

1. **Для карточки островка** — `MediaMetadata.artworkUri` (ставится из `Track.artworkUri`, `Track.kt:55`). Карточка скачивает картинку **сама, в другом процессе**, поэтому:
   - только `http://` или `https://` (в эталоне `Track.remoteArtworkUrl` фильтрует схему: `Track.kt:43-45`); `content://`/`file://` бесполезны;
   - у локальных треков из MediaStore `artworkUri = null` — на карточке будет заглушка (осознанное ограничение, `Track.kt:19-23`, `README.md:135-140`, `docs/vivo-island.md:93-94`);
   - у онлайн-треков `artworkUri` — http(s)-URL; размер ~480 px (тяжёлые 1–2 МБ могут отвалиться по таймауту, `docs/vivo-island.md:88-92`, `card-cover.md:42-49`);
   - пустой `artworkUri` при обновлениях не должен затирать уже показанную обложку; чистить только при смене трека (`docs/vivo-island.md:91-92`, `card-cover.md:68-71`).
2. **Для системного медиа-уведомления/локскрина** — `MediaMetadata.artworkData` (JPEG ≤ 320 px, quality 82; `AlbumArtLoader.kt:40-41,129-142,215-227`). В `PlayerViewModel.executePlay` байты готовятся `artworkBytes(track)` (`PlayerViewModel.kt:1366-1371`, `:1094-1097`); при `TransactionTooLargeException` (большая очередь с байтами) очередь повторно отправляется **без** `artworkData` (`PlayerViewModel.kt:1111-1127`).

**Нормализация URL обложки:** эталон отдаёт `Track.artworkUri` как есть, без замены `{size}` и без принудительного https. Заметки `card-cover.md` (10 подводных камней) требуют: единый нормализатор, `{size}` → `480`, https по умолчанию (http может блокироваться новыми версиями компонента), без `content://`, без «вечной» негативной кэш-записи, не затирать пустым. Для Yandex Music это надо делать (см. §4.2).

### 2.2 Прогресс/seek, play/pause/next/prev, repeat, shuffle, скорость

В сервисе для этого **нет специального кода** — всё идёт через стандартные `Player`-команды Media3/ExoPlayer:

- `onConnect` отдаёт контроллеру **все** player-команды: `Player.Commands.Builder().addAllCommands().build()` (`PlayerService.kt:122-124`) и набор session-команд `DEFAULT_SESSION_AND_LIBRARY_COMMANDS` + кастомные (`:112-121`). В `DEFAULT_SESSION_COMMANDS` уже входит `COMMAND_CODE_SESSION_SET_RATING = 40010` (проверено по `media3-session-1.5.1.aar`).
- `ExoPlayer` создаётся с `AudioAttributes(USAGE_MEDIA, AUDIO_CONTENT_TYPE_MUSIC)` и `setHandleAudioBecomingNoisy(true)` (`PlayerService.kt:69-78`).
- `durationMs` кладётся в `MediaMetadata` (`Track.kt:54`), позиция/длительность/скорость/repeatMode транслируются Media3 в `PlaybackState`.
- **Repeat:** бит `128` включает кнопку на карточке; клик приходит как стандартный `setRepeatMode` (player-команда). В приложении цикл `OFF → ALL → ONE → OFF` (`PlayerViewModel.kt:550-560`), контроллер меняет `c.repeatMode`, событие `onRepeatModeChanged` обновляет UI (`:218-220`). В `customLayout` эталон repeat-кнопку **не** добавляет — только ❤️.
- **Shuffle:** `c.shuffleModeEnabled = next` (`PlayerViewModel.kt:562-567`), на карточке отдельной кнопки нет.
- **Next/Prev:** `c.seekToNextMediaItem()` (`:462`); `previous()` — если позиция > 3000 мс, `c.seekTo(0L)`, иначе `c.seekToPreviousMediaItem()` (`:468-476`).
- **Seek:** `c.seekTo(target)` с клампом в `[0, duration]` (`:479-490`); UI-тикер 200 мс только для интерфейса (`:1456-1471`).
- **Play/Pause:** `c.pause()` / при `STATE_ENDED` — `seekToDefaultPosition` + `prepare()` + `play()` (`:430-457`).
- **Speed:** `controller.playbackParameters = PlaybackParameters(clamped 0.5..2.0)` (`:569-573`).
- **Клик по карточке** открывает `MainActivity`: `PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), FLAG_UPDATE_CURRENT or FLAG_IMMUTABLE)` передан в `MediaLibrarySession.Builder.setSessionActivity(...)` (`PlayerService.kt:310-319`).

### 2.3 ❤️ Лайк

**Кнопка на карточке.** Два условия: бит `64` в `support_event` + кнопка в custom layout:

```kotlin
private fun updateCustomLayout() {                                    // PlayerService.kt:372-380
    val isFav = player.currentMediaItem?.mediaId?.let { store.isFavorite(it) } == true
    val favorite = CommandButton.Builder()
        .setDisplayName(if (isFav) "unfavorite" else "favorite")
        .setIconResId(if (isFav) R.drawable.ic_favorite_filled else R.drawable.ic_favorite)
        .setSessionCommand(SessionCommand(SessionCommand.COMMAND_CODE_SESSION_SET_RATING))
        .build()
    session.setCustomLayout(listOf(favorite))
}
```

Вызывается: при старте сервиса сразу после создания сессии (`PlayerService.kt:321`), на каждом `onMediaItemTransition` (`:89`), после каждого `applyFavorite` (`:394`).

**Приём клика с карточки.** Два перегруженных `onSetRating` (`PlayerService.kt:229-252`):

- `onSetRating(mediaSession, controller, rating)` — для текущего трека: `(rating as? HeartRating)?.isHeart ?: ERROR_NOT_SUPPORTED`; id берётся из `player.currentMediaItem?.mediaId ?: ERROR_INVALID_STATE`; `applyFavorite(id, isFav)`; результат `SessionResult(RESULT_SUCCESS)`.
- `onSetRating(mediaSession, controller, mediaId, rating)` — для произвольного трека (очередь/список): то же, но id = `mediaId`.

**Применение (`applyFavorite`, `PlayerService.kt:382-396`):**

1. `store.setFavorite(mediaId, favorite)` (SharedPreferences `favorites`, `LibraryStore.kt:227-236`).
2. Цикл по всей очереди: для каждого элемента с тем же `mediaId` — `player.replaceMediaItem(i, item.withFavorite(favorite))` (`:387-392`). `withFavorite` пересобирает `overallRating = HeartRating(favorite)` и заново кладёт `support_event`. Именно это перекрашивает сердечко: карточка читает `RATING`, а не `USER_RATING` (`docs/vivo-island.md:46-50`; `favorite-playlist.md:39-79`). Отдельного вызова `setOverallRating` на плеере нет — только пересборка метаданных и `replaceMediaItem`.
3. `updateCustomLayout()` — иконка/displayName кнопки.
4. `session.notifyChildrenChanged(VivoIsland.FAVORITE_LIST_ID, store.favorites().size, null)` — обновить список «Избранное» у подписанного контроллера.

**Лайк из UI приложения (`PlayerViewModel.setFavorite`, `PlayerViewModel.kt:511-546`):**

- оптимистично пишет `store.setFavorite` и обновляет `state.favorites`; запоминает `localFavoriteAt[mediaId] = SystemClock.elapsedRealtime()`;
- если `mediaId` — текущий (`c.currentMediaItem?.mediaId`), вызывает `c.setRating(HeartRating(favorite))` (`:533`), иначе `c.setRating(mediaId, HeartRating(favorite))` (`:535`);
- через `FAVORITE_SYNC_GRACE_MS + 150` мс вызывает `syncFavoriteFromMetadata(c)` (`:542-545`).

**Обратный синк (лайк с карточки → UI приложения).** `syncFavoriteFromMetadata` (`PlayerViewModel.kt:1262-1274`): берёт `c.currentMediaItem.mediaMetadata.overallRating as? HeartRating`, сравнивает `isHeart` с `state.favorites`; если лайк недавно менялся локально (в пределах 2 с) — игнорирует; иначе обновляет `store` и state. Вызывается из `onMediaMetadataChanged` (`:235-241`), `refreshQueueFromController` (`:1202`, в т.ч. из `onTimelineChanged`, `:231-233`), `onControllerConnected` (`:1051`).

### 2.4 Текст: `lrc_change`

**Отправка (`PlayerService.kt:398-404` + `VivoIsland.kt:47-51`):**

```kotlin
private fun pushLrc(clearIfEmpty: Boolean) {
    val item = player.currentMediaItem ?: return
    val lrc = store.getLrc(item.mediaId)
    if (lrc.isNullOrBlank() && !clearIfEmpty) return
    session.setSessionExtras(VivoIsland.lrcExtras(item.mediaId, lrc.orEmpty()))
    lastLrcPushAt = SystemClock.elapsedRealtime()
}

fun lrcExtras(mediaId: String, lrc: String): Bundle = Bundle().apply {
    putString("vivomusicmix.meida.extra.key.action", "vivomusicmix.extra.lrc_change")
    putString("vivomusicmix.extra.key.lyric", lrc)
    putString("vivomusicmix.extra.key.meidia_id", mediaId)
}
```

Все три значения — `String`. `lrc` — **весь LRC целиком** (не одна строка), карточка сама скроллит по времени.

**Когда отправляется:**

| Триггер | clearIfEmpty | Где |
|---|---|---|
| Смена текущего трека (`onMediaItemTransition`, любая причина) | `true` — шлёт событие даже без текста, с `lyric=""`, чтобы сбросить старый текст | `PlayerService.kt:85-91` |
| Кастомная команда `CMD_RELOAD_LRC` (текст загрузили/выбрали/нашли для текущего трека; также после реконнекта контроллера) | `true` | `PlayerService.kt:261-264`; вызовы из VM: `PlayerViewModel.kt:668`, `:888`, `:1081` |
| Периодический тикер `lrcTicker` каждые 25 с | `false` — если текста нет, `pushLrc` молча выходит и extras не трогает | `PlayerService.kt:55-62`, `:322`, `:327-328` |
| Подключение нового контроллера | — | В эталоне хук на `onConnect` не делает push; вместо этого VM после (пере)подключения шлёт `CMD_RELOAD_LRC` (`PlayerViewModel.kt:1079-1082`). Для нового внешнего контроллера (карточка после рестарта) сработает тикер/следующая смена трека |

`lrcTicker`: `run() { if (SystemClock.elapsedRealtime() - lastLrcPushAt >= LRC_RESEND_MS) pushLrc(clearIfEmpty = false); handler.postDelayed(this, LRC_RESEND_MS) }`; стартует через `handler.postDelayed(lrcTicker, LRC_RESEND_MS)` в `onCreate` (`:322`), снимается в `onDestroy` (`:328`). `lastLrcPushAt` обновляется при каждом реальном `setSessionExtras` (`:403`).

**Правила из заметок:**
- пустой `Bundle` в `setSessionExtras` не отправлять — сотрёт уже полученные extras (`docs/vivo-island.md:81-82`; `protocols.md:110`); в эталоне всегда непустой Bundle из трёх строк;
- `lrc_change` — событие, а не поток: отправка при смене трека + переотправка ~раз в 25 с для поздно подключившихся (`protocols.md:103-119`);
- не путать с `ucar.media.metadata.LYRICS_*` (JoviInCar) — другие ключи и правила; `LYRICS_LINE` и `music.media.extras.*` запрещены (`protocols.md:24-30`, `docs/vivo-island.md:83-84`).

**Откуда берётся LRC в эталоне:**

- Хранилище: `LibraryStore` SharedPreferences `"miniplayer_prefs"`, ключ `"lrc:<mediaId>"` (`LibraryStore.kt:250-265`, `:614`); `null/blank` → удалить.
- Ручная привязка файла: `attachLrc(uri)` через `ContentResolver.openInputStream` с лимитом 1 МиБ (`PlayerViewModel.kt:677-706`, `:1487-1500`); `decodeLrcBytes` — UTF-8, при `\uFFFD` fallback windows-1251, снятие BOM (`:1682-1695`).
- Автопоиск рядом с локальным треком: `findLrcNearby()` (`:708-729`), `findLrcText` (`:1563-1576`), запрос MediaStore.Files по `RELATIVE_PATH` + `<baseName>.lrc` (и `.LRC`, и регистронезависимый `LIKE`) на API 29+ (`:1578-1610`), прямой путь на API < 29 (`:1644-1677`).
- Онлайн-треки без текста: `ensureOnlineLyrics(track)` (`PlayerViewModel.kt:870-891`) → `LyricsClient.fetchSynced(title, artist, durationMs)` (`online/LyricsClient.kt:22-37`): `GET https://lrclib.net/api/search?track_name=<enc>[&artist_name=<enc>]`, заголовки через `OpenverseClient.httpGet`, UA `MiniPlayer/2.0 (Android; https://github.com/; lyrics lookup)`, выбор `syncedLyrics` (`pickBestSynced`, `:39-64`) с нечётким сравнением названия/исполнителя (`looseMatch`/`normalize`, `:66-76`) и допуском по длительности `MAX_DURATION_DIFF_MS = 8_000L` (`:19`). Найденный текст кладётся в `store.setLrc` и, если трек всё ещё текущий, обновляется state + `CMD_RELOAD_LRC` (`PlayerViewModel.kt:884-889`). Попытка одна на трек за сессию (`onlineLyricsTried`, `:175-176`, `:875`).

### 2.5 Списки: `current` / `favorite` / `local` + пользовательские плейлисты

**Типы элементов browse-дерева:**

- Папка (`folderItem`, `PlayerService.kt:410-421`): `mediaId` = id папки; метаданные: `title`, `isBrowsable=true`, `isPlayable=false`, `mediaType=MEDIA_TYPE_FOLDER_MIXED`; extras не нужны.
- Трек: `Track.toMediaItem(...)` — `isBrowsable=false`, `isPlayable=true`, `mediaType=MEDIA_TYPE_MUSIC`, `overallRating=HeartRating(isFav)`, `extras=support_event 4095`.

**Дерево (`PlayerService.kt:408-493`):**

| `parentId` | Что вернёт `onGetChildren` | Где |
|---|---|---|
| `miniplayer_root` (`ROOT_ID`) | 3 стандартные папки: `vivomusicmix_current_list` («Сейчас играет»), `vivomusicmix_favorite_list` («Избранное»), `vivomusicmix_local_list` («Локальные треки»), затем папки всех пользовательских плейлистов `playlist:<uuid>` с именем плейлиста | `rootChildren()`, `:459-466` |
| `vivomusicmix_local_list` | Все треки локальной библиотеки (`libraryTracks()` = `store.cachedTracks()`, если пусто — `store.loadAudioTracks()`) с актуальным `HeartRating` | `:481-482`, `:423-426` |
| `vivomusicmix_favorite_list` | Треки локальной библиотеки, чей `mediaId` есть в `store.favorites()`, `HeartRating(true)` | `:483-485` |
| `vivomusicmix_current_list` | Текущая очередь плеера: элементы `player.getMediaItemAt(i)` c обновлённым `HeartRating` | `:486-489` |
| `playlist:<id>` | Треки плейлиста в порядке `Playlist.trackIds`, разрешённые через `libraryTracks().associateBy { mediaId }` (неизвестные пропускаются), `HeartRating` по избранному | `playlistChildren()`, `:468-475` |
| любой другой | `emptyList()` | `:491` |

**`onGetLibraryRoot`** (`:181-186`): всегда `LibraryResult.ofItem(rootItem(), params)`, где `rootItem() = folderItem("miniplayer_root", "MiniPlayer")` (`:408`).

**`onGetItem`** (`:188-203`, `itemForId`, `:430-449`): возвращает папку для `ROOT_ID`, трёх фиксированных id и `playlist:<id>`; для трека — `libraryTracks().firstOrNull { mediaId }` с `HeartRating`, иначе ищет в текущей очереди (`currentQueueItem`, `:451-457`); если не найден — `LibraryResult.ofError<MediaItem>(SessionError.ERROR_NOT_SUPPORTED)`; исключение — `ERROR_UNKNOWN`.
Важно: `onSubscribe`/`onUnsubscribe` в эталоне **не переопределены**; дефолтный `MediaLibrarySession.Callback.onSubscribe` в Media3 1.5.1 сам вызывает `onGetItem` и подписывает, если элемент найден (дефолтный `onUnsubscribe` возвращает `ofVoid`). Поэтому `onGetItem` обязан узнавать три фиксированных id (и корень/плейлисты).

**`onGetChildren`** (`:205-227`): берёт полный список `childrenOf(parentId)`, режет по `page`/`pageSize` с `Long`-арифметикой (защита от переполнения `Int` при `page * pageSize` от внешнего контроллера; отрицательные значения → 0): `from = min(page*pageSize, size)`, `to = min(from + pageSize, size)`, `LibraryResult.ofItemList(slice, params)`; при исключении — `LibraryResult.ofError(SessionError.ERROR_UNKNOWN)`.

**`onAddMediaItems`** (`:131-179`) — вызывается Media3, когда контроллер (карточка) добавляет элементы (клик по треку/папке в списке или `setMediaItems`): для каждого входа:
1. `item.localConfiguration != null` (готовый элемент, например от ViewModel с `artworkData`/URI) → `item.withFavorite(item.mediaId in favorites)` (обновляет только рейтинг/extras);
2. `byId[item.mediaId] != null` (id известен среди локальных треков) → `known.toMediaItem(isFavorite)`;
3. `mediaId.startsWith("playlist:")` (папка плейлиста) → берётся первый существующий трек плейлиста и возвращается как playable-item;
4. иначе — `Futures.immediateFailedFuture(IllegalArgumentException("Unresolved mediaId: ..."))`. Никогда не возвращать «сырой» `MediaItem` без `localConfiguration` — ExoPlayer на нём падает (комментарий `:167-168`).

**`notifyChildrenChanged`** (сигнатура `notifyChildrenChanged(parentId: String, itemCount: Int, params: LibraryParams?)`):
- `applyFavorite` → `notifyChildrenChanged("vivomusicmix_favorite_list", store.favorites().size, null)` (`:395`);
- `CMD_PLAYLISTS_CHANGED` (`:266-277`): `notifyChildrenChanged(ROOT_ID, 3 + playlists.size, null)` и для каждого плейлиста `notifyChildrenChanged("playlist:<id>", playlist.trackIds.size, null)`; команду шлёт VM после любого изменения плейлистов (`mutatePlaylists`, `PlayerViewModel.kt:1441-1454` → `sendCustomCommand(PlayerService.CMD_PLAYLISTS_CHANGED)`).
- Для `CURRENT_LIST_ID` эталон `notifyChildrenChanged` не вызывает (список обновляется при новом `subscribe`/`onGetChildren`).

**Особенности/дыры эталона, которые важно не копировать в Yandex Music:**
- `favorite_list` строится только из `libraryTracks()` (локальные MediaStore) + `onGetItem` умеет дорезолвить трек из текущей очереди. Онлайн-треки из избранного, не лежащие в локальной библиотеке/очереди, в списке не появятся, а `onAddMediaItems` для них упадёт с `Unresolved mediaId`.
- Удалённые/недоступные треки (`trackIds`, которых нет в `libraryTracks`) молча выпадают из `playlistChildren`.
- `CURRENT_LIST_ID` в `onAddMediaItems` не обрабатывается как папка (только `playlist:`), но элементы очереди разрешаются ветками 1–2.

### 2.6 Прочее по эталону

- `onDestroy` (`PlayerService.kt:327-336`): снимает `lrcTicker`, освобождает эквалайзер, `session.release()`, `player.release()`.
- `onGetSession` (`:325`): возвращает `session` без проверки пакета контроллера (сервис `exported=true`).
- Эталон не настраивает `MediaNotificationProvider`/канал уведомлений — используется дефолт Media3.
- После гибели процесса очередь живёт в памяти `PlayerService`; `lrcTicker`/`pushLrc` при пустом `currentMediaItem` ничего не делают (`:399`). Восстановление последнего трека после рестарта процесса не реализовано.

---

## 3. Точные сигнатуры и потоки вызовов Media3 (с номерами строк)

### 3.1 Сервис и сессия

| Что | Сигнатура / выражение | Файл:строки |
|---|---|---|
| Класс | `class PlayerService : MediaLibraryService()` | `PlayerService.kt:44` |
| Поля | `private lateinit var player: ExoPlayer`; `private lateinit var session: MediaLibrarySession` | `:46-47` |
| ExoPlayer | `ExoPlayer.Builder(this).setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true).setHandleAudioBecomingNoisy(true).build()` | `:69-78` |
| Activity-интент | `PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)` | `:310-315` |
| Создание сессии | `MediaLibrarySession.Builder(this, player, callback).setSessionActivity(sessionActivity).build()` | `:317-319` |
| `onGetSession` | `override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session` | `:325` |
| Старт тикера | `handler.postDelayed(lrcTicker, LRC_RESEND_MS)` | `:322` |
| `onDestroy` | `handler.removeCallbacks(lrcTicker); equalizer.release(); session.release(); player.release(); super.onDestroy()` | `:327-336` |

### 3.2 Колбэки `MediaLibrarySession.Callback` (объект `callback`, `PlayerService.kt:106-308`)

| Метод (точная сигнатура Kotlin) | Строки | Суть |
|---|---|---|
| `override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult` | 108-129 | `sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon().add(SessionCommand(CMD_RELOAD_LRC, Bundle.EMPTY))...build()`; `playerCommands = Player.Commands.Builder().addAllCommands().build()`; `AcceptedResultBuilder(session).setAvailableSessionCommands(sessionCommands).setAvailablePlayerCommands(playerCommands).build()` |
| `override fun onAddMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>>` | 131-179 | Резолв в playable `MediaItem` (4 ветки, см. §2.5); успех — `Futures.immediateFuture(resolved)`, ошибка — `Futures.immediateFailedFuture(IllegalArgumentException(...))` |
| `override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: MediaLibraryService.LibraryParams?): ListenableFuture<LibraryResult<MediaItem>>` | 181-186 | `Futures.immediateFuture(LibraryResult.ofItem(rootItem(), params))` |
| `override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>>` | 188-203 | `LibraryResult.ofItem(item, null)` или `LibraryResult.ofError<MediaItem>(SessionError.ERROR_NOT_SUPPORTED)`; catch → `ERROR_UNKNOWN` |
| `override fun onGetChildren(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: MediaLibraryService.LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>>` | 205-227 | Пагинация, `LibraryResult.ofItemList(slice, params)`; catch → `LibraryResult.ofError(SessionError.ERROR_UNKNOWN)` |
| `override fun onSetRating(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, rating: Rating): ListenableFuture<SessionResult>` | 229-240 | Текущий трек; `HeartRating` → `applyFavorite(currentMediaItem.mediaId, isHeart)`; не HeartRating → `SessionError.ERROR_NOT_SUPPORTED`; нет текущего → `ERROR_INVALID_STATE`; успех → `SessionResult(SessionResult.RESULT_SUCCESS)` |
| `override fun onSetRating(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaId: String, rating: Rating): ListenableFuture<SessionResult>` | 242-252 | По `mediaId`; `applyFavorite(mediaId, isHeart)` |
| `override fun onCustomCommand(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult>` | 254-307 | `CMD_RELOAD_LRC` → `pushLrc(clearIfEmpty = true)`; `CMD_PLAYLISTS_CHANGED` → `notifyChildrenChanged(ROOT_ID, 3 + playlists.size, null)` + по каждому `playlist:<id>`; EQ-команды; иначе `SessionResult(SessionError.ERROR_NOT_SUPPORTED)` |

### 3.3 Методы сессии/плеера, которые вызывает сервис

| Вызов | Сигнатура (Media3 1.5.1) | Строки в `PlayerService.kt` |
|---|---|---|
| `session.setCustomLayout(listOf(favorite))` | `MediaSession.setCustomLayout(List<CommandButton>)` (session-wide, void; есть и перегрузка с `ControllerInfo`, возвращающая `ListenableFuture<SessionResult>`) | 379 |
| `session.setSessionExtras(bundle)` | `MediaSession.setSessionExtras(Bundle)` | 402 |
| `session.notifyChildrenChanged(id, count, null)` | `MediaLibrarySession.notifyChildrenChanged(String parentId, int itemCount, MediaLibraryService.LibraryParams? params)` | 268, 270-274, 395 |
| `player.replaceMediaItem(i, item)` | `Player.replaceMediaItem(int index, MediaItem mediaItem)` | 390 |
| `player.currentMediaItem`, `player.mediaItemCount`, `player.getMediaItemAt(i)` | `Player` getters | 236, 373, 387-389, 399, 452-454, 487-488 |
| `CommandButton.Builder()...build()` | `setDisplayName(CharSequence)`, `setIconResId(@DrawableRes int)`, `setSessionCommand(SessionCommand)` | 374-378 |
| `SessionCommand(SessionCommand.COMMAND_CODE_SESSION_SET_RATING)` | `SessionCommand(int commandCode)`, код `40010` | 377 |
| `MediaMetadata.Builder` в `folderItem` | `setTitle`, `setIsBrowsable(true)`, `setIsPlayable(false)`, `setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)` | 411-416 |
| `MediaItem.Builder` в `folderItem` | `setMediaId(id)`, `setMediaMetadata(metadata)` | 417-420 |
| `LibraryResult.ofItem(...)`, `ofItemList(...)`, `ofError(...)` | `androidx.media3.session.LibraryResult` static | 186, 196, 198, 223, 225 |
| `Futures.immediateFuture/immediateFailedFuture` | Guava `com.google.common.util.concurrent.Futures` | везде в callback |
| `HeartRating(isFav)` | `androidx.media3.common.HeartRating(boolean isHeart)`; `isHeart()` | `Track.kt:57,77`; `PlayerService.kt:234,248` |

### 3.4 Сторона контроллера (`PlayerViewModel`, для полноты)

| Действие | Код | Строки |
|---|---|---|
| Подключение | `val token = SessionToken(app, ComponentName(app, PlayerService::class.java)); val future = MediaController.Builder(app, token).buildAsync()`; слушатель на `ContextCompat.getMainExecutor(app)`; `future.get()` → `controller = c; c.addListener(playerListener); onControllerConnected(c)` | `PlayerViewModel.kt:1032-1048` |
| Отправка очереди | `ctrl.setMediaItems(items, pending.startIndex, 0L); ctrl.prepare(); ctrl.play()` (и `ctrl.shuffleModeEnabled = true` до этого), retry без `artworkData` | `:1106-1127` |
| Лайк | `c.setRating(HeartRating(favorite))` (текущий) / `c.setRating(mediaId, HeartRating(favorite))` | `:533`, `:535` |
| Кастомная команда | `c.sendCustomCommand(SessionCommand(action, Bundle.EMPTY), args)` | `:1504-1511` |
| EQ-команда с ответом | `c.sendCustomCommand(SessionCommand(action, Bundle.EMPTY), args)` → `future.get().extras` | `:1517-1547` |
| Repeat / shuffle / speed | `c?.repeatMode = next`; `c?.shuffleModeEnabled = next`; `controller?.playbackParameters = PlaybackParameters(clamped)` | `:559`, `:566`, `:572` |
| Очередь | `addMediaItem(index, item)`, `addMediaItems(items)`, `removeMediaItem(index)`, `moveMediaItem(from, to)`, `clearMediaItems()`, `seekTo(index, 0L)` | `:402`, `:422`, `:641`, `:648`, `:652`, `:634` |

### 3.5 Последовательности вызовов (что нужно повторить в Yandex Music)

**A. Старт трека из приложения:**
`PlayerViewModel.executePlay` → `MediaController.setMediaItems(items, startIndex, 0)` → Media3 вызывает `Callback.onAddMediaItems` (элементы уже с `localConfiguration` → ветка 1, добавляется `HeartRating` + `support_event`) → `prepare()` → `play()` → ExoPlayer меняет текущий элемент → `Player.Listener.onMediaItemTransition(mediaItem, reason)` в сервисе → `pushLrc(clearIfEmpty = true)` → `session.setSessionExtras(lrcExtras(...))` + `updateCustomLayout()`; параллельно `MediaSession` публикует `MediaMetadata` (с `overallRating` и `extras`) и `PlaybackState`.

**B. Клик ❤️ на карточке:**
vivo-контроллер → `MediaController.setRating(HeartRating(true))` → `MediaSession.Callback.onSetRating(session, controller, rating)` → `applyFavorite(currentMediaId, true)`:
`store.setFavorite` → для всех элементов очереди с этим id `player.replaceMediaItem(i, item.withFavorite(true))` → `session.setCustomLayout(...)` → `session.notifyChildrenChanged("vivomusicmix_favorite_list", favorites.size, null)` → ExoPlayer уведомляет контроллеры об изменении метаданных/плейлиста → карточка перекрашивает ❤️; в приложении `MediaController`-листенер `onMediaMetadataChanged` → `syncFavoriteFromMetadata`.

**C. Лайк в приложении:**
`toggleFavorite`/`setFavorite` → оптимистично `store.setFavorite` + state → `c.setRating(HeartRating(isFav))` или `c.setRating(mediaId, HeartRating(isFav))` → `onSetRating` (одна из двух перегрузок) → `applyFavorite` → `replaceMediaItem` + `setCustomLayout` + `notifyChildrenChanged`.

**D. Текст стал известен во время игры:**
VM: `store.setLrc(mediaId, lrc)` → (если трек текущий) `c.sendCustomCommand(SessionCommand("com.klla.miniplayer.RELOAD_LRC", Bundle.EMPTY), Bundle.EMPTY)` → `Callback.onCustomCommand` → `pushLrc(clearIfEmpty = true)` → `session.setSessionExtras(bundle)` → карточка получает `onExtrasChanged`.

**E. Изменение плейлистов:**
VM: `mutatePlaylists { ... }` → `store` → `sendCustomCommand(CMD_PLAYLISTS_CHANGED)` → `onCustomCommand` → `notifyChildrenChanged(ROOT_ID, 3 + N, null)` и для каждого `playlist:<id>` — `notifyChildrenChanged("playlist:<id>", size, null)`.

**F. Клик по треку в списке карточки:**
vivo-контроллер → `getChildren(parentId)` → `onGetChildren` → `LibraryResult.ofItemList` → пользователь жмёт трек → контроллер вызывает `addMediaItems`/`setMediaItems` → `Callback.onAddMediaItems` (элементы без `localConfiguration`, только `mediaId`+metadata) → резолв в playable → ExoPlayer играет → далее как A.

---

## 4. Что должна сделать модификация Yandex Music

### 4.0 Что уже есть в Yandex Music

- Сервис `com.yandex.music.shared.media.session.session.Media3LibraryService extends MediaLibraryService` (`yandex-music-apk/decompiled/jadx/sources/com/yandex/music/shared/media/session/session/Media3LibraryService.java:75`), в манифесте: `exported=true`, `foregroundServiceType=mediaPlayback`, два intent-filter — `androidx.media3.session.MediaLibraryService` и `android.media.browse.MediaBrowserService` (`decompiled/apktool/AndroidManifest.xml:340-346`). **Action `com.vivo.musicwidgetmix.support.service` отсутствует.**
- В APK уже есть классы Media3 session (`decompiled/apktool/smali/androidx/media3/session/MediaLibraryService.smali`, `MediaSessionService.smali`).
- Сессия создаётся обфусцированной обёрткой: `wom.a(MediaLibraryService)` с логом `"MediaSession3Wrapper"`, `"getOrCreateLibrarySession()"` (`decompiled/jadx/sources/defpackage/wom.java:59-82`), билдер `b01`, колбэк/состояние — `wom.i`, `qwm` и т.д. Имена обфускации привязаны к версии `2026.12.2` и могут смениться в следующем обновлении.
- Есть `Media3RatingScopedCache` (`.../session/common/state/source_info/`) — в приложении уже есть слой кэша рейтингов Media3, который стоит обследовать при реализации лайка.
- Пакет `ru.yandex.music` **не входит** в проверенные белые списки (`whitelist-packages.md:6-18`: проверены только клоны `com.apple.android.music` и `com.spotify.music` для атомных карточек; `ru.yandex.music` там нет). См. §4.8.

### 4.1 Manifest и доступ на устройстве

1. **Manifest:** добавить в сервис `com.yandex.music.shared.media.session.session.Media3LibraryService` action `com.vivo.musicwidgetmix.support.service` (отдельным `<intent-filter>` или в существующий). Атрибуты `exported=true`, `foregroundServiceType=mediaPlayback` уже есть. В эталоне: `AndroidManifest.xml:35-44`.
   - По заметкам (`docs/vivo-island.md:106-107`, `protocols.md:32-47`) этот action заставляет атомный плеер выбрать «合作控制器» (кооперативный контроллер), и только кооперативный путь обрабатывает `lrc_change`. Проверять на конкретной прошивке: для generic-контроллера (`z2`) заметки VTMUSIC также описывают обработку extras (`LrcUpdateEvent`, `z2$b.onExtrasChanged`) и требуют добавлять приложение **только в список отображения**, не в таблицу кооперативных плееров (`vtmusic/AGENTS.md`, `MusicSourceLists.kt:5-9`, `README.md:24`).
2. **Доступ (whitelist):** пакет `ru.yandex.music` менять нецелесообразно (ломает аккаунт/сервисы/подпись/обновления Яндекса). Значит, на устройстве нужен один из вариантов:
   - LSPosed-модуль `vivo-islandfix` / IslandFix с `ALLOW_ALL=true` или добавлением `ru.yandex.music` в `TARGET_PKGS` (снимает гейты `com.vivo.musicwidgetmix`: `s4.m0.e()/d()/b()/c()`, `utils.d.Z/W/Y`, `utils.d.e()` + `MusicWidgetMixService.n0()`, см. `islandfix/plan.md:49-59`, `islandfix/README.md:11-20`). Scope: `com.vivo.musicwidgetmix`, `com.vivo.systemuiplugin`.
   - `OriTweaks` → «More island music player apps» (app list; добавляет пакет в списки `w6.v0`/`s4.m0` и облачный whitelist, в SystemUI — в whitelist `mixMusicCallbackToQSCenter(100)`, чтобы скрыть дублирующее уведомление; `oritweaks/README.md:35,86`; scope `com.vivo.musicwidgetmix` + `com.android.systemui`).
   - Свой LSPosed-модуль по образцу VTMUSIC: display-списки `x7.v0.d/e` и `MusicListUtils.s` (на OriginOS 7), **не** добавлять в `x7.v0.b`.
   - Либо официальная заявка в vivo (для атомных уведомлений superx — другой протокол, кнопок ❤️ там нет; `docs/vivo-island.md:118-133`).
   - После правки списков — перезапустить/перезагрузить `com.vivo.musicwidgetmix` (Apply в OriTweaks / перезапуск процесса), включить приложение в «управлении источниками» атомного плеера и включить сам островок; на OriginOS 7+ — разрешить интеграцию сторонних приложений (`README.md:122-131`, `vtmusic/README.md:9-12`).
3. **Проверка, что vivo вообще видит сервис:** `adb shell dumpsys package ru.yandex.music | grep -A8 Media3LibraryService` (должен быть action `com.vivo.musicwidgetmix.support.service`), `adb shell dumpsys media_session | grep -i yandex`.

### 4.2 Сам островок: метаданные, обложка, базовые кнопки

| Требование | Как в эталоне | Что сделать в Yandex Music |
|---|---|---|
| `support_event=4095L` в `MediaMetadata.extras` каждого playable-item | `Track.kt:61,78`; `VivoIsland.kt:54-56` | При построении/обновлении `MediaMetadata` для текущего и всех элементов очереди добавлять `extras.putLong("vivomusicmix.media.metadata.support_event", 4095L)` (сохранять в `buildUpon()`, не терять при заменах). Это Long. Проверить, что Yandex-слой не перетирает `extras` при каждом обновлении метаданных (позиция/реклама/«волна»). |
| Название, исполнитель, альбом, длительность | `setTitle`, `setArtist`, `setAlbumTitle`, `setDurationMs` (`Track.kt:51-54`) | Убедиться, что в metadata текущего item есть title/artist/album/durationMs (duration > 0 нужен для бита 16 и прогресса). |
| Обложка для карточки | `setArtworkUri(artworkUri)` (`Track.kt:55`), только http(s); ~480 px | В `MediaMetadata.artworkUri` класть **https**-URL обложки Yandex (~400–480 px, без `%%`-плейсхолдеров; avatars.yandex.net обычно публичный, но проверить доступ без cookies/токена). Не ставить `content://`/`file://`. Не затирать непустую обложку пустым значением при обновлениях; менять только при смене трека. Один нормализатор URL (см. `card-cover.md:135-149`). |
| `artworkData` | 320 px JPEG q82, только для системного уведомления (`AlbumArtLoader.kt:40-41,129-142`; `Track.kt:62-64`) | Не обязательно для островка; если Yandex уже кладёт bitmap в metadata — не раздувать очередь (иначе `TransactionTooLargeException`, `PlayerViewModel.kt:1111-1127`). |
| `isBrowsable=false`, `isPlayable=true`, `mediaType=MEDIA_TYPE_MUSIC` | `Track.kt:58-60` | Проставить/проверить у playable-элементов. Для папок browse — наоборот. |
| Все player-команды | `onConnect`: `Player.Commands.Builder().addAllCommands().build()` (`PlayerService.kt:122-124`) | В `MediaSession.Callback.onConnect` (или хуке в существующий `wom`-колбэк) не ограничивать player-команды; проверить, что Yandex не сужает набор (иначе не будет seek/next/repeat). |
| Session commands | `DEFAULT_SESSION_AND_LIBRARY_COMMANDS` + кастомные (`:112-121`) | Минимум — дефолтные (там уже есть `SET_RATING=40010` и все library-команды). |
| `sessionActivity` | PendingIntent на `MainActivity` (`:310-319`) | У Yandex уже есть (`wom.java:71-73`: Intent на `MainScreenActivity` с action `ACTION_OPEN_PLAYER`, `need_expand=true`, requestCode 10501) — оставить. |
| ExoPlayer/аудиоатрибуты, becoming noisy | `:69-78` | У Yandex свой плеер — не трогать; важно лишь, чтобы `PlaybackState`/`MediaMetadata` были корректны. |

### 4.3 ❤️ Лайк

Необходимо реализовать четыре части:

1. **Кнопка.** `session.setCustomLayout(listOf(CommandButton))` с кнопкой:
   - `displayName`: `"favorite"` (не лайкнут) / `"unfavorite"` (лайкнут);
   - `iconResId`: иконка пустого/заполненного сердца (в эталоне `R.drawable.ic_favorite` / `ic_favorite_filled`, `PlayerService.kt:376`; в Yandex можно добавить свои vector-drawable в ресурсы APK или переиспользовать существующие иконки сердца, если они есть);
   - `sessionCommand = SessionCommand(SessionCommand.COMMAND_CODE_SESSION_SET_RATING)` (= `SessionCommand(40010)`).
   Вызывать: при создании/инициализации сессии; при каждой смене текущего трека (`onMediaItemTransition`); после каждого изменения лайка; при обновлении состояния лайка из UI приложения.
2. **Приём.** Обработать обе перегрузки `MediaSession.Callback.onSetRating`:
   - `(session, controller, rating)` — текущий трек (`player.currentMediaItem.mediaId`);
   - `(session, controller, mediaId, rating)` — трек по id.
   Логика: `val heart = (rating as? HeartRating)?.isHeart ?: return SessionResult(SessionError.ERROR_NOT_SUPPORTED)`; `heart == true` → лайк, `false` → снять лайк. Возвращать `SessionResult(SessionResult.RESULT_SUCCESS)`. Если текущего item нет — `ERROR_INVALID_STATE`.
3. **Применение лайка в Yandex Music.** Вызвать штатный механизм лайка приложения (то же действие, что кнопка «Мне нравится» в плеере/плейлисте «Мне нравится»; найти точку входа в декомпиляции; асинхронно, с очередью/идемпотентностью). Нужен маппинг `mediaId` → id трека Yandex (см. §4.5: формат `mediaId` должен позволять однозначно извлечь track id; для локальных/скачанных треков — их id/путь).
4. **Возврат состояния на карточку.** После (оптимистично — сразу, затем по ответу API) изменить метаданные элемента очереди:
   - `mediaMetadata.buildUpon().setOverallRating(HeartRating(newState)).setExtras(extrasWithSupportEvent).build()` — **только `overallRating`**, не `userRating` (`docs/vivo-island.md:46-50`; `favorite-playlist.md:39-79`);
   - заменить элемент в плеере: `player.replaceMediaItem(index, item.buildUpon().setMediaMetadata(md).build())` для всех элементов очереди с этим `mediaId` (`PlayerService.kt:387-392`). Если замена идёт со стороны контроллера/хука — использовать `MediaController.replaceMediaItem(index, item)` или тот же плеер сессии, иначе карточка не увидит новый `RATING`;
   - обновить `customLayout` (иконка/displayName);
   - `session.notifyChildrenChanged("vivomusicmix_favorite_list", newCount, null)`.
5. **Обратный синк:** при лайке/анлайке в UI Yandex Music обновлять `overallRating` в текущем элементе очереди (и в очереди), иначе карточка покажет старое сердце; при внешнем изменении с карточки — обновлять UI/кэш приложения (аналог `syncFavoriteFromMetadata` с grace-окном 2 с, `PlayerViewModel.kt:1262-1274`).
6. Если лайк требует сети/токена и падает — вернуть `SessionResult` с ошибкой и не менять `overallRating` (иначе сердце «врёт»). Если лайк недоступен для трека (например, реклама/радио) — можно не менять состояние и вернуть `RESULT_SUCCESS` либо ошибку, но обязательно переотправить неизменённый item/лейаут, если UI уже оптимистично переключился.

### 4.4 Лирика (`lrc_change`)

1. **Источник текста.** Получить от Yandex Music синхронизированный текст текущего трека (штатный lyrics-эндпоинт/кэш приложения). Привести к стандартному LRC: строки `[mm:ss.xx]текст` (mm — минуты, ss — секунды, xx — сотые; при наличии — `[mm:ss.SSS]`), весь текст одной строкой с `\n`. Если Yandex отдаёт только неподвижный текст без таймкодов — синхронного LRC нет: отправлять пустой `lyric` (или не отправлять строки; карточка покажет пустую зону). Кэшировать по track id (в памяти/на диске), чтобы при повторном включении текст был мгновенно.
2. **Отправка.** `session.setSessionExtras(Bundle().apply { putString("vivomusicmix.meida.extra.key.action", "vivomusicmix.extra.lrc_change"); putString("vivomusicmix.extra.key.lyric", lrc); putString("vivomusicmix.extra.key.meidia_id", currentMediaId) })` — три строки, типы `String`, опечатки сохранены. `Bundle` никогда не пустой (даже если текста нет — `lyric=""`).
3. **Триггеры:**
   - **Смена текущего трека** (`onMediaItemTransition` / аналог в Yandex-плеере): всегда отправлять событие; если текста ещё нет — с `lyric=""` (сброс старого текста), если текст уже в кэше — сразу с текстом.
   - **Текст догрузился/изменился для текущего трека** (после сетевого запроса, выбора, реконнекта): отправить с актуальным `mediaId` и полным LRC (в эталоне — `CMD_RELOAD_LRC` → `pushLrc(clearIfEmpty = true)`).
   - **Периодически каждые 25 с** (`LRC_RESEND_MS = 25_000L`): если с последней отправки прошло ≥ 25 с и текст непустой — переотправить (для контроллера, подключившегося позже). Если текста нет — ничего не отправлять (не затирать extras). Проверка условия именно `>=`, а не `<` (`protocols.md:113-119`).
   - **При подключении нового контроллера** (`onConnect`): желательно сразу отправить текущий `lrc_change` (или хотя бы не ждать 25 с); в эталоне это делает VM после реконнекта (`PlayerViewModel.kt:1079-1082`), для внешнего контроллера — тикер.
4. **Синхронизация с метаданными:** `meidia_id` должен совпадать с `mediaId` текущего `MediaItem`; первый push после смены трека — уже после того, как новый item стал текущим, иначе карточка отбросит текст.
5. **Чего не делать:** не отправлять пустой/`null` Bundle; не писать `ucar.media.metadata.LYRICS_WHOLE/LYRICS_STATUS/LYRICS_LINE`, `music.media.extras.*` (это отдельный протокол JoviInCar; для островка не нужен; `LYRICS_LINE` запрещён); не слать `lrc_change` чаще ~1 раза в несколько секунд без необходимости.
6. **Асинхронность и смена трека:** запрос текста для трека A может завершиться, когда играет уже трек B — перед отправкой сверять `currentMediaId == requestTrackId`. Ошибки сети не должны ронять сервис; при отсутствии текста просто не шлём строки.
7. **Опционально (не для островка):** та же асинхронная загрузка текста может параллельно писать `ucar.media.metadata.*` в `MediaMetadata.extras` для JoviInCar (`protocols.md:3-28`), но это отдельная задача и отдельные ключи.

### 4.5 Списки, плейлисты, `onAddMediaItems`

В Yandex Music browse-дерево нужно строить не из локальной MediaStore-библиотеки, а из моделей Yandex (очередь, «Мне нравится», скачанное/локальное, плейлисты пользователя). Требования протокола:

1. **`onGetLibraryRoot`** → `LibraryResult.ofItem(rootFolder, params)`. Root: `mediaId` = внутренний id (например `"yandex_root"`), metadata: title (например `"Yandex Music"`), `isBrowsable=true`, `isPlayable=false`, `mediaType=MEDIA_TYPE_FOLDER_MIXED`.
2. **`onGetChildren(parentId, page, pageSize, params)`** — пагинация (Long-арифметика, `page`/`pageSize` clamp ≥ 0, `LibraryResult.ofItemList(slice, params)`; при ошибке — `ERROR_UNKNOWN`, не исключение):
   - `vivomusicmix_current_list` → текущая очередь (в порядке очереди; метаданные + `HeartRating` по актуальному лайку; можно переиспользовать сами элементы `player.getMediaItemAt(i)`, обновив рейтинг/`support_event`);
   - `vivomusicmix_favorite_list` → **все** лайкнутые треки из «Мне нравится» Yandex (не только локальные/скачанные), с полными метаданными (`title`, `artist`, `albumTitle`, `durationMs`, `artworkUri` https, `overallRating=HeartRating(true)`, `extras support_event=4095`, `isBrowsable=false`, `isPlayable=true`, `mediaType=MUSIC`). Если лайков много — поддерживать пагинацию (карточка может запрашивать страницами) и кэш метаданных;
   - `vivomusicmix_local_list` → скачанные/локальные треки Yandex (или пустой список, если их нет; ошибку не возвращать). Треки с `artworkUri` https, `support_event`;
   - `playlist:<playlistId>` (опционально, если добавляем пользовательские плейлисты) → треки плейлиста в порядке плейлиста. В `ROOT_ID` после трёх стандартных папок можно вернуть папки плейлистов пользователя (или одну папку «Плейлисты» → вложенные папки; эталон использует плоский список `playlist:<id>`). Для Yandex логично: три фиксированные папки + папки «Мои плейлисты»/плейлисты пользователя.
   - любой другой id → `emptyList()`.
3. **`onGetItem(mediaId)`** — обязан возвращать папки для root, трёх фиксированных id и каждой папки-плейлиста (иначе дефолтный `onSubscribe` не подпишет контроллер), а для треков — playable `MediaItem` с полными метаданными (по кэшу метаданных, текущей очереди, «Мне нравится», плейлистам). Неизвестный id → `LibraryResult.ofError(SessionError.ERROR_NOT_SUPPORTED)`.
4. **`onAddMediaItems`** — ключевое место для Yandex:
   - элементы, пришедшие от приложения/уже с `localConfiguration` (реальным URI/DataSource) → пропускать, обновив `HeartRating`/`support_event` (ветка 1 эталона);
   - элементы, пришедшие из browse-списка (обычно только `mediaId` + metadata, без URI) → **нельзя** просто вернуть их ExoPlayer'у; нужно резолвить `mediaId` в playable-элемент, который умеет играть плеер Yandex. Поскольку стрим-URL Yandex требуют OAuth-токен/подпись и живут недолго, правильный путь — получать трек через внутренний репозиторий/API приложения (как это делает сама Yandex Music при старте трека) и либо использовать уже настроенный `MediaSource.Factory`/`DataSource` приложения, либо конвертировать в элемент очереди приложения. Если резолв невозможен — `Futures.immediateFailedFuture(IllegalArgumentException(...))`, как в эталоне (не возвращать «сырой» item);
   - клик по папке-плейлисту (если карточка пришлёт `mediaId` папки в `onAddMediaItems`): вернуть первый доступный трек плейлиста (как `PlayerService.kt:153-165`) или first track из фактического списка;
   - для треков из «Мне нравится»/плейлистов, не входящих в текущую очередь, нужно уметь добавить их в очередь/запустить (Yandex-плеер должен принять элемент: `mediaId`, metadata, URI/DataSource). Проверить сценарий «карточка → список → клик по треку, которого нет в очереди» — это главный риск интеграции.
5. **`notifyChildrenChanged(parentId, itemCount, null)`:**
   - после каждого изменения лайка (в т.ч. с карточки) — `notifyChildrenChanged("vivomusicmix_favorite_list", favoritesCount, null)`;
   - после изменения плейлистов/очереди — `notifyChildrenChanged(ROOT_ID, 3 + playlistsCount, null)` и по каждому `playlist:<id>` с его размером (по аналогии с `CMD_PLAYLISTS_CHANGED`, но в Yandex можно вызывать напрямую из слоёв, меняющих данные, без кастомной команды);
   - при изменении текущей очереди — желательно `notifyChildrenChanged("vivomusicmix_current_list", queueSize, null)` (эталон этого не делает — улучшение);
   - при изменении списка скачанных — `notifyChildrenChanged("vivomusicmix_local_list", count, null)`.
6. **Подписки:** `onSubscribe`/`onUnsubscribe` можно не переопределять (дефолт вызывает `onGetItem` → `ofVoid`), но тогда `onGetItem` обязателен для всех папок. Если в Yandex-хуке проще — переопределить `onSubscribe`, возвращая `LibraryResult.ofVoid()` для известных id и `ERROR_NOT_SUPPORTED` для остальных.

### 4.6 Повтор, прогресс, play/pause/next/prev

- Отдельного кода в сервисе не требуется: достаточно бита `128` в `support_event` и полного набора player-команд в `onConnect`. Убедиться, что Yandex-плеер:
  - транслирует `repeatMode` (`OFF/ALL/ONE`) в `PlaybackState` и принимает `setRepeatMode` (иначе кнопка повтора на карточке не будет работать/отображать состояние);
  - транслирует `duration`, `position`, `playbackSpeed`, `playWhenReady`, `playbackState` (для бита 16); длительность можно брать из metadata, даже пока плеер не готов;
  - принимает `seekTo`, `seekToNextMediaItem`, `seekToPreviousMediaItem`, `play`, `pause`.
- Если собственный `MediaSession.Callback.onConnect` в Yandex ограничивает player-команды — снять ограничение или добавить нужные (`COMMAND_SET_REPEAT_MODE`, `COMMAND_SEEK_TO`, `COMMAND_SEEK_TO_NEXT*`, `COMMAND_SEEK_TO_PREVIOUS*`, `COMMAND_PLAY_PAUSE`, `COMMAND_SET_SPEED` и т.д.).

### 4.7 Матрица «требование → эталон → Yandex Music»

| Требование | Эталон (файл:строки) | Yandex Music: что сделать |
|---|---|---|
| Action `com.vivo.musicwidgetmix.support.service` | `AndroidManifest.xml:42` | Добавить в intent-filter `Media3LibraryService` (`AndroidManifest.xml:340-346`) |
| `support_event=4095L` (Long) в каждом playable `MediaMetadata.extras` | `VivoIsland.kt:19,33,54-56`; `Track.kt:61,78` | Инжектить при сборке/обновлении metadata; сохранять при `buildUpon` и `replaceMediaItem` |
| `overallRating = HeartRating` | `Track.kt:57,77`; `PlayerService.kt:234,248` | Хук `onSetRating` (обе перегрузки) + запись `overallRating` в metadata очереди |
| Custom layout ❤️ (`CommandButton`, `SessionCommand(40010)`) | `PlayerService.kt:372-380` | `session.setCustomLayout(listOf(favoriteButton))` при старте/смене трека/лайке |
| `replaceMediaItem` после лайка | `PlayerService.kt:387-392` | Обновлять item в ExoPlayer сессии (все дубликаты mediaId) |
| `notifyChildrenChanged(favorite_list, count)` | `PlayerService.kt:395` | После каждого изменения списка «Мне нравится» |
| `lrc_change` (3 строковых ключа, опечатки) | `VivoIsland.kt:41-51`; `PlayerService.kt:398-404` | `session.setSessionExtras` из lyrics-слоя Yandex + на transition |
| Периодичность 25 с, `>=`, без пустого Bundle | `PlayerService.kt:55-62,322,530` | Тот же алгоритм (Handler/корутина в сервисе/хуке) |
| Browse `vivomusicmix_current_list` | `PlayerService.kt:486-489` | Дети — текущая очередь |
| Browse `vivomusicmix_favorite_list` | `PlayerService.kt:483-485` | Дети — все лайкнутые треки Yandex (не только локальные) |
| Browse `vivomusicmix_local_list` | `PlayerService.kt:481-482` | Дети — скачанные/локальные (или пусто) |
| Пользовательские плейлисты `playlist:<id>` | `PlayerService.kt:426-428,459-475` | Опционально: папки плейлистов пользователя + треки |
| `onGetLibraryRoot`, `onGetItem`, `onGetChildren` (пагинация), `onAddMediaItems` | `PlayerService.kt:131-227` | Реализовать/расширить в `MediaLibrarySession.Callback` Yandex (хук в `b01`/`wom`-обёртку или smali-патч) |
| Обложка https ~480 px | `Track.kt:43-45,55`; `docs/vivo-island.md:86-94` | Нормализовать `artworkUri` Yandex до https 400–480 px, не затирать пустым |
| Player commands: все | `PlayerService.kt:122-124` | Не сужать `availablePlayerCommands` |
| `sessionActivity` | `PlayerService.kt:310-319` | Уже есть (`wom.java:71-73`) |

### 4.8 Подводные камни и ограничения

**Доступ/whitelist:**
- `ru.yandex.music` не в белом списке атомного плеера. Без root/LSPosed карточка, скорее всего, не подключится к сервису (по аналогии с `README.md:100-120`). Варианты: системный модуль (`vivo-islandfix` с `ALLOW_ALL`/`TARGET_PKGS`, `OriTweaks` app list, собственный модуль в стиле VTMUSIC) или заявка в vivo. Смена `applicationId` на `com.apple.android.music`/`com.spotify.music` для модифицированной Yandex Music нереалистична (конфликт с оригиналом, поломка серверных привязок/подписи/обновлений).
- На глобальных прошивках интеграция сторонних приложений может быть недоступна; на OriginOS 7+ нужно явно разрешить её в настройках (`README.md:126-129`).
- Кооперативный путь vs generic: не добавлять `ru.yandex.music` в таблицу кооперативных плееров (`x7.v0.b`) без реализации фирменного интерфейса — иначе контроллер не создастся (`vtmusic/AGENTS.md`, `MusicSourceLists.kt:5-9`). Action `com.vivo.musicwidgetmix.support.service` из эталона добавить; на конкретной прошивке проверить, не переводит ли он приложение на кооперативный путь с другими требованиями (по заметкам — переводит; тогда смотреть логи `com.vivo.musicwidgetmix`).
- После изменения списков/пакета — перезапуск `com.vivo.musicwidgetmix` и самого Yandex Music; старые карточки могут держать старый контроллер.
- Дублирующее медиа-уведомление Yandex в шторке: OriTweaks/свой модуль скрывают его через SystemUI whitelist (`mixMusicCallbackToQSCenter(100)`); без этого будут две карточки (островок + уведомление) — не баг протокола.

**Метаданные и лайк:**
- `support_event` должен быть в **каждом** обновлении метаданных и в первом item очереди; Yandex-код может пересоздавать `MediaMetadata` (например, при смене качества/рекламе/обновлении длительности) — без инжекта в общий билдер метаданных биты и `overallRating` потеряются, кнопки погаснут.
- Тип `support_event` — строго `Long` (`putLong`), не `Int`/`String`.
- `overallRating`, а не `userRating`: иначе сердце не перекрашивается, повторный клик снова шлёт «лайк», а не «анлайк».
- После изменения рейтинга нужно переотправить item (`replaceMediaItem`), иначе контроллер не увидит новый `RATING`.
- Замена текущего элемента в ExoPlayer может вызвать `onMediaItemTransition`/обновление метаданных: обработчики (push LRC, customLayout, notify) должны быть идемпотентными; следить, чтобы замена item не перезапускала воспроизведение (в эталоне `player.replaceMediaItem(i, item)` работает; в Yandex проверить на своём плеере, при необходимости сохранять позицию/не трогать текущий item, если метаданные можно обновить иначе).
- Лайк с карточки и из UI идут параллельно: нужна защита от гонок (grace-окно/очередь запросов к API), как `FAVORITE_SYNC_GRACE_MS = 2000` + `localFavoriteAt` (`PlayerViewModel.kt:511-546,1262-1274`), иначе поздний ответ метаданных откатит оптимистичный лайк.
- `mediaId` в metadata/extras/rating должен быть стабильным и совпадать во всех каналах (`lrc_change.meidia_id`, `onSetRating(mediaId)`, browse-элементы, `onAddMediaItems`).

**Текст:**
- Опечатки `meida`/`meidia`; пустой `Bundle` затирает extras; `lyric=""` — легитимный способ сбросить старый текст при смене трека; при отсутствии текста в тикере — не вызывать `setSessionExtras`.
- Условие переотправки `>= 25_000`, а не наоборот (`protocols.md:119`).
- Асинхронная загрузка текста: проверять актуальность `mediaId` перед push; не блокировать главный поток; ограничить размер (эталон 1 МиБ).
- Первый push после смены трека — только когда item уже текущий. Если отправить lyrics с новым id, пока metadata ещё старая, карточка может проигнорировать событие.
- `card-cover.md:82-133` (полевые наблюдения): карточка перекачивает обложку на каждое обновление metadata/`lrc_change`; при быстрой смене трека и нескольких записях подряд обложка может «свалиться» в однотонный placeholder. Практика: не плодить лишние записи в окне смены трека (отправлять `lrc_change` с пустым текстом и затем с текстом — это две записи; по возможности объединять/делать с задержкой, не повторять одинаковые metadata, не менять artworkUri без нужды). В эталоне это не оптимизировано (push на transition + push по `CMD_RELOAD_LRC`), для Yandex с асинхронной лирикой стоит предусмотреть дебаунс/коалесцинг и лог push'ей.
- Не писать `ucar.*` и `music.media.extras.*`; `LYRICS_LINE` запрещён.

**Обложка:**
- Карточка качает картинку сама: https, ~480 px, без `{size}`/`%%`-плейсхолдеров, без авторизации; большие оригиналы (1–2 МБ) могут отвалиться по таймауту. Проверить URL Yandex-обложки в браузере/curl без cookies. Не отдавать `content://`/`file://`; не затирать уже показанную обложку пустым `artworkUri`; при смене трека — обновлять. `artworkData` (bitmap) для островка бесполезен и раздувает Binder-транзакции.

**Browse / очередь:**
- `onGetChildren` вызывается с `page`/`pageSize` от внешнего процесса: отрицательные значения и переполнение `Int` нужно обрабатывать (эталон использует `Long`, `PlayerService.kt:215-222`); пустой список — валидный ответ, ошибка — только при реальном сбое.
- Дефолтный `onSubscribe` проверяет `onGetItem` — фиксированные parentId должны быть в `onGetItem`.
- `onAddMediaItems` не должен возвращать `MediaItem` без `localConfiguration` — ExoPlayer упадёт. Для Yandex главная сложность: элементы из списков приходят без playable-URI; резолв в поток требует внутреннего API/токена/DataSource приложения. Если просто положить `MediaItem` с `mediaId` и надеяться на Yandex-плеер — воспроизведение не стартует или упадёт.
- Списки «Избранное»/«Локальные»/плейлисты должны содержать полные metadata (включая https-обложку и `support_event`), а не только id — иначе карточка покажет пустые строки/серые обложки.
- После изменений списков (лайк, плейлист, скачивание, очередь) нужно дергать `notifyChildrenChanged` с актуальным `itemCount`, иначе счётчик/список у подписанного контроллера устареет.
- Эталонные дыры, которые в Yandex нужно закрыть: favorite_list только из локальной библиотеки; `onAddMediaItems` не умеет онлайн-треки; нет `notifyChildrenChanged` для `current_list`.
- Пагинация: `LibraryResult.ofItemList` должен получать срез; не игнорировать `pageSize`.

**Интеграция с Yandex Music (архитектура/риски):**
- Сессия и колбэк Yandex обфусцированы (`wom`, `b01`, `qwm`, `wom.i` и т.д.), имена меняются между версиями (`2026.12.2`, dex `classes.dex`/`classes2.dex`). Хук должен находить точки по сигнатурам/строкам (`"MediaSession3Wrapper"`, `"getOrCreateLibrarySession()"`), а не только по именам.
- Несколько процессов/потоков: `Media3Looper` (`HandlerThread("Music:Media3Looper", -16)`, `wom.java:43-54`), корутины; колбэки Media3 приходят на looper сессии; лайк/лирика асинхронны — синхронизировать состояние (очередь, favorites, lyrics cache) потокобезопасно.
- Yandex Music может использовать рекламу/«Мою волну»/радио, где лайк/текст/длительность ведут себя иначе; для не-треков (реклама) лучше не отдавать кнопки/лирику или отдавать пустые значения, не роняя сессию.
- Yandex-стримы требуют токен; `mediaId`/URI из browse-списков не должны вести в «сырой» ExoPlayer без авторизации. Проверять сценарий холодного старта: карточка → «Избранное» → трек, приложение до этого не играло.
- После убийства процесса Yandex Music карточка может показать последний трек/пустоту; сервис `Media3LibraryService` стартует заново, очередь в памяти пуста — нужно либо восстанавливать последний трек/очередь, либо корректно отдавать пустые списки и не падать (эталон не восстанавливает очередь).
- Регрессии: не ломать существующие `MediaBrowser`/Android Auto/Bluetooth-клиенты Yandex (тот же `MediaLibraryService`), не менять его `onConnect`-права для своих контроллеров; не ломать собственное уведомление/foreground-режим.
- JoviInCar (проекция в авто) ❤️ не показывает и использует отдельный `ucar.*`-протокол — не путать с островком (`favorite-playlist.md:81-85`).
- Официальные «атомные уведомления» (`notification.superx.*`, `docs/vivo-island.md:118-133`) — другой протокол без кастомных кнопок; для музыкальной карточки не подходит.

---

## 5. Чек-лист приёмки

### A. Манифест и доступ
- [ ] В `AndroidManifest.xml` модифицированного Yandex Music у `Media3LibraryService` есть action `com.vivo.musicwidgetmix.support.service` (плюс сохранены `androidx.media3.session.MediaLibraryService`, `android.media.browse.MediaBrowserService`), `exported=true`, `foregroundServiceType=mediaPlayback`.
- [ ] `adb shell dumpsys package ru.yandex.music | grep -B2 -A10 Media3LibraryService` показывает все три action.
- [ ] На устройстве снят whitelist для `ru.yandex.music` (IslandFix/OriTweaks/свой модуль), `com.vivo.musicwidgetmix` перезапущен, приложение разрешено как источник в атомном плеере, островок включён.

### B. Карточка островка
- [ ] При воспроизведении в Yandex Music карточка показывает название, исполнителя, альбом/обложку (не однотонный placeholder) и обновляет их при смене трека.
- [ ] `dumpsys media_session` для сессии Yandex: в `metadata` есть `vivomusicmix.media.metadata.support_event=4095` (Long) и `android.media.metadata.RATING` (HeartRating), в `state` — `position`, `speed`, `duration` > 0.
- [ ] Прогресс на карточке движется и совпадает с позицией; перемотка с карточки меняет позицию в приложении (и наоборот).
- [ ] Play/Pause, Next, Prev с карточки работают; после конца очереди/ошибки сети поведение корректно.
- [ ] Кнопка повтора на карточке отображается и переключает режим (OFF → ALL → ONE → OFF), состояние совпадает с UI Yandex Music.
- [ ] Обложка: URL https, ~400–480 px, открывается без cookies; после смены трека меняется; при обновлениях метаданных не пропадает.
- [ ] После перезапуска сервиса/приложения и повторного подключения карточка снова показывает трек (или пустое состояние без зависаний).

### C. ❤️ Лайк
- [ ] Кнопка ❤️ видна на карточке (бит 64 + custom layout).
- [ ] Клик по ❤️ на карточке ставит лайк в Yandex Music (трек появляется в «Мне нравится»), сердечко на карточке становится заполненным без перезахода.
- [ ] Повторный клик снимает лайк (в Yandex контроллер уходит `HeartRating(false)`, а не повторный `true`).
- [ ] Лайк из UI Yandex Music сразу отражается на карточке; лайк с карточки сразу отражается в UI.
- [ ] После смены трека состояние ❤️ соответствует текущему треку; после `replaceMediaItem` `support_event` не потерян.
- [ ] Счётчик/список `vivomusicmix_favorite_list` обновляется после лайка (`notifyChildrenChanged`).
- [ ] Ошибка сети/API при лайке не оставляет UI и карточку в противоречии (состояние откатывается или пересинхронизируется).

### D. Текст (`lrc_change`)
- [ ] Трек с синхронизированным текстом: карточка показывает и прокручивает строки; тайминги совпадают с воспроизведением.
- [ ] При переходе на трек без текста старый текст исчезает (отправлен `lrc_change` с `lyric=""`).
- [ ] `dumpsys`/лог: session extras содержат три ключа с точными именами (`...meida.extra.key.action` = `vivomusicmix.extra.lrc_change`, `...key.lyric`, `...key.meidia_id` = текущий mediaId); пустой `Bundle` не отправляется.
- [ ] Если текст догрузился после старта трека — карточка получает его без переключения трека.
- [ ] Через ≥ 25 с после последнего push при непустом тексте происходит переотправка; при отсутствии текста `setSessionExtras` не вызывается.
- [ ] Быстрая смена 5–10 треков: текст всегда соответствует текущему треку (нет «чужого» LRC), обложка не «сваливается» в однотонную.
- [ ] Контроллер, подключившийся к уже играющему треку, получает текст (в пределах 25 с или сразу).

### E. Списки и плейлисты
- [ ] В карточке доступны «Текущий список», «Любимое», «Локальное/скачанное» (кнопки не серые).
- [ ] `vivomusicmix_current_list` показывает текущую очередь в правильном порядке; клик по элементу переключает трек.
- [ ] `vivomusicmix_favorite_list` показывает **все** лайкнутые треки Yandex (включая онлайн, не только локальные); клик по любому треку запускает воспроизведение.
- [ ] `vivomusicmix_local_list` показывает скачанные/локальные треки (или пуст, если их нет); клик запускает.
- [ ] Списки с > 50 элементами корректно листаются (пагинация `page`/`pageSize`), нет падений и переполнений.
- [ ] Пользовательские плейлисты (если включены): папки в корне, внутри треки в порядке плейлиста, клик играет; изменения (создание/переименование/добавление/удаление) отражаются после `notifyChildrenChanged`.
- [ ] `onGetChildren` для пустого списка возвращает пустой `LibraryResult`, а не ошибку; `onAddMediaItems` для неизвестного id возвращает failed future, а не «сырой» item.
- [ ] Холодный старт: приложение не играло, карточка → «Любимое» → трек запускается без предварительного открытия приложения.

### F. Стабильность и регрессии
- [ ] Обычное воспроизведение в Yandex Music, его уведомление, локскрин, Bluetooth-кнопки, Android Auto/MediaBrowser-клиенты работают как раньше.
- [ ] Нет ANR/крашей в `Media3LibraryService`, `com.vivo.musicwidgetmix`, `com.vivo.systemuiplugin`; в логах нет `TransactionTooLargeException`, `IllegalArgumentException: Unresolved mediaId`.
- [ ] `adb logcat`/`dumpsys` подтверждают: ключи с опечатками не «исправлены», `support_event` присутствует в каждом playable item, `lrc_change` не шлётся пустым Bundle.
- [ ] После перезапуска Yandex Music и/или `com.vivo.musicwidgetmix` карточка восстанавливает работу.
- [ ] (Если проверяется JoviInCar) ❤️ в машине отсутствует — это ожидаемо; `ucar.*`-ключи не конфликтуют с `vivomusicmix.*`.
