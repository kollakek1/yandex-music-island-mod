# CI и релизы (`.github/workflows/check-rustore.yml`)

Workflow автоматически проверяет новые версии Яндекс Музыки в RuStore, собирает мультипакетный
OriginOS Island mod (варианты пакетов из `config.variants`: `apple`, `spotify`, `kuwo`, `luna`),
публикует GitHub Release со всеми APK, `SHA256SUMS.txt` и changelog'ом Яндекс Музыки из RuStore
в описании и обновляет `version.json`. Документ описывает триггеры, права, контракт с патчером,
локальный запуск, принудительную пересборку и диагностику сбоев.

## 1. Триггеры и расписание

| Триггер | Параметры | Поведение |
| --- | --- | --- |
| `schedule` | `cron: '0 0 * * *'` | Запуск раз в сутки в 00:00 UTC (03:00 МСК). GitHub может задержать плановый запуск под нагрузкой. Расписание работает только для workflow в ветке по умолчанию. |
| `workflow_dispatch` | `force` (`boolean`, по умолчанию `false`) | Ручной запуск из выбранной ветки. `force=true` включает `--force` в проверке: сборка и релиз выполняются, даже если `versionCode` не изменился. |

- **Push-триггера нет.** Коммит бота с `version.json` не запускает workflow и не создаёт цикл. Дополнительно push через `GITHUB_TOKEN` не порождает новых запусков workflow, а в сообщении коммита стоит `[skip ci]`.
- **Только ветка.** Если workflow попытаться запустить на теге (`GITHUB_REF_TYPE != branch`), он остановится на шаге `Проверка, что запуск из ветки`: `version.json` коммитится и пушится в текущую ветку, а у тега ветки для push нет.
- **Одновременные запуски.** `concurrency.group: check-rustore`, `cancel-in-progress: false`: новый запуск ждёт завершения текущего (не отменяет его). Это защищает от гонки релизов и коммитов `version.json`.

### Ручной запуск из UI

1. Actions → **Проверка RuStore и релиз** → **Run workflow**.
2. Branch: `main` (или другая ветка с workflow).
3. `force`: снят — обычная проверка; включён — принудительная пересборка и переопубликация текущей версии.
4. **Run workflow**.

### Ручной запуск из CLI

```bash
# Обычная проверка
gh workflow run check-rustore.yml --ref main

# Принудительная пересборка текущей версии
gh workflow run check-rustore.yml --ref main -f force=true

# Посмотреть запуск
gh run list --workflow check-rustore.yml --limit 5
gh run watch <run-id>
```

## 2. Права, токены и безопасность

Workflow объявляет минимальные явные права:

```yaml
permissions:
  contents: write   # создание/обновление релиза и тега, push version.json
  issues: write     # создание/обновление issue при сбое (метка autopatch-failure)
```

- Используется только встроенный `GITHUB_TOKEN` (`${{ github.token }}`), дополнительных секретов и PAT не требуется. Для `gh` он передаётся как `GH_TOKEN`.
- `actions/checkout@v7` вызывается с `persist-credentials: true`, поэтому `git push` использует тот же токен.
- В настройках репозитория **Settings → Actions → General → Workflow permissions** можно оставить read-only: явный блок `permissions` в workflow выдаёт токену `contents: write` и `issues: write`. Исключение — политики организации/репозитория, которые принудительно ограничивают права `GITHUB_TOKEN`; тогда push/релиз/issue завершатся с `403`.
- Если ветка защищена (branch protection / ruleset), разрешите `github-actions[bot]` обход правила push или добавьте его в список исключений. Иначе `version.json` не отправится (см. раздел 7).
- Сторонние actions закреплены по актуальным мажорным тегам: `actions/checkout@v7`, `actions/setup-node@v7`, `actions/setup-java@v6`, `actions/upload-artifact@v7`. Для повышения воспроизводимости их можно заменить на закреплённые SHA.
- Android SDK на `ubuntu-latest` уже предустановлен, поэтому `android-actions/setup-android` не используется (его `v3` падает на современных раннерах на `sdkmanager tools`). Workflow сам находит SDK (`ANDROID_HOME` / `ANDROID_SDK_ROOT` / `/usr/local/lib/android/sdk`) и вызывает `sdkmanager` напрямую.
- Секреты подписи APK в workflow не используются: предполагается, что патчер и `vendor/` уже содержат всё необходимое для сборки и подписи.

## 3. Шаги workflow

