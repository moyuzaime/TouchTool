package top.bogey.touch_tool.ui.blueprint.picker;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.concurrent.RejectedExecutionException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.other.NodeInfo;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.ui.custom.float_view.TouchPathFloatView;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

// 先隐藏选取窗，再在后台读取本次屏幕。只有原窗口仍在时才显示结果或执行试点。
final class PickerScreenTest {
    record Result(CharSequence text, Bitmap preview, Rect area, NodeInfo node) {}

    private final BasePicker<?> picker;
    private final TextView status;
    private final ImageView image;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final PickerLiveTest live;
    private boolean running;
    private int requestId;

    PickerScreenTest(PickerPanel panel, TextView status, ImageView image) {
        picker = panel.picker;
        live = panel.live;
        this.status = status;
        this.image = image;
    }

    // 关闭窗口或切回选取时，过期回调不得再显示红框或执行点击。
    void close() {
        requestId++;
        running = false;
        clear();
    }

    // 调整参数后清掉旧截图和命中提示。
    void clear() {
        live.clear();
        status.setText(R.string.picker_match_ready);
        if (image != null) image.setImageDrawable(null);
    }

    // 生成独立缩略图，避免给共享截图画框，整屏控件也只分配预览尺寸。
    Result mark(Bitmap screen, Rect rect, NodeInfo node) {
        if (rect == null || rect.isEmpty()) return null;
        float density = picker.getResources().getDisplayMetrics().density;
        int pad = (int) (16 * density);
        Rect crop = DisplayUtil.safeClipBitmapArea(screen, rect.left - pad, rect.top - pad,
                rect.width() + pad * 2, rect.height() + pad * 2);
        if (crop == null) return null;
        float scale = Math.min(1f, 200 * density / Math.max(crop.width(), crop.height()));
        int w = Math.max(1, Math.round(crop.width() * scale));
        int h = Math.max(1, Math.round(crop.height() * scale));
        Bitmap preview = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(preview);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        canvas.drawBitmap(screen, crop, new Rect(0, 0, w, h), paint);
        return new Result(picker.getContext().getString(R.string.picker_match_found, rect.centerX(), rect.centerY()),
                preview, rect, node);
    }

    private record Visual(java.util.List<PickerTarget> hits, int index, Result result) {}

    // 找色和文字试点都要重新取屏，只允许点击仍在原位置的匹配项。
    void run(boolean touch, PickerLiveTest.Probe probe) {
        PickerTarget previous = live.currentHit();
        capture(bitmap -> {
            var hits = probe.match().apply(bitmap);
            if (hits == null) hits = java.util.List.of();
            if (image != null) hits = PickerTarget.previews(bitmap, hits);
            int index = PickerTarget.locate(hits, previous);
            if (!touch && index < 0 && !hits.isEmpty()) index = 0;
            Rect area = index < 0 ? null : hits.get(index).area();
            Result result = area == null ? null : image == null ? new Result("", null, area, null) : mark(bitmap, area, null);
            return new Visual(hits, index, result);
        }, (service, trial) -> {
            if (trial.index() < 0) {
                live.present(null, 0);
                if (touch && previous != null) status.setText("当前目标已变化，已取消试点");
                finish(requestId, 0);
                return;
            }
            live.present(trial.hits(), trial.index());
            showResult(requestId, service, trial.result(), touch);
        });
    }

    // 试点前重新定位当前项，目标丢失时禁止回退到其他控件。
    private record Nodes(NodeMatches matches, Result chosen) {}

    void runNodes(boolean touch, NodeInfo previous, java.util.function.Supplier<NodeMatches> find, Consumer<NodeMatches> display) {
        capture(bitmap -> {
            NodeMatches matches = find.get();
            int index = matches.indexOf(previous);
            if (touch && previous != null && index < 0 && !matches.error())
                return new Nodes(NodeMatches.failure("所选控件已消失或内容已变，请重新识别"), null);
            NodeInfo chosen = matches.hits().isEmpty() ? null : matches.hits().get(Math.max(0, index));
            return new Nodes(matches, chosen == null ? null : mark(bitmap, chosen.area, chosen));
        }, (service, nodes) -> {
            showResult(requestId, service, nodes.chosen(), touch);
            display.accept(nodes.matches());
        });
    }

