# IslandBrowse — browse-дерево OriginOS Island для прямого мода Яндекс Музыки 2026.12.2

Зона: `work/direct-mod/browse/`. Ничего вне этой папки не изменялось; `yandex-music-apk/` только читался.

Класс `com.kolla.ymisland.IslandBrowse` подменяет для OriginOS Island (vivo) библиотечные колбэки
Яндекс Музыки: корень, списки «Сейчас играет» / «Мне нравится» / «Локальное» / «Плейлисты»,
плейлисты и треки, а также клик по элементу (запуск воспроизведения). Android Auto и прочие
allowlist-клиенты Яндекса продолжают получать штатное дерево.

```
work/direct-mod/browse/
├── README.md
├── src/com/kolla/ymisland/IslandBrowse.java     # Java 8, только android.jar + org.json + рефлексия
├── apply-browse-patches.ps1                     # идемпотентный smali-патч exm.smali / qwm.smali
├── build-browse.ps1                             # javac (+ -Test) + d8 → out/island-browse.dex
├── test-patches.ps1                             # патч копии exm/qwm + идемпотентность + smali assemble
├── test-stub/com/kolla/ymisland/IslandPatch.java # ЗАГЛУШКА для JVM-тестов (в dex НЕ входит)
├── test/com/kolla/ymisland/BrowseUnitTest.java   # 103 проверки чистой логики
├── test-libs/json-20240303.jar                  # настоящий org.json для JVM-тестов (в dex не идёт)
├── out/island-browse.dex                        # готовый dex (только com.kolla.ymisland.IslandBrowse*)
└── build/                                       # артефакты сборки/тестов/логи
```

---

## 1. Публичные точки входа (для smali-трамплинов)

Все методы — `public static`, принимают/возвращают `Object` (обфусцированные типы только через рефлексию).
`null` = «запрос не наш», smali-трамплин проваливается в оригинальный код Яндекса.

| Java-сигнатура | Точный smali-дескриптор | Что возвращает |
|---|---|---|
| `Object onGetLibraryRoot(Object u0n, Object swm)` | `onGetLibraryRoot(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;` | `wkk` (type 2, наш корневой `zvm`) для не-allowlist вызывающего; иначе `null` |
| `Object onGetItem(Object twm, Object u0n, String mediaId)` | `onGetItem(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/String;)Ljava/lang/Object;` | `kji` (`lda.C(wkk)`, type 2) для наших mediaId; иначе `null` |
| `Object onGetChildren(Object u0n, String parentId, int page, Object swm)` | `onGetChildren(Ljava/lang/Object;Ljava/lang/String;ILjava/lang/Object;)Ljava/lang/Object;` | `u1l`: `kji` (мгновенный список) или `a100` (сетевой, заполняется в фоне); для чужих parentId — `null` |
| `Object onSubscribe(Object u0n, String parentId, Object swm)` | `onSubscribe(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/Object;)Ljava/lang/Object;` | `kji` (`lda.C(wkk)` type 1, успех подписки) для наших parentId; иначе `null` |
| `Object onAddMediaItems(Object twm, Object u0n, List<?> items)` | `onAddMediaItems(Ljava/lang/Object;Ljava/lang/Object;Ljava/util/List;)Ljava/lang/Object;` | `u1l` (`lda.C(new ArrayList())`) после запуска deeplink; для чужих mediaId — `null` |
| `void clearCaches()` | `clearCaches()V` | сброс in-memory кэшей (опционально) |

Типы параметров в smali-вызовах:
- `u0n` — `Lu0n;` (ControllerInfo), `swm` — `Lswm;` (LibraryParams), `twm` — `Ltwm;` (обёртка MediaLibrarySession), `List` — `Ljava/util/List;` (`ArrayList<zvm>`).
- Java-сигнатуры принимают `Object`, поэтому в smali передаются исходные регистры без изменений.

Класс самодостаточен: он **не компилируется** против helper-классов. К `IslandPatch` обращается по рефлексии:
- `getToken()` → OAuth-токен без префикса `OAuth ` (используется в `Authorization: OAuth <token>`);
- `getUid()` → uid, если helper уже его получил (опционально; если пусто — `IslandBrowse` сам сходит в `/account/status`);
- `getAppContext()` → `Context` (для deeplink);
- `getSessionWrapper()` → `twm` (fallback: статическое `twm.c[""]`).

