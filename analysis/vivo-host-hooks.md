# Хуки хоста vivo (com.vivo.musicwidgetmix / SystemUI) и логика островка: списки, плейлисты, опыт ym-plus

> **Назначение.** Аналитическая записка для LSPosed-мода, который добавляет `ru.yandex.music` в OriginOS Island (原子随身听 / атомный плеер vivo) на OriginOS 6 (Android 16) и OriginOS 7 (Android 17). Код не менялся; всё ниже — разбор исходников в `analysis/sources/` и декомпиляции Яндекс Музыки `2026.12.2 #177gpr` (`yandex-music-apk/README.md:3-5`).
>
> **Сокращения путей.** `islandfix/…`, `oritweaks/…`, `vtmusic/…`, `ym-plus/…`, `origin-ghost-player/…`, `origin-isle/…`, `lyrics/…` — относительно `analysis/sources/`. `ya-jadx/…`, `apktool/…`, `jadx/…` и `yandex-music-apk/…` — относительно `analysis/` / `yandex-music-apk/` / `yandex-music-apk/decompiled/`. `vivo-protocol-spec.md` — файл в `analysis/`.
>
> **Терминология ОС.** IslandFix называет прошивку «OriginOS 16.0 / Android 16» (`islandfix/README.md:40`, build `PD2352B_A_16.2.17.0.W10`) — это та же ветка, которую OriTweaks называет **OriginOS 6** (Android 16, VivoMusicWidgetMix `6.2.7.2`). **OriginOS 7** — Android 17 (VivoMusicWidgetMix `17.0.9.1` / `17.0.9.6`, SystemUIPlugin `17.0.8.33`–`17.0.9.51`; `oritweaks/README.md:22`, `vtmusic/README.md:28`).

---

## 1. Whitelist-хуки `com.vivo.musicwidgetmix`

### 1.1 Четыре гейта и цепочка данных

Цепочка из `islandfix/IslandFix.java:22-41` и `islandfix/plan.md:30-59` (проверено на Android 16, build `PD2352B_A_16.2.17.0.W10`):

```
vivo framework AudioFeatures (TrackState:pid=;streamType=;playState=;uid=)
  └─ com.vivo.musicwidgetmix / MainApplication$m.onCallback()
      └─ utils.d.Z(ctx, pkg)                      гейт ②  (белый список, false → приложение отбрасывается)
          └─ MainApplication.g1(pkg, state, …) → MusicWidgetMixService.k1(pkg) → $j.run()
              └─ n0(pkg)                          гейт ③  (true → контроллер НЕ создаётся)
                  └─ controller.d3.a(ctx, type, pkg, cb) → new z2(ctx, pkg, cb)
                      └─ z2.a() → utils.u.c()     (на 17.x — utils.v.d, см. vtmusic)
                          └─ z2.a0() → MediaMetadata → z2.x(259) → utils.p.s()  (на 17.x — utils.s.K)
другая ветка: MainApplication$k.onActiveSessionsChanged → s4.m0.e()   гейт ①
```

| Гейт | Где | Что делает в оригинале | Чем лечится |
|---|---|---|---|
| ① | `s4.m0.e()/d()/b()/c()` (OriginOS 6) | возвращает зашитый список вендорских пакетов; используется в `MainApplication$k.onActiveSessionsChanged` и island-уведомлениях | добавить пакет в возвращаемые списки |
| ② | `com.vivo.musicwidgetmix.utils.d.Z(Context,String)` (+ `W`, `Y`) | `Z`/`W` — белый список (`false` → отбросить), `Y` — чёрный (`true` → отбросить) | `Z`/`W` → `true`, `Y` → `false` |
| ③ | `utils.d.e(Context,String)` + `MusicWidgetMixService.n0(String)` | `e()` — зашитый «supported»-список; для сторонних `false` → `n0()` возвращает `true` → `$j.run()` пропускает создание контроллера. Симптом: «островок есть, управлять можно, но нет обложки/прогресса» | `e()` → `true`, `n0()` → `false` |
| ④ | списки-держатели (`s4.m0` / `x7.v0` / `w6.v0`), `utils.d.e`, `framework_support_list`, `MusicListUtils.s` | выбор источника, отображение в списке «音源管理» и в island-уведомлениях | добавить `ru.yandex.music` в списки отображения (см. 1.2–1.4) |

Важно: **гейт ③ — корень «островок есть, а обложки/прогресса нет»** (`islandfix/plan.md:61`). Гейты ①+② лишь дают островку право видеть сессию, но без ③ контроллер `z2` не создаётся и `MediaMetadata` не читается (`islandfix/plan.md:168-186`).

### 1.2 Сводная таблица всех известных хуков

| # | ОС | Класс · сигнатура | Тип хука | Действие | Источник |
|---|---|---|---|---|---|
| 1 | 6 | `s4.m0.e()`, `.d()`, `.b()`, `.c()` (без параметров, возвращают `List`) | after | вернуть список + `ru.yandex.music` (in-place; если `UnsupportedOperationException` — копия) | `islandfix/IslandFix.java:187-232`, `islandfix/plan.md:56,72` |
| 2 | 6 | `s4.m0` (альтернатива) | after-конструктор | в каждый public non-static zero-arg getter, возвращающий `List` и содержащий якорь, добавить пакет | `oritweaks/IslandMusicHooks.kt:48-64` |
| 3 | 6/7 | `Resources.getStringArray(int)` | after | если `resources.getResourceName(arg) == "com.vivo.musicwidgetmix:array/framework_support_list"` — вернуть массив + пакет | `oritweaks/IslandMusicHooks.kt:29-36` |
| 4 | 6/7 | `com.vivo.musicwidgetmix.utils.d.Z(Context, String)` | after | для целевого пакета `true` | `islandfix/IslandFix.java:243-260` |
| 5 | 6/7 | `utils.d.W(Context, String)` | after | для целевого пакета `true` | `islandfix/IslandFix.java:243-260` |
| 6 | 6/7 | `utils.d.Y(Context, String)` | after | для целевого пакета `false` (обход чёрного списка) | `islandfix/IslandFix.java:262-278` |
| 7 | 6/7 | `utils.d.e(Context, String)` | before (OriTweaks) / after (IslandFix) | для целевого пакета `true` — «версия поддерживается» / карта supported | `islandfix/IslandFix.java:296-316`; `oritweaks/IslandMusicHooks.kt:38-43` |
| 8 | 6/7 | `com.vivo.musicwidgetmix.service.MusicWidgetMixService.n0(String)` | after | для целевого пакета `false` — разрешить создание контроллера | `islandfix/IslandFix.java:318-336` |
| 9 | 7 | `x7.v0.d()`, `x7.v0.e()` (без параметров, `List`) | after | вернуть **копию** списка + пакет; **`x7.v0.b()` не трогать** | `vtmusic/MusicSourceLists.kt:4-17`, `MusicWidgetMixHook.kt:52-71`, `AGENTS.md:15` |
| 10 | 7 | `com.vivo.musicwidgetmix.utils.MusicListUtils.s(…)` (вызов без аргументов) | after | вернуть копию списка + пакет | `vtmusic/MusicSourceLists.kt:6-9`, `MusicWidgetMixHook.kt:60-65` |
| 11 | 7 | `x7.v0` / `w6.v0` конструктор | after | альтернатива OriTweaks: дополнить списки с якорями (с оговоркой про `b`, см. 1.3) | `oritweaks/IslandMusicHooks.kt:20,48-64` |
| 12 | 6/7 | `utils.v.d(Context, String)` (17.0.9.x; на 16.0 — `utils.u.c(Context, String)`) | before/after | выбор основной сессии среди нескольких сессий одного пакета (нужно для QQ Music Lite; для Яндекса — только при нескольких сессиях) | `vtmusic/MusicWidgetMixHook.kt:24,73-106`; `islandfix/IslandFix.java:369-394` |
| 13 | 6/7 | `controller.c3.u()` → `int` (capability-биты) | after | для целевого контроллера `result or mask` (маска `8|64` у VTMUSIC; для Яндекса логично `4095`) | `vtmusic/MusicWidgetMixHook.kt:118-129`, `BridgeProtocol.kt:15-18` |
| 14 | 6/7 | `controller.z2.e0(long)` | after | синхронизировать поле `a` (int) контроллера: `a |= mask` | `vtmusic/MusicWidgetMixHook.kt:131-141,312-318` |
| 15 | 6/7 | `controller.z2.Z(MediaMetadata)` | before/after | подмена/обогащение метаданных, эмиссия событий | `vtmusic/MusicWidgetMixHook.kt:237-269` |
| 16 | 6/7 | `controller.z2.b0()` | before/after | начальная привязка сессии, досылка состояния | `vtmusic/MusicWidgetMixHook.kt:204-235` |
| 17 | 6/7 | `controller.z2$b.onExtrasChanged(Bundle)` | after | живые обновления extras (`ofm.*` у VTMUSIC; у нас — `vivomusicmix.*`) → события | `vtmusic/MusicWidgetMixHook.kt:271-294` |
| 18 | 6/7 | `controller.c3.L(boolean)` | before | клик ❤️ из островка/локскрина: переслать `sendCustomAction` в приложение, обновить поле `t`, опубликовать `FavoriteStateChangeEvent` | `vtmusic/MusicWidgetMixHook.kt:143-167` |
| 19 | 6/7 | `controller.c3.m()` | before | явный запрос всего LRC → применить extras и опубликовать `LrcUpdateEvent(lrc, songId)` | `vtmusic/MusicWidgetMixHook.kt:169-202` |
| 20 | 6/7 | `x7.a.y(String, String)` | after | (опционально) при активном источнике вызвать `utils.s.K(ctx, pkg, metadata, true)` — обновить обложку/волну, когда карточка свёрнута | `vtmusic/IslandMediaHook.kt:18-49` |
| 21 | 6/7 | `x7.t.o(int, int)` | before | (опционально) выставить `island.superx.rightInfo.waveState` = 1/0 по состоянию воспроизведения | `vtmusic/IslandMediaHook.kt:50-63` |
| 22 | 7 | `com.android.systemui` · `com.vivo.systemui.plugin.notification.VivoNotiMixMusicController.inMixMusicWhitelist(int, String)` | before | добавить пакет в поле `supportPkgList` (только если список не пуст) — SystemUI скроет собственное медиа-уведомление приложения | `oritweaks/IslandNotificationHooks.kt:6-33` |
| 23 | 6 | `VivoMixMusicPlugin.Callback.mixMusicCallbackToQSCenter(int, …)` (код 100 = whitelist) | — | источник наполнения `supportPkgList` на OriginOS 6 (точная сигнатура в исходниках не зафиксирована, см. 1.5) | `oritweaks/README.md:86`, `IslandNotificationHooks.kt:8-12` |
| 24 | 7 | `com.vivo.systemuiplugin:island` · `com.vivo.island.view.DynamicCapsuleContainer.updateContentView(boolean)` | after | только для «двойного островка» (остаточная волна QQ Music Lite): `DualIslandRepair.repair` | `vtmusic/MusicIslandHook.kt:11-39`, `DualIslandRepair.kt:9-50`, `AGENTS.md:11,21-23` |

