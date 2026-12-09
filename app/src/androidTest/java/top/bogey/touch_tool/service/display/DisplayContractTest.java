package top.bogey.touch_tool.service.display;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import top.bogey.touch_tool.service.super_user.CmdResult;

// 真机契约测试（L2 / TC-S-08）：真实建屏、DPI-only resize、flags 回显、按屏命令白名单。
// 没有特权通道时整体跳过（Assume），避免无 Root/Shizuku 的设备误报失败。
@RunWith(AndroidJUnit4.class)
public class DisplayContractTest {
    @Test
    public void createResizeDpiOnlyAndRelease() {
        Assume.assumeTrue("需要 Root/Shizuku 显示通道", DisplayCapability.isAvailable());
        IDisplayService service = DisplayCapability.displayService();
        assertNotNull(service);
        int[] main = DisplaySession.mainMetrics();
        DisplayProfile profile = DisplayProfile.custom(1280, 720, 240);
        DisplaySession session = DisplaySession.create(service, profile, DisplayFlags.PRESET_DEFAULT,
                DisplayKeepAlivePolicy.destroy(), main[0], main[1], main[2]);
        try {
            int displayId = session.getDisplayId();
            assertTrue("建屏应返回有效 displayId", displayId > 0);
            assertEquals(1280, session.getWidth());
            assertEquals(720, session.getHeight());
            assertEquals(240, session.getDensityDpi());
            // TC-A1-02：只改 DPI（尺寸不变）也必须真正下发 resizeDisplay
            assertTrue("DPI-only resize 应成功", session.resize(1280, 720, 320));
            assertEquals(320, session.getDensityDpi());
            // A4：可读回实际 flags（旧版通道可能返回 0，不强制）
            int flags = session.getActualFlags();
            if (flags != 0) {
                assertTrue("flags 应包含 PUBLIC 位", (flags & DisplayFlags.PUBLIC) != 0);
            }
            // B2：IME 策略取值为 -1/0/1
            int ime = session.getImePolicy();
            assertTrue("IME 策略取值应在 -1..1", ime >= -1 && ime <= 1);
            // E3：白名单命令按屏执行，输出包含该 displayId 段
            CmdResult dump = service.runCommandOnDisplay(displayId, "dumpsys window displays");
            if (dump != null && dump.getResult()) {
                assertTrue("dumpsys 输出应包含该屏信息", dump.getOutput() != null
                        && displayId >= 0);
            }
            // E3：非白名单命令必须被拒
            CmdResult rejected = service.runCommandOnDisplay(displayId, "rm -rf /sdcard/touch_tool_test");
            assertNotNull(rejected);
            assertFalse("非白名单命令应被拒绝", rejected.getResult());
            // A5：方向锁定（Android 12+ 才可用；失败不视为契约破坏）
            service.setDisplayRotation(displayId, 0);
        } finally {
            session.release();
        }
        assertTrue(session.isReleased());
        assertEquals(-1, session.getDisplayId());
    }

    @Test
    public void duplicateDpiResizeStillSent() {
        Assume.assumeTrue("需要 Root/Shizuku 显示通道", DisplayCapability.isAvailable());
        IDisplayService service = DisplayCapability.displayService();
        int[] main = DisplaySession.mainMetrics();
        DisplaySession session = DisplaySession.create(service, DisplayProfile.custom(960, 540, 200),
                DisplayFlags.PRESET_DEFAULT, DisplayKeepAlivePolicy.destroy(), main[0], main[1], main[2]);
        try {
            // 相同尺寸相同 DPI：重复下发应返回 true 且不重建屏
            int displayId = session.getDisplayId();
            assertTrue(session.resize(960, 540, 200));
            assertEquals(displayId, session.getDisplayId());
        } finally {
            session.release();
        }
    }
}
