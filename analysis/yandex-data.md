# Статический разбор данных Yandex Music 2026.12.2 (#177gpr) для LSPosed-мода OriginOS Island

> Пути даны от `D:\projects\Project test\`. `jadx` = `yandex-music-apk/decompiled/jadx/sources/...`, `smali` = `yandex-music-apk/decompiled/apktool/smali*/...`. Номера строк — по файлам в этом каталоге.
>
> **Важно о достоверности.** В multi-dex APK R8 прогнал Media3 и большую часть `defpackage` через обфускацию; `jadx` при совпадении коротких имён из разных dex **склеивает классы** (например, `defpackage/xk7.java`, `pas.java`, `b01.java`, `fop.java`, `lqe.java`, `qld.java`, `ioa.java`, `mpc.java` содержат методы нескольких разных классов). Поэтому для обфусцированных классов истина — **smali**; ссылки на `jadx/.../defpackage/xxx.java` даны только там, где файл выглядит цельным, либо как «имя класса». Порядок полей/методов в smali смотреть по номерам строк.
>
> **Ключевое открытие про Media3.** В APK не минифицированы только `androidx/media3/session/MediaLibraryService`, `MediaSessionService` и `androidx/media3/common/StreamKey`. Остальные классы Media3 (common/session/ExoPlayer) R8 переименовал в `defpackage`:
>
> | Media3-сущность | Обфусцированное имя | Где видно |
> |---|---|---|
> | `androidx.media3.common.MediaItem` | `zvm` | `smali/zvm.smali` (поля `a`=mediaId, `b`=localConfiguration `vvm`, `c`, `d`=`ixm`, `e`, `f`=`wvm`) |
> | `MediaItem.Builder`-часть | `rvm`, `vvm` (localConfiguration: `Uri`, `String`, ...) | `smali_classes2/t2n.smali:1225` (`b0(...)` собирает `zvm`) |
> | `MediaMetadata` / `MediaMetadata.Builder` | `ixm` / `hxm` | `smali/ixm.smali`, `smali/hxm.smali` |
> | `Rating` / `HeartRating` | `rhx` / `izh` (`izh.c` = isHeart/`c:Z`) | `jadx/defpackage/izh.java:7-54` |
> | `SessionCommand` / `SessionCommandGroup` | `uvz` / `mtx` | `jadx/defpackage/uvz.java` (`uvz.d = aki.u(40010)` — код SET_RATING) |
> | `MediaLibrarySession.Callback` (реализация Яндекса) | `qwm` | `smali_classes2/qwm.smali` |
> | `MediaLibrarySession` impl / session wrapper | `twm` (+ `exm extends androidx.media3.session.j`) | `smali_classes2/twm.smali`, `smali_classes2/exm.smali` |
> | `MediaSession.Callback`-диспетчер (Media3) | `androidx.media3.session.j` | `smali_classes2/androidx/media3/session/j.smali` |
> | `MediaController`/`MediaBrowser` (клиент) | `y0n` / `u0n`, `rhx`-rating, `swm`, `wkk`, `aki`/`mtx` | `wom.java:33-56`, `qwm.smali` |
>
> Т.е. хукать нужно именно `defpackage.qwm`, `defpackage.zvm`, `defpackage.ixm`, `defpackage.izh`, `defpackage.ovz` — это и есть Media3-объекты Яндекса, а не «самописные DTO».

---

## 0. Краткая карта Media3-обвязки Яндекса

- `com.yandex.music.shared.media.session.session.Media3LibraryService` (`smali/.../Media3LibraryService.smali`) — сервис. Сессию создаёт `wom.a(MediaLibraryService)` (`jadx/defpackage/wom.java:59-122`): лог `"MediaSession3Wrapper"`, `"getOrCreateLibrarySession()"`, `HandlerThread("Music:Media3Looper", -16)` (`:43`), `sessionActivity` = `Intent(MainScreenActivity).putExtra("need_expand", true).setAction("ACTION_OPEN_PLAYER")` + `xpa.J0(..., 10501, 134217728)` (`:71-73`), `b01` = билдер сессии (`b01.java:352-365` конструктор `b01(MediaLibraryService, xls, qwm)`, `:105-121` `d()` → `new twm(context, xls, pendingIntent, ...)`).
- `xls` (`smali/xls.smali`) — интерфейс «плеера» для Media3 (аналог `Player`); реализация — `lns` (`smali/lns.smali`, `implements Lxls;`), это адаптер над внутренним плеером Яндекса (`v040 a`, `Looper b`, `ils c`, `oes d/e`, `t4t f`, `mhs g`, `xks h`, `zwl i`, `uom j`, `y0n k`, ...). `lns.H0()` → `ixm` текущего item, `lns.L0()` → `zvm`.
- `qwm` (`smali_classes2/qwm.smali`) — **Callback библиотечной сессии** (R8-имя `MediaLibraryCallback`; строки логов `"SessionCallback"`):
  - `a(Lu0n;)Z` :247 — проверка доступа контроллера (через `t1n.a(i, pkg).d`, т.е. `o3n.a(i, str)` с проверкой пакета в `R.xml.android_auto_allowed_callers`; `t1n.java:21-25`);
  - `b(Lu0n;Lswm;)Lwkk;` :296 — `onGetLibraryRoot` → `znm(ve00.a("media_browser_root_id" или "media_suggested_browser_root_id"))` (`:378-386`);
  - `c(Ltwm;Lu0n;Ljava/util/List;)Lu1l;` :454 — `onAddMediaItems` → корутина **`v7j`** (`:91` jadx `qwm.java`);
  - `d(Ltwm;Lu0n;Luvz;Landroid/os/Bundle;)Lvlj;` :591 — `onCustomCommand` → **`ovz`** (`:103-108` jadx `qwm.java`);
  - `e(Ltwm;Lu0n;Ljava/lang/String;)Lkji;` :730 — `onGetItem`;
  - `f(Ltwm;Lu0n;)Lu1l;` :924 — `onPlaybackResumption`;
  - `h(Lpwm;IILswm;)Lwkk;` :1098 — `onGetChildren` (пагинация по `pwm.a/b`).
  - `i(Lrhx;Landroid/os/Bundle;)Luvz;` :173 — **`Rating` → `SessionCommand`**: `HeartRating` (`izh`), `izh.c == true` → `uvz(bundle, mpm.e.a)` = `ru.yandex.music.action.ADD_LIKE`, иначе `mpm.f.a` = `ru.yandex.music.action.REMOVE_LIKE` (`:196-237`).
- `androidx/media3/session/j.smali` — внутренний Media3-класс, который принимает `setRating`:
  - `x(Lu0n;Ljava/lang/String;Lrhx;)Lu1l;` :4437. Кладёт `Pair("com.yandex.music.session.MEDIA_ID", mediaId)` (:4481-4498), вызывает `qwm.i(rating, bundle)` (:4506); если `null` → `yxz(-6)` = `ERROR_NOT_SUPPORTED`; иначе `qwm.d(..., uvz, Bundle.EMPTY)` (:4551), т.е. рейтинг с карточки превращается в custom-command `ADD_LIKE`/`REMOVE_LIKE` с mediaId в Bundle.
- `zrz.smali` (Media3 `MediaLibrarySession`/`j`-потомок, `smali_classes4/zrz.smali`) — `onCustomCommand`/`onSetRating`-диспетчер: для `ADD_LIKE`/`REMOVE_LIKE` (:10606-10768):
  1. `v2.b()` — текущий `u8s` (текущий playable);
  2. `pmv.W(controller)` — список элементов очереди (playable'ов);
  3. `bundle.getString("com.yandex.music.session.MEDIA_ID")` → ищет в очереди элемент `u8s`, у которого `u8s.b()` (playableId/mediaId) равен этому значению (:10689-10705);
  4. вызывает `ovz.b(uvz, yj00(controller), p3=найденный u8s, p4=текущий u8s, p5=u0n, cont)` (:10768).
  Если mediaId не найден в текущей очереди — p3 `null` и команда лайка фактически игнорируется (возвращается `ovz.h/g` fallback-состояние). Поэтому `setRating(mediaId, ...)` работает только для элементов **текущей очереди**.

---

## 1. Лирика

### 1.1. API, формат, подпись, URL

**Эндпоинты** (`jadx/com/yandex/music/shared/lyrics/LyricsHttpApi.java:21-28`):

| Метод | Retrofit | Назначение |
|---|---|---|
| `a` | `@GET("tracks/{trackId}/lyrics")` `Call<o7o<j9m>> a(@Path("trackId") String trackId, @Query("format") String format, @Query("durationMs") Long duration, @Query("timeStamp") long timestamp, @Query("sign") String sign)` | получить метаданные лирики (JSON) |
| `b` | `@POST("lyric-views")` `Call<o7o<y9m>> b(@Body wam views)` | отправить отчёт о показе (`y9m{status}`), не нужен для получения текста |
| `c` | `@GET("tracks/{id}/supplement")` `Call<o7o<zi40>> c(@Path("id") String trackId)` | `TrackDescriptionDto{description}` — краткое описание трека, **не текст песни** (вызов через `hr40.java:23-33`, `@zjm(key="TrackSupplement")`, кэш `@t350(time=7, DAYS)`) |

`FilesApi.java:11-13`: `@GET Call<String> a(@Url String url)` — скачивание текста по абсолютному `downloadUrl` из `j9m`.

**Базовый URL:** `https://api.music.yandex.net/` (`jadx/defpackage/fwo.java:7`, `jhe.java:14`, `ogn.java:57`). Итоговый URL получения лирики:

```
GET https://api.music.yandex.net/tracks/{trackId}/lyrics
      ?format=LRC|TEXT&durationMs={track.e}&timeStamp={unix_sec}&sign={sign}
```

**Допустимые `format`** — enum `k9m` (`jadx/defpackage/k9m.java:4-18`; в smali `k9m.smali`: поля `a`=TEXT, `b`=LRC, `c`=RICH_JSON):

| `k9m` | Строка | Когда передаёт приложение |
|---|---|---|
| `TEXT` | `"TEXT"` | `s3k.java:288`: если `Track.LyricsInfo.a` (`hasAvailableTextLyrics`), но `b` (`hasAvailableSyncLyrics`) == false |
| `LRC` | `"LRC"` | `s3k.java:283` (если `lyricsInfo.b`), и **всегда** в `x03.smali:653` (шторка «Текст песни»), `h1t.smali` (передаётся параметром `k9m` из `n1t`/`j1t`), `z8m.smali:624-628` (передаётся `k9m` из `s3k`), `tj40.java:7-19` |
| `RICH_JSON` | `"RICH_JSON"` | В этом APK вызовов `k9m.RICH_JSON` не найдено (есть только объявление enum). `hua.A(...)`/`encraw` — это подпись запроса **FileInfoApi** (аудио-файлы, `u2h.java:71`), не лирики |

**Подпись (`sign`)** — `e.java:187-189`:

