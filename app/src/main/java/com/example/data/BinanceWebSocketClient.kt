package com.example.data

import com.example.model.Candle
import com.example.model.ExchangeVenue
import com.example.model.LiquidationStats
import com.example.model.OrderBookDepthSnapshot
import com.example.model.Timeframe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min
import kotlin.math.sqrt

sealed class LiveWsEvent {
    data class CandleUpdate(val symbol: String, val tf: Timeframe, val candle: Candle, val venue: ExchangeVenue) : LiveWsEvent()
    data class DepthUpdate(val symbol: String, val snapshot: OrderBookDepthSnapshot) : LiveWsEvent()
    data class LiquidationUpdate(val symbol: String, val stats: LiquidationStats) : LiveWsEvent()
    data class ConnectionStatus(val connected: Boolean, val note: String) : LiveWsEvent()
}

class BinanceWebSocketClient(
    private val client: OkHttpClient,
    private val api: BinanceFuturesApi,
    private val scope: CoroutineScope
) {
    private var webSocket: WebSocket? = null
    private var activeSymbol: String = ""
    private var activeTf: Timeframe = Timeframe.H1
    private var activeVenue: ExchangeVenue = ExchangeVenue.BINANCE
    private var isSpotFallback: Boolean = false
    private var lastIntraBarEmitMs: Long = 0L
    private var lastDepthEmitMs: Long = 0L
    private var lastSeqU: Long = 0L
    private var resyncJob: Job? = null
    private var reconnectJob: Job? = null
    private var pingJob: Job? = null
    private var isStopped = false
    private var retryCount = 0
    private val connGen = AtomicInteger(0)

    private data class LiqEvent(val tsMs: Long, val isLongLiq: Boolean, val usd: Double)
    private val liqWindow = ArrayDeque<LiqEvent>()
    private val rateHistory = ArrayDeque<Double>()

    private val _events = MutableSharedFlow<LiveWsEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<LiveWsEvent> = _events.asSharedFlow()

    fun connect(
        symbol: String,
        tf: Timeframe,
        venue: ExchangeVenue = ExchangeVenue.BINANCE,
        spotFallback: Boolean = false
    ) {
        isStopped = false
        val sameStream = activeSymbol == symbol && activeTf == tf && activeVenue == venue && isSpotFallback == spotFallback
        if (sameStream && webSocket != null) return
        activeSymbol = symbol
        activeTf = tf
        activeVenue = venue
        isSpotFallback = spotFallback
        lastSeqU = 0L
        retryCount = 0
        openSocket()
    }

    fun disconnect() {
        isStopped = true
        connGen.incrementAndGet()
        reconnectJob?.cancel()
        resyncJob?.cancel()
        pingJob?.cancel()
        webSocket?.close(1000, "Client disconnect")
        webSocket = null
    }

    private fun openSocket() {
        val gen = connGen.incrementAndGet()
        reconnectJob?.cancel()
        pingJob?.cancel()
        webSocket?.cancel()

        val symbol = activeSymbol
        val tf = activeTf
        val venue = activeVenue
        val spot = isSpotFallback
        if (symbol.isBlank()) return

        val url = when {
            spot -> {
                val s = symbol.lowercase()
                "wss://data-stream.binance.vision/stream?streams=${s}@kline_${tf.apiCode}"
            }
            venue == ExchangeVenue.BINANCE -> {
                val s = symbol.lowercase()
                val streams = "${s}@kline_${tf.apiCode}/${s}@depth20@500ms/${s}@forceOrder"
                "wss://fstream.binance.com/stream?streams=$streams"
            }
            venue == ExchangeVenue.OKX -> "wss://ws.okx.com:8443/ws/v5/public"
            venue == ExchangeVenue.BYBIT -> "wss://stream.bybit.com/v5/public/linear"
            else -> "wss://fstream.binance.com/stream"
        }

        val req = Request.Builder().url(url).build()
        webSocket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (gen != connGen.get() || isStopped) return
                retryCount = 0
                val label = when {
                    spot -> "Canlı WS · Vision Spot"
                    else -> "Canlı WS · ${venue.code}"
                }
                _events.tryEmit(LiveWsEvent.ConnectionStatus(true, label))

                if (venue == ExchangeVenue.OKX && !spot) {
                    val instId = MultiVenueApi.toOkxSwapInstId(symbol)
                    val okxBar = toOkxBar(tf)
                    val sub = JSONObject().apply {
                        put("op", "subscribe")
                        put("args", JSONArray().apply {
                            put(JSONObject().put("channel", "candle$okxBar").put("instId", instId))
                            put(JSONObject().put("channel", "books5").put("instId", instId))
                        })
                    }
                    webSocket.send(sub.toString())
                    startHeartbeat(gen, webSocket, "ping")
                } else if (venue == ExchangeVenue.BYBIT && !spot) {
                    val bybitBar = toBybitBar(tf)
                    val sub = JSONObject().apply {
                        put("op", "subscribe")
                        put("args", JSONArray().apply {
                            put("kline.$bybitBar.$symbol")
                            put("orderbook.50.$symbol")
                        })
                    }
                    webSocket.send(sub.toString())
                    startHeartbeat(gen, webSocket, """{"op":"ping"}""")
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (gen != connGen.get() || isStopped) return
                if (text == "pong") return
                when {
                    spot || venue == ExchangeVenue.BINANCE -> handleBinanceMessage(text, symbol, tf, venue)
                    venue == ExchangeVenue.OKX -> handleOkxMessage(text, symbol, tf)
                    venue == ExchangeVenue.BYBIT -> handleBybitMessage(text, symbol, tf)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (gen != connGen.get() || isStopped) return
                pingJob?.cancel()
                val code = response?.code
                val note = when {
                    code == 451 || code == 403 -> "WS erişim kısıtlı (HTTP $code) · REST aktif"
                    else -> "WS yeniden bağlanıyor · REST aktif"
                }
                _events.tryEmit(LiveWsEvent.ConnectionStatus(false, note))
                scheduleReconnect(gen, slowBackoff = code == 451 || code == 403)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (gen != connGen.get() || isStopped) return
                pingJob?.cancel()
                _events.tryEmit(LiveWsEvent.ConnectionStatus(false, "WS kapandı · REST aktif"))
                scheduleReconnect(gen, slowBackoff = false)
            }
        })
    }

    private fun startHeartbeat(gen: Int, socket: WebSocket, payload: String) {
        pingJob?.cancel()
        pingJob = scope.launch(Dispatchers.IO) {
            while (gen == connGen.get() && !isStopped) {
                delay(20_000L)
                if (gen != connGen.get() || isStopped) break
                runCatching { socket.send(payload) }
            }
        }
    }

    private fun scheduleReconnect(gen: Int, slowBackoff: Boolean) {
        if (isStopped || gen != connGen.get()) return
        reconnectJob?.cancel()
        retryCount++
        val baseMs = if (slowBackoff) 15_000L else 3_000L
        val delayMs = min(baseMs * retryCount.coerceAtMost(4), 45_000L)
        reconnectJob = scope.launch(Dispatchers.IO) {
            delay(delayMs)
            if (!isStopped && gen == connGen.get()) openSocket()
        }
    }

    private fun handleBinanceMessage(raw: String, symbol: String, tf: Timeframe, venue: ExchangeVenue) {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val stream = root.optString("stream", "")
        val data = root.optJSONObject("data") ?: return
        val nowMs = System.currentTimeMillis()

        when {
            stream.contains("@kline_") -> {
                val k = data.optJSONObject("k") ?: return
                val isClosed = k.optBoolean("x", false)
                if (!isClosed && nowMs - lastIntraBarEmitMs < 120L) return
                lastIntraBarEmitMs = nowMs

                val takerBuy = k.optString("V", "").toDoubleOrNull()
                val candle = Candle(
                    time = k.optLong("t", 0L) / 1000L,
                    open = k.optString("o", "0").toDoubleOrNull() ?: return,
                    high = k.optString("h", "0").toDoubleOrNull() ?: return,
                    low = k.optString("l", "0").toDoubleOrNull() ?: return,
                    close = k.optString("c", "0").toDoubleOrNull() ?: return,
                    volume = k.optString("v", "0").toDoubleOrNull() ?: 0.0,
                    quoteVolume = k.optString("q", "0").toDoubleOrNull() ?: 0.0,
                    takerBuyBaseVolume = takerBuy,
                    hasRealTakerFlow = takerBuy != null && takerBuy.isFinite(),
                    isClosed = isClosed
                )
                if (candle.time > 0L && candle.close > 0.0) {
                    _events.tryEmit(LiveWsEvent.CandleUpdate(symbol, tf, candle, venue))
                }
            }

            stream.contains("@depth") -> {
                if (nowMs - lastDepthEmitMs < 400L) return
                lastDepthEmitMs = nowMs
                val u = data.optLong("u", 0L)
                val pu = data.optLong("pu", 0L)
                val seqHealthy = lastSeqU == 0L || pu == lastSeqU || pu == 0L
                lastSeqU = u

                val bids = data.optJSONArray("b") ?: data.optJSONArray("bids") ?: return
                val asks = data.optJSONArray("a") ?: data.optJSONArray("asks") ?: return
                val snap = BinanceFuturesApi.parseOrderBook(symbol, bids, asks, u, seqHealthy, nowMs, ExchangeVenue.BINANCE)
                if (snap != null) {
                    _events.tryEmit(LiveWsEvent.DepthUpdate(symbol, snap))
                }
                if (!seqHealthy && resyncJob?.isActive != true) {
                    resyncJob = scope.launch(Dispatchers.IO) {
                        runCatching { api.fetchOrderBookSnapshot(symbol, ExchangeVenue.BINANCE, forceExactVenue = true) }
                            .getOrNull()?.first?.let {
                                lastSeqU = it.sequenceId
                                _events.tryEmit(LiveWsEvent.DepthUpdate(symbol, it))
                            }
                    }
                }
            }

            stream.contains("@forceOrder") -> {
                val o = data.optJSONObject("o") ?: return
                val ap = o.optString("ap", "0").toDoubleOrNull() ?: 0.0
                val p = o.optString("p", "0").toDoubleOrNull() ?: 0.0
                val z = o.optString("z", "0").toDoubleOrNull() ?: 0.0
                val q = o.optString("q", "0").toDoubleOrNull() ?: 0.0
                val px = if (ap > 0.0) ap else p
                val qty = if (z > 0.0) z else q
                val usd = px * qty
                if (usd <= 0.0) return

                val isLongLiq = o.optString("S", "SELL").equals("SELL", ignoreCase = true)
                synchronized(liqWindow) {
                    liqWindow.addLast(LiqEvent(nowMs, isLongLiq, usd))
                    while (liqWindow.isNotEmpty() && nowMs - liqWindow.first().tsMs > 300_000L) {
                        liqWindow.removeFirst()
                    }
                    val long1m = liqWindow.filter { it.isLongLiq && nowMs - it.tsMs <= 60_000L }.sumOf { it.usd }
                    val short1m = liqWindow.filter { !it.isLongLiq && nowMs - it.tsMs <= 60_000L }.sumOf { it.usd }
                    val long5m = liqWindow.filter { it.isLongLiq }.sumOf { it.usd }
                    val short5m = liqWindow.filter { !it.isLongLiq }.sumOf { it.usd }

                    val rate1m = long1m + short1m
                    rateHistory.addLast(rate1m)
                    if (rateHistory.size > 40) rateHistory.removeFirst()
                    val rateZ = if (rateHistory.size >= 5) {
                        val mean = rateHistory.average()
                        val sd = sqrt(rateHistory.sumOf { (it - mean) * (it - mean) } / rateHistory.size)
                        if (sd > 1e-6) (rate1m - mean) / sd else 0.0
                    } else 0.0

                    _events.tryEmit(
                        LiveWsEvent.LiquidationUpdate(
                            symbol,
                            LiquidationStats(
                                liqLongUsd1m = long1m,
                                liqShortUsd1m = short1m,
                                liqLongUsd5m = long5m,
                                liqShortUsd5m = short5m,
                                forceOrderRateZ = rateZ,
                                isLowerBound = true
                            )
                        )
                    )
                }
            }
        }
    }

    private fun handleOkxMessage(raw: String, symbol: String, tf: Timeframe) {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val arg = root.optJSONObject("arg") ?: return
        val channel = arg.optString("channel", "")
        val data = root.optJSONArray("data") ?: return
        if (data.length() == 0) return
        val nowMs = System.currentTimeMillis()

        when {
            channel.startsWith("candle") -> {
                val row = data.optJSONArray(0) ?: return
                if (row.length() < 6) return
                val isClosed = if (row.length() >= 9) row.optString(8) == "1" else false
                if (!isClosed && nowMs - lastIntraBarEmitMs < 150L) return
                lastIntraBarEmitMs = nowMs

                val startMs = row.optString(0).toLongOrNull() ?: return
                val open = row.optString(1).toDoubleOrNull() ?: return
                val high = row.optString(2).toDoubleOrNull() ?: return
                val low = row.optString(3).toDoubleOrNull() ?: return
                val close = row.optString(4).toDoubleOrNull() ?: return
                val volBase = row.optString(6, "").toDoubleOrNull() ?: row.optString(5, "0").toDoubleOrNull() ?: 0.0
                val quoteVol = row.optString(7, "").toDoubleOrNull() ?: (volBase * close)

                _events.tryEmit(
                    LiveWsEvent.CandleUpdate(
                        symbol,
                        tf,
                        Candle(
                            time = startMs / 1000L,
                            open = open,
                            high = high,
                            low = low,
                            close = close,
                            volume = volBase,
                            quoteVolume = quoteVol,
                            takerBuyBaseVolume = null,
                            hasRealTakerFlow = false,
                            isClosed = isClosed
                        ),
                        ExchangeVenue.OKX
                    )
                )
            }

            channel == "books5" -> {
                if (nowMs - lastDepthEmitMs < 450L) return
                lastDepthEmitMs = nowMs
                val bo = data.optJSONObject(0) ?: return
                val instId = MultiVenueApi.toOkxSwapInstId(symbol)
                val ctVal = MultiVenueApi.cachedOkxCtVal(instId) ?: return
                val bids = bo.optJSONArray("bids") ?: return
                val asks = bo.optJSONArray("asks") ?: return
                val seqId = bo.optString("seqId", "0").toLongOrNull() ?: 0L
                val snap = BinanceFuturesApi.parseOrderBook(
                    symbol = symbol,
                    bidsArr = bids,
                    asksArr = asks,
                    seqId = seqId,
                    sequenceHealthy = seqId > 0L || bids.length() > 0,
                    nowMs = nowMs,
                    venue = ExchangeVenue.OKX,
                    qtyMultiplier = ctVal,
                    limitationNote = "OKX SWAP canlı WS books5 (ctVal=$ctVal normalize edildi)"
                )
                if (snap != null) {
                    _events.tryEmit(LiveWsEvent.DepthUpdate(symbol, snap))
                }
            }
        }
    }

    private fun handleBybitMessage(raw: String, symbol: String, tf: Timeframe) {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val topic = root.optString("topic", "")
        val nowMs = System.currentTimeMillis()

        when {
            topic.startsWith("kline.") -> {
                val dataArr = root.optJSONArray("data") ?: return
                val k = dataArr.optJSONObject(0) ?: return
                val isClosed = k.optBoolean("confirm", false)
                if (!isClosed && nowMs - lastIntraBarEmitMs < 150L) return
                lastIntraBarEmitMs = nowMs

                val startMs = k.optLong("start", 0L)
                val open = k.optString("open").toDoubleOrNull() ?: return
                val high = k.optString("high").toDoubleOrNull() ?: return
                val low = k.optString("low").toDoubleOrNull() ?: return
                val close = k.optString("close").toDoubleOrNull() ?: return
                val vol = k.optString("volume", "0").toDoubleOrNull() ?: 0.0
                val turnover = k.optString("turnover", "0").toDoubleOrNull() ?: (vol * close)
                if (startMs <= 0L) return

                _events.tryEmit(
                    LiveWsEvent.CandleUpdate(
                        symbol,
                        tf,
                        Candle(
                            time = startMs / 1000L,
                            open = open,
                            high = high,
                            low = low,
                            close = close,
                            volume = vol,
                            quoteVolume = turnover,
                            takerBuyBaseVolume = null,
                            hasRealTakerFlow = false,
                            isClosed = isClosed
                        ),
                        ExchangeVenue.BYBIT
                    )
                )
            }

            topic.startsWith("orderbook.") -> {
                // Only replace full book on snapshot messages (avoid corrupting book with partial delta!)
                if (root.optString("type") != "snapshot") return
                if (nowMs - lastDepthEmitMs < 450L) return
                lastDepthEmitMs = nowMs
                val data = root.optJSONObject("data") ?: return
                val bids = data.optJSONArray("b") ?: return
                val asks = data.optJSONArray("a") ?: return
                val seqId = data.optLong("u", 0L)
                val snap = BinanceFuturesApi.parseOrderBook(
                    symbol = symbol,
                    bidsArr = bids,
                    asksArr = asks,
                    seqId = seqId,
                    sequenceHealthy = seqId > 0L,
                    nowMs = nowMs,
                    venue = ExchangeVenue.BYBIT,
                    limitationNote = "Bybit V5 Linear canlı WS snapshot (RPI/gizli emirler dahil değildir)"
                )
                if (snap != null) {
                    _events.tryEmit(LiveWsEvent.DepthUpdate(symbol, snap))
                }
            }
        }
    }

    private fun toOkxBar(tf: Timeframe): String = when (tf) {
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

    private fun toBybitBar(tf: Timeframe): String = when (tf) {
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
}
