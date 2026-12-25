package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.agent.AgentToolbox
import com.example.ai.AgentChatMessage
import com.example.ai.AiBriefingState
import com.example.ai.AiTradingAgent
import com.example.data.AgentLedgerStore
import com.example.data.BinanceFuturesApi
import com.example.data.BinanceWebSocketClient
import com.example.data.LiveWsEvent
import com.example.data.SettingsDataStore
import com.example.engine.NexusDecisionEngine
import com.example.engine.PositionGuardian
import com.example.engine.RiskEvaluation
import com.example.engine.RiskGovernor
import com.example.model.ActivePosition
import com.example.model.AgentOperatingMode
import com.example.model.Candle
import com.example.model.ChartPreset
import com.example.model.EngineSnapshot
import com.example.model.ExchangeVenue
import com.example.model.FormationPattern
import com.example.model.GeminiConnectionStatus
import com.example.model.JournalEntry
import com.example.model.JournalOutcome
import com.example.model.LiquidationStats
import com.example.model.MarketBundle
import com.example.model.MarketStatePacket
import com.example.model.OverlayLayer
import com.example.model.ParameterRegistry
import com.example.model.PerformanceSummary
import com.example.model.PositionAdvice
import com.example.model.RiskSettings
import com.example.model.ScannerHit
import com.example.model.SignalDirection
import com.example.model.SubPanelType
import com.example.model.TickerSummary
import com.example.model.Timeframe
import com.example.model.TradeCall
import com.example.model.TradeHorizon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max

enum class WorkspaceTab(val titleTr: String) {
    AGENT("Ajan"),
    POSITIONS("Pozisyon"),
    CHART("Grafik"),
    SCANNER("Tarayıcı"),
    PERFORMANCE("Perf."),
    SETTINGS("Ayarlar")
}

data class NexusUiState(
    val activeTab: WorkspaceTab = WorkspaceTab.AGENT,
    val symbol: String = "BTCUSDT",
    val timeframe: Timeframe = Timeframe.H1,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingHistory: Boolean = false,
    val errorMessage: String? = null,
    val wsConnected: Boolean = false,
    val wsStatusText: String = "Bağlanıyor…",
    val bundle: MarketBundle? = null,
    val snapshot: EngineSnapshot? = null,
    val tradeCall: TradeCall? = null,
    val marketPacket: MarketStatePacket? = null,
    val riskEvaluation: RiskEvaluation? = null,
    val activeOverlays: Set<OverlayLayer> = OverlayLayer.entries.filter { it.defaultEnabled }.toSet(),
    val activePreset: ChartPreset = ChartPreset.CLEAN,
    val savedOverlaysBeforeClean: Set<OverlayLayer>? = null,
    val savedSubPanel1BeforeClean: SubPanelType? = null,
    val savedSubPanel2BeforeClean: SubPanelType? = null,
    val subPanel1: SubPanelType? = null,
    val subPanel2: SubPanelType? = null,
    val params: ParameterRegistry = ParameterRegistry(),
    val topTickers: List<TickerSummary> = emptyList(),
    val scannerHits: List<ScannerHit> = emptyList(),
    val isScanningUniverse: Boolean = false,
    val scanScannedCount: Int = 0,
    val scanTotalCount: Int = 0,
    val aiBriefing: AiBriefingState = AiBriefingState.Idle,
    val geminiStatus: GeminiConnectionStatus = GeminiConnectionStatus(false, "gemini-4-hydrogen", false, null, "Kontrol ediliyor…"),
    val isTestingGemini: Boolean = false,
    val chatMessages: List<AgentChatMessage> = emptyList(),
    val isAgentStreaming: Boolean = false,
    val openPositions: List<ActivePosition> = emptyList(),
    val positionAdvices: Map<String, PositionAdvice> = emptyMap(),
    val journal: List<JournalEntry> = emptyList(),
    val performanceSummary: PerformanceSummary = AgentToolbox.computePerformanceSummary(emptyList(), 10_000.0, 0),
    val riskSettings: RiskSettings = RiskSettings(),
    val skippedCallIds: Set<String> = emptySet(),
    val selectedFormation: FormationPattern? = null,
    val showLayerSheet: Boolean = false,
    val showSymbolSheet: Boolean = false,
    val showWhySheet: Boolean = false,
    val showEntrySheet: Boolean = false,
    val killSwitchBanner: String? = null,
    val chartStartIdx: Int = 0,
    val chartEndIdx: Int = 120,
    val crosshairIdx: Int? = null
)

class NexusViewModel(application: Application) : AndroidViewModel(application) {
    private val api = BinanceFuturesApi()
    private val aiAgent = AiTradingAgent()
    private val wsClient = BinanceWebSocketClient(api.okHttpClient, api, viewModelScope)
    private val settings = SettingsDataStore(application.applicationContext)
    private val ledgerStore = AgentLedgerStore(application.applicationContext)

    private val _uiState = MutableStateFlow(NexusUiState(geminiStatus = aiAgent.currentStatusSnapshot()))
    val uiState: StateFlow<NexusUiState> = _uiState.asStateFlow()

    private val snapshotCache = LinkedHashMap<String, Pair<MarketBundle, EngineSnapshot>>(16)

    private var loadJob: Job? = null
    private var pollingJob: Job? = null
    private var aiJob: Job? = null
    private var chatJob: Job? = null
    private var scanJob: Job? = null
    private var latestLiqStats = LiquidationStats()

    init {
        observeWebSocket()
        viewModelScope.launch {
            val prefs = settings.preferencesFlow.first()
            val ledger = ledgerStore.ledgerFlow.first()
            _uiState.update {
                it.copy(
                    symbol = prefs.symbol,
                    timeframe = prefs.timeframe,
                    activeOverlays = prefs.activeOverlays,
                    subPanel1 = prefs.subPanel1,
                    subPanel2 = prefs.subPanel2,
                    activePreset = if (prefs.activeOverlays.isEmpty() && prefs.subPanel1 == null && prefs.subPanel2 == null) {
                        ChartPreset.CLEAN
                    } else ChartPreset.AI_SADE,
                    params = it.params.copy(supertrendAdaptiveMult = prefs.adaptiveSupertrend),
                    openPositions = ledger.positions,
                    journal = ledger.journal,
                    riskSettings = ledger.riskSettings,
                    performanceSummary = AgentToolbox.computePerformanceSummary(
                        ledger.journal,
                        ledger.riskSettings.capitalUsd,
                        0
                    ),
                    geminiStatus = aiAgent.currentStatusSnapshot()
                )
            }
            if (aiAgent.isAiConfigured()) {
                launch { testGeminiConnection() }
            }
            loadMarket(prefs.symbol, prefs.timeframe)
            loadTopTickers()
        }
    }

