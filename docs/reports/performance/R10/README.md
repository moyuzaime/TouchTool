# R10 运行数据契约

## 验证环境

由主代理统一在 Redmi K70 的隔离包 `.r0` 上运行。Release 构建开启 Rust，并使用同一工作区的 AndroidTest。触发参数为 `-e suite engine -e package top.bogey.touch_tool.runtime.engine`。此组功能测试不用于推算性能。

| 产物 | SHA-256 |
|---|---|
| 46bffca1 应用 | `F3E9EAEE5B83AFB58D6F3A4161327D949200C66AFEE8B154455ECF628477295A` |
| 46bffca1 测试 | `7BF97399F3435231EAD8C78D319E3DC236347161BEB9D42937A224A7C53CE8E9` |

[首次真机记录](before-correction.txt) 中两个断言失败。APP 注册项使用 NORMAL，无参对象实际为 SINGLE_APP_WITH_ACTIVITY。多出口夹具更改目标 ID 前还存在模板中的旧边，导致失效链接共两条。修正类型预期并在测试改名之前解除旧边。[复测记录](engine-46bffca1.txt) 共 18 项通过，其中 7 项直接核对快照。

## 数据边界

| 项目 | 已验证事实 |
|---|---|
| 注册表 | 遍历 42 个组合。无参构造不可用的 PinAdd 和 PinMultiSelect 使用对应参数构建。仅精确匹配的标量参与数值指令。 |
| 字符与浮点 | Java 写入 UTF-16 码元，保留中文、补充字符和孤立代理项。负零和 NaN 载荷按位核对。Rust 覆盖空字符串、跨代理项边界截取、越界和共享不可变文本。 |
| 标识 | Java 与 Rust 分别在 10,000 张动作上核对 ID 索引。失效边不绑定到默认下标。重复 UID 和动态顺序单独测试。 |
| 资源 | 同一资源在一个持有者内保留别名。连续创建和关闭 100 次，关闭后拒绝取回。资源只解除本实例引用，图片及节点由 Java 原持有者管理。 |
| 集合与作用域 | Rust 单测覆盖别名、独立上下文、父子同名变量及无效输入。当前用户任务中集合、带额外屏幕信息的几何值、全局变量及持久化仍走完整 Java 业务。 |

[二进制契约](../../../../rust/touch-data/README.md) 列出每一项字段和回退范围。Rust 本地复核命令为 `cargo test -p touch-data --locked --offline`，静态检查用 `cargo clippy -p touch-data --locked --offline --all-targets -- -D warnings`。

## 作用域与隔离联测

候选 `46fd3a05` 使用 [Redmi K70 和构建摘要](../R12/device.json)，Android 17，`-Pr0Benchmark=true -PrustCore=true`。同一轮 [engine 原始记录](46fd3a05-group.log.gz) 中 31 个常规方法实际通过，另 7 个按 suite 隔离的性能用例返回 -4，未计入常规通过数。[控制帧原始记录](../R14/46fd3a05-frames.log.gz) 另有 6 个方法通过。复测参数与阶段约束见[执行对照](../../../../rust/engine.md)。

- `globalWriteAndShadowing` 在测试包创建独立 MMKV 全局变量。10 改为 17 后同时核对内存和独立解码。父级同名值为 23，子级为 42，运行副本写成 51 后父级与全局值不变。收尾删除测试临时变量。
- `collectionAliases` 在两个独立工作副本中分别读取列表和字典，检查同实例别名、原位写入和下一次启动时的空集合。全局与集合场景都保留 Java 业务。
- `isolatedMidBatchPauseEditAndStop` 在首个计算实例暂停时让另一个实例复用计划，修改存档上限后第三个实例取得新版本。旧实例恢复到第 11 步时停止，写回的局部和为 18，未交付批次未污染存档，清表后句柄归还。
- `nestedReturn` 另经 Rust 调用帧核对父级写回与嵌套调用。原生数值存储的别名测试与上述实际执行路径分别记录。

## 原生资源与离线证据

