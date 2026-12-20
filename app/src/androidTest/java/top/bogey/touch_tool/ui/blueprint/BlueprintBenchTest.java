package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.View;
import android.view.ViewGroup;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.utils.GsonUtil;

/** BlueprintPerf 的测试端扩展。使用真实画布和窗口，只在专用测试 APK 记录绘制、交互和视口。 */
public class BlueprintBenchTest {
    private final Instrumentation inst = InstrumentationRegistry.getInstrumentation();
    private final int rounds = Integer.parseInt(Bench.args.getString("rounds", "10"));
    private final String only = Bench.args.getString("only", "");
    private final String coverage = Bench.args.getString("panCoverage", "");
    private final String linkBatch = Bench.args.getString("linkBatch", "");
    private LinkBatchProbe probe;
    private Activity activity;
    private Probe layout;
    private BlueprintPhases diagnostics;

    // 断言失败交给测试线程，避免在应用主线程直接抛出。
    private <T> T ui(Callable<T> job) throws Exception {
        FutureTask<T> task = new FutureTask<>(job);
        inst.runOnMainSync(task);
        return task.get(10, TimeUnit.SECONDS);
    }

    @Test public void blueprint() throws Exception {
        if ("linkPixels".equals(Bench.args.getString("suite"))) {
            linkPixels();
            return;
        }
        if ("blueprintPhases".equals(Bench.args.getString("suite"))) {
            phases();
            return;
        }
        assertTrue("正式矩阵不得带诊断参数", linkBatch.isEmpty());
        Bench.require("blueprint");
        activity = Bench.foreground(false);
        Bench.environment();
        if (!coverage.isEmpty()) {
            assertTrue("未知遮挡策略", coverage.equals("R7i") || coverage.equals("R7j"));
            assertEquals("T10", only);
            assertTrue("需要启用自绘和遮挡裁剪", BlueprintRenderer.enabled() && BlueprintRenderer.CLIP_OVERLAP);
        }
        if (only.isEmpty() || only.equals("T09"))
            for (int n : new int[]{100, 1000, 3000, 10000}) series("T09", n, rounds);
        if (only.isEmpty() || only.equals("T10"))
            for (int n : new int[]{1000, 5000, 10000}) series("T10", n, rounds);
        if (only.isEmpty() || only.equals("T14")) series("T14", 100, Math.max(rounds, 100));
    }

