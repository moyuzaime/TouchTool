package top.bogey.touch_tool.utils.sensor;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

// 翻转判定：三种方向、朝下要求接近平放（≤20°）、稳定窗口、过渡带与冷却去抖
public class FlipDetectorTest {
    private final static float UP = 9.8f;
    private final static float DOWN = -9.8f;
    // 20° 以内（约 18.6°）算扣下；23°/30° 都太斜，不能算
    private final static float TILT_18 = -9.3f;
    private final static float TILT_23 = -9.0f;
    private final static float TILT_30 = -8.5f;
    // 过渡带：手持竖直、走动、屏幕朝下但没扣下都落在这里
    private final static float MID = -3f;

    // 先稳定在一个朝向：首次采样只定朝向，再喂一次同值确认（返回 0）
    private static FlipDetector settled(float z) {
        FlipDetector detector = new FlipDetector(1500);
        assertEquals(0, detector.update(z, 0));
        assertEquals(0, detector.update(z, 300));
        return detector;
    }

    // 首次采样只定朝向，不触发：服务刚起来时手机已经扣着，不算一次「扣下」
    @Test
    public void firstSampleOnlySetsOrientation() {
        assertEquals(0, new FlipDetector(0).update(DOWN, 0));
        assertEquals(0, new FlipDetector(0).update(UP, 0));
        assertEquals(0, new FlipDetector(0).update(MID, 0));
    }

    // 朝上 → 过渡带 → 朝下：同时命中「朝上→朝下」与「任意方向→朝下」
    @Test
    public void upToDownHitsUpToDownAndAnyToDown() {
        FlipDetector detector = settled(UP);
        assertEquals(0, detector.update(MID, 400));
        assertEquals(0, detector.update(DOWN, 500));
        assertEquals(0, detector.update(DOWN, 700));
        assertEquals(FlipDetector.UP_TO_DOWN | FlipDetector.ANY_TO_DOWN, detector.update(DOWN, 800));
    }

    // 朝下 → 朝上：只命中「朝下→朝上」
    @Test
    public void downToUpHitsDownToUpOnly() {
        FlipDetector detector = settled(DOWN);
        assertEquals(0, detector.update(UP, 400));
        assertEquals(FlipDetector.DOWN_TO_UP, detector.update(UP, 700));
    }

    // 扣下后拿起：屏幕只要不再朝下（z ≥ -2）就算朝上，不需要真的平放朝上
    @Test
    public void downToUpTriggersOnceScreenLeavesDownBand() {
        FlipDetector detector = settled(DOWN);
        assertEquals(0, detector.update(-5f, 400));
        assertEquals(0, detector.update(-1.5f, 500));
        assertEquals(FlipDetector.DOWN_TO_UP, detector.update(-1.5f, 800));
    }

    // 手持竖直/走动（过渡带）永远不算朝下，也不会触发朝上
    @Test
    public void heldUprightOrWalkingStaysInDeadBand() {
        FlipDetector detector = settled(UP);
        for (int i = 0; i < 20; i++) {
            assertEquals(0, detector.update(MID, 400 + i * 50L));
        }
        assertEquals(0, detector.update(UP, 1500));
    }

    // 只是把屏幕朝下倾斜 23°/30°，没有接近平放，不能算扣下
    @Test
    public void tiltedFaceDownDoesNotCountAsDown() {
        FlipDetector detector = settled(UP);
        for (int i = 0; i < 20; i++) {
            assertEquals(0, detector.update(TILT_30, 400 + i * 50L));
            assertEquals(0, detector.update(TILT_23, 600 + i * 50L));
        }
        assertEquals(0, detector.update(UP, 1800));
    }

