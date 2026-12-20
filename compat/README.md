# direct-mod / compat — совместимость переименования `ru.yandex.music` → `com.kugou.android`

Зона: только эта папка. Исходники и чужие папки (`yandex-music-apk`, `work/direct-mod/pack`, ...) только читаются.

Главный документ: **[REPORT.md](REPORT.md)** — риски, доказательства (в т.ч. живой logcat и опыты на устройстве), что и где патчить.
Машиночитаемый список изменений: [rename-plan.json](rename-plan.json).

## Самое важное (TL;DR)

1. **`resources.arsc` обязателен** (без него приложение падает или процессы выходят):
   - строку `passport_sync_adapter_content_authority` → `com.yandex.passport.sync.com.kugou.android`
     (иначе `PassportRuntime: Invalid value in passport_sync_adapter_content_authority` → `System.exit(0)`
     в main и `:passport` процессах — `defpackage/v49.java:116,153`);
   - `ResTable_package.name` → `com.kugou.android` в **base**, **split_config.ru**, **split_config.xxxhdpi**
     (иначе `getIdentifier(name, type, getPackageName())` возвращает 0 → краш
     `YandexMetricaPush.init` «Metrica Push SDK is not activated correctly», а также Coil/AppMetrica/Firebase/ConstraintLayout/DivKit).
2. **Проверка подписи Passport SDK** (`PassportRuntime: Internal error, application signature mismatch` → `y91` → kill + `System.exit(0)`)
   уже обойдена в `pack` (early-return в `smali/b03.smali`, метод `k`). Альтернатива/бэкап — `tools/dex-sigcheck-patch.mjs` (2 байта в `classes.dex`).
3. **Схема `<pkg>.passport`**: Passport SDK строит redirect как `getPackageName() + ".passport"`, поэтому при новом package
   нужны scheme `com.kugou.android.passport` в манифесте (или dex-патч SDK обратно на `ru.yandex.music.passport`). См. REPORT §3.
4. **Не трогать** `plus://ru.yandex.music/sbp/redirect` (host `ru.yandex.music` в общем string-pool с `package`!),
   имена классов, action'ы, `ru.yandex.music.action.*`.

## Готовые артефакты

| Путь | Что это |
|---|---|
| `out\ref\base.apk`, `split_config.*.apk` | Эталонная сборка **только compat-правок** (без helper/browse dex-патчей), подписана тем же ключом `pack\keystore\direct.jks` (SHA-256 `7b0d433b…`), что и `pack\out` — ставится поверх `com.kugou.android` без uninstall. Включает: manifest (package, 11 authorities, удалены foreign `<permission>`, vivo action, scheme/path/labels), arsc base+сплиты, dex-байпас проверки подписи Passport. |
| `out\stage\base\resources.arsc` | Патченый `resources.arsc` базы (raw) — класть в `work\direct-mod\stage\base\resources.arsc` для `pack\build-pack.ps1`. |
| `out\stage\splits\split_config.ru.resources.arsc`, `split_config.xxxhdpi.resources.arsc` | Патченые arsc для сплитов (raw) — подложить в `resources.arsc` соответствующих split-APK при сборке (в `pack\build-pack.ps1` сейчас split-стадии нет; см. REPORT §5). |
| `build-ref.ps1` | Воспроизводимая сборка `out\ref` из оригиналов (`powershell -NoProfile -ExecutionPolicy Bypass -File .\build-ref.ps1`), детерминирована (SHA-256 совпадают при повторном запуске). |

SHA-256 `out\ref`:

```
f5fa1c232b798c35d32843c20f4fbb2ca533c64eb74137b781fc32b9c690180e  base.apk
8117983bead5537b98c2186326ac79c262d3154b2ae0ef3ff8163bcab8f32069  split_config.arm64_v8a.apk
4ea6a90612d791ab80a78eb5287f55a52678f3b601c3f1e768c62da110d55a91  split_config.ru.apk
469b31dd035063752858f97fee246280e11cad2955305803c4003126a899e831  split_config.xxxhdpi.apk
```

## Инструменты (`tools\`, Node 18+, без зависимостей)

| Команда | Назначение |
|---|---|
| `node tools\dump-axml-strings.mjs <apk> [regex]` | Дамп string pool манифеста и кто какое значение использует. |
| `node tools\axml-replace.mjs dump <apk> "old=>new"...` | Проверка, что строки уникальны и используются только разрешёнными атрибутами. |
| `node tools\axml-replace.mjs patch <in.apk> <out.apk> --replace "old=>new"...` | Замена значений в string pool манифеста на месте (без изменения индексов). |
| `node tools\arsc-tool.mjs dump <apk\|arsc> [фильтр]` | Дамп global string pool и `ResTable_package` из `resources.arsc`. |
| `node tools\arsc-tool.mjs patch <in.apk> <out> [--arsc-out] [--pkg com.kugou.android] [--replace "old=>new"]` | Патч `resources.arsc`: значения global pool + `ResTable_package.name` (in-place 128 UTF-16); `--arsc-out` — raw `.arsc`, иначе APK (меняется только `resources.arsc`, zip-записи копируются байт-в-байт, подпись снимается). |
| `node tools\arsc-tool.mjs verify <apk\|arsc> --pkg ... --expect "old=>new" [--absent s]` | Проверка результата. |
| `node tools\dex-sigcheck-patch.mjs <in.apk\|classes.dex> <out> [--dex-out] [--verify]` | Байпас проверки подписи Passport (`b03.k`): `if-eqz v2` перенаправляется с crash-блока на success-блок (2 байта), пересчёт SHA-1/adler32. Не нужен, если в `classes.dex` уже вставлен early-return в `b03.k` (как в `pack`). |

## Что скопировать в `pack` (минимальная интеграция)

1. `copy out\stage\base\resources.arsc  ..\..\..\stage\base\resources.arsc` (stage-папка `pack` по умолчанию `work\direct-mod\stage\base`).
2. Сплиты: `split_config.ru.apk` и `split_config.xxxhdpi.apk` собирать с заменой `resources.arsc` на `out\stage\splits\*.resources.arsc`
   (или взять готовые `out\ref\split_config.*.apk`, они подписаны тем же ключом).
3. Манифест: добавить в пайплайн 5 in-place замен (scheme, magic-link path, 3 label) — см. `rename-plan.json` → `manifest.inPlaceStringPoolReplacements`
   или просто взять `AndroidManifest.xml`/`base.apk` из `out\ref` (там уже есть и vivo action, и удалённые permission-объявления).
4. `b03.k` в `classes.dex`: в `pack` уже пропатчен (early return). Если будете пересобирать `classes.dex` из smali — не потеряйте вставку в `smali/b03.smali` (или примените `dex-sigcheck-patch.mjs` к готовому dex).

Подробности, таблицы и доказательства — в [REPORT.md](REPORT.md).
