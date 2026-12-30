package com.finspark.app.domain.dedup

import com.finspark.app.domain.model.TransactionSource
import com.finspark.app.domain.model.TransactionType
import kotlin.math.abs

enum class DedupTimePrecision {
    EXACT_SECOND,
    MINUTE_ONLY,
    DATE_ONLY,
}

enum class DedupSlot {
    PRIMARY,
    BANK_SMS,
}

enum class SemanticRelation {
    STRONG_MATCH,
    COMPATIBLE,
    CONFLICT_DISTINCT,
}

enum class DuplicateConfidence {
    HIGH,
    SUSPECTED,
}

enum class DraftDuplicateResolution {
    CREATE_NEW,
    UPDATE_EXISTING,
    SKIP,
}

data class DedupTransactionCandidate(
    val id: Long,
    val type: TransactionType,
    val amountCents: Long,
    val occurredAt: Long,
    val source: TransactionSource,
    val sourceLabel: String,
    val categoryId: Long,
    val categoryName: String,
    val note: String,
    val externalId: String?,
    val isBankAutoSource: Boolean,
    val isPeriodicFixed: Boolean = false,
    val tagIds: Set<Long> = emptySet(),
)

data class DedupPendingCandidate(
    val id: Long,
    val type: TransactionType,
    val amountCents: Long,
    val occurredAt: Long,
    val sourceAppPackage: String,
    val sourceAppLabel: String,
    val captureSource: TransactionSource,
    val suggestedCategoryId: Long?,
    val categoryName: String?,
    val note: String,
    val isBankAutoSource: Boolean,
    val isSuspectedDuplicate: Boolean = false,
)

data class DedupDraftInput(
    val key: String,
    val type: TransactionType,
    val amountCents: Long,
    val occurredAt: Long,
    val timePrecision: DedupTimePrecision,
    val categoryName: String?,
    val note: String,
    val source: TransactionSource,
    val isToday: Boolean,
    val referenceNowMillis: Long,
    val hasTags: Boolean = false,
    /**
     * Explicit `[startInclusive, endInclusive]` epoch window for `DATE_ONLY` matching
     * (typically local calendar day padded by [DATE_BOUNDARY_PAD_MILLIS]).
     * Prevents cross-day false matches in multi-day bill batches.
     */
    val dateWindowMillis: LongRange? = null,
)

data class DraftDuplicateMatch(
    val matchedTransaction: DedupTransactionCandidate? = null,
    val matchedPending: DedupPendingCandidate? = null,
    val confidence: DuplicateConfidence,
    val isWithinStrictWindow: Boolean,
    val canEnrichExisting: Boolean,
    val recommendedResolution: DraftDuplicateResolution,
    val summaryText: String,
)

sealed interface IncomingNotificationDecision {
    data class DropAgainstUserTransaction(
        val transaction: DedupTransactionCandidate,
        val slot: DedupSlot,
    ) : IncomingNotificationDecision

    data class EnrichOrDropAutoPending(
        val pending: DedupPendingCandidate,
    ) : IncomingNotificationDecision

    data class EnrichOrDropAutoTransaction(
        val transaction: DedupTransactionCandidate,
        val slot: DedupSlot,
    ) : IncomingNotificationDecision

    data class StageSuspectedDuplicate(
        val matchedPending: DedupPendingCandidate?,
        val matchedTransaction: DedupTransactionCandidate?,
        val hint: String,
    ) : IncomingNotificationDecision

    data object StageClean : IncomingNotificationDecision
}

sealed interface IncomingQuickReplyDecision {
    data class StageSuspectedAgainstTransaction(
        val transaction: DedupTransactionCandidate,
        val hint: String,
    ) : IncomingQuickReplyDecision

    data class CommitAndDismissPending(
        val pendingIds: List<Long>,
    ) : IncomingQuickReplyDecision

    data object CommitClean : IncomingQuickReplyDecision
}

sealed interface IncomingDeepLinkDecision {
    data class StageSuspectedDuplicate(
        val matchedPending: DedupPendingCandidate?,
        val matchedTransaction: DedupTransactionCandidate?,
        val hint: String,
    ) : IncomingDeepLinkDecision

    data object StageClean : IncomingDeepLinkDecision
}

/**
 * Pure domain deduplication matcher shared across all FinSpark entry points:
 * notification auto-capture, AI screenshot/text bookkeeping, manual quick-record,
 * notification RemoteInput quick-reply, DeepLink, and Pending Capture inbox.
 */
object DuplicateMatcher {

    const val STRICT_WINDOW_MILLIS: Long = 3 * 60_000L
    const val MINUTE_TOLERANCE_MILLIS: Long = 60_000L
    const val DATE_ONLY_NEAR_WINDOW_MILLIS: Long = 30 * 60_000L
    const val DATE_BOUNDARY_PAD_MILLIS: Long = 5 * 60_000L
    const val DEDUP_TOMBSTONE_PREFIX: String = "__DEDUP_TX__:"
    const val DEDUP_TOMBSTONE_LIKE_PATTERN: String = "\\_\\_DEDUP\\_TX\\_\\_:%"
    private const val GENERIC_CATEGORY_NAME: String = "其他"
    private const val FALLBACK_DATE_WINDOW_HALF_MILLIS: Long = 12 * 60 * 60_000L

    fun tombstoneKey(transactionId: Long, slot: DedupSlot): String =
        "$DEDUP_TOMBSTONE_PREFIX$transactionId:${slot.name}"

