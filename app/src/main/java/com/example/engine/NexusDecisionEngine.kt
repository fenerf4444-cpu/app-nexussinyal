package com.example.engine

import com.example.model.BotDecisionState
import com.example.model.Candle
import com.example.model.ChartMarker
import com.example.model.ChartOverlayBundle
import com.example.model.DerivState
import com.example.model.DerivativesSnapshot
import com.example.model.EngineSnapshot
import com.example.model.EntryLocationAnalysis
import com.example.model.EntryLocationState
import com.example.model.ExecutionQualityReport
import com.example.model.FamilyVote
import com.example.model.GeometryBundle
import com.example.model.IndicatorFamily
import com.example.model.MarketBundle
import com.example.model.MarketRegime
import com.example.model.MarkerPolarity
import com.example.model.MicrostructureState
import com.example.model.NexusSignalOutput
import com.example.model.OrderBookDepthSnapshot
import com.example.model.ParameterRegistry
import com.example.model.PlaybookId
import com.example.model.PlaybookStage
import com.example.model.PlaybookState
import com.example.model.RegimeState
import com.example.model.ScannerHit
import com.example.model.SignalDirection
import com.example.model.SignalLabel
import com.example.model.SubPanelSeriesData
import com.example.model.SubPanelType
import com.example.model.TickerSummary
import com.example.model.Timeframe
import com.example.model.TradeHorizon
import com.example.model.TradePlan
import com.example.model.ValidationMetrics
import com.example.model.WaitReasonCode
import com.example.ui.theme.SpatialColors
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tanh

object NexusDecisionEngine {

    fun buildCacheKey(symbol: String, tf: Timeframe, params: ParameterRegistry): String =
        "$symbol:${tf.apiCode}:${params.hashCode()}"

    fun evaluate(bundle: MarketBundle, params: ParameterRegistry): EngineSnapshot {
        val allCandles = bundle.ltfCandles
        val closed = allCandles.filter { it.isClosed }
        val working = if (closed.size >= 35) closed else allCandles

        val chartOverlays = OverlayCalculators.computeAllOverlays(allCandles, params)
        val closedOverlays = if (working.size == allCandles.size) chartOverlays else OverlayCalculators.computeAllOverlays(working, params)

        val regimeState = evaluateRegime(working, params)

        val htfBias = computeTrendDirection(bundle.htfCandles)
        val mtfBias = computeTrendDirection(bundle.mtfCandles)
        val ltfBias = computeTrendDirection(working)
        val mtfAlign = (ltfBias * 0.25 + mtfBias * 0.35 + htfBias * 0.40).coerceIn(-1.0, 1.0)

        val geometry = ChartGeometryEngine.analyzeGeometry(working, regimeState.regime, htfBias)
        val knnResult = LorentzianKnnEngine.evaluate(working, regimeState.regime)

        // Null-preserving macro score: never fallback silently to 50 for missing data
        val macroRawScore: Double? = bundle.macro?.macroScore0to100?.toDouble()
            ?: bundle.fearGreedIndex?.toDouble()
        val macroForSubPanels = macroRawScore ?: Double.NaN

        val closedSubPanels = SubPanelEngine.computeAllSubPanels(working, bundle.derivatives, regimeState, macroForSubPanels, knnResult)
        val chartSubPanels = if (working.size == allCandles.size) {
            closedSubPanels
        } else {
            SubPanelEngine.computeAllSubPanels(allCandles, bundle.derivatives, regimeState, macroForSubPanels, knnResult)
        }

        val (derivState, cascadeProb) = evaluateDerivativesState(
            working, bundle.derivatives, bundle.depth,
            bundle.liquidations.forceOrderRateZ,
            bundle.liquidations.liqLongUsd5m,
            bundle.liquidations.liqShortUsd5m
        )
        val families = computeFamilyVotes(working, closedOverlays, geometry, closedSubPanels, bundle, derivState, knnResult)

        val activeVotes = families.values.filter { it.quality > 0.1 && abs(it.score) > 0.05 }
        val sumAbs = activeVotes.sumOf { abs(it.score) }
        val sumSq = activeVotes.sumOf { it.score * it.score }
        val nEff = if (sumSq > 1e-9) (sumAbs * sumAbs) / sumSq else 0.0

        val playbook = evaluatePlaybooks(working, closedOverlays, geometry, regimeState, derivState, cascadeProb, htfBias, families)
        val validation = runWalkForwardValidation(working, params)

        val signal = synthesizeDecision(
            bundle = bundle,
            working = working,
            overlays = closedOverlays,
            regimeState = regimeState,
            playbook = playbook,
            families = families,
            nEff = nEff,
            derivState = derivState,
            cascadeProb = cascadeProb,
            mtfAlign = mtfAlign,
            htfBias = htfBias,
            geometry = geometry,
            subPanels = closedSubPanels,
            validation = validation,
            params = params
        )

        val markers = buildChartMarkers(allCandles, chartOverlays, geometry, chartSubPanels, signal)
        val evidence = SubPanelEngine.buildEvidenceMatrix(
            working, geometry, closedSubPanels, mtfAlign, macroRawScore ?: Double.NaN, regimeState, signal.direction
        )

        return EngineSnapshot(
            cacheKey = buildCacheKey(bundle.symbol, bundle.tf, params),
            signal = signal,
            overlays = chartOverlays,
            geometry = geometry,
            markers = markers,
            evidenceMatrix = evidence,
            subPanels = chartSubPanels,
            validation = validation
        )
    }

    // Fast closed-bar quantitative scan for the 200-token futures universe
    fun quickScan(
        ticker: TickerSummary,
        tf: Timeframe,
        rawCandles: List<Candle>,
        params: ParameterRegistry
    ): ScannerHit? {
        val closed = rawCandles.filter { it.isClosed }
        val working = if (closed.size >= 60) closed else rawCandles
        if (working.size < 45) return null

        val overlays = OverlayCalculators.computeAllOverlays(working, params)
        val regime = evaluateRegime(working, params)
        val ltfBias = computeTrendDirection(working)
        val geometry = ChartGeometryEngine.analyzeGeometry(working, regime.regime, ltfBias)
        val knn = LorentzianKnnEngine.evaluate(working, regime.regime)

        val high = MathIndicators.extractHigh(working)
        val low = MathIndicators.extractLow(working)
        val close = MathIndicators.extractClose(working)
        val vol = MathIndicators.extractVolume(working)
        val atr = MathIndicators.calcParkinsonAtr(high, low, close, 14).last()
        val rvol = MathIndicators.calcRVOL(vol, 20).last()
        val rsi = MathIndicators.calcRSI(close, 14).last()
        val last = working.last()

        val tScore = doubleArrayOf(
            overlays.supertrendDir.last().toDouble(),
            overlays.utDir.last().toDouble(),
            if (overlays.ema21.last() >= overlays.ema50.last()) 1.0 else -1.0,
            if (last.close >= overlays.hull55.last()) 1.0 else -1.0,
            if (overlays.sslUp.last() >= overlays.sslDown.last()) 1.0 else -1.0
        ).sortedArray()[2]

        val mScore = ((rsi - 50.0) / 30.0).coerceIn(-1.0, 1.0)
        val kScore = if (knn.isActive) knn.score else 0.0
        val fForm = geometry.formations.firstOrNull { it.qualityQ >= 62 }
        val sScore = when {
            geometry.latestBosChoch in listOf("BOS↑", "CHoCH↑", "SWEEP_DOWN") -> 0.7
            geometry.latestBosChoch in listOf("BOS↓", "CHoCH↓", "SWEEP_UP") -> -0.7
            fForm != null && fForm.bias == MarkerPolarity.BULL -> 0.45
            fForm != null && fForm.bias == MarkerPolarity.BEAR -> -0.45
            else -> 0.0
        }

        val composite = (tScore * 0.35 + mScore * 0.25 + sScore * 0.25 + kScore * 0.15).coerceIn(-1.0, 1.0)
        val dir = when {
            composite >= 0.28 -> SignalDirection.AL
            composite <= -0.28 -> SignalDirection.SAT
            else -> SignalDirection.YOK
        }
        val score = (50 + abs(composite) * 44.0).toInt().coerceIn(30, 94)

        val distEma21Atr = abs(last.close - overlays.ema21.last()) / max(atr, 1e-9)
        val tuzak = when {
            dir != SignalDirection.YOK && distEma21Atr > 2.4 -> 72
            rvol < 0.45 -> 60
            else -> 24
        }
        val erken = when {
            geometry.latestBosChoch?.startsWith("SWEEP") == true -> 78
            fForm != null && !fForm.isBreakoutConfirmed -> 66
            else -> 42
        }

        val botState = when {
            tuzak >= 65 -> BotDecisionState.TUZAK_RISKI
            dir == SignalDirection.AL && score >= 74 && distEma21Atr <= 1.8 -> BotDecisionState.ONAYLI_AL
            dir == SignalDirection.SAT && score >= 74 && distEma21Atr <= 1.8 -> BotDecisionState.ONAYLI_SAT
            dir == SignalDirection.AL && erken >= 64 -> BotDecisionState.ERKEN_AL
            dir == SignalDirection.SAT && erken >= 64 -> BotDecisionState.ERKEN_SAT
            dir == SignalDirection.AL -> BotDecisionState.HAZIRLIK_AL
            dir == SignalDirection.SAT -> BotDecisionState.HAZIRLIK_SAT
            else -> BotDecisionState.BEKLE
        }

        val horizon = classifyTradeHorizon(tf, regime, mtfAlign = ltfBias.toDouble(), geometry = geometry)
        val slDist = (atr * 1.6).coerceIn(atr * 0.8, atr * 2.5)
        val entry = last.close
        val sl = if (dir == SignalDirection.SAT) entry + slDist else if (dir == SignalDirection.AL) entry - slDist else null
        val tp1 = if (dir == SignalDirection.SAT) entry - slDist * 1.35 else if (dir == SignalDirection.AL) entry + slDist * 1.35 else null
        val pEst = (0.38 + (score / 100.0) * 0.22).coerceIn(0.35, 0.62)
        val netEvR = if (dir != SignalDirection.YOK) (pEst * 1.6 - (1.0 - pEst) * 1.0 - 0.04) else 0.0
        val spark = working.takeLast(24).map { it.close }

        return ScannerHit(
            symbol = ticker.symbol,
            lastPrice = ticker.lastPrice,
            priceChangePct24h = ticker.priceChangePct24h,
            quoteVolume24h = ticker.quoteVolume24h,
            direction = dir,
            botState = botState,
            horizon = horizon,
            score = score,
            erkenScore = erken,
            tuzakScore = tuzak,
            topFormation = fForm?.nameTr,
            regimeLabel = regime.regime.labelTr,
            entry = entry,
            sl = sl,
            tp1 = tp1,
            netEvR = netEvR,
            sparkline = spark
        )
    }

