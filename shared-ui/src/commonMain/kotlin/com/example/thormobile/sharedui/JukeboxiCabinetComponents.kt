package com.example.thormobile.sharedui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.sin

object Jukeboxi50sPalette {
    val CabinetDeep = Color(0xFF0E090D)
    val MahoganyMid = Color(0xFF241118)
    val MahoganyCard = Color(0xFF1A1016)
    val ChromeLight = Color(0xFFF1F5F9)
    val ChromeMid = Color(0xFF94A3B8)
    val ChromeDark = Color(0xFF334155)
    val WurlitzerAmber = Color(0xFFFBBF24)
    val NeonWarmGold = Color(0xFFF59E0B)
    val NeonRuby = Color(0xFFFB7185)
    val NeonCrimson = Color(0xFFE11D48)
    val DinerTurquoise = Color(0xFF2DD4BF)
    val CobaltIce = Color(0xFF38BDF8)
    val OrchidNeon = Color(0xFFC084FC)
    val CreamIvory = Color(0xFFFEF3C7)
    val WarmMuted = Color(0xFFD6C4B8)
}

data class OvalSelectorTab(
    val id: String,
    val label: String,
    val countText: String,
    val glowColor: Color,
)

@Composable
fun Jukeboxi50sArchHeader(
    platformLabel: String,
    vaultSummary: String,
    phase: Float,
    isPlaying: Boolean,
    aiDjOn: Boolean,
    autoLevelOn: Boolean,
    onBack: (() -> Unit)?,
    onToggleAiDj: () -> Unit,
    onToggleAutoLevel: () -> Unit,
    onSync: () -> Unit,
) {
    val chromeBrush = Brush.horizontalGradient(
        listOf(
            Jukeboxi50sPalette.ChromeDark,
            Jukeboxi50sPalette.ChromeLight,
            Jukeboxi50sPalette.WurlitzerAmber,
            Jukeboxi50sPalette.ChromeLight,
            Jukeboxi50sPalette.ChromeDark,
        )
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xFF2B121A),
                        Color(0xFF170B12),
                        Jukeboxi50sPalette.CabinetDeep,
                    )
                )
            )
    ) {
        // Left & Right 1950s Illuminated Neon Pilaster Tubes (Animated Light-Chase)
        Canvas(modifier = Modifier.matchParentSize()) {
            val tubeW = 6.dp.toPx()
            val segs = 12
            val segH = size.height / segs.toFloat()
            val palette = listOf(
                Jukeboxi50sPalette.WurlitzerAmber,
                Jukeboxi50sPalette.NeonRuby,
                Jukeboxi50sPalette.DinerTurquoise,
                Jukeboxi50sPalette.NeonWarmGold,
            )
            for (i in 0 until segs) {
                val wave = 0.55f + 0.45f * sin(phase * 1.4f + i * 0.65f)
                val col = palette[(i + (phase * 0.5f).toInt()) % palette.size].copy(alpha = if (isPlaying) wave else 0.55f)
                val y = i * segH
                drawRoundRect(col, Offset(2f, y + 1f), Size(tubeW, segH - 2f), CornerRadius(6f, 6f))
                drawRoundRect(col, Offset(size.width - tubeW - 2f, y + 1f), Size(tubeW, segH - 2f), CornerRadius(6f, 6f))
            }
            // Top Chrome Arch Accent Line
            drawLine(
                brush = chromeBrush,
                start = Offset(tubeW + 8f, 3.dp.toPx()),
                end = Offset(size.width - tubeW - 8f, 3.dp.toPx()),
                strokeWidth = 3.dp.toPx(),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (onBack != null) {
                    OutlinedButton(
                        onClick = onBack,
                        border = BorderStroke(1.dp, Jukeboxi50sPalette.ChromeMid),
                        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 3.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) { Text("< BACK", color = Jukeboxi50sPalette.CreamIvory, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold) }
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                ) {
                    Text(
                        text = "♪  JUKEBOXI  ♪",
                        color = Jukeboxi50sPalette.WurlitzerAmber,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 20.sp,
                        letterSpacing = 3.sp,
                        maxLines = 1,
                    )
                    Text(
                        text = "1950s CLASSIC CHROME • WORLD RADIO • SCANNERS • LIVEATC",
                        color = Jukeboxi50sPalette.DinerTurquoise,
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.sp,
                        letterSpacing = 0.8.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(
                    onClick = onSync,
                    border = BorderStroke(1.dp, Jukeboxi50sPalette.DinerTurquoise),
                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 3.dp),
                    shape = RoundedCornerShape(16.dp),
                ) { Text("SYNC", color = Jukeboxi50sPalette.DinerTurquoise, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold) }
            }

            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "$vaultSummary • $platformLabel",
                    color = Jukeboxi50sPalette.WarmMuted,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NeonTogglePill(
                        label = if (aiDjOn) "AI DJ (CAINE): ON" else "AI DJ: OFF",
                        active = aiDjOn,
                        activeColor = Jukeboxi50sPalette.WurlitzerAmber,
                        onClick = onToggleAiDj,
                    )
                    NeonTogglePill(
                        label = if (autoLevelOn) "AUTO-LVL: ON" else "AUTO-LVL: OFF",
                        active = autoLevelOn,
                        activeColor = Jukeboxi50sPalette.DinerTurquoise,
                        onClick = onToggleAutoLevel,
                    )
                }
            }
        }
    }
}