    private fun observeWebSocket() {
        viewModelScope.launch {
            wsClient.events.collect { ev ->
                when (ev) {
                    is LiveWsEvent.ConnectionStatus -> {
                        _uiState.update { it.copy(wsConnected = ev.connected, wsStatusText = ev.note) }
                    }
                    is LiveWsEvent.CandleUpdate -> {
                        handleLiveCandle(ev.symbol, ev.tf, ev.candle, ev.venue)
                    }
                    is LiveWsEvent.DepthUpdate -> {
                        val cur = _uiState.value.bundle ?: return@collect
                        if (cur.symbol == ev.symbol && cur.venue == ev.snapshot.venue) {
                            _uiState.update { it.copy(bundle = cur.copy(depth = ev.snapshot)) }
                        }
                    }
                    is LiveWsEvent.LiquidationUpdate -> {
                        latestLiqStats = ev.stats
                        val cur = _uiState.value.bundle ?: return@collect
                        if (cur.symbol == ev.symbol) {
                            _uiState.update { it.copy(bundle = cur.copy(liquidations = ev.stats)) }
                        }
                    }
                }
            }
        }
    }

    private fun handleLiveCandle(symbol: String, tf: Timeframe, liveCandle: Candle, venue: ExchangeVenue) {
        val state = _uiState.value
        val curBundle = state.bundle ?: return
        if (curBundle.symbol != symbol || curBundle.tf != tf || curBundle.venue != venue) return
        if (liveCandle.time <= 0L || liveCandle.close <= 0.0 || !liveCandle.close.isFinite() || liveCandle.high < liveCandle.low) return

        val list = curBundle.ltfCandles.toMutableList()
        if (list.isEmpty()) return
        val last = list.last()
        var closedNewBar = false

        when {
            liveCandle.time == last.time -> {
                closedNewBar = !last.isClosed && liveCandle.isClosed
                list[list.lastIndex] = liveCandle
            }
            liveCandle.time > last.time -> {
                if (!last.isClosed) {
                    list[list.lastIndex] = last.copy(isClosed = true)
                }
                list.add(liveCandle)
                closedNewBar = true
            }
            else -> return
        }

        val updatedTicker = curBundle.ticker?.copy(lastPrice = liveCandle.close)
        val closedCount = list.count { it.isClosed }
        val updatedBundle = curBundle.copy(
            ltfCandles = list,
            ticker = updatedTicker,
            closedLtfBarCount = closedCount,
            insufficientHistory500 = closedCount < 500
        )

        if (closedNewBar) {
            viewModelScope.launch(Dispatchers.Default) {
                val snap = NexusDecisionEngine.evaluate(updatedBundle, state.params)
                snapshotCache[snap.cacheKey] = updatedBundle to snap

                // Increment barsHeld for matching open positions on closed bar
                val updatedPositions = state.openPositions.map { pos ->
                    if (pos.symbol == symbol && snap.signal.closedBarTime > pos.lastEvaluatedBarTime) {
                        pos.copy(barsHeld = pos.barsHeld + 1, lastEvaluatedBarTime = snap.signal.closedBarTime)
                    } else pos
                }
                if (updatedPositions != state.openPositions) {
                    ledgerStore.savePositions(updatedPositions)
                }

                val built = buildAgentLayer(updatedBundle, snap, updatedPositions, state.journal, state.riskSettings)
                _uiState.update { s ->
                    val total = updatedBundle.ltfCandles.size
                    val span = (s.chartEndIdx - s.chartStartIdx).coerceIn(30, 220)
                    val atRightEdge = s.chartEndIdx >= total - 3
                    s.copy(
                        bundle = updatedBundle,
                        snapshot = snap,
                        openPositions = updatedPositions,
                        tradeCall = built.tradeCall,
                        marketPacket = built.packet,
                        riskEvaluation = built.riskEval,
                        positionAdvices = built.advices,
                        performanceSummary = built.perf,
                        chartEndIdx = if (atRightEdge) total else s.chartEndIdx,
                        chartStartIdx = if (atRightEdge) (total - span).coerceAtLeast(0) else s.chartStartIdx
                    )
                }
            }
        } else {
            // Tick-level: update live price + Position Guardian safety check only (§4.1 & §6)
            val advices = evaluateAllPositions(state.openPositions, updatedBundle, state.snapshot)
            _uiState.update { it.copy(bundle = updatedBundle, positionAdvices = advices) }
        }
    }

    private data class BuiltAgentBundle(
        val tradeCall: TradeCall,
        val packet: MarketStatePacket,
        val riskEval: RiskEvaluation,
        val advices: Map<String, PositionAdvice>,
        val perf: PerformanceSummary
    )

    private fun buildAgentLayer(
        bundle: MarketBundle,
        snapshot: EngineSnapshot,
        positions: List<ActivePosition>,
        journal: List<JournalEntry>,
        riskSettings: RiskSettings
    ): BuiltAgentBundle {
        val riskEval = RiskGovernor.evaluate(bundle, snapshot, riskSettings, positions, journal)
        val (tradeCall, packet) = AgentToolbox.assembleTradeCall(
            bundle = bundle,
            snapshot = snapshot,
            params = _uiState.value.params,
            settings = riskSettings,
            openPositions = positions,
            journal = journal,
            aiOnline = aiAgent.currentStatusSnapshot().isOnline || aiAgent.isAiConfigured()
        )
        val advices = evaluateAllPositions(positions, bundle, snapshot)
        val perf = AgentToolbox.computePerformanceSummary(journal, riskSettings.capitalUsd, tradeCall.flipRate24h)
        return BuiltAgentBundle(tradeCall, packet, riskEval, advices, perf)
    }

    private fun evaluateAllPositions(
        positions: List<ActivePosition>,
        bundle: MarketBundle?,
        snapshot: EngineSnapshot?
    ): Map<String, PositionAdvice> {
        if (positions.isEmpty()) return emptyMap()
        val tickerMap = _uiState.value.topTickers.associateBy { it.symbol }
        return positions.associate { pos ->
            val px = when {
                bundle != null && bundle.symbol == pos.symbol ->
                    bundle.ticker?.lastPrice ?: bundle.ltfCandles.lastOrNull()?.close ?: pos.entryPrice
                else -> tickerMap[pos.symbol]?.lastPrice ?: pos.entryPrice
            }
            pos.id to PositionGuardian.evaluate(pos, px, bundle, snapshot)
        }
    }

