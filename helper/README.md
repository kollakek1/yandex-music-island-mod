# direct-mod / helper — прямой smali-мод Яндекс Музыки 2026.12.2 для OriginOS Island

Пакет `com.kolla.ymisland` (Java 8, только `android.jar`, без AndroidX/Xposed/org.json),
smali-патчи ядра и скрипты сборки. Работает без root в переименованном APK (`com.kugou.android`).

```
work/direct-mod/helper/
├─ apply-core-patches.ps1        # идемпотентный патч 3 smali-файлов + перенос twm/b14 в smali_classes8
├─ build-helper.ps1              # javac + d8 (+ smali для перенесённых классов) -> out/classes8.dex
├─ run-tests.ps1                 # JVM-самотест чистой логики (52 проверки, включая живой LRCLIB)
├─ src/com/kolla/ymisland/
│  ├─ IslandPatch.java           # точка входа: onBuildMetadata / onSessionCreated / onAuthHeader + API
│  ├─ IslandProtocol.java        # ключи/опечатки протокола vivo (meida/meidia и т.д.)
│  ├─ Http.java                  # HttpURLConnection-клиент (Result{code,body,ok()})
│  ├─ Json.java, JsonUtil.java   # свой терпимый JSON-парсер (дубликаты ключей не ломают разбор)
│  ├─ Lrc.java                   # нормализация/обрезка LRC (<=180 КБ UTF-8)
│  ├─ YandexLyrics.java          # uid, анонимный поиск trackId, HMAC-подпись, /tracks/{id}/lyrics
│  └─ LyricsFallback.java        # LRCLIB -> Musixmatch -> NetEase (+ эвристики plausible/sameSong)
├─ test/com/kolla/ymisland/HelperSelfTest.java
└─ out/
   ├─ helper-classes/            # скомпилированные .class helper'а (25 шт.)
   ├─ dex/classes8.dex, classes8.dex  # готовый helper-dex (с перенесёнными twm+b14; см. ниже)
   ├─ moved-smali/               # копия патченных twm.smali/b14.smali, из которых собран moved.dex
   └─ test-classes/
```

> `IslandBrowse.java` в этом каталоге нет — его пишет browse-агент
> (`work/direct-mod/browse/src/com/kolla/ymisland/IslandBrowse.java`). Он компилируется вместе с helper
> через `build-helper.ps1 -Sources ...` (проверено: сборка с реальным `IslandBrowse.java` проходит).

---

