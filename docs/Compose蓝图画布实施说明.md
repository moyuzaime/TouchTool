# Compose 蓝图画布实施说明

> 对应方案：[Compose蓝图画布方案.md](Compose蓝图画布方案.md)
> 完整对齐路线：[Compose蓝图完整移植方案.md](Compose蓝图完整移植方案.md)
> 实施范围：阶段 2 起步，已推进到**阶段 3 大部分 + 阶段 4 部分**；经典 `BlueprintView` 保留不动。
> 签名：按用户要求新建 APK 签名密钥，`debug`/`release` 都使用该密钥构建。
> 完成度与未完成项见文末「阶段完成度」，未完成处均标 `[待补充]`，不宣称阶段 4 全量对齐。

## 1. 已完成范围

### 1.1 工程与入口

- `gradle/libs.versions.toml`：新增 Compose BOM、`activity-compose`、`lifecycle-viewmodel-compose` 与 `org.jetbrains.kotlin.plugin.compose`。
- Kotlin 编译由 **AGP 9.4.1 内置 Kotlin** 提供（`android.builtInKotlin`），未重复应用 `org.jetbrains.kotlin.android`，避免与内置支持冲突。
- `app/build.gradle.kts`：`buildFeatures.compose = true`、Compose 依赖、`compileSdkMinor = 1`；新增 `newSigning` signingConfig，`debug`/`release` 共用。
- `BuildConfig` 重新开启（`buildFeatures.buildConfig = true`），用于阶段 0–3 的 DEBUG 菜单入口。
- `nav_main.xml`：新增 `composeBlueprint` destination（`taskId` 参数）、`action_blueprint_to_compose` 与 `action_compose_to_blueprint`。
- `popup_blueprint_menu.xml` + `BlueprintView.showTaskMenu()`：新增「Compose 画布（实验）」；主版本 `BuildConfig.ENABLE_COMPOSE_BLUEPRINT=true`，`BuildConfig.DEBUG` 或设置 `COMPOSE_BLUEPRINT` 开启时显示；该设置默认 `true`，release 默认也显示，noCompose 变体整体隐藏。
- `strings.xml`：`compose_blueprint_canvas`、设置项 `blueprint_setting_compose_entry*`。

### 1.2 代码结构（`ui/blueprint/compose/`）

| 文件 | 职责 |
|---|---|
| `ComposeBlueprintView.kt` | Fragment + ComposeView + 导航参数 |
| `BlueprintViewModel.kt` | Task 加载、pin/unpin、Controller/Undo 生命周期 |
| `BlueprintUiState.kt` | camera/selection/revision/drag/linkPreview/marquee/cardPositions/pinSlots |
| `BlueprintController.kt` | 所有写操作唯一入口：增删改、移动、连线、值编辑、撤销、save |
| `BlueprintScreen.kt` | Grid/Link/Card/Overlay 图层、顶栏、卡片菜单、加卡/运行 |
| `canvas/CameraState.kt` | 相机纯数学（复用 `BlueprintCamera`） |
| `canvas/GridLayer.kt` | 屏幕坐标网格 |
| `canvas/LinkLayer.kt` | 内容坐标 Path + `drawWithCache` 思想、相机变换绘制 |
| `canvas/OverlayLayer.kt` | 选中框/框选/连线吸附高亮 |
| `card/BlueprintCard.kt` | Compose 卡片壳、标题/描述/四向针脚/动作按钮 |
| `card/PinEditorRegistry.kt` | Compose 类型分派（替代 `PinInfo.getWidget()` 反射） |
| `card/editors/PinEditors.kt` | 字符串/数字/布尔/下拉/颜色/应用/坐标/区域/触摸/图片/值区域编辑器 |
| `card/editors/PinEditorCommon.kt` | 摘要行、文本/数字/下拉 Dialog |
| `gesture/BlueprintGestures.kt` | 平移/缩放/拖卡/拖针脚/框选/长按菜单 |
| `gesture/CanvasHitTester.kt` | 卡片/针脚命中与框选（纯逻辑） |
| `gesture/GestureState.kt` | 手势状态机枚举 |
| `undo/ComposeUndoManager.kt` | 双栈、上限 50、合并、`isApplying` |
| `undo/commands/Commands.kt` | Add/Remove/Move/Link/PinValue/Property/Composite |
| `util/CardGeometry.kt` | 估尺寸、四向分区、槽中心（含纯函数供单测） |
| `util/Geometry.kt` | Rect/Offset/网格坐标小工具 |
| `theme/BlueprintTheme.kt` | 从现有 Material attr / 动态取色映射 Compose 主题 |

