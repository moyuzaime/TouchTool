# Compose 蓝图完整移植方案

> 目标：把经典 `BlueprintView` 的交互与视觉体验完整移植到 Compose 画布。
> 数据边界：任务、针脚、连线数据模型不变；所有移植只改渲染、手势、编辑器和面板，任务代码/存档保持兼容。
> 关联：[Compose蓝图画布方案.md](Compose蓝图画布方案.md) / [Compose蓝图画布实施说明.md](Compose蓝图画布实施说明.md)

## 1. 结论与验收口径

### 1.1 能做到什么

- **功能与操作可以做到完整对齐**：经典页能完成的编辑、导航、查看、复制、撤销、运行等操作，Compose 页都有等价入口与行为。
- **数据完全兼容**：不新增任务字段、不改针脚 id/顺序、不改连线格式；操作后 `TaskCode.dump()` 与经典页一致。
- **视觉可以做到高度接近**：布局层级、卡片/针脚分区、颜色语义、间距、状态反馈、动画节奏对齐。
- **不建议承诺像素级 1:1**：Compose 与 View 的字体测量、阴影、Ripple、裁剪和动画实现不同，只能按设计 token 和视觉验收标准接近。

### 1.2 验收三条

1. **操作等价**：对照本文功能矩阵，经典页每个用户可达操作，Compose 页有对应入口或手势。
2. **数据等价**：同一操作在两边执行后，任务 JSON、针脚顺序、连线关系一致；撤销一次恢复整次操作。
3. **视觉接近**：同一任务在两边截图，卡片层级、颜色、间距、状态、连线走向一致；允许平台字体/阴影差异。

## 2. 现状架构差异

### 2.1 经典实现

| 层 | 实现 |
|---|---|
| 页面 | `BlueprintView`：顶栏、搜索、任务栈、菜单、复制组、日志、长截图 |
| 画布 | `CardLayoutView`：相机、卡片、连线、框选、边缘跳转、暂存组 |
| 卡片 | `ActionCard` 子类：`NormalActionCard`、`DynamicPinsActionCard`、`DynamicParamsActionCard`、`CreateListActionCard`、`InputConfigActionCard`、`ShowTextActionCard`、`ExecuteCustomActionCard`、`CustomActionCard` |
| 针脚 | `PinView` + `PinWidget*` 反射分派，按类型打开各自 Dialog/Picker |
| 排序 | `RecyclerView` + `ItemTouchHelper`，长按整行，`swap()` 实时改数据 |
| 面板 | 缩放条、方向盘、暂存组、复制组、任务日志、长截图预览 |
| 撤销 | `BlueprintUndoManager` + 十类命令 |

### 2.2 Compose 实现

| 层 | 实现 |
|---|---|
| 页面 | `ComposeBlueprintView` + `BlueprintScreen` |
| 状态 | `BlueprintUiState` 快照状态；`BlueprintController` 唯一写入口 |
| 画布 | `GridLayer` / `LinkLayer` / `CardLayer` / `OverlayLayer` |
| 卡片 | 单一通用 `BlueprintCard`，按 `CardGeometry` 分区 |
| 针脚 | `PinEditorRegistry` 按值类型分派基础编辑器 |
| 排序 | 自定义 pointerInput：标题+手柄长按、让位预览、松手提交 |
| 撤销 | `ComposeUndoManager` + 九类命令 |

### 2.3 关键结论

- 两套实现共享模型、任务代码、连线路径算法（`CardLayoutHelper.calculateLinkPath`）、加卡选择器和任务代码对话框；
- 缺口不在数据层，而在**卡片渲染器、针脚编辑器/选择器、导航栈、辅助面板、专用命令**；
- 不能把经典 View 直接塞进 Compose 卡片层，否则会失去 Compose 的测量、文本和无障碍优势；正确做法是**按语义重写组件，复杂 Picker 可临时复用经典 Dialog**。

## 3. 功能对照矩阵

图例：✅ 已对齐；◐ 部分对齐；❌ 缺失。

