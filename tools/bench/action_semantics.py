"""R16 的逐卡源码核实。人工核对的业务分组与机器校验的调用点、清单声明分开记录。"""
import hashlib
import re
from xml.etree import ElementTree

import engine_matrix


# 每张卡只归一个主要行为。可叠加的授权、回调与取消路径由后面的证据表描述。
# 新枚举必须先审查，不能因为同属某个选择器分组而自动继承相同权限。
BEHAVIOR = [
    ("手动启动，读取活动应用信息", "MANUAL_START"),
    ("依据窗口、包名或小窗事件触发任务", "APPLICATION_START APPLICATION_QUIT_START APPLICATION_FREEFORM_START"),
    ("定时入口，检查注册和后续调度", "TIME_START COUNTDOWN_START SUNRISE_SUNSET_START CRON_TRIGGER"),
    ("通知事件按通知内容过滤并触发", "NOTIFICATION_START"),
    ("系统状态或应用安装事件触发", "NETWORK_START BATTERY_START SCREEN_START BLUETOOTH_START APPLICATION_INSTALLED_START"),
    ("传感器、翻转或输入事件触发", "SENSOR_START INVERT_START VOLUME_KEY_START MEDIA_BUTTON_START GAMEPAD_START"),
    ("接收分享、外部启动参数或注册广播", "RECEIVED_SHARE_START OUT_CALL_START BROADCAST_START"),
    ("端口监听和收包触发", "UDP_RECEIVE_START HTTP_SERVER_START"),
    ("变量变更投递触发", "VARIABLE_CHANGE_START"),
    ("轮询系统日志并按内容触发", "LOGCAT_START"),
    ("进入已有分支，沿用父任务的运行作用域", "INNER_START"),
    ("子任务调用、参数绑定或出口回传", "CUSTOM_START CUSTOM_END EXECUTE_TASK"),
    ("读取局部或全局变量的运行值", "GET_VARIABLE"),
    ("写入运行值和发送通知，可选保存变量", "SET_VARIABLE GET_OR_SET_VARIABLE"),
    ("停止本任务、指定任务或全部任务", "STOP_TASK"),
    ("改写任务启用状态并刷新手动入口", "SWITCH_TASK"),
    ("读取运行任务状态", "IS_TASK_RUNNING GET_ALL_RUNNING_TASK"),
    ("条件或循环选择执行出口", "IF_LOGIC WAIT_IF_LOGIC SWITCH_LOGIC FOR_LOGIC WHILE_LOGIC SEQUENCE_LOGIC"),
    ("抽取出口，允许按配置重复", "RANDOM_LOGIC"),
    ("执行分支或操作并发句柄", "PARALLEL_LOGIC ASYNC AWAIT_ASYNC CANCEL_ASYNC"),
    ("注册事件并等待无障碍树匹配", "WAIT_NODE"),
    ("运行脚本，按内容调用宿主 API", "SCRIPT"),
    ("显示选择或输入窗口，等待交互结果", "CHOICE_LOGIC SELECTION_DIALOG LIST_CHOICE PICK_AREA PICK_NODE"),
    ("等待输入结果，可选回写任务配置", "INPUT_CONFIG"),
    ("等待随机时间范围或固定时长", "DELAY"),
    ("采样和比较连续帧并释放订阅", "WAIT_SCREEN_CHANGE"),
    ("写运行日志，可选浮窗提示", "LOG"),
    ("显示、标记或关闭悬浮内容", "STICK CLOSE_STICK MARK_AREA"),
    ("仅画布备注，无业务入口", "SHOW_TEXT"),
    ("操作进程内命名互斥锁", "MUTEX_LOCK MUTEX_UNLOCK"),
    ("更新进程内命名原子计数器", "ATOMIC_ADD"),
    ("注册传感器并等待采样，注销监听", "SENSOR_WATCH"),
    ("执行命令，流式分支可发事件", "SHELL"),
    ("构造分享意图，可写缓存文件", "SHARE_TO"),
    ("全局按键或指定屏幕按键注入", "SYSTEM_KEY"),
    ("向指定目标提交手柄输入", "SEND_GAMEPAD_INPUT"),
    ("唤醒或请求锁屏", "SWITCH_SCREEN"),
    ("命令或无障碍分支请求息屏", "SCREEN_OFF"),
    ("读取系统状态、事件缓存或音量", "GET_SCREEN_STATUS INVERT_STATE GET_BATTERY_STATUS GET_VOLUME"),
    ("启动或停止录屏服务", "SWITCH_CAPTURE"),
    ("读取录屏服务状态", "CHECK_CAPTURE_READY"),
    ("按配置读取时钟或转换时间戳", "GET_CURRENT_DATE GET_CURRENT_TIME"),
    ("修改音量", "SET_VOLUME"),
    ("系统 API 或命令写设置", "SYSTEM_SETTING"),
    ("启动应用或跳转到目标页面", "OPEN_APP OPEN_URI_SCHEME OPEN_SHORTCUT"),
    ("读取当前应用或等待窗口匹配", "GET_CURRENT_APPLICATION WAIT_IN_APPLICATION WAIT_FREEFORM"),
    ("应用对象转换或匹配", "CHECK_IN_APPLICATION STRING_TO_APP"),
    ("移动、启动或接管屏幕任务", "MOVE_APP_DISPLAY CAST_APP HOME_TAKEOVER"),
    ("播放、停止声音或请求朗读", "PLAY_RINGTONE STOP_RINGTONE TEXT_TO_SPEECH"),
    ("触发振动", "VIBRATE"),
    ("创建通知渠道和发送通知", "SEND_NOTIFICATION"),
    ("向目标包或全局发送广播", "SEND_BROADCAST"),
    ("投递系统 Toast", "SEND_TOAST"),
    ("操作外部通知的回复、按钮或移除", "NOTIFICATION_REPLY NOTIFICATION_BUTTON NOTIFICATION_CLEAR"),
    ("写剪贴板，图像路径可写本地文件", "WRITE_TO_CLIPBOARD"),
    ("创建焦点窗口并读取剪贴板", "READ_FROM_CLIPBOARD"),
    ("读取缓存的网络或蓝牙状态", "GET_NETWORK_STATUS GET_WIFI_INFO GET_BLUETOOTH_DEVICES"),
    ("请求特权服务切换连接", "CONNECT_WIFI CONNECT_BLUETOOTH"),
    ("HTTP 请求，可上传本地文件或下载至缓存", "HTTP_REQUEST"),
    ("读取选定配置并提交模型请求", "LLM_QUERY"),
    ("发送 UDP 数据报", "UDP_SEND"),
    ("响应当前待处理 HTTP 请求", "HTTP_SERVER_RESPONSE"),
    ("建立、发送、接收或关闭 WebSocket", "WS_CONNECT WS_SEND WS_RECEIVE WS_CLOSE"),
    ("数值求值、比较和范围转换", "NUMBER_ADD NUMBER_SUB NUMBER_MUL NUMBER_DIV NUMBER_MOD NUMBER_ABS "
     "NUMBER_GREATER NUMBER_TO_INT CHECK_NUMBER_IN_VALUE_AREA NUMBER_TO_VALUE_AREA MATH_EXPRESSION"),
    ("读取随机源并生成数值或坐标", "NUMBER_RANDOM GET_AREA_RANDOM"),
    ("布尔计算", "BOOLEAN_AND BOOLEAN_NOT"),
    ("文本、编码、正则或 JSON 转换", "STRING_FROM_OBJECT STRING_TO_NUMBER STRING_APPEND STRING_SUBSTRING "
     "STRING_REGEX STRING_SPLIT STRING_EQUAL STRING_REPLACE PARSE_JSON STRING_ENCODE STRING_DECODE "
     "STRING_ENCRYPT CRYPTO STRING_TO_SINGLE_SELECT"),
    ("读取输入图片及选定模型，返回识别结果", "GET_OCR_TEXT FIND_OCR_TEXT IS_OCR_TEXT_EXIST"),
    ("读取窗口树，按质量和配置决定是否截屏识别", "READ_SCREEN_TEXT"),
    ("录音权限检查和语音识别回调", "SPEECH_RECOGNIZE"),
    ("查找窗口或读取窗口树", "FIND_NODE IS_NODE_EXIST GET_WINDOWS GET_VIEW_TEXT EXPORT_UI_TREE"),
    ("读取传入的无障碍节点、父子关系或有效性", "GET_NODE_INFO GET_NODE_CHILDREN GET_NODE_PARENT CHECK_NODE_VALID"),
    ("节点操作或坐标触摸", "NODE_TOUCH TOUCH_NODE_FIND"),
    ("编辑或粘贴文本，按分支访问剪贴板", "EDITTEXT_INPUT EDITTEXT_PASTE"),
    ("滚动容器并读取窗口指纹", "SCROLL_CONTAINER"),
    ("采集并裁剪截图", "GET_IMAGE"),
    ("图像、二维码或颜色局部转换", "LOAD_IMAGE CROP_IMAGE RESIZE_IMAGE CREATE_QRCODE PARSE_QRCODE COLOR_EQUAL"),
    ("保存相册图片，可设置定时删除", "SAVE_IMAGE"),
    ("图像匹配，按来源选择传入图片或屏幕帧", "FIND_IMAGE FIND_IMAGES IS_IMAGE_EXIST FIND_IMAGE_BATCH"),
    ("在图片或屏幕帧上识别目标、条码或颜色", "YOLO_DETECT PARSE_BARCODE GET_COLOR FIND_COLORS FIND_MULTI_COLORS IS_COLOR_EXIST"),
    ("识别后按分支注入触摸", "TOUCH_IMAGE TOUCH_COLOR"),
    ("位置、区域或手势数据转换", "AREA_TO_INT AREA_FROM_INT AREA_OFFSET CHECK_AREA_CONTAIN_POS "
     "CHECK_AREA_RELATION GET_AREA_INTERSECTION GET_AREA_CENTER POINT_FROM_INT POINT_TO_INT POINT_OFFSET "
     "POINT_TO_TOUCH POINTS_TO_TOUCH"),
    ("提交实际手势或触摸", "TOUCH TOUCH_POINT GESTURE MULTI_TOUCH_GESTURE"),
    ("创建列表或字典，并按动态顺序填充", "LIST_MAKE MAP_MAKE LIST_APPEND MAP_APPEND"),
    ("原位修改传入的集合，其他引用可见", "LIST_ADD LIST_SET LIST_REMOVE LIST_REMOVE_OBJECT LIST_CLEAR "
     "LIST_SORT LIST_REVERSE MAP_SET MAP_REMOVE MAP_CLEAR"),
    ("读取集合内容或元数据", "LIST_SIZE LIST_IS_EMPTY LIST_CONTAIN LIST_GET LIST_INDEX_OF MAP_SIZE "
     "MAP_IS_EMPTY MAP_CONTAIN_KEY MAP_CONTAIN_VALUE MAP_GET"),
    ("提取列表、键或值集合", "LIST_SUBLIST MAP_KEYS MAP_VALUES"),
    ("遍历集合并多次派发循环体", "LIST_FOREACH MAP_FOREACH"),
    ("读取文件、行或目录信息", "READ_FILE FILE_EXISTS LIST_DIR READ_FILE_LINE READ_ALL_FILE_LINES"),
    ("写入、删除、复制、创建或解压文件", "WRITE_FILE WRITE_FILE_LINE DELETE_FILE COPY_FILE CREATE_FILE ZIP_ARCHIVE"),
]


