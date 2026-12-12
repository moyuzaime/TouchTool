package top.bogey.touch_tool.service.display;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Display;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.utils.AppLog;

// 任务虚拟屏会话：ImageReader 的 Surface 交给特权进程建屏，画面帧在独立线程收。
// 方案 v3 增强：
//  - A1 建屏参数化：profile + 修复「只改 DPI」时的 early-return（必须下发 resizeDisplay）；
//  - A3 生命周期：建屏时按策略决定是否带 DESTROY_CONTENT_ON_REMOVAL；
//  - C1 帧按需化：消费者引用计数，没人看图时不 copyFrame；
//  - C3 黑屏探测：连续全黑帧 + 时间窗判定「拒绝副屏」；
//  - B2 IME 策略结果回传；A5 屏方向锁定。
public final class DisplaySession {
    private static final String TAG = "虚拟屏";
    // 收帧默认上限：10 帧/秒（任务截图/识别够用、省电）；预览悬浮窗会临时调到 30 帧
    // 收帧上限：0 = 跟随系统支持的最高帧率（虚拟屏合成帧率），>0 时按配置值节流
    private static final int DEFAULT_MAX_FPS = 0;
    // 尺寸/旋转检查的最小间隔：每次取屏都查一次太频繁，1 秒一次足够
    private static final long GEOMETRY_CHECK_INTERVAL_MS = 1000;
    // 黑屏探测：连续帧数与最短时间窗，避免把深色主题/冷启动首帧误判成「拒绝副屏」
    private static final int PROBE_BLACK_FRAMES = 12;
    private static final long PROBE_BLACK_WINDOW_MS = 1500;
    private static final long PROBE_TIMEOUT_MS = 6000;
    private static final int PROBE_SAMPLE_COLUMNS = 24;
    private static final int PROBE_SAMPLE_ROWS = 24;
    private static final int PROBE_DARK_LUMINANCE = 6;

    // 活跃会话表：特权服务断开时统一标记失效，下一次动作据此重建
    private static final Set<DisplaySession> SESSIONS = Collections.newSetFromMap(new ConcurrentHashMap<>());

    public enum RenderProbe {
        UNKNOWN, RENDERING, BLACK, SECURE
    }

    // 帧监听（预览悬浮窗用）：回调在收帧线程上执行；帧来自双缓冲，绘制期间不会被下一帧覆盖
    public interface FrameListener {
        void onFrame(Bitmap frame, int version);
    }

    private final IDisplayService service;
    private final HandlerThread thread;
    private final Handler handler;
    private final int id;
    private final DisplayProfile profile;
    private final int flagsPreset;
    private final DisplayKeepAlivePolicy keepAlivePolicy;
    // 屏尺寸/密度会随主屏旋转、分屏调整变化，resize 时整体替换
    private volatile ImageReader reader;
    private volatile int width;
    private volatile int height;
    private volatile int densityDpi;
    // 建屏后从特权侧读回的实际 flags 与 IME 策略（A4/B2）
    private volatile int actualFlags = 0;
    private volatile int imePolicy = -1;
    // 方向锁定：-1 未锁定；0..3 对应 0/90/180/270
    private volatile int rotationLock = -1;

    private final Object geometryLock = new Object();
    private long lastGeometryCheckAt = 0;

    private volatile int displayId = -1;
    private volatile boolean released = false;
    // 特权服务断开后旧屏已不可用；不在断开回调里直接 release，只打标记，由下一次动作清理
    private volatile boolean invalidated = false;

    private final Object frameLock = new Object();
    // 整帧位图：宽度就是屏宽（逐行压紧，不再带 rowStride 填充），因此可以零拷贝共享
    private Bitmap fullFrame;
    private byte[] frameBytes;
    private int frameWidth;
    private int frameHeight;
    private long lastFrameAt = 0;
    private long lastFrameTimestamp = 0;
    private volatile int frameVersion = 0;
    // 没有消费者时也记录「来过多新的帧」，挂机场景用它判断屏是否仍在渲染
    private volatile long lastImageTimestamp = 0;
    private volatile int imageVersion = 0;

