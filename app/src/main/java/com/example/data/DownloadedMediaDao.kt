package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadedMediaDao {
    @Query("SELECT * FROM downloaded_media ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadedMediaEntity>>

    @Query("SELECT * FROM downloaded_media WHERE status IN ('EXTRACTING', 'DOWNLOADING') ORDER BY createdAt DESC")
    fun observeActive(): Flow<List<DownloadedMediaEntity>>

    @Query("SELECT * FROM downloaded_media WHERE status = 'COMPLETED' ORDER BY createdAt DESC")
    fun observeCompleted(): Flow<List<DownloadedMediaEntity>>

    @Query("SELECT * FROM downloaded_media WHERE id = :id LIMIT 1")
    fun observeById(id: Long): Flow<DownloadedMediaEntity?>

    @Query("SELECT * FROM downloaded_media WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): DownloadedMediaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: DownloadedMediaEntity): Long

    @Query(
        "UPDATE downloaded_media SET title = :title, author = :author, resolvedVideoUrl = :resolvedUrl, " +
            "qualityLabel = :qualityLabel, status = :status WHERE id = :id"
    )
    suspend fun updateResolvedMetadata(
        id: Long,
        title: String,
        author: String,
        resolvedUrl: String,
        qualityLabel: String,
        status: DownloadStatus
    )

    @Query(
        "UPDATE downloaded_media SET progress = :progress, downloadedBytes = :downloadedBytes, " +
            "fileSizeBytes = :fileSizeBytes, speedBytesPerSec = :speedBytesPerSec, status = :status WHERE id = :id"
    )
    suspend fun updateProgress(
        id: Long,
        progress: Int,
        downloadedBytes: Long,
        fileSizeBytes: Long,
        speedBytesPerSec: Long,
        status: DownloadStatus
    )

    @Query(
        "UPDATE downloaded_media SET status = 'COMPLETED', progress = 100, localFilePath = :localFilePath, " +
            "thumbnailPath = :thumbnailPath, fileSizeBytes = :fileSizeBytes, downloadedBytes = :fileSizeBytes, " +
            "durationMs = :durationMs, resolution = :resolution, galleryUri = :galleryUri, " +
            "isSavedToGallery = :isSavedToGallery, speedBytesPerSec = 0, errorMessage = NULL WHERE id = :id"
    )
    suspend fun markCompleted(
        id: Long,
        localFilePath: String,
        thumbnailPath: String?,
        fileSizeBytes: Long,
        durationMs: Long,
        resolution: String,
        galleryUri: String?,
        isSavedToGallery: Boolean
    )

    @Query(
        "UPDATE downloaded_media SET status = 'FAILED', speedBytesPerSec = 0, errorMessage = :errorMessage WHERE id = :id"
    )
    suspend fun markFailed(id: Long, errorMessage: String)

    @Query("UPDATE downloaded_media SET isSavedToGallery = 1, galleryUri = :galleryUri WHERE id = :id")
    suspend fun markSavedToGallery(id: Long, galleryUri: String)

    @Query("DELETE FROM downloaded_media WHERE id = :id")
    suspend fun deleteById(id: Long)
}