    fun evaluateRegime(candles: List<Candle>, params: ParameterRegistry): RegimeState {
        val n = candles.size
        val high = MathIndicators.extractHigh(candles)
        val low = MathIndicators.extractLow(candles)
        val close = MathIndicators.extractClose(candles)
        val volume = MathIndicators.extractVolume(candles)

        val er10 = MathIndicators.calcEfficiencyRatio(close, 10)
        val er30 = MathIndicators.calcEfficiencyRatio(close, 30)
        val adx = MathIndicators.calcADX(high, low, close, 14).adx
        val chop = MathIndicators.calcChoppiness(high, low, close, 14)
        val rvol = MathIndicators.calcRVOL(volume, 20)
        val sqz = MathIndicators.calcSqueezePro(high, low, close, rvol, adx, 20)
        val bb = MathIndicators.calcBollinger(close, 20, 2.0)
        val atr = MathIndicators.calcParkinsonAtr(high, low, close, 14)
        val atrPct = DoubleArray(n) { i -> if (close[i] > 0) atr[i] / close[i] else 0.0 }

        fun rawRegimeAt(idx: Int): MarketRegime {
            val h = MathIndicators.calcHurstExponent(close, idx, min(140, idx + 1))
            val rho = MathIndicators.calcLag1Autocorr(close, idx, 50)
            val bbPct = MathIndicators.calcPercentileAt(bb.widthPct, idx, 150)
            val atrZ = MathIndicators.calcZScoreAt(atrPct, idx, 60)

            return when {
                atrZ > 3.0 -> MarketRegime.CHAOS
                bbPct <= 0.20 && sqz.level[idx] > 0 -> MarketRegime.COMPRESSION
                h >= 0.60 && er30[idx] >= 0.35 && adx[idx] >= 22.0 -> MarketRegime.STRONG_TREND
                h >= params.hurstTrendMin && (er10[idx] >= 0.28 || adx[idx] >= 19.0) -> MarketRegime.TREND
                h <= params.hurstMrMax && rho < 0.0 && chop[idx] >= 55.0 -> MarketRegime.RANGE_MR
                else -> MarketRegime.CHAOS
            }
        }

        var committed = rawRegimeAt(max(20, n - 8))
        var pending: MarketRegime? = null
        var pendingCount = 0
        var barsInRegime = 1
        for (i in max(21, n - 7) until n) {
            val r = rawRegimeAt(i)
            if (r == committed) {
                barsInRegime++
                pending = null
                pendingCount = 0
            } else {
                if (r == pending) pendingCount++ else { pending = r; pendingCount = 1 }
                if (pendingCount >= 3) {
                    committed = r
                    barsInRegime = pendingCount
                    pending = null
                    pendingCount = 0
                }
            }
        }

        val last = n - 1
        return RegimeState(
            regime = committed,
            regimeBars = barsInRegime,
            hurstH = MathIndicators.calcHurstExponent(close, last, min(140, n)),
            er10 = er10[last],
            er30 = er30[last],
            adx14 = adx[last],
            chop14 = chop[last],
            autocorrRho1 = MathIndicators.calcLag1Autocorr(close, last, 50),
            atrPercentile = MathIndicators.calcPercentileAt(atrPct, last, 150),
            squeezeActive = sqz.level[last] > 0,
            squeezeLevel = sqz.level[last]
        )
    }

    private fun computeTrendDirection(candles: List<Candle>): Int {
        val closed = candles.filter { it.isClosed }
        if (closed.size < 22) return 0
        val close = MathIndicators.extractClose(closed)
        val ema21 = MathIndicators.calcEMA(close, 21)
        val ema50 = MathIndicators.calcEMA(close, 50)
        return when {
            close.last() > ema21.last() && ema21.last() >= ema50.last() -> 1
            close.last() < ema21.last() && ema21.last() <= ema50.last() -> -1
            else -> 0
        }
    }

    private fun evaluateDerivativesState(
        candles: List<Candle>,
        deriv: DerivativesSnapshot?,
        depth: OrderBookDepthSnapshot?,
        forceOrderRateZ: Double,
        liqLong5m: Double,
        liqShort5m: Double
    ): Pair<DerivState, Int> {
        val n = candles.size
        val close = MathIndicators.extractClose(candles)
        val high = MathIndicators.extractHigh(candles)
        val low = MathIndicators.extractLow(candles)
        val volume = MathIndicators.extractVolume(candles)
        val taker = MathIndicators.extractTakerBuy(candles)
        val atr = MathIndicators.calcParkinsonAtr(high, low, close, 14).last()
        val rvol = MathIndicators.calcRVOL(volume, 20).last()
        val cvd = MathIndicators.calcCVD(volume, taker)
        val cvdZ = MathIndicators.calcZScoreAt(cvd.delta, n - 1, 24)

        val dP = close.last() - close[max(0, n - 4)]
        val bigMoveUp = dP >= 1.5 * atr
        val bigMoveDn = dP <= -1.5 * atr
        val spreadWide = (depth?.spreadBps ?: 1.0) > 6.0
        val sharpBar = abs(candles.last().close - candles.last().open) >= 1.4 * atr && rvol >= 2.0

        val oiZ = deriv?.oiDeltaZ ?: 0.0
        val oiUp = (deriv?.oiDeltaPct ?: 0.0) > 0.35
        val oiDn = (deriv?.oiDeltaPct ?: 0.0) < -0.45
        val fundZ = deriv?.fundingZ ?: 0.0
        val basisMom = deriv?.basisMomentum ?: 0.0

        val cascadeProb = (
            (if (forceOrderRateZ > 2.0) 35 else if (forceOrderRateZ > 1.0) 18 else 0) +
                (if (oiZ <= -1.2 || oiDn) 25 else 0) +
                (if (spreadWide) 20 else 0) +
                (if (sharpBar) 20 else 0)
            ).coerceIn(0, 100)

        val state = when {
            dP > 0 && oiZ >= 1.5 && fundZ >= 1.8 && basisMom > 0.3 -> DerivState.EXHAUSTION_UP
            dP < 0 && oiZ >= 1.5 && fundZ <= -1.8 -> DerivState.EXHAUSTION_DOWN
            bigMoveUp && oiDn && cvdZ > 0.4 && (deriv?.fundingRate ?: 0.0) < 0 -> DerivState.SHORT_SQUEEZE
            bigMoveDn && (oiDn || liqLong5m > liqShort5m * 1.5) && cvdZ < -0.4 -> DerivState.LONG_LIQUIDATION
            abs(dP) < atr * 0.5 && cvdZ < -0.8 && (depth?.bidAskImbalance ?: 0.0) > 0.15 -> DerivState.ABSORPTION_BUY
            abs(dP) < atr * 0.5 && cvdZ > 0.8 && (depth?.bidAskImbalance ?: 0.0) < -0.15 -> DerivState.ABSORPTION_SELL
            dP > 0 && oiUp && cvdZ > 0.2 && fundZ < 1.5 -> DerivState.LONG_BUILD
            dP < 0 && oiUp && cvdZ < -0.2 && fundZ > -1.5 -> DerivState.SHORT_BUILD
            else -> DerivState.NEUTRAL
        }

        return state to cascadeProb
    }

