# 功能改动说明

本分支在 TouchTool 原版基础上做了两类改动：

1. **移植**：从「点击助手 M」（mod 版）反编译结果里按功能逐个重写进项目，不是直接搬运反编译代码。
2. **新增/改造**：在移植基础上继续做的交互、动效与稳定性改进。

每项都标注了代码位置；移植项另附「与原版差异」。

---

## 一、移植自 mod 版的功能

### 1. 日期「今天」按钮

- 位置：`app/src/main/java/top/bogey/touch_tool/ui/blueprint/pin_widget/PinWidgetNumber.java`
- 行为：日期类型的数字针脚在键盘旁多一个「今」按钮，点击填入今天的日期。
- 与原版差异：mod 使用 `MaterialDatePicker.todayInUtcMilliseconds()`（UTC 零点），这里改为取本机日期再换算到当天零点，避免时区造成日期偏移。

### 2. 受限设置引导

- 位置：`ui/setting/SettingView.java`、`res/menu/menu_setting.xml`
- 行为：设置页菜单新增「授予受限设置」，选中后弹出可直接执行的命令：
  `appops set <包名> ACCESS_RESTRICTED_SETTINGS allow`
- 背景：Android 13+ 上通过非商店渠道安装的 app 会被限制开启无障碍服务，需要手动解除。

### 3. 数学公式编辑与常用函数

- 位置：`ui/blueprint/selecter/select_edit_text/SelectEditTextDialog.java`、`PinWidgetString.java`、`res/values/string_array.xml`
- 行为：字符串针脚在「自动」子类型下进入表达式编辑时，编辑框下方显示一组常用函数与运算符，点击插入到光标处；编辑框高度跟随可视区域，输入内容中的换行会被去掉。
- 与原版差异：函数与说明文案统一由 `string_array` 的 `math_expression_functions` 维护。

### 4. 图片识别的范围与复制区域

- 位置：`ui/blueprint/picker/ImagePickerPreview.java`、`res/layout/float_picker_image_preview.xml`、`ui/blueprint/pin/PinView.java`
- 行为：
  - 识别范围可在「全屏 / 区域」之间切换，选区域时进入框选流程；
  - 支持把框选的区域直接复制成一个 `PinArea` 针脚（`PinView.copyPinValue()`）；
  - 显示识别相似度标记。
- 与原版差异：复制区域按钮放在底部按钮组内。

### 5. 连线跳转与跳回

- 位置：`ui/blueprint/CardLayoutView.java`（`focusPinLink()`、`jumpBack()`）、`ui/blueprint/BlueprintView.java`（`jumpBackButton`）
- 行为：点击有连线的针脚时，跳转到对端卡片并居中选中；顶栏出现「跳回」按钮，可返回上一次跳转的位置。
- 与原版差异：用「选中并居中」表达跳转结果，不额外绘制临时连线标记。

### 6. 蓝图辅助工具

- 位置：`CardLayoutView`（缩放、四边跳转、结果计数）、`res/layout/popup_blueprint_menu.xml` 的「辅助工具」开关（任务菜单后改卡片弹窗，见第 45 条）
- 行为：
  - **缩放条**：显示当前缩放比例，可拖动调整；
  - **四边跳转**：把画布快速移到最左 / 最上 / 最右 / 最下边界；
  - **结果计数**：搜索时在顶栏显示命中的卡片数量。

### 7. 卡片组暂存（移植基础功能）

- 位置：`CardLayoutView` 的暂存组区块、`res/layout/view_blueprint.xml`
- 行为：把选中的若干卡片存为一个「组」；组以面板形式列出，点击可聚焦并高亮组内卡片，也可把组移到视图中心或删除。

---

## 二、新增与改造

### 1. 暂存组命名

- 新建组时按卡片位置排序（先 y 后 x）取第一张：有备注用备注（`Action.getDescription()`），没有备注用卡片名（`Action.getTitle()`），超过 16 字截断加省略号。
- 长按组列表行可改名。

### 2. 暂存组持久化

- 新增：`bean/save/SavedCardGroup.java`（组模型：名称 + 动作 id 集合）、`bean/save/SavedGroupSaver.java`（存储）
- 按**任务 id** 存进独立 MMKV（`SAVED_GROUP_DB`）。
- 由于不写入任务数据，暂存组**不随 `.tt` 导出**，属于视图书签。
- 增、删、改名、清空以及卡片被删除后都会回写。

### 3. 暂存组面板与入口

- 面板：宽度固定 176dp，展开/收起带淡入与位移，当前组用圆角底色高亮，点画布任意位置可收起。
- 底栏常驻入口：只要存在暂存组，底部常驻工具栏最右侧就显示入口按钮；无暂存组时不显示。长按入口可清空全部组（有确认框）。
- 高亮与选中态区分：
  - 选中态：卡片外沿虚线（primary 色）；
  - 组高亮：卡片内侧实线（tertiary 色，内缩 3dp）；
  - 组高亮只叠加描边，不改写卡片自身的底色与描边，避免与选中样式互相覆盖。

### 4. 分享

- 位置：`ui/tool/task_manager/ExportTaskDialog.java`、`utils/AppUtil.java`（`shareImage` / `shareText`）、`bean/action/system/ShareToAction.java`
- 行为：导出与分享统一走 `Intent.createChooser` 系统分享面板；MIME 修正为 `application/octet-stream`（`.tt`）、`image/jpeg`、`text/plain`。
- 说明：`.tt` 在分享面板里显示为未知类型图标，是自定义文件类型的必然结果。

### 8. 任务菜单：上游弹出菜单 + 「辅助工具」开关

- 位置：`ui/blueprint/BlueprintView.java`（`showTaskMenu()`）、`res/layout/popup_blueprint_menu.xml`
- 早期沿用上游的 `PopupMenu`（打开任务日志、记录日志细节、任务截图），本项目只多一项可勾选的「辅助工具」，控制方向盘/缩放条的显隐；后改为卡片弹窗（PopupWindow + 行布局，见第 45 条），并新增「任务代码」「卡片代码」入口（见第 51–56 条）。
- 「任务截图」仍走本项目的流式导出（`showTaskCapture()`），预览、保存、分享流程见第 9 节。

### 9. 任务截图：按原始尺寸流式导出

- 位置：`ui/blueprint/BlueprintView.java`（`showTaskCapture()` / `showCapturePreview()`）、`ui/blueprint/CardLayoutView.java`（`prepareTaskCapture()` / `drawCaptureBand()` / `restoreTaskCapture()`）、`utils/PngStreamWriter.java`、`utils/AppUtil.java`（`writePictureFile` / `shareImageFile`）
- 原来是「一次性 new 出整张 Bitmap + 缩放上限 4096」：图一大就 OOM，且分辨率被压到 4096。
- 改为按原始比例（`scale = 1`）分带渲染、流式写 PNG：每带只在内存里放「宽 × 单带高」的位图，带宽按 32MB 预算自动换算，因此尺寸不再受内存限制（实测 29289×7854、约 2.3 亿像素导出正常，旧实现会先压到 4096 以内）。
- 导出区域 = 卡片包围盒 ∪ 所有连线的路径包围盒（`Path.computeBounds`），再留 2 格边距：连线是贝塞尔曲线、会弯出卡片范围，只按卡片包围盒留边会被裁。
- 绘制时不再把区域左上角写进 `offsetX/offsetY`：卡片坐标本身就在内容坐标系里，对齐统一交给 `drawCaptureBand` 的 `translate`；两处都加偏移会让内容整体错位、右/下边缘被切。
- 导出期间卡片不必在视口内，全部临时置 `needDraw = true` 后逐带绘制。
- `PngStreamWriter` 自行拼 PNG 结构：IHDR 固定 RGBA8，逐行 None 过滤后喂给 `Deflater`，按 256KB 攒成连续的 IDAT 块，最后写 IEND；CRC 按块计算。
- 线程分工：`prepareTaskCapture()` 与 `restoreTaskCapture()` 会改卡片布局，必须在 UI 线程执行；后台线程只做画布渲染与编码（直接调 `updateCardsPos()` 会抛 CalledFromWrongThreadException，这点已在实现中规避）。
- 生成期间显示「正在按原始尺寸生成截图…」，完成后用 `inSampleSize` 采样解码出预览（不整张解码），保存与分享都用原始 PNG 文件：`AppUtil.writePictureFile` 按 `image/png` 写入相册，`AppUtil.shareImageFile` 走 FileProvider + `createChooser`。
- 预览下方显示原始像素尺寸；比例不符时 `fitCenter` 留边，不拉伸。

### 10. 界面动效统一

- 新增 `utils/AnimUtil.java`：统一的「淡入淡出 + 轻微位移」显隐动画（180ms）。
- 蓝图底部两条工具栏（常驻 / 选中）改为**串行**切换：旧的完全收走后再浮出新的，避免交叉淡入时重叠成一块；串行切换带序号，连续切换时只有最后一次生效，避免先前排队的回调把底栏切回去。CardLayoutView 框选过程中批量改选中、结束后只刷新一次工具栏。
- 任务列表长按进入选择模式时：添加按钮下沉收走，选择工具栏再浮起；退出时反向。
- 搜索栏与搜索选项从上方落下展开、收回。
- 画布新卡片淡入并轻微放大，删除时先淡出再移除。
- 任务列表增加逐项入场动画（`res/anim/layout_enter.xml`）。
- 进入选择模式时底部导航栏**立即**隐藏，避免其 `GONE` 引起容器重排、导致选择工具栏先落在旧位置再下滑。

### 12. 「控件是否存在」增加控件输出

- 位置：`bean/action/node/IsNodeExistAction.java`
- 行为：卡片末尾新增输出针脚「控件」，命中时输出找到的 `NodeInfo`，未命中输出空；布尔结果针脚保持不变。
- 输出取本次命中的第一个控件（文本/ID/类名/描述模式取首个匹配项，路径文本模式取首条路径结果）。
- 另新增输出针脚「控件列表」（PinList<PinNode>），输出本次命中的全部控件；路径模式只能命中单个控件，该针脚在此模式下隐藏。
- 针脚追加在声明末尾，老任务经 `reAddPins` 自动补齐，不影响已有连线。

### 13. 设置页右上角菜单改为卡片弹窗

- 位置：`ui/setting/SettingView.java`、`res/layout/popup_setting_menu.xml`、`res/menu/menu_setting.xml`
- 行为：工具栏只留一个「更多」按钮，点击弹出卡片式菜单（帮助文档、视频教程、设置自动开启录屏、设置允许受限设置），每行带图标，帮助类与设置类之间加分隔线。
- 替代系统 PopupMenu：系统菜单无法控制行高、内边距与图标，字体放大时特别松散。
- 菜单宽度按内容自适应；末尾新增「日志」入口，原先只能点版本文本才能打开应用内日志。

### 14. 「图片是否存在」增加区域与相似度输出

- 位置：`bean/action/image/IsImageExistAction.java`
- 行为：新增两个输出针脚——「区域」输出目标图片在原图中的位置（原图坐标，含区域裁剪偏移），「匹配相似度」输出实际相似度（0~100）；未命中时区域为空、相似度为 0。
- 实现改用 `DisplayUtil.matchTemplateResult`，与「查找图片」共用同一套结果。

### 15. 控件信息面板补齐更多属性

- 位置：`ui/custom/float_view/NodeInfoFloatView.java`、`res/values/string_array.xml`（`node_info_type`）
- 行为：在原有的类名/ID/路径/文本/描述/序号/可点击/可见/区域/大小/父节点/子节点之外，新增包名、可长按、可滚动、可获得焦点、可编辑、已选中、已勾选、已聚焦、是否启用、提示文本、层级深度、支持操作数、窗口ID、输入类型。
- 取值直接来自 `AccessibilityNodeInfo`；存档节点（无实时 node 对象）这些项输出空。

### 16. 「获取控件信息」补齐输出针脚

- 位置：`bean/action/node/GetNodeInfoAction.java`、`res/values/task_strings.xml`
- 行为：在原有类名/控件ID/文本/描述/区域/是否可用/是否可见/控件身份之外，新增包名、可长按、可滚动、可获得焦点、可编辑、已选中、已勾选、已聚焦、是否启用、提示文本、层级深度、支持操作数、窗口ID、输入类型、同级序号、子节点数共 16 个输出针脚。
- 这些属性直接读 `AccessibilityNodeInfo`，存档节点（无实时 node）时布尔为 false、数值为 0、文本为空。

### 17. 悬浮窗「点了没反应」修复

- 位置：`utils/float_window_manager/FloatWindow.java`、`FloatWindowHelper.java`、`ui/tool/ToolView.java`
- 原因：无障碍服务被系统停用后单例仍在，`addView` 抛 `BadTokenException`（token null is not valid），而窗口注册表里已留下同名 tag，之后每次 `show()` 都因 tag 已存在直接返回，表现为永久无响应。
- 修复：`show()` 检查记录对应的窗口是否真的添加成功（`addFailed`），失效则清理后重建；工具页入口改为要求 `isConnected()`；加窗口失败时弹提示并把异常写入「日志 → 异常」。
- 建议：安装、强停或清理后台后，进系统设置把无障碍服务关一次再开，避免系统保持「已崩溃」状态。

### 18. 悬浮窗三项优化

- 事件日志开关：`MainAccessibilityService` 不再逐条拼 `event.toString()`，改由 `SettingSaver.APP_LOG_EVENT` 控制，日志弹窗顶部可开关。
- 窗口位置持久化：`FloatWindow` 按 tag 把拖动后的位置存进 `SettingSaver.FLOAT_WINDOW_LOCATION`，打开时恢复，进程重启不丢。
- 延时任务清理：`ToastFloatView`、`KeepAliveFloatView`、`PlayFloatView` 的 `dismiss()` 先 `removeCallbacksAndMessages(null)`。

### 19. 悬浮窗复用与重复点击反馈

- `FloatWindowHelper` 关闭窗口时先把内容视图从容器摘掉，视图可以再次挂载复用。
- 应用信息、任务日志改为 `showTool(context)` 复用同一实例（弱引用缓存，Activity 重建后自动重建）。
- 窗口已在屏幕上时再次打开会提示「窗口已打开」，不再静默无反应。
- 注：第 28 条起整体回退为上游行为（移除实例复用与「窗口已打开」提示）。

### 20. 悬浮窗层级管理

- `FloatWindow` 增加 `setLevel(int)`：数值大的窗口在上层。
- 显示新窗口后，把层级更高的已开窗口重新加入以置顶，避免被后开的低层级窗口盖住。
- 层级约定：选择器（选控件/颜色/区域）100，标记区域 70，日志/应用信息/控件信息 60，播放条 30，其余默认 0。
- 注：第 28 条起已回退——`setLevel` 与层级约定全部移除，窗口层级回到上游实现。

### 21. 收起后的悬浮窗显示功能图标

- 任务日志、应用信息、控件信息三个可收起窗口，收起时按钮图标改为各自功能图标（`icon_note_stack` / `icon_apps` / `icon_widgets`），不再统一显示放大图标。
- 展开后仍显示收起图标 `icon_zoom_in_map`，点击可再次收起。

### 22. 修复取色/选控件空指针

- 位置：`ui/blueprint/picker/FullScreenPicker.java`、`ColorPicker.java`
- 原因：`screenInfo` 在 `onShow()` 里延迟 300ms 初始化，而窗口加上后可能立刻绘制，`ColorPicker.dispatchDraw` 取 `screenInfo.getScreenShot()` 时空指针；服务不在时更会直接为空。
- 修复：`show()` 里先检查服务并同步准备好 `screenInfo`；绘制与取色路径全部加空判断；延迟初始化处再兜一次服务为空则关窗。

### 23. 「控件是否存在」「查找控件」增加查找方式

- 位置：`bean/action/node/IsNodeExistAction.java`、`FindNodeAction.java`、`res/values/string_array.xml`（`find_node_type`）
- 新增 5 种：坐标（命中当前位置最上层控件）、区域（区域内可用控件）、全部控件、可点击控件、可编辑控件。
- 坐标模式只命中单个控件，卡片新增「位置」输入针脚，同时隐藏控件列表输出；其余新方式都输出列表。
- 查找控件在超时重试前会清空结果列表，避免重复累加。

### 24. 合并重复卡片（第二步）

- **布尔四张 → 条件组合**：`BooleanAndAction` 改造为可切换「与/或」并支持「短路」，隐藏 任意条件达成/短路任意/短路所有。
- **数值比较三张 → 数值比较**：`NumberResultAction` 增加比较方式（大于/小于/等于/大于等于/小于等于/不等于），隐藏 数值比较 < 与 数值比较 =。
- 被合并的旧卡片类、枚举与映射已一并删除（无老任务包袱）。
- 同时删除「获取区域内控件」「关闭所有贴图」两个动作类及其枚举与映射。
- 删除清单：NumberLessAction、NumberEqualAction、BooleanOrAction、BooleanOrShortCircuitAction、BooleanAndShortCircuitAction、GetNodesInAreaAction、StickCloseAllAction，以及 ActionType 中对应枚举。
- 同时清理这些卡片对应的 17 条无用文案。
- 全量扫描（1011 条字符串定义，含 Manifest 引用）后再删除 51 条无引用文案；保留 13 条「未实现功能」文案备用（自动重启无障碍、开机自启、重启服务、缓存清理等）。

### 25. 设置菜单新增「重启无障碍服务」

- 位置：`ui/setting/SettingView.java`、`utils/AppUtil.java`、`res/layout/popup_setting_menu.xml`、`AndroidManifest.xml`
- 行为：菜单点击后通过 `WRITE_SECURE_SETTINGS` 把本服务从已启用列表摘掉再写回，触发系统重新拉起；成功后提示「重启中」并回填启用状态，失败则提示并跳转系统无障碍设置。
- 需 adb 或 root 授予 `WRITE_SECURE_SETTINGS`（`appops` 或 `pm grant`），否则走手动引导。

### 26. 设置菜单补齐无障碍相关功能

- **自动重启无障碍**：开关开启后，App 回到前台时若服务未连接，自动通过安全设置重绑（`MainActivity.onResume`）。
- **开机自启**：开关开启后由 `BootReceiver` 在开机广播时拉起界面并重绑服务（需 `RECEIVE_BOOT_COMPLETED`）。
- 重启服务入口改为先弹说明确认；两个开关首次开启时显示对应说明文案。
- 日志弹窗标题显示当前条数，清空按钮文案改「清理」。

### 27. 日志支持长按复制与导出

- 日志列表长按任意条目复制「时间 分类 标签 内容」。
- 日志弹窗新增「导出日志」，走系统文件保存框写成 UTF-8 的 txt。

### 28. 选择器与预览窗保持官方行为

- `utils/float_window_manager/`、`ui/blueprint/picker/`、`float_picker_node_preview.xml` 回到 origin/master；移除窗口 `setLevel` 与实例复用。
- 预览卡与选择器都是普通悬浮窗：选择器显示时框架 `hideAll` 隐藏预览卡，关闭时 `showLast` 恢复。
- 本工程还有保活窗、播放条等窗口，它们关闭时同样触发 `showLast`，可能让预览卡提前出现；业务层不再干预窗口显隐。
- 尝试过的「选择期间隐藏预览卡」方案（hide / dismiss / 轮询 / 延迟隐藏 / 收起成圆点）全部回退。
- 保留修复：取色器 `screenInfo` 为空导致的崩溃；补回官方引用的 `picker_image_offset` 文案。

### 29. 文件操作卡片

- 位置：`bean/action/file/`，独立分组「文件」（`ActionGroupType.FILE`，标签排在最后）。
- 共 10 张：读取文件、读取一行、读取所有行、写入文件、编辑行、删除文件、文件是否存在、列出目录、复制文件、创建。
- 读取类为计算动作；写入、编辑、删除、创建、复制为执行动作；路径与文本按 UTF-8 处理。
- 写入/创建自动补父目录，删除文件夹递归删除，行号从 1 开始。
- 合并：写入文件含「写入方式（覆盖/追加）」；创建含「类型（文件/文件夹）」；编辑行含「操作（写入/替换/删除）」。
- 依赖「所有文件访问权限」才能读写 `/sdcard` 任意路径（Android 11+ 的 `WRITE_EXTERNAL_STORAGE` 无效）。

### 30. 文件访问权限入口

- Manifest 增加 `MANAGE_EXTERNAL_STORAGE`；`AppUtil.hasAllFilesAccess()` / `requestAllFilesAccess()` 负责查询与跳转系统授权页。
- 设置页「权限设置」分区新增布尔开关：开关只反映系统授权状态，应用无法自行授予或撤销，点击统一跳系统页，返回时在 `onResume` 同步。

### 31. 设置弹窗整理

- 字号由 `BodyLarge` 降到 `BodyMedium`(14sp)；带开关的行改为 `match_parent`，文本单行省略、开关右对齐，不再被裁切。
- 删除重复的「文件访问权限」与「重启无障碍服务」入口（后者在主界面「功能启用」卡片已有）。
### 35. 合并 mod 261110 的新改动

- 图片预览：恢复识别范围（全屏/区域、框选、复制区域），新增「粘贴区域」，从针脚剪贴板取 PinArea 作为识别范围。
- 蓝图缩放条改为竖向 ZoomBarView（0~1 对应缩放 0.2~2.0），旧滑块隐藏；新增 canvasControl 主题色属性。
- 蓝图新增方向盘 SteeringWheelView：中心点切换「跳边界 / 平移画布」，四向操作；CardLayoutView 增加 panBy。
- 暂存组按钮新增数量角标 savedGroupBadge，随暂存组变化刷新。

---

## 三、数据与兼容

| 项 | 说明 |
|---|---|
| 新增 MMKV | `SAVED_GROUP_DB`，键为任务 id，值为暂存组的 JSON |
| 日志数据 | `LogInfo` 仅新增 `transient` 字段，不参与序列化，旧日志可直接读取 |
| 任务文件 | `.tt` 格式未变；暂存组不写入任务数据 |
| 分享 | MIME 变化不影响既有文件内容 |

---

## 四、已知差异与待验证

- 暂存组高亮形状与 mod 不同：mod 在卡片外围画虚线框，这里用内侧实线，以与选中态区分。
- 日期「今天」使用本地日期，mod 为 UTC。
- 动效、手势、悬浮窗这类行为无法靠构建验证，需真机确认。
- 日志窗口的展开状态在增量插入下得以保留；但若某条通知丢失，嵌套项可能要在下次展开或重新打开时才出现（500ms 轮询只兜底根节点）。
- 文件操作卡片依赖「所有文件访问权限」：未授权时读写 `/sdcard` 任意路径会失败，未单独提示，可在「设置 → 权限设置 → 文件访问权限」跳系统页授权。
- HTTP/UDP 节点依赖网络环境，未在真机验证（UDP 接收依赖 `UdpReceiverService` 前台服务常驻，个别 ROM 后台管控可能拦截）。
- 双指手势（捏合/旋转/双指滑动）与轨迹动画依赖无障碍手势通道，部分 ROM 对多指 `dispatchGesture` 支持受限，需真机确认；「双指手势」卡片的手势时长与缩放/旋转参数已按规格实现，旋转正角度为顺时针。
- 「查找并点击」「读取屏幕文本」「导出 UI 树」依赖无障碍树，界面使用 Canvas 自绘或无障碍树为空时结果可能为空（读取屏幕文本此时回退截图 OCR）。

---

## 附录：本分支提交

```
fix(share): 分享统一走系统分享面板并修正 MIME 类型
feat(port): 移植 mod 版的日期「今天」按钮与受限设置引导
feat(port): 移植 mod 版的数学公式全屏编辑与常用函数插入
feat(port): 移植 mod 版的图片识别范围与复制区域
feat(port): 移植 mod 版的蓝图辅助工具（缩放条、四边跳转、结果计数）
feat(port): 移植 mod 版的卡片组暂存
feat(port): 移植 mod 版的连线跳转与跳回
Merge branch 'fix/share-chooser-mime' into feat/port-mod-tools
feat(port): 卡片组暂存按钮移入底部卡片工具栏
feat(port): 优化卡片组暂存交互
feat(port): 优化卡片组暂存面板的观感
feat(port): 卡片组暂存支持命名、持久化与虚线高亮
feat(port): 新建卡片组时用卡片备注作为默认名
feat(port): 区分卡片组高亮与选中态
feat(port): 底栏常驻暂存入口
feat(port): 底栏暂存入口支持长按清空
feat(port): 统一界面显隐动画，减少割裂感
feat(port): 工具栏切换改为串行动画
fix(port): 修复工具栏首次显示时先出现在错误位置再下滑
fix(port): 修复选择工具栏先出现在旧位置再下滑
feat(port): 任务日志改为实时显示
fix(port): 日志运行中即可见
feat(port): 日志窗口改为逐条增量插入
fix(port): 日志不再无条件跳到底部
feat(port): 展开或折叠日志节点后暂停自动跟随
feat(port): 日志窗口空搜索时上下箭头在展开块内跳转
feat(port): 日志上下箭头按当前所在层跳转
feat(port): 日志上箭头改为跳转到展开节点
docs: 补充移植与新增功能说明
feat(port): 整理任务日志悬浮窗的布局
feat(port): 日志搜索选项收进展开条并修复缩放失效
fix(port): 缩放手柄回到悬浮窗右下角并恢复缩放
fix(port): 折叠后不再残留缩放手柄
feat(port): 任务菜单改为带图标与开关的对话框
feat(port): 任务菜单改为贴近右上角的弹出面板
feat(port): 重做任务截图预览窗口
feat(port): 任务截图改为按原始尺寸流式导出 PNG
fix(port): 修复框选后底栏回退，并放宽截图导出留边
fix(port): 修复任务截图被裁切
docs: 修正任务截图导出区域与偏移的说明
feat(port): 控件是否存在新增控件输出针脚
feat(port): 控件是否存在新增控件列表输出针脚
fix(port): 工具页悬浮窗在服务未就绪时给出提示
fix(port): 无障碍服务关键回调加异常兜底
feat(port): 设置页菜单改为卡片弹窗
fix(port): 更多按钮图标改为跟随主题色
fix(port): 设置菜单宽度自适应并增加日志入口
feat(port): 图片是否存在增加区域与匹配相似度输出
docs: 补充图片是否存在输出针脚说明
feat(port): 控件信息面板补齐更多属性
feat(port): 获取控件信息补齐输出针脚
fix(port): 修复悬浮窗点了没反应的残留 tag 问题
perf(port): 悬浮窗事件日志开关、位置持久化与延时任务清理
perf(port): 工具窗口复用实例并提示重复打开
feat(port): 悬浮窗增加层级管理
feat(port): 收起后的悬浮窗显示功能图标
fix(port): 修复取色器屏幕信息为空导致的崩溃
feat(port): 控件是否存在与查找控件增加查找方式
feat(port): 收敛重复动作入口
feat(port): 合并布尔与数值比较卡片
chore(port): 删除已合并的旧动作类
chore(port): 清理已删除动作的无用文案
chore(port): 全量清理无引用字符串
feat(port): 设置菜单新增重启无障碍服务
feat(port): 实现自动重启无障碍与开机自启
feat(port): 选择时隐藏预览悬浮窗
fix(port): 选择时销毁预览窗而非隐藏
fix(port): 修复窗口销毁后闪回
chore(port): 预览窗重新显示时记录调用栈
feat(port): 日志支持长按复制与导出
fix(port): 选择器还开着时不提前显示预览窗
feat(port): 选择器选完立即关闭
fix(port): 选择器先关闭再回调结果
fix(port): NodePicker 先关闭再回调
feat(port): 选择期间关闭控件预览窗，选择器关闭后恢复
feat(port): 控件信息工具改为先进选择器再出预览卡
feat(port): 预览卡在用隐藏代替销毁，选择器关闭后恢复
fix(port): 预览卡延迟隐藏，避开入场动画覆盖
tune(port): 预览卡隐藏延迟改为 500ms
feat(port): 控件预览卡支持收起成小圆点
fix(port): 选择器截屏期间隐藏控件预览卡
chore(port): hide 时记录注册表内容用于定位预览卡未隐藏
fix(port): 预览卡改由选择回调恢复，去掉轮询
fix(port): 选择器打开期间持续压制控件预览卡
feat(port): 新增 7 个文件操作卡片
feat(port): 文件动作独立分组
feat(port): 文件操作支持所有文件访问权限
feat(port): 文件访问权限并入权限设置区
feat(port): 文件访问权限改为布尔开关
fix(port): 设置弹窗移除残留文件权限行并修正开关溢出
style(port): 设置弹窗菜单字号调小
refactor(port): 移除设置弹窗里重复的重启无障碍入口
fix(port): 文件访问权限开关只反映系统状态
feat(port): 文件卡片补充读取行/删除行/建文件/建目录
feat(port): 文件卡片新增写入指定行与替换指定行
refactor(port): 文件卡片合并为 10 张
fix(thread): 并行卡超时收尾与分支启动失败计数
fix(thread): 取消排队中的运行时也触发收尾
fix(thread): 取消异步句柄时清理父运行的子集合
fix(thread): 暂停/恢复统一传播到子分支
fix(log): 日志节点 children 并发写保护
perf(thread): 等待异步分支改用完成信号
perf(thread): 线程命名、空闲回收与池容量
feat(thread): 每任务分支上限
feat(thread): 运行态指标与调试页
feat(thread): 分支进度角标与停止宽限提示
perf(thread): 并行卡记录提交耗时，超时口径可判断
docs: 补充多线程收尾与调度的改动说明
fix(thread): 收尾回调只触发一次，并行分支计数不被日志异常卡住
fix(thread): 收敛并发早停、等待退出与分支上限默认值
fix(thread): setFuture 补登 future 时的取消与收尾
fix(thread): 收尾回调去重判定，等待信号缓存到运行上
docs: 补充并行超时语义与分支上限默认值说明
perf(thread): 并行卡统计日志写明结束原因
fix(setting): 清理缓存多选列表越界崩溃，并去掉分享到多出的线程选项
feat(blueprint): 任务菜单改为与设置页同款卡片弹窗
feat(setting): 系统辅助开关一键开启点按反馈与指针位置
fix(setting): 系统辅助无超级用户时兜底，横屏设置页补缺失行
feat(setting): 自动重启无障碍与开机自启移到权限设置
feat(theme): 默认主色调改为黑色
feat(node): 获取控件信息默认收起扩展属性
feat(p1): 基础使能节点组——HTTP 请求、UDP 收发、双指手势、定位点击、屏幕内容读取
feat(variable): 变量变化开始动作与魔法文本试点
feat(task): 任务级前置约束——条件模型、评估器与运行入口
feat(normal): 阻塞式选择对话框节点
feat(network): 本地 HTTP 服务器开始动作与响应节点
feat(start): 倒计时与日出日落开始动作
feat(system): 系统设置动作（20 高频设置项，API/Shell 通道）
feat(ui): 任务触发磁贴
feat(start): 传感器与音量键开始动作（MonitorService 事件类开始动作）
feat(ui): 可拖动悬浮按钮（点击弹任务列表执行）
feat(start): Logcat 日志关键字开始动作
feat(notification): 通知回复与按钮交互动作
feat(ai): 云端 LLM 节点
feat(record): UI 序列录制回放（最小可用版，点击+间隔）
feat(ui): RemoteViews 任务小部件（与磁贴共享任务配置）
feat(ui): 边缘抽屉（手柄 + 任务列表/变量值面板）
docs: 全部卡片使用说明（用途/针脚/示例 + 代码位置链接）
docs: 卡片渲染图与文档站「卡片说明」入口
docs: 卡片渲染图缩放到 640px 宽，文档内不再满页显示
docs: 卡片渲染图再缩到 480px 宽
docs: 删除「核心特色」段落（卡片使用说明已覆盖）
docs: 脱敏本机路径（构建环境文档、运行脚本、压测报告）
docs: 删除 README 自动化动作分类表格（卡片使用说明已覆盖）
fix(docs): 渲染图补回针脚颜色（真机重渲染 211 张）
fix(docs): 卡片说明渲染图补回针脚颜色（前台服务 480 原生渲染）
fix(docs): 修好卡片渲染图上下针脚文字缺失
feat(blueprint): 撤销重做、顶栏自适应与卡片加载重构
feat(setting): 云端 LLM 一站式配置与 Key 加密
docs: 移除已回退的日志改造条目
docs: 补充任务测试的任务代码参照说明
feat(blueprint): 卡片分组细化与阻塞式选择入逻辑组
fix(pin): 变量变化卡片的监听变量可选
fix(log): 限制 logcat 轮询输出，修复 OOM
feat(blueprint): 变量选择后直接返回蓝图
feat(ui): 移除前置约束、边缘抽屉与悬浮按钮三项功能
feat(port): AutoJs6 移植 Phase 1 落地
docs(agents): 补充动作注册、针脚插入、文档基线与 shell 会话约定
feat(port): AutoJs6 移植 Phase 2（事件总线/WebSocket/传感器/流式 shell/OCR 参数/输入校验）
feat(port): AutoJs6 移植 Phase 3+4（节点自动化/native 第二轮/工程加固/生态入口）
feat(port): 补做 A8 颜色距离算法集并补强契约测试
docs(port): 整理 AutoJs6 移植遗留条目与完善方案
docs(port): 重整移植方案为单一事实源（v2）
feat(port): 移植方案收口——补强项与 P3 立项全部落地
docs(cards): 更新卡片使用说明——补齐 18 张新卡与 7 处针脚变更
docs(plan): 方案文档按章节自动切分到 docs/plan/
```

