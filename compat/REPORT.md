# Отчёт: совместимость переименования `ru.yandex.music` → `com.kugou.android` и переподписи

**Объект:** Yandex Music 2026.12.2 #177gpr, versionCode 24026621, minSdk 32, targetSdk 36, ABI arm64-v8a.
**Мод:** package `ru.yandex.music` → `com.kugou.android`, подпись dev-ключом (RSA-3072, SHA-256 `7b0d433b…`), без root, + vivo action.
**Дата проверки:** 20.12.2026, устройство vivo V2425A (OriginOS 7 / Android 17, `ro.build.version.sdk=37`).
**Исходники (только чтение):** `yandex-music-apk/decompiled/apktool` (манифест, smali, res), `yandex-music-apk/decompiled/jadx/sources` (Java).
Пути `smali/...` ниже — относительно `yandex-music-apk/decompiled/apktool/`; пути `defpackage/...`, `com/...` — относительно `jadx/sources/`.

---

## 0. TL;DR — что реально ломает запуск и вход

Живой лог установки `com.kugou.android` (первый прогон, 17:23) и лог после обхода проверки подписи (17:30) показали ровно три блокера; два из них лечатся только `resources.arsc`:

| # | Блокер | Доказательство | Лечение | Статус в `pack` |
|---|---|---|---|---|
| 1 | **Passport `releaseRuntimeChecks`: подпись не Яндекса** → `PassportRuntime: Passport initial error: java.lang.IllegalStateException: Internal error, application signature mismatch` → `y91` убивает процесс (`Process.killProcess` + `System.exit(0)`) в main и `:passport` | `defpackage/b03.java:90-190`, `smali/b03.smali:97-1123` (метод `k`), `defpackage/y91.java:70-108`; logcat 17:23:18 | Dex-патч `b03.k`: early-return в начале метода (или `if-eqz v2, :cond_10` → `:goto_7`; бинарный патч `tools/dex-sigcheck-patch.mjs`) | **уже обойдено** (в `stage/dex-build/smali/b03.smali` вставлен `return-object` в начале `k`) |
| 2 | **Passport `validateAndThrow`: `passport_sync_adapter_content_authority` не равна `passport_sync_adapter_prefix + packageName`** → `PassportRuntime: Invalid value in passport_sync_adapter_content_authority` → `System.exit(0)` в main и `:passport` | `defpackage/v49.java:116-118,151-153`, `strings.xml:1325-1326`; logcat 17:23:18 и 17:30:28 | Строка в `resources.arsc`: `com.yandex.passport.sync.ru.yandex.music` → `com.yandex.passport.sync.com.kugou.android` (глобальный string pool, индекс строки/ресурса не меняется) | **не сделано** — `stage/base/resources.arsc` отсутствует (`summary.txt`: `stage resources.arsc: False`). Готовый файл: `out/stage/base/resources.arsc` |
| 3 | **`ResTable_package.name` остаётся `ru.yandex.music`** → все `getIdentifier(name, type, context.getPackageName())` возвращают 0. Немедленный краш: `YandexMetricaPush.init` → `FirebasePushServiceControllerProvider` → `impl/f.java` читает `google_app_id`/`google_api_key` через `CoreUtils.getStringFromResources` → null → `IllegalStateException: Metrica Push SDK is not activated correctly…` (краш main-процесса) | `com/yandex/appmetrica/push/firebase/FirebasePushServiceControllerProvider.java:27-40`, `impl/f.java:36-48`, `CoreUtils.java:40-41,63-67`; crash buffer 17:30:22/27/32; опыты на устройстве (§4) | Переименовать `ResTable_package.name` (128 UTF-16 in-place) в `resources.arsc` **base + split_config.ru + split_config.xxxhdpi** → `com.kugou.android`. Готовые файлы: `out/stage/base/resources.arsc`, `out/stage/splits/*.resources.arsc` | **не сделано**; в `pack` нет и stage для split-`resources.arsc` |
| 4 | **Схема OAuth `ru.yandex.music.passport`**: Passport SDK строит redirect-scheme как `getPackageName() + ".passport"` (т.е. `com.kugou.android.passport`), а манифест слушает `ru.yandex.music.passport` → возврат из браузерных/социальных OAuth-потоков не находит Activity | `SocialBrowserActivity.java:150,177`, `common/browser/d.java:60-66`, `bouncer/.../p1.java:63-72`, `social/c.java:3042`, `social/esia/w.java:380`, `sloth/age/v.java:73` | Переименовать scheme в манифесте (4 фильтра) в `com.kugou.android.passport` (сделано в `out/ref`), проверить приём `retpath` сервером; **QR-логин от схемы не зависит**; план Б — dex-патч SDK обратно на `ru.yandex.music.passport` (§3.3) | в `pack` scheme оставлена старой (несовместимо с SDK) |
| 5 | Дублирование `<permission>`: `com.yandex.permission.READ_CREDENTIALS` уже объявлена `ru.yandex.yandexmaps` → `INSTALL_FAILED_DUPLICATE_PERMISSION` | AOSP `InstallPackageHelper.java:1800-1830`; `dumpsys package ru.yandex.yandexmaps` (declared permissions: `com.yandex.permission.READ_CREDENTIALS`, sourcePackage=ru.yandex.yandexmaps); первая установка в `pack` реально упала на этом (README pack, §5) | Удалить оба `<permission>`-объявления (строки 109 и 119 манифеста), `uses-permission` оставить | **уже сделано** (`removeForeignPermissionDeclarations`) |

Эталонная сборка только compat-правок (п. 1–5 + vivo action, подписана тем же ключом `pack\keystore\direct.jks`, ставится поверх без uninstall): **`out/ref/{base,split_config.*}.apk`** (см. `README.md`).

---

## 1. Манифест и компоненты

### 1.1. Все места в `AndroidManifest.xml`, где `ru.yandex.music` / `com.yandex.music` — не имя класса

Строки — по `AndroidManifest.xml` apktool-декомпиляции. «Pool» — индекс строки в string pool (608 строк, UTF-16, `flags=0`).