## 1. Smali-патчи: `apply-core-patches.ps1`

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\apply-core-patches.ps1 <путь-к-корню-apktool>
# <корень> — папка, где лежат smali\, smali_classes2\, smali_classes3\ (рабочая КОПИЯ apktool-дерева;
# оригинальный yandex-music-apk\decompiled\apktool не трогаем)
```

Скрипт идемпотентен (повторный запуск выводит `already patched` и ничего не дублирует),
читает/пишет UTF-8 без BOM, сохраняет переводы строк.

| Файл | Что вставляется | Точка |
|---|---|---|
| `smali/ixm.smali` | `invoke-static {p1}, Lcom/kolla/ymisland/IslandPatch;->onBuildMetadata(Ljava/lang/Object;)V` | `<init>(Lhxm;)V`, сразу после `.locals 7` (до первого чтения полей `hxm`) |
| `smali_classes2/twm.smali` → **переносится в `smali_classes8/twm.smali`** | `invoke-static {p0}, Lcom/kolla/ymisland/IslandPatch;->onSessionCreated(Ljava/lang/Object;)V` | `<init>(...)V`, перед единственным `return-void` (после `iput-object v0, p0, Ltwm;->a:Lexm;`) |
| `smali_classes3/b14.smali` → **переносится в `smali_classes8/b14.smali`** | `invoke-static {v1}, Lcom/kolla/ymisland/IslandPatch;->onAuthHeader(Ljava/lang/String;)V` | в `b14.invoke` после `new-instance v11, Ljen; invoke-direct {v11}, Ljava/lang/Object;-><init>()V` и перед `const-string v2, "Authorization"` — в этой точке `v1 = "OAuth " + token`, `v11` уже новый `Ljen` |

Скрипт проверяет структуру (наличие метода, единственный `return-void`, якорь `"OAuth "` рядом с
`Authorization`), при несоответствии падает с ошибкой, не портя файл.

### Почему `twm.smali` и `b14.smali` переносятся в `smali_classes8/`

В оригинальном APK `classes2.dex` и `classes3.dex` уже содержат **ровно 65536 `method_ids`**
(16-битный предел DEX; проверено по заголовкам dex из `base.apk`):

| dex | было method_ids | после переноса | свободных слотов |
|---|---|---|---|
| `classes.dex` (`smali`) | 59200 | **59201** (наш `onBuildMetadata`) | 6335 |
| `classes2.dex` (`smali_classes2`) | 65536 | **65521** (без `twm`) | **15** |
| `classes3.dex` (`smali_classes3`) | 65536 | **65517** (без `b14`) | **19** |
| новый `classes8.dex` | — | **508** (25 helper-классов + `twm` + `b14`) | много |

Любая новая ссылка на метод в насыщенном dex (наш вызов `IslandPatch.*` либо 5 вызовов
`IslandBrowse.*` из browse-патчей `exm.smali`/`qwm.smali`) даёт
`Unsigned short value out of range: 65536` при сборке `smali.jar` — это ограничение формата DEX,
а не smali. Перенос `twm`/`b14` в новый `classes8.dex` освобождает 15 и 19 слотов соответственно:
- наш вызов в `twm` теперь живёт в `classes8` (запас не тратит);
- 5 новых ссылок browse-патчей в `smali_classes2/exm.smali`, `qwm.smali` помещаются в 15 слотов
  (остаётся 10);
- пути `smali_classes2/exm.smali` и `qwm.smali`, которые патчит `apply-browse-patches.ps1`, не меняются.
- `smali_classes8/` создаётся скриптом; в нём лежат только `twm.smali` и `b14.smali` (root-классы).

Если в `smali_classes2`/`smali_classes3` понадобятся ещё новые ссылки на методы — двигайте
затрагиваемые классы в `smali_classes8` (или другой новый dex), а не пытайтесь обойти лимит.

---

## 2. Сборка dex: `build-helper.ps1`

```powershell
# helper + перенесённые twm/b14 (обязательно для core-патчей) -> out\classes8.dex
.\build-helper.ps1 -MovedSmali "<root>\smali_classes8"

# финальная сборка helper + browse + twm/b14 (IslandBrowse.java компилируется в тот же dex)
.\build-helper.ps1 -MovedSmali "<root>\smali_classes8" `
                   -Sources "..\browse\src\com\kolla\ymisland\IslandBrowse.java"

# только helper (без smali), для изолированной проверки
.\build-helper.ps1            # out\helper-classes + out\classes8.dex (без twm/b14!)
```

Параметры:
- `-MovedSmali <пути>` — файлы/папки `.smali` (например `<root>\smali_classes8`): копируются в
  `out\moved-smali`, собираются `tools\smali\smali.jar` (`-a 28`) в `out\moved.dex` и передаются на вход `d8`
  вместе с `.class`-файлами. Результат — один общий `classes8.dex`.