## 36. 线程卡片：加锁 / 解锁 / 原子累加

- 新增 `MutexLockAction`：按「锁名」互斥，支持超时；拿不到锁走「失败」分支，输出「是否拿到锁」
- 新增 `MutexUnlockAction`：释放同名的锁，与加锁配对
- 新增 `AtomicAddAction`：跨并行分支安全累加，输出累加后的值
- 共享结构集中在 `utils/thread/MutexUtil`：锁、计数器、以及按任务运行维度的持锁登记
- 任务结束时统一释放该次运行持有的锁，避免分支异常退出后死锁
## 37. 线程卡片：异步执行 / 等待完成 / 取消子任务

- `AsyncAction`：把「异步」针脚后面的动作放到独立线程启动，主流程继续；输出短句柄
- `AwaitAsyncAction`：按句柄等待结束（留空等待本次运行的全部异步分支），支持超时，输出「是否超时」
- `CancelAsyncAction`：按句柄结束（留空结束全部），输出是否成功
- `AsyncUtil` 维护句柄登记与父子关系；父运行结束时自动收掉尚未结束的异步分支
## 38. 并行执行卡的日志与针脚整理

- 分支日志实时写入：去掉内部运行强制缓存，分支动作日志带 `[分支名]` 前缀直接进日志库
- 内部分支运行不再清空任务日志（只有主运行清空），避免并发启动互相抹掉
- 分支名存在动作的 `branchNames` 列表并回填针脚，编辑后立即保存任务
- 新建并行卡只有「完成」出口，分支由「添加执行」生成；继承的 outPin 已从卡面移除
- 蓝图顶栏新增「运行」按钮，直接执行当前任务的手动开始动作
## 39. 日志悬浮窗（本轮）

- 浮窗结构对齐上游：外层 filled 卡片 + 内层 `?attr/colorSurface` 卡片承载列表，去掉阴影
- 动态取色：直接使用传入 Context 的主题（Activity 已含动态色/自定义色），不再二次 `wrapContextIfAvailable` 覆盖用户选色
- 日志存储：GUID 作 key + `order` 顺序表，读取按 uid 遍历，修复「日志加载失败」
- 父子关系：`LogInfo` 新增 `parentLogUid`，内容行也能实时嵌套；重建时缺 children 的条目自动补挂
- 稳定性：`pop` 判空；回退会截断日志栈的 20ms 全局拦截，只对计算日志去重

### 已知问题

- 并行分支内的「输出日志」在同一毫秒会记录两条（渲染层按「时间+actionId」去重仍无法合并，说明两条 actionId 不同）
- 定位方法：`LogSaver.addLog` 打印 `actionId + 调用栈`，对比两次写入的来源
## 40. 蓝图里的任务日志入口与日志浮窗回退为上游

- 入口：蓝图顶栏不再单独放「日志」按钮，任务日志统一从「⋯ → 打开任务日志」进；「记录日志细节」回到上游的可勾选菜单项（切换任务的 `FLAG_DEBUG` 并保存，仅顶层任务可见）。
- 浮窗：`ui/tool/log/LogFloatView`、`LogFloatViewAdapter`、`res/layout/float_log.xml` 与上游完全一致，日志实时显示、上下箭头与布局整理等日志改造均已回退。
- 保留：任务菜单里本项目的「辅助工具」开关，以及任务截图的流式导出。

## 41. 并行执行的分支日志挂回并行节点

- 位置：`bean/action/logic/ParallelExecuteAction.java`、`service/TaskRunnable.java`（新增 `getCurrentLogInfo()`）
- 问题：分支 runnable 的日志在 `onFinish` 里才落盘，此时主流程可能已经走完并行卡、日志栈已清空，`runnable.addLog()` 于是把分支写成新的根节点——日志窗口里表现为并行节点没有子项、分支条目跑到同级甚至根级，顺序也乱。
- 改动：执行并行卡时先取当前日志节点作为容器，分支结束时把分支日志节点直接挂到它下面并补写一次父节点；容器为空（未开细节日志）时仍走原来的 `addLog()`。
- 结果：结构回到上游那种 `循环 → 并行执行 → 并行执行(分支) → 条件循环/输出日志` 的嵌套。

## 42. 日志浮窗收起后的按钮图标

- 位置：`ui/tool/log/LogFloatView.java`
- 收起成单个圆按钮时图标改为 `icon_note_stack`（与「任务日志」入口一致），不再用通用的 `icon_zoom_out_map`；和「应用信息」收起用 `icon_apps`、「控件信息」收起用 `icon_widgets` 的做法统一。
- 展开后图标仍回到 `icon_zoom_in_map`。

## 43. 任务执行期的多线程收尾与调度

- 位置：`bean/action/logic/ParallelExecuteAction.java`、`bean/action/thread/AsyncAction.java`、`AwaitAsyncAction.java`、`CancelAsyncAction.java`、`service/TaskRunnable.java`、`service/MainAccessibilityService.java`、`utils/ThreadUtil.java`、`utils/thread/AsyncUtil.java`、`MutexUtil.java`、`BranchLimiter.java`、`BranchMonitor.java`、`TaskThreadPoolExecutor.java`、`bean/other/log/LogInfo.java`、`bean/save/log/LogSaver.java`
- 超时收尾：并行卡在 `latch` 返回后停掉仍在跑的分支，再给 200ms 宽限；超时/提前完成/任务停止后，分支不会再被当成还在正常执行，分支日志挂回并行节点而不是升到根级（忽略中断的动作仍可能再执行一小段，属尽力而为）。
- 未启动计数：`runTask` 返回 `null`（池满/服务不可用/达分支上限）时计入「未启动」并推进计数，不再每次运行都等满超时，也不再出现对 `null` 调 `stop()` 的空指针。
- 排队中取消：`TaskRunnable` 新增 `finishOnce()` 统一收尾出口；取消还没开始的任务时由 `stop()` 补一次 `onFinish`，并行 `latch`、异步句柄、分支名额都能归零。已在跑的任务仍走 `run()` 的 `finally`，不会提前触发。收尾时先把监听从集合摘掉再回调，补挂在已收尾运行上的监听只补一次；并行分支的日志挂载失败也照样推进计数。
- 完成数：按实际完成的分支数判断（原实现会提前一个分支触发），达成后只停一次其余分支；结果针脚按是否达成赋值。提交期间就达成时，循环结束再补一次早停，避免后提交的分支白跑。
- 异步等待：`AwaitAsync` 改用 `TaskRunnable.getDone()` / `getStopSignal()` 与 `AsyncUtil.awaitAll()`，去掉 50ms 轮询；子被停止或取消时立即退出，不会卡在不可中断的动作上；取消句柄时同步清理父运行的子集合，`size(parent)` 能真正归零。
- 暂停传播：`runTask(task, startAction, listener, parent)` 在分支提交成功后给父运行挂暂停桥接，父运行暂停/恢复时同步传给分支，并行卡与异步卡语义一致，删掉并行卡里重复的实现。
- 分支上限：`BranchLimiter` 按任务运行统计在跑的分支数，超过上限的分支按「未启动」处理（不阻塞等名额，避免与子分支互等）。默认「不限制」，设置-任务设置可选 4/8/16/32；选上限后并行、异步与嵌套分支共用同一名额；任务池同步调到 48 线程 / 32 队列。
- 线程命名：池线程 `tt-aux-N` / `tt-pool-N`，运行期线程名 `tt-task-标题` / `tt-branch-标题`，结束后还原；核心线程允许超时回收。
- 可观测性：线程池活跃/排队/拒绝/排队等待、异步句柄、锁与计数器汇总到「设置 → 长按版本号 → 线程状态」弹窗；并行卡写「启动/完成/未启动/停止/结果（超时/任务停止/达成完成数）+ 提交/总用时」，异步卡记句柄、运行时长与取消原因。
- 日志并发：`LogInfo.children` 与 `LogSaver` 监听集合改为并发安全，分支线程挂子节点与主线程重写父节点不再互相丢项。
- 体验：蓝图里并行/异步卡右上角显示「运行中 N」；根运行停止 200ms 后仍有分支未收尾时记一条「强制放弃 N 个分支」。
- 边界：并行卡超时设为 0 表示一直等；分支停止是协作式的，忽略中断的动作只能靠停止任务收场。
- 待真机验证：超时收尾后的日志树结构、开启分支上限后现有任务是否够用、卡片角标位置（顶部针脚多的卡片可能与角标重叠）。

## 44. 清理缓存对话框崩溃与「分享到」多出的线程选项

- 位置：`ui/setting/SettingView.java`、`res/values/string_array.xml`
- 崩溃：`R.array.cache_dir_name` 里多了一项「线程」（线程分组那笔提交顺带加的），与 `SettingView` 实际清理的三个缓存目录（log/task/document）数量对不上。`setMultiChoiceItems` 的条目与勾选数组长度不一致，AppCompat 在多选列表测量时按条目下标取勾选状态，`AlertController$AlertParams$1.getView` 越界崩溃（`length=3; index=3`），打开「清理缓存」必现。
- 处理：删掉多余的「线程」；对话框的条目、勾选、文件数组统一按两个列表的较短长度构造，长度不一致时记一条日志，以后再加名字也不会崩。
- 「分享到」：`R.array.share_type` 同样被加了「线程」，但 `ShareToAction` 只按 index 0（文字）/1（文件）分发，选第三项会发出没有 type 的 SEND intent；已删除该项。
- 旧数据：`PinSingleSelect.getIndex()` 找不到原值时回落到 0（文字），旧任务里误选过的「线程」不会再走空 intent。

## 45. 蓝图任务菜单改为卡片弹窗

- 位置：`ui/blueprint/BlueprintView.java`、`res/layout/popup_blueprint_menu.xml`（替换 `res/menu/menu_blueprint.xml`）
- 蓝图顶栏「⋯」不再用系统 `PopupMenu`，改成与设置页右上角菜单同款的卡片弹窗：圆角卡片、带图标的「任务日志 / 任务截图」行、分隔线，以及「记录日志细节 / 辅助工具」开关行（原来是对勾菜单项）。
- 行为不变：任务日志打开根任务的日志浮窗；记录日志细节只对顶层任务显示、勾选后保存任务；任务截图与辅助工具保持原逻辑。开关行的整行点击也能切换。
- 弹窗内容宽 200dp，开关行的长文字不会被压成省略号。

## 46. 系统辅助：一键开关点按反馈与指针位置

- 位置：`ui/setting/SettingView.java`、`res/layout/view_setting.xml`、`res/layout-land/view_setting.xml`、`res/values/strings.xml`
- 设置页在「应用设置」与「权限设置/任务设置」之间新增「系统辅助」分组，两项开关对应系统「开发者选项」里的「显示点按操作反馈」与「指针位置」；开关状态直接读 `Settings.System` 的 `show_touches` / `pointer_location`。
- 有 Root/Shizuku 时一键执行 `settings put system <key> 0/1` 并回读系统状态，Toast 提示已开启/已关闭；没有超级用户时回滚开关，弹窗给出可复制的 adb 命令。
- 回到设置页（`onResume`）会重新同步两个开关，避免与系统设置里改过的状态不一致。
- 没有超级用户时的兜底：`ShizukuSuperUser.init()` 在 Shizuku 没运行时会立即回报失败（此前一直等不到回调，开关会停在点击后的假状态），另外按钮点击后 3 秒没有结果也会按失败弹出命令框。
- 真机验证：Root 模式下开关一次生效（`show_touches` / `pointer_location` 都变成 1，顶部出现指针坐标叠层），关闭后恢复 0；「不启用」模式下点击只弹出可复制命令的对话框，开关回滚。

## 47. 横屏设置页缺少行导致的空指针崩溃

- 位置：`res/layout-land/view_setting.xml`
- 原因：设置页有两套布局，`SettingView` 用 `ViewSettingBinding` 绑定所有行；横屏布局一直缺少 `fileAccessSwitch`（上游就有）和 `branchLimitSelect`（线程分组时只加到了竖屏），横屏创建页面时对应字段为 null，`onCreateView` 直接空指针崩溃。
- 处理：横屏布局补上「文件访问权限」与「并行分支上限」两行，位置与竖屏一致。
- 真机验证：强制横屏启动后进入设置页不再崩溃，两行都能正常显示与操作；竖屏不受影响。
- 待真机验证：横屏下其它行的功能性（本次只确认渲染与绑定正常）。

## 48. 自动重启无障碍与开机自启移到权限设置

- 位置：`ui/setting/SettingView.java`、`res/layout/popup_setting_menu.xml`、`res/layout/view_setting.xml`、`res/layout-land/view_setting.xml`
- 设置页右上角菜单里的两个开关行（自动重启无障碍、开机自启）移到设置页「权限设置」分组末尾，竖屏/横屏布局同步加了对应行；菜单只剩帮助文档、视频教程、录屏/受限设置命令与日志入口。
- 行为不变：仍读写 `SettingSaver.APP_AUTO_RESTART_SERVICE` / `APP_AUTO_START`，开启时弹原来的说明对话框；控件换成与其它行一致的 `SettingWidgetSwitch`，整行可点。
- 真机验证：两行在权限设置里显示、切换正常，开启弹原说明框；重启应用后状态保持开启；⋯ 菜单不再出现这两项。

## 49. 默认主色调改为黑色

- 位置：`res/values/colors.xml`、`res/values-night/colors.xml`、`res/values/themes.xml`、`bean/save/setting/special/DynamicColor.java`、`res/values/strings.xml`
- `Theme.TouchTool` 直接覆盖 Material3 的 primary/secondary/tertiary 三组颜色：浅色模式是纯黑主色（白字、浅灰容器），夜间模式换成浅灰主色，避免黑底上看不清。
- 动态颜色：默认「纯黑」不再套壁纸/动态取色（Material 的黑色种子会退回默认紫色），直接用上面这套固定黑白配色；自选其它颜色仍按原有动态取色逻辑走。
- 设置页「动态颜色」说明改为「开启后应用将使用自选颜色作为主色调（点击此处自选颜色，默认纯黑）」。
- 真机验证：浅色模式功能启用卡片、开关、按钮、选中态均为黑色；切「总是开启」深色模式后主色变浅灰、文字可读；恢复「跟随系统」回到黑色。

## 50. 获取控件信息卡默认半展开，扩展属性收进全展开

- 位置：`bean/action/node/GetNodeInfoAction.java`、`res/values/task_strings.xml`
- 不再加额外开关，直接用卡片眼睛按钮的三态：不展开只留已连线针脚；半展开显示 控件 / 类名 / 控件ID / 文本 / 描述 / 区域 / 是否可用 / 是否可见 / 控件身份 9 个；全展开显示全部 24 个。
- 16 个扩展属性针脚标记 `hide`，只在全展开或已连线时显示；新建卡片跟随全局「卡片展开状态」设置（全展开就全展开、半展开只显示常用），老卡片保留自己保存的展开状态。
- 顺带把上游标了 `hide` 的 控件ID / 描述 / 是否可用 / 是否可见 / 控件身份 改成半展开也显示，半展开的常用集合与改造前一致。
- 真机验证：新建卡片跟随全局「全展开」显示 24 个输出；点眼睛切到半展开是 8 个输出 + 控件输入，状态随卡片保存。

## 51. 任务代码：把动作清单当 JSON 文本编辑

- 位置：`ui/blueprint/code/TaskCode.java`、`ui/blueprint/code/TaskCodeDialog.java`、`res/layout/dialog_task_code.xml`、`res/layout/popup_blueprint_menu.xml`、`ui/blueprint/BlueprintView.java`、`utils/GsonUtil.java`、`res/values/strings.xml`
- 任务菜单新增「任务代码」：把当前任务的动作清单（`ActionManager.actions`）缩进成 JSON 放进编辑框，等宽字体、可滚动、窗口铺满，右上「格式化」按钮按 JSON 重新缩进。
- 保存时先整体校验再替换：JSON 语法、最外层必须是动作数组、动作 `type` 必须已注册、动作与针脚 id 全局唯一、针脚必须有 `value`、连线必须指向存在的针脚且两端方向相反并互相写回。校验全部通过才清空旧动作、写入重新反序列化的动作；任何一步失败任务保持原样，红字提示到第几个动作。
- 反序列化后再核对一次针脚 id：文本里有而动作没接受的（类不匹配会被静默丢弃）、动作补出来的默认针脚，都按失败处理；针脚连线也要与文本一致，避免静默丢数据。文本自带 `uid`/`id`，复用存档格式，动作类里非 transient 的字段（如 `ShowTextAction.size`）一并保留。
- 保存成功后按解析结果重载画布（`CardLayoutView.setTask`）并落盘，Toast 提示「任务代码已应用」；`GsonUtil` 拆出 `builder()`，新增 `prettyGson` 与 `toPrettyJson()` 供缩进输出。
- 真机验证：6 张卡的任务 dump 出来 796 行；把第一个动作的 `expandType` 改成 `NONE` 保存后卡片收成三态里的不展开，改回 `FULL` 后恢复；在文本里多插一个 `[` 再保存，红字提示 `JSON 语法错误：End of input at line 796 column 2 path $[1]`，任务与画布不变；强杀应用重进，任务卡片与针脚值都在。
- 已知限制：本节的文本只含动作清单，不含任务标题、标签与变量（整任务版本见第 52 节）；图片针脚的值是 base64，会整段出现在文本里。

## 52. 任务代码覆盖整任务：标题、标签、变量、子任务

- 位置：`ui/blueprint/code/TaskCode.java`、`ui/blueprint/code/TaskCodeDialog.java`、`res/layout/dialog_task_code.xml`、`ui/blueprint/BlueprintView.java`
- 文本从「动作数组」改成任务对象：`id`（只读，必须与当前任务一致）、`title`、`description`、`flag`、`tags`、`variables`（变量存档 JSON，按 id 复用）、`tasks`（同结构的子任务数组）、`actions`（原有动作清单）；子任务逐层展开，全树任务与变量 id 唯一。
- 回写就地生效：标题/描述/标记直接 set，动作整体替换，变量与子任务按 id 匹配复用原对象（保住 uid 与外部引用）、文本里没有的移除，新子任务用文本 id 新建后挂到父任务上。
- 保存前先按整棵树解析校验并构造结果，任何一处失败（缺 id、任务/变量 id 重复、根任务 id 被改、动作/针脚/连线问题）都不改动任务；子任务里的错误带「子任务 xxx 里：」前缀，仍按第一个动作的序号定位。
- 变量 JSON 不含 `uid`（按 id 复用原对象，改 uid 不生效）；空动作数组合法，可直接清空任务的动作。
- 弹窗体验：编辑区最小 16 行、长文本铺满窗口，关掉点击外部关闭（取消与返回键仍可退出），避免长文本误触丢失。
- 真机验证：任务的 `flag` 由 0 改 1 保存后，任务菜单「记录日志细节」开关变为开启，改回 0 后恢复；带一个 STRING 变量的任务保存后变量 id 与值不变；新建空任务里把 `"tasks": []` 改成含一个空子任务的对象，保存后重开文本能看到该子任务；改根任务 id 保存时红字提示「顶层任务的 id 必须保持 …」，任务与画布不变；测试用的临时任务已删除。

## 53. 任务代码工具条：标题、描述、标记、标签、变量、子任务、动作

- 位置：`res/layout/dialog_task_code.xml`、`ui/blueprint/code/TaskCodeDialog.java`、`ui/blueprint/code/TaskCodeActionPicker.java`、`ui/blueprint/code/TaskCode.java`、`res/layout/dialog_task_code_action.xml`、`res/layout/item_task_code_action.xml`、`res/values/strings.xml`、`res/values/string_array.xml`
- 编辑框上方加一行横向滚动的 Chip：标题 / 描述 / 标记 / 标签 │ 变量 / 子任务 / 动作；按钮只改编辑框里的 JSON 文本（`parseDocument` → 改 JsonObject → `writeDocument`），不碰任务对象，保存时仍走 `TaskCode.apply` 的整树校验与回写，取消即整体丢弃。
- 标题/描述：`AppUtil.showEditDialog` 输入后写 `title`/`description`；标记：勾选「记录日志细节」，按 `Task.FLAG_DEBUG` 位写 `flag`（保留其它位）；标签：多选 `TagSaver` 已有标签写 `tags`，没有标签时 Toast 提示。
- 变量：列出文本里的变量，可新建（文本 / 数字 / 整数 / 布尔 / 列表（文本） / 字典（文本 → 文本）六种默认值）、重命名、删除；新建项由 `new Variable(Pin…)` 序列化生成并去掉 uid。
- 子任务：列出文本里的子任务，可新建（空任务模板 + uuid）、重命名、删除；删除时整棵子树一起从文本移除，保存后随任务生效。
- 动作：带搜索/拼音过滤的动作选择器（按标题排序，标题里的 `%s` 占位符在列表里去掉）；选中后用 `ActionInfo.getClazz().getConstructor().newInstance()` 生成默认动作再序列化，`pos` 接在现有动作最大坐标后 40 格，避免叠卡。不复用 `SelectActionDialog`：它的「新建变量/新建任务」会直接改运行中的任务并落盘。
- 按钮生成的文本若与动作针脚结构对不上，保存时仍会被「针脚与文本不一致」拦下；文本语法错误时点按钮会用红字报错且不改文本。
- 真机验证：在空任务上依次用按钮把标题改 `btncheck2`、描述 `desc`、标记置 1、加变量 v1（改名 v2、再删除）、加子任务 sub1、插入「延时」动作；保存后画布标题与延时卡片正确，重开文本能看到子任务与动作、变量已删；测试用任务已删除。

## 54. 任务代码期 2：变量类型、动作管理、子任务局部编辑

- 位置：`ui/blueprint/code/TaskCodeDialog.java`、`ui/blueprint/code/TaskCodeVariableEditor.java`、`res/layout/dialog_task_code_variable.xml`、`ui/blueprint/code/TaskCode.java`、`res/values/strings.xml`
- 变量：变量列表里「编辑变量类型」打开编辑框，可改名称、类型（单独 / 列表 / 字典）与列表元素、字典键/值类型；用 `Variable.setType` / `setPinInfo` / `setKeyPinInfo` / `setValuePinInfo` 按变量自身逻辑改类型并重置值，再序列化回文本（去掉 uid）。类型选项来自 `PinInfo.getCustomPinInfoMap()`，单独/列表/字典来自 `R.array.pin_simple_type`。
- 动作：动作 Chip 变成两项——「插入动作…」仍是模板选择器；「管理动作…」按坐标列出现有动作，单项可「上移 / 下移 / 删除」。上下移交换两张卡的 `pos`（画布按坐标排序，改数组顺序无效）；删除会同时清掉其它针脚里指向该动作/针脚的连线，避免保存时被连线校验拦下。
- 动作标题不可改：基类 `Action.getTitle()` 直接返回 `ActionInfo` 的标题，只有「执行任务 / 获取变量 / 设置变量 / 获取或设置变量」四类会读自定义 title，所以管理面板只提供移动与删除。
- 子任务：子任务列表新增「编辑子任务代码」，把该子树当临时任务单独打开同一个代码编辑器；保存时 `TaskCode.validateDocument()` 用临时 `Task` 跑一遍 `apply` 校验并 `dumpTask` 规范化后回传，合并回上层文本；上层保存时再整体校验一次。
- 真机验证：临时任务上把变量 v1 改成列表（元素文本）；新建子任务 sub1 后用局部编辑改成 sub2；插入两个「延时」后在管理动作里上移一个、删除一个；保存后画布只剩一张延时卡，重开文本看到变量 LIST、子任务 sub2、动作 1 个；测试任务已删除。

## 55. 卡片代码快捷跳转

- 位置：`ui/blueprint/code/TaskCodeDialog.java`、`res/layout/dialog_task_code.xml`、`res/layout/popup_blueprint_menu.xml`、`ui/blueprint/BlueprintView.java`、`res/values/strings.xml`
- 任务菜单新增「卡片代码」：先按坐标顺序列出当前任务的卡片，选一张后打开任务代码并直接滚到该卡片的代码段（`TaskCodeDialog.show(...focusActionId...)`）。
- 编辑框工具条新增「定位」Chip：列出文本里的卡片，选中后滚到对应代码并选中整段 JSON。
- 「管理动作」的单项菜单新增「定位到代码」，与上面走同一个 `jumpToActionId`。
- 定位算法：不能直接 `indexOf(动作id)`，因为连线的值里也有动作 id；先找形如 `"id": "<id>"` 的键，再从该位置扫描花括号（跳过字符串）取包含它的最小对象范围，选中范围起点并滚动到可视区上方约 1/3。
- 真机验证：在 12 张卡的任务上，从任务菜单「卡片代码」选「并行执行」打开即停在该卡片的代码段；编辑器里「定位」选最后一个「延时」，滚动到 `VALUE_AREA 300/300` 与 `pos 29,143` 所在的延时卡片；只选中/滚动，不改文本，取消后任务不变。

## 56. 任务代码改为全屏，工具条增加文本编辑

- 位置：`res/layout/dialog_task_code.xml`、`ui/blueprint/code/TaskCodeDialog.java`、`res/values/strings.xml`
- 全屏：改成无标题的 AlertDialog + 自绘顶栏（关闭 / 标题 / 保存），窗口铺满并把对话框背景换成 surface，去掉圆角与固定按钮条；标题栏显示「任务代码 / 子任务代码」。
- 工具条分两排：第一排横向滚动放结构按钮（标题 / 描述 / 标记 / 标签 │ 变量 / 子任务 / 动作 / 定位），第二排等分放文本工具（搜索 / 复制 / 粘贴 / 删除 │ 格式化），格式化从原来的对话框中性按钮移到工具条。
- 搜索：输入关键词后从光标位置往后找，找不到再从头找，命中即选中并滚到可见区上方；重复搜索沿用上次关键词。
- 复制：有选中就复制选中；否则复制光标所在的整张卡片代码（含子任务里的动作）；再否则复制全文，并 Toast 字符数。
- 粘贴：把剪贴板文本插入光标处（有选中则替换），光标停在新内容之后；只改文本，不重新序列化。
- 删除：有选中删选中；光标在卡片代码里时删除整张卡片，并自动去掉相邻的一个逗号，保证剩下的 JSON 依然合法。
- 这些文本工具只改编辑框文本，不碰任务对象，也不做序列化；点保存时 `TaskCode.apply` 才解析文本、整树校验并回写（粘贴出重复 id、改坏连线等都会在这一步被拦下并红字提示）。
- 真机验证：任务「1」打开全屏编辑器，搜索 `PARALLEL_LOGIC` 命中并选中；复制/粘贴可用（粘贴写入的内容已还原）；在临时任务上插入两张「延时」后用「定位」把光标放到第一张卡，点「删除」整段代码连同逗号被移除，保存后画布只剩一张卡（坐标 0,40）；测试任务已删除。

## 57. P1 基础使能节点组（移植自 MacroDroid 方案）

- 按《TouchTool 移植落地方案》P1 落地：HTTP 请求、UDP 收发、双指手势、文本/ViewId 定位点击、屏幕内容读取共 9 个新动作 + 1 个前台服务。全部走方案 0.1 的注册管线（`ActionType`/`ActionInfo`/`ActionMap`/`strings.xml`/`string_array.xml`），新节点自动进「卡片代码」。
- **HTTP 请求**：`bean/action/network/HttpRequestAction`（`SyncAction` 阻塞语义）+ `utils/HttpUtil`（OkHttp 4.12 单例）。方法/URL/请求体/请求头/超时输入，状态码/响应头/响应体输出；忽略 SSL 与跟随重定向两个隐藏开关；后台线程执行、`await/resume` 阻塞（同 `TouchAction`），失败不抛异常、状态码写 0 并记日志。Manifest 补充 `INTERNET` 权限（方案认为已有，实际缺失）。
- **UDP 收发**：`bean/action/network/UdpSendAction`（普通节点）+ `bean/action/start/UdpReceiveStartAction`（开始动作）+ `service/UdpReceiverService`（前台服务，端口键控注册表，多任务共享同端口监听）。事件链路 `setUdpInfo → tryStartActions(UdpReceiveStartAction.class)`，`ready()` 按端口与内容前缀过滤；端口注册仿广播的 `addBroadcast/cancelBroadcast` 键控模式（`replaceUdp` 挂在 `TaskSaver.saveTask/removeTask` 与无障碍 `setEnabled`）。
- **手势节点组**：`bean/action/point/GestureAction`（复用 `PinTouchPath` 多指路径 + `TouchPathFloatView` 轨迹，带时长倍率/随机偏移/轨迹开关；`PinTouchPath.getStrokesList` 原生支持多笔画并行，无需扩展）；`bean/action/point/MultiTouchGestureAction`（捏合缩放/双指旋转，四 `PinPoint` 中终点为输出针脚由缩放比例或旋转角度计算，同一 `Set` 两条 stroke 即双指并行；正角度为顺时针）；`TouchPathFloatView.showGesture` 增加 force 重载（动作级轨迹开关）；`NodeTouchAction`/`TouchPointAction` 增加「长按时长」隐藏针脚（默认值与旧行为一致，旧存档按类顺序匹配不受影响）。
- **查找并点击**：`bean/action/node/TouchNodeFindAction` 单卡五方式（文本包含/文本精确/ViewId/当前焦点/坐标），条件针脚用 `ShowAblePin` 显隐；节点方式 `performAction(ACTION_CLICK/ACTION_LONG_CLICK)`、失败走 `elsePin`（同 `NodeTouchAction`），坐标方式退化为 `runGesture`。
- **屏幕内容读取**：`bean/action/string/ReadScreenTextAction`（无障碍树文本递归拼接，为空回退截图 OCR 复用 `ModelSaver` 管线）；`bean/action/node/GetViewTextAction`（按 ViewId 取文本，text 空取 content-desc）；`bean/action/node/ExportUiTreeAction`（自写 XML 序列化，不依赖隐藏接口；遍历用原生 `AccessibilityNodeInfo.getChild(i)` 避开 `NodeInfo` 缓存错位隐患）。
- 依赖：`libs.versions.toml` 增加 `okhttp = 4.12.0`（注意 Java 包名是 `okhttp3` 而非 groupId `com.squareup.okhttp3`）。分组沿用现有 `SYSTEM/CLICK/NODE/STRING/START`，未新增分组，`ActionGroupType` 未动。

## 58. 变量变化开始动作与魔法文本试点（P2 第一批）

- 按方案 §6/§7 落地：`bean/action/start/VariableChangeStartAction`（ActionType.VARIABLE_CHANGE_START，开始动作）+ `bean/task/VariableChangeBus` 事件中心 + `utils/MagicText` 魔法文本工具。
- **变量变化**：`SetVariableAction`/`GetOrSetVariableAction` 运行期赋值后调 `VariableChangeBus.notify(varId, value)`（切主线程）→ `TaskInfoSummary.setVariableChangeInfo` → `tryStartActions(VariableChangeStartAction.class)`；持久化路径（保存开关分支）不算变化。开始动作的监听变量针脚用新 `PinVariableString`（`PinSubType.VARIABLE_ID/ALL_VARIABLE_ID`，`NotLinkAblePin`），`PinWidgetString` 新增该针脚的变量选择对话框（`SelectActionByVariableDialog`，只列变量分组）；未选变量时监听任意变量变化；`ready()` 按 varId 匹配，`execute()` 把新值（字符串形式）写入「新值」输出针脚。
- **魔法文本（试点）**：`MagicText.resolve(task, text)` 正则替换 `{变量名}`——先当前任务树上溯（就近优先）再整棵树下溯、最后全局变量，找不到保留原文并记日志；按方案风险声明，先只在 `SendToastAction` 与 `StickScreenAction` 两个展示类动作试点接入（方案建议的 ShowTextAction 在本项目中是纯画布卡片、无运行期文本消费，改用钉屏作为展示试点），**未改动 `Action.getPinValue` 热路径**，全量放开待真机试点回归取值类动作后再做。
- 待验证：变量变化触发链路（运行期赋值→事件中心→任务启动）、魔法文本在任务树/全局变量两种作用域下的替换与保留原文行为。

## 59. 任务级前置约束（P2 第二批，后端）

