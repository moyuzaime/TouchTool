package top.bogey.touch_tool.utils.tree;

import android.graphics.Rect;

import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import top.bogey.touch_tool.bean.other.NodeInfo;

// 常用过滤条件：空条件返回 null，交给 and() 自动忽略
public class NodeFilters {
    // 状态标志序号，与 R.array.node_filter_flags 逐位对应
    public final static int FLAG_CLICKABLE = 0;
    public final static int FLAG_LONG_CLICKABLE = 1;
    public final static int FLAG_EDITABLE = 2;
    public final static int FLAG_ENABLED = 3;
    public final static int FLAG_VISIBLE = 4;
    public final static int FLAG_FOCUSED = 5;
    public final static int FLAG_SELECTED = 6;
    public final static int FLAG_CHECKABLE = 7;
    public final static int FLAG_CHECKED = 8;

    private NodeFilters() {
    }

    public static NodeFilter none() {
        return (node, depth) -> true;
    }

    // 文本/描述/ID/类名：按正则 find 匹配；正则写错时退化为包含匹配，不让用户输入直接失效
    public static NodeFilter text(String pattern) {
        return match(pattern, node -> node.text);
    }

    public static NodeFilter desc(String pattern) {
        return match(pattern, node -> node.desc);
    }

    public static NodeFilter id(String pattern) {
        return match(pattern, node -> node.id);
    }

    public static NodeFilter clazz(String pattern) {
        return match(pattern, node -> node.clazz);
    }

    // 区域限制：节点中心点落在区域内
    public static NodeFilter area(Rect area) {
        if (area == null || area.isEmpty()) return null;
        return (node, depth) -> node.area != null && area.contains(node.area.centerX(), node.area.centerY());
    }

    // 状态标志：要求列出的标志全部为真
    public static NodeFilter flags(Set<Integer> flags) {
        if (flags == null || flags.isEmpty()) return null;
        return (node, depth) -> {
            for (Integer flag : flags) {
                if (flag == null) continue;
                boolean matched = switch (flag) {
                    case FLAG_CLICKABLE -> node.clickable;
                    case FLAG_LONG_CLICKABLE -> node.longClickable;
                    case FLAG_EDITABLE -> node.editable;
                    case FLAG_ENABLED -> node.enabled;
                    case FLAG_VISIBLE -> node.visible;
                    case FLAG_FOCUSED -> node.focused;
                    case FLAG_SELECTED -> node.selected;
                    case FLAG_CHECKABLE -> node.checkable;
                    case FLAG_CHECKED -> node.checked;
                    default -> true;
                };
                if (!matched) return false;
            }
            return true;
        };
    }

    // 深度范围：小于 0 表示不限制
    public static NodeFilter depth(int minDepth, int maxDepth) {
        if (minDepth < 0 && maxDepth < 0) return null;
        return (node, depth) -> (minDepth < 0 || depth >= minDepth) && (maxDepth < 0 || depth <= maxDepth);
    }

    // 最少子控件数
    public static NodeFilter minChildCount(int minCount) {
        if (minCount <= 0) return null;
        return (node, depth) -> node.getChildCount() >= minCount;
    }

    // 组合条件：null 忽略，全部为空时放行一切
    public static NodeFilter and(NodeFilter... filters) {
        if (filters == null || filters.length == 0) return none();
        NodeFilter[] valid = new NodeFilter[filters.length];
        int count = 0;
        for (NodeFilter filter : filters) {
            if (filter != null) valid[count++] = filter;
        }
        if (count == 0) return none();
        final int size = count;
        return (node, depth) -> {
            for (int i = 0; i < size; i++) {
                if (!valid[i].accept(node, depth)) return false;
            }
            return true;
        };
    }

    private interface ValueGetter {
        String get(NodeInfo node);
    }

    private static NodeFilter match(String pattern, ValueGetter getter) {
        if (pattern == null || pattern.isEmpty()) return null;
        Pattern regex;
        try {
            regex = Pattern.compile(pattern);
        } catch (PatternSyntaxException e) {
            regex = null;
        }
        Pattern finalRegex = regex;
        return (node, depth) -> {
            String value = getter.get(node);
            if (value == null || value.isEmpty()) return false;
            if (finalRegex != null) return finalRegex.matcher(value).find();
            return value.contains(pattern);
        };
    }
}
