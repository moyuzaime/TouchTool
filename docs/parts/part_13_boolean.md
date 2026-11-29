## 条件

### 条件组合（`ActionType.BOOLEAN_AND`）


- **代码**：[BooleanAndAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/bool/BooleanAndAction.java)（卡片类型：DynamicPinsActionCard，条件针脚可在四个方位增删）
- **用途**：组合多个布尔条件。把「添加针脚」之前的所有条件针脚按组合方式（与/或）计算，可开启短路，结果写入结果针脚。
- **针脚**：
  - 条件（输入，布尔，动态可移除）×2：参与组合的布尔条件，默认自带两个，被移除的条件不再参与计算。
  - 添加针脚（输入，按钮）：点击新增一个「条件」针脚。
  - 组合方式（输入，单选，不可连线）：「全部成立（与）」或「任一成立（或）」。
  - 短路（输入，布尔）：开启后与模式遇到 false、或模式遇到 true 立即停止计算，默认关闭。
  - 结果（输出，布尔）：所有条件组合计算的结果。
- **示例**：两个条件分别接「文字相等」「是否在应用内」的结果，组合方式选「全部成立（与）」，结果接「如果」的门条件。

### 反转条件（`ActionType.BOOLEAN_NOT`）

- **代码**：[BooleanNotAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/bool/BooleanNotAction.java)（卡片类型：NormalActionCard）
- **用途**：取与条件相反的结果。把输入布尔值取反后写入结果针脚。
- **针脚**：
  - 条件（输入，布尔）：要被反转的布尔值。
  - 结果（输出，布尔）：条件的相反值。
- **示例**：条件接「是否在应用内」的结果，输出取反后接「如果」，实现「不在应用内时执行」。