# 证据格式为 Java 文件名和文件中必须存在的代码片段，按源码逐项给出行号。
# 清单中的权限为相关声明，授权是否实际需要取决于具体分支、SDK、目标及系统状态。
# 参数依次为访问路径、辅助类依据、声明名、线程/等待、未决事项。
PROFILES = {
    "owner": ("运行服务提交到任务池，直接调用沿当前线程。Java 在执行进度和求值完成时检查暂停，出口检查中断",
              "MainAccessibilityService:ThreadUtil.submitTask ThreadUtil:taskService.submit "
              "Action:runnable.addExecuteProgress,runnable.addCalculateProgress,runnable.isCurrentInterrupt "
              "TaskRunnable:checkStatus(),stopSignal.complete,notifyAll(),f.cancel,startAction.stop(this) "
              "StartAction:getPinValue(runnable",
              "BIND_ACCESSIBILITY_SERVICE", "当前任务线程", ""),
    "pull": ("输出按需重置和计算。输入沿连线递归，列表与字典传引用，其余走值对象的 copy",
             "Action:resetReturnValue(runnable,runnable.resolveLink,instanceof~PinList,instanceof~PinMap,value.copy()",
             "", "", ""),
    "session": ("引擎仅在首个业务前选择整图回退路径", "EngineSession:JAVA_FALLBACK,recordExecutionPath Task:EngineSession.open",
                "", "", ""),
    "dispatch": ("Java 适配器在提交前登记，核对回执后再推进",
                 "BusinessAction:run.beginBusiness,request.complete,run.consumeBusiness,run.finishBusiness "
                 "TaskRunnable:beginBusiness,consumeBusiness,finishBusiness", "", "调用线程", "inflight"),
    "trigger": ("启动选择与任务执行分开，服务根据事件或外部入口选择任务", "TaskInfoSummary:service.runTask",
                "", "事件源与运行线程分离", "delivery"),
    "timed": ("闹钟调度，按系统能力选择精确或非精确路径", "MainAccessibilityService:ScheduleManager.schedule "
              "ScheduleManager:canScheduleExactAlarms,setAndAllowWhileIdle InstantActivity:service.runTask",
              "SCHEDULE_EXACT_ALARM", "闹钟回调", "grant delivery"),
    "intent": ("外部参数按任务及动作标识解析，检查启用状态", "InstantActivity:copy.getAction(actionId),service.runTask", "", "", "delivery"),
    "window": ("前台应用与窗口事件缓存", "TaskInfoSummary:getPackageActivity,ApplicationStartAction.class", "", "", "delivery"),
    "packages": ("应用列表和包可见性依设备设置", "TaskInfoSummary:getAppInfo", "QUERY_ALL_PACKAGES GET_INSTALLED_APPS", "", "grant"),
    "power": ("电量广播更新事件缓存", "SystemEventReceiver:setBatteryInfo TaskInfoSummary:BatteryStartAction.class", "", "", "delivery"),
    "screen": ("根据电源和锁屏状态取值", "AppUtil:getPhoneState,isInteractive TaskInfoSummary:onPhoneStateChanged SystemEventReceiver:onPhoneStateChanged", "", "", "delivery"),
    "network": ("由系统网络回调更新网络状态缓存", "SystemEventReceiver:setNetworkState TaskInfoSummary:NetworkStartAction.class",
                "ACCESS_NETWORK_STATE", "网络状态回调", "delivery"),
    "wifi": ("SSID 等信息由网络回调填充，受授权和系统脱敏影响", "SystemEventReceiver:setWifiInfo AppUtil:getWifiInfo "
             "BaseActivity:ACCESS_FINE_LOCATION", "ACCESS_WIFI_STATE ACCESS_FINE_LOCATION NEARBY_WIFI_DEVICES", "", "grant"),
    "bluetooth": ("蓝牙连接广播提供地址和名称", "SystemEventReceiver:BluetoothDevice.ACTION_ACL_CONNECTED,addBluetoothInfo "
                  "BaseActivity:BLUETOOTH_CONNECT", "BLUETOOTH BLUETOOTH_CONNECT", "蓝牙广播", "grant delivery"),
    "monitor": ("监测服务汇总传感器、媒体键和包变化事件", "MonitorService:Looper.getMainLooper(),handler.post",
                "", "监测服务向主线程投递", "delivery"),
    "sensor": ("传感器注册与注销", "SensorWaitManager:manager.registerListener,manager.unregisterListener",
               "", "传感器回调", "hardware"),
    "volumeKey": ("无障碍按键回调延后投递", "MainAccessibilityService:setVolumeKeyInfo", "", "延后回调", "delivery"),
    "gamepad": ("手柄输入投递至任务事件缓存", "GamepadInputManager:setGamepadInfo", "", "", "hardware"),
    "receiver": ("动态注册外部广播", "MainAccessibilityService:ContextCompat.registerReceiver,RECEIVER_EXPORTED", "", "广播接收回调", "delivery"),
    "notification": ("系统通知监听服务", "NotificationService:onNotificationPosted,setNotification,isEnabled",
                     "BIND_NOTIFICATION_LISTENER_SERVICE", "系统通知回调或服务调用", "grant delivery"),
    "notify": ("Android 13 起在校验时提示通知权限，实际发布及点击分发取决于系统状态",
               "SendNotificationAction:POST_NOTIFICATIONS,checkSelfPermission,notificationManager.notify",
               "POST_NOTIFICATIONS", "", "grant delivery"),
    "udpListener": ("UDP 监听服务把内容投递到主线程", "UdpReceiverService:Looper.getMainLooper(),setUdpInfo",
                    "INTERNET", "收包线程转主线程", "delivery"),
    "httpListener": ("端口监听、挂起请求和响应", "HttpServerService:startAcceptThread,handler.post,setHttpServerInfo",
                     "INTERNET", "监听线程和事件处理器", "delivery"),
    "logcat": ("特权日志采集", "LogcatService:SuperUser.getInstance(),runCommand,handler.post,setLogcatInfo",
               "", "轮询线程转事件处理器", "grant delivery"),
    "varEvent": ("变量变更消息投递", "VariableChangeBus:Looper.getMainLooper(),handler.post TaskInfoSummary:setVariableChangeInfo",
                 "", "主线程接收消息", "delivery"),
    "scope": ("变量解析和运行时存储", "Task:upFindVariable Variable:getSaveValue", "", "", "scope"),
    "nested": ("按 UID 绑定子任务参数和返回值", "Task:pushStack,popStack,setParams ExecuteTaskAction:arguments,setParams "
               "CustomEndAction:stopCurrent", "", "同一调用栈", "scope"),
    "branch": ("通过服务提交分支", "MainAccessibilityService:ThreadUtil.submitTask ThreadUtil:taskService.submit",
               "", "父任务和分支分别调度", "race"),
    "async": ("异步句柄的等待、取消或释放", "AsyncUtil:awaitAll,cancelAll,runnable.stop()", "", "", "race"),
    "mutex": ("进程内命名锁和原子计数器", "MutexUtil:getLock,getCounter,releaseAll", "", "", "race"),
    "script": ("脚本可委托变量保存、任务启动、网络和节点查询，实际调用由脚本决定", "ScriptEngineHost:observeInstructionCount,watcher.stopped "
               "ScriptApi:setVariable,service.runTask,httpGet,queryNodesByText", "INTERNET", "脚本宿主按指令检查停止和时限，任务启动经主线程", "dynamic scope inflight delivery"),
    "elevated": ("按配置选择 Root 或 Shizuku 通道", "SuperUser:ShizukuSuperUser.class,RootSuperUser.class",
                 "ACCESS_SUPERUSER", "特权服务或命令通道", "grant inflight"),
    "display": ("虚拟屏路径依赖特权显示服务，主屏分支另判", "DisplayCapability:SuperUser.getInstance().getDisplayService "
                "TaskRunnable:requireDisplay(),stopForDisplayLoss", "", "显示服务边界", "grant hardware"),
    "overlay": ("悬浮组件按实际上下文选择无障碍或应用窗口", "FloatWindowHelper:TYPE_ACCESSIBILITY_OVERLAY,"
                "TYPE_APPLICATION_OVERLAY,manager.addView", "SYSTEM_ALERT_WINDOW", "窗口管理及 UI 回调", "grant delivery"),
    "capture": ("屏幕帧来源可为无障碍截图、录屏或虚拟屏。已有图片分支可绕过采集",
                "TaskRunnable:requireDisplay(),tryGetScreenFrame,acquireVisionFrame MainAccessibilityService:takeScreenshot,"
                "ThreadUtil.getExecutorService(),captureBinder.getScreenShot DisplaySession:awaitTaskFrame",
                "FOREGROUND_SERVICE_MEDIA_PROJECTION", "按来源同步取帧或等待截图回调", "grant hardware inflight"),
    "projection": ("录屏绑定与授权回调", "MainAccessibilityService:startCapture,bindService,callCaptureCallback",
                   "FOREGROUND_SERVICE_MEDIA_PROJECTION", "服务连接回调", "grant delivery"),
    "node": ("节点来自无障碍窗口或已传入对象，可能为冻结快照", "NodeInfo:AppUtil.getWindows,AppUtil.getActiveWindow "
             "AppUtil:service.getWindows()", "", "", "hardware"),
    "gesture": ("按屏幕选择无障碍或虚拟屏手势路径", "GesturePacing:runnable.playDisplayGesture,runnable.isCurrentInterrupt "
                "MainAccessibilityService:dispatchGesture", "", "手势回调或显示服务", "hardware inflight"),
    "eventWait": ("节点事件订阅按截止时间与中断信号退出", "EventWaiter:interrupted.getAsBoolean(),deadline",
                  "", "事件唤醒或超时", "delivery"),
    "model": ("读取模型并调用具体模型实现", "LiteRTModel:execute(", "", "", "backend"),
    "settings": ("仅系统 API 检查 System 或 Secure/Global 写权限，Shell 要求已就绪的特权服务",
                 "SystemSettingAction:SystemSettingWriter.submit,System.canWrite,WRITE_SECURE_SETTINGS,checkSelfPermission,"
                 "Settings.System.put,Settings.Global.put,Settings.Secure.put,user.isValid(),user::runCommand "
                 "SystemSettingWriter:channel~!=~SystemSettingAction.CHANNEL_SHELL,channel~==~SystemSettingAction.CHANNEL_API,"
                 "Status.DENIED,Status.INVALID,Status.REJECTED,Status.UNKNOWN,stopped.getAsBoolean(),backend.canWrite,"
                 "backend.put,backend.shell(),command.apply,value.replace",
                 "WRITE_SETTINGS WRITE_SECURE_SETTINGS", "", "grant inflight"),
    "wake": ("唤醒锁有获取期限", "AppUtil:wakeLock.acquire", "WAKE_LOCK", "", "grant"),
    "vibrate": ("通过无障碍服务访问振动器", "MainAccessibilityService:vibrator.vibrate", "VIBRATE", "", "hardware"),
    "tts": ("调用设备 TTS 服务", "MainAccessibilityService:tts.speak", "", "朗读结果回调", "delivery"),
    "speech": ("检查麦克风权限并创建识别器", "SpeechRecognizeAction:RECORD_AUDIO,SpeechRecognizer.createSpeechRecognizer",
               "RECORD_AUDIO", "主线程发起识别并接收回调", "grant backend"),
    "clipboard": ("经系统剪贴板读写文本或图片", "AppUtil:clipboard.setPrimaryClip,readFromClipboard", "", "", "grant"),
    "clipFocus": ("借焦点窗口读取系统剪贴板", "ReadClipboardFloatView:viewParent.post,AppUtil.readFromClipboard", "", "窗口线程投递", "delivery"),
    "file": ("本地路径受目录范围及系统存储模型约束，应用私有文件可不需要外部授权",
             "AppUtil:Environment.isExternalStorageManager", "MANAGE_EXTERNAL_STORAGE", "", "grant inflight"),
    "mediaStore": ("通过系统媒体库保存图片", "AppUtil:writePictureImage,MediaStore.Images.Media", "", "", "grant inflight"),
    "io": ("工作池执行，结果交回等待方", "ThreadUtil:executorService.execute TaskRunnable:await(long,resume()",
           "INTERNET", "ThreadUtil 通用工作池", "inflight"),
    "requestWait": ("异步 HTTP 提交后按请求身份等待回执，停止时取消外部调用，已送达的副作用不可撤回",
                    "BusinessAction:run.prepareBusiness,call.dispatch "
                    "BusinessCall:request.await(),run.consumeBusiness,run.finishBusiness "
                    "HttpRequestAction:control.cancel(),worker.cancel(true)", "", "任务线程等待，网络线程回执", "inflight"),
    "http": ("HTTP 业务调用底层客户端", "HttpUtil:httpClient.newCall", "INTERNET", "", "delivery"),
    "websocket": ("连接对象和回调，按运行标识隔离", "WebSocketUtil:newWebSocket,onMessage,socket.close",
                  "INTERNET", "套接字回调与任务线程", "delivery"),
    "sender": ("请求 Android 分发意图或广播，接收方及其授权由系统决定",
               "ShareToAction:context.startActivity SendBroadcastAction:context.sendBroadcast AppUtil:gotoScheme "
               "TaskRunnable:openAppOnCurrentDisplay", "", "系统分发", "grant delivery"),
    "audio": ("读取、修改音量或使用服务播放声音", "GetVolumeAction:audioManager.getStreamVolume "
              "SetVolumeAction:audioManager.setStreamVolume MainAccessibilityService:playSound,stopSound",
              "", "", "hardware"),
    "privilegedClipboard": ("虚拟屏输入路径可经显示服务临时修改剪贴板",
                            "EditTextInputAction:displayService.getClipboardText,displayService.setClipboardText",
                            "", "显示服务边界", "grant inflight"),
    "taskState": ("读取或改变运行中任务与存档任务的状态",
                  "MainAccessibilityService:stopTask,getRunningTask,isTaskRunning TaskInfoSummary:tryShowManualPlayView",
                  "", "", "race"),
    "message": ("通过消息队列发送到主线程", "SendToastAction:Looper.getMainLooper(),Toast.makeText", "",
                "主线程 Handler", "delivery"),
    "pause": ("等待时进入任务暂停检查，停止会设置中断并唤醒", "TaskRunnable:checkStatus(),notifyAll(),stopSignal.complete", "", "", "inflight"),
}