- 按方案 §8 落地评估模型与入口：`bean/task/condition/TaskCondition`（条件模型：类型 + AND/OR 组合方式 + 字符串参数列表）+ `bean/task/condition/TaskConditionManager`（评估器）。
- 条件类型八种：时间区间（HH:mm~HH:mm，起始大于结束视为跨天）、星期（Calendar.DAY_OF_WEEK 逗号分隔）、电量区间、前台应用（包名相等）、WiFi 状态、屏幕状态、变量比较（任务树/全局变量，两边可转数字时按数值比较，否则 eq/ne/contains）、数值比较（eq/ne/gt/lt/ge/le）；谓词数据全部取自 `TaskInfoSummary` 运行时缓存（电量/前台/网络/屏幕），与既有取值动作同源，无新依赖。
- `Task` 增加 `conditions` 字段：旧存档无该字段时反序列化为空列表（`getAsObject` 兜底），不改旧存档格式；`TaskCode.apply` 只回写其已知字段、不重置 conditions，任务代码链路兼容（conditions 不进任务代码文本）。
- 评估点放 `MainAccessibilityService.runTask` 入口：非分支启动（parent==null）时评估，不满足则写任务日志「前置约束不满足，任务跳过」并跳过；分支复用父运行不做二次评估。
- 编辑入口：任务列表项新增「条件」按钮（`view_task_page_item.xml` + `TaskPageItemRecyclerViewAdapter`），打开 `ui/task/TaskConditionDialog`——主对话框列出条件摘要（第 2 条起带「且/或」前缀），支持添加/编辑/删除；类型八选一后按类型动态出表单（时间区间 HH:mm 校验、星期 7 选、电量/数值校验、WiFi/屏幕二选一、变量比较可弹变量选择器、比较方式单选），确认后回写参数编码并 `task.save()`；任务代码链路不受影响（conditions 不进任务代码文本）。

## 60. 阻塞式选择对话框节点（P2 第四批）

- 按方案 §15 落地：`bean/action/normal/SelectionDialogAction`（ActionType.SELECTION_DIALOG，通用分组，NormalActionCard）。
- 针脚：标题 `PinString`、选项列表 `PinList(PinString)`、超时 `PinInteger`（秒，0=不限时，隐藏）输入；选择结果 `PinString`、选择序号 `PinInteger`（-1）输出；「超时」`PinExecute` 分支输出。
- 执行：`SyncAction` 阻塞语义——选项文本即 `ChoiceExecuteFloatView.Choice` 的 id，`showChoice(标题, 选项, 秒×1000, 回调)` 弹出既有选择悬浮窗后 `runnable.await()`；选中后按文本找回序号写两个输出针脚走 `outPin`，超时/关闭（回调 null）走「超时」分支；选项为空直接走「超时」。
- 依赖前提：既有悬浮窗体系（`ChoiceExecuteFloatView`，需悬浮窗常驻视图在场），无新依赖；真机交互待验证。

## 61. 本地 HTTP 服务器开始动作与响应节点（P2 第三批）

- 按方案 §9 落地：`bean/action/start/HttpServerStartAction`（监听端口/路径前缀/鉴权 token 针脚，输出请求方法/路径/请求头/请求体）+ `bean/action/network/HttpServerResponseAction`（状态码/Content-Type/响应体）+ `service/HttpServerService`（前台服务，端口键控注册表，仿 UDP 服务的 `replaceUdp` 模式挂 `replaceHttp`）。
- **HTTP 解析自写**（方案二选一，取「自写最小 HTTP 解析」：离线环境无法引入 NanoHTTPD 新依赖）——`ServerSocket` + 手写请求行/请求头/Content-Length 请求体解析与最小响应回写。
- 2-way 语义：请求到达 → 服务 accept 线程在主线程 `setHttpServerInfo(PendingHttpRequest)` → `tryStartActions(HttpServerStartAction.class)`；`ready()` 按端口（>0 时相等）、路径前缀、请求头 `Token` 鉴权过滤；开始动作把方法/路径/请求头/请求体写输出针脚；任务图内响应节点从 `getHttpServerInfo()` 取同一请求 `respond(code, contentType, body)` 唤醒服务器线程；请求串行处理（accept 线程阻塞等待），**超时 30 秒自动 500**。
- 内置极简控制页：`GET /` 返回手动任务列表（触发链接），`GET /run?task=<id>` 直接主线程 `runTask` 手动执行任务（无匹配任务 404、无障碍未启用 503）；页面 HTML 内联生成（方案写的 assets 模板改为内联，减少资源与翻译复杂度）。
- 依赖前提：复用 P1 `HttpUtil` 无新依赖（控制页/响应均为服务内实现）；前台服务通知沿用 `KeepAliveService` 通道；真机网络行为待验证。

## 62. 倒计时与日出日落开始动作（P2 第四批）

- 按方案 §12 落地时间类两个开始动作：`bean/action/start/CountdownStartAction`（倒计时时长 `PinPeriodic`，一次性执行）+ `bean/action/start/SunriseSunsetStartAction`（日出/日落单选 + 偏移分钟，隐藏）。
- **复用 alarm 骨架**：两者与 `TimeStartAction` 共用 `getAlarmPendingIntent(taskId, actionId)` → `INTENT_KEY_DO_ACTION` 广播 → `InstantActivity.doAction` 路由（`taskId+actionId` 键控，同方案 0.2 约定）；新增通用 `scheduleAlarm/cancelScheduleAlarm` 私有方法承接排程块，`resetAllCountdown/resetAllSunriseSunset` 挂在无障碍 `setEnabled`，`replaceCountdown/replaceSunriseSunset` 挂在 `TaskSaver.saveTask/removeTask`，停用侧挂 `cancelAllCountdown/cancelAllSunriseSunset`。
- 倒计时：`now + 时长` 排一次性 alarm，到点 `doAction` 执行任务，**不自动循环**（与 MD 倒计时语义一致）；设置时写日志提示。
- 日出日落：`SunriseSunsetUtil` NOAA 简化公式（天顶角 90.833°）按 `LocationManager.getLastKnownLocation`（网络优先、GPS 兜底）计算下一次日出/日落本地时刻；拿不到位置记日志跳过；到点执行后在 `doAction` 里 `addAlarm(copy, action)` **自动排下一轮**（一次性 alarm 链，无网络依赖）。
- 待补：Logcat 开始动作（需 `ShellSession` 流式读取 + root/Shizuku/ADB 可用性引导，与模块 10 引导页同批）。
- 真机验证项：精确闹钟权限路径、极昼极夜边界、跨天日出日落排程与位置依赖。

## 63. 系统设置动作（P2 第三批）

- 按方案 §10 落地：`bean/action/system/SystemSettingAction`（ActionType.SYSTEM_SETTING，系统分组）单卡写系统设置——设置项 `PinSingleSelect`（20 个高频项：亮度/自动亮度/屏幕超时/自动旋转/字体缩放/震动反馈/触摸音效/震动响铃/指针速度/24 小时制/铃声/通知铃声/自动日期时间/勿扰/飞行模式/充电时常亮/三种动画缩放/默认输入法）+ 设置值 `PinString` + 写入通道 `PinSingleSelect`（自动/系统 API/Shell（root/Shizuku））。
- **数组与映射表同步约束**：`R.array.system_setting_items` 与类内 `SETTINGS` 列表按同一顺序一一对应（key + 命名空间 system/global/secure + 值类型 int/float/string），两侧都有同步维护注释，`check()` 做条目数不一致校验（AGENTS.md 的 cache_dir_name 教训的落实）；`pointer_speed`/`zen_mode` 等隐藏常量用字面量（公开 SDK 无对应字段）。
- 写入：API 通道按命名空间路由（System 校验 `Settings.System.canWrite` + 新增 `WRITE_SETTINGS` 权限声明；Secure/Global 校验 `WRITE_SECURE_SETTINGS`）；自动通道 API 失败回退 Shell；Shell 走 `SuperUser.getInstance().runCommand("settings put <ns> <key> <value>")`（root/Shizuku 由既有设置决定）；写入结果写日志。
- **简化说明**：方案的通道 [自动/API/shell/root/Shizuku] 五选一按 SuperUser 抽象合并为三项（root/Shizuku 的选择由既有设置页通道决定，动作层不再区分）；WRITE_SECURE_SETTINGS 授权引导页（ADB 命令提示）与 Logcat 引导同批补（见下）。
- 待验证：真机各设置项写入效果与权限路径、Shell 通道在 root/Shizuku 下的 `settings put` 兼容性。

## 64. 任务触发磁贴（P2 第四批）

- 按方案 §13 落地：`service/tile/TaskTileService`（可配置任务磁贴，1 个）+ `ui/blueprint/selecter/select_action/SelectActionByTaskDialog`（无任务上下文的全局任务选择对话框）。
- 点击：读 MMKV 的任务 id（`SettingSave<String>`，键 `TASK_TILE_TASK_ID`）→ `TaskSaver.getTask` → 任务内首个启用 `ManualStartAction`（没有则取首个启用开始动作）→ `service.runTask`；任务完全没有开始动作时不执行（`Task.execute` 要求开始动作属于任务，方案「用 ManualStartAction 语义直接跑」没有可落地的执行入口）；未配置任务或任务不存在时点击弹任务选择对话框。
- 选择结果存 MMKV，磁贴状态：已配置 ACTIVE / 未配置 INACTIVE / 无障碍未启用 UNAVAILABLE，标签显示任务标题。
- **与方案差异**：磁贴没有系统级长按回调（长按由系统打开磁贴详情页），方案「长按打开任务选择」改为「未配置时点击弹出选择」；多个磁贴（MD 16 个）按方案视反馈再加。
- 真机验证：磁贴点击执行、选择对话框在锁屏下弹出（unlockAndRun）与磁贴标签刷新。

## 65. 传感器/媒体/电源类开始动作（P2 第二批）

- 按方案 §11 落地：`service/MonitorService`（前台服务，键控注册表）+ 四个开始动作——`SensorStartAction`（摇一摇/翻转/接近/光线 + 阈值，输出传感器值）、`VolumeKeyStartAction`（音量加/减长按）、`MediaButtonStartAction`（播放暂停/上一曲/下一曲）、`ApplicationInstalledStartAction`（安装/卸载，输出包名）。
- 事件统一走 `TaskInfoSummary.setXxxInfo → tryStartActions(XxxStartAction.class)` 既有模式（`SensorInfo/AppInstallInfo/VolumeKeyInfo/MediaButtonInfo` 四种事件缓存）；服务与无障碍解耦（传感器/媒体键/安装卸载广播独立存活，事件可入队）。
- 传感器：加速度计（摇一摇=模长≥20 m/s² 冷却 1s；翻转=z 轴过零冷却 1.5s）、接近传感器（近触发）、光线传感器（≥100 lux 冷却 2s）；阈值针脚为 0 时按类型默认值。
- 音量键：**SDK 无公开长按监听接口（API 35 的 Service 音量键接口不存在）**，改走方案的低版本兜底——`MainAccessibilityService.onKeyEvent` 长按 2 秒上报事件中心；音量加任何时候可用，音量减与「音量按键关闭任务」设置互斥（该开关开启时音量减保持原停止/开关行为）；连按触发待补。
- 媒体键：`MediaSession`（回调 `onMediaButtonEvent` 解析 `EXTRA_KEY_EVENT`），无需权限。
- 安装卸载：动态注册 `ACTION_PACKAGE_ADDED/REMOVED`（package scheme，`RECEIVER_EXPORTED`，QUERY_ALL_PACKAGES 已有）。
- 注册：`replaceMonitor` 统一遍历四类开始动作做键控注册，挂 `TaskSaver.saveTask/removeTask` 与无障碍 `setEnabled`；真机验证：摇一摇阈值手感、媒体键路由、音量键与停止开关互斥、安装卸载广播可达性。

## 66. 悬浮按钮（P2 第四批）

- 按方案 §14 落地：`ui/custom/float_view/FloatingButtonFloatView`（可拖动悬浮按钮，点击弹任务列表执行）。
- 交互：点击弹 `ChoiceExecuteFloatView` 选择手动执行任务（复用既有选择悬浮窗交互），选中 `runTask`；拖动走 `FloatViewParent` 既有位移阈值机制（位移小于阈值视为点击），拖动结束经回调存位置（`SettingSave<Point>`，默认屏幕右侧中部）。
- 设置页开关 `TASK_FLOATING_BUTTON`（**两套 `view_setting.xml` 同步新增行**，AGENTS.md 约定），开关切换即时刷新；无障碍启停时显示/收起（KeepAliveFloatView 异步出现，做有限次重试）。
- 真机验证：拖动/点击区分手感、位置持久化、开关即时生效与锁屏下点击。

## 67. Logcat 开始动作（P2 第四批补全）

- 按方案 §12 补全 Logcat：`bean/action/start/LogcatStartAction`（日志关键字 `NotLinkAblePin`，输出日志行）+ `service/LogcatService`（前台服务）。
- **流式读取改为轮询**：`SuperUser` 仅提供一次性 `runCommand`，无流式会话——服务线程每 2 秒 `logcat -d -v brief` dump 主缓冲区，按行数增量推新行（缓冲区清空时重置计数）；root/Shizuku 不可用时记一次错误日志并放慢轮询，不重试风暴。
- 事件链路：新行 → 主线程 `TaskInfoSummary.setLogcatInfo(line) → tryStartActions(LogcatStartAction.class)`；`ready()` 关键字不区分大小写包含匹配（关键字为空不触发）；`check()` 在 root/Shizuku 不可用时给出 WARNING 提示（引导页仍待与系统设置授权引导同批做 UI）。
- 注册：`replaceLogcat` 键控模式挂 `TaskSaver.saveTask/removeTask` 与无障碍 `setEnabled`（`resetAllLogcat`）。
- 真机验证：root/Shizuku 下轮询开销与增量准确性、关键字匹配、无权限时的降级行为。

## 68. 通知回复/按钮/清除动作（P3 第一批）

- 按方案 §16 落地：`NotificationReplyAction`（回复指定包第一条可回复通知，RemoteInput 发送）、`NotificationButtonAction`（点击指定包第一条通知的第 N 个按钮，PendingIntent 发送）、`NotificationClearAction`（清除指定包通知，包名空=清除全部）。
- 基于既有 `NotificationService`：新增静态实例持有 + `reply/clickButton/clear` 三个静态操作，按包名**现场查找 `getActiveNotifications()`**（方案写的缓存扩展未做——回复/按钮需要 actions/extras 实时数据，缓存里没有；sbn.key 由服务内 `cancelNotification(key)` 直接使用）。
- 动作层校验 `NotificationService.isEnabled()`（通知使用权），失败写日志；注册管线三枚举 + SYSTEM 分组 + 图标文案。
- 真机验证：RemoteInput 回复链路（不同应用的表现差异）、通知按钮序号语义、清除范围。

## 69. 云端 LLM 节点（P3 第二批）

- 按方案 §17 落地：`bean/action/ai/LlmQueryAction`（ActionType.LLM_QUERY，系统分组）——提示词 `PinString` + 系统提示词（隐藏）+ 输出文本 `PinString`；`SyncAction` 阻塞语义复用 P1 `HttpUtil` 后台请求。
- OpenAI 兼容协议：`{baseUrl}/chat/completions`，messages=[system,user]，`Authorization: Bearer <key>`；解析 `choices[0].message.content`，失败取 `error.message`；API Key 未配置或请求失败写日志、输出空串。
- 三件套放设置页（**两套 `view_setting.xml` 同步**）：`LLM_BASE_URL`/`LLM_MODEL`/`LLM_API_KEY` 三个 `SettingSave<String>`，`SettingWidgetNormal` 行说明显示当前值、点击弹文本编辑框（`showTextSetting` 通用编辑）。
- 一个动作覆盖问答/总结/润色/重写/翻译场景（提示词自备，未做预设模板下拉——**[待补充:方案「预设模板下拉」未落地，需另行设计模板资源与选择器]**）；**不做** ML Kit 翻译/OCR 本地模型（方案明确排除）。
- 真机验证：真实服务连通性、超时、错误体解析与输出链路。

## 70. UI 序列录制回放（P3 第三批，最小可用版）

- 按方案 §18 落地最小可用版（点击 + 间隔）：`bean/action/point/ReplayUiAction`（ActionType.REPLAY_UI，点击分组）+ `bean/other/UiStep`（坐标/间隔模型，JSON 序列化）+ 录制侧两个悬浮窗。
- 录制：针脚 `PinSubType.UI_RECORD` 的「点击序列」针脚（`NotLinkAblePin`），`PinWidgetString` 里预览步数、点击打开 `UiRecordFloatView` 面板——开始后隐藏面板、显示 `UiClickCaptureView` 全屏捕获层（每次按下记一步坐标+间隔，右上角「停止」按钮结束并回传，按钮自身触摸不记录），完成把 JSON 写回针脚。
- 回放：逐步 `runnable.sleep(间隔)` + `runGesture(x, y, 50ms)` 阻塞点击链；序列空/服务不可用记日志放行。
- **复用度结论**：既有 `ui/recorder` 的 RecorderFloatView 已覆盖「录制生成任务图」场景（且更丰富：触摸路径/控件/文本/图片/日志步骤），本模块按方案定位为「单节点序列回放」，与其并存不冲突；文本定位回放（ViewId/文本序列）按方案为 P3.2，未做。
- 真机验证：捕获层触摸拦截与停止按钮命中、坐标/间隔录制准确性、回放时序。

## 71. RemoteViews 任务小部件（P3 第四批，小部件先行）

- 按方案 §19 落地小部件部分：`service/widget/TaskWidgetProvider`（传统 AppWidgetProvider + RemoteViews，**不用 Glance/Compose**）+ `service/widget/TaskWidgetReceiver`（清单注册，包限定广播 `ACTION_WIDGET_RUN_TASK` 接收）+ `widget_task.xml` 布局与 `task_widget_info.xml` 配置（80×40dp 可调尺寸）。
- 按钮点击 → `PendingIntent.getBroadcast`（显式组件 + `setPackage` 包限定，AGENTS.md 约定）→ 接收器运行快捷任务（首个启用手动执行/首个启用开始动作）；小部件标题显示任务名。
- **MVP 简化**：小部件与任务磁贴**共享任务配置**（`SettingSaver.TASK_QUICK_TASK_ID`，原磁贴键迁入），磁贴选完任务后 `TaskWidgetProvider.refreshAll` 同步刷新小部件标题；**[待补充:小部件独立配置入口（点击/长按打开任务选择）未落地，先用磁贴配置]**。
- 边缘抽屉（EdgeDrawerFloatView）下轮落地。
- 真机验证：小部件点击广播可达性（进程死亡时）、RemoteViews 布局观感与标题刷新。

## 72. 边缘抽屉（P3 第四批，P3 收尾）

- 按方案 §19 落地抽屉部分：`ui/custom/float_view/EdgeDrawerHandleFloatView`（屏幕右缘窄条手柄，拖动改位置存 MMKV、点击展开/收起）+ `EdgeDrawerFloatView`（抽屉面板：手动任务列表 + 全局变量值，打开时刷新快照，点任务运行并收起）。
- 入口：工具页新增「边缘抽屉」行（`ToolView`），点击切换手柄显示；收起手柄连带收起面板。
- 变量值显示为打开时快照（**[待补充:变量变化实时刷新需监听 VariableChangeBus/任务运行状态，未做]**）。
- 真机验证：手柄拖动/点击区分、面板贴边观感与任务/变量列表刷新。

## 73. 修复蓝图「透明卡」（卡片回到视口内不重录显示列表）

- 位置：`ui/blueprint/card/ActionCard.java`（`draw`/`setNeedDraw`/`applyAlphaAndElevation`）；`ui/blueprint/CardLayoutView.java` 的 `updateCardPos` 负责判定 `needDraw`。
- 现象：平移画布后，新进入视口的卡片只剩一圈轮廓阴影，底色、标题、针脚全不显示，看起来像一张「透明卡」。
- 成因：离屏卡片在 `draw()` 里整段短路，RenderNode 因此录下一份空显示列表；回到视口内只改 `alpha`/`elevation`（都是 RenderNode 属性）不会触发重录，而阴影按 outline+elevation 独立合成、照常绘制，于是画面只剩阴影。逐卡导出真机状态可证：这些卡 `alpha=1.0`、`elevation=8`、`needDraw=true`，状态正常却只有阴影。
- 改动：`setNeedDraw(false → true)` 时补一次 `invalidate()` 强制重录显示列表；视口外仍是 `alpha=0` + `elevation=0`。
- 真机验证：任务「1」（14 卡）与压测-100（101 卡）按同一套平移操作，修复前稳定复现、修复后同一布局全部正常绘制。

## 74. 蓝图撤销/重做

- 位置：新增 `ui/blueprint/undo/`（`UndoCommand`、`BlueprintUndoManager`、各类命令与连线快照）；接点在 `CardLayoutView`、`PinView`、`ActionCard`、`ShowTextActionCard`、各动态针脚卡片与 `BlueprintView`。
- 历史：命令 + 双栈，上限 50；命令只存原 `Action`/`Pin` 引用与小快照，切任务/退出页面/任务代码 apply 后清空；`isApplying()` 期间抑制命令内部复用单入口产生的重复记录。
- 覆盖：加卡/删卡（多选合成一条）/拖动移动/连线断线挪线/动态针脚增删与拖动排序/针脚值编辑/锁、展开、备注、显示文字尺寸/自动排列/转自定义任务/任务代码。针脚值连续输入与显示文字备注在管理器里合并为一条。
- 转自定义任务沿用现有「复制选中卡片建子任务」语义：撤销移除子任务并回到父任务，重做重新加入并进入子任务；没有从父任务移除原卡片这一动作。
- 删卡撤销：原对象加回任务再 `mutualAddLink` 恢复连线；`SINGLE_IN_TASK` 冲突跳过并 Toast。动态针脚用 `addPin(index, 原对象)` 加回；排序命令恢复后整卡重建视图。
- UI：撤销/重做按钮放在顶栏 `saveBox` 左侧，搜索激活时隐藏让位；编辑锁定时灰显，长按撤销清空历史，执行后 Toast 显示命令名；撤销/重做统一 `updateCardsPos + invalidate + checkCards + task.save()`。
- 构建验证：`:app:assembleDebug` 通过。
- 真机验证：任务「1」删除→撤销→重做、针脚数值 1→2→撤销、卡片拖动→撤销均正常；连线段落撤销、动态针脚增删/排序、属性/排列/转自定义任务/任务代码撤销与压测任务栈内存占用待真机逐项确认。

## 75. 蓝图顶栏三栏布局与自适应降级

- 位置：`res/layout/view_blueprint.xml`、`BlueprintView`、`CardLayoutView`。
- 布局：`CardLayoutView` 之后新增全宽透明 `topBar`（左右 8dp padding），内部纵向分 `topRow` 与 `overflowRow`；`topRow` 按「`backBox` + `searchColumn(0dp/weight=1，左右 8dp) + `saveBox`」排列，`searchBox` 与 `searchOptionBox` 都放进 `searchColumn`，选项行自动与搜索框同宽居中。`overflowRow` 默认隐藏，降级时在第二行右侧显示溢出按钮。
- 尺寸：顶部控件高度统一 `?attr/iconButtonSize`（36dp）；搜索框内左右箭头 32dp，输入框 `match_parent`、`TextInputLayout minWidth=0`；标题单行、按剩余宽度动态计算 `0–96dp` 上限省略（不足 16dp 记 0）；搜索框与选项行间距 8dp。
- 撤销/重做：从底部基础工具条和选中浮动工具条迁到 `saveBox` 最左侧，与搜索/运行/保存/辅助工具/更多同组；搜索激活时两钮 `GONE`，关闭后按历史恢复，选中卡片时顶栏仍可见。
- 辅助工具：`saveBox` 增加 `auxButton`（缩放/四边箭头图标，可勾选），直接控制缩放条与四边跳转；折叠档由溢出栏或更多菜单承载，开关状态在顶栏/溢出栏/菜单三处同步。
- 自适应降级（按 `screenWidthDp`）：
  - `≥400dp`：第一档，7 个按钮全在首行，36dp，标题按剩余宽度取上限。
  - `360–399dp`：第二档，7 个按钮全在首行，32dp，标题按剩余宽度缩放。
  - `320–359dp`：第三档，首行只留「搜索/运行/保存/更多」四个核心按钮 + 返回/标题；第二行右侧放「撤销/重做/辅助工具」三个溢出按钮，均 32dp；`topBar` 高约 80dp。
  - `<320dp`：第四档，首行同第三档，第二行只留「撤销/重做」；辅助工具折叠进更多菜单（该行仅此档显示），不再增加第三行。
  - 恢复规则：屏宽升档时溢出按钮重新并回首行、第二行隐藏、更多菜单的辅助工具行隐藏，所有勾选/可用状态保持；搜索激活时所有档位都临时隐藏可选按钮与第二行，关闭后按当前档位恢复。
- 标题宽度：按「屏宽 - 顶栏 padding - 返回框 - 搜索列 margin - 当前首行 saveBox 实际宽度」动态计算，不足 16dp 时置 0；跳回按钮临时出现时会通过 `OnLayoutChangeListener` 触发重算。
- 状态：搜索打开时隐藏返回标题与跳回按钮，把宽度让给输入框；关闭后恢复（`CardLayoutView.setSearchActive` 保留焦点状态）。状态栏 margin 统一由 `updateTopBarMargin()` 计算，旋转时随 `refreshUI()` 更新。
- 交互：`topBar` 不设背景、不可点击，空白区域不拦截画布拖动/点按；搜索框和选项栏按 `searchColumn` 实际宽度自适应，不再与 `saveBox` 重叠。
- 构建验证：`:app:assembleDebug` 通过。
- 真机验证：411dp 竖屏搜索打开时 `searchBox` 与 `saveBox` 间距 8dp、返回标题隐藏、选项行与搜索框同列，撤销/重做与辅助工具同时隐藏；关闭后标题与按钮恢复，顶部空白区域拖动画布正常。顶部撤销/重做已验证「删卡→撤销恢复→重做删除」，Toast 与灰显状态正确；顶部辅助工具已验证开关会显示/隐藏左侧缩放条与左下四边跳转。
- 阈值真机验证（临时改 `wm density` 模拟，已恢复 560）：411dp 全量单行；360dp 紧凑单行（7 按钮 32dp）；约 339dp 首行 4 个核心按钮 + 第二行撤销/重做/辅助工具；约 303dp 首行 4 个核心按钮 + 第二行撤销/重做，辅助工具行出现在更多菜单。长标题、横屏、跳回按钮临时出现与搜索时各档位切换仍待真机确认。

## 76. 云端 LLM 一站式配置

- 位置：`bean/save/llm/`（`LlmProfile`、`LlmProvider`、`LlmConfigSaver`、`LlmValidator`、`LlmKeyCipher`）、`ui/setting/llm/LlmConfigDialog`、`dialog_llm_config.xml`（含 `layout-land` 双栏版）、设置页入口与 `LlmQueryAction`。
- 入口：设置页原 LLM 三行合并为一行，摘要显示「服务商 · 模型 · Key 已配置」，不再显示地址和完整 Key；横竖屏两套 `view_setting.xml` 同步。
- 配置页：一套表单完成服务商预设、地址、模型、API Key、测试连接与保存启用；支持 OpenAI/DeepSeek/通义千问/硅基流动/OpenRouter/本地 Ollama/自定义，切换预设自动填地址和模型，Key 保留并提示确认归属。
- 校验：地址自动补 `https://`、去末尾 `/`、去掉误带的 `/chat/completions`；Key 自动去 `Bearer ` 前缀；非法地址、空模型、Key 含空格/换行时阻止保存并在字段下方提示；测试连接优先 `/models`，不支持时回退一次极短 chat 请求，映射 401/404/429/5xx/网络错误。
- 配置档案：多套配置（默认/工作/本地）支持新建、复制、删除、下拉切换，切换立即生效；保存时一次性写入并启用；旧三字段自动迁移为「默认」配置，成功后清掉旧明文 Key，失败保留旧字段兜底。
- 安全：API Key 用 Android Keystore AES/GCM 加密后存 MMKV，配置页密码框带显示/隐藏，测试和日志不输出 Key，设置摘要只显示 Key 状态。
- 动作：`LlmQueryAction` 优先读取当前启用配置，没有配置时回退旧三字段；请求协议与 60 秒超时保持不变。
- 构建验证：`:app:assembleDebug` 通过。
- 真机验证：411dp 竖屏完成「选服务商 → 粘贴带 Bearer 的 Key → 保存」，保存后摘要显示 `DeepSeek · deepseek-chat · Key 已配置`；重新打开可解密显示 `sk-test12345`，说明 Bearer 前缀已去除且 Keystore 加密可回读；假 Key 测试连接返回「API Key 无效或已过期」；空 Key 保存被字段红字拦截。横屏双栏弹层可打开，内容需滚动。
- 已知限制：配置导出/导入、任务级配置覆盖、预设模型列表在线拉取尚未实现；`/models` 不支持的服务商依赖回退请求；预设模型名需随服务商更新，字段允许手动修改。

## 77. 卡片分组细化

- 位置：`bean/action/ActionMap.java`、`res/values/string_array.xml` 的 `action_group`。
- 「阻塞式选择」从通用组移入逻辑组。
- 分组由 17 个拆为 28 个：开始/事件（主动开始与监听触发）、逻辑、通用、任务（停止/切换/运行状态）、点击/手势、应用、系统、消息（通知/广播/Toast）、媒体、网络、剪贴板、数值、文本、识别（OCR/屏幕文本）、条件、查找控件/控件操作、图片/二维码/颜色、区域、位置、列表、字典、文件、线程。
- 约束：`ActionMap.ActionGroupType` 枚举顺序与 `action_group` 数组逐位对应，改名或增删分组必须两边同步；`EXECUTE_TASK`、`GET/SET_VARIABLE`、`TO_JSON` 等特殊类型不进预设分组。
- 构建验证：`:app:assembleDebug` 通过。
- 真机验证：加卡窗口分组列表按新名字显示且可滚动；逻辑组内含「阻塞式选择」。

## 78. 修复变量变化卡片的监听变量无法选择

- 位置：`ui/blueprint/pin_widget/PinWidgetString.java`、`bean/pin/PinInfo.java`。
- 问题：`PinInfo` 为 `PinVariableString`（`VARIABLE_ID`/`ALL_VARIABLE_ID`）注册的控件是 `PinWidgetString`，但 `PinWidgetString` 只有以 `PinString` 为形参的构造器；`PinView` 用 `getConstructor(..., PinInfo.getClazz(), ...)` 按精确类型查找，`PinVariableString` 找不到构造器，控件创建异常被 catch 后只剩针脚标题，没有变量选择和回显控件。
- 修复：补充 `PinWidgetString(Context, ActionCard, PinView, PinVariableString, boolean)` 构造器并转调 `PinString` 版本；`initBase` 的 `VARIABLE_ID`/`ALL_VARIABLE_ID` 分支继续走 `SelectActionByVariableDialog`，选中后写回变量 id 并显示变量标题。
- 验证：`:app:assembleDebug` 通过；字节码已确认 `PinVariableString` 构造器存在。真机验证受测试任务中 Logcat 触发的大日志 OOM 崩溃影响，进入画布后未能稳定完成点击验证，需在干净任务上复测。

## 79. 修复 Logcat 轮询导致的 OOM

- 位置：`service/super_user/shell/CommandShellSession.java`、`service/LogcatService.java`。
- 问题：`CommandShellSession.runCommand` 把整条命令输出无限累积到 `StringBuilder`，且每读一行都用 `AppLog.d` 写回 logcat；`LogcatService` 每 2 秒执行一次全量 `logcat -d`，自身日志又进入下一次 dump，形成反馈放大，最终在 `StringBuilder.append` 分配数百 MB 时 OOM。
- 修复：去掉逐行 `AppLog.d`；命令输出上限 1MB，超出继续读但不再累积，并在结果末尾标记截断；`LogcatService` 改为 `logcat -d -v brief -t 2000` 只取尾部 2000 行，用 4000 行窗口按行内容去重做增量触发，不再全量 dump 整个缓冲区。
- 验证：`:app:assembleDebug` 通过；真机开启任务 1 的 Logcat 触发后持续轮询 75 秒以上，进程存活、界面正常，未再出现 OOM 崩溃。

## 80. 变量变化选择变量后直接返回蓝图

- 位置：`ui/blueprint/selecter/select_action/SelectActionByVariableDialog.java`。
- 行为：变量针脚打开变量选择面板后，点击变量立即回写变量 id、刷新针脚显示并关闭面板，直接回到蓝图；面板内新建/编辑/复制变量等操作不受影响，空选择不关闭。
- 验证：`:app:assembleDebug` 通过；真机从「变量变化」卡片的监听变量进入变量面板，选择变量 2 后面板关闭、蓝图卡片显示新变量 2。