- `-Sources <пути>` — дополнительные Java-файлы/папки (например `IslandBrowse.java`), компилируются
  `javac` вместе с `src\` и попадают в тот же dex.
- `-OutDir <папка>` — альтернативный выход (по умолчанию `helper\out`).
- `-DexName <имя>` — имя dex (по умолчанию `classes8.dex`).
- `-NoDex` — только `javac` в `out\helper-classes` (используется `run-tests.ps1`).

Что делает скрипт:
1. `javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -classpath <android.jar> -d out\helper-classes ...`
   (`android.jar` ищется в `ANDROID_HOME`/`%LOCALAPPDATA%\Android\Sdk\platforms\android-35\android.jar`).
2. Если задан `-MovedSmali`: `java -cp "tools\smali\*" ...smali.Main assemble -a 28 -j 4 -o out\moved.dex out\moved-smali`.
3. `java -cp <build-tools\35.0.0\lib\d8.jar> com.android.tools.r8.D8 --min-api 32 --lib <android.jar> --output out\dex <moved.dex> <все .class>`
   → `out\dex\classes8.dex` → копия `out\classes8.dex`. Если d8 выдал больше одного dex — ошибка.

### ВАЖНО про версию dex и `-a 35`

В `tools\smali` лежит **smali 3.0.8**. Его `assemble -a 35` пишет magic `dex\n041` с **header_size = 112**,
тогда как DEX 041 требует 120: `dexdump` 35.0.0 падает с `Header size is 112 but 120 was expected`,
а `d8` — с `Dex file with version '41' cannot be used with min sdk level 'Sv2'`. Поэтому для сборки
используйте **`-a 28`** (получается DEX 039, как минимум совместим с minSdk 32) или `-a 34` (DEX 040).
В `build-helper.ps1` для moved-smali уже стоит `-a 28`.

### Полный цикл пересборки трёх dex + helper (после `apply-core-patches.ps1` и browse-патчей)

```powershell
$root   = "<рабочая-копия-apktool>"       # с patched smali, smali_classes2, smali_classes3, smali_classes8
$stage  = "..\stage\base"                  # stage-папка pack-скрипта (см. pack\README.md)
$smali  = "tools\smali\*"
$main   = "com.android.tools.smali.smali.Main"

java -Xmx4g -cp $smali $main assemble -a 28 -j 4 -o "$stage\classes.dex"  "$root\smali"
java -Xmx4g -cp $smali $main assemble -a 28 -j 4 -o "$stage\classes2.dex" "$root\smali_classes2"
java -Xmx4g -cp $smali $main assemble -a 28 -j 4 -o "$stage\classes3.dex" "$root\smali_classes3"

.\build-helper.ps1 -MovedSmali "$root\smali_classes8" `
                   -Sources "..\browse\src\com\kolla\ymisland\IslandBrowse.java"
Copy-Item .\out\classes8.dex "$stage\classes8.dex" -Force
```

В `stage\base` кладутся **`classes.dex`, `classes2.dex`, `classes3.dex`** (замена существующих записей
`base.apk`) и новый **`classes8.dex`**. `classes4.dex`…`classes7.dex` остаются оригинальными из `base.apk`.
Пакетчик `work\direct-mod\pack\build-pack.ps1` заменяет/добавляет записи stage и кладёт dex'ы как `STORED`.

Проверено локально (полные папки, не «3 файла»):
- `smali` (патченый `ixm`) → `classes.dex`: exit 0, methods 59201, classes 10130, 9 906 016 Б;
- `smali_classes2` (без `twm`) → `classes2.dex`: exit 0, methods 65521, classes 9474, 11 487 824 Б;
- `smali_classes3` (без `b14`) → `classes3.dex`: exit 0, methods 65517, classes 13077, 13 429 476 Б;
- совместно с `apply-browse-patches.ps1` (5 новых вызовов `IslandBrowse.*` в `exm`/`qwm`) `smali_classes2`
  → `classes2.dex`: exit 0, methods **65526** (10 свободных слотов), classes 9474;
- `smali_classes8` (патченые `twm`+`b14`) + helper → `classes8.dex`: exit 0, 27 классов, 508 method_ids, 68 708 Б;
- то же + реальный `IslandBrowse.java` → `classes8.dex`: exit 0, 100 312 Б (36 class-файлов);
- все dex'ы открываются `dexdump` 35.0.0 (DEX 039), вызовы `IslandPatch.onBuildMetadata/onSessionCreated/onAuthHeader`
  присутствуют в дизассемблере.

---

## 3. Что делает helper во время работы

### 3.1 `onBuildMetadata(Object hxm)` — из `ixm.<init>(Lhxm;)V`

- Кэширует `Field`'ы `hxm` (`a, e, h, H, i, j, r`) по классу (рефлексия, `setAccessible(true)`), ошибки логирует.
- Пропускает папки: `hxm.r == Boolean.FALSE` (`isPlayable=false`).
- Пропускает пустые builder'ы (`a==null && e==null && h==null && H==null && i==null && j==null`) — в т.ч.
  статический `ixm.K` (`new ixm(new hxm())` в `<clinit>`).
- Зеркалит рейтинг: если `hxm.j == null && hxm.i != null` → `hxm.j = hxm.i` (framework `RATING` в `hjk.o`
  берётся из `ixm.j`, а `z0b0.l` пишет только `i` → `USER_RATING`).
