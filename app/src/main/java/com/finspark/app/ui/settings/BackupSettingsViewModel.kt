package com.finspark.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.finspark.app.data.local.backup.CsvExporter
import com.finspark.app.data.local.backup.JsonBackupManager
import com.finspark.app.data.local.backup.RestoreBackupResult
import com.finspark.app.data.local.backup.WebDavClient
import com.finspark.app.data.local.backup.WebDavResult
import com.finspark.app.data.local.backup.WebDavSnapshot
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.local.prefs.WebDavConfig
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BackupSettingsUiState(
    val serverUrl: String = "",
    val remoteDir: String = "FinSpark",
    val username: String = "",
    val password: String = "",
    val lastBackupAtText: String? = null,
    val decryptionResetBanner: Boolean = false,
    val isBusy: Boolean = false,
    val busyLabel: String? = null,
    val remoteSnapshots: List<WebDavSnapshot> = emptyList(),
    val pendingEmptyUploadConfirm: Boolean = false,
    val pendingRestoreSnapshot: WebDavSnapshot? = null,
    val pendingLocalRestoreJson: String? = null,
    val feedbackMessage: String? = null,
) {
    val isWebDavFormValid: Boolean
        get() = serverUrl.trim().isNotEmpty() && username.trim().isNotEmpty() && password.isNotEmpty()
}

