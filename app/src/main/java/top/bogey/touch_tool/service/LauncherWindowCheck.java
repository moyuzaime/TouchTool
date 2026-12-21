package top.bogey.touch_tool.service;

// 只在主线程管理桌面校验。后台查询未返回时至多保留一次新的检查。
final class LauncherWindowCheck {
    record Request(long revision, String launcher, String activity) {}

    private long revision;
    private boolean running;
    private Request pending;

    // 新应用的明确窗口事件优先于旧桌面查询。
    void invalidate() {
        revision++;
        pending = null;
    }

    // 桌面有明确类名时保留原始事件，窗口列表变化只作兜底。
    boolean request(String launcher, String activity) {
        boolean schedule = !running && pending == null;
        if (launcher != null) revision++;
        if (launcher != null || pending == null) pending = new Request(revision, launcher, activity);
        return schedule;
    }

    // 合并等待期间抵达的事件，不并发访问窗口。
    Request begin() {
        if (running || pending == null) return null;
        running = true;
        Request request = pending;
        pending = null;
        return request;
    }

    boolean finish(Request request) {
        running = false;
        return request.revision() == revision;
    }

    boolean hasPending() {
        return pending != null;
    }
}
