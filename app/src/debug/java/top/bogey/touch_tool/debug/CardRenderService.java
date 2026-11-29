package top.bogey.touch_tool.debug;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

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
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.utils.AppLog;

/**
 * debug 专用卡片渲染服务：前台服务里离屏渲染全部动作卡片（无 Activity 焦点，切后台也不中断）。
 * 输出：getExternalFilesDir("cards")/TYPE.png + _pins.csv + _DONE.txt。
 */
public class CardRenderService extends Service {
    private final static String CHANNEL = "card_gallery";
    private final static int NOTIFICATION_ID = 10010;
    private final static int CARD_MAX_WIDTH = 480;
    private final static int PADDING = 24;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<String> pinColorLines = new CopyOnWriteArrayList<>();
    private Map<Integer, String> colorNames;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground();
        handler.post(this::renderAll);
        return START_NOT_STICKY;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startForeground() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
            if (channel == null) {
                channel = new NotificationChannel(CHANNEL, "卡片渲染", NotificationManager.IMPORTANCE_LOW);
                manager.createNotificationChannel(channel);
            }
        }
        Notification notification = new NotificationCompat.Builder(this, CHANNEL)
                .setContentTitle("卡片渲染中")
                .setSmallIcon(R.drawable.icon_widgets)
                .build();
        startForeground(NOTIFICATION_ID, notification);
    }

    private void renderAll() {
        File dir = getExternalFilesDir("cards");
        if (dir == null) return;
        if (!dir.exists() && !dir.mkdirs()) return;

        // 主题上下文：卡片颜色按应用主题解析，不依赖任何 Activity
        ContextThemeWrapper themed = new ContextThemeWrapper(this, R.style.Theme_TouchTool_DayNight);

        int success = 0;
        int failed = 0;
        StringBuilder failLog = new StringBuilder();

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
            File file = new File(dir, type.name() + ".png");
            try {
                Task cardTask = new Task();
                cardTask.addAction(action);
                ActionCard card = createCard(themed, cardTask, action);
                recordPinColors(info, action, card);

                if (file.exists()) {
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
                AppLog.e("卡片渲染", "渲染失败 " + type + " -> " + root, e);
            }
        }

        File pinFile = new File(dir, "_pins.csv");
        try (FileOutputStream stream = new FileOutputStream(pinFile)) {
            StringBuilder sb = new StringBuilder("TYPE|CARD");
            for (String line : pinColorLines) sb.append('\n').append(line);
            stream.write(sb.toString().getBytes());
        } catch (Exception ignored) {
        }

        File marker = new File(dir, "_DONE.txt");
        try (FileOutputStream stream = new FileOutputStream(marker)) {
            stream.write(("success=" + success + " failed=" + failed + "\n" + failLog).getBytes());
        } catch (Exception ignored) {
        }
        AppLog.d("卡片渲染", "完成 success=" + success + " failed=" + failed);
        stopSelf();
    }

    private ActionCard createCard(android.content.Context context, Task task, Action action) throws Exception {
        ActionInfo info = ActionInfo.getActionInfo(action.getType());
        Constructor<? extends ActionCard> constructor = info.getCardClass().getConstructor(android.content.Context.class, Task.class, Action.class);
        return constructor.newInstance(context, task, action);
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

    // 记录每张卡实际可见针脚的类型与颜色
    private void recordPinColors(ActionInfo info, Action action, ActionCard card) {
        StringBuilder line = new StringBuilder();
        line.append(action.getType().name()).append('|').append(info.getTitle());
        for (Pin pin : collectVisiblePins(card)) {
            PinBase value = pin.getValue();
            if (value == null) continue;
            PinInfo pinInfo = PinInfo.getPinInfo(value.getType(), value.getSubType());
            int color = pinInfo == null ? 0 : pinInfo.getColor(card.getContext());
            String colorName = colorNameOf(color);
            String title = pin.getTitleId() == 0 ? "" : MainApplication.getInstance().getString(pin.getTitleId());
            String direction = pin.isOut() ? "输出" : "输入";
            line.append('|').append(title).append('~').append(direction).append('~').append(value.getType().name()).append('~').append(colorName).append('~').append("可见");
        }
        synchronized (pinColorLines) {
            pinColorLines.add(line.toString());
        }
    }

    private List<Pin> collectVisiblePins(ActionCard card) {
        List<Pin> result = new java.util.ArrayList<>();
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

    private String colorNameOf(int color) {
        if (color == 0) return "无色";
        if (colorNames == null) {
            colorNames = new HashMap<>();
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
}