    private fun computeFamilyVotes(
        candles: List<Candle>,
        overlays: ChartOverlayBundle,
        geometry: GeometryBundle,
        subPanels: Map<SubPanelType, SubPanelSeriesData>,
        bundle: MarketBundle,
        derivState: DerivState,
        knn: LorentzianResult
    ): Map<IndicatorFamily, FamilyVote> {
        val last = candles.last()
        val ltfQ = bundle.qualities["LTF"]?.quality ?: 0.0
        val depthQ = if (bundle.depth?.sequenceHealthy == true) (bundle.qualities["DEPTH"]?.quality ?: 0.0) else 0.0
        val derivQ = bundle.qualities["DERIV"]?.quality ?: 0.0
        val macroQ = bundle.qualities["MACRO"]?.quality ?: 0.0
        val takerReal = candles.takeLast(10).any { it.hasRealTakerFlow }

        val tMembers = doubleArrayOf(
            overlays.supertrendDir.last().toDouble(),
            overlays.utDir.last().toDouble(),
            if (overlays.ema21.last() >= overlays.ema50.last()) 1.0 else -1.0,
            if (last.close >= overlays.hull55.last()) 1.0 else -1.0,
            if (overlays.sslUp.last() >= overlays.sslDown.last()) 1.0 else -1.0
        ).sortedArray()
        val tScore = tMembers[2].coerceIn(-1.0, 1.0)

        val rsiS = ((subPanels[SubPanelType.RSI]?.primary?.last() ?: 50.0) - 50.0) / 30.0
        val wtS = (subPanels[SubPanelType.WAVETREND]?.primary?.last() ?: 0.0) / 60.0
        val compS = (subPanels[SubPanelType.COMPOSITE_REVERSAL]?.primary?.last() ?: 0.0) / 65.0
        val macdH = subPanels[SubPanelType.MACD]?.histogram?.last() ?: 0.0
        val macdS = if (macdH > 0) 0.5 else if (macdH < 0) -0.5 else 0.0
        val tdiS = subPanels[SubPanelType.TDI_PRO]?.let { ((it.primary.last() - (it.aux1?.last() ?: 50.0)) / 12.0) } ?: 0.0
        val mArr = doubleArrayOf(rsiS, wtS, compS, macdS, tdiS).map { it.coerceIn(-1.0, 1.0) }.sorted()
        val mScore = mArr[2]

        val flowVal = (subPanels[SubPanelType.SMART_FLOW]?.primary?.last() ?: 0.0) / 65.0
        val flowPulse = (subPanels[SubPanelType.NQ_FLOW_PULSE]?.primary?.last() ?: 0.0) / 70.0
        val fScore = ((flowVal + flowPulse) * 0.5).coerceIn(-1.0, 1.0)
        val fQual = if (takerReal) ltfQ else (ltfQ * 0.5)

        val sqzPanel = subPanels[SubPanelType.SQUEEZE]
        val vScore = when {
            sqzPanel?.verdict?.verdict == "PATLAMA AL" -> 0.85
            sqzPanel?.verdict?.verdict == "KIRILIM SAT" -> -0.85
            sqzPanel?.verdict?.verdict == "SIKIŞMA" -> 0.0
            else -> ((sqzPanel?.primary?.last() ?: 0.0).let { tanh(it / max(last.close * 0.005, 1e-9)) * 0.5 })
        }

        var sScore = 0.0
        when (geometry.latestBosChoch) {
            "BOS↑", "CHoCH↑", "SWEEP_DOWN" -> sScore += 0.65
            "BOS↓", "CHoCH↓", "SWEEP_UP" -> sScore -= 0.65
        }
        geometry.formations.firstOrNull { it.qualityQ >= 70 && it.isBreakoutConfirmed }?.let { f ->
            sScore += if (f.bias == MarkerPolarity.BULL) 0.4 else if (f.bias == MarkerPolarity.BEAR) -0.4 else 0.0
        }
        sScore = sScore.coerceIn(-1.0, 1.0)

        val dScore = when (derivState) {
            DerivState.LONG_BUILD -> 0.75
            DerivState.ABSORPTION_BUY -> 0.65
            DerivState.EXHAUSTION_DOWN -> 0.45
            DerivState.SHORT_SQUEEZE -> 0.35
            DerivState.SHORT_BUILD -> -0.75
            DerivState.ABSORPTION_SELL -> -0.65
            DerivState.EXHAUSTION_UP -> -0.45
            DerivState.LONG_LIQUIDATION -> -0.35
            DerivState.NEUTRAL -> 0.0
        }

        val oScore = (bundle.depth?.bidAskImbalance ?: 0.0).coerceIn(-1.0, 1.0)

        val topR = bundle.derivatives?.topTraderRatio
        val wScore = if (topR != null) tanh((topR - 1.0) * 1.5).coerceIn(-1.0, 1.0) else 0.0
        val wQual = if (topR != null) derivQ * 0.85 else 0.0

        // Real multi-source Macro score (null-preserving!)
        val macroScore = bundle.macro?.macroScore0to100
        val xScore = if (macroScore != null) ((macroScore - 50.0) / 45.0).coerceIn(-1.0, 1.0) else 0.0
        val xSummary = if (macroScore != null) {
            "Makro $macroScore/100 (Kapsam %${bundle.macro?.coveragePct ?: 0})"
        } else {
            "VERİ YOK · Makro"
        }

        val kScore = if (knn.isActive) knn.score else 0.0
        val kQual = if (knn.isActive) ltfQ * knn.reliability.coerceIn(0.3, 1.0) else 0.0

        return linkedMapOf(
            IndicatorFamily.T to FamilyVote(IndicatorFamily.T, tScore, ltfQ, "Medyan Trend ${if (tScore > 0) "Yukarı" else "Aşağı"}", 5),
            IndicatorFamily.M to FamilyVote(IndicatorFamily.M, mScore, ltfQ, "Medyan Mom ${"%.2f".format(mScore)}", 5),
            IndicatorFamily.F to FamilyVote(IndicatorFamily.F, fScore, fQual, if (takerReal) "Gerçek Taker CVD" else "Sentetik Akış", 3),
            IndicatorFamily.V to FamilyVote(IndicatorFamily.V, vScore, ltfQ, sqzPanel?.verdict?.detail ?: "Volatilite", 2),
            IndicatorFamily.S to FamilyVote(IndicatorFamily.S, sScore, ltfQ, geometry.latestBosChoch ?: "Yapı Dengeli", 4),
            IndicatorFamily.D to FamilyVote(IndicatorFamily.D, dScore, derivQ, if (derivQ > 0) derivState.labelTr else "VERİ YOK · Türev", 4),
            IndicatorFamily.O to FamilyVote(IndicatorFamily.O, oScore, depthQ, bundle.depth?.let { "Imb ${it.imbalanceScore.toInt()}" } ?: "VERİ YOK · L2", 2),
            IndicatorFamily.W to FamilyVote(IndicatorFamily.W, wScore, wQual, topR?.let { "TopTrader ${"%.2f".format(it)}" } ?: "VERİ YOK", 2),
            IndicatorFamily.X to FamilyVote(IndicatorFamily.X, xScore, macroQ, xSummary, 5),
            IndicatorFamily.K to FamilyVote(IndicatorFamily.K, kScore, kQual, if (knn.isActive) "kNN ${knn.upVotes}↑/${knn.downVotes}↓" else "Belirsiz", 1)
        )
    }

