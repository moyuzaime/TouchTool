# R16.0 动作注册与执行入口

[逐动作 JSONL](contracts.jsonl) 与[原始设备记录](contracts.log.gz)通过同一套脚本复核。首行记录设备、实际安装的两包 SHA-256、日志摘要和动作及针脚源码摘要。后续按枚举逐行排列，跨版本匹配只使用动作名。路径和条件见 [R16](actions.md)，保留 [R14 原始分类](../R14/actions.md)。

## 覆盖范围

- 242 个注册动作及 1 个内部起点。238 个动作进入 28 组，五个点击动作各出现在两个组。执行任务和三个变量动作各有自己的选择入口，内部起点只绑定父分支。
- 1,412 个顶层针脚，14 个添加入口内有 16 个模板成员。19 个动作提供动态组，30 个动作提供类型联动。两者可重叠。
- 注册动作经真实构造器创建，再调用 `Action.copy()` 走 JSON 构造器，核对类、类型、顶层 ID、UID、所属动作、顺序、方向、动态标记、值类型和子类型。变量用局部 `PinDouble`，分支入口用临时执行出口。内部起点不走独立存档。集合的添加模板允许重建，模板内部 ID 不作持久身份。
- 未执行真实业务或读取用户任务。运行期短路次数、实际线程切换、设备授权、外部副作用和历史任务回放需独立取证。所有新增路径保持关闭。

## 读取清单

| 字段 | 含义 |
|---|---|
| `implementation`、`card`、`groups` | 实现类、注册视图和分组。内部起点无卡片 |
| `execute`、`calculate`、`resetReturnValue` | Java 反射得到的方法声明类，包括父类空实现 |
| `pins` | 数组下标即默认位置。字段名仅作源码定位，局部或辅助对象的针脚可无字段名。隐藏与可删除分别记录，`link` 仅表示无上下文的 `linkAble()` |
| `add`、`dynamic`、`types`、`keys`、`values` | 添加模板、真实动态组和类型联动下标。动态组可包含不可删除的首针脚 |
| `audit.outputs` | 可写数据出口下标。列表和字典经 Java 返回引用，输入原位变更需单独核对 |
| `audit.inputAndExitSites`、`evaluation` | 按方法列出源码行号及读取、分发顺序。区分本地值、求值、动态组及执行出口。包含找图辅助类和入口检查方法 |
| `threads`、`directPermissionsAndServices`、`pauseAndStopCalls`、`effects` | 任务执行宿主、可定位的直接引用和副作用复核范围。空表表示无匹配。不能据此推断无需权限、随时可停或安全重试 |
| `path`、`scope` | 允许尝试的路径及条件。首行给出启动前回退和暂停约定，内部起点跟随父任务。清单不参与运行时注册 |

## 执行语义核实范围

- **入口和顺序**　每个注册类和内部起点均用反射结果核对源码。`entrySites` 按继承链给出方法所在类与行号。`inputAndExitSites` 记录方法内部的源码顺序，跨方法先看 `evaluation`。`getPinValue` 可递归计算上游动作，直接读取 `getValue` 不触发该递归。动态组、短路、重试、时间和随机输入需按具体图分析。`SHOW_TEXT` 只有展示用途。
- **输出和别名**　`outputs` 按当前模板列出数据出口。`Action.returnValue` 对列表和字典传递引用，其余走值对象 `copy`。`effects` 为主行为，包含读写与控制流。原位写入传入集合会影响其他引用。新建容器仍可能共享成员。见[回放结果](replay.md)。
- **权限与线程**　`routes` 关联首行 `review.profiles`。每条列出访问条件、依据、关联声明、线程边界和待验证因素。`evidence` 的位置从 1 起计。`review.helpers` 给出以主包 Java 目录为根的源码路径与换行归一后的摘要。`review.manifestSha256` 对应主清单。`uses-permission` 是应用声明，`service` 是组件绑定条件。检查到关联声明不代表每个分支都需要申请，也不证明设备已授权。任务池只适用于服务提交的任务，直接调用沿当前线程。触发器的事件投递与动作执行分别核对。
- **停止和回退**　`stop` 说明卡内可能到达的检查点，`pauseAndStopCalls` 列出直接调用。暂停、终止当前调用帧、根任务停止和外部业务取消分别判定。`dispatch` 表示 Java 业务经过请求登记和回执消费。`path` 与 `scope` 沿用 R14 允许尝试的执行路径，实际选择取决于整图和能力开关。
- **尚需运行证据**　每行 `open` 与首行 `review.open` 双向对应。分别列出权限、回调投递、在途停止、对象作用域、并发交错、真机差异、识别后端、动态代码和连线求值。关联路径通过人工核对和源码片段复查取得，可能包括某个条件分支或事件生产者。没有穷举反射、第三方实现、任意脚本或所有连线组合。空表也不能证明没有额外权限或副作用。

`action_semantics.py` 为每个枚举登记一个主要行为，不重复声明针脚和注册类。遇到未分类或重复分类的枚举、辅助类冲突、源码依据缺失、权限声明缺失或反射入口漂移，生成或测试失败。主线程事件、普通线程池、分支任务池、设备服务等路径分别核对。`GET_OCR_TEXT` 以输入图片为源，`READ_SCREEN_TEXT` 可沿窗口树和截屏识别两条路径取值。`ATOMIC_ADD` 修改命名计数器，变量消息由变量赋值路径投递。

## 复查与更新

在项目根目录执行。历史快照配套当次源码，生产代码变动后另存构建和日志，重新导出并审查差异。保留原始日志字节，避免换行转换改变摘要。

```powershell
python -B tools/bench/engine_matrix.py --check
python -B tools/bench/action_contracts.py docs/reports/performance/R16/contracts.log.gz --out docs/reports/performance/R16/contracts.jsonl --check
python -B -m unittest discover -s tools/bench -p test_action_contracts.py
```

仅由设备调度方在 K70 空闲并已核对安装包后执行短测。以下命令使用已安装的隔离包，`$out` 指向本次独立输出目录，`$apk` 与 `$testApk` 指向两份 APK。仅创建临时动作，逐项通过 instrumentation 返回结果。

```powershell
adb -s dae279cb shell am instrument -w -r -e suite contracts -e class top.bogey.touch_tool.bean.action.ActionContractsDeviceTest top.bogey.touch_tool.r0.test/androidx.test.runner.AndroidJUnitRunner > "$out/contracts.log"
python -B tools/bench/action_contracts.py "$out/contracts.log" --apk $apk --test-apk $testApk --out "$out/contracts.jsonl"
```
