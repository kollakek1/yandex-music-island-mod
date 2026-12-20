# Карта хуков Media3-сессии Yandex Music (2026.12.2 #177gpr, versionCode 24026621) для OriginOS Island

Статический анализ APK `ru.yandex.music` (`base.apk`, 7 dex). Ничего не пересобиралось и не менялось вне `analysis/`.

**Обозначения путей**
- `J/` = `yandex-music-apk/decompiled/jadx/sources/`
- `S/` = `yandex-music-apk/decompiled/apktool/` (`smali`, `smali_classes2` … `smali_classes7`; обфусцированные классы лежат в корне dex-папок, а не в `defpackage`).

**Важно об устройстве кода:** Yandex собрал **собственный форк Media3 1.6.1** (в `j.java` лог `[AndroidXMedia3/1.6.1]`), прогнанный через R8 вместе с приложением. Поэтому классы Media3 лежат частью в `androidx.media3.session.*` (`MediaLibraryService`, `MediaSessionService`, `MediaSessionImpl` = `androidx.media3.session.j`), а частью — в `defpackage`/корне dex (`twm` = `MediaLibrarySession`-обёртка, `exm` = `MediaLibrarySessionImpl`, `zvm` = `MediaItem`, `ixm` = `MediaMetadata`, `wkk` = `LibraryResult`, `swm` = `LibraryParams`, `uvz` = `SessionCommand`, `s47` = `CommandButton`, `aki` = immutable `List`). Obfuscated-имена привязаны к версии; в конце раздела 7 — риски и способы привязки по сигнатурам/строкам.

---

## 0. Сводная таблица классов

| Класс (jadx / smali) | Роль | Ключевые поля |
|---|---|---|
| `com.yandex.music.shared.media.session.session.Media3LibraryService` (`S/smali/.../Media3LibraryService.smali`) | `MediaLibraryService`, единственный сервис сессии | `h:Ll1n` serviceComponent, `i:Lfom` componentConfiguration, `j:Ljr8` scope, `k:Z` (session started), static `n:Lfom` |
| `wom` (`S/smali/wom.smali`) | `MediaSession3Wrapper`: фабрика/держатель сессии | `a:Context`, `b:y0n`, `e:c2n`, `f:s3n`, `g:d230` (t1n), `i:lns` (`xls`), `j:tom` (фабрика `qwm`), `m:twm`, `q:qwm`, `o:e020`, `n:jr8` |
| `twm` (`S/smali_classes2/twm.smali`) | обёртка `MediaLibrarySession` (то, что возвращает `MediaLibraryService.onGetSession`) | `a:exm`; static `c:HashMap` (реестр сессий, ключ `""`) |
| `exm` (`S/smali_classes2/exm.smali`, extends `androidx.media3.session.j`) | `MediaLibrarySessionImpl` / `MediaSessionImpl` | `G:Ltwm`, `H:Lqwm` (callback), `I:Lqld` (legacy-обёртка `qwm`), `J/K:Lyvh` (subscriptions), `L:Z` |
| `qwm` (`S/smali_classes2/qwm.smali`) | Yandex `SessionCallback` (библиотека + custom commands + rating) | `a:lns`, `c/m:s3n`, `l:y0n`, `n:t1n`, `o:c2n`, `i:jr8` scope «SessionCallback», `p:volatile pwm` (последний поиск), `q`-related поля |
| `lns` (`S/smali/lns.smali`) | `SessionPlayerAdapter implements xls` (плеер для Media3-сессии) | `b:Looper` (Media3Looper), `j:uom` (session state applier), `u:yom` (Media3State), `t:jr8` scope |
| `yom` (`S/smali/yom.smali`) | снимок `Media3State` | `b/c:nwm` (timeline), `d:ixm` (playlist metadata), `e:tls` (player commands), `f:vvz` (session commands), `g:List<s47>` (command buttons), `h:Bundle` (session extras) |
| `zom` (`S/smali/zom.smali`) | корутинный редьюсер `epm` (`cpm`) → `yom`; создаёт `z0b0`/`nwm` | `n:Lnst`, `o:Lapm`, `p:Lvch` |
| `z0b0` (`S/smali_classes2/z0b0.smali`, music-ctor `(Landroid/content/Context;Lyj00;Ljom;Ldwm;Ldl00;Lven;Lmtm;)V`) | `mwm`: лениво строит `zvm` элемента очереди и кэширует | `a:int` (текущий индекс), `b:List` (треки), `c:awm`, `d:zvm[]` (кэш) |
| `nwm` (`S/smali/nwm.smali`, extends `w040`) | `Timeline` поверх `mwm` | `e:mwm` (= `z0b0`) |
| `ixm` (`S/smali/ixm.smali`) / `hxm` (`S/smali/hxm.smali`) | `MediaMetadata` / builder | `ixm.I:Bundle` — extras; `ixm.q/r:Boolean` — isBrowsable/isPlayable; `ixm.i/j:rhx` — рейтинги |
| `zvm` (`S/smali/zvm.smali`) | `MediaItem` | `a:String` mediaId, `b:vvm` localConfiguration, `c:uvm`, `d:ixm` metadata, `e:qvm`, `f:wvm` requestMetadata |
| `wkk` (`S/smali_classes2/wkk.smali`) | `LibraryResult` (code, type, value, params, error) | `a:int` code, `c:Object` value, `d:int` type (1 void, 2 item, 3 list, 4 error), `e:swm`, `f:iwz` |
| `swm` (`S/smali_classes2/swm.smali`) | `LibraryParams` | `a:Bundle` extras, `b` recent, `c` offline, `d` suggested |
| `pwm` (`S/smali/pwm.smali`) | `PreparedSearchResult(query, items)` | `a:String`, `b:aki` |
| `jom` (`S/smali_classes4/jom.smali`) | `Media3Rating(heartRating, likeState, likeSupport, dislikeSupport)` | `a:izh`, `b:aok`, `c:boolean`, `d:boolean` |
| `izh` (`S/smali_classes2/izh.smali`) / `aok` (`S/smali_classes4/aok.smali`) | `HeartRating` / `LIKED, NEUTRAL, DISLIKED` | `izh.b` = isRated, `izh.c` = isLiked (heart) |

---

## 1. `Media3LibraryService`: onCreate, создание сессии, где лежат `twm` и `qwm`

### 1.1 Жизненный цикл

`J/com/yandex/music/shared/media/session/session/Media3LibraryService.java`:

- Класс: `public final class Media3LibraryService extends MediaLibraryService` (строка 75).
- Поля (76–82):
  ```java
  public static final dom l = new dom();
  public static final int[] m = {126, 85, 79};
  public static volatile fom n;          // componentConfiguration (ставится в ca9.java:115/120)
  public l1n h;                          // serviceComponent (Dagger-компонент)
  public fom i;
  public final jr8 j = g09.I(vz8.b());   // scope сервиса
  public volatile boolean k;             // сессия инициализирована
  ```
- `onCreate()` (171–209): печатает `"onCreate()"`, `super.onCreate()`, если `n == null` → `stopSelf()`; иначе
  ```java
  this.i = fomVar;
  this.h = jva.B(fomVar);                // 182: serviceComponent
  ...
  vca0.w(this.j, null, j09.d, new eom(this, null, (byte) 0), 1);  // 203: корутина старта
  ```
- `eom.java` (case 0, строки 64–72): ждёт инициализацию (`l1n.b`), затем
  ```java
  this.l.k = true;        // 70
  this.l.o().a(this.l);   // 71 → wom.a(service), создаёт/возвращает twm
  ```
- `f(u0n)` (в smali метод `k(Lu0n;)Ltwm;` + bridge `f`; jadx 127–132):
  ```java
  if (g09.h0(this.j) && this.h != null && this.k) return o().a(this);
  return null;
  ```
  Это реализация `MediaLibraryService.onGetSession(ControllerInfo)`.
- `o()` (161–168): `return (wom) l1nVar.h.getValue();` — достаёт `wom` из `l1n.h` (d230).
- `onDestroy()` (212–294): останавливает `wom` (обнуляет `wom.m`, `wom.q`, вызывает `twm.k()` + `twm.f().a()`, `qwmVar.g()` на 280, чистит `cr0` кэши), `super.onDestroy()`.

Схема: `Service.onCreate` → `h = jva.B(i)` (`l1n`) → корутина `eom` → `o().a(this)` → `wom.a(MediaLibraryService)` → `b01` → `twm`/`exm`.

### 1.2 `wom.a(MediaLibraryService)` (J/defpackage/wom.java:59–122)

```java
public final twm a(MediaLibraryService mediaLibraryService) {
    djl.a(3, "MediaSession3Wrapper", "getOrCreateLibrarySession()", null);   // 61 — строка-якорь
    twm twmVar = this.m;
    if (twmVar != null) return twmVar;                                      // 62–65
    qwm qwmVar = (qwm) this.j.invoke();                                     // 66 — DI-фабрика qwm (tom case 0)
    this.q = qwmVar;                                                        // 67 — callback
    b01 b01Var = new b01(mediaLibraryService, this.i, qwmVar);              // 68 (b01.java:352–365)
    Intent action = new Intent(context, MainScreenActivity.class)
        .putExtra("need_expand", true)
        .addFlags(RemoteCameraConfig.Camera.BITRATE)                        // 0x10000000 FLAG_ACTIVITY_NEW_TASK?
        .setAction("ACTION_OPEN_PLAYER");                                   // 71–72
    b01Var.i(xpa.J0(action, context, 10501, 134217728));                    // 73 sessionActivity (requestCode 10501)
    b01Var.h(new aom(new xom()));                                           // 74 bitmap loader (ya4)
    b01Var.k(p77.f(new Pair("android.media.playback.ALWAYS_RESERVE_SPACE_FOR.ACTION_SKIP_TO_NEXT", TRUE),
                      new Pair("android.media.playback.ALWAYS_RESERVE_SPACE_FOR.ACTION_SKIP_TO_PREVIOUS", TRUE))); // 76
    twm twmVarD = b01Var.d();                                               // 77 → new twm(...) (b01.java:105–121)
    if (((t1n) this.g.getValue()) != null && gom.e) qld.U(twmVarD, new qld(qwmVar)); // 79–81
    this.m = twmVarD;                                                       // 82 — сессия
    this.o = g09.R(this.e.b, this.h, new wuk(this, twmVarD, (byte) 7));    // 83
    this.b.b = twmVarD;                                                     // 84 — y0n.b = twm
    t1n t1nVar = (t1n) this.g.getValue();                                   // 85
    if (t1nVar != null) {
        ve00 ve00Var = t1nVar.a;                                            // 87
        if (!this.p) { if (ve00Var.e == null) { ve00Var.e = g09.I(vz8.b); ... коллекторы ... } this.p = true; } // 89–115
        this.n = g09.I(...);                                                // 116
        g09.R(ve00Var.l, this.n, new pvi(twmVarD, (byte) 23));              // 118 — notifyChildrenChanged по ve00.l
    }
    ((po80) this.d.a.getValue()).a();                                       // 120
    return twmVarD;                                                         // 121
}
```

- `b01` (`J/defpackage/b01.java:352–365`): `a=service`, `b=xls`, `c=qwm`, `e=new Bundle()` (→ аргумент `bundle` в `twm`), `f=new Bundle()` (→ `bundle2`, потом `exm.E`), `h=i=j=mtx.e` (пустые списки commandButtons/customLayout). `d()` (105–121) вызывает `new twm(context, xls, pendingIntent, mtx, mtx, mtx, qwm, bundle, bundle2, ya4)`.
- `twm.<init>` (`twm.java:21–30`) регистрирует себя в `static HashMap c` под ключом `""` (`twm.java:24–27`) и создаёт `this.a = new exm(this, context, xls, ...)`.
- `exm.<init>` (`exm.java:30–37`) вызывает `super(...)` (`androidx/media3/session/j.java:132–178`): `j.e = qwm`, `j.k = twm`, `j.l = new Handler(looper)` (looper = `xls.W0()` = `lns.b` = Media3Looper), `j.E = bundle2`.

### 1.3 Где хранятся ссылки (карта доступа из хука)

| Что | Где лежит | Как достать из хука |
|---|---|---|
| `l1n` (serviceComponent) | `Media3LibraryService.h` | `XposedHelpers.getObjectField(service, "h")` (после `onCreate`) |
| `wom` | `l1n.h` (d230) | `((d230) getObjectField(service,"h")).h.getValue()` или `service.o()` (после `onCreate`) |
| `twm` (сессия) | `wom.m`; `wom.b.b` (`y0n.b`); `twm.a` у `exm`; `static twm.c` (`HashMap`, ключ `""`) | `getObjectField(wom,"m")`; `getObjectField(y0n,"b")`; `twm.a` из результата `wom.a`; `((HashMap)getStaticField(twm,"c")).get("")` / `twm.g(uri)` |
| `qwm` (callback) | `wom.q`; `exm.H` (`qwm`); `exm.I.a` (`qld(qwm)`); `j.e` | `getObjectField(wom,"q")`; `getObjectField(exm,"H")`; `getObjectField(getObjectField(exm,"I"),"a")` |
| `exm` | `twm.a` | `getObjectField(twm,"a")` |
| `xls` (player adapter `lns`) | `wom.i`; `twm.f()` | `getObjectField(wom,"i")` или `twm.f()` |
| `lns` (как `xls`) | там же | `twm.f()` → `u` = `yom` (Media3State), `j` = `uom` |
| `y0n` | `wom.b` | `y0n.b` = `twm`; `y0n.a(tze, u0n)` — обновление нотификации/кнопок |
| `Media3State` (`yom`) | `lns.u` | `getObjectField(lns,"u")` |
| контроллеры | `twm.a()` (= `exm.f()`) | `ArrayList<u0n>` |
| `qwm` scope | `qwm.i` (`jr8`) | — |

