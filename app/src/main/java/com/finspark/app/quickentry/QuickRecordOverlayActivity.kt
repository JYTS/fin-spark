package com.finspark.app.quickentry

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.finspark.app.FinSparkApp
import com.finspark.app.MainActivity
import com.finspark.app.ui.FinSparkViewModelFactory
import com.finspark.app.ui.ai.AiRecordInputMode
import com.finspark.app.ui.ai.AiRecordViewModel
import com.finspark.app.ui.ledger.QuickRecordBottomSheet
import com.finspark.app.ui.ledger.QuickRecordEntryTab
import com.finspark.app.ui.ledger.QuickRecordViewModel
import com.finspark.app.ui.navigation.FinSparkRoutes
import com.finspark.app.ui.theme.FinSparkTheme
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

private sealed interface OverlayRequest {
    data class OpenTab(
        val tab: QuickRecordEntryTab,
        val prefillText: String? = null,
        val autoLaunchPicker: Boolean = false,
    ) : OverlayRequest

    data class SharedImageUri(val uri: Uri) : OverlayRequest
    data class ScreenshotToken(val token: String) : OverlayRequest
    data class ErrorNotice(val message: String) : OverlayRequest
}

/**
 * Translucent half-screen quick-record overlay Activity.
 * Does NOT pull MainActivity to foreground; finishes cleanly back to the caller app (e.g. Meituan).
 *
 * Security invariants:
 * - For exported `ACTION_SEND` intents, strictly accepts ONLY `content://` URIs (rejects `file://`).
 * - Consumes Option C screenshots strictly via single-use in-memory [QuickScreenshotHolder] tokens.
 * - Ignores `FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY` so stale intents are never re-parsed.
 */
class QuickRecordOverlayActivity : ComponentActivity() {

    private val requestChannel = Channel<OverlayRequest>(Channel.BUFFERED)
    private val requests = requestChannel.receiveAsFlow()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null &&
            (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0
        ) {
            dispatchIncomingIntent(intent)
        }

