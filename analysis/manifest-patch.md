# Патч манифеста Yandex Music 2026.12.2: action `com.vivo.musicwidgetmix.support.service`

**Дата:** 2026-12-20
**Объект:** split-APK Yandex Music `ru.yandex.music`, versionCode `24026621`, versionName `2026.12.2 #177gpr`, minSdk 32, targetSdk 36, ABI arm64-v8a.
**Рабочая папка:** `work\manifest-patch` (исходники в `yandex-music-apk` не изменялись).

## 1. Резюме

- **Задача выполнена:** в `base.apk` добавлен ровно один intent-filter с action `com.vivo.musicwidgetmix.support.service` сервису `com.yandex.music.shared.media.session.session.Media3LibraryService`; остальные байты APK (dex, ресурсы, `resources.arsc`, assets, прочие записи) не изменены.
- **Выбран путь B — бинарный патч AXML внутри APK** (`AxmlManifestPatcher.java` + `patch-manifest.ps1`): 2.4–3.4 с, итоговый APK 57 860 791 Б (+274 568 Б / +0.48% к оригиналу, из них ~269 КБ — v1-подпись), все проверки пройдены.
- **Путь A (apktool b) технически собирается, но непригоден по качеству:** 212 с, 66 944 177 Б (+16.25%), dex +18.7%, 157 ресурсных файлов исходного APK отсутствуют в сборке, ссылка в манифесте деградировала до `@null`, добавлен `android:isSplitRequired="true"`, вывод не выровнен (`zipalign` ругается на `classes.dex`).
- **Готовый APK:** `work\manifest-patch\out\base-island.apk` (SHA-256 `55af83db207a2443bb37bf46c5dce8c3e965ad307d7c56c357a0488da7c67551`), подписан v1+v2+v3 dev-ключом RSA-3072 (SHA-256 сертификата `5313e5f6a8bef5241c486a987456ec4353e2ea262af3d97fe97c10ad541754f0`).
- **Split'ы:** оригинальные `split_config.*.apk` подписаны ключом Яндекса (как и оригинальный base) и **несовместимы** с переподписанным base — PackageManager требует единого подписанта для base и всех split'ов. Содержимое split'ов менять не нужно; скрипт с `-ResignSplits` переподписывает их тем же dev-ключом в `out\splits-resigned\`. Установка возможна только после удаления официальной версии (потеря данных) либо с обходом проверки подписи (root/Core Patch); поверх официальной версии — `INSTALL_FAILED_UPDATE_INCOMPATIBLE`.
- **Устройство:** во время проверки `adb devices` показал подключённый vivo V2425A (Android 17 / SDK 37) с установленным оригинальным `ru.yandex.music` (4 split-APK). Установка сознательно **не выполнялась**, чтобы не удалять данные пользователя; проверки ограничены подписью, структурой и aapt2/apksigner.

## 2. Что именно изменено

### 2.1. Целевой сервис в оригинальном манифесте

`aapt2 dump xmltree base.apk --file AndroidManifest.xml` (строки 752–766):

```
E: service (line=752)
  A: android:label="YandexMusic"
  A: android:name="com.yandex.music.shared.media.session.session.Media3LibraryService"
  A: android:enabled=true
  A: android:exported=true
  A: android:foregroundServiceType=0x00000002 (mediaPlayback)
    E: intent-filter (line=758)
        E: action (line=759)
          A: android:name="androidx.media3.session.MediaLibraryService"
    E: intent-filter (line=761)
        E: action (line=764)
          A: android:name="android.media.browse.MediaBrowserService"
```

### 2.2. Результат патча

Добавлен отдельный intent-filter в конец сервиса (порядок и состав существующих элементов не тронуты):

```
E: intent-filter (line=752)
    E: action (line=752)
      A: android:name(0x01010003)="com.vivo.musicwidgetmix.support.service" (Raw: "com.vivo.musicwidgetmix.support.service")
```

Эквивалентный XML:

