# direct-mod / pack — упаковщик direct-мода Яндекс Музыки под `com.kugou.android`

Воспроизводимая сборка 4 подписанных APK из оригинальных split-APK Яндекс Музыки
(`2026.12.2 #177gpr`, versionCode `24026621`) под именем пакета `com.kugou.android`
(whitelisted vivo), без root, с action `com.vivo.musicwidgetmix.support.service`
на сервисе `Media3LibraryService` и с поддержкой stage-папки для будущих dex/helper-патчей.

Оригиналы в `yandex-music-apk\` и `work\manifest-patch\` только читаются и не изменяются.
Устройство (adb) скрипт не трогает; `install.ps1` только генерируется и не запускается.

## Быстрый запуск

```powershell
cd 'D:\projects\Project test\work\direct-mod\pack'
powershell -NoProfile -ExecutionPolicy Bypass -File .\build-pack.ps1
```

Результат — в `work\direct-mod\pack\out\`. Запуск детерминирован: два последовательных
прогона с тем же keystore дают побайтово одинаковые APK и `SHA256SUMS.txt`.

Требования: Windows PowerShell 5.1+ (скрипт ASCII-only), JDK 11+ (`java`, `javac`, `keytool`
в `PATH`; проверено на Temurin 25.0.5), Android SDK build-tools 35.0.0
(`aapt2.exe`, `zipalign.exe`, `apksigner.bat`; путь по умолчанию
`C:\Users\kolla\AppData\Local\Android\Sdk\build-tools\35.0.0`).

## Готовый результат (baseline, без stage)

| Файл в `out\` | Размер, Б | SHA-256 |
|---|---:|---|
| `base.apk` | 57 860 791 | `54360ada4962209712f2ce5e5e47f64e0b6866dfed2469d5c648b086cdd6aa20` |
| `split_config.arm64_v8a.apk` | 2 339 511 | `8117983bead5537b98c2186326ac79c262d3154b2ae0ef3ff8163bcab8f32069` |
| `split_config.ru.apk` | 230 287 | `5512062a7ab85d16b319dd7c5cebe339383f3bbd427d1a657b8bd2adefe8ab19` |
| `split_config.xxxhdpi.apk` | 3 008 637 | `04a715203ec4147a40cad0338e8645a43beb5e20f2afb06ca1b134936bdd6d5c` |

Плюс `out\SHA256SUMS.txt` (формат `sha256␠␠имя`, LF, ASCII) и `out\install.ps1`.

Подпись: все 4 APK — один dev-ключ `keystore\direct.jks` (JKS, RSA-3072, alias `direct-mod`,
store/key pass `directmod`, validity 10000 дней), схемы v1 + v2 + v3, v4 off.
SHA-256 сертификата подписанта: `7b0d433b10e35c7291dea0d0f1f346cc70cc84bd41051a49a8a1d29821ac49a3`.

### Universal APK (сборка `..\universal\build-universal.ps1`)

После `build-pack.ps1` можно собрать единый universal APK (APKEditor merge + zipalign + apksigner,
тем же `keystore\direct.jks`); скрипт `..\universal\build-universal.ps1` не изменяется:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File ..\universal\build-universal.ps1
```

Результат: `dist\direct\YandexMusic-Island-kugou-universal.apk` — 35 462 503 Б,
SHA-256 `118ee70937c2d74d2561b0943ed2a079db9d0d3bf9acc769429727bf571345f7`
(+ `dist\direct\UNIVERSAL-INFO.txt`, пересоздаётся скриптом universal). Проверено: package
`com.kugou.android`, versionCode `24026621`, versionName `2026.12.2 #177gpr`, 0 объявленных
`<permission>`, оба `uses-permission` сохранены, action `com.vivo.musicwidgetmix.support.service`
присутствует один раз, 11 переименованных authorities на месте, apksigner v1+v2+v3 (`--min-sdk-version 21`)
и `zipalign -c -P 16 4` — exit 0, подписант тот же `7b0d433b…`.

## Параметры `build-pack.ps1`

