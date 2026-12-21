package com.example.thormobile.sharedui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

enum class ObdCardSeverity { NORMAL, WARN, BAD }

data class ObdScopeSeries(
    val label: String,
    val values: List<Double?>,
    val color: Color,
    val scale: Double = 1.0,
    val strokeDp: Float = 2.0f,
    val latestText: String = "--",
)

@Composable
fun ObdSectionHeader(
    title: String,
    badgeText: String? = null,
    badgeColor: Color = ThorNorsePalette.BifrostCyan,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
    ) {
        Text(
            text = title,
            color = ThorNorsePalette.GoldBright,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 13.sp,
            letterSpacing = 0.6.sp,
            modifier = Modifier.weight(1f),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!badgeText.isNullOrBlank()) {
                ObdStatusBadge(badgeText, badgeColor)
            }
            trailing?.invoke()
        }
    }
}

@Composable
fun ObdStatusBadge(text: String, color: Color) {
    Surface(
        color = Color(0xFF141D30),
        border = BorderStroke(1.dp, color.copy(alpha = 0.65f)),
        shape = RoundedCornerShape(6.dp),
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
        )
    }
}

@Composable
fun ObdArcGaugeCard(
    title: String,
    valueText: String,
    unitLabel: String,
    subText: String,
    progress: Float,
    arcColor: Color,
    severity: ObdCardSeverity = ObdCardSeverity.NORMAL,
    modifier: Modifier = Modifier,
) {
    val borderColor = when (severity) {
        ObdCardSeverity.BAD -> ThorNorsePalette.CrimsonAlert
        ObdCardSeverity.WARN -> ThorNorsePalette.AmberReopened
        ObdCardSeverity.NORMAL -> ThorNorsePalette.BorderRunic
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = ThorNorsePalette.ForgedIron),
        border = BorderStroke(1.dp, borderColor),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(width = 128.dp, height = 86.dp),
            ) {
                Canvas(modifier = Modifier.size(width = 124.dp, height = 84.dp)) {
                    val strokePx = 9.dp.toPx()
                    val dia = minOf(size.width, size.height * 1.38f) - strokePx
                    val left = (size.width - dia) / 2f
                    val top = strokePx / 2f
                    val arcSize = Size(dia, dia)
                    val trackStroke = Stroke(width = strokePx, cap = StrokeCap.Round)
                    drawArc(
                        color = Color(0xFF1E293B),
                        startAngle = 145f,
                        sweepAngle = 250f,
                        useCenter = false,
                        topLeft = Offset(left, top),
                        size = arcSize,
                        style = trackStroke,
                    )
                    val clamped = progress.coerceIn(0f, 1f)
                    if (clamped > 0.005f) {
                        drawArc(
                            color = arcColor,
                            startAngle = 145f,
                            sweepAngle = 250f * clamped,
                            useCenter = false,
                            topLeft = Offset(left, top),
                            size = arcSize,
                            style = trackStroke,
                        )
                    }
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(top = 18.dp),
                ) {
                    Text(
                        text = valueText,
                        color = ThorNorsePalette.FrostText,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 20.sp,
                        maxLines = 1,
                    )
                    Text(
                        text = unitLabel,
                        color = ThorNorsePalette.MutedSteel,
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.sp,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = title,
                color = ThorNorsePalette.FrostText,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subText,
                color = ThorNorsePalette.MutedSteel,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun ObdOscilloscopeCard(
    title: String,
    series: List<ObdScopeSeries>,
    minY: Double,
    maxY: Double,
    refLine: Double? = null,
    modifier: Modifier = Modifier,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF0E1525)),
        border = BorderStroke(1.dp, ThorNorsePalette.BorderRunic),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = title,
                    color = ThorNorsePalette.FrostText,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    series.forEach { s ->
                        Text(
                            text = "${s.label}: ${s.latestText}",
                            color = s.color,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            val hasPoints = series.any { s -> s.values.count { it != null } >= 2 }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(86.dp)
                    .background(Color(0xFF080D18), RoundedCornerShape(6.dp)),
            ) {
                Canvas(modifier = Modifier.fillMaxWidth().height(86.dp).padding(6.dp)) {
                    val w = size.width
                    val h = size.height
                    if (w <= 2f || h <= 2f) return@Canvas
                    val span = (maxY - minY).takeIf { it > 0.0 } ?: 1.0
                    fun mapY(v: Double): Float {
                        val norm = ((v - minY) / span).coerceIn(0.0, 1.0)
                        return (h - (norm * h)).toFloat()
                    }

                    // Horizontal subtle gridlines
                    for (frac in listOf(0.0f, 0.5f, 1.0f)) {
                        val gy = h * frac
                        drawLine(Color(0xFF1E293B), Offset(0f, gy), Offset(w, gy), strokeWidth = 1f)
                    }

                    // Reference threshold dashed line
                    if (refLine != null) {
                        val ry = mapY(refLine)
                        drawLine(
                            color = Color(0xFF64748B),
                            start = Offset(0f, ry),
                            end = Offset(w, ry),
                            strokeWidth = 1.2f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f),
                        )
                    }

                    // Plot each data series
                    series.forEach { s ->
                        val n = s.values.size
                        if (n >= 2) {
                            val path = Path()
                            var started = false
                            for (i in 0 until n) {
                                val rawV = s.values[i]
                                if (rawV == null || rawV.isNaN()) {
                                    started = false
                                    continue
                                }
                                val x = (i.toFloat() / (n - 1).coerceAtLeast(1).toFloat()) * w
                                val y = mapY(rawV * s.scale)
                                if (!started) {
                                    path.moveTo(x, y)
                                    started = true
                                } else {
                                    path.lineTo(x, y)
                                }
                            }
                            drawPath(
                                path = path,
                                color = s.color,
                                style = Stroke(width = s.strokeDp.dp.toPx(), cap = StrokeCap.Round),
                            )
                        }
                    }
                }
                if (!hasPoints) {
                    Text(
                        text = "Awaiting live stream samples...",
                        color = ThorNorsePalette.MutedSteel,
                        fontSize = 10.sp,
                    )
                }
            }
        }
    }
}

