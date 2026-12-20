# CI и релизы (`.github/workflows/check-rustore.yml`)

Workflow автоматически проверяет новые версии Яндекс Музыки в RuStore, собирает OriginOS Island mod, публикует GitHub Release и обновляет `version.json`. Документ описывает триггеры, права, контракт с патчером, локальный запуск, принудительную пересборку и диагностику сбоев.

## 1. Триггеры и расписание

| Триггер | Параметры | Поведение |
| --- | --- | --- |
| `schedule` | `cron: '0 */8 * * *'` | Запуск каждые 8 часов по UTC: 00:00, 08:00, 16:00. GitHub может задержать плановый запуск под нагрузкой. Расписание работает только для workflow в ветке по умолчанию. |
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
     --download rustore-upstream.apk --github-output [--force]
   ```
   `--force` добавляется только при `force=true`. Вывод дублируется в `ci-logs/check.log`. Патчер должен записать в `GITHUB_OUTPUT`: `changed=true|false`, `version_code`, `version_name`, `version_key`, `download_url`, `file_size`. При неизменной версии патчер завершается с кодом `0` и `changed=false`.
8. **Проверка результатов check-rustore** — проверяет, что `changed` равен `true` или `false`; при `changed=true` требует числовой `version_code`, непустой `version_name` и непустой скачанный `rustore-upstream.apk`. Защищает от тихой поломки контракта патчера.
9. **Вычисление метаданных релиза** (`id: meta`, только при `changed=true`) — `scripts/release-meta.mjs` вычисляет `tag`, `title`, `mod_version_name`, `release_url` (см. раздел 4).
10. **Сборка APK мода** (`changed=true`) — запускает:
    ```bash
    node patcher/build.mjs \
      --input rustore-upstream.apk \
      --output dist/YandexMusic-Island-apple-universal.apk \
      --config config.json --work build-work
    ```
    Вывод дублируется в `ci-logs/build.log`. Ненулевой код возврата патчера останавливает workflow до публикации.
11. **Проверка APK и генерация SHA256SUMS** (`id: checksums`, `changed=true`) — проверяет существование APK, размер не менее 10 МиБ (`10 * 1024 * 1024` байт), целостность zip (`unzip -tq`), создаёт `dist/SHA256SUMS.txt` в формате `sha256sum` и проверяет его через `sha256sum -c`. Выходы шага: `sha256`, `size`.
12. **Генерация заметок релиза** (`changed=true`) — `scripts/release-notes.mjs` пишет русскоязычные заметки в `${RUNNER_TEMP}/release-notes.md`.
13. **Публикация GitHub Release** (`id: publish`, `changed=true`) — через `gh` с `GH_TOKEN`/`GH_REPO`:
    - если релиз с тегом уже существует: `gh release upload <tag> <apk> <sums> --clobber`, затем `gh release edit <tag> --title ... --notes-file ... --latest`;
    - если релиза нет: `gh release create <tag> <apk> <sums> --title ... --notes-file ... --target "$GITHUB_SHA" --latest`;
    - затем берёт фактический URL релиза (`gh release view --json url --jq .url`) и пишет его в `GITHUB_OUTPUT` как `release_url`.
14. **Обновление version.json и push** (`changed=true`) — `scripts/update-version.mjs` обновляет `version.json`, бот `github-actions[bot]` коммитит только этот файл сообщением `chore(release): update version.json for <tag> [skip ci]`, затем выполняет `fetch` + `rebase` + `push` в текущую ветку (до 3 попыток). Если `version.json` не изменился, коммит не создаётся.
15. **Загрузка логов workflow** (`if: always()`) — `actions/upload-artifact@v7`, артефакт `check-rustore-logs`, путь `ci-logs/`, хранение 14 дней. Загружается и при успехе, и при сбое.
16. **Создание issue при сбое** (`if: failure()`) — `bash scripts/report-failure.sh`: создаёт или обновляет issue с меткой `autopatch-failure` (см. раздел 7).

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

- `YandexMusic-Island-apple-universal.apk` — универсальный подписанный APK.
- `SHA256SUMS.txt` — строка вида `<sha256>  YandexMusic-Island-apple-universal.apk` (формат `sha256sum`). Проверка: `cd dist && sha256sum -c SHA256SUMS.txt` (или `sha256sum -c SHA256SUMS.txt` рядом со скачанными ассетами).

Имя APK с вариантом `apple` зафиксировано в `env.MOD_APK_NAME` workflow и в константе `MOD_APK_NAME` в `scripts/release-meta.mjs` (её используют заметки релиза). При смене варианта (`config.tag`) нужно синхронно поменять имя файла в этих местах.

### `modVersionName`

```
<upstreamVersionName> (Island <config.tag>)
```

Пример для `config.tag = "apple"`: `2026.12.2 #177rur (Island apple)`. Значение вычисляет `scripts/release-meta.mjs`; если патчер пишет в манифест другое `versionName`, формулу нужно согласовать здесь.