# 间接路径先查当前卡上的实际调用。事件生产者和屏幕来源等跨边界关系单列。
BINDINGS = {
    "timed": "TIME_START COUNTDOWN_START SUNRISE_SUNSET_START CRON_TRIGGER",
    "intent": "OUT_CALL_START",
    "window": "MANUAL_START APPLICATION_START APPLICATION_QUIT_START APPLICATION_FREEFORM_START "
              "GET_CURRENT_APPLICATION WAIT_IN_APPLICATION",
    "packages": "GET_CURRENT_APPLICATION OPEN_APP",
    "power": "BATTERY_START GET_BATTERY_STATUS",
    "screen": "SCREEN_START GET_SCREEN_STATUS",
    "network": "NETWORK_START GET_NETWORK_STATUS",
    "wifi": "NETWORK_START GET_WIFI_INFO",
    "bluetooth": "BLUETOOTH_START GET_BLUETOOTH_DEVICES",
    "monitor": "SENSOR_START MEDIA_BUTTON_START APPLICATION_INSTALLED_START INVERT_START INVERT_STATE",
    "volumeKey": "VOLUME_KEY_START",
    "gamepad": "GAMEPAD_START",
    "receiver": "BROADCAST_START",
    "notification": "NOTIFICATION_START NOTIFICATION_REPLY NOTIFICATION_BUTTON NOTIFICATION_CLEAR",
    "udpListener": "UDP_RECEIVE_START",
    "requestWait": "HTTP_REQUEST",
    "httpListener": "HTTP_SERVER_START HTTP_SERVER_RESPONSE",
    "logcat": "LOGCAT_START",
    "varEvent": "VARIABLE_CHANGE_START",
    "nested": "CUSTOM_START CUSTOM_END EXECUTE_TASK",
    "scope": "GET_VARIABLE GET_OR_SET_VARIABLE SET_VARIABLE",
    "mutex": "ATOMIC_ADD MUTEX_LOCK MUTEX_UNLOCK",
    "branch": "INNER_START",
    "async": "ASYNC AWAIT_ASYNC CANCEL_ASYNC",
    "display": "HOME_TAKEOVER MOVE_APP_DISPLAY",
    "node": "GET_NODE_INFO GET_NODE_CHILDREN GET_NODE_PARENT CHECK_NODE_VALID NODE_TOUCH PICK_NODE WAIT_NODE SCROLL_CONTAINER",
    "taskState": "STOP_TASK IS_TASK_RUNNING GET_ALL_RUNNING_TASK SWITCH_TASK",
    "audio": "PLAY_RINGTONE STOP_RINGTONE GET_VOLUME SET_VOLUME",
    "message": "SEND_TOAST",
    "sender": "SHARE_TO SEND_BROADCAST OPEN_APP OPEN_URI_SCHEME OPEN_SHORTCUT",
    "file": "READ_FILE WRITE_FILE FILE_EXISTS DELETE_FILE LIST_DIR COPY_FILE READ_FILE_LINE READ_ALL_FILE_LINES "
            "WRITE_FILE_LINE CREATE_FILE ZIP_ARCHIVE HTTP_REQUEST",
    "overlay": "READ_FROM_CLIPBOARD PICK_AREA PICK_NODE",
    "projection": "SWITCH_CAPTURE CHECK_CAPTURE_READY",
    "clipboard": "READ_FROM_CLIPBOARD",
}

