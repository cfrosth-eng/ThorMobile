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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun JukeboxiScreen(
    dataSource: JukeboxiDataSource,
    player: JukeboxiPlayerController,
    platformLabel: String,
    onBack: (() -> Unit)? = null,
    onOpenWebFallback: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf(JukeboxiSnapshot()) }
    var playback by remember { mutableStateOf(player.getState()) }
    var selectedTab by remember { mutableIntStateOf(0) } // 0=Radio, 1=Scanners, 2=LiveATC, 3=Vault
    var radioQuery by remember { mutableStateOf("") }
    var isSyncing by remember { mutableStateOf(true) }
    var voiceBanner by remember { mutableStateOf<String?>(null) }
    var lastHandledCmdId by remember { mutableStateOf("") }

    DisposableEffect(player) {
        val listener: (JukeboxiPlaybackState) -> Unit = { st -> playback = st }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    fun applyVoiceCmd(cmd: JukeboxiPendingCmd, snap: JukeboxiSnapshot) {
        if (cmd.cmdId.isBlank() || cmd.cmdId == lastHandledCmdId) return
        lastHandledCmdId = cmd.cmdId
        when (cmd.command.lowercase()) {
            "pause" -> {
                if (playback.isPlaying) player.togglePlayPause()
                voiceBanner = "Voice command: PAUSED"
            }
            "resume", "play" -> {
                if (!playback.isPlaying && playback.streamUrl.isNotBlank()) player.togglePlayPause()
                else if (snap.radioStations.isNotEmpty()) player.playItem(snap.radioStations.first(), snap.radioStations)
                voiceBanner = "Voice command: PLAY"
            }
            "stop" -> {
                player.stop()
                voiceBanner = "Voice command: STOPPED"
            }
            "next" -> {
                player.next()
                voiceBanner = "Voice command: NEXT"
            }
            "prev" -> {
                player.previous()
                voiceBanner = "Voice command: PREVIOUS"
            }
            "tune_radio" -> {
                if (cmd.url.isNotBlank()) {
                    val item = JukeboxiStation(
                        id = "voice_${cmd.cmdId}",
                        name = cmd.target.ifBlank { "Global Radio" },
                        subtitle = "Voice-Tuned HTTPS Stream",
                        badge = "VOICE",
                        url = cmd.url,
                        streamType = "direct_audio",
                    )
                    selectedTab = 0
                    player.playItem(item, listOf(item) + snap.radioStations)
                    voiceBanner = "Voice-tuned Radio: ${item.name}"
                }
            }
            "tune_scanner" -> {
                selectedTab = 1
                if (cmd.url.isNotBlank()) {
                    player.openExternalUrl(cmd.url, cmd.target.ifBlank { "Broadcastify Scanner" })
                    voiceBanner = "Voice-tuned Scanner: ${cmd.target}"
                }
            }
            "tune_atc" -> {
                selectedTab = 2
                if (cmd.url.isNotBlank()) {
                    player.openExternalUrl(cmd.url, cmd.target.ifBlank { "LiveATC Tower" })
                    voiceBanner = "Voice-tuned LiveATC: ${cmd.target}"
                }
            }
            "play_track" -> {
                selectedTab = 3
                val hit = snap.vaultTracks.firstOrNull {
                    it.id.equals(cmd.target, ignoreCase = true) ||
                        it.name.contains(cmd.target, ignoreCase = true)
                }
                if (hit != null) {
                    player.playItem(hit, snap.vaultTracks)
                    voiceBanner = "Voice-queued Vault track: ${hit.name}"
                }
            }
        }
    }

    fun fetchMatrix(query: String = radioQuery) {
        scope.launch {
            isSyncing = true
            val live = dataSource.fetchLive(query)
            snapshot = live
            // Record initial pending command ID on first load without auto-blasting old commands
            if (lastHandledCmdId.isBlank() && live.pendingCmd != null) {
                lastHandledCmdId = live.pendingCmd.cmdId
            }
            isSyncing = false
        }
    }

    LaunchedEffect(Unit) {
        val cached = dataSource.loadCached()
        if (cached != null) snapshot = cached
        isSyncing = true
        val live = dataSource.fetchLive("")
        snapshot = live
        if (live.pendingCmd != null) lastHandledCmdId = live.pendingCmd.cmdId
        isSyncing = false
    }

    // Live 4-second voice command bus poller
    LaunchedEffect(Unit) {
        while (true) {
            delay(4000L)
            val cmd = dataSource.pollPendingCommand()
            if (cmd != null && cmd.cmdId.isNotBlank() && cmd.cmdId != lastHandledCmdId) {
                applyVoiceCmd(cmd, snapshot)
            }
        }
    }

    val activeList = when (selectedTab) {
        0 -> snapshot.radioStations
        1 -> snapshot.scanners
        2 -> snapshot.atcFeeds
        else -> snapshot.vaultTracks
    }

    ThorNorseTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            ThorNorsePalette.ObsidianBg,
                            Color(0xFF101525),
                            ThorNorsePalette.ObsidianBg,
                        )
                    )
                )
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Surface(
                    color = ThorNorsePalette.ForgedIron,
                    border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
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
                                    text = "JUKEBOXI UNIVERSAL TUNER",
                                    color = ThorNorsePalette.GoldBright,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 16.sp,
                                    letterSpacing = 1.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "$platformLabel  |  MediaSession Car Controls  |  HTTPS Radio",
                                    color = ThorNorsePalette.MutedSteel,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (isSyncing) {
                                CircularProgressIndicator(
                                    color = ThorNorsePalette.GoldChiseled,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            if (onOpenWebFallback != null) {
                                OutlinedButton(
                                    onClick = onOpenWebFallback,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                    shape = RoundedCornerShape(8.dp),
                                ) {
                                    Text("WEB", color = ThorNorsePalette.MutedSteel, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            OutlinedButton(
                                onClick = { fetchMatrix(radioQuery) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                border = BorderStroke(1.dp, ThorNorsePalette.BifrostCyan),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Text("SYNC", color = ThorNorsePalette.BifrostCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                // Persistent Now Playing & Steering-Wheel Mirror Dock
                Surface(
                    color = Color(0xFF151C2E),
                    border = BorderStroke(1.dp, if (playback.isPlaying) ThorNorsePalette.GoldChiseled else ThorNorsePalette.BorderRunic),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = playback.title,
                                    color = ThorNorsePalette.FrostText,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = playback.subtitle,
                                    color = ThorNorsePalette.MutedSteel,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                color = if (playback.isPlaying) Color(0xFF0E2A22) else ThorNorsePalette.ForgedIronElevated,
                                shape = RoundedCornerShape(6.dp),
                            ) {
                                Text(
                                    text = if (playback.isBuffering) "BUFFERING" else if (playback.isPlaying) "LIVE AUDIO" else playback.sourceBadge,
                                    color = if (playback.isPlaying) ThorNorsePalette.EmeraldVerified else ThorNorsePalette.GoldChiseled,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                        if (playback.statusNote.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(playback.statusNote, color = ThorNorsePalette.BifrostCyan, fontSize = 11.sp, maxLines = 2)
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { player.previous() },
                                border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                shape = RoundedCornerShape(8.dp),
                            ) { Text("PREV", color = ThorNorsePalette.FrostText, fontSize = 11.sp, fontWeight = FontWeight.Bold) }

                            Button(
                                onClick = {
                                    if (playback.streamUrl.isBlank() && snapshot.radioStations.isNotEmpty()) {
                                        player.playItem(snapshot.radioStations.first(), snapshot.radioStations)
                                    } else {
                                        player.togglePlayPause()
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ThorNorsePalette.GoldChiseled,
                                    contentColor = Color(0xFF0A0D14),
                                ),
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = if (playback.isPlaying) "PAUSE" else "PLAY",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                )
                            }

                            OutlinedButton(
                                onClick = { player.next() },
                                border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                shape = RoundedCornerShape(8.dp),
                            ) { Text("NEXT", color = ThorNorsePalette.FrostText, fontSize = 11.sp, fontWeight = FontWeight.Bold) }

                            OutlinedButton(
                                onClick = { player.stop() },
                                border = BorderStroke(1.dp, ThorNorsePalette.CrimsonAlert),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                shape = RoundedCornerShape(8.dp),
                            ) { Text("STOP", color = ThorNorsePalette.CrimsonAlert, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                        }
                    }
                }

                // 4-Mode Tuner Tab Row
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val tabs = listOf(
                        0 to "GLOBAL RADIO (${snapshot.radioStations.size})",
                        1 to "SCANNERS (${snapshot.scanners.size})",
                        2 to "LIVEATC (${snapshot.atcFeeds.size})",
                        3 to "VAULT (${snapshot.vaultTracks.size})",
                    )
                    items(tabs) { (idx, label) ->
                        val sel = selectedTab == idx
                        Surface(
                            color = if (sel) ThorNorsePalette.GoldChiseled else ThorNorsePalette.ForgedIron,
                            border = BorderStroke(1.dp, if (sel) ThorNorsePalette.GoldBright else ThorNorsePalette.BorderRunic),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.clickable { selectedTab = idx },
                        ) {
                            Text(
                                text = label,
                                color = if (sel) Color(0xFF0A0D14) else ThorNorsePalette.FrostText,
                                fontSize = 11.sp,
                                fontWeight = if (sel) FontWeight.ExtraBold else FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            )
                        }
                    }
                }

                // Global Radio Search Bar (Tab 0)
                if (selectedTab == 0) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        OutlinedTextField(
                            value = radioQuery,
                            onValueChange = { radioQuery = it },
                            placeholder = { Text("Search genre, station, or country (classic rock, country, sweden)...", fontSize = 12.sp) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = ThorNorsePalette.GoldChiseled,
                                unfocusedBorderColor = ThorNorsePalette.BorderRunic,
                                focusedTextColor = ThorNorsePalette.FrostText,
                                unfocusedTextColor = ThorNorsePalette.FrostText,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = { fetchMatrix(radioQuery) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ThorNorsePalette.BifrostCyan,
                                contentColor = Color(0xFF06131A),
                            ),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text("TUNE", fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
                        }
                    }
                } else {
                    Spacer(Modifier.height(8.dp))
                }

                // Voice / Error Banner
                val banner = voiceBanner ?: snapshot.errorMessage
                if (!banner.isNullOrBlank()) {
                    Surface(
                        color = ThorNorsePalette.ForgedIronElevated,
                        border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = banner,
                            color = ThorNorsePalette.BifrostCyan,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }

                // Feed / Station / Track List
                LazyColumn(
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (activeList.isEmpty() && !isSyncing) {
                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = ThorNorsePalette.ForgedIron),
                                border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(20.dp)) {
                                    Text(
                                        text = if (selectedTab == 3) "Thor Music Vault is empty." else "No stations matched your filter.",
                                        color = ThorNorsePalette.FrostText,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = if (selectedTab == 3) {
                                            "Plug a USB drive into your Dell XPS and tell Thor to import your music, or tap WEB to upload MP3/FLAC tracks."
                                        } else {
                                            "Try searching 'classic rock', 'country', 'blues', or 'sweden' above."
                                        },
                                        color = ThorNorsePalette.MutedSteel,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }
                    }

                    items(activeList, key = { "${it.streamType}_${it.id}" }) { item ->
                        val isActive = playback.currentId == item.id && playback.isPlaying
                        val isWeb = item.streamType == "broadcastify_web" || item.streamType == "liveatc_web"
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = if (isActive) Color(0xFF1A2538) else ThorNorsePalette.ForgedIron
                            ),
                            border = BorderStroke(1.dp, if (isActive) ThorNorsePalette.GoldChiseled else ThorNorsePalette.BorderRunic),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth().clickable {
                                if (isWeb) player.openExternalUrl(item.url, item.name)
                                else player.playItem(item, activeList)
                            },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 11.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        color = if (isActive) ThorNorsePalette.GoldBright else ThorNorsePalette.FrostText,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = item.subtitle,
                                        color = ThorNorsePalette.MutedSteel,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                Surface(
                                    color = if (isActive) ThorNorsePalette.EmeraldVerified else ThorNorsePalette.ForgedIronElevated,
                                    shape = RoundedCornerShape(6.dp),
                                ) {
                                    Text(
                                        text = if (isActive) "PLAYING" else if (isWeb) "LISTEN >" else item.badge,
                                        color = if (isActive) Color(0xFF071B14) else ThorNorsePalette.BifrostCyan,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
