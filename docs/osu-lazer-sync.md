# osu!lazer 本地同步（实验功能）

在 Windows x64 下关闭 osu!lazer，启动 DeskPlayer，放大窗口至顶部工具栏可见，点击 osu! Sync，选择包含 client.realm 和 files 的目录（默认 %APPDATA%/osu），确认开始同步。

- Kotlin/JVM + Realm Kotlin cinterop 3.0.0，直接读取数据库临时副本，不需要 C# 或 Python。
- 通过 BeatmapSet.Files 的 Filename -> File.Hash 映射及 .osu 的 AudioFilename 找到歌曲，不导入 hitsound。
- 导出至用户 Music/OsuLazer/<SHA-256>/，含正常命名的原始音频、beatmap.osu 及可用背景 cover.*。不转码、不写入 ID3、不修改 lazer 原始文件。
- 按音频哈希去重，重复同步保留已导入音频；同步不会删除本地文件，也不会跟随 lazer 删除。
- 导入后自动刷新音乐库。播放器启动时从导出目录恢复歌名、艺术家及节拍信息。
- 导入曲目使用 .osu 的正数 uninherited TimingPoints 驱动圆球与射线圈脉冲；频谱仍由现有 FFT 生成。普通歌曲保留原来的音频检测。节拍按已提交 PCM 时间及 Java Sound 队列长度估算实际播放时间，仍可能存在设备延迟，不是实际鼓点识别。
- 如多张谱面共用音频，保留首次成功导出的难度及其节拍文件。
- 必须关闭 lazer 再同步；复制期间检查大小和修改时间不是严格的数据库快照保证。
- Realm JNI 为实验性内部 API，尚需验证与实际 lazer 数据库文件格式、Windows JNI 加载和当前 Gradle/JDK 版本兼容性。同步失败不影响普通音乐播放。

本地测试：gradlew.bat :desktopApp:test；gradlew.bat :desktopApp:run。

本分支已整合 perf/playback-render-optimization 的单线程 Session 播放、FFT 优化、暂停渲染及播放路径定位。同步仍需 Windows 实机验证。

Realm Kotlin JVM 的 realm_open 自动注册初始化回调，与 IMMUTABLE 模式冲突。因此使用 AUTOMATIC 模式打开独立临时副本，不设置 schema、不调用写事务，原始 client.realm 不受影响。

列表优化：稳定 path key、固定高度轻量行、独立进度条更新、异步扫描曲库；列表滚动期间冻结背景/频谱动画，结束后从最后一帧恢复。圆球与射线起点共用 LOGO_BEAT_SCALE = 0.25f，原 0.8f；射线自身长度参数保持不变。


## 圆球节拍音效

点击中央圆球内部切换音效（默认关闭、应用运行期间有效）。普通拍及小节重拍不同音色，普通拍随机 ±5% 播放速率；开启时圆球按同一谱面节拍白闪。仅有有效 osu! TimingPoints 的曲目触发，普通歌曲保留原 FFT 动画。滚动时仍冻结可视化，不中断音频。音效在现有播放工作线程内混入音乐 PCM，暂停/拖动/切歌遵循 Session 生命周期，已提交声卡的短缓冲无法立即撤回。

原版资源为 ppy/osu-resources 的 CC BY-NC 4.0 音效。用户提供的两份 WAV 已与固定版本原件的 Git blob SHA-1 核对一致。构建时仅复制本地 WAV 到 classpath，构建和运行均不联网获取音效，也不生成任何合成备用声音。资源找不到时音效静音并记录错误，不影响音乐播放。

将两份原版 WAV 放入 desktopApp/src/main/resources/beat-samples/，或使用此前的 desktopApp/beat-samples/、用户 .deskplayer/beat-samples/ 目录。Gradle 不再注册下载或准备音效的联网任务。没有文件时仍可构建，音效保持静音。正常使用 gradlew.bat :desktopApp:run 即可；其他 Gradle 依赖已缓存时也可使用 --offline。打包原件仅限符合 CC BY-NC 4.0 的非商业用途，商业发行须另外获得授权。

顶部「音效 xx%」按钮展开独立音量滑块（0–100%，默认 35%），下一 PCM 帧生效；不改变音乐音量、节拍动画、FFT 或圆球开关状态。0% 仅静音音效，不关闭白闪。设置为本次应用运行期间有效。

参考：
- https://github.com/ppy/osu/blob/master/osu.Game/Screens/Menu/OsuLogo.cs
- https://github.com/ppy/osu/blob/master/osu.Game/Graphics/Containers/BeatSyncedContainer.cs
- https://github.com/ppy/osu-resources/tree/81408e476c3a2e5a0767bfa778e684f0553af169
- https://github.com/ppy/osu-resources/blob/81408e476c3a2e5a0767bfa778e684f0553af169/LICENCE.md

音量面板使用固定宽度 Popup 而非 DropdownMenu，避免 Slider / SubcomposeLayout 的 intrinsic measurement 异常。点击面板外或 Esc 关闭，音量实时更新。原始 WAV 已提交至 src/main/resources/beat-samples/，无需另外下载。
