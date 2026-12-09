# Mika 体验增强（P0–P3）实现说明

> 对应方案：[Mika虚拟屏移植分析.md](Mika虚拟屏移植分析.md) 第 3 章与 3.5 优先级。虚拟屏基础能力见 [Mika虚拟屏移植实现说明.md](Mika虚拟屏移植实现说明.md)。
> 目标：先审计已有实现，再补齐 P0–P3；行为以方案 3.3 的技术要点为基准，方案未明确的按最小可用默认处理并标注。

## 1. 审计结论（哪些已经做过）

| 能力 | 之前状态 | 本次处理 |
|---|---|---|
| P0 特权通道持久化 | Shizuku UserService 已有绑定、版本比对强制重绑、断线失效标记；但 `onServiceDisconnected` 不会自动重连 | 新增退避自动重连（1s/2s/4s…封顶 30s） |
| 读屏质量 + OCR | `ReadScreenTextAction` 已有“树为空才 OCR”的简单回退，OCR 服务/模型库现成 | 新增 `TreeQuality` 质量评估 + 按质量触发 OCR + 行过滤/去重/合并 |
| 拟人化手势 | 手势路径已有用户可配的随机偏移，但没有节奏/落点/弧线 | 新增 `GesturePacing`，接入触摸轨迹、坐标点击、控件点击/长按 |
| 屏幕变化检测 | 只有固定延迟/节点等待，无像素级变化 | 新增 `FrameMath` + 新卡「等待屏幕变化」 |
| 启动入口解析 + 主屏占用 | 虚拟屏 `startAppOnDisplay` 已有主屏占用检查；启动入口只走 `getLaunchIntentForPackage` | 新增 `LaunchEntryResolver`（MAIN/LAUNCHER 回退、避开跳板页） |
| 剪贴板通道 | 只有普通剪贴板读写卡/`ACTION_PASTE`，没有 shell/root 通道 | AIDL 增加设置/读取/清空剪贴板与组合键注入，虚拟屏粘贴接入 |
| 应用静音 | 无 | 新增 `AppMuter`（PLAY_AUDIO appops，原值记录、引用计数、持久化恢复） |
| 主屏占用检测/接管 | 只有启动前 `START_IN_USE_ON_MAIN` 检查 | 新增 `MainScreenWatch`：主屏打开任务 App 时暂停，切走后自动继续（接管 UI/挪回未做） |
| 悬浮窗实时预览 | 有 `FloatWindow` 基础设施，无虚拟屏预览 | 新增 `DisplayPreviewFloatView`（约 2fps） |
| 兼容性自检 | 只有权限自检弹窗 | 新增 `CompatibilityCheck` + 设置页入口，输出可复制报告 |

## 2. P0：Shizuku 通道持久化

- `ShizukuSuperUser.onServiceDisconnected` 现在会调用 `scheduleRebind()`：
  - 按 1s、2s、4s… 封顶 30s 退避；
  - 重连前校验当前仍是 Shizuku 模式、Shizuku 仍在运行、权限未撤销；
  - 连接成功重置退避计数；
  - 重连时继续走原有的 `peekUserService` 版本比对与 `releaseAllDisplays`，避免旧服务/残留屏。
- `isValid()` 改为同时检查 `asBinder().isBinderAlive()`，避免拿到死 binder 继续用。
- 验证：真机上 `kill` 掉 `:UserService` 进程，日志出现 `UserService 断开，1000ms 后重连`，随后新进程连上（pid 396 → 1023）。

## 3. P1：拟人化手势、屏幕变化、读屏质量 + OCR

### 3.1 拟人化手势（`utils/gesture/GesturePacing.java`）

- 落指前 30–120ms 随机停顿；
- 单击按住 50–120ms；长按只加长不缩短（最多 +8%）；
- 元素落点随机偏移：不超过宽高 1/5、最多 12px，始终在元素内；坐标点击最多偏 3px；
- 轨迹复制后做：每点 ±2px、每段时长 ±8%、单指 3 个以上关键点的中段加轻微弧线（≤6% 距离且 ≤30px）；
- 全局设置「手势节奏」自然/瞬时，瞬时供回放/测试；`GesturePacing.setInstantForTest` 供单测。
- 接入：`TouchAction`、`GestureAction`、`TouchPointAction`、`NodeTouchAction`；`PinTouchPath` 增加按“给定轨迹列表”生成 Stroke 的重载。
- 单测：`GesturePacingTest`（瞬时不变、落点边界、按住范围、路径时长/坐标范围）。