    fun slotForNotification(isBankAndSmsSource: Boolean): DedupSlot =
        if (isBankAndSmsSource) DedupSlot.BANK_SMS else DedupSlot.PRIMARY

    /**
     * Infers the effective `[start, end]` timestamp interval for an already-committed transaction.
     * AI screenshot/text records with explicit `HH:mm` are stored at `:00.000`, representing the full minute.
     */
    fun transactionTimeInterval(tx: DedupTransactionCandidate): LongRange {
        val isAiMinuteRounded = (tx.source == TransactionSource.AI_IMAGE || tx.source == TransactionSource.AI_TEXT) &&
            tx.occurredAt % MINUTE_TOLERANCE_MILLIS == 0L
        return if (isAiMinuteRounded) {
            tx.occurredAt..(tx.occurredAt + MINUTE_TOLERANCE_MILLIS - 1L)
        } else {
            tx.occurredAt..tx.occurredAt
        }
    }

    fun draftTimeInterval(draft: DedupDraftInput): LongRange = when (draft.timePrecision) {
        DedupTimePrecision.EXACT_SECOND -> draft.occurredAt..draft.occurredAt
        DedupTimePrecision.MINUTE_ONLY -> draft.occurredAt..(draft.occurredAt + MINUTE_TOLERANCE_MILLIS - 1L)
        DedupTimePrecision.DATE_ONLY -> {
            val anchor = if (draft.isToday) draft.referenceNowMillis else draft.occurredAt
            anchor..anchor
        }
    }

    fun intervalDistanceMillis(a: LongRange, b: LongRange): Long = when {
        a.last < b.first -> b.first - a.last
        b.last < a.first -> a.first - b.last
        else -> 0L
    }

    fun isGenericNote(note: String): Boolean = extractCoreText(note).isEmpty()

    fun isGenericCategory(categoryName: String?): Boolean {
        val trimmed = categoryName?.trim().orEmpty()
        return trimmed.isEmpty() || trimmed == GENERIC_CATEGORY_NAME
    }

    /**
     * Determines whether an incoming draft carries meaningfully richer information than an existing
     * transaction (e.g., detailed payment screenshot enriching a generic bank/SMS auto-capture).
     */
    fun canEnrichExistingTransaction(
        existing: DedupTransactionCandidate,
        incomingNote: String,
        incomingCategoryName: String?,
        incomingHasTags: Boolean = false,
    ): Boolean {
        val existingGenericNote = isGenericNote(existing.note)
        val incomingSpecificNote = incomingNote.isNotBlank() && !isGenericNote(incomingNote)
        val noteImproves = (existingGenericNote && incomingSpecificNote) ||
            (existing.source == TransactionSource.AUTO_NOTIFICATION &&
                incomingSpecificNote &&
                extractCoreText(incomingNote).length > extractCoreText(existing.note).length + 2)

        val categoryImproves = isGenericCategory(existing.categoryName) && !isGenericCategory(incomingCategoryName)
        val tagsImprove = existing.tagIds.isEmpty() && incomingHasTags
        return noteImproves || categoryImproves || tagsImprove
    }

    fun evaluateSemanticRelation(
        noteA: String,
        categoryA: String?,
        isBankA: Boolean,
        noteB: String,
        categoryB: String?,
        isBankB: Boolean,
    ): SemanticRelation {
        val coreA = extractCoreText(noteA)
        val coreB = extractCoreText(noteB)

        // Rely on normalized note content rather than unconditionally treating enriched bank records as generic.
        val genericA = coreA.isEmpty()
        val genericB = coreB.isEmpty()
        if (genericA || genericB) {
            return SemanticRelation.COMPATIBLE
        }

        if (isStrongTextOverlap(coreA, coreB)) {
            return SemanticRelation.STRONG_MATCH
        }

        val catA = categoryA?.trim()?.takeIf { it.isNotEmpty() && it != GENERIC_CATEGORY_NAME }
        val catB = categoryB?.trim()?.takeIf { it.isNotEmpty() && it != GENERIC_CATEGORY_NAME }
        val categoriesCompatible = catA == null || catB == null || catA.equals(catB, ignoreCase = true)

        if (!categoriesCompatible) {
            return SemanticRelation.CONFLICT_DISTINCT
        }

        if (isActivityOrPlatformTerm(coreA) || isActivityOrPlatformTerm(coreB)) {
            return SemanticRelation.COMPATIBLE
        }

        return SemanticRelation.CONFLICT_DISTINCT
    }

