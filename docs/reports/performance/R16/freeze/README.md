# R16.0 语义冻结与复放索引

冻结点为 `bb97df4aab2705f3c13039dc7948c1e525ee24ad`。这是证据归档与测试方法的版本，不能推断每个历史 APK 都用这一提交构建。[机器索引](index.json)绑定 11 批、7 对隔离 APK、29 个测试类、113 个方法和 3 个输入文件。37 个方法输出了 345 条结构化状态，其中 245 条来自构造器导出。其余 76 个方法保留了设备内断言和成功状态，无法仅靠日志独立恢复其内部每一个值。各批都有可复查的启动、结果和结束记录。后续 [trace2 同包复测](../trace2/README.md)已核对这 113 项及两项附加用例。正式对照和长测计数均为零。

## 核对范围

- 归档清单与真机导出逐行相符，242 个注册动作、1 个内部动作、1,412 个顶层针脚。预检资格为 A/B 9、B 22、C 2、D 209，内部入口跟随父分支。此处不统计加速覆盖率。
- 原始清单有 58 组访问说明和 59 个辅助文件。后续[方法级核查](../contracts.md)扩展到 79 个辅助文件，增加 27 个动作的 34 条条件。两版的真实动作、入口、针脚、动态组和卡片注册结构逐字段相同。索引中的 `registry.open` 对应冻结点，取最新待核查范围应使用当前 `contracts.jsonl` 的 `review.open`。
- `scenarios` 以批次和完整方法名引用样本。查 `batches[批次].tests` 可见每个方法的记录条数及结构化结果摘要，`args` 为复测参数，`log` 相对上一级 R16 目录，`logSha256` 基于解压后的原始字节。按 `build` 查 `builds` 可得时间、系统、设备、主包、测试包和原始清单摘要。按类名查 `sources` 可定位冻结版本的测试实现。
- `history` 另保留 11 批历史复测的 579 个重叠方法记录，含同名方法重复出现。早期 `combined/framePlanReuse` 采用两段采样，后续采用四段，该项保留差异。其余可比较的输出和状态一致。另列停止、窗口焦点及异步分支的 5 批失败，8 项失败未计入通过数。业务识别预检的两次失败另见[原始记录](../README.md)。
- 事件数组顺序受校验。并行用例按分支身份归并，保留每支内部顺序。预检诊断里的运行期 UUID 按首次出现顺序映射，保留相同引用和不同引用的区别。宿主计时、资源采样和进程号独立留在原始记录。重启样本另查两个 PID 不同。受控异步时钟仅接受本批设置的 0、15 或 16 秒。暂停用例先收到回执，再推进测试时钟，`await` 的结束取时可能在推进前后，`epoch1` 的 RUST_VM 等待读数为 0，其他批为 16 秒。不能按这些读数比较真实等待开销。提交、消费、未知、释放和终态分别核对。

## 逐批复测

两包摘要在表内只显示前九位。完整值在索引中。每一行各用独立 instrumentation 进程，最后两行按顺序运行且中间保留隔离包数据。所有复测仅由主调度在 K70 空闲时安排。下表里的数量只计本次选择的测试方法。

| 批次与日志 | 主包 / 测试包 | 方法数 | 输入、动作与判据 |
|---|---|---:|---|
| [contracts](../contracts.log.gz) | cb49ee0c6 / 5e9b28317 | 1 | 全部真实构造器、存档回读与内部起点。原始日志和逐卡表以冻结提交内字节为准 |
| [baseline](../baseline/baseline.log.gz) | d6ac9b4ed / 7290f161c | 4 | A1 数值 601 步、600 条通知、固定种子 16001 与时间 1700000000400，短路前后消费 8 与 6 次。A3 脱敏旧包首次请求前回退。A4 双根列表与字典隔离 |
| [replay](../baseline/replay.log.gz) | d6ac9b4ed / 7290f161c | 7 | 空列表与筛选、JSON 与文本、列表和字典的传入、透传与写回。Java、候选和回读共 21 条轨迹 |
| [engine](../settings1/regression.log.gz) | cb49ee0c6 / 5e9b28317 | 84 | A2、A5～A8 及原有卡片、日志、分支、停止与快照回归。19 个类共同运行，完整选择器见索引 |
| [edits](../edits/before/edits.log.gz) | ffaae2b6b / 77ea46cc3 | 2 | A6 补充覆盖导入、复制、删除与变量变更，核对重编、等待值及最终回收 |
| [causal](../causal/causal.log.gz) | 3d3911118 / 059785884 | 3 | 变量通知、调试暂停、观察者异常与两支反向完成。按分支因果次序核对 172 个事件 |
| [detail](../detail1/failures.log.gz) | c10b95088 / 5b451f7a0 | 7 | 日志拒写、清空、同号复用、压力和恢复。仅有 JUnit 断言状态，按类重跑 |
| [settings](../settings/settings.log.gz) | cb49ee0c6 / 5e9b28317 | 2 | API、Shell 及自动模式 9 组。输入、权限、提交、日志与出口，受控后端不写设备设置 |
| [native](../pilot1/contract.log.gz) | 53805d37f / a69b4ddd1 | 1 | A7 正常原生库加不存在库的加载失败、协议拒绝、句柄生命周期 |
| [send](../epoch1/send.log.gz) | 6dbbea997 / 3c075f9d2 | 1 | A7 首个进程受控提交一次，回执未知，保存旧身份 |
| [receive](../epoch1/receive.log.gz) | 6dbbea997 / 3c075f9d2 | 1 | A7 新进程拒绝旧身份，释放陈旧载荷，消费新回执一次 |