    // OCR 需要保留逐条识别结果，交给原测试面板在主线程接收。
    <T> void read(Function<Bitmap, T> recognize, Consumer<T> display) {
        capture(recognize, (service, result) -> {
            display.accept(result);
            finish(requestId, 0);
        });
    }

    // 共用隐藏窗口、取屏和释放帧的流程，过期请求不触发回调。
    private <T> void capture(Function<Bitmap, T> match, BiConsumer<MainAccessibilityService, T> ready) {
        if (running || !picker.isAttachedToWindow()) return;
        running = true;
        int id = ++requestId;
        clear();
        FloatWindow.hide(picker.tag);
        main.postDelayed(() -> {
            if (!current(id)) return;
            MainAccessibilityService service = MainApplication.getInstance().getService();
            try {
                ThreadUtil.getExecutorService().execute(() -> {
                    try (var frame = service == null || !service.isEnabled() ? null : service.acquireScreenFrame()) {
                        Bitmap screen = frame == null ? null : frame.bitmap();
                        if (screen == null) {
                            main.post(() -> finish(id, R.string.vision_preview_error));
                            return;
                        }
                        T result = match.apply(screen);
                        main.post(() -> {
                            if (current(id)) ready.accept(service, result);
                        });
                    } catch (RuntimeException e) {
                        AppLog.e(e);
                        main.post(() -> finish(id, R.string.vision_preview_error));
                    }
                });
            } catch (RejectedExecutionException e) {
                finish(id, R.string.vision_busy);
            }
        }, 100);
    }

    // 同名窗口重新打开后，旧请求不能再执行手势或操作新窗口。
    private boolean current(int id) {
        return id == requestId && running && picker.isAttachedToWindow() && FloatWindow.getView(picker.tag) == picker;
    }

    // 控件走无障碍节点点击，颜色按实际命中区域的中心点击。
    private void showResult(int id, MainAccessibilityService service, Result result, boolean touch) {
        if (!current(id)) return;
        if (result == null) {
            finish(id, R.string.picker_match_missing);
            return;
        }
        if (result.text().length() > 0) status.setText(result.text());
        if (image != null) image.setImageBitmap(result.preview());
        if (result.node() != null) live.mark(result.area());
        if (!touch) {
            finish(id, 0);
            return;
        }
        try {
            if (!service.isEnabled()) {
                finish(id, R.string.vision_preview_touch_failed);
            } else if (result.node() != null) {
                AccessibilityNodeInfo node = result.node().node;
                boolean success = node != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                finish(id, success ? R.string.vision_preview_touch_done : R.string.vision_preview_touch_failed);
            } else {
                int x = result.area().centerX(), y = result.area().centerY();
                Runnable timeout = () -> finish(id, R.string.vision_preview_touch_failed);
                main.postDelayed(timeout, 1500);
                service.runGesture(x, y, 50, success -> {
                    main.removeCallbacks(timeout);
                    if (!current(id)) return;
                    if (success) TouchPathFloatView.showGesture(x, y);
                    finish(id, success ? R.string.vision_preview_touch_done : R.string.vision_preview_touch_failed);
                });
            }
        } catch (RuntimeException e) {
            AppLog.e(e);
            finish(id, R.string.vision_preview_touch_failed);
        }
    }

    // 识别失败、手势超时也恢复预览窗。
    private void finish(int id, int message) {
        if (!current(id)) return;
        running = false;
        if (live.currentHit() != null && (message == R.string.vision_preview_touch_done
                || message == R.string.vision_preview_touch_failed)) {
            status.append(" · " + picker.getContext().getString(message));
        } else if (message != 0) status.setText(message);
        FloatWindow.show(picker.tag);
    }
}
