# Material 3 Expressive 改造总方案（Android 原生 Views）

| 项 | 内容 |
|---|---|
| 适用工程 | 点击助手 TouchTool（`top.bogey.touch_tool`） |
| 技术栈 | Android 原生 Views、Java 21、ViewBinding、MDC-Android |
| 版本基线 | `com.google.android.material:material:1.14.0`；Compose Material 3 1.5.0（仅作能力对照，本工程不使用 Compose） |
| 构建 | AGP 9.4.1、`minSdk 24`、`targetSdk 37` |
| 默认范围 | 全应用界面（任务页、设置页、蓝图页、选择器/对话框、浮动窗） |
| 文档日期 | 2026-12-10 |

---

## 0. 已确认决策与一页结论

### 0.1 已确认决策（2026-12-10）

| 决策项 | 结论 | 对方案的影响 |
|---|---|---|
| 动态色默认语义 | **跟随壁纸** | `Color.BLACK` 从“关闭”改为“跟随系统壁纸”哨兵；开关默认开启即生效，不再要求用户先选一个非黑色 |
| 任务页顶栏 | **方案 A：SearchBar 下移** | 采用 `MaterialToolbar + SearchBar`；方案 B 仅作为回退 |
| 侧滑 | **不做** | 删除工作流 C 的落地计划；`ItemTouchHelper` 拖拽排序保持不变 |
| 蓝图顶栏 | **分层改造** | 保留 3a/3c；3b `FloatingToolbarLayout` 仍只做独立分支试点 |

1. **主题层已经完成 Expressive 迁移**：`Theme.TouchTool` 的 parent 是 `Theme.Material3Expressive.DayNight.NoActionBar`，MDC 1.14 的 Expressive base theme 已把 `materialButtonStyle`、`toolbarStyle`、`bottomNavigationStyle`、`sliderStyle`、`floatingActionButton*Style`、`*ProgressIndicatorStyle`、`motionSpring*` 全部指向 Expressive 实现。**走 `?attr/...` 的地方已经自动 Expressive。**
2. **欠账集中在“显式覆盖 + 硬编码 token”**：45 处显式 `Widget.Material3.*`（19 个布局）、121 处 `ShapeAppearance.Material3.Corner.*`、约 180 处 TextAppearance 中仅 8 处使用 `.Emphasized`。
3. **三项工作流的真实起点不同**：
   - 动态取色：**已接入**，本次按决策改为“默认跟随壁纸”并修其余 3 个缺陷；
   - 顶栏：任务页/设置页本质已是 Expressive 组件，真正要重构的是**蓝图页手写 HUD 顶栏**；
   - 侧滑：**仓库里没有侧滑**，`ItemTouchHelper` 全部用于拖拽排序；按决策**不做**，保持拖拽。
4. **执行路线**：P1-A（动态色语义）→ P0（样式/token 基线）→ P1-B（设置页 + 任务页方案 A）→ P2-B（蓝图 3a/3c）；自绘画布、浮动窗、QS 磁贴/小部件不纳入本次。

---

## 1. 现状盘点（仓库实测）

### 1.1 版本与构建

- `material = 1.14.0`（`gradle/libs.versions.toml`）
- `minSdk = 24`、`targetSdk = 37`（`AndroidBuildConfig/common.versions.toml`）
- AGP 9.4.1、Java 21、ViewBinding、137 个布局文件

### 1.2 主题与已生效能力

- `Theme.TouchTool` → `Theme.Material3Expressive.DayNight.NoActionBar`（`app/src/main/res/values/themes.xml:3`）。
- 应用主题 `Theme.TouchTool.DayNight` 通过命名继承生效。
- 已显式使用 Expressive 的位置：`Widget.Material3Expressive.SearchView.AppBarWithSearch`、`ThemeOverlay.Material3Expressive.AppBarWithSearch`、3 个 `Widget.Material3Expressive.MaterialButtonGroup.Connected`、`DockedToolbarLayout`。
- 固定品牌色：`theme_primary` 等 16 个颜色写在 `themes.xml`，与动态色二选一（见工作流 A）。

### 1.3 组件存量与欠账

| 组件 | 数量 | 备注 |
|---|---|---|
| `MaterialButton` | 221 | 其中 69 处走 `?attr/iconButton`、10 处 `?attr/defaultIconButton` |
| `MaterialCardView` | 91 | 79 处走 `?attr/materialCardViewFilledStyle` |
| `TextInputLayout` | 52 | 搜索框/表单 |
| `MaterialButtonGroup` | 33 | 含 6 处显式 M3 Connected、3 处显式 Expressive Connected |
| `Chip` | 15 | 13 处 `Widget.Material3.Chip.Assist` |
| `MaterialSwitch` | 11 | 任务卡内以 `scaleX/Y=0.5` 缩小 |
| FAB | 9 | 任务页 1、选择器 3、其余 |
| `Slider` | 3 | 主题默认已是 `Widget.Material3Expressive.Slider.Xsmall` |
| 进度指示 | 3 Circular / 2 Linear | 未使用 Wavy 变体 |
| `BottomNavigationView` | 1 | 主题默认 Expressive |
| `SearchBar` + `SearchView` | 1 + 1 | 已 Expressive |
| `DockedToolbarLayout` | 1 | 仅 M3 样式 |
| `TabLayout` | 2 | 任务页/搜索页 |
| `MaterialButtonToggleGroup` | 3 | **样式错配**：套了 `MaterialButtonGroup.Connected` |
| 显式 `Widget.Material3.*` | **45 处 / 19 布局** | 清单见附录 A |
| `ShapeAppearance.Material3.Corner.*` | **121 处** | Large 62 / Full 29 / Medium 18 / Small 7 / LargeIncreased 3 / None 1 / ExtraLarge 1 |

