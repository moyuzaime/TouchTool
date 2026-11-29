## 系统

### 执行Shell命令（`ActionType.SHELL`）

- **代码**：[ExecuteShellAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/ExecuteShellAction.java)（卡片类型：NormalActionCard）
- **用途**：通过 root/Shizuku（SuperUser）执行 Shell 命令。执行成功时把命令输出写入「输出」针脚并走「执行」输出，命令失败或超级用户不可用时走「未达成」。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：命令执行成功后沿此针脚继续后续动作。
  - 命令（输入，文本）：要执行的 Shell 命令。
  - 输出（输出，文本）：命令执行返回的输出文本。
  - 未达成（输出，执行）：root/Shizuku 不可用或命令执行失败时沿此针脚继续。
- **示例**：命令填 `input keyevent 26`（需 root/Shizuku），执行后按电源键锁屏；失败时走「未达成」分支提示。

### 分享到（`ActionType.SHARE_TO`）

- **代码**：[ShareToAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/ShareToAction.java)（卡片类型：NormalActionCard）
- **用途**：将针脚值以文字或文件形式分享到选定的应用（ACTION_SEND）。未选应用时弹出系统分享选择面板；值为图片且按文件分享时转成 JPEG 文件，其余内容转成 txt 文件。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 应用或界面（输入，应用）：要分享到的目标应用，可同时指定发送界面；留空则弹出系统分享选择器。
  - 对象（输入，对象）：要分享的内容，可以是文本或图片。
  - 作为（输入，单选）：分享方式，可选「文字」（text/plain）或「文件」。
- **示例**：对象接文本「今天的日报」、作为选文字、应用留空，执行后弹出分享面板选择微信发送。

### 模拟按键（`ActionType.SYSTEM_KEY`）

- **代码**：[SystemKeyAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/SystemKeyAction.java)（卡片类型：NormalActionCard）
- **用途**：模拟系统按键功能。通过无障碍全局动作模拟返回、主页、最近列表、打开通知、快捷设置、电源菜单、锁屏与截图（锁屏和截图需 Android 9+）。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 按键（输入，单选）：要模拟的系统按键，可选返回/主页/最近列表/打开通知/打开快捷设置/打开电源菜单/锁屏/截图。
- **示例**：按键选「主页」，执行后回到桌面。

### 播放铃声（`ActionType.PLAY_RINGTONE`）

- **代码**：[PlayRingtoneAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/PlayRingtoneAction.java)（卡片类型：NormalActionCard）
- **用途**：播放选定的铃声。用 MediaPlayer 按所选通道（音频/铃声）设置音频用途后播放，播完自动停止。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 铃声（输入，文本）：要播放的铃声（可从系统铃声选择器选取）。
  - 通道（输入，单选）：播放通道，可选「音频」（USAGE_MEDIA）或「铃声」（USAGE_NOTIFICATION_RINGTONE）。
- **示例**：铃声选默认来电铃声、通道选铃声，配合「停止铃声」在任务结束时停止播放。

### 停止铃声（`ActionType.STOP_RINGTONE`）

- **代码**：[StopRingtoneAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/StopRingtoneAction.java)（卡片类型：NormalActionCard）
- **用途**：停止播放铃声。停止指定路径的铃声，路径留空则停止全部正在播放的铃声。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 铃声（输入，文本）：要停止的铃声（与「播放铃声」的铃声针脚一致）；留空停止全部。
- **示例**：铃声针脚与「播放铃声」的铃声针脚相连，任务结束时执行本卡停止该铃声。

### 文本转语音（`ActionType.TEXT_TO_SPEECH`）

- **代码**：[TextToSpeechAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/TextToSpeechAction.java)（卡片类型：NormalActionCard）
- **用途**：将文本转为语音并播放。阻塞模式开启时挂起任务线程，等待朗读完成后再继续执行。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 文本（输入，文本）：要朗读的文本。
  - 阻塞模式（输入，布尔）：开启时等待朗读完成再继续，默认关闭。
- **示例**：文本填「闹钟已关闭」、阻塞模式开，播报完成后才继续后续动作。

### 震动（`ActionType.VIBRATE`）

- **代码**：[VibrateAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/VibrateAction.java)（卡片类型：NormalActionCard）
- **用途**：震动手机。让设备按指定时长（毫秒）震动。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 时长(ms)（输入，整数）：震动时长，默认 1000 毫秒。
- **示例**：时长填 500，执行后震动半秒。

