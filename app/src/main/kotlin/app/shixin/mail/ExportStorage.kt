package app.shixin.mail

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class ExportStorage(private val context: Context) {
    fun exportsDir(): File = File(context.cacheDir, "exports").apply { mkdirs() }

    fun clearExports() {
        val dir = exportsDir()
        dir.listFiles()?.forEach {
            val _ = runCatching { it.deleteRecursively() }
        }
    }

    /** 只删除 exports 目录直属且路径校验通过的文件，绝不整目录清理，避免误删并发生成的新图。 */
    suspend fun deleteOwnedFiles(files: Collection<File>) = withContext(Dispatchers.IO) {
        if (files.isEmpty()) return@withContext
        val dir = runCatching { exportsDir().canonicalFile }.getOrNull() ?: return@withContext
        for (file in files.distinctBy { it.absolutePath }) {
            val canonical = runCatching { file.canonicalFile }.getOrNull() ?: continue
            if (canonical.parentFile == dir && canonical.isFile && canonical.name.startsWith("shixin-mail-")) {
                val _ = runCatching { canonical.delete() }
            }
        }
    }

    /** 写入 Pictures/拾信；单条失败清理对应 pending 记录并抛 IOException。minSdk 31 无需存储权限。 */
    suspend fun saveToGallery(files: List<File>): List<Uri> = withContext(Dispatchers.IO) {
        if (files.isEmpty()) return@withContext emptyList()
        val resolver = context.contentResolver
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val saved = ArrayList<Uri>(files.size)
        try {
            for (file in files) {
                ensureActive()
                if (!file.isFile || file.length() <= 0L) throw IOException("导出图片不存在，请重新生成")
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/拾信")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(collection, values)
                    ?: throw IOException("存储服务不可用，请稍后重试")
                var completed = false
                try {
                    val output = resolver.openOutputStream(uri, "w")
                        ?: throw IOException("无法写入文件，请检查剩余空间")
                    output.use { out ->
                        file.inputStream().use { input -> input.copyTo(out) }
                        out.flush()
                    }
                    ensureActive()
                    val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                    if (resolver.update(uri, done, null, null) < 1) {
                        throw IOException("保存未完成，请检查剩余空间")
                    }
                    completed = true
                    saved += uri
                } finally {
                    if (!completed) {
                        val _ = runCatching { resolver.delete(uri, null, null) }
                    }
                }
            }
            saved
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: IOException) {
            throw IOException(e.message ?: "写入失败，请检查剩余空间", e)
        } catch (e: Exception) {
            throw IOException("写入失败，请检查剩余空间", e)
        }
    }

    /** 只授权 cacheDir/exports 下的普通文件，拒绝目录穿越。 */
    fun shareUris(files: List<File>): List<Uri> {
        val dir = exportsDir().canonicalFile
        return files.map { file ->
            val canonical = file.canonicalFile
            require(canonical.parentFile == dir && canonical.isFile) { "导出文件路径无效" }
            FileProvider.getUriForFile(context, context.packageName + ".exports", canonical)
        }
    }
}