### 1.4 三个关键事实

- **动态色已接入**：`DynamicColor.handle(application)` 在 `MainApplication.onCreate` 注册 `ActivityLifecycleCallbacks`，`onActivityPreCreated` 里手动套 `ThemeOverlay_Material3Expressive_DynamicColors_DayNight`，再调 `DynamicColors.applyToActivityIfAvailable`。
- **顶栏有三处、性质不同**：设置页 `MaterialToolbar`（已 Expressive）；任务页 `AppBarLayout + SearchBar`（官方 AppBarWithSearch 模式）；蓝图页手写 HUD（`topBar` 三栏 + 8 按钮 + 四档自适应）。
- **侧滑不存在**：`DragViewHolderHelper` 构造为 `super(dragDirs, 0)`，`onSwiped` 空实现；任务列表/标签/针脚全部是拖拽排序。

---

## 2. 改造范围与优先级

### 2.1 分批

| 优先级 | 工作项 | 内容 | 预估 | 风险 |
|---|---|---|---|---|
| **P0** | 全局样式基线 | ① 4 个 IconButton 父级换 Expressive；② 45 处显式 M3 换 `?attr`/Expressive；③ 121 处 shape 换主题 attr；④ 关键标题加 `.Emphasized` | 1–1.5 天 | 低 |
| **P1-A** | 动态取色语义 | 黑色=跟随壁纸、SDK 判断、设置页恢复入口、Context 包装 | 0.5 天 | 低 |
| **P1-B** | 设置页 + 任务页顶栏 | 设置页语义化；任务页方案 A（`MaterialToolbar` + SearchBar 下移）；菜单锚点改造 | 1.5 天 | 中 |
| **P2-B** | 蓝图顶栏分层重构 | 3a 返回/标题 Toolbar 化；3c token 化；3b `FloatingToolbarLayout` 试点（独立分支） | 1.5 天 | 高 |
| **取消** | 侧滑 | 决策：不做；`ItemTouchHelper` 拖拽排序保持不变 | — | — |
| **P3** | 机会型升级 | `MaterialSplitButton`、`LoadingIndicator`、Wavy 进度 | 按需 | 中 |
| **P3** | 明确不做 | 蓝图自绘画布内部、LOD、Pin 卡内部交互、浮动窗、QS 磁贴/小部件 | — | — |

### 2.2 依赖关系与顺序

```
P1-A（动态色，独立，可并行）

P0（样式/token 基线）
 ├─→ P1-B（设置页 + 任务页方案 A）
 └─→ P2-B（蓝图 3a/3c）
```

**任务页**：按已确认的方案 A 执行；不再有后续侧滑改造，任务卡布局只回归一次。

### 2.3 里程碑

- **第 1 周**：P1-A 收尾 + P0 全量；交付“全应用按钮/卡片/圆角已 Expressive、动态色默认跟随壁纸”的可截图版本。
- **第 2 周**：P1-B（设置页、任务页方案 A）。
- **第 3 周**：P2-B 蓝图 3a/3c；补 UI 文档与截图。

### 2.4 范围外

- 浮动窗（`float_*`，20+ 布局）：系统级悬浮 UI，不套应用主题；
- 蓝图 LOD 代理绘制、连线/网格绘制、Pin 拖动让位动画；
- 桌面小部件、QS 磁贴；
- Compose 迁移（不在本次，Views 库 1.14.0 已是终版）。

---

## 3. 工作流 A：动态取色

### 3.1 现状实现

| 环节 | 代码位置 | 说明 |
|---|---|---|
| 设置定义 | `SettingKeys.DYNAMIC_COLOR`（默认 `true`）、`DYNAMIC_COLOR_OPTIONS`（默认 `Color.BLACK`） | 黑色被当作“关闭”哨兵 |
| 设置读写 | `SettingSaver.DYNAMIC_COLOR / DYNAMIC_COLOR_OPTIONS` | `DynamicColor.set` 会 `activity.recreate()` |
| 应用时机 | `DynamicColor.handle(application)` 注册 `ActivityLifecycleCallbacks` | `onActivityPreCreated` 中应用 |
| 应用方式 | 手动 `applyStyle(ThemeOverlay_Material3Expressive_DynamicColors_DayNight, true)` + `DynamicColors.applyToActivityIfAvailable` | 手动那次是为非白名单 ROM 兜底 |
| 自选色 | `DynamicColorsOptions.setContentBasedSource(colorValue)` | API 31+ |
| 悬浮窗 | `KeepAliveFloatView` 使用 `DynamicColors.wrapContextIfAvailable` | 仅此一处 |

### 3.2 标准接入方式（供新页面/新工程参考）

**Application 级**：

```java
public class MainApplication extends Application {
    @Override public void onCreate() {
        super.onCreate();
        DynamicColors.applyToActivitiesIfAvailable(this); // 依赖主题里的 dynamicColorThemeOverlay
    }
}
```

**Activity 级 + 自选种子色**：