    // 独立诊断，不进入正式矩阵。复用相同模板、窗口挂载、点击、拖卡、搜索及十三次手势回调。
    private void phases() throws Exception {
        Bench.require("blueprintPhases");
        String group = Bench.args.getString("group", "");
        boolean dense = only.equals("T10");
        if (!linkBatch.isEmpty()) {
            assertTrue(dense && group.equals("C") && coverage.equals("R7j"));
            assertTrue(linkBatch.equals("0") || linkBatch.equals("8"));
        }
        assertTrue(dense || only.equals("T09"));
        assertTrue(group.equals("C") || group.equals("E"));
        assertTrue(coverage.isEmpty() || dense && (coverage.equals("R7i") || coverage.equals("R7j")));
        int size = Integer.parseInt(Bench.args.getString("phaseSize", "1000"));
        assertTrue(size == 1000 || dense && (size == 5000 || size == 10000)
                || !dense && (size == 100 || size == 3000 || size == 10000));
        assertTrue(rounds >= 1 && rounds <= 10);
        activity = Bench.foreground(false);
        Bench.environment();
        assertTrue(BlueprintRenderer.enabled());
        if (dense) assertTrue(BlueprintRenderer.CLIP_OVERLAP);
        File file = fixture(size, dense);
        try {
            for (int i = -1; i < rounds; i++) {
                JSONObject row = new JSONObject().put("kind", "blueprintPhases").put("case", only)
                        .put("n", size).put("round", i).put("rounds", rounds).put("expected", dense ? 64 : 4);
                diagnostics = new BlueprintPhases(row, dense);
                try {
                    row.put("before", Bench.resources());
                    diagnostics.memory("before");
                    mount();
                    diagnostics.memory("window");
                    if (dense) row.put("coverage", layout.reusePanCoverage ? "R7j" : "R7i");
                    sample(row, file, dense, false);
                    diagnostics.memory("interactive");
                    row.put("resources", Bench.resources());
                } catch (Exception | AssertionError failure) {
                    row.put("error", failure.getClass().getSimpleName());
                    throw failure;
                } finally {
                    detach();
                    diagnostics.memory("detach");
                    SystemClock.sleep(300);
                    diagnostics.memory("idle");
                    row.put("exit", Bench.resources());
                    Bench.emit(row);
                    diagnostics = null;
                }
            }
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }

    // 单独保留首屏岛，远端链不穿过视口。密集图首屏闭合成环，仅显示，绝不执行。
    private File fixture(int n, boolean dense) throws Exception {
        int k = dense ? 64 : 4;
        Task task = Bench.chain(dense ? n : n - 1, dense);
        ManualStartAction start = (ManualStartAction) task.getActions().get(0);
        start.setPos(1800, 1800);
        List<Action> all = task.getActions();
        for (int j = 0; j < all.size() - 1; j++) {
            Action card = all.get(j + 1);
            if (j < k) card.setPos(dense ? j % 8 * 3 : 0, dense ? j / 8 * 7 : j * 16);
            else card.setPos(2000 + card.getPos().x, 2000 + card.getPos().y);
        }
        DelayAction first = (DelayAction) all.get(1);
        DelayAction last = (DelayAction) all.get(k);
        first.getInPin().clearLinks(task);
        last.getOutPin().clearLinks(task);
        start.getExecutePin().mutualAddLink(task, ((DelayAction) all.get(k + 1)).getInPin());
        if (dense) last.getOutPin().mutualAddLink(task, first.getInPin());
        File file = File.createTempFile("r0-", ".json", Bench.app.getCacheDir());
        Files.write(file.toPath(), GsonUtil.gson.toJson(task).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return file;
    }

    private void mount() throws Exception {
        layout = ui(() -> {
            Probe view = new Probe(activity);
            if (!coverage.isEmpty()) view.reusePanCoverage = coverage.equals("R7j");
            view.setBackgroundColor(0xff303030);
            activity.addContentView(view, new ViewGroup.LayoutParams(-1, -1));
            return view;
        });
        inst.waitForIdleSync();
    }

    // 诊断只观察自然回收，原矩阵的退出流程保持原样。
    private void detach() throws Exception {
        if (layout == null) return;
        ui(() -> {
            layout.releaseAllCards();
            ((ViewGroup) layout.getParent()).removeView(layout);
            return null;
        });
        layout = null;
        inst.waitForIdleSync();
    }

    private void unmount() throws Exception {
        if (layout == null) return;
        detach();
        Runtime.getRuntime().gc();
        SystemClock.sleep(150);
    }

    // T14 在同一窗口中连续替换整棵任务，保留跨次状态。其它组每轮关闭后测进程保留量。
    private void series(String name, int n, int count) throws Exception {
        boolean swap = name.equals("T14"), dense = name.equals("T10");
        File file = fixture(swap ? 1000 : n, dense);
        File other = swap ? fixture(3000, false) : file;
        try {
            for (int i = -1; i < count; i++) {
                JSONObject row = new JSONObject().put("kind", "blueprint").put("case", name)
                        .put("n", n).put("round", i).put("expected", dense ? 64 : 4);
                try {
                    row.put("before", Bench.resources());
                    if (layout == null) mount();
                    if (!coverage.isEmpty()) row.put("coverage", layout.reusePanCoverage ? "R7j" : "R7i");
                    sample(row, (i & 1) == 0 ? file : other, dense, swap);
                    row.put("resources", Bench.resources());
                } catch (Exception | AssertionError e) {
                    row.put("error", e.toString());
                    if (e.getStackTrace().length > 0) row.put("at", e.getStackTrace()[0].toString());
                } finally {
                    if (!swap || i == count - 1 || i < 0) {
                        unmount();
                        row.put("exit", Bench.resources());
                    }
                    Bench.emit(row);
                }
            }
        } finally {
            unmount();
            Files.deleteIfExists(file.toPath());
            Files.deleteIfExists(other.toPath());
        }
    }

    private void sample(JSONObject row, File file, boolean dense, boolean swap) throws Exception {
        int k = dense ? 64 : 4;
        long start = System.nanoTime();
        String json = new String(Files.readAllBytes(file.toPath()), java.nio.charset.StandardCharsets.UTF_8);
        long read = System.nanoTime();
        long parseStart = read;
        if (diagnostics != null) {
            diagnostics.memory("read");
            parseStart = System.nanoTime();
        }
        Task task = GsonUtil.gson.fromJson(json, Task.class);
        long parsed = System.nanoTime();
        if (diagnostics != null) diagnostics.memory("parse");
        task.setId(UUID.randomUUID().toString());
        row.put("cards", task.getActions().size()).put("bytes", file.length())
                .put("readNs", read - start).put("parseNs", parsed - parseStart);
        ui(() -> {
            layout.load(task, k, dense, start);
            if (diagnostics != null) diagnostics.memory("scene");
            return null;
        });
        long deadline = SystemClock.uptimeMillis() + 12000;
        while (layout.fill == 0 && layout.failure == null && SystemClock.uptimeMillis() < deadline)
            SystemClock.sleep(5);
        row.put("sceneNs", layout.prepare).put("readyNs", layout.ready)
                .put("firstDrawNs", layout.first).put("fillNs", layout.fill)
                .put("actual", layout.seen).put("lines", layout.lines);
        if (layout.failure != null) throw new AssertionError(layout.failure);
        assertTrue("视口超时 " + layout.missing, layout.fill > 0 && layout.first > 0 && layout.ready > 0);
        if (diagnostics != null) diagnostics.memory("fill");
        row.put("mounted", ui(() -> layout.getChildCount())).put("views", ui(() -> views(layout)));
        Action target = task.getActions().get(1);
        if (!swap) {
            long handlerNs = ui(() -> {
                long down = System.nanoTime();
                layout.click(target);
                return System.nanoTime() - down;
            });
            // 保留 R0 从读取文件开始的累计值，另记 UI 线程处理点击的独立耗时。
            row.put("clickNs", System.nanoTime() - start).put("clickHandlerNs", handlerNs);
            Point pos = new Point(target.getPos());
            frames("drag", target, row);
            assertNotEquals(pos, ui(() -> target.getPos()));
            row.put("dragNs", System.nanoTime() - start);
        }
        Action search = task.getActions().get(k);
        ui(() -> {
            layout.focusCardWhenReady(search.getId());
            assertEquals(List.of(search), layout.getSelectedActions());
            return null;
        });
        row.put("searchNs", System.nanoTime() - start);
        if (!swap) row.put("interactiveNs", System.nanoTime() - start);
        row.put("ns", System.nanoTime() - start);
        SystemClock.sleep(450);
        assertTrue("重定位", ui(() -> layout.visible(layout.getActionCard(search))));
        if ("linkPixels".equals(Bench.args.getString("suite"))) return;
        if (!swap) {
            if (diagnostics != null && dense) {
                if (!linkBatch.isEmpty()) probe = new LinkBatchProbe(Integer.parseInt(linkBatch));
                try (var trace = diagnostics.observe(activity.getWindow())) {
                    frames("pan", target, row);
                    trace.awaitLastFrame();
                } finally {
                    if (probe != null) {
                        ui(() -> { layout.linkProbe = null; return null; });
                        probe.save(row);
                        probe = null;
                    }
                }
            } else frames("pan", target, row);
            frames("zoom", target, row);
        }
    }

    // 只在隔离包的真实窗口检测非整数偏移。测试结束销毁该窗口，不回写任务。
    private void linkPixels() throws Exception {
        Bench.require("linkPixels");
        assertEquals("C", Bench.args.getString("group"));
        assertEquals("R7j", coverage);
        activity = Bench.foreground(false);
        Bench.environment();
        assertTrue(BlueprintRenderer.enabled() && BlueprintRenderer.CLIP_OVERLAP);
        File file = fixture(1000, true);
        JSONObject row = new JSONObject().put("kind", "linkPixels").put("n", 1000);
        try {
            mount();
            sample(row, file, true, false);
            // 先完成搜索高亮和相机动画，保留选中层。
            SystemClock.sleep(1400);
            JSONArray comparisons = new JSONArray();
            row.put("comparisons", comparisons);
            for (int i = 0; i < 2; i++) {
                int step = i;
                ui(() -> {
                    if (step == 0) {
                        var begin = CardLayoutView.class.getDeclaredMethod("beginCameraTransient");
                        begin.setAccessible(true);
                        begin.invoke(layout);
                    }
                    Field x = CardLayoutView.class.getDeclaredField("offsetX");
                    Field y = CardLayoutView.class.getDeclaredField("offsetY");
                    x.setAccessible(true);
                    y.setAccessible(true);
                    float dx = step == 0 ? 0 : -3 * layout.getScaleGridSize();
                    x.setFloat(layout, (float) Math.floor(x.getFloat(layout) + dx) + (step == 0 ? .375f : .625f));
                    y.setFloat(layout, (float) Math.floor(y.getFloat(layout)) + (step == 0 ? .25f : .875f));
                    return null;
                });
                comparisons.put(compareLinks());
            }
            for (int i = 0; i < comparisons.length(); i++) {
                JSONObject result = comparisons.getJSONObject(i);
                assertEquals("原路径帧不稳定", 0, result.getInt("repeatOriginal"));
                assertEquals("分批帧不稳定", 0, result.getInt("repeatSplit"));
                assertEquals("两组连线数不同", result.getInt("originalLines"), result.getInt("splitLines"));
                assertTrue("未实际拆批", result.getInt("splitCalls") > result.getInt("originalCalls"));
                assertEquals("改变合批后有像素差异", 0, result.getInt("changed"));
            }
        } finally {
            detach();
            Files.deleteIfExists(file.toPath());
            Bench.emit(row);
        }
    }

    // 等待当前画布提交后直接读取同位置的窗口，不导出用户图片。
    private Bitmap copyLinks(LinkBatchProbe probe) throws Exception {
        var committed = new CompletableFuture<Void>();
        ui(() -> {
            layout.linkProbe = probe;
            layout.getViewTreeObserver().registerFrameCommitCallback(() -> committed.complete(null));
            layout.invalidate();
            return null;
        });
        committed.get(4, TimeUnit.SECONDS);
        var done = new CompletableFuture<Integer>();
        Bitmap bitmap = ui(() -> {
            int[] xy = new int[2];
            layout.getLocationInWindow(xy);
            int w = layout.getWidth(), h = layout.getHeight();
            Bitmap pixels = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            PixelCopy.request(activity.getWindow(), new Rect(xy[0], xy[1], xy[0] + w, xy[1] + h),
                    pixels, done::complete, new Handler(Looper.getMainLooper()));
            return pixels;
        });
        int status = done.get(4, TimeUnit.SECONDS);
        if (status != PixelCopy.SUCCESS) bitmap.recycle();
        assertEquals(PixelCopy.SUCCESS, status);
        return bitmap;
    }

    // 逐行比较所有像素，单通道差 1 也记录。逐次释放中间帧。
    private static int changed(Bitmap first, Bitmap second) {
        int w = first.getWidth(), h = first.getHeight(), count = 0;
        assertEquals(w, second.getWidth());
        assertEquals(h, second.getHeight());
        int[] a = new int[w], b = new int[w];
        for (int y = 0; y < h; y++) {
            first.getPixels(a, 0, w, 0, y, w, 1);
            second.getPixels(b, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) if (a[x] != b[x]) count++;
        }
        return count;
    }

    // 对每组取两次相同偏移的像素，差异和实际合批数一起报告。
    private JSONObject compareLinks() throws Exception {
        LinkBatchProbe normal = new LinkBatchProbe(0), split = new LinkBatchProbe(8);
        Bitmap original = null, candidate = null, repeat = null;
        try {
            original = copyLinks(normal);
            repeat = copyLinks(normal);
            int a = changed(original, repeat);
            repeat.recycle();
            repeat = null;
            candidate = copyLinks(split);
            int difference = changed(original, candidate);
            original.recycle();
            original = null;
            repeat = copyLinks(split);
            return new JSONObject().put("width", candidate.getWidth()).put("height", candidate.getHeight())
                    .put("repeatOriginal", a).put("repeatSplit", changed(candidate, repeat))
                    .put("originalLines", normal.peakSolids()).put("splitLines", split.peakSolids())
                    .put("originalCalls", normal.peakCalls()).put("splitCalls", split.peakCalls())
                    .put("changed", difference);
        } finally {
            if (original != null) original.recycle();
            if (candidate != null) candidate.recycle();
            if (repeat != null) repeat.recycle();
            ui(() -> { layout.linkProbe = null; return null; });
        }
    }

    private static int views(View view) {
        int count = 1;
        if (view instanceof ViewGroup group)
            for (int i = 0; i < group.getChildCount(); i++) count += views(group.getChildAt(i));
        return count;
    }

    // 仅诊断平移时读取首选时间线。正式 T09/T10 保留原采样回调。
    private void nextFrame(String mode, Choreographer.FrameCallback callback) {
        if (diagnostics != null && mode.equals("pan")) diagnostics.next(callback);
        else Choreographer.getInstance().postFrameCallback(callback);
    }

    // 每种操作跨 12 个刷新周期，记录 Choreographer 实际帧间隔，单独统计每个手势。
    private void frames(String mode, Action action, JSONObject row) throws Exception {
        var done = new java.util.concurrent.CompletableFuture<JSONArray>();
        ui(() -> {
            // 在采样窗口外读取显示刷新率，避免把降频轮次混入高刷统计。
            if (!coverage.isEmpty() || diagnostics != null) row.put(mode + "StartHz", layout.getDisplay().getRefreshRate());
            nextFrame(mode, new Choreographer.FrameCallback() {
                final JSONArray samples = new JSONArray();
                long previous;
                int step, duplicates;
                @Override public void doFrame(long now) {
                    if (done.isDone()) return;
                    try {
                        // 同一 VSYNC 时间戳可能重复回调。保留次数，但不推进手势或记为零耗时帧。
                        if (previous > 0 && previous == now) {
                            row.put(mode + "RepeatedVsync", ++duplicates);
                            nextFrame(mode, this);
                            return;
                        }
                        if (now < previous) throw new AssertionError("帧时间戳倒退");
                        if (previous > 0) samples.put(now - previous);
                        previous = now;
                        if (diagnostics != null && mode.equals("pan")) {
                            diagnostics.vsync(step, now);
                            if (probe != null) {
                                if (step == 0) layout.linkProbe = probe;
                                probe.interval(step, now);
                                if (step == 12) layout.linkProbe = null;
                            }
                        }
                        switch (mode) {
                            case "drag" -> layout.drag(action, step);
                            case "zoom" -> layout.setScaleValue(0.75f + Math.min(step, 12 - step) * 0.015f);
                            case "pan" -> { if (step == 0) layout.panBy(-3 * layout.getScaleGridSize(), 0); }
                        }
                        if (++step > 12) done.complete(samples);
                        else nextFrame(mode, this);
                    } catch (Exception | AssertionError e) {
                        done.completeExceptionally(e);
                    }
                }
            });
            return null;
        });
        try {
            row.put(mode + "FramesNs", done.get(8, TimeUnit.SECONDS));
            if (!coverage.isEmpty() || diagnostics != null) row.put(mode + "EndHz", ui(() -> layout.getDisplay().getRefreshRate()));
        } finally {
            done.cancel(false);
        }
    }

    private static final class Probe extends CardLayoutView {
        private long start, down;
        private float x, y;
        private final Set<String> expected = new HashSet<>(), wires = new HashSet<>();
        private volatile long first, ready, fill, prepare;
        private volatile int seen, lines;
        private volatile String failure, missing;

        Probe(Activity activity) {
            super(activity, null);
        }

        // 清单由固定序号生成，不读取窗口队列、READY 或场景的应有计数。
        void load(Task task, int k, boolean dense, long begin) {
            start = begin;
            ready = first = fill = 0;
            seen = lines = 0;
            failure = missing = null;
            expected.clear();
            wires.clear();
            for (int i = 0; i < k; i++) {
                expected.add(id(i));
                if (i < k - 1 || dense) wires.add(id(i) + "/" + id((i + 1) % k));
            }
            long t = System.nanoTime();
            setTask(task);
            prepare = System.nanoTime() - t;
            whenLoaded(() -> ready = System.nanoTime() - start);
        }

        private static String id(int i) {
            return new UUID(1, i).toString();
        }

        boolean visible(ActionCard c) {
            return c != null && c.isShown() && c.isNeedDraw() && c.getAlpha() > 0
                    && c.getWidth() > 0 && c.getHeight() > 0 && c.getX() < getWidth() && c.getY() < getHeight()
                    && c.getX() + c.getWidth() * c.getScaleX() > 0 && c.getY() + c.getHeight() * c.getScaleY() > 0;
        }

        // 只在测试 APK 检查 LinkScene 当帧实际生成的路径，不开放产品内部字段。
        private static Object read(Object obj, String field) throws Exception {
            Class<?> type = obj instanceof Probe ? CardLayoutView.class : obj.getClass();
            Field f = type.getDeclaredField(field);
            f.setAccessible(true);
            return f.get(obj);
        }

        @Override protected void dispatchDraw(Canvas canvas) {
            super.dispatchDraw(canvas);
            if (start == 0 || fill > 0 || failure != null) return;
            long stamp = System.nanoTime() - start;
            try {
                Set<String> cards = new HashSet<>(), paths = new HashSet<>();
                for (int i = 0; i < getChildCount(); i++) {
                    if (getChildAt(i) instanceof ActionCard c && visible(c))
                        assertTrue("重复挂载", cards.add(c.getAction().getId()));
                    if (getChildAt(i) instanceof BlueprintRenderer.Layer layer && visible(layer))
                        assertTrue("重复绘制", cards.add(layer.action.getId()));
                }
                seen = cards.size();
                if (seen > 0 && first == 0) first = stamp;
                if (cards.equals(expected)) {
                    for (Object item : (List<?>) read(read(this, "linkScene"), "items")) {
                        LinkEndpoint a = (LinkEndpoint) read(item, "start"), b = (LinkEndpoint) read(item, "end");
                        String from = a.getPin().getOwnerId(), to = b.getPin().getOwnerId();
                        if (!cards.contains(from) || !cards.contains(to)) continue;
                        if (a.isShown() && b.isShown() && (boolean) read(item, "valid"))
                            assertTrue("重复连线", paths.add(from + "/" + to));
                    }
                }
                lines = paths.size();
                if (cards.equals(expected) && paths.equals(wires) && ready > 0) {
                    fill = stamp;
                } else {
                    missing = "cards=" + seen + "/" + expected.size() + ", lines=" + lines + "/" + wires.size();
                    postInvalidateOnAnimation();
                }
            } catch (Exception | AssertionError e) {
                failure = e.toString();
            }
        }

        // 首张卡的左上标题区避开密集图叠放的后续卡和针脚。
        private boolean visible(BlueprintRenderer.Layer v) {
            return v.painted && v.isShown() && v.getAlpha() > 0 && v.getWidth() > 0 && v.getHeight() > 0
                    && v.getX() < getWidth() && v.getY() < getHeight()
                    && v.getX() + v.getWidth() * v.getScaleX() > 0
                    && v.getY() + v.getHeight() * v.getScaleY() > 0;
        }

        private void down(Action target) {
            BlueprintRenderer.Layer layer = null;
            for (int i = 0; i < getChildCount(); i++) {
                if (getChildAt(i) instanceof BlueprintRenderer.Layer v && v.action == target) layer = v;
            }
            ActionCard card = layer == null ? getActionCard(target) : null;
            View drawn = layer == null ? card : layer;
            assertTrue(layer == null ? visible(card) : visible(layer));
            float grid = getScaleGridSize();
            for (float dy = 0.5f; dy < 7 && dy * grid < drawn.getHeight() * getScale(); dy += 0.5f) {
                for (float dx = 0.5f; dx < 3; dx += 0.5f) {
                    if (layer != null) {
                        if (!layer.stamp.geometry().isEmpty(dx * grid / getScale(), dy * grid / getScale())) continue;
                    } else if (!card.isEmptyPosition(dx * grid, dy * grid)
                            || card.getLinkAblePinView(dx * grid, dy * grid) != null) continue;
                    x = drawn.getX() + dx * grid;
                    y = drawn.getY() + dy * grid;
                    down = SystemClock.uptimeMillis();
                    touch(MotionEvent.ACTION_DOWN, x);
                    return;
                }
            }
            fail("标题区无空白触点");
        }

        private void touch(int type, float px) {
            MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), type, px, y, 0);
            try {
                assertTrue(dispatchTouchEvent(event));
            } finally {
                event.recycle();
            }
        }

        void click(Action target) {
            down(target);
            touch(MotionEvent.ACTION_UP, x);
            assertEquals(List.of(target), getSelectedActions());
            assertSame(getActionCard(target), getChildAt(getChildCount() - 1));
        }

        void drag(Action target, int step) {
            if (step == 0) down(target);
            else touch(step == 12 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE,
                    x + step * getScaleGridSize() / 2);
        }
    }
}