### 1.3 交互与数据流

- 写操作统一走 `BlueprintController`：改模型 → 记录撤销 → `revision++` → 按需 `task.save()`；任务/变量外部变化通过 `TaskSaveListener`/`VariableSaveListener` 刷新。
- 中间态（拖动偏移、连线预览、框选、值编辑）只进 `BlueprintUiState`；拖动结束才写 `action.pos`。
- 卡片位置不直接依赖可变 `Point`：`state.cardPositions` 是 `mutableStateMapOf<String, IntOffset>`，卡片 `Modifier.offset { state.positionOf(action) }` 读快照状态，拖动提交/撤销后能真正重新布局。
- 槽位用 `LayoutCoordinates.localBoundingBoxOf` 相对卡片计算，避免 `positionInParent` 逐级累加在 Compose 图层下的偏差；写入前判重，避免布局循环。
- 撤销命令只存 ID / 值 / 坐标快照，不持 View；连线恢复先 `clearLinks` 再 `mutualAddLink`。
- 值控件外层用 `key(revision)` 重建：`PinValueArea` 等值对象是原地修改，Compose 强跳过会按实例相同跳过子组合，撤销后摘要会留在旧值；revision 变化强制重建编辑区后，撤销/重做能同步刷新。
- 卡片只在视口内组合（带 200px 余量）；未测量卡用 `CardGeometry.estimateSize` 估算，保证跨屏连线仍有端点。
- 新建卡估尺寸前尚未 `addAction`，`Pin.showAble(task)` 可能按 owner 取不到动作而 NPE；`CardGeometry.isPinVisible` 在 owner 不在任务里时按可见处理，入任务后靠 revision 重算。
- 连续加卡先按估算尺寸在视口中心找空位（2 格阶梯外扩 24 次），再把结果夹回可见区域；找不到空位时允许重叠，避免新卡直接落到屏幕外。
- 点按已连接针脚弹「断开这条连线吗？」确认框（`controller.showPinMenu/disconnectFromMenu`）；拖动针脚仍是建连/换线，二者用是否超过 touchSlop 区分，避免误触断线。
- 连线命中：槽点视觉/测量仍为 18dp，但命中区按经典 `getLinkAblePinView` 的 32dp 口径扩成 32dp 方块；只给当前展开状态可见的针脚建命中区，重叠区按槽心最近选。拖线目标再按 `sourcePin.linkAble(target)` 过滤，排除同 owner、同方向、类型不兼容的针脚；命中后预览线头吸附到目标槽心，抬手才 `mutualAddLink`，不改变已有连线。
- 边缘自动滚动：拖卡/连线/框选时指针进入 56dp 边缘带，由 `withFrameNanos` 循环按 360dp/s 平移相机；拖卡同步反向补 pending，让卡片留在指针下；连线每帧重算目标针脚，框选更新 `currentContent`。纯方向系数在 `util/EdgeScroll.kt`，有 JVM 单测。
- 复制/粘贴：顶栏「更多」提供「复制选中（n）」→ 页面内剪贴板（动作/值深拷贝）→「粘贴（n）」按包围盒居中到视口；一次粘贴记一条 `AddActionsCommand`，撤销整组移除。剪贴板按页面隔离，跨任务/持久化/组内连线重建未做。
- 搜索：顶栏放大镜进入搜索模式；按标题/描述/针脚标题/针脚值扫描（单次上限 300 条），`SearchMatcher` 负责大小写/正则匹配并给出首个高亮范围，结果面板用 `AnnotatedString` 高亮；面板顶部「全部/卡片/针脚」`FilterChip` 切换扫描范围，另有「Aa」「.*」「拼」「位」开关大小写敏感/正则/拼音/位置，拼音走 `AppUtil.isStringContainsWithPinyin`（正则模式下不叠拼音），位置匹配 `x,y` 网格坐标，结果按卡片标题分组；点结果或上/下一个选中卡片并用 220ms 相机动画居中，结果面板自动收起，点计数可重新展开；查询非空时即使 0 条也保留面板并显示「无结果」，避免过滤到 0 后无法切回；关闭恢复最小顶栏。
- 无障碍：卡片不合并子节点，保留 `contentDescription="卡片：标题"`、`traversalIndex=y*10000+x`、`isTraversalGroup` 与展开/锁定/复制/删除 `customActions`；每个槽点是独立节点，描述「输入/输出针脚 名称，值，已连接/未连接」，已连接时提供「断开连接」动作；画布 Grid/Link/Overlay 三层 `clearAndSetSemantics {}`；搜索计数 `liveRegion=Polite`。
- 顶栏自适应（首版）：按 `screenWidthDp` 分档，<420dp 用 36dp（411dp 上标题可完整显示）、≥420dp 用 40dp、<360dp 把撤销/重做移到第二行；搜索模式仍单行，搜索面板从顶栏下方展开。
- 动态针脚（部分）：`PinAdd` 的「＋ 添加针脚」按模板复制新针脚插到 `PinAdd` 前；动态值针脚行的**标题 +「≡」区域**都可长按拖动（值控件和「×」不参与，避免抢编辑/删除手势）：长按震动后行跟手并抬升 8dp 阴影；未跨半行时相邻目标做 3dp 反向提示，跨过半行后同组其它行按目标步数做 120ms 让位预览，松手才一次性写回顺序并只记一条 `PinListChangeCommand`，撤销整次排序。单击不做任何事，不弹菜单。删除用独立「×」按钮（纵向动态针脚原本就有）。`PinReorder` 只允许同方位动态针脚相邻换位，跨默认针脚/越界拒绝；成组添加的多针脚仍按单行排，成组行拖动未做。
- 复制组：`ClipboardLinks` 收集选中组内部连线（按源针脚 id 去重，返回动作下标/针脚下标），粘贴先把副本全部入任务，再按同样下标 `mutualAddLink` 重建；外部连线仍不复制，跨任务语义未做。
- 内联值编辑（部分）：`PinSingleSelect` 改为行内 `DropdownMenu`，选中立即提交并记撤销；普通数字（Integer/Float/Double/Long）与单行字符串（NORMAL/SINGLE_LINE/AUTO_PIN）改为卡片内 `BasicTextField`，IME Done/失焦提交，数字非法输入保持旧值；点画布卡片或空白会经根手势 `focusManager.clearFocus()` 提交并收起键盘（输入框自身消费 down，不受影响）。日期/时间/周期、NODE_PATH_TEXT/FILE_CONTENT 多行字符串与专用 Picker 仍用 Dialog 或只读摘要。
- 稳定性：卡片可见集合只看 `CardGeometry.estimateSize`，不再在测量回调写 `cardSizes` 后让卡片在 measure 期间进出组合，规避 30 卡 LinkTest 出现的 `LayoutNode should be attached to an owner`。
- 设置开关：`SettingKeys.COMPOSE_BLUEPRINT`（默认 true）控制蓝图菜单是否显示「Compose 画布」入口，也决定从任务列表打开任务时默认进 Compose 还是经典蓝图。DEBUG 构建仍始终显示，release 由开关决定。设置行在竖屏/横屏两套 `view_setting.xml` 中同名 `composeBlueprintSwitch`，主版本按 `ENABLE_COMPOSE_BLUEPRINT=true` 显示，noCompose 隐藏。
- 默认编辑入口：`BlueprintLauncher` 统一任务列表/搜索/Intent 打开任务的目标页；`ENABLE_COMPOSE_BLUEPRINT=true` 且 `COMPOSE_BLUEPRINT` 开启时进 Compose，否则进经典蓝图。Compose 顶栏「经典编辑器」在从任务列表直接进入时切到经典页，在从经典页进入时退回原经典页；noCompose 变体始终进经典页。
- 运行态：顶栏运行按钮通过 `ITaskListener` 的 `onStart/onExecute/onFinish` 标记手动卡与当前执行卡，`state.running` 命中的卡片画 3dp 绿边、标题旁显示绿色「运行中」、语义描述追加「运行中」；`onExecute` 会摘掉上一张非手动卡，手动卡保留到结束；启动被拒或非手动触发不亮。不展示执行进度百分比。
- 任务代码入口：顶栏「更多」菜单增加「任务代码」「卡片代码」，直接复用经典 `TaskCodeDialog.show/showCardPicker`；打开前 dump 一份文本，应用后刷新标题、清场景缓存/选中/搜索，旧撤销栈清空；若前后文本不同，记一条 `TaskCodeApplyCommand`，撤销/重做分别把前后文本再 `TaskCode.apply` 回来。
- 截图导出：画布内容单独一层 `rememberGraphicsLayer`，`drawWithContent` 记录网格/连线/卡片/覆盖层（不含顶栏与搜索面板）；导出时先按全部卡片包围盒临时缩放到装下整张画布、等两帧，`toImageBitmap` 后恢复原相机，再 `AppUtil.shareImage` 打开系统分享。导出图为视口分辨率，不拼高分辨率长图。