### 发送通知（`ActionType.SEND_NOTIFICATION`）

- **代码**：[SendNotificationAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/SendNotificationAction.java)（卡片类型：NormalActionCard）
- **用途**：发送自定义通知到通知栏（使用专用通知频道）。「点按执行」针脚连线后，点击该通知会执行连接的后续动作链；Android 13+ 需要通知权限。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 标题（输入，文本）：通知标题。
  - 内容（输入，文本）：通知内容，过长时以 BigTextStyle 展开显示。
  - 图标（输入，图片）：通知图标；不填时使用应用图标。
  - 自动取消（输入，布尔）：点按通知后是否自动从通知栏消失，默认开启。
  - 点按执行（输出，执行）：连线后，点按该通知会执行连接的后续动作链。
  - 覆盖（输入，布尔）：开启时同一任务同一张卡重复发送会覆盖旧通知，关闭时每次生成一条新通知，默认开启。
- **示例**：标题填「备份完成」、内容填「已备份 3 张截图」，点按执行连到「执行任务」，点通知即可再跑一次备份。

### 发送广播（`ActionType.SEND_BROADCAST`）

- **代码**：[SendBroadcastAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/SendBroadcastAction.java)（卡片类型：NormalActionCard）
- **用途**：发送自定义广播。按广播动作名发送隐式广播，只按包名限定投递；app 针脚为空时发全局隐式广播，服务断连时退回 Application 作为 context。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 应用或界面（输入，应用）：限定接收广播的包名；留空发送全局隐式广播。
  - 广播动作（输入，文本）：广播的 action 字符串，如 `com.example.DONE`。
  - 分类(Category)（输入，文本多选，隐藏）：可多选的 Intent 分类（如 LAUNCHER、BROWSABLE）。
  - Uri数据（输入，文本，隐藏）：Intent 的 data（Uri）。
  - 参数（输入，字典）：extras 键值对，值按文本放入 Bundle。
- **示例**：广播动作填 `com.example.DONE`、参数加 `task=1`，执行后注册了该 action 的接收器收到广播。

### 弹出提示（`ActionType.SEND_TOAST`）

- **代码**：[SendToastAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/SendToastAction.java)（卡片类型：NormalActionCard）
- **用途**：弹出自定义提示文本。文本支持「魔法文本」：`{变量名}` 会在运行时替换为变量当前值；Android 13+ 需要通知权限。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 内容（输入，文本）：要弹出的提示文本，支持 `{变量名}` 替换为变量当前值。
  - 时长（输入，单选，隐藏）：提示时长，可选「短」或「长」。
- **示例**：内容填「电量剩余 {电量}%」，执行后弹出替换了变量值的提示。

### 复制到剪贴板（`ActionType.WRITE_TO_CLIPBOARD`）

- **代码**：[WriteToClipboardAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/WriteToClipboardAction.java)（卡片类型：NormalActionCard）
- **用途**：将针脚值复制到剪贴板。值为图片时按图片复制，其余按文本复制（空文本不复制）。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 文本（输入，文本）：要复制的内容；值为图片时作为图片复制，非空文本按文本复制。
- **示例**：文本接「获取日期」拼出的日期文本，执行后剪贴板变为该日期。

### 从剪贴板读取（`ActionType.READ_FROM_CLIPBOARD`）

- **代码**：[ReadFromClipboardAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/ReadFromClipboardAction.java)（卡片类型：NormalActionCard）
- **用途**：将剪贴板中的内容复制到针脚。剪贴板为文本时输出到「文本」针脚，为图片时输出到「图片」针脚；两个针脚按连线情况自动显示。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 文本（输出，文本）：剪贴板为文本时输出该文本。
  - 图片（输出，图片）：剪贴板为图片时输出该图片。
- **示例**：先执行「复制到剪贴板」写入文本，再执行本卡，文本针脚输出剪贴板内容。

### 开关屏幕（`ActionType.SWITCH_SCREEN`）

- **代码**：[SwitchScreenAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/SwitchScreenAction.java)（卡片类型：NormalActionCard）
- **用途**：打开或关闭屏幕。开关为 true 时唤醒亮屏，为 false 时锁屏（需 Android 9+）。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 开关（输入，布尔）：true 唤醒亮屏，false 锁屏，默认 true。
- **示例**：开关接布尔变量，执行时按值亮屏或锁屏。

