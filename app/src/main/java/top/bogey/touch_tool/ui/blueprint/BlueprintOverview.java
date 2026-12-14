package top.bogey.touch_tool.ui.blueprint;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Picture;
import android.graphics.Point;
import android.graphics.PointF;
import android.graphics.RectF;
import android.graphics.RenderNode;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import androidx.appcompat.content.res.AppCompatResources;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionInfo;
import top.bogey.touch_tool.bean.action.normal.ShowTextAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.AlwaysShowPin;
import top.bogey.touch_tool.bean.pin.special_pin.NotShowPin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.ThreadUtil;

/** 全图总览。按内容坐标记录绘制命令，平移时只更新矩阵并裁掉离屏分区。 */
final class BlueprintOverview {
    private static final int TILE_GRIDS = 128;
    private static final int BITMAP_BUDGET = 32 * 1024 * 1024;
    private static final int MAX_TILE_PIXELS = 1024;

    private final Context context;
    private final Runnable redraw;
    private final float grid;
    private final int surface, header, outline, text, link, pinColor;
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tilePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final RectF bounds = new RectF();
    private final RectF viewport = new RectF();
    private final Map<Integer, Drawable> icons = new HashMap<>();
    private final Map<String, Card> cardsById = new LinkedHashMap<>();
    private final Map<Long, Tile> cards = new LinkedHashMap<>();
    private final Map<Long, Tile> notes = new LinkedHashMap<>();
    private final Map<Long, Tile> wires = new LinkedHashMap<>();
    private final LinkedHashMap<Tile, Bitmap> bitmaps = new LinkedHashMap<>(32, 0.75f, true);
    private int bitmapBytes;
    private int rasterJobs;
    private int generation;
    private boolean dirty = true;

    BlueprintOverview(Context context, float grid, Runnable redraw) {
        this.context = context;
        this.grid = grid;
        this.redraw = redraw;
        BlueprintCardColors colors = BlueprintCardColors.resolve(context);
        surface = colors.surface();
        header = color(com.google.android.material.R.attr.colorSecondaryContainer);
        outline = colors.stroke();
        text = color(com.google.android.material.R.attr.colorOnSurface);
        link = color(com.google.android.material.R.attr.colorOnSurfaceVariant);
        pinColor = colors.primary();
    }

    private int color(int attr) {
        return DisplayUtil.getAttrColor(context, attr);
    }

    void invalidate() {
        dirty = true;
    }

    void clear() {
        dirty = true;
        generation++;
        bitmaps.clear();
        bitmapBytes = 0;
        bounds.setEmpty();
        cardsById.clear();
        cards.clear();
        notes.clear();
        wires.clear();
    }

    RectF bounds(Task task, List<Action> actions) {
        update(task, actions);
        return bounds;
    }

    // 逆序命中，普通卡片绘制在文字备注卡片上方。
    Action find(Task task, List<Action> actions, float x, float y) {
        update(task, actions);
        Action hit = null;
        for (Card card : cardsById.values()) {
            if (card.area.contains(x, y) && (hit == null || !(card.action instanceof ShowTextAction))) {
                hit = card.action;
            }
        }
        return hit;
    }

    void draw(Canvas canvas, Task task, List<Action> actions, float x, float y, float scale,
              int width, int height) {
        update(task, actions);
        viewport.set(-x / scale, -y / scale, (width - x) / scale, (height - y) / scale);
        canvas.save();
        canvas.translate(x, y);
        canvas.scale(scale, scale);
        drawVisible(canvas, wires, scale);
        drawVisible(canvas, notes, scale);
        drawVisible(canvas, cards, scale);
        canvas.restore();
    }

    private void drawVisible(Canvas canvas, Map<Long, Tile> tiles, float scale) {
        for (Tile tile : tiles.values()) {
            if (RectF.intersects(tile.area, viewport)) tile.draw(canvas, scale);
        }
    }

