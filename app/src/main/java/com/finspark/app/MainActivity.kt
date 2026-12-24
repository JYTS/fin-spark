package com.finspark.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.finspark.app.capture.AutoCaptureDeepLinkParser
import com.finspark.app.capture.AutoCaptureNotificationHelper
import com.finspark.app.quickentry.QuickEntryConstants
import com.finspark.app.ui.navigation.FinSparkAppRoot
import com.finspark.app.ui.theme.FinSparkTheme
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

sealed interface AppEntryEvent {
    data class OpenPendingCapture(val captureId: Long) : AppEntryEvent
    data class EditTransaction(val transactionId: Long) : AppEntryEvent
    data class HandleDeepLink(val uri: Uri) : AppEntryEvent
    data class OpenRoute(val route: String) : AppEntryEvent
}

class MainActivity : ComponentActivity() {

    private val entryEventChannel = Channel<AppEntryEvent>(Channel.BUFFERED)
    private val entryEvents = entryEventChannel.receiveAsFlow()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null &&
            (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0
        ) {
            handleIncomingIntent(intent)
        }
        setContent {
            FinSparkTheme {
                FinSparkAppRoot(entryEvents = entryEvents)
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
        val captureId = intent.getLongExtra(AutoCaptureNotificationHelper.EXTRA_PENDING_CAPTURE_ID, -1L)
        if (captureId > 0L) {
            intent.removeExtra(AutoCaptureNotificationHelper.EXTRA_PENDING_CAPTURE_ID)
            entryEventChannel.trySend(AppEntryEvent.OpenPendingCapture(captureId))
            return
        }
        val editTxId = intent.getLongExtra(AutoCaptureNotificationHelper.EXTRA_EDIT_TRANSACTION_ID, -1L)
        if (editTxId > 0L) {
            intent.removeExtra(AutoCaptureNotificationHelper.EXTRA_EDIT_TRANSACTION_ID)
            entryEventChannel.trySend(AppEntryEvent.EditTransaction(editTxId))
            return
        }
        val openRoute = intent.getStringExtra(QuickEntryConstants.EXTRA_OPEN_ROUTE)
        if (!openRoute.isNullOrBlank()) {
            intent.removeExtra(QuickEntryConstants.EXTRA_OPEN_ROUTE)
            entryEventChannel.trySend(AppEntryEvent.OpenRoute(openRoute))
            return
        }
        val uri = intent.data ?: return
        if (intent.action == Intent.ACTION_VIEW &&
            AutoCaptureDeepLinkParser.SCHEME.equals(uri.scheme, ignoreCase = true) &&
            AutoCaptureDeepLinkParser.HOST.equals(uri.host, ignoreCase = true)
        ) {
            entryEventChannel.trySend(AppEntryEvent.HandleDeepLink(uri))
        }
    }
}
