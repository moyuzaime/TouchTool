# Mika 虚拟屏移植实现说明

> 对应方案：[Mika虚拟屏移植分析.md](Mika虚拟屏移植分析.md)（下称"方案"）。本文记录实际落地的功能范围、代码位置、方案未明确处的默认处理，以及尚未实现/待真机验证的部分。P0–P3 体验增强见 [Mika增强功能实现说明.md](Mika增强功能实现说明.md)，版本变更见 [虚拟屏更新日志.md](虚拟屏更新日志.md)。
> 目标平台：本仓库 TouchTool（Android / Java，`minSdk 24`，无障碍服务 + Root/Shizuku 通道），行为按方案第 2 章（阶段 0–8）实现。

## 1. 落地范围

| 方案阶段 | 落地内容 | 主要代码 |
|---|---|---|
| 阶段 0：能力探测与开关 | 全局默认运行屏幕、任务级运行屏幕（0 跟随全局 / 1 主屏 / 2 虚拟屏）、能力探测、`FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS` 提示、无通道时置灰 + 提示 | `bean/save/setting/SettingKeys.java`、`SettingSaver.java`、`bean/task/Task.java`、`service/display/DisplayCapability.java`、`ui/setting/SettingView.java`、`ui/setting/DisplaySettingActivity.java`、`ui/blueprint/BlueprintView.java` |
| 阶段 1：特权通道 | AIDL 追加显示方法（编号 8–17）、`ShizukuService` 建屏/释放/启动/注入/任务跨屏、`ShellContext` 包名伪装、`DisplayFlags`、隐藏 API 豁免、专属显示线程、按屏保活；Root 模式增加 su 拉起的常驻 `RootDisplayServer`（Binder 经广播交付） | `aidl/.../IShizukuService.aidl`、`aidl/.../IRootDisplayService.aidl`、`service/super_user/shizuku/ShizukuService.java`、`service/super_user/root/RootSuperUser.java`、`service/display/RootDisplayServer.java`、`RootDisplayBinder.java`、`RootDisplayService.java`、`RootDisplayProtocol.java`、`DisplayFlags.java`、`ShizukuSuperUser.java` |
| 阶段 2：画面链路 | `ImageReader` 收帧（10fps 限速、`rowStride`/末行处理、帧时间戳）、PNG/Bitmap 截图、跟随主屏尺寸/旋转的 `resize`（换 reader + `VirtualDisplay.resize`）、释放 | `service/display/DisplaySession.java` |
| 阶段 3：任务显示路由 | `TaskRunnable.displayId`、`requireDisplay()`、`releaseDisplay()`、分支沿用根运行、`finally` 统一释放、建屏转 Retry、`TaskCode` 支持 `displayMode` | `service/TaskRunnable.java`、`bean/task/Task.java`、`ui/blueprint/code/TaskCode.java` |
| 阶段 4：无障碍按屏 | `getWindowsOnAllDisplays` 按屏取窗口、按屏取活动窗口、按屏手势、按屏事件过滤、全部任务侧读屏动作按屏 | `utils/AppUtil.java`、`bean/other/NodeInfo.java`、`service/MainAccessibilityService.java`、`utils/tree/NodeSearchUtil.java`、`ScrollerUtil.java`、`bean/action/**` |
| 阶段 5：启动到指定屏 | 纯包名走 `startAppOnDisplay`；自定义 Intent（action/component/data/分类/flags/extras）走 `am start --display`；启动前检查用户是否正在主屏使用该 App；失败回退主屏并记日志 | `bean/action/app/OpenAppAction.java`、`service/display/AmStartCommand.java`、`service/display/TaskDumpParser.java`、`ShizukuService.startAppOnDisplay` |
| 阶段 6：截图、输入与按键 | 虚拟屏截图走 `DisplaySession` 帧；节点输入沿用 `ACTION_SET_TEXT`/剪贴板；按键优先 13+ 定向注入、回退 `input -d`；无障碍手势失败时用 `injectTap`/`injectStroke` 兜底 | `bean/action/image/*`、`string/ReadScreenTextAction.java`、`system/SystemKeyAction.java`、`point/*`、`node/*`、`TaskRunnable`、`ScrollerUtil` |
| 阶段 7：生命周期 | 结束/停止/异常释放、`destory`/`releaseAllDisplays`、服务重连清理残留、服务断开后会话失效、下次动作重建、Shizuku UserService 版本不一致时强制换新、Root 助手 watchdog（App 进程消失即释放并退出）、按屏保活 | `TaskRunnable.java`、`DisplaySession.java`、`ShizukuService.java`、`ShizukuSuperUser.java`、`RootSuperUser.java`、`RootDisplayServer.java` |
| 阶段 8：UI 与提示 | 设置页「虚拟屏」二级页（入口 + 运行位置/特权通道/画面与建屏/诊断）、任务菜单「运行屏幕」、无通道时行置灰 + Toast 提示原因、副屏能力声明提示 | 两套 `view_setting.xml`、`activity_display_setting.xml`、`popup_blueprint_menu.xml`、`SettingView.java`、`DisplaySettingActivity.java`、`strings.xml`、`string_array.xml` |

