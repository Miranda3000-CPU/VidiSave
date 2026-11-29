package com.example

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.download.NotificationHelper
import com.example.ui.VidiSaveApp
import com.example.ui.theme.VidiSaveTheme

class MainActivity : ComponentActivity() {
    private var incomingSharedUrl by mutableStateOf<String?>(null)
    private var openMediaId by mutableStateOf<Long?>(null)
    private var openHistory by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Enforce light system bar styling across the entire app
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        )
        NotificationHelper.ensureChannels(this)
        handleIncomingIntent(intent)

        setContent {
            VidiSaveTheme {
                VidiSaveApp(
                    sharedIncomingUrl = incomingSharedUrl,
                    openMediaIdFromNotification = openMediaId,
                    openHistoryFromNotification = openHistory,
                    onConsumedExternalIntents = {
                        incomingSharedUrl = null
                        openMediaId = null
                        openHistory = false
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullOrBlank()) {
                val urlMatch = Regex("""https?://\S+""").find(sharedText)?.value ?: sharedText.trim()
                incomingSharedUrl = urlMatch
            }
        }
        val mediaIdExtra = intent.getLongExtra(NotificationHelper.EXTRA_OPEN_MEDIA_ID, -1L)
        if (mediaIdExtra > 0L) {
            openMediaId = mediaIdExtra
        }
        if (intent.getBooleanExtra(NotificationHelper.EXTRA_OPEN_HISTORY, false)) {
            openHistory = true
        }
    }
}
