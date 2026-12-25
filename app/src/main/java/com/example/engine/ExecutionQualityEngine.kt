package com.example.engine

import com.example.model.DerivativesSnapshot
import com.example.model.EntryLocationAnalysis
import com.example.model.EntryLocationState
import com.example.model.ExchangeVenue
import com.example.model.ExecutionQualityReport
import com.example.model.MicrostructureState
import com.example.model.OrderExecutionStyle
import com.example.model.SignalDirection
import com.example.model.TradeHorizon
import com.example.model.TradePlan
import kotlin.math.abs
import kotlin.math.max

/**
 * NEXUS QUANT v4.0 §33 Execution Quality & Net Edge Engine:
 * - Models all-in round-trip spread, ASSUMED_FEE (Maker/Taker), depth impact slippage, and funding.
 * - Chooses order execution style (PASSIVE_LIMIT, MARKETABLE_LIMIT, SCALE_IN_PLANNED, MARKET).
 */
object ExecutionQualityEngine {

    private const val ASSUMED_MAKER_FEE_BPS = 2.0
    private const val ASSUMED_TAKER_FEE_BPS = 5.0

    fun evaluate(
        venue: ExchangeVenue,
        direction: SignalDirection,
        horizon: TradeHorizon,
        plan: TradePlan?,
        entryLocation: EntryLocationAnalysis,
        micro: MicrostructureState,
        derivatives: DerivativesSnapshot?,
        estimatedNotionalUsd: Double = 1000.0
    ): ExecutionQualityReport {
        val refPx = plan?.entry ?: entryLocation.zoneCenter
        val spreadBps = micro.spreadBps ?: 2.5

        val style = when {
            entryLocation.locationState in listOf(EntryLocationState.FAR_FROM_LEVEL, EntryLocationState.APPROACHING) ->
                OrderExecutionStyle.PASSIVE_LIMIT
            horizon != TradeHorizon.SCALP && entryLocation.locationState == EntryLocationState.IN_ZONE ->
                OrderExecutionStyle.SCALE_IN_PLANNED
            spreadBps <= 2.0 && entryLocation.locationState == EntryLocationState.CONFIRMED &&
                (micro.depthBidUsd ?: 0.0) + (micro.depthAskUsd ?: 0.0) >= 250_000.0 ->
                OrderExecutionStyle.MARKETABLE_LIMIT
            else -> OrderExecutionStyle.MARKETABLE_LIMIT
        }

        val entryFeeBps = if (style == OrderExecutionStyle.PASSIVE_LIMIT || style == OrderExecutionStyle.SCALE_IN_PLANNED) {
            ASSUMED_MAKER_FEE_BPS
        } else {
            ASSUMED_TAKER_FEE_BPS
        }
        val exitFeeBps = ASSUMED_TAKER_FEE_BPS // Stop/TP exit conservatively assumes taker blend

        val availableSideDepth = when (direction) {
            SignalDirection.AL -> micro.depthAskUsd
            SignalDirection.SAT -> micro.depthBidUsd
            SignalDirection.YOK -> micro.depthBidUsd
        }
        val impactBps = if (availableSideDepth != null && availableSideDepth > 100.0) {
            ((estimatedNotionalUsd / availableSideDepth) * 18.0).coerceIn(0.4, 25.0)
        } else {
            4.5
        }

        val entrySpreadHalf = if (style == OrderExecutionStyle.PASSIVE_LIMIT) 0.0 else spreadBps * 0.5
        val allInEntryCost = entrySpreadHalf + entryFeeBps + (if (style == OrderExecutionStyle.PASSIVE_LIMIT) 0.3 else impactBps)
        val allInExitCost = spreadBps * 0.5 + exitFeeBps + impactBps * 0.8

        val expectedHoldHours = when (horizon) {
            TradeHorizon.SCALP -> 2.0
            TradeHorizon.INTRADAY -> 8.0
            TradeHorizon.SWING -> 48.0
        }
        val intervalHrs = (derivatives?.fundingIntervalHours ?: 8).coerceAtLeast(1).toDouble()
        val rawFundingBps = derivatives?.fundingBps ?: 0.8
        val payingFunding = (direction == SignalDirection.AL && rawFundingBps > 0) ||
            (direction == SignalDirection.SAT && rawFundingBps < 0)
        val fundingCostBps = if (payingFunding) {
            abs(rawFundingBps) * (expectedHoldHours / intervalHrs)
        } else {
            0.0
        }

        val totalCostBps = allInEntryCost + allInExitCost + fundingCostBps
        val maxSlippageBps = max(4.0, (spreadBps * 1.5 + impactBps * 1.8).coerceAtMost(25.0))

        val slippageFrac = maxSlippageBps / 10_000.0
        val expectedFillLow = if (style == OrderExecutionStyle.PASSIVE_LIMIT) {
            entryLocation.zoneLow
        } else {
            refPx * (1.0 - slippageFrac * 0.4)
        }
        val expectedFillHigh = if (style == OrderExecutionStyle.PASSIVE_LIMIT) {
            entryLocation.zoneHigh
        } else {
            refPx * (1.0 + slippageFrac * 0.6)
        }

        // Check cost ratio relative to TP1 reward
        val tp1Bps = if (plan != null && plan.entry > 0) {
            (abs(plan.tp1 - plan.entry) / plan.entry) * 10_000.0
        } else {
            80.0
        }
        val costShareOfTp1 = if (tp1Bps > 0) totalCostBps / tp1Bps else 1.0

        val infeasibleReason = when {
            spreadBps > 20.0 -> "Spread çok geniş (${"%.1f".format(spreadBps)} bps > 20 bps)"
            !micro.feedHealthy && horizon == TradeHorizon.SCALP -> "SCALP için L2 defter/sequence sağlıksız"
            costShareOfTp1 > 0.38 -> "Toplam maliyet (${"%.1f".format(totalCostBps)} bps) TP1 getirisinin %${(costShareOfTp1 * 100).toInt()} kadarını tüketiyor"
            else -> null
        }

        val qualityScore = (
            100.0 -
                spreadBps * 3.0 -
                impactBps * 2.5 -
                (if (!micro.feedHealthy) 22.0 else 0.0) -
                (costShareOfTp1 * 45.0)
            ).toInt().coerceIn(5, 98)

        return ExecutionQualityReport(
            venue = venue,
            orderStyle = style,
            expectedFillLow = expectedFillLow,
            expectedFillHigh = expectedFillHigh,
            allInEntryCostBps = allInEntryCost,
            allInExitCostBps = allInExitCost,
            fundingCostBps = fundingCostBps,
            totalCostBps = totalCostBps,
            maxSlippageBps = maxSlippageBps,
            feeAssumptionLabel = "ASSUMED_FEE (Maker ${ASSUMED_MAKER_FEE_BPS.toInt()} bps / Taker ${ASSUMED_TAKER_FEE_BPS.toInt()} bps)",
            executionQualityScore = qualityScore,
            feasible = infeasibleReason == null,
            reasonIfInfeasible = infeasibleReason
        )
    }
}