    // 总览稳定后优先搬运位图。每次只排两个可见分区，旧任务的结果直接丢弃。
    private void requestRaster(Tile tile, float scale) {
        if (tile.rasterPending || tile.rasterFailed || rasterJobs >= 2) return;
        float rasterScale = (float) Math.ceil(108f * scale) / 100f;
        int width = (int) Math.ceil(tile.recordedArea.width() * rasterScale);
        int height = (int) Math.ceil(tile.recordedArea.height() * rasterScale);
        if (width < 1 || height < 1 || width > MAX_TILE_PIXELS || height > MAX_TILE_PIXELS) return;
        Picture commands = tile.picture;
        int epoch = generation;
        tile.rasterPending = true;
        rasterJobs++;
        try {
            ThreadUtil.getExecutorService().execute(() -> {
                Bitmap result = null;
                try {
                    Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                    Canvas canvas = new Canvas(bitmap);
                    canvas.scale((float) width / commands.getWidth(), (float) height / commands.getHeight());
                    canvas.drawPicture(commands);
                    result = bitmap;
                } catch (RuntimeException | OutOfMemoryError error) {
                    AppLog.e("BlueprintOverview", "总览分区缓存未生成", error);
                } finally {
                    Bitmap rendered = result;
                    main.post(() -> {
                        rasterJobs--;
                        tile.rasterPending = false;
                        tile.rasterFailed = rendered == null;
                        if (epoch == generation && rendered != null) cacheRaster(tile, rendered, rasterScale);
                        redraw.run();
                    });
                }
            });
        } catch (RejectedExecutionException e) {
            tile.rasterPending = false;
            rasterJobs--;
        }
    }

    private void cacheRaster(Tile tile, Bitmap bitmap, float scale) {
        Bitmap previous = bitmaps.put(tile, bitmap);
        tile.rasterScale = scale;
        tile.node = null;
        bitmapBytes += bitmap.getAllocationByteCount();
        if (previous != null) bitmapBytes -= previous.getAllocationByteCount();
        var iterator = bitmaps.values().iterator();
        while (bitmapBytes > BITMAP_BUDGET && iterator.hasNext()) {
            bitmapBytes -= iterator.next().getAllocationByteCount();
            iterator.remove();
        }
    }

    private void update(Task task, List<Action> actions) {
        if (!dirty) return;
        clear();
        dirty = false;
        for (Action action : actions) {
            if (action == null || action.getPos() == null) continue;
            Card card = createCard(task, action);
            cardsById.put(action.getId(), card);
            bounds.union(card.area);
            Tile tile = tileAt(action instanceof ShowTextAction ? notes : cards, card.area.left, card.area.top);
            tile.area.union(card.area);
            tile.members.add(card);
        }
        for (Card card : cardsById.values()) {
            for (Slot from : card.slots.values()) {
                if (!from.pin.isOut() || !from.pin.isLinked()) continue;
                for (Map.Entry<String, String> edge : from.pin.getLinks().entrySet()) {
                    Card target = cardsById.get(edge.getValue());
                    Slot to = target == null ? null : target.slots.get(edge.getKey());
                    if (to == null) continue;
                    Tile tile = tileAt(wires, from.center.x, from.center.y);
                    tile.addWire(CardLayoutHelper.calculateLinkPath(grid, from.center, to.center, from.pin.isVertical()), grid);
                }
            }
        }
    }

    private Card createCard(Task task, Action action) {
        Card card = new Card(action);
        List<Pin> left = new ArrayList<>(), right = new ArrayList<>();
        List<Pin> top = new ArrayList<>(), bottom = new ArrayList<>();
        for (Pin pin : action.getPins()) {
            if (pin == null || !visible(task, action, pin)) continue;
            if (pin.isVertical()) (pin.isOut() ? bottom : top).add(pin);
            else (pin.isOut() ? right : left).add(pin);
        }
        boolean note = action instanceof ShowTextAction;
        String description = action.getDescription();
        float rowStart = description == null || description.isBlank() ? 3.6f : 4.8f;
        float width = 23f * grid;
        float height = (rowStart + 0.8f + Math.max(1, Math.max(left.size(), right.size())) * 1.5f) * grid;
        long measured = ActionCard.measuredSizeOf(action.getId());
        if (measured != 0) {
            width = measured >>> 32;
            height = (int) measured;
        }
        Point size = note ? ((ShowTextAction) action).getSize() : null;
        if (size != null && size.x > 0 && size.y > 0) {
            width = size.x * grid;
            height = size.y * grid;
        }
        Point pos = action.getPos();
        float x = pos.x * grid, y = pos.y * grid;
        card.area.set(x, y, x + Math.max(width, grid), y + Math.max(height, grid));
        card.rowStart = Math.min(rowStart * grid, height * 0.7f);
        addSlots(card, left, false, false);
        addSlots(card, right, false, true);
        addSlots(card, top, true, false);
        addSlots(card, bottom, true, true);
        return card;
    }

