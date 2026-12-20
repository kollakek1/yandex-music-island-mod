# VTMUSIC

让 QQ 音乐简洁版在 vivo 国行 OriginOS 的原子随身听和原子岛中显示歌曲、封面、播放进度和滚动歌词，支持同步收藏状态。

[下载签名安装包](https://github.com/xkkabishou/VTMUSIC/releases/latest) · [反馈问题](https://github.com/xkkabishou/VTMUSIC/issues)

## 如何启用

1. 在已配置 Vector 或 LSPosed 的手机上安装 VTMUSIC。若在使用旧模块 OriginFreeMusic，先停用旧模块，避免两份钩子同时工作。
2. 启用 VTMUSIC，勾选下表中的三个作用域。
3. 在原子随身听的音源管理中允许 QQ 音乐简洁版显示，并打开原子岛音乐开关。相关应用进程重新加载后生效。
4. 播放一首歌，上滑回桌面，点音乐封面检查歌名和进度是否随播放更新。

| 作用域 | 用途 |
| --- | --- |
| QQ 音乐简洁版 `com.tencent.freemusic` | 通过主播放器会话传递歌曲、歌词和收藏状态 |
| 原子随身听 `com.vivo.musicwidgetmix` | 显示音源，使用系统媒体会话提供卡片内容 |
| 系统界面插件 `com.vivo.systemuiplugin` | 仅在原子岛独立进程修复双岛时残留的音乐波形 |

## 双岛与展开卡

系统决定两项任务的顺序。另一项任务占主岛时，点旁边的圆形专辑封面展开音乐。主岛保留自己的内容和点击行为，无需勾选铁路 12306 或普通版 QQ 音乐。

1.0.2 修复了展开卡只有应用名和灰色音符的问题。简洁版只加入显示名单，使用通用媒体控制器，避免系统因缺少合作播放器专用接口而跳过创建控制器。

## 兼容性

开发版验证环境为 Android 17、原子随身听 17.0.9.6、系统界面插件 17.0.8.33 和 QQ 音乐简洁版 1.1.5。双岛实测使用本机进度任务，未覆盖真实铁路行程。公开版使用独立包名和签名，已完成构建与单元测试。系统或播放器升级可能改变内部接口。

反馈时请提供上述组件版本、出现问题的操作顺序和脱敏后的模块日志。请勿上传含个人行程、账号或通知内容的截图。

## 本地构建

使用 JDK 17、Android SDK 35 和 Build Tools 35.0.1。在项目根目录执行以下命令。发布构建默认不签名。

```sh
"./gradlew" testDebugUnitTest testReleaseUnitTest lintDebug lintRelease assembleDebug assembleRelease
```
