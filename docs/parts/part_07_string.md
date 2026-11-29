## 文本

### 文本转数值（`ActionType.STRING_TO_NUMBER`）

- **代码**：[StringToNumberAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/string/StringToNumberAction.java)（卡片类型：NormalActionCard）
- **用途**：提取文本中的数值。用正则 `-?\d+(\.\d+)?` 找出文本中所有整数与小数（含负号），第一个数值写入「数值」，全部数值写入「数值列表」；文本为空时不计算。
- **针脚**：
  - 文本（输入，文本）：要提取数值的文本。
  - 数值（输出，浮点）：匹配到的第一个数值。
  - 数值列表（输出，列表）：匹配到的全部数值。
- **示例**：把「共3件，合计 12.5 元」接进来，数值输出 3 参与后续数值计算。

### 文本拼接（`ActionType.STRING_APPEND`）

- **代码**：[StringAppendAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/string/StringAppendAction.java)（卡片类型：DynamicPinsActionCard，可增删文本针脚）
- **用途**：将多个文本拼接成一个文本。按针脚顺序先拼两个默认文本、再按添加顺序拼新增文本（值为空的针脚跳过），结果写入「结果」。
- **针脚**：
  - 文本（输入，文本）×2：参与拼接的文本，默认两个不可移除。
  - 结果（输出，文本）：拼接完成后的文本。
  - 添加针脚（输入，按钮）：点击在「结果」与「添加针脚」之间新增一个可移除的「文本」针脚，拼接时按添加顺序追加。
- **示例**：三个文本针脚分别填「打卡」「成功」「!」，输出「打卡成功!」再发通知。

### 文本截取（`ActionType.STRING_SUBSTRING`）

- **代码**：[StringSubStringAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/string/StringSubStringAction.java)（卡片类型：NormalActionCard）
- **用途**：将文本截取为指定范围的文本。按从 1 起算的起始/结束位置截取（含起始、不含结束），负数表示从末尾倒数；越界位置自动收敛到文本范围，起始大于结束时自动交换。
- **针脚**：
  - 文本（输入，文本）：要截取的文本。
  - 起始位置（输入，整数）：截取起点（第 1 个字符记 1），默认 1；负值表示从末尾倒数。
  - 结束位置（输入，整数）：截取终点（不含该位置的字符），默认 1；负值表示从末尾倒数。
  - 结果（输出，文本）：截取出的文本；文本为空时结果为空文本。
- **示例**：文本「2026-11-29」起始位置 1、结束位置 4，输出「2026」。

### 文本正则匹配（`ActionType.STRING_REGEX`）

- **代码**：[StringMatchAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/string/StringMatchAction.java)（卡片类型：NormalActionCard）
- **用途**：执行正则匹配，判断文本中是否包含特定内容。把匹配文本作为正则（自动去首尾空白）在文本中反复查找，输出全部命中片段与捕获组；有命中走「执行」，无命中或正则非法走「未达成」。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后开始匹配。
  - 执行（输出，执行）：匹配到内容后沿此针脚继续。
  - 未达成（输出，执行）：没有匹配到内容（含正则非法）时沿此针脚继续。
  - 文本（输入，文本）：要被匹配的文本。
  - 匹配文本（输入，文本）：作为正则使用的匹配文本。
  - 匹配结果（输出，列表）：每个命中的完整匹配片段。
  - 捕获结果（输出，列表）：所有命中的捕获组内容（从第 1 组起）。
- **示例**：文本接「读取屏幕文本」、匹配文本填 `\d{6}`，命中后从「捕获结果」取验证码填入输入框。

### 文本分割（`ActionType.STRING_SPLIT`）

- **代码**：[StringSplitAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/string/StringSplitAction.java)（卡片类型：NormalActionCard）
- **用途**：将文本按分割符分割为多个文本。分割符留空时按单个字符拆分；开启正则模式时分割符按正则处理，否则作为普通文本（特殊字符自动转义）；开启剔除空字符时每段先去除首尾空白、空段丢弃。
- **针脚**：
  - 文本（输入，文本）：要被分割的文本；为空时不计算。
  - 分割符（输入，文本）：分割用的字符或正则；留空表示按字符逐个拆分。
  - 剔除空字符（输入，布尔）：为真时每段去除首尾空白并丢弃空段。默认开启。
  - 正则模式（输入，布尔）：为真时分割符按正则表达式处理，否则按普通文本。默认开启。
  - 结果（输出，文本列表）：分割出的各段文本列表。
- **示例**：文本「苹果,香蕉,橙子」分割符填 `,`，结果列表接「列表遍历」逐项处理。

### 文本比较（`ActionType.STRING_EQUAL`）