### 3.2 屏幕变化检测（`utils/screen/FrameMath.java` + `WaitScreenChangeAction`）

- 12×24 格，每格 4×4 点平均亮度；差 ≥12 的格算变化；
- ≥3 格变化 = 画面变化；≥25% 格 = 换页；
- 点击区域 5×5 取样、≥2 点变化才认为“这里变了”；
- 新卡「等待屏幕变化」：等待类型（画面变化/页面切换/画面稳定）、超时秒数、执行/未达成针脚；等待期间可被停止；
- 单测：`FrameMathTest`（阈值/空帧）。
- 卡片说明已加入 `docs/卡片使用说明.md`。

### 3.3 读屏质量 + OCR 补全（`utils/tree/TreeQuality.java`）

- 统计有名字节点、可点节点、可点且命名比例、超大无字容器；判定 GOOD/PARTIAL/POOR；
- 只有非 GOOD 或树为空才 OCR；OCR 行过滤纯符号/低置信度/中文屏里的短西文数字串，去重并与树文本合并；
- 树本身 GOOD 时，OCR 补字少于 3 行视为噪声不采用；结果写任务日志（质量、补了几行）；
- OCR 仍走现有 `LiteRTModel` OCR 服务；没有模型时只记录日志，不影响任务；
- 单测：`TreeQualityTest`（质量阈值、去重/过滤）。

## 4. P2：主屏占用、静音、启动入口、剪贴板

### 4.1 主屏占用检测/暂停（`utils/app/MainScreenWatch.java`）

- `OpenAppAction` 在虚拟屏成功启动时记录 `TaskRunnable.displayAppPackage`；
- 主屏无障碍事件包名等于该 App 时 `forcePause()`，任务日志 + Toast；主屏切走后 `forceResume()`；
- 只做“检测 + 暂停/继续”；“把任务挪回虚拟屏/继续按钮/10 分钟超时”依赖任务栈与 UI，标记 [待补充]。
- 验证：真机自检中 pause=true、resume=true。

### 4.2 应用静音（`utils/audio/AppMuter.java`）

- 虚拟屏启动 App 前 `appops get PLAY_AUDIO` 记录原值（含 `No operations. Default mode` → `default`），设 `ignore`；
- 多任务引用计数；最后一个引用恢复；台账写入 SharedPreferences，App 启动后 `recover()` 恢复上次遗留；
- 跳过系统包与本应用；
- 验证：真机微信包 `PLAY_AUDIO: ignore` → `default`。

### 4.3 启动入口解析（`utils/app/LaunchEntryResolver.java`）

- 优先 `getLaunchIntentForPackage`；失败时按 MAIN/LAUNCHER 查询、按 priority 排序、避开名称含 splash/trampoline/welcome/loading 的跳板页；
- `OpenAppAction` 使用解析结果，不再只依赖 `getLaunchIntent`；
- 冷启动/跳板后空任务处理未做，标记 [待补充]。

### 4.4 剪贴板通道（AIDL 18–21）

- `IShizukuService`/`IRootDisplayService` 增加：
  - `setClipboardText`、`getClipboardText`、`clearClipboard`；
  - `injectKeyCombination(displayId, keyCodes)`，走 `input -d … keycombination`。
- 服务端用 shell/root 身份写剪贴板，带 `IS_SENSITIVE` 与 `SUPPRESS_CLIPBOARD_OVERLAY`；
- `EditTextPasteAction` 在虚拟屏上把 App 剪贴板内容写入特权剪贴板，再 `ACTION_PASTE`；失败补 Ctrl+A/Ctrl+V；能读回原剪贴板才恢复，读不到不清空；
- 验证：真机 Shizuku 模式自检「剪贴板通道：可设置（读回=touch_tool_selfcheck）」通过；Root 模式写入成功。