```java
jCurrentTimeMillis = this.b.currentTimeMillis() / 1000;            // секунды Unix, long
String strA = pf90.h(str + jCurrentTimeMillis)                     // UTF-8 bytes от (trackId + timestamp), без разделителя
        .g(pf90.h("p93jhgh689SBReK6ghtw62"))                       // HMAC-SHA256, ключ = UTF-8 байты "p93jhgh689SBReK6ghtw62"
        .a();                                                      // Base64 (стандартный алфавит, с '=' паддингом)
```
Детали: `pf90.h(String)` = `new i05(str.getBytes(UTF_8))` (`pf90.java:221-228`); `i05.g(i05 key)` = `Mac.getInstance("HmacSHA256")`, `mac.init(new SecretKeySpec(key.t(), "HmacSHA256"))`, `doFinal(this.a)` (`i05.java:188-199`); `i05.a()` = стандартный Base64 с `=` (`i05.java:81-120`). Ключ `"p93jhgh689SBReK6ghtw62"` продублирован в `hdo.java:41` (`secretStorageKey=...`) — это общий секрет подписи запросов, не только лирики.

`trackId` (`str`) — это `Track.a` (строка id трека, `ru/yandex/music/data/audio/Track.java:82`), `durationMs` (`Long`) — `Track.e` (`Track.java:86`; в `z8m`/`x03` передаётся `this.e` трека), `timeStamp` — те же секунды `jCurrentTimeMillis` (одно поле идёт и в подпись, и в query).

**Заголовки.** Запрос идёт через общий авторизованный Retrofit-клиент приложения (`x1p.b()` → `vcy`; `e.java:82`). Заголовки, которые ставит интерцептор (`b14.java:473-492`):
`Authorization: OAuth <token>` (токен из сессии аккаунта `w740`), `Accept-Language`, `X-Yandex-Music-Client: YandexMusicAndroid/24026621`, `X-Yandex-Music-Client-Now` (ISO-время), `X-Yandex-Music-Content-Type`.

**Ответ.** Обёртка `o7o<T>{result, invocationInfo, error}` (`jadx/defpackage/o7o.java:11-45`). `result` первого запроса — `j9m` (`jadx/defpackage/j9m.java:11-56`):

```json
{ "lyricId": 123456, "externalLyricId": "…", "downloadUrl": "https://…", "writers": ["…"], "major": { … } }
```
(поля `@SerializedName`: `lyricId`, `externalLyricId`, `downloadUrl` (в коде поле называется `url`, геттер `getUrl()`), `writers`, `major`).

Далее `e.a`:
1. `t8m.c(j9m)` (`t8m.java:25-58`) → `i9m(lyricId, externalLyricId, downloadUrl, writers, major)` (`i9m.java:8-25`);
2. `FilesApi.a(i9m.a())` (`e.java:290-302`, `i9m.a()` возвращает `url`) → `String` — **содержимое файла** (для `format=LRC` это LRC с таймкодами; для `TEXT` — обычный текст);
3. `t8m.a(new LyricsReportBundle.TrackInfo(trackId, null, null), i9m, format, text)` (`e.java:335`, `t8m.java:12-17`): `rawFile = text` (весь текст файла), `syncLyrics` = список разобранных строк по регулярке `\[(\d{2,}):(\d\d)\.(\d\d)](.*)` (группы: минуты, секунды, сотые, текст; `t8m.java:16`, `khk`/`qv6`).

Итоговый объект `com.yandex.music.shared.lyrics.api.a` (`jadx/com/yandex/music/shared/lyrics/api/a.java:11-33`):

| Поле | Тип | Смысл |
|---|---|---|
| `a` | `LyricsReportBundle.TrackInfo` | `trackId` + (external ids) |
| `b` | `int` | `lyricId` |
| `c` | `String` | `externalLyricsId` |
| `d` | `sem` | `major {id, name, techName}` |
| `e` | `List` | `writers` |
| `f` | `k9m` | `format` |
| `g` | `String` | **`rawFile` — полный текст (LRC или plain text) целиком** |
| `h` | `List` | `syncLyrics` — разобранные синхронные строки (только если формат LRC и regex совпал) |

`e.a` возвращает `kv8(a)` (успех) либо `ev8/fv8/iv8` (ошибки, `lv8`-иерархия; `e.java:237-264, 335`).

### 1.2. Кто и когда вызывает загрузку лирики

**A. Шторка «Текст песни» (`o8m` / `x03`).**
- `o8m` (`jadx/defpackage/o8m.java`) — состояние шторки: поля `k: a8m` (заголовок: `id,title,subtitle,duration,explicitType`), `l: y7m` (репозиторий), `m`,`n: u420` (StateFlow состояния `l8m`: `k8m` = `Success(headerUiState, data: lyrics.api.a)` (`k8m.java`), `i8m` = `Error(headerUiState)`, `h8m` — загрузка/пусто; `o8m.java:13-22`). В конструкторе и в `q()` запускается `x03(this, null)` (`o8m.java:26`, `o8m.java:34`).
- `x03.smali:625-707`: `y7m.b` (→ `z7m.b` → `p8m.a`) = `lyrics.api.e`, `trackId = a8m.a`, `format = k9m.b (LRC)` (`:653`), `duration = a8m.e` (`:657-665`), вызов `e.a(str, k9m.LRC, Long, cont)` (`:702`).
- После успеха `x03.smali:780-833` собирает `x9m(LyricsReportBundle(...))` и в `:881` вызывает `e.c(x9m, cont)` — POST `lyric-views` (отчёт о показе; в `wam.a` уходят `id` = `"v<version>_t<millis>"` из `x9m.java:12-18`, `trackId`, `lyricId`, `externalLyricId`, `majorId`, `lyricFormat`, `albumId`, `playlistId`, `majorLabelClicks` — `w9m.java:7-13`, `wam.java`).
- `y7m`/`z7m` — обёртки DI; в `x03.smali:629-646` видно `z7m.b` → `d230` → `lyrics.api.e`.

**B. Полноэкранный плеер (`urs` / `s7t` / `f9m` / `s3k` / `bcf`).**
- `urs` (`jadx/defpackage/urs.java`) — фрагмент/экран плеера; в `onResume` пишет `s7t.z.c` (`f9m.c`) = `TRUE` (`urs.smali:1650-1670`), в `onPause` = `FALSE` (`urs.smali:1551-1571`). Значит `f9m.c` — `StateFlow<Boolean>` «экран плеера виден/лирика нужна».
- `s7t` (`s7t.java`) — ViewModel экрана плеера (`extends ii60`), держит `z: f9m` (`s7t.java:36`), создаёт его в конструкторе (`:101`, `smali_classes3/s7t.smali:892`).
- `f9m` (`smali_classes3/f9m.smali`, `jadx/defpackage/f9m.java`): поля `a`=`pas`-обёртка (`b` = `p8m`), `b`=`y96` (корутинный scope/диспетчер), `c`=`u420` (`StateFlow<Boolean>` видимость), `d:Z` (флаг «запрос уже запущен/в полёте»), `e`=`u420` (`StateFlow<dam?>`, результат лирики для текущего трека).
- `s3k` (`jadx/defpackage/s3k.java:269-290`, `smali_classes3/s3k.smali`): коллектор пары `(Track, Boolean)`; если `true` и у трека есть `Track.n` (`Track.LyricsInfo`): при `lyricsInfo.b` (есть синхронная) запускает корутину `z8m(track, f9m, k9m.LRC, null)` (`s3k.java:282-283`), иначе при `lyricsInfo.a` — `z8m(..., k9m.TEXT, ...)` (`:288`). Нет лирики → `gz2(new dam(track, new w8m(null)), ...)`.
- `z8m.smali` (корутина загрузки): `f9m.a.b` → `p8m.a` = `lyrics.api.e` (`:595-603`); `trackId = Track.a` (`:607`), `duration = Track.e` (`:611`), `format = z8m.s` (`:624`), `e.a(...)` (`:628`). При успехе (`kv8`) создаёт `u8m(lyrics.api.a)` и эмитит `dam(track, u8m(a))` в общий поток (`smali_classes3/z8m.smali:690-703`; в jadx `z8m.java` тело `invokeSuspend` не декомпилировано). При ошибке — эмитит `dam(track, v8m)`/ошибку.
- `bcf` (`jadx/defpackage/bcf.java`, `smali_classes3/bcf.smali:933-1097`) читает `f9m.e.getValue()` → `dam`; если `dam.b is u8m` → берёт `u8m.a` (`lyrics.api.a`) (`bcf.smali:997-1001`), проверяет `f9m.d`/`Track.equals` и при необходимости запускает `krk` (перезачёт/логирование, `bcf.smali:1069-1089`).
- `x8m.smali:125-213` — другой коллектор `f9m.e`, обновляет состояние при смене трека/байтов; `y8m.smali:55-75` — коллектор `f9m.b`/`y96`, пишет `f9m.d`, `f9m.e.l(...)`.

**Вывод по «где уже есть готовый LRC»:**
- **Постоянного кэша LRC в APK нет.** `p8m` (`jadx/defpackage/p8m.java:15`) — это `SharedPreferences("lyrics_storage")`, но хранит только `lyrics_mode` (`HIDDEN/WITH_CONTROLS/FULL_SCREEN`) и `EXPLICIT_LYRICS_ENABLE_TIME_MS`; строк/файлов LRC там нет. Строк `lrc_cache`/`lyricsCache` в smali/jadx не найдено.
- Готовый текст живёт **только в памяти UI-состояний**, пока экран/шторка открыты и трек не сменился:
  1. **`f9m.e`** (`u420`, StateFlow<`dam?`>): `dam.a` = `Track`, `dam.b` = `yua`; успех = **`u8m`**, у которого `a: com.yandex.music.shared.lyrics.api.a` (`g` = raw LRC, `h` = разобранные строки, `f` = формат). Доступ: `s7t.z.e` (VM плеера), либо хук `bcf`/`y8m.emit`, либо чтение `f9m.e.getValue()`.
  2. **`o8m.n`** (и дублирующий `o8m.m`) — StateFlow<`l8m`>: `k8m.a` = header (`a8m`), **`k8m.b` = `lyrics.api.a`** (`k8m.java:7-16`). Успех `o8m` получает `a` после `e.a`+`e.c` (в `x03.smali:900-1000` создаются `k8m`/`i8m`). Доступ: `o8m` (DI-граф `y7m`) или хук `x03.invokeSuspend` / `e.a`.
  3. **`xf8`/`lg`-подобных репозиториев с LRC не найдено** (в `s3k`/`z8m` после успеха сразу `dam` → `f9m.e`).

**Подтверждённые точки перехвата LRC без повторного HTTP:**
- `com.yandex.music.shared.lyrics.api.e.a(...)` — хук на **return** (или `after`): результат `kv8` с `a` (`rawFile`, `syncLyrics`, `format`, `trackId` = `a.a.a`, `lyricId`). Вызывается и шторкой, и плеером (`x03.smali:702`, `z8m.smali:628`, `h1t.smali:733`). Самый полный и простой перехват, **но только когда приложение само грузит лирику** (открыт экран плеера/шторка, либо был вызван `z8m`).
- `defpackage.t8m.a(LyricsReportBundle$TrackInfo; Li9m; Lk9m; Ljava/lang/String;) L...a;` — **чистая функция** сборки `a` (вход: `trackId`, `i9m` с url, `format`, `str` = сырой текст файла); хук на входе даёт весь LRC и `trackId`/`format` ещё до парсинга (`t8m.java:12-17`). Вызывается только из `e.a` (`e.java:335`).
- `defpackage.z8m.invokeSuspend` / `defpackage.y8m.emit` / `defpackage.bcf` — перехват состояния `f9m.e` (там уже `u8m(lyrics.api.a)`; декодировать LRC из `a.g`).
- `h1t.smali:733` — второй путь из `n1t` (полноэкранная лирика/караоке?) — `e.a(track.a, k9m, track.e, cont)`; работает через тот же `e.a`, отдельно хукать не нужно.

