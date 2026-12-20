# Third-party notices

This repository's build tooling bundles or invokes the following third-party tools. They are not
part of the mod's own source code and remain under their respective licenses:

- **apktool** (`vendor/apktool.jar`) — Apache License 2.0, https://apktool.org/
- **smali / baksmali** (`vendor/smali/*.jar`) — BSD 3-Clause, https://github.com/google/smali
- **Android SDK Build-Tools** (`aapt2`, `zipalign`, `d8`, `apksigner`) — Apache License 2.0,
  https://developer.android.com/tools
- **Guava / failureaccess / jsr305 / jcommander / antlr / stringtemplate** (smali runtime
  dependencies) — their respective Apache 2.0 / BSD / MIT licenses.

The patched application is built from the official Yandex Music APK downloaded from RuStore by the
user or CI. Yandex Music is a trademark of Yandex LLC; this project is unofficial and not affiliated
with Yandex or vivo.