> Примечание к колонке «ОС»: `utils.d` (`Z/W/Y/e`), `n0`, `s4.m0`, `x7.v0/w6.v0`, `Resources.getStringArray` и `MusicListUtils.s` подтверждены на соответствующих ветках (6.x — Android 16; 7.x — 17.0.9.x). Классы `c3`, `z2`, `z2$b`, `x7.a`, `x7.t`, `utils.v`, `utils.s` и их методы (`u`, `e0`, `Z`, `b0`, `L`, `m`, `y`, `o`, `d`, `K`) подтверждены на 17.0.9.6 (`vtmusic`); на 16.0 имена/методы могут отличаться — проверять probe-режимом (`IslandFix.java:448-492` знает `z2.x/a0/Z`, `utils.p.s`, `utils.u.c`, `d3.a`).

**Поля `z2`, которые использует VTMUSIC** (пригодятся для probe/отладки): `b` — `String` packageName, `D` — `android.media.MediaController`, `d` и `i` — song id (String), `t` — boolean favorite, `a` — int capability-биты (`vtmusic/MusicWidgetMixHook.kt:302-318`).

**Probe-хуки IslandFix** (включаются флагом `PROBE=true`, `islandfix/IslandFix.java:341-535`, `plan.md:166-186`):
`MainApplication$m.onCallback(String, Object)`; `utils.u.c(Context, String)` (результат — `MediaController`); `utils.p.s(Context, String, MediaMetadata, boolean)`; `controller.d3.a(Context, int, String, c3$a)` (фабрика → какой адаптер); `z2.x(Message)`, `z2.a0()`, `z2.Z(MediaMetadata)`; `MusicWidgetMixService.k1(String)`, `n0(String)`, `MusicWidgetMixService$j.run()`.

**Постоянные маркеры успеха** (`islandfix/IslandFix.java:106-157`): after у `d3.a` → `controller z2 created for <pkg>`; before у `utils.p.s` → `metadata delivered for <pkg> -> title=…, duration=…, cover=bitmap|uri:…`.

### 1.3 Что нельзя трогать

| Объект | Где | Почему нельзя | Что делать вместо |
|---|---|---|---|
| **`x7.v0.b()` — таблица кооперативных плееров** (合作播放器表) | OriginOS 7 | Пакет без фирменного «кооперативного» интерфейса, попав в `b`, проходит проверку спец-интерфейса; в итоге 随身听 **пропускает создание `controller.z2`** — раскрытая карточка показывает только имя приложения и серый значок. «简洁版 через стандартный MediaSession… добавление в `x7.v0.b` ломает контроллер» | добавлять только в списки отображения: `x7.v0.d/e` и `MusicListUtils.s` (`vtmusic/AGENTS.md:15`, `MusicSourceLists.kt:5-9`, `README.md:24`) |
| Немузыкальные списки в держателе `x7.v0`/`w6.v0` | OriginOS 7 | Там же лежат чёрные списки (телефон, контакты, почта и т.п.), не являющиеся музыкальными (`oritweaks/IslandMusicHooks.kt:45-47`) | дополнять только списки, где уже есть **якоря** (1.4) |
| Оригинальные (кэшируемые) списки, возвращаемые `d()`/`e()`/`s()` | OriginOS 7 | Система кэширует и переиспользует исходный `List`; мутация оригинала = побочный эффект для всех потребителей (`vtmusic/MusicSourceLists.kt:11`, `AGENTS.md:15`) | возвращать **новый `ArrayList`** с добавленным пакетом; оригинал не менять |
| `supportPkgList` в SystemUI, если он **пуст** | OriginOS 6/7 | Пустой список = карточка пункта управления выключена (или overseas-прошивка); SystemUI тогда сам решает, скрывать ли уведомление. Добавление в пустой список скроет уведомление приложения, хотя карточки нет (`oritweaks/IslandNotificationHooks.kt:25-29`) | `if (whitelist.isNotEmpty() && pkg !in whitelist) whitelist.add(pkg)` |
| `framework_support_list` целиком / другие ресурсы | 6/7 | Хук `getStringArray` глобальный; без проверки имени ресурса сломаются чужие массивы (`oritweaks/IslandMusicHooks.kt:29-36`) | сверять `resources.getResourceName(id) == "com.vivo.musicwidgetmix:array/framework_support_list"` |
| `ALLOW_ALL=true` «в лоб» на 17.x | 6/7 | `utils.d.Z/W/e` вызываются системой очень часто для всех пакетов; ALLOW_ALL снимает whitelist полностью (IslandFix так проверял Pili-Plus на 16.0, но для постоянного модуля это лишний риск и спам в логах — `islandfix/IslandFix.java:666-676`) | `ALLOW_ONLY=[ru.yandex.music]`, проверка `pkg == TARGET` в каждом хуке |

### 1.4 Пакеты-«якоря» и добавление только `ru.yandex.music`

- **Якоря OriTweaks:** `com.android.bbkmusic`, `com.netease.cloudmusic`, `com.tencent.qqmusic` (`oritweaks/IslandMusicHooks.kt:22-23`). Логика: список считается музыкальным, только если содержит хотя бы один якорь.
- **Якорь вставки VTMUSIC:** `com.tencent.qqmusic` — пакет вставляется сразу после него, иначе в конец (`vtmusic/MusicSourceLists.kt:13-16`, `BridgeProtocol.kt:8`).
- **Выбор держателя OriTweaks:** первый из `x7.v0`, `w6.v0`, `s4.m0`, у которого ≥ 3 public non-static zero-arg методов, возвращающих `List` (`oritweaks/IslandMusicHooks.kt:20,48-50,67-70`).
- **Целевой пакет:** только `ru.yandex.music`. В каждом хуке — ранний `return`, если аргумент-пакет не равен целевому (например, `islandfix/IslandFix.java:648-661`, `vtmusic/MusicWidgetMixHook.kt:81-90`, `oritweaks/IslandMusicHooks.kt:40-43`).
- **Замечание по `s4.m0`.** В IslandFix на Android 16 пакет добавляется во **все четыре** геттера `e/d/b/c` (`islandfix/IslandFix.java:193-205`) — это работало для `com.example.piliplus` (generic-контроллер `z2`). Но на 17.x имена/наборы другие (`x7.v0.b` — кооперативная таблица). Безопасный компромисс для нас: на 6.x хукать `e/d/b/c` **с проверкой якорей** (списки без якорей не трогать), на 7.x — только `d/e` и `MusicListUtils.s` (+ при необходимости конструктор с якорной проверкой, но с явным исключением `b`).

### 1.5 `com.android.systemui` и `com.vivo.systemuiplugin` — что и зачем

| Процесс / scope | Хукать? | Что именно | Зачем | Источник |
|---|---|---|---|---|
| `com.vivo.musicwidgetmix` | **обязательно** | всё из таблицы 1.2, пп. 1–11 | whitelist, создание контроллера, списки отображения | `islandfix/plan.md:66`, `oritweaks/OriTweaksModule.kt:39` |
| `com.android.systemui` | **желательно** (чтобы не было двух плееров) | `com.vivo.systemui.plugin.notification.VivoNotiMixMusicController.inMixMusicWhitelist(int, String)` → поле `supportPkgList` | `MediaCoordinator` скрывает собственное медиа-уведомление приложения, когда его покрывает карточка пункта управления; без этого в шторке будут и островок, и уведомление Яндекса | `oritweaks/IslandNotificationHooks.kt:6-33`, `README.md:35,66,86` |
| `com.android.systemui` (OriginOS 6) | желательно | `VivoMixMusicPlugin.Callback.mixMusicCallbackToQSCenter(int, …)` — код `100` (whitelist), который наполняет тот же `supportPkgList` | на 6-й ветке список наполнялся через этот колбэк; точную сигнатуру и класс надо достать из SystemUI 6 (в исходниках есть только упоминание) | `oritweaks/README.md:86`, `IslandNotificationHooks.kt:8-12` |
| `com.vivo.systemuiplugin` | **опционально** | IslandFix: те же `s4.m0` + `utils.d` (класс может присутствовать и в `:island`-процессе); VTMUSIC: `:island` → `DynamicCapsuleContainer.updateContentView` | IslandFix ставит scope `musicwidgetmix` + `systemuiplugin` для island-уведомлений; VTMUSIC — только для починки «двойного островка» (остаточная волна QQ Music Lite). Для музыкальной карточки Яндекса не обязателен | `islandfix/IslandFix.java:58-59,81-85`, `plan.md:66`; `vtmusic/FreeMusicEntry.kt:20-23`, `README.md:18`, `AGENTS.md:11` |
| `com.vivo.musicmixcard` (плагин Центра управления) | не трогать в v1 | — | именно он «рапортует» whitelist через `mixMusicCallbackToQSCenter`; практичнее хукать потребителя в SystemUI, чем источник | `oritweaks/README.md:86` |

Замечание: OriTweaks **не** добавляет `com.vivo.systemuiplugin` в scope — у него `com.vivo.musicwidgetmix` + `com.android.systemui` (`oritweaks/scope.list:3-4`, `README.md:61-68`). VTMUSIC и IslandFix используют `com.vivo.systemuiplugin` (`vtmusic/README.md:14-18`, `islandfix/README.md:60-64`).

### 1.6 Установка, перезапуск, разрешения и настройки

