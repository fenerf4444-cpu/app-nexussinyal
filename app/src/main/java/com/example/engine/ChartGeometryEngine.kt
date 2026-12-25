package com.example.engine

import com.example.model.AutoFibGeo
import com.example.model.Candle
import com.example.model.FibLevelDetail
import com.example.model.FibLevelRole
import com.example.model.FormationPattern
import com.example.model.GeometryBundle
import com.example.model.MarketRegime
import com.example.model.MarkerPolarity
import com.example.model.SmcZoneGeo
import com.example.model.SrZoneGeo
import com.example.model.TrendLineGeo
import com.example.model.VolumeProfileGeo
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class PivotPoint(val idx: Int, val price: Double, val isHigh: Boolean)

object ChartGeometryEngine {

    fun extractCausalPivots(candles: List<Candle>, radius: Int): List<PivotPoint> {
        val out = mutableListOf<PivotPoint>()
        if (candles.size < radius * 2 + 2) return out
        for (i in radius * 2 until candles.size) {
            if (!candles[i].isClosed) continue
            val p = i - radius
            var isHi = true
            var isLo = true
            val pHi = candles[p].high
            val pLo = candles[p].low
            for (k in p - radius..p + radius) {
                if (k == p) continue
                if (candles[k].high > pHi) isHi = false
                if (candles[k].low < pLo) isLo = false
            }
            if (isHi) out.add(PivotPoint(p, pHi, true))
            if (isLo) out.add(PivotPoint(p, pLo, false))
        }
        return out
    }

    fun analyzeGeometry(
        candles: List<Candle>,
        regime: MarketRegime,
        htfBullBias: Int
    ): GeometryBundle {
        val closed = candles.filter { it.isClosed }
        if (closed.size < 35) {
            return GeometryBundle(emptyList(), emptyList(), null, null, emptyList(), emptyList(), null)
        }
        val n = closed.size
        val high = MathIndicators.extractHigh(closed)
        val low = MathIndicators.extractLow(closed)
        val close = MathIndicators.extractClose(closed)
        val volume = MathIndicators.extractVolume(closed)
        val dynAtr = MathIndicators.calcParkinsonAtr(high, low, close, 14)
        val rvol = MathIndicators.calcRVOL(volume, 20)
        val curAtr = max(dynAtr.last(), close.last() * 0.002)

        val majorPivots = extractCausalPivots(closed, radius = 4)
        val minorPivots = extractCausalPivots(closed, radius = 2)
        val trendLines = buildTrendLines(closed, majorPivots, minorPivots, curAtr)
        val srZones = buildSrZones(closed, majorPivots, curAtr)
        val vp = buildVolumeProfile(closed)
        val smc = buildSmcZones(closed, dynAtr)
        val autoFib = buildAutoFib(closed, majorPivots, curAtr, srZones, vp, smc)
        val bosChoch = detectBosChochSweep(closed, majorPivots, rvol, curAtr)
        val formations = detectFormations(closed, majorPivots, rvol, curAtr, regime, htfBullBias)

        return GeometryBundle(
            trendLines = trendLines,
            srZones = srZones,
            autoFib = autoFib,
            volumeProfile = vp,
            smcZones = smc,
            formations = formations,
            latestBosChoch = bosChoch
        )
    }