1. **Клонирование репозитория** — `actions/checkout@v7`, `fetch-depth: 0`, `persist-credentials: true`.
2. **Проверка, что запуск из ветки** — проверка `GITHUB_REF_TYPE == branch`.
3. **Установка Node.js 22** — `actions/setup-node@v7`.
4. **Установка Java 17 (Temurin)** — `actions/setup-java@v6`, `distribution: temurin`.
5. **Установка пакетов Android SDK** — поиск предустановленного SDK, `sdkmanager "platforms;android-35" "build-tools;35.0.0"` (лицензии подтверждаются `sdkmanager --licenses`); `ANDROID_HOME` и `ANDROID_SDK_ROOT` прописываются в `GITHUB_ENV`.
6. **Проверка инструментов** — выводятся и проверяются `ANDROID_HOME`, `ANDROID_SDK_ROOT`, наличие `platforms/android-35`, `build-tools/35.0.0`, `apksigner`; выводятся версии `node`, `java`, `javac`, `apksigner`.
7. **Проверка новой версии в RuStore** (`id: check`) — запускает:
   ```bash
   node patcher/check-rustore.mjs \
     --config config.json --version-file version.json \
     --download rustore-upstream.apk \
     --whats-new-file rustore-whatsnew.txt \
     --github-output [--force]
   ```
   `--force` добавляется только при `force=true`. `--whats-new-file` сохраняет changelog `whatsNew`
   из `overallInfo` RuStore в `rustore-whatsnew.txt` (пустой файл, если RuStore не опубликовал
   список изменений для этой версии). Вывод дублируется в `ci-logs/check.log`. Патчер должен
   записать в `GITHUB_OUTPUT`: `changed=true|false`, `version_code`, `version_name`, `version_key`,
   `download_url`, `file_size`. При неизменной версии патчер завершается с кодом `0` и
   `changed=false`.
8. **Проверка результатов check-rustore** — проверяет, что `changed` равен `true` или `false`; при
   `changed=true` требует числовой `version_code`, непустой `version_name`, непустой скачанный
   `rustore-upstream.apk` и наличие `rustore-whatsnew.txt`. Защищает от тихой поломки контракта
   патчера.
9. **Вычисление метаданных релиза** (`id: meta`, только при `changed=true`) — `scripts/release-meta.mjs` вычисляет `tag`, `title`, `mod_version_name`, `release_url` и записывает в `GITHUB_OUTPUT` также `variants` (теги всех вариантов через пробел, например `apple spotify kuwo luna`) и `apk_files` (имена всех APK через пробел). Отдельная переменная `MOD_APK_NAME` больше не используется: список вариантов берётся из `config.variants` (см. раздел 4).
10. **Сборка APK мода** (`changed=true`, все варианты пакетов) — читает `steps.meta.outputs.variants` и в цикле по тегам запускает:
    ```bash
    node patcher/build.mjs \
      --input rustore-upstream.apk \
      --config config.json \
      --variant "$tag" \
      --work "build-work-${tag}"
    ```
    Каждый вариант даёт `dist/YandexMusic-Island-<tag>-universal.apk` (`outputApk` из `config.variants`: `apple`, `spotify`, `kuwo`, `luna`). Вывод каждого варианта дублируется в `ci-logs/build-<tag>.log` (`build-apple.log`, `build-spotify.log`, `build-kuwo.log`, `build-luna.log`). Ненулевой код возврата патчера останавливает workflow до публикации.
11. **Проверка APK и генерация SHA256SUMS** (`id: checksums`, `changed=true`) — запускает:
    ```bash
    node scripts/collect-artifacts.mjs \
      --config config.json --dist dist \
      --output dist/artifacts.json --github-output
    ```
    Скрипт проверяет наличие APK каждого варианта из `config.variants` и размер не менее 10 МиБ (`10 * 1024 * 1024` байт), считает SHA-256 и размер, пишет `dist/SHA256SUMS.txt` (строки `<sha256>  <file>` для всех вариантов) и `dist/artifacts.json` (`{ "artifacts": [{tag, modPackage, accountSuffix, title, file, sha256, size}, ...] }`). В `GITHUB_OUTPUT` пишутся `sha256` и `size` основного варианта (`apple`), `apk_count` и `apk_files`. Затем шаг проверяет целостность каждого `dist/*.apk` через `unzip -tq` и `(cd dist && sha256sum -c SHA256SUMS.txt)`. Вывод — в `ci-logs/checksums.log`.
