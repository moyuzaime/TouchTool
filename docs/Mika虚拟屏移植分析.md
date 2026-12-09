# Mika 虚拟屏功能移植分析

> **分析对象**：GitHub 仓库 [`wangzan101/Mika`](https://github.com/wangzan101/Mika)（`main` 分支，分析时的最新代码；分析时 `app` 版本 `0.1.55` / `versionCode 56`；Apache-2.0）。
> **目标项目**：本仓库 TouchTool（Android / Java，`minSdk 24`，无障碍服务 + Root/Shizuku 超级用户通道 + 卡片式任务）。
> **说明**：用户给出的“项目背景”为待补充。本文按本仓库现状（`AGENTS.md`、`app/build.gradle.kts`、`AndroidBuildConfig/common.versions.toml`）作为目标项目假设；若实际项目不同，第 2.4 节的分步步骤仍然适用，只需替换其中的类名与文件位置。文中所有 Mika 结论均标注了源码/文档出处，未在源码中出现的功能不做推测。

## 目录

- [0. 结论摘要](#0-结论摘要)
- [1. Mika 虚拟屏功能说明](#1-mika-虚拟屏功能说明)
- [2. 虚拟屏功能移植方案](#2-虚拟屏功能移植方案)
- [3. 其他值得移植的功能分析](#3-其他值得移植的功能分析)
- [4. 总结与建议](#4-总结与建议)
- [附录](#附录)

---

## 0. 结论摘要

1. **Mika 的“虚拟屏”不是投屏、不是分屏，也不是 MediaProjection 镜像**，而是由一个以 **shell 身份（uid 2000）** 运行的辅助进程，通过 `DisplayManager.createVirtualDisplay` 在系统里真正创建的一块**二级显示屏**；画面通过 App 进程里的 `ImageReader` 接收，App 可以像操作主屏一样在这块屏上启动、点击、输入、读屏。
2. 因此，**移植的核心不是“找一套虚拟屏 API”，而是“获得一个 shell/root 身份的长驻进程 + 一套按屏路由的动作层”**。普通 App 即使能建出一块虚拟屏，也拿不到 `TRUSTED`（需要 `ADD_TRUSTED_DISPLAY`）和 `INTERNAL_SYSTEM_WINDOW`，系统会拒绝把别的 App 的普通 Activity 启动上去；Mika 自己也是靠“无线调试内置助手”或“Shizuku UserService”拿到这个身份的。
3. TouchTool 的现状比一般项目更有利：已经有 **Shizuku UserService**（`IShizukuService`）、**Root shell 通道**、**无障碍的 `flagRetrieveInteractiveWindows` / `canTakeScreenshot` / `canPerformGestures`**。缺的是：AIDL 没有显示相关方法、`AppUtil.getWindows()` 只读主屏、`runGesture()` 没有 `displayId`、`OpenAppAction` 不能指定屏、任务运行上下文没有“目标屏幕”这一维。
4. 推荐的落地顺序：**P0 特权通道扩显示能力 + `DisplaySession`** → **P1 任务级“主屏/虚拟屏”路由 + 无障碍按屏读取/手势** → **P2 启动到指定屏、截图、按键注入、生命周期清理** → **P3 拟人化手势、屏幕变化检测、静音、接管等增强**。
5. 风险主要集中在：机型/ROM 对 `ADD_TRUSTED_DISPLAY` 等权限的裁剪、Shizuku 进程里包名与 uid 不匹配、Android 12/13 上主屏焦点被短暂抢走、输入法弹出位置、横竖屏适配、系统弹窗跑到主屏、部分 App 拒绝在副屏运行，以及 Shizuku 用户服务版本缓存的坑（TouchTool 的 `versionCode` 恒为 1，更新 APK 后可能仍跑旧服务，见 2.7）。

### 0.1 评估标准

本文对所有“是否值得移植”的判断，默认按以下四个维度衡量（1–5 分，5 最好/最高）：

| 维度 | 含义 | 判断依据 |
|---|---|---|
| 可移植性 | 与 TouchTool 现有架构的契合度 | Java/无障碍/Root/Shizuku/卡片任务；是否需要重写执行引擎 |
| 实用性 | 对“任务稳定跑完”的实际帮助 | 是否解决真实失败场景：读不到、点不准、启动失败、被用户打断 |
| 实现成本 | 人力与维护成本 | 代码量、权限/ROM 适配、测试矩阵；5 = 半天内可落地 |
| 风险 | 引入后的不确定性 | ROM 差异、系统限制、合规、账号风控、长期维护负担；5 = 风险最低 |

虚拟屏方案的取舍在第 2 章展开，其他功能的逐项打分见 3.2。

---

## 1. Mika 虚拟屏功能说明

### 1.1 功能定位与用户价值

Mika 的卖点是“用户照常用手机，AI 在后台的另一块屏幕上操作 App”。对应到源码，这块屏叫 **AgentDisplay**（`app/src/main/java/com/wangzan101/mika/cap/phone/display/AgentDisplay.kt`），架构文档里称“虚拟屏/背景屏”。

它带来的直接能力：

- 任务打开 App、点击、输入、滑动、读屏时，**主屏不受打扰**；任务画面可以只在聊天页的小窗或“后台屏”页里预览。
- **截图不依赖 MediaProjection**：画面由虚拟屏自己的 `Surface` 输出到 App 进程的 `ImageReader`，没有系统录屏授权弹窗，也没有“正在录制屏幕”的常驻提示。
- Android 14 起虚拟屏有**自己的焦点**（`FLAG_OWN_FOCUS` + `FLAG_STEAL_TOP_FOCUS_DISABLED`），任务在副屏上打字/弹输入法不会打断主屏输入。
- 同一个 App 可以被“挪”到主屏交给用户处理（接管），处理完再挪回虚拟屏（`ShellService.moveTask` / `TaskGate` / `Takeover`）。

### 1.2 运行原理

#### 1.2.1 组件与职责

| 组件 | 代码位置 | 职责 |
|---|---|---|
| `AgentDisplay` | `app/.../cap/phone/display/AgentDisplay.kt` | App 进程侧的屏会话：持有 `ImageReader`，把 `Surface` 交给特权进程建屏，限速收帧、转正、出 PNG/Bitmap，释放屏 |
| `LazyDisplay` | `app/.../cap/phone/display/LazyDisplay.kt` | 懒建屏：任务第一次需要打开 App/系统命令/事件时才建，纯网页任务不建 |
| `IMikaShell` | `app/src/main/aidl/com/wangzan101/mika/shell/IMikaShell.aidl` | App ↔ 特权进程的 Binder 协议：`createDisplay`、`releaseDisplay`、`startApp`、`injectTap`、`injectKey`、`injectStroke`、`moveTask`、`topTaskId` 等 |
| `ShellService` | `app/.../cap/phone/shell/ShellService.kt` | 特权进程内的服务实现：建屏、启动 App、注入、任务查询、多用户、剪贴板、音频等 |
| `ShellDisplayOps` | `app/.../cap/phone/shell/ShellDisplayOps.kt` | 建屏细节：`DisplayManager.createVirtualDisplay`、flags、全屏窗口模式、IME 策略、方向监听、保活 |
| `ShellLaunchOps` | `app/.../cap/phone/shell/ShellLaunchOps.kt` | 启动细节：`IActivityTaskManager.startActivityAsUser` + `ActivityOptions.setLaunchDisplayId`，失败回退 `am start --display` |
| `ShellInputOps` | `app/.../cap/phone/shell/ShellInputOps.kt` | 输入注入：`InputManager.injectInputEvent`、按键定向注入、`input -d` 回退 |
| `ScreenAccessibility` | `app/.../cap/phone/a11y/ScreenAccessibility.kt` | 无障碍侧：按 `displayId` 读窗口、按 `displayId` 下发手势、按屏分发事件 |
| `AndroidScreen` | `app/.../cap/phone/a11y/AndroidScreen.kt` | 把“屏会话 + 无障碍 + 启动/注入”组装成任务可用的手机端口 |
| `ShizukuShellUserService` | `app/.../cap/phone/shell/ShizukuShellUserService.kt` | Shizuku UserService 入口：在 shell 身份进程里直接复用 `ShellService` |
| `HelperHub` / `HelperProcess` | `app/.../cap/phone/shell/` | 无线调试内置助手：`app_process` 启动、provider 交接、nonce/签名核对 |

#### 1.2.2 一次完整调用链

```mermaid
sequenceDiagram
    participant T as 任务(TaskRun)
    participant D as AgentDisplay(App 进程)
    participant H as 特权服务(ShellService)
    participant S as system_server
    participant A as 目标 App

    T->>D: LazyDisplay.get() / 首次需要手机动作
    D->>D: ImageReader.newInstance(w, h, RGBA_8888, 2)
    D->>H: createDisplay(reader.surface, w, h, dpi)
    H->>S: DisplayManager.createVirtualDisplay("mika-agent", ..., flags)
    S-->>H: VirtualDisplay(displayId)
    H->>S: setFullscreenWindowingMode / setDisplayImePolicy / 方向监听 / 保活
    H-->>D: displayId
    T->>H: startApp(displayId, packageName)
    H->>S: IActivityTaskManager.startActivityAsUser(ActivityOptions.setLaunchDisplayId)
    S->>A: 在 displayId 上启动 Activity
    A-->>D: 画面帧写入 ImageReader
    T->>D: latestFramePng() / latestFrameBitmap()
    T->>H: injectTap(displayId, x, y) / injectKey(displayId, keyCode)
    H->>S: InputManager.injectInputEvent(event.setDisplayId)
    S->>A: 触摸 / 按键
    T->>H: releaseDisplay(displayId)
    H->>S: VirtualDisplay.release()（FLAG_DESTROY_CONTENT_ON_REMOVAL 随屏销毁内容）
```

#### 1.2.3 关键实现细节

**（1）建屏用的是 `DisplayManager.createVirtualDisplay`，不是 MediaProjection。**

`ShellDisplayOps.createVirtualDisplay`（`app/.../cap/phone/shell/ShellDisplayOps.kt:16-26`）：

```kotlin
val flags = displayFlags(Build.VERSION.SDK_INT, trusted)
val vd = displayManager.createVirtualDisplay("mika-agent", width, height, dpi, surface, flags)
val id = vd.display.displayId
synchronized(displays) { displays[id] = vd }
setFullscreenWindowingMode(id)
ensureOrientationWatch()
setImePolicy(id)
if (DisplayAwake.needed(flags, FLAG_OWN_DISPLAY_GROUP, displayGroup(id))) awake.start(id)
return id
```

`displayFlags` 的取值（`ShellService.kt:722-753`）：

| Flag | 值 | 作用 | 版本 |
|---|---|---|---|
| `VIRTUAL_DISPLAY_FLAG_PUBLIC` | `1 shl 0` | 公开屏，其他 App 可被启动到这块屏 | 全版本 |
| `VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY` | `1 shl 3` | 只显示这块屏自己的内容，**不镜像主屏** | 全版本 |
| `VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH` | `1 shl 6` | 支持触摸 | 全版本 |
| `VIRTUAL_DISPLAY_FLAG_ROTATES_WITH_CONTENT` | `1 shl 7` | 随内容旋转 | 全版本 |
| `VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL` | `1 shl 8` | 释放屏时销毁上面的内容（App 窗口随之结束） | 全版本 |
| `VIRTUAL_DISPLAY_FLAG_TOUCH_FEEDBACK_DISABLED` | `1 shl 13` | 关闭触摸反馈 | 13+ |
| `VIRTUAL_DISPLAY_FLAG_TRUSTED` | `1 shl 10` | 可信屏 | 13+（需 `ADD_TRUSTED_DISPLAY`） |
| `VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP` | `1 shl 11` | 自成一个显示组，唤醒它不点亮主屏 | 13+ |
| `VIRTUAL_DISPLAY_FLAG_ALWAYS_UNLOCKED` | `1 shl 12` | 不随设备锁屏 | 13+ |
| `VIRTUAL_DISPLAY_FLAG_OWN_FOCUS` | `1 shl 14` | 有自己的焦点 | 14+ |
| `VIRTUAL_DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED` | `1 shl 16` | 不抢主屏的顶层焦点 | 14+ |

源码还处理了一个关键兼容问题：有的系统 shell 没有 `ADD_TRUSTED_DISPLAY`，带 `TRUSTED` 会抛 `SecurityException`，于是**去掉可信标志再建一次**（`ShellService.kt:93-110`），代价是这块屏没有自己的焦点，主屏焦点可能被短暂影响。

**（2）画面输出到 App 进程的 `ImageReader`。**

`AgentDisplay` 构造时先 `ImageReader.newInstance(bufferWidth, bufferHeight, PixelFormat.RGBA_8888, 2)`，再把 `reader.surface` 通过 Binder 传给特权进程建屏（`AgentDisplay.kt:35, 71-86`）。收帧时限速 ≤10 帧/秒（`FRAME_INTERVAL_MS = 100`），用 `acquireLatestImage()` 丢弃旧帧；`rowStride` 可能大于宽，所以整帧位图按 `rowStride/pixelStride` 宽分配，并处理最后一行没有填充的情况（`copyStridedFrame`）。

**（3）App 启动到指定屏。**

`ShellLaunchOps` 用反射调用 `IActivityTaskManager.startActivityAsUser` 的 12 参数版本，参数里带 `ActivityOptions.setLaunchDisplayId(displayId)`（`ShellLaunchOps.kt:43-57, 84-104`），以 shell 包名启动；失败回退 `am start --display <id> -n <component>`。启动前会检查“用户是否正在主屏用这个 App”，若是则返回 `START_IN_USE_ON_MAIN`，不把用户正在看的界面挪走。

**（4）输入注入带 `displayId`。**

- 触摸：`MotionEvent` 上通过反射 `setDisplayId(displayId)`，再 `InputManager.injectInputEvent(event, mode)`（`ShellInputOps.kt:34-43`）。
- 按键：因为系统按键按“焦点窗口”路由、不认事件上的 displayId，Mika 在 Android 13+ 用隐藏重载 `injectInputEvent(event, mode, targetUid)` **定向投给该屏顶部任务的 uid**；没有定向能力时退回非定向注入，再退回 `input -d <id> keyevent`（`ShellInputOps.kt:68-100`）。
- 一笔有节奏的滑动：`injectStroke(displayId, xs, ys, times)` 按时间逐点注入，时间上限约 10 秒（`ShellInputOps.kt:180-201`）。

**（5）读屏按 `displayId`。**

无障碍侧在 Android 11+ 用 `getWindowsOnAllDisplays()` 取指定屏的窗口，Android 11 以下只支持主屏（`ScreenAccessibility.kt:135-143`）；手势用 `GestureDescription.Builder.setDisplayId(displayId)`（`ScreenAccessibility.kt:159-186`）；事件在 Android 13+ 直接 `event.displayId`，更早按 `windowId` 遍历各屏窗口反查（`ScreenAccessibility.kt:252-267`）。

**（6）释放即销毁。**

`AgentDisplay.release()` → `shell.releaseDisplay(displayId)` → `VirtualDisplay.release()`（`ShellService.kt:172-181`）。因为建屏带了 `DESTROY_CONTENT_ON_REMOVAL`，屏上的 App 窗口随屏结束；Mika 在任务收尾时还会按“保留/关闭”策略决定哪些 App 任务挪到主屏后面、哪些随屏关掉（`ShellService.finishDisplay` / `AppsAfterTask.kt`）。

**（7）shell 进程里的“包名”必须伪装成 `com.android.shell`。**

系统服务不只看 uid，还会核对“包名是否属于调用方 uid”（`DisplayManagerService.validatePackageName`、`ClipboardManager` 等）。Shizuku UserService 的 uid 是 2000，但默认 Context 的包名是 App 自己的；直接拿它取 `DisplayManager` 会失败。Mika 的 `ShellContext` 覆盖 `getPackageName()`/`getOpPackageName()`/`getAttributionSource()`，统一报 `com.android.shell`（`app/.../cap/phone/shell/ShellContext.kt`）。这是移植时最容易忽略、也最容易踩的一步。

### 1.3 关键代码索引

| 能力 | 文件 | 关键方法/说明 |
|---|---|---|
| 建屏、释放、调整尺寸 | `app/.../cap/phone/display/AgentDisplay.kt` | `init`、`resize`、`release`、`latestFramePng` |
| 建屏 flags/窗口模式/IME/方向/保活 | `app/.../cap/phone/shell/ShellDisplayOps.kt` | `createVirtualDisplay`、`setFullscreenWindowingMode`、`setImePolicy`、`syncDisplayOrientations` |
| 屏能力协议 | `app/src/main/aidl/.../IMikaShell.aidl` | `createDisplay` / `releaseDisplay` / `resizeDisplay` / `startApp` / `inject*` / `moveTask` |
| 启动 App 到屏 | `app/.../cap/phone/shell/ShellLaunchOps.kt` | `launchOptions`、`startAsShell`、`start` |
| 输入注入 | `app/.../cap/phone/shell/ShellInputOps.kt` | `inject`、`injectTo`、`sendKey`、`sendTap`、`sendStroke` |
| 无障碍按屏读/手势 | `app/.../cap/phone/a11y/ScreenAccessibility.kt` | `windowsOn`、`gesture`、`eventsFor`、`displayOf` |
| 任务侧组装 | `app/.../cap/phone/a11y/AndroidScreen.kt` | `displayId`、`ensureDisplay`、`snapshot`、`screenshotPng` |
| Shizuku 入口 | `app/.../cap/phone/shell/ShizukuShellUserService.kt` | `ShizukuShellUserService` 直接委托 `ShellService` |
| 无线调试助手 | `app/.../cap/phone/shell/HelperHub.kt`、`HelperProcess.kt` | `app_process` 启动、provider 交接、nonce 校验 |
| 屏方向 | `app/.../cap/phone/shell/DisplayOrientationWatch.kt`、`DisplayOrientation.kt` | 监听任务栈，按应用窗口比例纠正屏方向 |

### 1.4 版本、权限与设备依赖

| 项目 | Mika 的要求/做法 | 对移植的含义 |
|---|---|---|
| 最低系统 | `minSdk 29`；**操作手机 App 要求 Android 12+**，推荐 14+（`README.md` “Which phones”） | 读屏/手势需要 30+；建屏的 trusted/own-focus 标志需要 33/34；低版本要功能降级 |
| 创建/使用虚拟屏的权限 | 能承载其他 App 的屏需要 `VIRTUAL_DISPLAY_FLAG_TRUSTED`（`ADD_TRUSTED_DISPLAY`）和 `INTERNAL_SYSTEM_WINDOW`（启动到副屏时 `canPlaceEntityOnDisplay` 会检查）；`com.android.shell` 是平台签名，持有这些权限，普通 App 没有。系统还会校验“包名属于调用方 uid”，所以 shell 进程里必须用 `com.android.shell` 的包名（Mika `ShellContext`），不能用 App 自己的包名 | 必须有 shell/root 身份的长驻进程，并在其中伪造 shell 包名；这是移植的硬门槛 |
| 特权来源 | ① 手机“无线调试”配对后 `app_process` 启动内置助手（uid 2000）；② Shizuku UserService（官方 API，`ShizukuShellUserService`）；③ root 模式（`startShellHelper`，先降权到 2000）。三者都在进程内用 `ShellContext` 伪装成 `com.android.shell` | TouchTool 已有 Shizuku 与 Root 通道，优先复用 Shizuku UserService，并补 `ShellContext` |
| 读屏 | 无障碍服务需 `flagRetrieveInteractiveWindows`；Android 11+ 的 `getWindowsOnAllDisplays` | TouchTool 的无障碍配置已具备该 flag |
| 手势 | `canPerformGestures` + `GestureDescription.Builder.setDisplayId`（30+） | TouchTool 已具备 `canPerformGestures` |
| 截图 | 不需要 MediaProjection；`ImageReader` 直接取帧；`FLAG_SECURE` 窗口仍是黑的 | TouchTool 现有 `CaptureService`（MediaProjection）可保留给主屏截图 |
| 输入法 | 用隐藏接口 `setDisplayImePolicy(LOCAL)` 让输入法出现在虚拟屏而不是主屏（Mika 在 Android 14 真机实测 LOCAL 可行） | 需要隐藏 API/反射，失败时输入法可能弹在主屏 |
| 方向 | 14+ 监听任务栈，按应用窗口比例 `freezeDisplayRotation` 或 `wm user-rotation -d <id> lock <rotation>` | 12/13 上横屏 App 可能被缩在竖屏里加黑边 |
| 保活 | 自成一组的屏需持续 `userActivity(displayId, ...)`；**不退回会点亮主屏的全局唤醒** | 需要 per-display 电源接口，拿不到就不保活 |
| 静音 | 虚拟屏上的 App 仍会出声；用 `appops set <pkg> PLAY_AUDIO ignore` 静音，并记录原值以便恢复 | 属于产品体验增强，不是建屏必需 |

### 1.5 与常见替代方案的对比

| 方案 | 能否承载其他 App | 画面来源 | 权限/授权 | 输入/读屏 | 结论 |
|---|---|---|---|---|---|
| **Mika 方案：shell 建 VirtualDisplay** | 可以（`PUBLIC` + `setLaunchDisplayId`） | 自有 `Surface` → `ImageReader` | 需要 shell/root 长驻进程（`TRUSTED` + `INTERNAL_SYSTEM_WINDOW`） | 无障碍按屏读 + 按屏手势；按键需定向注入 | 功能最完整，门槛最高 |
| MediaProjection 建 VirtualDisplay | 不可靠：投影会话通常按镜像语义创建，且每次要用户授权 | 主屏镜像 | 每次录屏授权 + 常驻提示 | 可读主屏；副屏上的 App 无法独立启动 | 只适合“截主屏”，不适合“后台操作 App” |
| `settings put global overlay_display_devices` | 可以创建 overlay 屏，但属于全局开发者设置 | 系统合成 | 需要 `WRITE_SECURE_SETTINGS`（adb/root 一次） | 无障碍/输入支持因 ROM 而异，无法拿到自有 Surface | 可作为无 Shizuku 时的最后兜底，不建议产品化 |
| 分屏/画中画/悬浮窗 | 仍占用主屏或前台 | 主屏 | 普通权限 | 正常 | 无法实现“用户照常用手机” |
| 云手机/模拟器 | 可以 | 远端 | 服务器成本 | 与真机能力脱节 | 与本需求不同 |

### 1.6 这个功能没有做什么（边界）

基于源码与文档，Mika 的虚拟屏**不包含**以下能力，移植时不要预期：

- **不是主屏镜像**：`OWN_CONTENT_ONLY` 明确不复制主屏内容；它是一块“空屏”，需要把 App 启动上去。
- **不隔离数据/账号**：仍是同一个 Android 用户、同一份应用数据；不是“应用分身”或沙箱（Mika 另有 `AppCopies` 多用户能力，但那是另一套逻辑）。
- **不能绕过 `FLAG_SECURE`**：支付、密码等防截屏页面在虚拟屏上同样截不到。
- **不虚拟化硬件**：相机、传感器、定位、通话仍是真机的。
- **不保证所有 App 可用**：部分 App 会检测副屏、拒绝在副屏启动，或把关键弹窗放到主屏；Mika 有“主屏冒泡检测/挪回”等补偿逻辑（`MainScreenWatch`、`MainScreenSpill`），但不是万能。
- **不是无权限方案**：普通 App 即使能创建一块虚拟屏，也拿不到把其他 App 启动上去所需的 `TRUSTED`/`INTERNAL_SYSTEM_WINDOW`；必须有 shell/root 身份。

---

## 2. 虚拟屏功能移植方案

### 2.1 移植目标与验收标准

**目标**：让 TouchTool 的任务可以选择在“主屏”或“虚拟屏”上运行；选择虚拟屏时，任务对 App 的启动、读节点、点击、滑动、输入、截图、等待都在虚拟屏上完成，主屏不受打扰；任务结束或异常时正确释放。

**验收标准（MVP）**：

1. 新建/编辑任务时可选择运行屏幕（主屏/虚拟屏），默认主屏，旧任务行为不变。
2. 虚拟屏模式下：
   - 首次需要手机动作时懒创建虚拟屏，尺寸/密度与主屏一致；
   - `打开App` 能把目标 App 启动到虚拟屏；
   - `查找节点`、`点击节点`、`点击坐标`、`滑动`、`输入文本`、`返回键` 作用于虚拟屏；
   - `截图` 能拿到虚拟屏画面（不弹 MediaProjection 授权）；
   - 任务结束释放虚拟屏，屏上的 App 随之结束（或按配置保留到主屏后面）。
3. 没有 Root/Shizuku 时，虚拟屏选项置灰并给出提示；选择虚拟屏但创建失败时回退主屏并记录日志。
4. 主屏模式完全不受影响（回归测试通过）。

**依赖清单**：

| 依赖 | 用途 | TouchTool 现状 | 备注 |
|---|---|---|---|
| Shizuku API（`shizuku-api`/`provider`） | UserService 特权通道 | 已有（13.1.5） | 主力方案 |
| Root（`su`） | 备用特权通道 | 已有（命令式） | 二期做常驻 helper，或让 Shizuku 以 root 启动但降权 2000 |
| Android 30+ | `getWindowsOnAllDisplays`、`setDisplayId` | `minSdk 24`，需运行时判断 | 低版本隐藏虚拟屏入口 |
| Android 33/34 | trusted / own focus flags | 运行时判断 | 失败则去掉 trusted 重试 |
| 无障碍服务 | 按屏读节点/手势 | 已有 | 需 `flagRetrieveInteractiveWindows`、`canPerformGestures` |
| `HiddenApiBypass` | 反射隐藏 API | 已有（6.2） | 注入、启动、`DisplayManager` 构造 |
| `ImageReader` / `Surface` | 画面接收 | 系统 API | 无额外依赖 |
| 真机测试设备 | 兼容性验证 | 需准备 | Android 12/13/14/15 + 主流 ROM |

### 2.2 目标项目现状评估

| 能力 | TouchTool 现状 | 缺口 |
|---|---|---|
| 特权通道 | `ShizukuSuperUser` 绑定 `IShizukuService`（Shizuku UserService）；`RootSuperUser` 通过 `su` 跑命令 | Shizuku 通道可直接扩展；Root 通道目前是“命令式”，没有长驻 Binder，需额外方案 |
| AIDL | `IShizukuService` 只有 `runCommand`、流式命令、蓝牙/WiFi 连接（`app/src/main/aidl/.../IShizukuService.aidl:7-21`） | 没有 `createDisplay` / `releaseDisplay` / `startApp` / `inject*` |
| 无障碍 | `SelectToSpeakService` 继承 `MainAccessibilityService`；配置含 `flagRetrieveInteractiveWindows`、`canPerformGestures`、`canTakeScreenshot`、`canRetrieveWindowContent`（`res/xml/accessibility_service.xml`） | `AppUtil.getWindows()` 只调 `service.getWindows()`（主屏）；`runGesture()` 没有 `displayId` |
| 节点读取 | `NodeInfo.getWindows()` / `AppUtil.getWindows()` 全局静态，约 16 处调用 | 需要按 `displayId` 重载并让动作传入当前屏 |
| 启动 App | `OpenAppAction` 用 `context.startActivity(intent)`（`bean/action/app/OpenAppAction.java:113-175`） | 需要“启动到指定屏”的特权通道；普通 `startActivity` 不能可靠放到副屏 |
| 截图 | `CaptureService` 用 MediaProjection 建 `AUTO_MIRROR` 虚拟屏（`service/capture/CaptureService.java:162`） | 虚拟屏截图应走 `ImageReader` 帧，不走投影 |
| 任务上下文 | `TaskRunnable` 持有任务/日志/变量，无“目标屏幕” | 需要新增运行期显示上下文 |
| 输入 | 文本输入走节点 `ACTION_SET_TEXT`/粘贴；手势走 `dispatchGesture` | 键盘事件需要 `input -d` 或定向注入；手势需要 `setDisplayId` |
| SDK | `minSdk 24`，`targetSdk` 由 `common.versions` 配置 | 需要 30/31/33/34 的分级降级 |

**结论**：TouchTool 的改造面集中在“特权通道 + 无障碍按屏 + 动作路由”三处，不需要重写任务引擎。

### 2.3 总体设计

```mermaid
flowchart LR
    A[TaskRunnable<br/>运行上下文] --> B{DisplayRouter<br/>目标屏}
    B -->|主屏 DEFAULT_DISPLAY| C[现有动作路径]
    B -->|虚拟屏| D[DisplaySession<br/>懒创建/持帧/释放]
    D --> E[IShizukuService / Root Helper]
    E --> F[VirtualDisplay]
    C --> G[AccessibilityService]
    E --> H[启动 App / 注入按键]
    D --> I[ImageReader → 截图/预览]
    G --> J[目标 App]
    F --> J
```

设计原则：

1. **默认主屏**：`displayId` 默认 `Display.DEFAULT_DISPLAY`，所有旧任务、旧动作在未显式指定时不改行为。
2. **按任务路由，不按动作堆参数**：`TaskRunnable` 持有 `DisplayTarget`，动作通过 `runnable.getDisplayId()` 取当前屏；需要独立指定屏幕的动作（如“打开App”）再加可选“目标屏幕”针脚。
3. **懒创建、统一释放**：仿 Mika 的 `LazyDisplay`，第一次需要手机动作时建屏；`TaskRunnable` 的 `finally` 统一释放。
4. **能力失败即降级**：建屏失败、无特权通道、API 不支持时回退主屏并提示，不阻塞任务。
5. **只改必要基类**：按仓库约定，不为单个功能改共享基类；新增 `DisplaySession`、`DisplayRouter` 独立类，动作侧只加“取 displayId”的入口。

### 2.4 分阶段实施步骤

#### 2.4.0 实施顺序（TL;DR）

1. 能力探测与开关（阶段 0）：决定“能不能用虚拟屏、默认用哪块屏”。
2. 特权通道 + 建屏（阶段 1）：AIDL、`ShellContext`、`DisplayFlags`、`ShizukuService.createDisplay`。
3. App 侧 `DisplaySession`（阶段 2）：`ImageReader`、收帧、截图、释放。
4. 任务显示路由（阶段 3）：`TaskRunnable.displayId`、任务级“主屏/虚拟屏”。
5. 无障碍按屏（阶段 4）：`getWindowsOnAllDisplays`、`setDisplayId`、事件过滤。
6. 启动/截图/按键（阶段 5、6）：`startActivityAsUser`、`ImageReader` 截图、`input -d`。
7. 生命周期与清理（阶段 7）：任务结束、停止、服务死亡、进程重启。
8. UI、提示与测试矩阵（阶段 8）。

#### 阶段 0：能力探测与开关（0.5–1 人日）

1. 新增 `SettingKeys.TASK_DISPLAY_MODE`（全局默认：主屏/虚拟屏）与任务级 `Task.displayMode`（0=跟随全局，1=主屏，2=虚拟屏），旧 JSON 缺字段时按 0 处理。
2. 新增能力探测 `DisplayCapability`：
   - `Build.VERSION.SDK_INT >= 30` 才能读副屏窗口/手势；
   - `SuperUser` 当前通道可用（Shizuku 已绑定或 Root 可用）；
   - `PackageManager.hasSystemFeature(PackageManager.FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS)` 仅作提示，不作为硬门槛（Mika 的代码里未见以此作为建屏前提；实际以建屏/启动结果为准，需真机验证）。
3. 设置页/任务菜单加“运行屏幕”入口；无特权通道时置灰并提示“需要 Root 或 Shizuku”。

#### 阶段 1：特权通道增加显示能力（2–4 人日）

**1.1 扩展 AIDL**（`app/src/main/aidl/top/bogey/touch_tool/service/super_user/shizuku/IShizukuService.aidl`）：

```aidl
import android.view.Surface;
import android.os.Bundle;

interface IShizukuService {
    // ... 现有方法保持不变 ...
    int createDisplay(in Surface surface, int width, int height, int densityDpi) = 8;
    boolean resizeDisplay(int displayId, in Surface surface, int width, int height, int densityDpi) = 9;
    void releaseDisplay(int displayId) = 10;
    int startAppOnDisplay(int displayId, String packageName) = 11;
    boolean moveTaskToDisplay(int taskId, int displayId) = 12;
    int topTaskId(int displayId) = 13;
    boolean injectTap(int displayId, int x, int y) = 14;
    boolean injectKey(int displayId, int keyCode) = 15;
    boolean injectStroke(int displayId, in int[] xs, in int[] ys, in long[] times) = 16;
    Bundle runCommandOnDisplay(int displayId, String command) = 17;
}
```

> AIDL 的 `Surface` 需要在 `app/build.gradle.kts` 保持 `aidl = true`（已开启）；方法编号必须连续且与实现一致，追加在末尾，不要改动已有编号。

**1.2 在 `ShizukuService` 中实现建屏**（`service/super_user/shizuku/ShizukuService.java`）：

> 先在 `ShizukuService` 里补一个 `Map<Integer, VirtualDisplay> displays` 字段，并在 `destory()` 中逐个 `release()`（与 Mika 的 `ShellService.releaseAll` 对应）；下面的代码是示意，异常分支、日志与字段初始化按项目风格补齐。

```java
@Override
public int createDisplay(Surface surface, int width, int height, int dpi) {
    if (surface == null || !surface.isValid()) return -1;
    try {
        int flags = DisplayFlags.of(Build.VERSION.SDK_INT, true); // 见下
        VirtualDisplay vd = displayManager().createVirtualDisplay(
                "touch-tool", width, height, dpi, surface, flags);
        if (vd == null) return -1;
        int id = vd.getDisplay().getDisplayId();
        displays.put(id, vd);
        return id;
    } catch (SecurityException e) {
        // 某些 ROM 的 shell 没有 ADD_TRUSTED_DISPLAY：去掉可信标志重试
        try {
            int flags = DisplayFlags.of(Build.VERSION.SDK_INT, false);
            VirtualDisplay vd = displayManager().createVirtualDisplay(
                    "touch-tool", width, height, dpi, surface, flags);
            int id = vd.getDisplay().getDisplayId();
            displays.put(id, vd);
            return id;
        } catch (Throwable t) {
            AppLog.e("Display", "createDisplay without trusted flags failed", t);
            return -1;
        }
    } catch (Throwable t) {
        AppLog.e("Display", "createDisplay failed", t);
        return -1;
    }
}
```

`DisplayFlags.of` 按 1.2.3 节的表实现，可直接用下面的常量与拼装逻辑（与 Mika `ShellService.displayFlags` 等价）：

```java
static final class DisplayFlags {
    static final int PUBLIC = 1;
    static final int OWN_CONTENT_ONLY = 1 << 3;
    static final int SUPPORTS_TOUCH = 1 << 6;
    static final int ROTATES_WITH_CONTENT = 1 << 7;
    static final int DESTROY_CONTENT_ON_REMOVAL = 1 << 8;
    static final int TRUSTED = 1 << 10;
    static final int OWN_DISPLAY_GROUP = 1 << 11;
    static final int ALWAYS_UNLOCKED = 1 << 12;
    static final int TOUCH_FEEDBACK_DISABLED = 1 << 13;
    static final int OWN_FOCUS = 1 << 14;
    static final int STEAL_TOP_FOCUS_DISABLED = 1 << 16;

    static int of(int sdk, boolean trusted) {
        int flags = PUBLIC | OWN_CONTENT_ONLY | SUPPORTS_TOUCH
                | ROTATES_WITH_CONTENT | DESTROY_CONTENT_ON_REMOVAL;
        if (sdk >= 33) {
            flags |= TOUCH_FEEDBACK_DISABLED;
            if (trusted) flags |= TRUSTED | OWN_DISPLAY_GROUP | ALWAYS_UNLOCKED;
        }
        if (sdk >= 34 && trusted) flags |= OWN_FOCUS | STEAL_TOP_FOCUS_DISABLED;
        return flags;
    }
}
```

`DisplayFlags` 里的数值与 `DisplayManager` 的隐藏常量一一对应，不要直接引用 SDK 里不存在的常量名（`TRUSTED`/`OWN_FOCUS` 等在部分编译 SDK 中没有公开）。

`displayManager()` 不能直接用 `context.getSystemService(...)`：

```java
// 错误：getSystemService 返回的 DisplayManager 绑定的是底层 ContextImpl，包名仍是 App 自己的
// DisplayManager dm = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);

// 正确：用 ShellContext 反射构造，让 DisplayManager 持有“包名 = com.android.shell”的 Context
DisplayManager dm = DisplayManager.class
        .getDeclaredConstructor(Context.class)
        .newInstance(new ShellContext(systemContext));
```

**关键：包名必须与 uid 匹配**。`DisplayManagerService.createVirtualDisplayInternal` 会先 `validatePackageName(callingUid, packageName)`，包名来自 `DisplayManager` 绑定的 Context。Shizuku UserService 的 uid 是 2000，但传进去的 Context 如果还是 App 自己的包名，会直接抛 `SecurityException: packageName must match the calling uid`。Mika 的 `ShellContext`（`app/.../cap/phone/shell/ShellContext.kt`）覆盖 `getPackageName()`/`getOpPackageName()`/`getAttributionSource()` 报 `com.android.shell`，并用反射构造 `DisplayManager`。TouchTool 需要照此做一个最小 `ShellContext`：

```java
static final class ShellContext extends ContextWrapper {
    static final String PKG = "com.android.shell";
    ShellContext(Context base) { super(base); }
    @Override public String getPackageName() { return PKG; }
    @Override public String getOpPackageName() { return PKG; }
    @Override public Context getApplicationContext() { return this; }
    // API 31+ 还要覆盖 getAttributionSource()，返回 AttributionSource.Builder(2000).setPackageName(PKG).build()
}
```

Mika 的 `ShellContext.create()` 还需要拿到系统的 `ActivityThread`/system context（`app/.../cap/phone/shell/ShellContext.kt:57-96`），Shizuku UserService 里通常已有 `ActivityThread`；若没有，照 Mika 的 `newActivityThread` 兜底。TouchTool 可以先只覆盖包名三个方法，用 `context.getApplicationContext()` 作为 base，跑不通再补 `ActivityThread`。

**还要注意线程的 Looper**：`DisplayManager`/`VirtualDisplay` 的部分路径会创建 `Handler`，Binder 线程默认没有 Looper。Mika 的 `ShizukuShellUserService` 在构造时 `ensureMainLooper()`，`ShellService` 里也尽量把建屏/释放放在有 Looper 的线程上。TouchTool 的 `ShizukuService` 建议用一个专属 `HandlerThread` 执行 `createDisplay`/`resizeDisplay`/`releaseDisplay`，避免 `Can't create handler inside thread that has not called Looper.prepare()`。

**1.3 隐藏 API 豁免**：Shizuku UserService 由 shell 启动，通常会继承 hidden API 豁免；但不同 Shizuku 版本/启动方式未必一致，而 `injectInputEvent`、`setDisplayId`、`startActivityAsUser` 都是隐藏 API。TouchTool 已依赖 `HiddenApiBypass`，可在 `ShizukuService` 构造函数里加一行兜底：

```java
try { HiddenApiBypass.addHiddenApiExemptions("L"); } catch (Throwable ignored) {}
```

**1.4 Root 通道**：TouchTool 的 Root 通道目前是 `su` + `CommandShellSession`，没有长驻 Binder。两条路：
- **推荐**：让用户用 Shizuku 的 root 模式启动，但 **UserService 必须以 shell uid 2000 运行**（或在服务里先降权到 2000）；Mika 的 root 模式也是先 `su 2000` 再起助手。不要用 uid 0 直接建屏：`validatePackageName(0, "com.android.shell")` 通常过不了，权限/包名也对不上。
- **可选**：仿 Mika 的 `HelperHub`/`HelperProcess`，写一个 `app_process` 长驻 helper（`CLASSPATH=<apk> /system/bin/app_process /system/bin <HelperMain>`），在 helper 里创建 `VirtualDisplay` 并通过 provider 交接 Binder；这需要 nonce/签名校验，工作量明显大于 Shizuku 路线，建议放到二期。

> **关键坑**：`ShizukuSuperUser` 用 `UserServiceArgs.version(packageInfo.versionCode)` 做版本标识，而 TouchTool 的 `versionCode` 恒为 `1`（`app/build.gradle.kts:24`）。更新 APK 后 Shizuku 可能仍复用旧 UserService 进程（旧代码）。调试/发布时应让 `versionCode` 随构建递增，或更新后调用 `Shizuku.unbindUserService(args, conn, true)` 再重绑。

#### 阶段 2：`DisplaySession`（画面链路，1–2 人日）

新建 `app/src/main/java/top/bogey/touch_tool/service/display/DisplaySession.java`，职责与 Mika `AgentDisplay` 对齐：

```java
public final class DisplaySession {
    private final IShizukuService shell;
    private final ImageReader reader;
    private final HandlerThread thread = new HandlerThread("task-display");
    private final Handler handler;
    private final int width, height, dpi;
    private volatile int displayId = -1;
    private Bitmap fullFrame;          // 带 rowStride 的整帧
    private long lastFrameAt;
    private Bitmap preview;

    public static DisplaySession create(IShizukuService shell, int w, int h, int dpi) {
        DisplaySession s = new DisplaySession(shell, w, h, dpi);
        s.ensureDisplay();
        return s;
    }

    public synchronized int ensureDisplay() {
        if (displayId > 0) return displayId;
        displayId = shell.createDisplay(reader.getSurface(), width, height, dpi);
        if (displayId <= 0) throw new IllegalStateException("createDisplay failed");
        return displayId;
    }

    private void onImageAvailable(ImageReader r) {
        Image image = r.acquireLatestImage();
        if (image == null) return;
        try {
            // 限速：距上次处理不足 100ms 就跳过，等下一帧（等价 Mika 的 FRAME_INTERVAL_MS）
            long now = SystemClock.uptimeMillis();
            if (now - lastFrameAt < 100) return;
            lastFrameAt = now;
            Image.Plane plane = image.getPlanes()[0];
            int strideWidth = plane.getRowStride() / plane.getPixelStride();
            // 复用 fullFrame；copyStridedFrame 处理“最后一行没有填充”的情况
            copyStridedFrame(...);
            // 预览按短边缩到 ≤360，截图按需出 PNG
        } finally {
            image.close();
        }
    }

    public byte[] latestFramePng() { /* 取整帧 → compress(PNG, 100) */ }
    public Bitmap latestFrameBitmap() { /* 取整帧副本，供 OCR/预览 */ }
    public int getDisplayId() { return displayId; }

    public void release() {
        if (displayId > 0) {
            try { shell.releaseDisplay(displayId); } catch (RemoteException ignored) {}
        }
        reader.close();
        thread.quitSafely();
    }
}
```

要点：

> 下面的 `DisplaySession` 是示意代码：构造器、`ImageReader` 初始化、旋转/缩放、异常处理都省略了，落地时按项目风格补全，重点是“Surface 交给特权进程、帧在独立线程收、释放时先放屏再关 reader”。

- `ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)`，最多 2 张缓冲；
- 收帧 Handler 用独立 `HandlerThread`，不要在主线程做 `copyPixelsFromBuffer`；
- 帧时间戳用 `Image.getTimestamp()`，不要用“复制完成的时刻”（Mika 的注释明确提到限速会让两者不一致）；
- 屏方向：`display.getRotation()`，预览/截图前转正（Mika 的 `DisplayFrameGeometry` 思路）；
- 尺寸变化（如分屏调整）时 `VirtualDisplay.resize(w,h,dpi)` + `setSurface(newSurface)`，Mika 的 `resize` 在帧线程上换 `ImageReader` 并回收旧 Surface，可照搬。

#### 阶段 3：任务显示路由（1–2 人日）

1. `TaskRunnable` 增加字段：

```java
private int displayId = Display.DEFAULT_DISPLAY;
private DisplaySession displaySession;
private final Object displayLock = new Object();

public int getDisplayId() { return displayId; }

public int requireDisplay() {
    synchronized (displayLock) {
        if (displayId != Display.DEFAULT_DISPLAY) return displayId;
        if (!task.isRunOnVirtualDisplay()) return Display.DEFAULT_DISPLAY;
        if (!SuperUser.getInstance().isValid()) { fallbackToMain("无 Root/Shizuku"); return displayId; }
        try {
            displaySession = DisplaySession.create(SuperUser.display(), realWidth(), realHeight(), densityDpi());
            displayId = displaySession.getDisplayId();
        } catch (Throwable e) {
            fallbackToMain("创建虚拟屏失败: " + e.getMessage());
        }
        return displayId;
    }
}

private void onTaskFinished() {
    synchronized (displayLock) {
        if (displaySession != null) { displaySession.release(); displaySession = null; }
        displayId = Display.DEFAULT_DISPLAY;
    }
}
```

2. `Task` 增加 `displayMode`（JSON 缺省 0），任务菜单/设置页提供三选一；注意 `TaskCode.apply()` 的整树校验与 `cleanInvalidTag()` 也要接受该字段，避免导入旧任务时被判非法。
3. 主流程 `TaskRunnable.run()` 的 `finally` 调 `onTaskFinished()`；子任务/并行分支默认沿用父任务的 `displayId`（避免同一任务内跨屏）。Mika 的“并行任务各用一块屏”是不同 Run 之间的模型，若要照搬，需要按 Run 分配屏并做资源协调，属于二期。
4. 动作侧统一从 `runnable.getDisplayId()` 取屏；默认主屏的动作不需要改。

> **为什么不做成“每个动作一个 displayId 针脚”**：TouchTool 动作有 200+ 个，逐个加针脚会污染卡片、存档和文档；按任务路由能把改动收敛到执行器与少数“启动/截图/输入”动作。若后续需要“同一任务里一部分动作在主屏”，再给少数动作加“目标屏幕”可选针脚。
>
> **运行中切换屏幕（可选）**：Mika 用 `moveTask`（`IActivityTaskManager.moveRootTaskToDisplay`）把任务在虚拟屏与主屏之间挪动，接管/用户打开同一 App 都走这个机制。TouchTool 若要支持“运行中切到主屏/切回虚拟屏”，可在特权通道加 `moveTaskToDisplay`，配合任务暂停/继续使用；MVP 可以先不做。

#### 阶段 4：无障碍按屏读取与手势（2–3 人日）

**4.1 按屏取窗口**

`AppUtil.getWindows(AccessibilityService service)` 改为：

```java
public static List<AccessibilityNodeInfo> getWindows(AccessibilityService service, int displayId) {
    List<AccessibilityWindowInfo> list;
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        SparseArray<List<AccessibilityWindowInfo>> all = service.getWindowsOnAllDisplays();
        list = all.get(displayId, Collections.emptyList());
    } else {
        if (displayId != Display.DEFAULT_DISPLAY) return Collections.emptyList();
        list = service.getWindows();
    }
    // ... 原有过滤逻辑不变 ...
}
```

`NodeInfo.getWindows()` 保留为“主屏”版本，新增 `getWindows(int displayId)`；约 16 处调用点（`FindNodeAction`、`IsNodeExistAction`、`GetWindowsAction`、`EditTextInputAction`、`EditTextPasteAction`、`ScrollerUtil`、`NodeSearchUtil`、`NodePicker` 等）改为从 `runnable.getDisplayId()` 取屏。蓝图选择器/预览固定用主屏，避免编辑时误读虚拟屏。

**4.2 手势按屏下发**

`MainAccessibilityService` 增加：

```java
public void runGesture(int displayId, Set<GestureDescription.StrokeDescription> strokes,
                       BooleanResultCallback callback) {
    GestureDescription.Builder builder = new GestureDescription.Builder();
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        builder.setDisplayId(displayId);
    } else if (displayId != Display.DEFAULT_DISPLAY) {
        if (callback != null) callback.onResult(false);
        return;
    }
    for (GestureDescription.StrokeDescription s : strokes) builder.addStroke(s);
    dispatchGesture(builder.build(), new GestureResultCallback() { ... }, null);
}
```

旧签名保留为 `runGesture(..., Display.DEFAULT_DISPLAY, ...)` 的委托，动作侧（`TouchAction`、`TouchPointAction`、`GestureAction`、`NodeTouchAction`、`TouchNodeFindAction`、`MultiTouchGestureAction` 等约 20 处）传 `runnable.getDisplayId()`。`runGesture(x, y, time, ...)` 同理加 `displayId` 重载。

**4.3 事件按屏过滤**

`handleAccessibilityEvent` 里先算 `displayId`：

```java
int displayId = Build.VERSION.SDK_INT >= 33 ? event.getDisplayId() : displayIdOf(event);
```

规则：

- 只有 `displayId == DEFAULT_DISPLAY` 的事件才驱动 `TaskInfoSummary.enterActivity`、触发器、日志等现有逻辑；
- 虚拟屏上的事件只用于本任务的“等待界面变化/等待控件出现”等动作；
- `TYPE_WINDOWS_CHANGED` 需要同时通知“虚拟屏窗口变了”，供任务侧刷新快照。

**4.4 活动窗口**

`getRootInActiveWindow()` 总是主屏的；虚拟屏需要从 `windowsOn(displayId)` 里取 `isActive()` 的窗口根，或取该屏最上层 App 窗口。TouchTool 现有 4 处直接调用（`NodeInfo.getActiveWindow`、`MainAccessibilityService`、`ExportUiTreeAction`、`ReadScreenTextAction`），建议统一封装 `NodeInfo.getActiveWindow(int displayId)`。

#### 阶段 5：应用启动到指定屏（1–2 人日）

在 `ShizukuService` 里实现 `startAppOnDisplay`：

```java
@Override
public int startAppOnDisplay(int displayId, String packageName) {
    try {
        Intent intent = context.getPackageManager().getLaunchIntentForPackage(packageName);
        if (intent == null) return -2;
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ActivityOptions options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId);
        // 反射 IActivityTaskManager.startActivityAsUser(12 参数)，与 Mika ShellLaunchOps.startAsShell 一致
        Object atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
        Method m = findStartActivityAsUser(atm.getClass()); // 按参数个数/类型查找，示意
        int result = (int) m.invoke(atm, null, "com.android.shell", null, intent, null,
                null, null, 0, 0, null, options.toBundle(), UserHandle.USER_CURRENT);
        return result >= 0 ? 0 : -3;
    } catch (Throwable t) {
        // 回退：am start --display（component 从 intent 解析；无法解析时返回失败）
        CmdResult r = runCommand("am start --display " + displayId + " -n " + component);
        return r != null && r.getResult() ? 0 : -3;
    }
}
```

> 这段是示意代码：`findStartActivityAsUser` 需按目标系统版本的参数列表实现（Mika 的 `startActivityAsUser` 是按“12 个参数”查找的），`component` 也要从启动 Intent 里取；真实实现要处理 `SecurityException`、`ActivityNotFound`、后台启动限制等情况。

`OpenAppAction` 增加分支：`int displayId = runnable.requireDisplay();` 若非主屏则走 `shell.startAppOnDisplay`，否则保持现有 `AppUtil.startActivity`。启动前检查“用户是否正在主屏使用该 App”（可先用 `ActivityManager.getRunningTasks` 或 shell `dumpsys activity activities` 粗判；Mika 的完整实现在 `ShellLaunchOps.start` 和 `inUseCode`），避免把用户正在看的界面挪走。

#### 阶段 6：截图、输入与按键（1–2 人日）

**截图**：`ScreenshotAction`（或现有截图动作）按 `runnable.getDisplayId()` 分支：虚拟屏用 `displaySession.latestFramePng()`；主屏继续走 `CaptureService`。注意虚拟屏截图没有系统级“正在录屏”提示，但 `FLAG_SECURE` 仍为黑屏。

**文本输入**：节点 `ACTION_SET_TEXT` 在虚拟屏上照常可用（由无障碍按屏取节点）；自绘输入框沿用现有 `EditTextPasteAction` 的剪贴板方案。若需要“在虚拟屏上粘贴但不污染用户剪贴板”，二期再移植 Mika 的 shell 剪贴板通道（`ShellClip.kt`、`ShellClipboard.kt`）。

**按键**：优先用 shell 命令，简单可靠：

```java
shell.runCommand("input -d " + displayId + " keyevent " + keyCode);
```

需要低延迟时再移植 Mika 的定向注入（13+ 的 `injectInputEvent(event, mode, targetUid)`）。注意系统按键按焦点路由，**不能**只给 `KeyEvent` 设 `displayId` 就指望它进虚拟屏（Mika 的注释与实测都说明了这一点）。

**手势/点击**：优先走无障碍 `runGesture(displayId, ...)`；无障碍下发失败时，再用 shell 的 `injectTap` / `input -d <id> tap` 兜底。

#### 阶段 7：生命周期、清理与恢复（1–2 人日）

- 任务结束：`finally` 释放 `DisplaySession`；建屏带 `DESTROY_CONTENT_ON_REMOVAL`，屏上 App 窗口随屏结束。
- 任务被停止/异常：同 `finally`；`TaskExecutionRegistry` 的停止路径也要保证释放（可在 `TaskRunnable` 的 `onFinish` 调）。
- 特权服务死亡：`Shizuku` binder 死亡回调里把 `DisplaySession` 标记失效；下一次动作重建（不要在回调里直接 `release`，避免阻塞）。
- Activity 重建/进程被杀：Shizuku UserService 可能仍活着并持有旧屏；App 重启后应调用 `releaseAll` 或按 `displayId` 清单清理（Mika 的 `IMikaShell.releaseAll` 就是这个作用）。
- 锁屏/灭屏：虚拟屏可能进入睡眠；如需保活，移植 Mika 的 `DisplayAwake`（per-display `userActivity`），**不要**用会点亮主屏的全局唤醒。

#### 阶段 8：UI 与兼容性提示（0.5–1 人日）

- 任务编辑页加“运行屏幕”选择（跟随全局/主屏/虚拟屏）；
- 设置页加全局默认与“虚拟屏需要 Root/Shizuku”的说明；
- 任务运行状态里显示当前屏（可选）；
- 失败时 Toast/日志给出具体原因（无通道、建屏失败、API 不支持）。

### 2.5 关键代码骨架

> 以下代码用于说明“数据怎么流、接口怎么切”，不是可直接编译的成品；方法名（如 `SuperUser.display()`、`runnable.releaseDisplay()`）需按 TouchTool 的实际 API 命名调整。

**（1）`TaskRunnable` 取屏**

```java
public int displayId() {
    return displayId; // 默认 Display.DEFAULT_DISPLAY
}
```

**（2）动作里使用**

```java
@Override
public void execute(TaskRunnable runnable, Pin pin) {
    int displayId = runnable.requireDisplay();
    List<NodeInfo> windows = NodeInfo.getWindows(displayId);
    // ... 原有查找逻辑 ...
}
```

**（3）手势**

```java
runnable.getService().runGesture(runnable.getDisplayId(), strokes, result -> { ... });
```

**（4）启动**

```java
if (runnable.getDisplayId() != Display.DEFAULT_DISPLAY) {
    int code = SuperUser.display().startAppOnDisplay(runnable.getDisplayId(), packageName);
    if (code != 0) AppLog.e("OpenApp", "start on display failed: " + code);
} else {
    AppUtil.startActivity(context, intent, bundle);
}
```

**（5）释放**

```java
try {
    // 任务主流程
} finally {
    runnable.releaseDisplay();
}
```

### 2.6 测试与验收清单

| 类别 | 用例 | 预期 |
|---|---|---|
| 建屏 | Shizuku/root 可用时首次执行“打开App” | 创建成功，`displayId > 0`，主屏无变化 |
| 建屏失败 | 关闭 Shizuku、无 root | 回退主屏，日志/提示明确，任务继续 |
| 启动 | 打开微信/设置/浏览器到虚拟屏 | App 出现在虚拟屏，主屏仍停留在原页面 |
| 读屏 | 在虚拟屏上查找文本/控件 | 能读到；主屏节点不混入 |
| 点击 | 点击虚拟屏上的按钮 | 目标 App 响应；主屏无触摸 |
| 滑动 | 在虚拟屏上滚动列表 | 正常滚动；主屏不滚动 |
| 输入 | 虚拟屏输入框输入中文/英文 | 文本进入目标框；输入法不弹到主屏（14+） |
| 按键 | 返回键/白名单按键 | 作用于虚拟屏；主屏不受影响 |
| 截图 | 虚拟屏截图 | 拿到画面；不弹 MediaProjection 授权 |
| 安全 | 支付/密码页截图 | 黑屏/失败，与主屏一致 |
| 生命周期 | 任务结束/停止/异常 | 屏释放，App 窗口结束；再次运行可重建 |
| 并发 | 两个任务同时用虚拟屏 | 各自独立 `displayId`；互不覆盖（若共享一块屏，需要串行） |
| 旋转 | 横屏 App | 14+ 方向跟随；12/13 有黑边但不崩 |
| 主屏回归 | 所有旧任务 | 行为与改动前一致 |

真机矩阵建议：Android 12 / 13 / 14 / 15 各一台；小米/OPPO/vivo/华为/三星各至少一台；Shizuku 模式与 root 模式各跑一遍。

### 2.7 风险、限制与回退

| 风险 | 触发条件 | 影响 | 缓解 |
|---|---|---|---|
| 无 `ADD_TRUSTED_DISPLAY` / `INTERNAL_SYSTEM_WINDOW` | 普通 App、未接特权通道 | 建屏失败，或建出来也无法启动其他 App | 明确提示；回退主屏；文档说明前提 |
| 包名与 uid 不匹配 | Shizuku UserService 用 App 自己的 Context | `SecurityException: packageName must match the calling uid` | 用 `ShellContext`（包名 `com.android.shell`）包一层再取 `DisplayManager` |
| ROM 裁剪 `ADD_TRUSTED_DISPLAY` | 部分国产 ROM | `SecurityException` | 去 trusted 标志重试；提示“无独立焦点” |
| 主屏焦点被抢 | Android 12/13，或去 trusted 后 | 用户输入被打断 | 14+ 用 `OWN_FOCUS` + `STEAL_TOP_FOCUS_DISABLED`；低版本提示风险 |
| 输入法弹到主屏 | 未设置 IME policy 或 ROM 不支持 | 用户看到键盘 | 反射 `setDisplayImePolicy(LOCAL)`；失败时提示 |
| 横屏黑边 | 12/13 不采纳后台屏转屏 | 画面利用率低 | 14+ 方向监听；或固定竖屏使用 |
| App 拒绝副屏/弹窗跑主屏 | 银行、DRM、部分游戏 | 流程中断 | 检测主屏冒泡（Mika `MainScreenWatch`）；必要时接管到主屏 |
| 防截屏 | `FLAG_SECURE` | 截图黑屏 | 与主屏一致，不承诺绕过 |
| 特权进程死亡 | 系统杀进程/Shizuku 重启 | 屏消失、任务失败 | Binder 死亡回调 + 重建；任务级重试 |
| 内存/CPU | 大屏、高频收帧 | 卡顿/OOM | 限速 10fps、预览缩放、及时 `recycle` |
| 音频外放 | 虚拟屏 App 播放声音 | 打扰用户 | 移植 `AppMuter`（`PLAY_AUDIO ignore`） |
| Shizuku 版本缓存 | `versionCode` 不变时更新 APK | 仍跑旧 UserService | 递增 `versionCode` 或更新后强制 unbind/rebind |
| Root 通道无长驻 Binder | 只有 root、无 Shizuku | 无法建屏 | 推荐 Shizuku root 模式；或二期做 `app_process` helper |
| 无障碍限制 | 部分 ROM 不返回副屏窗口 | 读不到节点 | 提示 + 回退主屏；用截图/OCR 兜底 |
| 合规 | 自动化操作第三方 App | 账号风控/条款 | 用户知情；节奏拟人化；不绕过验证码/支付 |

### 2.8 工作量估算

以熟悉本仓库的 1 名 Android 开发计：

| 阶段 | 内容 | 估算 |
|---|---|---|
| P0 | 能力探测、设置项、AIDL、`ShizukuService` 建屏、`DisplaySession` | 4–6 人日 |
| P1 | 任务路由、`AppUtil`/`NodeInfo` 按屏、手势按屏、事件过滤 | 3–5 人日 |
| P2 | 启动到屏、截图、按键、生命周期/清理 | 3–4 人日 |
| P3 | UI、兼容性提示、测试用例、真机矩阵 | 3–5 人日 |
| 合计（MVP） | 可用的“主屏/虚拟屏”任务 | **13–20 人日** |
| 加固 | 方向/IME/保活/静音/接管/异常恢复 | +5–10 人日 |

### 2.9 第一天 Spike（建议先做）

在投入 UI 和任务改造之前，用半天到一天验证“这块屏到底能不能建、能不能用”：

1. 在 `IShizukuService` 里只加两个方法：`createDisplay(Surface, w, h, dpi)`、`releaseDisplay(id)`；`ShizukuService` 里用 `DisplayManager.createVirtualDisplay` 实现（flags 先按 1.2.3 节；抛 `SecurityException` 再去掉 trusted 重试）。
2. 在 App 里写一个临时入口（设置页的调试按钮即可）：创建 `ImageReader`、建屏、等 2 秒取一帧存成 PNG，再释放。
3. 用 `adb shell dumpsys display | grep -i "mika\|virtual"`（或 `dumpsys display` 全文）确认屏存在/消失。
4. 用特权通道执行 `am start --display <id> -n com.android.settings/.Settings`，确认设置页出现在虚拟屏；截图确认内容不是主屏镜像。
5. 用 `input -d <id> tap <x> <y>` 点击虚拟屏，确认目标 App 响应、主屏不动。
6. 释放后确认屏消失、App 窗口结束；重复建/放 20 次，观察是否泄漏或崩溃。

如果第 1–3 步就失败，先排查：Shizuku 是否真的以 shell 身份运行、`DisplayManager` 绑定的 Context 包名是否是 `com.android.shell`（不是就先补 `ShellContext`）、ROM 是否裁剪了 `ADD_TRUSTED_DISPLAY`/`INTERNAL_SYSTEM_WINDOW`、虚拟屏 flags 是否被系统拒绝。Spike 通过后再进入阶段 1 的正式实现。

### 2.10 改动文件清单（TouchTool）

| 顺序 | 文件 | 改动 |
|---|---|---|
| 1 | `app/src/main/aidl/.../IShizukuService.aidl` | 追加 `createDisplay` / `releaseDisplay` / `resizeDisplay` / `startAppOnDisplay` / `moveTaskToDisplay` / `topTaskId` / `injectTap` / `injectKey` / `injectStroke`（编号 8+） |
| 2 | `service/super_user/shizuku/ShizukuService.java` | 实现上述方法；新增 `Map<Integer, VirtualDisplay> displays`；`destory()` 里释放全部；构造时 `HiddenApiBypass` 兜底 |
| 3 | 新建 `service/display/ShellContext.java` | 包名伪装成 `com.android.shell`（`getPackageName`/`getOpPackageName`/`getAttributionSource`） |
| 4 | 新建 `service/display/DisplayFlags.java` | 按 SDK 版本拼 flags（1.2.3 节表） |
| 5 | 新建 `service/display/DisplaySession.java` | `ImageReader` + 建屏 + 收帧/截图/预览 + `release` |
| 6 | `service/super_user/SuperUser.java` / `ISuperUser.java` | 暴露“当前可用的显示服务”（Shizuku 已绑定或 Root 可用），供 `TaskRunnable` 判断 |
| 7 | `service/TaskRunnable.java` | 新增 `displayId`、`requireDisplay()`、`releaseDisplay()`；`finally` 释放 |
| 8 | `bean/task/Task.java` + 任务存档/`TaskCode` | 新增 `displayMode`（缺省 0），补导入/导出/校验 |
| 9 | `utils/AppUtil.java` | `getWindows(service, displayId)`（API 30+ 用 `getWindowsOnAllDisplays`） |
| 10 | `bean/other/NodeInfo.java` | `getWindows(displayId)`、`getActiveWindow(displayId)`；保留主屏旧方法 |
| 11 | `service/MainAccessibilityService.java` | `runGesture(displayId, ...)`；事件按 `displayId` 过滤；`TYPE_WINDOWS_CHANGED` 通知虚拟屏 |
| 12 | 动作类（约 20 个） | `TouchAction`、`TouchPointAction`、`GestureAction`、`NodeTouchAction`、`TouchNodeFindAction`、`MultiTouchGestureAction`、`FindNodeAction`、`IsNodeExistAction`、`GetWindowsAction`、`EditTextInputAction`、`EditTextPasteAction` 等传 `runnable.getDisplayId()` |
| 13 | `bean/action/app/OpenAppAction.java` | 非主屏时走 `startAppOnDisplay`，失败回退主屏 |
| 14 | 截图动作 / `service/capture/CaptureService.java` | 虚拟屏分支用 `DisplaySession.latestFramePng()`；主屏保持投影 |
| 15 | 设置页 / 任务菜单 / 两套 `view_setting.xml` | “运行屏幕”入口、默认值、无通道提示 |
| 16 | `docs/卡片使用说明.md` | 若新增/修改卡片行为，按仓库约定同步 |

> 这张表是“改动面”的估算，不是最终实现清单；实际落地时以编译器和测试为准。

---

## 3. 其他值得移植的功能分析

### 3.1 评估方法

按四个维度打分（1–5，5 最好/最高）：

- **可移植性**：与 TouchTool 现有架构（Java、无障碍、Root/Shizuku、卡片任务）的契合度；
- **实用性**：对“自动化任务稳定跑完”的实际帮助；
- **实现成本**：越低越好（5 = 半天内）；
- **风险**：ROM 差异、权限、合规、维护成本（5 = 风险最低）。

### 3.2 功能清单（总表）

| # | 功能 | Mika 代码位置 | 可移植性 | 实用性 | 成本（5=低） | 风险（5=低） | 建议 |
|---|---|---|---|---|---|---|---|
| 1 | 特权通道持久服务（Shizuku/无线调试助手） | `ShizukuShellUserService.kt`、`HelperHub.kt`、`core/device/adb/` | 4 | 5 | 3 | 3 | **P0**（虚拟屏前置） |
| 2 | 读屏质量评估 + OCR 补全 | `TreeQuality.kt`、`VisibleText.kt`、`PhoneOcr.kt`、`StillFrameRead.kt` | 4 | 4 | 3 | 3 | **P1** |
| 3 | 拟人化手势节奏 | `GesturePacing.kt`、`Pace.kt` | 5 | 4 | 5 | 4 | **P1** |
| 4 | 屏幕变化检测/等待 | `FrameMath.kt`、`ChangeWait.kt` | 5 | 4 | 5 | 5 | **P1** |
| 5 | 应用启动入口解析 + 主屏占用检查 | `ShellLaunchOps.kt`、`ColdStart.kt` | 3 | 4 | 3 | 3 | **P2** |
| 6 | 剪贴板输入通道（含 Ctrl+A/V） | `ShellClip.kt`、`ShellClipboard.kt`、`ShellInputOps.kt` | 4 | 4 | 4 | 4 | **P2** |
| 7 | 应用静音/恢复 | `AppMuter.kt`、`AudioMuteLedger.kt`、`ShellAudioOps.kt` | 4 | 3 | 3 | 3 | **P2**（有虚拟屏后） |
| 8 | 主屏占用检测、接管、任务暂停 | `TaskGate.kt`、`MainScreenWatch.kt`、`Takeover.kt` | 3 | 5 | 3 | 3 | **P2**（有虚拟屏后） |
| 9 | 悬浮胶囊/实时预览 | `capsule/`、`AgentPip.kt`、`AgentDisplay.frames` | 3 | 3 | 3 | 3 | **P3** |
| 10 | 兼容性自检 | `core/selfcheck/`、`AndroidSelfCheck.kt` | 4 | 3 | 3 | 4 | **P3** |
| 11 | 多用户/应用分身启动 | `AppCopies.kt`、`startAppInUser` | 2 | 2 | 2 | 2 | 观察 |
| 12 | 应用知识/技能/记忆 | `core/learn/`、`skills/` | 1 | 2 | 1 | 2 | 不建议（范式不同） |
| 13 | 内置浏览器/WebView 控制 | `core/cap/web/`、`app/browser/` | 1 | 2 | 1 | 2 | 不建议 |
| 14 | Linux 沙箱/小应用/AI 电话 | `core/cap/sandbox/`、`miniapp/`、`calls/` | 1 | 1 | 1 | 1 | 不建议 |
| 15 | MCP 服务端/远程 CLI | `core/mcp/`、`companions/` | 2 | 2 | 2 | 2 | 已有同类能力 |

### 3.3 重点功能逐项分析

#### 3.3.1 特权通道：Shizuku UserService / 无线调试助手（P0）

**Mika 做了什么**：把“需要 shell 身份才能做的事”收进一个常驻服务：建虚拟屏、启动 App、注入输入、读写剪贴板、改 appops、跨用户启动等。入口主要有三条：

- **Shizuku**：`ShizukuShellUserService` 实现 `IMikaShell`，由 Shizuku 在 shell 身份进程里实例化；`ShizukuController` 只用官方 API（`bindUserService`、权限回调），不反射 Shizuku 内部。
- **无线调试**：手机与电脑/自身配对后，用 `app_process` 启动 `HelperMain`，通过 `HelperHub.offer` 交接 Binder；有 nonce、包名、uid、签名指纹核对（`core/device/shell/HelperHandoff.kt`）。这是 Mika 不依赖 root 的关键。
- **root**：可选；`startShellHelper` 让助手降权到 shell 后走同样的交接。

**为什么值得移植**：TouchTool 现在的特权通道是“命令式”的（`runCommand`），每次操作都要拼 shell 命令、解析文本输出，拿不到类型化能力（`Surface`、`Display`、定向输入注入）；而且无法持有 `VirtualDisplay`。把通道升级成“类型化 Binder 服务”，会同时改善现有 Root/Shizuku 功能（系统设置、文件、日志等）的可靠性和速度。

**移植要点**：

- 在现有 `IShizukuService` 上追加方法（见 2.4 阶段 1），不要新起一套服务；
- 保留 `runCommand` 作为逃生通道；
- 服务端校验调用方 uid（Mika `ShellService.allowedUid`）；
- 无线调试助手属于“从零造 ADB 协议”，工作量很大（Mika 的 `core/device/adb/` 实现了配对、TLS、身份钥匙）；TouchTool 若已有 Shizuku，不必先做这条。

**风险**：Shizuku 版本差异、各 ROM 对 shell 权限的裁剪、UserService 进程被系统杀死、版本缓存（见 2.7）。

#### 3.3.2 读屏质量评估 + OCR 补全（P1）

**Mika 做了什么**（`core/screen/uistate/TreeQuality.kt`、`VisibleText.kt`、`app/.../a11y/PhoneOcr.kt`）：

- 先判断无障碍树“够不够用”：有名字的元素数量、可点控件命名比例、App 窗口里是否有“一大块一个字也没有”的盲区；判不准时再 OCR；
- OCR 补出的、树里没有的文字行 ≥3 行，才判“树缺一块”（`partial`）；否则判够用，避免每屏都 OCR；
- 补字会过滤明显认错的行（低置信度、纯符号、中文屏里的零碎西文数字串）；
- 读屏结果带 `treeQuality`、`fromOcr`，让上层知道“这一屏是靠树还是靠字”。

**为什么值得移植**：TouchTool 已有 OCR 卡片/服务，但缺少“什么时候该 OCR、OCR 结果如何与节点合并”的策略；很多自绘界面、Flutter/Compose 页面、WebView 的节点树质量很差，直接 OCR 全屏又慢又贵。按需 OCR 能显著提升“查找文本/点击文字”类任务的稳定性。

**移植要点**：

- 把 `TreeQuality` 的判定做成纯 Java/Kotlin 工具，输入是现有的 `NodeInfo` 树 + 屏幕尺寸；
- OCR 仍用 TouchTool 现有 OCR 服务，只新增“触发条件”和“行合并/去重/排序”；
- 结果里标记来源，便于日志和调试。

**风险**：OCR 延迟（Mika 最多等 4 秒）；不同 OCR 引擎置信度格式不同；中文/英文混排的过滤规则需要真机调。

#### 3.3.3 拟人化手势节奏（P1）

**Mika 做了什么**（`core/cap/phone/GesturePacing.kt`、`Pace.kt`）：

- 落指前 30–120ms 停顿；单击按住 50–120ms；双击每下 40–90ms、间隔 80–140ms；
- 点元素时落点在中心附近随机偏移（不超过宽高 1/5、最多 12px，且始终在元素内）；按坐标点最多偏 3px；
- 滑动沿小弧线（偏离 ≤6%、≤30px），先加速后减速；快滑松手速度与匀速滑动相当，慢拖收尾停稳；
- 时长上下浮动 8%；原地长按只加长不缩短；
- 提供 `Instant` 模式供测试/回放使用。

**为什么值得移植**：TouchTool 的手势目前是“给定路径 + 固定时长”（`TouchPath.getStrokesList`，未见随机化/弧线逻辑），在风控严格的 App 里特征明显；这套逻辑是纯计算，不依赖任何权限，移植成本极低，收益直接（更自然、更不容易被判定为脚本）。

**移植要点**：把 `GesturePacing` 翻成 Java 工具类（项目当前是纯 Java；若后续启用 Kotlin，也可直接复用原实现）；在 `TouchAction`/`GestureAction`/`NodeTouchAction` 生成 `StrokeDescription` 前调用；保留 `Instant` 开关，避免影响回放/测试。

**风险**：随机化会让“固定坐标校验”类测试不稳定；需要可关闭；长按/双击的时限要与系统阈值对齐。

#### 3.3.4 屏幕变化检测与等待（P1）

**Mika 做了什么**（`cap/phone/display/FrameMath.kt`、`a11y/ChangeWait.kt`）：

- 把画面切成 12×24 格，每格取 4×4 点平均亮度，比较前后两帧：≥3 格明显变化算“画面变了”，≥25% 格变化算“换页”；
- 点击位置取 5×5 点，至少 2 点变化才算“这里变了”；“动作后两次取样都和动作前不同、两次之间又一样”才算变化留下来（排除光标闪烁）；
- 结合无障碍事件/窗口代际，做“等界面稳定/等变化”的等待。

**为什么值得移植**：TouchTool 的“等待”多靠固定延时或节点出现，遇到加载动画、WebView、自绘界面容易误判。像素级“变没变/是不是整页换了”是廉价且通用的补充信号，尤其适合“点击后等结果”“滑动后等新内容”。

**移植要点**：位图取像素用 `Bitmap.getPixel` 太慢，建议 `getPixels` 到 `IntArray` 后按网格采样；检测放在后台线程；阈值沿用 Mika 的经验值，真机再调。

**风险**：视频/动画页面永远“在变”，需要区分局部动效与整页变化（Mika 的 `pageChanged` 就是为此）；夜间模式/亮度变化会误判。

#### 3.3.5 应用启动入口解析与主屏占用检查（P2）

**Mika 做了什么**（`ShellLaunchOps.kt`）：

- 用 `PackageManager.getLaunchIntentForPackage` 取启动入口；对“跳板 Activity”（启动后立刻跳走、只留空任务）有识别与处理；
- 启动前检查目标 App 是否在主屏有可见任务：有就拒绝启动（`START_IN_USE_ON_MAIN`），避免把用户正在看的界面挪走；
- 冷启动（`restartApp`）只在“该 App 的任务全在 Mika 的屏上”时才杀进程，用户在别处有任务时改为普通启动；
- 多用户/分身用 `ILauncherApps.startActivityAsUser` 或 `am start --user`。

**为什么值得移植**：TouchTool 的 `OpenAppAction` 直接 `startActivity`，遇到“跳板页”“App 已在主屏”“后台启动限制”时容易打开失败或把用户界面顶掉；这些检查能显著提升“打开App”动作的成功率与用户体验。

**移植要点**：先做“主屏占用检查”（`ActivityManager.getRunningTasks` 或 shell `dumpsys` 粗判），再做“启动入口解析”；冷启动逻辑依赖任务栈查询，需要 shell 通道。

**风险**：不同 ROM 的任务栈可见性不同；`getRunningTasks` 在 Android 5.0+ 只返回自己的任务，必须走 shell。

#### 3.3.6 剪贴板输入通道（P2）

**Mika 做了什么**（`ShellClip.kt`、`ShellClipboard.kt`、`ShellInputOps.sendCtrlKey`）：

- 以 shell 身份设置剪贴板（带 `IS_SENSITIVE` / `SUPPRESS_CLIPBOARD_OVERLAY`，不弹“已复制”浮层），记录用户原剪贴板，用完还原；
- 在目标屏上注入 Ctrl+A / Ctrl+V（只放行这两个），用于自绘输入框、WebView 编辑区；
- 粘贴后读回文字核对，判断是否真的输入成功。

**为什么值得移植**：TouchTool 已有 `EditTextPasteAction`，但依赖普通剪贴板（会弹浮层、会污染用户剪贴板、后台读剪贴板受限）；shell 剪贴板通道能做得更干净，尤其是虚拟屏场景（不能让“已复制”浮层弹到主屏）。

**移植要点**：AIDL 加 `setClipText` / `restoreClip`；Android 13+ 标敏感；只对白名单按键（A/V）开放 Ctrl 注入。

**风险**：剪贴板内容涉及隐私，必须加密留底/及时还原；部分 ROM 对 shell 读剪贴板有限制。

#### 3.3.7 应用静音与恢复（P2）

**Mika 做了什么**（`task/AppMuter.kt`、`cap/phone/shell/AudioMuteLedger.kt`、`ShellAudioOps.kt`）：

- 启动目标 App 前把它的 `PLAY_AUDIO` appop 设为 `ignore`，启动失败则还原；
- 记录原值（`default`/`allow`/`ignore`），任务结束或 App 离开虚拟屏时恢复；
- 多个任务同时静音同一个 App 时，按“最早的原值”记录，最后一个任务结束时才写回；
- 用户在主屏打开该 App 时立即还声（`releaseShownOnMain`）。

**为什么值得移植**：虚拟屏上的视频/音乐 App 会继续外放，用户会困惑“声音从哪来”；静音是虚拟屏体验的一部分。若不做虚拟屏，则价值有限。

**移植要点**：`appops set <pkg> PLAY_AUDIO ignore` 走 shell；原值持久化到文件/设置，进程被杀后恢复；只对目标包生效，不碰系统包。

**风险**：appops 名称/行为因版本而异；恢复失败会让 App 永久静音，需要“启动时先恢复上次遗留”的兜底（Mika 的 `recoverMuted`）。

#### 3.3.8 主屏占用检测、接管与任务暂停（P2）

**Mika 做了什么**（`task/TaskGate.kt`、`cap/phone/shell/MainScreenWatch.kt`、`takeover/Takeover.kt`）：

- 用户在主屏打开任务正在用的 App 时，系统会把该 App 的任务挪到主屏；Mika 每 0.5 秒检查任务在哪块屏，发现被挪走就暂停任务，提示“你打开了这个 App，用完点继续”；
- 用户点“继续”后把任务挪回虚拟屏；定时任务无人值守时最多等 10 分钟，超时失败；
- 需要登录/验证码/支付时，把 App 挪到主屏让用户处理，处理完再挪回（接管）。

**为什么值得移植**：这是虚拟屏方案的“用户体验闭环”。没有它，用户一打开同一个 App，任务就会在虚拟屏上对着一个被挪走的任务空转，或者把用户正在看的界面抢回去。

**移植要点**：需要 shell 查询任务所在屏（`topTaskId`/`displayOfTask`）和 `moveTask`；TouchTool 的任务停止/暂停机制已有，接入即可。

**风险**：任务栈查询的 ROM 差异；频繁轮询的耗电；接管流程的 UI 需要产品设计。

#### 3.3.9 悬浮胶囊与实时预览（P3）

**Mika 做了什么**（`capsule/`、`chat/ui/AgentPip.kt`、`AgentDisplay.frames`）：

- 用无障碍浮层（`TYPE_ACCESSIBILITY_OVERLAY`）画胶囊，不需要“显示在其他应用上层”权限；
- 胶囊显示任务状态、需要用户处理的事项；点开是卡片；虚拟屏的实时画面在小窗里预览（≤10fps，短边 ≤360）。

**为什么值得移植**：TouchTool 已有悬浮窗体系（`FloatWindow`），把“虚拟屏实时画面”接进现有悬浮窗，能让用户看到任务在干什么，降低“后台在偷偷操作”的不信任感。

**移植要点**：`DisplaySession.preview` 直接给 `ImageView`；注意帧率、内存、悬浮窗权限（TouchTool 用 `SYSTEM_ALERT_WINDOW` 或无障碍浮层，二者选一）。

**风险**：预览常开会增加耗电；悬浮窗与输入法/系统手势冲突。

#### 3.3.10 兼容性自检（P3）

**Mika 做了什么**（`core/selfcheck/SelfCheck.kt`、`app/selfcheck/AndroidSelfCheck.kt`）：

- 一键跑十几项检查（设备、权限、助手、虚拟屏、打开 App、读屏、点击/输入、持续运行、主屏不受打扰、浏览器、沙箱、分身），每项有超时和依赖关系；
- 输出可复制的英文诊断报告（脱敏），方便用户反馈/开发者定位。

**为什么值得移植**：TouchTool 的权限/通道/ROM 组合很多，用户报“用不了”时缺少结构化信息；自检能把“哪一步不通”快速定位，减少支持成本。

**移植要点**：先做 5–8 个关键项（无障碍、Root/Shizuku、悬浮窗、截图、虚拟屏、启动 App），每项独立超时，输出 JSON/文本。

**风险**：自检本身会触发权限/弹窗；要避免在自检中执行危险操作。

### 3.4 不建议移植的功能

| 功能 | 原因 |
|---|---|
| AI Agent 主循环、模型路由、记忆/技能/知识 | Mika 是 LLM Agent，TouchTool 是规则化卡片任务；范式不同，移植成本极高且无直接收益 |
| 内置浏览器 / WebView CDP 控制 | 与 TouchTool 的任务模型无关；且维护成本高 |
| Linux 沙箱 / 小应用 / AI 电话 / 远程渠道 | 依赖大量基础设施（rootfs、arm64、通话音频、IM 协议），不属于自动化核心 |
| MCP 服务端 | TouchTool 已有 `/mcp` 端点，无需移植 |
| 多用户/应用分身 | 仅少数场景需要，且 ROM 差异大；等有明确需求再做 |

### 3.5 优先级建议

- **P0（与虚拟屏同批）**：特权通道持久化（Shizuku 先行）。
- **P1（虚拟屏 MVP 后立刻做）**：拟人化手势、屏幕变化检测、读屏质量评估 + OCR 按需补全。
- **P2（体验闭环）**：主屏占用检测/接管、应用静音、启动入口解析、剪贴板通道。
- **P3（增值）**：悬浮窗实时预览、兼容性自检。

---

## 4. 总结与建议

### 4.1 推荐路线

1. **先做“能建屏、能释放”的最小闭环**：扩展 `IShizukuService`，在 `ShizukuService` 里建 `VirtualDisplay`，App 侧用 `DisplaySession` 收帧；用一台 Android 14 真机验证“建屏 → 打开设置 → 截图 → 释放”。
2. **再做“按屏动作”**：`AppUtil.getWindows(displayId)`、`runGesture(displayId)`、`OpenAppAction` 启动到屏；此时任务已经可以在虚拟屏上跑简单流程。
3. **然后做“任务路由与体验”**：任务级主屏/虚拟屏选择、主屏占用检测、失败回退、释放清理。
4. **最后做增强**：拟人化手势、变化检测、OCR 补全、静音、预览、自检。

这个顺序的好处是：每一步都能独立验证，且第 1 步失败（ROM 不允许/权限不足）时能尽早发现，不会在 UI 和动作层做完后才发现“屏根本建不起来”。

### 4.2 关键决策

| 决策 | 选项 | 建议 |
|---|---|---|
| 特权来源 | Shizuku / root / 无线调试助手 | **Shizuku 优先**（TouchTool 已有 UserService）；root 用户用 Shizuku root 模式；无线调试助手成本最高，暂不做 |
| 屏幕选择粒度 | 全局 / 任务级 / 动作级 | **任务级**，默认主屏；少数动作后续加可选针脚 |
| 虚拟屏数量 | 全局一块 / 每任务一块 | **每任务一块**（或按需），避免两个任务互相干扰；资源紧张时限制并发 |
| 画面链路 | ImageReader / MediaProjection | **ImageReader**（虚拟屏）；主屏截图保留 MediaProjection |
| 输入通道 | 无障碍手势 / shell 注入 | 手势走无障碍；按键走 shell `input -d`；需要低延迟再上定向注入 |
| 失败策略 | 报错停止 / 回退主屏 | **回退主屏 + 提示**，任务不中断（可配置为严格模式） |

### 4.3 合规与风险提示

- **无障碍服务**：用于自动化操作其他 App，Google Play 对该权限的审核严格；上架需说明用途、提供隐私政策，并避免“绕过系统限制/验证码/支付”的表述。
- **第三方 App 条款**：自动化操作可能违反目标 App 的服务条款（尤其中文社交/电商 App 的风控）；建议默认“拟人化节奏”，重要账号操作前提示用户。
- **用户知情**：虚拟屏在后台操作时，应有可见的状态提示（悬浮窗/通知），避免“偷偷操作”的观感。
- **数据安全**：剪贴板、截图、账号页面可能含敏感信息；日志与缓存要脱敏，剪贴板用完还原。
- **许可证**：Mika 为 Apache-2.0，移植代码需保留版权/NOTICE；本文的代码骨架是示意，不是逐行复制。

### 4.4 结语

Mika 的虚拟屏不是“一个 API 调用”，而是“特权通道 + 二级显示屏 + 按屏动作层 + 生命周期管理”的一整套工程。它的技术门槛主要在**特权身份**，而不在 Android API 本身；TouchTool 已经具备 Shizuku/root 通道和无障碍能力，移植的可行性较高，但需要接受“Android 12/13 焦点不完美、部分 ROM 不支持、部分 App 拒绝副屏”的现实限制。

如果只做一件事：**先把 Shizuku UserService 扩展出 `createDisplay`/`releaseDisplay`，用一台 Android 14 真机验证建屏和截图**。这一步跑通，后面的路由和动作层都是常规工程；跑不通，就先不要投入 UI 和任务改造。

---

## 附录

### A. Mika 关键文件索引

| 文件 | 说明 |
|---|---|
| `app/src/main/java/com/wangzan101/mika/cap/phone/display/AgentDisplay.kt` | 虚拟屏会话、帧处理、释放 |
| `app/src/main/java/com/wangzan101/mika/cap/phone/display/FrameMath.kt` | 画面网格/局部变化检测 |
| `app/src/main/java/com/wangzan101/mika/cap/phone/display/LazyDisplay.kt` | 懒建屏 |
| `app/src/main/aidl/com/wangzan101/mika/shell/IMikaShell.aidl` | 特权通道协议 |
| `app/src/main/java/com/wangzan101/mika/cap/phone/shell/ShellService.kt` | 特权服务实现、flags、任务管理 |
| `app/src/main/java/com/wangzan101/mika/cap/phone/shell/ShellDisplayOps.kt` | 建屏/窗口模式/IME/方向/保活 |
| `app/src/main/java/com/wangzan101/mika/cap/phone/shell/ShellLaunchOps.kt` | 启动 App 到屏 |
| `app/src/main/java/com/wangzan101/mika/cap/phone/shell/ShellInputOps.kt` | 输入注入 |
| `app/src/main/java/com/wangzan101/mika/cap/phone/shell/ShizukuShellUserService.kt` | Shizuku UserService 入口 |
| `app/src/main/java/com/wangzan101/mika/cap/phone/setup/ShizukuController.kt` | Shizuku 绑定/权限/状态 |
| `app/src/main/java/com/wangzan101/mika/cap/phone/a11y/ScreenAccessibility.kt` | 按屏读窗口/手势/事件 |
| `app/src/main/java/com/wangzan101/mika/cap/phone/a11y/AndroidScreen.kt` | 任务侧手机端口 |
| `app/src/main/java/com/wangzan101/mika/task/AppMuter.kt` | App 静音 |
| `app/src/main/java/com/wangzan101/mika/task/TaskGate.kt` | 用户占用主屏时的暂停/继续 |
| `app/src/main/java/com/wangzan101/mika/takeover/Takeover.kt` | 接管到主屏 |
| `core/src/main/kotlin/com/wangzan101/mika/core/cap/phone/GesturePacing.kt` | 拟人化手势 |
| `core/src/main/kotlin/com/wangzan101/mika/core/screen/uistate/TreeQuality.kt` | 读屏质量评估 |
| `core/src/main/kotlin/com/wangzan101/mika/core/screen/uistate/VisibleText.kt` | OCR 补字合并 |
| `docs/dev/architecture.md` | Mika 架构文档（§phone 等） |
| `docs/features.en.md` | 功能细节 |

### B. Android 版本 / API 对照（移植用）

| 能力 | 最低 API | 说明 |
|---|---|---|
| `AccessibilityService.getWindowsOnAllDisplays` | 30 (R) | 读副屏窗口 |
| `GestureDescription.Builder.setDisplayId` | 30 (R) | 在副屏做手势 |
| `AccessibilityEvent.getDisplayId` | 33 (T) | 事件屏号；更早需按 windowId 反查 |
| `VirtualDisplay` 的 `TRUSTED`/`OWN_DISPLAY_GROUP`/`ALWAYS_UNLOCKED` | 33 (T) | 需 `ADD_TRUSTED_DISPLAY`，没有则去掉重试 |
| `TOUCH_FEEDBACK_DISABLED` | 33 (T) | 不需要 trusted 权限 |
| `OWN_FOCUS` / `STEAL_TOP_FOCUS_DISABLED` | 34 (U) | 副屏独立焦点 |
| `ActivityOptions.setLaunchDisplayId` | 26 (O) | 启动到指定屏 |
| `InputManager.injectInputEvent(event, mode, targetUid)` | 33 (T) | 定向按键注入（隐藏） |
| `DisplayManager.createVirtualDisplay` | 17 | 创建本身不一定需要签名权限；**能承载其他 App** 需要 `TRUSTED`（`ADD_TRUSTED_DISPLAY`）或调用方有 `INTERNAL_SYSTEM_WINDOW` |

### C. 证据与未验证项

**已在源码/文档中确认**：

- 建屏方式、flags、释放语义（`ShellDisplayOps.kt`、`AgentDisplay.kt`、`ShellService.kt`）；
- Shizuku UserService 路径（`ShizukuShellUserService.kt`、`ShizukuController.kt`、`app/build.gradle.kts` 的 `shizuku-api` 依赖）；
- 无障碍按屏读取/手势（`ScreenAccessibility.kt`）；
- 启动到屏、输入注入（`ShellLaunchOps.kt`、`ShellInputOps.kt`）；
- TouchTool 现状（`IShizukuService.aidl`、`ShizukuService.java`、`AppUtil.java`、`MainAccessibilityService.java`、`accessibility_service.xml`、`OpenAppAction.java`、`common.versions.toml`）。

**需要在真机验证（本文未实测）**：

- 目标机型/ROM 是否允许 shell 创建 `PUBLIC` + `OWN_CONTENT_ONLY` 的虚拟屏；
- 是否支持 `TRUSTED`/`OWN_FOCUS`，以及去 trusted 后的焦点表现；
- Shizuku UserService 进程内建屏/收帧的稳定性与功耗；
- 各 ROM 上 `getWindowsOnAllDisplays` 是否返回副屏窗口；
- 输入法在副屏的弹出位置与输入成功率；
- 横屏 App 的方向跟随；
- 目标 App（微信/淘宝等）是否接受副屏运行。

### D. 参考资料

- Mika 仓库：<https://github.com/wangzan101/Mika>
- Mika 架构文档：<https://github.com/wangzan101/Mika/blob/main/docs/dev/architecture.md>
- Mika 功能文档：<https://github.com/wangzan101/Mika/blob/main/docs/features.en.md>
- Mika 虚拟屏实现：<https://github.com/wangzan101/Mika/blob/main/app/src/main/java/com/wangzan101/mika/cap/phone/display/AgentDisplay.kt>
- Mika 特权服务：<https://github.com/wangzan101/Mika/blob/main/app/src/main/java/com/wangzan101/mika/cap/phone/shell/ShellService.kt>
- Mika Shizuku 入口：<https://github.com/wangzan101/Mika/blob/main/app/src/main/java/com/wangzan101/mika/cap/phone/shell/ShizukuShellUserService.kt>
- Shizuku 官方文档：<https://shizuku.rikka.app/>

---

*本文基于 Mika `main` 分支的代码与文档整理；源码行号可能随上游更新变化，引用时以文件/方法名为准。*