| Строка | Что | Значение | Решение | Приоритет |
|---:|---|---|---|---|
| 2 | `manifest@package` | `ru.yandex.music` | → `com.kugou.android`. **Внимание:** это pool-строка `str[499]`, общая с `data@host` строки 709 (`plus://ru.yandex.music/sbp/redirect`). Менять только атрибут `package` (добавить новую строку в конец pool и перевести `package` на неё), значение `str[499]` не трогать | must |
| 109–110 | `<permission android:name="com.yandex.music.RELAY_PERMISSION" android:protectionLevel="signature"/>` + `<uses-permission>` | pool `str[338]`, используется дважды | **Удалить `<permission>`**; `<uses-permission>` оставить. Иначе конфликт с оригиналом Music при совместной установке (одинаковое имя, разные подписи → `INSTALL_FAILED_DUPLICATE_PERMISSION`). Побочный эффект: `sendBroadcast(..., "com.yandex.music.RELAY_PERMISSION")` в `smali/be1.smali:480,489` (`defpackage/be1.java:71`) не дойдёт ни до кого (исключения нет, permission просто не определён) | should |
| 117 | `<uses-permission android:name="com.yandex.permission.READ_CREDENTIALS"/>` | pool `str[429]` (общая с объявлением на 119) | Оставить (запрос чужого/неизвестного permission безопасен, не выдаётся) | keep |
| 118 | `<uses-permission android:name="com.yandex.permission.AM_COMMUNICATION"/>` | — | Оставить: Passport-валидатор (`v.d()`, `v.java:133-156`) **фатально** требует наличие в `requestedPermissions`, и фатально запрещает объявлять его как `<permission>` | keep |
| 119 | `<permission android:name="com.yandex.permission.READ_CREDENTIALS" … protectionLevel="signature"/>` | pool `str[429]` | **Удалить объявление** — на телефоне уже есть владелец `ru.yandex.yandexmaps` (см. §1.6). Если менять pool-значение `str[429]` целиком, изменения затронут и `uses-permission` (тоже допустимо: объявим и запросим своё `com.kugou.android.permission.READ_CREDENTIALS`, но зачем) | must |
| 349 | `provider@authorities` `androidx.startup.InitializationProvider` | `ru.yandex.music.androidx-startup` (`str[505]`) | → `com.kugou.android.androidx-startup` (для уникальности/консистентности; код authority не использует, см. §1.8) | should |
| 350 | `meta-data@name` `ru.yandex.music.data.sql.YMContentProvider` | это **имя класса** (`androidx.startup` initializer) | Не менять | keep |
| 388 | `provider@authorities` `com.google.firebase.provider.FirebaseInitProvider` | `ru.yandex.music.firebaseinitprovider` (`str[535]`) | → `com.kugou.android.firebaseinitprovider` | should |
| 406 | `service` `RelayService` `exported=true` | — | Не менять (внутри свой allowlist по SHA-256 сертификата, §3.4) | keep |
| 410 | `provider@authorities` `SharedFileProvider` | `ru.yandex.music.musicfileprovider` (`str[549]`) | → `com.kugou.android.musicfileprovider` — **обязательно**: код `defpackage/kcp.java:371` (`smali/kcp.smali:1956`) строит `context.getPackageName() + ".musicfileprovider"` | must |
| 440, 446, 572, 696 | `<data android:scheme="ru.yandex.music.passport"/>` (hosts `social`, `n2b_auth`, `esia`, `ebs-biometry`) | pool `str[554]`, 4 использования | → `com.kugou.android.passport` (см. §1.4 и §3.3) | should (см. §3.3) |
| 603 | `provider@authorities` `InternalProvider` | `com.yandex.passport.internal.provider.ru.yandex.music` (`str[377]`) | → `…internal.provider.com.kugou.android` — **обязательно**: `com/yandex/passport/internal/util/p.java:10` строит `content://com.yandex.passport.internal.provider.<getPackageName()>`; вызывается из `impl/y.java:92`, `impl/q0.java:50`, `push/v0.java:46`, `startup/HostProcessInitializer.java:49` | must |
| 604 | `provider@authorities` `AuthSdkProvider` | `com.yandex.passport.authsdk.provider.ru.yandex.music` (`str[364]`) | → `…authsdk.provider.com.kugou.android` (в коде не строится, для консистентности/уникальности) | should |
| 621 | `provider@authorities="@string/passport_sync_adapter_content_authority"` | ссылка на ресурс | Меняется через `resources.arsc` (строка → `com.yandex.passport.sync.com.kugou.android`), сам атрибут не трогать | must (через arsc) |
| 645 | `provider@authorities` `SsoContentProvider` | `com.yandex.passport.internal.sso.ru.yandex.music` (`str[389]`) | → `…internal.sso.com.kugou.android` (свой код строит `…sso.<remote pkg>` для чужих пакетов, `internal/sso/j.java:35`; authority нужна для внешних вызывающих и уникальности) | should |
| 666 | `YxAuthActivity` filter: `host="yx23cabbbdc6cd418abb4b39c32c41195d.oauth.yandex.ru"`, `path="/magic-link/ru.yandex.music/finish"` | path `str[83]` | host не трогать. path → `/magic-link/com.kugou.android/finish` (Passport-валидатор `internal/v.java:227-236` ожидает `<getPackageName()>/finish`; в release ошибка не фатальна, см. §1.4) | recommended |
| 709 | `host="ru.yandex.music"`, `path="/sbp/redirect"`, `scheme="plus"` | `str[499]` (общая с `package`) | **Не менять** — SBP redirect URI, зарегистрированный на стороне Yandex Pay | keep |
| 712 | `provider@authorities` `SlothFileProvider` | `ru.yandex.music.passport.sloth.fileprovider` (`str[555]`) | → `com.kugou.android.passport.sloth.fileprovider` — **обязательно**: `com/yandex/passport/sloth/ui/l.java:67` (`smali_classes4/…/l.smali:291`) строит `getPackageName() + ".passport.sloth.fileprovider"` | must |
| 723 | `provider@authorities` `AppInitializeProvider` | `ru.yandex.music.AppInitializer` (`str[500]`) | → `com.kugou.android.AppInitializer` (код authority не использует, `AppInitializeProvider.java` — пустой ContentProvider) | should |
| 747 | `provider@authorities` `PreloadInfoContentProvider` | `ru.yandex.music.appmetrica.preloadinfo.retail` (`str[506]`) | → `com.kugou.android.appmetrica.preloadinfo.retail` — **обязательно**: `io/appmetrica/analytics/internal/PreloadInfoContentProvider.java:94` строит `pkg + ".appmetrica.preloadinfo.retail"` | must |
| 748 | `provider@authorities` `LumenImageFileProvider` | `ru.yandex.music.PlusLumenImageFileProvider` (`str[501]`) | → `com.kugou.android.PlusLumenImageFileProvider` — **обязательно**: `defpackage/ehl.java:623,670` (`smali_classes2/ehl.smali:5384`) | must |
| 751 | `provider@authorities` `PlusSdkFileProvider` | `ru.yandex.music.PlusSdkFileProvider` (`str[502]`) | → `com.kugou.android.PlusSdkFileProvider` — **обязательно**: `defpackage/soy.java:74`, `defpackage/dx9.java:569` (`smali_classes2/soy.smali:824`, `smali_classes4/yw9.smali:550`) | must |
| 379 | action `ru.yandex.music.action.ymp.SILENT_PUSH_RECEIVE` | action namespace | Не менять (внутренний контракт push-приёмника) | keep |
| 603/604/645 | `android:label="Accounts: ru.yandex.music"`, `"LoginSDK: ru.yandex.music"`, `"SSO: ru.yandex.music"` | `str[120,122,123]` | Косметика (видно в системных «Аккаунтах»); можно заменить на `com.kugou.android` (уникальные строки, безопасно) | cosmetic |
| 631, 635 | `sspPrefix="com.yandex."` / `"ru.yandex."` у `PackageRemovedReceiver` | — | Не менять | keep |
| — | все `android:name`, `targetActivity`, `appComponentFactory`, `android:process="@string/passport_process_name"` | — | Не менять (классы; process `:passport` относительный и станет `com.kugou.android:passport`) | keep |

Других вхождений `ru.yandex.music`/`com.yandex.music` как package/authority/permission/scheme/host/path в манифесте нет (проверено `tools/dump-axml-strings.mjs` по всему pool).

### 1.2. `package` и общий pool-стринг с `plus://`

`apktool`-дамп манифеста (`tools/dump-axml-strings.mjs`):

```
str[499] = "ru.yandex.music"   used by (2): manifest@package | data@host
str[554] = "ru.yandex.music.passport" used by (4): data@scheme
str[338] = "com.yandex.music.RELAY_PERMISSION" used by (2): permission@name | uses-permission@name
str[429] = "com.yandex.permission.READ_CREDENTIALS" used by (2): uses-permission@name | permission@name
```

`ru.yandex.music` в pool одно на два атрибута. Если слепо заменить значение pool → сломается `plus://ru.yandex.music/sbp/redirect` (и наоборот, если не заменить — `package` останется старым). Поэтому `package` переводится на новую строку (индекс 608+), как это делает `DirectModTool.renamePackage`.

### 1.3. `res/values/strings.xml` и строки с `ru.yandex.music` / authority

