package com.example.engine

import com.example.model.Candle
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

data class MacdResult(val macd: DoubleArray, val signal: DoubleArray, val hist: DoubleArray)
data class AdxResult(val adx: DoubleArray, val diPlus: DoubleArray, val diMinus: DoubleArray)
data class StochRsiResult(val k: DoubleArray, val d: DoubleArray)
data class WaveTrendResult(val wt1: DoubleArray, val wt2: DoubleArray)
data class BollingerResult(val mid: DoubleArray, val upper: DoubleArray, val lower: DoubleArray, val widthPct: DoubleArray)
data class SqueezeProResult(
    val momentum: DoubleArray,
    val level: IntArray,         // 0=none, 1=weak(2.0), 2=mid(1.5), 3=tight(1.0)
    val releaseBar: BooleanArray,
    val releaseQuality: Array<String?>, // A, B, C, or null
    val squeezeBars: IntArray
)
data class CvdResult(val delta: DoubleArray, val cvd: DoubleArray)

object MathIndicators {

    fun extractClose(candles: List<Candle>): DoubleArray = DoubleArray(candles.size) { candles[it].close }
    fun extractHigh(candles: List<Candle>): DoubleArray = DoubleArray(candles.size) { candles[it].high }
    fun extractLow(candles: List<Candle>): DoubleArray = DoubleArray(candles.size) { candles[it].low }
    fun extractOpen(candles: List<Candle>): DoubleArray = DoubleArray(candles.size) { candles[it].open }
    fun extractVolume(candles: List<Candle>): DoubleArray = DoubleArray(candles.size) { candles[it].volume }

    fun extractTakerBuy(candles: List<Candle>): DoubleArray = DoubleArray(candles.size) { i ->
        val c = candles[i]
        val tb = c.takerBuyBaseVolume
        if (tb != null && tb.isFinite() && tb >= 0.0) {
            tb.coerceAtMost(c.volume)
        } else {
            val span = max(c.high - c.low, 1e-12)
            val ratio = ((c.close - c.low) / span).coerceIn(0.15, 0.85)
            c.volume * ratio
        }
    }

    fun calcSMA(src: DoubleArray, period: Int): DoubleArray {
        val n = src.size
        val out = DoubleArray(n)
        if (n == 0 || period <= 1) return src.copyOf()
        var sum = 0.0
        for (i in 0 until n) {
            sum += src[i]
            if (i >= period) sum -= src[i - period]
            val count = min(i + 1, period)
            out[i] = sum / count
        }
        return out
    }

    fun calcEMA(src: DoubleArray, period: Int): DoubleArray {
        val n = src.size
        val out = DoubleArray(n)
        if (n == 0) return out
        val alpha = 2.0 / (period + 1.0)
        out[0] = src[0]
        for (i in 1 until n) {
            out[i] = alpha * src[i] + (1.0 - alpha) * out[i - 1]
        }
        return out
    }

    // Wilder RMA (alpha = 1/n) per §13.2
    fun calcRMA(src: DoubleArray, period: Int): DoubleArray {
        val n = src.size
        val out = DoubleArray(n)
        if (n == 0) return out
        val alpha = 1.0 / max(1, period)
        out[0] = src[0]
        for (i in 1 until n) {
            out[i] = alpha * src[i] + (1.0 - alpha) * out[i - 1]
        }
        return out
    }

    fun calcWMA(src: DoubleArray, period: Int): DoubleArray {
        val n = src.size
        val out = DoubleArray(n)
        if (n == 0 || period <= 1) return src.copyOf()
        for (i in 0 until n) {
            val len = min(i + 1, period)
            var num = 0.0
            var den = 0.0
            for (k in 0 until len) {
                val w = (len - k).toDouble()
                num += src[i - k] * w
                den += w
            }
            out[i] = if (den > 0.0) num / den else src[i]
        }
        return out
    }

    fun calcHMA(src: DoubleArray, period: Int): DoubleArray {
        val half = max(1, period / 2)
        val sqrtP = max(1, sqrt(period.toDouble()).toInt())
        val w1 = calcWMA(src, half)
        val w2 = calcWMA(src, period)
        val diff = DoubleArray(src.size) { 2.0 * w1[it] - w2[it] }
        return calcWMA(diff, sqrtP)
    }