| # | 功能域 | 经典能力 | Compose 现状 | 状态 |
|---|---|---|---|---|
| 1 | 入口 | 经典页任务菜单进 Compose；Compose 可回经典 | 主版本默认进 Compose；经典菜单可互跳 | ✅ |
| 2 | 任务栈 | 执行任务卡/选择任务卡进入子任务，返回到上层，跳回 | 无子任务栈/跳回 | ❌ |
| 3 | 相机 | 手势缩放/平移、缩放条、方向盘、四向跳转 | 手势缩放/平移、边缘滚动 | ◐ |
| 4 | 适配 | 双击缩放/适配全部 | 未实现 | ❌ |
| 5 | 网格 | 网格、卡片层、连线层、覆盖层 | 四层齐全 | ✅ |
| 6 | 选择 | 点选、框选、多选整体拖动 | 已实现 | ✅ |
| 7 | 加卡 | `SelectActionDialog` 分组/搜索 | 复用同一对话框 | ✅ |
| 8 | 卡片基础 | 标题/描述/展开/锁定/复制/删除/拖拽 | 已有 | ◐ |
| 9 | 卡片专用布局 | 8 种 `ActionCard` 子类 | 全部通用卡 | ❌ |
| 10 | 卡片状态 | 错误徽标、检查结果、坐标文字、自定义内容 | 无错误/坐标/专用内容 | ❌ |
| 11 | 成组行 | 一次添加多个针脚并成行拖动 | 一针脚一行 | ❌ |
| 12 | 连线绘制 | 贝塞尔路径、类型渐变、选中加粗 | 复用同一路径算法 | ✅ |
| 13 | 连线命中 | 32dp 边缘判定、目标吸附 | 已扩 32dp、可见过滤、`linkAble` 过滤、线头吸附 | ✅ |
| 14 | 针脚布局 | 四向、执行/值、三态展开、默认/动态 | 同一套 `CardGeometry` | ✅ |
| 15 | 动态针脚 | 长按整行、成组行、实时换位、单条撤销 | 标题+手柄长按、让位预览、单条撤销；成组行缺失 | ◐ |
| 16 | 值编辑 | `PinWidget*` 全覆盖 | 12 类基础编辑；复杂类型摘要/简化 Dialog | ◐ |
| 17 | 专用 Picker | 节点/图片/区域/点/应用/任务/变量/图标/触摸/颜色等 | 部分简单选择；日期/时间/周期只读 | ❌ |
| 18 | 撤销/重做 | 加删卡、移动、连线、值、排序、整理、交换 | 9 类命令；缺整理/交换 | ◐ |
| 19 | 顶栏 | 四档自适应、辅助工具、跳回、复制组徽标 | 首版自适应；无辅助工具/跳回 | ◐ |
| 20 | 搜索 | 搜索/过滤/定位/大小写/正则/拼音/位置 | 已对齐并扩展 | ✅ |
| 21 | 复制组 | 多个命名复制组 + 粘贴面板 | 单页面剪贴板 | ❌ |
| 22 | 暂存组 | 持久化暂存组、聚焦/改名/删除/高亮 | 无 | ❌ |
| 23 | 整理 | `ActionArea.arrange/compact` | 无 | ❌ |
| 24 | 转自定义任务 | `ExchangeCommand` 双向转换 | 无 | ❌ |
| 25 | 任务代码 | 整任务/卡片代码、卡片选择器 | 已复用 `TaskCodeDialog`，卡片选择器已接 | ◐ |
| 26 | 任务日志 | `LogFloatView` | 无入口 | ❌ |
| 27 | 长截图 | 原始尺寸分带渲染、预览/保存/分享 | 视口分辨率截图 | ◐ |
| 28 | 运行态 | 运行/停止、当前执行卡、触发器 | 手动卡+onExecute 高亮；停止/触发器未完整 | ◐ |
| 29 | 无障碍 | TalkBack/Switch 全流程、连接动作 | 有基础 semantics；实际播报/连接动作未验收 | ◐ |
| 30 | 性能/体积 | 卡片虚拟化、增量小 | 30 卡稳定性待回归；APK 增量约 12MB | ◐ |

