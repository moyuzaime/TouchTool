package top.bogey.touch_tool.runtime.engine;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Rect;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.point.TouchAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.string.ReadScreenTextAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.adapter.AdapterRequest.Key;
import top.bogey.touch_tool.runtime.adapter.BusinessCall;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.display.BusinessScreen;
import top.bogey.touch_tool.utils.DisplayUtil;

/** 真实控制图，隔离宿主替换读屏与手势后端。识别结果只在调度线程写入本次副本。 */
public final class MixedFrameDeviceTest {
    private final Task task = new Task();
    private final ManualStartAction start = new ManualStartAction();
    private final IfConditionAction branch = new IfConditionAction();
    private final TouchAction tap = new TouchAction(), swipe = new TouchAction();
    private final Variable value = new Variable(new PinInteger());
    private final List<String> expected = new ArrayList<>();

    // 两次循环分别走命中和空白页，每个出口都独立写入变量并等待一次。
    private void graph() {
        ForLoopAction loop = new ForLoopAction();
        ReadScreenTextAction read = new ReadScreenTextAction();
        task.addVariable(value);
        for (Action a : List.of(start, loop, read, branch, tap, swipe)) task.addAction(a);
        loop.getPins().get(4).setValue(new PinInteger(2));
        start.getExecutePin().mutualAddLink(task, loop.getInPin());
        loop.getOutPin().mutualAddLink(task, read.getInPin());
        read.getOutPin().mutualAddLink(task, branch.getInPin());
        expected.add(loop.getId());
        for (TouchAction gesture : List.of(tap, swipe)) {
            SetVariableAction write = new SetVariableAction(value);
            DelayAction delay = new DelayAction();
            delay.getDelay().setValue(new PinValueArea(5, 5));
            task.addAction(write);
            task.addAction(delay);
            branch.getPins().get(gesture == tap ? 1 : 3).mutualAddLink(task, gesture.getInPin());
            gesture.getOutPin().mutualAddLink(task, write.getInPin());
            loop.getPins().get(6).mutualAddLink(task, write.getPinByUid(value.getId()));
            write.getOutPin().mutualAddLink(task, delay.getInPin());
            for (Action a : List.of(read, branch, gesture, write, delay)) expected.add(a.getId());
        }
    }

    private record Result(String text, Rect target) implements BusinessCall.Value {
        @Override public void close() { } // 仅含值，位图在生产线程归还。
    }

    private final class Run extends TaskRunnable {
        final BusinessScreen screen;
        final BusinessOcr ocr;
        final ExecutorService pool = Executors.newSingleThreadExecutor();
        final Thread owner = Thread.currentThread();
        final List<String> order = new ArrayList<>(), events = new ArrayList<>();
        final List<Key> keys = new ArrayList<>();
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        Rect target;

        Run(BusinessScreen screen, BusinessOcr ocr) {
            super(MixedFrameDeviceTest.this.task, MixedFrameDeviceTest.this.start);
            this.screen = screen;
            this.ocr = ocr;
        }

        @Override public void addExecuteProgress(Action action) {
            super.addExecuteProgress(action);
            assertSame(owner, Thread.currentThread());
            order.add(action.getId());
        }

        @Override public void sleep(long ms) {
            assertEquals(5, ms);
            int saved = ((PinInteger) getTask().getVariable(value.getId()).getSaveValue()).intValue();
            events.add("write=" + saved);
            super.sleep(ms);
            events.add("wait");
        }

        // 截图和 OCR 均来自测试包自己的私有屏，不保留帧、识别原文或用户画面。
        private Result read() throws Exception {
            Bitmap frame = screen.capture();
            try {
                Rect roi = BusinessScreen.ocrArea();
                Bitmap crop = Bitmap.createBitmap(frame, roi.left, roi.top, roi.width(), roi.height());
                String text;
                try { text = ocr.read(crop).replaceAll("\\s+", ""); }
                finally { if (crop != frame) crop.recycle(); }
                Bitmap image = BusinessScreen.template();
                try {
                    Rect found = DisplayUtil.matchTemplate(frame, image, BusinessScreen.imageArea(), 90);
                    assertEquals(screen.hit() ? BusinessScreen.target() : null, found);
                    assertEquals(screen.hit() ? BusinessScreen.TEXT.replaceAll("\\s+", "") : "", text);
                    return new Result(text, found);
                } finally { image.recycle(); }
            } finally { frame.recycle(); }
        }

