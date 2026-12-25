package com.example.engine

import com.example.model.Candle
import com.example.model.ChartOverlayBundle
import com.example.model.ParameterRegistry
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

data class SupertrendResult(val line: DoubleArray, val dir: IntArray, val flip: IntArray)
data class UtBotResult(val stop: DoubleArray, val dir: IntArray, val signal: IntArray)
data class KernelFusionResult(
    val base: DoubleArray,
    val q90Up: DoubleArray,
    val q90Dn: DoubleArray,
    val q97Up: DoubleArray,
    val q97Dn: DoubleArray,
    val reentry: IntArray // +1 BULL, -1 BEAR
)
data class NwResult(val mid: DoubleArray, val upper: DoubleArray, val lower: DoubleArray)
data class IchimokuResult(val tenkan: DoubleArray, val kijun: DoubleArray, val spanA: DoubleArray, val spanB: DoubleArray)
data class UtFusionXResult(val slowStop: DoubleArray, val slowDir: IntArray, val fastStop: DoubleArray, val fastDir: IntArray, val chandelier: DoubleArray, val signal: IntArray)

object OverlayCalculators {

    // §3.4 & §18.6: Winsorized ATR + 6% hysteresis + adaptive multiplier option
    fun calcSupertrend(
        high: DoubleArray,
        low: DoubleArray,
        close: DoubleArray,
        period: Int = 10,
        adaptiveMult: Boolean = true,
        fixedMult: Double = 3.0
    ): SupertrendResult {
        val n = close.size
        val atrRaw = MathIndicators.calcATR(high, low, close, period)
        val atrBase = MathIndicators.calcEMA(atrRaw, max(period * 2, 20))
        val atrPct = DoubleArray(n) { i -> if (close[i] > 0) atrRaw[i] / close[i] else 0.0 }

        val line = DoubleArray(n)
        val dir = IntArray(n) { 1 }
        val flip = IntArray(n)
        val upper = DoubleArray(n)
        val lower = DoubleArray(n)

        for (i in 0 until n) {
            val base = if (atrBase[i] > 1e-12) atrBase[i] else atrRaw[i]
            val stabilizedAtr = min(atrRaw[i], base * 1.65) * 0.75 + base * 0.25
            val volPct = MathIndicators.calcPercentileAt(atrPct, i, 120)
            val mult = if (adaptiveMult) (2.2 + 1.6 * volPct).coerceIn(2.2, 3.8) else fixedMult
            val hl2 = (high[i] + low[i]) * 0.5
            val rawUpper = hl2 + mult * stabilizedAtr
            val rawLower = hl2 - mult * stabilizedAtr

            if (i == 0) {
                upper[i] = rawUpper
                lower[i] = rawLower
                dir[i] = 1
                line[i] = lower[i]
                continue
            }
            lower[i] = if (rawLower > lower[i - 1] || close[i - 1] < lower[i - 1]) rawLower else lower[i - 1]
            upper[i] = if (rawUpper < upper[i - 1] || close[i - 1] > upper[i - 1]) rawUpper else upper[i - 1]

            val buffer = stabilizedAtr * 0.06
            if (dir[i - 1] == 1) {
                if (close[i] < lower[i] - buffer) {
                    dir[i] = -1
                    line[i] = upper[i]
                    flip[i] = -1
                } else {
                    dir[i] = 1
                    line[i] = lower[i]
                }
            } else {
                if (close[i] > upper[i] + buffer) {
                    dir[i] = 1
                    line[i] = lower[i]
                    flip[i] = 1
                } else {
                    dir[i] = -1
                    line[i] = upper[i]
                }
            }
        }
        return SupertrendResult(line, dir, flip)
    }

