# AGENTS.md

本文件记录本项目的开发约定与注意事项，供后续开发参考。

## 项目概览

- 技术栈：Android / Java、ViewBinding、Material3、RecyclerView + ItemTouchHelper、data-binding 布局。
- 构建：`gradlew.bat :app:assembleDebug`。本机需先设置 `JAVA_HOME`（本机实际路径 `C:\Program Files\Android\Android Studio\jbr`）。
- 提交信息风格：`feat(scope): 中文标题` + 中文正文要点；默认推送到 `fork` 的 `test` 分支（`git push fork HEAD:test`），除非另有说明。
- 功能与改动清单见 `更新日志.md`（总更新日志，本仓库唯一更新日志）。
- 远端：`origin` = 上游 `https://github.com/mr-bogey/TouchTool`，`fork` = 本项目 `https://github.com/moyuzaime/TouchTool`；取上游改动用 `git fetch origin`，推送只推 `fork`，默认推 `test` 分支。

## 约定

1. **不要改动共享基类来做单项功能**：功能相近但归属不同的代码，宁可复制过来，也不要让两者互相继承。
2. 保持项目既有写法与风格，代码方法加简短中文注释。
3. **自动提交与推送**：每次任务完成并通过相关校验后，自动提交本次任务的改动并推送到 `fork` 的 `test` 分支（`git push fork HEAD:test`），无需另行确认。用户明确要求暂不提交、暂不推送或指定其他分支时按要求执行。`origin` 只用于取上游改动。
4. 真机专属行为（真实传感器、厂商 ROM 差异、真实无障碍事件分发）默认在真机上验证；真机不在线时才说明待验证项。
5. **改动完成自动装机（默认真机）**：构建（含单测）通过后，默认把 debug APK 装到在线真机并在真机上做操作验证——`adb devices` 里取非 `emulator-*` 的在线设备 serial，`adb -s <真机 serial> install -r app/build/outputs/apk/debug/app-debug.apk`。仅当真机不在线（或用户明确要求）时才回退模拟器：启动 `D:\AndroidDev\sdk\emulator\emulator.exe -avd touchtool`（已在运行则直接复用），等 `adb devices` 里出现 `emulator-*` 后安装，并说明回退原因。装完报告装到了哪个设备（型号/serial，多台在线时列出来）；真机安装被拒绝（未开 USB 安装、签名冲突等）时说明原因，不静默改走模拟器。安装前不用询问。
6. **卡片说明同步**：新增卡片或更新卡片内容（针脚、选项、行为等）时，必须同步更新 `docs/卡片使用说明.md` 并按 `docs/cards/README.md` 在模拟器上渲染对应 PNG。新增卡片默认使用项目浅色默认主题，关闭动态配色，标准字号、320 dpi、全展开。预览按原图宽度的 40% 取整，上限 320 px，点击查看原图。运行 `python tools/docs/gen_cards_html.py` 同步预览和站点，再用 `--check` 校验。
7. **UI 文档同步**：新增或改动界面/交互组件（按钮、弹窗、选择组、多选浮层、悬浮窗等）时，必须同步更新 `docs/UI组件说明.md` 与对应截图；截图原图放 `docs/ui/images/src/`，在 `docs/ui/annotations.json` 登记红框编号后运行 `python tools/docs/annotate_ui.py`，并用 `--check` 校验。
8. **虚拟屏说明同步**：`docs/虚拟屏使用说明.md` 由 `tools/docs/gen_display_guide.py` 根据代码事实（设置页布局/文案、建屏参数、flags、屏生命周期、失败原因、动作卡、预览与录制参数）与 `tools/docs/display_guide_data.json` 生成。改这些来源后执行 `./gradlew.bat generateDocs`；`./gradlew.bat checkDocs` 会校验说明是否漂移。新增/修改档位时若数据键对不上，生成会直接报错并指出要补哪一项。
9. **所有改动写入总更新日志**：新增、修改、修复都记录到 `更新日志.md`（唯一更新日志）——条目加到 `tools/docs/doc_data.json`，执行 `./gradlew.bat generateDocs` 生成生成段，`./gradlew.bat checkDocs` 校验；不要另建分散的更新日志文档。
10. **针脚类型说明同步**：每当新增一种针脚类型（含基础类型、子类型或新的注册组合）时，必须在同一次改动中同步更新 [docs/针脚类型说明.md](docs/针脚类型说明.md)，写明定义、用途、使用方式和示例，并核对类型统计与自定义支持情况。新增或改动针脚时，按说明中的「更新针脚渲染图」补齐 `PinGalleryDeviceTest` 示例，在模拟器上用项目默认浅色主题、关闭动态配色、标准字号、320 dpi 渲染，四周留 24 px。整卡默认全展开，演示筛选时按示例展开。预览宽度取原宽的 40%（上限 320 px），点击查看原图。运行 `python tools/docs/gen_pin_previews.py --source <导出目录>` 同步，再用 `--check` 校验。
11. **UI 统一使用 Material 3 Expressive**。新建或改动的页面、菜单、弹窗、按钮、卡片、悬浮窗和自定义控件统一遵循 Material 3 Expressive。沿用项目的 `Theme.TouchTool`，优先复用已有组件与样式，保持同类控件的排版、圆角、间距、图标和交互反馈一致。文字、图标及背景按主题取色。交付前检查浅色、深色和横竖屏下的可读性与操作范围。

## 注意事项

书写规则：每条只陈述**当前事实**——现在是什么样、有什么约束、有什么已知隐患，据此可判断能不能做、该怎么做。不写成改造记录：不写改动动机、提交号、变更前后对比与待验证清单；已由 `## 约定` 覆盖的事项不重复。

- **动作注册四处同步**：新卡片要同时改 `ActionType`（枚举）、`ActionInfo`（静态字段 + `getActionInfo` 的 switch）、`ActionMap`（分组列表）、`res/values` 文案与数组；漏掉 `ActionInfo` 会让卡片选择器里没有该项，漏掉 `ActionMap` 则分组里看不到。`ActionInfo` 在类初始化时用无参构造器实例化每个动作，构造器里读 `MainApplication` 的资源是既有写法。

- **针脚插入位置**：`reAddPin` 只把待恢复列表的**队首**与新针脚比类型，不同类就保留队首、给新针脚默认值，所以插入新针脚只要与当时的队首不同类，后面的针脚仍按序恢复；反过来，把同类针脚插在已有同类针脚之前会抢占对方的值。改针脚类型（如 `PinSingleSelect` → `PinMultiSelect`）会让该针脚与后续同类针脚一起丢值，宁可新增针脚也不要改类型。

- **无障碍服务组件名**：清单里声明的无障碍服务只有 `com.google.android.accessibility.selecttospeak.SelectToSpeakService`（`MainAccessibilityService` 是它的基类，不单独声明）。写 `ENABLED_ACCESSIBILITY_SERVICES`、判断「本服务是否启用」都按当前包名和这个类名组成的完整组件名精确匹配。