---

## 2. Smali-патчи (`apply-browse-patches.ps1`)

Патчатся **два файла** (не пересекаются с `apply-core-patches.ps1` helper-а: `ixm`, `twm`, `b14`):

| Файл | Метод | Трамплин |
|---|---|---|
| `smali_classes2/exm.smali` | `H(Lu0n;Ljava/lang/String;ILswm;)Lu1l;` (onGetChildren) | `IslandBrowse.onGetChildren(p1..p4)`; `if-eqz` → оригинал; `check-cast Lu1l;` → `return-object` |
| `smali_classes2/exm.smali` | `J(Lu0n;Ljava/lang/String;Lswm;)Lkji;` (Media3 subscribe) | `IslandBrowse.onSubscribe(p1..p3)`; `check-cast Lkji;` |
| `smali_classes2/qwm.smali` | `b(Lu0n;Lswm;)Lwkk;` (onGetLibraryRoot) | `IslandBrowse.onGetLibraryRoot(p1,p2)`; `check-cast Lwkk;` |
| `smali_classes2/qwm.smali` | `e(Ltwm;Lu0n;Ljava/lang/String;)Lkji;` (onGetItem / legacy subscribe-resolve) | `IslandBrowse.onGetItem(p1..p3)`; `check-cast Lkji;` |
| `smali_classes2/qwm.smali` | `c(Ltwm;Lu0n;Ljava/util/List;)Lu1l;` (onAddMediaItems) | `IslandBrowse.onAddMediaItems(p1..p3)`; `check-cast Lu1l;` |

Как устроена вставка:
- В начале метода после `.locals N` → `.locals N+1`; новый scratch-регистр `vN` (проверяется, что исходный код его не использует).
- Вызов идёт через **`invoke-static/range {p1 .. pN}`**, а не `invoke-static {p1, p2, …}`: после увеличения `.locals` параметры `p*` имеют индекс > v15, а 35c-формат `invoke-static {…}` допускает только v0..v15. `/range` работает, т.к. параметры contiguous.
- Пример для `exm.H`:

```smali
.method public final H(Lu0n;Ljava/lang/String;ILswm;)Lu1l;
    .locals 36
    invoke-static/range {p1 .. p4}, Lcom/kolla/ymisland/IslandBrowse;->onGetChildren(Ljava/lang/Object;Ljava/lang/String;ILjava/lang/Object;)Ljava/lang/Object;
    move-result-object v35
    if-eqz v35, :island_browse_H_orig
    check-cast v35, Lu1l;
    return-object v35
:island_browse_H_orig
    # ... оригинал без изменений ...
```

Идемпотентность: маркер `Lcom/kolla/ymisland/IslandBrowse;->on…` в теле метода — повторный запуск печатает `already` и файл не трогает.

Почему именно эти методы:
- Media3-путь (`p4n` → `d4n`/`g4a`/`x3n`): `exm.I` → `qwm.b`; `exm.H`; `qwm.e`; `exm.J` (subscribe); `j.w` → `qwm.c` (onAddMediaItems).
- Legacy `MediaBrowser`-путь (`zwm` = `MLSLegacyStub`): `onGetRoot` → `qwm.b`; `onLoadChildren`/subscribe (`rs2`) → `exm.H` и `exm.J`; legacy subscribe `exm.K` → `qwm.e`; `playFromMediaId` (`t2n.y` → `f0` → `eqf`) → `j.w` → `qwm.c`.
- `qwm.a` (allowlist) **не патчится**: наши обработчики отвечают до проверки `qwm.a`, а Android Auto (`gearhead` и др. allowlist-пакеты) как и раньше получает штатное дерево Яндекса.

### Применение

