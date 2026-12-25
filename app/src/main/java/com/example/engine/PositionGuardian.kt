package com.example.engine

import com.example.model.ActivePosition
import com.example.model.AlertUrgency
import com.example.model.DerivState
import com.example.model.EngineSnapshot
import com.example.model.GuardianAction
import com.example.model.MarketBundle
import com.example.model.PositionAdvice
import com.example.model.SignalDirection
import com.example.model.SubPanelType
import com.example.model.TradeHorizon
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * §6 Position Guardian (Pozisyon Takip ve Çıkış Ajanı)
 * Monitors open positions and emits prioritized, non-spamming exit/stop guidance.
 * Never recommends martingale / averaging down on losing positions.
 */
object PositionGuardian {

    private val lastAlertByPosition = ConcurrentHashMap<String, String>()

    fun clearDebounceForTests() {
        lastAlertByPosition.clear()
    }

    fun evaluate(
        position: ActivePosition,
        livePrice: Double,
        bundle: MarketBundle?,
        snapshot: EngineSnapshot?,
        nowMs: Long = System.currentTimeMillis()
    ): PositionAdvice {
        val isLong = position.side == SignalDirection.AL
        val riskDist = max(abs(position.entryPrice - position.initialStopLoss), position.entryPrice * 0.002)
        val priceDelta = if (isLong) livePrice - position.entryPrice else position.entryPrice - livePrice
        val pnlR = priceDelta / riskDist
        val pnlPct = (priceDelta / max(position.entryPrice, 1e-9)) * 100.0 * position.leverage
        val pnlUsd = position.quantityUsd * (priceDelta / max(position.entryPrice, 1e-9))

        val stopDistPct = abs(livePrice - position.stopLoss) / max(livePrice, 1e-9) * 100.0
        val liqDistPct = abs(livePrice - position.liqPrice) / max(livePrice, 1e-9) * 100.0

        val reasonCodes = mutableListOf<String>()
        var exhaustionFamilies = 0

        // Compute multi-family exhaustion ("tepeye geldim" / bottom exhaustion) if snapshot matches symbol
        val matchingSnap = snapshot?.takeIf { it.signal.symbol == position.symbol }
        val matchingBundle = bundle?.takeIf { it.symbol == position.symbol }

        if (matchingSnap != null && matchingBundle != null) {
            val rsiVal = matchingSnap.subPanels[SubPanelType.RSI]?.primary?.lastOrNull() ?: 50.0
            val wtVal = matchingSnap.subPanels[SubPanelType.WAVETREND]?.primary?.lastOrNull() ?: 0.0
            val rvol = matchingSnap.subPanels[SubPanelType.VOLUME]?.primary?.lastOrNull() ?: 1.0

            val momExhausted = if (isLong) (rsiVal >= 72 || wtVal >= 58) else (rsiVal <= 28 || wtVal <= -58)
            if (momExhausted) {
                exhaustionFamilies++
                reasonCodes.add("MOM_TUKENME")
            }
            if (rvol >= 2.15) {
                exhaustionFamilies++
                reasonCodes.add("HACIM_KLIMAKS")
            }
            val derivExhaust = if (isLong) {
                matchingSnap.signal.derivState == DerivState.EXHAUSTION_UP || (matchingBundle.derivatives?.fundingBps ?: 0.0) >= 4.0
            } else {
                matchingSnap.signal.derivState == DerivState.EXHAUSTION_DOWN || (matchingBundle.derivatives?.fundingBps ?: 0.0) <= -4.0
            }
            if (derivExhaust) {
                exhaustionFamilies++
                reasonCodes.add("TUREV_ASIRI")
            }
            val wallOppose = if (isLong) {
                matchingBundle.depth?.askWalls?.any { abs(it.price - livePrice) / livePrice < 0.004 } == true
            } else {
                matchingBundle.depth?.bidWalls?.any { abs(it.price - livePrice) / livePrice < 0.004 } == true
            }
            if (wallOppose) {
                exhaustionFamilies++
                reasonCodes.add("L2_DUVAR")
            }
        }

        // Priority 1: Invalidation / SL breach
        val slBreached = if (isLong) livePrice <= position.stopLoss else livePrice >= position.stopLoss
        if (slBreached) {
            reasonCodes.add(0, "SL_IHLAL")
            return buildAdvice(
                position, GuardianAction.CIK, AlertUrgency.ACIL, null, 100,
                reasonCodes,
                "Fiyat stop seviyesine (${NexusDecisionEngine.formatPx(position.stopLoss)}) ulaştı (LAST/MARK uyarısı; borsa fill teyidi değildir). Plan geçersiz, pozisyonu kontrol edip kapatın.",
                planStillValid = false, pnlR, pnlPct, pnlUsd, liqDistPct, exhaustionFamilies,
                alertCode = "PRICE_AT_STOP_LEVEL"
            )
        }

        // Priority 2: Liquidation safety (< 2.5x stop distance)
        if (liqDistPct < stopDistPct * 2.5 || liqDistPct < 3.0) {
            reasonCodes.add(0, "LIKIDASYON_YAKIN")
            return buildAdvice(
                position, GuardianAction.CIK, AlertUrgency.ACIL, null, 50,
                reasonCodes,
                "Likidasyon mesafesi (%${"%.1f".format(liqDistPct)}) güvenli eşiğin altında. Boyutu azaltın veya çıkın.",
                planStillValid = false, pnlR, pnlPct, pnlUsd, liqDistPct, exhaustionFamilies,
                alertCode = "RISK_DETERIORATED"
            )
        }

        // Priority 3: TP1 reached -> Partial close + move SL to breakeven / Chandelier
        val tp1Hit = if (isLong) livePrice >= position.tp1 else livePrice <= position.tp1
        val slNotAtBe = if (isLong) position.stopLoss < position.entryPrice else position.stopLoss > position.entryPrice
        if (tp1Hit && (position.partialClosedPct < 40 || slNotAtBe)) {
            reasonCodes.add(0, "TP1_BREAKEVEN")
            val lockOffset = position.entryPrice * 0.0012
            val beStop = if (isLong) position.entryPrice + lockOffset else position.entryPrice - lockOffset
            val chandelier = matchingSnap?.overlays?.chandelier?.lastOrNull()
            val bestTrail = when {
                chandelier == null -> beStop
                isLong -> max(beStop, min(chandelier, livePrice * 0.996))
                else -> min(beStop, max(chandelier, livePrice * 1.004))
            }
            return buildAdvice(
                position, GuardianAction.KISMI_KAR, AlertUrgency.DIKKAT, bestTrail, 50,
                reasonCodes,
                "Fiyat TP1 hedefine ulaştı (fiyat dokunuşu; emir dolumu borsa hesabınızdan teyit edilmelidir). %50 kar al + stop'u ${NexusDecisionEngine.formatPx(bestTrail)} seviyesine çek.",
                planStillValid = true, pnlR, pnlPct, pnlUsd, liqDistPct, exhaustionFamilies,
                alertCode = "PRICE_AT_TARGET"
            )
        }

        // Priority 4: Multi-family Peak/Bottom exhaustion (>= 3 families)
        if (exhaustionFamilies >= 3 && pnlR > 0.35) {
            reasonCodes.add(0, "TEPE_DIP_TUKENME")
            val tightStop = if (isLong) max(position.stopLoss, livePrice - riskDist * 0.45) else min(position.stopLoss, livePrice + riskDist * 0.45)
            return buildAdvice(
                position, GuardianAction.KISMI_KAR, AlertUrgency.DIKKAT, tightStop, 35,
                reasonCodes,
                "$exhaustionFamilies farklı ailede tükenme sinyali! Kısmi kar al veya stop'u sıkılaştır.",
                planStillValid = true, pnlR, pnlPct, pnlUsd, liqDistPct, exhaustionFamilies,
                alertCode = "RISK_DETERIORATED"
            )
        }

        // Priority 5: Time stop (SCALP >= 12 bars without +0.3R)
        if (position.horizon == TradeHorizon.SCALP && position.barsHeld >= 12 && pnlR < 0.3) {
            reasonCodes.add(0, "ZAMAN_STOPU")
            return buildAdvice(
                position, GuardianAction.KISMI_KAR, AlertUrgency.DIKKAT, null, 50,
                reasonCodes,
                "Scalp zaman stopu (${position.barsHeld} bar içinde +0.3R yok): yarısını kapat, riski azalt.",
                planStillValid = pnlR > -0.6, pnlR, pnlPct, pnlUsd, liqDistPct, exhaustionFamilies,
                alertCode = "PLAN_INVALIDATED"
            )
        }

        // Priority 6: Funding window proximity (00/08/16 UTC within 30m)
        if (isNearFundingWindow(nowMs) && pnlR > 0.2 && slNotAtBe) {
            reasonCodes.add("FUNDING_SAATI")
            val bufferStop = if (isLong) max(position.stopLoss, position.entryPrice * 0.998) else min(position.stopLoss, position.entryPrice * 1.002)
            return buildAdvice(
                position, GuardianAction.STOP_SIKI, AlertUrgency.DIKKAT, bufferStop, null,
                reasonCodes,
                "Funding penceresine 30 dk kaldı; stop'u sıkılaştırın.",
                planStillValid = true, pnlR, pnlPct, pnlUsd, liqDistPct, exhaustionFamilies,
                alertCode = "RISK_DETERIORATED"
            )
        }

        // Priority 7: Adverse / Underwater ("terste kaldım") — NEVER suggest martingale/DCA
        if (pnlR <= -0.35) {
            val htfCounter = matchingSnap?.let {
                (isLong && it.signal.mtfAlign < -0.35) || (!isLong && it.signal.mtfAlign > 0.35)
            } ?: false
            val planValid = !htfCounter && (matchingSnap?.signal?.vetoes?.isEmpty() != false)
            reasonCodes.add(if (planValid) "TERSTE_PLAN_GECERLI" else "TERSTE_REJIM_BOZULDU")
            val action = if (planValid) GuardianAction.TUT else GuardianAction.TERS_DONUS
            val msg = if (planValid) {
                "Pozisyon ekside (${"%.2f".format(pnlR)}R) ama stop korunuyor. Maliyet düşürme (ekleme) önerilmez; plan geçerli."
            } else {
                "MTF/rejim aleyhe döndü (${"%.2f".format(pnlR)}R). Ortalama düşürmeyin; stop veya çıkış planlayın."
            }
            return buildAdvice(
                position, action, if (planValid) AlertUrgency.BILGI else AlertUrgency.DIKKAT, null, null,
                reasonCodes, msg, planStillValid = planValid, pnlR, pnlPct, pnlUsd, liqDistPct, exhaustionFamilies,
                alertCode = if (planValid) "PRICE_MONITORING" else "MARKET_REGIME_CHANGED"
            )
        }

        // Priority 8: Strong opposite signal flip
        if (matchingSnap != null && matchingSnap.signal.direction != SignalDirection.YOK &&
            matchingSnap.signal.direction != position.side &&
            matchingSnap.signal.confidence >= 78
        ) {
            reasonCodes.add("TERS_SINYAL")
            return buildAdvice(
                position, GuardianAction.TERS_DONUS, AlertUrgency.DIKKAT, null, 50,
                reasonCodes,
                "Kapanmış barda güçlü karşı yön sinyali (${matchingSnap.signal.direction.labelTr}). Kısmi çıkış veya stop sıkılaştırma düşünün.",
                planStillValid = false, pnlR, pnlPct, pnlUsd, liqDistPct, exhaustionFamilies,
                alertCode = "MARKET_REGIME_CHANGED"
            )
        }

        reasonCodes.add("PLAN_YOLUNDA")
        return buildAdvice(
            position, GuardianAction.TUT, AlertUrgency.BILGI, null, null,
            reasonCodes,
            "Plan yolunda (${"%+.2f".format(pnlR)}R). Stop: ${NexusDecisionEngine.formatPx(position.stopLoss)} korunuyor.",
            planStillValid = true, pnlR, pnlPct, pnlUsd, liqDistPct, exhaustionFamilies,
            alertCode = if (position.alertsPaused) "ALERTS_PAUSED" else "PRICE_MONITORING"
        )
    }

