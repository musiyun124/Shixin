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

        try {
            withContext(Dispatchers.IO) { dir.mkdirs() }
            for (slice in plan.slices) {
                currentCoroutineContext().ensureActive()
                val name = names.getOrNull(slice.index) ?: names.getOrNull(written.size) ?: "export_${slice.index}.png"
                val outFile = File(dir, name)
                var bitmap: Bitmap? = null
                try {
                    val bmp = Bitmap.createBitmap(plan.outputWidthPx, slice.imageHeightPx, Bitmap.Config.ARGB_8888)
                    bitmap = bmp
                    bmp.eraseColor(Color.WHITE)
                    val canvas = Canvas(bmp)

                    // 1. 正文内容画在圆角卡片区域内。
                    if (slice.contentHeightPx > 0) {
                        val contentPath = Path().apply {
                            addRoundRect(
                                RectF(
                                    plan.paddingPx.toFloat(),
                                    plan.paddingPx.toFloat(),
                                    (plan.paddingPx + plan.contentWidthPx).toFloat(),
                                    (plan.paddingPx + slice.contentHeightPx).toFloat()
                                ),
                                radiusPx.toFloat(),
                                radiusPx.toFloat(),
                                Path.Direction.CW
                            )
                        }
                        val save = canvas.save()
                        try {
                            canvas.clipPath(contentPath)
                            renderer.drawInto(
                                target = bmp,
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
                    val tmpFile = File(dir, ".$name.${System.nanoTime()}.tmp")
                    try {
                        withContext(Dispatchers.IO) {
                            currentCoroutineContext().ensureActive()
                            FileOutputStream(tmpFile).use { out ->
                                val ok = bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                                out.flush()
                                if (!ok) throw IOException("图片编码失败")
                            }
                        }
                        currentCoroutineContext().ensureActive()
                        withContext(Dispatchers.IO) {
                            if (outFile.exists() && !outFile.delete()) throw IOException("无法覆盖旧导出图片")
                            if (!tmpFile.renameTo(outFile)) {
                                tmpFile.copyTo(outFile, overwrite = true)
                                tmpFile.delete()
                            }
                        }
                        written += outFile
                    } finally {
                        if (tmpFile.exists()) runCatching { tmpFile.delete() }
                    }
                    onProgress(((slice.index + 1).toFloat() / plan.slices.size.coerceAtLeast(1)).coerceIn(0f, 1f))
                } catch (ce: CancellationException) {
                    runCatching { outFile.delete() }
                    throw ce
                } catch (oom: OutOfMemoryError) {
                    runCatching { outFile.delete() }
                    throw oom
                } catch (e: Exception) {
                    runCatching { outFile.delete() }
                    if (e is IOException) throw e
                    throw IOException("图片生成失败", e)
                } finally {
                    bitmap?.let { if (!it.isRecycled) it.recycle() }
                }
            }
            return written
        } catch (t: Throwable) {
            withContext(Dispatchers.IO) {
                for (f in written) runCatching { f.delete() }
            }
            throw t
        }
    }
}