    fun calcATR(high: DoubleArray, low: DoubleArray, close: DoubleArray, period: Int = 14): DoubleArray {
        val n = close.size
        val tr = DoubleArray(n)
        if (n == 0) return tr
        tr[0] = max(0.0, high[0] - low[0])
        for (i in 1 until n) {
            val tr1 = high[i] - low[i]
            val tr2 = abs(high[i] - close[i - 1])
            val tr3 = abs(low[i] - close[i - 1])
            tr[i] = max(tr1, max(tr2, tr3))
        }
        return calcRMA(tr, period)
    }

    fun calcParkinsonAtr(high: DoubleArray, low: DoubleArray, close: DoubleArray, period: Int = 14): DoubleArray {
        val n = close.size
        val wilder = calcATR(high, low, close, period)
        val rawPark = DoubleArray(n)
        val factor = 1.0 / (4.0 * ln(2.0))
        for (i in 0 until n) {
            val h = max(high[i], 1e-12)
            val l = max(low[i], 1e-12)
            val ratio = max(1.0, h / l)
            val r = ln(ratio)
            rawPark[i] = sqrt(factor * r * r) * close[i]
        }
        val parkSma = calcSMA(rawPark, period)
        return DoubleArray(n) { 0.65 * wilder[it] + 0.35 * parkSma[it] }
    }

    fun calcKAMA(close: DoubleArray, erPeriod: Int = 10, fastPeriod: Int = 2, slowPeriod: Int = 30): DoubleArray {
        val n = close.size
        val out = DoubleArray(n)
        if (n == 0) return out
        val fastSc = 2.0 / (fastPeriod + 1.0)
        val slowSc = 2.0 / (slowPeriod + 1.0)
        out[0] = close[0]
        for (i in 1 until n) {
            val er = if (i >= erPeriod) {
                val change = abs(close[i] - close[i - erPeriod])
                var vol = 0.0
                for (k in i - erPeriod + 1..i) vol += abs(close[k] - close[k - 1])
                if (vol > 1e-12) (change / vol).coerceIn(0.0, 1.0) else 0.0
            } else 0.5
            val sc = (er * (fastSc - slowSc) + slowSc).pow(2.0)
            out[i] = out[i - 1] + sc * (close[i] - out[i - 1])
        }
        return out
    }

    fun calcMcGinley(close: DoubleArray, period: Int = 14): DoubleArray {
        val n = close.size
        val out = DoubleArray(n)
        if (n == 0) return out
        out[0] = close[0]
        for (i in 1 until n) {
            val prev = max(out[i - 1], 1e-12)
            val ratio = (close[i] / prev).coerceIn(0.5, 2.0)
            val denom = period * ratio.pow(4.0)
            out[i] = prev + (close[i] - prev) / max(1.0, denom)
        }
        return out
    }

    fun calcRSI(close: DoubleArray, period: Int = 14): DoubleArray {
        val n = close.size
        val out = DoubleArray(n) { 50.0 }
        if (n < 2) return out
        val gains = DoubleArray(n)
        val losses = DoubleArray(n)
        for (i in 1 until n) {
            val diff = close[i] - close[i - 1]
            if (diff > 0) gains[i] = diff else losses[i] = -diff
        }
        val avgGain = calcRMA(gains, period)
        val avgLoss = calcRMA(losses, period)
        for (i in 1 until n) {
            val l = avgLoss[i]
            out[i] = if (l <= 1e-12) 100.0 else 100.0 - (100.0 / (1.0 + avgGain[i] / l))
        }
        return out
    }

    fun calcStochRSI(close: DoubleArray, rsiPeriod: Int = 14, stochPeriod: Int = 14, smoothK: Int = 3, smoothD: Int = 3): StochRsiResult {
        val rsi = calcRSI(close, rsiPeriod)
        val n = close.size
        val rawK = DoubleArray(n) { 50.0 }
        for (i in 0 until n) {
            val start = max(0, i - stochPeriod + 1)
            var minR = rsi[start]
            var maxR = rsi[start]
            for (j in start..i) {
                if (rsi[j] < minR) minR = rsi[j]
                if (rsi[j] > maxR) maxR = rsi[j]
            }
            val span = maxR - minR
            rawK[i] = if (span > 1e-9) ((rsi[i] - minR) / span) * 100.0 else 50.0
        }
        val k = calcSMA(rawK, smoothK)
        val d = calcSMA(k, smoothD)
        return StochRsiResult(k, d)
    }

