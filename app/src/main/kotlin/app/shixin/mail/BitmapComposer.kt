package app.shixin.mail

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.drawable.Drawable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal object BitmapComposer {
    private val LOGO_TINT = 0xFF98A2B0.toInt()

    suspend fun compose(
        renderer: ExportWebViewRenderer,
        plan: ExportPlan,
        config: ExportConfig,
        logo: Drawable?,
        dir: File,
        names: List<String>,
        onProgress: (Float) -> Unit,
    ): List<File> {
        val written = ArrayList<File>(plan.slices.size)
        val radiusPx = if (plan.radiusPx > 0) plan.radiusPx else ExportMetrics.radiusPx(plan.outputWidthPx)
        val borderWidth = plan.borderWidthPx
        val halfBorder = if (borderWidth > 0f) borderWidth / 2f else 0.5f

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = borderWidth
            color = ExportMetrics.BORDER_COLOR
        }

        val ioContext = NonCancellable + Dispatchers.IO
        try {
            withContext(Dispatchers.IO) { dir.mkdirs() }
            for (slice in plan.slices) {
                currentCoroutineContext().ensureActive()
                val name = names.getOrNull(slice.index) ?: names.getOrNull(written.size) ?: "export_${slice.index}.png"
                val outFile = File(dir, name)
                val tmpFile = File(dir, ".$name.${System.nanoTime()}.tmp")
                try {
                    // 每片 Bitmap 创建/擦色/绘制后处理/编码/替换均在 IO 串行完成；仅 drawInto 内部切回 Main 绘制 WebView。
                    // 切片级 tmp/out 与 written 清理一律在 NonCancellable + IO 执行，取消后也不会残留缓存。
                    withContext(Dispatchers.IO) {
                        currentCoroutineContext().ensureActive()
                        val bmp = Bitmap.createBitmap(plan.outputWidthPx, slice.imageHeightPx, Bitmap.Config.ARGB_8888)
                        try {
                            bmp.eraseColor(Color.WHITE)
                            val canvas = Canvas(bmp)

                            // 1. 正文内容画在圆角卡片区域内。
                            if (slice.contentHeightPx > 0) {
                                // 圆角沿卡片外沿（而非内缩 padding 后的矩形）裁剪；正文由 drawInto 在 padding 矩形内绘制。
                                // 这样内缩后的正文左上角离外圆角弧线仍有充足间距，片首/片尾两侧文字像素不被圆角削掉。
                                val contentPath = Path().apply {
                                    addRoundRect(
                                        RectF(
                                            halfBorder,
                                            halfBorder,
                                            plan.outputWidthPx - halfBorder,
                                            slice.imageHeightPx - halfBorder
                                        ),
                                        radiusPx.toFloat(),
                                        radiusPx.toFloat(),
                                        Path.Direction.CW
                                    )
                                }
                                val save = canvas.save()
                                try {
                                    canvas.clipPath(contentPath)
                                    // 必须在同一个 canvas 上绘制，clipPath 才会裁剪 WebView 绘制内容。
                                    renderer.drawInto(
                                        canvas = canvas,
                                        left = plan.paddingPx,
                                        top = plan.paddingPx,
                                        contentYPx = slice.contentYPx,
                                        heightPx = slice.contentHeightPx,
                                    )
                                } finally {
                                    canvas.restoreToCount(save)
                                }
                            }

                            currentCoroutineContext().ensureActive()

                            // 2. 沿卡片外沿内缩描圆角边线（抗锯齿，无阴影/渐变）。
                            if (borderWidth > 0f) {
                                val strokeRect = RectF(
                                    halfBorder,
                                    halfBorder,
                                    plan.outputWidthPx - halfBorder,
                                    slice.imageHeightPx - halfBorder
                                )
                                canvas.drawRoundRect(strokeRect, radiusPx.toFloat(), radiusPx.toFloat(), borderPaint)
                            }

                            // 3. 底部预留 logoBand 内右侧绘制 logo，不覆盖正文像素。
                            if (slice.hasLogo && logo != null) {
                                val logoH = ExportMetrics.logoHeightPx(plan.outputWidthPx).coerceAtLeast(1)
                                val intrinsicW = logo.intrinsicWidth
                                val intrinsicH = logo.intrinsicHeight
                                val logoW = (if (intrinsicW > 0 && intrinsicH > 0) {
                                    (logoH.toLong() * intrinsicW / intrinsicH).toInt().coerceAtLeast(1)
                                } else {
                                    logoH
                                }).coerceAtMost(plan.contentWidthPx.coerceAtLeast(1))
                                val right = plan.outputWidthPx - plan.paddingPx
                                val bottom = slice.imageHeightPx - plan.paddingPx
                                val left = (right - logoW).coerceAtLeast(plan.paddingPx)
                                val top = (bottom - logoH).coerceAtLeast(plan.paddingPx + slice.contentHeightPx)
                                logo.colorFilter = PorterDuffColorFilter(LOGO_TINT, PorterDuff.Mode.SRC_IN)
                                logo.setBounds(left, top, left + logoW, top + logoH)
                                val logoSave = canvas.save()
                                try {
                                    canvas.clipRect(plan.paddingPx, 0, plan.outputWidthPx - plan.paddingPx, slice.imageHeightPx)
                                    logo.draw(canvas)
                                } finally {
                                    canvas.restoreToCount(logoSave)
                                    logo.colorFilter = null
                                }
                            }

                            currentCoroutineContext().ensureActive()
                            // 先写临时文件再原子替换，避免读取到半张 PNG。
                            FileOutputStream(tmpFile).use { out ->
                                val ok = bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                                out.flush()
                                if (!ok) throw IOException("图片编码失败")
                            }
                            currentCoroutineContext().ensureActive()
                            if (outFile.exists() && !outFile.delete()) throw IOException("无法覆盖旧导出图片")
                            if (!tmpFile.renameTo(outFile)) {
                                tmpFile.copyTo(outFile, overwrite = true)
                                tmpFile.delete()
                            }
                        } finally {
                            if (!bmp.isRecycled) bmp.recycle()
                        }
                    }
                    written += outFile
                    currentCoroutineContext().ensureActive()
                    onProgress(((slice.index + 1).toFloat() / plan.slices.size.coerceAtLeast(1)).coerceIn(0f, 1f))
                } catch (t: Throwable) {
                    withContext(ioContext) {
                        val _ = runCatching { tmpFile.delete() }
                        runCatching { outFile.delete() }
                    }
                    if (t is CancellationException) throw t
                    if (t is OutOfMemoryError) throw t
                    if (t is IOException) throw t
                    if (t is Exception) throw IOException("图片生成失败", t)
                    throw t
                }
            }
            return written
        } catch (t: Throwable) {
            withContext(ioContext) {
                for (f in written) {
                    val _ = runCatching { f.delete() }
                }
            }
            throw t
        }
    }
}
