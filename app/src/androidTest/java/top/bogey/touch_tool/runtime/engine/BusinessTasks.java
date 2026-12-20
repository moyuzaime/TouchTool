package top.bogey.touch_tool.runtime.engine;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.list.ListAddAction;
import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.map.MapSetAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.other.log.ActionLog;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.save.log.LogSave;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.save.model.LiteRTModel;
import top.bogey.touch_tool.bean.save.model.ModelResult;
import top.bogey.touch_tool.bean.save.model.ModelSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.display.BusinessScreen;
import top.bogey.touch_tool.utils.DisplayUtil;

/** 仅由隔离包的监测线程调度。输入必须通过自有虚拟屏的逐页检查。 */
public final class BusinessTasks implements AutoCloseable {
    private static final int COUNT = 8;
    private static final int STOP_WAIT = 30000;
    private final BusinessScreen screen;
    private final LiteRTModel model;
    private final Bitmap template;
    private final BusinessOcr mlkit;
    private final LogSaver saver = LogSaver.getInstance();
    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private final Task vision = new Task(), data = new Task();
    private final IfConditionAction condition = new IfConditionAction();
    private final DelayAction yes = delay(), no = delay(), wait = delay(), tail = delay();
    private final Variable number = new Variable(new PinInteger());
    private final Variable list = new Variable(new PinList(new PinInteger()));
    private final Variable map = new Variable(new PinMap(new PinInteger(), new PinInteger()));
    private final List<String> dataOrder = new ArrayList<>();
    private boolean running, closed, stopVerified, restartVerified;
    private long cycles, logs, stops, restarts;
    private Trace active;

    // 优先使用隔离包里已有的 OCR 模型。独立识别后端单列，不计入应用内 OCR 卡验收。
    public BusinessTasks(BusinessScreen screen) throws Exception {
        assertNotSame(Looper.getMainLooper(), Looper.myLooper());
        assertEquals("top.bogey.touch_tool.r0", MainApplication.getInstance().getPackageName());
        this.screen = screen;
        assertTrue(screen.displayId() > 0);
        List<LiteRTModel> models = ModelSaver.getInstance().getModelList(LiteRTModel.ModelType.OCR);
        model = models.isEmpty() ? null : models.get(0);
        prepareTasks();
        template = BusinessScreen.template();
        try {
            mlkit = model == null ? new BusinessOcr() : null;
        } catch (Exception | Error failure) {
            template.recycle();
            pool.shutdownNow();
            throw failure;
        }
        running = true;
    }

    private static DelayAction delay() {
        DelayAction result = new DelayAction();
        result.getDelay().setValue(new PinValueArea(0, 0));
        return result;
    }

    // 分支两端按实际执行的动作 ID 区分。数据任务循环写入局部变量，再将读回值加入列表和字典。
    private void prepareTasks() {
        ManualStartAction start = new ManualStartAction();
        for (Action a : List.of(start, condition, yes, no)) vision.addAction(a);
        start.getExecutePin().mutualAddLink(vision, condition.getInPin());
        condition.getOutPin().mutualAddLink(vision, yes.getInPin());
        condition.getPins().get(3).mutualAddLink(vision, no.getInPin());

        for (Variable v : List.of(number, list, map)) data.addVariable(v);
        ManualStartAction begin = new ManualStartAction();
        ForLoopAction loop = new ForLoopAction();
        SetVariableAction set = new SetVariableAction(number);
        GetVariableAction read = new GetVariableAction(number);
        GetVariableAction readList = new GetVariableAction(list), readMap = new GetVariableAction(map);
        ListAddAction add = new ListAddAction();
        MapSetAction put = new MapSetAction();
        for (Action a : List.of(begin, loop, set, read, readList, readMap, add, put, wait, tail))
            data.addAction(a);
        loop.getPins().get(4).setValue(new PinInteger(COUNT));
        begin.getExecutePin().mutualAddLink(data, loop.getInPin());
        loop.getOutPin().mutualAddLink(data, set.getInPin());
        loop.getPins().get(6).mutualAddLink(data, set.getPinByUid(number.getId()));
        set.getOutPin().mutualAddLink(data, add.getInPin());
        add.getOutPin().mutualAddLink(data, put.getInPin());
        readList.getPins().get(0).mutualAddLink(data, add.getPins().get(2));
        readMap.getPins().get(0).mutualAddLink(data, put.getPins().get(2));
        read.getPins().get(0).mutualAddLink(data, add.getPins().get(3));
        read.getPins().get(0).mutualAddLink(data, put.getPins().get(3));
        read.getPins().get(0).mutualAddLink(data, put.getPins().get(4));
        loop.getPins().get(7).mutualAddLink(data, wait.getInPin());
        wait.getOutPin().mutualAddLink(data, tail.getInPin());
        dataOrder.add(loop.getId());
        for (int i = 0; i < COUNT; i++) dataOrder.addAll(List.of(set.getId(), add.getId(), put.getId()));
        dataOrder.add(wait.getId());
        dataOrder.add(tail.getId());
    }

