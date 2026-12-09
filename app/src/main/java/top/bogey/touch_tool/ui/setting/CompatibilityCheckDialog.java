package top.bogey.touch_tool.ui.setting;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.widget.Toast;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.selfcheck.CompatibilityCheck;

// 兼容性自检对话框：后台逐项检查，输出结构化 JSON（E4），可复制或一键应用建议的 flags 预设。
// 按钮在创建时就挂好（部分新系统在 show 之后 setButton 不生效），报告文本通过原子引用回传。
public final class CompatibilityCheckDialog {
    private CompatibilityCheckDialog() {
    }

    public static void show(Activity activity) {
        AtomicReference<String> reportText = new AtomicReference<>();
        AtomicInteger suggestedPreset = new AtomicInteger(Integer.MIN_VALUE);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.compatibility_check)
                .setMessage(R.string.compatibility_check_running)
                .setPositiveButton(R.string.compatibility_check_copy, (d, which) -> {
                    String text = reportText.get();
                    if (text == null) {
                        Toast.makeText(activity, R.string.compatibility_check_running, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                    clipboard.setPrimaryClip(ClipData.newPlainText("TouchTool self-check", text));
                    Toast.makeText(activity, R.string.copy_tips, Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton(R.string.display_apply_suggested, (d, which) -> {
                    int suggested = suggestedPreset.get();
                    if (suggested == Integer.MIN_VALUE) {
                        Toast.makeText(activity, R.string.compatibility_check_running, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (suggested == SettingSaver.TASK_DISPLAY_FLAGS_PRESET.get()) {
                        Toast.makeText(activity, R.string.display_flags_reset_done, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    SettingSaver.TASK_DISPLAY_FLAGS_PRESET.set(suggested);
                    Toast.makeText(activity, R.string.display_flags_reset_done, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.close, null)
                .create();
        dialog.show();
        ThreadUtil.execute(() -> {
            CompatibilityCheck.Report report = CompatibilityCheck.run();
            String text = report.toJson();
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                reportText.set(text);
                suggestedPreset.set(report.suggestedFlagsPreset);
                dialog.setMessage(text);
            });
        });
    }
}
