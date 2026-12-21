package top.bogey.touch_tool.service;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.concurrent.CompletableFuture;

public class LauncherWindowCheckTest {
    // 普通应用已切入时，旧桌面结果不能覆盖前台应用。
    @Test public void applicationSupersedesLauncher() {
        LauncherWindowCheck check = new LauncherWindowCheck();
        assertTrue(check.request("home", "HomeActivity"));
        var old = check.begin();
        check.invalidate();
        assertFalse(check.finish(old));
        assertFalse(check.hasPending());
    }

    // 窗口变化风暴合并为一次补查，明确的桌面事件保留类名。
    @Test public void busyQueriesKeepOnlyLatestLauncher() {
        LauncherWindowCheck check = new LauncherWindowCheck();
        assertTrue(check.request(null, null));
        var first = check.begin();
        for (int i = 0; i < 100; i++) assertFalse(check.request(null, null));
        assertFalse(check.request("home", "Second"));
        assertFalse(check.request(null, null));
        assertNull(check.begin());
        assertFalse(check.finish(first));
        var next = check.begin();
        assertEquals("Second", next.activity());
        assertTrue(check.finish(next));
        assertFalse(check.hasPending());
    }

    // 解绑时丢弃排队的窗口事件，新连接还能继续检查。
    @Test public void unbindCancelsQueuedWork() {
        LauncherWindowCheck check = new LauncherWindowCheck();
        check.request(null, null);
        check.invalidate();
        assertNull(check.begin());
        assertTrue(check.request(null, null));
        assertTrue(check.finish(check.begin()));
    }

    // 十秒等待内恢复后再次断开，必须使用新连接的授权快照。
    @Test public void reconnectThenDisconnectNeedsFreshCheck() {
        CompletableFuture<Void> pending = new CompletableFuture<>();
        assertTrue(A11yServiceController.canShareCheck(pending, 7, 7));
        assertFalse(A11yServiceController.canShareCheck(pending, 7, 8));
        pending.complete(null);
        assertFalse(A11yServiceController.canShareCheck(pending, 7, 7));
    }
}