    // §18.6 Ratio-adaptive UT Bot
    fun calcUtBot(
        high: DoubleArray,
        low: DoubleArray,
        close: DoubleArray,
        keyValue: Double = 1.45,
        atrPeriod: Int = 10,
        maxChop: Double = 60.5
    ): UtBotResult {
        val n = close.size
        val atr = MathIndicators.calcATR(high, low, close, atrPeriod)
        val atrLong = MathIndicators.calcEMA(atr, max(atrPeriod * 3, 24))
        val chop = MathIndicators.calcChoppiness(high, low, close, 14)
        val src = MathIndicators.calcEMA(close, 2)

        val stop = DoubleArray(n)
        val dir = IntArray(n) { 1 }
        val signal = IntArray(n)
        if (n == 0) return UtBotResult(stop, dir, signal)
        stop[0] = src[0]
        var lastSig = -999

        for (i in 1 until n) {
            val ratio = if (atrLong[i] > 1e-12) atr[i] / atrLong[i] else 1.0
            val nLoss = keyValue * ratio.coerceIn(0.88, 1.26) * atr[i]
            val prevStop = stop[i - 1]
            val prevSrc = src[i - 1]
            val curSrc = src[i]

            if (curSrc > prevStop && prevSrc > prevStop) {
                stop[i] = max(prevStop, curSrc - nLoss)
                dir[i] = 1
            } else if (curSrc < prevStop && prevSrc < prevStop) {
                stop[i] = min(prevStop, curSrc + nLoss)
                dir[i] = -1
            } else if (curSrc > prevStop) {
                stop[i] = curSrc - nLoss
                dir[i] = 1
            } else {
                stop[i] = curSrc + nLoss
                dir[i] = -1
            }

            val closePos = (close[i] - low[i]) / max(high[i] - low[i], atr[i] * 0.2)
            if (i - lastSig >= 3 && chop[i] <= maxChop) {
                if (dir[i - 1] == -1 && dir[i] == 1 && close[i] > stop[i] && closePos >= 0.42) {
                    signal[i] = 1
                    lastSig = i
                } else if (dir[i - 1] == 1 && dir[i] == -1 && close[i] < stop[i] && closePos <= 0.58) {
                    signal[i] = -1
                    lastSig = i
                }
            }
        }
        return UtBotResult(stop, dir, signal)
    }

    // §18.2 NQ-UT Fusion X + Chandelier Exit
    fun calcUtFusionX(
        high: DoubleArray,
        low: DoubleArray,
        close: DoubleArray,
        slowKey: Double = 2.5,
        fastKey: Double = 1.15,
        chandelierPeriod: Int = 22,
        chandelierMult: Double = 3.0
    ): UtFusionXResult {
        val n = close.size
        val slow = calcUtBot(high, low, close, slowKey, 20, 65.0)
        val fast = calcUtBot(high, low, close, fastKey, 10, 62.0)
        val atr22 = MathIndicators.calcATR(high, low, close, chandelierPeriod)
        val chandelier = DoubleArray(n)
        val signal = IntArray(n)

        for (i in 0 until n) {
            val start = max(0, i - chandelierPeriod + 1)
            var hh = high[start]
            var ll = low[start]
            for (j in start..i) {
                if (high[j] > hh) hh = high[j]
                if (low[j] < ll) ll = low[j]
            }
            chandelier[i] = if (slow.dir[i] >= 0) hh - chandelierMult * atr22[i] else ll + chandelierMult * atr22[i]
            if (i > 0) {
                if (slow.dir[i] == 1 && fast.signal[i] == 1) signal[i] = 1
                else if (slow.dir[i] == -1 && fast.signal[i] == -1) signal[i] = -1
            }
        }
        return UtFusionXResult(slow.stop, slow.dir, fast.stop, fast.dir, chandelier, signal)
    }

    // §3.2 Causal Non-Repainting Nadaraya-Watson with Causal MAE band
    fun calcCausalNW(
        close: DoubleArray,
        bandwidth: Double = 8.0,
        maeMult: Double = 2.3,
        lookback: Int = 64
    ): NwResult {
        val n = close.size
        val mid = DoubleArray(n)
        val upper = DoubleArray(n)
        val lower = DoubleArray(n)
        val absErr = DoubleArray(n)

        for (i in 0 until n) {
            var num = 0.0
            var den = 0.0
            val start = max(0, i - lookback + 1)
            for (j in start..i) {
                val dist = (i - j).toDouble()
                val w = exp(-(dist * dist) / (2.0 * bandwidth * bandwidth))
                num += close[j] * w
                den += w
            }
            mid[i] = if (den > 0.0) num / den else close[i]
            absErr[i] = abs(close[i] - mid[i])
        }

        val mae = MathIndicators.calcSMA(absErr, min(lookback, 48))
        for (i in 0 until n) {
            upper[i] = mid[i] + maeMult * mae[i]
            lower[i] = mid[i] - maeMult * mae[i]
        }
        return NwResult(mid, upper, lower)
    }

