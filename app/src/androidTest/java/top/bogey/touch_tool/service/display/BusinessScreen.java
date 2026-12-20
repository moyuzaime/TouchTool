package top.bogey.touch_tool.service.display;

import android.app.Activity;
import android.app.Presentation;
import android.app.UiAutomation;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import androidx.test.platform.app.InstrumentationRegistry;

import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.engine.PrivateDisplayChannel;

/** 真实业务页。只向本次创建的私有屏定向发送系统输入，绝不回退默认屏。 */
public final class BusinessScreen implements AutoCloseable {
    public static final int WIDTH = 720, HEIGHT = 1080, COLOR = 0xffff00ff;
    public static final String TEXT = "TEST 4826";

    public static Rect ocrArea() { return new Rect(80, 100, 640, 300); }
    public static Rect imageArea() { return new Rect(200, 320, 520, 620); }
    public static Rect colorArea() { return new Rect(240, 620, 480, 780); }
    public static Rect target() { return new Rect(336, 416, 384, 464); }
    public static Bitmap template() { return DisplayTestActivity.imageTarget(); }

    private final PrivateDisplayChannel channel = new PrivateDisplayChannel(true);
    private final DisplayManager manager = Bench.app.getSystemService(DisplayManager.class);
    private final UiAutomation automation;
    private final DisplaySession session;
    private final int id;
    private final Pattern identity;
    private final int nonce = ThreadLocalRandom.current().nextInt(1, 1 << 24);
    private Presentation presentation;
    private Page page;
    private volatile boolean failed, closed;
    private volatile int sequence;
    private int captured = -1;

    private BusinessScreen() {
        automation = InstrumentationRegistry.getInstrumentation()
                .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        session = DisplaySession.create(channel, DisplayProfile.custom(WIDTH, HEIGHT, 240),
                DisplayFlags.PRESET_DEFAULT, DisplayKeepAlivePolicy.destroy(), WIDTH, HEIGHT, 240);
        id = session.getDisplayId();
        identity = Pattern.compile("\\bdisplayId\\s*=\\s*" + id + "(?![0-9])");
    }