- **代码**：[StringEqualAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/string/StringEqualAction.java)（卡片类型：NormalActionCard）
- **用途**：判断两个文本是否相等。普通模式直接比较（可忽略大小写）；开启正则模式时把第二个文本当正则对第一个文本做整体匹配；同时输出按字典序比较的结果值。
- **针脚**：
  - 文本（输入，文本）×2：参与比较的两个文本。
  - 忽略大小写（输入，布尔）：为真时比较忽略大小写。默认关闭。
  - 结果（输出，布尔）：两个文本是否相等（正则模式下为整体匹配结果）。
  - 正则模式（输入，布尔）：为真时第二个文本作为正则对第一个文本做整体匹配。默认关闭。
  - 比较值（输出，整数）：两个文本按字典序比较的结果值（忽略大小写开关同样生效）。
- **示例**：文本一接验证码输入、文本二为期望验证码，结果接「如果」判断验证码是否正确。

### 文本替换（`ActionType.STRING_REPLACE`）

- **代码**：[StringReplaceAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/string/StringReplaceAction.java)（卡片类型：NormalActionCard）
- **用途**：将文本中的特定文本替换为另一个文本。开启正则模式时查找文本按正则处理，否则作为普通文本（特殊字符自动转义）；替换全部命中位置；查找文本留空时结果直接返回原文本。
- **针脚**：
  - 文本（输入，文本）：要被替换的文本；为空时不计算。
  - 查找文本（输入，文本）：要查找的内容或正则；留空时结果返回原文本。
  - 替换文本（输入，文本）：替换后的内容。
  - 正则模式（输入，布尔）：为真时查找文本按正则表达式处理。默认开启。
  - 替换结果（输出，文本）：替换完成后的文本。
- **示例**：文本「2026/11/29」查找文本 `/`、替换文本 `-`，输出「2026-11-29」。

### 文本编码（`ActionType.STRING_ENCODE`）

- **代码**：[StringEncodeAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/string/StringEncodeAction.java)（卡片类型：NormalActionCard）
- **用途**：将文本编码为指定编码：URL 编码（UTF-8）或 Base64（不换行）。
- **针脚**：
  - 编码方式（输入，单选，不可连线）：URL / Base64，默认 URL。
  - 文本（输入，文本）：要编码的文本；为空时不计算。
  - 结果（输出，文本）：编码后的文本。
- **示例**：文本「你好 世界」选 URL，输出 `%E4%BD%A0%E5%A5%BD+%E4%B8%96%E7%95%8C` 用于拼接请求链接。

### 文本解码（`ActionType.STRING_DECODE`）

- **代码**：[StringDecodeAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/string/StringDecodeAction.java)（卡片类型：NormalActionCard）
- **用途**：将文本解码为指定编码：URL 解码（UTF-8）或 Base64（不换行）。
- **针脚**：
  - 解码方式（输入，单选，不可连线）：URL / Base64，默认 URL。
  - 文本（输入，文本）：要解码的文本；为空时不计算。
  - 结果（输出，文本）：解码后的文本。
- **示例**：把收到的 Base64 文本选 Base64 解码，结果接「文本正则匹配」提取关键内容。

### 文本加密（`ActionType.STRING_ENCRYPT`）

- **代码**：[StringEncryptAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/string/StringEncryptAction.java)（卡片类型：NormalActionCard）
- **用途**：将文本加密为指定编码。按所选摘要算法（MD5 / SHA-1 / SHA-256）计算摘要并转为小写十六进制文本。
- **针脚**：
  - 加密方式（输入，单选，不可连线）：MD5 / SHA-1 / SHA-256。
  - 文本（输入，文本）：要加密的文本；为空时不计算。
  - 结果（输出，文本）：摘要算法得到的十六进制文本（小写）。
- **示例**：文本「123456」选 MD5，输出 `e10adc3949ba59abbe56e057f20f883e` 用于构造请求参数。

### OCR识别文本（`ActionType.GET_OCR_TEXT`）

- **代码**：[GetOcrTextAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/string/GetOcrTextAction.java)（卡片类型：NormalActionCard）
- **用途**：用所选 OCR 模型识别图片中的文字。输出全部识别文字按行拼接的文本，并逐条输出每条文字的文本、区域与置信度；未安装 OCR 模型时检查报错。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发识别（实时模式下隐藏）。
  - 执行（输出，执行）：识别完成后沿此针脚继续（实时模式下隐藏）。
  - 实时模式（输入，布尔，隐藏，不可连线）：开启后不参与执行链，由输入连线变化触发识别，执行针脚随之隐藏。
  - 图片（输入，图片）：要识别的图片（可先截图并裁剪区域）。
  - 置信度（输入，整数）：识别阈值 0-100，低于该置信度的结果被过滤。默认 60。
  - 模型（输入，单选，隐藏）：识别用的 OCR 模型，选项来自已安装的 OCR 模型。
  - 所有文字（输出，文本）：全部识别文字按行拼接的结果。
  - 文本列表（输出，列表）：每条识别文本。
  - 区域列表（输出，列表）：每条文本对应的屏幕区域。
  - 置信度（输出，列表）：每条文本的置信度（0-100）。
- **示例**：图片接「截图」输出，识别后把「所有文字」接「文本正则匹配」提取金额。