- **设置键与动作契约**：设置键在 `bean/save/setting/SettingKeys` 登记，`SettingSaver` 只用常量；`SettingGuardTest` 会拦裸键、两套设置布局 id 不一致、`ActionGroupType` 与 `R.array.action_group` 数量不一致。新增动作必须同时有无参构造器与 `(JsonObject)` 构造器并在 `ActionInfo` 注册，`ActionContractTest` 会拦下；非卡片动作（并行分支 `InnerStartAction`、三个变量动作）在测试里显式豁免。

- **MCP 端点**：`/mcp` 随 HTTP 服务器端口提供（即某个带「HTTP 服务器」触发器的任务运行期间），只接受 POST；工具=每个「手动执行」任务（`task_<任务id 去横线>`），`tools/call` 默认只回「已启动」不等任务结束，可带 `waitMs`（0–30000）与 `resultVariable` 等待任务结束、结束后按 id/名字读变量作为 `structuredContent` 回传（超时回「仍在运行」、被停止回「已停止」）；并发上限 4、每客户端每分钟 120 次、请求体沿用 1MB 上限。

- **触发器去抖**：电量/网络两类触发器在 `TaskInfoSummary.tryStartActions` 里做 300ms 合并，同类事件的密集上报只触发一次；通知触发器走独立的 `tryStartNotificationActions`（按 `ready(notification)` 过滤，无时间去抖），`DEBOUNCED_TRIGGERS` 里的 `NotificationStartAction` 目前没有走 `tryStartActions` 的调用点；其它触发器不去抖。

- **Shell 会话协议**：`CommandShellSession` 把每条命令包成 `sh -c '<cmd>' </dev/null &`（探测到 setsid 时改为 `setsid sh -c …`，隔离子进程组）再 `wait`，以便拿到子进程 pid 和按超时清理；命令里的 `export`/`cd` 不会回写会话，执行环境与「在持久 shell 里直接敲」有差别。超时后经独立 root/shizuku 通道执行杀树脚本并把会话作废，下一次调用自动重开。

- **针脚卡片**：`pins` 顺序即运行期取值顺序，任何拖动排序都必须回写 `action.getPins()`，且一个方位只能有一个容器；拖动一律用长按整行（柄只是视觉提示），不可拖动的行由 `getMovementFlags()` 返回 `(0, 0)` 从机制上排除；针脚视图的 `pins` 声明顺序不能变（`reAddPins` 按类顺序匹配，变了老任务丢针脚）；把默认针脚改成可移除时必须同步检查取值逻辑——不能硬编码 `pins.add(firstPin)`，要按标志针脚界定范围，被固定针脚（如 `resultPin`）隔成两段的不适合改；删 `android:visibility="gone"` 前确认它不是该控件的唯一隐藏机制。

- **PinInfo 与控件反射**：`PinView` 用 `PinInfo.getWidget().getConstructor(Context, ActionCard, PinView, PinInfo.getClazz(), boolean)` 按精确类型取控件构造器；注册新的 `PinBase` 子类型时，对应 `PinWidget` 必须补同名子类型的构造器（只写父类型参数不够），否则反射失败被 catch 掉，针脚只剩标题、没有可点的值控件。`PinVariableString` 对应 `PinWidgetString` 的变量选择分支，`VARIABLE_ID` 与 `ALL_VARIABLE_ID` 都走这里。

- **动态针脚动作的卡片**：开关、选择、顺序、随机、并行、数值相加、数值相乘、文本拼接、条件组合（或/与/短路与/短路或）、位置转手势、列表拼接、字典拼接这些动作由 `DynamicPinsActionCard` 承载（`ActionInfo` 里共 12 个类型），四个方位各一个 RecyclerView，一次添加多条针脚的动作同组并作一行拖动；数值相减、相除、取模仍用 `NormalActionCard`；数值加/乘与文本拼接的动态针脚被 `resultPin` 隔成两段，其默认针脚不可移除。

- **卡片分组**：加卡与按针脚连线两个选择窗的分组都来自 `ActionMap.ActionGroupType`（28 个分组），枚举声明顺序与 `R.array.action_group` 的名字逐位对应，改名、增删分组必须两边同步，否则名字错位；「阻塞式选择」在逻辑组，任务控制卡在任务组，OCR/屏幕文本在识别组，通知/广播/Toast 在消息组，网络请求与状态在网络组。`EXECUTE_TASK`、`GET/SET_VARIABLE` 等特殊类型不进预设分组（只在任务/变量选择窗出现；`PARSE_JSON` 在文本组）；`BLUEPRINT_LAST_SUB_GROUP` 按组名记忆，改名后上次选中的组会失效。

- **导入任务**：导入对话框有「导入副本」开关，默认关闭。关闭时按任务 id 写入（本地同 id 任务会被覆盖）；开启时本地任务不变，导入任务以新 id 落库，标题冲突依次取 `原名_复制`、`原名_复制_2`。`TaskRecord.duplicate()` 换根任务 id 并递归改写副本内的 `PinTaskString`；变量 id 不变，也不覆盖本地已有的全局变量；`ExportTaskDialog` 隐藏该开关。该流程要求先调 `getTaskRecord()` 再 `duplicate()`（前者就地做 `cleanInvalidTag()`）。`Identity` 以 uid+id 做 hash，对象进入 Set/Map 后不能再 `setId`。

- **开关任务**：`SwitchTaskAction` 的任务针脚是 `ALL_TASK_ID`（`NotLinkAblePin`，可选到全部任务）；任务针脚按 id 用 `TaskSaver.getTask()` 直接取存档任务（与 `StopTaskAction` 同款，不做 `upFindTask` 上溯），运行中的任务只是副本、开始动作的真实数据在存档里，开关与保存必须落在存档任务上；关闭任务后要用 `FloatWindow.getView(PlayFloatView.class.getName())`（单按钮悬浮窗看 `getViews(SinglePlayView.class)`）判断悬浮窗是否显示着，显示着才调 `TaskInfoSummary.tryShowManualPlayView(true)` 刷新，否则手动执行悬浮窗上还留着已关闭的任务、或者悬浮窗被凭空弹出来；`tryShowManualPlayView(false)` 会清空列表使悬浮窗收起，不能用来刷新。

- **广播收发**：发送侧只按 `setPackage` 做包限定——app 针脚给的是 activity，用 `setClassName` 会变成指向组件的显式广播，动态注册的接收器永远收不到；app 针脚为空则发全局隐式广播；context 优先用无障碍服务，服务不在时退回 `MainApplication`。接收侧 `broadcastReceivers` 以 `taskId + actionId` 为键，重复注册必须先把旧接收器注销，否则改了触发器的广播名后旧过滤器残留、新名字收不到，只能重启服务；extras 用 `bundle.get()` 转字符串，`getString` 会把 int/bool 取成 null。