| Строка strings.xml | Значение | Где используется | Действие |
|---|---|---|---|
| 1109 `passport_account_type` | `com.yandex.passport` | `YMApplication` (`u.b`), `res/xml/authenticator.xml`, `res/xml/passport_sync_adapter.xml`; Passport-валидатор (`v.i`, `v.java:203-216`; `b03.java:125-131`) | **не менять** (должно начинаться с `com.yandex.passport`; при этом `v.i` выходит сразу, т.к. `u.b == "com.yandex.passport"`) |
| 1286 `passport_process_name` | `:passport` | манифест (`android:process`), Passport (`impl/y.java:86`, `impl/q0.java:44`), валидатор `v.e()` сравнивает `serviceInfo.processName` с `packageName + ":passport"` | **не менять** (относительное имя) |
| 1325 `passport_sync_adapter_content_authority` | `com.yandex.passport.sync.ru.yandex.music` | `SyncProvider@authorities` (манифест:621), `res/xml/passport_sync_adapter.xml`, `di/module/t.java:58`, **фатальная проверка** `v49.java:116` | **обязательно** → `com.yandex.passport.sync.com.kugou.android` (через `resources.arsc`, см. §4) |
| 1326 `passport_sync_adapter_prefix` | `com.yandex.passport.sync.` | `v49.java:116` | не менять |
| 1156 `passport_enter_by_qr` | `Log in by QR code` | Passport SDK UI | не менять (подтверждает наличие QR-логина) |
| 1159 `passport_error_auth_sdk_developer_error` | `Application signature or packageName mismatch` | `internal/ui/authsdk/i.java:201` — ошибка LoginSDK для *сторонних* приложений, вызывающих `com.yandex.passport.AuthSdk` (alias `enabled=false` в манифесте:555) | не наш сценарий |
| 791/802/803/1509 `gcm_defaultSenderId` / `google_api_key` / `google_app_id` / `project_id` | Firebase-строки | `com/yandex/appmetrica/push/firebase/impl/f.java:36-48` через `CoreUtils.getIdentifierForType(..., context.getPackageName())` | не менять, но **из-за них падает приложение**, пока `ResTable_package.name == ru.yandex.music` (§4) |
| 174–176 `app_name_full`, `app_name_new`, `app_name_short` | `Yandex Music` | `application@label`, activity labels | по желанию (бренд); на работу не влияет |
| 284 `bottom_player_scrolling_view_behavior` | `ru.yandex.music.player.BottomPlayerScrollingViewBehavior` | `layout_behavior` в layout XML | **не менять** (имя класса) |

`res/xml/*`: `passport_sync_adapter.xml` (ссылка на проблемную строку), `authenticator.xml` (`@string/passport_account_type`), `network_security_config.xml` (домены), `music_file_paths.xml`, `passport_sloth_file_paths.xml`, `plus_*_paths.xml`, `splits0.xml`, `locales_config.xml`, `appsflyer_*`, `android_auto_allowed_callers.xml` (пакеты внешних приложений, в т.ч. `com.yandex.music.sdk.demo` — не наш package), `xml-v31/widget_*_info.xml` (`android:configure="ru.yandex.music.widget.WidgetSettingsScreenActivity"` — имя класса). Package-зависимых путей/authority в `res/xml/*`, кроме `@string/passport_sync_adapter_content_authority`, нет.

### 1.4. AndroidX Startup, FirebaseInitProvider, AppInitializeProvider

- `androidx.startup.InitializationProvider` (authority `ru.yandex.music.androidx-startup`): `InitializationProvider`/`AppInitializer` находят провайдер по `ComponentName(context, InitializationProvider.class)` и читают `meta-data`; сам `android:authorities` в коде не используется. В smali `androidx-startup` встречается один раз — в текстовой документации (`smali/wo.smali:151`). Переименование authority безопасно.
- `FirebaseInitProvider`: `attachInfo` (`com/google/firebase/provider/FirebaseInitProvider.java:22-29`) ругается только если authority ровно `"com.google.firebase.firebaseinitprovider"`; наше значение `com.kugou.android.firebaseinitprovider` нормально.
- `AppInitializeProvider` (`ru/kinopoisk/appinitializer/AppInitializeProvider.java`) — пустой ContentProvider, authority нигде не читается.

### 1.5. Конфликт с установленным оригиналом / возврат оригинала

- Пакеты разные (`ru.yandex.music` и `com.kugou.android`) — формально могут стоять одновременно. Но:
  - **permissions**: если оставить объявления `com.yandex.permission.READ_CREDENTIALS` / `com.yandex.music.RELAY_PERMISSION`, то при установленном оригинале (или `ru.yandex.yandexmaps`) — `INSTALL_FAILED_DUPLICATE_PERMISSION` (проверено: `ru.yandex.yandexmaps` уже владеет `READ_CREDENTIALS`, первая установка мода на этом упала). После удаления объявлений конфликта нет; `uses-permission` остаются безвредными.
  - **authorities**: после переименования всех 11 authority конфликтов с оригиналом нет. Если оригинал вернуть при *не* переименованных authority (например, оставить `firebaseinitprovider`/`androidx-startup`/`…sso.ru.yandex.music`) — возможны конфликты ContentProvider (поведение зависит от версии Android: обычно побеждает последний установленный/система может выдать `INSTALL_FAILED_CONFLICTING_PROVIDER` для системных/занятых authority). Все 11 переименованы — вопрос снят.
  - **AccountType `com.yandex.passport`**: одинаковый у обоих (из `passport_account_type`), `authenticator.xml` + `AuthenticationService` с action `android.accounts.AccountAuthenticator`. При двух установленных приложениях система может выбрать любого регистратора account type; наш `AccountsChangedReceiver`/`SyncAdapter` работают в своём процессе. На работу мода в одиночку не влияет.
  - **deeplinks**: `yandexmusic://`, `https://music.yandex.ru/...` (autoVerify для нового пакета не пройдёт — assetlinks привязаны к `ru.yandex.music` и подписи Яндекса), `ru.yandex.music.passport://` (если оставить старую схему — конфликт с оригиналом; если переименовать — конфликта нет, но см. §3.3) → система может спросить выбор приложения или открыть оригинал.
  - **shared data**: `allowBackup=false`, данные лежат в `/data/data/<pkg>/`; SharedPreferences/БД оригинала недоступны без root. Вход в клоне — только заново (QR/логин).

### 1.6. Почему нельзя оставлять объявления permission (AOSP + живое устройство)

AOSP `services/core/java/com/android/server/pm/InstallPackageHelper.java` (android16-release, строки ~1800–1830):

```java
final Permission bp = mPm.mPermissionManager.getPermissionTEMP(perm.getName());
if (bp != null) {
    final String sourcePackageName = bp.getPackageName();
    if (!doesSignatureMatchForPermissions(sourcePackageName, parsedPackage, scanFlags)) {
        if (!sourcePackageName.equals("android")) {
            throw new PrepareFailure(INSTALL_FAILED_DUPLICATE_PERMISSION,
                "Package " + parsedPackage.getPackageName() + " attempting to redeclare permission "
                + perm.getName() + " already owned by " + sourcePackageName)
```

На устройстве: `adb shell dumpsys package ru.yandex.yandexmaps` →

```
Permission [com.yandex.permission.READ_CREDENTIALS] (…):
  sourcePackage=ru.yandex.yandexmaps
  uid=10378 … prot=signature
declared permissions:
  com.yandex.permission.READ_CREDENTIALS: prot=signature
```

`ru.yandex.yandexmaps` и `ru.yandex.taxi` установлены на тестовом телефоне. Удаление обоих `<permission>`-объявлений — правильное решение; Passport-валидатор `v.d()` (`v.java:133-156`) проверяет только: `AM_COMMUNICATION` **не** объявлен как permission, `AM_COMMUNICATION` есть в `requestedPermissions`, плюс `ACCESS_NETWORK_STATE`, `INTERNET`, `USE_CREDENTIALS`, `MANAGE_ACCOUNTS`, `AUTHENTICATE_ACCOUNTS`. Всё это сохранено.

---

## 2. Код (smali/dex)

Полный перечень строковых констант с `ru.yandex.music` / `com.yandex.music` вне дескрипторов классов: **50 строк в smali** (включая 4 сообщения `null cannot be cast…` / `No enum constant…`) + `const-string` с префиксами (`"ru.yandex.music…"`, `"com.yandex.music…"` — 84 строки, из них большинство — analytics-теги Compose/Media3 metadata).

### 2.1. Значимые находки (патчить / не патчить)