# 只搜索掩去注释和字符串后的类体。选择项是可能的分支，不能推断每次都执行。
VIA = {
    "sensor": r"SensorWaitManager\.register",
    "notify": r"Manifest\.permission\.POST_NOTIFICATIONS",
    "varEvent": r"VariableChangeBus\.notify",
    "branch": r"service\.runTask",
    "script": r"ScriptEngineHost\.executeFunction",
    "elevated": r"\b(?:superUser|SuperUser|\.runCommand)\b",
    "display": r"\b(?:DisplayCapability|requireDisplay|openAppOnCurrentDisplay|transitionToVirtualDisplay|playDisplayGesture)\b",
    "overlay": r"\b(?:\w*FloatView|FloatWindow|AreaPicker|NodePicker|InputConfigActionFloatCard)\.",
    "capture": r"\b(?:tryGetScreenShot|tryGetScreenFrame|acquireVisionFrame)\(",
    "node": r"(?:NodeInfo|AppUtil)\.(?:getWindows|getActiveWindow)",
    "gesture": r"\b(?:GesturePacing\.(?:press|playPath)|playDisplayGesture)\(",
    "eventWait": r"EventWaiter\.subscribe",
    "model": r"ModelSaver\.getInstance",
    "settings": r"System\.canWrite",
    "wake": r"AppUtil\.wakePhone",
    "vibrate": r"service\.vibrate",
    "tts": r"service\.speak",
    "speech": r"SpeechRecognizer\.createSpeechRecognizer",
    "privilegedClipboard": r"displayService\.setClipboardText",
    "clipboard": r"AppUtil\.(?:readFromClipboard|copyToClipboard)",
    "clipFocus": r"ReadClipboardFloatView\.getClipboardData",
    "mediaStore": r"AppUtil\.writePictureImage",
    "io": r"ThreadUtil\.execute",
    "http": r"HttpUtil\.(?:request|downloadToFile)",
    "websocket": r"WebSocketUtil\.",
    "pause": r"runnable\.(?:await|sleep)\(",
}

OPEN = {
    "grant": "授权、服务启用或路径可达性依系统和运行配置",
    "delivery": "事件、中间件或系统回调实际到达顺序",
    "inflight": "业务已开始后停止，外部结果及资源释放时机",
    "scope": "实际变量作用域、持久化目标、子图或对象共享关系",
    "race": "分支、等待和取消竞争的实际交错",
    "hardware": "厂商、传感器、屏幕及输入设备差异",
    "backend": "具体模型、识别服务和内部线程实现",
    "dynamic": "脚本或命令内容决定的能力和副作用",
    "links": "动态输入、连线对端或分支决定实际求值次数",
}

