# Автопатчер: CLI и внутреннее устройство

`patcher/` — автономный кросс-платформенный набор на Node.js (ESM), который превращает
universal APK `ru.yandex.music` из RuStore в подписанный мод под один из пакетов-вариантов
(`config.variants`: `com.apple.android.music`, `com.spotify.music`, `cn.kuwo.player`,
`com.luna.music`) с патчами OriginOS Island. Одинаково работает в Windows и на `ubuntu-latest`
GitHub Actions. PowerShell, `apktool`-декодирование ресурсов и `APKEditor` не используются:
RuStore отдаёт единый universal APK, поэтому APK собирается напрямую из него.

## Состав

```
patcher/
  build.mjs             APK → пропатченный подписанный APK (полный конвейер, --variant <tag>)
  config.mjs            чтение config.json, нормализация и валидация вариантов пакетов
  patch-smali.mjs       Node-порт всех smali-патчей (core + browse + legacy-гейты), идемпотентный
  check-rustore.mjs     проверка версии RuStore + changelog + опциональное скачивание (CLI для CI)
  rustore.mjs           клиент RuStore API без зависимостей (nonce, HMAC, overallInfo, download-link)
  util.mjs              поиск JDK/Android SDK/build-tools, запуск процессов, SHA-256
vendor/
  apktool.jar           apktool 3.0.3 (только smali-декодирование, `-r`)
  smali/*.jar           smali/baksmali 3.0.8 (сборка `-a 28`)
  DirectModTool.java    бинарный патч манифеста и ZIP (компилируется javac при сборке)
  src/com/kolla/ymisland/*.java   исходники IslandPatch + IslandBrowse и утилит
  compat/*.mjs          axml-replace, arsc-tool, dex-sigcheck-patch
  keystore/direct.jks   dev-ключ (alias `direct-mod`, пароль `directmod`)
```

## Требования

- Node.js 18+ (проверено на 24.14.1; CI использует 22).
- JDK 17+ (`java` / `javac` в `PATH` или `JAVA_HOME`).
- Android SDK: `build-tools;35.0.0` (`d8.jar`, `apksigner.jar`, `aapt2`, `zipalign`) и
  `platforms;android-35` (`android.jar`). Поиск: `ANDROID_HOME`, `ANDROID_SDK_ROOT`,
  `%LOCALAPPDATA%\Android\Sdk`, `~/Android/Sdk`, `~/Library/Android/sdk`, `C:\Android\Sdk`.

## `check-rustore.mjs`

```text
node patcher/check-rustore.mjs --config <config.json> [--version-file <version.json>]
                               [--download <path>] [--whats-new-file <path>] [--force]
                               [--github-output] [--write-version <path>] [--json]
```

| Флаг | Назначение |
|---|---|
| `--config` | путь к `config.json` (по умолчанию `config.json`); читает `upstreamPackage`, `upstreamAppId`, `variants` (`modPackage`, `tag`, `accountSuffix`, `outputApk`) |
| `--version-file` | предыдущее состояние: `upstreamVersionCode`, `upstreamVersionName`; если файла нет — `changed=true` |
| `--download <path>` | скачать `.apk`-файл, если версия изменилась, файла нет или указан `--force` |
| `--whats-new-file <path>` | сохранить текст changelog `whatsNew` из `overallInfo` RuStore (пустой файл, если RuStore не опубликовал список изменений для этой версии) |
| `--force` | считать версию изменившейся и перекачать APK |
| `--github-output` | дописать в `$GITHUB_OUTPUT`: `changed`, `version_code`, `version_name`, `version_key`, `download_url`, `file_size` |
| `--write-version <path>` | записать новый `version.json` (вызывать только после успешной сборки/релиза) |
| `--json` | печатать только итоговый JSON |

Код возврата `0` и при `changed=true`, и при `changed=false`; ненулевой — при ошибках сети/конфига
или если RuStore вернул несколько split-URL (доставка сплитами не поддерживается).