    // §18.3 NQ-KernelFusion PRO (Causal Rational Quadratic + KAMA + Q90/Q97 residual envelopes)
    fun calcKernelFusionPro(
        high: DoubleArray,
        low: DoubleArray,
        close: DoubleArray,
        h: Double = 12.0,
        alpha: Double = 2.5,
        lookback: Int = 64
    ): KernelFusionResult {
        val n = close.size
        val kama = MathIndicators.calcKAMA(close, 14, 2, 30)
        val rq = DoubleArray(n)
        val base = DoubleArray(n)
        val res = DoubleArray(n)

        for (i in 0 until n) {
            var num = 0.0
            var den = 0.0
            val start = max(0, i - lookback + 1)
            for (j in start..i) {
                val d = (i - j).toDouble()
                val w = (1.0 + (d * d) / (2.0 * alpha * h * h)).pow(-alpha)
                num += close[j] * w
                den += w
            }
            rq[i] = if (den > 0.0) num / den else close[i]
            base[i] = 0.65 * rq[i] + 0.35 * kama[i]
            res[i] = abs(close[i] - base[i])
        }

        val q90Up = DoubleArray(n)
        val q90Dn = DoubleArray(n)
        val q97Up = DoubleArray(n)
        val q97Dn = DoubleArray(n)
        val reentry = IntArray(n)

        val buf = DoubleArray(120)
        for (i in 0 until n) {
            val start = max(0, i - 119)
            val count = i - start + 1
            for (k in 0 until count) buf[k] = res[start + k]
            val sorted = buf.copyOf(count).apply { sort() }
            val q90 = sorted[((count - 1) * 0.90).toInt().coerceIn(0, count - 1)]
            val q97 = sorted[((count - 1) * 0.97).toInt().coerceIn(0, count - 1)]
            q90Up[i] = base[i] + q90
            q90Dn[i] = base[i] - q90
            q97Up[i] = base[i] + q97
            q97Dn[i] = base[i] - q97

            if (i > 0) {
                val span = max(high[i] - low[i], 1e-12)
                val closeLoc = (close[i] - low[i]) / span
                if (close[i - 1] < q90Dn[i - 1] && close[i] >= q90Dn[i] && closeLoc >= 0.55) {
                    reentry[i] = 1
                } else if (close[i - 1] > q90Up[i - 1] && close[i] <= q90Up[i] && closeLoc <= 0.45) {
                    reentry[i] = -1
                }
            }
        }
        return KernelFusionResult(base, q90Up, q90Dn, q97Up, q97Dn, reentry)
    }

    fun calcIchimoku(high: DoubleArray, low: DoubleArray): IchimokuResult {
        val n = high.size
        fun midRange(idx: Int, p: Int): Double {
            val s = max(0, idx - p + 1)
            var hh = high[s]
            var ll = low[s]
            for (j in s..idx) {
                if (high[j] > hh) hh = high[j]
                if (low[j] < ll) ll = low[j]
            }
            return (hh + ll) * 0.5
        }
        val tenkan = DoubleArray(n) { midRange(it, 9) }
        val kijun = DoubleArray(n) { midRange(it, 26) }
        val spanA = DoubleArray(n) { (tenkan[it] + kijun[it]) * 0.5 }
        val spanB = DoubleArray(n) { midRange(it, 52) }
        return IchimokuResult(tenkan, kijun, spanA, spanB)
    }

    fun calcSSLHybrid(high: DoubleArray, low: DoubleArray, close: DoubleArray, period: Int = 60): Pair<DoubleArray, DoubleArray> {
        val n = close.size
        val hmaHigh = MathIndicators.calcHMA(high, period)
        val hmaLow = MathIndicators.calcHMA(low, period)
        val sslUp = DoubleArray(n)
        val sslDown = DoubleArray(n)
        var hlv = 1
        for (i in 0 until n) {
            if (close[i] > hmaHigh[i]) hlv = 1 else if (close[i] < hmaLow[i]) hlv = -1
            sslUp[i] = if (hlv < 0) hmaLow[i] else hmaHigh[i]
            sslDown[i] = if (hlv < 0) hmaHigh[i] else hmaLow[i]
        }
        return sslUp to sslDown
    }