- **Logcat 轮询**：`LogcatService` 每 2 秒执行一次 `logcat -d -v brief -t 2000`，只用最近 2000 行和 4000 行去重窗口做增量；`CommandShellSession.runCommand` 不再逐行写 `AppLog`，且单条命令输出最多 1MB（超出截断并标记），避免 logcat 自身日志回流造成输出指数增长和 OOM。

- **NodePicker**：`roots` 用 `NodeInfo.snapshotWindows()` 物化冻结快照（构造时与 50ms 后各抓一次），打开后才移除的控件仍选得到；保存时先用路径字符串 `findNode(NodeInfo.getWindows(), false)` 回绑当前屏幕真实节点，找不到才回退冻结副本。已知隐患：`getChildCount()` 实时而 `getChild(i)` 优先返回缓存，会跳过末尾节点或错位返回兄弟节点；`PinNode.nodeInfo` 是 `transient`，选中结果不参与序列化。

- **实时详细日志**：根任务启动时按设置重置日志。动作入栈时通过 `LogSave.append` 分配编号，出栈时由 `finish` 原位更新针脚和子节点列表。运行中子节点按编号追加，`livePath()` 包含异步分支已经结束的祖先。分支由 `TaskRunnable.prepareBranchLog` 在提交前挂到父动作，按根任务 id 写入，分支结束或提交失败时由 `finishBranchLog` 收尾。清空日志后根编号会复用，收尾必须按运行中节点的对象身份匹配。

- **清理缓存与分享到的选项数组**：`SettingView` 的清理缓存对话框用 `setMultiChoiceItems`，条目来自 `R.array.cache_dir_name`，与 `AppUtil` 里实际清理的三个缓存目录（log/task/document）一一对应；多选列表的条目与勾选数组长度不一致时，AppCompat 测量列表会按条目下标取勾选状态而越界崩溃（现有代码加了 `Math.min` 防御并记日志，但两边仍需同步），改名字数组必须同步改目录列表。`R.array.share_type` 只有「文字 / 文件」两项，`ShareToAction` 按 index 0/1 分发，多出来的选项会发出没有 type 的 SEND intent。

- **设置页的两套布局**：设置页同时有 `res/layout/view_setting.xml` 与 `res/layout-land/view_setting.xml`，`SettingView` 用 `ViewSettingBinding` 绑定每个行 id；只往一套里加行时，另一套创建页面会因绑定字段为 null 直接空指针崩溃（`fileAccessSwitch`、`branchLimitSelect` 都踩过），加行必须两边同步。

- **选择组按钮不要开 opticalCenterEnabled**：`SettingWidgetSelect` 的胶囊按钮来自 `widget_setting_select_button_horizontal.xml` / `..._vertical.xml`，两者都不设 `app:opticalCenterEnabled`。Material 1.14 读入该属性为 true 时会 post 一次 `updatePaddingsAndSizeForWidthAnimation()`，此时 `originalPaddingStart/End` 仍是 `Integer.MIN_VALUE`，左右内边距会被写成约 -21 亿像素，选项文字整条被推到按钮外（背景、选中态、点击都正常，只“看不见文字”）；可折叠行先收起、展开时先 `measure` 后布局，每次都会踩到。新增选择组样式不要加回该属性。

- **按展开状态收起输出针脚**：要让一张卡默认少显示几个输出，直接给扩展针脚加 `hide`（`Pin(..., true, false, true)`），眼睛按钮的三态就变成「不展开=只剩已连线 / 半展开=非 hide 针脚 / 全展开=全部」；新卡默认展开状态跟随全局「卡片展开状态」设置，需要单卡紧凑就用眼睛切半展开（随卡片保存）。`hide` 只影响显示，针脚本身、取值和已有连线都不受影响。

- **显示类型下拉多选**：`PinSubType.MULTI_SELECT_DROPDOWN` / `PinMultiSelectDropdown` / `PinWidgetMultiSelectDropdown` 是「点开下拉面板勾选、选中项回显在卡片上」的多选值；选项（`selectObjects`）由动作在构造时填充，只加本卡有输出的类型，Gson 只存 values，`copy()` 必须同时带上选项，否则撤销换值后控件会没有选项。`GetNodeInfoAction` 的「显示类型」空值不筛选，选中后按 `PinInfo` 的 Type+SubType 精确过滤输出，已连线针脚始终显示；选中类型的 `hide` 会被临时清掉（半展开也显示该类型全部输出），取消选择恢复。

- **蓝图卡片的离屏隐藏**：视口外卡片由 `ActionCard.setNeedDraw` 同时置 `alpha=0`、`elevation=0`，`draw()` 里整段短路（RenderNode 因此录成空显示列表）；回到视口内必须由 `setNeedDraw` 主动 `invalidate()` 重录，只改 `alpha`/`elevation` 不会重录，画面就只剩一圈轮廓阴影、内容永不出现（用户说的「透明卡」）。阴影由 RenderNode 的 outline+elevation 独立合成、不受 `draw()` 短路控制，所以 `elevation=0` 不能省。

- **任务代码**：文本是整任务对象（`id`、`title`、`description`、`flag`、`tags`、`variables`、`tasks`、`actions`），子任务递归展开；根任务 `id` 必须与当前任务一致，全树任务与变量 id 唯一。`TaskCode.apply()` 先按整棵树解析校验并构造结果，再就地回写：字段直接 set，动作整体替换，变量与子任务按 id 复用原对象（保住 uid 与外部引用）、文本里没有的移除，新子任务用文本 id 新建后 `addTask`；变量文本不含 `uid`。编辑框上方工具条只改文本：`TaskCodeDialog` 用 `parseDocument`/`writeDocument` 在 JsonObject 上增删改，保存仍走 `apply`；动作模板用 `ActionInfo` 的真实类实例生成（不要手写 JSON，针脚顺序/类型会对不上），变量模板由 `new Variable(Pin…)` 序列化并去掉 uid，标签只列 `TagSaver` 里已有的标签。变量类型编辑用 `TaskCodeVariableEditor`（`Variable.setType`/`setPinInfo`/`setKeyPinInfo`/`setValuePinInfo`，改类型会重置值）；动作管理的上移/下移交换两张卡的 `pos`（画布按坐标排序，数组顺序无效），删除动作会同步清掉指向它的连线；`Action.getTitle()` 基类返回 `ActionInfo` 标题，只有执行任务与三个变量动作读自定义 title，动作标题改不了。子任务局部编辑走 `showDocument` + `TaskCode.validateDocument()`（临时 `Task` 跑 `apply` 再 `dumpTask`），结果合并回上层文本。卡片代码定位不能直接 `indexOf(动作id)`——连线的值里也有动作 id，必须先找 `"id": "<id>"` 键，再扫描花括号（跳过字符串）取包含它的最小对象范围；任务菜单「卡片代码」先选卡片再带 `focusActionId` 打开编辑器，编辑器里的「定位」Chip 与动作管理里的「定位到代码」共用同一套滚动。编辑器是全屏无标题 AlertDialog + 自绘顶栏（关闭/标题/保存），两排工具条：第一排结构按钮，第二排文本工具（搜索/复制/粘贴/删除/格式化）；文本工具只改 EditText 文本、不解析也不序列化，保存时才由 `apply` 校验回写；删除在光标没有选中时按动作范围删整张卡并吃掉相邻逗号，复制按「选中 → 光标所在卡片 → 全文」取值。`MakeListAction`/`MakeMapAction` 构造时会把「添加针脚」`PinAdd` 里的针脚换成新对象，所以这两处针脚 id 每次保存都会变（与存档加载一致），在文本里改它没有意义；图片针脚的值是 base64。

