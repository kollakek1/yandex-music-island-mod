# Архитектура мода и автопатчера

## 1. Цель и ограничения

- Взять официальный universal APK Яндекс Музыки из RuStore (`ru.yandex.music`), переименовать в
  один из совместимых пакетов из `config.variants` (основной — `com.apple.android.music`; также
  `com.spotify.music`, `cn.kuwo.player`, `com.luna.music`), переподписать dev-ключом и добавить
  интеграцию с атомным плеером OriginOS 7 (Android 17) без root/LSPosed.
- Мод привязан к `versionCode 24026621` (`2026.12.2`). Имена классов обфускации (`ixm`, `hxm`,
  `twm`, `b14`, `qwm`, `exm`, `zwm`, `r4a`, `rs2`, ...) и сигнатуры методов фиксированы для этой
  версии; при обновлении upstream автопатчер должен явно упасть на несовпавшем anchor'е.

## 2. Идентификаторы

| Что | Значение |
|---|---|
| upstream package | `ru.yandex.music` |
| upstream appId в RuStore | `303463871` |
| mod package | `<variant.modPackage>` из `config.variants`: `com.apple.android.music` (`apple`, основной), `com.spotify.music` (`spotify`), `cn.kuwo.player` (`kuwo`), `com.luna.music` (`luna`) |
| accountType Passport | `com.yandex.passport.wl.<variant.accountSuffix>` (для `apple` — `com.yandex.passport.wl.apple`) |
| sync authority | `com.yandex.passport.sync.<variant.modPackage>` (для `apple` — `com.yandex.passport.sync.com.apple.android.music`) |
| passport scheme | `<variant.modPackage>.passport` (для `apple` — `com.apple.android.music.passport`) |
| vivo action | `com.vivo.musicwidgetmix.support.service` |
| MediaLibraryService | `com.yandex.music.shared.media.session.session.Media3LibraryService` |

Значения `<variant.*>` берутся из выбранного варианта `--variant <tag>`; по умолчанию
используется основной вариант `variants[0]` (`apple`).

## 3. Smali-патчи

### 3.1 Core (`helper`, `apply-core-patches.ps1`)

| Файл | Метод | Что делает |
|---|---|---|
| `smali/ixm.smali` | `<init>(Lhxm;)V` | вызывает `IslandPatch.onBuildMetadata(hxm)` — добавляет `vivomusicmix.media.metadata.support_event=4095L` и `vivomusicmix.media.metadata.LOOP_MODE` в `hxm.H` и зеркалит рейтинг `hxm.j=hxm.i` |
| `smali_classes2/twm.smali` → `smali_classes8/` | `<init>(...)V` | перед `return-void` вызывает `IslandPatch.onSessionCreated(this)`; файл переносится в `smali_classes8`, чтобы освободить `method_ids` в `classes2` |
| `smali_classes3/b14.smali` → `smali_classes8/` | перед `const-string v2, "Authorization"` в OAuth-блоке | вызывает `IslandPatch.onAuthHeader(v1)` — перехватывает OAuth-токен; переносится в `smali_classes8` |
| `smali/zom.smali` | сборка `yom.e` (available player commands) | снимает условное отключение команды 15 (`COMMAND_SET_REPEAT_MODE`) — repeat всегда доступен контроллерам |
| `smali_classes2/t2n.smali` | `n(Ljava/lang/String;Landroid/os/Bundle;)V` | в начале вызывает `IslandPatch.onVivoCustomAction(action, extras)`: перехватывает `vivomusicmix.media.action.PLAY_MODE` до фильтра session-команд |

`classes2`/`classes3` в исходном APK содержат ровно 65536 `method_ids`; добавление вызовов в них
переполняет пул методов DEX. Поэтому `twm` и `b14` собираются вместе с `IslandPatch` и
`IslandBrowse` в новый `classes8.dex` (d8).

### 3.2 Browse (`IslandBrowse`, `apply-browse-patches.ps1`)

