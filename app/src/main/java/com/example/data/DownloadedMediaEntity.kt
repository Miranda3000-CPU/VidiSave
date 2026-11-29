package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "downloaded_media")
data class DownloadedMediaEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sourceUrl: String,
    val resolvedVideoUrl: String = "",
    val platform: SocialPlatform,
    val title: String,
    val author: String = "",
    val qualityLabel: String = VideoQuality.HD.shortLabel,
    val resolution: String = "",
    val durationMs: Long = 0L,
    val fileSizeBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val progress: Int = 0,
    val speedBytesPerSec: Long = 0L,
    val localFilePath: String = "",
    val thumbnailPath: String? = null,
    val galleryUri: String? = null,
    val isSavedToGallery: Boolean = false,
    val autoSaveToGallery: Boolean = false,
    val status: DownloadStatus = DownloadStatus.EXTRACTING,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)