    /**
     * Evaluates an incoming payment notification against existing transactions and pending captures.
     *
     * Strictly separates:
     * - Layer 2A: User-initiated transactions (`source != AUTO_NOTIFICATION`), 3-minute silent dedup
     *   protected by per-(txId, slot) tombstones; NEVER disabled by `crossSourceAutoDropSeconds == 0`.
     * - Layer 2B: Notification-to-notification short window (`crossSourceAutoDropSeconds`), strictly
     *   limited to `AUTO_NOTIFICATION` pending/transactions and also guarded by tombstones.
     * - Layer 2C: 3-minute suspected duplicate fallback for manual review in Pending Inbox.
     */
    fun evaluateIncomingNotification(
        effectivePackage: String,
        isBankAndSmsSource: Boolean,
        type: TransactionType,
        amountCents: Long,
        occurredAt: Long,
        note: String,
        categoryName: String?,
        crossSourceAutoDropSeconds: Int,
        pendingCandidates: List<DedupPendingCandidate>,
        transactionCandidates: List<DedupTransactionCandidate>,
        consumedTombstoneKeys: Set<String>,
    ): IncomingNotificationDecision {
        val incomingInterval = occurredAt..occurredAt
        val incomingSlot = slotForNotification(isBankAndSmsSource)
        val samePackagePrefix = "auto:$effectivePackage:"

        val crossPending = pendingCandidates.filter {
            it.type == type &&
                it.amountCents == amountCents &&
                it.sourceAppPackage != effectivePackage
        }
        val crossTx = transactionCandidates.filter {
            it.type == type &&
                it.amountCents == amountCents &&
                it.externalId?.startsWith(samePackagePrefix) != true
        }

        // Layer 2A: Silent dedup against user-initiated transactions (non-AUTO_NOTIFICATION) within 3 minutes
        val userTxMatches = crossTx
            .filter { it.source != TransactionSource.AUTO_NOTIFICATION }
            .mapNotNull { tx ->
                val dist = intervalDistanceMillis(incomingInterval, transactionTimeInterval(tx))
                if (dist > STRICT_WINDOW_MILLIS) return@mapNotNull null
                val relation = evaluateSemanticRelation(
                    noteA = note,
                    categoryA = categoryName,
                    isBankA = isBankAndSmsSource,
                    noteB = tx.note,
                    categoryB = tx.categoryName,
                    isBankB = tx.isBankAutoSource,
                )
                if (relation == SemanticRelation.CONFLICT_DISTINCT) return@mapNotNull null
                ScoredTx(tx, dist, relation)
            }
            .sortedWith(compareBy<ScoredTx>({ it.relation != SemanticRelation.STRONG_MATCH }, { it.distanceMillis }))

        val availableUserTx = userTxMatches.firstOrNull {
            tombstoneKey(it.tx.id, incomingSlot) !in consumedTombstoneKeys
        }
        if (availableUserTx != null) {
            return IncomingNotificationDecision.DropAgainstUserTransaction(
                transaction = availableUserTx.tx,
                slot = incomingSlot,
            )
        }

        // Layer 2B: Notification-to-notification short cross-source window (strictly AUTO_NOTIFICATION)
        if (crossSourceAutoDropSeconds > 0) {
            val shortWindowMillis = crossSourceAutoDropSeconds * 1_000L

            val shortAutoPending = crossPending
                .filter { it.captureSource == TransactionSource.AUTO_NOTIFICATION }
                .mapNotNull { pending ->
                    val dist = abs(occurredAt - pending.occurredAt)
                    if (dist > shortWindowMillis) return@mapNotNull null
                    val relation = evaluateSemanticRelation(
                        noteA = note,
                        categoryA = categoryName,
                        isBankA = isBankAndSmsSource,
                        noteB = pending.note,
                        categoryB = pending.categoryName,
                        isBankB = pending.isBankAutoSource,
                    )
                    if (relation == SemanticRelation.CONFLICT_DISTINCT) return@mapNotNull null
                    ScoredPending(pending, dist, relation)
                }
                .sortedWith(compareBy<ScoredPending>({ it.relation != SemanticRelation.STRONG_MATCH }, { it.distanceMillis }))
                .firstOrNull()

            if (shortAutoPending != null) {
                return IncomingNotificationDecision.EnrichOrDropAutoPending(shortAutoPending.pending)
            }

            val shortAutoTx = crossTx
                .filter { it.source == TransactionSource.AUTO_NOTIFICATION }
                .mapNotNull { tx ->
                    val dist = abs(occurredAt - tx.occurredAt)
                    if (dist > shortWindowMillis) return@mapNotNull null
                    val relation = evaluateSemanticRelation(
                        noteA = note,
                        categoryA = categoryName,
                        isBankA = isBankAndSmsSource,
                        noteB = tx.note,
                        categoryB = tx.categoryName,
                        isBankB = tx.isBankAutoSource,
                    )
                    if (relation == SemanticRelation.CONFLICT_DISTINCT) return@mapNotNull null
                    ScoredTx(tx, dist, relation)
                }
                .sortedWith(compareBy<ScoredTx>({ it.relation != SemanticRelation.STRONG_MATCH }, { it.distanceMillis }))
                .firstOrNull { tombstoneKey(it.tx.id, incomingSlot) !in consumedTombstoneKeys }

            if (shortAutoTx != null) {
                return IncomingNotificationDecision.EnrichOrDropAutoTransaction(
                    transaction = shortAutoTx.tx,
                    slot = incomingSlot,
                )
            }
        }

        // Layer 2C: 3-minute suspected duplicate fallback (non-conflicting matches or exhausted slots)
        val suspectedPending = crossPending
            .mapNotNull { pending ->
                val dist = abs(occurredAt - pending.occurredAt)
                if (dist > STRICT_WINDOW_MILLIS) return@mapNotNull null
                val relation = evaluateSemanticRelation(
                    noteA = note,
                    categoryA = categoryName,
                    isBankA = isBankAndSmsSource,
                    noteB = pending.note,
                    categoryB = pending.categoryName,
                    isBankB = pending.isBankAutoSource,
                )
                if (relation == SemanticRelation.CONFLICT_DISTINCT) return@mapNotNull null
                ScoredPending(pending, dist, relation)
            }
            .sortedWith(compareBy<ScoredPending>({ it.relation != SemanticRelation.STRONG_MATCH }, { it.distanceMillis }))
            .firstOrNull()

        if (suspectedPending != null) {
            return IncomingNotificationDecision.StageSuspectedDuplicate(
                matchedPending = suspectedPending.pending,
                matchedTransaction = null,
                hint = "3 分钟内与「${suspectedPending.pending.sourceAppLabel}」待确认记录同金额，请核对",
            )
        }

        val suspectedTx = crossTx
            .mapNotNull { tx ->
                val dist = intervalDistanceMillis(incomingInterval, transactionTimeInterval(tx))
                if (dist > STRICT_WINDOW_MILLIS) return@mapNotNull null
                val relation = evaluateSemanticRelation(
                    noteA = note,
                    categoryA = categoryName,
                    isBankA = isBankAndSmsSource,
                    noteB = tx.note,
                    categoryB = tx.categoryName,
                    isBankB = tx.isBankAutoSource,
                )
                if (relation == SemanticRelation.CONFLICT_DISTINCT) return@mapNotNull null
                ScoredTx(tx, dist, relation)
            }
            .sortedWith(compareBy<ScoredTx>({ it.relation != SemanticRelation.STRONG_MATCH }, { it.distanceMillis }))
            .firstOrNull()

        if (suspectedTx != null) {
            val detail = suspectedTx.tx.note.takeIf { it.isNotBlank() } ?: suspectedTx.tx.categoryName
            return IncomingNotificationDecision.StageSuspectedDuplicate(
                matchedPending = null,
                matchedTransaction = suspectedTx.tx,
                hint = "3 分钟内账本已有同金额记录（$detail），请核对是否重复",
            )
        }

        return IncomingNotificationDecision.StageClean
    }

