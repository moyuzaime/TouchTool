package top.bogey.touch_tool.runtime.engine;

import org.junit.After;
import org.junit.Test;

import java.util.EnumSet;

import top.bogey.touch_tool.runtime.engine.EngineOptions.Feature;

import static org.junit.Assert.*;

public class EngineOptionsTest {
    @After public void reset() { EngineOptions.configure(false); }

    // 数据、编译和调度缺一不可，禁用后不保留新实例可见的缓存。
    @Test public void requiresAllCoreFeatures() {
        for (Feature disabled : new Feature[]{Feature.RUST_DATA, Feature.RUST_COMPILER, Feature.RUST_VM}) {
            EnumSet<Feature> enabled = EnumSet.allOf(Feature.class);
            enabled.remove(disabled);
            EngineOptions.configure(enabled);
            assertFalse(EngineOptions.enabled());
            assertEquals(0, EngineOptions.cachedBytes());
        }
    }

    // 控制帧计划只参与显式试验，同时要求普通计划缓存、轻量上下文和复杂任务。
    @Test public void frameCacheIsOptIn() {
        EngineOptions.configure(true);
        assertNull(EngineOptions.mode().frameEncoder());
        EngineOptions.configure(true, true, true);
        assertNull(EngineOptions.mode().frameEncoder());
        EngineOptions.configure(EnumSet.allOf(Feature.class));
        assertNotNull(EngineOptions.mode().frameEncoder());
        for (var feature : new Feature[]{Feature.RUST_CONTEXT, Feature.RUST_PLAN_CACHE,
                Feature.RUST_COMPLEX_TASK, Feature.RUST_FRAME_PLAN_CACHE}) {
            var options = EnumSet.allOf(Feature.class);
            options.remove(feature);
            EngineOptions.configure(options);
            assertNull(EngineOptions.mode().frameEncoder());
        }
    }

    // 逐动作树复制不可通过常规开关开启，关闭任一依赖后回到原始副本。
    @Test public void fixedFrameCopyRequiresSeparateOptIn() {
        EngineOptions.configure(true);
        assertFalse(EngineOptions.mode().fixedFrameCopy());
        var all = EnumSet.allOf(Feature.class);
        EngineOptions.configure(all);
        assertFalse(EngineOptions.mode().fixedFrameCopy());
        EngineOptions.configure(all, true);
        assertTrue(EngineOptions.mode().fixedFrameCopy());
        for (var feature : new Feature[]{Feature.RUST_CONTEXT, Feature.RUST_PLAN_CACHE,
                Feature.RUST_COMPLEX_TASK, Feature.RUST_FRAME_PLAN_CACHE}) {
            var options = all.clone();
            options.remove(feature);
            EngineOptions.configure(options, true);
            assertFalse(EngineOptions.mode().fixedFrameCopy());
        }
    }

    // 只读槽位试验依赖帧缓存，并与原始逐卡树复制试验独立。
    @Test public void layoutRequiresDedicatedSwitch() {
        var all = EnumSet.allOf(Feature.class);
        EngineOptions.configureFrameLayout(all);
        assertTrue(EngineOptions.mode().fixedLayout());
        assertFalse(EngineOptions.mode().fixedFrameCopy());
        EngineOptions.configure(all, true);
        assertFalse(EngineOptions.mode().fixedLayout());
        EngineOptions.configure(all);
        assertFalse(EngineOptions.mode().fixedLayout());
        all.remove(Feature.RUST_FRAME_PLAN_CACHE);
        EngineOptions.configureFrameLayout(all);
        assertFalse(EngineOptions.mode().fixedLayout());
    }

    // 参数变动和后一次配置都不应覆盖已选定的能力。
    @Test public void independentAndFrozenModes() {
        EnumSet<Feature> enabled = EnumSet.allOf(Feature.class);
        enabled.remove(Feature.RUST_COMPUTE);
        EngineOptions.configure(enabled);
        EngineOptions.Mode old = EngineOptions.mode();
        assertFalse(old.compute());
        assertTrue(old.complex());
        enabled.add(Feature.RUST_COMPUTE);
        enabled.remove(Feature.RUST_COMPLEX_TASK);
        EngineOptions.configure(enabled);
        assertTrue(EngineOptions.mode().compute());
        assertFalse(EngineOptions.mode().complex());
        assertFalse(old.compute());
        assertTrue(old.complex());
        EngineOptions.configure(true, true, false);
        assertTrue(EngineOptions.enabled());
        assertFalse(EngineOptions.mode().isolated());
        assertFalse(EngineOptions.mode().compute());
        assertFalse(EngineOptions.mode().complex());
    }
}