### `version.json`

Обновляется только после успешной публикации релиза. Канонический порядок ключей:

```json
{
  "upstreamVersionCode": 24026621,
  "upstreamVersionName": "2026.12.2 #177rur",
  "modVersionName": "2026.12.2 #177rur (Island apple)",
  "sha256": "<64 hex lowercase>",
  "size": 40234567,
  "releaseTag": "v2026.12.2-177rur-24026621",
  "releaseUrl": "https://github.com/OWNER/REPO/releases/tag/v2026.12.2-177rur-24026621",
  "updatedAt": "2026-12-20T12:34:56.789Z"
}
```

| Поле | Тип | Описание |
| --- | --- | --- |
| `upstreamVersionCode` | number | `versionCode` оригинального APK из RuStore. |
| `upstreamVersionName` | string | `versionName` оригинального APK из RuStore. |
| `modVersionName` | string | Версия мода по формуле выше. |
| `sha256` | string | SHA-256 итогового APK, 64 hex-символа в нижнем регистре. |
| `size` | number | Размер итогового APK в байтах. |
| `releaseTag` | string | Тег опубликованного релиза. |
| `releaseUrl` | string | Фактический URL релиза на GitHub. |
| `updatedAt` | string | Время обновления в UTC, ISO 8601 (`new Date().toISOString()`). |

`scripts/update-version.mjs` сохраняет отступы исходного файла (по умолчанию 2 пробела), добавляет финальный перевод строки, сохраняет неизвестные дополнительные ключи после канонических. `updatedAt` меняется при каждом успешном релизе, включая `force`.

Файл `version.json` должен существовать в репозитории к моменту запуска workflow: его читает `patcher/check-rustore.mjs`. Допустим минимальный `{}` или файл с полями прошлого релиза; после первого успешного релиза `update-version.mjs` создаст/дополнит все поля.

### Повторный релиз существующего тега (`force`)

Если релиз с тегом уже есть, workflow не пересоздаёт и не двигает тег: он заменяет ассеты (`--clobber`), обновляет заголовок и заметки, помечает релиз как latest и обновляет `version.json` (новые `sha256`, `size`, `updatedAt`). Тег остаётся указывать на коммит, с которого релиз был создан впервые; в заметках указывается коммит текущей пересборки. Если нужно передвинуть тег, удалите релиз и тег вручную и запустите workflow заново.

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
  --download rustore-upstream.apk --github-output
cat "$GITHUB_OUTPUT"
```

Для принудительной пересборки добавьте `--force`. Для `static-m.rustore.ru` используется корневой сертификат «Russian Trusted Root CA» из `vendor/certs/russian_trusted_root_ca.pem`; в workflow он подключается через `NODE_EXTRA_CA_CERTS`, локально его нужно задать так же (см. 5.1 и `docs/PATCHER.md`).

### 5.2. Сборка и контрольные суммы

```bash
mkdir -p dist
node patcher/build.mjs \
  --input rustore-upstream.apk \
  --output dist/YandexMusic-Island-apple-universal.apk \
  --config config.json --work build-work

(cd dist && sha256sum YandexMusic-Island-apple-universal.apk > SHA256SUMS.txt \
  && sha256sum -c SHA256SUMS.txt)
```

Для отладки сборки можно добавить `--keep-work`, затем изучить `build-work` (в CI этот флаг не используется).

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

SHA256="$(awk '{print $1}' dist/SHA256SUMS.txt)"
SIZE="$(stat -c '%s' dist/YandexMusic-Island-apple-universal.apk)"   # macOS: stat -f%z ...

node scripts/release-notes.mjs \
  --config config.json --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  --sha256sums dist/SHA256SUMS.txt --output release-notes.md \
  --repository "$REPOSITORY"

node scripts/update-version.mjs \
  --file version.json --config config.json \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  --sha256 "$SHA256" --size "$SIZE" \
  --release-url "https://github.com/$REPOSITORY/releases/tag/v2026.12.2-177rur-24026621" \
  --updated-at "2026-12-20T00:00:00.000Z"
```