    // 画面消费者：预览/截图/变化检测各算一个；无消费者时只 acquire+close，不做整帧拷贝
    private final Set<Object> consumers = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final Object probeToken = new Object();
    private volatile boolean probeActive = false;
    private volatile RenderProbe probeResult = RenderProbe.UNKNOWN;
    private int probeDarkFrames = 0;
    private long probeStartedAt = 0;

    // 收帧帧率上限：默认 10（任务截图/识别够用），预览悬浮窗临时调到 30
    private volatile int maxFps = DEFAULT_MAX_FPS;
    // 帧监听者（预览悬浮窗）：回调在收帧线程上执行，consumer 计数保证有人看时才拷贝整帧
    private final List<FrameListener> frameListeners = new CopyOnWriteArrayList<>();
    // 预览双缓冲：回调绘制期间（≤33ms）下一帧写另一块，避免画面撕裂
    private final Bitmap[] previewBuffers = new Bitmap[2];
    private int previewIndex = 0;
    private final Object previewLock = new Object();

    private static final AtomicInteger NEXT_ID = new AtomicInteger(0);
    // 最近一次建屏的实际 flags 与参数（A4 自检回显，设置页展示）
    private static volatile int lastCreatedFlags = 0;
    private static volatile String lastCreatedProfile = "";

    public static int getLastCreatedFlags() {
        return lastCreatedFlags;
    }

    public static String getLastCreatedProfile() {
        return lastCreatedProfile;
    }

    private DisplaySession(IDisplayService service, DisplayProfile profile, int flagsPreset,
                           DisplayKeepAlivePolicy keepAlivePolicy, int width, int height, int densityDpi) {
        this.service = service;
        this.profile = profile == null ? DisplayProfile.followMain() : profile;
        this.flagsPreset = DisplayFlags.clampPreset(flagsPreset);
        this.keepAlivePolicy = keepAlivePolicy == null ? DisplayKeepAlivePolicy.destroy() : keepAlivePolicy;
        this.width = Math.max(width, 1);
        this.height = Math.max(height, 1);
        this.densityDpi = densityDpi <= 0 ? 320 : densityDpi;
        this.id = NEXT_ID.incrementAndGet();
        this.reader = ImageReader.newInstance(this.width, this.height, PixelFormat.RGBA_8888, 2);
        this.thread = new HandlerThread("task-display-" + id);
        this.thread.start();
        this.handler = new Handler(thread.getLooper());
        reader.setOnImageAvailableListener(this::onImageAvailable, handler);
        SESSIONS.add(this);
    }

    // 建屏并返回会话（旧签名：跟随主屏 + 默认 flags + 用完销毁），供自检等简单场景使用
    public static DisplaySession create(IDisplayService service, int width, int height, int densityDpi) {
        return create(service, DisplayProfile.followMain(), DisplayFlags.PRESET_DEFAULT,
                DisplayKeepAlivePolicy.destroy(), width, height, densityDpi);
    }

    // 建屏并返回会话：profile 决定尺寸/DPI；flagsPreset 决定 flags；keepAlive 决定是否销毁内容
    public static DisplaySession create(IDisplayService service, DisplayProfile profile, int flagsPreset,
                                        DisplayKeepAlivePolicy keepAlivePolicy,
                                        int mainWidth, int mainHeight, int mainDensityDpi) {
        if (service == null) throw new IllegalStateException("无显示能力通道");
        DisplayProfile safeProfile = profile == null ? DisplayProfile.followMain() : profile;
        DisplayKeepAlivePolicy policy = keepAlivePolicy == null ? DisplayKeepAlivePolicy.destroy() : keepAlivePolicy;
        DisplayProfile.Resolution resolution = safeProfile.resolve(mainWidth, mainHeight, mainDensityDpi);
        DisplaySession session = new DisplaySession(service, safeProfile, flagsPreset, policy,
                resolution.width, resolution.height, resolution.densityDpi);
        try {
            session.ensureDisplay();
            return session;
        } catch (Throwable e) {
            session.release();
            throw e;
        }
    }

