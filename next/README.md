# Rust P0 · Android 窗口与绘制原型

[实施方案](../docs/Rust重构实施方案.md) · [带标注的操作说明](../docs/UI组件说明.md#rust-p0) · [窗口接口](schema/README.md) · [K70 原始记录](acceptance/k70-p0.log)

**定位**　这是技术验证包。主界面沿用任务、工具、设置三个入口。首次启动在内存中生成一张计时示例，点卡片进入蓝图。右下角加号创建临时任务，退出进程即丢弃。原有数据没有迁移器，应用不打开旧存档。运行按钮仅启停单个前台计时实例。示例中的执行线、提示内容和部分工具图标只用于外观核对，不能据此认定完成了任务编译、编辑存档或动作执行。

| 任务 | 新增任务 | 蓝图 |
|---|---|---|
| [<img src="../docs/ui/images/src/p0-tasks.png" width="235" alt="任务页">](../docs/ui/images/src/p0-tasks.png) | [<img src="../docs/ui/images/src/p0-create.png" width="235" alt="新增任务">](../docs/ui/images/src/p0-create.png) | [<img src="../docs/ui/images/src/p0-blueprint.png" width="235" alt="示例卡片">](../docs/ui/images/src/p0-blueprint.png) |

[<img src="../docs/ui/images/src/p0-land.png" width="720" alt="工具页独立的绘制样例">](../docs/ui/images/src/p0-land.png)

## 模块和取舍

- `:nextApp` 对应 `next/android/app`。沿用根 Wrapper、AGP 9.4.1、AndroidBuildConfig、JBR 21 和 NDK 30.0.15729638。SDK 24–37，arm64-v8a。`:app` 保留原工程，两个应用没有源码或资源依赖。默认 Release 与在用程序同包。签名目录默认读根目录 keystore，独立工作树可从命令行传入原仓库的本地目录。禁止把密钥或密码放入版本库。
- `next/rust` 使用 Rust 1.91.1 和锁定的 Cargo 依赖。Rust 维护导航、文本和选区、计时、相机、图元及命中区域。`scene.rs` 同步生成场景和语义树，`blueprint.rs` 单独绘制手动执行与弹出提示，工具页的 25 × 40 重复矩形用于压力测试。两者与正式动作注册表无关。
- 检查了 Slint 1.14.1 标准 Android 后端的 `android_main` 与 AndroidApp 入口。P0 需要由服务单独创建窗口并共用 Kotlin 宿主，因此先采用方案中的自绘备选路径。未实现 Slint 自定义平台，也没有 Slint 与 wgpu 的同机对照数据。Slint 未打入 APK。
- `wgpu 24.0.5` 使用 Vulkan，在主窗口将图元批量实例化。JNI 向系统字体栅格服务按不同的文字、尺寸请求掩码，同帧重复文本共享图集。浮窗及软件模式直接写入带 stride 的 RGBA8888 缓冲。软件模式切回 Vulkan 时，旧 Surface 的 CPU 生产者连接会导致重新连接失败，先释放旧代次再连接新包装。后端切换由设备测试断言。Kotlin 负责 TextureView、系统回调、输入代理、无障碍节点提供器、通知和服务。图形队列与主线程分开，空闲不申请连续帧。
- 直接依赖 wgpu、raw-window-handle、pollster、jni、unicode-segmentation，来源和校验摘要以 Cargo.lock 为准。wgpu、jni 和 raw-window-handle 提供 MIT 或 Apache-2.0 许可，pollster 提供 Apache-2.0，Unicode 分词库许可见对应版本 Cargo.toml。字体使用设备系统字体。发版前仍需归档传递依赖的完整许可及符号。`build/outputs/symbols/release` 保留未剥离库。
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
adb -s dae279cb shell am instrument -w -r top.bogey.touch_tool.rust.p0test/androidx.test.runner.AndroidJUnitRunner
adb -s dae279cb shell am start -W -n top.bogey.touch_tool.rust/org.touchtool.next.MainActivity
```

## K70 验证记录 · 2026-12-23

设备 23113RKC6C，serial `dae279cb`，Android 17，OS4.0.2.0.XNKCNXM。实际安装 `top.bogey.touch_tool.rust`，P0.254684037，APK 5,378,878 字节，签名与在用包一致。唯一原生库为 `lib/arm64-v8a/libtouch_core.so`。

| 检查 | 观察结果 |
|---|---|
| 主机与构建 | 5 个 Rust 单测和一次显式 SVG 预览测试、2 个 JVM 选区测试、原工程 486 个回归测试、两端 Clippy、Release 构建和完整 Lint 通过 |
| systemReader | 真机主屏经 UiAutomation 收到焦点事件，进入计时示例，切换启用，读取选中状态，返回任务页。未以此代替 TalkBack 语音确认 |
| overlays | 不开 Activity 启动服务，两扇真实系统浮窗正常挂载，重复启动不增加计时实例，收起后窗口释放 |
| presentation | K70 独立显示窗口与两扇浮窗共存。验证中文组合区、跨行选区、16,384 字符输入、表情簇删除、键盘焦点、眼睛收放、开关、取消手势、主题、横竖屏尺寸切换及 Vulkan → 软件 → Vulkan。连续 100 次创建和销毁 Presentation，结束后窗口和 TouchRender 线程均归零 |
| resourceChurn | 错误协议拒绝，另建 100 个 Surface 实际绘制并回收，失效 ID 无法操作，渲染表归零 |
| 实际屏幕补测 | 搜狗拼音输入“测试”，主屏点任务卡进入蓝图，顶栏启动计时，工具页显示双浮窗，旋转横屏再恢复自动旋转，锁屏解锁后同一计时继续。停止后无计时服务残留 |

最终设备套件 4 项通过，用时 28.693 秒。截图由设备测试中的 Presentation 以 420 dpi 从 TextureView 取回，未混入系统通知或其他应用。主屏也实际核对了布局。测试宿主使用限定目标组件的启动命令和超时监视器，避免厂商 ROM 挂起后台 startActivitySync。

## 观测和剩余风险

主屏冷启动单次 am start -W 的 TotalTime 为 216 ms。设备套件主屏第一次 JNI draw 为 97.175 ms，恢复 Vulkan 为 59.111 ms。这些值分别测量不同区间。工具页运行 6 次 510 ms 平移后，系统 gfxinfo 报告 206 帧，0 个慢帧，P95 为 5 ms。该值只反映宿主窗口合成，不能证明 Vulkan 交换链端到端帧率达标。

同一进程总 PSS 从冷启动采样的 160,178 KiB 上升至平移后的 294,696 KiB，回到示例蓝图后仍有 278,585 KiB。采样包含图形缓冲预热，不能判定泄漏。增量超过规划中的 80 MiB 目标，需要统一预热、固定视口、跟踪 GPU 分配和空闲释放再测。当前不宣称性能达标。

搜狗拼音未提交的候选在旋转时丢失，需继续检查输入法会话重建。仍需验证系统分屏、真实 TalkBack 语音顺序、浮层透明角穿透、实际 GPU 设备丢失、超大字号和长时间内存曲线。当前仅测强制切换渲染路径，未注入真实设备故障。手势支持拖动画布和双指缩放，未实现完整拖线、长按排序与边缘滚动。任务列表只用于少量临时样例，尚无完整滚动、持久化与正式任务执行。以上项目保留为后续验收条件。
