package top.bogey.touch_tool.ui.display;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textview.MaterialTextView;

import java.util.ArrayList;
import java.util.function.Consumer;

import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.service.display.DisplayProfile;
import top.bogey.touch_tool.ui.setting.widget.SettingInputDialog;
import top.bogey.touch_tool.utils.DisplayUtil;

// 管理中心与选择弹窗共用的 Material 控件，颜色随当前主题变化。
final class ScreenUi {
    final Context context;
    final int primary;
    final int muted;
    final int surface;
    final int accent;
    final int onAccent;
    final int error;

    ScreenUi(Context context) {
        this.context = context;
        primary = color(androidx.appcompat.R.attr.colorPrimary);
        muted = color(com.google.android.material.R.attr.colorOnSurfaceVariant);
        surface = color(com.google.android.material.R.attr.colorSurfaceContainer);
        accent = color(com.google.android.material.R.attr.colorSecondaryContainer);
        onAccent = color(com.google.android.material.R.attr.colorOnSecondaryContainer);
        error = color(androidx.appcompat.R.attr.colorError);
    }

    int color(int attr) { return DisplayUtil.getAttrColor(context, attr); }
    int dp(int n) { return (int) DisplayUtil.dp2px(context, n); }

    // 顶栏使用当前主题的图标色，独立着色以免影响其他位置的同一资源。
    Drawable toolbarIcon(@androidx.annotation.DrawableRes int icon) {
        Drawable drawable = context.getDrawable(icon).mutate();
        drawable.setTint(color(androidx.appcompat.R.attr.colorControlNormal));
        return drawable;
    }

    LinearLayout column(int padding) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(padding), 0, dp(padding), 0);
        return box;
    }

    LinearLayout row(LinearLayout root) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBaselineAligned(false);
        root.addView(row, -1, -2);
        return row;
    }

    ScrollView scroll(View child) {
        ScrollView view = new ScrollView(context);
        view.addView(child, -1, -2);
        return view;
    }

    LinearLayout card(LinearLayout root, boolean emphasized) {
        MaterialCardView card = new MaterialCardView(context);
        card.setRadius(dp(22));
        card.setCardElevation(0);
        card.setStrokeWidth(0);
        card.setCardBackgroundColor(emphasized ? accent : surface);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(10);
        root.addView(card, params);
        LinearLayout box = column(14);
        box.setPadding(dp(14), dp(10), dp(14), dp(10));
        card.addView(box, -1, -2);
        return box;
    }

    TextView text(LinearLayout root, String title, int size, int tint) {
        TextView label = new MaterialTextView(context);
        label.setText(title);
        label.setTextSize(size);
        label.setTextColor(tint);
        label.setPadding(0, dp(3), 0, dp(3));
        if (size >= 16) label.setTypeface(Typeface.DEFAULT_BOLD);
        if (root.getOrientation() == LinearLayout.HORIZONTAL) weight(root, label);
        else root.addView(label, -1, -2);
        return label;
    }

    void weight(LinearLayout root, View child) {
        root.addView(child, new LinearLayout.LayoutParams(0, -2, 1));
    }

    void section(LinearLayout root, String title) {
        text(root, title, 14, primary).setPadding(dp(6), dp(12), 0, dp(8));
    }

    MaterialButton button(LinearLayout root, String label, boolean filled, Runnable click) {
        MaterialButton view = new MaterialButton(context, null, filled
                ? com.google.android.material.R.attr.materialButtonStyle
                : com.google.android.material.R.attr.materialButtonOutlinedStyle);
        view.setText(label);
        view.setAllCaps(false);
        view.setTextSize(14);
        view.setMinimumWidth(0);
        view.setMinWidth(0);
        view.setMinHeight(dp(48));
        view.setPadding(dp(6), dp(6), dp(6), dp(6));
        view.setOnClickListener(v -> click.run());
        if (root.getOrientation() == LinearLayout.HORIZONTAL) {
            var params = new LinearLayout.LayoutParams(0, -2, 1);
            if (root.getChildCount() > 0) params.setMarginStart(dp(6));
            root.addView(view, params);
        } else root.addView(view, -1, -2);
        return view;
    }

    // 设置行和长文本按钮整行响应，避免窄屏截断。
    TextView option(LinearLayout box, String label, Runnable action) {
        TextView text = text(box, label, 15, primary);
        text.setGravity(Gravity.CENTER_VERTICAL);
        text.setMinHeight(dp(48));
        text.setPadding(dp(6), dp(8), dp(6), dp(8));
        android.util.TypedValue value = new android.util.TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, value, true);
        text.setBackgroundResource(value.resourceId);
        text.setOnClickListener(v -> action.run());
        return text;
    }

    MaterialSwitch toggle(LinearLayout root, String text, boolean checked) {
        MaterialSwitch view = new MaterialSwitch(context);
        view.setText(text);
        view.setChecked(checked);
        view.setMinHeight(dp(48));
        root.addView(view, -1, -2);
        return view;
    }

    void toast(String message) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show();
    }

    void confirm(String title, String message, String ok, Runnable onOk) {
        var dialog = new MaterialAlertDialogBuilder(context).setTitle(title).setMessage(message)
                .setNegativeButton("取消", null).setPositiveButton(ok, (d, w) -> onOk.run()).show();
        dialog.getButton(-1).setTextColor(error);
    }

    void choose(String title, String[] values, int selected, java.util.function.IntConsumer callback) {
        new MaterialAlertDialogBuilder(context).setTitle(title)
                .setSingleChoiceItems(values, selected, (dialog, index) -> {
                    dialog.dismiss();
                    callback.accept(index);
                }).setNegativeButton("取消", null).show();
    }

    // 与旧版任务共用预设及自定义输入校验，空字符串保留跟随全局语义。
    void profile(String json, Consumer<String> callback) {
        ArrayList<String> items = new ArrayList<>();
        items.add("跟随全局 · " + DisplayProfile.fromJson(SettingSaver.TASK_DISPLAY_PROFILE.get()).label());
        items.add("跟随主屏");
        for (var preset : DisplayProfile.PRESETS) items.add(preset.label());
        items.add("自定义");
        DisplayProfile current = DisplayProfile.fromJson(json);
        int selected = json.isEmpty() ? 0 : current.isFollowMain() ? 1 :
                current.getMode() == DisplayProfile.MODE_CUSTOM ? items.size() - 1 : items.indexOf(current.label());
        choose("建屏参数", items.toArray(new String[0]), selected, index -> {
            if (index == 0) callback.accept("");
            else if (index == 1) callback.accept(DisplayProfile.followMain().toJson());
            else if (index == items.size() - 1) SettingInputDialog.showCustomProfile(context, current,
                    profile -> callback.accept(profile.toJson()));
            else callback.accept(DisplayProfile.preset(index - 2).toJson());
        });
    }
}