        @Override public BusinessCall<?> prepareBusiness(ExecuteAction action) {
            boolean scan = action instanceof ReadScreenTextAction;
            boolean hit = action.getId().equals(tap.getId());
            if (!scan && !hit && !action.getId().equals(swipe.getId())) throw new AssertionError();
            Rect position = target;
            return new BusinessCall<>(Result.class, TimeUnit.SECONDS.toNanos(25)) {
                @Override protected void submit(Key key, Completion sink) {
                    keys.add(key);
                    pool.execute(() -> {
                        Result result;
                        try {
                            assertNotSame(owner, Thread.currentThread());
                            if (scan) result = read();
                            else {
                                assertEquals(hit, position != null);
                                if (hit) {
                                    assertEquals(360, position.centerX());
                                    assertEquals(440, position.centerY());
                                }
                                screen.advance(hit);
                                result = new Result("", null);
                            }
                        } catch (Throwable reason) {
                            failure.set(reason);
                            sink.deliver(key, new Reply(Outcome.UNKNOWN, null));
                            return;
                        }
                        sink.deliver(key, new Reply(Outcome.SUCCESS, result));
                    });
                }

                @Override protected Pin apply(Result result) {
                    assertSame(owner, Thread.currentThread());
                    if (scan) {
                        target = result.target();
                        action.getPins().get(2).getValue(PinString.class).setValue(result.text());
                        boolean found = target != null && !result.text().isEmpty();
                        getTask().getAction(branch.getId()).getPins().get(2).setValue(new PinBoolean(found));
                        events.add(found ? "hit" : "miss");
                    } else events.add(hit ? "tap" : "swipe");
                    return action.getOutPin();
                }
            };
        }
    }

    @Test public void sameInstance() throws Exception {
        Bench.require("engine");
        Bench.foreground(false);
        graph();
        EngineOptions.configure(false);
        long handles = RustCore.activeHandles();
        try (BusinessScreen screen = BusinessScreen.open(); BusinessOcr reader = new BusinessOcr()) {
            for (boolean enabled : new boolean[]{false, true}) {
                EngineOptions.configure(enabled);
                int before = screen.sequence();
                Run run = new Run(screen, reader);
                try {
                    task.execute(run, start, ok -> assertTrue(ok));
                } finally {
                    run.pool.shutdownNow();
                    assertTrue(run.pool.awaitTermination(5, TimeUnit.SECONDS));
                    if (run.failure.get() != null) throw new AssertionError(run.failure.get());
                }
                assertEquals(run.getExecutionFallback(), enabled ? "RUST_FRAMES" : "JAVA", run.getExecutionPath());
                assertEquals(expected, run.order);
                assertEquals(List.of("hit", "tap", "write=1", "wait", "miss", "swipe", "write=2", "wait"), run.events);
                assertEquals(before + 2, screen.sequence());
                assertEquals(4, run.getConsumedResults());
                assertEquals(4, run.keys.size());
                assertEquals(0, ((PinInteger) value.getSaveValue()).intValue());
                JSONArray tickets = new JSONArray();
                for (int i = 0; i < 4; i++) {
                    Key key = run.keys.get(i);
                    assertEquals(run.keys.get(0).generation(), key.generation());
                    assertEquals(key.generation(), key.branch());
                    assertEquals(i + 1, key.sequence());
                    if (enabled) assertTrue(key.frame() > (i == 0 ? 0 : run.keys.get(i - 1).frame()));
                    tickets.put(key.frame());
                }
                assertEquals(handles, RustCore.activeHandles());
                Bench.emit(new JSONObject().put("kind", "mixedFrame").put("path", run.getExecutionPath())
                        .put("tickets", tickets).put("actions", run.order.size()).put("events", new JSONArray(run.events))
                        .put("hostNs", run.getBusinessNanos()).put("waitNs", run.getBusinessWaitNanos())
                        .put("handles", handles).put("pages", screen.sequence() - before));
            }
        } finally { EngineOptions.configure(false); }
    }
}
