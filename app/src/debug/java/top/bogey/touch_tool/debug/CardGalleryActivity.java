package top.bogey.touch_tool.debug;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Constructor;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionInfo;
import top.bogey.touch_tool.bean.action.ActionMap;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.PinInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.utils.AppLog;

/**
 * debug 专用卡片画廊：把全部动作卡片在真机上真实渲染成 PNG，供《卡片使用说明》文档引用。
 * 输出目录：getExternalFilesDir("cards")，文件名 = ActionType 名；另写 _pins.csv 记录每卡针脚颜色。
 */
public class CardGalleryActivity extends Activity {
    private final static int CARD_MAX_WIDTH = 720;
    private final static int PADDING = 24;

    private TextView status;
    private final List<String> pinColorLines = new CopyOnWriteArrayList<>();
    private Map<Integer, String> colorNames;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        status = new TextView(this);
        status.setText("rendering...");
        ScrollView scrollView = new ScrollView(this);
        scrollView.addView(status, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scrollView);

        // 针脚颜色由 PinInfo.getColor() 从 MainActivity 主题解析，先确保宿主活动存在再渲染
        scrollView.post(() -> ensureHostActivity(0));
    }

    // MainActivity 不在时先拉起来（本页在其之上），等它就绪再开始渲染
    private void ensureHostActivity(int retry) {
        if (MainApplication.getInstance().getActivity() != null) {
            renderAll();
            return;
        }
        if (retry == 0) {
            startActivity(new Intent(this, MainActivity.class));
        }
        if (retry < 100) {
            new Handler(Looper.getMainLooper()).postDelayed(() -> ensureHostActivity(retry + 1), 200);
        } else {
            status.setText("MainActivity 未就绪，针脚颜色会缺失");
            renderAll();
        }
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

            // 断点续渲染：已存在的直接跳过
            File file = new File(dir, type.name() + ".png");
            boolean needRender = !file.exists();
            try {
                // 条件显隐针脚要从 Task 按 ownerId 找动作，动作必须先挂进任务
                Task cardTask = new Task();
                cardTask.addAction(action);
                ActionCard card = createCard(cardTask, action);
                // 针脚颜色按卡片实际可见针脚记录（隐藏针脚不进图，也不该计入期望）
                recordPinColors(info, action, card);
                if (!needRender) {
                    success++;
                    continue;
                }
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
                Throwable root = e;
                while (root.getCause() != null && root.getCause() != root) root = root.getCause();
                failLog.append(type).append(": ").append(root.getClass().getSimpleName()).append(": ").append(root.getMessage()).append("\n");
                AppLog.e("卡片画廊", "渲染失败 " + type + " -> " + root, e);
            }
        }

        // 针脚颜色清单（供文档生成对照表）
        File pinFile = new File(dir, "_pins.csv");
        try (FileOutputStream stream = new FileOutputStream(pinFile)) {
            StringBuilder sb = new StringBuilder("TYPE|CARD");
            for (String line : pinColorLines) {
                sb.append('\n').append(line);
            }
            stream.write(sb.toString().getBytes());
        } catch (Exception ignored) {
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

    // 记录每张卡实际可见针脚的类型与颜色（供说明文档的针脚颜色对照表）
    private void recordPinColors(ActionInfo info, Action action, ActionCard card) {
        StringBuilder line = new StringBuilder();
        line.append(action.getType().name()).append('|').append(info.getTitle());
        for (Pin pin : collectVisiblePins(card)) {
            PinBase value = pin.getValue();
            if (value == null) continue;
            PinInfo pinInfo = PinInfo.getPinInfo(value.getType(), value.getSubType());
            int color = pinInfo == null ? 0 : pinInfo.getColor();
            String colorName = colorNameOf(color);
            String title = pin.getTitleId() == 0 ? "" : MainApplication.getInstance().getString(pin.getTitleId());
            String direction = pin.isOut() ? "输出" : "输入";
            line.append('|').append(title).append('~').append(direction).append('~').append(value.getType().name()).append('~').append(colorName).append('~').append("可见");
        }
        synchronized (pinColorLines) {
            pinColorLines.add(line.toString());
        }
    }

    // 卡片视图树里可见的 PinView（未 attach 时 isShown 恒 false，用 getVisibility 判断）
    private java.util.List<Pin> collectVisiblePins(ActionCard card) {
        java.util.List<Pin> result = new java.util.ArrayList<>();
        java.util.ArrayDeque<View> stack = new java.util.ArrayDeque<>();
        stack.push(card);
        while (!stack.isEmpty()) {
            View view = stack.pop();
            if (view.getVisibility() != View.VISIBLE) continue;
            if (view instanceof PinView pinView) {
                result.add(pinView.getPin());
                continue;
            }
            if (view instanceof ViewGroup group) {
                for (int i = 0; i < group.getChildCount(); i++) {
                    View child = group.getChildAt(i);
                    if (child != null) stack.push(child);
                }
            }
        }
        return result;
    }

    // 颜色资源名（按 R.color 反查）；非资源色（主题属性）回退为十六进制
    private String colorNameOf(int color) {
        if (color == 0) return "无色";
        if (colorNames == null) {
            colorNames = new java.util.HashMap<>();
            for (java.lang.reflect.Field field : R.color.class.getFields()) {
                try {
                    colorNames.put(getColor(field.getInt(null)), field.getName());
                } catch (Exception ignored) {
                }
            }
        }
        String name = colorNames.get(color);
        return name != null ? name : String.format("#%06X", color & 0xFFFFFF);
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

