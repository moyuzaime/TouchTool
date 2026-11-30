# AutoJs6 → TouchTool 移植落地方案

> 依据:本会话《AutoJs6 → TouchTool 可移植性分析报告》(基于 AutoJs6 master 源码逐块分析 + TouchTool 源码盘点)。
> 默认判断标准:技术可行性。所有工作量按单人估算(人日);难度三档:低(≤2 人日)、中(2–5 人日)、高(>5 人日)。

## 〇、总体原则与约束

| 约束 | 内容 |
|---|---|
| 语言 | 纯 Java 21。AutoJs6 新代码为 Kotlin,移植一律按项目既有写法**重译为 Java**;不引入 Kotlin Gradle 插件。少数 Java 遗留类(`Sensors.java`、`EventEmitter.java`)可近乎照抄 |
| 架构 | 动作卡 + 针脚蓝图式。新能力落地为**独立动作卡 / 独立工具类**,不修改 `Action`/`TaskRunnable` 共享基类;工具类放 `utils/`,服务类放 `service/` |
| native | 保持现有 JNI OpenCV 路线(`app/src/main/cpp/native-lib.cpp`),**不引入 org.opencv Java 绑定 AAR**;所有 OpenCV 算法改动落在 C++ 侧 |
| SDK | minSdk 24 不变;新平台 API 按 `Build.VERSION` 分级(如无障碍截图限频重试仅 API 30+) |
| 分组 | 新卡尽量归入现有 `ActionGroupType` 组,不新增分组;若必须新增,枚举声明顺序与 `R.array.action_group` 逐位同步 |
| 许可 | AutoJs6 为 MPL-2.0,与 GPL-3.0 兼容。搬入的代码保留 MPL 文件级声明(文件头注明来源与修改);CHANGES.zh.md 记录来源条目 |
| 验证 | 手势/截图/无障碍节点行为无法靠构建验证,每项列真机验证点,交付时标注待验证项 |

### TouchTool 关键落点锚点(实施步骤引用)

| 能力域 | 主要落点文件 |
|---|---|
| 网络 | `utils/HttpUtil.java`、`bean/action/network/HttpRequestAction.java`、`service/HttpServerService.java` |
| 截图 | `service/MainAccessibilityService.java`(tryGetScreenShot、runGesture、reconnectSelf)、`service/capture/CaptureService.java` |
| shell | `service/super_user/shell/CommandShellSession.java`、`service/super_user/{SuperUser,ISuperUser}.java` |
| 找图/找色 | `app/src/main/cpp/native-lib.cpp`、`utils/DisplayUtil.java`、`bean/action/image/{FindImageAction,FindImagesAction,FindColorsAction}.java` |
| OCR/模型 | `bean/save/model/{OcrModel,OcrModelConfig}.java`、`bean/save/model/ModelSaver.java` |
| 节点 | `bean/other/NodeInfo.java`、`bean/action/node/{FindNodeAction,NodeTouchAction}.java`、`service/MainAccessibilityService.java` |
| 动作注册 | `bean/action/{ActionType,ActionInfo,ActionMap}.java`、`res/values/string_array.xml`、`res/menu/*` |
| 存储 | `bean/save/setting/SettingSave`、MMKV |

---

## 一、优先级总表

评分 = 用户价值 × 实施成本 × 风险(以技术可行性为主)。P0 立即做,P1 近期,P2 中期,P3 远期/观望。

| 优先级 | 条目 | 一句话理由 |
|---|---|---|
| **P0** | A6 截图限频重试 | 1 人日修掉连续截图拿旧图的通病,OCR/取色/找图全受益 |
| **P0** | A4+A5 找图补丁(纯色退化/NaN 清洗/透明掩码/多尺度) | 几十行消灭假匹配与高频找图失败,native 一轮改完 |
| **P0** | B1a shell 超时+杀树 | 消除「命令挂起卡死任务线程、su 残留进程」最大可靠性隐患 |
| **P0** | A1 HTTP 文件上传/下载、A2 zip | 依赖已具备,补齐网络/文件高频刚需 |
| **P1** | B6 EventEmitter → B2 WebSocket → B3 传感器 | 总线是连接类能力共同前置,成组落地 |
| **P1** | B1b shell 流式输出 | 总线就绪后补,长期命令实时反馈 |
| **P1** | A3 通用加解密、A9 MLKit 条码、C4 OCR 参数面 | 低成本补能力面 |
| **P1** | B4+A7+B8+B5+B7 节点选择器与等待组 | 表达力差距最大,共享 UiNode 抽象一次落地 |
| **P1** | B10+B11 金字塔匹配与多点找色 | 与 A4/A5 同属 native 第二批,真机回归合并做 |
| **P1** | B9 服务自愈控制器 | 三通道能力已有,只缺统一策略编排 |
| **P2** | B15+C1 契约模块与守卫测试 | 治反射/枚举错位长期隐患,工程回报高 |
| **P2** | B13+C3 MCP 端点与限额加固 | 让任务图成为外部 AI 可调用工具集 |
| **P2** | B14 动态快捷方式、B12 Tasker 插件 | 低成本扩生态入口 |
| **P2** | A11 文档流水线、A12 slim jar、C9 事件稀释、C10 输入校验 | 顺手基建与小补丁 |
| **P3** | C2 Rhino 脚本卡、C6 执行注册表、C7 定时调度、C5 STT、C8 加密任务包 | 价值大但成本/风险高,立项后单独排期 |
| **不做** | C12 特征匹配、C13 sendevent、OpenCV 插件化、Paddle Lite、YOLO NCNN、STT 插件架构 | 成本/风险不成比例,或引擎不在仓库 |

---

## 二、A 类:可直接移植(12 项)

### A1 HTTP 文件上传/下载(低 / 2–3 人日)

- **移植内容**:OkHttp multipart 上传(文件名/自定义 MIME/二进制)+ 响应体落盘与字节输出。AutoJs6 的 `RequestBuilderHelper.kt` 只依赖 okhttp `MultipartBody`/`asRequestBody`/`MimeTypeMap`,把 PFile 换成 `java.io.File` 即可;下载侧 `ResponseWrapper.kt` 的 `saveToFile` 逻辑照搬。
- **来源**:`app/src/main/java/org/autojs/autojs/runtime/api/modules/http/RequestBuilderHelper.kt`、`ResponseWrapper.kt`
- **依赖条件**:okhttp(已具备)、Android MimeTypeMap(平台 API)
- **实施步骤**:
  1. `utils/HttpUtil.java` 增加 `request(..., Map<String,FilePart> files)` 与 `downloadToFile(...)` 重载;
  2. `HttpRequestAction` 增加「文件针脚」(`PinMap`,key=字段名,value=路径 `PinString`)与「保存到文件」输出针脚,沿用现有 await/resume 后台线程模式;
  3. `ActionCheckResult` 校验文件存在;响应体 >1MB 走文件流。
