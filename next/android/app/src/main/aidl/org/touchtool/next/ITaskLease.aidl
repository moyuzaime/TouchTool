package org.touchtool.next;

// 只给本任务建立短时调用凭据，取消后失效。
interface ITaskLease {
    boolean active();
    String literal();
}
