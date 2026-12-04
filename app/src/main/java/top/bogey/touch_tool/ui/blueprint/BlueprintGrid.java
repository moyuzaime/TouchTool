package top.bogey.touch_tool.ui.blueprint;

/**
 * 蓝图画布网格线的纯计算（分档 + 缓冲容量）。
 * <p>
 * 不依赖 View，便于单测把「三组 float[] 任一档都可能装下全部行线+列线」这条容量约束钉死，
 * 避免再出现 putGridLine 越界。
 */
public final class BlueprintGrid {
    // 内容原点
    public static final int BUCKET_CENTER = 0;
    // 每 10 格一条的粗线
    public static final int BUCKET_BIG = 1;
    // 其余细线
    public static final int BUCKET_THIN = 2;

    private BlueprintGrid() {
    }

    // 单组网格缓冲需要的 float 数量：某一档可能收到全部行线 + 全部列线
    public static int capacity(int rowCount, int colCount) {
        return Math.max(0, rowCount + colCount) * 4;
    }

    // 世界索引 index 属于哪一档：0 是原点，正负 10 的倍数是粗线
    public static int bucket(long index) {
        if (index == 0) return BUCKET_CENTER;
        return index % 10 == 0 ? BUCKET_BIG : BUCKET_THIN;
    }
}