```powershell
# 1) копия apktool-дерева (где лежат smali, smali_classes2, …)
# 2) core-патчи helper-а (ixm/twm/b14)
powershell -File work\direct-mod\helper\apply-core-patches.ps1  <apktool-copy>
# 3) browse-патчи (exm/qwm)
powershell -File work\direct-mod\browse\apply-browse-patches.ps1 <apktool-copy>
# 4) сборка dex-а: helper + IslandBrowse в один classes8.dex
powershell -File work\direct-mod\helper\build-helper.ps1 -Sources ..\browse\src
#    (либо отдельный dex: work\direct-mod\browse\out\island-browse.dex → stage\base\classes<N>.dex)
```

`apply-browse-patches.ps1` также умеет всё, что нужно для проверки: `test-patches.ps1` копирует
`exm.smali`/`qwm.smali` из `yandex-music-apk/decompiled/apktool` в `build/test-smali`, патчит, проверяет
идемпотентность и собирает dex через `tools/smali` (`assemble -a 35`).

---

## 3. Что реализовано

### 3.1 Дерево

| mediaId | Тип | Содержимое |
|---|---|---|
| `yandex_music_root` | папка (корень) | 4 папки ниже; extras: `android.media.browse.CONTENT_STYLE_BROWSABLE_HINT=1`, `…PLAYABLE_HINT=1` (как в `ve00.a`) |
| `vivomusicmix_current_list` | папка | очередь из `twm.f().W()` (`nwm`): `h()` → размер, `m(i, new v040(), 0)` → `v040.b` (`zvm`); если очередь пуста — текущий `lns.L0()` |
| `vivomusicmix_favorite_list` | папка | «Мне нравится» через API (ниже) |
| `vivomusicmix_local_list` | папка | пустой список (v1) |
| `yandex_island_playlists` | папка | плейлисты пользователя (папки `island:playlist:<owner>:<kind>`) |
| `island:playlist:<owner>:<kind>` | папка | треки плейлиста (`island:track:<trackId>`) |
| `island:track:<trackId>` | playable-элемент | трек; `onGetItem` отдаёт его из кэша `TRACKS` (или заглушку «Аудиозапись» с тем же mediaId) |

Алиасы: для не-allowlist вызывающего (`isVivoCaller`) `media_browser_root_id` и
`media_suggested_browser_root_id` трактуются как `yandex_music_root` (в `onGetLibraryRoot` они не важны,
в `onGetItem`/`onGetChildren`/`onSubscribe` — поддерживаются). Для allowlist-пакетов (Android Auto: `com.google.android.projection.gearhead`,
`…wearable.app`, `…autosimulator`, `…googlequicksearchbox`, `…carassistant`, `com.yandex.music.sdk.demo`)
эти id уходят в оригинал (`null`) — штатное дерево Яндекса не ломается.

`isVivoCaller(pkg)` = `pkg` непустой и **не** входит в allowlist Android Auto (штатный `qwm.a` всё равно
возвращает `-6` всем, кроме allowlist, поэтому «наше дерево вместо ошибки -6» безопасно и не зависит от
точного имени пакета хоста vivo на конкретной прошивке). Пакет вызывающего логируется один раз на пакет.

### 3.2 Элементы

- **Папка**: `folderZvm(mediaId, title, subtitle, iconUrl, extras)` → `hxm`: `a=e=title`, `f=subtitle`,
  `q=TRUE`, `r=FALSE`; `→ ixm → zvm(mediaId, qvm.p, null, new uvm(new tvm()), ixm, wvm.d)`.
- **Трек из API**: `trackZvm(t)` → `hxm`: `a/e=title`, `f=b=d=artist`, `c=album`, `h=durationMs`,
  `m=Uri(coverUrl)` (https ~460px), `i=j=izh(liked)` (HeartRating), `q=FALSE`, `r=TRUE`,
  extras: `support_event=4095L`, `com.yandex.music.media.metadata.duration`, `like_state`,
  `like_support`, `dislike_support`, `island.track_id`, `island.album_id`.
  mediaId = `island:track:<trackId>`.