    private fun buildTrendLines(
        candles: List<Candle>,
        majorPivots: List<PivotPoint>,
        minorPivots: List<PivotPoint>,
        dynAtr: Double
    ): List<TrendLineGeo> {
        val n = candles.size
        val out = mutableListOf<TrendLineGeo>()
        val latest = candles.last()
        val prev = if (n >= 2) candles[n - 2] else latest

        fun scanPool(
            isRes: Boolean,
            pivots: List<PivotPoint>,
            lookback: Int,
            minSpan: Int,
            maxViolations: Int,
            horizonLabel: String
        ): List<TrendLineGeo> {
            val pts = pivots.filter { it.isHigh == isRes && it.idx >= max(0, n - lookback) }
            if (pts.size < 2) return emptyList()
            val candidates = mutableListOf<TrendLineGeo>()
            val tol = max(dynAtr * 0.36, latest.close * 0.0014)
            // Keep candidate pairing bounded on very long histories for smooth frame times
            val sampledPts = if (pts.size > 28) pts.takeLast(28) else pts
            val endIdx = n - 1
            for (a in 0 until sampledPts.size - 1) {
                for (b in a + 1 until sampledPts.size) {
                    val p1 = sampledPts[a]
                    val p2 = sampledPts[b]
                    val span = p2.idx - p1.idx
                    if (span < minSpan) continue
                    val slope = (p2.price - p1.price) / span
                    if (abs(slope) > dynAtr * 1.05) continue

                    val touchIndices = mutableListOf<Int>()
                    var violations = 0
                    var lastTouchIdx = p1.idx
                    for (idx in p1.idx..endIdx) {
                        val lineY = p1.price + slope * (idx - p1.idx)
                        val px = if (isRes) candles[idx].high else candles[idx].low
                        if (abs(px - lineY) <= tol) {
                            // Cluster adjacent bars into a single distinct touch when >= 4 bars apart
                            if (touchIndices.isEmpty() || idx - lastTouchIdx >= 4) {
                                touchIndices.add(idx)
                                lastTouchIdx = idx
                            }
                        }
                        val close = candles[idx].close
                        // Allow breakout on the latest 3 bars so freshly broken lines remain visible!
                        if (idx < endIdx - 3) {
                            if (isRes && close > lineY + tol * 1.45) violations++
                            if (!isRes && close < lineY - tol * 1.45) violations++
                        }
                    }

                    val touches = touchIndices.size
                    if (violations > maxViolations || touches < 2) continue

                    val endPrice = p1.price + slope * (endIdx - p1.idx)
                    if (!endPrice.isFinite() || endPrice <= 0.0) continue

                    // Detect live breakout / retest against latest closed candles
                    val prevLineY = p1.price + slope * (max(0, endIdx - 1) - p1.idx)
                    val breakState = when {
                        isRes && latest.close > endPrice + tol * 0.45 && prev.close <= prevLineY + tol * 0.6 -> "BREAK_UP"
                        isRes && latest.close > endPrice + tol * 0.25 && latest.low <= endPrice + tol * 0.8 -> "RETEST"
                        !isRes && latest.close < endPrice - tol * 0.45 && prev.close >= prevLineY - tol * 0.6 -> "BREAK_DN"
                        !isRes && latest.close < endPrice - tol * 0.25 && latest.high >= endPrice - tol * 0.8 -> "RETEST"
                        else -> "ACTIVE"
                    }

                    val spanScore = (span / 18.0).coerceAtMost(8.0)
                    val touchScore = touches * 2.8
                    val breakBonus = if (breakState != "ACTIVE") 2.2 else 0.0
                    val violationPenalty = violations * 1.25
                    val staleness = ((endIdx - p2.idx) / 45.0).coerceAtMost(2.5)
                    val slopePenalty = (abs(slope) / max(dynAtr, 1e-9)) * 1.8
                    val quality = touchScore + spanScore + breakBonus - violationPenalty - staleness - slopePenalty

                    if (quality >= 6.8) {
                        candidates.add(
                            TrendLineGeo(
                                isResistance = isRes,
                                startIdx = p1.idx,
                                endIdx = endIdx,
                                startPrice = p1.price,
                                endPrice = endPrice,
                                touches = touches,
                                quality = quality,
                                touchIndices = touchIndices.take(10),
                                breakState = breakState,
                                horizonLabel = horizonLabel
                            )
                        )
                    }
                }
            }
            return candidates.sortedByDescending { it.quality }
        }

        fun pickDistinct(isRes: Boolean): List<TrendLineGeo> {
            val macro = scanPool(isRes, majorPivots, lookback = 450, minSpan = 28, maxViolations = 4, horizonLabel = "ANA")
            val active = scanPool(isRes, minorPivots, lookback = 180, minSpan = 10, maxViolations = 2, horizonLabel = "ARA")
            val merged = (macro + active).sortedByDescending { it.quality }
            val chosen = mutableListOf<TrendLineGeo>()
            val endTol = max(dynAtr * 0.65, latest.close * 0.003)
            for (cand in merged) {
                val overlaps = chosen.any { ex ->
                    val exSlope = (ex.endPrice - ex.startPrice) / max(1, ex.endIdx - ex.startIdx)
                    val cSlope = (cand.endPrice - cand.startPrice) / max(1, cand.endIdx - cand.startIdx)
                    abs(ex.endPrice - cand.endPrice) <= endTol && abs(exSlope - cSlope) <= dynAtr * 0.08
                }
                if (!overlaps) {
                    chosen.add(cand)
                    if (chosen.size >= 3) break
                }
            }
            return chosen
        }

        out.addAll(pickDistinct(true))
        out.addAll(pickDistinct(false))
        return out
    }

    private fun buildSrZones(candles: List<Candle>, pivots: List<PivotPoint>, dynAtr: Double): List<SrZoneGeo> {
        val lastPrice = candles.last().close
        val tol = dynAtr * 0.45
        val recent = pivots.filter { it.idx >= max(0, candles.size - 360) }
        val clusters = mutableListOf<MutableList<PivotPoint>>()
        for (p in recent) {
            val match = clusters.firstOrNull { cl -> abs(cl.map { it.price }.average() - p.price) <= tol }
            if (match != null) match.add(p) else clusters.add(mutableListOf(p))
        }
        val zones = clusters.filter { it.size >= 2 }.map { cl ->
            val mid = cl.map { it.price }.average()
            val top = cl.maxOf { it.price } + tol * 0.25
            val bot = cl.minOf { it.price } - tol * 0.25
            val isRes = mid >= lastPrice
            SrZoneGeo(isRes, top, bot, mid, cl.size, if (isRes) "R" else "D")
        }
        val res = zones.filter { it.isResistance }.sortedBy { abs(it.mid - lastPrice) }.take(2)
            .mapIndexed { idx, z -> z.copy(label = "R${idx + 1}") }
        val sup = zones.filter { !it.isResistance }.sortedBy { abs(it.mid - lastPrice) }.take(2)
            .mapIndexed { idx, z -> z.copy(label = "D${idx + 1}") }
        return res + sup
    }

