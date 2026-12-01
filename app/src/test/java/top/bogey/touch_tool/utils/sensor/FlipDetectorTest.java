package top.bogey.touch_tool.utils.sensor;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

// 翻转判定：三种翻转方向、过渡带回差与冷却去抖
public class FlipDetectorTest {
    private final static float UP = 9.8f;
    private final static float DOWN = -9.8f;
    private final static float OTHER = 0f;

    // 首次采样只定朝向，不触发：服务刚起来时手机已经扣着，不算一次「扣下」
    @Test
    public void firstSampleOnlySetsOrientation() {
        assertEquals(0, new FlipDetector(0).update(DOWN, 0));
        assertEquals(0, new FlipDetector(0).update(UP, 0));
        assertEquals(0, new FlipDetector(0).update(OTHER, 0));

        // 后续朝向迁移照常触发，首条事件不被冷却挡住
        FlipDetector detector = new FlipDetector(1500);
        assertEquals(0, detector.update(UP, 0));
        assertEquals(FlipDetector.UP_TO_DOWN | FlipDetector.ANY_TO_DOWN, detector.update(DOWN, 100));
    }

    // 朝上 → 过渡带 → 朝下：同时命中「朝上→朝下」与「任意方向→朝下」
    @Test
    public void upToDownHitsUpToDownAndAnyToDown() {
        FlipDetector detector = new FlipDetector(1500);
        detector.update(UP, 0);
        assertEquals(0, detector.update(OTHER, 100));
        assertEquals(FlipDetector.UP_TO_DOWN | FlipDetector.ANY_TO_DOWN, detector.update(DOWN, 200));
    }

    // 朝下 → 朝上：只命中「朝下→朝上」，不命中朝下方向
    @Test
    public void downToUpHitsDownToUpOnly() {
        FlipDetector detector = new FlipDetector(1500);
        detector.update(DOWN, 0);
        assertEquals(0, detector.update(OTHER, 100));
        assertEquals(FlipDetector.DOWN_TO_UP, detector.update(UP, 200));

        // 再扣回去时上次明确朝向已是朝上，按「朝上→朝下」算
        assertEquals(FlipDetector.UP_TO_DOWN | FlipDetector.ANY_TO_DOWN, detector.update(DOWN, 2000));
    }

    // 从未明确过朝上（如一开始就竖着拿）直接扣下，只算「任意方向→朝下」
    @Test
    public void otherToDownHitsAnyToDownOnly() {
        FlipDetector detector = new FlipDetector(1500);
        detector.update(OTHER, 0);
        assertEquals(FlipDetector.ANY_TO_DOWN, detector.update(DOWN, 100));
    }

    // 朝下 → 竖起来 → 再朝下：上次明确朝向仍是朝下，不算「朝上→朝下」
    @Test
    public void downToOtherToDownHitsAnyToDownOnly() {
        FlipDetector detector = new FlipDetector(1500);
        detector.update(DOWN, 0);
        assertEquals(0, detector.update(OTHER, 100));
        assertEquals(FlipDetector.ANY_TO_DOWN, detector.update(DOWN, 2000));
    }

    // 一直朝下不重复触发
    @Test
    public void stayingDownDoesNotRepeat() {
        FlipDetector detector = new FlipDetector(1500);
        detector.update(UP, 0);
        assertEquals(FlipDetector.UP_TO_DOWN | FlipDetector.ANY_TO_DOWN, detector.update(DOWN, 100));
        assertEquals(0, detector.update(DOWN, 2000));
        assertEquals(0, detector.update(DOWN, 5000));
    }

    // 回差带内的抖动不改变朝向，也不触发
    @Test
    public void jitterInsideBandDoesNotTrigger() {
        FlipDetector detector = new FlipDetector(1500);
        detector.update(UP, 0);
        assertEquals(0, detector.update(2f, 100));
        assertEquals(0, detector.update(-2.9f, 200));
        assertEquals(0, detector.update(2.9f, 300));
        assertEquals(FlipDetector.UP_TO_DOWN | FlipDetector.ANY_TO_DOWN, detector.update(DOWN, 400));
    }

    // 冷却窗口内的朝上/朝下都丢弃，冷却结束后按最后朝向判定
    @Test
    public void cooldownSuppressesRapidFlips() {
        FlipDetector detector = new FlipDetector(1500);
        detector.update(UP, 0);
        assertEquals(FlipDetector.UP_TO_DOWN | FlipDetector.ANY_TO_DOWN, detector.update(DOWN, 100));
        assertEquals(0, detector.update(UP, 500));
        assertEquals(0, detector.update(DOWN, 900));
        assertEquals(FlipDetector.DOWN_TO_UP, detector.update(UP, 2000));
    }
}