## 4. 目标架构

### 4.1 分层

```text
BlueprintScreen
├── TaskStackHost          任务栈/返回/跳回
├── BlueprintTopBar        顶栏、搜索、辅助工具
├── Canvas
│   ├── GridLayer
│   ├── LinkLayer
│   ├── CardLayer
│   │   └── CardRendererRegistry
│   │       ├── NormalCardRenderer
│   │       ├── DynamicPinsCardRenderer
│   │       ├── DynamicParamsCardRenderer
│   │       ├── CreateListCardRenderer
│   │       ├── InputConfigCardRenderer
│   │       ├── ShowTextCardRenderer
│   │       └── CustomCardRenderer
│   └── OverlayLayer
├── Panels
│   ├── ZoomBar / SteeringWheel
│   ├── CopyGroupPanel / SavedGroupPanel
│   ├── TaskLog / CapturePreview
│   └── SearchPanel
└── PinEditorRegistry
    ├── 基础内联编辑器
    ├── 类型专用 Picker
    └── 任务/变量/节点等选择器
```

### 4.2 核心原则

1. **模型零改动**：新增能力只调用现有 `Action`/`Pin`/`Task` 方法和撤销命令；不改存档结构。
2. **单一写入口**：所有编辑仍走 `BlueprintController`，避免 Composable 直接改模型。
3. **渲染注册表**：按 `ActionInfo.getCardClass()` 或 `ActionType` 选渲染器；通用卡作为 fallback。
4. **编辑器注册表**：按 `PinType/PinSubType` 选编辑器；复杂 Picker 可先复用经典 Dialog。
5. **手势状态机**：相机、框选、拖卡、拖线、拖针脚、长按菜单保持互斥，状态只进 `BlueprintUiState`。
6. **撤销边界**：一次用户手势只记一条命令；拖动过程只改预览，松手提交。

## 5. 分阶段实施

### 阶段 0：基线与验收工具（先做）

- 建立 8 个基准任务：
  1. 空任务
  2. 四向执行/值针脚
  3. 动态针脚组（含默认针脚分段）
  4. ShowText 卡
  5. 自定义卡/执行任务卡
  6. 长文本/多行字符串
  7. 30 卡压力任务
  8. 长连线跨屏任务
- 每个任务在经典页/Compose 页录：
  - 截图（默认、选中、展开/半展开、搜索、运行中）；
  - 操作序列视频；
  - uiautomator 无障碍树；
  - `TaskCode.dump()` 前后 JSON。
- 产出 `docs/Compose移植验收清单.md`，后续每项按清单勾选。

### 阶段 1：P0 核心功能补齐

#### 1.1 任务栈与返回

- Compose 导航层维护 `taskId` 栈；
- 执行任务卡/选择任务卡可 push 子任务；
- 返回 pop，顶栏「跳回」恢复上次聚焦位置；
- 子任务编辑后保存回上层，撤销边界独立。

#### 1.2 卡片渲染器注册表

- 新增 `ComposeCardRenderer` 与 `CardRendererRegistry`；
- 按 `ActionInfo` 的卡片类映射；
- 首批实现：
  - `NormalCardRenderer`（当前通用卡）；
  - `DynamicPinsCardRenderer`（多针脚成组行 + 默认针脚分段）；
  - `ShowTextCardRenderer`（透明文本卡）；
  - `InputConfigCardRenderer`（输入配置）；
  - `CustomCardRenderer`/`ExecuteCustomCardRenderer`（自定义内容占位与编辑入口）；
  - `DynamicParamsCardRenderer`、`CreateListCardRenderer`。
- 补卡片错误徽标、坐标文字、运行/选中/错误状态优先级。

#### 1.3 针脚编辑器补齐

- 保持 `PinEditorRegistry` 类型分派；
- 先补：
  - 日期/时间/周期 Picker；
  - 变量/任务选择器；
  - 节点、图片、区域、点、颜色、触摸路径；
  - 列表/字典/复杂值摘要编辑。