### 获取屏幕状态（`ActionType.GET_SCREEN_STATUS`）

- **代码**：[GetScreenStatusAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/GetScreenStatusAction.java)（卡片类型：NormalActionCard）
- **用途**：获取屏幕当前开关或锁定状态、分辨率与横竖屏信息，写入输出针脚。
- **针脚**：
  - 锁屏状态（输出，单选）：屏幕状态，可选息屏/锁屏/已解锁。
  - 分辨率（输出，区域）：当前屏幕区域（分辨率）。
  - 是否竖屏（输出，布尔）：当前是否为竖屏。
- **示例**：锁屏状态接「如果」判断，等于「息屏」时先执行「开关屏幕」唤醒再继续。

### 屏幕录制开关（`ActionType.SWITCH_CAPTURE`）

- **代码**：[SwitchCaptureAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/SwitchCaptureAction.java)（卡片类型：NormalActionCard）
- **用途**：打开或关闭屏幕录制。开启时若「等待授权」为 true，会挂起任务线程等待录屏授权完成再继续。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 关/开（输入，布尔）：true 开启屏幕录制，false 关闭，默认 true。
  - 等待授权（输入，布尔，隐藏）：开启时是否等待录屏授权完成再继续，默认 true。
- **示例**：关/开为 true、等待授权开，执行后等录屏就绪再执行「找图」类动作。

### 屏幕录制状态（`ActionType.CHECK_CAPTURE_READY`）

- **代码**：[CheckCaptureReadyAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/CheckCaptureReadyAction.java)（卡片类型：NormalActionCard）
- **用途**：判断屏幕录制是否开启，结果写入「结果」针脚。
- **针脚**：
  - 结果（输出，布尔）：屏幕录制是否已开启。
- **示例**：结果接「如果」，为真时才执行截图找图类动作。

### 获取电池状态（`ActionType.GET_BATTERY_STATUS`）

- **代码**：[GetBatteryStatusAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/GetBatteryStatusAction.java)（卡片类型：NormalActionCard）
- **用途**：获取电池电量与充放电状态，写入输出针脚。
- **针脚**：
  - 状态（输出，单选）：充电状态，可选未知/充电中/放电中/未充电/充满了。
  - 电量（输出，整数）：电量百分比。
- **示例**：电量接数值判断，低于 20 时提示充电。

### 获取网络状态（`ActionType.GET_NETWORK_STATUS`）

- **代码**：[GetNetworkStatusAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/GetNetworkStatusAction.java)（卡片类型：NormalActionCard）
- **用途**：获取当前网络状态。把当前生效的网络类型名称（NONE/WIFI/MOBILE/VPN，可能同时多个）写入输出列表。
- **针脚**：
  - 状态（输出，列表）：当前生效的网络类型名称列表。
- **示例**：状态接「列表包含」，判断当前是否连上 WIFI。

### 获取WiFi信息（`ActionType.GET_WIFI_INFO`）

- **代码**：[GetWifiInfoAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/GetWifiInfoAction.java)（卡片类型：NormalActionCard）
- **用途**：获取当前连接的WiFi信息（名称、网关、IP）。需要精确定位权限，未授权时检查报错。
- **针脚**：
  - WiFi名称（输出，文本）：当前连接的 WiFi 名称。
  - 网关（输出，文本）：网关地址。
  - IP（输出，文本）：本机 IP 地址。
- **示例**：WiFi名称接日志，记录当前连接的 WiFi。

### 获取蓝牙设备（`ActionType.GET_BLUETOOTH_DEVICES`）

- **代码**：[GetBluetoothDevicesAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/GetBluetoothDevicesAction.java)（卡片类型：NormalActionCard）
- **用途**：获取当前已连接的蓝牙设备名称列表，写入输出列表。需要蓝牙权限，未授权时检查报错。
- **针脚**：
  - 设备列表（输出，列表）：当前已连接的蓝牙设备名称列表。
- **示例**：设备列表接「列表包含」，判断耳机是否已连接。

### 获取日期（`ActionType.GET_CURRENT_DATE`）

- **代码**：[GetDateAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/GetDateAction.java)（卡片类型：NormalActionCard）
- **用途**：获取当前日期（年、月、日、星期），可指定时间戳计算；星期按周一=1 到周日=7。
- **针脚**：
  - 年（输出，整数）：年份。
  - 月（输出，整数）：月份（1-12）。
  - 日（输出，整数）：日。
  - 星期（输出，整数）：星期，1=周一…7=周日。
  - 时间戳(默认当前时间)（输入，长整数，隐藏）：按该时间戳（毫秒）计算；为 0 或未填时用当前时间。
