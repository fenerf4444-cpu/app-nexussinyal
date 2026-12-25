package com.example.engine

import com.example.model.Candle
import com.example.model.ChartOverlayBundle
import com.example.model.EntryLocationAnalysis
import com.example.model.EntryLocationState
import com.example.model.GeometryBundle
import com.example.model.SignalDirection
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * NEXUS QUANT v4.0 §30-31 Entry Location Engine:
 * Evaluates structural proximity, close-through breakout, retest, sweep-reclaim, and no-chase gating.
 */
object EntryLocationEngine {

    fun evaluate(
        candles: List<Candle>,
        overlays: ChartOverlayBundle,
        geometry: GeometryBundle,
        direction: SignalDirection,
        atr: Double
    ): EntryLocationAnalysis {
        if (candles.size < 3) {
            val px = candles.lastOrNull()?.close ?: 0.0
            return EntryLocationAnalysis(
                zoneKind = "VERİ YOK",
                zoneLow = px,
                zoneHigh = px,
                zoneCenter = px,
                locationState = EntryLocationState.FAR_FROM_LEVEL,
                distanceAtr = 0.0,
                zoneQuality = 0,
                breakoutCloseThrough = false,
                retestConfirmed = false,
                sweepReclaimConfirmed = false,
                noChaseBlocked = false,
                summary = "Yeterli bar yok"
            )
        }

        val last = candles.last()
        val prev = candles[candles.lastIndex - 1]
        val prev2 = candles[candles.lastIndex - 2]
        val safeAtr = max(atr, last.close * 0.002)
        val ema21 = overlays.ema21.lastOrNull() ?: last.close
        val vwap96 = overlays.vwap96.lastOrNull()?.takeIf { it > 0.0 } ?: ema21

        // Build candidate structural entry zones
        data class ZoneCand(val kind: String, val low: Double, val high: Double, val quality: Int)
        val candidates = mutableListOf<ZoneCand>()

        // 1. SR zones aligned with direction
        geometry.srZones.forEach { z ->
            val aligned = when (direction) {
                SignalDirection.AL -> !z.isResistance
                SignalDirection.SAT -> z.isResistance
                SignalDirection.YOK -> true
            }
            if (aligned) {
                val q = (48 + z.touches * 10).coerceIn(45, 92)
                candidates.add(ZoneCand("S/R (${z.label})", min(z.bottom, z.top), max(z.bottom, z.top), q))
            }
        }

        // 2. SMC Order Block / FVG
        geometry.smcZones.forEach { smc ->
            val aligned = when (direction) {
                SignalDirection.AL -> smc.isBull
                SignalDirection.SAT -> !smc.isBull
                SignalDirection.YOK -> true
            }
            if (aligned) {
                candidates.add(ZoneCand("SMC (${smc.label})", min(smc.bottom, smc.top), max(smc.bottom, smc.top), 78))
            }
        }

        // 3. Volume Profile POC / VAL / VAH
        geometry.volumeProfile?.let { vp ->
            val halfW = safeAtr * 0.25
            when (direction) {
                SignalDirection.AL -> {
                    candidates.add(ZoneCand("VP VAL", vp.valPrice - halfW, vp.valPrice + halfW, 74))
                    candidates.add(ZoneCand("VP POC", vp.poc - halfW, vp.poc + halfW, 70))
                }
                SignalDirection.SAT -> {
                    candidates.add(ZoneCand("VP VAH", vp.vah - halfW, vp.vah + halfW, 74))
                    candidates.add(ZoneCand("VP POC", vp.poc - halfW, vp.poc + halfW, 70))
                }
                SignalDirection.YOK -> {
                    candidates.add(ZoneCand("VP POC", vp.poc - halfW, vp.poc + halfW, 68))
                }
            }
        }

        // 4. Dynamic EMA21 / VWAP96 pullback band
        val dynCenter = (ema21 * 0.65 + vwap96 * 0.35)
        candidates.add(ZoneCand("EMA21/VWAP96", dynCenter - safeAtr * 0.35, dynCenter + safeAtr * 0.35, 66))

        // Select closest high-quality zone
        val chosen = candidates.minByOrNull { c ->
            val mid = (c.low + c.high) * 0.5
            val dist = abs(last.close - mid) / safeAtr
            dist - (c.quality / 100.0) * 0.45
        } ?: candidates.last()

        val zLow = chosen.low
        val zHigh = chosen.high
        val zMid = (zLow + zHigh) * 0.5

        val distAbs = when {
            last.close in zLow..zHigh -> 0.0
            last.close < zLow -> zLow - last.close
            else -> last.close - zHigh
        }
        val distAtr = distAbs / safeAtr

        // Confirmation primitives: close-through breakout, retest hold, sweep & reclaim
        val span = max(last.high - last.low, 1e-9)
        val closeLoc = (last.close - last.low) / span

        val breakoutCloseThrough = when (direction) {
            SignalDirection.AL -> geometry.latestBosChoch in listOf("BOS↑", "CHoCH↑") ||
                (prev.close <= zHigh && last.close > zHigh && closeLoc >= 0.60)
            SignalDirection.SAT -> geometry.latestBosChoch in listOf("BOS↓", "CHoCH↓") ||
                (prev.close >= zLow && last.close < zLow && closeLoc <= 0.40)
            SignalDirection.YOK -> false
        }

        val retestConfirmed = when (direction) {
            SignalDirection.AL -> (last.low <= zHigh + safeAtr * 0.2 && last.close >= zMid && last.close <= zHigh + safeAtr * 1.2 && closeLoc >= 0.55) ||
                (prev.low <= zHigh + safeAtr * 0.2 && last.close > prev.high && last.close <= zHigh + safeAtr * 1.2)
            SignalDirection.SAT -> (last.high >= zLow - safeAtr * 0.2 && last.close <= zMid && last.close >= zLow - safeAtr * 1.2 && closeLoc <= 0.45) ||
                (prev.high >= zLow - safeAtr * 0.2 && last.close < prev.low && last.close >= zLow - safeAtr * 1.2)
            SignalDirection.YOK -> false
        }

        val sweepReclaimConfirmed = when (direction) {
            SignalDirection.AL -> geometry.latestBosChoch == "SWEEP_DOWN" ||
                (min(last.low, prev.low) < zLow && last.close > zLow && prev2.close >= zLow * 0.995)
            SignalDirection.SAT -> geometry.latestBosChoch == "SWEEP_UP" ||
                (max(last.high, prev.high) > zHigh && last.close < zHigh && prev2.close <= zHigh * 1.005)
            SignalDirection.YOK -> false
        }

        // No-chase gate: price extended > 1.65 ATR beyond favorable zone or > 2.25 ATR from EMA21
        val emaDistAtr = abs(last.close - ema21) / safeAtr
        val extendedBeyondZone = when (direction) {
            SignalDirection.AL -> last.close > zHigh + safeAtr * 1.65 || emaDistAtr > 2.25
            SignalDirection.SAT -> last.close < zLow - safeAtr * 1.65 || emaDistAtr > 2.25
            SignalDirection.YOK -> false
        }

        val invalidated = when (direction) {
            SignalDirection.AL -> last.close < zLow - safeAtr * 1.4 && !sweepReclaimConfirmed
            SignalDirection.SAT -> last.close > zHigh + safeAtr * 1.4 && !sweepReclaimConfirmed
            SignalDirection.YOK -> false
        }

        val locState = when {
            direction == SignalDirection.YOK -> when {
                distAtr <= 0.15 -> EntryLocationState.IN_ZONE
                distAtr <= 0.85 -> EntryLocationState.APPROACHING
                else -> EntryLocationState.FAR_FROM_LEVEL
            }
            invalidated -> EntryLocationState.INVALIDATED
            extendedBeyondZone -> EntryLocationState.MISSED
            (retestConfirmed || sweepReclaimConfirmed) && distAtr <= 1.25 -> EntryLocationState.CONFIRMED
            breakoutCloseThrough && distAtr <= 1.35 -> EntryLocationState.TRIGGERED
            distAtr <= 0.20 -> EntryLocationState.IN_ZONE
            distAtr <= 0.90 -> EntryLocationState.APPROACHING
            else -> EntryLocationState.FAR_FROM_LEVEL
        }

        val noChaseBlocked = locState == EntryLocationState.MISSED

        val summary = buildString {
            append("${chosen.kind} [${NexusDecisionEngine.formatPx(zLow)}–${NexusDecisionEngine.formatPx(zHigh)}]")
            append(" · ${locState.labelTr}")
            append(" · Mesafe ${"%.2f".format(distAtr)} ATR")
            if (sweepReclaimConfirmed) append(" · Sweep&Reclaim")
            else if (retestConfirmed) append(" · Retest Teyitli")
            else if (breakoutCloseThrough) append(" · Kapanış Kırılımı")
            if (noChaseBlocked) append(" · Kovalama Engeli")
        }

        return EntryLocationAnalysis(
            zoneKind = chosen.kind,
            zoneLow = zLow,
            zoneHigh = zHigh,
            zoneCenter = zMid,
            locationState = locState,
            distanceAtr = distAtr,
            zoneQuality = chosen.quality,
            breakoutCloseThrough = breakoutCloseThrough,
            retestConfirmed = retestConfirmed,
            sweepReclaimConfirmed = sweepReclaimConfirmed,
            noChaseBlocked = noChaseBlocked,
            summary = summary
        )
    }
}