Дополнительно: `qld.U(twm, qld(qwm))` (`qld.java:131–133`) — это `twm.a.I = qld;` (`twm.a` = `exm`), используется **только** legacy-заглушкой `zwm.e(Bundle)` (`zwm.java:142–209`), которая через `this.m.I` (`exm.I`) читает `(qwm) qld.a` и вызывает `qwm.b(...)` при `onBind("android.media.browse.MediaBrowserService")`.

---

## 2. `twm` / `exm`: обёртка сессии, `setSessionExtras`, `setCustomLayout`, команды

### 2.1 Методы `twm` (J/defpackage/twm.java, S/smali_classes2/twm.smali)

| Метод (smali) | Что делает | Кто вызывает |
|---|---|---|
| `a()Ljava/util/ArrayList;` (47–49) | `this.a.f()` — список подключённых `u0n`-контроллеров | `uom.invoke`, `qwm` при обходе |
| `b()Lu0n;` (51–58) | контроллер `exmVar.x` / `z(x)` | — |
| `d()Lexm;` (64–66) | `exm` | — |
| `e()Landroid/os/IBinder;` (68–86) | лениво создаёт `zwm` (legacy `MediaBrowserService` stub) и возвращает его binder | `MediaSessionService.onBind("android.media.browse.MediaBrowserService")` |
| `f()Lxls;` (88–90) | `(xls) this.a.t.b` — `lns` | `exm.H`, `Media3LibraryService` |
| `k()V` (109–117) | удаляет сессию из `static twm.c` и вызывает `exm.y()` (release) | `Media3LibraryService.onDestroy` |
| `l(Lu0n;Lvvz;Ltls;)V` (119–137) | обновляет контроллеру доступные session/player commands + пересоздаёт `t0n` | `uom.invoke` (строка 58) |
| **`m(Ljava/util/List;)V` (139–145)** | **аналог `setCustomLayout`**: `aki = aki.r(list)`; `exm.D = aki`; `exm.C(aki)`; `exm.d(new e2n(aki, 0))` | `uom.invoke` (строка 62) при изменении списка кнопок |
| **`n(Landroid/os/Bundle;)V` (147–152)** | **аналог `setSessionExtras`**: `Bundle b2 = new Bundle(bundle); exm.E = b2; exm.d(new tum(b2))` | `uom.invoke` (строка 64) |

Детали `twm.m(List)`:
- элементы списка — `s47` (`CommandButton`, см. §6);
- `exm.C(aki)` (`androidx/media3/session/j.java:219–230`) пишет `z7t.f = aki`, пересобирает `z7t.d` (Bundle skip-флагов `ALWAYS_RESERVE_SPACE…`) и при изменении вызывает `((c1n) t1nVar.l.a).a.setExtras(this.t.d)` (framework MediaSession extras);
- `e2n(aki, 0).i(t0n, seq)` → `t0n.i(seq, list)` (`e2n.java:16–20`) — legacy-контроллерам `onCustomLayoutChanged`;
- Media3-контроллерам изменение лейаута уходит через `t2n`/`p4n` (в `t2n.h0(z7t)` / `j.C`).

Детали `twm.n(Bundle)`:
- `exm.E` — это `j.E` (session extras). При новом подключении контроллера `j.E` передаётся в `hg8.<init>(..., Bundle, ...)` (`r4a.smali:2395` → `hg8`), т.е. новые подключения получают extras.
- `exm.d(new tum(b2))` (`j.c`, `androidx/media3/session/j.java:317–339`) вызывает `tum.i(t0n, seq)` → `t0n.p(seq, bundle)` (`tum.java:11–13`) — legacy-контроллерам `onExtrasChanged`.
- **Не подтверждено по коду**, что `twm.n()` обновляет `sessionExtras` уже подключённому Media3-контроллеру (в отличие от legacy `t0n.p`); проверять на устройстве (`dumpsys media_session` / `MediaController.getSessionExtras`). Для `lrc_change`/`extras` в эталоне (`PlayerService.kt`) используется штатный `MediaSession.setSessionExtras`.

### 2.2 `exm` (`MediaLibrarySessionImpl`) и кто вызывает `twm.m/n`

- `exm extends androidx.media3.session.j` (`MediaSessionImpl`). Поля: `G=twm`, `H=qwm`, `I=qld(qwm)`, `J,K:yvh` (подписки), `L=true`.
- Методы `exm.H/I/J/K/L` — обработчики library-вызовов (`p4n`/`MediaSessionStub`):
  - `I(u0n, swm)` — `onGetLibraryRoot` (`m8l.java:243–244`, `exm.java:213–224`);
  - `H(u0n, String, int, swm)` — `onGetChildren` (`g4a.smali:680`, `exm.java:130–211`);
  - `J(u0n, String, swm)` — subscribe для Media3-контроллера (`exm.java:226–236`), `K(u0n, String, swm)` — subscribe для legacy (`exm.java:238–250`, см. §3);
  - `L(u0n, String)` — getItem/unsubscribe no-op (`exm.java:252–258`).
- Поток обновлений состояния: `hns.emit(yom)` (`hns.java:20–100`) →
  ```java
  if (... tls/vvz/list changed ...)
      lnsVar.j.invoke(tlsVar2, vvzVar, list, yomVar.h);   // hns.java:51 → uom.invoke
  ```
  `uom.invoke(tls, vvz, List list, Bundle bundle)` (`uom.java:22–64`):
  - для каждого контроллера, у которого изменились команды/лейаут/подписки, вызывает `twm.l(u0n, n1b.V(vvz, ...), tls)`;
  - если `list` изменился (сравнение `Intrinsics.e(this.a, list)`), вызывает **`twm.m(list)`** (строка 62);
  - всегда вызывает **`twm.n(bundle)`** (строка 64).

`lns.u` (`yom`) — источник для `uom`; `lns.W()` возвращает `yom.c` (`nwm` timeline), `lns.L0()` — текущий `zvm` из `yom.b`, `lns.H0()` — текущий `ixm` (см. §4).

### 2.3 Поток

- `Media3Looper`: `wom.java:43–54` — `HandlerThread("Music:Media3Looper", -16)`; `this.b = looper` у `lns`; `j.l = new Handler(looper)` — **`exm.l` (public final Handler) — это handler сессионного потока**.
- `twm.m`, `twm.n`, `twm.l`, `j.C`, `j.B`, `j.org` рассчитаны на вызов из Media3-потока. Из LSPosed-хука:
  ```java
  Handler h = (Handler) XposedHelpers.getObjectField(exm, "l");
  h.post(() -> XposedHelpers.callMethod(twm, "n", extrasBundle));
  ```
  (или `callMethod(twm, "m", newList)`). `twm.n` сам копирует Bundle (`new Bundle(bundle)`), но `Bundle` должен содержать только поддерживаемые типы (см. риски).
- Хуки на `ixm.<init>`, `z0b0.l` могут выполняться не в Media3-потоке (main/ExoPlayer/DefaultDispatcher) — не трогать UI и общие коллекции без синхронизации.

---

## 3. Callback `qwm`: соответствие методам Media3, browse-дерево, mediaId

### 3.1 Методы `qwm` (J/defpackage/qwm.java, S/smali_classes2/qwm.smali)

| Метод (smali descriptor) | Назначение (подтверждено вызовом) | Аргументы / возврат |
|---|---|---|
| `a(Lu0n;)Z` (247) | **гейт доступа** контроллера: `t1n.a(uid, pkg).d` (см. 3.2) | `u0n` → boolean |
| `b(Lu0n;Lswm;)Lwkk;` (296) | `onGetLibraryRoot`: если `!a(u0n)` → `wkk.b(-6)`; иначе `ve00.a(str)` (@`media_browser_root_id` / `media_suggested_browser_root_id`, выбор по `swm.d`) → `new wkk(0, now, swm2, null, zvm, 2)` | вызывается из `exm.I` (223) и legacy `zwm.e` (170) |
| `c(Ltwm;Lu0n;Ljava/util/List;)Lu1l;` (454) | `onAddMediaItems`: лог `"onAddMediaItems(...)"`, отменяет прошлую `kla`-job (`this.j`), запускает `v7j(list, this, cont, 25)` в scope `i`, возвращает future (`p1b.u`) | вызывается из `j.w` (`androidx/media3/session/j.java:671–677`) |
| `d(Ltwm;Lu0n;Luvz;Landroid/os/Bundle;)Lvlj;` (591) | `onCustomCommand`: лог `"onCustomCommand(...)"`; запускает `zrz(ovz, uvz, u0n, twm, null, 1)` в scope `i`; возвращает future `vlj` (`p1b.u`) | вызывается из `j.x` (697) и `m8l.u` (263) |
| `e(Ltwm;Lu0n;Ljava/lang/String;)Lkji;` (730) | `onGetItem`-подобный резолв id: если `str` == `media_browser_root_id` или `media_suggested_browser_root_id` → `ve00.a(str).a` (`zvm`); иначе `wkk.b(-3)` | вызывается из `exm.K` (247, legacy subscribe) и напрямую из `p4n` для getItem (см. 3.3) |
| `f(Ltwm;Lu0n;)Lu1l;` (924) | `onPlaybackResumption`: если `!((Boolean) this.e.invoke())` → `UnsupportedOperationException` в future; лог `"onPlaybackResumption(...)"`; запускает `uzv(this, null, 26)` в scope `i` | вызывается из `exm.H` для `androidx.media3.session.recent.root` при `t.c()==1` (exm.java:146–157) |
| `g()V` (1079) | `g09.Q(this.i, null)` — отмена scope `"SessionCallback"` | `Media3LibraryService.onDestroy` (280) |
| `h(Lpwm;IILswm;)Lwkk;` (1098) | пагинация **результатов поиска**: `i3 = page*pageSize`; если `i3 >= items.size()` → пустой список, иначе `aki.r(items.subList(i3, min(pageSize+i3, size)))` → `wkk.c(..., swm)` | `ytm.u` (69) и `ed.invoke` (72), только при `qwm.p.a == query` / после `ta1.z` |
| `static i(Lrhx;Landroid/os/Bundle;)Luvz;` (173) | `onSetRating` → custom command: если `rating instanceof izh` → `izh.c ? new uvz(bundle, mpm.ADD_LIKE.a) : new uvz(bundle, mpm.REMOVE_LIKE.a)`; иной тип → `null` | `m8l.u` (262), `j.x` (691) |

Важные детали:
- `qwm.b` (`qwm.java:63–79`) всегда проверяет `a(u0n)`; `qwm.e` — **нет**; `qwm.c`/`qwm.d` — **нет**; `exm.H` проверяет `qwm.a(u0nZ)` для всех parentId кроме `"androidx.media3.session.recent.root"` (`exm.java:177`); `exm.J` проверяет `a`; `exm.K` проверяет через `qwm.e`? нет, `exm.K` сам не проверяет `a`, но `qwm.e` тоже не проверяет; `exm.I` → `qwm.b` проверяет.
- `wkk.b(i)` (`wkk.java:130–133`): `new iwz("no error message provided", i, Bundle.EMPTY)` → `wkk(code=i, type=4)`. Коды: `-1`, `-3`, `-6`, `-102` (и др.); `0` — успех. `wkk` type: 1 = void, 2 = item (`c=zvm`), 3 = list (`c=aki`), 4 = error (`f=iwz`).
- `qwm.i` кладёт `Bundle` в `uvz.c` (копия `new Bundle(bundle)` в `uvz(Bundle,String)`, `uvz.java`).

### 3.2 Критично: `qwm.a(u0n)` — allowlist вызывающих (Android Auto XML)

`qwm.a` (`qwm.java:54–60`):
```java
String strC = u0nVar.c();      // packageName
int iD = u0nVar.d();           // uid
u0nVar.b();
return this.n.a(iD, strC).d;   // t1n.a(uid, pkg) → j76.d
```
- `t1n.a(int, String)` (`t1n.java:21–26`) → `o3n.a(uid, pkg)` (`o3n.java:92+`) → `a75` → `k76` → `j76`; `j76.d` = `a75.a()` = **`canBrowseCatalog`**.
- `o3n.a` (`o3n.java:92–245`) читает `res/xml/android_auto_allowed_callers.xml` (`this.b`), проверяет подпись пакета (SHA-256) и возвращает `canBrowseCatalog=true` **только** для `"caller in allow list"`. Для `own app` (myUid), `system` (uid 1000), platform-signed, `MEDIA_CONTENT_CONTROL`, `BIND_NOTIFICATION_LISTENER_SERVICE` — `isVerified=true`, но `canBrowseCatalog=false`.
- Содержимое `yandex-music-apk/decompiled/apktool/res/xml/android_auto_allowed_callers.xml`: `com.google.android.projection.gearhead` (Android Auto), `com.google.android.wearable.app`, `com.google.android.autosimulator`, `com.google.android.googlequicksearchbox`, `com.google.android.carassistant`, `com.yandex.music.sdk.demo`. **Пакетов vivo там нет.**
- Следствие: для контроллера `com.vivo.musicwidgetmix` (и любого не-allowed) `qwm.a` = `false` → `onGetLibraryRoot` (`qwm.b`) вернёт `wkk.b(-6)`, `onGetChildren` (`exm.H`) вернёт `wkk.b(-6)`, `onSubscribe` (`exm.J`) вернёт `wkk.b(-6)` (а legacy `exm.K`/`qwm.e` для не-корневых id вернёт `-3`). **Без обхода `qwm.a` (или хука `exm.H/I/J` + `qwm.b/e`) browse-дерево для vivo недоступно.**

### 3.3 Пути вызовов library-команд (из `p4n` = `MediaSessionStub`)