    private fun buildAutoFib(
        candles: List<Candle>,
        pivots: List<PivotPoint>,
        dynAtr: Double,
        srZones: List<SrZoneGeo>,
        vp: VolumeProfileGeo?,
        smcZones: List<SmcZoneGeo>
    ): AutoFibGeo? {
        val n = candles.size
        if (n < 20) return null

        // Select strongest recent swing impulse (prefer >= 240-bar window for deeper structural anchors)
        var recent = pivots.filter { it.idx >= max(0, n - 240) }
        var hi = recent.filter { it.isHigh }.maxByOrNull { it.price }
        var lo = recent.filter { !it.isHigh }.minByOrNull { it.price }
        if (hi == null || lo == null || hi.price <= lo.price || abs(hi.idx - lo.idx) < 5) {
            recent = pivots
            hi = recent.filter { it.isHigh }.maxByOrNull { it.price }
            lo = recent.filter { !it.isHigh }.minByOrNull { it.price }
        }
        if (hi == null || lo == null || hi.price <= lo.price || abs(hi.idx - lo.idx) < 5) return null

        val diff = hi.price - lo.price
        val isUp = lo.idx < hi.idx
        val latestClose = candles.last().close
        val impulseStartIdx = min(lo.idx, hi.idx)
        val retracementStartIdx = max(lo.idx, hi.idx)
        val impulseRangePct = if (lo.price > 0.0) (diff / lo.price) * 100.0 else 0.0

        val ratioSpecs = listOf(
            "0.0" to 0.0,
            "0.236" to 0.236,
            "0.382" to 0.382,
            "0.5" to 0.5,
            "0.618" to 0.618,
            "0.65" to 0.65,
            "0.786" to 0.786,
            "1.0" to 1.0,
            "1.272" to 1.272,
            "1.618" to 1.618
        )

        val levelTol = max(dynAtr * 0.26, latestClose * 0.0012)
        val confTol = max(dynAtr * 0.45, latestClose * 0.0020)

        val detailedLevels = ratioSpecs.map { (lbl, ratio) ->
            val px = if (isUp) hi.price - diff * ratio else lo.price + diff * ratio

            // Count historical touches and clean rejections after impulse completed
            var touches = 0
            var rejections = 0
            val scanStart = retracementStartIdx.coerceIn(0, n - 1)
            for (i in scanStart until n) {
                val c = candles[i]
                if (c.low <= px + levelTol && c.high >= px - levelTol) {
                    touches++
                    val defendedFromAbove = c.low <= px + levelTol && c.close >= px
                    val defendedFromBelow = c.high >= px - levelTol && c.close <= px
                    if ((latestClose >= px && defendedFromAbove) || (latestClose < px && defendedFromBelow)) {
                        rejections++
                    }
                }
            }

            // Detect quantitative structural confluence with S/R zones, Volume Profile, and OB/FVG
            val confNotes = mutableListOf<String>()
            if (srZones.any { abs(it.mid - px) <= confTol || px in it.bottom..it.top }) {
                confNotes.add("S/R")
            }
            if (vp != null) {
                when {
                    abs(vp.poc - px) <= confTol -> confNotes.add("POC")
                    abs(vp.vah - px) <= confTol -> confNotes.add("VAH")
                    abs(vp.valPrice - px) <= confTol -> confNotes.add("VAL")
                }
            }
            if (smcZones.any { px in (it.bottom - levelTol * 0.5)..(it.top + levelTol * 0.5) }) {
                val hitLabel = smcZones.first { px in (it.bottom - levelTol * 0.5)..(it.top + levelTol * 0.5) }.label
                confNotes.add(if (hitLabel.startsWith("OB")) "OB" else "FVG")
            }

            val role = when {
                ratio >= 1.2 -> FibLevelRole.EXTENSION
                lbl == "0.618" || lbl == "0.65" -> FibLevelRole.GOLDEN_POCKET
                abs(latestClose - px) <= max(dynAtr * 0.16, latestClose * 0.0008) -> FibLevelRole.PIVOT
                px < latestClose -> FibLevelRole.SUPPORT
                else -> FibLevelRole.RESISTANCE
            }

            val ratioImportance = when (lbl) {
                "0.618", "0.65" -> 42
                "0.5", "0.382" -> 34
                "0.786", "1.272", "1.618" -> 30
                "0.236" -> 22
                else -> 26
            }
            val touchBonus = (touches * 8).coerceAtMost(24)
            val rejectBonus = (rejections * 5).coerceAtMost(15)
            val confBonus = (confNotes.size * 12).coerceAtMost(24)
            val strength = (ratioImportance + touchBonus + rejectBonus + confBonus).coerceIn(0, 100)

            FibLevelDetail(
                label = lbl,
                ratio = ratio,
                price = px,
                role = role,
                touchCount = touches,
                rejectionCount = rejections,
                hasConfluence = confNotes.isNotEmpty(),
                confluenceNote = if (confNotes.isNotEmpty()) confNotes.take(2).joinToString("+") else null,
                strengthScore = strength
            )
        }

        // Determine active zone nearest to current price
        val nearest = detailedLevels.minByOrNull { abs(it.price - latestClose) }
        val p618 = detailedLevels.firstOrNull { it.label == "0.618" }?.price
        val p65 = detailedLevels.firstOrNull { it.label == "0.65" }?.price
        val inGoldenPocket = p618 != null && p65 != null &&
            latestClose in (min(p618, p65) - levelTol * 0.4)..(max(p618, p65) + levelTol * 0.4)
        val activeZoneLabel = when {
            inGoldenPocket -> "0.618-0.65 ALTIN CEP"
            nearest != null && abs(nearest.price - latestClose) <= confTol -> {
                val conf = nearest.confluenceNote?.let { " · $it" } ?: ""
                "${nearest.label} ${nearest.role.shortTag}$conf"
            }
            else -> nearest?.let { "${it.label} yakın" }
        }

        val atrSpan = diff / max(dynAtr, 1e-9)
        val recencyPenalty = ((n - 1 - impulseStartIdx) / 6.0).coerceIn(0.0, 20.0)
        val totalConfluenceLevels = detailedLevels.count { it.hasConfluence }
        val swingQuality = (
            (atrSpan * 10.0).coerceIn(15.0, 50.0) +
                (totalConfluenceLevels * 8.0).coerceAtMost(32.0) +
                (20.0 - recencyPenalty)
            ).toInt().coerceIn(0, 100)

        return AutoFibGeo(
            swingHighIdx = hi.idx,
            swingLowIdx = lo.idx,
            highPrice = hi.price,
            lowPrice = lo.price,
            isUptrend = isUp,
            levels = detailedLevels.map { it.label to it.price },
            detailedLevels = detailedLevels,
            activeZoneLabel = activeZoneLabel,
            impulseRangePct = impulseRangePct,
            swingQuality = swingQuality
        )
    }

