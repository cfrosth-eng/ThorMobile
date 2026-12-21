package com.example.thormobile.sharedui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
fun MonthlyExpensesScreen(
    dataSource: MonthlyExpensesDataSource,
    platformLabel: String,
    onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf(MonthlyExpensesSnapshot()) }
    var isSyncing by remember { mutableStateOf(true) }
    var selectedCategory by remember { mutableStateOf("ALL") }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var editingDraft by remember { mutableStateOf<ExpenseDraft?>(null) }
    var archiveTarget by remember { mutableStateOf<MonthlyExpenseItem?>(null) }
    var isMutating by remember { mutableStateOf(false) }

    fun refreshLive() {
        scope.launch {
            isSyncing = true
            snapshot = dataSource.fetchLive()
            isSyncing = false
        }
    }

    LaunchedEffect(Unit) {
        val cached = dataSource.loadCached()
        if (cached != null) snapshot = cached
        isSyncing = true
        snapshot = dataSource.fetchLive()
        isSyncing = false
    }

    val visibleItems = remember(snapshot.expenses, selectedCategory) {
        if (selectedCategory == "ALL") snapshot.expenses
        else snapshot.expenses.filter { it.category.equals(selectedCategory, ignoreCase = true) }
    }

    ThorNorseTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            ThorNorsePalette.ObsidianBg,
                            Color(0xFF0E1422),
                            ThorNorsePalette.ObsidianBg,
                        )
                    )
                )
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Surface(
                    color = ThorNorsePalette.ForgedIron,
                    border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f),
                            ) {
                                if (onBack != null) {
                                    OutlinedButton(
                                        onClick = onBack,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                        shape = RoundedCornerShape(8.dp),
                                    ) {
                                        Text("< BACK", color = ThorNorsePalette.FrostText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                    Spacer(Modifier.width(10.dp))
                                }
                                Column {
                                    Text(
                                        text = "MONTHLY BILLS & BURN RATE",
                                        color = ThorNorsePalette.GoldBright,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 16.sp,
                                        letterSpacing = 1.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = buildString {
                                            append(platformLabel)
                                            append("  |  ")
                                            append("${snapshot.activeCount} Active Bills")
                                            if (snapshot.fromOfflineCache) append("  |  OFFLINE CACHE")
                                        },
                                        color = ThorNorsePalette.MutedSteel,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (isSyncing || isMutating) {
                                    CircularProgressIndicator(
                                        color = ThorNorsePalette.GoldChiseled,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                OutlinedButton(
                                    onClick = { refreshLive() },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    border = BorderStroke(1.dp, ThorNorsePalette.BifrostCyan),
                                    shape = RoundedCornerShape(8.dp),
                                ) {
                                    Text("SYNC", color = ThorNorsePalette.BifrostCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                                Button(
                                    onClick = { editingDraft = ExpenseDraft() },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = ThorNorsePalette.GoldChiseled,
                                        contentColor = Color(0xFF0A0D14),
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    shape = RoundedCornerShape(8.dp),
                                ) {
                                    Text("+ BILL", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                                }
                            }
                        }
                    }
                }

                LazyColumn(
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            ExpenseKpiCard(
                                label = "MONTHLY BURN",
                                value = formatUsd(snapshot.monthlyBurnRateUsd),
                                accent = ThorNorsePalette.GoldChiseled,
                                sub = "normalized / mo",
                                modifier = Modifier.weight(1f),
                            )
                            ExpenseKpiCard(
                                label = "ANNUALIZED",
                                value = formatUsd(snapshot.annualProjectedUsd),
                                accent = ThorNorsePalette.BifrostCyan,
                                sub = "12-month run rate",
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            ExpenseKpiCard(
                                label = "AUTO-PAY / MO",
                                value = formatUsd(snapshot.autopayMonthlyUsd),
                                accent = ThorNorsePalette.EmeraldVerified,
                                sub = "automatic drafts",
                                modifier = Modifier.weight(1f),
                            )
                            ExpenseKpiCard(
                                label = "MANUAL PAY / MO",
                                value = formatUsd(snapshot.manualMonthlyUsd),
                                accent = ThorNorsePalette.AmberReopened,
                                sub = "needs Boss action",
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    if (snapshot.dueWithin3DaysCount > 0) {
                        item {
                            Surface(
                                color = Color(0xFF2B1219),
                                border = BorderStroke(1.dp, ThorNorsePalette.CrimsonAlert),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "ALERT: ${snapshot.dueWithin3DaysCount} unpaid bill(s) due within 3 days (${snapshot.dueWithin7DaysCount} within 7 days). Raven Sentinel checks hourly.",
                                    color = ThorNorsePalette.CrimsonAlert,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                )
                            }
                        }
                    }

                    val activeMsg = statusBanner ?: snapshot.errorMessage
                    if (!activeMsg.isNullOrBlank()) {
                        item {
                            Surface(
                                color = ThorNorsePalette.ForgedIronElevated,
                                border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = activeMsg,
                                    color = ThorNorsePalette.BifrostCyan,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }

                    item {
                        val catTotals = snapshot.categoryBreakdown.associate { it.category to it.monthlyUsd }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item {
                                CategoryPill(
                                    label = "ALL (${snapshot.activeCount})",
                                    selected = selectedCategory == "ALL",
                                    onClick = { selectedCategory = "ALL" },
                                )
                            }
                            items(EXPENSE_CATEGORIES) { cat ->
                                val tot = catTotals[cat]
                                val lbl = if (tot != null && tot > 0.0) {
                                    "${formatCategoryLabel(cat)} (${formatUsd(tot)})"
                                } else {
                                    formatCategoryLabel(cat)
                                }
                                CategoryPill(
                                    label = lbl,
                                    selected = selectedCategory.equals(cat, ignoreCase = true),
                                    onClick = { selectedCategory = cat },
                                )
                            }
                        }
                    }

                    if (visibleItems.isEmpty() && !isSyncing) {
                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = ThorNorsePalette.ForgedIron),
                                border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                                ) {
                                    Text(
                                        text = if (selectedCategory == "ALL") "No recurring bills logged yet." else "No bills in ${formatCategoryLabel(selectedCategory)}.",
                                        color = ThorNorsePalette.FrostText,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = "Tap + BILL above, or tell Thor by voice to add any monthly, quarterly, or annual recurring bill.",
                                        color = ThorNorsePalette.MutedSteel,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }
                    }

                    items(visibleItems, key = { it.id }) { item ->
                        ExpenseBillCard(
                            item = item,
                            busy = isMutating,
                            onMarkPaid = {
                                scope.launch {
                                    isMutating = true
                                    val r = dataSource.markPaid(item.id)
                                    statusBanner = if (r.isSuccess) "Marked '${item.name}' PAID for this month." else "Error: ${r.exceptionOrNull()?.message}"
                                    snapshot = dataSource.fetchLive()
                                    isMutating = false
                                }
                            },
                            onEdit = {
                                editingDraft = ExpenseDraft(
                                    id = item.id,
                                    name = item.name,
                                    amountUsd = item.amountUsd,
                                    category = item.category,
                                    cadence = item.cadence,
                                    billingDay = item.billingDay,
                                    paymentMethod = item.paymentMethod,
                                    autopay = item.autopay,
                                    notes = item.notes,
                                )
                            },
                            onArchive = { archiveTarget = item },
                        )
                    }

                    if (snapshot.updatedAtEt.isNotBlank()) {
                        item {
                            Text(
                                text = "Sovereign Postgres 17 synced: ${snapshot.updatedAtEt}",
                                color = ThorNorsePalette.MutedSteel,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(top = 6.dp, bottom = 18.dp),
                            )
                        }
                    }
                }
            }
        }

        val draft = editingDraft
        if (draft != null) {
            ExpenseEditDialog(
                initial = draft,
                busy = isMutating,
                onDismiss = { if (!isMutating) editingDraft = null },
                onSave = { updated ->
                    scope.launch {
                        isMutating = true
                        val r = dataSource.upsertExpense(updated)
                        if (r.isSuccess) {
                            statusBanner = "Saved '${updated.name}' (${formatUsd(updated.amountUsd)}) to Sovereign Postgres 17."
                            editingDraft = null
                            snapshot = dataSource.fetchLive()
                        } else {
                            statusBanner = "Save failed: ${r.exceptionOrNull()?.message}"
                        }
                        isMutating = false
                    }
                },
            )
        }

        val toArchive = archiveTarget
        if (toArchive != null) {
            AlertDialog(
                onDismissRequest = { if (!isMutating) archiveTarget = null },
                containerColor = ThorNorsePalette.ForgedIron,
                title = {
                    Text("Archive Recurring Bill?", color = ThorNorsePalette.GoldBright, fontWeight = FontWeight.Bold)
                },
                text = {
                    Text(
                        "Remove '${toArchive.name}' (${formatUsd(toArchive.amountUsd)}) from active monthly burn-rate tracking? History remains preserved in Postgres 17.",
                        color = ThorNorsePalette.FrostText,
                        fontSize = 13.sp,
                    )
                },
                confirmButton = {
                    Button(
                        enabled = !isMutating,
                        colors = ButtonDefaults.buttonColors(containerColor = ThorNorsePalette.CrimsonAlert, contentColor = Color.White),
                        onClick = {
                            scope.launch {
                                isMutating = true
                                val r = dataSource.archiveExpense(toArchive.id)
                                statusBanner = if (r.isSuccess) "Archived '${toArchive.name}'." else "Archive failed: ${r.exceptionOrNull()?.message}"
                                archiveTarget = null
                                snapshot = dataSource.fetchLive()
                                isMutating = false
                            }
                        },
                    ) { Text("ARCHIVE", fontWeight = FontWeight.Bold) }
                },
                dismissButton = {
                    OutlinedButton(enabled = !isMutating, onClick = { archiveTarget = null }) {
                        Text("CANCEL", color = ThorNorsePalette.MutedSteel)
                    }
                },
            )
        }
    }
}

@Composable
private fun ExpenseKpiCard(
    label: String,
    value: String,
    accent: Color,
    sub: String,
    modifier: Modifier = Modifier,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = ThorNorsePalette.ForgedIron),
        border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(label, color = ThorNorsePalette.MutedSteel, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
            Spacer(Modifier.height(3.dp))
            Text(value, color = accent, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, color = ThorNorsePalette.MutedSteel, fontSize = 10.sp)
        }
    }
}

@Composable
private fun CategoryPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (selected) ThorNorsePalette.GoldChiseled else ThorNorsePalette.ForgedIron,
        border = BorderStroke(1.dp, if (selected) ThorNorsePalette.GoldBright else ThorNorsePalette.BorderRunic),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            color = if (selected) Color(0xFF0A0D14) else ThorNorsePalette.FrostText,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun SmallBadge(text: String, bg: Color, fg: Color) {
    Surface(color = bg, shape = RoundedCornerShape(6.dp)) {
        Text(
            text = text,
            color = fg,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun ExpenseBillCard(
    item: MonthlyExpenseItem,
    busy: Boolean,
    onMarkPaid: () -> Unit,
    onEdit: () -> Unit,
    onArchive: () -> Unit,
) {
    val dueColor = when {
        item.paidThisMonth -> ThorNorsePalette.EmeraldVerified
        item.daysUntilDue <= 1 -> ThorNorsePalette.CrimsonAlert
        item.daysUntilDue <= 3 -> ThorNorsePalette.AmberReopened
        else -> ThorNorsePalette.BifrostCyan
    }
    val dueText = when {
        item.paidThisMonth -> "PAID (${item.lastPaidYm})"
        item.daysUntilDue == 0 -> "DUE TODAY"
        item.daysUntilDue == 1 -> "DUE TOMORROW"
        else -> "DUE IN ${item.daysUntilDue}d"
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = ThorNorsePalette.ForgedIron),
        border = BorderStroke(1.dp, if (!item.paidThisMonth && item.daysUntilDue <= 3) dueColor else ThorNorsePalette.BorderRunic),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(13.dp)) {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        color = ThorNorsePalette.FrostText,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 15.sp,
                    )
                    Spacer(Modifier.height(5.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SmallBadge(formatCategoryLabel(item.category).uppercase(), ThorNorsePalette.ForgedIronElevated, ThorNorsePalette.BifrostCyan)
                        SmallBadge(
                            if (item.autopay) "AUTO-PAY" else "MANUAL",
                            if (item.autopay) Color(0xFF0E2A22) else Color(0xFF2B210E),
                            if (item.autopay) ThorNorsePalette.EmeraldVerified else ThorNorsePalette.AmberReopened,
                        )
                        SmallBadge(dueText, Color(0xFF172033), dueColor)
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = formatUsd(item.amountUsd),
                        color = ThorNorsePalette.GoldBright,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 18.sp,
                    )
                    Text(
                        text = if (item.cadence == "monthly") "monthly" else "${item.cadence} (${formatUsd(item.monthlyEquivUsd)}/mo)",
                        color = ThorNorsePalette.MutedSteel,
                        fontSize = 11.sp,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(
                text = buildString {
                    append("Day ${item.billingDay}  |  Next due: ${item.nextDueDate}")
                    if (item.paymentMethod.isNotBlank()) append("  |  ${item.paymentMethod}")
                },
                color = ThorNorsePalette.MutedSteel,
                fontSize = 12.sp,
            )
            if (item.notes.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(item.notes, color = Color(0xFFCBD5E1), fontSize = 12.sp)
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = ThorNorsePalette.BorderRunic, thickness = 1.dp)
            Spacer(Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                if (!item.paidThisMonth) {
                    Button(
                        enabled = !busy,
                        onClick = onMarkPaid,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ThorNorsePalette.EmeraldVerified,
                            contentColor = Color(0xFF071B14),
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("MARK PAID", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
                OutlinedButton(
                    enabled = !busy,
                    onClick = onEdit,
                    border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text("EDIT", color = ThorNorsePalette.FrostText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.weight(1f))
                OutlinedButton(
                    enabled = !busy,
                    onClick = onArchive,
                    border = BorderStroke(1.dp, ThorNorsePalette.CrimsonAlert),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text("ARCHIVE", color = ThorNorsePalette.CrimsonAlert, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun ExpenseEditDialog(
    initial: ExpenseDraft,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (ExpenseDraft) -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var amountText by remember { mutableStateOf(if (initial.amountUsd > 0.0) initial.amountUsd.toString() else "") }
    var billingDayText by remember { mutableStateOf(initial.billingDay.toString()) }
    var category by remember { mutableStateOf(initial.category) }
    var cadence by remember { mutableStateOf(initial.cadence) }
    var paymentMethod by remember { mutableStateOf(initial.paymentMethod) }
    var autopay by remember { mutableStateOf(initial.autopay) }
    var notes by remember { mutableStateOf(initial.notes) }
    var localErr by remember { mutableStateOf<String?>(null) }

    val tfColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = ThorNorsePalette.GoldChiseled,
        unfocusedBorderColor = ThorNorsePalette.BorderRunic,
        focusedTextColor = ThorNorsePalette.FrostText,
        unfocusedTextColor = ThorNorsePalette.FrostText,
        focusedLabelColor = ThorNorsePalette.GoldBright,
        unfocusedLabelColor = ThorNorsePalette.MutedSteel,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ThorNorsePalette.ForgedIron,
        title = {
            Text(
                text = if (initial.id == null) "ADD RECURRING BILL" else "EDIT RECURRING BILL",
                color = ThorNorsePalette.GoldBright,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 16.sp,
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Bill Name (e.g. Netcup VPS, Lot Rent)") },
                    singleLine = true,
                    colors = tfColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = amountText,
                        onValueChange = { amountText = it },
                        label = { Text("Amount (USD)") },
                        singleLine = true,
                        colors = tfColors,
                        modifier = Modifier.weight(1.2f),
                    )
                    OutlinedTextField(
                        value = billingDayText,
                        onValueChange = { billingDayText = it },
                        label = { Text("Due Day (1-31)") },
                        singleLine = true,
                        colors = tfColors,
                        modifier = Modifier.weight(1f),
                    )
                }
                Text("Category", color = ThorNorsePalette.MutedSteel, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(EXPENSE_CATEGORIES) { c ->
                        CategoryPill(formatCategoryLabel(c), selected = category == c, onClick = { category = c })
                    }
                }
                Text("Cadence", color = ThorNorsePalette.MutedSteel, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(EXPENSE_CADENCES) { cd ->
                        CategoryPill(cd.uppercase(), selected = cadence == cd, onClick = { cadence = cd })
                    }
                }
                OutlinedTextField(
                    value = paymentMethod,
                    onValueChange = { paymentMethod = it },
                    label = { Text("Payment Method (Card / Bank)") },
                    singleLine = true,
                    colors = tfColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Auto-Pay Enabled", color = ThorNorsePalette.FrostText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Switch(
                        checked = autopay,
                        onCheckedChange = { autopay = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF0A0D14),
                            checkedTrackColor = ThorNorsePalette.EmeraldVerified,
                        ),
                    )
                }
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes (optional)") },
                    maxLines = 3,
                    colors = tfColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!localErr.isNullOrBlank()) {
                    Text(localErr!!, color = ThorNorsePalette.CrimsonAlert, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(containerColor = ThorNorsePalette.GoldChiseled, contentColor = Color(0xFF0A0D14)),
                onClick = {
                    val cleanName = name.trim()
                    val dollarStr = '$'.toString()
                    val amt = amountText.trim().replace(dollarStr, "").replace(",", "").toDoubleOrNull()
                    val bday = billingDayText.trim().toIntOrNull()?.coerceIn(1, 31) ?: 1
                    if (cleanName.isBlank()) {
                        localErr = "Bill name is required."
                        return@Button
                    }
                    if (amt == null || amt < 0.0) {
                        localErr = "Enter a valid dollar amount."
                        return@Button
                    }
                    onSave(
                        ExpenseDraft(
                            id = initial.id,
                            name = cleanName,
                            amountUsd = amt,
                            category = category,
                            cadence = cadence,
                            billingDay = bday,
                            paymentMethod = paymentMethod.trim(),
                            autopay = autopay,
                            notes = notes.trim(),
                        )
                    )
                },
            ) { Text("SAVE BILL", fontWeight = FontWeight.ExtraBold) }
        },
        dismissButton = {
            OutlinedButton(enabled = !busy, onClick = onDismiss) {
                Text("CANCEL", color = ThorNorsePalette.MutedSteel)
            }
        },
    )
}
