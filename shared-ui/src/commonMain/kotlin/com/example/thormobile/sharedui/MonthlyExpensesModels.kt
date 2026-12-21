package com.example.thormobile.sharedui

import kotlin.math.abs
import kotlin.math.round

data class MonthlyExpenseItem(
    val id: Int,
    val name: String,
    val category: String,
    val amountUsd: Double,
    val monthlyEquivUsd: Double,
    val cadence: String,
    val billingDay: Int,
    val paymentMethod: String,
    val autopay: Boolean,
    val notes: String,
    val lastPaidYm: String,
    val paidThisMonth: Boolean,
    val nextDueDate: String,
    val daysUntilDue: Int,
    val updatedAt: String,
)

data class ExpenseCategoryTotal(
    val category: String,
    val monthlyUsd: Double,
)

data class MonthlyExpensesSnapshot(
    val updatedAtEt: String = "",
    val activeCount: Int = 0,
    val monthlyBurnRateUsd: Double = 0.0,
    val annualProjectedUsd: Double = 0.0,
    val autopayMonthlyUsd: Double = 0.0,
    val manualMonthlyUsd: Double = 0.0,
    val dueWithin3DaysCount: Int = 0,
    val dueWithin7DaysCount: Int = 0,
    val categoryBreakdown: List<ExpenseCategoryTotal> = emptyList(),
    val expenses: List<MonthlyExpenseItem> = emptyList(),
    val fromOfflineCache: Boolean = false,
    val errorMessage: String? = null,
)

data class ExpenseDraft(
    val id: Int? = null,
    val name: String = "",
    val amountUsd: Double = 0.0,
    val category: String = "personal",
    val cadence: String = "monthly",
    val billingDay: Int = 1,
    val paymentMethod: String = "",
    val autopay: Boolean = false,
    val notes: String = "",
)

interface MonthlyExpensesDataSource {
    suspend fun loadCached(): MonthlyExpensesSnapshot?
    suspend fun fetchLive(): MonthlyExpensesSnapshot
    suspend fun upsertExpense(draft: ExpenseDraft): Result<Unit>
    suspend fun markPaid(expenseId: Int): Result<Unit>
    suspend fun archiveExpense(expenseId: Int): Result<Unit>
}

val EXPENSE_CATEGORIES = listOf(
    "household",
    "vehicle",
    "sovereign_server",
    "utilities",
    "insurance",
    "subscriptions",
    "personal",
    "business",
    "other",
)

val EXPENSE_CADENCES = listOf(
    "monthly",
    "weekly",
    "biweekly",
    "quarterly",
    "annual",
)

fun formatUsd(amount: Double): String {
    val cents = round(abs(amount) * 100.0).toLong()
    val whole = cents / 100L
    val frac = cents % 100L
    val wholeStr = whole.toString().reversed().chunked(3).joinToString(",").reversed()
    val fracStr = if (frac < 10L) "0$frac" else "$frac"
    val sign = if (amount < 0.0) "-" else ""
    val dollar = '$'
    return "$sign$dollar$wholeStr.$fracStr"
}

fun formatCategoryLabel(raw: String): String =
    raw.replace("_", " ").split(" ").filter { it.isNotBlank() }
        .joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
