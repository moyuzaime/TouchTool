## 字典、线程与文件

### 新建字典（`ActionType.MAP_MAKE`）

- **代码**：[MakeMapAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/map/MakeMapAction.java)（卡片：CreateListActionCard，「键」「值」成对增删）
- **用途**：新建一个字典。执行时把每一对「键」「值」针脚的值写入输出的「字典」针脚，键值针脚的取值类型跟随字典针脚的键/值类型设置。
- **针脚**：
  - 键（输入，动态类型）：字典键，与下方「值」一一对应，成对增删。
  - 值（输入，动态类型）：字典值，与上方「键」一一对应。
  - 添加针脚（输入，按钮）：点击新增一对「键」「值」输入针脚。
  - 字典（输出，字典）：输出的新建字典，可在针脚上设置键与值的类型。
- **示例**：新建字典，键填「姓名」值填「张三」，再点「添加针脚」加一对键「年龄」值 18，输出连到「遍历字典」逐条打印。

### 遍历字典（`ActionType.MAP_FOREACH`）

- **代码**：[MapForeachAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/map/MapForeachAction.java)，卡片 NormalActionCard
- **用途**：遍历字典中的每个键值对：每轮把当前「键」「值」写入输出针脚，并从「执行」输出跑一轮循环体；遍历完走「完成」，循环体内连回「跳出循环」可提前结束。
- **针脚**：
  - 执行（输入，执行）：触发遍历。
  - 执行（输出，执行）：每轮循环体的入口。
  - 跳出循环（输入，执行）：循环体内连回此针脚提前结束遍历，之后仍会从「完成」继续。
  - 字典（输入，字典）：要遍历的字典。
  - 键（输出，动态类型）：当前键值对的键。
  - 值（输出，动态类型）：当前键值对的值。
  - 完成（输出，执行）：遍历结束后的出口。
- **示例**：字典连「新建字典」的输出，「键」「值」连到「输出日志」，执行后逐条打印字典内容。

### 获取值（`ActionType.MAP_GET`）

- **代码**：[MapGetAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/map/MapGetAction.java)，卡片 NormalActionCard
- **用途**：从字典中获取指定键的值，并用「结果」针脚输出该键是否存在。
- **针脚**：
  - 字典（输入，字典）：要查询的字典。
  - 键（输入，动态类型，可移除）：要查找的键。
  - 值（输出，动态类型）：查到的值；键不存在时保持原值不变。
  - 结果（输出，布尔）：键存在为真，不存在为假。
- **示例**：字典接配置字典、键填「token」，值连到「写入剪贴板」，「结果」连「如果」处理取不到的情况。

### 字典长度（`ActionType.MAP_SIZE`）

- **代码**：[MapSizeAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/map/MapSizeAction.java)，卡片 NormalActionCard
- **用途**：获取字典长度，即字典中键值对的个数。
- **针脚**：
  - 字典（输入，字典）：要统计的字典。
  - 整数（输出，整数）：字典的键值对数量。
- **示例**：把字典长度的「整数」连到「输出日志」，执行后显示当前字典有几对键值。

### 字典是否为空（`ActionType.MAP_IS_EMPTY`）

- **代码**：[MapIsEmptyAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/map/MapIsEmptyAction.java)，卡片 NormalActionCard
- **用途**：判断字典是否为空。
- **针脚**：
  - 字典（输入，字典）：要判断的字典。
  - 结果（输出，布尔）：字典为空为真，否则为假。
- **示例**：字典接缓存字典，结果连「如果」，为空时先初始化再继续。

### 字典是否包含键（`ActionType.MAP_CONTAIN_KEY`）

- **代码**：[MapContainKeyAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/map/MapContainKeyAction.java)，卡片 NormalActionCard
- **用途**：判断字典是否包含某个键。
- **针脚**：
  - 字典（输入，字典）：要判断的字典。
  - 对象（输入，动态类型）：要查找的键，类型跟随字典的键类型。
  - 结果（输出，布尔）：包含该键为真，否则为假。
