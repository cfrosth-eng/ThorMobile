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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

object Jukeboxi50sPalette {
    val CabinetDeep = Color(0xFF140806)
    val MahoganyDark = Color(0xFF2C0E08)
    val MahoganyRich = Color(0xFF5A1F11)
    val MahoganyBurl = Color(0xFF7D311A)
    val MahoganyCard = Color(0xFF1E0E0D)
    val ChromeBright = Color(0xFFF8FAFC)
    val ChromeLight = Color(0xFFE2E8F0)
    val ChromeMid = Color(0xFF94A3B8)
    val ChromeDark = Color(0xFF334155)
    val WurlitzerAmber = Color(0xFFFBBF24)
    val NeonWarmGold = Color(0xFFF59E0B)
    val NeonMagenta = Color(0xFFE879F9)
    val NeonPink = Color(0xFFF43F5E)
    val NeonRuby = Color(0xFFFB7185)
    val NeonCrimson = Color(0xFFDC2626)
    val NeonEmerald = Color(0xFF34D399)
    val DinerTurquoise = Color(0xFF2DD4BF)
    val CobaltIce = Color(0xFF38BDF8)
    val NeonViolet = Color(0xFF818CF8)
    val OrchidNeon = Color(0xFFC084FC)
    val CreamIvory = Color(0xFFFFFBEB)
    val WarmMuted = Color(0xFFE7D3C5)
}

data class OvalSelectorTab(
    val id: String,
    val label: String,
    val countText: String,
    val glowColor: Color,
)

/**
 * Full-Screen 1950s Wurlitzer 1015 Bubbler Cabinet Shell:
 * - Procedural burled mahogany woodgrain cabinet backing
 * - Subtle polished chrome diamond-lattice speaker mesh inside the console
 * - Full-height left & right glowing rainbow neon bubble pilaster tubes with rising animated bubbles
 * - 3D ribbed polished-chrome & ruby-red enamel shoulder clasps + lower chrome waist bands
 */
