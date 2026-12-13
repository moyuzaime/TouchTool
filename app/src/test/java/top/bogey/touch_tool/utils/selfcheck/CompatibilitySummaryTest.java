package top.bogey.touch_tool.utils.selfcheck;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

import java.util.Arrays;

import top.bogey.touch_tool.utils.selfcheck.CompatibilityCheck.Item;
import top.bogey.touch_tool.utils.selfcheck.CompatibilityCheck.Report;
import top.bogey.touch_tool.utils.selfcheck.CompatibilityCheck.Severity;

public class CompatibilitySummaryTest {
    // 排序只作用于概览，原始检查顺序和等级计数不变。
    @Test
    public void prioritizesProblemsWithoutModifyingReport() {
        Report report = new Report();
        Item a = new Item("android", "版本", Severity.PASS, "Android 17");
        Item b = new Item("notification", "通知", Severity.WARN, "未授予");
        Item c = new Item("display_build", "建屏", Severity.SKIP, "无显示通道");
        Item d = new Item("a11y", "无障碍", Severity.FAIL, "未连接");
        Item e = new Item("overlay", "悬浮窗", Severity.WARN, "未授予");
        report.items.addAll(Arrays.asList(a, b, c, d, e));
        assertEquals(Arrays.asList(d, b, e, c, a), CompatibilitySummary.ordered(report));
        assertEquals(Arrays.asList(a, b, c, d, e), report.items);
        assertEquals(1, report.count(Severity.PASS));
        assertEquals(2, report.count(Severity.WARN));
    }

    // 接口类项目给出中文含义，失败时不能拿常规提醒覆盖具体原因。
    @Test
    public void explainsTechnicalNamesButKeepsFailures() {
        Item warning = new Item("hidden_ime_policy", "setDisplayImePolicy", Severity.WARN, "不存在");
        assertEquals("虚拟屏输入法", CompatibilitySummary.title(warning));
        assertFalse(CompatibilitySummary.detail(warning).contains("setDisplayImePolicy"));
        Item error = new Item("hidden_ime_policy", "setDisplayImePolicy", Severity.FAIL, "异常：检测超时");
        assertEquals(error.detail, CompatibilitySummary.detail(error));
        Item unknown = new Item("battery_whitelist", "电池优化白名单", Severity.WARN, "无法检测");
        assertEquals(unknown.detail, CompatibilitySummary.detail(unknown));
    }
}