# 某些业务以工具类内部路径决定权限或线程。区分触发依赖和卡内的当前线程。
EXTRA = {
    "VARIABLE_CHANGE_START": "VariableChangeBus:handler.post",
    "MEDIA_BUTTON_START": "MonitorService:setMediaButtonInfo",
    "APPLICATION_INSTALLED_START": "MonitorService:setAppInstallInfo",
    "SENSOR_START": "MonitorService:setSensorInfo,registerListener",
    "INVERT_START": "MonitorService:updateInvertInfo",
    "INVERT_STATE": "MonitorService:updateInvertInfo",
    "BATTERY_START": "TaskInfoSummary:TRIGGER_DEBOUNCE_MS~=~300",
    "NETWORK_START": "TaskInfoSummary:TRIGGER_DEBOUNCE_MS~=~300",
    "SCRIPT": "ScriptApi:this(runnable,this.readOnly~=~readOnly",
    "NOTIFICATION_BUTTON": "NotificationService:clickButton,actionIntent.send",
    "NOTIFICATION_REPLY": "NotificationService:reply,actionIntent.send",
    "NOTIFICATION_CLEAR": "NotificationService:cancelNotification",
    "HOME_TAKEOVER": "AppTakeoverController:DisplayCapability.displayService,task.sleep",
    "MULTI_TOUCH_GESTURE": "MainAccessibilityService:dispatchGesture",
    "PLAY_RINGTONE": "MainAccessibilityService:playSound",
    "STOP_RINGTONE": "MainAccessibilityService:stopSound",
    "OPEN_URI_SCHEME": "AppUtil:gotoScheme,context.startActivity",
    "OPEN_SHORTCUT": "AppUtil:gotoScheme,context.startActivity",
    "OPEN_APP": "TaskRunnable:openAppOnCurrentDisplay",
    "MOVE_APP_DISPLAY": "TaskRunnable:moveAppToMainDisplay,moveAppToVirtualDisplay",
    "SWITCH_TASK": "TaskInfoSummary:tryShowManualPlayView",
    "STOP_TASK": "MainAccessibilityService:stopTask,stopAllTask",
    "AWAIT_ASYNC": "TaskRunnable:getDoneOrStopped AsyncUtil:awaitAll",
    "WAIT_NODE": "EventWaiter:interrupted.getAsBoolean NodeSearchUtil:fingerprint",
    "GET_CURRENT_APPLICATION": "TaskInfoSummary:getAppInfo",
    "SHARE_TO": "ShareToAction:AppUtil.writeCacheFile,context.startActivity",
    "SEND_BROADCAST": "SendBroadcastAction:context.sendBroadcast",
    "NUMBER_ADD": "DynamicNumberAction:RuntimeBindings.DYNAMIC_INPUT_CACHE,Double.isFinite",
    "NUMBER_MUL": "DynamicNumberAction:RuntimeBindings.DYNAMIC_INPUT_CACHE,Double.isFinite",
    "GET_VOLUME": "GetVolumeAction:audioManager.getStreamVolume",
    "SET_VOLUME": "SetVolumeAction:audioManager.setStreamVolume",
    "INPUT_CONFIG": "InputConfigAction:savePin,downFindTask",
    "SYSTEM_KEY": "SystemKeyAction:injectDisplayKey,performGlobalAction",
    "NODE_TOUCH": "NodeTouchAction:performAction",
    "WAIT_SCREEN_CHANGE": "WaitScreenChangeAction:addFrameConsumer,removeConsumer",
    "SENSOR_WATCH": "SensorWatchAction:SensorWaitManager.unregister",
    "SAVE_IMAGE": "MainAccessibilityService:addAlarm",
    "LOG": "TaskRunnable:addLog LogSaver:append",
}

ORDER = {
    "SYSTEM_SETTING": "先选项、再按需读取值，非空才取通道。1 仅 API、2 仅 Shell，其余优先 API。"
                      "自动模式仅在未授权、数值无法转换或 API 明确返回 false 时切换一次，结果未知不重放",
    "CHOICE_LOGIC": "先收集有效动态出口，再读超时和选定位置参数，按返回 ID 或默认出口派发",
    "INPUT_CONFIG": "逐项同步动态输入，读取超时和可选位置，结果确认后才读取是否保存",
    "NUMBER_ADD": "按动态顺序累加，有限无连线双精度常量可直接取值，其余走 getPinValue",
    "NUMBER_MUL": "按动态顺序相乘，有限无连线双精度常量可直接取值，其余走 getPinValue",
    "MATH_EXPRESSION": "先读表达式，按动态项声明变量并逐一取值，再求表达式",
    "STRING_APPEND": "按当前输入顺序求值并追加非空对象，跨过中间的结果针脚",
    "POINT_TO_TOUCH": "按动态组顺序逐对读取位置与时间",
    "LIST_MAKE": "清空结果后按动态顺序求值并追加，集合元素可能共享引用",
    "MAP_MAKE": "清空结果后按动态组先键后值逐对读取并写入结果字典",
    "IF_LOGIC": "读取条件一次，仅派发命中的出口",
    "SWITCH_LOGIC": "先读标志，按当前动态出口的本地值匹配，到首个命中为止",
    "SEQUENCE_LOGIC": "按当前动态出口顺序派发，逐次检查中断及当前入口，再走完成出口",
    "RANDOM_LOGIC": "先读次数和重复开关，逐次随机选出口，非重复时仅修改本轮列表副本",
    "BOOLEAN_AND": "先读本地模式及短路开关，逐项求值，与遇假、或遇真且启用短路时结束",
    "WAIT_IF_LOGIC": "超时和间隔各读一次，每次 find 重新读取条件",
    "LIST_FOREACH": "入口读取列表，按原顺序写出元素和从 1 起的下标，循环体可跳出",
    "MAP_FOREACH": "入口读取字典，按 entrySet 迭代键值并派发循环体，可跳出",
    "LIST_SORT": "比较器每次复制比较元素，派发比较出口后读取比较结果，次数由排序决定",
    "LIST_SUBLIST": "读取源及区间，提取子列表并逐项复制",
    "MAP_KEYS": "创建独立列表，加入原字典的键对象",
    "MAP_VALUES": "创建独立列表，加入原字典的值对象",
    "LIST_APPEND": "按动态顺序取列表并逐个 addAll，新容器中的元素可共享",
    "MAP_APPEND": "按动态顺序取字典并逐个 putAll，后项可覆盖同键",
    "GET_OR_SET_VARIABLE": "执行入口求值写入并通知，计算入口按作用域读取运行值",
    "FOR_LOGIC": "主入口读取起止和步长，跳出入口只设置标记",
    "WHILE_LOGIC": "主入口读取条件，分支执行后重读，跳出入口只设置标记",
    "INNER_START": "执行父分支给定的起点",
    "SHOW_TEXT": "无执行或数据针脚",
    "GET_VARIABLE": "计算时向上查找局部变量，再查全局存储",
    "SET_VARIABLE": "先解析变量，存在时读取入参，写运行值并投递通知，再判断是否持久化",
    "CUSTOM_START": "先按 UID 绑定参数，再按执行输入 UID 选择出口",
    "CUSTOM_END": "按动态顺序读取非执行输入并按 UID 返回，只停止当前帧",
    "EXECUTE_TASK": "首次按子任务同步，再按动态顺序读入参，返回按 UID 选择出口，实时模式按需执行",
    "PARALLEL_LOGIC": "按出口次序提交分支，等待完成或超时，提交顺序不保证完成顺序",
    "APPLICATION_START": "先由 ready 筛选，执行时读取包和活动信息，进度处可因离开应用停止",
    "SHELL": "普通命令和流式分支分别等待，流式分支轮询停止与超时",
    "SCRIPT": "按配置执行脚本，宿主指令观察器检查截止时间和停止条件",
}


def index_behavior(entries):
    """只接受恰好核实一次的枚举集，注册漂移时拒绝静默沿用旧分类。"""
    result = {}
    for effect, keys in BEHAVIOR:
        for key in keys.split():
            if key in result:
                raise ValueError("重复的业务分类 " + key)
            result[key] = effect
    if set(entries) != set(result):
        raise ValueError("业务分类与注册不符 " + str(sorted(set(entries) ^ set(result))))
    for keys in [*BINDINGS.values(), *EXTRA, *ORDER]:
        if not set(keys.split()) <= set(entries):
            raise ValueError("审查表含未知枚举 " + keys)
    return result


METHOD = re.compile(r"^    (?:@Override )?(?:(?:public|protected|private) )?\w[^\n{;=]+? (\w+)\(([^;{]*)\)\s*"
                    r"(?:throws [\w, ]+\s*)?\{(?=[^}\n]*\n)(.*?)^    \}", re.M | re.S)