    fun calcMACD(close: DoubleArray, fast: Int = 12, slow: Int = 26, sig: Int = 9): MacdResult {
        val emaFast = calcEMA(close, fast)
        val emaSlow = calcEMA(close, slow)
        val macd = DoubleArray(close.size) { emaFast[it] - emaSlow[it] }
        val signal = calcEMA(macd, sig)
        val hist = DoubleArray(close.size) { macd[it] - signal[it] }
        return MacdResult(macd, signal, hist)
    }

    fun calcCCI(high: DoubleArray, low: DoubleArray, close: DoubleArray, period: Int = 20): DoubleArray {
        val n = close.size
        val tp = DoubleArray(n) { (high[it] + low[it] + close[it]) / 3.0 }
        val sma = calcSMA(tp, period)
        val out = DoubleArray(n)
        for (i in 0 until n) {
            val start = max(0, i - period + 1)
            var mad = 0.0
            val count = i - start + 1
            for (j in start..i) mad += abs(tp[j] - sma[i])
            mad /= count
            out[i] = if (mad > 1e-12) (tp[i] - sma[i]) / (0.015 * mad) else 0.0
        }
        return out
    }

    fun calcWaveTrend(high: DoubleArray, low: DoubleArray, close: DoubleArray, n1: Int = 10, n2: Int = 21): WaveTrendResult {
        val n = close.size
        val hlc3 = DoubleArray(n) { (high[it] + low[it] + close[it]) / 3.0 }
        val esa = calcEMA(hlc3, n1)
        val diff = DoubleArray(n) { abs(hlc3[it] - esa[it]) }
        val d = calcEMA(diff, n1)
        val ci = DoubleArray(n) { i -> if (d[i] > 1e-12) (hlc3[i] - esa[i]) / (0.015 * d[i]) else 0.0 }
        val wt1 = calcEMA(ci, n2)
        val wt2 = calcSMA(wt1, 4)
        return WaveTrendResult(wt1, wt2)
    }

    fun calcADX(high: DoubleArray, low: DoubleArray, close: DoubleArray, period: Int = 14): AdxResult {
        val n = close.size
        val tr = DoubleArray(n)
        val dmPlus = DoubleArray(n)
        val dmMinus = DoubleArray(n)
        for (i in 1 until n) {
            tr[i] = max(high[i] - low[i], max(abs(high[i] - close[i - 1]), abs(low[i] - close[i - 1])))
            val upMove = high[i] - high[i - 1]
            val downMove = low[i - 1] - low[i]
            dmPlus[i] = if (upMove > downMove && upMove > 0) upMove else 0.0
            dmMinus[i] = if (downMove > upMove && downMove > 0) downMove else 0.0
        }
        val trRma = calcRMA(tr, period)
        val plusRma = calcRMA(dmPlus, period)
        val minusRma = calcRMA(dmMinus, period)
        val diPlus = DoubleArray(n)
        val diMinus = DoubleArray(n)
        val dx = DoubleArray(n)
        for (i in 0 until n) {
            val denom = max(trRma[i], 1e-12)
            diPlus[i] = (plusRma[i] / denom) * 100.0
            diMinus[i] = (minusRma[i] / denom) * 100.0
            val sumDi = diPlus[i] + diMinus[i]
            dx[i] = if (sumDi > 1e-9) (abs(diPlus[i] - diMinus[i]) / sumDi) * 100.0 else 0.0
        }
        val adx = calcRMA(dx, period)
        return AdxResult(adx, diPlus, diMinus)
    }