    fun calcDonchian(high: DoubleArray, low: DoubleArray, period: Int = 20): Pair<DoubleArray, DoubleArray> {
        val n = high.size
        val up = DoubleArray(n)
        val dn = DoubleArray(n)
        for (i in 0 until n) {
            val s = max(0, i - period + 1)
            var hh = high[s]
            var ll = low[s]
            for (j in s..i) {
                if (high[j] > hh) hh = high[j]
                if (low[j] < ll) ll = low[j]
            }
            up[i] = hh
            dn[i] = ll
        }
        return up to dn
    }

    fun calcRollingVWAP(high: DoubleArray, low: DoubleArray, close: DoubleArray, volume: DoubleArray, window: Int = 96): DoubleArray {
        val n = close.size
        val out = DoubleArray(n)
        for (i in 0 until n) {
            val s = max(0, i - window + 1)
            var pv = 0.0
            var vSum = 0.0
            for (j in s..i) {
                val tp = (high[j] + low[j] + close[j]) / 3.0
                pv += tp * volume[j]
                vSum += volume[j]
            }
            out[i] = if (vSum > 1e-9) pv / vSum else close[i]
        }
        return out
    }

    fun calcSwingAVWAP(high: DoubleArray, low: DoubleArray, close: DoubleArray, volume: DoubleArray): Pair<DoubleArray, DoubleArray> {
        val n = close.size
        val avwapHigh = DoubleArray(n)
        val avwapLow = DoubleArray(n)
        if (n == 0) return avwapHigh to avwapLow
        val lookback = min(n, 120)
        val startIdx = n - lookback
        var hiIdx = startIdx
        var loIdx = startIdx
        for (i in startIdx until n) {
            if (high[i] >= high[hiIdx]) hiIdx = i
            if (low[i] <= low[loIdx]) loIdx = i
        }
        fun anchoredFrom(anchor: Int, target: DoubleArray) {
            var pv = 0.0
            var vSum = 0.0
            for (i in 0 until n) {
                if (i < anchor) {
                    target[i] = Double.NaN
                } else {
                    val tp = (high[i] + low[i] + close[i]) / 3.0
                    pv += tp * volume[i]
                    vSum += volume[i]
                    target[i] = if (vSum > 1e-9) pv / vSum else close[i]
                }
            }
        }
        anchoredFrom(hiIdx, avwapHigh)
        anchoredFrom(loIdx, avwapLow)
        return avwapHigh to avwapLow
    }

    // New High-Craft Combined Institutional Overlays
    data class ApexConfluenceResult(val mid: DoubleArray, val upper: DoubleArray, val lower: DoubleArray, val dir: IntArray)
    data class VwapCloudResult(val up15: DoubleArray, val dn15: DoubleArray, val up25: DoubleArray, val dn25: DoubleArray)
    data class AlphaTrendResult(val line: DoubleArray, val signal: DoubleArray, val dir: IntArray)
    data class KalmanRibbonResult(val line: DoubleArray, val upper: DoubleArray, val lower: DoubleArray)

    fun calcApexConfluence(
        high: DoubleArray,
        low: DoubleArray,
        close: DoubleArray,
        volume: DoubleArray,
        hma34: DoubleArray = MathIndicators.calcHMA(close, 34),
        kama14: DoubleArray = MathIndicators.calcKAMA(close, 14, 2, 30),
        vwap96: DoubleArray = calcRollingVWAP(high, low, close, volume, 96),
        atr14: DoubleArray = MathIndicators.calcATR(high, low, close, 14)
    ): ApexConfluenceResult {
        val n = close.size
        val mid = DoubleArray(n)
        val upper = DoubleArray(n)
        val lower = DoubleArray(n)
        val dir = IntArray(n)
        for (i in 0 until n) {
            val m = 0.45 * hma34[i] + 0.30 * kama14[i] + 0.25 * vwap96[i]
            val spread = max(abs(hma34[i] - kama14[i]), abs(hma34[i] - vwap96[i]))
            val band = max(0.32 * atr14[i], min(spread * 0.85, 1.35 * atr14[i]))
            mid[i] = m
            upper[i] = m + band
            lower[i] = m - band
            dir[i] = when {
                close[i] > m && hma34[i] >= kama14[i] && hma34[i] >= vwap96[i] -> 1
                close[i] < m && hma34[i] <= kama14[i] && hma34[i] <= vwap96[i] -> -1
                else -> 0
            }
        }
        return ApexConfluenceResult(mid, upper, lower, dir)
    }

