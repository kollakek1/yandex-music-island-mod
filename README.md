# Яндекс Музыка × OriginOS Island — прямой мод APK (без root)

[![Проверка RuStore и релиз](https://github.com/kollakek1/yandex-music-island-mod/actions/workflows/check-rustore.yml/badge.svg)](https://github.com/kollakek1/yandex-music-island-mod/actions/workflows/check-rustore.yml)
[![Последний релиз](https://img.shields.io/github/v/release/kollakek1/yandex-music-island-mod?label=релиз&color=blue)](https://github.com/kollakek1/yandex-music-island-mod/releases/latest)
[![Лицензия](https://img.shields.io/github/license/kollakek1/yandex-music-island-mod?label=лицензия)](LICENSE)
[![Android 17 / OriginOS 7](https://img.shields.io/badge/Android-17%20%2F%20OriginOS%207-3ddc84?logo=android&logoColor=white)](#установка)

Прямой мод официального APK **Яндекс Музыка** для OriginOS 7 (Android 17, vivo): приложение
переименовывается в один из совместимых пакетов-вариантов (`com.apple.android.music`,
`com.spotify.music`, `cn.kuwo.player`, `com.luna.music`), переподписывается dev-ключом и патчится
под полную интеграцию с атомным плеером/островком vivo. Root и LSPosed **не нужны**.

Репозиторий содержит только патчер, исходники хуков и документацию. Оригинальный APK не
распространяется: патчер скачивает его из RuStore и собирает готовые universal APK для каждого
варианта пакета.

> **Дисклеймер.** Мод даёт только полную совместимость Яндекс Музыки с плеером и островком
> OriginOS (карточка/островок, обложка, метаданные, управление, лайк, лирика, списки) и **не даёт
> никаких бесплатных подписок**, не обходит оплату и не взламывает приложение. Платные функции
> по-прежнему требуют подписку Яндекс Плюс в аккаунте пользователя. APK собирается из официального
> дистрибутива RuStore.

## Скачать готовый APK

Готовые сборки публикуются в разделе **[Releases](../../releases)**. Собирается один и тот же
мод под разные имена пакетов — установить можно **только один** вариант:

| Вариант | Пакет | Файл | Примечание |
| --- | --- | --- | --- |
| `apple` | `com.apple.android.music` | `YandexMusic-Island-apple-universal.apk` | Apple Music, основной и проверенный |
| `spotify` | `com.spotify.music` | `YandexMusic-Island-spotify-universal.apk` | Spotify |
| `kuwo` | `cn.kuwo.player` | `YandexMusic-Island-kuwo-universal.apk` | Kuwo Music |
| `luna` | `com.luna.music` | `YandexMusic-Island-luna-universal.apk` | Luna Music |

- подпись: все варианты подписаны одним dev-ключом `pack/keystore/direct.jks` (alias `direct-mod`,
  SHA-256 сертификата `7b0d433b10e35c7291dea0d0f1f346cc70cc84bd41051a49a8a1d29821ac49a3`)
- контрольные суммы всех APK лежат в ассете `SHA256SUMS.txt` рядом с релизом
- в описании каждого релиза публикуется changelog Яндекс Музыки из RuStore («Что нового»)

### Установка

1. Установите только **один** вариант (обычно `apple`). Удалите с телефона настоящее
   приложение-донор с тем же пакетом (для `apple` — Apple Music / эталонный MiniPlayer 2.0 с
   пакетом `com.apple.android.music`, но другой подписью) или прежнюю версию мода: данные
   конфликтующего приложения могут быть потеряны. Для другого варианта при необходимости удалите
   его донора: `adb uninstall <пакет>` (например, `adb uninstall com.spotify.music`). Оригинальный
   `ru.yandex.music` можно не удалять.
2. Установите APK из Releases (для другого варианта — свой файл из таблицы выше):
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

### Почему несколько пакетов

`com.kugou.android` и `com.hiby.music` в OriginOS 7 — «кооперативные» плееры: система ждёт их
фирменный протокол и не создаёт обычный MediaSession-контроллер, поэтому островок показывает
только имя/иконку и пустые данные. Эти пакеты исключены (`excludedPackages` в `config.json`) и не
собираются. Рабочие варианты (`apple`, `spotify`, `kuwo`, `luna`) используют стандартный Media3 +
action `com.vivo.musicwidgetmix.support.service` (как эталонный MiniPlayer 2.0). `apple` проверен
на vivo V2425A; остальные — альтернативные пакеты-доноры на случай, если на телефоне занят
`com.apple.android.music` или нужен другой донор.

Нельзя ставить вариант вместе с настоящим приложением-донором того же пакета (Apple Music,
Spotify, Kuwo Music, Luna Music): они конфликтуют по пакету и подписи. Каждый вариант — отдельная
копия приложения со своими данными; между вариантами данные не переносятся. Оригинальный
`ru.yandex.music` можно не удалять.

## Что работает (проверено на vivo V2425A, OriginOS 7 / Android 17; вариант `apple`)

- **Островок, карточка, локскрин, шторка, Центр управления**: обложка, название, исполнитель,
  прогресс/время, перемотка, play/pause, next/prev, repeat, лайк.
- **Лайк**: `support_event = 4095L`, `overallRating = HeartRating` (framework `RATING`); нажатие ❤️
  на карточке/островке переключает лайк.
- **Синхронная лирика**: `lrc_change` с опечатками vivo (`meida`/`meidia`), весь LRC; источник —
  Яндекс API (с OAuth-токеном) → LRCLIB → Musixmatch → NetEase; отправка при смене трека, после
  загрузки и повтор каждые ≥25 с.
- **Списки**: в панели атомного плеера вкладки `Playlist` (текущая очередь), `Favorites list`
  («Мне нравится» из API Яндекса), `Download list` (реально скачанные треки из локальной БД
  `tracks_cache_mirror.is_permanent = 1`). Тап по треку переключает воспроизведение нативно, без
  открытия activity: для текущей очереди — `seekTo(index)` + play через внутренний плеер Яндекса,
  для «Мне нравится»/плейлистов — запуск очереди через штатный playback control Яндекса
  (`kr0`/`ezj` → `vca0.w`), для скачанных — нативная очередь `lr0` → `ezj` → `vca0.w`, с
  последующим переходом на выбранный трек. Deeplink `UrlActivity` остался только как резервный
  fallback.
- **Пользовательские плейлисты**: в browse-дереве `yandex_music_root` есть папка «Плейлисты» →
  `island:playlist:<owner>:<kind>` → треки (используется, если UI OriginOS умеет показывать
  вложенные папки browse-дерева).
- **Совместимость переименования**: Passport-вход и sync (accountType
  `com.yandex.passport.wl.<accountSuffix>`, authority `com.yandex.passport.sync.<modPackage>`),
  схема `<modPackage>.passport`, обход проверки подписи Passport, переименованы 11 provider
  authorities и `resources.arsc`. Для варианта `apple` это `com.yandex.passport.wl.apple` и
  `com.yandex.passport.sync.com.apple.android.music`.

## Автопатчер

Патчер полностью автоматический: проверяет RuStore, скачивает APK, декомпилирует, применяет
smali-патчи, собирает `classes.dex`/`classes2.dex`/`classes3.dex`/`classes8.dex`, патчит манифест
и `resources.arsc`, подписывает и проверяет результат. Сборка мультипакетная: варианты задаются в
`config.json` (`variants`: `modPackage`, `tag`, `accountSuffix`, `outputApk`, `title`), флаг
`--variant <tag>` выбирает вариант (по умолчанию основной `variants[0]` — `apple`), а
`excludedPackages` запрещает кооперативные `com.kugou.android` и `com.hiby.music`.

### Проверка обновлений и сборка вручную

```powershell
# Доверяем публичному корневому сертификату RuStore (Russian Trusted Root CA)
$env:NODE_EXTRA_CA_CERTS = "vendor/certs/russian_trusted_root_ca.pem"

# Проверить, вышла ли новая версия в RuStore (JSON в stdout; при --github-output пишет outputs)
node patcher/check-rustore.mjs --config config.json --version-file version.json --whats-new-file rustore-whatsnew.txt

# Скачать upstream APK и changelog из RuStore
node patcher/check-rustore.mjs --config config.json --version-file version.json --download rustore-upstream.apk --whats-new-file rustore-whatsnew.txt --force

# Собрать нужный вариант (по умолчанию основной apple; для другого укажите свой --variant)
node patcher/build.mjs --input rustore-upstream.apk --config config.json --variant apple --work build-work-apple

# Собрать все варианты из config.json
foreach ($tag in @('apple', 'spotify', 'kuwo', 'luna')) {
  node patcher/build.mjs --input rustore-upstream.apk --config config.json --variant $tag --work "build-work-$tag"
}

# Проверить все APK, посчитать SHA-256 и собрать dist/SHA256SUMS.txt и dist/artifacts.json
node scripts/collect-artifacts.mjs --config config.json --dist dist --output dist/artifacts.json
```

Итоговые APK вариантов по умолчанию пишутся в `dist/YandexMusic-Island-<tag>-universal.apk`
(`YandexMusic-Island-apple-universal.apk`, `...-spotify-...`, `...-kuwo-...`, `...-luna-...`);
`collect-artifacts.mjs` проверяет наличие каждого файла и размер ≥ 10 МиБ, считает SHA-256 и
пишет `SHA256SUMS.txt` (`sha256sum -c SHA256SUMS.txt`) и `artifacts.json`.

Требования для локальной сборки: Node.js 20+, JDK 17+ (`java`, `javac`), Android SDK с
`platforms;android-35` и `build-tools;35.0.0` (`ANDROID_HOME` / `ANDROID_SDK_ROOT`). apktool, smali
и остальные jar-инструменты лежат в `vendor/` (или `tools/`).

### Автоматические релизы

GitHub Actions workflow [`.github/workflows/check-rustore.yml`](.github/workflows/check-rustore.yml)
запускается **каждые 24 часа** (`cron: '0 0 * * *'`, ежедневно в 00:00 UTC / 03:00 МСК) и вручную
(`workflow_dispatch`):

1. Запрашивает метаданные и ссылку на скачивание у RuStore API (`backapi.rustore.ru`) и сохраняет
   changelog Яндекс Музыки (`whatsNew` из `overallInfo`) в `rustore-whatsnew.txt`.
2. Сравнивает `versionCode` и `versionName` с `version.json`.
3. Если версия новая (или включён `force`) — скачивает universal APK, собирает мод по всем
   вариантам из `config.variants` (`--variant <tag>`: `apple`, `spotify`, `kuwo`, `luna`),
   проверяет каждый APK (`scripts/collect-artifacts.mjs`: наличие, размер ≥ 10 МиБ, SHA-256,
   `unzip -tq`, `sha256sum -c`), формирует `SHA256SUMS.txt` и `artifacts.json` и публикует GitHub
   Release со всеми APK, `SHA256SUMS.txt` и changelog'ом Яндекса из RuStore в описании.
4. Обновляет `version.json` (включая массив `variants`: `tag`, `modPackage`, `file`, `sha256`,
   `size` для каждого APK) и коммитит его ботом `github-actions[bot]` только после успешной
   публикации релиза.
5. Если сборка упала на новой версии — workflow падает, создаёт (или дополняет) issue с меткой
   `autopatch-failure` и прикладывает логи артефактом `check-rustore-logs`. Имена обфускации в
   новой версии могли измениться — патчи нужно актуализировать вручную.

**Тег релиза:** `v<upstreamVersionName без спецсимволов>-<upstreamVersionCode>`, например
`v2026.12.2-177rur-24026621`.
**Заголовок:** `Яндекс Музыка <versionName> — OriginOS Island mod (<versionCode>)`.
**Ассеты:** `YandexMusic-Island-apple-universal.apk`, `YandexMusic-Island-spotify-universal.apk`,
`YandexMusic-Island-kuwo-universal.apk`, `YandexMusic-Island-luna-universal.apk` и
`SHA256SUMS.txt`.
**Описание релиза:** собирается из версии, списка всех APK-вариантов с размерами и SHA-256,
changelog Яндекса из RuStore («Что нового») и дисклеймера.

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
.github/workflows/check-rustore.yml   CI: проверка RuStore каждые 24 часа + мультипакетный релиз
.github/ISSUE_TEMPLATE/               формы обращений на русском
patcher/                              Node.js автопатчер: конфиг/варианты, RuStore API, smali-патчи, сборка
scripts/                              release-meta, release-notes, update-version, collect-artifacts, report-failure
vendor/                               инструменты и исходники, используемые автопатчером:
  apktool.jar, smali/*.jar, DirectModTool.java, compat/*.mjs,
  src/com/kolla/ymisland/*.java, keystore/direct.jks
helper/                               исходники IslandPatch + PowerShell-скрипты (Windows-разработка)
browse/                               исходники IslandBrowse + PS-скрипты патчей и тесты
compat/                               compat-инструменты и отчёт по совместимости (REPORT.md)
pack/                                 DirectModTool.java и dev-keystore (справочно)
analysis/                             исследование протокола OriginOS, хуков и API Яндекса
docs/                                 архитектура, патчер, CI, разработка, отчёты
config.json                           параметры патча: upstream-пакет и appId, excludedPackages,
                                      variants (modPackage, tag, accountSuffix, outputApk, title)
version.json                          последняя обработанная версия RuStore и релиз (включая variants)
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

- Пользовательские плейлисты в панели OriginOS (`Playlist / Favorites list / Download list`) не
  выводятся — протокол vivo гарантирует только три фиксированных списка; они доступны в
  browse-дереве (`yandex_music_root`), если хост умеет открывать вложенные папки.
- `notifyChildrenChanged` не вызывается: уже открытый список может не обновиться сразу после
  лайка (TTL кэша 30 с для «Мне нравится», 60 с для плейлистов).
- Патчи привязаны к версии `2026.12.2` (`versionCode 24026621`); после обновления Яндекс Музыки
  имена обфускации могут измениться — автосборка упадёт с issue, патчи нужно будет актуализировать.
- Пакеты-доноры конфликтуют с настоящими приложениями (Apple Music, Spotify, Kuwo Music, Luna
  Music): вариант нельзя ставить вместе с приложением-донором того же пакета. Каждый вариант мода —
  отдельная копия приложения со своими данными, между вариантами (`apple`, `spotify`, `kuwo`,
  `luna`) данные не переносятся.
- `com.kugou.android` и `com.hiby.music` (кооперативные плееры OriginOS 7, островок с ними пустой)
  не собираются и запрещены валидацией (`excludedPackages`).
- Неофициальный мод; используйте на свой риск.