`J/defpackage/p4n.java` (binder `onTransact`):
- case `4001` → cmd `50000` → `m8l(swm, 15)` → `exm.I(u0n, swm)` = `onGetLibraryRoot` (`p4n.java:843–858`, `m8l.java:243–244`).
- case `4002` (`getItem`) → cmd `50004` → для одной ветки `exm.L(u0n, str)`, для другой (`x3n` default) напрямую `qwm.e(twm, u0n, str)` с обёрткой `dxm`/`cxm` (`p4n.java:860–905`).
- case `4003` (`getChildren`) → cmd `50003` → `g4a` → `exm.H(u0n, parentId, page, pageSize, swm)` (`p4n.java:907–921`).
- case `4004` (`getSearchResult(query, page, pageSize, params)`) → cmd `50006` → `ytm(page, pageSize, swm, query).u(...)` (`p4n.java:943–978`).
- case `4006` (`subscribe(parentId, params)`) → cmd `50001` → `d4n`: `exm.K` (legacy-ветка) или `exm.J` (Media3-ветка) (`p4n.java:980–1008`).
- case `4007` (`unsubscribe(parentId)`) → cmd `50002` → `x3n`: `exm.L` (legacy) или снова `qwm.e` + `dxm` (Media3) (`p4n.java:1009–1040`).
- Команда `40010` (`COMMAND_CODE_SESSION_SET_RATING`) → `k2n(string, rating, 5)` (с `mediaId`) → `j.x(u0n, mediaId, rating)`, либо `m8l(rating, 18)` (без `mediaId`) → `qwm.i → qwm.d` (`p4n.java:803–816`; `k2n.java:343–345`; `j.java:683–699`).

### 3.4 `exm.H` (onGetChildren) детально (`exm.java:130–211`)

```java
H(u0n u0nVar, String str, int i, int i2, swm swmVar) {
  if (str.equals("androidx.media3.session.recent.root")) {
     if (this.h.n == null) return error(-6);
     if (this.t.c() == 1) {            // t = z7t (player info), c() == 1 → есть поддержка resumption
        u1l f = qwm.f(twm, u0n);      // onPlaybackResumption
        f.addListener(... new ehl(a100, swm, 17), a0b.a); return a100;
     }
     return wkk.c(singletonList(item("androidx.media3.session.recent.item")), swm); // hxm.q=false, r=true
  }
  u0nZ = z(u0n);
  if (qwm.a(u0nZ)) {
     a100 a100Var3 = new a100();
     c8m c8mVar2 = new c8m(qwm, swmVar, a100Var3, 1);   // completion → wkk.c(list, swm) / error
     // лог "onGetChildren" в h2f, запоминает y0n.e = str
     ve00Var = qwm.n.a;  // t1n.a = ve00
     vca0.w(ve00Var.e, null, null, new zrz(ve00Var, str2, c8mVar2, null, 2), 3);  // корутина
  } else return error(-6);
  u1lVarC.addListener(new bxm(...), new cxm(...));
  return u1lVarC;
}
```

`zrz` (case 2, `S/smali_classes4/zrz.smali` ~9600–10450; jadx `zrz.java` не декомпилировал `invokeSuspend`):
1. `y03 = ve00.b()` (поле `ve00.c` → `y03`), `state = (rg8) ve00.g.getValue()` → `u2p`: `a` = `OFFLINE` (ordinal 0), `b` = `ONLINE` (ordinal 1).
2. Выбор списка:
   - `str == "media_suggested_browser_root_id"` → `y03.m(u2p, cont)`;
   - `str == "media_browser_root_id"` → `y03.j(u2p, cont)`;
   - иначе `u2p == OFFLINE` → `y03.e(str, cont)`, `u2p == ONLINE` → `y03.f(str, cont)`.
3. `list = result != null ? CollectionsKt.A0(result, 500) : null` (берётся максимум 500; page/pageSize не используются).
4. Смотрит `ve00.f` (`u420` со значением `re00`: `DEFAULT`, `NO_ERROR`, `AUTH_ERROR`, `NETWORK_ERROR`, `DATA_ERROR`): для `DEFAULT`/`NO_ERROR` → `c8m.invoke(list)`; при ошибках (`AUTH_ERROR` — дополнительно `c2n.a(lwz(...), -102)`) → `c8m.invoke(null)` → `wkk`-ошибка из `qwm.o.b` (`axm`: `new iwz(axm.b, axm.a, axm.c)`, иначе `new iwz(-1,"")`).
5. `c8m` case 1 (`c8m.java:239–252`): `list == null` → ошибка; иначе `wkk.c(aki.r(list), swmVar)`.

### 3.5 Что реально отдаёт дерево (`y03`, `px2`, `i03`, `tab_prefix_`)

`J/defpackage/y03.java` (репозиторий browse-дерева; `s3n.a` = `ta1`, `ve00.b()` = `y03`):

- **`y03.j(u2p, cont)` (`media_browser_root_id`)** — `y03.java:278–283` (в jadx тело не декомпилировано; по smali `S/smali/y03.smali:3079–3541`):
  - `OFFLINE` → `y03.k(cont)`; `ONLINE` → `y03.g(cont)`;
  - `g()` (`y03.java:148–188`): берёт `k43` из `h()` (табы), каждый `r830` → `new jky(null, "tab_prefix_"+r830.c(), r830.d())`;
  - `k()` (`y03.java:287–355`): `i()` → `k43`, для каждого таба URI иконки из `CoverPath`/`gr0` (`CarPlay_main`, `CarPlay_nonmusic`, `CarPlay_collection`, `CarPlay_kids`), mediaId тоже `"tab_prefix_"+tab.c()`;
  - затем каждый `jky` превращается в `zvm` через `ehl((byte) 12)`: `G(mediaId)`, `I(title)`, `F(iconUri)`, `q=TRUE` (browsable), `r=FALSE` (not playable) (`y03.smali` 3079–3541; `ehl.java:347–362, 444–450`; `ehl(byte) case 12` в `ehl.java:67–70`).
- **`y03.m(u2p, cont)` (`media_suggested_browser_root_id`)** — `y03.java:453–558`: берёт первый таб (из `this.o` или `i()`), затем `new d43(tab.c(), tab.a(), f43, false, 0)` → список элементов (контент таба).
- **`y03.e(str, cont)` (OFFLINE)** — `S/smali/y03.smali:268–2051` (jadx не декомпилировал): сравнивает `str` с `px2.a()` для 15 значений `px2` и возвращает списки из `wx2`/`f43`/`l43`; иначе вызывает `y03.o(str, cont)`; если и там `null` → `vee.a` (пустой список `kotlin.collections.EmptyList`).
- **`y03.f(str, cont)` (ONLINE)** — `S/smali/y03.smali:2052–2486`: если `str` начинается с `"tab_prefix_"` → `l43.a(str)` (обрезка префикса, иначе `"tab media id is corrupted"`), ищет таб `r830` с `id == tabId` в `y03.o` (`k43`) и вызывает `d43(tabId, tab.a(), f43, false, 0)`; иначе `y03.o(str, cont)`; иначе `vee.a`.
- **`y03.o(str, cont)`** (`y03.java:564–657`) — блоки скачанного: сравнивает `str` с `i03.*.a()` (14 значений `DOWNLOADED_*_MEDIA_ID` / `DOWNLOADED_*_BLOCK_MEDIA_ID`) и возвращает списки через `n13`/`h13`/`k13`/`m13`/`c4`; иначе `null`.

**Итог по mediaId дерева (штатные id Яндекса):**
- root/suggested: `media_browser_root_id`, `media_suggested_browser_root_id` (`qwm.b`, `qwm.e`, `ve00.a`; extras `CONTENT_STYLE_BROWSABLE_HINT=1`, `CONTENT_STYLE_PLAYABLE_HINT=1`, `hxm.q=TRUE, r=FALSE`);
- recent: `androidx.media3.session.recent.root`, `androidx.media3.session.recent.item` (захардкожены в `exm.H/F`);
- корневые дети — табы `tab_prefix_<tabId>` (id табов приходят с сервера; в коде видны `CarPlay_main`, `CarPlay_nonmusic`, `CarPlay_collection`, `CarPlay_kids`);
- collection-секции (только когда `OFFLINE`, `y03.e`): `px2` — `COLLECTION_ALL_PODCASTS_MEDIA_ID`, `COLLECTION_EPISODES_MEDIA_ID`, `COLLECTION_ALL_AUDIOBOOKS_MEDIA_ID`, `COLLECTION_CHAPTERS_MEDIA_ID`, `COLLECTION_KIDS_ALBUMS_MEDIA_ID`, `COLLECTION_KIDS_PLAYLISTS_MEDIA_ID`, `COLLECTION_KIDS_TRACKS_MEDIA_ID`, `COLLECTION_SECTIONS_ALBUMS_MEDIA_ID`, `COLLECTION_SECTIONS_PLAYLISTS_MEDIA_ID`, `COLLECTION_SECTIONS_PODCASTS_MEDIA_ID`, `COLLECTION_SECTIONS_BOOKS_MEDIA_ID`, `COLLECTION_SECTIONS_DOWNLOADED_MEDIA_ID`, `COLLECTION_SECTIONS_KIDS_MEDIA_ID`, `COLLECTION_FAVOURITE_ARTISTS`, `COLLECTION_FAVOURITE_PLAYLIST_PLAYABLE_MEDIA_ID`;
- скачанное (`y03.o`, в обеих ветках): `i03` — `DOWNLOADED_KIDS_ALBUMS_MEDIA_ID`, `DOWNLOADED_KIDS_PLAYLISTS_MEDIA_ID`, `DOWNLOADED_KIDS_TRACKS_MEDIA_ID`, `DOWNLOADED_ALL_PODCASTS_MEDIA_ID`, `DOWNLOADED_EPISODES_MEDIA_ID`, `DOWNLOADED_ALL_AUDIOBOOKS_MEDIA_ID`, `DOWNLOADED_CHAPTERS_MEDIA_ID`, `DOWNLOADED_KIDS_BLOCK_MEDIA_ID`, `DOWNLOADED_ARTISTS_BLOCK_MEDIA_ID`, `DOWNLOADED_AUDIOBOOKS_BLOCK_MEDIA_ID`, `DOWNLOADED_PODCASTS_BLOCK_MEDIA_ID`, `DOWNLOADED_ALBUMS_BLOCK_MEDIA_ID`, `DOWNLOADED_PLAYLISTS_BLOCK_MEDIA_ID`, `DOWNLOADED_TRACKS_BLOCK_MEDIA_ID`.

**Чего в штатном дереве НЕТ:**
- «Мне нравится» / список лайкнутых треков;
- список пользовательских плейлистов и `playlist_*` id (в `px2`/`i03` только плейлисты-секции и скачанные плейлисты, без id конкретного плейлиста);
- id отдельных треков (кроме mediaId, который возвращается в элементах блоков; см. `z0b0.l` — `u8s.b()`, и `hjk.k`).
- `qwm.e` (onGetItem) умеет отвечать **только** на два root-id; на `tab_prefix_*`, `COLLECTION_*`, `DOWNLOADED_*` и любые свои id возвращает `wkk.b(-3)`.

**Вывод:** переиспользовать штатные id для «Мне нравится»/пользовательских плейлистов нельзя — их просто нет в дереве; для `vivomusicmix_favorite_list`, `vivomusicmix_local_list`, `vivomusicmix_current_list` и своих плейлистов надо отдавать **свои элементы** (`zvm`) через хук `exm.H` (дети) и `qwm.e` (папки/элементы по id). Штатные id (`media_browser_root_id` / `tab_prefix_*` / `DOWNLOADED_*`) можно оставлять/дополнять, но `qwm.a` всё равно заблокирует их для vivo без обхода.

### 3.6 `qwm.h` и поиск (`ytm`, `ed`, `ta1`, `zrz`)

- `qwm.h(pwm, page, pageSize, swm)` вызывается **только** в поисковом пути:
  - `ytm.u(j, u0n, int)` (`ytm.java:46–85`, `p4n` cmd `50006`, транзакция `4004`): если `qwmVar.a(u0nZ)`; если `qwmVar.p != null && qwmVar.p.a.equals(str)` → `qwm.h(qwm.p, page, pageSize, swm)`; иначе запускает `krk(qwm, str, cont, 25)` (`krk.java:849–867`) → `s3n.a.z(str, zvm.g, cont)` (`ta1.z`).
  - `ta1.z(str, zvm, cont)` (`ta1.java:764–847`, smali `S/smali/ta1.smali`): `wwz.a(str, zvm.f.c, cont)` (Google Assistant search handler: `SessionGoogleAssistantSearchQueryHandler`, строка `"Error in Google Assistant search request"`), затем либо `ogx.j(pkh)`+`xxa.M(...)`, либо `cm(pkh, bjh)`; в конце `Collections.singletonList(zvm)` (`kotlin.collections.a.c`) — т.е. фактически возвращает `[переданный zvm]` (`zvm.g` — пустой элемент-заглушка), а поиск — побочный эффект.
  - `ed.invoke` (`ed.java:58–73`): по завершении `krk` строит `pwm = new pwm(str, aki.r(klaVar.O()))`, сохраняет `qwmVar.p = pwm`, вызывает `qwm.h(pwm, page, pageSize, swm)` → `a100.l(wkk)`.
- Значит `qwm.h` — это **пагинация кэшированного результата поиска**, а не основной onGetChildren. Основной onGetChildren — `exm.H`.

### 3.7 `qwm.c` (onAddMediaItems) — как Yandex резолвит чужие mediaId

`qwm.c` → `v7j` (case 25, `S/smali_classes6/v7j.smali:4165–6212`, метод `w`):
- берёт `item = list.firstOrNull()` и смотрит `zvm.f` (`wvm` requestMetadata: `a:Uri`, `b:String`, `c:Bundle`):
  1. если `wvm.b != null` (search query) → `ta1.z(wvm.b, item, cont)` (поиск через ассистента);
  2. иначе если `wvm.a != null` (`mediaUri`) → возвращает **исходный список без изменений** (`v7j.smali` ~4370–4400: `if-eqz v10, :cond_7 ... return list`);
  3. иначе парсит префиксы mediaId (строки в `v7j.w`):
     - `track_playable_base_prefix_<base> track_playable_content_id_<contentId>` (разделение по пробелу, до 4 частей; `m43(base, contentId, isNumeric)` → поиск в `cz2.a` `ConcurrentHashMap` по contentId; иначе `"track media id is corrupted"` / `"There are no tracks for such contentId"`);
     - `playlist_playable_prefix_`, `downloaded_playlist_playable_prefix_`;
     - `album_playable_prefix_`, `downloaded_album_playable_prefix_`;
     - `artist_playable_prefix_`, `downloaded_artist_playable_prefix_`;
     - `my_vibe_prefix_`, `my_vibe_seeds_prefix_`;
     - `uid_prefix_`, `kind_prefix`, `COLLECTION_FAVOURITE_PLAYLIST_PLAYABLE_MEDIA_ID`;
     - при несовпадении/ошибке → `vee.a` (**пустой список**, не pass-through).