### 1.3. Как из `mediaId` Media3-элемента получить track id / album id

- В Media3-слое Яндекса **`mediaId` ≠ trackId**. `mediaId` (`zvm.a`) при сборке кладётся из `u8s.b()` (`smali_classes2/z0b0.smali:2398-2411`; `z0b0.l(I)Lzvm;` — метод сборки `MediaItem` из элемента очереди/списка).
- `u8s` (`jadx/defpackage/u8s.java`, `smali/u8s.smali:1-13`) — «playable»-элемент плеера/очереди:
  - `a(): Track` — DTO трека (`ru.yandex.music.data.audio.Track`, поле `a` = `trackId`, `b` = albumId? см. ниже; `e` = durationMs; `n` = `LyricsInfo`); для не-треков (видеоклип, джингл, реклама) может быть `null`;
  - `b(): String` — **playableId**, он же `mediaId` Media3 (`do40.java:62-65`, поле `i`; `vd00.java:16-18`; `n760.java:29-31`; `s8s.java:14-17` → `"Playable.NONE"`);
  - `e(): pn0` — метаданные playable для аналитики/очереди.
- Реализации `u8s`:
  - `do40` — `TrackPlayable(track, analytics, …, playableId)` (`do40.java:8-101`). `TrackPlayable.toString()` печатает `TrackPlayable(trackId=…, playableId=…)`; `playableId` по умолчанию = `b9s.b()` = `String.valueOf(AtomicInteger.incrementAndGet())` (`b9s.java:19-23`, `do40.java:103-105`), т.е. **просто счётчик "1","2",…**, если не передан явный; в `do40` есть 9-арг. конструктор с явным `playableId` (`smali/do40.smali`, `do40.java:19`).
  - `jwg` — `GenerativePlayable` (`b()` = `b9s`-id; `a()` = null);
  - `n760` — `VideoClipPlayable` (`a()` = null);
  - `vd00` — абстрактный playable (реклама/джингл/не-трек; `a()` = null);
  - `s8s` — `Playable.NONE`.