1. **LSPosed/libxposed.** IslandFix/VTMUSIC — классический Xposed API (`IXposedHookLoadPackage`, `XposedHelpers`); OriTweaks — libxposed API 102 (`XposedModule.onPackageReady`, `io.github.libxposed.api`). Любой вариант подходит; OriTweaks даёт готовый приём защиты исключений (`ExceptionMode.PROTECTIVE`, `Hooks.kt:23-28`) и логирование в файл.
2. **Scope модуля:** `com.vivo.musicwidgetmix`, `com.android.systemui` (+ `com.vivo.systemuiplugin`, если добавляем `:island`-хуки; + `ru.yandex.music`, если в том же модуле шьём сессию Яндекса). IslandFix пишет scope напрямую в `/data/adb/lspd/config/modules_config.db` (`modules_state`, `scope`) и активируется софт-ребутом `su -c 'ksud soft-reboot'` (`islandfix/plan.md:115-152`).
3. **Перезапуск после смены списков:** OriTweaks «Apply» перезапускает затронутые процессы через Shizuku или ресивер в `system_server` (`oritweaks/README.md:75-79,89`); VTMUSIC: «связанные процессы приложений перезагружаются, затем действует» (`vtmusic/README.md:9-12`); после правки списков/пакета перезапустить `com.vivo.musicwidgetmix` и Яндекс Музыку; старые карточки могут держать старый контроллер (`vivo-protocol-spec.md:543`).
4. **Настройки на телефоне:**
   - «原子随身听» → управление источниками (音源管理) → разрешить `Яндекс Музыку` (`vtmusic/README.md:11`, `oritweaks/README.md:118`);
   - включить музыкальный островок (原子岛音乐 / карточка в пункте управления);
   - OriginOS 7+: явно разрешить интеграцию сторонних приложений (`vivo-protocol-spec.md:431` со ссылкой на `README.md:122-131` исходного эталона; в `analysis/sources` этого README нет);
   - для самого приложения/мода: батарея «без ограничений», автозапуск, закрепление в недавних (для ym-plus/ghost-player это критично: `ym-plus/README.md:69`, `origin-ghost-player/README.md:32-35`), доступ к уведомлениям — если модуль их слушает;
   - **логи:** OriginOS глушит logcat для системных приложений; OriTweaks пишет `<dataDir>/cache/oritweaks.log` (для `com.vivo.musicwidgetmix` — `/data/user/0/com.vivo.musicwidgetmix/cache/oritweaks.log`, `oritweaks/README.md:105-115`, `Hooks.kt:103-130`). Нашему модулю стоит делать так же (плюс `XposedBridge.log` для отладки через LSPosed).

### 1.7 Безопасность и совместимость 6/7

- Каждый хук — в собственном `try/catch`, классы — через `XposedHelpers.findClassIfExists`; OriTweaks: `Hooks.install(feature) { … }` не даёт исключению уронить хост-процесс (`oritweaks/Hooks.kt:93-101`, `README.md:107-118`).
- Проверка ОС: `ro.vivo.os.build.display.id` начинается с `OriginOS` (`oritweaks/OriTweaksModule.kt:50-54`); можно дополнительно различать ветки по наличию `x7.v0`/`w6.v0` vs `s4.m0`.
- После обновления прошивки имена классов меняются (`islandfix/README.md:44`, `vtmusic/AGENTS.md:21`): держать `PROBE`-режим и писать в лог, какой хук установился / какой класс не найден.
- Не полагаться на `utils.p.s` vs `utils.s.K` и `utils.u.c` vs `utils.v.d`: на 16.0 в цепочке IslandFix — `utils.u.c` и `utils.p.s` (`IslandFix.java:63-64,372,399`), на 17.0.9.6 VTMUSIC использует `utils.v.d` и `utils.s.K` (`MusicWidgetMixHook.kt:24`, `IslandMediaHook.kt:26-28`).

---

## 2. Как островок работает со списками и плейлистами

### 2.1 Что подтверждено заметками

| Факт | Детали | Источник |
|---|---|---|
| Три кнопки списков на карточке | бит `256` — «плейлист/текущий список» (`iv_list_current`), `512` — «любимое» (`iv_list_favorite`), `1024` — «локальное/скачанное» (`iv_list_local`) | `lyrics/protocols.md:61-74`, `lyrics/favorite-playlist.md:9-19` |
| Как читаются биты 256/512/1024 | в компоненте — `e1.a(pkgName)` по белому списку пакетов; для официальных `4095`, для не-whitelisted — **fallback на `support_event` приложения**. Значит, для `ru.yandex.music` нужен `4095L` | `lyrics/protocols.md:76-82`, `lyrics/favorite-playlist.md:21-31` |
| Фиксированные `parentId` | `vivomusicmix_current_list`, `vivomusicmix_favorite_list`, `vivomusicmix_local_list` | `lyrics/protocols.md:182-197`, `lyrics/favorite-playlist.md:87-99` |
| Как запрашиваются | при нажатии кнопки списка CooperateController **напрямую `subscribe`-ит** эти фиксированные `parentId`; `onGetChildren` (в legacy-терминах `onLoadChildren`) обязан их узнавать и возвращать содержимое | `lyrics/protocols.md:184-186`, `lyrics/favorite-playlist.md:89-95` |
| Клик по песне в списке | требует резолва по `mediaId` (`resolveSongByMediaId`), включая онлайн-избранное; иначе «点歌» не запускается | `lyrics/favorite-playlist.md:97-99`, `lyrics/protocols.md:193-197` |
| Vivo подключается через `MediaBrowser` | системный плеер ищет у приложений службу с action `com.vivo.musicwidgetmix.support.service` и подключается через `MediaBrowser` («кооперативный» протокол); `MediaBrowserService.onGetRoot(clientPackageName, clientUid, rootHints)` вызывается (ym-plus пишет туда `diagConn`) | `ym-plus/README.md:91`, `ym-plus/BrowserService.java:21-27` |
| Список «Избранное» должен содержать онлайн-треки | если хранить только хэши/локальные — в `favorite_list` их не будет; нужны полные метаданные (название/исполнитель/обложка) + `distinctBy mediaId` | `lyrics/favorite-playlist.md:97-99` |

### 2.2 Какие колбэки браузера/сессии может вызвать островок

| Колбэк (Media3 / legacy framework) | Когда вызывается | Что должен вернуть App | Подтверждение |
|---|---|---|---|
| `onGetRoot` (legacy `MediaBrowserService`) / `onGetLibraryRoot` (Media3 `MediaLibraryService`) | при подключении `MediaBrowser` vivo к сервису | корень (`BrowserRoot` / `LibraryResult.ofItem(root, params)`) | `ym-plus/BrowserService.java:21-27` — вызывается; `vivo-protocol-spec.md:300,353` — как это делает эталон |
| `subscribe(parentId)` → `onSubscribe` → (дефолт) `onGetItem(mediaId)` | при нажатии кнопки списка; CooperateController подписывается на фиксированные id | для фиксированных id — папка/элемент; дефолтный `onSubscribe` в Media3 1.5.1 сам вызывает `onGetItem` и подписывает, только если элемент найден | `lyrics/favorite-playlist.md:89-95`; `vivo-protocol-spec.md:303,506` |
| `onGetChildren(parentId, page, pageSize, params)` (legacy: `onLoadChildren(parentId, result)`) | после подписки/запроса детей | срез списка (`LibraryResult.ofItemList(slice, params)`); пустой список — валидный ответ | `lyrics/protocols.md:184-191`; `vivo-protocol-spec.md:305,355` |
| Клик по треку в списке → `onAddMediaItems(session, controller, mediaItems)` (Media3) или `playFromMediaId` (legacy) | пользователь тапнул трек/папку в списке карточки; контроллер вызывает `setMediaItems`/`addMediaItems` (или `playFromMediaId`) | playable-элементы (резолв по `mediaId`); «сырой» `MediaItem` без `localConfiguration` роняет ExoPlayer; для папки-плейлиста эталон возвращает первый трек | `vivo-protocol-spec.md:307-311,407-408,496-500`; `lyrics/favorite-playlist.md:99` (`resolveSongByMediaId`) |
| `setMediaItems` | контроллер отправляет выбранные элементы в сессию (следствие клика) | — (обрабатывается `onAddMediaItems`) | `vivo-protocol-spec.md:392,408` |
| `notifyChildrenChanged(parentId, itemCount, null)` | вызывает **приложение** после изменения данных (лайк, плейлист) | уведомляет подписанного клиента обновить список | `vivo-protocol-spec.md:313-316,501-505` |

Оговорка: в заметках Sonify/lyrics явно описан только `subscribe` фиксированных `parentId` и `onGetChildren`; вызовы `onGetLibraryRoot`/`onGetItem`/`onAddMediaItems`/`setMediaItems` для островка моделью эталона (`MiniPlayer`, Media3 1.5.1) предусмотрены, но **фактическая последовательность вызовов именно от `com.vivo.musicwidgetmix` в заметках не залогирована** — её нужно снять на устройстве (лог в `onGetLibraryRoot`, `onGetItem`, `onSubscribe`, `onGetChildren`, `onAddMediaItems`, `onPlayFromMediaId`).

### 2.3 Что реально отдаёт Яндекс Музыка (декомпиляция 2026.12.2) — важно для плана

Яндекс уже реализует `MediaLibraryService` + `MediaLibrarySession.Callback`, но его дерево — **только Android Auto**:

| Компонент | Что делает | Строки |
|---|---|---|
| `Media3LibraryService extends MediaLibraryService` | `onCreate` берёт статический `n` (`fom`), иначе `stopSelf()`; `onBind` наследуется от Media3 (см. 4.4) | `ya-jadx/Media3LibraryService.java:75-82,127-132,171-209,297-350` |
| `wom.a(MediaLibraryService)` | `MediaSession3Wrapper.getOrCreateLibrarySession()`: создаёт `MediaLibrarySession` через `b01`, `sessionActivity` = `Intent(MainScreenActivity).putExtra("need_expand", true).setAction("ACTION_OPEN_PLAYER")`, requestCode `10501`, флаги `134217728` (`FLAG_UPDATE_CURRENT`) | `jadx/.../defpackage/wom.java:59-83` |
| `qwm.a(ControllerInfo)` | `canBrowseCatalog`: `t1n.a(uid, pkg).d` | `jadx/.../defpackage/qwm.java:54-60` |
| `qwm.b(controller, params)` | выдача корня (onGetLibraryRoot): если `!canBrowseCatalog` → ошибка `-6`; иначе корень `"media_browser_root_id"` или `"media_suggested_browser_root_id"` | `qwm.java:63-79` |
| `qwm.e(controller, parentId)` | элемент/подписка (onGetItem): `!canBrowseCatalog` → `-6`; id не из двух корней → `-3` | `qwm.java:111-124` |
| `qwm.h(parentId, page, pageSize, params)` | onGetChildren: пагинация `int i3 = page * pageSize; subList(i3, min(pageSize + i3, size))` по результату поиска `pwm(query, aki items)` | `qwm.java:143-166` |
| `qwm.c(controller, list)` | `onAddMediaItems` — **без проверки `canBrowseCatalog`**, логирует `"SessionCallback onAddMediaItems(...)"`, резолвит асинхронно (`v7j`) | `qwm.java:81-94` |
| `qwm.d(...)` | `onCustomCommand` → `ovz`; логирует `"SessionCallback onCustomCommand(...)"` | `qwm.java:96-109` |
| `qwm.f(controller)` | `onPlaybackResumption` | `qwm.java:126-137` |
| `qwm.i(rhx, bundle)` | собирает `uvz` с `ADD_LIKE` / `REMOVE_LIKE` (`mpm.ADD_LIKE.a` = `"ru.yandex.music.action.ADD_LIKE"`) | `qwm.java:47-52`, `mpm.java:32-53` |
| `o3n.a(uid, pkg)` | классификация вызывающего: свой процесс, uid 1000 (system), **allow-list** (`android_auto_allowed_callers`: пакет + SHA-256 подписи), platform-signed, `MEDIA_CONTENT_CONTROL`, `BIND_NOTIFICATION_LISTENER_SERVICE`, иначе «unknown caller» | `jadx/.../defpackage/o3n.java:41,94-203`; `a75.java:11-58` |
| `res/xml/android_auto_allowed_callers.xml` | только `com.google.android.projection.gearhead`, `com.google.android.wearable.app`, `com.google.android.autosimulator`, `com.google.android.googlequicksearchbox`, `com.google.android.carassistant`, `com.yandex.music.sdk.demo` | `apktool/res/xml/android_auto_allowed_callers.xml:1-22` |

