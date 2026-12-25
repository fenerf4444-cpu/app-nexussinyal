package com.example.data

import com.example.model.CrossVenueContext
import com.example.model.DataQuality
import com.example.model.DerivativesSnapshot
import com.example.model.ExchangeVenue
import com.example.model.OrderBookDepthSnapshot
import com.example.model.TickerSummary
import com.example.model.VenueSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

/**
 * Multi-venue futures data adapters (Binance USDⓈ-M, Bybit V5 Linear, OKX SWAP).
 * Rules per NEXUS QUANT v4.0 (§3.1 & §35):
 * - Keep venue feeds strictly separated; never merge L2 order books or raw native OI units.
 * - Normalize OKX contract sizes using real `ctVal` from instruments endpoint before computing USD depth.
 * - Normalize OI to USD and funding to bps/8h equivalent only for CrossVenueContext dispersion checks.
 */
object MultiVenueApi {

    private val okxCtValCache = ConcurrentHashMap<String, Double>()
    private val gateQuantoCache = ConcurrentHashMap<String, Double>()
    private val hostCooldownUntilMs = ConcurrentHashMap<String, Long>()
    private const val COOLDOWN_MS = 5 * 60_000L

    fun clearCooldowns() {
        hostCooldownUntilMs.clear()
    }

    fun isHostCoolingDown(host: String): Boolean {
        val until = hostCooldownUntilMs[host] ?: return false
        if (System.currentTimeMillis() >= until) {
            hostCooldownUntilMs.remove(host)
            return false
        }
        return true
    }

    fun markHostBlocked(host: String, httpCode: Int) {
        if (httpCode == 451 || httpCode == 403 || httpCode == 418) {
            hostCooldownUntilMs[host] = System.currentTimeMillis() + COOLDOWN_MS
        }
    }