- **Track DTO** (`ru/yandex/music/data/audio/Track.java`): `a` = `trackId` (`String`), `e` = duration (`long`), `n` = `Track.LyricsInfo` (`a` = `hasAvailableTextLyrics`, `b` = `hasAvailableSyncLyrics`, `Track.java:117-120, 156`), `o`/`v`/`w` = `CoverPath`, `d` = `AlbumTrack`, `s` = `Album`, `c` = title? (см. ниже `fop`), `b`, `f` и т.д.
- **Album id**: в `CompositeTrackId` (`ru/yandex/music/data/audio/CompositeTrackId.java:18-36, 75-78`): `a` = `trackId`, `b` = `albumId`; `d()` = `trackId + ":" + albumId`, `x()` = `trackId`, `e()` = lazy-строка (ключ для карт лайков; вычисляется `no6` — это `trackId:albumId`/`trackId`); `toString()` = `CompositeTrackId(trackId=…, albumId=…)`. У `Track` album id берётся из `Track.d` (`AlbumTrack`) / `Track.s` (`Album`); в `Track.java` есть `CompositeTrackId`-геттер `e()` — `track.e()` (`wl40.smali:5165`, `wl40.k`).
- **Практический маппинг `mediaId → track`:**
  1. В очереди/состоянии плеера: найти `u8s` с `u8s.b().equals(mediaId)` и взять `u8s.a()` (так делает сам Яндекс: `zrz.smali:10606-10705`, `pmv.W(controller)` — список playable'ов; `qqm`/`pqa.N(controller)` — текущий `u8s`, см. `uvy.smali:1292-1337`, `pqa.N(Lyj00;)Lu8s;`). Для like-команды в `ovz.b` p3 — именно найденный в очереди `u8s`, поэтому `Track` доступен как `p3.a()`.
  2. Текущий playable в UI-состоянии: `evs.a` (`u8s`) — `jadx/defpackage/evs.java:5-13`; заполняется в `t6t.java:33-70` из `u8s`-состояния плеера + `aok` лайка. `evs.b` = `aok`.
  3. В `z0b0`/`lqe` — `u8s` тоже рядом: `lqe.f(u8s, fop)` получает и `u8s`, и метаданные; `u8s.a()` используется для `Track.g()` (ColorPalette), `gip.b(wm40, track)` (podcast/explicit) и т.д. (`lqe.smali:376-441`).
  4. Если есть только `mediaId` без доступа к `u8s` (например, после рестарта процесса/чужая очередь) — восстановить `trackId` из `mediaId` **нельзя** (playableId — счётчик, не содержит trackId). Исключение — видео-клипы/особые playable, где `d` может быть передан явно; в общем случае нужен доступ к StateFlow очереди/`evs`.
- **TrackId из `Track`**: `Track.a`; для API-вызовов (лирика) нужен именно он (`e.a` берёт `str` = `Track.a`). `durationMs` = `Track.e`.

### 1.4. Альтернативные источники лирики в APK

Поиск по `jadx`/`smali`/`strings.xml` по `lrclib`, `genius`, `musixmatch`, `lyrics.ovh`, `textyl`, `kudzu`, `azlyrics`, `lyricfind`, `letras` — **ничего не найдено**. В приложении только Яндекс-лирика (`shared-lyrics`: `LyricsHttpApi`, `FilesApi`, `LyricsReportBundle`). `e.b`/`hr40` (`tracks/{id}/supplement`) отдаёт `zi40{description}` — описание трека, не текст. Других источников нет; при отсутствии текста/синхрона у Яндекса — только внешний LRCLIB (как в эталоне miniplayer), но это уже не данные APK.

---

## 2. Лайки / «Мне нравится»

### 2.1. Состояние лайка

- `aok` (`jadx/defpackage/aok.java:6-29`, `smali_classes4/aok.smali`): enum **`a` = `LIKED` (ordinal 0), `b` = `NEUTRAL` (1), `c` = `DISLIKED` (2)**. Важно: `aok.b` — NEUTRAL (не LIKED!), `aok.a` — LIKED, `aok.c` — DISLIKED (в `qwm.i`/`wqk` это ключевые константы).
- `jom` (`jadx/defpackage/jom.java:4-52`, `smali_classes4/jom.smali`): `Media3Rating(heartRating: izh, likeState: aok, likeSupport: boolean, dislikeSupport: boolean)`:
  - `a: izh` — `HeartRating` для Media3 (уходит в `MediaMetadata.overallRating`, `hxm.i`);
  - `b: aok` — `likeState` (`liked`/`neutral`/`disliked`);
  - `c/d: boolean` — поддержка лайка/дизлайка (`like_support`/`dislike_support`).
  Собирается в `z0b0.smali:2140-2260` (из `lqe.b` = `jom`).
- `evs` (`jadx/defpackage/evs.java:5-25`): `(a: u8s, b: aok)` — состояние «текущий playable + его лайк», обновляется в `t6t.java:57-69` (берёт `aok` из `vlk.c` StateFlow<evs?>, комбинирует с новым `u8s`).
- **`Media3RatingScopedCache`**: в APK остался только вложенный класс `Media3RatingScopedCache$Media3RatingCancellationException` (`jadx/com/yandex/music/shared/media/session/common/state/source_info/...`), сам кэш R8 заинлайнил/слил:
  - конструктор кэша — `smali/xk7.smali:1014-1050` `(Ljr8; Ly2n; Lnnl;)V`: поля `a` = scope (`f09`), `b` = `y2n` (источник лайков), `c` = `jsj`-callback (при ошибке чистит `e,f,g`), `d` = `Media3RatingCancellationException("cancelled due to immediate switch to another playable")`, `e` = Job, `f` = `ps20` (Job?), `g` = `yj00` (последний controller);
  - `smali/kpm.smali` — корутина кэша: на `tjs` (событие плеера/очереди) вызывает `xc1.i(u8s, controller)` (получение `s420`-потока рейтинга) и `y2n.b()/...`; при смене playable отменяет предыдущий запрос (`xk7.d`) и подписывается на новый; результат кладёт в `xk7.e` (кэш-пара «playable + рейтинг»), `xk7.reset()` (`smali/xk7.smali:2398`).
  - `smali/jsj.smali:52` — обработчик ошибок кэша.
  - Т.е. `Media3RatingScopedCache` — это мост «плеер/очередь (`tjs`) → рейтинг из репозитория лайков (`y2n`/`xc1`)», а не отдельное хранилище.
- **Где реальные данные лайков:**
  - `oe00` (`jadx/defpackage/oe00.java:4-25` — `LikesCenter`-агрегат): `a` = `wl40` (треки), `b` = `b40` (альбомы), `c` = `xz1` (исполнители), `d` = `ndt` (плейлисты), `e` = `f760`, `f` = `z270`, `g` = `ne00`.
  - **`wl40`** (`jadx/defpackage/wl40.java`, `smali/wl40.smali`, 5750 строк) — `TrackLikesCenterImpl` (в jadx `wl40 implements kl40`):
    - поля: `a:jr8`, `b:ip50`, `c:bat`, `d:tjt`, `e:mn40`, `f:uir`, `g:n`, `h:lqz`, **`i:u420`** (StateFlow<Map<String, aok>> — текущие лайки треков), **`j:hd00`** (доп. поток/события `hd00`), `k/l:long`.
    - ключ мапы — `CompositeTrackId.e()` (`wl40.smali:7004-7041`); значение — `aok`.
    - `j(Track, aok, long timestamp, cont)` :4241 → вызывает `k(CompositeTrackId, aok, cont)` :5197;
    - `k(CompositeTrackId, aok, cont)` :6655: читает текущее состояние через `e(CompositeTrackId, cont)` :6813; если совпадает — возвращает `FALSE` и лог `"Change track … like state to <state> skipped"` (`:6830-6895`); иначе оптимистично обновляет мапу (`lim.f/j` `:6996-7041`, `this.i.l(newMap)` `:7050`), шлёт аналитику `this.g.d(aok, trackId)` (`:7073-7077`), возвращает `TRUE` (`:7082`).
    - `e(CompositeTrackId, cont)` :1381 — читает состояние из … (возвращает `Enum`/`aok`; в jadx `wl40.java` методы `b,c,d,e,f,g,h,i,j` — обёртки, тело `e` декомпилировано частично).
    - `i(CompositeTrackId, aok, long, cont)` :2221 (`wl40.i` в smali? метод `i`, вызывается из `sl40`), `h(...)` :1853, `b(...)` :257, `c(String)` :610, `d(String)` :1144, `f(String)` :1572, `g(CompositeTrackId)` :1809 — вспомогательные (БД/очередь/чтение).
  - `lrk` (`smali/lrk.smali`, `jadx/defpackage/lrk.java`): фасад лайков; `d()` → `oe00` (`:235`), `b(Track)` :173, `q(Track)` :2377, `x(Track)` :2765 — запускают `wqk` (см. ниже); `s(u8s)` :2526 (`b8g` flow лайка для playable), `t/u` (для `Track`/`VideoClip`), `e/f/g/h/i/k/m` — проверки лайка альбомов/артистов/плейлистов/треков (`j(String)` :1471 — `map[trackKey] == aok.a`, `l(String)` :1722, `n(PlaylistId)` :2050).
  - `b40` (`jadx/defpackage/b40.java`): альбомы: `g:u420` (StateFlow), синк через `ip50.g()`; `xz1` — артисты; `ndt` — плейлисты; `f760`/`z270` — ещё сущности.

### 2.2. Полный путь лайка (с карточки/Media3 и из UI) и сетевой API

**(1) Custom-command из Media3.**
`Media3 setRating(rating)` / `setRating(mediaId, rating)` →
- `androidx/media3/session/j.smali:4437-4560` (для `mediaId`-перегрузки; для текущего трека Media3 берёт `currentMediaItem.mediaId` и идёт тем же путём):
  `Bundle["com.yandex.music.session.MEDIA_ID"] = mediaId` → `qwm.i(rating, bundle)` (`smali_classes2/qwm.smali:173-243`) → `HeartRating.isHeart` → `uvz("ru.yandex.music.action.ADD_LIKE")` либо `"…REMOVE_LIKE"` (`mpm.smali`: `e`=ADD_LIKE, `f`=REMOVE_LIKE, `g`=ADD_DISLIKE, `h`=REMOVE_DISLIKE; `mpm.java:32-37, 53` — префикс `"ru.yandex.music.action."`) → `qwm.d(...)` → корутина `zrz` (`zrz.smali:10580-10775`) → `ovz.b(...)`.
- `zrz` ищет `u8s` в очереди с `u8s.b() == Bundle["com.yandex.music.session.MEDIA_ID"]` (`zrz.smali:10625-10705`), затем `invoke-virtual Lovz;->b(Luvz;Lyj00;Lu8s;Lu8s;Lu0n;Lsr8;)` (`:10768`).

**(2) `ovz.b`** (`smali_classes4/ovz.smali:257-806`) — разбор команды:
- `p1.b` (action-строка) ищется в `mpm.j` (`:394-463`), индекс в `jvz.a` (`jadx/defpackage/jvz.java:8-34`: ADD_LIKE=1, ADD_DISLIKE=2, REMOVE_LIKE=3, REMOVE_DISLIKE=4, PREVIOUS_PODCAST=5, NEXT_PODCAST=6), `packed-switch` (`:797-805`):
  - **ADD_LIKE (1)** → `:pswitch_5` (:745-794): `if p3==null` → fallback `ovz.g`; проверка `e(p3, p2)`; **`y2n.d(p3)`** (:780); event `tze.f`; возврат `p6` (success).
  - **ADD_DISLIKE (2)** → `:pswitch_4` (:703-742): проверка `d(p3)`; **`y2n.e(p3)`** (:728); event `tze.h`.
  - **REMOVE_LIKE (3)** → `:pswitch_3` (:661-700): проверка `e(p3, p2)`; **`y2n.b(p3)`** (:686); event `tze.g`.
  - **REMOVE_DISLIKE (4)** → `:pswitch_2` (:619-658): проверка `d(p3)`; **`y2n.b(p3)`** (:644); event `tze.i`.
  - PREVIOUS_PODCAST (5) → `:pswitch_1`: `f(p4, -15000)` (:585) — `ovz.f(u8s, long, cont)` (:1909) — перемотка/переключение подкаста;
  - NEXT_PODCAST (6) → `:pswitch_0`: `f(p4, 30000)` (:531).
- Проверки: `ovz.d(u8s)` (:121-123) = `tlv.E(u8s, fxu.g)` && `y2n.c(u8s)` (поддержка дизлайка); `ovz.e(u8s, controller)` (:125-127) = `uqv.p(controller, j0b.m)` && `y2n.f(u8s)` (поддержка лайка; `j0b.m` — проверка «контроллер в карантине/не лайкает» — точное значение не подтверждено).
- `ovz.c(xls, uvz, controller, u0n, cont)` (:808-1783) — запросы **состояния** (для `xls`/UI-контроллера): по `jvz.b` (ordinal `ve9`) отвечает `yxz`-состояниями, в т.ч. отдаёт рейтинг/лайк-статус, `tze`-события; для `ADD_LIKE/REMOVE_LIKE` асинхронно дергает `mvz`/`hx4`/`cds` (см. `ovz.smali:1179-1701`: `:pswitch_e/f/10/11` — это и есть like/dislike-ветки `c`; в них проверки `e/d`, затем `new mvz(...)`, `wzo.q(...)`).
- `mvz.smali` (`smali_classes4/mvz.smali:327-516`) — корутина, вызывающая `y2n`:
  - tag 2 (`:361-388`): `y2n.b(u8s)` + `tze.g` (REMOVE_LIKE);
  - tag 1 (`:439-465`): `y2n.b(u8s)` + `tze.i` (REMOVE_DISLIKE);
  - tag 0 (`:390-426`): `y2n.d(u8s)` + `tze.f` (ADD_LIKE);
  - default (`:468-504`): `y2n.e(u8s)` + `tze.h` (ADD_DISLIKE).
  (В jadx `ovz.java` эти методы не декомпилированы — только smali.)

**(3) `y2n` → `meo` → `lrk` → `wqk` → `wl40`.**
- `y2n` (`jadx/defpackage/y2n.java:4-21`): `a(u8s): b8g` (поток рейтинга), `b(u8s): void` (снять лайк/дизлайк), `d(u8s): void` (лайк), `e(u8s): void` (дизлайк), `c/f` — поддержка.
- Реализация `meo` (`jadx/defpackage/meo.java:4-31`): делегирует в `lrk` (`this.a = pva.b.b(yqp.m(lrk.class), true)`):
  - `a(u8s)` → `lrk.s(u8s)` (flow `b8g`);
  - `b(u8s)` → `lrk.w(u8s)`;
  - `d(u8s)` → `lrk.p(u8s)`;
  - `e(u8s)` → `lrk.a(u8s)`.
- `lrk` (`smali/lrk.smali`): `a(u8s)` :127 → `aia.x(u8s, new qld(this))`; `p(u8s)` :2327 → `aia.x(u8s, new ioa(this, 0x18))`; `w(u8s)` :2715 → `aia.x(u8s, new mpc(this, 0x15))`.
  `aia.x(u8s, kas)` (`jadx/defpackage/aia.java:3725-3746`) диспетчеризует по типу playable: `do40` → `kas.l(do40)`, `jwg` → `m`, `vd00` → `j`, `in00` → `c`, `n760` → `i`.
  Для трека (`do40`) (`kas.l(Ldo40;)V`):
  - `qld.smali:2714-2729`: → `lrk.b(do40.a)` (:173 → `wqk(this, track, null, tag=0)`);
  - `ioa.smali:3655-3677`: → `lrk.q(do40.a)` (:2377 → `wqk(this, track, null, tag=1)`);
  - `mpc.smali:1872-1894`: → `lrk.x(do40.a)` (:2765 → `wqk(this, track, null, tag=2)`).
- `wqk.smali` (корутина, `smali_classes4/wqk.smali:225-527`): tag → `aok`:
  - tag 0 → **`aok.c` (DISLIKED)** (`:483, 491`, ветка `:pswitch_1` :431-516);
  - tag 1 → **`aok.a` (LIKED)** (`:395, 403`, `:pswitch_0` :343-428);
  - tag 2 (default) → **`aok.b` (NEUTRAL)** (`:307, 315`, default :253-340).
  Вызывает `kl40.a(lrk.d().a /* wl40 */, track, aok, cont)` (`:315/403/491`).
  Итог: `ADD_LIKE` → `y2n.d` → `lrk.p` → `lrk.q` → tag 1 → `aok.a`; `ADD_DISLIKE` → `y2n.e` → `lrk.a` → `lrk.b` → tag 0 → `aok.c`; `REMOVE_*` → `y2n.b` → `lrk.w` → `lrk.x` → tag 2 → `aok.b`.
- `kl40` (`smali/kl40.smali:7-13`): `a(wl40, Track, aok, cont)` берёт `System.currentTimeMillis()` и вызывает `wl40.j(Track, aok, timestamp, cont)`.
- `wl40.j` → `wl40.k` (см. 2.1): оптимистичное обновление `wl40.i` (Map), аналитика; БД/очередь — через `tjt`/`mn40` (`wl40.d/e`), синк — через `mn40` (таблица лайков) и `tjt` (очередь действий).

**(4) Сетевые вызовы лайков (реальные HTTP).**
`ctk` (`jadx/defpackage/ctk.java`, `smali/ctk.smali`, 5864 строк) — обёртка над `LikesDislikesApi`:
- `ctk.g(cont, userId, ArrayList<lsk>)` (`ctk.java:431-486`, smali `ctk.smali:3715`) → `LikesDislikesApi.n(userId, jl40)` → **`POST users/{currentUserId}/likes/tracks/actions/add`** (`LikesDislikesApi.java:71-72`);
- `ctk.j(cont, userId, list)` (`ctk.java:643-698`, smali `ctk.smali:5341` — вызов `.c`) → **`POST users/{currentUserId}/likes/tracks/actions/remove`** (`LikesDislikesApi.java:32-33`);
- `ctk.b(cont, userId, list)` (`ctk.java:100-155`, smali `ctk.smali:1226` — вызов `.a`) → **`POST users/{currentUserId}/dislikes/tracks/actions/add`** (`LikesDislikesApi.java:25-26`);
- прочее: альбомы/артисты/плейлисты/клипы/волны (`LikesDislikesApi.java:28-75`).
Тело запроса — `jl40` (`jadx/defpackage/jl40.java:11-19`): `{"tracks": [ {"trackId": "...", "clientTimestamp": ...} ]}`; элемент — `hl40{trackId, clientTimestamp}` (`hl40.java:9-23`), `clientTimestamp` — `ut9` (дата/время). Ответ — `o7o<nq50>` (или `Unit`).
Сборка `jl40` из `lsk(CompositeTrackId, Long timestamp)` — `ctk.java:124-155` (`strE = lsk.b().e()` = ключ `CompositeTrackId.e()`, `ut9` из `lsk.a()`); тогда `trackId` в теле — `CompositeTrackId.e()` (т.е. `trackId:albumId`/`trackId` — **не** голый trackId; в `ctk` `lsk.b()` → `CompositeTrackId`, `e()` — см. `CompositeTrackId.java:43-45`, `no6`).
Вызовы `ctk.g/j` находятся в `imr` (`smali_classes4/imr.smali:15471` — `ctk.g`, `:15941` — `ctk.j`; метод `imr.m(String, sr8)` :13481-16875; `ctk.b` — `:16431`, `ctk.a` — `:15471`? см. листинг: `ctk.a` :4004, `ctk.b` :16431). `imr` (`jadx/.../imr` отсутствует — only smali) — «низкоуровневый синк лайков»: `imr.m` содержит ветки по `CompositeTrackId`/`aok`, вызывает `ctk.g`/`ctk.j`, обновляет локальную БД (`ymn`/`xnr`/`nrq`, см. конструктор `imr.<init>(Lynr;Lxnr;Lnrq;Ljava/util/Set;Lorq;)` :28) и возвращает изменённые элементы. Кто вызывает `imr` — `dor` (поле `q: imr`, `smali/dor.smali`/`for.smali:8178-9587`, в jadx `dor.java:23`, `Cfor.java:1300`) — фоновый синхронизатор отложенных лайков (сеть/аккаунт/периодика). Точная периодика/триггер `dor` в рамках этого разбора не подтверждена — **не подтверждено**, но связка `ctk → LikesDislikesApi` подтверждена по smali.

**Что важно для мода:**
- Чтобы лайкнуть/снять лайк «как приложение», проще всего вызвать существующий путь с `u8s`:
  - через Media3-команду: `session`/`MediaController.setRating(HeartRating(...))`/`setRating(mediaId, HeartRating(...))` — тогда сам Яндекс выполнит `qwm.i → ovz.b → y2n → lrk → wqk → wl40.k`;
  - или напрямую (LSPosed-хук/рефлексия) `meo.d(u8s)` / `meo.b(u8s)` (лайк/анлайк) или `lrk.p(u8s)` / `lrk.w(u8s)`, где `u8s` — элемент текущей очереди (его можно взять из `pmv.W(controller)`/`pqa.N(controller)` или из `evs.a`); `meo` — singleton в DI (`pva.b`), `lrk` — тоже.
  - `y2n`/`meo` интерфейс: `a` — flow рейтинга, `b` — снять, `d` — лайк, `e` — дизлайк.
- После лайка состояние для карточки: обновить `MediaMetadata.overallRating` (`izh`/`HeartRating`) и `extras` (`support_event=4095L`) у элементов очереди с тем же `mediaId` (`player.replaceMediaItem(i, item)`), а также `customLayout`/`notifyChildrenChanged`. Это ровно то, что требует `vivo-protocol-spec.md` §4.3; в самом Яндексе `overallRating` кладётся в `MediaMetadata` при сборке item (`z0b0.smali:2342-2346`, `hxm.i = izh`), а «живой» лайк в `z0b0` приходит из `lqe.b` (`jom`) — т.е. при обновлении `wl40.i` Яндекс пересобирает metadata только при следующей сборке item; для мгновенного отображения на карточке нужен `replaceMediaItem` / `setCustomLayout`.

### 2.3. Где лежит «Мне нравится» / лайкнутые треки

- **Список лайкнутых треков** в памяти: `wl40.i` — `u420` (StateFlow) `Map<key: CompositeTrackId.e(), aok>` (обновляется в `wl40.k` :7050; читается через `lrk.j(String)` :1471, `lrk.e/f/...`, `lrk.t/u` и `meo.a(u8s)` → `lrk.s(u8s)` :2526 → `aia.w(u8s, ime)`). Ключ — `CompositeTrackId.e()`; чтобы получить `Track`, нужен резолв ключа в `CompositeTrackId`/`Track` (через БД `zcm`/`mn40`/`tjt` или API `TracksApi`).
- **Плейлист «Мне нравится»** как сущность Яндекса: отдельного `PlaylistHeader`-константы в этом APK не найдено; UI-экран «Мне нравится» — это коллекция/`favorite`-блоки:
  - `hr6` (`jadx/defpackage/hr6.java:17-30`): `FAVOURITE_PLAYLIST("collection_favourite_playlist_id","COLLECTION_FAVOURITE_PLAYLIST")`, `DISLIKES("collection_dislikes_id","COLLECTION_DISLIKES")`, `WAVE`, `SECTIONS`, … — id блоков для Android Auto/коллекций;
  - `aj6` (`jadx/defpackage/aj6.java:4-13`): `FAVOURITE_ARTISTS("collection_favourite_artists_id",…)`, `DOWNLOADED_TRACKS("collection_downloaded_tracks_id",…)`, …;
  - `uue5` в этом APK **отсутствует**; `e5d`, `q9l`, `p9l` — это UI/Compose-классы (в `e5d.java` строки `your_dislikes`, `collection_block_favorite_artists`, `PlaylistHeader` и т.д.; `q9l`/`p9l` — лямбды-корутины `e5d`), а не хранилище лайков. Не путать.
- **Модели плейлистов:**
  - `PlaylistHeader` (`ru/yandex/music/data/playlist/PlaylistHeader.java`): `a` = kind/uuid, `b` = title, `c: User` (owner; `c.a` = uid), `g` = track count (используется как размер в `akr.java:96`), `k: long` = nativePlaylistId (`-1` у не-нативных; `akr.java:100-104`), `l` = ревизия/SyncState (`akr.java:137`), `p: CoverInfo` (обложка), `O()` = `PlaylistId(uid, kind)` (`PlaylistHeader.java:156`), `getV()` = liked?, `toString()` c `likesCount`, `cachedTracksCount` (`:275`).
  - `PlaylistId` (`ru/yandex/music/data/playlist/PlaylistId.java:16-62`): `a` = uid, `b` = kind; `d()` = `uid + ":" + kind`.
  - `Playlist` (обёртка с `getA(): PlaylistHeader` + треки), `PersonalPlaylist`/`PersonalPlaylistHeader` — в `ru/yandex/music/data/playlist/`.
  - `pjr` (`jadx/defpackage/pjr.java`, пустой интерфейс — маркер) реализует `akr` (`jadx/defpackage/akr.java:20-514`):
    - `akr.a(PlaylistHeader, ArrayList, int)` — `addTracksToPlaylist` (пишет `PlaylistTrackTuple` в `tjt`, diff в `mn40`);
    - `akr.b(String, PlaylistHeader, rw20)` — получить треки плейлиста: `nativePlaylistId >= 0` → `((rat)bat).g(long, cont, str)`, иначе `rat.f(str, PlaylistId, true, cont)` (офлайн-репозиторий `rat` → `nlt`/`zcm` Room);
    - `akr.c(PlaylistHeader, cont)` — проверка «мой ли плейлист» (сравнение `playlistHeader.c.a` с `ip50.g()` → `jh10.a`);
    - `akr.d(Function1)` — наблюдение Room-таблиц `"playlist","playlist_track"` через `zcm.f(str, tables, fn)` (`:221-225`);
    - `akr.e/f/g/h/i/j/k` — загрузка/синк/страницы треков (`e(long, cont)`, `g(PlaylistHeader, cont)`, `i(long, cont, str)` и т.д.).
  - `hbl` (`jadx/defpackage/hbl.java:9-101`) — фасад: `a(): uy5`, `b(): pjr` (→ `akr`), `d/e/f/g/h` — обёртки над `akr`; `hbl` — то, что дергают экраны.
  - `rat` (`smali/rat.smali`, `implements Lbat;`): `i(String, PlaylistId, cont)`, `h(String, int, cont)`, `f(String, PlaylistId, boolean, cont)`, `g(long, cont, String)` — офлайн-репозиторий плейлистов (Room + сеть, `nlt`/`zcm`).
  - Сетевой API плейлистов — `UsersPlaylistApi.java` (пакет `com/yandex/music/shared/network/repositories/retrofit/`):
    - `d`: `GET users/{owner-uid}/playlists/{kind}?rich-tracks=true`;
    - `f`: `GET users/{owner-uid}/playlists?rich-tracks=false&withLikesCount=true&kinds=<nmj>`;
    - `g`: `GET users/{owner-uid}/playlists/{kind}?rich-tracks=&withSimilarPlaylists=&page=&pageSize=`;
    - `i`: `GET users/{owner}/playlists/special/{type}?richTracks=` (спец-плейлисты; `type` — напр. `favorite`/`likes` — **не подтверждено**, какие строки `type` реально шлёт приложение);
    - `b/k`: `GET playlist/{uuid}?rich-tracks=true` (и пагинация);
    - `o`: `POST users/{owner-uid}/playlists/create`; `l/n/m/e/h/j` — удаление/переименование/видимость/описание/обложка/дифф.
  - Треки по id: `TracksApi.b/c`: `POST tracks?with-positions=true` (`trackIds`/`trackTuples`, `withMixData`).

- **«Скачанное»/локальное:** `n13` (`jadx/defpackage/n13.java` — `a():fu2`, `b():s13`, `c():js0`), `y03.b()`, `y03.o(String)` обрабатывает `i03` (`DOWNLOADED_*`), см. `y03.smali:4949-...` и `y03.java:564-657`. Список id блоков `i03` (`jadx/defpackage/i03.java:5-50`): `DOWNLOADED_TRACKS_BLOCK("DOWNLOADED_TRACKS_BLOCK_MEDIA_ID")`, `DOWNLOADED_ALBUMS_BLOCK`, `DOWNLOADED_PLAYLISTS_BLOCK`, `DOWNLOADED_TRACKS("DOWNLOADED_TRACKS_MEDIA_ID")`, `DOWNLOADED_KIDS_TRACKS`, `DOWNLOADED_ARTISTS_BLOCK`, `DOWNLOADED_PODCASTS_BLOCK`, `DOWNLOADED_EPISODES`, `DOWNLOADED_AUDIOBOOKS_BLOCK`, `DOWNLOADED_CHAPTERS`, `DOWNLOADED_KIDS_BLOCK`, `DOWNLOADED_KIDS_PLAYLISTS`, `DOWNLOADED_KIDS_ALBUMS`, `DOWNLOADED_ALL_PODCASTS`, `DOWNLOADED_ALL_AUDIOBOOKS`. Внутри `y03.o` — `n13` (`fu2`/`s13`/`js0`) и корутины `k13`/`h13`/`m13`/`c4` (напр. `y03.smali:4983-5000`, `:5061-5081`, …). Точные коллекции скачанных треков — внутри `fu2`/`s13` (не разбирал детально: **не подтверждено**, но точки входа `n13.a()/b()` и `y03.o()` подтверждены).

- **Что доступно из хука без сети, а что требует сеть:**
  - Без сети (из памяти/БД):
    - `wl40.i` — карта лайков `CompositeTrackId.e() → aok`;
    - `lrk` (`d()→oe00`, `b/q/x` — действия, `s(u8s)` flow, `j/l/n` — проверки);
    - `evs` (текущий `u8s` + `aok`), `f9m.e` (лирика), `playlist`/`playlist_track` Room через `rat`/`akr`/`zcm` (кэш плейлистов), `tjt`/`mn40` (очередь лайков и таблица лайков);
    - `n13`/`fu2`/`s13`/`js0` — скачанные/локальные (насколько загружены в память/БД; запрос с сервера — через их же корутины).
  - Требует сеть/токен: сам `e.a` (лирика), `LikesDislikesApi`/`ctk` (лайки), `UsersPlaylistApi` (плейлисты, если нет в Room-кэше), `TracksApi` (треки по id), обновление `PlaylistHeader`/треков через `akr`/`rat`.
  - Важно: все сетевые API требуют OAuth-токен (`Authorization: OAuth …`), его ставит интерцептор `b14.java:473-492`; без токена прямые запросы вернут 401.

### 2.4. Формат `mediaId` в Media3-дереве Яндекса и резолв в playable

`v7j` (`smali_classes6/v7j.smali`) — корутина `onAddMediaItems` (`qwm.c`) — разбирает **несколько форматов mediaId** Яндекса (`:4437-6100`):

| mediaId | Где | Что означает / как резолвится |
|---|---|---|
| `COLLECTION_FAVOURITE_PLAYLIST_PLAYABLE_MEDIA_ID` | `v7j.smali:4545-4649` | **«Мне нравится»**: `PlaylistId(uid, "3")` (`const-string "3"` :4617, `new PlaylistId(uid, "3")` :4605-4621) → `new kr0(new m67(uid,"3"), false)` (:4631-4644); uid берётся из `ox2`/`yx2` (`yx2.a()` :4592-4609) |
| `track_playable_base_prefix_<trackId> track_playable_content_id_<albumId>` | `:4654-5140` | трек: строка делится по пробелу (`" "` :4686), первый токен с префиксом `track_playable_base_prefix_` (`:4671`, снятие `StringsKt.b0` :4867), второй — `track_playable_content_id_` (`:4808`, :4875) → `new m43(base, contentId, bool)` (:4883-4895). Base сравнивается с `Track.a` (:5027-5043), поиск в кэше `t13.a` (`cz2.a` ConcurrentHashMap по contentId, :4927-4955, `"There are no tracks for such contentId"`); при ошибке — `"track media id is corrupted"` (:4905) |
| `playlist_playable_prefix_<uid>_kind_prefix...<kind>` | `:5140-5168`, `:5929-6100` | плейлист: токены `uid_prefix_<uid>` (`:5929`) и `kind_prefix...<kind>` (`:5993`, `"kind_prefix"`) → `PlaylistId`; при ошибке `"playlist media id is corrupted"` (:6082) |
| `downloaded_playlist_playable_prefix_…` | `:5152-5168` | скачанный плейлист |
| `album_playable_prefix_…` / `downloaded_album_playable_prefix_…` | `:5194-5222` | альбом / скачанный альбом |
| `artist_playable_prefix_…` / `downloaded_artist_playable_prefix_…` | `:5248-5276` | исполнитель / скачанный исполнитель |
| `my_vibe_prefix_…`, `my_vibe_seeds_prefix_…` | `:5368`, `:5432` | волна / её сиды |
| коллекции `COLLECTION_*_MEDIA_ID` | `smali_classes3/px2.smali`, `tx2.smali`, `vx2.smali` (`px2.smali` строки 56-411) | `COLLECTION_ALL_PODCASTS_MEDIA_ID`, `COLLECTION_EPISODES_MEDIA_ID`, `COLLECTION_ALL_AUDIOBOOKS_MEDIA_ID`, `COLLECTION_CHAPTERS_MEDIA_ID`, `COLLECTION_KIDS_{ALBUMS,PLAYLISTS,TRACKS}_MEDIA_ID`, `COLLECTION_SECTIONS_{ALBUMS,PLAYLISTS,PODCASTS,BOOKS,DOWNLOADED,KIDS}_MEDIA_ID`, `COLLECTION_FAVOURITE_ARTISTS` / `…_SKELETON_FAVOURITE_ARTISTS`, `COLLECTION_FAVOURITE_PLAYLIST_PLAYABLE_MEDIA_ID` |

Для обычных элементов очереди `mediaId` = `u8s.b()` (playableId) (`z0b0.smali:2398-2411`): у `do40` (трек) это по умолчанию `"1"`, `"2"`, … (счётчик `b9s.b()` — `b9s.java:19-23`, `do40.java:103-105`), либо явный playableId (конструктор `do40` с 9 аргументами, `do40.java:19-31`); у `n760` — `d`, у `vd00`/`jwg` — `b9s`/свой id, у `s8s` — `"Playable.NONE"`. Поэтому в `onAddMediaItems` (`v7j`) элементы Яндекса из его собственного browse-дерева (коллекции/плейлисты/треки) узнаются по префиксам выше, а элементы текущей очереди — по совпадению `u8s.b()`.

Корутина `v7j` (`qwm.c`, `smali_classes2/qwm.smali:454-590`) устроена так:
- `:4289-4409`: берёт `firstOrNull(list)` (входной `zvm`), `v8 = zvm.a` (mediaId), `v10 = zvm.f` (`wvm`: `a: Uri`, `b: String`, `c: Bundle`); если `wvm.b != null` → `qwm.c.s3n.a.z(wvm.b, zvm, cont)` (подготовка/запуск через `ta1`), если `wvm.a != null` → ветка с `Uri`;
- `:4427-4649`: если `mediaId == "COLLECTION_FAVOURITE_PLAYLIST_PLAYABLE_MEDIA_ID"` → запуск плейлиста `PlaylistId(uid,"3")` через `kr0(m67(uid,"3"), false)`;
- `:4654-5140`: `track_playable_*` → `m43` → поиск трека в `t13` (`cz2`, кэш треков) → `do40`;
- `:5140-6100`: playlist/album/artist/my_vibe/uid-kinds → соответствующие playable-объекты;
- для элементов «simple queue» (`:2951-3127`) — `new do40(track, …)`; при неудаче — `new FailedAssertionException("Unable to create launched entity info for simple queue for …")` (:3162-3197, :3197 `"QueueLaunchBasicCommandsFactory"`).
- `qwm.c` возвращает `kla`/future (`p1b.u(klaVarG)`, `qwm.java:81-94`).
- `qwm.e(onGetItem)` (`qwm.smali:730-923`): `str.equals("media_browser_root_id") || str.equals("media_suggested_browser_root_id")` → `ve00.a(str)` (`smali/ve00.smali:232-430`: `hxm.q=TRUE` browsable, `hxm.r=FALSE` playable, `hxm.H` = Bundle с `android.media.browse.CONTENT_STYLE_BROWSABLE_HINT` и `...PLAYABLE_HINT`; `zvm` с `mediaId=str`); иначе `wkk.b(-3)` (ERROR_NOT_SUPPORTED).
- `qwm.h(onGetChildren)` (`qwm.smali:1098-...`): пагинация `pwm(query, aki<zvm>)` → срез `aki.r(subList(i*size, …))` → `wkk.c(...)`.

---

## 3. Очередь / плеер / метаданные / обложка

### 3.1. Где очередь и текущий трек

- **Очередь/плеер Яндекса:** `lns` (`smali/lns.smali`, `implements Lxls;`) — адаптер Media3 `Player`:
  - `H0(): ixm` (`smali/lns.smali:191-199` → `L0().d`), `L0(): zvm`, `R(ixm)`/`U(zvm)`/`X(I,zvm)`/`p0(List,I,J)`/`t0(I,List)`/`A0/I0(List)` — установка метаданных/очереди;
  - состояние плеера берёт из `y0n k` (обёртка над `twm`), `v040 a` (команды), `oem`/`pom` и пр.
- **Текущий playable:** `pqa.N(Lyj00;)Lu8s` (текущий `u8s` из контроллера; используется в `uvy.smali:1292-1337`), `pmv.W(Lyj00;)Ljava/util/List` — список `u8s` очереди (`zrz.smali:10586`, `10705`). `yj00` — Media3 `MediaController`/`Player` (интерфейс `b(): u8s`, `c(): …`).
- **UI-состояние очереди/плеера:**
  - `s7t` (`s7t.java:10-101`) — VM экрана плеера: `C: u5n` (держит `k: u8s` — текущий, `i: cos`, `j: ybe`, …), `q: vlk` (`c: u420` → `evs(u8s, aok)`), `z: f9m` (лирика), `x/w/F/...` — прочие потоки; `s7t.z` — лирика.
  - `lns` хранит `u: yom`, `v: e020` (job'ы), `s: CopyOnWriteArrayList`.
  - `t6t.java:33-70`: на каждый `u8s` из потока плеера: `u5n.k = u8s`; `cos.b = track`, `cos.c = dos.a` если `lyricsInfo.b` (для видео-слоя?); `ybe.b = u8s`; `vlk` обновляет `u420` значением `evs(u8s, aok)` (лайк берётся из старого `evs.b` либо `aok.b` (NEUTRAL)).
  - `exm` (`smali_classes2/exm.smali`, `extends androidx.media3.session.j`) — Media3-обёртка сессии: `qwm H` (callback), `twm G` (session), `J/K: yvh`; `H(...)`/`I(...)` — обёртки `onGetChildren`/`onGetLibraryRoot`, `K(...)` — `onSetRating`/`onCustomCommand` (в `exm.smali`/jadx `exm.java:130-250`).
  - `qwm.p` (`pwm`, volatile) — последний подготовленный список детей (`ed.smali:177-210`: `new pwm(query, aki.r(list))`, `qwm.p = pwm`, `qwm.h(pwm, page, pageSize, params)`), `qwm.j: kla` (текущая корутина `onAddMediaItems`/`d`).
- **Структуры данных очереди:**
  - `u8s` — playable (см. §1.3): `a(): Track`, `b(): String` (playableId/mediaId), `e(): pn0`.
  - `zvm` (`MediaItem`): `a: String` mediaId, `b: vvm` localConfiguration (`Uri uri` и др.), `c: uvm`, `d: ixm` (MediaMetadata), `e: qvm` (playback/selected?), `f: wvm` (requestMetadata: `a: Uri`, `b: String`, `c: Bundle`). `zvm.d(String)`/`c(Uri)`/`b(Bundle)` — фабрики (`smali/zvm.smali:304-1830`).
  - `ixm` (MediaMetadata): поля `a..J` (`smali/ixm.smali`): `a`/`e` = title/displayTitle, `b` = artist, `c` = albumTitle, `d` = albumArtist, `f` = subtitle, `g` = description, `h: Long` = durationMs?, `i: rhx` = overallRating, `j: rhx` = userRating, `k: byte[]` = artworkData, `l` = artworkDataType?, `m: Uri` = artworkUri, `H: Bundle` = extras, `I: aki<…>` = ?; (точные имена Media3-полей скрыты R8; маппинг `ixm`↔`MediaMetadata` — по `hxm`/`ixm` конструктору).
  - `hxm` (`MediaMetadata.Builder`): `a`..`y`, `H: Bundle`, `q/r: Boolean` (isBrowsable/isPlayable), `i/j: Rating`, `m: Uri` (artworkUri), `k: byte[]` (artworkData), `n..p: Integer` (artworkDataWidth/Height?), `h: Long` (durationMs?). В `z0b0.smali:2278-2359`: `hxm.e = title`, `hxm.a = title`, `hxm.f = subtitle`, `hxm.b = artist`, `hxm.c = album`, `hxm.d = artist`, `hxm.m = artworkUri`, `hxm.i = izh` (overallRating), `hxm.H = extras`.

### 3.2. Как собираются `MediaItem` и метаданные (`z0b0.l(int)`)

`smali_classes2/z0b0.smali:1904-2450` — метод `l(I)Lzvm;` (`Z0b0 implements phj, mwm, jsi, b5q`):
1. `:1916-1979`: `v0.d` (контекст билдера `awm`? поля: `b`=context, `c`=список/очередь, `d`=…, `f`=список `u8s`, `g=hf00` для `tlv.E(u8s, ...)`, `h=lqe`); `v4 = v0.f.get(index)` — `u8s`;
2. `:2021`: `fop = tlv.E(u8s, hf00)` — метаданные уведомления (`NotificationMeta`: `a=title`, `b=subtitle`, `c=album`, `d=artist`, `e=CoverMeta`, `f=duration`; `jadx/defpackage/fop.java:7-26`);
3. `:2041-2058`: `coverMeta = fop.e`; `size = np4.b(context)` (min(ширина, высота экрана) — `jadx/defpackage/np4.java:17-21`); `coverMeta.a.getPathForSize(size)` (:2071-2075) → `Uri.parse` (:2088);
4. `:2140-2164`: `jom = lqe.b` (`Media3Rating`); `extras = lqe.f(u8s, fop)` (см. ниже);
5. `:2168-2234`: `jom.b` (`aok`) → строка `"disliked"` / `"neutral"` / `"liked"` → `extras.putString("com.yandex.music.media.metadata.like_state", …)`;
6. `:2239-2260`: `extras.putBoolean("com.yandex.music.media.metadata.like_support", jom.c)`, `…dislike_support`, `jom.d`;
7. `:2269-2359`: новый `hxm`, заполнение (title/artist/album/artworkUri/`i = jom.a` `izh`/`H = extras`), `new ixm(hxm)`;
8. `:2398-2444`: `new zvm(mediaId = u8s.b(), new qvm(new ovm()), null, new uvm(new tvm()), ixm, wvm.d)` — **mediaId = playableId**.

`lqe.f(u8s, fop)Landroid/os/Bundle;` (`smali_classes2/lqe.smali:308-...`):
- `android.media.IS_EXPLICIT` (long) — если explicit (`tlv.E(u8s, bg80.e)`?)
- `com.yandex.music.media.metadata.explicit_type` (String)
- `com.yandex.music.media.metadata.seekable` (boolean)
- `com.yandex.music.media.metadata.duration` (long = `fop.f`)
- `com.yandex.music.media.metadata.is_podcast` (boolean)
- `com.yandex.music.media.metadata.dynamic` (boolean)
- `com.yandex.music.media.metadata.live` (boolean)
- `com.yandex.music.media.metadata.widget_control_type` (enum name)
- `com.yandex.music.media.metadata.color_palette` (String, из `Track.g()` → `ColorPalette.a`)
- `…` (начало метода :344-368 — флаги из `tlv.E`/`aqv.D`).

**Важно для островка:** в `ixm.extras` (`H`) сейчас **нет** `vivomusicmix.media.metadata.support_event`. Вставлять его нужно в сборку `ixm`/`hxm` (хук `hxm`/`z0b0.l`/`ixm.<init>(hxm)` или общий билдер метаданных, чтобы не терялся при `buildUpon`/обновлениях). Также `ixm.i` = `overallRating` уже `HeartRating` (`izh`) — его и нужно менять для сердечка; `ixm.m` = `artworkUri` — уже абсолютный URL обложки.

### 3.3. Обложка из `CoverMeta` / `EntityCover` / `WebPath`

- `CoverMeta` (`jadx/ru/yandex/music/data/stores/CoverMeta.java:15-27`): `a: CoverPath`, `b: d49` (тип обложки), `c: Integer` (bg color).
- `CoverPath` (`.../CoverPath.java:8-74`): абстрактный, `getPathForSize(int): String`, реализации:
  - `WebPath` (`WebPath.java:10-108`): `a: Storage` (enum `AVATARS, AVATARS_NO_CROP, AVATARS_69, MOBILE, MOBILE_SPECIAL, AFISHA, OPERATORS, VIDEOS, ENTITY_BACKGROUND_IMG, DEFAULT_LIBRARY, VIDEO_CLIP, BACKGROUND_BLUR, SPECIAL_BLOCK_IMAGE`), `getPathForSize(i)` = `storage.pathForSize(mUri, (int)(wra.w((1900-f)/1800, 0.5, 1.0) * i))`, и если результат не начинается с `http(s)://` — добавляет `"https://"`. `avatarsSizeString(i)` (`WebPath.java:41-64`): ≤30→`30x30`, ≤50→`50x50`, ≤80→`80x80`, ≤100→`100x100`, ≤200→`200x200`, ≤300→`300x300`, ≤460→`460x460`, ≤700→`700x700`, иначе `1000x1000`.
  - Замены `%%`/размера (`ru/yandex/music/data/stores/{b..n}.java`): `f` (AVATARS) `%%→"460x460"`-формат `"{size}x{size}"`; `g` `%%→"m"+size`; `h` `%%→size`; `i` (MOBILE) `%%→"mobile-small"` (i<600) / `"mobile-regular"`, +`https://`; `j` → `"mobile-special"`; `k` (AFISHA) `/orig→/%%→"/960x690_noncrop"`; `l/m` `%%→size`; `n` (ENTITY_BACKGROUND) `%%→"m1000x1000"`; `b` `%%→"{size}x{size}"`; `d` (BACKGROUND_BLUR) `replaceFirst("(\\d+x\\d+)|(%%)", "b200x200")`; `e` `%%→"m"+size`; `c` `%%→size` (как в `c.java`).
  - `EntityCover` (`ru.yandex.music.data.domainitem.EntityCover`) — обложка сущностей (в `b01`/`z0b0` не для artworkUri, а для иконок/фонов; в Media3-метаданные идёт `CoverMeta`/`CoverPath`).
  - В `z0b0` размер обложки = `np4.b(context)` = **min(ширина, высота экрана)** (например 1080 на 2400 → 1080 → `1000x1000`/`m1000x1000`). Итоговый `artworkUri` — `https://avatars.mds.yandex.net/.../{1000x1000|m1000x1000}` (или `460x460`/`m460x460`, если экран меньше). Для островка, по `vivo-protocol-spec.md` §4.2, этот URL надо нормализовать к ~400–480 px (заменить размерный суффикс на `460x460`/`m460x460` или взять `getPathForSize(480)`), но в самом APK для метаданных берётся экранный размер.

---

## 4. Плейлисты пользователя

### 4.1. Модели и репозитории

- `PlaylistHeader` (см. §2.3): `a` kind/uuid, `b` name, `c: User`, `g` = число треков, `k` = nativePlaylistId, `l` = ревизия, `p: CoverInfo`, `O(): PlaylistId`. `PlaylistId`: `a=uid`, `b=kind`; `d()`=`uid:kind`.
- `Playlist` (в `ru/yandex/music/data/playlist/Playlist.java`): `getA(): PlaylistHeader`, треки/треки-обёртки; `PersonalPlaylist`/`PersonalPlaylistHeader` — для персональных (волна/подборки).
- `hbl` → `pjr` (`akr`) — офлайн-репозиторий плейлистов (см. §2.3):
  - `akr.b(str, PlaylistHeader, cont)` — **получить треки плейлиста** (native → `rat.g`, иначе `rat.f(uid, PlaylistId, true)`);
  - `akr.g(PlaylistHeader, cont)`, `akr.i(long, cont, str)` — загрузка/обновление;
  - `akr.d(fn)` — Flow/наблюдение Room-таблиц `playlist`/`playlist_track` (`zcm.f`);
  - `akr.a/j/k` — добавление/синк/диффы.
- `rat` (`smali/rat.smali`) — реализация `bat`: Room + сеть (`nlt`, `zcm`; `nlt` — gRPC/сеть?); `mn40` — DAO лайков/плейлист-треков (`mn40.a/b/c`), `tjt` — очередь изменений (`tjt.a(String, long, List, Integer, cont)`, `tjt.b(cont, String, List)`).
- **API:** `UsersPlaylistApi` (см. §2.3): список плейлистов пользователя `users/{uid}/playlists` / `…/playlists/{kind}`, спец-плейлисты `users/{uid}/playlists/special/{type}`, треки — в этих же ответах (`rich-tracks=true`) или `TracksApi.b/c` (`POST tracks?with-positions=true`).
- `ltn`/`opd`/`p9l`/`q9l`/`e5d` — **UI/Compose-слой**, не репозиторий: `ltn.java` — лямбда-корутина (`Function2`), `opd.java:5-41` — обёртка `pva.b.b(yqp.m(hj6.class))`, `e5d.java` — Composable/экран (строки `your_dislikes`, `collection_block_favorite_artists`, `PlaylistHeader` и т.д.); `q9l`/`p9l` — лямбды `e5d`. В `hbl`/`akr`/`pjr`/`oe00`/`rat` — данные.

### 4.2. Id в Media3 browse-дереве Яндекса

- Корень: `"media_browser_root_id"` (и `"media_suggested_browser_root_id"` для suggested) — `qwm.smali:378-386`, `qwm.smali:792-811`, `zrz.smali:9886-9942`, `y03.n()` :4921-4930 (`this.m.a(a.c("media_browser_root_id"))`).
- Дети корня (`y03.j`, `y03.m` → `jky` → `zvm`, `y03.smali:3339-3532`): **табы** `r830` (id/название/подзаголовок/обложки/блоки; `jadx/defpackage/r830.java:5-46`), у `jky`:
  - `mediaId` = `"tab_prefix_" + tab.c()` (в `y03.smali:3772` `const-string "tab_prefix_"`, `r830.c()` — id таба);
  - `title` = `r830.d()`;
  - `artworkUri` = `CoverPath`/иконка (в `k`/`j` подставляется `Uri` через `jky.a`);
  - `isBrowsable=true`, `isPlayable=false` (`y03.smali:3411-3424`), `new zvm(mediaId, …, ixm, …)`.
  - Табы с иконками CarPlay: `y03` содержит строки `"CarPlay_main"`, `"CarPlay_nonmusic"`, `"CarPlay_collection"`, `"CarPlay_kids"` (`y03.smali` строки 3355-3490 в jadx `y03.java`; это Android Auto/CarPlay-ветка), но принцип тот же.
- Другие id (из `i03`, `jadx/defpackage/i03.java:5-50`): `"DOWNLOADED_TRACKS_BLOCK_MEDIA_ID"`, `"DOWNLOADED_ALBUMS_BLOCK_MEDIA_ID"`, `"DOWNLOADED_PLAYLISTS_BLOCK_MEDIA_ID"`, `"DOWNLOADED_TRACKS_MEDIA_ID"`, `"DOWNLOADED_ALBUMS_MEDIA_ID"` (?? см. `i03`: `DOWNLOADED_ALBUMS_BLOCK`, `DOWNLOADED_PLAYLISTS_BLOCK`, `DOWNLOADED_TRACKS`, `DOWNLOADED_KIDS_*`, `DOWNLOADED_ARTISTS_BLOCK`, `DOWNLOADED_AUDIOBOOKS_BLOCK`, `DOWNLOADED_PODCASTS_BLOCK`, `DOWNLOADED_EPISODES`, `DOWNLOADED_CHAPTERS`, `DOWNLOADED_ALL_*`); обработка — `y03.o(String)` (`y03.smali:4949-...`, `y03.java:564-657`) через `n13` (downloads).
- `hr6`/`aj6` id блоков коллекций: `"collection_favourite_playlist_id"`, `"collection_dislikes_id"`, `"collection_sections_id"`, `"collection_wave_id"`, `"collection_favourite_artists_id"`, `"collection_downloaded_tracks_id"`, … (`hr6.java:19-30`, `aj6.java:6-13`) — это **id блоков в UI/коллекциях (значения `a`)**, а не обязательно значения `mediaId`. В Media3-дереве (`v7j`) «Мне нравится» однозначно опознаётся по `mediaId = "COLLECTION_FAVOURITE_PLAYLIST_PLAYABLE_MEDIA_ID"` → `PlaylistId(uid, "3")` (`v7j.smali:4545-4649`); для Android Auto/CarPlay-табов `y03` формирует `mediaId = "tab_prefix_" + tab.id` (`r830.c()`, см. выше). Соответствие `tab.id` ↔ `collection_*_id` берётся из конфига табов (`f43`/`k43`), в статике не проверялось (**не подтверждено**); для островка надёжнее использовать `COLLECTION_FAVOURITE_PLAYLIST_PLAYABLE_MEDIA_ID` / собственные `vivomusicmix_*` id, а не `tab_prefix_*`.
- `ve00.a(str)` (root item) кладёт `mediaId = str`, `hxm.q=TRUE` (browsable), `hxm.r=FALSE` (playable), extras `android.media.browse.CONTENT_STYLE_*_HINT` (`ve00.smali:232-430`).
- `qwm.e(onGetItem)` умеет вернуть только `media_browser_root_id` / `media_suggested_browser_root_id` (иначе `-3`); остальные id (табы/треки) в текущем коде Яндекса через `onGetItem` не разрешаются (только `onGetChildren` + `onAddMediaItems`).
- **«Мне нравится» = плейлист `kind = "3"`** (`PlaylistId(uid, "3")`; `v7j.smali:4605-4621`). Прямой путь: `UsersPlaylistApi.d(uid, "3")` → `GET users/{uid}/playlists/3?rich-tracks=true` (или `f` со списком kind, или `i` special); в Media3 — через `COLLECTION_FAVOURITE_PLAYLIST_PLAYABLE_MEDIA_ID`.

---

## 5. Рекомендации: 5 точек входа (хуки) и что брать из приложения, а что — своим запросом

1. **Лирика — `com.yandex.music.shared.lyrics.api.e.a(String, k9m, Long, Continuation)` (return) + `defpackage.t8m.a(...)` (вход).**
   - Даёт: `trackId`, `format` (`LRC`/`TEXT`), `lyricId`, `rawFile` (полный LRC или plain text), `syncLyrics` (разобранные строки). `t8m.a` — на входе сразу сырой текст файла и `trackId`/`format`, без парсинга.
   - Альтернатива без хука `e.a`: читать `f9m.e.getValue()` (`dam` → `u8m.a` → `a.g`) из VM `s7t.z` (плеер) или `o8m.n`/StateFlow (`l8m` → `k8m.b`), но это работает только пока открыт экран/шторка и только для текущего трека.
   - **Ограничение:** приложение грузит лирику только при открытом экране плеера (`f9m.c = TRUE` в `urs.onResume`) или шторке `o8m`. Для фоновой выдачи на островок мод должен либо сам вызвать `e.a`/HTTP, либо разбудить загрузку (например, установить `f9m.c=true`/вызвать `z8m`/`x03` — не проверялось, **не подтверждено**).
   - Свой HTTP: `GET https://api.music.yandex.net/tracks/{trackId}/lyrics?format=LRC&durationMs={Track.e}&timeStamp={unixSec}&sign={base64(HMAC-SHA256("p93jhgh689SBReK6ghtw62", trackId+unixSec))}`, заголовок `Authorization: OAuth <token>`; затем `GET downloadUrl` (ответ `result.downloadUrl`). Токен — из сессии/интерцептора (`b14.java:473-492`).
   - Проверка `Track.LyricsInfo`: `b` = есть синхронный LRC (`k9m.LRC`), `a` = есть только текст (`k9m.TEXT`, не синхронизируется). Если оба `false` — текста нет.

2. **Лайк — `defpackage.y2n`/`meo` (`a/b/d/e`) или `lrk.p/w` (напрямую с `u8s`), а для события из Media3 — `ovz.b` (custom-command `ru.yandex.music.action.ADD_LIKE`/`REMOVE_LIKE`).**
   - Вход `u8s` текущего/очередного трека: `pqa.N(controller)` (текущий), `pmv.W(controller)` (очередь), `evs.a` (UI-состояние), `zrz` уже ищет `u8s` по `mediaId` из Bundle `com.yandex.music.session.MEDIA_ID`.
   - `meo.d(u8s)` = лайк, `meo.b(u8s)` = снять лайк/дизлайк; `meo.a(u8s)` = flow рейтинга. `meo` — DI-singleton (`pva.b.b(yqp.m(lrk.class), true)`).
   - Сеть уйдёт сама через `lrk → wqk → wl40.k → (tjt/mn40) → ctk → LikesDislikesApi` (`users/{uid}/likes/tracks/actions/add|remove`, тело `{"tracks":[{"trackId": "<CompositeTrackId.e()>", "clientTimestamp": …}]}`) — т.е. **не нужно вручную дёргать HTTP**, если вызвать штатный путь. Но: `wl40.k` меняет `wl40.i` оптимистично; реальный сетевой синк идёт через `imr`/`dor` (**не подтверждено**, вызывается ли `imr` сразу или отложенно; `ctk.g/j` в `imr` подтверждены).
   - Для мгновенного сердечка на карточке: после вызова обновить `MediaMetadata.overallRating = HeartRating(newState)` и `extras` (с `support_event=4095L`) у элементов очереди с тем же `mediaId` (`replaceMediaItem`), `setCustomLayout`, `notifyChildrenChanged("vivomusicmix_favorite_list", count, null)` — как в `vivo-protocol-spec.md` §4.3.
   - Синк UI ↔ карточка: читать `wl40.i` (Map) / `evs.b` / `meo.a(u8s)`; писать — через `meo.d/b` (тогда карточка и UI сходятся).

3. **Метаданные/Media3-дерево — `qwm` (Callback) + `z0b0.l(int)` + `ve00.a(String)` + `androidx.media3.session.j.x(...)` + `exm`.**
   - `qwm` (`onGetLibraryRoot/onGetChildren/onGetItem/onAddMediaItems/onCustomCommand`) — сюда встраивать собственные id `vivomusicmix_*` (`current_list`, `favorite_list`, `local_list`, `playlist:<id>`) и `notifyChildrenChanged`; `qwm.e` сейчас знает только `media_browser_root_id`/`media_suggested_browser_root_id` — наш `onGetItem` должен вернуть папки для `vivomusicmix_*` (иначе дефолтный `onSubscribe` не подпишет контроллер).
   - `z0b0.l(int)` / `ixm`/`hxm` — единственное место сборки метаданных из `lqe.f(u8s, fop)`: сюда добавлять `support_event` (`putLong("vivomusicmix.media.metadata.support_event", 4095L)`), сохранять его при `buildUpon`/`replaceMediaItem`; здесь же уже есть `overallRating` (`izh`), `artworkUri` (https, `getPathForSize(np4.b(ctx))`), `extras` с `like_state/like_support/dislike_support/...`.
   - `androidx/media3/session/j.x` / `qwm.i` — перевод `HeartRating` в `ADD_LIKE/REMOVE_LIKE`; если мы шлём `setRating` на свою сессию — он попадёт в `ovz.b`.
   - `ve00.a(str)` — корневой folder-item (`browsable=true, playable=false`, `CONTENT_STYLE_*_HINT`); `y03`/`v7j` — примеры построения детей/резолва `mediaId` в playable (для своих списков нужно строить `zvm` с корректными `mediaId`/`metadata`/`localConfiguration`, иначе `onAddMediaItems`/ExoPlayer упадут).
   - **Осторожно:** `qwm.c(onAddMediaItems)` (`v7j`) резолвит mediaId по префиксам (`COLLECTION_FAVOURITE_PLAYLIST_PLAYABLE_MEDIA_ID`, `track_playable_base_prefix_…`, `playlist_playable_prefix_…` и т.д.) через внутренние `kr0`/`m43`/`t13`/`cz2`; для произвольного трека не из текущей очереди/кэша `t13` возможны `"track media id is corrupted"`/`"There are no tracks for such contentId"`/`FailedAssertionException`. Для своего списка «Мне нравится» можно отдавать mediaId `COLLECTION_FAVOURITE_PLAYLIST_PLAYABLE_MEDIA_ID` (Яндекс сам откроет плейлист kind=3) либо треки в формате `track_playable_base_prefix_<trackId> track_playable_content_id_<albumId>`; для треков вне кэша — возвращать `MediaItem` с готовым `localConfiguration`/URI или сначала подгрузить трек в `t13`. Сценарий «клик по треку из своего favorite_list, которого нет в очереди» на устройстве не проверялся — **риск, не подтверждено**.

4. **Списки/плейлисты — `wl40.i` (лайкнутые треки), `akr`/`hbl`/`rat` (плейлисты), `n13`/`y03.o` (скачанное).**
   - Лайкнутые: `wl40.i` (Map ключ `CompositeTrackId.e()` → `aok`), `lrk.j(String)` (`map[key]==aok.a`), `oe00.a/b/c/d`; `Track` по ключу — из БД/`TracksApi` или из текущей очереди.
   - Плейлисты: `hbl.b()` → `pjr` (`akr`): `b(str, PlaylistHeader, cont)` — треки, `akr.d(fn)` — наблюдение Room; `rat` — кэш/сеть (`UsersPlaylistApi`), `PlaylistHeader.O()` → `PlaylistId(uid, kind)`. Сеть: `GET https://api.music.yandex.net/users/{uid}/playlists?rich-tracks=…`, `GET users/{uid}/playlists/{kind}?rich-tracks=true`, `GET users/{uid}/playlists/special/{type}?richTracks=true` (`UsersPlaylistApi.java`).
   - Скачанное: `n13.a()/b()/c()` (`fu2`/`s13`/`js0`), `y03.o(String)` по id из `i03` (`DOWNLOADED_*`); локальные файлы/БД — внутри этих репозиториев (**детально не разбирал — не подтверждено**).
   - Что без токена: только то, что уже в памяти (StateFlow `wl40.i`, `evs`, `f9m.e`, Room-кэш `zcm` через `rat`/`akr`). Всё остальное — сеть с OAuth-токеном.

5. **Очередь/текущий трек — `s7t`/`u5n`/`vlk`/`evs` (UI) или `lns`/`pqa`/`pmv` (Media3-плеер).**
   - `lns.H0()` / `lns.L0()` — текущие `ixm`/`zvm`; `pqa.N(controller)` / `pmv.W(controller)` — текущий/очередь `u8s`.
   - `s7t.C.k` (`u5n.k: u8s`), `s7t.q.c` (`u420` → `evs(u8s, aok)`), `s7t.z` (`f9m`: `c` видимость, `e` лирика) — готовые StateFlow для хука без рефлексии внутренних коллекторов.
   - `t6t.java:33-70` — пример корректной сборки `evs` (не затереть `aok` при смене `u8s`).

**Что не подтверждено / открытые вопросы:**
- Точный триггер сетевого синка лайков (`imr`/`dor`): вызывается ли `imr.m` сразу из `wl40`/`auth`-событий или по таймеру/сети; в `wl40.k` сетевого вызова нет, только `wl40.i`/аналитика/`tjt`/`mn40`.
- Точный `kind`/`type` для `users/{owner}/playlists/special/{type}` и соответствие `tab.id` ↔ `collection_*_id` в конфиге табов (`f43`/`k43`) — не проверялись; подтверждено только `PlaylistId(uid, "3")` для «Мне нравится» (`v7j.smali:4617`).
- Точный разделитель в `playlist_playable_prefix_`/`kind_prefix` (в smali `"kind_prefix"` без явного `_`, далее `b0`; вероятно `kind_prefix_<kind>`) — не проверен.
- Точная семантика `u8s.b()` (playableId) для всех типов, кроме `do40` (счётчик `b9s`) и префиксных mediaId из `v7j`; для элементов, добавленных из внешних списков, mediaId может быть иным.
- Детали `n13`/`fu2`/`s13` (скачанные треки) и `s13`-потоков.
- `j0b.m` (проверка контроллера в `ovz.e`) и `fxu.g` (проверка `u8s` для дизлайка) — точные смыслы не расшифрованы.
- Наличие `RICH_JSON`-вызовов в рантайме (в статике не найдено; вероятно, фича выключена/удалена).
- `f9m.c=true` / вызов `z8m`/`x03` из мода для фоновой загрузки лирики — не проверялось на устройстве.