Итоговый JSON (`--json`) кроме прежних полей (`changed`, `version_code`, `version_name`,
`version_key`, `download_url`, `file_size`, `upstream_package`, `upstream_app_id`, `mod_package`,
`tag`, `download_kind`, `listed_url`, `listed_size`, `downloaded`) содержит `variants` (список
`{tag, mod_package, output_apk}` из `config.variants`) и `whats_new` (нормализованный текст
changelog из `overallInfo`; пустая строка, если RuStore не опубликовал список изменений).
`mod_package`/`tag` в summary — основной вариант (`variants[0]`).

**`version_key`** = `<versionCode>-<sanitized versionName>`, где всё вне `[A-Za-z0-9._-]`
заменяется на `_`. Пример: `24026621-2026.12.2_177rur`. `versionName` входит в ключ намеренно:
RuStore выпускал `#177gpr` (split APK) и `#177rur` (universal APK) с одним `versionCode 24026621`.

### RuStore API

1. `POST https://api.rustore.ru/v1/secure/nonce` с device-заголовками (Pixel 8 Pro,
   RuStore 1.105.0.2, `deviceId = <16 hex>-<suffix>`, `firmwareVer=16`, `androidSdkVer=36`,
   `ruStoreVerCode=1105002`).
2. `X-Client-Signature = base64(HMAC-SHA256(base64decode(KEY), base64decode(nonce) || base64decode(CERT)))`.
3. `GET https://backapi.rustore.ru/applicationData/overallInfo/<package>` → `body.versionName`,
   `body.appId`, `body.fileSize`, `body.whatsNew` (changelog версии из RuStore; нормализуется и
   сохраняется через `--whats-new-file`, а `scripts/release-notes.mjs` включает его в тело релиза
   в раздел «Что нового в Яндекс Музыке (RuStore)»).
4. `POST https://backapi.rustore.ru/v3/showcase/apps/download-link` с `{appId, firstInstall:true}` →
   `versionCode`, `versionId`, `downloadUrls:[{url,size,hash}]`.
5. Сейчас RuStore возвращает один `*.zip`-URL (упакованный universal APK); клиент берёт парный
   `.apk`-URL с тем же basename и делает `HEAD` для реального размера (`file_size`), потому что
   размер `.zip` (40 367 300) отличается от размера APK (47 203 613 для `#177rur`).
6. Несколько URL → ошибка «split delivery is not supported».

TLS по умолчанию проверяется. `static-m.rustore.ru` использует цепочку «Russian Trusted Root CA →
Russian Trusted Sub CA → rustore.ru»; корневого сертификата нет в стандартном хранилище Node.js
на Linux, поэтому в репозитории лежит публичный корневой сертификат
`vendor/certs/russian_trusted_root_ca.pem` (SHA-256 `936a43fe…fc6504`). Подключите его через
`NODE_EXTRA_CA_CERTS`:

```powershell
$env:NODE_EXTRA_CA_CERTS = "vendor/certs/russian_trusted_root_ca.pem"   # PowerShell
```

```bash
export NODE_EXTRA_CA_CERTS=vendor/certs/russian_trusted_root_ca.pem      # bash
```

В GitHub Actions эта переменная задана на уровне job. `RUSTORE_TLS_INSECURE=1` / 
`NODE_TLS_REJECT_UNAUTHORIZED=0` — только крайняя мера для локальной диагностики, **не в CI**.

## `build.mjs`

```text
node patcher/build.mjs --input <apk> --config <config.json> [--variant <tag>]
                       [--output <apk>] [--work <dir>] [--keep-work] [--sha256-file <path>]
```

| Флаг | Назначение |
|---|---|
| `--input <apk>` | upstream universal APK (обязателен) |
| `--variant <tag>` | вариант из `config.variants` (по умолчанию основной — `variants[0]`, `apple`); выбирает `modPackage`, `tag`, `accountSuffix`, `outputApk`, `title` |
| `--output <apk>` | итоговый APK (по умолчанию `dist/<variant.outputApk>`, т.е. `dist/YandexMusic-Island-<tag>-universal.apk`) |
| `--config <json>` | конфиг (по умолчанию `config.json`) |
| `--work <dir>` | явная рабочая папка (сохраняется после сборки) |
| `--keep-work` | сохранить автосозданную временную папку (по умолчанию удаляется при успехе) |
| `--sha256-file <path>` | записать `<sha256>  <basename>` для итогового APK |

