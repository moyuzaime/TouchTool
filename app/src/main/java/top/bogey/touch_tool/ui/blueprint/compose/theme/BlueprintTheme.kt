package top.bogey.touch_tool.ui.blueprint.compose.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import android.os.Build
import top.bogey.touch_tool.utils.DisplayUtil

/**
 * 从现有 Material 属性映射 Compose 主题（方案 §5.12）：先读现有 attr，不引入第二套色板。
 * API 31+ 打开动态取色，与 ThemeScheduler 的壁纸色对齐。
 */
@Composable
fun BlueprintTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val scheme = remember(dark) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else {
            if (dark) {
                darkColorScheme(
                    primary = attrColor(context, androidx.appcompat.R.attr.colorPrimary),
                    onPrimary = attrColor(context, com.google.android.material.R.attr.colorOnPrimary),
                    surface = attrColor(context, com.google.android.material.R.attr.colorSurface),
                    surfaceVariant = attrColor(context, com.google.android.material.R.attr.colorSurfaceVariant),
                    onSurfaceVariant = attrColor(context, com.google.android.material.R.attr.colorOnSurface),
                    outlineVariant = attrColor(context, com.google.android.material.R.attr.colorOutline),
                )
            } else {
                lightColorScheme(
                    primary = attrColor(context, androidx.appcompat.R.attr.colorPrimary),
                    onPrimary = attrColor(context, com.google.android.material.R.attr.colorOnPrimary),
                    surface = attrColor(context, com.google.android.material.R.attr.colorSurface),
                    surfaceVariant = attrColor(context, com.google.android.material.R.attr.colorSurfaceVariant),
                    onSurfaceVariant = attrColor(context, com.google.android.material.R.attr.colorOnSurface),
                    outlineVariant = attrColor(context, com.google.android.material.R.attr.colorOutline),
                )
            }
        }
    }
    MaterialTheme(colorScheme = scheme, typography = Typography(), content = content)
}

private fun attrColor(context: android.content.Context, attr: Int): Color {
    val value = DisplayUtil.getAttrColor(context, attr)
    return if (value == 0) Color.Unspecified else Color(value)
}