| Файл | Метод | Делегирует в |
|---|---|---|
| `smali_classes2/qwm.smali` | `b(Lu0n;Lswm;)Lwkk;` | `IslandBrowse.onGetLibraryRoot` |
| | `e(Ltwm;Lu0n;Ljava/lang/String;)Lkji;` | `IslandBrowse.onGetItem` |
| | `c(Ltwm;Lu0n;Ljava/util/List;)Lu1l;` | `IslandBrowse.onAddMediaItems` |
| `smali_classes2/exm.smali` | `H(Lu0n;Ljava/lang/String;ILswm;)Lu1l;` | `IslandBrowse.onGetChildren` |
| | `J(Lu0n;Ljava/lang/String;Lswm;)Lkji;` | `IslandBrowse.onSubscribe` |

Трамплины добавляют один `.locals`-регистр (`{R}`) и возвращают результат, если он не `null`;
иначе управление уходит в оригинальный код Яндекса (Android Auto allowlist не ломается).
`IslandBrowse.isVivoCaller(pkg)` = пакет непустой и не входит в allowlist Android Auto.

Дерево browse:

- `yandex_music_root` → 4 папки: `vivomusicmix_current_list`, `vivomusicmix_favorite_list`,
  `vivomusicmix_local_list`, `yandex_island_playlists`.
- `vivomusicmix_current_list` — текущая очередь плеера (`twm.f().W()`), fallback — текущий трек.
- `vivomusicmix_favorite_list` — API `/users/{uid}/playlists/3?rich-tracks=true` (fallback
  `/users/{uid}/likes/tracks`), `HeartRating(true)`. Загрузка в отдельном `LIKED_EXECUTOR`:
  ожидание токена до 6 с, увеличенные таймауты и повтор запроса, ошибки не кэшируются как
  пустой список, последний успешный список отдаётся как stale-while-error, прогрев идёт по
  `onSubscribe(FAVORITE_LIST_ID)` и `onGetLibraryRoot`.
- `vivomusicmix_local_list` — реально скачанные треки из локальной БД
  (`tracks_cache_mirror.is_permanent = 1`, элементы `island:dl:<trackId>`, см. §3.5).
- `yandex_island_playlists` → папки `island:playlist:<owner>:<kind>` → треки
  `island:track:<trackId>`.
- Клик по треку в списке (`onAddMediaItems`) обрабатывается нативно, без запуска activity:
  - элемент текущей очереди (`Playlist`) → поиск индекса в `nwm`-таймлайне и
    `xls.d0(index, TIME_UNSET)` + `xls.L(true)` (`SetQueuePositionCommand` + `PlayCommand`);
  - `island:track:<id>` из «Мне нравится»/плейлиста → если трек уже в очереди, seek по индексу;
    иначе запуск очереди через штатный playback control (`kr0(m67(owner, kind), false)` →
    `ezj(q3n, kr0, null, 7)` → `vca0.w(q3n.c, ...)`), затем ожидание появления `trackId` в
    таймлайне и seek/play;
  - `island:playlist:<owner>:<kind>` → запуск очереди плейлиста тем же путём;
  - `island:dl:<trackId>` из Download list → `IslandDownloads.playDownloaded(trackId)`: нативный
    запуск очереди скачанных треков через playback control (`lr0(position, List<Track>, true)` →
    `ezj(q3n, lr0, null, 7)` → `vca0.w(q3n.c, ...)`); `Track` собирается из метаданных локальной
    БД (название, исполнители, альбом, длительность, обложка; `wr40.e` — только fallback); при
    неудаче — deeplink `https://music.yandex.ru/track/<id>` через `UrlActivity` (`launchTrack`);
  - deeplink `https://music.yandex.ru/track/<id>` через `UrlActivity` (`ytrack:`/`island:track:`
    без контекста) остался только резервным fallback (в фоне Android 17 может блокироваться BAL).

Сетевые списки отдаются асинхронно (`a100.o()` + executor), чтобы не блокировать Media3Looper.

### 3.3 Repeat / режим петли OriginPlayer

OriginPlayer (`com.vivo.musicwidgetmix`, `CooperateController`) не вызывает стандартный
`TransportControls.setRepeatMode()`. Вместо этого:

- текущий режим читается из `MediaMetadataCompat` extra `vivomusicmix.media.metadata.LOOP_MODE`
  (int: `1` = Repeat all, `2` = Repeat one, `3` = Shuffle);
- клик по `iv_loop_mode` циклит `1 → 2 → 3 → 1` и отправляет кастомное действие
  `vivomusicmix.media.action.PLAY_MODE` с тем же ключом (`MediaControllerCompat.sendCustomAction`).

