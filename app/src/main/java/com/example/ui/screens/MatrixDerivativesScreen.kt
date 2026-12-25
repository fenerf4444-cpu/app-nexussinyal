package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.engine.NexusDecisionEngine
import com.example.model.DerivState
import com.example.model.EngineSnapshot
import com.example.model.EvidenceStatus
import com.example.model.IndicatorFamily
import com.example.model.MarketBundle
import com.example.model.MarkerPolarity
import com.example.model.ParameterRegistry
import com.example.ui.components.GlassDepth
import com.example.ui.components.SpatialGlassPanel
import com.example.ui.components.SpatialMetricBadge
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.SpatialColors
import kotlin.math.abs

@Composable
fun MatrixDerivativesScreen(
    bundle: MarketBundle,
    snapshot: EngineSnapshot,
    params: ParameterRegistry,
    onToggleAdaptiveSupertrend: () -> Unit,
    modifier: Modifier = Modifier
) {
    val signal = snapshot.signal
    val deriv = bundle.derivatives
    val depth = bundle.depth
    val liq = bundle.liquidations
    val macro = bundle.macro
    val valM = snapshot.validation

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp)
    ) {
        // 1. REAL MACRO LAYER (CoinGecko + DefiLlama + Deribit DVOL + F&G + Coinbase Premium)
        SpatialGlassPanel(
            depth = GlassDepth.FOREGROUND,
            accentGlow = SpatialColors.SpatialCyan,
            cornerRadius = 22.dp,
            contentPadding = PaddingValues(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Public, contentDescription = null, tint = SpatialColors.SpatialCyan, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(7.dp))
                    Column {
                        Text("GERÇEK MAKRO LİKİDİTE & ROTASYON", style = MaterialTheme.typography.titleSmall, color = SpatialColors.TextPrimary)
                        Text(
                            text = macro?.let { "${it.macroRegimeLabel} · ${it.altRotationLabel}" } ?: "VERİ YOK · Makro Katman",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            color = SpatialColors.SpatialCyan
                        )
                    }
                }
                Text(
                    text = macro?.let { "Kapsam %${it.coveragePct}" } ?: "0%",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = if ((macro?.coveragePct ?: 0) >= 60) SpatialColors.BullEmerald else SpatialColors.WarnAmber
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                SpatialMetricBadge("Makro Skor", macro?.macroScore0to100?.let { "$it/100" } ?: "VERİ YOK", SpatialColors.SpatialCyan, Modifier.weight(1f))
                SpatialMetricBadge("BTC.D", macro?.btcDominancePct?.let { "${"%.1f".format(it)}%" } ?: "VERİ YOK", SpatialColors.WarnAmber, Modifier.weight(1f))
                SpatialMetricBadge("USDT.D", macro?.usdtDominancePct?.let { "${"%.2f".format(it)}%" } ?: "VERİ YOK", SpatialColors.BullEmerald, Modifier.weight(1f))
                SpatialMetricBadge("OTHERS.D", macro?.othersDominancePct?.let { "${"%.1f".format(it)}%" } ?: "VERİ YOK", SpatialColors.VectorViolet, Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                SpatialMetricBadge(
                    "Stable 7g Δ",
                    macro?.stablecoinSupply7dDeltaPct?.let { "${"%+.2f".format(it)}%" } ?: "VERİ YOK",
                    if ((macro?.stablecoinSupply7dDeltaPct ?: 0.0) >= 0) SpatialColors.BullEmerald else SpatialColors.BearRose,
                    Modifier.weight(1f)
                )
                SpatialMetricBadge("BTC DVOL", macro?.btcDvol?.let { "${"%.1f".format(it)}" } ?: "VERİ YOK", SpatialColors.VectorViolet, Modifier.weight(1f))
                SpatialMetricBadge(
                    "CB Prim",
                    macro?.coinbaseSpotPremiumBps?.let { "${"%+.1f".format(it)} bps" } ?: "VERİ YOK",
                    if ((macro?.coinbaseSpotPremiumBps ?: 0.0) >= 0) SpatialColors.BullEmerald else SpatialColors.BearRose,
                    Modifier.weight(1f)
                )
                SpatialMetricBadge("F&G", macro?.fearGreedIndex?.toString() ?: "VERİ YOK", SpatialColors.WarnAmber, Modifier.weight(1f))
            }
        }

        Spacer(Modifier.height(10.dp))

        // 2. Derivatives State Machine & Orderbook Liquidity
        val derivColor = when (signal.derivState) {
            DerivState.LONG_BUILD, DerivState.ABSORPTION_BUY, DerivState.EXHAUSTION_DOWN -> SpatialColors.BullEmerald
            DerivState.SHORT_BUILD, DerivState.ABSORPTION_SELL, DerivState.EXHAUSTION_UP -> SpatialColors.BearRose
            DerivState.SHORT_SQUEEZE, DerivState.LONG_LIQUIDATION -> SpatialColors.WarnAmber
            DerivState.NEUTRAL -> SpatialColors.SpatialCyan
        }

        SpatialGlassPanel(
            depth = GlassDepth.MID,
            accentGlow = derivColor,
            cornerRadius = 20.dp,
            contentPadding = PaddingValues(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Text("TÜREV DURUM MAKİNESİ", style = MaterialTheme.typography.labelSmall, color = SpatialColors.TextMuted)
                    Spacer(Modifier.height(2.dp))
                    Text(signal.derivState.labelTr, style = MaterialTheme.typography.titleMedium, color = derivColor)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background((if (signal.cascadeProb >= 55) SpatialColors.BearRose else SpatialColors.SpatialCyan).copy(alpha = 0.16f))
                        .border(1.dp, (if (signal.cascadeProb >= 55) SpatialColors.BearRose else SpatialColors.SpatialCyan).copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "Cascade ${signal.cascadeProb}/100",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = if (signal.cascadeProb >= 55) SpatialColors.BearRose else SpatialColors.SpatialCyan
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                SpatialMetricBadge("OI Δ%", deriv?.let { "${"%.2f".format(it.oiDeltaPct)}%" } ?: "VERİ YOK", if ((deriv?.oiDeltaPct ?: 0.0) >= 0) SpatialColors.BullEmerald else SpatialColors.BearRose, Modifier.weight(1f))
                SpatialMetricBadge("Funding", deriv?.let { "${"%.2f".format(it.fundingBps)} bps" } ?: "VERİ YOK", if (abs(deriv?.fundingZ ?: 0.0) >= 1.5) SpatialColors.WarnAmber else SpatialColors.TextPrimary, Modifier.weight(1f))
                SpatialMetricBadge("L/S Oranı", deriv?.let { "${"%.2f".format(it.longShortRatio)}" } ?: "VERİ YOK", SpatialColors.SpatialCyan, Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                SpatialMetricBadge("L2 Imb", depth?.let { "${it.imbalanceScore.toInt()} (${if (it.sequenceHealthy) "OK" else "RESYNC"})" } ?: "VERİ YOK", if ((depth?.imbalanceScore ?: 0.0) >= 0) SpatialColors.BullEmerald else SpatialColors.BearRose, Modifier.weight(1f))
                SpatialMetricBadge("Spread", depth?.let { "${"%.2f".format(it.spreadBps)} bps" } ?: "VERİ YOK", SpatialColors.TextSecondary, Modifier.weight(1f))
                SpatialMetricBadge("Liq 5dk", "L:${formatUsd(liq.liqLongUsd5m)} / S:${formatUsd(liq.liqShortUsd5m)}", SpatialColors.WarnAmber, Modifier.weight(1f))
            }
            depth?.let { d ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Likidite Duvarları · Bid: ${d.bidWallPrice?.let { NexusDecisionEngine.formatPx(it) } ?: "-"} · Ask: ${d.askWallPrice?.let { NexusDecisionEngine.formatPx(it) } ?: "-"}",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = SpatialColors.TextSecondary
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // 3. Walk-Forward & Wilson 95% Calibration (with n < 30 guard)
        SpatialGlassPanel(
            depth = GlassDepth.MID,
            accentGlow = if (valM.observationMode) SpatialColors.WarnAmber else SpatialColors.BullEmerald,
            cornerRadius = 20.dp,
            contentPadding = PaddingValues(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.Verified,
                        contentDescription = null,
                        tint = if (valM.observationMode) SpatialColors.WarnAmber else SpatialColors.BullEmerald,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(7.dp))
                    Text("WALK-FORWARD & KALİBRASYON", style = MaterialTheme.typography.titleSmall, color = SpatialColors.TextPrimary)
                }
                Text(
                    text = if (valM.insufficientSample) "YETERSİZ ÖRNEKLEM (n=${valM.sampleTrades}<30)" else if (valM.observationMode) "GÖZLEM MODU" else "KALİBRE",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.5.sp,
                    color = if (valM.observationMode) SpatialColors.WarnAmber else SpatialColors.BullEmerald
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                SpatialMetricBadge(
                    "Net E[R]",
                    if (valM.insufficientSample) "n<30" else "${"%+.2f".format(valM.expectancyR)}R",
                    if (valM.insufficientSample) SpatialColors.TextMuted else if (valM.expectancyR > 0) SpatialColors.BullEmerald else SpatialColors.BearRose,
                    Modifier.weight(1f)
                )
                SpatialMetricBadge(
                    "Wilson %95 Alt",
                    if (valM.insufficientSample) "n<30" else "%${"%.1f".format(valM.wilsonLowerBoundPct)}",
                    if (valM.insufficientSample) SpatialColors.TextMuted else SpatialColors.SpatialCyan,
                    Modifier.weight(1f)
                )
                SpatialMetricBadge(
                    "Profit Factor",
                    if (valM.insufficientSample) "n<30" else "%.2f".format(valM.profitFactor),
                    if (valM.insufficientSample) SpatialColors.TextMuted else if (valM.profitFactor >= 1.2) SpatialColors.BullEmerald else SpatialColors.WarnAmber,
                    Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                SpatialMetricBadge("Deflated Sharpe", if (valM.insufficientSample) "n<30" else "%.2f".format(valM.deflatedSharpe), SpatialColors.SpatialCyan, Modifier.weight(1f))
                SpatialMetricBadge("Brier / Drift", "${"%.3f".format(valM.brierScore)} / ${"%.2f".format(valM.calibrationDrift)}", if (valM.calibrationDrift <= 0.08) SpatialColors.BullEmerald else SpatialColors.WarnAmber, Modifier.weight(1f))
                SpatialMetricBadge("MaxDD / N", "%${"%.1f".format(valM.maxDrawdownPct)} (${valM.sampleTrades})", SpatialColors.TextPrimary, Modifier.weight(1f))
            }
        }

        Spacer(Modifier.height(10.dp))

        // 4. 10-Family Anti-Double-Count Voting
        SpatialGlassPanel(
            depth = GlassDepth.MID,
            accentGlow = SpatialColors.SpatialCyan,
            cornerRadius = 20.dp,
            contentPadding = PaddingValues(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("10 AİLE OYLAMASI (ÇİFTE SAYIM YOK)", style = MaterialTheme.typography.titleSmall, color = SpatialColors.TextPrimary)
                Text(
                    text = "N_eff = ${"%.2f".format(signal.nEff)}",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = if (signal.nEff >= 2.8) SpatialColors.BullEmerald else SpatialColors.WarnAmber
                )
            }
            Spacer(Modifier.height(8.dp))
            IndicatorFamily.entries.forEach { fam ->
                val vote = signal.families[fam] ?: return@forEach
                val barColor = when {
                    vote.quality <= 0.1 -> SpatialColors.TextMuted
                    vote.score > 0.1 -> SpatialColors.BullEmerald
                    vote.score < -0.1 -> SpatialColors.BearRose
                    else -> SpatialColors.WarnAmber
                }
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "${fam.code} · ${fam.titleTr} (${vote.summary})",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            color = SpatialColors.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${"%+.2f".format(vote.score)} · Q${(vote.quality * 100).toInt()}",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            color = barColor
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    LinearProgressIndicator(
                        progress = { ((vote.score + 1.0) * 0.5).toFloat().coerceIn(0f, 1f) },
                        color = barColor,
                        trackColor = Color(0x3394A3B8),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // 5. 15-System Evidence Matrix + Parameter Registry
        SpatialGlassPanel(
            depth = GlassDepth.BACK,
            cornerRadius = 20.dp,
            contentPadding = PaddingValues(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("15 SİSTEMLİ KANIT MATRİSİ", style = MaterialTheme.typography.titleSmall, color = SpatialColors.TextPrimary)
            Spacer(Modifier.height(8.dp))
            snapshot.evidenceMatrix.forEach { ev ->
                val sc = when (ev.status) {
                    EvidenceStatus.TEYIT -> SpatialColors.BullEmerald
                    EvidenceStatus.CELISKI -> SpatialColors.BearRose
                    EvidenceStatus.NOTR -> SpatialColors.TextMuted
                }
                val label = when (ev.status) {
                    EvidenceStatus.TEYIT -> "TEYİT"
                    EvidenceStatus.CELISKI -> "ÇELİŞKİ"
                    EvidenceStatus.NOTR -> "NÖTR"
                }
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp)
                ) {
                    Text(
                        text = "${ev.index}. ${ev.name} [${ev.family.code}]",
                        style = MaterialTheme.typography.bodySmall,
                        color = SpatialColors.TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${ev.detail} · $label",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = sc
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Tune, contentDescription = null, tint = SpatialColors.SpatialCyan, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("PARAMETRE KAYIT DEFTERİ (${params.version})", style = MaterialTheme.typography.labelSmall, color = SpatialColors.SpatialCyan)
            }
            Spacer(Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Volatilite-Uyarlamalı Supertrend", style = MaterialTheme.typography.bodyMedium, color = SpatialColors.TextPrimary)
                    Text("Çarpan [2.2–3.8] + Winsorize + %6 Histerezis", style = MaterialTheme.typography.bodySmall, color = SpatialColors.TextSecondary)
                }
                Switch(
                    checked = params.supertrendAdaptiveMult,
                    onCheckedChange = { onToggleAdaptiveSupertrend() },
                    colors = SwitchDefaults.colors(checkedThumbColor = SpatialColors.VoidObsidian, checkedTrackColor = SpatialColors.SpatialCyan)
                )
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

private fun formatUsd(v: Double): String {
    return when {
        v >= 1_000_000.0 -> "${"%.1f".format(v / 1_000_000.0)}M"
        v >= 1_000.0 -> "${"%.0f".format(v / 1_000.0)}K"
        else -> "${"%.0f".format(v)}"
    }
}