## 2. 构建、测试、签名

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
adb devices
adb -s <serial> install -r app\build\outputs\apk\debug\app-debug.apk
```

- 本机已验证 `assembleDebug` 与 `testDebugUnitTest` 通过；新增单测覆盖 `CameraState`、`CanvasHitTester`、`CardGeometry`、`ComposeUndoManager`。
- 新签名密钥在 `keystore/touchtool-release.jks`，口令在 `keystore/keystore.properties`；两者都不入库（`.gitignore`）。
- 重新生成方式见 [keystore/README.md](../keystore/README.md)。
- 旧签名应用升级会报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`；已验证需先卸载旧签名包（`adb shell pm uninstall <包名>`），仅 `uninstall -k` 仍会因保留数据签名校验失败。

### 2.1 无 Compose 共存变体

为与当前安装版本并存，新增 `noCompose` 构建类型：

```powershell
.\gradlew.bat :app:assembleNoCompose
adb -s <serial> install -r app\build\outputs\apk\noCompose\app-noCompose.apk
```

- 包名：`top.bogey.touch_tool.debug.nocompose`（主 debug 版为 `top.bogey.touch_tool.debug`，两者数据目录独立）；
- 标签：`点击助手·无Compose`；`versionName` 追加 `-nocompose`；
- 签名：与主版本共用 `newSigning`，证书 SHA-256 `a42142be…`，不覆盖主版本；
- `BuildConfig.ENABLE_COMPOSE_BLUEPRINT=false`：蓝图菜单的 Compose 入口、设置页「Compose 画布入口」都隐藏；`ComposeBlueprintView` 及 Compose 依赖仍随包编译，只做**功能入口移除**，没有裁剪源码/依赖。需要真正去掉类和依赖时要另做变体裁剪。
- 主 debug 包已安装版本保持不动；安装 noCompose 后 `pm list packages` 应同时出现两个包。