Обработка в моде:

1. `t2n.n(action, extras)` (legacy MediaSession stub Media3) перехватывает действие через
   `IslandPatch.onVivoCustomAction` до проверки session-команд (`r45.I`), иначе неизвестное
   действие отбрасывается.
2. `IslandPatch` маппит режим (`1 → REPEAT_MODE_ALL(2)`, `2 → REPEAT_MODE_ONE(1)`,
   `3 → REPEAT_MODE_OFF(0)`) и на session looper вызывает `lns.w0(int)` (`SessionPlayerAdapter`).
3. Тикер (каждые 750 мс) читает фактический `lns.f()`; при изменении обновляет
   `ixm.I["vivomusicmix.media.metadata.LOOP_MODE"]` текущего `MediaItem` и форсирует
   `r2n.E()` (`r2n.a = null` → `hjk.o()` → `j1n.K()` → `MediaSession.setMetadata()`), чтобы
   OriginPlayer получил `onMetadataChanged` и обновил иконку.
4. `zom.smali` дополнительно всегда оставляет `COMMAND_SET_REPEAT_MODE` в `yom.e`.

### 3.4 Legacy-гейты (`apply-legacy-gates.ps1`)

vivo (`com.vivo.musicwidgetmix`) подключается к сервису как к legacy `MediaBrowserService`
(`hqm/gqm` → `zwm.e/f/g` → `r45.H(controller, commandCode)`). Media3 проверяет наличие
session-команд у контроллера ещё до вызова колбэков:

| Код | Команда | Файл/метод | Симптом без обхода |
|---|---|---|---|
| 50000 (`0xc350`) | `LIBRARY_GET_LIBRARY_ROOT` | `zwm.e` (обе ветки) | `No root for client com.vivo.musicwidgetmix`, пустая карточка |
| 50001 (`0xc351`) | `LIBRARY_SUBSCRIBE` | `r4a.run` | подписка не проходит |
| 50003 (`0xc353`) | `LIBRARY_GET_CHILDREN` | `rs2.run` | `Failed to get lists / Network or data error` |
| 50004 (`0xc354`) | `LIBRARY_GET_ITEM` | `r4a.run` | `onGetItem` не вызывается |

Патч заменяет проверки на безусловный переход (с маркерами `# island: skip ...`). В активной
ветке `zwm.e` (`exm.I == null`) `onGetRoot` идёт через `rs2` case 4 → `exm.I` → `qwm.b`.

### 3.5 Download list (`vivomusicmix_local_list`)

- `LOCAL_LIST_ID` (`vivomusicmix_local_list`) в `IslandBrowse.onGetChildren` отдаёт реально
  скачанные треки из локальной базы Яндекс Музыки (`tracks_cache_mirror.is_permanent = 1`)
  через helper `IslandDownloads`; элементы списка — `island:dl:<trackId>`.
- `IslandDownloads` читает локальную БД приложения (`ymusic.sqlite_<account>`, `tracks_cache_mirror`
  + `track_view`/`track`/`artist_track`/`album_track`/`album`/`playlist_track`) без сети и кэширует
  список на 5 с.
- Запуск скачанного трека — нативный: `playDownloaded` строит очередь из всех скачанных треков
  (настоящие `ru.yandex.music.data.audio.Track` с названием/исполнителями/альбомом/длительностью/
  обложкой из БД, `lr0(position, tracks, true)` → `ezj(q3n, lr0, null, 7)` → `vca0.w`), без
  Activity и BAL; резервный fallback — deeplink `UrlActivity` (`IslandBrowse.launchTrack`).
- Настроек мода, выбора плейлиста, «Моей волны» и UI-хука `e4f` нет.

## 4. Сборка APK

1. `apktool d` исходного universal APK RuStore → smali-дерево (`smali`, `smali_classes2..7`).
2. `patcher/patch-smali.mjs` применяет все три набора патчей (идемпотентно, по маркерам).
3. `smali assemble -a 28` для `smali`, `smali_classes2`, `smali_classes3` → `classes.dex`,
   `classes2.dex`, `classes3.dex`. Флаг `-a 28` обязателен: `-a 35` даёт DEX 041 с
   `header_size=112`, который Android 17 отвергает.