```java
DynamicColorsOptions options = new DynamicColorsOptions.Builder()
        .setContentBasedSource(seedColor)                 // API 31+
        .setPrecondition((activity, theme) -> enabled && seedColor != Color.BLACK)
        .setOnAppliedCallback(activity -> refreshFloatWindows())
        .build();

DynamicColors.applyToActivityIfAvailable(activity, options);
```

**非白名单 ROM 兜底**：

```java
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && enabled) {
    activity.getTheme().applyStyle(
        com.google.android.material.R.style.ThemeOverlay_Material3Expressive_DynamicColors_DayNight, true);
}
```

**非 Activity Context**：

```java
Context themed = DynamicColors.wrapContextIfAvailable(context);
// 用于 Dialog / BottomSheetDialog / PopupWindow / FloatWindow 的 inflate
```

### 3.3 与现有 Expressive 主题的配合规则

1. **不要重复指定 overlay**：Expressive base theme 已设置 `dynamicColorThemeOverlay`（`ThemeOverlay.Material3Expressive.DynamicColors.Light/Dark`），`applyToActivityIfAvailable` 会自动用它；只有非白名单 ROM 才需要手动 `applyStyle`。
2. **固定品牌色不是冲突**：`applyStyle(..., true)` 是 force apply，动态色会覆盖 `themes.xml` 里的 `colorPrimary*`；二者靠 `precondition` 二选一。
3. **时序**：必须在 `setContentView` 之前（`onActivityPreCreated` 或 `onCreate` 中 `super.onCreate` 前）；现有实现正确。
4. **夜模式**：用 `_DayNight` 常量；`AppCompatDelegate` 切换夜间会重建 Activity，自动重新应用。
5. **自定义 View 颜色缓存**：`DisplayUtil.getAttrColor` 按 `Theme` 弱引用缓存，Activity 创建时应用后建立缓存，安全；只有运行时原地改主题才需 `clearAttrColorCache()`。

### 3.4 审计发现的 4 个缺陷与修正

| # | 缺陷 | 影响 | 修正 |
|---|---|---|---|
| A-1 | 开关默认 `true`，但 `DYNAMIC_COLOR_OPTIONS` 默认 `Color.BLACK` 被当作关闭 | 设置页开关显示“开”，实际不生效，用户以为功能坏了 | **已确认：黑色 = 跟随系统壁纸**；`FOLLOW_WALLPAPER` 哨兵生效，开关默认开启即壁纸动态色 |
| A-2 | 非白名单 ROM 上手动 overlay 只给系统壁纸色，**自选种子色仍被 `isDynamicColorAvailable` 拦截** | 自选颜色在部分国产 ROM 无效且无提示 | 设置页对自选色做可用性提示；或在文档中标注限制 |
| A-3 | `setContentBasedSource` 未显式判断 `SDK_INT >= 31` | 语义不清，后续改造易踩坑 | 显式包一层版本判断 |
| A-4 | 悬浮窗/`PopupWindow`/`BottomSheetDialog` 多用 application context，未统一 wrap | 这些表面拿不到动态色，与页面脱节 | 在 `FloatWindow` inflate 与 `PopupWindow` 创建处统一 `wrapContextIfAvailable` |

**修正示例**：

```java
// A-1（推荐：默认关闭，避免“开了没变化”）
public final static SettingDef<Boolean> DYNAMIC_COLOR =
        new SettingDef<>("DYNAMIC_COLOR", "偏好", false, R.string.preference_setting_color);
```

```java
// A-3
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    builder.setContentBasedSource(colorValue);
}
```

```java
// A-4：FloatWindow 统一入口
Context context = DynamicColors.wrapContextIfAvailable(MainApplication.getInstance());
```

### 3.5 迁移步骤

1. 产品确认 A-1 的语义（默认关 / 黑色=跟随系统）；
2. 改 `SettingKeys` 默认值与设置页文案；
3. 加 A-3 版本判断；
4. 在浮动窗与 PopupWindow 统一 wrap（先改 `FloatWindow` 一个入口，覆盖全部浮窗）；
5. 按 3.6 验证。

### 3.6 验证矩阵

| 场景 | 步骤 | 期望 |
|---|---|---|
| API 31+ 系统动态色 | 换壁纸 → 冷启动 | `colorPrimary` 随壁纸变化 |
| 自选色 | 选红/蓝 → `recreate()` | 全页面（含对话框、浮窗）一致 |
| 深色 | `adb shell cmd uimode night yes` | 深色动态色正确 |
| 非白名单 ROM | 关自选色、开开关 | 至少系统壁纸色生效，不崩溃 |
| 关闭开关 | 关闭后重建 | 回到 `theme_primary` 黑色品牌色 |
| 低版本（API 24–30） | 启动 | 不崩溃，保持品牌色 |

---

## 4. 工作流 B：Expressive Toolbar 顶栏重构

### 4.1 三处顶栏现状与目标

| 位置 | 现状 | 目标 | 收益/风险 |
|---|---|---|---|
| 设置页 `view_setting.xml` | `AppBarLayout + MaterialToolbar`，无显式 style | 显式 `?attr/toolbarStyle` + 标题 `.Emphasized` | 低风险、低收益 |
| 任务页 `view_task.xml` | `AppBarLayout` + 自定义 `LinearLayout`（tag 按钮 + `SearchBar` + more 按钮） | **方案 A（已确认）**：`MaterialToolbar` 承载导航/菜单，SearchBar 下移；方案 B 仅作回退 | 中风险、中收益 |
| 蓝图页 `view_blueprint.xml` | 手写 HUD：`backBox`/`searchBox`/`saveBox` + 8 按钮 + 四档自适应 | 分层：3a 返回/标题 Toolbar 化；3b `saveBox` 试点 `FloatingToolbarLayout`；3c 其余 token 化 | 高收益、高风险 |

