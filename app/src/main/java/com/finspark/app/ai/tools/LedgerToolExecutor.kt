package com.finspark.app.ai.tools

import com.finspark.app.ai.client.AiToolCall
import com.finspark.app.ai.client.AiToolDefinition
import com.finspark.app.ai.parser.AiRecordParser
import com.finspark.app.data.local.db.CategoryEntity
import com.finspark.app.data.local.db.FinSparkDatabase
import com.finspark.app.data.local.db.TagEntity
import com.finspark.app.data.local.db.TransactionWithDetails
import com.finspark.app.data.local.prefs.AiCustomRulesConfig
import com.finspark.app.data.local.prefs.EncryptedSettingsStore
import com.finspark.app.data.repository.CategoryRepository
import com.finspark.app.data.repository.toDomain
import com.finspark.app.domain.calculator.LedgerDateTimeHelper
import com.finspark.app.domain.calculator.SpendingPatternAnalyzer
import com.finspark.app.domain.calculator.StatsLedgerScope
import com.finspark.app.domain.calculator.StatsPeriodCalculator
import com.finspark.app.domain.model.LedgerCurrency
import com.finspark.app.domain.model.LedgerTransaction
import com.finspark.app.domain.model.TransactionType
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

data class ToolExecutionOutput(
    val toolResultJson: String,
    val traceLabel: String,
    val preparedProposal: PreparedProposal? = null,
    val rejectionErrors: List<String> = emptyList(),
)

/**
 * Strictly read-only local tool dispatcher for AI chat.
 *
 * Security contract:
 * - Exposes 4 read-only ledger analytics/search tools + 1 proposal-only `propose_ledger_changes` tool.
 * - NEVER executes any database INSERT / UPDATE / DELETE directly.
 * - All monetary inputs & outputs cross JSON strictly as yuan decimal strings converted via BigDecimal -> Long cents.
 */
