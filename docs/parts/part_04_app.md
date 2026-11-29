## 应用

### 打开应用（`ActionType.OPEN_APP`）

- **代码**：[OpenAppAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/app/OpenAppAction.java)（卡片类型：NormalActionCard）
- **用途**：打开选定的应用。按所选应用/界面、action、启动标志、分类、Uri 数据与参数组装 Intent 并启动目标界面。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 应用或界面（输入，应用）：要打开的应用，可同时指定启动界面（Activity）。
  - 动作(Action)（输入，文本，隐藏）：Intent 的 action 字符串；留空且未指定界面时使用应用默认启动 Intent。
  - 启动标志(Flags)（输入，整数多选，隐藏）：可多选的 Intent 启动标志（FLAG_ACTIVITY_*）；一个都不选时默认 NEW_TASK。
  - 分类(Category)（输入，文本多选，隐藏）：可多选的 Intent 分类（如 LAUNCHER、BROWSABLE）。
  - Uri数据（输入，文本，隐藏）：Intent 的 data（Uri）。
  - 参数（输入，字典，隐藏）：extras 键值对；值支持 int:/double:/boolean:/string: 前缀强制类型，无前缀时按整数→浮点→布尔→文本自动推断。
  - 额外信息(Bundle)（输入，字典，隐藏）：启动界面时传入的 options Bundle 键值对。
- **示例**：应用或界面选微信并指定「扫一扫」界面，执行后直接拉起微信扫码页。

### 打开链接（`ActionType.OPEN_URI_SCHEME`）

- **代码**：[OpenUriSchemeAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/app/OpenUriSchemeAction.java)（卡片类型：NormalActionCard）
- **用途**：打开 Uri Scheme 链接。用 `Intent.parseUri` 解析链接并加 NEW_TASK 标志后启动。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 链接（输入，文本）：要打开的 Uri Scheme 链接，如 `mqq://`、`alipays://` 或网页地址。
- **示例**：链接填 `https://example.com`，执行后用浏览器打开该网页。

### 打开快捷方式（`ActionType.OPEN_SHORTCUT`）

- **代码**：[OpenShortcutAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/app/OpenShortcutAction.java)（卡片类型：NormalActionCard）
- **用途**：打开应用的快捷方式。从系统已安装应用提供的快捷方式（Shortcut）中选取一个，执行时按其 Intent 启动。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 应用或界面（输入，应用，不可连线）：要打开的快捷方式，只能手动从列表选择，不能由连线提供值。
- **示例**：应用或界面选「支付宝-扫一扫」快捷方式，执行后直接进入扫码界面。

### 获取当前应用（`ActionType.GET_CURRENT_APPLICATION`）

- **代码**：[GetCurrentAppAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/app/GetCurrentAppAction.java)（卡片类型：NormalActionCard）
- **用途**：获取当前运行的应用与界面。读取当前前台应用的包名、界面类名与应用显示名称，写入输出针脚。
- **针脚**：
  - 应用或界面（输出，应用）：当前前台应用的包名与界面类名。
  - 应用名称（输出，文本）：当前前台应用的显示名称（应用标签）。
- **示例**：把输出的「应用或界面」连到「是否在应用内」的待测应用，判断当前前台应用。

### 是否在应用内（`ActionType.CHECK_IN_APPLICATION`）

- **代码**：[CheckInAppAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/app/CheckInAppAction.java)（卡片类型：NormalActionCard）
- **用途**：判断待测应用或界面是否被包含在给定的应用列表中（按包名与界面匹配，支持「通用」排除语义），结果写入结果针脚。
- **针脚**：
  - 结果（输出，布尔）：待测应用是否被包含的判断结果。
  - 应用或界面（输入，应用列表）：参与匹配的应用或界面列表。
  - 待测应用（输入，应用）：要判断的应用或界面。
- **示例**：应用或界面列表加微信与 QQ，待测应用接「获取当前应用」的输出，结果接「如果」做条件分支。

### 文本转应用或界面（`ActionType.STRING_TO_APP`）

- **代码**：[StringToAppAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/app/StringToAppAction.java)（卡片类型：NormalActionCard）
- **用途**：将文本转为应用或界面值。用包名与界面类名文本构造应用值，供其他动作使用。
- **针脚**：
  - 包名（输入，文本）：应用包名，如 `com.tencent.mm`。
  - 界面类名（输入，文本）：界面（Activity）完整类名，可留空表示只含包名。
  - 应用或界面（输出，应用）：由包名与界面类名构造的应用值。
- **示例**：包名填 `com.tencent.mm`、界面类名留空，输出的应用值可接「打开应用」直接拉起微信。

### 等待在应用内（`ActionType.WAIT_IN_APPLICATION`）

- **代码**：[WaitInAppAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/app/WaitInAppAction.java)（卡片类型：NormalActionCard）
- **用途**：等待当前处于某个应用或界面内。按检查间隔轮询当前前台应用，命中列表则立即继续，超时走「未达成」分支。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后开始等待。
  - 执行（输出，执行）：等待期间命中应用列表后沿此针脚继续。
  - 未达成（输出，执行）：超时仍未命中时沿此针脚继续。
  - 超时(ms)（输入，整数，隐藏）：最长等待时间，默认 3000 毫秒。
  - 检查间隔(ms)（输入，整数，隐藏）：每次检查之间的间隔，默认 100 毫秒。
  - 应用或界面（输入，应用列表）：等待命中的应用或界面列表。
- **示例**：应用或界面选某应用，超时填 10000，应用启动完成后走「执行」分支继续点击，超时走「未达成」分支提示失败。

