package com.finspark.app.quickentry

import com.finspark.app.domain.calculator.AmountExpressionEvaluator
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.TransactionType
import java.math.BigDecimal
import java.math.RoundingMode

data class QuickTextCandidate(
    val amountCents: Long,
    val type: TransactionType,
    val suggestedCategoryId: Long?,
    val note: String,
)

/**
 * Pure JVM, zero-float offline shorthand parser for notification-shade `RemoteInput`.
 *
 * Safety guards for zero-confirm commits:
 * - Rejects blank inputs, past/explicit date expressions (`昨天`, `前天`, `上周`, `12月24日`, `2026-12-24`).
 * - Rejects multi-amount inputs (`午饭32，打车18`) so they delegate to AI fallback.
 * - Masks known numeric brand tokens (`12306`, `7-11`, `711`, `85度C`) before scanning amounts.
 */
class QuickTextRecordParser {

    fun parse(
        rawText: String,
        activeExpenseCategories: List<Category>,
        activeIncomeCategories: List<Category>,
    ): QuickTextCandidate? {
        val cleaned = rawText.trim().replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty() || cleaned.length > MAX_INPUT_LENGTH) return null

        // Delegate relative/explicit date sentences to AI fallback so we never silently book as today
        if (DATE_EXPRESSION_REGEX.containsMatchIn(cleaned)) return null

        // Mask known brand numbers with same-length placeholders so indices align with original text
        var masked = cleaned
        for (brandRegex in BRAND_NUMBER_REGEXES) {
            masked = brandRegex.replace(masked) { match -> "_".repeat(match.value.length) }
        }

        val amountMatches = AMOUNT_REGEX.findAll(masked).toList()
        if (amountMatches.size != 1) return null

        val match = amountMatches.single()
        val hasExplicitPlus = match.groupValues[1] == "+"
        val numberStr = match.groupValues[2]
        val amountCents = parseYuanToCentsStrict(numberStr) ?: return null

        val type = when {
            hasExplicitPlus -> TransactionType.INCOME
            INCOME_KEYWORD_REGEX.containsMatchIn(cleaned) -> TransactionType.INCOME
            else -> TransactionType.EXPENSE
        }