## 2. 运行行为

- **默认主屏**：`Task.displayMode` 缺省 0（跟随全局），全局默认 0（主屏）；旧任务/旧存档行为不变，JSON 缺字段按 0 处理。
- **懒创建**：任务第一次执行"需要屏幕"的动作（打开应用、读/查控件、点击/手势、截图/识别、按键、等待界面）时才建屏，尺寸与密度取主屏 `getRealMetrics`。
- **每任务一块屏**：`TaskRunnable` 持有 `DisplaySession`；并行/异步分支沿用根运行的屏；任务结束（正常/停止/异常）统一释放，建屏带 `DESTROY_CONTENT_ON_REMOVAL`，屏上 App 窗口随屏结束。
- **失败即降级**：无特权通道、建屏失败、服务断开后无法重建时，本运行后续动作回退主屏并写任务日志，任务不中断；建屏遇到刚重绑 UserService 的短暂 `DeadObjectException` 会 0.5 秒后重试一次。
- **建屏 flags**：与方案 1.2.3 的表一致（`PUBLIC`、`OWN_CONTENT_ONLY`、`SUPPORTS_TOUCH`、`ROTATES_WITH_CONTENT`、`DESTROY_CONTENT_ON_REMOVAL`；33+ 加 `TOUCH_FEEDBACK_DISABLED`，trusted 时加 `TRUSTED`/`OWN_DISPLAY_GROUP`/`ALWAYS_UNLOCKED`；34+ trusted 时加 `OWN_FOCUS`/`STEAL_TOP_FOCUS_DISABLED`）。带 trusted 建屏抛 `SecurityException` 时自动去掉 trusted 重试。
- **包名伪装**：特权进程里的 `DisplayManager` 由 `ShellContext`（包名/opPackageName/AttributionSource 均为 `com.android.shell`）反射构造；`DisplayManagerGlobal` 若已被其它 Context 初始化导致包名不匹配，会重置进程内单例后重试一次。
- **启动到屏**：纯包名优先反射 `IActivityTaskManager.startActivityAsUser`（12 参数）携带 `ActivityOptions.setLaunchDisplayId`，失败回退 `am start --display <id> -n <component>`；带 action/component/data/分类/extras 的自定义 Intent 用 `am start --display`（额外信息 Bundle 是 ActivityOptions，无法用 am 表达，仍走主屏路径）。
- **主屏占用**：启动前用 `dumpsys activity activities` 取主屏顶部可见任务的包名；目标 App 正在主屏前台时返回 `START_IN_USE_ON_MAIN`，跳过虚拟屏启动、不把用户界面挪走。
- **输入注入**：`injectTap`/`injectStroke` 优先反射 `InputManager.injectInputEvent` 并给事件设置 `displayId`，失败回退 `input -d <id> tap/swipe`；`injectKey` 在 13+ 先按该屏顶部任务的 uid 定向注入，失败回退 `input -d <id> keyevent`（系统按键按焦点窗口路由，事件上的 displayId 不生效）。
- **手势兜底**：触摸轨迹、长按、坐标点击、滚动在无障碍手势失败时，虚拟屏用特权通道 `injectStroke`/`injectTap` 按坐标补一次。
- **输入法**：反射 `DisplayManager.setDisplayImePolicy(id, DISPLAY_IME_POLICY_LOCAL)`，失败只记日志，不影响建屏。
- **按屏保活**：建屏后每 30 秒调用隐藏接口 `PowerManager.userActivity(displayId, …)`；接口不存在时不做保活，也不退回会点亮主屏的全局唤醒（方案 2.7）。
- **尺寸/方向**：`DisplaySession.syncGeometry()` 以主屏 `getRealMetrics` 为准，主屏旋转/分屏尺寸变化时新建 `ImageReader` 并 `VirtualDisplay.resize(w,h,dpi)+setSurface`，让截图与无障碍坐标保持同一逻辑方向；每次 `requireDisplay()` 最多 1 秒检查一次，截图前强制检查。
- **读屏按屏**：Android 11+ 用 `getWindowsOnAllDisplays()` 取目标屏窗口；活动窗口主屏用 `getRootInActiveWindow()`，副屏取该屏 `isActive` 的 App 窗口（没有则取最上层 App 窗口）；任务侧读屏/导出 UI 树/读屏文本等动作全部按 `runnable.requireDisplay()` 取屏。
- **事件按屏**：Android 13+ 用 `AccessibilityEvent.getDisplayId()`，更早按 `windowId` 遍历各屏窗口反查；只有主屏事件驱动任务状态/触发器/活动日志，副屏事件只上事件总线供等待类动作使用；`TYPE_WINDOWS_CHANGED` 额外发 `EVENT_A11Y_WINDOWS_CHANGED(displayId)`。
- **动作路由**：涉及屏幕的动作统一先取 `runnable.requireDisplay()`（节点、手势、截图、按键、点坐标、OCR）；蓝图选择器/预览固定主屏，避免编辑时误读虚拟屏。
- **截图**：虚拟屏取 `ImageReader` 最近一帧（首帧最多等 1 秒），没有 `MediaProjection` 授权弹窗；`FLAG_SECURE` 页面仍为黑屏，与主屏一致；没有帧时返回空，不拿主屏画面顶替。
- **按键白名单**：虚拟屏上只有"返回/主页/最近列表"可定向（优先定向注入，回退 `input -d`）；通知、快捷设置、电源菜单、锁屏、截图是系统级动作，仍走全局动作。
- **UserService 版本**：`versionCode` 由构建时间生成（2020-01-01 起的天数 × 100000 + 当天秒数，单调递增）；`ShizukuSuperUser` 在绑定前用 `peekUserService` 比对运行版本，不一致就 `unbindUserService(..., true)` 后延迟重绑，避免更新 APK 后仍跑旧服务代码。
- **Root 模式**：`RootSuperUser` 取得 `su` 会话后，用 `su -c` 拉起常驻 `app_process`（`RootDisplayServer`），助手内用 `ActivityThread.systemMain()` 的系统 Context 建屏/注入，并把 `IRootDisplayService` Binder 通过显式广播交给 App；App 校验随机 nonce，助手校验调用方 uid。之后 `DisplayCapability.displayService()` 返回 `RootDisplayService`，`DisplaySession`/任务路由与 Shizuku 模式完全共用。助手每 2 秒检查 App 进程，App 被杀会先 `releaseAllDisplays` 再退出。

