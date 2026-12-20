# R16 发布包体积试验

2026-12-20 在 `e2eb66c1` 的独立工作区以本文的 Gradle 选项和 [R8 规则](../../../../../app/r23-probe.pro)构建。应用源码保持当时的 `d271fd8e` 版本，Rust 核心开启。试验只对显式选择的隔离 Release 生效。普通 Release 仍使用原有打包配置，不带隔离计量。各 APK 的 SHA-256、版本、两库 Build ID、各类成员体积和契约摘要见[实测数据](size.json)。

## 结果

实际文件长度与 ZIP 成员按字节统计。占比对照隔离基线。资源列合计 `resources.arsc` 和 `res/`，SO 列为包内存放的字节数。APK 另含清单、资源以外的 assets、元数据、签名和对齐填充等，分项合计见 JSON。

| 构建 | APK | MiB | DEX | SO | 资源 | 减少 |
|---|---:|---:|---:|---:|---:|---:|
| 隔离基线 | 35,481,133 | 33.84 | 9,655,437 | 21,447,456 | 3,139,990 | — |
| 仅压缩 SO | 22,661,665 | 21.61 | 9,655,437 | 8,695,621 | 3,139,990 | 36.13% |
| 仅 R8 | 29,255,101 | 27.90 | 3,423,000 | 21,447,456 | 3,139,990 | 17.55% |
| R8 与资源裁剪 | 28,884,527 | 27.55 | 3,421,778 | 21,447,456 | 2,791,655 | 18.59% |
| R8、资源裁剪与 SO 压缩 | 16,055,907 | 15.31 | 3,421,778 | 8,695,621 | 2,791,655 | 54.75% |
| 普通未签名 Release | 35,426,177 | 33.78 | 9,655,437 | 21,404,784 | 3,140,002 | 不参与同包对照 |

**优先验证 R8 与资源裁剪。** R8 单项减少 6,226,032 字节，进一步裁剪资源再减少 370,574 字节。保留 SO 原位加载，避免为了下载大小扩大安装开销。两个开启压缩的包在清单中均声明 `extractNativeLibs=true`。按 APK 加解压后全部 SO 计算，分别为 44,109,121 和 37,503,363 字节，仅供拆分成本使用。实际安装占用、低空间安装、冷启动和运行期内存须在同一真机另测。组合包达到 20 MiB 探索目标，未计作发布验收。

## 静态兼容核验

- 隔离试验的 9 个 arm64 库与 3 个离线条码模型解压后 SHA-256 均与基线一致。主要库为 `libnative.so` 7,277,632 字节、LiteRT 5,629,696 字节和条码库 4,946,720 字节。Rust 核心 455,088 字节。未改动图像内核或下线离线能力。六份包均通过 ZIP CRC 和 `zipalign -c -P 16 4`。此检查只涉及 ZIP 对齐。
- 用 SDK 的 dexdump 逐个读取 DEX。242 个动作核对 JSON 与默认构造器，三个变量动作检查实际的 Variable 构造器。42 个针脚注册项检查值、槽位、控件的精确签名及 `PinBase.subType`，`PinAdd` 与 `PinMultiSelect` 使用实际带参构造。另查清单服务类和 `MatchResult` 两个 JNI 构造器。未发现缺失项。
- 模型包 339 个非静态、非临时、非编译器生成字段的名称与类型摘要一致。ScriptApi 的 12 个公开声明（含构造器）一致。D8 在独立合成类生成回调，R8 在 ScriptApi 上新增公开静态合成方法。JSON 的 `generatedPublic` 单列两者，仍需验证脚本可见范围、历史任务导入和 Gson 读写。
- 37 个 Java 原生方法声明的名称与描述符摘要一致。通过 NDK llvm-nm 对照按名静态绑定的导出。普通包只有 35 个对应导出，另两个为 Rust `bench` 特性限定的 `allocations` 和 `measure`。前者有能力位 512 保护，后者仅由压测代码调用。普通包与隔离包的 Rust Build ID 分开保存。
- 首次 R8 保留所有 Rhino 类型时，桌面调试器依赖的 AWT、Swing 与可选 BEAN 转换器的 JavaBeans 在 Android 上缺失，构建失败。试验规则只排除桌面工具的强制保留，保留解释器、Gson 和应用类，禁止改名。Rhino 1.7.15 的 Context 默认用 STRING，宿主未启用 BEAN。仅对该转换器引用的五个桌面 JavaBeans 类型单独处理缺失告警。未在普通构建引入这些规则。
- R8 与资源裁剪、组合方案均已构建配套测试 APK。两者测试包 SHA-256 为 `743f6127c1bf30b0b5188f19b4ae03a2279cf3cc76cfa0e7c5ae6932e046e0d6`。R8 独立试验的 mapping.txt 摘要为 `72ff0af8529b18253b58cdc455a751eb159a8e7cfd710b63a8508a57abddd1b8`，裁剪资源的两组为 `6b28bc662820c6428bbf49daf9ccca3640c19a8ffe81e15e7b9219cbbd02c070`。正式冻结需另存对应版本映射和未剥离库。

本轮仅完成构建和包内静态核查。启用前按 R16～R23 复测动作、针脚、脚本沙箱、旧任务、JNI、离线识别及启动。对应开关默认均关闭。

## 复算

隔离构建的版本号固定、版本名随时间变化。逐组归档主包、测试包、映射和符号后再构建下一组。隔离基线省略 `-Pr23Apk`，其余依次取 `compressed`、`r8`、`r8Resources`、`r8ResourcesCompressed`。普通 Release 省略两项试验属性且只组装应用。未指定隔离包时传入减包属性会在 Gradle 配置期报错，已单独确认。

```powershell
.\gradlew.bat --offline --max-workers=2 -PrustCore=true -Pr0Benchmark=true -Pr23Apk=r8Resources :app:assembleRelease :app:assembleReleaseAndroidTest
$tools = "D:/AndroidDev/sdk/build-tools/37.0.0"
$llvm = "D:/AndroidDev/sdk/ndk/30.0.15729638/toolchains/llvm/prebuilt/windows-x86_64/bin"
$root = "build/v40/size"
python -B -X utf8 tools/bench/apk_size.py --build-tools $tools --llvm $llvm --out "$root/size.json" "baseline=$root/baseline/app.apk" "compressed=$root/compressed2/app.apk" "r8=$root/r8a/app.apk" "r8Resources=$root/r8res/app.apk" "ordinary=$root/ordinary/app.apk" "combined=$root/combined/app.apk"
```

首个标签是参考包。构造器和原生入口核对以当前源码为准，复算历史试验要使用对应版本的注册表。测量不安装 APK，也不纳入设备端长测。
