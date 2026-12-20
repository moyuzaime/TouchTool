package top.bogey.touch_tool.utils;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Point;
import android.graphics.Rect;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.area.AreaFromIntegerAction;
import top.bogey.touch_tool.bean.action.area.AreaOffsetAction;
import top.bogey.touch_tool.bean.action.area.AreaToIntegerAction;
import top.bogey.touch_tool.bean.action.area.CheckAreaContainPosAction;
import top.bogey.touch_tool.bean.action.area.CheckAreaRelationAction;
import top.bogey.touch_tool.bean.action.area.GetAreaCenterAction;
import top.bogey.touch_tool.bean.action.area.GetAreaIntersectionAction;
import top.bogey.touch_tool.bean.action.bool.BooleanAndAction;
import top.bogey.touch_tool.bean.action.image.ColorEqualAction;
import top.bogey.touch_tool.bean.action.image.CropImageAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.number.NumberGreaterAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.point.PointFromIntegerAction;
import top.bogey.touch_tool.bean.action.point.PointOffsetAction;
import top.bogey.touch_tool.bean.action.point.PointToIntegerAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinColor;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.engine.EngineDiagnostics;
import top.bogey.touch_tool.runtime.engine.EngineOptions;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** R20 几何与颜色双路径。复用 P13 的样本和识别入口，在条件帧内只按需读取实际连线。 */
public class GeometryConditionsDeviceTest {
    private boolean enabled, diagnostics;
    private long handles;

    @Before public void setup() {
        Bench.require("r20");
        handles = RustCore.activeHandles();
        diagnostics = RustCore.DIAGNOSTICS;
        RustCore.DIAGNOSTICS = true;
        enabled = true;
    }

    @After public void cleanup() {
        if (!enabled) return;
        EngineOptions.configure(false);
        RustCore.DIAGNOSTICS = diagnostics;
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(handles, RustCore.activeHandles());
    }

    // 用两个空条件动作区分实际出口。可选前置动作用于接收关系枚举或执行本地图像裁剪。
    private static final class Graph {
        final Task task = new Task();
        final ManualStartAction start = add(new ManualStartAction());
        final IfConditionAction gate = add(new IfConditionAction());
        final IfConditionAction yes = add(new IfConditionAction()), no = add(new IfConditionAction());
        final List<Action> prefix = new ArrayList<>();
        Consumer<Trace> seed;

        Graph() { this(null); }

        Graph(ExecuteAction head) {
            Pin previous = start.getExecutePin();
            if (head != null) {
                previous.mutualAddLink(task, add(head).getInPin());
                previous = head.getOutPin();
                prefix.add(head);
            }
            previous.mutualAddLink(task, gate.getInPin());
            gate.getOutPin().mutualAddLink(task, yes.getInPin());
            gate.getPins().get(3).mutualAddLink(task, no.getInPin());
        }

        <T extends Action> T add(T action) {
            task.addAction(action);
            return action;
        }

        void link(Action from, int out, Action to, int in) {
            from.getPins().get(out).mutualAddLink(task, to.getPins().get(in));
        }
    }

    // 计时仅覆盖条件入口至最后一次输入回调，包含诊断成本。图像识别在条件图外单独测量。
    private static final class Trace extends TaskRunnable {
        final Graph graph;
        final List<String> events = new ArrayList<>();
        long entered, started, conditionNs;

        Trace(Graph graph) {
            super(graph.task, graph.start);
            this.graph = graph;
            setDebug(false);
        }

        @Override public void addExecuteProgress(Action action) {
            super.addExecuteProgress(action);
            if (getProgress() == 1 && graph.seed != null) graph.seed.accept(this);
            events.add(action.getId());
            entered = RustCore.jniCalls();
            if (action.getId().equals(graph.gate.getId())) started = System.nanoTime();
        }

        @Override public void addCalculateProgress(Action action) {
            if (started != 0) conditionNs = System.nanoTime() - started;
            super.addCalculateProgress(action);
            assertEquals(entered, RustCore.jniCalls());
            events.add(action.getId());
        }

        Pin pin(Action original, int index) {
            return getTask().getAction(original.getId()).getPins().get(index);
        }

