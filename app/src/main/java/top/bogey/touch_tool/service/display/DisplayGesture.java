package top.bogey.touch_tool.service.display;

import android.graphics.Rect;
import android.os.SystemClock;
import android.view.Display;
import android.view.InputDevice;
import android.view.MotionEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinTouchPath.PathPart;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinTouchPath.PathPoint;

// 按录制的时间与指针 ID 回放完整触摸序列。
public final class DisplayGesture {
    private static final int FRAME_MS = 16;
    private static final ReentrantLock TOUCH_LOCK = new ReentrantLock();

    private final IDisplayService service;
    private final int displayId;
    private final Rect bounds;
    private final BooleanSupplier cancelled;
    private final List<Finger> fingers = new ArrayList<>();
    private long downTime;

    private DisplayGesture(IDisplayService service, int displayId, Rect bounds, BooleanSupplier cancelled) {
        this.service = service;
        this.displayId = displayId;
        this.bounds = bounds;
        this.cancelled = cancelled;
    }

    // 合成一次点击或长按，持续时间由卡片指定。
    public static List<PathPart> press(int x, int y, int duration) {
        return List.of(new PathPart(duration, x, y));
    }

    // 合成一条直线，可给滚动容器的触摸兜底使用。
    public static List<PathPart> swipe(int x, int fromY, int toY, int duration) {
        return List.of(new PathPart(0, x, fromY), new PathPart(duration, x, toY));
    }

    public static boolean play(IDisplayService service, int displayId, Rect bounds, List<PathPart> parts,
                               float speed, BooleanSupplier cancelled) {
        if (service == null || displayId <= Display.DEFAULT_DISPLAY || bounds.isEmpty() || parts.isEmpty()) {
            return false;
        }
        DisplayGesture playback = new DisplayGesture(service, displayId, bounds, cancelled);
        try {
            while (!cancelled.getAsBoolean()) {
                if (!TOUCH_LOCK.tryLock(50, TimeUnit.MILLISECONDS)) continue;
                try {
                    return playback.play(parts, Float.isFinite(speed) && speed > 0 ? speed : 1f);
                } finally {
                    try {
                        if (!playback.fingers.isEmpty()) playback.send(MotionEvent.ACTION_CANCEL);
                    } finally {
                        TOUCH_LOCK.unlock();
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return false;
    }

    private boolean play(List<PathPart> parts, float speed) throws InterruptedException {
        boolean touched = false;
        for (PathPart part : parts) {
            if (cancelled.getAsBoolean()) return false;
            // 轨迹帧记录该帧的全部手指；缺失的手指已结束。
            for (int i = fingers.size() - 1; i >= 0; i--) {
                if (part.getPoint(fingers.get(i).id) == null && !lift(i)) return false;
            }
            List<PathPoint> points = new ArrayList<>(part.getPoints());
            points.sort(Comparator.comparingInt(PathPoint::getId));
            for (PathPoint point : points) {
                if (point.getId() < 0 || point.getId() > 31) return false;
                if (fingers.stream().anyMatch(finger -> finger.id == point.getId())) continue;
                int index = fingers.size();
                if (index == 0) downTime = SystemClock.uptimeMillis();
                fingers.add(new Finger(point.getId(), point.x, point.y));
                int action = index == 0 ? MotionEvent.ACTION_DOWN
                        : MotionEvent.ACTION_POINTER_DOWN | (index << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
                if (!send(action)) {
                    fingers.remove(index);
                    return false;
                }
                touched = true;
            }

            long duration = Math.max(1, (long) (part.getTime() / (double) speed));
            if (!move(part, duration)) return false;
            for (int i = fingers.size() - 1; i >= 0; i--) {
                if (part.getPoint(fingers.get(i).id).isEnd() && !lift(i)) return false;
            }
        }
        for (int i = fingers.size() - 1; i >= 0; i--) {
            if (!lift(i)) return false;
        }
        return touched;
    }

    // 在录制的关键点之间插值，保持连续滑动和双指同步。
    private boolean move(PathPart part, long duration) throws InterruptedException {
        float[] startX = new float[fingers.size()];
        float[] startY = new float[fingers.size()];
        boolean moving = false;
        for (int i = 0; i < fingers.size(); i++) {
            Finger finger = fingers.get(i);
            PathPoint target = part.getPoint(finger.id);
            startX[i] = finger.x;
            startY[i] = finger.y;
            moving |= finger.x != target.x || finger.y != target.y;
        }
        long start = SystemClock.uptimeMillis();
        long elapsed = 0;
        while (elapsed < duration) {
            if (cancelled.getAsBoolean()) return false;
            Thread.sleep(Math.min(FRAME_MS, duration - elapsed));
            if (cancelled.getAsBoolean()) return false;
            elapsed = Math.min(duration, SystemClock.uptimeMillis() - start);
            if (!moving) continue;
            float progress = (float) ((double) elapsed / duration);
            for (int i = 0; i < fingers.size(); i++) {
                Finger finger = fingers.get(i);
                PathPoint target = part.getPoint(finger.id);
                finger.x = startX[i] + (target.x - startX[i]) * progress;
                finger.y = startY[i] + (target.y - startY[i]) * progress;
            }
            if (!send(MotionEvent.ACTION_MOVE)) return false;
        }
        return true;
    }

    private boolean lift(int index) {
        int action = fingers.size() == 1 ? MotionEvent.ACTION_UP
                : MotionEvent.ACTION_POINTER_UP | (index << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
        if (!send(action)) return false;
        fingers.remove(index);
        return true;
    }

    // 边缘坐标限制在目标显示区域内，避免随机偏移使落点离开副屏。
    private boolean send(int action) {
        int count = fingers.size();
        MotionEvent.PointerProperties[] properties = new MotionEvent.PointerProperties[count];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[count];
        for (int i = 0; i < count; i++) {
            Finger finger = fingers.get(i);
            MotionEvent.PointerProperties property = new MotionEvent.PointerProperties();
            property.id = finger.id;
            property.toolType = MotionEvent.TOOL_TYPE_FINGER;
            properties[i] = property;
            MotionEvent.PointerCoords coord = new MotionEvent.PointerCoords();
            coord.x = Math.max(bounds.left, Math.min(bounds.right - 1, finger.x));
            coord.y = Math.max(bounds.top, Math.min(bounds.bottom - 1, finger.y));
            coord.pressure = 1f;
            coord.size = 1f;
            coords[i] = coord;
        }
        MotionEvent event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, count,
                properties, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try {
            return service.injectTouchEvent(displayId, event);
        } finally {
            event.recycle();
        }
    }

    private static final class Finger {
        final int id;
        float x;
        float y;

        Finger(int id, float x, float y) {
            this.id = id;
            this.x = x;
            this.y = y;
        }
    }
}