- **Элементы очереди** (`vivomusicmix_current_list`): исходный `zvm` из `nwm.m(...).b` (его `ixm`
  обычно без `q/r`) копируется в новый `hxm` (`copyIxmToHxm`: поля `a..G` как есть, `ixm.I→hxm.H`
  (extras), `ixm.H→hxm.G`, `ixm.J→hxm.I`), затем `q=FALSE`, `r=TRUE`, extras копируются
  (`new Bundle`), добавляются `support_event=4095L`, `duration` (если нет) и `island.track_id`.
  mediaId сохраняется исходный (`"1"`, `"2"`, … — синтетические id очереди Яндекса). Новый `zvm` с
  тем же mediaId и новым `ixm`; исходные объекты не мутируются.
- `wkk.c(aki.r(list), swm)` валидирует каждый элемент (`wkk.d`: непустой mediaId, `ixm.q/r != null`);
  любая ошибка → пустой список (исключение не уходит в Media3).

### 3.3 Сеть и кэш

Токен: `IslandPatch.getToken()`. Если токен пуст → «Мне нравится», «Плейлисты» и треки плейлистов
возвращают пустой список без ошибки и **не** кэшируются (как только helper перехватит токен, следующий
запрос сходит в сеть).

HTTP: `HttpURLConnection`, connect 1800 мс, read 2800 мс, заголовки `Authorization: OAuth <token>`,
`X-Yandex-Music-Client: YandexMusicAndroid/24026621`, `User-Agent`, `Accept`, `Accept-Language: ru`.
Никогда не бросает исключений наружу. Выполняется **только** в фоновом single-thread executor-е
`YandexIslandBrowse` (daemon), не на Media3Looper.

| Что | Запрос(ы) | Разбор |
|---|---|---|
| uid | `IslandPatch.getUid()` → кэш → `GET /account/status` (`result.account.uid`, `result.uid`) → `GET /account/about` | цифры uid |
| «Мне нравится» | `GET /users/{uid}/playlists/3?rich-tracks=true`; если пусто/ошибка → `GET /users/{uid}/likes/tracks`, затем `?rich-tracks=true` | `result.tracks` / `result.library.tracks` / `result.items` / `result`-массив; `forceLiked=true`; дедуп по trackId |
| Плейлисты | `GET /users/{uid}/playlists?rich-tracks=false&withLikesCount=true` → fallback `GET /users/{uid}/playlists/list` | `result.playlists` / `result.items` / `result`-массив; `owner.uid` (fallback — uid пользователя), `kind`, `title`, `trackCount`/`tracksCount`, `cover.uri` |
| Треки плейлиста | `GET /users/{owner}/playlists/{kind}?rich-tracks=true` → fallback без `rich-tracks` | `result.tracks` (элементы `{"track":{…}}` или сам трек) |

Разбор трека: `id`/`realId`/`trackId` (первые цифры), `title`/`name`, `artists[].name` через `, `,
`albums[0].title/id/coverUri` (или `album`, `coverUri`, `cover(s)`), `durationMs`/`duration_ms`/`duration`×1000,
`liked`/`likeState`. Обложка нормализуется: `//…`→`https://…`, `%%`→`460x460`, `/NNNxNNN`→`/460x460`,
`http://`→`https://` (чужие схемы отбрасываются).

Кэш (in-memory `ConcurrentHashMap`, ключи включают хэш токена):

| Ключ | TTL |
|---|---|
| `uid:<token>` | 30 мин |
| `liked:<token>` | 30 с (пустой/ошибка — 10 с) |
| `playlists:<token>` | 60 с (пустой/ошибка — 10 с) |
| `playlist:<owner>:<kind>:<token>` | 60 с (пустой/ошибка — 10 с) |
| `TRACKS` (trackId → TrackInfo), `PLAYLIST_META` (owner:kind → PlaylistInfo) | без TTL, с ограничением размера (4000 / 1000) |

Лимит списков — 500 элементов (как `CollectionsKt.A0(result, 500)` в `zrz`).

### 3.4 Потоки / future

- `onGetLibraryRoot`, `onGetItem`, `onSubscribe`, `onGetChildren` для корня/очереди/локального и при
  попадании в кэш — синхронно на Media3Looper, без сети (быстрая рефлексия + построение `zvm`), возвращают
  готовый `kji` через `lda.C(wkk)`.