| Файл:строка (smali) | Строка | Где используется (jadx) | Рекомендация |
|---|---|---|---|
| `smali/b03.smali:926-930,1034` (`b03.java:90-190`, метод `k`) | `"Internal error, application signature mismatch"` | `releaseRuntimeChecks` Passport SDK: сверяет SHA-256 сертификата своего APK с эталонными (`entities/i.java`), при несовпадении `Log.e("PassportRuntime", "Passport initial error: …")` + `Handler.post(new y91(ctx, 2))` → `Process.killProcess` + `System.exit(0)` | **ПАТЧИТЬ (must)**: early-return в начале `b03.k` (сделано в `pack`) или `if-eqz v2, :cond_10` → `:goto_7` (мой `out/ref`, `tools/dex-sigcheck-patch.mjs`). Доказано логом 17:23 |
| `smali/v49.smali:177,207,231` (`v49.java:116-118`) | `"Invalid value in passport_sync_adapter_content_authority"` | фоновая проверка Passport при старте: `getString(passport_sync_adapter_prefix) + packageName != getString(passport_sync_adapter_content_authority)` → fatal → `System.exit(0)` | **ПАТЧИТЬ через `resources.arsc`** (не dex): строка `passport_sync_adapter_content_authority` |
| `smali/kcp.smali:1956` | `".musicfileprovider"` | `defpackage/kcp.java:371`: `dwf.b(context, context.getPackageName() + ".musicfileprovider")` (FileProvider для шаринга/загрузок) | authority переименован в манифесте — код сам подставит новый package. **Не патчить** |
| `smali_classes4/com/yandex/passport/sloth/ui/l.smali:291` | `".passport.sloth.fileprovider"` | `sloth/ui/l.java:67`: `getPackageName() + ".passport.sloth.fileprovider"` | authority переименован — ок |
| `smali/io/appmetrica/analytics/internal/PreloadInfoContentProvider.smali:626` | `".appmetrica.preloadinfo.retail"` | `PreloadInfoContentProvider.java:94`: `pkg + ".appmetrica.preloadinfo.retail"` | authority переименован — ок |
| `smali_classes2/ehl.smali:5384` | `".PlusLumenImageFileProvider"` | `defpackage/ehl.java:623,670`: `getPackageName() + ".PlusLumenImageFileProvider"` | authority переименован — ок |
| `smali_classes2/soy.smali:824`, `smali_classes4/yw9.smali:550` | `".PlusSdkFileProvider"` / `"%s.PlusSdkFileProvider"` | `defpackage/soy.java:74`, `defpackage/dx9.java:569` | authority переименован — ок |
| `smali/com/yandex/passport/internal/util/p.smali:43` | `"com.yandex.passport.internal.provider."` | `p.java:10` + `context.getPackageName()` → `content://…provider.com.kugou.android` | authority `InternalProvider` переименован — ок |
| `smali/com/yandex/passport/internal/sso/j.smali:85` | `"content://com.yandex.passport.internal.sso."` | `sso/j.java:35` + remote package (для чужих приложений; свой SsoContentProvider по новому authority `…sso.com.kugou.android`) | authority переименован — ок |
| `smali/com/yandex/passport/internal/di/module/t.smali:138` | `R.string.passport_sync_adapter_content_authority` | `di/module/t.java:58` → `core/sync/b` | починится вместе с arsc-строкой |
| `smali_classes5/gr0.smali:51` | `"android.resource://ru.yandex.music/drawable/"` | `defpackage/gr0.java:15-17`: `Uri.parse("android.resource://ru.yandex.music/drawable/" + getResourceEntryName(i))` — заглушки обложек для Android Auto/CarPlay | **опционально**: заменить литерал на `context.getPackageName()` (dex-патч) или оставить; Coil-загрузчик (`kh2.java:102`) после переименования arsc резолвит по `context.getPackageName()` и URI работает; чужие загрузчики, использующие authority URI, пакет `ru.yandex.music` не найдут |
| `smali_classes4/qjn.smali:1684` | `"/storage/emulated/0/Android/data/ru.yandex.music/files/"` | `defpackage/qjn.java:299`: fallback-путь в миграции кэша, если `yc90.p(context)` не вернул локации; рядом (строка 304) уже используется `context.getPackageName()` | **опционально** (на свежей установке миграция пустая) |
| `smali_classes4/com/yandex/passport/internal/social/VkNativeSocialAuthActivity.smali:374` | `"ru.yandex.music"` (ключ map → VK app id) | `VkNativeSocialAuthActivity.java:108`: `c.get(getPackageName())` → после rename `null` | опционально: VK-нативный вход не найдёт app id; на Яндекс ID/QR не влияет |
| `smali/be1.smali:480,489` | `"ru.yandex.music.APP_READY"`, `"com.yandex.music.RELAY_PERMISSION"` | `defpackage/be1.java:71`: `sendBroadcast(new Intent("ru.yandex.music.APP_READY"), "com.yandex.music.RELAY_PERMISSION")` | не патчить: после удаления `<permission>` broadcast никому не доставится (внешняя relay-интеграция), исключения не будет |
| `smali/mpm.smali:392` | `"ru.yandex.music.action."` | `defpackage/mpm.java:53`: action'ы кнопок медиа-уведомления (`ru.yandex.music.action.PLAY/PAUSE/…`) | не патчить (внутренние action'ы PendingIntent'ов) |
| `smali/ru50.smali:3373` | `"ru.yandex.music/"` | `defpackage/ru50.java:311`: User-Agent Media3 `"ru.yandex.music/" + version + " (Linux;Android …)"` | не патчить (косметика/аналитика) |
| `smali/s4n.smali:280` | `"ru.yandex.music:WakeLockHelper"` | `defpackage/s4n.java:84`: тег WakeLock | не патчить |
| `smali_classes6/n1l.smali:325,703,1899`; `smali_classes6/wea.smali:415`; `smali_classes4/q280.smali:1704` | `"ru.yandex.music"` | конфиг Yandex Video SDK (`AndroidPlayer`, `InternalVideoManifestApiConfig`, preload manager `c.p`, `tha.h`) — app id для видео-статистики | не патчить |
| `smali_classes4/si30.smali:536` | OTel attribute `app.id = ru.yandex.music` | телеметрия | не патчить |
| `smali/com/yandex/messenger/websdk/api/MessengerParams.smali:85`, `smali_classes4/xan.smali:263` | `ru.yandex.music_release` | serviceId для Yandex Messenger WebSDK (support chat) | не патчить (серверный идентификатор) |
| `smali_classes6/jwi.smali:322`, `smali/w8i.smali:81`, `smali/mi30.smali:150`, `smali_classes6/yb8.smali:686` | `from='ru.yandex.music'`, `applicationName=ru.yandex.music`, `appId=ru.yandex.music` | логи/телеметрия/инициализация | не патчить |
| `smali_classes6/zn60.smali:86,95,104`, `smali/qqm.smali:500,529,562`, `smali/no.smali:1558,1694`, `smali_classes4/we5.smali:55` | `ru.yandex.music.VPN_CHALLENGE_*` | ключи/extra'ы VPN-челленджа Passport | не патчить |
| `nnp.smali:48,80,112`, `y0y.smali:11`, `jdc.smali:2629`, `DownloadService.smali:259`, `UploadCoverService.smali:495`, `LocalPushReceiver.smali:487`, `EmergencyService.smali:185`, `pn2/gkv/hc30/rc30` | `ru.yandex.music.notifications.*` | id каналов уведомлений (`player`, `cache`, `other`, `berizaryad`) | не патчить (каналы создаются в своём пакете заново) |
| `RelayService.smali:86`, `oux.smali:92` | `ru.yandex.music.relay.service.action.RESIDENCY` | внутренний action relay | не патчить |
| прочие `const-string` `com.yandex.music.*` (`media.metadata.*`, compose-теги `com.yandex.music.core.ui.compose.*` и т.п.) | — | ключи метаданных Media3 / теги трекинга Compose | не патчить |

### 2.2. Прочие строки, которые проверили и не трогаем