## 81. 移除前置约束、边缘抽屉、悬浮按钮并清理全量残留

- **前置约束**（原 #59）：删除 `bean/task/condition/`（TaskCondition、TaskConditionManager）、`ui/task/TaskConditionDialog`、任务列表项的「条件」按钮（`view_task_page_item.xml`）、`MainAccessibilityService.runTask` 入口的评估逻辑与 `Task.conditions` 字段，以及全部 `task_condition_*` 文案与三个数组；旧存档里的 conditions 字段按未知字段忽略，不受影响。
- **悬浮按钮**（原 #66）：删除 `FloatingButtonFloatView`、设置开关 `SettingSaver.TASK_FLOATING_BUTTON` 与两套 `view_setting.xml` 里的开关行、无障碍启停时的 `refresh()`/`dismissWindow()` 调用。
- **边缘抽屉**（原 #72）：删除 `EdgeDrawerHandleFloatView`、`EdgeDrawerFloatView`、工具页入口行与 `edge_drawer*` 文案。
- **历史功能残留**：删除无引用文案 36 条（回退的日志搜索 6 条、旧 LLM 三字段 6 条、旧文件访问开关 3 条、旧重启入口 2 条、任务代码废弃提示 5 条、悬浮窗已重建/已打开、压测任务说明等）；无引用数组 3 个（pin_sub_type、network_state、capture_type）；无引用 drawable 9 个（menu_help/download/upload/save/undo/redo、icon_content_copy_more/paste_more、bg_saved_group_badge）；无引用颜色 3 个（TaskPinColor、HalfAlphaRed、HalfAlphaGreen）；无引用 attrs（canvasControlSelected 与 ToolWidgetButton 样式组）；无引用工具类 3 个（EmptyCallback、SpinnerSelectedListener、ObjectTreeNodeData）；未使用的 `SettingSaver.FLOAT_WINDOW_LOCATION`（位置已由各悬浮窗自行持久化）。
- 验证：`:app:assembleDebug` 通过；全量扫描无引用类/文案/数组/颜色/attr 均为 0。

## 82. 无障碍截图限频重试（AutoJs6 移植 A6）

- 位置：`service/MainAccessibilityService.java`（`getScreenShotByAccessibility`、`takeScreenShotOnce`、`getScreenShotFallback`）。
- 问题：系统对 `takeScreenshot` 有最小间隔限制，连续截图时 `onFailure` 返回 `ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT`，原实现直接落回缓存帧，拿到的还是上一张画面。
- 行为：新增限频重试，命中该错误码时按 50ms 间隔重试，总预算 3 秒（`SCREENSHOT_RETRY_INTERVAL_MS`/`SCREENSHOT_RETRY_BUDGET_MS`）；预算耗尽或遇到其它错误码才回退，回退顺序为「缓存帧 → 录屏通道」；重试次数与最终错误码写 `AppLog`；单次等待上限为预算 + 1 秒，回调丢失不会永久阻塞任务线程。
- 验证：`:app:assembleDebug` 通过。
- 待真机验证：间隔 <300ms 连拍两张时第二张是新画面；限频日志能看到重试次数；录屏通道与缓存兜底行为不变。

## 83. 找图健壮性与多尺度模板搜索（AutoJs6 移植 A4+A5）

- 位置：`app/src/main/cpp/native-lib.cpp`、`native-lib.h`、`utils/DisplayUtil.java`、`utils/MatchResult.java`、`utils/ImageMatchUtil.java`、`FindImageAction`、`FindImagesAction`、`string_array.xml`。
- 健壮性：模板灰度标准差 <1 视为纯色，自动切到 `TM_SQDIFF`（相关系数在零方差窗口下无定义）；`NaN/Inf` 清洗为最差分数并把越界值截断到 [-1,1]；模板保留 alpha，半透明模板用 alpha≥127 生成掩码只比较可见像素；`TM_SQDIFF` 结果按「1 − 归一化均方根差」映射成与相关系数统一的相似度；灰度模板补齐为 3 通道，通道数按目标图对齐。
- 多尺度：`nativeMatchTemplate`/`nativeMatchAllTemplate` 增加缩放比例数组参数，逐比例缩放模板各跑一次；单点匹配取全比例最优，多点匹配跨尺度 NMS（同尺寸用 IoU 0.5、跨尺寸用相交面积占比 0.6）后按分数降序；`MatchResult` 增加 `scale` 字段，结果坐标已是原图坐标。
- 入口：`FindImageAction`/`FindImagesAction` 新增「多尺度搜索」多选针脚（0.5/0.8/1.0/1.2/1.5 倍），勾选时按模板缩放逐个匹配；留空时回落到「缩放加速」单选取值。
- 兼容：`缩放加速`针脚的类型与声明顺序不变，取值 0/1/2 仍是整图降采样 1/2/4 倍（旧任务行为与性能不变），新增 0.8/1.2/1.5 三档走模板缩放；新增针脚为 `PinMultiSelect`（该卡内唯一类），老任务其余针脚仍按序恢复。
- 验证：`:app:assembleDebug` 通过（含 CMake 编译 `native-lib.cpp`）。
- 待真机验证：纯色模板、透明 PNG 模板、灰度+彩色混合不再出现 NaN/假高相似度；模板与目标尺寸差 ±20% 时多尺度命中且坐标正确；旧任务的「两倍/四倍」性能不回退。

## 84. HTTP 文件上传与响应落盘（AutoJs6 移植 A1）

- 位置：`utils/HttpUtil.java`（`FilePart`、`buildMultipart`、`downloadToFile`、`buildClient`）、`bean/action/network/HttpRequestAction.java`、`strings.xml`。
- 上传：新增「上传文件」针脚（`PinMap`，字段名 → 文件路径，默认收起），`files` 非空时改用 `multipart/form-data`，MIME 先看配置再按扩展名推断，推断不出用 `application/octet-stream`；文件不存在时记日志并跳过该项。
- 下载：新增「保存响应到文件」针脚（留空则按文本读出 `响应体`），有值时走流式落盘（8KB 缓冲，不把大文件读进内存），并输出「已保存文件」路径；支持 GET/POST/PUT/PATCH/DELETE。
- 校验：`check()` 在设计期检查配置的上传文件是否存在，缺失时给 ERROR 而不是运行期静默跳过。
- 兼容：三个新针脚都追加在原针脚之后（`filesPin` 夹在被消耗的 `PinInteger` 之前，不抢占后续同类针脚），老任务针脚值照常恢复。
- 验证：`:app:assembleDebug` 通过。
- 待真机验证：真机上传图片到测试接口；下载大文件后落盘完整、`已保存文件` 路径正确。

## 85. zip 压缩与解压（AutoJs6 移植 A2）

- 位置：`gradle/libs.versions.toml`、`app/build.gradle.kts`（`net.lingala.zip4j:zip4j:2.11.5`）、`utils/ZipUtil.java`、`bean/action/file/ZipArchiveAction.java`、`ActionType`/`ActionInfo`/`ActionMap`（文件组）、`zip_mode`/`zip_level` 数组与文案。
- 行为：模式（压缩/解压）、源路径、目标路径、密码（可选，`ZipCrypto`）、压缩级别四档（最快/标准/更高/最强），成功输出布尔；压缩时源可以是文件或目录（目录递归打包），解压时目标目录不存在会自动创建；异常记日志并输出失败。
- 约束：目标路径按 `java.io.File` 的 POSIX 路径直接使用，不解析 `content://`。
- 验证：`:app:assembleDebug` 通过，APK 内含 zip4j。
- 待真机验证：含中文名/子目录的目录压缩后解压结构与内容一致；密码压缩后可用密码解压、错密码走失败分支。

## 86. 通用加解密（AutoJs6 移植 A3）

- 位置：`utils/CryptoUtil.java`、`bean/action/string/CryptoAction.java`（文本组）、`crypto_mode`/`crypto_cipher`/`crypto_encoding` 数组与文案。
- 行为：三种操作——摘要（MD5/SHA-1/SHA-256，输出小写十六进制）、加密、解密；加解密方式提供 AES/CBC/ECB/CTR/GCM、DESede/CBC、RSA/ECB；输出与输入编码可选 Base64/HEX；密钥/IV 不合法时的处理是「AES 非 16/24/32 字节密钥用 SHA-256 派生，IV 留空或长度不符时由密钥派生」，保证同一密钥可加可解；证书 PEM 头尾会被清洗；失败记日志并输出「成功=false」。
- 兼容：新建独立卡片，未改动原「文本加密」卡（摘要行为与针脚顺序保持原样），避免翻转针脚类型破坏旧任务恢复。
- 验证：`:app:assembleDebug` 通过。
- 待真机验证：AES-GCM 与 openssl 互解；错误密钥/非法 Base64 给出失败结果而不是崩溃。

## 87. MLKit 条码识别（AutoJs6 移植 A9）

- 位置：`gradle/libs.versions.toml`、`app/build.gradle.kts`（`com.google.mlkit:barcode-scanning:17.3.0` bundled 版）、`utils/BarcodeUtil.java`、`bean/action/image/ParseBarcodeAction.java`（识别组）、文案。
- 行为：图像针脚留空时识别当前屏幕（无障碍/录屏通道）；输出文本、码制、区域三个列表与识别成功布尔；码制覆盖 QR/DataMatrix/Aztec/PDF417/EAN-8/13/UPC-A/E/Code128/39/93/Codabar/ITF；识别器常驻复用，`Tasks.await` 上限 10 秒，异常记日志并输出失败。
- 验证：`:app:assembleDebug` 通过；APK 体积由约 25MB 增至 34.5MB（含 MLKit bundled 模型）。
- 待真机验证：EAN/QR/DataMatrix 混合图全部命中且码制名称正确；无码图返回空列表、`识别成功=false`，不阻塞任务。

## 88. Shell 命令超时与进程树清理（AutoJs6 移植 B1a）

- 位置：`service/super_user/shell/{CommandShellSession,ShellSession,ShellKiller}.java`、`utils/ProcessTreeUtil.java`、`ISuperUser`/`SuperUser`/`RootSuperUser`/`ShizukuService`/`ShizukuSuperUser`、`IShizukuService.aidl`、`ExecuteShellAction`。
- 问题：`runCommand` 在会话里同步读输出，遇到挂起命令（如 `logcat`）会永久阻塞任务线程；超时也没有任何清理手段。
- 行为：每条命令交给独立子 shell 执行（有 `setsid` 时单独成组），先回显子进程 pid 再 `wait`，输出由独立线程读取，主线程按超时（默认 30 秒，`ExecuteShellAction` 新增「超时（秒）」针脚）等待；超时后经**独立** root / shizuku 通道执行杀树脚本（能成组先 `kill -9 -<pgid>`，再按 `/proc/<pid>/stat` 父子关系逐层补杀，深度上限 32），随后把会话标记失效并关闭，下一次调用自动重开；`ShizukuService` 增加 `runCommandWithTimeout` AIDL 方法传递超时。
- 行为变化：命令以 `sh -c '<cmd>' </dev/null &` 执行，命令里的 `export`/`cd` 不再回写到持久会话（原实现会），这是为了拿到子进程 pid 以便超时清理。
- 验证：`:app:assembleDebug` 通过。
- 待真机验证：执行 `logcat` 长命令后停止任务无残留进程；挂起命令按超时返回失败并走「未达成」分支；root 与 Shizuku 两种通道超时后仍能继续执行下一条命令。

## 89. vendored jar 的 slim 派生模板（AutoJs6 移植 A12）

- 位置：`app/build.gradle.kts` 的 `registerSlimJar`。
- 行为：从 vendored 全量 jar 派生 slim jar，默认剔除 `.kotlin_module`、`.version`、`module-info.class`、`META-INF/maven/**` 与 `.java` 源；配合 `compileOnly(全量)` + `runtimeOnly(slim)` 使用。
- 现状：项目依赖全部走 Maven，暂无 vendored jar，函数保留待后续引入（如脚本引擎）时直接调用。

## 90. 文档校验流水线（AutoJs6 移植 A11）

- 位置：`tools/docs/docgen.py`、`tools/docs/doc_baseline.json`、根 `build.gradle.kts` 的 `checkDocs`/`recordDocs`。
- 行为：`--check` 做结构 lint（标题层级跳跃、标题重复、空章节、代码块未闭合、行尾空白、文件结尾换行）+ README/CHANGES 相对链接存在性 + SHA-256 基线校验；`--record-sync` 在人工审核后重录基线；`--stats` 输出行数/标题数/条目数。
- 与 AutoJs6 差异：本仓库只有中文手写文档、没有 `lang` JSON 可做翻译对齐，基线改为整文件 SHA-256（改文档必须显式重录），模板生成不适用，未移植 Jinja2 依赖；脚本只用 Python 3 标准库。
- 验证：`python tools/docs/docgen.py --check` 通过（重录基线后）；`--stats` 输出 CHANGES 828 行 / README 68 行。

## 91. 通用事件总线（AutoJs6 移植 B6）

- 位置：`utils/event/EventEmitter.java`、`utils/event/EventBus.java`、`app/src/test/java/.../EventEmitterTest.java`。
- 实现：`EventEmitter` 是纯 Java（不依赖 Android），支持 `on`/`addListener`/`once`/`prependListener`/`off`/`removeAllListeners`/`emit`/`emitSticky`/`listeners`/`listenerCount`/`eventNames` 与 `setMaxListeners`；`once` 在派发前先摘除，递归 emit 不会重复触发；sticky 记录最近一次参数，后注册的监听器立刻收到；监听器数量超限走 `WarningHandler` 告警而不是抛异常。
- 总线单例：`EventBus` 持有 `EventEmitter` 并把超限告警接到 `AppLog`，预置事件名：无障碍连接/断开、任务开始/结束、shell 流式输出/结束、传感器变化。
- 首个接入点：`MainAccessibilityService` 的 `onServiceConnected`/`onUnbind`/`onDestroy` 发射无障碍连接/断开事件（消费方留待服务自愈控制器 B9）。
- 测试：新增 `testImplementation(junit)` 与 `app/src/test` 源集，12 个 JVM 单测覆盖 once 递归、sticky 回放、prepend 顺序、off 精确移除、超限告警与自删监听器，`:app:testDebugUnitTest` 全部通过。

## 92. WebSocket 四张卡（AutoJs6 移植 B2）

- 位置：`utils/WebSocketUtil.java`、`bean/action/network/WebSocket{Connect,Send,Receive,Close}Action.java`、`ActionType`/`ActionInfo`/`ActionMap`（网络组）、`ws_*` 文案。
- 连接：连接名（默认 `default`）+ 地址（`ws://`/`wss://`，设计期校验）+ 请求头 + 超时 + 断线重连次数；连接键为「这次任务运行的标识 + 连接名」，同一运行内同名共用一个连接，不同运行互不影响。
- 收发：发送支持文本与「按 Base64 发送二进制」；接收从收件箱取一条消息（超时走「未达成」），输出消息文本与「是二进制消息」，二进制消息按 Base64 输出；收件箱上限 256 条，超出丢最旧的。
- 释放：连接卡在 `TaskRunnable` 上挂 `onFinish`，任务结束（含被停止）时按运行前缀批量取消连接；`pingInterval` 30 秒探活，`readTimeout` 不限制。
- 验证：`:app:assembleDebug` 通过。
- 待真机验证：连公共 echo 服务收发文本、二进制；断网后重连次数用尽走「未达成」；任务停止后连接被释放（`WebSocketUtil.connectionCount()` 归零）。

## 93. 等待传感器卡片（AutoJs6 移植 B3）

- 位置：`utils/sensor/SensorWaitManager.java`、`bean/action/system/SensorWatchAction.java`、`sensor_watch_*` 数组与文案。
- 实现：13 种传感器（加速度/磁力/陀螺仪/光线/距离/重力/线性加速度/旋转矢量/环境温度/气压/湿度/方向/计步），采样精度四档；按「运行标识 + 动作 id」登记监听，事件满足条件（阈值 0 表示任意变化，否则任一通道绝对值达到阈值）后置位，卡片轮询取值后**无论成功、超时还是中断都在 finally 里注销监听**；设备不支持该传感器时记日志并走「未达成」。
- 输出：采样值列表（各通道）与精度；与「传感器开始」触发的区别是本卡在流程中间阻塞等待。
- 验证：`:app:assembleDebug` 通过。
- 待真机验证：摇一摇/光线变化触发；超时走「未达成」；任务停止后无监听残留（`SensorWaitManager.waiterCount()` 归零）。

## 94. Shell 流式输出与 stderr 分离（AutoJs6 移植 B1b）

- 位置：`service/super_user/shell/{ShellStream,ProcessShellStream}.java`、`IShizukuService.aidl`、`IStreamCallback.aidl`、`ShizukuService`、`ShizukuSuperUser`、`RootSuperUser`、`ExecuteShellAction`。
- 实现：`ShellStream` 抽象出 stdout/stderr 分行回调、写 stdin、按超时等待、强杀；`ProcessShellStream` 在独立进程里跑命令（root 走 `su -c`，Shizuku 在用户服务进程里走 `sh -c`），stdout/stderr 各一条读线程，单行超 8KB 截断；Shizuku 侧新增 `startStream`/`stopStream`/`writeStream` 三个 AIDL 方法与 `oneway IStreamCallback`，逐行回调推回客户端。
- 卡片：`执行Shell命令` 增加「流式输出」开关针脚（默认关闭，旧行为不变）；开启后按 100ms 轮询，每批最多 50 行写一次任务日志，输出上限 1MB 并在末尾标记截断，每行同时经 `EventBus.EVENT_SHELL_OUTPUT` 广播；超时或任务停止强杀进程树。
- 杀树：root 通道的 `Process` 拿不到 pid（Android 的 `Process` 没有 `pid()`），由子 shell 自己把 `$$` 写进 `/data/local/tmp/tt_stream_*.pid`，超时时读出来走独立 su 通道清理；Shizuku 通道由服务进程直接 `destroyForcibly`。
- 验证：`:app:assembleDebug` 通过。
- 待真机验证：循环输出命令的任务日志实时滚动、stderr 行带 `[ERR]` 前缀；超时后无残留进程；Shizuku 通道流式可用。

## 95. OCR 检测参数可调（AutoJs6 移植 C4）

- 位置：`bean/save/model/OcrModelConfig.java`、`OcrModel.java`、`app/src/main/cpp/native-lib.cpp`、`ui/tool/model_manager/OcrParamsDialog.java`、`ModelManagerAdapter.java`、`res/layout/dialog_ocr_params.xml`。
- 实现：`OcrModelConfig` 新增二值化阈值（默认 0.1）、框置信度（默认 0.3）、文本外扩比例（默认 1.5），`OcrModel.execute` 把它们传给 native `detPostProcess`，C++ 侧不再硬编码；Gson 反序列化不走构造器，取值时对 0/越界值兜底成默认值，旧存档按默认值运行。
- UI：模型管理页点击 OCR 模型弹出「OCR 检测参数」对话框，三个值都必须在 (0, 上限] 内才允许保存，保存后经新增的 `ModelSaver.saveModel` 写回 MMKV。
- 验证：`:app:assembleDebug` 通过（含 CMake 编译）。
- 待真机验证：调低阈值能识别更淡的文字、调高框置信度能减少误检；旧模型不改参数时识别结果与升级前一致。

## 96. 输入框输入结果校验（AutoJs6 移植 C10）

- 位置：`bean/action/node/EditTextInputAction.java`。
- 实现：新增「校验输入结果」针脚（默认开启，追加在「尝试模拟回车」之前）。`ACTION_SET_TEXT` 成功后再 `refresh()` 节点并比对文本；密码框（`isPassword()`）读不到明文，跳过校验；刷新失败或文本不一致按失败处理，走「未达成」分支。
- 兼容：新针脚为 `PinBoolean`，插在已有 `PinBoolean` 之后、`PinExecute` 之前，旧任务其余针脚仍按序恢复。
- 验证：`:app:assembleDebug` 通过。
- 待真机验证：普通输入框输入后校验通过；输入法拦截导致文本不符时走「未达成」；密码框不误判。

## 97. 组合条件节点选择器与 id 快路径（AutoJs6 移植 B4+A7）

- 位置：`utils/tree/NodeFilter.java`、`NodeFilters.java`、`NodeSearchUtil.java`、`FindNodeAction.java`、`NodeInfo.java`。
- 条件：文本/描述/ID/类名四条正则（写错时退化为包含匹配）+ 区域（节点中心在区域内）+ 状态标志多选（可点击/可长按/可编辑/可用/可见/有焦点/已选中/可勾选/已勾选，要求全部成立）+ 深度范围 + 最少子控件数，按 AND 组合。
- 搜索：DFS（默认）/BFS 可选，深度与结果数量有上限；根节点也参与匹配；遍历统一走 `NodeInfo.materializedChildren()`（实时子节点数可能比缓存长，越界一律当没有子节点，避免跳节点/返回兄弟节点）。
- 快路径：ID 正则是简单标识符时先按窗口根 `findAccessibilityNodeInfosByViewId` 查找（仍套用全部过滤条件），命中为空再退回全树遍历，结果与全树一致只是更快。
- 入口：`查找控件` 类型新增「组合条件」（追加在类型数组末尾，旧任务按字符串匹配不受影响），新针脚全部追加在原有针脚之后，旧任务针脚值照常恢复。
- 验证：`:app:assembleDebug` 通过；`ColorPatternUtilTest`/`EventEmitterTest` 共 18 项单测通过（节点过滤依赖无障碍树，未做 JVM 单测）。
- 待真机验证：正则文本 + 可点击 + 区域组合在真实 App 命中；同一条件全树搜索与 id 快路径结果一致；深度/子控件数过滤生效。

## 98. 命中校验与失效重搜（AutoJs6 移植 B8）

- 位置：`NodeInfo.isStale()`、`NodeSearchUtil.findFirstVerified()`、`FindNodeAction` 组合模式。
- 行为：搜索结果写出前先 `refresh()` 校验，失败说明控件已从窗口移除，重搜一次；重搜仍失败按未命中处理，避免「找到的是上一帧的节点、点击落空」。
- 验证：`:app:assembleDebug` 通过；组合条件首命中失效会在同一条件上重搜一次（代码路径）。
- 待真机验证：查找后、动作前节点被移除的场景走失败分支而不是假成功。

## 99. 阻塞式等待控件（AutoJs6 移植 B5）

- 位置：`bean/action/logic/WaitNodeAction.java`、`utils/tree/NodeSearchUtil.fingerprint`。
- 模式：出现（找到匹配节点）/消失（找不到匹配节点）/界面稳定（整窗内容指纹连续两次一致）；条件与查找控件同一套（文本/描述/ID/类名正则 + 状态 + 区域，留空按界面整体判断）。
- 行为：按检查间隔轮询、按超时退出，任务被停止时立即中断；输出命中节点（出现模式）、是否达成与「未达成」分支。
- 验证：`:app:assembleDebug` 通过。
- 待真机验证：等待弹窗出现后继续、超时走失败分支、停止任务立即中断等待。

## 100. 容器滚动与滚动查找（AutoJs6 移植 B7）

- 位置：`utils/tree/ScrollerUtil.java`、`bean/action/node/ScrollContainerAction.java`、`FindNodeAction` 组合模式的「先滚动查找」。
- 滚动：优先对可滚动节点发 `ACTION_SCROLL_FORWARD/BACKWARD`（容器自身不可滚动时沿祖先找），失败退回区域内滑动手势（80%→20%，反向相反），手势用 `runGesture` 等结果。
- 滚到底：连续两次窗口内容指纹一致即认为到底，循环上限 30 次；按次数滚动时每次间隔可配。
- 滚动查找：组合条件找不到时按方向滚动、每滚一次重搜一遍，最多滚动次数可配。
- 验证：`:app:assembleDebug` 通过。
- 待真机验证：列表滚动查找命中、滚到底正确停止；不支持无障碍滚动的控件走手势回退。

## 101. 无障碍服务自愈控制器（AutoJs6 移植 B9）

- 位置：`service/A11yServiceController.java`、`MainAccessibilityService.onUnbind`、`AppUtil.restartAccessibilityService`。
- 策略：写启用列表按「super user 通道（root 或 Shizuku 的 `settings put secure`）→ 应用 WRITE_SECURE_SETTINGS 直接写」顺序尝试，都不可用时返回失败；强制重启先把自己从启用列表摘掉、等解绑（最多 2 秒）、再写回并等重绑（最多 3 秒），避免「仍启用但未重绑」的假重启；写回失败会恢复原列表，不弄丢用户其它服务；最后仍失败时 `disableSelf()` 让系统重新评估。
- 自愈触发：`onUnbind` 时若开了设置页「服务掉线时自动重绑」，异步触发一次（400ms 延迟 + 10 秒冷却 + 并发保护），不在解绑回调里同步阻塞。
- 替换：原 `reconnectSelf()` 写死用 SelectToSpeakService 触发重建，现改为调用控制器；`AppUtil.restartAccessibilityService` 同步改为委托控制器，开机自启/回到前台/设置页重启三个入口一致。
- 验证：`:app:assembleDebug` 通过。
- 待真机验证：杀服务进程或系统回收后能自动重连；关闭开关后不自动拉起；仅有 Shizuku 或仅有 WRITE_SECURE_SETTINGS 时各自可用。

## 102. 金字塔模板匹配（AutoJs6 移植 B10）

- 位置：`app/src/main/cpp/native-lib.cpp`（`pyramidMatch`/`refineAtLevel`/`collectPyramidSeeds`）、`DisplayUtil.matchAllTemplatePyramid`、`FindImageAction`/`FindImagesAction` 的「金字塔加速」针脚。
- 算法：自动选层（源图短边 ≥64、模板短边 ≥2，最多 6 层）；顶层全图粗搜（弱阈值 = 严格阈值 − 0.25）取去重后的候选池（最多 16 个）；逐层把候选映射到更细一层，在 1.5 倍模板窗口内局部重搜；原分辨率用严格阈值定案，跨候选再做一次 NMS。平方差法在顶层先映射成相似度，保证弱阈值剪枝语义一致。
- 开关：两张找图卡各加一个「金字塔加速」针脚（默认关，追加在针脚末尾），开启时坐标仍是原图像素级。
- 验证：`:app:assembleDebug` 通过（含 CMake 编译）。
- 待真机验证：小模板高速档坐标精度提升；耗时相对旧的整体降采样不劣化；相似度阈值行为一致。

## 103. 多点找色（AutoJs6 移植 B11）

- 位置：`app/src/main/cpp/native-lib.cpp`（`nativeFindMultiColors`）、`DisplayUtil.matchMultiColors`、`utils/image/ColorPatternUtil.java`、`bean/action/image/FindMultiColorsAction.java`。
- 算法：首色 `inRange` 圈出候选；候选超过 4096 时按各偏移做掩码平移预筛（`warpAffine` + `bitwise_and`）缩小候选集；逐候选按点阵逐点校验（通道平均绝对差 ≤ 容差），全部通过才算命中；结果框取整个点阵的外接框，点击/裁剪正好落在图案上。
- 卡片：点阵用多行文本编辑（首行颜色，之后每行「横偏移,纵偏移,颜色」，支持 `#RRGGBB`/`RRGGBB`/带 alpha 写法与全角逗号），另有容差、区域、查找全部开关，输出匹配区域列表与数量，无匹配或点阵非法走「未达成」。
- 验证：`:app:assembleDebug` 通过；`ColorPatternUtilTest` 6 项单测覆盖单色/偏移/负偏移/全角逗号/非法输入。
- 待真机验证：游戏界面多色点阵定位命中且无偏移误报；容差边界与色值一致。

## 104. 设置键注册表与守卫测试（AutoJs6 移植 B15）

- 位置：`bean/save/setting/SettingKeys.java`、`SettingSaver.java`、`app/src/test/.../SettingGuardTest.java`。
- 注册表：61 个设置键收敛到 `SettingKeys` 常量，`SettingSaver` 全部改为引用常量，不再有裸键字面量；键名与常量名一致，改键名只改一处。
- 守卫：`SettingGuardTest` 校验三件事——`SettingSaver` 引用的键都在 `SettingKeys` 登记、`SettingSaver` 里没有裸键、`view_setting.xml` 与 `layout-land/view_setting.xml` 的行 id 集合完全一致；另外校验 `ActionMap.ActionGroupType` 数量与 `R.array.action_group` 条目数一致。
- 结果：首次运行就拦下两处真实问题（见下一条的枚举清理与分组重复的既有设计）。
- 验证：`SettingGuardTest` 3 项通过。

## 105. 动作契约一致性测试（AutoJs6 移植 C1）

- 位置：`app/src/test/.../bean/action/ActionContractTest.java`。
- 校验：遍历 `bean/action` 下所有源文件，`Class.forName(..., false, ...)`（只加载不初始化，避免触发 Android API）找具体动作类，要求同时存在无参构造器与 `(JsonObject)` 构造器；枚举里每个 `ActionType` 都必须在 `ActionInfo` 源码里注册；同一分组内不允许重复类型。
- 豁免：`InnerStartAction`（并行分支内部动作）与三个变量动作由父动作/变量带参创建，不属于可拖入卡片，显式列在 `NON_CARD_ACTIONS`；`INNER_START` 类型无卡片，列在 `NON_CARD_TYPES`。跨分组重复（点击类卡片同时出现在「点击」和图片/颜色/位置组）是既有设计，不视为错误。
- 清理：测试同时发现 `TO_JSON`、`VAR_GET`、`VAR_SET` 三个枚举值全仓无引用，已删除（枚举按名字序列化，删值不影响存档）。
- 验证：4 项测试通过。

## 106. MCP 端点与限额加固（AutoJs6 移植 B13+C3）

- 位置：`service/McpEndpoint.java`、`utils/mcp/McpToolRegistry.java`、`HttpServerService` 的 `/mcp` 路由。
- 协议：JSON-RPC 2.0 over HTTP，支持 `initialize`（返回 `2024-11-05`、tools 能力与 serverInfo，响应头带 `Mcp-Session-Id`）、`notifications/*`（202 空体）、`ping`、`tools/list`、`tools/call`；解析错误 -32700、非法请求 -32600、未知方法 -32601、参数错误 -32602、内部错误 -32603。
- 工具映射：每个「手动执行」任务一个工具，名字 `task_<任务id 去横线>`，描述为「标题：描述」，入参 schema 留空对象（暂不映射任务入口变量）；`tools/call` 在主线程调用 `runTask`，返回已启动文案。
- 限额（C3）：并发上限 4（超出 429/-32000）、单客户端每分钟 120 次（429）、请求体沿用 HTTP 服务的 1MB 上限、单连接 30 秒超时；`McpEndpoint.debugSnapshot()` 可看当前并发。
- 边界：端点随 HTTP 服务器（HTTP 服务器触发任务运行期间监听其端口）提供，只接受 POST；`tools/call` 只回「已启动」，不等待任务结束。
- 验证：`McpEndpointTest` 6 项覆盖解析错误、未知方法、通知 202、缺 method、限流 429 与响应体格式。
- 待真机验证：Claude Desktop 等 MCP 客户端配置本机地址后能列出并调用任务工具。

## 107. 桌面动态快捷方式（AutoJs6 移植 B14）

- 位置：`utils/ShortcutUtil.java`、`ui/shortcut/ShortcutRunActivity.java`、`ui/shortcut/TaskPickerDialog.java`、任务页菜单「创建桌面快捷方式」、manifest。
- 行为：任务页菜单选「创建桌面快捷方式」→ 选手动任务 → `ShortcutManagerCompat.requestPinShortcut` 请求固定到桌面；快捷方式 id 为 `task_<任务id 去横线>`，图标/短标签取任务标题；点击进入透明执行入口，主线程 `runTask` 后立即结束，任务或服务缺失时 Toast 提示。
- 失效：任务删除时 `ShortcutUtil.disableForTask` 禁用对应快捷方式并显示「任务已不存在」；`updateLabel` 提供改名同步（当前未挂到改名流程）。
- 验证：`:app:assembleDebug` 通过。
- 待真机验证：桌面创建、点击直接运行任务、删除任务后快捷方式失效。

## 108. Tasker/Locale 插件入口（AutoJs6 移植 B12）

- 位置：`service/TaskerPluginReceiver.java`、`ui/shortcut/TaskerPluginEditActivity.java`、manifest。
- 协议：按 Locale 插件协议直接实现常量（未引入插件 SDK）——配置页响应 `EDIT_SETTING`，选任务后回传 `EXTRA_BUNDLE`（内含任务 id）与 `EXTRA_STRING_BLURB`；触发入口接收 `FIRE_SETTING` 广播并按任务 id 启动任务；`QUERY_CONDITION` 统一回「不满足」（本插件只提供动作不提供条件）。
- 安全说明：接收器必须 `exported="true"` 才能被 Tasker 广播，任何应用都可以发这个广播触发已配置的手动任务；只影响用户显式配置过的手动任务。
- 验证：`:app:assembleDebug` 通过。
- 待真机验证：Tasker 插件列表可见「点击助手任务」、配置后触发执行、Tasker 各版本触发差异。