Следствия:

1. **`canBrowseCatalog` = true только для пакетов из `android_auto_allowed_callers.xml`** (в `o3n.a` флаг `e=true` выставляется только ветке «caller in allow list», `o3n.java:191-192`; для uid 1000/system он `false`, `o3n.java:189-190`). `com.vivo.musicwidgetmix`/`com.vivo.systemuiplugin` в списке нет.
2. Поэтому запрос островка к Yandex `MediaLibraryService` **сейчас провалится на корне** (`onGetLibraryRoot` → `-6`), а если просто «разрешить» `canBrowseCatalog` — на `onGetItem`/`onGetChildren`, потому что `vivomusicmix_*` не равны `media_browser_root_id` → `-3` (`qwm.java:115-121`).
3. **Вывод:** в процессе Яндекс Музыки модуль должен не просто «снять проверку», а **подменить обработчики библиотеки** (минимум `onGetLibraryRoot`, `onGetItem`, `onGetChildren`/subscribe) так, чтобы они обслуживали `vivomusicmix_current_list` / `_favorite_list` / `_local_list` (и, опционально, `playlist:<id>`) и брали данные из внутренних источников Яндекса (очередь, «Мне нравится», скачанное, плейлисты). Это отдельная зона хуков в `ru.yandex.music`, без неё списки на карточке не заработают.
4. `onAddMediaItems` у Яндекса есть и не гейтится `canBrowseCatalog` — но как он резолвит элементы из наших списков, надо проверить: ему придётся отдавать `mediaId`, который он умеет превращать в playable-элемент (его собственные id/очередь), либо мы подменяем и `onAddMediaItems`.
5. В Яндекс-коде уже есть готовые custom-команды: `ru.yandex.music.action.ADD_LIKE`, `REMOVE_LIKE`, `PLAY`, `PAUSE`, `REWIND`, `SKIP`, `ADD_DISLIKE`, … (`mpm.java:19-53`, `uvz.java:69-70`), а `onCustomCommand` уходит в `ovz`. Вероятно, `SessionCommand("ru.yandex.music.action.ADD_LIKE")` — штатный путь лайка извне (Android Auto/Assistant); проверить на устройстве как замену парсингу имён кнопок из ym-plus.

### 2.4 Клик по треку/папке в списке на карточке

Последовательность (по эталону и заметкам):

1. Пользователь открывает список кнопкой `iv_list_*` → подписка на фиксированный `parentId` → `onGetChildren` отдаёт элементы с полными метаданными (название, исполнитель, обложка https, `HeartRating`, `support_event=4095`).
2. Тап по треку → контроллер шлёт в сессию `setMediaItems`/`addMediaItems` (Media3) с выбранным элементом (обычно только `mediaId` + metadata, без `localConfiguration`) → `onAddMediaItems` должен вернуть playable-элемент (в эталоне: ветка 1 — если `localConfiguration != null`, обновить рейтинг/extras; ветка 2 — известный `mediaId` → собрать заново; ветка 3 — `playlist:` → первый трек; иначе failed future, `vivo-protocol-spec.md:307-311`).
3. Для Sonify: `resolveSongByMediaId` обязан искать и в онлайн-избранном, иначе клик по онлайн-треку в `favorite_list` не запускает воспроизведение (`lyrics/favorite-playlist.md:99`).
4. Для Яндекс Музыки: чтобы клик по любому треку из «Любимого»/плейлиста работал, `onAddMediaItems` должен уметь превратить наш `mediaId` в трек, который примет плеер Яндекса (его внутренний сценарий «играть трек/поставить в очередь»), либо использовать уже существующий резолвер Яндекса (`qwm.c` → `v7j`). Это главный риск интеграции (см. `vivo-protocol-spec.md:498-500,569`).
5. Клик по папке-плейлисту (если карточка присылает `mediaId` папки) — в эталоне возвращается первый доступный трек плейлиста (`vivo-protocol-spec.md:310,499`).

### 2.5 Пользовательские плейлисты и вложенные папки

- В заметках **нет подтверждения**, что карточка островка умеет показывать пользовательские плейлисты или вложенные папки. Документированный UI — только три кнопки (`iv_list_current`, `iv_list_favorite`, `iv_list_local`) и три фиксированных `parentId`.
- Эталон `MiniPlayer` кладёт в свой корень `miniplayer_root` три стандартные папки + плоские папки `playlist:<uuid>` (`vivo-protocol-spec.md:291-298,488-495`) — но это **дизайн эталона**, а не доказательство, что `com.vivo.musicwidgetmix` когда-либо запрашивает `onGetLibraryRoot`/корень и рисует произвольные папки.
- ym-plus вообще возвращает пустой `onLoadChildren` (`ym-plus/BrowserService.java:30-32`) и не имеет битов 256/512/1024 — его опыт тут ничего не доказывает.
- **Практический вывод:** в v1 делать только три фиксированных списка. Если хочется плейлистов — сначала снять лог вызовов (`onGetLibraryRoot`, `onGetItem`, `onGetChildren` с `parentId`) при открытии карточки/нажатии кнопок на конкретной прошивке. Если островок всё же ходит в корень — отдавать плоский список папок `playlist:<id>` (без вложенности; для вложенных папок данных о поддержке нет). Ошибку на неизвестный `parentId` не возвращать: `emptyList()` (или `ERROR_NOT_SUPPORTED` только для `onGetItem`).

### 2.6 Пагинация и лимиты

- **Документированных лимитов островка в заметках нет.** Эталон режет `childrenOf(parentId)` по `page`/`pageSize` с `Long`-арифметикой (защита от переполнения `Int`; отрицательные → 0): `from = min(page*pageSize, size)`, `to = min(from + pageSize, size)` (`vivo-protocol-spec.md:305,567`).
- В Яндекс-коде `qwm.h` считает `int i3 = page * pageSize` (без `Long`) и `subList(i3, min(pageSize + i3, size))` (`qwm.java:156-163`) — при больших значениях от контроллера возможен overflow; в своём обработчике так не делать.
- Legacy `MediaBrowserService.onLoadChildren(parentId, result)` пагинации не имеет — вернуть весь список (или первую страницу; зависит от того, как Media3 legacy-stub конвертирует вызов).
- **Рекомендации (не факты о поведении vivo):** уважать `page`/`pageSize`, clamp-ить отрицательные/нулевые значения и верхний предел (например, 50–100 элементов на страницу); в элементах списка не передавать bitmap-обложки (только URL), потому что Binder-транзакция ограничена (~1 МБ) и большие списки с `artworkData` ловят `TransactionTooLargeException` (`vivo-protocol-spec.md:180,551`; эталон при ошибке повторяет отправку очереди без `artworkData`). Лимит LRC: VTMUSIC режет до `65 536` символов (`vtmusic/BridgeProtocol.kt:26-27`), эталон — файл до 1 МиБ (`vivo-protocol-spec.md:84,558`).

### 2.7 Прочие ключи, биты и события островка (сводно)

| Что | Где / тип | Значение для Яндекса | Тонкости | Источник |
|---|---|---|---|---|
| `vivomusicmix.media.metadata.support_event` | `MediaMetadata.extras`, **Long** | `4095L` (0xFFF) | ставить в каждый playable-item и в каждое обновление metadata; безусловно, не только при наличии текста; при замене item не терять | `lyrics/protocols.md:49-84`; `vivo-protocol-spec.md:53,90-96,118-120` |
| Биты `support_event` | 1/2/4 — базовые кнопки; 8 — текст; 16 — прогресс/seek; 32 — свои цвета/互传; 64 — ❤️; 128 — repeat; 256 — текущий список; 512 — любимое; 1024 — локальное | 4095 | для не-whitelisted пакетов 256/512/1024 читаются из `support_event`; в кооперативном контроллере `c0.k0()` значение читается как есть, generic `y2` сам выводит 23 из `ACTION_SEEK_TO` — без бита 16 будет `--:--` | `lyrics/protocols.md:61-84`, `favorite-playlist.md:11-19` |
| Лайк: `RATING` | `MediaMetadata.overallRating = HeartRating(isFav)` → framework `android.media.metadata.RATING` | HeartRating | **не `userRating`** (он уходит в `USER_RATING`, который CooperateController не читает → сердце не перекрашивается, повторный клик снова шлёт «лайк») | `lyrics/protocols.md:160-180`, `favorite-playlist.md:39-79` |
| Кнопка ❤️ | `setCustomLayout([CommandButton])`, `SessionCommand(COMMAND_CODE_SESSION_SET_RATING)` (= `40010`), `displayName` `"favorite"`/`"unfavorite"`, иконка пустого/заполненного сердца | вызывать при старте сессии, смене трека, после лайка | клик приходит в `onSetRating` (обе перегрузки); после изменения — `replaceMediaItem` для всех дублей `mediaId` + `notifyChildrenChanged("vivomusicmix_favorite_list", count, null)` | `vivo-protocol-spec.md:204-227,452-466`; `lyrics/protocols.md:141-158` |
| `lrc_change` | session extras: `vivomusicmix.meida.extra.key.action` = `vivomusicmix.extra.lrc_change`; `vivomusicmix.extra.key.lyric` = весь LRC; `vivomusicmix.extra.key.meidia_id` = current mediaId | 3 строки, опечатки `meida`/`meidia` обязательны | не слать пустой `Bundle` (сотрёт extras); `lyric=""` — сброс при смене трека; повтор при непустом LRC каждые ~25 с (`elapsed >= 25_000`, не наоборот); после смены трека — только когда item уже текущий | `lyrics/protocols.md:86-123`; `vivo-protocol-spec.md:237-273,470-482` |
| `sessionActivity` | `PendingIntent` на activity приложения | у Яндекса уже есть (`MainScreenActivity`, `ACTION_OPEN_PLAYER`, `need_expand=true`) | `wom.java:71-73`; но см. 3.6/3.8 — некоторые поверхности vivo открывают владельца сессии, а не `sessionActivity` | `origin-ghost-player/DEV.md:64-66`, `origin-ghost-player/MainActivity.kt:52-68` |
| Repeat | бит `128` + стандартный `setRepeatMode`; цикл OFF→ALL→ONE | `addAllCommands()` в `onConnect` | отдельная кнопка в `customLayout` не нужна (эталон кладёт только ❤️) | `vivo-protocol-spec.md:191,508-514` |
| Прогресс/seek | бит `16`; `duration > 0`; `PlaybackState` position/speed/duration | не сужать player-команды | generic-контроллеру нужен `ACTION_SEEK_TO` | `lyrics/protocols.md:68,82` |
| Обложка | `MediaMetadata.artworkUri` (http/https, ~480 px) для карточки; `artworkData` (320 px JPEG q82) — только для системного уведомления | URL обложки Яндекса нормализовать (https, ~480, без плейсхолдеров) | `content://`/`file://` не работают; пустым не затирать; 10 подводных камней — см. 2.8 | `lyrics/card-cover.md:14-175`; `vivo-protocol-spec.md:173-182,440-441` |
| `notifyChildrenChanged` | `MediaLibrarySession.notifyChildrenChanged(parentId, count, null)` | после лайка — `favorite_list`; после изменения плейлистов/очереди — `root`/`playlist:<id>`/`current_list` | эталон не уведомляет `current_list` (улучшить) | `vivo-protocol-spec.md:313-316,501-505` |