12. **Генерация заметок релиза** (`changed=true`) — `scripts/release-notes.mjs` с `--artifacts-file dist/artifacts.json` и `--whats-new-file rustore-whatsnew.txt` (плюс `--sha256sums dist/SHA256SUMS.txt`, версия, URL скачивания/релиза/запуска, коммит) пишет русскоязычные заметки в `${RUNNER_TEMP}/release-notes.md`: вступление с дисклеймером, «Сборка», «Что нового в Яндекс Музыке (RuStore)» (changelog из RuStore или фраза «RuStore не опубликовал список изменений для этой версии.»), «APK-варианты» со всеми файлами/размерами/SHA-256, «Что меняет мод», «Установка», «Источник», «Важно» и «Проверка SHA-256». Вывод — в `ci-logs/notes.log`.
13. **Публикация GitHub Release** (`id: publish`, `changed=true`) — через `gh` с `GH_TOKEN`/`GH_REPO` загружаются все `dist/*.apk` (`YandexMusic-Island-apple-universal.apk`, `YandexMusic-Island-spotify-universal.apk`, `YandexMusic-Island-kuwo-universal.apk`, `YandexMusic-Island-luna-universal.apk`) и `dist/SHA256SUMS.txt`:
    - если релиз с тегом уже существует: `gh release upload <tag> <все apk> SHA256SUMS.txt --clobber`, затем `gh release edit <tag> --title ... --notes-file ... --latest`;
    - если релиза нет: `gh release create <tag> <все apk> SHA256SUMS.txt --title ... --notes-file ... --target "$GITHUB_SHA" --latest`;
    - затем берёт фактический URL релиза (`gh release view --json url --jq .url`) и пишет его в `GITHUB_OUTPUT` как `release_url`.
14. **Обновление version.json и push** (`changed=true`) — `scripts/update-version.mjs` с `--artifacts-file dist/artifacts.json` (без `--sha256`/`--size`: top-level `sha256`, `size`, `modVersionName` берутся для основного варианта `apple`, а в массив `variants` пишутся `tag`, `modPackage`, `file`, `sha256`, `size` каждого APK) обновляет `version.json`; бот `github-actions[bot]` коммитит только этот файл сообщением `chore(release): update version.json for <tag> [skip ci]`, затем выполняет `fetch` + `rebase` + `push` в текущую ветку (до 3 попыток). Если `version.json` не изменился, коммит не создаётся. Вывод — в `ci-logs/version.log`.
15. **Загрузка логов workflow** (`if: always()`) — `actions/upload-artifact@v7`, артефакт `check-rustore-logs`, путь `ci-logs/`, хранение 14 дней. Загружается и при успехе, и при сбое.
16. **Создание issue при сбое** (`if: failure()`) — `bash scripts/report-failure.sh`: создаёт или обновляет issue с меткой `autopatch-failure` (см. раздел 7); для тела issue выбирается первый непустой лог из `ci-logs/build-*.log`, затем `build.log`, `check.log`, `meta.log`, `checksums.log`, `notes.log`, `publish.log`, `version.log`.

Если `changed=false`, шаги 9–14 пропускаются, workflow завершается успешно, артефакт с логами всё равно загружается.

## 4. Тег, заголовок релиза, ассеты и `version.json`

### Тег релиза

```
v<sanitized upstreamVersionName>-<upstreamVersionCode>
```

Правила санитизации `upstreamVersionName`:

1. Любая последовательность символов вне `[A-Za-z0-9._-]` заменяется на `-`.
2. Повторяющиеся `-` и `..` схлопываются до одного символа.
3. Ведущие и хвостовые `-` и `.` удаляются.
4. Если строка опустела, используется `version`.

Пример: `versionName = "2026.12.2 #177rur"`, `versionCode = 24026621` → тег **`v2026.12.2-177rur-24026621`**. Схема детерминированная и git-безопасная.

### Заголовок релиза

```
Яндекс Музыка <upstreamVersionName> — OriginOS Island mod (<upstreamVersionCode>)
```

Пример: `Яндекс Музыка 2026.12.2 #177rur — OriginOS Island mod (24026621)`.

### Ассеты релиза

- `YandexMusic-Island-apple-universal.apk` — универсальный подписанный APK для пакета `com.apple.android.music` (вариант `apple`, основной).
- `YandexMusic-Island-spotify-universal.apk` — для пакета `com.spotify.music` (вариант `spotify`).
- `YandexMusic-Island-kuwo-universal.apk` — для пакета `cn.kuwo.player` (вариант `kuwo`).
- `YandexMusic-Island-luna-universal.apk` — для пакета `com.luna.music` (вариант `luna`).
- `SHA256SUMS.txt` — строки вида `<sha256>  <file>` для всех четырёх APK (формат `sha256sum`). Проверка: `cd dist && sha256sum -c SHA256SUMS.txt` (или `sha256sum -c SHA256SUMS.txt` рядом со скачанными ассетами).

