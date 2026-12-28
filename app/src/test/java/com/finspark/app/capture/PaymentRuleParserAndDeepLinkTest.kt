package com.finspark.app.capture

import android.net.Uri
import com.finspark.app.domain.model.Category
import com.finspark.app.domain.model.TransactionType
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PaymentRuleParserAndDeepLinkTest {

    private val zoneId = ZoneId.of("Asia/Shanghai")
    private val fixedNow = Instant.parse("2026-12-23T08:00:00Z")
    private val clock = Clock.fixed(fixedNow, zoneId)
    private val parser = PaymentRuleParser()
    private val deepLinkParser = AutoCaptureDeepLinkParser(clock, zoneId)

    private val expenseCategories = listOf(
        Category(1L, "餐饮", TransactionType.EXPENSE, "food", 0xFF0F766E, 1, false),
        Category(2L, "交通", TransactionType.EXPENSE, "transport", 0xFF0D9488, 2, false),
        Category(3L, "购物", TransactionType.EXPENSE, "shopping", 0xFF0284C7, 3, false),
        Category(9L, "其他", TransactionType.EXPENSE, "other_expense", 0xFF64748B, 9, false),
    )
    private val incomeCategories = listOf(
        Category(10L, "工资", TransactionType.INCOME, "salary", 0xFF059669, 1, false),
        Category(11L, "其他", TransactionType.INCOME, "other_income", 0xFF0F766E, 4, false),
    )

    @Test
    fun `parses WeChat payment voucher accurately`() {
        val result = parser.parse(
            sourceGroup = PaymentSourceGroup.WECHAT,
            title = "微信支付",
            content = "微信支付凭证：已向瑞幸咖啡付款¥28.50",
            activeExpenseCategories = expenseCategories,
            activeIncomeCategories = incomeCategories,
        )
        assertNotNull(result)
        assertEquals(2850L, result!!.amountCents)
        assertEquals(TransactionType.EXPENSE, result.type)
        assertEquals(1L, result.suggestedCategoryId)
        assertEquals("瑞幸咖啡", result.note)
        assertEquals(PaymentRuleParser.ENGINE_LOCAL_RULE, result.parseEngine)
    }

    @Test
    fun `does not capture date time count or more than 2 decimal digits after payment title or verb`() {
        val datePrefixed = parser.parse(
            sourceGroup = PaymentSourceGroup.WECHAT,
            title = "微信支付",
            content = "12月23日 向瑞幸咖啡付款¥28.50",
            activeExpenseCategories = expenseCategories,
            activeIncomeCategories = incomeCategories,
        )
        assertNotNull(datePrefixed)
        assertEquals(2850L, datePrefixed!!.amountCents)

        val timePrefixed = parser.parse(
            sourceGroup = PaymentSourceGroup.WECHAT,
            title = "微信支付",
            content = "12:30 付款¥28.50",
            activeExpenseCategories = expenseCategories,
            activeIncomeCategories = incomeCategories,
        )
        assertNotNull(timePrefixed)
        assertEquals(2850L, timePrefixed!!.amountCents)

        val countPrefixed = parser.parse(
            sourceGroup = PaymentSourceGroup.WECHAT,
            title = "微信支付",
            content = "1笔付款¥28.50",
            activeExpenseCategories = expenseCategories,
            activeIncomeCategories = incomeCategories,
        )
        assertNotNull(countPrefixed)
        assertEquals(2850L, countPrefixed!!.amountCents)

        val threeDecimals = parser.parse(
            sourceGroup = PaymentSourceGroup.BANK_AND_SMS,
            title = "招商银行",
            content = "您尾号8848卡消费12.345元",
            activeExpenseCategories = expenseCategories,
            activeIncomeCategories = incomeCategories,
        )
        assertNull(threeDecimals)
    }

    @Test
    fun `parses bank SMS transaction amount and ignores balance and card tail`() {
        val result = parser.parse(
            sourceGroup = PaymentSourceGroup.BANK_AND_SMS,
            title = "招商银行",
            content = "您尾号8848卡12月23日消费人民币28.50元，余额9820.00元",
            activeExpenseCategories = expenseCategories,
            activeIncomeCategories = incomeCategories,
        )
        assertNotNull(result)
        assertEquals(2850L, result!!.amountCents)
        assertEquals(TransactionType.EXPENSE, result.type)
    }

    @Test
    fun `prioritizes refund as income even when message contains expense verb`() {
        val result = parser.parse(
            sourceGroup = PaymentSourceGroup.BANK_AND_SMS,
            title = "工商银行",
            content = "您尾号1234卡12月23日消费退款入账人民币199.00元，可用余额5200.50元",
            activeExpenseCategories = expenseCategories,
            activeIncomeCategories = incomeCategories,
        )
        assertNotNull(result)
        assertEquals(19900L, result!!.amountCents)
        assertEquals(TransactionType.INCOME, result.type)
    }

    @Test
    fun `parses Alipay payment and UnionPay expense`() {
        val alipay = parser.parse(
            sourceGroup = PaymentSourceGroup.ALIPAY,
            title = "支付宝",
            content = "你已成功付款¥15.80，商户：滴滴出行",
            activeExpenseCategories = expenseCategories,
            activeIncomeCategories = incomeCategories,
        )
        assertNotNull(alipay)
        assertEquals(1580L, alipay!!.amountCents)
        assertEquals(2L, alipay.suggestedCategoryId)
        assertEquals("滴滴出行", alipay.note)

        val unionPay = parser.parse(
            sourceGroup = PaymentSourceGroup.UNIONPAY,
            title = "云闪付",
            content = "您尾号6688卡在山姆超市消费¥326.00",
            activeExpenseCategories = expenseCategories,
            activeIncomeCategories = incomeCategories,
        )
        assertNotNull(unionPay)
        assertEquals(32600L, unionPay!!.amountCents)
        assertEquals(3L, unionPay.suggestedCategoryId)
    }

    @Test
    fun `rejects OTP promos repayment reminders and ordinary chat`() {
        assertNull(
            parser.parse(
                PaymentSourceGroup.BANK_AND_SMS,
                "招商银行",
                "您的验证码为849201，5分钟内有效",
                expenseCategories,
                incomeCategories,
            ),
        )
        assertFalse(parser.shouldAttemptAiFallback("招商银行", "您的验证码为849201，消费时请勿泄露"))

        assertNull(
            parser.parse(
                PaymentSourceGroup.BANK_AND_SMS,
                "建设银行",
                "账单已出：本期应还人民币3200.00元，最后还款日1月10日",
                expenseCategories,
                incomeCategories,
            ),
        )
        assertFalse(parser.shouldAttemptAiFallback("建设银行", "账单已出：本期应还3200.00元"))

        assertNull(
            parser.parse(
                PaymentSourceGroup.WECHAT,
                "张三",
                "中午一起吃饭吗？",
                expenseCategories,
                incomeCategories,
            ),
        )
        assertFalse(parser.shouldAttemptAiFallback("张三", "中午一起吃饭吗？"))
    }

    @Test
    fun `pre-AI gate allows ambiguous payment messages with currency and verb`() {
        assertTrue(
            parser.shouldAttemptAiFallback(
                "银行通知",
                "您的账户已成功扣款人民币68.80元（星巴克）",
            ),
        )
    }

    @Test
    fun `parses e-commerce payment notifications and rejects promos or logistics`() {
        val meituan = parser.parse(
            sourceGroup = PaymentSourceGroup.ECOMMERCE_AND_LIFE,
            title = "美团",
            content = "美团支付成功，已付款¥32.80，商户：老乡鸡",
            activeExpenseCategories = expenseCategories,
            activeIncomeCategories = incomeCategories,
        )
        assertNotNull(meituan)
        assertEquals(3280L, meituan!!.amountCents)
        assertEquals(TransactionType.EXPENSE, meituan.type)
        assertEquals("老乡鸡", meituan.note)

        val jd = parser.parse(
            sourceGroup = PaymentSourceGroup.ECOMMERCE_AND_LIFE,
            title = "京东",
            content = "您已成功付款人民币129.00元",
            activeExpenseCategories = expenseCategories,
            activeIncomeCategories = incomeCategories,
        )
        assertNotNull(jd)
        assertEquals(12900L, jd!!.amountCents)
        assertEquals("京东 · 支出", jd.note)

        // Noise rejections
        assertNull(
            parser.parse(
                PaymentSourceGroup.ECOMMERCE_AND_LIFE,
                "京东",
                "满300减50限时抢购，点击立即付款¥250.00",
                expenseCategories,
                incomeCategories,
            ),
        )
        assertNull(
            parser.parse(
                PaymentSourceGroup.ECOMMERCE_AND_LIFE,
                "淘宝",
                "您有一笔订单待付款¥199.00，请在15分钟内支付",
                expenseCategories,
                incomeCategories,
            ),
        )
        assertNull(
            parser.parse(
                PaymentSourceGroup.ECOMMERCE_AND_LIFE,
                "拼多多",
                "商品降价至¥49.90，点击立即购买",
                expenseCategories,
                incomeCategories,
            ),
        )
        assertNull(
            parser.parse(
                PaymentSourceGroup.ECOMMERCE_AND_LIFE,
                "美团外卖",
                "您的订单已送达，骑手已将餐品放至门口",
                expenseCategories,
                incomeCategories,
            ),
        )
        assertNull(
            parser.parse(
                PaymentSourceGroup.ECOMMERCE_AND_LIFE,
                "抖音",
                "张三点赞了你的评论",
                expenseCategories,
                incomeCategories,
            ),
        )

        // Real receipts mentioning discounts MUST still parse cleanly
        val unionDiscount = parser.parse(
            sourceGroup = PaymentSourceGroup.UNIONPAY,
            title = "云闪付",
            content = "您尾号6688卡消费¥25.00（随机立减3.00元）",
            activeExpenseCategories = expenseCategories,
            activeIncomeCategories = incomeCategories,
        )
        assertNotNull(unionDiscount)
        assertEquals(2500L, unionDiscount!!.amountCents)

        val meituanDiscount = parser.parse(
            sourceGroup = PaymentSourceGroup.ECOMMERCE_AND_LIFE,
            title = "美团",
            content = "美团支付成功，已付款¥22.00（满20减5元）",
            activeExpenseCategories = expenseCategories,
            activeIncomeCategories = incomeCategories,
        )
        assertNotNull(meituanDiscount)
        assertEquals(2200L, meituanDiscount!!.amountCents)
    }

    @Test
    fun `resolves expanded banks ecommerce apps custom packages and debug ec prefix`() {
        assertEquals(
            PaymentSourceGroup.BANK_AND_SMS,
            PaymentSourceRegistry.resolveSourceGroup("cn.com.spdb.mobilebank.per"),
        )
        assertEquals(
            PaymentSourceGroup.BANK_AND_SMS,
            PaymentSourceRegistry.resolveSourceGroup("com.cmbchina.ccd.pluto.cmbActivity"),
        )
        assertEquals(
            PaymentSourceGroup.ECOMMERCE_AND_LIFE,
            PaymentSourceRegistry.resolveSourceGroup("com.jingdong.app.mall"),
        )
        assertEquals(
            PaymentSourceRegistry.PKG_MEITUAN,
            PaymentSourceRegistry.resolveEffectivePackage(
                rawPackage = PaymentSourceRegistry.PKG_SHELL,
                tag = "finspark_test_ec1",
                isDebuggable = true,
            ),
        )

        val custom = mapOf("com.example.localbank" to "地方银行")
        assertEquals(
            PaymentSourceGroup.CUSTOM,
            PaymentSourceRegistry.resolveSourceGroup("com.example.localbank", custom),
        )
        assertEquals(
            "地方银行",
            PaymentSourceRegistry.displayLabelFor("com.example.localbank", custom),
        )
        assertNull(PaymentSourceRegistry.resolveSourceGroup("com.example.localbank", emptyMap()))
    }

    @Test
    fun `debug shell mapping only activates when debuggable and prefix matches`() {
        assertEquals(
            PaymentSourceRegistry.PKG_WECHAT,
            PaymentSourceRegistry.resolveEffectivePackage(
                rawPackage = PaymentSourceRegistry.PKG_SHELL,
                tag = "finspark_test_wx1",
                isDebuggable = true,
            ),
        )
        assertEquals(
            PaymentSourceRegistry.PKG_ANDROID_MMS,
            PaymentSourceRegistry.resolveEffectivePackage(
                rawPackage = PaymentSourceRegistry.PKG_SHELL,
                tag = "finspark_test_bank1",
                isDebuggable = true,
            ),
        )
        assertNull(
            PaymentSourceRegistry.resolveEffectivePackage(
                rawPackage = PaymentSourceRegistry.PKG_SHELL,
                tag = "finspark_test_wx1",
                isDebuggable = false,
            ),
        )
        assertNull(
            PaymentSourceRegistry.resolveEffectivePackage(
                rawPackage = PaymentSourceRegistry.PKG_SHELL,
                tag = "other_tag",
                isDebuggable = true,
            ),
        )
    }

    @Test
    fun `parses DeepLink aliases timestamps and rejects invalid type or amount`() {
        val okUri = Uri.parse(
            "finspark://record?type=EXPENSE&amount=45.50&category=%E9%A4%90%E9%A5%AE&note=AutoAccounting&time=1766476800&tradeNo=T123",
        )
        val okResult = deepLinkParser.parse(okUri)
        assertTrue(okResult is DeepLinkParseResult.Success)
        val ok = (okResult as DeepLinkParseResult.Success).record
        assertEquals(TransactionType.EXPENSE, ok.type)
        assertEquals(4550L, ok.amountCents)
        assertEquals("餐饮", ok.categoryName)
        assertEquals("AutoAccounting", ok.note)
        assertEquals(1766476800_000L, ok.occurredAt)
        assertEquals("T123", ok.explicitExternalId)

        val isoUri = Uri.parse(
            "finspark://record?type=income&money=1200&shopName=%E5%85%AC%E5%8F%B8&shopItem=%E6%8A%A5%E9%94%80&occurredAt=2026-12-20T10:30:00",
        )
        val isoResult = deepLinkParser.parse(isoUri) as DeepLinkParseResult.Success
        assertEquals(TransactionType.INCOME, isoResult.record.type)
        assertEquals(120000L, isoResult.record.amountCents)
        assertEquals("公司 · 报销", isoResult.record.note)

        val badType = deepLinkParser.parse(Uri.parse("finspark://record?type=TRANSFER&amount=10"))
        assertTrue(badType is DeepLinkParseResult.Invalid)

        val badAmount = deepLinkParser.parse(Uri.parse("finspark://record?type=EXPENSE&amount=0"))
        assertTrue(badAmount is DeepLinkParseResult.Invalid)

        val tooManyDecimals = deepLinkParser.parse(Uri.parse("finspark://record?amount=12.345"))
        assertTrue(tooManyDecimals is DeepLinkParseResult.Invalid)
    }

    @Test
    fun `parses balance-as-payment-source phrases without accepting balance-only queries`() {
        val balPay = parser.parse(
            sourceGroup = PaymentSourceGroup.BANK_AND_SMS,
            title = "支付提醒",
            content = "余额支付50.00元",
            activeExpenseCategories = expenseCategories,
            activeIncomeCategories = incomeCategories,
        )
        assertNotNull(balPay)
        assertEquals(5000L, balPay!!.amountCents)
        assertEquals(TransactionType.EXPENSE, balPay.type)

        val availBalSpend = parser.parse(
            sourceGroup = PaymentSourceGroup.BANK_AND_SMS,
            title = "银行短信",
            content = "可用余额支出100元",
            activeExpenseCategories = expenseCategories,
            activeIncomeCategories = incomeCategories,
        )
        assertNotNull(availBalSpend)
        assertEquals(10000L, availBalSpend!!.amountCents)

        // Counter-example: balance amount alone must NOT be extracted
        assertNull(
            parser.parse(
                sourceGroup = PaymentSourceGroup.BANK_AND_SMS,
                title = "余额提醒",
                content = "您的账户余额为500.00元",
                activeExpenseCategories = expenseCategories,
                activeIncomeCategories = incomeCategories,
            ),
        )
    }
}
