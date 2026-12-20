# R16 隔离 Release 收窄保留范围

本组在 `2da4d6f9` 的应用基础上构建。脚本入口、隔离短测和初版配置见 `a24d4012`，跨包依赖和注册器规则见 `f03140f7`，WorkManager 反射入口见 `a2a06314`。[包内明细](size.json)含 APK 摘要、ZIP 分项、库和模型、Build ID 与代码入口。[配对证据](evidence.json)含两包与映射文件摘要，以及拒绝旧候选的原因。默认发布配置未变，只有显式指定 `-Pr0Benchmark=true -Pr23Apk=r8ResourcesScoped` 才使用收窄方案。

## 体积和运行结果

| 明细标签 | 主包字节 | DEX 压缩字节 | 缺失类 / 资源字段 / 注册器方法 / 启动构造器 | 结论 |
|---|---:|---:|---:|---|
| baseline | 35,503,045 | 9,664,075 | 0 / 0 / 0 / 0 | [K70 基线](../../apkb1/)短测 7/7 |
| r8Resources | 28,890,047 | 3,434,023 | 56 / 12 / 3 / 3 | 旧配置保留项目类，跨包检查未过 |
| r8ResourcesScoped | 28,775,363 | 3,318,234 | 64 / 337 / 3 / 3 | [首次短测](../../apks1/)在 ML Kit 初始化时崩溃 |
| bridgeOnly | 28,923,538 | 3,469,577 | 0 / 0 / 3 / 3 | [第二次短测](../../apks2/)未能注册 ExecutorSelector |
| registrarsOnly | 28,989,074 | 3,528,044 | 0 / 0 / 0 / 3 | [第三次短测](../../apks3/)失败于 Room 反射构造 |
| full | 29,136,530 | 3,674,997 | 0 / 0 / 0 / 0 | 同一套兼容规则，保留整个项目包，静态对照 |
| candidate | 29,021,842 | 3,561,608 | 0 / 0 / 0 / 0 | [第四次短测](../../apks4/)通过 7/7，243 个动作结构与基线一致 |
| ordinary | 35,447,265 | 9,664,075 | 不适用 | 普通未签名 Release，不参与同包对照 |

最终候选 27.68 MiB，比隔离基线少 6,481,203 字节，降幅 18.26%。资源表与 `res/` 合计从 3,139,990 降为 2,791,655 字节。前三轮失败数据均保留。两组早期配置均缺运行依赖。按最终规则比较 full 与 candidate，放宽 UI 私有方法、生成绑定类和资源常量的保留范围后，主包再少 114,688 字节（112 KiB）。这一项以主包字节数为准，分项另计 ZIP 和签名对齐。

- 检查了 242 个注册动作及内部并行入口、10 种卡片构造器、259 个去重的执行方法、42 个针脚注册和 36 种有值控件的组合。348 个数据模型字段、12 个脚本公开声明和 40 个 Java 原生声明的摘要与隔离基线一致。两个仅隔离使用的原生计量导出未进入普通包。
- 各隔离包的 9 个 arm64 库与 3 个离线条码模型逐一核对解压后 SHA-256。库合计 21,452,944 字节，保持原位加载。APK 均通过 ZIP 校验和 16 KiB 对齐检查。
- 旧版 R8 产物在 ScriptApi 上多出公开静态合成方法。JBR 运行项目 ScriptEngineHost 与 Rhino 1.7.15 时，同包同名的无副作用测试入口在有无合成标志两种情况下都能被 typeof 看到，未调用该方法。主线程回调由独立匿名类承载后，各包均未在 ScriptApi 本身检出该入口。R8 使匿名类构造器公开，明细中以 generatedPublic 单列。
- 文字识别实现和模型在测试 APK，条码与共用组件在宿主。apks1 的 TextRegistrar 和 zzp 实际存在于测试包，缺少主包的父类 LazyInstanceMap。apks2 补齐类型后，宿主 CommonComponentRegistrar、VisionCommonRegistrar、BarcodeRegistrar 都有 getComponents 却缺少公开无参构造器。现按实际类定义和成员检查四个注册器。对测试包依赖的三个编译注解及 libcore.io.Memory 的告警处理限定在隔离测试包。
- apks3 的 ML Kit 初始化已恢复。合并清单中 WorkManagerInitializer 由 work-runtime 2.9.1 提供，在 MainApplication 的 MMKV 和设置初始化前运行。Room 2.5.0 自带保留数据库类的规则，产物中的 WorkDatabase_Impl 缺少公开无参构造器。apks4 保留该构造器和两个输入合并器构造器，逐一核对了 14 个启动类。保留原有组件和初始化次序。
- Debug 单测 450/450，离线工具测试 130/130。K70 基线和候选分别通过 7 项，已对照原始安装包与回传摘要，另以压缩归档复核。测试中脚本试运行写变量、启动任务和 POST 被拒，脚本停止生效，Rust 借出句柄全部归还，C++ 颜色检测的有结果与无结果两条路径均符合预期。
- 运行时的旧任务导入与重开、离线识别、低空间安装、内存和正式冷启动对照单列验收。此次基线代码早于旧任务回放用例，不允许将缺测算成通过。

