package top.bogey.touch_tool.ui.setting.widget;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.utils.AppLog;

// 窗口化选应用列表：图标 + 应用名 + 包名，ListView 复用行
public class WindowAppPickerAdapter extends BaseAdapter {
    private final Context context;
    private final PackageManager packageManager;
    private final List<PackageInfo> apps;

    public WindowAppPickerAdapter(Context context, List<PackageInfo> apps) {
        this.context = context;
        this.packageManager = context.getPackageManager();
        this.apps = apps;
    }

    @Override
    public int getCount() {
        return apps.size();
    }

    @Override
    public PackageInfo getItem(int position) {
        return apps.get(position);
    }

    @Override
    public long getItemId(int position) {
        return apps.get(position).packageName.hashCode();
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        ViewHolder holder;
        if (convertView == null) {
            convertView = LayoutInflater.from(context).inflate(R.layout.item_window_app, parent, false);
            holder = new ViewHolder(convertView);
            convertView.setTag(holder);
        } else {
            holder = (ViewHolder) convertView.getTag();
        }
        holder.bind(getItem(position));
        return convertView;
    }

    private final class ViewHolder {
        private final ImageView icon;
        private final TextView name;
        private final TextView packageName;

        ViewHolder(View view) {
            icon = view.findViewById(R.id.windowAppIcon);
            name = view.findViewById(R.id.windowAppName);
            packageName = view.findViewById(R.id.windowAppPackage);
        }

        void bind(PackageInfo info) {
            if (info == null) return;
            String label = info.packageName;
            if (info.applicationInfo != null) {
                try {
                    label = info.applicationInfo.loadLabel(packageManager).toString();
                } catch (Throwable e) {
                    AppLog.e("窗口化", "读取应用名失败：" + info.packageName, e);
                }
            }
            name.setText(label);
            packageName.setText(info.packageName);
            try {
                icon.setImageDrawable(packageManager.getApplicationIcon(info.packageName));
            } catch (Throwable e) {
                icon.setImageResource(android.R.drawable.sym_def_app_icon);
            }
            icon.setContentDescription(label);
        }
    }
}
