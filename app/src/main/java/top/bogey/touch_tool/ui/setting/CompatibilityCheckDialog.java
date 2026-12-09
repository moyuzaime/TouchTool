package top.bogey.touch_tool.ui.setting;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.selfcheck.CompatibilityCheck;

// 兼容性自检对话框：后台逐项检查，输出结构化 JSON（E4），可复制或一键应用建议的 flags 预设。
// 报告放在固定高度的可滚动文本区里，按钮固定在底部，避免长 JSON 把按钮挤出屏幕。
public final class CompatibilityCheckDialog {
    private CompatibilityCheckDialog() {
    }

    public static void show(Activity activity) {
        AtomicReference<String> reportText = new AtomicReference<>();
        AtomicInteger suggestedPreset = new AtomicInteger(Integer.MIN_VALUE);

        int padding = (int) DisplayUtil.dp2px(activity, 20);
        TextView reportView = new TextView(activity);
        reportView.setText(R.string.compatibility_check_running);
        reportView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        reportView.setTypeface(Typeface.MONOSPACE);
        reportView.setTextIsSelectable(true);
        reportView.setPadding(padding, padding, padding, padding);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(reportView);

        AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.compatibility_check)
                .setView(scroll)
                .setPositiveButton(R.string.compatibility_check_copy_short, (d, which) -> {
                    String text = reportText.get();
                    if (text == null) {
                        Toast.makeText(activity, R.string.compatibility_check_running, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                    clipboard.setPrimaryClip(ClipData.newPlainText("TouchTool self-check", text));
                    Toast.makeText(activity, R.string.copy_tips, Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton(R.string.display_apply_suggested_short, (d, which) -> {
                    int suggested = suggestedPreset.get();
                    if (suggested == Integer.MIN_VALUE) {
                        Toast.makeText(activity, R.string.compatibility_check_running, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (suggested != SettingSaver.TASK_DISPLAY_FLAGS_PRESET.get()) {
                        SettingSaver.TASK_DISPLAY_FLAGS_PRESET.set(suggested);
                    }
                    Toast.makeText(activity, R.string.display_flags_reset_done, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.close, null)
                .create();
        dialog.show();

        int maxHeight = (int) (activity.getResources().getDisplayMetrics().heightPixels * 0.55f);
        ThreadUtil.execute(() -> {
            CompatibilityCheck.Report report = CompatibilityCheck.run();
            String text = report.toJson();
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                reportText.set(text);
                suggestedPreset.set(report.suggestedFlagsPreset);
                reportView.setText(text);
                ViewGroup.LayoutParams params = scroll.getLayoutParams();
                params.height = maxHeight;
                scroll.setLayoutParams(params);
            });
        });
    }
}
