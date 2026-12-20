package top.bogey.touch_tool.service;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.Display;

import java.util.concurrent.atomic.AtomicLong;

import top.bogey.touch_tool.service.display.DisplaySession;

// 每个读者持有独立租约。主屏缓存和读者共用所有权，虚拟屏快照归调用者独占。
public final class ScreenFrame implements AutoCloseable {
    public enum Channel { EXTERNAL, ACCESSIBILITY, PROJECTION, VIRTUAL }
    private static final AtomicLong versions = new AtomicLong();
    private final Bitmap bitmap;
    private final Owner owner;
    private final Bitmap.Config format;
    // 仅保存身份令牌，不持有任务、服务或显示会话。归还后仍可核对交互目标。
    private Object route, source;
    private boolean closed;

    private ScreenFrame(Bitmap bitmap, Owner owner) {
        this.bitmap = bitmap;
        this.owner = owner;
        this.format = bitmap == null || bitmap.isRecycled() ? null : bitmap.getConfig();
    }

    // 针脚图片由外部持有，不参与回收。
    public static ScreenFrame borrowed(Bitmap bitmap) {
        return new ScreenFrame(bitmap, null);
    }

    // 虚拟屏返回的是独立副本。
    static ScreenFrame owned(Bitmap bitmap) {
        return owned(bitmap, null);
    }

    // 原始副屏帧号和采样时间随独立快照一起传递，不能在复制时重编号。
    static ScreenFrame owned(Bitmap bitmap, DisplaySession.FrameInfo info) {
        if (bitmap == null) return borrowed(null);
        return new Owner(bitmap, Channel.VIRTUAL, info == null ? SystemClock.uptimeMillis() : info.uptimeMillis(),
                info == null ? -1 : info.rotation(), info).acquire();
    }

    ScreenFrame bind(Object route, Object source) {
        this.route = route;
        this.source = source;
        return this;
    }

    // 这里只核对元数据，不要求像素仍在租期内。每次注入触摸之前都可以再次检查。
    public boolean isCurrent(TaskRunnable run) {
        return bitmap != null && !run.isCurrentInterrupt() && (route == null || run.matchesFrame(this, route, source));
    }

    public boolean sameSource(ScreenFrame other) {
        return route == other.route && source == other.source && channel() == other.channel()
                && displayId() == other.displayId() && rotation() == other.rotation()
                && (info() == null ? other.info() == null : other.info() != null
                && info().sessionId() == other.info().sessionId());
    }

    public DisplaySession.FrameInfo info() { return owner == null ? null : owner.info; }
    public int displayId() { return info() == null ? Display.DEFAULT_DISPLAY : info().displayId(); }
    public int rotation() { return owner == null ? -1 : owner.rotation; }
    public Bitmap.Config format() { return format; }

    // 异步读取者取得自己的租约。调用线程等待超时或被取消时不能提前回收像素。
    public synchronized ScreenFrame retain() {
        if (closed) throw new IllegalStateException("截图已归还");
        return (owner == null ? borrowed(bitmap) : owner.acquire()).bind(route, source);
    }

    // 图片针脚和旧 API 取得独立位图。虚拟屏单读者直接接管原有快照，主屏不得交出缓存原图。
    public Bitmap takeBitmap() {
        return takeBitmap(null);
    }

    // 仅为需要长期持有的有效区域分配像素。整图走接管或显式复制，避免 createBitmap 返回原图。
    public synchronized Bitmap takeBitmap(Rect area) {
        if (closed) throw new IllegalStateException("截图已归还");
        if (bitmap == null || bitmap.isRecycled()) return null;
        if (area != null) {
            Rect clip = new Rect(area);
            if (clip.isEmpty() || !clip.intersect(0, 0, bitmap.getWidth(), bitmap.getHeight())) return null;
            if (clip.width() != bitmap.getWidth() || clip.height() != bitmap.getHeight())
                return Bitmap.createBitmap(bitmap, clip.left, clip.top, clip.width(), clip.height());
        }
        if (channel() == Channel.VIRTUAL && owner.transfer()) {
            closed = true;
            return bitmap;
        }
        return bitmap.copy(Bitmap.Config.ARGB_8888, bitmap.isMutable());
    }

    // 缓存回退沿用原帧的时间和序号，不把再次借用视为刷新。
    public long version() { return owner == null ? 0 : owner.version; }
    public long startedAt() { return owner == null ? 0 : owner.startedAt; }
    public Channel channel() { return owner == null ? Channel.EXTERNAL : owner.channel; }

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

        final long version;
        final Channel channel;
        final long startedAt;
        final int rotation;
        final DisplaySession.FrameInfo info;

        Owner(Bitmap bitmap, Channel channel, long startedAt, int rotation, DisplaySession.FrameInfo info) {
            this.rotation = rotation;
            this.info = info;
            this.version = info == null ? versions.incrementAndGet() : info.version();
            this.channel = channel;
            this.startedAt = startedAt;
            this.bitmap = bitmap;
        }

        synchronized ScreenFrame acquire() {
            references++;
            return new ScreenFrame(bitmap, this);
        }

        synchronized boolean transfer() {
            if (references != 1) return false;
            references = 0;
            return true;
        }

        synchronized void release() {
            if (--references == 0 && !bitmap.isRecycled()) bitmap.recycle();
        }
    }

    // 更换缓存与取得新租约必须原子完成，避免并发回调在调用者拿到图片前就将它释放。
    public static final class Cache {
        private Owner current;
        private final Channel channel;

        public Cache() { this(Channel.EXTERNAL); }

        public Cache(Channel channel) { this.channel = channel; }

        public ScreenFrame publish(Bitmap bitmap) {
            return publish(bitmap, SystemClock.uptimeMillis());
        }

        // 并发请求晚返回时不能用较早的一帧覆盖较新的缓存。
        public ScreenFrame publish(Bitmap bitmap, long startedAt) {
            return publish(bitmap, startedAt, -1);
        }

        synchronized ScreenFrame publish(Bitmap bitmap, long startedAt, int rotation) {
            if (bitmap != null && current != null && current.bitmap != bitmap && current.startedAt > startedAt) {
                bitmap.recycle();
                return acquire();
            }
            if (bitmap != null && (current == null || current.bitmap != bitmap)) {
                clear();
                current = new Owner(bitmap, channel, startedAt, rotation, null);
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
