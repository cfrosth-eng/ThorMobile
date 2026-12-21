package com.example.thormobile.sharedui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

class HttpCachedExpensesDataSource(
    private val baseUrl: String,
    private val sovereignToken: String,
    private val cacheFile: File,
) : MonthlyExpensesDataSource {

    override suspend fun loadCached(): MonthlyExpensesSnapshot? = withContext(Dispatchers.IO) {
        try {
            if (!cacheFile.exists()) return@withContext null
            parseSnapshot(cacheFile.readText(Charsets.UTF_8), fromCache = true)
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun fetchLive(): MonthlyExpensesSnapshot = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("/api/expenses?action=summary")
            if (code !in 200..299) {
                return@withContext MonthlyExpensesSnapshot(errorMessage = "HTTP $code from Sovereign VPS")
            }
            try {
                cacheFile.parentFile?.mkdirs()
                cacheFile.writeText(body, Charsets.UTF_8)
            } catch (_: Exception) {}
            parseSnapshot(body, fromCache = false)
        } catch (e: Exception) {
            val cached = try {
                if (cacheFile.exists()) parseSnapshot(cacheFile.readText(Charsets.UTF_8), fromCache = true) else null
            } catch (_: Exception) { null }
            cached?.copy(errorMessage = e.message ?: "Offline")
                ?: MonthlyExpensesSnapshot(errorMessage = e.message ?: "Network unreachable", fromOfflineCache = true)
        }
    }

    override suspend fun upsertExpense(draft: ExpenseDraft): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val params = buildList {
                add("action=${if (draft.id != null) "update" else "add"}")
                if (draft.id != null) add("id=${draft.id}")
                add("name=${enc(draft.name)}")
                add("amount_usd=${enc(draft.amountUsd.toString())}")
                add("category=${enc(draft.category)}")
                add("cadence=${enc(draft.cadence)}")
                add("billing_day=${draft.billingDay.coerceIn(1, 31)}")
                add("payment_method=${enc(draft.paymentMethod)}")
                add("autopay=${if (draft.autopay) "true" else "false"}")
                add("notes=${enc(draft.notes)}")
            }.joinToString("&")
            val (code, body) = httpGet("/api/expenses?$params")
            if (code !in 200..299) return@withContext Result.failure(IllegalStateException("HTTP $code"))
            val root = JSONObject(body)
            if (!root.optBoolean("ok", false)) {
                return@withContext Result.failure(IllegalStateException(root.optString("error", "Save failed")))
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun markPaid(expenseId: Int): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("/api/expenses?action=mark_paid&id=$expenseId")
            if (code !in 200..299) return@withContext Result.failure(IllegalStateException("HTTP $code"))
            val root = JSONObject(body)
            if (!root.optBoolean("ok", false)) {
                return@withContext Result.failure(IllegalStateException(root.optString("error", "Mark paid failed")))
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun archiveExpense(expenseId: Int): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val (code, body) = httpGet("/api/expenses?action=delete&id=$expenseId")
            if (code !in 200..299) return@withContext Result.failure(IllegalStateException("HTTP $code"))
            val root = JSONObject(body)
            if (!root.optBoolean("ok", false)) {
                return@withContext Result.failure(IllegalStateException(root.optString("error", "Archive failed")))
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

    private fun httpGet(pathAndQuery: String): Pair<Int, String> {
        val cleanBase = baseUrl.trimEnd('/')
        val conn = (URI("$cleanBase$pathAndQuery").toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("X-Thor-Key", sovereignToken)
            setRequestProperty("User-Agent", "ThorExpensesCompose/1.0")
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        conn.disconnect()
        return code to body
    }

    private fun parseSnapshot(raw: String, fromCache: Boolean): MonthlyExpensesSnapshot {
        val root = JSONObject(raw)
        val catsArr = root.optJSONArray("category_breakdown")
        val cats = buildList {
            if (catsArr != null) {
                for (i in 0 until catsArr.length()) {
                    val o = catsArr.optJSONObject(i) ?: continue
                    add(
                        ExpenseCategoryTotal(
                            category = o.optString("category", "other"),
                            monthlyUsd = o.optDouble("monthly_usd", 0.0),
                        )
                    )
                }
            }
        }
        val expArr = root.optJSONArray("expenses")
        val items = buildList {
            if (expArr != null) {
                for (i in 0 until expArr.length()) {
                    val o = expArr.optJSONObject(i) ?: continue
                    add(
                        MonthlyExpenseItem(
                            id = o.optInt("id", 0),
                            name = o.optString("name", ""),
                            category = o.optString("category", "personal"),
                            amountUsd = o.optDouble("amount_usd", 0.0),
                            monthlyEquivUsd = o.optDouble("monthly_equiv_usd", 0.0),
                            cadence = o.optString("cadence", "monthly"),
                            billingDay = o.optInt("billing_day", 1),
                            paymentMethod = o.optString("payment_method", ""),
                            autopay = o.optBoolean("autopay", false),
                            notes = o.optString("notes", ""),
                            lastPaidYm = o.optString("last_paid_ym", ""),
                            paidThisMonth = o.optBoolean("paid_this_month", false),
                            nextDueDate = o.optString("next_due_date", ""),
                            daysUntilDue = o.optInt("days_until_due", 0),
                            updatedAt = o.optString("updated_at", ""),
                        )
                    )
                }
            }
        }
        return MonthlyExpensesSnapshot(
            updatedAtEt = root.optString("updated_at_et", ""),
            activeCount = root.optInt("active_count", items.size),
            monthlyBurnRateUsd = root.optDouble("monthly_burn_rate_usd", 0.0),
            annualProjectedUsd = root.optDouble("annual_projected_usd", 0.0),
            autopayMonthlyUsd = root.optDouble("autopay_monthly_usd", 0.0),
            manualMonthlyUsd = root.optDouble("manual_monthly_usd", 0.0),
            dueWithin3DaysCount = root.optInt("due_within_3_days_count", 0),
            dueWithin7DaysCount = root.optInt("due_within_7_days_count", 0),
            categoryBreakdown = cats,
            expenses = items,
            fromOfflineCache = fromCache,
            errorMessage = if (root.optBoolean("ok", true)) null else root.optString("error", "Error"),
        )
    }
}