### 4.2 组件与样式映射（1.14.0 AAR 实测）

| 现有 | 目标 | 说明 |
|---|---|---|
| `MaterialToolbar`（无 style） | `style="?attr/toolbarStyle"` | 解析为 `Widget.Material3Expressive.Toolbar`（只改标题/副标题字体与 4dp 尾距） |
| 需要浅底变体 | `?attr/toolbarSurfaceStyle` | `Widget.Material3Expressive.Toolbar.Surface` |
| `AppBarLayout` | 保持，配 `ThemeOverlay.Material3Expressive.AppBarWithSearch` | 任务页已有 |
| 大标题折叠 | `Widget.Material3Expressive.CollapsingToolbar.Medium/Large` | 本工程暂未使用 |
| 浮动/停靠工具条 | `FloatingToolbarLayout` / `DockedToolbarLayout` | **只有 M3 样式**，无 Expressive 版；任务页多选栏已是 Docked |

### 4.3 形状 / 动效 / 字体

| 维度 | 做法 |
|---|---|
| 形状 | 标准 app bar 不加圆角；浮动/胶囊形态（蓝图 `backBox`、`saveBox`）保留 `ShapeAppearance.Material3.Corner.Full`，内部按钮改 `?attr/shapeAppearanceCornerLarge` |
| 动效 | 复用 `layout_scrollEffect="compress"` + 主题 `motionSpring*`；Toolbar 不加自定义动画 |
| 字体 | `app:titleTextAppearance="@style/TextAppearance.Material3.TitleLarge.Emphasized"`；副标题 `TitleMedium.Emphasized`；中文只加字重、不放大字号 |
| 高度 | 用 `?attr/actionBarSize`，不要写死 56dp |

### 4.4 迁移步骤与示例

#### B-1 设置页（10 分钟）

```xml
<com.google.android.material.appbar.MaterialToolbar
    android:id="@+id/toolBar"
    style="?attr/toolbarStyle"
    android:layout_width="match_parent"
    android:layout_height="?attr/actionBarSize"
    app:title="@string/setting"
    app:titleTextAppearance="@style/TextAppearance.Material3.TitleLarge.Emphasized" />
```

#### B-2 任务页（已确认方案 A）

**方案 A（推荐，Toolbar 化）**：

```xml
<com.google.android.material.appbar.AppBarLayout
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    app:materialThemeOverlay="@style/ThemeOverlay.Material3Expressive.AppBarWithSearch">

    <com.google.android.material.appbar.MaterialToolbar
        android:id="@+id/toolBar"
        style="?attr/toolbarStyle"
        android:layout_width="match_parent"
        android:layout_height="?attr/actionBarSize"
        app:navigationIcon="@drawable/icon_tag"
        app:menu="@menu/menu_task_page" />

    <com.google.android.material.search.SearchBar
        android:id="@+id/searchBar"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:layout_marginHorizontal="?attr/defaultPadding"
        android:hint="@string/task_search" />
</com.google.android.material.appbar.AppBarLayout>
```

Java 侧必须同步的三处：

1. `binding.tagButton` 移除 → `toolBar.setNavigationOnClickListener(...)`；
2. `showMoreMenu()` 原来锚在 `binding.moreButton`（`TaskView.java:111`）→ 锚到 `toolBar.findViewById(R.id.action_more)` 或菜单项 actionView；
3. `searchBar.addMenuProvider(menuProvider, ...)`（`cleanSearch`）保留，SearchBar 自带 menu 能力。

**方案 B（保守）**：保留现有 `LinearLayout`，只统一 `AppBarLayout`/按钮样式（tag/more 已是 `?attr/materialIconButtonStyle`），零结构风险。

#### B-3 蓝图顶栏（分层，不要整块换）

**3a. 返回 + 标题 Toolbar 化**：

```xml
<com.google.android.material.appbar.MaterialToolbar
    android:id="@+id/backBox"
    style="?attr/toolbarSurfaceStyle"
    android:layout_width="wrap_content"
    android:layout_height="?attr/iconButtonSize"
    android:background="@drawable/bg_pill"
    app:navigationIcon="@drawable/icon_arrow_back"
    app:titleTextAppearance="@style/TextAppearance.Material3.TitleSmall.Emphasized" />
```

**3b. `saveBox` 试点 `FloatingToolbarLayout`**：放在独立分支，先做草稿页验证。`FloatingToolbarLayout` 是 `FrameLayout` 子类，只有 M3 样式，容器内边距/测量由库控制，可能与 `setTopBarButtonWidth` 的定宽按钮冲突。

**3c. 其余按钮 token 化**：`?attr/iconButton` 已 Expressive，只需把 `android:padding="0dp"`、写死宽高等魔法值收敛到主题尺寸。

### 4.5 蓝图顶栏必须保留的三段逻辑