- 复杂 Picker 可先调用经典 `Dialog`/选择器（通过 `Context` 启动），保存后 `bump(revision)`；
- 每个编辑器统一 `before/after` 快照与 `PinValueCommand`。

#### 1.4 整理与交换

- 把 `CardLayoutHelper.ActionArea` 的 `arrange/compact` 抽成纯几何算法；
- 用 Compose 实测/估算尺寸计算目标 `pos`；
- 记一条 `ArrangeCommand`（新增 Compose 命令或复用经典语义）；
- 转自定义任务按经典 `ExchangeCommand` 语义实现，保持任务/变量 id 复用规则。

#### 1.5 复制组与暂存组

- 单剪贴板升级为 `List<CopyGroup>`：
  - 命名、删除、粘贴到视口中心；
  - 复制组内连线重建；
- 暂存组接 `SavedGroupSaver`：
  - 保存当前选中组；
  - 面板聚焦/高亮/改名/删除；
  - 顶栏徽标数量。

#### 1.6 撤销命令补齐

- 增加 Arrange、Exchange、多组粘贴；
- 统一拖动/指针排序/任务代码 apply 的边界；
- 每个命令只存引用/快照，避免整任务 Gson 拷贝。

### 阶段 2：P1 交互与面板

1. **缩放条**：Compose 竖向 Slider，范围 0.2–2.0，双向同步相机。
2. **方向盘**：Canvas + PointerInput，四向平移/跳边，中心切换跳转模式。
3. **跳回/边缘跳转**：相机保存跳转前位置，提供「跳回」按钮。
4. **双击适配**：双击切换 1x / 适配全部。
5. **动态针脚完整手感**：
   - 成组行拖动；
   - 拖过目标时其它行实时让位；
   - 拖动自动滚动（卡片内暂不需要，画布边缘滚动已有）；
   - 拖动中显示插入位置/目标高亮。
6. **任务日志**：复用 `LogFloatView`，入口进「更多」。
7. **原始尺寸长截图**：
   - 按卡包围盒计算整图尺寸；
   - 分带离屏绘制/编码，避免一次性大 Bitmap；
   - 预览、保存、分享；
   - 与当前视口截图区分命名。
8. **顶栏完整四档**：辅助工具、跳回、溢出菜单、搜索态显隐与经典一致。

### 阶段 3：P2 视觉、无障碍与性能

- Design token：圆角、间距、字号、颜色、阴影、选中/错误/运行态；
- 卡片专用视觉：ShowText 透明、InputConfig 列表、动态参数分组；
- 针脚视觉：类型颜色、已连接实心/未连接空心、目标高亮、无效目标红色；
- 动画：卡片入场/选中、针脚让位、拖动抬升、缩放过渡；
- TalkBack：卡片/针脚语义、连接/断开/排序自定义动作；
- 旋转、字体缩放、IME 遮挡、0.2x/2x；
- 30 卡/100 卡压力、布局回调稳定性；
- release R8、APK 增量、截图/长截图校验。

## 6. 关键技术方案

### 6.1 卡片渲染器

```kotlin
interface ComposeCardRenderer {
    @Composable
    fun Render(
        action: Action,
        task: Task,
        state: BlueprintUiState,
        controller: BlueprintController,
    )
}
```

- `CardRendererRegistry.forAction(action)` 按 `ActionInfo.cardClass` 返回；
- 通用 `BlueprintCard` 保留为 fallback；
- 渲染器只负责视觉与局部交互，写模型仍走 controller。

### 6.2 编辑器与 Picker

- 基础类型继续内联；
- 复杂类型统一 `PinEditorHost`：
  - `Inline`：布尔/数字/单行字符串/单选；
  - `Dialog`：日期、变量、任务、节点、图片、区域、触摸；
  - `ClassicBridge`：短期直接复用经典 Dialog，后续逐个 Compose 化；
- 提交统一走 `controller.onPinValueChanged(pin)` / `PropertyCommand`。

### 6.3 整理算法

- 从 `CardLayoutHelper.ActionArea` 提取：
  - 执行链向下布局；
  - 参数卡在左侧列布局；
  - 网格对齐、padding、重叠避让；