```xml
<intent-filter>
    <action android:name="com.vivo.musicwidgetmix.support.service"/>
</intent-filter>
```

`exported=true` и `foregroundServiceType=mediaPlayback` уже были — менять их не потребовалось. Action встречается в манифесте ровно один раз (требование `analysis/sources/lyrics/projects.md:71`).

### 2.3. Технические детали бинарного патча AXML

Оригинальный `AndroidManifest.xml` (AXML, 117 852 Б):

| Параметр | Оригинал | После патча | Дельта |
|---|---:|---:|---:|
| Размер AXML | 117 852 Б | 118 080 Б | +228 Б |
| String pool chunk | 49 740 Б | 49 828 Б | +88 Б |
| Строк в pool | 608 (UTF-16, `flags=0`, `styles=0`) | 609 | +1 (индекс 608) |
| `stringsStart` | 2460 | 2464 | +4 |
| Resource map | 62 записи | 62 записи (не тронут) | 0 |
| XML-чанков | 1382 | 1386 | +4 (intent-filter/action) |
| Сжатый размер записи (deflate) | 20 210 Б | 20 252 Б | +42 Б |
| CRC32 записи | — | `0x50c36df6` | — |

Как это сделано в `AxmlManifestPatcher.java`:

1. Строка `com.vivo.musicwidgetmix.support.service` (39 символов) кодируется в формате пула (UTF-16LE: `u16 len=39` + 78 Б символов + `u16 0`, с выравниванием до 4 Б → 84 Б) и дописывается в конец string data; в таблицу offsets добавляется смещение `47280`. Старые строки и их индексы не сдвигаются, поэтому **resource map (62 resource id для строк 0..61) остаётся валидным**; нужные атрибуты уже есть в пуле: `android` namespace = 444, `name` = 3 (resource map[3] = `0x01010003`), `intent-filter` = 448, `action` = 127, `service` = 598.
2. В дерево чанков перед `END_ELEMENT service` (line 752) вставляются 4 узла, скопированные по структуре у существующего action:
   - `START intent-filter`: type `0x0102`, headerSize 16, size 36, ns `0xFFFFFFFF`, name 448, attrStart 20, attrSize 20, attrCount 0;
   - `START action`: size 56, name 127, attrCount 1; атрибут: ns 444, name 3, rawValue 608, typedValue `{size=8, res0=0, dataType=0x03 (STRING), data=608}`;
   - `END action`: type `0x0103`, size 24, name 127;
   - `END intent-filter`: type `0x0103`, size 24, name 448.
   Итого 36+56+24+24 = 140 Б; все внутренние смещения в AXML относительные (от начала чанка), поэтому достаточно обновить `header.size` XML-заголовка — остальные чанки (resource map, namespace, элементы) копируются дословно со сдвигом.
3. Zip пересобирается без перекомпрессии остальных записей: для 3274 записей, кроме манифеста, сохраняются оригинальные local header + extra + сжатые данные; пересчитываются только `localHeaderOffset` в central directory, размеры/CRC манифеста и EOCD. APK Signing Block оригинала (v3-подпись Яндекса) отбрасывается.
4. `zipalign -P 16 -f 4` восстанавливает выравнивание (16 КБ для `.so`/страниц, 4 Б для `resources.arsc` и несжатых записей).
5. `apksigner sign` с dev-ключом: v1 + v2 + v3, v4 off. `stamp-cert-sha256` (исходный source stamp) при этом удаляется apksigner'ом; добавляются `META-INF/MANIFEST.MF`, `META-INF/ISLAND-P.SF`, `META-INF/ISLAND-P.RSA`.

## 3. Проверка двух путей

### 3.1. Сравнение