- **验证点**:真机上传图片到测试接口、下载大文件落盘完整。

### A2 zip 压缩/解压(低 / 2–3 人日)

- **移植内容**:文件/目录/多文件打包、解压、密码、AES、压缩级别。`ZipNativeObject.kt` 的 494 行多为 Rhino 参数校验,核心是 zip4j 的 `ZipFile/ZipParameters` 直调。
- **来源**:`app/src/main/java/org/autojs/autojs/runtime/api/modules/zip/Zip.kt`、`ZipNativeObject.kt`
- **依赖条件**:新增 `net.lingala.zip4j:zip4j:2.11.5`(纯 Java,~2MB,无 Android 兼容问题)
- **实施步骤**:
  1. `libs.versions.toml` 加 zip4j,`app/build.gradle.kts` 加依赖;
  2. 新建 `utils/ZipUtil.java`(压缩/解压/密码/级别参数);
  3. 新卡 `ZipArchiveAction`(源针脚 `PinString` 路径、目标针脚、密码/级别可选针脚、结果输出),进 `ActionType`/`ActionInfo`,归文件组;解压并入同卡「模式」单选针脚或独立 `UnzipAction`。
- **验证点**:压缩含中文名/子目录的文件夹,解压后目录结构与内容一致;密码解压。

### A3 通用加解密(低 / 2 人日)

- **移植内容**:摘要(MD5/SHA-1/256/512)+ AES/3DES/RSA 加解密(任意 Cipher transformation、支持 IV)+ hex/base64 输入输出,纯 javax.crypto。
- **来源**:`app/src/main/java/org/autojs/autojs/core/crypto/Crypto.kt`
- **依赖条件**:JDK 自带 + `android.util.Base64`
- **实施步骤**:
  1. 新建 `utils/CryptoUtil.java`(digest/encrypt/decrypt,入参 String+密钥+算法模式);
  2. 增强现有 `StringEncryptAction`:算法/模式/密钥/IV 针脚化(现为固定算法),或新建 `CryptoAction`;
  3. 密钥不落任务代码明文处已由现有任务代码机制保证,不额外处理。
- **验证点**:AES-GCM 与 openssl 互解;错误密钥给出明确失败而非崩溃。

### A4 找图健壮性补丁(低 / 1.5–2 人日,与 A5 合并实施)

- **移植内容**:纯色模板自动退化 TM_SQDIFF(常量模板归一化相关系数无定义)、`patchNaNs` + >1.001 截断、SQDIFF 分数映射为「1−归一化均方根差」统一相似度;4 通道模板 alpha 二值化(阈值 127)作 matchTemplate mask(OpenCV ≥4.5.2,现有 4.11 满足);灰度/彩色通道自动对齐。
- **来源**:`app/src/main/java/org/autojs/autojs/core/image/TemplateMatching.java`(isFlat/sanitizeScores/createTransparentMask/convertChannels/toSimilarity)
- **依赖条件**:OpenCV C++(已内置),无新增
- **实施步骤**(与 A5 同批):
  1. `native-lib.cpp` 的 `nativeMatchTemplate` 前加模板平坦度检测(`meanStdDev` 方差 <1 灰阶 → 切 TM_SQDIFF);
  2. 匹配结果矩阵 `patchNaNs` 并按方法统一相似度映射;
  3. bitmap 转 Mat 时保留 alpha 通道,模板 4 通道时生成 mask 传入 `matchTemplate`;
  4. 图/模板通道数不一致时按 AutoJs6 `convertChannels` 规则互转。
- **验证点**:纯色模板、透明 PNG 模板、灰度+彩色混合的真机匹配结果合理,不再出现 NaN/假高相似度。

### A5 多尺度模板搜索(低 / 1–2 人日,与 A4 合并)

- **移植内容**:`scales` 数组逐比例缩放模板(缩小 INTER_AREA、放大 INTER_LINEAR)各跑一次匹配,结果带 scale;升级现有 `scalePin` 语义:由「整体降采样 1/2/4 倍」改为「模板缩放比例」。
- **来源**:同 `TemplateMatching.java`(resizeTemplate/Options.scales/fastTemplateMatching)
- **依赖条件**:同上
- **实施步骤**:
  1. C++ 侧模板 resize 循环,`MatchResult` 增加 scale 字段;
  2. Java 侧 `DisplayUtil.matchTemplateResult` 暴露 scales 参数;`FindImageAction`/`FindImagesAction` 的 scalePin 改为多尺度选择(如 0.5/0.8/1.0/1.2/1.5 复选);
  3. 旧任务兼容:旧 scale 值映射为单一 scale。
- **验证点**:模板与目标尺寸不同(±20%)时命中且坐标按 scale 换算正确。

### A6 无障碍截图限频重试(低 / 0.5–1 人日)

- **移植内容**:`takeScreenshot` 遇 `ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT` 按 50ms 间隔重试(默认 60 次/3 秒);hardware buffer 转 ARGB_8888 软件位图后 close(现有代码已有转换与 close,只补重试)。
- **来源**:`app/src/main/java/org/autojs/autojs/core/accessibility/A11yScreenshotter.kt`
- **依赖条件**:API 30+、canTakeScreenshot(已声明)
- **实施步骤**:
  1. `MainAccessibilityService.tryGetScreenShot()`(约 L1306)的 onFailure 分支:识别限频错误码 → 循环重试(50ms,预算 3s);
  2. 预算耗尽才回退缓存图/MediaProjection 通道;
  3. 重试计数写 AppLog,便于诊断。
- **验证点**:真机连续两张截图(间隔 <300ms)第二张为新画面。

### A7 按 viewId 查找快路径(低 / 1 人日,与 B4 合并落地)

- **移植内容**:选择器仅含精确 viewId 时,每个窗口根先 `findAccessibilityNodeInfosByViewId`,命中免全树遍历;`fastPathLedger` 记录「某包查找不可信」防反复误判。
- **来源**:`app/src/main/java/org/autojs/autojs/core/automator/search/FastPath.kt`、`core/accessibility/UiObjectLookup.kt`
- **依赖条件**:API 18+(minSdk 24 满足)
- **实施步骤**:作为 B4 组合选择器的内部优化一并实现;`FindNodeAction` 的「ID」模式优先走此路径。
- **验证点**:大列表界面按 id 查找耗时显著下降;命中结果与全树遍历一致。

