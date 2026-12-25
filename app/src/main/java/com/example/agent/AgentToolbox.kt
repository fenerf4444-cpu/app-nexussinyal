package com.example.agent

import com.example.engine.NexusDecisionEngine
import com.example.engine.RiskEvaluation
import com.example.engine.RiskGovernor
import com.example.engine.StabilityEngine
import com.example.engine.StabilityResult
import com.example.model.ActivePosition
import com.example.model.AgentLifecycleState
import com.example.model.EngineSnapshot
import com.example.model.EntryLocationState
import com.example.model.EvidenceStatus
import com.example.model.JournalEntry
import com.example.model.JournalOutcome
import com.example.model.MarketBundle
import com.example.model.MarketStatePacket
import com.example.model.OrderExecutionStyle
import com.example.model.ParameterRegistry
import com.example.model.PerformanceSummary
import com.example.model.PlaybookPerformance
import com.example.model.RiskSettings
import com.example.model.ScannerHit
import com.example.model.SignalDirection
import com.example.model.TradeCall
import com.example.model.TradeHorizon
import com.example.model.TradeTarget
import com.example.model.WaitReasonCode
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

/**
 * §1, §2 & §8 Perception Tool Wrapper + TradeCall Assembler + Learning Loop Telemetry
 */
object AgentToolbox {

