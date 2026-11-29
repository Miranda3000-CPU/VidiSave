package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.AppDatabase
import com.example.data.DownloadStatus
import com.example.data.DownloadedMediaEntity
import com.example.data.MediaRepository
import com.example.data.SocialPlatform
import com.example.data.UserPreferencesRepository
import com.example.data.UserSettings
import com.example.data.VideoQuality
import com.example.download.MediaStorageHelper
import com.example.download.VideoDownloadService
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.util.Calendar

enum class HistoryFilter(val labelRes: Int) {
    ALL(R.string.filter_all),
    INSTAGRAM(R.string.filter_instagram),
    FACEBOOK(R.string.filter_facebook),
    IN_GALLERY(R.string.filter_gallery)
}

data class HistorySection(
    val title: String,
    val items: List<DownloadedMediaEntity>
)

sealed interface UiMessageEvent {
    data class Snackbar(val message: String) : UiMessageEvent
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext
    private val db = AppDatabase.getInstance(context)
    private val repository = MediaRepository(db.downloadedMediaDao())
    private val prefsRepo = UserPreferencesRepository(context)

    private val _urlInput = MutableStateFlow("")
    val urlInput: StateFlow<String> = _urlInput.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedFilter = MutableStateFlow(HistoryFilter.ALL)
    val selectedFilter: StateFlow<HistoryFilter> = _selectedFilter.asStateFlow()

    private val _pendingExportMedia = MutableStateFlow<DownloadedMediaEntity?>(null)
    val pendingExportMedia: StateFlow<DownloadedMediaEntity?> = _pendingExportMedia.asStateFlow()

