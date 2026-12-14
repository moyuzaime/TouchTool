# TouchTool 界面与交互组件说明

想找按钮或核对操作结果，可以从下表跳到对应截图。红框编号与图下说明对应，点击图片可查看原图。本文适用于 261214_0013 及以后的版本。

<a name="ui-index"></a>

## 按操作查找

| 我想做什么 | 去哪里找 | 操作提示 |
|---|---|---|
| 创建任务、开关触发器 | [任务页](#tasks) | 点右下角新增任务。点卡片进蓝图，点开关只改变对应的启动入口 |
| 找撤销、重做或辅助工具 | [蓝图顶栏](#toolbar) | 屏幕较窄时看第二行或更多菜单。搜索期间先退出搜索 |
| 修改参数、跟踪连线 | [卡片与针脚](#pins) · [针脚类型图鉴](针脚类型说明.md#类型表怎么看) | 点值控件编辑，长按已连线的针脚跳到另一端 |
| 看清大任务的结构 | [平移](#pan) · [缩放](#zoom) · [整图总览](#overview) | 用「适应整图」查看全局，再定位到要编辑的卡片 |
| 筛选「获取控件信息」的输出 | [多选下拉浮层](#multi-select) · [显示类型示例](针脚类型说明.md#显示类型示例) | 勾选立即生效，清空后恢复按展开状态显示 |
| 给「查找控件」添加筛选条件 | [条件列表](#node-filter) | 选择「组合条件」并完全展开卡片，点「附加条件」编辑 |
| 测试找图、修改脚本 | [图片识别预览](#image-preview) · [脚本编辑器](#script) | 预览中的临时调整不写回卡片，脚本编辑完成后点「保存」 |
| 绑定或模拟手柄 | [配置手柄](#gamepad) · [发送手柄输入](#gamepad-send) | 前者接收实体手柄事件，后者向任务的虚拟屏发送输入 |
| 查权限与设置项 | [权限自检](#permissions) · [兼容性报告](#diagnostics) · [设置分组](#settings-groups) · [横屏布局](#landscape) | 先查缺少的权限，再按分组定位开关 |
| 查看 OCR 或 YOLO 插件 | [工具页](#tools) · [插件列表](#plugins) · [空列表](#no-plugins) | 安装插件后点刷新，点插件行查看系统应用详情 |
| 配置虚拟屏、预览或操作画面 | [建屏参数](#profile) · [应用选择](#app-picker) · [实时预览](#preview) · [可操作悬浮窗](#window) | 预览只查看画面，控制前确认标题栏显示「可操作」 |
| 托管、召回或查看屏幕状态 | [回桌面托管](#home-takeover) · [智能接管](#takeover) · [屏幕状态](#display-state) | 按屏号核对当前窗口，释放前先确认托管应用已召回 |

**相关说明**　[卡片用途与连线](卡片使用说明.md) · [针脚类型与渲染图](针脚类型说明.md) · [虚拟屏使用说明](虚拟屏使用说明.md)

**开发与维护**　[截图约定](#conventions) · [视觉规范](#visual) · [弹窗](#dialogs) · [交互规则](#rules) · [截图维护](#maintenance) · [总更新日志](../更新日志.md)

<a name="conventions"></a>

## 1. 文档约定

<a name="annotation"></a>

### 1.1 截图标注

新增或改动界面组件时，必须同步更新本页说明与对应截图。具体步骤见[截图生成与维护流程](#maintenance)。

- 红框：标出组件边界或可点击区域；
- 数字圆圈：与图片下方图例一一对应；
- 箭头：只用于表达点击/跳转方向，不单独编号；
- 标注不得遮挡按钮文字、输入值或错误提示；
- 每组图例从 1 开始，按从上到下、从左到右的顺序编号。同一操作的连续截图可以沿用上一张图的编号顺序。

原始截图放在 `docs/ui/images/src/`，带标注的成品放在 `docs/ui/images/`，标注坐标登记在 `docs/ui/annotations.json`。不要手工编辑带框的成品图。

<a name="states"></a>

### 1.2 状态与主题

- 截图默认使用浅色主题、中文界面、1440×3200 真机分辨率；
- 涉及深色主题差异的组件，另存 `*-dark.png`；
- 涉及选中/禁用/错误态的，至少补一张对应状态图；
- 截图前清理通知栏敏感信息，任务名、包名等可使用示例数据。

[↑ 返回操作索引](#ui-index)

<a name="visual"></a>

## 2. 全局视觉规范

| 项       | 规范                                                                                |
| -------- | ----------------------------------------------------------------------------------- |
| 设计体系 | Material 3，主题色由 `theme_primary` / `theme_primary_container` 等主题属性提供 |
| 圆角     | 卡片大圆角；分组行按 `rowCorner` 区分首/中/末行                                   |
| 间距     | 页面内边距、行间距、控件间距使用 `?attr/defaultPadding` / `?attr/defaultOffset` |
| 触控尺寸 | 图标按钮不小于 `?attr/iconButtonSize`，整行可点击区域不小于 48dp                  |
| 字体     | 标题 BodyLarge/TitleLarge；说明 BodySmall；按钮 LabelLarge                           |
| 选中态   | 选择组用实心主题色；开关用 Material Switch；多选用勾选框                            |
| 危险操作 | 删除、释放全部虚拟屏等必须二次确认，确认按钮使用危险语义                            |
| 错误提示 | 输入类弹窗在字段下方就地显示，不关闭弹窗；禁止只弹 Toast 后关闭                     |

<a name="theme"></a>

### 2.1 Material 3 Expressive 主题层

[<img src="ui/images/theme-expressive-settings.png" alt="设置页的主题主卡、分组标题、列表行与开关" width="396">](ui/images/theme-expressive-settings.png)

图例：

1. 页头主卡：`colorPrimary` 实心 + `colorOnPrimary` 内容；纯黑模式为黑底白字，动态取色开启时随自选色变化；
2. 分组标题：`Theme.TouchTool.SectionHeader`，`TitleSmall.Emphasized` + `colorPrimary`；
3. 列表行使用 `listItemCardViewStyle` 和 `colorSurfaceContainerHighest` 底色，组外侧圆角 20dp、相邻行圆角 8dp；
4. 开关：Material Switch，选中态使用主题主色。

主题与组件取值：

| 项         | 取值                                                                                                      |
| ---------- | --------------------------------------------------------------------------------------------------------- |
| 主题父类   | `Theme.Material3Expressive.DayNight.NoActionBar`                                                          |
| 表面层级   | 页面 `colorSurface`；列表行/任务卡 `colorSurfaceContainerHighest`；蓝图卡片 `colorSurfaceContainerLow`；蓝图与悬浮控件 `canvasControlContainer`（`colorSurfaceContainerHigh`） |
| 圆角       | 卡片 16dp；列表行按 `rowCorner` 拼首/中/末行；悬浮控件胶囊或 16dp                                          |
| 字阶       | 分组标题 `TitleSmall.Emphasized`；任务卡标题 `BodyMedium.Emphasized`；对话框标题 `TitleLarge.Emphasized`；按钮 `LabelLarge` |
| 图标按钮   | `Theme.TouchTool.IconButton*` 继承 `Widget.Material3Expressive.Button.IconButton*`，尺寸 `?attr/iconButtonSize`（36dp），内边距 `?attr/iconButtonPadding` |
| 动态取色   | Android 12+ 且用户开启时按自选色生成调色板；未开启或选纯黑时使用 `theme_*` 固定中性色板；夜间由 `values-night` 覆盖 |
| 独立窗口   | 新打开的悬浮窗、Toast、虚拟屏预览经 `ThemeUtil.wrap` 应用设置页的昼夜模式和动态取色 |
| 桌面小组件 | RemoteViews 只引用 `widget_task_*` 具体颜色资源，不依赖主题属性                                            |

[<img src="ui/images/theme-expressive-task-code.png" alt="任务代码编辑器的顶栏、工具 Chip 与编辑区" width="720">](ui/images/theme-expressive-task-code.png)

1. 顶栏：关闭图标、`TitleLarge.Emphasized` 标题与 Expressive 填充按钮「保存」；
2. 工具 Chip：Material 1.14 的 Chip 没有 Expressive 变体，统一使用 `Theme.TouchTool.Chip.Tool`（`colorSurfaceContainerHigh` 底、`colorOutlineVariant` 描边、`LabelLarge` 文字）；
3. 编辑区：`colorSurface` 底、16dp 圆角，长文本在框内滚动。

[<img src="ui/images/theme-expressive-tool.png" alt="工具页的 Expressive 工具卡" width="396">](ui/images/theme-expressive-tool.png)

1. 工具卡：72dp 高、16dp 圆角、`colorSurfaceContainerHighest` 底，标题使用 `TitleSmall.Emphasized`；
2. 复制链接：36dp 透明图标按钮，与卡片点击区域分开。

[↑ 返回操作索引](#ui-index)

<a name="tasks"></a>

## 3. 任务页

[<img src="ui/images/task-list.png" alt="任务页中仍在补齐详情的摘要卡片和已加载的任务卡片" width="720">](ui/images/task-list.png)

图例：

1. 任务搜索框：按标题或描述搜索，右侧三点为页面菜单；
2. 任务卡片：卡片主体可点击进入蓝图，右上角笔形按钮进入重命名；
3. 开关与日期：每个开始动作一个开关，关闭后该入口不触发；右下角显示任务创建日期。

要点：

- 卡片按“未分类/标签”分组，搜索期间隐藏分组标题；
- 从某个分组进入蓝图或切换到其它页面后，返回任务页仍停留在原分组；分组被删除时回退到第一个分组；
- 开关是独立点击区域，不能与整卡点击冲突；
- 打开任务页时，卡片按分组的最终顺序显示标题、描述和日期。摘要卡片出现后即可点进蓝图，也可长按选中；
- 卡片进入屏幕后，原位补齐触发器说明、开关及错误提示。详情就绪后可重命名或操作开关；
- 读取分组摘要时显示环形进度。该分组为空时显示图标、「该分类还没有任务」、说明与「导入任务」；搜索无结果时只保留搜索空态文案，不显示新建/导入提示；
- 新增任务按钮固定在右下角，使用实心主色（纯黑主题为黑底白字），避免与列表滚动冲突。

[↑ 返回操作索引](#ui-index)

<a name="blueprint"></a>

## 4. 蓝图页

<a name="toolbar"></a>

### 4.1 顶栏

| 屏幕宽度 | 第一行操作按钮 | 第二行 | 辅助工具入口 |
|---|---|---|---|
| ≥ 400dp | 7 个，宽 36dp | 无 | 顶栏 |
| 360–399dp | 7 个，宽 32dp | 无 | 顶栏 |
| 320–359dp | 搜索、运行、保存、更多 | 撤销、重做、辅助工具 | 第二行 |
| < 320dp | 搜索、运行、保存、更多 | 撤销、重做 | 更多菜单 |

[<img src="ui/images/blueprint-topbar.png" alt="蓝图顶栏" width="720">](ui/images/blueprint-topbar.png)

图例：

1. 返回 + 任务标题：标题宽度随顶栏按钮数量自适应，空间不足时省略；
2. 撤销 / 重做：纯图标按钮，无填充；无历史时降低透明度；
3. 运行、保存、辅助工具、更多：运行任务/保存任务/编辑工具/任务菜单。

要点：

- 顶栏、溢出栏、搜索框与框选工具条统一使用 `Theme.TouchTool.FloatingControlBar`：`canvasControlContainer` 底、2dp 轻阴影、胶囊圆角；不再逐个写 `colorSurface` + 5/10dp 阴影；
- **跳回按钮**只在聚焦已连线针脚后临时出现，位于撤销左侧；使用实心主题色 + 文字「跳回」，不得再使用与撤销相同的箭头图标；
- 执行链自检只沿**执行针脚**做有向图 DFS：只有真正成环时才提示「检测到执行链成环，可能重复执行」，普通数据连线或存档顺序不会触发；
- 搜索打开时隐藏标题、跳回、撤销、重做和辅助工具，第二行也会收起。关闭搜索后按当前屏幕宽度恢复布局。
- 所有图标按钮的 contentDescription 必须与动作一致，供 TalkBack 使用。

<a name="pins"></a>

### 4.2 卡片与针脚

| 遇到的情况 | 先做什么 |
|---|---|
| 找不到某个参数 | 点眼睛切到全展开，再检查「方式」或「显示类型」。[卡片使用说明](卡片使用说明.md)列出了各参数的显示条件 |
| 点了标题却不能输入 | 点标题旁的输入框、选项或拾取按钮。已连线的输入由上游供值 |
| 连线拖不上 | 检查两端是否为不同卡片的输出和输入。列表还要核对元素类型，详见[连线与填值](针脚类型说明.md#连线与填值) |
| 连线太长找不到另一端 | 长按已连线的针脚，查看对端后点顶栏「跳回」 |

[<img src="ui/images/blueprint-range-lock.png" alt="放大蓝图中的范围锁按钮" width="720">](ui/images/blueprint-range-lock.png)

1. 最小值和最大值之间的锁按钮用于切换固定值与范围。锁定时白色锁图标居中显示在填充背景上，解锁后开锁图标保持在同一位置。

[<img src="ui/images/blueprint-theme-dark.png" alt="应用强制深色时的蓝图卡片与连线" width="720">](ui/images/blueprint-theme-dark.png)

1. 深色卡片使用低层表面色，标题、针脚、值控件、坐标和普通图标读取同一个界面主题。
2. 执行端口和执行线使用表面前景色。已连线端口实心，未连线端口保留轮廓。

卡片结构：

- 标题栏：标题、眼睛（收起/半展开/全展开）、锁定、复制、删除、编辑；
- 针脚区：输入在左、输出在右，颜色区分数据类型；
- 执行端口：顶部/底部执行针脚，用于串接流程；
- 连线：从输出针脚拖到输入针脚，连线颜色跟随针脚类型。

交互：

- 点击针脚值控件进入编辑；
- **长按已连线针脚**触发连线聚焦，画布跳到对端卡片，并显示「跳回」；
- 点击针脚标题不触发值编辑，只有值控件区域响应；
- 拖动卡片/针脚与点击的触摸阈值分开，避免误触。

卡片状态色：

- 未选中：`colorSurfaceContainerLow` 底 + `colorOutlineVariant` 1dp 描边；
- 选中：`colorSecondaryContainer` 底 + `colorPrimary` 描边；
- 普通工具图标使用 `colorOnSurface`，运行角标使用 `colorTertiary` 底 + `colorOnTertiary` 文字；
- 锁定：`colorPrimaryContainer` 实心圆 + `colorOnPrimaryContainer` 图标；
- 删除预备：`colorError` 实心圆 + `colorOnError` 图标；
- 卡片被选中时不把 `activated` 传给工具按钮，按钮填充只由各自的 `setChecked` 控制。

数据针脚与连线保持类型色相，亮度随昼夜切换。网格、平移预览和导出截图使用当前蓝图主题的表面色与前景色。

<a name="pan"></a>

### 4.3 大蓝图平移

[<img src="ui/images/blueprint-pan-preview.png" alt="真机上平移大蓝图时的卡片预览" width="720">](ui/images/blueprint-pan-preview.png)

1. 已加载的卡片随画布平移，保留针脚和控件。
2. 新露出的卡片先显示标题和连线预览。松手后，视口内的卡片逐帧补齐。点按仍在预览中的卡片可优先打开它。

<a name="zoom"></a>

### 4.4 20% 编辑缩放

[<img src="ui/images/blueprint-min-zoom.png" alt="真机蓝图缩至 20% 时显示完整卡片" width="520">](ui/images/blueprint-min-zoom.png)

1. 缩放条的下限为 20%。双指继续捏合可进入整图总览。
2. 缩放停止后，视口内逐帧补齐完整卡片。标题、备注、针脚、值控件及连线随画布一起缩放，针脚可见性沿用各卡片的展开状态。

<a name="overview"></a>

### 4.5 整图总览

[<img src="ui/images/blueprint-fit-menu.png" alt="蓝图菜单中的适应整图" width="396">](ui/images/blueprint-fit-menu.png)

1. 在「更多」菜单选择「适应整图」，将当前任务的所有卡片居中放进画布。

[<img src="ui/images/blueprint-overview.png" alt="真机显示 1,001 张卡片的整图总览" width="396">](ui/images/blueprint-overview.png)

2. 总览显示卡片标题、可见针脚、常见值和连线。拖动空白处平移，点卡片放大并定位到编辑视图。

[<img src="ui/images/small-blueprint-zoom.png" alt="小蓝图缩到 20% 以下仍显示真实卡片和连线" width="720">](ui/images/small-blueprint-zoom.png)

1. 小蓝图在 20% 以下继续显示原卡片和真实连线。双指缩放时画布跟随两指中点，抬起一指后可接着平移。

[↑ 返回操作索引](#ui-index)

<a name="multi-select"></a>

## 5. 多选下拉浮层

在[获取控件信息](卡片使用说明.md#card-GET_NODE_INFO)上点「显示类型」，试着勾选「文本」和「条件」。卡片会回显这两项，已连线的输出仍然可见。[查看筛选后的整卡示例](针脚类型说明.md#显示类型示例)。

[<img src="ui/images/pin-multiselect.png" alt="针脚多选" width="396">](ui/images/pin-multiselect.png)

图例：

1. 搜索框：按标题、说明或值过滤，支持清空；
2. 选项行：整行可点击，点击即切换勾选；
3. 勾选框：选中态由方形勾选框表达。

要点：

- 普通多选（如「模板比例」）与「显示类型」共用同一套下拉浮层。
- 勾选**立即写入**针脚，不设「确定」按钮；点浮层外部关闭；
- 有选中项时底部显示「清空」；清空立即生效；
- 浮层宽度上限 240dp、最大高度 400dp，超出滚动；靠近屏幕底部时自动向上展开；
- 搜索框获得焦点时弹出输入法，关闭浮层时输入法一并收起。

<a name="image-preview"></a>

### 5.1 图片识别方式与测试预览

[查看「识别图片」的针脚与示例](卡片使用说明.md#card-FIND_IMAGE)

[<img src="ui/images/vision-custom.png" alt="识别图片的高级组合" width="396">](ui/images/vision-custom.png)

1. 点「识别方式」选择智能、标准、快速、多尺度、边缘、金字塔或高级组合。新卡默认智能识别的均衡档，旧任务保留「旧版配置」。
2. 高级组合先选算法与搜索策略，再按需多选模板比例。选择金字塔时可设层数，选择降采样时可设加速倍率。切换方式会保留原值与连线，当前方式用不到的参数不参与识别。
3. 完全展开卡片可查看识别耗时、首个命中的模板比例和未命中原因。耗时不包含截图与等待时间。

[<img src="ui/images/vision-preview.png" alt="图片目标测试预览" width="396">](ui/images/vision-preview.png)

1. 从目标图片针脚打开测试。预览沿用本地相似度和识别方式，测试时可临时切换方式。
2. 选择查找范围后在当前屏幕试识别。预览使用卡片本地值，无法读取上游运行结果。临时调整不会写回卡片。未命中时不会执行测试点击。
3. 红框标出最佳命中位置，下方依次显示相似度、识别耗时和模板比例。

[↑ 返回操作索引](#ui-index)

<a name="dialogs"></a>

## 6. 弹窗

| 操作 | 何时写入 | 退出前要检查什么 |
|---|---|---|
| [数字输入](#number)或[自定义建屏](#profile) | 校验通过并确认后 | 有错误时查看对应输入框下方的提示 |
| [脚本编辑](#script) | 点「保存」后 | 试运行只显示结果，关闭前先保存要保留的内容 |
| [手柄配置](#gamepad) | 点「保存」后 | 指定手柄时检查设备绑定和按键，长按时核对阈值 |
| [多选浮层](#multi-select) | 每次勾选或清空时 | 点外部只关闭浮层，已选内容会保留 |
| [条件列表](#node-filter) | 点「确定」后 | 点「取消」放弃本次增删和修改 |

<a name="number"></a>

### 6.1 数字输入弹窗

[<img src="ui/images/dialog-number.png" alt="数字输入弹窗" width="720">](ui/images/dialog-number.png)

图例：

1. 标题：说明当前要修改的设置项；
2. 输入框：Material 描边输入框，数字键盘，显示范围提示；
3. 底部按钮：「取消 / 应用」，应用前做范围校验。

要点：

- 输入非法时在输入框下方就地显示错误，弹窗保持打开；
- 自动聚焦并全选当前值，方便直接覆盖；
- 输入法“完成”等同点「应用」；
- `hintRes=0` 时不得调用 `setHint(0)`，避免 `Resources$NotFoundException`。

<a name="profile"></a>

### 6.2 自定义建屏参数弹窗

[<img src="ui/images/dialog-profile.png" alt="自定义建屏参数" width="520">](ui/images/dialog-profile.png)

图例：

1. 标题；
2. 宽/高/DPI 三个字段，各自带范围提示；
3. 取消/应用。

要点：

- 三个字段分别校验，错误显示在对应字段下方；
- 范围：宽高 240–7680，DPI 72–640；
- 应用后立即刷新建屏参数摘要；取消不写入。

<a name="diagnostics"></a>

### 6.3 兼容性自检报告

[<img src="ui/images/dialog-selfcheck.png" alt="兼容性自检" width="280">](ui/images/dialog-selfcheck.png)

图例：

1. 顶部显示设备、Android 版本、检测时间和通过、提醒、失败、跳过四项统计。
2. 虚拟屏预设行显示建议的档位。当前档位与建议不同时，点击旁边的「应用」可切换到建议档位。
3. 结果列表按失败、提醒、跳过、通过排序，同一等级保留检测顺序。每项都有中文状态和说明。
4. 底部的「原文」可切换到 JSON，再点「概览」返回中文报告。「复制 JSON」始终复制完整原文。

要点：

- 设置页和虚拟屏诊断页共用这个弹窗。检测期间可以关闭弹窗，完成后才可切换视图或复制。
- 内容区域可滚动，标题与底部操作保持可见。切换视图不会重复检测，原文支持选中部分文字。
- 复制不会关闭报告。应用建议只修改虚拟屏预设，其他检查项仍显示本次检测的结果。

<a name="app-picker"></a>

### 6.4 应用选择（悬浮窗）

[<img src="ui/images/window-app-picker.png" alt="窗口化应用选择" width="396">](ui/images/window-app-picker.png)

图例：

1. 标题 + 搜索框：按应用名/包名搜索；
2. 「显示系统应用」开关：默认开启；
3. 应用列表：图标 + 应用名 + 包名。

要点：

- 过滤无 Activity 的覆盖层/驱动包；
- 列表按应用名排序，同名应用用包名区分；
- 选中后关闭弹窗并打开镜像。已有任务控制屏幕时显示只读镜像；窗口取得控制后才启动所选应用。
- 不会再为悬浮窗单独建屏：同一时刻只有一块虚拟屏（标题里的「屏 #N」就是它的 displayId）。

<a name="script"></a>

### 6.5 脚本编辑器

[查看「脚本」的针脚与示例](卡片使用说明.md#card-SCRIPT)

[<img src="ui/images/dialog-script-edit.png" alt="脚本编辑器" width="320">](ui/images/dialog-script-edit.png)

图例：

1. 顶栏：「关闭 / 标题 / 保存」；保存把编辑框文本回写脚本针脚，关闭丢弃本次修改；
2. 等宽编辑区：Rhino JavaScript，支持多行、滚动与系统文本选择；
3. 操作行：「插入示例」把示例插到光标处；「试运行」执行当前文本（最多 5 秒，只读沙箱）；
4. 只读提示：试运行不能写变量、执行任务或发 POST；
5. 结果面板：返回值/错误、耗时与 `api.log` 日志；失败用错误色。

要点：

- 全屏 `AlertDialog`，`adjustResize` + 根布局高度跟随窗口可见区域，键盘弹出时编辑区自适应；
- 试运行在后台线程执行，结束回主线程刷新；关闭对话框会置取消标志，指令观察器在下一个阈值中止；
- 保存前不写针脚，取消不产生修改；保存后 `notifyValueUpdated` 刷新卡片；
- 卡内仍保留 10 行快速编辑，铅笔按钮只是本编辑器的入口；脚本针脚的标题、超时、返回值/错误输出不受影响。

<a name="gamepad"></a>

### 6.6 手柄配置弹窗

[查看「手柄输入」的针脚与示例](卡片使用说明.md#card-GAMEPAD_START)

[<img src="ui/images/dialog-gamepad.png" alt="手柄配置弹窗" width="317">](ui/images/dialog-gamepad.png)

图例：

1. 手柄范围：「任意手柄 / 指定手柄」分段按钮；指定手柄时下方显示当前绑定与「选择手柄」，没有手柄或上次绑定的手柄不在线时给出文字提示；
2. 按键摘要：当前按键的显示名、触发方式与手柄标签提示；
3. 按键列表：按面键、方向键、肩键与扳机、摇杆、系统键分组；行身份是稳定逻辑值（如 `BUTTON_SOUTH`），选中行用容器色与单选圆点，指定手柄不支持的键标「不在线」并禁用；
4. 录入与测试：「录入按键」进入捕获态（提示「请按下手柄按键」、可取消），「测试输入」只显示命中的手柄/按键/事件，不触发任务；
5. 触发方式与长按阈值：按下 / 松开 / 长按；选长按才显示阈值输入（100–5000ms，默认 500）。

要点：

- MaterialAlertDialog + XML + ViewBinding；竖屏 `layout/` 单列，横屏 `layout-land/` 双栏，滚动容器与控件 id 两套布局一致；
- 弹窗是独立 Window，用 `GamepadWindowCallback` 接管匹配的手柄按键与轴事件，关闭即释放；Activity 层保留同一入口，避免与无障碍服务重复处理同一次按键；
- 旋转时带着草稿重建弹窗（MainActivity 自己消费 `configChanges`），窗口按新方向重算宽高，不丢未保存的按键/触发方式/设备选择；
- 校验：未选按键、指定手柄但未绑定、阈值越界都在弹窗内就地提示，不写入卡片；
- 保存后才逐个针脚写回并各记一条 `PinValueCommand` 撤销命令；取消不产生修改；
- 颜色全部取 Material 语义角色（`colorSurface*`、`colorSecondaryContainer`、`colorError`、`colorOnSurfaceVariant`），浅色与深色下选中、错误、禁用态都有差异。

<a name="gamepad-send"></a>

### 6.7 发送手柄输入卡片

[查看「发送手柄输入」的针脚与示例](卡片使用说明.md#card-SEND_GAMEPAD_INPUT)

[<img src="ui/images/card-send-gamepad.png" alt="发送手柄输入卡片" width="396">](ui/images/card-send-gamepad.png)

- 入口：蓝图「系统」分组 →「发送手柄输入」，普通动作卡；用于把手柄输入送到任务当前的虚拟屏。
- 针脚：操作（点按/摇杆）、按键、X/Y（隐藏，摇杆用）、持续时间、通道（自动/虚拟手柄设备/事件注入）；输出成功、失败、失败原因，并提供独立的「失败」执行出口。
- 通道：默认注册可枚举的 UHID 虚拟手柄并按屏关联（Android 15+ 才有按屏关联）；缺少关联时按键可回退 `SOURCE_GAMEPAD` 事件注入，摇杆直接失败。任务回退主屏、虚拟屏失效或设备节点不可用时走失败出口。
- 与「手柄输入」卡联动：虚拟手柄设备名以 `TouchTool Virtual Pad` 开头，输入侧会排除它，发送输出不会回流触发手柄输入卡；事件卡新增隐藏的「按键代码」输出供日志/连线使用。
- 生命周期：同一虚拟屏复用一台虚拟手柄；任务停止、释放虚拟屏或关闭通道时释放按键并让摇杆回中。

[↑ 返回操作索引](#ui-index)

<a name="node-filter"></a>

### 6.8 条件列表

在[查找控件](卡片使用说明.md#card-FIND_NODE)中把「方式」设为「组合条件」，点眼睛按钮切到完全展开，再点「附加条件（类型=参数）」的编辑按钮。

[<img src="ui/images/dialog-node-filter.png" alt="查找控件的条件列表，示例同时要求控件可用、文本匹配确定" width="396">](ui/images/dialog-node-filter.png)

1. 点「添加条件」增加一行，默认类型为「文本」。
2. 点左侧下拉框选择条件类型。图中第一行选了「可用」，这类状态条件无需填写参数。
3. 在右侧填参数。文本、描述、ID 和类名支持正则表达式，区域按 `左,上,右,下` 填写。图中第二行用「确定」匹配控件文本。
4. 点垃圾桶删除对应行。删除全部行后点「确定」，针脚显示「无条件」，卡片仍检查固定条件。
5. 点「确定」保存，或点「取消」放弃本次编辑。已保存的各行和卡片上的固定条件必须同时满足。

[↑ 返回操作索引](#ui-index)

<a name="settings"></a>

## 7. 设置页

[<img src="ui/images/profile-chips.png" alt="设置页选择组" width="720">](ui/images/profile-chips.png)

图例：

1. 行说明：选择组展开时显示完整说明；
2. 未选中项：浅色底、深色字；
3. 选中项：主题色实心、对比色文字。

要点：

- 选择组使用等宽胶囊按钮；文字必须完整可读，不出现省略号；
- 超长选项自动缩小字号或改用短标签，详细含义放行说明；
- 选择组按钮不启用 `opticalCenterEnabled`（Material 1.14 在首次布局前会以 `Integer.MIN_VALUE` 为基准写内边距，文字被推到按钮外，背景与点击仍正常）；
- 折叠时行说明显示当前选中项文本，展开时显示完整说明；
- 开关类设置保持右侧对齐；数值类设置点击整行弹数字输入框；
- 设置页两套布局（竖屏/横屏）必须同步，增量行不能只加一套。

<a name="permissions"></a>

### 7.1 应用列表权限与必要权限自检

[<img src="ui/images/settings-app-list.png" alt="设置页应用列表权限" width="396">](ui/images/settings-app-list.png)

图例：

1. 左侧「权限自检」显示必要权限的授权进度或缺失数，点击可检查缺少的权限。
2. 右侧「兼容性自检」点击后生成兼容性概览。长按任一自检入口可查看原有说明。
3. 「通知来源」展开后可选择无障碍或通知服务。本图中选择了无障碍。
4. 「应用列表权限」显示当前状态，点击打开说明弹窗。

要点：

- 应用列表权限分两层：Android 11+ 的 `QUERY_ALL_PACKAGES` 是普通权限，安装时授予；MIUI/HyperOS、ColorOS/OriginOS 等国内 ROM 另加 `com.android.permission.GET_INSTALLED_APPS` 运行时权限，可在应用内申请；
- 行状态「已授予 / 未授予或受系统限制」；检测优先看厂商运行时权限是否授予，未定义时退回“声明 + 可见性启发式”，部分裁剪仍可能误报；
- 应用列表权限行不伪装成开关；厂商定义了运行时权限时，说明弹窗提供「立即授权」，否则只提供「去设置」；
- 授权/撤销后回到设置页会按厂商权限状态立即失效 30 秒自检缓存，行状态与自检结果同步刷新；
- 权限自检数量用 `%1$d` 动态显示（当前 5 项），新增必要权限项时无需再改文案；
- 竖屏/横屏两套 `view_setting.xml` 必须同时保留 `appListPermissionSetting`，漏一套会在旋转后空指针。

[<img src="ui/images/dialog-app-list.png" alt="应用列表权限说明" width="396">](ui/images/dialog-app-list.png)

图例：

1. 标题与用途说明；
2. 双层权限说明、系统路径与「始终允许」建议（含「仅在使用中允许」对后台任务的影响）；
3. 取消 / 去设置 / 立即授权（仅厂商定义运行时权限时出现）。

要点：

- 「立即授权」直接申请厂商 `GET_INSTALLED_APPS`；拒绝或不可用时退回厂商权限页/应用详情页；
- 「去设置」在 MIUI/HyperOS 优先打开 `APP_PERM_EDITOR`，其他 ROM 没有经过验证的厂商入口，退回应用详情页；
- 弹窗说明双层权限与系统路径，不授予不影响其余设置项。

<a name="settings-groups"></a>

### 7.2 分组与排列

「功能启用」主卡下面有六组普通设置。35 个设置项在收起时占 29 行，Android 12 以下隐藏精确定时，占 28 行。括号内是展开后可操作的子项。

| 顺序 | 分组 | 收起行数 | 设置项 |
| ---: | ---- | -----: | ------ |
| 0 | 功能启用 | 1（主卡） | 功能开关、授权与重启 |
| 1 | 权限设置 | 8 | 权限自检与兼容性自检并排、超级用户、通知来源（隐私通知）、应用列表权限、文件访问权限、精确定时、蓝牙监听、精确定位 |
| 2 | 应用设置 | 5 | 前台服务、忽略电量限制、启动与恢复（自动重启无障碍、开机自启）、自动备份、清理缓存 |
| 3 | 任务设置 | 8 | 手动执行、音量按键关闭任务、运行反馈（任务运行提示、手势轨迹、目标标记）、手势节奏、并行分支上限、任务日志（任务详细日志、任务日志重置）、虚拟屏、云端 LLM |
| 4 | 蓝图设置 | 3 | 卡片展开状态、卡片间距、小窗优化 |
| 5 | 偏好设置 | 3 | 深色模式、动态颜色、隐藏后台 |
| 6 | 系统辅助 | 2 | 显示点按操作反馈、指针位置 |

权限设置连续排列，相邻行间距为 4dp。自检双入口的上边缘和「精确定位」的下边缘使用大圆角。横屏两栏的标题都使用 `Theme.TouchTool.SectionHeader`。

「权限自检」的检测结果、「应用列表权限」的授权状态与「超级用户」「通知来源」收起时的当前选项都使用主题主色。兼容性自检、开关说明和展开后的选项说明使用次要文字色。

要点：

- 功能启用主卡固定在最上方，右侧角标按「写入安全设置」权限显示重启图标或 adb 图标；
- 版本号在「应用设置」标题右侧，点击查看应用内日志、长按查看线程运行态；
- 「通知来源」展开后，仅在 Android 15 及以上且已选择「通知服务」时显示「隐私通知」。未获得通知读取权限时跳到系统授权页，来源回到「无障碍」。
- 点击组合行标题展开或收起。多个组合可同时展开，旋转和主题重建保留展开状态。点击子项或拖动开关立即保存，其他开关状态不变。
- 「启动与恢复」「运行反馈」收起时显示已开启项或整体状态，展开时显示开启数量。「任务日志」始终分别显示详细记录和历史保留策略。
- 圆角由 `app:rowCorner` 标注：首行 `top`（顶部 20dp）、中间行 `middle`（8dp）、末行 `bottom`（底部 20dp）、单行 `single`（全部 20dp），实现在 `SettingRowCorner`；
- 「手动执行」「虚拟屏」「云端 LLM」三个入口在任务设置里，分别进入手动执行二级页、虚拟屏配置页与云端 LLM 配置弹窗；
- `SettingGuardTest` 校验横竖屏的区块归属、组内顺序、组合层级、35 个设置项的完整性与收起时的 29 行布局。

首屏的「功能启用」主卡、权限设置和开关位置见[设置页标注图](#theme)。

[<img src="ui/images/settings-app-group.png" alt="设置页应用设置分组" width="396">](ui/images/settings-app-group.png)

图例：

1. 分组标题与右侧版本号；
2. 「启动与恢复」展开时显示两个选项中已开启的数量。
3. 「自动重启无障碍」和「开机自启」各自保留原有说明弹窗。

[<img src="ui/images/settings-task-group.png" alt="设置页任务设置分组" width="396">](ui/images/settings-task-group.png)

图例：

1. 「运行反馈」的三种提示可自由组合。
2. 「任务日志」同时显示两种日志策略。
3. 「任务详细日志」关闭时，仍可独立设置「任务日志重置」。

[<img src="ui/images/settings-preference-group.png" alt="设置页蓝图设置、偏好设置与系统辅助" width="361">](ui/images/settings-preference-group.png)

图例：

1. 小窗优化：归入蓝图设置；
2. 隐藏后台：原属应用设置，迁入偏好设置；
3. 系统辅助：整组移到页面底部。

<a name="landscape"></a>

### 7.3 横屏双栏

[<img src="ui/images/settings-landscape.png" alt="横屏设置的左右两栏" width="720">](ui/images/settings-landscape.png)

图例：

1. 左栏：权限设置、应用设置、系统辅助；
2. 右栏：任务设置、蓝图设置、偏好设置。

要点：

- 横屏时功能启用主卡独占顶部整行，下面分左右两栏，两栏共用同一个 `NestedScrollView`，不做独立滚动；
- 两栏都按 `layout_weight="1"` 均分宽度，栏间距为 `?attr/defaultPadding`；
- 横屏下任务设置在首屏构建（与权限设置同屏），竖屏下它在页面中部、首帧画完再补，避免首帧在顶部插入内容把下方整块顶下去；
- 同一台设备旋转后分组归属与组内顺序与竖屏一致，`SettingGuardTest` 逐项校验。

[↑ 返回操作索引](#ui-index)

<a name="tools"></a>

## 8. 工具页与已安装插件

<a name="tool-entry"></a>

### 8.1 工具页入口

[<img src="ui/images/tools-installed-plugin.png" alt="工具页已安装插件入口" width="720">](ui/images/tools-installed-plugin.png)

图例：

1. 「已安装插件」入口：工具页第 2 行左侧卡片，点击进入插件列表；右侧链接按钮复制 `tt://open_tool?installed_plugin`。

要点：

- 入口与其它工具卡同款（图标 + 名称 + 复制链接），不额外占用悬浮窗或权限；
- 卡片顺序在「模型管理」之后、「应用信息」之前。

<a name="plugins"></a>

### 8.2 已安装插件列表

[<img src="ui/images/tools-installed-plugin-list.png" alt="已安装插件列表" width="720">](ui/images/tools-installed-plugin-list.png)

图例：

1. 插件行：应用图标、显示名称、插件类型（OCR/YOLO）与包名，整行可点，点击打开该应用在系统设置里的详情页；
2. 刷新：重新枚举插件，不离开当前页。

要点：

- 数据来源：`PackageManager` 按 `top.bogey.ocr.OcrService` 与 `top.bogey.yolo` 两个 action 查询已安装服务；同一应用声明多个服务或同时支持两种协议时只保留一条，按应用名称排序；
- 类型标签按协议显示「OCR 插件」「YOLO 插件」或「OCR / YOLO 插件」；只有声明了对应 action 的应用才出现在列表里；
- 列表页右上角与空态都提供刷新；
- 点击行用 `ACTION_APPLICATION_DETAILS_SETTINGS` + `package:<包名>` 跳转，系统没有对应页面时提示「无法打开应用详情页」；
- 页面不申请额外权限，依赖清单已有的 `<queries>` 声明与「应用列表权限」。

<a name="no-plugins"></a>

### 8.3 无插件空态

[<img src="ui/images/tools-installed-plugin-empty.png" alt="已安装插件空态" width="396">](ui/images/tools-installed-plugin-empty.png)

图例：

1. 空态图标与文案：未查询到插件时显示，说明支持的 OCR / YOLO 插件协议；
2. 刷新按钮：重新查询。

要点：

- 只有查询结果为空才显示空态；有插件时只显示列表；
- 退出重进或点刷新都会重新查询，安装/卸载插件后无需重启应用。

[↑ 返回操作索引](#ui-index)

<a name="windows"></a>

## 9. 悬浮窗与虚拟屏镜像窗口

| 标题或状态 | 触摸画面时的行为 |
|---|---|
| 实时预览 | 双指缩放预览，放大后单指平移画面 |
| 点击穿透 | 触摸传给窗口下方的应用，标题栏不显示关闭按钮 |
| 仅预览 | 可以查看虚拟屏画面，无法向虚拟屏发送点击 |
| 可操作 | 可以在取景区点按或滑动，输入按画面比例映射到虚拟屏 |

首次配置和权限要求见[虚拟屏使用说明](虚拟屏使用说明.md)。只想让应用在返回桌面后继续运行，可直接查看[回桌面时托管应用](#home-takeover)。

<a name="preview"></a>

### 实时预览

[<img src="ui/images/task-preview.png" alt="实时预览" width="286">](ui/images/task-preview.png)

1. 标题栏显示「实时预览」和屏号。拖动标题栏移动窗口。
2. 预览区按虚拟屏实际宽高等比显示，转屏或调整分辨率后，窗口随画面改变尺寸。两侧和底部各留 2 dp 边框。首帧到达前显示等待状态。双指可缩放画面，放大后可单指平移。
3. 点关闭按钮结束预览，按钮触控区为 48 × 48 dp。

[<img src="ui/images/task-preview-passthrough.png" alt="点击穿透模式的标题栏" width="464">](ui/images/task-preview-passthrough.png)

4. 开启点击穿透时，标题栏高度从 48 dp 降到 42 dp，显示「点击穿透」和屏号。关闭按钮隐藏，触摸传给下方应用。

<a name="window"></a>

### 可操作悬浮窗

[<img src="ui/images/windowed-app.png" alt="窗口化虚拟屏" width="295">](ui/images/windowed-app.png)

1. 独立标题栏显示应用名称、屏号与「可操作」状态。只读镜像显示「仅预览」。
2. 色调填充关闭按钮归还窗口租约。拖动标题栏可移动窗口。
3. 取景区保持虚拟屏比例。有控制权时可在画面内点按或滑动。

两个窗口都使用项目的 Material 3 Expressive 主题。`ThemeUtil.wrap` 在悬浮窗 inflate 之前套用与 Activity 相同的主题覆盖和动态取色，避免页面是自选色、悬浮窗还停在固定黑/紫。手动释放时关闭悬浮窗，任务按销毁策略关闭屏幕后只读镜像随屏关闭。系统移除屏或通道断开时，可操作悬浮窗会尝试改绑。

<a name="home-takeover"></a>

### 回桌面时托管应用

[查看「回桌面时托管应用」的针脚与示例](卡片使用说明.md#card-HOME_TAKEOVER)

[<img src="ui/images/home-takeover-card.png" alt="回桌面托管与手动召回蓝图" width="396">](ui/images/home-takeover-card.png)

1. 在主屏运行的蓝图中添加「退出应用时执行」，选择抖音，开启触发器。
2. 在「应用」组添加「回桌面时托管应用」。连接两张卡的执行针脚，再把「触发界面」接到「应用或界面」。操作选「托管到虚拟屏」，等待默认 800 毫秒。直接返回桌面并保持片刻即可触发。
3. 点桌面原图标可在支持的系统上取回原任务。也可以另接「手动执行」，把同一张卡的操作设为「召回主屏」，指定抖音。示例中打开蓝图点 ▶ 即可召回。

[下载抖音示例任务](examples/douyin-home-card.tt) · [查看蓝图原图](examples/douyin-home-card.png)

[<img src="ui/images/managed-release.png" alt="释放前召回" width="720">](ui/images/managed-release.png)

1. 在「设置 → 任务设置 → 虚拟屏」点「释放所有虚拟屏」并确认，会先尝试召回蓝图托管的应用。无法确认召回时中止释放。其他虚拟屏上的应用会随屏关闭。

<a name="takeover"></a>

### 智能接管

[<img src="ui/images/smart-takeover.png" alt="智能接管设置" width="396">](ui/images/smart-takeover.png)

1. 「离开应用后自动移回虚拟屏」适用于切到其他应用或返回桌面。开启后可调整等待时间，默认 1 秒。等待期间切回原应用会取消本次移回。
2. 「目标应用进入小窗后自动移回」仅作用于当前任务的原窗口。开启后默认等待 2 秒，小窗边界变化会重新计时。两个开关默认关闭，各自保留 0～10 秒的设置。
3. 「主屏占用超时」从主屏占用开始计时，默认 10 分钟，设为 0 可取消超时限制。

[<img src="ui/images/takeover-badge.png" alt="手动执行悬浮窗的接管角标" width="630">](ui/images/takeover-badge.png)

1. 角标位于运行按钮上方，显示主屏使用、移回倒计时、正在移回、等待画面和恢复状态。点击倒计时会提前复查，窗口仍符合条件才移回。点击「继续」可跳过主屏占用等待。搬移和画面确认期间不可跳过。

移回失败或反复回到主屏时，点击「重试」重新核对目标窗口。已手动暂停的任务仍需手动继续。

<a name="display-state"></a>

### 虚拟屏状态

[<img src="ui/images/display-pool-status.png" alt="虚拟屏设置状态" width="720">](ui/images/display-pool-status.png)

1. 状态行只读。显示屏号、实际分辨率、DPI、控制状态及系统屏数量；没有活屏时显示空闲状态。

[↑ 返回操作索引](#ui-index)

<a name="rules"></a>

## 10. 交互规则清单

- **即时生效**：开关、选择组、多选浮层、搜索过滤；
- **确认生效**：数字/自定义参数弹窗、删除/释放确认、脚本编辑器的「保存」；
- **长按**：长按已连线针脚可聚焦对端，长按可排序的动态针脚整行可拖动换位。固定针脚不能拖动。
- **错误处理**：输入类就地报错并保留弹窗；脚本试运行错误显示在结果面板；系统能力不可用时说明原因并给出替代入口；
- **状态可见**：选中/勾选/禁用/运行中/失败原因必须有视觉差异，不能只靠日志；
- **无障碍**：图标按钮必须有 contentDescription；纯装饰图标 importantForAccessibility=no。

[↑ 返回操作索引](#ui-index)

<a name="maintenance"></a>

## 11. 截图生成与维护流程

<a name="files"></a>

### 11.1 目录与命名

```
docs/UI组件说明.md                 本文档
docs/ui/annotations.json           截图裁切与红框坐标
docs/ui/images/src/*.png           原始截图（不直接被文档引用）
docs/ui/images/*.png               带编号标注的成品
tools/docs/annotate_ui.py          标注生成脚本
```

命名使用小写短横线，按“页面-组件[-状态]”命名，例如 `blueprint-topbar.png`、`pin-multiselect.png`、`dialog-number-error.png`。

<a name="annotate"></a>

### 11.2 新增/修改一张截图

1. 真机截图：`adb -s <serial> exec-out screencap -p > capture.png`；
2. 把原图放入 `docs/ui/images/src/`，覆盖同名文件；
3. 在 `docs/ui/annotations.json` 增加/修改条目：
   - `source`：原始文件名；
   - `out`：成品文件名；
   - `crop`：`[x, y, width, height]`，只保留组件区域；
   - `boxes`：按 `n` 编号的 `x/y/w/h`；
4. 运行 `python tools/docs/annotate_ui.py` 重新生成成品；
5. 运行 `python tools/docs/annotate_ui.py --check` 检查源图/成品是否齐全；
6. 在本文对应章节更新图例编号与说明，确认图片路径可访问。

<a name="checklist"></a>

### 11.3 UI 改动检查清单

提交 UI 改动前逐项确认：

- [ ] 本文对应章节已更新（组件行为、状态、限制）；
- [ ] 截图已重拍或确认旧图仍准确；
- [ ] 图例编号与图内红框一致；
- [ ] 按钮文字完整、无截断，图标未被裁剪；
- [ ] 错误态/空态/禁用态至少覆盖一种；
- [ ] 深色主题或横屏布局有差异时补充说明；
- [ ] `python tools/docs/annotate_ui.py --check` 通过；
- [ ] 构建与单测通过，并真机验证交互。

<a name="review"></a>

### 11.4 审批与提交

- UI 相关 PR 必须包含文档/截图改动，或明确说明“为什么不需要改文档”；
- 提交信息使用 `feat(ui): ...` / `fix(ui): ...`，正文列出受影响的组件；
- 评审人重点检查：截图与代码是否一致、按钮是否完整、是否误用确认/即时生效规则。

[↑ 返回操作索引](#ui-index)

<a name="history"></a>

## 12. 变更记录

后续变更统一记录在[总更新日志](../更新日志.md)。

<details>
<summary>查看早期界面版本记录</summary>

| 日期       | 版本        | 变更                                                                                                                                                |
| ---------- | ----------- | --------------------------------------------------------------------------------------------------------------------------------------------------- |
| 2026-12-09 | 初版        | 建立任务页、蓝图顶栏、针脚多选、输入/报告弹窗、设置选择组、窗口化悬浮窗的说明与截图                                                                 |
| 2026-12-10 | 261210_0048 | 设置页新增「应用列表权限」行与说明弹窗；权限自检改为 5 项、数量动态；补设置页截图与图例                                                             |
| 2026-12-10 | 261210_0142 | 脚本卡新增全屏编辑器（等宽、示例、只读试运行、结果面板）与脚本针脚铅笔入口；补截图与图例                                                            |
| 2026-12-11 | 261211_0    | 悬浮窗改为镜像当前唯一虚拟屏（不再单独建屏），标题带 `屏 #displayId`、点按按比例反算注入；应用选择弹窗文案同步                                        |
| 2026-12-10 | 261210_2202 | 底部三个 Tab 页改为常驻（切页只做显示切换，不再重建视图），首次进入先出骨架再滑入；设置页「权限设置」「任务设置」两组改为首帧后补齐；视觉与截图不变 |
| 2026-12-11 | 261211_2103 | 工具页新增「已安装插件」入口与二级列表页：按 `top.bogey.ocr.OcrService` 枚举插件应用、点击跳系统应用详情、空态与刷新；补三张截图与图例 |
| 2026-12-11 | 261211_2133 | 「已安装插件」支持 YOLO 插件协议：按 `top.bogey.yolo` 补充枚举、列表显示 OCR/YOLO 类型标签并合并同包多协议；空态文案改为 OCR / YOLO，更新列表与空态截图 |
| 2026-12-14 | 261214_0103 | 新增「手柄输入」事件卡与「配置手柄」弹窗：设备范围、分组按键列表、录入/测试、触发方式与长按阈值；竖屏单列、横屏双栏并支持旋转保留草稿，补截图与图例 |
| 2026-12-14 | 261214_0208 | 新增「发送手柄输入」执行卡：操作/按键/摇杆/持续时间/通道、成功/失败/失败原因与失败出口；优先可枚举 UHID 虚拟手柄并按屏关联，事件注入作为兼容通道，补卡片渲染图 |
| 2026-12-12 | 261212_1802 | 应用列表权限支持国内 ROM 的 `GET_INSTALLED_APPS` 运行时申请：说明弹窗增加「立即授权」，权限自检项也走运行时申请；授权/撤销后自检缓存按厂商权限状态失效，更新弹窗截图与图例 |
| 2026-12-14 | 261214_0013 | 完成 Material 3 Expressive 剩余迁移：中性表面层级与昼夜色板、Expressive 图标按钮/按钮组/卡片、分组标题字阶、工具卡、任务空态与主色 FAB、蓝图卡片与浮起控件状态色、任务代码 Chip、悬浮窗统一动态取色与 RemoteViews 小组件配色；补三张主题截图 |
| 2026-12-14 | 261214_0334 | 设置页重排为六组（权限设置、应用设置、任务设置、蓝图设置、偏好设置、系统辅助），跨组迁移自动重启无障碍/开机自启/手动执行/小窗优化/隐藏后台；横屏双栏同步，权限设置改为首屏构建；补应用设置、任务设置、偏好与系统辅助、横屏四张截图与图例 |

</details>
