package top.bogey.touch_tool.utils;

import static org.junit.Assert.*;

import android.graphics.Rect;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.vision.VisionEngine;

// 接口契约与实际 JNI 一起验证。
@RunWith(AndroidJUnit4.class)
public class VisionEngineDeviceTest {
    @BeforeClass public static void load() {
        System.loadLibrary("native");
    }

    // 区域取交集、坐标仅偏移一次，外部修改参数不会改变已创建的搜索。
    @Test public void clippedRegion() {
        try (var scene = VisionBaselineDeviceTest.scene(192, 128, 32, false, false)) {
            Rect area = new Rect(50, 33, 800, 130);
            var options = VisionEngine.Options.reference(95, 1, area);
            area.setEmpty();
            assertEquals(50, options.area().left);
            var result = VisionEngine.search(scene.screen(), scene.target(), options, null);
            assertEquals(scene.truth().get(0), result.first().area);
            assertEquals("", result.reason());
            assertFalse(scene.screen().isRecycled());
            assertFalse(scene.target().isRecycled());
        }
    }

    // 在第二个比例开始时取消，即使第一项已命中也不能返回部分结果。
    @Test public void cancelBetweenScales() {
        try (var scene = VisionBaselineDeviceTest.scene(192, 128, 32, false, false)) {
            var options = new VisionEngine.Options(90, 1, new double[]{1, 0.8, 1.2}, 0, 0, 0, false, 0, 1, null);
            AtomicInteger polls = new AtomicInteger();
            var result = VisionEngine.search(new VisionEngine.Request(scene.screen(), scene.target(), options,
                    null, () -> polls.incrementAndGet() >= 3));
            assertEquals(4, polls.get());
            assertTrue(result.hits().isEmpty());
            assertEquals(MainApplication.getInstance().getString(R.string.cancel), result.reason());
            assertNotNull(VisionEngine.search(scene.screen(), scene.target(), options, null).first());
        }
    }

    // 参数越界统一限幅，缺图和无交集分别回报。
    @Test public void errorReasons() {
        try (var scene = VisionBaselineDeviceTest.scene(192, 128, 32, false, false)) {
            var app = MainApplication.getInstance();
            var options = VisionEngine.Options.reference(110, -1, new Rect(200, 0, 290, 50));
            assertEquals(100, options.similarity());
            assertEquals(1, options.limit());
            assertEquals(app.getString(R.string.vision_invalid_area),
                    VisionEngine.search(scene.screen(), scene.target(), options, null).reason());
            assertEquals(app.getString(R.string.vision_missing),
                    VisionEngine.search(null, scene.target(), options, null).reason());
        }
    }
}