- **任务测试**：写测试任务时以任务代码为参照——先在界面上搭出要测的任务，任务菜单「任务代码」导出整任务 JSON（`TaskCode.dump`）作底稿；新建任务后粘贴底稿，把根任务 `id` 改成当前任务 id（全树任务/变量/动作/针脚 id 唯一），再按测试场景增删动作、改针脚值与连线后保存。保存走 `TaskCode.apply()` 的整树校验，校验不过会报错且画布不变，所以同一份底稿改几行即可复刻多组测试场景；底稿本身如实带出动作的真实针脚顺序与默认值，可据此核对被测动作的实现。动作与变量模板按「任务代码」条的方式生成（`TaskCode.newAction(type, x, y)`、`new Variable(Pin…)` 序列化去 uid，不要手写 JSON）；测试任务同样受图片针脚值为 base64、`MakeListAction`/`MakeMapAction` 的「添加针脚」id 每次保存都会变的约束，别在文本里硬编码这两处 id。

- **蓝图撤销**：历史在 `BlueprintView` 的 `BlueprintUndoManager`，切任务（按 Task 对象身份判断）、退出页面、任务代码 apply 后清空；栈上限 50，命令只存原 `Action`/`Pin` 引用与小快照（links、`Point`、值拷贝），不能做整任务 Gson 拷贝。用户加卡/删卡统一走 `CardLayoutView.addCard/removeCard(s)`；命令重做加卡用 `redoAddAction` 加回原对象（不走 addCard 的同步副本替换），重做删卡用 `removeActionForUndo`，`BlueprintUndoManager.isApplying()` 期间抑制重复记录；删卡撤销用 `restoreAction` 加回原对象、先全部入任务再 `pin.addLinks` 恢复连线，`SINGLE_IN_TASK` 冲突跳过并 Toast。连线快照两端都存，`LinkCommand` 恢复时先 `clearLinks` 再 `mutualAddLink`；动态针脚撤销用 `addPin(index, 原对象)`，不走 `reAddPins`；针脚拖动排序由 `PinReorderTouchHelper` 在 ACTION_STATE_DRAG/IDLE 夹住一次手势，命令恢复后 `rebuildCardView`。针脚值编辑由 `PinView.beginValueEdit/commitValueEdit` 包围，`PinValueCommand`/显示文字备注的 `PropertyCommand` 在管理器里合并连续编辑。撤销/重做按钮在顶栏 `saveBox` 内，搜索激活时隐藏，编辑锁定时灰显；撤销/重做后统一 `updateCardsPos + invalidate + checkCards + task.save()`；任务代码与转自定义任务各是一条命令：任务代码只存应用前文本，撤销时现场截取应用后文本，整树替换会先清空旧历史。

- **蓝图顶栏**：`view_blueprint.xml` 的 `CardLayoutView` 之后是全宽透明 `topBar`，内部纵向分 `topRow` 与 `overflowRow`；`topRow` 三栏为 `backBox` + `searchColumn(weight=1)` + `saveBox`，左右 padding 8dp；`searchBox` 与 `searchOptionBox` 都在 `searchColumn` 内。`saveBox` 依次放撤销/重做/搜索/运行/保存/更多；第二行由 `overflowStub` 在窄屏首次需要时创建。按 `screenWidthDp` 分三档：≥400dp 单行 6 按钮各 36dp；360–399dp 单行 6 按钮各 32dp；<360dp 首行放搜索/运行/保存/更多，次行放撤销/重做。搜索时隐藏标题、跳回、撤销和重做并收起第二行，关闭后按屏宽恢复。标题上限按当前首行按钮实际宽度动态计算，`<16dp` 记 0；跳回按钮临时出现时通过 `OnLayoutChangeListener` 重算。状态栏 margin 由 `updateTopBarMargin()` 统一设置并在 `refreshUI()` 中随旋转更新；`topBar` 不设背景、不可点击，空白区域不拦截画布手势。

- **云端 LLM 配置**：设置页只保留 `llmConfigSetting` 一个入口，摘要不显示地址与 Key；配置页 `LlmConfigDialog`（竖屏单列、横屏双栏）完成服务商预设、地址/模型/Key、测试连接与保存启用。配置档案在 `LlmConfigSaver`：`LLM_PROFILES_JSON` + `LLM_ACTIVE_PROFILE_ID`，每个 `LlmProfile` 的 Key 由 `LlmKeyCipher`（Android Keystore AES/GCM）加密后落盘，`apiKey` 为 transient；OpenAI/DeepSeek/通义/硅基流动/OpenRouter/Ollama/自定义的预设与模型在 `LlmProvider`，模型可自由输入。`LlmValidator` 负责补 https、去末尾 `/`、去误带的 `/chat/completions`、去 `Bearer ` 前缀和空/空格/长度校验；测试连接先 `/models`，不支持时回退一次 `chat/completions`。旧三字段在首次读取时迁移成「默认」配置并清空旧明文 Key；`LlmQueryAction` 优先读 active profile，失败回退旧字段。Key 不写日志、不写任务代码、设置摘要不显示；设置页两套布局必须同步维护。

