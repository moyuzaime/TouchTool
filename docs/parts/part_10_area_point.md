## 区域与位置

### 区域转数值（`ActionType.AREA_TO_INT`）

- **代码**：[AreaToIntegerAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/area/AreaToIntegerAction.java)（卡片类型：NormalActionCard）
- **用途**：提取区域的上下左右数值。把输入区域的左、上、右、下边界分别写入四个整数输出针脚。
- **针脚**：
  - `区域`（输入，区域）：要提取边界的区域。
  - `左`（输出，整数）：区域左边界坐标。
  - `上`（输出，整数）：区域上边界坐标。
  - `右`（输出，整数）：区域右边界坐标。
  - `下`（输出，整数）：区域下边界坐标。
- **示例**：把「查找控件」输出的控件区域接进来，`左`、`上`接「数值转位置」，得到控件左上角位置后接「点击位置」。

### 数值转区域（`ActionType.AREA_FROM_INT`）

- **代码**：[AreaFromIntegerAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/area/AreaFromIntegerAction.java)（卡片类型：NormalActionCard）
- **用途**：将数值转换为区域。把左、上、右、下四个数值组合成区域写入输出针脚。
- **针脚**：
  - `左`（输入，整数）：区域左边界坐标。
  - `上`（输入，整数）：区域上边界坐标。
  - `右`（输入，整数）：区域右边界坐标。
  - `下`（输入，整数）：区域下边界坐标。
  - `区域`（输出，区域）：由四个数值组合出的区域。
- **示例**：分别填 0、0、1080、1200，`区域`接「取区域随机位置」，在屏幕上半部分随机取点。

### 区域偏移（`ActionType.AREA_OFFSET`）

- **代码**：[AreaOffsetAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/area/AreaOffsetAction.java)（卡片类型：NormalActionCard）
- **用途**：将区域进行偏移。把输入区域整体平移（横向、纵向分别平移偏移坐标的 x、y 像素），结果写入结果针脚。
- **针脚**：
  - `区域`（输入，区域）：要偏移的区域。
  - `偏移`（输入，坐标）：偏移量，x 为水平移动像素、y 为垂直移动像素。
  - `结果`（输出，区域）：偏移后的区域。
- **示例**：`区域`接「查找控件」的控件区域，`偏移`填 (0, -200)，把区域上移 200 像素后再接「取区域中心」。

### 位置是否在区域里（`ActionType.CHECK_AREA_CONTAIN_POS`）

- **代码**：[CheckAreaContainPosAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/area/CheckAreaContainPosAction.java)（卡片类型：NormalActionCard）
- **用途**：判断一个位置是否在指定区域内。把位置坐标与区域做包含判断（含边界），结果写入布尔结果针脚。
- **针脚**：
  - `区域`（输入，区域）：被判断的区域。
  - `位置`（输入，坐标）：要判断的位置坐标。
  - `结果`（输出，布尔）：位置是否在区域内。
- **示例**：`区域`接「查找控件」输出的控件区域，`位置`填屏幕中心坐标 (540, 1200)，`结果`接「如果」，判断控件是否盖住屏幕中心。

### 区域关系（`ActionType.CHECK_AREA_RELATION`）

- **代码**：[CheckAreaRelationAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/area/CheckAreaRelationAction.java)（卡片类型：NormalActionCard）
- **用途**：判断两个区域是否包含、相交、不相交。第一个区域完全包含第二个区域时输出「包含」；否则相交时输出「相交」，其余输出「不相交」。
- **针脚**：
  - `区域`（输入，区域）：第一个区域。
  - `区域`（输入，区域）：第二个区域。
  - `关系`（输出，单选）：两区域的关系：包含/相交/不相交。
- **示例**：两个`区域`分别接两个「查找控件」的控件区域，`关系`接「如果」，判断两个控件是否重叠。

### 取区域交集（`ActionType.GET_AREA_INTERSECTION`）

- **代码**：[GetAreaIntersectionAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/area/GetAreaIntersectionAction.java)（卡片类型：NormalActionCard）
- **用途**：取两个区域相交的区域。计算两个区域的交集写入输出；两区域不相交时结果不更新（保持默认值，即全屏区域）。
- **针脚**：
  - `区域`（输入，区域）：第一个区域。
  - `区域`（输入，区域）：第二个区域。
  - `区域`（输出，区域）：两区域相交出的区域。
- **示例**：两个`区域`分别接两次「查找控件」得到的控件区域，输出的`区域`接「取区域中心」，得到稳定重叠部分的中心点。