    // 只观测原有进度和等待，不覆盖业务行为。
    private static final class Trace extends TaskRunnable {
        final List<String> order = new ArrayList<>();
        final CountDownLatch entered = new CountDownLatch(1), waiting = new CountDownLatch(1);

        Trace(Task task) {
            super(task, (ManualStartAction) task.getActions().get(0));
            setDebug(true);
            LogSaver.getInstance().clearLog(task.getId());
        }

        @Override public void addExecuteProgress(Action action) {
            super.addExecuteProgress(action);
            order.add(action.getId());
            entered.countDown();
        }

        @Override public void sleep(long ms) {
            if (ms == STOP_WAIT) waiting.countDown();
            super.sleep(ms);
        }
    }

    // 读取真实日志树，逐条检查节点已经结束。不能用推算的动作数代替实际日志数。
    private int count(LogSave save, String key, List<String> actions) {
        var item = save.getLog(key);
        assertNotNull(key, item);
        assertEquals(key, item.getUid());
        assertFalse(save.isRunning(key));
        if (item.getLogObject() instanceof ActionLog action) actions.add(action.getActionId());
        int n = 1;
        for (String child : item.childrenFrom(0)) n += count(save, child, actions);
        return n;
    }

    private void verify(Task task, Trace run, List<String> expected, boolean stopped) {
        assertTrue(run.isFinished());
        assertEquals(stopped, run.isStopped());
        assertEquals(expected, run.order);
        assertEquals(expected.size(), run.getProgress());
        LogSave save = saver.getLogSave(task.getId());
        assertTrue(save.livePath().isEmpty());
        long[] stats = save.detailStats();
        assertEquals(0, stats[0]);
        assertEquals(0, stats[6]);
        assertEquals(0, stats[7]);
        List<String> actions = new ArrayList<>();
        int total = 0;
        for (int i = 1; i <= save.getLogCount(); i++) total += count(save, String.valueOf(i), actions);
        for (String id : expected) assertTrue("日志缺少动作 " + id, actions.remove(id));
        logs += total;
    }

    // 数据工作线程与识别并行，输出按实例核对，模板必须始终保持初值。
    private Future<?> launch(boolean interrupt) {
        int ms = interrupt ? STOP_WAIT : 0;
        wait.getDelay().setValue(new PinValueArea(ms, ms));
        active = new Trace(data);
        return pool.submit(active);
    }