- Следствие: свои `vivomusicmix_*` id в `onAddMediaItems` Yandex не резолвит (вернёт пустой список). Варианты: (а) в хуке `qwm.c` before подменить/дополнить список для своих id; (б) отдавать элементы с `wvm.a != null` (тогда `v7j.w` пропустит список как есть) **и** пригодным для ExoPlayer `localConfiguration` (`vvm`), иначе плеер не сможет воспроизвести; (в) для проигрывания реальных треков Яндекса — использовать штатные форматы id (`playlist_playable_prefix_`, `album_playable_prefix_`, `track_playable_base_prefix_...`) или подставлять реальные `zvm` из очереди/каталога.

---

## 4. Метаданные: `ixm`/`hxm`, `z0b0.l`, `lqe.f`, кэш и точка инжекта `support_event`

### 4.1 `hxm` → `ixm` (поля, подтверждённые конвертерами `hjk`)

`ixm(hxm)` (`ixm.java:123–256`) переносит поля 1:1, кроме `p/q` (нормализуются из `hxm.p/q/G`):

| `ixm` / `hxm` поле | Тип | Смысл (по `hjk.o`/`hjk.j`, `hjk.java:636–718, 208–359`) |
|---|---|---|
| `a` | CharSequence | `android.media.metadata.TITLE` (в `z0b0.l` = `fop.a`) |
| `e` | CharSequence | `DISPLAY_TITLE` (в `z0b0.l` тоже `fop.a`) |
| `f` | CharSequence | `DISPLAY_SUBTITLE` (в `z0b0.l` = `fop.b` subtitle) |
| `g` | CharSequence | `DISPLAY_DESCRIPTION` |
| `b` / `d` | CharSequence | `ARTIST` / `ALBUM_ARTIST` (в `z0b0.l` оба = `fop.d` artist) |
| `c` | CharSequence | `ALBUM` (в `z0b0.l` = `fop.c`) |
| `h` | Long | `DURATION` (мс), если не `-9223372036854775807` |
| `i` | rhx | **`USER_RATING`** в legacy-конвертере (`hjk.java:696–699`) |
| `j` | rhx | **`RATING`** в legacy-конвертере (`hjk.java:700–703`) |
| `k`/`l` | byte[] / Integer | artwork bytes/type (`hxm.b(byte[], Integer)`, `hxm.a(int,byte[])`) |
| `m` | Uri | `DISPLAY_ICON_URI`, `ALBUM_ART_URI`, `ART_URI` |
| `n,o,p` | Integer | track/disc/BT_FOLDER_TYPE (`p` → `android.media.metadata.BT_FOLDER_TYPE`) |
| `q` / `r` | Boolean | `isBrowsable` / `isPlayable` (обязательны для browse-результатов: `wkk.d` проверяет `q != null`, `r != null`, `wkk.java:143–151`; `hjk.a` ставит флаги MediaItem: bit0 browsable, bit1 playable) |
| `s..y` | Integer | прочие числовые поля (год и т.п.; `t` → `YEAR`) |
| `z..G` | CharSequence/Integer | прочие текстовые/числовые поля |
| **`H`** | Integer | `androidx.media3.session.EXTRAS_KEY_MEDIA_TYPE_COMPAT` (`hjk.o:704–706`); в `ixm` ещё участвует в нормализации `p/q` |
| **`I`** | **Bundle** | **extras метаданных** (в `hxm` это `H`; в `ixm` — `I`; в `c()` сериализуется под ключом `t0` = `"rs"`; `hjk.o:708–717` копирует из него в `MediaMetadataCompat` только `CharSequence`/`Byte`/`Short`/`Integer`/`Long` — **Boolean/Float теряются**) |
| `J` | aki | список строк (`CUSTOM_BROWSER_ACTION_ID_LIST`) |

Маппинг полей `ixm`↔`hxm`: `ixm.a..I` = `hxm.a..H` (с перестановкой `H/G/I`: `ixm.H = hxm.G`, `ixm.I = hxm.H`, `ixm.J = hxm.I`). В `ixm.a()` (355–393) обратная перестановка.

### 4.2 `lqe.f` — базовые extras (`lqe.java:51–76`)

```java
Bundle b = lqe.f(u8s u8sVar, fop fopVar) {
  if (ugf != null) { b.putLong("android.media.IS_EXPLICIT", 1L); b.putString("com.yandex.music.media.metadata.explicit_type", ugf.a); }
  b.putBoolean("com.yandex.music.media.metadata.seekable", zD);
  if (!zBooleanValue) b.putLong("com.yandex.music.media.metadata.duration", fopVar.f * 1000); // fop.f — секунды!
  b.putBoolean("com.yandex.music.media.metadata.is_podcast", zB);
  b.putBoolean("com.yandex.music.media.metadata.dynamic", zBooleanValue);
  b.putBoolean("com.yandex.music.media.metadata.live", zBooleanValue);
  b.putString("com.yandex.music.media.metadata.widget_control_type", nl80Var.name());
  b.putString("com.yandex.music.media.metadata.color_palette", str);
  return b;
}
```
`fop` (`fop.java:8–25`): `a=title, b=subtitle, c=album, d=artist, e=CoverMeta, f=durationSec`.

### 4.3 `z0b0.l(int)` — сборка элемента очереди/таймлайна (`S/smali_classes2/z0b0.smali`, `J/defpackage/z0b0.java:245–329`)

Music-конструктор: `public z0b0(Context context, yj00 yj00Var, jom jomVar, dwm dwmVar, dl00 dl00Var, ven venVar, mtm mtmVar)` (`z0b0.java:671–695`):
- `b = pmv.W(yj00)` — список `u8s` (треки очереди);
- `c = awm{ b=context, c=jom, d=dwm, e=mtm, f=List(u8s), a=smv.G(yj00) (текущий индекс), g=qld(dl00), h=lqe(jom, 21) }`;
- `d = new zvm[size]` — **кэш `zvm` по индексу** (изначально null);
- `a = size`.

`l(int i)` (`z0b0.java:245–329`, smali `z0b0.smali:...`):
```java
zvm[] cache = (zvm[]) this.d;
if (i < 0 || i >= ((List) this.b).size()) return null;
if (cache[i] != null) return cache[i];                 // 253–256 — кэш
awm awmVar = (awm) this.c;
u8s u8sVar = (u8s) awmVar.f.get(i);
boolean z = (i == awmVar.a);                           // текущий трек?
fop fopVar = (fop) tlv.E(u8sVar, awmVar.g);            // 260 — title/subtitle/album/artist/cover/duration
String path = fopVar.e.a.getPathForSize(np4.b(context)); // 263–266 — обложка под размер
Uri uri = Uri.parse(path);
ixm base = z ? (((dwm) awmVar.d).a != null ? ((dwm) awmVar.d).a : ixm.K) : ixm.K;  // 269–278
Bundle bundleF;
if (z) {
   bundleF = lqe.f(u8sVar, fopVar);
   jom jomVar = (jom) lqeVar.b;
   String likeState = jomVar.b.ordinal()==0 ? "liked" : (ordinal==1 ? "neutral" : "disliked"); // 282–296
   bundleF.putString("com.yandex.music.media.metadata.like_state", likeState);
   bundleF.putBoolean("com.yandex.music.media.metadata.like_support", jomVar.c);
   bundleF.putBoolean("com.yandex.music.media.metadata.dislike_support", jomVar.d);  // 297–299
} else {
   bundleF = lqe.f(u8sVar, fopVar);                    // 300–302 — без like_* и без рейтинга
}
hxm b = base.a();                                      // 303
b.e = fopVar.a; b.a = fopVar.a;                        // title
b.f = fopVar.b;                                        // subtitle
b.b = fopVar.d; b.c = fopVar.c; b.d = fopVar.d;        // artist / album / albumArtist
b.m = uri;                                             // artworkUri
if (z) b.i = ((jom) awmVar.c).a;                       // 313–315 — ВНИМАНИЕ: только .i (→ USER_RATING), .j не ставится
b.H = bundleF;                                         // 316 — extras
ixm meta = new ixm(b);
zvm item = new zvm(u8sVar.b(), new qvm(new ovm()), null, new uvm(new tvm()), meta, wvm.d); // 318–326
cache[i] = item;                                       // 327
return item;
```
**Что важно для нас:**
- `z0b0.l` **не выставляет `hxm.q`/`hxm.r`** (остаются `null`), поэтому такие `zvm` нельзя напрямую отдавать в `wkk.c` для browse-детей (`wkk.d` упадёт на проверке `q/r != null`); для browse-элементов надо строить свой `ixm` (или копию с `q=FALSE, r=TRUE`).
- `h` (durationMs) в `ixm` не заполняется — длительность лежит в extras (`com.yandex.music.media.metadata.duration`, мс), откуда её читает `nwm.q(zvm)` (`nwm.java:43–57`).
- рейтинг ставится **только для текущего элемента** и только в `hxm.i`; `hxm.j` остаётся `null`.
- `cache[i]` = сам `zvm`; extras Bundle у него новый (`bundleF`), поэтому его можно безопасно мутировать/копировать.
- при обновлении `jom` / `dwm` / `yj00` создаётся **новый** `z0b0` с пустым кэшем (см. 4.4), так что закэшированные `zvm` не «застревают» со старым лайком.

### 4.4 Кэш таймлайна: `vch`, `zom`, `nwm`

- `vch` (music-конструктор `vch(Context, dl00, ven, mtm)`, `vch.java:500–506`): `a=context, b=dl00, c=ven, d=mtm`; поля `e..h` — кэш: `e:nwm`, `f:yj00`, `g:jom`, `h:dwm` (в `zom.smali:302–399, 839–959`).
- `zom` (создаётся в `khg.smali:5652`, см. `S/smali/zom.smali`):
  - в каждом вызове получает `epm state` (`cpm` или `dpm`/`bpm`): `zom.smali:139–176, 399–446`;
  - если `vch.f == yj00 && vch.g == jom && vch.h == dwm` (сравнение `Intrinsics.e`, `zom.smali:302–330`) и `vch.e != null` → берёт готовый `nwm` из `vch.e`; иначе создаёт `new z0b0(context, yj00, jom, dwm, dl00, ven, mtm)` + `new nwm(z0b0)` и сохраняет в `vch.e`, `vch.f/g/h` (`zom.smali:839–959`);
  - возвращает новый `yom` (`Media3State`) — `new yom(position, internalTimeline, externalTimeline, playlistMetadata, commands, sessionCommands, commandButtons, sessionExtras, ...)` (`zom.smali` 2280–2345; `yom.java:56–101`).
- `nwm` (`nwm.java:10–124`, extends `w040` Timeline): `e = mwm` (`z0b0`); `h()=e.a()` размер; `m(i, v040, j)`/`f(i, t040, z)` вызывают `e.l(i)`; `q(zvm)` читает `zvm.d.I.getLong("com.yandex.music.media.metadata.duration")`.
- `lns` (`xls` для сессии):
  - `W()` → `this.u.c` (`yom.c` timeline) (`lns.java:377–379`);
  - `L0()` → текущий `zvm` из `this.u.b` (`yom.b`) (`lns.java:280–288`);
  - `H0()` → `L0() != null ? L0().d : ixm.K` (`lns.java:191–198`).

Итого: `z0b0.l` — единственный источник `zvm` для таймлайна очереди; при изменении лайка (`jom`) или `dwm` кэш `z0b0` пересоздаётся через `zom`.

### 4.5 Как метаданные попадают в framework `MediaSession` (legacy-путь)

1. `lns.H0()` / `z7t.t1()` (`z7t.java:968–970`: `return U0(18) ? H0() : ixm.K;`) — текущий `ixm` (из `z0b0.l` через `L0()`).
2. `r2n` (`J/defpackage/r2n.java:85–129, 436–450`): при обновлении метаданных `t2n` (legacy `MediaSession` stub) берёт `zvm r1 = z7t.r1()`, `ixm t1 = z7t.t1()`, вызывает **`hjk.o(ixm, mediaId, uri, duration, bitmap)`** → `MediaMetadataCompat`, затем `t2nVar.l.K(...)` (`j1n` → `MediaSessionCompat.setMetadata`).
3. `hjk.o` (`hjk.java:636–718`):
   - `ixm.a` → `TITLE`, `e` → `DISPLAY_TITLE`, `f` → `DISPLAY_SUBTITLE`, `g` → `DISPLAY_DESCRIPTION`, `b` → `ARTIST`, `c` → `ALBUM`, `d` → `ALBUM_ARTIST`, `t` → `YEAR`, `m` → `DISPLAY_ICON_URI`/`ALBUM_ART_URI`/`ART_URI`, `p` → `BT_FOLDER_TYPE`, `h` (или аргумент `j`) → `DURATION`;
   - **`ixm.i` → `USER_RATING`, `ixm.j` → `RATING`** (`hjk.java:696–703`);
   - `ixm.I` (extras) копируется целиком по ключам, **но только** `CharSequence` / `Byte` / `Short` / `Integer` / `Long` (`hjk.java:708–717`). `vivomusicmix.media.metadata.support_event` (Long) проходит; `Boolean`/`Float` (например `like_support`) — **не проходят** в framework extras.
4. `hjk.j(zvm, bitmap)` (`hjk.java:208–359`) для browse-элементов: `MediaDescriptionCompat(mediaId, title, subtitle, description, iconBitmap, iconUri, bundleCopyOfExtras, uri)` — extras копируются в `MediaDescriptionCompat.g` (+ `BT_FOLDER_TYPE`/`EXTRAS_KEY_MEDIA_TYPE_COMPAT`/`CUSTOM_BROWSER_ACTION_ID_LIST` при наличии); `hjk.a` (`hjk.java:41–50`) выставляет флаги `MediaBrowserCompat.MediaItem`: `ixm.q` → bit0 (browsable), `ixm.r` → bit1 (playable).

