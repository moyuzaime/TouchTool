package top.bogey.touch_tool.runtime.adapter;

import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.service.TaskRunnable;

/** 单出口集合写入。每次只在真实执行线程按需读取参数和修改 Java 集合，后继由当前调度器推进。 */
public interface CollectionWrite {
    void performWrite(TaskRunnable runnable);
    Pin getOutPin();
}