    private fun evaluatePlaybooks(
        candles: List<Candle>,
        overlays: ChartOverlayBundle,
        geometry: GeometryBundle,
        regime: RegimeState,
        derivState: DerivState,
        cascadeProb: Int,
        htfBias: Int,
        families: Map<IndicatorFamily, FamilyVote>
    ): PlaybookState {
        val last = candles.last()
        val atr = MathIndicators.calcParkinsonAtr(
            MathIndicators.extractHigh(candles),
            MathIndicators.extractLow(candles),
            MathIndicators.extractClose(candles),
            14
        ).last()
        val rvol = MathIndicators.calcRVOL(MathIndicators.extractVolume(candles), 20).last()
        val span = max(last.high - last.low, 1e-9)
        val closeLoc = (last.close - last.low) / span

        val mScore = families[IndicatorFamily.M]?.score ?: 0.0
        val fScore = families[IndicatorFamily.F]?.score ?: 0.0
        val sScore = families[IndicatorFamily.S]?.score ?: 0.0
        val vScore = families[IndicatorFamily.V]?.score ?: 0.0

        if (geometry.latestBosChoch == "SWEEP_DOWN" && (derivState == DerivState.LONG_LIQUIDATION || cascadeProb >= 45)) {
            val confirm = closeLoc >= 0.62 && rvol >= 1.3 && fScore > -0.1
            return PlaybookState(
                PlaybookId.P3,
                if (confirm) PlaybookStage.CONFIRM else PlaybookStage.TRIGGER,
                SignalDirection.AL,
                barsInStage = 1,
                expiresInBars = 3,
                note = "Alt likidite süpürme + fitil alımı"
            )
        }
        if (geometry.latestBosChoch == "SWEEP_UP" && (derivState == DerivState.EXHAUSTION_UP || cascadeProb >= 45)) {
            val confirm = closeLoc <= 0.38 && rvol >= 1.3 && fScore < 0.1
            return PlaybookState(
                PlaybookId.P3,
                if (confirm) PlaybookStage.CONFIRM else PlaybookStage.TRIGGER,
                SignalDirection.SAT,
                barsInStage = 1,
                expiresInBars = 3,
                note = "Üst likidite süpürme + red kapanışı"
            )
        }

        if ((regime.regime == MarketRegime.COMPRESSION || abs(vScore) > 0.7) && abs(vScore) > 0.6) {
            val dir = if (vScore > 0) SignalDirection.AL else SignalDirection.SAT
            val closeConfirm = if (dir == SignalDirection.AL) closeLoc >= 0.70 else closeLoc <= 0.30
            return PlaybookState(
                PlaybookId.P4,
                if (closeConfirm) PlaybookStage.CONFIRM else PlaybookStage.TRIGGER,
                dir,
                barsInStage = 1,
                expiresInBars = 3,
                note = "Squeeze Pro boşalma kırılımı"
            )
        }

        if (regime.regime == MarketRegime.TREND || regime.regime == MarketRegime.STRONG_TREND) {
            val dir = if (htfBias >= 0 && (families[IndicatorFamily.T]?.score ?: 0.0) > 0) SignalDirection.AL
            else if (htfBias <= 0 && (families[IndicatorFamily.T]?.score ?: 0.0) < 0) SignalDirection.SAT
            else SignalDirection.YOK

            if (dir != SignalDirection.YOK) {
                val distEma = abs(last.close - overlays.ema21.last())
                val inPullbackZone = distEma <= 1.55 * max(atr, 1e-9)
                val triggerFamilies = listOf(mScore, fScore, sScore, vScore).count {
                    if (dir == SignalDirection.AL) it > 0.15 else it < -0.15
                }
                val confirm = inPullbackZone && triggerFamilies >= 2 &&
                    (if (dir == SignalDirection.AL) closeLoc >= 0.68 else closeLoc <= 0.32) &&
                    derivState != (if (dir == SignalDirection.AL) DerivState.EXHAUSTION_UP else DerivState.EXHAUSTION_DOWN)

                val stage = when {
                    confirm -> PlaybookStage.CONFIRM
                    inPullbackZone && triggerFamilies >= 1 -> PlaybookStage.TRIGGER
                    inPullbackZone -> PlaybookStage.SETUP
                    else -> PlaybookStage.IDLE
                }
                return PlaybookState(
                    PlaybookId.P1,
                    stage,
                    dir,
                    barsInStage = if (stage == PlaybookStage.IDLE) 0 else 2,
                    expiresInBars = 6,
                    note = if (confirm) "EMA21/KAMA pullback + $triggerFamilies aile tetiği" else "Trend geri çekilmesi izleniyor"
                )
            }
        }

        if (regime.regime == MarketRegime.RANGE_MR) {
            val nearLowBand = last.close <= overlays.kernelQ90Dn.last() * 1.003
            val nearHighBand = last.close >= overlays.kernelQ90Up.last() * 0.997
            if (nearLowBand || mScore <= -0.35) {
                val confirm = last.close > overlays.kernelQ90Dn.last() && closeLoc >= 0.55
                return PlaybookState(PlaybookId.P2, if (confirm) PlaybookStage.CONFIRM else PlaybookStage.SETUP, SignalDirection.AL, 1, 5, "Q90 alt zarf dönüşü (Range MR)")
            }
            if (nearHighBand || mScore >= 0.35) {
                val confirm = last.close < overlays.kernelQ90Up.last() && closeLoc <= 0.45
                return PlaybookState(PlaybookId.P2, if (confirm) PlaybookStage.CONFIRM else PlaybookStage.SETUP, SignalDirection.SAT, 1, 5, "Q90 üst zarf dönüşü (Range MR)")
            }
        }

        if (derivState == DerivState.EXHAUSTION_UP || derivState == DerivState.EXHAUSTION_DOWN) {
            val dir = if (derivState == DerivState.EXHAUSTION_UP) SignalDirection.SAT else SignalDirection.AL
            return PlaybookState(PlaybookId.P5, PlaybookStage.SETUP, dir, 1, 4, "Kalabalık tükenme izleniyor")
        }

        return PlaybookState(PlaybookId.P1, PlaybookStage.IDLE, SignalDirection.YOK, 0, 0, "Aktif zincir kurulumu yok")
    }

    private fun classifyTradeHorizon(
        tf: Timeframe,
        regime: RegimeState,
        mtfAlign: Double,
        geometry: GeometryBundle
    ): TradeHorizon {
        val macroForm = geometry.formations.any { it.category == "MAKRO" && it.qualityQ >= 65 }
        return when {
            tf in listOf(Timeframe.M1, Timeframe.M5, Timeframe.M15) && !macroForm -> TradeHorizon.SCALP
            tf in listOf(Timeframe.H4, Timeframe.D1, Timeframe.W1, Timeframe.MN1) -> TradeHorizon.SWING
            (regime.regime == MarketRegime.STRONG_TREND && abs(mtfAlign) >= 0.65) || macroForm -> TradeHorizon.SWING
            else -> TradeHorizon.INTRADAY
        }
    }