### A8 颜色距离算法集(低 / 1–2 人日)

- **移植内容**:diff/rgb/rgb+/hs/h/equal/oklab 七种距离算法,统一「距离 ≤ 阈值(0–255)」语义;OkLab 用 256 项 LUT 逐像素无分配计算。
- **来源**:`app/src/main/java/org/autojs/autojs/core/image/ColorDetector.kt`、`theme/color/OkColor.kt`
- **依赖条件**:无(纯 Java)
- **实施步骤**:
  1. 新建 `utils/ColorDistanceUtil.java`(连同 OkColor 的 LUT);
  2. `ColorEqualAction` 增加「距离算法」单选针脚(默认 equal,保持旧行为),计算改走新工具类。
- **验证点**:各算法阈值边界值单测(JVM 可测);真机取色对比一致。

### A9 MLKit 条码识别(低 / 1–2 人日)

- **移植内容**:12+ 码制识别(EAN/UPC/DataMatrix/Aztec 等),补只有 ZXing QR 的缺口。直接引官方 MLKit bundled 版,不学 AutoJs6 的插件架构;码制枚举与结果结构参考其契约。
- **来源**:`plugin-api/mlkit-barcode-api/`(BarcodeFormats/BarcodeResult 定义)、`runtime/api/modules/barcode/`
- **依赖条件**:新增 `com.google.mlkit:barcode-scanning`(bundled ~2.6MB)
- **实施步骤**:
  1. 加依赖;新建 `utils/BarcodeUtil.java`(Bitmap→List<结果:文本/码制/矩形>);
  2. 新卡 `ParseBarcodeAction`(图像输入针脚复用 `PinImage`/截屏来源,输出文本与格式),归识别组;
  3. 识别线程走现有后台线程模式,避免阻塞任务线程。
- **验证点**:真机对 EAN/QR/DataMatrix 混合图识别全部命中。

### A10 greenrobot EventBus(低 / 1 人日)

- **移植内容**:跨组件事件总线(单库、无反射陷阱),渐进替换散点回调链;AutoJs6 用它做配置变更/无障碍状态/主题通知等 24 处事件。
- **来源**:AutoJs6 `libs/eventbus` 用法,如 `core/accessibility/AccessibilityService.kt`
- **依赖条件**:新增 `org.greenrobot:eventbus:3.3.1`
- **实施步骤**:
  1. 加依赖,新建 `utils/event/` 事件类与总线单例;
  2. 首个接入点选「无障碍服务连接/断开」通知,替换悬浮窗自愈里的手动回调(与 B9 协同);
  3. 后续新模块(B2/B3)优先用总线。
- **验证点**:服务重启后各订阅方收到事件,无泄漏(退订验证)。

### A11 文档生成校验流水线(低 / 1–2 人日)

- **移植内容**:Jinja2 模板 + lang JSON + SHA-256 基线 + `--check` 离线校验,把 CHANGES/README 变成「模板+数据+基线+CI」体系(纯离线 Python,零运行时依赖)。
- **来源**:`.python/generate_markdown.py`、`.python/check_translations.py`、`.changelog/translation_baseline.json`
- **依赖条件**:Python 3 + Jinja2(本机已有)
- **实施步骤**:
  1. 复制 `.python/` 脚本到项目 `tools/`,模板与数据改为 TouchTool 的 CHANGES/README 结构;
  2. 本地跑通 `--check`,加入构建前手动词或 CI;
  3. 基线提交后,改动翻译必须 `--record-sync` 人工审核。
- **验证点**:改坏 JSON/漏翻译时脚本报错。

### A12 vendored jar 裁剪模式(低 / 0.5 人日)

- **移植内容**:`compileOnly` 全量 jar + `runtimeOnly` 剔除 JVM-only 组件的 slim jar 派生任务,对任何 vendored jar 通用。
- **来源**:AutoJs6 `app/build.gradle.kts` L538–554(L690–693)
- **依赖条件**:Gradle
- **实施步骤**:在 `app/build.gradle.kts` 加通用 slimJar 任务模板,首个应用对象为后续引入的 zip4j/MLKit 之外的 vendored jar(如未来 Rhino);当前无 vendored jar 则不阻塞。
- **验证点**:产物 APK 体积对比。

---

## 三、B 类:需适配后移植(15 项)

### B1a shell 超时 + 进程树清理(中 / 2 人日,可先行)

- **移植内容**:`ProcessTree` 的「/proc 遍历 + SIGSTOP 冻结 → 收集 → SIGKILL 杀子孙」与 `ShellLauncher` 的「su -c 前置唯一 marker + root 杀树脚本」。
- **来源**:`app/src/main/java/org/autojs/autojs/runtime/api/shell/ProcessTree.kt`、`ShellLauncher.kt`、`RootShellProcess.kt`
- **依赖条件**:Linux /proc、`android.os.Process`,无第三方
- **实施步骤**:
  1. 新建 `utils/ProcessTreeUtil.java`(杀树;shizuku 通道经现有 ShizukuService 转发);
  2. `CommandShellSession.runCommand` 改为「独立线程执行 + 超时(默认 30s,可配)」,超时先 `destroy()` 再杀树;
  3. `SuperUser` 三实现统一退出码语义(已有 `CmdResult`,对齐即可)。
- **验证点**:真机执行 `logcat` 长命令后停止任务,无残留进程;挂起命令按超时返回失败。

### B1b shell 流式输出 + stderr 分离(中 / 2–3 人日,B6 之后)

- **移植内容**:`ShellProcess` 模型:output/errorOutput/exit 事件、单流单消费、1MB 背压队列、`waitFor(ms)`、写 stdin、env/cwd 选项。
- **来源**:`app/src/main/java/org/autojs/autojs/runtime/api/modules/shell/ShellProcess.kt`、`runtime/api/shell/ShellPipes.kt`
- **依赖条件**:B6 事件总线(替代 Rhino 事件桥)
- **实施步骤**:
  1. `CommandShellSession` 增加流式模式:stdout/stderr 分线程逐行读,经总线推 `ShellLineEvent`;
  2. `ExecuteShellAction` 增加「流式输出」开关针脚(默认关闭保旧行为);
  3. 1MB 截断沿用现有机制,流式下按行截断并标记。
- **验证点**:真机长命令(循环输出)任务日志实时滚动;stderr 单独可见。

### B2 WebSocket 动作(中 / 2–3 人日,B6 之后)