    private static boolean visible(Task task, Action action, Pin pin) {
        if (pin instanceof AlwaysShowPin) return true;
        return !(pin instanceof NotShowPin) && pin.showAble(task)
                && (pin.isLinked() || action.getExpandType() == Action.ExpandType.FULL
                || (action.getExpandType() == Action.ExpandType.HALF && !pin.isHide()));
    }

    private void addSlots(Card card, List<Pin> pins, boolean vertical, boolean output) {
        RectF area = card.area;
        float bodyHeight = Math.max(0f, area.height() - card.rowStart - grid * 0.5f);
        for (int i = 0; i < pins.size(); i++) {
            float x = vertical ? area.left + area.width() * (i + 1) / (pins.size() + 1)
                    : output ? area.right - grid * 0.45f : area.left + grid * 0.45f;
            float y = vertical ? output ? area.bottom : area.top
                    : area.top + card.rowStart + Math.min(grid * 1.5f, bodyHeight / pins.size()) * (i + 0.5f);
            Pin pin = pins.get(i);
            card.slots.put(pin.getId(), new Slot(pin, new PointF(x, y)));
        }
    }

    private Tile tileAt(Map<Long, Tile> tiles, float x, float y) {
        int col = (int) Math.floor(x / (grid * TILE_GRIDS));
        int row = (int) Math.floor(y / (grid * TILE_GRIDS));
        long key = ((long) col << 32) | (row & 0xffffffffL);
        return tiles.computeIfAbsent(key, ignored -> new Tile());
    }

    private void drawCard(Canvas canvas, Card card) {
        RectF area = card.area;
        Action action = card.action;
        canvas.save();
        canvas.clipRect(area);
        ink.setColor(surface);
        canvas.drawRoundRect(area, grid * 0.72f, grid * 0.72f, ink);
        ink.setColor(outline);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(grid * 0.18f);
        canvas.drawRoundRect(area, grid * 0.72f, grid * 0.72f, ink);
        ink.setStyle(Paint.Style.FILL);
        ActionInfo info = ActionInfo.getActionInfo(action.getType());
        if (info != null && !(action instanceof ShowTextAction)) {
            Drawable icon = icons.computeIfAbsent(info.getIcon(), id -> {
                Drawable drawable = AppCompatResources.getDrawable(context, id);
                if (drawable != null) {
                    drawable = drawable.mutate();
                    drawable.setTint(pinColor);
                    drawable.setBounds(0, 0, (int) (grid * 1.25f), (int) (grid * 1.25f));
                }
                return drawable;
            });
            if (icon != null) {
                canvas.save();
                canvas.translate(area.left + grid * 0.75f, area.top + grid * 0.65f);
                icon.draw(canvas);
                canvas.restore();
            }
        }
        drawText(canvas, action.getTitle(), area.left + grid * 2.5f, area.top + grid * 1.7f,
                area.width() - grid * 3, grid * 1.12f, pinColor);
        drawText(canvas, action.getDescription(), area.left + grid, area.top + grid * 3.15f,
                area.width() - grid * 2, grid * 0.92f);
        for (Slot slot : card.slots.values()) drawPin(canvas, area, slot);
        canvas.restore();
    }

    private void drawPin(Canvas canvas, RectF area, Slot slot) {
        Pin pin = slot.pin;
        float x = slot.center.x, y = slot.center.y;
        ink.setColor(pin.isVertical() ? text : pinColor);
        canvas.drawCircle(x, y, grid * 0.36f, ink);
        if (pin.isVertical()) return;
        float labelWidth = area.width() * 0.32f;
        float labelX = pin.isOut() ? area.right - labelWidth - grid : area.left + grid;
        drawText(canvas, pin.getTitle(), labelX, y + grid * 0.3f, labelWidth, grid * 0.87f);
        String value = labelValue(pin.getValue());
        if (!pin.isOut() && !pin.isLinked() && value != null) {
            float left = labelX + labelWidth, right = area.right - grid;
            if (left >= right) return;
            ink.setColor(header);
            canvas.drawRoundRect(left, y - grid * 0.58f, right, y + grid * 0.58f,
                    grid * 0.5f, grid * 0.5f, ink);
            drawText(canvas, value, left + grid * 0.35f, y + grid * 0.3f,
                    right - left - grid * 0.7f, grid * 0.84f);
        }
    }