## 归档复算

以下命令不接触设备，按登记的双包摘要核对压缩日志，会输出 `apkFilesChecked=false`。缺少终态、用例跳过、回传丢失、设备或安装包摘要不符均会报错。使用本机原始目录且不传 `--archive` 时，程序直接重算两份 APK 摘要。

```powershell
$report = "docs/reports/performance/R16"
python -B tools/bench/apk_probe.py "$report/apkb1" --archive "$report/apk/scoped/evidence.json" --without-legacy
python -B tools/bench/apk_probe.py "$report/apks4" --archive "$report/apk/scoped/evidence.json" --without-legacy
```

## 最小复验流程

1. 在同一源码版本依次装配基线和候选。每轮以新目录单独保留 `app.apk`、`test.apk`、构建日志及有 R8 时的 `mapping.txt`。普通 Release 单独构建，保留正式发布路径的结果。
2. 用配套基线主包和测试包生成或复核跨包清单，按两包 DEX 的实际所有权查错。测试依赖变更时须审阅新清单，随后重建候选。按[包内复算命令](../README.md)执行 `apk_size.py`，并复查声明、原生符号、模型和装载方式。复测 full 组时，将候选命令中的 `r8ResourcesScoped` 替换为 `r8Resources`，另存双包。

```powershell
.\gradlew.bat --offline --max-workers=1 -PrustCore=true -Pr0Benchmark=true :app:assembleRelease :app:assembleReleaseAndroidTest
# 先另存基线两包到 $base
python -B tools/bench/apk_bridge.py $base --rules app/r23-bridge.pro --check
.\gradlew.bat --offline --max-workers=1 -PrustCore=true -Pr0Benchmark=true -Pr23Apk=r8ResourcesScoped :app:assembleRelease :app:assembleReleaseAndroidTest
# 另存本轮两包和映射到 $candidate
python -B tools/bench/apk_bridge.py $base --rules app/r23-bridge.pro --check --candidate $candidate
```

3. 仅主调度在独占 K70 并确认无在途测试后，安装既定的两份 .r0 包。基线、候选分开执行。使用新目录保存安装摘要与状态流。检测到错误、超时、已有记录或设备变更时停止，保留现场。默认应有 8 项，其中动作结构 1 项，反射、脚本和 JNI 3 项，脚本卡 3 项，历史任务往返 1 项。仅早期测试包不含旧任务用例时显式传入 `--without-legacy`，结果中会标记 `legacy=not_run`。

```powershell
python -B tools/bench/apk_probe.py $run --installed "$candidate/app.apk" "$candidate/test.apk"
```

4. 安装验证成功后再交错冷启。采集器会按正反序覆盖安装隔离主包并强停，需在主调度时段内运行。双方各预热两次，正式样本单独统计。仅复算时省略 `--installed`，输入已采集目录。冷启只按原始上报的 TotalTime 计算 P95 增幅，另报等待时间和温度。单组短测不能替代 R0 的同机同环境性能门槛与 R23 测试。

```powershell
python -B tools/bench/cold_start.py -s dae279cb --apk "baseline=$base/app.apk" --apk "candidate=$candidate/app.apk" --out $cold --repeats 10
python -B tools/bench/apk_probe.py $run --cold $cold --baseline "$base/app.apk"
```