`ru.yandex.music.player.BottomPlayerScrollingViewBehavior` (в `strings.xml`), `android:name` классов, `ru.yandex.music.data.sql.YMContentProvider`, `ru.yandex.music.action.ymp.SILENT_PUSH_RECEIVE` — это имена классов/внутренние контракты.

---

## 3. Вход/аккаунт (Passport/OAuth)

### 3.1. Как устроен вход

- `YMApplication` (`smali/ru/yandex/music/YMApplication.smali:1256-1376, 1731-1748`; jadx `ru/yandex/music/YMApplication.java:310-360`) инициализирует **полный Yandex Passport SDK** (не отдельный OAuth): `DaggerPassportProcessGlobalComponent`, `PassportMethodBinderService`, `InternalProvider`, `AuthSdkProvider`, `SsoContentProvider`, `LoginRouterActivity` и т.д.
- Конфигурация (/credentials) задаётся в `defpackage/lc1.java:321-325` (вызов из `YMApplication`):
  - prod: `Credentials("2hrlSIPH5MiBX5Pshy3X/wed7sKNfnqKDxODrg5sCwCS3/fqduwjuCuK2zM2exyV", "3RrkStaQtJ/aD8Drh3jfptIgi3KCK2AlQRBrM+JbBns1sQnVHnTkIDEwE521IN4f")` → после расшифровки (`com/yandex/passport/internal/util/b.java:52-72`, AES-256-CFB, ключ из `"yandex account manager"`): **client_id `23cabbbdc6cd418abb4b39c32c41195d`**, **client_secret `53bc75238f0c4d08a118e51fe9203300`**;
  - test: `ikrkENSS…`/`20q+H4Oc…` → client_id `bcb9571156964957b1b6485fe923407a`, secret `3c86b978908f4c45b7fe6c3469b0d403`.
  - Секреты зашиты в APK (обфусцированы AES), **не зависят от packageName и подписи APK**.
- Флоу входа (все внутри SDK/приложения):
  - **QR-логин** (`passport_enter_by_qr`, строки 1156; performers `getQrLink`/`authByQrLink` в `DaggerPassportProcessGlobalComponent`): приложение получает QR-ссылку и опрашивает трек по `client_id/secret`; подтверждение — со стороны уже залогиненного Yandex-приложения/сайта. **Не использует redirect scheme/packageName/подпись устройства.**
  - **Web/social OAuth** (`SocialBrowserActivity`): `usecase/ui/w0.java:54-78` строит `https://oauth.yandex.ru/authorize?...&redirect_uri=https://yx23cabbbdc6cd418abb4b39c32c41195d.oauth.yandex.ru/auth/finish?...`; для соц-провайдеров/возврата передаётся `retpath = <getPackageName()>.passport://social/` (`common/browser/d.java:60-69`, `bouncer/model/middleware/p1.java:63-72`), который проверяется в `SocialBrowserActivity.java:150,177`: `data.getScheme().equals(getPackageName() + ".passport")`.
  - **ESIA / age confirm / sloth**: схемы `…passport://esia` (`social/c.java:3042`, `social/esia/w.java:380`), `sloth/age/v.java:73` — тоже `getPackageName() + ".passport"`.
  - **Magic-link** (email/QR-push): `YxAuthActivity` ловит `https://yx23cabbbdc6cd418abb4b39c32c41195d.oauth.yandex.ru/magic-link/<getPackageName()>/finish` (`v.java:223-236`); app-link alias'ы `YandexQr`, `QrWithoutQr*` ловят `https://passport.yandex.ru/am/pssp/browser/account` и `/am/push/qrsecure` с `autoVerify=true`.
  - **AuthSDK для сторонних приложений** (`com.yandex.passport.AuthSdk` alias `enabled=false`) — не наш сценарий.

### 3.2. Что зависит от packageName/подписи

| Механизм | Где | Влияние переименования/переподписи |
|---|---|---|
| Redirect scheme `<pkg>.passport` | манифест:440,446,572,696; `SocialBrowserActivity.java:150,177`; `common/browser/d.java:62`; `p1.java:65-68`; `social/c.java:3042`; `social/esia/w.java:380`; `sloth/age/v.java:73` | Схема, которую генерирует SDK (`com.kugou.android.passport`), должна быть в манифесте, иначе возврат из браузера не откроет приложение. Но `retpath=com.kugou.android.passport://social/` уходит на `passport.yandex.ru`; примет ли сервер новый retpath для client_id `23cab…` — **проверяется только живым входом** (в списке ошибок Passport есть `retpath.invalid`). |
| Redirect URI `https://yx23cab….oauth.yandex.ru/auth/finish` | `w0.java:66-68`, `network/i.java:58-90` | от packageName не зависит (только client_id) |
| Magic-link path `/magic-link/<pkg>/finish` | манифест:666; `v.java:229-236` | локальный валидатор ожидает новый package (не фатально в release); сервер, скорее всего, шлёт старую ссылку `…/magic-link/ru.yandex.music/finish`; `autoVerify` для нового пакета всё равно не пройдёт (assetlinks у Яндекса на `ru.yandex.music` + подпись Яндекса) → ссылка откроется в браузере |
| Passport providers `…provider.<pkg>`, SSO `<pkg>` | `p.java:10`, `sso/j.java:35`, `sso/g.java:127-131` | authority переименованы — внутренние вызовы работают; SSO-шаринг с другими Yandex-приложениями всё равно не заработает (см. ниже) |
| `releaseRuntimeChecks` (подпись APK) | `b03.java:90-190`; `entities/i.java` | **фатально** для любого не-яндексовского сертификата (кроме debug-сертификатов Яндекса, которых у нас нет) → dex-патч обязателен (уже сделан в `pack`) |
| SSO-доверие между Yandex-приложениями | `entities/i.java` (`c` = SHA-256 сертификата Yandex Music `aca405de…`, `d`/`e` — dev-сертификаты), `sso/d.java`, `sso/g.java`, `authsdk/b.java:42-58` (`passport_trusted_application_fingerprints`), `social/c.java:452-465` (`K()` — SHA-256 вызывающего пакета) | не работает для клона (подпись dev) — но это нужно только для «войти через другое Yandex-приложение без ввода пароля»/LoginSDK; **самостоятельный вход не страдает** |
| `AuthSdk` provider (exported) | манифест:604, 661-668 | сторонние приложения, ищущие `…authsdk.provider.ru.yandex.music`, клон не найдут; не нужно |
| `getResourcePackageName`/ресурсы Passport | `v49` sync authority, `CoreUtils`/`f.java` Firebase-строки | чинится переименованием arsc (§4) |
| `Map` VK app id | `VkNativeSocialAuthActivity.java:108` | VK-нативный вход не найдёт id (опционально) |

### 3.3. Сломается ли вход и что делать

- **QR-логин — основной надёжный путь**: не зависит ни от packageName, ни от scheme/retpath, ни от подписи (только client_id/secret внутри APK + сеть). Проверять вход нужно начинать с него («Войти по QR-коду» на экране Passport).
- **Вход по логину/паролю/Яндекс ID через встроенный WebView** (`LoginRouterActivity`/`WebViewActivity`/`BouncerActivity`): внутри приложения; если поток не уходит во внешний браузер и не использует `<pkg>.passport://`-редирект, может работать и со старой схемой; но при использовании `retpath`/соц-провайдеров см. следующий пункт.
- **Внешний браузер / соц-вход** (`SocialBrowserActivity`): SDK сформирует `retpath=com.kugou.android.passport://social/`.
  - Вариант A (сделано в `out/ref`): в манифесте scheme → `com.kugou.android.passport`. Приложение корректно примет редирект, **если** сервер Passport примет новый retpath для client_id `23cab…`. Если сервер ответит ошибкой (`retpath.invalid`/«неверный retpath») — вариант B.
  - Вариант B (план Б, dex-патч): оставить в манифесте старую scheme `ru.yandex.music.passport` и заменить в SDK вычисление схемы на константу `"ru.yandex.music.passport"` в 6 местах (все — `getPackageName() + ".passport"`):
    1. `SocialBrowserActivity.smali` (2 проверки `data.getScheme()`, `SocialBrowserActivity.java:150,177`);
    2. `com/yandex/passport/common/browser/d.smali` (`common/browser/d.java:60-69`: `b()`; в `intent://…;package=` оставить реальный package);
    3. `com/yandex/passport/internal/ui/bouncer/model/middleware/p1.smali` (`p1.java:63-72`);
    4. `com/yandex/passport/internal/social/c.smali` (`social/c.java:3042`);
    5. `com/yandex/passport/internal/social/esia/w.smali` (`social/esia/w.java:380`);
    6. `com/yandex/passport/internal/ui/sloth/age/v.smali` (`sloth/age/v.java:73`).
    Тогда SDK шлёт зарегистрированный `ru.yandex.music.passport://social/`, манифест его ловит, `SocialBrowserActivity` его принимает. Это безопаснее с точки зрения сервера, но требует правки dex (пока не сделано).