## 3. 方案未明确处的处理与差异

1. **AIDL 编号 17 用 `releaseAllDisplays`**：方案 2.4 的 AIDL 示例第 17 个方法是 `runCommandOnDisplay`，但方案 2.10 的改动清单没有它，且全文未定义它的命令语义；方案阶段 7 明确要求"App 重启后调用 releaseAll"。因此第 17 个方法落为 `releaseAllDisplays`，`runCommandOnDisplay` 标记 [待补充：文档未定义"按屏执行命令"的语义]。
2. **Root 模式提供显示能力**：Root 模式不再只是命令通道。`RootSuperUser` 用 `su -c` 拉起常驻 `RootDisplayServer`（`app_process`，uid 0），助手内建屏/启动/注入，Binder 通过显式广播交付给 App；App 侧 `RootDisplayService` 实现同一个 `IDisplayService`，`DisplaySession` 与任务路由原样复用。这样 Root 模式不依赖 Shizuku；Shizuku 的 root/shell 模式仍然可用。限制：助手依赖 `su -c`、`app_process`、隐藏 API 与 root 域 SELinux 策略，个别 ROM 可能被拒；助手不支持运行中切屏（`moveTaskToDisplay` 返回 false），`topTaskId` 用 `dumpsys` 解析。
3. **自定义 Intent 到屏**：纯包名沿用方案的 `startAppOnDisplay(displayId, packageName)`；带 action/component/data/分类/extras 的 Intent 额外用 `am start --display` 转发（`AmStartCommand`）。ActivityOptions（「额外信息(Bundle)」针脚）无法用 am 表达，仍走主屏路径，标记 [待补充：ActivityOptions 到副屏]。
4. **主屏占用检查**：方案只给出"可用 `ActivityManager.getRunningTasks` 或 shell `dumpsys activity activities` 粗判"。本实现采用 shell `dumpsys activity activities` + 顶部可见任务包名解析；检测到目标 App 在主屏前台时返回 `START_IN_USE_ON_MAIN` 并跳过启动（任务继续，不挪用户界面）。ROM 输出格式差异时解析失败按"不在用"处理，标记 [待补充：各 ROM 任务栈输出兼容性验证]。
5. **运行中切换屏幕（moveTaskToDisplay）**：Shizuku AIDL 已实现并做多版本方法名/参数兜底，但未接任务暂停/继续与 UI；Root 助手的 `moveTaskToDisplay` 直接返回 false。方案标注"MVP 可以先不做"，交互未定义，标记 [待补充：运行中切屏的交互与任务暂停/恢复语义]。
6. **虚拟屏释放策略固定为销毁内容**：未实现"按配置保留到主屏后面"（Mika `AppsAfterTask`），方案未给配置项与默认值，标记 [待补充：保留/关闭策略的配置入口与默认值]。
7. **无通道时 UI 的处理**：设置 → 虚拟屏 →「默认运行屏幕」与任务菜单「运行屏幕」按能力置灰（alpha 0.5），点击仍会给 Toast 原因（Android 11 以下 / 需要 Root 或 Shizuku 特权通道）；选虚拟屏但系统未声明 `FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS` 时额外提示"部分应用可能无法在虚拟屏运行"（仅提示，不作门槛）。
8. **首帧等待**：方案未规定首次截图时机，这里最多等 1 秒首帧；帧时间戳用 `Image.getTimestamp()`，限速用 `SystemClock.uptimeMillis()`。
9. **`DisplayManagerGlobal` 重置**：方案只说明"包名必须与 uid 匹配"，未给出进程单例已被其它 Context 初始化时的恢复步骤；本实现仅在 `SecurityException` 消息疑似包名/uid 不匹配时重置一次。
10. **屏方向**：方案阶段 2 要求"`display.getRotation()`，预览/截图前转正"，2.7 又提到 14+ 监听任务栈 `freezeDisplayRotation`/`wm user-rotation`。本实现用"跟随主屏尺寸重建 Surface"保证截图与无障碍坐标同向；按应用窗口比例锁定虚拟屏方向（`freezeDisplayRotation`）依赖 ROM 行为、方案未给默认策略，标记 [待补充：按应用方向锁定/横屏黑边处理]。
11. **按屏保活**：按方案实现 per-display `userActivity` 反射；Android 14 模拟器与 Xiaomi Android 17 都没有该隐藏方法，运行时自动放弃保活（不退回全局唤醒）。各 ROM 是否提供该接口仍需观察。
12. **输入法失败提示**：只记录特权进程日志；`createDisplay` 的 AIDL 返回值只有 displayId，无法把 IME 策略结果回传给 App。Android 17 上 `DisplayManager.setDisplayImePolicy` 隐藏方法也不存在，输入法可能弹在主屏，标记 [待补充：IME 策略结果回传/提示方式]。
13. **运行状态显示当前屏（方案阶段 8 可选）**：任务日志已写 `displayId`；运行列表悬浮窗未加"虚拟屏"标记（方案未给 UI 规格），标记 [待补充：运行状态 UI 规格]。
14. **特权服务端调用方 uid 校验**（方案 3.3.1 加固要点）：未实现，当前依赖 Shizuku 的绑定授权作为访问控制，标记 [待补充：服务端 uid 白名单与 ShellContext 的 uid 对应关系]。