- **移植内容**:OkHttp WS 客户端封装:open/message/text/bytes/closing/closed/failure 事件、`rebuild(maxRebuildTimes)` 重连、`exitOnClose(timeout)`、按任务弱引用自动释放防连接泄漏。
- **来源**:`app/src/main/java/org/autojs/autojs/core/web/WebSocket.kt`
- **依赖条件**:okhttp(已具备)+ B6 事件总线
- **实施步骤**:
  1. 新建 `utils/WebSocketUtil.java`(连接池以任务 id 为键,任务结束清理);
  2. 新卡 `WebSocketAction`(连接/发送/接收/关闭四态针脚,或拆「连接」「发送」「接收」「关闭」四卡)——推荐四卡,契合蓝图同步卡模型:接收卡用 await/resume + 超时;
  3. 归网络组;`ActionCheckResult` 校验 URL 格式。
- **验证点**:真机连公共 echo 服务收发;断网重连次数达上限后走失败分支;任务停止后连接释放。

### B3 传感器动作卡(低–中 / 2 人日,B6 之后)

- **移植内容**:13 种传感器 register/unregister/采样率四档/change 与 accuracy_change 事件/不支持传感器容错(`Sensors.java` 为 Java 遗留类,几乎照抄)。
- **来源**:`app/src/main/java/org/autojs/autojs/runtime/api/Sensors.java`、`SensorEventEmitter.java`
- **依赖条件**:平台 `android.hardware.SensorManager`(MonitorService 已用,无新权限)
- **实施步骤**:
  1. 新建 `service/SensorListenerService.java`(或并入 MonitorService):按任务 id 管理监听,事件经 B6 总线分发;
  2. 新卡 `SensorTriggerAction`(传感器类型单选、采样率、触发阈值/条件、输出值针脚)——**监听型卡**:注册后挂起 await,事件满足条件才 executeNext,任务结束注销(与 AsyncAction 的取消语义对齐);
  3. 归系统组。
- **验证点**:真机摇一摇/翻转/光照变化触发;任务停止后无监听残留。

### B4 组合条件式节点选择器(中 / 3–5 人日,与 A7/B5/B7/B8 同里程碑)

- **移植内容**:Filter 链 AND 组合(正则 text/desc/id、bounds 数学、布尔属性、depth/index/childCount、prefer 排序)+ DFS/BFS 搜索。filter/search 层 Android-free,直接转写;绑定层由 `UiNode` 换成 TouchTool 的 `NodeInfo`。
- **来源**:`app/src/main/java/org/autojs/autojs/core/automator/filter/*.kt`(15 文件)、`search/DFS.kt`、`search/BFS.kt`、`core/automator/UiNode.kt`
- **依赖条件**:无;与 A7 快路径共用入口
- **实施步骤**:
  1. 新建 `utils/tree/filter/` 包:Filter 接口 + 各条件实现(面向 `NodeInfo`);
  2. 新建 `utils/tree/NodeSearchUtil.java`(DFS/BFS + 快路径 + 命中 refresh,即 B8);
  3. `FindNodeAction` 增加「组合条件」模式:条件列表针脚(`PinList<PinMap>`,每组=类型+参数+值),与现有单条件模式并存;
  4. NodePicker 复用同一搜索工具,保证「选择器搜到」与「运行期找到」一致。
- **验证点**:正则文本 + 可点 + 区域组合在真实 App 命中;NodePicker 与运行期结果一致。

### B5 阻塞式事件/节点等待(中 / 2–3 人日,随 B4 组)

- **移植内容**:EventWaiter(有界信箱 + 谓词过滤,谓词不在事件线程跑)+ IdleWaiter(窗口内容稳定判空闲);可中断。
- **来源**:`app/src/main/java/org/autojs/autojs/core/automator/event/EventWaiter.kt`、`IdleWaiter.kt`
- **依赖条件**:无(Android-free)
- **实施步骤**:
  1. 新建 `utils/tree/EventWaiterUtil.java`(内部信箱 + 超时 + 中断);
  2. 新卡 `WaitNodeAction`(条件复用 B4 组合条件、超时、轮询间隔、出现/消失/稳定三模式),归逻辑组「阻塞式选择」旁;
  3. 复用 B4 搜索工具做轮询查找。
- **验证点**:真机等待弹窗出现后继续、超时走失败分支、停止任务立即中断等待。

### B6 通用事件总线 EventEmitter(低 / 1–2 人日,Phase 2 首项)

- **移植内容**:on/once/off/emit/sticky(后注册先收最近一次)/prependListener/maxListeners;把 Rhino `Callable` 换成 Java 函数式接口(`BiConsumer<String, Object[]>`),约 150 行。
- **来源**:`app/src/main/java/org/autojs/autojs/core/eventloop/EventEmitter.java`
- **依赖条件**:无
- **实施步骤**:
  1. 新建 `utils/event/EventEmitter.java`(纯 Java 重写,保留 sticky/once 身份语义);
  2. 单测覆盖 once 在递归 emit 中不误删、maxListeners 告警(纯 JVM 可测)。
- **验证点**:JVM 单测通过;B2/B3 接入后无重复触发。

### B7 容器滚动与滚动搜索(中 / 2–3 人日,随 B4 组)

- **移植内容**:ACTION_SCROLL_FORWARD/BACKWARD、scrollMax(连续到底)、区域内滑动手势(80%→20%)、子树指纹连续两次无变化判「到底」、滚动中查找。
- **来源**:`app/src/main/java/org/autojs/autojs/core/automator/toolkit/Scroller.kt`、`ScrollSearch.kt`、`automator/action/ScrollAction.kt`
- **依赖条件**:无障碍滚动动作依赖目标应用实现(需真机适配验证)
- **实施步骤**:
  1. 新建 `utils/tree/ScrollerUtil.java`(两种滚动方式 + 判底);
  2. 新卡 `ScrollContainerAction`(方向/次数/到底/间隔)+ `FindNodeAction` 组合模式加「先滚动查找」开关(复用 B4 条件);
  3. `MainAccessibilityService` 增加 ACTION_SCROLL_* 执行封装(走现有 performAction 通道)。
- **验证点**:真机列表滚动查找命中、滚到底正确停止;不支持滚动的控件走手势回退。

### B8 命中校验与节点刷新(中 / 1.5–2 人日,随 B4 组)

- **移植内容**:findOnce 返回前 refresh、失效重搜(HitVerifier);UiObject.refresh/isStale/waitForStable/waitUntilGone。
- **来源**:`app/src/main/java/org/autojs/autojs/core/automator/query/HitVerifier.kt`、`core/automator/UiObject.kt`
- **依赖条件**:无
- **实施步骤**:
  1. `NodeInfo` 增加 `refresh()`/`isStale()`(基于 AccessibilityNodeInfo.refresh 与窗口现场重取);
  2. 搜索工具命中后 refresh 校验,失效则重搜一次(可配);
  3. 一并治理「getChildCount 实时 vs getChild(i) 缓存错位」:子节点访问统一经物化索引。
