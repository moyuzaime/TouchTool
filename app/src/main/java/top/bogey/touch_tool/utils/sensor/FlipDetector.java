package top.bogey.touch_tool.utils.sensor;

/**
 * 翻转判定：把加速度 z 轴采样归一成「屏幕朝上 / 屏幕朝下 / 过渡带」三种朝向，
 * 只在朝向发生迁移时给出方向掩码，供「传感器 / 翻转」按所选方向过滤。
 */
public class FlipDetector {
    // 方向掩码：与「翻转方向」下拉的三项对应，一次迁移可以同时命中多项（朝上→朝下也算任意方向→朝下）
    public final static int UP_TO_DOWN = 1;       // 屏幕朝上 → 屏幕朝下
    public final static int DOWN_TO_UP = 1 << 1;  // 屏幕朝下 → 屏幕朝上
    public final static int ANY_TO_DOWN = 1 << 2; // 任意方向 → 屏幕朝下

    // z 轴朝向阈值：约 ±3 m/s² 以外才认定朝上/朝下，中间 6 m/s² 的回差带留作过渡与抖动
    private final static float UP_Z = 3f;
    private final static float DOWN_Z = -3f;

    private final static int ORIENT_UNKNOWN = 0;
    private final static int ORIENT_UP = 1;
    private final static int ORIENT_DOWN = 2;
    private final static int ORIENT_OTHER = 3;

    private final long cooldown;
    // 是否收到过采样：首次采样只定朝向不触发，避免服务刚起来时误报
    private boolean hasSample;
    private int currentOrient = ORIENT_UNKNOWN;
    // 最近一次明确朝上/朝下：过渡带不更新它，所以「朝上 → 过渡带 → 朝下」仍算朝上→朝下
    private int lastStableOrient = ORIENT_UNKNOWN;
    private boolean hasEvent;
    private long lastEventTime;

    public FlipDetector(long cooldown) {
        this.cooldown = Math.max(cooldown, 0);
    }

    // 喂一次 z 轴采样，返回本次命中的方向掩码；0 表示不触发
    public int update(float z, long now) {
        int orient = z >= UP_Z ? ORIENT_UP : (z <= DOWN_Z ? ORIENT_DOWN : ORIENT_OTHER);
        if (!hasSample) {
            hasSample = true;
            currentOrient = orient;
            if (orient != ORIENT_OTHER) lastStableOrient = orient;
            return 0;
        }
        // 朝向没变：既有采样抖动不触发，也不会重复触发同一次朝下/朝上
        if (orient == currentOrient) return 0;

        int from = lastStableOrient;
        currentOrient = orient;
        if (orient == ORIENT_OTHER) return 0;

        lastStableOrient = orient;
        if (hasEvent && now - lastEventTime < cooldown) return 0;

        int mask = 0;
        if (orient == ORIENT_DOWN) {
            if (from == ORIENT_UP) mask |= UP_TO_DOWN;
            mask |= ANY_TO_DOWN;
        } else if (from == ORIENT_DOWN) {
            mask |= DOWN_TO_UP;
        }
        if (mask != 0) {
            hasEvent = true;
            lastEventTime = now;
        }
        return mask;
    }
}
