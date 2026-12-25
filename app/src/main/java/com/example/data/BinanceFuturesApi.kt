package com.example.data

import com.example.model.Candle
import com.example.model.DataQuality
import com.example.model.DepthWall
import com.example.model.DerivativesSnapshot
import com.example.model.ExchangeVenue
import com.example.model.LiquidationStats
import com.example.model.MacroSnapshot
import com.example.model.MarketBundle
import com.example.model.OrderBookDepthSnapshot
import com.example.model.TickerSummary
import com.example.model.Timeframe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.sqrt

data class KlinesFetchResult(
    val candles: List<Candle>,
    val quality: DataQuality,
    val venue: ExchangeVenue,
    val isSpotFallback: Boolean = false
)

class BinanceFuturesApi(
    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
) {
    private val binanceMirrors = listOf(
        "fapi.binance.com",
        "fapi1.binance.com",
        "fapi2.binance.com",
        "fapi3.binance.com"
    )

    @Volatile
    private var cachedMacro: MacroSnapshot? = null

    fun clearHostCooldowns() {
        MultiVenueApi.clearCooldowns()
    }

    private fun fetchString(url: String): String =
        MultiVenueApi.fetchValidatedBody(okHttpClient, url)

    suspend fun fetchKlines(
        symbol: String,
        tf: Timeframe,
        limit: Int = 520,
        endTimeMs: Long? = null,
        preferredVenue: ExchangeVenue = ExchangeVenue.BINANCE,
        forceExactVenue: Boolean = false
    ): Pair<List<Candle>, DataQuality> {
        val res = fetchKlinesWithVenue(symbol, tf, limit, endTimeMs, preferredVenue, forceExactVenue)
        return res.candles to res.quality
    }

    suspend fun fetchKlinesWithVenue(
        symbol: String,
        tf: Timeframe,
        limit: Int = 520,
        endTimeMs: Long? = null,
        preferredVenue: ExchangeVenue = ExchangeVenue.BINANCE,
        forceExactVenue: Boolean = false
    ): KlinesFetchResult = withContext(Dispatchers.IO) {
        val nowMs = System.currentTimeMillis()
        val errors = mutableListOf<String>()

        val orderedVenues = if (forceExactVenue) {
            listOf(preferredVenue)
        } else {
            when (preferredVenue) {
                ExchangeVenue.BINANCE -> listOf(ExchangeVenue.BINANCE, ExchangeVenue.OKX, ExchangeVenue.BYBIT)
                ExchangeVenue.OKX -> listOf(ExchangeVenue.OKX, ExchangeVenue.BINANCE, ExchangeVenue.BYBIT)
                ExchangeVenue.BYBIT -> listOf(ExchangeVenue.BYBIT, ExchangeVenue.OKX, ExchangeVenue.BINANCE)
            }
        }

        for (venue in orderedVenues) {
            val attempt = when (venue) {
                ExchangeVenue.BINANCE -> tryFetchBinanceKlines(symbol, tf, limit, endTimeMs, nowMs, isFallback = venue != preferredVenue)
                ExchangeVenue.OKX -> tryFetchOkxKlines(symbol, tf, limit, endTimeMs, nowMs, isFallback = venue != preferredVenue)
                ExchangeVenue.BYBIT -> tryFetchBybitKlines(symbol, tf, limit, endTimeMs, nowMs, isFallback = venue != preferredVenue)
            }
            attempt.onSuccess { return@withContext it }
            attempt.onFailure { err ->
                errors.add("${venue.code}: ${err.message ?: "hata"}")
            }
        }

        if (!forceExactVenue) {
            // Secondary perpetual fallback: Gate.io USDT Futures
            tryFetchGateKlines(symbol, tf, limit, endTimeMs, nowMs)
                .onSuccess { return@withContext it }
                .onFailure { err -> errors.add("GATE: ${err.message ?: "hata"}") }

            // Global non-geo-blocked official Binance public market data mirror (Spot OHLCV)
            tryFetchBinanceVisionSpotKlines(symbol, tf, limit, endTimeMs, nowMs)
                .onSuccess { return@withContext it }
                .onFailure { err -> errors.add("VISION: ${err.message ?: "hata"}") }
        }

        val summary = if (errors.isEmpty()) "Hiçbir kaynaktan yanıt alınamadı" else errors.joinToString(" | ")
        throw IllegalStateException("Mum verisi alınamadı ($symbol ${tf.apiCode}) — $summary")
    }

    private fun tryFetchBinanceKlines(
        symbol: String,
        tf: Timeframe,
        limit: Int,
        endTimeMs: Long?,
        nowMs: Long,
        isFallback: Boolean
    ): Result<KlinesFetchResult> {
        val endParam = if (endTimeMs != null) "&endTime=$endTimeMs" else ""
        var lastErr: Throwable? = null
        for ((idx, host) in binanceMirrors.withIndex()) {
            if (MultiVenueApi.isHostCoolingDown(host)) {
                lastErr = IllegalStateException("geçici bekleme ($host)")
                continue
            }
            try {
                val url = "https://$host/fapi/v1/klines?symbol=$symbol&interval=${tf.apiCode}&limit=${limit.coerceIn(1, 1000)}$endParam"
                val arr = JSONArray(fetchString(url))
                val parsed = parseBinanceKlineArray(arr, nowMs)
                val normalized = normalizeCandles(parsed, tf)
                if (normalized.isEmpty()) {
                    throw IllegalStateException("Boş mum dizisi ($host)")
                }
                val src = if (idx == 0) "Binance Futures" else "Binance Alt-$idx"
                return Result.success(
                    KlinesFetchResult(
                        candles = normalized,
                        quality = DataQuality(
                            layer = "OHLCV_${tf.apiCode}",
                            source = if (isFallback) "$src (Yedek)" else src,
                            tsMs = nowMs,
                            ageSec = 0L,
                            staleAfterSec = tf.approxSeconds * 2,
                            fallbackUsed = isFallback,
                            quality = if (normalized.size >= 30) (if (isFallback) 0.90 else 1.0) else 0.5,
                            lastSuccessTsMs = nowMs
                        ),
                        venue = ExchangeVenue.BINANCE
                    )
                )
            } catch (t: Throwable) {
                lastErr = t
            }
        }
        return Result.failure(lastErr ?: IllegalStateException("Binance erişilemedi"))
    }

    suspend fun fetchRecentCandlesForBundle(
        symbol: String,
        tf: Timeframe,
        venue: ExchangeVenue,
        primarySource: String,
        limit: Int = 5
    ): KlinesFetchResult? = withContext(Dispatchers.IO) {
        val nowMs = System.currentTimeMillis()
        when {
            primarySource.contains("Vision Spot", ignoreCase = true) ->
                tryFetchBinanceVisionSpotKlines(symbol, tf, limit, null, nowMs).getOrNull()
            primarySource.contains("Gate.io", ignoreCase = true) ->
                tryFetchGateKlines(symbol, tf, limit, null, nowMs).getOrNull()
            else ->
                runCatching {
                    fetchKlinesWithVenue(symbol, tf, limit = limit, preferredVenue = venue, forceExactVenue = true)
                }.getOrNull()
        }
    }

    private fun tryFetchBinanceVisionSpotKlines(
        symbol: String,
        tf: Timeframe,
        limit: Int,
        endTimeMs: Long?,
        nowMs: Long
    ): Result<KlinesFetchResult> = runCatching {
        val host = "data-api.binance.vision"
        val endParam = if (endTimeMs != null) "&endTime=$endTimeMs" else ""
        val url = "https://$host/api/v3/klines?symbol=$symbol&interval=${tf.apiCode}&limit=${limit.coerceIn(1, 1000)}$endParam"
        val arr = JSONArray(fetchString(url))
        val parsed = parseBinanceKlineArray(arr, nowMs)
        val normalized = normalizeCandles(parsed, tf)
        if (normalized.isEmpty()) throw IllegalStateException("Boş mum dizisi ($host)")
        KlinesFetchResult(
            candles = normalized,
            quality = DataQuality(
                layer = "OHLCV_${tf.apiCode}",
                source = "Binance Vision Spot (Yedek)",
                tsMs = nowMs,
                ageSec = 0L,
                staleAfterSec = tf.approxSeconds * 2,
                fallbackUsed = true,
                quality = if (normalized.size >= 30) 0.72 else 0.45,
                lastSuccessTsMs = nowMs
            ),
            venue = ExchangeVenue.BINANCE,
            isSpotFallback = true
        )
    }

    private fun parseBinanceKlineArray(arr: JSONArray, nowMs: Long): List<Candle> {
        val parsed = ArrayList<Candle>(arr.length())
        for (i in 0 until arr.length()) {
            val row = arr.optJSONArray(i) ?: continue
            if (row.length() < 7) continue
            val openTimeMs = row.optLong(0, 0L)
            val open = row.optString(1).toDoubleOrNull() ?: continue
            val high = row.optString(2).toDoubleOrNull() ?: continue
            val low = row.optString(3).toDoubleOrNull() ?: continue
            val close = row.optString(4).toDoubleOrNull() ?: continue
            val volume = row.optString(5).toDoubleOrNull() ?: 0.0
            val closeTimeMs = row.optLong(6, 0L)
            val quoteVol = row.optString(7, "0").toDoubleOrNull() ?: 0.0
            val takerBuy = row.optString(9, "").toDoubleOrNull()
            parsed.add(
                Candle(
                    time = openTimeMs / 1000L,
                    open = open,
                    high = high,
                    low = low,
                    close = close,
                    volume = volume,
                    quoteVolume = quoteVol,
                    takerBuyBaseVolume = takerBuy,
                    hasRealTakerFlow = takerBuy != null && takerBuy.isFinite(),
                    isClosed = closeTimeMs <= nowMs
                )
            )
        }
        return parsed
    }

    private fun tryFetchBybitKlines(
        symbol: String,
        tf: Timeframe,
        limit: Int,
        endTimeMs: Long?,
        nowMs: Long,
        isFallback: Boolean
    ): Result<KlinesFetchResult> = runCatching {
        if (MultiVenueApi.isHostCoolingDown("api.bybit.com")) {
            throw IllegalStateException("geçici bekleme")
        }
        val bybitInterval = when (tf) {
            Timeframe.M1 -> "1"
            Timeframe.M5 -> "5"
            Timeframe.M15 -> "15"
            Timeframe.M30 -> "30"
            Timeframe.H1 -> "60"
            Timeframe.H4 -> "240"
            Timeframe.D1 -> "D"
            Timeframe.W1 -> "W"
            Timeframe.MN1 -> "M"
        }
        val endBybit = if (endTimeMs != null) "&end=$endTimeMs" else ""
        val url = "https://api.bybit.com/v5/market/kline?category=linear&symbol=$symbol&interval=$bybitInterval&limit=${limit.coerceIn(1, 1000)}$endBybit"
        val root = JSONObject(fetchString(url))
        if (root.optInt("retCode", -1) != 0) {
            throw IllegalStateException("retCode=${root.optInt("retCode")} ${root.optString("retMsg")}")
        }
        val list = root.optJSONObject("result")?.optJSONArray("list")
            ?: throw IllegalStateException("result.list yok")
        val parsed = ArrayList<Candle>(list.length())
        for (i in 0 until list.length()) {
            val row = list.optJSONArray(i) ?: continue
            if (row.length() < 6) continue
            val startMs = row.optString(0).toLongOrNull() ?: continue
            val open = row.optString(1).toDoubleOrNull() ?: continue
            val high = row.optString(2).toDoubleOrNull() ?: continue
            val low = row.optString(3).toDoubleOrNull() ?: continue
            val close = row.optString(4).toDoubleOrNull() ?: continue
            val volume = row.optString(5).toDoubleOrNull() ?: 0.0
            parsed.add(
                Candle(
                    time = startMs / 1000L,
                    open = open,
                    high = high,
                    low = low,
                    close = close,
                    volume = volume,
                    quoteVolume = row.optString(6, "0").toDoubleOrNull() ?: (volume * close),
                    takerBuyBaseVolume = null,
                    hasRealTakerFlow = false,
                    isClosed = isCalendarClosed(startMs, tf, nowMs)
                )
            )
        }
        val normalized = normalizeCandles(parsed, tf)
        if (normalized.isEmpty()) throw IllegalStateException("Boş mum dizisi")
        KlinesFetchResult(
            candles = normalized,
            quality = DataQuality(
                layer = "OHLCV_${tf.apiCode}",
                source = if (isFallback) "Bybit V5 Linear (Yedek)" else "Bybit V5 Linear",
                tsMs = nowMs,
                ageSec = 0L,
                staleAfterSec = tf.approxSeconds * 2,
                fallbackUsed = isFallback,
                quality = if (isFallback) 0.85 else 0.96,
                lastSuccessTsMs = nowMs
            ),
            venue = ExchangeVenue.BYBIT
        )
    }

    private fun tryFetchOkxKlines(
        symbol: String,
        tf: Timeframe,
        limit: Int,
        endTimeMs: Long?,
        nowMs: Long,
        isFallback: Boolean
    ): Result<KlinesFetchResult> = runCatching {
        if (MultiVenueApi.isHostCoolingDown("www.okx.com")) {
            throw IllegalStateException("geçici bekleme")
        }
        val instId = MultiVenueApi.toOkxSwapInstId(symbol)
        val okxBar = when (tf) {
            Timeframe.M1 -> "1m"
            Timeframe.M5 -> "5m"
            Timeframe.M15 -> "15m"
            Timeframe.M30 -> "30m"
            Timeframe.H1 -> "1H"
            Timeframe.H4 -> "4H"
            Timeframe.D1 -> "1D"
            Timeframe.W1 -> "1W"
            Timeframe.MN1 -> "1M"
        }

        val collected = LinkedHashMap<Long, Candle>()
        fun parseBatch(arr: JSONArray): Long? {
            var oldestMs: Long? = null
            for (i in 0 until arr.length()) {
                val row = arr.optJSONArray(i) ?: continue
                if (row.length() < 6) continue
                val startMs = row.optString(0).toLongOrNull() ?: continue
                val open = row.optString(1).toDoubleOrNull() ?: continue
                val high = row.optString(2).toDoubleOrNull() ?: continue
                val low = row.optString(3).toDoubleOrNull() ?: continue
                val close = row.optString(4).toDoubleOrNull() ?: continue
                // row[6] = volCcy (base currency), row[7] = volCcyQuote (USDT)
                val volBase = row.optString(6, "").toDoubleOrNull()
                    ?: row.optString(5, "0").toDoubleOrNull()
                    ?: 0.0
                val quoteVol = row.optString(7, "").toDoubleOrNull() ?: (volBase * close)
                val confirmed = if (row.length() >= 9) row.optString(8) == "1" else isCalendarClosed(startMs, tf, nowMs)
                collected[startMs / 1000L] = Candle(
                    time = startMs / 1000L,
                    open = open,
                    high = high,
                    low = low,
                    close = close,
                    volume = volBase,
                    quoteVolume = quoteVol,
                    takerBuyBaseVolume = null,
                    hasRealTakerFlow = false,
                    isClosed = confirmed
                )
                if (oldestMs == null || startMs < oldestMs) oldestMs = startMs
            }
            return oldestMs
        }

        val firstLimit = limit.coerceIn(1, 300)
        val afterParam = if (endTimeMs != null) "&after=${endTimeMs + 1}" else ""
        val firstRoot = JSONObject(fetchString("https://www.okx.com/api/v5/market/candles?instId=$instId&bar=$okxBar&limit=$firstLimit$afterParam"))
        if (firstRoot.optString("code") != "0") {
            throw IllegalStateException("code=${firstRoot.optString("code")} ${firstRoot.optString("msg")}")
        }
        var cursorMs = parseBatch(firstRoot.optJSONArray("data") ?: JSONArray())

        // Paginate cleanly with history-candles (max 100 per call) to reach 500+ closed bars for v4.0
        var pages = 0
        while (collected.size < limit && cursorMs != null && pages < 4) {
            pages++
            val batchLim = (limit - collected.size).coerceIn(1, 100)
            val histResp = runCatching {
                JSONObject(fetchString("https://www.okx.com/api/v5/market/history-candles?instId=$instId&bar=$okxBar&after=$cursorMs&limit=$batchLim"))
            }.getOrNull() ?: break
            if (histResp.optString("code") != "0") break
            val dataArr = histResp.optJSONArray("data") ?: break
            if (dataArr.length() == 0) break
            val nextCursor = parseBatch(dataArr)
            if (nextCursor == null || nextCursor >= cursorMs) break
            cursorMs = nextCursor
        }

        val normalized = normalizeCandles(collected.values.toList(), tf)
        if (normalized.isEmpty()) throw IllegalStateException("Boş mum dizisi")
        KlinesFetchResult(
            candles = normalized,
            quality = DataQuality(
                layer = "OHLCV_${tf.apiCode}",
                source = if (isFallback) "OKX SWAP (Yedek)" else "OKX SWAP",
                tsMs = nowMs,
                ageSec = 0L,
                staleAfterSec = tf.approxSeconds * 2,
                fallbackUsed = isFallback,
                quality = if (isFallback) 0.88 else 0.96,
                lastSuccessTsMs = nowMs
            ),
            venue = ExchangeVenue.OKX
        )
    }

    private fun tryFetchGateKlines(
        symbol: String,
        tf: Timeframe,
        limit: Int,
        endTimeMs: Long?,
        nowMs: Long
    ): Result<KlinesFetchResult> = runCatching {
        if (MultiVenueApi.isHostCoolingDown("api.gateio.ws")) {
            throw IllegalStateException("geçici bekleme")
        }
        val contract = MultiVenueApi.toGateContract(symbol)
        val interval = when (tf) {
            Timeframe.M1 -> "1m"
            Timeframe.M5 -> "5m"
            Timeframe.M15 -> "15m"
            Timeframe.M30 -> "30m"
            Timeframe.H1 -> "1h"
            Timeframe.H4 -> "4h"
            Timeframe.D1 -> "1d"
            Timeframe.W1 -> "7d"
            Timeframe.MN1 -> "30d"
        }
        val url = if (endTimeMs != null) {
            val toSec = endTimeMs / 1000L
            val fromSec = toSec - (limit.coerceIn(1, 1000) * tf.approxSeconds)
            "https://api.gateio.ws/api/v4/futures/usdt/candlesticks?contract=$contract&interval=$interval&from=$fromSec&to=$toSec"
        } else {
            "https://api.gateio.ws/api/v4/futures/usdt/candlesticks?contract=$contract&interval=$interval&limit=${limit.coerceIn(1, 1000)}"
        }
        val arr = JSONArray(fetchString(url))
        val parsed = ArrayList<Candle>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val tSec = o.optLong("t", 0L)
            if (tSec <= 0L) continue
            val open = o.optString("o").toDoubleOrNull() ?: continue
            val high = o.optString("h").toDoubleOrNull() ?: continue
            val low = o.optString("l").toDoubleOrNull() ?: continue
            val close = o.optString("c").toDoubleOrNull() ?: continue
            val sumQuote = o.optString("sum", "0").toDoubleOrNull() ?: 0.0
            val v = o.optDouble("v", 0.0)
            parsed.add(
                Candle(
                    time = tSec,
                    open = open,
                    high = high,
                    low = low,
                    close = close,
                    volume = if (sumQuote > 0 && close > 0) sumQuote / close else v,
                    quoteVolume = if (sumQuote > 0) sumQuote else v * close,
                    takerBuyBaseVolume = null,
                    hasRealTakerFlow = false,
                    isClosed = isCalendarClosed(tSec * 1000L, tf, nowMs)
                )
            )
        }
        val normalized = normalizeCandles(parsed, tf)
        if (normalized.isEmpty()) throw IllegalStateException("Boş mum dizisi")
        KlinesFetchResult(
            candles = normalized,
            quality = DataQuality(
                layer = "OHLCV_${tf.apiCode}",
                source = "Gate.io Futures (Yedek)",
                tsMs = nowMs,
                ageSec = 0L,
                staleAfterSec = tf.approxSeconds * 2,
                fallbackUsed = true,
                quality = 0.78,
                lastSuccessTsMs = nowMs
            ),
            venue = ExchangeVenue.BINANCE // Gate used strictly as last-resort perpetual candle fallback
        )
    }

    suspend fun fetchOrderBookSnapshot(
        symbol: String,
        preferredVenue: ExchangeVenue = ExchangeVenue.BINANCE,
        forceExactVenue: Boolean = false
    ): Pair<OrderBookDepthSnapshot?, DataQuality> = withContext(Dispatchers.IO) {
        val nowMs = System.currentTimeMillis()
        val ordered = if (forceExactVenue) {
            listOf(preferredVenue)
        } else {
            when (preferredVenue) {
                ExchangeVenue.BINANCE -> listOf(ExchangeVenue.BINANCE, ExchangeVenue.OKX, ExchangeVenue.BYBIT)
                ExchangeVenue.OKX -> listOf(ExchangeVenue.OKX, ExchangeVenue.BINANCE, ExchangeVenue.BYBIT)
                ExchangeVenue.BYBIT -> listOf(ExchangeVenue.BYBIT, ExchangeVenue.OKX, ExchangeVenue.BINANCE)
            }
        }

        for (venue in ordered) {
            val isFallback = venue != preferredVenue
            val res = when (venue) {
                ExchangeVenue.BINANCE -> tryFetchBinanceDepth(symbol, nowMs, isFallback)
                ExchangeVenue.OKX -> tryFetchOkxDepth(symbol, nowMs, isFallback)
                ExchangeVenue.BYBIT -> tryFetchBybitDepth(symbol, nowMs, isFallback)
            }
            if (res != null) return@withContext res
        }

        if (!forceExactVenue) {
            // Binance Vision Spot depth last resort
            runCatching {
                val json = JSONObject(fetchString("https://data-api.binance.vision/api/v3/depth?symbol=$symbol&limit=50"))
                val snap = parseOrderBook(
                    symbol = symbol,
                    bidsArr = json.optJSONArray("bids") ?: JSONArray(),
                    asksArr = json.optJSONArray("asks") ?: JSONArray(),
                    seqId = json.optLong("lastUpdateId", 0L),
                    sequenceHealthy = true,
                    nowMs = nowMs,
                    venue = ExchangeVenue.BINANCE,
                    limitationNote = "Binance Vision Spot L2 yedeği (vadeli emir defteri değildir)"
                )
                if (snap != null) {
                    return@withContext snap to DataQuality("ORDERBOOK_L2", "Binance Vision Spot (Yedek)", nowMs, 0L, 15L, true, 0.65, nowMs)
                }
            }
        }

        return@withContext null to DataQuality(
            layer = "ORDERBOOK_L2",
            source = "${preferredVenue.code} Depth",
            tsMs = nowMs,
            ageSec = 999L,
            staleAfterSec = 15L,
            fallbackUsed = false,
            quality = 0.0
        )
    }

    private fun tryFetchBinanceDepth(symbol: String, nowMs: Long, isFallback: Boolean): Pair<OrderBookDepthSnapshot?, DataQuality>? {
        for ((idx, host) in binanceMirrors.withIndex()) {
            if (MultiVenueApi.isHostCoolingDown(host)) continue
            runCatching {
                val json = JSONObject(fetchString("https://$host/fapi/v1/depth?symbol=$symbol&limit=50"))
                val lastUpdateId = json.optLong("lastUpdateId", 0L)
                val snap = parseOrderBook(
                    symbol = symbol,
                    bidsArr = json.optJSONArray("bids") ?: JSONArray(),
                    asksArr = json.optJSONArray("asks") ?: JSONArray(),
                    seqId = lastUpdateId,
                    sequenceHealthy = true,
                    nowMs = nowMs,
                    venue = ExchangeVenue.BINANCE
                )
                if (snap != null) {
                    val src = if (idx == 0) "Binance Depth" else "Binance Alt-$idx"
                    return snap to DataQuality(
                        layer = "ORDERBOOK_L2",
                        source = if (isFallback) "$src (Yedek)" else src,
                        tsMs = nowMs,
                        ageSec = 0L,
                        staleAfterSec = 15L,
                        fallbackUsed = isFallback,
                        quality = if (isFallback) 0.90 else 1.0,
                        lastSuccessTsMs = nowMs
                    )
                }
            }
        }
        return null
    }

    private fun tryFetchOkxDepth(symbol: String, nowMs: Long, isFallback: Boolean): Pair<OrderBookDepthSnapshot?, DataQuality>? {
        if (MultiVenueApi.isHostCoolingDown("www.okx.com")) return null
        val instId = MultiVenueApi.toOkxSwapInstId(symbol)
        val ctVal = MultiVenueApi.fetchOkxCtVal(okHttpClient, instId) ?: return null
        return runCatching {
            val root = JSONObject(fetchString("https://www.okx.com/api/v5/market/books?instId=$instId&sz=20"))
            if (root.optString("code") != "0") return@runCatching null
            val bo = root.optJSONArray("data")?.optJSONObject(0) ?: return@runCatching null
            val bids = bo.optJSONArray("bids") ?: JSONArray()
            val asks = bo.optJSONArray("asks") ?: JSONArray()
            val seqId = bo.optString("seqId", "0").toLongOrNull() ?: 0L
            val snap = parseOrderBook(
                symbol = symbol,
                bidsArr = bids,
                asksArr = asks,
                seqId = seqId,
                sequenceHealthy = seqId > 0L || bids.length() > 0,
                nowMs = nowMs,
                venue = ExchangeVenue.OKX,
                qtyMultiplier = ctVal,
                limitationNote = "OKX SWAP L2 defteri (ctVal=$ctVal normalize edildi; gizli emirler dahil değildir)"
            ) ?: return@runCatching null
            snap to DataQuality(
                layer = "ORDERBOOK_L2",
                source = if (isFallback) "OKX Depth (Yedek)" else "OKX Depth",
                tsMs = nowMs,
                ageSec = 0L,
                staleAfterSec = 15L,
                fallbackUsed = isFallback,
                quality = if (isFallback) 0.88 else 0.95,
                lastSuccessTsMs = nowMs
            )
        }.getOrNull()
    }

    private fun tryFetchBybitDepth(symbol: String, nowMs: Long, isFallback: Boolean): Pair<OrderBookDepthSnapshot?, DataQuality>? {
        if (MultiVenueApi.isHostCoolingDown("api.bybit.com")) return null
        return runCatching {
            val root = JSONObject(fetchString("https://api.bybit.com/v5/market/orderbook?category=linear&symbol=$symbol&limit=25"))
            if (root.optInt("retCode", -1) != 0) return@runCatching null
            val res = root.optJSONObject("result") ?: return@runCatching null
            val bids = res.optJSONArray("b") ?: JSONArray()
            val asks = res.optJSONArray("a") ?: JSONArray()
            val seqId = res.optLong("u", 0L)
            val snap = parseOrderBook(
                symbol = symbol,
                bidsArr = bids,
                asksArr = asks,
                seqId = seqId,
                sequenceHealthy = seqId > 0L,
                nowMs = nowMs,
                venue = ExchangeVenue.BYBIT,
                limitationNote = "Bybit V5 Linear L2 defteri (RPI/gizli emirler dahil değildir)"
            ) ?: return@runCatching null
            snap to DataQuality(
                layer = "ORDERBOOK_L2",
                source = if (isFallback) "Bybit Depth (Yedek)" else "Bybit Depth",
                tsMs = nowMs,
                ageSec = 0L,
                staleAfterSec = 15L,
                fallbackUsed = isFallback,
                quality = if (isFallback) 0.88 else 0.95,
                lastSuccessTsMs = nowMs
            )
        }.getOrNull()
    }

    suspend fun fetchDerivatives(
        symbol: String,
        tf: Timeframe,
        preferredVenue: ExchangeVenue = ExchangeVenue.BINANCE,
        forceExactVenue: Boolean = false
    ): Pair<DerivativesSnapshot?, DataQuality> = withContext(Dispatchers.IO) {
        val nowMs = System.currentTimeMillis()
        val ordered = if (forceExactVenue) {
            listOf(preferredVenue)
        } else {
            when (preferredVenue) {
                ExchangeVenue.BINANCE -> listOf(ExchangeVenue.BINANCE, ExchangeVenue.OKX, ExchangeVenue.BYBIT)
                ExchangeVenue.OKX -> listOf(ExchangeVenue.OKX, ExchangeVenue.BINANCE, ExchangeVenue.BYBIT)
                ExchangeVenue.BYBIT -> listOf(ExchangeVenue.BYBIT, ExchangeVenue.OKX, ExchangeVenue.BINANCE)
            }
        }

        for (venue in ordered) {
            val isFallback = venue != preferredVenue
            val res = when (venue) {
                ExchangeVenue.BINANCE -> tryFetchBinanceDerivatives(symbol, tf, nowMs, isFallback)
                ExchangeVenue.OKX -> tryFetchOkxDerivatives(symbol, nowMs, isFallback)
                ExchangeVenue.BYBIT -> tryFetchBybitDerivatives(symbol, nowMs, isFallback)
            }
            if (res != null) return@withContext res
        }

        return@withContext null to DataQuality(
            layer = "DERIVATIVES",
            source = "${preferredVenue.code} Türev",
            tsMs = nowMs,
            ageSec = 999L,
            staleAfterSec = 180L,
            fallbackUsed = false,
            quality = 0.0
        )
    }

    private fun tryFetchBinanceDerivatives(
        symbol: String,
        tf: Timeframe,
        nowMs: Long,
        isFallback: Boolean
    ): Pair<DerivativesSnapshot?, DataQuality>? {
        val dataPeriod = when (tf) {
            Timeframe.M1, Timeframe.M5 -> "5m"
            Timeframe.M15 -> "15m"
            Timeframe.M30 -> "30m"
            Timeframe.H1 -> "1h"
            Timeframe.H4 -> "4h"
            Timeframe.D1, Timeframe.W1, Timeframe.MN1 -> "1d"
        }

        for ((idx, host) in binanceMirrors.withIndex()) {
            if (MultiVenueApi.isHostCoolingDown(host)) continue
            try {
                val premJson = JSONObject(fetchString("https://$host/fapi/v1/premiumIndex?symbol=$symbol"))
                val markPrice = premJson.optString("markPrice", "0").toDoubleOrNull() ?: 0.0
                val indexPrice = premJson.optString("indexPrice", "0").toDoubleOrNull() ?: 0.0
                val lastFunding = premJson.optString("lastFundingRate", "0").toDoubleOrNull() ?: 0.0
                val premiumPct = if (indexPrice > 0) ((markPrice - indexPrice) / indexPrice) * 100.0 else 0.0

                val fundingVals = runCatching {
                    val fundingArr = JSONArray(fetchString("https://$host/fapi/v1/fundingRate?symbol=$symbol&limit=30"))
                    buildList {
                        for (i in 0 until fundingArr.length()) {
                            fundingArr.optJSONObject(i)?.optString("fundingRate")?.toDoubleOrNull()?.let { add(it) }
                        }
                    }
                }.getOrDefault(emptyList())
                val fundingZ = computeZScore(fundingVals, lastFunding)

                val oiSeries = runCatching {
                    val oiArr = JSONArray(fetchString("https://$host/futures/data/openInterestHist?symbol=$symbol&period=$dataPeriod&limit=48"))
                    buildList {
                        for (i in 0 until oiArr.length()) {
                            val v = oiArr.optJSONObject(i)?.optString("sumOpenInterestValue", "0")?.toDoubleOrNull() ?: 0.0
                            if (v > 0) add(v)
                        }
                    }
                }.getOrDefault(emptyList())

                val liveOiUsd = if (oiSeries.isEmpty()) {
                    runCatching {
                        val oiJson = JSONObject(fetchString("https://$host/fapi/v1/openInterest?symbol=$symbol"))
                        val qty = oiJson.optString("openInterest", "0").toDoubleOrNull() ?: 0.0
                        if (qty > 0 && markPrice > 0) qty * markPrice else 0.0
                    }.getOrDefault(0.0)
                } else oiSeries.last()

                val prevOi = oiSeries.getOrNull((oiSeries.size - 4).coerceAtLeast(0)) ?: liveOiUsd
                val oiDeltaPct = if (prevOi > 0 && oiSeries.size >= 2) ((liveOiUsd - prevOi) / prevOi) * 100.0 else 0.0
                val oiDeltas = oiSeries.zipWithNext { a, b -> if (a > 0) (b - a) / a else 0.0 }
                val oiDeltaZ = if (oiDeltas.size >= 4) computeZScore(oiDeltas, oiDeltas.last()) else 0.0

                val lsRatio = runCatching {
                    val arr = JSONArray(fetchString("https://$host/futures/data/globalLongShortAccountRatio?symbol=$symbol&period=$dataPeriod&limit=10"))
                    if (arr.length() > 0) arr.getJSONObject(arr.length() - 1).optString("longShortRatio", "1").toDoubleOrNull() ?: 1.0 else 1.0
                }.getOrDefault(1.0)

                val topRatio = runCatching {
                    val arr = JSONArray(fetchString("https://$host/futures/data/topLongShortPositionRatio?symbol=$symbol&period=$dataPeriod&limit=10"))
                    if (arr.length() > 0) arr.getJSONObject(arr.length() - 1).optString("longShortRatio", "1").toDoubleOrNull() ?: 1.0 else 1.0
                }.getOrDefault(1.0)

                val takerRatio = runCatching {
                    val arr = JSONArray(fetchString("https://$host/futures/data/takerlongshortRatio?symbol=$symbol&period=$dataPeriod&limit=10"))
                    if (arr.length() > 0) arr.getJSONObject(arr.length() - 1).optString("buySellRatio", "1").toDoubleOrNull() ?: 1.0 else 1.0
                }.getOrDefault(1.0)

                val snap = DerivativesSnapshot(
                    openInterest = liveOiUsd,
                    oiDeltaPct = oiDeltaPct,
                    oiDeltaZ = oiDeltaZ,
                    fundingRate = lastFunding,
                    fundingBps = lastFunding * 10_000.0,
                    fundingZ = fundingZ,
                    premiumPct = premiumPct,
                    basisMomentum = premiumPct * 10.0,
                    longShortRatio = lsRatio,
                    topTraderRatio = topRatio,
                    takerBuySellRatio = takerRatio,
                    oiSeries = oiSeries,
                    fundingHistoryCount = fundingVals.size,
                    markPrice = markPrice.takeIf { it > 0.0 },
                    indexPrice = indexPrice.takeIf { it > 0.0 },
                    fundingIntervalHours = 8
                )
                val baseQuality = if (oiSeries.size >= 6) 1.0 else if (liveOiUsd > 0.0) 0.78 else 0.65
                val src = if (idx == 0) "Binance Futures Data" else "Binance Alt-$idx"
                return snap to DataQuality(
                    layer = "DERIVATIVES",
                    source = if (isFallback) "$src (Yedek)" else src,
                    tsMs = nowMs,
                    ageSec = 0L,
                    staleAfterSec = 180L,
                    fallbackUsed = isFallback,
                    quality = if (isFallback) baseQuality * 0.9 else baseQuality,
                    lastSuccessTsMs = nowMs
                )
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun tryFetchOkxDerivatives(symbol: String, nowMs: Long, isFallback: Boolean): Pair<DerivativesSnapshot?, DataQuality>? {
        if (MultiVenueApi.isHostCoolingDown("www.okx.com")) return null
        val instId = MultiVenueApi.toOkxSwapInstId(symbol)
        val idxId = MultiVenueApi.toOkxIndexId(symbol)
        return runCatching {
            val frRoot = JSONObject(fetchString("https://www.okx.com/api/v5/public/funding-rate?instId=$instId"))
            if (frRoot.optString("code") != "0") return@runCatching null
            val fo = frRoot.optJSONArray("data")?.optJSONObject(0) ?: return@runCatching null
            val lastFunding = fo.optString("fundingRate", "0").toDoubleOrNull() ?: 0.0
            val ft = fo.optString("fundingTime", "").toLongOrNull()
            val nft = fo.optString("nextFundingTime", "").toLongOrNull()
            val intervalHrs = if (ft != null && nft != null && nft > ft) {
                ((nft - ft) / 3_600_000L).toInt().coerceIn(1, 24)
            } else 8

            val fundingVals = runCatching {
                val hRoot = JSONObject(fetchString("https://www.okx.com/api/v5/public/funding-rate-history?instId=$instId&limit=30"))
                if (hRoot.optString("code") != "0") return@runCatching emptyList()
                val arr = hRoot.optJSONArray("data") ?: return@runCatching emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.optString("fundingRate")?.toDoubleOrNull()?.let { add(it) }
                    }
                }
            }.getOrDefault(emptyList())

            val markPrice = runCatching {
                val mr = JSONObject(fetchString("https://www.okx.com/api/v5/public/mark-price?instType=SWAP&instId=$instId"))
                if (mr.optString("code") == "0") mr.optJSONArray("data")?.optJSONObject(0)?.optString("markPx", "0")?.toDoubleOrNull() else null
            }.getOrNull() ?: 0.0

            val indexPrice = runCatching {
                val ir = JSONObject(fetchString("https://www.okx.com/api/v5/market/index-tickers?instId=$idxId"))
                if (ir.optString("code") == "0") ir.optJSONArray("data")?.optJSONObject(0)?.optString("idxPx", "0")?.toDoubleOrNull() else null
            }.getOrNull() ?: 0.0

            val oiUsd = runCatching {
                val oir = JSONObject(fetchString("https://www.okx.com/api/v5/public/open-interest?instType=SWAP&instId=$instId"))
                if (oir.optString("code") == "0") {
                    val oo = oir.optJSONArray("data")?.optJSONObject(0)
                    oo?.optString("oiUsd", "")?.toDoubleOrNull()
                        ?: oo?.optString("oiCcy", "")?.toDoubleOrNull()?.let { ccy -> markPrice * ccy }
                } else null
            }.getOrNull() ?: 0.0

            val premiumPct = if (indexPrice > 0 && markPrice > 0) ((markPrice - indexPrice) / indexPrice) * 100.0 else 0.0
            val snap = DerivativesSnapshot(
                openInterest = oiUsd,
                oiDeltaPct = 0.0,
                oiDeltaZ = 0.0,
                fundingRate = lastFunding,
                fundingBps = lastFunding * 10_000.0,
                fundingZ = computeZScore(fundingVals, lastFunding),
                premiumPct = premiumPct,
                basisMomentum = premiumPct * 10.0,
                oiSeries = if (oiUsd > 0) listOf(oiUsd) else emptyList(),
                fundingHistoryCount = fundingVals.size,
                markPrice = markPrice.takeIf { it > 0.0 },
                indexPrice = indexPrice.takeIf { it > 0.0 },
                fundingIntervalHours = intervalHrs
            )
            snap to DataQuality(
                layer = "DERIVATIVES",
                source = if (isFallback) "OKX Türev (Yedek)" else "OKX Türev",
                tsMs = nowMs,
                ageSec = 0L,
                staleAfterSec = 180L,
                fallbackUsed = isFallback,
                quality = if (isFallback) 0.78 else 0.85,
                lastSuccessTsMs = nowMs
            )
        }.getOrNull()
    }

    private fun tryFetchBybitDerivatives(symbol: String, nowMs: Long, isFallback: Boolean): Pair<DerivativesSnapshot?, DataQuality>? {
        if (MultiVenueApi.isHostCoolingDown("api.bybit.com")) return null
        return runCatching {
            val root = JSONObject(fetchString("https://api.bybit.com/v5/market/tickers?category=linear&symbol=$symbol"))
            if (root.optInt("retCode", -1) != 0) return@runCatching null
            val item = root.optJSONObject("result")?.optJSONArray("list")?.optJSONObject(0) ?: return@runCatching null
            val markPrice = item.optString("markPrice", "0").toDoubleOrNull() ?: 0.0
            val indexPrice = item.optString("indexPrice", "0").toDoubleOrNull() ?: 0.0
            val lastFunding = item.optString("fundingRate", "0").toDoubleOrNull() ?: 0.0
            val oiUsd = item.optString("openInterestValue", "0").toDoubleOrNull() ?: 0.0
            val intervalHrs = item.optString("fundingIntervalHour", "8").toIntOrNull()?.coerceIn(1, 24) ?: 8
            val premiumPct = if (indexPrice > 0 && markPrice > 0) ((markPrice - indexPrice) / indexPrice) * 100.0 else 0.0

            val fundingVals = runCatching {
                val fr = JSONObject(fetchString("https://api.bybit.com/v5/market/funding/history?category=linear&symbol=$symbol&limit=30"))
                if (fr.optInt("retCode", -1) != 0) return@runCatching emptyList()
                val arr = fr.optJSONObject("result")?.optJSONArray("list") ?: return@runCatching emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.optString("fundingRate")?.toDoubleOrNull()?.let { add(it) }
                    }
                }
            }.getOrDefault(emptyList())

            val snap = DerivativesSnapshot(
                openInterest = oiUsd,
                oiDeltaPct = 0.0,
                oiDeltaZ = 0.0,
                fundingRate = lastFunding,
                fundingBps = lastFunding * 10_000.0,
                fundingZ = computeZScore(fundingVals, lastFunding),
                premiumPct = premiumPct,
                basisMomentum = premiumPct * 10.0,
                oiSeries = if (oiUsd > 0) listOf(oiUsd) else emptyList(),
                fundingHistoryCount = fundingVals.size,
                markPrice = markPrice.takeIf { it > 0.0 },
                indexPrice = indexPrice.takeIf { it > 0.0 },
                fundingIntervalHours = intervalHrs
            )
            snap to DataQuality(
                layer = "DERIVATIVES",
                source = if (isFallback) "Bybit Türev (Yedek)" else "Bybit Türev",
                tsMs = nowMs,
                ageSec = 0L,
                staleAfterSec = 180L,
                fallbackUsed = isFallback,
                quality = if (isFallback) 0.78 else 0.85,
                lastSuccessTsMs = nowMs
            )
        }.getOrNull()
    }

    private suspend fun fetchTicker24h(
        symbol: String,
        venue: ExchangeVenue,
        isSpotFallback: Boolean
    ): TickerSummary? = withContext(Dispatchers.IO) {
        if (isSpotFallback) {
            return@withContext runCatching {
                val o = JSONObject(fetchString("https://data-api.binance.vision/api/v3/ticker/24hr?symbol=$symbol"))
                val lastPx = o.optString("lastPrice", "0").toDoubleOrNull() ?: return@runCatching null
                TickerSummary(
                    symbol = symbol,
                    lastPrice = lastPx,
                    priceChangePct24h = o.optString("priceChangePercent", "0").toDoubleOrNull() ?: 0.0,
                    quoteVolume24h = o.optString("quoteVolume", "0").toDoubleOrNull() ?: 0.0,
                    high24h = o.optString("highPrice", "0").toDoubleOrNull() ?: lastPx,
                    low24h = o.optString("lowPrice", "0").toDoubleOrNull() ?: lastPx
                )
            }.getOrNull()
        }
        when (venue) {
            ExchangeVenue.BINANCE -> {
                for (host in binanceMirrors) {
                    if (MultiVenueApi.isHostCoolingDown(host)) continue
                    val t = runCatching {
                        val o = JSONObject(fetchString("https://$host/fapi/v1/ticker/24hr?symbol=$symbol"))
                        val lastPx = o.optString("lastPrice", "0").toDoubleOrNull() ?: return@runCatching null
                        TickerSummary(
                            symbol = symbol,
                            lastPrice = lastPx,
                            priceChangePct24h = o.optString("priceChangePercent", "0").toDoubleOrNull() ?: 0.0,
                            quoteVolume24h = o.optString("quoteVolume", "0").toDoubleOrNull() ?: 0.0,
                            high24h = o.optString("highPrice", "0").toDoubleOrNull() ?: lastPx,
                            low24h = o.optString("lowPrice", "0").toDoubleOrNull() ?: lastPx
                        )
                    }.getOrNull()
                    if (t != null) return@withContext t
                }
                null
            }
            ExchangeVenue.OKX -> runCatching {
                val instId = MultiVenueApi.toOkxSwapInstId(symbol)
                val root = JSONObject(fetchString("https://www.okx.com/api/v5/market/ticker?instId=$instId"))
                if (root.optString("code") != "0") return@runCatching null
                val o = root.optJSONArray("data")?.optJSONObject(0) ?: return@runCatching null
                val lastPx = o.optString("last", "0").toDoubleOrNull() ?: return@runCatching null
                val open24h = o.optString("open24h", "0").toDoubleOrNull() ?: 0.0
                val chg = if (open24h > 0.0) ((lastPx - open24h) / open24h) * 100.0 else 0.0
                val volCcy = o.optString("volCcy24h", "0").toDoubleOrNull() ?: 0.0
                TickerSummary(
                    symbol = symbol,
                    lastPrice = lastPx,
                    priceChangePct24h = chg,
                    quoteVolume24h = volCcy * lastPx,
                    high24h = o.optString("high24h", "0").toDoubleOrNull() ?: lastPx,
                    low24h = o.optString("low24h", "0").toDoubleOrNull() ?: lastPx
                )
            }.getOrNull()
            ExchangeVenue.BYBIT -> runCatching {
                val root = JSONObject(fetchString("https://api.bybit.com/v5/market/tickers?category=linear&symbol=$symbol"))
                if (root.optInt("retCode", -1) != 0) return@runCatching null
                val o = root.optJSONObject("result")?.optJSONArray("list")?.optJSONObject(0) ?: return@runCatching null
                val lastPx = o.optString("lastPrice", "0").toDoubleOrNull() ?: return@runCatching null
                TickerSummary(
                    symbol = symbol,
                    lastPrice = lastPx,
                    priceChangePct24h = (o.optString("price24hPcnt", "0").toDoubleOrNull() ?: 0.0) * 100.0,
                    quoteVolume24h = o.optString("turnover24h", "0").toDoubleOrNull() ?: 0.0,
                    high24h = o.optString("highPrice24h", "0").toDoubleOrNull() ?: lastPx,
                    low24h = o.optString("lowPrice24h", "0").toDoubleOrNull() ?: lastPx
                )
            }.getOrNull()
        }
    }

    // Top 200 highest-volume USDT perpetual futures contracts with multi-venue fallback
    suspend fun fetchTopTickers(
        limit: Int = 200,
        preferredVenue: ExchangeVenue = ExchangeVenue.BINANCE
    ): List<TickerSummary> = withContext(Dispatchers.IO) {
        val ordered = when (preferredVenue) {
            ExchangeVenue.BINANCE -> listOf(ExchangeVenue.BINANCE, ExchangeVenue.OKX, ExchangeVenue.BYBIT)
            ExchangeVenue.OKX -> listOf(ExchangeVenue.OKX, ExchangeVenue.BINANCE, ExchangeVenue.BYBIT)
            ExchangeVenue.BYBIT -> listOf(ExchangeVenue.BYBIT, ExchangeVenue.OKX, ExchangeVenue.BINANCE)
        }

        for (venue in ordered) {
            val res = when (venue) {
                ExchangeVenue.BINANCE -> fetchBinanceTopTickers(limit)
                ExchangeVenue.OKX -> fetchOkxTopTickers(limit)
                ExchangeVenue.BYBIT -> fetchBybitTopTickers(limit)
            }
            if (res.isNotEmpty()) return@withContext res
        }

        // Gate.io Futures USDT fallback
        val gate = runCatching {
            val arr = JSONArray(fetchString("https://api.gateio.ws/api/v4/futures/usdt/tickers"))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val contract = o.optString("contract", "")
                    if (!contract.endsWith("_USDT")) continue
                    val sym = contract.replace("_", "")
                    val lastPx = o.optString("last", "0").toDoubleOrNull() ?: 0.0
                    val qVol = o.optString("volume_24h_quote", "0").toDoubleOrNull() ?: 0.0
                    if (lastPx <= 0.0 || qVol <= 500_000.0) continue
                    add(
                        TickerSummary(
                            symbol = sym,
                            lastPrice = lastPx,
                            priceChangePct24h = o.optString("change_percentage", "0").toDoubleOrNull() ?: 0.0,
                            quoteVolume24h = qVol,
                            high24h = o.optString("high_24h", "0").toDoubleOrNull() ?: lastPx,
                            low24h = o.optString("low_24h", "0").toDoubleOrNull() ?: lastPx
                        )
                    )
                }
            }.sortedByDescending { it.quoteVolume24h }.take(limit)
        }.getOrDefault(emptyList())
        if (gate.isNotEmpty()) return@withContext gate

        // Final fallback: Binance Vision Spot USDT tickers
        runCatching {
            val arr = JSONArray(fetchString("https://data-api.binance.vision/api/v3/ticker/24hr"))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val sym = o.optString("symbol", "")
                    if (!sym.endsWith("USDT") || sym.contains("UPUSDT") || sym.contains("DOWNUSDT")) continue
                    val lastPx = o.optString("lastPrice", "0").toDoubleOrNull() ?: 0.0
                    val qVol = o.optString("quoteVolume", "0").toDoubleOrNull() ?: 0.0
                    if (lastPx <= 0.0 || qVol <= 1_000_000.0) continue
                    add(
                        TickerSummary(
                            symbol = sym,
                            lastPrice = lastPx,
                            priceChangePct24h = o.optString("priceChangePercent", "0").toDoubleOrNull() ?: 0.0,
                            quoteVolume24h = qVol,
                            high24h = o.optString("highPrice", "0").toDoubleOrNull() ?: lastPx,
                            low24h = o.optString("lowPrice", "0").toDoubleOrNull() ?: lastPx
                        )
                    )
                }
            }.sortedByDescending { it.quoteVolume24h }.take(limit)
        }.getOrDefault(emptyList())
    }

    private fun fetchBinanceTopTickers(limit: Int): List<TickerSummary> {
        for (host in binanceMirrors) {
            if (MultiVenueApi.isHostCoolingDown(host)) continue
            val list = runCatching {
                val arr = JSONArray(fetchString("https://$host/fapi/v1/ticker/24hr"))
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val sym = o.optString("symbol", "")
                        if (!sym.endsWith("USDT") || sym.contains("_")) continue
                        val lastPx = o.optString("lastPrice", "0").toDoubleOrNull() ?: 0.0
                        val qVol = o.optString("quoteVolume", "0").toDoubleOrNull() ?: 0.0
                        if (lastPx <= 0.0 || qVol <= 500_000.0) continue
                        add(
                            TickerSummary(
                                symbol = sym,
                                lastPrice = lastPx,
                                priceChangePct24h = o.optString("priceChangePercent", "0").toDoubleOrNull() ?: 0.0,
                                quoteVolume24h = qVol,
                                high24h = o.optString("highPrice", "0").toDoubleOrNull() ?: lastPx,
                                low24h = o.optString("lowPrice", "0").toDoubleOrNull() ?: lastPx
                            )
                        )
                    }
                }.sortedByDescending { it.quoteVolume24h }.take(limit)
            }.getOrDefault(emptyList())
            if (list.isNotEmpty()) return list
        }
        return emptyList()
    }

    private fun fetchOkxTopTickers(limit: Int): List<TickerSummary> {
        if (MultiVenueApi.isHostCoolingDown("www.okx.com")) return emptyList()
        return runCatching {
            val root = JSONObject(fetchString("https://www.okx.com/api/v5/market/tickers?instType=SWAP"))
            if (root.optString("code") != "0") return@runCatching emptyList()
            val arr = root.optJSONArray("data") ?: return@runCatching emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val instId = o.optString("instId", "")
                    if (!instId.endsWith("-USDT-SWAP")) continue
                    val sym = instId.removeSuffix("-USDT-SWAP") + "USDT"
                    val lastPx = o.optString("last", "0").toDoubleOrNull() ?: 0.0
                    val open24h = o.optString("open24h", "0").toDoubleOrNull() ?: 0.0
                    val volCcy = o.optString("volCcy24h", "0").toDoubleOrNull() ?: 0.0
                    val qVol = volCcy * lastPx
                    if (lastPx <= 0.0 || qVol <= 500_000.0) continue
                    val chg = if (open24h > 0.0) ((lastPx - open24h) / open24h) * 100.0 else 0.0
                    add(
                        TickerSummary(
                            symbol = sym,
                            lastPrice = lastPx,
                            priceChangePct24h = chg,
                            quoteVolume24h = qVol,
                            high24h = o.optString("high24h", "0").toDoubleOrNull() ?: lastPx,
                            low24h = o.optString("low24h", "0").toDoubleOrNull() ?: lastPx
                        )
                    )
                }
            }.sortedByDescending { it.quoteVolume24h }.take(limit)
        }.getOrDefault(emptyList())
    }

    private fun fetchBybitTopTickers(limit: Int): List<TickerSummary> {
        if (MultiVenueApi.isHostCoolingDown("api.bybit.com")) return emptyList()
        return runCatching {
            val root = JSONObject(fetchString("https://api.bybit.com/v5/market/tickers?category=linear"))
            if (root.optInt("retCode", -1) != 0) return@runCatching emptyList()
            val arr = root.optJSONObject("result")?.optJSONArray("list") ?: return@runCatching emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val sym = o.optString("symbol", "")
                    if (!sym.endsWith("USDT") || sym.contains("-")) continue
                    val lastPx = o.optString("lastPrice", "0").toDoubleOrNull() ?: 0.0
                    val qVol = o.optString("turnover24h", "0").toDoubleOrNull() ?: 0.0
                    if (lastPx <= 0.0 || qVol <= 500_000.0) continue
                    add(
                        TickerSummary(
                            symbol = sym,
                            lastPrice = lastPx,
                            priceChangePct24h = (o.optString("price24hPcnt", "0").toDoubleOrNull() ?: 0.0) * 100.0,
                            quoteVolume24h = qVol,
                            high24h = o.optString("highPrice24h", "0").toDoubleOrNull() ?: lastPx,
                            low24h = o.optString("lowPrice24h", "0").toDoubleOrNull() ?: lastPx
                        )
                    )
                }
            }.sortedByDescending { it.quoteVolume24h }.take(limit)
        }.getOrDefault(emptyList())
    }

    // Real Macro Layer (CoinGecko Global + Top10 OTHERS.D + DefiLlama Stablecoins + Alternative.me F&G + Deribit DVOL + Coinbase Spot Premium)
    suspend fun fetchMacroSnapshot(forceRefresh: Boolean = false): MacroSnapshot = coroutineScope {
        val nowMs = System.currentTimeMillis()
        val existing = cachedMacro
        if (!forceRefresh && existing != null && (nowMs - existing.updatedAtMs) < 180_000L) {
            return@coroutineScope existing
        }

        val cgDef = async(Dispatchers.IO) {
            val t = System.currentTimeMillis()
            runCatching {
                val globalJson = JSONObject(fetchString("https://api.coingecko.com/api/v3/global")).getJSONObject("data")
                val mcapMap = globalJson.getJSONObject("market_cap_percentage")
                val btcD = mcapMap.optDouble("btc", Double.NaN).takeIf { it.isFinite() }
                val ethD = mcapMap.optDouble("eth", Double.NaN).takeIf { it.isFinite() }
                val usdtD = mcapMap.optDouble("usdt", Double.NaN).takeIf { it.isFinite() }
                val totalMcap = globalJson.getJSONObject("total_market_cap").optDouble("usd", Double.NaN).takeIf { it.isFinite() }
                val cap24h = globalJson.optDouble("market_cap_change_percentage_24h_usd", Double.NaN).takeIf { it.isFinite() }

                val othersD = runCatching {
                    val topArr = JSONArray(fetchString("https://api.coingecko.com/api/v3/coins/markets?vs_currency=usd&order=market_cap_desc&per_page=10&page=1"))
                    var top10Sum = 0.0
                    for (i in 0 until topArr.length()) {
                        top10Sum += topArr.getJSONObject(i).optDouble("market_cap", 0.0)
                    }
                    if (totalMcap != null && totalMcap > top10Sum && totalMcap > 0.0) {
                        ((totalMcap - top10Sum) / totalMcap) * 100.0
                    } else null
                }.getOrNull()

                Triple(
                    listOf(btcD, ethD, usdtD, othersD, totalMcap, cap24h),
                    DataQuality("MACRO_GLOBAL", "CoinGecko Global", t, 0L, 600L, false, if (btcD != null) 1.0 else 0.0, t),
                    true
                )
            }.getOrElse {
                Triple(
                    listOf<Double?>(null, null, null, null, null, null),
                    DataQuality("MACRO_GLOBAL", "CoinGecko Global", t, 999L, 600L, false, 0.0, null),
                    false
                )
            }
        }

        val defillamaDef = async(Dispatchers.IO) {
            val t = System.currentTimeMillis()
            runCatching {
                val arr = JSONArray(fetchString("https://stablecoins.llama.fi/stablecoincharts/all"))
                if (arr.length() >= 31) {
                    fun totalPegged(idx: Int): Double {
                        val o = arr.getJSONObject(idx)
                        return o.optJSONObject("totalCirculatingUSD")?.optDouble("peggedUSD", 0.0)
                            ?: o.optJSONObject("totalCirculating")?.optDouble("peggedUSD", 0.0)
                            ?: 0.0
                    }
                    val cur = totalPegged(arr.length() - 1)
                    val d7 = totalPegged(arr.length() - 8)
                    val d30 = totalPegged(arr.length() - 31)
                    val pct7 = if (d7 > 0) ((cur - d7) / d7) * 100.0 else null
                    val pct30 = if (d30 > 0) ((cur - d30) / d30) * 100.0 else null
                    Triple(pct7, pct30, DataQuality("MACRO_STABLES", "DefiLlama Stablecoins", t, 0L, 7200L, false, if (pct7 != null) 1.0 else 0.0, t))
                } else {
                    Triple(null, null, DataQuality("MACRO_STABLES", "DefiLlama Stablecoins", t, 999L, 7200L, false, 0.0, null))
                }
            }.getOrElse {
                Triple(null, null, DataQuality("MACRO_STABLES", "DefiLlama Stablecoins", t, 999L, 7200L, false, 0.0, null))
            }
        }

        val fngDef = async(Dispatchers.IO) {
            val t = System.currentTimeMillis()
            runCatching {
                val json = JSONObject(fetchString("https://api.alternative.me/fng/?limit=8"))
                val data = json.getJSONArray("data")
                if (data.length() > 0) {
                    val latest = data.getJSONObject(0)
                    val value = latest.getString("value").toInt()
                    val tsSec = latest.optString("timestamp", "0").toLongOrNull() ?: (t / 1000L)
                    val ageSec = ((t / 1000L) - tsSec).coerceAtLeast(0L)
                    val weekAgo = if (data.length() >= 7) data.getJSONObject(6).optString("value", "$value").toIntOrNull() else null
                    val delta7 = weekAgo?.let { value - it }
                    val q = if (ageSec <= 86400L * 2) 0.95 else 0.0
                    Triple(if (q > 0) value else null, if (q > 0) delta7 else null, DataQuality("MACRO_FNG", "Alternative.me F&G", tsSec * 1000L, ageSec, 86400L * 2, false, q, tsSec * 1000L))
                } else {
                    Triple(null, null, DataQuality("MACRO_FNG", "Alternative.me F&G", t, 999L, 86400L * 2, false, 0.0, null))
                }
            }.getOrElse {
                Triple(null, null, DataQuality("MACRO_FNG", "Alternative.me F&G", t, 999L, 86400L * 2, false, 0.0, null))
            }
        }

        val dvolDef = async(Dispatchers.IO) {
            val t = System.currentTimeMillis()
            runCatching {
                val startMs = t - 6L * 3600L * 1000L
                val url = "https://www.deribit.com/api/v2/public/get_volatility_index_data?currency=BTC&resolution=3600&start_timestamp=$startMs&end_timestamp=$t"
                val json = JSONObject(fetchString(url))
                val arr = json.getJSONObject("result").getJSONArray("data")
                val dvol = if (arr.length() > 0) arr.getJSONArray(arr.length() - 1).optDouble(4, Double.NaN).takeIf { it.isFinite() } else null
                dvol to DataQuality("MACRO_DVOL", "Deribit BTC DVOL", t, 0L, 3600L, false, if (dvol != null) 1.0 else 0.0, if (dvol != null) t else null)
            }.getOrElse {
                null to DataQuality("MACRO_DVOL", "Deribit BTC DVOL", t, 999L, 3600L, false, 0.0, null)
            }
        }

        val cbPremiumDef = async(Dispatchers.IO) {
            val t = System.currentTimeMillis()
            runCatching {
                val cbJson = JSONObject(fetchString("https://api.exchange.coinbase.com/products/BTC-USD/ticker"))
                val cbPx = cbJson.optString("price", "0").toDoubleOrNull() ?: 0.0
                val refPx = runCatching {
                    JSONObject(fetchString("https://data-api.binance.vision/api/v3/ticker/price?symbol=BTCUSDT"))
                        .optString("price", "0").toDoubleOrNull()
                }.getOrNull() ?: runCatching {
                    val r = JSONObject(fetchString("https://www.okx.com/api/v5/market/ticker?instId=BTC-USDT"))
                    if (r.optString("code") == "0") r.optJSONArray("data")?.optJSONObject(0)?.optString("last", "0")?.toDoubleOrNull() else null
                }.getOrNull() ?: runCatching {
                    JSONObject(fetchString("https://api.binance.com/api/v3/ticker/price?symbol=BTCUSDT"))
                        .optString("price", "0").toDoubleOrNull()
                }.getOrNull() ?: 0.0
                val bps = if (cbPx > 0.0 && refPx > 0.0) ((cbPx - refPx) / refPx) * 10_000.0 else null
                bps to DataQuality("MACRO_CB_PREM", "Coinbase Spot Primi", t, 0L, 120L, false, if (bps != null) 1.0 else 0.0, if (bps != null) t else null)
            }.getOrElse {
                null to DataQuality("MACRO_CB_PREM", "Coinbase Spot Primi", t, 999L, 120L, false, 0.0, null)
            }
        }

        val cg = cgDef.await()
        val stables = defillamaDef.await()
        val fng = fngDef.await()
        val dvol = dvolDef.await()
        val cbPrem = cbPremiumDef.await()

        val btcD = cg.first[0]
        val ethD = cg.first[1]
        val usdtD = cg.first[2]
        val othersD = cg.first[3]
        val totalMcap = cg.first[4]
        val cap24h = cg.first[5]
        val st7 = stables.first
        val st30 = stables.second
        val fngVal = fng.first
        val fngDelta7 = fng.second
        val dvolVal = dvol.first
        val cbPremBps = cbPrem.first

        val sources = listOf(cg.second, stables.third, fng.third, dvol.second, cbPrem.second)
        val activeCount = sources.count { it.quality > 0.0 }
        val coveragePct = (activeCount * 100) / sources.size

        val subScores = mutableListOf<Double>()
        if (st7 != null) subScores.add((st7 * 18.0).coerceIn(-25.0, 25.0) + 50.0)
        if (usdtD != null) subScores.add(((5.2 - usdtD) * 15.0 + 50.0).coerceIn(15.0, 85.0))
        if (cap24h != null) subScores.add((50.0 + cap24h * 4.5).coerceIn(15.0, 85.0))
        if (cbPremBps != null) subScores.add((50.0 + cbPremBps * 1.4).coerceIn(15.0, 85.0))
        if (dvolVal != null) subScores.add((50.0 + (58.0 - dvolVal) * 0.9).coerceIn(15.0, 85.0))
        if (fngVal != null) {
            val fngAdj = when {
                fngVal <= 22 -> 64.0
                fngVal >= 82 -> 36.0
                else -> 50.0 + (fngVal - 50.0) * 0.35
            }
            subScores.add(fngAdj)
        }

        val macroScore = if (coveragePct >= 40 && subScores.isNotEmpty()) {
            subScores.average().toInt().coerceIn(5, 95)
        } else null

        val regimeLabel = when {
            macroScore == null -> "YETERSİZ MAKRO VERİ"
            macroScore >= 62 -> "RISK-ON · LİKİDİTE GENİŞLEMESİ"
            macroScore <= 40 -> "RISK-OFF · SAVUNMA REJİMİ"
            else -> "NÖTR · SEÇİCİ PİYASA"
        }

        val altLabel = when {
            btcD == null -> "DOMİNANS VERİSİ YOK"
            btcD >= 58.0 && (othersD ?: 15.0) < 12.0 -> "BTC LİDERLİĞİ (Defansif Altlar)"
            btcD <= 53.0 && (othersD ?: 0.0) >= 13.0 -> "ALT ROTASYON AÇIK"
            else -> "DENGELİ ROTASYON"
        }

        val snap = MacroSnapshot(
            btcDominancePct = btcD,
            ethDominancePct = ethD,
            usdtDominancePct = usdtD,
            othersDominancePct = othersD,
            totalMarketCapUsd = totalMcap,
            totalCapChange24hPct = cap24h,
            stablecoinSupply7dDeltaPct = st7,
            stablecoinSupply30dDeltaPct = st30,
            fearGreedIndex = fngVal,
            fearGreed7dDelta = fngDelta7,
            btcDvol = dvolVal,
            coinbaseSpotPremiumBps = cbPremBps,
            macroScore0to100 = macroScore,
            macroRegimeLabel = regimeLabel,
            altRotationLabel = altLabel,
            coveragePct = coveragePct,
            sourcesQuality = sources,
            updatedAtMs = nowMs
        )
        cachedMacro = snap
        snap
    }

    suspend fun loadFullMarketBundle(
        symbol: String,
        tf: Timeframe,
        liquidationStats: LiquidationStats,
        preferredVenue: ExchangeVenue = ExchangeVenue.BINANCE
    ): MarketBundle = coroutineScope {
        val mtf = Timeframe.fromCode(tf.mtfNext)
        val htf = Timeframe.fromCode(tf.htfNext)

        // Resolve primary LTF venue first so MTF/HTF/depth/derivatives/ticker stay consistent on the same venue
        val ltfRes = fetchKlinesWithVenue(symbol, tf, limit = 750, preferredVenue = preferredVenue)
        val resolvedVenue = ltfRes.venue
        val isSpotFallback = ltfRes.isSpotFallback
        val ltfCandles = ltfRes.candles
        val ltfQ = ltfRes.quality

        val mtfDeferred = async {
            runCatching {
                if (isSpotFallback) {
                    tryFetchBinanceVisionSpotKlines(symbol, mtf, 220, null, System.currentTimeMillis()).getOrThrow()
                } else {
                    fetchKlinesWithVenue(symbol, mtf, limit = 220, preferredVenue = resolvedVenue, forceExactVenue = true)
                }
            }.getOrNull()
        }
        val htfDeferred = async {
            runCatching {
                if (isSpotFallback) {
                    tryFetchBinanceVisionSpotKlines(symbol, htf, 180, null, System.currentTimeMillis()).getOrThrow()
                } else {
                    fetchKlinesWithVenue(symbol, htf, limit = 180, preferredVenue = resolvedVenue, forceExactVenue = true)
                }
            }.getOrNull()
        }
        val depthDeferred = async { fetchOrderBookSnapshot(symbol, preferredVenue = resolvedVenue, forceExactVenue = false) }
        val derivDeferred = async { fetchDerivatives(symbol, tf, preferredVenue = resolvedVenue, forceExactVenue = false) }
        val tickerDeferred = async { fetchTicker24h(symbol, resolvedVenue, isSpotFallback) }
        val macroDeferred = async { runCatching { fetchMacroSnapshot() }.getOrNull() }

        val mtfRes = mtfDeferred.await()
        val htfRes = htfDeferred.await()
        val (depthSnap, depthQ) = depthDeferred.await()
        val (derivSnap, derivQ) = derivDeferred.await()
        val realTicker = tickerDeferred.await()
        val macroSnap = macroDeferred.await()

        val ticker = realTicker ?: if (ltfCandles.isNotEmpty()) {
            val last = ltfCandles.last()
            val barsIn24h = (86_400L / tf.approxSeconds.coerceAtLeast(60L)).toInt().coerceIn(1, ltfCandles.size)
            val window24 = ltfCandles.takeLast(barsIn24h)
            val ref24 = window24.first()
            val chg = if (ref24.open > 0) ((last.close - ref24.open) / ref24.open) * 100.0 else 0.0
            TickerSummary(
                symbol = symbol,
                lastPrice = last.close,
                priceChangePct24h = chg,
                quoteVolume24h = window24.sumOf { it.quoteVolume },
                high24h = window24.maxOf { it.high },
                low24h = window24.minOf { it.low }
            )
        } else null

        val crossVenuePair = runCatching {
            MultiVenueApi.fetchCrossVenueContext(
                client = okHttpClient,
                symbol = symbol,
                primaryVenue = resolvedVenue,
                primaryDepth = depthSnap,
                primaryDeriv = derivSnap,
                primaryTicker = ticker,
                binanceMirrors = binanceMirrors
            )
        }.getOrNull()

        val qualities = linkedMapOf<String, DataQuality>()
        qualities["LTF"] = ltfQ
        qualities["MTF"] = mtfRes?.quality ?: DataQuality("MTF", resolvedVenue.code, System.currentTimeMillis(), 999, 3600, false, 0.0)
        qualities["HTF"] = htfRes?.quality ?: DataQuality("HTF", resolvedVenue.code, System.currentTimeMillis(), 999, 14400, false, 0.0)
        qualities["DEPTH"] = depthQ
        qualities["DERIV"] = derivQ
        val macroQual = if (macroSnap != null && macroSnap.coveragePct >= 40) {
            DataQuality("MACRO", "CG+DefiLlama+Deribit", macroSnap.updatedAtMs, 0L, 300L, false, macroSnap.coveragePct / 100.0, macroSnap.updatedAtMs)
        } else {
            DataQuality("MACRO", "Makro Katman", System.currentTimeMillis(), 999L, 300L, false, 0.0)
        }
        qualities["MACRO"] = macroQual
        crossVenuePair?.second?.forEach { (k, v) -> qualities[k] = v }

        val closedCount = ltfCandles.count { it.isClosed }
        MarketBundle(
            symbol = symbol,
            tf = tf,
            ltfCandles = ltfCandles,
            mtfCandles = mtfRes?.candles ?: emptyList(),
            htfCandles = htfRes?.candles ?: emptyList(),
            depth = depthSnap,
            derivatives = derivSnap,
            liquidations = liquidationStats,
            ticker = ticker,
            fearGreedIndex = macroSnap?.fearGreedIndex,
            macro = macroSnap,
            qualities = qualities,
            primarySource = ltfQ.source,
            venue = resolvedVenue,
            crossVenue = crossVenuePair?.first,
            closedLtfBarCount = closedCount,
            insufficientHistory500 = closedCount < 500
        )
    }

    companion object {
        fun normalizeCandles(raw: List<Candle>, tf: Timeframe): List<Candle> {
            val nowMs = System.currentTimeMillis()
            val map = LinkedHashMap<Long, Candle>(raw.size)
            for (c in raw) {
                if (!c.open.isFinite() || !c.high.isFinite() || !c.low.isFinite() || !c.close.isFinite() || !c.volume.isFinite()) continue
                if (c.open <= 0.0 || c.close <= 0.0 || c.high <= 0.0 || c.low <= 0.0) continue
                if (c.high < c.low) continue
                val closed = c.isClosed && isCalendarClosed(c.time * 1000L, tf, nowMs)
                map[c.time] = c.copy(isClosed = closed)
            }
            return map.values.sortedBy { it.time }
        }

        private fun isCalendarClosed(openMs: Long, tf: Timeframe, nowMs: Long): Boolean {
            return when (tf) {
                Timeframe.W1 -> {
                    val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
                    cal.timeInMillis = openMs
                    cal.add(Calendar.DAY_OF_YEAR, 7)
                    cal.timeInMillis <= nowMs
                }
                Timeframe.MN1 -> {
                    val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
                    cal.timeInMillis = openMs
                    cal.add(Calendar.MONTH, 1)
                    cal.timeInMillis <= nowMs
                }
                else -> openMs + tf.approxSeconds * 1000L <= nowMs
            }
        }

        fun parseOrderBook(
            symbol: String,
            bidsArr: JSONArray,
            asksArr: JSONArray,
            seqId: Long,
            sequenceHealthy: Boolean,
            nowMs: Long,
            venue: ExchangeVenue = ExchangeVenue.BINANCE,
            qtyMultiplier: Double = 1.0,
            limitationNote: String = "Public L2 defteri görünümü (RPI/gizli emirler dahil değildir)"
        ): OrderBookDepthSnapshot? {
            if (bidsArr.length() == 0 || asksArr.length() == 0) return null
            var bidSum = 0.0
            var askSum = 0.0
            var rawBidUsd = 0.0
            var rawAskUsd = 0.0
            var bid5Usd = 0.0
            var ask5Usd = 0.0
            var bid1Qty = 0.0
            var ask1Qty = 0.0
            val bidWalls = ArrayList<DepthWall>()
            val askWalls = ArrayList<DepthWall>()
            var bestBid = 0.0
            var bestAsk = Double.MAX_VALUE
            var farBidUsd = 0.0
            var farAskUsd = 0.0

            val maxBids = minOf(20, bidsArr.length())
            for (i in 0 until maxBids) {
                val bRow = bidsArr.optJSONArray(i) ?: continue
                val bPx = bRow.optString(0).toDoubleOrNull() ?: continue
                val bQtyRaw = bRow.optString(1).toDoubleOrNull() ?: continue
                if (bPx <= 0.0 || bQtyRaw <= 0.0) continue
                val bQty = bQtyRaw * qtyMultiplier
                val bUsd = bPx * bQty
                if (bidWalls.isEmpty()) {
                    bestBid = bPx
                    bid1Qty = bQty
                }
                if (bidWalls.size < 5) bid5Usd += bUsd else farBidUsd += bUsd
                rawBidUsd += bUsd
                val weight = 1.0 / (1.0 + bidWalls.size * 0.15)
                bidSum += bUsd * weight
                bidWalls.add(DepthWall(bPx, bQty, bUsd, weight, true))
            }

            val maxAsks = minOf(20, asksArr.length())
            for (i in 0 until maxAsks) {
                val aRow = asksArr.optJSONArray(i) ?: continue
                val aPx = aRow.optString(0).toDoubleOrNull() ?: continue
                val aQtyRaw = aRow.optString(1).toDoubleOrNull() ?: continue
                if (aPx <= 0.0 || aQtyRaw <= 0.0) continue
                val aQty = aQtyRaw * qtyMultiplier
                val aUsd = aPx * aQty
                if (askWalls.isEmpty()) {
                    bestAsk = aPx
                    ask1Qty = aQty
                }
                if (askWalls.size < 5) ask5Usd += aUsd else farAskUsd += aUsd
                rawAskUsd += aUsd
                val weight = 1.0 / (1.0 + askWalls.size * 0.15)
                askSum += aUsd * weight
                askWalls.add(DepthWall(aPx, aQty, aUsd, weight, false))
            }

            if (bestBid <= 0.0 || bestAsk >= Double.MAX_VALUE || bestAsk <= bestBid) return null

            val total = max(bidSum + askSum, 1e-6)
            val imb = (bidSum - askSum) / total
            val mid = (bestBid + bestAsk) * 0.5
            val spreadBps = ((bestAsk - bestBid) / mid) * 10_000.0
            val l1Total = bid1Qty + ask1Qty
            val qImb1 = if (l1Total > 0.0) ((bid1Qty - ask1Qty) / l1Total).coerceIn(-1.0, 1.0) else null
            val microPrice = if (l1Total > 0.0) (bestBid * ask1Qty + bestAsk * bid1Qty) / l1Total else mid
            val l5Total = bid5Usd + ask5Usd
            val qImb5 = if (l5Total > 0.0) ((bid5Usd - ask5Usd) / l5Total).coerceIn(-1.0, 1.0) else null
            val slopeBid = if (bid5Usd > 0.0) (farBidUsd / bid5Usd) else null
            val slopeAsk = if (ask5Usd > 0.0) (farAskUsd / ask5Usd) else null
            val topBidWall = bidWalls.maxByOrNull { it.usdValue }
            val topAskWall = askWalls.maxByOrNull { it.usdValue }

            return OrderBookDepthSnapshot(
                symbol = symbol,
                bidAskImbalance = imb.coerceIn(-1.0, 1.0),
                imbalanceScore = (imb * 100.0).coerceIn(-100.0, 100.0),
                spreadBps = spreadBps.coerceAtLeast(0.0),
                bidWallPrice = topBidWall?.price,
                askWallPrice = topAskWall?.price,
                bidWalls = bidWalls.sortedByDescending { it.usdValue }.take(3),
                askWalls = askWalls.sortedByDescending { it.usdValue }.take(3),
                sequenceId = seqId,
                sequenceHealthy = sequenceHealthy,
                updatedAtMs = nowMs,
                venue = venue,
                bestBid = bestBid,
                bestAsk = bestAsk,
                midPrice = mid,
                microPrice = microPrice,
                queueImbalanceL1 = qImb1,
                queueImbalanceL5 = qImb5,
                depthBidUsd = rawBidUsd,
                depthAskUsd = rawAskUsd,
                depthSlopeBid = slopeBid,
                depthSlopeAsk = slopeAsk,
                publicBookLimitationNote = limitationNote
            )
        }

        private fun computeZScore(series: List<Double>, latest: Double): Double {
            if (series.size < 3) return 0.0
            val mean = series.average()
            val variance = series.sumOf { (it - mean) * (it - mean) } / series.size
            val sd = sqrt(variance)
            return if (sd > 1e-9) (latest - mean) / sd else 0.0
        }
    }
}