        int integer(Action action, int i) { return pin(action, i).getValue(PinInteger.class).intValue(); }
        Point point(Action action, int i) { return pin(action, i).getValue(PinPoint.class).getValue(); }
        Rect area(Action action, int i) { return pin(action, i).getValue(PinArea.class).getValue(); }
    }

    // 逐侧检查工作副本上的动作 ID、出口和实际产物，保留独立于 UUID 的可重算记录。
    private void replay(String sample, Graph graph, boolean answer, Function<Trace, String> check,
                        Action... inputs) throws Exception {
        List<Action> order = new ArrayList<>(graph.prefix);
        order.add(graph.gate);
        order.addAll(List.of(inputs));
        order.add(answer ? graph.yes : graph.no);
        int steps = graph.prefix.isEmpty() ? 2 : 3;
        for (boolean candidate : new boolean[]{false, true}) {
            EngineOptions.configure(candidate);
            Trace run = new Trace(graph);
            long calls = RustCore.jniCalls(), bytes = RustCore.transferBytes();
            graph.task.execute(run, graph.start, ok -> assertTrue(ok));
            calls = RustCore.jniCalls() - calls;
            bytes = RustCore.transferBytes() - bytes;
            assertEquals(sample + " " + run.getExecutionFallback(), candidate ? "RUST_FRAMES" : "JAVA", run.getExecutionPath());
            assertEquals(sample, steps, run.getProgress());
            assertEquals(sample, order.stream().map(Action::getId).toList(), run.events);
            assertEquals(sample, candidate ? steps + 4 : 0, calls);
            String observed = check.apply(run);
            assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
            assertEquals(handles, RustCore.activeHandles());
            Bench.emit(new JSONObject().put("kind", "geometry").put("sample", sample).put("answer", answer)
                    .put("path", run.getExecutionPath()).put("steps", steps).put("evaluations", order.size() - steps)
                    .put("jni", calls).put("bytes", bytes).put("observed", observed).put("conditionNs", run.conditionNs));
        }
    }

    // 整数、比例点、矩形往返，向不同方向偏移。比较读取一个输出，剩余输出必须也已更新。
    @Test public void conversions() throws Exception {
        Graph g = new Graph();
        var source = g.add(new PointFromIntegerAction());
        var shift = g.add(new PointOffsetAction());
        var point = g.add(new PointToIntegerAction());
        var box = g.add(new AreaFromIntegerAction());
        var move = g.add(new AreaOffsetAction());
        var area = g.add(new AreaToIntegerAction());
        var greater = g.add(new NumberGreaterAction());
        g.link(source, 2, shift, 0);
        g.link(shift, 2, point, 0);
        g.link(point, 1, greater, 0);
        g.link(box, 4, move, 0);
        g.link(move, 2, area, 0);
        g.link(area, 1, greater, 1);
        g.link(greater, 3, g.gate, 2);
        int[] bounds = {-7, -9, 18, 28};
        for (int i = 0; i < 4; i++) box.getPins().get(i).setValue(new PinInteger(bounds[i]));
        shift.getPins().get(1).setValue(new PinPoint(-9, 17));
        move.getPins().get(1).setValue(new PinPoint(8, -10));
        for (int x : new int[]{-43, 0, 9, 10, 11, 12500}) {
            source.getPins().get(0).setValue(new PinInteger(x));
            source.getPins().get(1).setValue(new PinInteger(-x));
            replay("offset/" + x, g, x > 10, run -> {
                assertEquals(new Point(x, -x), run.point(source, 2));
                assertEquals(new Rect(-7, -9, 18, 28), run.area(box, 4));
                Point p = new Point(run.integer(point, 1), run.integer(point, 2));
                Rect r = new Rect(run.integer(area, 1), run.integer(area, 2), run.integer(area, 3), run.integer(area, 4));
                assertEquals(new Point(x - 9, 17 - x), p);
                assertEquals(new Rect(1, -19, 26, 18), r);
                assertNotSame(run.pin(shift, 2).getValue(), run.pin(point, 0).getValue());
                assertNotSame(run.pin(move, 2).getValue(), run.pin(area, 0).getValue());
                return p.x + " " + p.y + " " + r.flattenToString();
            }, source, shift, point, box, move, area, greater);
        }
    }