    fun selectTab(tab: WorkspaceTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun selectSymbol(symbol: String) {
        _uiState.update {
            it.copy(
                symbol = symbol,
                showSymbolSheet = false,
                selectedFormation = null,
                crosshairIdx = null
            )
        }
        viewModelScope.launch { settings.setSymbol(symbol) }
        loadMarket(symbol, _uiState.value.timeframe)
    }

    fun selectTimeframe(tf: Timeframe) {
        _uiState.update {
            it.copy(
                timeframe = tf,
                selectedFormation = null,
                crosshairIdx = null
            )
        }
        viewModelScope.launch { settings.setTimeframe(tf) }
        loadMarket(_uiState.value.symbol, tf)
    }

    fun refreshNow() {
        loadMarket(_uiState.value.symbol, _uiState.value.timeframe, isManualRefresh = true, forceMacroRefresh = true)
        loadTopTickers()
    }

    fun loadMarket(
        symbol: String,
        tf: Timeframe,
        isManualRefresh: Boolean = false,
        forceMacroRefresh: Boolean = false
    ) {
        loadJob?.cancel()
        pollingJob?.cancel()
        latestLiqStats = LiquidationStats()

        val expectedKey = NexusDecisionEngine.buildCacheKey(symbol, tf, _uiState.value.params)
        val cached = if (!isManualRefresh) snapshotCache[expectedKey] else null
        if (cached != null) {
            val total = cached.first.ltfCandles.size
            val stateNow = _uiState.value
            val built = buildAgentLayer(cached.first, cached.second, stateNow.openPositions, stateNow.journal, stateNow.riskSettings)
            _uiState.update {
                it.copy(
                    bundle = cached.first,
                    snapshot = cached.second,
                    tradeCall = built.tradeCall,
                    marketPacket = built.packet,
                    riskEvaluation = built.riskEval,
                    positionAdvices = built.advices,
                    performanceSummary = built.perf,
                    isLoading = false,
                    isRefreshing = true,
                    chartStartIdx = (total - 110).coerceAtLeast(0),
                    chartEndIdx = total,
                    errorMessage = null
                )
            }
        }

        loadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = !isManualRefresh && cached == null,
                    isRefreshing = isManualRefresh || cached != null,
                    errorMessage = null
                )
            }
            try {
                if (forceMacroRefresh) {
                    api.clearHostCooldowns()
                    api.fetchMacroSnapshot(forceRefresh = true)
                }
                val bundle = api.loadFullMarketBundle(symbol, tf, latestLiqStats, _uiState.value.riskSettings.preferredVenue)
                val isSpotFallback = bundle.primarySource.contains("Vision Spot", ignoreCase = true)
                val isGateFallback = bundle.primarySource.contains("Gate.io", ignoreCase = true)
                if (!isGateFallback) {
                    wsClient.connect(symbol, tf, venue = bundle.venue, spotFallback = isSpotFallback)
                } else {
                    wsClient.disconnect()
                    _uiState.update { it.copy(wsConnected = false, wsStatusText = "REST · Gate.io Yedek") }
                }

                val snap = withContext(Dispatchers.Default) {
                    NexusDecisionEngine.evaluate(bundle, _uiState.value.params)
                }
                snapshotCache[snap.cacheKey] = bundle to snap
                val stateNow = _uiState.value
                val built = withContext(Dispatchers.Default) {
                    buildAgentLayer(bundle, snap, stateNow.openPositions, stateNow.journal, stateNow.riskSettings)
                }
                val total = bundle.ltfCandles.size
                val start = (total - 110).coerceAtLeast(0)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        bundle = bundle,
                        snapshot = snap,
                        tradeCall = built.tradeCall,
                        marketPacket = built.packet,
                        riskEvaluation = built.riskEval,
                        positionAdvices = built.advices,
                        performanceSummary = built.perf,
                        chartStartIdx = start,
                        chartEndIdx = total,
                        crosshairIdx = null,
                        errorMessage = null
                    )
                }
                triggerAiBriefing(bundle, snap, built.tradeCall, built.packet, built.riskEval, forceRefresh = isManualRefresh)
                startRestFallbackPolling(symbol, tf, bundle.venue, bundle.primarySource)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = t.message ?: "Piyasa verisi yüklenemedi"
                    )
                }
            }
        }
    }

    fun testGeminiConnection() {
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingGemini = true) }
            val status = aiAgent.verifyConnection()
            _uiState.update {
                it.copy(
                    isTestingGemini = false,
                    geminiStatus = status,
                    tradeCall = it.tradeCall?.copy(aiOnline = status.isOnline)
                )
            }
        }
    }

    fun refreshAiBriefing() {
        val state = _uiState.value
        val b = state.bundle ?: return
        val s = state.snapshot ?: return
        val tc = state.tradeCall ?: return
        val pkt = state.marketPacket ?: return
        val re = state.riskEvaluation ?: return
        triggerAiBriefing(b, s, tc, pkt, re, forceRefresh = true)
    }

    private fun triggerAiBriefing(
        bundle: MarketBundle,
        snapshot: EngineSnapshot,
        tradeCall: TradeCall,
        packet: MarketStatePacket,
        riskEval: RiskEvaluation,
        forceRefresh: Boolean = false
    ) {
        aiJob?.cancel()
        aiJob = viewModelScope.launch {
            _uiState.update { it.copy(aiBriefing = AiBriefingState.Loading) }
            val result = aiAgent.generateStructuredBriefing(
                bundle = bundle,
                snapshot = snapshot,
                tradeCall = tradeCall,
                packet = packet,
                riskEval = riskEval,
                scannerHits = _uiState.value.scannerHits,
                forceRefresh = forceRefresh
            )
            _uiState.update { s ->
                val updatedCall = when (result) {
                    is AiBriefingState.Ready -> s.tradeCall?.copy(
                        reasons = result.result.reasons,
                        risks = result.result.risks,
                        aiOnline = true,
                        aiApproved = result.result.verdictAction == "ONAYLA",
                        validatorNote = result.result.validatorNote
                    )
                    else -> s.tradeCall
                }
                s.copy(
                    aiBriefing = result,
                    tradeCall = updatedCall,
                    geminiStatus = aiAgent.currentStatusSnapshot()
                )
            }
        }
    }

    fun sendAgentChat(prompt: String) {
        val clean = prompt.trim()
        if (clean.isEmpty()) return
        val state = _uiState.value
        val packet = state.marketPacket ?: return
        val tradeCall = state.tradeCall ?: return

        chatJob?.cancel()
        val userMsg = AgentChatMessage(id = System.nanoTime(), isUser = true, text = clean)
        val botId = System.nanoTime() + 1L
        val botPlaceholder = AgentChatMessage(id = botId, isUser = false, text = "", isStreaming = true)

        _uiState.update {
            it.copy(
                chatMessages = it.chatMessages + userMsg + botPlaceholder,
                isAgentStreaming = true
            )
        }

        chatJob = viewModelScope.launch {
            aiAgent.streamAgentReply(
                userPrompt = clean,
                history = state.chatMessages,
                packet = packet,
                tradeCall = tradeCall,
                openPositions = state.openPositions,
                positionAdvices = state.positionAdvices,
                scannerHits = state.scannerHits
            )
                .catch { e ->
                    _uiState.update { s ->
                        s.copy(
                            isAgentStreaming = false,
                            chatMessages = s.chatMessages.map { m ->
                                if (m.id == botId) m.copy(text = "Hata: ${e.message ?: "AI yanıtı alınamadı"}", isStreaming = false) else m
                            }
                        )
                    }
                }
                .collect { accumulated ->
                    _uiState.update { s ->
                        s.copy(
                            chatMessages = s.chatMessages.map { m ->
                                if (m.id == botId) m.copy(text = accumulated, isStreaming = true) else m
                            }
                        )
                    }
                }
            _uiState.update { s ->
                s.copy(
                    isAgentStreaming = false,
                    geminiStatus = aiAgent.currentStatusSnapshot(),
                    chatMessages = s.chatMessages.map { m ->
                        if (m.id == botId) m.copy(isStreaming = false) else m
                    }
                )
            }
        }
    }

    fun clearAgentChat() {
        chatJob?.cancel()
        _uiState.update { it.copy(chatMessages = emptyList(), isAgentStreaming = false) }
    }

    // §6 "İŞLEMİ ALDIM" flow — user manually enters position tracking (MANUAL_UNVERIFIED)
    fun enterPosition(
        side: SignalDirection,
        entryPrice: Double,
        quantityUsd: Double,
        leverage: Int,
        stopLoss: Double,
        venue: ExchangeVenue = _uiState.value.riskSettings.preferredVenue
    ) {
        val state = _uiState.value
        val tc = state.tradeCall
        val sym = tc?.symbol ?: state.symbol
        val tf = state.timeframe
        val safeSide = if (side == SignalDirection.YOK) SignalDirection.AL else side
        val safeLev = leverage.coerceIn(1, 10)
        val riskDist = max(abs(entryPrice - stopLoss), entryPrice * 0.004)
        val tp1 = tc?.targets?.getOrNull(0)?.price
            ?: if (safeSide == SignalDirection.AL) entryPrice + riskDist * 1.4 else entryPrice - riskDist * 1.4
        val tp2 = tc?.targets?.getOrNull(1)?.price
            ?: if (safeSide == SignalDirection.AL) entryPrice + riskDist * 2.2 else entryPrice - riskDist * 2.2
        val tp3 = tc?.targets?.getOrNull(2)?.price
            ?: if (safeSide == SignalDirection.AL) entryPrice + riskDist * 3.2 else entryPrice - riskDist * 3.2
        val liqFrac = (1.0 / safeLev.toDouble() - 0.0062).coerceIn(0.02, 0.95)
        val liqPx = if (safeSide == SignalDirection.AL) entryPrice * (1.0 - liqFrac) else entryPrice * (1.0 + liqFrac)

        val newPos = ActivePosition(
            id = "${sym}_${System.currentTimeMillis()}",
            tradeCallId = tc?.id ?: "${sym}_manual",
            symbol = sym,
            timeframe = tf,
            side = safeSide,
            mode = state.riskSettings.operatingMode,
            horizon = tc?.mode ?: TradeHorizon.SCALP,
            entryPrice = entryPrice,
            quantityUsd = quantityUsd.coerceAtLeast(10.0),
            leverage = safeLev,
            stopLoss = stopLoss,
            initialStopLoss = stopLoss,
            tp1 = tp1,
            tp2 = tp2,
            tp3 = tp3,
            liqPrice = liqPx,
            openedAtMs = System.currentTimeMillis(),
            lastEvaluatedBarTime = state.snapshot?.signal?.closedBarTime ?: 0L,
            playbookId = tc?.playbookId ?: "P1",
            inputHash = tc?.inputHash ?: "",
            venue = venue,
            verificationStatus = "MANUAL_UNVERIFIED",
            alertsPaused = false,
            entryPriceBasis = "USER_REPORTED"
        )

        val updated = state.openPositions + newPos
        val advices = evaluateAllPositions(updated, state.bundle, state.snapshot)
        _uiState.update {
            it.copy(
                openPositions = updated,
                positionAdvices = advices,
                showEntrySheet = false,
                activeTab = WorkspaceTab.POSITIONS
            )
        }
        viewModelScope.launch { ledgerStore.savePositions(updated) }
    }

    fun skipCurrentCall() {
        val id = _uiState.value.tradeCall?.id ?: return
        _uiState.update { it.copy(skippedCallIds = it.skippedCallIds + id) }
    }

    fun applyGuardianStop(positionId: String, newStop: Double) {
        val updated = _uiState.value.openPositions.map { pos ->
            if (pos.id == positionId) pos.copy(stopLoss = newStop) else pos
        }
        val advices = evaluateAllPositions(updated, _uiState.value.bundle, _uiState.value.snapshot)
        _uiState.update { it.copy(openPositions = updated, positionAdvices = advices) }
        viewModelScope.launch { ledgerStore.savePositions(updated) }
    }

    fun togglePositionAlertsPaused(positionId: String) {
        val updated = _uiState.value.openPositions.map { pos ->
            if (pos.id == positionId) pos.copy(alertsPaused = !pos.alertsPaused) else pos
        }
        val advices = evaluateAllPositions(updated, _uiState.value.bundle, _uiState.value.snapshot)
        _uiState.update { it.copy(openPositions = updated, positionAdvices = advices) }
        viewModelScope.launch { ledgerStore.savePositions(updated) }
    }

    fun partialClosePosition(positionId: String, closePct: Int) {
        val state = _uiState.value
        val pos = state.openPositions.firstOrNull { it.id == positionId } ?: return
        val px = currentPriceFor(pos.symbol, pos.entryPrice)
        val frac = (closePct.coerceIn(10, 90) / 100.0)
        val realized = computeRealized(pos, px, frac)

        val journalEntry = JournalEntry(
            id = "${pos.id}_partial_${System.currentTimeMillis()}",
            tradeCallId = pos.tradeCallId,
            symbol = pos.symbol,
            side = pos.side,
            mode = pos.mode,
            horizon = pos.horizon,
            playbookId = pos.playbookId,
            strategyVersion = "nexus_quant_v4",
            configHash = state.tradeCall?.configHash ?: "",
            inputHash = pos.inputHash,
            entryPrice = pos.entryPrice,
            exitPrice = px,
            stopPrice = pos.stopLoss,
            outcome = JournalOutcome.TIME,
            realizedR = realized.first,
            realizedUsd = realized.second,
            scoreAtEntry = state.tradeCall?.smoothedScore ?: 70,
            openedAtMs = pos.openedAtMs,
            closedAtMs = System.currentTimeMillis()
        )
        val remainingQty = (pos.quantityUsd * (1.0 - frac)).coerceAtLeast(10.0)
        val updatedPositions = state.openPositions.map {
            if (it.id == positionId) {
                it.copy(
                    quantityUsd = remainingQty,
                    partialClosedPct = (it.partialClosedPct + closePct).coerceAtMost(95)
                )
            } else it
        }
        val updatedJournal = state.journal + journalEntry
        val advices = evaluateAllPositions(updatedPositions, state.bundle, state.snapshot)
        val perf = AgentToolbox.computePerformanceSummary(updatedJournal, state.riskSettings.capitalUsd, state.tradeCall?.flipRate24h ?: 0)
        _uiState.update {
            it.copy(
                openPositions = updatedPositions,
                positionAdvices = advices,
                journal = updatedJournal,
                performanceSummary = perf
            )
        }
        viewModelScope.launch {
            ledgerStore.savePositions(updatedPositions)
            ledgerStore.saveJournal(updatedJournal)
        }
    }

    fun closePosition(positionId: String, outcome: JournalOutcome = JournalOutcome.MANUAL) {
        val state = _uiState.value
        val pos = state.openPositions.firstOrNull { it.id == positionId } ?: return
        val px = currentPriceFor(pos.symbol, pos.entryPrice)
        val realized = computeRealized(pos, px, 1.0)
        val autoOutcome = when {
            outcome != JournalOutcome.MANUAL -> outcome
            realized.first >= 0.8 -> JournalOutcome.TP
            realized.first <= -0.8 -> JournalOutcome.SL
            else -> JournalOutcome.MANUAL
        }

        val entry = JournalEntry(
            id = "${pos.id}_close_${System.currentTimeMillis()}",
            tradeCallId = pos.tradeCallId,
            symbol = pos.symbol,
            side = pos.side,
            mode = pos.mode,
            horizon = pos.horizon,
            playbookId = pos.playbookId,
            strategyVersion = "nexus_quant_v4",
            configHash = state.tradeCall?.configHash ?: "",
            inputHash = pos.inputHash,
            entryPrice = pos.entryPrice,
            exitPrice = px,
            stopPrice = pos.stopLoss,
            outcome = autoOutcome,
            realizedR = realized.first,
            realizedUsd = realized.second,
            scoreAtEntry = state.tradeCall?.smoothedScore ?: 70,
            openedAtMs = pos.openedAtMs,
            closedAtMs = System.currentTimeMillis()
        )
        val updatedPositions = state.openPositions.filterNot { it.id == positionId }
        val updatedJournal = state.journal + entry
        val advices = evaluateAllPositions(updatedPositions, state.bundle, state.snapshot)
        val perf = AgentToolbox.computePerformanceSummary(updatedJournal, state.riskSettings.capitalUsd, state.tradeCall?.flipRate24h ?: 0)
        _uiState.update {
            it.copy(
                openPositions = updatedPositions,
                positionAdvices = advices,
                journal = updatedJournal,
                performanceSummary = perf
            )
        }
        viewModelScope.launch {
            ledgerStore.savePositions(updatedPositions)
            ledgerStore.saveJournal(updatedJournal)
        }
    }

    // §9 Kill Switch: cancels active executions, closes all paper/simulated positions, returns to ADVISOR
    fun triggerKillSwitch() {
        val state = _uiState.value
        val now = System.currentTimeMillis()
        val closedEntries = state.openPositions.map { pos ->
            val px = currentPriceFor(pos.symbol, pos.entryPrice)
            val realized = computeRealized(pos, px, 1.0)
            JournalEntry(
                id = "${pos.id}_kill_$now",
                tradeCallId = pos.tradeCallId,
                symbol = pos.symbol,
                side = pos.side,
                mode = pos.mode,
                horizon = pos.horizon,
                playbookId = pos.playbookId,
                strategyVersion = "nexus_quant_v4",
                configHash = state.tradeCall?.configHash ?: "",
                inputHash = pos.inputHash,
                entryPrice = pos.entryPrice,
                exitPrice = px,
                stopPrice = pos.stopLoss,
                outcome = JournalOutcome.MANUAL,
                realizedR = realized.first,
                realizedUsd = realized.second,
                scoreAtEntry = state.tradeCall?.smoothedScore ?: 70,
                openedAtMs = pos.openedAtMs,
                closedAtMs = now
            )
        }
        val nextSettings = state.riskSettings.copy(operatingMode = AgentOperatingMode.ADVISOR)
        val nextJournal = state.journal + closedEntries
        val perf = AgentToolbox.computePerformanceSummary(nextJournal, nextSettings.capitalUsd, state.tradeCall?.flipRate24h ?: 0)
        _uiState.update {
            it.copy(
                openPositions = emptyList(),
                positionAdvices = emptyMap(),
                journal = nextJournal,
                riskSettings = nextSettings,
                performanceSummary = perf,
                killSwitchBanner = "KILL SWITCH TETİKLENDİ · Tüm açık pozisyonlar kapatıldı ve mod DANIŞMAN'a alındı."
            )
        }
        viewModelScope.launch {
            ledgerStore.savePositions(emptyList())
            ledgerStore.saveJournal(nextJournal)
            ledgerStore.saveRiskSettings(nextSettings)
        }
    }

    fun dismissKillSwitchBanner() {
        _uiState.update { it.copy(killSwitchBanner = null) }
    }

    fun updateRiskSettings(capitalUsd: Double, riskPct: Double, dailyLossPct: Double) {
        val next = _uiState.value.riskSettings.copy(
            capitalUsd = capitalUsd.coerceIn(100.0, 10_000_000.0),
            riskPerTradePct = riskPct.coerceIn(0.25, 1.0),
            dailyLossLimitPct = dailyLossPct.coerceIn(1.0, 10.0)
        )
        applyUpdatedRiskSettings(next)
    }

    fun setOperatingMode(mode: AgentOperatingMode) {
        if (mode == AgentOperatingMode.SEMI_AUTO || mode == AgentOperatingMode.AUTO) {
            val lockedSettings = _uiState.value.riskSettings.copy(operatingMode = AgentOperatingMode.ADVISOR)
            applyUpdatedRiskSettings(lockedSettings)
            _uiState.update {
                it.copy(killSwitchBanner = "İlk sürüm profilinde canlı otomatik emir yetkisi kilitlidir; mod DANIŞMAN (ADVISOR) olarak korundu.")
            }
            return
        }
        val next = _uiState.value.riskSettings.copy(operatingMode = mode)
        applyUpdatedRiskSettings(next)
    }

    fun setPreferredVenue(venue: ExchangeVenue) {
        val next = _uiState.value.riskSettings.copy(preferredVenue = venue)
        applyUpdatedRiskSettings(next)
        loadMarket(_uiState.value.symbol, _uiState.value.timeframe, isManualRefresh = true)
    }

    private fun applyUpdatedRiskSettings(next: RiskSettings) {
        val state = _uiState.value
        val b = state.bundle
        val s = state.snapshot
        if (b != null && s != null) {
            val built = buildAgentLayer(b, s, state.openPositions, state.journal, next)
            _uiState.update {
                it.copy(
                    riskSettings = next,
                    tradeCall = built.tradeCall,
                    marketPacket = built.packet,
                    riskEvaluation = built.riskEval,
                    performanceSummary = built.perf
                )
            }
        } else {
            _uiState.update { it.copy(riskSettings = next) }
        }
        viewModelScope.launch { ledgerStore.saveRiskSettings(next) }
    }

    private fun currentPriceFor(symbol: String, fallback: Double): Double {
        val state = _uiState.value
        if (state.bundle?.symbol == symbol) {
            return state.bundle.ticker?.lastPrice ?: state.bundle.ltfCandles.lastOrNull()?.close ?: fallback
        }
        return state.topTickers.firstOrNull { it.symbol == symbol }?.lastPrice ?: fallback
    }

    private fun computeRealized(pos: ActivePosition, exitPx: Double, fraction: Double): Pair<Double, Double> {
        val isLong = pos.side == SignalDirection.AL
        val riskDist = max(abs(pos.entryPrice - pos.initialStopLoss), pos.entryPrice * 0.002)
        val delta = if (isLong) exitPx - pos.entryPrice else pos.entryPrice - exitPx
        val feeUsd = pos.quantityUsd * fraction * 0.0011
        val grossUsd = pos.quantityUsd * fraction * (delta / max(pos.entryPrice, 1e-9))
        val netUsd = grossUsd - feeUsd
        val r = (delta / riskDist) - 0.04
        return r to netUsd
    }

    private fun startRestFallbackPolling(symbol: String, tf: Timeframe, venue: ExchangeVenue, primarySource: String) {
        pollingJob = viewModelScope.launch {
            while (true) {
                delay(5_000L)
                if (!_uiState.value.wsConnected) {
                    runCatching {
                        val res = api.fetchRecentCandlesForBundle(
                            symbol = symbol,
                            tf = tf,
                            venue = venue,
                            primarySource = primarySource,
                            limit = 5
                        )
                        res?.candles?.lastOrNull()?.let { handleLiveCandle(symbol, tf, it, res.venue) }
                    }
                }
            }
        }
    }

    fun loadMoreHistory() {
        val state = _uiState.value
        val curBundle = state.bundle ?: return
        if (state.isLoadingHistory || curBundle.ltfCandles.isEmpty()) return
        val firstTimeMs = curBundle.ltfCandles.first().time * 1000L - 1L

        _uiState.update { it.copy(isLoadingHistory = true) }
        viewModelScope.launch {
            try {
                val res = api.fetchKlinesWithVenue(
                    symbol = curBundle.symbol,
                    tf = curBundle.tf,
                    limit = 200,
                    endTimeMs = firstTimeMs,
                    preferredVenue = curBundle.venue,
                    forceExactVenue = true
                )
                val merged = BinanceFuturesApi.normalizeCandles(res.candles + curBundle.ltfCandles, curBundle.tf)
                val addedCount = (merged.size - curBundle.ltfCandles.size).coerceAtLeast(0)
                if (addedCount > 0) {
                    val closedCount = merged.count { it.isClosed }
                    val updatedBundle = curBundle.copy(
                        ltfCandles = merged,
                        closedLtfBarCount = closedCount,
                        insufficientHistory500 = closedCount < 500
                    )
                    val snap = withContext(Dispatchers.Default) {
                        NexusDecisionEngine.evaluate(updatedBundle, state.params)
                    }
                    _uiState.update {
                        it.copy(
                            isLoadingHistory = false,
                            bundle = updatedBundle,
                            snapshot = snap,
                            chartStartIdx = it.chartStartIdx + addedCount,
                            chartEndIdx = it.chartEndIdx + addedCount
                        )
                    }
                } else {
                    _uiState.update { it.copy(isLoadingHistory = false) }
                }
            } catch (_: Throwable) {
                _uiState.update { it.copy(isLoadingHistory = false) }
            }
        }
    }

    fun loadTopTickers() {
        viewModelScope.launch {
            val list = api.fetchTopTickers(200, _uiState.value.riskSettings.preferredVenue)
            if (list.isNotEmpty()) {
                _uiState.update { it.copy(topTickers = list) }
                if (_uiState.value.scannerHits.isEmpty() && !_uiState.value.isScanningUniverse) {
                    scanFuturesUniverse(maxSymbols = 40)
                }
            }
        }
    }

    fun scanFuturesUniverse(maxSymbols: Int = 200) {
        val currentTickers = _uiState.value.topTickers
        val tf = _uiState.value.timeframe
        val params = _uiState.value.params
        if (currentTickers.isEmpty()) return

        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            val targets = currentTickers.take(maxSymbols)
            _uiState.update {
                it.copy(
                    isScanningUniverse = true,
                    scanScannedCount = 0,
                    scanTotalCount = targets.size
                )
            }
            val semaphore = Semaphore(8)
            val hits = java.util.Collections.synchronizedList(mutableListOf<ScannerHit>())
            val chunkSize = 20
            var completed = 0

            for (chunk in targets.chunked(chunkSize)) {
                coroutineScope {
                    chunk.map { ticker ->
                        async(Dispatchers.IO) {
                            semaphore.withPermit {
                                runCatching {
                                    val (candles, _) = api.fetchKlines(
                                        symbol = ticker.symbol,
                                        tf = tf,
                                        limit = 160,
                                        preferredVenue = _uiState.value.riskSettings.preferredVenue
                                    )
                                    val hit = NexusDecisionEngine.quickScan(ticker, tf, candles, params)
                                    if (hit != null) hits.add(hit)
                                }
                            }
                        }
                    }.awaitAll()
                }
                completed += chunk.size
                val sortedSnapshot = hits.toList().sortedWith(
                    compareByDescending<ScannerHit> { it.botState.isActionable }
                        .thenByDescending { it.score }
                        .thenByDescending { it.quoteVolume24h }
                )
                _uiState.update {
                    it.copy(
                        scannerHits = sortedSnapshot,
                        scanScannedCount = completed
                    )
                }
            }
            _uiState.update { it.copy(isScanningUniverse = false) }
        }
    }

    // "Temizle" (Clean Chart) toggle + quick presets (§11.4)
    fun toggleCleanChart() {
        val state = _uiState.value
        if (state.activePreset == ChartPreset.CLEAN) {
            val restoredOverlays = state.savedOverlaysBeforeClean
                ?: setOf(
                    OverlayLayer.COMBO_SIGNALS,
                    OverlayLayer.TRADE_PLAN_LINES,
                    OverlayLayer.FORMATIONS,
                    OverlayLayer.SR_MEMORY
                )
            val restoredSp1 = state.savedSubPanel1BeforeClean ?: SubPanelType.NQ_REVERSAL_MATRIX
            val restoredSp2 = state.savedSubPanel2BeforeClean
            _uiState.update {
                it.copy(
                    activePreset = ChartPreset.AI_SADE,
                    activeOverlays = restoredOverlays,
                    subPanel1 = restoredSp1,
                    subPanel2 = restoredSp2,
                    savedOverlaysBeforeClean = null,
                    savedSubPanel1BeforeClean = null,
                    savedSubPanel2BeforeClean = null
                )
            }
            viewModelScope.launch {
                settings.setOverlays(restoredOverlays)
                settings.setSubPanel1(restoredSp1)
                settings.setSubPanel2(restoredSp2)
            }
        } else {
            val prevOverlays = state.activeOverlays
            val prevSp1 = state.subPanel1
            val prevSp2 = state.subPanel2
            val cleanOverlays = emptySet<OverlayLayer>()
            _uiState.update {
                it.copy(
                    activePreset = ChartPreset.CLEAN,
                    savedOverlaysBeforeClean = prevOverlays,
                    savedSubPanel1BeforeClean = prevSp1,
                    savedSubPanel2BeforeClean = prevSp2,
                    activeOverlays = cleanOverlays,
                    subPanel1 = null,
                    subPanel2 = null,
                    crosshairIdx = null,
                    selectedFormation = null
                )
            }
            viewModelScope.launch {
                settings.setOverlays(cleanOverlays)
                settings.setSubPanel1(null)
                settings.setSubPanel2(null)
            }
        }
    }

    fun applyChartPreset(preset: ChartPreset) {
        if (preset == ChartPreset.CLEAN) {
            if (_uiState.value.activePreset != ChartPreset.CLEAN) toggleCleanChart()
            return
        }
        val nextOverlays = when (preset) {
            ChartPreset.CLEAN -> emptySet()
            ChartPreset.AI_SADE -> setOf(
                OverlayLayer.APEX_CONFLUENCE,
                OverlayLayer.COMBO_SIGNALS,
                OverlayLayer.TRADE_PLAN_LINES,
                OverlayLayer.FORMATIONS,
                OverlayLayer.SR_MEMORY
            )
            ChartPreset.SCALP -> setOf(
                OverlayLayer.DUAL_ALPHA_TREND,
                OverlayLayer.LIQUIDITY_VWAP_CLOUD,
                OverlayLayer.COMBO_SIGNALS,
                OverlayLayer.TRADE_PLAN_LINES,
                OverlayLayer.EMA_SET
            )
            ChartPreset.SWING -> setOf(
                OverlayLayer.APEX_CONFLUENCE,
                OverlayLayer.KALMAN_RIBBON,
                OverlayLayer.COMBO_SIGNALS,
                OverlayLayer.TRADE_PLAN_LINES,
                OverlayLayer.FORMATIONS,
                OverlayLayer.SR_MEMORY,
                OverlayLayer.AUTO_FIB
            )
            ChartPreset.STRUCTURE -> setOf(
                OverlayLayer.COMBO_SIGNALS,
                OverlayLayer.TRADE_PLAN_LINES,
                OverlayLayer.FORMATIONS,
                OverlayLayer.SR_MEMORY,
                OverlayLayer.OB_FVG,
                OverlayLayer.AUTO_FIB,
                OverlayLayer.NQ_STRUCTURE_ATLAS
            )
            ChartPreset.TREND -> setOf(
                OverlayLayer.APEX_CONFLUENCE,
                OverlayLayer.DUAL_ALPHA_TREND,
                OverlayLayer.COMBO_SIGNALS,
                OverlayLayer.TRADE_PLAN_LINES,
                OverlayLayer.SUPERTREND,
                OverlayLayer.ICHIMOKU_KUMO
            )
            ChartPreset.FULL -> setOf(
                OverlayLayer.APEX_CONFLUENCE,
                OverlayLayer.LIQUIDITY_VWAP_CLOUD,
                OverlayLayer.DUAL_ALPHA_TREND,
                OverlayLayer.KALMAN_RIBBON,
                OverlayLayer.NQ_KERNEL_FUSION_PRO,
                OverlayLayer.COMBO_SIGNALS,
                OverlayLayer.TRADE_PLAN_LINES,
                OverlayLayer.FORMATIONS,
                OverlayLayer.SR_MEMORY,
                OverlayLayer.AUTO_FIB,
                OverlayLayer.AUTO_TRENDLINES
            )
        }
        val sp1 = when (preset) {
            ChartPreset.AI_SADE -> SubPanelType.NEXUS_TRIPLE_CONFLUENCE
            ChartPreset.SCALP -> SubPanelType.VFLOW_OSCILLATOR
            ChartPreset.SWING -> SubPanelType.SMART_SQUEEZE_RSI
            ChartPreset.TREND -> SubPanelType.NEXUS_TRIPLE_CONFLUENCE
            ChartPreset.FULL -> SubPanelType.NEXUS_TRIPLE_CONFLUENCE
            else -> _uiState.value.subPanel1 ?: SubPanelType.NEXUS_TRIPLE_CONFLUENCE
        }
        val sp2 = when (preset) {
            ChartPreset.FULL -> SubPanelType.SMART_SQUEEZE_RSI
            ChartPreset.SCALP -> SubPanelType.OBV_CVD
            else -> null
        }
        _uiState.update {
            it.copy(
                activePreset = preset,
                activeOverlays = nextOverlays,
                subPanel1 = sp1,
                subPanel2 = sp2,
                savedOverlaysBeforeClean = null
            )
        }
        viewModelScope.launch {
            settings.setOverlays(nextOverlays)
            settings.setSubPanel1(sp1)
            settings.setSubPanel2(sp2)
        }
    }

    fun resetChartZoom() {
        val total = _uiState.value.bundle?.ltfCandles?.size ?: return
        _uiState.update {
            it.copy(
                chartStartIdx = (total - 110).coerceAtLeast(0),
                chartEndIdx = total,
                crosshairIdx = null
            )
        }
    }

    fun toggleOverlay(layer: OverlayLayer) {
        val cur = _uiState.value
        val next = cur.activeOverlays.toMutableSet()
        if (layer in next) next.remove(layer) else next.add(layer)
        _uiState.update {
            it.copy(
                activeOverlays = next,
                activePreset = when {
                    next.isEmpty() && it.subPanel1 == null && it.subPanel2 == null -> ChartPreset.CLEAN
                    it.activePreset == ChartPreset.CLEAN -> ChartPreset.AI_SADE
                    else -> it.activePreset
                }
            )
        }
        viewModelScope.launch { settings.setOverlays(next) }
    }

    /** Binance-style 1-tap sub-panel toggle across Slot 1 and Slot 2. */
    fun toggleSubPanelQuick(panel: SubPanelType) {
        val cur = _uiState.value
        var next1 = cur.subPanel1
        var next2 = cur.subPanel2
        when {
            next1 == panel -> next1 = null
            next2 == panel -> next2 = null
            next1 == null -> next1 = panel
            next2 == null -> next2 = panel
            else -> next2 = panel
        }
        _uiState.update {
            it.copy(
                subPanel1 = next1,
                subPanel2 = next2,
                activePreset = when {
                    it.activeOverlays.isEmpty() && next1 == null && next2 == null -> ChartPreset.CLEAN
                    it.activePreset == ChartPreset.CLEAN -> ChartPreset.AI_SADE
                    else -> it.activePreset
                }
            )
        }
        viewModelScope.launch {
            settings.setSubPanel1(next1)
            settings.setSubPanel2(next2)
        }
    }

    fun setSubPanel1(panel: SubPanelType?) {
        _uiState.update { it.copy(subPanel1 = panel) }
        viewModelScope.launch { settings.setSubPanel1(panel) }
    }

    fun setSubPanel2(panel: SubPanelType?) {
        _uiState.update { it.copy(subPanel2 = panel) }
        viewModelScope.launch { settings.setSubPanel2(panel) }
    }

    fun toggleAdaptiveSupertrend() {
        val nextParams = _uiState.value.params.copy(supertrendAdaptiveMult = !_uiState.value.params.supertrendAdaptiveMult)
        _uiState.update { it.copy(params = nextParams) }
        viewModelScope.launch { settings.setAdaptiveSupertrend(nextParams.supertrendAdaptiveMult) }
        val bundle = _uiState.value.bundle ?: return
        viewModelScope.launch(Dispatchers.Default) {
            val snap = NexusDecisionEngine.evaluate(bundle, nextParams)
            snapshotCache[snap.cacheKey] = bundle to snap
            val state = _uiState.value
            val built = buildAgentLayer(bundle, snap, state.openPositions, state.journal, state.riskSettings)
            _uiState.update {
                it.copy(
                    snapshot = snap,
                    tradeCall = built.tradeCall,
                    marketPacket = built.packet,
                    riskEvaluation = built.riskEval,
                    positionAdvices = built.advices,
                    performanceSummary = built.perf
                )
            }
        }
    }

    fun updateChartRange(startIdx: Int, endIdx: Int) {
        val total = _uiState.value.bundle?.ltfCandles?.size ?: return
        val span = (endIdx - startIdx).coerceIn(24, minOf(260, total.coerceAtLeast(24)))
        val safeStart = startIdx.coerceIn(0, (total - span).coerceAtLeast(0))
        val safeEnd = (safeStart + span).coerceAtMost(total)
        _uiState.update { it.copy(chartStartIdx = safeStart, chartEndIdx = safeEnd) }
        if (safeStart < 12) {
            loadMoreHistory()
        }
    }

    fun setCrosshair(idx: Int?) {
        _uiState.update { it.copy(crosshairIdx = idx) }
    }

    fun setSelectedFormation(pattern: FormationPattern?) {
        _uiState.update { it.copy(selectedFormation = pattern) }
    }

    fun setShowLayerSheet(show: Boolean) {
        _uiState.update { it.copy(showLayerSheet = show) }
    }

    fun setShowSymbolSheet(show: Boolean) {
        _uiState.update { it.copy(showSymbolSheet = show) }
    }

    fun setShowWhySheet(show: Boolean) {
        _uiState.update { it.copy(showWhySheet = show) }
    }

    fun setShowEntrySheet(show: Boolean) {
        _uiState.update { it.copy(showEntrySheet = show) }
    }

    override fun onCleared() {
        super.onCleared()
        wsClient.disconnect()
        pollingJob?.cancel()
        scanJob?.cancel()
        aiJob?.cancel()
        chatJob?.cancel()
    }
}