| Параметр | По умолчанию | Назначение |
|---|---|---|
| `-BaseApk` | `..\..\..\yandex-music-apk\base.apk` | исходный base APK |
| `-SplitsSourceDir` | `..\..\..\yandex-music-apk` | папка с оригинальными `split_config.*.apk` |
| `-StageDir` | `..\stage\base` (т.е. `work\direct-mod\stage\base`) | stage-папка для base (см. ниже) |
| `-OutDir` | `.\out` | папка результата |
| `-BuildToolsDir` | `C:\Users\kolla\AppData\Local\Android\Sdk\build-tools\35.0.0` | build-tools 35.0.0 |
| `-KeystorePath` | `.\keystore\direct.jks` | keystore; создаётся при первом запуске |
| `-StorePass` / `-KeyAlias` | `directmod` / `direct-mod` | пароль (store = key) и alias |
| `-OldPackage` / `-NewPackage` | `ru.yandex.music` / `com.kugou.android` | переименование пакета |
| `-ServiceClass` | `com.yandex.music.shared.media.session.session.Media3LibraryService` | целевой сервис |
| `-ActionName` | `com.vivo.musicwidgetmix.support.service` | action для vivo |

## Формат stage-папки

`work\direct-mod\stage\base\` (путь можно переопределить `-StageDir`). Папка **не обязательна**:
если её нет или она пуста — собирается baseline без дополнительных записей.

- Каждый обычный файл внутри (рекурсивно) добавляется в `base.apk` как zip-запись; имя записи —
  относительный путь с прямыми слэшами (`classes8.dex`, `classes.dex`, `resources.arsc`, ...).
- Игнорируются: файлы с именем, начинающимся с `.`, и файлы `*.tmp`, `*.log`.
- Запрещены: `AndroidManifest.xml` (его генерирует патчер) и всё под `META-INF/` (там подпись).
- Если запись с таким именем уже есть в `base.apk` — она **заменяется на месте** (порядок записей
  сохраняется). Если нет — **добавляется в конец** в лексикографическом порядке имён.
- Сжатие:
  - `resources.arsc` всегда `STORED` (method 0), затем `zipalign -P 16 4` выравнивает его по 4 Б;
  - новые `classes*.dex` (например `classes8.dex`) — `STORED` (method 0), как остальные dex в оригинальном base;
  - заменяемые записи сохраняют метод оригинала (dex в base — `STORED`);
  - прочие новые записи — `DEFLATED`.
- Таймстампы: у заменяемых/новых stage-записей фиксированные `1980-01-01 00:00:00` (для
  детерминированности), у Manifest — таймстамп оригинальной записи; остальные записи копируются
  байт-в-байт.
- Все остальные записи `base.apk` (не из stage), кроме `AndroidManifest.xml`, копируются
  байт-в-байт (local header + extra + сжатые данные). `apksigner` затем удаляет исходный
  `stamp-cert-sha256` и добавляет 3 записи v1-подписи `META-INF\MANIFEST.MF`,
  `META-INF\DIRECT-M.SF`, `META-INF\DIRECT-M.RSA`.
- Если в stage есть `resources.arsc`, проверка «`aapt2 dump resources` идентичен оригиналу»
  автоматически пропускается (в логе будет отметка); иначе — строгая проверка равенства.

Пример будущего stage для helper-классов:

```
work\direct-mod\stage\base\
├─ classes.dex      (пропатченный оригинальный dex)
├─ classes2.dex ... classes7.dex (по необходимости)
├─ classes8.dex     (новый helper-dex)
└─ resources.arsc   (опционально, например для строки passport_sync_adapter_content_authority)
```

## Что меняется в манифесте

### `base.apk` (`AndroidManifest.xml`)

1. `<manifest package>`: `ru.yandex.music` → `com.kugou.android`.
2. `android:authorities` у 11 `<provider>` (пакетная часть, сгенерированная из `${applicationId}`):

| Провайдер | Было | Стало |
|---|---|---|
| `androidx.startup.InitializationProvider` | `ru.yandex.music.androidx-startup` | `com.kugou.android.androidx-startup` |
| `com.google.firebase.provider.FirebaseInitProvider` | `ru.yandex.music.firebaseinitprovider` | `com.kugou.android.firebaseinitprovider` |
| `com.yandex.music.shared.utils.file.SharedFileProvider` | `ru.yandex.music.musicfileprovider` | `com.kugou.android.musicfileprovider` |
| `com.yandex.passport.internal.provider.InternalProvider` | `com.yandex.passport.internal.provider.ru.yandex.music` | `com.yandex.passport.internal.provider.com.kugou.android` |
| `com.yandex.passport.internal.authsdk.AuthSdkProvider` | `com.yandex.passport.authsdk.provider.ru.yandex.music` | `com.yandex.passport.authsdk.provider.com.kugou.android` |
| `com.yandex.passport.internal.sso.SsoContentProvider` | `com.yandex.passport.internal.sso.ru.yandex.music` | `com.yandex.passport.internal.sso.com.kugou.android` |
| `com.yandex.passport.sloth.ui.SlothFileProvider` | `ru.yandex.music.passport.sloth.fileprovider` | `com.kugou.android.passport.sloth.fileprovider` |
| `ru.kinopoisk.appinitializer.AppInitializeProvider` | `ru.yandex.music.AppInitializer` | `com.kugou.android.AppInitializer` |
| `io.appmetrica.analytics.internal.PreloadInfoContentProvider` | `ru.yandex.music.appmetrica.preloadinfo.retail` | `com.kugou.android.appmetrica.preloadinfo.retail` |
| `com.yandex.plus.lumen.chat.impl.LumenImageFileProvider` | `ru.yandex.music.PlusLumenImageFileProvider` | `com.kugou.android.PlusLumenImageFileProvider` |
| `com.yandex.plus.core.debug.panel.internal.data.PlusSdkFileProvider` | `ru.yandex.music.PlusSdkFileProvider` | `com.kugou.android.PlusSdkFileProvider` |

   `SyncProvider` использует `@string/passport_sync_adapter_content_authority` (ссылка на ресурс) —
   атрибут не трогается, см. риски.

3. Удалены объявления `<permission>` с именами вне нового пакета (правило: удаляются любые
   `<permission>` / `<permission-group>` / `<permission-tree>`, имя которых не равно `com.kugou.android`
   и не начинается с `com.kugou.android.`). В этом манифесте их ровно два, других
   permission-group/tree нет:

   | Удалённое объявление | Почему |
   |---|---|
   | `<permission android:name="com.yandex.music.RELAY_PERMISSION" android:protectionLevel="signature"/>` | чужое/не наше имя `com.yandex.music.*`; после смены package объявление в `com.kugou.android` конфликтует с владельцем/другими приложениями |
   | `<permission android:name="com.yandex.permission.READ_CREDENTIALS" android:icon="…" android:label="…" android:protectionLevel="signature"/>` | `INSTALL_FAILED_DUPLICATE_PERMISSION`: permission уже принадлежит `ru.yandex.yandexmaps` |

   Причина: Android запрещает пакету повторно объявлять permission, которым владеет другой
   установленный пакет (`INSTALL_FAILED_DUPLICATE_PERMISSION`), даже если protectionLevel
   `signature` и подписи разные. Своих permission-объявлений в `com.kugou.android.*` в манифесте
   нет, поэтому после патча объявленных permission — 0. Соответствующие `<uses-permission>`
   (`com.yandex.music.RELAY_PERMISSION`, `com.yandex.permission.READ_CREDENTIALS`) **оставлены
   без изменений**: запрашивать чужое/неизвестное permission безопасно (install не блокируется,
   просто не будет выдан grant); на них завязаны Passport/relay-запросы.

4. В `com.yandex.music.shared.media.session.session.Media3LibraryService` добавлен ровно один
   intent-filter:

```xml
<intent-filter>
    <action android:name="com.vivo.musicwidgetmix.support.service"/>