- **Magic-link**: в `out/ref` path переименован под новый package (локальная проверка SDK довольна); реальные письма-ссылки могут вести на старый путь, но и раньше `autoVerify` для них был завязан на подпись Яндекса.
- **Вывод**: после фикса arsc (obligatory) вход **не заблокирован**: QR работает независимо; для web/social нужно проверить вариант A на устройстве и при отказе сервера применить вариант B.

### 3.4. Проверки целостности/подписи (критичность)

| Проверка | Где | Критичность |
|---|---|---|
| Passport `releaseRuntimeChecks` (SHA-256 сертификата APK) | `b03.java:90-190`, `entities/i.java` | **критично для запуска**; обойдено dex-патчем (`b03.k` early return) |
| Passport manifest validator `validateAndThrow` | `v49.java:111-155` | **критично** (sync authority — arsc); остальные фатальные проверки проходят: `installLocation=internalOnly`, `allowBackup=false`, `AM_COMMUNICATION` запрошен и не объявлен, ровно один `AuthenticationService` с process `:passport`, account type `com.yandex.passport`. Non-fatal (только при `debuggable=true` становятся фатальны): magic-link path, наличие компонентов |
| Play Integrity | только внутри AppsFlyer: `smali/com/appsflyer/internal/AFj1nSDK.smali:1009` (`IntegrityManagerFactory.create` в try/catch), `AFi1lSDKE20415$AFa1uSDK` (`OnCompleteListener<IntegrityTokenResponse>`, ошибки логируются) | **не блокирует** запуск/вход; токен для антифрода AppsFlyer просто не получится |
| SafetyNet / Firebase AppCheck | не найдено в dex | — |
| AppMetrica (чтение истории сертификатов) | `io/appmetrica/analytics/impl/b4.smali:160` | информационное (device info), не блокирует |
| GMS `GoogleSignatureVerifier` | `defpackage/emh.java:47-80` (`com.android.vending`/`com.google.android.gms`) | не про наш APK |
| Yandex SDK `b71.g` (SHA-256 allowlist вызывающего UID) | `defpackage/b71.java:379-410`, `ahz.java:15-20`, `RelayService.java:199-215` (хеши `aca405de…` — сертификат Yandex Music и `f96d7ce5…`) | ограничивает **входящие** вызовы `RelayService` из других приложений; на запуск/вход не влияет |
| `b71.c` / `auh.a` (SHA-1 своей подписи) | `b71.java:255-300`, `auh.java:41-95`; вызовы `pf40.java:102`, `nst.java:350` | уходит в SupportInfo чата поддержки; не блокирует |
| Passport SSO/AuthSDK fingerprint-проверки | `sso/d.java`, `sso/g.java`, `authsdk/b.java:42-58`, `social/c.java:452-465` | только SSO/LoginSDK для третьих приложений; не блокирует собственный вход |
| `androidx.credentials` / WebAuthn | `androidx/credentials/...` | не связано с подписью APK |
| `sendBroadcast(..., "com.yandex.music.RELAY_PERMISSION")` | `be1.java:71` | не блокирует |

---

## 4. Split-APK и ресурсы (`resources.arsc`)

### 4.1. Что с `resources.arsc` и R-классами

- В `base.apk`: `resources.arsc` 1 032 716 Б, `packageCount=1`, `ResTable_package`: `id=0x7f`, `name="ru.yandex.music"` (поле `name[128]` — фиксированные 128 UTF-16 символов), глобальный string pool: 4732 строки, **UTF-8** (`flags=0x100`), 1 style.
- В `split_config.ru.apk` (203 792 Б) и `split_config.xxxhdpi.apk` (46 060 Б) — свои `resources.arsc` с тем же `ResTable_package.name="ru.yandex.music"`; `split_config.arm64_v8a.apk` — без arsc.
- **R-классы и ссылки по ID работают всегда**: id ресурсов (`0x7f……`) не содержат имени пакета; `ru.yandex.music.R$*` остаётся валидным, `getString(R.string.…)`, `getDrawable(R.drawable.…)`, инфляция layout'ов, `getResourceName(id)` работают при любом `ResTable_package.name` (проверено на устройстве).
- **`Resources.getIdentifier(name, type, defPackage)`** (AOSP `AssetManager2::GetResourceId`, `libs/androidfw/AssetManager2.cpp:1521-1579` в main / 1296+ в android14):

```cpp
if (package_name.empty()) package_name = fallback_package;
for (const PackageGroup& g : package_groups_)
  for (const ConfiguredPackage& p : g.packages_) {
    if (package_name != package->GetPackageName()) break;   // сравнение с ResTable_package.name
```

`android_util_AssetManager.cpp` (`NativeGetResourceIdentifier`) передаёт `defPackage` как есть. То есть при `ResTable_package.name = ru.yandex.music` и `getPackageName() = com.kugou.android`:

- `getIdentifier("app_name_full", "string", "com.kugou.android")` → **0**;
- `getIdentifier("app_name_full", "string", "ru.yandex.music")` → id;
- `getIdentifier("app_name_full", "string", null)` → 0 (так было и до rename — не регрессия);
- `getIdentifier("com.kugou.android:string/app_name_full", null, null)` — работает только после переименования arsc.

**Опыт на реальном устройстве** (`app_process`, `ApkAssets.loadFromPath` + `Resources`, без установки):

```
оригинальный base.apk:
  app_name_full | pkg=null              => 0x0
  app_name_full | pkg=ru.yandex.music   => 0x7f140275 "Yandex Music"
  app_name_full | pkg=com.kugou.android => 0x0
  google_app_id | pkg=com.kugou.android => 0x0   (и api_key/project_id/gcm_defaultSenderId — 0)
патченый arsc (package name = com.kugou.android):
  app_name_full | pkg=com.kugou.android => 0x7f140275 "Yandex Music"
  google_app_id | pkg=com.kugou.android => 0x7f140749 "1:689895006036:android:736ad4a096eea69e"
  getResourceName(0x7f140275) = "com.kugou.android:string/app_name_full", getResourcePackageName = com.kugou.android
  res.getString(0x7f140d85) = "com.yandex.passport.sync.com.kugou.android"
```

### 4.2. Кто в приложении вызывает `getIdentifier(..., getPackageName())` (почему arsc package name важен)