- **示例**：判断字典是否包含「token」键，结果连「如果」，包含才继续读取令牌。

### 字典是否包含值（`ActionType.MAP_CONTAIN_VALUE`）

- **代码**：[MapContainValueAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/map/MapContainValueAction.java)，卡片 NormalActionCard
- **用途**：判断字典是否包含某个值。
- **针脚**：
  - 字典（输入，字典）：要判断的字典。
  - 对象（输入，动态类型）：要查找的值，类型跟随字典的值类型。
  - 结果（输出，布尔）：包含该值为真，否则为假。
- **示例**：判断状态字典里是否已有「已签到」这个值，结果连「如果」，已签到就跳过。

### 添加或替换值（`ActionType.MAP_SET`）

- **代码**：[MapSetAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/map/MapSetAction.java)，卡片 NormalActionCard
- **用途**：向字典中添加或替换值：键已存在则替换并输出旧值，不存在则新增。
- **针脚**：
  - 执行（输入，执行）：触发本卡执行。
  - 执行（输出，执行）：执行完成后继续。
  - 字典（输入，字典）：目标字典；未连线时直接操作卡片自身保存的字典。
  - 键（输入，动态类型，可移除）：要写入的键。
  - 值（输入，动态类型，可移除）：要写入的值。
  - 之前的值（输出，动态类型）：被替换的旧值；键不存在时为空。
- **示例**：把「登录状态」字典的「token」键更新为新值，旧值从「之前的值」输出到日志做留档。

### 移除键值对（`ActionType.MAP_REMOVE`）

- **代码**：[MapRemoveAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/map/MapRemoveAction.java)，卡片 NormalActionCard
- **用途**：从字典中移除指定键的键值对，被移除的值写入「之前的值」。
- **针脚**：
  - 执行（输入，执行）：触发本卡执行。
  - 执行（输出，执行）：执行完成后继续。
  - 字典（输入，字典）：目标字典；未连线时直接操作卡片自身保存的字典。
  - 键（输入，动态类型，可移除）：要移除的键。
  - 之前的值（输出，动态类型）：被移除的值；键不存在时为空。
- **示例**：一轮处理结束后移除缓存字典中的「临时标记」键，「之前的值」连到「输出日志」查看被清掉的内容。

### 字典拼接（`ActionType.MAP_APPEND`）

- **代码**：[MapAppendAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/map/MapAppendAction.java)（卡片：DynamicPinsActionCard，字典针脚可增删）
- **用途**：将两个（或多个）字典拼接成一个新字典，结果写入「结果」针脚；同名的键以后面的字典为准。
- **针脚**：
  - 执行（输入，执行）：触发本卡执行。
  - 执行（输出，执行）：执行完成后继续。
  - 字典（输入，字典，可增删）×2：参与拼接的字典，默认自带两个。
  - 添加针脚（输入，按钮）：点击新增一个「字典」输入针脚。
  - 结果（输出，字典）：拼接后的新字典。
- **示例**：默认配置字典与用户配置字典拼接（用户配置覆盖同名项），「结果」连到「获取值」读取合并后的配置。

### 清空字典（`ActionType.MAP_CLEAR`）

- **代码**：[MapClearAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/map/MapClearAction.java)，卡片 NormalActionCard
- **用途**：清空字典中的所有键值对。
- **针脚**：
  - 执行（输入，执行）：触发本卡执行。
  - 执行（输出，执行）：执行完成后继续。
  - 字典（输入，字典）：要清空的字典；未连线时直接清空卡片自身保存的字典。
- **示例**：一轮批处理结束后执行「清空字典」，把缓存字典复位供下一轮使用。

### 获取所有键（`ActionType.MAP_KEYS`）

- **代码**：[MapGetKeysAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/map/MapGetKeysAction.java)，卡片 NormalActionCard
- **用途**：获取字典中的所有键，输出为列表。
- **针脚**：
  - 字典（输入，字典）：要取键的字典。
  - 键（输出，列表）：字典所有键组成的列表。
