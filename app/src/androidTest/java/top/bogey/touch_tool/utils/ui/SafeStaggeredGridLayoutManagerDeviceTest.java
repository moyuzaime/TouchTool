package top.bogey.touch_tool.utils.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.StaggeredGridLayoutManager;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.atomic.AtomicReference;

import top.bogey.touch_tool.utils.AppLog;

/**
 * 瀑布流间隙检查越界的真机契约。
 *
 * <p>库在 detach 时才清 span（子 View 还挂在 RecyclerView 上），重新 attach 后
 * 若先有一次滚动状态回到 IDLE，{@code checkForGaps} 就会对空 span 取 {@code mViews[0]} 越界。
 * 这里用子类暴露 {@code onDetachedFromWindow/onAttachedToWindow} 手工走一遍这个顺序：
 * 先断言原版 {@link StaggeredGridLayoutManager} 仍会崩（库修好后这条失败，提示撤掉兜底），
 * 再断言 {@link SafeStaggeredGridLayoutManager} 不崩且记了日志。
 */
@RunWith(AndroidJUnit4.class)
public class SafeStaggeredGridLayoutManagerDeviceTest {
    private static final int SPAN_COUNT = 2;
    private static final int ITEM_COUNT = 24;
    private static final int WIDTH = 1080;
    private static final int HEIGHT = 1920;

    @Test
    public void scrollStopAfterReattachDoesNotCrash() {
        // 1. 原版必须仍会崩：库行为变了就说明可以撤掉兜底
        Throwable plainError = probe(new StaggeredGridLayoutManager(SPAN_COUNT, StaggeredGridLayoutManager.VERTICAL));
        assertNotNull("没有复现越界：库行为可能变了，兜底可以撤掉", plainError);
        assertTrue("抛出的不是越界：" + plainError, plainError instanceof IndexOutOfBoundsException);
        assertEquals("Index 0 out of bounds for length 0", plainError.getMessage());

        // 2. 兜底版不崩，且确实走了兜底分支
        AppLog.clear();
        Throwable safeError = probe(new SafeStaggeredGridLayoutManager(SPAN_COUNT, StaggeredGridLayoutManager.VERTICAL));
        assertNull("兜底没有生效：" + safeError, safeError);

        boolean logged = false;
        for (AppLog.Entry entry : AppLog.getLogs()) {
            if (entry.message() != null && entry.message().contains("滚停检查间隙越界")) {
                logged = true;
                break;
            }
        }
        assertTrue("兜底分支没有记日志", logged);
    }

    // 先铺满一屏（子 View 都挂着），再 detach/attach 复现库里的不一致状态；返回主线程里抛出的异常
    private static Throwable probe(StaggeredGridLayoutManager layoutManager) {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try {
                Context context = ApplicationProvider.getApplicationContext();
                SaveProbeRecyclerView recyclerView = new SaveProbeRecyclerView(context);
                recyclerView.setLayoutManager(layoutManager);
                recyclerView.setAdapter(new ProbeAdapter());
                recyclerView.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY));
                recyclerView.layout(0, 0, WIDTH, HEIGHT);
                assertTrue("没有铺出子 View，越界条件不成立", recyclerView.getChildCount() > 0);

                recyclerView.simulateDetach();
                recyclerView.simulateAttach();
                layoutManager.onScrollStateChanged(RecyclerView.SCROLL_STATE_IDLE);
            } catch (Throwable t) {
                thrown.set(t);
            }
        });
        return thrown.get();
    }

    private static class SaveProbeRecyclerView extends RecyclerView {
        public SaveProbeRecyclerView(@NonNull Context context) {
            super(context);
        }

        // 手工走 View 的挂载回调：库只在 detach 时清 span，子 View 仍留在 RecyclerView 上
        void simulateDetach() {
            super.onDetachedFromWindow();
        }

        void simulateAttach() {
            super.onAttachedToWindow();
        }
    }

    private static class ProbeAdapter extends RecyclerView.Adapter<ProbeAdapter.Holder> {
        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = new View(parent.getContext());
            view.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 160 + viewType));
            return new Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
        }

        @Override
        public int getItemCount() {
            return ITEM_COUNT;
        }

        @Override
        public int getItemViewType(int position) {
            // 高度错开，保证两列都有子 View
            return (position % 3) * 40;
        }

        static class Holder extends RecyclerView.ViewHolder {
            Holder(@NonNull View itemView) {
                super(itemView);
            }
        }
    }
}
