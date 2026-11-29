package com.example.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

class MediaRepository(private val dao: DownloadedMediaDao) {
    val allMedia: Flow<List<DownloadedMediaEntity>> = dao.observeAll()
    val activeDownloads: Flow<List<DownloadedMediaEntity>> = dao.observeActive()
    val completedMedia: Flow<List<DownloadedMediaEntity>> = dao.observeCompleted()

    fun observeById(id: Long): Flow<DownloadedMediaEntity?> = dao.observeById(id)

    suspend fun getById(id: Long): DownloadedMediaEntity? = dao.getById(id)

    suspend fun createQueuedDownload(
        sourceUrl: String,
        platform: SocialPlatform,
        quality: VideoQuality,
        autoSaveToGallery: Boolean
    ): Long {
        val placeholderTitle = when (platform) {
            SocialPlatform.INSTAGRAM -> "Vídeo do Instagram"
            SocialPlatform.FACEBOOK -> "Vídeo do Facebook"
            SocialPlatform.DIRECT -> "Vídeo HD"
        }
        return dao.insert(
            DownloadedMediaEntity(
                sourceUrl = sourceUrl,
                platform = platform,
                title = placeholderTitle,
                qualityLabel = quality.shortLabel,
                autoSaveToGallery = autoSaveToGallery,
                status = DownloadStatus.EXTRACTING,
                progress = 0
            )
        )
    }

    suspend fun updateResolvedMetadata(
        id: Long,
        title: String,
        author: String,
        resolvedUrl: String,
        qualityLabel: String
    ) {
        dao.updateResolvedMetadata(
            id = id,
            title = title,
            author = author,
            resolvedUrl = resolvedUrl,
            qualityLabel = qualityLabel,
            status = DownloadStatus.DOWNLOADING
        )
    }

    suspend fun updateProgress(
        id: Long,
        progress: Int,
        downloadedBytes: Long,
        fileSizeBytes: Long,
        speedBytesPerSec: Long
    ) {
        dao.updateProgress(
            id = id,
            progress = progress.coerceIn(0, 100),
            downloadedBytes = downloadedBytes,
            fileSizeBytes = fileSizeBytes,
            speedBytesPerSec = speedBytesPerSec,
            status = DownloadStatus.DOWNLOADING
        )
    }

    suspend fun markCompleted(
        id: Long,
        localFilePath: String,
        thumbnailPath: String?,
        fileSizeBytes: Long,
        durationMs: Long,
        resolution: String,
        galleryUri: String?,
        isSavedToGallery: Boolean
    ) {
        dao.markCompleted(
            id = id,
            localFilePath = localFilePath,
            thumbnailPath = thumbnailPath,
            fileSizeBytes = fileSizeBytes,
            durationMs = durationMs,
            resolution = resolution,
            galleryUri = galleryUri,
            isSavedToGallery = isSavedToGallery
        )
    }

    suspend fun markFailed(id: Long, errorMessage: String) {
        dao.markFailed(id, errorMessage)
    }

    suspend fun markSavedToGallery(id: Long, galleryUri: String) {
        dao.markSavedToGallery(id, galleryUri)
    }

    suspend fun resetForRetry(id: Long, quality: VideoQuality) {
        val current = dao.getById(id) ?: return
        dao.insert(
            current.copy(
                status = DownloadStatus.EXTRACTING,
                progress = 0,
                downloadedBytes = 0L,
                speedBytesPerSec = 0L,
                errorMessage = null,
                qualityLabel = quality.shortLabel
            )
        )
    }

    suspend fun deleteMedia(entity: DownloadedMediaEntity) {
        withContext(Dispatchers.IO) {
            if (entity.localFilePath.isNotBlank()) {
                runCatching { File(entity.localFilePath).delete() }
            }
            if (!entity.thumbnailPath.isNullOrBlank()) {
                runCatching { File(entity.thumbnailPath).delete() }
            }
        }
        dao.deleteById(entity.id)
    }
}
