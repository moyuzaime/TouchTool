package top.bogey.touch_tool.ui.blueprint.picker;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.View;

import java.util.List;
import java.util.function.Consumer;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Function;
import java.util.function.Supplier;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.ScreenFrame;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

// 一个测试窗只持有一个标记层。收起时串行取最新画面，展开后继续保留最后一次命中。
final class PickerLiveTest {
    record Probe(Function<Bitmap, List<PickerTarget>> match, Supplier<NodeMatches> nodes, Integer color) {
        static Probe screen(Function<Bitmap, List<PickerTarget>> match) {
            return new Probe(match, null, null);
        }

        // 控件跟随只读当前无障碍树，无需申请截图或执行点击。
        static Probe node(Supplier<NodeMatches> find) {
            return new Probe(null, find, null);
        }
    }

    private final BasePicker<?> owner;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::poll;
    private PickerHitFrame frame;
    private Probe probe;
    private android.widget.TextView next;
    private Consumer<PickerTarget> display;
    private List<PickerTarget> hits = List.of();
    private int selected;

    // 展开、手动识别和收起跟随使用同一份选择。
    void bind(android.widget.TextView button, Consumer<PickerTarget> display) {
        this.next = button;
        this.display = display;
        button.setOnClickListener(v -> {
            if (hits.size() < 2) return;
            selected = (selected + 1) % hits.size();
            render();
        });
    }

    boolean tracking() {
        return probe != null;
    }

    PickerTarget currentHit() {
        return hits.isEmpty() ? null : hits.get(selected);
    }

    // 实时跟随丢失旧目标时选中首个可见项，试点则必须先通过位置复核。
    void present(List<PickerTarget> results, int index) {
        hits = results == null ? List.of() : results;
        selected = Math.max(0, index);
        render();
    }

    private void render() {
        if (next == null) return;
        next.setVisibility(hits.size() > 1 ? View.VISIBLE : View.GONE);
        if (hits.size() > 1) {
            String label = "红框 " + (selected + 1) + "/" + hits.size() + "  ·  下一项";
            if (!label.contentEquals(next.getText())) next.setText(label);
        }
        PickerTarget hit = currentHit();
        if (hit == null || hit.area() == null) draw(null);
        else {
            var others = new java.util.ArrayList<Rect>();
            for (PickerTarget item : hits) {
                if (item == hit || item.area() == null) continue;
                Rect box = new Rect(item.area());
                if (tracking()) {
                    int pad = Math.round(DisplayUtil.dp2px(owner.getContext(), 3));
                    box.inset(-pad, -pad);
                }
                others.add(box);
            }
            if (frame == null) frame = new PickerHitFrame(owner);
            frame.show(new RectF(hit.area()), probe != null, others);
        }
        display.accept(hit);
    }

    private volatile int generation;
    private boolean busy;
    private Bitmap colorBuffer;
    private long lastProjection;
    private int projectionGeneration;

    PickerLiveTest(BasePicker<?> owner) {
        this.owner = owner;
    }

    // 允许未命中后重新出现，只有退出测试才真正拆掉标记层。
    private void draw(RectF hit) {
        if (frame == null && hit != null && !hit.isEmpty()) frame = new PickerHitFrame(owner);
        if (frame != null) frame.show(hit, probe != null);
    }

    // 多个控件在同一个透明窗口标记，当前项单独绘制红框。
    void markNodes(NodeMatches result, int selected) {
        if (result.hits().isEmpty()) {
            draw(null);
            return;
        }
        if (frame == null) frame = new PickerHitFrame(owner);
        var others = new java.util.ArrayList<Rect>();
        for (int i = 0; i < result.hits().size(); i++) {
            if (i != selected) others.add(new Rect(result.hits().get(i).area));
        }
        frame.show(new RectF(result.hits().get(selected).area), false, others);
    }

    // 手动测试的迟到回调不能覆盖收起后的实时位置。
    void mark(Rect hit) {
        if (probe == null) draw(hit == null ? null : new RectF(hit));
    }

    void syncVisibility() {
        if (frame != null) frame.syncVisibility();
    }

    void hideFrame() {
        if (frame != null) frame.setVisibility(View.INVISIBLE);
    }

    void clear() {
        hits = List.of();
        if (next != null) next.setVisibility(View.GONE);
        if (frame != null) frame.dismiss();
        frame = null;
    }

    // 等按钮布局完成和软键盘退场再读取第一帧。快速反复展开仍只允许一轮在途。
    void start(Probe next) {
        if (probe != null || next == null) return;
        probe = next;
        generation++;
        if (!busy) main.postDelayed(tick, 100);
    }

    void stop() {
        generation++;
        probe = null;
        main.removeCallbacks(tick);
        if (!busy) releaseBuffer();
    }

    private boolean current() {
        return probe != null && owner.isShown() && FloatWindow.getView(owner.tag) == owner;
    }