Имена APK, пакеты и теги задаются в `config.variants` (`outputApk`, `modPackage`, `tag`,
`accountSuffix`, `title`); переменная `MOD_APK_NAME` и константа `MOD_APK_NAME` в
`scripts/release-meta.mjs` удалены. `scripts/collect-artifacts.mjs` пишет промежуточный
`dist/artifacts.json` (`{ "artifacts": [{tag, modPackage, accountSuffix, title, file, sha256, size}, ...] }`)
для шагов заметок и обновления `version.json`; в ассеты релиза он не входит. В описание релиза
(`scripts/release-notes.mjs`) попадает changelog Яндекс Музыки из RuStore (`--whats-new-file
rustore-whatsnew.txt`, поле `whatsNew` из `overallInfo`), а если RuStore его не опубликовал —
фраза «RuStore не опубликовал список изменений для этой версии.».

### `modVersionName`

```
<upstreamVersionName> (Island <config.tag>)
```

Пример для `config.tag = "apple"` (основной вариант, `variants[0]`): `2026.12.2 #177rur (Island apple)`. Значение вычисляет `scripts/release-meta.mjs` для основного варианта; если патчер пишет в манифест другое `versionName`, формулу нужно согласовать здесь.

### `version.json`

Обновляется только после успешной публикации релиза. Канонический порядок ключей:

```json
{
  "upstreamVersionCode": 24026621,
  "upstreamVersionName": "2026.12.2 #177rur",
  "modVersionName": "2026.12.2 #177rur (Island apple)",
  "sha256": "<64 hex lowercase — основной вариант apple>",
  "size": 54306135,
  "variants": [
    {
      "tag": "apple",
      "modPackage": "com.apple.android.music",
      "file": "YandexMusic-Island-apple-universal.apk",
      "sha256": "<64 hex lowercase>",
      "size": 54306135
    },
    {
      "tag": "spotify",
      "modPackage": "com.spotify.music",
      "file": "YandexMusic-Island-spotify-universal.apk",
      "sha256": "<64 hex lowercase>",
      "size": 54310208
    },
    {
      "tag": "kuwo",
      "modPackage": "cn.kuwo.player",
      "file": "YandexMusic-Island-kuwo-universal.apk",
      "sha256": "<64 hex lowercase>",
      "size": 54309888
    },
    {
      "tag": "luna",
      "modPackage": "com.luna.music",
      "file": "YandexMusic-Island-luna-universal.apk",
      "sha256": "<64 hex lowercase>",
      "size": 54307584
    }
  ],
  "releaseTag": "v2026.12.2-177rur-24026621",
  "releaseUrl": "https://github.com/OWNER/REPO/releases/tag/v2026.12.2-177rur-24026621",
  "updatedAt": "2026-12-20T12:34:56.789Z"
}
```

| Поле | Тип | Описание |
| --- | --- | --- |
| `upstreamVersionCode` | number | `versionCode` оригинального APK из RuStore. |
| `upstreamVersionName` | string | `versionName` оригинального APK из RuStore. |
| `modVersionName` | string | Версия мода по формуле выше для основного варианта (`config.tag`, сейчас `apple`). |
| `sha256` | string | SHA-256 итогового APK основного варианта (`variants[0]`, `apple`), 64 hex-символа в нижнем регистре. |
| `size` | number | Размер APK основного варианта в байтах. |
| `variants` | array | Все собранные APK: элементы `{tag, modPackage, file, sha256, size}` (тег варианта, пакет, имя файла-ассета, SHA-256 и размер в байтах). |
| `releaseTag` | string | Тег опубликованного релиза. |
| `releaseUrl` | string | Фактический URL релиза на GitHub. |
| `updatedAt` | string | Время обновления в UTC, ISO 8601 (`new Date().toISOString()`). |

Top-level `sha256`, `size` и `modVersionName` сохранены для обратной совместимости и относятся к
основному варианту (`apple`); `variants` описывает все APK релиза. Числа размеров в примере выше —
иллюстративные.

`scripts/update-version.mjs` сохраняет отступы исходного файла (по умолчанию 2 пробела), добавляет финальный перевод строки, сохраняет неизвестные дополнительные ключи после канонических. С `--artifacts-file dist/artifacts.json` значения `sha256`/`size` и массив `variants` берутся из `artifacts.json` (если `--sha256`/`--size` переданы дополнительно, они сверяются с основным артефактом); без `--artifacts-file` флаги `--sha256` и `--size` обязательны, а `variants` не обновляется (существующее значение сохраняется). `updatedAt` меняется при каждом успешном релизе, включая `force`.

Файл `version.json` должен существовать в репозитории к моменту запуска workflow: его читает `patcher/check-rustore.mjs`. Допустим минимальный `{}` или файл с полями прошлого релиза; после первого успешного релиза `update-version.mjs` создаст/дополнит все поля.