    private val _events = MutableSharedFlow<UiMessageEvent>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    val settings: StateFlow<UserSettings> = prefsRepo.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserSettings())

    val allMedia: StateFlow<List<DownloadedMediaEntity>> = repository.allMedia
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeDownloads: StateFlow<List<DownloadedMediaEntity>> = repository.activeDownloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentCompleted: StateFlow<List<DownloadedMediaEntity>> = repository.completedMedia
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val filteredHistorySections: StateFlow<List<HistorySection>> = combine(
        allMedia,
        _searchQuery,
        _selectedFilter
    ) { list, query, filter ->
        val trimmedQuery = query.trim().lowercase()
        val filtered = list.filter { item ->
            val matchesFilter = when (filter) {
                HistoryFilter.ALL -> true
                HistoryFilter.INSTAGRAM -> item.platform == SocialPlatform.INSTAGRAM
                HistoryFilter.FACEBOOK -> item.platform == SocialPlatform.FACEBOOK
                HistoryFilter.IN_GALLERY -> item.isSavedToGallery
            }
            val matchesQuery = trimmedQuery.isEmpty() ||
                item.title.lowercase().contains(trimmedQuery) ||
                item.author.lowercase().contains(trimmedQuery) ||
                item.sourceUrl.lowercase().contains(trimmedQuery)
            matchesFilter && matchesQuery
        }
        groupByDateSections(filtered)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun observeMediaById(id: Long) = repository.observeById(id)

    fun updateUrlInput(newUrl: String) {
        _urlInput.value = newUrl
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun selectFilter(filter: HistoryFilter) {
        _selectedFilter.value = filter
    }

    fun setPreferredQuality(quality: VideoQuality) {
        viewModelScope.launch {
            prefsRepo.setPreferredQuality(quality)
        }
    }

    fun setAutoSaveToGallery(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setAutoSaveToGallery(enabled)
        }
    }

    fun startDownload(rawUrl: String = _urlInput.value) {
        val cleanUrl = extractFirstUrl(rawUrl)
        val platform = SocialPlatform.detectFromUrl(cleanUrl)
        if (platform == null) {
            emitSnackbar(context.getString(R.string.msg_invalid_url))
            return
        }

        val currentSettings = settings.value
        viewModelScope.launch {
            val mediaId = repository.createQueuedDownload(
                sourceUrl = cleanUrl,
                platform = platform,
                quality = currentSettings.preferredQuality,
                autoSaveToGallery = currentSettings.autoSaveToGallery
            )
            _urlInput.value = ""
            VideoDownloadService.enqueueDownload(
                context = context,
                mediaId = mediaId,
                quality = currentSettings.preferredQuality
            )
        }
    }

    fun cancelDownload(mediaId: Long) {
        VideoDownloadService.cancelDownload(context, mediaId)
    }

    fun retryDownload(media: DownloadedMediaEntity) {
        val currentQuality = settings.value.preferredQuality
        viewModelScope.launch {
            repository.resetForRetry(media.id, currentQuality)
            VideoDownloadService.enqueueDownload(context, media.id, currentQuality)
        }
    }

    fun saveToGallery(media: DownloadedMediaEntity) {
        if (media.status != DownloadStatus.COMPLETED) return
        viewModelScope.launch {
            val fileName = MediaStorageHelper.buildDownloadFileName(
                mediaId = media.id,
                platform = media.platform,
                title = media.title
            )
            val result = MediaStorageHelper.saveToGallery(
                context = context,
                localFilePath = media.localFilePath,
                displayName = fileName
            )
            result.onSuccess { uri ->
                repository.markSavedToGallery(media.id, uri)
                emitSnackbar(context.getString(R.string.msg_saved_gallery))
            }.onFailure { err ->
                emitSnackbar(err.message ?: context.getString(R.string.msg_export_failed))
            }
        }
    }

    fun prepareExport(media: DownloadedMediaEntity): String {
        _pendingExportMedia.value = media
        return MediaStorageHelper.buildDownloadFileName(
            mediaId = media.id,
            platform = media.platform,
            title = media.title
        )
    }

    fun completeExportToUri(destinationUri: Uri?) {
        val media = _pendingExportMedia.value
        _pendingExportMedia.value = null
        if (media == null || destinationUri == null) return

        viewModelScope.launch {
            val result = MediaStorageHelper.exportToUri(
                context = context,
                localFilePath = media.localFilePath,
                destinationUri = destinationUri
            )
            result.onSuccess {
                emitSnackbar(context.getString(R.string.msg_exported_local))
            }.onFailure {
                emitSnackbar(context.getString(R.string.msg_export_failed))
            }
        }
    }

    fun shareMedia(media: DownloadedMediaEntity) {
        val ok = MediaStorageHelper.shareVideo(context, media)
        if (!ok) {
            emitSnackbar(context.getString(R.string.msg_share_error))
        }
    }

    fun deleteMedia(media: DownloadedMediaEntity) {
        viewModelScope.launch {
            repository.deleteMedia(media)
        }
    }

    fun isLocalFileAvailable(media: DownloadedMediaEntity): Boolean {
        return media.localFilePath.isNotBlank() && File(media.localFilePath).exists()
    }

    fun emitSnackbar(message: String) {
        _events.tryEmit(UiMessageEvent.Snackbar(message))
    }

    private fun extractFirstUrl(text: String): String {
        val trimmed = text.trim()
        val match = Regex("""https?://\S+""").find(trimmed)
        return match?.value ?: trimmed
    }

    private fun groupByDateSections(items: List<DownloadedMediaEntity>): List<HistorySection> {
        if (items.isEmpty()) return emptyList()

        val startOfToday = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val startOfYesterday = startOfToday - 24L * 60L * 60L * 1000L

        val today = mutableListOf<DownloadedMediaEntity>()
        val yesterday = mutableListOf<DownloadedMediaEntity>()
        val older = mutableListOf<DownloadedMediaEntity>()

        items.forEach { item ->
            when {
                item.createdAt >= startOfToday -> today.add(item)
                item.createdAt >= startOfYesterday -> yesterday.add(item)
                else -> older.add(item)
            }
        }

        return buildList {
            if (today.isNotEmpty()) add(HistorySection("Hoje", today))
            if (yesterday.isNotEmpty()) add(HistorySection("Ontem", yesterday))
            if (older.isNotEmpty()) add(HistorySection("Mais antigos", older))
        }
    }
}