### 4.6 Где ещё создаются/меняются `ixm`/`zvm` (вне `z0b0.l`)

- `s9f` (ExoPlayer-обёртка, `s9f.java:30`): `l0:ixm` — метаданные от `cen.populateMediaMetadata(hxm)` (`p9f.java:66–77`, `s9f.java:848–861`); **`p1()`** (`s9f.java:2075–2223`) — итоговые «сейчас играет»:
  - если таймлайн пуст (`W().p()`), возвращает `l0`;
  - иначе берёт `zvm = W().m(v0(), ...).b`, копирует его `ixm` поверх `l0`: `a..h`, `i`/`j`, `m`, `q/r`, ..., **`Bundle bundle = ixmVar.I; if (bundle != null) hxmVarA.H = bundle;`** (`s9f.java:2215–2217`), `return new ixm(hxmVarA)`.
  - т.е. `support_event` из `ixm.I` элемента таймлайна попадает в `p1()` → `H0()` → `z7t.t1()` → `hjk.o` (и в `l0`, если таймлайн пуст — через хук `ixm.<init>` на `p9f`/`s9f`).
- `uua.z(zvm, String)` (`uua.java:2487–2500`): `bundle = ixm.I` (или новый), `putString("originalTrackId", str)`, `hxm.H = bundle`, `new ixm(hxm)`, `nvm.a()` → `zvm`; **extras сохраняются**.
- `shv.y` / `shv.z` (`shv.java:2535–2670`): `bundle = ixm.I` (или новый), `putString("codec", ...)`, `putInt("bitrate", ...)`, `hxm.H = bundle`, новый `ixm`, `zvm`; **extras сохраняются**.
- `shv.U` (`shv.java:479–507`): `zvm.c(uri)`/`new zvm("", qvm, vvm, uvm, ixm.K, wvm)` — служебные элементы с пустыми метаданными.
- `nwm.h` (`nwm.java:13–37, 100–108`): статический пустой `zvm("com.yandex.music.shared.media.session.common.state.MediaItemsTimeline", ..., ixm.K, ...)`; в `m/f` подставляется как fallback.
- `hjk.k/l/m/n` (`hjk.java:361–633`): обратные конвертеры legacy → `zvm`/`ixm` (для browse/контроллеров); `hjk.m` ставит `hxm.i = r(ratingCompat)` (по типу рейтинга), `q=false, r=true`, extras из `MediaDescriptionCompat.g`.
- `ehl` (`J/defpackage/ehl.java:60–70, 347–362, 444–458`): билдер для browse-элементов (`ehl((byte)12)`: `c=""` mediaId, `b=new hxm`; `G(str)`→mediaId, `I(CharSequence)`→`hxm.a`, `F(Uri)`→`hxm.m`, `D(Bundle)`→`hxm.H`, `h()`→`hxm`, `e()`→mediaId) — используется в `y03.j` (`g()`/`k()`).
- `y03.*` блоки (`d43`, `qx2`, `tx2`, `vx2`, `x33`, `c43`, `c4`, `k13`, `h13`, `m13`) — построение элементов табов/секций/блоков/скачанного (`ehl`, `zvm`).
- `zvm.a()`/`nvm.a()` (`zvm.java:186–213`, `nvm.java`) — копирование/сериализация `zvm` (`nvm.k = ixm`); `zvm.e(Bundle)`/`zvm.b(Bundle)` — IPC-сериализация (ключи `"0".."5"`, `"rs"` для extras).

### 4.7 Инжект `support_event` без поломки кэша

**Рекомендуемая точка №1 (покрывает всё): hook `ixm.<init>(Lhxm;)V` (before) — модификация builder'а `hxm` до создания `ixm`.**

Почему before, а не after:
- в `ixm` поля `final` (`I`, `q`, `r`, `i`, `j`), while `hxm` — публичный изменяемый builder; `ixm(hxm)` копирует `hxm.H → ixm.I`, `hxm.i → ixm.i`, `hxm.j → ixm.j`, `hxm.q/r → ixm.q/r`;
- наш хук вызывается для **всех** путей: `z0b0.l` (таймлайн/очередь), `y03`/`ehl` (browse), `p9f`/`s9f` (`l0`/`p1`), `uua.z`/`shv.y,z` (кодирование/треки), `hjk.m/n` (legacy→ixm), `zvm`/`nvm` при копировании.

Логика before-хука (`hxm` = `args[0]`):
1. **Только playable/не-папки и не пустая метадата:**
   - `r = hxm.r`; если `Boolean.FALSE.equals(r)` — это папка (`q=TRUE, r=FALSE`, как `ve00.a`/`y03.j`) → можно пропустить (или добавить, но в эталоне у папок `support_event` нет; лучше пропускать);
   - если `hxm.a == null && hxm.e == null && hxm.h == null && hxm.H == null && hxm.i == null && hxm.j == null` — это пустой builder (`ixm.K`) → пропустить, чтобы не «загрязнять» статический `ixm.K`;
   - иначе (в т.ч. `r == null` у `z0b0.l`, `r == TRUE` у обычных playable) — добавляем.
2. **Copy-on-write extras:**
   ```java
   Bundle old = (Bundle) XposedHelpers.getObjectField(hxm, "H");
   Bundle b = old != null ? new Bundle(old) : new Bundle();
   b.putLong("vivomusicmix.media.metadata.support_event", 4095L);   // строго Long!
   XposedHelpers.setObjectField(hxm, "H", b);
   ```
   Копия (`new Bundle(old)`) нужна, чтобы не мутировать общий Bundle, который может быть разделён с `dwm.a.I`, `s9f.l0.I` или другим `ixm` (в `ixm.a()`/`s9f.p1()` ссылка на Bundle копируется как есть). `putLong` идемпотентен (повторный вызов на уже содержащем ключ Bundle безвреден).
3. **Зеркалирование рейтинга для framework `RATING`:**
   ```java
   Object i = XposedHelpers.getObjectField(hxm, "i");   // rhx (izh HeartRating)
   Object j = XposedHelpers.getObjectField(hxm, "j");
   if (j == null && i != null) XposedHelpers.setObjectField(hxm, "j", i);
   ```
   Это закрывает квирк: `z0b0.l` пишет рейтинг только в `i` (`z0b0.java:314`), а `hjk.o` маппит `i → USER_RATING`, `j → RATING` (`hjk.java:696–703`); карточка читает framework `RATING`. Для `izh(false)` (снятый лайк: `b=true, c=false`) `hjk.s` даст `RatingCompat(1, 0.0f)` (rated heart=false), для `izh(true)` — `RatingCompat(1, 1.0f)`. Если `hxm.i` — не `izh` (другой рейтинг), зеркалирование всё равно безопасно (RatingCompat того же типа).
4. Не трогать `hxm.q/r` (кроме своих browse-элементов, см. §6): иначе можно сломать `wkk.d`/флаги.

**Точка №2 (fallback для уже закэшированных `zvm`, созданных до установки хука): hook `z0b0.l(I)Lzvm;` after.**
```java
if (result != null) {
   Object meta = XposedHelpers.getObjectField(result, "d");      // ixm
   Bundle b = (Bundle) XposedHelpers.getObjectField(meta, "I");
   if (b == null) { b = new Bundle(); XposedHelpers.setObjectField(meta, "I", b); } // поле final — см. риски
   if (!b.containsKey(KEY)) b.putLong(KEY, 4095L);                // мутация того же Bundle
}
```
Мутация `meta.I` на месте не меняет объект `zvm` и его кэш `z0b0.d[i]` (`z0b0.java:327`), поэтому кэш не ломается; `ixm.c()`, `hjk.o`, `s9f.p1()` читают тот же Bundle. Но это покрывает только `z0b0`, не `ehl`/`l0`; поэтому основной — хук `ixm.<init>`.

**Почему не ломается кэш и обновления:**
- `z0b0.d[i]` хранит готовый `zvm`; хук before на `ixm.<init>` срабатывает в момент первого `l(i)` (при создании `ixm`) → в кэш сразу попадает `zvm` с `support_event`.
- При смене лайка/метаданных `zom` создаёт новый `z0b0`/`nwm` (сравнение `vch.f/g/h`, `zom.smali:302–330, 839–959`) → новые `ixm` снова проходят хук.
- `uua.z`/`shv.y,z` берут `ixm.I` и добавляют ключи, не удаляя `support_event`; `s9f.p1()` переносит `ixm.I` в итоговый `ixm`; `hjk.o` копирует Long-extras в `MediaMetadataCompat`.
- Что не покрывается автоматически: `ixm`, созданные **до** установки хука (текущий `l0`, уже закэшированные `z0b0.d`, `zvm.g`/`ixm.K`), и `p9f/s9f` при пустом таймлайне, если метаданные не пересоздавались после хука. Для текущего трека достаточно либо дождаться `onMediaItemTransition`/обновления метаданных, либо в after-хуке `z0b0.l`/`p1`/`hjk.o` retrofit'нуть Bundle.

**Дополнительный fallback (если `ixm.<init>` не сработал / изменился): hook `hjk.o` (`MediaMetadataCompat o(ixm, String, Uri, long, Bitmap)`) after** — проверить `MediaMetadataCompat.a.getBundle("android.media.metadata.RATING")` и при отсутствии положить `RatingCompat` из `ixm.j`/`ixm.i`, а в extras — `support_event` Long. Но это только legacy-путь (не Media3-контроллеры), поэтому основной всё же `ixm.<init>`.

---

## 5. Лайк: от `onSetRating`/`onCustomCommand` до `jom`, метаданных и очереди

### 5.1 Вход: `onSetRating(HeartRating)` и `onCustomCommand`

- `p4n.java:803–816`: команда `40010` (`COMMAND_CODE_SESSION_SET_RATING`):
  - ветка с `mediaId`: `k2n(mediaId, rating, 5)` → `j.x(u0n, mediaId, rating)` (`k2n.java:343–345`, `j.java:683–699`):
    ```java
    uvz uvzVarI = qwm.i(rhxVar, p77.f(new Pair("com.yandex.music.session.MEDIA_ID", str)));
    if (uvzVarI == null) return lda.C(new yxz(-6));
    return qwmVar.d(twmVar, u0nVarZ, uvzVarI, Bundle.EMPTY);
    ```
  - ветка без `mediaId`: `m8l(rating, 18).u(j, u0n, obj)` (`m8l.java:238–265`): `qwm.i(rating, Bundle.EMPTY)` → `qwm.d(twm, u0nZ, uvz, Bundle.EMPTY)`.
- `qwm.i(rhx, Bundle)` (`qwm.java:47–52`):
  ```java
  if (rhxVar instanceof izh)
      return ((izh) rhxVar).c ? new uvz(bundle, mpm.ADD_LIKE.a) : new uvz(bundle, mpm.REMOVE_LIKE.a);
  return null;   // не HeartRating → onSetRating вернёт ошибку -6
  ```
  `mpm.ADD_LIKE.a = "ru.yandex.music.action.ADD_LIKE"`, `mpm.REMOVE_LIKE.a = "ru.yandex.music.action.REMOVE_LIKE"` (`mpm.java:11–30`).
  `izh.c = true` — лайк (`HeartRating(true)`), `izh.c = false` — снятие/не лайк (`HeartRating(false)` или `new izh()`).
- `qwm.d` → `zrz` case 1 (`S/smali_classes4/zrz.smali` ~10455–10910):
  - берёт `yj00` из `ovz.b.d.getValue()` (если `tjs`), иначе null; если `yj00 == null || lda.B(yj00)` → возвращает `ovz.f` (`yxz(0)`, успех-пустышка? — при отсутствии очереди);
  - `tracks = pmv.W(yj00)`; `current = yj00.b()` (текущий `u8s`);
  - `mediaId = uvz.c.getString("com.yandex.music.session.MEDIA_ID")`;
  - если `tracks != null && mediaId != null` — ищет в `tracks` элемент с `u8s.b().equals(mediaId)` → `target`, иначе `target = current`;
  - вызывает `ovz.b(uvz, yj00, current, target, u0n, cont)`; если результат `== ovz.f` (успех) — возвращает; иначе вызывает `ovz.c(twm.f(), uvz, yj00, u0n, cont)` (обработка `ve9`-команд).

### 5.2 `ovz.b` — команды `mpm` (`S/smali_classes4/ovz.smali:257–807`)

`mpm` (`mpm.java`): `PLAY, PAUSE, PREVIOUS(REWIND), PREVIOUS_BLOCKED, PREVIOUS_PODCAST, NEXT(SKIP), NEXT_PODCAST, NEXT_BLOCKED, ADD_LIKE, REMOVE_LIKE, NO_LIKE, ADD_DISLIKE, REMOVE_DISLIKE, NO_DISLIKE, STOP`; `a = "ru.yandex.music.action." + name`.
Свитч по `jvz.a[ordinal]` (`jvz.java:8–45`): `1=ADD_LIKE, 2=ADD_DISLIKE, 3=REMOVE_LIKE, 4=REMOVE_DISLIKE, 5=PREVIOUS_PODCAST, 6=NEXT_PODCAST`.