- Copy-on-write `hxm.H`: если в Bundle уже лежит `vivomusicmix.media.metadata.support_event` типа `Long`
  со значением `4095L` — ничего не делает; иначе создаёт `new Bundle(old)` (или новый Bundle) и кладёт
  `putLong("vivomusicmix.media.metadata.support_event", 4095L)` (строго `Long`). Исходный общий Bundle
  (`dwm.a.I`, `s9f.l0.I`) не мутируется.
- Вызывается на горячем пути из разных потоков; всё в `try/catch`, ошибки — не чаще раза в 5 с.
- Для browse-элементов, которые строит `IslandBrowse`, `onBuildMetadata` тоже сработает (support_event +
  зеркало `i→j`), но `IslandBrowse` всё равно должен сам выставлять `q`/`r` (обязательны для `wkk.d`).

### 3.2 `onSessionCreated(Object twm)` + фоновый тикер

- Вызывается в конце `twm.<init>` (после `this.a = new exm(...)`). Сохраняет `WeakReference<Object>` на `twm`,
  резолвит `Context` из `twm.a` (`exm`) → поле `f` (`androidx.media3.session.j.f`, контекст сервиса →
  `getApplicationContext()`), fallback — `ActivityThread.currentApplication()`.
- Резолвит `Handler` из `exm.l` — это Handler на `Media3Looper` (`HandlerThread("Music:Media3Looper")`).
  Все чтения плеера и вызов `twm.n(Bundle)` выполняются на этом looper'е (через `handler.post`;
  если уже на нём — синхронно). Если handler недоступен — прямой вызов с предупреждением в logcat.
- Запускает один daemon-поток `YandexIslandTicker` (интервал **750 мс**, без накопления очереди —
  `AtomicBoolean POLL_PENDING`). При повторном `onSessionCreated` (пересоздание сессии) ссылка обновляется,
  состояние сбрасывается, чтобы `lrc_change` ушёл в новую сессию.
- На каждом тике (на Media3Looper):
  - `player = twm.f()` (`lns`), `item = player.L0()` (`zvm`); если `item == null` — состояние сбрасывается,
    ничего не отправляется;
  - `mediaId = item.a` (`String`), `meta = item.d` (`ixm`);
  - `title = meta.a`, `artist = meta.b` (`CharSequence.toString()`);
  - `durationMs`: extras `meta.I.getLong("com.yandex.music.media.metadata.duration")` (мс), fallback `meta.h` (`Long`);
  - кандидат `trackId` из extras (`originalTrackId`, `...track_id`, `trackId`, …), если чисто цифровой.
- **Идентичность трека** = `mediaId + title + artist + durationMs`. Причина: `mediaId` — это playableId
  («1», «2», … из счётчика `b9s`), который может совпасть у разных треков; плюс так корректно ловятся
  случаи, когда метаданные дозаполнились. Для протокола всё равно отправляется исходный `mediaId`.
- **Смена трека**:
  1. сразу `lrc_change` с пустым `lyric` (сброс старого текста на карточке);
  2. если для трека есть кэш LRC (LRU 40 в памяти процесса) — сразу `lrc_change` с полным текстом;
  3. иначе — фоновый поиск в пуле из 2 daemon-потоков `YandexIslandLyrics-*` (задача, ставшая неактуальной
     до старта, пропускается; результат кэшируется по идентичности трека).
- **Поиск текста**:
  1. Если уже перехвачен OAuth-токен: `trackId` (кандидат или анонимный `GET /search?text=...&type=all&page=0`
     со скорингом как в bridge `YandexApi.findTrackIdBySearch`) → `GET /tracks/{id}/lyrics?format=LRC[&durationMs=..]&timeStamp=..&sign=..`,
     где `sign = base64(HMAC-SHA256("p93jhgh689SBReK6ghtw62", trackId + timestampSec))` → скачивание `downloadUrl`
     (с токеном; при неудаче — без) или inline `lyrics`/`lrc` → `Lrc.normalizeSynced` (нужны таймкоды).
  2. Если Яндекс не дал синхронный текст — `LyricsFallback.find(artist, title, durationMs)`:
     **LRCLIB** (3 варианта запроса, скоринг по длительности) → **Musixmatch** (токен в памяти процесса,
     `macro.subtitles.get`, проверка `sameSong`) → **NetEase** (поиск + `/api/song/lyric`, чистка credit-строк).
     Каждый результат проходит `plausible`: ≥3 строк с таймкодами, для кириллической песни — кириллица,
     отсев «La la la»-фейков; обрезка до 180 КБ UTF-8 (`Lrc.truncateForBinder`).
  3. Таймауты: Яндекс 15с/20с; fallback 3с/4.5с на запрос.
