package top.bogey.touch_tool.bean.action.string;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;

import com.google.gson.JsonObject;

import java.util.ArrayList;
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
import top.bogey.touch_tool.bean.save.model.OcrModel;
import top.bogey.touch_tool.bean.save.model.OcrModelConfig;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.runtime.adapter.BusinessAction;
import top.bogey.touch_tool.service.ScreenFrame;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.tree.TreeQuality;

public class ReadScreenTextAction extends ExecuteAction implements SyncAction, BusinessAction {
    // 用一个不可变条目原子发布键和值。只存虚拟屏元数据、模型标识和文字，不持有位图、任务或模型。
    private record ModelKey(String id, long time, float threshold, float score, float unclip) {
        // 模型管理页可原地修改参数，模型编号和导入时间不会随之改变。
        static ModelKey of(LiteRTModel model) {
            OcrModelConfig config = model instanceof OcrModel ocr ? ocr.getDetConfig() : null;
            return config == null ? new ModelKey(model.getId(), model.getTime(), 0, 0, 0)
                    : new ModelKey(model.getId(), model.getTime(), config.getDetThreshold(),
                    config.getBoxScore(), config.getUnclipRatio());
        }
    }

    private record OcrCache(DisplaySession.FrameInfo info, ModelKey model, Rect area, List<String> lines) {
        boolean matches(ScreenFrame frame, ModelKey key, Rect roi) {
            return info.equals(frame.info()) && model.equals(key) && area.equals(roi);
        }
    }

    private static volatile OcrCache cached;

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
        executeNext(runnable, dispatch(runnable));
    }

    // 业务只返回出口，避免原生调度时再次递归执行后继卡片。
    @Override
    public Pin perform(TaskRunnable runnable) {
        sync(runnable.getTask());

        String text = "";
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service != null) {
            int displayId = runnable.requireDisplay();
            // 第一步：优先收集无障碍树上的文本（按任务所在屏取窗口根）
            AccessibilityNodeInfo root = AppUtil.getActiveWindow(service, displayId);
            String treeText = "";
            Rect roi = null;
            if (root != null) {
                Rect bounds = new Rect();
                root.getBoundsInScreen(bounds);
                if (!bounds.isEmpty()) roi = bounds;
                StringBuilder builder = new StringBuilder();
                collectText(root, builder);
                treeText = builder.toString().trim();
            }
            text = treeText;

            // 第二步：树质量不够时再 OCR，只补树里没有的文字行
            TreeQuality.Metrics metrics = TreeQuality.evaluate(root,
                    service.getResources().getDisplayMetrics().widthPixels,
                    service.getResources().getDisplayMetrics().heightPixels);
            boolean ocrNeeded = treeText.isEmpty() || metrics.shouldOcr();
            if (ocrNeeded) {
                List<LiteRTModel> models = ModelSaver.getInstance().getModelList(LiteRTModel.ModelType.OCR);
                if (models.isEmpty()) {
                    runnable.addLog("读屏质量 " + metrics.quality + "，未导入 OCR 模型");
                } else {
                    text = readFrame(runnable, service, displayId, models.get(0), treeText, metrics, roi);
                }
            } else {
                runnable.addLog("读屏质量 " + metrics.quality + "，无需 OCR");
            }
            if (displayId != runnable.getDisplayId() || runnable.isCurrentInterrupt()) text = "";
        }

        textPin.getValue(PinString.class).setValue(text);
        return outPin;
    }

    // LiteRT 同步推理返回后才可归还原帧。整屏直接读取，部分区域独立裁切并在异常时释放。
    static String readFrame(TaskRunnable run, MainAccessibilityService service, int displayId, LiteRTModel model,
                            String treeText, TreeQuality.Metrics metrics, Rect roi) {
        try (ScreenFrame frame = run.acquireVisionFrame()) {
            Bitmap bitmap = frame.bitmap();
            if (bitmap == null) return treeText;
            if (displayId != frame.displayId() || !frame.isCurrent(run)) return "";
            Rect area = clampRoi(roi, bitmap);
            boolean treeGood = metrics.quality == TreeQuality.Quality.GOOD;
            ModelKey key = frame.info() == null ? null : ModelKey.of(model);
            OcrCache entry = cached;
            if (entry != null && entry.matches(frame, key, area)) {
                String merged = TreeQuality.mergeOcr(treeText, entry.lines(), treeGood).text;
                run.addLog("读屏质量 " + metrics.quality + "，命中 OCR 缓存（" + area.width() + "×" + area.height() + "）");
                return frame.isCurrent(run) ? merged : "";
            }
            Bitmap region = area.width() == bitmap.getWidth() && area.height() == bitmap.getHeight()
                    ? bitmap : Bitmap.createBitmap(bitmap, area.left, area.top, area.width(), area.height());
            List<ModelResult> results;
            try {
                results = model.execute(service, region, 0.6f);
            } finally {
                if (region != bitmap && !region.isRecycled()) region.recycle();
            }
            if (!frame.isCurrent(run)) return "";
            List<String> lines = new ArrayList<>();
            for (ModelResult result : results) {
                if (result == null || result.getValue() < 0.5f) continue;
                if (result.getText() != null) lines.add(result.getText());
            }
            TreeQuality.MergeResult merged = TreeQuality.mergeOcr(treeText, lines, treeGood);
            if (merged.addedLines > 0) {
                if (key != null && key.equals(ModelKey.of(model)))
                    cached = new OcrCache(frame.info(), key, area, List.copyOf(lines));
                run.addLog("读屏质量 " + metrics.quality + "，OCR 补 "
                        + merged.addedLines + " 行（区域 " + area.width() + "×" + area.height() + "）");
            } else {
                run.addLog("读屏质量 " + metrics.quality + "，OCR 无有效补字");
            }
            return frame.isCurrent(run) ? merged.text : "";
        }
    }

    // ROI 与位图求交；不可用时退回整屏
    private static Rect clampRoi(Rect roi, Bitmap bitmap) {
        Rect full = new Rect(0, 0, bitmap.getWidth(), bitmap.getHeight());
        if (roi == null || roi.isEmpty()) return full;
        Rect area = new Rect(roi);
        if (!area.intersect(full)) return full;
        return area;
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