### 2.8 Подводные камни из заметок

**Обложка (`lyrics/card-cover.md:14-175`):**
1. `content://`/`file://` карточка не тянет — только http(s); всё остальное → `null`.
2. Литеральные плейсхолдеры в URL (`{size}` у Кугу) → 404; заменять на `480`; 404 не виден в логах приложения (тянет процесс карточки).
3. `http` vs `https` — «качели» между версиями компонента: NeriPlayer работал только с http, kgka (октябрь 2026) — только с https (`card-cover.md:30-40`). По умолчанию https, но проверять оба варианта.
4. Большие оригиналы (1–2 МБ) → таймаут загрузки карточкой → 纯色 (однотонный placeholder); отдавать ~480 px.
5. Источник может не давать обложку — нужен асинхронный добор (как в приложении).
6. Негативный кэш только с TTL (1 мин), не «навсегда».
7. `""` ≠ очистка: непустое значение перезаписывает, пустое — не затирает; чистить только при смене трека.
8. `audio_service`/media3 порой **целиком заменяют** metadata — протокольные поля должны ехать в каждом обновлении (у нас — в `MediaMetadata.extras` / каждом `replaceMediaItem`).
9. **«Шторм записи» в окне смены трека:** карточка на каждый `onMetadataChanged`/`lrc_change` заново качает обложку и не переиспользует кэш; 4 записи на переключение (интервалы ~365/291/1 мс) → обложка «сваливается» в однотонный placeholder; лечится дебаунсом 600 мс + дедупом по подписи (`mediaId + URL + len/hash LRC`), «тихим окном» 1.5 с после смены трека, ожиданием готовности LRC до 4 с перед первой отправкой (одна запись вместо двух), запретом пустых `image_url`/`artworkUri`. Симптом «первая песня с кэшированным текстом — ок, без кэша — 纯色» (`card-cover.md:82-133`).
10. Один нормализатор URL с послойным логом: `songId / исходный URL / нормализованный URL / пусто?` (`card-cover.md:135-165`).

**Прочее (`lyrics/troubleshooting.md:10-30`, `lyrics/protocols.md`, `vivo-protocol-spec.md:537-583`):**
- `LYRICS_LINE` / `music.media.extras.*` / `LYRICS_STATUS=1/2` — запрещены (это JoviInCar/ucar; «однострочный» режим).
- `support_event` должен прийти уже с **первым** `MediaItem`: карточка читает биты при привязке; если media3-слой заменяет metadata целиком без extras — кнопки гаснут.
- Лайк: только `overallRating`; после смены — переотправить item; гонки «лайк с карточки vs из UI» лечить grace-окном ~2 с / очередью.
- `TransactionTooLargeException`: большая очередь с bitmap-обложками; не класть `artworkData` в очередь, ограничивать LRC (см. 2.6).
- «Частые пуши»: `lrc_change` — событие, не поток; не чаще ~1 раза в несколько секунд; пустой `Bundle` не отправлять.
- Онлайн-избранное: хранить полные объекты, а не только id/хэши; `resolveSongByMediaId` должен знать онлайн-избранное.
- **Sound search:** в имеющихся заметках и исходниках отдельного ключа/события «sound search / распознавание музыки / 识曲» нет. Бит 32 в таблице — «свои цвета / 互传», не поиск (`lyrics/protocols.md:69`). Если речь о системной кнопке распознавания на карточке — это функция vivo вне описанного протокола `vivomusicmix`; в наших хуках для неё ничего не предусмотрено, и в заметках она не упоминается.

---

## 3. Опыт ym-plus (ЯМ Мост)

### 3.1 Что это и из чего состоит

`ym-plus` — отдельное приложение-мост **без root**: `NotificationListenerService` находит медиа-сессию Яндекс Музыки и повторяет её в собственной `MediaSession` под **чужим (whitelisted) package name**; системный плеер vivo подключается к этой сессии и шлёт команды обратно в Яндекс (`ym-plus/README.md:50-60,91-98`).

| Файл | Роль |
|---|---|
| `ym-plus/BridgeService.java` | `NotificationListenerService`: поиск сессии Яндекса, зеркалирование metadata/state, `MediaSession.Callback` (пересылка команд, `onSetRating`), лайк, текст, уведомление, `snoozeNotification` для уведомления Яндекса |
| `ym-plus/BrowserService.java` | `MediaBrowserService` с action `com.vivo.musicwidgetmix.support.service`; отдаёт токен той же сессии; `onGetRoot` пишет `diagConn` и переотправляет текст через 1.5 с; `onLoadChildren` → пустой список |
| `ym-plus/Lyrics.java` | поиск синхронного LRC: LRCLIB → Musixmatch → NetEase, эвристики `synced`/`plausible`/`sameSong`, LRU-кэш на 300 |
| `ym-plus/MainActivity.java` | экран моста: статус, тумблер «прятать уведомление Яндекса», доступ к уведомлениям/батарее, диагностика (кнопки Яндекса, `diagConn` — какой пакет подключался к `BrowserService`) |
| `ym-plus/LaunchActivity.java` | прозрачная точка входа: с лаунчера — экран моста, из островка/карточки — Яндекс Музыка (по `getReferrer()`/`getSourceBounds()`) |
| `ym-plus/IslandMirror.java` | отдельная фича «ЯМ Островок» (вариант `baidu`): превращает уведомления Карт/такси/доставки в SuperX-уведомления (`notification.superx.*`), к музыкальной карточке отношения не имеет |
| `ym-plus/AndroidManifest.xml.in`, `build.sh` | варианты по package name (см. 3.2), сервисы/разрешения |

### 3.2 Обход whitelist

- В `build.sh:24-25` собираются варианты с разными `applicationId`: `apple:com.apple.android.music`, `hiby:com.hiby.music`, `kuwo:cn.kuwo.player`, `kugou:com.kugou.android`, `baidu:com.baidu.BaiduMap` (последний — «только островок», `islandOnly()` в `BridgeService.java:115-116`). README советует начинать с `apple`, если плеер не появился — пробовать `hiby`, `kuwo`, `kugou` (`README.md:64`).
- Смена только `applicationId` (код в `ymbridge`, манифест подставляет `@PKG@`); системный плеер узнаёт приложение по имени пакета. Конфликт с настоящими приложениями-донорами и запрет на Play Store (`origin-ghost-player/DEV.md:7-33`; `origin-isle/DEV.md:7-22`).
- `origin-ghost-player/DEV.md:17-21`: `com.apple.android.music` работает на глобальных прошивках, китайская прошивка его не whitelist-ит; для китайской — `com.luna.music` (или, у ym-plus, `kuwo`/`kugou`/`hiby`). Там же про global-прошивки: голая сессия без `MediaStyle`-уведомления на них лишь мелькает и пропадает; на китайской уведомление не нужно (`origin-ghost-player/DEV.md:54-62`, `NowPlayingNotification.kt:15-25`).
- Root не нужен; нужны доступ к уведомлениям, разрешение работы в фоне и живучесть процесса (закрепить в недавних, автозапуск; `ym-plus/README.md:64-69`).

### 3.3 Сердечко

- Сессия моста: `MediaSession(context, "YandexMusicBridge")` + `setRatingType(Rating.RATING_HEART)` (`BridgeService.java:76-83`).
- В `pushMetadata()` (`BridgeService.java:270-293`): копия метаданных Яндекса `new MediaMetadata.Builder(m)`; `RATING` **и** `USER_RATING` = `Rating.newHeartRating(likeState == 1)`; `support_event` = `VIVO_EVENTS = 1|2|4|8|16|64 = 95` (без 128/256/512/1024); `MEDIA_ID` = id Яндекса или синтетический `"ym:" + hex(hash(artist|title))`.
- Определение состояния лайка (`findLikeAction`, `updateLike`, `BridgeService.java:56-59,358-384`): сканирует `PlaybackState.getCustomActions()` Яндекса; пропускает `dislike|не нравится|thumbs down`; ищет `like|нрав|favorite|heart|love` в `action + " " + name`; «нажато» = `(?<!not )\bselected|undolike|unlike|убрать|remove` в `action + " " + name` (в комментарии — `actionLike`/`actionUndoLike`, «Like Not selected» / «Like Selected»). Fallback — `getRatingType() == RATING_HEART` и `USER_RATING`.
- Переключение (`setLiked`, `BridgeService.java:388-403`): если состояние отличается — `src.getTransportControls().sendCustomAction(ca.getAction(), ca.getExtras())`, иначе `setRating(Rating.newHeartRating(want))`; оптимистично `pendingLike` + таймаут 5 с; сразу пушит метаданные.
- Клик ❤️ из системного плеера → `MediaSession.Callback.onSetRating(Rating)` (`BridgeService.java:149-155`): `RATING_HEART` → `setLiked(...)`, thumb-up/down — по `isThumbUp()`, иначе toggle.
- Команда «лайк» из `PlaybackState` копируется в мост; в зеркалировании `PlaybackState` (`pushState`, `BridgeService.java:297-330`) добавляются actions `PLAY|PAUSE|PLAY_PAUSE|SKIP_TO_NEXT|SKIP_TO_PREVIOUS|SEEK_TO|SET_RATING`, custom actions Яндекса копируются, кроме начинающихся с `"stub"` (заглушки при переключении), имена пишутся в `diagActions`.

### 3.4 Текст