## 3. 与方案的差异 / [待补充]

以下为方案未明确、或与本机/本次范围不一致的地方，均按最小改动处理：

1. **[待补充：版本矩阵]** 方案 §4.1 写 Kotlin `2.2.20`、Compose BOM `2026.11.00`。本机 AGP 9.4.1 内置 Kotlin 为 `2.4.10`；`2026.11.00` 在 Google Maven 不存在，取同月补丁版 `2026.11.01`（Compose 1.13）。Compose 1.13 要求 `compileSdk >= 37.1`，故 `compileSdkMinor = 1`，`targetSdk` 仍为 37。
2. **[待补充：新签名规范]** 方案未定义 keystore 路径、别名、口令与 CI 注入方式。本次生成 `CN=TouchTool` 的 RSA-4096、10000 天密钥，口令随机写在未入库的 `keystore/keystore.properties`；发布流水线如何注入未定。
3. **[待补充：阶段 3–4 功能]** 搜索/高亮/定位/过滤、数字/下拉/单行字符串内联编辑、动态针脚增删与长按拖动、顶栏首版、任务代码/卡片代码入口、截图导出已实现；动态针脚真机拖动、辅助工具与 <320dp 顶栏降级仍未完成（对应方案阶段 3–4）。
4. **[待补充：值控件边界]** 日期/时间/周期针脚阶段 2 按方案"阶段 3 复用 MaterialDatePicker/TimePicker"暂只出只读摘要；复杂列表/变量/节点/区域等仍只出摘要行。字符串子类型中 URL/快捷方式/铃声/UI 录制未接专用 Picker。
5. **[待补充：长按菜单/框选交互细节]** 方案只给出状态机，未规定长按阈值、框选与平移的判定先后；实现为"按下后移动超过 touchSlop 即平移/拖卡，按住不动到系统长按阈值则框选或弹卡片菜单"。
6. **[待补充：APK 增量]** 方案 §8/DoD 要求 APK 增量 ≤4MB；当前 debug APK 约 45.6MB，基线 33.8MB，增量约 11.8MB（Compose + Material3 + tooling 依赖），未达标。release 未开 R8；是否用 R8/baseline profile 压缩需在阶段 4 评估。
7. **[待补充：跨屏连线裁剪]** 方案 §5.5 说按连线包围盒裁剪；当前实现使用任意尺寸 Canvas，不做显式裁剪（Compose 只在根节点裁剪），跨屏连线可以画出来，但"按包围盒裁剪"未单独做。
8. **[待补充：卡片宽度]** 卡片宽度由 `CardGeometry.cardWidthDp` 估算并网格对齐，最宽 720dp；在窄屏上宽卡需要横向平移查看。方案未给出"卡片宽度超过视口"时的降级规则。
9. **[待补充：值编辑语义]** 数字非法输入按方案建议"不写模型、保持旧值"，未保留经典页的"非法 reset"；对话框取消不记撤销。数字内联编辑只在 IME Done/失焦提交，点卡片其它区域不会主动清焦点。
10. **[待补充：任务代码/转自定义任务]** 已接「更多 → 任务代码/卡片代码」并复用经典编辑器；应用后重载/刷新标题并清空旧撤销，前后文本不同时记 `TaskCodeApplyCommand`，改标题的撤销/重做已真机通过；「卡片代码」选择器与「转自定义任务」入口未接。
11. **[待补充：双击缩放/适配]** 方案 §5.6 提到双击缩放/适配，但未定义是 2x 切换还是"适配全部卡片"，本次未实现。
12. **[待补充：粘贴的跨任务语义]** 方案 §5.10 只写了画布内深拷贝与组内连线重建，未定义剪贴板生命周期、跨任务粘贴与目标任务 id 改写。当前粘贴只在本页面内有效，组内连线已按针脚下标重建，多组剪贴板/命名分组未做。
13. **[待补充：边缘滚动参数]** 方案 §5.6 只写"指针靠近边缘时改相机"，未给边缘宽度/速度；本次取 56dp、360dp/s，可按手感调整。
14. **[待补充：搜索索引/选项]** 已做「全部/卡片/针脚」过滤、按卡片分组、大小写敏感/正则/拼音/位置；结果分组折叠、全部命中高亮与持久索引仍未做，每次输入仍是全量扫描、上限 300 条，拼音不与正则叠加。
15. **[待补充：顶栏自适应]** 已做首版：<420dp 36dp、≥420dp 40dp、<360dp 撤销/重做第二行；411dp 标题已真机确认完整显示。经典页 <320dp 的辅助工具/更多菜单降级、搜索时隐藏可选按钮等细节尚未完全对齐。
16. **[待补充：TalkBack 验收细节]** 方案 §5.8 要求 TalkBack/Switch Access，但本机未做实际播报走查；自定义动作「连接针脚」未提供（无障碍无法拖线），仅提供已连接时的「断开连接」。针脚语义里的运行态/搜索高亮态尚未播报。
17. **[待补充：动态针脚排序/让位交互]** 标题 +「≡」区域长按拖动，单击无菜单；删除用独立「×」按钮。`PinReorder`/`PinReorderTest` 覆盖相邻换位/默认针脚阻断/两端/方向/连续组/拖动方向目标/让位预览。未跨半行时相邻目标 3dp 反向让位（向上拖 +3dp、向下拖 -3dp；140ms 进、180ms 回，不回弹）；跨行后同组其它行 120ms 整行让位预览。整次拖动只记一条撤销命令。长按/让位预览的真机手势仍待回归（adb 注入未形成稳定拖动）；成组添加同组行、拖动自动滚动未做。
18. **[待补充：崩溃复现]** `PinSlot` 语义 null `toString()` 的 NPE 已修复，ComposeTest 页修复后可正常打开、进程存活；更早 30 卡 LinkTest 的 `LayoutNode should be attached to an owner` 仍可能与可见集合/布局回调有关，已把可见集合改为估算尺寸并在 `localBoundingBoxOf` 前判 `isAttached`，30 卡场景仍需干净环境回归。
19. **[待补充：内联编辑与 IME]** 单行字符串/数字已内联，点卡片/空白会提交并清焦点；NODE_PATH_TEXT/FILE_CONTENT 多行字符串与专用 Picker 仍走 Dialog/摘要；内联未做 IME 遮挡/0.2x/2x 缩放矩阵，`BasicTextField` 初始聚焦时首帧文本可能未立即绘制。
20. **[待补充：设置开关的 release 验证]** `COMPOSE_BLUEPRINT` 默认 true，同时控制蓝图菜单入口和任务默认打开页面；DEBUG 始终显示入口，release 的显隐/默认页尚未用 release APK 验证。
21. **[待补充：截图范围]** 导出会临时适配全部卡片后截图（视口分辨率），仍含选中/搜索高亮，未拼高分辨率长图、未处理透明底色；分享面板已弹出且相机会恢复，PNG 内容与尺寸未校验。
22. **[待补充：运行态范围]** 只高亮顶栏按钮启动的任务里「手动卡 + 当前 onExecute 卡」；触发器启动、并行分支、执行进度百分比均不显示。DEBUG 无障碍未启用时启动会被拒；临时启用后手动卡绿边已验证，但当前执行卡单独绿边与结束清理仍需带长延时的干净任务回归。