## 5. P3：悬浮预览、兼容性自检

### 5.1 虚拟屏实时预览（`DisplayPreviewFloatView`）

- 复用 `FloatWindow` 基础设施，右下/右上悬浮小窗，约 2fps 从 `TaskRunnable.getPreviewFrame()` 取帧；
- 任务结束/停止/释放屏自动关闭；
- 设置页「虚拟屏实时预览」开关（默认关闭）；
- 验证：真机任务运行时主屏右上角悬浮窗显示虚拟屏画面（截图已保存为 `build/feature_test_preview.png`）。

### 5.2 兼容性自检（`CompatibilityCheck` + `CompatibilityCheckDialog`）

- 检查：Android 版本、无障碍、超级用户通道、虚拟屏能力、副屏特性、悬浮窗权限、通知权限、启动入口解析、建屏/释放、剪贴板通道；
- 后台逐项执行，异常/超时独立，输出中文诊断文本，可一键复制；
- 设置页「兼容性自检」入口；
- 真机结果：10 项通过 / 0 项失败。

## 6. 设置页「虚拟屏」二级界面

### 6.1 原设置页盘点

| 原条目 | 归属 | 处理 |
|---|---|---|
| 默认运行屏幕（`TASK_DISPLAY_MODE`） | 任务设置 | 移入二级页「运行位置」 |
| 虚拟屏实时预览（`TASK_DISPLAY_PREVIEW`） | 任务设置 | 移入二级页「画面与建屏」 |
| 超级用户（`PERMISSION_SUPER_USER`，Root/Shizuku/不启用） | 应用设置 | **保留在主设置**（同时被 shell 命令等全局能力使用）；二级页只显示状态 + 切换提示 |
| 兼容性自检 | 应用设置 | 主设置保留；二级页「诊断」提供同一入口，方便建屏失败时就近排查 |
| 权限自检 | 应用设置 | 与虚拟屏无直接关系，保留主设置 |
| 手势节奏 | 任务设置 | 非虚拟屏专属，保留主设置 |
| 建屏参数 | 不存在 | 当前实现固定跟随主屏、每任务一块屏；二级页只展示只读信息，不新增可编辑项 |
| 显示服务开关 | 不存在 | 由「默认运行屏幕」+ 超级用户通道决定；二级页展示「虚拟屏能力」状态与刷新 |

### 6.2 入口与分组

- 入口：设置 → 任务设置 →「虚拟屏」，摘要实时显示 `运行位置 · 预览开关 [· 虚拟屏不可用]`，点击打开 `DisplaySettingActivity`。
- 二级页四组：
  1. **运行位置**：默认运行屏幕（主屏/虚拟屏），保留能力门槛：无通道时置灰，点击虚拟屏 Toast 原因并回退主屏；系统未声明副屏特性时提示但不拦截。
  2. **特权通道**：Root/Shizuku 状态（模式 + 已连接/未授权，只读，点击提示去主设置切换）、虚拟屏能力（可用 + 实现类 / 不可用原因）、刷新状态。
  3. **画面与建屏**：实时预览开关、建屏参数（`宽×高 @dpi · 跟随主屏、每任务一块屏`，只读）、释放所有虚拟屏（二次确认，避免误关运行中的任务）。
  4. **诊断**：兼容性自检（与主设置同一弹窗）。
- 从二级页返回主设置时 `onResume` 刷新入口摘要；二级页自身每次 `onResume` 重新读取设置与能力，避免授权后状态不更新。

### 6.3 交互与功能保留

- 原「默认运行屏幕」的防呆逻辑（能力检测、Toast、回退主屏、副屏声明提示）完整搬入二级页。
- 原「实时预览」开关直接写同一 `SettingSaver.TASK_DISPLAY_PREVIEW`，任务侧读取逻辑不变。
- 「释放所有虚拟屏」调用 `IDisplayService.releaseAllDisplays()` 并 `DisplaySession.invalidateAll()`，只清虚拟屏，不影响主屏；执行前弹确认框。
- 超级用户选择仍只在主设置一处，避免两个入口互相触发 `SuperUser.getInstance()` 切换/重连；二级页显示状态并提示切换位置。
- 两套主设置布局同步删除旧行、加入入口行；二级页使用单一响应式布局，横竖屏均可滚动。
- 验证：模拟器与真机均能打开二级页；真机显示 `Shizuku模式 · 已连接`、`可用（ShizukuDisplayService）`、`1440×3200 @560dpi`；切到虚拟屏后主设置入口摘要变为 `虚拟屏 · 预览开`。