    /**
     * Evaluates an incoming DeepLink record against existing pending captures and transactions.
     */
    fun evaluateIncomingDeepLink(
        type: TransactionType,
        amountCents: Long,
        occurredAt: Long,
        note: String,
        categoryName: String?,
        pendingCandidates: List<DedupPendingCandidate>,
        transactionCandidates: List<DedupTransactionCandidate>,
    ): IncomingDeepLinkDecision {
        val incomingInterval = occurredAt..occurredAt
        val matchedPending = pendingCandidates
            .filter {
                it.type == type &&
                    it.amountCents == amountCents &&
                    it.captureSource != TransactionSource.DEEPLINK
            }
            .mapNotNull { pending ->
                val dist = abs(occurredAt - pending.occurredAt)
                if (dist > STRICT_WINDOW_MILLIS) return@mapNotNull null
                val relation = evaluateSemanticRelation(
                    noteA = note,
                    categoryA = categoryName,
                    isBankA = false,
                    noteB = pending.note,
                    categoryB = pending.categoryName,
                    isBankB = pending.isBankAutoSource,
                )
                if (relation == SemanticRelation.CONFLICT_DISTINCT) return@mapNotNull null
                ScoredPending(pending, dist, relation)
            }
            .sortedWith(compareBy<ScoredPending>({ it.relation != SemanticRelation.STRONG_MATCH }, { it.distanceMillis }))
            .firstOrNull()

        if (matchedPending != null) {
            return IncomingDeepLinkDecision.StageSuspectedDuplicate(
                matchedPending = matchedPending.pending,
                matchedTransaction = null,
                hint = "3 分钟内与「${matchedPending.pending.sourceAppLabel}」待确认记录同金额，请核对",
            )
        }

        val matchedTx = transactionCandidates
            .filter {
                it.type == type &&
                    it.amountCents == amountCents &&
                    it.externalId?.startsWith("deeplink:") != true
            }
            .mapNotNull { tx ->
                val dist = intervalDistanceMillis(incomingInterval, transactionTimeInterval(tx))
                if (dist > STRICT_WINDOW_MILLIS) return@mapNotNull null
                val relation = evaluateSemanticRelation(
                    noteA = note,
                    categoryA = categoryName,
                    isBankA = false,
                    noteB = tx.note,
                    categoryB = tx.categoryName,
                    isBankB = tx.isBankAutoSource,
                )
                if (relation == SemanticRelation.CONFLICT_DISTINCT) return@mapNotNull null
                ScoredTx(tx, dist, relation)
            }
            .sortedWith(compareBy<ScoredTx>({ it.relation != SemanticRelation.STRONG_MATCH }, { it.distanceMillis }))
            .firstOrNull()

        if (matchedTx != null) {
            val detail = matchedTx.tx.note.takeIf { it.isNotBlank() } ?: matchedTx.tx.categoryName
            return IncomingDeepLinkDecision.StageSuspectedDuplicate(
                matchedPending = null,
                matchedTransaction = matchedTx.tx,
                hint = "3 分钟内账本已有同金额记录（$detail），请核对是否重复",
            )
        }

        return IncomingDeepLinkDecision.StageClean
    }

