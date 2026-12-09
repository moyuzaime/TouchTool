package top.bogey.touch_tool.ui.setting.widget;

import android.content.Context;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.service.display.DisplayProfile;
import top.bogey.touch_tool.utils.DisplayUtil;

// 统一输入弹窗（数字 / 自定义建屏参数）：
// - 内容区 24dp 内边距、字段间距 8dp、Material 描边输入框；
// - 标题 + 输入提示 + 范围校验（错误显示在输入框下方，弹窗不关闭）；
// - 按钮固定「应用 / 取消」，IME 完成等同点应用；自动聚焦并全选，方便直接改值；
// - 提示资源为 0 时不调用 setHint，避免 Resources$NotFoundException（历史崩溃点）。
public final class SettingInputDialog {
    private static final int CONTENT_PADDING_DP = 24;
    private static final int FIELD_GAP_DP = 8;
    private static final int ERROR_GAP_DP = 4;

    private SettingInputDialog() {
    }

    public interface IntSetter {
        void set(int value);
    }

    public interface ProfileSetter {
        void set(DisplayProfile profile);
    }

    // 单值数字弹窗：hintRes 可为 0（不显示提示），不会触发资源异常
    public static void showNumber(Context context, @StringRes int titleRes, int value,
                                  int min, int max, @StringRes int hintRes, IntSetter setter) {
        if (context == null) return;
        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) DisplayUtil.dp2px(context, CONTENT_PADDING_DP);
        int gap = (int) DisplayUtil.dp2px(context, FIELD_GAP_DP);
        container.setPadding(padding, gap, padding, 0);
        Field field = createField(context, hintRes, String.valueOf(value));
        container.addView(field.root);
        settingDialog(context, titleRes, container, new Field[]{field}, dialog -> {
            Integer parsed = validateField(field, min, max);
            if (parsed == null) return;
            setter.set(parsed);
            dialog.dismiss();
        });
    }

    // 单值数字弹窗（无提示文字）
    public static void showNumber(Context context, @StringRes int titleRes, int value,
                                  int min, int max, IntSetter setter) {
        showNumber(context, titleRes, value, min, max, 0, setter);
    }

    // 自定义建屏参数：宽/高/DPI 三个字段，校验范围与 DisplayProfile 一致
    public static void showCustomProfile(Context context, DisplayProfile current, ProfileSetter setter) {
        if (context == null) return;
        DisplayProfile profile = current == null ? DisplayProfile.followMain() : current;
        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) DisplayUtil.dp2px(context, CONTENT_PADDING_DP);
        int gap = (int) DisplayUtil.dp2px(context, FIELD_GAP_DP);
        container.setPadding(padding, gap, padding, 0);

        Field widthField = createField(context, R.string.display_custom_width,
                String.valueOf(profile.getWidth() <= 0 ? 1280 : profile.getWidth()));
        Field heightField = createField(context, R.string.display_custom_height,
                String.valueOf(profile.getHeight() <= 0 ? 720 : profile.getHeight()));
        Field dpiField = createField(context, R.string.display_custom_dpi,
                String.valueOf(profile.getDensityDpi() <= 0 ? 240 : profile.getDensityDpi()));
        container.addView(widthField.root);
        container.addView(withTopMargin(heightField.root, gap));
        container.addView(withTopMargin(dpiField.root, gap));
        Field[] fields = new Field[]{widthField, heightField, dpiField};
        settingDialog(context, R.string.display_custom_title, container, fields, dialog -> {
            Integer width = validateField(widthField,
                    DisplayProfile.MIN_SIZE, DisplayProfile.MAX_SIZE);
            if (width == null) return;
            Integer height = validateField(heightField,
                    DisplayProfile.MIN_SIZE, DisplayProfile.MAX_SIZE);
            if (height == null) return;
            Integer dpi = validateField(dpiField,
                    DisplayProfile.MIN_DPI, DisplayProfile.MAX_DPI);
            if (dpi == null) return;
            setter.set(DisplayProfile.custom(width, height, dpi));
            dialog.dismiss();
        });
    }

    // 统一弹窗骨架：Material 样式、应用/取消按钮、点击应用时先校验再关闭
    private static void settingDialog(Context context, @StringRes int titleRes, View content,
                                      Field[] fields, OnApply onApply) {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(context);
        if (titleRes != 0) builder.setTitle(titleRes);
        AlertDialog dialog = builder
                .setView(content)
                .setPositiveButton(R.string.display_custom_apply, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> {
            android.widget.Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            positive.setOnClickListener(v -> onApply.apply(dialog));
            // 所有字段的 IME 完成都等同点「应用」：统一交互，避免最后一个输入框按回车无反应
            for (Field field : fields) {
                EditText edit = inputOf(field);
                if (edit == null) continue;
                edit.setImeOptions(EditorInfo.IME_ACTION_DONE);
                edit.setOnEditorActionListener((v, actionId, event) -> {
                    if (actionId == EditorInfo.IME_ACTION_DONE
                            || (event != null && event.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER)) {
                        positive.performClick();
                        return true;
                    }
                    return false;
                });
            }
            if (fields.length > 0) {
                Field first = fields[0];
                first.root.postDelayed(() -> focusAndSelect(first), 120);
            }
            // 弹窗显示后再申请软键盘，部分 ROM 在 show 之前设置会被窗口焦点重置
            if (dialog.getWindow() != null) {
                dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            }
        });
        dialog.show();
    }

    private static void focusAndSelect(Field field) {
        EditText edit = inputOf(field);
        if (edit == null) return;
        edit.requestFocus();
        edit.selectAll();
    }

    // 校验并返回整数；非法时在输入框下方显示错误并保持弹窗打开
    @Nullable
    private static Integer validateField(Field field, int min, int max) {
        EditText edit = inputOf(field);
        if (edit == null || edit.getText() == null) return null;
        String text = edit.getText().toString().trim();
        int value;
        try {
            value = Integer.parseInt(text);
        } catch (Throwable e) {
            showError(field, field.layout.getContext().getString(R.string.display_input_integer_error));
            return null;
        }
        if (value < min || value > max) {
            showError(field, field.layout.getContext().getString(
                    R.string.display_input_range_error, min, max));
            return null;
        }
        hideError(field);
        return value;
    }

    private static Field createField(Context context, @StringRes int hintRes, String value) {
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);

        TextInputLayout layout = new TextInputLayout(context);
        layout.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
        // 只有 hintRes 非 0 才设置提示文本：setHint(0) 会抛 Resources$NotFoundException
        if (hintRes != 0) layout.setHint(context.getString(hintRes));
        TextInputEditText edit = new TextInputEditText(layout.getContext());
        edit.setInputType(InputType.TYPE_CLASS_NUMBER);
        edit.setSingleLine(true);
        edit.setText(value);
        edit.setSelection(value.length());
        layout.addView(edit);
        root.addView(layout);

        TextView error = new TextView(context);
        error.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        error.setTypeface(Typeface.DEFAULT);
        error.setTextColor(errorColor(context));
        error.setVisibility(View.GONE);
        error.setPadding((int) DisplayUtil.dp2px(context, ERROR_GAP_DP), 0, 0, 0);
        root.addView(error);

        Field field = new Field(root, layout, error);
        edit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                hideError(field);
            }
        });
        return field;
    }

    private static void showError(Field field, String message) {
        field.error.setText(message);
        field.error.setVisibility(View.VISIBLE);
    }

    private static void hideError(Field field) {
        field.error.setVisibility(View.GONE);
        field.error.setText(null);
    }

    private static int errorColor(Context context) {
        TypedValue value = new TypedValue();
        if (context.getTheme().resolveAttribute(androidx.appcompat.R.attr.colorError, value, true)) {
            return value.data;
        }
        return 0xFFB3261E;
    }

    private static View withTopMargin(View view, int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = margin;
        view.setLayoutParams(params);
        return view;
    }

    @Nullable
    private static EditText inputOf(Field field) {
        // TextInputLayout 会把 EditText 放进内部 inputFrame，不能用直接子 View 判断
        return field == null ? null : field.layout.getEditText();
    }

    private static final class Field {
        final LinearLayout root;
        final TextInputLayout layout;
        final TextView error;

        Field(LinearLayout root, TextInputLayout layout, TextView error) {
            this.root = root;
            this.layout = layout;
            this.error = error;
        }
    }

    private interface OnApply {
        void apply(AlertDialog dialog);
    }
}
