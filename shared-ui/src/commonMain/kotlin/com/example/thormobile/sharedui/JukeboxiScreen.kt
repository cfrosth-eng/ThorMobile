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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
    onPickAudioFiles: (onPicked: (List<Pair<String, String>>) -> Unit) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf(JukeboxiSnapshot()) }
    var playback by remember { mutableStateOf(player.getState()) }

    // 7 Tabs: radio, scanners, atc, vault, discover, playlists, import
    var activeTab by remember { mutableStateOf("radio") }
    var expandedEq by remember { mutableStateOf(false) }
    var animPhase by remember { mutableFloatStateOf(0f) }
    var isBusy by remember { mutableStateOf(false) }
    var toastMsg by remember { mutableStateOf<String?>(null) }
    var lastHandledCmdId by remember { mutableStateOf("") }

    // Tab 1: Vault state
    var vaultQuery by remember { mutableStateOf("") }
    var vaultFilter by remember { mutableStateOf("all") } // all, liked, offline
    var addToPlaylistTrack by remember { mutableStateOf<JukeboxiStation?>(null) }
    var deleteTrackTarget by remember { mutableStateOf<JukeboxiStation?>(null) }

    // Tab 2: World Radio state
    var radioQuery by remember { mutableStateOf("") }

    // Tab 4: Custom ICAO ATC state
    var customIcao by remember { mutableStateOf("") }

    // Tab 5: Discover state
    var discoverQuery by remember { mutableStateOf("") }
    var discoverResult by remember { mutableStateOf(JukeboxiDiscoverResult()) }
    var discoverFilter by remember { mutableStateOf("all") } // all, artist, similar

    // Tab 6: Playlists state
    var newPlaylistName by remember { mutableStateOf("") }

    // Tab 7: XPS / Upload state
    var xpsFilter by remember { mutableStateOf("") }
    var xpsStatus by remember { mutableStateOf("Ready to detect external USB hard drives connected to your Dell XPS.") }

    DisposableEffect(player) {
        val listener: (JukeboxiPlaybackState) -> Unit = { st -> playback = st }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    // Smooth animation clock for 1950s neon pilasters & 28-bar live acoustic spectrum
    LaunchedEffect(playback.isPlaying) {
        while (true) {
            delay(if (playback.isPlaying) 65L else 180L)
            animPhase = (animPhase + 0.22f) % 628f
        }
    }

    fun fetchMatrix(rQuery: String = radioQuery) {
        scope.launch {
            isBusy = true
            val live = dataSource.fetchLive(rQuery)
            snapshot = live
            if (lastHandledCmdId.isBlank() && live.pendingCmd != null) {
                lastHandledCmdId = live.pendingCmd.cmdId
            }
            isBusy = false
        }
    }

    fun runDiscover(q: String) {
        val clean = q.trim()
        discoverQuery = clean
        scope.launch {
            isBusy = true
            toastMsg = "Searching catalog, similar artists & 30s previews for '${clean.ifBlank { "your taste" }}'..."
            val res = dataSource.discover(clean)
            discoverResult = res
            discoverFilter = "all"
            toastMsg = res.errorMessage ?: "Found ${res.tracks.size} tracks (${res.previewCount} with 30s previews)."
            isBusy = false
        }
    }

    fun playPreviewTrack(artist: String, title: String, album: String, rawPreviewUrl: String, allPreviews: List<JukeboxiStation>) {
        if (rawPreviewUrl.isBlank()) {
            toastMsg = "No 30s preview available for '$title'."
            return
        }
        val proxyUrl = dataSource.buildPreviewProxyUrl(rawPreviewUrl)
        val item = JukeboxiStation(
            id = "prev_${artist}_${title}".replace(" ", "_"),
            name = title,
            subtitle = listOfNotNull(artist.takeIf { it.isNotBlank() }, album.takeIf { it.isNotBlank() }).joinToString(" • "),
            badge = "30s PREVIEW",
            url = proxyUrl,
            streamType = "preview_audio",
            artist = artist,
            album = album,
            isPreview = true,
        )
        player.playItem(item, allPreviews.ifEmpty { listOf(item) })
    }

    fun applyVoiceCmd(cmd: JukeboxiPendingCmd, snap: JukeboxiSnapshot) {
        if (cmd.cmdId.isBlank() || cmd.cmdId == lastHandledCmdId) return
        lastHandledCmdId = cmd.cmdId
        when (cmd.command.lowercase()) {
            "pause" -> { if (playback.isPlaying) player.togglePlayPause(); toastMsg = "Voice: PAUSED" }
            "resume", "play" -> {
                if (!playback.isPlaying && playback.streamUrl.isNotBlank()) player.togglePlayPause()
                else if (snap.vaultTracks.isNotEmpty()) player.playItem(snap.vaultTracks.first(), snap.vaultTracks)
                else if (snap.radioStations.isNotEmpty()) player.playItem(snap.radioStations.first(), snap.radioStations)
                toastMsg = "Voice: PLAY"
            }
            "stop" -> { player.stop(); toastMsg = "Voice: STOPPED" }
            "next" -> { player.next(); toastMsg = "Voice: NEXT" }
            "prev" -> { player.previous(); toastMsg = "Voice: PREVIOUS" }
            "tune_radio" -> if (cmd.url.isNotBlank()) {
                val item = JukeboxiStation("voice_${cmd.cmdId}", cmd.target.ifBlank { "Global Radio" }, "Voice-Tuned HTTPS Stream", "VOICE", cmd.url, "direct_audio")
                activeTab = "radio"
                player.playItem(item, listOf(item) + snap.radioStations)
                toastMsg = "Voice tuned Radio: ${item.name}"
            }
            "tune_scanner" -> {
                activeTab = "scanners"
                if (cmd.url.isNotBlank()) player.openExternalUrl(cmd.url, cmd.target.ifBlank { "Broadcastify Scanner" })
                toastMsg = "Voice tuned Scanner: ${cmd.target}"
            }
            "tune_atc" -> {
                activeTab = "atc"
                if (cmd.url.isNotBlank()) player.openExternalUrl(cmd.url, cmd.target.ifBlank { "LiveATC Tower" })
                toastMsg = "Voice tuned LiveATC: ${cmd.target}"
            }
            "play_track" -> {
                activeTab = "vault"
                val hit = snap.vaultTracks.firstOrNull { it.id.equals(cmd.target, true) || it.name.contains(cmd.target, true) }
                if (hit != null) {
                    player.playItem(hit, snap.vaultTracks)
                    toastMsg = "Voice queued Vault: ${hit.name}"
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        dataSource.loadCached()?.let { snapshot = it }
        isBusy = true
        val live = dataSource.fetchLive("")
        snapshot = live
        if (live.pendingCmd != null) lastHandledCmdId = live.pendingCmd.cmdId
        if (live.vaultTracks.isNotEmpty()) activeTab = "vault"
        isBusy = false
    }

    // 4-second live voice command bus poller
    LaunchedEffect(Unit) {
        while (true) {
            delay(4000L)
            val cmd = dataSource.pollPendingCommand()
            if (cmd != null && cmd.cmdId.isNotBlank() && cmd.cmdId != lastHandledCmdId) {
                applyVoiceCmd(cmd, snapshot)
            }
        }
    }

    val ovalTabs = listOf(
        OvalSelectorTab("vault", "MY VAULT", "${snapshot.vaultTracks.size}", Jukeboxi50sPalette.WurlitzerAmber),
        OvalSelectorTab("radio", "WORLD RADIO", "${snapshot.radioStations.size}", Jukeboxi50sPalette.DinerTurquoise),
        OvalSelectorTab("scanners", "POLICE / EMS", "${snapshot.scanners.size}", Jukeboxi50sPalette.NeonRuby),
        OvalSelectorTab("atc", "FAA / ATC", "${snapshot.atcFeeds.size}", Jukeboxi50sPalette.CobaltIce),
        OvalSelectorTab("discover", "DISCOVER", if (discoverResult.tracks.isNotEmpty()) "${discoverResult.tracks.size}" else "", Jukeboxi50sPalette.NeonWarmGold),
        OvalSelectorTab("playlists", "PLAYLISTS", "${snapshot.playlists.size}", Jukeboxi50sPalette.OrchidNeon),
        OvalSelectorTab("import", "XPS / UPLOAD", "", Jukeboxi50sPalette.DinerTurquoise),
    )

    val tfColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Jukeboxi50sPalette.WurlitzerAmber,
        unfocusedBorderColor = Jukeboxi50sPalette.ChromeDark,
        focusedTextColor = Jukeboxi50sPalette.CreamIvory,
        unfocusedTextColor = Jukeboxi50sPalette.CreamIvory,
    )

    ThorNorseTheme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Jukeboxi50sPalette.CabinetDeep,
                            Color(0xFF170B13),
                            Jukeboxi50sPalette.CabinetDeep,
                        )
                    )
                )
        ) {
            // 1950s Illuminated Arch Marquee & Animated Neon Pilasters
            Jukeboxi50sArchHeader(
                platformLabel = platformLabel,
                vaultSummary = "${snapshot.vaultTracks.size} Vault • ${snapshot.radioStations.size} Radio • ${snapshot.scanners.size} Scanners",
                phase = animPhase,
                isPlaying = playback.isPlaying,
                aiDjOn = playback.aiDjOn,
                autoLevelOn = playback.autoLevelOn,
                onBack = onBack,
                onToggleAiDj = {
                    player.toggleAiDj()
                    toastMsg = if (!playback.aiDjOn) "Michael Caine AI DJ enabled for Vault tracks." else "AI DJ turned OFF."
                },
                onToggleAutoLevel = { player.toggleAutoLevel() },
                onSync = { fetchMatrix(radioQuery) },
            )

            // Scrollable Horizontal Oval "Eye-Opening" Jewel Selector Buttons
            OvalEyeOpeningSelectorRail(
                tabs = ovalTabs,
                selectedId = activeTab,
                onSelect = { activeTab = it },
            )

            // Main Scrollable Cabinet Deck
            LazyColumn(
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                // Live Neon Acoustic Spectrum & Collapsible 5-Band Hardware EQ
                item {
                    JukeboxiAcousticAndEqDeck(
                        isPlaying = playback.isPlaying,
                        phase = animPhase,
                        offlineCount = snapshot.offlineTrackIds.size,
                        eqBandsDb = playback.eqBandsDb,
                        activePreset = playback.activeEqPreset,
                        expandedEq = expandedEq,
                        onToggleEqExpand = { expandedEq = !expandedEq },
                        onApplyPreset = { p ->
                            player.applyEqPreset(p)
                            toastMsg = "Hardware EQ Preset: ${p.uppercase()}"
                        },
                        onBandChange = { idx, db -> player.setEqBand(idx, db) },
                    )
                }

                // Toast / Status Banner
                val banner = toastMsg ?: snapshot.errorMessage
                if (!banner.isNullOrBlank()) {
                    item {
                        Surface(
                            color = Color(0xFF23131D),
                            border = BorderStroke(1.dp, Jukeboxi50sPalette.WurlitzerAmber.copy(alpha = 0.6f)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 7.dp),
                            ) {
                                Text(banner, color = Jukeboxi50sPalette.CreamIvory, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                Text("OK", color = Jukeboxi50sPalette.WurlitzerAmber, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.clickable { toastMsg = null })
                            }
                        }
                    }
                }

                // ===========================================================
                // TAB 1: MY VAULT (SMART RADIO, ARTWORK, OFFLINE CACHE, LIKES)
                // ===========================================================
                if (activeTab == "vault") {
                    val filteredVault = snapshot.vaultTracks.filter { t ->
                        val qOk = vaultQuery.isBlank() || "${t.name} ${t.artist} ${t.album}".contains(vaultQuery.trim(), true)
                        val fOk = when (vaultFilter) {
                            "liked" -> t.id in snapshot.likedIds
                            "offline" -> t.id in snapshot.offlineTrackIds
                            else -> true
                        }
                        qOk && fOk
                    }

                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                item {
                                    RetroActionChip("SMART VAULT RADIO", Jukeboxi50sPalette.WurlitzerAmber, !isBusy) {
                                        scope.launch {
                                            isBusy = true
                                            dataSource.buildSmartVaultRadio(vaultQuery).onSuccess { qList ->
                                                if (qList.isNotEmpty()) {
                                                    player.playItem(qList.first(), qList)
                                                    toastMsg = "Smart Vault Radio spinning ${qList.size} tracks."
                                                } else {
                                                    toastMsg = "Add tracks to your Vault to spin Smart Radio."
                                                }
                                            }.onFailure { toastMsg = "Radio error: ${it.message}" }
                                            isBusy = false
                                        }
                                    }
                                }
                                item {
                                    RetroActionChip("FETCH COVER ART", Jukeboxi50sPalette.DinerTurquoise, !isBusy) {
                                        scope.launch {
                                            isBusy = true
                                            dataSource.enrichArtwork().onSuccess { toastMsg = it; fetchMatrix(radioQuery) }
                                                .onFailure { toastMsg = "Art error: ${it.message}" }
                                            isBusy = false
                                        }
                                    }
                                }
                                item {
                                    RetroActionChip("KEEP VISIBLE OFFLINE", Jukeboxi50sPalette.CobaltIce, !isBusy && filteredVault.isNotEmpty()) {
                                        scope.launch {
                                            isBusy = true
                                            toastMsg = "Caching ${filteredVault.size} track(s) for offline playback..."
                                            dataSource.cacheAllOffline(filteredVault).onSuccess { ids ->
                                                snapshot = snapshot.copy(offlineTrackIds = ids)
                                                toastMsg = "Offline Ready: ${ids.size} track(s) stored on device."
                                            }.onFailure { toastMsg = "Offline cache error: ${it.message}" }
                                            isBusy = false
                                        }
                                    }
                                }
                                item {
                                    RetroActionChip("RESCAN VAULT", Jukeboxi50sPalette.ChromeLight, !isBusy) {
                                        scope.launch {
                                            isBusy = true
                                            dataSource.rescanVault().onSuccess { toastMsg = it; fetchMatrix(radioQuery) }
                                                .onFailure { toastMsg = "Rescan error: ${it.message}" }
                                            isBusy = false
                                        }
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = vaultQuery,
                                onValueChange = { vaultQuery = it },
                                placeholder = { Text("Search artist, song, or album in Vault...", fontSize = 12.sp) },
                                singleLine = true,
                                colors = tfColors,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                listOf("all" to "All (${snapshot.vaultTracks.size})", "liked" to "Liked (${snapshot.likedIds.size})", "offline" to "Offline (${snapshot.offlineTrackIds.size})").forEach { (k, l) ->
                                    RetroFilterChip(l, vaultFilter == k) { vaultFilter = k }
                                }
                            }
                        }
                    }

                    if (filteredVault.isEmpty()) {
                        item {
                            EmptyCabinetCard(
                                title = "Your Sovereign Music Vault is Ready",
                                body = "Plug a USB drive into your Dell XPS in the XPS / UPLOAD tab, upload MP3/FLAC files directly, or spin World Radio & 30s Discovery Previews.",
                            )
                        }
                    }

                    items(filteredVault, key = { "v_${it.id}" }) { trk ->
                        val isPlayingThis = playback.currentId == trk.id && playback.isPlaying
                        val liked = trk.id in snapshot.likedIds
                        val offline = trk.id in snapshot.offlineTrackIds
                        CabinetTrackCard(
                            title = trk.name,
                            subtitle = trk.subtitle,
                            badge = if (offline) "OFFLINE" else "VAULT",
                            active = isPlayingThis,
                            onPlay = { player.playItem(trk, filteredVault) },
                            trailingActions = {
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    SmallRetroBtn(if (liked) "♥" else "♡", if (liked) Jukeboxi50sPalette.NeonRuby else Jukeboxi50sPalette.WarmMuted) {
                                        scope.launch {
                                            dataSource.toggleLike(trk.id).onSuccess { likes ->
                                                snapshot = snapshot.copy(likedIds = likes)
                                            }
                                        }
                                    }
                                    SmallRetroBtn(if (offline) "OFF✓" else "OFF", if (offline) Jukeboxi50sPalette.DinerTurquoise else Jukeboxi50sPalette.ChromeMid) {
                                        scope.launch {
                                            isBusy = true
                                            dataSource.toggleOfflineCache(trk).onSuccess { ids ->
                                                snapshot = snapshot.copy(offlineTrackIds = ids)
                                                toastMsg = if (trk.id in ids) "Cached '${trk.name}' offline." else "Removed offline copy."
                                            }.onFailure { toastMsg = "Cache error: ${it.message}" }
                                            isBusy = false
                                        }
                                    }
                                    SmallRetroBtn("+PL", Jukeboxi50sPalette.WurlitzerAmber) { addToPlaylistTrack = trk }
                                    SmallRetroBtn("DEL", Jukeboxi50sPalette.NeonCrimson) { deleteTrackTarget = trk }
                                }
                            },
                        )
                    }
                }

                // ===========================================================
                // TAB 2: WORLD RADIO (LIVE HTTPS RADIO BROWSER + PRESETS)
                // ===========================================================
                if (activeTab == "radio") {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                    value = radioQuery,
                                    onValueChange = { radioQuery = it },
                                    placeholder = { Text("Classic rock, country, jazz, Stockholm, Tokyo...", fontSize = 12.sp) },
                                    singleLine = true,
                                    colors = tfColors,
                                    modifier = Modifier.weight(1f),
                                )
                                Button(
                                    onClick = { fetchMatrix(radioQuery) },
                                    colors = ButtonDefaults.buttonColors(containerColor = Jukeboxi50sPalette.DinerTurquoise, contentColor = Color(0xFF06131A)),
                                    shape = RoundedCornerShape(10.dp),
                                ) { Text("TUNE", fontWeight = FontWeight.ExtraBold, fontSize = 12.sp) }
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("classic rock", "country", "blues", "sweden", "jazz", "80s", "ambient").forEach { preset ->
                                    item {
                                        RetroFilterChip(preset.uppercase(), radioQuery.equals(preset, true)) {
                                            radioQuery = preset
                                            fetchMatrix(preset)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    items(snapshot.radioStations, key = { "r_${it.id}" }) { st ->
                        CabinetTrackCard(
                            title = st.name,
                            subtitle = st.subtitle,
                            badge = st.badge,
                            active = playback.currentId == st.id && playback.isPlaying,
                            onPlay = { player.playItem(st, snapshot.radioStations) },
                        )
                    }
                }

                // ===========================================================
                // TAB 3: POLICE / EMS / FIRE / NOAA SCANNERS (BROADCASTIFY)
                // ===========================================================
                if (activeTab == "scanners") {
                    items(snapshot.scanners, key = { "s_${it.id}" }) { sc ->
                        CabinetTrackCard(
                            title = sc.name,
                            subtitle = "${sc.subtitle} • Broadcastify Live Feed",
                            badge = sc.badge,
                            active = false,
                            accentColor = Jukeboxi50sPalette.NeonRuby,
                            onPlay = { player.openExternalUrl(sc.url, sc.name) },
                        )
                    }
                }

                // ===========================================================
                // TAB 4: FAA / AIR TRAFFIC CONTROL (LIVEATC + CUSTOM ICAO)
                // ===========================================================
                if (activeTab == "atc") {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = customIcao,
                                onValueChange = { customIcao = it.uppercase().take(4) },
                                placeholder = { Text("Any 4-letter ICAO (e.g. KTYS, KDEN, EGLL)", fontSize = 12.sp) },
                                singleLine = true,
                                colors = tfColors,
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                enabled = customIcao.trim().length == 4,
                                onClick = {
                                    val code = customIcao.trim().uppercase()
                                    player.openExternalUrl("https://www.liveatc.net/search/?icao=$code", "$code LiveATC Tower")
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Jukeboxi50sPalette.CobaltIce, contentColor = Color(0xFF06131A)),
                                shape = RoundedCornerShape(10.dp),
                            ) { Text("TOWER", fontWeight = FontWeight.ExtraBold, fontSize = 11.sp) }
                        }
                    }
                    items(snapshot.atcFeeds, key = { "a_${it.id}" }) { atc ->
                        CabinetTrackCard(
                            title = atc.name,
                            subtitle = "${atc.subtitle} • LiveATC Audio",
                            badge = atc.badge,
                            active = false,
                            accentColor = Jukeboxi50sPalette.CobaltIce,
                            onPlay = { player.openExternalUrl(atc.url, atc.name) },
                        )
                    }
                }

                // ===========================================================
                // TAB 5: DISCOVER & 30-SECOND IN-APP PREVIEW SAMPLER RADIO
                // ===========================================================
                if (activeTab == "discover") {
                    val filteredDisc = discoverResult.tracks.filter { t ->
                        when (discoverFilter) {
                            "artist" -> !t.sourceKind.equals("similar", true)
                            "similar" -> t.sourceKind.equals("similar", true)
                            else -> true
                        }
                    }
                    val previewQueue = filteredDisc.filter { it.previewUrl.isNotBlank() }.map { t ->
                        JukeboxiStation(
                            id = "prev_${t.artist}_${t.title}".replace(" ", "_"),
                            name = t.title,
                            subtitle = listOfNotNull(t.artist.takeIf { it.isNotBlank() }, t.album.takeIf { it.isNotBlank() }).joinToString(" • "),
                            badge = "30s PREVIEW",
                            url = dataSource.buildPreviewProxyUrl(t.previewUrl),
                            streamType = "preview_audio",
                            artist = t.artist,
                            album = t.album,
                            isPreview = true,
                        )
                    }

                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                    value = discoverQuery,
                                    onValueChange = { discoverQuery = it },
                                    placeholder = { Text("Enter artist or song (ZZ Top, Dolly Parton...)", fontSize = 12.sp) },
                                    singleLine = true,
                                    colors = tfColors,
                                    modifier = Modifier.weight(1f),
                                )
                                Button(
                                    enabled = !isBusy,
                                    onClick = { runDiscover(discoverQuery) },
                                    colors = ButtonDefaults.buttonColors(containerColor = Jukeboxi50sPalette.WurlitzerAmber, contentColor = Color(0xFF0A0609)),
                                    shape = RoundedCornerShape(10.dp),
                                ) { Text("FIND", fontWeight = FontWeight.ExtraBold, fontSize = 12.sp) }
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("ZZ Top", "Chris Stapleton", "Dolly Parton", "Stevie Ray Vaughan", "Lynyrd Skynyrd").forEach { a ->
                                    item { RetroFilterChip(a, discoverQuery.equals(a, true)) { runDiscover(a) } }
                                }
                            }
                            if (discoverResult.similarArtists.isNotEmpty()) {
                                Text("SIMILAR ARTISTS:", color = Jukeboxi50sPalette.WurlitzerAmber, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(discoverResult.similarArtists) { sim ->
                                        RetroFilterChip(sim, false) { runDiscover(sim) }
                                    }
                                }
                            }
                            if (discoverResult.tracks.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    RetroFilterChip("All (${discoverResult.tracks.size})", discoverFilter == "all") { discoverFilter = "all" }
                                    RetroFilterChip("Artist", discoverFilter == "artist") { discoverFilter = "artist" }
                                    RetroFilterChip("Similar", discoverFilter == "similar") { discoverFilter = "similar" }
                                }
                                if (previewQueue.isNotEmpty()) {
                                    Button(
                                        onClick = {
                                            player.playItem(previewQueue.first(), previewQueue)
                                            toastMsg = "Spinning ${previewQueue.size}-track 30s Sampler Radio through Hardware EQ!"
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = Jukeboxi50sPalette.DinerTurquoise, contentColor = Color(0xFF06131A)),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) { Text("▶ PLAY 30s SAMPLER RADIO (${previewQueue.size} PREVIEWS)", fontWeight = FontWeight.ExtraBold, fontSize = 11.sp) }
                                }
                            }
                        }
                    }

                    if (filteredDisc.isEmpty()) {
                        item {
                            EmptyCabinetCard(
                                title = "Discover Similar Artists & 30s Previews",
                                body = "Tap any artist chip above or search any musician to sample instant 30-second previews routed straight through your 5-Band Impala EQ.",
                            )
                        }
                    }

                    items(filteredDisc) { dt ->
                        CabinetTrackCard(
                            title = dt.title,
                            subtitle = listOfNotNull(dt.artist.takeIf { it.isNotBlank() }, dt.album.takeIf { it.isNotBlank() }).joinToString(" • "),
                            badge = if (dt.previewUrl.isNotBlank()) "30s" else "META",
                            active = playback.title == dt.title && playback.isPlaying,
                            accentColor = Jukeboxi50sPalette.NeonWarmGold,
                            onPlay = { playPreviewTrack(dt.artist, dt.title, dt.album, dt.previewUrl, previewQueue) },
                            trailingActions = {
                                SmallRetroBtn("+WISH", Jukeboxi50sPalette.WurlitzerAmber) {
                                    scope.launch {
                                        dataSource.addWishlist(dt).onSuccess { wl ->
                                            snapshot = snapshot.copy(wishlist = wl)
                                            toastMsg = "Added '${dt.title}' to Discovery Wishlist."
                                        }.onFailure { toastMsg = "Wishlist error: ${it.message}" }
                                    }
                                }
                            },
                        )
                    }
                }

                // ===========================================================
                // TAB 6: PLAYLISTS & DISCOVERY WISHLIST
                // ===========================================================
                if (activeTab == "playlists") {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = newPlaylistName,
                                onValueChange = { newPlaylistName = it },
                                placeholder = { Text("New playlist name (e.g. Highway Cruising)...", fontSize = 12.sp) },
                                singleLine = true,
                                colors = tfColors,
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                enabled = newPlaylistName.trim().isNotBlank() && !isBusy,
                                onClick = {
                                    val nm = newPlaylistName.trim()
                                    scope.launch {
                                        isBusy = true
                                        dataSource.createPlaylist(nm).onSuccess { pls ->
                                            snapshot = snapshot.copy(playlists = pls)
                                            newPlaylistName = ""
                                            toastMsg = "Created playlist '$nm'."
                                        }.onFailure { toastMsg = "Playlist error: ${it.message}" }
                                        isBusy = false
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Jukeboxi50sPalette.OrchidNeon, contentColor = Color(0xFF0A0609)),
                                shape = RoundedCornerShape(10.dp),
                            ) { Text("+ CREATE", fontWeight = FontWeight.ExtraBold, fontSize = 11.sp) }
                        }
                    }

                    items(snapshot.playlists, key = { "pl_${it.id}" }) { pl ->
                        CabinetTrackCard(
                            title = pl.name,
                            subtitle = "${pl.trackIds.size} track(s) in playlist",
                            badge = "PLAYLIST",
                            active = false,
                            accentColor = Jukeboxi50sPalette.OrchidNeon,
                            onPlay = {
                                val tracks = pl.trackIds.mapNotNull { tid -> snapshot.vaultTracks.firstOrNull { it.id == tid } }
                                if (tracks.isNotEmpty()) {
                                    player.playItem(tracks.first(), tracks)
                                    toastMsg = "Spinning playlist '${pl.name}' (${tracks.size} tracks)."
                                } else {
                                    toastMsg = "Playlist '${pl.name}' has no Vault tracks yet."
                                }
                            },
                        )
                    }

                    item {
                        Text(
                            text = "DISCOVERY WISHLIST (${snapshot.wishlist.size})",
                            color = Jukeboxi50sPalette.WurlitzerAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }

                    if (snapshot.wishlist.isEmpty()) {
                        item {
                            EmptyCabinetCard("Wishlist is Empty", "Tap +WISH on any song in the Discover tab to queue tracks you want to add to your permanent Vault.")
                        }
                    }

                    items(snapshot.wishlist, key = { "wl_${it.id}" }) { w ->
                        CabinetTrackCard(
                            title = w.title,
                            subtitle = listOfNotNull(w.artist.takeIf { it.isNotBlank() }, w.album.takeIf { it.isNotBlank() }).joinToString(" • "),
                            badge = if (w.previewUrl.isNotBlank()) "30s" else "WISH",
                            active = playback.title == w.title && playback.isPlaying,
                            accentColor = Jukeboxi50sPalette.WurlitzerAmber,
                            onPlay = { playPreviewTrack(w.artist, w.title, w.album, w.previewUrl, emptyList()) },
                            trailingActions = {
                                SmallRetroBtn("REMOVE", Jukeboxi50sPalette.NeonCrimson) {
                                    scope.launch {
                                        dataSource.removeWishlist(w.id).onSuccess { wl ->
                                            snapshot = snapshot.copy(wishlist = wl)
                                            toastMsg = "Removed '${w.title}' from Wishlist."
                                        }
                                    }
                                }
                            },
                        )
                    }
                }

                // ===========================================================
                // TAB 7: DELL XPS EXTERNAL USB HARD DRIVE & DIRECT UPLOAD
                // ===========================================================
                if (activeTab == "import") {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Jukeboxi50sPalette.MahoganyCard),
                            border = BorderStroke(1.dp, Jukeboxi50sPalette.DinerTurquoise.copy(alpha = 0.5f)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(12.dp)) {
                                Text("EXTERNAL USB HARD DRIVE HOOKUP (DELL XPS -> VAULT)", color = Jukeboxi50sPalette.WurlitzerAmber, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                                Text(
                                    "Plug any USB hard drive into your Dell XPS and detect or transfer music directly into your deduplicated Sovereign Vault:",
                                    color = Jukeboxi50sPalette.WarmMuted,
                                    fontSize = 11.sp,
                                )
                                OutlinedTextField(
                                    value = xpsFilter,
                                    onValueChange = { xpsFilter = it },
                                    placeholder = { Text("Optional filter (e.g. ZZ Top, Rock, or leave blank for all)...", fontSize = 12.sp) },
                                    singleLine = true,
                                    colors = tfColors,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    OutlinedButton(
                                        enabled = !isBusy,
                                        onClick = {
                                            scope.launch {
                                                isBusy = true
                                                xpsStatus = "Scanning Dell XPS USB ports for external drives..."
                                                dataSource.scanXpsDrives().onSuccess { xpsStatus = it }
                                                    .onFailure { xpsStatus = "Drive scan note: ${it.message}" }
                                                isBusy = false
                                            }
                                        },
                                        border = BorderStroke(1.dp, Jukeboxi50sPalette.DinerTurquoise),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1f),
                                    ) { Text("1. DETECT USB DRIVES", color = Jukeboxi50sPalette.DinerTurquoise, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold) }

                                    Button(
                                        enabled = !isBusy,
                                        onClick = {
                                            scope.launch {
                                                isBusy = true
                                                xpsStatus = "Transferring & deduplicating music from external drive to Vault..."
                                                dataSource.importFromXpsDrive(xpsFilter).onSuccess {
                                                    xpsStatus = it
                                                    toastMsg = "External drive transfer complete!"
                                                    fetchMatrix(radioQuery)
                                                }.onFailure { xpsStatus = "Transfer note: ${it.message}" }
                                                isBusy = false
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = Jukeboxi50sPalette.WurlitzerAmber, contentColor = Color(0xFF0A0609)),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1f),
                                    ) { Text("2. TRANSFER TO VAULT", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold) }
                                }
                                Surface(
                                    color = Color(0xFF0B070E),
                                    border = BorderStroke(1.dp, Jukeboxi50sPalette.ChromeDark),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(xpsStatus, color = Jukeboxi50sPalette.CreamIvory, fontSize = 11.sp, modifier = Modifier.padding(10.dp))
                                }
                            }
                        }
                    }

                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Jukeboxi50sPalette.MahoganyCard),
                            border = BorderStroke(1.dp, Jukeboxi50sPalette.WurlitzerAmber.copy(alpha = 0.6f)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(14.dp)) {
                                Text("DIRECT AUDIO UPLOAD (MP3, FLAC, M4A, WAV, OGG, OPUS)", color = Jukeboxi50sPalette.WurlitzerAmber, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                                Text(
                                    "Pick one or more audio files from this device. Files are SHA-256 deduplicated, tagged, and synced across your phone and desktop.",
                                    color = Jukeboxi50sPalette.WarmMuted,
                                    fontSize = 11.sp,
                                )
                                Button(
                                    enabled = !isBusy,
                                    onClick = {
                                        onPickAudioFiles { picked ->
                                            if (picked.isNotEmpty()) {
                                                scope.launch {
                                                    isBusy = true
                                                    var okCount = 0
                                                    var lastMsg = ""
                                                    picked.forEach { (fname, b64) ->
                                                        toastMsg = "Uploading $fname..."
                                                        dataSource.uploadAudioBase64(fname, b64).onSuccess {
                                                            okCount++
                                                            lastMsg = it
                                                        }.onFailure { lastMsg = "Upload error ($fname): ${it.message}" }
                                                    }
                                                    toastMsg = if (okCount > 0) "Uploaded $okCount file(s). $lastMsg" else lastMsg
                                                    fetchMatrix(radioQuery)
                                                    isBusy = false
                                                }
                                            }
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = Jukeboxi50sPalette.WurlitzerAmber, contentColor = Color(0xFF0A0609)),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("SELECT AUDIO FILES TO UPLOAD", fontWeight = FontWeight.ExtraBold, fontSize = 12.sp) }
                            }
                        }
                    }
                }
            }

            // Sticky 1950s Chrome Player Dock
            Jukeboxi50sPlayerDock(
                playback = playback,
                onPrev = { player.previous() },
                onPlayPause = {
                    if (playback.streamUrl.isBlank()) {
                        if (snapshot.vaultTracks.isNotEmpty()) player.playItem(snapshot.vaultTracks.first(), snapshot.vaultTracks)
                        else if (snapshot.radioStations.isNotEmpty()) player.playItem(snapshot.radioStations.first(), snapshot.radioStations)
                    } else {
                        player.togglePlayPause()
                    }
                },
                onNext = { player.next() },
                onStop = { player.stop() },
                onToggleShuffle = { player.toggleShuffle() },
                onCycleRepeat = { player.cycleRepeat() },
                onSeekFraction = { player.seekToFraction(it) },
                onVolumeChange = { player.setVolume(it) },
            )
        }

        // Add Track to Playlist Picker Dialog
        val plTrack = addToPlaylistTrack
        if (plTrack != null) {
            AlertDialog(
                onDismissRequest = { addToPlaylistTrack = null },
                containerColor = Jukeboxi50sPalette.MahoganyCard,
                title = { Text("Add '${plTrack.name}' to Playlist", color = Jukeboxi50sPalette.WurlitzerAmber, fontWeight = FontWeight.ExtraBold) },
                text = {
                    if (snapshot.playlists.isEmpty()) {
                        Text("No playlists created yet. Create one in the Playlists tab first.", color = Jukeboxi50sPalette.CreamIvory, fontSize = 13.sp)
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            snapshot.playlists.forEach { pl ->
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            dataSource.addTrackToPlaylist(pl.id, plTrack.id).onSuccess { pls ->
                                                snapshot = snapshot.copy(playlists = pls)
                                                toastMsg = "Added '${plTrack.name}' to '${pl.name}'."
                                            }
                                            addToPlaylistTrack = null
                                        }
                                    },
                                    border = BorderStroke(1.dp, Jukeboxi50sPalette.OrchidNeon),
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("${pl.name} (${pl.trackIds.size})", color = Jukeboxi50sPalette.CreamIvory) }
                            }
                        }
                    }
                },
                confirmButton = {
                    OutlinedButton(onClick = { addToPlaylistTrack = null }) { Text("CLOSE", color = Jukeboxi50sPalette.WarmMuted) }
                },
            )
        }

        // Delete Vault Track Confirmation Dialog
        val delTrack = deleteTrackTarget
        if (delTrack != null) {
            AlertDialog(
                onDismissRequest = { deleteTrackTarget = null },
                containerColor = Jukeboxi50sPalette.MahoganyCard,
                title = { Text("Delete Track from Vault?", color = Jukeboxi50sPalette.NeonRuby, fontWeight = FontWeight.ExtraBold) },
                text = { Text("Remove '${delTrack.name}' permanently from your Sovereign Music Vault?", color = Jukeboxi50sPalette.CreamIvory, fontSize = 13.sp) },
                confirmButton = {
                    Button(
                        colors = ButtonDefaults.buttonColors(containerColor = Jukeboxi50sPalette.NeonCrimson, contentColor = Color.White),
                        onClick = {
                            scope.launch {
                                dataSource.deleteTrack(delTrack.id).onSuccess { toastMsg = it; fetchMatrix(radioQuery) }
                                deleteTrackTarget = null
                            }
                        },
                    ) { Text("DELETE", fontWeight = FontWeight.ExtraBold) }
                },
                dismissButton = {
                    OutlinedButton(onClick = { deleteTrackTarget = null }) { Text("CANCEL", color = Jukeboxi50sPalette.WarmMuted) }
                },
            )
        }
    }
}

