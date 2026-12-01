package top.bogey.touch_tool.utils.tree;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinNodeFilterList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;

// 条件列表解析（G7）：fromType/parseRectParams/fromList 的合法与非法输入
// 注意：fromType("area", 合法参数) 会 new android.graphics.Rect，JVM 单测不覆盖，只测解析与非法分支
public class NodeFiltersFromTypeTest {
    @Test
    public void invalidOrEmptyTypeIsNull() {
        assertNull(NodeFilters.fromType(null, "abc"));
        assertNull(NodeFilters.fromType("", "abc"));
        assertNull(NodeFilters.fromType("not_exist", "abc"));
    }

    @Test
    public void emptyPatternIsNull() {
        assertNull(NodeFilters.fromType("text", null));
        assertNull(NodeFilters.fromType("text", ""));
        assertNull(NodeFilters.fromType("desc", ""));
        assertNull(NodeFilters.fromType("id", ""));
        assertNull(NodeFilters.fromType("class", ""));
    }

    @Test
    public void validRegexIsNotNull() {
        assertNotNull(NodeFilters.fromType("text", "abc"));
        assertNotNull(NodeFilters.fromType("desc", "a.c"));
        assertNotNull(NodeFilters.fromType("id", ".*button.*"));
        assertNotNull(NodeFilters.fromType("class", "Button$"));
        // 正则写错时退化为包含匹配，仍返回过滤器
        assertNotNull(NodeFilters.fromType("text", "("));
    }

    @Test
    public void flagTypesIgnoreParam() {
        assertNotNull(NodeFilters.fromType("clickable", null));
        assertNotNull(NodeFilters.fromType("long_clickable", "任意参数"));
        assertNotNull(NodeFilters.fromType("editable", ""));
        assertNotNull(NodeFilters.fromType("enabled", "x"));
        assertNotNull(NodeFilters.fromType("visible", "x"));
        assertNotNull(NodeFilters.fromType("focused", "x"));
        assertNotNull(NodeFilters.fromType("selected", "x"));
        assertNotNull(NodeFilters.fromType("checkable", "x"));
        assertNotNull(NodeFilters.fromType("checked", "x"));
    }

    @Test
    public void parseRectParamsValid() {
        assertArrayEquals(new int[]{1, 2, 3, 4}, NodeFilters.parseRectParams("1,2,3,4"));
        assertArrayEquals(new int[]{0, 0, 100, 200}, NodeFilters.parseRectParams(" 0 ,0, 100,200 "));
    }

    @Test
    public void parseRectParamsInvalid() {
        assertNull(NodeFilters.parseRectParams(null));
        assertNull(NodeFilters.parseRectParams(""));
        assertNull(NodeFilters.parseRectParams("a,b,c"));
        assertNull(NodeFilters.parseRectParams("1,2"));
        assertNull(NodeFilters.parseRectParams("1,2,3,4,5"));
        assertNull(NodeFilters.parseRectParams("-1,2,3,4"));
        assertNull(NodeFilters.parseRectParams("1,-2,3,4"));
        assertNull(NodeFilters.parseRectParams("99999999999,2,3,4"));
        // 全角逗号按非法处理
        assertNull(NodeFilters.parseRectParams("1，2，3，4"));
        assertNull(NodeFilters.parseRectParams("1,2,3,"));
        assertNull(NodeFilters.parseRectParams(",2,3,4"));
    }

    @Test
    public void areaInvalidParamIsNull() {
        assertNull(NodeFilters.fromType("area", null));
        assertNull(NodeFilters.fromType("area", "a,b,c"));
        assertNull(NodeFilters.fromType("area", "1,2"));
        assertNull(NodeFilters.fromType("area", "-1,2,3,4"));
    }

    @Test
    public void fromListEmptyOrAllInvalidIsNull() {
        assertNull(NodeFilters.fromList(null));
        assertNull(NodeFilters.fromList(new PinNodeFilterList()));

        PinNodeFilterList invalid = new PinNodeFilterList();
        PinMap badMap = new PinMap(new PinString(), new PinString());
        badMap.put(new PinString("not_exist"), new PinString("abc"));
        invalid.add(badMap);
        assertNull(NodeFilters.fromList(invalid));
    }

    @Test
    public void fromListValidConditionIsNotNull() {
        PinNodeFilterList list = new PinNodeFilterList();
        PinMap map = new PinMap(new PinString(), new PinString());
        map.put(new PinString("text"), new PinString("abc"));
        list.add(map);
        assertNotNull(NodeFilters.fromList(list));
    }
}