- `onGetChildren` для сетевых списков при промахе кэша: `a100.o()` (у `a100` нет конструктора в dex —
  только фабрика `o()`) → задача в executor → по завершении `wkk.c(aki.r(list), swm)` и `h7.l(Object)`.
  Исключение/таймаут → пустой список. Media3Looper HTTP не блокирует.
- `wkk` для item: `wkk(0, SystemClock.elapsedRealtime(), swm, null, zvm, 2)`; void: `(…, null, 1)`.

### 3.5 Клик по элементу (`onAddMediaItems`)

Штатный путь Яндекса (`qwm.c` → `v7j.w`) умеет резолвить только свои форматы (`track_playable_base_prefix_…`,
`playlist_playable_prefix_…` и т.п.) и только из кэша `cz2.a`; синтетические mediaId очереди (`"1"`,`"2"`,…)
и наши `island:*` он не резолвит (вернёт пустой список). Штатный плеер-адаптер сессии `lns` — no-op
(`lns.p0` только логирует), реальное воспроизведение запускает сам Яндекс.

Реализация в `onAddMediaItems` (нативное переключение без запуска activity и без BAL):
1. Берётся mediaId первого элемента списка.
2. Для не-allowlist вызывающего (`vivo`) элементы **текущей очереди** (`Playlist`):
   - mediaId сверяется с текущим `nwm`-таймлайном (`m(i, v040, 0).b.a`), при необходимости ищется по
     `trackIdForQueueMediaId` → `queueTrackId` (`nwm.e` → `z0b0.c` (`awm`) → `awm.f[i]` (`u8s`) →
     `u8s.a()` (`Track`) → `Track.a`);
   - вызывается `xls.d0(index, TIME_UNSET)` (`SetQueuePositionCommand`) и `xls.L(true)` (`PlayCommand`)
     — плеер Яндекса сам переключает трек; из фонового потока вызов переносится на main looper.
3. `island:track:<id>` (треки «Мне нравится» и плейлистов):
   - при построении списков `IslandBrowse` запоминает контекст трека `owner:kind`
     (`TRACK_CONTEXT`; для «Мне нравится» — `uid:3`);
   - если трек уже есть в текущей очереди — сразу seek+play по индексу;
   - иначе в executor запускается штатный playback control Яндекса: `kr0(m67(owner, kind), false)` →
     `ezj(q3n, kr0, null, 7)` → `vca0.w(q3n.c, ...)` (тот же путь, что у Android Auto), затем
     ожидание появления `trackId` в таймлайне (до ~12 с) и seek+play на нужный индекс.
4. `island:playlist:<owner>:<kind>` → запуск очереди плейлиста тем же `kr0`/`ezj`/`vca0.w`.
5. `ytrack:<id>` и `island:track:<id>` без известного контекста → резервный `launchTrack` (deeplink).
6. Иначе `null` → оригинальный `v7j.w` (Android Auto и штатные id не затронуты).

`launchTrack` (fallback): `Intent(ACTION_VIEW, https://music.yandex.ru/track/<id>)`, явный компонент
`ru.yandex.music.url.ui.UrlActivity`, `FLAG_ACTIVITY_NEW_TASK`; fallback — неявный интент с
`setPackage(ctx.getPackageName())`. На Android 17 в фоне запуск activity может блокироваться BAL,
поэтому основной путь — нативный playback control.

---

## 4. Что НЕ реализовано / ограничения

- **`notifyChildrenChanged` не вызывается** (v1): после лайка/дизлайка или появления токена уже открытый
  список сам не обновится — хост получит новые данные при следующем запросе (`onGetChildren`/повторная
  подписка), с учётом TTL кэша (30–60 с).
- **`vivomusicmix_local_list`** пуст (штатные `DOWNLOADED_*`/`i03` и история не подключены).
- **Пагинация**: `page`/`pageSize` игнорируются (в `exm.H` приходит только одно int-значение; Яндекс в `zrz`
  её тоже игнорирует). Отдаётся до 500 элементов; при `page > 0` хост получит тот же полный список.
- **Клик**: нативный seek по текущей очереди и нативный запуск очереди плейлиста/«Мне нравится» через
  playback control Яндекса; deeplink `UrlActivity` остался только резервным fallback. После запуска
  очереди плейлиста переход на выбранный трек занимает до нескольких секунд (ожидание загрузки очереди).