@Composable
private fun CabinetTrackCard(
    title: String,
    subtitle: String,
    badge: String,
    active: Boolean,
    accentColor: Color = Jukeboxi50sPalette.DinerTurquoise,
    onPlay: () -> Unit,
    trailingActions: (@Composable () -> Unit)? = null,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (active) Color(0xFF2B1722) else Jukeboxi50sPalette.MahoganyCard,
        ),
        border = BorderStroke(
            width = if (active) 1.5.dp else 1.dp,
            color = if (active) Jukeboxi50sPalette.WurlitzerAmber else Jukeboxi50sPalette.ChromeDark,
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onPlay),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = if (active) Jukeboxi50sPalette.WurlitzerAmber else Jukeboxi50sPalette.CreamIvory,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        color = Jukeboxi50sPalette.WarmMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Surface(
                    color = if (active) Jukeboxi50sPalette.WurlitzerAmber else Color(0xFF261621),
                    border = BorderStroke(1.dp, if (active) Jukeboxi50sPalette.CreamIvory else accentColor.copy(alpha = 0.7f)),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(
                        text = if (active) "SPINNING" else badge,
                        color = if (active) Color(0xFF0A0609) else accentColor,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            if (trailingActions != null) {
                Spacer(Modifier.height(7.dp))
                trailingActions()
            }
        }
    }
}

