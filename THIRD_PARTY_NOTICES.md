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
| [JNA](https://github.com/java-native-access/jna) 5.17.0 | JVM 原生接口 | Apache-2.0 或 LGPL-2.1+，见上游发行文件 |
| [BASS、BASSmix、BASSFLAC、BASSOPUS](https://www.un4seen.com/bass.html) | 播放、混音、音频分析和格式扩展 | Un4seen Developments 及各组件作者，按各官方包所附许可使用。Windows x64 随应用提供原始 DLL，说明见应用资源目录的 bass/*.txt |
| [Jaudiotagger](https://central.sonatype.com/artifact/net.jthink/jaudiotagger/3.0.1) 3.0.1 | 音乐元数据及封面 | LGPL；以所分发版本许可证为准 |
| [AndroidX](https://github.com/androidx/androidx) / Compose 相关组件 | UI、生命周期等 | Apache-2.0；以实际分发组件为准 |

BASS 组件不适用本项目的 MIT 许可证。请在部署或分发前核对 [BASS 许可](https://www.un4seen.com/bass.html#license) 和各组件的随附条款。具体 JDK、Skiko 以及其他传递依赖的许可证和声明须根据实际打包产物核对。

| 扩展分支额外依赖 | 用途 | 上游许可信息 |
| --- | --- | --- |
| [Realm Kotlin](https://github.com/realm/realm-kotlin) cinterop-jvm 3.0.0 | 本地 Realm 数据库读取 | Apache-2.0；原生组件及传递依赖须另行核查 |

## osu! 原版节拍音效

- osu-logo-heartbeat.wav — 普通节拍
- osu-logo-downbeat.wav — 小节重拍

Copyright ppy and respective contributors.

来源：[ppy/osu-resources，固定版本 81408e476c3a2e5a0767bfa778e684f0553af169](https://github.com/ppy/osu-resources/tree/81408e476c3a2e5a0767bfa778e684f0553af169)。

许可证：[CC BY-NC 4.0](https://creativecommons.org/licenses/by-nc/4.0/)；[上游许可证](https://github.com/ppy/osu-resources/blob/81408e476c3a2e5a0767bfa778e684f0553af169/LICENCE.md)。

原始 WAV 文件未修改，播放时可能调整音量及播放速率。音效不适用 DeskPlayer 的 MIT 许可证；未经另行授权不得用于商业用途。请保留署名、来源及许可证声明。

本地声明及许可证全文：[NOTICE.txt](desktopApp/src/main/resources/beat-samples/NOTICE.txt)、[LICENSE-CC-BY-NC-4.0.txt](desktopApp/src/main/resources/beat-samples/LICENSE-CC-BY-NC-4.0.txt)。

## 双端同步及 Android

- [Bouncy Castle](https://www.bouncycastle.org/) bcpkix-jdk18on 1.81 用于生成桌面端临时 TLS 证书，见[上游声明](https://www.bouncycastle.org/licence.html)。
- Android 使用 AndroidX Activity、Compose 以及 Kotlin 协程。Android BASS、BASSmix、BASSFLAC、BASSOPUS 的 Java 接口及原生库按构建脚本从上游包提取，APK 资产目录包含上游随附说明。发布前请核对各组件授权范围。

## 发行说明

本文件为主要依赖及资源的来源索引，并非完整的二进制发行许可证清单。发布 EXE 或未来 APK 前，须检查实际打包的直接及传递依赖、原生库与运行时，附带所需的许可证正文和版权声明，并满足适用的源码提供、重新链接等义务。

用户自行导入的歌曲、背景及谱面归各自权利人所有，不因导入 DeskPlayer 而获得新的授权。