- **验证点**:查找后、动作前节点被移除的场景走失败分支而非假成功。

### B9 无障碍服务自愈控制器(中 / 2–3 人日)

- **移植内容**:三级策略(root → WRITE_SECURE_SETTINGS → Shizuku)写 ENABLED_ACCESSIBILITY_SERVICES + 等待绑定 + forcible restart(先等 unbind 再拉起,避免「仍启用但未重绑」假重启)+ disableSelf 兜底。
- **来源**:`app/src/main/java/org/autojs/autojs/core/accessibility/control/A11yServiceController.kt`、`EnabledServicesStores.kt`、`ServiceStartStrategy.kt`
- **依赖条件**:root/secure settings/Shizuku(SuperUser 抽象已有)
- **实施步骤**:
  1. 新建 `service/A11yServiceController.java`:替换 `reconnectSelf()`(现写死 SelectToSpeakService 触发器)为策略化重启;
  2. 对齐 `SuperUser` 三通道选择逻辑;`MainAccessibilityService.onUnbind` 触发自愈(A10 总线通知);
  3. 保留用户手动关闭语义:设置页开关决定是否自愈。
- **验证点**:真机杀服务进程/系统回收后自动重连;关闭开关后不自动拉起。

### B10 金字塔模板匹配 ROI 精化(中 / 2–3 人日,与 B11 同批 native)

- **移植内容**:顶层全图粗搜 → 逐层在候选点周围 1.5× 模板窗口内精化 → 原分辨率坐标;自动选层(短边 ≥16px、上限 6 层,每层模板边 ≥2px);双阈值(金字塔层 weakThreshold 剪枝 + 原图 strictThreshold);跨尺度矩形相交 NMS、相似度降序、limit 截断。
- **来源**:`core/image/TemplateMatching.java`(matchAtScale/getROI/selectPyramidLevel/suppressOverlapping/excludePeak)
- **依赖条件**:OpenCV C++(已内置)
- **实施步骤**:
  1. `native-lib.cpp` 用现有「downsampleIfNeeded 反向」思路实现:先 2^N 缩图全图搜候选池,再逐层在 1.5× 窗口 `matchTemplate` 精化;
  2. 复用 `nativeMatchAllTemplate` 的 NMS,替换阈值过滤为「弱阈值剪枝 + 强阈值定案」;
  3. Java 侧增加 speed/精度档位映射到金字塔层数(保持现有 speed 针脚语义)。
- **验证点**:小模板高速档坐标精度提升至像素级;耗时对比旧整体降采样不劣化。

### B11 多点找色 findMultiColors(中 / 2–4 人日,与 B10 同批)

- **移植内容**:首色掩码候选 + `[dx,dy,color]` 偏移路径逐点精确校验(平均绝对差 ≤ 阈值);候选 ≥4096 时用按偏移平移的掩码向量化预筛(bitwise_and 超集),结果与朴素法一致。
- **来源**:`core/image/ColorFinder.java`(findPointsByColorsInternal/narrowCandidatesByPaths/checksPath/DifferenceDetector)
- **依赖条件**:OpenCV inRange/findNonZero(C++ 已具备)
- **实施步骤**:
  1. `native-lib.cpp` 增加 `nativeFindMultiColors`(首色候选 + 偏移校验 + 预筛);
  2. 新卡 `FindMultiColorsAction`(颜色+偏移点列表针脚、阈值、区域、全部/首个模式),图像组;选择器侧增加「颜色点阵编辑」(可先文本式 JSON 编辑,后接 ColorPicker 交互);
  3. `IsColorExistAction`/`TouchColorAction` 可复用同一查找。
- **验证点**:真机多色序列定位(游戏界面坐标点阵)命中且无偏移误报。

### B12 Tasker/Locale 插件入口(中 / 3–5 人日)

- **移植内容**:vendor Locale 插件 SDK + `AbstractPluginSettingReceiver` 子类(触发 TouchTool 任务)+ 插件配置页(选任务/传参)+ Tasker JSON 校验。
- **来源**:`external/tasker/FireSettingReceiver.java`、`external/tasker/TaskerScriptEditActivity.java`、`libs/android-plugin-client-sdk-for-locale-9_0_0`
- **依赖条件**:vendored `android-plugin-client-sdk-for-locale`(仓库内可直接拷贝,注意其许可)
- **实施步骤**:
  1. 拷贝 SDK 到 `libs/`(照 A12 slim 模式,或原样依赖);
  2. 新建 `TaskerPluginReceiver`(接收 Tasker 触发,按 taskId 走现有任务启动入口)+ `TaskerPluginEditActivity`(任务选择列表,复用任务选择器);
  3. AndroidManifest 声明插件 intent-filter;与现有广播触发动作并存。
- **验证点**:真机 Tasker 插件列表可见、配置任务后触发执行。

### B13 MCP 端点(入站 AI 工具)(低–中 / 3–5 人日,与 C3 合并)

- **移植内容**:在 `HttpServerService` 增加 MCP Streamable HTTP 端点(`/mcp`,JSON-RPC tools/list + tools/call):工具=手动任务(触发执行/取结果),端点/端口/绑定范围/配对流程/会话状态回调照抄 `McpServerContract`。
- **来源**:`plugin-api/mcp-server-api/McpServerContract.kt`、`plugin-api/host-capability-api/HostCapabilityContract.kt`
- **依赖条件**:HttpServerService(已有端口注册表与 2-way 响应雏形)
- **实施步骤**:
  1. 设计工具映射表:任务→tool(参数=任务入口变量/文本针脚),调用=RunTask 入口 + 结果回传;
  2. `HttpServerService` 增加 `/mcp` 路由(JSON-RPC 解析、tools/list、tools/call),与 C3 限额一起做(并发上限、请求 1MB、速率限制、超时);
  3. 与出站 `LlmQueryAction` 共用 `LlmConfigSaver` 的配置习惯,但 MCP 端不涉及 Key。
- **验证点**:Claude Desktop 配置本机 MCP 后能列出并调用任务工具。

### B14 动态快捷方式管理器(低 / 1–2 人日)

- **移植内容**:ShortcutManager + ShortcutInfoCompat 动态快捷方式(带 taskId extra)+ 快捷方式执行 Activity + 失效/更新管理。
- **来源**:`external/shortcut/ShortcutManager.java`、`external/shortcut/ShortcutActivity.java`
- **依赖条件**:平台 ShortcutManager(minSdk 24 可用,兼容库处理)
- **实施步骤**:
  1. 任务菜单增加「创建桌面快捷方式」(长按任务或任务菜单入口);
  2. 新建 `ShortcutCreateActivity`/执行入口,点击快捷方式直接启动任务(走现有 RunTask 路径);
  3. 任务删除/改名时更新或删除快捷方式。