| Команда | Проверка | Действие | Уведомление (`y0n.a(tze, u0n)`) | Ошибка |
|---|---|---|---|---|
| `ADD_LIKE` (pswitch_5) | `p3 != null && ovz.e(p3, yj00)` | `y2n.d(p3)` | `tze.f` (**Like**?) / см. ниже | `ovz.h` = `yxz(-6)` |
| `ADD_DISLIKE` (pswitch_4) | `p3 != null && ovz.d(p3)` | `y2n.e(p3)` | `tze.h` | `ovz.h` |
| `REMOVE_LIKE` (pswitch_3) | `p3 != null && ovz.e(p3, yj00)` | `y2n.b(p3)` | `tze.g` | `ovz.h` |
| `REMOVE_DISLIKE` (pswitch_2) | `p3 != null && ovz.d(p3)` | `y2n.b(p3)` | `tze.i` | `ovz.h` |
| `PREVIOUS_PODCAST` (pswitch_1) | `p4 != null` | `ovz.f(p4, -15000ms)` | `tze.A` | `ovz.h` |
| `NEXT_PODCAST` (pswitch_0) | `p4 != null` | `ovz.f(p4, +30000ms)` | `tze.z` | `ovz.h` |
| иначе | — | — | — | `ovz.g` = `yxz(-2)` |

- `ovz.e(u8s, yj00)` (`ovz.java` last lines): `yj00 != null && ((Boolean) uqv.p(yj00, j0b.m)).booleanValue() && this.a.f(u8s)`.
- `ovz.d(u8s)`: `((Boolean) tlv.E(u8s, fxu.g)).booleanValue() && this.a.c(u8s)`.
- `ovz.f(u8s, j, cont)`: если `!aqv.D((l9s) tlv.E(u8s, iza0.u))` → `this.h` (`yxz(-6)`), иначе `this.i.q(new qat(...))`.
- `ovz.f = new yxz(0)` (успех), `g = new yxz(-2)`, `h = new yxz(-6)` (`ovz.java:18–26`).
- Сопоставление `tze`: `tze.Like("like")`, `Unlike("unlike")`, `Dislike("dislike")`, `Undislike("undislike")` (`tze.java`). Для `ADD_LIKE` используется `tze.f` (в enum это, судя по порядку, Like), `REMOVE_LIKE` — `tze.g` (Unlike), `ADD_DISLIKE` — `tze.h` (Dislike), `REMOVE_DISLIKE` — `tze.i` (Undislike), `NEXT_PODCAST` — `tze.z`, `PREVIOUS_PODCAST` — `tze.A` (по позиции в enum; имена полей `f/g/h/i/z/A` подтверждены в `ovz.smali`, семантика — по порядку значений `tze`).

### 5.3 `ovz.c` — команды `ve9` (custom layout buttons) (`ovz.smali:808–1782`)

`ve9` (`ve9.java`): `DISLIKE("actionDislike")`, `UNDO_DISLIKE("actionUndoDislike")`, `LIKE("actionLike")`, `UNDO_LIKE("actionUndoLike")`, `REPEAT("actionRepeat")`, `SHUFFLE("actionShuffle")`, `SEEK_FORWARD("seekForward")`, `SEEK_BACKWARD("seekBackward")`.
Свитч по `jvz.b[ordinal]` (`jvz.java:47–75`: ordinal 0..7 → 1..8):

| id (`ve9`) | Код ветки | Проверка | Действие (`mvz`/`cds`/`hx4`) | `tze` |
|---|---|---|---|---|
| `actionDislike` | `pswitch_11` | `v0 = yj00.b()`; `ovz.d(v0)` | `mvz(0)`: `y2n.e(v0)` | `tze.Dislike` |
| `actionUndoDislike` | `pswitch_10` | `ovz.d(v0)` | `mvz(1)`: `y2n.b(v0)` | `tze.Undislike` |
| `actionLike` | `pswitch_f` | `v0 = yj00.b()`; `ovz.e(v0, yj00)` | `mvz(2)`: `y2n.d(v0)` | `tze.Like` |
| `actionUndoLike` | `pswitch_e` | `ovz.e(v0, yj00)` | `mvz(3)`: `y2n.b(v0)` | `tze.Unlike` |
| `actionRepeat` | `pswitch_d` | — | `cds` (мутекс `l`) | — |
| `actionShuffle` | `pswitch_c` | — | `hx4` (мутекс `k`) | — |
| `seekForward` | `pswitch_b` | `v0 != null` | `ovz.f(v0, +30000ms)` | `tze.z` |
| `seekBackward` | `pswitch_a` | `v0 != null` | `ovz.f(v0, -15000ms)` | `tze.A` |
| неизвестно | `pswitch_9` | — | `foj.d()` (assert) | — |
| ошибка проверки | `pswitch_12` | — | возврат `ovz.h` (`yxz(-6)`) | — |

`mvz` (`mvz.java`) вызывает `ovzVar.a` (`y2n`) методы:
- case 0: `y2n.e(u8s)` + `tze.Dislike`;
- case 1: `y2n.b(u8s)` + `tze.Undislike`;
- case 2: `y2n.d(u8s)` + `tze.Like`;
- case 3: `y2n.b(u8s)` + `tze.Unlike`.

### 5.4 `y2n` → `lrk` / `ojr` — что реально происходит с лайком

- `y2n` (`y2n.java`): `a(u8s):b8g` (поток `aok`), `b(u8s)` (remove like/dislike → NEUTRAL), `c(u8s)` default true, `d(u8s)` (like → LIKED), `e(u8s)` (dislike → DISLIKED), `f(u8s)` default true.
- Реализации (`J/defpackage`):
  - `meo` (`meo.java`, `z2n.java` «Override(likes=...)»): `a→lrk.s(u8s)`, `b→lrk.w(u8s)`, `d→lrk.p(u8s)`, `e→lrk.a(u8s)`.
  - `ojr` (`ojr.java`): `a(u8s)` выбирает поток по типу сущности (`x6a.O(u8s)`: `v2n`→`oe00.a.g(trackId)` (трек), `w2n`→`oe00.e.d(albumId)`, `u2n`→`fwg.c(playlistId)`, null→`gz2(aok.b)`); `b→g(u8s, aok.b)`, `d→g(u8s, aok.a)`, `e→g(u8s, aok.c)`; `c/f(u8s) = x6a.O(u8s) != null`; `g()` при `aok.a` дергает `obk.invoke(x2n)` (аналитический callback) и запускает `njr` в scope (для `u2n` — `fwg.b/a` напрямую).
  - `vhk` (`vhk.java`): ленивый делегат к `ebi(a2n)`.
- `lrk` (`lrk.java`): `a()` строки 20–23 — dislike (`aia.x(u8s, new qld(this))`), `p()` 424–449 — like (`aia.x(u8s, new ioa(this, 24))`), `w()` 469–472 — unlike (`aia.x(u8s, new mpc(this, 21))`), `s()` 449–452 — поток `aok` (для `iza0.p` — `gz2(aok.b)`). Внутри `aia.x` обновляет стор (`b40`) и вызывает API; после обновления стора поток `s(u8s)` эмитит новый `aok`.

### 5.5 Как `aok` превращается в `jom`, `cpm`, метаданные и очередь

1. `mom`/`lom`: `mom.collect` (`mom.java`) → `new lom(collector, likeSupport, dislikeSupport)`; `lom.emit(aok)` (`lom.java:39`) → `new jom(new izh(aok == aok.a), aok, this.b, this.c)`.
   - `jom.a` = `izh` (HeartRating), `b` = `aok`, `c` = likeSupport, `d` = dislikeSupport (`jom.java:4–16`).
2. `sch` case 24 (`sch.java:993–1020`): для текущего playable `u8s`:
   ```java
   ps20 ps20Var = new ps20(a0w.y(scope.getCoroutineContext()));
   xk7Var.f = ps20Var;                  // Media3RatingScopedCache: job сбора
   ps20Var.w((jsj) xk7Var.c);           // jsj(1): при завершении (не CancellationException) чистит e/f/g
   boolean likeSupport = uqv.p(yj00, j0b.m) && y2n.f(u8s);
   boolean dislikeSupport = tlv.E(u8s, fxu.g) && y2n.c(u8s);
   mom momVar = new mom(y2n.a(u8s), likeSupport, dislikeSupport);
   vca0.D(momVar, scope, this);         // сбор до JOM
   ```
3. `xk7` (`xk7.java:291–297`): music-конструктор `xk7(jr8, y2n, nnl)`: `a=scope`, `b=y2n`, `c=new jsj(this,1)`, `d=new Media3RatingScopedCache$Media3RatingCancellationException("cancelled due to immediate switch to another playable")`; `reset()` (`xk7.java:263–271`) отменяет `ps20` и чистит `e/f/g`. При смене трека старый сбор отменяется.
4. `jpm` (`jpm.java:56–59`, case 0) собирает `new cpm(queueState, vds, uds, dwm, jom)` — `cpm.e = jom` (`cpm.java:13–16`). `cpm` реализует `epm`.
5. `zom` (`zom.smali:399–446`) читает `cpm`: `d()=yj00, c()=vds, b()=uds, a()=dwm, e()=jom`; сравнивает `vch.f/g/h` с `yj00/jom/dwm`; при отличии создаёт **новый `z0b0` + `nwm`** и сохраняет `vch.e/f/g/h` (`zom.smali:839–959`). Т.е. после лайка (`jom` изменился) таймлайн пересобирается с новым `izh` в `z0b0.l` (только для текущего элемента).
6. Новый `yom` уходит в `hns` (`hns.java:20–100`): обновляются таймлайн/текущий элемент/метаданные у `vls` (`vlsVar.V/M/T`, строки 139–152) и вызывается `uom.invoke` → `twm.n/m/l` (session extras/custom layout/commands).
7. Для framework `MediaSession`: `z7t.t1()` → `H0()` → `p1()`/`l0` → `r2n` → `hjk.o` → `MediaMetadataCompat` → `t2n.l.K(...)` (`setMetadata`). Т.е. после обновления `z0b0`/`p1` метаданные переотправляются, **но** `RATING` в framework попадёт только если заполнен `ixm.j` (см. 4.5 и 5.6).

### 5.6 Итог по лайку: работает ли уже `onSetRating(HeartRating)` и что докрутить

**Что уже есть в коде:**
- Путь `onSetRating(HeartRating)` реализован: `p4n` cmd `40010` → `j.x`/`m8l.u` → `qwm.i` (`izh.c ? ADD_LIKE : REMOVE_LIKE`) → `qwm.d` → `zrz` → `ovz.b` → `y2n.d/b` (`lrk.p/w`/`ojr.g`) → обновление стора `aok` → `lom`/`jom`.
- `setRating(mediaId, rating)` поддерживает таргетинг на элемент очереди по `com.yandex.music.session.MEDIA_ID` (в `zrz`).
- `Custom layout` кнопки у Яндекса уже есть: `psx.java:53–67` и `nt70.java:161–201` создают `uvz` с `"actionLike"`, `"actionUndoLike"`, `"actionDislike"`, `"actionUndoDislike"`, `"seekForward"`, `"seekBackward"`; `s47`-кнопки собираются из `uji`-слотов; `ovz.c` их обрабатывает.
- Yandex сам вызывает `notifyChildrenChanged` для id, которые эмитит его `ve00.l` (`pvi.java:224–247`, `u3a.java` → `t0n.s` → `lumi`/`l4n.G0` → `vum.G0`), но только для своих parentId; для `vivomusicmix_*` нужно уведомлять самостоятельно.

**Что нужно докрутить / проверить для карточки:**
1. **`RATING` в framework метаданных.** `z0b0.l` пишет `izh` только в `hxm.i` → `ixm.i`; `hjk.o` маппит `ixm.i` в `android.media.metadata.USER_RATING`, а `RATING` — в `ixm.j` (`hjk.java:696–703`), который никто не заполняет. Без зеркалирования `i → j` (хук `ixm.<init>`, §4.7) карточка, читающая `RATING`, будет видеть пустой рейтинг: сердечко не перекрасится / повторный клик снова пошлёт `HeartRating(true)`. Это **главный** вероятный дефект.
2. **`support_event=4095L`** в `MediaMetadata.extras` каждого playable-элемента (бит 64 — избранное; 256/512/1024 — списки; 8/16 — lyrics/прогресс) — хук `ixm.<init>`, §4.7.
3. **Custom layout с кнопкой избранного.** В эталоне (`vivo-miniplayer/.../PlayerService.kt:372–380`) это `CommandButton` с `SessionCommand(40010)` (`COMMAND_CODE_SESSION_SET_RATING`), а не `actionLike`. У Яндекса `s47` с `uvz(40010)` обработается тем же `p4n` cmd `40010` → `j.x`/`m8l.u`. Если штатный лейаут Яндекса не содержит кнопки с `40010` (его кнопки используют `ve9` custom ids), нужно добавить её хуком `twm.m(List)` (before, подменить/дополнить список `s47`). Вариант без `40010`: кнопка с `uvz("actionLike")` / `"actionUndoLike"` — карточка может слать custom command? Но стандартный протокол Vivo шлёт `setRating`, поэтому надёжнее `uvz(40010)`.
4. **Уведомление списка избранного.** После успешного `ovz.b` (ADD_LIKE/REMOVE_LIKE) вызвать `notifyChildrenChanged` для `vivomusicmix_favorite_list` (и `vivomusicmix_local_list` при необходимости) через `exm.c(controller, callback)` → `t0n.s(seq, count, params, parentId)`; см. §6.
5. **Гард лайка `ovz.e`.** Для `ADD_LIKE`/`REMOVE_LIKE` требуется `yj00 != null && uqv.p(yj00, j0b.m) && y2n.f(u8s)`. Если флаг `j0b.m` на очереди не взведён или `x6a.O(u8s) == null` (например, рекламный/служебный элемент, радио без `x2n`), `ovz.b` вернёт `yxz(-6)` — `onSetRating` завершится ошибкой, хотя метаданные могли уже оптимистично переключиться в UI карточки. Нужно логировать результат `ovz.b`/`qwm.d` и при ошибке не менять рейтинг (или в хуке `m8l.u`/`ovz.b` обрабатывать свои id).
6. **Очередь/UI при лайке из UI Яндекса.** Изменение лайка в UI → `lrk`/стор `aok` → `sch`(24) `mom/lom` → `jom` → `zom` (новый `nwm`/`z0b0`) → `hns`/`uom` → `p1()` → `r2n`/`hjk.o` → `MediaSession.setMetadata`. Т.е. обратный синк в Media3-сессию (и, следовательно, в карточку) заложен; после зеркалирования `i→j` и инжекта `support_event` он должен обновлять `RATING` и extras без дополнительного кода. Проверить на устройстве: `notifyChildrenChanged` для favorites и `dumpsys media_session` после лайка в UI.
7. Если `onSetRating` приходит для **не-текущего** элемента (`setRating(mediaId, ...)`), Yandex применит лайк к найденному в очереди `u8s`, но `z0b0.l` ставит `hxm.i` только для текущего индекса (`z = i == awm.a`), поэтому у не-текущего элемента в таймлайне рейтинга не будет — для списка избранного/очереди это надо учитывать (строить свои `ixm` с рейтингом для каждого элемента или патчить `z0b0.l`).

