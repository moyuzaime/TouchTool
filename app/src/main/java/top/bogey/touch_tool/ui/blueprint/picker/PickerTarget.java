package top.bogey.touch_tool.ui.blueprint.picker;

import android.graphics.Rect;
import android.graphics.Bitmap;

import java.util.List;
import java.util.Objects;

import top.bogey.touch_tool.bean.save.model.ModelResult;
import top.bogey.touch_tool.utils.MatchResult;

// 视觉目标没有节点 ID。不保留整屏截图。
record PickerTarget(Rect area, ModelResult text, MatchResult image, Bitmap preview) {
    PickerTarget(Rect area, ModelResult text, MatchResult image) {
        this(area, text, image, null);
    }

    // 只在手动多目标测试中保存小图，限制总像素和分配次数。实时识别不持有位图。
    static List<PickerTarget> previews(Bitmap screen, List<PickerTarget> hits) {
        if (hits.size() < 2 || hits.size() > 100) return hits;
        float scale = Math.min(2f, (float) Math.sqrt(500000.0 / hits.size() / (112 * 76)));
        Rect bounds = new Rect(0, 0, screen.getWidth(), screen.getHeight());
        return hits.stream().map(hit -> new PickerTarget(hit.area, hit.text, hit.image,
                ImagePreviewResult.thumbnail(screen, bounds, hit.area, scale))).toList();
    }

    static List<PickerTarget> images(List<MatchResult> hits) {
        return hits.stream().map(hit -> new PickerTarget(new Rect(hit.area), null, hit)).toList();
    }

    // 按中心距离关联重叠目标，避免分数顺序变化后试点错位。文字还需逐行核对内容。
    static int locate(List<PickerTarget> hits, PickerTarget previous) {
        if (previous == null) return hits.isEmpty() ? -1 : 0;
        Rect from = previous.area;
        if (from == null) return -1;
        int best = -1;
        double distance = Double.MAX_VALUE;
        for (int i = 0; i < hits.size(); i++) {
            PickerTarget hit = hits.get(i);
            Rect to = hit.area;
            if (to == null || !Rect.intersects(from, to)) continue;
            if (previous.text != null && (hit.text == null || !Objects.equals(previous.text.getText(), hit.text.getText()))) continue;
            double d = Math.hypot(to.exactCenterX() - from.exactCenterX(), to.exactCenterY() - from.exactCenterY());
            if (d < distance) {
                distance = d;
                best = i;
            }
        }
        return best;
    }
}