    /**
     * Evaluates a user-initiated notification RemoteInput quick-reply entry.
     * - If an existing committed transaction matches within 3 minutes without semantic conflict,
     *   stages as suspected duplicate (strictly honoring ledger safety redlines).
     * - If no committed transaction matches, but one or more pending captures match within 3 minutes
     *   without semantic conflict, commits directly and dismisses the matching pending capture(s).
     */
    fun evaluateIncomingQuickReply(
        type: TransactionType,
        amountCents: Long,
        occurredAt: Long,
        note: String,
        categoryName: String?,
        pendingCandidates: List<DedupPendingCandidate>,
        transactionCandidates: List<DedupTransactionCandidate>,
    ): IncomingQuickReplyDecision {
        val incomingInterval = occurredAt..occurredAt

        val matchedTx = transactionCandidates
            .filter { it.type == type && it.amountCents == amountCents }
            .mapNotNull { tx ->
                val dist = intervalDistanceMillis(incomingInterval, transactionTimeInterval(tx))
                if (dist > STRICT_WINDOW_MILLIS) return@mapNotNull null
                val relation = evaluateSemanticRelation(
                    noteA = note,
                    categoryA = categoryName,
                    isBankA = false,
                    noteB = tx.note,
                    categoryB = tx.categoryName,
                    isBankB = tx.isBankAutoSource,
                )
                if (relation == SemanticRelation.CONFLICT_DISTINCT) return@mapNotNull null
                ScoredTx(tx, dist, relation)
            }
            .sortedWith(compareBy<ScoredTx>({ it.relation != SemanticRelation.STRONG_MATCH }, { it.distanceMillis }))
            .firstOrNull()

        if (matchedTx != null) {
            val detail = matchedTx.tx.note.takeIf { it.isNotBlank() } ?: matchedTx.tx.categoryName
            return IncomingQuickReplyDecision.StageSuspectedAgainstTransaction(
                transaction = matchedTx.tx,
                hint = "3 分钟内账本已有同金额记录（$detail），请核对是否重复",
            )
        }

        val matchingPending = pendingCandidates
            .filter { it.type == type && it.amountCents == amountCents }
            .mapNotNull { pending ->
                val dist = abs(occurredAt - pending.occurredAt)
                if (dist > STRICT_WINDOW_MILLIS) return@mapNotNull null
                val relation = evaluateSemanticRelation(
                    noteA = note,
                    categoryA = categoryName,
                    isBankA = false,
                    noteB = pending.note,
                    categoryB = pending.categoryName,
                    isBankB = pending.isBankAutoSource,
                )
                if (relation == SemanticRelation.CONFLICT_DISTINCT) return@mapNotNull null
                ScoredPending(pending, dist, relation)
            }
            .sortedWith(compareBy<ScoredPending>({ it.relation != SemanticRelation.STRONG_MATCH }, { it.distanceMillis }))

        if (matchingPending.isNotEmpty()) {
            // Reconcile the best matching pending capture (1-to-1) so a second distinct purchase isn't wiped
            return IncomingQuickReplyDecision.CommitAndDismissPending(listOf(matchingPending.first().pending.id))
        }

        return IncomingQuickReplyDecision.CommitClean
    }

    /**
     * Evaluates a batch of drafts (1 or multiple from AI screenshot/text or manual quick record)
     * against existing transactions and pending captures using greedy optimal 1-to-1 claiming.
     */
    fun matchDraftBatch(
        drafts: List<DedupDraftInput>,
        transactionCandidates: List<DedupTransactionCandidate>,
        pendingCandidates: List<DedupPendingCandidate>,
    ): Map<String, DraftDuplicateMatch> {
        if (drafts.isEmpty()) return emptyMap()
        val isMultiDraftBatch = drafts.size > 1

        // 1. Score all valid (draft, transaction) pairs and greedily claim 1-to-1
        val txEdges = mutableListOf<DraftTxEdge>()
        for (draft in drafts) {
            val draftInterval = draftTimeInterval(draft)
            for (tx in transactionCandidates) {
                if (tx.type != draft.type || tx.amountCents != draft.amountCents) continue
                val eval = evaluateDraftAgainstTransaction(draft, draftInterval, tx) ?: continue
                txEdges.add(
                    DraftTxEdge(
                        draft = draft,
                        tx = tx,
                        confidence = eval.confidence,
                        isWithinStrictWindow = eval.isWithinStrictWindow,
                        distanceMillis = eval.distanceMillis,
                        relation = eval.relation,
                    ),
                )
            }
        }
        txEdges.sortWith(
            compareBy<DraftTxEdge>(
                { it.confidence != DuplicateConfidence.HIGH },
                { it.relation != SemanticRelation.STRONG_MATCH },
                { !it.isWithinStrictWindow },
                { it.distanceMillis },
                { it.draft.key },
                { it.tx.id },
            ),
        )

        val claimedDraftTx = mutableMapOf<String, DraftTxEdge>()
        val claimedTxIds = mutableSetOf<Long>()
        for (edge in txEdges) {
            if (edge.draft.key in claimedDraftTx || edge.tx.id in claimedTxIds) continue
            claimedDraftTx[edge.draft.key] = edge
            claimedTxIds.add(edge.tx.id)
        }

        // 2. Score all valid (draft, pending) pairs and greedily claim 1-to-1
        val pendingEdges = mutableListOf<DraftPendingEdge>()
        for (draft in drafts) {
            val draftInterval = draftTimeInterval(draft)
            for (pending in pendingCandidates) {
                if (pending.type != draft.type || pending.amountCents != draft.amountCents) continue
                val eval = evaluateDraftAgainstPending(draft, draftInterval, pending) ?: continue
                pendingEdges.add(
                    DraftPendingEdge(
                        draft = draft,
                        pending = pending,
                        confidence = eval.confidence,
                        isWithinStrictWindow = eval.isWithinStrictWindow,
                        distanceMillis = eval.distanceMillis,
                        relation = eval.relation,
                    ),
                )
            }
        }
        pendingEdges.sortWith(
            compareBy<DraftPendingEdge>(
                { it.confidence != DuplicateConfidence.HIGH },
                { it.relation != SemanticRelation.STRONG_MATCH },
                { !it.isWithinStrictWindow },
                { it.distanceMillis },
                { it.draft.key },
                { it.pending.id },
            ),
        )

        val claimedDraftPending = mutableMapOf<String, DraftPendingEdge>()
        val claimedPendingIds = mutableSetOf<Long>()
        for (edge in pendingEdges) {
            if (edge.draft.key in claimedDraftPending || edge.pending.id in claimedPendingIds) continue
            claimedDraftPending[edge.draft.key] = edge
            claimedPendingIds.add(edge.pending.id)
        }

        // 3. Assemble final DraftDuplicateMatch per draft
        val result = LinkedHashMap<String, DraftDuplicateMatch>()
        for (draft in drafts) {
            val txEdge = claimedDraftTx[draft.key]
            val pendingEdge = claimedDraftPending[draft.key]
            if (txEdge == null && pendingEdge == null) continue

            if (txEdge != null) {
                val canEnrich = canEnrichExistingTransaction(
                    existing = txEdge.tx,
                    incomingNote = draft.note,
                    incomingCategoryName = draft.categoryName,
                    incomingHasTags = draft.hasTags,
                )
                val recommended = when {
                    txEdge.confidence == DuplicateConfidence.SUSPECTED -> DraftDuplicateResolution.CREATE_NEW
                    isMultiDraftBatch -> DraftDuplicateResolution.SKIP
                    canEnrich -> DraftDuplicateResolution.UPDATE_EXISTING
                    else -> DraftDuplicateResolution.SKIP
                }
                val summary = buildTxSummary(txEdge.tx, txEdge.confidence, canEnrich)
                result[draft.key] = DraftDuplicateMatch(
                    matchedTransaction = txEdge.tx,
                    matchedPending = pendingEdge?.pending,
                    confidence = txEdge.confidence,
                    isWithinStrictWindow = txEdge.isWithinStrictWindow,
                    canEnrichExisting = canEnrich,
                    recommendedResolution = recommended,
                    summaryText = summary,
                )
            } else if (pendingEdge != null) {
                val pending = pendingEdge.pending
                val notePart = pending.note.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                result[draft.key] = DraftDuplicateMatch(
                    matchedTransaction = null,
                    matchedPending = pending,
                    confidence = pendingEdge.confidence,
                    isWithinStrictWindow = pendingEdge.isWithinStrictWindow,
                    canEnrichExisting = false,
                    recommendedResolution = DraftDuplicateResolution.CREATE_NEW,
                    summaryText = "入账后将自动核销待确认通知（${pending.sourceAppLabel}$notePart）",
                )
            }
        }
        return result
    }

