package com.example.model

enum class ExchangeVenue(val code: String, val labelTr: String) {
    BINANCE("BINANCE", "Binance USDⓈ-M"),
    BYBIT("BYBIT", "Bybit V5 Linear"),
    OKX("OKX", "OKX SWAP")
}

enum class Timeframe(
    val apiCode: String,
    val label: String,
    val approxSeconds: Long,
    val mtfNext: String,
    val htfNext: String,
    val cooldownBars: Int
) {
    M1("1m", "1dk", 60L, "5m", "15m", 6),
    M5("5m", "5dk", 300L, "15m", "1h", 5),
    M15("15m", "15dk", 900L, "1h", "4h", 5),
    M30("30m", "30dk", 1800L, "2h", "4h", 4),
    H1("1h", "1sa", 3600L, "4h", "1d", 4),
    H4("4h", "4sa", 14400L, "1d", "1w", 3),
    D1("1d", "1g", 86400L, "1w", "1M", 3),
    W1("1w", "1h", 604800L, "1M", "1M", 2),
    MN1("1M", "1ay", 2592000L, "1M", "1M", 2);

    companion object {
        fun fromCode(code: String): Timeframe =
            entries.firstOrNull { it.apiCode == code } ?: H1
    }
}

data class Candle(
    val time: Long, // Unix seconds strictly ascending
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val quoteVolume: Double = 0.0,
    val takerBuyBaseVolume: Double? = null,
    val hasRealTakerFlow: Boolean = false,
    val isClosed: Boolean = true
)

data class DepthWall(
    val price: Double,
    val qty: Double,
    val usdValue: Double,
    val strength: Double,
    val isBid: Boolean
)

data class OrderBookDepthSnapshot(
    val symbol: String,
    val bidAskImbalance: Double, // [-1, +1]
    val imbalanceScore: Double,  // [-100, +100]
    val spreadBps: Double,
    val bidWallPrice: Double?,
    val askWallPrice: Double?,
    val bidWalls: List<DepthWall>,
    val askWalls: List<DepthWall>,
    val sequenceId: Long = 0L,
    val sequenceHealthy: Boolean = false,
    val updatedAtMs: Long = 0L,
    val venue: ExchangeVenue = ExchangeVenue.BINANCE,
    val bestBid: Double? = null,
    val bestAsk: Double? = null,
    val midPrice: Double? = null,
    val microPrice: Double? = null,
    val queueImbalanceL1: Double? = null,
    val queueImbalanceL5: Double? = null,
    val depthBidUsd: Double = 0.0,
    val depthAskUsd: Double = 0.0,
    val depthSlopeBid: Double? = null,
    val depthSlopeAsk: Double? = null,
    val publicBookLimitationNote: String = "Public L2 defteri görünümü (RPI/gizli emirler dahil değildir)"
)

data class LiquidationStats(
    val liqLongUsd1m: Double = 0.0,
    val liqShortUsd1m: Double = 0.0,
    val liqLongUsd5m: Double = 0.0,
    val liqShortUsd5m: Double = 0.0,
    val forceOrderRateZ: Double = 0.0,
    val isLowerBound: Boolean = true
)

data class DerivativesSnapshot(
    val openInterest: Double = 0.0,
    val oiDeltaPct: Double = 0.0,
    val oiDeltaZ: Double = 0.0,
    val fundingRate: Double = 0.0,
    val fundingBps: Double = 0.0,
    val fundingZ: Double = 0.0,
    val premiumPct: Double = 0.0,
    val basisMomentum: Double = 0.0,
    val longShortRatio: Double = 1.0,
    val topTraderRatio: Double = 1.0,
    val takerBuySellRatio: Double = 1.0,
    val oiSeries: List<Double> = emptyList(),
    val fundingHistoryCount: Int = 0,
    val markPrice: Double? = null,
    val indexPrice: Double? = null,
    val fundingIntervalHours: Int = 8
)

data class VenueSnapshot(
    val venue: ExchangeVenue,
    val venueSymbol: String,
    val lastPrice: Double?,
    val markPrice: Double?,
    val indexPrice: Double?,
    val spreadBps: Double?,
    val depthBidUsd: Double?,
    val depthAskUsd: Double?,
    val fundingRate: Double?,
    val fundingBps: Double?,
    val fundingIntervalHours: Int?,
    val openInterestUsd: Double?,
    val quoteTurnover24h: Double?,
    val sequenceHealthy: Boolean,
    val dataAgeSec: Long,
    val quality: Double,
    val note: String
)

data class CrossVenueContext(
    val venues: List<VenueSnapshot>,
    val priceDispersionBps: Double?,
    val fundingDispersionBps: Double?,
    val divergenceWarning: Boolean,
    val divergenceNote: String?,
    val bestLiquidityVenue: ExchangeVenue?,
    val summaryText: String
)

data class DataQuality(
    val layer: String,
    val source: String,
    val tsMs: Long,
    val ageSec: Long,
    val staleAfterSec: Long,
    val fallbackUsed: Boolean,
    val quality: Double, // [0.0, 1.0]
    val lastSuccessTsMs: Long? = null
) {
    val isDegraded: Boolean get() = quality < 0.6 || fallbackUsed
    val statusTextTr: String
        get() = if (quality <= 0.0) {
            "VERİ YOK · $source"
        } else if (fallbackUsed) {
            "YEDEK · $source"
        } else {
            source
        }
}

data class MacroSnapshot(
    val btcDominancePct: Double?,
    val ethDominancePct: Double?,
    val usdtDominancePct: Double?,
    val othersDominancePct: Double?,
    val totalMarketCapUsd: Double?,
    val totalCapChange24hPct: Double?,
    val stablecoinSupply7dDeltaPct: Double?,
    val stablecoinSupply30dDeltaPct: Double?,
    val fearGreedIndex: Int?,
    val fearGreed7dDelta: Int?,
    val btcDvol: Double?,
    val coinbaseSpotPremiumBps: Double?,
    val macroScore0to100: Int?,
    val macroRegimeLabel: String,
    val altRotationLabel: String,
    val coveragePct: Int,
    val sourcesQuality: List<DataQuality>,
    val updatedAtMs: Long
)

data class TickerSummary(
    val symbol: String,
    val lastPrice: Double,
    val priceChangePct24h: Double,
    val quoteVolume24h: Double,
    val high24h: Double,
    val low24h: Double
)

data class MarketBundle(
    val symbol: String,
    val tf: Timeframe,
    val ltfCandles: List<Candle>,
    val mtfCandles: List<Candle>,
    val htfCandles: List<Candle>,
    val depth: OrderBookDepthSnapshot?,
    val derivatives: DerivativesSnapshot?,
    val liquidations: LiquidationStats,
    val ticker: TickerSummary?,
    val fearGreedIndex: Int?,
    val macro: MacroSnapshot? = null,
    val qualities: Map<String, DataQuality>,
    val primarySource: String,
    val venue: ExchangeVenue = ExchangeVenue.BINANCE,
    val crossVenue: CrossVenueContext? = null,
    val closedLtfBarCount: Int = ltfCandles.count { it.isClosed },
    val insufficientHistory500: Boolean = ltfCandles.count { it.isClosed } < 500
)