    private fun buildVolumeProfile(candles: List<Candle>): VolumeProfileGeo? {
        val slice = candles.takeLast(min(200, candles.size))
        if (slice.size < 20) return null
        val minP = slice.minOf { it.low }
        val maxP = slice.maxOf { it.high }
        val span = maxP - minP
        if (span <= 1e-12) return null
        val binsCount = 24
        val step = span / binsCount
        val volBins = DoubleArray(binsCount)
        for (c in slice) {
            val mid = (c.high + c.low + c.close) / 3.0
            val idx = ((mid - minP) / step).toInt().coerceIn(0, binsCount - 1)
            volBins[idx] += c.volume
        }
        val maxVol = volBins.maxOrNull() ?: 1.0
        val pocIdx = volBins.indices.maxByOrNull { volBins[it] } ?: 0
        val totalVol = volBins.sum()
        var accVol = volBins[pocIdx]
        var loIdx = pocIdx
        var hiIdx = pocIdx
        while (accVol < totalVol * 0.70 && (loIdx > 0 || hiIdx < binsCount - 1)) {
            val leftV = if (loIdx > 0) volBins[loIdx - 1] else -1.0
            val rightV = if (hiIdx < binsCount - 1) volBins[hiIdx + 1] else -1.0
            if (rightV >= leftV && hiIdx < binsCount - 1) {
                hiIdx++
                accVol += volBins[hiIdx]
            } else if (loIdx > 0) {
                loIdx--
                accVol += volBins[loIdx]
            } else break
        }
        val bins = (0 until binsCount).map { i ->
            (minP + (i + 0.5) * step) to (if (maxVol > 0) volBins[i] / maxVol else 0.0)
        }
        return VolumeProfileGeo(
            poc = minP + (pocIdx + 0.5) * step,
            vah = minP + (hiIdx + 1.0) * step,
            valPrice = minP + loIdx * step,
            bins = bins
        )
    }

    private fun buildSmcZones(candles: List<Candle>, atr: DoubleArray): List<SmcZoneGeo> {
        val out = mutableListOf<SmcZoneGeo>()
        val n = candles.size
        val start = max(2, n - 50)
        for (i in n - 1 downTo start) {
            if (out.size >= 4) break
            if (candles[i].low > candles[i - 2].high + atr[i] * 0.12) {
                out.add(SmcZoneGeo("FVG+", true, candles[i].low, candles[i - 2].high, i - 1))
                continue
            }
            if (candles[i].high < candles[i - 2].low - atr[i] * 0.12) {
                out.add(SmcZoneGeo("FVG-", false, candles[i - 2].low, candles[i].high, i - 1))
                continue
            }
            if (i < n - 1 && candles[i - 1].close < candles[i - 1].open &&
                candles[i].close - candles[i].open > atr[i] * 1.1
            ) {
                out.add(SmcZoneGeo("OB+", true, candles[i - 1].high, candles[i - 1].low, i - 1))
            } else if (i < n - 1 && candles[i - 1].close > candles[i - 1].open &&
                candles[i].open - candles[i].close > atr[i] * 1.1
            ) {
                out.add(SmcZoneGeo("OB-", false, candles[i - 1].high, candles[i - 1].low, i - 1))
            }
        }
        return out.take(3)
    }