`--updated-at` необязателен и нужен только для воспроизводимого локального теста; без него подставляется текущее время. `--help` поддерживается всеми тремя `.mjs`-скриптами.

### 5.4. Публикация вручную

Обычно публиковать с ноутбука не нужно: используйте `workflow_dispatch` с `force=true`. Если публикация всё же нужна вручную, выполните те же команды `gh`, что и в workflow (нужен `gh auth login` с правом `contents: write`):

```bash
TAG='v2026.12.2-177rur-24026621'
TITLE='Яндекс Музыка 2026.12.2 #177rur — OriginOS Island mod (24026621)'

if gh release view "$TAG" >/dev/null 2>&1; then
  gh release upload "$TAG" dist/YandexMusic-Island-apple-universal.apk dist/SHA256SUMS.txt --clobber
  gh release edit "$TAG" --title "$TITLE" --notes-file release-notes.md --latest
else
  gh release create "$TAG" dist/YandexMusic-Island-apple-universal.apk dist/SHA256SUMS.txt \
    --title "$TITLE" --notes-file release-notes.md --target "$(git rev-parse HEAD)" --latest
fi
```

После этого закоммитьте `version.json` и отправьте изменения в ветку.

### 5.5. Вспомогательные скрипты

| Файл | Назначение |
| --- | --- |
| `scripts/release-meta.mjs` | Вычисляет `tag`, `title`, `mod_version_name`, `release_url`; экспортирует общие функции для остальных скриптов. |
| `scripts/release-notes.mjs` | Генерирует русскоязычные заметки релиза из `config.json`, версии upstream, `SHA256SUMS.txt` и метаданных запуска. |
| `scripts/update-version.mjs` | Обновляет `version.json`, сохраняя форматирование и дополнительные ключи. |
| `scripts/report-failure.sh` | Создаёт или обновляет issue `autopatch-failure` при сбое workflow (best-effort, всегда возвращает `0`). |

Быстрая проверка синтаксиса без запуска:

```bash
node --check scripts/release-meta.mjs
node --check scripts/release-notes.mjs
node --check scripts/update-version.mjs
bash -n scripts/report-failure.sh
```

## 6. Принудительная пересборка (force rebuild)

Когда нужно: пересобрать APK после исправления патчера без изменения версии в RuStore, переподписать/перезалить ассеты, восстановить ассеты после неудачной загрузки, обновить `version.json` после сбоя push.

1. Запустите workflow вручную с `force=true` (UI или `gh workflow run check-rustore.yml --ref main -f force=true`).
2. `check-rustore.mjs` получает `--force` и обязан вернуть `changed=true` даже при совпадении `versionCode`.
3. Workflow заново скачивает APK, собирает `YandexMusic-Island-apple-universal.apk`, пересчитывает `SHA256SUMS.txt` и заметки.
4. Если релиз с тегом уже существует: ассеты заменяются (`gh release upload --clobber`), заголовок и заметки обновляются, релиз помечается latest. Если релиза нет — он создаётся.
5. `version.json` обновляется новыми `sha256`, `size`, `updatedAt`, `releaseUrl` и коммитится ботом.
6. При любом сбое создаётся/обновляется issue `autopatch-failure`; старый релиз не удаляется, но при сбое на шаге `gh release upload --clobber` существующие ассеты могут быть уже удалены — просто повторите `force=true` после устранения причины.

Обычный ручной запуск с `force=false` выполняет только проверку: если версия не изменилась, сборка и релиз не запускаются.

## 7. Диагностика сбоев

### Где смотреть детали