### 取区域中心（`ActionType.GET_AREA_CENTER`）

- **代码**：[GetAreaCenterAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/area/GetAreaCenterAction.java)（卡片类型：NormalActionCard）
- **用途**：取指定区域的中心位置。按区域左、上边界各加宽高的一半计算中心坐标写入输出。
- **针脚**：
  - `区域`（输入，区域）：要取中心的区域。
  - `位置`（输出，坐标）：区域的中心坐标。
- **示例**：`区域`接「查找控件」的控件区域，`位置`接「点击位置」，实现点击控件中心。

### 取区域随机位置（`ActionType.GET_AREA_RANDOM`）

- **代码**：[GetAreaRandomAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/area/GetAreaRandomAction.java)（卡片类型：NormalActionCard）
- **用途**：取指定区域的随机位置。每次计算在区域内随机生成一个坐标写入输出。
- **针脚**：
  - `区域`（输入，区域）：要随机取点的区域。
  - `位置`（输出，坐标）：区域内的随机坐标。
- **示例**：`区域`接「查找控件」的控件区域，`位置`接「点击位置」，每次点击控件内不同位置，模拟真人操作。

### 手动选择区域（`ActionType.PICK_AREA`）

- **代码**：[PickAreaAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/area/PickAreaAction.java)（卡片类型：NormalActionCard）
- **用途**：选择一个区域。执行时暂停任务并弹出区域框选悬浮窗，等待用户手动框选；框选完成后把区域写入输出并走「执行」，未选择区域时走「未达成」。
- **针脚**：
  - `执行`（输入，执行）：上一张卡执行完成后经连线进入本卡。
  - `执行`（输出，执行）：用户框选完成后沿此针脚继续。
  - `未达成`（输出，执行）：用户未选择区域（取消）时沿此针脚继续。
  - `区域`（输出，区域）：用户手动框选的区域。
- **示例**：本卡放在任务开头，执行时手动框选要操作的目标，`区域`接「取区域随机位置」再点按；未框选时走`未达成`结束任务。

### 标记区域（`ActionType.MARK_AREA`）

- **代码**：[MarkAreaAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/area/MarkAreaAction.java)（卡片类型：NormalActionCard）
- **用途**：手动标记目标区域。执行时在屏幕上以悬浮窗显示输入区域的边框标记，随后继续执行。
- **针脚**：
  - `执行`（输入，执行）：上一张卡执行完成后经连线进入本卡。
  - `执行`（输出，执行）：显示标记后沿此针脚继续。
  - `区域`（输入，区域）：要标记显示的区域。
- **示例**：`区域`接「查找控件」的控件区域，执行到本卡时在屏幕上框出该控件，便于肉眼确认后再继续点击。

### 数值转位置（`ActionType.POINT_FROM_INT`）

- **代码**：[PointFromIntegerAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/point/PointFromIntegerAction.java)（卡片类型：NormalActionCard）
- **用途**：将数值转换为位置。把 X、Y 两个数值组合成位置写入输出。
- **针脚**：
  - `X`（输入，整数）：位置的横坐标。
  - `Y`（输入，整数）：位置的纵坐标。
  - `位置`（输出，坐标）：由 X、Y 组合出的位置。
- **示例**：`X`、`Y`分别接「位置转数值」的输出，把坐标改一改再转回位置，实现动态调整点击点。

### 位置转数值（`ActionType.POINT_TO_INT`）

- **代码**：[PointToIntegerAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/point/PointToIntegerAction.java)（卡片类型：NormalActionCard）
- **用途**：提取位置的横纵坐标。把输入位置的 X、Y 分别写入两个整数输出。
- **针脚**：
  - `位置`（输入，坐标）：要提取的位置。
  - `X`（输出，整数）：位置的横坐标。
  - `Y`（输出，整数）：位置的纵坐标。
- **示例**：`位置`接「取区域中心」，`X`、`Y`接「日志」，运行时打印区域中心坐标。

### 位置偏移（`ActionType.POINT_OFFSET`）

- **代码**：[PointOffsetAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/point/PointOffsetAction.java)（卡片类型：NormalActionCard）
- **用途**：将位置进行偏移。把输入位置与偏移坐标逐轴相加，结果写入结果针脚。
- **针脚**：
  - `位置`（输入，坐标）：要偏移的位置。
  - `偏移`（输入，坐标）：偏移量，x 为水平移动像素、y 为垂直移动像素。
  - `结果`（输出，坐标）：偏移后的位置。
- **示例**：`位置`接「取区域中心」，`偏移`填 (-50, 0)，把点击位置左移 50 像素避开遮挡。