## 109. 触发器事件稀释（AutoJs6 移植 C9）

- 位置：`service/TaskInfoSummary.java`。
- 行为：电量、网络、通知三类触发器会成串上报（状态抖动、通知刷新），同一类事件 300ms 内的后续上报合并成一次，避免同一任务被连开多份；其它触发器不受影响。
- 验证：`:app:assembleDebug` 通过。
- 待真机验证：快速切换 Wi-Fi/移动网络、通知连续刷新时只触发一次；原本就该连续触发的事件类型行为不变。

## 110. 加密任务包（AutoJs6 移植 C8）

- 位置：`utils/TaskPackageCipher.java`、`ExportTaskDialog`（导出对话框新增「加密导出」开关）、`ImportTaskDialog`（识别加密包并要求口令）、`AppUtil.showPasswordDialog`。
- 格式：8 字节魔数 `TTENC001` + 16 字节随机盐 + 12 字节 IV + AES-256-GCM 密文（口令经 PBKDF2-HMAC-SHA256、2 万次迭代派生成密钥）；文件后缀 `.ttp`。
- 行为：勾选「加密导出」后导出/保存都会先要口令；导入时按魔数识别，要口令解密，口令错或文件被改过（GCM 校验失败）提示「密码错误或任务包已损坏」。安全等级为混淆级，只防随手改任务代码，不防有意破解。
- 验证：`TaskPackageCipherTest` 6 项覆盖往返、同明文不同密文、错口令、篡改检测、明文识别、后缀。
- 待真机验证：真机导出 `.ttp` 后在另一台设备/关闭开关状态导入成功；错口令不崩溃。

## 111. 颜色距离算法集（AutoJs6 移植 A8）

- 位置：`utils/ColorDistanceUtil.java`、`ColorEqualAction`、`R.array.color_distance_type`。
- 算法：七种距离统一「距离 ≤ 阈值（0–255）」语义——完全相同（equal）、通道最大差（diff）、RGB 均方差（rgb）、人眼加权 2:4:3（rgb+）、色相角差（h，灰阶退回通道差）、色相+饱和度加权（hs）、OkLab 感知距离（oklab，按 sRGB 色域上界归一化）。OkLab 的 sRGB→线性光走 256 项 LUT，纯 Java 实现（自带 HSV/OkLab 换算，不依赖 `android.graphics.Color`）。
- 卡片：`颜色比较` 新增「距离算法」针脚（默认「通道差值」，与旧版逐通道比较等价，仅边界由 `<` 变 `≤`）；阈值针脚沿用原「RGB偏移」（默认 5）。
- 说明：方案里 A8 有条目定义但没排进任何一期，本轮补做。
- 验证：`ColorDistanceUtilTest` 9 项覆盖各算法边界、阈值边界与灰阶回退。
- 待真机验证：取色对比各算法结果、OkLab 在相近色上的区分度。

## 112. 契约测试补强与快捷方式改名同步

- 位置：`ActionContractTest`、`TaskPageItemRecyclerViewAdapter`、`ActionType`。
- 契约测试补强：除构造器与 `ActionInfo` 注册外，再校验每个动作源码里的 `super(ActionType.X)`——类型必须存在且已注册；第一次运行就发现 `CRYPTO` 与 `STRING_TO_SINGLE_SELECT` 被挤在同一行，后者对按行扫描的脚本不可见（枚举本身有效），已恢复为每行一个常量。
- 快捷方式改名：任务重命名后调用 `ShortcutUtil.updateLabel` 同步桌面快捷方式的短/长标签（此前只有删除时失效）。
- 验证：`ActionContractTest` 4 项通过（共 52 项单测）。

<!-- docgen:auto -->

## 113. 任务生命周期事件与订阅迁移（AutoJs6 移植补强 G4）

- 位置：`service/TaskRunnable.java`（`getRunId`/`finishOnce`）、`service/MainAccessibilityService.java`（`runTask`）、`bean/action/network/WebSocketConnectAction.java`、`ui/MainActivity.java`、`utils/event/EventBus.java`。
- `EVENT_TASK_STARTED(taskId, runId)` 在任务提交成功后发射；`EVENT_TASK_FINISHED(taskId, runId, interrupted)` 在 `finishOnce` 末尾发射（正常跑完与被停止各一次，事件里不带 `TaskRunnable` 强引用）。
- `WebSocketConnectAction` 改为订阅 `FINISHED` 按 `runId` 过滤释放连接（删掉手工 `runnable.addListener`），命中后自摘除监听器；`MainActivity` 订阅 `EVENT_ACCESSIBILITY_DISCONNECTED` 置「待重绑」标记，`onResume` 按标记（保留当场检查兜底）重绑。

- 验证：`app:assembleDebug` 通过；TaskLifecycleEventTest 覆盖事件参数形态、按 runId 订阅释放、顺序与无订阅快路径（该文件现共 5 项，另 1 项见 114）

- 待真机验证：停任务后 WebSocketUtil 连接数归零；无障碍断开重连后自动重绑

## 114. 传感器事件上总线（AutoJs6 移植补强 G6）

- 位置：`utils/sensor/SensorWaitManager.java`（`Waiter` 增加 `typeIndex`，命中时 `EventBus.emit(EVENT_SENSOR_CHANGED, typeIndex, values, accuracy)`）。
- 等待器自身保留直接置位快路径，总线供其它订阅者复用；同一传感器多个等待者各自收到事件并按自己的谓词过滤。

- 验证：`app:assembleDebug` 通过；`TaskLifecycleEventTest.sensorEventsReachAllSubscribersWithOwnPredicates` 与无订阅者 emit 基准（<100µs/次，宽松断言）通过

- 待真机验证：摇一摇/光照变化触发、任务停止后无监听残留

## 115. 金字塔层数档位（AutoJs6 移植补强 G9）

- 位置：`bean/action/image/FindImageAction.java`、`FindImagesAction.java`、`utils/ImageMatchUtil.java`（`resolvePyramidLevel`）、`task_strings.xml`。
- 两张找图卡在「金字塔加速」之后追加「金字塔层数」整数针脚（0–4，默认 0）：层数 0 且开关为真按自动 4 层，显式 1–4 直接按层数走，越界收敛到 0–4；`DisplayUtil` 的 `maxLevel` 透传，native 不改。
- 兼容：新针脚追加在末尾（该卡最后一个 `PinInteger`），旧任务针脚值按序恢复不受影响。

- 验证：`app:assembleDebug` 通过；PyramidLevelResolveTest 5 项通过

- 待真机验证：小模板（<40px）各层命中率与耗时、坐标像素级

## 116. 大响应自动落盘（AutoJs6 移植补强 G1）

- 位置：`utils/HttpUtil.java`（`requestWithAutoSave`/`streamToFile`/`savedResponse`，`HttpResponse` 增加 `savedFilePath`）、`bean/action/network/HttpRequestAction.java`。
- 未填「保存响应到文件」且响应超过 1MB 时自动流式落盘到缓存目录（`cacheDir/document`，文件名 `http_download_<时间戳>`）：先看 `Content-Length`，声明超阈值直接流式写；未声明边读边计数、超阈值把已读部分与剩余续写。
- 「已保存文件」输出落盘路径，`响应体` 写「已保存到 …（N 字节）」摘要；普通 JSON 仍走文本分支，超时/SSL/重定向逻辑不变。

- 验证：`app:assembleDebug` 通过（网络行为需真机）

- 待真机验证：10MB 响应不 OOM 且文件与服务器一致；普通 JSON 仍回文本

## 117. 真机实例化契约测试（AutoJs6 移植补强 G13）

- 位置：`app/src/androidTest/java/top/bogey/touch_tool/bean/action/ActionInfoContractTest.java`、`app/build.gradle.kts`（`testInstrumentationRunner` + `androidx.test:runner/ext:junit`）、`gradle/libs.versions.toml`。
- 遍历 `ActionType.values()`：断言 `ActionInfo.getActionInfo(type)` 非空、实例类与注册类一致、卡片类非空、标题可取到；再做一次 JSON 往返（toJson → `(JsonObject)` 构造器重建，针脚数一致）；豁免表与 JVM 测试一致（`INNER_START` + 三个变量动作）。
- 执行方式：真机在线时 `:app:connectedDebugAndroidTest`；test 依赖只进 androidTest 源集，不影响 APK 运行时。首次真机跑通即抓到三个变量动作的豁免缺失（无参构造由父动作带参创建，真机实例化会失败），豁免表对齐后全部通过。

- 验证：`app:assembleDebug` 通过；真机 connectedDebugAndroidTest 2 项通过（Redmi K70）

- 待真机验证：真机上每个可拖入动作都能经 ActionInfo 实例化；故意删一个注册字段时测试失败

## 118. 文档模板生成 --generate（AutoJs6 移植补强 G5）

- 位置：`tools/docs/docgen.py`、`tools/docs/doc_data.json`、`tools/docs/templates/changes.md.tpl`、根 `build.gradle.kts`（`generateDocs`）。
- `CHANGES.zh.md` 的 `<!-- docgen:auto -->` 之后由 `doc_data.json` + `string.Template` 渲染生成；`--generate` 重新生成整份文档（旧条目原样作为归档段），`--check` 增「生成结果与工作区文件逐字节一致」，数据缺字段/重复 id 报错并指行号；结构 lint 与 SHA-256 基线保留。
- 本轮起的条目（113+）全部进数据文件。

- 验证：`python tools/docs/docgen.py --check` 通过（含生成一致性）

## 119. 组合条件「条件列表」针脚（AutoJs6 移植补强 G7）

- 位置：`bean/pin/pin_objects/pin_list/PinNodeFilterList.java`、`ui/blueprint/pin_widget/PinWidgetNodeFilterList.java`、`ui/blueprint/selecter/multi_select/NodeFilterListDialog.java`、`dialog_node_filter_list{,_item}.xml`、`utils/tree/NodeFilters.java`（`fromType`/`fromList`/`parseRectParams`）、`FindNodeAction.java`、`PinSubType`/`PinInfo`/`GsonUtil`。
- `PinNodeFilterList extends PinList`（元素 `PinMap(PinString, PinString)`：类型 + 参数），新 `PinSubType.NODE_FILTER` 与 `PinInfo` 注册、`PinWidget` 精确类型构造器齐备；`GsonUtil` 按 `PinMultiSelect` 同款模式补注册（子类不继承父类 serializer，不注册会被当裸数组序列化）。
- 条件类型 14 种：text/desc/id/class 正则、area「左,上,右,下」与 9 个状态标志；`NodeFilters.fromList` 与固定针脚构造的过滤器 AND 合并；列表为空/非法类型不生效。
- 兼容：新针脚追加在 `reAddPins` 末尾，老任务默认空列表；NodePicker 与组合针脚之间没有既有预填链路，未强行接入。

- 验证：`app:assembleDebug` 通过；NodeFiltersFromTypeTest 9 项通过

- 待真机验证：列表条件与等价固定针脚命中结果一致；对话框观感；正则文本 + 可点击 + 区域组合

## 120. 事件驱动等待（AutoJs6 移植补强 G8）

- 位置：`utils/tree/EventThrottle.java`、`utils/tree/EventWaiter.java`、`service/MainAccessibilityService.java`（`handleAccessibilityEvent` 节流后发射 `EVENT_A11Y_EVENT`）、`bean/action/logic/WaitNodeAction.java`。
- `onAccessibilityEvent` 按事件类型分桶节流（100ms，窗口内容变化最多 10 次/秒）后上总线；`EventWaiter` 有界信箱 256（溢出丢最旧）、回调线程只入队，谓词在独立单线程执行并带剩余时间上限，事件静默按 `interval` 兜底采样一次，超时/中断即时退出、`close()` 注销订阅。
- `WaitNodeAction` 三种模式全部改事件驱动：「稳定」继续用内容指纹但由事件触发采样；任务被停止仍直接返回不写结果（与旧轮询版一致）。

- 验证：`app:assembleDebug` 通过；EventThrottleTest/EventWaiterTest 共 9 项通过

- 待真机验证：弹窗出现后 <200ms 继续执行；无事件页面仍兜底；停止立即中断

## 121. MCP tools/call 结果回传（AutoJs6 移植补强 G11）

- 位置：`service/McpEndpoint.java`、`utils/mcp/McpToolRegistry.java`、`service/TaskRunnable.java`（`isStopped`）。
- `arguments` 增加可选 `waitMs`（0–30000，默认 0）与 `resultVariable`（变量名或 id），坏参数在任务启动前返回 -32602；`waitMs > 0` 时主线程 `runTask` 拿 runnable，HTTP 线程 `getDoneOrStopped().get(waitMs)`，结束后从 `VariableSaver` 按 id/名字读变量作为 `structuredContent` 回传；超时回「仍在运行」（isError:false），被停止回「已停止」。
- `tools/list` 的入参 schema 同步声明 `waitMs`/`resultVariable`。

- 验证：`app:assembleDebug` 通过；McpEndpointTest 9 项通过

- 待真机验证：Claude Desktop 等客户端调用带等待的工具拿到变量结果

## 122. 设置声明表元数据（AutoJs6 移植补强 G12）

- 位置：`bean/save/setting/SettingDef.java`（新）、`SettingKeys.java`、`SettingSave.java`、`SettingSaver.java`、`special/` 7 个类、`app/src/test/.../SettingGuardTest.java`。
- `SettingDef<T>`（key、中文分类、默认值、`@StringRes` 标题、可选校验器）成为默认值单一事实源：64 个键全部转 def，`SettingSaver` 全部改 `new SettingSave<>(def)` / special 类增加 def 构造器，键名与 MMKV 落盘键全部不变。
- 守卫测试新增「def 完整可反射（key=字段名、分类非空、默认值非空）」与「SettingSaver 与 def 一一对应、构造不带第二参数」；为保证 `SettingKeys` 静态初始化里的 `Point` 默认值可在 JVM 反射，单测开启 `isReturnDefaultValues`（只影响 JVM 单测）。

- 验证：`app:assembleDebug` 通过；SettingGuardTest 5 项通过

- 待真机验证：设置项读写行为与升级前一致（默认值未变）

## 123. 任务执行注册表与观察者（P3 立项 C6）

- 位置：`service/TaskExecutionRegistry.java`（新，`TaskExecution`：runId/taskId/来源/开始时间/RUNNING/STOPPING/FINISHED）、`service/ITaskExeObserver.java`（新）、`service/MainAccessibilityService.java`、`ui/play/PlayFloatView.java`（`refreshRunningState`）。
- 运行中任务迁入注册表：`runTask` 登记（来源=开始动作类型，分支带标记）、`finishOnce` 的 onFinish 回调出栈；`getTaskRunnable/getRunningTask/isTaskRunning/stopTask/stopAllTask/cleanInterruptTask` 全部改走注册表；统一停止入口 `stopRunnable` 先 `markStopping`（通知观察者）再 `stop()`。
- 观察者：服务进程内挂一次，任务停止/结束刷新手动执行悬浮窗运行状态；`debugSnapshot()` 可见每个运行的来源/状态/耗时与最近结束的 runId；「单任务最长运行」按方案标注不做。

- 验证：`app:assembleDebug` 通过；TaskExecutionRegistryTest 7 项通过

- 待真机验证：任一入口停止后注册表与 isTaskRunning 一致；音量键/悬浮窗/开关任务不回归

## 124. Rhino 脚本卡（P3 立项 C2）

- 位置：`utils/script/ScriptEngineHost.java`、`script/api/ScriptApi.java`、`bean/action/logic/ScriptAction.java`、`app/build.gradle.kts`（`implementation(files("libs/rhino-1.7.15.jar"))`）、`app/libs/rhino-1.7.15.jar`。
- 沙箱：每次执行独立 `Context`；`observeInstructionCount` 阈值 1 万条 + 截止时间 + 停止标志三重中断；`ClassShutter` 只放行 `top.bogey.touch_tool.script.api.*`、java.lang 包装类型与 gson；`initSafeStandardObjects` 去掉 Packages/getClass/反射，java.io/java.net 不可达。
- 脚本 API（`api` 对象）：读写全局变量、按 id/标题执行任务（主线程启动）、写日志、HTTP GET/POST（包装 HttpUtil）、只读节点查询（包装 NodeSearchUtil）、可中断等待（受同一截止时间约束）；脚本不上主线程。
- `ScriptAction` 卡（逻辑组）：脚本文本、超时默认 3 秒、返回值、错误输出、「未达成」分支；失败/超时/停止给出可读错误。
- 依赖偏差：AGP 9.4 的文件型 `runtimeOnly(files(...))` 不会进 dex（多次验证），全量 jar 改走 `implementation`（约 1.4MB，满足 ≤1.5MB 增量）；`registerSlimJar`/`slimRhino` 保留为 A12 基础设施。

- 验证：`app:assembleDebug` 通过；ScriptEngineHostTest 8 项通过

- 待真机验证：简单脚本读变量/发 HTTP/写日志；死循环在超时后中止且任务线程恢复；APK 增量 ≤1.5MB（全量 jar 约 1.4MB 直接进 dex）

## 125. 语音识别卡（P3 立项 C5）

- 位置：`bean/action/system/SpeechRecognizeAction.java`（识别组）、`ui/BaseActivity.java`（`launcherRecordAudio`）、manifest（`RECORD_AUDIO`）、`speech_language` 数组。
- 平台 `SpeechRecognizer` 主线程创建 + `RecognitionListener`，任务线程带超时等待（最长等待默认 10 秒、结果数 1–10）；参数：语言（跟随系统/中文/英文）；输出：文本、是否最终、错误码；超时/停止 `cancel()/destroy()` 并注销，失败走「未达成」；未授权先走运行时权限弹窗（拒绝/无界面走失败分支）；不引 vosk。

- 验证：`app:assembleDebug` 通过

- 待真机验证：授权后识别短句输出文本；未授权/无网络/超时走失败分支；连续两次调用无崩溃或残留监听（部分机型依赖 Google 服务）

## 126. 定时调度抽象与 cron 触发（P3 立项 C7）

- 位置：`service/ScheduleManager.java`（新）、`utils/timing/CronExpression.java`（新）、`utils/timing/TimedTask.java`（新）、`bean/action/start/CronTriggerAction.java`（新）、`service/MainAccessibilityService.java`、`ui/InstantActivity.java`、`bean/save/task/TaskSaver.java`。
- 第一步：`ScheduleManager` 收拢 AlarmManager（`setAlarmClock` → 无精确权限回退 `setAndAllowWhileIdle`），`schedule(key, pi, atMillis)`/`cancel(key)`/`snapshot()`/`rescheduleAll()`（开机重建），时间/日出日落/倒计时/自动备份/延迟删除全部调用点迁入，`PendingIntent` key 规则不变。
- 第二步：`CronExpression` 五段式「分 时 日 月 周」支持 `*`、`?`、列表、范围、步长，日/周同时受限按标准 OR 语义，`nextAfter` 逐天扫描（上限 8 年）；`TimedTask` 持 cron 文本/时区/错过策略；`CronTriggerAction`（开始组）到点执行后经 doAction 记录真实触发时间（`ScheduleManager.recordLastFire`，MMKV 持久化）并重排下一次；错过策略「补一次」用「上次触发后的第一次期望时间 < now-1 分钟」判定（`TimedTask.missedSince`），重启后未到下一次触发点不误补、确实错过的立即补一次；缺精确闹钟权限时设计期报错、运行期降级。

- 验证：`app:assembleDebug` 通过；CronExpressionTest 13 项覆盖跨天/跨月/闰年 2-29/周序号/周日 0 与 7/OR 语义/步长/非法输入、无触发日与错过判定

- 待真机验证：现有时间/日出日落/自动备份/延迟删除不回归；cron 到点执行并重排；重启后恢复、错过只补一次；dumpsys alarm 观察耗电

## 127. 智能主题决策机（P3 立项 C11）

- 位置：`utils/theme/ThemeScheduler.java`（新）、`ui/setting/theme/ThemeSchedulerDialog.java`（新）、`dialog_theme_scheduler.xml`、设置页两套 `view_setting.xml`、`service/receiver/SystemEventReceiver.java`、`SettingKeys`/`SettingSaver`（3 个新键）。
- 策略可组合：壁纸取色（`WallpaperManager.getWallpaperColors(FLAG_SYSTEM)` API 27+ 主色写 `DynamicColorOption`，取不到回退固定主色，后台线程取色）；时段切换（复用 `ScheduleManager` 每天日间/夜间起点各排一次，到点切 `NIGHT_MODE` 并重排下一天）；设备状态（省电模式 → 夜间，监听 `ACTION_POWER_SAVE_MODE_CHANGED`）；手动夜间设置保留到下一个切换点。
- 设置页新增「智能主题」一行（两套布局同步，`SettingGuardTest` 兜底）+ 策略弹窗；服务重启自动重新取色/重排时段。

- 验证：`app:assembleDebug` 通过

- 待真机验证：换壁纸后主题色跟随（关闭后不跟随）；时段切换与手动夜间设置不打架；取色主线程开销可忽略

## 128. 查找控件移植（NodePicker 增强）

- 位置：`utils/ResourceResolver.java`（新）、`ui/blueprint/picker/NodePicker.java`、`NodePickerTreeAdapter.java`、`bean/other/NodeInfo.java`、`SavedNodeInfo.java`、`bean/pin/pin_objects/PinNode.java`、`pin_string/PinNodePathString.java`、`ui/custom/float_view/NodeInfoFloatView.java`。
- 选择器增强：候选按最小面积优先排序；同 id 控件继承已保存的 `NodeInfo`；窗口树经 `snapshotWindows()` 物化为冻结快照（构造时与 50ms 后各抓一次），打开后才移除的控件仍选得到；保存时按路径字符串 `findNode(getWindows(), false)` 回绑当前屏幕真实节点，找不到回退冻结副本；按匹配度打分、精确匹配失败回退次优结果。
- 状态过滤与资源反查（`ResourceResolver` 由 viewId/文案反查资源来源）接入选择器与控件预览窗。

- 验证：`app:assembleDebug` 通过

- 待真机验证：真机动态界面上的回绑命中率与预览观感

## 129. PinInfo 补注册变量与 UI 序列针脚子类型

- 位置：`bean/pin/PinInfo.java`。
- 补注册 `PinVariableString` 的 `VARIABLE_ID` 与 `ALL_VARIABLE_ID` 两个子类型，以及 UI 序列针脚的子类型；此前新建带这些针脚的卡片会因取不到 PinInfo 空指针，变量选择分支（`PinWidgetString`）与任务代码模板都依赖这两条注册。

- 验证：`app:assembleDebug` 通过

- 待真机验证：新建带变量针脚的卡片不崩溃

## 130. 悬浮窗服务令牌失效自愈

- 位置：`utils/float_window_manager/FloatWindow.java`、`FloatWindowHelper.java`、`service/MainAccessibilityService.java`、`ui/tool/log/LogFloatView.java`、`bean/save/log/LogSave.java`。
- 无障碍服务令牌失效（token invalid）时悬浮窗自愈重建；加窗失败退回应用内悬浮窗；日志悬浮窗按可见化状态恢复。

- 验证：`app:assembleDebug` 通过

- 待真机验证：服务重连/令牌失效后悬浮窗不消失、日志窗状态正确

## 131. 无障碍首次授权自动开启总开关

- 位置：`service/MainAccessibilityService.java`（`syncEnableState`）、`ui/MainActivity.java`、`ui/shortcut/ShortcutRunActivity.java`、`ui/setting/SettingView.java`、`SettingKeys`/`SettingSaver`（新键 `APP_SERVICE_MANUAL_OFF`）。
- 系统无障碍连接成功后，应用内总开关没开且用户没主动关过时自动补开并启用：授予无障碍权限后执行任务不再提示「无障碍服务未开启」，也无需回设置页再点一次总开关；回前台与快捷方式执行入口同样补同步，覆盖存量已授权用户。
- 用户主动关总开关（设置页开关）时记录标记，之后系统无障碍重连不再自动开启，暂停功能保持；重新开启或角标重启按钮会清除标记。

- 验证：`app:assembleDebug` 通过；`SettingGuardTest` 通过

- 待真机验证：新装授予无障碍后直接运行任务不再提示未开启；主动关闭总开关后重启手机仍保持关闭

## 132. 蓝图运行按钮误报文案拆分

- 位置：`ui/blueprint/BlueprintView.java`、`res/values/task_strings.xml`。
- 运行按钮找不到「手动执行」卡时不再复用「无障碍服务未开启」文案：任务里存在其它开始卡（传感器等）时提示按触发动作测试，完全没有开始卡时提示缺少手动执行卡，避免把任务结构问题误导成权限问题。

- 验证：`app:assembleDebug` 通过

- 待真机验证：传感器任务点运行按钮提示「由触发条件启动」；纯日志任务提示「没有手动执行卡」

## 133. 点击图片与点击颜色支持长按

- 位置：`bean/action/image/TouchImageAction.java`、`TouchColorAction.java`、`res/values/strings.xml`、`docs/卡片使用说明.md`。
- 两张卡在「未达成」之前追加「长按时长（毫秒）」数值范围针脚（默认 0~0，隐藏），与点击位置卡一致：大于 0 时在区间内随机取长按时长按住命中区域，否则按常规点击时长 50 毫秒；按压后等待该时长再继续，触摸点提示不变。
- 点击颜色卡开启「点击所有」时每个匹配区域都按同一长按时长执行；新针脚与「未达成」不同类，旧任务针脚值按序恢复不受影响。

- 验证：`app:assembleDebug` 通过

- 待真机验证：两张卡长按时长 0 与 1000 分别点击/长按同一按钮；点击所有时长按每个区域

## 134. 蓝图双指缩放打断平移导致的画面错位

- 位置：`ui/blueprint/CardLayoutView.java`、`ui/blueprint/BlueprintCamera.java`。
- 画布相机（offset/scale）改为事务式进出：`beginCameraTransient()`/`commitCameraTransient()` 成对持有临时态，背景拖动、平移动画、缩放条三个写者都先收尾再改；`updateCardsPos()` 在临时态期间直接返回，平移量不会再被「卡片坐标 + 画布 translate」叠加两次。双指缩放接管手势前先落定在途编辑手势（拖动补撤销记录、拽线把断线记账），「单指按住拖动后再落第二根手指」不再留下悬空连线与错位画面。
- 连线路径缓存改为「几何代际 + pinId」作键，卡片坐标/缩放一变就换代，不再依赖各处手动 `clear`。缩放与缩放条改完当帧 `updateCardsPos()`（连线用新 scale、卡片还是旧坐标会出现「一帧两套几何」，画面闪烁），只有边缘滚动仍合并到下一帧。
- `ACTION_POINTER_UP` 把平移基准交还给剩余手指，缩放后抬起一根手指可继续平移；`ACTION_DOWN`/`ACTION_UP`/`ACTION_CANCEL` 兜底提交临时态，状态不跨手势残留；边界自动滚动只在真正拖动的状态里执行。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（新增 `BlueprintCameraTest`：锚点缩放不跑偏、倍数边界、连续缩放无漂移）

- 待真机验证：单指按住拖动后落第二指缩放，松手/继续平移时连线仍贴着针脚；两指缩放后抬起一根手指可继续平移且不跳；拖动卡片中途落第二指，撤销里只有一条移动记录；拖拽连线中途落第二指，断线可撤销

## 135. 显示卡在缩放时被逐帧移除重加导致的跳动

- 位置：`ui/blueprint/CardLayoutView.java`、`ui/blueprint/card/ShowTextActionCard.java`。
- 「显示到屏幕上」卡的 `bringToFront()` 被重写成「挪到最底层」（`removeView` + `addView(0)`），而 `updateCardsPos()` 用「是不是最顶层」判断要不要跳过重排——该条件对它永远成立。于是捏合/框选这类每次坐标更新都调 `updateCardsPos()` 的操作，会把这张卡每帧摘下再挂回（整棵子 View 重挂、显示列表重建、父层反复 requestLayout），看起来就是卡片在捏合时来回跳。
- 改为只有确实还有普通卡排在它前面时才挪一次：卡片落到底层后不再重排，缩放期间不再有 View 树增删。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过

- 待真机验证：双指捏合时「显示到屏幕上」卡不再跳动/闪烁，且仍在其它卡片下方；缩放条拖动同样不跳

## 136. 传感器翻转支持方向选择

- 位置：`bean/action/start/SensorStartAction.java`、`service/MonitorService.java`、`service/TaskInfoSummary.java`、`utils/sensor/FlipDetector.java`、`res/values/strings.xml`、`res/values/string_array.xml`、`docs/卡片使用说明.md`。
- 「传感器」卡的「翻转」类型新增「翻转方向」下拉（默认「任意方向 → 屏幕朝下」）：屏幕朝上 → 屏幕朝下 / 屏幕朝下 → 屏幕朝上 / 任意方向 → 屏幕朝下；该针脚只在类型为翻转时显示，其余类型下隐藏但保留取值。
- 判定改为朝向状态机 `FlipDetector`：z 轴 ≥ 3 m/s² 记朝上、≤ -3 m/s² 记朝下、中间为过渡带，只在朝向迁移时触发并保留 1.5 秒冷却；`MonitorService` 把方向掩码随事件带出，`SensorStartAction.ready()` 按所选方向过滤。
- 旧任务没有「翻转方向」针脚时取默认值「任意方向 → 屏幕朝下」，即只在屏幕转为朝下时触发（此前朝下转朝上也会触发）；新针脚插在传感器类型之后，与旧任务的阈值针脚不同类，后续针脚值按序恢复不受影响。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（新增 `FlipDetectorTest`：三种方向、朝下→竖起→朝下只算任意方向、过渡带抖动不触发、冷却去抖）

- 待真机验证：扣下手机触发「任意方向 → 屏幕朝下」；扣下后拿起只对「屏幕朝下 → 屏幕朝上」生效；类型切到摇一摇/接近/光线时「翻转方向」针脚隐藏，切回翻转仍保留原选择

## 137. 翻转误触发修复与传感器监听去重

- 位置：`utils/sensor/FlipDetector.java`、`service/MonitorService.java`、`docs/卡片使用说明.md`。
- 误触发的两个原因：朝下只按 z 轴 ≤ -3 m/s² 判定（屏幕偏离竖直仅 18° 就算扣下），且直接吃原始加速度采样，走动/甩动/入袋的运动分量会被当成朝向变化。
- 判定收紧：朝下要求接近平放（z ≤ -6 m/s²，约与水平面夹角 52° 以内），朝上只要屏幕不再朝下（z ≥ -2）；新朝向需稳定 250 毫秒才提交，过渡带与瞬时过冲不再触发。翻转优先取平台融合的重力传感器（原始加速度留给摇一摇），缺少重力传感器时才对加速度 z 做一阶低通兜底。
- `MonitorService.startMonitor` 增加一次性保护：`onStartCommand` 每次 refresh 都会执行，此前重复注册传感器监听与安装卸载广播（实机 dumpsys 中同一进程挂着 9 条加速度连接）；现在只在服务创建时注册一次，`onDestroy` 复位。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（`FlipDetectorTest` 10 项：朝下要求接近平放、朝上只要离开朝下区、稳定窗口、过渡带不触发、冷却去抖）

- 待真机验证：正常手持/走动不触发翻转；扣在桌上触发「任意方向 → 屏幕朝下」；扣下后拿起触发「屏幕朝下 → 屏幕朝上」；dumpsys sensorservice 中 MonitorService 只剩一条加速度连接

## 138. 蓝图选中虚线框在画布平移时脱离卡片

- 位置：`ui/blueprint/CardLayoutView.java` 的 `dispatchDraw()`。
- 选中虚线框按内容坐标（`action.pos * 网格`）算出包围盒后只加一次相机 `offsetX/offsetY`；相机临时态（背景拖动、平移动画、方向盘）期间 `offset` 已包含整段平移、卡片由 `canvas.translate(panDx, panDy)` 呈现，框线再叠一次 `panDx/panDy` 就会比卡片多走一段——滑动时虚框逐渐偏离，离手后 commit 临时态才归位。
- 框选（长按空白拖框）与已选中卡片的框线共用同一段屏幕偏移，修正后两条路径都按内容坐标 + 当前相机偏移绘制。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过

- 待真机验证：选中卡片后按住空白处平移画布，虚线框全程贴着选中卡（含多选）；松手后不跳；长按空白拖框选择时虚框从起点跟随手指；方向盘/缩放条移动画布时虚框同步

## 139. 输出日志卡片的位置选择改为拖动预览

