## 数值

### 数值相加（`ActionType.NUMBER_ADD`）

- **代码**：[NumberAddAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/number/NumberAddAction.java)（卡片：DynamicPinsActionCard，数值针脚可在四个方位增删）
- **用途**：将多个数值相加。执行时把「添加针脚」之前的所有数值针脚（含默认的两个）累加，结果写入结果针脚。
- **针脚**：
  - 数值（输入，浮点）×2：参与相加的数值，默认自带两个（默认 0）。
  - 添加针脚（输入，按钮）：点击新增一个「数值」输入针脚。
  - 数值（输入，浮点，动态可移除）：新增的参与相加的数值针脚。
  - 结果（输出，浮点）：所有数值相加的总和。
- **示例**：三个数值分别填 1、2、3（第三个用「添加针脚」加出），结果连到「写入剪贴板」，执行后剪贴板得到 6。

### 数值相减（`ActionType.NUMBER_SUB`）

- **代码**：[NumberSubAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/number/NumberSubAction.java)（卡片：NormalActionCard）
- **用途**：两个数值相减。用第一个数值减去第二个数值，结果写入结果针脚。
- **针脚**：
  - 数值（输入，浮点）：被减数（默认 0）。
  - 数值（输入，浮点）：减数（默认 0）。
  - 结果（输出，浮点）：被减数减去减数的差。
- **示例**：第一个数值接「随机数」输出、第二个数值填 5，结果接「如果」，实现「随机数大于 5 时执行」。

### 数值相乘（`ActionType.NUMBER_MUL`）

- **代码**：[NumberMulAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/number/NumberMulAction.java)（卡片：DynamicPinsActionCard，数值针脚可在四个方位增删）
- **用途**：将多个数值相乘。执行时把「添加针脚」之前的所有数值针脚（含默认的两个）累乘，结果写入结果针脚。
- **针脚**：
  - 数值（输入，浮点）×2：参与相乘的数值，默认自带两个（默认 0）。
  - 添加针脚（输入，按钮）：点击新增一个「数值」输入针脚。
  - 数值（输入，浮点，动态可移除）：新增的参与相乘的数值针脚。
  - 结果（输出，浮点）：所有数值相乘的积。
- **示例**：两个数值分别填 60 与 60，结果连到「写入剪贴板」，执行后剪贴板得到 3600。

### 数值相除（`ActionType.NUMBER_DIV`）

- **代码**：[NumberDivAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/number/NumberDivAction.java)（卡片：NormalActionCard）
- **用途**：两个数值相除。用第一个数值除以第二个数值，结果写入结果针脚；除数为 0 时不计算，结果保持原值。
- **针脚**：
  - 数值（输入，浮点）：被除数（默认 0）。
  - 数值（输入，浮点）：除数（默认 0）。
  - 结果（输出，浮点）：被除数除以除数的商。
- **示例**：被除数填 100、除数填 3，结果连到「取整」，得到约 33.3333 再按规则取整。

### 取余数（`ActionType.NUMBER_MOD`）

- **代码**：[NumberModAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/number/NumberModAction.java)（卡片：NormalActionCard）
- **用途**：取两个数值的余数。用第一个数值对第二个数值取模，结果写入结果针脚；除数为 0 时不计算，结果保持原值。
- **针脚**：
  - 数值（输入，浮点）：被除数（默认 0）。
  - 数值（输入，浮点）：除数（默认 0）。
  - 结果（输出，浮点）：被除数除以除数得到的余数。
- **示例**：被除数填 10、除数填 3，结果连到「写入剪贴板」，执行后剪贴板得到 1。

### 数值比较（`ActionType.NUMBER_GREATER`）

- **代码**：[NumberGreaterAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/number/NumberGreaterAction.java)（卡片：NormalActionCard）
- **用途**：按所选方式比较两个数值。用第一个数值与第二个数值按比较方式（大于/小于/等于/大于等于/小于等于/不等于）比较，结果写入结果针脚。
- **针脚**：
  - 数值（输入，浮点）：参与比较的第一个数值（默认 0）。
  - 数值（输入，浮点）：参与比较的第二个数值（默认 0）。
  - 比较方式（输入，单选，不可连线）：大于 / 小于 / 等于 / 大于等于 / 小于等于 / 不等于，默认大于。
  - 结果（输出，布尔）：比较是否成立。
- **示例**：第一个数值接「取电池状态」的剩余电量、第二个数值填 20，比较方式选「小于」，结果接「如果」，实现「电量低于 20% 时执行」。

### 随机数（`ActionType.NUMBER_RANDOM`）

