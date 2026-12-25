package com.example.engine

import com.example.model.Candle
import com.example.model.DerivativesSnapshot
import com.example.model.EvidenceItem
import com.example.model.EvidenceStatus
import com.example.model.GeometryBundle
import com.example.model.IndicatorFamily
import com.example.model.MarketRegime
import com.example.model.RegimeState
import com.example.model.SignalDirection
import com.example.model.SubPanelLiveVerdict
import com.example.model.SubPanelMarker
import com.example.model.SubPanelSeriesData
import com.example.model.SubPanelType
import com.example.model.VerdictTone
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tanh

object SubPanelEngine {

    // §21.2: Raw strength [0..100] without artificial 52 floor; pCal only when observationCount >= 200
    private fun calibrateBucket(strengthRaw: Int, closed: List<Candle>, isBullBias: Boolean): Pair<Double?, Int> {
        val n = closed.size
        if (n < 210) return null to n
        val atr = MathIndicators.calcATR(
            MathIndicators.extractHigh(closed),
            MathIndicators.extractLow(closed),
            MathIndicators.extractClose(closed),
            14
        )
        var wins = 0
        var total = 0
        val horizon = 10
        val limit = n - horizon - 1
        for (i in 20 until limit step 2) {
            val entry = closed[i].close
            val band = max(atr[i] * 1.1, entry * 0.002)
            for (t in i + 1..i + horizon) {
                if (isBullBias) {
                    if (closed[t].high >= entry + band) { wins++; total++; break }
                    if (closed[t].low <= entry - band) { total++; break }
                } else {
                    if (closed[t].low <= entry - band) { wins++; total++; break }
                    if (closed[t].high >= entry + band) { total++; break }
                }
            }
        }
        if (total < 200) return null to total
        val baseRate = wins.toDouble() / total.toDouble()
        val adj = ((strengthRaw - 50) / 100.0) * 0.18
        return (baseRate + adj).coerceIn(0.25, 0.85) to total
    }