- **验证点**:真机桌面快捷方式创建、点击直接运行任务、删除任务后快捷方式失效。

### B15 设置键声明注册表 + 守卫测试(中 / 6–9 人日,分步)

- **移植内容**:类型化键声明表(分类/类型/默认值,键即单一事实源)+ 与资源名/两套布局的一致性守卫;不做 AutoJs6 的自动 UI 生成(TouchTool 两套手写布局保留)。
- **来源**:`core/pref/keys/*`、`core/pref/SettingsRegistry.kt`、`core/pref/SettingsJson.kt`
- **依赖条件**:无;MMKV 存取层不动
- **实施步骤**(分三步,每步可独立交付):
  1. 建 `SettingKeys` 常量表,把 `SettingSave` 的散点键名收敛集中(1–2 人日);
  2. 守卫测试:校验 `view_setting.xml` 与 `view_setting_land.xml` 行 id 集合一致、键名在声明表中(2–3 人日);
  3. 渐进替换各设置读写点为声明表驱动,消除「漏同步即空指针崩溃」类问题(3–4 人日)。
- **验证点**:两套布局新增行漏同步时测试报错而非运行期崩溃。

---

## 四、C 类:仅可借鉴思路(13 项)

| # | 项目 | 借鉴内容 | 落地形态与触发条件 | 难度/工作量 |
|---|---|---|---|---|
| C1 | 契约即代码 + 一致性测试 | 把隐性契约(PinWidget 反射构造器、TaskCode JSON schema、ActionMap 枚举↔R.array 对应)显式化为测试 | 与 B15 同期:新增 JVM 测试模块,遍历 `ActionInfo` 全部动作断言反射构造器可解析 | 中 / 4–6 人日 |
| C2 | Rhino 脚本动作卡 | 引擎生命周期抽象 + 指令计数中断 + slim jar | 技术可行(8–11 人日),但必须自建 ClassShutter 白名单沙箱(AutoJs6 没有);**P3 立项后做**,前置 C6 | 高 / 8–11 人日 |
| C3 | 宿主能力限额设计 | 白名单/字节上限/并发上限/速率限制/统一 10 类错误码 | 与 B13 合并:先加固 HttpServerService | 低 / 2–3 人日 |
| C4 | OCR 参数面 | det/rec 阈值参数化(现硬编码 thresh 0.1/boxScore 0.3/unclip 1.5) | `OcrModelConfig` 增加可调字段,UI 高级选项;**Phase 2 顺手做**(1 人日);ONNX 第二后端(5–8 人日)作为远期选项,不做 | 低 / 1 人日 |
| C5 | STT 语音识别 | AutoJs6 是纯插件化(数千行 AIDL)——不搬架构 | 直接接平台 `SpeechRecognizer`(在线)或 vosk(离线)新建 `SpeechRecognizeAction` | 中 / 2–3 人日 |
| C6 | 执行注册表 + 执行观察者 | ScriptEngine 生命周期抽象映射为「任务执行注册表 + start/finish 观察者」 | 统一现在散点的停止/超时/悬浮窗刷新;**P3 立项**,是 C2 的前置 | 中 / 5–7 人日 |
| C7 | 定时任务 cron 模型 | TimedTask 数据结构 + Alarm/Job/Work 三后端抽象 + 精确闹钟权限引导 | 先收拢 MainAccessibilityService 散点 AlarmManager 为调度器抽象;cron 触发卡后置 | 高 / 8–12 人日 |
| C8 | 加密任务包文件头 | 8 字节魔数 + AES(混淆级)防翻改任务代码 | 任务导出菜单加「加密导出」;安全等级如实标注 | 低 / 1–2 人日 |
| C9 | 无障碍事件去重/冷却 | A11yEventBus 的 Options(distinct/debounce) | 触发器动作冷却逻辑增强(现有已有冷却,加 debounce 合并) | 低 / 0.5–1 人日 |
| C10 | 文本输入结果校验 | SET_TEXT 后重读节点校验(密码框跳过) | `EditTextInputAction` 加校验开关,失败走 else | 低 / 0.5–1 人日 |
| C11 | 智能主题决策机 | 壁纸取色/时段/设备状态→主题调度 | 可选;仅设置页新增联动开关 | 中 / 3–5 人日 |
| C12 | 图像相似度/特征匹配 | PSNR/SSIM、SIFT/ORB+RANSAC | 需 OpenCV Java 绑定,与 JNI 路线冲突;**不推荐**,确需抗旋转找图时再评估 | 高 / 3–5 人日 |
| C13 | RootAutomator sendevent | root 直写 /dev/input 兜底注入、getevent 录制回放 | 设备兼容矩阵大,GestureDescription 已够用;**不做** | 高 / 4–6 人日 |

---

## 五、分期实施计划

> 每期都有独立可交付收益;native 改动集中两轮(A4+A5 一轮,B10+B11 一轮)减少重编译与真机回归次数;P0–P2 合计约 63–70 人日,单人约 3.5 个月。

### Phase 1「地基与快赢」(约 2.5 周 / 12.5 人日)

目标:低风险、依赖已具备、立即可验证的收益。

| 条目 | 工作量 | 说明 |
|---|---|---|
| A6 截图限频重试 | 0.5–1 | 独立小改,先行合入验证 |
| A4+A5 找图补丁(native 第一轮) | 2.5–3.5 | 合并实施,一次 CMake 编译 + 真机回归 |
| A1 HTTP 文件上传/下载 | 2–3 | HttpUtil 加重载 + 动作卡针脚 |
| A2 zip | 2–3 | 新依赖 + ZipUtil + 新卡 |
| A3 通用加解密 | 2 | CryptoUtil + 增强 StringEncryptAction |
| A9 MLKit 条码 | 1–2 | 新依赖 + ParseBarcodeAction |
| A12 slim jar 模式 | 0.5 | 基建,顺手 |
| A11 文档流水线 | 1–2 | 空档做,纯离线 |

里程碑:找图/截图稳定性问题归零(待真机验证项逐一闭环);网络与文件能力补齐。
**待验证项**:A4/A5 匹配语义在旧任务上的兼容(旧 scale 值映射)。

### Phase 2「事件总线与连接类能力」(约 2 周 / 9.5–11 人日)

目标:搭总线,解锁长连接/传感器/流式 shell。

