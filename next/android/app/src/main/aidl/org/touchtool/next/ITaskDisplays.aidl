package org.touchtool.next;

// 仅向已经获得授权的调用进程提供本用户独立窗口摘要及指定窗口操作。
interface ITaskDisplays {
    void destroy() = 16777114;
    String windows(in int[] displays) = 1;
    boolean move(int task, String pkg, int fromDisplay, int toDisplay) = 2;
}