---

## 6. Минимальные конструкторы своих browse-элементов/папок из Java-хука

Все классы лежат в корне dex (без package) → `XposedHelpers.findClass("zvm", cl)` и т.д. Сигнатуры — из smali.

### 6.1 Конструкторы и дескрипторы

| Класс | Конструктор (smali) | Минимальные значения |
|---|---|---|
| `hxm` | `<init>()V` | `new hxm()`; поля public: `a,e`=title (CharSequence), `b,d`=artist, `c`=album, `f`=subtitle, `h`=Long durationMs, `m`=Uri artworkUri, `i`=rhx, `j`=rhx, `q`=Boolean isBrowsable, `r`=Boolean isPlayable, `H`=Bundle extras, `G`=Integer mediaTypeCompat |
| `ixm` | `<init>(Lhxm;)V` | `new ixm(hxm)` |
| `izh` | `<init>()V`, `<init>(Z)V` | `new izh(true)` = HeartRating(true); `new izh(false)` = HeartRating(false); `new izh()` = unrated |
| `ovm` | `<init>()V` | `new ovm()` |
| `qvm` | `<init>(Lovm;)V` | `new qvm(new ovm())` |
| `tvm` | `<init>()V` | `new tvm()` |
| `uvm` | `<init>(Ltvm;)V` | `new uvm(new tvm())` |
| `wvm` | static `d:Lwvm;` (`wvm.d`), `<init>(Lxc1;)V` | `wvm.d` |
| `zvm` | `<init>(Ljava/lang/String;Lqvm;Lvvm;Luvm;Lixm;Lwvm;)V` | `new zvm(mediaId, qvm, null /*vvm*/, uvm, ixm, wvm.d)` — как в `z0b0.l`/`y03.j` |
| `swm` | `<init>(Landroid/os/Bundle;ZZZ)V` | `new swm(Bundle.EMPTY, false, false, false)` (b=recent, c=offline, d=suggested) |
| `pwm` | `<init>(Ljava/lang/String;Laki;)V` | `new pwm(query, aki)` |
| `wkk` | `<init>(IJLswm;Liwz;Ljava/lang/Object;I)V`; static `b(I)`, `c(Laki;Lswm)`, `d(Lzvm)` | ошибка: `wkk.b(-6)`; список: `wkk.c(aki, swm)`; элемент: `new wkk(0, now, swm, null, zvm, 2)`; void-успех: `new wkk(0, now, swm, null, null, 1)` |
| `aki` | abstract; static `r(Collection)`, `p(int,Object[])`, `u(Object)`, `b` (empty `wji`), `mtx.e` (empty `mtx`); `aki.q()` + `vji.a(obj)` + `g()` | `aki.r(list)`; пустой — `aki.b` (или `mtx.e`) |
| `uvz` | `<init>(I)V` (стандартная команда), `<init>(Landroid/os/Bundle;Ljava/lang/String;)V` (custom: `a=0, b=actionId, c=Bundle`) | `new uvz(40010)` или `new uvz(Bundle.EMPTY, "actionLike")` |
| `uji` | static `b(I)Luji;`, `<init>([I)V` | `uji.b(6)` (слот overflow) |
| `s47` | `<init>(Luvz;IIILandroid/net/Uri;Ljava/lang/CharSequence;Landroid/os/Bundle;ZLuji;)V` | поля: `a`=uvz sessionCommand, `b`=int playerCommand (-1 если session), `c/d`=int icon/iconResId (см. `r47(int icon, int playerCommand)`), `e`=iconUri, `f`=displayName, `g`=extras, `h`=uji, `i`=enabled |

### 6.2 Сборка своих элементов (Java, XposedHelpers)

```java
static final String KEY_SUPPORT_EVENT = "vivomusicmix.media.metadata.support_event";

Object makeIxm(ClassLoader cl, String title, String artist, String album, long durationMs,
               Uri artworkUri, boolean favorite, boolean browsable, Bundle extra) throws Throwable {
    Object hxm = XposedHelpers.newInstance(XposedHelpers.findClass("hxm", cl));
    XposedHelpers.setObjectField(hxm, "a", title);
    XposedHelpers.setObjectField(hxm, "e", title);
    XposedHelpers.setObjectField(hxm, "f", artist);          // subtitle
    XposedHelpers.setObjectField(hxm, "b", artist);          // ARTIST
    XposedHelpers.setObjectField(hxm, "d", artist);          // ALBUM_ARTIST
    XposedHelpers.setObjectField(hxm, "c", album);           // ALBUM
    XposedHelpers.setObjectField(hxm, "h", Long.valueOf(durationMs)); // DURATION (мс)
    XposedHelpers.setObjectField(hxm, "m", artworkUri);      // artworkUri (https)
    Object heart = XposedHelpers.newInstance(XposedHelpers.findClass("izh", cl), favorite);
    XposedHelpers.setObjectField(hxm, "i", heart);           // legacy USER_RATING
    XposedHelpers.setObjectField(hxm, "j", heart);           // legacy RATING !!
    XposedHelpers.setObjectField(hxm, "q", Boolean.valueOf(browsable)); // isBrowsable
    XposedHelpers.setObjectField(hxm, "r", Boolean.valueOf(!browsable)); // isPlayable
    Bundle b = extra != null ? new Bundle(extra) : new Bundle();
    b.putLong(KEY_SUPPORT_EVENT, 4095L);
    b.putLong("com.yandex.music.media.metadata.duration", durationMs);
    XposedHelpers.setObjectField(hxm, "H", b);               // extras
    return XposedHelpers.newInstance(XposedHelpers.findClass("ixm", cl), hxm);
}

Object makeZvm(ClassLoader cl, String mediaId, boolean browsable, Object ixm) throws Throwable {
    Class<?> ovm = XposedHelpers.findClass("ovm", cl);
    Class<?> qvm = XposedHelpers.findClass("qvm", cl);
    Class<?> tvm = XposedHelpers.findClass("tvm", cl);
    Class<?> uvm = XposedHelpers.findClass("uvm", cl);
    Class<?> zvm = XposedHelpers.findClass("zvm", cl);
    Object q = XposedHelpers.newInstance(qvm, XposedHelpers.newInstance(ovm));
    Object u = XposedHelpers.newInstance(uvm, XposedHelpers.newInstance(tvm));
    Object w = XposedHelpers.getStaticObjectField(XposedHelpers.findClass("wvm", cl), "d");
    return XposedHelpers.newInstance(zvm, mediaId, q, null, u, ixm, w);
}
```

- **Папка** (`vivomusicmix_favorite_list` и т.п.): `browsable=true` → `hxm.q=TRUE, hxm.r=FALSE`; title = имя папки; extras можно пустые (но `support_event` в эталоне у папок не нужен; наш хук `ixm` для `r==FALSE` пропускает).
- **Трек**: `browsable=false` → `hxm.q=FALSE, hxm.r=TRUE`; обязательно `a/e`, `h` (durationMs) и/или extras `duration`, `m` (https artwork), `i/j` (HeartRating), `H` с `support_event` и (для единообразия с `z0b0.l`) `like_state`/`like_support`/`dislike_support`.
- **`wkk` для `onGetChildren`:** `Object list = aki.r(zvms); Object res = wkk.c(list, swm);` (каждый элемент пройдёт `wkk.d`: `ixm.q != null`, `ixm.r != null`). Вернуть future: `Object fut = XposedHelpers.callStaticMethod(findClass("lda", cl), "C", res);` (`lda.C(Object)` в `androidx/media3/session/j.java:683–699` возвращает `kji`/`u1l` immediate-future; для `onGetChildren` хук `exm.H` объявлен как `Lu1l;`).
- **`wkk` для `onGetItem` (`qwm.e`):** `new wkk(0, SystemClock.elapsedRealtime(), swm, null, zvm, 2)` для папки/элемента; ошибка `wkk.b(-3)`/`wkk.b(-6)`.

### 6.3 `notifyChildrenChanged` из хука

`exm.c(u0n, i2n)` (`androidx/media3/session/j.java:317–339`) вызывает `i2n.i(u0n.d /*t0n*/, seq)`. `u3a.i` (`u3a.java:44–52`) проверяет подписку в `exm.K.a()` и вызывает `t0n.s(seq, itemCount, swm, parentId)` (`l4n.s` → `qei.G0` → `vum.G0` → callback). Чтобы не зависеть от карты подписок:
```java
Class<?> i2n = XposedHelpers.findClass("i2n", cl);
Object cb = java.lang.reflect.Proxy.newProxyInstance(cl, new Class[]{i2n}, (proxy, method, args) -> {
    if (method.getName().equals("i") && args != null && args.length == 2) {
        Object t0n = args[0]; int seq = (Integer) args[1];
        XposedHelpers.callMethod(t0n, "s", seq, count, params /*swm или null*/, parentId);
    }
    return null;
});
for (Object controller : (List<?>) XposedHelpers.callMethod(twm, "a")) {
    XposedHelpers.callMethod(exm, "c", controller, cb);
}
```
(Альтернатива — `new u3a(exm, parentId, count, params)` + `exm.c(...)`, если parentId есть в `exm.K.a()`; `pvi.java:224–247` делает именно так для штатных parentId.)

### 6.4 Custom layout кнопка (если нужно добавить свою)

```java
Class<?> uvzC = XposedHelpers.findClass("uvz", cl);
Object setRatingCmd = XposedHelpers.newInstance(uvzC, 40010);      // COMMAND_CODE_SESSION_SET_RATING
Object slots = XposedHelpers.callStaticMethod(XposedHelpers.findClass("uji", cl), "b", 6);
Object btn = XposedHelpers.newInstance(XposedHelpers.findClass("s47", cl),
        setRatingCmd, -1, iconResId, 0, null, "Favorite", Bundle.EMPTY, true, slots);
```
Подмена лейаута: hook `twm.m(Ljava/util/List;)V` **before** — сформировать `ArrayList` из `args[0]` + нужные `s47` и подменить `args[0]` (или вызывать `twm.m` из `uom`-хука); выполнять в Media3-потоке (`exm.l.post`).

---

## 7. Точки хуков: приоритеты, дескрипторы, риски

### 7.1 Must (без них интеграция не заработает)