| Код | Назначение | Последствие при старом имени arsc |
|---|---|---|
| `com/yandex/appmetrica/push/firebase/impl/f.java:36-48` (`CoreUtils.getStringFromResources`, `CoreUtils.java:40-41,63-67`) | `google_api_key`, `google_app_id`, `project_id`, `gcm_defaultSenderId` для Metrica Push | **краш приложения**: `FirebasePushServiceControllerProvider.getPushServiceController` (`…java:27-40`) не находит валидных Firebase-опций → `IllegalStateException: Metrica Push SDK is not activated correctly…` в `YandexMetricaPush.init` (подтверждено crash buffer 17:30) |
| `defpackage/kh2.java:102` (Coil `ResourceUriLoader`) | загрузка `android.resource://…` (в т.ч. URI из `gr0.java:15-17`) | картинки-заглушки не загружаются |
| `com/yandex/metrica/push/common/utils/CoreUtils.java:40-41` + `utils/f.java:74,99-100` | иконки/звуки push по имени ресурса | push-уведомления без кастомных иконок/звуков |
| `defpackage/y77.java:87,106,148,168` (Firebase Messaging) | fallback-иконка/канал уведомлений | дефолтная иконка |
| `defpackage/da7.java:621-637` (callers: Crashlytics `m.java:633-727,1528…`, `se9.java:22`, `u49.java:617`) | чтение строк `com.google.firebase.crashlytics.*` | Crashlytics без build-id/версий |
| `defpackage/ki8.java:155`, `yi8.java:252`, `tv.java:106`, `u3o.java:175` (ConstraintLayout/MotionLayout) | резолв `@id/…` в MotionScene | возможны сбои MotionLayout-экранов |
| `fintechsdk/.../CustomDivImageLoader.java:78` | картинки DivKit по имени | битые картинки в платёжном SDK |
| AppMetrica (`io/appmetrica/...`) | внутренние ресурсы по имени | часть аналитики/функций без ресурсов |

Все эти вызовы начинают работать, если `ResTable_package.name = com.kugou.android` (проверено опытом выше для ключевых строк).

### 4.3. Почему arsc можно и нужно переименовать, и как

