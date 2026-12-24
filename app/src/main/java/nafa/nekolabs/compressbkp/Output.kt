package nafa.nekolabs.compressbkp

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Penamaan dan penyimpanan file hasil. */
object Output {
    fun baseName(item: Item, number: Int): String {
        val template = Prefs.text("template").ifBlank { "{name}_compressed" }
        return template
            .replace("{name}", item.name.substringBeforeLast('.'))
            .replace("{n}", number.toString().padStart(3, '0'))
            .replace("{date}", SimpleDateFormat("yyyyMMdd", Locale.US).format(Date()))
            .replace('/', '_')
    }

    fun mime(extension: String) = when (extension) {
        "mp4" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "m4a" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        "ogg" -> "audio/ogg"
        "flac" -> "audio/flac"
        "wav" -> "audio/x-wav"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
    }

    private fun tree(): Uri? = Prefs.text("output").takeIf { it.isNotEmpty() }?.let(Uri::parse)

    /** Sudah ada hasil dengan nama ini (akhiran apa pun)? */
    fun exists(context: Context, base: String): Boolean {
        val folder = tree()
        if (folder != null) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
            context.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { while (it.moveToNext()) if (it.getString(0).substringBeforeLast('.') == base) return true }
            return false
        }
        val files = MediaStore.Files.getContentUri("external")
        context.contentResolver.query(
            files, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("%/AllCompress/%"), null,
        )?.use { while (it.moveToNext()) if (it.getString(0)?.substringBeforeLast('.') == base) return true }
        return false
    }

    /** Nama yang bentrok diberi nomor oleh Android, jadi file lama tidak tertimpa. */
    fun save(context: Context, file: File, base: String, item: Item): Uri {
        val mime = mime(file.extension)
        val name = "$base.${file.extension}"
        val folder = tree()
        val target = if (folder != null) {
            val parent = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
            DocumentsContract.createDocument(context.contentResolver, parent, mime, name)
                ?: error("gagal membuat file di folder hasil")
        } else {
            insert(context, name, mime) ?: error("gagal membuat file hasil")
        }
        try {
            context.contentResolver.openOutputStream(target)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
            if (folder == null) {
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                context.contentResolver.update(target, done, null, null)
            }
        } catch (e: Exception) {
            if (folder == null) context.contentResolver.delete(target, null, null)
            else DocumentsContract.deleteDocument(context.contentResolver, target)
            throw e
        }
        item.result = target
        item.resultMime = mime
        return target
    }

    private fun insert(context: Context, name: String, mime: String): Uri? {
        val (collection, directory) = when (mime.substringBefore('/')) {
            "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "Movies"
            "audio" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to "Music"
            "image" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to "Pictures"
            else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to "Download"
        }
        fun values(folder: String) = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/AllCompress")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        // sebagian jenis (mis. JXL, DTS) ditolak galeri: simpan di Download
        return runCatching { context.contentResolver.insert(collection, values(directory)) }.getOrNull()
            ?: context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values("Download"))
    }
}
