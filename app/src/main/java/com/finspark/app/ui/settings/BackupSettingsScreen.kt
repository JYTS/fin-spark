package com.finspark.app.ui.settings

import android.content.res.Configuration
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.finspark.app.data.local.backup.WebDavSnapshot
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.FinSparkTheme
import com.finspark.app.ui.theme.tabularNums
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BackupSettingsRoute(
    uiState: BackupSettingsUiState,
    onBack: () -> Unit,
    viewModel: BackupSettingsViewModel,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingWriteContent by remember { mutableStateOf<String?>(null) }
    var pendingWriteLabel by remember { mutableStateOf("文件") }

    val createJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val payload = pendingWriteContent
        pendingWriteContent = null
        if (uri != null && payload != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(payload.toByteArray(StandardCharsets.UTF_8))
                            out.flush()
                        } ?: error("无法打开写入流")
                    }.isSuccess
                }
                viewModel.reportExportResult(ok, if (ok) "已导出 $pendingWriteLabel" else "写入文件失败")
            }
        }
    }

    val createCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        val payload = pendingWriteContent
        pendingWriteContent = null
        if (uri != null && payload != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(payload.toByteArray(StandardCharsets.UTF_8))
                            out.flush()
                        } ?: error("无法打开写入流")
                    }.isSuccess
                }
                viewModel.reportExportResult(ok, if (ok) "已导出 $pendingWriteLabel" else "写入文件失败")
            }
        }
    }

    val openJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val raw = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            input.bufferedReader(StandardCharsets.UTF_8).readText()
                        }
                    }.getOrNull()
                }
                if (raw == null) {
                    viewModel.reportExportResult(false, "读取备份文件失败")
                } else {
                    viewModel.requestLocalJsonRestore(raw)
                }
            }
        }
    }

    BackupSettingsScreen(
        uiState = uiState,
        onBack = onBack,
        onExportJsonClick = {
            viewModel.prepareLocalJsonExport { fileName, content ->
                pendingWriteContent = content
                pendingWriteLabel = fileName
                createJsonLauncher.launch(fileName)
            }
        },
        onRestoreJsonClick = {
            openJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        },
        onExportCsvClick = {
            viewModel.prepareLocalCsvExport { fileName, contentWithBom ->
                pendingWriteContent = contentWithBom
                pendingWriteLabel = fileName
                createCsvLauncher.launch(fileName)
            }
        },
        onUpdateServerUrl = viewModel::updateServerUrl,
        onUpdateRemoteDir = viewModel::updateRemoteDir,
        onUpdateUsername = viewModel::updateUsername,
        onUpdatePassword = viewModel::updatePassword,
        onSaveWebDavConfig = viewModel::saveWebDavConfig,
        onClearWebDavConfig = viewModel::clearWebDavConfig,
        onTestConnection = viewModel::testWebDavConnection,
        onUploadSnapshot = viewModel::requestWebDavUpload,
        onRefreshSnapshots = viewModel::refreshRemoteSnapshots,
        onSelectSnapshotToRestore = viewModel::requestWebDavRestore,
        onConfirmEmptyUpload = viewModel::confirmEmptyWebDavUpload,
        onDismissEmptyUpload = viewModel::dismissEmptyUploadConfirm,
        onConfirmLocalRestore = viewModel::confirmLocalJsonRestore,
        onDismissLocalRestore = viewModel::dismissLocalJsonRestore,
        onConfirmRemoteRestore = viewModel::confirmWebDavRestore,
        onDismissRemoteRestore = viewModel::dismissWebDavRestore,
        onDismissResetBanner = viewModel::dismissDecryptionResetBanner,
        onConsumeFeedback = viewModel::consumeFeedback,
    )
}

