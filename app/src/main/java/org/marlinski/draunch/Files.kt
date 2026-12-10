package org.marlinski.draunch

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.core.content.FileProvider
import java.io.File

/** A file the search can find. */
class FoundFile(val id: Long, val name: String, val folder: String, val size: Long, val modified: Long, val mime: String?) {
    val key get() = "file:$id"
    val extension get() = name.substringAfterLast('.', "").lowercase()
    val file get() = File(Environment.getExternalStorageDirectory(), folder + name)
}

/**
 * The phone's files, from Android's own index of shared storage (MediaStore), so nothing is
 * crawled. Needs "all files access": without it MediaStore only shows photos, videos and music.
 * Left out: hidden folders, Android/ (apps' data), and the camera roll (DCIM), whose
 * IMG_20251209_… names nobody searches for.
 */
class Files(private val context: Context) {
    val allowed get() = Environment.isExternalStorageManager()

    /** changes whenever a file is added, renamed or deleted */
    fun generation(): Long = try {
        MediaStore.getGeneration(context, MediaStore.VOLUME_EXTERNAL_PRIMARY)
    } catch (_: Exception) {
        0
    }

    fun load(): List<FoundFile> {
        if (!allowed) return emptyList()
        val out = ArrayList<FoundFile>()
        val cols = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.RELATIVE_PATH,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MIME_TYPE,
        )
        val where = "${MediaStore.Files.FileColumns.SIZE} > 0 AND ${MediaStore.Files.FileColumns.RELATIVE_PATH} NOT LIKE 'Android/%' " +
            "AND ${MediaStore.Files.FileColumns.RELATIVE_PATH} NOT LIKE 'DCIM/%'"
        try {
            context.contentResolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), cols, where, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    val folder = c.getString(2) ?: ""
                    if (name.startsWith(".") || folder.split('/').any { it.startsWith(".") }) continue
                    out += FoundFile(c.getLong(0), name, folder, c.getLong(3), c.getLong(4) * 1000, c.getString(5))
                    if (out.size >= 30000) break
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    /** "Download · 1.2 MB · 9 Dec" */
    fun describe(f: FoundFile): String = listOf(
        f.folder.trimEnd('/').ifEmpty { tr("Storage", "Stockage") },
        Formatter.formatShortFileSize(context, f.size),
        DateUtils.formatDateTime(context, f.modified, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH),
    ).joinToString(" · ")

    private fun uri(f: FoundFile): Uri = FileProvider.getUriForFile(context, context.packageName + ".files", f.file)

    private fun type(f: FoundFile) = f.mime ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension) ?: "*/*"

    fun open(f: FoundFile): Intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri(f), type(f))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

    fun share(f: FoundFile): Intent = Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType(type(f)).putExtra(Intent.EXTRA_STREAM, uri(f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        f.name,
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
