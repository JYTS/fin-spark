package com.finspark.app.domain.dedup

import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DuplicateMatcherTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun epoch(hour: Int, minute: Int, second: Int = 0): Long =
        LocalDateTime.of(2026, 12, 30, hour, minute, second)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()

    private fun tx(
        id: Long,
        amountCents: Long = 1850L,
        occurredAt: Long = epoch(12, 34, 0),
        source: TransactionSource = TransactionSource.AI_IMAGE,
        sourceLabel: String = "AI 截图",
        categoryName: String = "餐饮",
        note: String = "星巴克咖啡",
        externalId: String? = null,
        isBankAutoSource: Boolean = false,
        tagIds: Set<Long> = emptySet(),
    ): DedupTransactionCandidate = DedupTransactionCandidate(
        id = id,
        type = TransactionType.EXPENSE,
        amountCents = amountCents,
        occurredAt = occurredAt,
        source = source,
        sourceLabel = sourceLabel,
        categoryId = 1L,
        categoryName = categoryName,
        note = note,
        externalId = externalId,
        isBankAutoSource = isBankAutoSource,
        tagIds = tagIds,
    )

    private fun pending(
        id: Long,
        amountCents: Long = 1850L,
        occurredAt: Long = epoch(12, 34, 30),
        pkg: String = "com.tencent.mm",
        label: String = "微信支付",
        captureSource: TransactionSource = TransactionSource.AUTO_NOTIFICATION,
        categoryName: String? = "餐饮",
        note: String = "星巴克",
        isBankAutoSource: Boolean = false,
    ): DedupPendingCandidate = DedupPendingCandidate(
        id = id,
        type = TransactionType.EXPENSE,
        amountCents = amountCents,
        occurredAt = occurredAt,
        sourceAppPackage = pkg,
        sourceAppLabel = label,
        captureSource = captureSource,
        suggestedCategoryId = 1L,
        categoryName = categoryName,
        note = note,
        isBankAutoSource = isBankAutoSource,
    )

    @Test
    fun `semantic relation classifies generic notes, activity terms, strong matches, and distinct merchants`() {
        // Generic notes
        assertTrue(DuplicateMatcher.isGenericNote("微信支付支出"))
        assertTrue(DuplicateMatcher.isGenericNote("支付宝支出"))
        assertTrue(DuplicateMatcher.isGenericNote("招商银行 · 银行消费"))
        assertTrue(DuplicateMatcher.isGenericNote("手动记账"))
        assertTrue(DuplicateMatcher.isGenericNote("DeepLink 补录"))

        // Generic compatible with specific merchant
        assertEquals(
            SemanticRelation.COMPATIBLE,
            DuplicateMatcher.evaluateSemanticRelation("微信支付支出", "其他", false, "瑞幸咖啡", "餐饮", false),
        )
        assertEquals(
            SemanticRelation.COMPATIBLE,
            DuplicateMatcher.evaluateSemanticRelation("招商银行 · 银行消费", "其他", true, "老乡鸡", "餐饮", false),
        )

        // Activity term + specific merchant in same category -> COMPATIBLE
        assertEquals(
            SemanticRelation.COMPATIBLE,
            DuplicateMatcher.evaluateSemanticRelation("午饭", "餐饮", false, "老乡鸡", "餐饮", false),
        )
        assertEquals(
            SemanticRelation.COMPATIBLE,
            DuplicateMatcher.evaluateSemanticRelation("美团 · 支出", "其他", false, "星巴克咖啡", "餐饮", false),
        )

        // Strong overlap
        assertEquals(
            SemanticRelation.STRONG_MATCH,
            DuplicateMatcher.evaluateSemanticRelation("星巴克", "餐饮", false, "星巴克咖啡(万象城店)", "餐饮", false),
        )
        assertEquals(
            SemanticRelation.STRONG_MATCH,
            DuplicateMatcher.evaluateSemanticRelation("瑞幸咖啡", "餐饮", false, "瑞幸拿铁", "餐饮", false),
        )

        // Anti-false-positive conflicts
        assertEquals(
            SemanticRelation.CONFLICT_DISTINCT,
            DuplicateMatcher.evaluateSemanticRelation("午饭", "餐饮", false, "打车", "交通", false),
        )
        assertEquals(
            SemanticRelation.CONFLICT_DISTINCT,
            DuplicateMatcher.evaluateSemanticRelation("瑞幸咖啡", "餐饮", false, "滴滴出行", "交通", false),
        )
        assertEquals(
            SemanticRelation.CONFLICT_DISTINCT,
            DuplicateMatcher.evaluateSemanticRelation("瑞幸咖啡", "餐饮", false, "星巴克", "餐饮", false),
        )
        assertEquals(
            SemanticRelation.CONFLICT_DISTINCT,
            DuplicateMatcher.evaluateSemanticRelation("瑞幸咖啡", "餐饮", false, "星巴克咖啡", "餐饮", false),
        )
        assertEquals(
            SemanticRelation.CONFLICT_DISTINCT,
            DuplicateMatcher.evaluateSemanticRelation("瑞幸咖啡店", "餐饮", false, "星巴克咖啡店", "餐饮", false),
        )
    }

    @Test
    fun `incoming notification silently drops against AI_IMAGE minute-rounded tx within 3 minutes`() {
        // AI_IMAGE saved at 12:34:00 (MINUTE_ONLY inferred), delayed WeChat notification arrives at 12:37:30 (2m30s after 12:34:59)
        val userTx = tx(
            id = 10L,
            occurredAt = epoch(12, 34, 0),
            source = TransactionSource.AI_IMAGE,
            note = "星巴克咖啡",
        )
        val decision = DuplicateMatcher.evaluateIncomingNotification(
            effectivePackage = "com.tencent.mm",
            isBankAndSmsSource = false,
            type = TransactionType.EXPENSE,
            amountCents = 1850L,
            occurredAt = epoch(12, 37, 30),
            note = "星巴克",
            categoryName = "餐饮",
            crossSourceAutoDropSeconds = 0, // A1 works even when short notification window is disabled
            pendingCandidates = emptyList(),
            transactionCandidates = listOf(userTx),
            consumedTombstoneKeys = emptySet(),
        )
        assertEquals(
            IncomingNotificationDecision.DropAgainstUserTransaction(userTx, DedupSlot.PRIMARY),
            decision,
        )
    }

    @Test
    fun `second purchase from same slot does not get silently swallowed even within 30s short window`() {
        // User recorded coffee #1 via AI_IMAGE; first WeChat consumed (10, PRIMARY); 20s later coffee #2 arrives
        val userTx = tx(
            id = 10L,
            occurredAt = epoch(12, 34, 0),
            source = TransactionSource.AI_IMAGE,
            note = "瑞幸咖啡",
        )
        val consumed = setOf(DuplicateMatcher.tombstoneKey(10L, DedupSlot.PRIMARY))

        val secondWeChat = DuplicateMatcher.evaluateIncomingNotification(
            effectivePackage = "com.tencent.mm",
            isBankAndSmsSource = false,
            type = TransactionType.EXPENSE,
            amountCents = 1850L,
            occurredAt = epoch(12, 34, 20),
            note = "瑞幸咖啡",
            categoryName = "餐饮",
            crossSourceAutoDropSeconds = 30, // Layer 2B MUST NOT match non-AUTO_NOTIFICATION tx
            pendingCandidates = emptyList(),
            transactionCandidates = listOf(userTx),
            consumedTombstoneKeys = consumed,
        )
        assertTrue(secondWeChat is IncomingNotificationDecision.StageSuspectedDuplicate)

        // Meanwhile BANK_SMS slot for the same tx #10 is still available and gets silently dropped
        val bankSms = DuplicateMatcher.evaluateIncomingNotification(
            effectivePackage = "com.android.mms",
            isBankAndSmsSource = true,
            type = TransactionType.EXPENSE,
            amountCents = 1850L,
            occurredAt = epoch(12, 34, 45),
            note = "招商银行 · 银行消费",
            categoryName = "其他",
            crossSourceAutoDropSeconds = 30,
            pendingCandidates = emptyList(),
            transactionCandidates = listOf(userTx),
            consumedTombstoneKeys = consumed,
        )
        assertEquals(
            IncomingNotificationDecision.DropAgainstUserTransaction(userTx, DedupSlot.BANK_SMS),
            bankSms,
        )
    }

    @Test
    fun `incoming notification with distinct merchant within 3 minutes stages clean without false dedup`() {
        val userTx = tx(
            id = 11L,
            occurredAt = epoch(12, 34, 0),
            source = TransactionSource.MANUAL,
            categoryName = "交通",
            note = "滴滴打车",
        )
        val decision = DuplicateMatcher.evaluateIncomingNotification(
            effectivePackage = "com.tencent.mm",
            isBankAndSmsSource = false,
            type = TransactionType.EXPENSE,
            amountCents = 1850L,
            occurredAt = epoch(12, 34, 25),
            note = "瑞幸咖啡",
            categoryName = "餐饮",
            crossSourceAutoDropSeconds = 30,
            pendingCandidates = emptyList(),
            transactionCandidates = listOf(userTx),
            consumedTombstoneKeys = emptySet(),
        )
        assertEquals(IncomingNotificationDecision.StageClean, decision)
    }

    @Test
    fun `quick reply reconciles matching pending capture directly but stages when committed tx matches`() {
        val p = pending(id = 5L, occurredAt = epoch(12, 34, 10), note = "招商银行 · 银行消费", categoryName = "其他", isBankAutoSource = true)
        val againstPending = DuplicateMatcher.evaluateIncomingQuickReply(
            type = TransactionType.EXPENSE,
            amountCents = 1850L,
            occurredAt = epoch(12, 35, 0),
            note = "午饭",
            categoryName = "餐饮",
            pendingCandidates = listOf(p),
            transactionCandidates = emptyList(),
        )
        assertEquals(IncomingQuickReplyDecision.CommitAndDismissPending(listOf(5L)), againstPending)

        val committedTx = tx(id = 9L, occurredAt = epoch(12, 34, 20), source = TransactionSource.AUTO_NOTIFICATION, note = "老乡鸡", categoryName = "餐饮")
        val againstTx = DuplicateMatcher.evaluateIncomingQuickReply(
            type = TransactionType.EXPENSE,
            amountCents = 1850L,
            occurredAt = epoch(12, 35, 0),
            note = "午饭",
            categoryName = "餐饮",
            pendingCandidates = emptyList(),
            transactionCandidates = listOf(committedTx),
        )
        assertTrue(againstTx is IncomingQuickReplyDecision.StageSuspectedAgainstTransaction)

        // Distinct merchant -> commits clean without false block
        val distinct = DuplicateMatcher.evaluateIncomingQuickReply(
            type = TransactionType.EXPENSE,
            amountCents = 1850L,
            occurredAt = epoch(12, 35, 0),
            note = "打车",
            categoryName = "交通",
            pendingCandidates = emptyList(),
            transactionCandidates = listOf(committedTx),
        )
        assertEquals(IncomingQuickReplyDecision.CommitClean, distinct)
    }

    @Test
    fun `single AI screenshot draft recommends UPDATE_EXISTING for rough bank tx and SKIP for rich tx`() {
        val roughBankTx = tx(
            id = 20L,
            occurredAt = epoch(12, 34, 48),
            source = TransactionSource.AUTO_NOTIFICATION,
            sourceLabel = "招商银行",
            categoryName = "其他",
            note = "招商银行 · 银行消费",
            isBankAutoSource = true,
        )
        val draft = DedupDraftInput(
            key = "d1",
            type = TransactionType.EXPENSE,
            amountCents = 1850L,
            occurredAt = epoch(12, 34, 0),
            timePrecision = DedupTimePrecision.MINUTE_ONLY,
            categoryName = "餐饮",
            note = "星巴克咖啡",
            source = TransactionSource.AI_IMAGE,
            isToday = true,
            referenceNowMillis = epoch(12, 35, 0),
        )

        val matchRough = DuplicateMatcher.matchDraftBatch(listOf(draft), listOf(roughBankTx), emptyList())["d1"]
        assertNotNull(matchRough)
        assertEquals(DuplicateConfidence.HIGH, matchRough!!.confidence)
        assertTrue(matchRough.isWithinStrictWindow)
        assertTrue(matchRough.canEnrichExisting)
        assertEquals(DraftDuplicateResolution.UPDATE_EXISTING, matchRough.recommendedResolution)

        val richTx = tx(
            id = 21L,
            occurredAt = epoch(12, 34, 48),
            source = TransactionSource.AUTO_NOTIFICATION,
            sourceLabel = "微信支付",
            categoryName = "餐饮",
            note = "星巴克咖啡",
            isBankAutoSource = false,
        )
        val matchRich = DuplicateMatcher.matchDraftBatch(listOf(draft), listOf(richTx), emptyList())["d1"]
        assertNotNull(matchRich)
        assertEquals(DuplicateConfidence.HIGH, matchRich!!.confidence)
        assertFalse(matchRich.canEnrichExisting)
        assertEquals(DraftDuplicateResolution.SKIP, matchRich.recommendedResolution)
    }

    @Test
    fun `multi-draft screenshot claims existing transactions 1-to-1 so second same-amount purchase stays CREATE_NEW`() {
        val existingCoffee = tx(
            id = 30L,
            amountCents = 1800L,
            occurredAt = epoch(9, 15, 22),
            source = TransactionSource.AUTO_NOTIFICATION,
            note = "瑞幸咖啡",
        )
        val draft1 = DedupDraftInput(
            key = "d1",
            type = TransactionType.EXPENSE,
            amountCents = 1800L,
            occurredAt = epoch(9, 15, 0),
            timePrecision = DedupTimePrecision.MINUTE_ONLY,
            categoryName = "餐饮",
            note = "瑞幸咖啡",
            source = TransactionSource.AI_IMAGE,
            isToday = true,
            referenceNowMillis = epoch(20, 0, 0),
        )
        val draft2 = DedupDraftInput(
            key = "d2",
            type = TransactionType.EXPENSE,
            amountCents = 1800L,
            occurredAt = epoch(9, 16, 0),
            timePrecision = DedupTimePrecision.MINUTE_ONLY,
            categoryName = "餐饮",
            note = "瑞幸咖啡",
            source = TransactionSource.AI_IMAGE,
            isToday = true,
            referenceNowMillis = epoch(20, 0, 0),
        )

        val matches = DuplicateMatcher.matchDraftBatch(listOf(draft1, draft2), listOf(existingCoffee), emptyList())
        assertEquals(1, matches.size)
        assertEquals(DraftDuplicateResolution.SKIP, matches["d1"]?.recommendedResolution)
        assertNull(matches["d2"])
    }

    @Test
    fun `DATE_ONLY dinner draft does not treat generic morning bank tx 11h earlier as HIGH duplicate`() {
        val morningBank = tx(
            id = 40L,
            amountCents = 1500L,
            occurredAt = epoch(8, 0, 12),
            source = TransactionSource.AUTO_NOTIFICATION,
            sourceLabel = "招商银行",
            categoryName = "其他",
            note = "招商银行 · 银行消费",
            isBankAutoSource = true,
        )
        val dinnerDraft = DedupDraftInput(
            key = "dinner",
            type = TransactionType.EXPENSE,
            amountCents = 1500L,
            occurredAt = epoch(19, 0, 0),
            timePrecision = DedupTimePrecision.DATE_ONLY,
            categoryName = "餐饮",
            note = "麻辣烫",
            source = TransactionSource.AI_IMAGE,
            isToday = true,
            referenceNowMillis = epoch(19, 0, 0),
        )

        val match = DuplicateMatcher.matchDraftBatch(listOf(dinnerDraft), listOf(morningBank), emptyList())["dinner"]
        assertNotNull(match)
        assertEquals(DuplicateConfidence.SUSPECTED, match!!.confidence)
        assertFalse(match.isWithinStrictWindow)
        assertEquals(DraftDuplicateResolution.CREATE_NEW, match.recommendedResolution)
    }

    @Test
    fun `layer 2B notification-to-notification respects tombstone slot on auto-committed tx`() {
        val autoTx = tx(
            id = 50L,
            occurredAt = epoch(12, 34, 0),
            source = TransactionSource.AUTO_NOTIFICATION,
            externalId = "auto:com.android.mms:abc:1",
            categoryName = "其他",
            note = "招商银行 · 银行消费",
            isBankAutoSource = true,
        )
        // First WeChat notification within 30s -> EnrichOrDropAutoTransaction
        val first = DuplicateMatcher.evaluateIncomingNotification(
            effectivePackage = "com.tencent.mm",
            isBankAndSmsSource = false,
            type = TransactionType.EXPENSE,
            amountCents = 1850L,
            occurredAt = epoch(12, 34, 10),
            note = "星巴克",
            categoryName = "餐饮",
            crossSourceAutoDropSeconds = 30,
            pendingCandidates = emptyList(),
            transactionCandidates = listOf(autoTx),
            consumedTombstoneKeys = emptySet(),
        )
        assertEquals(
            IncomingNotificationDecision.EnrichOrDropAutoTransaction(autoTx, DedupSlot.PRIMARY),
            first,
        )

        // Second WeChat notification (already consumed PRIMARY slot) -> StageSuspectedDuplicate, not dropped
        val second = DuplicateMatcher.evaluateIncomingNotification(
            effectivePackage = "com.tencent.mm",
            isBankAndSmsSource = false,
            type = TransactionType.EXPENSE,
            amountCents = 1850L,
            occurredAt = epoch(12, 34, 20),
            note = "星巴克",
            categoryName = "餐饮",
            crossSourceAutoDropSeconds = 30,
            pendingCandidates = emptyList(),
            transactionCandidates = listOf(autoTx),
            consumedTombstoneKeys = setOf(DuplicateMatcher.tombstoneKey(50L, DedupSlot.PRIMARY)),
        )
        assertTrue(second is IncomingNotificationDecision.StageSuspectedDuplicate)
    }

    @Test
    fun `DATE_ONLY multi-day bill batch respects dateWindowMillis and prevents cross-day false matches`() {
        fun dayEpoch(day: Int, hour: Int, minute: Int = 0): Long =
            LocalDateTime.of(2026, 12, day, hour, minute, 0).atZone(zone).toInstant().toEpochMilli()

        fun paddedDayWindow(day: Int): LongRange {
            val start = LocalDateTime.of(2026, 12, day, 0, 0, 0).atZone(zone).toInstant().toEpochMilli()
            val end = LocalDateTime.of(2026, 12, day, 23, 59, 59).atZone(zone).toInstant().toEpochMilli() + 999L
            return (start - DuplicateMatcher.DATE_BOUNDARY_PAD_MILLIS)..(end + DuplicateMatcher.DATE_BOUNDARY_PAD_MILLIS)
        }

        val txDec29 = tx(
            id = 60L,
            amountCents = 1800L,
            occurredAt = dayEpoch(29, 10, 30),
            source = TransactionSource.AUTO_NOTIFICATION,
            note = "瑞幸咖啡",
        )
        val draftDec25 = DedupDraftInput(
            key = "dec25",
            type = TransactionType.EXPENSE,
            amountCents = 1800L,
            occurredAt = dayEpoch(25, 12, 0),
            timePrecision = DedupTimePrecision.DATE_ONLY,
            categoryName = "餐饮",
            note = "瑞幸咖啡",
            source = TransactionSource.AI_IMAGE,
            isToday = false,
            referenceNowMillis = dayEpoch(30, 20, 0),
            dateWindowMillis = paddedDayWindow(25),
        )
        val draftDec29 = DedupDraftInput(
            key = "dec29",
            type = TransactionType.EXPENSE,
            amountCents = 1800L,
            occurredAt = dayEpoch(29, 12, 0),
            timePrecision = DedupTimePrecision.DATE_ONLY,
            categoryName = "餐饮",
            note = "瑞幸咖啡",
            source = TransactionSource.AI_IMAGE,
            isToday = false,
            referenceNowMillis = dayEpoch(30, 20, 0),
            dateWindowMillis = paddedDayWindow(29),
        )

        val matches = DuplicateMatcher.matchDraftBatch(
            drafts = listOf(draftDec25, draftDec29),
            transactionCandidates = listOf(txDec29),
            pendingCandidates = emptyList(),
        )
        assertNull(matches["dec25"])
        assertEquals(DuplicateConfidence.HIGH, matches["dec29"]?.confidence)
        assertEquals(DraftDuplicateResolution.SKIP, matches["dec29"]?.recommendedResolution)
    }

    @Test
    fun `already enriched bank auto transaction is not downgraded and detects distinct merchant conflict`() {
        val enrichedBankTx = tx(
            id = 70L,
            occurredAt = epoch(12, 34, 15),
            source = TransactionSource.AUTO_NOTIFICATION,
            sourceLabel = "微信支付",
            categoryName = "餐饮",
            note = "星巴克咖啡(万象城店)",
            externalId = "auto:com.android.mms:hash:1",
            isBankAutoSource = true,
        )
        // Shorter incoming note must NOT trigger canEnrichExisting
        assertFalse(
            DuplicateMatcher.canEnrichExistingTransaction(
                existing = enrichedBankTx,
                incomingNote = "星巴克",
                incomingCategoryName = "餐饮",
            ),
        )
        // Distinct merchant within 3 minutes must NOT be treated as compatible
        val conflictNotif = DuplicateMatcher.evaluateIncomingNotification(
            effectivePackage = "com.tencent.mm",
            isBankAndSmsSource = false,
            type = TransactionType.EXPENSE,
            amountCents = 1850L,
            occurredAt = epoch(12, 34, 30),
            note = "滴滴打车",
            categoryName = "交通",
            crossSourceAutoDropSeconds = 30,
            pendingCandidates = emptyList(),
            transactionCandidates = listOf(enrichedBankTx),
            consumedTombstoneKeys = emptySet(),
        )
        assertEquals(IncomingNotificationDecision.StageClean, conflictNotif)
    }

    @Test
    fun `evaluateIncomingDeepLink handles self-exclusion, conflict filtering, and pending or tx duplicate`() {
        val existingPending = pending(id = 80L, occurredAt = epoch(12, 34, 0), note = "午饭", categoryName = "餐饮")
        val selfDeepLinkPending = pending(
            id = 81L,
            occurredAt = epoch(12, 34, 0),
            pkg = "deeplink",
            captureSource = TransactionSource.DEEPLINK,
            note = "午饭",
        )
        val selfDeepLinkTx = tx(
            id = 82L,
            occurredAt = epoch(12, 34, 0),
            source = TransactionSource.DEEPLINK,
            externalId = "deeplink:abc",
            note = "午饭",
        )
        // Self-excluded -> StageClean
        assertEquals(
            IncomingDeepLinkDecision.StageClean,
            DuplicateMatcher.evaluateIncomingDeepLink(
                type = TransactionType.EXPENSE,
                amountCents = 1850L,
                occurredAt = epoch(12, 34, 15),
                note = "午饭",
                categoryName = "餐饮",
                pendingCandidates = listOf(selfDeepLinkPending),
                transactionCandidates = listOf(selfDeepLinkTx),
            ),
        )
        // Distinct merchant -> StageClean
        assertEquals(
            IncomingDeepLinkDecision.StageClean,
            DuplicateMatcher.evaluateIncomingDeepLink(
                type = TransactionType.EXPENSE,
                amountCents = 1850L,
                occurredAt = epoch(12, 34, 15),
                note = "打车",
                categoryName = "交通",
                pendingCandidates = listOf(existingPending),
                transactionCandidates = emptyList(),
            ),
        )
        // Compatible pending -> StageSuspectedDuplicate
        val hitPending = DuplicateMatcher.evaluateIncomingDeepLink(
            type = TransactionType.EXPENSE,
            amountCents = 1850L,
            occurredAt = epoch(12, 34, 15),
            note = "DeepLink 补录",
            categoryName = "餐饮",
            pendingCandidates = listOf(existingPending),
            transactionCandidates = emptyList(),
        )
        assertTrue(hitPending is IncomingDeepLinkDecision.StageSuspectedDuplicate)
        assertEquals(80L, (hitPending as IncomingDeepLinkDecision.StageSuspectedDuplicate).matchedPending?.id)
    }

    @Test
    fun `notification Layer 2B pending enrichment, self-package exclusion, Layer 2C pending, and draft pending matching`() {
        val bankPending = pending(
            id = 90L,
            occurredAt = epoch(12, 34, 0),
            pkg = "com.android.mms",
            label = "招商银行",
            note = "招商银行 · 银行消费",
            categoryName = "其他",
            isBankAutoSource = true,
        )
        // Layer 2B: WeChat arrives 15s later within 30s window -> EnrichOrDropAutoPending
        val enrichPending = DuplicateMatcher.evaluateIncomingNotification(
            effectivePackage = "com.tencent.mm",
            isBankAndSmsSource = false,
            type = TransactionType.EXPENSE,
            amountCents = 1850L,
            occurredAt = epoch(12, 34, 15),
            note = "星巴克",
            categoryName = "餐饮",
            crossSourceAutoDropSeconds = 30,
            pendingCandidates = listOf(bankPending),
            transactionCandidates = emptyList(),
            consumedTombstoneKeys = emptySet(),
        )
        assertEquals(IncomingNotificationDecision.EnrichOrDropAutoPending(bankPending), enrichPending)

        // Same package self-exclusion -> StageClean
        val samePkg = DuplicateMatcher.evaluateIncomingNotification(
            effectivePackage = "com.android.mms",
            isBankAndSmsSource = true,
            type = TransactionType.EXPENSE,
            amountCents = 1850L,
            occurredAt = epoch(12, 34, 15),
            note = "招商银行 · 银行消费",
            categoryName = "其他",
            crossSourceAutoDropSeconds = 30,
            pendingCandidates = listOf(bankPending),
            transactionCandidates = emptyList(),
            consumedTombstoneKeys = emptySet(),
        )
        assertEquals(IncomingNotificationDecision.StageClean, samePkg)

        // Layer 2C: outside 30s short window, within 3 min -> StageSuspectedDuplicate against pending
        val layer2c = DuplicateMatcher.evaluateIncomingNotification(
            effectivePackage = "com.tencent.mm",
            isBankAndSmsSource = false,
            type = TransactionType.EXPENSE,
            amountCents = 1850L,
            occurredAt = epoch(12, 35, 30),
            note = "星巴克",
            categoryName = "餐饮",
            crossSourceAutoDropSeconds = 30,
            pendingCandidates = listOf(bankPending),
            transactionCandidates = emptyList(),
            consumedTombstoneKeys = emptySet(),
        )
        assertTrue(layer2c is IncomingNotificationDecision.StageSuspectedDuplicate)
        assertEquals(90L, (layer2c as IncomingNotificationDecision.StageSuspectedDuplicate).matchedPending?.id)

        // Draft matching pending-only -> CREATE_NEW with matchedPending reconciliation
        val draft = DedupDraftInput(
            key = "d_pending",
            type = TransactionType.EXPENSE,
            amountCents = 1850L,
            occurredAt = epoch(12, 34, 0),
            timePrecision = DedupTimePrecision.MINUTE_ONLY,
            categoryName = "餐饮",
            note = "星巴克",
            source = TransactionSource.AI_IMAGE,
            isToday = true,
            referenceNowMillis = epoch(12, 35, 0),
        )
        val pendingOnly = DuplicateMatcher.matchDraftBatch(listOf(draft), emptyList(), listOf(bankPending))["d_pending"]
        assertNotNull(pendingOnly)
        assertNull(pendingOnly!!.matchedTransaction)
        assertEquals(90L, pendingOnly.matchedPending?.id)
        assertEquals(DraftDuplicateResolution.CREATE_NEW, pendingOnly.recommendedResolution)

        // MINUTE_ONLY 3-30 min window: STRONG_MATCH -> HIGH, COMPATIBLE -> SUSPECTED
        val tx10MinLaterStrong = tx(id = 91L, occurredAt = epoch(12, 44, 0), note = "星巴克咖啡")
        val matchStrong = DuplicateMatcher.matchDraftBatch(listOf(draft), listOf(tx10MinLaterStrong), emptyList())["d_pending"]
        assertEquals(DuplicateConfidence.HIGH, matchStrong?.confidence)
        assertFalse(matchStrong!!.isWithinStrictWindow)

        val tx10MinLaterGeneric = tx(id = 92L, occurredAt = epoch(12, 44, 0), note = "微信支付支出", categoryName = "其他")
        val matchCompat = DuplicateMatcher.matchDraftBatch(listOf(draft), listOf(tx10MinLaterGeneric), emptyList())["d_pending"]
        assertEquals(DuplicateConfidence.SUSPECTED, matchCompat?.confidence)
    }
}