# 系统设置的受控后端与 Android 后端共用一个接口，后者是匿名实现。
BACKEND_METHOD = re.compile(r"^        @Override public [^;{\n]+? (\w+)\(([^;{]*)\)\s*\{(.*?)^        \}", re.M | re.S)
DIRECT_GATE = re.compile(r"\b(?:SettingSaver\.PERMISSION_\w+|Manifest\.permission\.\w+|Settings\.System\.canWrite|"
                         r"NotificationService\.isEnabled|(?:superUser|SuperUser\.getInstance\(\)|user)\.isValid|"
                         r"checkSelfPermission)\b")


# 每一组为一个可复核的条件。方法内片段按源码顺序匹配，减号前缀表示该方法内不能出现此片段。
# 用 .method 指本动作，Class.method 指间接调用。仅对选定的直接权限、回调和求值路径给出约束。
CONDITIONS = {
    "HTTP_REQUEST": (
        "任务线程准备输入，工作线程只投递回执。仅成功消费类型匹配的结果才写针脚，超时或停止不重新派发",
        (".execute", "dispatch(runnable)", "-runnable.await"),
        ("BusinessCall.dispatch", "run.beginBusiness", "submit(request.key()", "request.await()",
         "run.consumeBusiness", "type.isInstance", "apply(type.cast", "cancel()", "run.finishBusiness")),
    "TIME_START COUNTDOWN_START SUNRISE_SUNSET_START CRON_TRIGGER": (
        "校验阶段报告精确闹钟权限错误。若进入调度，时间已过则跳过，Android 12 起无精确权限时调用非精确接口",
        (".check", "PERMISSION_EXACT_ALARM", "ResultType.ERROR"),
        ("ScheduleManager.schedule", "atMillis <= System.currentTimeMillis()", "Build.VERSION_CODES.S",
         "manager.canScheduleExactAlarms()", "manager.setAlarmClock", "manager.setAndAllowWhileIdle")),
    "BATTERY_START NETWORK_START": (
        "状态更新后检查服务和同类事件去抖，启用并满足 ready 才提交任务",
        ("TaskInfoSummary.tryStartActions", "!service.isEnabled()", "DEBOUNCED_TRIGGERS.contains", "isDebounced(clazz)",
         "startAction.isEnable()", "startAction.ready()", "service.runTask"),
        ("TaskInfoSummary.isDebounced", "triggerTimestamps.get", "now - last < TRIGGER_DEBOUNCE_MS", "triggerTimestamps.put")),
    "BATTERY_START": ("电量事件使用通用入口", ("TaskInfoSummary.setBatteryInfo", "tryStartActions(BatteryStartAction.class)")),
    "NETWORK_START": ("网络状态事件使用通用入口", ("TaskInfoSummary.setNetworkState", "tryStartActions(NetworkStartAction.class)")),
    "NOTIFICATION_START": (
        "通知事件使用专用入口，不走通用去抖。先按通知内容判断 ready，再缓存本次通知并提交任务",
        ("TaskInfoSummary.setNotification", "tryStartNotificationActions(notification)", "-tryStartActions("),
        ("TaskInfoSummary.tryStartNotificationActions", "!service.isEnabled()", "startAction.isEnable()",
         "startAction.ready(notification)", "notifications.put", "service.runTask", "-isDebounced(", "-tryStartActions(")),
    "SEND_NOTIFICATION": (
        "Android 13 起校验时检查通知权限并提示。执行路径直接请求发布，有点击连线才注册回调。点击时重查任务、动作及针脚并提交内部入口",
        (".check", "Build.VERSION_CODES.TIRAMISU", "POST_NOTIFICATIONS", "checkSelfPermission", "ResultType.WARNING"),
        (".execute", "executePin.getLinkedPin", "linkedPin != null", "PendingIntent.getActivity",
         "builder.setContentIntent", "notificationManager.notify", "-checkSelfPermission", "-POST_NOTIFICATIONS"),
        ("InstantActivity.doAction", "!service.isEnabled()", "getTask(taskId)", "copy.getAction(actionId)",
         "action.getPinById(pinId)", "new InnerStartAction(pin)", "service.runTask(task, innerStartAction)")),
    "NOTIFICATION_BUTTON NOTIFICATION_CLEAR NOTIFICATION_REPLY": (
        "先查通知监听服务，未启用时记录日志并继续，不读取包名及其上游连线",
        (".execute", "!NotificationService.isEnabled()", "runnable.addLog", "executeNext(runnable, outPin)",
         "return;", "getPinValue(runnable, packagePin)")),
    "NOTIFICATION_BUTTON": (
        "匹配通知并核对零起始下标，成功发送按钮意图后结束",
        (".execute", "NotificationService.clickButton"),
        ("NotificationService.clickButton", "index < 0", "matchPackage", "index >= notification.actions.length",
         "notification.actions[index]", "action.actionIntent.send", "return true")),
    "NOTIFICATION_REPLY": (
        "内容非空且匹配通知包含远程输入项才尝试回复，成功发送后结束",
        (".execute", "NotificationService.reply"),
        ("NotificationService.reply", "text.isEmpty()", "matchPackage", "action.getRemoteInputs().length == 0",
         "action.getRemoteInputs()[0]", "action.actionIntent.send", "return true")),
    "NOTIFICATION_CLEAR": (
        "包名为空会请求清除全部通知。指定包名只清除匹配项，服务返回成功不保证存在匹配项",
        (".execute", "NotificationService.clear"),
        ("NotificationService.clear", "packageName.isEmpty()", "service.cancelAllNotifications()", "packageName.equals",
         "service.cancelNotification", "return true")),
    "BLUETOOTH_START GET_BLUETOOTH_DEVICES": (
        "蓝牙授权在卡片检查时核对。事件和已连接设备列表由系统广播更新",
        (".check", "PERMISSION_BLUETOOTH", "ResultType.ERROR")),
    "BLUETOOTH_START": (
        "触发判断读取最近一次连接事件，按连接状态和设备地址或名称筛选",
        (".ready", "getBluetoothInfo()", "onlyConnectedPin", "deviceFilterPin", "bluetoothAddress()", "bluetoothName()",
         "-PERMISSION_BLUETOOTH")),
    "GET_BLUETOOTH_DEVICES": (
        "求值按缓存设备列表追加名称",
        (".calculate", "getBluetoothInfoList()", "devices.add", "device.bluetoothName()", "-PERMISSION_BLUETOOTH")),
    "GET_WIFI_INFO": (
        "定位授权在校验时检查。求值读缓存，缓存缺失时直接返回",
        (".check", "PERMISSION_LOCATION", "ResultType.ERROR"),
        (".calculate", "getWifiInfo()", "wifiInfo == null", "return;", "wifiInfo.wifiName()", "-PERMISSION_LOCATION")),
    "CONNECT_WIFI CONNECT_BLUETOOTH": (
        "校验时检查特权设置。运行时目标为空或特权服务无效走失败出口，连接结果成功才走正常出口",
        (".check", "PERMISSION_SUPER_USER", "ResultType.ERROR"),
        (".execute", "trim().isEmpty()", "executeNext(runnable, elsePin)", "!superUser.isValid()",
         "executeNext(runnable, elsePin)", "superUser.connect", "result.getResult()", "executeNext(runnable, outPin)")),
    "SHELL": (
        "特权服务不可用时请求初始化并走失败出口，不在本次执行内自动重试。可用时按流式开关选调用方式",
        (".check", "SuperUser.getInstance().isValid()", "ResultType.ERROR"),
        (".execute", "!superUser.isValid()", "superUser.init", "executeNext(runnable, elsePin)", "return;",
         "stream.getValue()", "runStream(", "superUser.runCommand(", "cmdResult.getResult()")),
    "LOGCAT_START": (
        "卡片校验特权状态，采集服务另在轮询时核实服务是否可用，采集结果转交事件队列",
        (".check", "SuperUser.getInstance().isValid()", "ResultType.WARNING"),
        ("LogcatService.startPolling", "SuperUser.getInstance().isValid()", "SuperUser.getInstance().runCommand",
         "handler.post", "setLogcatInfo")),
    "TOUCH_POINT": (
        "同步时按权限设置限制通道选项，执行时再次同步。默认模式和虚拟屏走手势，主屏特权模式还需检查服务",
        (".sync", "PERMISSION_SUPER_USER", "setOptions(Collections.singletonList", "setOptions(List.of"),
        (".execute", "runnable.requireDisplay()", "sync(runnable.getTask())", "runnable.isCurrentInterrupt()",
         "type.getIndex() == 0", "GesturePacing.press(", "displayId != Display.DEFAULT_DISPLAY", "GesturePacing.press(",
         "SuperUser.getInstance().isValid()", "SuperUser.getInstance().runCommand")),
    "SCREEN_OFF": (
        "按模式仅休眠、仅无障碍锁屏，或先休眠，返回失败时尝试锁屏。锁屏另查 SDK 与无障碍服务",
        (".execute", "MODE_SLEEP_ONLY -> sleepBySuperUser()", "MODE_LOCK -> lockByAccessibility()",
         "sleepBySuperUser() || lockByAccessibility()"),
        (".sleepBySuperUser", "!superUser.isValid()", "superUser.runCommand", "result.getResult()"),
        (".lockByAccessibility", "Build.VERSION_CODES.P", "!service.isEnabled()", "GLOBAL_ACTION_LOCK_SCREEN")),
    "SPEECH_RECOGNIZE": (
        "先查录音授权，缺失时转主线程请求并轮询等待，可因中断停止。失败走错误出口，成功后才读识别参数",
        (".execute", "checkSelfPermission", "RECORD_AUDIO", "requestRecordAudio(runnable)", "ERROR_PERMISSION",
         "executeNext(runnable, elsePin)", "getPinValue(runnable, timeoutPin)", "SpeechRecognizer.createSpeechRecognizer"),
        (".requestRecordAudio", "Looper.getMainLooper()", "instanceof BaseActivity", "launcherRecordAudio",
         "latch.getCount()", "runnable.isCurrentInterrupt()", "runnable.sleep")),
    "SYSTEM_SETTING": (
        "读值后选择通道。明确拒绝才允许自动模式切换通道。特权服务与系统写权限分别检查，外部执行结果不明时停止提交",
        (".executeSetting", "settingPin.getValue", "getPinValue(runnable, valuePin)", "channelPin.getValue",
         "SystemSettingWriter.submit", "runnable::isCurrentInterrupt", "runnable.addLog(message)", "executeNext(runnable, outPin)"),
        (".canWrite", "Settings.System.canWrite", "checkSelfPermission", "Manifest.permission.WRITE_SECURE_SETTINGS"),
        (".shell", "SuperUser.getInstance()", "user.isValid()", "user::runCommand"),
        ("SystemSettingWriter.submit", "channel != SystemSettingAction.CHANNEL_SHELL", "writeApi(",
         "channel == SystemSettingAction.CHANNEL_API", "api != Status.DENIED", "api != Status.INVALID",
         "api != Status.REJECTED", "return new Result(api)", "stopped.getAsBoolean()", "backend.shell()",
         "stopped.getAsBoolean()", "command.apply", "Status.UNKNOWN"),
        ("SystemSettingWriter.writeApi", "backend.canWrite", "Status.DENIED", "Status.INVALID", "stopped.getAsBoolean()",
         "backend.put", "Status.SUCCESS", "Status.REJECTED", "Status.UNKNOWN")),
    "EXECUTE_TASK": (
        "实时模式求值时也执行子任务，目标按当前上下文向上查找。未找到直接返回，动态参数按 UID 绑定",
        (".calculate", "isRealTimeMode(runnable.getTask())", "execute(runnable, pin)"),
        (".getTask", "TaskSaver.getInstance().upFindTask"),
        (".execute", "getTask(runnable.getTask())", "task == null", "task.execute", "arguments(runnable, task)"),
        (".arguments", "getDynamicPins()", "!p.isOut()", "!p.isVertical()", "getPinValue(runnable, p)", "params.put(p.getUid()")),
    "SCRIPT": (
        "运行脚本可委托写变量、启动任务、网络或节点查询。写变量和启动任务有只读检查，启动请求在主线程提交，等待有时限",
        (".execute", "new ScriptApi(runnable, deadline, runnable::isCurrentInterrupt)", "ScriptEngineHost.executeFunction"),
        ("ScriptApi.setVariable", "if (readOnly)", "findVariable(key)", "pinValue.cast", "variable.save()"),
        ("ScriptApi.runTask", "if (readOnly)", "findManualTask", "!service.isEnabled()", "Looper.getMainLooper()",
         "service.runTask", "latch.await(5"),
        ("ScriptApi.http", "checkStop()", "HttpUtil.request", "checkStop()"),
        ("ScriptApi.queryNodes", "checkStop()", "NodeSearchUtil.searchWindows")),
    "OPEN_APP": (
        "主屏直接启动。虚拟屏启动失败时先核对屏幕代次和指定屏配置，已失效或指定屏失败停止，其余可回主屏",
        (".execute", "runnable.openAppOnCurrentDisplay"),
        ("TaskRunnable.openAppOnCurrentDisplay", "requireDisplay()", "Display.DEFAULT_DISPLAY", "startOnMain.run()",
         "displayLeased.session.launch", "displayEpoch != DisplayBootstrap.epoch()", "stopForDisplayLoss",
         "!requestedScreen.isEmpty()", "stopForDisplayLoss", "startOnMain.run()", "releaseDisplayLocked()")),
    "GET_OCR_TEXT": (
        "直接读取输入图片，图片或模型不可用时跳过。上游提供图片可能另行取屏",
        (".doAction", "source.getImage()", "bitmap == null", "getModelList", "models.size()", "model.execute",
         "-tryGetScreen", "-acquireVisionFrame")),
    "READ_SCREEN_TEXT": (
        "先读窗口树，文本为空或质量不足时取屏，帧和模型可用时复用缓存或执行识别",
        (".perform", "AppUtil.getActiveWindow", "TreeQuality.evaluate", "treeText.isEmpty() || metrics.shouldOcr()",
         "models.isEmpty()", "readFrame(runnable, service, displayId, models.get(0)", "runnable.isCurrentInterrupt()"),
        (".readFrame", "run.acquireVisionFrame()", "bitmap == null", "frame.isCurrent(run)", "clampRoi(",
         "ModelKey.of(model)", "entry.matches(frame, key, area)", "model.execute", "region.recycle()",
         "frame.isCurrent(run)", "key.equals(ModelKey.of(model))", "new OcrCache(")),
}


