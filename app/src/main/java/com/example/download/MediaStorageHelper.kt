package com.example.download

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.example.data.DownloadedMediaEntity
import com.example.data.SocialPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.Normalizer
import java.util.Locale

data class ProbedVideoMetadata(
    val durationMs: Long,
    val resolution: String,
    val thumbnailPath: String?
)

object MediaStorageHelper {
    fun getDownloadsDir(context: Context): File =
        File(context.filesDir, "downloads").apply { mkdirs() }

    fun getThumbnailsDir(context: Context): File =
        File(context.filesDir, "thumbnails").apply { mkdirs() }

    fun buildDownloadFileName(mediaId: Long, platform: SocialPlatform, title: String): String {
        val prefix = when (platform) {
            SocialPlatform.INSTAGRAM -> "IG"
            SocialPlatform.FACEBOOK -> "FB"
            SocialPlatform.DIRECT -> "VID"
        }
        val normalized = Normalizer.normalize(title, Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
        val safeTitle = normalized
            .replace(Regex("[^A-Za-z0-9_-]+"), "_")
            .trim('_')
            .take(28)
            .ifBlank { "video" }
        return "${prefix}_${safeTitle}_$mediaId.mp4"
    }

    suspend fun extractMetadataAndThumbnail(
        context: Context,
        videoFile: File,
        mediaId: Long
    ): ProbedVideoMetadata = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        var durationMs = 0L
        var resolution = ""
        var thumbnailPath: String? = null

        try {
            retriever.setDataSource(videoFile.absolutePath)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            if (width > 0 && height > 0) {
                resolution = "${width}×${height}"
            }

            val frameTimeUs = if (durationMs > 1500L) 1_000_000L else 0L
            val frame = retriever.getFrameAtTime(frameTimeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L)
            if (frame != null) {
                val thumbFile = File(getThumbnailsDir(context), "thumb_$mediaId.jpg")
                FileOutputStream(thumbFile).use { out ->
                    frame.compress(Bitmap.CompressFormat.JPEG, 85, out)
                }
                frame.recycle()
                thumbnailPath = thumbFile.absolutePath
            }
        } catch (_: Exception) {
            // Leave metadata defaults if video container headers are incomplete
        } finally {
            runCatching { retriever.release() }
        }

        ProbedVideoMetadata(
            durationMs = durationMs,
            resolution = resolution,
            thumbnailPath = thumbnailPath
        )
    }

    suspend fun saveToGallery(
        context: Context,
        localFilePath: String,
        displayName: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val sourceFile = File(localFilePath)
            if (!sourceFile.exists() || sourceFile.length() == 0L) {
                throw IllegalStateException("Arquivo local não encontrado para salvar na galeria.")
            }

            val fileName = if (displayName.endsWith(".mp4", ignoreCase = true)) {
                displayName
            } else {
                "$displayName.mp4"
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(
                        MediaStore.Video.Media.RELATIVE_PATH,
                        "${Environment.DIRECTORY_MOVIES}/VidiSave"
                    )
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val uri = resolver.insert(collection, values)
                    ?: throw IllegalStateException("Falha ao criar item na galeria.")

                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        FileInputStream(sourceFile).use { input ->
                            input.copyTo(out)
                        }
                    } ?: throw IllegalStateException("Falha ao gravar na galeria.")

                    values.clear()
                    values.put(MediaStore.Video.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    uri.toString()
                } catch (t: Throwable) {
                    resolver.delete(uri, null, null)
                    throw t
                }
            } else {
                @Suppress("DEPRECATION")
                val moviesDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                    "VidiSave"
                ).apply { mkdirs() }
                val destFile = File(moviesDir, fileName)
                sourceFile.copyTo(destFile, overwrite = true)
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(destFile.absolutePath),
                    arrayOf("video/mp4"),
                    null
                )
                Uri.fromFile(destFile).toString()
            }
        }
    }

    suspend fun exportToUri(
        context: Context,
        localFilePath: String,
        destinationUri: Uri
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val sourceFile = File(localFilePath)
            if (!sourceFile.exists() || sourceFile.length() == 0L) {
                throw IllegalStateException("Arquivo offline indisponível.")
            }
            context.contentResolver.openOutputStream(destinationUri)?.use { output ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(output)
                }
            } ?: throw IllegalStateException("Não foi possível abrir o destino escolhido.")
            Unit
        }
    }

    fun shareVideo(context: Context, media: DownloadedMediaEntity): Boolean {
        return runCatching {
            val file = File(media.localFilePath)
            val shareUri: Uri = if (file.exists()) {
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file
                )
            } else if (!media.galleryUri.isNullOrBlank()) {
                Uri.parse(media.galleryUri)
            } else {
                return false
            }

            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, shareUri)
                putExtra(Intent.EXTRA_SUBJECT, media.title)
                putExtra(Intent.EXTRA_TEXT, "${media.title} — Baixado com VidiSave")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(shareIntent, "Compartilhar vídeo").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> String.format(Locale.getDefault(), "%.2f GB", gb)
            mb >= 1.0 -> String.format(Locale.getDefault(), "%.1f MB", mb)
            else -> String.format(Locale.getDefault(), "%.0f KB", kb)
        }
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return ""
        val mbPerSec = bytesPerSec / (1024.0 * 1024.0)
        return if (mbPerSec >= 1.0) {
            String.format(Locale.getDefault(), "%.1f MB/s", mbPerSec)
        } else {
            val kbPerSec = bytesPerSec / 1024.0
            String.format(Locale.getDefault(), "%.0f KB/s", kbPerSec)
        }
    }

    fun formatDuration(durationMs: Long): String {
        if (durationMs <= 0L) return ""
        val totalSeconds = durationMs / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
        }
    }
}
