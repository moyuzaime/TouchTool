# R1 针脚值复制清单

按 [PinInfo](../../../../app/src/main/java/top/bogey/touch_tool/bean/pin/PinInfo.java) 的 42 个注册项核对，17 个基础类型、20 个支持自定义的注册项保持不变。全部包装对象均可变，除表中明示的资源外不持有外部资源。字符串、枚举和标准数值包装可以共享不可变内容。表中“存档”指沿用原序列化和具体类构造器，“直拷”指仅精确类和匹配的注册组合进入新路径。

`Action.returnValue` 对 `PinList`（包括派生类）和 `PinMap` 直接返回原引用，其他类型调用 `copy()`。下表描述主动复制。列表和字典保留类型描述对象的既有引用，逐项复制可变内容。`newCopy()` 继续对副本执行原有 `reset()`，不对源执行重置。

| Type / SubType | 具体类 | 字段与嵌套对象 | 复制与所有权 |
|---|---|---|---|
| EXECUTE / NORMAL | PinExecute | 执行标记 | 存档 |
| EXECUTE / WITH_ICON | PinIconExecute | 文字、图标编码、临时 Bitmap | 存档，原实例持有位图缓存，副本不接管 |
| EXECUTE / WITH_STRING | PinStringExecute | 字符串 | 存档 |
| ADD / NORMAL | PinAdd | 可变 Pin 模板列表 | 存档重建模板 |
| OBJECT / NORMAL | PinObject | 类型标记 | 存档 |
| OBJECT / DYNAMIC | PinObject | 动态标记 | 存档，保留子类型 |
| LIST / NORMAL | PinList | valueType、values | 返回共享，主动复制列表及元素 |
| LIST / MULTI_SELECT | PinMultiSelect | 值列表、临时选项 | 返回共享，沿用 PinList.copy 的普通列表副本及子类型，选项留在原控件 |
| LIST / MULTI_SELECT_DROPDOWN | PinMultiSelectDropdown | 值列表、临时选项 | 返回共享，专用复制保留选项条目 |
| LIST / NODE_FILTER | PinNodeFilterList | 条件字典列表 | 返回共享，逐行复制 |
| MAP / NORMAL | PinMap | keyType、valueType、valueMap | 返回共享，主动复制键与值 |
| STRING / NORMAL | PinString | 可空文本 | 直拷，独立包装 |
| STRING / URL | PinUrlString | 链接文本 | 存档 |
| STRING / SHORTCUT | PinShortcutString | 快捷方式文本 | 存档 |
| STRING / RINGTONE | PinRingtoneString | 铃声标识 | 存档，不取得音频资源 |
| STRING / AUTO_PIN | PinAutoPinString | 自动针脚文本 | 存档 |
| STRING / FILE_CONTENT | PinFileContentString | 文件文本 | 存档，无文件句柄 |
| STRING / SINGLE_LINE | PinSingleLineString | 单行文本 | 存档 |
| STRING / NODE_PATH | PinNodePathString | 节点路径文本 | 存档，不持有节点 |
| STRING / NODE_PATH_TEXT | PinNodePathTextString | 路径文本 | 存档 |
| STRING / TASK_ID | PinTaskString | 任务 ID | 存档，引用目标不变 |
| STRING / ALL_TASK_ID | PinTaskString | 任务 ID | 存档，保留全部任务子类型 |
| STRING / VARIABLE_ID | PinVariableString | 变量 ID | 存档，引用目标不变 |
| STRING / ALL_VARIABLE_ID | PinVariableString | 变量 ID | 存档，保留全部变量子类型 |
| STRING / SINGLE_SELECT | PinSingleSelect | 选中值、options | 存档，选项列表独立 |
| NUMBER / INTEGER | PinInteger | Integer | 直拷，空值归 0 |
| NUMBER / FLOAT | PinFloat | Float | 直拷，保留负零，拒绝非有限值 |
| NUMBER / LONG | PinLong | Long | 直拷，空值归 0 |
| NUMBER / DOUBLE | PinDouble | Double | 直拷，兼容 NORMAL 别名，保留负零，拒绝非有限值 |
| NUMBER / DATE | PinDate | Long | 存档，保留日期语义 |
| NUMBER / TIME | PinTime | Long | 存档，保留时间语义 |
| NUMBER / PERIODIC | PinPeriodic | Long | 存档，保留周期语义 |
| BOOLEAN / NORMAL | PinBoolean | boolean | 直拷 |
| VALUE_AREA / NORMAL | PinValueArea | min、max | 直拷原始顺序，不触发 getter 排序 |
| POINT / NORMAL | PinPoint | PointF 比例 | 直拷独立比例，保留负数与越界比例 |
| AREA / NORMAL | PinArea | screen、anchor、Rect | 直拷独立原始矩形，空值按当前屏幕补默认区域 |
| TOUCH / NORMAL | PinTouchPath | 屏幕、锚点、参考尺寸、序列化路径及临时路径段 | 存档重建路径，不转移手势资源 |
| NODE / NORMAL | PinNode | 临时 NodeInfo、节点树 | 专用复制，真实节点重新包装，冻结节点使用 snapshot |
| IMAGE / NORMAL | PinImage | 屏幕、锚点、编码、Bitmap、序列化标志 | 专用复制共享 Bitmap，副本不独占、不主动回收 |
| COLOR / NORMAL | PinColor | 屏幕、锚点、ColorInfo 颜色与面积界限 | 存档重建嵌套值 |
| APP / NORMAL | PinApplication | 包名、活动类名列表 | 存档重建列表 |
| APPS / MULTI_APP_WITH_ACTIVITY | PinApplications | 应用列表及活动类名 | 返回共享，专用复制逐项复制应用 |

通过 `PinNumber.sync` 临时写入异种数字包装时，仍走存档数值转换。未知派生类和不匹配的注册组合继续使用原有路径。没有新增注册项。