- `updateTopBarMargin()`：状态栏 margin（`BlueprintView.java:620`）；
- `applyTopBarMode()`：320/360/400dp 四档 + 按钮显隐；
- `updateTitleMaxWidth()`：按“按钮数 × 36/32dp + 固定宽度”算标题上限（`BlueprintView.java:664`）——换 Toolbar 后公式必须重算，因为 Toolbar 自带 contentInset 与 menu 区域。

### 4.6 顶栏风险

| 风险 | 说明 | 缓解 |
|---|---|---|
| Toolbar 自带 inset | SearchBar 需要整行宽度 | `app:contentInsetStart="0dp"`、`contentInsetStartWithNavigation="0dp"` |
| 菜单锚点失效 | `showMoreMenu` 依赖 `moreButton` 坐标 | 改锚 actionView，或保留按钮在 Toolbar 外 |
| SearchView 锚点 | 依赖 `app:layout_anchor="@id/searchBar"` | 保持 id 不变 |
| 蓝图四档回归 | 标题宽度/溢出错位 | 改前按 320/360/400/宽屏四档截图逐档比对 |
| 大字体 | 标题截断 | 标题字号不放大，保留 `ellipsize` |

---

## 5. 工作流 C：侧滑（已取消，仅保留选型参考）

> **决策（2026-12-10）：不做侧滑。** 任务列表、标签页、针脚卡继续使用 `ItemTouchHelper` 拖拽排序；本章不执行，仅作为未来若要新增侧滑时的选型记录。

### 5.1 现状澄清

- 全仓库 4 处 `ItemTouchHelper` 均为**拖拽排序**：`DragViewHolderHelper` 的 `super(dragDirs, 0)`，`swipeDirs = 0`，`onSwiped` 空实现。
- 任务列表拖拽方向为 `HORIZONTAL | VERTICAL`（`TaskPageViewAdapter.java:106`）。
- 因此本项是：**新增 Expressive 侧滑操作**，并决定拖拽排序保留方式。

### 5.2 选型

| 方案 | 适用 | 结论 |
|---|---|---|
| **`ListItemCardView` + `ListItemRevealLayout`**（MDC 1.14 新增，Expressive 样式） | 列表项侧滑露出操作 / 全滑触发主操作 | **推荐**：库内建手势、状态机、回弹与回调 |
| 继续 `ItemTouchHelper` 自定义 `onSwiped`/`onChildDraw` | 需要完全自定义绘制 | 仅当 Reveal 结构不适配 |
| 拖拽排序 | Reveal 不提供排序能力 | **保留 ItemTouchHelper** |

关键 API（1.14.0 实测）：

- `com.google.android.material.listitem.ListItemCardView`：`MaterialCardView` 子类，实现 `SwipeableListItem`；`app:swipeEnabled`、`setSwipeEnabled`、`addSwipeCallback`。
- `com.google.android.material.listitem.ListItemRevealLayout`：`app:minChildWidth`、`app:primaryActionSwipeMode="disabled|indirect|direct"`、`setRevealedWidth`。
- 样式：`?attr/listItemRevealLayoutStyle` → `Widget.Material3Expressive.ListItemRevealLayout`；reveal 按钮用 `Widget.Material3Expressive.Button.IconButton.*.ListItemRevealLayout`。
- 状态常量：`SwipeableListItem.STATE_SWIPE_PRIMARY_ACTION` 等。

### 5.3 目标结构（任务卡）

```xml
<com.google.android.material.listitem.ListItemRevealLayout
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    app:minChildWidth="72dp"
    app:primaryActionSwipeMode="indirect">

    <com.google.android.material.listitem.ListItemCardView
        android:id="@+id/card"
        style="?attr/listItemCardViewStyle"
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:checkable="true"
        app:swipeEnabled="true">

        <!-- 原 view_task_page_item.xml 内容整体搬入 -->
    </com.google.android.material.listitem.ListItemCardView>

    <LinearLayout
        android:layout_width="wrap_content"
        android:layout_height="match_parent"
        android:orientation="vertical">

        <com.google.android.material.button.MaterialButton
            android:id="@+id/deleteAction"
            style="@style/Widget.Material3Expressive.Button.IconButton.Filled.ListItemRevealLayout"
            app:icon="@drawable/icon_delete" />
    </LinearLayout>
</com.google.android.material.listitem.ListItemRevealLayout>
```

> 待核实：`ListItemRevealLayout` 子 View 的顺序/角色（内容 + 末尾 action + 起始 action）以官方 `docs/components/List.md` 示例为准；先做草稿列表验证，再套 2 列瀑布流。

### 5.4 迁移步骤与示例

1. 草稿列表试点（5 条假数据）；
2. `view_task_page_item.xml` 根节点替换 + 外层包裹；
3. 接回调：

```java
binding.card.addSwipeCallback(new ListItemCardView.SwipeCallback() {
    @Override public void onSwipe(int swipeOffset) {
        // 跟手偏移，可用于图标渐变
    }

    @Override
    public <T extends View & RevealableListItem> void onSwipeStateChanged(
            int state, T item, int swipeOffset) {
        if (state == SwipeableListItem.STATE_SWIPE_PRIMARY_ACTION) {
            confirmDelete(); // 二次确认，不要直接删
        }
    }
});
```

4. 删除 + 撤销：`notifyItemRemoved` + Snackbar 撤销（5s 内恢复）；
5. 收尾：移除/收窄原拖拽回调（见 5.5）。

### 5.5 与拖拽排序共存