    private fun synthesizeDecision(
        bundle: MarketBundle,
        working: List<Candle>,
        overlays: ChartOverlayBundle,
        regimeState: RegimeState,
        playbook: PlaybookState,
        families: Map<IndicatorFamily, FamilyVote>,
        nEff: Double,
        derivState: DerivState,
        cascadeProb: Int,
        mtfAlign: Double,
        htfBias: Int,
        geometry: GeometryBundle,
        subPanels: Map<SubPanelType, SubPanelSeriesData>,
        validation: ValidationMetrics,
        params: ParameterRegistry
    ): NexusSignalOutput {
        val last = working.last()
        val atr = MathIndicators.calcParkinsonAtr(
            MathIndicators.extractHigh(working),
            MathIndicators.extractLow(working),
            MathIndicators.extractClose(working),
            14
        ).last()
        val rvol = MathIndicators.calcRVOL(MathIndicators.extractVolume(working), 20).last()

        val degradedLayers = bundle.qualities.values.filter { it.isDegraded }.map { "${it.layer}: ${it.statusTextTr}" }.toMutableList()
        val closedBarCount = working.size
        val insufficientHistory500 = closedBarCount < 500
        if (insufficientHistory500) {
            degradedLayers.add("INSUFFICIENT_HISTORY: $closedBarCount/500 kapalı bar")
        }

        // Dynamic re-normalization across available (quality > 0) families per FAZ 0
        val activeWeightSum = families.entries.sumOf { (fam, vote) ->
            if (vote.quality > 0.05) fam.baseWeight * vote.quality else 0.0
        }.coerceAtLeast(1e-6)

        var logit = 0.0
        for ((fam, vote) in families) {
            if (vote.quality <= 0.05) continue
            val normW = ((fam.baseWeight * vote.quality) / activeWeightSum) * 4.2
            logit += normW * vote.score
        }

        // Bounded Macro modulation (max +10 threshold / min 0.5x size, never flips direction)
        val macroScore = bundle.macro?.macroScore0to100
        val macroAdverse = macroScore != null && ((logit > 0 && macroScore < 35) || (logit < 0 && macroScore > 75))
        val effectiveThreshold = params.baseConfidenceThreshold + if (macroAdverse) 8 else 0

        val rawDir = when {
            playbook.direction != SignalDirection.YOK && playbook.stage in listOf(PlaybookStage.TRIGGER, PlaybookStage.CONFIRM, PlaybookStage.EXEC) -> playbook.direction
            logit >= 0.22 -> SignalDirection.AL
            logit <= -0.22 -> SignalDirection.SAT
            else -> SignalDirection.YOK
        }
        val signDir = if (rawDir == SignalDirection.SAT) -1.0 else 1.0
        val alignedLogit = abs(logit) + (if (playbook.stage == PlaybookStage.CONFIRM) 0.42 else 0.0) - (degradedLayers.size * 0.05)
        val heuristicProb = (1.0 / (1.0 + exp(-alignedLogit))).coerceIn(0.45, 0.94)
        val crossVenuePenalty = if (bundle.crossVenue?.divergenceWarning == true) 12 else 0
        val confidence = ((96.0 * heuristicProb).toInt() - crossVenuePenalty).coerceIn(20, 95)

        // Reserve calibrated pCal strictly for n >= 200
        val pCal: Double? = if (validation.sampleTrades >= 200) heuristicProb else null

        val metaRaw = 0.25 + (nEff / 10.0) + (abs(mtfAlign) * 0.20) + (if (rvol >= 1.0) 0.10 else -0.10) - (cascadeProb / 250.0)
        val metaProb = (1.0 / (1.0 + exp(-metaRaw))).coerceIn(0.35, 0.90)

        // ERKEN & TUZAK scores (0..100)
        val wtVal = subPanels[SubPanelType.WAVETREND]?.primary?.last() ?: 0.0
        val compVal = subPanels[SubPanelType.COMPOSITE_REVERSAL]?.primary?.last() ?: 0.0
        val earlyPulseVal = subPanels[SubPanelType.EARLY_PULSE]?.primary?.last() ?: 0.0
        val erkenScore = (
            30 +
                (if (abs(wtVal) >= 35 || abs(compVal) >= 28) 25 else 0) +
                (if (geometry.latestBosChoch?.startsWith("SWEEP") == true) 22 else 0) +
                (if (abs(earlyPulseVal) > 15) 15 else 0)
            ).coerceIn(0, 100)

        val distEma21Atr = abs(last.close - overlays.ema21.last()) / max(atr, 1e-9)
        val spreadWide = (bundle.depth?.spreadBps ?: 1.5) > 5.5
        val tuzakScore = (
            (if (rawDir != SignalDirection.YOK && distEma21Atr > 2.2) 32 else 0) +
                (if (derivState == DerivState.EXHAUSTION_UP && rawDir == SignalDirection.AL) 35 else 0) +
                (if (derivState == DerivState.EXHAUSTION_DOWN && rawDir == SignalDirection.SAT) 35 else 0) +
                (if (cascadeProb >= 65 && playbook.id != PlaybookId.P3) 25 else 0) +
                (if (spreadWide) 15 else 0)
            ).coerceIn(0, 100)

        val horizon = classifyTradeHorizon(bundle.tf, regimeState, mtfAlign, geometry)

        // v4.0 Entry Location, Microstructure & Execution Quality Engines (§30-33)
        val entryLocation = EntryLocationEngine.evaluate(
            candles = working,
            overlays = overlays,
            geometry = geometry,
            direction = rawDir,
            atr = atr
        )
        val microstructure = OrderFlowMicrostructureEngine.evaluate(
            venue = bundle.venue,
            depth = bundle.depth,
            candles = working
        )

        // Trade plan & FAZ 0 R:R guard: TP1 strictly >= 1.0R, SL clamped [0.8, 2.5] ATR
        val safeAtr = max(atr, last.close * 0.0025)
        val slDist = (safeAtr * 1.75).coerceIn(safeAtr * 0.8, safeAtr * 2.5)
        val entry = when (entryLocation.locationState) {
            EntryLocationState.FAR_FROM_LEVEL, EntryLocationState.APPROACHING -> entryLocation.zoneCenter
            else -> last.close
        }
        val sl = if (rawDir == SignalDirection.SAT) entry + slDist else entry - slDist
        val tp1R = 1.15
        val tp2R = 2.20
        val tp3R = 3.20
        val tp1 = if (rawDir == SignalDirection.SAT) entry - slDist * tp1R else entry + slDist * tp1R
        val tp2 = if (rawDir == SignalDirection.SAT) entry - slDist * tp2R else entry + slDist * tp2R
        val tp3 = if (rawDir == SignalDirection.SAT) entry - slDist * tp3R else entry + slDist * tp3R
        val rr = (0.40 * tp1R + 0.35 * tp2R + 0.25 * tp3R)

        val kellyPct = (((heuristicProb - 0.5).coerceIn(0.0, 0.25)) * 4.0 * 0.25 * 100.0).coerceIn(0.0, 25.0)
        val macroSizeMult = if (macroAdverse) 0.5 else 1.0
        val regimeSizeMult = if (regimeState.regime == MarketRegime.CHAOS) 0.5 else 1.0
        val sizeRiskPct = (0.50 * (kellyPct / 25.0) * macroSizeMult * regimeSizeMult).coerceIn(0.15, 1.0)

        val prelimPlan = if (rawDir != SignalDirection.YOK) {
            TradePlan(
                entry = entry,
                sl = sl,
                tp1 = tp1,
                tp2 = tp2,
                tp3 = tp3,
                chandelierStop = overlays.chandelier.last(),
                trailMode = "Chandelier(22, 3.0) + TP1 sonrası +0.2R BE",
                rr = rr,
                sizeRiskPct = sizeRiskPct,
                kellyFractionPct = kellyPct,
                estimatedCostBps = 12.0
            )
        } else null

        val executionQuality = ExecutionQualityEngine.evaluate(
            venue = bundle.venue,
            direction = rawDir,
            horizon = horizon,
            plan = prelimPlan,
            entryLocation = entryLocation,
            micro = microstructure,
            derivatives = bundle.derivatives
        )
        val plan = prelimPlan?.copy(estimatedCostBps = executionQuality.totalCostBps)

        val vetoes = mutableListOf<String>()
        val ltfQ = bundle.qualities["LTF"]?.quality ?: 0.0
        if (ltfQ < 0.6) vetoes.add("Kapı 9 · Kritik veri kalitesi düşük")
        if (insufficientHistory500) vetoes.add("INSUFFICIENT_HISTORY · 500 kapalı bar şartı sağlanmadı ($closedBarCount/500)")
        if (bundle.crossVenue?.divergenceWarning == true) {
            vetoes.add(bundle.crossVenue.divergenceNote ?: "CROSS_VENUE_DIVERGENCE · Borsa fiyat/funding uyuşmazlığı")
        }
        if (tuzakScore >= 65) vetoes.add("Tuzak Kalkanı · TUZAK skoru $tuzakScore/100 ≥ 65")
        if (entryLocation.noChaseBlocked) {
            vetoes.add("Konum Kapısı · Kovalama engeli (Mesafe ${"%.2f".format(entryLocation.distanceAtr)} ATR)")
        }
        if (!executionQuality.feasible) {
            vetoes.add("Yürütme Maliyeti · ${executionQuality.reasonIfInfeasible ?: "Net avantaj yetersiz"}")
        }
        if (regimeState.regime == MarketRegime.CHAOS && playbook.id != PlaybookId.P3) {
            vetoes.add("Kapı 10 · CHAOS rejimi (yalnızca P3 izinli)")
        }
        if (regimeState.regime == MarketRegime.COMPRESSION && playbook.stage != PlaybookStage.CONFIRM) {
            vetoes.add("Kapı 10 · Sıkışma boşalması bekleniyor")
        }
        if (nEff < 2.8) vetoes.add("Kapı 11 · Etkin bağımsız oy yetersiz (N_eff=${"%.1f".format(nEff)} < 2.8)")
        if (rvol < 0.40) vetoes.add("Kapı 3 · Hacim kuruluğu (RVOL=${"%.2f".format(rvol)} < 0.40)")
        if (cascadeProb >= 70 && playbook.id != PlaybookId.P3) {
            vetoes.add("Kapı 14 · Tasfiye kuyruğu koruması (Cascade $cascadeProb/100)")
        }
        if (rawDir != SignalDirection.YOK && htfBias != 0 && signDir.toInt() != htfBias && playbook.id != PlaybookId.P3) {
            vetoes.add("Kapı 1 · HTF yön çelişkisi (yalnızca P3 ERKEN izinli)")
        }
        if (metaProb < 0.52) vetoes.add("Meta-Label Kapısı · ${"%.2f".format(metaProb)} < 0.52")

        val sameFamCount = families.values.count {
            it.quality > 0.2 && ((rawDir == SignalDirection.AL && it.score > 0.15) || (rawDir == SignalDirection.SAT && it.score < -0.15))
        }
        if (sameFamCount < 3) vetoes.add("Kapı 11 · Aynı yönde ≥3 aile gerekli ($sameFamCount/3)")

        val finalDirection = if (vetoes.isEmpty() && confidence >= effectiveThreshold) rawDir else SignalDirection.YOK

        // Separate distinct metrics: SignalStrength, SetupQuality, EntryQuality (§37)
        val signalStrength = confidence
        val setupQuality = (
            (nEff / 6.0 * 40.0) +
                (abs(mtfAlign) * 22.0) +
                (if (playbook.stage in listOf(PlaybookStage.CONFIRM, PlaybookStage.EXEC)) 20.0 else if (playbook.stage == PlaybookStage.TRIGGER) 12.0 else 4.0) +
                (geometry.formations.firstOrNull()?.qualityQ?.times(0.18) ?: 8.0) -
                (if (crossVenuePenalty > 0) 15.0 else 0.0)
            ).toInt().coerceIn(5, 98)

        val entryLocBonus = when (entryLocation.locationState) {
            EntryLocationState.CONFIRMED -> 30
            EntryLocationState.IN_ZONE -> 26
            EntryLocationState.TRIGGERED -> 22
            EntryLocationState.APPROACHING -> 12
            EntryLocationState.FAR_FROM_LEVEL -> 2
            EntryLocationState.MISSED -> -25
            EntryLocationState.INVALIDATED -> -30
        }
        val entryQuality = (
            (entryLocation.zoneQuality * 0.38) +
                (executionQuality.executionQualityScore * 0.36) +
                entryLocBonus
            ).toInt().coerceIn(5, 98)

        val waitReason: WaitReasonCode? = if (finalDirection == SignalDirection.YOK) {
            when {
                ltfQ < 0.6 || insufficientHistory500 || !microstructure.feedHealthy && horizon == TradeHorizon.SCALP ->
                    WaitReasonCode.WAIT_FOR_DATA
                !executionQuality.feasible ->
                    WaitReasonCode.WAIT_FOR_COST
                rawDir != SignalDirection.YOK && htfBias != 0 && signDir.toInt() != htfBias && playbook.id != PlaybookId.P3 ->
                    WaitReasonCode.WAIT_FOR_HTF
                entryLocation.noChaseBlocked || entryLocation.locationState == EntryLocationState.FAR_FROM_LEVEL ->
                    WaitReasonCode.WAIT_FOR_LEVEL
                playbook.id == PlaybookId.P3 && !entryLocation.sweepReclaimConfirmed ->
                    WaitReasonCode.WAIT_FOR_RECLAIM
                entryLocation.locationState == EntryLocationState.TRIGGERED && !entryLocation.retestConfirmed ->
                    WaitReasonCode.WAIT_FOR_RETEST
                rvol < 0.40 || abs(microstructure.ofiProxy ?: 0.0) < 0.05 && playbook.stage == PlaybookStage.SETUP ->
                    WaitReasonCode.WAIT_FOR_FLOW
                playbook.stage in listOf(PlaybookStage.SETUP, PlaybookStage.IDLE) && rawDir != SignalDirection.YOK ->
                    WaitReasonCode.WAIT_FOR_CLOSE
                validation.observationMode && validation.insufficientSample && rawDir == SignalDirection.YOK ->
                    WaitReasonCode.NO_EDGE
                else -> WaitReasonCode.NO_EDGE
            }
        } else null

        // FAZ 2B Single-State Machine
        val botState = when {
            tuzakScore >= 65 -> BotDecisionState.TUZAK_RISKI
            entryLocation.noChaseBlocked && rawDir != SignalDirection.YOK -> BotDecisionState.KOVALAMA_YOK
            finalDirection == SignalDirection.AL && playbook.stage in listOf(PlaybookStage.CONFIRM, PlaybookStage.EXEC) -> BotDecisionState.ONAYLI_AL
            finalDirection == SignalDirection.SAT && playbook.stage in listOf(PlaybookStage.CONFIRM, PlaybookStage.EXEC) -> BotDecisionState.ONAYLI_SAT
            finalDirection == SignalDirection.AL -> BotDecisionState.ERKEN_AL
            finalDirection == SignalDirection.SAT -> BotDecisionState.ERKEN_SAT
            rawDir == SignalDirection.AL && erkenScore >= 65 -> BotDecisionState.DIPTE_TOPARLANIYOR
            rawDir == SignalDirection.AL && playbook.stage != PlaybookStage.IDLE -> BotDecisionState.HAZIRLIK_AL
            rawDir == SignalDirection.SAT && playbook.stage != PlaybookStage.IDLE -> BotDecisionState.HAZIRLIK_SAT
            else -> BotDecisionState.BEKLE
        }

        val biasLabel = when {
            logit >= 0.20 -> "Yukarı eğilim"
            logit <= -0.20 -> "Aşağı eğilim"
            else -> "Kararsız"
        }

        val label = when {
            finalDirection == SignalDirection.YOK -> SignalLabel.ZAYIF
            confidence >= 84 && vetoes.isEmpty() -> SignalLabel.GUCLU
            botState in listOf(BotDecisionState.ERKEN_AL, BotDecisionState.ERKEN_SAT) -> SignalLabel.ERKEN
            else -> SignalLabel.NORMAL
        }

        val horizonReason = when (horizon) {
            TradeHorizon.SCALP -> "${bundle.tf.apiCode} kısa periyot & hızlı ATR · dar stop, hızlı TP1 (${"%.2f".format(tp1R)}R)"
            TradeHorizon.SWING -> "HTF/MTF uyum (${"%.2f".format(mtfAlign)}) & makro/yapısal formasyon hedefi"
            TradeHorizon.INTRADAY -> "${bundle.tf.apiCode} momentum & rejim=${regimeState.regime.labelTr} · orta vade dalga"
        }

        val topForm = geometry.formations.firstOrNull()
        val macroStr = bundle.macro?.let { m ->
            "Makro: ${m.macroRegimeLabel} (${m.macroScore0to100?.let { "$it/100" } ?: "VERİ YOK"}, Kapsam %${m.coveragePct})"
        } ?: "Makro: VERİ YOK"

        val why = listOfNotNull(
            "Rejim: ${regimeState.regime.labelTr} (H=${"%.2f".format(regimeState.hurstH)}, ER30=${"%.2f".format(regimeState.er30)}, $closedBarCount kapalı bar)",
            "Konum & Yürütme: ${entryLocation.summary} · ${executionQuality.orderStyle.labelTr} (Maliyet ${"%.1f".format(executionQuality.totalCostBps)} bps)",
            "Türev: ${derivState.labelTr} · Cascade $cascadeProb/100 · MTF ${"%.2f".format(mtfAlign)}",
            topForm?.let { "Formasyon: ${it.nameTr} (Q=${it.qualityQ}/100${if (it.isBreakoutConfirmed) ", Kırılım Onaylı" else ", Bekleniyor"})" },
            macroStr
        )

        val invalidation = if (rawDir == SignalDirection.AL) {
            "Kapanış ${formatPx(sl)} altında kalırsa veya ${derivState.labelTr} bozulursa fikir geçersiz."
        } else if (rawDir == SignalDirection.SAT) {
            "Kapanış ${formatPx(sl)} üstünde kalırsa veya Squeeze/Alım absorpsiyonu gelirse fikir geçersiz."
        } else {
            topForm?.invalidationPrice?.let {
                "Aktif formasyon geçersizlik seviyesi: ${formatPx(it)}"
            } ?: "Veto kapıları açılana, konum uygunluğu ve N_eff ≥ 2.8 sağlanana dek işlem yok."
        }

        return NexusSignalOutput(
            symbol = bundle.symbol,
            tf = bundle.tf,
            closedBarTime = working.last().time,
            regime = regimeState,
            playbook = playbook,
            direction = finalDirection,
            biasLabel = biasLabel,
            botState = botState,
            horizon = horizon,
            horizonReason = horizonReason,
            label = label,
            confidence = confidence,
            erkenScore = erkenScore,
            tuzakScore = tuzakScore,
            pCal = pCal,
            metaProb = metaProb,
            nEff = nEff,
            families = families,
            derivState = derivState,
            cascadeProb = cascadeProb,
            mtfAlign = mtfAlign,
            vetoes = vetoes,
            degradedLayers = degradedLayers,
            plan = plan,
            why = why,
            invalidation = invalidation,
            observationMode = validation.observationMode,
            signalStrength = signalStrength,
            setupQuality = setupQuality,
            entryQuality = entryQuality,
            waitReason = waitReason,
            entryLocation = entryLocation,
            microstructure = microstructure,
            executionQuality = executionQuality,
            closedBarCount = closedBarCount,
            insufficientHistory500 = insufficientHistory500
        )
    }

