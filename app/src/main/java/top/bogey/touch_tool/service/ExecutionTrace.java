package top.bogey.touch_tool.service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** 按根运行限量采样。只保存标识和顺序，不持有任务、针脚、业务对象或用户值。 */
public final class ExecutionTrace {
    public enum Kind { ENTER, EVALUATE, WRITE, REQUEST, RETURN, EXIT, ABORT }
    public record Node(long branch, long sequence) {}
    public record Event(long root, Node position, Node parent, Kind kind, String action, long request) {}

    private final long root;
    private final int limit;
    private final List<Event> events = new ArrayList<>();
    private long dropped;

    ExecutionTrace(long root, int limit) {
        if (limit < 1 || limit > 65536) throw new IllegalArgumentException("事件容量越界");
        this.root = root;
        this.limit = limit;
    }

    // 仅在分支内比较序号，兄弟分支的完成顺序不构成依赖。
    public synchronized List<Event> snapshot() { return List.copyOf(events); }
    public synchronized long dropped() { return dropped; }

    final class Lane {
        private final long branch;
        private final Node owner;
        private final ArrayDeque<Event> stack = new ArrayDeque<>();
        private long sequence;

        Lane(long branch, Node owner) {
            this.branch = branch;
            this.owner = owner;
        }

        // 提交前冻结父节点，父动作退出或日志清空后标识仍有效。
        Lane fork(long child) {
            synchronized (ExecutionTrace.this) {
                return new Lane(child, parent());
            }
        }

        private Node parent() { return stack.isEmpty() ? owner : stack.peek().position(); }

        // 容量用尽后不再分配节点，丢失计数使不完整的轨迹无法通过验收。
        void record(Kind kind, String id, long request) {
            synchronized (ExecutionTrace.this) {
                if (events.size() >= limit) {
                    dropped++;
                    return;
                }
                if (kind == Kind.EXIT && (stack.isEmpty() || !stack.peek().action().equals(id))) return;
                Event event = new Event(root, new Node(branch, ++sequence), parent(), kind, id, request);
                events.add(event);
                if (kind == Kind.ENTER) stack.push(event);
                if (kind == Kind.EXIT || kind == Kind.ABORT) stack.pop();
            }
        }

        // 异常和取消只标记未完成节点，不能补造成功退出。
        void close() {
            synchronized (ExecutionTrace.this) {
                while (!stack.isEmpty() && events.size() < limit) record(Kind.ABORT, stack.peek().action(), 0);
                dropped += stack.size();
                stack.clear();
            }
        }
    }
}
