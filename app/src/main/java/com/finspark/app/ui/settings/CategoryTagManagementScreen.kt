package com.finspark.app.ui.settings

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.finspark.app.data.repository.CategoryWithUsage
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.Tag
import com.finspark.app.domain.model.TransactionType
import com.finspark.app.ui.theme.CategoryColorPalette
import com.finspark.app.ui.theme.CategoryIconBadge
import com.finspark.app.ui.theme.CategoryIconMapper
import com.finspark.app.ui.theme.FinSparkDesign
import com.finspark.app.ui.theme.FinSparkTheme
import com.finspark.app.ui.theme.finSparkTopBarPadding
import com.finspark.app.ui.theme.tabularNums

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoryTagManagementScreen(
    uiState: CategoryTagUiState,
    onBack: () -> Unit,
    onSelectType: (TransactionType) -> Unit,
    onCreateCategory: (name: String, iconKey: String, isPeriodicFixedDefault: Boolean, colorArgb: Long, onSuccess: () -> Unit, onError: (String) -> Unit) -> Unit,
    onRenameCategory: (id: Long, name: String, iconKey: String, isPeriodicFixedDefault: Boolean, colorArgb: Long, onSuccess: () -> Unit, onError: (String) -> Unit) -> Unit,
    onArchiveCategory: (Long) -> Unit,
    onRestoreCategory: (Long) -> Unit,
    onDeleteCategory: (Long, onSuccess: () -> Unit, onError: (String) -> Unit) -> Unit,
    onConfirmRestoreConflict: () -> Unit,
    onDismissConflict: () -> Unit,
    onCreateTag: (name: String, onSuccess: () -> Unit, onError: (String) -> Unit) -> Unit,
    onRenameTag: (id: Long, name: String, onSuccess: () -> Unit, onError: (String) -> Unit) -> Unit,
    onDeleteTag: (id: Long, onSuccess: () -> Unit, onError: (String) -> Unit) -> Unit,
    onConsumeFeedback: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var showCreateCategoryDialog by remember { mutableStateOf(false) }
    var editingCategory by remember { mutableStateOf<CategoryWithUsage?>(null) }
    var showCreateTagDialog by remember { mutableStateOf(false) }
    var editingTag by remember { mutableStateOf<Tag?>(null) }

    LaunchedEffect(uiState.feedbackMessage) {
        val message = uiState.feedbackMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        onConsumeFeedback()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets.union(WindowInsets.displayCutout),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .finSparkTopBarPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Text(
                        text = "分类与标签管理",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .clip(CircleShape)
                        .clickable { showCreateCategoryDialog = true },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "新建分类",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Segmented Expense / Income switch
            item(key = "type_tabs") {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(4.dp),
                    ) {
                        CategoryTypeTab(
                            label = "支出分类（${uiState.expenseActiveCount}）",
                            selected = uiState.selectedType == TransactionType.EXPENSE,
                            onClick = { onSelectType(TransactionType.EXPENSE) },
                            modifier = Modifier.weight(1f),
                        )
                        CategoryTypeTab(
                            label = "收入分类（${uiState.incomeActiveCount}）",
                            selected = uiState.selectedType == TransactionType.INCOME,
                            onClick = { onSelectType(TransactionType.INCOME) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // Active categories card
            item(key = "active_categories") {
                Surface(
                    shape = RoundedCornerShape(FinSparkDesign.CardCorner),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (uiState.activeCategories.isEmpty()) {
                            Text(
                                text = "当前暂无活跃分类",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        } else {
                            uiState.activeCategories.forEachIndexed { index, item ->
                                ActiveCategoryRow(
                                    item = item,
                                    onEdit = { editingCategory = item },
                                    onArchive = { onArchiveCategory(item.category.id) },
                                )
                                if (index < uiState.activeCategories.lastIndex) {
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

            // Archived categories card
            if (uiState.archivedCategories.isNotEmpty()) {
                item(key = "archived_categories") {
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
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "已归档分类（历史流水保留）",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "${uiState.archivedCategories.size}",
                                    style = MaterialTheme.typography.labelMedium.tabularNums(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            HorizontalDivider(
                                thickness = FinSparkDesign.BorderWidth,
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )
                            uiState.archivedCategories.forEachIndexed { index, item ->
                                ArchivedCategoryRow(
                                    item = item,
                                    onRestore = { onRestoreCategory(item.category.id) },
                                )
                                if (index < uiState.archivedCategories.lastIndex) {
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

            // Free Tags card
            item(key = "tags_section") {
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
                                text = "自由标签",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "+ 新建标签",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { showCreateTagDialog = true }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }

                        if (uiState.tags.isEmpty()) {
                            Text(
                                text = "暂无自由标签，点击右上角「+ 新建标签」添加。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                uiState.tags.forEach { tag ->
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable { editingTag = tag },
                                    ) {
                                        Text(
                                            text = "#${tag.name}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }
                        }

                        Text(
                            text = "点击标签可重命名或删除；删除标签仅解除关联，不影响历史流水。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    if (showCreateCategoryDialog) {
        CategoryEditorDialog(
            title = if (uiState.selectedType == TransactionType.EXPENSE) "新建支出分类" else "新建收入分类",
            categoryType = uiState.selectedType,
            initialName = "",
            initialIconKey = if (uiState.selectedType == TransactionType.EXPENSE) "other_expense" else "other_income",
            initialColorArgb = null,
            initialIsPeriodicFixedDefault = false,
            isEditMode = false,
            canDelete = false,
            onDismiss = { showCreateCategoryDialog = false },
            onSave = { name, iconKey, isFixedDefault, colorArgb, onError ->
                onCreateCategory(name, iconKey, isFixedDefault, colorArgb, { showCreateCategoryDialog = false }, onError)
            },
            onDelete = null,
        )
    }

    editingCategory?.let { target ->
        val canDelete = target.transactionCount == 0 &&
            (target.category.isArchived || uiState.activeCategories.size > 1)
        CategoryEditorDialog(
            title = "编辑分类",
            categoryType = target.category.type,
            initialName = target.category.name,
            initialIconKey = target.category.iconKey,
            initialColorArgb = target.category.colorArgb,
            initialIsPeriodicFixedDefault = target.category.isPeriodicFixedDefault,
            isEditMode = true,
            canDelete = canDelete,
            onDismiss = { editingCategory = null },
            onSave = { name, iconKey, isFixedDefault, colorArgb, onError ->
                onRenameCategory(target.category.id, name, iconKey, isFixedDefault, colorArgb, { editingCategory = null }, onError)
            },
            onDelete = if (canDelete) {
                { onError ->
                    onDeleteCategory(target.category.id, { editingCategory = null }, onError)
                }
            } else {
                null
            },
        )
    }

    uiState.pendingArchivedConflict?.let { conflict ->
        val typeText = if (conflict.type == TransactionType.EXPENSE) "支出" else "收入"
        AlertDialog(
            onDismissRequest = onDismissConflict,
            title = { Text("发现同名已归档分类") },
            text = {
                Text(
                    text = "${typeText}分类「${conflict.name}」此前已归档。因同类型分类名称唯一，是否直接恢复该分类并保留其历史流水关联？",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                Button(onClick = onConfirmRestoreConflict) {
                    Text("直接恢复")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissConflict) {
                    Text("取消")
                }
            },
        )
    }

    if (showCreateTagDialog) {
        TagEditorDialog(
            title = "新建标签",
            initialName = "",
            onDismiss = { showCreateTagDialog = false },
            onSave = { name, onError ->
                onCreateTag(name, { showCreateTagDialog = false }, onError)
            },
            onDelete = null,
        )
    }

    editingTag?.let { tag ->
        TagEditorDialog(
            title = "管理标签",
            initialName = tag.name,
            onDismiss = { editingTag = null },
            onSave = { name, onError ->
                onRenameTag(tag.id, name, { editingTag = null }, onError)
            },
            onDelete = { onError ->
                onDeleteTag(tag.id, { editingTag = null }, onError)
            },
        )
    }
}

@Composable
private fun CategoryTypeTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
        border = if (selected) BorderStroke(FinSparkDesign.BorderWidth, MaterialTheme.colorScheme.outlineVariant) else null,
        modifier = modifier
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier.padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.tabularNums(),
                color = if (selected) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

@Composable
private fun ActiveCategoryRow(
    item: CategoryWithUsage,
    onEdit: () -> Unit,
    onArchive: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CategoryIconBadge(
            iconKey = item.category.iconKey,
            type = item.category.type,
            contentDescription = item.category.name,
            colorArgb = item.category.colorArgb,
            categoryName = item.category.name,
            size = 36.dp,
            iconSize = 19.dp,
        )

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = item.category.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.category.isPeriodicFixedDefault) {
                    PeriodicFixedBadge()
                }
            }
            if (item.transactionCount > 0) {
                Text(
                    text = "${item.transactionCount} 笔流水",
                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onEdit),
            ) {
                Text(
                    text = "编辑",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onArchive),
            ) {
                Text(
                    text = "归档",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@Composable
private fun ArchivedCategoryRow(
    item: CategoryWithUsage,
    onRestore: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CategoryIconBadge(
            iconKey = item.category.iconKey,
            type = item.category.type,
            contentDescription = item.category.name,
            colorArgb = item.category.colorArgb,
            categoryName = item.category.name,
            size = 36.dp,
            iconSize = 19.dp,
            muted = true,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .alpha(0.75f),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = item.category.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.category.isPeriodicFixedDefault) {
                    PeriodicFixedBadge()
                }
            }
            if (item.transactionCount > 0) {
                Text(
                    text = "${item.transactionCount} 笔历史流水",
                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier
                .clip(CircleShape)
                .clickable(onClick = onRestore),
        ) {
            Text(
                text = "恢复",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            )
        }
    }
}

@Composable
private fun PeriodicFixedBadge() {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Repeat,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(11.dp),
            )
            Text(
                text = "固定",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

@Composable
private fun CategoryEditorDialog(
    title: String,
    categoryType: TransactionType,
    initialName: String,
    initialIconKey: String,
    initialColorArgb: Long?,
    initialIsPeriodicFixedDefault: Boolean,
    isEditMode: Boolean,
    canDelete: Boolean,
    onDismiss: () -> Unit,
    onSave: (name: String, iconKey: String, isPeriodicFixedDefault: Boolean, colorArgb: Long, onError: (String) -> Unit) -> Unit,
    onDelete: ((onError: (String) -> Unit) -> Unit)?,
) {
    val isDark = FinSparkDesign.colors.isDark
    var name by remember(initialName) { mutableStateOf(initialName) }
    var selectedIconKey by remember(initialIconKey) { mutableStateOf(initialIconKey) }
    var selectedColorArgb by remember(initialIconKey, initialColorArgb, initialName, categoryType) {
        mutableLongStateOf(
            CategoryColorPalette.resolvedSwatchArgb(
                iconKey = initialIconKey,
                type = categoryType,
                colorArgb = initialColorArgb,
                categoryName = initialName,
            ),
        )
    }
    var userPickedColor by remember(initialColorArgb) { mutableStateOf(false) }
    var isPeriodicFixedDefault by remember(initialIsPeriodicFixedDefault) {
        mutableStateOf(initialIsPeriodicFixedDefault)
    }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it.take(16)
                        errorMessage = null
                    },
                    singleLine = true,
                    label = { Text("分类名称") },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (errorMessage != null) {
                    Text(
                        text = errorMessage!!,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    text = "选择图标",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CategoryIconMapper.ALL_OPTIONS.chunked(5).forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            row.forEach { option ->
                                val selected = option.key == selectedIconKey
                                Box(
                                    modifier = Modifier.weight(1f),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CategoryIconBadge(
                                        iconKey = option.key,
                                        type = categoryType,
                                        contentDescription = option.label,
                                        colorArgb = if (selected) selectedColorArgb else null,
                                        size = 40.dp,
                                        iconSize = 20.dp,
                                        selected = selected,
                                        modifier = Modifier.clickable {
                                            selectedIconKey = option.key
                                            if (!isEditMode && !userPickedColor) {
                                                selectedColorArgb = CategoryColorPalette.resolvedSwatchArgb(
                                                    iconKey = option.key,
                                                    type = categoryType,
                                                    categoryName = name,
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                            repeat(5 - row.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
                Text(
                    text = "选择配色",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CategoryColorPalette.SWATCHES.chunked(6).forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            row.forEach { swatch ->
                                val style = if (isDark) swatch.dark else swatch.light
                                val isSelected = selectedColorArgb == swatch.argb
                                Box(
                                    modifier = Modifier.weight(1f),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .background(style.accentColor)
                                            .border(
                                                width = if (isSelected) 2.5.dp else FinSparkDesign.BorderWidth,
                                                color = if (isSelected) {
                                                    MaterialTheme.colorScheme.onSurface
                                                } else {
                                                    style.borderColor
                                                },
                                                shape = CircleShape,
                                            )
                                            .clickable {
                                                selectedColorArgb = swatch.argb
                                                userPickedColor = true
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = swatch.label,
                                                tint = Color.White,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            repeat(6 - row.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "默认归入「周期固定」",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "新增该分类账单时自动标记固定，不影响历史流水",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = isPeriodicFixedDefault,
                        onCheckedChange = { isPeriodicFixedDefault = it },
                    )
                }
                if (canDelete && onDelete != null) {
                    TextButton(
                        onClick = { onDelete { err -> errorMessage = err } },
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    ) {
                        Text("彻底删除（无关联流水）")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(name, selectedIconKey, isPeriodicFixedDefault, selectedColorArgb) { err -> errorMessage = err }
                },
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun TagEditorDialog(
    title: String,
    initialName: String,
    onDismiss: () -> Unit,
    onSave: (name: String, onError: (String) -> Unit) -> Unit,
    onDelete: ((onError: (String) -> Unit) -> Unit)?,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it.take(24)
                        errorMessage = null
                    },
                    singleLine = true,
                    label = { Text("标签名称") },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (errorMessage != null) {
                    Text(
                        text = errorMessage!!,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (onDelete != null) {
                    TextButton(
                        onClick = { onDelete { err -> errorMessage = err } },
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    ) {
                        Text("删除标签")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(name) { err -> errorMessage = err }
                },
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

private fun previewCategoryTagState(): CategoryTagUiState = CategoryTagUiState(
    selectedType = TransactionType.EXPENSE,
    expenseActiveCount = 9,
    incomeActiveCount = 4,
    activeCategories = listOf(
        CategoryWithUsage(Category(1L, "餐饮", TransactionType.EXPENSE, "food", 0xFF0F766E, 1, false), 14),
        CategoryWithUsage(Category(2L, "交通", TransactionType.EXPENSE, "transport", 0xFF0D9488, 2, false), 6),
        CategoryWithUsage(Category(3L, "购物", TransactionType.EXPENSE, "shopping", 0xFF0284C7, 3, false), 0),
    ),
    archivedCategories = listOf(
        CategoryWithUsage(Category(99L, "宠物", TransactionType.EXPENSE, "pets", 0xFF0F766E, 10, true), 3),
    ),
    tags = listOf(
        Tag(1L, "午餐"),
        Tag(2L, "咖啡"),
        Tag(3L, "报销"),
    ),
)

@Preview(name = "Category & Tag Light", showBackground = true, widthDp = 360, heightDp = 760)
@Composable
private fun CategoryTagPreviewLight() {
    FinSparkTheme(darkTheme = false) {
        CategoryTagManagementScreen(
            uiState = previewCategoryTagState(),
            onBack = {},
            onSelectType = {},
            onCreateCategory = { _, _, _, _, _, _ -> },
            onRenameCategory = { _, _, _, _, _, _, _ -> },
            onArchiveCategory = {},
            onRestoreCategory = {},
            onDeleteCategory = { _, _, _ -> },
            onConfirmRestoreConflict = {},
            onDismissConflict = {},
            onCreateTag = { _, _, _ -> },
            onRenameTag = { _, _, _, _ -> },
            onDeleteTag = { _, _, _ -> },
            onConsumeFeedback = {},
        )
    }
}

@Preview(
    name = "Category & Tag Dark",
    showBackground = true,
    widthDp = 360,
    heightDp = 760,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun CategoryTagPreviewDark() {
    FinSparkTheme(darkTheme = true) {
        CategoryTagManagementScreen(
            uiState = previewCategoryTagState(),
            onBack = {},
            onSelectType = {},
            onCreateCategory = { _, _, _, _, _, _ -> },
            onRenameCategory = { _, _, _, _, _, _, _ -> },
            onArchiveCategory = {},
            onRestoreCategory = {},
            onDeleteCategory = { _, _, _ -> },
            onConfirmRestoreConflict = {},
            onDismissConflict = {},
            onCreateTag = { _, _, _ -> },
            onRenameTag = { _, _, _, _ -> },
            onDeleteTag = { _, _, _ -> },
            onConsumeFeedback = {},
        )
    }
}
