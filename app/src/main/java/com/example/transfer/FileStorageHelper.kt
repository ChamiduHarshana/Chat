package com.example.transfer

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

object FileStorageHelper {

    fun queryFileMetadata(context: Context, uri: Uri): FileMetadata {
        if (uri.scheme == "file") {
            val file = uri.path?.let { File(it) }
            val name = file?.name ?: "voice_${System.currentTimeMillis()}.m4a"
            val size = file?.length() ?: 0L
            return FileMetadata(fileName = name, fileSize = size, mimeType = guessMimeType(name))
        }
        val resolver = context.contentResolver
        var name = "attachment_${System.currentTimeMillis()}"
        var size = 0L
        resolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0) {
                    cursor.getString(nameIndex)?.takeIf { it.isNotBlank() }?.let { name = it }
                }
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    size = cursor.getLong(sizeIndex)
                }
            }
        }
        val mime = resolver.getType(uri) ?: guessMimeType(name)
        return FileMetadata(fileName = name, fileSize = size, mimeType = mime)
    }

    fun saveProfileAvatarFromUri(context: Context, sourceUri: Uri): String? {
        return try {
            val profileDir = File(context.filesDir, "profile").apply {
                if (!exists()) mkdirs()
            }
            val destFile = File(profileDir, "avatar_${System.currentTimeMillis()}.jpg")
            // Remove older avatar files to keep local storage clean
            profileDir.listFiles()?.forEach { old ->
                if (old.name.startsWith("avatar_") && old.absolutePath != destFile.absolutePath) {
                    old.delete()
                }
            }

            val input = context.contentResolver.openInputStream(sourceUri) ?: return null
            val decoded = input.use { BitmapFactory.decodeStream(it) }
            if (decoded != null) {
                val maxDim = 512
                val scale = minOf(
                    maxDim.toFloat() / decoded.width.coerceAtLeast(1),
                    maxDim.toFloat() / decoded.height.coerceAtLeast(1),
                    1f
                )
                val finalBmp = if (scale < 1f) {
                    Bitmap.createScaledBitmap(
                        decoded,
                        (decoded.width * scale).toInt().coerceAtLeast(1),
                        (decoded.height * scale).toInt().coerceAtLeast(1),
                        true
                    )
                } else {
                    decoded
                }
                FileOutputStream(destFile).use { out ->
                    finalBmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
                }
                if (finalBmp != decoded) finalBmp.recycle()
                decoded.recycle()
            } else {
                context.contentResolver.openInputStream(sourceUri)?.use { rawIn ->
                    FileOutputStream(destFile).use { rawOut ->
                        rawIn.copyTo(rawOut)
                    }
                }
            }
            destFile.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    fun createTempCameraImageUri(context: Context): Uri {
        val tempFile = File(context.cacheDir, "camera_dp_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            tempFile
        )
    }

    fun encodeFilePathToJpegBytes(filePath: String?, maxDim: Int = 72, quality: Int = 48): ByteArray {
        if (filePath.isNullOrBlank()) return ByteArray(0)
        val file = File(filePath)
        if (!file.exists()) return ByteArray(0)
        return try {
            val decoded = BitmapFactory.decodeFile(file.absolutePath) ?: return ByteArray(0)
            compressBitmapToJpegBytes(decoded, maxDim, quality)
        } catch (_: Exception) {
            ByteArray(0)
        }
    }

    fun encodeUriThumbnailToJpegBytes(
        context: Context,
        uri: Uri,
        mimeType: String,
        maxDim: Int = 112,
        quality: Int = 50
    ): ByteArray {
        if (!mimeType.startsWith("image/")) return ByteArray(0)
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return ByteArray(0)
            compressBitmapToJpegBytes(decoded, maxDim, quality)
        } catch (_: Exception) {
            ByteArray(0)
        }
    }

    fun saveJpegBytesToCacheFile(context: Context, bytes: ByteArray, prefix: String): String? {
        if (bytes.isEmpty()) return null
        return try {
            val dir = File(context.cacheDir, "drop_previews").apply { if (!exists()) mkdirs() }
            val outFile = File(dir, "${prefix}_${System.currentTimeMillis()}.jpg")
            FileOutputStream(outFile).use { it.write(bytes) }
            outFile.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    private fun compressBitmapToJpegBytes(bitmap: Bitmap, maxDim: Int, quality: Int): ByteArray {
        val scale = minOf(
            maxDim.toFloat() / bitmap.width.coerceAtLeast(1),
            maxDim.toFloat() / bitmap.height.coerceAtLeast(1),
            1f
        )
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else {
            bitmap
        }
        val baos = java.io.ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        if (scaled != bitmap) scaled.recycle()
        bitmap.recycle()
        return baos.toByteArray()
    }

    private fun computeInSampleSize(width: Int, height: Int, reqSize: Int): Int {
        var inSampleSize = 1
        if (width > reqSize || height > reqSize) {
            val halfW = width / 2
            val halfH = height / 2
            while ((halfW / inSampleSize) >= reqSize && (halfH / inSampleSize) >= reqSize) {
                inSampleSize *= 2
            }
        }
        return inSampleSize.coerceAtLeast(1)
    }

    fun openDestinationStream(
        context: Context,
        fileName: String,
        mimeType: String
    ): Pair<Uri, OutputStream>? {
        val safeName = sanitizeFileName(fileName)
        if (mimeType.startsWith("audio/")) {
            val audioDir = File(context.filesDir, "received_voice").apply {
                if (!exists()) mkdirs()
            }
            val destFile = uniqueFile(audioDir, safeName)
            return Uri.fromFile(destFile) to FileOutputStream(destFile)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collection = when {
                mimeType.startsWith("image/") -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                mimeType.startsWith("video/") -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                else -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }
            val relativeDir = when {
                mimeType.startsWith("image/") -> "${Environment.DIRECTORY_PICTURES}/BlueChat"
                mimeType.startsWith("video/") -> "${Environment.DIRECTORY_MOVIES}/BlueChat"
                else -> "${Environment.DIRECTORY_DOWNLOADS}/BlueChat"
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(collection, values)
            if (uri != null) {
                val stream = resolver.openOutputStream(uri)
                if (stream != null) {
                    return uri to stream
                }
            }
        }

        val downloadsDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "received")
        if (!downloadsDir.exists()) downloadsDir.mkdirs()
        val destFile = uniqueFile(downloadsDir, safeName)
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            destFile
        )
        return uri to FileOutputStream(destFile)
    }

    fun finalizeSavedFile(context: Context, uri: Uri) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri.scheme == "content") {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            runCatching {
                context.contentResolver.update(uri, values, null, null)
            }
        }
    }

    fun deleteIncompleteFile(context: Context, uri: Uri) {
        runCatching {
            if (uri.scheme == "content") {
                context.contentResolver.delete(uri, null, null)
            } else if (uri.scheme == "file") {
                uri.path?.let { File(it).delete() }
            }
        }
    }

    fun openFileIntent(context: Context, uriString: String, mimeType: String?) {
        val uri = Uri.parse(uriString)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType ?: "*/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            context.startActivity(Intent.createChooser(intent, "Open with"))
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format("%.2f GB", bytes / gb)
            bytes >= mb -> String.format("%.2f MB", bytes / mb)
            bytes >= kb -> String.format("%.1f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun formatDurationMs(durationMs: Long): String {
        val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return String.format("%02d:%02d", mins, secs)
    }

    private fun sanitizeFileName(raw: String): String {
        return raw.replace(Regex("[^a-zA-Z0-9._\\- ]"), "_").ifBlank { "file_${System.currentTimeMillis()}" }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var index = 1
        while (candidate.exists()) {
            candidate = File(dir, "${base}_$index$ext")
            index++
        }
        return candidate
    }

    private fun guessMimeType(name: String): String {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".mp4") -> "video/mp4"
            lower.endsWith(".m4a") -> "audio/mp4"
            lower.endsWith(".mp3") -> "audio/mpeg"
            lower.endsWith(".aac") -> "audio/aac"
            lower.endsWith(".pdf") -> "application/pdf"
            lower.endsWith(".zip") -> "application/zip"
            else -> "application/octet-stream"
        }
    }
}
