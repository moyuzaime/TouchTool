# R15 本包面板与无障碍点击

## 真机路径

使用隔离 `.r0` 包，挂载 `TYPE_APPLICATION_PANEL`（1000），令牌仅来自本包前台 Activity。复用产品 `FloatViewParent` 与 `FloatWindowHelper` 布局、移动、显示和移除，外层加窗由测试持有。系统窗口实测横向移动 24 像素后，仅取当前随机标记按钮的本包焦点事件源。产品 `NodeTouchAction` 精确点击经过校验的系统节点，成功出口继续执行一张零延迟动作。真实按钮监听启动独立的 100 步根任务。

[真机环境](windows-env.json)为 23113RKC6C（dae279cb），Android 17，API 37，arm64-v8a，120 Hz，1440 × 3200，560 dpi。隔离包版本 `261217_1326`，运行器 [1/1 通过](windows.log)。[压缩样本](windows.jsonl.gz)记录同一进程的两组结果。应用、测试包和未剥离库的 SHA-256 见[校验表](sha256.json)，APK 与符号库的 Build ID 核验见[符号记录](symbols.json)。

| 开关 | 节点任务路径与步数 | 按钮触发任务路径与步数 | 节奏等待 ms | 节点任务 ms | 事件耗时 ms |
| --- | --- | --- | ---: | ---: | ---: |
| 默认关闭 | JAVA × 2 | JAVA × 100 | 46.176 | 61.572 | 64.854 |
| 显式打开 | JAVA_FALLBACK × 2 | RUST_VM × 100 | 83.123 | 154.423 | 157.300 |

显式打开时，含系统节点的任务在开始业务前回退 Java。后续独立根任务走 Rust 顺序执行器。控件操作仍由 Android 完成，未把节点引用传入 Rust。

## 验收范围

- 每轮仅收到一次按钮回调，点击事件类型为 `TYPE_VIEW_CLICKED`。面板移除后节点刷新失败。恢复引擎关闭状态后，活跃实例、缓存字节和存活句柄均为零。
- 节点任务耗时含原手势节奏等待。事件耗时从进入 UiAutomation 等待到拿到点击事件，包含节点任务，不额外等待按钮触发的任务收尾。两轮仅用于正确性验证，不比较性能。
- 本次使用 Android UiAutomation 保留其它无障碍服务状态。未启动本应用的无障碍服务、未授予悬浮权限、未注入全局触摸，也未遍历设备窗口。此结果不覆盖真实无障碍服务连接、跨应用系统悬浮窗、全局手势注入及厂商权限差异。

## 复核

真机采集命令为 `python -B tools/bench/windows.py run -s <真机序列号> --out <新目录>`，需先安装对应 `.r0` Release 和测试 APK。离线执行 `python -B tools/bench/windows.py report --out docs/reports/performance/R15/windows` 核对环境、压缩前原始样本摘要、路径、耗时范围和资源释放。另执行 `python -B tools/bench/test_windows.py`，三项通过。