候选 `46fd3a05` 的 [nativeMemory](../R12/summary.json) 独立构造一万张延时卡，清空缓存后连续重编并运行 5 轮。Native 已分配堆每 5 ms 轮询，Rust 分配器以进程累计计量。结束后清表并复核，不将两个堆指标相加。

| 字节 | 开始 | 采样峰值 | 保留计划时 | 清表后 |
|---|---:|---:|---:|---:|
| 总 Native 堆 | 39,687,424 | 64,035,328 | 23,331,472 | 23,163,472 |
| Rust 分配器请求量 | 128 | 18,595,865 | 160,216 | 152 |

Rust 清表后净增 24 字节，总 Native 堆较起点减少，存活句柄为 0，均满足退出后保留增量不超过 8 MiB 的预算。该预算针对保留量，不适用于编译临时峰值。本组 PSS 采样最大值 607,512 KiB，Java 已用堆最大值 428,298,368 字节，占设备堆上限约 79.8%。未获得单独的同负载 C++ 分配器峰值。不能把多轮保留量合格当作所有场景无泄漏的证明。

`bde4b03f` 的[离线构建与测试记录](host.txt)归档了 Rust 1.91.1、工作区测试 26 项以及全目标 Clippy。仅将编译输出的本机目录前缀改为相对路径。命令在 rust 目录执行。

```powershell
cargo test --workspace --locked --offline
cargo clippy --workspace --all-targets --locked --offline -- -D warnings
```

| 验收内容 | 证据与限制 |
|---|---|
| 类型和默认值 | 真机 `registeredPins` 遍历 42 个注册组合核对 Type、SubType 和分派。非标量留给原 Java 实现，未逐一编辑所有 UI 控件。 |
| 边界和 UTF-16 | `copy_bits_and_utf16` 包含 i32 最小值、i64 最大值、无穷、NaN 位模式、空值、中文、补充字符、代理项切片、空区间与越界。Java `rawValues` 按字节断言原始负零、NaN 载荷与孤立代理项。 |
| 作用域与别名 | `scope_bounds_and_bad_payloads` 检查父子遮蔽、同级访问父级、任务越界和截断载荷。`collection_aliases_do_not_escape_runs` 核对运行内共享和运行间隔离。真机验证见上表。 |
| 索引与无效 ID | `ten_thousand_actions` 逐条检查动作、针脚正反索引和双向连线，未知 ID 返回空结果。Java 侧 `largeTaskAndVersions` 核对同规模映射。 |
| 复制和回收 | 基础值在 Rust 端按槽复制，文本按 Arc 共享。Java `resourceOwner` 以集合对象作为外部资源验证别名、关闭幂等和关闭后拒绝访问。真实图片、节点的长时回收和异步外部资源另需专门证据。 |

**结论**　数据契约、数值列、索引、作用域及本次清表保留量在限定路径下通过。未验证的内存归属与复杂资源仍交原持有者管理，不作为默认迁移依据。

## 追加边界与作用域回归

[dc32d234 的设备原始记录](../R13/dc32d234/group.log.gz) 中 40 个常规方法通过，8 个按 suite 跳过。APK 摘要见[对应构建](../R13/dc32d234/device.json)。

- `primitiveDefaultsAndLimits` 逐位核对 76 个参数字节，覆盖布尔、32 位和 64 位整数上下限、单精度负零和 NaN 载荷、双精度正负无穷、反向极值范围及 null 与空字符串。
- `imageAndNodeLifetime` 使用 8×8 位图和未绑定系统控件的 PinNode。连续 100 次登记、取回与关闭，逐次验证关闭后不能再次读取，原位图没有被提前回收。未抓取真实用户窗口节点。
- `repeatedLocalAndGlobalReads` 在 Java 和开启 Rust 的两种配置下，分别执行 10,000 次局部与全局写入、读回和镜像写入。每次读取都与当轮序号相符，进度为 20,001。全局任务在首个业务动作前回退，内存值更新，不勾选保存时原持久值保持 -1。对照另有显式保存与独立解码检查。