    fun assembleTradeCall(
        bundle: MarketBundle,
        snapshot: EngineSnapshot,
        params: ParameterRegistry,
        settings: RiskSettings,
        openPositions: List<ActivePosition>,
        journal: List<JournalEntry>,
        aiOnline: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<TradeCall, MarketStatePacket> {
        val riskEval = RiskGovernor.evaluate(bundle, snapshot, settings, openPositions, journal, nowMs)
        val stability = StabilityEngine.evaluate(snapshot, riskEval.approved, openPositions, nowMs)
        val packet = buildMarketStatePacket(bundle, snapshot, riskEval, journal)

        val sig = snapshot.signal
        val plan = sig.plan
        val lastPrice = bundle.ticker?.lastPrice ?: bundle.ltfCandles.lastOrNull()?.close ?: 0.0
        val entry = plan?.entry ?: lastPrice
        val sl = plan?.sl ?: (if (sig.direction == SignalDirection.SAT) entry * 1.015 else entry * 0.985)
        val halfSpread = max(entry * 0.0008, abs(entry - sl) * 0.08)
        val entryZone = (entry - halfSpread) to (entry + halfSpread)

        val targets = if (plan != null) {
            listOf(
                TradeTarget(plan.tp1, 50),
                TradeTarget(plan.tp2, 30),
                TradeTarget(plan.tp3, 20)
            )
        } else {
            emptyList()
        }

        val reasons = buildDefaultReasons(bundle, snapshot, riskEval).take(3)
        val risks = buildDefaultRisks(bundle, snapshot, riskEval, stability).take(2)
        val conflicts = snapshot.evidenceMatrix
            .filter { it.status == EvidenceStatus.CELISKI }
            .map { "${it.name}: ${it.detail}" }
            .take(4)

        val expectedDuration = when (sig.horizon) {
            TradeHorizon.SCALP -> "15–120 dk (5m/15m)"
            TradeHorizon.INTRADAY -> "2–12 saat (1h)"
            TradeHorizon.SWING -> "1–7 gün (4h/1D)"
        }

        val sizeHint = "${"%.0f".format(riskEval.sizeUsd)} USDT (${riskEval.recommendedLeverage}x · Risk %${"%.2f".format(settings.riskPerTradePct)})"
        val htfBiasStr = when {
            sig.mtfAlign >= 0.25 -> "Yukarı (${"%+.2f".format(sig.mtfAlign)})"
            sig.mtfAlign <= -0.25 -> "Aşağı (${"%+.2f".format(sig.mtfAlign)})"
            else -> "Kararsız (${"%+.2f".format(sig.mtfAlign)})"
        }

        val effectiveSide = if (!riskEval.approved || stability.lifecycleState == AgentLifecycleState.IZLE || stability.lifecycleState == AgentLifecycleState.SOGUMA) {
            SignalDirection.YOK
        } else {
            stability.stableDirection
        }

        val ciHalf = sig.pCal?.let { 0.06 }
        val ciPair = if (sig.pCal != null && ciHalf != null) {
            (sig.pCal - ciHalf).coerceIn(0.0, 1.0) to (sig.pCal + ciHalf).coerceIn(0.0, 1.0)
        } else null to null

        val execReport = sig.executionQuality
        val locReport = sig.entryLocation
        val nextCondition = when {
            effectiveSide != SignalDirection.YOK && execReport != null ->
                "${execReport.orderStyle.labelTr} · Beklenen dolum: ${NexusDecisionEngine.formatPx(execReport.expectedFillLow)}–${NexusDecisionEngine.formatPx(execReport.expectedFillHigh)}"
            sig.waitReason == WaitReasonCode.WAIT_FOR_LEVEL && locReport != null ->
                "Beklenen bölge: ${locReport.zoneKind} [${NexusDecisionEngine.formatPx(locReport.zoneLow)}–${NexusDecisionEngine.formatPx(locReport.zoneHigh)}]"
            sig.waitReason != null -> sig.waitReason.labelTr
            else -> riskEval.vetoReasons.firstOrNull() ?: "Net tetik bekleniyor."
        }

        val tradeCall = TradeCall(
            id = "${sig.symbol}_${sig.tf.apiCode}_${sig.closedBarTime}",
            asOfUtc = formatUtc(nowMs),
            symbol = sig.symbol,
            side = effectiveSide,
            mode = sig.horizon,
            state = stability.lifecycleState,
            entryZone = entryZone,
            entryType = execReport?.orderStyle?.code ?: if (sig.horizon == TradeHorizon.SCALP) "LIMIT" else "LADDER",
            stop = sl,
            targets = targets,
            leverage = riskEval.recommendedLeverage,
            liqPrice = riskEval.liqPrice,
            riskPct = settings.riskPerTradePct.coerceIn(0.1, 1.0),
            sizeHint = sizeHint,
            sizeUsd = riskEval.sizeUsd,
            maxLossUsd = riskEval.maxLossUsd,
            score = sig.confidence,
            smoothedScore = stability.smoothedScore,
            scoreJumpUncertain = stability.scoreJumpUncertain,
            calibratedP = sig.pCal,
            ciP = ciPair,
            netEvR = riskEval.netEvR,
            netRr = riskEval.netRr,
            validUntilUtc = formatUtc(stability.validUntilMs),
            validUntilMs = stability.validUntilMs,
            invalidation = sig.invalidation,
            expectedDuration = expectedDuration,
            reasons = reasons,
            risks = risks,
            conflicts = conflicts,
            playbookId = sig.playbook.id.name,
            patterns = snapshot.geometry.formations.take(3).map { it.nameTr to it.qualityQ },
            regime = sig.regime.regime.labelTr,
            htfBias = htfBiasStr,
            dataQuality = riskEval.dataQualityScore,
            degradedLayers = sig.degradedLayers,
            lastChange = stability.lastChange,
            strategyVersion = "nexus_quant_v4",
            configHash = shortHash(params.toString()),
            inputHash = packet.inputHash,
            vetoed = !riskEval.approved,
            vetoReasons = riskEval.vetoReasons,
            flipRate24h = stability.flipRate24h,
            aiOnline = aiOnline,
            aiApproved = false,
            venue = bundle.venue,
            signalStrength = sig.signalStrength,
            setupQuality = sig.setupQuality,
            entryQuality = sig.entryQuality,
            waitReason = sig.waitReason,
            entryLocationState = locReport?.locationState ?: EntryLocationState.FAR_FROM_LEVEL,
            orderStyle = execReport?.orderStyle ?: OrderExecutionStyle.PASSIVE_LIMIT,
            expectedFillRange = execReport?.let { it.expectedFillLow to it.expectedFillHigh },
            maxSlippageBps = execReport?.maxSlippageBps ?: 12.0,
            feeAssumptionLabel = execReport?.feeAssumptionLabel ?: "ASSUMED_FEE (Maker 2 bps / Taker 5 bps)",
            nextConditionTr = nextCondition,
            crossVenueSummary = bundle.crossVenue?.summaryText ?: "Tek borsa görünümü",
            closedBarCount = sig.closedBarCount,
            insufficientHistory500 = sig.insufficientHistory500,
            priceBasisTag = "LAST/MARK (${bundle.venue.code})"
        )
        return tradeCall to packet
    }

    fun buildMarketStatePacket(
        bundle: MarketBundle,
        snapshot: EngineSnapshot,
        riskEval: RiskEvaluation,
        journal: List<JournalEntry>
    ): MarketStatePacket {
        val sig = snapshot.signal
        val lastPrice = bundle.ticker?.lastPrice ?: bundle.ltfCandles.lastOrNull()?.close ?: 0.0
        val familySummary = sig.families.entries.associate { (fam, vote) ->
            fam.code to "${"%+.2f".format(vote.score)} (${vote.summary})"
        }
        val derivSummary = "${sig.derivState.labelTr} | Cascade ${sig.cascadeProb}/100 | " +
            (bundle.derivatives?.let {
                "OIΔ=${"%+.1f".format(it.oiDeltaPct)}%, Fund=${"%.2f".format(it.fundingBps)}bps, L/S=${"%.2f".format(it.longShortRatio)}"
            } ?: "Türev VERİ YOK")
        val macroSummary = bundle.macro?.let { m ->
            "${m.macroRegimeLabel} | ${m.altRotationLabel} | BTC.D=${m.btcDominancePct?.let { "%.1f%%".format(it) } ?: "YOK"} | " +
                "USDT.D=${m.usdtDominancePct?.let { "%.2f%%".format(it) } ?: "YOK"} | DVOL=${m.btcDvol?.let { "%.1f".format(it) } ?: "YOK"} | Kapsam %${m.coveragePct}"
        } ?: "Makro VERİ YOK"

        val forms = snapshot.geometry.formations.take(4).map {
            "${it.nameTr} (Q=${it.qualityQ}, ${if (it.isBreakoutConfirmed) "Onaylı" else "Bekle"})"
        }

        val levels = buildString {
            snapshot.geometry.latestBosChoch?.let { append("Yapı=$it; ") }
            val srTop = snapshot.geometry.srZones.take(3).joinToString(",") { "${it.label}@${NexusDecisionEngine.formatPx(it.mid)}" }
            if (srTop.isNotEmpty()) append("S/R=[$srTop]; ")
            snapshot.geometry.volumeProfile?.let {
                append("POC=${NexusDecisionEngine.formatPx(it.poc)} VAH=${NexusDecisionEngine.formatPx(it.vah)} VAL=${NexusDecisionEngine.formatPx(it.valPrice)}")
            }
        }.ifBlank { "Ana seviye taraması sürüyor" }

        // Family-deduplicated signal events instead of dumping all 24 raw series
        val signalEvents = sig.families.values
            .filter { abs(it.score) >= 0.25 }
            .sortedByDescending { abs(it.score) }
            .take(6)
            .map { "${it.family.titleTr}: ${it.summary} (${"%+.2f".format(it.score)})" }

        val similarNote = findSimilarSetups(sig.playbook.id.name, sig.horizon, journal)
        val rawForHash = "${sig.symbol}|${sig.tf.apiCode}|${sig.closedBarTime}|${sig.confidence}|${sig.direction}|${riskEval.approved}|${sig.derivState}|${bundle.macro?.macroScore0to100}|${sig.closedBarCount}|${bundle.crossVenue?.priceDispersionBps?.toInt()}"
        val inputHash = shortHash(rawForHash)

        return MarketStatePacket(
            symbol = sig.symbol,
            tf = sig.tf.apiCode,
            closedBarTime = sig.closedBarTime,
            lastPrice = lastPrice,
            regime = sig.regime.regime.labelTr,
            htfBias = "%+.2f".format(sig.mtfAlign),
            mtfAlign = sig.mtfAlign,
            nEff = sig.nEff,
            dataQuality = riskEval.dataQualityScore,
            degradedLayers = sig.degradedLayers,
            familySummary = familySummary,
            derivSummary = derivSummary,
            macroSummary = macroSummary,
            formationsSummary = forms,
            levelsSummary = levels,
            signalEventsSummary = signalEvents,
            similarSetupsNote = similarNote,
            inputHash = inputHash,
            venueContextSummary = bundle.crossVenue?.summaryText ?: bundle.venue.labelTr,
            entryLocationSummary = sig.entryLocation?.summary ?: "",
            microstructureSummary = sig.microstructure?.summary ?: "",
            executionCostSummary = sig.executionQuality?.let {
                "${it.orderStyle.labelTr} | Toplam Maliyet ${"%.1f".format(it.totalCostBps)} bps | ${it.feeAssumptionLabel}"
            } ?: "",
            waitReasonCode = sig.waitReason?.code,
            closedBarCount = sig.closedBarCount
        )
    }

    fun findSimilarSetups(playbookId: String, horizon: TradeHorizon, journal: List<JournalEntry>): String {
        val matches = journal.filter { it.playbookId == playbookId && it.horizon == horizon }
        if (matches.size < 5) {
            return "Yetersiz geçmiş (${matches.size} kayıt; güvenilir eşleşme için ≥5 gerekli)"
        }
        val wins = matches.count { it.realizedR > 0 }
        val avgR = matches.map { it.realizedR }.average()
        val wr = (wins.toDouble() / matches.size) * 100.0
        return "${matches.size} benzer işlem · İsabet %${"%.0f".format(wr)} · Ort. ${"%+.2f".format(avgR)}R"
    }

    fun rankScannerOpportunities(hits: List<ScannerHit>): List<ScannerHit> {
        return hits
            .filter { it.botState.isActionable && it.score >= 62 }
            .sortedByDescending { hit ->
                val pScore = (hit.score / 100.0)
                val evFactor = max(0.2, hit.netEvR + 0.5)
                pScore * evFactor
            }
            .take(3)
    }

    fun computePerformanceSummary(
        journal: List<JournalEntry>,
        capitalUsd: Double,
        flipRate24h: Int,
        nowMs: Long = System.currentTimeMillis()
    ): PerformanceSummary {
        val closed = journal.filter { it.outcome != JournalOutcome.EXPIRED }
        val total = closed.size
        val wins = closed.count { it.realizedR > 0 }
        val losses = closed.count { it.realizedR < 0 }
        val winRate = if (total > 0) wins * 100.0 / total else 0.0
        val totalR = closed.sumOf { it.realizedR }
        val avgR = if (total > 0) totalR / total else 0.0

        var peakEq = capitalUsd
        var eq = capitalUsd
        var maxDd = 0.0
        closed.sortedBy { it.closedAtMs }.forEach { e ->
            eq += e.realizedUsd
            if (eq > peakEq) peakEq = eq
            val dd = if (peakEq > 0) (peakEq - eq) / peakEq * 100.0 else 0.0
            if (dd > maxDd) maxDd = dd
        }

        val dayCutoff = nowMs - 86_400_000L
        val dailyLossUsedPct = closed
            .filter { it.closedAtMs >= dayCutoff && it.realizedUsd < 0 }
            .sumOf { abs(it.realizedUsd) } / max(capitalUsd, 1.0) * 100.0

        var consecutiveSl = 0
        for (item in closed.sortedByDescending { it.closedAtMs }) {
            if (item.outcome == JournalOutcome.SL) consecutiveSl++ else break
        }

        val brier = if (total >= 20) {
            closed.map { entry ->
                val p = (entry.scoreAtEntry / 100.0).coerceIn(0.05, 0.95)
                val y = if (entry.realizedR > 0) 1.0 else 0.0
                (p - y).pow(2)
            }.average()
        } else null

        val pbStats = closed.groupBy { it.playbookId }.map { (pb, items) ->
            val pbWins = items.count { it.realizedR > 0 }
            val pbAvgR = items.map { it.realizedR }.average()
            PlaybookPerformance(
                playbookId = pb,
                trades = items.size,
                winRatePct = pbWins * 100.0 / items.size,
                avgR = pbAvgR,
                totalR = items.sumOf { it.realizedR },
                inObservation = items.size >= 8 && pbAvgR < -0.15
            )
        }.sortedByDescending { it.trades }

        return PerformanceSummary(
            totalTrades = total,
            wins = wins,
            losses = losses,
            winRatePct = winRate,
            totalR = totalR,
            avgR = avgR,
            maxDrawdownPct = maxDd,
            flipRate24h = flipRate24h,
            brierScore = brier,
            calibrationReady = total >= 200,
            dailyLossUsedPct = dailyLossUsedPct,
            consecutiveSlCount = consecutiveSl,
            playbookStats = pbStats
        )
    }

    private fun buildDefaultReasons(
        bundle: MarketBundle,
        snapshot: EngineSnapshot,
        riskEval: RiskEvaluation
    ): List<String> {
        val sig = snapshot.signal
        val list = mutableListOf<String>()
        list.add("${sig.playbook.id.titleTr} · Rejim: ${sig.regime.regime.labelTr} (N_eff=${"%.1f".format(sig.nEff)})")
        val topForm = snapshot.geometry.formations.firstOrNull()
        if (topForm != null) {
            list.add("Formasyon: ${topForm.nameTr} (Q=${topForm.qualityQ}${if (topForm.isBreakoutConfirmed) ", Onaylı" else ""})")
        } else if (snapshot.geometry.latestBosChoch != null) {
            list.add("Yapısal Tetik: ${snapshot.geometry.latestBosChoch} · MTF=${"%+.2f".format(sig.mtfAlign)}")
        } else {
            list.add("MTF Hiza=${"%+.2f".format(sig.mtfAlign)} · Türev: ${sig.derivState.labelTr}")
        }
        val macroTxt = bundle.macro?.let { "${it.macroRegimeLabel} (${it.altRotationLabel})" } ?: "Makro VERİ YOK"
        list.add("Net R:R=${"%.2f".format(riskEval.netRr)} · EV=${"%+.2f".format(riskEval.netEvR)}R · $macroTxt")
        return list
    }

    private fun buildDefaultRisks(
        bundle: MarketBundle,
        snapshot: EngineSnapshot,
        riskEval: RiskEvaluation,
        stability: StabilityResult
    ): List<String> {
        val list = mutableListOf<String>()
        if (riskEval.vetoReasons.isNotEmpty()) {
            list.add("Veto: ${riskEval.vetoReasons.first()}")
        } else if (snapshot.signal.tuzakScore >= 40) {
            list.add("Tuzak riski ${snapshot.signal.tuzakScore}/100 · Sıkı stop veya likidite süpürmesi dikkat")
        } else if (bundle.macro == null || snapshot.signal.degradedLayers.isNotEmpty()) {
            list.add("Kısmi veri (${snapshot.signal.degradedLayers.firstOrNull() ?: "Makro"}) · Kaldıraç sınırlandı")
        } else {
            list.add("Cascade riski ${snapshot.signal.cascadeProb}/100 · Geçersizlik: ${snapshot.signal.invalidation}")
        }
        if (stability.scoreJumpUncertain) {
            list.add("Son barda ani skor sıçraması (>12 puan) · belirsizlik etiketi aktif")
        } else {
            list.add("Maks. kayıp $${"%.2f".format(riskEval.maxLossUsd)} · Liq: ${NexusDecisionEngine.formatPx(riskEval.liqPrice)}")
        }
        return list
    }

    private fun formatUtc(ms: Long): String {
        val sdf = SimpleDateFormat("HH:mm 'UTC'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(ms))
    }

    private fun shortHash(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return bytes.take(6).joinToString("") { "%02x".format(it) }
    }
}