@Composable
fun JukeboxiWurlitzerCabinetFrame(
    phase: Float,
    isPlaying: Boolean,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Jukeboxi50sPalette.MahoganyDark,
                        Jukeboxi50sPalette.CabinetDeep,
                        Color(0xFF1D0A07),
                    )
                )
            )
    ) {
        // Background Cabinet Layer: Burled Mahogany Woodgrain + Subtle Diamond Chrome Speaker Mesh
        Canvas(modifier = Modifier.fillMaxSize().clipToBounds()) {
            val w = size.width
            val h = size.height
            val tubeW = 15.dp.toPx()

            // Subtle warm burl mahogany side panels
            drawRect(
                brush = Brush.verticalGradient(
                    listOf(
                        Jukeboxi50sPalette.MahoganyRich,
                        Jukeboxi50sPalette.MahoganyDark,
                        Jukeboxi50sPalette.MahoganyRich,
                        Jukeboxi50sPalette.MahoganyDark,
                    )
                ),
                topLeft = Offset.Zero,
                size = Size(tubeW + 5.dp.toPx(), h),
            )
            drawRect(
                brush = Brush.verticalGradient(
                    listOf(
                        Jukeboxi50sPalette.MahoganyRich,
                        Jukeboxi50sPalette.MahoganyDark,
                        Jukeboxi50sPalette.MahoganyRich,
                        Jukeboxi50sPalette.MahoganyDark,
                    )
                ),
                topLeft = Offset(w - tubeW - 5.dp.toPx(), 0f),
                size = Size(tubeW + 5.dp.toPx(), h),
            )

            // Center Diamond-Lattice Polished Chrome Speaker Grille (subtle backdrop behind cards)
            val meshLeft = tubeW + 6.dp.toPx()
            val meshRight = w - tubeW - 6.dp.toPx()
            val meshTop = 165.dp.toPx()
            val step = 28.dp.toPx()
            val grilleCol = Jukeboxi50sPalette.ChromeMid.copy(alpha = 0.085f)
            val grilleGold = Jukeboxi50sPalette.WurlitzerAmber.copy(alpha = 0.055f)
            var x = meshLeft - h
            while (x < meshRight + h) {
                drawLine(grilleCol, Offset(x, meshTop), Offset(x + h, meshTop + h), strokeWidth = 1.dp.toPx())
                drawLine(grilleGold, Offset(x + h, meshTop), Offset(x, meshTop + h), strokeWidth = 1.dp.toPx())
                x += step
            }

            // Full-Height Left & Right Wurlitzer Rainbow Neon Bubble Pilaster Tubes
            val pilasterTop = 132.dp.toPx()
            val pilasterBottom = h - 18.dp.toPx()
            val pilasterH = (pilasterBottom - pilasterTop).coerceAtLeast(40f)
            val pulseAlpha = if (isPlaying) (0.86f + 0.14f * sin(phase * 1.4f)) else 0.78f

            val pilasterBrush = Brush.verticalGradient(
                0.00f to Jukeboxi50sPalette.WurlitzerAmber.copy(alpha = pulseAlpha),
                0.24f to Jukeboxi50sPalette.NeonEmerald.copy(alpha = pulseAlpha),
                0.52f to Jukeboxi50sPalette.DinerTurquoise.copy(alpha = pulseAlpha),
                0.78f to Jukeboxi50sPalette.CobaltIce.copy(alpha = pulseAlpha),
                1.00f to Jukeboxi50sPalette.NeonViolet.copy(alpha = pulseAlpha),
                startY = pilasterTop,
                endY = pilasterBottom,
            )

            val tubeLeftX = 3.dp.toPx()
            val tubeRightX = w - tubeW - 3.dp.toPx()
            val innerW = tubeW - 3.dp.toPx()

            listOf(tubeLeftX, tubeRightX).forEachIndexed { sideIdx, tx ->
                // Soft outer neon halo bleeding onto mahogany cabinet
                drawRoundRect(
                    brush = pilasterBrush,
                    topLeft = Offset(tx - 3.dp.toPx(), pilasterTop),
                    size = Size(innerW + 6.dp.toPx(), pilasterH),
                    cornerRadius = CornerRadius(12f, 12f),
                    alpha = 0.24f,
                )
                // Main glowing glass tube body
                drawRoundRect(
                    brush = pilasterBrush,
                    topLeft = Offset(tx, pilasterTop),
                    size = Size(innerW, pilasterH),
                    cornerRadius = CornerRadius(10f, 10f),
                )
                // Glossy vertical white glass highlight stripe
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.42f),
                    topLeft = Offset(tx + innerW * 0.22f, pilasterTop + 6f),
                    size = Size(innerW * 0.22f, pilasterH - 12f),
                    cornerRadius = CornerRadius(6f, 6f),
                )
                // Animated Rising Glass Bubbles inside the Wurlitzer tube
                val bubbleCount = 8
                for (b in 0 until bubbleCount) {
                    val speed = if (isPlaying) 0.14f else 0.055f
                    val normY = 1f - (((phase * speed) + b * (1f / bubbleCount) + sideIdx * 0.37f) % 1f)
                    val by = pilasterTop + 14f + normY * (pilasterH - 28f)
                    val bx = tx + innerW * (0.5f + 0.18f * sin(phase + b * 1.9f + sideIdx))
                    val rad = (2.0f + (b % 3) * 0.85f).dp.toPx()
                    drawCircle(Color.White.copy(alpha = 0.72f), radius = rad, center = Offset(bx, by))
                }
                // Chrome vertical bezel trim
                drawRoundRect(
                    color = Jukeboxi50sPalette.ChromeLight.copy(alpha = 0.65f),
                    topLeft = Offset(tx, pilasterTop),
                    size = Size(innerW, pilasterH),
                    cornerRadius = CornerRadius(10f, 10f),
                    style = Stroke(width = 1.dp.toPx()),
                )

                // Ribbed Chrome & Ruby-Red Enamel Shoulder Clasp (Iconic Wurlitzer 1015 detail)
                val claspY = pilasterTop - 8.dp.toPx()
                val claspH = 26.dp.toPx()
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        listOf(Jukeboxi50sPalette.ChromeDark, Jukeboxi50sPalette.ChromeBright, Jukeboxi50sPalette.ChromeMid, Jukeboxi50sPalette.ChromeDark)
                    ),
                    topLeft = Offset(tx - 2.dp.toPx(), claspY),
                    size = Size(innerW + 4.dp.toPx(), claspH),
                    cornerRadius = CornerRadius(5f, 5f),
                )
                // 3 Ruby-Red horizontal enamel grooves inside chrome clasp
                for (g in 0..2) {
                    val gy = claspY + 5.dp.toPx() + g * 7.dp.toPx()
                    drawRect(
                        color = Jukeboxi50sPalette.NeonCrimson,
                        topLeft = Offset(tx - 1.dp.toPx(), gy),
                        size = Size(innerW + 2.dp.toPx(), 3.dp.toPx()),
                    )
                }

                // Lower Chrome Waist Collar Band
                val waistY = pilasterTop + pilasterH * 0.72f
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        listOf(Jukeboxi50sPalette.ChromeDark, Jukeboxi50sPalette.ChromeBright, Jukeboxi50sPalette.ChromeDark)
                    ),
                    topLeft = Offset(tx - 1.5.dp.toPx(), waistY),
                    size = Size(innerW + 3.dp.toPx(), 7.dp.toPx()),
                    cornerRadius = CornerRadius(3f, 3f),
                )
            }
        }

        // Inset foreground console cleanly between the glowing side pilasters
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 17.dp),
        ) {
            content()
        }
    }
}

