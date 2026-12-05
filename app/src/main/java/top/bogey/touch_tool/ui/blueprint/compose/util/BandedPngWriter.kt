package top.bogey.touch_tool.ui.blueprint.compose.util

import android.graphics.Bitmap
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * 流式 PNG 编码器（方案 §6.4）：逐带 push 位图、逐行写进同一个 deflate 流，
 * 内存只和「画布宽 × 单带高度」有关，避免整张长图一次性进 Bitmap。
 *
 * 与经典 [top.bogey.touch_tool.utils.PngStreamWriter] 的区别：那边在画布回调里同步绘制，
 * Compose 的卡片/文本必须回到主线程按帧捕获，所以这边改成「主线程抓带 → IO 线程编码」。
 */
class BandedPngWriter(
    file: File,
    private val width: Int,
    private val height: Int,
) {
    private val output: OutputStream = BufferedOutputStream(FileOutputStream(file))
    private val deflater = Deflater(Deflater.BEST_COMPRESSION)
    private val pending = ByteArrayOutputStream(IDAT_FLUSH_SIZE * 2)
    private val compressed = ByteArray(64 * 1024)
    private var rowsWritten = 0
    private var finished = false

    init {
        if (width <= 0 || height <= 0) throw IOException("invalid size ${width}x$height")
        output.write(SIGNATURE)
        writeChunk(output, "IHDR", ihdr(width, height))
    }

    // 推入一横带：位图宽度必须是整图宽度，高度按剩余行数截断
    fun writeBand(bitmap: Bitmap) {
        check(!finished) { "writer finished" }
        val bandHeight = minOf(bitmap.height, height - rowsWritten)
        if (bandHeight <= 0) return
        val source = if (bitmap.width == width) bitmap else scaleToWidth(bitmap)
        val rowBytes = width * 4
        try {
            val buffer = ByteBuffer.allocateDirect(rowBytes * bandHeight)
            source.copyPixelsToBuffer(buffer)
            buffer.rewind()
            val row = ByteArray(rowBytes + 1)
            for (y in 0 until bandHeight) {
                row[0] = 0 // filter type: None
                buffer.get(row, 1, rowBytes)
                deflater.setInput(row)
                while (!deflater.needsInput()) {
                    val count = deflater.deflate(compressed)
                    if (count > 0) pending.write(compressed, 0, count)
                    if (pending.size() >= IDAT_FLUSH_SIZE) {
                        writeChunk(output, "IDAT", pending.toByteArray())
                        pending.reset()
                    }
                }
            }
            rowsWritten += bandHeight
        } finally {
            if (source !== bitmap) source.recycle()
        }
    }

    fun finish() {
        if (finished) return
        finished = true
        deflater.finish()
        while (!deflater.finished()) {
            val count = deflater.deflate(compressed)
            if (count > 0) pending.write(compressed, 0, count)
        }
        if (pending.size() > 0) {
            writeChunk(output, "IDAT", pending.toByteArray())
            pending.reset()
        }
        writeChunk(output, "IEND", ByteArray(0))
        deflater.end()
        output.close()
    }

    private fun scaleToWidth(source: Bitmap): Bitmap {
        val scaled = Bitmap.createBitmap(width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(scaled)
        canvas.drawBitmap(
            source,
            android.graphics.Rect(0, 0, source.width, source.height),
            android.graphics.Rect(0, 0, width, source.height),
            null,
        )
        return scaled
    }

    private fun ihdr(width: Int, height: Int): ByteArray {
        val data = ByteArray(13)
        putInt(data, 0, width)
        putInt(data, 4, height)
        data[8] = 8  // bit depth
        data[9] = 6  // color type: RGBA
        data[10] = 0 // compression
        data[11] = 0 // filter
        data[12] = 0 // interlace
        return data
    }

    private fun putInt(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value ushr 24).toByte()
        target[offset + 1] = (value ushr 16).toByte()
        target[offset + 2] = (value ushr 8).toByte()
        target[offset + 3] = value.toByte()
    }

    private fun writeChunk(output: OutputStream, type: String, data: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        val length = ByteArray(4)
        putInt(length, 0, data.size)
        output.write(length)
        output.write(typeBytes)
        output.write(data)
        val crc = CRC32()
        crc.update(typeBytes)
        crc.update(data)
        val crcBytes = ByteArray(4)
        putInt(crcBytes, 0, crc.value.toInt())
        output.write(crcBytes)
    }

    companion object {
        private val SIGNATURE = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A)
        private const val IDAT_FLUSH_SIZE = 256 * 1024
        private const val ROW_BUDGET = 32L * 1024 * 1024
        private const val MAX_BAND_HEIGHT = 2048

        // 单带高度：宽度 × 高度 × 4 不超过预算，且不超过 2048
        fun bandHeight(width: Int, height: Int): Int {
            if (width <= 0) return 1
            val budget = (ROW_BUDGET / (width.toLong() * 4)).toInt().coerceAtLeast(1)
            return minOf(MAX_BAND_HEIGHT, budget, height).coerceAtLeast(1)
        }
    }
}