class Review:
    """核对选定的辅助路径，行号按原始 Java 代码计算。"""

    def __init__(self, entries, mask):
        """从本次源码树建立辅助类索引，并区分 uses-permission 和组件绑定条件。"""
        self.mask = mask
        self.effects = index_behavior(entries)
        self.conditions = {}
        for actions, (rule, *specs) in CONDITIONS.items():
            for key in actions.split():
                if key not in entries:
                    raise ValueError("条件未关联到已知动作 " + key)
                self.conditions.setdefault(key, []).append((rule, specs))
        self.paths = {}
        self.sources, self.references, self.used = {}, {}, set()
        self.unresolved = {issue: [] for issue in OPEN}
        for path in engine_matrix.JAVA.rglob("*.java"):
            self.paths.setdefault(path.stem, []).append(path)
        manifest = engine_matrix.ROOT / "app/src/main/AndroidManifest.xml"
        self.manifest = manifest.read_text(encoding="utf-8")
        self.permissions = {}
        android = "{http://schemas.android.com/apk/res/android}"
        for node in ElementTree.fromstring(self.manifest).iter():
            permission = node.get(android + ("name" if node.tag == "uses-permission" else "permission"))
            if permission:
                self.permissions[permission.split(".")[-1]] = dict(kind=node.tag, name=permission,
                                                                  maxSdk=node.get(android + "maxSdkVersion"))

    def reference(self, name):
        """只在本次源码内查找唯一的引用类，保留路径和归一化换行后的摘要。"""
        if name not in self.sources:
            paths = self.paths.get(name, [])
            if len(paths) != 1:
                raise ValueError("找不到唯一辅助类 " + name)
            path = paths[0]
            raw = path.read_text(encoding="utf-8")
            self.sources[name] = self.mask(raw)
            self.references[name] = dict(path=path.relative_to(engine_matrix.JAVA).as_posix(),
                                         sha256=hashlib.sha256(raw.encode()).hexdigest())
        return self.sources[name]

    def inspect_method(self, impl, spec, positions):
        """证据不得跨方法或借用同名重载。匹配源码位置，不推断某次运行是否命中分支。"""
        signature, *tests = spec
        name, method = signature.split(".")
        owner = name or impl
        code = self.reference(owner)
        parsers = (METHOD, BACKEND_METHOD) if owner == "SystemSettingAction" else (METHOD,)
        found = [match for parser in parsers for match in parser.finditer(code) if match[1] == method]
        if len(found) != 1:
            raise ValueError(f"找不到唯一方法 {owner}.{method}")
        match = found[0]
        body = match[3]
        position, ordered, excluded = 0, [], []
        for token in tests:
            if token.startswith("-"):
                if token[1:] in body:
                    raise ValueError(f"方法出现需重新核对的调用 {owner}.{method} {token[1:]}")
                excluded.append(token[1:])
                continue
            start = body.find(token, position)
            if start < 0:
                raise ValueError(f"方法调用缺失或顺序漂移 {owner}.{method} {token}")
            line = code.count("\n", 0, match.start(3) + start) + 1
            positions.add((owner, line))
            ordered.append(f"{line} {token}")
            position = start + len(token)
        return dict(method=owner + "." + method, sites=ordered, absent=excluded)

    def check_conditions(self, key, impl, owners, code):
        """对所有直接权限检查定位。新增检查点需要显式说明它属于校验、同步还是执行。"""
        positions = set()
        rules = [dict(rule=rule, checks=[self.inspect_method(impl, spec, positions) for spec in specs])
                 for rule, specs in self.conditions.get(key, [])]
        for owner in owners:
            body = code[owner]
            for match in DIRECT_GATE.finditer(body, body.index("{")):
                line = body.count("\n", 0, match.start()) + 1
                if (owner, line) not in positions:
                    raise ValueError(f"缺少权限或服务检查的条件依据 {key} {owner}:{line} {match[0]}")
        return rules

    def locate(self, spec):
        """逐个核实代码片段，忽略注释、字符串和 import。超出源文件时不能默认为通过。"""
        result = []
        for entry in spec.split():
            name, tokens = entry.split(":", 1)
            code = self.reference(name)
            for token in tokens.split(","):
                needle = token.replace("~", " ")
                pos = code.find(needle, code.index("{"))
                if pos < 0:
                    raise ValueError(f"辅助路径缺少依据 {name} {needle}")
                line = code.count("\n", 0, pos) + 1
                result.append(f"{name}:{line} {needle}")
        return result

    def describe(self):
        """共用依据仅归档一次，按原因反查暂未得到运行证据的动作。"""
        if set(PROFILES) - self.used - {"dispatch"}:
            raise ValueError("无关联动作的语义项 " + str(set(PROFILES) - self.used - {"dispatch"}))
        profiles = {}
        for name in sorted(self.used):
            access, via, permission, scheduling, gaps = PROFILES[name]
            profiles[name] = dict(access=access, evidence=self.locate(via), thread=scheduling,
                                  declarations=[self.permissions[p] for p in permission.split()], open=gaps.split())
        return dict(profiles=profiles, helpers=self.references, manifestSha256=hashlib.sha256(self.manifest.encode()).hexdigest(),
                    open={key: dict(reason=reason, actions=self.unresolved[key]) for key, reason in OPEN.items()},
                    limit="源码复核包含已识别的条件路径。声明不等于已授权，未命中不代表无权限或可取消。")

    def action(self, row, owners, code):
        """从运行方法与已核实的事件、辅助组件关系生成本卡的作用域及停止条件。"""
        key, impl = row["type"], row["implementation"]
        index = {}
        for owner in owners:
            body = code[owner]
            index[owner] = body[body.index("{"):]
        paths = set()
        if key != "SHOW_TEXT":
            paths.update(("owner", "session", "pull"))
        if "StartAction" in owners and key != "INNER_START":
            paths.add("trigger")
        for tag, keys in BINDINGS.items():
            if key in keys.split():
                paths.add(tag)
        via = []
        for owner, body in index.items():
            offset = code[owner].index("{")
            for tag, pattern in VIA.items():
                match = re.search(pattern, body)
                if match is not None:
                    paths.add(tag)
                    line = code[owner].count("\n", 0, offset + match.start()) + 1
                    via.append(f"{owner}:{line} {tag} {match[0]}")
        if re.search(r"\bdispatch\(runnable\)", index[impl]) and "BusinessAction" in code[impl]:
            paths.add("dispatch")
        spec = EXTRA.get(key, "")
        if "trigger" in paths and key != "OUT_CALL_START":
            origin = "MainAccessibilityService" if "timed" in paths else "TaskInfoSummary"
            spec += f" {origin}:{impl}.class"
        via.extend(self.locate(spec))
        self.used.update(paths)
        gaps = {gap for p in paths for gap in PROFILES[p][4].split()}
        if key == "SHELL":
            gaps.add("dynamic")
        if "dynamic" in row or any(pin["link"] and not pin["out"] and pin["type"] != "EXECUTE" for pin in row["pins"]):
            gaps.add("links")
        for issue in gaps:
            self.unresolved[issue].append(key)
        audit = row["audit"]
        audit["evaluation"] = ORDER.get(key, audit["evaluation"])
        if "trigger" in paths and key not in ORDER:
            audit["evaluation"] = "按触发入口及事件条件选择，执行阶段读取事件数据或派发出口"
        if key == "SHOW_TEXT":
            audit["threads"] = []
        audit["effects"] = [self.effects[key]]
        audit["conditions"] = self.check_conditions(key, impl, owners, code)
        audit["routes"] = sorted(paths)
        audit["evidence"] = via
        audit["open"] = sorted(gaps)
        audit["stop"] = stop_point(key, paths, audit["pauseAndStopCalls"])