/**
 * Authentic Semicircular Curved Wurlitzer 1015 Rainbow Neon Arch Dome:
 * - Curved magenta -> neon pink -> warm amber-gold arch tube with multi-layer bloom
 * - Sculpted 3D polished chrome keystone crown at 12 o'clock
 * - Burled mahogany arch interior with animated spinning neon turntable & classic gold/crimson JUKEBOXI nameplate
 */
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
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(152.dp)
            .clipToBounds(),
    ) {
        // Curved Wurlitzer Rainbow Neon Arch + Mahogany Dome + Chrome Keystone Crown
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val archPadX = 4.dp.toPx()
            val archTop = 10.dp.toPx()
            val archRectW = w - archPadX * 2f
            val archRectH = (h - archTop) * 1.92f
            val arcTopLeft = Offset(archPadX, archTop)
            val arcSize = Size(archRectW, archRectH)

            // Deep burled mahogany dome interior
            drawArc(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Jukeboxi50sPalette.MahoganyBurl.copy(alpha = 0.85f),
                        Jukeboxi50sPalette.MahoganyRich,
                        Jukeboxi50sPalette.MahoganyDark,
                    ),
                    center = Offset(w / 2f, h * 0.72f),
                    radius = w * 0.65f,
                ),
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = true,
                topLeft = Offset(archPadX + 10.dp.toPx(), archTop + 10.dp.toPx()),
                size = Size(archRectW - 20.dp.toPx(), archRectH - 20.dp.toPx()),
            )

            // Procedural woodgrain arcs inside the mahogany arch
            for (ring in 1..4) {
                val inset = (16 + ring * 9).dp.toPx()
                if (archRectW > inset * 2f) {
                    drawArc(
                        color = Jukeboxi50sPalette.WurlitzerAmber.copy(alpha = 0.08f),
                        startAngle = 188f,
                        sweepAngle = 164f,
                        useCenter = false,
                        topLeft = Offset(archPadX + inset, archTop + inset),
                        size = Size(archRectW - inset * 2f, archRectH - inset * 2f),
                        style = Stroke(width = 1.2.dp.toPx()),
                    )
                }
            }

            // Multi-Layer Curved Wurlitzer Rainbow Neon Arch Tube (Amber Shoulders -> Neon Magenta/Pink Crown)
            val archNeonBrush = Brush.horizontalGradient(
                0.00f to Jukeboxi50sPalette.WurlitzerAmber,
                0.22f to Jukeboxi50sPalette.NeonPink,
                0.50f to Jukeboxi50sPalette.NeonMagenta,
                0.78f to Jukeboxi50sPalette.NeonPink,
                1.00f to Jukeboxi50sPalette.WurlitzerAmber,
            )
            val glowAlpha = if (isPlaying) (0.34f + 0.12f * sin(phase * 1.5f)) else 0.28f
            // Outer neon bloom
            drawArc(
                brush = archNeonBrush,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                alpha = glowAlpha,
                style = Stroke(width = 20.dp.toPx(), cap = StrokeCap.Round),
            )
            // Main glowing glass neon arch
            drawArc(
                brush = archNeonBrush,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = 11.dp.toPx(), cap = StrokeCap.Round),
            )
            // Glossy white glass specular reflection running inside the arch
            drawArc(
                color = Color.White.copy(alpha = 0.50f),
                startAngle = 186f,
                sweepAngle = 168f,
                useCenter = false,
                topLeft = Offset(archPadX + 2.dp.toPx(), archTop + 2.dp.toPx()),
                size = Size(archRectW - 4.dp.toPx(), archRectH - 4.dp.toPx()),
                style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round),
            )
            // Inner polished chrome bezel rim separating neon arch from mahogany dome
            drawArc(
                brush = Brush.horizontalGradient(
                    listOf(Jukeboxi50sPalette.ChromeDark, Jukeboxi50sPalette.ChromeBright, Jukeboxi50sPalette.ChromeDark)
                ),
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(archPadX + 8.dp.toPx(), archTop + 8.dp.toPx()),
                size = Size(archRectW - 16.dp.toPx(), archRectH - 16.dp.toPx()),
                style = Stroke(width = 2.2.dp.toPx()),
            )

            // Sculpted 3D Polished Chrome Keystone Crown at Top-Center (12 o'clock Wurlitzer ornament)
            val cx = w / 2f
            val crownW = 54.dp.toPx()
            val crownH = 22.dp.toPx()
            val crownPath = Path().apply {
                moveTo(cx - crownW * 0.52f, 2.dp.toPx())
                lineTo(cx + crownW * 0.52f, 2.dp.toPx())
                lineTo(cx + crownW * 0.34f, crownH)
                lineTo(cx - crownW * 0.34f, crownH)
                close()
            }
            drawPath(
                path = crownPath,
                brush = Brush.horizontalGradient(
                    listOf(
                        Jukeboxi50sPalette.ChromeDark,
                        Jukeboxi50sPalette.ChromeBright,
                        Jukeboxi50sPalette.ChromeMid,
                        Jukeboxi50sPalette.ChromeBright,
                        Jukeboxi50sPalette.ChromeDark,
                    )
                ),
            )
            drawPath(
                path = crownPath,
                color = Jukeboxi50sPalette.ChromeBright,
                style = Stroke(width = 1.2.dp.toPx()),
            )
            // Crimson enamel jewel inset inside chrome keystone
            drawRoundRect(
                color = Jukeboxi50sPalette.NeonCrimson,
                topLeft = Offset(cx - 12.dp.toPx(), 6.dp.toPx()),
                size = Size(24.dp.toPx(), 10.dp.toPx()),
                cornerRadius = CornerRadius(4f, 4f),
            )

            // Subtle Spinning Vinyl Disc Silhouette inside the upper showcase glass
            val vinylCenter = Offset(cx, 54.dp.toPx())
            val vinylR = 20.dp.toPx()
            drawCircle(Color(0xFF0A0609), radius = vinylR, center = vinylCenter)
            drawCircle(Jukeboxi50sPalette.WurlitzerAmber.copy(alpha = 0.45f), radius = vinylR, center = vinylCenter, style = Stroke(1.3.dp.toPx()))
            drawCircle(Jukeboxi50sPalette.ChromeMid.copy(alpha = 0.25f), radius = vinylR * 0.72f, center = vinylCenter, style = Stroke(1.dp.toPx()))
            drawCircle(Jukeboxi50sPalette.NeonCrimson, radius = vinylR * 0.34f, center = vinylCenter)
            drawCircle(Jukeboxi50sPalette.WurlitzerAmber, radius = 2.5.dp.toPx(), center = vinylCenter)
            // Rotating specular sheen line on vinyl record
            val ang = if (isPlaying) phase * 2.2f else 0.7f
            drawLine(
                color = Color.White.copy(alpha = 0.55f),
                start = Offset(vinylCenter.x + cos(ang) * vinylR * 0.45f, vinylCenter.y + sin(ang) * vinylR * 0.45f),
                end = Offset(vinylCenter.x + cos(ang) * vinylR * 0.92f, vinylCenter.y + sin(ang) * vinylR * 0.92f),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }

        // Foreground Arch Controls: Top-Corner Chrome Pills + Classic Wurlitzer Nameplate + Status Strip
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 24.dp, start = 10.dp, end = 10.dp, bottom = 6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (onBack != null) {
                    ChromePillAction("< BACK", Jukeboxi50sPalette.CreamIvory, onBack)
                } else {
                    Spacer(Modifier.width(58.dp))
                }
                Spacer(Modifier.weight(1f))
                ChromePillAction("SYNC", Jukeboxi50sPalette.DinerTurquoise, onSync)
            }

            Spacer(Modifier.height(10.dp))

            // Iconic Wurlitzer Gold & Crimson Nameplate over Art Deco Chrome Grille Ribs
            Surface(
                color = Color(0xFF1A0B0A),
                border = BorderStroke(1.5.dp, Jukeboxi50sPalette.ChromeLight),
                shape = RoundedCornerShape(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    Color(0xFF7F1D1D),
                                    Color(0xFFD97706),
                                    Jukeboxi50sPalette.WurlitzerAmber,
                                    Color(0xFFD97706),
                                    Color(0xFF7F1D1D),
                                )
                            )
                        )
                        .padding(horizontal = 16.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = "♪  JUKEBOXI  ♪",
                        color = Color(0xFF1A0605),
                        fontWeight = FontWeight.Black,
                        fontSize = 16.sp,
                        letterSpacing = 2.6.sp,
                        maxLines = 1,
                    )
                }
            }

            Spacer(Modifier.height(7.dp))

            // Cleanly Spaced Status + AI DJ + Auto-Level Strip (Zero Overlap / Zero Clipping)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            ) {
                Text(
                    text = "$vaultSummary • $platformLabel",
                    color = Jukeboxi50sPalette.WarmMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 6.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    NeonTogglePill(
                        label = if (aiDjOn) "AI DJ: ON" else "AI DJ: OFF",
                        active = aiDjOn,
                        activeColor = Jukeboxi50sPalette.WurlitzerAmber,
                        onClick = onToggleAiDj,
                    )
                    NeonTogglePill(
                        label = if (autoLevelOn) "LEVEL: ON" else "LEVEL: OFF",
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
private fun ChromePillAction(label: String, textColor: Color, onClick: () -> Unit) {
    Surface(
        color = Color(0xCC1E0E0D),
        border = BorderStroke(1.2.dp, Jukeboxi50sPalette.ChromeLight),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun NeonTogglePill(label: String, active: Boolean, activeColor: Color, onClick: () -> Unit) {
    Surface(
        color = if (active) activeColor.copy(alpha = 0.24f) else Color(0xFF1F1012),
        border = BorderStroke(1.dp, if (active) activeColor else Jukeboxi50sPalette.ChromeMid.copy(alpha = 0.6f)),
        shape = RoundedCornerShape(11.dp),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            color = if (active) activeColor else Jukeboxi50sPalette.WarmMuted,
            fontSize = 9.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
        )
    }
}

/**
 * Scrollable Horizontal Oval "Eye-Opening" Illuminated Glass Selector Rail
 * Mounted inside a burled-mahogany & chrome selector housing (like the Wurlitzer 1015 central selector bank).
 */
@Composable
fun OvalEyeOpeningSelectorRail(
    tabs: List<OvalSelectorTab>,
    selectedId: String,
    onSelect: (String) -> Unit,
) {
    Surface(
        color = Color(0xFF280F0B),
        border = BorderStroke(1.4.dp, Jukeboxi50sPalette.ChromeMid),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
    ) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(tabs, key = { it.id }) { tab ->
                OvalEyeJewelButton(
                    label = tab.label,
                    countText = tab.countText,
                    glowColor = tab.glowColor,
                    selected = tab.id == selectedId,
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

            // Almond / Eye-Opening Illuminated Glass Lens Silhouette
            val eyePath = Path().apply {
                moveTo(pad, h / 2f)
                cubicTo(w * 0.16f, pad, w * 0.84f, pad, w - pad, h / 2f)
                cubicTo(w * 0.84f, h - pad, w * 0.16f, h - pad, pad, h / 2f)
                close()
            }

            // Backlit Jewel Fill (bright luminous core when selected for crisp dark-text readability)
            drawPath(
                path = eyePath,
                brush = Brush.verticalGradient(
                    if (selected) {
                        listOf(
                            Color.White.copy(alpha = 0.92f),
                            glowColor,
                            glowColor.copy(alpha = 0.82f),
                        )
                    } else {
                        listOf(
                            Color(0xFF3A1A16),
                            Color(0xFF210D0C),
                            Color(0xFF140707),
                        )
                    }
                ),
            )

            // Glossy Curved Glass Specular Glare Arc
            val glarePath = Path().apply {
                moveTo(w * 0.18f, h * 0.34f)
                cubicTo(w * 0.35f, h * 0.13f, w * 0.65f, h * 0.13f, w * 0.82f, h * 0.34f)
            }
            drawPath(
                path = glarePath,
                color = Color.White.copy(alpha = if (selected) 0.70f else 0.24f),
                style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
            )

            // Polished Chrome Outer Bezel Ring
            drawPath(
                path = eyePath,
                brush = Brush.horizontalGradient(
                    if (selected) {
                        listOf(Jukeboxi50sPalette.ChromeBright, glowColor, Jukeboxi50sPalette.ChromeBright)
                    } else {
                        listOf(Jukeboxi50sPalette.ChromeDark, Jukeboxi50sPalette.ChromeLight, Jukeboxi50sPalette.ChromeDark)
                    }
                ),
                style = Stroke(width = if (selected) 2.4.dp.toPx() else 1.5.dp.toPx()),
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
        ) {
            Text(
                text = label,
                color = if (selected) Color(0xFF140605) else Jukeboxi50sPalette.CreamIvory,
                fontSize = 11.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 0.4.sp,
                maxLines = 1,
            )
            if (countText.isNotBlank()) {
                Text(
                    text = countText,
                    color = if (selected) Color(0xFF2B0B08) else glowColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black,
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
        color = Color(0xEB22100E),
        border = BorderStroke(1.2.dp, Jukeboxi50sPalette.WurlitzerAmber.copy(alpha = 0.65f)),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            // Fixed clean 1-line header: zero text collision & zero awkward button wrapping
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f).padding(end = 6.dp),
                ) {
                    Text(
                        text = "LIVE SPECTRUM",
                        color = Jukeboxi50sPalette.WurlitzerAmber,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.8.sp,
                        maxLines = 1,
                    )
                    Surface(
                        color = Color(0xFF132524),
                        border = BorderStroke(1.dp, Jukeboxi50sPalette.DinerTurquoise.copy(alpha = 0.55f)),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text(
                            text = "Offline: $offlineCount",
                            color = Jukeboxi50sPalette.DinerTurquoise,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                Surface(
                    color = if (expandedEq) Jukeboxi50sPalette.WurlitzerAmber else Color(0xFF321614),
                    border = BorderStroke(1.dp, Jukeboxi50sPalette.ChromeLight),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.clickable(onClick = onToggleEqExpand),
                ) {
                    Text(
                        text = if (expandedEq) "EQ ▲" else "EQ: ${activePreset.uppercase()} ▼",
                        color = if (expandedEq) Color(0xFF140605) else Jukeboxi50sPalette.CreamIvory,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    )
                }
            }

            Spacer(Modifier.height(7.dp))

            // Illuminated 28-Bar Neon Spectrum Window with Chrome Grille Ribs
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Color(0xFF0C0607))
                    .padding(horizontal = 6.dp, vertical = 5.dp),
            ) {
                val bars = 28
                val gap = 2.5.dp.toPx()
                val barW = ((size.width - gap * (bars - 1)) / bars).coerceAtLeast(2f)
                val h = size.height
                val eqShape = eqBandsDb.ifEmpty { listOf(0, 0, 0, 0, 0) }

                for (i in 0 until bars) {
                    val eqIdx = ((i * eqShape.size) / bars).coerceIn(0, eqShape.lastIndex)
                    val eqBoost = 1.0f + (eqShape[eqIdx] / 22.0f)
                    val rawAmp = if (isPlaying) {
                        val w1 = abs(sin(phase * 1.9f + i * 0.42f))
                        val w2 = abs(sin(phase * 3.1f - i * 0.27f))
                        (0.20f + (w1 * 0.54f + w2 * 0.28f) * eqBoost).coerceIn(0.14f, 0.98f)
                    } else {
                        val idleWave = abs(sin(phase * 0.7f + i * 0.30f))
                        (0.14f + 0.16f * idleWave * eqBoost).coerceIn(0.10f, 0.36f)
                    }
                    val bh = h * rawAmp
                    val x = i * (barW + gap)
                    val y = h - bh
                    val barBrush = Brush.verticalGradient(
                        listOf(
                            Jukeboxi50sPalette.NeonMagenta,
                            Jukeboxi50sPalette.WurlitzerAmber,
                            Jukeboxi50sPalette.DinerTurquoise,
                        ),
                        startY = 0f,
                        endY = h,
                    )
                    drawRoundRect(barBrush, Offset(x, y), Size(barW, bh), CornerRadius(3f, 3f))
                    val capY = (y - 3.dp.toPx()).coerceAtLeast(0f)
                    drawRect(Jukeboxi50sPalette.ChromeBright.copy(alpha = if (isPlaying) 0.95f else 0.45f), Offset(x, capY), Size(barW, 2.dp.toPx()))
                }
                for (rib in 1..2) {
                    val ry = h * (rib / 3f)
                    drawLine(Jukeboxi50sPalette.ChromeLight.copy(alpha = 0.15f), Offset(0f, ry), Offset(size.width, ry), strokeWidth = 1f)
                }
            }

            if (expandedEq) {
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    val presets = listOf("impala" to "Impala", "rock" to "ZZ Rock", "bass" to "Bass", "flat" to "Flat")
                    presets.forEach { (key, lbl) ->
                        val sel = activePreset.equals(key, ignoreCase = true)
                        Surface(
                            color = if (sel) Jukeboxi50sPalette.WurlitzerAmber else Color(0xFF301412),
                            border = BorderStroke(1.dp, if (sel) Jukeboxi50sPalette.ChromeBright else Jukeboxi50sPalette.ChromeDark),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f).clickable { onApplyPreset(key) },
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 5.dp, horizontal = 4.dp)) {
                                Text(
                                    text = lbl,
                                    color = if (sel) Color(0xFF140605) else Jukeboxi50sPalette.CreamIvory,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                JUKEBOXI_EQ_LABELS.forEachIndexed { idx, hzLabel ->
                    val db = eqBandsDb.getOrElse(idx) { 0 }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(30.dp)) {
                        Text(hzLabel, color = Jukeboxi50sPalette.DinerTurquoise, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.width(42.dp))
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
                        Text("${if (db > 0) "+" else ""}${db}dB", color = Jukeboxi50sPalette.CreamIvory, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(38.dp))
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
        color = Color(0xF5220E0D),
        border = BorderStroke(
            width = 1.6.dp,
            color = if (playback.isPlaying) Jukeboxi50sPalette.WurlitzerAmber else Jukeboxi50sPalette.ChromeMid,
        ),
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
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
                            fontSize = 13.sp,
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
                    color = if (playback.isPlaying) Jukeboxi50sPalette.DinerTurquoise.copy(alpha = 0.22f) else Color(0xFF321614),
                    border = BorderStroke(1.dp, if (playback.isPlaying) Jukeboxi50sPalette.DinerTurquoise else Jukeboxi50sPalette.WurlitzerAmber),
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

            if (playback.durationMs > 0L) {
                val frac = (playback.positionMs.toFloat() / playback.durationMs.toFloat()).coerceIn(0f, 1f)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().height(24.dp),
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
                Spacer(Modifier.height(5.dp))
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                DockMiniBtn("SHF", playback.shuffleOn, Jukeboxi50sPalette.DinerTurquoise, onToggleShuffle)
                DockMiniBtn("PREV", false, Jukeboxi50sPalette.ChromeBright, onPrev)
                Button(
                    onClick = onPlayPause,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Jukeboxi50sPalette.WurlitzerAmber,
                        contentColor = Color(0xFF140605),
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.weight(1f).height(34.dp),
                ) { Text(if (playback.isPlaying) "PAUSE" else "PLAY", fontSize = 12.sp, fontWeight = FontWeight.Black) }
                DockMiniBtn("NEXT", false, Jukeboxi50sPalette.ChromeBright, onNext)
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
                        thumbColor = Jukeboxi50sPalette.ChromeBright,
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
        color = if (active) accent.copy(alpha = 0.25f) else Color(0xFF301412),
        border = BorderStroke(1.dp, if (active) accent else Jukeboxi50sPalette.ChromeMid.copy(alpha = 0.7f)),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.height(34.dp).clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(
                text = label,
                color = if (active) accent else Jukeboxi50sPalette.CreamIvory,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
            )
        }
    }
}