以下为方案第 3 章"其他值得移植的功能"。本轮已在 [Mika增强功能实现说明.md](Mika增强功能实现说明.md) 落地 P0–P3：读屏质量 + OCR、拟人化手势节奏、像素级屏幕变化、主屏占用暂停、应用静音、shell 剪贴板通道、悬浮实时预览、兼容性自检；多用户/分身仍未做。

## 4. 验证情况

- **构建**：`gradlew.bat :app:assembleDebug` 通过（含 AIDL 生成与资源编译）。
- **单测**：`gradlew.bat :app:testDebugUnitTest` 通过（新增 `DisplayFlagsTest`、`AmStartCommandTest`、`TaskDumpParserTest`；`SettingGuardTest` 校验新增设置键与两套布局一致）。
- **模拟器冒烟**（Android 14 / API 34，x86_64）：
  - 安装、冷启动正常；
  - 设置 → 虚拟屏 →「默认运行屏幕」显示为"主屏"，展开后可选项；无通道时点"虚拟屏"弹出"虚拟屏需要 Root 或 Shizuku 特权通道"并保持主屏；任务菜单「运行屏幕」同样给出提示；
  - 应用无崩溃日志。验证过程中触发了既有的 `MainAccessibilityService.initTTS` 空指针（服务销毁后 TTS 初始化回调才到），已加空值保护；与虚拟屏功能无关。