## 4. 真机验证与待回归

已在 Redmi K70（Android）上验证：

- 经典页 → 任务菜单 → Compose 画布 → 返回经典页；
- 网格、平移、点选卡片、拖卡（位置提交后刷新）、撤销/重做；
- 顶栏加卡（SelectActionDialog）后卡片出现并可拖动；
- 干净任务 `LinkTest`：手动执行输出槽拖到延时输入槽后两端槽点变实心，移动卡片后连线路径可见；经典页同样显示该连线；
- 值区域（延时 300~300 → 600~900）编辑、确定后摘要刷新、撤销后摘要回到 300~300（模型与保存一致）；
- 布尔开关可切换；卡片展开/半展开按钮正常；保存；新签名 APK 安装；
- 长按卡片弹菜单（展开/锁定/复制/删除），复制后新卡偏移、撤销可移除；长按空白拖拽框选后三张卡都进入选中态；
- 框选三张后拖其中一张，三张一起移动，撤销一次全部回到原位；
- 点按已连接针脚弹「断开」确认，确认后连线消失，撤销后连线恢复；
- 连续加卡按阶梯落位，新卡不再与已有卡完全重叠；视口边缘会夹回可见区域；
- 顶栏「更多」复制选中（1）→ 粘贴，卡片出现在视口中心并选中，撤销后移除；剪贴板数量显示正确；
- 搜索 `300` 在 LinkTest 命中 73 条（针脚值），ComposeTest 命中 2 条并按「延时」分组；点第一条后选中卡居中、面板收起，计数保留；关闭搜索恢复普通顶栏；
- 搜索过滤：ComposeTest 搜 `300` 后切「卡片」显示 0/0 与「无结果」，面板保留；再切「针脚」回到 2 条（1/2）；
- 搜索选项：`Aa`/`.*` 已接 `SearchMatcher`，单测覆盖大小写、正则、非法正则、空查询；「拼」已接 `AppUtil.isStringContainsWithPinyin`；UI 开关待真机点按确认；
- 修复 `PinSlot` 语义 null `toString()` 崩溃后，ComposeTest 的 Compose 页可正常打开、进程存活；
- 411dp 上顶栏标题完整显示 `ComposeTest`（36dp 图标档）；
- 内联下拉：重入策略「重新执行」→ 行内菜单 → 选「并行执行」生效、撤销恢复；
- 动态针脚：文本拼接卡点「＋ 添加针脚」增加一行「文本」，点「×」删除；撤销恢复新增针脚；
- 数字内联：文本截取卡「起始位置」1 → 内联输入 21 → IME Done 提交，卡片显示 21；撤销恢复 1；
- 设置开关：设置页「蓝图设置」出现「Compose 画布入口」且默认开启，开关可切 true/false 并即时写 `COMPOSE_BLUEPRINT`；DEBUG 菜单入口不受开关影响（设计如此），主 debug 菜单已确认显示该入口。
- 默认编辑入口：主 debug 从任务列表点 ComposeTestX 直接进入 Compose 画布；Compose 顶栏「经典编辑器」可切到经典蓝图；noCompose 包仍从任务列表直接进经典蓝图。
- 动态针脚排序：排序菜单已移除；文本拼接卡两条动态针脚此前用旧菜单验证过换位，新长按拖动路径尚未在真机完成。
- 运行态高亮：临时启用 DEBUG 无障碍服务后，LinkTest 运行按钮启动的延时卡把手动执行卡拉出 3dp 绿边，800ms 截图可见；任务很快结束，未截到「运行中」标签/onExecute 卡单独高亮。
- 任务代码：更多菜单打开经典「任务代码」编辑器，整任务 JSON 正常显示；用「标题」改成 `CComposeTes` 保存后顶栏标题即时刷新，撤销恢复 `ComposeTest`、重做再变 `CComposeTes`；原样保存不记命令、撤销变灰；「卡片代码」选择器待回归。
- 复制组：`ClipboardLinks` 收集逻辑有 `ClipboardLinksTest`（内部连线一次、外部连线忽略、同卡内下标映射）；带连线的选中组复制/粘贴尚未真机验证。
- 截图导出：更多菜单「导出截图」后系统分享面板正常弹出；关闭分享后相机恢复到导出前位置/缩放（整画布适配生效）；未检查分享出的 PNG 具体内容。
- 字符串内联：文本拼接卡值 A → 内联输入 B（光标在 A 前，得到 BA）→ IME Done 提交 → 撤销恢复 A；
- 点空白提交：值 A → 内联输入 C → 点手动执行卡标题 → 字段收起、值变 CA → 撤销恢复 A。
- uiautomator 检查：卡片节点 `卡片：延时/手动执行`，槽点独立节点 `输入针脚 时长(ms)，(300~300)，未连接`、`输出针脚 执行，已连接`；画布网格/连线不再暴露巨型空节点。