def stop_point(key, paths, calls):
    """列明检查点和中断边界。发现等待不代表已经取消外部请求。"""
    if key == "SHOW_TEXT":
        return "无业务入口"
    if "dispatch" in paths:
        return "请求登记前与回执消费时检查，已提交的业务按具体实现收尾"
    if "trigger" in paths:
        if key == "APPLICATION_START":
            return "通用开始动作停止条件外，启用离开应用停止时重新检查 ready"
        return "执行进度处由开始动作按需检查停止针脚，重入时跳过"
    if key == "SYSTEM_SETTING":
        return "检查当前帧中断后选通道，API 提交前、切换通道前及命令提交前复查。已提交的设置不可撤回"
    if key == "CUSTOM_END":
        return "stopCurrent 只中断当前调用帧"
    if key == "MUTEX_LOCK":
        return "lockInterruptibly 或有限时 tryLock 服从线程中断"
    if key == "AWAIT_ASYNC":
        return "等待完成或停止信号，另有超时和线程中断路径"
    if key == "PARALLEL_LOGIC":
        return "分支进度检查父级中断，等待可超时或中断，已运行分支需单独收尾"
    if key == "HOME_TAKEOVER":
        return "接管控制器分段等待并复核显示代次，退出时另查当前中断"
    if key == "SCRIPT":
        return "宿主按指令检查停止和期限，外部 API 已提交的操作另判"
    if "eventWait" in paths:
        return "事件等待检查停止信号和截止时间"
    if "runnable.await" in calls:
        return "暂停等待回调或超时，停止会唤醒任务线程，不保证外部回调撤销"
    if "runnable.sleep" in calls:
        return "分段等待检查运行中断和暂停，卡内其他同步调用仍可能阻塞"
    if "runnable.isCurrentInterrupt" in calls:
        return "源码有当前帧中断检查，仅在命中的分支生效"
    if "gesture" in paths and key != "MULTI_TOUCH_GESTURE":
        return "手势辅助路径有中断检查，已注入结果另判"
    return "通用执行出口、进度或按需求值边界，不保证卡内立即中断"