- **Готовый текст**: `deliverLyrics(sig, mediaId, lrc)` на Media3Looper проверяет, что трек всё ещё текущий,
  обновляет `currentLrc`/`lastLrcPushAt` и отправляет `lrc_change` с полным LRC.
- **Переотправка**: пока трек играет и `currentLrc` не пуст, каждые **≥25 000 мс** (`LRC_RESEND_MS`) шлётся
  повторный `lrc_change` (для поздно подключившихся контроллеров). Если текста нет — не шлётся ничего
  (кроме пустого события при смене трека). Повторный поиск для того же трека — не чаще чем раз в **10 минут**
  и только пока он текущий (защита от спама при инструменталах/ошибках сети).
- **Отправка extras**:
  ```java
  Bundle b = new Bundle();
  b.putString("vivomusicmix.meida.extra.key.action", "vivomusicmix.extra.lrc_change"); // meida — опечатка vivo
  b.putString("vivomusicmix.extra.key.lyric", lrc);                                    // "" для сброса
  b.putString("vivomusicmix.extra.key.meidia_id", mediaId);                            // meidia — опечатка vivo
  ```
  вызывается `twm.n(Bundle)` (`setSessionExtras`: `exm.E = new Bundle(b); exm.d(new tum(b))`) через рефлексию
  на Media3Looper. Лог: `sent lrc_change mediaId=... lyricLen=...`.

### 3.3 `onAuthHeader(String header)` — из `b14` (OAuth-интерцептор)

- Принимает `v1` = `"OAuth <token>"`; обрезает префикс `OAuth ` (case-insensitive), пустые игнорирует.
- Если токен новый: `authToken = token`, сбрасывает `uid`, логирует только длину токена (сам токен в logcat
  не пишется) и запускает daemon-поток `YandexIslandUid`: `GET https://api.music.yandex.net/account/status`
  (`result.account.uid` / `result.uid`, иначе `/account/about`) → `uid` в static volatile.
- Повторные вызовы с тем же токеном — быстрый выход по `volatile`-сравнению (точка вызывается на каждом
  авторизованном HTTP-запросе приложения).
- Токен живёт только в памяти процесса (в SharedPreferences не пишется).

### 3.4 Логи `logcat` (тег `YandexIslandMod`)

```
adb logcat -s YandexIslandMod
```
Ключевые сообщения: `onSessionCreated: session captured ...`, `ticker started`, `OAuth token captured (len=...)`,
`uid resolved: ...`, `lyrics search: "..." / "..."`, `lyrics found: source=... len=...`, `lyrics not found ...`,
`sent lrc_change mediaId=... lyricLen=...`, `no current media item`, `... failed: ...` (ошибки throttle 1/5с).

---

## 4. Публичный API для `IslandBrowse` и других патчей

Класс `com.kolla.ymisland.IslandPatch` (все методы статические, потокобезопасные, не бросают исключений):

