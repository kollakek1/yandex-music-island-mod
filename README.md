# Яндекс Музыка × OriginOS Island — прямой мод APK (без root)

[![Проверка RuStore и релиз](https://github.com/kollakek1/yandex-music-island-mod/actions/workflows/check-rustore.yml/badge.svg)](https://github.com/kollakek1/yandex-music-island-mod/actions/workflows/check-rustore.yml)
[![Последний релиз](https://img.shields.io/github/v/release/kollakek1/yandex-music-island-mod?label=релиз&color=blue)](https://github.com/kollakek1/yandex-music-island-mod/releases/latest)
[![Лицензия](https://img.shields.io/github/license/kollakek1/yandex-music-island-mod?label=лицензия)](LICENSE)
[![Android 17 / OriginOS 7](https://img.shields.io/badge/Android-17%20%2F%20OriginOS%207-3ddc84?logo=android&logoColor=white)](#установка)

Прямой мод официального APK **Яндекс Музыка** для OriginOS 7 (Android 17, vivo): приложение
переименовывается в `com.apple.android.music`, переподписывается dev-ключом и патчится под полную
интеграцию с атомным плеером/островком vivo. Root и LSPosed **не нужны**.

Репозиторий содержит только патчер, исходники хуков и документацию. Оригинальный APK не
распространяется: патчер скачивает его из RuStore и собирает готовый universal APK.

## Скачать готовый APK

Готовые сборки публикуются в разделе **[Releases](../../releases)**:

- файл: `YandexMusic-Island-apple-universal.apk`
- пакет: `com.apple.android.music`
- подпись: dev-ключ `pack/keystore/direct.jks` (alias `direct-mod`, SHA-256 сертификата
  `7b0d433b10e35c7291dea0d0f1f346cc70cc84bd41051a49a8a1d29821ac49a3`)

### Установка

1. Удалите с телефона Apple Music / эталонный MiniPlayer 2.0, если они установлены (тот же пакет
   `com.apple.android.music`, но другая подпись):
   `adb uninstall com.apple.android.music`.
2. Установите APK из Releases:
   ```powershell
   adb install YandexMusic-Island-apple-universal.apk
   ```
   На vivo при установке появляется системное окно `PackageInterceptActivity`; если установка
   «зависла», разблокируйте телефон и закройте плавающую карточку плеера (`Home`), чтобы окно
   подтверждения оказалось на переднем плане. Предупреждение `dexopt ... external profiles`
   не критично.
3. Откройте «Яндекс Музыку» и войдите в Яндекс ID (код из пуша/СМС). Вход сохраняется между
   обновлениями мода (`adb install -r`).
4. Включите трек — карточка появится в островке, на локскрине, в шторке и в Центре управления.

### Почему пакет `com.apple.android.music`

`com.kugou.android` и `com.hiby.music` в OriginOS 7 — «кооперативные» плееры: система ждёт их
фирменный протокол и не создаёт обычный MediaSession-контроллер, поэтому островок показывает
только имя/иконку и пустые данные. `com.apple.android.music` работает через стандартный Media3 +
action `com.vivo.musicwidgetmix.support.service` (на нём же работает эталонный MiniPlayer 2.0).
Оригинальный `ru.yandex.music` можно не удалять.

## Что работает (проверено на vivo V2425A, OriginOS 7 / Android 17)

- **Островок, карточка, локскрин, шторка, Центр управления**: обложка, название, исполнитель,
  прогресс/время, перемотка, play/pause, next/prev, repeat, лайк.
- **Лайк**: `support_event = 4095L`, `overallRating = HeartRating` (framework `RATING`); нажатие ❤️
  на карточке/островке переключает лайк.
- **Синхронная лирика**: `lrc_change` с опечатками vivo (`meida`/`meidia`), весь LRC; источник —
  Яндекс API (с OAuth-токеном) → LRCLIB → Musixmatch → NetEase; отправка при смене трека, после
  загрузки и повтор каждые ≥25 с.
- **Списки**: в панели атомного плеера вкладки `Playlist` (текущая очередь), `Favorites list`
  («Мне нравится» из API Яндекса), `Download list` (пока пусто). Тап по треку переключает
  воспроизведение нативно, без открытия activity: для текущей очереди — `seekTo(index)` + play
  через внутренний плеер Яндекса, для «Мне нравится»/плейлистов — запуск очереди через штатный
  playback control Яндекса (`kr0`/`ezj` → `vca0.w`) с последующим переходом на выбранный трек.
  Deeplink `UrlActivity` остался только как резервный fallback.
- **Пользовательские плейлисты**: в browse-дереве `yandex_music_root` есть папка «Плейлисты» →
  `island:playlist:<owner>:<kind>` → треки (используется, если UI OriginOS умеет показывать
  вложенные папки browse-дерева).
- **Совместимость переименования**: Passport-вход и sync (accountType
  `com.yandex.passport.wl.apple`, authority `com.yandex.passport.sync.com.apple.android.music`),
  схема `com.apple.android.music.passport`, обход проверки подписи Passport, переименованы 11
  provider authorities и `resources.arsc`.

## Автопатчер

Патчер полностью автоматический: проверяет RuStore, скачивает APK, декомпилирует, применяет
smali-патчи, собирает `classes.dex`/`classes2.dex`/`classes3.dex`/`classes8.dex`, патчит манифест
и `resources.arsc`, подписывает и проверяет результат.

### Проверка обновлений и сборка вручную

```powershell
# Доверяем публичному корневому сертификату RuStore (Russian Trusted Root CA)
$env:NODE_EXTRA_CA_CERTS = "vendor/certs/russian_trusted_root_ca.pem"

# Проверить, вышла ли новая версия в RuStore (JSON в stdout; при --github-output пишет outputs)
node patcher/check-rustore.mjs --config config.json --version-file version.json

# Скачать upstream APK и собрать мод
node patcher/check-rustore.mjs --config config.json --version-file version.json --download rustore-upstream.apk --force
node patcher/build.mjs --input rustore-upstream.apk --output dist/YandexMusic-Island-apple-universal.apk --config config.json
```

Требования для локальной сборки: Node.js 20+, JDK 17+ (`java`, `javac`), Android SDK с
`platforms;android-35` и `build-tools;35.0.0` (`ANDROID_HOME` / `ANDROID_SDK_ROOT`). apktool, smali
и остальные jar-инструменты лежат в `vendor/` (или `tools/`).

### Автоматические релизы

GitHub Actions workflow [`.github/workflows/check-rustore.yml`](.github/workflows/check-rustore.yml)
запускается **каждые 24 часа** (`cron: '0 0 * * *'`, ежедневно в 00:00 UTC / 03:00 МСК) и вручную
(`workflow_dispatch`):

1. Запрашивает метаданные и ссылку на скачивание у RuStore API (`backapi.rustore.ru`).
2. Сравнивает `versionCode` с `version.json`.
3. Если версия новая (или включён `force`) — скачивает universal APK, собирает мод, проверяет
   подпись/выравнивание/размер и публикует GitHub Release.
4. Обновляет `version.json` и коммитит его ботом `github-actions[bot]` только после успешной
   публикации релиза.
5. Если сборка упала на новой версии — workflow падает, создаёт (или дополняет) issue с меткой
   `autopatch-failure` и прикладывает логи артефактом `check-rustore-logs`. Имена обфускации в
   новой версии могли измениться — патчи нужно актуализировать вручную.

**Тег релиза:** `v<upstreamVersionName без спецсимволов>-<upstreamVersionCode>`, например
`v2026.12.2-177rur-24026621`.
**Заголовок:** `Яндекс Музыка <versionName> — OriginOS Island mod (<versionCode>)`.
**Ассеты:** `YandexMusic-Island-apple-universal.apk` и `SHA256SUMS.txt`.

Принудительная пересборка: Actions → **Проверка RuStore и релиз** → **Run workflow** →
`force = true` (или `gh workflow run check-rustore.yml --ref main -f force=true`). Существующий
релиз получит новые ассеты и заметки; тег не передвигается.

Подробная документация: [`docs/CI.md`](docs/CI.md).

## Как это устроено

- **`IslandPatch`** — smali-трамплины в `ixm.<init>` (добавляет `support_event=4095L` и зеркалит
  рейтинг `hxm.j=hxm.i`), `twm.<init>` (захват сессии и тикер 750 мс: перехват трека/метаданных,
  загрузка LRC, `twm.n(Bundle)` → `setSessionExtras`), `b14` (перехват OAuth-токена).
- **`IslandBrowse`** — хуки `qwm.b/e/c` (`onGetLibraryRoot`, `onGetItem`, `onAddMediaItems`) и
  `exm.H/J` (`onGetChildren`, `onSubscribe`); API Яндекса для «Мне нравится»/плейлистов/треков;
  нативное переключение треков в списках через внутренний playback control Яндекса
  (`xls.d0/L` для текущей очереди, `kr0`/`ezj`/`vca0.w` для плейлистов и «Мне нравится»).
- **Legacy-гейты Media3** — vivo подключается к `MediaLibraryService` как к legacy
  `MediaBrowserService` (`hqm/gqm` → `zwm.e/f/g`). До вызова наших колбэков Media3 проверяет
  session-команды `50000/50001/50003/50004`; для `com.vivo.musicwidgetmix` их нет, поэтому без
  патча система получает `No root for client com.vivo.musicwidgetmix` и `Failed to get lists`.
  Патч снимает эти проверки в `zwm.e`, `r4a.run`, `rs2.run`.
- **Упаковка** — `DirectModTool` бинарно патчит `AndroidManifest.xml` (пакет, authorities, чужие
  `<permission>`, action `com.vivo.musicwidgetmix.support.service`), подменяет dex'ы и сохраняет
  остальные записи APK; compat-инструменты правят AXML, `resources.arsc` и проверку подписи
  Passport в `classes.dex`; `zipalign` + `apksigner` (v1+v2+v3).

## Структура репозитория

```
.github/workflows/check-rustore.yml   CI: проверка RuStore каждые 24 часа + релиз
.github/ISSUE_TEMPLATE/               формы обращений на русском
patcher/                              Node.js автопатчер: RuStore API, smali-патчи, сборка
scripts/                              release-meta, release-notes, update-version, report-failure
vendor/                               инструменты и исходники, используемые автопатчером:
  apktool.jar, smali/*.jar, DirectModTool.java, compat/*.mjs,
  src/com/kolla/ymisland/*.java, keystore/direct.jks
helper/                               исходники IslandPatch + PowerShell-скрипты (Windows-разработка)
browse/                               исходники IslandBrowse + PS-скрипты патчей и тесты
compat/                               compat-инструменты и отчёт по совместимости (REPORT.md)
pack/                                 DirectModTool.java и dev-keystore (справочно)
analysis/                             исследование протокола OriginOS, хуков и API Яндекса
docs/                                 архитектура, патчер, CI, разработка, отчёты
config.json                           параметры патча (пакеты, appId, tag, accountSuffix)
version.json                          последняя обработанная версия RuStore и релиз
```

> `vendor/` — самодостаточный снимок инструментов и исходников для автопатчера (то, что реально
> запускается в CI и локально). Каталоги `helper/`, `browse/`, `compat/`, `pack/` — исходные
> исследовательские материалы и PowerShell-скрипты для Windows; они не нужны для работы
> автопатчера, но полезны при обновлении патчей.

## Документация

- [`CHANGELOG.md`](CHANGELOG.md) — история версий и релизов.
- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — как устроен мод: smali-патчи, browse-дерево,
  legacy-гейты, сборка APK, Passport и переименование.
- [`docs/PATCHER.md`](docs/PATCHER.md) — CLI автопатчера, флаги, конвейер сборки, RuStore API,
  проверка на реальных APK и ограничения.
- [`docs/CI.md`](docs/CI.md) — GitHub Actions: триггеры, права, релизы, `force`-пересборка,
  диагностика сбоев.
- [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md) — локальная сборка и обновление патчей при выходе
  новой версии Яндекс Музыки.
- [`compat/REPORT.md`](compat/REPORT.md) — разбор совместимости переименования (Passport, Metrica,
  `resources.arsc`, схема, accountType).
- [`analysis/`](analysis/) — исследование протокола OriginOS Island, хуков
  `com.musicwidgetmix`, API Яндекса и альтернативных реализаций.

## Ограничения

- Вкладка `Download list` (`vivomusicmix_local_list`) пуста: скачанные/локальные треки Яндекса не
  подключены.
- Пользовательские плейлисты в панели OriginOS (`Playlist / Favorites list / Download list`) не
  выводятся — протокол vivo гарантирует только три фиксированных списка; они доступны в
  browse-дереве (`yandex_music_root`), если хост умеет открывать вложенные папки.
- `notifyChildrenChanged` не вызывается: уже открытый список может не обновиться сразу после
  лайка (TTL кэша 30 с для «Мне нравится», 60 с для плейлистов).
- Патчи привязаны к версии `2026.12.2` (`versionCode 24026621`); после обновления Яндекс Музыки
  имена обфускации могут измениться — автосборка упадёт с issue, патчи нужно будет актуализировать.
- Пакет `com.apple.android.music` конфликтует с настоящим Apple Music / MiniPlayer 2.0.
- Неофициальный мод; используйте на свой риск.