    fun calcChoppiness(high: DoubleArray, low: DoubleArray, close: DoubleArray, period: Int = 14): DoubleArray {
        val n = close.size
        val out = DoubleArray(n) { 50.0 }
        if (n < 2) return out
        val tr = DoubleArray(n)
        tr[0] = high[0] - low[0]
        for (i in 1 until n) {
            tr[i] = max(high[i] - low[i], max(abs(high[i] - close[i - 1]), abs(low[i] - close[i - 1])))
        }
        val logPeriod = ln(period.toDouble())
        for (i in period until n) {
            var sumTr = 0.0
            var maxH = high[i]
            var minL = low[i]
            for (j in i - period + 1..i) {
                sumTr += tr[j]
                if (high[j] > maxH) maxH = high[j]
                if (low[j] < minL) minL = low[j]
            }
            val range = max(maxH - minL, 1e-12)
            val ratio = max(1.0, sumTr / range)
            out[i] = (100.0 * ln(ratio) / logPeriod).coerceIn(0.0, 100.0)
        }
        return out
    }

    fun calcEfficiencyRatio(close: DoubleArray, period: Int = 10): DoubleArray {
        val n = close.size
        val out = DoubleArray(n) { 0.3 }
        for (i in period until n) {
            val net = abs(close[i] - close[i - period])
            var sum = 0.0
            for (j in i - period + 1..i) sum += abs(close[j] - close[j - 1])
            out[i] = if (sum > 1e-12) (net / sum).coerceIn(0.0, 1.0) else 0.0
        }
        return out
    }

    fun calcHurstExponent(close: DoubleArray, endIdx: Int, window: Int = 120): Double {
        val start = max(1, endIdx - window + 1)
        val count = endIdx - start + 1
        if (count < 32) return 0.50
        val rets = DoubleArray(count)
        for (k in 0 until count) {
            val idx = start + k
            val prev = max(close[idx - 1], 1e-12)
            rets[k] = ln(max(close[idx], 1e-12) / prev)
        }
        val scales = listOf(8, 16, 32, 64).filter { it <= count / 2 }
        if (scales.size < 2) return 0.50

        val logN = mutableListOf<Double>()
        val logRS = mutableListOf<Double>()
        for (s in scales) {
            val blocks = count / s
            if (blocks < 1) continue
            var rsSum = 0.0
            var validBlocks = 0
            for (b in 0 until blocks) {
                val bStart = b * s
                val slice = rets.sliceArray(bStart until bStart + s)
                val mean = slice.average()
                var cum = 0.0
                var minCum = 0.0
                var maxCum = 0.0
                var sqSum = 0.0
                for (r in slice) {
                    val d = r - mean
                    cum += d
                    if (cum < minCum) minCum = cum
                    if (cum > maxCum) maxCum = cum
                    sqSum += d * d
                }
                val std = sqrt(sqSum / s)
                if (std > 1e-12) {
                    rsSum += (maxCum - minCum) / std
                    validBlocks++
                }
            }
            if (validBlocks > 0) {
                logN.add(ln(s.toDouble()))
                logRS.add(ln(rsSum / validBlocks))
            }
        }
        if (logN.size < 2) return 0.50
        val meanX = logN.average()
        val meanY = logRS.average()
        var num = 0.0
        var den = 0.0
        for (i in logN.indices) {
            num += (logN[i] - meanX) * (logRS[i] - meanY)
            den += (logN[i] - meanX) * (logN[i] - meanX)
        }
        return if (den > 1e-12) (num / den).coerceIn(0.20, 0.85) else 0.50
    }

    fun calcLag1Autocorr(close: DoubleArray, endIdx: Int, window: Int = 50): Double {
        val start = max(2, endIdx - window + 1)
        val count = endIdx - start + 1
        if (count < 15) return 0.0
        val r = DoubleArray(count) { i ->
            val idx = start + i
            ln(max(close[idx], 1e-12) / max(close[idx - 1], 1e-12))
        }
        val mean = r.average()
        var num = 0.0
        var den = 0.0
        for (i in 1 until count) {
            num += (r[i] - mean) * (r[i - 1] - mean)
        }
        for (i in 0 until count) {
            den += (r[i] - mean) * (r[i] - mean)
        }
        return if (den > 1e-12) (num / den).coerceIn(-0.99, 0.99) else 0.0
    }