    private data class PairEvaluation(
        val confidence: DuplicateConfidence,
        val isWithinStrictWindow: Boolean,
        val distanceMillis: Long,
        val relation: SemanticRelation,
    )

    private fun evaluateDraftAgainstTransaction(
        draft: DedupDraftInput,
        draftInterval: LongRange,
        tx: DedupTransactionCandidate,
    ): PairEvaluation? {
        val relation = evaluateSemanticRelation(
            noteA = draft.note,
            categoryA = draft.categoryName,
            isBankA = false,
            noteB = tx.note,
            categoryB = tx.categoryName,
            isBankB = tx.isBankAutoSource,
        )
        if (relation == SemanticRelation.CONFLICT_DISTINCT) return null

        val txInterval = transactionTimeInterval(tx)
        val dist = intervalDistanceMillis(draftInterval, txInterval)
        val withinStrict = dist <= STRICT_WINDOW_MILLIS

        return when (draft.timePrecision) {
            DedupTimePrecision.EXACT_SECOND,
            DedupTimePrecision.MINUTE_ONLY,
            -> {
                when {
                    dist <= STRICT_WINDOW_MILLIS -> PairEvaluation(
                        confidence = DuplicateConfidence.HIGH,
                        isWithinStrictWindow = true,
                        distanceMillis = dist,
                        relation = relation,
                    )
                    dist <= DATE_ONLY_NEAR_WINDOW_MILLIS && relation == SemanticRelation.STRONG_MATCH -> PairEvaluation(
                        confidence = DuplicateConfidence.HIGH,
                        isWithinStrictWindow = false,
                        distanceMillis = dist,
                        relation = relation,
                    )
                    dist <= DATE_ONLY_NEAR_WINDOW_MILLIS -> PairEvaluation(
                        confidence = DuplicateConfidence.SUSPECTED,
                        isWithinStrictWindow = false,
                        distanceMillis = dist,
                        relation = relation,
                    )
                    else -> null
                }
            }
            DedupTimePrecision.DATE_ONLY -> {
                val allowedDateWindow = effectiveDateWindow(draft)
                if (intervalDistanceMillis(txInterval, allowedDateWindow) > 0L) {
                    return null
                }
                if (draft.isToday) {
                    when {
                        dist <= STRICT_WINDOW_MILLIS -> PairEvaluation(
                            confidence = DuplicateConfidence.HIGH,
                            isWithinStrictWindow = true,
                            distanceMillis = dist,
                            relation = relation,
                        )
                        dist <= DATE_ONLY_NEAR_WINDOW_MILLIS -> PairEvaluation(
                            confidence = DuplicateConfidence.HIGH,
                            isWithinStrictWindow = false,
                            distanceMillis = dist,
                            relation = relation,
                        )
                        // > 30 minutes on same day: ONLY positive text/merchant match is HIGH;
                        // generic bank records degrade to SUSPECTED so dinner never overwrites breakfast.
                        relation == SemanticRelation.STRONG_MATCH -> PairEvaluation(
                            confidence = DuplicateConfidence.HIGH,
                            isWithinStrictWindow = false,
                            distanceMillis = dist,
                            relation = relation,
                        )
                        else -> PairEvaluation(
                            confidence = DuplicateConfidence.SUSPECTED,
                            isWithinStrictWindow = false,
                            distanceMillis = dist,
                            relation = relation,
                        )
                    }
                } else {
                    val confidence = if (relation == SemanticRelation.STRONG_MATCH) {
                        DuplicateConfidence.HIGH
                    } else {
                        DuplicateConfidence.SUSPECTED
                    }
                    PairEvaluation(
                        confidence = confidence,
                        isWithinStrictWindow = false,
                        distanceMillis = dist,
                        relation = relation,
                    )
                }
            }
        }
    }