### 位置转为手势（`ActionType.POINT_TO_TOUCH`）

- **代码**：[PointToTouchAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/point/PointToTouchAction.java)（卡片类型：DynamicPinsActionCard，「位置 + 触摸时间」成对增删）
- **用途**：将位置转换为手势。把全部「位置 + 触摸时间(ms)」对按顺序组合成手势路径（每段在对应位置停留对应时长），结果写入输出。
- **针脚**：
  - `位置`（输入，坐标）：手势路径中一段的停留位置，默认自带一个。
  - `触摸时间(ms)`（输入，整数）：对应位置段的停留时长，默认 100 毫秒。
  - `添加针脚`（输入，按钮）：点击新增一对「位置 + 触摸时间(ms)」，作为手势路径的下一段；动态针脚成对增删。
  - `手势`（输出，路径）：按顺序由全部「位置 + 时间」对组成的手势路径，可直接接「执行手势」。
- **示例**：第一对填 (540, 600)、100，点`添加针脚`加第二对填 (540, 1800)、800，`手势`接「执行手势」，实现按住起滑点后缓慢下滑。

### 位置列表转为手势（`ActionType.POINTS_TO_TOUCH`）

- **代码**：[PointsToTouchAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/point/PointsToTouchAction.java)（卡片类型：NormalActionCard）
- **用途**：将位置列表转换为手势。把位置列表按顺序连成手势路径：第一个点立即到达，其余每段耗时 = 总时间 ÷（点数 - 1）；列表只有一个点时在该位置停留整个总时间，结果写入输出。
- **针脚**：
  - `位置`（输入，坐标列表）：手势依次经过的位置列表。
  - `触摸总时间(ms)`（输入，整数）：整条手势的总耗时，默认 500 毫秒。
  - `手势`（输出，路径）：按列表顺序连成的手势路径，可直接接「执行手势」。
- **示例**：用「新建列表」生成坐标列表接`位置`，`触摸总时间(ms)`填 1000，`手势`接「执行手势」，沿多点轨迹匀速滑动。

### 执行手势（`ActionType.TOUCH`）

- **代码**：[TouchAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/point/TouchAction.java)（卡片类型：NormalActionCard）
- **用途**：执行指定手势。按手势路径执行（可包含多指多段轨迹），按手势速度倍率调整各段耗时，并给所有点叠加随机偏移模拟真人操作；执行期间屏幕上显示手势轨迹。
- **针脚**：
  - `执行`（输入，执行）：上一张卡执行完成后经连线进入本卡。
  - `执行`（输出，执行）：手势执行完成后沿此针脚继续。
  - `手势`（输入，路径）：要执行的手势路径，点击针脚可进入采集器录制。
  - `手势速度`（输入，浮点，隐藏）：路径各段耗时的倍率，越大执行越快，默认 1（原速）。
  - `随机偏移`（输入，整数）：路径所有点随机偏移 ±N 像素，默认 0。
- **示例**：`手势`接「位置转为手势」的输出，`手势速度`填 1，实现沿给定点轨迹滑动。

### 点击位置（`ActionType.TOUCH_POINT`）

- **代码**：[TouchPointAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/point/TouchPointAction.java)（卡片类型：NormalActionCard）
- **用途**：点击指定位置。在给定坐标处点击或长按，支持无障碍与 Shell 两种点击方式、随机偏移与随机按压时长；完成后屏幕上显示点击标记。
- **针脚**：
  - `执行`（输入，执行）：上一张卡执行完成后经连线进入本卡。
  - `执行`（输出，执行）：点击完成后沿此针脚继续。
  - `位置`（输入，坐标）：要点击的屏幕坐标。
  - `触摸时间(ms)`（输入，数值范围，隐藏）：点击按压时长区间，执行时在区间内取随机值，默认 100~100。
  - `随机偏移`（输入，整数）：点击坐标随机偏移 ±N 像素，默认 0。
  - `点击方式`（输入，单选，隐藏）：无障碍（走无障碍手势）/ Shell（执行 `input swipe` 命令，需 root/Shizuku；设置中未开启超级权限时只有「无障碍」一项）。
  - `长按时长（毫秒）`（输入，数值范围，隐藏）：仅「无障碍」方式有效；区间随机值大于 0 时按该时长按住，为 0 时按触摸时间按住，默认 0~0。
- **示例**：`位置`接「取区域中心」的输出，在控件中心点击；`长按时长（毫秒）`填 800~800 变成长按 800 毫秒。