- `requestLyrics(m)` (`BridgeService.java:406-427`): ключ `artist|title`; при смене трека сразу `sendLyrics(mid, "")` (сброс старого текста), затем в одном фоновом потоке `Lyrics.find(...)`, по возвращении проверка «трек ещё тот же», затем `sendLyrics(mid, lrc или "")`.
- `sendLyrics` (`BridgeService.java:429-436`): `Bundle` из трёх строк с опечатками vivo (`vivomusicmix.meida.extra.key.action` = `vivomusicmix.extra.lrc_change`, `vivomusicmix.extra.key.meidia_id`, `vivomusicmix.extra.key.lyric`) → `mine.setExtras(e)`. **Пустой `Bundle` не шлётся**; `lyric=""` — легитимно.
- Повтор: `resendLyrics(delay)` (`:439-449`) только если текст в кэше; вызывается из `announce()` (через 300 мс после старта/возобновления) и из `BrowserService.onGetRoot` (через 1500 мс после подключения vivo). **Периодического тикера 25 с нет** — в отличие от рекомендаций `lyrics/protocols.md:103-119`.
- Источники (`Lyrics.java`): LRCLIB (3 варианта запроса, скоринг по длительности ±3 с, `Lrclib-Client`), Musixmatch (токен `token.get` → `macro.subtitles.get`, токен кэшируется в prefs `mxm_token`, при 401 — перезапрос), NetEase (`search/get` + `song/lyric`, отбрасывание кредитов). Фильтры: `synced()` — ≥3 строк с таймкодами; `plausible()` — отсев «выдуманных» латинских строк и проверка, что у русской песни текст кириллицей; `sameSong()` — нормализация `ё→е`, регистр, основного артиста, названия без скобок.
- Кэш — статический `LinkedHashMap` LRU на 300 (`Lyrics.java:31-39`), только в памяти; дискового кэша нет.
- Не использует штатные тексты Яндекс Музыки (хотя у Яндекса есть свой `/lyrics`; ср. `ymmod/README.md:23`).

### 3.5 Списки

- **Списков нет.** `BrowserService.onGetRoot` возвращает `BrowserRoot("root", null)` и заодно `diagConn = stamp + clientPackageName` (подтверждает, что vivo вызывает `onGetRoot` и с каким packageName), `onLoadChildren` всегда отдаёт пустой список (`BrowserService.java:21-32`).
- `VIVO_EVENTS = 95` не содержит битов 128/256/512/1024 → кнопки списков/повтора не активируются.
- `setCustomLayout` не используется (кнопка ❤️ рисуется кооперативным контроллером по `support_event`/`RATING`).
- Следовательно, опыт ym-plus по спискам/плейлистам отсутствует — только подтверждение механики `support.service` + `MediaBrowser.onGetRoot`.

### 3.6 Прочее

- **Переобъявление сессии** (`announce`, `BridgeService.java:332-348`): при переходе в PLAYING (если до этого не играло >3 с) — `mine.setActive(false)` → через 120 мс `setActive(true)`, `pushState()`, `resendLyrics(300)`. Приём для «плеер vivo не переключился на новую сессию».
- **Кнопки Яндекса:** `onCustomAction` (`:156-159`) пересылает `src.sendCustomAction(action, extras)`; play/pause/stop (stop → pause)/next/prev/seek/fastForward/rewind — в `forward` (`:140-160`).
- **Уведомление моста** (`postNotification`, `:466-500`): канал `bridge` (`IMPORTANCE_LOW`, lockscreen public), ID 7, `MediaStyle` на токен своей сессии, кнопки prev/toggle/next + like (если `likeState >= 0`), `contentIntent` = `src.getSessionActivity()` или launch intent Яндекса; дедуп по ключу `title|artist|playing|likeState|art.generationId`.
- **Прятанье уведомления Яндекса** (`hideYm`, `:503-535`): если включено (по умолчанию `PREF_HIDE=true`), на каждый `onNotificationPosted` от Яндекса с медиа-уведомлением (`EXTRA_MEDIA_SESSION`, шаблон `MediaStyle` или `CATEGORY_TRANSPORT`) вызывается `snoozeNotification(key, 20 мин)`; через 700 мс проверка `getActiveNotifications()` → `hideFailed`; в UI — подсказка выключить уведомление в настройках Яндекса вручную. `hideYmNow()` проходит по активным уведомлениям при подключении.
- **Обложка из уведомления:** `onNotificationPosted` вытаскивает `largeIcon` уведомления Яндекса (`ic.loadDrawable` → bitmap ≤512) в `notifArt` и подставляет в metadata, если в metadata Яндекса нет bitmap (`:543-570`).
- **`LaunchActivity`** (`LaunchActivity.java:16-50`): считает запуск «пользовательским», если есть `sourceBounds`, `FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY` или referrer — свой пакет / settings / packageinstaller / launcher (HOME); иначе открывает Яндекс Музыку. Связанный приём ghost-player: `MainActivity.kt:52-68` — referrer от `com.vivo.musicwidgetmix` (карточка пункта управления), `com.vivo.systemuiplugin` (статус-бар), `com.android.systemui` (локскрин), а также extra `key_launch_from=vivomusicmix` (виджет OriginPlayer на домашнем экране/AOD, где referrer = лаунчер и неотличим от иконки).
- **`IslandMirror`** (`IslandMirror.java:27-45,78-89,141-212,344-488`): не про музыку. Строит SuperX-уведомления (`notification.superx.operation` 0/2, `template` 9, `scene=NAVIGATION`, `baseInfos`/`shortInfos`/`infos`/`island`/`capsule`, `clickResp`), канал `island2` `IMPORTANCE_DEFAULT` без звука/вибрации (тихие `LOW` vivo отбрасывает), новый `id` при каждом пересоздании ключа (vivo блокирует тот же id на час после свайпа), удаление — повторная отправка с `operation=2` + `cancel` через 400 мс; медиа-уведомления игнорирует (`isMedia`). Включается только в `baidu`-варианте (`enabled()` требует `islandOnly`). Это тот же класс протокола, что `origin-isle/PROTOCOL.md` и `origin-ghost-player/SuperXGrant.kt` (скрытый `NotificationManager.setSuperXInfosSceneList`, сцена `NAVIGATION`, шаблон 9).
- **Разрешения:** `INTERNET`, `POST_NOTIFICATIONS`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`; `BIND_NOTIFICATION_LISTENER_SERVICE` на `BridgeService` (`AndroidManifest.xml.in:4-6,46-54`).

### 3.7 Ограничения ym-plus

1. Нет списков/плейлистов и повтора (`support_event=95`, `BrowserService` пуст).
2. Лайк завязан на **имена/строки** custom actions Яндекса (`Like Selected`, `actionUndoLike`), английские/русские регулярки — хрупко к смене версии/локали; нет работы с исключениями (реклама/радио/локальные треки).
3. Текст — внешние эвристические источники, без дискового кэша, без 25-секундного повтора; возможны неверные совпадения/отсутствие текста; качество ниже штатного Яндекса.
4. Нужен живой фоновый процесс (NotificationListener + `MediaSession`); при убийстве процесса мост «падает» (`origin-ghost-player/DEV.md:77-79` про похожую проблему: без unrestricted background OriginOS убивает мост при выключенном экране).
5. Прятанье уведомления Яндекса — только `snoozeNotification` на 20 мин + ручной совет; на некоторых прошивках `snoozeNotification` может не сработать (`hideFailed`).
6. Package-clone: конфликт с настоящими приложениями (Apple Music/Kuwo/Kugou/HiBy/Baidu Maps), подпись/обновления, «Fake app» предупреждение vivo для `baidu`-варианта (`ym-plus/README.md:81,85`).
7. `mediaId` синтетический (`ym:<hash>`), не совпадает с id Яндекса; `sessionActivity` берётся у Яндекса, но см. 4.4 (OriginPlayer может игнорировать `sessionActivity`).
8. `Lyrics.find` блокирует один фоновый поток на трек (до 6–8 с таймаутов × 3 источника), при быстрой смене треков запросы не отменяются (только результат отбрасывается).

### 3.8 Что из ym-plus переиспользовать, а что нет

| Приём ym-plus | В наш LSPosed-мод / патч Яндекса? | Комментарий |
|---|---|---|
| Package-clone (`apple`/`hiby`/`kuwo`/`kugou`/`baidu`) | **Нет** | LSPosed снимает whitelist в `musicwidgetmix`; клон ломает аккаунт/сервисы/подпись/обновления и конфликтует с донором (`vivo-protocol-spec.md:426,540`) |
| Отдельное приложение-мост с зеркальной `MediaSession` | **Нет как основной путь** | В LSPosed-модуле мы работаем внутри процесса Яндекса и можем использовать его настоящую сессию; мост — только fallback-идея (см. fallback-стратегии в 4.4) |
| `BrowserService` с action `com.vivo.musicwidgetmix.support.service` и пустым `onLoadChildren` | **Частично** | Подтверждает, что vivo вызывает `onGetRoot` и подключается к MediaBrowser; пустой `onLoadChildren` нам не подходит |
| `support_event=95` | **Нет** | Нужен `4095L` (иначе нет repeat и трёх кнопок списков) |
| Определение лайка по custom actions (`actionLike`/`actionUndoLike`) + оптимистичный `pendingLike` на 5 с + fallback `setRating(heart)` | **Да, как fallback/для диагностики** | В процессе Яндекса приоритетнее его собственные команды `ru.yandex.music.action.ADD_LIKE`/`REMOVE_LIKE` (`mpm.java:32-33`, `qwm.java:47-52`) или внутренний сценарий лайка; паттерны ym-plus — запасной вариант |
| `setRating` в обе стороны + `RATING` и `USER_RATING` + `setRatingType(RATING_HEART)` | **Да** | У Яндекса `RATING` (overallRating) — обязательный канал; `USER_RATING` не мешает |
| Текст: LRCLIB → Musixmatch → NetEase + `plausible`/`sameSong` + LRU + сброс пустой строкой | **Да, как fallback** | Если не удаётся получить штатный синхронный текст Яндекса (его `/lyrics`/кэш); проверять лицензионные ограничения и качество |
| `sendLyrics` (3 ключа с опечатками) и повтор при подключении | **Да** | Добавить 25-секундный тикер и дебаунс (см. 2.8) |
| `announce()` — `setActive(false)` → 120 мс → `setActive(true)` + pushState + resendLyrics | **Да** | Полезно, если после старта/рестарта процесса островок не подхватывает сессию |
| Копирование custom actions с фильтром `"stub"`, OR actions с SEEK/PLAY_PAUSE/SET_RATING | **Да (идея)** | Актуально для зеркальной сессии; в процессе Яндекса следить, чтобы его `PlaybackState.actions` не сужались |
| Уведомление моста `MediaStyle` + `snoozeNotification` | **Только как fallback** | Основное решение дубля — хук SystemUI (`supportPkgList`); snooze — если SystemUI-хук недоступен/не сработал |
| `LaunchActivity` по referrer | **Нет (не нужно)** | У Яндекса свой `MainScreenActivity` как `sessionActivity`; но знать про referrer/`key_launch_from` полезно для отладки кликов |
| `IslandMirror` (SuperX-уведомления) | **Нет для музыкальной карточки** | Другой протокол (уведомления, сцена `NAVIGATION`), без ❤️/зон текста/списков; отдельная фича «ЯМ Островок» |
| `SuperXGrant`/`setSuperXInfosSceneList`, keep-alive FGS + alarm, silent-blip AudioTrack | **Не для музыки** | Приёмы ghost-player/origin-isle для обхода whitelist по имени пакета и удержания процесса; нашей задаче не нужны (см. fallback-стратегии в 4.4) |

---

## 4. Практические рекомендации для нашего мода

### 4.1 Архитектура и scope

Один LSPosed-модуль (классический Xposed API или libxposed 102), scope:

| Пакет | Роль | Обязательность |
|---|---|---|
| `com.vivo.musicwidgetmix` | whitelist-хуки + (опционально) страховка на уровне `z2` | обязателен |
| `com.android.systemui` | скрытие дублирующего медиа-уведомления (`VivoNotiMixMusicController.inMixMusicWhitelist` / `supportPkgList`) | желателен |
| `ru.yandex.music` | правка `Media3LibraryService`/callback: `support_event`, `RATING`, custom layout, `onSetRating`, `lrc_change`, browse-дерево `vivomusicmix_*`, `onAddMediaItems`; при необходимости — нормализация `onBind` | обязателен для полноты (кроме «только обход + generic») |
| `com.vivo.systemuiplugin` | только если чиним `:island` (двойной островок/волна) | не обязателен |
| `system` / Shizuku | перезапуск процессов после Apply (как у OriTweaks) | не обязателен |

Два независимых уровня:
- **vivo-сторона** (этот документ, §1) — «пустить» Яндекс в островок и не дать задвоить уведомление;
- **яндекс-сторона** — привести содержимое сессии/библиотеки к протоколу `vivomusicmix` (см. `vivo-protocol-spec.md` §4, плюс находки 2.3).

### 4.2 Итоговый набор хуков в vivo-процессах (псевдокод)

```kotlin
// TARGET = "ru.yandex.music"; ANCHORS = setOf("com.android.bbkmusic", "com.netease.cloudmusic", "com.tencent.qqmusic")
// Все хуки — каждый в runCatching; классы — findClassIfExists; логировать install/skip в <dataDir>/cache/<mod>.log

