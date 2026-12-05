package top.bogey.touch_tool.ui.blueprint.compose.panels

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState
import top.bogey.touch_tool.ui.blueprint.compose.CaptureState
import top.bogey.touch_tool.ui.blueprint.compose.canvas.CameraState
import top.bogey.touch_tool.ui.blueprint.compose.util.BandedPngWriter
import top.bogey.touch_tool.utils.AppLog
import java.io.File
import kotlin.math.ceil
import kotlin.math.min

/**
 * 原始尺寸长截图（方案 §6.4 / 阶段 2.7）：
 * - 按全部卡片包围盒算整图尺寸；
 * - 相机临时切到 1x，按「横带 × 列」分批抓视口图层，逐带编码 PNG，避免一次性大 Bitmap；
 * - 支持取消，失败清理临时文件；与「导出截图（视口）」入口分开。
 *
 * 必须在带帧时钟的协程里调用（Screen 的 LaunchedEffect）。
 */
suspend fun runLongCapture(
    context: Context,
    state: BlueprintUiState,
    controller: BlueprintController,
    exportLayer: androidx.compose.ui.graphics.layer.GraphicsLayer,
    gridPx: Float,
    density: Float,
    backgroundColor: Int,
) {
    val task = controller.task ?: return
    // 入口点击已经置 running；这里只确认状态仍在，避免重复进入
    if (state.capture?.running != true) return
    val savedCamera = state.camera
    val viewport = state.viewport
    val bounds = controller.contentBounds(task, gridPx, density)
    if (bounds == null || viewport.width <= 0 || viewport.height <= 0) {
        controller.failCapture()
        return
    }

    // 原始尺寸：内容包围盒外扩 2 格
    val left = bounds.left - gridPx * 2
    val top = bounds.top - gridPx * 2
    val width = ceil(bounds.width() + gridPx * 4).toInt().coerceAtLeast(1)
    val height = ceil(bounds.height() + gridPx * 4).toInt().coerceAtLeast(1)
    val bandHeight = BandedPngWriter.bandHeight(width, height)
    val file = File(context.cacheDir, "task_capture_original_${SystemClock.uptimeMillis()}.png")
    var writer: BandedPngWriter? = null

    try {
        writer = withContext(Dispatchers.IO) { BandedPngWriter(file, width, height) }
        val columnStep = viewport.width
        var bandTop = 0
        while (bandTop < height) {
            ensureCaptureActive(state)
            val currentHeight = min(bandHeight, height - bandTop)
            val band = Bitmap.createBitmap(width, currentHeight, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(band)
                canvas.drawColor(backgroundColor)
                var column = 0
                while (column < width) {
                    ensureCaptureActive(state)
                    // 相机按「列 + 横带」分块平移，1x 原始比例抓视口
                    state.camera = CameraState(
                        offset = androidx.compose.ui.geometry.Offset(
                            -(left + column),
                            -(top + bandTop),
                        ),
                        scale = 1f,
                    )
                    withFrameNanos { }
                    withFrameNanos { }
                    val captured = exportLayer.toImageBitmap().asAndroidBitmap()
                    // 图层截图是硬件位图，软件 Canvas 不能直接画：先拷成软件位图再拼带
                    val viewportBitmap = if (captured.config == Bitmap.Config.HARDWARE) {
                        captured.copy(Bitmap.Config.ARGB_8888, false)
                    } else {
                        captured
                    }
                    val srcWidth = min(viewportBitmap.width, width - column)
                    val srcHeight = min(viewportBitmap.height, currentHeight)
                    canvas.drawBitmap(
                        viewportBitmap,
                        android.graphics.Rect(0, 0, srcWidth, srcHeight),
                        android.graphics.Rect(column, 0, column + srcWidth, srcHeight),
                        null,
                    )
                    if (viewportBitmap !== captured) viewportBitmap.recycle()
                    column += columnStep
                }
                withContext(Dispatchers.IO) { writer.writeBand(band) }
            } finally {
                band.recycle()
            }
            bandTop += currentHeight
            controller.updateCaptureProgress(bandTop.toFloat() / height)
        }

        withContext(Dispatchers.IO) { writer.finish() }
        writer = null
        val preview = withContext(Dispatchers.IO) { decodeCapturePreview(file) }
        controller.finishCapture(file, width, height, preview)
    } catch (_: CancellationException) {
        runCatching { writer?.finish() }
        file.delete()
    } catch (e: Exception) {
        // 失败原因进日志，界面上只给通用提示（与经典一致）
        AppLog.e(e)
        runCatching { writer?.finish() }
        file.delete()
        if (state.capture != null) controller.failCapture()
    } finally {
        // 恢复导出前的相机（进度/结果对话框都在此之后显示）
        state.camera = savedCamera
    }
}

private fun ensureCaptureActive(state: BlueprintUiState) {
    if (state.capture == null || state.capture?.running != true) throw CancellationException()
}

// 大图不整张解码，按采样率取一张预览（与经典 showCapturePreview 一致）
private fun decodeCapturePreview(file: File): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / sample > 1080 || bounds.outHeight / sample > 1080) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeFile(file.absolutePath, options)
}

// 生成中的进度对话框：不可点外部关闭，只能取消
@Composable
fun CaptureProgressDialog(state: BlueprintUiState, controller: BlueprintController) {
    val capture = state.capture ?: return
    if (!capture.running) return
    AlertDialog(
        onDismissRequest = { },
        title = { Text("正在生成长截图") },
        text = {
            Column {
                LinearProgressIndicator(
                    progress = { capture.progress },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "${(capture.progress * 100).toInt()}%",
                    modifier = Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { controller.cancelCapture() }) { Text("取消") }
        },
    )
}

// 结果预览：保存到相册 / 分享 / 关闭（与视口导出分开入口）
@Composable
fun CapturePreviewDialog(
    context: Context,
    capture: CaptureState,
    controller: BlueprintController,
) {
    val preview = capture.preview
    val file = capture.file
    AlertDialog(
        onDismissRequest = { controller.dismissCapture() },
        title = { Text("长截图预览") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (preview != null) {
                    Image(
                        bitmap = preview.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxWidth(),
                        contentScale = ContentScale.Fit,
                    )
                }
                Text(
                    text = "尺寸 ${capture.width} × ${capture.height}",
                    modifier = Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (file != null) {
                        top.bogey.touch_tool.utils.AppUtil.writePictureFile(
                            context,
                            top.bogey.touch_tool.MainApplication.appName,
                            "Picture_${System.currentTimeMillis()}",
                            file,
                        )
                    }
                    controller.dismissCapture()
                },
                enabled = file != null,
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    if (file != null) top.bogey.touch_tool.utils.AppUtil.shareImageFile(context, file)
                },
                enabled = file != null,
            ) { Text("分享") }
        },
    )
}

// 失败提示
@Composable
fun CaptureFailedDialog(controller: BlueprintController) {
    AlertDialog(
        onDismissRequest = { controller.dismissCapture() },
        title = { Text("长截图失败") },
        text = { Text("生成原始尺寸长截图失败，请重试。") },
        confirmButton = {
            TextButton(onClick = { controller.dismissCapture() }) { Text("知道了") }
        },
    )
}
