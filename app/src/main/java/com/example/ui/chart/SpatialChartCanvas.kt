package com.example.ui.chart

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.engine.NexusDecisionEngine
import com.example.model.ActivePosition
import com.example.model.Candle
import com.example.model.EngineSnapshot
import com.example.model.FibLevelRole
import com.example.model.FormationPattern
import com.example.model.MarkerPolarity
import com.example.model.OverlayLayer
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.SpatialColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun SpatialChartCanvas(
    candles: List<Candle>,
    snapshot: EngineSnapshot,
    activeOverlays: Set<OverlayLayer>,
    startIdx: Int,
    endIdx: Int,
    crosshairIdx: Int?,
    onRangeChange: (Int, Int) -> Unit,
    onCrosshairChange: (Int?) -> Unit,
    onFormationTap: (FormationPattern?) -> Unit,
    onResetZoom: (() -> Unit)? = null,
    activePosition: ActivePosition? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val monoTypeface = remember {
        ResourcesCompat.getFont(context, R.font.jetbrains_mono) ?: Typeface.MONOSPACE
    }
    var panAccum by remember { mutableStateOf(0f) }

    val safeStart = startIdx.coerceIn(0, (candles.size - 1).coerceAtLeast(0))
    val safeEnd = endIdx.coerceIn((safeStart + 1).coerceAtMost(candles.size), candles.size)
    val visibleCount = (safeEnd - safeStart).coerceAtLeast(1)
    val isPannedOrZoomed = safeEnd < candles.size - 1 || visibleCount < min(90, candles.size)
    val timeFmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(SpatialColors.ChartCanvasBg)
            .border(0.85.dp, SpatialColors.RimMid, RoundedCornerShape(10.dp))
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(candles.size, safeStart, safeEnd) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val axisRightW = 72.dp.toPx()
                        val plotW = (size.width - axisRightW).coerceAtLeast(100f)
                        val barW = plotW / visibleCount.toFloat()

                        if (abs(zoom - 1f) > 0.02f) {
                            val newSpan = (visibleCount / zoom).roundToInt().coerceIn(22, min(240, candles.size.coerceAtLeast(22)))
                            val newStart = (safeEnd - newSpan).coerceAtLeast(0)
                            onRangeChange(newStart, safeEnd)
                        } else {
                            panAccum += pan.x
                            val shiftBars = (panAccum / max(barW, 4f)).toInt()
                            if (shiftBars != 0) {
                                panAccum -= shiftBars * barW
                                val nextStart = (safeStart - shiftBars).coerceIn(0, (candles.size - visibleCount).coerceAtLeast(0))
                                val nextEnd = (nextStart + visibleCount).coerceAtMost(candles.size)
                                onRangeChange(nextStart, nextEnd)
                            }
                        }
                    }
                }
                .pointerInput(candles.size, safeStart, safeEnd, snapshot.geometry.formations) {
                    detectTapGestures(
                        onTap = { offset ->
                            val axisRightW = 72.dp.toPx()
                            val plotW = (size.width - axisRightW).coerceAtLeast(100f)
                            val barW = plotW / visibleCount.toFloat()
                            val idx = (safeStart + (offset.x / barW).toInt()).coerceIn(0, candles.lastIndex)

                            if (crosshairIdx == idx) {
                                onCrosshairChange(null)
                            } else {
                                onCrosshairChange(idx)
                            }

                            val hitForm = snapshot.geometry.formations.firstOrNull { f ->
                                val minX = f.points.minOfOrNull { it.first } ?: Int.MAX_VALUE
                                val maxX = f.points.maxOfOrNull { it.first } ?: Int.MIN_VALUE
                                idx in (minX - 2)..(maxX + 2)
                            }
                            if (hitForm != null && OverlayLayer.FORMATIONS in activeOverlays) {
                                onFormationTap(hitForm)
                            }
                        }
                    )
                }
        ) {
            if (candles.isEmpty() || safeEnd <= safeStart) return@Canvas

            val rightAxisWidth = 72.dp.toPx()
            val timeAxisHeight = 20.dp.toPx()
            val plotWidth = (size.width - rightAxisWidth).coerceAtLeast(40f)
            val topMargin = if (activeOverlays.isNotEmpty()) 44.dp.toPx() else 28.dp.toPx()
            val volZoneHeight = (size.height - timeAxisHeight) * 0.13f
            val bottomMargin = timeAxisHeight + volZoneHeight
            val plotHeight = (size.height - topMargin - bottomMargin).coerceAtLeast(40f)

            var minPrice = Double.MAX_VALUE
            var maxPrice = Double.MIN_VALUE
            var maxVol = 1e-9
            for (i in safeStart until safeEnd) {
                val c = candles[i]
                if (c.low < minPrice) minPrice = c.low
                if (c.high > maxPrice) maxPrice = c.high
                if (c.volume > maxVol) maxVol = c.volume
            }
            if (OverlayLayer.TRADE_PLAN_LINES in activeOverlays) {
                snapshot.signal.plan?.let { plan ->
                    minPrice = min(minPrice, min(plan.sl, plan.tp2))
                    maxPrice = max(maxPrice, max(plan.sl, plan.tp2))
                }
            }
            val priceSpan = max(maxPrice - minPrice, minPrice * 0.002)
            minPrice -= priceSpan * 0.05
            maxPrice += priceSpan * 0.05
            val adjSpan = max(maxPrice - minPrice, 1e-9)

            val barStep = plotWidth / visibleCount.toFloat()
            fun toX(idx: Int): Float = ((idx - safeStart) + 0.5f) * barStep
            fun toY(price: Double): Float = topMargin + ((maxPrice - price) / adjSpan).toFloat() * plotHeight

            val axisPaint = Paint().apply {
                isAntiAlias = true
                color = SpatialColors.TextSecondary.toArgb()
                textSize = 9.5.sp.toPx()
                typeface = monoTypeface
            }

            // Horizontal Price Grid + Right Axis Labels
            val gridSteps = 5
            for (g in 0..gridSteps) {
                val py = topMargin + (plotHeight * g / gridSteps.toFloat())
                val pxVal = maxPrice - (adjSpan * g / gridSteps.toDouble())
                drawLine(Color(0x1694A3B8), Offset(0f, py), Offset(plotWidth, py), strokeWidth = 1f)
                drawContext.canvas.nativeCanvas.drawText(
                    NexusDecisionEngine.formatPx(pxVal),
                    plotWidth + 6.dp.toPx(),
                    py + 3.dp.toPx(),
                    axisPaint
                )
            }

            // Vertical Time Grid + Bottom Time Axis Labels
            val timeTicks = 4
            val timePaint = Paint().apply {
                isAntiAlias = true
                color = SpatialColors.TextMuted.toArgb()
                textSize = 9.sp.toPx()
                typeface = monoTypeface
                textAlign = Paint.Align.CENTER
            }
            for (t in 1 until timeTicks) {
                val idx = (safeStart + (visibleCount * t) / timeTicks).coerceIn(safeStart, safeEnd - 1)
                val tx = toX(idx)
                drawLine(Color(0x1294A3B8), Offset(tx, topMargin), Offset(tx, size.height - timeAxisHeight), strokeWidth = 1f)
                val lbl = timeFmt.format(Date(candles[idx].time * 1000L))
                drawContext.canvas.nativeCanvas.drawText(lbl, tx, size.height - 5.dp.toPx(), timePaint)
            }

            // Axis Borders
            drawLine(SpatialColors.RimMid, Offset(plotWidth, 0f), Offset(plotWidth, size.height - timeAxisHeight), strokeWidth = 1f)
            drawLine(SpatialColors.RimMid, Offset(0f, size.height - timeAxisHeight), Offset(size.width, size.height - timeAxisHeight), strokeWidth = 1f)

            // PASS 1: Volume Histogram (above time axis)
            val volBaseY = size.height - timeAxisHeight
            for (i in safeStart until safeEnd) {
                val c = candles[i]
                val vh = ((c.volume / maxVol) * volZoneHeight * 0.9f).toFloat()
                val x = toX(i)
                val barW = max(barStep * 0.62f, 1.5f)
                val vColor = if (c.close >= c.open) Color(0x3010B981) else Color(0x2CF43F5E)
                drawRect(vColor, Offset(x - barW / 2f, volBaseY - vh), Size(barW, vh))
            }

            // PASS 1B: Volume Profile
            if (OverlayLayer.NQ_STRUCTURE_ATLAS in activeOverlays) {
                snapshot.geometry.volumeProfile?.let { vp ->
                    for ((priceMid, norm) in vp.bins) {
                        val y = toY(priceMid)
                        val w = (plotWidth * 0.16f * norm.toFloat())
                        drawRect(Color(0x2838BDF8), Offset(plotWidth - w, y - 2.dp.toPx()), Size(w, 4.dp.toPx()))
                    }
                    val pocY = toY(vp.poc)
                    drawLine(
                        SpatialColors.WarnAmber.copy(alpha = 0.72f),
                        Offset(0f, pocY),
                        Offset(plotWidth, pocY),
                        strokeWidth = 1.2f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))
                    )
                }
            }

            // PASS 1C: S/R Memory & SMC Zones
            if (OverlayLayer.SR_MEMORY in activeOverlays) {
                for (zone in snapshot.geometry.srZones) {
                    val yTop = toY(zone.top)
                    val yBot = toY(zone.bottom)
                    val zColor = if (zone.isResistance) Color(0x18F43F5E) else Color(0x1810B981)
                    drawRect(zColor, Offset(0f, yTop), Size(plotWidth, max(2f, yBot - yTop)))
                    val midY = toY(zone.mid)
                    drawLine(
                        if (zone.isResistance) SpatialColors.BearRose.copy(alpha = 0.55f) else SpatialColors.BullEmerald.copy(alpha = 0.55f),
                        Offset(0f, midY), Offset(plotWidth, midY), strokeWidth = 1f
                    )
                }
            }
            if (OverlayLayer.OB_FVG in activeOverlays) {
                for (smc in snapshot.geometry.smcZones) {
                    val x1 = toX(smc.startIdx.coerceIn(safeStart, safeEnd - 1))
                    val yTop = toY(smc.top)
                    val yBot = toY(smc.bottom)
                    val c = if (smc.isBull) Color(0x2210B981) else Color(0x22F43F5E)
                    drawRect(c, Offset(x1, yTop), Size((plotWidth - x1).coerceAtLeast(10f), max(2f, yBot - yTop)))
                }
            }

            // PASS 1D: Automated Quantitative Fibonacci Retracement & Extensions
            if (OverlayLayer.AUTO_FIB in activeOverlays) {
                snapshot.geometry.autoFib?.let { fib ->
                    val anchorStartIdx = min(fib.swingLowIdx, fib.swingHighIdx)
                    val fibStartX = toX(anchorStartIdx).coerceIn(0f, plotWidth)
                    val fibSpanW = (plotWidth - fibStartX).coerceAtLeast(18f)
                    val plotBot = topMargin + plotHeight

                    fun clampBand(pA: Double, pB: Double): Pair<Float, Float>? {
                        val rawTop = toY(max(pA, pB))
                        val rawBot = toY(min(pA, pB))
                        if (rawBot < topMargin || rawTop > plotBot) return null
                        val cTop = rawTop.coerceIn(topMargin, plotBot)
                        val cBot = rawBot.coerceIn(topMargin, plotBot)
                        return if (cBot - cTop >= 1f) cTop to cBot else null
                    }

                    val detailed = fib.detailedLevels
                    val priceByLabel = detailed.associate { it.label to it.price }
                        .ifEmpty { fib.levels.toMap() }

                    // Translucent structural bands (Equilibrium, Golden Pocket, Deep Retrace, Extension)
                    val p382 = priceByLabel["0.382"]
                    val p500 = priceByLabel["0.5"]
                    val p618 = priceByLabel["0.618"]
                    val p650 = priceByLabel["0.65"]
                    val p786 = priceByLabel["0.786"]
                    val p1272 = priceByLabel["1.272"]
                    val p1618 = priceByLabel["1.618"]

                    if (p382 != null && p500 != null) {
                        clampBand(p382, p500)?.let { (y1, y2) ->
                            drawRect(Color(0x1038BDF8), Offset(fibStartX, y1), Size(fibSpanW, max(2f, y2 - y1)))
                        }
                    }
                    if (p618 != null && p650 != null) {
                        clampBand(p618, p650)?.let { (y1, y2) ->
                            drawRect(Color(0x28F59E0B), Offset(fibStartX, y1), Size(fibSpanW, max(2.5f, y2 - y1)))
                            drawRect(
                                Color(0x4DF59E0B),
                                Offset(fibStartX, y1),
                                Size(2.dp.toPx(), max(2.5f, y2 - y1))
                            )
                        }
                    }
                    if (p650 != null && p786 != null) {
                        clampBand(p650, p786)?.let { (y1, y2) ->
                            drawRect(Color(0x12A855F7), Offset(fibStartX, y1), Size(fibSpanW, max(2f, y2 - y1)))
                        }
                    }
                    if (p1272 != null && p1618 != null) {
                        val extTint = if (fib.isUptrend) Color(0x1410B981) else Color(0x14F43F5E)
                        clampBand(p1272, p1618)?.let { (y1, y2) ->
                            drawRect(extTint, Offset(fibStartX, y1), Size(fibSpanW, max(2f, y2 - y1)))
                        }
                    }

                    // Swing Impulse Anchor Vector + H/L markers
                    val xLow = toX(fib.swingLowIdx)
                    val yLow = toY(fib.lowPrice)
                    val xHigh = toX(fib.swingHighIdx)
                    val yHigh = toY(fib.highPrice)
                    val impulseColor = if (fib.isUptrend) {
                        SpatialColors.BullEmerald.copy(alpha = 0.62f)
                    } else {
                        SpatialColors.BearRose.copy(alpha = 0.62f)
                    }
                    drawLine(
                        color = impulseColor,
                        start = Offset(xLow, yLow),
                        end = Offset(xHigh, yHigh),
                        strokeWidth = 1.6f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f))
                    )
                    val anchorPaint = Paint().apply {
                        isAntiAlias = true
                        textSize = 8.5.sp.toPx()
                        typeface = Typeface.create(monoTypeface, Typeface.BOLD)
                        textAlign = Paint.Align.CENTER
                    }
                    if (fib.swingLowIdx in safeStart until safeEnd && yLow in topMargin..plotBot) {
                        drawCircle(SpatialColors.BullEmerald.copy(alpha = 0.28f), radius = 6.5.dp.toPx(), center = Offset(xLow, yLow))
                        drawCircle(SpatialColors.BullEmerald, radius = 3.dp.toPx(), center = Offset(xLow, yLow))
                        anchorPaint.color = SpatialColors.BullEmerald.toArgb()
                        drawContext.canvas.nativeCanvas.drawText(
                            "L",
                            xLow.coerceIn(10f, plotWidth - 10f),
                            (yLow + 13.dp.toPx()).coerceIn(topMargin + 10f, plotBot - 2f),
                            anchorPaint
                        )
                    }
                    if (fib.swingHighIdx in safeStart until safeEnd && yHigh in topMargin..plotBot) {
                        drawCircle(SpatialColors.BearRose.copy(alpha = 0.28f), radius = 6.5.dp.toPx(), center = Offset(xHigh, yHigh))
                        drawCircle(SpatialColors.BearRose, radius = 3.dp.toPx(), center = Offset(xHigh, yHigh))
                        anchorPaint.color = SpatialColors.BearRose.toArgb()
                        drawContext.canvas.nativeCanvas.drawText(
                            "H",
                            xHigh.coerceIn(10f, plotWidth - 10f),
                            (yHigh - 8.dp.toPx()).coerceIn(topMargin + 10f, plotBot - 2f),
                            anchorPaint
                        )
                    }

                    // Role-colored horizontal Fib lines + collision-safe labels
                    val fibLabelPaint = Paint().apply {
                        isAntiAlias = true
                        textSize = 8.5.sp.toPx()
                        typeface = Typeface.create(monoTypeface, Typeface.BOLD)
                        textAlign = Paint.Align.LEFT
                    }
                    val fibBgPaint = Paint().apply {
                        isAntiAlias = true
                        color = Color(0xBC050811).toArgb()
                    }
                    val usedFibY = mutableListOf<Float>()
                    val levelsToDraw = detailed.sortedByDescending { it.strengthScore }
                    for (lvl in levelsToDraw) {
                        val fy = toY(lvl.price)
                        if (fy !in topMargin..plotBot) continue

                        val baseColor = when (lvl.role) {
                            FibLevelRole.GOLDEN_POCKET -> SpatialColors.WarnAmber
                            FibLevelRole.SUPPORT -> SpatialColors.BullEmerald
                            FibLevelRole.RESISTANCE -> SpatialColors.BearRose
                            FibLevelRole.EXTENSION -> SpatialColors.VectorViolet
                            FibLevelRole.PIVOT -> SpatialColors.SpatialCyan
                        }
                        val strengthFrac = (lvl.strengthScore / 100f).coerceIn(0.3f, 1f)
                        val lineAlpha = if (lvl.role == FibLevelRole.GOLDEN_POCKET) {
                            0.85f
                        } else if (lvl.hasConfluence) {
                            0.72f
                        } else {
                            0.36f + 0.30f * strengthFrac
                        }
                        val strokeW = when {
                            lvl.role == FibLevelRole.GOLDEN_POCKET -> 1.5f
                            lvl.hasConfluence -> 1.35f
                            else -> 0.95f + 0.35f * strengthFrac
                        }
                        val isDashed = lvl.role != FibLevelRole.GOLDEN_POCKET && !lvl.hasConfluence
                        drawLine(
                            color = baseColor.copy(alpha = lineAlpha),
                            start = Offset(fibStartX, fy),
                            end = Offset(plotWidth, fy),
                            strokeWidth = strokeW,
                            pathEffect = if (isDashed) PathEffect.dashPathEffect(floatArrayOf(5f, 5f)) else null
                        )

                        // Confluence diamond marker on the anchor edge
                        if (lvl.hasConfluence) {
                            val d = 3.2.dp.toPx()
                            val diamond = Path().apply {
                                moveTo(fibStartX, fy - d)
                                lineTo(fibStartX + d, fy)
                                lineTo(fibStartX, fy + d)
                                lineTo(fibStartX - d, fy)
                                close()
                            }
                            drawPath(diamond, baseColor.copy(alpha = 0.92f))
                        }

                        // Skip redundant 0.65 text label when 0.618 is right next to it (band fill highlights both)
                        val skipCompactLabel = lvl.label == "0.65" && p618 != null && abs(toY(p618) - fy) < 13.dp.toPx()
                        if (!skipCompactLabel) {
                            val labelY = reserveLabelY(fy - 4.dp.toPx(), topMargin + 10f, plotBot - 6f, usedFibY, 13.dp.toPx())
                            val parts = buildList {
                                val head = if (lvl.label == "0.618") "0.618 ALTIN" else "${lvl.label} ${lvl.role.shortTag}"
                                add(head)
                                add(NexusDecisionEngine.formatPx(lvl.price))
                                if (lvl.touchCount > 0) add("${lvl.touchCount}×")
                                lvl.confluenceNote?.let { add(it) }
                            }
                            val text = parts.joinToString(" · ")
                            val minTextX = 6.dp.toPx()
                            val maxTextX = max(minTextX, plotWidth - 110.dp.toPx())
                            val textX = (fibStartX + 6.dp.toPx()).coerceIn(minTextX, maxTextX)
                            val textW = fibLabelPaint.measureText(text)
                            val padH = 3.dp.toPx()
                            val padTop = 9.dp.toPx()
                            val padBot = 2.5.dp.toPx()
                            val rectRight = max(textX, min(plotWidth - 2f, textX + textW + padH))
                            drawContext.canvas.nativeCanvas.drawRoundRect(
                                textX - padH,
                                labelY - padTop,
                                rectRight,
                                labelY + padBot,
                                3.dp.toPx(),
                                3.dp.toPx(),
                                fibBgPaint
                            )
                            fibLabelPaint.color = baseColor.copy(alpha = 0.96f).toArgb()
                            drawContext.canvas.nativeCanvas.drawText(text, textX, labelY, fibLabelPaint)
                        }
                    }
                }
            }

            // PASS 1E: Ichimoku Kumo Cloud
            if (OverlayLayer.ICHIMOKU_KUMO in activeOverlays || OverlayLayer.NQ_ICHIMOKU_FUSION in activeOverlays) {
                for (i in safeStart until safeEnd - 1) {
                    val sa1 = snapshot.overlays.ichiSpanA[i]
                    val sb1 = snapshot.overlays.ichiSpanB[i]
                    val sa2 = snapshot.overlays.ichiSpanA[i + 1]
                    val sb2 = snapshot.overlays.ichiSpanB[i + 1]
                    val x1 = toX(i)
                    val x2 = toX(i + 1)
                    val path = Path().apply {
                        moveTo(x1, toY(sa1))
                        lineTo(x2, toY(sa2))
                        lineTo(x2, toY(sb2))
                        lineTo(x1, toY(sb1))
                        close()
                    }
                    val cloudColor = if (sa1 >= sb1) Color(0x2210B981) else Color(0x22F43F5E)
                    drawPath(path, cloudColor)
                }
            }

            // PASS 1E-2: New Combined Institutional Clouds & Ribbons (behind candlesticks for clarity)
            val ovBg = snapshot.overlays
            if (OverlayLayer.LIQUIDITY_VWAP_CLOUD in activeOverlays) {
                drawRibbonBand(ovBg.vwapCloudUp25, ovBg.vwapCloudDn25, safeStart, safeEnd, ::toX, ::toY, Color(0x14F59E0B))
                drawRibbonBand(ovBg.vwapCloudUp15, ovBg.vwapCloudDn15, safeStart, safeEnd, ::toX, ::toY, Color(0x1A38BDF8))
            }
            if (OverlayLayer.APEX_CONFLUENCE in activeOverlays) {
                for (i in safeStart until safeEnd - 1) {
                    val u1 = ovBg.apexUpper.getOrNull(i) ?: continue
                    val l1 = ovBg.apexLower.getOrNull(i) ?: continue
                    val u2 = ovBg.apexUpper.getOrNull(i + 1) ?: continue
                    val l2 = ovBg.apexLower.getOrNull(i + 1) ?: continue
                    if (!u1.isFinite() || !l1.isFinite() || !u2.isFinite() || !l2.isFinite()) continue
                    val path = Path().apply {
                        moveTo(toX(i), toY(u1))
                        lineTo(toX(i + 1), toY(u2))
                        lineTo(toX(i + 1), toY(l2))
                        lineTo(toX(i), toY(l1))
                        close()
                    }
                    val fill = when (ovBg.apexDir.getOrNull(i) ?: 0) {
                        1 -> Color(0x2210B981)
                        -1 -> Color(0x22F43F5E)
                        else -> Color(0x1864748B)
                    }
                    drawPath(path, fill)
                }
            }
            if (OverlayLayer.DUAL_ALPHA_TREND in activeOverlays) {
                for (i in safeStart until safeEnd - 1) {
                    val a1 = ovBg.alphaTrend.getOrNull(i) ?: continue
                    val s1 = ovBg.alphaTrendSig.getOrNull(i) ?: continue
                    val a2 = ovBg.alphaTrend.getOrNull(i + 1) ?: continue
                    val s2 = ovBg.alphaTrendSig.getOrNull(i + 1) ?: continue
                    if (!a1.isFinite() || !s1.isFinite() || !a2.isFinite() || !s2.isFinite()) continue
                    val path = Path().apply {
                        moveTo(toX(i), toY(a1))
                        lineTo(toX(i + 1), toY(a2))
                        lineTo(toX(i + 1), toY(s2))
                        lineTo(toX(i), toY(s1))
                        close()
                    }
                    val fill = if (a1 >= s1) Color(0x2A10B981) else Color(0x2AF43F5E)
                    drawPath(path, fill)
                }
            }
            if (OverlayLayer.KALMAN_RIBBON in activeOverlays) {
                drawRibbonBand(ovBg.kalmanUpper, ovBg.kalmanLower, safeStart, safeEnd, ::toX, ::toY, Color(0x1DA855F7))
            }

            // PASS 1F: Formation Polygons
            if (OverlayLayer.FORMATIONS in activeOverlays) {
                for (f in snapshot.geometry.formations) {
                    if (f.points.size >= 3) {
                        val path = Path()
                        var started = false
                        for ((bIdx, px) in f.points) {
                            val x = toX(bIdx)
                            val y = toY(px)
                            if (!started) { path.moveTo(x, y); started = true } else path.lineTo(x, y)
                        }
                        if (started) {
                            path.close()
                            val fill = when (f.bias) {
                                MarkerPolarity.BULL -> Color(0x1E10B981)
                                MarkerPolarity.BEAR -> Color(0x1EF43F5E)
                                MarkerPolarity.NEUTRAL -> Color(0x1E38BDF8)
                            }
                            drawPath(path, fill)
                        }
                    }
                }
            }

            // PASS 2A: High-Craft Candlesticks (body + crisp rim + active bar highlight)
            val useUtColor = OverlayLayer.UT_BOT in activeOverlays
            val candleW = max(barStep * 0.66f, 2.5f)
            val wickStroke = max((barStep * 0.12f).coerceIn(1.2f, 2.2f), 1.3f)
            for (i in safeStart until safeEnd) {
                val c = candles[i]
                val x = toX(i)
                val yHigh = toY(c.high)
                val yLow = toY(c.low)
                val yOpen = toY(c.open)
                val yClose = toY(c.close)

                val isBull = if (useUtColor) c.close > snapshot.overlays.utStop[i] else c.close >= c.open
                val bodyColor = if (isBull) Color(0xFF10B981) else Color(0xFFF43F5E)
                val rimColor = if (isBull) Color(0xFF34D399) else Color(0xFFFB7185)

                drawLine(rimColor, Offset(x, yHigh), Offset(x, yLow), strokeWidth = wickStroke)
                val bodyTop = min(yOpen, yClose)
                val bodyH = max(abs(yClose - yOpen), 2f)
                val radius = min(2.dp.toPx(), candleW * 0.25f)
                drawRoundRect(
                    color = bodyColor,
                    topLeft = Offset(x - candleW / 2f, bodyTop),
                    size = Size(candleW, bodyH),
                    cornerRadius = CornerRadius(radius, radius)
                )
                if (candleW >= 4f) {
                    drawRoundRect(
                        color = rimColor.copy(alpha = 0.7f),
                        topLeft = Offset(x - candleW / 2f, bodyTop),
                        size = Size(candleW, bodyH),
                        cornerRadius = CornerRadius(radius, radius),
                        style = Stroke(width = 0.8f)
                    )
                }
            }

            // PASS 2B: Overlay Lines
            val ov = snapshot.overlays
            if (OverlayLayer.EMA_SET in activeOverlays) {
                drawLineSeries(ov.ema9, safeStart, safeEnd, ::toX, ::toY, SpatialColors.SpatialCyan, 1.4f)
                drawLineSeries(ov.ema21, safeStart, safeEnd, ::toX, ::toY, SpatialColors.WarnAmber, 1.5f)
                drawLineSeries(ov.ema50, safeStart, safeEnd, ::toX, ::toY, SpatialColors.VectorViolet, 1.5f)
                drawLineSeries(ov.ema200, safeStart, safeEnd, ::toX, ::toY, Color(0x88CBD5E1), 1.5f)
            }
            if (OverlayLayer.SUPERTREND in activeOverlays) {
                for (i in safeStart until safeEnd - 1) {
                    val col = if (ov.supertrendDir[i] > 0) SpatialColors.BullEmerald else SpatialColors.BearRose
                    drawLine(col, Offset(toX(i), toY(ov.supertrendLine[i])), Offset(toX(i + 1), toY(ov.supertrendLine[i + 1])), strokeWidth = 2.1f)
                }
            }
            if (OverlayLayer.UT_BOT in activeOverlays) {
                drawLineSeries(ov.utStop, safeStart, safeEnd, ::toX, ::toY, Color(0xCC38BDF8), 1.6f)
            }
            if (OverlayLayer.NQ_UT_FUSION_X in activeOverlays) {
                drawLineSeries(ov.utxSlow, safeStart, safeEnd, ::toX, ::toY, SpatialColors.BullEmerald, 1.8f)
                drawLineSeries(ov.utxFast, safeStart, safeEnd, ::toX, ::toY, SpatialColors.SpatialCyan, 1.4f)
                drawLineSeries(ov.chandelier, safeStart, safeEnd, ::toX, ::toY, SpatialColors.WarnAmber, 1.3f, dashed = true)
            }
            if (OverlayLayer.NQ_KERNEL_FUSION_PRO in activeOverlays) {
                drawLineSeries(ov.kernelBase, safeStart, safeEnd, ::toX, ::toY, SpatialColors.SpatialCyan, 2.0f)
                drawLineSeries(ov.kernelQ90Up, safeStart, safeEnd, ::toX, ::toY, SpatialColors.WarnAmber.copy(alpha = 0.6f), 1.1f)
                drawLineSeries(ov.kernelQ90Dn, safeStart, safeEnd, ::toX, ::toY, Color(0x992DD4BF), 1.1f)
                drawLineSeries(ov.kernelQ97Up, safeStart, safeEnd, ::toX, ::toY, SpatialColors.BearRose.copy(alpha = 0.6f), 1.1f, dashed = true)
                drawLineSeries(ov.kernelQ97Dn, safeStart, safeEnd, ::toX, ::toY, SpatialColors.BullEmerald.copy(alpha = 0.6f), 1.1f, dashed = true)
            }
            if (OverlayLayer.NADARAYA_WATSON in activeOverlays) {
                drawLineSeries(ov.nwMid, safeStart, safeEnd, ::toX, ::toY, Color(0xCC38BDF8), 1.6f)
                drawLineSeries(ov.nwUpper, safeStart, safeEnd, ::toX, ::toY, Color(0x88F43F5E), 1.2f)
                drawLineSeries(ov.nwLower, safeStart, safeEnd, ::toX, ::toY, Color(0x8810B981), 1.2f)
            }
            if (OverlayLayer.HULL_SUITE in activeOverlays) {
                drawLineSeries(ov.hull55, safeStart, safeEnd, ::toX, ::toY, SpatialColors.BullBright, 2.0f)
            }
            if (OverlayLayer.SSL_HYBRID in activeOverlays) {
                drawLineSeries(ov.sslUp, safeStart, safeEnd, ::toX, ::toY, SpatialColors.BullEmerald, 1.4f)
                drawLineSeries(ov.sslDown, safeStart, safeEnd, ::toX, ::toY, SpatialColors.BearRose, 1.4f)
            }
            if (OverlayLayer.NQ_VECTOR_TREND in activeOverlays) {
                drawLineSeries(ov.vectorUpper, safeStart, safeEnd, ::toX, ::toY, SpatialColors.VectorViolet, 1.4f)
                drawLineSeries(ov.vectorLower, safeStart, safeEnd, ::toX, ::toY, SpatialColors.VectorViolet, 1.4f)
            }
            if (OverlayLayer.BOLLINGER in activeOverlays) {
                drawLineSeries(ov.bbUpper, safeStart, safeEnd, ::toX, ::toY, SpatialColors.IndigoBand.copy(alpha = 0.65f), 1.2f)
                drawLineSeries(ov.bbLower, safeStart, safeEnd, ::toX, ::toY, SpatialColors.IndigoBand.copy(alpha = 0.65f), 1.2f)
            }
            if (OverlayLayer.NQ_COMPRESSION_CORRIDOR in activeOverlays) {
                drawLineSeries(ov.donchianUpper, safeStart, safeEnd, ::toX, ::toY, Color(0xAA38BDF8), 1.2f)
                drawLineSeries(ov.donchianLower, safeStart, safeEnd, ::toX, ::toY, Color(0xAA38BDF8), 1.2f)
            }
            if (OverlayLayer.VWAP_96 in activeOverlays) {
                drawLineSeries(ov.vwap96, safeStart, safeEnd, ::toX, ::toY, Color(0x99EAB308), 1.6f)
            }
            if (OverlayLayer.SWING_AVWAP in activeOverlays) {
                drawLineSeries(ov.avwapHigh, safeStart, safeEnd, ::toX, ::toY, Color(0xCCF43F5E), 1.4f)
                drawLineSeries(ov.avwapLow, safeStart, safeEnd, ::toX, ::toY, Color(0xCC10B981), 1.4f)
            }
            if (OverlayLayer.KELTNER_MCGINLEY in activeOverlays) {
                drawLineSeries(ov.kcUpper, safeStart, safeEnd, ::toX, ::toY, Color(0x88F59E0B), 1.2f)
                drawLineSeries(ov.kcLower, safeStart, safeEnd, ::toX, ::toY, Color(0x88F59E0B), 1.2f)
                drawLineSeries(ov.mcg14, safeStart, safeEnd, ::toX, ::toY, SpatialColors.VectorViolet, 1.8f)
            }
            if (OverlayLayer.APEX_CONFLUENCE in activeOverlays) {
                for (i in safeStart until safeEnd - 1) {
                    val m1 = ov.apexMid.getOrNull(i) ?: continue
                    val m2 = ov.apexMid.getOrNull(i + 1) ?: continue
                    if (!m1.isFinite() || !m2.isFinite() || m1 <= 0.0 || m2 <= 0.0) continue
                    val d = ov.apexDir.getOrNull(i) ?: 0
                    val col = when (d) {
                        1 -> SpatialColors.BullBright
                        -1 -> SpatialColors.BearBright
                        else -> SpatialColors.SpatialCyan.copy(alpha = 0.72f)
                    }
                    drawLine(col, Offset(toX(i), toY(m1)), Offset(toX(i + 1), toY(m2)), strokeWidth = 2.2f)
                    if (i > 0 && d != 0 && d != (ov.apexDir.getOrNull(i - 1) ?: 0)) {
                        drawCircle(col, radius = 3.2.dp.toPx(), center = Offset(toX(i), toY(m1)))
                    }
                }
            }
            if (OverlayLayer.LIQUIDITY_VWAP_CLOUD in activeOverlays) {
                drawLineSeries(ov.vwap96, safeStart, safeEnd, ::toX, ::toY, SpatialColors.WarnAmber, 1.7f)
                drawLineSeries(ov.vwapCloudUp15, safeStart, safeEnd, ::toX, ::toY, SpatialColors.SpatialCyan.copy(alpha = 0.6f), 1.0f)
                drawLineSeries(ov.vwapCloudDn15, safeStart, safeEnd, ::toX, ::toY, SpatialColors.SpatialCyan.copy(alpha = 0.6f), 1.0f)
                drawLineSeries(ov.vwapCloudUp25, safeStart, safeEnd, ::toX, ::toY, SpatialColors.WarnAmber.copy(alpha = 0.55f), 1.0f, dashed = true)
                drawLineSeries(ov.vwapCloudDn25, safeStart, safeEnd, ::toX, ::toY, SpatialColors.WarnAmber.copy(alpha = 0.55f), 1.0f, dashed = true)
            }
            if (OverlayLayer.DUAL_ALPHA_TREND in activeOverlays) {
                for (i in safeStart until safeEnd - 1) {
                    val a1 = ov.alphaTrend.getOrNull(i) ?: continue
                    val a2 = ov.alphaTrend.getOrNull(i + 1) ?: continue
                    if (!a1.isFinite() || !a2.isFinite() || a1 <= 0.0 || a2 <= 0.0) continue
                    val d = ov.alphaTrendDir.getOrNull(i) ?: 0
                    val col = if (d >= 0) SpatialColors.BullEmerald else SpatialColors.BearRose
                    drawLine(col, Offset(toX(i), toY(a1)), Offset(toX(i + 1), toY(a2)), strokeWidth = 2.0f)
                    if (i > 0 && d != (ov.alphaTrendDir.getOrNull(i - 1) ?: d)) {
                        drawCircle(col, radius = 3.5.dp.toPx(), center = Offset(toX(i), toY(a1)))
                    }
                }
                drawLineSeries(ov.alphaTrendSig, safeStart, safeEnd, ::toX, ::toY, Color(0x88CBD5E1), 1.1f, dashed = true)
            }
            if (OverlayLayer.KALMAN_RIBBON in activeOverlays) {
                drawLineSeries(ov.kalmanLine, safeStart, safeEnd, ::toX, ::toY, SpatialColors.VectorViolet, 2.0f)
                drawLineSeries(ov.kalmanUpper, safeStart, safeEnd, ::toX, ::toY, SpatialColors.VectorViolet.copy(alpha = 0.45f), 1.0f, dashed = true)
                drawLineSeries(ov.kalmanLower, safeStart, safeEnd, ::toX, ::toY, SpatialColors.VectorViolet.copy(alpha = 0.45f), 1.0f, dashed = true)
            }

            // PASS 2C: Multi-Bar Auto Trendlines, Parallel Channel Fill, Touch Dots & Breakout Badges
            if (OverlayLayer.AUTO_TRENDLINES in activeOverlays && snapshot.geometry.trendLines.isNotEmpty()) {
                val plotBot = topMargin + plotHeight
                val lines = snapshot.geometry.trendLines

                // Subtle translucent channel corridor when top resistance & support trendlines share similar slope
                val topRes = lines.firstOrNull { it.isResistance && it.horizonLabel == "ANA" } ?: lines.firstOrNull { it.isResistance }
                val topSup = lines.firstOrNull { !it.isResistance && it.horizonLabel == "ANA" } ?: lines.firstOrNull { !it.isResistance }
                if (topRes != null && topSup != null) {
                    val rSlope = (topRes.endPrice - topRes.startPrice) / max(1, topRes.endIdx - topRes.startIdx)
                    val sSlope = (topSup.endPrice - topSup.startPrice) / max(1, topSup.endIdx - topSup.startIdx)
                    val avgPx = max(topRes.endPrice, topSup.endPrice).coerceAtLeast(1e-6)
                    val slopeDiffPct = abs(rSlope - sSlope) / avgPx
                    if (slopeDiffPct < 0.0025) {
                        val cStart = max(safeStart, max(topRes.startIdx, topSup.startIdx))
                        val cEnd = min(safeEnd - 1, min(topRes.endIdx, topSup.endIdx))
                        if (cEnd > cStart + 2) {
                            val rP1 = topRes.startPrice + rSlope * (cStart - topRes.startIdx)
                            val rP2 = topRes.startPrice + rSlope * (cEnd - topRes.startIdx)
                            val sP1 = topSup.startPrice + sSlope * (cStart - topSup.startIdx)
                            val sP2 = topSup.startPrice + sSlope * (cEnd - topSup.startIdx)
                            val chPath = Path().apply {
                                moveTo(toX(cStart), toY(rP1).coerceIn(topMargin, plotBot))
                                lineTo(toX(cEnd), toY(rP2).coerceIn(topMargin, plotBot))
                                lineTo(toX(cEnd), toY(sP2).coerceIn(topMargin, plotBot))
                                lineTo(toX(cStart), toY(sP1).coerceIn(topMargin, plotBot))
                                close()
                            }
                            drawPath(chPath, Color(0x0D22D3EE))
                        }
                    }
                }

                val tlPaint = Paint().apply {
                    isAntiAlias = true
                    textSize = 8.5.sp.toPx()
                    typeface = Typeface.create(monoTypeface, Typeface.BOLD)
                    textAlign = Paint.Align.RIGHT
                }
                val tlBgPaint = Paint().apply {
                    isAntiAlias = true
                    color = Color(0xCC06090F).toArgb()
                }
                val usedTlY = mutableListOf<Float>()

                for (tl in lines) {
                    val span = max(1, tl.endIdx - tl.startIdx)
                    val slope = (tl.endPrice - tl.startPrice) / span
                    val drawStartIdx = max(safeStart, tl.startIdx)
                    val drawEndIdx = min(safeEnd - 1, tl.endIdx)
                    if (drawEndIdx <= drawStartIdx) continue

                    val p1 = tl.startPrice + slope * (drawStartIdx - tl.startIdx)
                    val p2 = tl.startPrice + slope * (drawEndIdx - tl.startIdx)
                    val x1 = toX(drawStartIdx).coerceIn(0f, plotWidth)
                    val y1 = toY(p1).coerceIn(topMargin, plotBot)
                    val x2 = toX(drawEndIdx).coerceIn(0f, plotWidth)
                    val y2 = toY(p2).coerceIn(topMargin, plotBot)

                    val isMacro = tl.horizonLabel == "ANA"
                    val baseCol = when (tl.breakState) {
                        "BREAK_UP" -> SpatialColors.BullBright
                        "BREAK_DN" -> SpatialColors.BearBright
                        "RETEST" -> SpatialColors.WarnAmber
                        else -> if (tl.isResistance) SpatialColors.BearRose else SpatialColors.BullEmerald
                    }
                    val alpha = if (isMacro) 0.90f else 0.65f
                    val strokeW = if (tl.breakState != "ACTIVE") 2.2f else if (isMacro) 1.9f else 1.35f

                    drawLine(
                        color = baseCol.copy(alpha = alpha),
                        start = Offset(x1, y1),
                        end = Offset(x2, y2),
                        strokeWidth = strokeW,
                        pathEffect = if (!isMacro && tl.breakState == "ACTIVE") {
                            PathEffect.dashPathEffect(floatArrayOf(7f, 4f))
                        } else null
                    )

                    // Project subtle dashed ray to the right edge when latest bar is visible
                    if (drawEndIdx == tl.endIdx && x2 < plotWidth - 4f) {
                        val extraBars = (plotWidth - x2) / max(barStep, 1f)
                        val projP = p2 + slope * extraBars
                        val projY = toY(projP).coerceIn(topMargin, plotBot)
                        drawLine(
                            color = baseCol.copy(alpha = 0.42f),
                            start = Offset(x2, y2),
                            end = Offset(plotWidth, projY),
                            strokeWidth = 1.1f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
                        )
                    }

                    // Draw crisp touch-point dots along respected pivots
                    for (tIdx in tl.touchIndices) {
                        if (tIdx !in safeStart until safeEnd) continue
                        val ty = toY(tl.startPrice + slope * (tIdx - tl.startIdx))
                        if (ty !in topMargin..plotBot) continue
                        val tx = toX(tIdx)
                        drawCircle(Color(0xFF070B12), radius = 3.6.dp.toPx(), center = Offset(tx, ty))
                        drawCircle(baseCol, radius = 2.4.dp.toPx(), center = Offset(tx, ty))
                    }

                    // Compact collision-safe badge at right side of line
                    val stateTag = when (tl.breakState) {
                        "BREAK_UP" -> "KIR↑"
                        "BREAK_DN" -> "KIR↓"
                        "RETEST" -> "RTST"
                        else -> tl.horizonLabel
                    }
                    val badgeTxt = "${if (tl.isResistance) "R" else "D"}·${tl.touches}× $stateTag"
                    val labelY = reserveLabelY(y2 - 5.dp.toPx(), topMargin + 10f, plotBot - 6f, usedTlY, 13.dp.toPx())
                    val textW = tlPaint.measureText(badgeTxt)
                    val rightX = (plotWidth - 4.dp.toPx()).coerceAtLeast(textW + 10f)
                    drawContext.canvas.nativeCanvas.drawRoundRect(
                        rightX - textW - 6.dp.toPx(),
                        labelY - 8.5.dp.toPx(),
                        rightX + 2.dp.toPx(),
                        labelY + 2.5.dp.toPx(),
                        3.dp.toPx(),
                        3.dp.toPx(),
                        tlBgPaint
                    )
                    tlPaint.color = baseCol.toArgb()
                    drawContext.canvas.nativeCanvas.drawText(badgeTxt, rightX - 2.dp.toPx(), labelY, tlPaint)
                }
            }
            if (OverlayLayer.FORMATIONS in activeOverlays) {
                val formPaint = Paint().apply {
                    isAntiAlias = true
                    textSize = 9.sp.toPx()
                    typeface = Typeface.create(monoTypeface, Typeface.BOLD)
                }
                for (f in snapshot.geometry.formations) {
                    val col = when (f.bias) {
                        MarkerPolarity.BULL -> SpatialColors.BullEmerald
                        MarkerPolarity.BEAR -> SpatialColors.BearRose
                        MarkerPolarity.NEUTRAL -> SpatialColors.SpatialCyan
                    }
                    for (idx in 0 until f.points.size - 1) {
                        val p1 = f.points[idx]
                        val p2 = f.points[idx + 1]
                        drawLine(col, Offset(toX(p1.first), toY(p1.second)), Offset(toX(p2.first), toY(p2.second)), strokeWidth = 2.0f)
                    }
                    f.necklinePrice?.let { nk ->
                        val ny = toY(nk)
                        drawLine(col.copy(alpha = 0.7f), Offset(toX(f.points.first().first), ny), Offset(plotWidth, ny), strokeWidth = 1.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
                    }
                    val anchor = f.points.lastOrNull()
                    if (anchor != null && anchor.first in safeStart until safeEnd) {
                        formPaint.color = col.toArgb()
                        val ax = toX(anchor.first).coerceIn(12f, plotWidth - 95.dp.toPx())
                        val ay = (toY(anchor.second) - 8.dp.toPx()).coerceIn(topMargin + 12f, topMargin + plotHeight - 8f)
                        drawContext.canvas.nativeCanvas.drawText("${f.nameTr} Q${f.qualityQ}", ax, ay, formPaint)
                    }
                }
            }

            // PASS 2D: Trade Plan Lines + Right-Axis Level Pills
            if (OverlayLayer.TRADE_PLAN_LINES in activeOverlays) {
                snapshot.signal.plan?.let { plan ->
                    val slY = toY(plan.sl)
                    val tp1Y = toY(plan.tp1)
                    val tp2Y = toY(plan.tp2)
                    drawLine(SpatialColors.BearRose, Offset(0f, slY), Offset(plotWidth, slY), strokeWidth = 1.4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f)))
                    drawLine(SpatialColors.BullEmerald, Offset(0f, tp1Y), Offset(plotWidth, tp1Y), strokeWidth = 1.4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f)))
                    drawLine(Color(0xFF059669), Offset(0f, tp2Y), Offset(plotWidth, tp2Y), strokeWidth = 1.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f)))

                    drawAxisTag(plotWidth, slY, "SL ${NexusDecisionEngine.formatPx(plan.sl)}", SpatialColors.BearRose, rightAxisWidth, monoTypeface)
                    drawAxisTag(plotWidth, tp1Y, "TP1 ${NexusDecisionEngine.formatPx(plan.tp1)}", SpatialColors.BullEmerald, rightAxisWidth, monoTypeface)
                }
            }

            // PASS 2D-2: Active Position Lines (Entry / SL / TP1 / Liq) always visible when user is in a position
            if (activePosition != null && activePosition.symbol == snapshot.signal.symbol) {
                val entY = toY(activePosition.entryPrice)
                val posSlY = toY(activePosition.stopLoss)
                val posLiqY = toY(activePosition.liqPrice)
                drawLine(SpatialColors.SpatialCyan, Offset(0f, entY), Offset(plotWidth, entY), strokeWidth = 1.6f)
                drawAxisTag(plotWidth, entY, "GİRİŞ ${NexusDecisionEngine.formatPx(activePosition.entryPrice)}", SpatialColors.SpatialCyan, rightAxisWidth, monoTypeface)

                drawLine(SpatialColors.BearRose, Offset(0f, posSlY), Offset(plotWidth, posSlY), strokeWidth = 1.6f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 5f)))
                drawAxisTag(plotWidth, posSlY, "POZ SL ${NexusDecisionEngine.formatPx(activePosition.stopLoss)}", SpatialColors.BearRose, rightAxisWidth, monoTypeface)

                drawLine(SpatialColors.WarnAmber, Offset(0f, posLiqY), Offset(plotWidth, posLiqY), strokeWidth = 1.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)))
                drawAxisTag(plotWidth, posLiqY, "LIQ ${NexusDecisionEngine.formatPx(activePosition.liqPrice)}", SpatialColors.WarnAmber, rightAxisWidth, monoTypeface)
            }

            // PASS 2E: Priority-Filtered Chart Markers (capped at 8 visible markers per §11.4)
            if (OverlayLayer.COMBO_SIGNALS in activeOverlays) {
                val labelPaint = Paint().apply {
                    isAntiAlias = true
                    textSize = 9.5.sp.toPx()
                    typeface = Typeface.create(monoTypeface, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
                val usedY = mutableListOf<Float>()
                val visibleMarkers = snapshot.markers
                    .filter { it.barIdx in safeStart until safeEnd }
                    .sortedByDescending { it.priority }
                    .take(8)
                    .sortedBy { it.barIdx }
                for (m in visibleMarkers) {
                    val x = toX(m.barIdx)
                    val baseY = toY(m.price) + (if (m.isBelowBar) 16.dp.toPx() else -12.dp.toPx())
                    val y = reserveLabelY(baseY, topMargin + 8f, topMargin + plotHeight - 8f, usedY, 15.dp.toPx())
                    drawCircle(m.color, radius = if (m.isCircle) 4.dp.toPx() else 3.dp.toPx(), center = Offset(x, toY(m.price)))
                    labelPaint.color = m.color.toArgb()
                    drawContext.canvas.nativeCanvas.drawText(m.text, x, y, labelPaint)
                }
            }

            // PASS 2F: Dashed Live Close Price Line + High-Contrast Axis Tag (ALWAYS shown, even in Clean mode!)
            val latest = candles.last()
            val liveY = toY(latest.close).coerceIn(topMargin, topMargin + plotHeight)
            val liveColor = if (latest.close >= latest.open) SpatialColors.BullEmerald else SpatialColors.BearRose
            drawLine(
                liveColor.copy(alpha = 0.78f),
                Offset(0f, liveY),
                Offset(plotWidth, liveY),
                strokeWidth = 1.1f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f))
            )
            drawAxisTag(plotWidth, liveY, NexusDecisionEngine.formatPx(latest.close), liveColor, rightAxisWidth, monoTypeface)

            // Closest visible Fibonacci level right-axis tag (when clear of live/plan/position tags)
            if (OverlayLayer.AUTO_FIB in activeOverlays) {
                snapshot.geometry.autoFib?.let { fib ->
                    val plotBot = topMargin + plotHeight
                    val closestFib = fib.detailedLevels
                        .filter { toY(it.price) in topMargin..plotBot }
                        .minByOrNull { abs(it.price - latest.close) }
                    if (closestFib != null) {
                        val fy = toY(closestFib.price)
                        val minGapPx = 20.dp.toPx()
                        val busyYs = mutableListOf(liveY)
                        if (OverlayLayer.TRADE_PLAN_LINES in activeOverlays) {
                            snapshot.signal.plan?.let { p ->
                                busyYs.add(toY(p.sl))
                                busyYs.add(toY(p.tp1))
                            }
                        }
                        if (activePosition != null && activePosition.symbol == snapshot.signal.symbol) {
                            busyYs.add(toY(activePosition.entryPrice))
                            busyYs.add(toY(activePosition.stopLoss))
                            busyYs.add(toY(activePosition.liqPrice))
                        }
                        if (busyYs.none { abs(it - fy) < minGapPx }) {
                            val tagColor = when (closestFib.role) {
                                FibLevelRole.GOLDEN_POCKET -> SpatialColors.WarnAmber
                                FibLevelRole.SUPPORT -> SpatialColors.BullEmerald
                                FibLevelRole.RESISTANCE -> SpatialColors.BearRose
                                FibLevelRole.EXTENSION -> SpatialColors.VectorViolet
                                FibLevelRole.PIVOT -> SpatialColors.SpatialCyan
                            }
                            val compactLbl = "F${closestFib.label.replace(".", "")}"
                            drawAxisTag(plotWidth, fy, compactLbl, tagColor, rightAxisWidth, monoTypeface)
                        }
                    }
                }
            }

            // PASS 2G: Crosshair
            if (crosshairIdx != null && crosshairIdx in safeStart until safeEnd) {
                val cx = toX(crosshairIdx)
                val cy = toY(candles[crosshairIdx].close)
                drawLine(Color(0x99CBD5E1), Offset(cx, topMargin), Offset(cx, size.height - timeAxisHeight), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
                drawLine(Color(0x99CBD5E1), Offset(0f, cy), Offset(plotWidth, cy), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
            }
        }

        // Top-left Live / Crosshair OHLC HUD + Binance-style inline indicator legend
        val hudIdx = (crosshairIdx ?: candles.lastIndex).coerceIn(0, (candles.size - 1).coerceAtLeast(0))
        val hudCandle = candles.getOrNull(hudIdx)
        if (hudCandle != null) {
            val isBull = hudCandle.close >= hudCandle.open
            val deltaPct = if (hudCandle.open > 0) ((hudCandle.close - hudCandle.open) / hudCandle.open) * 100.0 else 0.0
            androidx.compose.foundation.layout.Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(horizontal = 8.dp, vertical = 5.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xCC0A1120))
                        .border(0.6.dp, if (crosshairIdx != null) SpatialColors.RimCyan else Color(0x3394A3B8), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    if (crosshairIdx != null) {
                        Text(timeFmt.format(Date(hudCandle.time * 1000L)), fontFamily = JetBrainsMonoFamily, fontSize = 9.sp, color = SpatialColors.SpatialCyan)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        "O:${NexusDecisionEngine.formatPx(hudCandle.open)} H:${NexusDecisionEngine.formatPx(hudCandle.high)} L:${NexusDecisionEngine.formatPx(hudCandle.low)} C:${NexusDecisionEngine.formatPx(hudCandle.close)}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 9.sp,
                        color = SpatialColors.TextPrimary
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "${"%+.2f".format(deltaPct)}%",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.sp,
                        color = if (isBull) SpatialColors.BullEmerald else SpatialColors.BearRose
                    )
                }

                // Inline live overlay readout (Binance-style)
                val legendItems = remember(hudIdx, snapshot.overlays, snapshot.geometry.autoFib, activeOverlays) {
                    val ov = snapshot.overlays
                    buildList {
                        if (OverlayLayer.AUTO_FIB in activeOverlays) {
                            snapshot.geometry.autoFib?.let { fib ->
                                val txt = fib.activeZoneLabel?.let { "FIB $it · Q${fib.swingQuality}" }
                                    ?: "FIB Q${fib.swingQuality}"
                                val col = if (fib.activeZoneLabel?.contains("ALTIN") == true) {
                                    SpatialColors.WarnAmber
                                } else {
                                    SpatialColors.SpatialCyan
                                }
                                add(txt to col)
                            }
                        }
                        if (OverlayLayer.APEX_CONFLUENCE in activeOverlays) ov.apexMid.getOrNull(hudIdx)?.takeIf { it.isFinite() }?.let { add("APEX ${NexusDecisionEngine.formatPx(it)}" to if ((ov.apexDir.getOrNull(hudIdx) ?: 0) >= 0) SpatialColors.BullBright else SpatialColors.BearBright) }
                        if (OverlayLayer.LIQUIDITY_VWAP_CLOUD in activeOverlays) ov.vwap96.getOrNull(hudIdx)?.takeIf { it.isFinite() }?.let { add("VWAP± ${NexusDecisionEngine.formatPx(it)}" to SpatialColors.WarnAmber) }
                        if (OverlayLayer.DUAL_ALPHA_TREND in activeOverlays) ov.alphaTrend.getOrNull(hudIdx)?.takeIf { it.isFinite() }?.let { add("αT ${NexusDecisionEngine.formatPx(it)}" to if ((ov.alphaTrendDir.getOrNull(hudIdx) ?: 0) >= 0) SpatialColors.BullEmerald else SpatialColors.BearRose) }
                        if (OverlayLayer.KALMAN_RIBBON in activeOverlays) ov.kalmanLine.getOrNull(hudIdx)?.takeIf { it.isFinite() }?.let { add("KLMN ${NexusDecisionEngine.formatPx(it)}" to SpatialColors.VectorViolet) }
                        if (OverlayLayer.EMA_SET in activeOverlays) ov.ema21.getOrNull(hudIdx)?.takeIf { it.isFinite() }?.let { add("EMA21 ${NexusDecisionEngine.formatPx(it)}" to SpatialColors.WarnAmber) }
                        if (OverlayLayer.SUPERTREND in activeOverlays) ov.supertrendLine.getOrNull(hudIdx)?.takeIf { it.isFinite() }?.let { add("ST ${NexusDecisionEngine.formatPx(it)}" to if ((ov.supertrendDir.getOrNull(hudIdx) ?: 1) > 0) SpatialColors.BullEmerald else SpatialColors.BearRose) }
                        if (OverlayLayer.NQ_KERNEL_FUSION_PRO in activeOverlays) ov.kernelBase.getOrNull(hudIdx)?.takeIf { it.isFinite() }?.let { add("KRNL ${NexusDecisionEngine.formatPx(it)}" to SpatialColors.SpatialCyan) }
                        if (OverlayLayer.VWAP_96 in activeOverlays && OverlayLayer.LIQUIDITY_VWAP_CLOUD !in activeOverlays) ov.vwap96.getOrNull(hudIdx)?.takeIf { it.isFinite() }?.let { add("VWAP ${NexusDecisionEngine.formatPx(it)}" to SpatialColors.WarnAmber) }
                    }.take(5)
                }
                if (legendItems.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .padding(top = 2.dp, start = 2.dp)
                            .horizontalScroll(rememberScrollState())
                    ) {
                        legendItems.forEach { (txt, col) ->
                            Text(
                                text = txt,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 8.5.sp,
                                color = col,
                                modifier = Modifier
                                    .padding(end = 6.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color(0x99050811))
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
            }
        }

        // Fit / Reset Zoom floating pill when panned or zoomed
        if (isPannedOrZoomed && onResetZoom != null) {
            Text(
                text = "Oto Ölçek",
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 10.sp,
                color = SpatialColors.SpatialCyan,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 78.dp, bottom = 26.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xD90E172A))
                    .border(0.75.dp, SpatialColors.RimCyan, RoundedCornerShape(8.dp))
                    .clickable(onClick = onResetZoom)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

private fun DrawScope.drawAxisTag(
    plotWidth: Float,
    y: Float,
    label: String,
    bgColor: Color,
    axisWidth: Float,
    monoTypeface: Typeface
) {
    val boxH = 16.dp.toPx()
    val top = (y - boxH / 2f).coerceIn(2f, size.height - boxH - 2f)
    drawRoundRect(
        color = bgColor,
        topLeft = Offset(plotWidth + 2.dp.toPx(), top),
        size = Size(axisWidth - 4.dp.toPx(), boxH),
        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
    )
    val p = Paint().apply {
        isAntiAlias = true
        color = Color(0xFF050811).toArgb()
        textSize = 9.sp.toPx()
        typeface = Typeface.create(monoTypeface, Typeface.BOLD)
    }
    drawContext.canvas.nativeCanvas.drawText(label, plotWidth + 5.dp.toPx(), top + boxH * 0.72f, p)
}

private fun DrawScope.drawLineSeries(
    data: DoubleArray,
    startIdx: Int,
    endIdx: Int,
    toX: (Int) -> Float,
    toY: (Double) -> Float,
    color: Color,
    strokeWidth: Float,
    dashed: Boolean = false
) {
    val path = Path()
    var started = false
    for (i in startIdx until endIdx) {
        val v = data.getOrNull(i) ?: continue
        if (!v.isFinite() || v <= 0.0) {
            started = false
            continue
        }
        val x = toX(i)
        val y = toY(v)
        if (!started) {
            path.moveTo(x, y)
            started = true
        } else {
            path.lineTo(x, y)
        }
    }
    drawPath(
        path = path,
        color = color,
        style = Stroke(
            width = strokeWidth,
            pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(8f, 6f)) else null
        )
    )
}

private fun DrawScope.drawRibbonBand(
    upper: DoubleArray,
    lower: DoubleArray,
    startIdx: Int,
    endIdx: Int,
    toX: (Int) -> Float,
    toY: (Double) -> Float,
    fillColor: Color
) {
    if (endIdx - startIdx < 2) return
    val path = Path()
    var hasValid = false
    for (i in startIdx until endIdx) {
        val u = upper.getOrNull(i) ?: continue
        if (!u.isFinite() || u <= 0.0) continue
        val x = toX(i)
        val y = toY(u)
        if (!hasValid) { path.moveTo(x, y); hasValid = true } else path.lineTo(x, y)
    }
    if (!hasValid) return
    for (i in (endIdx - 1) downTo startIdx) {
        val l = lower.getOrNull(i) ?: continue
        if (!l.isFinite() || l <= 0.0) continue
        path.lineTo(toX(i), toY(l))
    }
    path.close()
    drawPath(path = path, color = fillColor)
}

private fun reserveLabelY(
    desiredY: Float,
    minY: Float,
    maxY: Float,
    usedY: MutableList<Float>,
    minGap: Float
): Float {
    val base = desiredY.coerceIn(minY, maxY)
    for (step in 0..8) {
        val offset = ((step + 1) / 2) * minGap
        val cand = if (step == 0) base else if (step % 2 == 1) base - offset else base + offset
        if (cand in minY..maxY && usedY.none { abs(it - cand) < minGap }) {
            usedY.add(cand)
            return cand
        }
    }
    usedY.add(base)
    return base
}