fun installMusicWidgetMix(cl: ClassLoader) {
    // 1. resources: framework_support_list (6/7)
    runCatching {
        XposedHelpers.findAndHookMethod(Resources::class.java, "getStringArray", Int::class.javaPrimitiveType,
            object : XC_MethodHook() {
                override fun afterHookedMethod(p: MethodHookParam) {
                    val res = p.thisObject as Resources
                    val name = runCatching { res.getResourceName(p.args[0] as Int) }.getOrNull()
                    if (name != "com.vivo.musicwidgetmix:array/framework_support_list") return
                    val arr = (p.result as? Array<*>)?.filterIsInstance<String>() ?: return
                    if (TARGET !in arr) p.result = (arr + TARGET).toTypedArray()
                }
            })
    }

    // 2. utils.d: Z/W/e -> true, Y -> false (только для TARGET)
    val d = XposedHelpers.findClassIfExists("com.vivo.musicwidgetmix.utils.d", cl)
    d?.let {
        hookForceTrue(it, "Z", Context::class.java, String::class.java)   // after
        hookForceTrue(it, "W", Context::class.java, String::class.java)   // after
        hookForceFalse(it, "Y", Context::class.java, String::class.java)  // after
        hookForceTrueBefore(it, "e", Context::class.java, String::class.java) // before: return true
    }

    // 3. MusicWidgetMixService.n0(String) -> false (after)
    XposedHelpers.findClassIfExists("com.vivo.musicwidgetmix.service.MusicWidgetMixService", cl)?.let { svc ->
        runCatching {
            XposedHelpers.findAndHookMethod(svc, "n0", String::class.java, object : XC_MethodHook() {
                override fun afterHookedMethod(p: MethodHookParam) {
                    if (p.args[0] == TARGET && p.result == true) p.result = false
                }
            })
        }
    }

    // 4a. OriginOS 7: списки отображения x7.v0.d()/e() (и w6.v0), b() НЕ ТРОГАЕМ; возвращаем КОПИЮ
    for (holder in listOf("x7.v0", "w6.v0")) {
        val c = XposedHelpers.findClassIfExists(holder, cl) ?: continue
        for (m in listOf("d", "e")) runCatching {
            XposedHelpers.findAndHookMethod(c, m, appendTargetIfAnchorList)   // after; anchor-check + copy
        }
    }
    // 4b. OriginOS 7: MusicListUtils.s(...)
    XposedHelpers.findClassIfExists("com.vivo.musicwidgetmix.utils.MusicListUtils", cl)?.let { u ->
        runCatching { XposedHelpers.findAndHookMethod(u, "s", appendTargetIfAnchorList) }
    }
    // 4c. OriginOS 6: s4.m0.e()/d()/b()/c() — как IslandFix, но с anchor-check и копией
    XposedHelpers.findClassIfExists("s4.m0", cl)?.let { h ->
        for (m in listOf("e", "d", "b", "c")) runCatching {
            XposedHelpers.findAndHookMethod(h, m, appendTargetIfAnchorList)
        }
    }
}

val appendTargetIfAnchorList = object : XC_MethodHook() {
    override fun afterHookedMethod(p: MethodHookParam) {
        if (p.hasThrowable()) return
        val list = p.result as? List<*> ?: return
        if (list.none { it in ANCHORS } || TARGET in list) return
        p.result = ArrayList<Any?>(list).apply { add(TARGET) }   // оригинал (кэш системы) не мутируем
    }
}