- **模拟器端到端（Shizuku 13.6.0，server 以 shell / uid 2000 启动）**，以下结果来自临时自检（验证后已删除，未改动正式代码路径）：
  - `createDisplay` 成功（displayId=2/3/4/…/11，display name=`touch-tool`）；`startAppOnDisplay(com.android.settings)` 返回 0，Settings 实际渲染在虚拟屏；`ImageReader` 取帧 1080×1920，PNG 内容为虚拟屏上的 Settings（不是主屏镜像）；
  - `getWindowsOnAllDisplays` 返回虚拟屏 1 个窗口，按屏活动窗口可读（`android.widget.FrameLayout`）；`runGesture(displayId, …)` 回调成功；按键注入返回 true；释放后 `dumpsys display` 不再出现 `touch-tool`；
  - **主屏占用检查**：目标 App（本应用）在主屏前台时 `startAppOnDisplay` 返回 `-4`（START_IN_USE_ON_MAIN）；主屏为桌面时正常返回 0；
  - **自定义 Intent**：`am start --display 8 -n com.android.settings/.Settings -f 0` 返回 true，Settings 渲染到虚拟屏；
  - **动态 resize**：`resize(540,960,210)` 返回 true 且取帧 540×960；`syncGeometry(true)` 返回 true 并恢复 1080×1920；
  - **按键注入**：`injectKey(BACK)` 返回 true（13+ 定向注入路径，失败自动回退 `input -d`）；
  - **卡片级联调**：临时自检构造真实任务（手动执行 → 打开应用 Settings → 延迟 2s → 坐标点击 → 返回）并提交给无障碍服务运行，采样到 `displayId=12`（虚拟屏），`tryGetScreenShot()` 取到 1080×1920 帧，任务正常结束（`interrupted=false`）并释放屏；保存的截图显示 Settings 渲染在虚拟屏上；
  - **UserService 版本缓存**：安装新 APK（versionCode 61427 → 253285716）后重启，应用检测到版本不一致，旧服务进程退出、新服务重新拉起，自检运行的是新代码；
  - **按屏保活**：Android 14 模拟器缺少 `PowerManager.userActivity(int,long,int,int)`，按方案放弃保活（日志记录），未使用全局唤醒。
