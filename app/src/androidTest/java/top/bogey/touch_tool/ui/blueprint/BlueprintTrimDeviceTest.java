package top.bogey.touch_tool.ui.blueprint;

import android.graphics.Bitmap;
import android.graphics.RectF;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.Map;

import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;

import static org.junit.Assert.*;
import static top.bogey.touch_tool.ui.blueprint.CanvasDeviceTest.*;

/** 只在专用隔离测试包查看缓存规模，生产路径不增加探针和反射逻辑。 */
public final class BlueprintTrimDeviceTest {
    private static Object read(Object owner, String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }

    private static int count(Object owner, String name) throws Exception {
        return ((Map<?, ?>) read(owner, name)).size();
    }

    // 以最后一次绘制的内容视口核对分区位置。只读遍历，不改变位图 LRU。
    private static JSONObject inspect(CardLayoutView layout, String phase) throws Exception {
        Object overview = read(layout, "overview");
        RectF viewport = (RectF) read(overview, "viewport");
        Map<?, ?> bitmaps = (Map<?, ?>) read(overview, "bitmaps");
        int bytes = 0, offscreen = 0;
        for (var entry : bitmaps.entrySet()) {
            int size = ((Bitmap) entry.getValue()).getAllocationByteCount();
            bytes += size;
            if (!RectF.intersects(viewport, (RectF) read(entry.getKey(), "area"))) offscreen += size;
        }
        int pool = count(layout, "cardPool");
        int jobs = (int) read(overview, "rasterJobs");
        assertTrue(pool <= 12);
        assertTrue(jobs >= 0 && jobs <= 2);
        assertTrue(bytes >= 0 && bytes <= 32 * 1024 * 1024);
        assertEquals((int) read(overview, "bitmapBytes"), bytes);
        return new JSONObject().put("phase", phase).put("scale", layout.getScaleValue())
                .put("children", layout.getChildCount()).put("pool", pool).put("scenes", count(layout, "sceneCache"))
                .put("tiles", bitmaps.size()).put("jobs", jobs).put("bitmapBytes", bytes)
                .put("offscreenBytes", offscreen).put("bound", layout.getTask() != null);
    }

    private static void sample(JSONArray samples, CardLayoutView layout, String name) throws Exception {
        JSONObject result = ui(() -> inspect(layout, name));
        samples.put(result.put("resources", Bench.resources()));
    }

    // 真实窗口拟合、移出视口、回收后再定位，不请求 GC。卸载后额外等待后台分区作废。
    @Test public void offscreen() throws Exception {
        Bench.require("blueprintTrim");
        Bench.foreground(false);
        Bench.environment();
        Task task = Bench.chain(1000, false);
        var focus = task.getActions().get(2);
        JSONArray samples = new JSONArray();
        CardLayoutView layout = mount(task);
        try {
            await(() -> layout.isLoaded() && layout.getWidth() > 0 && layout.getChildCount() > 0);
            sample(samples, layout, "edit");
            ui(() -> { layout.fitBlueprint(); return null; });
            await(() -> layout.getScaleValue() < .2f && count(read(layout, "overview"), "bitmaps") > 0);
            SystemClock.sleep(600);
            sample(samples, layout, "fit");
            ui(() -> { layout.panBy(-layout.getWidth() * .85f, 0); return null; });
            SystemClock.sleep(800);
            await(() -> inspect(layout, "pan").getInt("offscreenBytes") > 0);
            sample(samples, layout, "pan");
            JSONObject trimmed = ui(() -> {
                var before = inspect(layout, "before");
                int visible = before.getInt("bitmapBytes") - before.getInt("offscreenBytes");
                layout.releaseOffscreenCards();
                var result = inspect(layout, "trim");
                assertEquals(visible, result.getInt("bitmapBytes"));
                assertEquals(0, result.getInt("offscreenBytes"));
                return result.put("visibleBefore", visible).put("removed", before.getInt("offscreenBytes"));
            });
            assertEquals(0, trimmed.getInt("pool"));
            assertEquals(0, trimmed.getInt("scenes"));
            samples.put(trimmed.put("resources", Bench.resources()));
            SystemClock.sleep(500);
            sample(samples, layout, "idle");
            assertEquals(0, trimmedBytes(samples));
            // 将已回收分区移回视口，必须能按原比例重录并重新生成位图。
            int remaining = trimmed.getInt("tiles");
            ui(() -> { layout.panBy(layout.getWidth() * .85f, 0); return null; });
            await(() -> count(read(layout, "overview"), "bitmaps") > remaining);
            SystemClock.sleep(500);
            sample(samples, layout, "return");
            ui(() -> { layout.focusCardWhenReady(focus.getId()); return null; });
            await(() -> layout.getScaleValue() >= .2f && find(layout, focus) != null);
            sample(samples, layout, "focus");
        } finally {
            unmount(layout);
        }
        await(() -> (int) read(read(layout, "overview"), "rasterJobs") == 0);
        sample(samples, layout, "detached");
        var detached = samples.getJSONObject(samples.length() - 1);
        assertFalse(detached.getBoolean("bound"));
        for (String key : new String[]{"children", "pool", "scenes", "tiles", "jobs", "bitmapBytes"})
            assertEquals(key, 0, detached.getInt(key));
        Bench.emit(new JSONObject().put("kind", "r16Trim").put("samples", samples)
                .put("retainedAfterTrim", trimmedBytes(samples)));
    }

    private static int trimmedBytes(JSONArray samples) throws Exception {
        int maximum = 0;
        for (int i = 0; i < samples.length(); i++) {
            JSONObject sample = samples.getJSONObject(i);
            String name = sample.getString("phase");
            if (name.equals("trim") || name.equals("idle")) maximum = Math.max(maximum, sample.getInt("offscreenBytes"));
        }
        return maximum;
    }
}