### Повторный релиз существующего тега (`force`)

Если релиз с тегом уже есть, workflow не пересоздаёт и не двигает тег: он заменяет ассеты (`--clobber`), обновляет заголовок и заметки, помечает релиз как latest и обновляет `version.json` (новые `sha256`, `size`, `variants`, `updatedAt`). Тег остаётся указывать на коммит, с которого релиз был создан впервые; в заметках указывается коммит текущей пересборки. Если нужно передвинуть тег, удалите релиз и тег вручную и запустите workflow заново.

> **Важно:** при включённых GitHub Immutable Releases замена ассетов и тегов запрещена. Для работы `force`-пересборок отключите immutability (см. раздел 7).

## 5. Локальный запуск

Нужны: Node.js 22+, JDK 17 (`java`, `javac` в `PATH`), Android SDK с `platforms;android-35` и `build-tools;35.0.0`, переменные `ANDROID_HOME`/`ANDROID_SDK_ROOT`, `bash`, `sha256sum`, `unzip`, а также `patcher/*`, `config.json`, `vendor/*` из репозитория. Под Windows используйте Git Bash или WSL.

```bash
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$ANDROID_HOME}"
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/build-tools/35.0.0:$PATH"

test -d "$ANDROID_HOME/platforms/android-35"
test -d "$ANDROID_HOME/build-tools/35.0.0"
node --version
java -version
javac -version
```

### 5.1. Проверка RuStore

```bash
export GITHUB_OUTPUT="$(mktemp)"
export NODE_EXTRA_CA_CERTS="$PWD/vendor/certs/russian_trusted_root_ca.pem"
node patcher/check-rustore.mjs \
  --config config.json --version-file version.json \
  --download rustore-upstream.apk --whats-new-file rustore-whatsnew.txt \
  --github-output
cat "$GITHUB_OUTPUT"
```

`--whats-new-file` необязателен локально: он сохраняет changelog Яндекс Музыки (`whatsNew` из `overallInfo` RuStore), при отсутствии changelog создаётся пустой файл. Для принудительной пересборки добавьте `--force`. Для `static-m.rustore.ru` используется корневой сертификат «Russian Trusted Root CA» из `vendor/certs/russian_trusted_root_ca.pem`; в workflow он подключается через `NODE_EXTRA_CA_CERTS`, локально его нужно задать так же (см. 5.1 и `docs/PATCHER.md`).

### 5.2. Сборка и контрольные суммы

```bash
for tag in apple spotify kuwo luna; do
  node patcher/build.mjs \
    --input rustore-upstream.apk \
    --config config.json \
    --variant "$tag" \
    --work "build-work-$tag"
done

node scripts/collect-artifacts.mjs \
  --config config.json --dist dist --output dist/artifacts.json

(cd dist && sha256sum -c SHA256SUMS.txt)
```

Цикл можно строить по тегам из `config.variants`; по умолчанию (без `--variant`) собирается основной вариант `apple`, а без `--output` APK пишется в `dist/<variant.outputApk>` — `YandexMusic-Island-<tag>-universal.apk`. `collect-artifacts.mjs` проверяет наличие каждого APK и размер ≥ 10 МиБ, считает SHA-256 и пишет `dist/SHA256SUMS.txt` и `dist/artifacts.json`. Для отладки сборки можно добавить `--keep-work`, затем изучить `build-work-<tag>` (в CI этот флаг не используется).

### 5.3. Метаданные, заметки и `version.json` без публикации

```bash
VERSION_CODE=24026621
VERSION_NAME='2026.12.2 #177rur'
REPOSITORY='OWNER/REPO'

export GITHUB_OUTPUT="$(mktemp)"
node scripts/release-meta.mjs \
  --config config.json --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  --repository "$REPOSITORY" --github-output
cat "$GITHUB_OUTPUT"

node scripts/release-notes.mjs \
  --config config.json --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  --sha256sums dist/SHA256SUMS.txt \
  --artifacts-file dist/artifacts.json \
  --whats-new-file rustore-whatsnew.txt \
  --output release-notes.md \
  --repository "$REPOSITORY"

node scripts/update-version.mjs \
  --file version.json --config config.json \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  --artifacts-file dist/artifacts.json \
  --release-url "https://github.com/$REPOSITORY/releases/tag/v2026.12.2-177rur-24026621" \
  --updated-at "2026-12-20T00:00:00.000Z"
```