    // 接近平放（约 18.6°）且稳定 300ms 后才算扣下；之前 23° 的候选要重新计时
    @Test
    public void nearFlatFaceDownTriggersAfterDwell() {
        FlipDetector detector = settled(UP);
        for (int i = 0; i < 8; i++) {
            assertEquals(0, detector.update(TILT_23, 400 + i * 50L));
        }
        assertEquals(0, detector.update(TILT_18, 900));
        assertEquals(0, detector.update(TILT_18, 1150));
        assertEquals(FlipDetector.UP_TO_DOWN | FlipDetector.ANY_TO_DOWN, detector.update(TILT_18, 1200));
    }

    // 从未明确过朝上（如一开始就竖着拿）直接扣下，只算「任意方向→朝下」
    @Test
    public void otherToDownHitsAnyToDownOnly() {
        FlipDetector detector = settled(MID);
        assertEquals(0, detector.update(DOWN, 400));
        assertEquals(FlipDetector.ANY_TO_DOWN, detector.update(DOWN, 700));
    }

    // 任意方向→朝下同样要求接近平放：30° 倾斜不触发，真正扣平后才触发
    @Test
    public void anyToDownAlsoRequiresNearlyFlat() {
        FlipDetector detector = settled(MID);
        for (int i = 0; i < 12; i++) {
            assertEquals(0, detector.update(TILT_30, 400 + i * 50L));
        }
        assertEquals(0, detector.update(DOWN, 1100));
        assertEquals(FlipDetector.ANY_TO_DOWN, detector.update(DOWN, 1400));
    }

    // 朝下 → 竖起来 → 再朝下：上次明确朝向仍是朝下，不算「朝上→朝下」
    @Test
    public void downToOtherToDownHitsAnyToDownOnly() {
        FlipDetector detector = settled(DOWN);
        assertEquals(0, detector.update(MID, 400));
        assertEquals(0, detector.update(MID, 700));
        assertEquals(0, detector.update(DOWN, 800));
        assertEquals(FlipDetector.ANY_TO_DOWN, detector.update(DOWN, 1100));
    }

    // 一直朝下不重复触发
    @Test
    public void stayingDownDoesNotRepeat() {
        FlipDetector detector = settled(UP);
        assertEquals(0, detector.update(DOWN, 400));
        assertEquals(FlipDetector.UP_TO_DOWN | FlipDetector.ANY_TO_DOWN, detector.update(DOWN, 700));
        assertEquals(0, detector.update(DOWN, 2000));
        assertEquals(0, detector.update(DOWN, 5000));
    }

    // 不足稳定窗口的瞬时朝下不触发；围绕新阈值的抖动也攒不满窗口
    @Test
    public void transientOrJitterDoesNotTrigger() {
        FlipDetector detector = settled(UP);
        assertEquals(0, detector.update(DOWN, 400));
        assertEquals(0, detector.update(UP, 500));
        assertEquals(0, detector.update(DOWN, 700));
        assertEquals(0, detector.update(UP, 800));

        for (int i = 0; i < 20; i++) {
            assertEquals(0, detector.update(i % 2 == 0 ? TILT_23 : TILT_18, 1000 + i * 50L));
        }
    }

    // 冷却窗口内的事件丢弃，冷却结束后按最后一次朝向判定
    @Test
    public void cooldownSuppressesRapidFlips() {
        FlipDetector detector = settled(UP);
        assertEquals(0, detector.update(DOWN, 400));
        assertEquals(FlipDetector.UP_TO_DOWN | FlipDetector.ANY_TO_DOWN, detector.update(DOWN, 700));

        assertEquals(0, detector.update(UP, 800));
        assertEquals(0, detector.update(UP, 1100));
        assertEquals(0, detector.update(DOWN, 1200));
        assertEquals(0, detector.update(DOWN, 1600));
        assertEquals(0, detector.update(UP, 1700));
        assertEquals(0, detector.update(UP, 2100));
        assertEquals(0, detector.update(DOWN, 2200));

        assertEquals(FlipDetector.UP_TO_DOWN | FlipDetector.ANY_TO_DOWN, detector.update(DOWN, 2600));
    }
}