- **示例**：年/月/日接文本拼接，生成「2026-11-29」式日期文本。

### 获取时间（`ActionType.GET_CURRENT_TIME`）

- **代码**：[GetTimeAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/GetTimeAction.java)（卡片类型：NormalActionCard）
- **用途**：获取当前时间（时、分、秒、毫秒）与时间戳，可指定时间戳计算。
- **针脚**：
  - 时（输出，整数）：小时（0-23）。
  - 分（输出，整数）：分钟。
  - 秒（输出，整数）：秒。
  - 毫秒（输出，整数）：毫秒。
  - 时间戳（输出，长整数，隐藏）：本次计算使用的时间戳（毫秒）。
  - 时间戳(默认当前时间)（输入，长整数，隐藏）：按该时间戳（毫秒）计算；为 0 或未填时用当前时间。
- **示例**：时/分/秒接文本拼接生成时间文本，时间戳接变量记录当前毫秒值。

### 获取音量（`ActionType.GET_VOLUME`）

- **代码**：[GetVolumeAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/GetVolumeAction.java)（卡片类型：NormalActionCard）
- **用途**：获取音量大小。按所选音量类型读取当前音量与最大音量，写入输出针脚。
- **针脚**：
  - 获取音量（输入，单选）：要获取的音量类型，可选媒体音量/通知音量/闹钟音量。
  - 当前音量值（输出，整数）：所选类型的当前音量。
  - 最大音量值（输出，整数，隐藏）：所选类型的最大音量。
- **示例**：类型选媒体音量，当前音量值接数值判断控制后续行为。

### 设置音量（`ActionType.SET_VOLUME`）

- **代码**：[SetVolumeAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/SetVolumeAction.java)（卡片类型：NormalActionCard）
- **用途**：设置音量大小。按所选音量类型设置音量，值自动截断到 0~最大值。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 设置音量（输入，单选）：要设置的音量类型，可选媒体音量/通知音量/闹钟音量。
  - 音量值（输入，整数）：要设置的音量，自动截断到 0~最大值。
- **示例**：类型选媒体音量、音量值填 10，执行后媒体音量设为 10。

### HTTP 请求（`ActionType.HTTP_REQUEST`）

- **代码**：[HttpRequestAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/network/HttpRequestAction.java)（卡片类型：NormalActionCard）
- **用途**：按指定方法向地址发起 HTTP 请求，输出状态码、响应头与响应体。请求在后台线程执行并挂起任务线程等待完成，地址为空时记错误日志并继续。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 请求方法（输入，单选）：请求方法，可选 GET/POST/PUT/DELETE/PATCH/HEAD。
  - 请求地址（输入，文本）：请求 URL。
  - 请求体（输入，文本）：请求体内容。
  - 请求头（输入，字典）：请求头键值对。
  - 超时（秒）（输入，整数）：请求超时秒数，默认 30 秒。
  - 状态码（输出，整数）：HTTP 状态码，请求失败时为 0。
  - 响应头（输出，字典）：响应头键值对。
  - 响应体（输出，文本）：响应正文。
  - 忽略 SSL 校验（输入，布尔，隐藏）：是否跳过证书校验，默认关闭。
  - 跟随重定向（输入，布尔，隐藏）：是否跟随重定向，默认开启。
- **示例**：方法 GET、地址填 `https://api.github.com`，执行后响应体输出 JSON 文本，可接「解析 JSON」。

### UDP 发送（`ActionType.UDP_SEND`）

- **代码**：[UdpSendAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/network/UdpSendAction.java)（卡片类型：NormalActionCard）
- **用途**：向指定地址和端口发送一个 UDP 报文。内容按 UTF-8 编码，后台线程发送并挂起任务线程等待完成后继续；地址或内容为空、端口非法时记错误日志。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 目标地址（输入，文本）：目标主机地址（IP 或域名）。
  - 目标端口（输入，整数）：目标端口，范围 0~65535。
  - 发送内容（输入，文本）：报文内容，按 UTF-8 编码发送。
- **示例**：目标地址填 `192.168.1.100`、端口填 8888、内容填 `hello`，执行后向局域网设备发 UDP 报文。

### 服务器响应（`ActionType.HTTP_SERVER_RESPONSE`）

