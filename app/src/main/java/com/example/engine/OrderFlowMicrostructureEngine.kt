package com.example.engine

import com.example.model.Candle
import com.example.model.ExchangeVenue
import com.example.model.MicrostructureState
import com.example.model.OrderBookDepthSnapshot
import kotlin.math.abs

/**
 * NEXUS QUANT v4.0 §32 Order Flow & Microstructure Engine:
 * - Uses venue-specific public L2 orderbook (never merges venues).
 * - Requires healthy sequence state; marks missing/broken metrics as null (never 0/neutral fake).
 * - Never claims spoofing/iceberg from a single snapshot.
 */
object OrderFlowMicrostructureEngine {

    fun evaluate(
        venue: ExchangeVenue,
        depth: OrderBookDepthSnapshot?,
        candles: List<Candle>
    ): MicrostructureState {
        val lastBar = candles.lastOrNull()
        val takerDeltaRatio = if (lastBar != null && lastBar.hasRealTakerFlow && lastBar.volume > 0.0) {
            val buy = lastBar.takerBuyBaseVolume ?: 0.0
            ((buy - (lastBar.volume - buy)) / lastBar.volume).coerceIn(-1.0, 1.0)
        } else null

        if (depth == null || !depth.sequenceHealthy) {
            return MicrostructureState(
                venue = venue,
                spreadBps = null,
                queueImbalanceL1 = null,
                queueImbalanceL5 = null,
                weightedImbalance = null,
                microPrice = null,
                ofiProxy = takerDeltaRatio,
                depthBidUsd = null,
                depthAskUsd = null,
                feedHealthy = false,
                sequenceHealthy = false,
                quality = null,
                summary = "${venue.code} L2 veri/sequence sağlıksız (mikroyapı ölçümü devre dışı)",
                limitationNote = "Tek anlık L2 snapshot üzerinden spoofing/iceberg iddiası üretilmez; public L2 görünümüdür."
            )
        }

        val spread = depth.spreadBps
        val q1 = depth.queueImbalanceL1
        val q5 = depth.queueImbalanceL5
        val wImb = depth.bidAskImbalance
        val ofi = when {
            takerDeltaRatio != null && q5 != null -> (takerDeltaRatio * 0.6 + q5 * 0.4).coerceIn(-1.0, 1.0)
            takerDeltaRatio != null -> takerDeltaRatio
            else -> q5 ?: wImb
        }

        val qualityScore = when {
            spread <= 3.0 && (depth.depthBidUsd + depth.depthAskUsd) >= 100_000.0 -> 0.95
            spread <= 8.0 -> 0.78
            else -> 0.55
        }

        val microBias = when {
            depth.microPrice != null && depth.midPrice != null && depth.midPrice > 0 -> {
                val diffBps = ((depth.microPrice - depth.midPrice) / depth.midPrice) * 10_000.0
                if (abs(diffBps) < 0.05) "Dengeli" else if (diffBps > 0) "Bid Basıncı (+${"%.2f".format(diffBps)} bps)" else "Ask Basıncı (${"%.2f".format(diffBps)} bps)"
            }
            else -> "Dengeli"
        }

        val summary = "${depth.venue.code} Spread=${"%.2f".format(spread)} bps · " +
            "L1=${q1?.let { "%+.2f".format(it) } ?: "N/A"} · L5=${q5?.let { "%+.2f".format(it) } ?: "N/A"} · " +
            "$microBias · TakerOFI=${ofi?.let { "%+.2f".format(it) } ?: "N/A"}"

        return MicrostructureState(
            venue = depth.venue,
            spreadBps = spread,
            queueImbalanceL1 = q1,
            queueImbalanceL5 = q5,
            weightedImbalance = wImb,
            microPrice = depth.microPrice,
            ofiProxy = ofi,
            depthBidUsd = depth.depthBidUsd.takeIf { it > 0.0 },
            depthAskUsd = depth.depthAskUsd.takeIf { it > 0.0 },
            feedHealthy = true,
            sequenceHealthy = true,
            quality = qualityScore,
            summary = summary,
            limitationNote = depth.publicBookLimitationNote + " · Tek anlık defterden spoofing çıkarımı yapılmaz."
        )
    }
}