    // 懒建屏：已建好直接返回 displayId
    public synchronized int ensureDisplay() {
        if (released) throw new IllegalStateException("会话已释放");
        if (displayId > 0) return displayId;
        // 新进程第一次建屏前先清理上一进程留下的屏（同一服务实例只做一次）
        DisplayBootstrap.ensureClean(service);
        int newDisplayId = service.createDisplayEx(reader.getSurface(), width, height, densityDpi,
                flagsPreset, keepAlivePolicy.destroyContentOnRemoval());
        if (newDisplayId <= 0) {
            // 兼容旧通道实现：没有扩展建屏方法时退回旧方法
            newDisplayId = service.createDisplay(reader.getSurface(), width, height, densityDpi);
        }
        if (newDisplayId <= 0) throw new IllegalStateException("createDisplay 失败：" + newDisplayId);
        displayId = newDisplayId;
        DisplayBootstrap.markDisplayCreated();
        actualFlags = service.getDisplayFlags(displayId);
        imePolicy = service.getDisplayImePolicy(displayId);
        lastCreatedFlags = actualFlags;
        lastCreatedProfile = profile.label() + " " + width + "×" + height + "@" + densityDpi;
        return newDisplayId;
    }

    public int getDisplayId() {
        return displayId;
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    public int getDensityDpi() {
        return densityDpi;
    }

    // 实际建屏 flags（自检回显；旧通道返回 0）
    public int getActualFlags() {
        return actualFlags;
    }

    // IME 策略：-1 不可用/未知，0 无策略，1 分屏策略（B2）
    public int getImePolicy() {
        return imePolicy;
    }

    public int getFlagsPreset() {
        return flagsPreset;
    }

    public DisplayKeepAlivePolicy getKeepAlivePolicy() {
        return keepAlivePolicy;
    }

    public DisplayProfile getProfile() {
        return profile;
    }

    public int getRotationLock() {
        return rotationLock;
    }

    public boolean isReleased() {
        return released;
    }

    // 特权服务断开后标记失效：不阻塞断开回调，由任务下一次动作清理并重建
    public void invalidate() {
        invalidated = true;
    }

    // 会话是否还能用：已释放或被标记失效都不能再取帧/下发手势
    public boolean isUsable() {
        return !released && !invalidated;
    }

    // 特权服务断开：所有会话统一标记失效（只打标记，不做 Binder 调用）
    public static void invalidateAll() {
        for (DisplaySession session : SESSIONS) {
            session.invalidate();
        }
    }

    // 跟随主屏尺寸/旋转（A1）：profile 优先于主屏；方向锁定只作用在显示旋转（user-rotation）上，
    // 不在这里对调宽高——对调后应用窗口会以兼容模式落在横屏帧的一侧，帧内容只剩局部。
    public boolean syncGeometry(boolean force) {
        if (released) return false;
        if (displayId <= 0) return false;
        long now = SystemClock.uptimeMillis();
        if (!force && now - lastGeometryCheckAt < GEOMETRY_CHECK_INTERVAL_MS) return false;
        lastGeometryCheckAt = now;
        try {
            int[] main = mainMetrics();
            DisplayProfile.Resolution target = profile.resolve(main[0], main[1], main[2]);
            int targetWidth = target.width;
            int targetHeight = target.height;
            int targetDpi = target.densityDpi;
            if (targetWidth == width && targetHeight == height && targetDpi == densityDpi) {
                return false;
            }
            return resize(targetWidth, targetHeight, targetDpi);
        } catch (Throwable e) {
            AppLog.e(TAG, "同步虚拟屏尺寸失败", e);
            return false;
        }
    }

    // 主屏真实尺寸与密度
    public static int[] mainMetrics() {
        int width = 0;
        int height = 0;
        int dpi = 0;
        try {
            DisplayManager manager = (DisplayManager) MainApplication.getInstance().getSystemService(Context.DISPLAY_SERVICE);
            if (manager != null) {
                Display display = manager.getDisplay(Display.DEFAULT_DISPLAY);
                DisplayMetrics metrics = new DisplayMetrics();
                if (display != null) display.getRealMetrics(metrics);
                width = metrics.widthPixels;
                height = metrics.heightPixels;
                dpi = metrics.densityDpi;
            }
        } catch (Throwable e) {
            AppLog.e(TAG, "取主屏尺寸失败", e);
        }
        if (width <= 0 || height <= 0) {
            DisplayMetrics metrics = MainApplication.getInstance().getResources().getDisplayMetrics();
            width = metrics.widthPixels;
            height = metrics.heightPixels;
            dpi = metrics.densityDpi;
        }
        return new int[]{Math.max(width, 1), Math.max(height, 1), dpi <= 0 ? 320 : dpi};
    }

    // 换尺寸/密度（A1）：新建 ImageReader 把 Surface 交给特权进程 resize，再关闭旧 reader。
    // 只改 DPI（尺寸不变）也必须下发 resizeDisplay —— 旧实现直接 return 导致 dpi-only 无效。
    public boolean resize(int newWidth, int newHeight, int newDensityDpi) {
        if (released) return false;
        if (newWidth <= 0 || newHeight <= 0) return false;
        synchronized (geometryLock) {
            if (released) return false;
            int id = displayId;
            if (id <= 0) return false;
            int dpi = newDensityDpi <= 0 ? densityDpi : newDensityDpi;
            if (newWidth == width && newHeight == height && dpi == densityDpi) return true;
            if (newWidth == width && newHeight == height) {
                // 只改 DPI：复用当前 reader 的 Surface，但仍要透传给特权侧
                boolean ok = service.resizeDisplay(id, reader.getSurface(), width, height, dpi);
                if (ok) {
                    densityDpi = dpi;
                    AppLog.d(TAG, "虚拟屏 DPI " + width + "x" + height + " -> " + dpi);
                } else {
                    AppLog.e(TAG, "虚拟屏 DPI 调整失败，保持 " + densityDpi);
                }
                return ok;
            }
            ImageReader newReader = null;
            try {
                newReader = ImageReader.newInstance(newWidth, newHeight, PixelFormat.RGBA_8888, 2);
                newReader.setOnImageAvailableListener(this::onImageAvailable, handler);
                if (!service.resizeDisplay(id, newReader.getSurface(), newWidth, newHeight, dpi)) {
                    closeQuietly(newReader);
                    AppLog.e(TAG, "虚拟屏 resize 失败，保持原尺寸 " + width + "x" + height);
                    return false;
                }
                ImageReader oldReader = reader;
                reader = newReader;
                int oldWidth = width;
                int oldHeight = height;
                width = newWidth;
                height = newHeight;
                densityDpi = dpi;
                synchronized (frameLock) {
                    if (fullFrame != null && !fullFrame.isRecycled()) fullFrame.recycle();
                    fullFrame = null;
                    frameBytes = null;
                    frameWidth = 0;
                    frameHeight = 0;
                    frameVersion++;
                }
                if (oldReader != null) {
                    try {
                        oldReader.setOnImageAvailableListener(null, null);
                        oldReader.close();
                    } catch (Throwable ignored) {
                    }
                }
                AppLog.d(TAG, "虚拟屏尺寸 " + oldWidth + "x" + oldHeight + " -> " + newWidth + "x" + newHeight);
                return true;
            } catch (Throwable e) {
                closeQuietly(newReader);
                AppLog.e(TAG, "调整虚拟屏尺寸失败", e);
                return false;
            }
        }
    }

    // 屏方向锁定（A5）：先下发 user-rotation 命令，再按锁定方向调整 surface 尺寸；低版本返回 false 由调用方降级
    public boolean applyRotationLock(int rotation) {
        if (released || displayId <= 0) return false;
        if (!DisplayRotation.isSupported(android.os.Build.VERSION.SDK_INT)) {
            AppLog.e(TAG, "当前系统不支持按屏方向锁定（需要 Android 12+）");
            return false;
        }
        boolean sent = rotation < 0
                ? service.setDisplayRotation(displayId, -1)
                : service.setDisplayRotation(displayId, rotation);
        if (!sent) {
            AppLog.e(TAG, "方向锁定命令下发失败，保持跟随主屏");
            return false;
        }
        rotationLock = rotation;
        // 锁定后只下发 user-rotation，不改变虚拟屏尺寸：尺寸跟着应用方向对调后，
        // 竖屏启动画面（如游戏的 TIMI 页）会在横屏帧里只占局部，截图/预览/识别都受影响。
        return true;
    }

    // 消费者引用计数（C1）：预览/截图/变化检测各自持有一个 token；没有消费者时不拷贝整帧
    public void addConsumer(Object token) {
        if (token == null || released) return;
        consumers.add(token);
    }

    public void removeConsumer(Object token) {
        if (token == null) return;
        consumers.remove(token);
    }

    // 收帧帧率上限：0 = 跟随系统支持的最高帧率；>0 时按配置值节流
    public void setMaxFps(int fps) {
        maxFps = Math.max(0, Math.min(120, fps));
    }

    public int getMaxFps() {
        return maxFps;
    }

    // 实际生效的收帧上限：未显式配置时取虚拟屏刷新率（系统合成帧率），取不到退回主屏/60
    public int effectiveMaxFps() {
        int configured = maxFps;
        if (configured > 0) return configured;
        try {
            DisplayManager manager = (DisplayManager) MainApplication.getInstance()
                    .getSystemService(Context.DISPLAY_SERVICE);
            if (manager != null) {
                Display display = manager.getDisplay(displayId);
                if (display != null) {
                    float rate = display.getRefreshRate();
                    if (rate >= 1f) return Math.min(120, Math.max(1, Math.round(rate)));
                }
                Display main = manager.getDisplay(Display.DEFAULT_DISPLAY);
                if (main != null) {
                    float rate = main.getRefreshRate();
                    if (rate >= 1f) return Math.min(120, Math.max(1, Math.round(rate)));
                }
            }
        } catch (Throwable ignored) {
        }
        return 60;
    }

    // 屏当前显示旋转（Surface.ROTATION_*，0/1/2/3），取不到返回 0
    public int getDisplayRotation() {
        try {
            DisplayManager manager = (DisplayManager) MainApplication.getInstance()
                    .getSystemService(Context.DISPLAY_SERVICE);
            Display display = manager == null ? null : manager.getDisplay(displayId);
            return display == null ? 0 : display.getRotation();
        } catch (Throwable ignored) {
            return 0;
        }
    }

    // 注册帧监听：回调在收帧线程上执行；监听者同时计入消费者，没人看时不拷贝整帧。
    // 允许重复注册同一监听（预览悬浮窗在会话重建后会再挂一次），内部去重。
    public void addFrameListener(FrameListener listener) {
        if (listener == null || released) return;
        if (!frameListeners.contains(listener)) {
            frameListeners.add(listener);
        }
        consumers.add(listener);
    }

    public void removeFrameListener(FrameListener listener) {
        if (listener == null) return;
        frameListeners.remove(listener);
        consumers.remove(listener);
    }

    public int getConsumerCount() {
        return consumers.size() + (probeActive ? 1 : 0);
    }

    public boolean hasFrame() {
        synchronized (frameLock) {
            return fullFrame != null && !fullFrame.isRecycled() && frameWidth > 0;
        }
    }

    // 最近一帧的帧时间戳（Image.getTimestamp），没有帧返回 0
    public long getLastFrameTimestamp() {
        synchronized (frameLock) {
            return lastFrameTimestamp == 0 ? lastImageTimestamp : lastFrameTimestamp;
        }
    }

    // 帧序号：等待画面变化时用它判断有没有新帧（有消费者时才有意义）
    public int getFrameVersion() {
        return frameVersion;
    }

    // 收到过多少帧（不依赖是否拷贝）：挂机时自查屏是否还在渲染
    public int getImageVersion() {
        return imageVersion;
    }

    private void onImageAvailable(ImageReader imageReader) {
        // resize 后旧 reader 可能还有排队回调：直接丢弃，避免拿到已释放的 buffer（buffer is inaccessible）
        if (imageReader != reader) {
            try {
                Image stale = imageReader.acquireLatestImage();
                if (stale != null) stale.close();
            } catch (Throwable ignored) {
            }
            return;
        }
        Image image = null;
        try {
            image = imageReader.acquireLatestImage();
            if (image == null) return;
            imageVersion++;
            lastImageTimestamp = image.getTimestamp();
            // 限速：距上次处理不足 1000/fps 毫秒就跳过这一帧（acquireLatestImage 已丢弃更旧的帧）；
            // fps 未配置时跟随系统最高帧率（虚拟屏合成帧率）
            long now = SystemClock.uptimeMillis();
            int fps = effectiveMaxFps();
            if (now - lastFrameAt < 1000L / Math.max(1, fps)) return;
            // 没有消费者（且没有黑屏探测）时不拷贝整帧，只保留时间戳
            if (consumers.isEmpty() && !probeActive) return;
            lastFrameAt = now;
            copyFrame(image);
            dispatchPreviewFrame();
        } catch (Throwable e) {
            AppLog.e(TAG, "收帧失败", e);
        } finally {
            if (image != null) {
                try {
                    image.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    // 把一帧拷进可复用的整帧位图：逐行压紧到屏宽，行尾填充直接丢弃
    private void copyFrame(Image image) {
        Image.Plane plane = image.getPlanes()[0];
        ByteBuffer buffer = plane.getBuffer();
        int pixelStride = plane.getPixelStride();
        int rowStride = plane.getRowStride();
        int imageWidth = image.getWidth();
        int imageHeight = image.getHeight();
        // 本实现按 RGBA_8888 处理，每像素 4 字节
        if (pixelStride != 4 || rowStride <= 0 || imageWidth <= 0 || imageHeight <= 0) return;
        int rowBytes = imageWidth * 4;
        if (rowStride < rowBytes) return;
        int need = rowBytes * imageHeight;

        synchronized (frameLock) {
            if (fullFrame == null || fullFrame.isRecycled()
                    || fullFrame.getWidth() != imageWidth || fullFrame.getHeight() != imageHeight) {
                if (fullFrame != null && !fullFrame.isRecycled()) fullFrame.recycle();
                fullFrame = Bitmap.createBitmap(imageWidth, imageHeight, Bitmap.Config.ARGB_8888);
            }
            if (rowStride == rowBytes) {
                // 没有行填充：直接整块拷进位图（大部分机型走这里）
                buffer.rewind();
                fullFrame.copyPixelsFromBuffer(buffer);
            } else {
                // 有行填充：逐行压紧，避开一次额外的临时位图
                if (frameBytes == null || frameBytes.length < need) frameBytes = new byte[need];
                buffer.rewind();
                for (int y = 0; y < imageHeight; y++) {
                    int len = Math.min(rowBytes, buffer.remaining());
                    if (len <= 0) break;
                    buffer.get(frameBytes, y * rowBytes, len);
                    int skip = rowStride - len;
                    if (skip > 0 && buffer.remaining() >= skip) buffer.position(buffer.position() + skip);
                }
                fullFrame.copyPixelsFromBuffer(ByteBuffer.wrap(frameBytes, 0, need));
            }
            frameWidth = imageWidth;
            frameHeight = imageHeight;
            // 帧时间戳取 Image 自己的，不用「复制完成的时刻」
            lastFrameTimestamp = image.getTimestamp();
            frameVersion++;
            if (probeActive) analyzeProbeFrame();
        }
    }

    // 帧线程分发：双缓冲拷贝后回调监听者；绘制期间下一帧写另一块，避免画面撕裂
    private void dispatchPreviewFrame() {
        List<FrameListener> listeners = frameListeners;
        if (listeners.isEmpty()) return;
        synchronized (frameLock) {
            Bitmap source = fullFrame;
            if (source == null || source.isRecycled()) return;
            Bitmap target;
            synchronized (previewLock) {
                int index = previewIndex;
                previewIndex = 1 - index;
                target = previewBuffers[index];
                if (target == null || target.isRecycled()
                        || target.getWidth() != source.getWidth()
                        || target.getHeight() != source.getHeight()) {
                    if (target != null && !target.isRecycled()) target.recycle();
                    target = Bitmap.createBitmap(source.getWidth(), source.getHeight(), Bitmap.Config.ARGB_8888);
                    previewBuffers[index] = target;
                }
                Canvas canvas = new Canvas(target);
                canvas.drawBitmap(source, 0, 0, null);
            }
            int version = frameVersion;
            for (FrameListener listener : listeners) {
                try {
                    listener.onFrame(target, version);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    // 最近一帧的位图副本（已按屏宽高裁剪），调用方负责回收；没有帧返回 null
    public Bitmap latestFrameBitmap() {
        synchronized (frameLock) {
            if (fullFrame == null || fullFrame.isRecycled()) return null;
            return fullFrame.copy(Bitmap.Config.ARGB_8888, false);
        }
    }

    // 只读共享位图 + 版本号（C1 零拷贝读）：调用方不得 recycle，需要独占时用 latestFrameBitmap()
    public Bitmap latestFrameShared() {
        synchronized (frameLock) {
            if (fullFrame == null || fullFrame.isRecycled()) return null;
            return fullFrame;
        }
    }

    // 最近一帧编码：quality=100 用 PNG（无损、体积大）；更低质量改用 JPEG（截图存证/预览够用）。
    // PNG 本身忽略 quality 参数，要真正降体积只能换编码格式。
    public byte[] latestFramePng(int quality) {
        Bitmap bitmap = latestFrameShared();
        if (bitmap == null) return null;
        Bitmap compressed = bitmap;
        boolean copy = quality < 100;
        if (copy) {
            compressed = bitmap.copy(Bitmap.Config.ARGB_8888, false);
            if (compressed == null) return null;
        }
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            if (quality >= 100) {
                compressed.compress(Bitmap.CompressFormat.PNG, 100, output);
            } else {
                compressed.compress(Bitmap.CompressFormat.JPEG, Math.max(1, Math.min(100, quality)), output);
            }
            return output.toByteArray();
        } catch (Throwable e) {
            AppLog.e(TAG, "编码画面失败", e);
            return null;
        } finally {
            if (copy && compressed != null && !compressed.isRecycled()) compressed.recycle();
        }
    }

    // 兼容旧调用：PNG 无损
    public byte[] latestFramePng() {
        return latestFramePng(100);
    }

    // 黑屏探测（C3）：启动 App 后调用；连续全黑帧达到阈值且持续 1.5 秒才判定「拒绝副屏」
    public void startRenderProbe() {
        if (released) return;
        probeActive = true;
        probeResult = RenderProbe.UNKNOWN;
        probeDarkFrames = 0;
        probeStartedAt = SystemClock.uptimeMillis();
        consumers.add(probeToken);
        handler.postDelayed(this::finishProbeByTimeout, PROBE_TIMEOUT_MS);
    }

    public RenderProbe getRenderProbeResult() {
        return probeResult;
    }

    public boolean isRenderProbeActive() {
        return probeActive;
    }

    // 顶层窗口带 FLAG_SECURE：安全页只能黑屏，直接判定为 SECURE（不算建屏失败）
    public void markSecureWindow() {
        if (probeActive) resolveProbe(RenderProbe.SECURE);
    }

    private void analyzeProbeFrame() {
        Bitmap bitmap = fullFrame;
        if (bitmap == null || bitmap.isRecycled()) return;
        long now = SystemClock.uptimeMillis();
        boolean dark = isDarkFrame(bitmap);
        if (dark) {
            probeDarkFrames++;
            if (probeDarkFrames >= PROBE_BLACK_FRAMES && now - probeStartedAt >= PROBE_BLACK_WINDOW_MS) {
                resolveProbe(RenderProbe.BLACK);
            }
        } else {
            // 有过正常画面：说明屏在正常渲染，探测提前结束
            if (now - probeStartedAt >= PROBE_BLACK_WINDOW_MS) {
                resolveProbe(RenderProbe.RENDERING);
            }
        }
    }

    private void finishProbeByTimeout() {
        if (!probeActive) return;
        resolveProbe(probeDarkFrames >= PROBE_BLACK_FRAMES ? RenderProbe.BLACK : RenderProbe.UNKNOWN);
    }

    private void resolveProbe(RenderProbe result) {
        probeActive = false;
        probeResult = result;
        consumers.remove(probeToken);
        if (result == RenderProbe.BLACK) {
            AppLog.e(TAG, "连续 " + probeDarkFrames + " 帧全黑且窗口非 FLAG_SECURE，判定该应用拒绝在副屏渲染");
        }
    }

    // 稀疏采样亮度：全黑判定用，不做全图统计
    private static boolean isDarkFrame(Bitmap bitmap) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        long max = 0;
        for (int row = 0; row < PROBE_SAMPLE_ROWS; row++) {
            for (int column = 0; column < PROBE_SAMPLE_COLUMNS; column++) {
                int x = (int) ((column + 0.5) * width / PROBE_SAMPLE_COLUMNS);
                int y = (int) ((row + 0.5) * height / PROBE_SAMPLE_ROWS);
                x = Math.max(0, Math.min(width - 1, x));
                y = Math.max(0, Math.min(height - 1, y));
                int color = bitmap.getPixel(x, y);
                long luminance = (int) (((color >> 16 & 0xFF) * 299 + (color >> 8 & 0xFF) * 587 + (color & 0xFF) * 114) / 1000.0);
                if (luminance > max) max = luminance;
                if (max > PROBE_DARK_LUMINANCE) return false;
            }
        }
        return max <= PROBE_DARK_LUMINANCE;
    }

    // 释放：先放屏（DESTROY_CONTENT_ON_REMOVAL 会结束屏上的 App 窗口）再关 reader 与线程
    public void release() {
        synchronized (geometryLock) {
            if (released) return;
            released = true;
            SESSIONS.remove(this);
            int id = displayId;
            displayId = -1;
            if (id > 0 && service != null) {
                try {
                    service.releaseDisplay(id);
                } catch (Throwable e) {
                    AppLog.e(TAG, "释放虚拟屏失败", e);
                }
            }
            ImageReader current = reader;
            if (current != null) {
                try {
                    current.setOnImageAvailableListener(null, null);
                    current.close();
                } catch (Throwable ignored) {
                }
            }
            synchronized (frameLock) {
                if (fullFrame != null && !fullFrame.isRecycled()) fullFrame.recycle();
                fullFrame = null;
                frameBytes = null;
                synchronized (previewLock) {
                    for (int i = 0; i < previewBuffers.length; i++) {
                        if (previewBuffers[i] != null && !previewBuffers[i].isRecycled()) {
                            previewBuffers[i].recycle();
                        }
                        previewBuffers[i] = null;
                    }
                }
            }
            frameListeners.clear();
            consumers.clear();
            try {
                thread.quitSafely();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void closeQuietly(ImageReader imageReader) {
        if (imageReader == null) return;
        try {
            imageReader.close();
        } catch (Throwable ignored) {
        }
    }
}