- **Root 模式显示助手（模拟器手动 + 真机自动）**：
  - App 通过广播收到 `IRootDisplayService` Binder 后，`RootDisplayService` + 原 `DisplaySession` 成功建屏（displayId=19/20/21，720×1280）；
  - `startApp(com.android.settings)` 返回 0，取帧 720×1280，截图为 Settings，`injectKey(BACK)` 返回 true，释放正常；
  - **真机自动拉起已验证**（Xiaomi 23113RKC6C / Android 17，root 可用）：设置 Root模式后 `ps` 可见 root 的 `app_process`，兼容性自检显示 `RootDisplayService`，Root 模式下虚拟屏/预览/自检均正常；模拟器与无 root 真机无法执行 su，当时只能手动验证 helper 核心链路。
- **真机端到端（Xiaomi 23113RKC6C / Android 17 / HyperOS，Shizuku 13.6.0）**：
  - `createDisplay` 成功且 `trusted=true`（flags=97737，含 `TRUSTED`/`OWN_FOCUS`），displayId=2/3/4/5，取帧 1440×3200；虚拟屏截图为小米「设置」界面，不是主屏镜像；
  - `startAppOnDisplay(com.android.settings)` 与自定义 `am start --display` 均成功；按屏 `getWindowsOnAllDisplays` 返回 1 个窗口、活动窗口可读（`FrameLayout`）、`runGesture(displayId, …)` 回调成功；
  - 主屏占用检查返回 `-4`；`resize(720,1600)` 后取帧 720×1600，`syncGeometry(true)` 恢复 1440×3200；
  - 卡片级联调（打开应用 Settings → 延迟 → 中心点击 → 返回）运行于 `displayId=5`，截图里 Settings 已从首页跳到「我的设备」，说明点击确实落在虚拟屏；任务正常结束并释放；
  - 按键注入返回 true，但 Android 17 上 `InputManager.getInstance` 隐藏方法不存在，定向注入自动回退 `input -d`；`DisplayManager.setDisplayImePolicy` 与 `PowerManager.userActivity` 在该 ROM 上同样不存在，IME 策略与按屏保活按降级路径处理（日志记录）；
  - 设置 → 虚拟屏 →「默认运行屏幕」可切到"虚拟屏"且选中状态保持（Shizuku 已授权），验证后已恢复"主屏"。
- **待真机验证**：
  - 更多 ROM（含 12/13）是否允许 shell/root 创建 `PUBLIC`+`OWN_CONTENT_ONLY` 屏、是否支持 `TRUSTED`/`OWN_FOCUS`，以及去 trusted 后的焦点表现；
  - Root 助手的 `su -c` 拉起、root 域 SELinux、`app_process` + 隐藏 API 在 Magisk/KernelSU 等 root 方案上的兼容性，以及 App 被杀后 watchdog 释放屏是否及时；
  - 输入法实际落点（当前 Android 17 缺少 `setDisplayImePolicy`，IME 可能弹在主屏）、横屏 App 的方向表现与 `syncGeometry` 的实际效果；
  - 目标 App（微信/淘宝等）是否接受副屏、`FLAG_SECURE` 页面黑屏；
  - 文字输入/剪贴板、完整多卡片任务与多任务并发；
  - 各 ROM 上 `dumpsys activity activities` 顶部任务格式差异（当前 Android 14/17 均可用）。

