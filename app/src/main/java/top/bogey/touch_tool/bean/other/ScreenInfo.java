package top.bogey.touch_tool.bean.other;

import android.graphics.Bitmap;
import android.graphics.Rect;

import java.util.List;

import top.bogey.touch_tool.service.MainAccessibilityService;

public class ScreenInfo {
    private Bitmap screenShot;
    private final List<NodeInfo> rootNodes;

    public ScreenInfo(MainAccessibilityService service) {
        this(service, null);
    }

    // 选择器可以跨帧保留截图，不能直接保存缓存位图或回收外部传入的历史节点图。
    public ScreenInfo(MainAccessibilityService service, Rect area) {
        screenShot = area == null ? service.tryGetScreenShot() : service.tryGetScreenShot(area);
        rootNodes = NodeInfo.getWindows();
    }

    public Bitmap getScreenShot() {
        return screenShot;
    }

    public void setScreenShot(Bitmap screenShot) {
        this.screenShot = screenShot;
    }

    public List<NodeInfo> getRootNodes() {
        return rootNodes;
    }
}