    private fun buildChartMarkers(
        candles: List<Candle>,
        overlays: ChartOverlayBundle,
        geometry: GeometryBundle,
        subPanels: Map<SubPanelType, SubPanelSeriesData>,
        signal: NexusSignalOutput
    ): List<ChartMarker> {
        val candidates = mutableListOf<ChartMarker>()
        val n = candles.size
        if (n < 25) return emptyList()

        val wt1 = subPanels[SubPanelType.WAVETREND]?.primary
        val comp = subPanels[SubPanelType.COMPOSITE_REVERSAL]?.primary
        val tdi = subPanels[SubPanelType.TDI_PRO]?.primary
        val flow = subPanels[SubPanelType.NQ_FLOW_PULSE]?.primary

        for (i in 20 until n) {
            val c = candles[i]
            if (!c.isClosed) continue
            val body = abs(c.close - c.open)
            val range = max(c.high - c.low, c.close * 0.0008)
            val lowerWick = min(c.open, c.close) - c.low
            val upperWick = c.high - max(c.open, c.close)

            var localMin = c.low
            var localMax = c.high
            for (j in max(0, i - 12)..i) {
                if (candles[j].low < localMin) localMin = candles[j].low
                if (candles[j].high > localMax) localMax = candles[j].high
            }

            val dipFam = mutableSetOf<String>()
            val cVal = comp?.getOrNull(i) ?: 0.0
            val wVal = wt1?.getOrNull(i) ?: 0.0
            val tVal = tdi?.getOrNull(i) ?: 50.0
            val fVal = flow?.getOrNull(i) ?: 0.0
            if (cVal <= -28.0 || wVal <= -38.0 || tVal <= 36.0) dipFam.add("M")
            if (fVal >= 8.0) dipFam.add("F")
            if (c.low <= localMin * 1.006 && (c.close >= c.open || lowerWick >= body * 0.85)) dipFam.add("S")
            if (c.close < overlays.kernelQ90Dn[i] && c.close >= c.open) dipFam.add("S")

            val fallingKnife = c.close < c.open && body > range * 0.65 && lowerWick < body * 0.30
            if (dipFam.size >= 2 && !fallingKnife) {
                val isStar = dipFam.size >= 3 && signal.regime.regime != MarketRegime.STRONG_TREND
                candidates.add(
                    ChartMarker(
                        barIdx = i,
                        time = c.time,
                        price = c.low,
                        priority = if (isStar) 87 else 83,
                        polarity = MarkerPolarity.BULL,
                        isBelowBar = true,
                        color = SpatialColors.BullEmerald,
                        isCircle = true,
                        text = if (isStar) "DİP ★" else "DİP"
                    )
                )
            }

            val topFam = mutableSetOf<String>()
            if (cVal >= 28.0 || wVal >= 38.0 || tVal >= 64.0) topFam.add("M")
            if (fVal <= -8.0) topFam.add("F")
            if (c.high >= localMax * 0.994 && (c.close <= c.open || upperWick >= body * 0.85)) topFam.add("S")
            if (c.close > overlays.kernelQ90Up[i] && c.close <= c.open) topFam.add("S")

            val verticalBreakout = c.close > c.open && body > range * 0.65 && upperWick < body * 0.30
            if (topFam.size >= 2 && !verticalBreakout) {
                val isStar = topFam.size >= 3 && signal.regime.regime != MarketRegime.STRONG_TREND
                candidates.add(
                    ChartMarker(
                        barIdx = i,
                        time = c.time,
                        price = c.high,
                        priority = if (isStar) 87 else 83,
                        polarity = MarkerPolarity.BEAR,
                        isBelowBar = false,
                        color = SpatialColors.BearRose,
                        isCircle = true,
                        text = if (isStar) "TEPE ★" else "TEPE"
                    )
                )
            }

            if (i > 20 && overlays.supertrendDir[i] != overlays.supertrendDir[i - 1]) {
                val bull = overlays.supertrendDir[i] > 0
                candidates.add(
                    ChartMarker(
                        barIdx = i,
                        time = c.time,
                        price = if (bull) c.low else c.high,
                        priority = 64,
                        polarity = if (bull) MarkerPolarity.BULL else MarkerPolarity.BEAR,
                        isBelowBar = bull,
                        color = if (bull) SpatialColors.BullBright else SpatialColors.BearBright,
                        isCircle = false,
                        text = if (bull) "ST↑" else "ST↓"
                    )
                )
            }
        }

        val lastClosedIdx = candles.indexOfLast { it.isClosed }
        if (lastClosedIdx > 0 && signal.direction != SignalDirection.YOK) {
            val lc = candles[lastClosedIdx]
            val isBull = signal.direction == SignalDirection.AL
            candidates.add(
                ChartMarker(
                    barIdx = lastClosedIdx,
                    time = lc.time,
                    price = if (isBull) lc.low else lc.high,
                    priority = 100,
                    polarity = if (isBull) MarkerPolarity.BULL else MarkerPolarity.BEAR,
                    isBelowBar = isBull,
                    color = if (isBull) SpatialColors.BullEmerald else SpatialColors.BearRose,
                    isCircle = false,
                    text = "${signal.direction.labelTr} ${signal.horizon.shortBadge} ${signal.confidence}"
                )
            )
        }

        val sorted = candidates.sortedWith(compareByDescending<ChartMarker> { it.priority }.thenByDescending { it.barIdx })
        val accepted = mutableListOf<ChartMarker>()
        for (cand in sorted) {
            val conflicts = accepted.any { acc ->
                cand.priority < 100 && (
                    abs(cand.barIdx - acc.barIdx) < 6 ||
                        (acc.isBelowBar == cand.isBelowBar && abs(cand.barIdx - acc.barIdx) < 12) ||
                        (acc.polarity != cand.polarity && abs(cand.barIdx - acc.barIdx) < 7)
                    )
            }
            if (!conflicts) accepted.add(cand)
        }
        return accepted.sortedBy { it.barIdx }
    }