    fun computeAllSubPanels(
        candles: List<Candle>,
        derivatives: DerivativesSnapshot?,
        regime: RegimeState,
        macroScoreRaw: Double = 50.0,
        knnResult: LorentzianResult
    ): Map<SubPanelType, SubPanelSeriesData> {
        val n = candles.size
        if (n < 25) return emptyMap()

        val high = MathIndicators.extractHigh(candles)
        val low = MathIndicators.extractLow(candles)
        val close = MathIndicators.extractClose(candles)
        val open = MathIndicators.extractOpen(candles)
        val volume = MathIndicators.extractVolume(candles)
        val taker = MathIndicators.extractTakerBuy(candles)
        val closed = candles.filter { it.isClosed }

        val rsi = MathIndicators.calcRSI(close, 14)
        val rsiEma = MathIndicators.calcEMA(rsi, 9)
        val rsiBb = MathIndicators.calcBollinger(rsi, 20, 1.8)
        val stoch = MathIndicators.calcStochRSI(close, 14, 14, 3, 3)
        val macd = MathIndicators.calcMACD(close, 12, 26, 9)
        val cvdRes = MathIndicators.calcCVD(volume, taker)
        val cvdEma = MathIndicators.calcEMA(cvdRes.cvd, 20)
        val wt = MathIndicators.calcWaveTrend(high, low, close, 10, 21)
        val rvol = MathIndicators.calcRVOL(volume, 20)
        val volSma = MathIndicators.calcSMA(volume, 20)
        val adxRes = MathIndicators.calcADX(high, low, close, 14)
        val chop = MathIndicators.calcChoppiness(high, low, close, 14)
        val sqz = MathIndicators.calcSqueezePro(high, low, close, rvol, adxRes.adx, 20)
        val cmf = MathIndicators.calcCMF(high, low, close, volume, 20)
        val mfi = MathIndicators.calcMFI(high, low, close, volume, 14)
        val ema21 = MathIndicators.calcEMA(close, 21)
        val ema50 = MathIndicators.calcEMA(close, 50)
        val cci = MathIndicators.calcCCI(high, low, close, 20)

        val macroBias = if (macroScoreRaw.isFinite()) ((macroScoreRaw - 50.0) / 25.0).coerceIn(-1.0, 1.0) else 0.0
        val out = LinkedHashMap<SubPanelType, SubPanelSeriesData>()

        // 1) RSI PRO
        val rsiMarkers = mutableListOf<SubPanelMarker>()
        var lastRsiBar = -99
        for (i in 22 until n) {
            if (!candles[i].isClosed) continue
            if (i - lastRsiBar >= 6) {
                val crossUp = rsi[i - 1] <= rsiEma[i - 1] && rsi[i] > rsiEma[i]
                val crossDn = rsi[i - 1] >= rsiEma[i - 1] && rsi[i] < rsiEma[i]
                val bbLow = rsi[i] <= rsiBb.lower[i] + 1.8
                val bbHigh = rsi[i] >= rsiBb.upper[i] - 1.8
                if (crossUp && (rsi[i] <= 38.0 || bbLow)) {
                    val raw = (48 + (if (bbLow) 14 else 4) + (if (rsi[i] <= 30) 14 else 6) + (if (macd.hist[i] > macd.hist[i - 1]) 8 else 0) + (if (macroBias > 0.1) 4 else 0)).coerceIn(0, 97)
                    val (pCal, _) = calibrateBucket(raw, closed, true)
                    rsiMarkers.add(SubPanelMarker(i, candles[i].time, rsi[i], "DİP AL", raw, pCal, true))
                    lastRsiBar = i
                } else if (crossDn && (rsi[i] >= 62.0 || bbHigh)) {
                    val raw = (48 + (if (bbHigh) 14 else 4) + (if (rsi[i] >= 70) 14 else 6) + (if (macd.hist[i] < macd.hist[i - 1]) 8 else 0) + (if (macroBias < -0.1) 4 else 0)).coerceIn(0, 97)
                    val (pCal, _) = calibrateBucket(raw, closed, false)
                    rsiMarkers.add(SubPanelMarker(i, candles[i].time, rsi[i], "TEPE SAT", raw, pCal, false))
                    lastRsiBar = i
                }
            }
        }
        out[SubPanelType.RSI] = SubPanelSeriesData(
            type = SubPanelType.RSI,
            primary = rsi,
            aux1 = rsiEma,
            aux2 = rsiBb.upper,
            aux3 = rsiBb.lower,
            refLines = listOf(70.0, 50.0, 30.0),
            markers = rsiMarkers,
            verdict = buildVerdictFromMarkers("RSI", rsiMarkers, n, closed, rsi.last() > rsiEma.last(), "RSI ${"%.1f".format(rsi.last())}")
        )

        // 2) STOCHRSI
        val stochMarkers = mutableListOf<SubPanelMarker>()
        var lastStochBar = -99
        for (i in 20 until n) {
            if (!candles[i].isClosed) continue
            if (i - lastStochBar >= 6) {
                val kUp = stoch.k[i - 1] <= stoch.d[i - 1] && stoch.k[i] > stoch.d[i]
                val kDn = stoch.k[i - 1] >= stoch.d[i - 1] && stoch.k[i] < stoch.d[i]
                if (kUp && stoch.k[i - 1] <= 24.0 && rsi[i] <= 48.0) {
                    val raw = (54 + (if (stoch.k[i - 1] <= 12) 14 else 6) + (if (rsi[i] <= 35) 12 else 4)).coerceIn(0, 97)
                    val (pCal, _) = calibrateBucket(raw, closed, true)
                    stochMarkers.add(SubPanelMarker(i, candles[i].time, stoch.k[i], "DİP AL", raw, pCal, true))
                    lastStochBar = i
                } else if (kDn && stoch.k[i - 1] >= 76.0 && rsi[i] >= 52.0) {
                    val raw = (54 + (if (stoch.k[i - 1] >= 88) 14 else 6) + (if (rsi[i] >= 65) 12 else 4)).coerceIn(0, 97)
                    val (pCal, _) = calibrateBucket(raw, closed, false)
                    stochMarkers.add(SubPanelMarker(i, candles[i].time, stoch.k[i], "TEPE SAT", raw, pCal, false))
                    lastStochBar = i
                }
            }
        }
        out[SubPanelType.STOCHRSI] = SubPanelSeriesData(
            type = SubPanelType.STOCHRSI,
            primary = stoch.k,
            aux1 = stoch.d,
            refLines = listOf(80.0, 20.0),
            markers = stochMarkers,
            verdict = buildVerdictFromMarkers("Stoch", stochMarkers, n, closed, stoch.k.last() > stoch.d.last(), "K:${"%.0f".format(stoch.k.last())} D:${"%.0f".format(stoch.d.last())}")
        )

        // 3) MACD
        val macdMarkers = mutableListOf<SubPanelMarker>()
        var lastMacdBar = -99
        for (i in 26 until n) {
            if (!candles[i].isClosed) continue
            if (i - lastMacdBar >= 6) {
                val up = macd.macd[i - 1] <= macd.signal[i - 1] && macd.macd[i] > macd.signal[i]
                val dn = macd.macd[i - 1] >= macd.signal[i - 1] && macd.macd[i] < macd.signal[i]
                if (up && macd.macd[i] < 0 && rsi[i] <= 52) {
                    val raw = (56 + (if (cmf[i] > 0) 12 else 4) + (if (rvol[i] >= 1.15) 10 else 0)).coerceIn(0, 97)
                    val (pCal, _) = calibrateBucket(raw, closed, true)
                    macdMarkers.add(SubPanelMarker(i, candles[i].time, macd.macd[i], "DİP AL", raw, pCal, true))
                    lastMacdBar = i
                } else if (dn && macd.macd[i] > 0 && rsi[i] >= 48) {
                    val raw = (56 + (if (cmf[i] < 0) 12 else 4) + (if (rvol[i] >= 1.15) 10 else 0)).coerceIn(0, 97)
                    val (pCal, _) = calibrateBucket(raw, closed, false)
                    macdMarkers.add(SubPanelMarker(i, candles[i].time, macd.macd[i], "TEPE SAT", raw, pCal, false))
                    lastMacdBar = i
                }
            }
        }
        out[SubPanelType.MACD] = SubPanelSeriesData(
            type = SubPanelType.MACD,
            primary = macd.macd,
            aux1 = macd.signal,
            histogram = macd.hist,
            refLines = listOf(0.0),
            markers = macdMarkers,
            verdict = buildVerdictFromMarkers("MACD", macdMarkers, n, closed, macd.hist.last() > 0, "Hist ${"%.2f".format(macd.hist.last())}")
        )

        // 4) OBV / CVD
        val cvdMarkers = mutableListOf<SubPanelMarker>()
        var lastCvdBar = -99
        for (i in 22 until n) {
            if (!candles[i].isClosed) continue
            if (i - lastCvdBar >= 6) {
                val up = cvdRes.cvd[i - 1] <= cvdEma[i - 1] && cvdRes.cvd[i] > cvdEma[i]
                val dn = cvdRes.cvd[i - 1] >= cvdEma[i - 1] && cvdRes.cvd[i] < cvdEma[i]
                if (up && cmf[i] > -0.05) {
                    val raw = (55 + (if (mfi[i] < 40) 12 else 4) + (if (rvol[i] >= 1.2) 10 else 0)).coerceIn(0, 97)
                    cvdMarkers.add(SubPanelMarker(i, candles[i].time, cvdRes.cvd[i], "BİRİKİM AL", raw, null, true))
                    lastCvdBar = i
                } else if (dn && cmf[i] < 0.05) {
                    val raw = (55 + (if (mfi[i] > 60) 12 else 4) + (if (rvol[i] >= 1.2) 10 else 0)).coerceIn(0, 97)
                    cvdMarkers.add(SubPanelMarker(i, candles[i].time, cvdRes.cvd[i], "DAĞITIM SAT", raw, null, false))
                    lastCvdBar = i
                }
            }
        }
        out[SubPanelType.OBV_CVD] = SubPanelSeriesData(
            type = SubPanelType.OBV_CVD,
            primary = cvdRes.cvd,
            aux1 = cvdEma,
            histogram = cvdRes.delta,
            markers = cvdMarkers,
            verdict = buildVerdictFromMarkers("CVD", cvdMarkers, n, closed, cvdRes.cvd.last() > cvdEma.last(), "CMF ${"%.2f".format(cmf.last())}")
        )

        // 5) WAVETREND
        val wtMarkers = mutableListOf<SubPanelMarker>()
        var lastWtBar = -99
        for (i in 22 until n) {
            if (!candles[i].isClosed) continue
            if (i - lastWtBar >= 6) {
                val up = wt.wt1[i - 1] <= wt.wt2[i - 1] && wt.wt1[i] > wt.wt2[i] && wt.wt1[i] <= -38.0
                val dn = wt.wt1[i - 1] >= wt.wt2[i - 1] && wt.wt1[i] < wt.wt2[i] && wt.wt1[i] >= 38.0
                if (up) {
                    val raw = (58 + (if (wt.wt1[i] <= -53) 16 else 8) + (if (mfi[i] <= 38) 8 else 0)).coerceIn(0, 97)
                    wtMarkers.add(SubPanelMarker(i, candles[i].time, wt.wt1[i], "DİP AL", raw, null, true))
                    lastWtBar = i
                } else if (dn) {
                    val raw = (58 + (if (wt.wt1[i] >= 53) 16 else 8) + (if (mfi[i] >= 62) 8 else 0)).coerceIn(0, 97)
                    wtMarkers.add(SubPanelMarker(i, candles[i].time, wt.wt1[i], "TEPE SAT", raw, null, false))
                    lastWtBar = i
                }
            }
        }
        out[SubPanelType.WAVETREND] = SubPanelSeriesData(
            type = SubPanelType.WAVETREND,
            primary = wt.wt1,
            aux1 = wt.wt2,
            refLines = listOf(53.0, 0.0, -53.0),
            markers = wtMarkers,
            verdict = buildVerdictFromMarkers("WT", wtMarkers, n, closed, wt.wt1.last() > wt.wt2.last(), "WT1 ${"%.1f".format(wt.wt1.last())}")
        )

        // 6) SQUEEZE PRO
        val sqzMarkers = mutableListOf<SubPanelMarker>()
        for (i in 22 until n) {
            if (!candles[i].isClosed) continue
            if (sqz.releaseBar[i]) {
                val bull = sqz.momentum[i] >= 0.0
                val qBonus = when (sqz.releaseQuality[i]) { "A" -> 20; "B" -> 12; else -> 4 }
                val raw = (58 + qBonus).coerceIn(0, 97)
                sqzMarkers.add(SubPanelMarker(i, candles[i].time, sqz.momentum[i], if (bull) "PATLAMA AL" else "KIRILIM SAT", raw, null, bull))
            }
        }
        val sqzLiveDetail = if (sqz.level.last() > 0) "Sıkışma Lv${sqz.level.last()} (${sqz.squeezeBars.last()}m)" else "Mom ${"%.2f".format(sqz.momentum.last())}"
        out[SubPanelType.SQUEEZE] = SubPanelSeriesData(
            type = SubPanelType.SQUEEZE,
            primary = sqz.momentum,
            histogram = sqz.momentum,
            dots = sqz.level,
            refLines = listOf(0.0),
            markers = sqzMarkers,
            verdict = if (sqz.level.last() >= 2) {
                SubPanelLiveVerdict("SIKIŞMA", VerdictTone.WARN, 72, null, 0, sqzLiveDetail, null, null)
            } else buildVerdictFromMarkers("Squeeze", sqzMarkers, n, closed, sqz.momentum.last() > 0, sqzLiveDetail)
        )

        // 7) VOLUME
        val volMarkers = mutableListOf<SubPanelMarker>()
        for (i in 20 until n) {
            if (candles[i].isClosed && rvol[i] >= 1.8) {
                val bull = close[i] >= open[i]
                val raw = (55 + ((rvol[i] - 1.5) * 18).toInt().coerceAtMost(30)).coerceIn(0, 97)
                volMarkers.add(SubPanelMarker(i, candles[i].time, volume[i], if (bull) "AL" else "SAT", raw, null, bull))
            }
        }
        out[SubPanelType.VOLUME] = SubPanelSeriesData(
            type = SubPanelType.VOLUME,
            primary = volSma,
            histogram = volume,
            markers = volMarkers,
            verdict = buildVerdictFromMarkers("Hacim", volMarkers, n, closed, close.last() >= open.last(), "RVOL ${"%.2f".format(rvol.last())}x")
        )

        // 8) MARKET_REGIME (ADX, DI+, DI-, CHOP)
        out[SubPanelType.MARKET_REGIME] = SubPanelSeriesData(
            type = SubPanelType.MARKET_REGIME,
            primary = adxRes.adx,
            aux1 = adxRes.diPlus,
            aux2 = adxRes.diMinus,
            aux3 = chop,
            refLines = listOf(61.8, 25.0),
            verdict = SubPanelLiveVerdict(
                verdict = regime.regime.labelTr,
                tone = when (regime.regime) {
                    MarketRegime.STRONG_TREND, MarketRegime.TREND -> if (adxRes.diPlus.last() >= adxRes.diMinus.last()) VerdictTone.BULL else VerdictTone.BEAR
                    MarketRegime.COMPRESSION -> VerdictTone.WARN
                    else -> VerdictTone.NEUTRAL
                },
                strengthRaw = (regime.er30 * 100).toInt().coerceIn(0, 99),
                pCal = null,
                observationCount = 0,
                detail = "ADX ${"%.1f".format(adxRes.adx.last())} · CHOP ${"%.1f".format(chop.last())}",
                lastSignalText = null,
                barsAgo = null
            )
        )

        // 9..17 Quant Pro Panels
        val composite = DoubleArray(n) { i ->
            val rPart = (rsi[i] - 50.0) * 1.1
            val wPart = wt.wt1[i] * 0.65
            val sPart = (stoch.k[i] - 50.0) * 0.55
            val cPart = (cci[i] / 2.2).coerceIn(-45.0, 45.0)
            (0.30 * rPart + 0.30 * wPart + 0.20 * sPart + 0.20 * cPart).coerceIn(-100.0, 100.0)
        }
        val compSig = MathIndicators.calcEMA(composite, 5)
        val compMarkers = mutableListOf<SubPanelMarker>()
        for (i in 22 until n) {
            if (!candles[i].isClosed) continue
            if (composite[i - 1] <= -42 && composite[i] > compSig[i] && composite[i - 1] <= compSig[i - 1]) {
                compMarkers.add(SubPanelMarker(i, candles[i].time, composite[i], "DİP AL", 74, null, true))
            } else if (composite[i - 1] >= 42 && composite[i] < compSig[i] && composite[i - 1] >= compSig[i - 1]) {
                compMarkers.add(SubPanelMarker(i, candles[i].time, composite[i], "TEPE SAT", 74, null, false))
            }
        }
        out[SubPanelType.COMPOSITE_REVERSAL] = SubPanelSeriesData(
            SubPanelType.COMPOSITE_REVERSAL, composite, aux1 = compSig,
            histogram = DoubleArray(n) { composite[it] - compSig[it] },
            refLines = listOf(42.0, 0.0, -42.0), markers = compMarkers,
            verdict = buildVerdictFromMarkers("Composite", compMarkers, n, closed, composite.last() > compSig.last(), "Skor ${"%.1f".format(composite.last())}")
        )

        val qqeLine = MathIndicators.calcEMA(DoubleArray(n) { rsi[it] - 50.0 }, 5)
        val qqeBb = MathIndicators.calcBollinger(qqeLine, 20, 1.618)
        out[SubPanelType.QQE_MOD] = SubPanelSeriesData(
            SubPanelType.QQE_MOD, qqeLine, aux1 = qqeBb.upper, aux2 = qqeBb.lower,
            histogram = DoubleArray(n) { rsi[it] - 50.0 }, refLines = listOf(0.0),
            verdict = SubPanelLiveVerdict(if (qqeLine.last() >= 0) "QQE AL" else "QQE SAT", if (qqeLine.last() >= 0) VerdictTone.BULL else VerdictTone.BEAR, (abs(qqeLine.last()) * 2.2).toInt().coerceIn(20, 95), null, 0, "QQE ${"%.1f".format(qqeLine.last())}", null, null)
        )

        // STC (Schaff Trend Cycle 0..100)
        val macdFast = MathIndicators.calcMACD(close, 23, 50, 10).macd
        val stc = DoubleArray(n) { 50.0 }
        for (i in 10 until n) {
            val s = max(0, i - 9)
            var lo = macdFast[s]
            var hi = macdFast[s]
            for (j in s..i) {
                if (macdFast[j] < lo) lo = macdFast[j]
                if (macdFast[j] > hi) hi = macdFast[j]
            }
            val raw = if (hi - lo > 1e-12) ((macdFast[i] - lo) / (hi - lo)) * 100.0 else 50.0
            stc[i] = 0.5 * raw + 0.5 * stc[i - 1]
        }
        out[SubPanelType.STC] = SubPanelSeriesData(
            SubPanelType.STC, stc, refLines = listOf(75.0, 25.0),
            verdict = SubPanelLiveVerdict(if (stc.last() >= 50) "STC AL" else "STC SAT", if (stc.last() >= 50) VerdictTone.BULL else VerdictTone.BEAR, abs(stc.last() - 50).toInt().times(2).coerceIn(10, 95), null, 0, "STC ${"%.1f".format(stc.last())}", null, null)
        )

        // TDI PRO
        val tdiPrice = MathIndicators.calcSMA(rsi, 2)
        val tdiSig = MathIndicators.calcSMA(rsi, 7)
        val tdiBase = MathIndicators.calcSMA(rsi, 34)
        val tdiBb = MathIndicators.calcBollinger(rsi, 34, 1.6185)
        out[SubPanelType.TDI_PRO] = SubPanelSeriesData(
            SubPanelType.TDI_PRO, tdiPrice, aux1 = tdiSig, aux2 = tdiBase, aux3 = tdiBb.upper,
            refLines = listOf(68.0, 50.0, 32.0),
            verdict = SubPanelLiveVerdict(
                when { tdiPrice.last() <= 34.0 -> "DİP"; tdiPrice.last() >= 66.0 -> "TEPE"; tdiPrice.last() > tdiSig.last() -> "AL"; else -> "SAT" },
                if (tdiPrice.last() > tdiSig.last()) VerdictTone.BULL else VerdictTone.BEAR,
                (abs(tdiPrice.last() - tdiSig.last()) * 4.5 + 35).toInt().coerceIn(20, 95),
                null, 0, "TDI ${"%.1f".format(tdiPrice.last())}/${"%.1f".format(tdiSig.last())}", null, null
            )
        )

        // EARLY PULSE, BUB3, NEXUS_POWER, SMART_FLOW, QUANTUM_TREND
        val earlyPulse = DoubleArray(n) { i -> (0.5 * (rsi[i] - 50.0) + 0.5 * (stoch.k[i] - 50.0)).coerceIn(-50.0, 50.0) }
        out[SubPanelType.EARLY_PULSE] = SubPanelSeriesData(
            SubPanelType.EARLY_PULSE, earlyPulse, aux1 = MathIndicators.calcEMA(earlyPulse, 5), refLines = listOf(25.0, 0.0, -25.0),
            verdict = SubPanelLiveVerdict(if (earlyPulse.last() > 0) "ÖN AL" else "ÖN SAT", if (earlyPulse.last() > 0) VerdictTone.BULL else VerdictTone.BEAR, (abs(earlyPulse.last()) * 1.8).toInt().coerceIn(10, 95), null, 0, "Pulse ${"%.1f".format(earlyPulse.last())}", null, null)
        )

        val bub3 = DoubleArray(n) { i -> (tanh((close[i] - ema21[i]) / max(ema21[i] * 0.015, 1e-9)) * 100.0) }
        out[SubPanelType.BUB3] = SubPanelSeriesData(
            SubPanelType.BUB3, bub3, histogram = DoubleArray(n) { i -> if (i > 0) bub3[i] - bub3[i - 1] else 0.0 },
            refLines = listOf(60.0, 0.0, -60.0),
            verdict = SubPanelLiveVerdict(if (bub3.last() <= -55) "DİP AL" else if (bub3.last() >= 55) "TEPE SAT" else if (bub3.last() > 0) "AL" else "SAT", if (bub3.last() > 0) VerdictTone.BULL else VerdictTone.BEAR, abs(bub3.last()).toInt().coerceIn(10, 95), null, 0, "BUB3 ${"%.1f".format(bub3.last())}", null, null)
        )

        val nexusPow = DoubleArray(n) { i -> (0.45 * bub3[i] + 0.35 * composite[i] + 0.20 * (cmf[i] * 100.0)).coerceIn(-100.0, 100.0) }
        out[SubPanelType.NEXUS_POWER] = SubPanelSeriesData(
            SubPanelType.NEXUS_POWER, nexusPow, refLines = listOf(50.0, 0.0, -50.0),
            verdict = SubPanelLiveVerdict(if (nexusPow.last() > 0) "AL" else "SAT", if (nexusPow.last() > 0) VerdictTone.BULL else VerdictTone.BEAR, abs(nexusPow.last()).toInt().coerceIn(10, 95), null, 0, "Güç ${"%.1f".format(nexusPow.last())}", null, null)
        )

        val smartFlow = DoubleArray(n) { i -> (cmf[i] * 60.0 + (mfi[i] - 50.0) * 0.8).coerceIn(-100.0, 100.0) }
        out[SubPanelType.SMART_FLOW] = SubPanelSeriesData(
            SubPanelType.SMART_FLOW, smartFlow, aux1 = MathIndicators.calcEMA(smartFlow, 8), refLines = listOf(20.0, 0.0, -20.0),
            verdict = SubPanelLiveVerdict(if (smartFlow.last() >= 15) "BİRİKİM AL" else if (smartFlow.last() <= -15) "DAĞITIM SAT" else "NÖTR", if (smartFlow.last() >= 15) VerdictTone.BULL else if (smartFlow.last() <= -15) VerdictTone.BEAR else VerdictTone.NEUTRAL, abs(smartFlow.last()).toInt().coerceIn(10, 95), null, 0, "Akış ${"%.1f".format(smartFlow.last())}", null, null)
        )

        val qTrend = DoubleArray(n) { i -> (0.6 * wt.wt1[i] + 0.4 * (if (ema21[i] >= ema50[i]) 25.0 else -25.0)) }
        out[SubPanelType.QUANTUM_TREND] = SubPanelSeriesData(
            SubPanelType.QUANTUM_TREND, qTrend, histogram = sqz.momentum, refLines = listOf(0.0),
            verdict = SubPanelLiveVerdict(if (qTrend.last() > 0) "AL" else "SAT", if (qTrend.last() > 0) VerdictTone.BULL else VerdictTone.BEAR, abs(qTrend.last()).toInt().coerceIn(15, 95), null, 0, "QT ${"%.1f".format(qTrend.last())}", null, null)
        )

        // 18..24 NQ-Suite Panels
        val bottomScore = DoubleArray(n) { i ->
            val r = ((45.0 - rsi[i]).coerceAtLeast(0.0) / 30.0) * 45.0
            val w = ((-wt.wt1[i] - 20.0).coerceAtLeast(0.0) / 50.0) * 35.0
            val c = ((-composite[i] - 15.0).coerceAtLeast(0.0) / 60.0) * 20.0
            (r + w + c).coerceIn(0.0, 100.0)
        }
        val topScore = DoubleArray(n) { i ->
            val r = ((rsi[i] - 55.0).coerceAtLeast(0.0) / 30.0) * 45.0
            val w = ((wt.wt1[i] - 20.0).coerceAtLeast(0.0) / 50.0) * 35.0
            val c = ((composite[i] - 15.0).coerceAtLeast(0.0) / 60.0) * 20.0
            (r + w + c).coerceIn(0.0, 100.0)
        }
        val netBias = DoubleArray(n) { bottomScore[it] - topScore[it] }
        out[SubPanelType.NQ_REVERSAL_MATRIX] = SubPanelSeriesData(
            SubPanelType.NQ_REVERSAL_MATRIX, bottomScore, aux1 = topScore, histogram = netBias,
            refLines = listOf(82.0, 65.0),
            verdict = SubPanelLiveVerdict(
                when { bottomScore.last() >= 60 -> "DİP AL"; topScore.last() >= 60 -> "TEPE SAT"; netBias.last() > 12 -> "AL"; netBias.last() < -12 -> "SAT"; else -> "NÖTR" },
                when { bottomScore.last() >= 60 || netBias.last() > 12 -> VerdictTone.BULL; topScore.last() >= 60 || netBias.last() < -12 -> VerdictTone.BEAR; else -> VerdictTone.NEUTRAL },
                max(bottomScore.last(), topScore.last()).toInt().coerceIn(0, 97), null, 0,
                "Dip ${"%.0f".format(bottomScore.last())} / Tepe ${"%.0f".format(topScore.last())}", null, null
            )
        )

        val flowPulse = DoubleArray(n) { i ->
            val zDelta = MathIndicators.calcZScoreAt(cvdRes.delta, i, 24)
            (zDelta * 30.0 + cmf[i] * 40.0).coerceIn(-100.0, 100.0)
        }
        out[SubPanelType.NQ_FLOW_PULSE] = SubPanelSeriesData(
            SubPanelType.NQ_FLOW_PULSE, flowPulse, histogram = cvdRes.delta, refLines = listOf(55.0, 0.0, -55.0),
            verdict = SubPanelLiveVerdict(
                when { flowPulse.last() >= 55 -> "DİP AL"; flowPulse.last() <= -55 -> "TEPE SAT"; flowPulse.last() >= 22 -> "AL"; flowPulse.last() <= -22 -> "SAT"; else -> "NÖTR" },
                if (flowPulse.last() >= 22) VerdictTone.BULL else if (flowPulse.last() <= -22) VerdictTone.BEAR else VerdictTone.NEUTRAL,
                abs(flowPulse.last()).toInt().coerceIn(0, 97), null, 0, "FlowPulse ${"%.1f".format(flowPulse.last())}", null, null
            )
        )

        val momVec = DoubleArray(n) { i ->
            val arr5 = doubleArrayOf(
                (rsi[i] - 50.0) * 2.0,
                (stoch.k[i] - 50.0) * 2.0,
                (wt.wt1[i] * 1.4).coerceIn(-100.0, 100.0),
                (cci[i] * 0.5).coerceIn(-100.0, 100.0),
                (mfi[i] - 50.0) * 2.0
            ).sortedArray()
            arr5[2] // median
        }
        val momBb = MathIndicators.calcBollinger(momVec, 20, 1.5)
        out[SubPanelType.NQ_MOMENTUM_VECTOR] = SubPanelSeriesData(
            SubPanelType.NQ_MOMENTUM_VECTOR, momVec, aux1 = momBb.upper, aux2 = momBb.lower,
            refLines = listOf(45.0, 0.0, -45.0),
            verdict = SubPanelLiveVerdict(
                when { momVec.last() <= -45 -> "DİP AL"; momVec.last() >= 45 -> "TEPE SAT"; momVec.last() > 0 -> "AL"; else -> "SAT" },
                if (momVec.last() < 0) VerdictTone.BEAR else VerdictTone.BULL,
                abs(momVec.last()).toInt().coerceIn(0, 97), null, 0, "Medyan ${"%.1f".format(momVec.last())}", null, null
            )
        )

        val cvdNorm = DoubleArray(n) { i -> (MathIndicators.calcZScoreAt(cvdRes.cvd, i, 40) * 35.0).coerceIn(-100.0, 100.0) }
        out[SubPanelType.NQ_DIVERGENCE_GRAPH] = SubPanelSeriesData(
            SubPanelType.NQ_DIVERGENCE_GRAPH, momVec, aux1 = cvdNorm, refLines = listOf(0.0),
            verdict = SubPanelLiveVerdict(
                if (cvdNorm.last() - momVec.last() > 25) "GİZLİ AL" else if (momVec.last() - cvdNorm.last() > 25) "DİV SAT" else "UYUMLU",
                if (cvdNorm.last() > momVec.last()) VerdictTone.BULL else VerdictTone.BEAR,
                abs(cvdNorm.last() - momVec.last()).toInt().coerceIn(10, 95), null, 0,
                "M:${"%.0f".format(momVec.last())} CVD:${"%.0f".format(cvdNorm.last())}", null, null
            )
        )

        // §21.3 NQ_PRESSURE_RADAR
        val oiSeries = derivatives?.oiSeries ?: emptyList()
        val oiLogZ = if (oiSeries.size >= 5) {
            val logs = oiSeries.zipWithNext { a, b -> if (a > 0 && b > 0) ln(b / a) else 0.0 }
            val mean = logs.average()
            val cur = logs.lastOrNull() ?: 0.0
            ((cur - mean) * 100.0).coerceIn(-3.0, 3.0)
        } else 0.0
        val crowdingZ = (oiLogZ * 0.5 + (derivatives?.fundingZ ?: 0.0) * 0.3 + ((derivatives?.premiumPct ?: 0.0) * 10.0) * 0.2)
        val radarSeries = DoubleArray(n) { i ->
            val pxMom = if (i > 3) ((close[i] - close[i - 3]) / max(close[i - 3], 1e-9)) * 100.0 else 0.0
            (pxMom * 15.0 + crowdingZ * 20.0).coerceIn(-100.0, 100.0)
        }
        out[SubPanelType.NQ_PRESSURE_RADAR] = SubPanelSeriesData(
            SubPanelType.NQ_PRESSURE_RADAR, radarSeries, refLines = listOf(35.0, 0.0, -35.0),
            verdict = SubPanelLiveVerdict(
                if (abs(crowdingZ) >= 1.3) "KALABALIK UYARI" else "DENGELİ",
                if (abs(crowdingZ) >= 1.3) VerdictTone.WARN else VerdictTone.NEUTRAL,
                (abs(crowdingZ) * 35.0).toInt().coerceIn(0, 97), null, 0,
                "CrowdingZ ${"%.2f".format(crowdingZ)} · Fund ${"%.1f".format(derivatives?.fundingBps ?: 0.0)}bps", null, null
            )
        )

        val impComp = DoubleArray(n) { i ->
            val compSign = if (sqz.level[i] > 0) -sqz.level[i] * 20.0 else (tanh(sqz.momentum[i] / max(close[i] * 0.005, 1e-9)) * 80.0)
            compSign.coerceIn(-100.0, 100.0)
        }
        out[SubPanelType.NQ_IMPULSE_COMPRESSION] = SubPanelSeriesData(
            SubPanelType.NQ_IMPULSE_COMPRESSION, impComp, histogram = rvol, refLines = listOf(65.0, 35.0, 0.0, -35.0, -65.0),
            verdict = out[SubPanelType.SQUEEZE]!!.verdict
        )

        val probArr = DoubleArray(n) { i ->
            val base = 50.0 + knnResult.score * 22.0 + (if (regime.regime == MarketRegime.STRONG_TREND) 6.0 else 0.0)
            if (i == n - 1) base.coerceIn(30.0, 82.0) else (50.0 + (composite[i] * 0.22)).coerceIn(30.0, 80.0)
        }
        out[SubPanelType.NQ_PROBABILITY_COMPASS] = SubPanelSeriesData(
            SubPanelType.NQ_PROBABILITY_COMPASS, probArr, refLines = listOf(60.0, 50.0),
            verdict = SubPanelLiveVerdict(
                if (probArr.last() >= 60.0) "POZİTİF KENAR" else if (probArr.last() >= 50.0) "NÖTR-POZİTİF" else "BASTIR",
                if (probArr.last() >= 60.0) VerdictTone.BULL else if (probArr.last() >= 50.0) VerdictTone.WARN else VerdictTone.BEAR,
                probArr.last().toInt(), null, 0, "kNN P(NetWin) %${"%.1f".format(probArr.last())}", null, null
            )
        )

        // 25) NEXUS_TRIPLE_CONFLUENCE (RSI × WaveTrend × CMF weighted by ADX regime)
        val atr14 = MathIndicators.calcATR(high, low, close, 14)
        val tripleRaw = DoubleArray(n) { i ->
            val rPart = (rsi[i] - 50.0) * 2.0
            val wPart = (wt.wt1[i] * 1.35).coerceIn(-100.0, 100.0)
            val fPart = (cmf[i] * 95.0).coerceIn(-100.0, 100.0)
            val trendBoost = (adxRes.adx[i] / 35.0).coerceIn(0.75, 1.25)
            ((0.38 * rPart + 0.37 * wPart + 0.25 * fPart) * trendBoost).coerceIn(-100.0, 100.0)
        }
        val tripleLine = MathIndicators.calcEMA(tripleRaw, 3)
        val tripleSig = MathIndicators.calcEMA(tripleLine, 7)
        val tripleHist = DoubleArray(n) { tripleLine[it] - tripleSig[it] }
        val tripleMarkers = mutableListOf<SubPanelMarker>()
        var lastTripleBar = -99
        for (i in 25 until n) {
            if (!candles[i].isClosed) continue
            if (i - lastTripleBar >= 6) {
                val crossUp = tripleLine[i - 1] <= tripleSig[i - 1] && tripleLine[i] > tripleSig[i] && tripleLine[i - 1] <= -35.0
                val crossDn = tripleLine[i - 1] >= tripleSig[i - 1] && tripleLine[i] < tripleSig[i] && tripleLine[i - 1] >= 35.0
                if (crossUp) {
                    val raw = (62 + (if (tripleLine[i - 1] <= -55) 16 else 8) + (if (cmf[i] > -0.02) 10 else 0)).coerceIn(0, 97)
                    val (pCal, _) = calibrateBucket(raw, closed, true)
                    tripleMarkers.add(SubPanelMarker(i, candles[i].time, tripleLine[i], "DİP AL", raw, pCal, true))
                    lastTripleBar = i
                } else if (crossDn) {
                    val raw = (62 + (if (tripleLine[i - 1] >= 55) 16 else 8) + (if (cmf[i] < 0.02) 10 else 0)).coerceIn(0, 97)
                    val (pCal, _) = calibrateBucket(raw, closed, false)
                    tripleMarkers.add(SubPanelMarker(i, candles[i].time, tripleLine[i], "TEPE SAT", raw, pCal, false))
                    lastTripleBar = i
                }
            }
        }
        out[SubPanelType.NEXUS_TRIPLE_CONFLUENCE] = SubPanelSeriesData(
            type = SubPanelType.NEXUS_TRIPLE_CONFLUENCE,
            primary = tripleLine,
            aux1 = tripleSig,
            histogram = tripleHist,
            refLines = listOf(55.0, 0.0, -55.0),
            markers = tripleMarkers,
            verdict = buildVerdictFromMarkers(
                "Triple",
                tripleMarkers,
                n,
                closed,
                tripleLine.last() > tripleSig.last(),
                "T3 ${"%.1f".format(tripleLine.last())} · ADX ${"%.0f".format(adxRes.adx.last())}"
            )
        )

        // 26) VFLOW_OSCILLATOR (Volume-weighted CVD z-score + MFI + CMF × RVOL)
        val vflowRaw = DoubleArray(n) { i ->
            val zDelta = MathIndicators.calcZScoreAt(cvdRes.delta, i, 24).coerceIn(-2.5, 2.5)
            val mfiPart = (mfi[i] - 50.0) * 1.05
            val cmfPart = cmf[i] * 55.0
            val rvolMult = rvol[i].coerceIn(0.75, 1.55)
            ((zDelta * 26.0 + mfiPart * 0.5 + cmfPart * 0.65) * rvolMult).coerceIn(-100.0, 100.0)
        }
        val vflowLine = MathIndicators.calcEMA(vflowRaw, 3)
        val vflowSig = MathIndicators.calcEMA(vflowLine, 6)
        val vflowHist = DoubleArray(n) { vflowLine[it] - vflowSig[it] }
        val vflowMarkers = mutableListOf<SubPanelMarker>()
        var lastVfBar = -99
        for (i in 24 until n) {
            if (!candles[i].isClosed) continue
            if (i - lastVfBar >= 6) {
                val up = vflowLine[i - 1] <= vflowSig[i - 1] && vflowLine[i] > vflowSig[i] && vflowLine[i - 1] <= -28.0 && rvol[i] >= 1.05
                val dn = vflowLine[i - 1] >= vflowSig[i - 1] && vflowLine[i] < vflowSig[i] && vflowLine[i - 1] >= 28.0 && rvol[i] >= 1.05
                if (up) {
                    val raw = (60 + (if (rvol[i] >= 1.5) 14 else 6) + (if (mfi[i] <= 35) 10 else 0)).coerceIn(0, 97)
                    vflowMarkers.add(SubPanelMarker(i, candles[i].time, vflowLine[i], "EMİLİM AL", raw, null, true))
                    lastVfBar = i
                } else if (dn) {
                    val raw = (60 + (if (rvol[i] >= 1.5) 14 else 6) + (if (mfi[i] >= 65) 10 else 0)).coerceIn(0, 97)
                    vflowMarkers.add(SubPanelMarker(i, candles[i].time, vflowLine[i], "DAĞITIM SAT", raw, null, false))
                    lastVfBar = i
                }
            }
        }
        out[SubPanelType.VFLOW_OSCILLATOR] = SubPanelSeriesData(
            type = SubPanelType.VFLOW_OSCILLATOR,
            primary = vflowLine,
            aux1 = vflowSig,
            histogram = vflowHist,
            refLines = listOf(45.0, 0.0, -45.0),
            markers = vflowMarkers,
            verdict = buildVerdictFromMarkers(
                "V-Flow",
                vflowMarkers,
                n,
                closed,
                vflowLine.last() > vflowSig.last(),
                "VF ${"%.1f".format(vflowLine.last())} · RVOL ${"%.1f".format(rvol.last())}x"
            )
        )

        // 27) SMART_SQUEEZE_RSI (Normalized Squeeze Pro momentum × centered RSI + zero-line compression dots)
        val sqzRsiLine = DoubleArray(n) { i ->
            val momNorm = tanh(sqz.momentum[i] / max(atr14[i] * 1.4, 1e-9)) * 75.0
            val rsiNorm = (rsi[i] - 50.0) * 0.9
            (0.62 * momNorm + 0.38 * rsiNorm).coerceIn(-100.0, 100.0)
        }
        val sqzRsiSig = MathIndicators.calcEMA(sqzRsiLine, 5)
        val sqzRsiMarkers = mutableListOf<SubPanelMarker>()
        for (i in 22 until n) {
            if (!candles[i].isClosed) continue
            if (sqz.releaseBar[i]) {
                val bull = sqzRsiLine[i] >= sqzRsiSig[i] && sqz.momentum[i] >= 0.0
                val raw = (64 + when (sqz.releaseQuality[i]) { "A" -> 20; "B" -> 12; else -> 4 }).coerceIn(0, 97)
                sqzRsiMarkers.add(SubPanelMarker(i, candles[i].time, sqzRsiLine[i], if (bull) "PATLAMA AL" else "KIRILIM SAT", raw, null, bull))
            }
        }
        val sqzRsiDetail = if (sqz.level.last() > 0) "Sıkışma Lv${sqz.level.last()} · RSI ${"%.0f".format(rsi.last())}" else "SR ${"%.1f".format(sqzRsiLine.last())} · RSI ${"%.0f".format(rsi.last())}"
        out[SubPanelType.SMART_SQUEEZE_RSI] = SubPanelSeriesData(
            type = SubPanelType.SMART_SQUEEZE_RSI,
            primary = sqzRsiLine,
            aux1 = sqzRsiSig,
            histogram = DoubleArray(n) { i -> tanh(sqz.momentum[i] / max(atr14[i] * 1.4, 1e-9)) * 65.0 },
            dots = sqz.level,
            refLines = listOf(50.0, 0.0, -50.0),
            markers = sqzRsiMarkers,
            verdict = if (sqz.level.last() >= 2) {
                SubPanelLiveVerdict("SIKIŞMA Lv${sqz.level.last()}", VerdictTone.WARN, 74, null, 0, sqzRsiDetail, null, null)
            } else {
                buildVerdictFromMarkers("SQZ×RSI", sqzRsiMarkers, n, closed, sqzRsiLine.last() > sqzRsiSig.last(), sqzRsiDetail)
            }
        )

        return out
    }