    fun fetchValidatedBody(client: OkHttpClient, url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "NexusQE/4.0 (Android; OkHttp)")
            .build()
        val host = req.url.host
        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty().trim()
            if (!resp.isSuccessful) {
                markHostBlocked(host, resp.code)
                val hint = raw.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim().take(90)
                val suffix = if (hint.isNotEmpty()) ": $hint" else ""
                throw IllegalStateException("HTTP ${resp.code} ($host)$suffix")
            }
            if (raw.isEmpty()) {
                throw IllegalStateException("Boş yanıt (HTTP ${resp.code}, $host)")
            }
            val first = raw.first()
            if (first != '{' && first != '[') {
                throw IllegalStateException("JSON dışı yanıt (HTTP ${resp.code}, $host)")
            }
            return raw
        }
    }

    private fun fetchJson(client: OkHttpClient, url: String): JSONObject {
        val json = JSONObject(fetchValidatedBody(client, url))
        return json
    }

    fun toOkxSwapInstId(symbol: String): String {
        val clean = symbol.uppercase().trim()
        return when {
            clean.endsWith("USDT") -> "${clean.removeSuffix("USDT")}-USDT-SWAP"
            clean.endsWith("USDC") -> "${clean.removeSuffix("USDC")}-USDC-SWAP"
            else -> "$clean-USDT-SWAP"
        }
    }

    fun toOkxSpotInstId(symbol: String): String {
        val clean = symbol.uppercase().trim()
        return when {
            clean.endsWith("USDT") -> "${clean.removeSuffix("USDT")}-USDT"
            clean.endsWith("USDC") -> "${clean.removeSuffix("USDC")}-USDC"
            else -> "$clean-USDT"
        }
    }

    fun toOkxIndexId(symbol: String): String = toOkxSpotInstId(symbol)

    fun toGateContract(symbol: String): String {
        val clean = symbol.uppercase().trim()
        return when {
            clean.endsWith("USDT") -> "${clean.removeSuffix("USDT")}_USDT"
            clean.endsWith("USDC") -> "${clean.removeSuffix("USDC")}_USDC"
            else -> "${clean}_USDT"
        }
    }

    fun fetchOkxCtVal(client: OkHttpClient, instId: String): Double? {
        okxCtValCache[instId]?.let { return it }
        return runCatching {
            val root = fetchJson(client, "https://www.okx.com/api/v5/public/instruments?instType=SWAP&instId=$instId")
            if (root.optString("code") != "0") return@runCatching null
            val obj = root.optJSONArray("data")?.optJSONObject(0) ?: return@runCatching null
            val ctVal = obj.optString("ctVal", "").toDoubleOrNull()?.takeIf { it > 0.0 && it.isFinite() }
            if (ctVal != null) okxCtValCache[instId] = ctVal
            ctVal
        }.getOrNull()
    }

    fun cachedOkxCtVal(instId: String): Double? = okxCtValCache[instId]

    fun fetchGateQuantoMultiplier(client: OkHttpClient, contract: String): Double? {
        gateQuantoCache[contract]?.let { return it }
        return runCatching {
            val root = fetchJson(client, "https://api.gateio.ws/api/v4/futures/usdt/contracts/$contract")
            val mult = root.optString("quanto_multiplier", "").toDoubleOrNull()?.takeIf { it > 0.0 && it.isFinite() }
            if (mult != null) gateQuantoCache[contract] = mult
            mult
        }.getOrNull()
    }

    suspend fun fetchCrossVenueContext(
        client: OkHttpClient,
        symbol: String,
        primaryVenue: ExchangeVenue,
        primaryDepth: OrderBookDepthSnapshot?,
        primaryDeriv: DerivativesSnapshot?,
        primaryTicker: TickerSummary?,
        binanceMirrors: List<String> = listOf("fapi.binance.com", "fapi1.binance.com", "fapi2.binance.com", "fapi3.binance.com")
    ): Pair<CrossVenueContext, Map<String, DataQuality>> = coroutineScope {
        val nowMs = System.currentTimeMillis()

        val primarySnap = buildVenueSnapshotFromPrimary(
            venue = primaryVenue,
            symbol = symbol,
            depth = primaryDepth,
            deriv = primaryDeriv,
            ticker = primaryTicker,
            nowMs = nowMs
        )

        val binanceDef = async(Dispatchers.IO) {
            if (primaryVenue == ExchangeVenue.BINANCE && primarySnap.quality >= 0.7) {
                primarySnap to DataQuality("VENUE_BINANCE", "Binance USDⓈ-M", nowMs, 0L, 45L, false, primarySnap.quality, nowMs)
            } else {
                fetchBinanceVenue(client, symbol, binanceMirrors)
            }
        }
        val bybitDef = async(Dispatchers.IO) {
            if (primaryVenue == ExchangeVenue.BYBIT && primarySnap.quality >= 0.7) {
                primarySnap to DataQuality("VENUE_BYBIT", "Bybit V5", nowMs, 0L, 45L, false, primarySnap.quality, nowMs)
            } else {
                fetchBybitVenue(client, symbol)
            }
        }
        val okxDef = async(Dispatchers.IO) {
            if (primaryVenue == ExchangeVenue.OKX && primarySnap.quality >= 0.7) {
                primarySnap to DataQuality("VENUE_OKX", "OKX SWAP", nowMs, 0L, 45L, false, primarySnap.quality, nowMs)
            } else {
                fetchOkxVenue(client, symbol)
            }
        }

        val (binanceSnap, binanceQ) = binanceDef.await()
        val (bybitSnap, bybitQ) = bybitDef.await()
        val (okxSnap, okxQ) = okxDef.await()

        val venues = listOf(binanceSnap, bybitSnap, okxSnap)
        val activeWithPrice = venues.filter { (it.markPrice ?: it.lastPrice ?: 0.0) > 0.0 }

        val prices = activeWithPrice.mapNotNull { it.markPrice ?: it.lastPrice }
        val priceDispBps = if (prices.size >= 2) {
            val minP = prices.min()
            val maxP = prices.max()
            val meanP = prices.average()
            if (meanP > 0.0) ((maxP - minP) / meanP) * 10_000.0 else null
        } else null

        // Normalize funding to 8h equivalent bps before computing dispersion across venues
        val normFundingBps = venues.mapNotNull { v ->
            val bps = v.fundingBps ?: return@mapNotNull null
            val hrs = (v.fundingIntervalHours ?: 8).coerceAtLeast(1)
            bps * (8.0 / hrs.toDouble())
        }
        val fundingDispBps = if (normFundingBps.size >= 2) {
            normFundingBps.max() - normFundingBps.min()
        } else null

        val divergenceWarning = (priceDispBps != null && priceDispBps >= 18.0) ||
            (fundingDispBps != null && fundingDispBps >= 3.5)

        val divergenceNote = when {
            priceDispBps != null && priceDispBps >= 18.0 ->
                "CROSS_VENUE_DIVERGENCE: Borsa fiyat farkı ${"%.1f".format(priceDispBps)} bps"
            fundingDispBps != null && fundingDispBps >= 3.5 ->
                "CROSS_VENUE_DIVERGENCE: 8s eşdeğer funding farkı ${"%.2f".format(fundingDispBps)} bps"
            else -> null
        }

        val bestLiqVenue = venues
            .filter { it.quality >= 0.5 && it.spreadBps != null && (it.depthBidUsd ?: 0.0) > 0.0 }
            .minByOrNull { v ->
                val spreadPenalty = v.spreadBps ?: 50.0
                val depthBonus = ((v.depthBidUsd ?: 0.0) + (v.depthAskUsd ?: 0.0)) / 100_000.0
                spreadPenalty - depthBonus.coerceAtMost(2.5)
            }?.venue

        val activeNames = venues.filter { it.quality > 0.0 }.joinToString("/") { it.venue.code }
        val summary = buildString {
            append("Borsalar[${activeNames.ifBlank { "YOK" }}]")
            priceDispBps?.let { append(" · Fiyat farkı ${"%.1f".format(it)} bps") }
            fundingDispBps?.let { append(" · Funding Δ ${"%.2f".format(it)} bps/8s") }
            bestLiqVenue?.let { append(" · En iyi likidite: ${it.code}") }
            if (divergenceWarning && divergenceNote != null) {
                append(" · ⚠ $divergenceNote")
            }
        }

        val qualities = linkedMapOf<String, DataQuality>()
        qualities["VENUE_BINANCE"] = binanceQ
        qualities["VENUE_BYBIT"] = bybitQ
        qualities["VENUE_OKX"] = okxQ
        val crossQual = if (activeWithPrice.size >= 2) {
            DataQuality(
                layer = "CROSS_VENUE",
                source = activeNames,
                tsMs = nowMs,
                ageSec = 0L,
                staleAfterSec = 60L,
                fallbackUsed = false,
                quality = (activeWithPrice.size / 3.0).coerceIn(0.4, 1.0),
                lastSuccessTsMs = nowMs
            )
        } else {
            DataQuality(
                layer = "CROSS_VENUE",
                source = activeNames.ifBlank { "Tek Borsa" },
                tsMs = nowMs,
                ageSec = 60L,
                staleAfterSec = 60L,
                fallbackUsed = true,
                quality = if (activeWithPrice.isEmpty()) 0.0 else 0.45,
                lastSuccessTsMs = if (activeWithPrice.isEmpty()) null else nowMs
            )
        }
        qualities["CROSS_VENUE"] = crossQual

        CrossVenueContext(
            venues = venues,
            priceDispersionBps = priceDispBps,
            fundingDispersionBps = fundingDispBps,
            divergenceWarning = divergenceWarning,
            divergenceNote = divergenceNote,
            bestLiquidityVenue = bestLiqVenue,
            summaryText = summary
        ) to qualities
    }

    private fun buildVenueSnapshotFromPrimary(
        venue: ExchangeVenue,
        symbol: String,
        depth: OrderBookDepthSnapshot?,
        deriv: DerivativesSnapshot?,
        ticker: TickerSummary?,
        nowMs: Long
    ): VenueSnapshot {
        val alignedDepth = depth?.takeIf { it.venue == venue }
        val lastPx = ticker?.lastPrice ?: alignedDepth?.midPrice
        val q = when {
            alignedDepth != null && deriv != null -> 1.0
            lastPx != null && (alignedDepth != null || deriv != null) -> 0.8
            lastPx != null -> 0.65
            else -> 0.0
        }
        val venueSymbol = if (venue == ExchangeVenue.OKX) toOkxSwapInstId(symbol) else symbol
        return VenueSnapshot(
            venue = venue,
            venueSymbol = venueSymbol,
            lastPrice = lastPx,
            markPrice = deriv?.markPrice ?: lastPx,
            indexPrice = deriv?.indexPrice,
            spreadBps = alignedDepth?.spreadBps,
            depthBidUsd = alignedDepth?.depthBidUsd?.takeIf { it > 0.0 },
            depthAskUsd = alignedDepth?.depthAskUsd?.takeIf { it > 0.0 },
            fundingRate = deriv?.fundingRate,
            fundingBps = deriv?.fundingBps,
            fundingIntervalHours = deriv?.fundingIntervalHours ?: 8,
            openInterestUsd = deriv?.openInterest?.takeIf { it > 0.0 },
            quoteTurnover24h = ticker?.quoteVolume24h,
            sequenceHealthy = alignedDepth?.sequenceHealthy ?: false,
            dataAgeSec = alignedDepth?.let { max(0L, (nowMs - it.updatedAtMs) / 1000L) } ?: 0L,
            quality = q,
            note = "${venue.labelTr} (Ayrı defter & OI)"
        )
    }

    private fun fetchBinanceVenue(
        client: OkHttpClient,
        symbol: String,
        mirrors: List<String>
    ): Pair<VenueSnapshot, DataQuality> {
        val t = System.currentTimeMillis()
        var lastErr: Throwable? = null
        for (host in mirrors) {
            if (isHostCoolingDown(host)) continue
            try {
                val prem = fetchJson(client, "https://$host/fapi/v1/premiumIndex?symbol=$symbol")
                val markPx = prem.optString("markPrice", "").toDoubleOrNull()
                val indexPx = prem.optString("indexPrice", "").toDoubleOrNull()
                val fundingRate = prem.optString("lastFundingRate", "").toDoubleOrNull()

                var spreadBps: Double? = null
                var depthBidUsd: Double? = null
                var depthAskUsd: Double? = null
                var seqHealthy = false
                runCatching {
                    val ob = fetchJson(client, "https://$host/fapi/v1/depth?symbol=$symbol&limit=20")
                    val bids = ob.optJSONArray("bids") ?: JSONArray()
                    val asks = ob.optJSONArray("asks") ?: JSONArray()
                    val snap = BinanceFuturesApi.parseOrderBook(symbol, bids, asks, ob.optLong("lastUpdateId", 0L), true, t, ExchangeVenue.BINANCE)
                    if (snap != null) {
                        spreadBps = snap.spreadBps
                        depthBidUsd = snap.depthBidUsd
                        depthAskUsd = snap.depthAskUsd
                        seqHealthy = true
                    }
                }

                val oiUsd = runCatching {
                    val oi = fetchJson(client, "https://$host/fapi/v1/openInterest?symbol=$symbol")
                    val qty = oi.optString("openInterest", "").toDoubleOrNull()
                    if (qty != null && markPx != null) qty * markPx else null
                }.getOrNull()

                val snap = VenueSnapshot(
                    venue = ExchangeVenue.BINANCE,
                    venueSymbol = symbol,
                    lastPrice = markPx ?: indexPx,
                    markPrice = markPx,
                    indexPrice = indexPx,
                    spreadBps = spreadBps,
                    depthBidUsd = depthBidUsd,
                    depthAskUsd = depthAskUsd,
                    fundingRate = fundingRate,
                    fundingBps = fundingRate?.let { it * 10_000.0 },
                    fundingIntervalHours = 8,
                    openInterestUsd = oiUsd,
                    quoteTurnover24h = null,
                    sequenceHealthy = seqHealthy,
                    dataAgeSec = 0L,
                    quality = if (depthBidUsd != null && fundingRate != null) 1.0 else 0.72,
                    note = "Binance USDⓈ-M (Ayrı defter & OI)"
                )
                return snap to DataQuality("VENUE_BINANCE", "Binance USDⓈ-M", t, 0L, 45L, false, snap.quality, t)
            } catch (e: Throwable) {
                lastErr = e
            }
        }
        return emptyVenueSnapshot(ExchangeVenue.BINANCE, symbol, "Binance erişilemedi: ${lastErr?.message ?: "bekleme"}") to
            DataQuality("VENUE_BINANCE", "Binance USDⓈ-M", t, 999L, 45L, false, 0.0, null)
    }

    private fun fetchBybitVenue(client: OkHttpClient, symbol: String): Pair<VenueSnapshot, DataQuality> {
        val t = System.currentTimeMillis()
        if (isHostCoolingDown("api.bybit.com")) {
            return emptyVenueSnapshot(ExchangeVenue.BYBIT, symbol, "Bybit geçici bekleme (bölge/HTTP kısıtı)") to
                DataQuality("VENUE_BYBIT", "Bybit V5", t, 999L, 45L, false, 0.0, null)
        }
        return try {
            val tickerRoot = fetchJson(client, "https://api.bybit.com/v5/market/tickers?category=linear&symbol=$symbol")
            if (tickerRoot.optInt("retCode", -1) != 0) {
                throw IllegalStateException("Bybit retCode=${tickerRoot.optInt("retCode")}: ${tickerRoot.optString("retMsg")}")
            }
            val item = tickerRoot.optJSONObject("result")?.optJSONArray("list")?.optJSONObject(0)
                ?: throw IllegalStateException("Bybit sembol yok: $symbol")

            val lastPx = item.optString("lastPrice", "").toDoubleOrNull()
            val markPx = item.optString("markPrice", "").toDoubleOrNull() ?: lastPx
            val indexPx = item.optString("indexPrice", "").toDoubleOrNull()
            val bid1 = item.optString("bid1Price", "").toDoubleOrNull()
            val ask1 = item.optString("ask1Price", "").toDoubleOrNull()
            val fundingRate = item.optString("fundingRate", "").toDoubleOrNull()
            val oiUsd = item.optString("openInterestValue", "").toDoubleOrNull()
            val turnover = item.optString("turnover24h", "").toDoubleOrNull()
            val intervalHrs = item.optString("fundingIntervalHour", "").toIntOrNull() ?: 8

            var spreadBps = if (bid1 != null && ask1 != null && bid1 > 0.0 && ask1 > bid1) {
                val mid = (bid1 + ask1) * 0.5
                ((ask1 - bid1) / mid) * 10_000.0
            } else null
            var depthBidUsd: Double? = null
            var depthAskUsd: Double? = null
            var seqHealthy = false

            runCatching {
                val obRoot = fetchJson(client, "https://api.bybit.com/v5/market/orderbook?category=linear&symbol=$symbol&limit=25")
                if (obRoot.optInt("retCode", -1) == 0) {
                    val res = obRoot.getJSONObject("result")
                    val bids = res.optJSONArray("b") ?: JSONArray()
                    val asks = res.optJSONArray("a") ?: JSONArray()
                    seqHealthy = res.optLong("u", 0L) > 0L
                    val parsed = BinanceFuturesApi.parseOrderBook(symbol, bids, asks, res.optLong("u", 0L), seqHealthy, t, ExchangeVenue.BYBIT)
                    if (parsed != null) {
                        spreadBps = parsed.spreadBps
                        depthBidUsd = parsed.depthBidUsd
                        depthAskUsd = parsed.depthAskUsd
                    }
                }
            }

            val snap = VenueSnapshot(
                venue = ExchangeVenue.BYBIT,
                venueSymbol = symbol,
                lastPrice = lastPx,
                markPrice = markPx,
                indexPrice = indexPx,
                spreadBps = spreadBps,
                depthBidUsd = depthBidUsd,
                depthAskUsd = depthAskUsd,
                fundingRate = fundingRate,
                fundingBps = fundingRate?.let { it * 10_000.0 },
                fundingIntervalHours = intervalHrs,
                openInterestUsd = oiUsd,
                quoteTurnover24h = turnover,
                sequenceHealthy = seqHealthy,
                dataAgeSec = 0L,
                quality = if (depthBidUsd != null && fundingRate != null) 1.0 else 0.75,
                note = "Bybit V5 Linear (RPI/gizli emirler dahil değildir)"
            )
            snap to DataQuality("VENUE_BYBIT", "Bybit V5", t, 0L, 45L, false, snap.quality, t)
        } catch (err: Throwable) {
            emptyVenueSnapshot(ExchangeVenue.BYBIT, symbol, "Bybit veri alınamadı: ${err.message ?: "hata"}") to
                DataQuality("VENUE_BYBIT", "Bybit V5", t, 999L, 45L, false, 0.0, null)
        }
    }

    private fun fetchOkxVenue(client: OkHttpClient, symbol: String): Pair<VenueSnapshot, DataQuality> {
        val t = System.currentTimeMillis()
        val instId = toOkxSwapInstId(symbol)
        val idxId = toOkxIndexId(symbol)
        if (isHostCoolingDown("www.okx.com")) {
            return emptyVenueSnapshot(ExchangeVenue.OKX, instId, "OKX geçici bekleme (bölge/HTTP kısıtı)") to
                DataQuality("VENUE_OKX", "OKX SWAP", t, 999L, 45L, false, 0.0, null)
        }
        return try {
            val tickRoot = fetchJson(client, "https://www.okx.com/api/v5/market/ticker?instId=$instId")
            if (tickRoot.optString("code") != "0") {
                throw IllegalStateException("OKX code=${tickRoot.optString("code")}: ${tickRoot.optString("msg")}")
            }
            val tick = tickRoot.optJSONArray("data")?.optJSONObject(0)
                ?: throw IllegalStateException("OKX SWAP yok: $instId")

            val lastPx = tick.optString("last", "").toDoubleOrNull()
            val bid1 = tick.optString("bidPx", "").toDoubleOrNull()
            val ask1 = tick.optString("askPx", "").toDoubleOrNull()
            val volCcy24h = tick.optString("volCcy24h", "").toDoubleOrNull()
            val turnoverUsd = if (volCcy24h != null && lastPx != null) volCcy24h * lastPx else null

            val ctVal = fetchOkxCtVal(client, instId)

            val markPx = runCatching {
                val mr = fetchJson(client, "https://www.okx.com/api/v5/public/mark-price?instType=SWAP&instId=$instId")
                if (mr.optString("code") == "0") mr.optJSONArray("data")?.optJSONObject(0)?.optString("markPx", "")?.toDoubleOrNull() else null
            }.getOrNull() ?: lastPx

            val indexPx = runCatching {
                val ir = fetchJson(client, "https://www.okx.com/api/v5/market/index-tickers?instId=$idxId")
                if (ir.optString("code") == "0") ir.optJSONArray("data")?.optJSONObject(0)?.optString("idxPx", "")?.toDoubleOrNull() else null
            }.getOrNull()

            var fundingRate: Double? = null
            var fundingHrs = 8
            runCatching {
                val fr = fetchJson(client, "https://www.okx.com/api/v5/public/funding-rate?instId=$instId")
                if (fr.optString("code") == "0") {
                    val fo = fr.optJSONArray("data")?.optJSONObject(0)
                    fundingRate = fo?.optString("fundingRate", "")?.toDoubleOrNull()
                    val ft = fo?.optString("fundingTime", "")?.toLongOrNull()
                    val nft = fo?.optString("nextFundingTime", "")?.toLongOrNull()
                    if (ft != null && nft != null && nft > ft) {
                        val hrs = ((nft - ft) / 3_600_000L).toInt()
                        if (hrs in 1..24) fundingHrs = hrs
                    }
                }
            }

            val oiUsd = runCatching {
                val oir = fetchJson(client, "https://www.okx.com/api/v5/public/open-interest?instType=SWAP&instId=$instId")
                if (oir.optString("code") == "0") {
                    val oo = oir.optJSONArray("data")?.optJSONObject(0)
                    oo?.optString("oiUsd", "")?.toDoubleOrNull()
                        ?: oo?.optString("oiCcy", "")?.toDoubleOrNull()?.let { ccy -> (markPx ?: lastPx ?: 0.0) * ccy }
                } else null
            }.getOrNull()

            var spreadBps = if (bid1 != null && ask1 != null && bid1 > 0.0 && ask1 > bid1) {
                ((ask1 - bid1) / ((bid1 + ask1) * 0.5)) * 10_000.0
            } else null
            var depthBidUsd: Double? = null
            var depthAskUsd: Double? = null
            var seqHealthy = false

            // Only compute USD depth when real `ctVal` multiplier is available (never misstate contracts as coins!)
            if (ctVal != null && ctVal > 0.0) {
                runCatching {
                    val br = fetchJson(client, "https://www.okx.com/api/v5/market/books?instId=$instId&sz=20")
                    if (br.optString("code") == "0") {
                        val bo = br.optJSONArray("data")?.optJSONObject(0)
                        if (bo != null) {
                            val bids = bo.optJSONArray("bids") ?: JSONArray()
                            val asks = bo.optJSONArray("asks") ?: JSONArray()
                            seqHealthy = bo.optString("seqId", "0").toLongOrNull()?.let { it > 0L } ?: (bids.length() > 0)
                            val parsed = BinanceFuturesApi.parseOrderBook(
                                symbol = symbol,
                                bidsArr = bids,
                                asksArr = asks,
                                seqId = bo.optString("seqId", "0").toLongOrNull() ?: 0L,
                                sequenceHealthy = seqHealthy,
                                nowMs = t,
                                venue = ExchangeVenue.OKX,
                                qtyMultiplier = ctVal
                            )
                            if (parsed != null) {
                                spreadBps = parsed.spreadBps
                                depthBidUsd = parsed.depthBidUsd
                                depthAskUsd = parsed.depthAskUsd
                            }
                        }
                    }
                }
            }

            val snap = VenueSnapshot(
                venue = ExchangeVenue.OKX,
                venueSymbol = instId,
                lastPrice = lastPx,
                markPrice = markPx,
                indexPrice = indexPx,
                spreadBps = spreadBps,
                depthBidUsd = depthBidUsd,
                depthAskUsd = depthAskUsd,
                fundingRate = fundingRate,
                fundingBps = fundingRate?.let { it * 10_000.0 },
                fundingIntervalHours = fundingHrs,
                openInterestUsd = oiUsd,
                quoteTurnover24h = turnoverUsd,
                sequenceHealthy = seqHealthy,
                dataAgeSec = 0L,
                quality = if (depthBidUsd != null && fundingRate != null) 1.0 else 0.75,
                note = "OKX SWAP (ctVal=${ctVal ?: "?"} normalize edildi)"
            )
            snap to DataQuality("VENUE_OKX", "OKX SWAP", t, 0L, 45L, false, snap.quality, t)
        } catch (err: Throwable) {
            emptyVenueSnapshot(ExchangeVenue.OKX, instId, "OKX veri alınamadı: ${err.message ?: "hata"}") to
                DataQuality("VENUE_OKX", "OKX SWAP", t, 999L, 45L, false, 0.0, null)
        }
    }

    private fun emptyVenueSnapshot(venue: ExchangeVenue, venueSymbol: String, note: String) = VenueSnapshot(
        venue = venue,
        venueSymbol = venueSymbol,
        lastPrice = null,
        markPrice = null,
        indexPrice = null,
        spreadBps = null,
        depthBidUsd = null,
        depthAskUsd = null,
        fundingRate = null,
        fundingBps = null,
        fundingIntervalHours = null,
        openInterestUsd = null,
        quoteTurnover24h = null,
        sequenceHealthy = false,
        dataAgeSec = 999L,
        quality = 0.0,
        note = note
    )
}