| Критерий | Путь A: `apktool b` | Путь B: бинарный патч AXML |
|---|---|---|
| Время | 212 с сборка (повторный запуск через скрипт — 235 с) + 26 с копирование 506 МБ / 64 997 файлов | 2.4–3.4 с весь цикл (патч + zipalign + подпись + проверки) |
| Размер APK | 66 944 177 Б raw (+16.25%); 67 212 910 Б signed | 57 860 791 Б signed (+0.48% к оригиналу) |
| Dex (суммарно, несжатый) | 59 821 248 Б (+9 409 760 Б, +18.66%) | 50 411 488 Б (без изменений) |
| `resources.arsc` | 1 013 632 Б (−19 084 Б к оригиналу) | 1 032 716 Б (без изменений) |
| Записи APK | 3118 raw: −339 исходных, +182 новых путей; **157 исходных файлов пропали без замены** (151 `res/layout`, 4 `res/xml`, 1 `res/drawable`, `stamp-cert-sha256`) | 3277 signed: 3275 исходных − `stamp-cert-sha256` + 3 META-INF; 3273 общих записи идентичны по SHA-256, изменена только `AndroidManifest.xml` |
| Манифест | 118 228 Б; action добавлен, но: появился `android:isSplitRequired=true`, `android:resource` у meta-data стал `@null` (был `@0x7f0805aa`), `authorities` вместо ссылки `@0x7f140d85` стал строкой | 118 080 Б; семантических изменений, кроме добавленного intent-filter, нет |
| `aapt2 dump xmltree` | OK, action присутствует | OK, action присутствует |
| `aapt2 dump badging` | совпадает с оригиналом | совпадает с оригиналом (0 отличий) |
| `zipalign -c -P 16 4` | raw — FAIL (`classes.dex BAD - 3` и др.), после zipalign — OK | OK |
| `apksigner verify` | OK после zipalign + подписи (v3; v1+v2+v3 при min-sdk 21) | OK: v3 для minSdk 32; v1/v2/v3 — при `--min-sdk-version 21` |
| Вывод | **не выбран**: пересборка ресурсов и dex деградирует APK | **выбран** |

### 3.2. Путь A (apktool) — подробности

Команды (воспроизводятся `patch-manifest.ps1 -ApktoolComparison`):

```powershell
robocopy yandex-music-apk\decompiled\apktool work\manifest-patch\apktool-src /E ...
# правка apktool-src\AndroidManifest.xml: + <intent-filter><action android:name="com.vivo.musicwidgetmix.support.service"/></intent-filter>
java -Xmx6g -jar tools\apktool.jar b work\manifest-patch\apktool-src -o out\base-apktool.apk -f
zipalign -P 16 -f 4 out\base-apktool.apk build\apktool\base-apktool-aligned.apk
apksigner sign ... --out build\apktool\base-apktool-signed.apk build\apktool\base-apktool-aligned.apk
```

Результаты:

- Сборка прошла без ошибок и без warning'ов в логе (`Smaling smali* → classes*.dex`, `Building resources with aapt2...`, `Built apk into ...`), **но** предупреждения декодера об unresolved refs проявились в результате:
  - `aapt2 dump xmltree` показал у `meta-data` `android:resource=@null` (в оригинале `@0x7f0805aa`);
  - у `provider` атрибут `authorities` потерял ссылочный тип (`@0x7f140d85` → строка `"com.yandex.passport.sync.ru.yandex.music"`);
  - в manifest добавлен `android:isSplitRequired="true"` (в оригинале отсутствует).
- Ресурсная таблица уменьшилась на 19 084 Б; 157 исходных ресурсных файлов отсутствуют в сборке (в основном `res/layout/*group*` и 4 `res/xml/widget_*`), ещё 182 файла переехали в другие каталоги (например, `res/drawable-xxxhdpi-v4/x.png` → `res/drawable-xxxhdpi/x.png`). Для приложения с обфускацией и динамическими ссылками это потенциальные runtime-поломки.
- Dex'ы раздулись: `classes.dex` 8 310 360 → 9 905 936; `classes2.dex` 9 434 016 → 11 489 864; `classes3.dex` 10 964 932 → 13 437 256; `classes4.dex` 10 229 864 → 12 113 080; `classes5.dex` 7 985 304 → 8 873 512; `classes6.dex` 3 226 780 → 3 700 116; `classes7.dex` 260 232 → 301 484.
- Raw-вывод apktool не выровнен: `zipalign -c -P 16 -v 4` показывает `classes.dex (BAD - 3)`, `classes2.dex (BAD - 1)` и т.д. После `zipalign` и подписи `apksigner verify` и `zipalign -c` проходят (signed 67 212 910 Б).

