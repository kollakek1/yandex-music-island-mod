# Разработка и обновление патчей

## Локальная сборка

```powershell
# 0. Доверяем корневому сертификату RuStore (Russian Trusted Root CA)
$env:NODE_EXTRA_CA_CERTS = "vendor\certs\russian_trusted_root_ca.pem"

# 1. Проверить, что сейчас в RuStore
node patcher/check-rustore.mjs --config config.json --version-file version.json

# 2. Скачать upstream APK
node patcher/check-rustore.mjs --config config.json --version-file version.json `
     --download rustore-upstream.apk --force

# 3. Собрать, подписать и проверить APK
node patcher/build.mjs --input rustore-upstream.apk `
     --output dist/YandexMusic-Island-apple-universal.apk `
     --config config.json
```

`build.mjs` выполняет всю цепочку: `apktool d` → smali-патчи → `smali assemble -a 28` →
`classes8.dex` (javac + d8 + moved smali) → `DirectModTool build-base` → compat AXML/ARSC/подпись
Passport → `zipalign` → `apksigner` → проверки.

### Требования

- Node.js 20+ (проверено на 24).
- JDK 17+ (`java`, `javac` в PATH или `JAVA_HOME`).
- Android SDK: `platforms;android-35` и `build-tools;35.0.0`; путь через `ANDROID_HOME` /
  `ANDROID_SDK_ROOT` (локально на Windows также ищется `%LOCALAPPDATA%\Android\Sdk`).
- `vendor/` (или `tools/`) с `apktool.jar` и jar'ами smali 3.0.8 (лежат в репозитории).

## Что делать, если upstream обновился и автосборка упала

Workflow создаёт issue `autopatch-failure`. Почти всегда причина — изменились имена обфускации
или сигнатуры методов. Порядок действий:

1. Скачать новый APK:
   `node patcher/check-rustore.mjs --config config.json --version-file version.json --download new.apk --force`.
2. Декомпилировать: `java -jar vendor/apktool.jar d -f -o work/decompiled new.apk`.
3. Найти новые классы/методы для хуков:
   - `ixm.<init>(Lhxm;)V` — метаданные/`support_event`;
   - `twm.<init>(...)V` — обёртка `MediaLibrarySession` (проверить `twm.f()` → плеер, `twm.n(Bundle)`);
   - `b14` — место, где собирается заголовок `Authorization` / `OAuth `;
   - `qwm.b/e/c`, `exm.H/J` — колбэки библиотеки;
   - `zwm.e`, `r4a.run`, `rs2.run` — legacy-гейты MediaBrowser (`LIBRARY_GET_*`).
4. Обновить anchor'ы в `patcher/patch-smali.mjs` (и, для справки, в PS-скриптах `browse/`).
5. Проверить, что `IslandBrowse`/`IslandPatch` reflection-имена (`zvm`, `ixm`, `hxm`, `wkk`, `swm`,
   `aki`, `lda`, `a100`, `h7`, `izh`, `v040`, `nwm`, `z0b0`, `awm`, `u8s`, `lnk`/`cwm`) всё ещё
   совпадают; при необходимости поправить константы в `browse/` и `helper/`.
6. Собрать локально, установить на телефон, проверить: карточка/островок, перемотка, лайк,
   лирика, вкладки `Playlist`/`Favorites list`.
7. Обновить `version.json` (или дать workflow сделать это) и запустить
   `workflow_dispatch` с `force=true`.

## Важные грабли

- **`-a 28`**: `smali assemble -a 35` даёт DEX 041 с `header_size=112`; Android 17 требует 120 и
  отказывается устанавливать APK (`Header size is 112 but 120 was expected`).
- **Лимит `method_ids`**: `smali_classes2` и `smali_classes3` уже на 65536 методов; любые новые
  вызовы в них ломают сборку. Поэтому `twm` и `b14` переносятся в `smali_classes8`.
- **`resources.arsc` и `.so`** должны быть STORED (несжатыми) и выровнены; `zipalign -P 16 -f 4`
  обязателен. Наш `arsc-tool`/`DirectModTool` сохраняют STORED-раскладку; не пересобирайте APK
  наивным `ZipArchive`-rewrite.
- **Порядок arsc-замен**: сначала sync authority (`com.yandex.passport.sync.ru.yandex.music` →
  `...com.apple.android.music`), потом accountType (`com.yandex.passport` →
  `com.yandex.passport.wl.apple`), иначе sync authority тоже превратится в `wl.apple`.
- **Подпись**: все релизы должны подписываться одним и тем же `pack/keystore/direct.jks`
  (alias `direct-mod`, pass `directmod`), иначе обновление поверх не установится.
- **`com.apple.android.music`**: не заменять на `com.kugou.android`/`com.hiby.music` — OriginOS
  считает их кооперативными плеерами и островок остаётся пустым.
- **Установка на vivo**: окно `PackageInterceptActivity` может оказаться под плавающей карточкой
  плеера; закройте её (`Home`) и подтвердите установку.