### 主要断言与证据边界

- [A1、A3、A4](../baseline/README.md)和[三路回放](../replay.md)使用真实构造器。旧包请求打开应用和 Toast 只记请求，等待记录原参数。旧任务仅覆盖仓库示例的脱敏子集。
- [A2、A5](../requests.md)使用私有屏自有页面识别与定向输入。A2 的 Java 和 RUST_FRAMES 各走 11 步，事件依次为命中、点击、写 1、等待、未命中、滑动、写 2、等待。A5 使用真实并行卡和受控服务，两支各提交一次，超时支零写回，父级在要求两个完成时返回失败。
- [A6 和协议](../preflight/README.md)验证编辑中旧计划、重做、清理和 757 项协议负向输入。[导入和变量](../edits/README.md)另验任务副本。A8 只覆盖绝对值及写文件两个试点，核对 Java 与实际原生路径，停止后写入数为零。
- [A7](../architecture.md)使用受控权限异常和明确失败、结果未知、迟到回调，未撤销手机授权，未实际断电。[因果事件](../causal/README.md)、[日志](../detail/README.md)和[系统设置](../settings/README.md)各有独立复查范围。

## 复算与新一轮验证

从仓库根目录执行。必须有本地冻结提交及其 Git 对象。检查只读取固定版本归档与当前指定文件。源码或资格更新后，保留该索引，另按[当前清单流程](../contracts.md)重新导出与审查。

```powershell
python -B tools/bench/r16_freeze.py --check
python -B tools/bench/r16_freeze.py --current
python -B tools/bench/test_r16_freeze.py
python -B tools/bench/test_action_contracts.py
python -B tools/bench/test_baseline.py
python -B tools/bench/test_engine_replay.py
python -B tools/bench/test_legacy_task.py
python -B tools/bench/test_causal_events.py
python -B tools/bench/test_preflight.py
python -B tools/bench/test_edits.py
python -B tools/bench/test_setting_replay.py
```

设备调度方复测前记录检出版本、工作树差异、原生能力及构建参数。隔离 Release 的构建方式如下，命令清单仅打印，不会连接设备。

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat --max-workers=2 -Pr0Benchmark=true -PrustCore=true :app:assembleRelease :app:assembleReleaseAndroidTest
python -B tools/bench/r16_freeze.py --commands
```

主调度核对设备、屏幕和两包后，为新候选另建空目录 `$out`。逐条执行打印出的命令，保留每批完整原始状态和失败输出。用现有采集器保留原始字节。将实装包保存为 `app.apk`、`test.apk`，按[清单格式](../settings1/manifest.json)保存 `manifest.json`。每批开始前另存设备端两包身份与来源记录。

```powershell
python -B tools/bench/r16_freeze.py --verify-run "$out"
```

比较器检查目录中的两包、构造器报告的安装包、11 份独立输出及结构化语义差异。它不能从缺少包摘要的单份旧日志推断运行时安装身份。未留逐批来源记录、方法新增、摘要不同或输出缺失均应独立核实。跨构建历史结果不得作为新一轮同包验收。

### trace2 同包复测

隔离主包 SHA-256 前 12 位为 `fcb7957b4040`，测试包为 `34a8e063ece3`。原始目录的两份 APK 均与[设备清单](../trace2/manifest.json)匹配。11 批共 115 项成功、349 条结构化状态。113 个原有方法均保留，比较所有原有输出的语义字段。动作及针脚目录中仅 `SET_VARIABLE` 实现源码的 SHA-256 前八位由 `be2d63d2` 变为 `80b82457`，构造器及动作注册结构一致。使用 `--current` 会逐文件另报当前工作树差异和生成表摘要是否相符。

新版比较须显式指定 `--frame-trace`。仅接受以下增加项。默认模式仍严格要求冻结批次的数量和字段。

- `TaskFramesDeviceTest#frameCopyContract` 仅有设备断言，`frameCopyReuse` 明确要求四段各 100 次，关、开、开、关的实际复制数为 0、100、100、0。原 `framePlanReuse` 只允许附带 `compact=false` 和 `copies=0`。保留原有命中、编译、JNI 调用、字节与缓存等字段的比较。
- `causal` 只在根分支的 `evidence.runtime` 追加生产事件。根据已知输入推导各支进入、求值、写入、退出及父序号，核实后再比较原记录。子分支新增同名字段、意外方法及其他字段漂移均拒绝。