    // 旧区域按主屏短边缩放，负数向零截断。空、整屏与转置整屏均以 null 交给取图方。
    @Test public void boundaries() throws Exception {
        Graph g = new Graph();
        var contain = g.add(new CheckAreaContainPosAction());
        g.link(contain, 2, g.gate, 2);
        Rect screen = DisplayUtil.getScreenArea(MainApplication.getInstance());
        PinArea scaled = new PinArea(new Rect(-17, -13, 13, 9));
        scaled.setScreen(2 * Math.min(screen.width(), screen.height()));
        contain.getPins().get(0).setValue(scaled);
        for (int[] pos : new int[][]{{-8, -6}, {5, 3}, {0, 0}, {-9, -6}, {-8, -7}, {6, 3}, {5, 4}}) {
            int x = pos[0], y = pos[1];
            contain.getPins().get(1).setValue(new PinPoint(x, y));
            replay("edge/" + x + "/" + y, g, x >= -8 && x < 6 && y >= -6 && y < 4, run -> {
                Rect actual = run.area(contain, 0);
                assertEquals(new Rect(-8, -6, 6, 4), actual);
                assertEquals(new Point(x, y), run.point(contain, 1));
                return actual.flattenToString();
            }, contain);
        }
        int i = 0;
        for (Rect r : List.of(new Rect(), screen, new Rect(0, 0, screen.height(), screen.width()))) {
            contain.getPins().get(0).setValue(new PinArea(r));
            contain.getPins().get(1).setValue(new PinPoint(screen.width() - 1, screen.height() - 1));
            replay("full/" + i++, g, true, run -> {
                assertNull(run.pin(contain, 0).getValue(PinArea.class).getRegionOrNull());
                assertEquals(screen, run.area(contain, 0));
                return "full";
            }, contain);
        }
    }

    // 区域关系枚举写入真实的同型变量。无交集时沿用历史默认区域，避免用上次求值的交集。
    @Test public void intersections() throws Exception {
        var relation = new CheckAreaRelationAction();
        Variable result = new Variable((PinSingleSelect) relation.getPins().get(2).getValue().copy());
        var set = new SetVariableAction(result);
        Graph g = new Graph(set);
        g.task.addVariable(result);
        g.link(g.add(relation), 2, set, 2);
        g.prefix.add(relation);
        var overlap = g.add(new GetAreaIntersectionAction());
        var center = g.add(new GetAreaCenterAction());
        var contain = g.add(new CheckAreaContainPosAction());
        g.link(overlap, 2, center, 0);
        g.link(center, 1, contain, 1);
        g.link(contain, 2, g.gate, 2);
        Rect first = new Rect(-11, -7, 10, 12);
        for (Action input : List.of(relation, overlap, contain)) input.getPins().get(0).setValue(new PinArea(first));
        int i = 0;
        for (Rect second : List.of(first, new Rect(-6, -5, -1, -2), new Rect(-12, -8, 12, 13),
                new Rect(9, 11, 14, 16), new Rect(10, 5, 13, 8), new Rect(-2, 12, 5, 16),
                new Rect(-31, -43, -20, -9))) {
            for (Action input : List.of(relation, overlap)) input.getPins().get(1).setValue(new PinArea(second));
            int index = i < 2 ? 0 : i < 4 ? 1 : 2;
            replay("relation/" + i++, g, index != 2, run -> {
                assertEquals(index, ((PinSingleSelect) run.getTask().getVariable(result.getId()).getSaveValue()).getIndex());
                Rect expected = index == 2 ? DisplayUtil.getScreenArea(MainApplication.getInstance())
                        : new Rect(Math.max(first.left, second.left), Math.max(first.top, second.top),
                        Math.min(first.right, second.right), Math.min(first.bottom, second.bottom));
                assertEquals(expected, run.area(overlap, 2));
                Point actual = run.point(center, 1);
                assertEquals(new Point(expected.centerX(), expected.centerY()), actual);
                return index == 2 ? "2 full" : index + " " + expected.flattenToString() + " " + actual.x + " " + actual.y;
            }, overlap, center, contain);
        }
    }

