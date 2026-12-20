# R16.7 详细日志故障矩阵

## 交付约定

- 默认与快速路径在调用线程提交已冻结的 JSON。正文成功后才发布根计数，拒写或异常只按原编号和同一载荷重试一次。重试不回调业务动作、序列化或观察者。
- 快速路径每个根任务最多排队 64 条、256 KiB（按 UTF-16 码元计）。达到任一上限时提交线程同步排空，单条超限时直接提交。相同对象的待写终态沿用起始编号。正常返回后无待写记录。
- 日志追加、执行结束和清空的变化通知独立于 `DetailTrace.active`。单个观察者抛异常时仍通知其余观察者。清空主动撤销旧批次，旧对象不能结束复用相同编号的新节点。已结束的父卡仍能通过异步分支追踪，沿用 [R14 用例](../../R14/detail/README.md)。
- `detailStats()[6]` 为累计失败尝试数，`[7]` 为重试耗尽次数。即使后续终态补写成功，耗尽次数也不回退。仅重复的错误摘要按累计次数的二次幂分段限频。
- `LogSave.lastWriteFailure()` 在该任务的存储实例内保留最近一次耗尽的序号、清空代次、生成的节点编号、根计数参数、失败阶段（正文或计数）和类型（拒绝或异常）。无正文、针脚内容或异常消息。证据跨清空保留，进程退出后失效。
- 重试耗尽后，当前代次保留失败根编号。仍在运行的节点可在收尾时重新写终态，根计数不会回退。持续拒写或没有终态可补写时，相应记录可能不可读，后续成功记录保留原编号。故障次数非零不能算作无损通过。

## 本地验证

在独立工作区执行以下离线构建。当前分支 71 个测试类共 439 项 JVM 单测通过，跳过、失败和错误均为 0，其中 `DetailWritesTest` 8 项。Release 主包及 AndroidTest 打包通过，两个 APK 的 ZIP 校验通过，测试类仅位于隔离测试 APK。主区集成后以重跑结果为准。

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:Path = "$HOME\.cargo\bin;$env:Path"
$env:CARGO_NET_OFFLINE = 'true'
.\gradlew.bat --offline --max-workers=2 -PrustCore=true -Pr0Benchmark=true :app:testReleaseUnitTest :app:assembleRelease :app:assembleReleaseAndroidTest
```

| 故障或交错 | JVM 验证 | K70 隔离包用例 |
|---|---|---|
| 满队列、超大正文 | 验证同步背压、顺序、峰值、原载荷重试及无丢失 | `pressureAndOversizeRoundTrip` |
| 正文拒写、另一根先成功、旧根迟到收尾 | 验证正文异常、编号保留、脱敏及其余记录交付 | `recoverFailedRootWithoutOverwritingNext` |
| 正文成功、发布计数失败 | 验证超限更新跨排空补发计数 | `recoverCountAndResetGeneration` |
| 慢写期间清空、编号复用 | 验证互斥、旧批次撤销与新值保留 | `clearWhileWritingAndRejectLateFinish` |
| 冻结期间清空、迟到追加 | 验证队列代次清空 | `clearDuringFreezeSuppressesStaleNotification` |
| 冻结期间清空、迟到异常 | 需用真实对象及监听器验证 | `clearDuringFailedFinishKeepsReplacement` |
| 存储打开失败、恢复后仅交付新事件 | 需用真实对象及监听器验证 | `unavailableStorageDoesNotBreakCleanup` |

## K70 短测

[K70 隔离包](../detail1/manifest.json)已执行[七项测试](../detail1/failures.log.gz)，7/7 通过，无跳过。在 MMKV 调用边界注入失败，正常写入与读回使用真实存储，不填满设备磁盘。单独核查原有等待、暂停与跨进程用例。此矩阵只覆盖日志交付与故障边界，完整引擎事件差分和断点验收仍需独立证据。

```powershell
adb -s dae279cb shell am instrument -w -r -e suite detailFailure -e class top.bogey.touch_tool.bean.save.log.DetailFailureDeviceTest top.bogey.touch_tool.r0.test/androidx.test.runner.AndroidJUnitRunner
```
