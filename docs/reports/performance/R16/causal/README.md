# R16.7 固定图逐分支事件对照

K70 隔离包短测 3/3 通过，无跳过。离线复核 [12 行原始样本](causal.log.gz) 中的 172 个分支内事件及配套证据，结果与固定图的独立推导逐项一致。主包和测试包的 SHA-256 均与 [构建和设备信息](manifest.json) 一致。

| 样本 | Java 与候选执行路径 | 核对结果 |
|---|---|---|
| 三轮累加 | JAVA、RUST_COMPUTE | 每次 7 步，验证 12 次实际求值和 6 次赋值。主线程按顺序收到 i=1、sum=4、i=2、sum=6、i=3、sum=9，未重复或遗漏 |
| 三步延时 | JAVA、RUST_VM | 第二步暂停时前一步日志可读，恢复后 3 步各执行一次。入口和三张卡共 4 个根节点，8 次通知，写入耗尽 0 次 |
| 观察者抛异常 | JAVA、RUST_VM | 故障观察者各抛 8 次，健康观察者各收到 8 次。进度、暂停、恢复、日志和等待次数与无故障样本一致 |
| 两支并行再汇合 | JAVA、RUST_FRAMES | 两支先各发一次等待请求，Java 按 1、2，候选按 2、1 退出。父卡在两支都退出后才走尾卡。父子关系、出口、等待参数与日志一致 |

每个事件按“分支内序号 / 当前步号 / 操作 / 样本槽号或参数”编码。分支按提交位置编号，动作按原图顺序映射，日志编号在新运行中可复用。只比较分支内顺序与分叉、汇合的因果关系。

观测均在测试 APK 内。计算用例从进度和求值入口读取本次工作副本，通过主线程消息分发前后变量事件对象的身份变化逐条记录通知，回放结束随即解除观测。调试用例使用实际暂停和恢复回调。分支由测试宿主提交，沿用生产挂载和收尾。等待请求在延时卡的宿主边界记录。外部业务异步回执、可编辑断点和其他卡片未由此样本证明。存储故障另见[详细日志故障矩阵](../detail/README.md)。

## 复核

```powershell
python -B tools/bench/causal_events.py docs/reports/performance/R16/causal/causal.log.gz
python -B -m unittest discover -s tools/bench -p test_causal_events.py
```

重采时由主代理在 K70 上安装配套隔离 APK，单独运行本组，保留未经筛选的完整输出。

```powershell
adb -s dae279cb shell am instrument -w -r -e suite causal -e class top.bogey.touch_tool.runtime.engine.EngineCausalDeviceTest top.bogey.touch_tool.r0.test/androidx.test.runner.AndroidJUnitRunner
```

## 可选运行事件采样

[构建与设备](../trace1/manifest.json) · [顺序对照](../trace1/causal.log.gz) · [异步收尾](../trace1/async.log.gz)

提交前在根任务调用 `enableExecutionTrace(limit)`。默认关闭。每次运行最多保存 65536 条元数据，分支共享上限。超过容量后增加丢失计数，验收要求计数为零。记录不保存变量值、业务正文、任务标题或动作对象。该采样独立于必须交付的详细日志和变量通知。

根代次与分支代次来自运行实例。节点采用分支代次加本分支递增号。分支提交前固定父节点，清空日志或重复执行同一卡不改变已有引用。ENTER 记录动作入口，EVALUATE 记录真实求值完成，WRITE 在变量写入后记录，EXIT 对应动作正常离开。任务线程收尾时仍在栈内的节点记 ABORT。业务 REQUEST 与 RETURN 对应登记和调度方收尾，包含请求序号。RETURN 包括失败、超时或取消，业务结果仍以分类计数为准。

隔离包运行 EngineCausalDeviceTest 三项，分别与关闭路径比较计算、调试、观察者异常和两个分支。每侧共 60 条运行事件（34、8、8、10），六次写入及通知逐条一致。两个子分支分别先完成一次，首节点均归属于主分支第三个事件。原有宿主观测另行保留。AsyncDispatchDeviceTest 六项验证每笔请求只登记和收尾一次。伪时钟会在回执之后跳变，等待差值不计入性能样本。