    fun calcVwapSigmaCloud(
        high: DoubleArray,
        low: DoubleArray,
        close: DoubleArray,
        volume: DoubleArray,
        window: Int = 96
    ): VwapCloudResult {
        val n = close.size
        val up15 = DoubleArray(n)
        val dn15 = DoubleArray(n)
        val up25 = DoubleArray(n)
        val dn25 = DoubleArray(n)
        for (i in 0 until n) {
            val s = max(0, i - window + 1)
            var pv = 0.0
            var pv2 = 0.0
            var vSum = 0.0
            for (j in s..i) {
                val tp = (high[j] + low[j] + close[j]) / 3.0
                val v = max(volume[j], 0.0)
                pv += tp * v
                pv2 += tp * tp * v
                vSum += v
            }
            if (vSum > 1e-9) {
                val mean = pv / vSum
                val variance = max(0.0, (pv2 / vSum) - mean * mean)
                val sd = kotlin.math.sqrt(variance)
                up15[i] = mean + 1.5 * sd
                dn15[i] = mean - 1.5 * sd
                up25[i] = mean + 2.5 * sd
                dn25[i] = mean - 2.5 * sd
            } else {
                up15[i] = close[i]; dn15[i] = close[i]; up25[i] = close[i]; dn25[i] = close[i]
            }
        }
        return VwapCloudResult(up15, dn15, up25, dn25)
    }

    fun calcDualAlphaTrend(
        high: DoubleArray,
        low: DoubleArray,
        close: DoubleArray,
        volume: DoubleArray,
        period: Int = 14,
        mult: Double = 1.15
    ): AlphaTrendResult {
        val n = close.size
        val line = DoubleArray(n)
        val sig = DoubleArray(n)
        val dir = IntArray(n) { 1 }
        if (n == 0) return AlphaTrendResult(line, sig, dir)
        val mfi = MathIndicators.calcMFI(high, low, close, volume, period)
        val atr = MathIndicators.calcATR(high, low, close, period)
        line[0] = close[0]
        sig[0] = close[0]
        for (i in 1 until n) {
            val upT = low[i] - atr[i] * mult
            val dnT = high[i] + atr[i] * mult
            line[i] = if (mfi[i] >= 50.0) {
                if (upT < line[i - 1]) line[i - 1] else upT
            } else {
                if (dnT > line[i - 1]) line[i - 1] else dnT
            }
            sig[i] = if (i >= 2) line[i - 2] else line[0]
            dir[i] = when {
                line[i] > sig[i] -> 1
                line[i] < sig[i] -> -1
                else -> dir[i - 1]
            }
        }
        return AlphaTrendResult(line, sig, dir)
    }

    fun calcKalmanRibbon(
        high: DoubleArray,
        low: DoubleArray,
        close: DoubleArray
    ): KalmanRibbonResult {
        val n = close.size
        val line = DoubleArray(n)
        val upper = DoubleArray(n)
        val lower = DoubleArray(n)
        if (n == 0) return KalmanRibbonResult(line, upper, lower)
        val atr14 = MathIndicators.calcATR(high, low, close, 14)
        var x = close[0]
        var p = max(atr14[0] * atr14[0], close[0] * close[0] * 1e-6)
        var innovMae = atr14[0] * 0.5
        for (i in 0 until n) {
            val measVar = max(atr14[i] * atr14[i] * 0.42, close[i] * close[i] * 1e-8)
            val procVar = measVar * 0.14
            p += procVar
            val k = p / (p + measVar)
            val innov = close[i] - x
            x += k * innov
            p = (1.0 - k) * p
            innovMae = 0.85 * innovMae + 0.15 * abs(innov)
            val band = max(innovMae * 1.35, atr14[i] * 0.25)
            line[i] = x
            upper[i] = x + band
            lower[i] = x - band
        }
        return KalmanRibbonResult(line, upper, lower)
    }