@Composable
private fun NeonTogglePill(label: String, active: Boolean, activeColor: Color, onClick: () -> Unit) {
    Surface(
        color = if (active) activeColor.copy(alpha = 0.22f) else Color(0xFF1A1219),
        border = BorderStroke(1.dp, if (active) activeColor else Jukeboxi50sPalette.ChromeDark),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            color = if (active) activeColor else Jukeboxi50sPalette.WarmMuted,
            fontSize = 9.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

/**
 * Scrollable Horizontal Oval "Eye-Opening" Glass Jewel Selector Rail
 * Almond/eye-shaped chrome-rimmed retro buttons with backlit glow & glass specular highlight.
 */
@Composable
fun OvalEyeOpeningSelectorRail(
    tabs: List<OvalSelectorTab>,
    selectedId: String,
    onSelect: (String) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF1A0F15), Color(0xFF110A10))
                )
            )
            .padding(vertical = 8.dp),
    ) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            items(tabs, key = { it.id }) { tab ->
                val selected = tab.id == selectedId
                OvalEyeJewelButton(
                    label = tab.label,
                    countText = tab.countText,
                    glowColor = tab.glowColor,
                    selected = selected,
                    onClick = { onSelect(tab.id) },
                )
            }
        }
    }
}

@Composable
private fun OvalEyeJewelButton(
    label: String,
    countText: String,
    glowColor: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .height(44.dp)
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick),
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val pad = 2.dp.toPx()

            // Almond / Eye-Opening Lens Silhouette (pointed smooth oval curves)
            val eyePath = Path().apply {
                moveTo(pad, h / 2f)
                cubicTo(w * 0.16f, pad, w * 0.84f, pad, w - pad, h / 2f)
                cubicTo(w * 0.84f, h - pad, w * 0.16f, h - pad, pad, h / 2f)
                close()
            }

            // Backlit Jewel Fill
            drawPath(
                path = eyePath,
                brush = Brush.verticalGradient(
                    if (selected) {
                        listOf(
                            glowColor.copy(alpha = 0.88f),
                            glowColor.copy(alpha = 0.42f),
                            Color(0xFF180C14),
                        )
                    } else {
                        listOf(
                            Color(0xFF2B1C25),
                            Color(0xFF1A1118),
                            Color(0xFF120B11),
                        )
                    }
                ),
            )

            // Top Glass Specular Glare Arc (gives the glossy 1950s illuminated jewel depth)
            val glarePath = Path().apply {
                moveTo(w * 0.18f, h * 0.36f)
                cubicTo(w * 0.34f, h * 0.14f, w * 0.66f, h * 0.14f, w * 0.82f, h * 0.36f)
            }
            drawPath(
                path = glarePath,
                color = Color.White.copy(alpha = if (selected) 0.48f else 0.18f),
                style = Stroke(width = 1.6.dp.toPx()),
            )

            // Outer Polished Chrome Bezel Ring
            drawPath(
                path = eyePath,
                brush = Brush.horizontalGradient(
                    if (selected) {
                        listOf(
                            Jukeboxi50sPalette.ChromeLight,
                            glowColor,
                            Jukeboxi50sPalette.ChromeLight,
                        )
                    } else {
                        listOf(
                            Jukeboxi50sPalette.ChromeDark,
                            Jukeboxi50sPalette.ChromeMid,
                            Jukeboxi50sPalette.ChromeDark,
                        )
                    }
                ),
                style = Stroke(width = if (selected) 2.2.dp.toPx() else 1.4.dp.toPx()),
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
        ) {
            Text(
                text = label,
                color = if (selected) Color(0xFF0A0609) else Jukeboxi50sPalette.CreamIvory,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.5.sp,
                maxLines = 1,
            )
            if (countText.isNotBlank()) {
                Text(
                    text = countText,
                    color = if (selected) Color(0xFF1D0D14) else glowColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun JukeboxiAcousticAndEqDeck(
    isPlaying: Boolean,
    phase: Float,
    offlineCount: Int,
    eqBandsDb: List<Int>,
    activePreset: String,
    expandedEq: Boolean,
    onToggleEqExpand: () -> Unit,
    onApplyPreset: (String) -> Unit,
    onBandChange: (Int, Int) -> Unit,
) {
    Surface(
        color = Jukeboxi50sPalette.MahoganyCard,
        border = BorderStroke(1.dp, Jukeboxi50sPalette.WurlitzerAmber.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(11.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "LIVE NEON ACOUSTIC SPECTRUM",
                    color = Jukeboxi50sPalette.WurlitzerAmber,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Offline: $offlineCount",
                        color = Jukeboxi50sPalette.DinerTurquoise,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Surface(
                        color = Color(0xFF261620),
                        border = BorderStroke(1.dp, Jukeboxi50sPalette.ChromeMid),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.clickable(onClick = onToggleEqExpand),
                    ) {
                        Text(
                            text = if (expandedEq) "HIDE 5-BAND EQ ▲" else "5-BAND EQ (${activePreset.uppercase()}) ▼",
                            color = Jukeboxi50sPalette.CreamIvory,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // 28-Bar 1950s Neon Acoustic Spectrum with Art Deco Chrome Grille Overlay
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(66.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Color(0xFF0A060C))
                    .padding(horizontal = 6.dp, vertical = 5.dp),
            ) {
                val bars = 28
                val gap = 3.dp.toPx()
                val barW = ((size.width - gap * (bars - 1)) / bars).coerceAtLeast(2f)
                val h = size.height
                val eqShape = eqBandsDb.ifEmpty { listOf(0, 0, 0, 0, 0) }

                for (i in 0 until bars) {
                    val eqIdx = ((i * eqShape.size) / bars).coerceIn(0, eqShape.lastIndex)
                    val eqBoost = 1.0f + (eqShape[eqIdx] / 24.0f)
                    val rawAmp = if (isPlaying) {
                        val w1 = abs(sin(phase * 1.9f + i * 0.42f))
                        val w2 = abs(sin(phase * 3.1f - i * 0.27f))
                        (0.18f + (w1 * 0.55f + w2 * 0.30f) * eqBoost).coerceIn(0.12f, 0.98f)
                    } else {
                        (0.08f + 0.06f * abs(sin(phase * 0.6f + i * 0.35f))).coerceIn(0.06f, 0.18f)
                    }
                    val bh = h * rawAmp
                    val x = i * (barW + gap)
                    val y = h - bh
                    val barBrush = Brush.verticalGradient(
                        listOf(
                            Jukeboxi50sPalette.NeonRuby,
                            Jukeboxi50sPalette.WurlitzerAmber,
                            Jukeboxi50sPalette.DinerTurquoise,
                        ),
                        startY = 0f,
                        endY = h,
                    )
                    drawRoundRect(barBrush, Offset(x, y), Size(barW, bh), CornerRadius(3f, 3f))
                    // Glowing Peak-Hold Cap
                    val capY = (y - 3.dp.toPx()).coerceAtLeast(0f)
                    drawRect(Jukeboxi50sPalette.ChromeLight.copy(alpha = if (isPlaying) 0.9f else 0.35f), Offset(x, capY), Size(barW, 2.dp.toPx()))
                }
                // Subtle Art Deco horizontal chrome speaker grille ribs
                for (rib in 1..2) {
                    val ry = h * (rib / 3f)
                    drawLine(Jukeboxi50sPalette.ChromeMid.copy(alpha = 0.14f), Offset(0f, ry), Offset(size.width, ry), strokeWidth = 1f)
                }
            }

            // 5-Band Hardware DSP Equalizer & Presets
            if (expandedEq) {
                Spacer(Modifier.height(10.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val presets = listOf("impala" to "Impala Cabin", "rock" to "ZZ Rock", "bass" to "Bass", "flat" to "Flat")
                    presets.forEach { (key, lbl) ->
                        val sel = activePreset.equals(key, ignoreCase = true)
                        Surface(
                            color = if (sel) Jukeboxi50sPalette.WurlitzerAmber else Color(0xFF241620),
                            border = BorderStroke(1.dp, if (sel) Jukeboxi50sPalette.CreamIvory else Jukeboxi50sPalette.ChromeDark),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).clickable { onApplyPreset(key) },
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 5.dp, horizontal = 4.dp)) {
                                Text(
                                    text = lbl,
                                    color = if (sel) Color(0xFF0A0609) else Jukeboxi50sPalette.CreamIvory,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                JUKEBOXI_EQ_LABELS.forEachIndexed { idx, hzLabel ->
                    val db = eqBandsDb.getOrElse(idx) { 0 }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().height(30.dp),
                    ) {
                        Text(
                            text = hzLabel,
                            color = Jukeboxi50sPalette.DinerTurquoise,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.width(42.dp),
                        )
                        Slider(
                            value = db.toFloat(),
                            onValueChange = { onBandChange(idx, it.toInt()) },
                            valueRange = -10f..10f,
                            steps = 19,
                            colors = SliderDefaults.colors(
                                thumbColor = Jukeboxi50sPalette.WurlitzerAmber,
                                activeTrackColor = Jukeboxi50sPalette.DinerTurquoise,
                                inactiveTrackColor = Jukeboxi50sPalette.ChromeDark,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${if (db > 0) "+" else ""}${db}dB",
                            color = Jukeboxi50sPalette.CreamIvory,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.width(38.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun Jukeboxi50sPlayerDock(
    playback: JukeboxiPlaybackState,
    onPrev: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onStop: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSeekFraction: (Float) -> Unit,
    onVolumeChange: (Float) -> Unit,
) {
    Surface(
        color = Color(0xFF170D14),
        border = BorderStroke(
            width = 1.5.dp,
            color = if (playback.isPlaying) Jukeboxi50sPalette.WurlitzerAmber else Jukeboxi50sPalette.ChromeDark,
        ),
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
            // Track Title + Status Badge
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = playback.title,
                            color = Jukeboxi50sPalette.CreamIvory,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (playback.isPreview) {
                            Surface(color = Jukeboxi50sPalette.NeonCrimson, shape = RoundedCornerShape(6.dp)) {
                                Text("30s", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
                            }
                        }
                    }
                    Text(
                        text = playback.statusNote.ifBlank { playback.subtitle },
                        color = if (playback.statusNote.isNotBlank()) Jukeboxi50sPalette.DinerTurquoise else Jukeboxi50sPalette.WarmMuted,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Surface(
                    color = if (playback.isPlaying) Jukeboxi50sPalette.DinerTurquoise.copy(alpha = 0.2f) else Color(0xFF261620),
                    border = BorderStroke(1.dp, if (playback.isPlaying) Jukeboxi50sPalette.DinerTurquoise else Jukeboxi50sPalette.ChromeDark),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(
                        text = if (playback.isBuffering) "BUFFERING" else if (playback.isPlaying) "ON AIR" else playback.sourceBadge,
                        color = if (playback.isPlaying) Jukeboxi50sPalette.DinerTurquoise else Jukeboxi50sPalette.WurlitzerAmber,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
            }

            // Seek Bar (active for Vault & 30s Previews with known duration)
            if (playback.durationMs > 0L) {
                val frac = (playback.positionMs.toFloat() / playback.durationMs.toFloat()).coerceIn(0f, 1f)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().height(26.dp),
                ) {
                    Text(formatTimeMs(playback.positionMs), color = Jukeboxi50sPalette.WarmMuted, fontSize = 10.sp)
                    Slider(
                        value = frac,
                        onValueChange = onSeekFraction,
                        colors = SliderDefaults.colors(
                            thumbColor = Jukeboxi50sPalette.WurlitzerAmber,
                            activeTrackColor = Jukeboxi50sPalette.WurlitzerAmber,
                            inactiveTrackColor = Jukeboxi50sPalette.ChromeDark,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    Text(formatTimeMs(playback.durationMs), color = Jukeboxi50sPalette.WarmMuted, fontSize = 10.sp)
                }
            } else {
                Spacer(Modifier.height(6.dp))
            }

            // Transport & Volume Controls
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                DockMiniBtn(
                    label = "SHF",
                    active = playback.shuffleOn,
                    accent = Jukeboxi50sPalette.DinerTurquoise,
                    onClick = onToggleShuffle,
                )
                DockMiniBtn("PREV", false, Jukeboxi50sPalette.ChromeLight, onPrev)
                Button(
                    onClick = onPlayPause,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Jukeboxi50sPalette.WurlitzerAmber,
                        contentColor = Color(0xFF0A0609),
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.weight(1f).height(34.dp),
                ) {
                    Text(if (playback.isPlaying) "PAUSE" else "PLAY", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                }
                DockMiniBtn("NEXT", false, Jukeboxi50sPalette.ChromeLight, onNext)
                DockMiniBtn(
                    label = when (playback.repeatMode) {
                        "one" -> "RPT1"
                        "all" -> "RPT"
                        else -> "OFF"
                    },
                    active = playback.repeatMode != "off",
                    accent = Jukeboxi50sPalette.DinerTurquoise,
                    onClick = onCycleRepeat,
                )
                DockMiniBtn("STOP", false, Jukeboxi50sPalette.NeonRuby, onStop)
            }

            // Volume Rail
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth().height(24.dp),
            ) {
                Text("VOL", color = Jukeboxi50sPalette.WarmMuted, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold)
                Slider(
                    value = playback.volume.coerceIn(0f, 1f),
                    onValueChange = onVolumeChange,
                    colors = SliderDefaults.colors(
                        thumbColor = Jukeboxi50sPalette.ChromeLight,
                        activeTrackColor = Jukeboxi50sPalette.DinerTurquoise,
                        inactiveTrackColor = Jukeboxi50sPalette.ChromeDark,
                    ),
                    modifier = Modifier.weight(1f),
                )
                Text("${(playback.volume * 100).toInt()}%", color = Jukeboxi50sPalette.CreamIvory, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun DockMiniBtn(label: String, active: Boolean, accent: Color, onClick: () -> Unit) {
    Surface(
        color = if (active) accent.copy(alpha = 0.24f) else Color(0xFF23151E),
        border = BorderStroke(1.dp, if (active) accent else Jukeboxi50sPalette.ChromeDark),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.height(34.dp).clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 9.dp)) {
            Text(
                text = label,
                color = if (active) accent else Jukeboxi50sPalette.CreamIvory,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
            )
        }
    }
}
