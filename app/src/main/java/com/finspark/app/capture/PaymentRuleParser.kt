package com.finspark.app.capture

import com.finspark.app.ai.parser.AiRecordParser
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.TransactionType

data class ParsedPaymentCandidate(
    val amountCents: Long,
    val type: TransactionType,
    val suggestedCategoryId: Long?,
    val note: String,
    val parseEngine: String,
)

/**
 * Pure local regex parser for WeChat / Alipay / UnionPay / Bank & SMS payment notifications.
 * Zero logging of notification text. Pure `BigDecimal` -> `Long` cents conversion.
 */
class PaymentRuleParser {

    fun parse(
        sourceGroup: PaymentSourceGroup,
        title: String,
        content: String,
        activeExpenseCategories: List<Category>,
        activeIncomeCategories: List<Category>,
    ): ParsedPaymentCandidate? {
        val normTitle = title.trim()
        val normContent = content.trim()
        val combined = listOf(normTitle, normContent).filter { it.isNotBlank() }.joinToString(" ")
        if (combined.isBlank()) return null

        if (isNoiseNotification(combined)) return null
        if (!hasTransactionSignal(sourceGroup, combined)) return null

        val type = resolveTransactionType(combined) ?: return null
        val amountCents = extractTransactionAmountCents(normContent)
            ?: extractTransactionAmountCents(normTitle)
            ?: return null

        val note = extractMerchantOrNote(sourceGroup, normTitle, normContent, type)
        val categories = if (type == TransactionType.EXPENSE) {
            activeExpenseCategories
        } else {
            activeIncomeCategories
        }
        val suggestedCategoryId = matchCategoryId(
            text = "$note $combined",
            type = type,
            activeCategories = categories,
        )

        return ParsedPaymentCandidate(
            amountCents = amountCents,
            type = type,
            suggestedCategoryId = suggestedCategoryId,
            note = note.take(MAX_NOTE_LENGTH),
            parseEngine = ENGINE_LOCAL_RULE,
        )
    }

    /**
     * Strict pre-AI gate preventing OTPs, promos, repayment reminders, or chat spam
     * from ever leaving the device to an LLM endpoint.
     */
    fun shouldAttemptAiFallback(title: String, content: String): Boolean {
        val combined = listOf(title.trim(), content.trim()).filter { it.isNotBlank() }.joinToString(" ")
        if (combined.isBlank()) return false
        if (isNoiseNotification(combined)) return false
        val hasAmountHint = CURRENCY_HINT_REGEX.containsMatchIn(combined)
        val hasPaymentHint = ANY_PAYMENT_VERB_REGEX.containsMatchIn(combined)
        return hasAmountHint && hasPaymentHint
    }

    private fun isNoiseNotification(text: String): Boolean {
        if (NOISE_KEYWORDS.any { keyword -> text.contains(keyword, ignoreCase = true) }) {
            return true
        }
        if (PROMO_DISCOUNT_REGEX.containsMatchIn(text) && !COMPLETED_PAYMENT_REGEX.containsMatchIn(text)) {
            return true
        }
        return false
    }

    private fun hasTransactionSignal(sourceGroup: PaymentSourceGroup, text: String): Boolean {
        val hasVerb = ANY_PAYMENT_VERB_REGEX.containsMatchIn(text)
        val hasCurrency = CURRENCY_HINT_REGEX.containsMatchIn(text)
        // Require BOTH completed-payment verb and explicit currency hint for e-commerce / custom apps
        // to avoid false positives from unpaid orders, promos, or price drops.
        return when (sourceGroup) {
            PaymentSourceGroup.WECHAT ->
                hasVerb || text.contains("微信支付") || text.contains("二维码收款") || text.contains("转账")
            PaymentSourceGroup.ALIPAY ->
                hasVerb || (text.contains("支付宝") && hasCurrency)
            PaymentSourceGroup.UNIONPAY ->
                hasVerb || (text.contains("云闪付") && hasCurrency)
            PaymentSourceGroup.BANK_AND_SMS -> hasVerb
            PaymentSourceGroup.ECOMMERCE_AND_LIFE,
            PaymentSourceGroup.CUSTOM,
            -> ECOMMERCE_COMPLETED_VERB_REGEX.containsMatchIn(text) && hasCurrency
        }
    }