    fun computeAllOverlays(candles: List<Candle>, params: ParameterRegistry): ChartOverlayBundle {
        val n = candles.size
        val high = MathIndicators.extractHigh(candles)
        val low = MathIndicators.extractLow(candles)
        val close = MathIndicators.extractClose(candles)
        val volume = MathIndicators.extractVolume(candles)

        val st = calcSupertrend(high, low, close, params.supertrendPeriod, params.supertrendAdaptiveMult, params.supertrendFixedMult)
        val ut = calcUtBot(high, low, close, params.utBotKey, params.utBotAtrPeriod, params.utBotMaxChop)
        val utx = calcUtFusionX(high, low, close, params.utxSlowKey, params.utxFastKey, params.chandelierPeriod, params.chandelierMult)
        val kf = calcKernelFusionPro(high, low, close)
        val nw = calcCausalNW(close, params.kernelBandwidth)
        val ema9 = MathIndicators.calcEMA(close, 9)
        val ema21 = MathIndicators.calcEMA(close, 21)
        val ema50 = MathIndicators.calcEMA(close, 50)
        val ema200 = MathIndicators.calcEMA(close, 200)
        val hull55 = MathIndicators.calcHMA(close, 55)
        val (sslUp, sslDown) = calcSSLHybrid(high, low, close, 60)
        val ichi = calcIchimoku(high, low)
        val bb = MathIndicators.calcBollinger(close, 20, 2.0)
        val atr14 = MathIndicators.calcATR(high, low, close, 14)
        val atr20 = MathIndicators.calcATR(high, low, close, 20)
        val sma20 = MathIndicators.calcSMA(close, 20)
        val kcUp = DoubleArray(n) { sma20[it] + atr20[it] * params.squeezeKcMultMid }
        val kcDn = DoubleArray(n) { sma20[it] - atr20[it] * params.squeezeKcMultMid }
        val (donUp, donDn) = calcDonchian(high, low, 20)
        val vwap96 = calcRollingVWAP(high, low, close, volume, 96)
        val (avwapHi, avwapLo) = calcSwingAVWAP(high, low, close, volume)
        val mcg14 = MathIndicators.calcMcGinley(close, 14)

        val kama14 = MathIndicators.calcKAMA(close, 14, 2, 30)
        val hma34 = MathIndicators.calcHMA(close, 34)
        val vecUpper = DoubleArray(n) { kama14[it] + atr20[it] * 0.85 }
        val vecLower = DoubleArray(n) { kama14[it] - atr20[it] * 0.85 }

        // New Combined Institutional Overlays
        val apex = calcApexConfluence(high, low, close, volume, hma34, kama14, vwap96, atr14)
        val vwapCloud = calcVwapSigmaCloud(high, low, close, volume, 96)
        val alphaTrend = calcDualAlphaTrend(high, low, close, volume, 14, 1.15)
        val kalman = calcKalmanRibbon(high, low, close)

        return ChartOverlayBundle(
            supertrendLine = st.line,
            supertrendDir = st.dir,
            utStop = ut.stop,
            utDir = ut.dir,
            utxSlow = utx.slowStop,
            utxFast = utx.fastStop,
            chandelier = utx.chandelier,
            kernelBase = kf.base,
            kernelQ90Up = kf.q90Up,
            kernelQ90Dn = kf.q90Dn,
            kernelQ97Up = kf.q97Up,
            kernelQ97Dn = kf.q97Dn,
            nwMid = nw.mid,
            nwUpper = nw.upper,
            nwLower = nw.lower,
            ema9 = ema9,
            ema21 = ema21,
            ema50 = ema50,
            ema200 = ema200,
            hull55 = hull55,
            sslUp = sslUp,
            sslDown = sslDown,
            ichiTenkan = ichi.tenkan,
            ichiKijun = ichi.kijun,
            ichiSpanA = ichi.spanA,
            ichiSpanB = ichi.spanB,
            bbUpper = bb.upper,
            bbLower = bb.lower,
            kcUpper = kcUp,
            kcLower = kcDn,
            donchianUpper = donUp,
            donchianLower = donDn,
            vwap96 = vwap96,
            avwapHigh = avwapHi,
            avwapLow = avwapLo,
            mcg14 = mcg14,
            vectorUpper = vecUpper,
            vectorLower = vecLower,
            apexMid = apex.mid,
            apexUpper = apex.upper,
            apexLower = apex.lower,
            apexDir = apex.dir,
            vwapCloudUp15 = vwapCloud.up15,
            vwapCloudDn15 = vwapCloud.dn15,
            vwapCloudUp25 = vwapCloud.up25,
            vwapCloudDn25 = vwapCloud.dn25,
            alphaTrend = alphaTrend.line,
            alphaTrendSig = alphaTrend.signal,
            alphaTrendDir = alphaTrend.dir,
            kalmanLine = kalman.line,
            kalmanUpper = kalman.upper,
            kalmanLower = kalman.lower
        )
    }
}