Каждый вариант переименовывает пакет в свой `modPackage`, подставляет
`com.yandex.passport.wl.<accountSuffix>` и sync authority `com.yandex.passport.sync.<modPackage>`
и подписывается тем же dev-ключом `vendor/keystore/direct.jks` (alias `direct-mod`).
Неизвестный тег или запрещённый пакет (`excludedPackages`, `upstreamPackage`, дубликаты тегов/пакетов/файлов)
отклоняются валидацией `patcher/config.mjs`.

Примеры:

```bash
# основной вариант (apple) — dist/YandexMusic-Island-apple-universal.apk
node patcher/build.mjs --input rustore-upstream.apk --config config.json --variant apple --work build-work-apple

# другой вариант — dist/YandexMusic-Island-spotify-universal.apk
node patcher/build.mjs --input rustore-upstream.apk --config config.json --variant spotify --work build-work-spotify

# все варианты из config.variants
for tag in apple spotify kuwo luna; do
  node patcher/build.mjs --input rustore-upstream.apk --config config.json --variant "$tag" --work "build-work-$tag"
done
```

Код возврата `0` только после успешных проверок `apksigner` (v1+v2+v3, включая
`--min-sdk-version 21`), `zipalign -c -P 16 4`, `aapt2 dump badging` (пакет `<variant.modPackage>`,
для `apple` — `com.apple.android.music`), наличия vivo action в `Media3LibraryService` и
`DirectModTool verify`. При ошибке рабочая папка сохраняется, путь печатается.

### Этапы конвейера

1. **Preflight** — поиск JDK, Android SDK, build-tools, `android.jar`; проверка, что вход —
   universal APK (в badging нет `split=`), пакет совпадает с `config.upstreamPackage`; выбор
   варианта `--variant` из `config.variants` (по умолчанию `variants[0]` = `apple`); список
   существующих `classesN.dex`.
2. **Декомпиляция** — `java -jar vendor/apktool.jar d -r -f -o <work>/apktool <input>` (только
   smali; манифест, `resources.arsc` и ресурсы обрабатываются бинарно).
