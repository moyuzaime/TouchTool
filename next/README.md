# Rust P0 · Android 窗口与绘制原型

[实施方案](../docs/Rust重构实施方案.md) · [带标注的操作说明](../docs/UI组件说明.md#rust-p0) · [窗口接口](schema/README.md) · [K70 原始记录](acceptance/k70-p0.log)

**定位**　这是重构验证包。主界面沿用任务、工具、设置三个入口。首次启动创建「计时示例」，点任务卡进入蓝图。新建任务、针脚、连线和子任务保存在应用私有目录，不读取旧版存档。蓝图运行键在无障碍服务可用时从第一个手动执行动作启动副本，再点停止。工具页的计时服务独立运行。点击、拖动及读屏操作共用 Rust 命中区域。

| 任务 | 新增任务 | 蓝图 |
|---|---|---|
| [<img src="../docs/ui/images/src/p0-tasks.png" width="235" alt="任务页">](../docs/ui/images/src/p0-tasks.png) | [<img src="../docs/ui/images/src/p0-create.png" width="235" alt="新增任务">](../docs/ui/images/src/p0-create.png) | [<img src="../docs/ui/images/src/p0-blueprint.png" width="235" alt="示例卡片">](../docs/ui/images/src/p0-blueprint.png) |

[<img src="../docs/ui/images/src/p0-land.png" width="720" alt="工具页独立的绘制样例">](../docs/ui/images/src/p0-land.png)

## 模块和取舍

- `:nextApp` 对应 `next/android/app`。沿用根 Wrapper、AGP 9.4.1、AndroidBuildConfig、JBR 21 和 NDK 30.0.15729638。SDK 24–37，arm64-v8a。`:app` 保留原工程，新包的图标从 `test@916b6566` 同名矢量资源复制，运行时不加载原应用。默认 Release 与在用程序同包。签名目录默认读根目录 keystore，独立工作树可从命令行传入原仓库的本地目录。禁止把密钥或密码放入版本库。
- `next/rust` 使用 Rust 1.91.1 和锁定的 Cargo 依赖。Rust 维护导航、文本和选区、计时、相机、图元及命中区域。`scene.rs` 同步生成场景和语义树，`blueprint.rs` 和 `catalog_view.rs` 绘制原版动作，工具页的 25 × 40 重复矩形用于压力测试。压力测试图元不参与加卡。
- 检查了 Slint 1.14.1 标准 Android 后端的 `android_main` 与 AndroidApp 入口。P0 需要由服务单独创建窗口并共用 Kotlin 宿主，因此先采用方案中的自绘备选路径。未实现 Slint 自定义平台，也没有 Slint 与 wgpu 的同机对照数据。Slint 未打入 APK。
- `wgpu 24.0.5` 使用 Vulkan，在主窗口将图元批量实例化。JNI 向系统字体栅格服务按不同的文字、尺寸请求掩码，同帧重复文本共享图集。浮窗及软件模式直接写入带 stride 的 RGBA8888 缓冲。软件模式切回 Vulkan 时，旧 Surface 的 CPU 生产者连接会导致重新连接失败，先释放旧代次再连接新包装。后端切换由设备测试断言。Kotlin 负责 TextureView、系统回调、输入代理、无障碍节点提供器、通知和服务。图形队列与主线程分开，空闲不申请连续帧。
- 直接依赖 wgpu、raw-window-handle、pollster、jni、libc、serde、serde_json、regex、unicode-segmentation，来源和校验摘要以 Cargo.lock 为准。wgpu、jni 和 raw-window-handle 提供 MIT 或 Apache-2.0 许可，pollster 提供 Apache-2.0，Unicode 分词库许可见对应版本 Cargo.toml。字体使用设备系统字体。发版前仍需归档传递依赖的完整许可及符号。`build/outputs/symbols/release` 保留未剥离库。
- `acceptance/baseline.csv` 是 916b6566 的 431 条范围索引，含 242 个动作、99 个设置、42 个针脚组合、28 个组件和 20 个产品场景。`baseline.py` 用固定提交与文件中的标识交叉核验。核对范围不增加已实现数量。P1 起按实施方案单独挂接每项运行证据。

## 构建和复测

以下命令在仓库根目录执行。先准备 `local.properties`、AndroidBuildConfig 版本目录、Rust Android 目标和指定 JBR。测试包独立使用 `top.bogey.touch_tool.rust.p0test`。服务和 UiAutomation 需要已解锁的指定 K70，双浮层需要已授予悬浮窗权限。

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:Path = "$HOME\.cargo\bin;$env:JAVA_HOME\bin;$env:Path"
python next/acceptance/baseline.py
Push-Location next/rust
cargo fmt --all -- --check
cargo test --locked -- --include-ignored
cargo clippy --all-targets --locked -- -D warnings
cargo clippy --target aarch64-linux-android --locked -- -D warnings
Pop-Location
.\gradlew.bat "-PappIdSuffix=.rust" "-PtouchKeysDir=D:\xm\TouchTool\keystore" "-PnextVersionCode=254684037" :nextApp:testReleaseUnitTest :nextApp:assembleRelease :nextApp:assembleReleaseAndroidTest :nextApp:lintRelease
.\gradlew.bat checkDocs
python tools/docs/annotate_ui.py --check
```

`nextVersionCode` 是构建参数。此次仅在 K70 验证时显式沿用已装版本码 254684037，便于同签名原包覆盖恢复。默认开发值 260000001，不可将此测试覆盖规则直接用于正式分发。装机前先核实机型、签名、包名、版本与可用恢复包。严禁为测试卸载旧应用、清数据或强制降级。

```powershell
$apk = 'next/android/app/build/outputs/apk/release/nextApp-release.apk'
apksigner verify --print-certs $apk
aapt2 dump badging $apk
jar tf $apk | Select-String '^lib/'
adb -s dae279cb install -r $apk
adb -s dae279cb install -r next/android/app/build/outputs/apk/androidTest/release/nextApp-release-androidTest.apk
adb -s dae279cb shell am instrument -w -r top.bogey.touch_tool.rust.p0test/org.touchtool.next.TaskTestRunner
adb -s dae279cb shell am start -W -n top.bogey.touch_tool.rust/org.touchtool.next.MainActivity
```

## 蓝图编辑验证 · 2026-12-23

基准为 `test@916b6566`。按 [原版卡图导出步骤](../docs/cards/README.md) 在 320 dpi 模拟器运行 Debug 卡图服务，导出目录同时写入 `_blueprint.json`。运行 `python next/acceptance/catalog.py <导出目录>/_blueprint.json --check` 校验动作、分组、针脚、实测布局、连接类型、测试清单和矢量图标。去掉 `--check` 可重新生成。Release 只读取编译进 Rust 的目录。

[实测截图与操作步骤](../docs/UI组件说明.md#rust-p0) · [K70 遍历记录](acceptance/k70-catalog.log) · [前次双卡记录](acceptance/k70-blueprint.log)

| 范围 | 当前状态 |
|---|---|
| 加卡 | 注册 242 项。预设 28 组共 238 个不同动作，支持中文、拼音和首字母。任务和变量另有入口。原版 GET_VARIABLE、SET_VARIABLE 无独立加卡按钮 |
| 单卡 | 支持复制、锁定、备注、二次确认删除和展开状态。按动作条件显示针脚，动态组可增删、整行长按排序并撤销 |
| 针脚 | 执行线和数据线按方向与类型匹配，拖至空白处按针脚筛选，自动接线与加卡可分别撤销。支持布尔、数字、单选、多选、日期时间、坐标分项和范围锁定等编辑 |
| 画布 | 支持平移缩放、拖动对齐、边缘滚动、框选和批量锁定、复制、删除。按开始卡和自定义开始卡整理执行分支和参数列，锁定及孤立卡片不动。撤销与重做最多 50 条，离开蓝图清空历史 |
| 执行线 | 支持拖接可见执行槽位、双击断开、长按移动、单击跳转和跳回。连线路径、圆角、动画和遮挡命中仍需逐项比对 |
| 专用选择 | 应用、活动、图标、图片、文件、铃声、任务与变量引用、多选搜索、控件条件、公式函数、全屏文本和手柄绑定。应用列表受系统可见性限制。屏幕取样需要用户启用无障碍服务并主动发起 |
| 脚本与快捷方式 | 复用仓库中的 Rhino 1.7.15 进行限时预览，只提供日志和变量读取接口。桌面快捷方式只定位当前进程中的蓝图 |
| 特殊卡片 | 列表与字典可选择元素和键值类型，联动下游并可撤销。输入配置分开编辑名称和默认值 |
| 屏幕取样 | 位置和区域微调、取色放大镜、手势录制和系统回放、控件树搜索与属性、`.ttl` 导入导出。只采集当前应用在主屏的窗口。取样服务不订阅持续事件，截图要求 Android 11 或以上 |
| 识别测试 | 七种找图方式、区域与参数、同帧测速与 OpenCV 对照、颜色筛选、控件与正则路径、OCR 试读及文字匹配。识别试点前重新检查目标 |
| 模型管理 | 工具页右上角或 `tt://open_tool?model_manager`。从 ZIP 导入 OCR 或 YOLO，编辑 OCR 检测参数，复制 YOLO 标签，两秒内再点一次删除。模型选项按时间同步到卡片 |
| 尚未还原 | 暂存组、转自定义任务、触发器调度、全部动作的执行、全局悬浮日志、特权虚拟屏和大图后台位图缓存。部分特殊卡、文本编辑、弹窗、连线及动画与原版有差异 |

### 蓝图任务链路

- 更多菜单提供整图取景、日志、截图、任务代码、卡片代码、运行屏幕与记录日志细节。任务代码共用原版布局，保存时由 Rust 校验任务树和连线。取消保留原图。
- `persistence.rs` 给当前任务、其他根任务与子树建立快照。后台合并写入，保存键和退到后台会请求立即写入。仪表通过 `TaskTestRunner` 使用单独的缓存目录。
- `execution.rs` 和 `triggers.rs` 处理任务调用、事件匹配、变量及分支。Android 平台动作通过 JNI 调用。用 `python next/acceptance/execution.py --check` 核对[逐动作清单](acceptance/execution.csv)。清单只定位代码引用。事件匹配、卡片读写、合成输入和真实系统执行需要分别验证。
- 异步分支采用协作调度，阻塞调用仍可能延迟其他分支。外部触发、特权输入、浮窗及跨应用窗口操作受授权限制。HTTP 控制页与 MCP 尚未开放，真实服务商请求未验收。
- `overview.rs` 处理取景边界、20% 以下的总览、点卡恢复、整图截图与分区缓存。当前缓存的是绘制指令。虚拟屏通过 Android DisplayManager 创建，无法替代有特权的跨应用窗口操作。

## 专用控件设备验证

K70 的 [模型与识别测试记录](acceptance/k70-models.log)、[连续测试记录](acceptance/k70-sampling.log) 与 [界面截图](../docs/UI组件说明.md#rust-专用卡片与取样) 分别记录设备测试和操作入口。应用与活动查询使用系统设置，手柄使用模拟设备。屏幕与手势另在授权后仅针对原型自身的单色测试页取样，确认了节点、中心像素和短划动抬起事件，随后恢复设备无障碍设置。普通仪表运行不请求该授权，也不分发手势。

- HyperOS 在纯后台离屏测试中记录了 `freezeUid SUCCESS`，同时测试线程的超时器也停止推进。启动前台 Activity 解除冻结后，测试超时立即返回。`ForegroundRenderRule` 通过测试宿主限时启动本应用，在前台运行目录、特殊控件、手柄与取样面板测试，结束后回收页面。设备需先解锁，不需要调整电池策略。首页标签图标和示例分组使用独立无障碍编号。
- APK 使用 `libtouch_core.so`、项目内置 OpenCV 的 `libopencv_java4.so`、NDK 的 `libc++_shared.so` 和 LiteRT 2.3 的 `libLiteRt.so`、`liblitert_jni.so`。LiteRT 的 Kotlin 元数据版本高于当前插件，`:nextApp` 配置跳过版本检查，仅使用其 Java Interpreter 接口。
- OCR 从应用私有 `files/model/<目录>/metadata.json` 与同目录的检测、识别 `.tflite` 文件读取，未预装模型。ZIP 根目录需包含 `metadata.json` 和各 `modelName` 对应的 `.tflite`。仅接受平铺的文件，最多 256 项、解包后共 512 MiB、元数据不超过 4 MiB。同 id 导入先验证文件和配置再替换。识别时才由 LiteRT 加载模型，导入成功不保证模型可推理。`androidTest/assets/det.tflite` 与 `rec.tflite` 是常量输出的测试图，只验证加载、检测外框、置信度、文字解码和区域偏移。另在 K70 用真实 PaddleOCRv5 模型校验中文、数字和 15 行中文的识别顺序。测试包不附带该模型。
- [原图与测试范围](../docs/UI组件说明.md#分项对照)列出测试样例的差别。多尺度模板使用 OpenCV 区域平均缩小或线性放大，二值掩码按输出尺寸取最近邻。灰度满分匹配会在相关系数受舍入影响时复核像素。TouchVision 缓存上限 32 MiB、512 项，按内容核验并复用派生模板。内存紧张时清理。上次未命中后可用 ARM64 NEON 平方差排除，遇到候选或预算不足仍执行原搜索，OpenCV 对照不读写该缓存。
- Rust 匹配器在合成图上检查七种参数分支。复杂轮廓面积、遮罩、边缘匹配、定向检测框和性能数据可能与原版不同。Android 8 起连续笔画可保留长按与停顿，Android 7 采用连续路径。节点详情的来源布局无法获取时显示短横线。[K70 专项记录](acceptance/k70-vision.log)覆盖系统 ZIP 选择器回传和双指长轨迹。未验证跨应用试点及逐像素、逐帧一致性。

## 初版 P0 验证记录 · 2026-12-23

设备 23113RKC6C，serial `dae279cb`，Android 17，OS4.0.2.0.XNKCNXM。实际安装 `top.bogey.touch_tool.rust`，P0.254684037，APK 5,378,878 字节，签名与在用包一致。该初版的唯一原生库为 `lib/arm64-v8a/libtouch_core.so`。

| 检查 | 观察结果 |
|---|---|
| 主机与构建 | 5 个 Rust 单测和一次显式 SVG 预览测试、2 个 JVM 选区测试、原工程 486 个回归测试、两端 Clippy、Release 构建和完整 Lint 通过 |
| systemReader | 真机主屏经 UiAutomation 收到焦点事件，进入计时示例，切换启用，读取选中状态，返回任务页。未以此代替 TalkBack 语音确认 |
| overlays | 不开 Activity 启动服务，两扇真实系统浮窗正常挂载，重复启动不增加计时实例，收起后窗口释放 |
| presentation | K70 独立显示窗口与两扇浮窗共存。验证中文组合区、跨行选区、16,384 字符输入、表情簇删除、键盘焦点、眼睛收放、开关、取消手势、主题、横竖屏尺寸切换及 Vulkan → 软件 → Vulkan。连续 100 次创建和销毁 Presentation，结束后窗口和 TouchRender 线程均归零 |
| resourceChurn | 错误协议拒绝，另建 100 个 Surface 实际绘制并回收，失效 ID 无法操作，渲染表归零 |
| 实际屏幕补测 | 搜狗拼音输入“测试”，主屏点任务卡进入蓝图，顶栏启动计时，工具页显示双浮窗，旋转横屏再恢复自动旋转，锁屏解锁后同一计时继续。停止后无计时服务残留 |

最终设备套件 4 项通过，用时 28.693 秒。截图由设备测试中的 Presentation 以 420 dpi 从 TextureView 取回，未混入系统通知或其他应用。主屏也实际核对了布局。测试宿主使用限定目标组件的启动命令和超时监视器，避免厂商 ROM 挂起后台 startActivitySync。

## 初版 P0 观测和剩余风险

主屏冷启动单次 am start -W 的 TotalTime 为 216 ms。设备套件主屏第一次 JNI draw 为 97.175 ms，恢复 Vulkan 为 59.111 ms。这些值分别测量不同区间。工具页运行 6 次 510 ms 平移后，系统 gfxinfo 报告 206 帧，0 个慢帧，P95 为 5 ms。该值只反映宿主窗口合成，不能证明 Vulkan 交换链端到端帧率达标。

同一进程总 PSS 从冷启动采样的 160,178 KiB 上升至平移后的 294,696 KiB，回到示例蓝图后仍有 278,585 KiB。采样包含图形缓冲预热，不能判定泄漏。增量超过规划中的 80 MiB 目标，需要统一预热、固定视口、跟踪 GPU 分配和空闲释放再测。当前不宣称性能达标。

搜狗拼音未提交的候选在旋转时丢失，需继续检查输入法会话重建。仍需验证系统分屏、真实 TalkBack 语音顺序、浮层透明角穿透、实际 GPU 设备丢失、超大字号和长时间内存曲线。当前仅测强制切换渲染路径，未注入真实设备故障。初版手势覆盖拖动画布和双指缩放，当前编辑范围见上方蓝图编辑验证。任务列表只用于少量临时样例，尚无完整滚动、持久化与正式任务执行。以上项目保留为后续验收条件。