    private void verifyData(boolean interrupted) {
        verify(data, active, interrupted ? dataOrder.subList(0, dataOrder.size() - 1) : dataOrder, interrupted);
        Task copy = active.getTask();
        assertEquals(COUNT, ((PinInteger) copy.getVariable(number.getId()).getSaveValue()).intValue());
        PinList values = (PinList) copy.getVariable(list.getId()).getSaveValue();
        PinMap entries = (PinMap) copy.getVariable(map.getId()).getSaveValue();
        assertEquals(COUNT, values.size());
        assertEquals(COUNT, entries.size());
        for (int i = 1; i <= COUNT; i++) {
            assertEquals(i, ((PinInteger) values.get(i - 1)).intValue());
            assertEquals(i, ((PinInteger) entries.get(new PinInteger(i))).intValue());
        }
        assertEquals(0, ((PinList) list.getSaveValue()).size());
        assertEquals(0, ((PinMap) map.getSaveValue()).size());
    }

    // OCR 只处理固定测试区。失败抛出，空白页也必须实际完成一次识别。
    private String text(Bitmap frame) throws Exception {
        Rect rect = BusinessScreen.ocrArea();
        Bitmap crop = Bitmap.createBitmap(frame, rect.left, rect.top, rect.width(), rect.height());
        try {
            if (model == null) return mlkit.read(crop);
            StringBuilder result = new StringBuilder();
            synchronized (model) {
                for (ModelResult row : model.execute(MainApplication.getInstance(), crop, 0.5f))
                    result.append(row.getText());
            }
            return result.toString();
        } finally {
            if (crop != frame) crop.recycle();
        }
    }

    // 找图、找色、OCR 分开验证。只有三项都符合冻结预期时才允许分支结果驱动自有页。
    private Trace page(boolean expected, JSONObject counts) throws Exception {
        int page = screen.sequence();
        assertEquals(expected, screen.hit());
        boolean hit;
        Bitmap frame = screen.capture();
        try {
            assertEquals(BusinessScreen.WIDTH, frame.getWidth());
            assertEquals(BusinessScreen.HEIGHT, frame.getHeight());
            Rect image = DisplayUtil.matchTemplate(frame, template, BusinessScreen.imageArea(), 90);
            List<Rect> colors = DisplayUtil.matchColor(frame, BusinessScreen.COLOR, BusinessScreen.colorArea(), 95);
            String recognized = text(frame).replaceAll("\\s+", "");
            assertEquals(expected ? BusinessScreen.target() : null, image);
            boolean color = colors != null && !colors.isEmpty();
            assertEquals(expected, color);
            if (color) {
                assertEquals(1, colors.size());
                assertTrue(colors.get(0).contains(360, 700));
            }
            String label = BusinessScreen.TEXT.replaceAll("\\s+", "");
            assertEquals(expected ? label : "", recognized);
            increment(counts, image == null ? "imageMisses" : "imageHits");
            increment(counts, color ? "colorHits" : "colorMisses");
            increment(counts, recognized.isEmpty() ? "ocrMisses" : "ocrHits");
            hit = image != null && color && label.equals(recognized);
        } finally {
            frame.recycle();
        }
        condition.getPins().get(2).setValue(new PinBoolean(hit));
        Trace run = new Trace(vision);
        run.run();
        verify(vision, run, List.of(condition.getId(), (expected ? yes : no).getId()), false);
        assertTrue(running && !closed);
        assertEquals(page, screen.sequence());
        boolean click = run.order.get(1).equals(yes.getId());
        screen.advance(click);
        assertEquals(page + 1, screen.sequence());
        assertEquals(!expected, screen.hit());
        increment(counts, click ? "clicks" : "swipes");
        increment(counts, "pageChecks");
        return run;
    }

    // 计数只在相应检查完成后累计。
    private static void increment(JSONObject counts, String key) throws Exception {
        counts.put(key, counts.optInt(key) + 1);
    }