    private fun evaluateDraftAgainstPending(
        draft: DedupDraftInput,
        draftInterval: LongRange,
        pending: DedupPendingCandidate,
    ): PairEvaluation? {
        val relation = evaluateSemanticRelation(
            noteA = draft.note,
            categoryA = draft.categoryName,
            isBankA = false,
            noteB = pending.note,
            categoryB = pending.categoryName,
            isBankB = pending.isBankAutoSource,
        )
        if (relation == SemanticRelation.CONFLICT_DISTINCT) return null

        val pendingInterval = pending.occurredAt..pending.occurredAt
        val dist = intervalDistanceMillis(draftInterval, pendingInterval)
        val withinStrict = dist <= STRICT_WINDOW_MILLIS

        return when (draft.timePrecision) {
            DedupTimePrecision.EXACT_SECOND,
            DedupTimePrecision.MINUTE_ONLY,
            -> {
                when {
                    dist <= STRICT_WINDOW_MILLIS -> PairEvaluation(
                        confidence = DuplicateConfidence.HIGH,
                        isWithinStrictWindow = true,
                        distanceMillis = dist,
                        relation = relation,
                    )
                    dist <= DATE_ONLY_NEAR_WINDOW_MILLIS -> PairEvaluation(
                        confidence = if (relation == SemanticRelation.STRONG_MATCH) {
                            DuplicateConfidence.HIGH
                        } else {
                            DuplicateConfidence.SUSPECTED
                        },
                        isWithinStrictWindow = false,
                        distanceMillis = dist,
                        relation = relation,
                    )
                    else -> null
                }
            }
            DedupTimePrecision.DATE_ONLY -> {
                val allowedDateWindow = effectiveDateWindow(draft)
                if (intervalDistanceMillis(pendingInterval, allowedDateWindow) > 0L) {
                    return null
                }
                if (draft.isToday && dist <= DATE_ONLY_NEAR_WINDOW_MILLIS) {
                    PairEvaluation(
                        confidence = DuplicateConfidence.HIGH,
                        isWithinStrictWindow = withinStrict,
                        distanceMillis = dist,
                        relation = relation,
                    )
                } else if (relation == SemanticRelation.STRONG_MATCH) {
                    PairEvaluation(
                        confidence = DuplicateConfidence.HIGH,
                        isWithinStrictWindow = false,
                        distanceMillis = dist,
                        relation = relation,
                    )
                } else {
                    PairEvaluation(
                        confidence = DuplicateConfidence.SUSPECTED,
                        isWithinStrictWindow = false,
                        distanceMillis = dist,
                        relation = relation,
                    )
                }
            }
        }
    }

    private fun buildTxSummary(
        tx: DedupTransactionCandidate,
        confidence: DuplicateConfidence,
        canEnrich: Boolean,
    ): String {
        val desc = tx.note.takeIf { it.isNotBlank() } ?: tx.categoryName
        return when {
            confidence == DuplicateConfidence.HIGH && canEnrich ->
                "账本已有较简略记录（${tx.sourceLabel} · $desc），建议用此笔补全"
            confidence == DuplicateConfidence.HIGH ->
                "账本已有相同记录（${tx.sourceLabel} · $desc）"
            else ->
                "当日账本有同金额记录（${tx.sourceLabel} · $desc），请核对"
        }
    }

    private fun effectiveDateWindow(draft: DedupDraftInput): LongRange =
        draft.dateWindowMillis
            ?: ((draft.occurredAt - FALLBACK_DATE_WINDOW_HALF_MILLIS)..(draft.occurredAt + FALLBACK_DATE_WINDOW_HALF_MILLIS))

    internal fun extractCoreText(raw: String): String {
        var text = raw.trim().lowercase()
        if (text.isEmpty()) return ""
        text = PUNCTUATION_AND_SPACE_REGEX.replace(text, "")
        text = BANK_TAIL_NUMBER_REGEX.replace(text, "")
        for (token in GENERIC_TOKENS_BY_LENGTH) {
            if (text.contains(token)) {
                text = text.replace(token, "")
            }
        }
        return text.trim()
    }

    private fun isStrongTextOverlap(coreA: String, coreB: String): Boolean {
        if (coreA == coreB) return true
        val shorter = if (coreA.length <= coreB.length) coreA else coreB
        val longer = if (coreA.length <= coreB.length) coreB else coreA
        if (shorter.length >= 2 && longer.contains(shorter)) return true
        if (shorter.length < 2) return false

        // Longest common substring check: requires >=2 non-activity characters (e.g. "瑞幸" in "瑞幸咖啡" vs "瑞幸拿铁",
        // while rejecting generic suffix overlap like "咖啡" in "瑞幸咖啡" vs "星巴克咖啡").
        val lcs = longestCommonSubstring(shorter, longer)
        if (lcs.length >= 2 && lcs.length * 2 >= shorter.length && !isActivityOrPlatformTerm(lcs)) {
            return true
        }

        val bigramsA = bigrams(coreA)
        val bigramsB = bigrams(coreB)
        if (bigramsA.isEmpty() || bigramsB.isEmpty()) return false
        val intersectionCount = bigramsA.count { it in bigramsB && !isActivityOrPlatformTerm(it) }
        val minSize = minOf(bigramsA.size, bigramsB.size)
        return intersectionCount > 0 && intersectionCount * 2 >= minSize
    }

