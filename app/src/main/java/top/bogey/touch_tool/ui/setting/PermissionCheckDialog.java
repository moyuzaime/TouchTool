package top.bogey.touch_tool.ui.setting;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.ui.BaseActivity;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.permission.PermissionCheckResult;
import top.bogey.touch_tool.utils.permission.RequiredPermissionChecker;

/**
 * 必要权限自检弹窗：手动触发一次检测，列出未授予项并可逐项跳系统设置。
 * 非阻断：关掉弹窗不影响继续使用，只在应用日志里留一条检测结果。
 */
public class PermissionCheckDialog {

    public static void show(Activity activity) {
        PermissionCheckResult result = RequiredPermissionChecker.check(activity);
        logResult(activity, result);

        if (result.isAllGranted()) {
            Toast.makeText(activity, R.string.permission_check_all_granted, Toast.LENGTH_SHORT).show();
            return;
        }

        List<PermissionCheckResult.Item> missing = result.getMissing();
        // 消息与条目一起放进自定义视图：Material 对话框同时 setMessage 与 setItems 时只渲染消息，列表项不出现
        View content = LayoutInflater.from(activity).inflate(R.layout.dialog_permission_check, null);
        ((TextView) content.findViewById(R.id.message)).setText(
                activity.getString(R.string.permission_check_message, missing.size()));
        LinearLayout itemContainer = content.findViewById(R.id.items);

        AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.permission_check_title)
                .setView(content)
                .setPositiveButton(R.string.close, null)
                .create();

        // 逐项铺进弹窗：点哪一项就跳哪一项的授权页，关掉弹窗继续用
        for (PermissionCheckResult.Item item : missing) {
            View row = LayoutInflater.from(activity).inflate(R.layout.item_permission_check, itemContainer, false);
            ((TextView) row.findViewById(R.id.title)).setText(item.titleRes());
            ((TextView) row.findViewById(R.id.description)).setText(item.descRes());
            row.setOnClickListener(v -> {
                dialog.dismiss();
                openSetting(activity, item.type());
            });
            itemContainer.addView(row);
        }
        dialog.show();
    }

    // 结构化结果落一条应用日志，设置页日志里可回查每次自检的状态码与缺失项
    private static void logResult(Activity activity, PermissionCheckResult result) {
        StringBuilder builder = new StringBuilder();
        builder.append("code=").append(result.getCode())
                .append(" 已授予 ").append(result.grantedCount()).append("/").append(result.getItems().size());
        if (!result.isAllGranted()) {
            builder.append(" 缺少：");
            for (PermissionCheckResult.Item item : result.getMissing()) {
                builder.append(activity.getString(item.titleRes())).append("、");
            }
            builder.setLength(builder.length() - 1);
        }
        AppLog.d(RequiredPermissionChecker.LOG_TAG, builder.toString());
    }

    // 按项跳对应的系统授权页；个别机型没有该页面时退回应用详情页
    private static void openSetting(Activity activity, PermissionCheckResult.Type type) {
        try {
            switch (type) {
                case ACCESSIBILITY -> activity.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                case NOTIFICATION -> openNotification(activity);
                case OVERLAY -> activity.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + activity.getPackageName())));
                case ALL_FILES -> AppUtil.requestAllFilesAccess(activity);
            }
        } catch (Exception e) {
            AppLog.e(RequiredPermissionChecker.LOG_TAG, "跳转授权页失败：" + type, e);
            AppUtil.gotoAppDetailView(activity);
        }
    }

    // 33+ 还没授过通知权限时直接弹系统授权框，其余情况打开本应用的通知设置
    private static void openNotification(Activity activity) {
        boolean runtimeDenied = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED;
        if (runtimeDenied && activity instanceof BaseActivity baseActivity) {
            baseActivity.launchNotification(null);
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            AppUtil.gotoAppDetailView(activity);
            return;
        }
        Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
        intent.putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName());
        activity.startActivity(intent);
    }
}