- 位置：`bean/action/normal/LoggerAction.java`、`ui/blueprint/picker/LogPositionPicker.java`、`ui/blueprint/picker/LogPositionMath.java`、`ui/blueprint/pin_widget/PinWidgetPoint.java`、`res/layout/float_picker_log_position.xml`、`res/values/strings.xml`、`docs/卡片使用说明.md`。
- 输出日志卡片的「窗相对屏位置」存的是相对「屏幕锚点」的偏移，原定位按钮打开的却是绝对坐标选择器（还带一个按该坐标点击屏幕的「播放」按钮），选到的坐标与实际提示框落点对不上，也看不到提示框最终会出现在哪。
- 现在点定位按钮直接进入全屏拖动选择：按当前「悬浮窗锚点」「屏幕锚点」把提示框预览摆到屏幕截图对应的位置，拖动预览框后保存，用预览框的锚点反推相对偏移；锚点不变，旧任务数据不变。
- 换算抽到 `LogPositionMath`（纯整数运算），覆盖 9x9 锚点组合的往返单测；其他坐标针脚仍走原选择器。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（新增 `LogPositionMathTest`：九宫格坐标、9x9 组合往返、默认底-底偏移、左上-左上偏移）

- 待真机验证：打开输出日志卡的位置定位，拖动预览框到不同位置保存后 X/Y 跟着变；运行任务，提示框出现在预览框锚点处；取消不改值；改不同悬浮窗/屏幕锚点后再选择仍一致；点选其他坐标卡仍打开旧选择器

## 140. 输出日志位置改为绝对坐标并移除屏幕锚点

- 位置：`bean/action/normal/LoggerAction.java`、`ui/blueprint/card/LoggerActionCard.java`、`ui/custom/float_view/ToastFloatView.java`、`ui/blueprint/picker/LogPositionPicker.java`、`ui/blueprint/picker/LogPositionMath.java`、`ui/blueprint/pin_widget/PinWidgetPoint.java`、`bean/action/ActionInfo.java`、`res/values/task_strings.xml`、`res/values/strings.xml`、`docs/卡片使用说明.md`。
- 屏幕锚点从 LOG 卡彻底移除：屏幕基准固定左上角，位置改存屏幕绝对坐标，不再有「相对屏幕锚点」这一层换算；其他卡片的屏幕锚点不受影响。
- 悬浮窗锚点保留为唯一的「对齐点」一行，默认「下」，决定提示框哪个点固定、文字变长时向哪边伸缩；它和「位置」只在「弹出提示」开启时显示，`LoggerActionCard` 监听开关变化重新评估两行可见性。
- 运行期新增 `ToastFloatView.showToastAt`，用「对齐点 + 绝对坐标」定位；选择器拖动后保存预览框对齐点的绝对坐标，并在预览框上画圆圈标出固定点。
- 按要求不做旧任务迁移：旧 LOG 卡片的屏幕锚点和相对 X/Y 不再有原解释，升级后按新默认值/新坐标语义处理。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（`LogPositionMathTest` 改为覆盖 9 种对齐点的左上角↔绝对坐标往返，以及默认「下」/「左上」的取值）

- 待真机验证：新 LOG 卡默认对齐点=下、位置为水平居中且屏幕 4/5 高处；拖动保存后 X/Y 变绝对坐标，运行任务提示框锚点落在预览圆圈处；对齐点改左上后重开预览，X/Y 变为左上角坐标；关闭弹出提示时对齐点/位置两行隐藏，重新打开恢复；取消不改值；其他带屏幕锚点的卡片保持原样

## 141. 翻转屏幕朝下判定收紧到 20 度

- 位置：`utils/sensor/FlipDetector.java`、`test/.../utils/sensor/FlipDetectorTest.java`、`docs/卡片使用说明.md`。
- 朝下阈值从 z ≤ -6 m/s²（约 52°）收紧到 z ≤ -9.2 m/s²（约 20°，`DOWN_MAX_TILT_DEG = 20`；平放约 -9.8，23° 约 -9.0、30° 约 -8.5 都落在过渡带）；朝上仍是 z ≥ -2，用于拿起时判定「朝下 → 朝上」。
- 稳定窗口从 250ms 提到 300ms，冷却仍为 1500ms；方向掩码、下拉选项和「任意方向 → 屏幕朝下」的语义不变，只是所有进入「朝下」的路径都必须真正接近平放。
- 翻转类型不读卡片的「阈值」针脚，因此本次是检测器常量调整，不新增设置键、XML 或卡片针脚；如果仍嫌灵敏，可把 `DOWN_MAX_TILT_DEG` 调到 15°（z ≈ -9.47）。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（`FlipDetectorTest` 覆盖 18.6° 稳定 300ms 触发、23°/30° 倾斜不触发、任意方向→朝下同样要求扣平、围绕新阈值抖动不触发、冷却窗口）

- 待真机验证：把手机平放扣在桌面触发「任意方向 → 屏幕朝下」；手持倾斜 30°~45° 或竖着晃动不触发；扣平后拿起触发「屏幕朝下 → 屏幕朝上」；连续快速翻转只按 1.5 秒冷却计一次

## 142. 翻转朝下阈值进一步收紧到 15 度

- 位置：`utils/sensor/FlipDetector.java`、`test/.../utils/sensor/FlipDetectorTest.java`、`docs/卡片使用说明.md`。
- 在 141 的 20° 基础上继续收紧：`DOWN_MAX_TILT_DEG` 改为 15°，对应 z ≤ -9.47 m/s²（平放约 -9.8；16.6° 约 -9.4、20° 约 -9.2、30° 约 -8.5 都不触发）。
- 300ms 稳定窗口、1500ms 冷却、朝上 z ≥ -2 和所有方向掩码语义均不变；只是「朝上 → 朝下」「任意方向 → 朝下」都要求真正接近平放。
- 测试同步改为 13.2° 稳定 300ms 触发、16.6°/20°/30° 倾斜不触发；仍不新增设置键、XML 或卡片针脚，需要再调时只改 `DOWN_MAX_TILT_DEG`。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（`FlipDetectorTest` 13 项：13.2° 触发、16.6°/20°/30° 不触发、任意→朝下、抖动与冷却）

- 待真机验证：把手机平放扣在桌面触发「任意方向 → 屏幕朝下」；手持倾斜 16° 以上或竖着晃动不触发；扣平后拿起触发「屏幕朝下 → 屏幕朝上」；连续快速翻转仍按 1.5 秒冷却计一次

## 143. 针脚值复制粘贴后不刷新显示

- 位置：`ui/blueprint/pin/PinView.java`。
- 针脚复制/粘贴按钮的粘贴分支用 `pin.getValue().sync(copyValue)` 就地改值、不换值对象；`refreshPin()` 自引入值控件缓存后只在值类型或值对象变化时重建，粘贴后输入框/开关仍显示旧值，退出重进任务才看到新值（值已写入并会保存）。
- 粘贴分支改为调用新增的 `rebuildWidget()`：清空控件缓存后重建值控件，立即显示同步后的值；撤销仍由 `beginValueEdit()`/`commitValueEdit()` 记一条 `PinValueCommand`。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（针脚粘贴属 UI 行为，没有单测覆盖）

- 待真机验证：两张「弹出提示」卡：A 的「内容」填 AAA 后点复制，B 的「内容」点粘贴立即显示 AAA（修复前 B 仍为空、退出重进任务后才显示）；复制后同类型针脚图标变粘贴、粘贴后恢复为复制

## 144. 浮窗提示框按系统栏安全区夹取

- 位置：`utils/DisplayUtil.java`（`getSafeArea`/`getSystemBarInsets`）、`utils/FloatPositionMath.java`（由 `ui/blueprint/picker/LogPositionMath.java` 迁入并扩展）、`ui/custom/float_view/ToastFloatView.java`、`ui/blueprint/picker/LogPositionPicker.java`、`test/.../utils/FloatPositionMathTest.java`。
- `DisplayUtil` 新增安全区工具：API 30+ 用 `getMaximumWindowMetrics()` + `getInsetsIgnoringVisibility(statusBars|displayCutout|navigationBars)`，与 `getRealSize()` 同用整屏基准；API 30 以下回退 `status_bar_height`/`navigation_bar_height` 资源；系统栏边距按当前屏幕尺寸缓存。
- 对齐点换算迁到 `utils/FloatPositionMath`，新增 `safeBounds`/`clampAnchor`/`clampAnchorX/Y`：锚点 → 提示框左上角 → 夹进安全区 → 反算锚点，纯整数；提示框比安全区还大时贴安全区左/上边界。
- `ToastFloatView` 在 `OnPreDraw` 等「本次文本」布局完成后再夹取（复用 Toast 时旧宽高不参与计算，尺寸为 0 时下一帧重试），与选择器共用同一函数，夹取确实改变位置时打 debug 日志；`LogPositionPicker` 预览拖动边界从选择器窗口改为安全区，保存坐标与运行时落点一致。
- 本次只做局部（Toast + 位置选择器）；`FloatWindowHelper.getShowArea()` 的全局夹取不动，其它浮窗位置卡行为不变。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（`FloatPositionMathTest` 11 项：9 宫格对齐点、左上角↔绝对坐标往返、安全区计算、左/右/上/下越界、超尺寸提示框；原 `LogPositionMathTest` 迁入该文件）

- 待真机验证：3 键/手势导航、刘海/挖孔、沉浸式、横屏、分屏下：LOG 提示框与位置选择器预览都不压状态栏/导航栏；选择器把提示框拖到最底，保存后运行任务落点与预览圆圈一致；复用 Toast 先短后长时，长文本完整可见；录制提示等 ToastFloatView 复用入口位置正常；其它浮窗默认位置与拖动保存不变

## 145. 坐标针脚改为整屏比例保存

- 位置：`bean/pin/pin_objects/pin_scale_able/PinPoint.java`、`PinPointMath.java`、`ui/blueprint/pin_widget/PinWidgetPoint.java`、`bean/action/normal/LoggerAction.java`、`ui/blueprint/pin/PinView.java`、`ui/blueprint/pin_widget/PinWidget.java`、`ui/blueprint/CardLayoutView.java`、`ui/blueprint/BlueprintView.java`、`test/.../PinPointTest.java`、`PinPointMathTest.java`。
- `PinPoint` 不再继承 `PinScaleAble`，内部由绝对像素 + 短边缩放改为整块屏幕比例：`getValue()` 按当前屏幕宽高解析像素、`setValue()` 反算比例，`getRatio()/setRatio()` 直接读写比例；`LoggerAction` 默认位置改用 `setRatio(0.5f, 0.8f)`，换设备/横竖屏/16:9/平板都由当前屏幕重新解析。
- 比例不做 [0,1] 夹取：`PointOffsetAction`、`CropImageAction` 偏移等仍可用负数/大于 1；屏幕宽高为 0 时保持原值/返回 (0,0) 防除零；`getValue()` 返回新对象，`sync`、`reset`、`cast`、`equals/hashCode`、JSON 往返按比例实现，删除无调用方的 `getValue(EAnchor)/setValue(EAnchor, Point)`。
- 旧任务不做迁移：`PinPoint(JsonObject)` 识别旧格式专有的 `screen` 字段后重置为 `(0,0)`，不做「>1 按当前屏幕归一化」的启发式。
- `PinWidgetPoint` 不再在 init 写回，输入/定位按钮都先 `pinBase.getValue()` 再逐轴写回，`updating` 标志抑制程序化 setText 递归；屏幕尺寸变化（`OnLayoutChange`）与 `BlueprintView.onConfigurationChanged` → `CardLayoutView.refreshPinView()` 两条路径刷新输入框，旋转后只改一轴不会写坏另一轴。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（`PinPointTest` 10 项：比例读写、负/大于 1、副本、reset/sync、新旧 JSON、copy/newCopy、equals/hashCode；`PinPointMathTest` 6 项：比例换算、越界、零尺寸、往返误差 ≤1px）

- 待真机验证：新 LOG 卡在 20:9、16:9、平板、横屏下默认位置都在当前屏幕约 80% 且不贴底；点位卡点击误差 ≤1px；旋转后输入框刷新，只改 X/Y 一轴另一轴不变；负偏移/超大偏移运算正确；旧 screen 格式点加载后为 (0,0)；复制粘贴、撤销/重做、任务代码 dump/apply、变量里存点、浮窗位置卡（手动执行/贴图/输入面板/列表选择/选择执行）默认值与拖动保存正常；连续编辑点位输入与打开含点卡的耗时无明显上升

## 146. 浮窗提示框在无保活悬浮窗时 inflate 崩溃

- 位置：`ui/custom/float_view/ToastFloatView.java`。
- 保活悬浮窗不存在时 `ToastFloatView.showToast` 退回应用上下文，而 `float_toast.xml` 的 `MaterialCardView` 要求 Material 主题，构造时 inflate 抛 `InflateException: The style on this component requires your app theme to be Theme.MaterialComponents`。
- 主题上下文取不到保活悬浮窗时，用 `ContextThemeWrapper(Application, Theme_TouchTool)` 包一层再 inflate；存在保活悬浮窗时仍用其主题上下文，保留 Activity 上的动态颜色。输出日志、任务录制提示等复用入口一并修复。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（该问题只在真机无保活悬浮窗时触发，JVM 单测无法覆盖 inflate 主题）

- 待真机验证：无障碍服务已连接但保活悬浮窗未建立（如开机/服务重连后未打开主页）时运行带「输出日志」的任务或打开任务录制，提示框能正常弹出且不再崩溃

## 147. WiFi 与蓝牙双向自动连接

- 位置：`bean/action/start/NetworkStartAction.java`（指定 WiFi 过滤）、`bean/action/start/BluetoothStartAction.java`（指定设备与仅连接时触发）、`bean/action/system/ConnectWifiAction.java`、`ConnectBluetoothAction.java`。
- 新增「连接 WiFi」「连接蓝牙设备」两张动作卡：只发起一次连接并在超时内等待结果，成功/超时分别走「执行」与「未达成」；WiFi 卡对已保存网络免密码，新网络需密码与安全类型。
- 连接能力由 Root 或 Shizuku 通道以 shell 身份完成：蓝牙用 A2DP/HFP 隐藏接口，WiFi 优先按 netId 连接已保存网络，未保存时回退 `cmd wifi connect-network`；设置页需选择 Root 或 Shizuku 超级用户通道。
- 触发器新增过滤针脚：网络触发器的「指定WiFi」为空时保持原行为，填写后同一段连接只触发一次；蓝牙触发器支持按设备名/MAC 筛选，并可只响应连接事件。
- 附带可导入任务包 `docs/examples/wifi-bluetooth-auto.tt`：正向/反向各一个任务，SSID 与蓝牙设备用 `WIFI_SSID_HERE`/`BT_DEVICE_HERE` 占位，导入后在卡片上替换即可。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（含 ActionContractTest 的动作注册/构造器校验）；生成的任务包已在真机完成导入，两个任务与连线/占位符正常显示

- 待真机验证：启用 Root 或 Shizuku 后连上指定 WiFi 能自动连接已配对的蓝牙音频设备；蓝牙设备连上后能自动连接指定 WiFi；未启用超级用户时两张卡走「未达成」并给出提示

## 148. Root 模式下连接 WiFi/蓝牙不再误报 Shizuku

- 现象：设置里已选 Root 模式，任务列表仍显示「需要开启并授权 Shizuku」。
- 根因：`ConnectWifiAction.check()` 与 `ConnectBluetoothAction.check()` 把 `PERMISSION_SUPER_USER` 硬编码为只接受 `1`（Shizuku），`2`（Root）被当成未授权；同时 `RootSuperUser` 没有连接实现，`ISuperUser` 的默认方法仍返回「请启用 Shizuku」。
- 修复：`RootSuperUser` 新增 `connectBluetooth`/`connectWifi`，通过 `su` 启动 `app_process` 辅助进程，先降权到 shell UID，再用隐藏 Binder 调 `IBluetooth.connectAllEnabledProfiles` 与 `IWifiManager.connect`；未保存的 WiFi 走 `cmd wifi connect-network`。
- 两张卡的检查改为只拦 `PERMISSION_SUPER_USER == 0`（未启用），错误文案统一为「需要 Root 或 Shizuku 超级用户权限」；删除只在 Shizuku 场景成立的 `check_need_shizuku_error`。
- 同步审计其余卡：`ExecuteShellAction`、`SystemSettingAction`、`TouchPointAction`、`LogcatStartAction`/`LogcatService` 用 `SuperUser.isValid()` 或「非 0」判断，Root 模式可通过，没有同类误报。

- 验证：`app:assembleDebug` 通过；辅助进程已在真机上以 shell 身份执行，蓝牙已配对设备列表和 WiFi 列表读取正常；Root 授权有效时走 `RootSuperUser` 辅助进程

- 待真机验证：Root 模式下两张连接卡不再出现 Shizuku 文案；已配对的蓝牙设备可连接，已保存 WiFi 可免密码连接

## 149. 倒立息屏防误触

- 位置：`utils/sensor/InvertDetector.java`（姿态判定）、`service/InvertSleepController.java`（生命周期/亮屏快判/持续监听/熔断/取消浮层）、`service/MainAccessibilityService.java`、`service/receiver/SystemEventReceiver.java`、`ui/setting/InvertSleepDialog.java`、`res/layout/dialog_invert_sleep.xml`、`res/layout/view_invert_sleep_cancel.xml`、两套 `view_setting.xml`。
- 判据：重力向量归一化后 `u = -ay/|g|`，`u ≥ cosθ` 视为倒立（θ 默认 30°，可选 20°/45°），带 15° 释放滞回与 400ms 基础去抖；平放与横屏时 `ay≈0`，天然不触发。
- 亮屏快判：`ACTION_SCREEN_ON` 后 400ms 内连续两帧命中立即锁屏；判不出来放行，由持续监听兜底。灭屏立即注销传感器，不使用 wake-up 传感器。
- 设置页新增「防误触」分组：开关、角度、保持时长（0–3 秒）、上划取消（延迟 2 秒，上划放行）、仅桌面与锁屏生效；设置键登记在 `SettingKeys`/`SettingSaver`，竖屏与横屏布局同步。
- 防锁死与熔断：本功能息屏后 1.5 秒内再次亮屏视为主动唤醒，放行到姿态恢复；10 秒内触发 3 次暂停 30 秒；来电响铃时不判定。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（InvertDetectorTest 8 项、SettingGuardTest 5 项）；真机确认设置页「防误触」分组与弹窗渲染、开关可打开、亮屏后出现「开始亮屏快判」日志

- 待真机验证：倒着拿手机约 1 秒息屏；息屏后仍倒着按电源键，亮屏后立即再次息屏；紧接着再按一次放行；转正后功能恢复

## 150. 倒立息屏功能卡片

- 位置：`bean/action/system/InvertSleepAction.java`（新卡）、`ActionType.INVERT_SLEEP`、`ActionInfo`、`ActionMap`（系统分组）、`task_strings.xml`、`service/InvertSleepController.java`（`refresh` 改为按新参数重建判定）。
- 卡片针脚：开关（布尔，默认 true）、翻转角度（单选 20°/30°/45°，默认适中）、去抖时长（单选 立即/1/2/3 秒）、仅桌面与锁屏（布尔，默认 true）。
- 衔接方式：执行时把四个值写入 `SettingSaver` 的同一组设置键，再调 `InvertSleepController.refresh()`；服务在连且亮屏则重建检测器，服务未连只落库、连上后 `attach` 自动生效；卡片与内部设置键同源（设置页入口已由后续条目移除）。
- 默认沿用原判定：重力向量 `u = -ay/|g| ≥ cosθ`、15° 释放滞回、400ms 基础去抖 + 额外保持、亮屏快判与持续监听逻辑不变。
- 文案与说明：卡片标题/描述/针脚文案进 `task_strings.xml`，`docs/卡片使用说明.md` 增加该卡条目与真机渲染图 `docs/cards/INVERT_SLEEP.png`，文档站页面已重生成。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（ActionContractTest 覆盖新卡构造器与注册、SettingGuardTest 通过）；真机卡片渲染器生成 INVERT_SLEEP.png，卡片显示 4 个针脚与默认值

- 待真机验证：任务里拖入「倒立息屏」并执行后，内部设置键更新；开关置 false 后倒立不再息屏

## 151. 倒立息屏收敛为功能卡片并补强亮屏复判

- 位置：`bean/action/system/InvertSleepAction.java`、`service/InvertSleepController.java`、`SettingKeys`/`SettingSaver`、两套 `view_setting.xml` 与 `ui/setting/SettingView.java`。
- 设置页移除「防误触」分组（开关、设置弹窗与摘要一并删除，`InvertSleepDialog.java`/`dialog_invert_sleep.xml` 删除），倒立息屏只保留系统分组的功能卡片作为唯一配置入口。
- 卡片保留四个针脚：开关、翻转角度（20/30/45°）、去抖时长（立即/1/2/3 秒）、仅桌面与锁屏；执行时写入 4 个内部设置键并调用 `InvertSleepController.refresh()`。
- 移除「连续唤醒放行」与「上划取消」：每次亮屏都执行快判，仍倒立即刻再次锁屏，避免息屏后在口袋中误亮屏；`INVERT_SLEEP_SLIDE_CANCEL` 键、取消浮层与 `view_invert_sleep_cancel.xml` 一并删除。
- 熔断、场景过滤、来电过滤、基础 400ms 去抖与持续监听判定逻辑保持不变。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（InvertDetectorTest、SettingGuardTest、ActionContractTest）；真机确认设置页不再出现「防误触」、卡片仍在系统分组、连续两次亮屏日志都出现「开始亮屏快判」

- 待真机验证：倒立息屏后在口袋/锁屏再次亮屏，仍倒立会再次息屏；把手机转正后正常使用；卡片开关置 false 后不再息屏

## 152. 倒立息屏随归属任务关闭而停止

- 现象：卡片开启倒立息屏后把任务关掉，功能仍继续生效——卡片写的是持久设置，与任务状态没有关联。
- 修复：卡片开启时把顶层任务 id 写入 `INVERT_SLEEP_OWNER`；`TaskSaver` 保存/删除任务、服务重新挂载时调用 `InvertSleepController.validateOwner()`，归属任务被关闭或删除就把 `INVERT_SLEEP_ENABLED` 置 false 并停止监听。
- 旧版本没有归属信息（owner 为空）时按同一规则关闭，避免升级后继续残留；下次执行卡片会重新绑定。
- 卡片执行后的 `refresh` 也会校验归属，在被关闭的任务里手动跑卡片不会让功能常驻。

- 验证：`app:assembleDebug` 通过；真机安装后日志出现「归属任务已关闭或删除，停止倒立息屏」，旧状态被清掉

- 待真机验证：卡片开启后关闭任务，倒立不再息屏；重新执行卡片恢复；删除任务同样停止

## 153. 倒立息屏严格绑定任务连线与启用状态

- 排查：卡片只有任务执行链一个入口（`refresh` 只由卡片调用），没有直接触发通道；「不连线也生效」是上一次执行写入的持久设置残留——旧校验只看归属任务是否启用，不看卡片是否还在任务里、是否接线、开关是否为真。
- 修复：`validateOwner()` 增加卡片有效性校验——归属任务里必须存在一张开关为 true、且沿执行输入回溯能挂到启用开始卡的卡片；否则关闭功能并停止监听。
- 触发点：任务保存/删除、服务重新挂载、卡片执行后的 `refresh`；编辑任务时断开或删除卡片，保存后功能随即失效。
- 限制：只沿 `ExecuteAction` 回溯，条件/循环等中间动作按已连接处理，避免误关；卡片位于工作子任务里时退化为任务级校验。

- 验证：`app:assembleDebug` 通过；真机安装后日志出现「归属任务已关闭或卡片已失效，停止倒立息屏」，说明归属任务里已找不到有效卡片

- 待真机验证：卡片接在启用开始卡下并触发一次后功能开启；断开连线/删除卡片/关闭任务并保存后功能关闭；重新接好并触发可再次开启

## 154. 必要权限自检（设置页手动触发）

- 位置：`utils/permission/RequiredPermissionChecker.java`（检测四项必要权限）、`utils/permission/PermissionCheckResult.java`（状态码 + 逐项状态 + 缺失清单）、`ui/setting/PermissionCheckDialog.java`（弹窗与逐项跳转）、`ui/setting/SettingView.java`、两套 `res/layout/view_setting.xml`、`res/values/strings.xml`。
- 检测范围只有必要权限：无障碍服务、通知（33+ 另查 `POST_NOTIFICATIONS`，任何版本系统关闭通知也算未授予）、悬浮窗（`canDrawOverlays`）、所有文件访问（`Environment.isExternalStorageManager`）；定位/蓝牙/精确定时等非必要权限不检测。
- 时机与处理：设置页「权限设置」首行「权限自检」手动触发，非阻断——全部授予只弹 Toast；缺项按「标题：用途」列出，点条目跳对应系统授权页（33+ 通知走运行时授权框；悬浮窗优先直达本应用开关页 `MANAGE_APP_OVERLAY_PERMISSION`，该页在部分 ROM 上被声明为需要系统级权限（MIUI 的 `INTERNAL_SYSTEM_WINDOW`），此时借已有 Root/Shizuku 会话以 shell 身份启动，二者都不可用才退回悬浮窗总列表），关掉弹窗可继续使用；入口行说明在进页面/回前台时刷新为「4 项必要权限均已授予」或「缺少 N 项必要权限」。
- 输出：`PermissionCheckResult` 返回 `CODE_OK`/`CODE_MISSING` 与每项 `STATE_GRANTED`/`STATE_DENIED`；每次手动检测写一条应用日志（如 `code=1 已授予 3/4 缺少：通知权限`）。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（新增 PermissionCheckResultTest 5 项：全授予/缺一项/全缺失/单项状态/空清单）

- 待真机验证：Redmi 23113RKC6C 真机：缺 3 项时弹窗列出通知/悬浮窗/所有文件访问；点通知弹系统授权框；点悬浮窗经 Root shell 直达 AppDrawOverlaySettingsActivity（普通应用启动被 MIUI 以 INTERNAL_SYSTEM_WINDOW 拒绝，intent 携带本应用包名）；授予通知后回到设置页，行说明由「缺少 3 项」自动变为「缺少 2 项」

## 155. 移除智能主题（C11）

- 位置：删除 `utils/theme/ThemeScheduler.java`、`ui/setting/theme/ThemeSchedulerDialog.java`、`dialog_theme_scheduler.xml`；`SettingView` 去掉入口点击与导入；两套 `view_setting.xml` 删掉「智能主题」行，并把「动态颜色」行改回本组末行圆角；`SystemEventReceiver` 去掉时段闹钟与省电模式广播；`MainAccessibilityService` 去掉服务启停时的取色/重排调用；`SettingKeys`/`SettingSaver` 删除 `THEME_SCHEDULER_STRATEGY`、`THEME_PERIOD_DAY_START`、`THEME_PERIOD_NIGHT_START` 三个键；`res/values/strings.xml` 删除 7 条相关文案。
- 行为：不再保留任何隐藏开关、回退分支或调度残留；本地的旧 MMKV 字段随之成为孤儿数据，不再被读取或写入。夜间模式与动态颜色仍由「偏好设置」里的独立开关控制。
- 文档：`AGENTS.md` 删除智能主题注意事项；本条保留在改动清单里作为移除记录。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（SettingGuardTest 校验设置键登记与两套布局同步）

- 待真机验证：设置页「偏好设置」不再出现「智能主题」行，动态颜色开关圆角正常；无障碍服务启停不再排主题闹钟

## 156. 清理未引用数据与构建残留

- 审计范围：资源（strings/colors/dimens/styles/arrays/layout/drawable/menu/navigation/anim/xml/mipmap，带临时探针校验）、Java 类/静态常量/实例字段、`SettingDef` 与 `SettingSaver` 覆盖、依赖 import、MMKV 裸键、清单权限重复项；去注释与字符字面量后复扫，排除只在注释里出现的伪引用。
- 删除：`ConnectWifiAction` 未引用的 `SECURITY_OPEN`/`SECURITY_WPA3`/`SECURITY_WEP`、`SystemSettingAction.CHANNEL_AUTO`、`TaskerPluginReceiver.ACTION_EDIT`；`AndroidManifest.xml` 里重复声明的 `WRITE_SECURE_SETTINGS`；`app/build.gradle.kts` 的 `registerSlimJar`/`slimRhino` 与 `preBuild.dependsOn(slimRhino)`（产物无任何依赖消费，全量 jar 才是实际打包内容）。
- 保留：`keystore/`（签名材料，非废弃数据）、`CmdResult.CREATOR`（Parcelable 反射用）、LICENSE 等；审计未发现未引用资源、类、实例字段、设置键或依赖。
- 同步：README「配置与主题」行改为「配置与权限」并去掉已移除的智能主题；AGENTS 的 Rhino 段落按没有 slim 派生的事实重写。设备上可能残留已移除功能的旧 MMKV 键，仓库内已无读取方，按不保留兼容逻辑的要求未加清理代码。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（SettingGuardTest/ActionContractTest 覆盖设置键与动作契约）；`docgen --check` 通过

- 待真机验证：装机后应用正常启动，设置页、连接 WiFi 卡与 Tasker 入口无异常

## 157. 精确定时权限跳转直达本应用开关页

- 位置：`ui/setting/SettingView.java` 精确定时开关的未授权分支。
- 现象：`Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM` 不带包名时只打开「闹钟和提醒」的应用列表，用户还要自己找本应用。
- 修改：intent 补 `package:` 数据后直接落在 `AlarmsAndRemindersAppActivity`（本应用开关页）；应用自身启动即可直达（真机用临时强制分支验证，验证后已还原），不需要 root/Shizuku 兜底，也没有新增回退分支。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过；真机跳转到 `AlarmsAndRemindersAppActivity`

- 待真机验证：未授权时点「精确定时」开关，直接打开本应用的「闹钟和提醒」开关页

## 158. 任务页顶栏入口收敛与空分类提示

- 位置：`ui/task/TaskView.java` 顶栏、`ui/task/TaskPageViewAdapter.java` 页容器、`res/layout/view_task.xml` 与 `view_task_page.xml`（含 `layout-land` 同名布局）。
- 顶栏：「导入任务」与「创建桌面快捷方式」收进搜索框右侧的「更多」菜单（`popup_task_menu.xml`，沿用 `Theme.TouchTool.PopupMenuRow` 样式），搜索框内只保留「清除搜索」。
- 空分类与搜索无结果时显示提示文案，并给「导入任务」次要按钮；按钮与菜单项都调 `TaskView.importTask()`，走同一条系统文件选择流程。空态由页内适配器的 `AdapterDataObserver` 切换，列表增删自动收起/展开。
- 文案：`menu_task.xml` 的 `cleanSearch` 标题由误用的 `@string/task_import` 改为新增的「清除搜索」，无障碍朗读与实际动作一致；新增 `task_search_empty`、`task_empty` 两条文案。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（170 项）；`docgen --check` 通过

- 待真机验证：任务页右上角为「更多」，点开有「导入任务」「创建桌面快捷方式」；分类无任务时显示「这个分类还没有任务」+「导入任务」，点击拉起系统文件选择器；搜索无结果时文案为「没找到匹配的任务」；横屏布局同样正常

## 159. 标签重命名与标签弹窗优化

- 入口与布局：标签管理弹窗用 `view_tag_manage_item.xml`，每条标签是「芯片 + 重命名按钮 + 删除按钮」三个独立入口；组间 16dp、组内紧贴，按钮 48dp 热区（6dp inset 保留 36dp 视觉），芯片 `maxWidth=220dp` 且超长省略，删除图标用 `colorError`；`view_tag_list_item.xml` 仍是被任务编辑、搜索历史复用的纯芯片，没有改动。
- 反馈与无障碍：空名、超过 20 字由 `TagNameUtil` 直接提示；重命名撞上已有标签先弹合并确认；删除确认带「N 个任务正在使用」（后台遍历，含子任务与任务内变量），删除后 toast；没有标签时显示空态提示；弹窗高度改为随内容收缩；两个按钮的 `contentDescription` 拼上标签名，TalkBack 可区分。
- 数据：`TagSaver.renameTag()` 改写 `TAG_DB` 列表与任务排序键，任务/子任务/任务内变量/全局变量的标签由 `Task.renameInnerTag`、`TaskSaver.renameTasksTag`、`VariableSaver.renameVariablesTag` 后台统一替换；`addTag` 改为去重并返回是否新增，读取 `TAG_DB` 时用 `LinkedHashSet` 清理存量重复项，任务/变量编辑弹窗重名改为勾选已有芯片。
- 方案文档：`docs/标签管理弹窗优化方案.md`。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（170 项）；`docgen --check` 通过

- 待真机验证：组间距与红桶/长名省略生效；空名提示「标签名不能为空」、重名提示「标签已存在」；重命名撞名弹合并确认；删除确认显示「1 个任务正在使用」；按钮描述为「重命名标签 9999」；任务编辑弹窗输入已有标签名会勾选原芯片且不新增

