package com.example.engine

import com.example.model.Candle
import com.example.model.MarketRegime
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max

data class LorentzianResult(
    val score: Double,       // [-1.0, +1.0]
    val reliability: Double, // |up - down| / k
    val upVotes: Int,
    val downVotes: Int,
    val isActive: Boolean
)

object LorentzianKnnEngine {

    // §3.1 Chronologically spaced kNN with Triple-Barrier labels
    fun evaluate(
        candles: List<Candle>,
        regime: MarketRegime,
        k: Int = 8,
        spacingStep: Int = 4,
        horizonBars: Int = 12
    ): LorentzianResult {
        val closed = candles.filter { it.isClosed }
        val n = closed.size
        if (n < 60) return LorentzianResult(0.0, 0.0, 0, 0, false)

        val high = MathIndicators.extractHigh(closed)
        val low = MathIndicators.extractLow(closed)
        val close = MathIndicators.extractClose(closed)

        val rsi = MathIndicators.calcRSI(close, 14)
        val wt = MathIndicators.calcWaveTrend(high, low, close, 10, 21).wt1
        val cci = MathIndicators.calcCCI(high, low, close, 20)
        val adx = MathIndicators.calcADX(high, low, close, 14).adx
        val er10 = MathIndicators.calcEfficiencyRatio(close, 10)
        val atr = MathIndicators.calcParkinsonAtr(high, low, close, 14)
        val atrPct = DoubleArray(n) { i -> if (close[i] > 0) atr[i] / close[i] else 0.0 }

        fun featuresAt(idx: Int): DoubleArray {
            val atrP = MathIndicators.calcPercentileAt(atrPct, idx, 120)
            return doubleArrayOf(
                (rsi[idx] / 100.0).coerceIn(0.0, 1.0),
                ((wt[idx] + 80.0) / 160.0).coerceIn(0.0, 1.0),
                ((cci[idx] + 200.0) / 400.0).coerceIn(0.0, 1.0),
                (adx[idx] / 60.0).coerceIn(0.0, 1.0),
                er10[idx].coerceIn(0.0, 1.0),
                atrP
            )
        }

        // Triple-barrier label for historical bar j (strictly purged before currentIdx - horizonBars)
        fun tripleBarrierLabel(j: Int): Int {
            val entry = close[j]
            val band = max(atr[j] * 1.0, entry * 0.002)
            val upper = entry + band
            val lower = entry - band
            val end = minOf(n - 1, j + horizonBars)
            for (t in j + 1..end) {
                val hitUp = high[t] >= upper
                val hitDn = low[t] <= lower
                if (hitUp && !hitDn) return 1
                if (hitDn && !hitUp) return -1
                if (hitUp && hitDn) return if (close[t] >= entry) 1 else -1
            }
            return when {
                close[end] > entry + band * 0.25 -> 1
                close[end] < entry - band * 0.25 -> -1
                else -> 0
            }
        }

        val currentIdx = n - 1
        val curFeat = featuresAt(currentIdx)
        val maxCandidateIdx = currentIdx - horizonBars - 1
        if (maxCandidateIdx < 25) return LorentzianResult(0.0, 0.0, 0, 0, false)

        val neighbors = mutableListOf<Pair<Double, Int>>() // (distance, label)
        var j = maxCandidateIdx
        while (j >= 25) {
            val label = tripleBarrierLabel(j)
            if (label != 0) {
                val candFeat = featuresAt(j)
                var dist = 0.0
                for (f in curFeat.indices) {
                    dist += ln(1.0 + abs(curFeat[f] - candFeat[f]))
                }
                neighbors.add(dist to label)
            }
            j -= spacingStep
        }

        if (neighbors.size < k) return LorentzianResult(0.0, 0.0, 0, 0, false)
        val topK = neighbors.sortedBy { it.first }.take(k)
        val up = topK.count { it.second > 0 }
        val dn = topK.count { it.second < 0 }
        val reliability = abs(up - dn).toDouble() / k.toDouble()
        // §3.1: If reliability < 0.25, do not vote
        if (reliability < 0.25) {
            return LorentzianResult(0.0, reliability, up, dn, false)
        }
        val rawScore = (up - dn).toDouble() / k.toDouble()
        val regimeScale = if (regime == MarketRegime.CHAOS) 0.5 else 1.0
        return LorentzianResult((rawScore * regimeScale).coerceIn(-1.0, 1.0), reliability, up, dn, true)
    }
}