- `ResTable_package.name` — фиксированный массив `char16 name[128]` в заголовке package-чанка (смещение +12 от начала чанка). Замена `"ru.yandex.music"` на `"com.kugou.android"` (17 символов) не меняет размеры и offset'ы — патч на месте. Сплиты `split_config.ru`/`xxxhdpi` патчатся так же, иначе package group 0x7f содержит пакеты с разными именами (AOSP-комментарий «All packages in the same group are expected to have the same package name», `GetResourceId` сломается на сплитовых именах).
- В глобальном string pool меняется одно значение: `com.yandex.passport.sync.ru.yandex.music` → `com.yandex.passport.sync.com.kugou.android` (индекс строки/ресурса `0x7f140d85` сохраняется; пул пересобирается: +2 байта данных, размер чанка 210256 → 210260, `stringsStart` и offset'ы пересчитаны, style-чанк сохранён). Второе вхождение `ru.yandex.music` в arsc — `ru.yandex.music.player.BottomPlayerScrollingViewBehavior` — **не трогать** (имя класса).
- Итог: `aapt2 dump resources` идентичен оригиналу, кроме двух строк (`Package name=com.kugou.android id=7f` и значения sync authority). `aapt2 dump badging` — только package name.
- **Что НЕ нужно**: перепаковывать ресурсы через apktool, менять ID/`public.xml`, трогать `res/xml/*` (кроме строки, приходящей из arsc). `R`-классы и `resources.arsc`-ссылки в коде не переименовываются.
- Инструмент: `tools/arsc-tool.mjs`. Эталонные файлы: `out/stage/base/resources.arsc` (1 032 720 Б, SHA-256 `5a5a0d20…`), `out/stage/splits/split_config.ru.resources.arsc` (`84f53bc5…`), `out/stage/splits/split_config.xxxhdpi.resources.arsc` (`fd08c858…`). Оба сплита проверены `aapt2 dump resources` (exit 0).

---

## 5. Практические рекомендации

### 5.1. Минимальный набор для первого запуска (must)

1. **Манифест:** package → `com.kugou.android`, 11 provider authorities (таблица §1.1), удалить `<permission>` `com.yandex.music.RELAY_PERMISSION` и `com.yandex.permission.READ_CREDENTIALS`, добавить vivo action (всё это уже делает `pack`); плюс 5 in-place замен pool-значений: scheme `ru.yandex.music.passport` → `com.kugou.android.passport` (или вариант B §3.3), `/magic-link/...`, 3 label'а (см. `rename-plan.json`).
2. **`resources.arsc` base:** `ResTable_package.name` → `com.kugou.android`; строка `passport_sync_adapter_content_authority` → `com.yandex.passport.sync.com.kugou.android` (`out/stage/base/resources.arsc`).
3. **`resources.arsc` split_config.ru и split_config.xxxhdpi:** `ResTable_package.name` → `com.kugou.android` (`out/stage/splits/…`), манифесты сплитов — package `com.kugou.android` (уже делает `pack`).
4. **`classes.dex`:** байпас `releaseRuntimeChecks` в `b03.k` (в `pack` уже early-return в `stage/dex-build/smali/b03.smali`; не потерять при пересборке; альтернатива — `tools/dex-sigcheck-patch.mjs`).
5. Подпись одним dev-ключом base + все 4 split'а (v1+v2+v3), `zipalign -P 16 4`.

### 5.2. Как встроить в `pack` (минимальные правки)

- Положить `out/stage/base/resources.arsc` в `work/direct-mod/stage/base/resources.arsc` (stage уже поддерживается `build-pack.ps1`; строгая сверка `aapt2 dump resources` при этом пропускается — заменить её своей проверкой: package name `com.kugou.android` + строка sync authority).
- Для сплитов: в `DirectModTool build-split` (или в `build-pack.ps1` после него) подменять запись `resources.arsc` в `split_config.ru.apk` и `split_config.xxxhdpi.apk` на `out/stage/splits/*.resources.arsc` (записи `STORED`). Проще всего — переиспользовать `tools/arsc-tool.mjs patch <split.apk> <out.apk> --pkg com.kugou.android`.
- В `DirectModTool.renamePackage`-ветку (или отдельным шагом `axml-replace.mjs patch`) добавить 5 in-place замен строк пула (scheme, path, labels) — они безопасны: каждая pool-строка уникальна и используется только в нужных атрибутах (`scheme`×4, `path`×1, `label`×1). Либо просто взять `out/ref` как готовый результат.
- Проверки в `pack` обновить: `assertNoLegacyAuthorities` пусть допускает `ru.yandex.music` только в `plus` host и в class-именах; добавить проверку arsc.

### 5.3. Что проверить на устройстве после установки (adb)

```powershell
# 1. чистим лог, запускаем, смотрим
adb logcat -c
adb shell monkey -p com.kugou.android -c android.intent.category.LAUNCHER 1
adb logcat -d | Select-String -Pattern 'PassportRuntime|AndroidRuntime|FATAL EXCEPTION|System.exit called|Invalid resource ID|kugou'
# Ожидаем: НЕТ 'Invalid value in passport_sync_adapter_content_authority',
#          НЕТ 'Passport initial error', НЕТ 'System.exit called, status: 0',
#          НЕТ 'Metrica Push SDK is not activated correctly',
#          НЕТ 'Invalid resource ID 0x00000000'.
# 2. какой экран на переднем плане (ожидается EntryScreenActivity / WizardActivity / MainScreenActivity)
adb shell "dumpsys activity activities | grep -E 'ResumedActivity|topResumedActivity'"
adb shell "dumpsys activity top | grep -E 'ACTIVITY|mResumed' | head -5"
# 3. пакет и компоненты
adb shell "dumpsys package com.kugou.android | grep -E 'versionName|authorities|passport|sharedUser|signatures' "
# 4. процессы (после логина/старта не должно быть циклического респавна :passport)
adb shell "ps -A | grep kugou"
```

Критерии успеха первого этапа:
- main-процесс и `:passport` не завершаются по `System.exit(0)`, нет `FATAL EXCEPTION` в crash-буфере (`adb logcat -d -b crash -t 200`);
- отображается экран входа/онбординга (`EntryScreenActivity`), UI реагирует;
- в логе нет `Invalid resource ID 0x00000000` пачками (единичные могут быть от сторонних SDK — смотреть контекст).

### 5.4. Проверка входа

1. **QR-логин** (ожидаемый основной путь): на экране входа Passport выбрать «Войти по QR-коду» → отсканировать QR из залогиненного Яндекс-приложения/Яндекс ID → убедиться, что токен получен и открылся MainScreen. Если QR-экран не открывается/падает — смотреть logcat (Passport QR performers).
2. **Вход по логину/паролю** (если предлагается): проверить, не уходит ли поток во внешний браузер; при возврате в приложение — см. п.3.
3. **Web/social вход**: если после логина в браузере возврат не происходит:
   - открыть `adb logcat -d | Select-String 'passport|kugou'` — искать редирект на `com.kugou.android.passport://…` или ошибку `retpath`;
   - если сервер отвергает `com.kugou.android.passport://social/` — применить вариант B (§3.3): вернуть scheme в манифесте `ru.yandex.music.passport` и пропатчить 6 мест в dex на константу `ru.yandex.music.passport`.
4. После успешного входа проверить: профиль/подписка грузятся (API-запросы с OAuth-токеном), воспроизведение трека, «Моя волна», загрузки; затем — vivo-карточку (зона helper'а).

### 5.5. Что осталось непроверенным / риски

- Приём сервером Yandex Passport нового `retpath=com.kugou.android.passport://social/` для client_id `23cab…` (проверяется только реальным логином; план Б в §3.3).
- Push-уведомления: Firebase-регистрация для `com.kugou.android` с dev-подписью может не пройти (`google_app_id` теперь читается, но FCM/AppsFlyer/AppMetrica на сервере не знают такой package/подпись) — не блокирует запуск/вход; RuStore/Yandex push требуют регистрации пакета.
- `autoVerify` app-links (`music.yandex.ru`, `passport.yandex.ru`) для нового пакета не пройдёт — ссылки открываются в браузере/через выбор; `yandexmusic://` работает.
- Биллинг Google Play и платежи Plus для нового пакета/подписи — не проверялись (SBP-возврат `plus://ru.yandex.music/sbp/redirect` сохранён).
- Второй этап: если после запуска всплывут ещё `getIdentifier`-зависимые места (маловероятно после переименования arsc) или проверки подписи в нативных библиотеках (`libnative-lib`/STRM DRM) — смотреть logcat; в dex других проверок подписи APK, кроме `b03.k`, не найдено.

---

## Приложение А. Файлы в `compat`

```
compat\
├─ REPORT.md                     этот отчёт
├─ README.md                     краткая инструкция + артефакты
├─ rename-plan.json              машиночитаемый план изменений
├─ build-ref.ps1                 воспроизводимая сборка out\ref (ASCII, PS 5.1+)
├─ out\
│  ├─ ref\{base,split_config.arm64_v8a,split_config.ru,split_config.xxxhdpi}.apk
│  │                             эталон: compat-правки + vivo action, подпись ключом pack (SHA-256 7b0d433b…)
│  ├─ stage\base\resources.arsc  raw arsc базы для stage pack
│  └─ stage\splits\*.resources.arsc   raw arsc сплитов ru/xxxhdpi
├─ tools\
│  ├─ dump-axml-strings.mjs      дамп string pool манифеста + использования
│  ├─ axml-replace.mjs           in-place замена строк пула манифеста
│  ├─ arsc-tool.mjs              dump/patch/verify resources.arsc (string pool + ResTable_package.name)
│  └─ dex-sigcheck-patch.mjs     бинарный патч classes.dex: байпас Passport-проверки подписи (b03.k)
└─ build\                        packtool-classes (снимок DirectModTool pack), ref-work (промежуточные файлы)
```

Контрольные суммы `out\ref` (детерминированы, `build-ref.ps1` даёт те же):

```
f5fa1c232b798c35d32843c20f4fbb2ca533c64eb74137b781fc32b9c690180e  base.apk                 57 860 791
8117983bead5537b98c2186326ac79c262d3154b2ae0ef3ff8163bcab8f32069  split_config.arm64_v8a.apk  2 339 511
4ea6a90612d791ab80a78eb5287f55a52678f3b601c3f1e768c62da110d55a91  split_config.ru.apk       230 287
469b31dd035063752858f97fee246280e11cad2955305803c4003126a899e831  split_config.xxxhdpi.apk  3 008 637
```

## Приложение Б. Ключевые источники

- `AndroidManifest.xml` (apktool): 2, 109–110, 117–119, 349, 388, 410, 440/446/572/696, 603–604, 621, 645, 666, 709, 712, 723, 747–751.
- `res/values/strings.xml`: 791, 802–803, 1109, 1156, 1286, 1325–1326, 1509; `res/xml/passport_sync_adapter.xml`, `res/xml/authenticator.xml`.
- `smali/b03.smali:97-1123`, `smali/v49.smali:177-231`, `defpackage/b03.java:90-190`, `defpackage/v49.java:111-155`, `defpackage/y91.java:70-108`, `defpackage/lc1.java:321-325`, `smali/ru/yandex/music/YMApplication.smali:1256-1376,1731`.
- `com/yandex/passport/internal/entities/i.java`, `internal/util/p.java:10`, `internal/util/b.java:52-72`, `internal/v.java:203-236`, `internal/sso/j.java:35`, `internal/sso/g.java:127-131`, `sloth/ui/l.java:67`, `internal/ui/browser/SocialBrowserActivity.java:150,177`, `common/browser/d.java:60-69`, `internal/ui/bouncer/model/middleware/p1.java:63-72`, `internal/social/c.java:3042,452-465`, `internal/social/esia/w.java:380`, `internal/usecase/ui/w0.java:54-78`, `internal/ui/sloth/age/v.java:73`, `internal/di/module/t.java:58`.
- `defpackage/kcp.java:371`, `defpackage/ehl.java:623,670`, `defpackage/soy.java:74`, `defpackage/dx9.java:569`, `io/appmetrica/analytics/internal/PreloadInfoContentProvider.java:94`, `com/google/firebase/provider/FirebaseInitProvider.java:22-29`, `ru/kinopoisk/appinitializer/AppInitializeProvider.java`.
- `com/yandex/appmetrica/push/firebase/FirebasePushServiceControllerProvider.java:27-40`, `impl/f.java:36-48`, `com/yandex/metrica/push/common/utils/CoreUtils.java:40-41,63-67`, `com/yandex/metrica/push/YandexMetricaPush.java:45-60`.
- `defpackage/kh2.java:102`, `defpackage/da7.java:621-637`, `defpackage/y77.java:87,106,148,168`, `defpackage/ki8.java:155`, `yi8.java:252`, `tv.java:106`, `u3o.java:175`, `defpackage/gr0.java:15-17`, `defpackage/qjn.java:299-312`, `com/yandex/fintechsdk/.../CustomDivImageLoader.java:78`.
- `ru/yandex/music/relay/service/RelayService.java:199-215`, `defpackage/b71.java:255-300,379-410`, `defpackage/ahz.java`, `defpackage/auh.java:41-95`, `defpackage/pf40.java:102`, `defpackage/nst.java:350`, `io/appmetrica/analytics/impl/b4.smali:160`, `defpackage/emh.java:47-80`, `smali/com/appsflyer/internal/AFj1nSDK.smali:1009`.
- AOSP: `services/core/java/com/android/server/pm/InstallPackageHelper.java` (android16-release, ~1800–1830: `INSTALL_FAILED_DUPLICATE_PERMISSION`), `libs/androidfw/AssetManager2.cpp` (`GetResourceId`, main 1521–1579), `core/jni/android_util_AssetManager.cpp` (`NativeGetResourceIdentifier`).
- Логи устройства 20.12.2026: 17:23:18 (`Passport initial error: … application signature mismatch`, `Invalid value in passport_sync_adapter_content_authority`, `System.exit called, status: 0`, `Invalid resource ID 0x00000000`), 17:30:28–32 (`Displayed com.kugou.android/ru.yandex.music.entry.EntryScreenActivity`; `:passport` — `Invalid value in passport_sync_adapter_content_authority` → `System.exit(0)`; crash buffer main-процесса `IllegalStateException: Metrica Push SDK is not activated correctly…` в `FirebasePushServiceControllerProvider.getPushServiceController` → `YandexMetricaPush.init` → `b03.invokeSuspend`).
