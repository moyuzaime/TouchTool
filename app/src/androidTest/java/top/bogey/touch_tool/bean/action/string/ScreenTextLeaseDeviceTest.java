package top.bogey.touch_tool.bean.action.string;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.bean.save.model.ModelResult;
import top.bogey.touch_tool.bean.save.model.OcrModel;
import top.bogey.touch_tool.bean.save.model.OcrModelConfig;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.service.ScreenFrame;
import top.bogey.touch_tool.service.ScreenFrameDeviceTest;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.tree.TreeQuality;

import static org.junit.Assert.*;

/** 模拟同步模型的推理时点，实际走读屏的裁剪、阈值、缓存与释放代码。 */
public final class ScreenTextLeaseDeviceTest {
    @Before public void setup() { Bench.require("r20"); }

    private static final class Probe extends TaskRunnable {
        final List<String> logs = new ArrayList<>();
        int session = 11, rotation, version = 1;
        volatile boolean cancelled;
        Bitmap latest;

        Probe() { super(new Task(), null); }
        @Override public ScreenFrame acquireVisionFrame() {
            if (latest != null) assertTrue(latest.isRecycled());
            latest = Bitmap.createBitmap(40, 60, Bitmap.Config.ARGB_8888);
            latest.eraseColor(Color.GREEN);
            return ScreenFrameDeviceTest.virtual(latest, session, version, rotation);
        }
        @Override public boolean isCurrentInterrupt() { return cancelled; }
        @Override public void addLog(String text) { logs.add(text); }

        String read(Model model, Rect roi) {
            return ReadScreenTextAction.readFrame(this, null, 37, model, "",
                    TreeQuality.evaluateCounts(0, 0, 0, 0), roi);
        }
    }

    private static final class Model extends OcrModel {
        final OcrModelConfig config = new OcrModelConfig("读屏测试");
        final String label;
        int calls;
        Bitmap input;
        Runnable inference;

        Model(String text) { label = text; }
        @Override public OcrModelConfig getDetConfig() { return config; }
        @Override public List<ModelResult> execute(Context context, Bitmap bitmap, float threshold) {
            input = bitmap;
            calls++;
            if (inference != null) inference.run();
            assertEquals(Color.GREEN, bitmap.getPixel(0, 0));
            return List.of(new ModelResult(label, 0.9f), new ModelResult("低置信度", 0.2f));
        }
    }

    @Test public void fullFrameCacheRequiresSameModelSessionRotationVersionAndRegion() {
        Probe run = new Probe();
        Model a = new Model("模型甲");
        assertEquals("模型甲", run.read(a, null));
        assertSame(run.latest, a.input);
        assertTrue(a.input.isRecycled());
        assertEquals("模型甲", run.read(a, new Rect(-3, -4, 45, 65)));
        assertTrue(run.logs.get(1).contains("命中 OCR 缓存"));
        assertEquals(1, a.calls);
        Model b = new Model("模型乙");
        assertEquals("模型乙", run.read(b, null));
        run.rotation++;
        assertEquals("模型乙", run.read(b, null));
        run.version++;
        assertEquals("模型乙", run.read(b, null));
        run.session++;
        assertEquals("模型乙", run.read(b, null));
        b.inference = () -> {
            assertNotSame(run.latest, b.input);
            assertEquals(8, b.input.getWidth());
            assertEquals(10, b.input.getHeight());
        };
        assertEquals("模型乙", run.read(b, new Rect(-2, 6, 8, 16)));
        assertTrue(b.input.isRecycled());
        assertTrue(run.latest.isRecycled());
        assertEquals(5, b.calls);
    }

    @Test public void inPlaceModelSettingsInvalidateSameFrameEvenDuringInference() {
        Probe run = new Probe();
        Model model = new Model("配置变更");
        assertEquals("配置变更", run.read(model, null));
        model.config.setDetThreshold(0.18f);
        assertEquals("配置变更", run.read(model, null));
        model.config.setBoxScore(0.45f);
        assertEquals("配置变更", run.read(model, null));
        model.config.setUnclipRatio(2f);
        model.inference = () -> model.config.setUnclipRatio(3f);
        assertEquals("配置变更", run.read(model, null));
        model.inference = null;
        assertEquals("配置变更", run.read(model, null));
        assertEquals("配置变更", run.read(model, null));
        assertEquals(5, model.calls);
    }

    @Test public void inferenceExceptionReleasesCropAndOriginalWithoutCaching() {
        Probe run = new Probe();
        Model model = new Model("再次识别");
        model.inference = () -> { throw new IllegalStateException("模型执行异常"); };
        Rect roi = new Rect(4, 3, 12, 9);
        assertEquals("模型执行异常", assertThrows(IllegalStateException.class, () -> run.read(model, roi)).getMessage());
        assertTrue(model.input.isRecycled());
        assertTrue(run.latest.isRecycled());
        model.inference = null;
        assertEquals("再次识别", run.read(model, roi));
        assertEquals(2, model.calls);
    }

    @Test public void stoppedResultDoesNotEscapeWhileReaderKeepsPixels() throws Exception {
        Probe run = new Probe();
        Model model = new Model("迟到结果");
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        model.inference = () -> {
            entered.countDown();
            try {
                assertTrue(finish.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        };
        FutureTask<String> read = new FutureTask<>(() -> run.read(model, null));
        new Thread(read, "R20-OCR").start();
        try {
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            run.cancelled = true;
            assertFalse(model.input.isRecycled());
        } finally {
            finish.countDown();
        }
        assertEquals("", read.get(3, TimeUnit.SECONDS));
        assertTrue(model.input.isRecycled());
        assertTrue(run.logs.isEmpty());
        run.cancelled = false;
        model.inference = null;
        assertEquals("迟到结果", run.read(model, null));
        assertEquals(2, model.calls);
    }
}
