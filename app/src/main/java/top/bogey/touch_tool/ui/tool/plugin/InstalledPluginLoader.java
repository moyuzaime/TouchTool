package top.bogey.touch_tool.ui.tool.plugin;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import top.bogey.touch_tool.utils.AppLog;

// 已安装插件的数据来源：声明了 OCR 插件服务动作的应用。
// 动作名与清单 <queries> 保持一致，同包多个服务只保留一个应用条目。
public class InstalledPluginLoader {
    public static final String ACTION_OCR_SERVICE = "top.bogey.ocr.OcrService";

    public static List<ApplicationInfo> load(Context context) {
        PackageManager packageManager = context.getPackageManager();
        Intent intent = new Intent(ACTION_OCR_SERVICE);
        List<ResolveInfo> resolveInfos;
        try {
            resolveInfos = packageManager.queryIntentServices(intent, PackageManager.MATCH_ALL);
        } catch (Exception e) {
            // 个别 ROM 可能因包可见性限制拒绝查询，退回空列表由页面显示空态
            AppLog.e(e);
            return Collections.emptyList();
        }

        Map<String, ApplicationInfo> pluginMap = new LinkedHashMap<>();
        for (ResolveInfo resolveInfo : resolveInfos) {
            ServiceInfo serviceInfo = resolveInfo.serviceInfo;
            if (serviceInfo == null || serviceInfo.applicationInfo == null) continue;
            ApplicationInfo applicationInfo = serviceInfo.applicationInfo;
            if (applicationInfo.packageName == null) continue;
            pluginMap.putIfAbsent(applicationInfo.packageName, applicationInfo);
        }

        List<ApplicationInfo> plugins = new ArrayList<>(pluginMap.values());
        Collator collator = Collator.getInstance();
        plugins.sort((left, right) -> collator.compare(
                left.loadLabel(packageManager).toString(),
                right.loadLabel(packageManager).toString()));
        return plugins;
    }
}