`release-meta.mjs --github-output` пишет `tag`, `title`, `mod_version_name`, `release_url`, `variants` и `apk_files`. `--whats-new-file` для `release-notes.mjs` необязателен: если файла нет (или changelog пуст), в заметки попадёт фраза «RuStore не опубликовал список изменений для этой версии.». `update-version.mjs` с `--artifacts-file` не требует `--sha256`/`--size` вручную (они берутся из основного артефакта и записываются в top-level, а все APK попадают в массив `variants`); без `--artifacts-file` флаги `--sha256` и `--size` обязательны, как раньше. `--updated-at` необязателен и нужен только для воспроизводимого локального теста; без него подставляется текущее время. `--help` поддерживается всеми `.mjs`-скриптами.

### 5.4. Публикация вручную

Обычно публиковать с ноутбука не нужно: используйте `workflow_dispatch` с `force=true`. Если публикация всё же нужна вручную, выполните те же команды `gh`, что и в workflow (нужен `gh auth login` с правом `contents: write`); публикуются все собранные APK и общий `SHA256SUMS.txt` (`dist/artifacts.json` не публикуется):

```bash
TAG='v2026.12.2-177rur-24026621'
TITLE='Яндекс Музыка 2026.12.2 #177rur — OriginOS Island mod (24026621)'

if gh release view "$TAG" >/dev/null 2>&1; then
  gh release upload "$TAG" dist/YandexMusic-Island-*-universal.apk dist/SHA256SUMS.txt --clobber
  gh release edit "$TAG" --title "$TITLE" --notes-file release-notes.md --latest
else
  gh release create "$TAG" dist/YandexMusic-Island-*-universal.apk dist/SHA256SUMS.txt \
    --title "$TITLE" --notes-file release-notes.md --target "$(git rev-parse HEAD)" --latest
fi
```

После этого закоммитьте `version.json` и отправьте изменения в ветку.

### 5.5. Вспомогательные скрипты

| Файл | Назначение |
| --- | --- |
| `scripts/release-meta.mjs` | Вычисляет `tag`, `title`, `mod_version_name`, `release_url` и список `variants`; с `--github-output` пишет также `variants` (теги через пробел) и `apk_files` (имена APK через пробел); экспортирует общие функции для остальных скриптов. |
| `scripts/release-notes.mjs` | Генерирует русскоязычные заметки релиза из `config.json`, версии upstream, `SHA256SUMS.txt`/`artifacts.json` и changelog'а из RuStore (`--whats-new-file`). |
| `scripts/update-version.mjs` | Обновляет `version.json` (включая массив `variants` при `--artifacts-file`), сохраняя форматирование и дополнительные ключи. |
| `scripts/collect-artifacts.mjs` | Проверяет APK всех вариантов из `config.variants` (наличие, размер ≥ 10 МиБ, SHA-256), пишет `SHA256SUMS.txt` и `artifacts.json`, outputs `sha256`, `size`, `apk_count`, `apk_files`. |
| `scripts/report-failure.sh` | Создаёт или обновляет issue `autopatch-failure` при сбое workflow (best-effort, всегда возвращает `0`). |

Быстрая проверка синтаксиса без запуска:

```bash
node --check scripts/release-meta.mjs
node --check scripts/release-notes.mjs
node --check scripts/update-version.mjs
node --check scripts/collect-artifacts.mjs
bash -n scripts/report-failure.sh
```

## 6. Принудительная пересборка (force rebuild)

Когда нужно: пересобрать APK после исправления патчера без изменения версии в RuStore, переподписать/перезалить ассеты, восстановить ассеты после неудачной загрузки, обновить `version.json` после сбоя push.

1. Запустите workflow вручную с `force=true` (UI или `gh workflow run check-rustore.yml --ref main -f force=true`).
2. `check-rustore.mjs` получает `--force` и обязан вернуть `changed=true` даже при совпадении `versionCode`.
3. Workflow заново скачивает APK, собирает все варианты (`YandexMusic-Island-<tag>-universal.apk` для `apple`, `spotify`, `kuwo`, `luna`), пересчитывает `SHA256SUMS.txt`, `artifacts.json` и заметки.
4. Если релиз с тегом уже существует: ассеты заменяются (`gh release upload --clobber`), заголовок и заметки обновляются, релиз помечается latest. Если релиза нет — он создаётся.
5. `version.json` обновляется новыми `sha256`, `size`, `variants`, `updatedAt`, `releaseUrl` и коммитится ботом.
6. При любом сбое создаётся/обновляется issue `autopatch-failure`; старый релиз не удаляется, но при сбое на шаге `gh release upload --clobber` существующие ассеты могут быть уже удалены — просто повторите `force=true` после устранения причины.

