package top.bogey.touch_tool.ui.blueprint.card;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import top.bogey.touch_tool.utils.ui.DragViewHolderHelper;
import top.bogey.touch_tool.utils.ui.IDragAbleRecycleViewAdapter;

// 针脚拖动排序：长按开始抓顺序、松手结束记一条撤销命令
public class PinReorderTouchHelper extends DragViewHolderHelper {
    private final ActionCard card;

    public PinReorderTouchHelper(int dragDirs, IDragAbleRecycleViewAdapter adapter, ActionCard card) {
        super(dragDirs, adapter);
        this.card = card;
    }

    @Override
    public void onSelectedChanged(@Nullable RecyclerView.ViewHolder viewHolder, int actionState) {
        super.onSelectedChanged(viewHolder, actionState);
        if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
            card.beginPinReorder();
        } else if (actionState == ItemTouchHelper.ACTION_STATE_IDLE) {
            card.commitPinReorder();
        }
    }
}