3. **Smali-патчи** — `patch-smali.mjs` (идемпотентно, с точными ошибками anchor'ов):
   - core: `smali/ixm.smali` (`onBuildMetadata`), `smali_classes2/twm.smali` (`onSessionCreated`,
     переносится в `smali_classes8/`), `smali_classes3/b14.smali` (`onAuthHeader`, переносится в
     `smali_classes8/`) — освобождает `method_ids` (в classes2/3 ровно 65536 методов);
   - repeat: `smali/zom.smali` (команда 15 `COMMAND_SET_REPEAT_MODE` всегда в `yom.e`),
     `smali_classes2/t2n.smali` (`n(String, Bundle)` → `IslandPatch.onVivoCustomAction` —
     перехват `vivomusicmix.media.action.PLAY_MODE` до фильтра session-команд);
   - helper-исходники: `IslandDownloads` (реально скачанные треки из локальной БД для
     Download list).
   - browse: `exm.H/J` → `onGetChildren/onSubscribe`, `qwm.b/e/c` →
     `onGetLibraryRoot/onGetItem/onAddMediaItems`; трамплины увеличивают `.locals` на 1 и
     используют освобождённый регистр `vN`;
   - legacy-гейты: `zwm.e` (2 гейта), `r4a.run` (2), `rs2.run` (1) — снимают проверки
     session-команд `50000/50001/50003/50004` для `com.vivo.musicwidgetmix`.
4. **Сборка dex** — `smali.jar assemble -a 28 -j 4` для `smali/`, `smali_classes2/`,
   `smali_classes3/` → `classes.dex`, `classes2.dex`, `classes3.dex`.
5. **Helper + browse + moved smali** — `javac -encoding UTF-8 -source 8 -target 8 -classpath
   android.jar` по `vendor/src/**/*.java`; `smali.jar` собирает `smali_classes8/` в
   `moved-smali.dex`; `d8 --min-api 32 --lib android.jar` объединяет классы и moved smali в один
   `<new>.dex` (индекс = `max(existing classesN.dex)+1`, минимум 4; для 7-dex APK это
   `classes8.dex`). Если d8 выдал больше одного dex — ошибка.
6. **DirectModTool `build-base`** — бинарный патч AXML: пакет → `<variant.modPackage>`, 11 authorities,
   удаление чужих `<permission>` (`RELAY_PERMISSION`, `READ_CREDENTIALS`), добавление
   `<action com.vivo.musicwidgetmix.support.service>` в `Media3LibraryService`; stage-папка с
   dex'ами заменяет/добавляет записи (несжатыми).
7. **Compat** (порядок важен; значения `<variant.*>` берутся из выбранного `--variant`, по
   умолчанию `variants[0]` = `apple`):
   1. `axml-replace.mjs`: `ru.yandex.music.passport` → `<variant.modPackage>.passport`, magic-link,
      `Accounts: …`, `LoginSDK: …`, `SSO: …`;
   2. `arsc-tool.mjs --pkg <variant.modPackage>`: sync authority
      `com.yandex.passport.sync.ru.yandex.music` → `com.yandex.passport.sync.<variant.modPackage>`;
   3. `arsc-tool.mjs --pkg <variant.modPackage>`: `com.yandex.passport` →
      `com.yandex.passport.wl.<variant.accountSuffix>`
      (после sync-замены; пропускается, если `accountSuffix` пуст; для `apple` —
      `com.yandex.passport.wl.apple`);
   4. `dex-sigcheck-patch.mjs`: ветка `if-eqz v2` в `Lb03;->k` (`classes.dex`) — обход проверки
      подписи Passport (2-байтный патч + обновление SHA-1/adler32).
8. **zipalign + apksigner** — `zipalign -P 16 -f 4`, затем
   `java -jar <build-tools>/lib/apksigner.jar sign` (v1+v2+v3, v4 off, ключ
   `vendor/keystore/direct.jks`).
9. **Проверки** — `apksigner verify` (обычный и `--min-sdk-version 21`), `zipalign -c -P 16 4`,
   `aapt2 dump badging`, `aapt2 dump xmltree` (vivo action), `DirectModTool verify`.
10. **Финализация** — копирование в `--output`, `--sha256-file`, итоговый JSON-сводка.

## `config.mjs` и варианты пакетов

`config.json` может задавать несколько вариантов сборки в массиве `variants` (`modPackage`, `tag`,
`accountSuffix`, `outputApk`, `title`). `patcher/config.mjs` читает и валидирует конфиг:

- `modPackage` не может входить в `excludedPackages` (сейчас `com.kugou.android`, `com.hiby.music`)
  и совпадать с `upstreamPackage`;
- теги, `modPackage` и `outputApk` вариантов должны быть уникальны; `tag` — `[A-Za-z0-9._-]+`,
  `outputApk` (по умолчанию `YandexMusic-Island-<tag>-universal.apk`) — имя файла с расширением
  `.apk` без разделителей пути;
- top-level `modPackage`, `tag`, `accountSuffix`, `outputApk` зеркалируют основной вариант
  (`variants[0]`, сейчас `apple`) и проверяются на совпадение с ним; если `variants` нет,
  собирается один вариант из top-level полей.

`resolveVariants()` и `findVariant()` используют `build.mjs`, `check-rustore.mjs` и скрипты
релиза.

## `scripts/collect-artifacts.mjs`

```text
node scripts/collect-artifacts.mjs --config <config.json> --dist <dir>
                                   [--output <artifacts.json>] [--min-size-bytes <n>] [--github-output]
```

Проверяет, что в `--dist` есть APK для каждого варианта из `config.variants`
(`<dist>/<variant.outputApk>`), и что размер каждого файла не меньше порога `--min-size-bytes`
(по умолчанию 10 МиБ = `10 * 1024 * 1024` байт). Считает SHA-256 и размер каждого APK и пишет:

- `<dist>/SHA256SUMS.txt` — строки `<sha256>  <file>` для всех вариантов (формат `sha256sum`);
- `<dist>/artifacts.json` — `{ "artifacts": [{tag, modPackage, accountSuffix, title, file, sha256, size}, ...] }`.

`--output` позволяет дополнительно записать `artifacts.json` по другому пути. С `--github-output`
дописывает в `$GITHUB_OUTPUT`: `sha256` и `size` основного варианта (`artifacts[0]`), `apk_count`
и `apk_files` (имена файлов через пробел). В stdout печатает JSON
`{artifacts, sums, artifacts_file}`.

`artifacts.json` — промежуточный файл (в ассеты релиза не входит): его читают
`scripts/release-notes.mjs` и `scripts/update-version.mjs` через `--artifacts-file`. Заметки
дополнительно принимают `--whats-new-file <path>` (changelog из `check-rustore.mjs`), а
`update-version.mjs` с `--artifacts-file` пишет в `version.json` массив `variants`
(`{tag, modPackage, file, sha256, size}` для каждого APK) и не требует ручных `--sha256`/`--size`.

## `patch-smali.mjs`

```text
node patcher/patch-smali.mjs <apktool-dir> [--only core|browse|gates]... [--json]
```

Библиотека: `patchSmaliTree(root, { core, browse, legacyGates, log })`. Сохраняет переводы строк
файлов (CRLF/LF), пишет UTF-8 без BOM. Повторный запуск — `already` / `Changes: 0`. При
несовпадении anchor'а бросает `PatchError` с файлом и именем anchor'а — без «половинчатого»
патча.

## Проверка на реальных APK

- Базовые 8 smali-патчей (core + browse + legacy-гейты) при переносе с PowerShell на Node
  совпали **байт-в-байт** с эталонным деревом `stage/apktool-work`; повторный запуск — 0 изменений.
- На RuStore universal APK `#177rur` (`versionCode 24026621`, 47 203 613 байт, SHA-256
  `a7b7c9c2d4296b9e4e2cfaf583a644dde603d0517f5ebd412395618fb66ec8a4`) все anchor'ы совпали.
  Repeat-исправление добавляет ещё 2 патча (`zom.smali`, `t2n.smali`), итого 10 smali-файлов;
  сборка из `#177rur` и проверка на vivo V2425A (OriginOS 7) подтвердили работу кнопки повтора.
- Сборка из `#177rur` проходит: `apksigner` v1+v2+v3, `zipalign -c -P 16 4`, badging
  `com.apple.android.music` (вариант `apple`), `arsc-tool verify` (sync authority и
  `com.yandex.passport → com.yandex.passport.wl.apple`), `classes4..7.dex` не изменены.
- Сборка поддерживает несколько вариантов пакетов (см. `config.json` и `config.variants`);
  проверка на устройстве выполнялась для `apple`. Остальные варианты (`spotify`, `kuwo`, `luna`)
  собираются тем же конвейером с заменой `modPackage`/`accountSuffix` и той же подписью.
- Пересборки функционально идентичны, но не гарантированно байт-идентичны: разметка
  `classes.dex..3` может немного отличаться между запусками (тот же размер, та же проверка);
  SHA-256 фиксируется для конкретного артефакта.

## Ограничения

- Если upstream изменит anchor'ы, `build.mjs` упадёт на шаге 3 с точной ошибкой — обновите
  шаблоны в `patcher/patch-smali.mjs`.
- Если в новом APK появится `classesN.dex` с `N >= 8`, номер helper-dex выбирается динамически
  (`classes{N+1}.dex`) и не перезаписывает оригинальный dex.
- `axml-replace.mjs` / `arsc-tool.mjs` перезаписывают ZIP с 32-битными смещениями (APK < 4 ГиБ) и
  удаляют APK Signing Block; APK затем подписывается заново.
- Split-доставка RuStore (несколько `downloadUrls`) явно отклоняется.
- Пакеты из `excludedPackages` (`com.kugou.android`, `com.hiby.music`) и `upstreamPackage`
  запрещены валидацией `patcher/config.mjs`; дубликаты `tag`/`modPackage`/`outputApk` и
  расхождение top-level полей с `variants[0]` тоже отклоняются.