| Метод | Назначение |
|---|---|
| `void onBuildMetadata(Object hxm)` | хук `ixm.<init>(Lhxm;)V` (см. 3.1) |
| `void onSessionCreated(Object twm)` | хук `twm.<init>` (см. 3.2) |
| `void onAuthHeader(String header)` | хук OAuth-интерцептора `b14` (см. 3.3) |
| `String getToken()` | текущий OAuth-токен без `"OAuth "`; `""` если ещё не перехвачен |
| `String getUid()` | uid аккаунта или `""`; при необходимости запускает фоновый резолв (не блокирует) |
| `String waitForUid(long timeoutMs)` | ждёт uid до `timeoutMs` (не вызывать на main-потоке!); `""` по таймауту/без токена |
| `Context getAppContext()` | application context из `exm.f` (fallback `ActivityThread.currentApplication()`); может быть `null` до создания сессии |
| `Object getSessionWrapper()` | объект `twm` (MediaLibrarySession-обёртка) или `null`; fallback — `twm.c[""]` через рефлексию |
| `String getCurrentMediaId()` | живой `zvm.a` текущего элемента (или последний известный из тикера); никогда не `null`, `""` если пусто |
| `Http.Result httpRequest(String method, String url, String token, String body, String contentType)` | универсальный HTTP-запрос (для URL с `yandex` добавляет `X-Yandex-Music-Client`/UA, при токене `Authorization: OAuth ...`); таймауты 15с/20с; ошибка → `code=-1` |
| `Http.Result httpGet(String url, String token)` | GET-обёртка над `httpRequest` |
| `Http.Result apiGet(String path, String token)` | GET к `https://api.music.yandex.net` + `path` (например `"/users/"+uid+"/playlists/3?rich-tracks=true"`) |

`Http.Result` (`com.kolla.ymisland.Http.Result`): поля `public final int code`, `public final String body`,
метод `boolean ok()` (200..299), `toString()`.

`IslandProtocol` (публичные константы): `SUPPORT_EVENT_ALL=4095L`, `KEY_SUPPORT_EVENT`,
`CURRENT_LIST_ID="vivomusicmix_current_list"`, `FAVORITE_LIST_ID="vivomusicmix_favorite_list"`,
`LOCAL_LIST_ID="vivomusicmix_local_list"`, `EXTRA_ACTION_KEY`, `EXTRA_ACTION_LRC_CHANGE`, `EXTRA_LYRIC_KEY`,
`EXTRA_MEDIA_ID_KEY`, `YM_DURATION`, `YM_LIKE_STATE`, `YM_LIKE_SUPPORT`, `YM_DISLIKE_SUPPORT`, `YM_MEDIA_ID`,
`LRC_RESEND_MS=25000L`, `lrcExtras(mediaId, lrc)`, `supportExtras(base)`.

`Lrc` (публичный): `hasTimestamps`, `normalizeSynced`, `normalizeAny`, `truncateForBinder`, `stripMetaTags`, `MAX_BYTES`.

`IslandBrowse` (другой агент) сейчас вызывает `getToken/getUid/getAppContext/getSessionWrapper/getCurrentMediaId`
через рефлексию (`patchCall`) — имена и сигнатуры совпадают; при желании может вызывать методы напрямую или
пользоваться `apiGet`/`httpGet`. HTTP-клиент `IslandBrowse` свой, это нормально.

Потокобезопасность: `onBuildMetadata` — без блокировок на горячем пути (только volatile-кэш и CAS для лога);
тикер и доставка LRC — на Media3Looper + `STATE_LOCK` для состояния; кэш LRC/`failedAt` — под `STATE_LOCK`;
токен/uid — под `TOKEN_LOCK`; ссылки сессии — под `SESSION_LOCK`. Рефлексия и `twm.n` обёрнуты в `try/catch`
(`InvocationTargetException` разворачивается).

---

## 5. JVM-тесты: `run-tests.ps1`

```powershell
.\run-tests.ps1            # использует out\helper-classes (при отсутствии соберёт -NoDex)
.\run-tests.ps1 -Rebuild   # пересобрать классы и прогнать
```

52 проверки, все зелёные (последний прогон: `RESULT passed=52 failed=0`):
- `Json`: дублирующиеся ключи (last wins), escape-последовательности, `\uXXXX`, числа/экспоненты, вложенность, битый JSON;
- `Lrc`: BOM/CRLF, наличие таймкодов, `normalizeSynced`/`normalizeAny`/`stripMetaTags`, обрезка >180 КБ по границе
  строки без битого UTF-8;
- HMAC-подпись: 3 известных вектора (сверены независимым `.NET HMACSHA256`), URL-кодирование `sign`;
- `LyricsFallback`: `plausible`/`norm`, отсев фейков и латиницы для кириллической песни;
- `Http`: недоступный хост → `code=-1` без исключения; живой `GET https://lrclib.net/api/search?...` → 200 и JSON;
- живой `LyricsFallback.find("Queen", "Bohemian Rhapsody", 355000)` → `source=LRCLIB`, синхронный LRC (~2.5 КБ);
- живой анонимный `YandexLyrics.findTrackIdBySearch("Bohemian Rhapsody", "Queen", 355890)` → `1710808`;
  несуществующая песня → `""`; пустой токен → `""`.