- **代码**：[NumberRandomAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/number/NumberRandomAction.java)（卡片：NormalActionCard）
- **用途**：生成一个随机数值。在最小与最大之间（含端点，可乱序填写）按精度生成随机数，结果写入结果针脚。
- **针脚**：
  - 最小（输入，浮点）：随机范围下限（默认 0）。
  - 最大（输入，浮点）：随机范围上限（默认 1）。
  - 精度（输入，浮点，隐藏）：结果保留的小数位数，取该数值的小数位数（如 0.01 表示保留两位小数），默认 0.0001（四位小数）；范围内不存在符合精度的值时取范围下限。
  - 数值（输出，浮点）：生成出的随机数。
- **示例**：最小填 1000、最大填 2000、精度填 0.01，结果连到「延迟」的毫秒数，实现每次随机等待 1~2 秒（精确到 10 毫秒）。

### 取整（`ActionType.NUMBER_TO_INT`）

- **代码**：[NumberToIntegerAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/number/NumberToIntegerAction.java)（卡片：NormalActionCard）
- **用途**：将数值按规则取整。按取整方式（四舍五入/向上取整/向下取整）把输入数值转为整数，结果写入结果针脚。
- **针脚**：
  - 数值（输入，浮点）：要取整的数值（默认 0）。
  - 取整方式（输入，单选）：四舍五入 / 向上取整 / 向下取整，默认四舍五入。
  - 整数（输出，整数）：取整后的整数。
- **示例**：数值接「数值相除」的结果、取整方式选「向下取整」，输出接「写入剪贴板」，执行后剪贴板得到整除的商。

### 取绝对值（`ActionType.NUMBER_ABS`）

- **代码**：[NumberAbsAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/number/NumberAbsAction.java)（卡片：NormalActionCard）
- **用途**：取一个数值的绝对值。对输入数值取绝对值（去掉负号），结果写入结果针脚。
- **针脚**：
  - 数值（输入，浮点）：要取绝对值的数值（默认 0）。
  - 绝对值（输出，浮点）：输入数值的绝对值。
- **示例**：数值接「数值相减」的结果（可能为负），绝对值连到「数值比较」，保证参与比较的是距离大小。

### 数值范围判断（`ActionType.CHECK_NUMBER_IN_VALUE_AREA`）

- **代码**：[CheckNumberInValueArea.java](app/src/main/java/top/bogey/touch_tool/bean/action/number/CheckNumberInValueArea.java)（卡片：NormalActionCard）
- **用途**：判断数值是否在指定范围内。判断输入数值是否在数值区域的最小与最大之间（含两端），结果写入结果针脚。
- **针脚**：
  - 数值区域（输入，数值区域）：判断所用的范围（最小~最大，两端均包含）。
  - 数值（输入，浮点）：要被判断的数值（默认 0）。
  - 结果（输出，布尔）：数值是否在范围内。
- **示例**：数值区域填 0~100、数值接「获取网络状态」的信号强度，结果接「如果」，实现「信号强度在 0~100 内时执行」。

### 组合为数值范围（`ActionType.NUMBER_TO_VALUE_AREA`）

- **代码**：[NumberToValueArea.java](app/src/main/java/top/bogey/touch_tool/bean/action/number/NumberToValueArea.java)（卡片：NormalActionCard）
- **用途**：将两个数值组合为一个数值范围。把两个数值按整数写入数值范围的最小与最大（两端取用时自动按大小排序），结果写入结果针脚。
- **针脚**：
  - 数值（输入，浮点）：范围下限（默认 0，按整数写入最小）。
  - 数值（输入，浮点）：范围上限（默认 0，按整数写入最大）。
  - 数值区域（输出，数值区域）：由两个数值组合出的数值范围。
- **示例**：两个数值分别填 50 与 200，输出连到「数值范围判断」的数值区域，实现动态范围判断。

### 数学公式（`ActionType.MATH_EXPRESSION`）

- **代码**：[MathExpressionAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/number/MathExpressionAction.java)（卡片：NormalActionCard；公式里的变量以动态数值针脚形式出现在卡片上）
- **用途**：支持复杂的公式计算。把公式文本交给 exp4j 求值，公式里的单字母变量（a-z、A-Z，大小写不同）各对应一个数值输入针脚，计算结果写入结果针脚；公式针脚被连入时，变量针脚会被移除，此时要先把数值拼进公式文本里（如 `3*sqrt(4)+2`）。
- **针脚**：
  - 公式（输入，文本）：要计算的数学表达式，支持 +、-、*、/、^（乘方）、%（取余）与函数（如 sqrt、sin、abs）。
  - 结果（输出，浮点）：公式的计算结果，公式为空或计算失败时保持 0。
  - 变量（输入，浮点，动态可移除）：公式里出现的单字母变量针脚（如公式 `a+b*2` 会生成变量 a、b）；公式被连入时全部移除。
- **示例**：公式填 `sqrt(a^2+b^2)`，变量 a、b 分别接两个「数值相减」的结果，输出接「写入剪贴板」，执行后剪贴板得到两点距离。