        // Remove the matched amount (and optional trailing currency unit) from the original text for note
        val before = cleaned.substring(0, match.range.first)
        val after = cleaned.substring(match.range.last + 1)
            .replaceFirst(LEADING_UNIT_REGEX, "")
        val rawNote = "$before $after"
            .replace(Regex("^[¥￥+\\-\\s,，·]+|[¥￥+\\-\\s,，·]+$"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(MAX_NOTE_LENGTH)

        val categoryPool = if (type == TransactionType.EXPENSE) {
            activeExpenseCategories
        } else {
            activeIncomeCategories
        }
        val matchedCategory = matchCategory(
            text = cleaned,
            type = type,
            categories = categoryPool,
        )
        val finalNote = rawNote.ifBlank { matchedCategory?.name ?: if (type == TransactionType.INCOME) "收入" else "支出" }

        return QuickTextCandidate(
            amountCents = amountCents,
            type = type,
            suggestedCategoryId = matchedCategory?.id,
            note = finalNote,
        )
    }

    private fun matchCategory(
        text: String,
        type: TransactionType,
        categories: List<Category>,
    ): Category? {
        if (categories.isEmpty()) return null
        val lower = text.lowercase()

        // 1. Direct match against active user category names (excluding generic "其他" until fallback)
        categories.firstOrNull { it.name != "其他" && lower.contains(it.name.lowercase()) }
            ?.let { return it }

        // 2. Built-in keyword mapping
        val keywordMap = if (type == TransactionType.EXPENSE) EXPENSE_KEYWORDS else INCOME_KEYWORDS
        for ((targetCategoryName, keywords) in keywordMap) {
            if (keywords.any { lower.contains(it) }) {
                categories.firstOrNull { it.name == targetCategoryName }?.let { return it }
            }
        }

        // 3. Fallback to "其他" or first active category
        return categories.firstOrNull { it.name == "其他" } ?: categories.firstOrNull()
    }

    private fun parseYuanToCentsStrict(rawNumber: String): Long? {
        return try {
            val bd = BigDecimal(rawNumber)
            if (bd <= BigDecimal.ZERO) return null
            val scaled = bd.multiply(BigDecimal(100)).setScale(0, RoundingMode.HALF_UP)
            val cents = scaled.longValueExact()
            cents.takeIf { it in 1L..AmountExpressionEvaluator.MAX_AMOUNT_CENTS }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val MAX_INPUT_LENGTH: Int = 120
        private const val MAX_NOTE_LENGTH: Int = 60

        private val BRAND_NUMBER_REGEXES = listOf(
            Regex("12306"),
            Regex("7-11", RegexOption.IGNORE_CASE),
            Regex("(?<!\\d)711(?!\\d)"),
            Regex("85度[Cc]"),
            Regex("(?<!\\d)85°[Cc]"),
            Regex("24小时|24h", RegexOption.IGNORE_CASE),
        )

        private val DATE_EXPRESSION_REGEX = Regex(
            "昨天|前天|大前天|上周|上星期|星期[一二三四五六日天]|周[一二三四五六日天]|上个月|上月|去年|\\d{1,2}月\\d{1,2}[日号]|\\d{4}[-/]\\d{1,2}[-/]\\d{1,2}",
        )

        private val INCOME_KEYWORD_REGEX = Regex(
            "工资|薪资|发薪|奖金|年终奖|红包|退款|退货|报销|兼职|副业|理财收益|利息|分红|收入|转入",
        )

        // Captures optional explicit '+' sign and numeric amount (up to 2 decimal places)
        private val AMOUNT_REGEX = Regex("([+]?)[¥￥]?(\\d+(?:\\.\\d{1,2})?)")

        private val LEADING_UNIT_REGEX = Regex("^\\s*(?:元|块|块钱|CNY|RMB)", RegexOption.IGNORE_CASE)

        private val EXPENSE_KEYWORDS: List<Pair<String, List<String>>> = listOf(
            "餐饮" to listOf(
                "饭", "餐", "早餐", "早饭", "午饭", "午餐", "晚饭", "晚餐", "夜宵",
                "外卖", "美团", "饿了么", "麦当劳", "肯德基", "kfc", "汉堡", "面",
                "咖啡", "瑞幸", "星巴克", "奶茶", "霸王茶姬", "喜茶", "蜜雪", "烧烤", "火锅", "7-11", "711", "全家", "罗森",
            ),
            "交通" to listOf(
                "打车", "滴滴", "高德打车", "出租", "地铁", "公交", "高铁", "动车",
                "火车", "12306", "机票", "加油", "油费", "停车", "过路费", "骑行", "单车",
            ),
            "购物" to listOf(
                "淘宝", "天猫", "京东", "拼多多", "抖音", "衣服", "鞋", "数码", "耳机", "网购",
            ),
            "日用" to listOf(
                "超市", "日用", "洗发", "纸巾", "水电", "房租", "物业", "话费", "流量", "水果", "买菜",
            ),
            "娱乐" to listOf(
                "电影", "游戏", "steam", "ktv", "演唱会", "门票", "会员", "爱奇艺", "腾讯视频", "网易云", "b站",
            ),
            "医疗" to listOf(
                "医院", "挂号", "看病", "药店", "买药", "体检", "牙科",
            ),
            "学习" to listOf(
                "书", "课程", "学费", "考试", "培训", "文具",
            ),
        )

        private val INCOME_KEYWORDS: List<Pair<String, List<String>>> = listOf(
            "工资" to listOf("工资", "薪资", "发薪"),
            "奖金" to listOf("奖金", "年终奖", "绩效"),
            "红包" to listOf("红包"),
            "报销" to listOf("报销"),
            "理财" to listOf("理财", "利息", "分红", "基金", "收益"),
            "兼职" to listOf("兼职", "副业", "外快"),
            "退款" to listOf("退款", "退货"),
        )
    }
}