| 条目 | 工作量 | 依赖 |
|---|---|---|
| B6 EventEmitter | 1–2 | —(本期首项) |
| B1a shell 超时+杀树 | 2 | 可先行,不等总线 |
| B2 WebSocket 动作 | 2–3 | B6 |
| B3 传感器动作卡 | 2 | B6 |
| B1b shell 流式输出 | 2–3 | B6 |
| C4 OCR 参数面 | 1 | — |
| C10 输入结果校验 | 0.5–1 | —(顺手) |

里程碑:任务执行不再被挂起命令卡死;WebSocket/传感器卡可用。
**待验证项**:B2 任务停止后连接释放;B3 监听型卡与任务暂停/停止的交互。

### Phase 3「节点自动化与视觉算法」(约 4 周 / 20 人日)

目标:表达力跃迁(选择器/等待/滚动)+ 找图找色精度升级。

| 条目 | 工作量 | 依赖 |
|---|---|---|
| B4 组合条件选择器(+A7 快路径) | 3–5 | — |
| B8 命中校验与节点刷新 | 1.5–2 | 随 B4 |
| B5 阻塞等待 | 2–3 | B4 搜索工具 |
| B7 容器滚动/滚动搜索 | 2–3 | B4 搜索工具 |
| B9 服务自愈控制器 | 2–3 | A10 总线(顺手加依赖) |
| B10 金字塔匹配(native 第二轮) | 2–3 | A4/A5 接口扩展 |
| B11 多点找色(native 第二轮) | 2–4 | — |

里程碑:FindNode 支持组合条件与等待;列表滚动自动化;找图多尺度+像素级坐标;服务自愈。
**待验证项**:B4 选择器与 NodePicker 一致性;B7 各主流 App 滚动行为差异;B9 系统回收服务场景。

### Phase 4「架构加固与生态入口」(约 4 周 / 24 人日)

目标:消除隐性契约隐患,打开外部入口。

| 条目 | 工作量 | 依赖 |
|---|---|---|
| B15 设置键注册表(分三步) | 6–9 | — |
| C1 契约一致性测试 | 4–6 | 与 B15 同期 |
| B13 MCP 端点 | 3–5 | C3 |
| C3 限额加固 | 2–3 | 随 B13 |
| B14 动态快捷方式 | 1–2 | — |
| B12 Tasker 插件 | 3–5 | — |
| C9 事件稀释 | 0.5–1 | — |

里程碑:设置页双布局漏同步在测试期暴露;任务图可被外部 AI 调用;Tasker/桌面入口就位。
**待验证项**:B12 Tasker 各版本触发;B13 真实 MCP 客户端互操作。

### Phase 5「观望与按需立项」(P3,不定排期)

| 条目 | 工作量 | 立项条件 |
|---|---|---|
| C6 执行注册表 + 观察者 | 5–7 | 出现多个停止/超时维护痛点,或 C2 立项前 |
| C2 Rhino 脚本卡 | 8–11 | 用户明确需要脚本能力;需先过安全评审(ClassShutter 沙箱) |
| C5 STT | 2–3 | 有语音输入场景需求 |
| C7 定时调度抽象 + cron | 8–12 | 定时触发需求超出现有 Alarm 能力 |
| C8 加密任务包 | 1–2 | 有分发任务防改需求 |
| C11 智能主题 | 3–5 | 体验类需求,低优先 |
| C12/C13 | — | 不推荐,除非出现明确反例 |

---

## 六、风险清单与注意事项

| 风险 | 应对 |
|---|---|
| MPL-2.0 合规 | 搬入文件保留 MPL 头声明 + 修改说明;CHANGES.zh.md 记来源;vended 第三方库(SDK/jar)逐一确认各自许可 |
| Kotlin→Java 重译失真 | 只重译「算法核心」而非逐行翻译;filter/search/EventWaiter/ColorDetector 等 Android-free 层优先做 JVM 单测再接入 |
| native 改动回归成本 | A4/A5 与 B10/B11 两轮各带完整真机回归清单;`-O3 -ffast-math` 下 NaN 行为与 JVM 验证有差异,模板清洗逻辑以真机为准 |
| 监听型卡(传感器/WebSocket)与任务生命周期 | 统一约定:任务停止/暂停时注销所有监听与连接(与 AsyncAction 取消语义一致),注册表按任务 id 管理 |
| 新卡分组与枚举错位 | 优先归现有组;凡动 `ActionGroupType` 必须同步 `R.array.action_group`;新针脚类型走既有 `PinInfo`/`PinWidget` 成对注册约定 |
| 真机不可构建验证 | 每期交付列出「待验证项」清单,按 AGENTS.md 约定标注;截图/手势/节点类改动合入前先在真机跑通再进主分支 |
| 兼容旧任务 | 针脚语义升级(A5 的 scale、A3 的算法模式)一律「新默认=旧行为」,旧任务 JSON 加载不破坏 |
| 范围蔓延 | 以 P0→P2 顺序执行;C 类大项非立项不动工;每期结束更新本方案工作量为实际值 |

---

## 七、实施进度

> 每完成一轮更新本表;「待真机验证」的条目以真机跑通后才算闭环。

### Phase 1（首轮已完成）

| 条目 | 状态 | 落地位置 |
|---|---|---|
| A6 截图限频重试 | 已实现,待真机验证 | `service/MainAccessibilityService.java` |
| A4+A5 找图健壮性 + 多尺度 | 已实现,待真机验证 | `cpp/native-lib.cpp`、`utils/DisplayUtil`、`utils/ImageMatchUtil`、`FindImageAction`/`FindImagesAction` |
| A1 HTTP 文件上传/下载 | 已实现,待真机验证 | `utils/HttpUtil`、`HttpRequestAction` |
| A2 zip 压缩/解压 | 已实现,待真机验证 | `utils/ZipUtil`、`file/ZipArchiveAction`（zip4j 2.11.5） |
| A3 通用加解密 | 已实现,待真机验证 | `utils/CryptoUtil`、`string/CryptoAction` |
| A9 MLKit 条码识别 | 已实现,待真机验证 | `utils/BarcodeUtil`、`image/ParseBarcodeAction`（barcode-scanning 17.3.0） |
| A12 slim jar 派生模板 | 已实现（当前无 vendored jar） | `app/build.gradle.kts` `registerSlimJar` |
| A11 文档校验流水线 | 已实现（基线 + lint,未移植 Jinja2 模板） | `tools/docs/docgen.py`、根 `build.gradle.kts` `checkDocs`/`recordDocs` |
| B1a shell 超时 + 杀树 | 已实现（P0 提前做）,待真机验证 | `CommandShellSession`、`utils/ProcessTreeUtil`、`SuperUser` 三实现、`ExecuteShellAction` |