    private fun longestCommonSubstring(a: String, b: String): String {
        var bestLen = 0
        var bestEnd = 0
        val dp = IntArray(b.length + 1)
        for (i in 1..a.length) {
            var prev = 0
            for (j in 1..b.length) {
                val temp = dp[j]
                if (a[i - 1] == b[j - 1]) {
                    dp[j] = prev + 1
                    if (dp[j] > bestLen) {
                        bestLen = dp[j]
                        bestEnd = i
                    }
                } else {
                    dp[j] = 0
                }
                prev = temp
            }
        }
        return if (bestLen == 0) "" else a.substring(bestEnd - bestLen, bestEnd)
    }

    private fun bigrams(s: String): Set<String> {
        if (s.length < 2) return emptySet()
        val out = HashSet<String>(s.length - 1)
        for (i in 0 until s.length - 1) {
            out.add(s.substring(i, i + 2))
        }
        return out
    }

    private fun isActivityOrPlatformTerm(core: String): Boolean {
        if (core in ACTIVITY_OR_PLATFORM_TERMS) return true
        // Also treat short combinations like "外卖午饭" or generic venue suffixes like "咖啡店"/"奶茶馆"
        var stripped = core
        for (term in ACTIVITY_OR_PLATFORM_TERMS_BY_LENGTH) {
            if (stripped.contains(term)) {
                stripped = stripped.replace(term, "")
            }
        }
        if (stripped.isEmpty()) return true
        return stripped.length == 1 && stripped[0] in GENERIC_VENUE_SUFFIX_CHARS
    }

    private data class ScoredTx(
        val tx: DedupTransactionCandidate,
        val distanceMillis: Long,
        val relation: SemanticRelation,
    )

    private data class ScoredPending(
        val pending: DedupPendingCandidate,
        val distanceMillis: Long,
        val relation: SemanticRelation,
    )

    private data class DraftTxEdge(
        val draft: DedupDraftInput,
        val tx: DedupTransactionCandidate,
        val confidence: DuplicateConfidence,
        val isWithinStrictWindow: Boolean,
        val distanceMillis: Long,
        val relation: SemanticRelation,
    )

    private data class DraftPendingEdge(
        val draft: DedupDraftInput,
        val pending: DedupPendingCandidate,
        val confidence: DuplicateConfidence,
        val isWithinStrictWindow: Boolean,
        val distanceMillis: Long,
        val relation: SemanticRelation,
    )

    private val PUNCTUATION_AND_SPACE_REGEX = Regex("[\\s·•.,，。、!！?？:：;；()（）\\[\\]【】\\-_—/|]+")
    private val BANK_TAIL_NUMBER_REGEX = Regex("尾号\\d{2,6}")
    private val GENERIC_VENUE_SUFFIX_CHARS: Set<Char> = setOf('店', '馆', '厅', '坊', '吧', '铺', '站')

    private val GENERIC_TOKENS_BY_LENGTH: List<String> = listOf(
        "deeplink补录",
        "银行与短信支出",
        "银行与短信收款",
        "银行与短信",
        "银行卡消费",
        "银行卡支出",
        "银行卡入账",
        "微信支付支出",
        "微信支付收款",
        "支付宝支出",
        "支付宝收款",
        "云闪付支出",
        "云闪付收款",
        "通知栏速记",
        "招商银行",
        "工商银行",
        "建设银行",
        "农业银行",
        "交通银行",
        "平安银行",
        "中国银行",
        "兴业银行",
        "邮储银行",
        "中信银行",
        "光大银行",
        "广发银行",
        "浦发银行",
        "民生银行",
        "华夏银行",
        "微众银行",
        "网商银行",
        "北京银行",
        "宁波银行",
        "掌上生活",
        "工银e生活",
        "银行消费",
        "银行入账",
        "快捷支付",
        "扫码付款",
        "微信支付",
        "自动捕获",
        "手动记账",
        "deeplink",
        "支付宝",
        "云闪付",
        "银行卡",
        "储蓄卡",
        "信用卡",
        "微信",
        "银行",
        "短信",
        "消费",
        "支出",
        "付款",
        "支付",
        "收款",
        "入账",
        "退款",
        "转账",
        "补录",
        "记账",
        "账单",
        "订单",
        "其他",
    ).sortedByDescending { it.length }

    private val ACTIVITY_OR_PLATFORM_TERMS: Set<String> = setOf(
        "早饭", "早餐", "午饭", "午餐", "中饭", "晚饭", "晚餐", "夜宵", "宵夜",
        "吃饭", "聚餐", "外卖", "快餐", "点餐", "餐饮", "食堂",
        "咖啡", "奶茶", "饮品", "饮料", "水果", "零食", "买菜",
        "打车", "出行", "车费", "地铁", "公交", "停车", "停车费", "加油", "充电",
        "超市", "便利店", "购物", "网购", "日用", "电影", "娱乐",
        "美团", "饿了么", "京东", "淘宝", "拼多多", "抖音", "大众点评", "滴滴", "携程", "12306",
    )

    private val ACTIVITY_OR_PLATFORM_TERMS_BY_LENGTH: List<String> =
        ACTIVITY_OR_PLATFORM_TERMS.sortedByDescending { it.length }
}