@Composable
fun BackupSettingsScreen(
    uiState: BackupSettingsUiState,
    onBack: () -> Unit,
    onExportJsonClick: () -> Unit,
    onRestoreJsonClick: () -> Unit,
    onExportCsvClick: () -> Unit,
    onUpdateServerUrl: (String) -> Unit,
    onUpdateRemoteDir: (String) -> Unit,
    onUpdateUsername: (String) -> Unit,
    onUpdatePassword: (String) -> Unit,
    onSaveWebDavConfig: () -> Unit,
    onClearWebDavConfig: () -> Unit,
    onTestConnection: () -> Unit,
    onUploadSnapshot: () -> Unit,
    onRefreshSnapshots: () -> Unit,
    onSelectSnapshotToRestore: (WebDavSnapshot) -> Unit,
    onConfirmEmptyUpload: () -> Unit,
    onDismissEmptyUpload: () -> Unit,
    onConfirmLocalRestore: () -> Unit,
    onDismissLocalRestore: () -> Unit,
    onConfirmRemoteRestore: () -> Unit,
    onDismissRemoteRestore: () -> Unit,
    onDismissResetBanner: () -> Unit,
    onConsumeFeedback: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var passwordVisible by remember { mutableStateOf(false) }

    LaunchedEffect(uiState.feedbackMessage) {
        val message = uiState.feedbackMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        onConsumeFeedback()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .statusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Text(
                        text = "本地导出与 WebDAV 备份",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                if (uiState.isBusy) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (uiState.decryptionResetBanner) {
                item(key = "decryption_banner") {
                    Surface(
                        shape = RoundedCornerShape(FinSparkDesign.CardCorner),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Text(
                                text = "检测到加密凭据已失效（如系统密钥重置），已安全清空旧配置，请重新填写 WebDAV 信息。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = onDismissResetBanner) {
                                Text("知道了", color = MaterialTheme.colorScheme.onErrorContainer)
                            }
                        }
                    }
                }
            }

            // Local Backup & CSV Export Card
            item(key = "local_backup") {
                Surface(
                    shape = RoundedCornerShape(FinSparkDesign.CardCorner),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "本地备份与导出",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        )
                        HorizontalDivider(
                            thickness = FinSparkDesign.BorderWidth,
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                        LocalActionRow(
                            icon = Icons.Rounded.Download,
                            title = "导出 JSON 全量备份",
                            subtitle = "仅含分类、标签与流水数据，不含任何密钥或 AI 缓存",
                            enabled = !uiState.isBusy,
                            onClick = onExportJsonClick,
                        )
                        HorizontalDivider(
                            thickness = FinSparkDesign.BorderWidth,
                            color = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.padding(start = 64.dp),
                        )
                        LocalActionRow(
                            icon = Icons.Rounded.FileUpload,
                            title = "从本地 JSON 恢复",
                            subtitle = "完整校验后在事务内覆盖回填并保留原始 ID",
                            enabled = !uiState.isBusy,
                            onClick = onRestoreJsonClick,
                        )
                        HorizontalDivider(
                            thickness = FinSparkDesign.BorderWidth,
                            color = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.padding(start = 64.dp),
                        )
                        LocalActionRow(
                            icon = Icons.Rounded.TableChart,
                            title = "导出 CSV 账单",
                            subtitle = "UTF-8 BOM 编码，Excel 直接打开不乱码",
                            enabled = !uiState.isBusy,
                            onClick = onExportCsvClick,
                        )
                    }
                }
            }

            // WebDAV Encrypted Config Card
            item(key = "webdav_config") {
                Surface(
                    shape = RoundedCornerShape(FinSparkDesign.CardCorner),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "WebDAV 快照同步（HTTPS）",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            if (uiState.lastBackupAtText != null) {
                                Text(
                                    text = "上次：${uiState.lastBackupAtText}",
                                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        OutlinedTextField(
                            value = uiState.serverUrl,
                            onValueChange = onUpdateServerUrl,
                            singleLine = true,
                            label = { Text("服务地址（仅支持 https://）") },
                            placeholder = { Text("https://dav.jianguoyun.com/dav/") },
                            shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = uiState.remoteDir,
                            onValueChange = onUpdateRemoteDir,
                            singleLine = true,
                            label = { Text("远端目录") },
                            placeholder = { Text("FinSpark") },
                            shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = uiState.username,
                            onValueChange = onUpdateUsername,
                            singleLine = true,
                            label = { Text("账号 / 用户名") },
                            shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = uiState.password,
                            onValueChange = onUpdatePassword,
                            singleLine = true,
                            label = { Text("应用专用密码（Tink 加密存储）") },
                            visualTransformation = if (passwordVisible) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            trailingIcon = {
                                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                    Icon(
                                        imageVector = if (passwordVisible) {
                                            Icons.Rounded.VisibilityOff
                                        } else {
                                            Icons.Rounded.Visibility
                                        },
                                        contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                                    )
                                }
                            },
                            shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = onSaveWebDavConfig,
                                enabled = !uiState.isBusy,
                                shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("保存配置")
                            }
                            OutlinedButton(
                                onClick = onTestConnection,
                                enabled = !uiState.isBusy,
                                shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("测试连接")
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = onUploadSnapshot,
                                enabled = !uiState.isBusy,
                                shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CloudUpload,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.size(6.dp))
                                Text("上传快照")
                            }
                            OutlinedButton(
                                onClick = onRefreshSnapshots,
                                enabled = !uiState.isBusy,
                                shape = RoundedCornerShape(FinSparkDesign.ControlCorner),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.size(6.dp))
                                Text("远端快照")
                            }
                        }

                        if (uiState.serverUrl.isNotBlank() || uiState.username.isNotBlank() || uiState.password.isNotBlank()) {
                            TextButton(
                                onClick = onClearWebDavConfig,
                                enabled = !uiState.isBusy,
                                colors = ButtonDefaults.textButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error,
                                ),
                            ) {
                                Text("清除已保存的 WebDAV 凭据")
                            }
                        }
                    }
                }
            }

            // Remote Snapshots Card
            item(key = "remote_snapshots") {
                Surface(
                    shape = RoundedCornerShape(FinSparkDesign.CardCorner),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "云端历史快照",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "${uiState.remoteSnapshots.size} 个",
                                style = MaterialTheme.typography.labelSmall.tabularNums(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        HorizontalDivider(
                            thickness = FinSparkDesign.BorderWidth,
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                        if (uiState.remoteSnapshots.isEmpty()) {
                            Text(
                                text = "点击上方「远端快照」拉取云端备份列表，点击任意快照可覆盖恢复。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        } else {
                            uiState.remoteSnapshots.forEachIndexed { index, snapshot ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !uiState.isBusy) {
                                            onSelectSnapshotToRestore(snapshot)
                                        }
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primaryContainer),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.CloudDone,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(19.dp),
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = snapshot.fileName,
                                            style = MaterialTheme.typography.bodySmall.tabularNums(),
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        val meta = listOfNotNull(
                                            snapshot.sizeBytes?.let { formatBytes(it) },
                                            snapshot.lastModified,
                                        ).joinToString(" · ")
                                        if (meta.isNotEmpty()) {
                                            Text(
                                                text = meta,
                                                style = MaterialTheme.typography.labelSmall.tabularNums(),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    Icon(
                                        imageVector = Icons.Rounded.CloudDownload,
                                        contentDescription = "从此快照恢复",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                if (index < uiState.remoteSnapshots.lastIndex) {
                                    HorizontalDivider(
                                        thickness = FinSparkDesign.BorderWidth,
                                        color = MaterialTheme.colorScheme.outlineVariant,
                                        modifier = Modifier.padding(start = 64.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (uiState.pendingEmptyUploadConfirm) {
        AlertDialog(
            onDismissRequest = onDismissEmptyUpload,
            title = { Text("当前账本暂无流水") },
            text = { Text("本地流水记录为 0 笔。确定仍要将当前空账本作为快照上传至 WebDAV 吗？") },
            confirmButton = {
                Button(onClick = onConfirmEmptyUpload) {
                    Text("仍要上传")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissEmptyUpload) {
                    Text("取消")
                }
            },
        )
    }

    if (uiState.pendingLocalRestoreJson != null) {
        AlertDialog(
            onDismissRequest = onDismissLocalRestore,
            title = { Text("确认覆盖本地账本？") },
            text = { Text("将校验所选 JSON 并在事务内替换本地分类、标签与全部流水（不影响 WebDAV 等加密配置）。") },
            confirmButton = {
                Button(
                    onClick = onConfirmLocalRestore,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("确认恢复")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissLocalRestore) {
                    Text("取消")
                }
            },
        )
    }

    uiState.pendingRestoreSnapshot?.let { snap ->
        AlertDialog(
            onDismissRequest = onDismissRemoteRestore,
            title = { Text("从云端快照恢复？") },
            text = { Text("将下载并校验「${snap.fileName}」，并在事务内覆盖本地分类、标签与流水数据。") },
            confirmButton = {
                Button(
                    onClick = onConfirmRemoteRestore,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("确认恢复")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissRemoteRestore) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun LocalActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(19.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> "${bytes / (1024L * 1024L)} MB"
    bytes >= 1024L -> "${bytes / 1024L} KB"
    else -> "$bytes B"
}

private fun previewBackupState(): BackupSettingsUiState = BackupSettingsUiState(
    serverUrl = "https://dav.jianguoyun.com/dav/",
    remoteDir = "FinSpark",
    username = "user@example.com",
    password = "••••••••",
    lastBackupAtText = "2026-12-22 12:15",
    remoteSnapshots = listOf(
        WebDavSnapshot("finspark_backup_20261222_121530.json", 4096L, "Tue, 22 Dec 2026 12:15 GMT"),
        WebDavSnapshot("finspark_backup_20261220_090000.json", 2048L, "Sun, 20 Dec 2026 09:00 GMT"),
    ),
)

@Preview(name = "Backup Settings Light", showBackground = true, widthDp = 360, heightDp = 780)
@Composable
private fun BackupSettingsPreviewLight() {
    FinSparkTheme(darkTheme = false) {
        BackupSettingsScreen(
            uiState = previewBackupState(),
            onBack = {},
            onExportJsonClick = {},
            onRestoreJsonClick = {},
            onExportCsvClick = {},
            onUpdateServerUrl = {},
            onUpdateRemoteDir = {},
            onUpdateUsername = {},
            onUpdatePassword = {},
            onSaveWebDavConfig = {},
            onClearWebDavConfig = {},
            onTestConnection = {},
            onUploadSnapshot = {},
            onRefreshSnapshots = {},
            onSelectSnapshotToRestore = {},
            onConfirmEmptyUpload = {},
            onDismissEmptyUpload = {},
            onConfirmLocalRestore = {},
            onDismissLocalRestore = {},
            onConfirmRemoteRestore = {},
            onDismissRemoteRestore = {},
            onDismissResetBanner = {},
            onConsumeFeedback = {},
        )
    }
}

@Preview(
    name = "Backup Settings Dark",
    showBackground = true,
    widthDp = 360,
    heightDp = 780,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun BackupSettingsPreviewDark() {
    FinSparkTheme(darkTheme = true) {
        BackupSettingsScreen(
            uiState = previewBackupState(),
            onBack = {},
            onExportJsonClick = {},
            onRestoreJsonClick = {},
            onExportCsvClick = {},
            onUpdateServerUrl = {},
            onUpdateRemoteDir = {},
            onUpdateUsername = {},
            onUpdatePassword = {},
            onSaveWebDavConfig = {},
            onClearWebDavConfig = {},
            onTestConnection = {},
            onUploadSnapshot = {},
            onRefreshSnapshots = {},
            onSelectSnapshotToRestore = {},
            onConfirmEmptyUpload = {},
            onDismissEmptyUpload = {},
            onConfirmLocalRestore = {},
            onDismissLocalRestore = {},
            onConfirmRemoteRestore = {},
            onDismissRemoteRestore = {},
            onDismissResetBanner = {},
            onConsumeFeedback = {},
        )
    }
}