- 短滑 → `ListItemCardView` 消费，露出 reveal；
- 长按 → `ItemTouchHelper` 拖拽；
- 横向拖动会与侧滑争夺 `ACTION_MOVE`。**建议任务卡拖拽方向收窄为 `UP | DOWN`**：

```java
// TaskPageViewAdapter.java:106
DragViewHolderHelper helper =
        new DragViewHolderHelper(DragViewHolderHelper.VERTICAL, adapter);
```

- 跨列拖拽若必须保留，改为“长按后出现拖拽把手”或“编辑模式才允许横向”。

### 5.6 侧滑风险

| 风险 | 说明 | 缓解 |
|---|---|---|
| 主题覆盖破坏状态 | `Theme.TouchTool.ListItemCardView` 设了 `cardBackgroundColor`，可能与 swiped/checked 状态 drawable 冲突 | 试点屏先不覆盖背景，确认后再处理 |
| 2 列瀑布流 | reveal 展开改变 intrinsic width，`StaggeredGridLayoutManager` 可能重排 | 用 `direct` 或限制 reveal 宽度；实测滚动位置 |
| ItemAnimator 叠加 | 删除 + reveal 回弹叠动画 | 删除前先 close reveal |
| RTL | reveal 方向翻转 | 使用 start/end 语义 |
| 无障碍 | 侧滑对 TalkBack 不可达 | 同一操作在长按菜单/更多菜单提供入口 |
| 点击冲突 | 卡片点击进蓝图、reveal 按钮点击 | 实测 `checkable` 与点击态；必要时 `swipeEnabled` 动态开关 |

---

## 6. 通用改造：组件替换矩阵与 token

### 6.1 组件替换矩阵

| 现用 | 目标 | 说明 |
|---|---|---|
| `Widget.Material3.Button.TextButton` | `?attr/borderlessButtonStyle` 或 `Widget.Material3Expressive.Button.TextButton` | 主题已指向 Expressive |
| `Widget.Material3.Button.TonalButton` | `?attr/materialButtonTonalStyle` | 同上 |
| `Widget.Material3.Button.OutlinedButton` | `?attr/materialButtonOutlinedStyle` | 同上 |
| `Widget.Material3.MaterialButtonGroup.Connected` | `Widget.Material3Expressive.MaterialButtonGroup.Connected` | 连接式按钮组新形变 |
| `MaterialButtonToggleGroup` + `MaterialButtonGroup.Connected` | `Widget.Material3Expressive.MaterialButtonToggleGroup` | **现网错配**，3 处 |
| `Widget.Material3.CardView.Filled` | `?attr/materialCardViewFilledStyle` | 卡片本身未改版 |
| `Widget.Material3.BottomSheet` | `?attr/bottomSheetStyle` | 1.14 无 Expressive BottomSheet |
| `Widget.Material3.Chip.Assist/Filter` | 保留 | Chips 不在 Expressive 更新清单 |
| `Widget.Material3.*.ListItem.*` | 保留 | 无 Expressive 版 ListItem 文本样式 |
| 新增 `MaterialSplitButton` | 按需 | 只有 `Widget.Material3.MaterialSplitButton` |
| 新增 `LoadingIndicator` | 按需 | 只有 `Widget.Material3.LoadingIndicator` |
| 进度指示 | `Widget.Material3Expressive.CircularProgressIndicator.Wavy` / `LinearProgressIndicator.Wavy` | 加载态可换波浪 |
| `Slider` | `Widget.Material3Expressive.Slider.{Xsmall..Xlarge}` | 主题默认 `Xsmall` |
| `DockedToolbarLayout` | 保留 | 无 Expressive 版 |

### 6.2 形状映射

| 现用 | 替换为 | 数量 |
|---|---|---|
| `ShapeAppearance.Material3.Corner.ExtraLarge` | `?attr/shapeAppearanceCornerExtraLarge` | 1 |
| `ShapeAppearance.Material3.Corner.Large` | `?attr/shapeAppearanceCornerLarge` | 62 |
| `ShapeAppearance.Material3.Corner.LargeIncreased` | `?attr/shapeAppearanceCornerLargeIncreased` | 3 |
| `ShapeAppearance.Material3.Corner.Medium` | `?attr/shapeAppearanceCornerMedium` | 18 |
| `ShapeAppearance.Material3.Corner.Small` | `?attr/shapeAppearanceCornerSmall` | 7 |
| `ShapeAppearance.Material3.Corner.Full` | **保留**（主题无 Full attr） | 29 |
| `ShapeAppearance.Material3.Corner.None` | 保留 | 1 |

`shapeAppearanceCorner*` 是 `format="reference"` 的主题属性，可直接用于 `app:shapeAppearanceOverlay`；先在设置页验证一处再批量。

### 6.3 字体

| 位置 | 现状 | 目标 |
|---|---|---|
| 任务卡标题 | `BodyMedium.Emphasized` | 保持 |
| 设置分组标题 | 手写 `12sp` | `TextAppearance.Material3.LabelLarge.Emphasized` |
| 对话框/空态标题 | Body*/Title* 常规 | `TitleMedium.Emphasized` 或 `HeadlineSmall.Emphasized` |
| 描述/时间戳/标签 | `BodySmall` / `LabelSmall` | 保持不加粗 |
| 大数字 | `DisplayLarge/Medium` | 保持，可换 `.Emphasized` |

中文注意：Emphasized 主要体现字重，避免同时放大字号。

### 6.4 动效

