package top.bogey.touch_tool.service;

import org.junit.Test;

import static org.junit.Assert.*;
import static top.bogey.touch_tool.service.ExecutionTrace.Kind.*;

public class ExecutionTraceTest {
    // 同一动作再次入栈后，旧分支仍指向首次进入的节点。
    @Test public void lateCompletionKeepsOriginalParent() {
        var trace = new ExecutionTrace(8, 12);
        var root = trace.new Lane(8, null);
        root.record(ENTER, "fork", 0);
        var child = root.fork(9);
        root.record(EXIT, "fork", 0);
        root.record(ENTER, "fork", 0);
        child.record(ENTER, "step", 0);
        child.close();
        root.close();
        var events = trace.snapshot();
        assertEquals(6, events.size());
        assertEquals(events.get(0).position(), events.get(3).parent());
        assertEquals(1, events.get(3).position().sequence());
        assertEquals(ABORT, events.get(4).kind());
        assertEquals(events.get(3).position(), events.get(4).parent());
        assertEquals(events.get(2).position(), events.get(5).parent());
        assertEquals(0, trace.dropped());
    }

    // 容量按整次运行共享，已取出的快照不受后续事件影响。
    @Test public void boundedAcrossBranches() {
        var trace = new ExecutionTrace(1, 2);
        var lane = trace.new Lane(1, null);
        lane.record(ENTER, "fork", 0);
        var before = trace.snapshot();
        var child = lane.fork(2);
        child.record(ENTER, "child", 0);
        child.record(EVALUATE, "value", 0);
        child.close();
        lane.close();
        assertEquals(1, before.size());
        assertEquals(2, trace.snapshot().size());
        assertEquals(3, trace.dropped());
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsOversize() { new ExecutionTrace(1, 65537); }
}
