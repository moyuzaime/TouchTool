# Compose 蓝图画布方案

> 对象：`BlueprintView` 蓝图编辑器画布（`CardLayoutView` + `ActionCard` + `PinView`）。
> 前提：Android 原生、Java 21 / ViewBinding / Material3 的现有栈不变；经典页保留；不引入跨端或游戏引擎。
> 目标：用 Jetpack Compose 重建画布，解决现有 View 架构的测量、离屏裁剪、连线绘制与 UI 迭代问题，同时保住中文文本、输入法、无障碍和值控件体验。
> 状态：方案，未实施；实施从阶段 0 开始。

**怎么读**：做判断看 §0、§6、§11；准备动手看 §3.1、§3.2、§4、§5、§6.1；做评审看 §2、§9、§10。全文「阶段 N」即 Phase N；「经典页」指现有 `BlueprintView` 页面，「Compose 页」指新增的 `ComposeBlueprintView`。

## 目录

- [0. 结论](#0-结论)
- [1. 现状与约束](#1-现状与约束)
- [2. 目标与非目标](#2-目标与非目标)
- [3. 总体架构](#3-总体架构)
- [4. 工程改造](#4-工程改造)
- [5. 模块设计](#5-模块设计)
- [6. 分阶段实施](#6-分阶段实施)
- [7. 测试](#7-测试)
- [8. 性能预算](#8-性能预算)
- [9. 风险与应对](#9-风险与应对)
- [10. 验收标准（DoD）](#10-验收标准dod)
- [11. 时间线](#11-时间线)
- [12. 第一周行动清单](#12-第一周行动清单)
- [附录 A：文件清单](#附录-a文件清单)
- [附录 B：参考](#附录-b参考)

---

## 0. 结论

**判断：适合用，但不能开箱即用。** Compose 适合作为这个编辑器的长期 UI 底座，不过它不是「开箱即用的节点画布引擎」：节点模型、命中测试、裁剪、撤销仍要自己搭；Compose 提供的是声明式 UI、文本/输入法/无障碍基础设施和 `Canvas` 绘图 API。

**路线：并行新建，分阶段推进，随时可回退。** 新增页面 `ComposeBlueprintView`，与经典页并存，按阶段逐步替换能力，不一次性替换经典页。

**红线：卡片必须是 composable，只有网格、连线、框选虚框用 `Canvas`。** 把卡片也画进一个 `Canvas`，会让中文文本、输入法、TalkBack 全部退化——那不是升级，是拿 View 架构换一个更差的版本。该红线在 §5.8 有对应的验收方式。

**成本：** 1 人约 12–20 周（含缓冲 4–5 个月）；只做常用卡 + 基本编辑约 2 个月。阶段拆解见 §6，按周累计见 §11。

**决策门：** 阶段 1 只读壳若在 300 卡性能、文本清晰度、APK 增量三项上不达标就停，回经典页做 P0 优化，不继续投入。

---

## 1. 现状与约束

现有画布的构成决定了改造边界：哪些能复用、哪些必须重写、代价落在哪里。

| 项 | 现状 |
|---|---|
| 画布 | [CardLayoutView.java](../app/src/main/java/top/bogey/touch_tool/ui/blueprint/CardLayoutView.java) 约 3000 行 `ViewGroup` + `ActionCard` 子 View；连线/网格在 `dispatchDraw` 自绘；`CardLoader` 已做虚拟化 |
| 卡片 | [ActionCard.java](../app/src/main/java/top/bogey/touch_tool/ui/blueprint/card/ActionCard.java) 基类 + 约 10 个具体卡；233 个 `ActionType` 复用通用卡 |
| 针脚 | [PinView.java](../app/src/main/java/top/bogey/touch_tool/ui/blueprint/pin/PinView.java) + 16 个具体 `PinWidget`（另有基类）；`PinInfo` 按构造函数反射创建控件 |
| 交互 | 单指平移、双指缩放、拖卡、拖针脚连线、长按菜单、框选、撤销/重做、搜索、分组、任务截图导出 |
| 平台 | minSdk 24、target 37、arm64；Java 21；AGP 9.4.1；debug APK 33.8MB |
| 已有实验 | 分支 `blueprint-canvas-perf` 的单 View 全 Canvas 页（8 个提交，未合入 `test`）；值编辑只覆盖字符串/数字/布尔，复杂编辑回经典页 |
| 已有结论 | [蓝图编辑器深度解析](<reports/点击助手M_261204_1522_蓝图编辑器深度解析.md>)：不换渲染架构，移植针对性优化 |

### 1.1 现有痛点

六条里，第 1–3 条正是本方案要解决的问题，第 4–5 条是迁移必须付的代价，第 6 条决定了迁移面的大小。

- **测量**：卡片是 View 树，`measure/layout` 随卡数上升；`CardLoader` 虚拟化缓解了全量测量，但 `ActionCard.onMeasure` 仍有 O(N²) 风险。
- **离屏裁剪**：靠 `alpha=0` + `elevation=0` + `draw()` 短路，RenderNode 录空显示列表；回视口必须主动 `invalidate()` 重录，曾出现「透明卡」。
- **连线**：按两端卡片是否可见裁剪，跨屏连线会消失；Path/Shader 只在相机临时态缓存，其它状态每帧分配。
- **值控件**：16 个具体值控件依赖 Android View 和反射构造；Compose 迁移必须换注册机制，不能直接复用 `PinWidget`。
- **工具链**：没有 Kotlin/Compose 工具链；引入成本真实存在。
- **迁移面**：可控——233 个动作类型只有约 10 个卡片类；真正要重写的是卡片壳、针脚行、5–6 个内联值控件和画布层。

---

## 2. 目标与非目标

### 2.1 目标

- **画布**：平移/缩放/选中/框选/拖卡/拖针脚连线/长按菜单/撤销重做/搜索/复制粘贴/任务截图导出。
- **卡片**：标题、描述、四向针脚、展开三态、锁定、动态针脚增删与排序。
- **值编辑**：字符串、数字、布尔、下拉用原生 Compose；颜色、图片、应用、区域、坐标、触摸、节点、变量等复用现有 Android Dialog/Picker。
- **体验不退化**：中文文本、中文输入法、TalkBack、字体缩放 2.0x。
- **性能**：100 卡 ≥55fps、300 卡 ≥45fps（中端机），首帧 ≤300ms，画布页内存 ≤250MB，APK 增量 ≤4MB。口径与 §8 一致。
- **可回退**：经典页不动，开关可切回；新页面可独立下线。

### 2.2 非目标

- 不改 `Task/Action/Pin` 数据模型、Gson/MMKV 存档格式、任务代码、运行逻辑、无障碍服务、悬浮窗、HTTP/MCP。
- 不改经典 `BlueprintView`/`CardLayoutView`/`ActionCard`/`PinView` 的行为；新页面复制或复用它们的逻辑，但不改共享基类。
- 不做跨端/Web/桌面；不引入 Flutter、React Flow、Godot、Unity 等。
- 不在本方案内改卡片业务语义（值编辑提交时机等差异需在阶段 3 验收中逐条确认）。

---

## 3. 总体架构

页面、图层与数据流的骨架如下：四个图层各管一件事——画背景、画连线、摆卡片、叠临时状态；顶栏与缩放控件浮在最上层。

```
ComposeBlueprintView (Fragment, Kotlin)
└─ ComposeView
   └─ BlueprintTheme
      └─ BlueprintScreen(state, controller)
         └─ Box(root pointerInput)
            ├─ GridLayer        (Canvas：网格)
            ├─ LinkLayer        (Canvas：连线/预览，内容坐标)
            ├─ CardLayer        (只组合视口内卡片)
            │  └─ BlueprintCard
            │     ├─ CardHeader
            │     └─ PinRow（四向）→ PinEditor（16 类）
            ├─ OverlayLayer     (选中虚线框/框选/连接高亮)
            └─ TopBar / ZoomBar / SteeringWheel
```

### 3.1 数据流

```
Task（可变）  ←→  BlueprintController  ←→  BlueprintUiState（Snapshot State）  →  Compose
   ↑                    │
TaskSaver/VariableSaver └─ 每次写操作：记录撤销 → bump revision → 必要时 task.save()
```

三条规则支撑这张图：

- **写操作唯一入口**：`BlueprintController` 是所有写操作的唯一入口——改模型、记录撤销、bump revision、按需 `task.save()`。
- **外部变化走监听**：任务代码 apply、变量同步、运行态通过 `TaskSaveListener`/`VariableSaveListener`/事件总线 bump revision。
- **中间态不进模型**：拖动、连线预览、值编辑等中间态放 `BlueprintUiState`，结束时才写模型并记撤销。

### 3.2 关键决策

下表是本方案的取舍记录；若评审要推翻某一条，请连带看 §9 里对应的风险行。

| 决策 | 选择 | 理由 |
|---|---|---|
| 新页面 vs 改现有 Fragment | 新 `ComposeBlueprintView` | `BlueprintView` 1268 行、耦合点多；新页面风险最低、可 A/B、可回滚 |
| 卡片/连线渲染 | 卡片 composable；连线 `Canvas` | 保文本/输入法/无障碍；连线用 Canvas 性能更好 |
| 卡片虚拟化 | 自己算可见集合，`Box` 内只组合可见卡 | 比 `LazyLayout` 简单，2D 摆放完全可控；300 卡通常只组合约 20 张 |
| 连线坐标 | 内容坐标建 Path，绘制时套相机变换 | Path 可跨平移/缩放复用；线宽随缩放，与现状一致 |
| 状态观察 | 粗粒度 `revision` 起步，性能不够再细化 | 先跑通；避免一开始做完整 shadow model |
| 撤销 | 新 `ComposeUndoManager`，命令持 ID + 值快照 | 不依赖 View；复制而非改共享基类，符合 AGENTS.md |
| 值编辑 | 先 Dialog，后内联 | 隔离输入法/缩放风险；阶段 3 再上 `BasicTextField` |
| 顶栏 | 先最小 Compose 顶栏；阶段 4 补全 | 避免一开始复制 1268 行顶栏逻辑 |
| 第三方节点库 | 不引入 | Android 原生没有成熟节点画布库；Web/KMP 0.x 库成熟度、许可、性能都未验证 |

---

## 4. 工程改造

这一节只解决一件事：让工程能同时承载 Kotlin/Compose 与现有 Java/ViewBinding，且不改变经典页的既有行为。

### 4.1 Gradle / 版本目录

`gradle/libs.versions.toml` 增加（版本按 AGP 9.4.1 的兼容矩阵核对，下列为示例）：

```toml
[versions]
kotlin = "2.2.20"
composeBom = "2026.11.00"
activityCompose = "1.11.0"
lifecycleViewmodelCompose = "2.9.4"

[libraries]
compose-bom = { group = "androidx.compose", name = "compose-bom", version.ref = "composeBom" }
compose-ui = { group = "androidx.compose.ui", name = "ui" }
compose-foundation = { group = "androidx.compose.foundation", name = "foundation" }
compose-material3 = { group = "androidx.compose.material3", name = "material3" }
compose-ui-tooling = { group = "androidx.compose.ui", name = "ui-tooling" }
compose-ui-tooling-preview = { group = "androidx.compose.ui", name = "ui-tooling-preview" }
compose-ui-viewbinding = { group = "androidx.compose.ui", name = "ui-viewbinding" }
compose-ui-test-junit4 = { group = "androidx.compose.ui", name = "ui-test-junit4" }
compose-ui-test-manifest = { group = "androidx.compose.ui", name = "ui-test-manifest" }
activity-compose = { group = "androidx.activity", name = "activity-compose", version.ref = "activityCompose" }
lifecycle-viewmodel-compose = { group = "androidx.lifecycle", name = "lifecycle-viewmodel-compose", version.ref = "lifecycleViewmodelCompose" }

[plugins]
kotlin-android = { id = "org.jetbrains.kotlin.android", version.ref = "kotlin" }
kotlin-compose = { id = "org.jetbrains.kotlin.plugin.compose", version.ref = "kotlin" }
```

根 `build.gradle.kts` 加插件（`apply false`）；`app/build.gradle.kts` 应用 `kotlin-android`、`kotlin-compose`，并加：

```kotlin
android {
    buildFeatures { compose = true } // 与现有 viewBinding 并存
}

kotlin { jvmToolchain(21) }

dependencies {
    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    // 阶段 1 可选：implementation(libs.compose.ui.viewbinding)

    debugImplementation(libs.compose.ui.tooling)
    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
```

> AGP 9.4 可能启用 built-in Kotlin；若与 `org.jetbrains.kotlin.android` 冲突，按 AGP 官方方式二选一，不要重复应用。Compose BOM 2026.11 对应 Compose 1.13（[2026 年 11 月稳定版](https://developer.android.com/blog/posts/jetpack-compose-november-2026-release)）。

### 4.2 新增目录

新代码全部落在 `blueprint/compose/` 下，经典页的目录不动：

```
app/src/main/java/top/bogey/touch_tool/ui/blueprint/compose/
  ComposeBlueprintView.kt        Fragment + ComposeView
  BlueprintViewModel.kt          Task 加载/生命周期/监听注册
  BlueprintUiState.kt            camera/selection/revision/drag/linkPreview...
  BlueprintController.kt         所有写操作 + 撤销 + save
  BlueprintScreen.kt             根布局 + 图层
  theme/BlueprintTheme.kt        颜色/字体/形状映射
  canvas/GridLayer.kt
  canvas/LinkLayer.kt
  canvas/OverlayLayer.kt
  canvas/CameraState.kt
  card/BlueprintCard.kt
  card/PinRow.kt
  card/PinEditorRegistry.kt
  card/editors/*.kt
  gesture/BlueprintGestures.kt
  gesture/CanvasHitTester.kt
  gesture/GestureState.kt
  undo/ComposeUndoManager.kt
  undo/commands/*.kt
  search/SearchController.kt
  capture/BlueprintCapture.kt
  util/CardGeometry.kt
  util/Geometry.kt
```

### 4.3 入口、导航、开关

`app/src/main/res/navigation/nav_main.xml` 新增：

```xml
<fragment
    android:id="@+id/composeBlueprint"
    android:name="top.bogey.touch_tool.ui.blueprint.compose.ComposeBlueprintView">
    <argument android:name="taskId" app:argType="string" />
</fragment>
```

并在 `blueprint` destination 下加 `action_blueprint_to_compose`，在 `composeBlueprint` 下加 `action_compose_to_blueprint`（返回经典页）。

`popup_blueprint_menu.xml` 加一行 `rowComposeCanvas`；`BlueprintView.showTaskMenu()` 中：

- **阶段 0–3**：`BuildConfig.DEBUG` 才显示；点击带 `taskId` 导航到 Compose 页。
- **阶段 4**：加 `SettingKeys.COMPOSE_BLUEPRINT`（Boolean，默认 false）与 `SettingSaver` 字段；`view_setting.xml` 与 `layout-land/view_setting.xml` 同步；`SettingGuardTest` 通过。
- **回退通道**：Compose 页顶栏「更多 → 经典编辑器」回到 `BlueprintView`，便于 A/B 和回退。

---

## 5. 模块设计

按「底座 → 主体 → 交互 → 收口」排列：状态与相机是底座，卡片与值控件是主体，连线与手势是交互，文本/无障碍/撤销与外围功能收尾。

### 5.1 状态与控制器

```kotlin
@Stable
class BlueprintUiState {
    var taskId by mutableStateOf<String?>(null)
    var title by mutableStateOf("")
    var camera by mutableStateOf(CameraState())
    var selection by mutableStateOf<Set<String>>(emptySet())
    var revision by mutableIntStateOf(0)
    var drag by mutableStateOf<DragSession?>(null)
    var linkPreview by mutableStateOf<LinkPreview?>(null)
    var editingPinId by mutableStateOf<String?>(null)
    var search by mutableStateOf(SearchState())
    var showEditTools by mutableStateOf(false)
    val cardSizes = mutableStateMapOf<String, IntSize>()
    val pinSlots = mutableStateMapOf<String, RectF>()   // pinId -> 内容坐标
    val running = mutableStateMapOf<String, Boolean>()
}
```

- **`BlueprintViewModel`**：持有 `Task`、`state`、`controller`、`undo`；用 `ViewModelProvider` 获取，避免额外引 `fragment-ktx`。
- **`BlueprintController`**：实现 `TaskSaveListener`/`VariableSaveListener`；`onCreate/onUpdate/onRemove` 统一 `state.revision++`。
- **写入口清单**：全部集中在 Controller——`addAction/removeActions/moveActions/connect/disconnect/reorderPins/setPinValue/setExpand/setLocked/setDescription/applyTaskCode`。
- **`bump(save: Boolean)`**：`revision++`，需要落盘时 `task.save()`；不要在拖动每帧 `save()`。
- **观察策略**：阶段 1–2 用粗粒度 `revision`；卡片读 `revision`，可见卡（约 20 张）重组可接受。阶段 3 若 profiler 显示重组成本高，再引入 `CardUiState`/per-card revision；不要一开始做完整 shadow model。
- **进程重建**：`BlueprintViewModel` 保存 `taskId`，重建后重新 `TaskSaver.loadAsync`；相机/选择不持久化（与经典页一致）。

### 5.2 相机、视口、卡片窗口化

- **相机**：复用 [BlueprintCamera.java](../app/src/main/java/top/bogey/touch_tool/ui/blueprint/BlueprintCamera.java)（纯数学、已有单测）做缩放夹取与锚点偏移；状态为 `CameraState(offset: Offset, scale: Float)`。
- **内容容器**：整层套相机变换，变换原点取左上角：

```kotlin
Box(
    Modifier.graphicsLayer {
        translationX = state.camera.offset.x
        translationY = state.camera.offset.y
        scaleX = state.camera.scale
        scaleY = state.camera.scale
        transformOrigin = TransformOrigin(0f, 0f)
    }
) {
    visibleCards.forEach { action -> key(action.id) { BlueprintCard(...) } }
}
```

- **窗口化**：`derivedStateOf` 依赖 `camera`、`revision`、`cardSizes`，计算内容坐标视口，取与视口相交的 action；只组合这些卡。
- **尺寸来源**：`cardSizes` 由 `Modifier.onSizeChanged` 更新；未测量过的卡用 `CardGeometry.estimate` 估算，避免首次加载漏卡。
- **`CardGeometry`**（纯逻辑、可单测）负责三件事：
  - 估卡宽/卡高（标题、描述、展开针脚数）；
  - 算针脚槽中心/矩形（四向、行高 36dp、展开状态）；
  - 供连线、命中测试、裁剪使用；已测量的 `pinSlots` 优先。
- **收益**：离屏卡片即使未组合，也能算出连线端点，修掉「跨屏连线消失」的问题。
- **层级**：普通卡按 action 顺序；`ShowTextActionCard` 置底；选中卡 `zIndex` 提升。

### 5.3 卡片与针脚

`BlueprintCard` 的约束：

- **尺寸**：`Card` + 自定义 `Modifier.layout`——先按内容测量，再把宽度向上取整到网格；`widthIn(min = 144.dp, max = 720.dp)`；高度自适应。
- **标题/描述**：`Text`，`maxLines` + `Ellipsis`；搜索高亮用 `AnnotatedString`。
- **四向针脚**：`PinLayout`（自定义 `Layout`）分 top/bottom/left/right 四区；行高 36dp、槽 18dp。
- **`PinRow`**：槽点 + 标题 + 值控件 + 动态删除/拖动柄；不可连线针脚不画槽。
- **动态针脚**：`Column`，不用 `LazyColumn`（避免嵌套滚动抢拖针脚手势）；长按拖动排序，结束时 `action.getPins()` 回写（AGENTS.md 硬约束）。
- **槽位置**：`Modifier.onGloballyPositioned` 写入 `state.pinSlots`；写入前判等，避免布局循环。
- **特殊卡**：`ShowTextActionCard` 置底、`InputConfigActionFloatCard` 浮层、`CustomActionCard` 自定义内容——放阶段 4；可先用 `AndroidView` 包旧自定义 View 过渡。

### 5.4 值控件

**注册表**：不再走 `PinInfo.getWidget()` 反射（View 专用），改 Compose 分派：

```kotlin
@Composable
fun PinEditor(pin: Pin, task: Task, enabled: Boolean, onChanged: () -> Unit) {
    when (val v = pin.getValue()) {
        is PinString -> StringEditor(...)
        is PinNumber<*> -> NumberEditor(...)
        is PinBoolean -> BooleanEditor(...)
        is PinSingleSelect -> SelectEditor(...)
        is PinColor -> ColorRow(...)          // 点击弹 ColorPickerPreview
        is PinApplication -> AppRow(...)      // 点击弹 SelectAppDialog
        is PinImage -> ImageRow(...)          // ImagePicker
        is PinTouchPath -> TouchRow(...)      // TouchPickerPreview + TouchPathView 对话框
        else -> ComplexRow(...)               // 节点/列表/变量/区域等，弹现有 Dialog
    }
}
```

**原生 Compose 控件**（自己渲染、自己提交）：

| 现有 | Compose 方案 | 阶段 |
|---|---|---|
| `PinWidgetString` / `Number` | `BasicTextField`，本地 state，失焦/完成提交 | 阶段 3 |
| `PinWidgetBoolean` | `Switch`，即时提交 | 阶段 2 |
| `PinWidgetSelect` | `ExposedDropdownMenuBox`，即时提交 | 阶段 2 |
| `PinWidgetExecute` / `Add` | `TextButton` / 行 | 阶段 2 |
| 日期/时间/周期 | 复用 `MaterialDatePicker`/`MaterialTimePicker`，注意 UTC 零点换算与现有实现一致 | 阶段 3 |

**只出摘要行、点击弹现有对话框**（阶段 2）：`PinWidgetColor` / `Image` / `App` / `Apps` / `Area` / `Point` / `Touch` / `NodeFilterList` / `List` / `Variable`——Compose 只画摘要行或按钮，点击弹现有 Dialog/Picker。

- 现有 Picker 已验证只依赖 `Context` + 数据 + 回调（`SelectAppDialog`、`ColorPickerPreview`、`TouchPickerPreview`），不需要 `PinView`，可直接复用。
- `PinWidget` 旧类保留给经典页；不改 `PinInfo`/反射链。

**编辑会话与撤销**

- **成对标记**：`beginValueEdit(pin)` 在焦点获得/对话框打开时调用，`commitValueEdit(pin)` 在失焦/完成/确定时调用；同一时间只允许一个活动编辑。
- **数字**：本地字符串 state；输入中只显示错误，提交时 `PinObject.cast`；非法保持旧值（可保留现有「非法 reset」语义，但建议改成「不写」，并在验收中说明差异）。
- **字符串**：提交时写回；不要每 keystroke 写模型 + 全画布 bump。
- **布尔/选择**：一步式提交，立即记命令。
- **联动**：`notifyValueUpdated(task)` 后 bump；需要联动的卡（如动态针脚宽度变化）在提交时刷新。

### 5.5 连线

`LinkLayer` 的绘制要求：

- **数据来源**：从 `Pin.getLinks()` 收集连线，按 `sourcePinId + targetPinId` 去重。
- **坐标与缓存**：端点用 `CardGeometry`/`pinSlots` 算内容坐标；Path 在**内容坐标**构建并缓存，绘制时套相机变换。
- **`Modifier.drawWithCache`**：
  - `Path` 缓存 key = 两个 pinId + 几何代际，端点没变不重建；
  - `Brush.linearGradient` 按两端颜色缓存；
  - 选中虚线用 `PathEffect.dashPathEffect`；
  - 线宽/端点圆点按内容单位，随缩放（与现状一致）。
- **裁剪**：按连线包围盒裁剪，不按两端卡片是否可见——修现有跨屏连线消失。
- **绘制顺序**：未选中一遍、选中一遍；连接高亮覆盖在上。
- **预览线**：指针内容坐标 → 源槽，虚线；目标槽吸附高亮。
- **命中测试**（可选）：点击时用 `PathMeasure` 采样距离，不做每帧。
- **复用**：[CardLayoutHelper.java](../app/src/main/java/top/bogey/touch_tool/ui/blueprint/CardLayoutHelper.java) 的几何；`android.graphics.Path` 用 `asComposePath()` 或重写为 Compose `Path`。

### 5.6 手势与命中

**状态机**：`IDLE / PAN / DRAG_CARDS / DRAG_LINK / MARQUEE / LONG_PRESS`。

- **事件分流**：根 `pointerInput` 用 `awaitEachGesture`；`awaitFirstDown(requireUnconsumed = true)` 在 Main pass，子控件（按钮/输入框）先消费，根只处理未消费事件。
- **命中链路**：屏幕坐标 → 内容坐标（逆相机）→ 卡片矩形 → 针脚槽 → 手柄/按钮 → 空白。
- **手势映射**：单指空白平移；双指缩放（`calculateZoom`/`calculateCentroid`，`BlueprintCamera.anchoredOffset`）；卡片体拖动（多选一起动）；针脚槽拖连线；长按卡片弹菜单；长按空白框选；双击缩放/适配。
- **边缘自动滚动**：拖动中用 `withFrameNanos` 循环，指针靠近边缘时改相机；`DRAG_LINK` 时重算目标。
- **提交时机**：拖动只更新 `state.drag`（pending 偏移），**结束才写 `action.pos`** 并记撤销；连线端点读 pending 偏移，跟手。
- **与子控件冲突**：文本字段/按钮消费；动态针脚用 `Column`；根手势不无条件消费。
- **测试**：复用 `BlueprintCamera` 单测；新增 `CanvasHitTester` 纯逻辑单测。

```kotlin
suspend fun PointerInputScope.blueprintGestures(
    state: BlueprintUiState,
    controller: BlueprintController,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = true)
        val hit = state.hitTester.hit(toContent(down.position))
        // 按 hit 进入 PAN / DRAG_CARDS / DRAG_LINK / MARQUEE
        // 循环 awaitPointerEvent；calculatePan/calculateZoom；consume()
    }
}
```

### 5.7 中文文本与输入法

- **只读文本**：`Text`/`AnnotatedString`；`SelectionContainer` 包可复制描述；`TextMeasurer` 缓存画布内文本。
- **内联编辑**：`BasicTextField` + `TextFieldState`；`KeyboardOptions`/`KeyboardActions`；`imePadding` + `BringIntoViewRequester`（experimental）或相机偏移。
- **分阶段隔离风险**：阶段 2 先全部用 Dialog 编辑（和现有 Canvas 分支一致），把输入法/缩放风险隔离；阶段 3 再对字符串/数字/布尔/下拉做内联。
- **中文组合输入**：不要在 `onValueChange` 里重建 `TextFieldValue`；不要在组合阶段格式化；用 `InputTransformation` 过滤。
- **缩放画布内光标/手柄/候选窗**：0.2x/1x/2x 真机验证；不行就永久 Dialog。
- **测试矩阵**：Gboard/搜狗拼音、候选提交、删除、粘贴、选中、字体缩放、键盘弹出/收起、硬件键盘 Enter/Tab/Esc。

### 5.8 无障碍

| 对象 | semantics |
|---|---|
| 卡片 | `mergeDescendants = true`；`contentDescription = "卡片：标题"`；`customActions`：展开/锁定/复制/删除/运行 |
| 针脚 | 独立节点；`contentDescription = "输入针脚 名称，当前 值，已连接/未连接"`；`customActions`：编辑/连接/断开 |
| 值控件 | 文本字段/开关自带语义；不要被卡片 merge 吞掉 |
| 画布背景 | `clearAndSetSemantics {}`，避免一个巨大空节点 |
| 连线 | 不做独立节点；动作挂在针脚上 |
| 焦点顺序 | `traversalIndex` 按卡片 y→x；卡片 `isTraversalGroup = true`；选中卡优先 |
| 状态播报 | 搜索结果数、运行状态用 `liveRegion` |

```kotlin
Modifier.semantics(mergeDescendants = true) {
    contentDescription = "卡片：${action.title}"
    customActions = listOf(
        CustomAccessibilityAction("展开针脚") { controller.toggleExpand(action); true },
        CustomAccessibilityAction("锁定") { controller.toggleLock(action); true },
    )
}
```

- **验收**：TalkBack、Switch Access、字体缩放 2.0x、键盘；Espresso `AccessibilityChecks` 做部分自动检查。
- **红线复述**：单 Canvas 画卡 = 一个无障碍节点，不可接受；这正是 §0 的架构红线。

### 5.9 撤销/重做

`ComposeUndoManager` 的生命周期与命令形态：

- **栈规则**：栈上限 50；`record` 清 redo；`isApplying` 抑制重复记录；`clear` 在切任务/退出/任务代码 apply 后调用。
- **命令只存 ID + 值快照**，不存 View：
  - `AddActions` / `RemoveActions`（含连线快照）
  - `MoveActions`（before/after 坐标）
  - `LinkChange`（两端 links 快照，先 `clearLinks` 再 `mutualAddLink`）
  - `PinReorder`（before/after pin id 列表）
  - `PinValue`（before/after `PinBase` 拷贝，连续编辑合并）
  - `Property`（expand/lock/description）
  - `TaskCode`（before/after 文本，apply 时清空历史）
  - `Composite`
- **提交点**：值编辑在 focus 获得 `beginValueEdit`，失焦/完成 `commitValueEdit`；对话框 OK 时提交。
- **拖动**：开始记 before 坐标，结束记命令；没移动不记。
- **收尾**：撤销/重做后统一 `bump + task.save()`；失效连线/几何缓存。
- **测试**：JVM 单测命令行为；Compose UI 测手势撤销。

### 5.10 搜索、选择、复制粘贴

- **搜索**：索引 `title/description/pin 值`；结果列表（卡 + 针脚）；`AnnotatedString` 高亮；点击结果选中并相机动画居中；上一/下一；结果数角标。
- **选择**：`Set<String>`；单击选中；空白框选；选中虚线框 overlay；多选拖动。
- **复制/粘贴**：复制选中 action 的深拷贝（`newCopy`）；粘贴到视口中心；复制组之间连线重建；撤销命令。阶段 4 支持命名分组。
- **顶栏节奏**：阶段 0–2 最小（返回/标题/撤销/重做/运行/加卡/更多）；阶段 3 搜索；阶段 4 辅助工具、自适应四档、溢出。

### 5.11 截图导出

现有 `drawCaptureBand` 逐带绘制；Compose 采用同样思路：

- 计算内容包围盒；按 2048px 高分带。
- 每带设置 `state.captureRect`，强制 CardLayer 组合该带内所有卡。
- `rememberGraphicsLayer()` + `graphicsLayer.record { drawContent() }` + `toImageBitmap()`（suspend）。
- 绘制到输出 Bitmap，`PngStreamWriter` 落盘。

**验收**：100 卡任务截图与经典页布局一致（阈值内）；内存峰值 < 200MB；无 OOM。

**兜底**：若 `GraphicsLayer` 方案不稳，保留「隐藏 View 渲染器」作为导出兜底（阶段 4 决定）。

### 5.12 主题

- **映射**：`BlueprintTheme` 从现有主题属性（`colorSurfaceVariant`、`colorSecondaryContainer`、`canvasControl` 等）映射 `ColorScheme`/`Typography`/`Shapes`。
- **画面元素**：卡片底色/选中色/描边/阴影/圆角；网格三档颜色；连线渐变。
- **取色**：动态取色（API 31+）与 `ThemeScheduler` 壁纸色对齐；先读现有 attr，不引入第二套色板。
- **验证**：截图对比 3 类卡片 + 选中 + 连线，经典页 vs Compose 页。

---

## 6. 分阶段实施

| 阶段 | 交付 | 关键任务 | 验收 | 估时 |
|---|---|---|---|---|
| **0 工具链** | 空 Compose 画布 + 入口 | Gradle/Kotlin/Compose；`ComposeBlueprintView`；nav/menu；主题壳；空网格 + 平移缩放 | 构建/单测通过；真机可开可返回；记录 APK/启动基线 | 1–2 天 |
| **1 只读壳** | 任务可看、可平移缩放、可选中 | Controller/UiState；加载任务；`AndroidView` 复用 `ActionCard` 只读；窗口化；LinkLayer；相机；手势 | 100 卡 ≥55fps、300 卡 ≥45fps；首帧 ≤300ms；内存 ≤250MB；文本清晰；无崩溃 | 1–2 周 |
| **2 常用卡** | 可编辑（Dialog 值编辑） | Compose 卡壳 + PinRow（Normal/ShowText/Custom）；拖卡/多选/框选；拖针脚连线；加/删/复制；撤销/重做；保存 | 3 类卡功能对齐；撤销/重做通过；无数据丢失；100 卡不低于现状 | 3–4 周 |
| **3 编辑/IME/无障碍** | 内联编辑 + 可访问 | 字符串/数字/布尔/下拉内联；IME insets/缩放验证；semantics；TalkBack；动态针脚排序；搜索 | 中文 IME 全流程；TalkBack 清单；字体缩放 2.0x；300 卡达标 | 3–4 周 |
| **4 全量对齐** | 功能完整 + 开关 | 全部卡片类；动态针脚完整；搜索选项/分组/复制组；截图导出；运行态；顶栏自适应；设置开关；文档 | 功能清单全过；截图对比；APK ≤+4MB；崩溃率 0 | 4–6 周 |
| **5 切换/清理** | 默认 Compose | 灰度/开关默认开；监控；保留一版回退；删旧代码 | 线上稳定；回退可用 | 1–2 周 |

**总计 12–20 周（1 人）；含缓冲 4–5 个月。** 按阶段表累加约 16.5 周，落在该区间内（见 §11）。只做常用卡 + 基本编辑约 2 个月；全量边角（自定义卡、导出、搜索分组）会更久。

### 6.1 阶段 1 的技术验证点（最关键）

1. **`AndroidView` 的测量**：`AndroidView` 包 `ActionCard` 在 Compose 里的测量——`ActionCard.onMeasure` 用 `UNSPECIFIED`，Compose 约束可能不同；必要时 `wrapContentSize(unbounded = true)` 或自定义 `MeasurePolicy`。
2. **缩放文本清晰度**：卡片层 `graphicsLayer` 缩放在 2x 下与经典页对比；不一致就接受，或改按 scale 重排字体（成本高）。
3. **规模指标**：300 卡只读的帧率/首帧/内存；不达标就停，回经典页做 P0 优化。
4. **跨屏连线**：是否连续（用 `CardGeometry` 估端点）。

### 6.2 阶段 2 的编辑边界

- 值编辑全部走 Dialog（复用现有 Picker），**不做内联文本**；这样阶段 2 不碰输入法。
- 撤销/重做必须与经典页语义一致：50 步、切任务清空、任务代码 apply 清空。
- 动态针脚先只读；排序放阶段 3。

### 6.3 阶段 3 的 IME 边界

- 只对字符串/数字/布尔/下拉做内联；颜色/图片/应用/节点/触摸继续 Dialog。
- 数字输入语义与现有 `PinWidgetNumber` 对齐或明确改进；在验收里写清楚。
- 0.2x/2x 缩放内联不过，就退回 Dialog（永久）。

---

## 7. 测试

| 层级 | 内容 | 命令 |
|---|---|---|
| JVM 单测 | `BlueprintCamera`（已有）、`CardGeometry`、`CanvasHitTester`、`ComposeUndoManager`、`LinkPathCache`、数字解析 | `gradlew.bat :app:testDebugUnitTest` |
| Compose UI（androidTest） | 平移/缩放、拖卡、拖针脚、框选、撤销/重做、搜索、值编辑、语义断言 | `gradlew.bat :app:connectedDebugAndroidTest` |
| Robolectric | 简单组合/主题冒烟；卡片渲染 | 单测内 |
| 截图 | Roborazzi/Paparazzi：3 类卡 × 选中/展开/暗色 | 单测/CI |
| 性能 | 100/300 卡帧率、首帧、内存；`dumpsys gfxinfo` + `Trace` | 真机 |
| 无障碍 | TalkBack、Switch Access、字体缩放；`AccessibilityChecks` | 真机 |
| IME | Gboard/搜狗中文、数字、粘贴、硬件键盘、缩放 | 真机 |
| 构建 | `assembleDebug` + 单测 + 装机（AGENTS.md） | 见下 |

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
adb devices
adb -s <serial> install -r app\build\outputs\apk\debug\app-debug.apk
```

**回归重点**：任务切换、任务代码 apply 后重载、撤销跨任务清空、动态针脚顺序、连线合法性（`SINGLE_IN_TASK`）、运行中卡片高亮。

---

## 8. 性能预算

| 指标 | 目标 |
|---|---|
| 100 卡平移/缩放 | ≥55fps |
| 300 卡平移/缩放 | ≥45fps，或可切「性能模式」 |
| 首帧（已有任务） | ≤300ms |
| 画布页内存 | ≤250MB |
| 值编辑响应 | 点开 ≤100ms |
| APK 增量 | ≤4MB |
| 绘制/帧 | 连线 + 网格 ≤4ms（中端机） |
| 重组 | 相机移动 0 次卡片重组；只有可见集合变化时重组 |

**优化清单**（按「别让状态变化触发多余重组」和「别在每帧分配」两条主线归类）

- **组合**：相机状态在 `graphicsLayer`/`drawWithCache` 里延迟读，避免平移每帧重组；卡片 `key(action.id)`；只组合可见卡；`onSizeChanged` 才更新尺寸；`onGloballyPositioned` 判等写槽。
- **绘制**：连线 Path 内容坐标缓存；`Brush`/`PathEffect` 复用；draw 内零分配。
- **文本**：`TextMeasurer` 缓存；搜索高亮 `AnnotatedString` 按 revision 构建，不每帧。
- **布局**：避免 `SubcomposeLayout`、`animateContentSize`、每帧 `Modifier.offset(Dp)`；用 `offset { IntOffset }`。
- **构建**：`baseline profile` + R8；release 目前未开 minify，Compose 上线前评估开启。

---

## 9. 风险与应对

表中「高/高」两项——模型可变导致 UI 不刷新、缩放画布内的输入法与光标错位——实施前就要按对策落实；其余按阶段在验收里覆盖。

| 风险 | 概率/影响 | 应对 |
|---|---|---|
| 模型可变 → UI 不刷新 | 高/高 | 所有写入口走 Controller；`TaskSaveListener`/`VariableSaveListener` bump；测试覆盖 mutation |
| 缩放画布内 IME/光标错位 | 高/高 | 阶段 2 全 Dialog；阶段 3 真机矩阵；不行永久 Dialog |
| 无障碍退化 | 中/高 | 卡片必须 composable；semantics 清单；TalkBack 验收 |
| 300 卡性能不达标 | 中/高 | 阶段 1 `AndroidView` 卡 PoC；不达标停 |
| `AndroidView` 测量异常 | 中/中 | 自定义 MeasurePolicy/`wrapContentSize`；阶段 1 先验证 |
| 撤销与 View 耦合 | 中/中 | 新 `ComposeUndoManager`；命令持 ID；不改经典 manager |
| 截图导出 | 中/中 | 分带 `GraphicsLayer`；保留隐藏 View 渲染兜底 |
| 主题/视觉不一致 | 中/中 | 截图对比；先映射现有 attr；不新建色板 |
| 两套 UI 过渡期 | 中/中 | 开关 + 经典页冻结；明确下线条件 |
| AGP/Kotlin 兼容 | 中/中 | 先做工具链 spike；锁版本；CI 验证 |
| 顶栏/搜索功能范围蔓延 | 中/中 | 阶段 0–3 最小顶栏；阶段 4 再补；经典页兜底 |
| 测试不稳定 | 中/低 | 纯逻辑单测优先；Compose UI 测少量关键手势；Robolectric 冒烟 |

---

## 10. 验收标准（DoD）

**功能**

- [ ] 加载/保存/切任务
- [ ] 加/删/复制/粘贴
- [ ] 拖卡/多选/框选
- [ ] 连线/断线
- [ ] 展开/锁定/描述
- [ ] 16 类针脚值
- [ ] 动态针脚增删排序
- [ ] 搜索/高亮/定位
- [ ] 撤销/重做
- [ ] 运行任务
- [ ] 任务截图导出
- [ ] 任务代码 entry
- [ ] 返回经典页
- [ ] 与经典页行为差异清单（如有）逐条确认

**质量**

- [ ] `assembleDebug` + `testDebugUnitTest` 通过；androidTest 关键用例通过。
- [ ] 100/300 卡性能达标；APK ≤+4MB；无新增崩溃/ANR。
- [ ] 中文 IME、TalkBack、字体缩放 2.0x 通过。
- [ ] 截图对比 3 类卡片/选中/连线，差异可接受。
- [ ] 代码：中文注释；不修改经典页行为；不新增共享基类；设置键走 `SettingDef`；两套设置布局同步。

**交付**

- [ ] 代码 + 测试 + `CHANGES.zh.md`（doc_data + docgen）+ 必要的卡片说明更新（如行为变化）+ 入口/开关说明。

---

## 11. 时间线

| 阶段 | 周 | 累计 |
|---|---|---|
| 0 工具链 | 0.5 | 0.5 |
| 1 只读壳 | 1.5 | 2 |
| 2 常用卡 | 4 | 6 |
| 3 编辑/IME/无障碍 | 4 | 10 |
| 4 全量对齐 | 5 | 15 |
| 5 切换/清理 | 1.5 | 16.5 |

- **1 人**（熟悉项目）：约 16–20 周；加 QA/缓冲 4–5 个月。
- **2 人并行**（一人壳/连线/手势，一人卡片/值控件/IME）：可压到 2.5–3 个月，但接口/状态层要一人统一。
- **只做阶段 0–3**（常用卡 + 内联编辑）：约 2 个月，可先内部使用。

---

## 12. 第一周行动清单

前 4 步属阶段 0（1–2 天），后 2 步是阶段 1 的首个技术验证（细节见 §6、§6.1）：

1. 从 `test` 拉分支 `feat/compose-blueprint`。
2. 加 Kotlin/Compose 依赖，跑通 `assembleDebug`；记录 APK 大小/启动时间。
3. 新建 `ComposeBlueprintView` 空页面 + `nav_main.xml` destination + `popup_blueprint_menu` 实验入口（DEBUG）。
4. 空网格 + 平移/缩放 + 返回；真机安装验证。
5. 加载任务，用 `AndroidView` 渲染 10 张只读卡 + 连线；量首帧/滚动。
6. 造 100/300 卡压测任务，记录 FPS/内存；决定是否继续阶段 2。

**Go 条件**：300 卡 ≥45fps、中文文本清晰、无崩溃、APK ≤+4MB。
**No-Go**：阶段 1 指标不过 → 保留经典页，只做 P0 优化（连线裁剪/端点缓存/网格批绘/去每帧分配）。

---

## 附录 A：文件清单

**新增**

```
app/src/main/java/top/bogey/touch_tool/ui/blueprint/compose/...
```

**修改**

| 文件 | 改动 |
|---|---|
| `gradle/libs.versions.toml` | Kotlin/Compose 版本与坐标 |
| `build.gradle.kts` | 根插件 `apply false` |
| `app/build.gradle.kts` | 应用 Kotlin/Compose 插件、`compose = true`、依赖 |
| `app/src/main/res/navigation/nav_main.xml` | 新 destination + 两个 action |
| `app/src/main/res/layout/popup_blueprint_menu.xml` | `rowComposeCanvas` |
| `app/src/main/res/values/strings.xml` | 入口/顶栏文案 |
| `BlueprintView.java` | 任务菜单入口 + DEBUG 显隐 |
| `SettingKeys`/`SettingSaver`/两套 `view_setting.xml` | 阶段 4 开关 |
| `CHANGES.zh.md`/`tools/docs/doc_data.json` | 实施完成后按 docgen 流程更新 |

**不需要改**：`AndroidManifest.xml`（Fragment 走 Navigation）、`CardLayoutView`/`ActionCard`/`PinView`/`PinWidget`（经典页保留）。

---

## 附录 B：参考

- Compose [2026 年 11 月稳定版](https://developer.android.com/blog/posts/jetpack-compose-november-2026-release)
- Compose [文本](https://developer.android.com/develop/ui/compose/text)、[无障碍](https://developer.android.com/develop/ui/compose/accessibility)、[指针输入](https://developer.android.com/develop/ui/compose/touch-input/pointer-input)、[绘图](https://developer.android.com/develop/ui/compose/graphics/draw/overview)、[性能](https://developer.android.com/develop/ui/compose/performance)
- 项目内：[BlueprintView.java](../app/src/main/java/top/bogey/touch_tool/ui/blueprint/BlueprintView.java)、[CardLayoutView.java](../app/src/main/java/top/bogey/touch_tool/ui/blueprint/CardLayoutView.java)、[PinView.java](../app/src/main/java/top/bogey/touch_tool/ui/blueprint/pin/PinView.java)、[CardLayoutHelper.java](../app/src/main/java/top/bogey/touch_tool/ui/blueprint/CardLayoutHelper.java)、[BlueprintCamera.java](../app/src/main/java/top/bogey/touch_tool/ui/blueprint/BlueprintCamera.java)
- [蓝图编辑器深度解析](<reports/点击助手M_261204_1522_蓝图编辑器深度解析.md>)
- [AGENTS.md](../AGENTS.md)：构建/装机、卡片说明同步、撤销与状态约束