    /**
     * Prioritizes refund/income verbs BEFORE expense verbs so phrases like "消费退款" or "退款到账"
     * are accurately classified as INCOME.
     */
    private fun resolveTransactionType(text: String): TransactionType? = when {
        INCOME_VERB_REGEX.containsMatchIn(text) -> TransactionType.INCOME
        EXPENSE_VERB_REGEX.containsMatchIn(text) -> TransactionType.EXPENSE
        else -> null
    }

    private fun extractTransactionAmountCents(text: String): Long? {
        val verbMatched = VERB_AMOUNT_REGEX.findAll(text)
            .mapNotNull { match ->
                val rawNumber = match.groupValues[1]
                val numberStartInMatch = match.value.indexOf(rawNumber)
                val betweenVerbAndNumber = if (numberStartInMatch > 0) {
                    match.value.substring(0, numberStartInMatch)
                } else {
                    ""
                }
                if (EXCLUDED_AMOUNT_PREFIX_REGEX.containsMatchIn(betweenVerbAndNumber)) return@mapNotNull null
                val prefixStart = (match.range.first - 10).coerceAtLeast(0)
                val prefix = text.substring(prefixStart, match.range.first)
                if (EXCLUDED_VERB_SUBJECT_REGEX.containsMatchIn(prefix)) return@mapNotNull null
                parseNumericCents(rawNumber)
            }
            .firstOrNull()
        if (verbMatched != null) return verbMatched

        // Fallback: explicit currency symbol amount not preceded by balance/limit/card keywords
        return CURRENCY_AMOUNT_REGEX.findAll(text)
            .mapNotNull { match ->
                val rawNumber = match.groupValues[1]
                val matchStart = match.range.first
                val prefix = text.substring((matchStart - 8).coerceAtLeast(0), matchStart)
                if (EXCLUDED_AMOUNT_PREFIX_REGEX.containsMatchIn(prefix)) return@mapNotNull null
                parseNumericCents(rawNumber)
            }
            .firstOrNull()
    }

    private fun parseNumericCents(rawNumber: String): Long? {
        val cleaned = rawNumber
            .replace("人民币", "")
            .replace("元", "")
            .replace("RMB", "", ignoreCase = true)
            .replace("CNY", "", ignoreCase = true)
            .replace("¥", "")
            .replace("￥", "")
            .replace(",", "")
            .trim()
        return AiRecordParser.parseAmountCentsStrict(cleaned)
    }

    private fun extractMerchantOrNote(
        sourceGroup: PaymentSourceGroup,
        title: String,
        content: String,
        type: TransactionType,
    ): String {
        MERCHANT_PATTERNS.forEach { regex ->
            val match = regex.find(content)
            val candidate = match?.groupValues?.getOrNull(1)
                ?.trim()
                ?.trim(':', '：', '，', ',', '。', ' ', '"', '\'')
                ?.takeIf { it.length in 2..36 && !NOISE_MERCHANT_REGEX.matches(it) }
            if (candidate != null) return candidate
        }

        if (sourceGroup == PaymentSourceGroup.BANK_AND_SMS && title.isNotBlank()) {
            val bankPrefix = if (type == TransactionType.INCOME) "银行入账" else "银行消费"
            return if (title.contains("银行")) "$title · $bankPrefix" else bankPrefix
        }

        if ((sourceGroup == PaymentSourceGroup.ECOMMERCE_AND_LIFE || sourceGroup == PaymentSourceGroup.CUSTOM) &&
            title.isNotBlank() &&
            !NOISE_MERCHANT_REGEX.matches(title)
        ) {
            val suffix = if (type == TransactionType.INCOME) "退款/入账" else "支出"
            return "${title.take(18)} · $suffix"
        }

        return when (type) {
            TransactionType.INCOME -> "${sourceGroup.displayName}收款"
            TransactionType.EXPENSE -> "${sourceGroup.displayName}支出"
        }
    }