    // 控件不受系统截图限频影响。截图模式按通道限速，识别较慢时不积压下一帧。
    private void poll() {
        if (!current() || busy) return;
        MainAccessibilityService service = MainApplication.getInstance().getService();
        PowerManager power = owner.getContext().getSystemService(PowerManager.class);
        if (service == null || !service.isEnabled() || (power != null && !power.isInteractive())) {
            if (owner instanceof NodePickerPreview picker) picker.present(NodeMatches.failure("控件识别已暂停"));
            else present(null, 0);
            releaseBuffer();
            main.postDelayed(tick, 750);
            return;
        }
        Probe task = probe;
        int id = generation;
        long start = SystemClock.uptimeMillis();
        int interval = task.nodes() != null ? 65 : service.isCaptureEnabled() ? 150 : 350;
        int[] location = new int[2];
        owner.getLocationOnScreen(location);
        Rect button = new Rect(location[0], location[1], location[0] + owner.getWidth(), location[1] + owner.getHeight());
        List<RectF> outline = task.color() == null || frame == null ? List.of() : frame.outlines();
        busy = true;
        try {
            ThreadUtil.getExecutorService().execute(() -> {
                Sample sample = new Sample(null);
                try {
                    if (id == generation) {
                        sample = task.nodes() == null ? capture(id, service, task, button, outline)
                                : new Sample(null, task.nodes().get());
                    }
                } catch (RuntimeException e) {
                    if (id == generation) AppLog.e(e);
                }
                Sample result = sample;
                main.post(() -> finish(id, result, start + interval));
            });
        } catch (RejectedExecutionException busyPool) {
            finish(id, new Sample(null), start + 750);
        }
    }

    // 空结果表示本轮未命中；没有新帧时不更新标记。
    private record Sample(List<PickerTarget> hit, NodeMatches nodes) {
        Sample(List<PickerTarget> hit) { this(hit, null); }
    }

    // 录屏在静止画面上可能没有新帧，不重复调用模型。无障碍截图失败时不能使用旧缓存。
    private Sample capture(int id, MainAccessibilityService service, Probe task, Rect button, List<RectF> outline) {
        long requested = SystemClock.uptimeMillis();
        try (var lease = service.acquireScreenFrame()) {
            Bitmap bitmap = lease.bitmap();
            if (id != generation || bitmap == null) return new Sample(null);
            if (lease.channel() == ScreenFrame.Channel.PROJECTION && id == projectionGeneration
                    && lease.version() == lastProjection) return null;
            if (lease.startedAt() < requested) return new Sample(null);
            if (lease.channel() == ScreenFrame.Channel.PROJECTION) {
                lastProjection = lease.version();
                projectionGeneration = id;
            }
            var size = DisplayUtil.getScreenSize(owner.getContext());
            if (size.getWidth() != bitmap.getWidth() || size.getHeight() != bitmap.getHeight()) return new Sample(null);
            if (task.color() != null) return new Sample(findColor(bitmap, task, button, outline));
            var hits = task.match().apply(bitmap);
            return new Sample(hits == null ? null : hits.stream()
                    .filter(hit -> hit.area() != null && !button.contains(hit.area())).toList());
        }
    }

    // 共享截图不能写入。在找色专用副本上用与目标明度相反的颜色遮掉按钮和上一轮描边。
    private List<PickerTarget> findColor(Bitmap screen, Probe task, Rect button, List<RectF> outline) {
        if (colorBuffer == null || colorBuffer.getWidth() != screen.getWidth() || colorBuffer.getHeight() != screen.getHeight()) {
            releaseBuffer();
            colorBuffer = screen.copy(Bitmap.Config.ARGB_8888, true);
        } else {
            new Canvas(colorBuffer).drawBitmap(screen, null, new Rect(0, 0, screen.getWidth(), screen.getHeight()), null);
        }
        Canvas canvas = new Canvas(colorBuffer);
        Paint mask = new Paint();
        int rgb = task.color();
        int value = Math.max(Color.red(rgb), Math.max(Color.blue(rgb), Color.green(rgb)));
        mask.setColor(value >= 128 ? Color.BLACK : Color.WHITE);
        canvas.drawRect(button, mask);
        if (!outline.isEmpty()) {
            mask.setStrokeWidth(Math.max(3f, DisplayUtil.dp2px(owner.getContext(), 2)) + 3);
            mask.setStyle(Paint.Style.STROKE);
            for (RectF box : outline) canvas.drawRect(box, mask);
        }
        return task.match().apply(colorBuffer);
    }

    // 找色副本只保留一份。在途任务完成前不能回收其正在读取的位图。
    private void releaseBuffer() {
        if (colorBuffer != null) colorBuffer.recycle();
        colorBuffer = null;
    }

    // 隐藏、展开或换方向后的旧任务仅释放占位，不能重新点亮红框。
    private void finish(int id, Sample sample, long next) {
        busy = false;
        if (!current()) {
            releaseBuffer();
            return;
        }
        if (id == generation && sample != null) {
            if (owner instanceof NodePickerPreview picker) {
                picker.present(sample.nodes() == null ? NodeMatches.failure("读取控件失败") : sample.nodes());
            } else present(sample.hit(), sample.hit() == null ? 0 : PickerTarget.locate(sample.hit(), currentHit()));
        }
        main.postDelayed(tick, id == generation ? Math.max(32, next - SystemClock.uptimeMillis()) : 100);
    }
}