- **示例**：「键」列表连到「遍历列表」，对字典里的每个键逐个做处理。

### 获取所有值（`ActionType.MAP_VALUES`）

- **代码**：[MapGetValuesAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/map/MapGetValuesAction.java)，卡片 NormalActionCard
- **用途**：获取字典中的所有值，输出为列表。
- **针脚**：
  - 字典（输入，字典）：要取值的字典。
  - 值（输出，列表）：字典所有值组成的列表。
- **示例**：「值」列表连到「列表长度」统计总数，或连「遍历列表」逐项检查。

### 加锁（`ActionType.MUTEX_LOCK`）

- **代码**：[MutexLockAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/thread/MutexLockAction.java)，卡片 NormalActionCard
- **用途**：按名字互斥，防止多个并行分支同时执行同一段：同名锁已被占用时等待，超时仍未拿到锁走「失败」出口。
- **针脚**：
  - 执行（输入，执行）：触发本卡执行。
  - 执行（输出，执行）：拿到锁后继续的出口。
  - 锁名（输入，文本）：默认 lock；锁名相同的卡片互斥。
  - 超时(ms)（输入，整数）：默认 3000；小于等于 0 表示一直等待直到拿到锁。
  - 是否拿到锁（输出，布尔）：拿到锁为真，否则为假。
  - 失败（输出，执行）：超时未拿到锁时的出口。
- **示例**：两个并行分支都要写同一个文件，开头各放一张锁名相同的「加锁」，超时 5000；拿不到锁的分支从「失败」跳过写入，避免写坏文件。

### 解锁（`ActionType.MUTEX_UNLOCK`）

- **代码**：[MutexUnlockAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/thread/MutexUnlockAction.java)，卡片 NormalActionCard
- **用途**：释放同名的锁，与「加锁」配对使用；只有持锁的分支（线程）才能释放。
- **针脚**：
  - 执行（输入，执行）：触发本卡执行。
  - 执行（输出，执行）：执行完成后继续。
  - 锁名（输入，文本）：默认 lock；与要释放的「加锁」锁名一致。
- **示例**：写完文件后接一张「解锁」，锁名与前面的「加锁」一致，让等待中的其他分支继续执行。

### 原子累加（`ActionType.ATOMIC_ADD`）

- **代码**：[AtomicAddAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/thread/AtomicAddAction.java)，卡片 NormalActionCard
- **用途**：跨分支安全地累加计数，输出累加后的值；同名计数器在各并行分支间共享。
- **针脚**：
  - 执行（输入，执行）：触发本卡执行。
  - 执行（输出，执行）：执行完成后继续。
  - 计数器名（输入，文本）：默认 counter；同名的计数器共享计数。
  - 增量（输入，浮点）：默认 1；运行时四舍五入为整数，可为负数。
  - 结果（输出，浮点）：累加后的当前计数。
- **示例**：每个并行分支末尾放一张计数器名相同的「原子累加」，全部完成后读取「结果」得到完成的分支总数。

### 异步执行（`ActionType.ASYNC`）

- **代码**：[AsyncAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/thread/AsyncAction.java)，卡片 NormalActionCard
- **用途**：把「异步」针脚后面的动作放到另一条线程执行，主流程立刻从「执行」输出继续。
- **针脚**：
  - 执行（输入，执行）：触发本卡执行。
  - 执行（输出，执行）：主流程出口，立即继续，不等异步分支。
  - 异步（输出，执行）：异步分支的入口，接在这里的动作在另一条线程跑。
  - 句柄（输出，文本）：本次启动分支的句柄，供「等待完成」「取消子任务」使用；分支未能启动时为空。
- **示例**：「异步」后面接一段耗时的下载循环，「执行」继续去点其他按钮；句柄存进变量，之后用「等待完成」等它结束。

