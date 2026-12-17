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

尚需单列跨作用域写回、全局服务、原生峰值与常驻内存证据。功能用例通过不能代替内存预算验收。