    fun calcBollinger(src: DoubleArray, period: Int = 20, mult: Double = 2.0): BollingerResult {
        val n = src.size
        val mid = calcSMA(src, period)
        val upper = DoubleArray(n)
        val lower = DoubleArray(n)
        val widthPct = DoubleArray(n)
        for (i in 0 until n) {
            val start = max(0, i - period + 1)
            val count = i - start + 1
            var sq = 0.0
            for (j in start..i) {
                val d = src[j] - mid[i]
                sq += d * d
            }
            val std = sqrt(sq / count)
            upper[i] = mid[i] + mult * std
            lower[i] = mid[i] - mult * std
            widthPct[i] = if (abs(mid[i]) > 1e-12) ((upper[i] - lower[i]) / abs(mid[i])) * 100.0 else 0.0
        }
        return BollingerResult(mid, upper, lower, widthPct)
    }

    fun calcLinearRegValue(src: DoubleArray, endIdx: Int, period: Int): Double {
        val start = max(0, endIdx - period + 1)
        val len = endIdx - start + 1
        if (len < 2) return src[endIdx]
        var sumX = 0.0
        var sumY = 0.0
        var sumXY = 0.0
        var sumXX = 0.0
        for (k in 0 until len) {
            val x = k.toDouble()
            val y = src[start + k]
            sumX += x
            sumY += y
            sumXY += x * y
            sumXX += x * x
        }
        val denom = len * sumXX - sumX * sumX
        if (abs(denom) < 1e-12) return sumY / len
        val slope = (len * sumXY - sumX * sumY) / denom
        val intercept = (sumY - slope * sumX) / len
        return intercept + slope * (len - 1)
    }

    // §3.3 3-Level Squeeze Pro (TTM_SQUEEZE_PRO)
    fun calcSqueezePro(
        high: DoubleArray,
        low: DoubleArray,
        close: DoubleArray,
        rvol: DoubleArray,
        adx: DoubleArray,
        period: Int = 20
    ): SqueezeProResult {
        val n = close.size
        val bb = calcBollinger(close, period, 2.0)
        val sma = calcSMA(close, period)
        val atr = calcATR(high, low, close, period)

        val level = IntArray(n)
        val squeezeBars = IntArray(n)
        val momSource = DoubleArray(n)
        val momentum = DoubleArray(n)
        val releaseBar = BooleanArray(n)
        val releaseQuality = arrayOfNulls<String>(n)

        for (i in 0 until n) {
            val start = max(0, i - period + 1)
            var hh = high[start]
            var ll = low[start]
            for (j in start..i) {
                if (high[j] > hh) hh = high[j]
                if (low[j] < ll) ll = low[j]
            }
            val midline = ((hh + ll) * 0.5 + sma[i]) * 0.5
            momSource[i] = close[i] - midline

            val kcUp20 = sma[i] + atr[i] * 2.0
            val kcDn20 = sma[i] - atr[i] * 2.0
            val kcUp15 = sma[i] + atr[i] * 1.5
            val kcDn15 = sma[i] - atr[i] * 1.5
            val kcUp10 = sma[i] + atr[i] * 1.0
            val kcDn10 = sma[i] - atr[i] * 1.0

            val lv = when {
                bb.upper[i] < kcUp10 && bb.lower[i] > kcDn10 -> 3 // Tight (Red)
                bb.upper[i] < kcUp15 && bb.lower[i] > kcDn15 -> 2 // Mid (Orange)
                bb.upper[i] < kcUp20 && bb.lower[i] > kcDn20 -> 1 // Weak (Yellow)
                else -> 0
            }
            level[i] = lv
            squeezeBars[i] = if (lv > 0) (if (i > 0) squeezeBars[i - 1] + 1 else 1) else 0
        }

        for (i in 0 until n) {
            momentum[i] = calcLinearRegValue(momSource, i, period)
            if (i > 0 && level[i - 1] > 0 && level[i] == 0 && squeezeBars[i - 1] >= 6) {
                releaseBar[i] = true
                val outBb = close[i] > bb.upper[i] || close[i] < bb.lower[i]
                val rvolOk = rvol[i] >= 1.2
                val adxRising = adx[i] > adx[i - 1]
                val score = (if (outBb) 1 else 0) + (if (rvolOk) 1 else 0) + (if (adxRising) 1 else 0)
                releaseQuality[i] = when (score) {
                    3 -> "A"
                    2 -> "B"
                    else -> "C"
                }
            }
        }
        return SqueezeProResult(momentum, level, releaseBar, releaseQuality, squeezeBars)
    }