@Composable
fun FuelTrimBarRow(label: String, value: Double?) {
    val absV = value?.let { abs(it) } ?: 0.0
    val barColor = when {
        value == null -> ThorNorsePalette.MutedSteel
        absV >= 10.0 -> ThorNorsePalette.CrimsonAlert
        absV >= 7.0 -> ThorNorsePalette.AmberReopened
        else -> ThorNorsePalette.EmeraldVerified
    }
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(label, color = ThorNorsePalette.MutedSteel, fontSize = 11.sp)
            Text(
                text = if (value == null) "--%" else "${if (value >= 0.0) "+" else ""}${formatObdNum(value, 1, "%")}",
                color = barColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
            )
        }
        Spacer(Modifier.height(3.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .background(Color(0xFF0A101E), RoundedCornerShape(5.dp)),
        ) {
            val mid = size.width / 2f
            drawLine(Color(0xFF475569), Offset(mid, 0f), Offset(mid, size.height), strokeWidth = 2f)
            if (value != null) {
                val frac = (value / 25.0).coerceIn(-1.0, 1.0).toFloat()
                val fillW = abs(frac) * (size.width / 2f)
                val left = if (frac >= 0f) mid else (mid - fillW)
                drawRect(
                    color = barColor,
                    topLeft = Offset(left, 1f),
                    size = Size(fillW, size.height - 2f),
                )
            }
        }
    }
}

@Composable
fun MisfireBarChart(misfireCounts: Map<Int, Int>, isV8: Boolean) {
    val cylMax = if (isV8) 8 else 6
    val vals = (1..cylMax).map { c -> misfireCounts[c] ?: 0 }
    val maxV = max(10, vals.maxOrNull() ?: 10)
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        vals.forEachIndexed { idx, cnt ->
            val cyl = idx + 1
            val bank = if (cyl % 2 == 1) "B1" else "B2"
            val hot = cnt >= 3
            val fillFrac = (cnt.toFloat() / maxV.toFloat()).coerceIn(0.08f, 1f)
            Surface(
                color = if (hot) Color(0xFF2D121A) else Color(0xFF0F172A),
                border = BorderStroke(1.dp, if (hot) ThorNorsePalette.CrimsonAlert else ThorNorsePalette.BorderRunic),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(vertical = 7.dp, horizontal = 3.dp),
                ) {
                    Text("C$cyl $bank", color = ThorNorsePalette.MutedSteel, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Box(
                        contentAlignment = Alignment.BottomCenter,
                        modifier = Modifier
                            .width(14.dp)
                            .height(42.dp)
                            .background(Color(0xFF1E293B), RoundedCornerShape(4.dp)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(if (cnt == 0) 0.1f else fillFrac)
                                .background(
                                    if (hot) ThorNorsePalette.CrimsonAlert else ThorNorsePalette.BifrostCyan,
                                    RoundedCornerShape(4.dp),
                                ),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = cnt.toString(),
                        color = if (hot) ThorNorsePalette.CrimsonAlert else ThorNorsePalette.FrostText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            }
        }
    }
}

@Composable
fun ObdSensorTile(
    label: String,
    value: String,
    note: String,
    severity: ObdCardSeverity = ObdCardSeverity.NORMAL,
    modifier: Modifier = Modifier,
) {
    val borderCol = when (severity) {
        ObdCardSeverity.BAD -> ThorNorsePalette.CrimsonAlert
        ObdCardSeverity.WARN -> ThorNorsePalette.AmberReopened
        ObdCardSeverity.NORMAL -> ThorNorsePalette.BorderRunic
    }
    val valCol = when (severity) {
        ObdCardSeverity.BAD -> ThorNorsePalette.CrimsonAlert
        ObdCardSeverity.WARN -> ThorNorsePalette.AmberReopened
        ObdCardSeverity.NORMAL -> ThorNorsePalette.FrostText
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF0E1525)),
        border = BorderStroke(1.dp, borderCol),
        shape = RoundedCornerShape(9.dp),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(label, color = ThorNorsePalette.MutedSteel, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(value, color = valCol, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (note.isNotBlank()) {
                Text(note, color = Color(0xFF94A3B8), fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
