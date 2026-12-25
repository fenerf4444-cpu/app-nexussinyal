package com.example.engine

import com.example.model.ActivePosition
import com.example.model.EngineSnapshot
import com.example.model.JournalEntry
import com.example.model.JournalOutcome
import com.example.model.MarketBundle
import com.example.model.RiskSettings
import com.example.model.SignalDirection
import com.example.model.SignalLabel
import com.example.model.TradeHorizon
import com.example.model.TradePlan
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

data class RiskEvaluation(
    val approved: Boolean,
    val vetoReasons: List<String>,
    val recommendedLeverage: Int,
    val maxAllowedLeverage: Int,
    val liqPrice: Double,
    val sizeUsd: Double,
    val maxLossUsd: Double,
    val netRr: Double,
    val netEvR: Double,
    val dataQualityScore: Double
)

data class LlmValidationResult(
    val accepted: Boolean,
    val rejectionReason: String?
)

object RiskGovernor {
    private val allowedLeverageTiers = listOf(2, 3, 5, 10)
    private const val MAINT_MARGIN_PCT = 0.50
    private const val ROUND_TRIP_FEE_PCT = 0.12

    fun evaluate(
        bundle: MarketBundle,
        snapshot: EngineSnapshot,
        settings: RiskSettings,
        openPositions: List<ActivePosition>,
        journal: List<JournalEntry>,
        nowMs: Long = System.currentTimeMillis()
    ): RiskEvaluation {
        val sig = snapshot.signal
        val plan = sig.plan
        val vetoes = sig.vetoes.toMutableList()

        // 1. Data quality & 500-bar history aggregate [0..1]
        val avgQuality = if (bundle.qualities.isEmpty()) 0.5 else {
            bundle.qualities.values.map { it.quality }.average().coerceIn(0.0, 1.0)
        }
        if (avgQuality < 0.45) {
            vetoes.add("Veri kalitesi çok düşük (${"%.2f".format(avgQuality)})")
        }
        if (sig.insufficientHistory500) {
            vetoes.add("INSUFFICIENT_HISTORY · 500 kapalı bar şartı (${sig.closedBarCount}/500)")
        }
        if (bundle.crossVenue?.divergenceWarning == true) {
            vetoes.add(bundle.crossVenue.divergenceNote ?: "CROSS_VENUE_DIVERGENCE uyarısı")
        }
        if (sig.entryLocation?.noChaseBlocked == true) {
            vetoes.add("Konum Kapısı · Kovalama yok (${sig.entryLocation.locationState.labelTr})")
        }
        if (sig.executionQuality?.feasible == false) {
            vetoes.add("Yürütme Kalitesi · ${sig.executionQuality.reasonIfInfeasible ?: "Maliyet sınırı aşıldı"}")
        }

        // 2. Hard quant thresholds (§7)
        if (sig.direction == SignalDirection.YOK || plan == null) {
            vetoes.add("Net yön veya işlem planı yok")
        }
        if (sig.nEff < 2.8) {
            vetoes.add("Etkin aile sayısı yetersiz (N_eff=${"%.1f".format(sig.nEff)} < 2.8)")
        }
        val alignedCount = sig.families.values.count { vote ->
            when (sig.direction) {
                SignalDirection.AL -> vote.score >= 0.15 && vote.quality > 0.25
                SignalDirection.SAT -> vote.score <= -0.15 && vote.quality > 0.25
                SignalDirection.YOK -> false
            }
        }
        if (sig.direction != SignalDirection.YOK && alignedCount < 3) {
            vetoes.add("Aynı yönde en az 3 aile uyumu yok ($alignedCount/3)")
        }
        if (sig.metaProb < 0.52) {
            vetoes.add("Meta-etiket skoru eşik altında (${"%.2f".format(sig.metaProb)} < 0.52)")
        }

        // 3. Portfolio & daily drawdown guards (§7)
        val dayCutoff = nowMs - 86_400_000L
        val dailyLossPct = journal
            .filter { it.closedAtMs >= dayCutoff && it.realizedUsd < 0 }
            .sumOf { abs(it.realizedUsd) } / max(settings.capitalUsd, 1.0) * 100.0
        if (dailyLossPct >= settings.dailyLossLimitPct) {
            vetoes.add("Günlük zarar limiti doldu (%${"%.2f".format(dailyLossPct)} ≥ %${"%.1f".format(settings.dailyLossLimitPct)})")
        }

        val recentClosed = journal.sortedByDescending { it.closedAtMs }.take(3)
        if (recentClosed.size == 3 && recentClosed.all { it.outcome == JournalOutcome.SL }) {
            val lastSlAgoMs = nowMs - recentClosed.first().closedAtMs
            if (lastSlAgoMs < 4 * 3_600_000L) {
                vetoes.add("Art arda 3 SL sonrası 4 saat zorunlu dinlenme aktif")
            }
        }

        if (openPositions.size >= 3) {
            vetoes.add("Maksimum 3 eşzamanlı açık pozisyon sınırında")
        }

        // 4. Net R:R after spread + ASSUMED_FEE + slippage + funding (§7 & §33)
        val totalCostBps = sig.executionQuality?.totalCostBps ?: plan?.estimatedCostBps ?: 12.0
        val netRr = computeNetRr(plan, totalCostBps)
        if (plan != null && netRr < 1.5) {
            vetoes.add("Maliyet sonrası Net R:R yetersiz (${"%.2f".format(netRr)} < 1.50)")
        }

        // 5. Safe Leverage Formula (§7): liqDistPct >= 3 * stopPct
        val entry = plan?.entry ?: bundle.ticker?.lastPrice ?: bundle.ltfCandles.lastOrNull()?.close ?: 1.0
        val sl = plan?.sl ?: entry * 0.985
        val stopPct = (abs(entry - sl) / max(entry, 1e-9)).coerceIn(0.002, 0.25)

        var cap = if (sig.horizon == TradeHorizon.SCALP) 10 else 5
        if (avgQuality < 0.80 || sig.label == SignalLabel.ERKEN) {
            cap = max(2, cap / 2)
        }
        val formulaMax = floor(100.0 / (3.0 * stopPct * 100.0 + MAINT_MARGIN_PCT + ROUND_TRIP_FEE_PCT)).toInt()
        val levMax = min(cap, max(1, formulaMax))

        val canUse10x = sig.confidence >= 85 && sig.pCal != null
        val recommendedLev = allowedLeverageTiers
            .filter { it <= levMax && (it < 10 || canUse10x) }
            .maxOrNull() ?: min(2, levMax).coerceAtLeast(1)

        // Position size comes strictly from risk% first (immutable <= 1.0% cap)
        val riskPct = settings.riskPerTradePct.coerceIn(0.1, 1.0)
        val maxLossUsd = settings.capitalUsd * (riskPct / 100.0)
        val sizeUsd = (maxLossUsd / stopPct).coerceAtMost(settings.capitalUsd * recommendedLev)

        val liqDistFraction = (1.0 / recommendedLev.toDouble() - (MAINT_MARGIN_PCT + ROUND_TRIP_FEE_PCT) / 100.0)
            .coerceIn(0.02, 0.95)
        val liqPrice = when (sig.direction) {
            SignalDirection.SAT -> entry * (1.0 + liqDistFraction)
            else -> entry * (1.0 - liqDistFraction)
        }

        // Net Expectancy R
        val pEst = sig.pCal ?: (0.38 + (sig.confidence / 100.0) * 0.22).coerceIn(0.35, 0.62)
        val costR = totalCostBps / max(stopPct * 10_000.0, 1.0)
        val netEvR = (pEst * netRr - (1.0 - pEst) * 1.0 - costR).coerceIn(-1.0, 4.0)

        val distinctVetoes = vetoes.distinct()
        return RiskEvaluation(
            approved = distinctVetoes.isEmpty(),
            vetoReasons = distinctVetoes,
            recommendedLeverage = recommendedLev,
            maxAllowedLeverage = levMax,
            liqPrice = liqPrice,
            sizeUsd = sizeUsd,
            maxLossUsd = maxLossUsd,
            netRr = netRr,
            netEvR = netEvR,
            dataQualityScore = avgQuality
        )
    }