    private fun buildVerdictFromMarkers(
        name: String,
        markers: List<SubPanelMarker>,
        totalBars: Int,
        closed: List<Candle>,
        fallbackBull: Boolean,
        detail: String
    ): SubPanelLiveVerdict {
        val last = markers.lastOrNull()
        val barsAgo = if (last != null) (totalBars - 1 - last.barIndex).coerceAtLeast(0) else null
        return if (last != null && barsAgo != null && barsAgo <= 5) {
            SubPanelLiveVerdict(
                verdict = last.action,
                tone = if (last.isBull) VerdictTone.BULL else VerdictTone.BEAR,
                strengthRaw = last.strengthRaw,
                pCal = last.pCal,
                observationCount = if (last.pCal != null) closed.size else 0,
                detail = detail,
                lastSignalText = "${last.action} · SKOR ${last.strengthRaw} (${barsAgo}m)",
                barsAgo = barsAgo
            )
        } else {
            SubPanelLiveVerdict(
                verdict = if (fallbackBull) "CANLI AL" else "CANLI SAT",
                tone = if (fallbackBull) VerdictTone.BULL else VerdictTone.BEAR,
                strengthRaw = 54,
                pCal = null,
                observationCount = 0,
                detail = detail,
                lastSignalText = last?.let { "${it.action} · SKOR ${it.strengthRaw} (${barsAgo}m)" },
                barsAgo = barsAgo
            )
        }
    }