- Рейтинг/лайк в списке «Мне нравится» всегда `HeartRating(true)`; для треков плейлистов — из
  `liked`/`likeState` ответа API (если API не отдаёт — neutral).
- Токен зависи́т от helper-а (`b14` → `onAuthHeader`): до первого авторизованного запроса приложения
  «Мне нравится»/«Плейлисты» пустые.
- `onGetItem` для `island:track:<id>` без записи в `TRACKS` (например, после рестарта процесса) отдаёт
  заглушку с title «Аудиозапись», но с правильным mediaId (клик всё равно работает).
- `qwm.a` не патчится; `exm.K` отдельно не патчится (использует пропатченный `qwm.e`).

### 4.1 Legacy-гейты MediaBrowser (обязательно для vivo)

vivo (`com.vivo.musicwidgetmix`) подключается к `Media3LibraryService` как к legacy
`MediaBrowserService` (`hqm/gqm` → `zwm.e/f/g` → `r45.H(u0n, code)`). До вызова наших колбэков Media3
проверяет наличие session-команд у контроллера:

| Команда | Код | Где гейт | Что ломается без обхода |
|---|---|---|---|
| `LIBRARY_GET_LIBRARY_ROOT` | 50000 (`0xc350`) | `zwm.e` (обе ветки) | `No root for client com.vivo.musicwidgetmix`, карточка пустая |
| `LIBRARY_SUBSCRIBE` | 50001 (`0xc351`) | `r4a.run` | подписка не проходит |
| `LIBRARY_GET_CHILDREN` | 50003 (`0xc353`) | `rs2.run` | `Failed to get lists / Network or data error` |
| `LIBRARY_GET_ITEM` | 50004 (`0xc354`) | `r4a.run` | `onGetItem` не вызывается |

Для `com.vivo.musicwidgetmix` этих команд нет (Яндекс выдаёт библиотечные команды только Android Auto),
поэтому в `smali_classes2` снимаются проверки:
`apply-legacy-gates.ps1` (`zwm.smali`, `r4a.smali`, `rs2.smali`, идемпотентно, маркеры `# island: skip ...`).
Без него `apply-browse-patches.ps1` сам по себе не работает на устройстве: `onGetLibraryRoot`/`onGetChildren`
просто не вызываются. Актуальная рабочая сборка использует `-a 28` (DEX 039), а не `-a 35`.

---

## 5. Риски

1. **Привязка к сборке 2026.12.2 (24026621)**: имена `exm/qwm/hxm/ixm/zvm/wvm/qvm/tvm/uvm/aki/wkk/swm/lda/a100/h7/izh/v040/nwm/z0b0/awm/twm/lns` и номера методов. При обновлении приложения патч-скрипт упадёт на поиске `.method` (это ожидаемо), а `IslandBrowse` — на рефлексии (вернёт пустые списки / `null`, без краша, ошибки в logcat `YandexIslandBrowse`).
2. **`qvm` без собственного конструктора**: используется готовый статический `qvm.p` (immutable, как в `zvm.<clinit>`). `a100` без конструктора: `a100.o()` + `h7.l(Object)`.
3. **BAL (background activity launch)**: запуск `UrlActivity` из фонового сервиса на Android 14+ может быть заблокирован системой (в logcat — `Background activity launch blocked`). В bridge-версии тот же deeplink-приём работал на целевом устройстве; для прямого мода это главный пункт проверки на устройстве.
4. **Валидация `wkk.d`**: любой элемент без `ixm.q/r` или с пустым mediaId валит `wkk.c`; все ошибки перехватываются и превращаются в пустой список (риск — «тихий» пустой список, диагностируется по logcat).
5. **Bundle**: extras исходных `ixm` не мутируются (copy-on-write в `new Bundle`); helper-хук `ixm.<init>` дополнительно копирует Bundle при необходимости.
6. **`exm.H` `.locals` 35→36** и `invoke-static/range`: проверено сборкой `smali assemble -a 35` на копии `exm.smali`+`qwm.smali` (валидатор smali ошибок не дал). Полная сборка `smali_classes2` не запускалась (минимальный набор).
7. **Кэш и лайки**: до 30 с (favorites) / 60 с (playlists) список может не отражать свежий лайк; `notifyChildrenChanged` не отправляется.
8. **Объём и зависимости**: `IslandBrowse` использует `java.*`, `android.*`, `org.json` (есть в Android). В dex helper-а попадает только как дополнительные классы `IslandBrowse*` — метод-лимит dex не затрагивается (единый dex helper+browse ≈ 82 КБ).