## 160. 蓝图绘制与交互移植（点击助手M 分析报告 §9）

- 位置：`CardLayoutView`（连线裁剪/缓存、网格批绘制、边缘自动滚动、按下态高亮、焦点脉冲）、`BlueprintGrid`（新）、`BlueprintEdgeScroll`（新）、`pin/PinView`、`card/ActionCard`、`card/DynamicPinsActionAdapter`、`utils/DisplayUtil`。
- 连线裁剪：原来两端卡片都要 `isNeedDraw()`，两张卡都在屏外时横穿屏幕的连线整条消失；改为「两张卡联合外接框（外扩 8 格）快速排除 + 逐连线 Path 包围盒精确裁剪」，可见区取 `(0,0,w,h)` 逆掉相机临时态平移后的范围，导出截图时 `capturing=true` 关闭裁剪。
- 连线缓存：`linkGeneration` 全局代际清表换成「两端槽位坐标 + 网格步长」几何版本，Path 与混合色渐变都按版本复用；缓存改两级 map（起始针脚 → 终点针脚）避免每帧拼 key，超 512/256 条时整组淘汰最久未用的起始针脚。
- 网格：逐条 `drawLine`、循环里改 `strokeWidth` 换成细线/粗线/中心线三组 `float[]` 各一次 `drawLines`；缩放后步长小于 4dp 时按 10 倍降级（最多两级），细线透明度随降级级数渐隐；默认缩放下外观与旧版一致。
- 拖动边缘自动滚动：原「每个 MOVE 事件固定 20px」换成按帧推进（16ms、48dp 感应带、2~10dp/帧、越靠边越快），停手不动也会持续滚动；拖卡片时按帧把卡片贴回指针，拖针脚/框选时同步刷新落点与选区。
- 按下态高亮：`ACTION_DOWN` 记下命中的卡片与针脚热区，画在卡片之上、框选虚框之下；抬起/取消/开始拖动即撤。针脚热区计算从 `ActionCard.getLinkAblePinView` 抽成 `getPinHitArea` 共用。
- 焦点脉冲：`focusCard` 改走相机事务（动画期间只平移画布，不再逐帧重排全部卡片），结束后触发 `ActionCard.startFocusAnim` 的闪烁。
- 针脚让位：`DynamicPinsActionAdapter` 的针脚列表配 120ms 移动动画（默认 250ms 在高缩放画布上显得迟滞），提交顺序仍回写 `action.getPins()`。
- 单手快速缩放沿用框架 `ScaleGestureDetector.setQuickScaleEnabled(true)`（双击后按住上下拖），不另写 GestureDetector 抢事件；行内文本编辑（报告 P2-9）按结论不移植。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（新增 BlueprintGridTest 4 项、BlueprintEdgeScrollTest 5 项）；真机打开蓝图、拖动卡片到边缘停手仍持续滚动、按下卡片出现高亮、无崩溃

- 待真机验证：平移/缩放时跨屏连线不再消失；0.2 倍缩放下网格线不刷屏；拖动到边缘停手仍持续滚动；针脚让位动画顺滑

## 161. 针脚连续让位与槽位坐标缓存（点击助手M 移植 P1/P2/P3）

- 位置：`card/PinReorderTouchHelper`、`card/PinReorderMath`（新）、`card/DynamicPinsActionAdapter`、`pin/PinView`、`pin/PinSlotGeometry`（新）、`card/ActionCard`、`CardLayoutView`。
- 连续让位（P1）：拖动中把拖动方向上的相邻行按指尖位移连续让开（只写 `translationY/X`，不改行序、不调 `notifyItemMoved`），指尖走过半行高度才提交换位，剩下半段由 120ms 换位动画补完——换位那一刻该行已经在换位后的格位上，所以不会先跳回原位再滑过去。让位最多只推到九成：拖得飞快时一个事件就能推满一整行，推满会让换位动画无内容可补、平移留在原地。
- 换位判定：`ItemTouchHelper.Callback.chooseDropTarget` 的默认实现要「整行都被拖过去」才认领目标（`getMoveThreshold` 调小也换不来更早的换位），这里覆写成「拖动方向上的相邻格位」；累计拖动方向按拖动起点的格位坐标算，不能直接取 `dX/dY` 的符号（每换一次位 translation 会反号）。
- 默认针脚守卫与写回：`PinReorderMath.canMove` 拦下区间里夹着默认针脚的换位；`writeBack` 只把可拖针脚按新顺序写回它们原来的槽位，默认针脚不动，数量对不上就整体放弃并还原行序（引用比较，`Pin` 没有值语义）。
- 让位收尾：手指退回、换目标或取消拖动时让位行在 120ms 内落回原位；刚换过位的那一行位移必须留给 `DefaultItemAnimator` 当动画起点，提前清零会让它先跳回原格位再滑过去。
- 槽位缓存（P2）：`PinView` 缓存「未乘缩放、相对卡片左上角」的槽位基准坐标，绘制时只做「基准 × 缩放 + 卡片位置」，不再每条连线每帧沿父链回溯 `getX`；失效点是 `PinView.onLayout`、`ActionCard.onLayout`、列表换行挂载、让位/落回位移，`USE_SLOT_CACHE` 置 false 可回旧路径。
- 每帧分配与颜色（P3）：框选/选中虚线的 `DashPathEffect`+`ComposePathEffect` 与区域 `RectF` 改成字段复用、按网格步长重建；绘制路径里的 `colorPrimaryVariant`/`colorPrimaryInverse` 改为构造时解析一次（主题变化随 View 重建）。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（190 项，新增 PinReorderMathTest 7 项、PinSlotGeometryTest 4 项）；模拟器上拖动动态针脚可连续让位并换位、跨默认针脚不换位、撤销/重做各一步、松手不残留位移、两卡连线在移卡与展开收起后端点仍贴槽，无崩溃

- 待真机验证：真机确认让位跟手无闪烁（与 APK 录屏对比）；0.2x/2x 缩放下拖动针脚让位方向与行高正确；横竖两向针脚列表都要试；gfxinfo 性能基线需真机取 3 次中位（模拟器数据被注入与软件渲染干扰）

## 162. 修复蓝图滑动时卡片不渲染与连线消失

- 位置：`CardLayoutView`（`isLinkNearViewport` 改用新增的 `getCardDrawnArea`、`dispatchDraw` 新增 `revealCardsInViewport`）。
- 连线消失：`isLinkNearViewport` 原来拿 `action.pos` 的内容坐标与视口比较，而视口用的是「子 View 摆放坐标」（内容 + 已提交偏移）。画布平移过之后两者差一个 offset：卡片在负内容坐标（如 -29,51 与 -41,102）时它们之间的连线被判成「离视口很远」整条剪掉，同屏的第一段连线因为起点卡的内容坐标恰好落在视口里而照常显示。改为按卡片实际摆放位置（`card.getX()/getY()` + 缩放后的宽高）比较。
- 卡片不渲染：平移手势期间子 View 不重排、可见性只在松手时统一重算，被平移带进可见区的卡仍是 `needDraw=false`（空显示列表），画面就只剩连线、松手才恢复。改为在 `dispatchDraw` 里按当前平移量把进入可见区的隐藏卡重新点亮；离开可见区不在临时态里做（出界卡由父容器裁剪，收尾统一重算）。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（192 项）；模拟器验证：卡片内容坐标 ≈3350、画布偏移 ≈-3000（旧逻辑必剪）时连线正常显示，慢速平移中途截图卡片随平移进入可见区即渲染；真机已装包，打开原任务复跑待确认

- 待真机验证：真机复跑原任务：①两段执行连线都在；②左右滑动过程中卡片与连线同步显示、不再只剩连线；③松手后无残留位移与阴影

## 163. 蓝图拖动卡片跟手优化（连续位移 + 最近格心落位）

- 位置：`CardLayoutView`（`moveSelectedCardsByPointer`、`updateCardPos` 增余量参数、新增 `settleCardDragOffset`、`getActionCard`）。
- 不跟手的三个来源：①数据位置按整格推进、累计满一格才刷新视图，卡片在原地等满一格再跳一格（高密度屏一格 ≈42px）；②起拖门槛用的是「一格」而不是触摸 slop，按下后要走满一格才动；③起步那段位移会一次性补跳给卡片，松手又按截断落位，观感是「跳一下再被拉回」。
- 改法：数据位置仍只写整格（撤销与落盘不变），视觉位置额外叠加「不足一格的余量 × 缩放」，卡片从此贴着指尖连续移动；起拖门槛改用系统触摸 slop，并在真正进入拖动时重置基准（起步不补那段 slop，不跳）；松手按四舍五入落到最近格心，`settleCardDragOffset` 把余量归零；边缘滚动期间的全量刷新（`updateCardsPos`）会保留拖动中的余量，不再把卡片抹回格心。
- 顺带：`getActionCard` 改成按子 View 反向顺序（绘制顺序即 z 序）直接命中，去掉每个触摸事件都新建列表再按 `indexOfChild` 排序（`indexOfChild` 本身 O(N)，整体 O(N²logN)），卡片多时拽线/点选不再每事件掉帧。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（192 项）；模拟器实测：指针走 40px→卡片位移 30px、走 68px→51px（= 位移 × 0.75 缩放，1:1 连续），松手 2.86 格按四舍五入落到 3 格（数据坐标同步为 6,11）；真机已装包待手感确认

- 待真机验证：真机拖卡手感（贴手、无跳动）、多选拖动、边缘滚动拖动、0.2x/2x 缩放下拖动；落点是否总在最近格心；拖动中连线端点是否同步跟随

## 164. 获取控件信息卡显示类型下拉多选

- 位置：新增 `bean/pin/pin_objects/pin_list/PinMultiSelectDropdown`（值类型，子类型 `MULTI_SELECT_DROPDOWN`）、`ui/blueprint/pin_widget/PinWidgetMultiSelectDropdown` 与 `PinWidgetMultiSelectDropdownAdapter`、`pin_widget_multi_select_dropdown.xml` / `popup_pin_multi_select_dropdown{,_item}.xml`；`PinInfo`、`PinSubType`、`GsonUtil` 注册新针脚类型；`GetNodeInfoAction` 新增「显示类型」针脚与输出过滤。
- 交互：字段显示已选类型标题（未选显示「全部」），点开锚定在字段下方的面板；面板带搜索框、可勾选、底部「清空」，勾选即时回写并回显在卡片上，不弹大对话框。选项只列本卡有对应输出的针脚类型（文本、控件身份、整数、条件、区域），没有输出的类型不出现，取「全部」时不过滤。
- 过滤：选中类型后，输出针脚按 `PinInfo` 的 Type+SubType 精确显隐；已连线的针脚始终显示，避免连线端点被藏掉。选中类型的扩展属性（原本 `hide`、半展开隐藏）临时改为显示，取消选择恢复原 `hide`，不破坏原「眼睛」三态。
- 存档：沿用 `PinMultiSelect` 的 values JSON 数组，元素为 `TYPE|SUBTYPE` 字符串；旧任务加载后字段为空、行为与改动前一致。新针脚插在「控件」针脚之后，与旧任务后续同类针脚不冲突，`reAddPins` 按值类型顺序恢复。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（197 项，新增 GetNodeInfoShowTypeTest 5 项，覆盖类型键、过滤、copy 与 Gson 往返）；模拟器（Android 14）实测：下拉面板展开、搜索无结果、清空、单选/多选后卡片只显示所选类型输出，均正常

- 待真机验证：模拟器验证已覆盖字段回显、搜索、清空、单/多选过滤与撤销；真机仅需复核下拉面板在不同缩放下的位置与软键盘避让

## 165. 修复添加自定义卡片时 PinReorderTouchHelper 强转崩溃

- 现象：添加「自定义开始/结束」「输入配置」「动态参数」「新建列表」等使用 `CustomActionCardAdapter` / `CreateListActionAdapter` 的卡片时，`CardFactory` 构造卡片抛 `RuntimeException`，根因是 `PinReorderTouchHelper` 构造函数把适配器强转 `DynamicPinsActionAdapter`，抛 `ClassCastException`。
- 改法：构造函数按 `instanceof DynamicPinsActionAdapter` 判断，只有动态针脚列表保留连续让位能力；其它适配器退化为 `DragViewHolderHelper` 的普通拖动——`chooseDropTarget` 回默认实现、`onChildDraw` 不推让位，`onSelectedChanged` 只记录 `beginPinReorder/commitPinReorder` 撤销边界。
- 影响：动态针脚列表的连续让位逻辑不变；自定义卡片、输入配置、动态参数、列表/字典卡恢复可添加、可长按拖动排序。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（198 项，新增 PinReorderTouchHelperTest 1 项）；模拟器（Android 14）添加自定义开始卡片不再崩溃，卡片与针脚控件正常创建

- 待真机验证：真机仅需复核自定义卡片/输入配置/动态参数/列表卡的长按拖动排序

## 166. 蓝图加载对齐 APK：任务差分保存 + 导入预检

- 位置：`TaskSave` 新增 `savedJson`，`setTask` 改为返回「是否变化」（`GsonUtil.toJson` 后与上次落盘 JSON 比对，首次懒取 `MMKV.decodeString`）；`TaskSaver.saveTask` 只在变化时回调 `onUpdate` 并重排 9 类触发器与 `InvertSleepController.validateOwner()`，新任务仍走 `onCreate`；`removeTask` 对解析失败的任务也清存档与日志；新增 `TaskImportChecker`、`ImportTaskDialog` 预检弹窗与 7 条 `task_import_problem_*` 文案。
- 行为：保存内容与上次一致时跳过写盘、不通知、不重建触发器（对齐 APK `wm1.e` + `an1.q`）；导入前把原始 JSON 与解析结果对照，提示未知动作类型/读不出来的动作/整任务读不出来/连线指向不存在的卡，点「导入」仍继续原有导入流程。
- 差异：加载仍在后台线程（APK 在主线程 `onCreateView` 同步解析）；任务缺失给 Toast 并返回（APK 抛 `IllegalArgumentException`）；保留本仓库的加密任务包与任务代码能力；导入预检与 APK 一样不校验变量。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（222 项，新增 TaskImportCheckerTest 3 项）；模拟器（Android 14，emulator-5554）安装验证：含未知动作类型的 `.tt` 以 VIEW 打开会弹「导入检查」（未知类型 1 张、动作读不出 1 个，点「导入」可继续进入导入框）；打开/返回任务后 `files/mmkv/TASK_DB` 修改时间不变（差分保存跳过写盘），拖动卡片后再返回修改时间更新（内容变化才写）

- 待真机验证：真机仅需复核导入预检文案与实际丢卡一致、差分保存后重启应用任务仍能正常加载

## 167. 蓝图加载与卡片/连线性能优化（视口窗口 + 批量挂载 + 内容坐标连线）

- 位置：`CardLayoutView`（视口窗口/批量挂载/检查与命中）、`CardLoader`（首批即就绪 + 后台填满 + O(N) 排序）、`LinkScene`/`LinkGeometry`/`BlueprintWindow`（新增）、`CardLayoutHelper`（可复用 Path）、`pin/PinView` 与 `card/ActionCard`（懒建值控件、热区缓存）、`utils/DisplayUtil`（主题色缓存）。
- 行为：超过 80 张卡的任务只物化「视口内全部 + 视口外至多一档预取」的卡片，首批非空立即就绪（搜索定位/日志跳转不再等全量），其余按帧预算在后台填；卡片批量入树只触发一次 requestLayout；连线路径改用内容坐标（网格 × 网格 + 槽位基准，不乘缩放），平移/缩放不再重建 Path，按颜色合并后一次 drawPath；命中检测只在按下时遍历卡片，针脚热区随槽位缓存失效。
- 约束：视口内的卡一张都不回收（缩得很小时可见卡可以很多），视口外预取以 `BlueprintWindow.MAX_LIMIT` 为上限；懒建的值控件在卡片进入可见区（预取环内）补建，卡片尺寸不跳变；导出截图/整图操作在 UI 线程先物化全部卡片并定稿连线列表，收尾按视口窗口回收。

- 验证：`app:assembleDebug` 通过；`testDebugUnitTest` 通过（235 项，新增 BlueprintWindowTest 4 项、LinkGeometryTest 5 项与 PinSlotGeometryTest 内容坐标 1 项）；模拟器（Android 14，emulator-5554，debug）压测-1000 任务：`BlueprintPerf load` 由 63.9s/120 张降到 633ms 首批、视口窗口填满 30s/115 张（该任务 20 列 6 格步长的密集图，可见卡就有 115 张）；600ms 级连续平移的 `gfxinfo` 由 50th 1650ms 降到 125ms、95th 200ms；卡片增删与撤销/重做、连线绘制、平移预取均正常

- 待真机验证：真机 release 需按报告 §8 复测首屏/帧时间/内存；P1-2（针脚行自绘）、P1-3（ViewPool）、P1-4/P1-5（任务摘要与异步保存）、P2（Canvas LOD）未实现

## 168. 蓝图千卡优化（P1-2~P2）：任务摘要与异步保存、复用池与尺寸缓存、自绘图标按钮、Canvas LOD

数据层：新增 `TaskSummary`/`TaskSummarySaver`（MMKV `TASK_SUMMARY_DB`，`__schema`=2）存标题/描述/标签/创建时间/根动作数/根动作类型集合/根开始动作启用态/搜索文本；触发器重排（`getTasks(Class)`/`getOrderTasks(Class)`）、标签、搜索、列表取 id 都先读摘要，只有摘要判定含该类动作的任务才解析，`resetAllMonitor` 只遍历四类监控触发器的任务；摘要缺失的老数据由后台解析存档 **JSON 树**（不构造 Task/Action）补齐，结构变化时升 `VERSION` 整体重建。`TaskSave.getOriginTask` 按上次落盘 JSON 串缓存解析结果，触发器重建一次保存多次取 origin 只解析一次。
保存：`TaskSaver.saveTask` 只在内存里换新任务对象（`setTaskInMemory`），序列化/差分/`MMKV.encode` 全在单线程 `task-save` 执行器里做，完成回主线程回调列表与触发器；按「开始动作 JSON 摘要」的触发器签名决定是否重建 9 类触发器，有变化时在保存线程先预热 origin；删除任务后在途保存因 `saves.get(id) != save` 作废。
列表：`TaskSaver.getTaskIds(tag)` 用摘要+中文排序+自定义顺序给出有序 id，列表按「摘要动作数从少到多」解析，每解析完一条 `insert(tag, task, ids)` 插到最终位置——上千张卡的大任务最后补，首屏不等它。
卡片：窗口回收的卡片进 `cardPool`（访问序 `LinkedHashMap`，上限 16，只复用同一 Action 对象），`obtainCard` 先取池；`CardMeasureCache` 两级键（内容指纹 + 动作 id）缓存尺寸，命中且尺寸未变直接 `setMeasuredDimension`，新卡按缓存尺寸一次 `EXACTLY` 测量；卡片工具条与针脚行的 14 个 MaterialButton 换成自绘 `BlueprintIconButton`（`setIconResource`/`setChecked` 兼容，选中态走 `state_activated` + `@color/blueprint_*`，描边/填充/水波纹自绘）。
P2 Canvas LOD：视口内可见卡 >150 或缩放 <0.3 时 `updateLodMode` 进 LOD——已物化卡片全部回收，`dispatchDraw` 用批量 Path 画代理卡（圆角矩形 + 针脚点 + 近似连线，标题在缩放 ≥0.4 时画），点一下代理卡 `materializeLodCardAt` 只物化那一张；可见卡 ≤150 且缩放 ≥0.3 时自动退出恢复真实卡片；`prepareTaskCapture` 先退出 LOD 再全量物化，避免导出空图。

- 验证：`app:assembleDebug` 与 `testDebugUnitTest` 通过（新增 `TaskSummaryTest` 6 项、`CardMeasureCacheTest` 4 项）；模拟器（Android 14，emulator-5554，debug）压测-1000：冷启动由 12.3s + 无障碍服务 ANR 降到 5.3s 首帧且无 ANR（服务连接不再解析无触发器的大任务，仅列表解析 1 次）；生成 1000 卡任务的保存在后台串行化 2641ms，主线程零 `Choreographer` 跳帧（改前 1401 跳帧/23.4s 冻结），开关任务状态改后重启仍保持；DELAY 卡单卡创建 100~130ms → <30ms，视口 115 卡填充 25.5s → 17~18s；0.31 缩放（375 张可见）LOD 平移无 `Choreographer` 跳帧告警，点代理卡物化 1 张，`lod off` 后恢复真实卡片；卡片工具条/针脚按钮图标、锁定态、水波纹与卡片值控件均正常显示

- 待真机验证：真机 release 需按报告 §8 复测首屏/帧时间/内存；LOD 为近似绘制（尺寸取实测缓存，缺缓存按网格估算），框选/拖卡需在真实卡片下操作；退出 LOD 瞬间要物化 ≤150 张卡（模拟器约 5~10s）

## 169. 虚拟屏能力移植与优化方案 v3 全量落地（P0/P1/P2）

- 新增纯 Java 显示核心：`DisplayProfile`（A1 建屏参数）、`DisplayCommand`（E3 按屏命令白名单）、`DisplayLease` + `DisplaySessionPool`（G1/A2 屏池与上限）、`DisplayKeepAlivePolicy`（A3 生命周期）、`DisplayRotation`（A5 方向锁定）、`WindowDumpParser`（C3 FLAG_SECURE）、`InjectResult`（B1 注入通道统计）与 `WindowedDisplaySession`（A6 窗口化）。
- `DisplayFlags` 增加兼容/默认/独占三档预设与「保留屏」标志；AIDL 从 22 起新增 `createDisplayEx/getDisplayFlags/getDisplayImePolicy/runCommandOnDisplay/setDisplayRotation`，Root 与 Shizuku 双端实现，Shizuku 侧补 `checkCaller()`（E2）。
- `DisplaySession`：消费者引用计数（无消费者不拷贝整帧）、零拷贝读、DPI-only resize 修复、profile 优先的 `syncGeometry`、黑屏/拒绝副屏探测、IME 结果回传、JPEG 参数编码。
- `TaskRunnable`：屏池租借 + 失败原因分级 + 注入通道聚合日志 + 主屏占用超时/继续/自动挪回 + 挂机保活 + 方向锁定 + 黑屏探测 + 录制；`Task`/`TaskCode` 增加任务级建屏参数与生命周期字段。
- 设置页新增建屏参数/保活/并发上限/flags 预设/主屏接管/挂机保活/预览穿透/录制/窗口化入口；任务菜单新增建屏参数与屏生命周期；运行悬浮窗新增所在屏与失败原因角标。
- 新增卡「移动应用到屏幕」（D2）与「应用流转」（F1）；「等待屏幕变化」增加 ROI/dHash/阈值；输入/粘贴卡在 IME 不可用时降级为节点 setText 或剪贴板注入。
- 测试：新增 L1 单测 DisplayProfile/DisplayCommand/DisplayLease/DisplayPolicy/DisplayRotation/WindowDumpParser/WindowedInputMapper/DisplayRouting 与夹具 FakeDisplayService，扩展 DisplayFlags/TaskDumpParser/FrameMath；新增真机契约 DisplayContractTest。
- 文档：卡片说明同步两张新卡与等待屏幕变化针脚；虚拟屏更新日志补充 v3 落地清单与剩余限制。

- 验证：`gradlew.bat :app:assembleDebug` 与 `:app:testDebugUnitTest` 通过（274+ 用例）；新增/扩展的 JVM 单测覆盖 A1/A3/A4/B1/C2/D2/D3/E3/G1/G2；真机契约测试在无特权通道时 Assume 跳过。

- 待真机验证：真机自检按《虚拟屏能力移植与优化方案》§6.3 十步执行；本机 Xiaomi 23113RKC6C / Android 17 安装 debug 包并打开虚拟屏设置页验证。

## 170. 蓝图拖卡「不跟手」修复（跟手速率按屏幕格距折算）

- 位置：`CardLayoutView`（`moveSelectedCardsByPointer`、`updateCardPos`、`getCardArea`）、新增 `ui/blueprint/card/CardDragMath`（含 `Tracker`）、`ActionCard.dragRest`、`PinView.getSlotPosInContent`。
- 不跟手的原因：整格位移按未缩放的**内容网格**（`gridSize`）折算，不足一格的余量又乘了一次缩放，两处错合成「卡片位移 = 指针位移 × 缩放」——默认缩放 0.75 时卡片只走指尖的四分之三，越拖越落在后面，松手停在离指尖四分之一的地方。
- 改法：整格与余量一律按**屏幕格距**（内容网格 × 缩放）折算，`CardDragMath.Tracker.update(targetX, targetY, gridSize, scale)` 保证恒有「整格位移 × 屏幕格距 + 余量 = 指针位移」；指针坐标与卡片位置同一坐标系，起拖时 `dragTracker.start()` 对齐基准，起步那段 slop 仍不补给卡片。
- 顺带：余量换算成内容坐标写进 `ActionCard.dragRest`，`PinView.getSlotPosInContent`（连线端点）与 `getCardArea`（选中虚框/框选）都叠加它，拖动时卡片、连线、虚框一起连续走，不再「卡片在走、连线钉在格上」；锁定的卡既不写数据也不叠余量。

- 验证：`gradlew.bat :app:assembleDebug` 与 `:app:testDebugUnitTest` 通过（283 项；新增 `CardDragMathTest` 覆盖 0.2~2 倍缩放下 1:1 跟手、来回拖动无漂移、余量不超半格、非法格距不除零）。真机 Redmi K70（dae279cb，默认缩放 0.75、屏幕格距 31.5px）逐事件实测：指尖从拖起点走 205px 卡片同步 205px（旧实现为 154px），松手 409.5px 处按四舍五入落到 7 格（220.5px）。

- 待真机验证：真机拖卡手感（0.2x/0.75x/2x 缩放）、多选拖动、拖动中连线端点与选中虚框是否贴住卡片、边缘滚动拖动、松手是否总落最近格心。

## 171. 蓝图选中虚框线宽随任务变化修复（共用画笔的线宽要显式给）

- 位置：`CardLayoutView.dispatchDraw`（选中/框选虚框、拖动中的临时连线）、`LinkScene.draw`。
- 原因：`linkPaint` 是画布共用的描边画笔，虚框与临时线直接沿用它当时的线宽——有连线时 `LinkScene` 画完停在「内容网格/4」，而一条连线都没有的任务里 `LinkScene` 提前返回、线宽留在 Paint 默认的 0（发丝线），于是同一份代码在不同任务里画出来一会儿粗一会儿细。
- 改法：在屏幕坐标里画的两处各自显式 `setStrokeWidth(scaledGrid / 4f)`（与缩放、与连线粗细一致），不再依赖画笔残留状态；`LinkScene` 提前返回时也把线宽还原成「内容网格/4」，不把 0 留给后续绘制。

- 验证：`gradlew.bat :app:assembleDebug` 与 `:app:testDebugUnitTest` 通过（283 项）。真机 Redmi K70 实测（同一缩放：虚线周期 63px、屏格 31.5px）：有连线任务与无连线任务的虚框线宽都是 8~9px（= 屏格/4）；修复前无连线任务的线宽/半周期 = 0.05（1px 发丝线），有连线任务为 0.30。

- 待真机验证：0.2x/2x 缩放下虚框线宽是否仍与网格同步、任意任务（有/无连线）虚框是否一致、长按空白框选与拖动针脚时的临时线粗细。

## 172. 虚拟屏残留与一键释放无效修复（启动对账 + 释放代次）

- 位置：`service/display/DisplayBootstrap.java`（新增）、`DisplaySession.java`、`WindowedDisplaySession.java`、`DisplaySessionPool.java`、`IDisplayService.java`、`ShizukuService.java`、`RootDisplayBinder.java`、`ShizukuDisplayService.java`、`RootDisplayService.java`、`ShizukuSuperUser.java`、`RootSuperUser.java`、`TaskRunnable.java`、`DisplaySettingActivity.java`。
- 启动对账：新进程第一次建屏前（以及特权通道重连后）先对当前显示服务 `releaseAllDisplays()`，清理上一进程残留的旧屏；同一服务实例只做一次，建过屏后不再清理，避免误释放正在使用的屏。
- 释放可校验：`releaseAllDisplays()` 由 void 改为返回释放数量；一键释放先递增代次并失效会话，再释放特权进程里的屏，最后清空屏池并枚举系统 `touch-tool`/`touch-tool-root` 屏回传“已释放 N 块、仍有 M 块”；设置页角标同时显示池内与系统真实数量。
- 防即刻重建：`TaskRunnable` 记录本次运行的屏代次；一键释放后旧运行下一次取屏直接回退主屏并记日志，不再立刻把刚释放的屏建回来。
- 通道生命周期：Shizuku/Root 断开时清空对账标记，重连后重新对账；Shizuku 连接回调里的同步清理改为后台执行，避免阻塞主线程。

- 验证：`app:assembleDebug` 通过；`app:testDebugUnitTest` 通过（FakeDisplayService 同步 int 返回值）。真机 Xiaomi 23113RKC6C 安装 261209_2350：设置页显示“池内 0 块 · 系统 0 块”，一键释放返回实际数量；建屏后强杀 App 再启动，新进程会走一次启动对账。本机 Shizuku UserService 存在频繁断开/重连，稳定通道下的完整残留回归待复测。

- 待真机验证：真机 Xiaomi 23113RKC6C / Android 17：Debug 包装机通过；窗口化建屏后 `cmd display get-displays` 可见 `touch-tool`，释放日志输出 `一键释放虚拟屏 epoch=... released=... remaining=...`。受本机 Shizuku UserService 频繁重连影响，需在稳定通道下复测“建屏→强杀→重启→自动清理”。

## 173. 设置页应用列表权限（必要权限第 5 项）

- 位置：`AndroidManifest.xml`（已有 `QUERY_ALL_PACKAGES` 声明）、`utils/permission/RequiredPermissionChecker.java`、`PermissionCheckResult.java`、新增 `AppListAccessPolicy.java`、`ui/setting/PermissionCheckDialog.java`、`ui/setting/SettingView.java`、两套 `res/layout/view_setting.xml`、`res/values/strings.xml`、新增 `app/src/test/.../AppListAccessPolicyTest.java`、`utils/AppUtil.java`。
- 权限：`android.permission.QUERY_ALL_PACKAGES` 是 Android 11+ 的 normal 权限，安装时授予，应用内没有运行时申请；设置页新增「应用列表权限」行与说明弹窗，权限自检从 4 项变 5 项。
- 检测：声明级 `checkSelfPermission` + 可见性启发式（`getInstalledApplications` 第三方计数为 0 且启动器可见第三方应用时判受限）；检测异常按可用处理，避免误报；厂商隐私开关（HyperOS「获取应用列表」）无公开 API，只能检测与引导。
- 交互：行状态「已授予 / 未授予或受系统限制」；点行说明用途与系统路径（应用信息 → 权限管理 → 其他权限 → 获取应用列表 → 始终允许），并跳厂商权限页（失败退回应用详情）；权限自检文案的「4 项」改为 `%1$d` 动态数量。

- 验证：`gradlew.bat :app:assembleDebug` 与 `:app:testDebugUnitTest` 通过（新增 `AppListAccessPolicyTest` 4 条）；真机 Redmi K70（HyperOS V816）验证：新装包默认拒绝时 `resetApps: 1`、检测 `第三方=0 启动器=57 → false`，设为始终允许后 `resetApps: 418`、`第三方=343 启动器=58 → true`，行显示「已授予」，自检显示 5 项缺 4 项。

- 待真机验证：低版本（API < 30）设备与 MIUI 部分裁剪场景尚未真机回归；检测限制已写入设置行文案与方案文档。

## 174. 脚本卡执行语义与编辑体验补强（解释模式 + return + 试运行）

- 位置：`utils/script/ScriptEngineHost.java`、`bean/action/logic/ScriptAction.java`、`script/api/ScriptApi.java`、新增 `ui/blueprint/selecter/select_script/ScriptEditDialog.java` 与 `res/layout/dialog_script_edit.xml`、`ui/blueprint/pin_widget/PinWidgetString.java`、`res/values/task_strings.xml`、`docs/AutoJs6脚本执行能力移植与JS卡片设计.md`。
- 引擎：Context 显式 `setOptimizationLevel(-1)`（ART 不能加载 Rhino 生成的 JVM 字节码）并设 `VERSION_ES6`；新增 `executeFunction` 用 IIFE 包一层，脚本顶层可直接 `return`，行号不偏移。
- 线程：脚本改为在任务线程同步执行，去掉「另起线程 + await/resume」的写法，避免脚本已结束、任务线程才进入暂停的竞态。
- API：`api.wait` 改名为 `api.sleep`——Rhino 会把 `wait` 解析到 `Object.wait(long)` 并抛 `IllegalMonitorStateException`；HTTP 超时取卡片剩余时间，调用后再 `checkStop()`；试运行用只读 API（拒绝写变量、执行任务、POST）。
- 编辑：脚本文本旁新增铅笔按钮，打开全屏等宽编辑器；支持插入示例、5 秒只读试运行、结果面板（返回值/错误/耗时/日志）；字符串资源里的双引号必须写成 `\"`，否则 aapt 会吞掉引号导致示例变成未定义变量。
- 真机契约：新增 `androidTest/.../ScriptActionDeviceTest`，在 ART 上直接调用 `ScriptAction` 验证「结果写入返回值 / 运行错误写入错误针脚 / 任务停止不写结果」3 项。