    // 纯色差和掩码处理彼此独立，颜色比较只使用 RGB，最小阈值为 0。
    @Test public void colorMetrics() throws Exception {
        Graph g = new Graph();
        var equal = g.add(new ColorEqualAction());
        g.link(equal, 4, g.gate, 2);
        // 黑到灰 32 的最小整数通过阈值。HS 灰阶退回 0.7 * 32，OkLab 约为 82.80。
        int[] firstPass = {255, 32, 32, 32, 32, 23, 83};
        for (int mode = 0; mode < firstPass.length; mode++) {
            equal.getPins().get(3).getValue(PinSingleSelect.class).setIndex(mode);
            for (int threshold : new int[]{-1, firstPass[mode] - 1, firstPass[mode]}) {
                equal.getPins().get(0).setValue(new PinColor(new PinColor.ColorInfo(Color.BLACK, 5, 8)));
                int rgb = threshold < 0 ? Color.TRANSPARENT : 0xff202020;
                equal.getPins().get(1).setValue(new PinColor(new PinColor.ColorInfo(rgb, 0, 20)));
                equal.getPins().get(2).setValue(new PinInteger(threshold));
                replay("color/" + mode + "/" + threshold, g, threshold < 0 || threshold == firstPass[mode], run -> {
                    int actual = run.pin(equal, 1).getValue(PinColor.class).getValue().getColor();
                    assertEquals(rgb, actual);
                    return Integer.toHexString(actual);
                }, equal);
            }
        }
        // 色轮跨越 0°，两种红色的色相角距离为 120/255 度，换算后为 2/3。
        equal.getPins().get(0).setValue(new PinColor(new PinColor.ColorInfo(0xffff0001, 0, 0)));
        equal.getPins().get(1).setValue(new PinColor(new PinColor.ColorInfo(0xffff0100, 0, 0)));
        equal.getPins().get(3).getValue(PinSingleSelect.class).setIndex(4);
        for (int threshold : new int[]{0, 1}) {
            equal.getPins().get(2).setValue(new PinInteger(threshold));
            replay("hue/" + threshold, g, threshold == 1,
                    run -> Integer.toString(run.pin(equal, 3).getValue(PinSingleSelect.class).getIndex()), equal);
        }
    }

    // 在运行时注入同一张不可变图，避免编码影响像素。整图裁剪可共享原图，只释放独立结果。
    @Test public void croppedOffsets() throws Exception {
        try (var scene = VisionBaselineDeviceTest.scene(112, 88, 16, false, false)) {
            Bitmap original = scene.screen().copy(Bitmap.Config.ARGB_8888, false);
            try {
                CropImageAction crop = new CropImageAction();
                Graph g = new Graph(crop);
                g.seed = run -> run.pin(crop, 2).getValue(PinImage.class).setImage(original);
                int i = 0;
                for (Rect requested : List.of(new Rect(-7, 8, 13, 24), new Rect(16, -3, 29, 14),
                        new Rect(-7, -3, 130, 94), new Rect(0, 0, 112, 88), new Rect(110, 86, 120, 90),
                        new Rect(-19, -15, -2, -1), new Rect(112, 0, 125, 20))) {
                    crop.getPins().get(3).setValue(new PinArea(requested));
                    Rect actual = new Rect();
                    boolean present = actual.setIntersect(requested, new Rect(0, 0, 112, 88));
                    // 裁剪输出保持未连线，单独核对控制帧内的原业务调用和后继选择。
                    g.gate.getPins().get(2).setValue(new PinBoolean(present));
                    replay("crop/" + i++, g, present, run -> {
                        Bitmap image = run.pin(crop, 4).getValue(PinImage.class).getImage();
                        try {
                            assertSame(original, run.pin(crop, 2).getValue(PinImage.class).getImage());
                            assertFalse(original.isRecycled());
                            assertTrue(scene.screen().sameAs(original));
                            assertEquals(new Point(actual.left, actual.top), run.point(crop, 5));
                            assertEquals(present, image != null);
                            if (!present) return "empty";
                            assertEquals(actual.width(), image.getWidth());
                            assertEquals(actual.height(), image.getHeight());
                            for (int y = 0; y < image.getHeight(); y++) {
                                for (int x = 0; x < image.getWidth(); x++) {
                                    assertEquals(original.getPixel(actual.left + x, actual.top + y), image.getPixel(x, y));
                                }
                            }
                            return actual.flattenToString();
                        } finally {
                            if (image != null && image != original) image.recycle();
                        }
                    });
                }
                assertTrue(scene.screen().sameAs(original));
            } finally {
                original.recycle();
            }
        }
    }

