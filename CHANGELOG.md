# История изменений

Формат основан на [Keep a Changelog](https://keepachangelog.com/ru/1.1.0/), версии соответствуют
тегам GitHub Releases (`v<versionName>-<versionCode>`).

## [Не выпущено]

### Добавлено

- Вкладка `Download list` (`vivomusicmix_local_list`) в OriginPlayer теперь показывает реально
  скачанные треки из локальной базы Яндекс Музыки (`tracks_cache_mirror.is_permanent = 1`)
  через `IslandDownloads`/`IslandBrowse`; клик запускает нативную очередь скачанных треков с
  настоящими метаданными из БД (название, исполнители, альбом, длительность, обложка; `lr0` →
  `ezj` → `vca0.w`, без Activity/BAL), fallback — deeplink `UrlActivity`;
  настройки мода, выбор плейлиста, «Моя волна» и баннер в «О приложении» удалены.
- Мультипакетная сборка APK: варианты `apple` (`com.apple.android.music`,
  `YandexMusic-Island-apple-universal.apk`), `spotify` (`com.spotify.music`,
  `YandexMusic-Island-spotify-universal.apk`), `kuwo` (`cn.kuwo.player`,
  `YandexMusic-Island-kuwo-universal.apk`) и `luna` (`com.luna.music`,
  `YandexMusic-Island-luna-universal.apk`). Список задаётся в `config.json` (`variants` с
  `modPackage`, `tag`, `accountSuffix`, `outputApk`, `title`; `excludedPackages`; валидация в
  `patcher/config.mjs`), `patcher/build.mjs --variant <tag>` выбирает вариант (по умолчанию
  основной `apple`) и подписывает результат тем же dev-ключом.
- Кооперативные пакеты `com.kugou.android` и `com.hiby.music` исключены (`excludedPackages`):
  OriginOS 7 ждёт их фирменный протокол, островок с ними остаётся пустым.
- Changelog Яндекс Музыки из RuStore в релизных заметках: `check-rustore.mjs --whats-new-file`
  сохраняет `whatsNew` из `overallInfo`, `release-notes.mjs --whats-new-file` добавляет раздел
  «Что нового в Яндекс Музыке (RuStore)» (или фразу, что RuStore не опубликовал список
  изменений), а также дисклеймер и список всех APK-вариантов с размерами и SHA-256.
- Дисклеймер в README и описании релиза: мод даёт только полную совместимость с плеером и
  островком OriginOS, не даёт бесплатных подписок, не обходит оплату и не взламывает приложение;
  платные функции по-прежнему требуют подписку Яндекс Плюс.
- `scripts/collect-artifacts.mjs`: проверка всех APK из `config.variants` (наличие, размер
  ≥ 10 МиБ, SHA-256), генерация `dist/SHA256SUMS.txt` и `dist/artifacts.json`; outputs `sha256`,
  `size` (основной вариант), `apk_count`, `apk_files`.
- Массив `variants` в `version.json` (`{tag, modPackage, file, sha256, size}` по всем APK);
  `scripts/update-version.mjs --artifacts-file dist/artifacts.json` больше не требует ручных
  `--sha256`/`--size`, top-level `sha256`/`size`/`modVersionName` остаются для основного варианта.

### Исправлено

- `Favorites list` (`vivomusicmix_favorite_list`) теперь отображается надёжнее: загрузка идёт в
  отдельном потоке с ожиданием перехвата OAuth-токена (до 6 с), увеличены таймауты запросов к
  API (`playlists/3?rich-tracks=true`, fallback `likes/tracks`) и добавлен повтор при сбое,
  ошибки сети больше не кэшируются как пустой список, используется последний успешный список
  (stale-while-error) и фоновый прогрев по `onSubscribe`/`onGetLibraryRoot`.
- Кнопка повтора (repeat) в OriginPlayer (`com.vivo.musicwidgetmix`): `IslandPatch` публикует
  `vivomusicmix.media.metadata.LOOP_MODE` в `MediaMetadata.extras` и обрабатывает кастомное
  действие `vivomusicmix.media.action.PLAY_MODE` (1 = Repeat all → `REPEAT_MODE_ALL`,
  2 = Repeat one → `REPEAT_MODE_ONE`, 3 = Shuffle → `REPEAT_MODE_OFF`), вызывая
  `SessionPlayerAdapter.setRepeatMode`; `t2n.n` перехватывает действие до фильтра session-команд,
  `zom` всегда объявляет `COMMAND_SET_REPEAT_MODE`, а `ixm.<init>` кладёт `LOOP_MODE` в метаданные.
- Переключение треков в списках OriginPlayer (`Playlist`, `Favorites list`, плейлисты) теперь
  выполняется нативно через внутренний playback control Яндекс Музыки, а не через deeplink
  `UrlActivity`: для текущей очереди — seek по индексу + play, для «Мне нравится»/плейлистов —
  запуск очереди (`kr0`/`ezj` → `vca0.w`) и переход на выбранный трек после загрузки очереди.

### Изменено

- Расписание проверки RuStore в GitHub Actions изменено с каждых 8 часов на один раз в сутки
  (`cron: '0 0 * * *'`, 00:00 UTC / 03:00 МСК).
- Workflow `check-rustore.yml` собирает все варианты из `config.variants` (`--variant <tag>`, логи
  `ci-logs/build-<tag>.log`), запускает `collect-artifacts.mjs`, передаёт `--artifacts-file` и
  `--whats-new-file` в заметки, `--artifacts-file` в `update-version.mjs` и публикует в релизе
  все `YandexMusic-Island-<tag>-universal.apk` и общий `SHA256SUMS.txt`; `MOD_APK_NAME` удалена.
  `report-failure.sh` ищет логи сборки `build-*.log`.

## [2026.12.2-177rur-24026621] — 2026-12-20

Первый публичный релиз прямого мода Яндекс Музыки для OriginOS Island.

### Добавлено

- Прямой мод официального APK Яндекс Музыки `2026.12.2 #177rur` (`versionCode 24026621`) из
  RuStore: переименование в `com.apple.android.music`, подпись dev-ключом, обход проверки подписи
  Passport, accountType `com.yandex.passport.wl.apple`.
- Интеграция с атомным плеером OriginOS Island: карточка/островок, локскрин, шторка и Центр
  управления; обложка, название, исполнитель, прогресс, перемотка, play/pause, next/prev, repeat,
  лайк (`support_event=4095L`, `HeartRating`).
- Синхронная лирика через `lrc_change` (Яндекс API → LRCLIB → Musixmatch → NetEase).
- Списки `Playlist` (текущая очередь) и `Favorites list` («Мне нравится»); browse-дерево с
  пользовательскими плейлистами `yandex_island_playlists`; запуск треков через `UrlActivity`.
- Обход legacy-гейтов MediaBrowser (`50000/50001/50003/50004`) для `com.vivo.musicwidgetmix` —
  без него списки падали с `Failed to get lists`.
- Автопатчер на Node.js (`patcher/`): клиент RuStore API, smali-патчи (core, browse, legacy-гейты),
  сборка universal APK, compat-правки AXML/`resources.arsc`/`classes.dex`, `zipalign`,
  `apksigner` и проверки.
- GitHub Actions `Проверка RuStore и релиз`: проверка каждые 8 часов, автоматическая сборка и
  публикация GitHub Release, обновление `version.json`, issue `autopatch-failure` при сбое.
- Русскоязычная документация (`README.md`, `docs/ARCHITECTURE.md`, `docs/PATCHER.md`,
  `docs/CI.md`, `docs/DEVELOPMENT.md`), шаблоны issue/PR и исследование протокола в `analysis/`.

### Известные ограничения

- Вкладка `Download list` (`vivomusicmix_local_list`) в этом релизе не показывала треки
  (исправлено в `[Не выпущено]`).
- Пользовательские плейлисты не отображаются в трёх фиксированных вкладках OriginOS (доступны
  только в browse-дереве, если хост умеет открывать вложенные папки).
- `notifyChildrenChanged` не вызывается: открытый список обновляется по TTL кэша (30–60 с).