- **蓝图绘制与交互**：连线由 `LinkScene` 统一绘制——把「两端都已物化的连线」摊平成 `LinkItem` 列表，只在卡片增删/连线变化（`markLinkSceneDirty`）时重建，纯平移缩放不重建。路径一律用**内容坐标**（`PinSlotGeometry.contentPos`：网格位置 × 未缩放网格 + 槽位基准），绘制时用 `canvas.translate(offset) + scale(scale)` 交给画布矩阵，所以缩放不重建 Path、线宽取内容单位「网格/4」、圆角取内容半径；`dispatchDraw` 里**不能**把 `getScaleGridSize()`（已乘缩放）当内容单位传给 `LinkScene`，否则端点整体放大 1/scale 倍、连线跑到屏幕外。相机临时态（`cameraTransient`，平移手势/平移动画）只让 offset 变、子 View 停在临时态起点，`dispatchDraw` 会用 `offset - cameraBaseOffset` 包一层 `canvas.translate`——这一层**只能**包住子 View 与拖动中的临时线（它们的坐标基于起点），连线自己已经用当前 offset 摆位，画在这一层里会让平移被叠两次、滑动期间连线相对卡片多走一段（松手才对齐）。同理临时态里给卡片写位置（`updateCardPos`、`scheduleReposition`、`placeCardAtBase`）必须用 `cameraBaseOffsetX/Y`，写当前 offset 也会叠两次，表现为「滑动时个别卡片错位」。逐线裁剪比「内容坐标包围盒 vs 内容视口」（`LinkGeometry.toContent` 反算，不要拿屏幕坐标和内容坐标比），导出截图时视口给足范围（`capturing` 走 `drawUncached`，后台线程不碰缓存），所以**不要**再用卡片的 `isNeedDraw()` 去剪连线（两张卡都在屏外、线横穿屏幕时必须照画）。同色非渐变线每帧按颜色合并成几个 Path 一次 `drawPath`；混合色针脚的渐变线按条画。`linkPaint` 是画布共用的描边画笔，谁在**屏幕坐标**里画（框选虚框、拖动中的临时线）都要自己 `setStrokeWidth`：任务里一条连线都没有时 `LinkScene.draw` 会提前返回，`linkPaint` 的线宽停在 Paint 默认的 0（发丝线），同一份代码在不同任务里就会一会儿粗一会儿细。网格分细线/粗线/中心线三组 `float[]` 各一次 `drawLines`，`gridSize*scale < 4dp` 时步长 ×10（最多 `BlueprintGrid.MAX_LOD` 两级），细线 alpha 随级数从 50 降到 10，中心线仍是内容原点那条。拖动状态的边缘自动滚动由 `edgeScrollTick` 按 16ms 帧推进（`BlueprintEdgeScroll`：48dp 感应带、2~10dp/帧），停手不动也会持续滚；不要改回按 MOVE 事件固定位移。`pressedCard`/`pressedPin` 只在 ACTION_DOWN 记录，UP/CANCEL/开始拖动清除，高亮画在卡片之上、框选虚框之下。单手缩放用框架 `setQuickScaleEnabled`。平移手势/平移动画期间子 View 不重排、可见性只在收尾重算，所以 `dispatchDraw` 里要按当前平移量把「被平移带进可见区」的隐藏卡重新点亮（`revealCardsInViewport`），并且**点亮前必须按本次相机起点落位**（直接 `updateCardPos`，它会用 `cameraBaseOffset`）——离屏卡在收尾重算时被跳过、坐标可能还停在更早一次的偏移上，只 `setNeedDraw(true)` 的话它会出现在旧位置、和按当前偏移画的连线错开（表现为「滑动中卡片和连线分离，松手后才跳回」）；离开可见区不在这里做，出界卡由父容器裁剪、收尾统一重算。

- **蓝图加载窗口与懒建值控件**：大任务首批只挑选一张可见卡片，挂载后即置 READY 放行 `whenLoaded`（搜索定位/日志跳转）。首卡完成布局和绘制后，窗口队列按帧补齐视口内卡片，20% 缩放也绘制完整卡片；平移过程中新区域由临时预览补位。缩放停稳后刷新窗口，判窗口用的是「屏幕坐标减偏移」与 `getScaleGridSize()`。离屏卡片进入最多 12 张的复用池，收到内存回收回调时清空。批量入树走 `attachBatch`（`suppressLayout` + 按批定位），未布局卡片由 `scheduleReposition` 合并补位。`canMaterialize` 避免加载器和视口队列重复建卡。`ActionCard.ensureWidgets()` 在卡片进入视口时创建可见针脚的值控件，普通卡片隐藏的针脚在 `PinView.expand` 首次显示时创建。`widgetsEnsured` 表示卡片已启用值控件物化；`checkCards` 只校验可见卡，卡进视口时按批补检。

- **蓝图整图总览**：编辑倍率下限为 20%，双指可继续缩小，「适应整图」按当前任务内容坐标包围盒计算取景。大任务在 20% 以下由 `BlueprintOverview` 记录可见针脚、常见值、卡片轮廓和连线。小蓝图保留真实卡片与真实连线，内存回收只释放可按视口重建的大蓝图离屏 View。硬件画布优先复用可见分区的位图，分区还在生成时使用同一套矢量命令；位图缓存上限 32 MiB，一次最多排两个后台栅格任务。切任务、退出或回编辑倍率时作废缓存与在途结果。总览期间大任务释放编辑卡片树，点卡片或搜索定位会先恢复编辑倍率。

- **主题色统一走 `DisplayUtil.getAttrColor`**：按 `Theme` 弱引用缓存 `(attr → color)`，`obtainStyledAttributes` 每个主题只解析一次（蓝图每张卡要取三四个属性色）；主题被就地改动又没换 `Theme` 对象时调 `clearAttrColorCache()`。

- **针脚拖动让位**：`PinReorderTouchHelper` 在拖动中把拖动方向上的相邻行按指尖位移连续让开（只写 `translationY/X`，不改行序、不调 `notifyItemMoved`），指尖走过半行高度才提交换位，剩下半段由针脚列表的 120ms `DefaultItemAnimator` 补完——换位时该行已经在换位后的格位上，所以**不能**提前清零它的位移（清零会让它先跳回原格位再滑过去）。累计拖动方向按拖动起点的格位坐标算，`dX/dY` 在换位后会反号，不能直接取符号。`ItemTouchHelper.Callback.chooseDropTarget` 的默认实现要「整行都被拖过去」才认领目标，已覆写成「方向上的相邻格位」，所以调小 `getMoveThreshold` 不会让换位提前；让位只写给可拖行（`isDragRowAt`），跨默认针脚的区间由 `PinReorderMath.canMove` 拒绝，`writeBack` 只回写可拖针脚的原占位（引用比较，数量对不上整体放弃并还原行序）。连续让位只对 `DynamicPinsActionAdapter` 生效；`PinReorderTouchHelper` 构造时不能硬转适配器——自定义卡片、输入配置、动态参数、列表/字典卡用的是 `CustomActionCardAdapter`/`CreateListActionAdapter`，硬转会 `ClassCastException`，这些适配器只走 `DragViewHolderHelper` 的普通拖动。

- **针脚槽位坐标**：`PinView.getSlotPosInLayout` 用缓存的基准坐标（未乘缩放、相对卡片左上角），绘制时只做「基准 × 缩放 + 卡片位置」，不再沿父链逐层回溯。失效点只有 `PinView.onLayout`、`ActionCard.onLayout`、列表换行挂载（`ViewHolder.refresh`）、让位/落回的位移；给某一行 `setTranslationY/X` 之后必须调 `invalidateSlotCache()`，否则连线端点会停在该行的旧位置。`PinView.USE_SLOT_CACHE` 置 false 可回到旧路径。

