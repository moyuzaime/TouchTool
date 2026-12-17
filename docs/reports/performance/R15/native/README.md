# R15 原生异常定位复核

本次沿用[运行兼容组](../runtime/README.md)的 `.r0` Release APK 与对应未剥离库。两份文件的 SHA-256 均与[采集校验表](../runtime/sha256.json)一致。真实 ELF 的 SHA-1 Build ID 为 `45c3f4e720b4bebafaa1d0bff691b789a1af177f`。生产 Rust 选项保持默认关闭。

## 可复核结果

- APK 中 arm64-v8a 库和留存符号的 Build ID 一致。JNI 入口 ping、read、compile、advance、resumeChecked、control 全部解析到各自导出名和 `touch-core/src/lib.rs` 的导出宏。
- [probe.json](probe.json) 中的 `synthetic` 取自这份 ELF 的四个函数入口地址。程序将地址拼成模拟 Android 文本行，交给实际堆栈解析器。该列表不代表真实调用顺序。本次没有触发原生进程崩溃，未采集用户的 tombstone。
- 改变首行 Build ID 的第一个字符后，解析器拒绝定位。主机执行 `python -B tools/bench/test_rust_symbols.py` 两项通过，覆盖无关模块、缺失标识、构建不符和非相对 PC。
- 主机在 `rust/` 下执行 `cargo test --offline --locked --all-features -p touch-core --release -j1`，一次受控的可展开 panic 经公共 JNI 宏转为错误码，下一次调用正常返回，1/1 通过。Android 符号表未包含测试专用 `touch_test_panic`。

| 模块相对 PC | 函数 | 本次源码位置 |
| --- | --- | --- |
| `0x5f2f8` | `Snapshot::variable` | `touch-data/src/lib.rs:99`，含哈希表内联链 |
| `0x522b4` | `TaskPlan::compile` | `touch-compiler/src/lib.rs:89` |
| `0x62ffc` | `ExecutionContext::advance` | `touch-runtime/src/lib.rs:151` |
| `0x64ac0` | `Frames::control` | `touch-runtime/src/frames.rs:209` |

## 复核命令

使用构建对应的 NDK LLVM 目录、同一份 APK 和未剥离库。工具会从实际符号表重新定位函数。优化导致函数消失时复核失败，禁止沿用旧地址。

```powershell
$tools = 'D:/AndroidDev/sdk/ndk/30.0.15729638/toolchains/llvm/prebuilt/windows-x86_64/bin'
$lib = 'app/build/outputs/rust-symbols/release/arm64-v8a/libtouch_core.so'
$apk = 'app/build/outputs/apk/release/app-release.apk'
python -B tools/bench/rust_symbol_probe.py --tools $tools --symbols $lib --apk $apk --out build/probe.json
```

发生实际崩溃且已有相应堆栈文本时，调用 `python -B tools/bench/rust_symbols.py --tools $tools --symbols $lib --apk $apk --trace <文本路径>`。只接受目标库的模块相对 PC 与匹配的 Build ID，保留内联链。每个发布变体需独立保存 APK、未剥离库及其校验和。

## 边界

`EngineSession` 为返回到 Java 的编译和运行错误记录模块、任务及动作，能定位针脚时同时附上针脚。控制帧错误由 `TaskFrames` 记录最近业务位置。可展开 panic 与致命信号的行为不同。SIGSEGV、abort 等导致进程终止时，Java 路径不能保证执行，离线符号也无法单独恢复当时的任务和动作。当前未根据系统笼统的原生退出原因推断故障归属或自动修改下次启动配置。若以后默认启用 Rust，需要另行验证同一构建、模块和业务位置的关联及异常后的启动隔离。
