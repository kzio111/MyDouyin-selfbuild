# MyDouyin 播放信息 · DouyinProbe

LSPosed 模块，作用域是 **MyDouyin 的 Android 客户端**（`dev.margbug.mydouyin.tv`，含 API 22 的 `.legacy` 包），**不是抖音本体**。在这个第三方播放器里刷抖音视频时，一张 196dp 宽、约 112dp 高的紧凑卡片实时显示当前视频的**分辨率、码率（Mbps，可一键切 MB/s）、编码格式（H.264 / H.265）**，以及帧率和解码器（硬解 / 软解）。

基于 LSPosed 的**现代 Xposed API**（`io.github.libxposed:api:102.0.0`，`META-INF/xposed/java_init.list` 入口），不是老的 `XposedBridge` 写法。

![HUD 预览](docs/hud-preview.png)

---

## 1. 为什么这样 hook

MyDouyin 的 `tv/android` 是 Compose + **Media3 1.11.1 ExoPlayer**（`PlaybackController.kt` 里 `setVideoSurfaceView`，`TvVideoSurface.kt` 用 `SurfaceView`/`TextureView` 输出），所以不需要碰它的业务代码，也不需要知道它的 Go 内核：

- `androidx.media3.common.Format` 构造时携带 `width` / `height` / `bitrate` / `sampleMimeType` / `codecs`——HLS/DASH 源会带上真实码率；
- 系统 `MediaCodec.configure(MediaFormat, …)` 给出真正送进解码器的 MIME（H.264/H.265）、裁切后的分辨率、解码器组件名；
- 两者都拿不到码率时（progressive MP4 常见），用进程实时接收速率兜底。

因此模块对播放器的播放逻辑零侵入：不改 URL、不改解码器、不改渲染。

---

## 2. 数据链路

| 数据 | 来源 | 可靠性 |
| --- | --- | --- |
| 编码（H.264/H.265）、分辨率、解码器名 | `MediaCodec#configure(MediaFormat, Surface, MediaCrypto, int)`：`mime` / `width` / `height` / `crop-*` / `frame-rate` | 最高，系统层 |
| 声明码率、`codecs` 串（avc1.640028、hvc1…） | `androidx.media3.common.Format`（以及旧 `com.google.android.exoplayer2.Format`）实例字段 | 高，HLS/DASH 有真实值 |
| 帧率 | `Format.frameRate` / `MediaFormat` 的 `frame-rate`，缺失时用 `MediaCodec.releaseOutputBuffer(index, true)` 计数实测 | 双保险，都没有就不占位置 |
| 引擎自报码率/宽高 | `com.ss.ttvideoengine.TTVideoEngine` / `model.VideoInfo` 同名 getter（存在才 hook） | 中，按类名探测 |
| 实测速率（无声明值时） | `TrafficStats.getUidRxBytes` 差分 + EMA，500ms 采样 | 兜底，播放时基本等于视频下载速率 |

抖音短视频多为 progressive MP4，容器和 `MediaFormat` 常不带 bitrate，所以有声明值显示精确值，没有则显示实测值 `3.87 Mbps`（不再加约等号前缀）。主数值按设置显示 **Mbps（默认）或 MB/s**，副行同时给另一个单位（1 MB/s = 8 Mbps）。

---

## 3. 目录结构

```
DouyinProbe/
├── settings.gradle.kts / build.gradle.kts / gradle.properties
├── tools/build_apk.ps1             # 无 Android Studio 的一条命令构建
├── docs/hud-preview.png
└── app/
    ├── build.gradle.kts            # compileOnly libxposed api 102
    ├── proguard-rules.pro
    └── src/main/
        ├── AndroidManifest.xml
        ├── resources/META-INF/xposed/
        │   ├── java_init.list      # 入口类：com.yq.dyprobe.ProbeModule
        │   ├── module.prop         # minApiVersion / targetApiVersion / staticScope
        │   └── scope.list          # dev.margbug.mydouyin.tv (+ .legacy)
        ├── res/...
        └── java/com/yq/dyprobe/
            ├── ProbeModule.java    # 入口 + 全部 hook
            ├── Probe.java          # 线程安全的事实聚合
            ├── Facts.java
            ├── PlayerFormat.java   # 反射读 Media3/ExoPlayer Format
            ├── Throughput.java     # TrafficStats 实测速率（EMA）
            ├── Codec.java          # MIME/codecs → H.264/H.265、软硬解
            ├── Cfg.java            # 与模块 App 共享设置（Remote Preferences）
            ├── Hud.java            # 悬浮卡片、双击/拖动/长按、遥控器连按
            └── SettingsActivity.java
```

---

## 4. 构建

### 一条命令（不需要 Android Studio）

```powershell
pwsh -File tools/build_apk.ps1                        # dist/DouyinProbe-1.0.0-debug.apk
pwsh -File tools/build_apk.ps1 -VersionName 1.0.1 -VersionCode 2
```

脚本只用 JDK 17，自动下载 build-tools 34、`android-35/android.jar`、libxposed 102 的 `classes.jar` 到 `.build/`，然后 `aapt2 compile → link → javac → d8 → zipalign → apksigner`，输出用调试密钥（`android/android`）签名的 APK。