</intent-filter>
```

   Оригинальные фильтры (`androidx.media3.session.MediaLibraryService`,
   `android.media.browse.MediaBrowserService`) и атрибуты сервиса (`exported=true`,
   `foregroundServiceType=mediaPlayback`) сохранены.

**Не меняется** (это имена классов и внешние контракты, а не package):

- все `android:name` / `targetActivity` / `appComponentFactory` классов `ru.yandex.music.*`,
  `com.yandex.*`, `com.google.*` и т.д.;
- scheme `ru.yandex.music.passport` в OAuth intent-filter'ах; `plus://ru.yandex.music/sbp/redirect`;
  `path="/magic-link/ru.yandex.music/finish"` у `oauth.yandex.ru`;
- action `ru.yandex.music.action.ymp.SILENT_PUSH_RECEIVE`, meta-data name
  `ru.yandex.music.data.sql.YMContentProvider`, `android:sspPrefix="ru.yandex."`;
- `uses-permission` для `com.yandex.music.RELAY_PERMISSION` и `com.yandex.permission.READ_CREDENTIALS`
  (сами объявления `<permission>` удалены, см. выше);
- `@string/passport_process_name` (в ресурсах это `:passport`, относительное имя процесса —
  станет `com.kugou.android:passport` автоматически); `@string/pay_sdk_process_name` (пусто);