    private fun computeNetRr(plan: TradePlan?, costBpsOverride: Double): Double {
        if (plan == null) return 0.0
        val risk = abs(plan.entry - plan.sl)
        if (risk <= 1e-9) return 0.0
        val costAbs = plan.entry * (costBpsOverride / 10_000.0)
        val netReward = max(0.0, abs(plan.tp2 - plan.entry) - costAbs)
        return netReward / (risk + costAbs * 0.25)
    }

    /**
     * Strict §3.2 & §14.3-4 Validator:
     * LLM cannot bypass vetoed signals or alter entry/SL/TP beyond ±0.05%.
     */
    fun validateLlmDraft(
        llmEntry: Double?,
        llmSl: Double?,
        llmTp1: Double?,
        llmSuggestsTrade: Boolean,
        riskEval: RiskEvaluation,
        plan: TradePlan?
    ): LlmValidationResult {
        if (llmSuggestsTrade && !riskEval.approved) {
            return LlmValidationResult(
                accepted = false,
                rejectionReason = "Risk Governor VETO dokunulmazlığı: LLM işlem önerisi reddedildi"
            )
        }
        if (plan == null) return LlmValidationResult(accepted = true, rejectionReason = null)

        fun withinTolerance(proposed: Double?, actual: Double): Boolean {
            if (proposed == null) return true
            val tol = max(actual * 0.0005, 1e-8) // ±0.05%
            return abs(proposed - actual) <= tol
        }

        if (!withinTolerance(llmEntry, plan.entry) ||
            !withinTolerance(llmSl, plan.sl) ||
            !withinTolerance(llmTp1, plan.tp1)
        ) {
            return LlmValidationResult(
                accepted = false,
                rejectionReason = "Fiyat doğrulayıcı: LLM taslağı araç seviyelerinden ±%0.05 saptı; deterministik plan korundu"
            )
        }
        return LlmValidationResult(accepted = true, rejectionReason = null)
    }
}