- **代码**：[HttpServerResponseAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/network/HttpServerResponseAction.java)（卡片类型：NormalActionCard）
- **用途**：对当前待响应的 HTTP 请求写入状态码、Content-Type 与响应体，唤醒阻塞中的服务器线程。配合「HTTP 服务器」开始动作使用；没有待响应的请求时记日志并继续。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 状态码（输入，整数）：HTTP 状态码，默认 200。
  - Content-Type（输入，文本）：响应内容类型，留空默认 `text/plain; charset=utf-8`。
  - 响应体（输入，文本）：响应正文，留空时为空串。
- **示例**：放在「HTTP 服务器」开始动作的任务里，状态码 200、响应体接「文本拼接」拼出的 JSON，客户端请求后收到该响应。

### 系统设置（`ActionType.SYSTEM_SETTING`）

- **代码**：[SystemSettingAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/SystemSettingAction.java)（卡片类型：NormalActionCard）
- **用途**：写一个系统设置项（屏幕亮度、屏幕超时、动画缩放、勿扰、飞行模式、默认输入法等 20 项）。写入通道可选自动（API 优先、失败回退 Shell）/系统 API/Shell（root/Shizuku）；System 项需 WRITE_SETTINGS，Global/Secure 项需 WRITE_SECURE_SETTINGS。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 设置项（输入，单选，不可连线）：要写的系统设置项，只能手动从列表选择。
  - 设置值（输入，文本）：要写入的值，按设置项类型解析为整数/浮点/文本。
  - 写入通道（输入，单选，隐藏，不可连线）：自动/系统 API/Shell（root/Shizuku），只能手动选择。
- **示例**：设置项选屏幕亮度、设置值填 128、通道选自动，执行后写入亮度（无 API 权限时自动回退 Shell）。

### 通知回复（`ActionType.NOTIFICATION_REPLY`）

- **代码**：[NotificationReplyAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/NotificationReplyAction.java)（卡片类型：NormalActionCard）
- **用途**：对指定应用当前第一条可回复通知发送回复文本。需要通知使用权，未开启时记日志并继续。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 应用包名（输入，文本）：目标应用包名。
  - 回复内容（输入，文本）：回复文本。
- **示例**：应用包名填 `com.tencent.mm`、回复内容填「收到」，执行后回复微信第一条可回复通知。

### 通知按钮（`ActionType.NOTIFICATION_BUTTON`）

- **代码**：[NotificationButtonAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/NotificationButtonAction.java)（卡片类型：NormalActionCard）
- **用途**：点击指定应用当前第一条通知上的第 N 个按钮（0 起）。需要通知使用权，未开启时记日志并继续。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 应用包名（输入，文本）：目标应用包名。
  - 按钮序号（输入，整数）：通知上的按钮序号，从 0 开始。
- **示例**：应用包名填 `com.tencent.mm`、按钮序号填 0，执行后点击微信第一条通知的第一个按钮。

### 清除通知（`ActionType.NOTIFICATION_CLEAR`）

- **代码**：[NotificationClearAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/system/NotificationClearAction.java)（卡片类型：NormalActionCard）
- **用途**：清除指定应用的通知，包名为空清除全部。需要通知使用权，未开启时记日志并继续。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 应用包名（输入，文本）：要清除通知的应用包名；留空清除全部通知。
- **示例**：应用包名留空，执行后清空通知栏所有通知。

### 云端 LLM（`ActionType.LLM_QUERY`）

- **代码**：[LlmQueryAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/ai/LlmQueryAction.java)（卡片类型：NormalActionCard）
- **用途**：按 OpenAI 兼容协议向大模型提问，覆盖问答/总结/润色/重写/翻译等场景（baseUrl/model/apiKey 在设置页配置）。后台请求并挂起任务线程等待完成，请求失败时输出空文本并记错误日志。
- **针脚**：
  - 执行（输入，执行）：流程控制信号，收到后触发本动作。
  - 执行（输出，执行）：动作执行完成后沿此针脚继续后续动作。
  - 提示词（输入，文本）：发给模型的问题或指令。
  - 系统提示词（输入，文本，隐藏）：system 角色的预设文本。
  - 输出文本（输出，文本）：模型回复的文本。
- **示例**：提示词填「把下面的句子翻译成英文：你好」，执行后输出文本为翻译结果（需在设置页配置 baseUrl/model/apiKey）。
