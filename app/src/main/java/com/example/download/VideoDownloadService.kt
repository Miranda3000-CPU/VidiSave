package com.example.download

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.example.data.AppDatabase
import com.example.data.MediaRepository
import com.example.data.VideoQuality
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class VideoDownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<Long, Job>()

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(InMemoryCookieJar())
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private val extractor by lazy { SocialVideoExtractor(applicationContext, httpClient) }
    private val repository by lazy {
        MediaRepository(AppDatabase.getInstance(applicationContext).downloadedMediaDao())
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_DOWNLOAD -> {
                val mediaId = intent.getLongExtra(EXTRA_MEDIA_ID, -1L)
                val qualityName = intent.getStringExtra(EXTRA_QUALITY) ?: VideoQuality.HD.name
                val quality = VideoQuality.entries.firstOrNull { it.name == qualityName } ?: VideoQuality.HD
                if (mediaId > 0L) {
                    promoteToForeground(mediaId, "Preparando download…", 0, 0L, 0L, indeterminate = true)
                    startDownloadJob(mediaId, quality)
                }
            }
            ACTION_CANCEL_DOWNLOAD -> {
                val mediaId = intent.getLongExtra(EXTRA_MEDIA_ID, -1L)
                if (mediaId > 0L) {
                    activeJobs.remove(mediaId)?.cancel()
                    serviceScope.launch {
                        repository.markFailed(mediaId, "Download cancelado pelo usuário.")
                        stopIfIdle()
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun promoteToForeground(
        mediaId: Long,
        title: String,
        progress: Int,
        downloadedBytes: Long,
        totalBytes: Long,
        indeterminate: Boolean
    ) {
        val notification = NotificationHelper.buildProgressNotification(
            context = this,
            mediaId = mediaId,
            title = title,
            progress = progress,
            downloadedBytes = downloadedBytes,
            totalBytes = totalBytes,
            indeterminate = indeterminate
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NotificationHelper.FOREGROUND_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NotificationHelper.FOREGROUND_NOTIFICATION_ID, notification)
        }
    }

    private fun updateForegroundNotification(
        mediaId: Long,
        title: String,
        progress: Int,
        downloadedBytes: Long,
        totalBytes: Long,
        indeterminate: Boolean
    ) {
        if (!NotificationHelper.hasNotificationPermission(this)) return
        val notification = NotificationHelper.buildProgressNotification(
            context = this,
            mediaId = mediaId,
            title = title,
            progress = progress,
            downloadedBytes = downloadedBytes,
            totalBytes = totalBytes,
            indeterminate = indeterminate
        )
        NotificationManagerCompat.from(this)
            .notify(NotificationHelper.FOREGROUND_NOTIFICATION_ID, notification)
    }

    private fun startDownloadJob(mediaId: Long, preferredQuality: VideoQuality) {
        if (activeJobs.containsKey(mediaId)) return

        val job = serviceScope.launch {
            var tempFile: File? = null
            try {
                val item = repository.getById(mediaId) ?: return@launch
                updateForegroundNotification(
                    mediaId = mediaId,
                    title = item.title,
                    progress = 0,
                    downloadedBytes = 0L,
                    totalBytes = 0L,
                    indeterminate = true
                )

                val extraction = extractor.extract(item.sourceUrl)
                val (streamUrl, resolvedQualityLabel) = extraction.selectUrl(preferredQuality)
                if (streamUrl.isBlank()) {
                    throw ExtractionException("Nenhum fluxo de vídeo válido encontrado.")
                }

                repository.updateResolvedMetadata(
                    id = mediaId,
                    title = extraction.title,
                    author = extraction.author,
                    resolvedUrl = streamUrl,
                    qualityLabel = resolvedQualityLabel
                )

                val fileName = MediaStorageHelper.buildDownloadFileName(
                    mediaId = mediaId,
                    platform = extraction.platform,
                    title = extraction.title
                )
                val targetFile = File(MediaStorageHelper.getDownloadsDir(applicationContext), fileName)
                val partialFile = File(targetFile.parentFile, "$fileName.part")
                tempFile = partialFile

                val referer = when (extraction.platform) {
                    com.example.data.SocialPlatform.FACEBOOK -> "https://www.facebook.com/"
                    com.example.data.SocialPlatform.INSTAGRAM -> "https://www.instagram.com/"
                    com.example.data.SocialPlatform.DIRECT -> item.sourceUrl
                }
                val downloadUserAgent = if (extraction.platform == com.example.data.SocialPlatform.INSTAGRAM) {
                    SocialVideoExtractor.MOBILE_UA
                } else {
                    SocialVideoExtractor.DESKTOP_UA
                }
                val request = Request.Builder()
                    .url(streamUrl)
                    .header("User-Agent", downloadUserAgent)
                    .header("Referer", referer)
                    .header("Accept", "video/mp4,video/*;q=0.9,*/*;q=0.8")
                    .header("Accept-Encoding", "identity")
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw ExtractionException("O servidor de mídia recusou o download (HTTP ${response.code}). Gere o link novamente e tente outra vez.")
                    }
                    val body = response.body ?: throw ExtractionException("Resposta de vídeo vazia.")
                    val contentType = response.header("Content-Type").orEmpty().lowercase()
                    if (contentType.contains("text/html") || contentType.contains("application/json")) {
                        throw ExtractionException("O Instagram retornou uma página em vez do vídeo. O link pode ter expirado ou exigir acesso público.")
                    }
                    val totalBytes = body.contentLength().coerceAtLeast(0L)
                    val input = body.byteStream()

                    FileOutputStream(partialFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var bytesCopied = 0L
                        var lastReportTime = System.currentTimeMillis()
                        var bytesSinceLastReport = 0L
                        var lastReportedProgress = -1

                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            bytesCopied += read
                            bytesSinceLastReport += read

                            val now = System.currentTimeMillis()
                            val elapsedMs = now - lastReportTime
                            val progress = if (totalBytes > 0L) {
                                ((bytesCopied * 100L) / totalBytes).toInt().coerceIn(0, 99)
                            } else {
                                0
                            }

                            if (elapsedMs >= 250L || (progress != lastReportedProgress && progress % 2 == 0)) {
                                val speed = if (elapsedMs > 0L) {
                                    (bytesSinceLastReport * 1000L) / elapsedMs
                                } else {
                                    0L
                                }
                                repository.updateProgress(
                                    id = mediaId,
                                    progress = progress,
                                    downloadedBytes = bytesCopied,
                                    fileSizeBytes = if (totalBytes > 0L) totalBytes else bytesCopied,
                                    speedBytesPerSec = speed
                                )
                                updateForegroundNotification(
                                    mediaId = mediaId,
                                    title = extraction.title,
                                    progress = progress,
                                    downloadedBytes = bytesCopied,
                                    totalBytes = totalBytes,
                                    indeterminate = totalBytes <= 0L
                                )
                                lastReportTime = now
                                bytesSinceLastReport = 0L
                                lastReportedProgress = progress
                            }
                        }
                    }

                    if (!partialFile.renameTo(targetFile)) {
                        partialFile.copyTo(targetFile, overwrite = true)
                        partialFile.delete()
                    }

                    val finalSize = targetFile.length()
                    if (finalSize <= 0L) {
                        targetFile.delete()
                        throw ExtractionException("O arquivo recebido está vazio. Tente extrair o vídeo novamente.")
                    }
                    val metadata = MediaStorageHelper.extractMetadataAndThumbnail(
                        context = applicationContext,
                        videoFile = targetFile,
                        mediaId = mediaId
                    )

                    var galleryUri: String? = null
                    var savedToGallery = false
                    if (item.autoSaveToGallery) {
                        val galleryResult = MediaStorageHelper.saveToGallery(
                            context = applicationContext,
                            localFilePath = targetFile.absolutePath,
                            displayName = fileName
                        )
                        galleryResult.onSuccess { uri ->
                            galleryUri = uri
                            savedToGallery = true
                        }
                    }

                    repository.markCompleted(
                        id = mediaId,
                        localFilePath = targetFile.absolutePath,
                        thumbnailPath = metadata.thumbnailPath,
                        fileSizeBytes = finalSize,
                        durationMs = metadata.durationMs,
                        resolution = metadata.resolution.ifBlank { resolvedQualityLabel },
                        galleryUri = galleryUri,
                        isSavedToGallery = savedToGallery
                    )

                    NotificationHelper.showCompletedNotification(
                        context = applicationContext,
                        mediaId = mediaId,
                        title = extraction.title,
                        savedToGallery = savedToGallery
                    )
                }
            } catch (_: CancellationException) {
                tempFile?.delete()
            } catch (e: Exception) {
                tempFile?.delete()
                val msg = e.message ?: "Erro ao baixar o vídeo."
                repository.markFailed(mediaId, msg)
                NotificationHelper.showFailedNotification(applicationContext, mediaId, msg)
            } finally {
                activeJobs.remove(mediaId)
                stopIfIdle()
            }
        }
        activeJobs[mediaId] = job
    }

    private fun stopIfIdle() {
        if (activeJobs.isEmpty()) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START_DOWNLOAD = "com.example.download.START"
        const val ACTION_CANCEL_DOWNLOAD = "com.example.download.CANCEL"
        const val EXTRA_MEDIA_ID = "extra_media_id"
        const val EXTRA_QUALITY = "extra_quality"

        fun enqueueDownload(context: Context, mediaId: Long, quality: VideoQuality) {
            val intent = Intent(context, VideoDownloadService::class.java).apply {
                action = ACTION_START_DOWNLOAD
                putExtra(EXTRA_MEDIA_ID, mediaId)
                putExtra(EXTRA_QUALITY, quality.name)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun cancelDownload(context: Context, mediaId: Long) {
            val intent = Intent(context, VideoDownloadService::class.java).apply {
                action = ACTION_CANCEL_DOWNLOAD
                putExtra(EXTRA_MEDIA_ID, mediaId)
            }
            context.startService(intent)
        }
    }
}