---

## 6. Проверено

- `build-browse.ps1 -Test`: javac (Java 8, bootclasspath android.jar API 35) + **103 JVM-проверки** (`PASSED=103 FAILED=0`): нормализация обложек, `parsePlaylistId`, извлечение trackId из mediaId, `isVivoCaller`/allowlist, `parseTrack`, `parseLikedBody`, `parsePlaylistsBody`, `parsePlaylistTracksBody`, рефлексия `IslandBrowse → IslandPatch` (на stub-заглушке), null-safe точки входа.
- `out/island-browse.dex` (38252 байта): d8 (`--min-api 24`), проверено отсутствие дескриптора `Lcom/kolla/ymisland/IslandPatch;` (заглушка не включена) и наличие всех точек входа.
- `test-patches.ps1`: 5 методов пропатчены, повторный запуск — `already` (SHA-256 файлов не меняется), `smali assemble -a 35` → `build/test-smali-patched.dex` (14404 байта).
- Совместная компиляция с helper: `build-helper.ps1 -Sources ..\browse\src` скомпилировал helper + `IslandBrowse*` вместе (классы `IslandBrowse*.class` в `helper-classes`), d8 из них собрал один dex (~81.7 КБ без ошибок). Примечание: сам `build-helper.ps1` под Windows PowerShell 5.1 спотыкается о stderr-сообщение javac «Note: Some input files use … deprecated API» (`$ErrorActionPreference='Stop'`) уже после компиляции классов — это зона helper-а; в `pwsh`/без merged stderr проблемы нет.
- **На устройстве не тестировалось** (по инструкции: adb install/uninstall не трогал).

## 7. Что проверить на устройстве

1. Логи: `adb logcat -s YandexIslandBrowse YandexIslandMod` — строки `caller=<pkg> ours=true`, ошибки `httpGet failed`, `launchTrack`, `newZvm`/`newIxm`.
2. Корень/подписка: после подключения vivo-хоста к `Media3LibraryService` (`com.kugou.android`) должны прийти `onGetLibraryRoot` (наш `wkk` с `yandex_music_root`), `onSubscribe(yandex_music_root)` (успех), `onGetChildren(yandex_music_root)` (4 папки). Если хост вообще не вызывает browse — смотреть `dumpsys media_session`, `onBind` (это вне зоны browse, см. manifest-patch/helper).
3. `vivomusicmix_current_list`: список = текущая очередь; тап по треку → deeplink → UrlActivity → играет трек. Если не играет: проверить logcat на `launchTrack`/`Background activity launch blocked`, вручную `adb shell am start -n com.kugou.android/ru.yandex.music.url.ui.UrlActivity -a android.intent.action.VIEW -d "https://music.yandex.ru/track/<id>"`.
4. `vivomusicmix_favorite_list`: непустой список после того, как helper перехватил токен (`getToken()` не пуст); `onGetChildren` возвращает future `a100`, список приходит чуть позже; тап по треку играет его.
5. `yandex_island_playlists` → папка плейлиста → треки → тап играет.
6. `vivomusicmix_local_list` — пустой список без ошибки.
7. Android Auto (если есть возможность): штатное дерево Яндекса не изменилось (наши хуки для allowlist-пакетов возвращают `null`).

## 8. Быстрые команды

```powershell
# пересобрать dex + прогнать JVM-тесты
powershell -File work\direct-mod\browse\build-browse.ps1 -Test
# проверить smali-патчи на копии (без изменения исходников)
powershell -File work\direct-mod\browse\test-patches.ps1
# применить патчи к своему дереву apktool
powershell -File work\direct-mod\browse\apply-browse-patches.ps1 <путь-к-apktool-copy>
```
