package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.Configuration;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.view.ContextThemeWrapper;
import androidx.core.graphics.ColorUtils;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.widget.BlueprintIconButton;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.ThemeUtil;

@RunWith(AndroidJUnit4.class)
public class BlueprintThemeDeviceTest {
    @Test
    public void cardsAndPinsUseTheSameDayNightPaletteAsInflatedText() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context light = themedContext(Configuration.UI_MODE_NIGHT_NO);
            Context dark = themedContext(Configuration.UI_MODE_NIGHT_YES);
            assertNotEquals(light.getColor(R.color.StringPinColor), dark.getColor(R.color.StringPinColor));
            checkBlueprintColors(light);
            checkBlueprintColors(dark);
        });
    }

    @Test
    public void newOverlayFollowsAppModeWhenBaseContextUsesOppositeMode() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            int previous = AppCompatDelegate.getDefaultNightMode();
            try {
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
                Context dark = ThemeUtil.wrap(themedContext(Configuration.UI_MODE_NIGHT_NO));
                assertEquals(Configuration.UI_MODE_NIGHT_YES, nightMode(dark));
                assertCanvasContrast(dark);

                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
                Context light = ThemeUtil.wrap(themedContext(Configuration.UI_MODE_NIGHT_YES));
                assertEquals(Configuration.UI_MODE_NIGHT_NO, nightMode(light));
                assertCanvasContrast(light);
            } finally {
                AppCompatDelegate.setDefaultNightMode(previous);
            }
        });
    }

    // 混合 XML 与 Java 构建卡片，覆盖白底浅字回归和图标默认色。
    private static void checkBlueprintColors(Context context) {
        Task task = new Task();
        DelayAction action = new DelayAction();
        task.addAction(action);
        ActionCard card = new CardFactory().create(context, task, action);
        int surface = card.getCardBackgroundColor().getDefaultColor();
        assertEquals(context.getColor(R.color.theme_surface_container_low), surface);
        TextView title = card.findViewById(R.id.title);
        assertTrue(ColorUtils.calculateContrast(title.getCurrentTextColor(), surface) >= 4.5);
        TextView position = card.findViewById(R.id.position);
        int positionColor = ColorUtils.setAlphaComponent(position.getCurrentTextColor(),
                Math.round(android.graphics.Color.alpha(position.getCurrentTextColor()) * position.getAlpha()));
        assertTrue(ColorUtils.calculateContrast(positionColor, surface) >= 4.5);
        BlueprintIconButton edit = card.findViewById(R.id.editButton);
        assertTrue(ColorUtils.calculateContrast(edit.getSupportImageTintList().getDefaultColor(), surface) >= 3);

        int canvas = DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorSurface);
        assertCanvasContrast(context);
        int executionLine = card.getPinView(action.getOutPin().getId()).getPinColor();
        assertTrue(ColorUtils.calculateContrast(executionLine, canvas) >= 3);
        int[] pinColors = {R.color.StringPinColor, R.color.IntegerPinColor, R.color.FloatPinColor,
                R.color.LongPinColor, R.color.BooleanPinColor, R.color.ValueAreaPinColor, R.color.PointPinColor,
                R.color.AreaPinColor, R.color.SelectPinColor, R.color.TouchPinColor, R.color.NodePinColor,
                R.color.ImagePinColor, R.color.ColorPinColor, R.color.AppPinColor};
        int slotSurface = DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorSurfaceVariant);
        for (int id : pinColors) {
            int pinColor = context.getColor(id);
            assertTrue(ColorUtils.calculateContrast(pinColor, canvas) >= 3);
            assertTrue(ColorUtils.calculateContrast(pinColor, slotSurface) >= 3);
        }
    }

    private static void assertCanvasContrast(Context context) {
        int canvas = DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorSurface);
        int text = DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorOnSurface);
        assertTrue(ColorUtils.calculateContrast(text, canvas) >= 4.5);
    }

    private static Context themedContext(int nightMode) {
        Context base = ApplicationProvider.getApplicationContext();
        Configuration override = new Configuration();
        override.uiMode = (base.getResources().getConfiguration().uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | nightMode;
        ContextThemeWrapper wrapper = new ContextThemeWrapper(base, R.style.Theme_TouchTool_DayNight);
        wrapper.applyOverrideConfiguration(override);
        return wrapper;
    }

    private static int nightMode(Context context) {
        return context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
    }
}