4. `javac` (helper + browse + stub-зависимости) + `smali assemble` для moved smali +
   `d8 --min-api 32` → один `classes8.dex`.
5. `DirectModTool build-base`:
   - бинарно патчит `AndroidManifest.xml` (package → `<variant.modPackage>`, 11 authorities,
     удаление 2 чужих `<permission>`-деклараций, добавление vivo action в `Media3LibraryService`);
   - заменяет `classes.dex`, `classes2.dex`, `classes3.dex`, добавляет `classes8.dex`;
   - остальные записи (classes4–7, libs, ресурсы) копирует байт-в-байт.
6. Compat на едином APK (порядок важен; значения берутся из выбранного `--variant`, по умолчанию
   `variants[0]` = `apple`):
   - `axml-replace.mjs`: passport scheme `<variant.modPackage>.passport`, magic-link, подписи
     Accounts/LoginSDK/SSO;
   - `arsc-tool.mjs --pkg <variant.modPackage>` + замена sync authority
     `com.yandex.passport.sync.ru.yandex.music` → `com.yandex.passport.sync.<variant.modPackage>`;
   - `arsc-tool.mjs --pkg <variant.modPackage>` + замена accountType
     `com.yandex.passport` → `com.yandex.passport.wl.<variant.accountSuffix>` (для `apple` —
     `com.yandex.passport.wl.apple`);
   - `dex-sigcheck-patch.mjs`: обход проверки подписи Passport в `classes.dex`.
7. `zipalign -P 16 -f 4` → `apksigner sign` (v1+v2+v3, v4 off) → проверки `apksigner verify`,
   `zipalign -c`, `aapt2 dump badging`.

## 5. RuStore API (проверено)

- `POST https://api.rustore.ru/v1/secure/nonce` с device-заголовками → `{nonce}`.
- Подпись: `base64(HMAC-SHA256(KEY, base64decode(nonce) || CERT))`, где
  `KEY = base64("K+eeiCbnVFnZ71KEVal0g5siHaX6v6drh8upeLgEPoU=")`,
  `CERT = base64("Zh8ggo73gN4LebxZ8mowhkMWNV8w5Pkc+hSiB5GDmRQ=")`.
- `GET https://backapi.rustore.ru/applicationData/overallInfo/ru.yandex.music` с заголовком
  `X-Client-Signature` → `body.versionName`, `body.fileSize`, `body.appId`, `body.whatsNew` —
  changelog версии из RuStore. `check-rustore.mjs --whats-new-file` сохраняет его, а
  `release-notes.mjs` включает в тело релиза (раздел «Что нового в Яндекс Музыке (RuStore)»).
- `POST https://backapi.rustore.ru/v3/showcase/apps/download-link` с JSON
  `{"appId":303463871,"firstInstall":true}` → `versionCode`, `versionId`,
  `downloadUrls:[{url,size,hash}]`.
- Для universal APK URL заканчивается на `.zip` (контейнер); APK лежит рядом с тем же именем
  `.apk` (размер больше). Патчер скачивает `.apk`.

## 6. Passport / переименование

- `accountType` `com.yandex.passport.wl.<variant.accountSuffix>` (для `apple` —
  `com.yandex.passport.wl.apple`) проходит валидацию Passport (префикс `com.yandex.passport.wl`) и
  не конфликтует с `com.yandex.passport`, занятым Яндекс Go. `com.yandex.passport.kugou`
  считается debug-типом и приводит к `System.exit(0)`.
- Проверка подписи Passport в `classes.dex` обходится бинарным патчем (`dex-sigcheck-patch.mjs`);
  строка sync authority в `resources.arsc` заменяется на
  `com.yandex.passport.sync.<variant.modPackage>` (для `apple` —
  `com.yandex.passport.sync.com.apple.android.music`).
- Пакеты `com.kugou.android` и `com.hiby.music` не подходят: OriginOS считает их
  кооперативными плеерами и не создаёт обычный MediaSession-контроллер (пустой островок). Они
  перечислены в `config.json` → `excludedPackages` и запрещены валидацией `patcher/config.mjs`.
  Рабочие варианты (`apple`, `spotify`, `kuwo`, `luna`) описаны в `config.variants`.