```powershell
python -B tools/bench/r16_freeze.py --verify-run build/v40/trace2 --frame-trace
python -B tools/bench/r16_freeze.py --verify-archive docs/reports/performance/R16/trace2 --frame-trace
```

原始目录用 `engine.log`，压缩归档用 `regression.log.gz`，其余批次同名。归档模式根据设备清单和构造器报告中的两包摘要复核，输出每份原始日志的 SHA-256。此模式不读取 APK 文件，不能补足候选版本的安装证明。

## 尚未覆盖的场景

冻结点的未决项按原因去重到动作名，同一动作可出现多次。当前新增的脚本委托范围会使部分计数增加。逐项名单分别见索引的 `registry.open` 和当前清单的 `review.open`。

| 尚需实测 | 冻结点动作数 | 对应阶段 |
|---|---:|---|
| 连线、分支或动态输入的实际求值次数 | 221 | R17～R22 分族核验 |
| 具体授权与系统配置 | 91 | R20、R22 受控设备场景 |
| 事件和回调实际投递 | 75 | R18、R20、R22 |
| 外部请求在途时停止与释放 | 70 | R18、R20、R22 |
| 设备、传感器、输入及屏幕差异 | 49 | R20、R22，仅使用指定 K70 |
| 并行、等待和取消的交错 | 12 | R18 |
| 变量作用域、子图与多引用关系 | 6 | R18、R19 |
| 模型、识别服务及内部线程 | 6 | R20 |
| 脚本与命令内容决定的行为 | 2 | R22 |

真实系统设置、用户导入的 OCR 模型、任意应用输入、系统悬浮窗与受控测试面板、进程突然终止及全部旧版本任务仍需分开取证。R17～R22 各族按正常、异常、停止、日志与释放建立实测记录。空的待核查项不能作为通过凭据。

## 正式比较前的版本与预算

`comparison` 记录冻结计划、R0、R15 及矩阵脚本的 SHA-256，直接提取 22 项基础目标、6 类预算、9 项负载和对应时长。此处冻结规则，候选版本须等 R23 另行冻结。交付包兼容性独立验证。

1. 冻结提交和未提交差异、主包和测试包 SHA-256、原生库及符号、ABI、签名、构建参数、开关、输入版本、任务文件与样本哈希。固定 Redmi K70、系统、刷新率、频率、亮度、供电和热等级。温度中位数差大于 3 ℃、缺轮、工作量或版本不符单列重测。
2. [R15 对照](../../../../../tools/bench/R15.md)执行 ABCDE 和 EDCBA。A、B 仅作历史累计参考，C、D、E 同一候选切换画布和引擎。旧 V3.1 与新 V4.0 同负载另列。每组预热一轮，正式至少 10 轮，千卡链、分段与动态输入至少 30 轮，启动和切换各 100 次。T11 每种模式至少两轮独立进程，每轮至少 30 个正式样本，探针诊断另列。
3. 按最近秩报告 P50、P95、P99、样本数、失败数和原始记录。分开报告 Java、混合、原生及回退，核实结果、步骤、事件顺序、外部操作数、日志排空、JNI 调用和字节、分配、GC、Java 堆、Native、PSS 及退出释放。等待与计算分列，嵌套时间不相加。非目标指标反复退化超过 5% 需定位。
4. [R0 预算](../../../../../tools/bench/R0.md)与[量化目标](../../../../核心性能架构升级开发方案.md#targets)同时检查。包括千卡补齐 P95 ≤ R0 的 60%，热启动 P95 ≤ R0 的 50%，进程冷启动 P95 增幅 ≤ 5%，同条件 APK 增量 ≤ 4 MiB，千卡增量 PSS 降幅 ≥ 30%，120 Hz 各档平移 P95 ≤ 12 ms。T11 正常写入丢失 0，实时可见 P95 ≤ 100 ms。
5. R23 同一候选先完成屏幕定向、OCR 和 120 秒综合预检，再串行跑九项共 1,440 分钟有效负载。旧包、短测、重试、环境准备及中断时间不计入。功耗按 R0 独立计量，保留未通过与无法测量的原始记录。
