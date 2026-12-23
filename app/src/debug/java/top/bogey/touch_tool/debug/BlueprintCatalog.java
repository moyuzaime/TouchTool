package top.bogey.touch_tool.debug;

import android.view.View;

import com.github.promeg.pinyinhelper.Pinyin;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.LinkedHashMap;
import java.util.Map;

import top.bogey.touch_tool.bean.action.*;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.pin.*;
import top.bogey.touch_tool.bean.pin.pin_objects.*;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.special_pin.*;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;

/** 只从文档服务创建的临时卡取结构和尺寸，不访问本地任务和用户变量。 */
final class BlueprintCatalog {
    private final JSONArray cards = new JSONArray();
    private final Map<String, PinBase> types = new LinkedHashMap<>();

    // 使用原版类型判断，保留方向和子类型差异。
    String export() throws JSONException {
        JSONObject links = new JSONObject();
        for (var entry : types.entrySet()) {
            JSONArray targets = new JSONArray();
            for (var target : types.entrySet()) {
                if (entry.getValue().linkToAble(target.getValue()) || target.getValue().linkFromAble(entry.getValue()))
                    targets.put(target.getKey());
            }
            links.put(entry.getKey(), targets);
        }
        JSONArray groups = new JSONArray();
        for (var group : ActionMap.ActionGroupType.values()) {
            JSONArray items = new JSONArray();
            for (ActionType type : ActionMap.getTypes(group)) items.put(type.name());
            groups.put(new JSONObject().put("title", group.getName()).put("items", items));
        }
        return new JSONObject().put("groups", groups).put("cards", cards).put("links", links).toString();
    }

    // 以卡片为原点，记录控件布局后的矩形。单位为 320 dpi 下的像素。
    private JSONArray bounds(ActionCard card, View child) {
        JSONArray result = new JSONArray();
        if (child == null || child.getVisibility() != View.VISIBLE || child.getWidth() == 0) return result;
        int x = 0, y = 0;
        for (View v = child; v != card;) {
            if (v.getVisibility() != View.VISIBLE || !(v.getParent() instanceof View parent)) return result;
            x += v.getLeft() - parent.getScrollX();
            y += v.getTop() - parent.getScrollY();
            v = parent;
        }
        return result.put(x).put(y).put(child.getWidth()).put(child.getHeight());
    }

    private JSONObject pin(Task task, Pin pin, ActionCard card, PinView view) throws JSONException {
        PinBase v = pin.getValue();
        PinInfo info = PinInfo.getPinInfo(v);
        String type = v.getClass().getSimpleName() + "/" + v.getType() + "/" + v.getSubType();
        types.putIfAbsent(type, v);
        JSONObject item = new JSONObject().put("type", type).put("title", pin.getTitle() == null ? "" : pin.getTitle())
                .put("out", pin.isOut()).put("vertical", pin.isVertical()).put("dynamic", pin.isDynamic())
                .put("hidden", pin.isHide()).put("always", pin instanceof AlwaysShowPin)
                .put("visible", !(pin instanceof NotShowPin) && pin.showAble(task))
                .put("link", pin.linkAble(task)).put("color", info == null ? 0 : info.getColor(card.getContext()) & 0xffffff);
        if (v instanceof PinSingleSelect select) {
            item.put("options", new JSONArray(select.getOptions())).put("index", select.getIndex());
        } else if (v instanceof PinBoolean b) item.put("value", String.valueOf(b.getValue()));
        else if (v instanceof PinNumber<?> n) item.put("value", String.valueOf(n.getValue()));
        else if (v instanceof PinString text) item.put("value", text.getValue());
        else if (v instanceof PinValueArea range) item.put("value", range.rawMin() + "," + range.rawMax());
        else if (v instanceof PinMultiSelect multi) {
            JSONArray options = new JSONArray(), keys = new JSONArray();
            for (var option : multi.getSelectObjects()) {
                options.put(option.title());
                keys.put(String.valueOf(option.value()));
            }
            item.put("options", options).put("keys", keys).put("value", multi.toString());
        } else if (v instanceof PinPoint || v instanceof PinArea) item.put("value", v.toString());
        if (v instanceof PinAdd add) {
            JSONArray more = new JSONArray();
            for (Pin extra : add.getPins()) more.put(pin(task, extra, card, null));
            item.put("add", more);
        }
        if (view != null) {
            item.put("box", bounds(card, view)).put("slot", bounds(card, view.getSlotBox()))
                    .put("titleBox", bounds(card, view.getTitleView())).put("widget", bounds(card, view.getWidgetBox()))
                    .put("copy", bounds(card, view.getCopyAndPasteButton())).put("remove", bounds(card, view.getRemoveButton()));
        }
        return item;
    }

    // 用构造器给出的初值对每个枚举值与布尔值求一次显隐，退出前恢复初值。
    private String visibility(Task task, Action action) {
        StringBuilder result = new StringBuilder();
        for (Pin pin : action.getPins())
            result.append(!(pin instanceof NotShowPin) && pin.showAble(task) ? '1' : '0');
        return result.toString();
    }

    void record(ActionInfo info, Task task, Action action, ActionCard card) throws JSONException {
        JSONArray pins = new JSONArray();
        for (Pin p : action.getPins()) pins.put(pin(task, p, card, card.getPinViews().get(p.getId())));
        String normal = visibility(task, action);
        JSONArray conditions = new JSONArray();
        for (int j = 0; j < action.getPins().size(); j++) {
            PinBase value = action.getPins().get(j).getValue();
            if (!(value instanceof PinSingleSelect || value instanceof PinBoolean)) continue;
            int count = value instanceof PinSingleSelect select ? select.getOptions().size() : 2;
            int initial = value instanceof PinSingleSelect select ? select.getIndex() : ((PinBoolean) value).getValue() ? 1 : 0;
            JSONArray states = new JSONArray();
            boolean differs = false;
            for (int k = 0; k <= count; k++) {
                int index = k == count ? initial : k;
                if (value instanceof PinSingleSelect select) select.setIndex(index);
                else ((PinBoolean) value).setValue(index == 1);
                if (k == count) break;
                String mask = visibility(task, action);
                differs |= !normal.equals(mask);
                states.put(mask);
            }
            if (differs) conditions.put(new JSONObject().put("pin", j).put("states", states));
        }
        cards.put(new JSONObject().put("id", info.getType().name()).put("title", info.getTitle())
                .put("pinyin", Pinyin.toPinyin(info.getTitle(), ",")).put("desc", info.getDescription())
                .put("icon", card.getResources().getResourceEntryName(info.getIcon()))
                .put("start", action instanceof StartAction)
                .put("layout", card.getClass().getSimpleName()).put("single", action.hasFlag(Action.SINGLE_IN_TASK))
                .put("width", card.getWidth()).put("height", card.getHeight()).put("pins", pins).put("rules", conditions));
    }
}