Обычный ручной запуск с `force=false` выполняет только проверку: если версия не изменилась, сборка и релиз не запускаются.

## 7. Диагностика сбоев

### Где смотреть детали

- **Actions → запуск workflow**: полный лог всех шагов.
- **Артефакт `check-rustore-logs`** (хранится 14 дней): `ci-logs/check.log`, `meta.log`, `build-<tag>.log` по одному на вариант (`build-apple.log`, `build-spotify.log`, `build-kuwo.log`, `build-luna.log`), `checksums.log`, `notes.log`, `version.log`. `scripts/report-failure.sh` выбирает самый свежий непустой `build-*.log` (лог последнего, то есть упавшего варианта), затем `build.log` → `check.log` → `meta.log` → `checksums.log` → `notes.log` → `publish.log` → `version.log`.
- **Issue с меткой `autopatch-failure`**: заголовок `Автосборка не удалась: Яндекс Музыка <name> (<code>)` (или `Автосборка не удалась: проверка RuStore`, если версия ещё не определена). В теле/комментарии — ссылка на запуск, версия, последние 80 строк релевантного лога (до 12 000 символов), ссылка на этот документ.
- **Как работает дедупликация issue:** `report-failure.sh` ищет открытый issue, чей заголовок начинается с `Автосборка не удалась` и содержит `(<version_code>)` (или `проверка RuStore`). Если нашёл — добавляет комментарий, иначе создаёт новый issue с меткой `autopatch-failure` (метка создаётся автоматически). Ошибки самого репортёра не роняют workflow дополнительно — в логе появится `::warning::`.
- **Закрытие issue:** после устранения проблемы issue нужно закрыть вручную; следующий сбой той же версии обновит его, только если оно ещё открыто.

### Типовые сбои

| Симптом | Вероятная причина | Что делать |
| --- | --- | --- |
| Шаг `Проверка RuStore и релиз` упал, `changed` пуст или невалиден | RuStore изменил API/разметку, сеть/TLS/rate limit, изменился контракт `check-rustore.mjs`. | Смотрите `ci-logs/check.log`; воспроизведите локально (5.1). Если сломался патчер — исправьте и запустите workflow (при необходимости `force=true`). Проверьте, что в job задан `NODE_EXTRA_CA_CERTS` с `vendor/certs/russian_trusted_root_ca.pem` (без него Node не доверяет цепочке `Russian Trusted Root CA → Russian Trusted Sub CA`). `RUSTORE_TLS_INSECURE=1` — только крайняя мера для локальной диагностики, не коммитьте его в workflow. |
| `Проверка результатов check-rustore`: `changed` пуст, `version_code` не число, `version_name` пуст, нет `rustore-upstream.apk` или `rustore-whatsnew.txt` | Патчер не записал обязательные строки в `GITHUB_OUTPUT`, не скачал APK или не создал файл changelog при `changed=true`. | Сверьте вывод `check-rustore.mjs` с контрактом в разделе 3; исправьте патчер. |
| Ошибка на `Установка пакетов Android SDK` / `Проверка инструментов` | Недоступен Android SDK репозиторий, не принята лицензия, нет пакета `platforms;android-35` или `build-tools;35.0.0`, сломался `apksigner`. | Перезапустите run (транзиентная сеть). Если повторяется — проверьте лог `sdkmanager`, при необходимости обновите версии пакетов в workflow. |
| Ошибка на `Сборка APK мода` | Новый upstream сломал smali-патчи, упал декомпилятор/сборщик, нет `vendor/`-зависимостей или ключа подписи, не хватило памяти/времени. | Смотрите `ci-logs/build-<tag>.log` (например, `build-apple.log`) и артефакт; воспроизведите локально (5.2) с `--keep-work` и изучите `build-work-<tag>`. Исправьте патчер/патчи и запустите `force=true` (если версия уже определена) или дождитесь следующей проверки. Старый релиз и `version.json` при этом не меняются. |
| Ошибка на `Проверка APK и генерация SHA256SUMS` | APK какого-то варианта отсутствует в `dist/`, меньше 10 МиБ, повреждён zip, не сошёлся `SHA256SUMS.txt` или `build.mjs` вернул 0 без результата. | Смотрите `ci-logs/build-<tag>.log` и `ci-logs/checksums.log`, проверьте наличие `dist/YandexMusic-Island-<tag>-universal.apk` для всех тегов из `config.variants` (`config.json`). Порог 10 МиБ задан в `scripts/collect-artifacts.mjs` (`MIN_APK_BYTES` / `--min-size-bytes`) — меняйте только осознанно. |
| `Публикация GitHub Release`: `403` / `Resource not accessible by integration` | У `GITHUB_TOKEN` нет `contents: write` (политика организации/репозитория), либо релиз/тег защищены. | Проверьте Settings → Actions → General → Workflow permissions и политики организации; не убирайте `contents: write` из workflow. |
| `Публикация GitHub Release`: отказ при существующем релизе | Включены Immutable Releases (нельзя менять ассеты/тег), релиз в draft или тег занят чужим релизом. | Для Immutable Releases отключите immutability либо удалите релиз и тег вручную и запустите `force=true`. Для draft — опубликуйте/удалите draft вручную. |
| `gh release upload --clobber` оборвался | Сетевой сбой при загрузке; старые ассеты могли быть уже удалены. | Перезапустите `force=true` — ассеты будут загружены заново. |
| `Обновление version.json и push` упал на `git push` | Защита ветки/required PR, `contents: write` ограничен, гонка с другим коммитом, конфликт в `version.json`. | Workflow сам делает до 3 попыток `fetch` + `rebase` + `push`. При `403`/правилах ветки разрешите `github-actions[bot]` обход или измените правила. При конфликте разрешите его вручную и запустите `force=true`. **Релиз к этому моменту уже может быть опубликован, а `version.json` — устареть**; после исправления прав повторный `force=true` обновит и релиз, и `version.json`. |
| Issue `autopatch-failure` не создался | `issues: write` ограничен, метка не создалась и fallback не сработал, GitHub API недоступен, либо `checkout` не выполнился и `scripts/report-failure.sh` отсутствует. | Смотрите предупреждения `::warning::` в логе запуска; создайте issue вручную. Отсутствие issue не меняет статус workflow — он уже failed. |
| Плановый запуск не происходит | Workflow не в ветке по умолчанию; расписание отключено GitHub после длительной неактивности репозитория; Actions выключены; cron задерживается. | Проверьте вкладку Actions и включите workflow при необходимости; убедитесь, что файл есть в default branch. Запустите вручную. |
| Новый ручной запуск ждёт в очереди | Уже идёт другой запуск `check-rustore` (concurrency). | Дождитесь завершения текущего; отмена не выполняется намеренно. |
| `Проверка, что запуск из ветки` | `workflow_dispatch` запущен на теге. | Запускайте workflow из ветки. |

