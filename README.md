<div align="center">

<img src="docs/images/hero-banner.svg" alt="防误触护栏 QuietEdge Hero Banner" width="100%" />

# 防误触护栏 · QuietEdge

**看视频下滑通知栏时，再也不用担心误触亮度与音量手势。**

一款专为 Android 视频播放场景打造的极低开销防误触工具  
透明悬浮护栏 · 亮度 / 音量 / 熄屏时间锁定 · 系统快捷磁贴 · 零轮询

![Platform](https://img.shields.io/badge/Android-7.0%20%E2%80%93%2015%20(API%2024%E2%80%9335)-34D399?style=flat-square&logo=android&logoColor=white)
![Language](https://img.shields.io/badge/Kotlin-2.0.21-7C8CFF?style=flat-square&logo=kotlin&logoColor=white)
![APK Size](https://img.shields.io/badge/Release%20APK-1.7%20MB-38BDF8?style=flat-square)
![Overhead](https://img.shields.io/badge/%E5%90%8E%E5%8F%B0%E5%BC%80%E9%94%80-%E9%9B%B6%E8%BD%AE%E8%AF%A2-FBBF24?style=flat-square)
![License](https://img.shields.io/badge/License-MIT-94A3B8?style=flat-square)

</div>

---

## 为什么做这个应用？

在全屏观看 Bilibili、MX Player、VLC、YouTube 等视频时，很多播放器会在屏幕左半区绑定**上下滑动调节亮度**、右半区绑定**上下滑动调节音量**。  
每次想从屏幕顶部下拉通知栏看消息或调快捷开关时，经常一不小心就把亮度拉爆或音量拉满。

**防误触护栏**通过两层轻量级机制解决这个问题：

1. **入口拦截**：在顶部/侧边边缘放置可自定义尺寸的透明护栏，直接吸收下拉误触手势，底层视频 App 完全感知不到。
2. **数值回弹**：用事件驱动方式锁定系统亮度、媒体音量和熄屏时间，即使发生误触也能瞬间恢复（关闭锁定后自动还原系统原设置）。

---

## 功能亮点

### 1. 顶部防误触护栏 & 侧边收窄保护

<p align="center">
  <img src="docs/images/guard-modes.svg" alt="护栏覆盖模式对比" width="100%" />
</p>

- **4 种顶部覆盖模式**：`双侧顶角（默认）`、`全顶部`、`仅左侧`、`仅右侧`。
- **尺寸精细可调**：护栏高度 `24–96 dp`、单侧宽度 `20%–50%`，实时预览画布与真实悬浮窗共享同一份 [`GuardGeometry`](app/src/main/java/com/quietedge/app/data/GuardGeometry.kt) 坐标计算。
- **半透明着色预览**：调试时开启着色方便对齐播放器手势区，对齐后关闭即可完全隐形（且**零 GPU 绘制开销**）。
- **护栏下滑自动拉出通知栏**：可选开启零事件辅助服务，在护栏区域轻轻下滑即可直接展开系统通知栏。
- **侧边收窄护栏**：可在左右边缘增加 `8–120 dp` 透明保护条缩小视频 App 手势判定范围，并默认**避开系统侧滑返回区**（保留横屏下 `42%` / 竖屏下 `50%` 区域给系统返回手势）。
- **横竖屏与挖孔屏适配**：监听 `onConfigurationChanged` 自动重算位置，支持 `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES`。

### 2. 系统快捷磁贴（Quick Settings Tiles）

| 磁贴名称 | 实现类 | 功能 |
| :--- | :--- | :--- |
| **防误触护栏** | [`GuardTileService`](app/src/main/java/com/quietedge/app/service/GuardTileService.kt) | 通知栏一键开启 / 关闭悬浮护栏 |
| **亮度音量锁** | [`LockTileService`](app/src/main/java/com/quietedge/app/service/LockTileService.kt) | 一键锁定 / 解锁当前系统亮度与媒体音量（可选联动熄屏锁定） |

- Android 13（API 33）及以上支持在应用内点击 **「添加磁贴」** 调用 `StatusBarManager.requestAddTileService` 一键添加。
- 兼容 Android 14+ 新的 `startActivityAndCollapse(PendingIntent)` API。

### 3. 事件驱动锁定（亮度 / 音量 / 熄屏时间）

- **系统亮度锁定**：自动探测机型真实亮度上限（兼容 `255` / `1023` / `2047` / `4095` 等 OEM 扩展范围），默认采用 **AOSP 对数/伽马曲线**（可切换线性）精准对齐系统亮度滑条，并同时监听 `SCREEN_BRIGHTNESS`、`SCREEN_BRIGHTNESS_MODE` 与 `screen_brightness_float` 零轮询回弹；解锁后自动恢复锁定前的亮度与自动亮度开关。
  > **说明**：受 Android 安全机制限制，部分视频 App 直接修改的是**窗口亮度**（`WindowManager.LayoutParams.screenBrightness`），普通第三方应用无法拦截该 API。可搭配：① 加宽顶部/侧边护栏从入口拦截误触；② 开启可选的 **「防刺眼压暗层」**（点击穿透，上限 65% 以确保 Android 12+ 触控正常穿透）。
- **媒体音量锁定**：注册 `BroadcastReceiver` 监听 `android.media.VOLUME_CHANGED_ACTION`，无需额外危险权限，防误触回弹。
- **熄屏时间锁定**：支持临时设为 `15 分钟` / `30 分钟` / `常亮`，关闭锁定后自动还原系统原本的熄屏超时设置。

### 4. 指定应用音量增强（v1.1.0）

- 针对默认声音偏小的视频 App，可为每个应用单独设置**目标媒体音量**与可选的 **`LoudnessEnhancer` 响度增益（`+0 ~ +12 dB`）**。
- 切入目标应用时自动保存原音量并应用增强；下拉通知栏（`SystemUI`）或短暂切回 `QuietEdge` 不会误撤销；切出到其他应用时立即恢复原音量并释放音效对象。
- 若启用了「媒体音量锁定」，会与增强规则自动协同，避免互相拉扯。
- 仅在启用规则时订阅 `TYPE_WINDOW_STATE_CHANGED`（只读包名、不读屏幕内容、零轮询）；未启用时恢复 `eventTypes = 0`。
- 使用 `<queries>` 声明列出桌面应用，无需申请敏感的 `QUERY_ALL_PACKAGES` 权限。
  > **关于「失焦自动暂停」**：`QuietEdge` 悬浮层全程使用 `FLAG_NOT_FOCUSABLE` 且不申请音频焦点，不会打断播放。若某个视频 App 在切后台/失焦时自动暂停，受 Android 沙盒限制普通第三方应用无法阻止其内部回调，建议在播放器内开启「画中画 / 小窗 / 后台播放」。

### 5. LSPosed 增强模式（v2.0.0 · Root / LSPosed）

在同一安装包内集成了零额外体积的 LSPosed 模块（`compileOnly("de.robv.android.xposed:api:82")` + `xposedsharedprefs`）：

- **拦截窗口亮度覆盖**：Hook `Window.setAttributes()`，将目标 App 设置的非负 `screenBrightness` 重置为 `BRIGHTNESS_OVERRIDE_NONE`，彻底服从系统亮度与亮度锁。
- **小窗 / 分屏 / 画中画失焦不暂停**：安全拦截 `Activity.onWindowFocusChanged(false)`、`hasWindowFocus()`、`onTopResumedActivityChanged(false)`（不吞掉 `Activity.onPause()`，避免 `SuperNotCalledException`），也可选全局强制保持焦点。
- **拦截音频焦点抢占**：动态 Hook 目标 App 的 `OnAudioFocusChangeListener`，过滤 `AUDIOFOCUS_LOSS` / `LOSS_TRANSIENT` / `CAN_DUCK`。
- **真正独立的单个 App 音轨音量增强**：Hook `AudioTrack.setVolume` / `setStereoVolume` / `MediaPlayer.setVolume`（`100%–250%` 倍率），并在 `play()` / `start()` 拿到目标 App 独占的私有 `audioSessionId` 挂载 `LoudnessEnhancer`（`+0 ~ +15 dB`，超出 `100%` 的倍率自动折算为 dB 增益，上限 `+18 dB` 保护扬声器），完全不影响其他 App，释放时自动清理防泄漏。
- **作用域隔离**：仅在 LSPosed 中勾选的目标视频 App 内生效，未勾选应用零开销。

### 6. 自适应深色 / 浅色 Material You 界面

<p align="center">
  <img src="docs/images/ui-showcase.svg" alt="深浅色界面设计预览" width="100%" />
</p>

- 遵循系统深浅色切换（Obsidian 深色 / Alabaster 浅色），无多余视觉噪音。
- 顶部内置可切换 **横屏 / 竖屏** 的实时预览画布 [`ScreenPreviewView`](app/src/main/java/com/quietedge/app/ui/ScreenPreviewView.kt)，拖动滑块即时反映真实护栏范围。
- 应用内自带两个与系统样式一致的快捷磁贴预览卡，点击即可同步开关。

---

## 极低性能开销架构

<p align="center">
  <img src="docs/images/architecture.svg" alt="纯事件驱动架构图" width="100%" />
</p>

| 优化维度 | 具体实现 |
| :--- | :--- |
| **零轮询** | 无 `Timer`、无 `Handler.postDelayed` 循环检测，纯 `ContentObserver` / `BroadcastReceiver` 事件驱动 |
| **零空闲常驻** | 当所有开关都关闭时，[`GuardService`](app/src/main/java/com/quietedge/app/service/GuardService.kt) 立即 `stopForeground` 并 `stopSelf()` 退出 |
| **零界面采集** | 可选 [`ShadeAccessibilityService`](app/src/main/java/com/quietedge/app/service/ShadeAccessibilityService.kt) 显式配置 `eventTypes = 0`、`canRetrieveWindowContent = false`，不读取任何屏幕内容 |
| **零过度绘制** | 隐藏预览着色时，护栏 `View` 为 `background = null` + `setWillNotDraw(true)` |
| **轻量依赖** | 仅引入 `core-ktx`、`appcompat`、`material`；启用 R8 代码混淆与资源压缩后安装包仅 **1.7 MB** |

---

## 权限说明

| 权限 | 是否必需 | 用途 |
| :--- | :---: | :--- |
| `SYSTEM_ALERT_WINDOW`（悬浮窗） | 护栏必需 | 绘制透明防误触护栏覆盖层 |
| `WRITE_SETTINGS`（修改系统设置） | 亮度 / 熄屏锁必需 | 写入并在解锁后恢复系统亮度与熄屏时间 |
| `BIND_ACCESSIBILITY_SERVICE`（辅助服务） | 可选 | 仅在护栏下滑时调用 `GLOBAL_ACTION_NOTIFICATIONS` 拉出通知栏，零事件监听 |
| `POST_NOTIFICATIONS`（通知权限） | 可选（Android 13+） | 显示极简静音运行状态通知（含「全部关闭」按钮） |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | 可选 | 避免长时间后台播放视频时护栏服务被系统回收 |

应用**无网络权限**、**无定位权限**、**无存储权限**、**无任何统计或广告 SDK**。

---

## 目录结构

```text
.
├── app/
│   ├── build.gradle.kts                      # 依赖、SDK 版本与 R8 精简配置
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── java/com/quietedge/app/
│       │   │   ├── data/
│       │   │   │   ├── GuardConfig.kt        # 不可变配置模型与边界钳制
│       │   │   │   ├── GuardGeometry.kt      # 护栏矩形纯函数计算（单源真值）
│       │   │   │   └── GuardPrefs.kt         # SharedPreferences 轻量持久化
│       │   │   ├── core/
│       │   │   │   ├── GuardOverlayController.kt  # WindowManager 护栏管理
│       │   │   │   ├── GuardState.kt         # 进程内状态同步与磁贴刷新
│       │   │   │   ├── PermissionHelper.kt   # 权限检查与设置页跳转
│       │   │   │   └── SystemLocksManager.kt # 亮度 / 音量 / 熄屏锁
│       │   │   ├── service/
│       │   │   │   ├── GuardService.kt       # specialUse 极简前台服务
│       │   │   │   ├── GuardTileService.kt   # 磁贴 1：防误触护栏
│       │   │   │   ├── LockTileService.kt    # 磁贴 2：亮度音量锁
│       │   │   │   └── ShadeAccessibilityService.kt # 零事件通知栏下拉
│       │   │   └── ui/
│       │   │       ├── MainActivity.kt       # Material 3 自适应主界面
│       │   │       └── ScreenPreviewView.kt  # 横竖屏实时护栏预览画布
│       │   └── res/                          # 深浅色主题、矢量图标、布局与中文文案
│       └── test/java/com/quietedge/app/
│           └── GuardGeometryTest.kt          # 6 项几何与参数边界单元测试
└── docs/images/                              # README 矢量配图
```

---

## 下载安装

前往 [Releases 页面](https://github.com/NoxiousKoala1/QuietEdge/releases/latest) 下载最新的 `QuietEdge-v1.0.0.apk`（仅 **1.7 MB**），安装后按应用内「权限与性能」引导授予**悬浮窗权限**与**修改系统设置**即可使用。

> 首个版本 APK 使用 debug 密钥签名便于直接安装测试；如正式分发请在 [`app/build.gradle.kts`](app/build.gradle.kts) 中替换为你的正式签名密钥库。

---

## 本地构建与测试

### 环境要求
- JDK 17+
- Android SDK Platform 35（`compileSdk = 35`，`minSdk = 24`）
- Gradle 8.8（AGP `8.6.1`，Kotlin `2.0.21`）

### 构建命令

```bash
# 运行单元测试
gradle testDebugUnitTest

# 构建 R8 压缩版 Release APK（默认使用 debug 签名便于直接安装测试）
gradle assembleRelease

# 通过 ADB 安装到已连接的手机
adb install -r app/build/outputs/apk/release/app-release.apk
```

> **提示**：正式发布时，请在 [`app/build.gradle.kts`](app/build.gradle.kts) 中将 `release` 的 `signingConfig` 替换为你自己的签名密钥库（切勿将 `.jks` / `.keystore` 提交到仓库）。

---

## 开源协议

本项目基于 [MIT License](LICENSE) 开源。