- 主题已设置 `motionSpringFast/Default/Slow` → `Motion.Material3.Spring.Expressive.*`；组件自动使用。
- 自定义 View 无公开 MotionScheme API，只能读 `motionDuration*`（integer，ms）与 `motionEasing*`：

```java
private int duration(int attrRes, int fallbackMs) {
    TypedValue tv = new TypedValue();
    if (getTheme().resolveAttribute(attrRes, tv, true) && tv.type == TypedValue.TYPE_INT_DEC) {
        return tv.data;
    }
    return fallbackMs;
}
int d = duration(com.google.android.material.R.attr.motionDurationMedium1, 300);
```

- 蓝图卡片（可能上千张、LOD 回收）**禁止**新增 shape morph / spring 动画。

---

## 7. 风险登记册

| ID | 风险 | 可能性 | 影响 | 触发点 | 缓解 |
|---|---|---|---|---|---|
| R-1 | Expressive 按钮内边距/尺寸变化导致布局溢出 | 高 | 中 | P0 后首批截图 | 360/411dp 双档截图；写死宽高改 `wrap_content` |
| R-2 | `?attr` 作为 shapeOverlay 不生效 | 中 | 中 | P0 shape 替换 | 先验证 1 处；`Full` 不动 |
| R-3 | ToggleGroup 样式错配导致选中态异常 | 中 | 中 | P0 替换后 | 换 `MaterialButtonToggleGroup` 专用样式并回归 `SelectActionDialog` |
| R-4 | SearchView 锚点/滚动失效 | 中 | 高 | B-2 任务页 | 保持 `searchBar` id 与 anchor 不变 |
| R-5 | 蓝图四档自适应回归 | 高 | 高 | B-3 | 保留 `applyTopBarMode`/`updateTitleMaxWidth`；四档截图 |
| R-6 | 侧滑与拖拽手势冲突 | — | — | 已取消 | 不做侧滑，风险关闭 |
| R-7 | `ListItemCardView` 与主题 `cardBackgroundColor` 覆盖冲突 | — | — | 已取消 | 不做侧滑，风险关闭 |
| R-8 | 动态色默认值语义混乱 | 高 | 低 | A-1 | 默认关闭或改文案 |
| R-9 | 非白名单 ROM 自选色无效且无提示 | 中 | 中 | A-2 | 设置页提示 + 文档标注 |
| R-10 | 边缘到边缘（targetSdk 37）双重 inset | 中 | 中 | B-2/B-1 | 逐屏核对 `fitsSystemWindows` |
| R-11 | 字体缩放 1.3/1.5 截断 | 中 | 中 | 全量 | 标题不放大；`ellipsize` + `maxLines` |
| R-12 | 设置页两套布局不同步 | 中 | 高 | P1-B | `view_setting.xml` 与 `view_setting-land` 同步改 |
| R-13 | 性能回归（221 按钮 + 蓝图卡片） | 低 | 中 | P0 后 | `dumpsys gfxinfo` 对比；蓝图禁新增动画 |
| R-14 | Views 库已终版，后续无新特性 | 确定 | 低 | 长期 | 接受；新能力评估 Compose |

---

## 8. 测试与验收