    companion object {
        const val ENGINE_LOCAL_RULE: String = "LOCAL_RULE"
        private const val MAX_NOTE_LENGTH: Int = 80

        private val NOISE_KEYWORDS: List<String> = listOf(
            "验证码",
            "动态码",
            "校验码",
            "动态口令",
            "OTP",
            "还款提醒",
            "最后还款日",
            "本期应还",
            "账单已出",
            "最低还款",
            "额度调整",
            "提升额度",
            "临时额度",
            "固定额度",
            "领券",
            "优惠券",
            "立减活动",
            "抽奖",
            "广告",
            "退订回T",
            "退订回复",
            "满减活动",
            "立减金",
            "秒杀",
            "限时抢购",
            "开抢",
            "待付款",
            "待支付",
            "未付款",
            "去付款",
            "去支付",
            "立即购买",
            "降价",
            "申请退款",
            "已送达",
            "已发货",
            "已签收",
            "骑手",
            "配送中",
            "物流",
            "快递已",
            "直播间",
            "点赞",
            "评论了",
            "关注了",
        )

        private val PROMO_DISCOUNT_REGEX = Regex("满\\s*\\d+(?:\\.\\d+)?\\s*减\\s*\\d+")
        private val COMPLETED_PAYMENT_REGEX = Regex(
            "(支付成功|已付款|交易成功|已扣款|已向|扣款成功|已支付|已实付|付款成功|退款成功|退款已到账|已退款|已入账|已收款|收款成功)",
        )
        private val ECOMMERCE_COMPLETED_VERB_REGEX = Regex(
            "(支付成功|已付款|交易成功|已扣款|已向|扣款成功|已支付|已实付|付款成功|实付|消费|支出|付款|扣款|代扣|转出|扣费|缴费|退款成功|退款已到账|退款到账|已退款|已退回|已退还|已入账|已收款|收款成功)",
        )

        private val INCOME_VERB_REGEX = Regex(
            "(退款|退回|退还|冲正|入账|收款成功|已收款|收到转账|收款|收入|转入|到账|代发工资|薪资|报销)",
        )
        private val EXPENSE_VERB_REGEX = Regex(
            "(消费|支出|付款|支付|扣款|代扣|转出|汇款|购买|扣费|已付|实付|缴费)",
        )
        private val ANY_PAYMENT_VERB_REGEX = Regex(
            "(消费|支出|付款|支付|扣款|代扣|转出|汇款|购买|扣费|已付|实付|缴费|退款|退回|退还|入账|收款|收入|转入|到账)",
        )

        private val CURRENCY_HINT_REGEX = Regex(
            "(?:¥|￥|RMB|CNY|人民币)\\s*[0-9,]+(?:\\.[0-9]{1,2})?|[0-9,]+(?:\\.[0-9]{1,2})?\\s*元",
            RegexOption.IGNORE_CASE,
        )

        // Bind amount capture tightly to transaction verbs on the same line, rejecting date/time/count digits
        private val VERB_AMOUNT_REGEX = Regex(
            "(?:消费|支出|付款|支付|扣款|代扣|转出|已付|实付|缴费|退款|退回|退还|入账|收款成功|已收款|收款|收入|转入|到账)(?:了|金额|人民币|RMB|CNY|¥|￥|[ \\t]|:|：|为)*([0-9]+(?:,[0-9]{3})*(?:\\.[0-9]{1,2})?)(?!\\d|\\.\\d|[月日年时分秒:：\\-笔次号])(?:[ \\t]*元)?",
            RegexOption.IGNORE_CASE,
        )

        private val CURRENCY_AMOUNT_REGEX = Regex(
            "(?:¥|￥|RMB|CNY|人民币)[ \\t]*([0-9]+(?:,[0-9]{3})*(?:\\.[0-9]{1,2})?)(?!\\d|\\.\\d)",
            RegexOption.IGNORE_CASE,
        )

        private val EXCLUDED_AMOUNT_PREFIX_REGEX = Regex(
            "(余额|可用余额|可用额度|账单|尾号|卡号|积分|总额度|本期应还|最低还款)[\\s:：人民币RMBCNY¥￥]*$",
            RegexOption.IGNORE_CASE,
        )

        private val EXCLUDED_VERB_SUBJECT_REGEX = Regex(
            "(可用额度|账单|尾号|卡号|积分|总额度|本期应还|最低还款)[\\s:：人民币RMBCNY¥￥]*$",
            RegexOption.IGNORE_CASE,
        )

        private val MERCHANT_PATTERNS: List<Regex> = listOf(
            Regex("已向([^，,。：:支付付款]{2,30}?)(?:付款|支付|转账)"),
            Regex("向([^，,。：:支付付款]{2,30}?)(?:付款|支付|转账)"),
            Regex("在([^，,。：:消费付款支付]{2,30}?)(?:消费|付款|支付)"),
            Regex("商户[:：\\s]*([^，,。；;\\n]{2,30})"),
            Regex("收款方[:：\\s]*([^，,。；;\\n]{2,30})"),
        )

        private val NOISE_MERCHANT_REGEX = Regex("^(您|你|尾号|余额|银行|支付宝|微信).*$")

        private val EXPENSE_CATEGORY_KEYWORDS: List<Pair<String, List<String>>> = listOf(
            "餐饮" to listOf("瑞幸", "星巴克", "咖啡", "奶茶", "霸王茶姬", "喜茶", "美团", "饿了么", "麦当劳", "肯德基", "餐饮", "饭店", "火锅", "烧烤", "拉面", "牛肉面", "外卖", "早餐", "午餐", "晚餐", "食堂", "面包"),
            "交通" to listOf("滴滴", "高德", "打车", "地铁", "公交", "高铁", "12306", "火车", "机票", "加油", "中石化", "中石油", "高速", "ETC", "停车", "单车", "哈啰"),
            "购物" to listOf("京东", "淘宝", "天猫", "拼多多", "抖音电商", "超市", "盒马", "山姆", "沃尔玛", "永辉", "便利店", "7-11", "全家", "罗森", "优衣库", "宜家"),
            "居住" to listOf("房租", "物业", "电费", "水费", "燃气", "宽带", "话费", "联通", "移动", "电信"),
            "娱乐" to listOf("电影", "猫眼", "淘票票", "Steam", "网易云", "QQ音乐", "腾讯视频", "爱奇艺", "B站", "大会员", "游戏", "KTV"),
            "医疗" to listOf("医院", "药房", "药店", "诊所", "挂号", "医保", "体检", "牙科"),
            "日用" to listOf("日用", "纸巾", "洗衣", "理发", "快递", "顺丰", "菜鸟"),
            "社交" to listOf("红包", "礼金", "请客", "聚餐"),
        )

        private val INCOME_CATEGORY_KEYWORDS: List<Pair<String, List<String>>> = listOf(
            "工资" to listOf("工资", "薪资", "发薪", "薪酬"),
            "奖金" to listOf("奖金", "年终奖", "绩效", "补贴"),
            "理财" to listOf("分红", "利息", "收益", "赎回", "理财", "基金"),
        )

        fun matchCategoryId(
            text: String,
            type: TransactionType,
            activeCategories: List<Category>,
        ): Long? {
            if (activeCategories.isEmpty()) return null
            val keywords = if (type == TransactionType.EXPENSE) {
                EXPENSE_CATEGORY_KEYWORDS
            } else {
                INCOME_CATEGORY_KEYWORDS
            }
            for ((catName, words) in keywords) {
                if (words.any { word -> text.contains(word, ignoreCase = true) }) {
                    val matched = activeCategories.firstOrNull { it.name == catName }
                    if (matched != null) return matched.id
                }
            }
            return activeCategories.firstOrNull { it.name == "其他" }?.id
                ?: activeCategories.firstOrNull()?.id
        }
    }
}