Итог: apktool-путь **рабочий только как демонстрация**, для доставки не годится — слишком много побочных изменений в APK при добавлении одной строки в манифест.

### 3.3. Путь B — проверки готового APK

Все проверки выполняются автоматически в `patch-manifest.ps1`; логи в `work\manifest-patch\logs\`.

| Проверка | Команда | Результат |
|---|---|---|
| Структура AXML | `AxmlManifestPatcher verify out\base-island.apk ...` | OK: 1 корневой элемент, теги сбалансированы, 609 строк, 1386 чанков; intent-filters сервиса: `[androidx.media3.session.MediaLibraryService, android.media.browse.MediaBrowserService, com.vivo.musicwidgetmix.support.service]`; `exported=true`, `foregroundServiceType=mediaPlayback` |
| AXML парсером Android | `aapt2 dump xmltree out\base-island.apk --file AndroidManifest.xml` | exit 0; action присутствует (2 текстовых вхождения: значение и Raw); нормализованный diff с оригиналом (без номеров строк) — ровно +3 строки: `E: intent-filter`, `E: action`, `A: android:name="com.vivo.musicwidgetmix.support.service"`, удалённых/изменённых строк нет |
| Badging | `aapt2 dump badging` оригинал vs патч | 0 отличий |
| Имя пакета | `aapt2 dump packagename` | `ru.yandex.music` |
| Ресурсная таблица | `aapt2 dump resources` оригинал vs патч | 0 отличий (29 933 строки) — `resources.arsc` и все ресурсы нетронуты |
| Подпись (minSdk 32) | `apksigner verify --verbose --print-certs` | Verifies; v3=true; signer SHA-256 `5313e5f6…754f0`; SourceStamp=false (ожидаемо) |
| Подпись (все схемы) | `apksigner verify --verbose --min-sdk-version 21` | Verifies; **v1=true, v2=true, v3=true** (предупреждения о непокрытых `META-INF/*` — штатные для JAR-подписи, на Android 12+ не используются) |
| Выравнивание | `zipalign -c -P 16 -v 4` | Verification succesful |
| Целостность записей | сравнение SHA-256 содержимого всех записей с оригиналом | изменена только `AndroidManifest.xml`; 3273 записи идентичны; `stamp-cert-sha256` удалён; добавлены 3 записи v1-подписи |

Фрагмент `aapt2 dump xmltree` готового APK:

```
E: service (line=752)
  A: http://schemas.android.com/apk/res/android:name(0x01010003)="com.yandex.music.shared.media.session.session.Media3LibraryService" (Raw: "...")
  A: http://schemas.android.com/apk/res/android:enabled(0x0101000e)=true
  A: http://schemas.android.com/apk/res/android:exported(0x01010010)=true
  A: http://schemas.android.com/apk/res/android:foregroundServiceType(0x01010599)=0x00000002
    E: intent-filter (line=758)
        E: action (line=759)
          A: ...:name(0x01010003)="androidx.media3.session.MediaLibraryService" (Raw: "...")
    E: intent-filter (line=761)
        E: action (line=764)
          A: ...:name(0x01010003)="android.media.browse.MediaBrowserService" (Raw: "...")
    E: intent-filter (line=752)
        E: action (line=752)
          A: ...:name(0x01010003)="com.vivo.musicwidgetmix.support.service" (Raw: "com.vivo.musicwidgetmix.support.service")
```

### 3.4. Хеши и размеры

| Файл | Размер, Б | SHA-256 |
|---|---:|---|
| `yandex-music-apk\base.apk` (оригинал) | 57 586 223 | `0e7f2389d199e8fb7e8500c1ee4f8b85f5afcd09c94dd42e055d44ce996294f9` |
| `work\manifest-patch\out\base-island.apk` | 57 860 791 | `55af83db207a2443bb37bf46c5dce8c3e965ad307d7c56c357a0488da7c67551` |
| `work\manifest-patch\out\splits-resigned\split_config.arm64_v8a.apk` | 2 343 607 | `5c51ed56776d1df86066e7d12389e9da1a846c22f2c6744c605ec910e289d3ec` |
| `work\manifest-patch\out\splits-resigned\split_config.ru.apk` | 230 287 | `625e511e103c89d7b978d50deda59509b0102ccefb0e51a3c7939702271c5af0` |
| `work\manifest-patch\out\splits-resigned\split_config.xxxhdpi.apk` | 3 008 637 | `4f9dc112110260f37afecf998b49eb3f9f8061ed90d74ff4b81f01e458679575` |
| `split_config.arm64_v8a.apk` (оригинал) | 2 339 375 | `1d9e99f82a6bb00ede6c8713fc3bcd1e052ec4d755e7b07a231cea7ca25d4bcf` |
| `split_config.ru.apk` (оригинал) | 226 055 | `41bbbe96fccfed34148cf2a4266090c20ec51afd2218876d5cd7fcf5275568bf` |
| `split_config.xxxhdpi.apk` (оригинал) | 2 979 829 | `02850d085b5557440e6102b9a1738d6671f931090335462a25213158cd38e664` |

## 4. Воспроизводимый скрипт

```powershell
cd 'D:\projects\Project test\work\manifest-patch'
powershell -NoProfile -ExecutionPolicy Bypass -File .\patch-manifest.ps1 -ResignSplits
```

- Пересобирает `out\base-island.apk` из `yandex-music-apk\base.apk` побайтово детерминированно (повторный запуск дал тот же SHA-256 `55af83db…`), переподписывает split'ы в `out\splits-resigned\`.
- `-ApktoolComparison` дополнительно воспроизводит путь A в `build\apktool\base-apktool-comparison-*.apk` (~4–5 мин, 67 МБ; проверено, exit 0, сборка 235 с, результат совпал с ручным прогоном: raw 66 944 177 Б, signed 67 212 910 Б); на итоговый `out\base-island.apk` не влияет.
- Keystore `keystore\island-patch.p12` (PKCS12, RSA-3072, alias `island-patch`, pass `islandpatch`, срок 10 000 дней, `CN=Yandex Music Island Patch`) создаётся автоматически при первом запуске; пароль — локальный dev, не для публикации. Потеря/замена keystore означает, что установленное приложение нельзя обновить без переустановки.
- Подробности параметров — в `work\manifest-patch\README.md`.

## 5. Split-конфиги, подпись и установка

### 5.1. Что с оригинальными split'ами

- Оригинальные `base.apk` и все три `split_config.*.apk` подписаны одним сертификатом Яндекса: `CN=OOO Yandex, OU=Mobile Development, O=OOO Yandex, L=Moscow, ST=Moscow, C=RU`, DSA-1024, SHA-256 `aca405ded8b25cb2e8c6da69425d2b4307d087c1276fc06ad5942731ccc51dba`, схема v3 (+ SourceStamp в base).
- Оригинальные split'ы **нельзя** установить вместе с `base-island.apk`: подписант base (`5313e5f6…`) ≠ подписант оригинальных split'ов (`aca405de…`), а PackageManager при установке split-пакета требует совпадения сертификатов base и всех split'ов (иначе `INSTALL_FAILED_INVALID_APK` / `INSTALL_FAILED_UPDATE_INCOMPATIBLE`). Ключ Яндекса недоступен, поэтому «подписать тем же ключом» невозможно.
- **Содержимое split-конфигов обновлять не нужно:** versionCode/versionName/package совпадают, ресурсная таблица и ID base не менялись (в отличие от apktool-пути), split'ы не зависят от manifest action. Достаточно переподписать их тем же dev-ключом — копии лежат в `out\splits-resigned\`. Изменения в них: +3 записи `META-INF` (v1), −`stamp-cert-sha256`; badging идентичен оригиналу; `apksigner verify`, совпадение SHA-256 сертификата с base и `zipalign -c -P 16 4` проходят.
- Base требует `requiredSplitTypes="base__abi,base__density"` и содержит `meta-data com.android.vending.splits.required=true`, поэтому обязательны `split_config.arm64_v8a.apk` (ABI) и `split_config.xxxhdpi.apk` (плотность); `split_config.ru.apk` (локаль) — опционально, но рекомендуется.

### 5.2. Установка

```powershell
# ВНИМАНИЕ: удаляет данные официального приложения (вход, загрузки, настройки)
adb uninstall ru.yandex.music
adb install-multiple `
  "D:\projects\Project test\work\manifest-patch\out\base-island.apk" `
  "D:\projects\Project test\work\manifest-patch\out\splits-resigned\split_config.arm64_v8a.apk" `
  "D:\projects\Project test\work\manifest-patch\out\splits-resigned\split_config.ru.apk" `
  "D:\projects\Project test\work\manifest-patch\out\splits-resigned\split_config.xxxhdpi.apk"
```

- Чистая установка (после uninstall) либо установка на устройство без установленной Yandex Music должна пройти: единый подписант, versionCode совпадает, `requiredSplitTypes` покрыты, `zipalign`/`apksigner` чисты. Фактическая установка на устройство не выполнялась (см. ниже).
- Установка **поверх** текущей официальной версии невозможна (разные сертификаты). Альтернатива без потери данных — обход проверки подписи на root-устройстве (Core Patch / подобные решения), но это отдельная инфраструктура и вне рамок данного скрипта.
- На устройстве V2425A (Android 17, SDK 37) в момент проверки `adb devices` показывал `10CF3U10MZ00224 device` и установленный оригинальный `ru.yandex.music` из `/data/app/~~5nvu1v_wlG0LbkVxkAXGUw==/ru.yandex.music-FmoyVH8mwX4vKsrkYm3Wjg==/` (4 APK). Реальная установка не производилась, чтобы не затрагивать данные; после появления возможности проверить:

```powershell
adb shell dumpsys package ru.yandex.music | Select-String -Pattern 'Media3LibraryService' -Context 0,14
adb shell dumpsys package ru.yandex.music | Select-String -Pattern 'com.vivo.musicwidgetmix.support.service'
adb shell dumpsys media_session | Select-String -Pattern 'yandex' -Context 0,5
```

В `dumpsys package` у `Media3LibraryService` должен появиться action `com.vivo.musicwidgetmix.support.service` (в отдельном intent-filter), рядом — оба исходных action.

## 6. Риски и ограничения

1. **Переустановка и потеря данных.** Подпись Яндекса невоспроизводима; установка требует удаления официального приложения → пропадают локальные данные (аккаунт/токены, скачанная музыка, кэш, настройки, плейлисты в локальном хранилище). После переустановки потребуется вход в аккаунт Яндекса. Откат — удалить патченное и поставить оригинал из APK/магазина (снова с потерей данных).
2. **Целостность и проверки Яндекса.** Подпись и source stamp Яндекса утрачены (`stamp-cert-sha256` удалён, SourceStamp=false). Приложение/сервисы Яндекса могут проверять подпись APK или Play Integrity; возможны отказы в авторизации, ограничения функций или бан аккаунта (теоретически). Гарантий нет — проверять на тестовом аккаунте.
3. **Обновления.** Автообновления из RuStore/Google Play перестанут устанавливаться (другая подпись и тот же versionCode). Каждое обновление Yandex Music требует пересборки патча на новом `base.apk` и переустановки (с потерей данных, если нет signature bypass). Обфускация имён в `Media3LibraryService` и структура манифеста могут измениться — скрипт упадёт с понятной ошибкой, если целевой сервис/строки не найдены (это лучше, чем молча испортить APK).
4. **Недостаточность одного action для островка vivo.** По `analysis/vivo-protocol-spec.md` (строки 416–432, 520–543) `com.vivo.musicwidgetmix` применяет несколько гейтов whitelist'а (`s4.m0`, `utils.d`, `MusicWidgetMixService.n0`), и `ru.yandex.music` в официальные списки не входит. Manifest action — необходимое, но, вероятно, не достаточное условие: на стоковой прошивке всё равно нужен допуск пакета (IslandFix с `ALLOW_ALL`/`TARGET_PKGS`, OriTweaks «More island music player apps», свой LSPosed-модуль или официальная заявка) и перезапуск `com.vivo.musicwidgetmix`. Кроме того, по заметкам сам action может переводить приложение на «кооперативный» контроллер vivo с дополнительными требованиями (`support_event=4095L` в `MediaMetadata.extras`, LRC-ключи `vivomusicmix.extra.*`, рейтинг/лайк, layout) — данный патч их не реализует; на конкретной прошивке надо проверить, не ухудшился ли generic-путь (логи `com.vivo.musicwidgetmix`, `dumpsys media_session`).
5. **Dev-ключ.** `keystore\island-patch.p12` и пароль лежат в рабочей папке; ключ не является секретом Яндекса, но при его утечке/потере невозможны обновления установленного патча без переустановки. Для личного использования допустимо; для распространения — хранить ключ отдельно и не публиковать пароль.
6. **Юридические/ToS-аспекты** модификации клиента и обхода whitelist'а — на усмотрение пользователя; патч не обходит технические защиты Яндекса и не меняет серверные запросы.

## 7. Рекомендации

1. Использовать `work\manifest-patch\out\base-island.apk` + `out\splits-resigned\*.apk` (не оригинальные split'ы). Для проверки на устройстве — сделать бэкап данных Yandex Music (или тестовый аккаунт), удалить официальную версию и установить комплект из 4 APK.
2. Первым делом проверить `dumpsys package` (наличие action) и `dumpsys media_session`; затем — поведение карточки vivo с уже настроенным допуском пакета (IslandFix/OriTweaks) и логи `com.vivo.musicwidgetmix`. Если action переводит на кооперативный путь и карточка ломается — дальнейшие шаги (support_event, lrc, рейтинг) описаны в `analysis/vivo-protocol-spec.md`; манифест для этого уже готов.
3. Для обновлений: сохранить `keystore\island-patch.p12`; при выходе новой версии получить новый `base.apk` + split'ы, при необходимости поправить `ServiceClass`/`ActionName` (параметры скрипта) и повторить `patch-manifest.ps1 -ResignSplits`.
4. Если цель — сохранить официальную подпись, обновления и данные, рассмотреть альтернативу без переподписи: LSPosed-модуль, инжектящий action/подменяющий список пакетов в `com.vivo.musicwidgetmix` (в духе IslandFix/OriTweaks), — но это уже не manifest-патч APK.
5. Путь apktool не использовать для поставки; при необходимости сравнения запускать `-ApktoolComparison` (результаты в `build\apktool\`).

## 8. Артефакты

- `work\manifest-patch\patch-manifest.ps1` — воспроизводимый скрипт (путь B; опции `-ResignSplits`, `-ApktoolComparison`).
- `work\manifest-patch\AxmlManifestPatcher.java` — бинарный патчер AXML/zip + встроенный верификатор (`patch` / `verify` / `dump`).
- `work\manifest-patch\out\base-island.apk` — готовый подписанный base APK.
- `work\manifest-patch\out\splits-resigned\*.apk` — переподписанные split'ы (тот же dev-ключ).
- `work\manifest-patch\README.md` — инструкция.
- `work\manifest-patch\logs\` — логи всех проверок (`summary.txt`, `final-apksigner-verify*.txt`, `final-aapt2-xmltree.txt`, `javapatcher-verify.log`, `final-zipalign-check.log`, `aapt2-badging-*.txt`, `apktool-*` и др.).
- `analysis\manifest-patch.md` — этот отчёт.