    fun calcRVOL(volume: DoubleArray, period: Int = 20): DoubleArray {
        val sma = calcSMA(volume, period)
        return DoubleArray(volume.size) { i ->
            if (sma[i] > 1e-9) volume[i] / sma[i] else 1.0
        }
    }

    fun calcCMF(high: DoubleArray, low: DoubleArray, close: DoubleArray, volume: DoubleArray, period: Int = 20): DoubleArray {
        val n = close.size
        val mfv = DoubleArray(n)
        for (i in 0 until n) {
            val span = high[i] - low[i]
            val mfm = if (span > 1e-12) ((close[i] - low[i]) - (high[i] - close[i])) / span else 0.0
            mfv[i] = mfm * volume[i]
        }
        val out = DoubleArray(n)
        for (i in 0 until n) {
            val start = max(0, i - period + 1)
            var sumMfv = 0.0
            var sumVol = 0.0
            for (j in start..i) {
                sumMfv += mfv[j]
                sumVol += volume[j]
            }
            out[i] = if (sumVol > 1e-9) (sumMfv / sumVol).coerceIn(-1.0, 1.0) else 0.0
        }
        return out
    }

    fun calcMFI(high: DoubleArray, low: DoubleArray, close: DoubleArray, volume: DoubleArray, period: Int = 14): DoubleArray {
        val n = close.size
        val out = DoubleArray(n) { 50.0 }
        val tp = DoubleArray(n) { (high[it] + low[it] + close[it]) / 3.0 }
        val pos = DoubleArray(n)
        val neg = DoubleArray(n)
        for (i in 1 until n) {
            val mf = tp[i] * volume[i]
            if (tp[i] > tp[i - 1]) pos[i] = mf else if (tp[i] < tp[i - 1]) neg[i] = mf
        }
        for (i in 1 until n) {
            val start = max(1, i - period + 1)
            var sumP = 0.0
            var sumN = 0.0
            for (j in start..i) {
                sumP += pos[j]
                sumN += neg[j]
            }
            out[i] = if (sumN <= 1e-9) 100.0 else 100.0 - (100.0 / (1.0 + sumP / sumN))
        }
        return out
    }

    fun calcOBV(close: DoubleArray, volume: DoubleArray): DoubleArray {
        val n = close.size
        val out = DoubleArray(n)
        for (i in 1 until n) {
            out[i] = when {
                close[i] > close[i - 1] -> out[i - 1] + volume[i]
                close[i] < close[i - 1] -> out[i - 1] - volume[i]
                else -> out[i - 1]
            }
        }
        return out
    }

    fun calcCVD(volume: DoubleArray, takerBuy: DoubleArray): CvdResult {
        val n = volume.size
        val delta = DoubleArray(n)
        val cvd = DoubleArray(n)
        for (i in 0 until n) {
            val sell = max(0.0, volume[i] - takerBuy[i])
            delta[i] = takerBuy[i] - sell
            cvd[i] = (if (i > 0) cvd[i - 1] else 0.0) + delta[i]
        }
        return CvdResult(delta, cvd)
    }

    fun calcPercentileAt(series: DoubleArray, idx: Int, lookback: Int = 200): Double {
        val start = max(0, idx - lookback + 1)
        val cur = series[idx]
        var count = 0
        var below = 0
        for (j in start..idx) {
            count++
            if (series[j] <= cur) below++
        }
        return if (count > 0) (below.toDouble() / count.toDouble()).coerceIn(0.0, 1.0) else 0.5
    }

    fun calcZScoreAt(series: DoubleArray, idx: Int, lookback: Int = 24): Double {
        val start = max(0, idx - lookback + 1)
        val count = idx - start + 1
        if (count < 4) return 0.0
        var sum = 0.0
        for (j in start..idx) sum += series[j]
        val mean = sum / count
        var sq = 0.0
        for (j in start..idx) {
            val d = series[j] - mean
            sq += d * d
        }
        val sd = sqrt(sq / count)
        return if (sd > 1e-12) (series[idx] - mean) / sd else 0.0
    }
}