## 5. 风险与限制

- 创建能承载其它 App 的虚拟屏依赖 shell 身份与 `ADD_TRUSTED_DISPLAY`/`INTERNAL_SYSTEM_WINDOW`；部分 ROM 会裁剪，表现为建屏失败或没有独立焦点（自动去掉 trusted 后主屏焦点可能被短暂影响）。
- Shizuku UserService 由 Shizuku 管理：已在绑定前做版本比对与强制重绑，但同一秒内的重复构建仍可能复用同版本服务；调试时若发现行为未更新，可先停用再启用无障碍服务或手动结束 `:UserService` 进程。
- 虚拟屏不是镜像、不隔离数据、不绕过 `FLAG_SECURE`、不虚拟化硬件；部分 App 拒绝在副屏运行或把关键弹窗放到主屏。
- 读屏依赖无障碍返回副屏窗口；个别 ROM 不返回时节点类动作会读不到，需要截图/OCR 兜底（方案第 3 章，未实现）。
- 每任务一块屏，并发任务各占一块；未限制并发屏数量（方案建议资源紧张时限制），标记 [待补充：并发屏数量上限]。
- Root 模式显示助手依赖 `su -c`、`app_process`、root 域 SELinux 与隐藏 API；部分 root 方案/ROM 可能拒绝启动或禁止建屏，此时虚拟屏判定失败并提示（root 命令通道仍可用）。助手通过公开广播交付 Binder，nonce 校验 + 服务端调用方 uid 校验；广播本身对其他 App 可见，但拿不到 nonce 或过不了 uid 校验都无法操作屏。

## 6. 变更文件

新增：

- `app/src/main/java/top/bogey/touch_tool/service/display/`：`ShellContext.java`、`DisplayFlags.java`、`IDisplayService.java`、`ShizukuDisplayService.java`、`DisplayCapability.java`、`DisplaySession.java`、`AmStartCommand.java`、`TaskDumpParser.java`、`RootDisplayProtocol.java`、`RootDisplayService.java`、`RootDisplayBinder.java`、`RootDisplayServer.java`
- `app/src/main/aidl/top/bogey/touch_tool/service/display/IRootDisplayService.aidl`
- 单测：`app/src/test/java/top/bogey/touch_tool/service/display/`：`DisplayFlagsTest.java`、`AmStartCommandTest.java`、`TaskDumpParserTest.java`

修改（主要）：

- `app/src/main/aidl/.../IShizukuService.aidl`
- `service/super_user/shizuku/ShizukuService.java`、`ShizukuSuperUser.java`、`service/super_user/ISuperUser.java`、`service/super_user/root/RootSuperUser.java`
- `service/TaskRunnable.java`、`bean/task/Task.java`、`ui/blueprint/code/TaskCode.java`
- `utils/AppUtil.java`、`bean/other/NodeInfo.java`、`service/MainAccessibilityService.java`、`utils/event/EventBus.java`
- `utils/tree/NodeSearchUtil.java`、`utils/tree/ScrollerUtil.java`
- 动作：`OpenAppAction`、`SystemKeyAction`、`TouchAction`、`TouchPointAction`、`GestureAction`、`MultiTouchGestureAction`、`ReplayUiAction`、`NodeTouchAction`、`TouchNodeFindAction`、`FindNodeAction`、`IsNodeExistAction`、`GetWindowsAction`、`GetViewTextAction`、`EditTextInputAction`、`EditTextPasteAction`、`WaitNodeAction`、`ScrollContainerAction`、`GetImageAction`、`TouchImageAction`、`TouchColorAction`、`FindColorsAction`、`FindImageAction`、`FindImagesAction`、`FindMultiColorsAction`、`GetColorAction`、`IsColorExistAction`、`IsImageExistAction`、`ParseBarcodeAction`、`YoloDetectAction`、`ReadScreenTextAction`、`ExportUiTreeAction`
- 设置与 UI：`SettingKeys.java`、`SettingSaver.java`、`SettingView.java`、`BlueprintView.java`、两套 `view_setting.xml`、`popup_blueprint_menu.xml`、`strings.xml`、`string_array.xml`
- 构建：`app/build.gradle.kts`（versionCode 按构建时间递增，解决 Shizuku UserService 版本缓存）
- 文档：`docs/卡片使用说明.md`（及其生成的 `docs/docs/cards/index.html`）

