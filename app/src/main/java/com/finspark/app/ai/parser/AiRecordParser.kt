package com.finspark.app.ai.parser

import com.finspark.app.ai.AiCustomRulePromptFormatter
import com.finspark.app.ai.client.AiChatMessage
import com.finspark.app.ai.client.AiContentPart
import com.finspark.app.data.local.prefs.AiCustomRule
import com.finspark.app.domain.calculator.AmountExpressionEvaluator
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.Tag
import com.finspark.app.domain.model.TransactionType
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

sealed interface CategorySuggestion {
    data class CreateNew(val suggestedName: String) : CategorySuggestion
    data class RestoreArchived(val category: Category) : CategorySuggestion
}

data class AiParsedRecordDraft(
    val draftKey: String,
    val type: TransactionType,
    val amountCents: Long,
    val categoryId: Long,
    val matchedCategoryName: String,
    val date: LocalDate,
    val time: LocalTime? = null,
    val note: String,
    val suggestedTags: List<String> = emptyList(),
    val categorySuggestion: CategorySuggestion? = null,
)

sealed interface AiParseResult {
    data class Success(val drafts: List<AiParsedRecordDraft>) : AiParseResult
    data class Failure(val userMessage: String) : AiParseResult
}

/**
 * Prompt builder and resilient JSON parser for AI text & screenshot bookkeeping.
 *
 * Guarantees:
 * - Pure `BigDecimal` -> `Long` cents conversion (never Double/Float; rejects >2 decimal places & DoS exponents).
 * - Matches active categories first; detects restorable archived matches; supports opt-in `suggestedNewCategory`.
 * - Handles `<think>...</think>` blocks, Markdown code fences, single objects, arrays, and `{ "items": [...] }`.
 */
class AiRecordParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun buildTextMessages(
        userText: String,
        activeExpenseCategories: List<Category>,
        activeIncomeCategories: List<Category>,
        today: LocalDate,
        existingTags: List<Tag> = emptyList(),
        customRules: List<AiCustomRule> = emptyList(),
    ): List<AiChatMessage> {
        val systemPrompt = buildSystemPrompt(
            activeExpenseCategories = activeExpenseCategories,
            activeIncomeCategories = activeIncomeCategories,
            existingTags = existingTags,
            today = today,
            isImageMode = false,
            customRules = customRules,
        )
        return listOf(
            AiChatMessage(role = "system", content = systemPrompt),
            AiChatMessage(role = "user", content = userText.trim()),
        )
    }

    fun buildImageMessages(
        imageDataUri: String,
        optionalHint: String,
        activeExpenseCategories: List<Category>,
        activeIncomeCategories: List<Category>,
        today: LocalDate,
        existingTags: List<Tag> = emptyList(),
        customRules: List<AiCustomRule> = emptyList(),
    ): List<AiChatMessage> {
        val systemPrompt = buildSystemPrompt(
            activeExpenseCategories = activeExpenseCategories,
            activeIncomeCategories = activeIncomeCategories,
            existingTags = existingTags,
            today = today,
            isImageMode = true,
            customRules = customRules,
        )
        val userPrompt = buildString {
            append("请识别这张消费/收支截图中的记账条目，并严格按 JSON 格式返回。")
            if (optionalHint.isNotBlank()) {
                append("\n用户补充说明：")
                append(optionalHint.trim())
            }
        }
        return listOf(
            AiChatMessage(role = "system", content = systemPrompt),
            AiChatMessage(
                role = "user",
                parts = listOf(
                    AiContentPart.Text(userPrompt),
                    AiContentPart.ImageUrl(imageDataUri),
                ),
            ),
        )
    }

    fun parse(
        rawResponseText: String,
        allExpenseCategories: List<Category>,
        allIncomeCategories: List<Category>,
        today: LocalDate,
    ): AiParseResult {
        val cleaned = stripReasoningAndFences(rawResponseText)
        val jsonPayload = extractOutermostJson(cleaned)
            ?: return AiParseResult.Failure("未能从 AI 回复中识别出有效的账单 JSON，请重试或换一种表述")

        val root = try {
            json.parseToJsonElement(jsonPayload)
        } catch (_: Exception) {
            return AiParseResult.Failure("AI 返回的账单数据格式有误，请重新解析")
        }

        val itemObjects = extractItemObjects(root)
        if (itemObjects.isEmpty()) {
            return AiParseResult.Failure("未识别到可入账的收支条目，请补充金额或换一张清晰截图")
        }

        val activeExpenses = allExpenseCategories.filter { !it.isArchived }
        val activeIncomes = allIncomeCategories.filter { !it.isArchived }
        val archivedExpenses = allExpenseCategories.filter { it.isArchived }
        val archivedIncomes = allIncomeCategories.filter { it.isArchived }

        val parsedDrafts = mutableListOf<AiParsedRecordDraft>()
        itemObjects.forEachIndexed { idx, obj ->
            val draft = parseSingleItem(
                index = idx,
                obj = obj,
                activeExpenses = activeExpenses,
                activeIncomes = activeIncomes,
                archivedExpenses = archivedExpenses,
                archivedIncomes = archivedIncomes,
                today = today,
            )
            if (draft != null) {
                parsedDrafts.add(draft)
            }
        }

        if (parsedDrafts.isEmpty()) {
            return AiParseResult.Failure("识别到的条目缺少有效金额或可用分类，请检查输入后重试")
        }

        return AiParseResult.Success(parsedDrafts)
    }

    private fun parseSingleItem(
        index: Int,
        obj: JsonObject,
        activeExpenses: List<Category>,
        activeIncomes: List<Category>,
        archivedExpenses: List<Category>,
        archivedIncomes: List<Category>,
        today: LocalDate,
    ): AiParsedRecordDraft? {
        val rawAmount = readPrimitiveText(obj["amount"])
            ?: readPrimitiveText(obj["amountYuan"])
            ?: return null
        val amountCents = parseAmountCentsStrict(rawAmount) ?: return null

        val type = parseType(readPrimitiveText(obj["type"]))
        val activePool = if (type == TransactionType.INCOME) activeIncomes else activeExpenses
        val archivedPool = if (type == TransactionType.INCOME) archivedIncomes else archivedExpenses
        if (activePool.isEmpty()) return null

        val rawCategory = readPrimitiveText(obj["categoryName"])
            ?: readPrimitiveText(obj["category"])
            ?: ""
        val rawSuggestedNew = readPrimitiveText(obj["suggestedNewCategory"])
            ?: readPrimitiveText(obj["newCategory"])
            ?: ""

        val (resolvedCategory, suggestion) = resolveCategoryAndSuggestion(
            rawCategoryName = rawCategory,
            rawSuggestedNewName = rawSuggestedNew,
            activePool = activePool,
            archivedPool = archivedPool,
        )

        val parsedDate = parseDate(readPrimitiveText(obj["date"]), today)
        val parsedTime = parseTime(readPrimitiveText(obj["time"]))
        val note = (readPrimitiveText(obj["note"]) ?: readPrimitiveText(obj["merchant"]) ?: "")
            .trim()
            .take(MAX_NOTE_LENGTH)

        val tags = parseTags(obj["tags"])

        return AiParsedRecordDraft(
            draftKey = "draft_${index}_${amountCents}_${resolvedCategory.id}",
            type = type,
            amountCents = amountCents,
            categoryId = resolvedCategory.id,
            matchedCategoryName = resolvedCategory.name,
            date = parsedDate,
            time = parsedTime,
            note = note,
            suggestedTags = tags,
            categorySuggestion = suggestion,
        )
    }

    private fun resolveCategoryAndSuggestion(
        rawCategoryName: String,
        rawSuggestedNewName: String,
        activePool: List<Category>,
        archivedPool: List<Category>,
    ): Pair<Category, CategorySuggestion?> {
        val cleanCategory = rawCategoryName.trim()
        val cleanSuggestion = sanitizeSuggestedCategoryName(rawSuggestedNewName)
        val fallbackCategory = findFallbackCategory(activePool)

        val matchedActive = findMatchingCategory(cleanCategory, activePool)
        if (matchedActive != null) {
            // Matched an existing active category; only keep an explicit suggestion if it differs
            // from active categories (e.g., AI fell back to "其他" and proposed "运动").
            val extraSuggestion = cleanSuggestion?.let { candidate ->
                val activeDup = findMatchingCategory(candidate, activePool)
                if (activeDup != null) {
                    null
                } else {
                    val archivedMatch = findMatchingCategory(candidate, archivedPool)
                    if (archivedMatch != null) {
                        CategorySuggestion.RestoreArchived(archivedMatch)
                    } else {
                        CategorySuggestion.CreateNew(candidate)
                    }
                }
            }
            return matchedActive to extraSuggestion
        }

        // Raw category name didn't match active categories; check archived match first
        val archivedDirect = findMatchingCategory(cleanCategory, archivedPool)
        if (archivedDirect != null) {
            return fallbackCategory to CategorySuggestion.RestoreArchived(archivedDirect)
        }

        // Next check explicit suggestedNewCategory, or treat cleanCategory itself as a candidate
        val candidateName = cleanSuggestion ?: sanitizeSuggestedCategoryName(cleanCategory)
        if (candidateName != null) {
            val activeBySuggestion = findMatchingCategory(candidateName, activePool)
            if (activeBySuggestion != null) {
                return activeBySuggestion to null
            }
            val archivedBySuggestion = findMatchingCategory(candidateName, archivedPool)
            if (archivedBySuggestion != null) {
                return fallbackCategory to CategorySuggestion.RestoreArchived(archivedBySuggestion)
            }
            return fallbackCategory to CategorySuggestion.CreateNew(candidateName)
        }

        return fallbackCategory to null
    }

    private fun findMatchingCategory(name: String, pool: List<Category>): Category? {
        if (name.isBlank()) return null
        val normalized = name.trim().replace(" ", "")
        return pool.firstOrNull { it.name.trim().equals(name.trim(), ignoreCase = true) }
            ?: pool.firstOrNull { it.name.trim().replace(" ", "").equals(normalized, ignoreCase = true) }
    }

    private fun findFallbackCategory(activePool: List<Category>): Category =
        activePool.firstOrNull { it.name.trim().contains("其他") }
            ?: activePool.first()

    private fun sanitizeSuggestedCategoryName(raw: String): String? {
        val cleaned = raw.trim()
            .removePrefix("#")
            .replace(Regex("[\\r\\n\\t]"), "")
            .trim()
        if (cleaned.isEmpty() || cleaned.length > MAX_SUGGESTED_CATEGORY_LENGTH) return null
        if (cleaned.equals("null", ignoreCase = true) || cleaned.equals("none", ignoreCase = true)) return null
        return cleaned
    }

    private fun buildSystemPrompt(
        activeExpenseCategories: List<Category>,
        activeIncomeCategories: List<Category>,
        existingTags: List<Tag>,
        today: LocalDate,
        isImageMode: Boolean,
        customRules: List<AiCustomRule> = emptyList(),
    ): String {
        val expenseNames = activeExpenseCategories.joinToString("、") { it.name }.ifBlank { "餐饮、交通、购物、其他" }
        val incomeNames = activeIncomeCategories.joinToString("、") { it.name }.ifBlank { "工资、奖金、理财、其他" }
        val existingTagLine = if (existingTags.isNotEmpty()) {
            val tagNames = existingTags.take(MAX_PROMPT_TAGS).joinToString("、") { it.name }
            "\n用户当前已有标签：[$tagNames]"
        } else {
            ""
        }
        val customRulesFormatted = AiCustomRulePromptFormatter.formatForRecordParser(customRules)
        val customRulesBlock = if (customRulesFormatted.isNotEmpty()) {
            "\n\n$customRulesFormatted"
        } else {
            ""
        }
        val customRuleInstruction = if (customRulesFormatted.isNotEmpty()) {
            "\n5. 若存在「用户持久化记账规则」，在备注（note）、分类（categoryName）、标签（tags）等方面优先遵循这些用户习惯。"
        } else {
            ""
        }
        val modeInstruction = if (isImageMode) {
            "从用户提供的消费/账单/收款截图中提取 1 笔或多笔真实收支记录，忽略广告、账户总余额与无关界面文字。"
        } else {
            "从用户的自然语言记账描述中提取 1 笔或多笔收支记录。"
        }
        return """
你是一个精准的中文记账解析助手。$modeInstruction
当前本地日期：$today（币种统一为人民币元）。
用户当前启用支出分类：[$expenseNames]
用户当前启用收入分类：[$incomeNames]$existingTagLine$customRulesBlock

请严格只返回一个 JSON 对象，不要输出任何额外解释文字或 Markdown 围栏，结构如下：
{
  "items": [
    {
      "type": "EXPENSE 或 INCOME",
      "amount": "正数金额字符串，最多两位小数，如 \"32.50\"",
      "categoryName": "优先从上述用户启用分类中精确选择一个最贴近的分类名",
      "suggestedNewCategory": "可选：仅当上述启用分类明显都无法合适涵盖时填写简短新分类名（2-6字），否则留空或省略",
      "date": "YYYY-MM-DD，未提及则填 $today",
      "time": "可选 HH:mm，未提及则省略",
      "note": "简短消费/收入摘要备注（如商户名或商品名）",
      "tags": ["可选简短标签：优先复用用户已有标签，无必要则空数组"]
    }
  ]
}

规则：
1. 若输入包含多笔收支，全部放入 items 数组；无有效收支时返回 {"items":[]}。
2. 金额必须为不含货币符号的正数字符串（如 "48.00"），绝不编造金额。
3. 分类必须优先匹配上述启用分类；仅在明显缺失该大类时，categoryName 填最接近的现有分类（如「其他」），并在 suggestedNewCategory 给出建议。
4. 标签优先复用用户已有标签，尽量克制（最多 1-2 个），避免无意义地新造标签；不需要时返回空数组 []。$customRuleInstruction
        """.trimIndent()
    }

    private fun extractItemObjects(root: JsonElement): List<JsonObject> = when (root) {
        is JsonArray -> root.mapNotNull { it as? JsonObject }
        is JsonObject -> {
            val arrayField = root["items"] ?: root["records"] ?: root["transactions"]
            when (arrayField) {
                is JsonArray -> arrayField.mapNotNull { it as? JsonObject }
                else -> listOf(root)
            }
        }
        else -> emptyList()
    }

    private fun readPrimitiveText(element: JsonElement?): String? =
        (element as? JsonPrimitive)?.contentOrNull

    private fun parseType(raw: String?): TransactionType {
        val norm = raw?.trim()?.uppercase().orEmpty()
        return when {
            norm == "INCOME" || norm == "IN" || norm.contains("收入") -> TransactionType.INCOME
            else -> TransactionType.EXPENSE
        }
    }

    private fun parseDate(raw: String?, today: LocalDate): LocalDate {
        if (raw.isNullOrBlank()) return today
        val normalized = raw.trim().replace('/', '-').take(10)
        return try {
            LocalDate.parse(normalized, DateTimeFormatter.ISO_LOCAL_DATE)
        } catch (_: Exception) {
            today
        }
    }

    private fun parseTime(raw: String?): LocalTime? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        val match = TIME_REGEX.find(trimmed) ?: return null
        val hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return LocalTime.of(hour, minute)
    }

    private fun parseTags(element: JsonElement?): List<String> {
        val arr = element as? JsonArray ?: return emptyList()
        return arr.mapNotNull { item ->
            (item as? JsonPrimitive)?.contentOrNull
                ?.trim()
                ?.removePrefix("#")
                ?.trim()
                ?.takeIf { it.isNotEmpty() && it.length <= MAX_TAG_LENGTH }
        }.distinct().take(MAX_TAGS_PER_DRAFT)
    }

    companion object {
        private const val MAX_NOTE_LENGTH = 120
        private const val MAX_SUGGESTED_CATEGORY_LENGTH = 12
        private const val MAX_TAG_LENGTH = 16
        private const val MAX_TAGS_PER_DRAFT = 5
        private const val MAX_PROMPT_TAGS = 50

        private val MAX_AMOUNT_YUAN: BigDecimal =
            BigDecimal.valueOf(AmountExpressionEvaluator.MAX_AMOUNT_CENTS, 2)
        private val THINK_BLOCK_REGEX = Regex("<think>.*?</think>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val FENCE_START_REGEX = Regex("^```[a-zA-Z0-9_-]*\\s*")
        private val FENCE_END_REGEX = Regex("\\s*```$")
        private val TIME_REGEX = Regex("(\\d{1,2}):(\\d{2})")
        private val SAFE_DECIMAL_REGEX = Regex("^\\d+(\\.\\d+)?$")

        internal fun stripReasoningAndFences(raw: String): String {
            val withoutThink = THINK_BLOCK_REGEX.replace(raw, "").trim()
            return withoutThink
                .replace(FENCE_START_REGEX, "")
                .replace(FENCE_END_REGEX, "")
                .trim()
        }

        /**
         * Strict pure-BigDecimal parser for AI amount strings/numbers.
         * Guards against scientific-notation DoS (e.g. `1e1000000`) by only accepting plain decimal
         * digits and verifying bounds before converting to `Long` cents.
         */
        fun parseAmountCentsStrict(raw: String): Long? {
            val cleaned = raw.trim()
                .removePrefix("¥")
                .removePrefix("￥")
                .removePrefix("CNY")
                .removePrefix("RMB")
                .removePrefix("+")
                .replace(",", "")
                .replace(" ", "")
                .trim()
                .removeSuffix("元")
                .trim()
            if (cleaned.isEmpty() || cleaned.length > 24) return null
            if (!SAFE_DECIMAL_REGEX.matches(cleaned)) return null

            val decimal = try {
                BigDecimal(cleaned)
            } catch (_: NumberFormatException) {
                return null
            }
            if (decimal <= BigDecimal.ZERO || decimal > MAX_AMOUNT_YUAN) return null

            val normalized = decimal.stripTrailingZeros()
            if (normalized.scale() > 2) return null

            return try {
                val cents = decimal.movePointRight(2).longValueExact()
                cents.takeIf { it in 1L..AmountExpressionEvaluator.MAX_AMOUNT_CENTS }
            } catch (_: ArithmeticException) {
                null
            }
        }

        internal fun extractOutermostJson(text: String): String? {
            val startObj = text.indexOf('{')
            val startArr = text.indexOf('[')
            val startIdx = when {
                startObj < 0 && startArr < 0 -> return null
                startObj < 0 -> startArr
                startArr < 0 -> startObj
                else -> minOf(startObj, startArr)
            }
            val openChar = text[startIdx]
            val closeChar = if (openChar == '{') '}' else ']'
            var depth = 0
            var inString = false
            var escaped = false
            for (i in startIdx until text.length) {
                val ch = text[i]
                if (inString) {
                    when {
                        escaped -> escaped = false
                        ch == '\\' -> escaped = true
                        ch == '"' -> inString = false
                    }
                } else {
                    when (ch) {
                        '"' -> inString = true
                        openChar -> depth++
                        closeChar -> {
                            depth--
                            if (depth == 0) {
                                return text.substring(startIdx, i + 1)
                            }
                        }
                    }
                }
            }
            return null
        }
    }
}
