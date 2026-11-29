package top.bogey.touch_tool.bean.action.string;

import android.graphics.Bitmap;
import android.view.accessibility.AccessibilityNodeInfo;

import com.google.gson.JsonObject;

import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.parent.SyncAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.save.model.LiteRTModel;
import top.bogey.touch_tool.bean.save.model.ModelResult;
import top.bogey.touch_tool.bean.save.model.ModelSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;

public class ReadScreenTextAction extends ExecuteAction implements SyncAction {
    private final transient Pin textPin = new Pin(new PinString(), R.string.read_screen_text_action_text, true);

    public ReadScreenTextAction() {
        super(ActionType.READ_SCREEN_TEXT);
        addPins(textPin);
    }

    public ReadScreenTextAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(textPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        sync(runnable.getTask());

        String text = "";
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service != null) {
            // 第一步：优先收集无障碍树上的文本
            AccessibilityNodeInfo root = service.getRootInActiveWindow();
            if (root != null) {
                StringBuilder builder = new StringBuilder();
                collectText(root, builder);
                text = builder.toString().trim();
            }

            // 第二步：无障碍树上没有文本时回退到屏幕 OCR（阈值参数已过滤低相似度结果）
            if (text.isEmpty()) {
                Bitmap bitmap = service.tryGetScreenShot();
                List<LiteRTModel> models = ModelSaver.getInstance().getModelList(LiteRTModel.ModelType.OCR);
                if (bitmap != null && !models.isEmpty()) {
                    List<ModelResult> results = models.get(0).execute(service, bitmap, 0.6f);
                    StringBuilder builder = new StringBuilder();
                    for (ModelResult result : results) {
                        builder.append(result.getText()).append("\n");
                    }
                    text = builder.toString().trim();
                }
            }
        }

        textPin.getValue(PinString.class).setValue(text);
        executeNext(runnable, outPin);
    }

    // 递归收集无障碍节点文本：直接用原生 getChildCount/getChild 遍历，避开 NodeInfo 缓存与实时子数量错位的问题
    private void collectText(AccessibilityNodeInfo node, StringBuilder builder) {
        if (node == null) return;

        CharSequence nodeText = node.getText();
        if (nodeText != null && nodeText.length() > 0) {
            builder.append(nodeText).append("\n");
        }

        for (int i = 0; i < node.getChildCount(); i++) {
            collectText(node.getChild(i), builder);
        }
    }

    @Override
    public void sync(Task context) {
        // 暂无需要同步的选项
    }
}
