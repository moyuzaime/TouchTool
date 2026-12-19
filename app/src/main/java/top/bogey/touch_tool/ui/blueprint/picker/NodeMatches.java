package top.bogey.touch_tool.ui.blueprint.picker;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

import top.bogey.touch_tool.bean.other.NodeInfo;
import top.bogey.touch_tool.bean.other.SimpleNodeInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinNodePathString;
import top.bogey.touch_tool.utils.AppUtil;

// 每次只读一棵窗口树。正则按层展开，普通身份保留卡片原有的宽松回退。
record NodeMatches(List<NodeInfo> hits, String message, boolean error) {
    // 以窗口和无障碍节点标识跟踪选择，列表复用同一视图展示其他内容时拒绝误点。
    int indexOf(NodeInfo target) {
        if (target == null || target.node == null) return -1;
        for (int i = 0; i < hits.size(); i++) {
            NodeInfo n = hits.get(i);
            if (target.node.equals(n.node) && Objects.equals(target.id, n.id)
                    && Objects.equals(target.clazz, n.clazz) && Objects.equals(target.text, n.text)
                    && Objects.equals(target.desc, n.desc)) return i;
        }
        return -1;
    }

    static NodeMatches failure(String reason) {
        return new NodeMatches(List.of(), reason, true);
    }

    static NodeMatches find(String path, boolean regex, boolean exact) {
        if (path == null || path.isBlank()) return failure("请先选取控件或填写路径");
        String[] lines = path.split("\n");
        Pattern[] patterns = new Pattern[lines.length];
        SimpleNodeInfo[] parts = new SimpleNodeInfo[lines.length];
        for (int i = 0; i < lines.length; i++) {
            String prefix = "第 " + (i + 1) + " 层";
            if (regex) {
                patterns[i] = AppUtil.getPattern(lines[i]);
                if (patterns[i] == null) return failure(prefix + "正则表达式无效");
            } else {
                try {
                    parts[i] = new SimpleNodeInfo(lines[i]);
                    if (parts[i].clazz == null) return failure(prefix + "身份格式无效");
                } catch (NumberFormatException e) {
                    return failure(prefix + "序号超出范围");
                }
            }
        }
        List<NodeInfo> roots = NodeInfo.getWindows();
        if (roots.isEmpty()) return failure("未读到窗口，请检查无障碍服务");
        if (!regex) {
            NodeInfo hit = new PinNodePathString(path).findNode(roots, exact);
            if (hit != null) return visible(List.of(hit));
        }
        // 复用身份匹配的单层规则，指出所有候选首次都失败的层级。
        List<NodeInfo> level = roots;
        for (int i = 0; i < lines.length; i++) {
            List<NodeInfo> next = new ArrayList<>();
            for (NodeInfo node : level) {
                if (regex) {
                    if (i == 0) {
                        if (patterns[i].matcher(node.getPath()).find()) next.add(node);
                    } else {
                        for (NodeInfo child : node.getChildren()) {
                            if (patterns[i].matcher(child.getPath()).find()) next.add(child);
                        }
                    }
                } else if (i == 0) {
                    if (parts[i].matchRootNode(node, exact)) next.add(node);
                } else {
                    NodeInfo child = node.findChild(parts[i], exact);
                    if (child != null) next.add(child);
                }
            }
            if (next.isEmpty()) return new NodeMatches(List.of(), "第 " + (i + 1) + " 层未匹配 · " + lines[i], false);
            level = next;
        }
        return visible(level);
    }

    private static NodeMatches visible(List<NodeInfo> nodes) {
        var hits = nodes.stream().filter(n -> n.visible && n.area != null && !n.area.isEmpty()).toList();
        return new NodeMatches(hits, hits.isEmpty() ? "匹配控件当前不可见" : "已匹配 " + hits.size() + " 个控件", false);
    }
}