## 7. 真机验证（Xiaomi 23113RKC6C / Android 17 / HyperOS）

- Root 模式：`RootSuperUser` 成功拉起 `RootDisplayServer`（`ps` 可见 root 的 `app_process`），自检显示 `RootDisplayService`；说明 Root 模式常驻显示服务已真实跑通。切换模式/重试时会先 `pkill` 旧助手，修复了重复 init 遗留多个 root 进程的问题。
- 虚拟屏卡片：临时任务（打开设置 → 等待稳定 → 点击 → 延迟 → 读屏）运行于真实虚拟屏，`a11y windows=1`、`active=FrameLayout`、树质量 PARTIAL（27 个命名节点）、预览悬浮窗可见。
- 画面变化：首轮采样 `changed=true page=true cells=97/288`。
- 应用静音：`PLAY_AUDIO` 从 ignore 恢复 default。
- 主屏占用：pause=true / resume=true。
- 自检：Shizuku 模式 10/10 通过（建屏/剪贴板可读写/启动解析/权限等）。
- Shizuku 重连：kill UserService 后 1s 自动重连，新 pid 正常。
- 已知限制：
  - 主屏接管只做暂停/自动继续，没有“继续”按钮和挪回虚拟屏；
  - 等待屏幕变化卡已完成注册与算法单测，真实长流程仍建议真机再回归；
  - OCR 需要用户导入 OCR 模型，未导入时只记录日志；
  - 跳板页只做名称启发式，冷启动/空任务处理未做。

## 8. 新增/修改文件

新增：

- `utils/gesture/GesturePacing.java`
- `utils/screen/FrameMath.java`
- `utils/tree/TreeQuality.java`
- `utils/app/LaunchEntryResolver.java`
- `utils/app/MainScreenWatch.java`
- `utils/audio/AppMuter.java`
- `utils/selfcheck/CompatibilityCheck.java`
- `bean/action/logic/WaitScreenChangeAction.java`
- `ui/setting/CompatibilityCheckDialog.java`
- `ui/setting/DisplaySettingActivity.java`
- `res/layout/activity_display_setting.xml`
- `ui/custom/float_view/DisplayPreviewFloatView.java`
- 单测：`GesturePacingTest`、`FrameMathTest`、`TreeQualityTest`

修改（主要）：

- `service/super_user/shizuku/ShizukuSuperUser.java`（自动重连）
- `service/display/IDisplayService.java`、`ShizukuDisplayService.java`、`RootDisplayService.java`、`RootDisplayBinder.java`、`service/super_user/shizuku/ShizukuService.java`（剪贴板/组合键；Shizuku 侧用 `ShellContext` 构造剪贴板避免包名/uid 校验失败）
- `service/super_user/root/RootSuperUser.java`（旧助手 `pkill` 清理）
- `bean/action/node/EditTextPasteAction.java`（虚拟屏剪贴板粘贴）
- `bean/action/app/OpenAppAction.java`（启动入口/静音/主屏包记录）
- `service/TaskRunnable.java`（静音、预览、主屏包、预览帧）
- `service/MainAccessibilityService.java`（主屏占用事件、AppMuter.recover）
- `bean/action/ActionType.java`、`ActionInfo.java`、`ActionMap.java`、`ui/blueprint/...`（新卡注册）
- 设置：`SettingKeys.java`、`SettingSaver.java`、`SettingView.java`、`DisplaySettingActivity.java`、两套 `view_setting.xml`、`activity_display_setting.xml`、`strings.xml`、`string_array.xml`
- 文档：`docs/卡片使用说明.md` 及生成 `docs/docs/cards/index.html`