    private fun detectBosChochSweep(
        candles: List<Candle>,
        pivots: List<PivotPoint>,
        rvol: DoubleArray,
        dynAtr: Double
    ): String? {
        val n = candles.size
        val last = candles.last()
        val lastHi = pivots.lastOrNull { it.isHigh && it.idx < n - 2 }
        val lastLo = pivots.lastOrNull { !it.isHigh && it.idx < n - 2 }

        if (lastHi != null && last.high > lastHi.price && last.close < lastHi.price && rvol.last() >= 1.25) {
            return "SWEEP_UP"
        }
        if (lastLo != null && last.low < lastLo.price && last.close > lastLo.price && rvol.last() >= 1.25) {
            return "SWEEP_DOWN"
        }
        val prevHi = pivots.filter { it.isHigh && it.idx < n - 2 }.takeLast(2)
        val prevLo = pivots.filter { !it.isHigh && it.idx < n - 2 }.takeLast(2)
        if (lastHi != null && last.close > lastHi.price + dynAtr * 0.05) {
            val wasDowntrend = prevHi.size == 2 && prevHi[1].price < prevHi[0].price
            return if (wasDowntrend) "CHoCH↑" else "BOS↑"
        }
        if (lastLo != null && last.close < lastLo.price - dynAtr * 0.05) {
            val wasUptrend = prevLo.size == 2 && prevLo[1].price > prevLo[0].price
            return if (wasUptrend) "CHoCH↓" else "BOS↓"
        }
        return null
    }

