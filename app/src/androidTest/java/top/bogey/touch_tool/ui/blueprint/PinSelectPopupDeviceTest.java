package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.graphics.Bitmap;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.widget.CheckedTextView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.image.FindImageAction;
import top.bogey.touch_tool.bean.action.node.GetNodeInfoAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.selecter.multi_select.MultiSelectPopup;
import top.bogey.touch_tool.utils.DisplayUtil;

@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion = 29)
public class PinSelectPopupDeviceTest {
    private final Instrumentation ins = InstrumentationRegistry.getInstrumentation();

    // 临时挂载真实识别图片卡片，验证列表选中、过滤和复用，不写入任务库。
    @Test
    public void selectionFollowsCardTheme() throws IOException {
        UiAutomation automation = ins.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        String component = ins.getTargetContext().getPackageName() + "/" + MainActivity.class.getName();
        try (var result = new ParcelFileDescriptor.AutoCloseInputStream(
                automation.executeShellCommand("am start -W -n " + component))) {
            result.readAllBytes();
        }
        ins.waitForIdleSync();
        MainActivity activity = MainApplication.getInstance().getActivity();
        assertNotNull(activity);
        Task task = new Task();
        FindImageAction action = new FindImageAction();
        task.addAction(action);
        action.setExpandType(Action.ExpandType.FULL);
        Pin mode = pin(action, R.string.vision_mode);
        Pin scales = pin(action, R.string.vision_scales);
        PinMultiSelect values = scales.getValue();
        int primary = DisplayUtil.getAttrColor(activity, androidx.appcompat.R.attr.colorPrimary);
        int onPrimary = DisplayUtil.getAttrColor(activity, com.google.android.material.R.attr.colorOnPrimary);
        FrameLayout host = new FrameLayout(activity);
        try {
            step(() -> {
                ActionCard card = new CardFactory().create(activity, task, action);
                host.setBackgroundColor(DisplayUtil.getAttrColor(activity, com.google.android.material.R.attr.colorSurface));
                host.addView(card, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
                activity.addContentView(host, new ViewGroup.LayoutParams(-1, -1));
            });
            ActionCard card = (ActionCard) host.getChildAt(0);
            MaterialButton spinner = card.getPinView(mode.getId()).findViewById(R.id.spinner);
            step(() -> {
                assertEquals(primary, spinner.getCurrentTextColor());
                assertEquals(primary, spinner.getIconTint().getDefaultColor());
                spinner.performClick();
            });
            capture(automation, R.id.pinSelectOption, "pin-select");
            step(() -> {
                CheckedTextView first = popup(R.id.pinSelectOption);
                ListView list = (ListView) first.getParent();
                assertTrue(first.isChecked());
                assertEquals(onPrimary, first.getCurrentTextColor());
                assertEquals(primary, ((TextView) list.getChildAt(1)).getCurrentTextColor());
                list.performItemClick(list.getChildAt(6), 6, 6);
            });
            step(() -> {
                assertEquals(6, mode.getValue(PinSingleSelect.class).getIndex());
                MaterialButton pick = card.getPinView(scales.getId()).findViewById(R.id.pickButton);
                assertEquals(primary, pick.getIconTint().getDefaultColor());
                pick.performClick();
            });
            View menu = popup(R.id.selectionBox).getRootView();
            int width = menu.getWidth();
            int height = menu.getHeight();
            step(() -> {
                RecyclerView list = popup(R.id.selectionBox);
                assertTrue(width <= DisplayUtil.dp2px(activity, 224));
                assertEquals(5, list.getChildCount());
                assertTrue(list.getChildAt(4).getBottom() <= list.getHeight());
                assertFalse(list.canScrollVertically(1));
                assertFalse(popup(R.id.clearButton).isShown());
                list.getChildAt(0).performClick();
            });
            capture(automation, R.id.selectionBox, "pin-select-multiple");
            step(() -> {
                RecyclerView list = popup(R.id.selectionBox);
                assertEquals(height, menu.getHeight());
                assertTrue(popup(R.id.clearButton).isShown());
                MaterialCardView row = (MaterialCardView) list.getChildAt(0);
                assertTrue(row.isChecked());
                assertEquals(primary, row.getCardBackgroundColor().getColorForState(row.getDrawableState(), 0));
                assertEquals(onPrimary, ((TextView) row.findViewById(R.id.title)).getCurrentTextColor());
                assertEquals(1, values.size());
                ((EditText) popup(R.id.searchEdit)).setText(values.getSelectObjects().get(1).title());
            });
            step(() -> {
                RecyclerView list = popup(R.id.selectionBox);
                assertEquals(width, menu.getWidth());
                assertTrue(menu.getHeight() < height);
                assertEquals(primary, ((TextView) list.getChildAt(0).findViewById(R.id.title)).getCurrentTextColor());
                popup(R.id.clearButton).performClick();
                assertEquals(0, values.size());
            });
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            ins.waitForIdleSync();

            // 显示类型也可在同一个浮层连续勾选。
            PinMultiSelect types = pin(new GetNodeInfoAction(), R.string.get_node_info_action_show_types).getValue();
            step(() -> MultiSelectPopup.show(activity, types, spinner, () -> {}));
            step(() -> {
                RecyclerView list = popup(R.id.selectionBox);
                list.getChildAt(0).performClick();
                list.getChildAt(1).performClick();
                assertEquals(2, types.size());
            });
            capture(automation, R.id.selectionBox, "pin-multiselect");
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            ins.waitForIdleSync();

            // 给临时卡片补一个超长选项，验证宽度上限和第六行滚动。
            values.addSelectObject(new PinMultiSelect.MultiSelectObject("用于测试多选浮层宽度上限的超长选项名称", "", 999));
            step(() -> MultiSelectPopup.show(activity, values, spinner, () -> {}));
            step(() -> {
                RecyclerView list = popup(R.id.selectionBox);
                assertTrue(list.getRootView().getWidth() <= DisplayUtil.dp2px(activity, 224));
                assertTrue(list.canScrollVertically(1));
                list.scrollToPosition(5);
            });
            step(() -> {
                RecyclerView list = popup(R.id.selectionBox);
                assertNotNull(list.findViewHolderForAdapterPosition(5));
            });
            ins.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        } finally {
            ins.runOnMainSync(() -> {
                if (host.getParent() instanceof ViewGroup parent) parent.removeView(host);
            });
        }
    }

    // 按标题定位，避免依赖针脚顺序。
    private static Pin pin(Action action, int title) {
        return action.getPins().stream().filter(p -> p.getTitleId() == title).findFirst().orElseThrow();
    }

    // 从当前进程的弹出窗口查找控件。
    private static <T extends View> T popup(int id) {
        return WindowInspector.getGlobalWindowViews().stream().map(v -> v.<T>findViewById(id))
                .filter(java.util.Objects::nonNull).findFirst().orElseThrow();
    }

    // 等待浮层布局和列表换行动画完成。
    private void step(Runnable action) {
        ins.runOnMainSync(action);
        ins.waitForIdleSync();
        SystemClock.sleep(350);
    }

    // 仅在生成文档时保留浮层所在区域。
    private void capture(UiAutomation automation, int id, String name) throws IOException {
        if (!InstrumentationRegistry.getArguments().containsKey("pinSelectDocs")) return;
        View root = popup(id).getRootView();
        int[] pos = new int[2];
        root.getLocationOnScreen(pos);
        Bitmap screen = automation.takeScreenshot();
        Bitmap clip = Bitmap.createBitmap(screen, pos[0], pos[1], root.getWidth(), root.getHeight());
        try (var out = new FileOutputStream(new File(ins.getTargetContext().getCacheDir(), name + ".png"))) {
            assertTrue(clip.compress(Bitmap.CompressFormat.PNG, 100, out));
        } finally {
            clip.recycle();
            screen.recycle();
        }
    }
}
