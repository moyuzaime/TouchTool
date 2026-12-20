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
