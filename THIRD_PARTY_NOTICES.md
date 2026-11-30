# 第三方授权声明 / Third-party notices

DeskPlayer 自身源代码采用根目录 [MIT License](./LICENSE) 授权，但该授权不覆盖第三方代码、依赖、音效、图片或其他外部资源。以下是根据当前构建配置整理的主要第三方项目及授权信息。

## 设计及实现参考

- [ppy/osu](https://github.com/ppy/osu) — MIT；Copyright (c) 2025 ppy Pty Ltd <contact@ppy.sh>. 参考 osu!lazer 主菜单的视觉设计及节拍同步逻辑，包括 [OsuLogo.cs](https://github.com/ppy/osu/blob/master/osu.Game/Screens/Menu/OsuLogo.cs) 和 [BeatSyncedContainer.cs](https://github.com/ppy/osu/blob/master/osu.Game/Graphics/Containers/BeatSyncedContainer.cs)。[上游许可证全文](https://github.com/ppy/osu/blob/master/LICENCE)。如实际复用上游代码，须随相应代码保留其原始版权及许可声明。

## 主要依赖

| 项目 | 用途 | 上游许可信息 |
| --- | --- | --- |
| [Kotlin](https://github.com/JetBrains/kotlin) | Kotlin/JVM、共享模块 | Apache-2.0 |
| [Compose Multiplatform](https://github.com/JetBrains/compose-multiplatform) | UI、动画 | Apache-2.0 |
| [Kotlin Coroutines](https://github.com/Kotlin/kotlinx.coroutines) | 异步任务 | Apache-2.0 |
| [JavaCV](https://github.com/bytedeco/javacv) 1.5.14 | 音频解码接口 | 多许可证，含 Apache-2.0；以上游发行文件为准 |
| [FFmpeg / JavaCPP Presets](https://github.com/bytedeco/javacpp-presets/tree/master/ffmpeg) 8.1.2-1.5.14 | 音频解码 | LGPL/GPL 取决于实际二进制构建；当前声明为非 -gpl 的 ffmpeg-platform，最终许可须核对实际产物 |
| [Jaudiotagger](https://central.sonatype.com/artifact/net.jthink/jaudiotagger/3.0.1) 3.0.1 | 音乐元数据及封面 | LGPL；以所分发版本许可证为准 |
| [AndroidX](https://github.com/androidx/androidx) / Compose 相关组件 | UI、生命周期等 | Apache-2.0；以实际分发组件为准 |

Java Sound 为 Java 平台 API，随实际运行时提供。具体 JDK、Skiko 以及其他传递依赖的许可证和声明须根据实际打包产物核对。

## osu! 原版节拍音效

本分支不包含 osu! 原版节拍音效；相关资源及 Realm 同步依赖仅见 feature/osu-lazer-sync 分支，并遵循其独立授权声明。

## 发行说明

本文件为主要依赖及资源的来源索引，并非完整的二进制发行许可证清单。发布 EXE 或未来 APK 前，须检查实际打包的直接及传递依赖、原生库与运行时，附带所需的许可证正文和版权声明，并满足适用的源码提供、重新链接等义务。

用户自行导入的歌曲、背景及谱面归各自权利人所有，不因导入 DeskPlayer 而获得新的授权。