    // 每轮完整执行命中页与未命中页，工作线程必须进入真实循环并通过结果校验。
    public JSONObject cycle(int sequence) throws Exception {
        assertTrue(running && !closed);
        long begin = System.nanoTime(), before = logs;
        Future<?> future = launch(false);
        assertTrue("数据线程未进入循环", active.entered.await(10, TimeUnit.SECONDS));
        JSONObject counts = new JSONObject();
        Trace hit = page(true, counts);
        Trace miss = page(false, counts);
        future.get(20, TimeUnit.SECONDS);
        verifyData(false);
        increment(counts, "dataChecks");
        assertEquals(hit.getExecutionPath(), miss.getExecutionPath());
        assertEquals(hit.getExecutionFallback(), miss.getExecutionFallback());
        cycles++;
        JSONObject result = snapshot();
        for (var keys = counts.keys(); keys.hasNext(); ) {
            String key = keys.next();
            result.put(key, counts.getInt(key));
        }
        return result.put("sequence", sequence).put("elapsedNs", System.nanoTime() - begin)
                .put("logs", logs - before).put("simulated", 0)
                .put("visionPath", hit.getExecutionPath()).put("dataPath", active.getExecutionPath())
                .put("visionFallback", hit.getExecutionFallback() == null ? "" : hit.getExecutionFallback())
                .put("dataFallback", active.getExecutionFallback() == null ? "" : active.getExecutionFallback())
                .put("dataSteps", active.getProgress()).put("visionSteps", hit.getProgress() + miss.getProgress());
    }

    // 在同一数据图的等待节点执行真实停止。禁止尾动作、迟到输入和追加日志。
    public JSONObject stop() throws Exception {
        assertTrue(running && !closed);
        int page = screen.sequence();
        Future<?> future = launch(true);
        assertTrue("数据任务没有进入延时", active.waiting.await(15, TimeUnit.SECONDS));
        running = false;
        active.stop();
        future.get(5, TimeUnit.SECONDS);
        verifyData(true);
        int count = saver.getLogSave(data.getId()).getLogCount();
        int progress = active.getProgress();
        SystemClock.sleep(200);
        assertEquals(progress, active.getProgress());
        assertEquals(page, screen.sequence());
        assertEquals(count, saver.getLogSave(data.getId()).getLogCount());
        assertTrue(active.isStopped() && active.isFinished());
        stopVerified = true;
        restartVerified = false;
        stops++;
        return snapshot().put("stoppedSteps", progress);
    }

    // 重新执行原图，检查初始集合未污染和尾动作确实恢复。
    public JSONObject restart() throws Exception {
        assertTrue(!running && !closed && stopVerified && stops == restarts + 1);
        int page = screen.sequence();
        Trace previous = active;
        launch(false).get(20, TimeUnit.SECONDS);
        verifyData(false);
        assertNotEquals(previous.getRunId(), active.getRunId());
        assertTrue(previous.isStopped() && previous.isFinished());
        assertEquals(page, screen.sequence());
        assertTrue(screen.hit());
        running = true;
        restartVerified = true;
        restarts++;
        return snapshot().put("restartedSteps", active.getProgress());
    }

    // 写入器的错误和丢失计数按根任务累计，清空上一轮的日志内容不重置它们。
    public JSONObject snapshot() throws Exception {
        long[] v = saver.getLogSave(vision.getId()).detailStats();
        long[] d = saver.getLogSave(data.getId()).detailStats();
        return new JSONObject().put("running", running).put("cycles", cycles).put("logs", logs)
                .put("pending", v[0] + d[0]).put("lost", v[7] + d[7]).put("errors", v[6] + d[6])
                .put("stops", stops).put("restarts", restarts).put("stopVerified", stopVerified)
                .put("restartVerified", restartVerified).put("ocrBackend", model == null ? "mlkit" : "litert");
    }

    @Override public void close() throws Exception {
        if (closed) return;
        closed = true;
        running = false;
        try {
            if (active != null && !active.isFinished()) active.stop();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
            for (Task task : List.of(vision, data)) {
                LogSave save = saver.getLogSave(task.getId());
                save.drain();
                assertTrue(save.livePath().isEmpty());
                saver.clearLog(task.getId());
            }
        } finally {
            template.recycle();
            if (mlkit != null) mlkit.close();
        }
    }
}
