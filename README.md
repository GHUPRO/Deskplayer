# DeskPlayer

## 桌面与 Android 局域网同步

本分支同时开发两个客户端。桌面端沿用原来的本地曲库与 osu!lazer 导入，Android 只接收电脑曲库，无需手机存储权限。手机采用双向横屏，顶部提供列表、同步和音效。前台保留四层频谱、圆球、Kiai 侧光和节拍加速，后台与熄屏停止绘制及 FFT/RMS 采样，音乐和已开启的节拍音效继续播放。桌面最小化时也暂停视觉分析。

### 同步步骤

1. 将手机和电脑接入同一可信局域网。桌面端点击顶部「同步」，程序重新扫描 Music 文件夹，显示私有 IPv4 地址及临时配对码。
2. 在手机「同步」输入电脑地址和 12 位配对码。两端六位核对码一致后，在电脑上允许发送。若连接失败，请检查是否启用了无线客户端隔离，并检查电脑的专用网络防火墙是否允许 DeskPlayer 监听 TCP 39428。
3. 手机显示新增、更新、删除数量及预计传输量。确认后按桌面快照更新手机曲库，保持同步页在前台直至完成。电脑移除的歌曲会在下次确认同步后从应用中移除，包括桌面曲库为空的情况。手机操作不会删除电脑文件。连接另一台电脑也会按新电脑的完整曲库替换。
4. 同步为手动单向镜像，不常驻监听。每次仅接受一个连接，等待连接 5 分钟，确认超时 2 分钟。使用 TLS 和临时证书指纹配对，按 SHA-256 复用音频、谱面、封面文件。数据校验完成后原子替换清单，再清理无引用的文件。中途断开可重新发起同步。

### Android 构建

使用 Android Studio 打开仓库下的 `androidApp` 目录，保留相邻的 desktopApp。Android 独立使用 Gradle 8.10.2、JDK 17 和 Android SDK 35，支持 Android 8.0 及以上的 arm64-v8a、armeabi-v7a、x86_64。根工程仍独立构建桌面端。两端直接共用 PlayerUi、OSUui、AudioPlayer、AudioAnalyzer、OsuBeatmap 和 LanSync 源文件。

```powershell
cd androidApp
.\gradlew.bat assembleDebug
```

首次构建会从 Un4seen 下载并校验 Android 原生库。离线时将 bass24-android.zip、bassmix24-android.zip、bassflac24-android.zip、bassopus24-android.zip 放入 Gradle 用户目录下的 deskplayer-bass 文件夹。若官方包变更，请核验后再更新构建脚本中的摘要。调试包位于 `androidApp/build/outputs/apk/debug/`。

桌面端 `LanSyncTest` 使用 TLS 回环连接，覆盖增量、重复、空库、纯删除、配对错误、拒绝确认、断线和校验失败。真机测试应另行检查无线连接、锁屏控制、蓝牙输出、变速谱面和来电暂停。

## BASS 桌面实验分支