- label'ы вида `Accounts: ru.yandex.music` / `LoginSDK: ru.yandex.music` / `SSO: ru.yandex.music`.

### Split-APK (`split_config.arm64_v8a.apk`, `split_config.ru.apk`, `split_config.xxxhdpi.apk`)

В каждом манифесте заменяется только `package="ru.yandex.music"` → `package="com.kugou.android"`.
Остальные записи zip копируются байт-в-байт (затем общие `zipalign` + `apksigner`).

## Как это устроено (AXML + zip)

`DirectModTool.java` (чистый JDK, без библиотек; компилируется в `build\classes`):

- `build-base`: читает `base.apk` как raw zip (central directory/local headers/сжатые данные),
  патчит AXML, пересобирает zip (неизменённые записи — байт-в-байт, только новые offsets в
  central directory), вливает stage, пишет самопроверку.
- `build-split`: то же только для package в манифесте split'а.
- `verify`: переразбор APK и AXML с проверками.

AXML-редактор не пересобирает дерево через apktool и не трогает resource map:

- string pool: оригинальные строки и их смещения сохраняются байт-в-байт, новые строки
  дописываются в конец (для base: 608 → 621 строка: package + 11 authorities + action).
  Поэтому все существующие индексы строк, включая resource map (62 записи), остаются валидными.
- атрибуты `package`/`authorities` меняются точечно: в raw-чанке старт-элемента меняются
  `rawValue` и `typedValue.data` на индекс новой строки; остальные байты чанка не трогаются.
- чужие `<permission>`-объявления удаляются из списка узлов целиком (START + атрибуты + END;
  поддеревья permission-group/tree — аналогично), строки в string pool не удаляются (безопасно,
  индексы стабильны); `uses-permission` не трогаются.
- в сервис перед `</service>` вставляются 4 чанка (`START intent-filter`, `START action`,
  `END action`, `END intent-filter`, line = line сервиса); AXML: 117 852 → 118 912 Б (+1060:
  +1300 Б новых строк и 4 чанков action/filter, −240 Б удалённых элементов `<permission>`
  (2 × START + 2 × END); итого чанков в дереве столько же — 1382).
- повторный запуск на уже пропатченном APK идемпотентен (package уже новый, action уже есть — второй не добавляется).

Standalone-команды инструмента (после `javac`):

```
java -cp build\classes DirectModTool build-base  <in.apk> <out.apk> <oldPkg> <newPkg> <serviceClass> <action> <stageDir|->
java -cp build\classes DirectModTool build-split <in.apk> <out.apk> <oldPkg> <newPkg>
java -cp build\classes DirectModTool verify      <apk> <expectedPkg> [<serviceClass> <action>]
java -cp build\classes DirectModTool dump-authorities <apk>
java -cp build\classes DirectModTool list        <apk> [nameFilter]
```

## Что проверяется при сборке

- `apksigner verify --verbose --print-certs` — exit 0; `--min-sdk-version 21` подтверждает
  v1=true, v2=true, v3=true (v4=false), SHA-256 подписанта одинаков у всех 4 APK.
- `zipalign -c -P 16 4` — exit 0 для всех 4 APK (16 КБ page alignment для `.so`, 4 Б для `resources.arsc`).
- `DirectModTool verify`: для base — package `com.kugou.android`; ровно 1 action
  `com.vivo.musicwidgetmix.support.service` во всём манифесте, в отдельном intent-filter на
  `Media3LibraryService`; исходные action на месте; `exported=true` и
  `foregroundServiceType=mediaPlayback`; ни одна provider authority не осталась со старым
  package-сегментом; ни одно объявление `<permission>`/`<permission-group>`/`<permission-tree>`
  не осталось вне namespace `com.kugou.android`. Для split'ов — package и структура AXML.
- `aapt2 dump badging` base: побайтово совпадает с оригиналом, кроме `name='...'` в первой строке;
  `package: name='com.kugou.android' versionCode='24026621' versionName='2026.12.2 #177gpr'`.
  Split'ы: badging отличается только package name в первой строке.
