# TouchTool Android Rust

[构建方式](../构建环境.md) · [阶段验收](../docs/核心性能架构升级开发方案.md#r8)

## 边界

- `touch-core` 产出 `libtouch_core.so`。这里只有 JNI 入口使用 `unsafe`，逐处说明环境、指针、数组长度与生命周期条件。导出符号按 JNI 静态命名规则解析。Java 不将 Activity、View、任务引用或原生地址写入快照。
- `touch-bridge` 校验帧与管理代次句柄。`touch-data`、`touch-compiler`、`touch-runtime` 对应数据、计划和执行，`touch-bench` 用于同算法对照。编译工作区不代表业务引擎已切换。R8 能力位 1、2、4 分别表示句柄、数值数组和二进制帧。
- `RustCore.RUST_CORE=false` 禁止新的桥调用，已经取得的句柄仍能收尾。加载、自检、版本或所需能力不匹配时，调用方在启动前保留 Java。代码只在首次查询能力时加载，构建不改变任务引擎选择。
- `RustCore.DIAGNOSTICS` 控制受管调用次数、边界传输字节与 JNI 往返纳秒计数。快照包括 Java 调用开销，不包括调用前编码和返回后解码。直接探针、查询存活数与加载时的直接 JNI 自检不计入受管调用。

## 协议与所有权

TTCR 头固定为 16 字节。前四字节为 ASCII 的 TTCR，随后三个字段是小端 u32，依次为版本 1、相对帧首的载荷偏移量、载荷字节数。偏移至少 16，偏移加长度必须等于总长，整帧最多 64 MiB。文本回显为 UTF-8，Java null 不传给 JNI，空文本编码成空载荷。运行时若需保存孤立代理项，业务载荷使用 UTF-16 码元。基础数值批次用 long[]，浮点按原始位模式搬运。

Java 拥有调用的输入、输出数组，调用期间不得并发写入。JNI 使用 Region API 复制，不缓存局部引用。Rust 读取自己的副本并重新校验边界，再向 Java 新数组写入。未传递所有权的原始 JNI 借用只在本次调用内有效。

句柄低 32 位是下标加一，高 31 位是代次。登记表在互斥锁内校验并取得 Arc，工作在锁外完成。关闭先摘除登记项，再在锁外析构。关闭前已经开始的调用可完成，旧回调不能访问下一代。代次到达上限的槽永久退出。Java 使用 try-with-resources 关闭，重复关闭和过期访问抛出 `RustError`。

负数状态依次为 -1 过期、-2 边界、-3 协议、-4 资源耗尽、-5 原生 panic、-6 句柄类型不符、-7 无效参数、-8 Java 层能力不可用。panic 在 FFI 入口捕获，JNI 数组异常保留给 Java。不可恢复的进程级错误（例如系统终止）仍须通过对应构建的 Build ID、未剥离库和设备堆栈定位。

## 离线测试与真机复查

```powershell
Set-Location rust
cargo fmt --all -- --check
cargo clippy --workspace --all-targets --locked -- -D warnings
cargo test --workspace --locked
Set-Location ..
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest -PrustCore=true
.\gradlew.bat :app:assembleRelease :app:assembleReleaseAndroidTest -Pr0Benchmark=true -PrustCore=true
```

装入对应构建及测试 APK 后，按包名分别运行，关闭 Rust 的验证把 `expectRust` 改为 `false`。不要把 Debug 测试 APK 与 Release 目标混用。

```powershell
adb -s <serial> shell am instrument -w -r -e expectRust true -e class top.bogey.touch_tool.runtime.nativecore.RustCoreDeviceTest top.bogey.touch_tool.debug.test/androidx.test.runner.AndroidJUnitRunner
adb -s <serial> shell am instrument -w -r -e expectRust true -e class top.bogey.touch_tool.runtime.nativecore.RustCoreDeviceTest top.bogey.touch_tool.r0.test/androidx.test.runner.AndroidJUnitRunner
```

`RustContract` 可通过桌面 JDK 的 javac 与本机 cargo build -p touch-core 构建的动态库运行同一组 JNI 边界断言。桌面耗时不能替代真机数据。