### Если сборка упала после определения новой версии

Workflow завершается со статусом failed, релиз не публикуется, `version.json` не меняется. После исправления патчера/инфраструктуры запустите workflow вручную с `force=true` — версия уже определена, поэтому повторная сборка и релиз произойдут даже без изменения `versionCode` в RuStore.

## 8. Допущения и ограничения

- Контракт патчера (`patcher/check-rustore.mjs`, `patcher/build.mjs`, `config.json`, `version.json`, `vendor/`) предполагается таким, как описано в разделах 1 и 3. При изменении имён файлов, флагов или списка выходов `check-rustore.mjs` нужно обновить workflow и эту документацию. `version.json` должен присутствовать в репозитории (минимум `{}`).
- `config.json` должен содержать `upstreamPackage`, `upstreamAppId`, `excludedPackages` (сейчас `com.kugou.android`, `com.hiby.music`) и массив `variants` (у каждого `modPackage`, `tag`, `accountSuffix`, `outputApk`, `title`; теги, пакеты и имена файлов уникальны). Top-level `modPackage`, `tag`, `accountSuffix`, `outputApk` зеркалируют основной вариант `variants[0]` (`apple`) и проверяются валидацией `patcher/config.mjs` на совпадение; `outputApk` по умолчанию — `YandexMusic-Island-<tag>-universal.apk`. `MOD_APK_NAME` не используется: список вариантов, имена APK и `variants` в `version.json` следуют из `config.variants`.
- Проверка сборки в CI ограничена: наличие файла, размер ≥ 10 МиБ, целостность zip, SHA-256. Глубокую проверку (подпись, манифест, установка) выполняет `patcher/build.mjs`; установка на устройство в CI не производится.
- Предполагается, что `vendor/` с JDK/Android-зависимостями хранится в репозитории как обычные файлы. Если он подключён через Git LFS, добавьте `lfs: true` в шаг `actions/checkout`.
- Immutable Releases на GitHub несовместимы с пересборкой существующего релиза (`--clobber`); для `force`-сценария они должны быть отключены.
- Workflow намеренно не запускается по `push` и не использует PAT; все изменения `version.json` идут только из успешного релиза.
- Часовой пояс cron и `updatedAt` — UTC; время `updatedAt` берётся с часов runner'а GitHub.
- Ветка по умолчанию и основная работа предполагаются в `main`; имя ветки для push берётся из `github.ref_name` запущенного workflow.