| # | Класс → метод (smali) | Где ставить | Зачем | Риски/замечания |
|---|---|---|---|---|
| 1 | `wom` → `a(Landroidx/media3/session/MediaLibraryService;)Ltwm;` | **after** (или `twm.<init>` after) | Захватить `twm`/`exm`/`qwm` сразу после создания сессии (`wom.q`, `exm.H`); сохранить в статике модуля | `wom.a` вызывается в корутине `eom` (не on main); имена `wom/twm` могут смениться в другой версии; fallback — `twm.c.get("")`, хук `Media3LibraryService.k(Lu0n;)Ltwm;` |
| 2 | `ixm` → `<init>(Lhxm;)V` | **before** | (а) `support_event=4095L` в `hxm.H` (copy-on-write, Long); (б) зеркало `hxm.j = hxm.i` для framework `RATING`; фильтр `r != FALSE` и не пустой builder | Очень горячий путь; не мутировать исходный Bundle; `ixm.K` не трогать; поля `hxm` public, но имена полей завязаны на сборку; на Android 14+ скрытых API нет — XposedHelpers работает |
| 3 | `qwm` → `a(Lu0n;)Z` | **after** | Разрешить browse для `com.vivo.musicwidgetmix` (и др. нужных caller'ов): если `u0n.c()` в whitelist → `result = true`; иначе вернуть оригинал | Не открывать всем подряд (или открыть — локально не критично); без этого `qwm.b`/`exm.H`/`exm.J` вернут `-6` |
| 4 | `exm` → `H(Lu0n;Ljava/lang/String;ILswm;)Lu1l;` | **before** | Для `vivomusicmix_*` parentId возвращать свой `lda.C(wkk.c(list, swm))`; для `media_browser_root_id` — свой корень (наши папки + при желании штатные табы); для `tab_prefix_*`/штатных id — `null` (пропустить к оригиналу) | `exm.H` в MediaLibrarySessionImpl, а не в obfuscated-классе — сигнатура стабильнее; `page/pageSize` Yandex игнорирует (отдаёт до 500), для длинных favorites нужна своя пагинация; `wkk.c` валидирует `q/r` |
| 5 | `qwm` → `e(Ltwm;Lu0n;Ljava/lang/String;)Lkji;` | **before** | Для `vivomusicmix_*` id возвращать `wkk`-item (папка/элемент); иначе оригинал (штатно только 2 root-id, иначе `-3`) | Вызывается и в legacy subscribe (`exm.K`), и в getItem (`p4n`); `mia` требует `ixm.q == TRUE` для subscribe-пути — у папок `q=TRUE` |
| 6 | `qwm` → `c(Ltwm;Lu0n;Ljava/util/List;)Lu1l;` | **before** | Для элементов с `mediaId` `vivomusicmix_*` подменить/собрать реальные playable `zvm` (или вернуть список с `wvm.a` + `localConfiguration`), иначе `v7j.w` вернёт `vee.a` (пустой список) | Не ломать штатные id (иначе делегировать оригиналу); `v7j.w` смотрит только `list.firstOrNull()` для резолва, но возвращает весь список — проверять все элементы |

### 7.2 Should (качество/полнота)

| # | Класс → метод | Когда | Зачем | Риски |
|---|---|---|---|---|
| 7 | `z0b0` → `l(I)Lzvm;` | **after** | Fallback: если в `zvm.d.I` нет `support_event` (элемент создан до установки хука/из кэша) — `putLong` в тот же Bundle (кэш `z0b0.d` не ломается); отладка | Мутация общего Bundle; final-поле `I` не менять (только in-place), если Bundle null — `setObjectField` (см. риски) |
| 8 | `m8l` → `u(Landroidx/media3/session/j;Lu0n;Ljava/lang/Object;)Ljava/lang/Object;` (case byte 7/default) или `ovz` → `b(...)` | after (или `qwm.d` after) | Узнать результат `onSetRating` (`yxz.a == 0`), после успеха: `notifyChildrenChanged("vivomusicmix_favorite_list")`; при ошибке — откатить/не менять UI-состояние; логировать `-6` | `m8l` — общий synthetic-класс (много кейсов); проще хукать `ovz.b(Luvz;Lyj00;Lu8s;Lu8s;Lu0n;Lsr8;)Ljava/lang/Object;` after и смотреть `result` `yxz` (`a==0`), команда в `args[0]` (`uvz.b` = ADD_LIKE/REMOVE_LIKE); `m8l.u` возвращает future, not result |
| 9 | `twm` → `m(Ljava/util/List;)V` | before | Добавить/заменить кнопку избранного (`s47` с `uvz(40010)`) в custom layout, если штатный лейаут Яндекса не даёт карточке кнопку | Нужно сохранить `aki`/`List` тип; вызывать в Media3-потоке; не плодить дубли (проверять `s47.a` = 40010) |
| 10 | `hjk` → `o(Lixm;Ljava/lang/String;Landroid/net/Uri;JLandroid/graphics/Bitmap;)Landroidx/media3/session/legacy/MediaMetadataCompat;` | after | Гарантия для legacy framework `MediaMetadata`: `RATING` из `ixm.i/j`, `support_event` Long в extras (если по какой-то причине не сработал `ixm.<init>`) | Дублирование логики; `MediaMetadataCompat.a` — Bundle, менять через `Bundle`/Builder |
| 11 | `exm` → `c(Lu0n;Li2n;)V` (вызов из хука) | — | Уведомление `onChildrenChanged` для `vivomusicmix_*` после лайка/изменения списков | Нужен proxy `i2n` или `u3a`; проверять, что контроллер ещё подключён (`twm.a()`) |

### 7.3 Nice-to-have / диагностика

- `Media3LibraryService.onCreate` after — лог `service.h != null`, `o().m` (сессия создаётся позже, в `eom`); удобно для раннего перехвата `wom`.
- `wom.a` — можно подменить `b01`/`qwm`? Не нужно; проще after.
- `qwm.g` / `Media3LibraryService.onDestroy` — сброс кэшей модуля при пересоздании сессии.
- `lns.H0()` / `s9f.p1()` — проверка, что `ixm.I` содержит `support_event` и `ixm.j` не null (логирование в debug).
- `p4n` (`onTransact`) — не хукать: транзакции binder-пула, легко сломать.

### 7.4 Риски

1. **R8/обфускация и привязка к версии.** `wom/twm/exm/qwm/z0b0/ixm/hxm/zvm/wkk/swm/y03/ehl/...` — имена конкретной сборки 2026.12.2 (24026621). При обновлении приложения меняются; `androidx.media3.session.j` / `MediaLibraryService` / `MediaSessionService` стабильнее (но `exm.H/I/J/K/L` тоже могут переименовать при смене Media3). Рекомендуется: (а) искать классы по строковым якорям (`"MediaSession3Wrapper"`, `"getOrCreateLibrarySession()"`, `"onGetChildren"`, `"onGetLibraryRoot"`, `"onCustomCommand"`, `"onAddMediaItems"`, `"media_browser_root_id"`, `"vivomusicmix..."`), (б) проверять `XposedHelpers.findClassIfExists` и дескрипторы методов, (в) версионировать карту хуков.
2. **Общий форк Media3.** `twm/exm/zvm/ixm/wkk/...` — не публичный API Media3, а внутренние классы приложения; их сигнатуры могут отличаться от upstream (например, `ixm` ≠ `androidx.media3.common.MediaMetadata`, `wkk` ≠ `LibraryResult`). Нельзя подставлять объекты из upstream-библиотеки — только объекты классов приложения через reflection.
3. **Потоки.** `ixm.<init>`/`z0b0.l` вызываются на разных потоках (main/ExoPlayer, Media3Looper, IO/Default корутин); `twm.m/n` — только на Media3Looper (`exm.l` handler). Любые вызовы `twm.m/n/l`, `exm.c`, `MediaSession`-методов из хука — через `((Handler) getObjectField(exm,"l")).post(...)` (или `Handler(Looper)` с `exm.l.getLooper()`).
4. **Bundle и кэш.** `z0b0.d[i]` кэширует `zvm`; `z0b0.l` создаёт новый `Bundle` для extras, но `ixm.a()`/`s9f.p1()`/`uua.z`/`shv.y/z` переиспользуют ссылку на Bundle. В хуке `ixm.<init>` обязательно `new Bundle(old)` (copy-on-write), иначе можно неожиданно изменить `dwm.a.I`/`l0.I`. В `z0b0.l` after — in-place `putLong` допустим и сохраняет кэш, но `ixm.I` — `final` поле: не пытаться заменить его на новый Bundle без необходимости.
5. **`ixm.K` (статический пустой).** Не добавлять `support_event` в пустой builder (`a/e/h/H/i/j == null`), иначе любая «пустая» метадата (fallback `nwm.h`, `ixm.K`) получит extras и может поехать сравнение/кэш.
6. **`wkk.d` валидация.** Любой элемент в `wkk.c(list, swm)` обязан иметь `ixm.q != null` и `ixm.r != null` (`wkk.java:149–150`), иначе `IllegalStateException`/crash в `onGetChildren`. Штатные `z0b0.l`-элементы этих полей **не имеют** — для browse-выдачи копировать метадату с `q=FALSE, r=TRUE` (или строить свою).
7. **`qwm.a` allowlist.** Без обхода `qwm.a` Vivo-контроллер получит `-6` на root/children/subscribe (`o3n`/`android_auto_allowed_callers.xml`, §3.2). Также `ytm.u` (поиск) проверяет `qwm.a`.
8. **`onAddMediaItems`.** `v7j.w` возвращает пустой список `vee.a` для незнакомых mediaId (если `wvm.a == null` и не поиск), поэтому свои `vivomusicmix_*` элементы без хука `qwm.c` не заиграют. Если отдавать элемент с `wvm.a != null`, `v7j.w` пропустит список как есть, но ExoPlayer должен уметь открыть `localConfiguration` (`vvm`); для треков Яндекса без своего `DataSource` это не сработает — нужен резолв в реальные `zvm` (через `yj00`/каталог) в хуке `qwm.c`.
9. **`hjk.o` теряет Boolean/Float extras.** В framework `MediaMetadataCompat` попадают только `CharSequence`, `Byte`, `Short`, `Integer`, `Long`; `like_support`/`dislike_support` (Boolean) в framework extras не видны — это нормально, карточке нужны `support_event` (Long) и `RATING`. Если карточке нужны свои extras — только Long/String.
10. **Рейтинг.** `z0b0.l` заполняет только `ixm.i` (→ `USER_RATING`), `ixm.j` (→ `RATING`) пуст; без зеркалирования `i→j` framework `RATING` не появится. Обратная конвертация `hjk.n` читает `RATING`→`hxm.j`, `USER_RATING`→`hxm.i`.
11. **Manifest action.** `MediaLibraryService.onBind` (`androidx/media3/session/MediaLibraryService.java:17–30`) принимает только `"androidx.media3.session.MediaLibraryService"`; `MediaSessionService.onBind` (`MediaSessionService.java:205–225`) — только `"androidx.media3.session.MediaSessionService"` и `"android.media.browse.MediaBrowserService"`. На action `com.vivo.musicwidgetmix.support.service` любой `onBind` вернёт `null`. Значит, этот action — только для обнаружения сервиса Vivo (как в эталоне), а bind от Vivo должен идти по стандартному action; если конкретная прошивка биндится именно по vivo-action, потребуется хук `Media3LibraryService.onBind`/`MediaLibraryService.onBind` (вернуть binder `u3n`/`d` или `twm.e()` для vivo-action).
12. **`qwm.h` и поиск.** `qwm.h` не участвует в обычном onGetChildren; хук на него не даст кастомные списки. Не путать с `exm.H`.
13. **`itemCount`/`notifyChildrenChanged`.** Для `u3a`/`t0n.s` `i2n`-callback должен вызываться на Media3-потоке (`exm.c` сам разбирается с DeadObjectException); прямой вызов `t0n.s` из чужого потока может нарушить порядок binder-вызовов. Использовать `exm.c`.
14. **`twm.n` (session extras) для Media3-контроллеров.** По коду обновление `exm.E` + `tum` доставляется legacy `t0n.p`; для уже подключённых Media3-контроллеров доставка `sessionExtras` не подтверждена — проверять на устройстве; `support_event` в `MediaMetadata.extras` (а не в session extras) этой проблемы не имеет, т.к. идёт с каждым `MediaMetadata`.
15. **Несколько процессов/рестарт.** Сервис без отдельного `android:process` (один процесс с приложением), но после убийства процесса/рестарта `Media3LibraryService` сессия создаётся заново (`eom`), старые ссылки в хуке нужно сбрасывать по `Media3LibraryService.onDestroy`/`wom.a`; очередь в памяти пуста — `onGetChildren`/`onGetItem` должны корректно отдавать пустые списки, не падать.

---

## 8. Краткое резюме

1. **Сессия:** `Media3LibraryService.onCreate` → `h = jva.B(i)` (`l1n`) → корутина `eom` → `wom.a(service)` → `b01` → `twm` (`twm.a = exm`, `exm.H = qwm`, `exm.G = twm`) + `static twm.c[""]`. Ссылки: `service.h` (`l1n`) → `l1n.h` (`wom`), `wom.m` (`twm`), `wom.q`/`exm.H` (`qwm`), `y0n.b` (`twm`), `wom.i`/`twm.f()` (`lns`, `xls`).
2. **`twm.n(Bundle)` = `setSessionExtras`**, **`twm.m(List<s47>)` = `setCustomLayout`**, `twm.l(u0n,vvz,tls)` = обновление команд; вызываются из `uom.invoke` (через `hns` при обновлении `yom`). Вызывать из хука на Media3-потоке: `exm.l` — `Handler` на `Media3Looper` (`HandlerThread("Music:Media3Looper", -16)`).
3. **`qwm`**: `a` — allowlist `canBrowseCatalog` (vivo не в `android_auto_allowed_callers.xml` → `false` → `-6`); `b` — onGetLibraryRoot (root), `e` — onGetItem (только 2 root-id, иначе `-3`), `c` — onAddMediaItems (`v7j.w`: незнакомые id → пустой список), `d` — onCustomCommand, `f` — onPlaybackResumption, `g` — cancel scope, `h` — пагинация кэшированного поиска (`pwm`), `i` — HeartRating → `ADD_LIKE`/`REMOVE_LIKE`. Основной onGetChildren — `exm.H` → `zrz`/`y03` (табы `tab_prefix_*`, секции `px2`, скачанные `i03`); «Мне нравится»/пользовательских плейлистов/треков в штатном дереве нет → нужны свои `vivomusicmix_*` id и свои `zvm` через хуки `exm.H`/`qwm.e`/`qwm.c`.
4. **Метаданные:** `z0b0.l(i)` — сборка `zvm` элемента очереди (`lqe.f` → extras, `hxm` поля, `i = jom.a` только для текущего), кэш `z0b0.d[]`, пересоздание при смене `jom/dwm/yj00` (`vch`/`zom`/`nwm`). `support_event=4095L` (Long) инжектить в `hxm.H` (→ `ixm.I`) в **before**-хуке `ixm.<init>(Lhxm;)V` (copy-on-write `new Bundle(old)`, фильтр `r != FALSE` и не пустой builder), плюс `z0b0.l` after как fallback для старых кэшей. Там же зеркалить `hxm.j = hxm.i` — иначе framework `RATING` (`hjk.o:700–703`) остаётся пустым, т.к. `z0b0` пишет только `ixm.i` (→ `USER_RATING`). `hjk.o` копирует в framework extras только `CharSequence`/целые/Long (Boolean/Float теряются).
5. **Лайк:** путь `onSetRating(HeartRating)` уже есть: `p4n` cmd `40010` → `j.x`/`m8l.u` → `qwm.i` → `ADD_LIKE`/`REMOVE_LIKE` → `qwm.d` → `zrz` → `ovz.b` (mpm) / `ovz.c` (ve9 `actionLike`/`actionUndoLike`/…) → `y2n.d/b` (`lrk.p/w` или `ojr.g`) → `aok` → `lom` → `jom` → `sch`/`xk7` → `jpm` → `cpm` → `zom` → новый `nwm/z0b0` → `yom` → `hns`/`uom` → `p1()`/`r2n`/`hjk.o`. Докрутить: зеркало `RATING` (`ixm.j`), `support_event` (бит 64), кнопку `40010` в custom layout (если её нет в штатном лейауте), `notifyChildrenChanged` для favorites после успешного `ovz.b`, обработку гарда `ovz.e` (`j0b.m` + `y2n.f`), и проверить обновление при лайке из UI.
6. **Конструкторы:** `zvm(mediaId, new qvm(new ovm()), null, new uvm(new tvm()), new ixm(hxm), wvm.d)`, `hxm` поля `a/e,b/c/d,f,h,m,i,j,q,r,H`; `wkk.c(aki.r(list), swm)` + `lda.C(res)`; `s47(uvz(40010), -1, icon, 0, null, label, Bundle.EMPTY, true, uji.b(6))`; уведомление — `exm.c(controller, proxy i2n → t0n.s(seq, count, params, parentId))`.

**Файл:** `D:\projects\Project test\analysis\yandex-hooks-session.md`