### 8.1 构建与真机

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat :app:assembleDebug
adb -s <真机serial> install -r app\build\outputs\apk\debug\app-debug.apk
```

真机不在线时才回退模拟器（`emulator -avd touchtool`），并说明原因。

### 8.2 视觉回归矩阵

- 页面：任务页、设置页、蓝图页、动作选择、任务代码编辑器、脚本编辑器、任务管理；
- 模式：浅色 / 深色 / 横屏；
- 宽度：360dp、411dp、600dp；
- 字体：1.0 / 1.3 / 1.5；
- 四档蓝图：<320 / 320–359 / 360–399 / ≥400dp。

### 8.3 功能与无障碍

- 新建任务 → 加卡 → 连线 → 运行 → 导出/导入；
- TalkBack 焦点顺序、触控目标 ≥48dp。

### 8.4 性能

- `adb shell dumpsys gfxinfo <package>` 对比 P0 前后掉帧；
- 蓝图页滚动/缩放帧率不低于改造前。

### 8.5 文档同步（仓库约定）

- `docs/UI组件说明.md`；
- 截图原图放 `docs/ui/images/src/`，`docs/ui/annotations.json` 登记红框；
- 运行 `python tools/docs/annotate_ui.py`，并用 `--check` 校验。

---

## 9. 回滚与提交拆分

| 提交 | 内容 | 回滚方式 |
|---|---|---|
| 1 | `styles.xml` 4 个 IconButton 父级 + `themes.xml` 默认值 | revert |
| 2 | 45 处显式 M3 样式替换 | revert |
| 3 | shape token 替换（121 处） | revert |
| 4 | 字体 Emphasized | revert |
| 5 | 动态色修正（A-1~A-4） | revert |
| 6 | 设置页/任务页顶栏 | revert |
| 7 | （取消）侧滑试点 → 全量 | — |
| 8 | 蓝图顶栏 3a/3c | revert |
| 9 | 文档与截图 | revert |

每步独立可编译、可真机验证；不要压成单个提交。

---

## 10. 决策记录（已确认）

| # | 决策 | 结论 |
|---|---|---|
| 1 | 动态色默认语义 | **跟随壁纸**：`Color.BLACK` = 跟随系统壁纸，开关默认开启即生效 |
| 2 | 任务页顶栏 | **方案 A**：`MaterialToolbar` + SearchBar 下移 |
| 3 | 侧滑 | **不做**：保留 `ItemTouchHelper` 拖拽排序，工作流 C 关闭 |
| 4 | 蓝图顶栏 | **分层改造**：先 3a（返回/标题 Toolbar）+ 3c（token），3b 独立分支试点 |
| 5 | 新组件引入 | 暂不引入 `MaterialSplitButton`/`LoadingIndicator`/Wavy 进度，留待 P3 评估 |

---

## 12. 实施进展（2026-12-10）

| 工作项 | 状态 | 落地内容 |
|---|---|---|
| P1-A 动态色 | ✅ 完成（A-1/A-3） | 黑色=跟随壁纸；新增 `FOLLOW_WALLPAPER` 哨兵；`setContentBasedSource` 补 SDK 判断；设置页长按恢复跟随壁纸；A-2（非白名单提示）/A-4（浮窗 Context 包装）待办 |
| P0 样式基线 | ✅ 完成（除字体） | 4 个 IconButton 父级换 Expressive；45 处显式 M3 中替换 15 处（余 30 处为 Chip/ListItem，按计划保留）；91 处 shape 换主题 attr（余 32 处 Full/None）；3 处 ToggleGroup 样式修正 |
| P1-B 任务页 | ✅ 完成（方案 A） | `MaterialToolbar`（导航=标签、菜单=更多）+ SearchBar 下移；菜单锚点改 actionView；真机截图验证通过 |
| P1-B 设置页 | ✅ 完成（最小） | 主题已默认 Expressive；补充动态色交互说明；Toolbar 显式语义留待后续 |
| P2-B 蓝图顶栏 | ✅ 完成（3a/3c） | `backBox` 内改 `MaterialToolbar`（导航=返回、标题仍是受 `maxWidth` 控制的 TextView）；3c token 化随 P0 完成 |
| 侧滑 | ⛔ 取消 | 保持 `ItemTouchHelper` 拖拽 |
| 字体 Emphasized | ⏳ 未开始 | 需逐屏评估字号与截断 |

**验证**：`gradlew.bat :app:assembleDebug` 通过；真机 `dae279cb` 安装并冷启动，任务页、更多菜单、标签弹层、设置页截图核对无崩溃、无错位。

**截图**：`task-list.png` 与 `blueprint-topbar.png` 已按新顶栏重录，`annotate_ui.py --check` 通过。

**遗留**：字体 Emphasized、动态色 A-2（非白名单提示）/A-4（浮窗 Context 包装）未做。

---

## 附录 A：改造前 45 处显式 `Widget.Material3.*`（19 个布局）

> 行号为 2026-12-10 现状，改动后需重新扫描。

| 文件 | 行 | 样式 |
|---|---|---|
| card_create_list.xml | 67 | MaterialButtonGroup.Connected |
| card_text.xml | 51 | CardView.Filled |
| dialog_node_filter_list.xml | 25 | Button.TonalButton |
| dialog_script_edit.xml | 91 / 98 | Button.OutlinedButton / Button.TonalButton |
| dialog_select_action_variable_item.xml | 62 | MaterialButtonGroup.Connected |
| dialog_task_code.xml | 61,70,80,90,106,115,125,135,157,167,178,189,206 | Chip.Assist（13 处） |
| dialog_task_code_variable.xml | 41 / 64 / 86 | Button.TextButton |
| float_picker_area_preview.xml | 140 | MaterialButtonGroup.Connected |
| float_picker_color.xml | 34 | MaterialButtonGroup.Connected |
| float_picker_node.xml | 132 | BottomSheet |
| pin_left_custom.xml | 54 | MaterialButtonGroup.Connected |
| pin_right_custom.xml | 17 | MaterialButtonGroup.Connected |
| popup_pin_multi_select_dropdown.xml | 53 | Button.TextButton |
| view_tag_list_item.xml | 3 | Chip.Filter |
| view_tag_manage_item.xml | 12 | Chip.Filter |
| widget_setting_normal.xml | 19,33,41,50 | ImageView.ListItem.LeadingIcon / TextView.ListItem.LabelText / TrailingSupportingText |
| widget_setting_select.xml | 25,39,47,70 | 同上 |
| widget_setting_slider.xml | 25,39,47,56 | 同上 |
| widget_setting_switch.xml | 18,32,40 | 同上 |

**处理原则**：按钮/卡片/BottomSheet/按钮组 → 换 `?attr` 或 Expressive；Chip 与 ListItem 文本样式 → 保留（无 Expressive 对应），但不再新增硬编码。

---

## 附录 B：关键参考

- Material 3 Expressive 设计站：https://m3.material.io/
- 发布博客：https://m3.material.io/blog/building-with-m3-expressive
- Compose M3 1.5.0 stable：https://m3.material.io/blog/compose-material-3-is-stable
- MDC-Android 1.14.0 Release：https://github.com/material-components/material-components-android/releases/tag/1.14.0
- Getting started（Expressive 主题/样式）：https://github.com/material-components/material-components-android/blob/master/docs/getting-started.md
- Lists（ListItemRevealLayout/ListItemCardView）：https://github.com/material-components/material-components-android/blob/master/docs/components/List.md
- MDC-Android Compose-first 说明：https://m3.material.io/blog/material-is-compose-first