    // Expanded Multi-Scale Formation Engine: Classic (W/M, OBO/TOBO, Triangles, Wedges, Channels), Flag/Pennant, Candlestick (Engulfing, Star, Pinbar)
    private fun detectFormations(
        candles: List<Candle>,
        pivots: List<PivotPoint>,
        rvol: DoubleArray,
        dynAtr: Double,
        regime: MarketRegime,
        htfBullBias: Int
    ): List<FormationPattern> {
        val n = candles.size
        val last = candles.last()
        val out = mutableListOf<FormationPattern>()
        val recentPivots = pivots.filter { it.idx >= max(0, n - 110) }
        val highs = recentPivots.filter { it.isHigh }
        val lows = recentPivots.filter { !it.isHigh }

        // 1) Inverse Head & Shoulders (TOBO) & Head & Shoulders (OBO)
        if (lows.size >= 3 && highs.size >= 2) {
            val l1 = lows[lows.size - 3]
            val head = lows[lows.size - 2]
            val l3 = lows.last()
            val n1 = highs.lastOrNull { it.idx in (l1.idx + 1) until head.idx }
            val n2 = highs.lastOrNull { it.idx in (head.idx + 1) until l3.idx }
            if (n1 != null && n2 != null && head.price < min(l1.price, l3.price) - dynAtr * 0.4 &&
                abs(l1.price - l3.price) <= dynAtr * 1.6
            ) {
                val neckPx = (n1.price + n2.price) * 0.5
                val height = neckPx - head.price
                val breakout = last.close > neckPx + dynAtr * 0.25
                val sym = (1.0 - abs(l1.price - l3.price) / max(dynAtr * 1.6, 1e-9)).coerceIn(0.0, 1.0)
                val q = (25 * sym + 20 * 0.90 + 20 * (if (rvol.last() >= 1.2) 0.95 else 0.6) + 20 * (if (breakout) 1.0 else 0.45) + 15 * (if (htfBullBias >= 0) 0.9 else 0.55)).toInt()
                out.add(
                    FormationPattern(
                        id = "INV_HEAD_SHOULDERS",
                        nameTr = "TOBO (Ters Omuz Baş Omuz)",
                        category = "MAKRO",
                        bias = MarkerPolarity.BULL,
                        points = listOf(l1.idx to l1.price, n1.idx to n1.price, head.idx to head.price, n2.idx to n2.price, l3.idx to l3.price),
                        necklinePrice = neckPx,
                        targetPrice = neckPx + height,
                        invalidationPrice = l3.price - dynAtr * 0.4,
                        qualityQ = q.coerceIn(0, 100),
                        isBreakoutConfirmed = breakout
                    )
                )
            }
        }
        if (highs.size >= 3 && lows.size >= 2) {
            val h1 = highs[highs.size - 3]
            val head = highs[highs.size - 2]
            val h3 = highs.last()
            val n1 = lows.lastOrNull { it.idx in (h1.idx + 1) until head.idx }
            val n2 = lows.lastOrNull { it.idx in (head.idx + 1) until h3.idx }
            if (n1 != null && n2 != null && head.price > max(h1.price, h3.price) + dynAtr * 0.4 &&
                abs(h1.price - h3.price) <= dynAtr * 1.6
            ) {
                val neckPx = (n1.price + n2.price) * 0.5
                val height = head.price - neckPx
                val breakout = last.close < neckPx - dynAtr * 0.25
                val sym = (1.0 - abs(h1.price - h3.price) / max(dynAtr * 1.6, 1e-9)).coerceIn(0.0, 1.0)
                val q = (25 * sym + 20 * 0.90 + 20 * (if (rvol.last() >= 1.2) 0.95 else 0.6) + 20 * (if (breakout) 1.0 else 0.45) + 15 * (if (htfBullBias <= 0) 0.9 else 0.55)).toInt()
                out.add(
                    FormationPattern(
                        id = "HEAD_SHOULDERS",
                        nameTr = "OBO (Omuz Baş Omuz)",
                        category = "MAKRO",
                        bias = MarkerPolarity.BEAR,
                        points = listOf(h1.idx to h1.price, n1.idx to n1.price, head.idx to head.price, n2.idx to n2.price, h3.idx to h3.price),
                        necklinePrice = neckPx,
                        targetPrice = neckPx - height,
                        invalidationPrice = h3.price + dynAtr * 0.4,
                        qualityQ = q.coerceIn(0, 100),
                        isBreakoutConfirmed = breakout
                    )
                )
            }
        }

        // 2) Double Bottom (W) & Double Top (M)
        if (lows.size >= 2 && highs.isNotEmpty()) {
            val l2 = lows.last()
            val l1 = lows[lows.size - 2]
            val neck = highs.firstOrNull { it.idx in (l1.idx + 1) until l2.idx }
            if (neck != null && abs(l1.price - l2.price) <= dynAtr * 1.15 && l2.idx - l1.idx >= 7) {
                val height = neck.price - min(l1.price, l2.price)
                val sym = (1.0 - abs(l1.price - l2.price) / max(dynAtr * 1.15, 1e-9)).coerceIn(0.0, 1.0)
                val breakout = last.close > neck.price + dynAtr * 0.25
                val volScore = if (rvol.last() >= 1.2 && breakout) 1.0 else 0.55
                val ctxScore = if (htfBullBias >= 0 || regime == MarketRegime.RANGE_MR) 1.0 else 0.45
                val q = (25 * sym + 20 * 0.85 + 20 * volScore + 20 * (if (breakout) 1.0 else 0.40) + 15 * ctxScore).toInt()
                out.add(
                    FormationPattern(
                        id = "DOUBLE_BOTTOM_W",
                        nameTr = "Çift Dip (W)",
                        category = "KLASİK",
                        bias = MarkerPolarity.BULL,
                        points = listOf(l1.idx to l1.price, neck.idx to neck.price, l2.idx to l2.price),
                        necklinePrice = neck.price,
                        targetPrice = neck.price + height,
                        invalidationPrice = min(l1.price, l2.price) - dynAtr * 0.35,
                        qualityQ = q.coerceIn(0, 100),
                        isBreakoutConfirmed = breakout
                    )
                )
            }
        }
        if (highs.size >= 2 && lows.isNotEmpty()) {
            val h2 = highs.last()
            val h1 = highs[highs.size - 2]
            val neck = lows.firstOrNull { it.idx in (h1.idx + 1) until h2.idx }
            if (neck != null && abs(h1.price - h2.price) <= dynAtr * 1.15 && h2.idx - h1.idx >= 7) {
                val height = max(h1.price, h2.price) - neck.price
                val sym = (1.0 - abs(h1.price - h2.price) / max(dynAtr * 1.15, 1e-9)).coerceIn(0.0, 1.0)
                val breakout = last.close < neck.price - dynAtr * 0.25
                val volScore = if (rvol.last() >= 1.2 && breakout) 1.0 else 0.55
                val ctxScore = if (htfBullBias <= 0 || regime == MarketRegime.RANGE_MR) 1.0 else 0.45
                val q = (25 * sym + 20 * 0.85 + 20 * volScore + 20 * (if (breakout) 1.0 else 0.40) + 15 * ctxScore).toInt()
                out.add(
                    FormationPattern(
                        id = "DOUBLE_TOP_M",
                        nameTr = "Çift Tepe (M)",
                        category = "KLASİK",
                        bias = MarkerPolarity.BEAR,
                        points = listOf(h1.idx to h1.price, neck.idx to neck.price, h2.idx to h2.price),
                        necklinePrice = neck.price,
                        targetPrice = neck.price - height,
                        invalidationPrice = max(h1.price, h2.price) + dynAtr * 0.35,
                        qualityQ = q.coerceIn(0, 100),
                        isBreakoutConfirmed = breakout
                    )
                )
            }
        }

        // 3) Wedges, Triangles & Parallel Channels
        if (highs.size >= 2 && lows.size >= 2) {
            val h1 = highs[highs.size - 2]
            val h2 = highs.last()
            val l1 = lows[lows.size - 2]
            val l2 = lows.last()
            val hSlope = (h2.price - h1.price) / max(1, h2.idx - h1.idx)
            val lSlope = (l2.price - l1.price) / max(1, l2.idx - l1.idx)
            val span = max(h2.idx, l2.idx) - min(h1.idx, l1.idx)
            val height = abs(h1.price - l1.price)
            val converging = (h2.price - l2.price) < (h1.price - l1.price) * 0.90
            val parallel = !converging && abs(hSlope - lSlope) <= dynAtr * 0.15 && span >= 14

            val (id, nameTr, bias) = when {
                converging && hSlope < 0 && lSlope < 0 -> Triple("FALLING_WEDGE", "Alçalan Takoz", MarkerPolarity.BULL)
                converging && hSlope > 0 && lSlope > 0 -> Triple("RISING_WEDGE", "Yükselen Takoz", MarkerPolarity.BEAR)
                converging && hSlope < 0 && lSlope > 0 -> Triple("SYMMETRICAL_TRIANGLE", "Simetrik Üçgen / Flama", if (htfBullBias >= 0) MarkerPolarity.BULL else MarkerPolarity.BEAR)
                converging && abs(hSlope) < dynAtr * 0.08 && lSlope > 0 -> Triple("ASCENDING_TRIANGLE", "Yükselen Üçgen", MarkerPolarity.BULL)
                converging && hSlope < 0 && abs(lSlope) < dynAtr * 0.08 -> Triple("DESCENDING_TRIANGLE", "Alçalan Üçgen", MarkerPolarity.BEAR)
                parallel && hSlope > dynAtr * 0.05 -> Triple("ASCENDING_CHANNEL", "Yükselen Kanal", MarkerPolarity.BULL)
                parallel && hSlope < -dynAtr * 0.05 -> Triple("DESCENDING_CHANNEL", "Alçalan Kanal", MarkerPolarity.BEAR)
                else -> Triple("", "", MarkerPolarity.NEUTRAL)
            }
            if (id.isNotEmpty() && abs(hSlope) <= dynAtr * 1.15 && abs(lSlope) <= dynAtr * 1.15) {
                val breakout = if (bias == MarkerPolarity.BULL) last.close > h2.price + dynAtr * 0.25 else last.close < l2.price - dynAtr * 0.25
                val geoScore = if (span in 12..110) 0.85 else 0.55
                val volScore = if (rvol.last() >= 1.2 && breakout) 1.0 else 0.55
                val ctxScore = if ((bias == MarkerPolarity.BULL && htfBullBias >= 0) || (bias == MarkerPolarity.BEAR && htfBullBias <= 0)) 0.9 else 0.5
                val q = (25 * geoScore + 20 * 0.80 + 20 * volScore + 20 * (if (breakout) 1.0 else 0.42) + 15 * ctxScore).toInt()
                out.add(
                    FormationPattern(
                        id = id,
                        nameTr = nameTr,
                        category = if (span >= 50) "MAKRO" else "KLASİK",
                        bias = bias,
                        points = listOf(h1.idx to h1.price, h2.idx to h2.price, l2.idx to l2.price, l1.idx to l1.price),
                        necklinePrice = if (bias == MarkerPolarity.BULL) h2.price else l2.price,
                        targetPrice = if (bias == MarkerPolarity.BULL) h2.price + height * 0.85 else l2.price - height * 0.85,
                        invalidationPrice = if (bias == MarkerPolarity.BULL) l2.price - dynAtr * 0.35 else h2.price + dynAtr * 0.35,
                        qualityQ = q.coerceIn(0, 100),
                        isBreakoutConfirmed = breakout
                    )
                )
            }
        }

        // 4) Bull / Bear Flag (impulse pole + tight counter-channel)
        if (n >= 24) {
            val poleStart = n - 20
            val poleMid = n - 10
            val poleMove = candles[poleMid].close - candles[poleStart].open
            val consRange = (poleMid until n).maxOf { candles[it].high } - (poleMid until n).minOf { candles[it].low }
            if (poleMove > dynAtr * 3.5 && consRange < poleMove * 0.55 && last.close > candles[poleMid].close - dynAtr * 1.4) {
                val flagHi = (poleMid until n).maxOf { candles[it].high }
                val flagLo = (poleMid until n).minOf { candles[it].low }
                val breakout = last.close >= flagHi - dynAtr * 0.15
                out.add(
                    FormationPattern(
                        id = "BULL_FLAG",
                        nameTr = "Boğa Bayrağı",
                        category = "KLASİK",
                        bias = MarkerPolarity.BULL,
                        points = listOf(poleStart to candles[poleStart].low, poleMid to candles[poleMid].high, (n - 1) to flagHi, (n - 1) to flagLo),
                        necklinePrice = flagHi,
                        targetPrice = last.close + poleMove * 0.85,
                        invalidationPrice = flagLo - dynAtr * 0.3,
                        qualityQ = if (breakout) 82 else 68,
                        isBreakoutConfirmed = breakout
                    )
                )
            } else if (-poleMove > dynAtr * 3.5 && consRange < (-poleMove) * 0.55 && last.close < candles[poleMid].close + dynAtr * 1.4) {
                val flagHi = (poleMid until n).maxOf { candles[it].high }
                val flagLo = (poleMid until n).minOf { candles[it].low }
                val breakout = last.close <= flagLo + dynAtr * 0.15
                out.add(
                    FormationPattern(
                        id = "BEAR_FLAG",
                        nameTr = "Ayı Bayrağı",
                        category = "KLASİK",
                        bias = MarkerPolarity.BEAR,
                        points = listOf(poleStart to candles[poleStart].high, poleMid to candles[poleMid].low, (n - 1) to flagLo, (n - 1) to flagHi),
                        necklinePrice = flagLo,
                        targetPrice = last.close - (-poleMove) * 0.85,
                        invalidationPrice = flagHi + dynAtr * 0.3,
                        qualityQ = if (breakout) 82 else 68,
                        isBreakoutConfirmed = breakout
                    )
                )
            }
        }

        // 5) Candlestick Price Action (Engulfing, Morning/Evening Star, Pinbar Sweep)
        if (n >= 5) {
            val c0 = candles[n - 3]
            val c1 = candles[n - 2]
            val c2 = candles[n - 1]
            val body1 = abs(c1.close - c1.open)
            val body2 = abs(c2.close - c2.open)
            val range2 = max(c2.high - c2.low, dynAtr * 0.1)
            val lowerWick2 = min(c2.open, c2.close) - c2.low
            val upperWick2 = c2.high - max(c2.open, c2.close)

            if (c1.close < c1.open && c2.close > c2.open && c2.close >= c1.open && c2.open <= c1.close && body2 > body1 * 1.1) {
                val closeLoc = (c2.close - c2.low) / range2
                val q = (58 + (if (rvol.last() >= 1.2) 15 else 5) + (if (closeLoc >= 0.7) 12 else 4)).coerceIn(0, 100)
                out.add(
                    FormationPattern(
                        id = "BULLISH_ENGULFING",
                        nameTr = "Boğa Yutan Mum",
                        category = "MUM",
                        bias = MarkerPolarity.BULL,
                        points = listOf((n - 2) to c1.low, (n - 1) to c2.high),
                        necklinePrice = c1.high,
                        targetPrice = c2.close + dynAtr * 2.2,
                        invalidationPrice = min(c1.low, c2.low) - dynAtr * 0.25,
                        qualityQ = q,
                        isBreakoutConfirmed = closeLoc >= 0.70
                    )
                )
            } else if (c1.close > c1.open && c2.close < c2.open && c2.close <= c1.open && c2.open >= c1.close && body2 > body1 * 1.1) {
                val closeLoc = (c2.close - c2.low) / range2
                val q = (58 + (if (rvol.last() >= 1.2) 15 else 5) + (if (closeLoc <= 0.3) 12 else 4)).coerceIn(0, 100)
                out.add(
                    FormationPattern(
                        id = "BEARISH_ENGULFING",
                        nameTr = "Ayı Yutan Mum",
                        category = "MUM",
                        bias = MarkerPolarity.BEAR,
                        points = listOf((n - 2) to c1.high, (n - 1) to c2.low),
                        necklinePrice = c1.low,
                        targetPrice = c2.close - dynAtr * 2.2,
                        invalidationPrice = max(c1.high, c2.high) + dynAtr * 0.25,
                        qualityQ = q,
                        isBreakoutConfirmed = closeLoc <= 0.30
                    )
                )
            } else if (lowerWick2 > body2 * 2.1 && lowerWick2 > range2 * 0.58) {
                out.add(
                    FormationPattern(
                        id = "BULL_PINBAR",
                        nameTr = "Boğa Çekiç / Fitil Süpürme",
                        category = "MUM",
                        bias = MarkerPolarity.BULL,
                        points = listOf((n - 1) to c2.low, (n - 1) to c2.high),
                        necklinePrice = c2.high,
                        targetPrice = c2.close + dynAtr * 1.9,
                        invalidationPrice = c2.low - dynAtr * 0.2,
                        qualityQ = if (rvol.last() >= 1.2) 76 else 64,
                        isBreakoutConfirmed = c2.close >= c2.open
                    )
                )
            } else if (upperWick2 > body2 * 2.1 && upperWick2 > range2 * 0.58) {
                out.add(
                    FormationPattern(
                        id = "BEAR_PINBAR",
                        nameTr = "Ayı Kayan Yıldız / Üst Fitil",
                        category = "MUM",
                        bias = MarkerPolarity.BEAR,
                        points = listOf((n - 1) to c2.high, (n - 1) to c2.low),
                        necklinePrice = c2.low,
                        targetPrice = c2.close - dynAtr * 1.9,
                        invalidationPrice = c2.high + dynAtr * 0.2,
                        qualityQ = if (rvol.last() >= 1.2) 76 else 64,
                        isBreakoutConfirmed = c2.close <= c2.open
                    )
                )
            }

            // Morning Star / Evening Star
            val body0 = abs(c0.close - c0.open)
            if (c0.close < c0.open && body0 > dynAtr * 0.7 && body1 < body0 * 0.45 && c2.close > c2.open && c2.close > (c0.open + c0.close) * 0.5) {
                out.add(
                    FormationPattern(
                        id = "MORNING_STAR",
                        nameTr = "Sabah Yıldızı (3 Mum Dönüş)",
                        category = "MUM",
                        bias = MarkerPolarity.BULL,
                        points = listOf((n - 3) to c0.low, (n - 2) to c1.low, (n - 1) to c2.high),
                        necklinePrice = c0.high,
                        targetPrice = c2.close + dynAtr * 2.4,
                        invalidationPrice = min(c1.low, c2.low) - dynAtr * 0.25,
                        qualityQ = 74,
                        isBreakoutConfirmed = true
                    )
                )
            } else if (c0.close > c0.open && body0 > dynAtr * 0.7 && body1 < body0 * 0.45 && c2.close < c2.open && c2.close < (c0.open + c0.close) * 0.5) {
                out.add(
                    FormationPattern(
                        id = "EVENING_STAR",
                        nameTr = "Akşam Yıldızı (3 Mum Dönüş)",
                        category = "MUM",
                        bias = MarkerPolarity.BEAR,
                        points = listOf((n - 3) to c0.high, (n - 2) to c1.high, (n - 1) to c2.low),
                        necklinePrice = c0.low,
                        targetPrice = c2.close - dynAtr * 2.4,
                        invalidationPrice = max(c1.high, c2.high) + dynAtr * 0.25,
                        qualityQ = 74,
                        isBreakoutConfirmed = true
                    )
                )
            }
        }

        return out.distinctBy { it.id }.sortedByDescending { it.qualityQ }.take(5)
    }
}
