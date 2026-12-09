package top.bogey.touch_tool.service.display;

import android.graphics.SurfaceTexture;
import android.view.Surface;

import top.bogey.touch_tool.utils.AppLog;

// 窗口化 / 嵌入式虚拟屏（A6）：由 TextureView 的 SurfaceTexture 提供 Surface，
// 经 AIDL 交给特权侧建屏，画面直接合成到自己的窗口里；触摸按纹理坐标反算成屏坐标注入。
// 与 DisplaySession（ImageReader 取帧）互斥使用：同一条链路不再额外抢 ImageReader。
public final class WindowedDisplaySession {
    private static final String TAG = "虚拟屏";

    private final IDisplayService service;
    private final DisplayProfile profile;
    private final int flagsPreset;
    private final SurfaceTexture surfaceTexture;
    private volatile Surface surface;
    private volatile int displayId = -1;
    private volatile int width;
    private volatile int height;
    private volatile int densityDpi;
    private volatile boolean released = false;

    public WindowedDisplaySession(IDisplayService service, DisplayProfile profile, int flagsPreset,
                                  SurfaceTexture surfaceTexture, int width, int height, int densityDpi) {
        this.service = service;
        this.profile = profile == null ? DisplayProfile.followMain() : profile;
        this.flagsPreset = DisplayFlags.clampPreset(flagsPreset);
        this.surfaceTexture = surfaceTexture;
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
        this.densityDpi = densityDpi <= 0 ? 320 : densityDpi;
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

    public boolean isReleased() {
        return released;
    }

    // 建屏：SurfaceTexture 由 TextureView 提供，先创建 Surface 再交给特权侧
    public synchronized int ensureDisplay() {
        if (released) throw new IllegalStateException("窗口化会话已释放");
        if (displayId > 0) return displayId;
        if (surfaceTexture == null) throw new IllegalStateException("TextureView 尚未就绪");
        surfaceTexture.setDefaultBufferSize(width, height);
        surface = new Surface(surfaceTexture);
        // 窗口化同样先对账，避免新进程建屏前还挂着上一进程的残留
        DisplayBootstrap.ensureClean(service);
        int id = service.createDisplayEx(surface, width, height, densityDpi, flagsPreset, true);
        if (id <= 0) {
            // 兼容旧通道：没有扩展建屏方法时退回旧方法
            id = service.createDisplay(surface, width, height, densityDpi);
        }
        if (id <= 0) {
            releaseSurface();
            throw new IllegalStateException("窗口化建屏失败：" + id);
        }
        displayId = id;
        DisplayBootstrap.markDisplayCreated();
        return id;
    }

    // 窗口尺寸变化：重建 SurfaceTexture 的默认缓冲并让特权侧 resize（A6）
    public synchronized boolean resize(int newWidth, int newHeight, int newDensityDpi) {
        if (released || displayId <= 0) return false;
        if (newWidth <= 0 || newHeight <= 0) return false;
        if (newWidth == width && newHeight == height
                && (newDensityDpi <= 0 || newDensityDpi == densityDpi)) return true;
        int dpi = newDensityDpi <= 0 ? densityDpi : newDensityDpi;
        try {
            surfaceTexture.setDefaultBufferSize(newWidth, newHeight);
            boolean ok = service.resizeDisplay(displayId, surface, newWidth, newHeight, dpi);
            if (!ok) {
                AppLog.e(TAG, "窗口化 resize 失败，保持原尺寸 " + width + "x" + height);
                return false;
            }
            width = newWidth;
            height = newHeight;
            densityDpi = dpi;
            return true;
        } catch (Throwable e) {
            AppLog.e(TAG, "窗口化 resize 异常", e);
            return false;
        }
    }

    // 视图坐标 → 屏坐标：窗口里看到的画面是整块屏等比缩放，触摸要按比例反算
    public int[] mapTouch(float viewX, float viewY, int viewWidth, int viewHeight) {
        return mapTouch(viewX, viewY, viewWidth, viewHeight, width, height);
    }

    // 纯计算版本：便于单测（A6 坐标反算）
    public static int[] mapTouch(float viewX, float viewY, int viewWidth, int viewHeight,
                                 int displayWidth, int displayHeight) {
        if (viewWidth <= 0 || viewHeight <= 0 || displayWidth <= 0 || displayHeight <= 0) {
            return new int[]{0, 0};
        }
        float scaleX = (float) displayWidth / viewWidth;
        float scaleY = (float) displayHeight / viewHeight;
        int x = Math.round(Math.max(0, Math.min(viewWidth, viewX)) * scaleX);
        int y = Math.round(Math.max(0, Math.min(viewHeight, viewY)) * scaleY);
        return new int[]{Math.max(0, Math.min(displayWidth - 1, x)),
                Math.max(0, Math.min(displayHeight - 1, y))};
    }

    public boolean injectTap(int x, int y) {
        if (displayId <= 0 || released) return false;
        return service.injectTap(displayId, x, y);
    }

    public boolean startApp(String packageName) {
        if (displayId <= 0 || released) return false;
        return service.startApp(displayId, packageName) == IDisplayService.START_OK;
    }

    public void release() {
        synchronized (this) {
            if (released) return;
            released = true;
            int id = displayId;
            displayId = -1;
            if (id > 0) {
                try {
                    service.releaseDisplay(id);
                } catch (Throwable e) {
                    AppLog.e(TAG, "释放窗口化虚拟屏失败", e);
                }
            }
            releaseSurface();
        }
    }

    private void releaseSurface() {
        Surface current = surface;
        surface = null;
        if (current != null) {
            try {
                current.release();
            } catch (Throwable ignored) {
            }
        }
    }
}