class LedgerToolExecutor(
    private val database: FinSparkDatabase,
    private val spendingPatternAnalyzer: SpendingPatternAnalyzer,
    private val clock: Clock,
    private val zoneId: ZoneId,
    private val encryptedSettingsStore: EncryptedSettingsStore? = null,
) {
    private val categoryDao = database.categoryDao()
    private val tagDao = database.tagDao()
    private val transactionDao = database.transactionDao()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun toolDefinitions(): List<AiToolDefinition> = listOf(
        AiToolDefinition(
            name = TOOL_GET_PERIOD_SUMMARY,
            description = "查询指定日期闭区间（最多 366 天）内的总支出、总收入、结余、笔数、日常/固定拆解、各分类金额与占比以及标签汇总。",
            parametersSchema = buildJsonObject {
                put("type", "object")
                put(
                    "properties",
                    buildJsonObject {
                        put("start_date", stringProp("开始日期 YYYY-MM-DD（含）"))
                        put("end_date", stringProp("结束日期 YYYY-MM-DD（含）"))
                        put("scope", stringProp("可选口径过滤：all（全部，默认）、daily（仅日常变动）或 fixed（仅周期固定项如房租/工资/订阅）"))
                    },
                )
                put("required", buildJsonArray { add(JsonPrimitive("start_date")); add(JsonPrimitive("end_date")) })
            },
        ),
        AiToolDefinition(
            name = TOOL_SEARCH_TRANSACTIONS,
            description = "按日期、收支类型、周期固定口径、分类、标签、备注关键词或金额范围检索流水明细（返回稳定 transaction id 与 is_periodic_fixed，用于查账或后续发起修改/删除提案）。",
            parametersSchema = buildJsonObject {
                put("type", "object")
                put(
                    "properties",
                    buildJsonObject {
                        put("start_date", stringProp("开始日期 YYYY-MM-DD（含）"))
                        put("end_date", stringProp("结束日期 YYYY-MM-DD（含）"))
                        put("type", stringProp("可选：EXPENSE 或 INCOME"))
                        put("scope", stringProp("可选口径过滤：all（默认）、daily（仅日常）或 fixed（仅周期固定）"))
                        put("category_name", stringProp("可选：分类名称"))
                        put("tag_name", stringProp("可选：标签名称（不含 #）"))
                        put("keyword", stringProp("可选：备注关键词（不区分大小写）"))
                        put("min_amount", stringProp("可选：最小金额元字符串，如 10.00"))
                        put("max_amount", stringProp("可选：最大金额元字符串，如 200.00"))
                        put("limit", intProp("可选：最多返回条数，默认 30，最大 50"))
                    },
                )
                put("required", buildJsonArray { add(JsonPrimitive("start_date")); add(JsonPrimitive("end_date")) })
            },
        ),
        AiToolDefinition(
            name = TOOL_GET_TREND_SERIES,
            description = "查询指定日期区间按天(DAY)、按ISO周(WEEK)或按月(MONTH)分桶的收支趋势序列。",
            parametersSchema = buildJsonObject {
                put("type", "object")
                put(
                    "properties",
                    buildJsonObject {
                        put("start_date", stringProp("开始日期 YYYY-MM-DD（含）"))
                        put("end_date", stringProp("结束日期 YYYY-MM-DD（含）"))
                        put("granularity", stringProp("分桶粒度：DAY、WEEK 或 MONTH"))
                        put("type", stringProp("可选：EXPENSE 或 INCOME"))
                        put("scope", stringProp("可选口径过滤：all（默认）、daily（仅日常）或 fixed（仅周期固定）"))
                        put("category_name", stringProp("可选：限定某个分类名称"))
                    },
                )
                put(
                    "required",
                    buildJsonArray {
                        add(JsonPrimitive("start_date"))
                        add(JsonPrimitive("end_date"))
                        add(JsonPrimitive("granularity"))
                    },
                )
            },
        ),
        AiToolDefinition(
            name = TOOL_GET_SPENDING_PATTERNS,
            description = "分析指定日期区间（最多 366 天）的隐性消费模式：拿铁因子（<=50元且>=4次）、疑似周期订阅（跨>=2自然月、间隔25-35天、波动<=5%）、单笔支出 Top 10。",
            parametersSchema = buildJsonObject {
                put("type", "object")
                put(
                    "properties",
                    buildJsonObject {
                        put("start_date", stringProp("开始日期 YYYY-MM-DD（含）"))
                        put("end_date", stringProp("结束日期 YYYY-MM-DD（含）"))
                        put("scope", stringProp("可选口径过滤：all（默认）、daily（仅日常）或 fixed（仅周期固定）"))
                    },
                )
                put("required", buildJsonArray { add(JsonPrimitive("start_date")); add(JsonPrimitive("end_date")) })
            },
        ),
        AiToolDefinition(
            name = TOOL_PROPOSE_LEDGER_CHANGES,
            description = "仅生成待用户审批的账本数据变更提案（绝不直接写库）。仅当本工具返回 status=\"PROPOSAL_CREATED_AWAITING_USER_APPROVAL\" 时客户端才会弹出审批卡片；若返回 REJECTED 则未生成任何卡片。修改/删除流水前必须先用 search_transactions 查出真实 transaction_id。",
            parametersSchema = buildJsonObject {
                put("type", "object")
                put(
                    "properties",
                    buildJsonObject {
                        put("summary", stringProp("本次批量变更的简短中文说明"))
                        put(
                            "operations",
                            buildJsonObject {
                                put("type", "array")
                                put("description", "最多 50 项变更操作列表")
                                put(
                                    "items",
                                    buildJsonObject {
                                        put("type", "object")
                                        put(
                                            "properties",
                                            buildJsonObject {
                                                put(
                                                    "op",
                                                    stringProp(
                                                        "操作类型：UPDATE_TRANSACTION / DELETE_TRANSACTION / CREATE_TRANSACTION / CREATE_CATEGORY / RESTORE_CATEGORY / CREATE_TAG / RENAME_TAG / DELETE_TAG / MERGE_TAG / ADD_AI_RULE",
                                                    ),
                                                )
                                                put("transaction_id", intProp("UPDATE_TRANSACTION / DELETE_TRANSACTION 必填：真实流水 ID"))
                                                put("type", stringProp("CREATE_TRANSACTION / CREATE_CATEGORY / RESTORE_CATEGORY 必填：EXPENSE 或 INCOME"))
                                                put("amount", stringProp("金额元字符串，如 \"32.50\""))
                                                put("category_name", stringProp("分类名称（新建/修改流水或新建/恢复分类）"))
                                                put("date", stringProp("YYYY-MM-DD"))
                                                put("note", stringProp("备注文本"))
                                                put("is_periodic_fixed", booleanProp("可选：CREATE_TRANSACTION / UPDATE_TRANSACTION 是否标记为周期固定项（如房租/工资/订阅）"))
                                                put("is_periodic_fixed_default", booleanProp("可选：CREATE_CATEGORY 新建分类是否默认归入周期固定项"))
                                                put("set_tags", stringArrayProp("覆盖整组标签名称列表"))
                                                put("add_tags", stringArrayProp("增量添加的标签名称列表"))
                                                put("remove_tags", stringArrayProp("增量移除的标签名称列表"))
                                                put("tag_name", stringProp("CREATE_TAG / DELETE_TAG / RENAME_TAG 的原标签名"))
                                                put("new_tag_name", stringProp("RENAME_TAG 的新标签名"))
                                                put("source_tag_name", stringProp("MERGE_TAG 的源标签名（合并后移除）"))
                                                put("target_tag_name", stringProp("MERGE_TAG 的目标标签名（保留）"))
                                                put("rule_content", stringProp("ADD_AI_RULE 必填：要长期生效的 AI 自定义规则文本（≤120 字），如「吃饭的支出截图备注固定写午饭」"))
                                            },
                                        )
                                        put("required", buildJsonArray { add(JsonPrimitive("op")) })
                                    },
                                )
                            },
                        )
                    },
                )
                put("required", buildJsonArray { add(JsonPrimitive("summary")); add(JsonPrimitive("operations")) })
            },
        ),
    )

    suspend fun executeToolCall(call: AiToolCall): ToolExecutionOutput {
        val rawArgs = call.argumentsJson.trim().ifEmpty { "{}" }
        val argsObj = try {
            json.parseToJsonElement(rawArgs) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: return ToolExecutionOutput(
            toolResultJson = errorJson("工具参数不是有效的 JSON 对象"),
            traceLabel = "${call.name}（参数无效）",
        )

        return when (call.name) {
            TOOL_GET_PERIOD_SUMMARY -> executeGetPeriodSummary(argsObj)
            TOOL_SEARCH_TRANSACTIONS -> executeSearchTransactions(argsObj)
            TOOL_GET_TREND_SERIES -> executeGetTrendSeries(argsObj)
            TOOL_GET_SPENDING_PATTERNS -> executeGetSpendingPatterns(argsObj)
            TOOL_PROPOSE_LEDGER_CHANGES -> executeProposeLedgerChanges(argsObj)
            else -> ToolExecutionOutput(
                toolResultJson = errorJson("未知工具：${call.name}"),
                traceLabel = "未知工具 ${call.name}",
            )
        }
    }

    /**
     * Builds a compact metadata block listing active/archived categories and existing tags
     * so the model can reuse exact names without guessing or triggering REJECTED proposals.
     */
    suspend fun buildLedgerMetadataPromptBlock(): String {
        val allCategories = categoryDao.getAllOnce()
        val allTags = tagDao.getAllOnce()

        val activeExpenses = allCategories
            .filter { !it.isArchived && it.type == TransactionType.EXPENSE.dbValue }
            .joinToString("、") { if (it.isPeriodicFixedDefault) "${it.name}(默认固定)" else it.name }
            .ifBlank { "无" }
        val activeIncomes = allCategories
            .filter { !it.isArchived && it.type == TransactionType.INCOME.dbValue }
            .joinToString("、") { if (it.isPeriodicFixedDefault) "${it.name}(默认固定)" else it.name }
            .ifBlank { "无" }
        val archivedCategories = allCategories
            .filter { it.isArchived }
            .joinToString("、") {
                val typeLabel = if (it.type == TransactionType.INCOME.dbValue) "收入" else "支出"
                "${it.name}($typeLabel)"
            }
        val tagNames = allTags.take(50).joinToString("、") { "#${it.name}" }.ifBlank { "暂无" }

        return buildString {
            appendLine("当前账本分类与标签清单（请精确复用名称）：")
            appendLine("- 启用支出分类：$activeExpenses")
            appendLine("- 启用收入分类：$activeIncomes")
            if (archivedCategories.isNotBlank()) {
                appendLine("- 已归档分类（如需使用，须在同次提案包含 RESTORE_CATEGORY）：$archivedCategories")
            }
            if (encryptedSettingsStore != null) {
                val rulesConfig = encryptedSettingsStore.getAiCustomRules()
                val enabledCount = rulesConfig.enabledRules.size
                appendLine("- 持久化 AI 规则数：${rulesConfig.rules.size}/${AiCustomRulesConfig.MAX_RULES}（已启用 $enabledCount 条）")
            }
            append("- 已有标签：$tagNames（引用未列出的新标签时，系统会自动在提案中附加可勾选的新建标签项）")
        }
    }

    /**
     * Builds a compact JSON summary for the last 3 calendar months plus active categories/tags
     * for non-tool fallback mode (when a model rejects `tools` with HTTP 400/422).
     */
    suspend fun buildFallbackContextSummaryJson(): String {
        val today = LocalDate.now(clock.withZone(zoneId))
        val startDate = YearMonth.from(today).minusMonths(2).atDay(1)
        val endExclusive = today.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        val startMillis = startDate.atStartOfDay(zoneId).toInstant().toEpochMilli()

        val txs = transactionDao.getByOccurredAtRangeOnce(startMillis, endExclusive).map { it.toDomain() }
        val categories = categoryDao.getAllOnce().filter { !it.isArchived }
        val tags = tagDao.getAllOnce()

        val byMonth = txs.groupBy { YearMonth.from(LedgerDateTimeHelper.epochMillisToLocalDate(it.occurredAt, zoneId)) }
            .toSortedMap()

        val root = buildJsonObject {
            put("today", today.toString())
            put("window_start", startDate.toString())
            put("window_end", today.toString())
            put(
                "monthly_summaries",
                buildJsonArray {
                    byMonth.forEach { (ym, list) ->
                        val exp = list.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountCents }
                        val inc = list.filter { it.type == TransactionType.INCOME }.sumOf { it.amountCents }
                        val topCats = list.filter { it.type == TransactionType.EXPENSE }
                            .groupBy { it.category.name }
                            .entries
                            .sortedByDescending { it.value.sumOf { tx -> tx.amountCents } }
                            .take(6)
                        add(
                            buildJsonObject {
                                put("month", ym.toString())
                                put("expense_yuan", centsToPlainYuan(exp))
                                put("income_yuan", centsToPlainYuan(inc))
                                put("daily_expense_yuan", centsToPlainYuan(list.filter { it.type == TransactionType.EXPENSE && !it.isPeriodicFixed }.sumOf { it.amountCents }))
                                put("fixed_expense_yuan", centsToPlainYuan(list.filter { it.type == TransactionType.EXPENSE && it.isPeriodicFixed }.sumOf { it.amountCents }))
                                put("balance_yuan", centsToPlainYuan(inc - exp))
                                put("count", list.size)
                                put(
                                    "top_expense_categories",
                                    buildJsonArray {
                                        topCats.forEach { (catName, catList) ->
                                            add(
                                                buildJsonObject {
                                                    put("name", catName)
                                                    put("amount_yuan", centsToPlainYuan(catList.sumOf { it.amountCents }))
                                                    put("count", catList.size)
                                                },
                                            )
                                        }
                                    },
                                )
                            },
                        )
                    }
                },
            )
            put(
                "expense_categories",
                buildJsonArray {
                    categories.filter { it.type == TransactionType.EXPENSE.dbValue }.forEach { add(JsonPrimitive(it.name)) }
                },
            )
            put(
                "income_categories",
                buildJsonArray {
                    categories.filter { it.type == TransactionType.INCOME.dbValue }.forEach { add(JsonPrimitive(it.name)) }
                },
            )
            put(
                "tags",
                buildJsonArray {
                    tags.take(50).forEach { add(JsonPrimitive(it.name)) }
                },
            )
        }
        return json.encodeToString(JsonObject.serializer(), root)
    }

    // region Read-only tools

    private suspend fun executeGetPeriodSummary(args: JsonObject): ToolExecutionOutput {
        val range = parseInclusiveDateRange(args)
            ?: return ToolExecutionOutput(errorJson("start_date / end_date 无效或超出 366 天上限"), "查询周期汇总（日期无效）")
        val scope = parseScope(args)
            ?: return ToolExecutionOutput(errorJson("scope 仅支持 all、daily 或 fixed"), "查询周期汇总（口径无效）")

        val txs = transactionDao.getByOccurredAtRangeOnce(range.startMillis, range.endExclusiveMillis)
            .map { it.toDomain() }
            .filter { matchesScope(it, scope) }
        val expenseCents = txs.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountCents }
        val incomeCents = txs.filter { it.type == TransactionType.INCOME }.sumOf { it.amountCents }
        val fixedExpenseCents = txs.filter { it.type == TransactionType.EXPENSE && it.isPeriodicFixed }.sumOf { it.amountCents }
        val fixedIncomeCents = txs.filter { it.type == TransactionType.INCOME && it.isPeriodicFixed }.sumOf { it.amountCents }

        val expenseCats = txs.filter { it.type == TransactionType.EXPENSE }
            .groupBy { it.category.name }
            .entries
            .map { (name, list) -> Triple(name, list.sumOf { it.amountCents }, list.size) }
            .sortedByDescending { it.second }
        val incomeCats = txs.filter { it.type == TransactionType.INCOME }
            .groupBy { it.category.name }
            .entries
            .map { (name, list) -> Triple(name, list.sumOf { it.amountCents }, list.size) }
            .sortedByDescending { it.second }

        val tagTotals = mutableMapOf<String, Pair<Long, Int>>()
        txs.forEach { tx ->
            tx.tags.forEach { tag ->
                val cur = tagTotals[tag.name] ?: (0L to 0)
                tagTotals[tag.name] = (cur.first + tx.amountCents) to (cur.second + 1)
            }
        }

        val payload = buildJsonObject {
            put("start_date", range.startDate.toString())
            put("end_date", range.endDate.toString())
            put("scope", scope.name.lowercase())
            put("total_expense_yuan", centsToPlainYuan(expenseCents))
            put("daily_expense_yuan", centsToPlainYuan(expenseCents - fixedExpenseCents))
            put("fixed_expense_yuan", centsToPlainYuan(fixedExpenseCents))
            put("total_income_yuan", centsToPlainYuan(incomeCents))
            put("daily_income_yuan", centsToPlainYuan(incomeCents - fixedIncomeCents))
            put("fixed_income_yuan", centsToPlainYuan(fixedIncomeCents))
            put("balance_yuan", centsToPlainYuan(incomeCents - expenseCents))
            put("transaction_count", txs.size)
            put(
                "expense_by_category",
                buildJsonArray {
                    expenseCats.forEach { (name, sum, cnt) ->
                        val sharePermille = if (expenseCents > 0L) ((sum * 1000L) / expenseCents).toInt() else 0
                        add(
                            buildJsonObject {
                                put("category", name)
                                put("amount_yuan", centsToPlainYuan(sum))
                                put("count", cnt)
                                put("share_percent", formatPermillePercent(sharePermille))
                            },
                        )
                    }
                },
            )
            put(
                "income_by_category",
                buildJsonArray {
                    incomeCats.forEach { (name, sum, cnt) ->
                        val sharePermille = if (incomeCents > 0L) ((sum * 1000L) / incomeCents).toInt() else 0
                        add(
                            buildJsonObject {
                                put("category", name)
                                put("amount_yuan", centsToPlainYuan(sum))
                                put("count", cnt)
                                put("share_percent", formatPermillePercent(sharePermille))
                            },
                        )
                    }
                },
            )
            put(
                "tag_summary",
                buildJsonArray {
                    tagTotals.entries.sortedByDescending { it.value.first }.take(20).forEach { (tagName, pair) ->
                        add(
                            buildJsonObject {
                                put("tag", tagName)
                                put("amount_yuan", centsToPlainYuan(pair.first))
                                put("count", pair.second)
                            },
                        )
                    }
                },
            )
        }
        return ToolExecutionOutput(
            toolResultJson = json.encodeToString(JsonObject.serializer(), payload),
            traceLabel = "已查询 ${range.startDate} ~ ${range.endDate} 收支汇总（${txs.size} 笔）",
        )
    }

    private suspend fun executeSearchTransactions(args: JsonObject): ToolExecutionOutput {
        val range = parseInclusiveDateRange(args)
            ?: return ToolExecutionOutput(errorJson("start_date / end_date 无效或超出 366 天上限"), "检索流水（日期无效）")
        val scope = parseScope(args)
            ?: return ToolExecutionOutput(errorJson("scope 仅支持 all、daily 或 fixed"), "检索流水（口径无效）")

        val typeFilter = readString(args, "type")?.uppercase()?.let { raw ->
            when (raw) {
                "EXPENSE" -> TransactionType.EXPENSE
                "INCOME" -> TransactionType.INCOME
                else -> return ToolExecutionOutput(errorJson("type 仅支持 EXPENSE 或 INCOME"), "检索流水（参数错误）")
            }
        }
        val categoryNameFilter = readString(args, "category_name")?.trim()?.ifEmpty { null }
        val tagNameFilter = readString(args, "tag_name")?.trim()?.removePrefix("#")?.ifEmpty { null }
        val keywordFilter = readString(args, "keyword")?.trim()?.ifEmpty { null }
        val minAmountCents = readString(args, "min_amount")?.let {
            AiRecordParser.parseAmountCentsStrict(it)
                ?: return ToolExecutionOutput(errorJson("min_amount 金额格式无效"), "检索流水（金额无效）")
        }
        val maxAmountCents = readString(args, "max_amount")?.let {
            AiRecordParser.parseAmountCentsStrict(it)
                ?: return ToolExecutionOutput(errorJson("max_amount 金额格式无效"), "检索流水（金额无效）")
        }
        val limit = (readInt(args, "limit") ?: DEFAULT_SEARCH_LIMIT).coerceIn(1, MAX_SEARCH_LIMIT)

        val allInRange = transactionDao.getByOccurredAtRangeOnce(range.startMillis, range.endExclusiveMillis)
            .map { it.toDomain() }

        val matched = allInRange.filter { tx ->
            matchesScope(tx, scope) &&
                (typeFilter == null || tx.type == typeFilter) &&
                (categoryNameFilter == null || tx.category.name.equals(categoryNameFilter, ignoreCase = true)) &&
                (tagNameFilter == null || tx.tags.any { it.name.equals(tagNameFilter, ignoreCase = true) }) &&
                (keywordFilter == null || tx.note.contains(keywordFilter, ignoreCase = true)) &&
                (minAmountCents == null || tx.amountCents >= minAmountCents) &&
                (maxAmountCents == null || tx.amountCents <= maxAmountCents)
        }

        val limited = matched.take(limit)
        val payload = buildJsonObject {
            put("total_matched", matched.size)
            put("returned_count", limited.size)
            put("truncated", matched.size > limited.size)
            put(
                "transactions",
                buildJsonArray {
                    limited.forEach { tx ->
                        val localDt = Instant.ofEpochMilli(tx.occurredAt).atZone(zoneId)
                        add(
                            buildJsonObject {
                                put("id", tx.id)
                                put("type", tx.type.dbValue)
                                put("amount_yuan", centsToPlainYuan(tx.amountCents))
                                put("category_name", tx.category.name)
                                put("date", localDt.toLocalDate().toString())
                                put("time", localDt.toLocalTime().format(TIME_HH_MM))
                                put("is_periodic_fixed", tx.isPeriodicFixed)
                                put("note", tx.note)
                                put(
                                    "tags",
                                    buildJsonArray {
                                        tx.tags.forEach { add(JsonPrimitive(it.name)) }
                                    },
                                )
                            },
                        )
                    }
                },
            )
        }
        return ToolExecutionOutput(
            toolResultJson = json.encodeToString(JsonObject.serializer(), payload),
            traceLabel = "已检索流水（命中 ${matched.size} 笔）",
        )
    }

    private suspend fun executeGetTrendSeries(args: JsonObject): ToolExecutionOutput {
        val range = parseInclusiveDateRange(args)
            ?: return ToolExecutionOutput(errorJson("start_date / end_date 无效或超出 366 天上限"), "查询趋势（日期无效）")

        val granularity = readString(args, "granularity")?.uppercase() ?: "DAY"
        if (granularity !in setOf("DAY", "WEEK", "MONTH")) {
            return ToolExecutionOutput(errorJson("granularity 仅支持 DAY、WEEK 或 MONTH"), "查询趋势（粒度无效）")
        }
        val scope = parseScope(args)
            ?: return ToolExecutionOutput(errorJson("scope 仅支持 all、daily 或 fixed"), "查询趋势（口径无效）")
        val typeFilter = readString(args, "type")?.uppercase()?.let { raw ->
            when (raw) {
                "EXPENSE" -> TransactionType.EXPENSE
                "INCOME" -> TransactionType.INCOME
                else -> return ToolExecutionOutput(errorJson("type 仅支持 EXPENSE 或 INCOME"), "查询趋势（参数无效）")
            }
        }
        val categoryNameFilter = readString(args, "category_name")?.trim()?.ifEmpty { null }

        val txs = transactionDao.getByOccurredAtRangeOnce(range.startMillis, range.endExclusiveMillis)
            .map { it.toDomain() }
            .filter { tx ->
                matchesScope(tx, scope) &&
                    (typeFilter == null || tx.type == typeFilter) &&
                    (categoryNameFilter == null || tx.category.name.equals(categoryNameFilter, ignoreCase = true))
            }

        data class BucketAcc(
            val key: String,
            val startDate: LocalDate,
            val endDate: LocalDate,
            var expenseCents: Long = 0L,
            var incomeCents: Long = 0L,
            var count: Int = 0,
        )

        val buckets = linkedMapOf<String, BucketAcc>()
        when (granularity) {
            "DAY" -> {
                var d = range.startDate
                while (!d.isAfter(range.endDate)) {
                    buckets[d.toString()] = BucketAcc(d.toString(), d, d)
                    d = d.plusDays(1)
                }
            }
            "WEEK" -> {
                var wStart = StatsPeriodCalculator.weekStartMonday(range.startDate)
                while (!wStart.isAfter(range.endDate)) {
                    val clippedStart = maxOf(wStart, range.startDate)
                    val clippedEnd = minOf(wStart.plusDays(6), range.endDate)
                    buckets[wStart.toString()] = BucketAcc(wStart.toString(), clippedStart, clippedEnd)
                    wStart = wStart.plusWeeks(1)
                }
            }
            "MONTH" -> {
                var ym = YearMonth.from(range.startDate)
                val endYm = YearMonth.from(range.endDate)
                while (!ym.isAfter(endYm)) {
                    val clippedStart = maxOf(ym.atDay(1), range.startDate)
                    val clippedEnd = minOf(ym.atEndOfMonth(), range.endDate)
                    buckets[ym.toString()] = BucketAcc(ym.toString(), clippedStart, clippedEnd)
                    ym = ym.plusMonths(1)
                }
            }
        }

        txs.forEach { tx ->
            val date = LedgerDateTimeHelper.epochMillisToLocalDate(tx.occurredAt, zoneId)
            val key = when (granularity) {
                "DAY" -> date.toString()
                "WEEK" -> StatsPeriodCalculator.weekStartMonday(date).toString()
                else -> YearMonth.from(date).toString()
            }
            val acc = buckets[key] ?: return@forEach
            if (tx.type == TransactionType.EXPENSE) {
                acc.expenseCents += tx.amountCents
            } else {
                acc.incomeCents += tx.amountCents
            }
            acc.count++
        }

        val payload = buildJsonObject {
            put("granularity", granularity)
            put("scope", scope.name.lowercase())
            put("start_date", range.startDate.toString())
            put("end_date", range.endDate.toString())
            put(
                "series",
                buildJsonArray {
                    buckets.values.forEach { b ->
                        add(
                            buildJsonObject {
                                put("start_date", b.startDate.toString())
                                put("end_date", b.endDate.toString())
                                put("expense_yuan", centsToPlainYuan(b.expenseCents))
                                put("income_yuan", centsToPlainYuan(b.incomeCents))
                                put("count", b.count)
                            },
                        )
                    }
                },
            )
        }
        return ToolExecutionOutput(
            toolResultJson = json.encodeToString(JsonObject.serializer(), payload),
            traceLabel = "已查询按 $granularity 趋势（${buckets.size} 段）",
        )
    }

    private suspend fun executeGetSpendingPatterns(args: JsonObject): ToolExecutionOutput {
        val range = parseInclusiveDateRange(args)
            ?: return ToolExecutionOutput(errorJson("start_date / end_date 无效或超出 366 天上限"), "分析消费模式（日期无效）")
        val scope = parseScope(args)
            ?: return ToolExecutionOutput(errorJson("scope 仅支持 all、daily 或 fixed"), "分析消费模式（口径无效）")

        val txs = transactionDao.getByOccurredAtRangeOnce(range.startMillis, range.endExclusiveMillis)
            .map { it.toDomain() }
            .filter { matchesScope(it, scope) }
        val latte = spendingPatternAnalyzer.computeLatteFactors(txs)
        val subs = spendingPatternAnalyzer.computeSuspectedSubscriptions(txs, zoneId)
        val topExpenses = spendingPatternAnalyzer.computeTopSingleExpenses(txs)

        val payload = buildJsonObject {
            put("start_date", range.startDate.toString())
            put("end_date", range.endDate.toString())
            put("scope", scope.name.lowercase())
            put(
                "latte_factors",
                buildJsonArray {
                    latte.forEach { item ->
                        add(
                            buildJsonObject {
                                put("name", item.displayName)
                                put("count", item.count)
                                put("total_yuan", centsToPlainYuan(item.totalAmountCents))
                                put("average_yuan", centsToPlainYuan(item.averageAmountCents))
                                put("category", item.categoryName)
                            },
                        )
                    }
                },
            )
            put(
                "suspected_subscriptions",
                buildJsonArray {
                    subs.forEach { item ->
                        add(
                            buildJsonObject {
                                put("name", item.displayName)
                                put("count", item.count)
                                put("average_yuan", centsToPlainYuan(item.averageAmountCents))
                                put("interval_days", item.averageIntervalDays)
                                put("last_date", item.lastOccurredDate.toString())
                                put("category", item.categoryName)
                            },
                        )
                    }
                },
            )
            put(
                "top_single_expenses",
                buildJsonArray {
                    topExpenses.forEach { tx ->
                        add(
                            buildJsonObject {
                                put("id", tx.id)
                                put("amount_yuan", centsToPlainYuan(tx.amountCents))
                                put("category", tx.category.name)
                                put("date", LedgerDateTimeHelper.epochMillisToLocalDate(tx.occurredAt, zoneId).toString())
                                put("note", tx.note)
                            },
                        )
                    }
                },
            )
        }
        return ToolExecutionOutput(
            toolResultJson = json.encodeToString(JsonObject.serializer(), payload),
            traceLabel = "已分析消费模式（高频小额 ${latte.size} 组 / 疑似订阅 ${subs.size} 项）",
        )
    }

    // endregion

    // region Proposal builder (STRICTLY READ-ONLY)

    private suspend fun executeProposeLedgerChanges(args: JsonObject): ToolExecutionOutput {
        val summary = readString(args, "summary")?.trim()?.take(120).orEmpty()
            .ifBlank { "AI 建议的数据变更提案" }
        val opsArray = parseOperationsArray(args["operations"])
            ?: return ToolExecutionOutput(
                toolResultJson = errorJson("operations 必须是非空数组"),
                traceLabel = "生成变更提案失败",
                rejectionErrors = listOf("operations 必须是非空数组"),
            )
        if (opsArray.isEmpty()) {
            return ToolExecutionOutput(
                toolResultJson = errorJson("operations 不能为空"),
                traceLabel = "生成变更提案失败",
                rejectionErrors = listOf("operations 不能为空"),
            )
        }
        if (opsArray.size > MAX_PROPOSAL_OPERATIONS) {
            val msg = "单次提案最多支持 $MAX_PROPOSAL_OPERATIONS 项操作，请分批整理"
            return ToolExecutionOutput(
                toolResultJson = errorJson(msg),
                traceLabel = "生成变更提案超限",
                rejectionErrors = listOf(msg),
            )
        }

        val allCategories = categoryDao.getAllOnce()
        val allTags = tagDao.getAllOnce()

        // Track pending creations/restorations & target uniqueness inside this single proposal
        val pendingCategoriesByKey = mutableMapOf<String, Pair<String, CategoryRef.Pending>>() // key -> (itemId, ref)
        val pendingTagsByLower = mutableMapOf<String, Pair<String, TagRef.Pending>>() // lowerName -> (itemId, ref)
        val touchedTxIds = mutableSetOf<Long>()
        val touchedTagIds = mutableSetOf<Long>()
        val pendingRenameTargetsLower = mutableSetOf<String>()
        val pendingRenamesByNewLower = mutableMapOf<String, Pair<String, TagRef.Existing>>() // newLower -> (renameItemId, existingRefWithNewName)
        var autoTagSeq = 1

        val preparedItems = mutableListOf<PreparedMutationItem>()
        val errors = mutableListOf<String>()
        val existingRules = encryptedSettingsStore?.getAiCustomRules()?.rules.orEmpty()
        val pendingRuleNormalized = mutableSetOf<String>()

        // Pre-pass: load referenced transaction IDs once in batch
        val referencedTxIds = opsArray.mapNotNull { elem ->
            (elem as? JsonObject)?.let { readTransactionId(it) }
        }.distinct()
        val txById: Map<Long, TransactionWithDetails> = if (referencedTxIds.isEmpty()) {
            emptyMap()
        } else {
            transactionDao.getWithDetailsByIds(referencedTxIds).associateBy { it.transaction.id }
        }

        // First process category/tag creation/restoration ops so transaction ops can reference them regardless of JSON order
        val indexedOps = opsArray.mapIndexedNotNull { idx, elem ->
            val obj = elem as? JsonObject
            if (obj == null) {
                errors.add("第 ${idx + 1} 项不是有效的 JSON 对象")
                null
            } else {
                idx to obj
            }
        }

        val prereqOps = indexedOps.filter { (_, obj) ->
            val op = readString(obj, "op")?.uppercase()
            op == "CREATE_CATEGORY" || op == "RESTORE_CATEGORY" || op == "CREATE_TAG"
        }
        val renameTagOps = indexedOps.filter { (_, obj) ->
            readString(obj, "op")?.uppercase() == "RENAME_TAG"
        }
        val prereqAndRenameIndices = (prereqOps + renameTagOps).map { it.first }.toSet()
        val mainOps = indexedOps.filterNot { (idx, _) -> idx in prereqAndRenameIndices }

        for ((idx, obj) in prereqOps + renameTagOps + mainOps) {
            val op = readString(obj, "op")?.uppercase().orEmpty()
            val itemId = "item_${idx + 1}"
            when (op) {
                "CREATE_CATEGORY", "RESTORE_CATEGORY" -> {
                    prepareCategoryOp(
                        idx = idx,
                        itemId = itemId,
                        op = op,
                        obj = obj,
                        allCategories = allCategories,
                        pendingCategoriesByKey = pendingCategoriesByKey,
                        preparedItems = preparedItems,
                        errors = errors,
                    )
                }
                "CREATE_TAG" -> {
                    prepareCreateTagOp(
                        idx = idx,
                        itemId = itemId,
                        obj = obj,
                        allTags = allTags,
                        pendingTagsByLower = pendingTagsByLower,
                        preparedItems = preparedItems,
                        errors = errors,
                    )
                }
                "CREATE_TRANSACTION" -> {
                    prepareCreateTransactionOp(
                        idx = idx,
                        itemId = itemId,
                        obj = obj,
                        allCategories = allCategories,
                        allTags = allTags,
                        pendingCategoriesByKey = pendingCategoriesByKey,
                        pendingTagsByLower = pendingTagsByLower,
                        pendingRenamesByNewLower = pendingRenamesByNewLower,
                        preparedItems = preparedItems,
                        errors = errors,
                        nextAutoTagItemId = { "item_auto_tag_${autoTagSeq++}" },
                    )
                }
                "UPDATE_TRANSACTION" -> {
                    prepareUpdateTransactionOp(
                        idx = idx,
                        itemId = itemId,
                        obj = obj,
                        txById = txById,
                        touchedTxIds = touchedTxIds,
                        allCategories = allCategories,
                        allTags = allTags,
                        pendingCategoriesByKey = pendingCategoriesByKey,
                        pendingTagsByLower = pendingTagsByLower,
                        pendingRenamesByNewLower = pendingRenamesByNewLower,
                        preparedItems = preparedItems,
                        errors = errors,
                        nextAutoTagItemId = { "item_auto_tag_${autoTagSeq++}" },
                    )
                }
                "DELETE_TRANSACTION" -> {
                    prepareDeleteTransactionOp(
                        idx = idx,
                        itemId = itemId,
                        obj = obj,
                        txById = txById,
                        touchedTxIds = touchedTxIds,
                        preparedItems = preparedItems,
                        errors = errors,
                    )
                }
                "RENAME_TAG" -> {
                    prepareRenameTagOp(
                        idx = idx,
                        itemId = itemId,
                        obj = obj,
                        allTags = allTags,
                        touchedTagIds = touchedTagIds,
                        pendingTagsByLower = pendingTagsByLower,
                        pendingRenameTargetsLower = pendingRenameTargetsLower,
                        pendingRenamesByNewLower = pendingRenamesByNewLower,
                        preparedItems = preparedItems,
                        errors = errors,
                    )
                }
                "MERGE_TAG" -> {
                    prepareMergeTagOp(
                        idx = idx,
                        itemId = itemId,
                        obj = obj,
                        allTags = allTags,
                        touchedTagIds = touchedTagIds,
                        preparedItems = preparedItems,
                        errors = errors,
                    )
                }
                "DELETE_TAG" -> {
                    prepareDeleteTagOp(
                        idx = idx,
                        itemId = itemId,
                        obj = obj,
                        allTags = allTags,
                        touchedTagIds = touchedTagIds,
                        preparedItems = preparedItems,
                        errors = errors,
                    )
                }
                "ADD_AI_RULE", "ADD_RULE", "CREATE_AI_RULE", "CREATE_RULE", "SAVE_AI_RULE", "SAVE_RULE" -> {
                    prepareAddAiRuleOp(
                        idx = idx,
                        itemId = itemId,
                        obj = obj,
                        existingRulesCount = existingRules.size,
                        existingRuleNormalized = existingRules.mapTo(mutableSetOf()) {
                            AiCustomRulesConfig.normalizeForDuplicateCheck(it.content)
                        },
                        pendingRuleNormalized = pendingRuleNormalized,
                        preparedItems = preparedItems,
                        errors = errors,
                    )
                }
                else -> errors.add("第 ${idx + 1} 项不支持的操作类型：$op")
            }
        }

        if (preparedItems.isEmpty()) {
            val errBody = buildJsonObject {
                put("status", "REJECTED")
                put("accepted_count", 0)
                put(
                    "errors",
                    buildJsonArray { errors.forEach { add(JsonPrimitive(it)) } },
                )
                put(
                    "note",
                    "提案校验未通过，客户端未生成任何审批卡片。请根据 errors 修正参数后重新调用 propose_ledger_changes；严禁在未成功生成提案时向用户声称已提交提案。",
                )
            }
            return ToolExecutionOutput(
                toolResultJson = json.encodeToString(JsonObject.serializer(), errBody),
                preparedProposal = null,
                traceLabel = "变更提案校验未通过（${errors.size} 处错误）",
                rejectionErrors = errors,
            )
        }

        val proposal = PreparedProposal(
            proposalId = UUID.randomUUID().toString(),
            summary = summary,
            items = preparedItems,
            createdAtMillis = clock.millis(),
        )
        val okBody = buildJsonObject {
            put("status", "PROPOSAL_CREATED_AWAITING_USER_APPROVAL")
            put("proposal_id", proposal.proposalId)
            put("accepted_count", preparedItems.size)
            put("rejected_count", errors.size)
            if (errors.isNotEmpty()) {
                put("rejected_reasons", buildJsonArray { errors.forEach { add(JsonPrimitive(it)) } })
            }
            put("note", "提案已生成并展示给用户审批，尚未写入数据库。请用简洁中文向用户说明提案内容并提示在卡片上确认。")
        }
        return ToolExecutionOutput(
            toolResultJson = json.encodeToString(JsonObject.serializer(), okBody),
            preparedProposal = proposal,
            traceLabel = "已生成待审批提案（${preparedItems.size} 项）",
        )
    }

    private suspend fun prepareCategoryOp(
        idx: Int,
        itemId: String,
        op: String,
        obj: JsonObject,
        allCategories: List<CategoryEntity>,
        pendingCategoriesByKey: MutableMap<String, Pair<String, CategoryRef.Pending>>,
        preparedItems: MutableList<PreparedMutationItem>,
        errors: MutableList<String>,
    ) {
        val type = parseTypeStrict(readString(obj, "type"))
        if (type == null) {
            errors.add("第 ${idx + 1} 项缺少有效 type（EXPENSE/INCOME）")
            return
        }
        val name = (readString(obj, "category_name")
            ?: readString(obj, "category")
            ?: readString(obj, "name"))?.trim()?.take(16).orEmpty()
        if (name.isEmpty()) {
            errors.add("第 ${idx + 1} 项缺少分类名 category_name")
            return
        }
        val pendingKey = "${type.dbValue}:${name.lowercase()}"
        if (pendingKey in pendingCategoriesByKey) {
            errors.add("第 ${idx + 1} 项重复创建/恢复分类「$name」")
            return
        }

        val existing = allCategories.firstOrNull {
            it.type == type.dbValue && it.name.trim().equals(name, ignoreCase = true)
        }
        val typeLabel = if (type == TransactionType.INCOME) "收入" else "支出"

        if (existing != null) {
            if (!existing.isArchived) {
                errors.add("第 ${idx + 1} 项：${typeLabel}分类「${existing.name}」已启用，无需重复创建")
                return
            }
            val beforeTxCount = transactionDao.countByCategoryId(existing.id)
            val ref = CategoryRef.Pending(pendingKey = pendingKey, name = existing.name, type = type)
            pendingCategoriesByKey[pendingKey] = itemId to ref
            preparedItems.add(
                PreparedMutationItem(
                    itemId = itemId,
                    kind = ProposalOperationKind.RESTORE_CATEGORY,
                    title = "恢复${typeLabel}分类「${existing.name}」",
                    beforeSummary = "状态：已归档（关联 $beforeTxCount 笔历史流水）",
                    afterSummary = "状态：恢复为活跃${typeLabel}分类",
                    action = PreparedMutationAction.RestoreCategory(
                        pendingKey = pendingKey,
                        categoryId = existing.id,
                        name = existing.name,
                        type = type,
                        beforeTxCount = beforeTxCount,
                    ),
                ),
            )
            return
        }

        if (op == "RESTORE_CATEGORY") {
            errors.add("第 ${idx + 1} 项：未找到已归档的${typeLabel}分类「$name」")
            return
        }

        val iconKey = if (type == TransactionType.INCOME) "other_income" else "other_expense"
        val isPeriodicFixedDefault = readBoolean(obj, "is_periodic_fixed_default") ?: false
        val ref = CategoryRef.Pending(pendingKey = pendingKey, name = name, type = type)
        pendingCategoriesByKey[pendingKey] = itemId to ref
        preparedItems.add(
            PreparedMutationItem(
                itemId = itemId,
                kind = ProposalOperationKind.CREATE_CATEGORY,
                title = "新建${typeLabel}分类「$name」",
                beforeSummary = "无此${typeLabel}分类",
                afterSummary = "新增活跃${typeLabel}分类「$name」${if (isPeriodicFixedDefault) "（默认周期固定）" else ""}",
                action = PreparedMutationAction.CreateCategory(
                    pendingKey = pendingKey,
                    name = name,
                    type = type,
                    iconKey = iconKey,
                    colorArgb = CategoryRepository.DEFAULT_CATEGORY_COLOR_ARGB,
                    isPeriodicFixedDefault = isPeriodicFixedDefault,
                ),
            ),
        )
    }

    private fun prepareCreateTagOp(
        idx: Int,
        itemId: String,
        obj: JsonObject,
        allTags: List<TagEntity>,
        pendingTagsByLower: MutableMap<String, Pair<String, TagRef.Pending>>,
        preparedItems: MutableList<PreparedMutationItem>,
        errors: MutableList<String>,
    ) {
        val cleanName = (readString(obj, "tag_name")
            ?: readString(obj, "tag")
            ?: readString(obj, "name"))?.trim()?.removePrefix("#")?.take(16).orEmpty()
        if (cleanName.isEmpty()) {
            errors.add("第 ${idx + 1} 项缺少标签名 tag_name")
            return
        }
        val lower = cleanName.lowercase()
        if (allTags.any { it.name.trim().equals(cleanName, ignoreCase = true) }) {
            errors.add("第 ${idx + 1} 项：标签「#$cleanName」已存在")
            return
        }
        if (lower in pendingTagsByLower) {
            errors.add("第 ${idx + 1} 项重复新建标签「#$cleanName」")
            return
        }
        val ref = TagRef.Pending(pendingKey = lower, name = cleanName)
        pendingTagsByLower[lower] = itemId to ref
        preparedItems.add(
            PreparedMutationItem(
                itemId = itemId,
                kind = ProposalOperationKind.CREATE_TAG,
                title = "新建标签 #$cleanName",
                beforeSummary = "标签库中无此标签",
                afterSummary = "新增标签 #$cleanName",
                action = PreparedMutationAction.CreateTag(pendingKey = lower, name = cleanName),
            ),
        )
    }

    private fun prepareCreateTransactionOp(
        idx: Int,
        itemId: String,
        obj: JsonObject,
        allCategories: List<CategoryEntity>,
        allTags: List<TagEntity>,
        pendingCategoriesByKey: Map<String, Pair<String, CategoryRef.Pending>>,
        pendingTagsByLower: MutableMap<String, Pair<String, TagRef.Pending>>,
        pendingRenamesByNewLower: Map<String, Pair<String, TagRef.Existing>>,
        preparedItems: MutableList<PreparedMutationItem>,
        errors: MutableList<String>,
        nextAutoTagItemId: () -> String,
    ) {
        val rawType = readString(obj, "type")?.trim()?.ifEmpty { null }
        val type = if (rawType == null) {
            TransactionType.EXPENSE
        } else {
            parseTypeStrict(rawType) ?: run {
                errors.add("第 ${idx + 1} 项新增流水 type 无效：$rawType（仅支持 EXPENSE 或 INCOME）")
                return
            }
        }
        val amountCents = (readString(obj, "amount") ?: readString(obj, "amount_yuan"))?.let {
            AiRecordParser.parseAmountCentsStrict(it)
        }
        if (amountCents == null) {
            errors.add("第 ${idx + 1} 项新增流水金额无效")
            return
        }
        val catName = (readString(obj, "category_name") ?: readString(obj, "category"))?.trim().orEmpty()
        val (catRef, catDepId) = resolveCategoryForProposal(
            type = type,
            rawName = catName,
            allCategories = allCategories,
            pendingCategoriesByKey = pendingCategoriesByKey,
            allowArchivedId = null,
        ) ?: run {
            errors.add("第 ${idx + 1} 项新增流水找不到匹配的活跃分类「$catName」")
            return
        }

        val today = LocalDate.now(clock.withZone(zoneId))
        val rawDate = readString(obj, "date")?.trim()?.ifEmpty { null }
        val date = if (rawDate == null) {
            today
        } else {
            parseIsoDateOrNull(rawDate) ?: run {
                errors.add("第 ${idx + 1} 项新增流水日期格式无效：$rawDate")
                return
            }
        }
        val occurredAt = LedgerDateTimeHelper.combineDateWithReferenceTime(date, clock.instant(), zoneId)
        val note = readString(obj, "note")?.trim()?.take(120).orEmpty()

        val tagNames = readStringList(obj, "set_tags")
            .ifEmpty { readStringList(obj, "add_tags") }
            .ifEmpty { readStringList(obj, "tags") }
        val deps = linkedSetOf<String>()
        if (catDepId != null) deps.add(catDepId)
        val tagRefs = mutableListOf<TagRef>()
        val stagedTagsByLower = linkedMapOf<String, Pair<String, TagRef.Pending>>()
        val stagedTagItems = mutableListOf<PreparedMutationItem>()
        for (rawTag in tagNames) {
            val resolved = resolveOrSynthesizeTagForProposal(
                rawName = rawTag,
                allTags = allTags,
                pendingTagsByLower = pendingTagsByLower,
                pendingRenamesByNewLower = pendingRenamesByNewLower,
                stagedTagsByLower = stagedTagsByLower,
                stagedTagItems = stagedTagItems,
                nextAutoTagItemId = nextAutoTagItemId,
            )
            if (resolved == null) {
                errors.add("第 ${idx + 1} 项标签名无效：「#$rawTag」")
                return
            }
            tagRefs.add(resolved.first)
            resolved.second?.let { deps.add(it) }
        }
        // Commit synthesized CREATE_TAG prerequisites only after all validation passes
        pendingTagsByLower.putAll(stagedTagsByLower)
        preparedItems.addAll(stagedTagItems)

        val catDisplay = when (catRef) {
            is CategoryRef.Existing -> catRef.name
            is CategoryRef.Pending -> "${catRef.name}(新建)"
        }
        val explicitFixed = readBoolean(obj, "is_periodic_fixed")
        val inheritedFixed = when (catRef) {
            is CategoryRef.Existing -> allCategories.firstOrNull { it.id == catRef.categoryId }?.isPeriodicFixedDefault == true
            is CategoryRef.Pending -> preparedItems.firstNotNullOfOrNull { item ->
                when (val act = item.action) {
                    is PreparedMutationAction.CreateCategory -> if (act.pendingKey == catRef.pendingKey) act.isPeriodicFixedDefault else null
                    is PreparedMutationAction.RestoreCategory -> if (act.pendingKey == catRef.pendingKey) {
                        allCategories.firstOrNull { it.id == act.categoryId }?.isPeriodicFixedDefault == true
                    } else {
                        null
                    }
                    else -> null
                }
            } == true
        }
        val effectiveFixed = explicitFixed ?: inheritedFixed
        val fixedSuffix = if (effectiveFixed) " · 周期固定" else ""
        val sign = if (type == TransactionType.INCOME) "+" else "-"
        val tagSuffix = if (tagRefs.isEmpty()) "" else " · " + tagRefs.joinToString(" ") { "#${it.displayName()}" }
        preparedItems.add(
            PreparedMutationItem(
                itemId = itemId,
                kind = ProposalOperationKind.CREATE_TRANSACTION,
                title = "新增${if (type == TransactionType.INCOME) "收入" else "支出"} ${LedgerCurrency.formatCents(amountCents)}",
                beforeSummary = "新增一笔账单记录",
                afterSummary = "$date · $catDisplay · $sign${LedgerCurrency.formatCents(amountCents)}$fixedSuffix${if (note.isNotBlank()) " · $note" else ""}$tagSuffix",
                dependsOnItemIds = deps,
                action = PreparedMutationAction.CreateTransaction(
                    amountCents = amountCents,
                    type = type,
                    categoryRef = catRef,
                    note = note,
                    occurredAt = occurredAt,
                    tagRefs = tagRefs,
                    isPeriodicFixed = explicitFixed,
                ),
            ),
        )
    }

    private fun prepareUpdateTransactionOp(
        idx: Int,
        itemId: String,
        obj: JsonObject,
        txById: Map<Long, TransactionWithDetails>,
        touchedTxIds: MutableSet<Long>,
        allCategories: List<CategoryEntity>,
        allTags: List<TagEntity>,
        pendingCategoriesByKey: Map<String, Pair<String, CategoryRef.Pending>>,
        pendingTagsByLower: MutableMap<String, Pair<String, TagRef.Pending>>,
        pendingRenamesByNewLower: Map<String, Pair<String, TagRef.Existing>>,
        preparedItems: MutableList<PreparedMutationItem>,
        errors: MutableList<String>,
        nextAutoTagItemId: () -> String,
    ) {
        val txId = readTransactionId(obj)
        if (txId == null) {
            errors.add("第 ${idx + 1} 项 UPDATE_TRANSACTION 缺少 transaction_id")
            return
        }
        if (!touchedTxIds.add(txId)) {
            errors.add("第 ${idx + 1} 项重复操作同一笔流水 #$txId")
            return
        }
        val existing = txById[txId]
        if (existing == null) {
            errors.add("第 ${idx + 1} 项找不到流水 #$txId")
            return
        }

        val oldDomain = existing.toDomain()
        val rawNewType = readString(obj, "type")?.trim()?.ifEmpty { null }
        val newType = if (rawNewType == null) {
            oldDomain.type
        } else {
            parseTypeStrict(rawNewType) ?: run {
                errors.add("第 ${idx + 1} 项流水 #$txId 的 type 无效：$rawNewType（仅支持 EXPENSE 或 INCOME）")
                return
            }
        }
        val newAmountCents = (readString(obj, "amount") ?: readString(obj, "amount_yuan"))?.let {
            AiRecordParser.parseAmountCentsStrict(it) ?: run {
                errors.add("第 ${idx + 1} 项流水 #$txId 的新金额无效")
                return
            }
        } ?: oldDomain.amountCents

        val deps = linkedSetOf<String>()
        val requestedCatName = (readString(obj, "category_name") ?: readString(obj, "category"))
            ?.trim()?.ifEmpty { null }
        val newCatRef: CategoryRef = if (requestedCatName != null) {
            val resolved = resolveCategoryForProposal(
                type = newType,
                rawName = requestedCatName,
                allCategories = allCategories,
                pendingCategoriesByKey = pendingCategoriesByKey,
                allowArchivedId = if (newType == oldDomain.type) oldDomain.category.id else null,
            )
            if (resolved == null) {
                errors.add("第 ${idx + 1} 项流水 #$txId 找不到匹配的目标分类「$requestedCatName」")
                return
            }
            resolved.second?.let { deps.add(it) }
            resolved.first
        } else {
            if (newType != oldDomain.type) {
                errors.add("第 ${idx + 1} 项流水 #$txId 切换收支类型时必须指定同类型 category_name")
                return
            }
            CategoryRef.Existing(oldDomain.category.id, oldDomain.category.name, oldDomain.type)
        }

        val oldDate = LedgerDateTimeHelper.epochMillisToLocalDate(oldDomain.occurredAt, zoneId)
        val newDate = readString(obj, "date")?.let { raw ->
            parseIsoDateOrNull(raw) ?: run {
                errors.add("第 ${idx + 1} 项流水 #$txId 的新日期格式无效：$raw")
                return
            }
        } ?: oldDate
        val newOccurredAt = if (newDate == oldDate) {
            oldDomain.occurredAt
        } else {
            // Preserve original local wall-clock time when only changing calendar date
            LedgerDateTimeHelper.combineDateWithReferenceTime(
                date = newDate,
                referenceInstant = Instant.ofEpochMilli(oldDomain.occurredAt),
                zoneId = zoneId,
            )
        }

        val noteElem = obj["note"]
        val newNote = if (noteElem is JsonPrimitive && noteElem !is JsonNull) {
            noteElem.contentOrNull?.trim()?.take(120).orEmpty()
        } else {
            oldDomain.note
        }

        val desiredTagRefs = linkedMapOf<String, TagRef>()
        val stagedTagsByLower = linkedMapOf<String, Pair<String, TagRef.Pending>>()
        val stagedTagItems = mutableListOf<PreparedMutationItem>()
        val setTagsElem = obj["set_tags"]
        val hasAddTags = obj["add_tags"].let { it != null && it !is JsonNull }
        val hasRemoveTags = obj["remove_tags"].let { it != null && it !is JsonNull }
        val tagsAliasElem = if ((setTagsElem == null || setTagsElem is JsonNull) && !hasAddTags && !hasRemoveTags) {
            obj["tags"].takeIf { it != null && it !is JsonNull }
        } else {
            null
        }
        if (setTagsElem != null && setTagsElem !is JsonNull) {
            if (setTagsElem !is JsonArray && setTagsElem !is JsonPrimitive) {
                errors.add("第 ${idx + 1} 项流水 #$txId 的 set_tags 必须是数组")
                return
            }
            for (rawTag in readStringList(obj, "set_tags")) {
                val resolved = resolveOrSynthesizeTagForProposal(
                    rawName = rawTag,
                    allTags = allTags,
                    pendingTagsByLower = pendingTagsByLower,
                    pendingRenamesByNewLower = pendingRenamesByNewLower,
                    stagedTagsByLower = stagedTagsByLower,
                    stagedTagItems = stagedTagItems,
                    nextAutoTagItemId = nextAutoTagItemId,
                ) ?: run {
                    errors.add("第 ${idx + 1} 项流水 #$txId 的标签名无效：「#$rawTag」")
                    return
                }
                desiredTagRefs[resolved.first.displayName().lowercase()] = resolved.first
                resolved.second?.let { deps.add(it) }
            }
        } else if (tagsAliasElem != null) {
            if (tagsAliasElem !is JsonArray && tagsAliasElem !is JsonPrimitive) {
                errors.add("第 ${idx + 1} 项流水 #$txId 的 tags 必须是数组")
                return
            }
            for (rawTag in readStringList(obj, "tags")) {
                val resolved = resolveOrSynthesizeTagForProposal(
                    rawName = rawTag,
                    allTags = allTags,
                    pendingTagsByLower = pendingTagsByLower,
                    pendingRenamesByNewLower = pendingRenamesByNewLower,
                    stagedTagsByLower = stagedTagsByLower,
                    stagedTagItems = stagedTagItems,
                    nextAutoTagItemId = nextAutoTagItemId,
                ) ?: run {
                    errors.add("第 ${idx + 1} 项流水 #$txId 的标签名无效：「#$rawTag」")
                    return
                }
                desiredTagRefs[resolved.first.displayName().lowercase()] = resolved.first
                resolved.second?.let { deps.add(it) }
            }
        } else {
            oldDomain.tags.forEach { t ->
                desiredTagRefs[t.name.lowercase()] = TagRef.Existing(t.id, t.name)
            }
            readStringList(obj, "remove_tags").forEach { rm ->
                desiredTagRefs.remove(rm.lowercase())
            }
            for (addTag in readStringList(obj, "add_tags")) {
                val resolved = resolveOrSynthesizeTagForProposal(
                    rawName = addTag,
                    allTags = allTags,
                    pendingTagsByLower = pendingTagsByLower,
                    pendingRenamesByNewLower = pendingRenamesByNewLower,
                    stagedTagsByLower = stagedTagsByLower,
                    stagedTagItems = stagedTagItems,
                    nextAutoTagItemId = nextAutoTagItemId,
                ) ?: run {
                    errors.add("第 ${idx + 1} 项流水 #$txId 的标签名无效：「#$addTag」")
                    return
                }
                desiredTagRefs[resolved.first.displayName().lowercase()] = resolved.first
                resolved.second?.let { deps.add(it) }
            }
        }

        val beforeTagIds = oldDomain.tags.map { it.id }.toSet()
        val newIsPeriodicFixed = readBoolean(obj, "is_periodic_fixed") ?: oldDomain.isPeriodicFixed
        val newTagList = desiredTagRefs.values.toList()
        val noOp = newType == oldDomain.type &&
            newAmountCents == oldDomain.amountCents &&
            newOccurredAt == oldDomain.occurredAt &&
            newNote == oldDomain.note &&
            newIsPeriodicFixed == oldDomain.isPeriodicFixed &&
            newCatRef is CategoryRef.Existing &&
            newCatRef.categoryId == oldDomain.category.id &&
            newTagList.all { it is TagRef.Existing } &&
            newTagList.map { (it as TagRef.Existing).tagId }.toSet() == beforeTagIds
        if (noOp) {
            errors.add("第 ${idx + 1} 项流水 #$txId 无任何实质变化，已跳过")
            return
        }
        // Commit synthesized CREATE_TAG prerequisites only after all validation passes and op is not a no-op
        pendingTagsByLower.putAll(stagedTagsByLower)
        preparedItems.addAll(stagedTagItems)

        val showFixedDiff = newIsPeriodicFixed != oldDomain.isPeriodicFixed
        val beforeSummary = formatTxSummary(
            date = oldDate,
            categoryName = oldDomain.category.name,
            amountCents = oldDomain.amountCents,
            note = oldDomain.note,
            tagNames = oldDomain.tags.map { it.name },
            fixedLabel = if (showFixedDiff) (if (oldDomain.isPeriodicFixed) "周期固定" else "日常") else null,
        )
        val newCatDisplay = when (newCatRef) {
            is CategoryRef.Existing -> newCatRef.name
            is CategoryRef.Pending -> "${newCatRef.name}(新)"
        }
        val afterSummary = formatTxSummary(
            date = newDate,
            categoryName = newCatDisplay,
            amountCents = newAmountCents,
            note = newNote,
            tagNames = newTagList.map { it.displayName() },
            fixedLabel = if (showFixedDiff) (if (newIsPeriodicFixed) "周期固定" else "日常") else null,
        )

        preparedItems.add(
            PreparedMutationItem(
                itemId = itemId,
                kind = ProposalOperationKind.UPDATE_TRANSACTION,
                title = "修改流水 #$txId（${oldDomain.note.ifBlank { oldDomain.category.name }}）",
                beforeSummary = beforeSummary,
                afterSummary = afterSummary,
                dependsOnItemIds = deps,
                action = PreparedMutationAction.UpdateTransaction(
                    transactionId = txId,
                    beforeSnapshot = TransactionSnapshot(
                        entity = existing.transaction,
                        tagIds = beforeTagIds,
                    ),
                    newAmountCents = newAmountCents,
                    newType = newType,
                    newCategoryRef = newCatRef,
                    newNote = newNote,
                    newOccurredAt = newOccurredAt,
                    desiredTagRefs = newTagList,
                    newIsPeriodicFixed = newIsPeriodicFixed,
                ),
            ),
        )
    }

    private fun prepareDeleteTransactionOp(
        idx: Int,
        itemId: String,
        obj: JsonObject,
        txById: Map<Long, TransactionWithDetails>,
        touchedTxIds: MutableSet<Long>,
        preparedItems: MutableList<PreparedMutationItem>,
        errors: MutableList<String>,
    ) {
        val txId = readTransactionId(obj)
        if (txId == null) {
            errors.add("第 ${idx + 1} 项 DELETE_TRANSACTION 缺少 transaction_id")
            return
        }
        if (!touchedTxIds.add(txId)) {
            errors.add("第 ${idx + 1} 项重复操作同一笔流水 #$txId")
            return
        }
        val existing = txById[txId]
        if (existing == null) {
            errors.add("第 ${idx + 1} 项找不到待删除流水 #$txId")
            return
        }
        val domain = existing.toDomain()
        val date = LedgerDateTimeHelper.epochMillisToLocalDate(domain.occurredAt, zoneId)
        preparedItems.add(
            PreparedMutationItem(
                itemId = itemId,
                kind = ProposalOperationKind.DELETE_TRANSACTION,
                title = "删除流水 #$txId（${LedgerCurrency.formatCents(domain.amountCents)}）",
                beforeSummary = formatTxSummary(
                    date = date,
                    categoryName = domain.category.name,
                    amountCents = domain.amountCents,
                    note = domain.note,
                    tagNames = domain.tags.map { it.name },
                ),
                afterSummary = "永久移除该笔流水（本次会话内支持撤销恢复）",
                action = PreparedMutationAction.DeleteTransaction(
                    transactionId = txId,
                    beforeSnapshot = TransactionSnapshot(
                        entity = existing.transaction,
                        tagIds = domain.tags.map { it.id }.toSet(),
                    ),
                ),
            ),
        )
    }

    private fun prepareRenameTagOp(
        idx: Int,
        itemId: String,
        obj: JsonObject,
        allTags: List<TagEntity>,
        touchedTagIds: MutableSet<Long>,
        pendingTagsByLower: Map<String, Pair<String, TagRef.Pending>>,
        pendingRenameTargetsLower: MutableSet<String>,
        pendingRenamesByNewLower: MutableMap<String, Pair<String, TagRef.Existing>>,
        preparedItems: MutableList<PreparedMutationItem>,
        errors: MutableList<String>,
    ) {
        val oldName = (readString(obj, "tag_name")
            ?: readString(obj, "tag")
            ?: readString(obj, "name"))?.trim()?.removePrefix("#").orEmpty()
        val newName = readString(obj, "new_tag_name")?.trim()?.removePrefix("#")?.take(16).orEmpty()
        if (oldName.isEmpty() || newName.isEmpty()) {
            errors.add("第 ${idx + 1} 项 RENAME_TAG 缺少 tag_name 或 new_tag_name")
            return
        }
        val target = findTagExactThenIgnoreCase(oldName, allTags)
        if (target == null) {
            errors.add("第 ${idx + 1} 项找不到标签「#$oldName」")
            return
        }
        if (target.id in touchedTagIds) {
            errors.add("第 ${idx + 1} 项与同提案中其他标签操作冲突：#${target.name}")
            return
        }
        if (target.name == newName) {
            errors.add("第 ${idx + 1} 项标签名未变化")
            return
        }
        val newLower = newName.lowercase()
        if (allTags.any { it.id != target.id && it.name.equals(newName, ignoreCase = true) } ||
            newLower in pendingTagsByLower ||
            newLower in pendingRenameTargetsLower
        ) {
            errors.add("第 ${idx + 1} 项目标标签名「#$newName」已存在或与同批重命名冲突（如需合并请用 MERGE_TAG）")
            return
        }
        touchedTagIds.add(target.id)
        pendingRenameTargetsLower.add(newLower)
        pendingRenamesByNewLower[newLower] = itemId to TagRef.Existing(target.id, newName)
        preparedItems.add(
            PreparedMutationItem(
                itemId = itemId,
                kind = ProposalOperationKind.RENAME_TAG,
                title = "重命名标签 #${target.name}",
                beforeSummary = "原标签：#${target.name}",
                afterSummary = "新标签：#$newName",
                action = PreparedMutationAction.RenameTag(
                    tagId = target.id,
                    beforeName = target.name,
                    afterName = newName,
                ),
            ),
        )
    }

    private suspend fun prepareMergeTagOp(
        idx: Int,
        itemId: String,
        obj: JsonObject,
        allTags: List<TagEntity>,
        touchedTagIds: MutableSet<Long>,
        preparedItems: MutableList<PreparedMutationItem>,
        errors: MutableList<String>,
    ) {
        val srcName = readString(obj, "source_tag_name")?.trim()?.removePrefix("#").orEmpty()
        val dstName = readString(obj, "target_tag_name")?.trim()?.removePrefix("#").orEmpty()
        if (srcName.isEmpty() || dstName.isEmpty()) {
            errors.add("第 ${idx + 1} 项 MERGE_TAG 缺少 source_tag_name 或 target_tag_name")
            return
        }
        val source = findTagExactThenIgnoreCase(srcName, allTags)
        val target = findTagExactThenIgnoreCase(dstName, allTags)
        if (source == null || target == null) {
            errors.add("第 ${idx + 1} 项 MERGE_TAG 找不到源标签「#$srcName」或目标标签「#$dstName」")
            return
        }
        if (source.id == target.id) {
            errors.add("第 ${idx + 1} 项源标签与目标标签相同")
            return
        }
        if (source.id in touchedTagIds || target.id in touchedTagIds) {
            errors.add("第 ${idx + 1} 项与同提案中其他标签操作冲突")
            return
        }
        touchedTagIds.add(source.id)
        touchedTagIds.add(target.id)
        val affectedCount = transactionDao.getTransactionIdsByTagId(source.id).size
        preparedItems.add(
            PreparedMutationItem(
                itemId = itemId,
                kind = ProposalOperationKind.MERGE_TAG,
                title = "合并标签 #${source.name} → #${target.name}",
                beforeSummary = "源标签 #${source.name}（关联 $affectedCount 笔流水）",
                afterSummary = "全部迁移至 #${target.name}，并移除 #${source.name}",
                action = PreparedMutationAction.MergeTag(
                    sourceTagId = source.id,
                    sourceTagName = source.name,
                    targetTagId = target.id,
                    targetTagName = target.name,
                    affectedTransactionCount = affectedCount,
                ),
            ),
        )
    }

    private suspend fun prepareDeleteTagOp(
        idx: Int,
        itemId: String,
        obj: JsonObject,
        allTags: List<TagEntity>,
        touchedTagIds: MutableSet<Long>,
        preparedItems: MutableList<PreparedMutationItem>,
        errors: MutableList<String>,
    ) {
        val tagName = (readString(obj, "tag_name")
            ?: readString(obj, "tag")
            ?: readString(obj, "name"))?.trim()?.removePrefix("#").orEmpty()
        if (tagName.isEmpty()) {
            errors.add("第 ${idx + 1} 项 DELETE_TAG 缺少 tag_name")
            return
        }
        val target = findTagExactThenIgnoreCase(tagName, allTags)
        if (target == null) {
            errors.add("第 ${idx + 1} 项找不到标签「#$tagName」")
            return
        }
        if (!touchedTagIds.add(target.id)) {
            errors.add("第 ${idx + 1} 项与同提案中其他标签操作冲突：#${target.name}")
            return
        }
        val affectedCount = transactionDao.getTransactionIdsByTagId(target.id).size
        preparedItems.add(
            PreparedMutationItem(
                itemId = itemId,
                kind = ProposalOperationKind.DELETE_TAG,
                title = "删除标签 #${target.name}",
                beforeSummary = "标签 #${target.name}（当前关联 $affectedCount 笔流水）",
                afterSummary = "删除该标签并解除其流水关联（不删除流水本身）",
                action = PreparedMutationAction.DeleteTag(
                    tagId = target.id,
                    tagName = target.name,
                    affectedTransactionCount = affectedCount,
                ),
            ),
        )
    }

    private fun prepareAddAiRuleOp(
        idx: Int,
        itemId: String,
        obj: JsonObject,
        existingRulesCount: Int,
        existingRuleNormalized: Set<String>,
        pendingRuleNormalized: MutableSet<String>,
        preparedItems: MutableList<PreparedMutationItem>,
        errors: MutableList<String>,
    ) {
        if (encryptedSettingsStore == null) {
            errors.add("第 ${idx + 1} 项无法保存 AI 规则：当前环境未接入规则存储")
            return
        }
        val rawContent = readString(obj, "rule_content")
            ?: readString(obj, "content")
            ?: readString(obj, "rule")
            ?: readString(obj, "text")
            ?: readString(obj, "memory")
            ?: ""
        val clean = AiCustomRulesConfig.sanitizeContent(rawContent)
        if (clean.isEmpty()) {
            errors.add("第 ${idx + 1} 项缺少有效规则内容 rule_content")
            return
        }
        val dupKey = AiCustomRulesConfig.normalizeForDuplicateCheck(clean)
        if (dupKey in existingRuleNormalized || dupKey in pendingRuleNormalized) {
            errors.add("第 ${idx + 1} 项规则已存在：「$clean」")
            return
        }
        if (existingRulesCount + pendingRuleNormalized.size >= AiCustomRulesConfig.MAX_RULES) {
            errors.add("第 ${idx + 1} 项超出上限：最多支持 ${AiCustomRulesConfig.MAX_RULES} 条持久化 AI 规则")
            return
        }
        pendingRuleNormalized.add(dupKey)
        preparedItems.add(
            PreparedMutationItem(
                itemId = itemId,
                kind = ProposalOperationKind.ADD_AI_RULE,
                title = "持久化 AI 规则",
                beforeSummary = "未配置该条规则",
                afterSummary = "全局生效：「$clean」",
                action = PreparedMutationAction.AddAiRule(
                    ruleId = UUID.randomUUID().toString(),
                    content = clean,
                ),
            ),
        )
    }

    // endregion

    // region Helpers

    private fun resolveCategoryForProposal(
        type: TransactionType,
        rawName: String,
        allCategories: List<CategoryEntity>,
        pendingCategoriesByKey: Map<String, Pair<String, CategoryRef.Pending>>,
        allowArchivedId: Long?,
    ): Pair<CategoryRef, String?>? {
        val clean = rawName.trim()
        if (clean.isEmpty()) return null

        val pendingKey = "${type.dbValue}:${clean.lowercase()}"
        pendingCategoriesByKey[pendingKey]?.let { (depItemId, pendingRef) ->
            return pendingRef to depItemId
        }

        val matched = allCategories.firstOrNull {
            it.type == type.dbValue && it.name.trim().equals(clean, ignoreCase = true)
        } ?: return null
        if (matched.isArchived && matched.id != allowArchivedId) return null
        return CategoryRef.Existing(matched.id, matched.name, type) to null
    }

    private fun resolveOrSynthesizeTagForProposal(
        rawName: String,
        allTags: List<TagEntity>,
        pendingTagsByLower: Map<String, Pair<String, TagRef.Pending>>,
        pendingRenamesByNewLower: Map<String, Pair<String, TagRef.Existing>>,
        stagedTagsByLower: MutableMap<String, Pair<String, TagRef.Pending>>,
        stagedTagItems: MutableList<PreparedMutationItem>,
        nextAutoTagItemId: () -> String,
    ): Pair<TagRef, String?>? {
        val clean = rawName.trim().removePrefix("#").trim()
        if (clean.isEmpty() || clean.length > 16) return null

        val lower = clean.lowercase()
        pendingRenamesByNewLower[lower]?.let { (depItemId, renamedRef) ->
            return renamedRef to depItemId
        }
        pendingTagsByLower[lower]?.let { (depItemId, pendingRef) ->
            return pendingRef to depItemId
        }
        stagedTagsByLower[lower]?.let { (depItemId, stagedRef) ->
            return stagedRef to depItemId
        }
        findTagExactThenIgnoreCase(clean, allTags)?.let { existing ->
            return TagRef.Existing(existing.id, existing.name) to null
        }

        // Automatically synthesize a visible, checkable CREATE_TAG prerequisite item in the same proposal
        // (staged locally so a later validation error in the same transaction op never leaks an orphan tag)
        val autoItemId = nextAutoTagItemId()
        val ref = TagRef.Pending(pendingKey = lower, name = clean)
        stagedTagsByLower[lower] = autoItemId to ref
        stagedTagItems.add(
            PreparedMutationItem(
                itemId = autoItemId,
                kind = ProposalOperationKind.CREATE_TAG,
                title = "新建标签 #$clean",
                beforeSummary = "标签库中无此标签",
                afterSummary = "新增标签 #$clean（供本提案流水自动关联）",
                action = PreparedMutationAction.CreateTag(pendingKey = lower, name = clean),
            ),
        )
        return ref to autoItemId
    }

    private fun findTagExactThenIgnoreCase(name: String, allTags: List<TagEntity>): TagEntity? =
        allTags.firstOrNull { it.name == name }
            ?: allTags.filter { it.name.equals(name, ignoreCase = true) }.minByOrNull { it.id }

    private fun TagRef.displayName(): String = when (this) {
        is TagRef.Existing -> name
        is TagRef.Pending -> name
    }

    private data class ResolvedDateRange(
        val startDate: LocalDate,
        val endDate: LocalDate,
        val startMillis: Long,
        val endExclusiveMillis: Long,
    )

    private fun parseInclusiveDateRange(args: JsonObject): ResolvedDateRange? {
        val start = readString(args, "start_date")?.let { parseIsoDateOrNull(it) } ?: return null
        val end = readString(args, "end_date")?.let { parseIsoDateOrNull(it) } ?: return null
        if (start.isAfter(end)) return null
        val inclusiveDays = ChronoUnit.DAYS.between(start, end) + 1L
        if (inclusiveDays !in 1L..MAX_TOOL_RANGE_DAYS) return null
        val startMillis = start.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val endExclusive = end.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        return ResolvedDateRange(start, end, startMillis, endExclusive)
    }

    private fun parseIsoDateOrNull(raw: String): LocalDate? = try {
        LocalDate.parse(raw.trim().replace('/', '-').take(10), DateTimeFormatter.ISO_LOCAL_DATE)
    } catch (_: Exception) {
        null
    }

    private fun parseTypeStrict(raw: String?): TransactionType? = when (raw?.trim()?.uppercase()) {
        "EXPENSE" -> TransactionType.EXPENSE
        "INCOME" -> TransactionType.INCOME
        else -> null
    }

    private fun parseScope(args: JsonObject): StatsLedgerScope? {
        val raw = readString(args, "scope")?.trim()?.lowercase().orEmpty()
        return when (raw) {
            "", "all" -> StatsLedgerScope.ALL
            "daily" -> StatsLedgerScope.DAILY
            "fixed" -> StatsLedgerScope.FIXED
            else -> null
        }
    }

    private fun matchesScope(tx: LedgerTransaction, scope: StatsLedgerScope): Boolean = when (scope) {
        StatsLedgerScope.ALL -> true
        StatsLedgerScope.DAILY -> !tx.isPeriodicFixed
        StatsLedgerScope.FIXED -> tx.isPeriodicFixed
    }

    private fun readBoolean(obj: JsonObject, key: String): Boolean? {
        val prim = obj[key] as? JsonPrimitive ?: return null
        if (prim is JsonNull) return null
        prim.booleanOrNull?.let { return it }
        return when (prim.contentOrNull?.trim()?.lowercase()) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }

    private fun readString(obj: JsonObject, key: String): String? =
        (obj[key] as? JsonPrimitive)?.contentOrNull

    private fun readInt(obj: JsonObject, key: String): Int? =
        (obj[key] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.trim()?.toIntOrNull() }

    private fun parseOperationsArray(element: JsonElement?): JsonArray? = when (element) {
        is JsonArray -> element
        is JsonPrimitive -> {
            val raw = element.contentOrNull?.trim().orEmpty()
            if (raw.startsWith("[")) {
                try {
                    json.parseToJsonElement(raw) as? JsonArray
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
        }
        else -> null
    }

    private fun readTransactionId(obj: JsonObject): Long? =
        readLong(obj, "transaction_id") ?: readLong(obj, "id")

    private fun readLong(obj: JsonObject, key: String): Long? {
        val prim = obj[key] as? JsonPrimitive ?: return null
        if (prim is JsonNull) return null
        prim.longOrNull?.let { return it }
        val cleaned = prim.contentOrNull?.trim()?.removePrefix("#")?.trim()?.ifEmpty { null } ?: return null
        cleaned.toLongOrNull()?.let { return it }
        return try {
            BigDecimal(cleaned).longValueExact()
        } catch (_: Exception) {
            null
        }
    }

    private fun readStringList(obj: JsonObject, key: String): List<String> = when (val elem = obj[key]) {
        is JsonArray -> elem.mapNotNull { item ->
            (item as? JsonPrimitive)?.contentOrNull?.trim()?.removePrefix("#")?.trim()?.ifEmpty { null }
        }.distinct()
        is JsonPrimitive -> {
            if (elem is JsonNull) {
                emptyList()
            } else {
                elem.contentOrNull?.trim()?.removePrefix("#")?.trim()?.ifEmpty { null }
                    ?.let { listOf(it) } ?: emptyList()
            }
        }
        else -> emptyList()
    }

    private fun formatTxSummary(
        date: LocalDate,
        categoryName: String,
        amountCents: Long,
        note: String,
        tagNames: List<String>,
        fixedLabel: String? = null,
    ): String {
        val fixedPart = if (!fixedLabel.isNullOrBlank()) " · $fixedLabel" else ""
        val notePart = if (note.isNotBlank()) " · $note" else ""
        val tagPart = if (tagNames.isNotEmpty()) " · " + tagNames.joinToString(" ") { "#$it" } else ""
        return "$date · $categoryName · ${LedgerCurrency.formatCents(amountCents)}$fixedPart$notePart$tagPart"
    }

    private fun centsToPlainYuan(cents: Long): String {
        val neg = cents < 0L
        val abs = if (cents == Long.MIN_VALUE) Long.MAX_VALUE else kotlin.math.abs(cents)
        val yuan = abs / 100L
        val fen = abs % 100L
        return "${if (neg) "-" else ""}$yuan.${fen.toString().padStart(2, '0')}"
    }

    private fun formatPermillePercent(permille: Int): String =
        "${permille / 10}.${kotlin.math.abs(permille % 10)}%"

    private fun errorJson(message: String): String =
        json.encodeToString(
            JsonObject.serializer(),
            buildJsonObject { put("error", message) },
        )

    private fun stringProp(description: String): JsonObject = buildJsonObject {
        put("type", "string")
        put("description", description)
    }

    private fun intProp(description: String): JsonObject = buildJsonObject {
        put("type", "integer")
        put("description", description)
    }

    private fun booleanProp(description: String): JsonObject = buildJsonObject {
        put("type", "boolean")
        put("description", description)
    }

    private fun stringArrayProp(description: String): JsonObject = buildJsonObject {
        put("type", "array")
        put("description", description)
        put("items", buildJsonObject { put("type", "string") })
    }

    // endregion

    companion object {
        const val TOOL_GET_PERIOD_SUMMARY: String = "get_period_summary"
        const val TOOL_SEARCH_TRANSACTIONS: String = "search_transactions"
        const val TOOL_GET_TREND_SERIES: String = "get_trend_series"
        const val TOOL_GET_SPENDING_PATTERNS: String = "get_spending_patterns"
        const val TOOL_PROPOSE_LEDGER_CHANGES: String = "propose_ledger_changes"

        private const val DEFAULT_SEARCH_LIMIT: Int = 30
        private const val MAX_SEARCH_LIMIT: Int = 50
        private const val MAX_TOOL_RANGE_DAYS: Long = 366L
        private const val MAX_PROPOSAL_OPERATIONS: Int = 50
        private val TIME_HH_MM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    }
}