- `aapt2 dump xmltree`: diff с оригиналом ровно `+15 / −20` строк:
  +3 строки action/intent-filter, изменены package и 11 authorities (12 строк), удалены 8 строк
  двух `<permission>`-блоков (`com.yandex.music.RELAY_PERMISSION` — 3 строки,
  `com.yandex.permission.READ_CREDENTIALS` — 5 строк); `uses-permission` для обоих остались.
  У split'ов diff ровно `+1 / −1` (только package).
- `aapt2 dump permissions`: в оригинале 2 строки `permission:`, в patched base — 0; оба
  `uses-permission` на месте.
- `aapt2 dump resources`: без stage `resources.arsc` идентичен оригиналу (29 933 строки, 0 отличий).
- Сверка содержимого zip: в base все 3273 общих записи (кроме манифеста) идентичны по SHA-256;
  `stamp-cert-sha256` удалён apksigner'ом, добавлены 3 записи v1-подписи; в split'ах идентичны
  5 / 7 / 308 записей соответственно.

Логи — в `logs\` (`summary.txt`, `build-base.log`, `tool-verify-*.log`, `apksigner-*.txt`,
`aapt2-*.txt`, `zipalign-check-*.log`). Промежуточные APK/классы — в `build\` (можно удалять,
пересоздаются; там ~120 МБ).

## Установка (выполняет главный агент, не сборщик)

`out\install.ps1` не запускается сборщиком. Он вызывает `adb install-multiple -r` с 4 APK из
своей папки; если на устройстве уже стоит `com.kugou.android` с другим сертификатом
(`INSTALL_FAILED_UPDATE_INCOMPATIBLE`), один раз делает `adb uninstall com.kugou.android` и
повторяет установку. Флаг `-Fresh` — принудительный uninstall перед установкой (данные
`com.kugou.android` теряются). `ru.yandex.music` скрипт не удаляет и не изменяет.

```powershell
cd 'D:\projects\Project test\work\direct-mod\pack\out'
powershell -NoProfile -ExecutionPolicy Bypass -File .\install.ps1
# или: .\install.ps1 -Serial <serial> -Fresh
```

## Риски и ограничения

1. **OAuth / Passport.** Manifest-only переименование сохраняет внешние контракты:
   scheme `ru.yandex.music.passport`, `plus://ru.yandex.music/sbp/redirect`, путь
   `/magic-link/ru.yandex.music/finish` — это redirect URI / deeplink'и, зарегистрированные на
   стороне Яндекса; при их переименовании OAuth-редирект перестанет открывать приложение.
   Внутренние Passport-провайдеры переименованы, потому что код Passport SDK строит их
   authority из `Context.getPackageName()` (`com.yandex.passport.internal.provider.<pkg>`,
   `com.yandex.passport.internal.sso.<pkg>`) — иначе после смены package они бы не нашлись.
   `com.yandex.passport.authsdk.provider.<pkg>` (exported) переименован для уникальности и
   консистентности; сторонние приложения, ищущие провайдер по authority `...ru.yandex.music`,
   его не увидят (для самостоятельной работы мода это не нужно).
   OAuth-потоки и Passport в dex всё ещё содержат старые строки/ожидания — это зона compat-агента.
2. **Authority `SyncProvider`.** `android:authorities="@string/passport_sync_adapter_content_authority"`
   — ссылка на строковый ресурс `com.yandex.passport.sync.ru.yandex.music` в `resources.arsc`.
   AXML-патч его не меняет: манифест и `res/xml/passport_sync_adapter.xml` читают один и тот же
   ресурс, поэтому внутри приложения всё согласовано. Но если на телефоне **одновременно**
   установлен оригинальный `ru.yandex.music`, возможен `INSTALL_FAILED_CONFLICTING_PROVIDER`
   из-за совпадения authority. Решения: удалить оригинал на время установки либо положить в
   stage пропатченный `resources.arsc` с новой строкой
   `passport_sync_adapter_content_authority` (тогда манифест подхватит её автоматически).
3. **FileProvider'ы и прочие authorities.** `musicfileprovider`, `passport.sloth.fileprovider`,
   `PlusLumenImageFileProvider`, `PlusSdkFileProvider`, `appmetrica.preloadinfo.retail` в коде
   строятся как `getPackageName() + суффикс` — переименование в `com.kugou.android...`
   обязательно и выполнено. `androidx-startup`, `firebaseinitprovider`, `AppInitializer` —
   стандартные `${applicationId}`-authorities, переименованы.
