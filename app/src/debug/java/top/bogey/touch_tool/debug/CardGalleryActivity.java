package top.bogey.touch_tool.debug;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Constructor;
import java.util.LinkedHashSet;
import java.util.Set;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionInfo;
import top.bogey.touch_tool.bean.action.ActionMap;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.utils.AppLog;

/**
 * debug 专用卡片画廊：把全部动作卡片在真机上真实渲染成 PNG，供《卡片使用说明》文档引用。
 * 输出目录：getExternalFilesDir("cards")，文件名 = ActionType 名。
 */
public class CardGalleryActivity extends Activity {
    private final static int CARD_MAX_WIDTH = 720;
    private final static int PADDING = 24;

    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        status = new TextView(this);
        status.setText("rendering...");
        ScrollView scrollView = new ScrollView(this);
        scrollView.addView(status, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scrollView);

        // 等首帧布局完成再渲染
        scrollView.post(this::renderAll);
    }

    private void renderAll() {
        File dir = getExternalFilesDir("cards");
        if (dir == null) return;
        if (!dir.exists() && !dir.mkdirs()) return;

        int success = 0;
        int failed = 0;
        StringBuilder failLog = new StringBuilder();

        // ActionMap 分组内按顺序去重（5 张双分组卡片只渲染一次）
        Set<ActionType> types = new LinkedHashSet<>();
        for (ActionMap.ActionGroupType group : ActionMap.ActionGroupType.values()) {
            types.addAll(ActionMap.getTypes(group));
        }

        for (ActionType type : types) {
            // 断点续渲染：已存在的直接跳过
            File file = new File(dir, type.name() + ".png");
            if (file.exists()) {
                success++;
                continue;
            }
            ActionInfo info = ActionInfo.getActionInfo(type);
            if (info == null) {
                failed++;
                failLog.append(type).append(": no info\n");
                continue;
            }
            Action action = info.newInstance();
            if (action == null) {
                failed++;
                failLog.append(type).append(": no instance\n");
                continue;
            }
            AppLog.d("卡片画廊", "start " + type);
            try {
                // 条件显隐针脚要从 Task 按 ownerId 找动作，动作必须先挂进任务
                Task cardTask = new Task();
                cardTask.addAction(action);
                AppLog.d("卡片画廊", "lookup " + type + " -> " + (cardTask.getAction(action.getId()) != null));
                ActionCard card = createCard(cardTask, action);
                Bitmap bitmap = renderCard(card);
                if (bitmap == null) {
                    failed++;
                    failLog.append(type).append(": empty bitmap\n");
                    continue;
                }
                try (FileOutputStream stream = new FileOutputStream(file)) {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream);
                }
                bitmap.recycle();
                success++;
            } catch (Throwable e) {
                failed++;
                for (top.bogey.touch_tool.bean.pin.Pin pin : action.getPins()) {
                    AppLog.d("卡片画廊", type + " pin=" + pin.getClass().getSimpleName() + " owner=" + pin.getOwnerId() + " actionId=" + action.getId());
                }
                Throwable root = e;
                while (root.getCause() != null && root.getCause() != root) root = root.getCause();
                failLog.append(type).append(": ").append(root.getClass().getSimpleName()).append(": ").append(root.getMessage()).append("\n");
                AppLog.e("卡片画廊", "渲染失败 " + type + " -> " + root, e);
            }
        }

        File marker = new File(dir, "_DONE.txt");
        try (FileOutputStream stream = new FileOutputStream(marker)) {
            stream.write(("success=" + success + " failed=" + failed + "\n" + failLog).getBytes());
        } catch (Exception ignored) {
        }
        status.setText("success=" + success + " failed=" + failed + "\n" + failLog);
    }

    private ActionCard createCard(Task task, Action action) throws Exception {
        ActionInfo info = ActionInfo.getActionInfo(action.getType());
        Constructor<? extends ActionCard> constructor = info.getCardClass().getConstructor(android.content.Context.class, Task.class, Action.class);
        return constructor.newInstance(this, task, action);
    }

    // 离屏渲染：按卡片自然尺寸测量布局后画到 Bitmap，四周留白
    private Bitmap renderCard(ActionCard card) {
        View view = card;
        int widthSpec = View.MeasureSpec.makeMeasureSpec(CARD_MAX_WIDTH, View.MeasureSpec.AT_MOST);
        int heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        view.measure(widthSpec, heightSpec);
        int width = Math.max(view.getMeasuredWidth(), 1);
        int height = Math.max(view.getMeasuredHeight(), 1);
        view.layout(0, 0, width, height);

        Bitmap bitmap = Bitmap.createBitmap(width + PADDING * 2, height + PADDING * 2, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        canvas.translate(PADDING, PADDING);
        view.draw(canvas);
        return bitmap;
    }
}

