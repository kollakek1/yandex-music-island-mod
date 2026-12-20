# VTMUSIC 维护说明

这是 QQ 音乐简洁版的独立 Vector / LSPosed 模块。包名为 `io.github.xkkabishou.vtmusic`，入口为 `io.github.xkkabishou.vtmusic.xposed.FreeMusicEntry`。保留 `assets/xposed_init`、入口和自检方法的混淆规则。文档和新增注释使用简体中文。

## 作用域和职责

| 应用 | 模块职责 |
| --- | --- |
| `com.tencent.freemusic` | `FreeMusicSideHook` 通过主媒体会话同步歌曲、歌词和收藏。 |
| `com.vivo.musicwidgetmix` | `MusicWidgetMixHook` 只扩展音源和原子岛显示名单，使用通用媒体控制器同步歌曲、歌词和收藏。 `IslandMediaHook` 通过原生读图接口提供封面，按播放状态同步波形。 |
| `com.vivo.systemuiplugin` | 只在 `:island` 进程加载 `MusicIslandHook`。主岛不使用波形且副岛明确来自简洁版时，检查实际残留的波形子视图，交给主岛原生方法重建右侧。 |

模块自检只反映自身加载状态。查验三处作用域时还要核对对应进程的实际日志。保留系统排序、跳转包名和点击回调，不在车票应用、其他播放器、系统界面宿主或系统框架中安装双岛修复。

`MusicSourceLists` 只处理 `x7.v0.d/e` 和 `MusicListUtils.s`。保留系统缓存的原始列表，禁止将简洁版加入 `x7.v0.b` 合作播放器表。简洁版没有该专用接口，错误分类会导致随身听跳过创建 `controller.z2`，展开卡只显示应用名。

## 构建和回归

使用 JDK 17、Android SDK 35 和 Build Tools 35.0.1。执行 `"./gradlew" testDebugUnitTest testReleaseUnitTest assembleDebug assembleRelease lintDebug lintRelease`。安装前比对现有证书和版本号，发布构建应包含原始入口及三项作用域。不要分发本机签名文件、环境配置、设备标识、工作目录或诊断包。

- 升级系统后重新核对随身听的 `x7.a.y`、`x7.t.o` 和 `utils.s.K`，原子岛的 `DynamicCapsuleContainer.updateContentView`、`AtomIslandsBean.generateRightIslandView` 及相关字段。接口发生变化时查看加载错误。
- 使用双岛时分别测试音乐先到、另一任务先到、快速进出、展开收起、另一任务移除以及暂停再播放。以实际子视图和点击后展开的卡片为准。检查普通 QQ 音乐和其他播放器不触发修复。
- 打开单岛和副岛都要检查展开内容。核对实际封面、曲目信息、播放按钮以及持续变化的进度，核查自然切歌后能否更新。仅有 `mCardIsland` 指向随身听无法证明卡片已读到歌曲。覆盖安装后核实实际加载的版本，重载随身听时要让旧卡片重新连接。
- 真机测试优先使用本地测试任务，不伪造实际出行记录。只重载必要的目标应用进程，禁止自行执行整机重启、软重启或开启飞行模式。