Тесты не требуют Android/org.json (свой `Json`), сеть нужна только для 3 «живых» проверок.

Примечание: стандартный `org.json` из JVM-тестов падает на ответе Яндекс-поиска из-за дублирующегося ключа
`"albums"` в объекте трека (`JSONException: Duplicate key "albums"`). Поэтому helper использует собственный
терпимый парсер `Json` (Map/List), а не `org.json` — поведение одинаково на JVM и Android.

---

## 6. Риски и ограничения

1. **Привязка к сборке 2026.12.2 (24026621).** Имена `ixm/hxm/zvm/twm/exm/lns/b14`, полей `hxm.{a,e,h,H,i,j,r}`,
   `zvm.{a,d}`, `ixm.{a,b,h,I}`, `twm.{a,f,n}`, `exm/j.{f,l}` — обфусцированные. При обновлении приложения
   патчи/рефлексия могут перестать находить классы (в logcat будут `... fields not resolved`, `... failed`).
2. **Лимит DEX 65536 method_ids.** `smali_classes2`/`smali_classes3` насыщены; поэтому `twm`/`b14` перенесены
   в `smali_classes8`. После переноса запас: 15 новых method-ref в `classes2` (5 займёт browse-патч → останется 10)
   и 19 в `classes3`. Новые патчи с новыми вызовами в этих dex нужно либо укладывать в запас, либо переносить
   затрагиваемые классы в `smali_classes8`.
3. **`smali 3.0.8 -a 35`** даёт некорректный DEX 041 (header_size 112) — используйте `-a 28` (DEX 039).
4. **Доставка `lrc_change` через `twm.n(Bundle)`.** По коду `twm.n` обновляет `exm.E` и шлёт legacy-callback
   `tum → t0n.p` (`onExtrasChanged`); доставка уже подключённому Media3-контроллеру не подтверждена статически
   (см. `analysis/yandex-hooks-session.md` §2.1, §7.4 п.14). Vivo, вероятно, слушает legacy-канал; переотправка
   раз в 25 с покрывает поздно подключившихся. Проверять на устройстве (`dumpsys media_session`, logcat).
5. **Токен.** Перехватывается только когда приложение реально делает авторизованный запрос (после старта
   сервиса/плеера). До этого Яндекс-лирика пропускается, работает LRCLIB/…; `getUid()`/`waitForUid()` вернут `""`.
   Токен не персистится — после убийства процесса перехватится заново.
6. **Поиск LRC.** `trackId` ищется анонимным поиском по `title + artist` и может ошибиться на каверах/ремиксах/
   одноимённых треках (скоринг по длительности смягчает); внешние источники могут быть недоступны/меняться
   (Musixmatch/NetEase не гарантируют стабильность; LRCLIB — основной). Для инструменталов/без текста поиск
   выполняется один раз на трек за 10 минут, спама нет.
7. **Большие тексты.** LRC режется до 180 КБ UTF-8, чтобы не упасть на `TransactionTooLargeException` при
   передаче Bundle через binder.
8. **Параллельные патчи.** `apply-core-patches.ps1` трогает только `smali/ixm.smali`, `smali_classes2/twm.smali`,
   `smali_classes3/b14.smali` и переносит два последних в `smali_classes8/`. `apply-browse-patches.ps1` патчит
   `smali_classes2/exm.smali` и `qwm.smali` — конфликтов нет, порядок запуска любой (перенос `twm`/`b14` на них
   не влияет). После любых патчей `smali_classes2` следите за числом новых method-ref (≤15 после переноса `twm`).
9. **`getAppContext` до создания сессии** может вернуть `null` (fallback `ActivityThread.currentApplication()`
   может быть ограничен hidden API); `IslandBrowse` уже умеет обходиться без контекста до первого вызова.
10. **Никаких `adb install/uninstall`** в helper-скриптах нет; установкой занимается главный агент.
