package top.bogey.touch_tool.service;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

// 自愈控制器的纯逻辑：从启用列表里摘掉自身组件，不能动其它服务
public class A11yServiceControllerTest {
    private static final String SELF = "top.bogey.touch_tool/com.google.android.accessibility.selecttospeak.SelectToSpeakService";
    private static final String OTHER_A = "com.example.a/com.example.a.Service";
    private static final String OTHER_B = "com.example.b/com.example.b.Service";

    @Test
    public void removesSelfAndKeepsOrder() {
        String current = OTHER_A + ":" + SELF + ":" + OTHER_B;

        assertEquals(OTHER_A + ":" + OTHER_B, A11yServiceController.removeComponent(current, SELF));
    }

    @Test
    public void removesSelfFromHead() {
        assertEquals(OTHER_B, A11yServiceController.removeComponent(SELF + ":" + OTHER_B, SELF));
    }

    @Test
    public void emptyWhenOnlySelf() {
        assertEquals("", A11yServiceController.removeComponent(SELF, SELF));
    }

    @Test
    public void emptyInputStaysEmpty() {
        assertEquals("", A11yServiceController.removeComponent(null, SELF));
        assertEquals("", A11yServiceController.removeComponent("", SELF));
    }

    @Test
    public void unrelatedComponentUntouched() {
        String current = OTHER_A + ":" + OTHER_B;
        assertEquals(current, A11yServiceController.removeComponent(current, SELF));
    }

    @Test
    public void duplicateSelfEntriesAllRemoved() {
        String current = SELF + ":" + OTHER_A + ":" + SELF;
        assertEquals(OTHER_A, A11yServiceController.removeComponent(current, SELF));
    }
}