### OCR查找文本（`ActionType.FIND_OCR_TEXT`）

- **代码**：[FindOcrTextAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/string/FindOcrTextAction.java)（卡片类型：NormalActionCard）
- **用途**：在图片中查找指定文字。按检查间隔反复执行 OCR 查找，找到后输出命中区域、识别文本与置信度并走「执行」，超时走「未达成」。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后开始查找。
  - 执行（输出，执行）：找到文字后沿此针脚继续。
  - 未达成（输出，执行）：超时仍未找到时沿此针脚继续。
  - 超时(ms)（输入，整数，隐藏）：最长查找时间，默认 3000 毫秒。
  - 检查间隔(ms)（输入，整数，隐藏）：每次查找之间的间隔，默认 100 毫秒。
  - 图片（输入，图片）：要查找的图片。
  - 文本（输入，文本）：要查找的文字（支持正则、忽略大小写）；为空直接未达成。
  - 置信度（输入，整数）：识别阈值 0-100，低于该置信度的结果被过滤。默认 60。
  - 模型（输入，单选）：识别用的 OCR 模型，选项来自已安装的 OCR 模型。
  - 区域（输出，区域）：命中文字所在的区域。
  - 文本（输出，文本）：命中的完整识别文本。
  - 匹配置信度（输出，整数）：命中文本的置信度（0-100）。
- **示例**：文本填「登录」，找到后把「区域」接「点击区域」自动点击登录按钮。

### OCR文本是否存在（`ActionType.IS_OCR_TEXT_EXIST`）

- **代码**：[IsOcrTextExistAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/string/IsOcrTextExistAction.java)（卡片类型：NormalActionCard）
- **用途**：判断图片中是否存在指定文字。识别后按置信度过滤，任一识别文本包含目标文字（支持正则、忽略大小写）时结果置真，否则保持假。
- **针脚**：
  - 图片（输入，图片）：要识别的图片。
  - 文本（输入，文本）：要查找的文字；为空时不计算。
  - 置信度（输入，整数）：识别阈值 0-100，低于该置信度的结果被过滤。默认 60。
  - 模型（输入，单选，隐藏）：识别用的 OCR 模型，选项来自已安装的 OCR 模型。
  - 结果（输出，布尔）：图片中是否存在指定文字。
- **示例**：图片接截图、文本填「已到账」，结果接「如果」判断是否已到账。

### JSON解析（`ActionType.PARSE_JSON`）

- **代码**：[ParseJsonAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/string/ParseJsonAction.java)（卡片类型：NormalActionCard）
- **用途**：解析 JSON 字符串。以 `{` 开头解析为字典（键值对），以 `[` 开头解析为列表，写入结果针脚；输入针脚可直接选取文件内容。
- **针脚**：
  - 文本（输入，文本）：要解析的 JSON 字符串（该针脚可选取文件内容）。
  - 结果（输出，字典）：解析结果；数组时结果变为列表，解析失败不输出。
- **示例**：把「HTTP请求」的响应体接进来解析，再用「取值」动作取 `data.name` 字段。

### 转换为文本（`ActionType.STRING_FROM_OBJECT`）

- **代码**：[StringFromObjectAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/string/StringFromObjectAction.java)（卡片类型：NormalActionCard）
- **用途**：将任意对象转换为文本。把输入对象按字符串形式输出；对象为空时结果为空。
- **针脚**：
  - 对象（输入，对象）：要转换的任意对象（文本、数值、列表、字典等）。
  - 文本（输出，文本）：对象转换后的文本。
- **示例**：对象接「JSON解析」的字典输出，转为文本后写日志查看。

### 新建单选（`ActionType.STRING_TO_SINGLE_SELECT`）

- **代码**：[StringToSingleSelectAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/string/StringToSingleSelectAction.java)（卡片类型：NormalActionCard）
- **用途**：创建一个自定义单选。用选项列表与选中项文本构造单选值；当输出针脚连到已有单选时，沿用其选项并保持选中合法。
- **针脚**：
  - 选项(可为空)（输入，文本列表）：单选的可选项；留空时仅含选中项一项。
  - 选中项（输入，文本）：要选中的选项文本。
  - 单选（输出，单选）：构造出的单选值。
- **示例**：选项列表填「低,中,高」、选中项填「中」，输出单选接需要单选类型值的动作针脚。

### 读取屏幕文本（`ActionType.READ_SCREEN_TEXT`）

- **代码**：[ReadScreenTextAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/string/ReadScreenTextAction.java)（卡片类型：NormalActionCard）
- **用途**：读取当前界面全部文本；优先收集无障碍树节点文本，读不到时回退屏幕截图 OCR（用第一个 OCR 模型、0.6 阈值）。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后开始读取。
  - 执行（输出，执行）：读取完成后沿此针脚继续。
  - 屏幕文本（输出，文本）：当前界面收集到的全部文本（每条一行）。
- **示例**：执行后把「屏幕文本」接「文本正则匹配」提取手机号，再自动拨号。