- **Actions → запуск workflow**: полный лог всех шагов.
- **Артефакт `check-rustore-logs`** (хранится 14 дней): `ci-logs/check.log`, `meta.log`, `build.log`, `notes.log`, `version.log`.
- **Issue с меткой `autopatch-failure`**: заголовок `Автосборка не удалась: Яндекс Музыка <name> (<code>)` (или `Автосборка не удалась: проверка RuStore`, если версия ещё не определена). В теле/комментарии — ссылка на запуск, версия, последние 80 строк релевантного лога (до 12 000 символов), ссылка на этот документ.
- **Как работает дедупликация issue:** `report-failure.sh` ищет открытый issue, чей заголовок начинается с `Автосборка не удалась` и содержит `(<version_code>)` (или `проверка RuStore`). Если нашёл — добавляет комментарий, иначе создаёт новый issue с меткой `autopatch-failure` (метка создаётся автоматически). Ошибки самого репортёра не роняют workflow дополнительно — в логе появится `::warning::`.
- **Закрытие issue:** после устранения проблемы issue нужно закрыть вручную; следующий сбой той же версии обновит его, только если оно ещё открыто.

### Типовые сбои

| Симптом | Вероятная причина | Что делать |
| --- | --- | --- |
| Шаг `Проверка RuStore и релиз` упал, `changed` пуст или невалиден | RuStore изменил API/разметку, сеть/TLS/rate limit, изменился контракт `check-rustore.mjs`. | Смотрите `ci-logs/check.log`; воспроизведите локально (5.1). Если сломался патчер — исправьте и запустите workflow (при необходимости `force=true`). Проверьте, что в job задан `NODE_EXTRA_CA_CERTS` с `vendor/certs/russian_trusted_root_ca.pem` (без него Node не доверяет цепочке `Russian Trusted Root CA → Russian Trusted Sub CA`). `RUSTORE_TLS_INSECURE=1` — только крайняя мера для локальной диагностики, не коммитьте его в workflow. |
| `Проверка результатов check-rustore`: `changed` пуст, `version_code` не число, `version_name` пуст, нет `rustore-upstream.apk` | Патчер не записал обязательные строки в `GITHUB_OUTPUT` или не скачал APK при `changed=true`. | Сверьте вывод `check-rustore.mjs` с контрактом в разделе 3; исправьте патчер. |
| Ошибка на `Установка пакетов Android SDK` / `Проверка инструментов` | Недоступен Android SDK репозиторий, не принята лицензия, нет пакета `platforms;android-35` или `build-tools;35.0.0`, сломался `apksigner`. | Перезапустите run (транзиентная сеть). Если повторяется — проверьте лог `sdkmanager`, при необходимости обновите версии пакетов в workflow. |
| Ошибка на `Сборка APK мода` | Новый upstream сломал smali-патчи, упал декомпилятор/сборщик, нет `vendor/`-зависимостей или ключа подписи, не хватило памяти/времени. | Смотрите `ci-logs/build.log` и артефакт; воспроизведите локально (5.2) с `--keep-work` и изучите `build-work`. Исправьте патчер/патчи и запустите `force=true` (если версия уже определена) или дождитесь следующей проверки. Старый релиз и `version.json` при этом не меняются. |
| Ошибка на `Проверка APK и генерация SHA256SUMS` | APK отсутствует, меньше 10 МиБ, повреждён zip или `build.mjs` вернул 0 без результата. | Проверьте `ci-logs/build.log`, путь и имя файла (`dist/YandexMusic-Island-apple-universal.apk`). Порог 10 МиБ задан в workflow (`min_size`) — меняйте только осознанно. |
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
- `config.json` должен содержать строковые `upstreamPackage`, `modPackage`, `tag`, `accountSuffix`; `tag` сейчас `apple`. Имя APK и `MOD_APK_NAME` рассчитаны на вариант `apple`.
- Проверка сборки в CI ограничена: наличие файла, размер ≥ 10 МиБ, целостность zip, SHA-256. Глубокую проверку (подпись, манифест, установка) выполняет `patcher/build.mjs`; установка на устройство в CI не производится.
- Предполагается, что `vendor/` с JDK/Android-зависимостями хранится в репозитории как обычные файлы. Если он подключён через Git LFS, добавьте `lfs: true` в шаг `actions/checkout`.
- Immutable Releases на GitHub несовместимы с пересборкой существующего релиза (`--clobber`); для `force`-сценария они должны быть отключены.
- Workflow намеренно не запускается по `push` и не использует PAT; все изменения `version.json` идут только из успешного релиза.
- Часовой пояс cron и `updatedAt` — UTC; время `updatedAt` берётся с часов runner'а GitHub.
- Ветка по умолчанию и основная работа предполагаются в `main`; имя ветки для push берётся из `github.ref_name` запущенного workflow.
