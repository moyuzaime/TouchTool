# R16 业务请求与分支验收

## 证据范围

K70（23113RKC6C，dae279cb）隔离 Release，开启 Rust 编译，按用例切换执行方式。每个目录的 manifest.json 记录两份 APK 的 SHA-256、设备与系统。以下均为开发短测。

| 构建 | 结果 | 诊断 |
|---|---|---|
| [async2](async2/async.log.gz) | 3/5 | 两个手工指定父运行的手动入口在预检处选择 JAVA_FALLBACK。保留这两条并核对回退理由，另用真实并行入口验证原生分支。 |
| [async3](async3/async.log.gz) | 5/6 | 并行卡要求两条完成，其中一条超时，父卡仍返回成功。异常收尾须先发布停止信号。 |
| [async4](async4/regression.log.gz) | 75/76 | 超时用例通过。父先停止时，部分分支未执行第一步就完成，未发布停止状态。 |
| [async5](async5/regression.log.gz) | 77/77 | 分支在通知父卡前核对根停止状态。包括真实并行卡、纯 Java、顺序 VM、控制帧和单实例混合图。 |
| [同包重复](async5/repeat.log.gz) | 15/15 | 异步请求和任务帧复测，另有[注册导出](async5/contracts.log.gz)。 |

## A2 单实例混合图

`MixedFrameDeviceTest.sameInstance` 使用同一任务模板，Java 和候选各启动一次。每次只创建一个根实例。循环两轮，依次读屏、条件选择、手势、写变量、等待 5 ms。两次共用的任务模板变量保持 0。每种执行方式均完成 11 步和 4 次异步交接，处理两次页码递增，结束后活动句柄 0。

| 执行方式 | 帧票据 | 依次发生的事件 |
|---|---|---|
| JAVA | 0、0、0、0 | 命中、点击、写入 1、等待、未命中、滑动、写入 2、等待 |
| RUST_FRAMES | 3、5、9、11 | 命中、点击、写入 1、等待、未命中、滑动、写入 2、等待 |

采集自有私有屏，ML Kit 识别测试文字，模板匹配计算目标中心并核对 (360, 440)。固定测试页输入通过 Android 定向触摸分发。宿主替换读屏与手势实现，识别结果在调度线程写回当前副本的条件输入。原生层推进控制帧，Java 执行宿主业务、局部变量赋值和等待。未验证用户导入 OCR 模型、任意坐标手势或通用数据连线。两次执行顺序固定，不能据此比较性能。

## A5 异步回执与收尾

`AsyncDispatchDeviceTest.nativeForkTimeoutIsNotSuccess` 保留真实并行卡、原生分支票据与汇合判定，用测试服务提交工作线程，移动窗口用计数替代。两分支各提交一次，互不消费对方回执。第一条正常写回一次，第二条受控时钟恰好到 15 秒，按结果未知处理，写回 0 次，超时及迟到资源各归还一次。父卡完成数要求为 2，结果为假。父任务和两个分支各收尾一次。独立的父先结束用例走 JAVA_FALLBACK，验证正常结束的父任务不会撤销有效异步工作。

## 调用与所有权

1. TaskRunnable 启动 EngineSession。手动入口带外部根且缺少原生分支票据时在启动前拒绝。真正的 InnerStartAction 携带父票据，过期时不允许转入 Java 重放。
2. Java、DelayContext 和 TaskFrames 走 BusinessAction.dispatch。同步动作沿用 perform。异步调用由 BusinessCall.Factory 或本次运行的受控宿主准备，准备阶段不得产生外部效果。登记在分支锁和根业务锁内完成，每个分支至多一项。根主动停止关闭登记并取消在途请求。调用业务和等待均在锁外。
3. 工作线程只投递带完整身份的回执。AdapterRequest 在同一同步边界核对代次、分支、帧、业务步、请求序号、动作与单调时限。暂停中的结果由调度线程保留。迟到、重复与错误身份只释放自身载荷。已提交但不能确认结果时不重试。
4. 调度线程取回结果，核对载荷类型和当前副本的合法出口。调用方对每份结果移交一次所有权。Value.close 归还本次资源，宿主保留的数据须另取租约或复制。截图及裁剪图由生产线程回收。引擎会话释放帧和计划租约。等待时间包含在业务总时长内，不能累加。

## 复测

安装同版隔离包与测试包后执行下列命令，检查每个用例状态和最后的成功尾标。业务测试会创建私有屏，要求设备空闲。原始记录含故障注入，不作为正式性能样本。

```powershell
adb -s dae279cb shell am instrument -w -r -e suite engine -e class top.bogey.touch_tool.runtime.engine.MixedFrameDeviceTest,top.bogey.touch_tool.runtime.engine.AsyncDispatchDeviceTest,top.bogey.touch_tool.runtime.engine.DispatchStopDeviceTest,top.bogey.touch_tool.runtime.adapter.TaskFramesDeviceTest top.bogey.touch_tool.r0.test/androidx.test.runner.AndroidJUnitRunner
```
