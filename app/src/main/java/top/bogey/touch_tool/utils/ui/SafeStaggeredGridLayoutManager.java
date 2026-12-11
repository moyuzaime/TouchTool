package top.bogey.touch_tool.utils.ui;

import android.content.Context;
import android.util.AttributeSet;

import androidx.recyclerview.widget.StaggeredGridLayoutManager;

import top.bogey.touch_tool.utils.AppLog;

/**
 * 接住 StaggeredGridLayoutManager 间隙检查里的已知越界。
 *
 * <p>RecyclerView 1.2.1 的滚动停止回调是
 * {@code onScrollStateChanged → checkForGaps → hasGapsToFix → checkSpanForGap → Span.getStartLine()
 * → calculateCachedStart()}，最后一跳直接取 {@code mViews.get(0)}，不做空判断；
 * 列表所在页面被回收再挂回来时，库在 detach 里把各 span 清空（子 View 还留着），
 * 这期间只要先有一次滚动状态回到 IDLE，就会抛 IndexOutOfBoundsException 崩掉。
 * 上游（androidx-main）至今是同一写法，没有可升级修复的版本。
 *
 * <p>这里只接住这一次检查：布局阶段的间隙修复不经过这条路径，表现与原来一致，
 * 下一次布局或滚动会重新检查。
 */
public class SafeStaggeredGridLayoutManager extends StaggeredGridLayoutManager {
    private static final String TAG = "StaggeredGrid";

    public SafeStaggeredGridLayoutManager(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public SafeStaggeredGridLayoutManager(int spanCount, int orientation) {
        super(spanCount, orientation);
    }

    @Override
    public void onScrollStateChanged(int state) {
        try {
            super.onScrollStateChanged(state);
        } catch (IndexOutOfBoundsException e) {
            // span 已清空但子 View 还挂着：跳过这一帧的间隙检查，列表本身不受影响
            AppLog.e(TAG, "滚停检查间隙越界，已跳过（StaggeredGridLayoutManager 已知缺陷）", e);
        }
    }
}