    // 无障碍、Root、Shizuku 均不参与建屏。开屏失败也归还 ImageReader 和展示页。
    public static BusinessScreen open() {
        if (Build.VERSION.SDK_INT < 34 || !"top.bogey.touch_tool.r0".equals(Bench.app.getPackageName())
                || Looper.myLooper() == Looper.getMainLooper()) throw new IllegalStateException("需要隔离包后台测试线程");
        BusinessScreen screen = new BusinessScreen();
        try {
            screen.show();
            return screen;
        } catch (RuntimeException | Error failure) {
            try { screen.close(); } catch (Throwable cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    private void show() {
        session.addConsumer(this);
        main(() -> {
            Display display = manager.getDisplay(id);
            verify(id > Display.DEFAULT_DISPLAY && display != null && display.isValid()
                    && (display.getFlags() & Display.FLAG_PRIVATE) != 0, "不是私有虚拟屏");
            Activity activity = MainApplication.getInstance().getActivity();
            verify(activity != null && !activity.isFinishing(), "没有测试宿主");
            presentation = new Presentation(activity, display);
            var window = presentation.getWindow();
            verify(window != null, "没有展示窗口");
            window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
            window.setDecorFitsSystemWindows(false);
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.WHITE));
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
            page = new Page();
            presentation.setContentView(page);
            presentation.show();
            page.setFocusableInTouchMode(true);
            page.requestFocus();
            page.refresh();
        });
        // 先等待测试页自身获得副屏焦点，此时尚未发送任何触摸。
        long until = SystemClock.uptimeMillis() + 5000;
        while (!page.focusedOnce && SystemClock.uptimeMillis() < until) SystemClock.sleep(25);
        guard();
        frame().recycle();
    }

    private static void main(Runnable job) {
        var f = new java.util.concurrent.FutureTask<Void>(job, null);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(f);
        try {
            f.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("业务屏线程中断", e);
        } catch (java.util.concurrent.ExecutionException e) {
            throw new IllegalStateException("业务屏检查失败", e.getCause());
        }
    }

    private void verify(boolean ok, String reason) {
        if (ok) return;
        failed = true;
        throw new IllegalStateException(reason + " display=" + id + " sequence=" + sequence);
    }

    public int displayId() { return id; }
    public int sequence() { return sequence; }
    public boolean hit() { return (sequence & 1) == 0; }

    // 每个触摸事件前在 UI 线程复核实际窗口、视图、焦点、屏号和坐标原点。
    private void guard() {
        verify(!closed && !failed && !Thread.currentThread().isInterrupted(), "业务页已失效或中断");
        main(() -> {
            Display screen = manager.getDisplay(id);
            int[] origin = new int[2];
            page.getLocationOnScreen(origin);
            var window = presentation.getWindow();
            verify(id > 0 && screen != null && screen.isValid() && session.isUsable()
                    && session.getDisplayId() == id && (screen.getFlags() & Display.FLAG_PRIVATE) != 0
                    && screen.getRotation() == 0 && presentation.isShowing()
                    && presentation.getDisplay().getDisplayId() == id && window != null
                    && window.getDecorView() == page.getRootView()
                    && (window.getAttributes().flags & (WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)) == 0
                    && page.ready() && page.isShown() && page.hasFocus()
                    && origin[0] == 0 && origin[1] == 0 && page.sequence == sequence,
                    "非目标窗口或焦点异常 focus=" + page.hasWindowFocus() + "/" + page.hasFocus()
                            + " size=" + page.getWidth() + "x" + page.getHeight()
                            + " origin=" + origin[0] + "," + origin[1] + " page=" + page.sequence);
        });
    }

    // 返回真实帧独立副本，调用方负责回收。
    public synchronized Bitmap capture() {
        guard();
        Bitmap result = frame();
        captured = sequence;
        return result;
    }

    private Bitmap frame() {
        long end = SystemClock.uptimeMillis() + 4000;
        while (SystemClock.uptimeMillis() < end) {
            verify(!failed && !Thread.currentThread().isInterrupted(), "截屏中断");
            DisplaySession.FrameSnapshot snapshot = session.awaitTaskFrame(150);
            if (snapshot == null) continue;
            Bitmap image = snapshot.bitmap();
            boolean keep = false;
            try {
                verify(snapshot.info().displayId() == id && snapshot.info().rotation() == 0
                        && image.getWidth() == WIDTH && image.getHeight() == HEIGHT, "截图来源或方向错误");
                if (image.getPixel(30, 935) == Color.BLACK && code(image, 0) == nonce
                        && code(image, 24) == sequence) {
                    guard();
                    keep = true;
                    return image;
                }
            } finally {
                if (!keep) image.recycle();
            }
            SystemClock.sleep(24);
        }
        verify(false, "未收到指定序号截图 " + session.frameStatus());
        throw new AssertionError();
    }

    private static int code(Bitmap image, int start) {
        int bits = 0;
        for (int i = 0; i < 24; i++) {
            int color = image.getPixel(53 + 13 * (start + i), 935);
            if (color == Color.BLACK) bits |= 1 << i;
            else if (color != Color.WHITE) return -1;
        }
        return bits;
    }

    // 真实触点经系统输入分发，返回后同时检查接收端计数和合成画面的编号。
    public synchronized void advance(boolean recognizedHit) {
        verify(captured == sequence && recognizedHit == hit(), "未截图或分支不一致");
        captured = -1;
        long down = SystemClock.uptimeMillis();
        send(down, MotionEvent.ACTION_DOWN, recognizedHit ? 440 : 800);
        if (!recognizedHit) {
            for (int step = 1; step <= 4; step++) {
                SystemClock.sleep(30);
                send(down, MotionEvent.ACTION_MOVE, 800 - step * 80);
            }
        }
        SystemClock.sleep(32);
        send(down, MotionEvent.ACTION_UP, recognizedHit ? 440 : 400);
        long deadline = SystemClock.uptimeMillis() + 1500;
        while (!failed && page.sequence == sequence && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(8);
        verify(!failed && page.sequence == sequence + 1, "页面未收到完整手势");
        sequence++;
        guard();
        frame().recycle();
    }

    // 公开 SDK 的完整构造重载显式写入目标屏。系统不回显屏号时拒绝注入。
    private void send(long down, int action, int y) {
        guard();
        var finger = new MotionEvent.PointerProperties();
        finger.id = 0;
        finger.toolType = MotionEvent.TOOL_TYPE_FINGER;
        var coords = new MotionEvent.PointerCoords();
        coords.x = 360;
        coords.y = y;
        coords.pressure = action == MotionEvent.ACTION_UP ? 0f : 1f;
        coords.size = 1f;
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1,
                new MotionEvent.PointerProperties[]{finger}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, id, 0, MotionEvent.CLASSIFICATION_NONE);
        try {
            verify(id > 0 && !failed && !closed && identity.matcher(event.toString()).find(), "事件未确认目标副屏");
            verify(automation.injectInputEvent(event, true), "定向触摸被拒绝 " + action);
        } finally {
            event.recycle();
        }
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        try {
            if (presentation != null) main(() -> {
                presentation.dismiss();
                if (page != null) page.icon.recycle();
            });
        } finally {
            try {
                session.removeConsumer(this);
                session.release();
            } finally {
                channel.releaseAllDisplays();
            }
        }
        long deadline = SystemClock.uptimeMillis() + 2000;
        while (manager.getDisplay(id) != null && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(20);
        verify(session.isReleased() && manager.getDisplay(id) == null, "虚拟屏未释放");
    }

    private final class Page extends View {
        private final Bitmap icon = DisplayTestActivity.imageTarget();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private volatile int sequence;
        private volatile boolean focusedOnce;
        private boolean down;
        private boolean moved;

        Page() {
            super(presentation.getContext());
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            paint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            paint.setTextSize(76);
            paint.setTextAlign(Paint.Align.CENTER);
        }

        // 已接管后失焦不可继续，防止同一屏切回窗口后接续旧手势。
        @Override public void onWindowFocusChanged(boolean focus) {
            super.onWindowFocusChanged(focus);
            if (focusedOnce && !focus && !closed) failed = true;
            focusedOnce |= focus;
            refresh();
        }

        private boolean ready() {
            return !failed && !closed && hasWindowFocus() && getDisplay() != null && getDisplay().getDisplayId() == BusinessScreen.this.id
                    && getWidth() == BusinessScreen.WIDTH && getHeight() == BusinessScreen.HEIGHT;
        }

        // 令读屏窗口和帧标记同时反映当前状态，低采样速率时补绘。
        void refresh() {
            setContentDescription("business-" + nonce + "-" + (failed ? "error" : sequence));
            invalidate();
            postInvalidateDelayed(80);
            postInvalidateDelayed(180);
        }

        @Override protected void onDraw(Canvas canvas) {
            canvas.drawColor(Color.WHITE);
            if (!ready()) {
                canvas.drawColor(Color.RED);
                return;
            }
            if ((sequence & 1) == 0) {
                paint.setColor(Color.BLACK);
                canvas.drawText(BusinessScreen.TEXT, 360, 222, paint);
                canvas.drawBitmap(icon, null, BusinessScreen.target(), null);
                paint.setColor(BusinessScreen.COLOR);
                canvas.drawRect(320, 660, 400, 740, paint);
            } else {
                paint.setColor(Color.DKGRAY);
                canvas.drawRect(340, 795, 380, 805, paint);
                canvas.drawRect(340, 395, 380, 405, paint);
            }
            // 仅用黑白实色传递会话和操作序号，避开三个识别区域。
            paint.setColor(Color.BLACK);
            canvas.drawRect(24, 920, 36, 950, paint);
            for (int i = 0; i < 48; i++) {
                int bits = i < 24 ? nonce : sequence;
                if ((bits & (1 << (i % 24))) != 0)
                    canvas.drawRect(48 + i * 13, 920, 58 + i * 13, 950, paint);
            }
        }

        // 点击必须落在模板内，滑动必须经过中段并到达终点。多指、取消、遮蔽均失败。
        @Override public boolean onTouchEvent(MotionEvent event) {
            float x = event.getX(), y = event.getY();
            boolean tap = (sequence & 1) == 0;
            boolean target = x >= 336 && x < 384 && y >= 416 && y < 464;
            if (!ready() || !identity.matcher(event.toString()).find()
                    || !event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) || event.getPointerCount() != 1 || (event.getFlags() &
                    (MotionEvent.FLAG_WINDOW_IS_OBSCURED | MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)) != 0) {
                failed = true;
            } else switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    failed = down || !(tap ? target : Math.abs(x - 360) <= 12 && Math.abs(y - 800) <= 12);
                    down = true;
                    moved = false;
                }
                case MotionEvent.ACTION_MOVE -> {
                    failed = !down || (tap ? !target : Math.abs(x - 360) > 12 || y < 390 || y > 810);
                    if (y > 480 && y < 720) moved = true;
                }
                case MotionEvent.ACTION_UP -> {
                    failed = !down || !(tap ? target : moved && Math.abs(x - 360) <= 12 && Math.abs(y - 400) <= 12);
                    down = false;
                    if (!failed) sequence++;
                }
                default -> failed = true;
            }
            if (failed || !down) refresh();
            return true;
        }
    }
}