@Composable
private fun RetroActionChip(label: String, accent: Color, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        enabled = enabled,
        onClick = onClick,
        border = BorderStroke(1.dp, accent),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        shape = RoundedCornerShape(14.dp),
    ) { Text(label, color = accent, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold) }
}

@Composable
private fun RetroFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (selected) Jukeboxi50sPalette.WurlitzerAmber else Color(0xFF23141D),
        border = BorderStroke(1.dp, if (selected) Jukeboxi50sPalette.CreamIvory else Jukeboxi50sPalette.ChromeDark),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            color = if (selected) Color(0xFF0A0609) else Jukeboxi50sPalette.CreamIvory,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun SmallRetroBtn(label: String, color: Color, onClick: () -> Unit) {
    Surface(
        color = Color(0xFF24151E),
        border = BorderStroke(1.dp, color.copy(alpha = 0.7f)),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(label, color = color, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
    }
}

@Composable
private fun EmptyCabinetCard(title: String, body: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Jukeboxi50sPalette.MahoganyCard),
        border = BorderStroke(1.dp, Jukeboxi50sPalette.ChromeDark),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(title, color = Jukeboxi50sPalette.WurlitzerAmber, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(Modifier.height(4.dp))
            Text(body, color = Jukeboxi50sPalette.WarmMuted, fontSize = 12.sp)
        }
    }
}