尚未验证 / 需继续回归：

- 文本/数字/下拉/颜色/应用/坐标/区域/触摸/图片各 Dialog 与 Picker；
- 双指缩放、双击缩放/适配（方案 §5.6，未实现）；
- 边缘自动滚动已实现（方向系数有单测），但 adb 注入的"长按后拖到边缘并保持"会被系统/手势识别成卡片菜单，需人工手势回归；
- 多卡完全重叠时连线会被卡片挡住（绘制层在卡片之下），需要布局时留出间距；
- 动态针脚标题/「≡」长按拖动、让位预览与单条撤销命令的真机手势、成组行拖动、动态执行针脚删除、多行字符串内联、连线 32dp 命中/目标过滤/线头吸附的真机回归、搜索选项 UI 点按、卡片代码选择器、带连线组的复制/粘贴与撤销；
- 100/300 卡性能、首帧、内存、TalkBack 实际播报/自定义动作、字体缩放、IME（阶段 1–3 指标）；
- 搜索选项/分组/高亮全部结果（阶段 4）、截图导出、任务代码入口（阶段 4）。

## 5. 后续建议

1. 给新增卡片做级联偏移，避免多次加卡完全重叠（当前 `addActionAtViewportCenter` 已按估算尺寸居中，但连续添加仍会重叠）；重叠时连线会被卡片遮挡。
2. 动态针脚把「手柄长按拖动」扩展为方案要求的整行长按拖动，并补成组行/自动滚动；真机拖动需要稳定的长按+移动注入方式。
3. 阶段 4 剩余：全部卡片类专用布局、带连线组复制/粘贴真机、`onExecute` 当前卡高亮、截图 PNG 校验、IME/缩放矩阵、TalkBack 实际播报、30 卡稳定性、release R8/APK 预算。

