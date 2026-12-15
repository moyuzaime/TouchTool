package top.bogey.touch_tool.service;

import android.graphics.Bitmap;

// 每个读者持有独立租约。主屏缓存和读者共用所有权，虚拟屏快照归调用者独占。
public final class ScreenFrame implements AutoCloseable {
    private final Bitmap bitmap;
    private final Owner owner;
    private boolean closed;

    private ScreenFrame(Bitmap bitmap, Owner owner) {
        this.bitmap = bitmap;
        this.owner = owner;
    }

    // 针脚图片由外部持有，不参与回收。
    public static ScreenFrame borrowed(Bitmap bitmap) {
        return new ScreenFrame(bitmap, null);
    }

    // 虚拟屏返回的是独立副本。
    static ScreenFrame owned(Bitmap bitmap) {
        return bitmap == null ? borrowed(null) : new Owner(bitmap).acquire();
    }

    public Bitmap bitmap() {
        return bitmap;
    }

    @Override public synchronized void close() {
        if (!closed && owner != null) owner.release();
        closed = true;
    }

    private static final class Owner {
        final Bitmap bitmap;
        int references;

        Owner(Bitmap bitmap) {
            this.bitmap = bitmap;
        }

        synchronized ScreenFrame acquire() {
            references++;
            return new ScreenFrame(bitmap, this);
        }

        synchronized void release() {
            if (--references == 0 && !bitmap.isRecycled()) bitmap.recycle();
        }
    }

    // 更换缓存与取得新租约必须原子完成，避免并发回调在调用者拿到图片前就将它释放。
    public static final class Cache {
        private Owner current;

        public synchronized ScreenFrame publish(Bitmap bitmap) {
            if (bitmap != null && (current == null || current.bitmap != bitmap)) {
                clear();
                current = new Owner(bitmap);
                current.references = 1;
            }
            return acquire();
        }

        // 截图失败允许沿用仍然可用的上一帧。
        public synchronized ScreenFrame acquire() {
            if (current == null || current.bitmap.isRecycled()) return borrowed(null);
            return current.acquire();
        }

        public synchronized void clear() {
            if (current != null) current.release();
            current = null;
        }
    }
}