### 等待完成（`ActionType.AWAIT_ASYNC`）

- **代码**：[AwaitAsyncAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/thread/AwaitAsyncAction.java)，卡片 NormalActionCard
- **用途**：等待异步分支结束，句柄留空则等待本次运行的全部异步分支；可设置超时。
- **针脚**：
  - 执行（输入，执行）：触发本卡执行。
  - 执行（输出，执行）：异步分支结束（或超时）后继续。
  - 句柄（输入，文本）：要等待的分支句柄，留空等全部异步分支。
  - 超时(ms)（输入，整数）：默认 0，表示一直等；大于 0 时超时后也会继续。
  - 是否超时（输出，布尔）：超时未完成时为真，否则为假。
- **示例**：「异步执行」的句柄连到「等待完成」的句柄，超时填 8000；「是否超时」连「如果」，超时则「取消子任务」收尾。

### 取消子任务（`ActionType.CANCEL_ASYNC`）

- **代码**：[CancelAsyncAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/thread/CancelAsyncAction.java)，卡片 NormalActionCard
- **用途**：结束异步分支，句柄留空则结束本次运行的全部异步分支。
- **针脚**：
  - 执行（输入，执行）：触发本卡执行。
  - 执行（输出，执行）：执行完成后继续。
  - 句柄（输入，文本）：要取消的分支句柄，留空取消全部异步分支。
  - 是否取消成功（输出，布尔）：取消到至少一个分支为真，否则为假。
- **示例**：检测到停止标志后执行「取消子任务」句柄留空，结束还在后台跑的所有异步分支再退出任务。

### 读取文件（`ActionType.READ_FILE`）

- **代码**：[ReadFileAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/file/ReadFileAction.java)，卡片 NormalActionCard
- **用途**：把文件内容读取为文本（UTF-8）。
- **针脚**：
  - 文件路径（输入，文本）：要读取的文件路径。
  - 内容（输出，文本）：文件的全部文本；文件不存在或不是文件时为空。
- **示例**：路径填 /sdcard/Download/config.json，「内容」连到「解析 JSON」读取配置。

### 写入文件（`ActionType.WRITE_FILE`）

- **代码**：[WriteFileAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/file/WriteFileAction.java)，卡片 NormalActionCard
- **用途**：写入文本到文件，可选覆盖整个文件或追加一行；父目录不存在会自动创建。
- **针脚**：
  - 执行（输入，执行）：触发本卡执行。
  - 执行（输出，执行）：执行完成后继续。
  - 文件路径（输入，文本）：目标文件路径。
  - 内容（输入，文本）：要写入的文本。
  - 写入方式（输入，单选，不可连线）：覆盖整个文件 / 追加一行（追加时自动补换行）。
- **示例**：「内容」接「文本拼接」拼出的日志行，写入方式选「追加一行」，路径指向 /sdcard/run.log，每轮运行追加一条记录。

### 文件是否存在（`ActionType.FILE_EXISTS`）

- **代码**：[FileExistsAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/file/FileExistsAction.java)，卡片 NormalActionCard
- **用途**：判断文件或文件夹是否存在。
- **针脚**：
  - 文件路径（输入，文本）：要检查的路径。
  - 结果（输出，布尔）：存在为真，不存在为假。
- **示例**：「结果」连「如果」，日志文件存在才继续读取，不存在先走初始化分支。

### 删除文件（`ActionType.DELETE_FILE`）

- **代码**：[DeleteFileAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/file/DeleteFileAction.java)，卡片 NormalActionCard
- **用途**：删除文件或文件夹（文件夹会递归删除）；路径不存在时无操作。
- **针脚**：
  - 执行（输入，执行）：触发本卡执行。
  - 执行（输出，执行）：执行完成后继续。
  - 文件路径（输入，文本）：要删除的文件或文件夹路径。
- **示例**：每次运行开始时删除 /sdcard/tmp 缓存目录，保证干净开始。

### 列出目录（`ActionType.LIST_DIR`）

