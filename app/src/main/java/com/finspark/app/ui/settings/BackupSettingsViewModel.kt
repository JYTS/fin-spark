package com.finspark.app.ui.settings

import android.content.ContentResolver
import android.net.Uri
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
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BackupSettingsUiState(
    val serverUrl: String = "",
    val remoteDir: String = "FinSpark",
    val username: String = "",
    val password: String = "",
    val hasHydratedForm: Boolean = false,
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

    // Mask password to prevent accidental leakage in logs/crash reports
    override fun toString(): String =
        "BackupSettingsUiState(serverUrl=$serverUrl, remoteDir=$remoteDir, username=$username, password=***, isBusy=$isBusy, snapshots=${remoteSnapshots.size})"
}

class BackupSettingsViewModel(
    private val encryptedSettingsStore: EncryptedSettingsStore,
    private val jsonBackupManager: JsonBackupManager,
    private val csvExporter: CsvExporter,
    private val webDavClient: WebDavClient,
    private val clock: Clock,
    private val zoneId: ZoneId,
    internal val allowHttpForTesting: Boolean = false,
) : ViewModel() {

    private val _uiState = MutableStateFlow(BackupSettingsUiState())
    val uiState: StateFlow<BackupSettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            encryptedSettingsStore.observeWebDavConfig().collect { configState ->
                if (configState.isCorrupted) {
                    encryptedSettingsStore.clearCorruptedWebDavConfigIfNeeded()
                }
                val cfg = configState.config
                _uiState.update { state ->
                    val shouldHydrate = !state.hasHydratedForm && cfg != null
                    state.copy(
                        serverUrl = if (shouldHydrate) cfg!!.serverUrl else state.serverUrl,
                        remoteDir = if (shouldHydrate) cfg!!.remoteDir.ifBlank { "FinSpark" } else state.remoteDir,
                        username = if (shouldHydrate) cfg!!.username else state.username,
                        password = if (shouldHydrate) cfg!!.password else state.password,
                        hasHydratedForm = state.hasHydratedForm || shouldHydrate,
                        lastBackupAtText = cfg?.lastBackupAtEpochMillis?.let { formatTimestamp(it) },
                        decryptionResetBanner = configState.wasClearedDueToDecryptionFailure,
                    )
                }
            }
        }
    }

    fun suggestJsonBackupFileName(): String {
        val ts = clock.instant().atZone(zoneId).format(FILE_TIMESTAMP_FORMAT)
        return "finspark_backup_$ts.json"
    }

    fun suggestCsvExportFileName(): String {
        val ts = clock.instant().atZone(zoneId).format(FILE_TIMESTAMP_FORMAT)
        return "finspark_ledger_$ts.csv"
    }

    fun updateServerUrl(value: String) {
        _uiState.update { it.copy(serverUrl = value.take(256), hasHydratedForm = true) }
    }

    fun updateRemoteDir(value: String) {
        _uiState.update { it.copy(remoteDir = value.take(128), hasHydratedForm = true) }
    }

    fun updateUsername(value: String) {
        _uiState.update { it.copy(username = value.take(128), hasHydratedForm = true) }
    }

    fun updatePassword(value: String) {
        _uiState.update { it.copy(password = value.take(256), hasHydratedForm = true) }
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
            _uiState.update {
                it.copy(
                    serverUrl = "",
                    remoteDir = "FinSpark",
                    username = "",
                    password = "",
                    hasHydratedForm = true,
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

    fun exportJsonToUri(uri: Uri, contentResolver: ContentResolver) {
        runExclusive("正在导出 JSON 全量备份…") {
            val exported = jsonBackupManager.exportJson()
            val ok = writeUtf8ToUri(contentResolver, uri, exported.json)
            setFeedback(
                if (ok) {
                    "已导出 JSON 备份（${exported.transactionCount} 笔流水）"
                } else {
                    "导出失败：写入所选文件失败"
                },
            )
        }
    }

    fun exportCsvToUri(uri: Uri, contentResolver: ContentResolver) {
        runExclusive("正在导出 CSV 账单…") {
            val exported = csvExporter.exportCsv()
            val ok = writeUtf8ToUri(contentResolver, uri, exported.contentWithBom)
            setFeedback(
                if (ok) {
                    "已导出 CSV 账单（${exported.rowCount} 笔流水，UTF-8 BOM）"
                } else {
                    "导出失败：写入所选文件失败"
                },
            )
        }
    }

    fun readLocalJsonFromUri(uri: Uri, contentResolver: ContentResolver) {
        runExclusive("正在读取备份文件…") {
            when (val read = readBoundedUtf8FromUri(contentResolver, uri, MAX_BACKUP_FILE_BYTES)) {
                is BoundedReadResult.Success -> {
                    if (read.content.isBlank()) {
                        setFeedback("恢复失败：所选备份文件为空")
                    } else {
                        _uiState.update { it.copy(pendingLocalRestoreJson = read.content) }
                    }
                }
                BoundedReadResult.TooLarge -> setFeedback("恢复失败：所选文件超过 10 MB 限制")
                BoundedReadResult.Failed -> setFeedback("恢复失败：读取备份文件失败")
            }
        }
    }

    fun requestLocalJsonRestore(rawJson: String) {
        if (rawJson.isBlank()) {
            setFeedback("恢复失败：所选备份文件为空")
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
        val validationError = validateWebDavForm(config)
        if (validationError != null) {
            _uiState.update { it.copy(pendingEmptyUploadConfirm = false, feedbackMessage = validationError) }
            return
        }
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

    private suspend fun writeUtf8ToUri(
        contentResolver: ContentResolver,
        uri: Uri,
        content: String,
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(content.toByteArray(StandardCharsets.UTF_8))
                out.flush()
            } ?: error("Cannot open output stream")
        }.isSuccess
    }

    private suspend fun readBoundedUtf8FromUri(
        contentResolver: ContentResolver,
        uri: Uri,
        maxBytes: Int,
    ): BoundedReadResult = withContext(Dispatchers.IO) {
        try {
            val input = contentResolver.openInputStream(uri) ?: return@withContext BoundedReadResult.Failed
            input.use { stream ->
                val buffer = ByteArray(8192)
                val out = ByteArrayOutputStream()
                var total = 0
                while (true) {
                    val count = stream.read(buffer)
                    if (count <= 0) break
                    total += count
                    if (total > maxBytes) {
                        return@withContext BoundedReadResult.TooLarge
                    }
                    out.write(buffer, 0, count)
                }
                BoundedReadResult.Success(String(out.toByteArray(), StandardCharsets.UTF_8))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            BoundedReadResult.Failed
        }
    }

    private sealed interface BoundedReadResult {
        data class Success(val content: String) : BoundedReadResult
        data object TooLarge : BoundedReadResult
        data object Failed : BoundedReadResult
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
        !allowHttpForTesting && !config.serverUrl.startsWith("https://", ignoreCase = true) ->
            "出于安全策略，WebDAV 仅支持 HTTPS 地址"
        allowHttpForTesting && !config.serverUrl.startsWith("https://", ignoreCase = true) &&
            !config.serverUrl.startsWith("http://", ignoreCase = true) ->
            "请填写有效的 WebDAV 服务地址"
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
        private const val MAX_BACKUP_FILE_BYTES: Int = 10 * 1024 * 1024 // 10 MB
        private val DISPLAY_TIME_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        private val FILE_TIMESTAMP_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
    }
}