- 验证：`gradlew.bat :app:testDebugUnitTest` 通过（`ScriptEngineHostTest` 12 项、全量 291 项）；`:app:assembleDebug` 通过；`:app:connectedDebugAndroidTest` 通过（`ScriptActionDeviceTest` 3/3、`ScriptLinkDeviceTest` 2/2、`CardSmokeDeviceTest` 6/6、`CardSmokeIoDeviceTest` 4/4、`AllCardsMountDeviceTest` 1/1；`DisplayContractTest` 因无 Root/Shizuku 显示通道按 assumption 跳过）。真机 Redmi K70（23113RKC6C / Android 17）安装 debug 包：脚本卡编辑器中「插入示例 → 试运行」返回 `1`、耗时 `36–37 ms`、日志 `当前值：0`；引号未转义时正确报 `ReferenceError: "计数" is not defined`。

- 待真机验证：真机已验证编辑器、只读试运行、`ScriptAction` 执行体与整条任务图连线（成功/未达成分支），详见条目 175。

## 175. 脚本整链路与卡片真机冒烟（任务代码注入 + 全量建卡）

- 整链路手动验证：真机任务 LINK 手工连「手动执行 → 脚本」并运行；成功脚本返回值 `42`、错误为空；失败脚本错误为 `ReferenceError: "missingVariable" is not defined. (script#1)`，`未达成` 连到输出日志时日志出现 `[3] 输出日志`。
- 任务代码注入：新增 `ScriptLinkDeviceTest` 2 项，`TaskCode.dump`/`apply` 恢复连线后分别跑成功 `执行` 与失败 `未达成` 分支，两个下游脚本只跑对应一个。
- 卡片行为冒烟：新增 `CardSmokeDeviceTest` 6 项（数值加/乘/除/模/比较/表达式、文本拼接/替换/截取/分割、布尔/非、JSON、列表/字典、条件分支、延时、日志、连线按需计算）与 `CardSmokeIoDeviceTest` 4 项（文件写读存在删除、写剪贴板、日期/时间/电量、坐标/区域偏移）。
- 全量建卡：新增 `AllCardsMountDeviceTest`，在真机主线程把 232 张卡片（4 个非卡片动作除外）逐一物化成视图，全部成功；连同 `ActionInfoContractTest` 的 236 种实例化/JSON 往返覆盖全部动作类型。
- 修复：`GetBatteryStatusAction` 在 `TaskInfoSummary` 尚未收到电量广播、`BatteryInfo` 为空时直接解引用崩溃，补空值保护并保持针脚默认值。

- 验证：`gradlew.bat :app:testDebugUnitTest` 291 项通过；`:app:connectedDebugAndroidTest` 新增 5 个测试类共 16 项全部通过（`ScriptActionDeviceTest` 3、`ScriptLinkDeviceTest` 2、`CardSmokeDeviceTest` 6、`CardSmokeIoDeviceTest` 4、`AllCardsMountDeviceTest` 1），全量建卡约 250 秒。真机任务日志持久化在 `cache/log/<taskId>`，成功/失败分支均按上述结果核对。

- 待真机验证：Redmi K70（23113RKC6C / Android 17）：手动连线的成功/失败分支、任务代码注入整链路与 232 张卡片建卡均通过；未覆盖的点击/应用/OCR/网络/传感器/Shell 等卡需要外部能力，按各自验收流程执行。

## 176. 底部三 Tab 页常驻不重建：任务↔设置切页长帧从 350ms 降到 100ms 以内

- 结构：三个底部 Tab 页从导航图拆出，由 `MainActivity` 常驻持有（`add`/`hide`/`show` + `setMaxLifecycle`），切页只做显示切换与 300ms 滑动动画，不再销毁重建视图；蓝图、虚拟屏、模型管理三个二级页仍走导航图，入口收敛为 `MainActivity.openBlueprint` / `openSettingPlayView` / `openModelManagerView`，导航起点换成无界面的 `HomeFragment`。
- 重活挪出主线程：设置页的缓存目录大小、必要权限自检（两遍已安装应用枚举，结果缓存 30 秒并与 `onResume` 合并）、虚拟屏能力探测（Shizuku 跨进程）全部改后台算完回填；LLM 摘要只看密文（`hasStoredApiKey`）不再解 Keystore，并做实例内缓存。
- 首帧减负：设置页「权限设置」「任务设置」两组共 22 行抽成 `view_setting_permission_block.xml` / `view_setting_task_block.xml`，用 `ViewStub` 在首帧画完后补齐；竖屏与 `layout-land` 两套布局同步，`SettingGuardTest` 仍校验两边 id 一致。
- 反馈与转场：目标页视图还没建时先显示一帧骨架顶栏再建页滑入，动画在目标页视图就绪后才开始，不再出现「半程滑入」；同时修掉程序化同步选中项时 `BottomNavigationView` 撤销选中（返回后指示器停在旧页）的问题。
- 实测（Redmi K70 / debug 包，`dumpsys gfxinfo` 单次切页）：任务→设置 350ms 单帧 → 101ms（首次绘制）/ 22ms；设置→任务 117–150ms → 20–26ms 且无 >40ms 帧；任务→工具 48ms → 48–69ms。

- 验证：`gradlew.bat :app:testDebugUnitTest :app:assembleDebug` 通过；真机连测 6 次切页无 200ms 以上长帧；返回键、蓝图页往返、设置页滚动、横竖屏切换均手工验证通过。

- 待真机验证：无障碍服务启用下的任务实际执行、悬浮窗批量选择模式、深链 `INTENT_KEY_OPEN_TASK`、进程被回收后的 Tab 状态恢复尚未逐项验证。

## 177. 蓝图平移/缩放的「卡片被隐藏」与阴影闪烁：窗口按实测尺寸判定 + 收尾强制重算

- 位置：`ui/blueprint/CardLayoutView.java`（`actionWindowRect`/`isInWindow`/`cardIntersectsViewport`/`applyWindow`/`revealCardsInViewport`/`commitCameraTransient`/`restoreShadowsAfterSettle`/`flushWindowQueue`/`logViewportGaps`）。
- 窗口判定改用实测尺寸：`applyWindow`/`isInWindow` 过去按「3×2 格」估算矩形判视口与预取，估算值比真实卡片小得多，左上角刚出屏、身体还压着屏幕的卡会被当成视口外回收（`removeView` + 进复用池）。现在优先取 `ActionCard.measuredSizeOf`（未乘缩放，按 `scale` 折算），没量过才退回 3×2 格；回收前再用 `cardIntersectsViewport`（卡片实际屏幕矩形，临时态叠画布平移量）兜底，压着屏幕的一律保留。
- 平移收尾必须重算窗口：`prefetchForPan` 会把 `lastRefreshVp` 提前写成本次窗口，先停手再松手时偏移与预取时一致，`refreshMaterializedWindow` 的去重条件会整段跳过窗口重算，最后进入视口的卡永远留在队列里。`commitCameraTransient` 现在先 `lastRefreshVp.setEmpty()` 再刷新，并用 `flushWindowQueue` 兜底取一次队列。
- 点亮前先落位：`revealCardsInViewport` 不再用隐藏卡陈旧的 `getX/getY` 判相交（窗外卡不刷新位置），改按「数据位置 × 屏幕格距 + 相机基准」算它真正会落在哪里，再 `updateCardPos`。
- 阴影恢复分帧：平移期关阴影保留（`SHADOW_OFF_DURING_PAN` 可整体切换为阴影常驻），但恢复动作从收尾同一帧改到 `postOnAnimation` 的下一帧，避免「N 张卡 elevation 0→8 + 全量重排 + 窗口刷新」挤在一帧。
- 埋点（`BlueprintPerf` 标签）：窗口刷新打 `keep/visible/cards/queue`，`viewport gap@commit|scale` 在「视口内有动作却没有可见卡片」时 `Log.w`（无视图只在队列已空时才算缺口），队列兜底 flush 单独打一行。

- 验证：`gradlew.bat :app:assembleDebug :app:testDebugUnitTest` 通过（291 项）；真机 debug 包冒烟：非虚拟化任务打开蓝图、多次平移无崩溃且无 `viewport gap` 告警；临时把 `BlueprintWindow.VIRTUALIZE_THRESHOLD` 置 0 强制走虚拟化，同一任务打开/平移/重进，日志 `window keep=6 visible=4→5 cards=1→6 queue=5→0` 正常、无 gap 告警，验完已改回 80。

- 待真机验证：双指缩放（`ScaleGestureDetector`/`onScaleEnd`）无法用 adb 单指手势覆盖，未验证；阴影切换的观感差（平移中无阴影、抬手后约 30 个灰阶的整屏跳变）需高帧率录屏才能量化；卡片数 >80 的真实大任务未构造，窗口回收/补卡路径由强制虚拟化的 6 卡任务代理验证。

## 178. 设置页选择组选项文字整条不可见：opticalCenterEnabled 在首次布局前写坏内边距

- 现象：设置页「自动备份」「并行分支上限」「手势节奏」「通知来源」「超级用户」等选择组展开后只看到黑色/白色胶囊，选项文字（含选中项与未选中项）整条不可见；折叠时行说明里的当前档位文字正常。
- 原因：选择组胶囊按钮来自 `widget_setting_select_button_horizontal.xml` / `widget_setting_select_button_vertical.xml`，两者设了 `app:opticalCenterEnabled="true"`。Material 1.14 的 `MaterialButton.setOpticalCenterEnabled(true)` 会 post 一次 `updatePaddingsAndSizeForWidthAnimation()`，它直接读 `originalPaddingStart/End`（此时仍是 `Integer.MIN_VALUE`）写左右 padding；可折叠行先收起、展开时先 `measure` 后布局，post 一定先于首次 `onLayout`，于是左右内边距被写成约 -21 亿像素，文字整条被推到按钮外，背景与点击不受影响。
- 修复：两个按钮布局删除 `app:opticalCenterEnabled`，并在文件头加注释防止再加回；`SettingWidgetSelect` 的折叠时机注释改为说明「构造期宽度为 0、展开动画测不出高度」。
- 界面：胶囊按钮恢复等宽；选中项为主题色实心 + 对比色文字，未选中项为浅色底 + 主题色文字，浅色/夜间、竖屏/横屏均可见。

- 验证：`gradlew.bat :app:assembleDebug :app:testDebugUnitTest` 通过；真机 Redmi K70（23113RKC6C / Android 17，serial dae279cb）安装 debug 包验证：自动备份四项（不备份 / 1天 / 3天 / 7天）、通知来源两项（无障碍 / 通知服务）文字均可见，点选「1天」后选中项变实心、折叠说明显示「1天」，再改回「不备份」；添加卡片选择窗的「预设 / 任务 / 变量」与左侧「开始 / 事件 / 逻辑 …」分组文字均可见；夜间模式与横屏重复验证通过；旋转与夜间设置已恢复。

- 待真机验证：其他厂商 ROM 的 Material 库实现未逐台复测；系统字号放大到最大时选项文字是否仍完整未单独回归；`opticalCenterEnabled` 的光学居中效果未保留（该项只影响几个像素的视觉居中，本次以文字可见为先）。

## 179. 冷启动/回前台卡顿：无障碍重启的解绑与重绑等待移出主线程

- 现象：强停应用或无障碍服务掉线后重新打开，首屏绘制前会卡住数秒。真机 `am start -W` COLD 6.9s，logcat 里 `MessageMonitor` 报 `onResume took 3024ms`、`Choreographer Skipped 369 frames`；服务已启用但没有连上时，每次回到前台都会再卡一次。
- 原因：`MainActivity.onResume` 直接调用 `A11yServiceController.restart`，内部 `waitUnbound(2s)` + `waitBound(3s)` 都在主线程；服务未连接时启动必走这条同步路径，服务刚连上时 `onResume` 被再次触发还会再走一次。
- 修复：`A11yServiceController` 新增 `scheduleRestart`：1 秒去重 + `scheduled` 单飞标志，后台线程延迟 300ms 再检查，服务已连接就不拆；`MainActivity.onResume` 与 `BootReceiver` 改走 `AppUtil.scheduleAccessibilityRestart`。`restart` 本身仍是设置页手动重启与自愈逻辑使用的同步实现。
- 结果：真机冷启动 6.9s → 0.93~0.97s，热启动 203ms；把服务从启用列表移除后启动同样不卡，8 秒内后台把服务写回启用列表。

- 验证：`gradlew.bat :app:assembleDebug :app:testDebugUnitTest` 通过；真机 Redmi K70（23113RKC6C / Android 17，serial dae279cb）force-stop 后连续两次 `am start -W` COLD 926ms / 969ms；无障碍服务从启用列表移除后启动 971ms，8 秒内服务重新出现在启用列表；logcat 不再出现 `onResume took` 与 `Skipped 369 frames`。

- 待真机验证：未在无 WRITE_SECURE_SETTINGS、未开 Shizuku/Root 的机型上逐台验证；`restart` 失败时的恢复原值兜底未改动。

## 180. 退出蓝图后任务分组跳回第一个：进入前记住当前分组并落盘

- 现象：任务页切到非首个分组后打开任务蓝图，返回任务页时顶部分组标签回到第一个分组。
- 原因：蓝图是导航二级页，`TaskView` 不经过 `onPause`；`lastSelectedTag` 只在离开页面/视图销毁时写入，`onCreateView` 恢复不到当前分组就停在 TabLayout 默认的第一个。进程被回收后静态字段还会丢失。
- 修复：任务列表点击进入蓝图前显式 `saveSelectedTag()`；`TaskView` 增加 `TabLayout.OnTabSelectedListener`，用户切组时立即写 `SettingSaver.TASK_LAST_GROUP`，进页面时读回；`onResume` 与标签列表刷新后都用 `restoreSelectedTag()` 兜底，恢复期间用 `restoringTag` 抑制监听回写，避免中间态覆盖设置。
- 结果：真机「自动任务」分组打开/退出蓝图后保持该分组；force-stop 后重开仍恢复到该分组；切到「首页跳过」后直接 force-stop，重开也恢复到「首页跳过」。

- 验证：`gradlew.bat :app:assembleDebug :app:testDebugUnitTest` 通过；真机切到「自动任务」打开任务 666 蓝图再返回，选中项保持「自动任务」；force-stop 后重开仍为「自动任务」；切到「首页跳过」后 force-stop，重开恢复「首页跳过」；旋转手机与任务/工具/任务切 Tab 后均保持原分组。

- 待真机验证：分组被重命名或删除时仍按原逻辑回退第一个分组；首次安装时 `TASK_LAST_GROUP` 为空，不恢复。

## 181. 任务卡片加载：并发解析 + 加载态占位，列表不再空白后逐张蹦出

- 现象：冷启动和切换分组时，任务列表先空一屏，卡片再一张张淡入；解析期间还会闪一下「该分类没有任务」。
- 原因：`TaskPageViewAdapter.refresh` 在单条后台线程里串行反序列化整任务（真机 logcat 单个任务 60~480ms），每条 `notifyItemInserted` 都触发一次布局与入场动画；`reset` 先把列表清空，`updateEmptyState` 在解析途中就按 0 条显示空分类提示；主界面首帧后 1200ms 固定预热「设置」页（`commitNow` 建整页），正好压在列表首屏上，真机实测主线程卡 700ms；`BaseActivity.onStart` 还在主线程读写无障碍安全设置。
- 修复：列表改为「并发窗口 4」解析，解析完一条就插到它在 id 列表里的最终位置，顺带把删除/切组后的过期回调按 generation 丢弃；`TaskPageItemRecyclerViewAdapter` 增加 loading 态，页面一建就显示环形进度，只有解析结束仍为空才显示空分类提示与导入按钮；`MainActivity` 的「设置」页预热改成任务列表首屏就绪后再延 400ms（另留 5s 兜底），不再和卡片解析抢主线程；`BaseActivity.restartAccessibilityServiceBySecurePermission` 的 `Settings.Secure` 读写移到后台线程，Toast 仍回主线程。
- 结果：真机 debug 包冷启动 `am start -W` COLD 约 0.85~1.0s；logcat `TaskList` 记录首条 0.15~0.65s、全部 0.45~0.94s（改前实测首条 0.73s、全部 1.23s 以上）；切分组先显示环形进度，不再闪「该分类没有任务」；设置页预热不再插入列表首屏。

- 验证：`gradlew.bat :app:assembleDebug :app:testDebugUnitTest` 通过；真机 Redmi K70（23113RKC6C / Android 17，serial dae279cb）force-stop 后多次 `am start -W` COLD 890~1000ms，logcat `TaskList: 自定义卡: 9 条, 首条 159~655ms, 全部 451~940ms`；切到「未分类」立即截图可见居中环形进度；空分组加载完仍显示空分类提示。

- 待真机验证：只在 debug 包 + 上述真机验证；release 构建未单独计时。解析并发窗口 4 是为了不占满公共线程池，任务特别多时全部补完仍要数百毫秒。

## 182. 虚拟屏单屏约束、生命周期与目标应用声音

- 位置：`service/display/DisplaySessionPool.java`、`DisplayLease.java`、`DisplayBootstrap.java`、`DisplayProfile.java`、`DisplayWindowFloatView.java`（新增 `DisplayTouchMap`，删除 `WindowedDisplaySession`）、`service/TaskRunnable.java`、`bean/action/app/OpenAppAction.java`、`CastAppAction.java`、`utils/audio/AppMuter.java`、`utils/selfcheck/CompatibilityCheck.java`。
- 单屏：屏池键只由「参数档位 + flags 预设」决定，`acquire` 先复用池里任意一块活屏，参数不同的请求也复用（记日志），同一时刻最多一块虚拟屏；上限被空闲屏占满时先 `evictIdle` 回收。
- 取消第二块小窗屏：`WindowedDisplaySession`（按悬浮窗 300dp 单独建屏）删除；悬浮窗改为镜像当前虚拟屏的帧（`ImageView` + 消费者引用计数 + `DisplayTouchMap` 反算注入），关窗只释放它自己建的屏；兼容性自检改为向屏池租借/复用，不再另建屏。
- 生命周期：`ensureClean` 在池里还有租约时跳过（通道重连不再释放正在用的屏）；`sweep` 对屏上仍有应用的留池屏只续期不回收；任务收尾若屏上还有本次启动的应用，改用 `releaseKeeping` 保留到空闲，避免「任务结束屏和声音一起消失」。
- 声音：删掉启动/流转到虚拟屏时的 `PLAY_AUDIO=ignore`，改为启动前 `AppMuter.ensureAudible()` 把遗留 ignore 修回 default；`restore/recover` 命令失败时保留账本等下次修复；建屏/释放/任务收尾打一行「虚拟屏清单[原因] N 块：#id 宽×高」。

- 验证：`gradlew.bat :app:compileDebugJavaWithJavac :app:testDebugUnitTest` 通过（新增 `DisplayTouchMapTest`，`DisplayProfileTest.poolKeyOnlyDependsOnProfileAndFlags` 覆盖单屏键）；真机验证步骤：跑虚拟屏任务后 `adb shell dumpsys display | grep touch-tool` 只应有一块，`appops get <pkg> PLAY_AUDIO` 不应为 ignore，任务结束后屏上应用仍在跑时屏保留到空闲。

- 待真机验证：Redmi K70（23113RKC6C / Android 17，serial dae279cb）Root 通道验证；Shizuku 通道只按同一套 IDisplayService 走，未单独复测。

## 183. release 构建被 lint 拦下：Shizuku 反射取 ActivityTaskManager 显式抑制

- 现象：`gradlew :app:assembleRelease` 在 `lintVitalRelease` 失败，报 `ShizukuService.java:1005 Reflective access to getService is forbidden when targeting API 37 [BlockedPrivateApi]`，只能加 `-x lintVitalRelease` 绕过。
- 原因：targetSdk 37 起 lint 对隐藏 API 反射查得更严；这段反射本来就用 try/catch 兜底，拿不到会退回 `dumpsys activity activities` 解析。
- 修复：`activityTaskManager()` 加 `@SuppressLint("BlockedPrivateApi")` 并注明兜底路径，release 构建恢复正常。
- 结果：`assembleRelease` 通过；同时补上 `signingConfigs`（读 `keystore/keystore.properties`，STORE_FILE 相对 keystore/），有该文件时 release 直接用仓库密钥签名、产物可直接安装，文件缺失时退回未签名构建不阻断打包。
- 另加 `-PappIdSuffix=.rel`：release 可生成 `top.bogey.touch_tool.rel`、桌面名「点击助手Rel」的并存包（不传时仍是原包名），产物文件名也带后缀，避免与默认包互相覆盖。

- 验证：`gradlew.bat :app:assembleRelease` BUILD SUCCESSFUL，产物 `app/build/outputs/apk/release/app-release-unsigned.apk` 约 32.2MB（debug 约 35.8MB）。

- 待真机验证：签名证书 CN=TouchTool（SHA-256 A42142BE…）；设备上已装的旧 release 包（261020_1312）是 CN=Base 证书，覆盖安装会 INSTALL_FAILED_UPDATE_INCOMPATIBLE，需先卸载旧包（会丢旧包数据）。

## 184. 工具页新增「已安装插件」入口与 OCR 插件列表

- 位置：`ui/tool/ToolView.java`、`ui/tool/plugin/InstalledPluginView.java`、`InstalledPluginAdapter.java`、`InstalledPluginLoader.java`、`res/navigation/nav_main.xml`、`res/layout/view_tool_installed_plugin*.xml`、`utils/AppUtil.java`。
- 数据源：`PackageManager.queryIntentServices` 按 action `top.bogey.ocr.OcrService`（与清单 `<queries>` 一致）枚举已安装插件，同包多个服务只保留一条并按应用名称排序。
- 列表展示应用图标、名称与包名，整行点击用 `ACTION_APPLICATION_DETAILS_SETTINGS` + `package:` 打开系统应用详情页，打不开时 Toast；工具页新增「已安装插件」卡（`tt://open_tool?installed_plugin` 深链），列表页右上角与空态都提供刷新，无插件时显示图标、说明与刷新按钮。
- 文档：`docs/UI组件说明.md` 第 8 节与 `docs/ui/images/tools-installed-plugin*.png` 三张截图。

- 验证：`gradlew.bat :app:assembleDebug :app:testDebugUnitTest` 通过；真机：工具页显示新入口，空态与刷新正常；临时安装声明该 action 的示例插件后刷新出现列表，点行打开 MIUI「应用信息」页，卸载后刷新恢复空态。

- 待真机验证：Redmi K70（23113RKC6C / Android 17，serial dae279cb），debug 包 `top.bogey.touch_tool.debug`；示例插件为临时测试包，已卸载；真实 OCR 插件应用与协议行为未验证。

## 185. 「已安装插件」支持 YOLO 插件协议并合并展示

- 位置：`ui/tool/plugin/InstalledPluginType.java`、`InstalledPlugin.java`、`InstalledPluginLoader.java`、`InstalledPluginAdapter.java`、`InstalledPluginView.java`、`res/layout/view_tool_installed_plugin_item.xml`、`AndroidManifest.xml`、`res/values/strings.xml`。
- 识别：插件协议从单一 OCR action 改为枚举 `top.bogey.ocr.OcrService` 与 `top.bogey.yolo`，按包名合并；同一应用多个服务或同时支持两种协议只保留一条，OCR 插件保持原逻辑可用。
- 展示：列表新增类型标签「OCR 插件」「YOLO 插件」「OCR / YOLO 插件」，空态文案改为 OCR / YOLO；点击行仍用 `ACTION_APPLICATION_DETAILS_SETTINGS` 跳系统应用详情页。
- 清单：`<queries>` 增加 `top.bogey.yolo` action，避免 Android 11+ 包可见性过滤；文档同步更新 `docs/UI组件说明.md` 第 8 节与列表/空态截图。

- 验证：`gradlew.bat :app:assembleDebug :app:testDebugUnitTest` 通过；真机 Redmi K70：已安装 `top.bogey.yolo`（260302_2019）时「已安装插件」显示 Yolo / YOLO 插件 / top.bogey.yolo，点行打开 MIUI「应用信息」页；临时安装 OCR 示例插件后两行同时出现且 OCR 行可跳转，卸载后 YOLO 行保留；临时禁用 YOLO 包刷新显示新空态，恢复启用后刷新恢复列表。

- 待真机验证：Redmi K70（23113RKC6C / Android 17，serial dae279cb），debug 包 `top.bogey.touch_tool.debug`；OCR 示例插件已卸载，YOLO 包已恢复启用；YOLO 插件的模型 AIDL 调用未接入。

## 186. 设置页「池内 / 系统」角标实时刷新

- 位置：`service/display/DisplayLease.java`、`DisplaySessionPool.java`、`ui/setting/DisplaySettingActivity.java`、`app/src/test/.../DisplayLeaseTest.java`、`docs/虚拟屏更新日志.md`、`tools/docs/display_guide_data.json`。
- 事件源：`DisplayLease` 新增 `addChangeListener/removeChangeListener`，申请、复用、归还销毁、空闲回收、强制销毁时通知一次，`DisplaySessionPool` 转发；设置页同时注册 `DisplayManager.DisplayListener`（只订阅 `onDisplayAdded/onDisplayRemoved`），跨进程与上一进程残留的屏增删也能即时反映。
- 刷新策略：所有触发统一走 300ms 去抖合并，页面可见期间叠加 2 秒兜底轮询；`onResume` 订阅、`onPause` 全部注销并清空回调，后台不轮询、不持有 Activity。
- 稳态零开销：角标文本未变化时不调用 `setCornerText`（该方法每次都会重建背景并 `setText`），只在数值变化时记一行「角标刷新 池内=… 系统=…」；「刷新状态」保留为手动兜底。

- 验证：`gradlew.bat :app:assembleDebug :app:testDebugUnitTest` 通过（292 项，`DisplayLeaseTest` 新增 `changeListenerFiresOnMutationsAndStopsAfterRemoval`）。真机 Xiaomi 23113RKC6C（Android 17，serial dae279cb，debug 包，Root 模式）：设置页打开为「池内 0 块 · 系统 0 块」，在页面停留状态下点「虚拟屏悬浮窗（实验）」选「设置」建屏，logcat `建屏 displayId=88` 23:13:10.431 → `角标刷新 池内=1 系统=1` 23:13:10.842（约 411ms），截图确认角标变为「池内 1 块 · 系统 1 块」；关窗 `释放虚拟屏 displayId=88` 23:13:25.705 → `角标刷新 池内=0 系统=0` 23:13:26.022（约 317ms）归零，全程未离开页面。两次时延都贴近 300ms 去抖窗口，与「漏事件由 2 秒轮询兜住」的设计一致。

- 待真机验证：真机 Redmi K70（23113RKC6C / Android 17，serial dae279cb）Root 通道验证；Shizuku 通道走同一套 `IDisplayService` 与系统显示事件，未单独复测。通道瞬断后「池内 1 / 系统 0」的短暂不一致仍会如实显示，池记录由下次取屏清理。

## 187. 瀑布流滚停崩溃（StaggeredGridLayoutManager 间隙检查越界）

- 位置：`utils/ui/SafeStaggeredGridLayoutManager.java`、`res/layout` 与 `res/layout-land` 的 `view_task_page.xml`、`view_task.xml`、`view_tool.xml`、`view_tool_model_manager.xml`、`dialog_select_action.xml`、`dialog_select_activity.xml`、`app/src/androidTest/.../SafeStaggeredGridLayoutManagerDeviceTest.java`。
- 原因：RecyclerView 1.2.1（material 1.14.0 传递解析）滚停时 `onScrollStateChanged → checkForGaps → hasGapsToFix → checkSpanForGap → Span.getStartLine()`，最后一跳直接取 `mViews.get(0)`；列表 detach（ViewPager2 回收分组页）时库只清各 span、子 View 还挂着，重新 attach 后只要有一次滚动状态回到 IDLE，就先于布局检查间隙并抛 `IndexOutOfBoundsException: Index 0 out of bounds for length 0`。上游 androidx-main 至今同一写法，升级版本不会修。
- 处理：六个瀑布流列表的 `app:layoutManager` 全部换成 `SafeStaggeredGridLayoutManager`，只在 `onScrollStateChanged` 里接住这次检查并写一行「滚停检查间隙越界，已跳过」日志；布局阶段的间隙修复与 `isAutoMeasureEnabled` 保持原样，wrap_content 列表（工具页、模型管理、应用选择）的测量行为不变。

- 验证：`gradlew.bat :app:assembleDebug :app:testDebugUnitTest` 通过；真机契约 `SafeStaggeredGridLayoutManagerDeviceTest` 通过——同一顺序（铺满一屏 → detach → attach → `onScrollStateChanged(IDLE)`）下原版仍抛 `Index 0 out of bounds for length 0`，兜底版不抛且命中日志；真机核对任务列表、工具页、加卡选择窗的渲染与滚动正常。

- 待真机验证：真机 Redmi K70（23113RKC6C / Android 17，serial dae279cb）debug 包 `top.bogey.touch_tool.debug`；实机没有直接复现「切分组时滚停」这一路，复现与修复由上述契约测试证明（跑 `connectedDebugAndroidTest` 会卸载 debug 包，其分包数据随之清空）。

## 188. 小窗自动收进虚拟屏（主屏小窗接管 P0–P3）

- 位置：`service/display/WindowTaskInfo.java`、`IShizukuService.aidl`/`IRootDisplayService.aidl`、`service/display/TaskDumpParser.java`、`ShizukuService.java`、`RootDisplayBinder.java`、`utils/app/SmallWindowTracker.java`、`utils/app/SmallWindowWatch.java`、`utils/app/MainScreenWatch.java`、`bean/action/start/ApplicationFreeformStartAction.java`、`bean/action/app/WaitFreeformAction.java`、`SettingKeys`/`SettingSaver`、`ui/setting/DisplaySettingActivity.java`、`res/layout/activity_display_setting.xml`
- 特权层：新增 `WindowTaskInfo` Parcelable 与 `topWindowTask(displayId)`（Shizuku 事务 id 27、Root AIDL 同签名），从 `dumpsys activity activities` 缓存取指定屏顶部可见任务的包名/界面/任务 id/窗口模式；分屏、画中画、全屏分开映射，`freeform` 才是小窗。
- 检测：`SmallWindowTracker` 只抛进入/离开两个边沿；`SmallWindowWatch` 在窗口变化时 300ms 合并查询并每秒兜底轮询，服务重连只建立基线不补触发。
- 功能层：D1 暂停后若目标 App 被收成小窗且开关打开，等延迟后调用 `moveAppToDisplay()` 搬回虚拟屏并 `forceResume()`；搬移中/刚搬完有 1.5s 去重，提前离开小窗、手动继续、任务停止会取消延迟，失败保持暂停并记录 `FREEFORM_TAKEOVER_FAILED`。
- 卡片：新增开始动作 `APPLICATION_FREEFORM_START`（选应用，触发时输出应用）与等待动作 `WAIT_FREEFORM`（轮询窗口模式走执行/未达成）；设置新增「小窗出现时自动收进虚拟屏」（默认关）与「小窗收进前等待」（默认 2 秒，0–10）。
- 运行态：悬浮窗角标显示「主屏占用·等待小窗」「主屏占用·收进中」，失败走 `DisplayFailureReason` 8；诊断报告导出两个新设置。

- 验证：`gradlew.bat :app:assembleDebug :app:testDebugUnitTest checkDocs` 通过；`SmallWindowTrackerTest` 覆盖进入/离开/切换应用/分屏画中画/重连基线。真机 Redmi K70（serial dae279cb，Android 17，Root 模式）：主屏小窗 `com.miui.notes mode=2` 被检测 → 触发器执行 → `建屏 displayId=90` → `移动任务 3560 到屏 90`，笔记从小窗跑到虚拟屏；「等待应用进入小窗」卡片在选择器中可见。

- 待真机验证：真机 Redmi K70（23113RKC6C / Android 17，serial dae279cb），debug 包；小窗检测与触发卡用 Root 通道验证。功能层自动搬移与延迟取消（P2）未在设备上做长驻任务端到端手工验证，代码路径与触发卡共用 `moveAppToDisplay`/`forceResume`。
