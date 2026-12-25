package com.example.ui.chart

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.model.SubPanelSeriesData
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.SpatialColors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Composable
fun SpatialSubPanelCanvas(
    data: SubPanelSeriesData,
    startIdx: Int,
    endIdx: Int,
    crosshairIdx: Int?,
    onHeaderClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val monoTypeface = remember {
        ResourcesCompat.getFont(context, R.font.jetbrains_mono) ?: Typeface.MONOSPACE
    }
    val safeStart = startIdx.coerceIn(0, (data.primary.size - 1).coerceAtLeast(0))
    val safeEnd = endIdx.coerceIn((safeStart + 1).coerceAtMost(data.primary.size), data.primary.size)
    val visibleCount = (safeEnd - safeStart).coerceAtLeast(1)
    val verdict = data.verdict

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xCC0D1426))
            .border(1.dp, SpatialColors.RimMid, RoundedCornerShape(16.dp))
    ) {
        // Floating header bar with SKOR / P(cal) separation (§21.2)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onHeaderClick)
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = data.type.titleTr,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 10.5.sp,
                    color = SpatialColors.TextPrimary
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "[${data.type.family.code}]",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 9.5.sp,
                    color = SpatialColors.SpatialCyan
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = verdict.detail,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = SpatialColors.TextSecondary
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                val badgeText = buildString {
                    append(verdict.verdict)
                    append(" · SKOR ${verdict.strengthRaw}")
                    if (verdict.pCal != null && verdict.observationCount >= 200) {
                        append(" · P≈%${(verdict.pCal * 100).toInt()}")
                    }
                    if (verdict.barsAgo != null) {
                        append(" (${verdict.barsAgo}m)")
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(verdict.tone.color.copy(alpha = 0.16f))
                        .border(0.75.dp, verdict.tone.color.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = badgeText,
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 9.5.sp,
                        color = verdict.tone.color
                    )
                }
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            if (safeEnd <= safeStart) return@Canvas
            val rightAxisW = 68.dp.toPx()
            val plotW = (size.width - rightAxisW).coerceAtLeast(40f)
            val padY = 6.dp.toPx()
            val plotH = (size.height - padY * 2f).coerceAtLeast(20f)

            var minV = Double.MAX_VALUE
            var maxV = Double.MIN_VALUE
            fun scan(arr: DoubleArray?) {
                if (arr == null) return
                for (i in safeStart until safeEnd) {
                    val v = arr.getOrNull(i) ?: continue
                    if (v.isFinite()) {
                        if (v < minV) minV = v
                        if (v > maxV) maxV = v
                    }
                }
            }
            scan(data.primary)
            scan(data.aux1)
            scan(data.aux2)
            scan(data.aux3)
            scan(data.histogram)
            data.refLines.forEach {
                if (it < minV) minV = it
                if (it > maxV) maxV = it
            }
            if (minV == Double.MAX_VALUE || maxV == Double.MIN_VALUE) return@Canvas
            val span = max(maxV - minV, 1e-6)
            minV -= span * 0.08
            maxV += span * 0.08
            val adjSpan = max(maxV - minV, 1e-6)

            val barStep = plotW / visibleCount.toFloat()
            fun toX(idx: Int): Float = ((idx - safeStart) + 0.5f) * barStep
            fun toY(v: Double): Float = padY + ((maxV - v) / adjSpan).toFloat() * plotH

            // Reference lines & axis values
            val axisPaint = Paint().apply {
                isAntiAlias = true
                color = SpatialColors.TextMuted.toArgb()
                textSize = 9.sp.toPx()
                typeface = monoTypeface
            }
            for (r in data.refLines) {
                val ry = toY(r)
                drawLine(
                    Color(0x3094A3B8),
                    Offset(0f, ry),
                    Offset(plotW, ry),
                    strokeWidth = 1f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f))
                )
                drawContext.canvas.nativeCanvas.drawText("%.0f".format(r), plotW + 6.dp.toPx(), ry + 3.dp.toPx(), axisPaint)
            }
            drawLine(SpatialColors.RimMid, Offset(plotW, 0f), Offset(plotW, size.height), strokeWidth = 1f)

            // Histogram (4-color momentum style)
            data.histogram?.let { hist ->
                val zeroY = toY(0.0.coerceIn(minV, maxV))
                val barW = max(barStep * 0.55f, 1.5f)
                for (i in safeStart until safeEnd) {
                    val v = hist[i]
                    if (!v.isFinite()) continue
                    val prev = if (i > 0) hist[i - 1] else v
                    val col = when {
                        v >= 0 && v >= prev -> Color(0xAA10B981)
                        v >= 0 -> Color(0x5510B981)
                        v < 0 && v <= prev -> Color(0xAAF43F5E)
                        else -> Color(0x55F43F5E)
                    }
                    val y = toY(v)
                    drawRect(col, Offset(toX(i) - barW / 2f, min(y, zeroY)), Size(barW, max(1.5f, abs(zeroY - y))))
                }
            }

            // Helper for line
            fun drawSubLine(arr: DoubleArray?, col: Color, width: Float, dashed: Boolean = false) {
                if (arr == null) return
                val path = Path()
                var started = false
                for (i in safeStart until safeEnd) {
                    val v = arr.getOrNull(i) ?: continue
                    if (!v.isFinite()) { started = false; continue }
                    val x = toX(i)
                    val y = toY(v)
                    if (!started) { path.moveTo(x, y); started = true } else path.lineTo(x, y)
                }
                drawPath(
                    path,
                    col,
                    style = Stroke(width = width, pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(6f, 5f)) else null)
                )
            }

            drawSubLine(data.aux3, SpatialColors.WarnAmber.copy(alpha = 0.65f), 1.1f, dashed = true)
            drawSubLine(data.aux2, Color(0x886366F1), 1.1f, dashed = true)
            drawSubLine(data.aux1, SpatialColors.WarnAmber, 1.4f)

            // Subtle glow fill under primary line relative to zero/midline
            val anchorVal = if (0.0 in minV..maxV) 0.0 else (minV + maxV) * 0.5
            val anchorY = toY(anchorVal)
            val areaPath = Path()
            var areaStarted = false
            var firstX = 0f
            var lastX = 0f
            for (i in safeStart until safeEnd) {
                val v = data.primary.getOrNull(i) ?: continue
                if (!v.isFinite()) continue
                val x = toX(i)
                val y = toY(v)
                if (!areaStarted) {
                    firstX = x
                    areaPath.moveTo(x, anchorY)
                    areaPath.lineTo(x, y)
                    areaStarted = true
                } else {
                    areaPath.lineTo(x, y)
                }
                lastX = x
            }
            if (areaStarted) {
                areaPath.lineTo(lastX, anchorY)
                areaPath.lineTo(firstX, anchorY)
                areaPath.close()
                drawPath(areaPath, data.type.accentColor.copy(alpha = 0.11f))
            }

            drawSubLine(data.primary, data.type.accentColor, 2.0f)

            // Zero-line compression dots (for Squeeze Pro & Squeeze × RSI)
            data.dots?.let { dots ->
                val zeroY = toY(0.0.coerceIn(minV, maxV))
                for (i in safeStart until safeEnd) {
                    val lv = dots.getOrNull(i) ?: 0
                    val dotCol = when (lv) {
                        3 -> SpatialColors.BearRose
                        2 -> SpatialColors.WarnAmber
                        1 -> Color(0xFFFDE047)
                        else -> SpatialColors.BullEmerald.copy(alpha = 0.55f)
                    }
                    drawCircle(dotCol, radius = if (lv >= 2) 2.8.dp.toPx() else 2.dp.toPx(), center = Offset(toX(i), zeroY))
                }
            }

            // Panel markers
            for (m in data.markers) {
                if (m.barIndex !in safeStart until safeEnd) continue
                val col = if (m.isBull) SpatialColors.BullEmerald else SpatialColors.BearRose
                drawCircle(col, radius = 3.5.dp.toPx(), center = Offset(toX(m.barIndex), toY(m.value)))
            }

            // Live right-axis value pill for latest primary value
            val latestVal = data.primary.lastOrNull()?.takeIf { it.isFinite() }
            if (latestVal != null) {
                val ly = toY(latestVal).coerceIn(padY + 6.dp.toPx(), size.height - padY - 6.dp.toPx())
                val tagH = 14.dp.toPx()
                drawRoundRect(
                    color = data.type.accentColor,
                    topLeft = Offset(plotW + 2.dp.toPx(), ly - tagH / 2f),
                    size = Size(rightAxisW - 4.dp.toPx(), tagH),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx(), 3.dp.toPx())
                )
                val tagPaint = Paint().apply {
                    isAntiAlias = true
                    color = Color(0xFF050811).toArgb()
                    textSize = 8.5.sp.toPx()
                    typeface = Typeface.create(monoTypeface, Typeface.BOLD)
                }
                val fmt = if (abs(latestVal) >= 1000.0) "%.0f".format(latestVal) else "%.1f".format(latestVal)
                drawContext.canvas.nativeCanvas.drawText(fmt, plotW + 5.dp.toPx(), ly + 3.dp.toPx(), tagPaint)
            }

            // Synced crosshair
            if (crosshairIdx != null && crosshairIdx in safeStart until safeEnd) {
                val cx = toX(crosshairIdx)
                drawLine(Color(0x66CBD5E1), Offset(cx, 0f), Offset(cx, size.height), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f)))
            }
        }
    }
}
