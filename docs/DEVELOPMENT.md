# Разработка и обновление патчей

## Локальная сборка

```powershell
# 0. Доверяем корневому сертификату RuStore (Russian Trusted Root CA)
$env:NODE_EXTRA_CA_CERTS = "vendor\certs\russian_trusted_root_ca.pem"

# 1. Проверить, что сейчас в RuStore (и сохранить changelog из overallInfo)
node patcher/check-rustore.mjs --config config.json --version-file version.json --whats-new-file rustore-whatsnew.txt

# 2. Скачать upstream APK
node patcher/check-rustore.mjs --config config.json --version-file version.json `
     --download rustore-upstream.apk --whats-new-file rustore-whatsnew.txt --force

# 3. Собрать, подписать и проверить APK для всех вариантов из config.variants
#    (apple — основной; результат по умолчанию: dist/YandexMusic-Island-<tag>-universal.apk)
foreach ($tag in @('apple', 'spotify', 'kuwo', 'luna')) {
  node patcher/build.mjs --input rustore-upstream.apk `
       --config config.json --variant $tag --work "build-work-$tag"
}

# 4. Проверить все APK (размер >= 10 МиБ, SHA-256) и собрать dist/SHA256SUMS.txt + dist/artifacts.json
node scripts/collect-artifacts.mjs --config config.json --dist dist --output dist/artifacts.json
```

Один вариант: `node patcher/build.mjs --input rustore-upstream.apk --config config.json --variant spotify --work build-work-spotify`. Без `--variant` собирается основной вариант `variants[0]` (`apple`). Список вариантов и их пакеты задаются в `config.json` (`variants`: `modPackage`, `tag`, `accountSuffix`, `outputApk`, `title`); кооперативные пакеты из `excludedPackages` (`com.kugou.android`, `com.hiby.music`) запрещены валидацией `patcher/config.mjs`. Контроль сумм: `cd dist && sha256sum -c SHA256SUMS.txt` (bash/Git Bash).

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
   лирика, вкладки `Playlist`/`Favorites list`/`Download list`.
7. Закоммитьте исправления и запустите `workflow_dispatch` с `force=true` — workflow сам
   пересоберёт все варианты, опубликует релиз и обновит `version.json`. Для локальной проверки
   `version.json` обновляется вручную через `scripts/update-version.mjs` с
   `--artifacts-file dist/artifacts.json`.

## Важные грабли

- **`-a 28`**: `smali assemble -a 35` даёт DEX 041 с `header_size=112`; Android 17 требует 120 и
  отказывается устанавливать APK (`Header size is 112 but 120 was expected`).
- **Лимит `method_ids`**: `smali_classes2` и `smali_classes3` уже на 65536 методов; любые новые
  вызовы в них ломают сборку. Поэтому `twm` и `b14` переносятся в `smali_classes8`.
- **`resources.arsc` и `.so`** должны быть STORED (несжатыми) и выровнены; `zipalign -P 16 -f 4`
  обязателен. Наш `arsc-tool`/`DirectModTool` сохраняют STORED-раскладку; не пересобирайте APK
  наивным `ZipArchive`-rewrite.
- **Порядок arsc-замен**: сначала sync authority (`com.yandex.passport.sync.ru.yandex.music` →
  `com.yandex.passport.sync.<modPackage>`), потом accountType (`com.yandex.passport` →
  `com.yandex.passport.wl.<accountSuffix>`; для `apple` — `com.yandex.passport.wl.apple`), иначе
  sync authority тоже превратится в `wl.<accountSuffix>`.
- **Подпись**: все релизы должны подписываться одним и тем же `pack/keystore/direct.jks`
  (alias `direct-mod`, pass `directmod`), иначе обновление поверх не установится.
- **Пакеты и варианты**: `com.kugou.android` и `com.hiby.music` исключены (`excludedPackages` в
  `config.json`) — OriginOS 7 считает их кооперативными плеерами, и островок остаётся пустым.
  Рабочие варианты (`apple` — `com.apple.android.music`, `spotify` — `com.spotify.music`,
  `kuwo` — `cn.kuwo.player`, `luna` — `com.luna.music`) задаются в `config.variants` и
  используют стандартный Media3 + action `com.vivo.musicwidgetmix.support.service`. Чтобы добавить
  новый вариант пакета, пропишите его в `config.variants` (`modPackage`, `tag`, `accountSuffix`,
  `outputApk`, `title`) и при необходимости проверьте на устройстве; `accountSuffix` даёт
  accountType Passport `com.yandex.passport.wl.<accountSuffix>`, а sync authority —
  `com.yandex.passport.sync.<modPackage>`.
- **Установка на vivo**: окно `PackageInterceptActivity` может оказаться под плавающей карточкой
  плеера; закройте её (`Home`) и подтвердите установку. Не ставьте вариант вместе с настоящим
  приложением-донором того же пакета (Apple Music, Spotify, Kuwo Music, Luna Music) — они
  конфликтуют по пакету и подписи; данные конфликтующего приложения могут быть потеряны.