### Android Studio / Gradle

用 Android Studio 打开本目录，或 `./gradlew :app:assembleRelease`（AGP 8.7.3 / compileSdk 35 / targetSdk 34 / minSdk 26）。

---

## 5. 安装与启用

```bash
adb install -r dist/DouyinProbe-1.0.0-debug.apk
# LSPosed → 模块 → 启用「MyDouyin 播放信息」（作用域已静态锁定 MyDouyin）
adb shell am force-stop dev.margbug.mydouyin.tv
adb shell monkey -p dev.margbug.mydouyin.tv 1
```

模块 App 里的开关经 LSPosed Remote Preferences 即时同步，**改完不用重启播放器**；老版本 LSPosed 不支持 Remote Preferences 时按默认值（全开）工作。

---

## 6. 交互

| 手势 | 作用 |
| --- | --- |
| 单击卡片 | 在 Mbps ↔ MB/s 之间切换主单位（模块 App 里也有「码率用 MB/s 显示」开关） |
| 双击卡片 | 收起为小胶囊：`1080p · 4.12 Mbps · 30fps` |
| 双击胶囊 | 重新展开 |
| 单指拖动 | 移动位置 |
| 长按 | 本次会话隐藏，切页面 / 重开播放器恢复 |
| 遥控器连按两次「确定」 | 同双击（TV 场景，`ViewRootImpl.dispatchKeyEvent` 拦截，第二次按键被吞掉，不会误触播放器） |

卡片直接 `addView` 到播放器 Activity 的 `DecorView`，不需要悬浮窗权限；播放器的 `SurfaceView` 没有 `setZOrderOnTop`，所以卡片稳定压在视频上层。

播放器的播放页像 B 站一样可以自由进出。退出播放页时 Media3 会 `release()` 掉 `MediaCodec`，模块挂在 `MediaCodec.release()` 上清空当前视频的所有数据（分辨率/码率/编码/帧率），700ms 后自动隐藏卡片；再次进入任意视频、解码器重新 `configure` 时会立刻重新出现。这样就不会在列表页残留上一个视频的信息。

---

## 7. 卡片设计

参照两套成熟范式做的紧凑版：Apple「灵动岛」的 **紧凑 / 展开两态**（收起只留一条 `画质 · 码率 · 帧率` 胶囊），以及 Material 3 filled card 的 **tonal surface + hairline 分隔 + 状态 chip**。

落地细节：196dp 固定宽、14dp 圆角、`#F2151B26 → #F2080B10` 纵向渐变、1dp 18% 白描边、8dp 阴影；顶部 28×2dp 青色→紫罗兰强调线；标题行右侧是编码 chip（H.264 绿 / H.265 蓝 / 未知灰）；分辨率 16sp 等宽粗体 + 档位 chip；1px hairline 之下是码率主值（11sp 等宽粗体）、副行（另一单位 + 实测帧率）、解码器、操作提示。整卡约 112dp 高，比首版（196dp 高 / 252dp 宽）小了一半多。

帧率拿不到时**不显示**（不给一行“—”占地方），只有 `Format.frameRate` 或解码输出计数有值时才出现在副行和胶囊里。

---

## 8. 常见问题

**卡片不出现**

- 确认作用域勾的是「MyDouyin」而不是抖音；改动作用域后必须 `am force-stop dev.margbug.mydouyin.tv`。
- `adb logcat -s DyProbe`：应看到 `load into dev.margbug.mydouyin.tv pid=…`，以及 `hooked N constructor(s) of androidx.media3.common.Format`。
- 播放器是 Compose 单 Activity（`MainActivity`），卡片挂在 `callActivityOnResume` 之后，正常首帧播放就会出现。

**分辨率/编码有了，码率是「—」**

流是 progressive MP4，没有声明码率；等 1–2 秒会出现 `≈ x.xx Mbps` 实测值。HLS/DASH 源一般直接显示精确值。

**编码显示「未知」**

该机型解码器没上报 MIME，等 Media3 `Format` 补上；都缺就是解码器没暴露。

**遥控器连按没反应**

部分 TV 盒子的按键走 `Activity.dispatchKeyEvent` 提前消费、到不了 `ViewRootImpl`；此时用模块 App 里的开关控制，或用触屏双击。

---

## 9. 适配

- 播放器升级 Media3：`androidx.media3.common.Format` 字段名稳定，无需改动。
- 想加引擎 getter：在 `ProbeModule#onPackageReady` 加一行
  `hookIntGetter(loader, "com.ss.ttvideoengine.TTVideoEngine", "getXxxBitrate", KIND_BITRATE);`
- 换 HUD 位置：`Hud#layoutParams` 的 `topMargin`。
- 换目标应用：改 `ProbeModule#TARGETS` 与 `META-INF/xposed/scope.list`。

---

## 10. 已知限制

- 只覆盖应用内 ExoPlayer 播放；播放器内嵌 WebView、系统播放器不在范围内。
- 实测速率包含预加载与接口流量，可能高于名义码率，所以只在没有声明码率时作为近似值。
- 只读取播放参数用于展示，不下载、不劫持、不修改视频内容。