### Phase 2（首轮已完成）

| 条目 | 状态 | 落地位置 |
|---|---|---|
| B6 事件总线 EventEmitter | 已实现,JVM 单测 12 项通过 | `utils/event/EventEmitter`、`utils/event/EventBus`、`app/src/test` |
| A10 事件总线接入点 | 部分实现:无障碍连接/断开与 shell 输出已上总线;任务生命周期常量已预留但未发射;未引入 greenrobot | `MainAccessibilityService`、`ExecuteShellAction`、`utils/event/EventBus` |
| B2 WebSocket 四张卡 | 已实现,待真机验证 | `utils/WebSocketUtil`、`network/WebSocket{Connect,Send,Receive,Close}Action` |
| B3 等待传感器卡片 | 已实现,待真机验证 | `utils/sensor/SensorWaitManager`、`system/SensorWatchAction` |
| B1b shell 流式输出 | 已实现,待真机验证 | `shell/{ShellStream,ProcessShellStream}`、`IStreamCallback.aidl`、`ExecuteShellAction` |
| C4 OCR 参数面 | 已实现,待真机验证 | `OcrModelConfig`、`native-lib.cpp`、`OcrParamsDialog` |
| C10 输入结果校验 | 已实现,待真机验证 | `EditTextInputAction`（「校验输入结果」针脚） |

### Phase 3（首轮已完成）

| 条目 | 状态 | 落地位置 |
|---|---|---|
| B4 组合条件选择器（+A7 快路径） | 已实现,待真机验证 | `utils/tree/{NodeFilter,NodeFilters,NodeSearchUtil}`、`FindNodeAction`（组合条件类型） |
| B8 命中校验与节点刷新 | 已实现,待真机验证 | `NodeInfo.isStale/materializedChildren`、`NodeSearchUtil.findFirstVerified` |
| B5 阻塞等待 | 已实现,待真机验证 | `logic/WaitNodeAction`、`NodeSearchUtil.fingerprint` |
| B7 容器滚动/滚动查找 | 已实现,待真机验证 | `utils/tree/ScrollerUtil`、`node/ScrollContainerAction`、`FindNodeAction`「先滚动查找」 |
| B9 服务自愈控制器 | 已实现,待真机验证 | `service/A11yServiceController`、`onUnbind`、`AppUtil.restartAccessibilityService` |
| B10 金字塔匹配（native 第二轮） | 已实现,待真机验证 | `native-lib.cpp`、`DisplayUtil.matchAllTemplatePyramid`、找图卡「金字塔加速」 |
| B11 多点找色（native 第二轮） | 已实现,待真机验证 | `native-lib.cpp`、`utils/image/ColorPatternUtil`、`image/FindMultiColorsAction` |

### Phase 4（首轮已完成）

| 条目 | 状态 | 落地位置 |
|---|---|---|
| B15 设置键注册表（三步） | 已实现 | `bean/save/setting/SettingKeys`、`SettingSaver` 全部改用常量、`SettingGuardTest` |
| C1 契约一致性测试 | 已实现（附带删除 3 个无引用枚举值） | `app/src/test/.../bean/action/ActionContractTest` |
| B13 MCP 端点（+C3 限额） | 已实现,待真机验证 | `service/McpEndpoint`、`utils/mcp/McpToolRegistry`、`HttpServerService` `/mcp` |
| B14 动态快捷方式 | 已实现,待真机验证 | `utils/ShortcutUtil`、`ui/shortcut/{ShortcutRunActivity,TaskPickerDialog}`、任务页菜单 |
| B12 Tasker/Locale 插件 | 已实现,待真机验证 | `service/TaskerPluginReceiver`、`ui/shortcut/TaskerPluginEditActivity`、manifest |
| C9 触发器事件稀释 | 已实现,待真机验证 | `TaskInfoSummary`（电量/网络/通知 300ms 合并） |
| C8 加密任务包 | 已实现,待真机验证 | `utils/TaskPackageCipher`、导出对话框开关、导入口令流程 |
| A8 颜色距离算法集 | 已实现（方案未排期,本轮补做）,待真机验证 | `utils/ColorDistanceUtil`、`ColorEqualAction` 距离算法针脚 |

### Phase 5（P3,未立项）

按方案「立项后单独排期」执行:C6 执行注册表、C2 Rhino 脚本、C5 STT、C7 定时调度、C11 智能主题仍未动工,
C2 需要先过脚本沙箱安全评审。C8 加密任务包成本最低,已随 Phase 4 一并落地。

### 实施备注（Phase 1/2 与方案的偏差）

- **A2/A9 依赖**：新增 `net.lingala.zip4j` 与 `com.google.mlkit:barcode-scanning`（bundled），APK 由约 25MB 增至 34.5MB（仅 arm64-v8a）。
- **A5 尺度语义**：`缩放加速` 针脚保持原类型与顺序（0/1/2 = 整图降采样 1/2/4 倍），另加「多尺度搜索」多选针脚做模板缩放；勾选为空时旧行为完全不变，避免翻转针脚类型破坏旧任务按序恢复。
- **A3 落地形态**：按方案「或新建 CryptoAction」走了新建卡片，原「文本加密」卡不动。
- **A11 落地形态**：仓库只有中文手写文档、没有 `lang` JSON 可做翻译对齐，因此只移植「结构校验 + SHA-256 基线 + `--check`」，不做 Jinja2 模板生成。
- **B1a 行为变化**：命令改为 `sh -c '<cmd>' </dev/null &` 子 shell 执行以获得 pid，命令里的 `export`/`cd` 不再回写持久会话。
- **B6 落地形态**：`EventEmitter` 是自研纯 Java 总线（不引入 greenrobot EventBus，A10 的能力由它覆盖），超限告警走可注入的 `WarningHandler` 便于 JVM 单测。
- **B1b 落地形态**：流式进程由应用/服务进程直接持有管道，root 通道靠子 shell 写 `$$` 到临时文件拿 pid（Android 的 `Process` 没有 `pid()`），普通命令仍走持久会话。
- **C4 落地形态**：模型没有独立配置页,参数入口放在模型管理的 OCR 条目点按对话框上,存回模型 JSON。

### 遗留条目与后续方案

P3 五项(C6、C2、C5、C7、C11)与九处范围收窄的补强项,已在
[AutoJs6移植遗留条目与完善方案.md](AutoJs6移植遗留条目与完善方案.md) 中逐项给出实现方式、验收标准与排期建议。

---


*本方案依据 AutoJs6 master(MPL-2.0)源码分析与 TouchTool 当前源码盘点制定;来源路径均为相对 AutoJs6 根目录。*
