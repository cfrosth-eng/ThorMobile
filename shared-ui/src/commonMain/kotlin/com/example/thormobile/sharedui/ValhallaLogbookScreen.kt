package com.example.thormobile.sharedui

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ValhallaLogbookScreen(
    dataSource: ValhallaDataSource,
    platformLabel: String,
    onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf(ValhallaLogbookSnapshot()) }
    var isSyncing by remember { mutableStateOf(true) }
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Completed Valhalla, 1 = Open Forge Queue
    var searchQuery by remember { mutableStateOf("") }
    var expandedKey by remember { mutableStateOf<String?>(null) }
    var toastText by remember { mutableStateOf<String?>(null) }

    fun triggerSync() {
        scope.launch {
            isSyncing = true
            val live = dataSource.fetchLive()
            if (live.errorMessage == null) {
                snapshot = live
            } else {
                snapshot = snapshot.copy(errorMessage = live.errorMessage)
            }
            isSyncing = false
        }
    }

    LaunchedEffect(Unit) {
        val cached = dataSource.loadCached()
        if (cached != null && (cached.completed.isNotEmpty() || cached.openQueue.isNotEmpty())) {
            snapshot = cached
        }
        triggerSync()
    }

    LaunchedEffect(toastText) {
        if (toastText != null) {
            delay(2200)
            toastText = null
        }
    }

    val q = searchQuery.trim().lowercase()
    val filteredCompleted = remember(snapshot.completed, q) {
        if (q.isEmpty()) snapshot.completed
        else snapshot.completed.filter {
            it.woId.lowercase().contains(q) ||
                it.title.lowercase().contains(q) ||
                it.commit.lowercase().contains(q) ||
                it.summary.lowercase().contains(q) ||
                it.filesTouched.lowercase().contains(q)
        }
    }
    val filteredOpen = remember(snapshot.openQueue, q) {
        if (q.isEmpty()) snapshot.openQueue
        else snapshot.openQueue.filter {
            it.woId.lowercase().contains(q) ||
                it.title.lowercase().contains(q) ||
                it.category.lowercase().contains(q) ||
                it.scope.lowercase().contains(q) ||
                it.targetFiles.lowercase().contains(q)
        }
    }

    ThorNorseTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF070A10), ThorNorsePalette.ObsidianBg, Color(0xFF0E1320))
                    )
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                // --- HEADER BAR ---
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        if (onBack != null) {
                            OutlinedButton(
                                onClick = onBack,
                                border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("←", color = ThorNorsePalette.GoldBright, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.width(10.dp))
                        }
                        Column {
                            Text(
                                text = "VALHALLA LOGBOOK",
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "Codebase Milestones & Active Work Orders  •  $platformLabel Native",
                                fontSize = 11.sp,
                                color = ThorNorsePalette.MutedSteel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Spacer(Modifier.width(8.dp))

                    Button(
                        onClick = { triggerSync() },
                        enabled = !isSyncing,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ThorNorsePalette.GoldChiseled,
                            contentColor = Color(0xFF0B0E14),
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        if (isSyncing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = Color(0xFF0B0E14),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Syncing", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        } else {
                            Text("↻ Sync", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // --- STATUS STRIP ---
                Surface(
                    color = ThorNorsePalette.ForgedIron,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        val badgeColor = when {
                            snapshot.errorMessage != null && snapshot.completed.isEmpty() -> ThorNorsePalette.CrimsonAlert
                            snapshot.fromOfflineCache -> ThorNorsePalette.AmberReopened
                            else -> ThorNorsePalette.EmeraldVerified
                        }
                        val badgeText = when {
                            isSyncing && snapshot.completed.isEmpty() -> "CONNECTING..."
                            snapshot.fromOfflineCache -> "OFFLINE CACHE"
                            else -> "LIVE VPS SYNCED"
                        }
                        StatusPill(text = badgeText, color = badgeColor)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (snapshot.updatedAtEt.isNotBlank()) "Updated ${snapshot.updatedAtEt}" else "api.thegodofthunder.com",
                            fontSize = 11.sp,
                            color = ThorNorsePalette.MutedSteel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                if (!snapshot.errorMessage.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Sync note: ${snapshot.errorMessage} (showing cached records if available)",
                        fontSize = 11.sp,
                        color = ThorNorsePalette.AmberReopened,
                    )
                }

                Spacer(Modifier.height(10.dp))

                // --- SEARCH BAR ---
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = {
                        Text(
                            "Search WO-348, commit hash, file, or keyword...",
                            color = ThorNorsePalette.MutedSteel,
                            fontSize = 13.sp,
                        )
                    },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            Text(
                                "✕",
                                color = ThorNorsePalette.GoldBright,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clickable { searchQuery = "" }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    } else null,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ThorNorsePalette.GoldChiseled,
                        unfocusedBorderColor = ThorNorsePalette.BorderRunic,
                        focusedContainerColor = ThorNorsePalette.ForgedIron,
                        unfocusedContainerColor = ThorNorsePalette.ForgedIron,
                        focusedTextColor = ThorNorsePalette.FrostText,
                        unfocusedTextColor = ThorNorsePalette.FrostText,
                    ),
                    shape = RoundedCornerShape(12.dp),
                )

                Spacer(Modifier.height(10.dp))

                // --- 2-TAB SWITCHER ---
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TabPillButton(
                        title = "Valhalla Completed (${filteredCompleted.size})",
                        selected = selectedTab == 0,
                        accent = ThorNorsePalette.GoldChiseled,
                        modifier = Modifier.weight(1f),
                        onClick = { selectedTab = 0 },
                    )
                    TabPillButton(
                        title = "Active Queue (${filteredOpen.size})",
                        selected = selectedTab == 1,
                        accent = ThorNorsePalette.BifrostCyan,
                        modifier = Modifier.weight(1f),
                        onClick = { selectedTab = 1 },
                    )
                }

                Spacer(Modifier.height(10.dp))

                // --- SCROLLABLE CONTENT ---
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    if (selectedTab == 0) {
                        if (filteredCompleted.isEmpty() && !isSyncing) {
                            item {
                                EmptyStateCard("No completed Valhalla milestones matched your search.")
                            }
                        } else {
                            itemsIndexed(
                                items = filteredCompleted,
                                key = { idx, item -> "c_${idx}_${item.woId}_${item.timestamp}" },
                            ) { idx, entry ->
                                val key = "c_${idx}_${entry.woId}_${entry.timestamp}"
                                CompletedEntryCard(
                                    entry = entry,
                                    expanded = expandedKey == key,
                                    onToggle = { expandedKey = if (expandedKey == key) null else key },
                                    onCopyRestore = { cmd ->
                                        dataSource.copyToClipboard("Restore ${entry.woId}", cmd)
                                        toastText = "Copied restore command for ${entry.woId}"
                                    },
                                )
                            }
                        }
                    } else {
                        if (filteredOpen.isEmpty() && !isSyncing) {
                            item {
                                EmptyStateCard("No active Nidavellir Work Orders matched your search.")
                            }
                        } else {
                            itemsIndexed(
                                items = filteredOpen,
                                key = { idx, item -> "o_${idx}_${item.woId}" },
                            ) { idx, wo ->
                                val key = "o_${idx}_${wo.woId}"
                                OpenWorkOrderCard(
                                    wo = wo,
                                    expanded = expandedKey == key,
                                    onToggle = { expandedKey = if (expandedKey == key) null else key },
                                )
                            }
                        }
                    }
                }
            }

            if (toastText != null) {
                Surface(
                    color = ThorNorsePalette.GoldChiseled,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 20.dp),
                ) {
                    Text(
                        text = toastText ?: "",
                        color = Color(0xFF0B0E14),
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusPill(text: String, color: Color) {
    Surface(
        color = color.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.7f)),
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun TabPillButton(
    title: String,
    selected: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        color = if (selected) accent.copy(alpha = 0.18f) else ThorNorsePalette.ForgedIron,
        border = BorderStroke(1.dp, if (selected) accent else ThorNorsePalette.BorderRunic),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
        ) {
            Text(
                text = title,
                color = if (selected) accent else ThorNorsePalette.MutedSteel,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CompletedEntryCard(
    entry: ValhallaEntry,
    expanded: Boolean,
    onToggle: () -> Unit,
    onCopyRestore: (String) -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = ThorNorsePalette.ForgedIron),
        border = BorderStroke(
            1.dp,
            if (expanded) ThorNorsePalette.GoldChiseled else ThorNorsePalette.BorderRunic,
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    StatusPill(text = entry.woId, color = ThorNorsePalette.GoldChiseled)
                    if (entry.commit.isNotBlank()) {
                        StatusPill(text = entry.commit, color = ThorNorsePalette.BifrostCyan)
                    }
                    if (entry.verification.contains("5/5")) {
                        StatusPill(text = "5/5 PASS", color = ThorNorsePalette.EmeraldVerified)
                    }
                }
                Text(
                    text = if (expanded) "▾" else "▸",
                    color = ThorNorsePalette.GoldBright,
                    fontWeight = FontWeight.Bold,
                )
            }

            Spacer(Modifier.height(6.dp))
            Text(
                text = entry.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = if (expanded) 4 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry.timestamp.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = entry.timestamp + if (entry.source.isNotBlank()) "  •  ${entry.source}" else "",
                    fontSize = 11.sp,
                    color = ThorNorsePalette.MutedSteel,
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    HorizontalDivider(color = ThorNorsePalette.BorderRunic)
                    Spacer(Modifier.height(8.dp))
                    if (entry.summary.isNotBlank()) {
                        DetailSection("Summary", entry.summary)
                    }
                    if (entry.verification.isNotBlank()) {
                        DetailSection("Verification", entry.verification, ThorNorsePalette.EmeraldVerified)
                    }
                    if (entry.filesTouched.isNotBlank()) {
                        DetailSection("Files Touched", entry.filesTouched, ThorNorsePalette.MutedSteel)
                    }
                    if (entry.restoreCmd.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        val cleanCmd = entry.restoreCmd.substringAfter("`", entry.restoreCmd).substringBefore("`")
                        OutlinedButton(
                            onClick = { onCopyRestore(cleanCmd) },
                            border = BorderStroke(1.dp, ThorNorsePalette.BifrostCyan),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = "Copy 1-Command Restore",
                                color = ThorNorsePalette.BifrostCyan,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OpenWorkOrderCard(
    wo: NidavellirWorkOrder,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = ThorNorsePalette.ForgedIron),
        border = BorderStroke(
            1.dp,
            if (wo.reopened) ThorNorsePalette.AmberReopened else ThorNorsePalette.BorderRunic,
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    StatusPill(text = wo.woId, color = ThorNorsePalette.BifrostCyan)
                    if (wo.reopened) {
                        StatusPill(text = "REOPENED", color = ThorNorsePalette.AmberReopened)
                    } else {
                        StatusPill(text = "OPEN", color = ThorNorsePalette.GoldChiseled)
                    }
                }
                Text(
                    text = if (expanded) "▾" else "▸",
                    color = ThorNorsePalette.BifrostCyan,
                    fontWeight = FontWeight.Bold,
                )
            }

            Spacer(Modifier.height(6.dp))
            Text(
                text = wo.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = if (expanded) 4 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (wo.category.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(text = wo.category, fontSize = 11.sp, color = ThorNorsePalette.MutedSteel)
            }

            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    HorizontalDivider(color = ThorNorsePalette.BorderRunic)
                    Spacer(Modifier.height(8.dp))
                    if (wo.scope.isNotBlank()) {
                        DetailSection("Scope", wo.scope)
                    }
                    if (wo.targetFiles.isNotBlank()) {
                        DetailSection("Target Files", wo.targetFiles, ThorNorsePalette.MutedSteel)
                    }
                    if (wo.notes.isNotEmpty()) {
                        DetailSection("Notes", wo.notes.joinToString("\n• ", prefix = "• "), ThorNorsePalette.AmberReopened)
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailSection(label: String, value: String, valueColor: Color = ThorNorsePalette.FrostText) {
    Text(
        text = label.uppercase(),
        fontSize = 10.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        color = ThorNorsePalette.GoldChiseled,
    )
    Spacer(Modifier.height(2.dp))
    Text(text = value, fontSize = 12.sp, lineHeight = 18.sp, color = valueColor)
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun EmptyStateCard(message: String) {
    Surface(
        color = ThorNorsePalette.ForgedIron,
        border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = message,
            color = ThorNorsePalette.MutedSteel,
            fontSize = 13.sp,
            modifier = Modifier.padding(20.dp),
        )
    }
}