- **代码**：[ListDirAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/file/ListDirAction.java)，卡片 NormalActionCard
- **用途**：列出目录下的文件名（仅直接子项，不含子目录内容）。
- **针脚**：
  - 文件路径（输入，文本）：目标目录路径。
  - 文件列表（输出，列表）：目录下的文件名组成的文本列表；不是目录时为空列表。
- **示例**：列出 /sdcard/Download 的所有文件名，「文件列表」连到「遍历列表」逐个处理。

### 复制文件（`ActionType.COPY_FILE`）

- **代码**：[CopyFileAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/file/CopyFileAction.java)，卡片 NormalActionCard
- **用途**：把文件复制到目标路径，已存在则覆盖；目标父目录不存在会自动创建。
- **针脚**：
  - 执行（输入，执行）：触发本卡执行。
  - 执行（输出，执行）：执行完成后继续。
  - 源文件（输入，文本）：要复制的文件路径。
  - 目标文件（输入，文本）：复制到的目标路径。
- **示例**：把 /sdcard/config.json 复制到 /sdcard/backup/config.json，每次运行前做配置备份。

### 读取一行（`ActionType.READ_FILE_LINE`）

- **代码**：[ReadFileLineAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/file/ReadFileLineAction.java)，卡片 NormalActionCard
- **用途**：读取文件指定行号的文本，行号从 1 开始。
- **针脚**：
  - 文件路径（输入，文本）：要读取的文件路径。
  - 行号（输入，整数）：默认 1；要读取的行号。
  - 内容（输出，文本）：指定行的文本；行号越界或文件不存在时为空。
- **示例**：行号接循环变量，在循环里逐行读取；读到空文本说明已到文件末尾，配合「如果」退出循环。

### 读取所有行（`ActionType.READ_ALL_FILE_LINES`）

- **代码**：[ReadAllFileLinesAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/file/ReadAllFileLinesAction.java)，卡片 NormalActionCard
- **用途**：把文件所有行读取为文本列表。
- **针脚**：
  - 文件路径（输入，文本）：要读取的文件路径。
  - 文本列表（输出，列表）：每一行文本作为列表的一个元素；文件不存在时为空列表。
- **示例**：「文本列表」连到「遍历列表」逐行处理，或连「列表长度」统计文件行数。

### 编辑行（`ActionType.WRITE_FILE_LINE`）

- **代码**：[WriteFileLineAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/file/WriteFileLineAction.java)，卡片 NormalActionCard
- **用途**：按行号写入、替换或删除行；父目录不存在会自动创建。
- **针脚**：
  - 执行（输入，执行）：触发本卡执行。
  - 执行（输出，执行）：执行完成后继续。
  - 文件路径（输入，文本）：要编辑的文件路径。
  - 行号（输入，整数）：默认 1；要操作的行号。
  - 内容（输入，文本）：要写入或替换的文本。
  - 操作（输入，单选，不可连线）：写入指定行（行存在则覆盖，不存在则追加到末尾）/ 替换指定行（只替换已存在的行）/ 删除指定行。
- **示例**：把配置文件第 3 行换成新端口号，操作选「替换指定行」；清掉末尾多余空行则选「删除指定行」。

### 创建（`ActionType.CREATE_FILE`）

- **代码**：[CreateFileAction.java](app/src/main/java/top/bogey/touch_tool/bean/action/file/CreateFileAction.java)，卡片 NormalActionCard
- **用途**：创建文件或文件夹，已存在则不处理；创建文件时父目录会自动创建。
- **针脚**：
  - 执行（输入，执行）：触发本卡执行。
  - 执行（输出，执行）：执行完成后继续。
  - 文件路径（输入，文本）：要创建的路径。
  - 类型（输入，单选，不可连线）：文件 / 文件夹。
- **示例**：运行开始时创建 /sdcard/Documents/task_log 文件夹，类型选「文件夹」，供后续「写入文件」使用。