    private fun buildAdvice(
        pos: ActivePosition,
        action: GuardianAction,
        urgency: AlertUrgency,
        newStop: Double?,
        closePct: Int?,
        reasonCodes: List<String>,
        explanation: String,
        planStillValid: Boolean,
        pnlR: Double,
        pnlPct: Double,
        pnlUsd: Double,
        liqDistPct: Double,
        exhaustionFamilies: Int,
        alertCode: String
    ): PositionAdvice {
        val signature = "${action.name}:${reasonCodes.firstOrNull().orEmpty()}"
        lastAlertByPosition[pos.id] = signature
        val effUrgency = if (pos.alertsPaused && urgency == AlertUrgency.DIKKAT) AlertUrgency.BILGI else urgency
        return PositionAdvice(
            positionId = pos.id,
            symbol = pos.symbol,
            action = action,
            urgency = effUrgency,
            newStop = newStop,
            closePct = closePct,
            reasonCodes = reasonCodes.distinct(),
            explanation = if (pos.alertsPaused) "[UYARI DURAKLATILDI] $explanation" else explanation,
            planStillValid = planStillValid,
            pnlR = pnlR,
            pnlPct = pnlPct,
            pnlUsd = pnlUsd,
            liqDistancePct = liqDistPct,
            exhaustionFamilies = exhaustionFamilies,
            nextCheck = "bar-close",
            alertCode = alertCode,
            priceSourceTag = "LAST/MARK (${pos.venue.code})"
        )
    }

    fun shouldEmitUrgentNotification(position: ActivePosition, advice: PositionAdvice): Boolean {
        if (position.alertsPaused || advice.urgency == AlertUrgency.BILGI) return false
        val sig = "${advice.action.name}:${advice.reasonCodes.firstOrNull().orEmpty()}"
        val prev = lastAlertByPosition[position.id]
        return prev != sig
    }

    private fun isNearFundingWindow(nowMs: Long): Boolean {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.timeInMillis = nowMs
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val min = cal.get(Calendar.MINUTE)
        return (hour in listOf(7, 15, 23) && min >= 30) || (hour in listOf(0, 8, 16) && min <= 10)
    }
}