4. **Строки `ru.yandex.music` в dex.** В smali остаются литералы `ru.yandex.music` (39 файлов):
   например `android.resource://ru.yandex.music/drawable/` (нотификации/иконки),
   `/storage/emulated/0/Android/data/ru.yandex.music/files/`, telemetry `appId=ru.yandex.music`,
   id каналов уведомлений `ru.yandex.music.notifications.*`, `ru.yandex.music.action.*`,
   `ru.yandex.music:WakeLockHelper`, имя процесса в логах и т.п. Часть из них — идентификаторы
   (каналы, action'ы), часть может деградировать (resource URI, путь на диске) — это предмет
   dex-патчей compat-агента через `stage\base`.
5. **Удалённые permission-объявления.** `com.yandex.permission.READ_CREDENTIALS` принадлежит
   `ru.yandex.yandexmaps` (на этом и упала первая установка: `INSTALL_FAILED_DUPLICATE_PERMISSION`),
   поэтому объявление удалено; `uses-permission` осталось — нашему приложению это permission
   всё равно не выдадут (подпись не совпадает с Яндекс.Картами), но запрос безопасен.
   `com.yandex.music.RELAY_PERMISSION` удалён по тому же правилу (имя вне `com.kugou.android`).
   Побочный эффект: `smali\be1.smali` шлёт broadcast `ru.yandex.music.APP_READY` с
   receiverPermission `com.yandex.music.RELAY_PERMISSION`; если permission больше никем не объявлен,
   broadcast может быть не доставлен/ограничен (relay-интеграция с другими приложениями Яндекса —
   не основной сценарий; при необходимости compat-агент поправит dex). Если в будущей версии
   APK появятся другие чужие `<permission>`/`<permission-group>`/`<permission-tree>`, правило
   удалит и их; собственные permission в namespace `com.kugou.android.*` сохраняются.
6. **Подпись.** Ключ Яндекса недоступен: подпись dev-ключом, source stamp Яндекса потерян
   (`stamp-cert-sha256` удаляется apksigner'ом). Автообновления из магазинов поверх не встанут,
   возможны проверки целостности/аттестации в приложении и SDK. `keystore\direct.jks` нужно
   сохранять: без него новую сборку нельзя будет установить поверх без потери данных
   `com.kugou.android` (пароль в скрипте, ключ только для локальных тестов).
7. **Дублирование с оригиналом.** Оригинальный `ru.yandex.music` не затрагивается. При
   одновременной установке оба приложения регистрируют одни и те же deeplink'и
   (`yandexmusic://`, `https://music.yandex.ru/...`, `ru.yandex.music.passport://`) и
   AccountType/authenticator из Passport — система может предложить выбор или отдать
   OAuth-редирект оригиналу.
8. **Split-набор.** `base.apk` требует `requiredSplitTypes="base__abi,base__density"`, поэтому
   ставить нужно все 4 APK одним `install-multiple`; подписи base и split'ов совпадают.
   `split_config.ru.apk` — локаль (опционально, но включена в набор).
9. **APK Signature Scheme v4** отключена (`--v4-signing-enabled false`), `.idsig` не создаётся.
   Предупреждения `apksigner` про неподписанные `META-INF/*` (лицензии/`.version` из зависимостей)
   и предупреждения JDK 25 о restricted method — не ошибки, `verify` возвращает 0.

## Файлы

```
work\direct-mod\pack\
├─ build-pack.ps1          основной воспроизводимый сборщик
├─ DirectModTool.java      AXML-редактор + raw-zip сборщик + верификатор (JDK)
├─ README.md
├─ keystore\direct.jks     dev-ключ (JKS, RSA-3072, alias direct-mod, pass directmod)
├─ out\
│  ├─ base.apk
│  ├─ split_config.arm64_v8a.apk
│  ├─ split_config.ru.apk
│  ├─ split_config.xxxhdpi.apk
│  ├─ SHA256SUMS.txt
│  └─ install.ps1
├─ logs\                   логи сборки и проверок, summary.txt
└─ build\                  промежуточные APK/классы (можно удалить)

dist\direct\
├─ YandexMusic-Island-kugou-universal.apk   (собирается ..\universal\build-universal.ps1)
└─ UNIVERSAL-INFO.txt                       (пересоздаётся universal-скриптом)
```