- **蓝图拖卡跟手**：卡片的数据位置只写整格（`action.pos`），视觉位置 = 整格 + `dragRest`（不足一格的余量，屏幕像素），`moveSelectedCardsByPointer` 必须同时更新这两者，否则卡片就会「等满一格再跳一格」。整格位移与余量一律按**屏幕格距**（内容网格 × 缩放，`CardDragMath.Tracker.update(targetX, targetY, gridSize, scale)`）折算——拿未缩放的内容网格折算，卡片会以 scale 倍速跟手（默认缩放 0.75 就比指尖慢四分之一，即「卡片移动不跟手」：指尖早走出卡片外，松手也补不回来）。`updateCardPos(card, restX, restY)` 会把余量换算成内容坐标写进 `ActionCard.dragRest`，`PinView.getSlotPosInContent` 与 `getCardArea` 都叠上它，否则拖动时连线端点与选中虚框会钉在格上、和卡片分离。`updateCardPos(card)` 在拖动中会带上该余量（`updateCardsPos` 的全量刷新不能把卡片抹回格心），松手由 `settleCardDragOffset` 归零并四舍五入落到最近格心；锁定的卡既不写数据也不叠余量。起拖门槛是系统触摸 slop 而不是一格；进入 `TOUCH_DRAG_CARD` 时用 `dragTracker.start` 把上次落格位置重置到当前指针，避免起步补跳那段 slop。`getActionCard` 按子 View 反向顺序命中（子 View 顺序即 z 序），不要改回每次事件新建列表再按 `indexOfChild` 排序。

- **文档生成段**：`更新日志.md` 的生成段标记之后由 `tools/docs/doc_data.json`（条目 id/title/points/verify/device）+ `templates/changelog.md.tpl` 渲染生成，改条目改数据文件后跑 `python tools/docs/docgen.py --generate`（或 `generateDocs`）；`--check` 会把生成结果与工作区文件逐字节比对，手改生成段会被拦；`--record-sync` 重录 SHA-256 基线（覆盖归档段改动）。数据 id 唯一、points 非空，校验错误带行号。文档站页面 `docs/docs/cards/index.html` 由 `tools/docs/gen_cards_html.py` 从 `docs/卡片使用说明.md` 生成（`--check` 比对），改卡片说明后要重跑；`docs/docs/` 其余页面（actions/custom/getting-started）是早期 Docusaurus 产物、已带过时提示条，不要手动维护。

- **卡片说明的早期拆分稿**：`docs/parts/` 是早期拆分稿，与卡片说明主文档不同步，改说明时以 `docs/卡片使用说明.md` 为准。

- **Rhino 脚本引擎依赖**：`app/libs/rhino-1.7.15.jar` vendored（约 1.4MB），`implementation(files("libs/rhino-1.7.15.jar"))` 直接进 dex；AGP 9.4 的文件型 `runtimeOnly(files(...))` 依赖不会进 dex（本地文件依赖只有 `implementation` 会参与 dex 打包），vendored jar 一律用 `implementation(files(...))`。测试源码要引 rhino 需额外 `testImplementation(files("libs/rhino-1.7.15.jar"))`（implementation 不进 test 编译类路径）。

- **脚本沙箱**：`ScriptEngineHost` 每次执行独立 `Context`，固定 `setOptimizationLevel(-1)`（ART 不能加载 Rhino 生成的 JVM 字节码）与 `VERSION_ES6`，`observeInstructionCount`（阈值 1 万条）+ 截止时间 + 停止标志三重上限，结束 `Context.exit()`；`ClassShutter` 只放行 `top.bogey.touch_tool.script.api.*`、java.lang 包装类型与 gson，`initSafeStandardObjects` 去掉 Packages/getClass/反射；绑定对象必须是白名单包内的类（否则方法调用被挡）。`execute` 是程序模式（最后一条表达式的值），`executeFunction` 用 IIFE 包一层让顶层 `return` 合法（卡片用后者）。`ScriptApi` 只暴露基础类型方法（变量/任务/日志/HTTP/节点查询/`sleep`），方法名避开 `Object` 的同名方法（`wait` 会被 Rhino 解析到 `Object.wait` 并抛 `IllegalMonitorStateException`）；改白名单或 API 需重新过安全评审，错误信息不回显宿主凭据。

- **脚本卡**：`ScriptAction` 在任务线程同步执行（不另起线程 + await，避免脚本已结束、任务线程才进入暂停的竞态），结果写「返回值/错误输出」，失败走「未达成」，任务停止时不写针脚也不走出口；`api.http*` 的超时取卡片剩余时间，不突破截止时间。脚本文本仍是 `PinString`（未新增针脚子类型，存量任务无需迁移），`PinWidgetString` 用 `action.getScriptPin() == pinView.getPin()` 识别并给铅笔按钮，打开 `ScriptEditDialog`（全屏等宽编辑器、插入示例、5 秒只读试运行，只读 API 拒绝写变量/执行任务/POST）。卡片说明与 UI 说明分别在 `docs/卡片使用说明.md` 与 `docs/UI组件说明.md`，移植过程与沙箱取舍见 `更新日志.md`；真机契约在 `app/src/androidTest/.../ScriptLinkDeviceTest`（任务代码注入成功/未达成分支 2 项）与 `.../ScriptActionDeviceTest`（结果/错误/停止 3 项），整条「手动执行 → 脚本」连线已在真机任务 LINK 手工跑通并核对任务日志。

- **卡片真机冒烟**：`CardSmokeDeviceTest` 覆盖数值/文本/布尔/JSON/列表/字典/条件/延时/日志与连线按需计算，`CardSmokeIoDeviceTest` 覆盖文件/写剪贴板/日期时间/电量/坐标区域，`AllCardsMountDeviceTest` 在真机主线程把 232 张卡片逐一建视图（约 250 秒，不进快速门禁）。动态针脚卡与带 RecyclerView 的卡必须在有 Looper 的主线程建卡，否则抛 `Animators may only be run on Looper threads`；读剪贴板卡依赖保活悬浮窗拿焦点，无悬浮窗返回 `null` 是既定行为；子串卡按 1 基、含首含尾取子串。`GetBatteryStatusAction` 在 `BatteryInfo` 为空时直接返回，保持针脚默认值，避免服务刚启动时崩溃。

- **任务执行注册表**：运行中任务登记在 `TaskExecutionRegistry`（键 runId，`TaskExecution`：来源/开始时间/`RUNNING/STOPPING/FINISHED`），`MainAccessibilityService` 的查询与停止（`getTaskRunnable`/`isTaskRunning`/`stopTask`/`stopAllTask`/`cleanInterruptTask`）全部走注册表；统一停止入口是 `stopRunnable`（先 `markStopping` 通知观察者再 `stop()`），不要直接 `runnable.stop()`；结束出栈由 runTask 里挂的 onFinish 回调调 `unregister`。`ITaskExeObserver` 观察者只在服务进程内挂一次（`ensureRegistryObserver`），目前刷新 `PlayFloatView.refreshRunningState()`。

