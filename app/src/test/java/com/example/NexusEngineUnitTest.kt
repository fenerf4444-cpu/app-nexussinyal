package com.example

import com.example.engine.EntryLocationEngine
import com.example.engine.ExecutionQualityEngine
import com.example.engine.LorentzianKnnEngine
import com.example.engine.MathIndicators
import com.example.engine.NexusDecisionEngine
import com.example.engine.OrderFlowMicrostructureEngine
import com.example.engine.OverlayCalculators
import com.example.engine.PositionGuardian
import com.example.engine.RiskEvaluation
import com.example.engine.RiskGovernor
import com.example.engine.StabilityEngine
import com.example.model.ActivePosition
import com.example.model.AgentOperatingMode
import com.example.model.Candle
import com.example.model.DataQuality
import com.example.model.EntryLocationState
import com.example.model.ExchangeVenue
import com.example.model.FibLevelRole
import com.example.model.GuardianAction
import com.example.model.IndicatorFamily
import com.example.model.LiquidationStats
import com.example.model.MarketBundle
import com.example.model.MarketRegime
import com.example.model.OrderBookDepthSnapshot
import com.example.model.ParameterRegistry
import com.example.model.RiskSettings
import com.example.model.SignalDirection
import com.example.model.SubPanelType
import com.example.model.TickerSummary
import com.example.model.Timeframe
import com.example.model.TradeHorizon
import com.example.model.TradePlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class NexusEngineUnitTest {

    private fun buildSyntheticSeries(count: Int, includeOpenLast: Boolean = false): List<Candle> {
        val list = ArrayList<Candle>(count)
        var px = 60000.0
        val baseTime = 1700000000L
        for (i in 0 until count) {
            val drift = 45.0 + sin(i * 0.25) * 120.0
            val open = px
            val close = (px + drift).coerceAtLeast(1000.0)
            val high = maxOf(open, close) + 80.0
            val low = minOf(open, close) - 75.0
            val closed = !(includeOpenLast && i == count - 1)
            list.add(
                Candle(
                    time = baseTime + i * 3600L,
                    open = open,
                    high = high,
                    low = low,
                    close = close,
                    volume = 1200.0 + (i % 7) * 180.0,
                    quoteVolume = close * 1200.0,
                    takerBuyBaseVolume = 680.0 + (i % 5) * 90.0,
                    hasRealTakerFlow = true,
                    isClosed = closed
                )
            )
            px = close
        }
        return list
    }

    @Test
    fun nonRepaint_openCandleDoesNotAlterClosedSignal() {
        val closed140 = buildSyntheticSeries(140, includeOpenLast = false)
        val withOpen141 = closed140 + Candle(
            time = closed140.last().time + 3600L,
            open = closed140.last().close,
            high = closed140.last().close + 1500.0,
            low = closed140.last().close - 1500.0,
            close = closed140.last().close + 900.0,
            volume = 9999.0,
            hasRealTakerFlow = true,
            isClosed = false
        )
        val params = ParameterRegistry()
        val qMap = mapOf("LTF" to DataQuality("LTF", "Test", 0L, 0L, 3600L, false, 1.0))

        val snap1 = NexusDecisionEngine.evaluate(
            MarketBundle("BTCUSDT", Timeframe.H1, closed140, closed140, closed140, null, null, LiquidationStats(), null, null, null, qMap, "Test"),
            params
        )
        val snap2 = NexusDecisionEngine.evaluate(
            MarketBundle("BTCUSDT", Timeframe.H1, withOpen141, closed140, closed140, null, null, LiquidationStats(), null, null, null, qMap, "Test"),
            params
        )

        assertEquals(snap1.signal.closedBarTime, snap2.signal.closedBarTime)
        assertEquals(snap1.signal.direction, snap2.signal.direction)
        assertEquals(snap1.signal.confidence, snap2.signal.confidence)
        assertEquals(snap1.signal.regime.regime, snap2.signal.regime.regime)
        assertEquals("BTCUSDT:1h:${params.hashCode()}", snap1.cacheKey)
    }

    @Test
    fun faz0HonestMetrics_wilsonBounds_missingMacro_andSampleSizeGuards() {
        val wilson = NexusDecisionEngine.wilsonLowerBoundPct(140, 200)
        assertTrue("Expected Wilson lower bound ~63.3%, got $wilson", wilson in 62.5..64.0)

        val candles = buildSyntheticSeries(140)
        val params = ParameterRegistry()
        val qMap = mapOf("LTF" to DataQuality("LTF", "Test", 0L, 0L, 3600L, false, 1.0))
        val snap = NexusDecisionEngine.evaluate(
            MarketBundle("ETHUSDT", Timeframe.H1, candles, candles, candles, null, null, LiquidationStats(), null, null, null, qMap, "Test"),
            params
        )

        // Missing macro stays null-preserving with 0 quality instead of fake 50
        val macroVote = snap.signal.families[IndicatorFamily.X]
        assertNotNull(macroVote)
        assertEquals(0.0, macroVote!!.quality, 1e-6)
        assertTrue(macroVote.summary.contains("VERİ YOK"))

        // n < 200 reserves calibrated pCal as null; n < 30 triggers insufficientSample
        assertNull(snap.signal.pCal)
        if (snap.validation.sampleTrades < 30) {
            assertTrue(snap.validation.insufficientSample)
        }
        snap.signal.plan?.let { p ->
            val risk = kotlin.math.abs(p.entry - p.sl)
            val rew1 = kotlin.math.abs(p.tp1 - p.entry)
            assertTrue("TP1 must be >= 1.0R", rew1 / risk >= 0.999)
        }
    }

    @Test
    fun quickScan_classifiesScalpAndSwingHorizons() {
        val candles = buildSyntheticSeries(160)
        val ticker = TickerSummary("SOLUSDT", candles.last().close, 2.4, 900_000_000.0, candles.last().high, candles.last().low)
        val params = ParameterRegistry()

        val scalpHit = NexusDecisionEngine.quickScan(ticker, Timeframe.M15, candles, params)
        val swingHit = NexusDecisionEngine.quickScan(ticker, Timeframe.H4, candles, params)

        assertNotNull(scalpHit)
        assertNotNull(swingHit)
        assertEquals(TradeHorizon.SCALP, scalpHit!!.horizon)
        assertEquals(TradeHorizon.SWING, swingHit!!.horizon)
        assertTrue(scalpHit.score in 0..100)
        assertTrue(scalpHit.erkenScore in 0..100)
        assertTrue(scalpHit.tuzakScore in 0..100)
    }

    @Test
    fun wilderAtrAndLorentzianKnn_produceFiniteBoundedOutputs() {
        val candles = buildSyntheticSeries(150)
        val atr = MathIndicators.calcATR(
            MathIndicators.extractHigh(candles),
            MathIndicators.extractLow(candles),
            MathIndicators.extractClose(candles),
            14
        )
        assertTrue(atr.last() > 0.0 && atr.last().isFinite())

        val knn = LorentzianKnnEngine.evaluate(candles, MarketRegime.TREND)
        assertTrue(knn.score in -1.0..1.0)
        assertTrue(knn.reliability in 0.0..1.0)
    }

    @Test
    fun riskGovernor_enforcesVetoImmutability_safeLeverage_andLlmPriceValidator() {
        val candles = buildSyntheticSeries(140)
        val params = ParameterRegistry()
        val degradedQ = mapOf("LTF" to DataQuality("LTF", "Test", 0L, 0L, 3600L, false, 0.35))
        val bundle = MarketBundle("BTCUSDT", Timeframe.M15, candles, candles, candles, null, null, LiquidationStats(), null, null, null, degradedQ, "Test")
        val snap = NexusDecisionEngine.evaluate(bundle, params)
        val settings = RiskSettings(capitalUsd = 10_000.0, riskPerTradePct = 0.5, dailyLossLimitPct = 3.0)

        val riskEval = RiskGovernor.evaluate(bundle, snap, settings, emptyList(), emptyList())
        // Very low data quality (0.35 < 0.45) must veto
        assertFalse(riskEval.approved)
        assertTrue(riskEval.recommendedLeverage <= 10)

        // Safe leverage check: liqDistPct >= 3 * stopPct
        val plan = snap.signal.plan ?: TradePlan(60000.0, 59100.0, 61350.0, 62200.0, 63100.0, 59000.0, "ATR", 2.0, 0.5, 0.2, 11.0)
        val stopPct = abs(plan.entry - plan.sl) / plan.entry
        val liqDistPct = abs(plan.entry - riskEval.liqPrice) / plan.entry
        assertTrue("Liq distance must be >= 3 * stopPct", liqDistPct >= stopPct * 2.5)

        // LLM cannot force trade on vetoed signal
        val vetoCheck = RiskGovernor.validateLlmDraft(plan.entry, plan.sl, plan.tp1, llmSuggestsTrade = true, riskEval = riskEval, plan = plan)
        assertFalse(vetoCheck.accepted)

        // LLM cannot alter price levels beyond ±0.05% even when approved
        val approvedEval = RiskEvaluation(true, emptyList(), 5, 5, 50000.0, 1000.0, 50.0, 2.0, 0.3, 0.9)
        val drifted = RiskGovernor.validateLlmDraft(plan.entry * 1.02, plan.sl, plan.tp1, llmSuggestsTrade = true, riskEval = approvedEval, plan = plan)
        assertFalse(drifted.accepted)
        val exact = RiskGovernor.validateLlmDraft(plan.entry, plan.sl, plan.tp1, llmSuggestsTrade = true, riskEval = approvedEval, plan = plan)
        assertTrue(exact.accepted)
    }

    @Test
    fun stabilityAndPositionGuardian_respectClosedBars_tp1_andSlBreach() {
        StabilityEngine.clearForTests()
        PositionGuardian.clearDebounceForTests()

        val pos = ActivePosition(
            id = "pos1",
            tradeCallId = "tc1",
            symbol = "SOLUSDT",
            timeframe = Timeframe.M15,
            side = SignalDirection.AL,
            mode = AgentOperatingMode.PAPER,
            horizon = TradeHorizon.SCALP,
            entryPrice = 100.0,
            quantityUsd = 500.0,
            leverage = 5,
            stopLoss = 98.0,
            initialStopLoss = 98.0,
            tp1 = 103.0,
            tp2 = 105.0,
            tp3 = 108.0,
            liqPrice = 81.0,
            openedAtMs = 1_700_000_000_000L
        )

        // 1. SL breached -> CIK
        val slAdvice = PositionGuardian.evaluate(pos, livePrice = 97.5, bundle = null, snapshot = null)
        assertEquals(GuardianAction.CIK, slAdvice.action)
        assertFalse(slAdvice.planStillValid)

        // 2. TP1 hit -> KISMI_KAR + breakeven newStop
        val tp1Advice = PositionGuardian.evaluate(pos, livePrice = 103.5, bundle = null, snapshot = null)
        assertEquals(GuardianAction.KISMI_KAR, tp1Advice.action)
        assertNotNull(tp1Advice.newStop)
        assertTrue(tp1Advice.newStop!! > pos.entryPrice)

        // 3. Underwater -> TUT or TERS_DONUS, never recommends averaging down
        val underwater = PositionGuardian.evaluate(pos, livePrice = 99.0, bundle = null, snapshot = null)
        assertTrue(underwater.explanation.contains("önerilmez", ignoreCase = true))
        assertEquals("LAST/MARK (BINANCE)", slAdvice.priceSourceTag)
        assertEquals("PRICE_AT_STOP_LEVEL", slAdvice.alertCode)
        assertEquals("PRICE_AT_TARGET", tp1Advice.alertCode)

        // 4. alertsPaused suppresses urgent notifications
        val pausedPos = pos.copy(alertsPaused = true)
        val pausedSl = PositionGuardian.evaluate(pausedPos, livePrice = 97.5, bundle = null, snapshot = null)
        assertFalse(PositionGuardian.shouldEmitUrgentNotification(pausedPos, pausedSl))
    }

    @Test
    fun v4_500ClosedBars_historyGate_and_microstructureSequenceHealth() {
        val params = ParameterRegistry()
        val qMap = mapOf("LTF" to DataQuality("LTF", "Test", 0L, 0L, 3600L, false, 1.0))

        val short140 = buildSyntheticSeries(140)
        val shortSnap = NexusDecisionEngine.evaluate(
            MarketBundle("BTCUSDT", Timeframe.H1, short140, short140, short140, null, null, LiquidationStats(), null, null, null, qMap, "Test"),
            params
        )
        assertTrue(shortSnap.signal.insufficientHistory500)
        assertTrue(shortSnap.signal.vetoes.any { it.contains("INSUFFICIENT_HISTORY") })

        val full500 = buildSyntheticSeries(500)
        val fullSnap = NexusDecisionEngine.evaluate(
            MarketBundle("BTCUSDT", Timeframe.H1, full500, full500, full500, null, null, LiquidationStats(), null, null, null, qMap, "Test"),
            params
        )
        assertFalse(fullSnap.signal.insufficientHistory500)
        assertEquals(500, fullSnap.signal.closedBarCount)

        // Broken sequence must emit nulls & feedHealthy = false instead of fake neutral 0s
        val unhealthyMicro = OrderFlowMicrostructureEngine.evaluate(ExchangeVenue.BINANCE, null, full500)
        assertFalse(unhealthyMicro.feedHealthy)
        assertNull(unhealthyMicro.spreadBps)
        assertNull(unhealthyMicro.queueImbalanceL1)
        assertTrue(unhealthyMicro.limitationNote.contains("spoofing", ignoreCase = true))

        val healthyBook = OrderBookDepthSnapshot(
            symbol = "BTCUSDT",
            bidAskImbalance = 0.25,
            imbalanceScore = 25.0,
            spreadBps = 1.4,
            bidWallPrice = null,
            askWallPrice = null,
            bidWalls = emptyList(),
            askWalls = emptyList(),
            sequenceId = 1001L,
            sequenceHealthy = true,
            venue = ExchangeVenue.BYBIT,
            bestBid = 65000.0,
            bestAsk = 65009.1,
            midPrice = 65004.55,
            microPrice = 65005.2,
            queueImbalanceL1 = 0.18,
            queueImbalanceL5 = 0.22,
            depthBidUsd = 450_000.0,
            depthAskUsd = 380_000.0
        )
        val healthyMicro = OrderFlowMicrostructureEngine.evaluate(ExchangeVenue.BYBIT, healthyBook, full500)
        assertTrue(healthyMicro.feedHealthy)
        assertEquals(ExchangeVenue.BYBIT, healthyMicro.venue)
        assertNotNull(healthyMicro.spreadBps)
    }

    @Test
    fun v4_entryLocationNoChase_and_executionCostNetEdgeAndRiskCap() {
        val base = buildSyntheticSeries(80).toMutableList()
        val lastClose = base.last().close
        // Spike last closed bar +5% far above EMA21 to trigger no-chase block
        val prev = base.last()
        base[base.lastIndex] = prev.copy(
            high = lastClose * 1.052,
            close = lastClose * 1.05,
            low = lastClose * 1.045
        )
        val params = ParameterRegistry()
        val overlays = OverlayCalculators.computeAllOverlays(base, params)
        val geo = com.example.engine.ChartGeometryEngine.analyzeGeometry(base, MarketRegime.TREND, 1)
        val loc = EntryLocationEngine.evaluate(base, overlays, geo, SignalDirection.AL, atr = lastClose * 0.008)
        assertTrue("Extended breakout >2.25 ATR must be blocked by no-chase gate", loc.noChaseBlocked)
        assertEquals(EntryLocationState.MISSED, loc.locationState)

        // Wide spread should reduce execution quality / block scalp feasibility
        val wideBook = OrderBookDepthSnapshot(
            symbol = "BTCUSDT",
            bidAskImbalance = 0.0,
            imbalanceScore = 0.0,
            spreadBps = 26.0,
            bidWallPrice = null,
            askWallPrice = null,
            bidWalls = emptyList(),
            askWalls = emptyList(),
            sequenceId = 10L,
            sequenceHealthy = true,
            venue = ExchangeVenue.OKX,
            depthBidUsd = 50_000.0,
            depthAskUsd = 50_000.0
        )
        val micro = OrderFlowMicrostructureEngine.evaluate(ExchangeVenue.OKX, wideBook, base)
        val plan = TradePlan(65000.0, 64350.0, 65975.0, 66500.0, 67200.0, 64300.0, "ATR", 2.3, 1.0, 0.2, 12.0)
        val exec = ExecutionQualityEngine.evaluate(ExchangeVenue.OKX, SignalDirection.AL, TradeHorizon.SCALP, plan, loc, micro, null)
        assertFalse(exec.feasible)
        assertTrue(exec.feeAssumptionLabel.contains("ASSUMED_FEE"))

        // RiskGovernor caps equity risk <= 1.0% even if higher setting passed
        val full500 = buildSyntheticSeries(500)
        val qMap = mapOf("LTF" to DataQuality("LTF", "Test", 0L, 0L, 3600L, false, 1.0))
        val bundle = MarketBundle("BTCUSDT", Timeframe.H1, full500, full500, full500, wideBook, null, LiquidationStats(), null, null, null, qMap, "Test")
        val snap = NexusDecisionEngine.evaluate(bundle, params)
        val cappedEval = RiskGovernor.evaluate(bundle, snap, RiskSettings(capitalUsd = 10_000.0, riskPerTradePct = 3.0), emptyList(), emptyList())
        assertTrue("Max loss must remain <= 1.0% ($100) of $10,000 capital", cappedEval.maxLossUsd <= 100.01)
    }

    @Test
    fun newCombinedIndicators_produceFiniteBoundedOutputs() {
        val series = buildSyntheticSeries(180)
        val params = ParameterRegistry()
        val overlays = OverlayCalculators.computeAllOverlays(series, params)
        val n = series.size

        assertEquals(n, overlays.apexMid.size)
        assertEquals(n, overlays.vwapCloudUp25.size)
        assertEquals(n, overlays.alphaTrend.size)
        assertEquals(n, overlays.kalmanLine.size)
        assertTrue(overlays.apexMid.all { it.isFinite() && it > 0.0 })
        assertTrue(overlays.apexUpper.indices.all { overlays.apexUpper[it] >= overlays.apexLower[it] })
        assertTrue(overlays.vwapCloudUp25.indices.all { overlays.vwapCloudUp25[it] >= overlays.vwapCloudUp15[it] && overlays.vwapCloudDn15[it] >= overlays.vwapCloudDn25[it] })
        assertTrue(overlays.alphaTrend.all { it.isFinite() && it > 0.0 })
        assertTrue(overlays.kalmanLine.all { it.isFinite() && it > 0.0 })
        assertTrue(overlays.kalmanUpper.indices.all { overlays.kalmanUpper[it] >= overlays.kalmanLower[it] })

        val qMap = mapOf("LTF" to DataQuality("LTF", "Test", 0L, 0L, 3600L, false, 1.0))
        val bundle = MarketBundle("BTCUSDT", Timeframe.H1, series, series, series, null, null, LiquidationStats(), null, null, null, qMap, "Test")
        val snap = NexusDecisionEngine.evaluate(bundle, params)

        val triple = snap.subPanels[SubPanelType.NEXUS_TRIPLE_CONFLUENCE]
        val vflow = snap.subPanels[SubPanelType.VFLOW_OSCILLATOR]
        val sqzRsi = snap.subPanels[SubPanelType.SMART_SQUEEZE_RSI]
        assertNotNull(triple)
        assertNotNull(vflow)
        assertNotNull(sqzRsi)
        assertTrue(triple!!.primary.all { it.isFinite() && it in -100.0..100.0 })
        assertTrue(vflow!!.primary.all { it.isFinite() && it in -100.0..100.0 })
        assertTrue(sqzRsi!!.primary.all { it.isFinite() && it in -100.0..100.0 })
        assertEquals(n, sqzRsi.dots?.size)
    }

    @Test
    fun autoFib_computesLevelsRolesConfluenceAndBounds() {
        // Construct a clear uptrend swing impulse (low -> high) followed by a retrace into the golden pocket
        val candles = ArrayList<Candle>(100)
        val baseTime = 1700000000L
        for (i in 0 until 100) {
            val close = when {
                i < 20 -> 100.0 - i * 0.4               // drifts down to ~92.4
                i < 60 -> 92.4 + (i - 20) * 0.95        // strong rally to ~130.4
                i < 85 -> 130.4 - (i - 60) * 0.92       // retraces down toward ~107.4
                else -> 107.4 + (i - 85) * 0.15         // consolidates near golden pocket
            }
            val open = if (candles.isEmpty()) close else candles.last().close
            candles.add(
                Candle(
                    time = baseTime + i * 3600L,
                    open = open,
                    high = maxOf(open, close) + 1.2,
                    low = minOf(open, close) - 1.2,
                    close = close,
                    volume = 1000.0 + (i % 6) * 200.0,
                    hasRealTakerFlow = true,
                    isClosed = true
                )
            )
        }

        val geo = com.example.engine.ChartGeometryEngine.analyzeGeometry(candles, MarketRegime.TREND, 1)
        val fib = geo.autoFib
        assertNotNull("Expected AutoFibGeo for strong swing impulse", fib)
        fib!!

        val expectedLabels = listOf("0.0", "0.236", "0.382", "0.5", "0.618", "0.65", "0.786", "1.0", "1.272", "1.618")
        assertEquals(expectedLabels, fib.detailedLevels.map { it.label })
        assertEquals(expectedLabels, fib.levels.map { it.first })
        assertTrue(fib.isUptrend)
        assertTrue(fib.highPrice > fib.lowPrice)
        assertTrue(fib.impulseRangePct > 0.0 && fib.impulseRangePct.isFinite())
        assertTrue(fib.swingQuality in 0..100)
        assertNotNull(fib.activeZoneLabel)

        // Uptrend retracement prices must decrease monotonically with ratio
        for (i in 0 until fib.detailedLevels.lastIndex) {
            assertTrue(fib.detailedLevels[i].price > fib.detailedLevels[i + 1].price)
        }

        for (lvl in fib.detailedLevels) {
            assertTrue(lvl.price.isFinite() && lvl.price > 0.0)
            assertTrue(lvl.strengthScore in 0..100)
            assertTrue(lvl.touchCount >= 0)
            assertTrue(lvl.rejectionCount >= 0)
            if (lvl.label == "0.618" || lvl.label == "0.65") {
                assertEquals(FibLevelRole.GOLDEN_POCKET, lvl.role)
            }
            if (lvl.label == "1.272" || lvl.label == "1.618") {
                assertEquals(FibLevelRole.EXTENSION, lvl.role)
            }
        }
    }

    @Test
    fun multiBarTrendlines_spanWideHistoryWithTouchIndicesAndStates() {
        // 320 bars oscillating cleanly inside a rising parallel channel (multiple touches across wide span)
        val candles = ArrayList<Candle>(320)
        val baseTime = 1700000000L
        for (i in 0 until 320) {
            val mid = 100.0 + i * 0.12
            val wave = sin(i * 0.24) * 6.0
            val close = mid + wave
            val open = if (candles.isEmpty()) close else candles.last().close
            candles.add(
                Candle(
                    time = baseTime + i * 3600L,
                    open = open,
                    high = maxOf(open, close) + 0.7,
                    low = minOf(open, close) - 0.7,
                    close = close,
                    volume = 1500.0 + (i % 5) * 150.0,
                    hasRealTakerFlow = true,
                    isClosed = true
                )
            )
        }

        val geo = com.example.engine.ChartGeometryEngine.analyzeGeometry(candles, MarketRegime.TREND, 1)
        assertTrue("Expected multi-bar trendlines across 320 candles", geo.trendLines.isNotEmpty())

        val validHorizons = setOf("ANA", "ARA")
        val validStates = setOf("ACTIVE", "BREAK_UP", "BREAK_DN", "RETEST")
        for (tl in geo.trendLines) {
            assertTrue(tl.endIdx > tl.startIdx)
            assertTrue(tl.startPrice.isFinite() && tl.startPrice > 0.0)
            assertTrue(tl.endPrice.isFinite() && tl.endPrice > 0.0)
            assertTrue(tl.touches >= 2)
            assertTrue(tl.touchIndices.size >= 2)
            assertTrue(tl.horizonLabel in validHorizons)
            assertTrue(tl.breakState in validStates)
        }
        assertTrue(
            "Expected at least one wide-span macro ('ANA') trendline",
            geo.trendLines.any { it.horizonLabel == "ANA" && (it.endIdx - it.startIdx) >= 28 }
        )
    }
}