        setContent {
            FinSparkTheme {
                val context = LocalContext.current
                val quickRecordViewModel: QuickRecordViewModel =
                    viewModel(factory = FinSparkViewModelFactory.Factory)
                val aiRecordViewModel: AiRecordViewModel =
                    viewModel(factory = FinSparkViewModelFactory.Factory)

                val quickState by quickRecordViewModel.uiState.collectAsStateWithLifecycle()
                val aiState by aiRecordViewModel.uiState.collectAsStateWithLifecycle()

                var activeTab by rememberSaveable { mutableStateOf(QuickRecordEntryTab.MANUAL) }
                var autoPickerConsumed by rememberSaveable { mutableStateOf(false) }

                val photoPickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.PickVisualMedia(),
                ) { uri ->
                    if (uri != null) {
                        activeTab = QuickRecordEntryTab.AI_IMAGE
                        aiRecordViewModel.selectAndAutoParseImage(uri)
                    }
                }

                var formInitialized by rememberSaveable { mutableStateOf(false) }

                LaunchedEffect(Unit) {
                    if (!formInitialized) {
                        formInitialized = true
                        quickRecordViewModel.openForCreate(LocalDate.now())
                    }
                }

                LaunchedEffect(requests) {
                    requests.collect { req ->
                        when (req) {
                            is OverlayRequest.OpenTab -> {
                                quickRecordViewModel.openForCreate(LocalDate.now())
                                activeTab = req.tab
                                when (req.tab) {
                                    QuickRecordEntryTab.AI_TEXT -> aiRecordViewModel.setInputMode(AiRecordInputMode.TEXT)
                                    QuickRecordEntryTab.AI_IMAGE -> aiRecordViewModel.setInputMode(AiRecordInputMode.IMAGE)
                                    QuickRecordEntryTab.MANUAL -> Unit
                                }
                                if (!req.prefillText.isNullOrBlank()) {
                                    aiRecordViewModel.updateTextInput(req.prefillText)
                                }
                                if (req.autoLaunchPicker && !autoPickerConsumed) {
                                    autoPickerConsumed = true
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                    )
                                }
                            }
                            is OverlayRequest.SharedImageUri -> {
                                quickRecordViewModel.openForCreate(LocalDate.now())
                                activeTab = QuickRecordEntryTab.AI_IMAGE
                                aiRecordViewModel.selectAndAutoParseImage(req.uri)
                            }
                            is OverlayRequest.ScreenshotToken -> {
                                (applicationContext as? FinSparkApp)?.container?.persistentBarCoordinator?.cancelScreenshotNotice()
                                val bytes = QuickScreenshotHolder.consume(req.token)
                                quickRecordViewModel.openForCreate(LocalDate.now())
                                activeTab = QuickRecordEntryTab.AI_IMAGE
                                if (bytes != null) {
                                    aiRecordViewModel.selectAndAutoParseImageBytes(bytes)
                                } else {
                                    Toast.makeText(context, "截图已过期，请重新截屏或从相册选图", Toast.LENGTH_SHORT).show()
                                }
                            }
                            is OverlayRequest.ErrorNotice -> {
                                Toast.makeText(context, req.message, Toast.LENGTH_SHORT).show()
                                activeTab = QuickRecordEntryTab.MANUAL
                                quickRecordViewModel.openForCreate(LocalDate.now())
                            }
                        }
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    QuickRecordBottomSheet(
                        uiState = quickState,
                        noteInput = quickRecordViewModel.noteInputState,
                        aiTextInput = aiRecordViewModel.textInputState,
                        aiImageHintInput = aiRecordViewModel.imageHintInputState,
                        aiDraftAmounts = aiRecordViewModel.draftAmountStates,
                        aiDraftNotes = aiRecordViewModel.draftNoteStates,
                        onDismiss = { finish() },
                        onSelectType = quickRecordViewModel::selectType,
                        onSelectCategory = quickRecordViewModel::selectCategory,
                        onDigit = quickRecordViewModel::onDigit,
                        onDot = quickRecordViewModel::onDot,
                        onOperator = quickRecordViewModel::onOperator,
                        onBackspace = quickRecordViewModel::onBackspace,
                        onSelectDate = quickRecordViewModel::selectDate,
                        onUpdateNote = quickRecordViewModel::updateNote,
                        onToggleTag = quickRecordViewModel::toggleTag,
                        onCreateTag = quickRecordViewModel::createAndSelectTag,
                        onTogglePeriodicFixed = quickRecordViewModel::togglePeriodicFixed,
                        onQuickUpdateMatchedTransaction = {
                            quickRecordViewModel.updateMatchedTransactionDirectly(
                                currentHomeMonth = YearMonth.now(),
                                onSaved = { _, _ ->
                                    val app = applicationContext as? FinSparkApp
                                    app?.container?.persistentBarCoordinator?.scheduleSummaryRefresh()
                                    Toast.makeText(context, "已更新原记录", Toast.LENGTH_SHORT).show()
                                    finish()
                                },
                            )
                        },
                        onQuickDismissDuplicateDialog = quickRecordViewModel::dismissDuplicateConfirmDialog,
                        onQuickResolveDuplicateAndSave = { resolution ->
                            quickRecordViewModel.resolveDuplicateAndSave(
                                resolution = resolution,
                                onSaved = { _, stayedOpen ->
                                    val app = applicationContext as? FinSparkApp
                                    app?.container?.persistentBarCoordinator?.scheduleSummaryRefresh()
                                    if (!stayedOpen) {
                                        val msg = if (resolution == com.finspark.app.domain.dedup.DraftDuplicateResolution.UPDATE_EXISTING) {
                                            "已更新原记录"
                                        } else {
                                            "已记账"
                                        }
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        finish()
                                    }
                                },
                            )
                        },
                        zoneId = (applicationContext as? FinSparkApp)?.container?.zoneId ?: java.time.ZoneId.systemDefault(),
                        onSave = { keepOpen ->
                            quickRecordViewModel.save(
                                keepOpen = keepOpen,
                                currentHomeMonth = YearMonth.now(),
                                onSaved = { _, stayedOpen ->
                                    val app = applicationContext as? FinSparkApp
                                    app?.container?.persistentBarCoordinator?.scheduleSummaryRefresh()
                                    if (!stayedOpen) {
                                        Toast.makeText(context, "已记账", Toast.LENGTH_SHORT).show()
                                        finish()
                                    }
                                },
                            )
                        },
                        onDelete = { finish() },
                        aiUiState = aiState,
                        activeEntryTab = activeTab,
                        onSelectEntryTab = { tab ->
                            activeTab = tab
                            when (tab) {
                                QuickRecordEntryTab.AI_TEXT -> aiRecordViewModel.setInputMode(AiRecordInputMode.TEXT)
                                QuickRecordEntryTab.AI_IMAGE -> aiRecordViewModel.setInputMode(AiRecordInputMode.IMAGE)
                                QuickRecordEntryTab.MANUAL -> Unit
                            }
                        },
                        onAiUpdateTextInput = aiRecordViewModel::updateTextInput,
                        onAiUpdateImageHint = aiRecordViewModel::updateImageHint,
                        onAiSelectScreenshotUri = aiRecordViewModel::selectScreenshotUri,
                        onAiParseText = aiRecordViewModel::parseText,
                        onAiParseScreenshot = aiRecordViewModel::parseScreenshot,
                        onAiCancelParsing = aiRecordViewModel::cancelParsing,
                        onAiClearDrafts = aiRecordViewModel::clearDrafts,
                        onAiUpdateDraftType = aiRecordViewModel::updateDraftType,
                        onAiUpdateDraftAmount = aiRecordViewModel::updateDraftAmount,
                        onAiUpdateDraftCategory = aiRecordViewModel::updateDraftCategory,
                        onAiUpdateDraftDate = aiRecordViewModel::updateDraftDate,
                        onAiUpdateDraftNote = aiRecordViewModel::updateDraftNote,
                        onAiToggleDraftTag = aiRecordViewModel::toggleDraftTag,
                        onAiRemoveSuggestedTag = aiRecordViewModel::removeSuggestedTag,
                        onAiCreateTagForDraft = aiRecordViewModel::createAndSelectTagForDraft,
                        onAiRemoveDraft = aiRecordViewModel::removeDraft,
                        onAiAdoptCategorySuggestion = aiRecordViewModel::adoptCategorySuggestion,
                        onAiUpdateDraftResolution = aiRecordViewModel::updateDraftResolution,
                        onAiCommitDrafts = {
                            aiRecordViewModel.commitAllDrafts { summary ->
                                val app = applicationContext as? FinSparkApp
                                if (summary.totalMutatedCount > 0) {
                                    app?.container?.persistentBarCoordinator?.scheduleSummaryRefresh()
                                }
                                val msg = when {
                                    summary.totalMutatedCount == 0 && summary.skippedCount > 0 ->
                                        "已忽略 ${summary.skippedCount} 笔重复记录"
                                    summary.createdCount > 0 && summary.updatedCount > 0 ->
                                        "已新增 ${summary.createdCount} 笔，更新 ${summary.updatedCount} 笔"
                                    summary.updatedCount > 0 ->
                                        "已更新补全 ${summary.updatedCount} 笔原记录"
                                    else ->
                                        "已确认入账 ${summary.createdCount} 笔"
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                finish()
                            }
                        },
                        onOpenAiModelSettings = {
                            val mainIntent = Intent(this@QuickRecordOverlayActivity, MainActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                                putExtra(QuickEntryConstants.EXTRA_OPEN_ROUTE, FinSparkRoutes.SETTINGS_AI_MODELS)
                            }
                            startActivity(mainIntent)
                            finish()
                        },
                        onAiAddCustomRule = aiRecordViewModel::addCustomRule,
                        onAiUpdateCustomRule = aiRecordViewModel::updateCustomRule,
                        onAiToggleCustomRule = aiRecordViewModel::toggleCustomRule,
                        onAiDeleteCustomRule = aiRecordViewModel::deleteCustomRule,
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) {
            dispatchIncomingIntent(intent)
        }
    }

    private fun dispatchIncomingIntent(intent: Intent?) {
        if (intent == null) return

        // 1. System ACTION_SEND image share (exported: strictly require content:// scheme)
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("image/") == true) {
            val sharedUri = extractSharedImageUri(intent)
            if (sharedUri != null && ContentResolver.SCHEME_CONTENT.equals(sharedUri.scheme, ignoreCase = true)) {
                requestChannel.trySend(OverlayRequest.SharedImageUri(sharedUri))
            } else {
                requestChannel.trySend(OverlayRequest.ErrorNotice("仅支持通过系统相册或截屏分享的有效图片"))
            }
            return
        }

        // 2. Option C in-memory single-use screenshot token
        val token = intent.getStringExtra(QuickEntryConstants.EXTRA_SCREENSHOT_TOKEN)
        if (!token.isNullOrBlank()) {
            intent.removeExtra(QuickEntryConstants.EXTRA_SCREENSHOT_TOKEN)
            requestChannel.trySend(OverlayRequest.ScreenshotToken(token))
            return
        }

        // 3. Explicit tab / prefill / auto-picker launch
        val startTab = when (intent.getStringExtra(QuickEntryConstants.EXTRA_START_TAB)) {
            QuickEntryConstants.TAB_AI_TEXT -> QuickRecordEntryTab.AI_TEXT
            QuickEntryConstants.TAB_AI_IMAGE -> QuickRecordEntryTab.AI_IMAGE
            else -> QuickRecordEntryTab.MANUAL
        }
        val prefillText = intent.getStringExtra(QuickEntryConstants.EXTRA_PREFILL_TEXT)
        val autoLaunchPicker = intent.getBooleanExtra(QuickEntryConstants.EXTRA_AUTO_LAUNCH_PICKER, false)
        requestChannel.trySend(
            OverlayRequest.OpenTab(
                tab = startTab,
                prefillText = prefillText,
                autoLaunchPicker = autoLaunchPicker,
            ),
        )
    }

    companion object {
        internal fun extractSharedImageUri(intent: Intent): Uri? =
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri

        internal fun isAllowedSharedUri(uri: Uri?): Boolean =
            uri != null && ContentResolver.SCHEME_CONTENT.equals(uri.scheme, ignoreCase = true)
    }
}