基于 [feature/osu-lazer-sync](https://github.com/GHUPRO/Deskplayer/tree/feature/osu-lazer-sync) 的 90f5c68。桌面端支持 Windows x64 和 Linux x64。切回原分支即可对比 JavaCV 版本，曲库结构不变。

首次运行请在仓库根目录执行以下命令。

```powershell
git switch feature/bass-audio-engine
.\gradlew.bat :desktopApp:installBass
.\gradlew.bat :desktopApp:test :desktopApp:run
```

Linux 使用 `./gradlew`。安装任务从 [Un4seen](https://www.un4seen.com/bass.html) 下载 BASS、BASSmix、BASSFLAC 和 BASSOPUS，按构建脚本中的 SHA-256 核对原生库，存入用户目录 `.deskplayer/bass`。如无法联网，可预先把官网下载的四个 ZIP 放到该目录。Windows 文件名为 `bass24.zip`、`bassmix24.zip`、`bassflac24.zip`、`bassopus24.zip`，Linux 文件名在扩展名前加 `-linux`。如上游更新导致摘要变化，请先核对版本和文件来源。Windows x64 的打包任务会将四个 DLL 和原始说明文件一起放入应用资源目录的 `bass` 子目录。目标电脑无需运行 `installBass` 或联网获取 BASS。

### 验证方法

- 运行 `:desktopApp:test` 前先完成安装。原生集成测试使用 BASS 无声设备，没有安装核心库时会跳过。测试生成 48 kHz 单声道 WAV，验证播放位置、频谱、RMS、暂停、定位、恢复和自然结束，并用静音音轨验证打击音效与音乐分析相互独立。
- 在同一输出设备上对比两分支的相同曲目，检查暂停淡出、拖动后重拍、Kiai、随机及单曲循环。新版本使用 BASS 原生 FFT，保留 200 频段和原有射线映射。音效预排 180 ms，切换音效开关或音量可能对已排入的短音效延迟生效。
- 测试 MP3、WAV、Ogg Vorbis、FLAC 和 Opus。AAC / M4A 仍依赖平台解码能力。播放失败时顶部会显示错误。此分支不包含 FFmpeg 回退。
- [第三方声明](THIRD_PARTY_NOTICES.md) 中列出原生库与音效来源。

![License](https://img.shields.io/badge/Source%20Code-MIT-green)
![Kotlin](https://img.shields.io/badge/Kotlin-JVM-7F52FF)
![Compose](https://img.shields.io/badge/UI-Compose%20Multiplatform-blue)
![Windows](https://img.shields.io/badge/Windows-Target-0078D4)
![Android](https://img.shields.io/badge/Android-Planned-3DDC84)
![AI](https://img.shields.io/badge/AI-GPT%20Assisted-10A37F)

## 项目介绍

DeskPlayer 是一个基于 Kotlin 和 Compose Multiplatform 开发的音乐播放器。

项目以本地音乐播放为基础，结合实时音频分析、环形频谱可视化和动态背景渲染，参考 osu!lazer 主菜单的视觉设计，探索音乐播放与动态视觉表现相结合的实现方式。

目前主要面向 Windows 桌面平台，未来计划拓展至 Android 平台。

本项目同时作为 Kotlin 跨平台开发、实时音频处理、界面性能优化及 AI 辅助软件开发的实践项目。

## 主要功能

- 本地音乐播放及曲库管理
- 播放控制、进度调整及歌曲切换
- 顺序播放、单曲循环及随机播放
- 音乐元数据及专辑封面读取
- 基于 FFT 的实时音频分析
- 多层环形频谱及动态背景
- 音乐节奏驱动的中央圆球动画
- osu!lazer 本地曲库导入
- 基于 osu! 谱面节拍的动画及音效同步

部分功能仅在对应扩展分支中提供。

## 分支介绍

### main

**基础版本 | 人工开发为主，AI 部分参与**

[查看分支](https://github.com/GHUPRO/Deskplayer/tree/main)

项目最初的实现，包含基础音乐播放、曲库管理、实时 FFT 音频分析及类 osu! 风格的可视化界面。

该分支保留项目原始架构及设计思路，作为后续优化与功能扩展的基础。

### perf/playback-render-optimization

**性能优化版本 | 基于 main，由 GPT 生成优化实现**

[查看分支](https://github.com/GHUPRO/Deskplayer/tree/perf/playback-render-optimization)

在基础版本上对音频播放、频谱分析及界面渲染进行重构和优化。

- 统一音频播放 Session 管理
- 优化播放线程及资源释放
- 优化 FFT 算法及缓冲区复用
- 减少不必要的内存分配和界面更新
- 优化暂停状态下的动画刷新
- 改进频谱射线的动态范围及视觉表现
- 修复部分播放控制问题

### feature/osu-lazer-sync

**osu! 扩展版本 | 基于 main，继承性能优化分支，由 GPT 生成功能扩展实现**

[查看分支](https://github.com/GHUPRO/Deskplayer/tree/feature/osu-lazer-sync)

在性能优化版本的基础上，进一步实现 osu!lazer 本地曲库同步及谱面节拍交互。

- 读取 osu!lazer 本地 Realm 数据库
- 导入原始音乐、背景及谱面信息
- 基于音频哈希进行曲目去重
- 基于 TimingPoints 实现谱面节拍同步
- 使用 osu! 原版菜单节拍音效
- 点击中央圆球切换节拍音效
- 节拍触发时产生白色闪光
- 独立节拍音效音量控制
- 大规模音乐列表加载及渲染优化

该分支目前属于实验性功能分支。

## 技术栈

| 技术 | 用途 |
|---|---|
| Kotlin/JVM | 核心程序逻辑 |
| Kotlin Multiplatform | 跨平台开发基础 |
| Compose Multiplatform | 界面及动画渲染 |
| BASS / BASSmix + JNA | 音频解码、输出、频谱和混音 |
| Jaudiotagger | 音乐元数据读取 |
| FFT | 实时音频分析 |
| Realm Kotlin | osu!lazer 数据库读取（扩展分支） |
| Kotlin Coroutines | 异步任务处理 |
| Gradle | 项目构建及打包 |

## 构建与运行

克隆仓库并进入项目目录：

```powershell
git clone https://github.com/GHUPRO/Deskplayer.git
cd Deskplayer
```

切换至桌面实验分支并安装音频库：

```powershell
git checkout feature/bass-audio-engine
.\gradlew.bat :desktopApp:installBass
```

运行桌面应用：

```powershell
.\gradlew.bat :desktopApp:run
```

### IDEA 本地打包

在 Windows 上用 IDEA 打开仓库根目录，刷新 Gradle，进入根工程的 **Tasks → distribution**。双击任务即可打包，成功后自动打开对应的输出目录。Windows 端使用现有 Compose Desktop 打包工具链，需安装 JDK 对应的 WiX。安装向导允许选择安装目录，并创建桌面快捷方式和开始菜单项。

| 根任务 | Windows | Android |
| --- | --- | --- |
| `buildAll` | 常规 EXE | Debug APK |
| `buildAllRelease` | Release EXE | Release APK |
| `buildAndroidDebug` | — | Debug APK |
| `buildAndroidRelease` | — | Release APK |

只构建 Windows 可在 desktopApp 中运行 `packageExe` 或 `packageReleaseExe`。Release 不启用 ProGuard，保留 JNA 及反射调用。EXE 沿用原有签名状态。Windows 输出位于 `desktopApp/build/compose/binaries/main/exe/` 和 `main-release/exe/`，Android 输出位于 `androidApp/build/outputs/apk/debug/` 和 `release/`。

两端共用根目录 `version.properties`。更新 `versionName` 时使用三段数字，并为 Android 递增 `versionCode`。Android 仍由自己的 Gradle Wrapper 构建。可设置环境变量 `DESKPLAYER_ANDROID_JAVA_HOME` 指向 JDK 17，并通过 `ANDROID_HOME` 或 local.properties 中的 sdk.dir 指定 SDK。

#### Android 发布签名

没有配置密钥时 Release 会生成 **unsigned APK**，无法直接安装。若需自动签名，在启动 IDEA 前配置下列本机环境变量，或在对应 Gradle 运行配置中提供。不要提交私钥、密码或含密码的运行配置。

| 变量 | 内容 |
| --- | --- |
| `DESKPLAYER_STORE_FILE` | 密钥库绝对路径 |
| `DESKPLAYER_STORE_PASSWORD` | 密钥库密码 |
| `DESKPLAYER_KEY_ALIAS` | 密钥别名 |
| `DESKPLAYER_KEY_PASSWORD` | 密钥密码 |

覆盖安装需要使用与已安装版本相同的签名。只设置部分变量会中止 Release 构建。打包任务只在本地生成文件，不会上传或发布。

构建 Windows EXE 安装包：

```powershell
.\gradlew.bat :desktopApp:packageExe
```

Windows x64 打包时，Gradle 自动运行 `:desktopApp:prepareWindowsBass`。首次构建需要四个原始 ZIP，已有 DLL 不能替代说明文件。任务优先读取 `%USERPROFILE%\\.deskplayer\\bass` 下的 ZIP，缺失时从 Un4seen 下载并缓存。离线构建请提前放入上文列出的四个 ZIP。若 SHA-256 校验失败，请核对上游文件和版本，不要跳过校验。

可用 `:desktopApp:createDistributable` 生成应用目录。复制时保留整个目录。加载顺序为 JVM 参数 `-Ddeskplayer.bass.dir=...`、应用资源目录下的 `bass`、用户目录下的 `.deskplayer/bass`。不会混用不同目录的组件。发行前请确认各组件授权。

安装包输出目录：`desktopApp/build/compose/binaries/`

## osu!lazer 曲库同步

本分支继承 feature/osu-lazer-sync 的曲库导入功能。

关闭 osu!lazer 后，启动 DeskPlayer，点击顶部 osu! Sync 按钮，选择包含 `client.realm` 和 `files/` 的数据目录。

Windows 默认数据目录：`%APPDATA%/osu`

默认导出目录：`%USERPROFILE%/Music/OsuLazer/`

程序通过临时数据库副本读取曲库信息，不修改 osu!lazer 原始数据库及资源文件。

对于具有有效谱面节拍信息的曲目，程序使用 TimingPoints 驱动节拍动画及可选音效；普通音乐则使用音频信号分析生成动态效果。

谱面节拍同步不等同于实际鼓点识别。同步兼容性及播放延迟仍需实际测试。

详细说明：[osu!lazer Sync](https://github.com/GHUPRO/Deskplayer/blob/feature/osu-lazer-sync/docs/osu-lazer-sync.md)

## 未来开发计划

### Desktop

- [ ] 进一步优化 JVM 运行开销
- [ ] 提升实时可视化渲染效率
- [ ] 改进音频节拍检测算法
- [ ] 提高音频、动画及节拍同步精度
- [ ] 完善曲库管理及 osu!lazer 数据兼容性
- [ ] 完善软件测试与性能评估

### Android

- [ ] 建立 Android 应用模块
- [ ] 构建跨平台共享的业务逻辑
- [ ] 适配 Android 音频播放方案
- [ ] 移植实时音频分析及频谱可视化
- [ ] 移植圆球及环形频谱动画
- [ ] 支持后台播放及系统媒体控制
- [ ] 优化移动端性能及功耗

Android 版本目前属于未来开发目标，尚未正式实现。

## AI 参与声明

本项目在开发过程中使用了 OpenAI GPT 系列模型。

main 分支主要由开发者自主设计及编写，AI 部分参与代码实现、技术方案讨论及问题排查。

perf/playback-render-optimization 和 feature/osu-lazer-sync 分支均以 main 为基础，由 GPT 根据开发者提出的需求生成相应的优化及扩展代码，开发者参与需求指导、资源提供及测试反馈。

AI 生成的实现仍需经过实际测试与验证。

## 资源来源与致谢

### osu!lazer

本项目的环形频谱、中央圆球及部分节拍交互设计受到 osu!lazer 主菜单的启发。

参考：

- [ppy/osu](https://github.com/ppy/osu)
- [OsuLogo.cs](https://github.com/ppy/osu/blob/master/osu.Game/Screens/Menu/OsuLogo.cs)
- [BeatSyncedContainer.cs](https://github.com/ppy/osu/blob/master/osu.Game/Graphics/Containers/BeatSyncedContainer.cs)
- [osu!lazer MIT License](https://github.com/ppy/osu/blob/master/LICENCE)

### osu! 原版音效

osu! 扩展分支使用以下原版音效资源：

| 文件 | 用途 |
|---|---|
| osu-logo-heartbeat.wav | 普通节拍音效 |
| osu-logo-downbeat.wav | 小节重拍音效 |
| fountain-shoot.wav | Kiai 喷泉单次喷发 |
| fountain-loop.wav | 500 ms 内连续喷发的循环及淡出 |

喷泉音效来自 [Argon](https://github.com/ppy/osu-resources/tree/master/osu.Game.Resources/Samples/Gameplay/Argon)，随中央音效开关和音量控制。动画独立于音效开关。

Copyright © ppy and respective contributors.

资源来源：[ppy/osu-resources](https://github.com/ppy/osu-resources/tree/81408e476c3a2e5a0767bfa778e684f0553af169)

资源许可：[CC BY-NC 4.0](https://creativecommons.org/licenses/by-nc/4.0/)

[原始许可证文件](https://github.com/ppy/osu-resources/blob/81408e476c3a2e5a0767bfa778e684f0553af169/LICENCE.md)

原始 WAV 文件未经过修改，播放过程中可能动态调整音量及播放速率。

相关资源仅限符合其许可证要求的使用方式，商业使用需另行获得授权。

### 第三方项目

- [Kotlin](https://github.com/JetBrains/kotlin)
- [Compose Multiplatform](https://github.com/JetBrains/compose-multiplatform)
- [Kotlin Coroutines](https://github.com/Kotlin/kotlinx.coroutines)
- [BASS / BASSmix](https://www.un4seen.com/bass.html)
- [Jaudiotagger](https://www.jthink.net/jaudiotagger/)
- [Realm Kotlin](https://github.com/realm/realm-kotlin)

感谢以上项目及其贡献者。

## License

Copyright © 2026 GHUPRO.

除另有声明外，DeskPlayer 自身源代码采用 [MIT License](./LICENSE) 授权。

osu! 原版节拍音效采用 CC BY-NC 4.0 许可协议，不属于 MIT 授权范围。

第三方依赖及资源遵循其各自的许可协议，详情参见 [THIRD_PARTY_NOTICES.md](./THIRD_PARTY_NOTICES.md)。

## Disclaimer

DeskPlayer 是一个独立开发的音乐播放器项目，与 osu!、ppy 及其官方团队不存在官方关联。

本项目不提供 osu! 曲库在线下载服务，不分发用户导入的音乐及谱面资源。

相关第三方音乐、图片、谱面、音效及商标的权利归各自权利人所有。