class BackupSettingsViewModel(
    private val encryptedSettingsStore: EncryptedSettingsStore,
    private val jsonBackupManager: JsonBackupManager,
    private val csvExporter: CsvExporter,
    private val webDavClient: WebDavClient,
    private val clock: Clock,
    private val zoneId: ZoneId,
) : ViewModel() {

    private val _uiState = MutableStateFlow(BackupSettingsUiState())
    val uiState: StateFlow<BackupSettingsUiState> = _uiState.asStateFlow()

    private var formInitialized = false

    init {
        viewModelScope.launch {
            encryptedSettingsStore.observeWebDavConfig().collect { configState ->
                if (configState.isCorrupted) {
                    encryptedSettingsStore.clearCorruptedWebDavConfigIfNeeded()
                }
                val cfg = configState.config
                _uiState.update { state ->
                    val shouldHydrateForm = !formInitialized && cfg != null
                    if (shouldHydrateForm) formInitialized = true
                    state.copy(
                        serverUrl = if (shouldHydrateForm) cfg!!.serverUrl else state.serverUrl,
                        remoteDir = if (shouldHydrateForm) cfg!!.remoteDir.ifBlank { "FinSpark" } else state.remoteDir,
                        username = if (shouldHydrateForm) cfg!!.username else state.username,
                        password = if (shouldHydrateForm) cfg!!.password else state.password,
                        lastBackupAtText = cfg?.lastBackupAtEpochMillis?.let { formatTimestamp(it) },
                        decryptionResetBanner = configState.wasClearedDueToDecryptionFailure,
                    )
                }
            }
        }
    }

    fun updateServerUrl(value: String) {
        formInitialized = true
        _uiState.update { it.copy(serverUrl = value.take(256)) }
    }

    fun updateRemoteDir(value: String) {
        formInitialized = true
        _uiState.update { it.copy(remoteDir = value.take(128)) }
    }

    fun updateUsername(value: String) {
        formInitialized = true
        _uiState.update { it.copy(username = value.take(128)) }
    }

    fun updatePassword(value: String) {
        formInitialized = true
        _uiState.update { it.copy(password = value.take(256)) }
    }

    fun dismissDecryptionResetBanner() {
        encryptedSettingsStore.acknowledgeDecryptionResetNotice()
        _uiState.update { it.copy(decryptionResetBanner = false) }
    }

    fun saveWebDavConfig() {
        val config = currentFormConfig()
        val validationError = validateWebDavForm(config)
        if (validationError != null) {
            setFeedback(validationError)
            return
        }
        runExclusive("正在加密保存 WebDAV 配置…") {
            encryptedSettingsStore.saveWebDavConfig(config)
            setFeedback("WebDAV 配置已使用 Tink 加密保存")
        }
    }

    fun clearWebDavConfig() {
        runExclusive("正在清除 WebDAV 配置…") {
            encryptedSettingsStore.clearWebDavConfig()
            formInitialized = true
            _uiState.update {
                it.copy(
                    serverUrl = "",
                    remoteDir = "FinSpark",
                    username = "",
                    password = "",
                    lastBackupAtText = null,
                    remoteSnapshots = emptyList(),
                    feedbackMessage = "已清除本地 WebDAV 配置",
                )
            }
        }
    }

    fun testWebDavConnection() {
        val config = currentFormConfig()
        val validationError = validateWebDavForm(config)
        if (validationError != null) {
            setFeedback(validationError)
            return
        }
        runExclusive("正在测试 WebDAV 连通性…") {
            when (val res = webDavClient.testConnection(config)) {
                is WebDavResult.Success -> {
                    encryptedSettingsStore.saveWebDavConfig(config)
                    setFeedback("WebDAV 连接成功，配置已加密保存")
                }
                is WebDavResult.Failure -> setFeedback(res.message)
            }
        }
    }

    fun prepareLocalJsonExport(onReady: (fileName: String, content: String) -> Unit) {
        runExclusive("正在生成 JSON 备份…") {
            val exported = jsonBackupManager.exportJson()
            onReady(exported.fileName, exported.json)
        }
    }

    fun prepareLocalCsvExport(onReady: (fileName: String, contentWithBom: String) -> Unit) {
        runExclusive("正在生成 CSV 账单…") {
            val exported = csvExporter.exportCsv()
            onReady(exported.fileName, exported.contentWithBom)
        }
    }

    fun reportExportResult(success: Boolean, message: String) {
        setFeedback(if (success) message else "导出失败：$message")
    }

    fun requestLocalJsonRestore(rawJson: String) {
        if (rawJson.isBlank()) {
            setFeedback("所选文件为空")
            return
        }
        _uiState.update { it.copy(pendingLocalRestoreJson = rawJson) }
    }

    fun dismissLocalJsonRestore() {
        _uiState.update { it.copy(pendingLocalRestoreJson = null) }
    }

    fun confirmLocalJsonRestore() {
        val raw = _uiState.value.pendingLocalRestoreJson ?: return
        _uiState.update { it.copy(pendingLocalRestoreJson = null) }
        runExclusive("正在校验并恢复账本…") {
            when (val result = jsonBackupManager.restoreFromJson(raw)) {
                is RestoreBackupResult.Success ->
                    setFeedback("恢复成功：${result.categoryCount} 分类、${result.tagCount} 标签、${result.transactionCount} 笔流水")
                is RestoreBackupResult.ValidationFailed -> setFeedback("校验失败：${result.reason}")
                is RestoreBackupResult.StorageFailed -> setFeedback(result.reason)
            }
        }
    }

    fun requestWebDavUpload() {
        val config = currentFormConfig()
        val validationError = validateWebDavForm(config)
        if (validationError != null) {
            setFeedback(validationError)
            return
        }
        runExclusive("正在检查本地账本…") {
            val count = jsonBackupManager.countTransactions()
            if (count == 0) {
                _uiState.update { it.copy(pendingEmptyUploadConfirm = true) }
            } else {
                performWebDavUploadInternal(config)
            }
        }
    }

    fun dismissEmptyUploadConfirm() {
        _uiState.update { it.copy(pendingEmptyUploadConfirm = false) }
    }

    fun confirmEmptyWebDavUpload() {
        val config = currentFormConfig()
        _uiState.update { it.copy(pendingEmptyUploadConfirm = false) }
        runExclusive("正在上传空库快照…") {
            performWebDavUploadInternal(config)
        }
    }

    fun refreshRemoteSnapshots() {
        val config = currentFormConfig()
        val validationError = validateWebDavForm(config)
        if (validationError != null) {
            setFeedback(validationError)
            return
        }
        runExclusive("正在获取远端快照列表…") {
            when (val res = webDavClient.listSnapshots(config)) {
                is WebDavResult.Success -> {
                    _uiState.update {
                        it.copy(
                            remoteSnapshots = res.data,
                            feedbackMessage = if (res.data.isEmpty()) "远端目录暂无快照" else "已加载 ${res.data.size} 个远端快照",
                        )
                    }
                }
                is WebDavResult.Failure -> setFeedback(res.message)
            }
        }
    }

    fun requestWebDavRestore(snapshot: WebDavSnapshot) {
        _uiState.update { it.copy(pendingRestoreSnapshot = snapshot) }
    }

    fun dismissWebDavRestore() {
        _uiState.update { it.copy(pendingRestoreSnapshot = null) }
    }

    fun confirmWebDavRestore() {
        val snapshot = _uiState.value.pendingRestoreSnapshot ?: return
        val config = currentFormConfig()
        _uiState.update { it.copy(pendingRestoreSnapshot = null) }
        runExclusive("正在下载并恢复 ${snapshot.fileName}…") {
            when (val download = webDavClient.downloadSnapshot(config, snapshot.fileName)) {
                is WebDavResult.Success -> {
                    when (val restore = jsonBackupManager.restoreFromJson(download.data)) {
                        is RestoreBackupResult.Success ->
                            setFeedback("已从云端恢复：${restore.transactionCount} 笔流水、${restore.categoryCount} 个分类")
                        is RestoreBackupResult.ValidationFailed -> setFeedback("远端快照校验失败：${restore.reason}")
                        is RestoreBackupResult.StorageFailed -> setFeedback(restore.reason)
                    }
                }
                is WebDavResult.Failure -> setFeedback(download.message)
            }
        }
    }

    fun consumeFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    private suspend fun performWebDavUploadInternal(config: WebDavConfig) {
        _uiState.update { it.copy(busyLabel = "正在上传 WebDAV 快照…") }
        val exported = jsonBackupManager.exportJson()
        when (val upload = webDavClient.uploadSnapshot(config, exported.fileName, exported.json)) {
            is WebDavResult.Success -> {
                encryptedSettingsStore.saveWebDavConfig(config)
                encryptedSettingsStore.updateWebDavLastBackupTime(clock.millis())
                val listRes = webDavClient.listSnapshots(config)
                val snapshots = (listRes as? WebDavResult.Success)?.data ?: _uiState.value.remoteSnapshots
                _uiState.update {
                    it.copy(
                        remoteSnapshots = snapshots,
                        feedbackMessage = "快照上传成功：${exported.fileName}（${exported.transactionCount} 笔流水）",
                    )
                }
            }
            is WebDavResult.Failure -> setFeedback(upload.message)
        }
    }

    private fun runExclusive(label: String, block: suspend () -> Unit) {
        var acquired = false
        _uiState.update { state ->
            if (state.isBusy) {
                acquired = false
                state
            } else {
                acquired = true
                state.copy(isBusy = true, busyLabel = label)
            }
        }
        if (!acquired) return

        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                setFeedback("操作失败，请稍后重试")
            } finally {
                _uiState.update { it.copy(isBusy = false, busyLabel = null) }
            }
        }
    }

    private fun currentFormConfig(): WebDavConfig {
        val s = _uiState.value
        return WebDavConfig(
            serverUrl = s.serverUrl.trim(),
            remoteDir = s.remoteDir.trim().ifBlank { "FinSpark" },
            username = s.username.trim(),
            password = s.password,
        )
    }

    private fun validateWebDavForm(config: WebDavConfig): String? = when {
        config.serverUrl.isBlank() -> "请填写 WebDAV 服务地址"
        !config.serverUrl.startsWith("https://", ignoreCase = true) -> "出于安全策略，WebDAV 仅支持 HTTPS 地址"
        config.username.isBlank() -> "请填写 WebDAV 用户名"
        config.password.isBlank() -> "请填写 WebDAV 应用密码"
        else -> null
    }

    private fun formatTimestamp(epochMillis: Long): String =
        Instant.ofEpochMilli(epochMillis).atZone(zoneId).format(DISPLAY_TIME_FORMAT)

    private fun setFeedback(message: String) {
        _uiState.update { it.copy(feedbackMessage = message) }
    }

    companion object {
        private val DISPLAY_TIME_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    }
}
