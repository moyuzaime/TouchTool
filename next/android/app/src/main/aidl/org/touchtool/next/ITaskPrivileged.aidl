package org.touchtool.next;

import android.os.ParcelFileDescriptor;
import org.touchtool.next.ITaskLease;

interface ITaskPrivileged {
    void destroy() = 16777114;
    boolean action(ITaskLease job, in ParcelFileDescriptor output, int seconds, boolean stream) = 1;
    boolean press(ITaskLease job, int screen, int key, int duration) = 2;
}