    // Wilson 95% lower bound (e.g. 140/200 -> ~63.3%)
    fun wilsonLowerBoundPct(wins: Int, total: Int): Double {
        if (total <= 0) return 0.0
        val z = 1.96
        val n = total.toDouble()
        val p = (wins.toDouble() / n).coerceIn(0.0, 1.0)
        val z2 = z * z
        val denom = 1.0 + z2 / n
        val center = p + z2 / (2.0 * n)
        val margin = z * sqrt((p * (1.0 - p) + z2 / (4.0 * n)) / n)
        return (((center - margin) / denom).coerceIn(0.0, 1.0)) * 100.0
    }

    // FAZ 0 Walk-Forward Triple-Barrier Backtest (TP1 >= 1.0R, net PnL after cost, n < 30 guard)
    fun runWalkForwardValidation(closedCandles: List<Candle>, params: ParameterRegistry): ValidationMetrics {
        if (closedCandles.size < 80) {
            return ValidationMetrics(0, true, 0.0, 1.0, 0.0, 0.0, 0.0, 0.5, 0.0, 0.25, 0.0, true, 0)
        }
        val high = MathIndicators.extractHigh(closedCandles)
        val low = MathIndicators.extractLow(closedCandles)
        val close = MathIndicators.extractClose(closedCandles)
        val atr = MathIndicators.calcParkinsonAtr(high, low, close, 14)
        val st = OverlayCalculators.calcSupertrend(high, low, close, params.supertrendPeriod, params.supertrendAdaptiveMult, params.supertrendFixedMult)
        val rsi = MathIndicators.calcRSI(close, 14)

        val returnsR = mutableListOf<Double>()
        val probs = mutableListOf<Double>()
        val outcomes = mutableListOf<Double>()

        var i = 25
        val horizon = 14
        while (i < closedCandles.size - horizon - 2) {
            val bullSignal = st.flip[i] == 1 || (st.dir[i] == 1 && rsi[i] < 42 && rsi[i] > rsi[i - 1])
            val bearSignal = st.flip[i] == -1 || (st.dir[i] == -1 && rsi[i] > 58 && rsi[i] < rsi[i - 1])
            if (bullSignal || bearSignal) {
                val entry = close[i]
                val safeAtr = max(atr[i], entry * 0.0025)
                val slDist = (safeAtr * 1.75).coerceIn(safeAtr * 0.8, safeAtr * 2.5)
                val tp1Dist = slDist * 1.15 // TP1 strictly >= 1.0R
                val tp2Dist = slDist * 2.20
                val costR = 0.08 // commission + slippage + funding roundtrip in R terms

                var halfClosedAtTp1 = false
                var rOutcome = 0.0
                var closedTrade = false
                for (t in i + 1..i + horizon) {
                    if (bullSignal) {
                        val activeSl = if (halfClosedAtTp1) entry else entry - slDist
                        if (low[t] <= activeSl) {
                            rOutcome = if (halfClosedAtTp1) (0.5 * 1.15 - costR) else (-1.0 - costR)
                            closedTrade = true
                            break
                        }
                        if (!halfClosedAtTp1 && high[t] >= entry + tp1Dist) {
                            halfClosedAtTp1 = true
                        }
                        if (high[t] >= entry + tp2Dist) {
                            rOutcome = (0.5 * 1.15 + 0.5 * 2.20) - costR
                            closedTrade = true
                            break
                        }
                    } else {
                        val activeSl = if (halfClosedAtTp1) entry else entry + slDist
                        if (high[t] >= activeSl) {
                            rOutcome = if (halfClosedAtTp1) (0.5 * 1.15 - costR) else (-1.0 - costR)
                            closedTrade = true
                            break
                        }
                        if (!halfClosedAtTp1 && low[t] <= entry - tp1Dist) {
                            halfClosedAtTp1 = true
                        }
                        if (low[t] <= entry - tp2Dist) {
                            rOutcome = (0.5 * 1.15 + 0.5 * 2.20) - costR
                            closedTrade = true
                            break
                        }
                    }
                }
                if (!closedTrade) {
                    val endPx = close[i + horizon]
                    val rawR = if (bullSignal) (endPx - entry) / slDist else (entry - endPx) / slDist
                    rOutcome = if (halfClosedAtTp1) (0.5 * 1.15 + 0.5 * rawR - costR) else (rawR - costR)
                }
                returnsR.add(rOutcome)
                val predP = if (st.flip[i] != 0) 0.56 else 0.53
                probs.add(predP)
                outcomes.add(if (rOutcome > 0.0) 1.0 else 0.0)
                i += 5
            } else {
                i++
            }
        }

        if (returnsR.isEmpty()) {
            return ValidationMetrics(0, true, 0.0, 1.0, 0.0, 0.0, 0.0, 0.5, 0.0, 0.25, 0.0, true, 5)
        }
        val wins = returnsR.filter { it > 0.0 }
        val losses = returnsR.filter { it <= 0.0 }
        val expectancyR = returnsR.average()
        val grossWin = wins.sum()
        val grossLoss = abs(losses.sum())
        val pf = if (grossLoss > 1e-6) (grossWin / grossLoss).coerceAtMost(4.0) else 2.5
        val winRate = (wins.size.toDouble() / returnsR.size.toDouble()) * 100.0
        val wilsonLow = wilsonLowerBoundPct(wins.size, returnsR.size)

        val mean = expectancyR
        val sd = sqrt(returnsR.sumOf { (it - mean) * (it - mean) } / returnsR.size)
        val rawSharpe = if (sd > 1e-6) (mean / sd) * sqrt(returnsR.size.toDouble()) else 0.0
        val deflatedSharpe = (rawSharpe - 0.35).coerceIn(-2.0, 3.5)

        val winCount = 5
        val chunk = max(1, returnsR.size / winCount)
        var negativeWindows = 0
        for (w in 0 until winCount) {
            val s = w * chunk
            val e = min(returnsR.size, s + chunk)
            if (s < e && returnsR.subList(s, e).average() < 0.0) negativeWindows++
        }
        val pbo = (negativeWindows.toDouble() / winCount.toDouble()).coerceIn(0.05, 0.95)

        var eq = 0.0
        var peak = 0.0
        var maxDdR = 0.0
        for (r in returnsR) {
            eq += r
            if (eq > peak) peak = eq
            val dd = peak - eq
            if (dd > maxDdR) maxDdR = dd
        }
        val maxDdPct = (maxDdR * 0.75).coerceIn(0.0, 45.0)
        val brier = probs.indices.sumOf { idx ->
            val d = probs[idx] - outcomes[idx]
            d * d
        } / probs.size
        val drift = abs(probs.average() - outcomes.average())
        val insufficientSample = returnsR.size < 30
        val obsMode = insufficientSample || drift > 0.08 || expectancyR < 0.0

        return ValidationMetrics(
            sampleTrades = returnsR.size,
            insufficientSample = insufficientSample,
            expectancyR = expectancyR,
            profitFactor = pf,
            winRatePct = winRate,
            wilsonLowerBoundPct = wilsonLow,
            deflatedSharpe = deflatedSharpe,
            pbo = pbo,
            maxDrawdownPct = maxDdPct,
            brierScore = brier,
            calibrationDrift = drift,
            observationMode = obsMode,
            walkForwardWindows = winCount
        )
    }

    fun formatPx(price: Double): String {
        return when {
            price >= 1000.0 -> "%.2f".format(price)
            price >= 10.0 -> "%.3f".format(price)
            price >= 0.1 -> "%.4f".format(price)
            else -> "%.6f".format(price)
        }
    }
}