- **事件总线发射点**：`EVENT_TASK_STARTED(taskId, runId)` 在 `runTask` 提交成功后发、`EVENT_TASK_FINISHED(taskId, runId, interrupted)` 在 `TaskRunnable.finishOnce` 末尾发（正常跑完 interrupt 也是 true，只有 `isStopped()`（stopSignal）能区分「被停止」）；事件里不带 `TaskRunnable` 强引用，订阅方按 runId 过滤并命中后自摘除。`EVENT_A11Y_EVENT(type, packageName, eventTime)` 在 `handleAccessibilityEvent` 按类型节流（`EventThrottle`，100ms/桶）后发射，订阅方只入队不做重活，谓词在 `EventWaiter` 的独立单线程执行；`EVENT_SENSOR_CHANGED(typeIndex, values, accuracy)` 由 `SensorWaitManager` 命中时发射。

- **定时排程统一走 ScheduleManager**：`ScheduleManager.schedule(context, key, pi, atMillis)`（精确权限可用 setAlarmClock、否则 setAndAllowWhileIdle）/`cancel`/`snapshot`/`recordLastFire`/`getLastFire`（触发时间 MMKV 持久化）；`rescheduleAll` 目前无调用点——重启后闹钟重建实际靠服务重连时各开始动作重新 `addAlarm`。MainAccessibilityService 的时间/倒计时/日出日落/cron/自动备份/延迟删除都已迁入，新增定时能力不要再直接拿 AlarmManager，key 规则沿用「taskId+actionId」与 `getAlarmPendingIntent`。cron 触发卡（`CronTriggerAction`）到点执行后由 `InstantActivity.doAction` 记录真实触发时间并重排下一次，「错过补一次」用 `TimedTask.missedSince`（上次触发后的第一次期望时间早于 now-1 分钟）判定，重启后未到下一次触发点不误补。

- **设置键单一事实源是 SettingDef**：`SettingKeys` 的每个字段是 `SettingDef<T>`（key、中文分类、默认值、titleRes、可选校验器），默认值只改 def；`SettingSaver` 一律 `new SettingSave<>(SettingKeys.X)`（special 类用各自 def 构造器），不允许「键 + 第二参数」的构造（`SettingGuardTest` 拦）。新增设置键要同时补 def 与 SettingSaver 字段，两套 `view_setting.xml` 加行仍按「设置页的两套布局」条同步。

- **语音识别卡权限**：`SpeechRecognizeAction` 未授权时经 `BaseActivity.launcherRecordAudio` 弹系统授权框（与 launcherBluetooth 同款，ActivityResultCallback 桥回任务线程）；`SpeechRecognizer` 只在主线程创建/取消/销毁，任务线程带超时等待，超时/停止必须 `cancel()/destroy()` 并注销，否则监听残留。

- **WebSocket 连接生命周期**：连接按「runId + 名称」为键存在 `WebSocketUtil`，同一次任务运行内各 WS 卡共用；`WebSocketConnectAction` 订阅 `EVENT_TASK_FINISHED` 按 runId 过滤，任务结束自动释放全部连接并自摘除监听；跨任务运行不共用连接。

- **HTTP 服务器控制页与 /run**：HTTP 服务器端口除 `/mcp` 外还提供 GET `/`（列出「手动执行」任务）与 GET `/run?task=<id>`（直接触发任务）；非 `/mcp` 请求走「开始动作 → 任务图 → 响应节点」2-way 回路，30 秒无响应回 500。

- **事件类触发器的前台宿主**：传感器（摇一摇/翻转/接近/光线）、音量键长按、媒体键、应用安装卸载由 `MonitorService` 前台服务托管（与无障碍服务解耦，传感器阈值硬编码并带冷却）；UDP 接收由 `UdpReceiverService` 按端口注册表监听（端口冲突记日志）；两者与 `HttpServerService` 同一套 refresh/端口注册模式。

- **无障碍服务掉线自愈**：进程启动、前台恢复、服务解绑和销毁共用 `A11yServiceController` 的队列。自动恢复要求 `APP_AUTO_RESTART_SERVICE`、`APP_SERVICE` 开启、`APP_SERVICE_MANUAL_OFF` 为假。常规重绑要求本组件仍在系统启用列表里。强停后首次打开主界面可补回缺项，要求上次连接未正常解绑（`APP_SERVICE_LAST_CONNECTED`）且本进程尚未连过。Android 15 起还要核对最新启动记录的进程名和 `wasForceStopped()`，HyperOS 冷启动记录的 pid 可能为 0。等待 1.5 秒后仍断开才重绑，冷却 10 秒，失败最多再检查一次。手动重启可补启本组件。写回前重读列表以保留其它服务变化，超时不调用 `disableSelf()`。进程内 `MinuteCheck` 复用恢复线程，以 1 分钟固定延迟检查连接，不唤醒设备、不补跑，正常时只读内存，掉线时只尝试一次。进程被回收后兜底用 `A11yRecoveryJob`（JobScheduler ID 7311，15 分钟周期，受系统待机和自启动限制）；自动重启或功能关闭时撤销，已登记不能重复 schedule，否则会重置时间或停止执行中的任务。进程重建、前台服务和 JobService 共用同一轮检查，JobService 等检查和重试完成再结束。服务重连后由 `prepareFloatWindow()` 直接准备悬浮窗，不启动 Activity。

- **开机自启**：`BootReceiver` 在 `APP_AUTO_START` 开启时拉起 MainActivity 并 `restartAccessibilityService()` 重绑一次；`service/receiver/BootCompletedReceiver` 只做开机标记（`tryStartMainActivity`），两者职责不同。

- **加密任务包**：导出勾「加密导出」走 `TaskPackageCipher`：8 字节魔数 `TTENC001` + 随机盐 + IV + AES-256-GCM（口令经 PBKDF2-HMAC-SHA256 2 万次派钥），后缀 `.ttp`；导入按魔数识别先要口令，口令错或文件被改都失败（GCM 校验）。明文 `.tt` 流程不变。

- **Tasker/Locale 插件入口**：`TaskerPluginReceiver` 按 Locale 插件协议直接实现常量（未引插件 SDK）：`FIRE_SETTING` 广播带任务 id 触发已配置的手动任务，`QUERY_CONDITION` 固定回「不满足」（17），只提供动作；接收器 `exported="true"`，任何应用都能发广播触发用户显式配置过的手动任务。

- **磁贴与小部件共享快捷任务**：任务触发磁贴（`TaskTileService`）与桌面小部件（`TaskWidgetProvider`）共用 `SettingSaver.TASK_QUICK_TASK_ID` 一个快捷任务配置；磁贴触发后主动 `TaskWidgetProvider.refreshAll` 同步小部件。

- **YOLO 模型是运行时资源**：`YoloDetectAction` 的模型来自用户导入的 LiteRT（.tflite）模型库（`ModelSaver`/`LiteRTModel`），动作里按 index 选模型；没有导入模型时该卡无法工作，改模型相关代码前要知道模型不在 APK 内。

