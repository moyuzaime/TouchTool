# 仅限 r8ResourcesScoped。继续保留任务、服务、脚本和原生契约，允许移除不可达的绑定和资源常量。
-keep class !top.bogey.touch_tool.databinding.**,!top.bogey.touch_tool.R,!top.bogey.touch_tool.R$*,!top.bogey.touch_tool.ui.**,top.bogey.touch_tool.** { *; }

# UI 中非私有入口也可能由测试 APK、布局、导航和事件回调从代码外访问。
# 保留实例序列化字段和静态外部入口，私有实现可优化。
-keep class top.bogey.touch_tool.ui.** {
    !private <methods>;
    !private <fields>;
    !static !transient <fields>;
}

# CardFactory、PinView 的反射签名独立写明，避免后续放宽 UI 规则时失效。
-keep class top.bogey.touch_tool.ui.blueprint.card.** extends top.bogey.touch_tool.ui.blueprint.card.ActionCard {
    public <init>(android.content.Context,top.bogey.touch_tool.bean.task.Task,top.bogey.touch_tool.bean.action.Action);
}
-keep class top.bogey.touch_tool.ui.blueprint.pin_slot.** {
    public <init>(android.content.Context,top.bogey.touch_tool.bean.pin.Pin);
}
-keep class top.bogey.touch_tool.ui.blueprint.pin_widget.** {
    public <init>(android.content.Context,top.bogey.touch_tool.ui.blueprint.card.ActionCard,top.bogey.touch_tool.ui.blueprint.pin.PinView,***,boolean);
}
