package com.finspark.app.domain.calculator

import com.finspark.app.domain.model.LedgerTransaction
import com.finspark.app.domain.model.TransactionType
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

data class DayLedgerGroup(
    val date: LocalDate,
    val expenseCents: Long,
    val incomeCents: Long,
    val transactions: List<LedgerTransaction>,
)

data class MonthLedgerSummary(
    val yearMonth: YearMonth,
    val totalExpenseCents: Long,
    val totalIncomeCents: Long,
    val balanceCents: Long,
    val dayGroups: List<DayLedgerGroup>,
    val dailyExpenseCents: Long = totalExpenseCents,
    val fixedExpenseCents: Long = 0L,
    val fixedIncomeCents: Long = 0L,
    val fixedTransactions: List<LedgerTransaction> = emptyList(),
)

object LedgerPeriodCalculator {

    fun buildMonthSummary(
        yearMonth: YearMonth,
        transactions: List<LedgerTransaction>,
        zoneId: ZoneId,
    ): MonthLedgerSummary {
        var totalExpense = 0L
        var totalIncome = 0L
        var dailyExpense = 0L
        var fixedExpense = 0L
        var fixedIncome = 0L

        val (startInclusive, endExclusive) = LedgerDateTimeHelper.monthRangeMillis(yearMonth, zoneId)
        val grouped = LinkedHashMap<LocalDate, MutableList<LedgerTransaction>>()
        val fixedList = mutableListOf<LedgerTransaction>()
        val sorted = transactions
            .filter { it.occurredAt in startInclusive until endExclusive }
            .sortedWith(
                compareByDescending<LedgerTransaction> { it.occurredAt }
                    .thenByDescending { it.id },
            )

        for (tx in sorted) {
            when (tx.type) {
                TransactionType.EXPENSE -> totalExpense += tx.amountCents
                TransactionType.INCOME -> totalIncome += tx.amountCents
            }
            if (tx.isPeriodicFixed) {
                fixedList.add(tx)
                when (tx.type) {
                    TransactionType.EXPENSE -> fixedExpense += tx.amountCents
                    TransactionType.INCOME -> fixedIncome += tx.amountCents
                }
            } else {
                if (tx.type == TransactionType.EXPENSE) {
                    dailyExpense += tx.amountCents
                }
                val date = LedgerDateTimeHelper.epochMillisToLocalDate(tx.occurredAt, zoneId)
                grouped.getOrPut(date) { mutableListOf() }.add(tx)
            }
        }

        val dayGroups = grouped.entries
            .sortedByDescending { it.key }
            .map { (date, dayTxs) ->
                var dayExpense = 0L
                var dayIncome = 0L
                for (tx in dayTxs) {
                    when (tx.type) {
                        TransactionType.EXPENSE -> dayExpense += tx.amountCents
                        TransactionType.INCOME -> dayIncome += tx.amountCents
                    }
                }
                DayLedgerGroup(
                    date = date,
                    expenseCents = dayExpense,
                    incomeCents = dayIncome,
                    transactions = dayTxs,
                )
            }

        return MonthLedgerSummary(
            yearMonth = yearMonth,
            totalExpenseCents = totalExpense,
            totalIncomeCents = totalIncome,
            balanceCents = totalIncome - totalExpense,
            dayGroups = dayGroups,
            dailyExpenseCents = dailyExpense,
            fixedExpenseCents = fixedExpense,
            fixedIncomeCents = fixedIncome,
            fixedTransactions = fixedList,
        )
    }
}