    // 旋转源和模板各自独立创建新图。原始位图由外层 P13 样本持有。
    private static Bitmap rotate(Bitmap bitmap, int degrees) {
        Matrix matrix = new Matrix();
        matrix.setRotate(degrees);
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, false);
    }

    // P13 的 320×224 / 48 片段，参考 JNI 与标准档各跑一次。只记录静态图像与条件耗时。
    @Test public void rotatedVision() throws Exception {
        System.loadLibrary("native");
        for (int scene = 0; scene < 3; scene++) {
            try (var source = VisionBaselineDeviceTest.scene(320, 224, 48, scene == 1, scene == 2)) {
                Rect truth = source.truth().isEmpty() ? null : new Rect(source.truth().get(0));
                for (int degrees = 0; degrees < 360; degrees += 90) {
                    Bitmap screen = rotate(source.screen(), degrees);
                    Bitmap target = rotate(source.target(), degrees);
                    var rotated = new VisionBaselineDeviceTest.Sample(source.id(), screen, target,
                            truth == null ? List.of() : List.of(truth), source.threshold(), source.mask(), source.limit());
                    int height = screen.getHeight();
                    try {
                        match(rotated, degrees);
                    } finally {
                        if (screen != source.screen()) screen.recycle();
                        if (target != source.target()) target.recycle();
                    }
                    assertFalse(source.screen().isRecycled());
                    assertFalse(source.target().isRecycled());
                    if (truth != null) truth = new Rect(height - truth.bottom, truth.left,
                            height - truth.top, truth.right);
                }
            }
        }
    }

    // 将标准档实际命中框送入条件图。未命中时短路，不读取全屏默认中心，也不发出任何手势。
    private void match(VisionBaselineDeviceTest.Sample scene, int degrees) throws Exception {
        String sample = scene.id() + "/" + degrees;
        long start = System.nanoTime();
        var reference = scene.match(VisionBaselineDeviceTest.Mode.reference);
        long referenceNs = System.nanoTime() - start;
        start = System.nanoTime();
        var standard = scene.match(VisionBaselineDeviceTest.Mode.standard);
        long standardNs = System.nanoTime() - start;
        assertEquals(sample, scene.truth(), reference.stream().map(m -> m.area).toList());
        assertEquals(sample, scene.truth(), standard.stream().map(m -> m.area).toList());
        Bitmap screen = scene.screen();
        assertFalse(screen.isRecycled());
        assertFalse(scene.target().isRecycled());
        boolean hit = !standard.isEmpty();
        Rect frame = new Rect(0, 0, screen.getWidth(), screen.getHeight());
        Rect box = hit ? standard.get(0).area : null;
        Bench.emit(new JSONObject().put("kind", "visionGeometry").put("sample", sample)
                .put("frame", frame.flattenToString()).put("box", hit ? box.flattenToString() : "miss")
                .put("referenceNs", referenceNs).put("standardNs", standardNs));

        Graph g = new Graph();
        var center = g.add(new GetAreaCenterAction());
        var inside = g.add(new CheckAreaContainPosAction());
        var both = g.add(new BooleanAndAction());
        if (hit) center.getPins().get(0).setValue(new PinArea(box));
        inside.getPins().get(0).setValue(new PinArea(frame));
        both.getPins().get(0).setValue(new PinBoolean(hit));
        both.getPins().get(4).setValue(new PinBoolean(true));
        g.link(center, 1, inside, 1);
        g.link(inside, 2, both, 1);
        g.link(both, 5, g.gate, 2);
        replay(sample, g, hit, run -> {
            if (!hit) return "miss";
            Point p = run.point(center, 1);
            assertTrue(frame.contains(p.x, p.y));
            assertEquals(new Point(box.centerX(), box.centerY()), p);
            return p.x + " " + p.y;
        }, hit ? new Action[]{center, inside, both} : new Action[]{both});
    }
}