- 输出 `actionId -> Point`；
- 应用前抓 `before`，应用后记一条 Arrange 命令。

### 6.4 长截图

- 用 `CardGeometry`/实测卡片尺寸求全部卡片包围盒；
- 按带高度分段绘制到 `Picture`/`Canvas`；
- 逐带编码 PNG，避免整图 OOM；
- 进度对话框、取消、失败清理；
- 与当前 `rememberGraphicsLayer` 视口导出分开入口。

### 6.5 任务栈

- `BlueprintViewModel` 保存 `ArrayDeque<TaskRef>`；
- 每次 push 保存当前相机/选中/滚动；
- 返回/跳回恢复；
- 保存时只保存当前任务树，子任务通过 parent 关系持久化。

## 7. 验收矩阵

| 验收项 | 方法 | 通过标准 |
|---|---|---|
| 功能矩阵 | 逐项操作 | 全部 ✅ 或有明确豁免 |
| 数据一致性 | `TaskCode.dump()` 前后对比 | 除目标操作外无差异 |
| 连线 | 建连/断线/换线/撤销 | 两端 links 一致，撤销恢复 |
| 针脚排序 | 单针脚/多针脚/默认针脚阻断 | 顺序与 links 正确，单条撤销 |
| 卡片类 | 8 类卡逐类渲染 | 布局/针脚/按钮完整 |
| 值控件 | 每类型编辑/取消/非法值 | 值与摘要一致，非法值不写 |
| 相机 | 0.2x–2x、跳边、跳回、双击 | 位置/比例正确 |
| 任务栈 | 进子任务/返回/跳回 | 任务树与相机正确 |
| 复制/暂存 | 多组、命名、粘贴连线 | 数据正确，撤销整组 |
| 长截图 | 原始尺寸/取消/失败 | 尺寸正确、无 OOM |
| 无障碍 | TalkBack 全流程 | 可读、可操作、可断开/排序 |
| 性能 | 30/100 卡 | 无崩溃、无明显掉帧 |
| 视觉 | 双开截图 | 层级/颜色/间距一致，允许字体差异 |

## 8. 风险与取舍

1. **卡片专用布局工作量大**：8 类卡片各有自己的 RecyclerView/自定义 View；建议先做 DynamicPins、ShowText、InputConfig，其余用通用卡过渡。
2. **Picker 与 PinView 耦合**：经典选择器常依赖 `PinView`/Activity；短期用 Dialog 桥接，长期逐步 Compose 化。
3. **实时排序与撤销**：Compose 没有 `ItemTouchHelper`，需要自己维护预览/提交边界；当前“预览 + 松手提交”是低风险方案。
4. **视觉像素差异**：字体、阴影、Ripple、测量不同；以设计 token 和双开截图验收，不承诺逐像素。
5. **APK 体积**：Compose 依赖已约 +12MB；完整移植可能继续增加，release 需 R8/资源裁剪。
6. **数据安全**：严禁为了动画/预览写模型；所有预览只进 `BlueprintUiState`，提交才走命令。

## 9. 建议顺序（落地）

第一批（决定“是否完整”）：

1. 任务栈/跳回；
2. 卡片渲染器注册表 + DynamicPins/ShowText/InputConfig；
3. 针脚编辑器补齐（先复用经典 Dialog）；
4. 整理/交换；
5. 复制组/暂存组。

第二批（决定“是否好用”）：

6. 缩放条/方向盘/双击适配；
7. 成组行拖动 + 实时让位；
8. 任务日志/长截图；
9. 顶栏四档。

第三批（决定“是否像经典”）：

10. 卡片/针脚视觉 token；
11. 动画与状态；
12. TalkBack/旋转/IME/30 卡/体积。

> 结论：完整移植可行，关键不是“再调几个手势”，而是建立**卡片渲染器、针脚编辑器、任务栈、辅助面板、撤销命令**五个注册/边界。按 P0→P1→P2 推进，才能在不破坏现有数据和连线的前提下逐步达到经典体验。