- **通知采集双通道**：通知来源按 `PERMISSION_NOTIFICATION` 二选一：0=无障碍事件、1=`NotificationService` 前台服务（只在设置为 1 时采集）；两个入口都汇入 `TaskInfoSummary.setNotification`。

- **并行分支上限**：每任务运行的分支（并行/异步）配额是 `TASK_BRANCH_LIMIT`（4/8/16/32/不限制），由 `BranchLimiter` 发放；拿不到名额的分支按「未启动」返回 null，由调用方计数并记日志。

- **任务存档差分保存与异步写盘**：`TaskSave.setTask` 先 `GsonUtil.toJson` 与 `savedJson`（首次懒取 `MMKV.decodeString`）比对，内容相同则不写盘；`TaskSaver.saveTask` 只在内存里换成新任务对象（`setTaskInMemory`），序列化/差分/`MMKV.encode` 全在单线程 `task-save` 执行器里做，完成后回主线程回调 `onCreate`/`onUpdate` 并按需重建触发器，`flush(timeoutMs)` 供退出兜底。删除任务时先 `saves.remove`，在途保存会因 `saves.get(id) != save` 作废，不会被写回来。改存档逻辑要保留「未变化不通知」这一前提，否则列表会收到无意义刷新。

- **任务摘要与触发器过滤**：`TaskSummarySaver`（MMKV `TASK_SUMMARY_DB`，`__schema` 当前为 2）存 `TaskSummary`：标题/描述/标签/创建时间/根动作数/根动作类型集合/根开始动作启用态/搜索文本。`TaskSaver.getTasks(Class)`、`getOrderTasks(Class)`、`getTaskTags`、`searchTasks`、`getTaskIds(tag)` 都先读摘要，只有摘要判定「含该类动作」的任务才解析；`resetAllMonitor` 只遍历四类监控开始动作对应的任务，没有触发器的任务（比如上千张卡的业务任务）在服务连接时完全不反序列化。摘要缺失的老数据由 `migrateAsync` 在后台解析存档 **JSON 树**（不构造 Task/Action）补齐，摘要结构变化时改 `TaskSummarySaver.VERSION` 让旧摘要整体重建。`TaskSave.getOriginTask` 按「上次落盘 JSON 串」缓存解析结果，触发器重建一次保存连取多次 origin 只解析一次；`TaskSave.writeIfChanged` 在触发器有变化时会在后台线程先预热 origin。

- **任务列表按需加载**：任务页首次同时读取分组和上次停留页的摘要，`TaskPageItemRecyclerViewAdapter.showPage` 按最终顺序摆好卡片；摘要卡可按 id 进入蓝图或参与选择。卡片挂载后再补完整任务和触发器，离屏取消尚未开始的读取，回调按槽位和读取代数识别过期结果。缺少摘要时用原存档 JSON 补齐，冷任务的列表读取与蓝图入口共用同一个解析结果。无障碍服务冷连接先在后台读取需要注册的触发器存档，完成后在主线程按当前任务注册。

- **蓝图卡片复用池与尺寸缓存**：窗口回收的卡片进 `CardLayoutView.cardPool`（`LinkedHashMap` 访问序，上限 16，只按「同一 Action 对象」复用，动作删了立即移除），`obtainCard` 优先取池里的旧卡再退回 `CardFactory.create`。`CardMeasureCache` 两级键：内容指纹（卡片类型为 `NormalActionCard` + 展开状态 + 字体缩放 + 每个针脚的类/标题/hide/连线/值文本长度，值类型不认识就整卡不进缓存）→ 尺寸，以及动作 id → 实测尺寸（`measuredSizeOf`，给 LOD 与可见性判断用，避免每帧现算指纹）。`ActionCard.onMeasure` 命中指纹且尺寸未变时直接 `setMeasuredDimension` 跳过子 View 测量；否则按缓存尺寸一次 `EXACTLY` 测量，未命中才走「自然测量 + 按网格对齐再测一次」。

- **蓝图自绘图标按钮**：卡片工具条与针脚行的图标按钮是 `BlueprintIconButton`（`AppCompatImageButton` 子类），不再用 MaterialButton；保留 `setIconResource(int)` 与 `setChecked/isChecked` 两个 API，选中态用 `state_activated`（ImageView 的 drawable state 不能追加 `state_checked`），配套选择器是 `@color/blueprint_*`，描边/选中填充/圆形水波纹都在 `onDraw` 里自绘。布局里对应元素没有 `style="?attr/iconButton*"` 了，尺寸/内边距显式写 `?attr/iconButtonSize` / `?attr/iconButtonPadding`；带文字的槽位按钮（keySlot/valueSlot 等）仍是 MaterialButton，`varBox` 这类 MaterialButtonGroup 也只在这些槽位保留时才继续用。

- **蓝图 LOD 代理绘制**：视口内可见卡数 >150 或缩放 <0.3 时 `updateLodMode` 进 LOD——已物化卡片全部回收进池，`dispatchDraw` 在网格之后用批量 Path 画代理（圆角矩形 + 针脚点 + 近似连线，连线用两端卡片左右中点直连；标题只在缩放 ≥0.4 时画），点一下代理卡由 `materializeLodCardAt` 只物化那一张；可见卡数 ≤150 且缩放 ≥0.3 时退出 LOD 并恢复真实卡片。`prepareTaskCapture` 先 `exitLodMode()` 再物化全部，否则导出会得到空图。LOD 视觉是近似（卡片宽度取 `measuredSizeOf`，没有实测尺寸的按网格估算），交互只有平移/缩放/点卡，框选与拖卡要在真实卡片下做。

- **导入预检**：`ImportTaskDialog.showParsed` 先跑 `TaskImportChecker`（对照原始 JSON 与解析结果），发现未知动作类型/动作读不出来/整任务读不出来/连线断链时先弹「导入检查」，点「导入」才进入导入对话框；预检与 APK 一致不校验变量，JSON 解析失败时返回空结果不拦截。

- **瀑布流列表用 SafeStaggeredGridLayoutManager**：任务列表、任务搜索、工具页、模型管理、卡片选择和应用选择均使用 `utils/ui/SafeStaggeredGridLayoutManager`。RecyclerView 1.2.1 在 detach 时会清空列，已挂载的子项可能仍留在列表；直接进行滚停间隙检查会访问空列。回收过程中 `LayoutParams.getSpanIndex()` 为 `-1` 表示子项还未分配列，继续惯性滚动可能在 `recycleFromStart` 或 `recycleFromEnd` 访问空列引用。布局管理器跳过这一步滚动与滚停检查，在下一帧请求重排，`onLayoutCompleted` 后允许滚动；重新挂载时也会请求布局。滚停间隙检查仍保留越界日志，新增瀑布流列表继续使用这个布局管理器。