    private static String labelValue(PinBase value) {
        if (value instanceof PinString string) return string.getValue();
        if (value instanceof PinNumber<?> || value instanceof PinBoolean || value instanceof PinValueArea) {
            return value.toString();
        }
        return null;
    }

    private void drawText(Canvas canvas, String value, float x, float baseline, float width, float size) {
        drawText(canvas, value, x, baseline, width, size, text);
    }

    // 标题用主色，针脚和说明保留表面前景色。
    private void drawText(Canvas canvas, String value, float x, float baseline, float width, float size, int color) {
        if (value == null || value.isEmpty() || width <= 0f) return;
        int end = Math.min(value.length(), 180);
        int newline = value.indexOf('\n');
        if (newline >= 0) end = Math.min(end, newline);
        ink.setColor(color);
        ink.setTextSize(size);
        int count = ink.breakText(value, 0, end, true, width, null);
        if (count > 0 && Character.isHighSurrogate(value.charAt(count - 1))) count--;
        if (count > 0) canvas.drawText(value, 0, count, x, baseline, ink);
    }

    private static final class Card {
        final Action action;
        final RectF area = new RectF();
        final Map<String, Slot> slots = new LinkedHashMap<>();
        float rowStart;

        Card(Action action) {
            this.action = action;
        }
    }

    private record Slot(Pin pin, PointF center) {}

    private final class Tile {
        final RectF area = new RectF();
        final RectF recordedArea = new RectF();
        final List<Card> members = new ArrayList<>();
        Path path;
        RenderNode node;
        Picture picture;
        boolean rasterPending;
        boolean rasterFailed;
        float rasterScale;

        void addWire(Path line, float margin) {
            if (path == null) path = new Path();
            path.addPath(line);
            RectF extent = new RectF();
            line.computeBounds(extent, true);
            extent.inset(-margin, -margin);
            area.union(extent);
        }

        // 位图备妥前用相同的矢量命令填满分区，拖动露出新区域时画面始终连续。
        void draw(Canvas target, float scale) {
            if (picture == null) {
                recordedArea.set((float) Math.floor(area.left - grid), (float) Math.floor(area.top - grid),
                        (float) Math.ceil(area.right + grid), (float) Math.ceil(area.bottom + grid));
                picture = new Picture();
                Canvas recording = picture.beginRecording((int) recordedArea.width(), (int) recordedArea.height());
                recording.translate(-recordedArea.left, -recordedArea.top);
                record(recording);
                picture.endRecording();
            }
            Bitmap bitmap = bitmaps.get(this);
            if (bitmap == null || rasterScale < scale * 0.95f) requestRaster(this, scale);
            if (bitmap != null) {
                target.drawBitmap(bitmap, null, recordedArea, tilePaint);
                return;
            }
            if (Build.VERSION.SDK_INT >= 29 && target.isHardwareAccelerated()) {
                if (node == null) {
                    node = new RenderNode("Blueprint overview");
                    node.setClipToBounds(false);
                    node.setPosition((int) recordedArea.left, (int) recordedArea.top,
                            (int) recordedArea.right, (int) recordedArea.bottom);
                    Canvas recording = node.beginRecording();
                    recording.drawPicture(picture);
                    node.endRecording();
                }
                target.drawRenderNode(node);
            } else {
                target.drawPicture(picture, recordedArea);
            }
        }

        void record(Canvas canvas) {
            if (path != null) {
                ink.setColor(link);
                ink.setStyle(Paint.Style.STROKE);
                ink.setStrokeWidth(grid * 0.26f);
                canvas.drawPath(path, ink);
                ink.setStyle(Paint.Style.FILL);
            }
            for (Card card : members) drawCard(canvas, card);
        }
    }
}