    // §20 15-System Evidence Matrix mapped to v2 Families
    fun buildEvidenceMatrix(
        candles: List<Candle>,
        geometry: GeometryBundle,
        subPanels: Map<SubPanelType, SubPanelSeriesData>,
        mtfAlign: Double,
        macroScore: Double,
        regime: RegimeState,
        direction: SignalDirection
    ): List<EvidenceItem> {
        val close = MathIndicators.extractClose(candles)
        val ema21 = MathIndicators.calcEMA(close, 21)
        val ema50 = MathIndicators.calcEMA(close, 50)
        val isTargetBull = direction != SignalDirection.SAT

        fun statusFor(bullish: Boolean?, neutral: Boolean = false): EvidenceStatus {
            if (neutral || bullish == null) return EvidenceStatus.NOTR
            return if (bullish == isTargetBull) EvidenceStatus.TEYIT else EvidenceStatus.CELISKI
        }

        val trendBull = ema21.last() >= ema50.last()
        val bosBull = geometry.latestBosChoch?.contains("↑")
        val formBias = geometry.formations.firstOrNull { it.qualityQ >= 55 }?.let {
            when (it.bias) {
                com.example.model.MarkerPolarity.BULL -> true
                com.example.model.MarkerPolarity.BEAR -> false
                else -> null
            }
        }
        val obBull = geometry.smcZones.firstOrNull()?.isBull
        val fibGolden = geometry.autoFib?.let { fib ->
            val g618 = fib.levels.firstOrNull { it.first == "0.618" }?.second ?: 0.0
            val px = close.last()
            abs(px - g618) / max(px, 1e-9) < 0.015
        } ?: false
        val tdiBull = subPanels[SubPanelType.TDI_PRO]?.let { it.primary.last() > (it.aux1?.last() ?: 50.0) }
        val earlyBull = subPanels[SubPanelType.EARLY_PULSE]?.let { it.primary.last() > 0 }
        val cvdBull = subPanels[SubPanelType.OBV_CVD]?.let { it.primary.last() > (it.aux1?.last() ?: 0.0) }
        val bub3Bull = subPanels[SubPanelType.BUB3]?.let { it.primary.last() > 0 }
        val macdBull = subPanels[SubPanelType.MACD]?.let { (it.histogram?.last() ?: 0.0) > 0 }
        val rsiBull = subPanels[SubPanelType.RSI]?.let { it.primary.last() > (it.aux1?.last() ?: 50.0) }

        return listOf(
            EvidenceItem(1, "Trend Geometrisi", IndicatorFamily.T, statusFor(trendBull), if (trendBull) "EMA21 ≥ EMA50" else "EMA21 < EMA50"),
            EvidenceItem(2, "Yapı Kırılımı (BOS/CHoCH)", IndicatorFamily.S, statusFor(bosBull, bosBull == null), geometry.latestBosChoch ?: "Beklemede"),
            EvidenceItem(3, "Çok Ölçekli MTF", IndicatorFamily.T, statusFor(mtfAlign > 0.15, abs(mtfAlign) <= 0.15), "Uyum ${"%.2f".format(mtfAlign)}"),
            EvidenceItem(4, "Mum Formasyonu", IndicatorFamily.S, statusFor(formBias, formBias == null), geometry.formations.firstOrNull()?.nameTr ?: "Aktif yok"),
            EvidenceItem(5, "Para Hafızası (OB/Likidite)", IndicatorFamily.S, statusFor(obBull, obBull == null), geometry.smcZones.firstOrNull()?.label ?: "Nötr"),
            EvidenceItem(6, "Fibonacci Golden Pocket", IndicatorFamily.S, if (fibGolden) EvidenceStatus.TEYIT else EvidenceStatus.NOTR, if (fibGolden) "0.618 bölgesi" else "Uzak"),
            EvidenceItem(7, "Alt Panel Bağlamı", IndicatorFamily.M, statusFor(rsiBull), subPanels[SubPanelType.RSI]?.verdict?.verdict ?: "Nötr"),
            EvidenceItem(
                8,
                "Makro Rüzgar",
                IndicatorFamily.X,
                if (macroScore.isFinite()) statusFor(macroScore >= 55, macroScore in 45.0..55.0) else EvidenceStatus.NOTR,
                if (macroScore.isFinite()) "Makro ${macroScore.toInt()}/100" else "VERİ YOK · Makro"
            ),
            EvidenceItem(9, "TDI Pro (VB)", IndicatorFamily.M, statusFor(tdiBull), subPanels[SubPanelType.TDI_PRO]?.verdict?.detail ?: ""),
            EvidenceItem(10, "Öncü Motor (EarlyPulse)", IndicatorFamily.M, statusFor(earlyBull), subPanels[SubPanelType.EARLY_PULSE]?.verdict?.detail ?: ""),
            EvidenceItem(11, "OBV / CVD Akışı", IndicatorFamily.F, statusFor(cvdBull), subPanels[SubPanelType.OBV_CVD]?.verdict?.detail ?: ""),
            EvidenceItem(12, "BUB3 Dip / Tepe", IndicatorFamily.M, statusFor(bub3Bull), subPanels[SubPanelType.BUB3]?.verdict?.detail ?: ""),
            EvidenceItem(13, "ADX & CHOP Rejimi", IndicatorFamily.T, if (regime.regime == MarketRegime.CHAOS) EvidenceStatus.CELISKI else EvidenceStatus.TEYIT, regime.regime.labelTr),
            EvidenceItem(14, "MACD İvmesi", IndicatorFamily.M, statusFor(macdBull), subPanels[SubPanelType.MACD]?.verdict?.detail ?: ""),
            EvidenceItem(15, "5P RSI & Diverjans", IndicatorFamily.M, statusFor(rsiBull), subPanels[SubPanelType.RSI]?.verdict?.lastSignalText ?: "Normal")
        )
    }
}