fun installSystemUi(cl: ClassLoader) {
    // OriginOS 7 (и, если класс есть, 6): VivoNotiMixMusicController.inMixMusicWhitelist(int, String)
    val c = XposedHelpers.findClassIfExists(
        "com.vivo.systemui.plugin.notification.VivoNotiMixMusicController", cl) ?: return
    runCatching {
        XposedHelpers.findAndHookMethod(c, "inMixMusicWhitelist",
            Int::class.javaPrimitiveType, String::class.java, object : XC_MethodHook() {
                override fun beforeHookedMethod(p: MethodHookParam) {
                    if (p.args[1] != TARGET) return
                    val wl = runCatching {
                        XposedHelpers.getObjectField(p.thisObject, "supportPkgList") as? MutableList<String>
                    }.getOrNull() ?: return
                    if (wl.isNotEmpty() && TARGET !in wl) wl.add(TARGET)  // пустой = карточка выключена → не трогаем
                }
            })
    }
    // OriginOS 6: найти и хукать VivoMixMusicPlugin$Callback.mixMusicCallbackToQSCenter(int, ...) по коду 100
    // (сигнатуру снять по декомпиляции SystemUI 6; если класса нет — остаётся snooze-fallback)
}
```

**Диагностические хуки (включать флагом):** `d3.a(Context,int,String,c3$a)` after → лог класса контроллера для `ru.yandex.music`; `utils.p.s` / `utils.s.K` before → лог `title/duration/cover`; `MusicWidgetMixService.k1` before, `n0` before/after, `MusicWidgetMixService$j.run` before; `z2.Z(MediaMetadata)` before → лог `metadata` (есть ли `vivomusicmix.media.metadata.support_event`, `RATING`, `artworkUri`).

**Опциональная страховка на стороне `musicwidgetmix`** (если Яндекс-сторона где-то теряет поля, по образцу VTMUSIC):
- `c3.u()` after → `(result as Int) or 4095` для контроллера `ru.yandex.music`;
- `z2.e0(long)` after → `z2.a = z2.a or 4095`;
- `z2.b0()` / `z2.Z(MediaMetadata)` / `z2$b.onExtrasChanged(Bundle)` — по образцу `vtmusic/MusicWidgetMixHook.kt:204-294` (только если реально понадобится; основной путь — корректные метаданные/extras из процесса Яндекса);
- `c3.L(boolean)` / `c3.m()` — если решим поддержать generic-путь без кооперативного `support.service` (см. 4.4).

**Хуки в процессе `ru.yandex.music` (кратко, для полноты):**
- `MediaMetadata`/`Media3`: `support_event = 4095L` в `MediaMetadata.extras` при сборке метаданных (все пути: `wom`/`b01`/`q1n`-слой); `overallRating = HeartRating` при обновлении лайка; `setCustomLayout` с ❤️; `onSetRating` (обе перегрузки); `setSessionExtras` для `lrc_change` (смена трека — всегда, `lyric=""` при отсутствии; догрузка; тикер 25 с; дебаунс/дедуп, см. 2.8).
- Библиотека: подменить/обернуть `qwm.b` (корень), `qwm.e` (onGetItem/subscribe), `qwm.h` (onGetChildren) для `vivomusicmix_current_list|favorite_list|local_list` (+ опционально `playlist:<id>`); при необходимости `qwm.c` (onAddMediaItems), чтобы клик из списка запускал трек в плеере Яндекса. Хуки `qwm.a`/`o3n` не нужны, если подменённые методы сами отдают результат для `com.vivo.musicwidgetmix`.
- `onBind`: см. 4.4.

### 4.3 Что проверить на телефоне

**До/во время установки:**
```bash
adb shell getprop ro.vivo.os.build.display.id
adb shell dumpsys package com.vivo.musicwidgetmix | grep -E "versionName|versionCode"
adb shell dumpsys package ru.yandex.music | grep -B2 -A10 Media3LibraryService   # action'ы сервиса после патча манифеста
adb shell dumpsys media_session | grep -i -A6 yandex
```
- В логе модуля (`/data/user/0/com.vivo.musicwidgetmix/cache/<mod>.log` или logcat через LSPosed): какие хуки установились, какой держатель найден (`x7.v0`/`w6.v0`/`s4.m0`), какие геттеры/списки дополнены, был ли `n0 → false` и `controller z2|… created for ru.yandex.music`, дошло ли `metadata delivered`.
- **OriginOS 6 и 7 по отдельности** (или хотя бы зафиксировать, какая ветка на устройстве): имена `x7.v0`/`w6.v0`/`s4.m0`, наличие `utils.d.Z/W/Y/e`, `MusicListUtils.s`, `framework_support_list`.

**Сценарии:**
1. Островок/карточка появляется при воспроизведении в Яндекс Музыке; есть название, исполнитель, обложка (не однотонный placeholder), прогресс, play/pause/next/prev, seek, repeat (бит 128).
2. ❤️: клик на карточке → лайк в Яндексе; повторный клик → анлайк; лайк из UI Яндекса отражается на карточке; в `dumpsys media_session` у сессии Яндекса `RATING` (heart) и `extras` с `support_event`.
3. Текст: синхронный LRC на карточке; при переходе на трек без текста — исчезает (`lyric=""`); догрузка после старта трека; повтор через ≥25 с; быстрая смена 5–10 треков — текст всегда от текущего трека, обложка не «сваливается»; в логе одна отправка на трек (нет шторма).
4. Списки: нажать каждую из трёх кнопок; в логе Яндекса — какие `parentId` приходят (`onGetLibraryRoot`? `onGetItem`? `onGetChildren`? `onAddMediaItems`? `playFromMediaId`?), с какими `page/pageSize`; «Любимое» содержит онлайн-треки; клик по треку из каждого списка запускает его; холодный старт (Яндекс не играл): карточка → список → трек.
5. Дублирующее уведомление: при играющем Яндексе в шторке одна карточка (островок/пункт управления), а не две; проверить, что `supportPkgList` был непустым (иначе хук ничего не делает — это норма для выключенной карточки/overseas).
6. Перезапуск: `am force-stop com.vivo.musicwidgetmix` (или Apply в OriTweaks) → карточка восстанавливается; после перезагрузки/софт-ребута — тоже.
7. Регрессии: обычное воспроизведение в Яндексе, его уведомление/локскрин/Bluetooth/Android Auto (ветка `android_auto_allowed_callers` не сломана) работают; нет ANR/крашей в `musicwidgetmix`, `systemui`, `ru.yandex.music`.

**Полезные команды:**
```bash
adb shell dumpsys media_session | grep -i -A20 "ru.yandex.music"
adb shell dumpsys activity services com.vivo.musicwidgetmix | head -80
adb shell am force-stop com.vivo.musicwidgetmix   # перезапуск процесса после смены списков/хуков
adb shell am force-stop ru.yandex.music
adb logcat -d | grep -E "IslandFix|OriTweaks|VTMUSIC|<наш TAG>|MediaSession3Wrapper|Media3LibraryService|SessionCallback"
```

### 4.4 Риски и fallback

| Риск | Почему | Митигация / fallback |
|---|---|---|
| Обфускация/рефакторинг после обновления прошивки | Имена `s4.m0`, `x7.v0`, `utils.d`, `z2`, `n0` привязаны к версиям (`islandfix/plan.md:226`, `vtmusic/AGENTS.md:21`) | `findClassIfExists` + `try/catch` на каждый хук; probe-режим; при отсутствии классов — не падать, писать в лог; версионировать модуль |
| Случайно тронуть `x7.v0.b` / чёрные списки | Сломается создание `controller.z2` или поведение других функций | не хукать `b` на 7.x; anchor-check; копии вместо мутации; на 6.x `e/d/b/c` — только с якорями |
| `ALLOW_ALL` в `utils.d` | Снимает whitelist для всех, лишние побочки | только `pkg == "ru.yandex.music"` |
| SystemUI-хук не сработал / `supportPkgList` пуст | OriginOS 6 наполняет список через `mixMusicCallbackToQSCenter`; на overseas/выключенной карточке список пуст | не добавлять в пустой список; fallback: `snoozeNotification` на 15–20 мин из `NotificationListenerService` (как ym-plus) или ручное отключение уведомления Яндекса; на 6.x — хук `mixMusicCallbackToQSCenter` (код 100) |
| **Media3 `onBind` не принимает action `com.vivo.musicwidgetmix.support.service`** | `MediaLibraryService.onBind` обрабатывает только `androidx.media3.session.MediaLibraryService` (иначе → super), а `MediaSessionService.onBind` — только `androidx.media3.session.MediaSessionService` и `android.media.browse.MediaBrowserService`; для любого другого action возвращается `null` (`apktool/smali/androidx/media3/session/MediaLibraryService.smali:39-119`, `MediaSessionService.smali:813-918`). Framework `MediaBrowserService` (ym-plus) action не проверяет — поэтому у ym-plus работает, а у Media3-сервиса Яндекса может не работать | В процессе Яндекса: probe `onBind(Intent)` (лог action). Если vivo биндится с vivo-action — before-hook на `MediaSessionService.onBind`: подменить action на `android.media.browse.MediaBrowserService` (или в `MediaLibraryService.onBind` — на `androidx.media3.session.MediaLibraryService`), не меняя остальное. Проверить, каким action биндится vivo (в логе будет видно) |
| **Манифест Яндекса без vivo-action** | В `ya-manifest.xmltree.txt:791-802` у `Media3LibraryService` только два action; живой APK — split-бандл | Варианты: (а) патч манифеста (apktool/LSPatch/root-оверлей) — основной; (б) хук `PackageManager.queryIntentServices` в `com.vivo.musicwidgetmix` (или system_server), добавляющий `ResolveInfo` сервиса Яндекса; (в) вообще не идти в кооперативный путь — generic `z2` (ниже) |
| **Яндекс-библиотека закрыта для vivo** | `qwm.a` (`canBrowseCatalog`) true только для `android_auto_allowed_callers`; корни только `media_browser_root_id`/`media_suggested_browser_root_id` (`qwm.java:54-79,111-124`; `o3n.java:184-199`) | Подменять `qwm.b/e/h` (или соответствующие методы `MediaLibrarySession.Callback`) в процессе Яндекса; не полагаться на штатное дерево |
| `onAddMediaItems` не умеет треки из наших списков | Элементы из browse приходят без `localConfiguration`; сырой item роняет ExoPlayer (`vivo-protocol-spec.md:311,498`) | Отдавать `mediaId`, который понимает `qwm.c`/плеер Яндекса, или подменить `qwm.c` и вызывать внутренний сценарий воспроизведения; иначе failed future + лог |
| Яндекс-хуки по обфусцированным именам (`qwm`, `wom`, `b01`, `o3n`, `mpm`) | Имена меняются между версиями Яндекса | Искать по сигнатурам/строкам (`"SessionCallback"`, `"MediaSession3Wrapper"`, `"android_auto_allowed_callers"`, `"ru.yandex.music.action.ADD_LIKE"`, `"media_browser_root_id"`), а не только по именам |
| Шторм обложки / пропажа обложки | Карточка перекачивает обложку на каждое событие (`lyrics/card-cover.md:82-133`) | Дебаунс 600 мс, дедуп по подписи, «тихое окно» 1.5 с, не отправлять пустой `artworkUri`, ждать LRC до 4 с; один нормализатор URL |
| `TransactionTooLargeException` | Очередь с bitmap, огромный LRC, длинные списки | Без `artworkData` в очереди; LRC ≤ 64 КиБ; пагинация; только URL обложек |
| Пустой `Bundle` / неверные ключи | Стирает extras / vivo не понимает | Никогда не слать пустой `Bundle` в `setExtras`/`setSessionExtras` и пустые extras; ключи с опечатками `meida`/`meidia`; `support_event` — `Long` |
| Дублирование уведомлений | SystemUI-хук не покрывает overseas/6.x | см. строку про SystemUI; плюс: если патчим Яндекс — можно в его `MediaNotificationProvider`/уведомлении не показывать медиа-уведомление, когда островок активен (сложнее, не в v1) |
| Клик по карточке открывает не то | `origin-ghost-player/DEV.md:64-66`: OriginPlayer может игнорировать `sessionActivity` и открывать владельца сессии; для Яндекса владелец = Яндекс, так что ок; но проверить | У Яндекса уже есть `sessionActivity` на `MainScreenActivity` (`wom.java:71-73`); проверить клик с карточки/локскрина/статусбара |

**Fallback-стратегии по убыванию контроля:**
1. **Полный путь (рекомендуется):** манифест Яндекса + `onBind`-хук + хуки `qwm`/метаданных в процессе Яндекса + whitelist-хуки в `musicwidgetmix` + SystemUI-хук. Даёт все три списка, ❤️, текст и отсутствие дубля.
2. **Generic-путь (без кооперативного `support.service`):** не трогать манифест Яндекса и `onBind`; жить на generic-контроллере `z2` (как VTMUSIC): whitelist-хуки ①–④, `c3.u()`/`z2.a` с битами `8|64` (и, если повезёт, 256/512/1024), `c3.L`/`c3.m` + `z2$b.onExtrasChanged` для ❤️/текста (по образцу `vtmusic/MusicWidgetMixHook.kt:143-294`). Ограничения: списки в заметках описаны только для CooperateController, текст в generic-пути vivo сам не обрабатывает — VTMUSIC транслирует `extras` в `LrcUpdateEvent` через event bus (`xc.c`). Это меньше функций, но меньше точек отказа (и не нужен `onBind`-хук).
3. **Внешний мост (ym-plus как есть)** — если LSPosed недоступен/не хочется патчить Яндекс: отдельное приложение-клон (`apple` на global, `kuwo`/`kugou` на China) с ❤️ и текстом, но без списков/повтора и с ручным/`snooze` скрытием уведомления.
4. **Только «пустить» (IslandFix-минимум):** whitelist-хуки ①–④ без SystemUI и без правок Яндекса — островок покажет сессию Яндекса, базовые кнопки/прогресс, но без гарантированных ❤️/текста/списков и с дублем уведомления.

---

## 5. Итоговая сводка (что делать в первую очередь)

1. **`com.vivo.musicwidgetmix`:** `Resources.getStringArray` (`framework_support_list`), `utils.d.e` → `true` (и `Z/W` → `true`, `Y` → `false`), `MusicWidgetMixService.n0` → `false`; списки: на 7.x — `x7.v0.d/e` + `MusicListUtils.s` (копии, якоря, **без `x7.v0.b`**), на 6.x — `s4.m0.e/d/b/c` с якорями; всё только для `ru.yandex.music`, `findClassIfExists` + `try/catch`, логи в файл.
2. **`com.android.systemui`:** `VivoNotiMixMusicController.inMixMusicWhitelist` → дополнить непустой `supportPkgList`; на 6.x — `mixMusicCallbackToQSCenter(100)` или `snoozeNotification`-fallback.
3. **`ru.yandex.music`:** без правок здесь списки не заработают: `qwm` (`SessionCallback`) пускает в каталог только `android_auto_allowed_callers` и знает только `media_browser_root_id*`; нужно обслуживать `vivomusicmix_current_list|favorite_list|local_list` самим, плюс `support_event=4095L` (Long, в каждом обновлении), `overallRating`, `customLayout`/`onSetRating`, `lrc_change` (3 ключа с опечатками, 25 с, без пустого Bundle, с дебаунсом против шторма обложки), и проверить `onBind` с vivo-action (Media3 принимает только свои три action).
4. **Списки:** подтверждены только три фиксированных `parentId`; пользовательские плейлисты/вложенные папки — под вопросом (проверять логом); клик по треку идёт через `onAddMediaItems`/`resolveSongByMediaId` — главный риск.
5. **ym-plus:** полезны как fallback идеи лайка (custom actions + `pendingLike`), цепочка LRC-провайдеров, `announce()`, snooze-скрытие уведомления; бесполезны для списков, `support_event=95` недостаточен, package-clone в нашем моде не нужен.
