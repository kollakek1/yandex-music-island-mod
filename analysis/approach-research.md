# OriginOS Island (атомный плеер vivo) × Yandex Music: исследование подходов интеграции

**Дата:** 20.12.2026
**Объект:** Yandex Music `ru.yandex.music`, версия `2026.12.2 #177gpr` (versionCode `24026621`, minSdk 32, targetSdk 36, compileSdk 37, arm64-v8a), split-APK в `yandex-music-apk/`.
**Ограничение:** телефон не подключён (`adb devices` пуст). Всё исследование выполнено по APK (манифест, dex, декомпиляция JADX 1.5.7, `apksigner`, `aapt2`), по исходникам открытых проектов с GitHub и по публикациям в сети.
**Сырые материалы исследования** (скачанные исходники, манифест-дамп, декомпилированный `Media3LibraryService`) лежат в `analysis/sources/`.

---

## 0. Краткие выводы (TL;DR)

1. **Атомный плеер vivo (`com.vivo.musicwidgetmix`) — это не «просто MediaSession».** Он пускает в карточку только приложения из своих списков (встроенные списки в обфусцированных singleton'ах + облачный whitelist + `R.array.framework_support_list`), а поверх этого есть ещё пер-приложенческая проверка `utils.d.e()`/`MusicWidgetMixService.n0()`, из-за которой у «непрописанного» приложения карточка может появиться без обложки/прогресса. Для «кооперативного» режима (текст, сердечко, списки) приложение должно объявить `MediaBrowserService` с action `com.vivo.musicwidgetmix.support.service`. Все известные обходы — **пакетные** (по имени пакета), проверки подписи в открытых модулях не используются.
2. **Yandex Music уже отдаёт почти всё нужное через стандартную MediaSession.** В APK есть экспортированный `com.yandex.music.shared.media.session.session.Media3LibraryService` (Media3 1.6.1) с action'ами `androidx.media3.session.MediaLibraryService` и `android.media.browse.MediaBrowserService`. В метаданных он кладёт обложку (`artworkUri`), `overallRating` в виде «сердечка» (`RATING`), `like_state`/`like_support` в extras, а в сессии — кастомные действия `actionLike`/`actionUndoLike`/`actionDislike`/`actionUndoDislike`/`actionShuffle`/`actionRepeat`/`seekForward`/`seekBackward` (подтверждается декомпиляцией `ve9`/`psx` и тем, что `ym-plus` находит их в `PlaybackState.getCustomActions()`). **Не хватает только** vivo-специфики: action'а `…support.service`, `support_event`, LRC в extras и browse-узлов `vivomusicmix_*_list`. Тексты песен в MediaSession не отдаются (их можно взять из внутреннего API Яндекса или из самого приложения).
3. **Тексты Яндекса доступны по подписанному запросу:** `GET https://api.music.yandex.net/tracks/{trackId}/lyrics?format=LRC&timeStamp=…&sign=…`, где `sign = base64(HMAC-SHA256("p93jhgh689SBReK6ghtw62", trackId + timeStamp))`, затем скачивание `downloadUrl`. Это подтверждено и декомпиляцией Yandex Music 2026.12.2, и работающим кодом ym-plus. API доступен с этой машины (анонимный `GET /account/status` вернул 200, регион `ru`).
4. **Уже существуют работающие решения именно для Yandex Music:** [`Noname4456/ym-plus`](https://github.com/Noname4456/ym-plus) («ЯМ Мост» 3.0, ноябрь 2026) — приложение-компаньон **без root**, которое под именем пакета из белого списка (`com.apple.android.music`, `com.hiby.music`, `cn.kuwo.player`, `com.kugou.android`) зеркалит MediaSession Яндекс Музыки в свою сессию, объявляет `…support.service`, отдаёт `support_event`, сердечко (`RATING` + `setRating`), текст через `lrc_change` (LRCLIB → Musixmatch → NetEase), пересылает кнопки и лайк обратно в Яндекс Музыку. Есть также [`fvhde/origin-ghost-player`](https://github.com/fvhde/origin-ghost-player) и [`ciastekk658/origin-island-mimic`](https://github.com/ciastekk658/origin-island-mimic) — универсальные «зеркала» медиасессий.
5. **С 23.09–20.10.2026 в OriginOS 7 vivo официально открыла управление белым списком источников:** «Центр управления → долгое нажатие на музыкальный виджет → шестерёнка → Дополнительные настройки → Управление приложениями-источниками (音源应用管理) → Все приложения» (см. §1.6). Это первый шаг, который надо проверить на живом телефоне: возможно, для базовой карточки достаточно просто включить Yandex Music там. Для OriginOS 6 (и если на 7-й Yandex Music не появится в списке) остаются `music_app_white_list` (§2.4) и обходы ниже.
6. **Рекомендуемая архитектура — двухрежимная (см. §5):**
   - **Режим A (без root, основной):** приложение-компаньон «Yandex Island Bridge» с flavor'ами под «разрешённые» имена пакетов + собственный `MediaBrowserService` с vivo-action'ом, полный протокол (`support_event=4095`, `RATING`, `lrc_change`, browse-дерево для избранного/плейлистов через API Яндекса с токеном). Референс — `ym-plus`, но с исправленными слабыми местами (битовая маска `4095` вместо `95`, реализация browse-узлов, тексты из Яндекса при наличии токена).
   - **Режим B (root + LSPosed/libxposed, «чистый»):** модуль, который (1) в `com.vivo.musicwidgetmix` добавляет `ru.yandex.music` в списки отображения и форсит `utils.d.e()` (не трогая таблицу cooperate-приложений), (2) в `ru.yandex.music` хукает framework `MediaSession` и инжектит `support_event`/LRC/`RATING`, (3) в `com.android.systemui` добавляет пакет в whitelist скрытия дублирующего уведомления. Референсы — `OriTweaks` + `vivo-islandfix` + `VTMUSIC`.
   - **Патч самого APK Yandex Music (перепаковка/смена пакета/подпись) — не рекомендуется** как основной путь: ломает подпись, OAuth-привязку и автообновления; сообщество (4pda) сообщает о падениях клонов/модов, хотя отдельные пользователи Reddit успешно переименовывают пакет через Apktool M.
7. **Что можно сделать без телефона:** подготовить код и юнит-тесты, проверить API Яндекса с токеном (нужен токен от пользователя), статически проверить манифест и dex будущих сборок. **Что нельзя:** подтвердить поведение конкретной прошивки (версии классов `x7.v0`/`s4.m0`, наличие «音源应用管理», работу `music_app_white_list`, реальный `dumpsys media_session` Яндекса, необходимость «silent blip» и скрытия уведомления).

---

## 1. Как `com.vivo.musicwidgetmix` выбирает поддерживаемые приложения

### 1.1 Кто участвует в процессе

| Компонент | Роль |
|---|---|
| `com.vivo.musicwidgetmix` (VivoMusicWidgetMix / «原子随身听» / Origin Player) | Служба-источник данных карточки: слушает `AudioFeatures` (TrackState), выбирает текущий «источник», держит `MediaController` целевого приложения, отдаёт карточке метаданные/обложку/прогресс/лайк/текст |
| `com.vivo.systemuiplugin` (процесс `:island`) | Островок (SmartIsland), `com.vivo.island.*`, `RemoteMusicManager` на стороне островка |
| `com.android.systemui` | Плагин карточки в центре управления `com.vivo.musicmixcard`, `VivoNotiMixMusicController` — решает, скрывать ли родное медиа-уведомление приложения |
| Приложение-источник (плеер) | Публикует `MediaSession` (и, для «кооперативного» режима, `MediaBrowserService` с action `com.vivo.musicwidgetmix.support.service`) |

### 1.2 Цепочка данных и «четыре гейта» (по `vivo-islandfix`)

Автор [`000896979/vivo-islandfix`](https://github.com/000896979/vivo-islandfix) восстановил цепочку на сборке `PD2352B_A_16.2.17.0.W10` (Android 16; в README модуля она названа «OriginOS 16.0», в других источниках это ветка OriginOS 6):

```text
vivo framework AudioFeatures TrackState:pid=;streamType=;playState=;uid=
  -> MainApplication$m.onCallback()           разбор состояния
    -> utils.d.Z(ctx,pkg)                     гейт ②: белый список
      -> MainApplication.g1()                 диспетчер
        -> MusicWidgetMixService.k1(pkg)      переключение источника
          -> MusicWidgetMixService$j.run()
            -> n0(pkg)                        гейт ③: допуск контроллера
              -> controller.d3.a()            фабрика контроллеров
                -> new z2(ctx,pkg,cb)         универсальный MediaSession-контроллер
                  -> z2.a() -> utils.u.c()    получить MediaController пакета
                    -> z2.a0() -> MediaMetadata
                      -> z2.x(259) -> utils.p.s()   обложка/заголовок/прогресс
```

| Гейт | Где | Поведение в оригинале | Что делает обход |
|---|---|---|---|
| ① | `s4.m0` методы `e()/d()/b()/c()` (на OriginOS 7 — `w6.v0` / `x7.v0`) | Возвращают зашитые списки (cooperate / resident / lock screen / и т.п.) | В список дописывается целевой пакет |
| ② | `com.vivo.musicwidgetmix.utils.d`: `Z(Context,String)`, `W(Context,String)`, `Y(Context,String)` | `Z`/`W` — белый список (false → приложение отбрасывается), `Y` — чёрный список | `Z=true`, `W=true`, `Y=false` |
| ③ | `utils.d.e(Context,String)` + `MusicWidgetMixService.n0(String)` | `e()` — зашитая таблица «поддерживаемых»; для сторонних `false` → `n0()` возвращает `true` → **контроллер не создаётся** | `e()=true`, `n0()=false` (форс создания контроллера) |
| — | `MainApplication$k.onActiveSessionsChanged` | Использует `s4.m0.e()` | Покрывается гейтом ① |

Цитата из [`IslandFix.java`](https://github.com/000896979/vivo-islandfix/blob/main/app/src/com/islandfix/module/IslandFix.java) (комментарий к `hookSupportGate`):

> «Гейт ③ — настоящая причина „остров есть, а обложки/прогресса нет“: `d.e()` — зашитый белый список, для сторонних приложений всегда false → `n0()` возвращает true → контроллер `z2` никогда не создаётся, `MediaMetadata` никогда не читается. Гейты ①② лишь позволяют островку принять приложение (островок появляется, плеером можно управлять), но данные в карточку не приходят.»

Ключевые перехваты `vivo-islandfix`:

- `hookWhitelistGetters` — `XposedHelpers.findAndHookMethod("s4.m0", "e"|"d"|"b"|"c", …)`, результат (List) дополняется `TARGET_PKGS`.
- `hookPredicates` — `utils.d.Z/W/Y(Context,String)`.
- `hookSupportGate` — `utils.d.e(Context,String)` → true; `MusicWidgetMixService.n0(String)` → false.
- `ALLOW_ALL = true` (или точечный `TARGET_PKGS`), `PROBE` для трассировки.
- Область действия (LSPosed): `com.vivo.musicwidgetmix`, `com.vivo.systemuiplugin`; требуется root (KernelSU) + LSPosed (Zygisk) и софт-ребут. Классы обфусцированы и меняются между версиями — после обновления прошивки нужен `PROBE=true` и повторная трассировка.

### 1.3 Что делает `OriTweaks` (более универсальный и «мягкий» подход)

[`kailashrs/OriTweaks`](https://github.com/kailashrs/OriTweaks) (libxposed API 102; проверено на vivo X200 Ultra PD2454, OriginOS 6 и 7, VivoMusicWidgetMix 6.2.7.2 / 17.0.9.1 / 17.0.9.6) в [`IslandMusicHooks.kt`](https://github.com/kailashrs/OriTweaks/blob/main/app/src/main/kotlin/io/github/kailashrs/oritweaks/media/IslandMusicHooks.kt):

- Хранители списков: `HOLDERS = listOf("x7.v0", "w6.v0", "s4.m0")` (OriginOS 7 → `x7.v0`/`w6.v0`, OriginOS 6 → `s4.m0`). Списки наполняются в приватном конструкторе; модуль добавляет выбранные пакеты только в те списки, где уже есть «якоря» `com.android.bbkmusic`, `com.netease.cloudmusic`, `com.tencent.qqmusic` (чтобы не трогать не-музыкальные списки, например чёрный список звонков/контактов на OriginOS 7).
- Хук `Resources.getStringArray(int)`: для ресурса `com.vivo.musicwidgetmix:array/framework_support_list` (облачный whitelist, куда мержатся cooperate/resident/lock-screen списки) возвращает массив с добавленными пакетами.
- Хук `com.vivo.musicwidgetmix.utils.d.e(Context, String)` → `true` для выбранных приложений. Комментарий в коде:

> «`utils.d.e(Context, String)` is the per-app „version supported“ check behind the support map; apps outside its switch pass only if they ship vivo's SDK service. Without it the card shows just the name.»

- В [`IslandNotificationHooks.kt`](https://github.com/kailashrs/OriTweaks/blob/main/app/src/main/kotlin/io/github/kailashrs/oritweaks/media/IslandNotificationHooks.kt) (область `com.android.systemui`): хук `com.vivo.systemui.plugin.notification.VivoNotiMixMusicController.inMixMusicWhitelist(int, String)` — выбранные пакеты добавляются в `supportPkgList`, чтобы SystemUI скрывал их собственное медиа-уведомление, когда карточка центра управления уже показывает плеер (на OriginOS 6 список приходил из `VivoMixMusicPlugin.Callback.mixMusicCallbackToQSCenter(100)`). Если `supportPkgList` пуст (карточка выключена / overseas-прошивка) — список не трогается.
- В README прямо сказано: «Non-cooperating apps such as Spotify already work through its generic MediaController path, so adding a package to these lists is enough». По умолчанию фича включена для YouTube Music (`com.google.android.apps.youtube.music`).
- Область действия: `com.vivo.musicwidgetmix`, `com.android.systemui` (плюс `system`, launcher и игры/камера для других фич).

### 1.4 Что делает `VTMUSIC` (эталон для «непрописанного» приложения без кооперативного SDK)

[`xkkabishou/VTMUSIC`](https://github.com/xkkabishou/VTMUSIC) — LSPosed-модуль для QQ Music Lite (`com.tencent.freemusic`), проверен на Android 17, MusicWidgetMix 17.0.9.6, SystemUIPlugin 17.0.8.33. Самый близкий по задаче работающий пример: добавляет сторонний плеер в атомный плеер **и** синхронизирует текст и лайк.

- [`MusicSourceLists.kt`](https://github.com/xkkabishou/VTMUSIC/blob/main/app/src/main/java/io/github/xkkabishou/vtmusic/protocol/MusicSourceLists.kt): `displayMethods = { "x7.v0" to ["d","e"], "com.vivo.musicwidgetmix.utils.MusicListUtils" to ["s"] }`. Важный комментарий:

> «`x7.v0.b` — таблица кооперативных плееров. Добавление туда приложения без фирменного интерфейса приводит к проверке спец-интерфейса и пропуску создания контроллера. Правильно — только список отображения (`d`/`e`, `MusicListUtils.s`), контроллер остаётся универсальным `z2`.»

- [`MusicWidgetMixHook.kt`](https://github.com/xkkabishou/VTMUSIC/blob/main/app/src/main/java/io/github/xkkabishou/vtmusic/xposed/hooks/MusicWidgetMixHook.kt):
  - выбор сессии `utils.v.d(Context, String)` → возвращает нужный `MediaController` из `MediaSessionManager.getActiveSessions(null)`;
  - `controller.c3.u()` → гарантирует биты возможностей (`8` текст | `64` избранное);
  - `controller.c3.L(boolean)` → перехват нажатия ❤️: отправляет `sendCustomAction("cn.wenyu.bodian.media.favorite", null)` в целевое приложение и постит `FavoriteStateChangeEvent`;
  - `controller.c3.m()` → отдача полного LRC по запросу;
  - `z2.b0()`, `z2.Z(MediaMetadata)`, `z2$b.onExtrasChanged(Bundle)`, `z2.e0(long)` → синхронизация extras (`ofm.song_id`, `ofm.title`, `ofm.favorite`, `ofm.lrc`, `ofm.seq`), обновление поля `a` (маска возможностей), `d`/`i` (songId), `t` (isFavor);
  - постинг событий в шину `xc.c` (`Bus.c().m(event)`): `LrcUpdateEvent(lrc, songId)`, `FavoriteStateChangeEvent`, `SongInfoChangeEvent`.
- [`FreeMusicSideHook.kt`](https://github.com/xkkabishou/VTMUSIC/blob/main/app/src/main/java/io/github/xkkabishou/vtmusic/xposed/hooks/FreeMusicSideHook.kt): хуки в самом QQ Music Lite — `HostMediaSession` (`v`, `K`, `G`, `M`), `DeskLyricController.u`; публикация `Bundle` в `MediaSessionCompat.setExtras(...)`, запрос текста через `OpenApiSDK`/кэш `cache/lyric/<songId>.lrc|.qrc`.
- [`IslandMediaHook.kt`](https://github.com/xkkabishou/VTMUSIC/blob/main/app/src/main/java/io/github/xkkabishou/vtmusic/xposed/hooks/IslandMediaHook.kt): в `com.vivo.musicwidgetmix` хуки `x7.a.y(String,String)` (догрузка обложки через `utils.s.K`) и `x7.t.o(int,int)` (волна на островке), чтобы обложка/анимация не пропадали после сворачивания карточки.
- [`MusicIslandHook.kt`](https://github.com/xkkabishou/VTMUSIC/blob/main/app/src/main/java/io/github/xkkabishou/vtmusic/xposed/hooks/MusicIslandHook.kt): в процессе `com.vivo.systemuiplugin:island` чинит «остаточную волну» на главном островке при «двух островках» (`DynamicCapsuleContainer.updateContentView`).
- Манифест модуля: `scope.list` — `com.tencent.freemusic`, `com.vivo.musicwidgetmix`, `com.android.systemui`, `com.vivo.systemuiplugin` (см. [AGENTS.md](https://github.com/xkkabishou/VTMUSIC/blob/main/AGENTS.md)).
- Важное отличие от `ym-plus`: целевое приложение **не объявляет** `com.vivo.musicwidgetmix.support.service` — используется универсальный контроллер `z2`, а текст/лайк доставляются инъекцией в события `musicwidgetmix`. В инструкции VTMUSIC всё равно просит после включения модуля «в управлении источниками атомного плеера разрешить QQ Music Lite и включить переключатель островка» — т.е. пользовательский переключатель в UI тоже присутствует.

### 1.5 `music_app_white_list` — secure setting, который читает Origin Player (OriginOS 6.2)

[`Allvoid/arsound`](https://github.com/Allvoid/arsound) (мод SoundCloud, декабрь 2026) нашёл, что Origin Player 6.2 читает список приложений из secure setting `music_app_white_list` — JSON-массив объектов:

```json
{ "packageName": "com.example.app", "appName": "App", "isCooperate": 1, "showLockScreen": 1, "dataStatus": 0 }
```

- [`VivoPlayerList.java`](https://github.com/Allvoid/arsound/blob/main/extensions/arsound/src/main/java/app/revanced/extension/soundcloud/player/VivoPlayerList.java): если настройка отсутствует, используется встроенный список (`BUILT_IN_PACKAGES`, 80+ пакетов). В нём, в частности: `com.android.bbkmusic`, `com.tencent.qqmusic`, `com.kugou.android`, `com.netease.cloudmusic`, `cn.kuwo.player`, `com.spotify.music`, `com.apple.android.music`, `com.luna.music`, `com.salt.music`, `com.tencent.qqmusiclite`, `cn.wenyu.bodian`, `com.tencent.wecarflow` и др. **`ru.yandex.music` в списке нет.**
- `isCooperate = 1` — «кооперативные» приложения со своей интеграцией; `isCooperate = 0` — управление через обычную медиасессию (`MediaController`). Для не-кооперативного приложения достаточно записи с `isCooperate: 0, showLockScreen: 1`.
- Записать настройку может только обладатель `WRITE_SECURE_SETTINGS` (обычное приложение не может; ADB/Shizuku — может). Arsound просит выдать разрешение своему приложению и выполнить ([`VivoMusicCard.java`](https://github.com/Allvoid/arsound/blob/main/extensions/arsound/src/main/java/app/revanced/extension/soundcloud/player/VivoMusicCard.java)):

```text
pm grant <pkg> android.permission.WRITE_SECURE_SETTINGS
&& am broadcast -n <pkg>/<Receiver>
&& am force-stop com.vivo.musicwidgetmix
```

- Тот же проект собирает отдельный APK для китайских прошивок с именем пакета из встроенного списка (`com.apple.android.music`), чтобы не возиться с настройкой.
- **Ограничение:** проверено на Origin Player 6.2; на 17.x (OriginOS 7) список может читаться иначе (см. §1.6–1.7), поэтому на устройстве это надо проверять экспериментом.

### 1.6 OriginOS 7: официальное «Управление приложениями-источниками» (音源应用管理)

В сентябре–октябре 2026 vivo открыла пользовательский выбор источников. Официальный аккаунт OriginOS (Weibo, 20.10.2026, [перепечатка на Sina](https://sina.cn/news/detail/5356163077505863.html)):

> «#OriginOS 7# 原子随身听，喜欢的音源随心加. 下拉控制中心 → 长按音乐播放控件 → 点击右上角设置 → 更多设置 → 音源应用管理, 即可自定义添加常用音源应用.»

Блогер 23.09.2026 ([Sina](https://sina.cn/news/detail/5346364167031371.html)) уточняет: «OriginOS 7 открыла белый список источников атомного плеера… теперь больше сторонних музыкальных/аудио-приложений могут подключаться к атомному плееру и отображаться на атомном острове, экране блокировки и в центре уведомлений. Настройки: войти во вторичный интерфейс атомного плеера → шестерёнка справа вверху → персонализация → дополнительные настройки → управление приложениями-источниками → „Все приложения“ → выбрать приложение → включить нужные позиции отображения.»

Это может быть тем же `music_app_white_list` (или его преемником) с UI-оболочкой. **Проверить на телефоне в первую очередь.** Даже если Yandex Music появится в списке и карточка заработает, это, скорее всего, даст только базовую карточку (название/обложка/прогресс/кнопки) без текста и списков — их придётся добавлять мостом/модулем.

### 1.7 Протокол карточки: что именно проверяет `musicwidgetmix`

Сводка по [`vivo-miniplayer/docs/vivo-island.md`](../vivo-miniplayer/docs/vivo-island.md) и [`7tattoo/vivo-car-atomic-lyrics`](https://github.com/7tattoo/vivo-car-atomic-lyrics) (`references/protocols.md`, `favorite-playlist.md`, `card-cover.md`, `whitelist-packages.md`):

- **Кооперативный vs универсальный контроллер.** Если у приложения есть `MediaBrowserService` с action `com.vivo.musicwidgetmix.support.service`, атомный плеер выбирает «кооперативный контроллер» (`CooperateController`, в разных версиях `c0`/`k0`). Только он обрабатывает событие `lrc_change` (текст), читает `support_event` без автодополнения и поддерживает кнопки ❤️/цикла/списков. Универсальный контроллер (`y2`/`z2`) сам вычисляет маску по `PlaybackState` (например, 23 = 7|16) и текст не показывает. В `manifest` action должен встречаться **ровно один раз**.
- **`support_event`** (`vivomusicmix.media.metadata.support_event`, Long) — маска возможностей в `MediaMetadata.extras`. Рекомендуется `4095 = 1|2|4|8|16|32|64|128|256|512|1024`: 1/2/4 — play/pause/next/prev, 8 — текст, 16 — прогресс/seek, 32 — свои цвета, 64 — ❤️, 128 — повтор, 256 — «текущий список», 512 — «избранное», 1024 — «локальное/скачанное». Должна присутствовать в **каждом** `MediaMetadata` (включая первый `MediaItem`). Для не-whitelisted пакетов `e1.a(pkgName)` возвращает fallback на сам `support_event`, поэтому маску надо давать полной.
- **❤️.** Клик приходит в `onSetRating()` (framework `MediaController.TransportControls.setRating` / `MediaSession.Callback.onSetRating`). Состояние возвращается через `overallRating` (framework `RATING`, а не `USER_RATING`), у Media3 — `setOverallRating(HeartRating(...))`; после изменения переотправляется текущий элемент.
- **Списки.** Кооперативный контроллер сам подписывается на фиксированные `parentId`: `vivomusicmix_current_list`, `vivomusicmix_favorite_list`, `vivomusicmix_local_list`. В `onGetChildren` надо возвращать `MediaBrowser.MediaItem` с `isBrowsable`/`isPlayable`; после изменения избранного — `notifyChildrenChanged("vivomusicmix_favorite_list", …)`.
- **Текст (`lrc_change`).** Через `MediaSession.setExtras(Bundle)` (framework) / `setSessionExtras` (Media3) с ключами (опечатки vivo обязательны): `vivomusicmix.meida.extra.key.action = "vivomusicmix.extra.lrc_change"`, `vivomusicmix.extra.key.lyric` (весь LRC), `vivomusicmix.extra.key.meidia_id` (mediaId). Отправлять при смене трека и повторять ~раз в 25 с; пустой `Bundle` не отправлять (сотрёт extra).
- **Обложка.** Карточка сама качает `http(s)`-URL; `content://`/`file://` не работают; оптимально ~480 px, лёгкие файлы; пустой URL не должен затирать уже показанную обложку; частая переотправка метаданных при смене трека («шторм» перезагрузок обложки) приводит к «纯色» (однотонному фону вместо обложки) — нужны дедупликация/дебаунс.
- **Whitelisted-пакеты, проверенные сообществом** ([`whitelist-packages.md`](https://github.com/7tattoo/vivo-car-atomic-lyrics/blob/main/references/whitelist-packages.md)): для атомного плеера/островка с текстом — `com.apple.android.music` и `com.spotify.music`; для JoviInCar — ещё 9 пакетов (`com.tencent.wecarflow`, `com.tencent.ibg.joox`, `com.luna.music.car`, `com.kugou.android.auto`, `cn.kuwo.kwmusiccar`, `com.netease.cloudmusic.iot`, `cn.aqzscn.stream_music`, `com.qidian.QDReader`, `com.tencent.weread`). Подмена пакета = конфликт с настоящим приложением (одинаковый `applicationId`, разные подписи — второе не установится).

### 1.8 Проверки подписи, разрешений, системные флаги

- **Подписи.** Ни в одном из открытых обходов (`vivo-islandfix`, `OriTweaks`, `VTMUSIC`, `arsound`) проверка подписи приложения-источника не упоминается и не обходится — гейты завязаны на **имя пакета** и наличие сервиса/action'а. Для `music_app_white_list` подпись приложения тоже не важна: Origin Player сверяет только `packageName` записи (Arsound использует это, добавляя свой пакет в список).
- **Разрешения.** Специальных разрешений для подключения к `musicwidgetmix` не нужно: приложение-источник должно иметь экспортированный `MediaBrowserService` с action'ом; `musicwidgetmix` (системное приложение) сам биндится к нему. Для чтения чужих сессий компаньону нужно `NotificationListenerService` (доступ к уведомлениям) — он получает право `getActiveSessions()`.
- **Системные флаги/настройки.** На 7-й OriginOS — «音源应用管理» (§1.6) и общий переключатель «атомный остров/музыка» в настройках; в локальном `vivo-miniplayer/README.md` отмечено, что на глобальных прошивках интеграция сторонних приложений может быть недоступна (по отзывам — только CN). `origin-ghost-player` добавляет: на глобальных (export) прошивках «голый» MediaSession не удерживает островок — нужно медиа-уведомление `MediaStyle`, на китайских — нет ([`docs/DEV.md`](https://github.com/fvhde/origin-ghost-player/blob/main/docs/DEV.md)).
- **Root/LSPosed.** Нужен только для хуков в `com.vivo.musicwidgetmix` / `systemui` / `systemuiplugin:island` (и/или в самом Yandex Music). Без root остаются: UI «音源应用管理» (OriginOS 7), `music_app_white_list` через ADB/Shizuku (§1.5), приложение-компаньон с «разрешённым» именем пакета (§2.4) или перепаковка APK (§2.2).

### 1.9 Версии OriginOS и что на них проверено

| Источник | Прошивка / компоненты | Что проверено |
|---|---|---|
| `vivo-islandfix` | Android 16, сборка `PD2352B_A_16.2.17.0.W10`; KernelSU + LSPosed 2.2.0 (Zygisk Next) | Pili-Plus (`com.example.piliplus`) с универсальной MediaSession: после снятия гейтов ①②③ островок показывает обложку/заголовок/прогресс |
| `OriTweaks` | vivo X200 Ultra (PD2454), OriginOS 6 и 7 (17.2.11.5); VivoMusicWidgetMix 6.2.7.2 / 17.0.9.1 / 17.0.9.6 | Списки `s4.m0` / `w6.v0` / `x7.v0`, `framework_support_list`, `utils.d.e`, `VivoNotiMixMusicController.inMixMusicWhitelist`; по умолчанию YouTube Music |
| `VTMUSIC` | Android 17, MusicWidgetMix 17.0.9.6, SystemUIPlugin 17.0.8.33, QQ Music Lite 1.1.5 | Списки `x7.v0.d/e` + `MusicListUtils.s`, `utils.d.e`, `utils.v.d`, `c3/z2`, `xc.c`, `LrcUpdateEvent`/`FavoriteStateChangeEvent`/`SongInfoChangeEvent`, `x7.a.y`, `x7.t.o`, `DynamicCapsuleContainer` |
| `arsound` | Origin Player 6.2 | `music_app_white_list` (JSON), `WRITE_SECURE_SETTINGS`, встроенный список |
| `ym-plus` 3.0 | vivo X200 Ultra (китайская OriginOS) | Yandex Music через мост под `com.apple.android.music` / `hiby` / `kuwo` / `kugou`; карточка, лайк, текст |
| `origin-ghost-player` 1.1.0 | OriginOS (CN — без уведомления; global — с `MediaStyle`-уведомлением) | Зеркало сессий Metrolist/Firefox под `com.luna.music` / `com.apple.android.music` |
| `Echo-Music` | OriginOS 7 / India | Сборка с `-PvivoIslandPackage=com.spotify.music` |
| `saltisland` | OriginOS 5, VivoMusicWidgetMix 5.2.0.3 | Разблокировка Salt Player (только release-APK, без исходников) |

---

## 2. Как Yandex Music может отдавать островку данные: варианты

### 2.1 Что уже есть в Yandex Music 2026.12.2 (результаты анализа APK)

**Манифест** (`aapt2 dump xmltree`, полный дамп — `analysis/sources/ya-manifest.xmltree.txt`):

- `com.yandex.music.shared.media.session.session.Media3LibraryService`: `exported=true`, `foregroundServiceType=0x2` (mediaPlayback), intent-filter'ы:
  - `androidx.media3.session.MediaLibraryService`
  - `android.media.browse.MediaBrowserService`
  - **action'а `com.vivo.musicwidgetmix.support.service` нет**; в dex нет строк `musicwidgetmix` / `vivomusicmix` (есть только общие «vivo» в словарях).
- `ru.yandex.music.services.RoutineService` (`exported=false`) принимает `android.intent.action.MEDIA_BUTTON`, `BOOT_COMPLETED`, `INSTALL_REFERRER`.
- Спец-разрешений vivo и `WRITE_SECURE_SETTINGS` нет; в `<queries>` нет пакетов vivo.

**Декомпиляция** (JADX 1.5.7; R8-обфускация: Yandex-код в `defpackage.*`, имена классов «плавают» между версиями; Media3 сильно перепакован/слит):

- [`Media3LibraryService.java`](sources/ya-jadx/Media3LibraryService.java): наследник `androidx.media3.session.MediaLibraryService`; в `onCreate()` поднимает компонентный граф и `MediaSession3Wrapper` (`defpackage.wom`), в `a(MediaLibraryService)` создаёт библиотечную сессию (`b01`/`twm`), ставит `sessionActivity` на `MainScreenActivity` с action `"ACTION_OPEN_PLAYER"` и extra `need_expand=true` (тап по карточке открывает плеер), устанавливает extras для кнопок «always reserve space for skip next/prev». В логах `SessionCallback` фигурирует строка `AndroidXMedia3/1.6.1`.
- **Метаданные** (`defpackage.z0b0`, `lqe`, `hxm`/`ixm`): у текущего трека собирается `MediaMetadata`: title/artist/album, `artworkUri` (`coverMeta.a.getPathForSize(density)` → `https://avatars.mds.yandex.net/...`), `overallRating` в виде heart-rating (`izh`), `extras`:
  - `com.yandex.music.media.metadata.like_state` = `"liked" | "neutral" | "disliked"` (декомпилированный `defpackage.aia`, метод `F(Bundle)`),
  - `like_support` (boolean), `dislike_support` (boolean), `duration`, `seekable`, `is_podcast`, `dynamic`, `live`, `explicit_type`, `widget_control_type`, `color_palette`.
- **Кастомные действия `PlaybackState`** (`defpackage.ve9`): `actionDislike`, `actionUndoDislike`, `actionLike`, `actionUndoLike`, `actionRepeat`, `actionShuffle`, `seekForward`, `seekBackward`.
- **Кастомные команды сессии** (`defpackage.mpm`, префикс `ru.yandex.music.action.`): `PLAY`, `PAUSE`, `REWIND`, `REWIND_BLOCKED`, `REWIND_PODCAST`, `SKIP`, `SKIP_PODCAST`, `SKIP_BLOCKED`, `ADD_LIKE`, `REMOVE_LIKE`, `NO_LIKE`, `ADD_DISLIKE`, `REMOVE_DISLIKE`, `NO_DISLIKE`, `STOP`; декомпилированный `defpackage.qwm`, метод `i(rhx, Bundle)`, превращает heart/thumbs-rating в `ADD_LIKE`/`REMOVE_LIKE`; в `androidx/media3/session/j.java` рядом используется extra-ключ `com.yandex.music.session.MEDIA_ID`.
- **Browser-root**: в dex встречаются только `media_browser_root_id` и `media_suggested_browser_root_id`; фиксированных `vivomusicmix_*_list` нет (ожидаемо). Есть ли в детях root'а пользовательские плейлисты — без устройства не проверить (в публичном коде приложения видны лишь эти два root id).
- **Тексты**: `com.yandex.music.shared.lyrics.LyricsHttpApi`: `GET tracks/{trackId}/lyrics` (`format`, `durationMs`, `timeStamp`, `sign`), `POST lyric-views`, `GET tracks/{id}/supplement`; `FilesApi` — скачивание по `downloadUrl`. Подпись (декомпилированный `com.yandex.music.shared.lyrics.api.e`, строки ~135–138):

```java
long ts = this.b.currentTimeMillis() / 1000;
String sign = pf90.h(trackId + ts).g(pf90.h("p93jhgh689SBReK6ghtw62")).a(); // HMAC-SHA256 → Base64
lyricsHttpApi.a(trackId, format /* k9m: TEXT | LRC | RICH_JSON */, durationMs, ts, sign);
```

- **Избранное/плейлисты** (Retrofit-интерфейсы приложения):
  - `com.yandex.music.shared.network.repositories.retrofit.LikesDislikesApi`: `POST users/{currentUserId}/likes/tracks/actions/add`, `POST users/{currentUserId}/likes/tracks/actions/remove` (JSON `jl40`: `{"tracks":[{"trackId":"…","clientTimestamp":…}]}`), плюс dislikes и лайки альбомов/артистов/плейлистов (`add-multiple`/`remove`);
  - `…UsersPlaylistApi`: `GET users/{owner-uid}/playlists?rich-tracks=false&withLikesCount=true`, `GET users/{owner-uid}/playlists/{kind}?rich-tracks=true`, `GET playlist/{uuid}?rich-tracks=true`, `POST users/{owner-uid}/playlists/create` и т.д.;
  - `ru.yandex.music.api.PlaylistApi`: `POST playlists/list`, `GET playlists/personal/{playlistName}`, `GET feed/playlists/seen`.
- **Подпись APK** (`apksigner verify --print-certs`): только **v3** (v1/v2 — false), ключ DSA 1024, `CN=OOO Yandex, OU=Mobile Development, O=OOO Yandex, L=Moscow, ST=Moscow, C=RU`, SHA-256 `aca405ded8b25cb2e8c6da69425d2b4307d087c1276fc06ad5942731ccc51dba`, есть **Source Stamp** (Google Play). Все четыре split-APK подписаны тем же сертификатом.
- **Анти-тампер**: собственной проверки подписи/пакета в коде приложения статически не найдено. В APK есть AppsFlyer SDK с анти-фродом (строки `hooking check error`, `frida detection`, `/proc/…/maps`, `de.robv.android.xposed`, Play Integrity API внутри AppsFlyer), а также библиотеки Play Integrity. Это не блокирует воспроизведение, но перепакованный APK может быть помечен как «неоригинальный» для атрибуции/фрода. По отзывам на 4pda, клонирование пакета Yandex Music (особенно модов/RuStore-сборок) приводит к падению приложения при запуске — см. §2.2 и §3.

### 2.2 Вариант A — патч APK Yandex Music (smali/ресурсы/манифест, перепаковка/подпись)

**Что нужно было бы сделать:**

1. Собрать universal APK из `base.apk` + `split_config.arm64_v8a.apk` + `split_config.ru.apk` + `split_config.xxxhdpi.apk` (APKEditor `m -i splits -o universal.apk`) либо патчить все splits и подписывать одним ключом.
2. В `AndroidManifest.xml` добавить `<action android:name="com.vivo.musicwidgetmix.support.service"/>` в intent-filter `Media3LibraryService`.
3. В smali внедрить `support_event = 4095` в `MediaMetadata` (в `lqe.f(...)` / `z0b0`), heart-rating уже есть; для текста — либо перехват загрузки текста и отправка `lrc_change` через framework `MediaSession.setExtras`, либо собственный сервис-компаньон.
4. Подписать своим ключом (`zipalign` + `apksigner`), удалить старую подпись/SourceStamp (перепаковщики делают это сами).

**Почему это плохой основной путь:**

- **Ломается подпись.** Yandex Music подписан ключом Яндекса (v3 + Source Stamp). Переподпись = другое приложение для Android (нельзя обновить поверх, только снести оригинал), и, скорее всего, ломается привязка OAuth-клиента Яндекс Паспорта к пакету+подписи (вход/обновление токена могут перестать работать — косвенно это подтверждают жалобы на 4pda: «Способ НЕ работает с любыми модами на Yandex Music… приложение не открывается» и сообщения о падениях клонов RuStore-сборки). Проверить это без устройства/аккаунта нельзя.
- **R8-обфускация и слияние классов.** Имена в `defpackage.*` меняются каждый релиз; smali-патч придётся переписывать под каждую версию (как патч-сеты ReVanced/Morphe). Ошибки в smali дают `VerifyError`/краш на старте (см. [`smali-rules.md`](https://github.com/7tattoo/vivo-car-atomic-lyrics/blob/main/references/smali-rules.md)).
- **Split-APK и Play-подпись.** `base.apk` без сплитов не ставится; пересборка и подпись всех частей — отдельная возня, обновления Яндекса придётся ставить вручную.
- **Смена имени пакета (трюк сообщества).** На Reddit (`r/Vivo`, «Origin Island is wonderful») и 4pda советуют Apktool M → «quick edit» → сменить `packageName` на `com.spotify.music` / `com.apple.android.music` и переустановить. Это работает нестабильно: 4pda прямо пишет, что способ не работает с модами Yandex Music и возможны вылеты; к тому же ломается вход/оплата/обновления, а настоящие Spotify/Apple Music должны быть удалены. Для полноценного мода это тупик.
- **Плюс только один:** без root и без вспомогательного приложения. Как временный эксперимент на копии APK — допустимо, как архитектура мода — нет.

### 2.3 Вариант B — LSPosed/Xposed-модуль

**B1. Модуль только для Yandex Music (+ точечные хуки на стороне vivo).** APK Яндекса не трогаем.

- **В `ru.yandex.music`:**
  - хук на **framework** `android.media.session.MediaSession` (`setMetadata`, `setExtras`, `setPlaybackState`, `setCallback`) или на `MediaSessionCompat`/Media3-обёртки — стабильнее, чем обфусцированные `defpackage.*`. На `setMetadata(MediaMetadata)`: пересобрать `MediaMetadata` через `new MediaMetadata.Builder(src)`, добавить `putLong("vivomusicmix.media.metadata.support_event", 4095L)`, при необходимости `putRating(METADATA_KEY_RATING, Rating.newHeartRating(...))`; на `setExtras(Bundle)` — добавлять/не затирать ключи `vivomusicmix.*`; на `setPlaybackState` — при необходимости добавлять `ACTION_SET_RATING`/кастомные действия;
  - перехват исходящих HTTP-заголовков (`Authorization: OAuth …`) через OkHttp (как в [`YaMusicLsposed/MainHook.kt`](https://github.com/Xposed-Modules-Repo/io.github.windyx0.yamusiclsposed/blob/main/app/src/main/java/io/github/windyx0/yamusiclsposed/MainHook.kt)) или чтение токена из внутреннего хранилища — для запросов текста/лайков/плейлистов;
  - при запросе текста: либо перехватить ответ `LyricsHttpApi` и отправить `lrc_change` в `MediaSession.setExtras(...)` (с троттлингом 25 с), либо самостоятельно сходить в `tracks/{id}/lyrics` с подписью (§4.2) — токен уже есть;
  - лайк: `PlaybackState` уже содержит `actionLike`/`actionUndoLike`; можно дополнительно перехватывать `MediaSession.Callback.onSetRating`/`onCustomAction` для диагностики.
- **В `com.vivo.musicwidgetmix`:** добавить `ru.yandex.music` в списки отображения (`x7.v0.d/e`, `MusicListUtils.s`, `framework_support_list` — по версии; на OriginOS 6 — `s4.m0.e/d/b/c`), форсить `utils.d.e(ctx, pkg) → true`; **не** добавлять в cooperate-таблицу (`x7.v0.b`), оставить универсальный контроллер `z2`. При желании — как в VTMUSIC: синхронизировать маску возможностей `c3.u()`, перехватывать `c3.L(boolean)` (лайк) и транслировать `LrcUpdateEvent`/`FavoriteStateChangeEvent`/`SongInfoChangeEvent` через `xc.c`, если решим не объявлять `support.service` в манифесте Яндекса (манифест APK без перепаковки не изменить).
- **В `com.android.systemui`:** добавить пакет в `VivoNotiMixMusicController.inMixMusicWhitelist`/`supportPkgList` (OriTweaks), чтобы скрыть родное уведомление Яндекса.
- **В `com.vivo.systemuiplugin:island`:** при необходимости — ремонт «двойного островка»/волны (как `MusicIslandHook`/`DualIslandRepair`).
- **Плюсы:** Yandex Music не перепакован, обновления приложения не ломают подпись/вход; можно получить полный протокол (текст, лайк, списки) в «родном» пакете `ru.yandex.music` без конфликта с Apple Music/Spotify. **Минусы:** нужен root + LSPosed/libxposed; имена классов `musicwidgetmix` зависят от версии OriginOS (нужны probe-логи и матрица версий); без устройства нельзя проверить, как конкретная прошивка отреагирует на инъекцию `support_event` в универсальный контроллер (возможно, часть битов/событий обрабатывается только кооперативным путём — тогда понадобится объявить `support.service`, что без перепаковки манифеста Яндекса невозможно; в этом случае выручает только компаньон или всё же перепаковка манифеста).
- **LSPatch-вариант без root:** ymmod утверждает, что его модуль работает и через LSPatch (вшивание в копию APK). Это снова требует пересборки/переподписи APK Яндекса со всеми рисками §2.2; как компромисс возможно, но не рекомендуется.

**B2. Только хуки в `com.vivo.musicwidgetmix`** (без хуков Яндекса) — даст базовую карточку (обложка/название/прогресс/кнопки) для «родного» пакета `ru.yandex.music`; лайк, возможно, заработает через `RATING` и `setRating` (Яндекс поддерживает heart-rating), но текст и списки — нет. Это минимальный root-путь (по сути `OriTweaks`/`islandfix`, нацеленный на `ru.yandex.music`).

### 2.4 Вариант C — отдельное приложение-компаньон («шим»)

**C1. С «разрешённым» именем пакета (без root).** Работающая механика (`ym-plus`, `origin-ghost-player`, `origin-island-mimic`):

```text
Yandex Music (ru.yandex.music) ──MediaSession──> [система]
        ▲                                              │
        │ TransportControls (play/pause/next/prev/seek,│
        │ sendCustomAction actionLike/actionUndoLike) │
        │                                              ▼
┌────────────────────────────────────────────────────────────────────┐
│ Companion (applicationId = com.apple.android.music / com.hiby.music│
│  / cn.kuwo.player / com.kugou.android / com.luna.music …)          │
│  • NotificationListenerService: MediaSessionManager.getActiveSessions│
│    → выбирает сессию ru.yandex.music                                │
│  • своя MediaSession (MediaSessionCompat/Media3) + MediaBrowserService│
│    с action android.media.browse.MediaBrowserService +             │
│    com.vivo.musicwidgetmix.support.service                          │
│  • метаданные: copy + artworkUri/bitmap + support_event=4095        │
│    + Rating.newHeartRating(liked) (RATING)                          │
│  • PlaybackState: copy + ACTION_SET_RATING и др.                    │
│  • setExtras: lrc_change (LRC из Yandex API / LRCLIB / …)           │
│  • onSetRating / onCustomAction / transport callbacks → в Yandex Music│
│  • MediaBrowser.onGetChildren(vivomusicmix_current_list /           │
│    favorite_list / local_list) → из Yandex API (токен)              │
│  • скрывает дублирующее уведомление Яндекса (snoozeNotification /   │
│    системный whitelist)                                             │
└────────────────────────────────────────────────────────────────────┘
```

- `ym-plus` (v3.0, ноябрь 2026) уже делает это для Yandex Music: `VIVO_EVENTS = 1|2|4|8|16|64` (95 — без 128/256/512/1024), `support_event` в metadata, `Rating.newHeartRating(likeState == 1)` в `METADATA_KEY_RATING` и `USER_RATING`, лайк через поиск custom action по regex `LIKE`/`LIKED` (`actionLike`/`actionUndoLike`) с fallback на `setRating`, текст через `sendLyrics()` (`lrc_change`), `announce()` (переактивация сессии при старте воспроизведения), `snoozeNotification(key, 20 мин)` для скрытия уведомления Яндекса, `BrowserService.onGetRoot` (отдаёт `resendLyrics(1500)` при подключении vivo) и **пустой** `onLoadChildren` (списки не реализованы).
- `origin-ghost-player` добавляет важные грабли: OriginPlayer не уважает `setSessionActivity()` — тап открывает приложение-владелец сессии (лечится `MainActivity`-редиректом по referrer/extra, как в `ym-plus.LaunchActivity`); на некоторых прошивках OriginPlayer «цепляется» за факт активного аудиовыхода — автор шлёт беззвучный `AudioTrack`-клип ~800 мс при каждом переходе в PLAYING (`playSilentBlip`, без запроса аудиофокуса); на глобальных прошивках нужно `MediaStyle`-уведомление, на CN — нет; `SuperXGrant.grant()` вызывает скрытый `NotificationManager.setSuperXInfosSceneList(...)`.
- `origin-island-mimic`: то же самое, по умолчанию `MIMIC_APP_ID=com.apple.android.music`, в настройках есть «Silent audio path».
- `Echo-Music` (YouTube Music клиент): `-PvivoIslandPackage=com.spotify.music`, комментарий в [`build.gradle.kts`](https://github.com/EchoMusicApp/Echo-Music/blob/main/app/build.gradle.kts): «vivo OriginOS Atomic Island only shows apps whose package name is on a list hardcoded in com.vivo.musicwidgetmix… tested on OriginOS 7 / India».
- **Ограничения C1:** конфликт с настоящим приложением-«донором» пакета (Apple Music/HiBy/Kuwo/Kugou/Luna нельзя держать установленными одновременно); после обновлений Yandex Music мост продолжает работать (зависит только от стабильности MediaSession-контракта); на глобальных прошивках возможны танцы с уведомлением/«silent blip»; фоновое выживание (нужны разрешения батареи/автозапуск, foreground keep-alive, `requestRebind`); дублирующее уведомление Яндекса скрывается «костылём» (`snoozeNotification`), пока системный whitelist не тронут; browse-списки нужно реализовывать отдельно; на 7-й OriginOS при наличии официального «音源应用管理» компаньон может быть избыточен (но он всё ещё нужен для текста/лайка/списков, если 7-я не даёт их сама).

**C2. Со своим именем пакета + `music_app_white_list` / UI «音源应用管理» (без root).**

- Если на прошивке работает `music_app_white_list` (§1.5) — пишем туда `ru.yandex.music` (`isCooperate: 0, showLockScreen: 1`) через `adb shell settings put secure …` (с бэкапом!) и перезапускаем `com.vivo.musicwidgetmix`. Никаких APK и root. Но: только базовый универсальный контроллер (текст/списки — нет, лайк — под вопросом), и работает не на всех версиях.
- Аналогично — официальный UI «音源应用管理» на OriginOS 7 (§1.6).
- Если хочется полного протокола без клона пакета и без root — такого пути нет (нужен либо `support.service` в манифесте Яндекса, либо LSPosed-хук в `musicwidgetmix`, либо компаньон-клон).

**C3. Root-хук** — это фактически B1 (LSPosed-модуль). Можно также сделать «компаньон со своим пакетом + маленький LSPosed-модуль только для `musicwidgetmix`», который добавляет `ru.yandex.music` в списки и форсит `d.e` — без хуков в самом Яндексе. Это убирает конфликт имён пакетов у C1, но оставляет root-требование.

### 2.5 Сравнение вариантов

| Критерий | A. Патч APK (smali/манифест/переподпись) | B. LSPosed-модуль (Яндекс + vivo) | C1. Компаньон с whitelisted-пакетом | C2. `music_app_white_list` / UI 音源应用管理 | B2/C3. LSPosed только для `musicwidgetmix` / гибрид |
|---|---|---|---|---|---|
| Root / LSPosed | нет | **да** (root + LSPosed) | нет | нет | да |
| Подпись Yandex Music | **ломается** | не трогается | не трогается | не трогается | не трогается |
| Обновления Yandex Music | ломаются (патч под версию) | обычно переживает (если хуки на framework API) | переживает | переживает | переживает |
| Конфликт с другими приложениями | нет (свой пакет) | нет | **да** (нельзя иметь нативный Apple Music/HiBy/Kuwo/Kugou) | нет | нет |
| Текст (`lrc_change`) | да, после smali-патча | да | да | нет | нет (если только B2) |
| ❤️ | да | да | да (custom action / setRating) | вероятно (RATING уже в сессии), не проверено | вероятно |
| Списки (избранное/плейлисты) | да (сложно) | да (сложно) | да, если реализовать browse-дерево через API | нет | нет |
| Трудозатраты | очень высокие, на каждый релиз | средние/высокие | **низкие/средние** (есть референс) | минимальные (проверить) | средние |
| Риски | высокие: краш/логин/бан/подпись | средние: версии OriginOS, root-детект (AppsFlyer) | низкие/средние: конфликт пакетов, дубль-уведомление, фон, global-ROM нюансы | минимальные; не работает на части версий | средние |
| Без устройства | только подготовка | код + юнит-тесты | **сборка APK + тесты возможны** | нельзя | код + тесты |
| С устройством | долгая отладка | отладка на целевой прошивке | установка и проверка | 5 минут | отладка |

**Вывод:** основной практичный путь — **C1 (компаньон с «разрешённым» пакетом) как быстрый рабочий продукт** и **B (LSPosed-модуль) как «чистая» альтернатива для пользователей с root**; перед выбором — проверить C2 (UI OriginOS 7 / `music_app_white_list`) как самый дешёвый вариант. A — не рекомендуется.

---

## 3. Известные реализации (что именно хукают/добавляют)

### 3.1 Для Yandex Music

- **[Noname4456/ym-plus](https://github.com/Noname4456/ym-plus)** (MIT, Java, ноябрь 2026, релизы v2.1–v3.0 «ЯМ Мост» / «ЯМ Островок»).
  - `android/src/ymbridge/BridgeService.java` — `NotificationListenerService` + `MediaSessionManager.addOnActiveSessionsChangedListener(..., me, handler)`; выбор сессии `ru.yandex.music`/`com.yandex.music`; своя `MediaSession` (`setRatingType(Rating.RATING_HEART)`); `VIVO_EVENTS = 1|2|4|8|16|64`; `putRating(METADATA_KEY_RATING, heart)`; `forward` callback (play/pause/stop/next/prev/seek/fastForward/rewind/onSetRating/onCustomAction); `findLikeAction()` по regex `LIKE`/`DISLIKE`/`LIKED`; `announce()`; `sendLyrics()` c ключами `vivomusicmix.meida.extra.key.action`/`vivomusicmix.extra.key.meidi_id`/`vivomusicmix.extra.key.lyric`; `postNotification()` с `Notification.MediaStyle`; `hideYm()` через `snoozeNotification(key, 20 min)`; подхват `largeIcon` из уведомления Яндекса, если в metadata нет битмапа.
  - `android/src/ymbridge/BrowserService.java` — `MediaBrowserService`: `setSessionToken(...)`, `onGetRoot` (диагностика + `resendLyrics(1500)`), пустой `onLoadChildren`.
  - `android/src/ymbridge/Lyrics.java` — LRCLIB → Musixmatch → NetEase, фильтрация «фейковых» текстов Musixmatch, кэш 300 записей.
  - `android/src/ymbridge/IslandMirror.java` — отдельная фича «ЯМ Островок» (только в варианте `com.baidu.BaiduMap`): зеркалит уведомления Яндекс Карт/Навигатора/2ГИС/Яндекс Go/доставки в SuperX (`notification.superx.*`, шаблон 9, сцена `NAVIGATION`); с музыкой не связан.
  - `android/AndroidManifest.xml.in` — `NotificationListenerService` (`BridgeService`), `MediaBrowserService` (`BrowserService`) с action'ами `android.media.browse.MediaBrowserService` + `com.vivo.musicwidgetmix.support.service`, `LaunchActivity` (с рабочего стола — экран моста, из островка/карточки — Яндекс Музыка).
  - `android/build.sh` — варианты `apple:com.apple.android.music`, `hiby:com.hiby.music`, `kuwo:cn.kuwo.player`, `kugou:com.kugou.android`, `baidu:com.baidu.BaiduMap`; сборка без Gradle (aapt2 + javac + d8 + apksigner).
  - README: «Root не нужен»; установка: `apple` → если плеер не появился, `hiby`/`kuwo`/`kugou`; выдать доступ к уведомлениям, разрешить фоновую работу, перезагрузиться.
- **4pda / Reddit (кустарные методы):**
  - 4pda, тема Vivo X200 Ultra, пост #14907 (05.11.2026): пользователь `noname4456` анонсирует `ym-plus` 2.2 — «Яндекс Музыка в системном плеере, на атомном островке и экране блокировки, с сердечком и синхронным текстом… Root не нужен»; там же — ссылка на релизы `github.com/Noname4456/ym-plus` и обсуждение, что способ с переименованием пакета требует свободного имени (apple/hiby/kuwo/kugou).
  - 4pda, тема iQOO Neo 9: инструкция по смене имени пакета Yandex Music через Apktool M на `com.spotify.music` / `com.apple.android.music`; в ответах — «Способ НЕ работает с любыми модами на Yandex Music… приложение не открывается». Reddit `r/Vivo` («Origin Island is wonderful») — аналогичный совет через Apktool M → quick edit → package name.
  - YouTube «How to ENABLE Yandex Music in Dynamic Island on Vivo X200 Ultra» — по названию/сниппетам это ролик о включении Yandex Music в динамическом островке (содержимое не открылось; скорее всего, UI-настройки/уведомления или тот же компаньон).
- Другие Xposed-модули для Yandex Music (не про островок, но полезны как источник приёмов):
  - [`egorcekk/ymmod`](https://github.com/egorcekk/ymmod) — LSPatch/LSPosed-модуль: локальный TLS-прокси `127.0.0.1:47123`, перехват `InetAddress.getAllByName("api.music.yandex.net")`, `SSLContext.init` → собственный TrustManager, правка запросов/ответов (`/account/about` → `hasPlus: true`, реклама, `/get-file-info`, пересчёт HMAC для `/lyrics`); токен берётся из первого `Authorization: OAuth …`; **не патчит обфусцированные классы** (хуки только за стабильные API) — хороший пример устойчивого подхода; в README упоминает, что приложение где-то пиннит сертификат мимо OkHttp.
  - [`io.github.windyx0.yamusiclsposed`](https://github.com/Xposed-Modules-Repo/io.github.windyx0.yamusiclsposed) — LSPosed-модуль (загрузка треков и т.п.); в `MainHook.kt` перехватывает `OkHttp Request$Builder`/`Interceptor$Chain.proceed`/`Headers$Builder`, `HttpURLConnection.setRequestProperty`, `Cronet`-заголовки, извлекает `Authorization: OAuth …`; умеет обменивать `x-token` на `access_token` через `https://oauth.mobile.yandex.net/1/token`; есть `YaMusicCacheDecryptor.kt`.
  - `errorman-awful/YMDownloaderXposed`, `com.api.yandexmusicxposed` — загрузка треков, к островку отношения не имеют.

### 3.2 Другие плееры и универсальные решения под OriginOS

| Проект | Подход | Что хукает/добавляет | Версии/условия |
|---|---|---|---|
| [`000896979/vivo-islandfix`](https://github.com/000896979/vivo-islandfix) | LSPosed, только системная сторона | `s4.m0.e/d/b/c`; `utils.d.Z/W/Y/e`; `MusicWidgetMixService.n0`; (опционально PROBE: `z2`, `d3.a`, `u.c`, `p.s`, `k1`, `j.run`, `TrackState`) | Android 16 / `PD2352B_A_16.2.17.0.W10`; KernelSU + LSPosed 2.2.0; scope `com.vivo.musicwidgetmix`, `com.vivo.systemuiplugin` |
| [`kailashrs/OriTweaks`](https://github.com/kailashrs/OriTweaks) | libxposed API 102 (Vector/LSPosed) | `Resources.getStringArray` для `framework_support_list`; `utils.d.e`; конструкторы `x7.v0`/`w6.v0`/`s4.m0`; в SystemUI — `VivoNotiMixMusicController.inMixMusicWhitelist`/`supportPkgList` | OriginOS 6/7; X200 Ultra; по умолчанию YouTube Music; scope `com.vivo.musicwidgetmix`, `com.android.systemui` |
| [`xkkabishou/VTMUSIC`](https://github.com/xkkabishou/VTMUSIC) | LSPosed (Vector/LSPosed), две стороны | QQ Music Lite: `HostMediaSession`, `DeskLyricController`; `musicwidgetmix`: `x7.v0.d/e`, `MusicListUtils.s`, `utils.v.d`, `c3.u/L/m`, `z2.*`, `xc.c` + события; `x7.a.y`, `x7.t.o`; `systemuiplugin:island`: `DynamicCapsuleContainer.updateContentView` | Android 17, MusicWidgetMix 17.0.9.6, SystemUIPlugin 17.0.8.33; scope `com.tencent.freemusic`, `com.vivo.musicwidgetmix`, `com.android.systemui`, `com.vivo.systemuiplugin` |
| [`7tattoo/vivo-car-atomic-lyrics`](https://github.com/7tattoo/vivo-car-atomic-lyrics) | Методология + шаблоны (не модуль) | Протокол `vivomusicmix.*`/`ucar.*`, `support_event=4095`, `RATING` vs `USER_RATING`, browse-узлы, `lrc_change`, обложки, whitelist-пакеты, правила smali; проекты hachimi/TattooMusic/md3Music/NeriPlayer/kgka/Sonify — **все с клонированием `applicationId` в whitelisted-пакеты** | JoviInCar + атомный плеер; «только Apple Music/Spotify» для атомного текста (на момент исследования) |
| [`Allvoid/arsound`](https://github.com/Allvoid/arsound) | ReVanced-патчи SoundCloud + отдельное приложение-подсказка | `music_app_white_list` (`Settings.Secure`), `WRITE_SECURE_SETTINGS` по `pm grant`, receiver + `am force-stop com.vivo.musicwidgetmix`; CN-сборка с пакетом из встроенного списка | Origin Player 6.2; SoundCloud 2026.12.04 |
| [`fvhde/origin-ghost-player`](https://github.com/fvhde/origin-ghost-player) | Компаньон-зеркало без root | `NotificationListenerService` + `MediaSessionManager.getActiveSessions`; своя `MediaSession` + `MediaButtonReceiver` + `setSessionActivity`; `NowPlayingNotification` (global); silent blip; `SuperXGrant`; редирект в `MainActivity`; flavors `com.luna.music` / `com.apple.android.music` | OriginOS (CN и global); Metrolist/Firefox проверены |
| [`ciastekk658/origin-island-mimic`](https://github.com/ciastekk658/origin-island-mimic) | Компаньон-зеркало | своя `MediaSession` + медиа-уведомление под `MIMIC_APP_ID` (по умолчанию `com.apple.android.music`), настройка «Silent audio path» | OriginOS; 0★, README без деталей |
| [`EchoMusicApp/Echo-Music`](https://github.com/EchoMusicApp/Echo-Music) | Свой клиент YouTube Music, сборка под whitelisted-пакет | `-PvivoIslandPackage=com.spotify.music` → `applicationId`; Media3 | OriginOS 7 / India |
| [`cameleonnbss/originos-toolkit`](https://github.com/cameleonnbss/originos-toolkit) | No-root (Shizuku) + SuperX-уведомления | Вкладка Island: кастит выбранные уведомления (в т.ч. медиа) в островок через `notification.superx.*` (шаблоны 1/2, сцена `TRAIN`), ручной playground; `setSuperXInfosSceneList`; **не** использует `musicwidgetmix`/MediaSession-карточку | OriginOS 6; без root |
| [`fvhde/origin-isle`](https://github.com/fvhde/origin-isle) | No-root SuperX-карточки | `applicationId = com.autonavi.minimap` (AMap) для доступа к `setSuperXInfosSceneList`; сцена `NAVIGATION`; шаблоны 1–9 + кастомный RemoteViews (шаблон 7, SystemUIPlugin 17.0.9.51+); вкладка Media: `NotificationListenerService` + `MediaController` → карточка с кнопками (`MediaControlReceiver`), но это **не** карточка атомного плеера | OriginOS 6+; китайская прошивка; конфликт с настоящим AMap |
| [`LuoQiXiShiShen/iQOO13-OriginOS5-Modules` → `saltisland`](https://github.com/LuoQiXiShiShen/iQOO13-OriginOS5-Modules/tree/main/lsposed-modules/saltisland) | LSPosed (только release-APK) | «Разблокировка белого списка атомного плеера (VivoMusicWidgetMix 5.2.0.3) для Salt Player»; scope `com.vivo.musicwidgetmix` | OriginOS 5 |
| `fvhde/origin-ghost-player`, `origin-isle` (docs) | — | Упоминают `origin-island-mimic`, `OrangeBox-src/OriginIslandBuilder` (API SuperX), `theVakhovskeIsTaken/CunnyPlayground` (originos-experimental) | — |

### 3.3 Что из этого следует для Yandex Music

1. **Готовое решение для Yandex Music уже есть** — `ym-plus` (компаньон под whitelisted-пакетами). Оно закрывает: карточка (название/исполнитель/обложка/прогресс/seek), кнопки, ❤️ (через `actionLike`/`actionUndoLike` или `setRating`), текст (сторонние базы; Яндекс-текст не используется), скрытие уведомления Яндекса. Не закрывает: кнопки списков (маска 95, пустой browse), тексты Яндекса, работу без конфликта с Apple Music.
2. **«Чистого» модуля только под Yandex Music без компаньона и без перепаковки в открытом доступе нет.** Ближайшие конструкторы: `OriTweaks` (списки) + `vivo-islandfix` (гейты) + `VTMUSIC` (связка «сторонний плеер ↔ musicwidgetmix»).
3. **Официальный UI OriginOS 7 (音源应用管理) и `music_app_white_list`** — самые дешёвые пути, но дают лишь то, что умеет универсальный контроллер; проверить на устройстве.

---

## 4. Как получать плейлисты, лирику и лайки Yandex Music для островка

### 4.1 Что даёт MediaSession/MediaController Yandex Music (без root, из компаньона)

| Поле | Ключ/источник | Примечание |
|---|---|---|
| Название, исполнитель, альбом | `METADATA_KEY_TITLE`, `ARTIST`, `ALBUM`, `DISPLAY_*` | Заполняется в `z0b0` |
| Обложка | `METADATA_KEY_ARTWORK_URI` (sized URL `avatars.mds.yandex.net`), возможно `ALBUM_ART` | В `z0b0` задаётся `hxmVarA.m = uri`; битмапа в metadata нет — можно добрать `largeIcon` из уведомления (как `ym-plus`) или скачать по URL; для карточки vivo лучше отдавать URL ~480 px по https |
| Длительность | `METADATA_KEY_DURATION` + extra `com.yandex.music.media.metadata.duration` | |
| Лайк | `METADATA_KEY_RATING` = `Rating.newHeartRating(true/false)` (`izh`), extra `…like_state` = `liked/neutral/disliked`, `like_support`, `dislike_support` | В `z0b0`: `hxmVarA.i = ((jom) …).a` — это overallRating (`RATING`), то есть именно то, что читает vivo |
| Действия | `PlaybackState.getCustomActions()`: `actionLike`, `actionUndoLike`, `actionDislike`, `actionUndoDislike`, `actionShuffle`, `actionRepeat`, `seekForward`, `seekBackward` | Названия могут быть локализованы («Like Not selected [actionLike]»); надёжнее искать по `action`, а не по `name`; `ym-plus` ищет по regex и предпочитает `actionLike`/`actionUndoLike` |
| Управление | `TransportControls.play/pause/skipToNext/skipToPrevious/seekTo`, `sendCustomAction("actionLike"|"actionUndoLike", null)`, `setRating(heart)` | `ym-plus` шлёт custom action, fallback — `setRating`; Media3-путь Яндекса (`qwm.i`) умеет превращать heart-rating в `ru.yandex.music.action.ADD_LIKE/REMOVE_LIKE` |
| ID трека | `METADATA_KEY_MEDIA_ID` (если задан) или extra/команда `com.yandex.music.session.MEDIA_ID` | `ym-plus` берёт `METADATA_KEY_MEDIA_ID`, иначе синтетический `ym:<hash>`; для API Яндекса нужен настоящий trackId — проверить на устройстве, что реально лежит в `MEDIA_ID` (в `z0b0` — `str2 = fopVar.a`, вероятно ID вида `12345` или `12345:6789`) |
| Сессия/закрытие | `NotificationListenerService` + `MediaSessionManager.getActiveSessions(ComponentName)`; `sessionActivity` Яндекса ведёт в `MainScreenActivity` (`ACTION_OPEN_PLAYER`, `need_expand=true`) | На CN OriginOS тап по карточке может открывать приложение-владелец сессии (компаньон), поэтому нужен редирект (`LaunchActivity`) |

**Чего в MediaSession Яндекса нет:**

- **Полного LRC.** В extras сессии/метаданных нет `lyric`/`lrc`-ключей (поиск по dex: только `track.lyrics_available`, `track.sync_lyrics_available`, `track.txt_lyrics_available` — это флаги доступности, не текст). Текст грузится внутри приложения через `tracks/{id}/lyrics` + `downloadUrl` и живёт в UI-состоянии плеера.
- **Пользовательских плейлистов/избранного через browse.** У `MediaLibraryService` видны только `media_browser_root_id` и `media_suggested_browser_root_id`; фиксированных `vivomusicmix_*_list` нет. Получит ли компаньон через `MediaBrowser` детей с плейлистами — надо проверить на устройстве; надёжнее использовать HTTP API.
- **Очереди** (для `vivomusicmix_current_list`) — в сессии её нет; можно накапливать самим из истории метаданных или взять из API/приложения.

### 4.2 Внутренние HTTP API Yandex Music (`https://api.music.yandex.net`)

Заголовки: `Authorization: OAuth <token>`; полезно `X-Yandex-Music-Client: YandexMusicAndroid/24026621` (в ymmod — `24026611`), `X-Yandex-Music-Frontend: new`, `X-Yandex-Music-Without-Invocation-Info: 1` ([`ymmod/Api.java`](https://github.com/egorcekk/ymmod/blob/main/app/src/main/java/com/egorcek/ymmod/api/Api.java)). Формат ответов — `{"invocationInfo":…, "result":…}`.

| Задача | Запрос (проверено по декомпиляции 2026.12.2 / OpenAPI / MarshalX) |
|---|---|
| Проверка токена, `uid` | `GET /account/status` (без токена тоже отвечает: регион, `serviceAvailable`); с токеном — данные аккаунта, `uid`; `GET /account/about` (`hasPlus` и пр.) |
| Список своих плейлистов | `GET /users/{uid}/playlists/list` (OpenAPI, MarshalX) или как в приложении: `GET /users/{uid}/playlists?rich-tracks=false&withLikesCount=true` |
| Плейлист с треками | `GET /users/{uid}/playlists/{kind}?rich-tracks=true`; `GET /playlist/{uuid}?rich-tracks=true` (для ссылок `music.yandex.ru/playlists/<uuid>`); массово — `POST /playlists/list` (`playlistIds`) |
| Любимые треки (список) | `GET /users/{uid}/likes/tracks` → `result.library` (`TracksList`: треки/идентификаторы); полные объекты — через `POST /tracks` (`track-ids`) или `GET /tracks?trackIds=…` (как в ymmod) |
| Лайк / анлайк | В приложении 2026.12.2: `POST /users/{uid}/likes/tracks/actions/add` и `…/actions/remove`, JSON `{"tracks":[{"trackId":"…","clientTimestamp":{…}}]}` (`jl40`/`hl40`). Классический публичный API (MarshalX): `POST /users/{uid}/likes/tracks/add-multiple` / `…/remove`, form `track-ids=…`. Точный формат `clientTimestamp` и работоспособность `actions/*` стоит проверить с токеном |
| Дизлайк | `POST /users/{uid}/dislikes/tracks/actions/add` (и `…/likes/tracks/actions/remove` снимает дизлайк) |
| Метаданные треков | `POST /tracks` (`track-ids`), `GET /tracks?trackIds=…&removeDuplicates=false&withProgress=true`, `GET /albums/{id}/with-tracks` |
| **Текст (LRC)** | `GET /tracks/{trackId}/lyrics?format=LRC&timeStamp={unix_sec}&sign={sign}` (+ опционально `durationMs`); `format` ∈ `TEXT`, `LRC`, `RICH_JSON`; `sign = base64(HMAC-SHA256(key="p93jhgh689SBReK6ghtw62", data=trackId + timeStamp))` → ответ `{lyricId, externalLyricId, downloadUrl, writers, major}` → `GET downloadUrl` (LRC-текст). Для `TEXT` — то же с `format=TEXT`. Ошибка без параметров: `400 … [timeStamp: Parameter value is not set, sign: Parameter value is not set]` (проверено на живом API) |
| Информация о тексте | `GET /tracks/{id}/supplement` (в приложении — `LyricsHttpApi.c`), `POST /lyric-views` (отчёт о просмотре) |
| Аудиопоток | `GET /get-file-info` с HMAC-подписью (`FILE_KEY = kzqU4XhfCaY6B6JTHODeq5`) — для островка **не нужен** |

Пример подписи и запроса текста (по `ym_lyrics.py` и `e.java`):

```python
ts = int(time.time())
sign = base64.b64encode(hmac.new(b"p93jhgh689SBReK6ghtw62", f"{track_id}{ts}".encode(), hashlib.sha256).digest()).decode()
url = f"https://api.music.yandex.net/tracks/{track_id}/lyrics?format=LRC&timeStamp={ts}&sign={quote(sign)}"
# заголовок: Authorization: OAuth <token>
info = GET(url)["result"]; lrc = GET(info["downloadUrl"])   # downloadUrl может требовать тот же OAuth-заголовок
```

**Альтернативные источники текста (если токена/текста Яндекса нет):** LRCLIB (`https://lrclib.net/api/search?track_name=…&artist_name=…`), Musixmatch (неофициальный `apic-desktop.musixmatch.com`, много русских песен, но бывают «фейковые» тексты — нужен фильтр), NetEase (`music.163.com/api/search/get`, `/api/song/lyric`), Genius. Именно так работает `ym-plus/Lyrics.java` (LRCLIB → Musixmatch → NetEase). Качество и синхронность у Яндекса обычно выше, поэтому при наличии токена приоритет — Яндексу.

### 4.3 Токен: как получить

1. **OAuth implicit flow (проще всего для ручного ввода/настройки):** открыть `https://oauth.yandex.ru/authorize?response_type=token&client_id=23cabbbdc6cd418abb4b39c32c41195d`, войти, скопировать `access_token` из `https://music.yandex.ru/#access_token=…` ([jrfrigat/YandexMusic authentication.md](https://github.com/jrfrigat/YandexMusic/blob/main/docs/articles/en/authentication.md), [ma-provider-yandex-music configuration.md](https://github.com/trudenboy/ma-provider-yandex-music/blob/dev/docs/configuration.md)). Токен долгоживущий, но не обновляется автоматически.
2. **Device-code flow / QR (лучше для UX, есть refresh):** `POST https://oauth.yandex.ru/device/code` (`client_id=23cabbbdc6cd418abb4b39c32c41195d`), затем `POST https://oauth.yandex.ru/token` с `grant_type=device_code`, `code`, `client_id`, `client_secret=53bc75238f0c4d08a118e51fe9203300` ([yandex-music-mcp/get_token.py](https://github.com/lappi/yandex-music-mcp/blob/master/yandex_music_mcp/get_token.py)); в Music Assistant также реализованы QR и «Remember session» с обновлением токена ([configuration.md](https://github.com/trudenboy/ma-provider-yandex-music/blob/dev/docs/configuration.md)). Пароль+капча — «best-effort», ненадёжно.
3. **Перехват токена внутри приложения (для LSPosed-модуля/ymmod):** хук OkHttp/HttpURLConnection/Cronet, заголовок `Authorization: OAuth …` ([YaMusicLsposed/MainHook.kt](https://github.com/Xposed-Modules-Repo/io.github.windyx0.yamusiclsposed/blob/main/app/src/main/java/io/github/windyx0/yamusiclsposed/MainHook.kt)); в ymmod — локальный TLS-прокси заворачивает трафик `api.music.yandex.net` и берёт токен из первого запроса. В LSPosed-модуле токен вообще не нужен, если вызывать API через собственный HTTP-клиент с перехваченным заголовком или перехватывать ответы самого приложения.
4. **Хранение:** Android Keystore / `EncryptedSharedPreferences`; не логировать; предусмотреть отзыв/замену токена в UI; при отсутствии токена — деградация до LRCLIB и без списков.

### 4.4 Рекомендуемая схема получения данных для островка

| Элемент карточки | Источник в рекомендуемой архитектуре |
|---|---|
| Название/исполнитель/обложка/длительность/прогресс/play/pause/next/prev/seek | `MediaController` Яндекс Музыки (компаньон) или прямой `MediaSession` (LSPosed) |
| ❤️ (состояние + переключение) | `RATING` (heart) + custom actions `actionLike`/`actionUndoLike` → `sendCustomAction`; fallback `setRating(HeartRating)`; в LSPosed-модуле — ещё можно читать `like_state` из extras |
| Текст (`lrc_change`) | Yandex `tracks/{id}/lyrics` (HMAC) с токеном → LRC; fallback LRCLIB/Musixmatch/NetEase; троттлинг 25 с; в LSPosed-модуле — перехват загрузки текста самим приложением (без отдельного токена) |
| Список «Сейчас играет» (`vivomusicmix_current_list`) | Очередь, накопленная компаньоном из метаданных/`MEDIA_ID`, либо чтение очереди из приложения хуком (LSPosed), либо API «Моя волна»/плейлист по контексту — на устройстве проверить, что доступно |
| «Избранное» (`vivomusicmix_favorite_list`) | `GET /users/{uid}/likes/tracks` (+ `POST /tracks`) по токену; обновление по `notifyChildrenChanged` |
| «Локальное/скачанное» (`vivomusicmix_local_list`) | Скачанные треки (БД приложения/`DownloadService`); для компаньона — вероятно пустой список или подмножество избранного; проверить на устройстве |
| Запуск трека из списка островка | `MediaController` (если трек уже в очереди) или намерение/deeplink в Yandex Music; для API-плейлистов — открыть ссылку/плейлист в приложении; в LSPosed-режиме — вызвать внутреннюю команду приложения |

---

## 5. Рекомендуемая архитектура мода и пошаговый план

### 5.1 Архитектура

Рабочее название: **Yandex Island Bridge** (компаньон) + **Yandex Island Xposed** (опциональный LSPosed-модуль).

```text
                         ┌─────────────────────────────────────────────┐
                         │  Yandex Music (ru.yandex.music) — БЕЗ ПАТЧА  │
                         │  Media3LibraryService (MediaSession 1.6.1)   │
                         │  • metadata: title/artist/artworkUri/RATING  │
                         │  • extras: like_state, like_support, …       │
                         │  • PlaybackState: actionLike/actionUndoLike… │
                         │  • HTTP: /tracks/{id}/lyrics, /users/…       │
                         └───────────────┬─────────────────────────────┘
             (A, без root) MediaController │ ▲ TransportControls       │ (B, root/LSPosed)
                                           ▼ │                          ▼
┌──────────────────────────────────────────────────────┐   ┌─────────────────────────────────────┐
│ A. Приложение-компаньон (flavors: apple/hiby/kuwo/   │   │ B. LSPosed-модуль (опционально)     │
│    kugou + опционально свой пакет под LSPosed/white  │   │ scopes:                             │
│    list):                                            │   │  • ru.yandex.music — framework      │
│  • BridgeListenerService (NotificationListenerService│   │    MediaSession.setMetadata/        │
│    + MediaSessionManager) → зеркало в свою MediaSession│  │    setExtras/setPlaybackState:      │
│  • IslandBrowserService (MediaBrowserService + action│   │    support_event=4095, lrc_change   │
│    …support.service) → onGetRoot/onGetChildren       │   │    (текст из API/перехвата), RATING │
│  • IslandProtocol (support_event=4095, RATING,       │   │  • com.vivo.musicwidgetmix — списки │
│    lrc_change, parentId)                             │   │    отображения (x7.v0.d/e/…),       │
│  • YandexApiClient (token, playlists, likes, lyrics) │   │    utils.d.e=true, НЕ cooperate-    │
│  • LyricsProvider (Yandex → LRCLIB → …)              │   │    таблица; при желании c3/z2/события│
│  • LaunchActivity (редирект в Yandex Music)          │   │  • com.android.systemui — скрытие   │
│  • KeepAlive + диагностика/логи/настройки            │   │    дублирующего уведомления         │
│  • опционально: запись в music_app_white_list        │   │  • com.vivo.systemuiplugin:island — │
│    (если дано WRITE_SECURE_SETTINGS) для своего пакета│  │    ремонт двойного островка         │
└──────────────────────────────────────────────────────┘   └─────────────────────────────────────┘
```

**Почему так:**

- Патч APK Яндекса не нужен → подпись, OAuth и автообновления целы; Yandex Music можно обновлять.
- Режим A работает без root и уже доказан `ym-plus`/`origin-ghost-player` (CN OriginOS). Мы добавляем то, чего нет у `ym-plus`: маску `4095`, browse-дерево (`favorite_list`/`current_list`), тексты Яндекса при наличии токена, авто-выбор пакета-донора и проверку занятости имён, нормальную диагностику.
- Режим B убирает главный недостаток A (конфликт имён пакетов и «костыли» с уведомлением) для пользователей с root; он комбинирует проверенные хуки `OriTweaks`/`islandfix`/`VTMUSIC` и добавляет только то, чего не хватает для Яндекса.
- C2 (UI 7-й OriginOS / `music_app_white_list`) проверяется до всего остального — если работает, пользователь получает базовую интеграцию без установки чего-либо.

### 5.2 Что делаем сейчас, без телефона (офлайн-этап)

1. **Зафиксировать результаты анализа APK** (этот отчёт + `analysis/sources/`): версия, манифест, подпись, ключи метаданных/extras, custom actions, API-эндпоинты, формула подписи lyrics.
2. **Каркас компаньона** (Kotlin, Android Studio/Gradle; minSdk 32, targetSdk 36; flavors `apple`, `hiby`, `kuwo`, `kugou`, `luna`, `self`):
   - `IslandProtocol.kt` — константы (`support_event=4095`, `RATING`, `lrc_change` c опечатками vivo, `parentId`, лимит LRC 65 536 символов для Binder);
   - `BridgeListenerService` — выбор `ru.yandex.music`, зеркалирование metadata/state/extras, `announce()`, `silent blip` (по образцу ghost-player), пересылка команд, извлечение лайка и trackId (несколько стратегий: `RATING`, extra `like_state`, custom action `actionLike/actionUndoLike`, `MEDIA_ID`, синтетический id);
   - `IslandBrowserService` — `onGetRoot` + `onGetChildren` для `vivomusicmix_current_list` / `favorite_list` / `local_list`, `notifyChildrenChanged`; заготовка под API-клиент;
   - `YandexApiClient` + `TokenStore` (EncryptedSharedPreferences) + `LyricsSigner` (юнит-тест на HMAC-вектор; сверить с формулой из `e.java`);
   - `LyricsProvider` (Yandex при токене → LRCLIB → Musixmatch → NetEase; нормализация LRC, фильтр мусора);
   - `LaunchActivity` + `MainActivity` (онбординг: доступ к уведомлениям, батарея, токен, диагностика, логи, выбор «скрывать уведомление Яндекса»);
   - KeepAlive (как в ghost-player) + `requestRebind`.
3. **Каркас LSPosed-модуля** (libxposed API 102 или классический Xposed API; JDK 17/21, Android SDK 35/36):
   - `MusicWidgetMixHooks`: `x7.v0.d/e` + `MusicListUtils.s` (и fallback на `s4.m0`/`w6.v0`/`framework_support_list`), `utils.d.e=true`, probe-логи с именами найденных классов;
   - `YandexSessionHooks`: framework `android.media.session.MediaSession.setMetadata/setExtras/setPlaybackState` (inject `support_event`, `lrc_change`, heart `RATING`), получение токена из OkHttp-заголовка, запрос текста;
   - `SystemUiHooks`: `VivoNotiMixMusicController.inMixMusicWhitelist`/`supportPkgList`.
4. **Автотесты без устройства:** unit-тесты на протокол/парсер LRC/подпись; `aapt2 dump xmltree` будущего APK (ровно один `…support.service`, exported-сервисы); `apksigner verify`; grep dex на наличие/отсутствие ключей (`ucar.media.metadata.LYRICS_LINE`, `music.media.extras.*` — не использовать).
5. **Проверка API Яндекса с токеном (когда пользователь его даст):** `GET /account/status` → `uid`; `GET /users/{uid}/playlists?rich-tracks=false&withLikesCount=true`; `GET /users/{uid}/playlists/{kind}?rich-tracks=true`; `GET /users/{uid}/likes/tracks`; `GET /tracks/{id}/lyrics?format=LRC&…` + скачивание `downloadUrl`; тест лайка на отдельном треке (с ожиданием отката). Анонимная проверка доступности API уже пройдена (`/account/status` → 200).

### 5.3 План проверки с устройством (когда телефон вернётся)

**Шаг 0. Диагностика (5 минут, ничего не меняем):**

```powershell
adb devices
adb shell getprop ro.vivo.os.version; adb shell getprop ro.vivo.os.build.display.id
adb shell dumpsys package com.vivo.musicwidgetmix | findstr /i "versionName versionCode"
adb shell dumpsys package com.vivo.systemuiplugin | findstr /i "versionName"
adb shell settings get secure music_app_white_list
adb shell pm list packages | findstr /i "yandex.music apple.android.music spotify.music hiby kuwo kugou luna"
```

- Включить трек в Yandex Music → `adb shell dumpsys media_session` (найти сессию `ru.yandex.music`: `state=`, `metadata:`, `package=`), при возможности — диагностическим приложением/компаньоном выгрузить `MediaMetadata` (ключи, `RATING`, `like_state`), `PlaybackState.getCustomActions()` (ожидаем `actionLike`/`actionUndoLike` и др.), `extras`.
- Проверить UI: «Центр управления → долгое нажатие на музыкальный виджет → шестерёнка → Дополнительные настройки → 音源应用管理 → Все приложения» — есть ли Yandex Music и можно ли его включить (OriginOS 7, §1.6). Если да — проверить карточку/островок/локскрин.

**Шаг 1. Эксперимент с `music_app_white_list` (без root, с бэкапом):**

```powershell
adb shell settings get secure music_app_white_list > backup_music_app_white_list.txt
# Если null — взять встроенный список из Arsound VivoPlayerList.java (BUILT_IN_PACKAGES + BUILT_IN_COOPERATE + BUILT_IN_NOT_ON_LOCK_SCREEN)
# и добавить: {"packageName":"ru.yandex.music","appName":"Yandex Music","isCooperate":0,"showLockScreen":1,"dataStatus":0}
adb push new_list.json /data/local/tmp/music_app_white_list.json
# Важно: JSON с кавычками должен раскрыться на устройстве, а не в PowerShell:
adb shell "settings put secure music_app_white_list `"`$(cat /data/local/tmp/music_app_white_list.json)`""
adb shell am force-stop com.vivo.musicwidgetmix   # если не подхватилось — перезагрузка
```

> Кавычки в JSON ломаются, если подставлять строку из PowerShell без экранирования; альтернатива — выполнить `settings put secure music_app_white_list "$(cat /data/local/tmp/music_app_white_list.json)"` в терминале на самом телефоне (Shizuku/aShell) или передать значение через `base64 -d` на устройстве.

- Ожидание: если прошивка читает этот ключ (как Origin Player 6.2) — Yandex Music появится в плеере/на островке через универсальный контроллер. Если «только имя» или ничего — зафиксировать и перейти к шагу 2/3; откатить: `settings put secure music_app_white_list "<backup>"` (или `settings delete secure music_app_white_list`, если было null) + force-stop.

**Шаг 2. Компаньон (без root):**

- Собрать flavor, чьё настоящее приложение не установлено (обычно `apple` — `com.apple.android.music`; если установлен Apple Music — `hiby`/`kuwo`/`kugou`; для CN также `luna` — `com.luna.music`).
- Установить, выдать доступ к уведомлениям (`adb shell cmd notification allow_listener <pkg>/<service>` или через UI), снять ограничения батареи (`adb shell cmd deviceidle whitelist +<pkg>` / `dumpsys deviceidle whitelist +<pkg>`), при необходимости — автозапуск.
- Проверить по логам: `BridgeService` нашёл сессию `ru.yandex.music`; `BrowserService.onGetRoot` вызван с `clientPackageName=com.vivo.musicwidgetmix` (значит, vivo подключился к кооперативному протоколу); в `dumpsys media_session` у сессии компаньона есть `support_event=4095`, `RATING` heart, extras с LRC.
- Проверить на устройстве: пилюля островка появляется при старте трека; карточка: название/исполнитель/обложка/прогресс/seek/кнопки; ❤️ меняет состояние в Yandex Music и на карточке; текст появляется и обновляется при смене трека; тап открывает Yandex Music; уведомление Яндекса не дублируется; после перезагрузки и убийства процесса всё восстанавливается. Отдельно — на глобальной/CN прошивке проверить необходимость `MediaStyle`-уведомления и «silent blip».

**Шаг 3. LSPosed-модуль (root):**

- Установить модуль, включить в LSPosed с областями `com.vivo.musicwidgetmix`, `ru.yandex.music`, `com.android.systemui` (и `com.vivo.systemuiplugin` при использовании хуков островка); софт-ребут (`su -c 'ksud soft-reboot'` или аналог).
- Проверить логи модуля (probe): какие классы найдены (`x7.v0`/`w6.v0`/`s4.m0`, `utils.d.e`, `VivoNotiMixMusicController`), что `ru.yandex.music` добавлен в список отображения и не попал в cooperate-таблицу.
- Проверить: Yandex Music (родной пакет!) появляется в атомном плеере; карточка с обложкой/прогрессом; ❤️; текст; дублирующее уведомление скрыто. Сравнить с шагом 2; зафиксировать, что именно даёт `support_event` в универсальном контроллере, а что — только в кооперативном.
- Проверить устойчивость к обновлению Yandex Music (поставить/эмулировать другую версию, если будет) и к перезагрузке.

**Шаг 4. Списки (избранное/плейлисты/локальное):**

- В компаньоне (или модуле) включить `support_event=4095`; реализовать `onGetChildren` для трёх `parentId`; наполнить `favorite_list` через `GET /users/{uid}/likes/tracks` (+ `POST /tracks`), `current_list` — очередью из метаданных, `local_list` — по возможности; проверить `notifyChildrenChanged` после лайка/анлайка; проверить, что кнопки списков на карточке стали активны и открываются.

**Шаг 5. Приёмка и релиз:**

- Матрица: версия OriginOS, версия `com.vivo.musicwidgetmix`, CN/global, наличие/отсутствие root, конфликт пакетов; чек-лист симптомов из `card-cover.md`/`troubleshooting.md` (чистый фон = обложка; пустой текст; ❤️ не перекрашивается; «только имя приложения» и т.п.).
- Собрать release-сборки своим ключом, проверить `apksigner verify --print-certs`, `aapt2 dump xmltree` (action ровно один раз), отсутствие запрещённых ключей (`ucar.media.metadata.LYRICS_LINE`, `music.media.extras.*`).
- Подготовить откат: для `music_app_white_list` — бэкап; для LSPosed — отключение модуля + софт-ребут; для компаньона — удаление.

### 5.4 Риски и меры снижения

| Риск | Проявление | Мера |
|---|---|---|
| Версионные различия `musicwidgetmix` | хуки не находят классы/методы; карточка без обложки/прогресса | probe-режим и логи, fallback на несколько имён (`x7.v0`/`w6.v0`/`s4.m0`), версия в отчёте, отдельные профили под OriginOS 6/7 |
| `support_event` в универсальном контроллере не даёт текст/списки | текст/кнопки не появляются у «родного» пакета без `support.service` | для компаньона — объявить action в своём манифесте; для LSPosed — пробовать инъекцию событий `xc.c`/`z2` как в VTMUSIC; если не выйдет — задокументировать, что полный протокол требует компаньона или перепаковки манифеста |
| Конфликт пакетов компаньона | нельзя установить вместе с настоящим Apple Music/HiBy/Kuwo/Kugou/Luna | flavors + автопроверка занятости имён в UI; вариант `self` + `music_app_white_list`/LSPosed |
| Дублирующее уведомление Яндекса | два плеера в шторке | `snoozeNotification` (компаньон), хук `inMixMusicWhitelist` (LSPosed), либо родное скрытие vivo при кооперативном пути |
| Тап по карточке открывает компаньон | OriginPlayer игнорирует `setSessionActivity` | `LaunchActivity`/`MainActivity`-редирект в Yandex Music (как ym-plus/ghost-player) |
| Пропадание/зависание карточки после паузы, «залипание» playing | сессия не переанонсируется | `announce()` (setActive false→true), `silent blip` при переходе в PLAYING (ghost-player), явный `STATE_STOPPED` при очистке |
| Фоновое убийство компаньона | островок пропадает | foreground keep-alive (stopWithTask=false, IMPORTANCE_NONE), `requestRebind`, battery unrestricted, автозапуск |
| Токен/лимиты API | 401/403, капча, отсутствие текста | device-code/QR-вход, хранение в Keystore, fallback LRCLIB/Musixmatch/NetEase, кэш и TTL, лимит параллельных запросов |
| Анти-фрод AppsFlyer/Play Integrity в Yandex Music | теоретически — пометка «неоригинальной» сборки при перепаковке | не перепаковывать APK; LSPosed-хуки на framework API и без изменения подписи |
| Юридический/аккаунтный риск | моды Яндекса противоречат пользовательскому соглашению (прямо пишет автор ym-plus); токен — чувствительные данные | не логировать токен, не встраивать ключи/токены в APK, предупреждение пользователю, использование только со своим аккаунтом |

### 5.5 Что нельзя проверить без устройства (список для первого запуска)

1. Версию и наличие классов `com.vivo.musicwidgetmix` (`s4.m0`/`w6.v0`/`x7.v0`, `utils.d.e`, `n0`, `c3/z2`, `xc.c`) и `VivoNotiMixMusicController` на конкретной прошивке.
2. Работает ли официальное «音源应用管理» (OriginOS 7) или `music_app_white_list` (6.2+) для `ru.yandex.music`.
3. Что реально лежит в `MediaMetadata`/extras/`PlaybackState` Яндекса в рантайме: `MEDIA_ID` (настоящий trackId или нет), `RATING`, `like_state`, `customActions` (`actionLike`/`actionUndoLike`), `artworkUri` (размер/доступность).
4. Принимает ли `musicwidgetmix` `support_event`/`lrc_change`/`RATING` по универсальному пути `z2` (без `support.service` в манифесте Яндекса) и достаточно ли объявления action'а в компаньоне для полного «кооперативного» протокола.
5. Есть ли у `MediaLibraryService` Яндекса полезное browse-дерево (плейлисты/избранное) и что возвращают `media_browser_root_id`/`media_suggested_browser_root_id`.
6. Нужны ли на конкретной прошивке «silent blip», `MediaStyle`-уведомление, скрытие уведомления Яндекса, ремонт двойного островка.
7. Логин/токен-флоу Яндекса в клоне/компаньоне (и тем более в перепакованном APK) — не проверялось; для компаньона логин не нужен, токен вводится отдельно.

---

## 6. Источники

**Локальные материалы проекта**
- `yandex-music-apk/README.md`, `yandex-music-apk/base.apk` (+ splits): `aapt2 dump badging/xmltree`, `apksigner verify --print-certs`, JADX-дамп (в temp), извлечённые dex.
- `vivo-miniplayer/docs/vivo-island.md`, `vivo-miniplayer/README.md` (шпаргалка по протоколу `vivomusicmix.*`).
- `analysis/sources/` — скачанные исходники и дампы: `islandfix/`, `oritweaks/`, `lyrics/`, `origin-isle/`, `origin-ghost-player/`, `ym-plus/`, `vtmusic/`, `ymmod/`, `yamusiclsposed/`, `ya-manifest.xmltree.txt`, `ya-jadx/Media3LibraryService.java`.

**Обходы белого списка / протокол атомного плеера**
- https://github.com/000896979/vivo-islandfix — README, `app/src/com/islandfix/module/IslandFix.java`, `docs/方案与验证.md`
- https://github.com/kailashrs/OriTweaks — README, `media/IslandMusicHooks.kt`, `media/IslandNotificationHooks.kt`, `core/Features.kt`
- https://github.com/7tattoo/vivo-car-atomic-lyrics — README, `SKILL.md`, `references/protocols.md`, `whitelist-packages.md`, `favorite-playlist.md`, `card-cover.md`, `projects.md`, `find-hook-points.md`, `smali-rules.md`, `bridge-template.java`
- https://github.com/xkkabishou/VTMUSIC — `AGENTS.md`, `xposed/hooks/{MusicWidgetMixHook,FreeMusicSideHook,IslandMediaHook,MusicIslandHook}.kt`, `protocol/*`, `island/*`; https://modules.lsposed.org/module/io.github.xkkabishou.vtmusic
- https://github.com/Allvoid/arsound — `extensions/.../player/VivoPlayerList.java`, `VivoMusicCard.java`, `VivoHintScreen.java`, `patches/.../VivoMusicCardPatch.kt`, README
- https://github.com/LuoQiXiShiShen/iQOO13-OriginOS5-Modules/tree/main/lsposed-modules/saltisland

**Yandex Music под OriginOS**
- https://github.com/Noname4456/ym-plus — `README.md`, `android/src/ymbridge/{BridgeService,IslandMirror,Lyrics,BrowserService,MainActivity,LaunchActivity}.java`, `AndroidManifest.xml.in`, `build.sh`; releases v2.1–v3.0
- https://github.com/fvhde/origin-ghost-player — `README.md`, `docs/DEV.md`, `MediaProbeListener.kt`, `NowPlayingNotification.kt`, `KeepAliveService.kt`, `SuperXGrant.kt`, `AndroidManifest.xml`, `app/build.gradle.kts`
- https://github.com/ciastekk658/origin-island-mimic — README
- https://github.com/EchoMusicApp/Echo-Music/blob/main/app/build.gradle.kts
- 4pda: [Vivo X200 Ultra, пост #14907 (05.11.2026)](https://4pda.to/forum/index.php?showtopic=1098336&st=14900), [iQOO Neo 9 (смена пакета через Apktool M)](https://4pda.to/forum/index.php?showtopic=1077749&st=8700), [iQOO Neo 9 / Neo 10 («Способ НЕ работает с любыми модами на Yandex Music»)](https://4pda.to/forum/index.php?showtopic=1077749&st=8740)
- Reddit r/Vivo: [Origin Island is wonderful](https://www.reddit.com/r/Vivo/comments/1oozfr9/origin_island_is_wonderful/) (Apktool M → quick edit → package name)
- OriginOS 7 «音源应用管理»: [Sina / OriginOS (20.10.2026)](https://sina.cn/news/detail/5356163077505863.html), [Sina / 数码小仄 (23.09.2026)](https://sina.cn/news/detail/5346364167031371.html)

**SuperX / альтернативные пути (без атомного плеера)**
- https://github.com/cameleonnbss/originos-toolkit — README, `docs/ORIGINISLAND.md`, `service/OriginIslandSender.kt`, `core/IslandRecast.kt`
- https://github.com/fvhde/origin-isle — README, `docs/PROTOCOL.md`, `docs/DEV.md`, `cards/MediaCard.kt`, `service/MediaControlReceiver.kt`

**Yandex Music: моды/токен/API**
- https://github.com/egorcekk/ymmod — README, `api/Api.java`, `net/Rewriter.java`, `Hook.java`
- https://github.com/Xposed-Modules-Repo/io.github.windyx0.yamusiclsposed — `MainHook.kt` (перехват `Authorization: OAuth …`)
- https://github.com/MarshalX/yandex-music-api — `_client/likes.py`, `_client/playlists.py` (эндпоинты лайков/плейлистов)
- https://github.com/acherkashin/yandex-music-open-api — `src/yandex-music.yaml` (`/users/{userId}/likes/tracks`, `/tracks/{trackId}/lyrics`, `/users/{userId}/playlists/list`, `/users/{userId}/playlists/{kind}`)
- https://github.com/jrfrigat/YandexMusic/blob/main/docs/articles/en/authentication.md — OAuth implicit URL, device-code
- https://github.com/lappi/yandex-music-mcp/blob/master/yandex_music_mcp/get_token.py — device-code flow (`client_id`, `client_secret` endpoint)
- https://github.com/trudenboy/ma-provider-yandex-music/blob/dev/docs/configuration.md — QR/Device Code/ручной токен, обновление сессии

**Декомпиляция Yandex Music 2026.12.2 (JADX, temp-каталог `ya-jadx-all`)**
- `com/yandex/music/shared/lyrics/LyricsHttpApi.java`, `com/yandex/music/shared/lyrics/api/e.java` (HMAC), `defpackage/k9m.java` (форматы TEXT/LRC/RICH_JSON), `defpackage/j9m.java` (`downloadUrl`)
- `defpackage/lqe.java` (extras метаданных), `defpackage/z0b0.java` (сборка `MediaMetadata`: artworkUri, heart-rating, extras), `defpackage/aia.java` (`like_state`), `defpackage/ve9.java` (custom actions), `defpackage/mpm.java` (кастомные команды `ru.yandex.music.action.*`), `defpackage/qwm.java` / `androidx/media3/session/j.java` (`ADD_LIKE`/`REMOVE_LIKE`, `com.yandex.music.session.MEDIA_ID`), `defpackage/wom.java` (обёртка `MediaSession3Wrapper`, `MediaLibraryService`)
- `com/yandex/music/shared/network/repositories/retrofit/LikesDislikesApi.java`, `UsersPlaylistApi.java`, `ru/yandex/music/api/PlaylistApi.java`, `defpackage/jl40.java`, `hl40.java` (DTO лайка)
