package top.bogey.touch_tool.ui.blueprint.pin;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

// 槽位几何：基准坐标 × 缩放 + 卡片位置，横竖两向与输出针脚的外侧偏移
public class PinSlotGeometryTest {

    @Test
    public void verticalPinSitsOnTopOrBottomEdge() {
        // 上下出线的针脚：槽在盒子水平中心，输入贴上边缘、输出贴下边缘
        assertEquals(50f, PinSlotGeometry.slotBaseX(20f, 60f, false, true), 0.0001f);
        assertEquals(50f, PinSlotGeometry.slotBaseX(20f, 60f, true, true), 0.0001f);
        assertEquals(30f, PinSlotGeometry.slotBaseY(30f, 40f, false, true), 0.0001f);
        assertEquals(70f, PinSlotGeometry.slotBaseY(30f, 40f, true, true), 0.0001f);
    }

    @Test
    public void horizontalPinSitsOnLeftOrRightEdge() {
        // 左右出线的针脚：槽在盒子竖直中心，输入贴左边缘、输出贴右边缘
        assertEquals(10f, PinSlotGeometry.slotBaseX(10f, 50f, false, false), 0.0001f);
        assertEquals(60f, PinSlotGeometry.slotBaseX(10f, 50f, true, false), 0.0001f);
        assertEquals(45f, PinSlotGeometry.slotBaseY(20f, 50f, false, false), 0.0001f);
        assertEquals(45f, PinSlotGeometry.slotBaseY(20f, 50f, true, false), 0.0001f);
    }

    @Test
    public void layoutPosAppliesScaleThenCardOffset() {
        // 缓存版算式：基准坐标乘缩放，再加卡片在画布上的位置
        assertEquals(75f, PinSlotGeometry.layoutPos(50f, 1f, 25f), 0.0001f);
        assertEquals(125f, PinSlotGeometry.layoutPos(50f, 2f, 25f), 0.0001f);
        assertEquals(35f, PinSlotGeometry.layoutPos(50f, 0.2f, 25f), 0.0001f);
        // 画布拖到内容左上方时为负偏移，同样成立
        assertEquals(-25f, PinSlotGeometry.layoutPos(50f, 1f, -75f), 0.0001f);
    }

    @Test
    public void cachedPathMatchesTheDirectChainMath() {
        // 旧路径：先沿父链拿到相对卡片的位置，整体乘缩放后再加上半个盒子的缩放尺寸；
        // 新路径：先算未缩放的基准坐标，再乘缩放加卡片位置。两条路径必须逐点一致，
        // 否则换成缓存后连线端点会漂。
        float relX = 17f, relY = -8f, width = 43f, height = 29f, scale = 0.7f, cardX = 132f, cardY = -46f;
        for (boolean out : new boolean[]{false, true}) {
            for (boolean vertical : new boolean[]{false, true}) {
                float directX = relX * scale + (vertical ? width * scale / 2f : (out ? width * scale : 0f)) + cardX;
                float cachedX = PinSlotGeometry.layoutPos(
                        PinSlotGeometry.slotBaseX(relX, width, out, vertical), scale, cardX);
                assertEquals(directX, cachedX, 0.01f);

                float directY = relY * scale + (vertical ? (out ? height * scale : 0f) : height * scale / 2f) + cardY;
                float cachedY = PinSlotGeometry.layoutPos(
                        PinSlotGeometry.slotBaseY(relY, height, out, vertical), scale, cardY);
                assertEquals(directY, cachedY, 0.01f);
            }
        }
    }
}