## 6. 阶段完成度

| 阶段 | 状态 | 已落地 | 主要缺口 |
|---|---|---|---|
| 阶段 0–2 | 完成 | 新签名、Compose 依赖/入口、相机、网格/连线/卡片/覆盖层、点选/框选/多选拖、加删卡、复制粘贴、撤销重做、值编辑、搜索/高亮/定位、semantics | 无（回归项见 §4） |
| 阶段 3 | 大部分 | 搜索、数字/单行字符串/下拉内联、点空白提交、卡片/针脚语义、动态针脚增删/标题区域长按拖动/让位预览/单条撤销（未真机）、连线 32dp 命中/目标过滤/线头吸附、动态针脚换位单测 | 成组行、IME/字体缩放矩阵、TalkBack 实际播报、动态执行针脚删除回归 |
| 阶段 4 | 部分 | 全部卡片走通用渲染、动态针脚增删/长按拖动、搜索选项/分组/复制组内部连线、整画布截图、手动卡运行态/「运行中」、顶栏首版、设置开关、任务代码/卡片代码入口与可撤销 apply、文档 | 卡片类专用布局、长按拖动真机、组复制真机、`onExecute` 卡高亮、截图 PNG 校验、release 开关验证、30 卡稳定性 |

> 结论：阶段 3 未全部完成、阶段 4 未全量对齐；当前是可用的实验画布，不能按「阶段 4 完成」验收。