## 7. 复现步骤（模拟器 + Shizuku）

本次验证环境：Android 14（API 34，x86_64）模拟器，Shizuku v13.6.0。

1. 安装 Shizuku（GitHub release v13.6.0，`shizuku-v13.6.0.r1086.2650830c-release.apk`，2,571,773 字节，SHA-256 `6E273AB0E991C4E79BC8B1BBB9B9DD739CCAC1A8712A541A214078886B7B790F`）：
   ```sh
   adb install -r shizuku-13.6.0.apk
   ```
2. 以 shell 身份启动 Shizuku 服务（v13.6 的新启动命令；`adb shell` 本身是 uid 2000）：
   ```sh
   pm_path=$(pm path moe.shizuku.privileged.api) && apk_path=${pm_path#package:} && $(dirname $apk_path)/lib/*/libshizuku.so
   ```
   启动后 `adb shell ps -A | grep shizuku` 应看到 `shell ... shizuku_server`。
3. 让 TouchTool 请求授权：
   - 启用无障碍服务：`adb shell settings put secure enabled_accessibility_services top.bogey.touch_tool.debug/com.google.android.accessibility.selecttospeak.SelectToSpeakService`，再 `settings put secure accessibility_enabled 1`；
   - TouchTool 设置 → 超级用户 → Shizuku模式 → Shizuku 弹窗选 "Allow all the time"；
   - `adb shell ps -A | grep touch_tool` 应看到 `shell ... top.bogey.touch_tool.debug:UserService`。
4. 之后任务菜单「运行屏幕」可切换为"虚拟屏"（或设置 → 虚拟屏 →「默认运行屏幕」设为虚拟屏）。

> Shizuku server 不会随模拟器重启自动恢复，重启后需重新执行第 2 步（或改用 Shizuku 的无线调试自启动）。

## 8. Root 模式（可选）

已在 root 真机（Xiaomi 23113RKC6C / Android 17）完成自动拉起验证；模拟器只能手动以 root 启动 helper 验证核心链路：

1. TouchTool → 设置 → 超级用户 → **Root模式**，在 Root 管理器里允许 `su`；
2. `RootSuperUser` 取得 `su` 会话后，用 `su -c` 拉起常驻 `app_process`（`RootDisplayServer`），把 `IRootDisplayService` Binder 通过显式广播交给 App；
3. `adb shell ps -A | grep -E "RootDisplayServer|app_process"` 应能看到助手进程；`adb logcat | grep RootDisplay` 可看建连日志；
4. 设置 → 虚拟屏 →「默认运行屏幕」→「虚拟屏」应不再置灰/提示（`DisplayCapability` 走 `RootDisplayService`）；
5. 切换超级用户模式、退出 App、或 App 进程被杀时，助手会释放全部虚拟屏并退出。

> Root 助手依赖 `su -c`、`app_process`、root 域 SELinux 和隐藏 API；个别 root 方案/ROM 可能拒绝启动。失败时 Root 命令通道仍可用，虚拟屏会回退提示；可抓 `RootDisplay`/`虚拟屏` 标签日志排查。手动验证命令：`CLASSPATH=<apk> /system/bin/app_process /system/bin top.bogey.touch_tool.service.display.RootDisplayServer <nonce> <appUid> <appPid> <包名> top.bogey.touch_tool.ROOT_DISPLAY_BIND`。
