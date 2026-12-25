package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CandlestickChart
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.agent.AgentToolbox
import com.example.ai.AiBriefingState
import com.example.engine.NexusDecisionEngine
import com.example.model.AgentLifecycleState
import com.example.model.AgentOperatingMode
import com.example.model.EngineSnapshot
import com.example.model.GeminiConnectionStatus
import com.example.model.MarketBundle
import com.example.model.ScannerHit
import com.example.model.SignalDirection
import com.example.model.TradeCall
import com.example.model.TradeHorizon
import com.example.ui.components.GlassDepth
import com.example.ui.components.SpatialGlassPanel
import com.example.ui.components.SpatialMetricBadge
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.SpatialColors
import kotlin.math.max

/**
 * Pro Quant AI Agent Cockpit — zero-waste layout with non-wrapping telemetry strip,
 * sharp Hero Decision Card, live Multi-Bar Structure Pulse, and Top-3 Opportunity Funnel.
 */
@Composable
fun AiAgentCockpitScreen(
    bundle: MarketBundle,
    snapshot: EngineSnapshot,
    tradeCall: TradeCall?,
    operatingMode: AgentOperatingMode,
    geminiStatus: GeminiConnectionStatus,
    aiBriefing: AiBriefingState,
    scannerHits: List<ScannerHit>,
    skippedCallIds: Set<String>,
    onEnterPosition: () -> Unit,
    onSkipCall: () -> Unit,
    onOpenWhyDrawer: () -> Unit,
    onOpenChart: () -> Unit,
    onOpenScanner: () -> Unit,
    onSelectOpportunity: (String) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val signal = snapshot.signal
    val call = tradeCall
    val isSkipped = call != null && call.id in skippedCallIds
    val effectiveActionable = call != null &&
        !call.vetoed &&
        !isSkipped &&
        call.side != SignalDirection.YOK &&
        (call.state == AgentLifecycleState.GIRIS || call.state == AgentLifecycleState.HAZIR)

    val dirColor = when {
        call == null || call.vetoed || call.side == SignalDirection.YOK || isSkipped -> SpatialColors.WarnAmber
        call.side == SignalDirection.AL -> SpatialColors.BullEmerald
        call.side == SignalDirection.SAT -> SpatialColors.BearRose
        else -> SpatialColors.SpatialCyan
    }

    val horizonColor = when (signal.horizon) {
        TradeHorizon.SCALP -> SpatialColors.WarnAmber
        TradeHorizon.INTRADAY -> SpatialColors.SpatialCyan
        TradeHorizon.SWING -> SpatialColors.VectorViolet
    }

    val regimeTag = when {
        signal.mtfAlign >= 0.25 -> "TREND↑"
        signal.mtfAlign <= -0.25 -> "TREND↓"
        signal.regime.regime.name == "CHAOS" -> "RİSKLİ"
        else -> "YATAY"
    }

    val dataQualityVal = call?.dataQuality ?: 0.8
    val dataDotColor = when {
        dataQualityVal >= 0.8 -> SpatialColors.BullEmerald
        dataQualityVal >= 0.55 -> SpatialColors.WarnAmber
        else -> SpatialColors.BearRose
    }

    val ttlMinutes = call?.let {
        max(0L, (it.validUntilMs - System.currentTimeMillis()) / 60_000L).toInt()
    } ?: 0

    val topOpportunities = AgentToolbox.rankScannerOpportunities(scannerHits)
        .filter { it.symbol != bundle.symbol }
        .take(3)

    val aiColor = if (geminiStatus.isOnline || geminiStatus.keyConfigured) SpatialColors.BullEmerald else SpatialColors.WarnAmber
    val aiText = when {
        geminiStatus.isOnline -> "AI Çevrimiçi"
        geminiStatus.keyConfigured -> "AI Hazır"
        else -> "AI Kapalı"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        // 1. ZERO-WASTE SINGLE-LINE SCROLLABLE TELEMETRY STRIP (fixes vertical DANIŞMAN wrap!)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF0A101B))
                .border(0.75.dp, SpatialColors.RimMid, RoundedCornerShape(8.dp))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            StatusChip(text = regimeTag, color = SpatialColors.SpatialCyan)
            StatusChip(
                text = "${bundle.closedLtfBarCount} bar",
                color = if (bundle.insufficientHistory500) SpatialColors.WarnAmber else SpatialColors.BullEmerald
            )
            val activeVenuesCount = bundle.crossVenue?.venues?.count { it.quality > 0 } ?: 1
            StatusChip(
                text = "${bundle.venue.code} $activeVenuesCount/3",
                color = if (bundle.crossVenue?.divergenceWarning == true) SpatialColors.WarnAmber else SpatialColors.SpatialCyan
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(dataDotColor.copy(alpha = 0.12f))
                    .border(0.6.dp, dataDotColor.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                    .clickable(onClick = onOpenWhyDrawer)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Box(Modifier.size(5.dp).clip(CircleShape).background(dataDotColor))
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "%${(dataQualityVal * 100).toInt()}",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.5.sp,
                    color = dataDotColor,
                    maxLines = 1,
                    softWrap = false
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(aiColor.copy(alpha = 0.14f))
                    .border(0.6.dp, aiColor.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                    .clickable(onClick = onOpenSettings)
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Box(Modifier.size(5.dp).clip(CircleShape).background(aiColor))
                Spacer(Modifier.width(4.dp))
                Text(
                    text = aiText,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.5.sp,
                    color = aiColor,
                    maxLines = 1,
                    softWrap = false
                )
            }
            StatusChip(text = operatingMode.badgeTr, color = SpatialColors.VectorViolet)
        }

        // 2. HERO DECISION CARD (Pro Quant Sharp Layout)
        SpatialGlassPanel(
            depth = GlassDepth.FOREGROUND,
            accentGlow = dirColor,
            cornerRadius = 12.dp,
            contentPadding = PaddingValues(11.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("ai_bot_hero_card")
        ) {
            // Top badge line
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    StatusChip(text = call?.state?.labelTr ?: "İZLE", color = dirColor)
                    StatusChip(text = signal.horizon.shortBadge, color = horizonColor)
                    if (call?.scoreJumpUncertain == true) {
                        StatusChip(text = "BELİRSİZ", color = SpatialColors.WarnAmber)
                    }
                }
                Text(
                    text = if (ttlMinutes > 0) "${ttlMinutes} dk" else "Kapanmış Bar",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 9.5.sp,
                    color = SpatialColors.TextMuted,
                    maxLines = 1,
                    softWrap = false
                )
            }

            Spacer(Modifier.height(7.dp))

            val headlineText = when {
                isSkipped -> "${bundle.symbol} — ATLANDI"
                call == null -> "ANALİZ EDİLİYOR…"
                call.vetoed || call.side == SignalDirection.YOK -> "İŞLEM YOK — BEKLE"
                call.state == AgentLifecycleState.GIRIS -> "${call.symbol} · ${call.side.labelTr} · ${call.leverage}x"
                call.state == AgentLifecycleState.HAZIR -> "HAZIR: ${call.symbol} ${call.side.labelTr}"
                else -> "İZLE: ${call.symbol} — BEKLE"
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(24.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(dirColor)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = headlineText,
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 18.sp,
                        color = if (effectiveActionable) dirColor else SpatialColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    call?.lastChange?.let { lastChg ->
                        Text(
                            text = "${lastChg.agoMin} dk önce · ${lastChg.why}",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 9.5.sp,
                            color = SpatialColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Tight 3x2 KPI Matrix
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                val scoreLabel = call?.let { c ->
                    c.calibratedP?.let { p -> "%${(p * 100).toInt()}" } ?: "${c.smoothedScore}/100"
                } ?: "—"
                SpatialMetricBadge(
                    label = if (call?.calibratedP != null) "Kalibre P" else "Kararlı Skor",
                    value = scoreLabel,
                    valueColor = if ((call?.smoothedScore ?: 0) >= 72) dirColor else SpatialColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                SpatialMetricBadge(
                    label = "Net R:R",
                    value = call?.let { "${"%.2f".format(it.netRr)}R" } ?: "—",
                    valueColor = if ((call?.netRr ?: 0.0) >= 1.5) SpatialColors.BullEmerald else SpatialColors.WarnAmber,
                    modifier = Modifier.weight(1f)
                )
                SpatialMetricBadge(
                    label = "Net EV",
                    value = call?.let { "${"%+.2f".format(it.netEvR)}R" } ?: "—",
                    valueColor = if ((call?.netEvR ?: 0.0) > 0) SpatialColors.BullEmerald else SpatialColors.BearRose,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(5.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                SpatialMetricBadge(
                    label = "Sinyal Gücü",
                    value = call?.let { "${it.signalStrength}/100" } ?: "—",
                    valueColor = SpatialColors.SpatialCyan,
                    modifier = Modifier.weight(1f)
                )
                SpatialMetricBadge(
                    label = "Kurulum",
                    value = call?.let { "${it.setupQuality}/100" } ?: "—",
                    valueColor = SpatialColors.VectorViolet,
                    modifier = Modifier.weight(1f)
                )
                SpatialMetricBadge(
                    label = "Konum",
                    value = call?.let { "${it.entryQuality}/100" } ?: "—",
                    valueColor = if ((call?.entryQuality ?: 0) >= 65) SpatialColors.BullEmerald else SpatialColors.WarnAmber,
                    modifier = Modifier.weight(1f)
                )
            }

            if (call != null) {
                Spacer(Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    StatusChip(text = "Konum: ${call.entryLocationState.labelTr}", color = SpatialColors.TextSecondary)
                    StatusChip(text = call.orderStyle.code, color = SpatialColors.SpatialCyan)
                    StatusChip(text = "Slip ${"%.1f".format(call.maxSlippageBps)}bp", color = SpatialColors.TextMuted)
                }
            }

            Spacer(Modifier.height(7.dp))

            // Wait / Execution Plan box
            if (call != null && (call.vetoed || call.side == SignalDirection.YOK || isSkipped)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF080D16))
                        .border(0.75.dp, SpatialColors.WarnAmber.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                        .padding(9.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Block, contentDescription = null, tint = SpatialColors.WarnAmber, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = when {
                                isSkipped -> "Kullanıcı tarafından atlandı"
                                call.waitReason != null -> "${call.waitReason.code} · ${call.waitReason.labelTr}"
                                else -> "Risk Yöneticisi / Bekleme"
                            },
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 9.5.sp,
                            color = SpatialColors.WarnAmber,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    val reasonLine = call.vetoReasons.firstOrNull() ?: call.reasons.firstOrNull() ?: "Net tetik bekleniyor."
                    Text(
                        text = reasonLine,
                        style = MaterialTheme.typography.bodySmall,
                        fontSize = 11.5.sp,
                        color = SpatialColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (call.nextConditionTr.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "→ ${call.nextConditionTr}",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 9.5.sp,
                            color = SpatialColors.SpatialCyan,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else if (call != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                    SpatialMetricBadge(
                        label = "Giriş",
                        value = "${NexusDecisionEngine.formatPx(call.entryZone.first)}–${NexusDecisionEngine.formatPx(call.entryZone.second)}",
                        valueColor = SpatialColors.TextPrimary,
                        modifier = Modifier.weight(1.3f)
                    )
                    SpatialMetricBadge(
                        label = "Stop",
                        value = NexusDecisionEngine.formatPx(call.stop),
                        valueColor = SpatialColors.BearRose,
                        modifier = Modifier.weight(0.9f)
                    )
                    SpatialMetricBadge(
                        label = "TP1",
                        value = call.targets.firstOrNull()?.let { NexusDecisionEngine.formatPx(it.price) } ?: "—",
                        valueColor = SpatialColors.BullEmerald,
                        modifier = Modifier.weight(0.9f)
                    )
                }
                Spacer(Modifier.height(5.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                    SpatialMetricBadge(
                        label = "TP2 / TP3",
                        value = "${call.targets.getOrNull(1)?.let { NexusDecisionEngine.formatPx(it.price) } ?: "—"} / ${call.targets.getOrNull(2)?.let { NexusDecisionEngine.formatPx(it.price) } ?: "—"}",
                        valueColor = SpatialColors.SpatialCyan,
                        modifier = Modifier.weight(1.2f)
                    )
                    SpatialMetricBadge(
                        label = "Liq",
                        value = NexusDecisionEngine.formatPx(call.liqPrice),
                        valueColor = SpatialColors.WarnAmber,
                        modifier = Modifier.weight(0.9f)
                    )
                    SpatialMetricBadge(
                        label = "Risk",
                        value = "$${"%.0f".format(call.maxLossUsd)}",
                        valueColor = SpatialColors.TextSecondary,
                        modifier = Modifier.weight(0.9f)
                    )
                }
            }

            // Concise Gemini AI Synthesis Banner
            when (aiBriefing) {
                is AiBriefingState.Ready -> {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(SpatialColors.VectorViolet.copy(alpha = 0.12f))
                            .border(0.7.dp, SpatialColors.VectorViolet.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenWhyDrawer)
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = SpatialColors.VectorViolet, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = aiBriefing.result.headline.ifBlank { aiBriefing.result.executionCall },
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 11.sp,
                            color = SpatialColors.TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                is AiBriefingState.Loading -> {
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = "✦ Gemini ajanı verileri sentezliyor…",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 9.5.sp,
                        color = SpatialColors.VectorViolet
                    )
                }
                is AiBriefingState.Error -> {
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = "AI uyarısı: ${aiBriefing.message}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 9.5.sp,
                        color = SpatialColors.WarnAmber,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable(onClick = onOpenWhyDrawer)
                    )
                }
                else -> {}
            }

            Spacer(Modifier.height(9.dp))

            // Primary Action Buttons
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onEnterPosition,
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (effectiveActionable) dirColor else SpatialColors.SpatialCyan,
                        contentColor = SpatialColors.VoidObsidian
                    ),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                    modifier = Modifier
                        .weight(1.3f)
                        .minimumInteractiveComponentSize()
                        .testTag("agent_entered_button")
                ) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("İŞLEMİ ALDIM", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 10.sp, maxLines = 1, softWrap = false)
                }

                OutlinedButton(
                    onClick = onSkipCall,
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                    modifier = Modifier
                        .weight(0.85f)
                        .minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = null, tint = SpatialColors.TextSecondary, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(2.dp))
                    Text("ATLA", fontFamily = JetBrainsMonoFamily, fontSize = 10.sp, color = SpatialColors.TextSecondary, maxLines = 1, softWrap = false)
                }

                OutlinedButton(
                    onClick = onOpenWhyDrawer,
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                    modifier = Modifier
                        .weight(0.95f)
                        .minimumInteractiveComponentSize()
                        .testTag("agent_why_button")
                ) {
                    Icon(Icons.Rounded.HelpOutline, contentDescription = null, tint = SpatialColors.SpatialCyan, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("NEDEN?", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 10.sp, color = SpatialColors.SpatialCyan, maxLines = 1, softWrap = false)
                }
            }

            Spacer(Modifier.height(6.dp))

            // Sleek Open Chart Action
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF0A1220))
                    .border(0.75.dp, SpatialColors.RimHighlight, RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenChart)
                    .padding(vertical = 6.dp)
            ) {
                Icon(Icons.Rounded.CandlestickChart, contentDescription = null, tint = SpatialColors.SpatialCyan, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Gelişmiş Grafikte Aç",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 10.5.sp,
                    color = SpatialColors.TextPrimary
                )
            }
        }

        // 3. LIVE MULTI-BAR STRUCTURE PULSE (Trendlines · Fibonacci · S/R)
        val geo = snapshot.geometry
        val brokenLine = geo.trendLines.firstOrNull { it.breakState != "ACTIVE" }
        val activeFib = geo.autoFib
        if (geo.trendLines.isNotEmpty() || activeFib != null || geo.srZones.isNotEmpty()) {
            SpatialGlassPanel(
                depth = GlassDepth.BACK,
                cornerRadius = 10.dp,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenChart)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.ShowChart, contentDescription = null, tint = SpatialColors.SpatialCyan, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "YAPI & TREND (${bundle.closedLtfBarCount} MUM)",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 9.5.sp,
                            color = SpatialColors.TextSecondary
                        )
                    }
                    Text(
                        text = "${geo.trendLines.size} trend · ${geo.srZones.size} S/R",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 9.sp,
                        color = SpatialColors.SpatialCyan
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    activeFib?.activeZoneLabel?.let { lbl ->
                        val isGold = lbl.contains("ALTIN")
                        StatusChip(
                            text = "FIB: $lbl (Q${activeFib.swingQuality})",
                            color = if (isGold) SpatialColors.WarnAmber else SpatialColors.SpatialCyan
                        )
                    }
                    if (brokenLine != null) {
                        val bCol = if (brokenLine.breakState == "BREAK_UP") SpatialColors.BullEmerald else SpatialColors.BearRose
                        StatusChip(
                            text = "${if (brokenLine.isResistance) "R" else "D"} ${brokenLine.breakState} · ${brokenLine.touches}×",
                            color = bCol
                        )
                    }
                    geo.latestBosChoch?.let { bos ->
                        StatusChip(text = bos, color = SpatialColors.VectorViolet)
                    }
                }
            }
        }

        // 4. TOP 3 OPPORTUNITIES FROM TOP-200 FUNNEL
        SpatialGlassPanel(
            depth = GlassDepth.MID,
            cornerRadius = 12.dp,
            contentPadding = PaddingValues(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Radar, contentDescription = null, tint = SpatialColors.SpatialCyan, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "TOP-200 FIRSATLAR",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = SpatialColors.TextPrimary
                    )
                }
                Text(
                    text = "Tümü →",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp,
                    color = SpatialColors.SpatialCyan,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onOpenScanner)
                        .padding(horizontal = 6.dp, vertical = 3.dp)
                )
            }

            Spacer(Modifier.height(6.dp))

            if (topOpportunities.isEmpty()) {
                Text(
                    text = "Tarayıcıdan 200 USDT-M taraması yaptığınızda en güçlü fırsatlar burada listelenir.",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 9.5.sp,
                    color = SpatialColors.TextMuted
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    topOpportunities.forEach { hit ->
                        val hc = if (hit.direction == SignalDirection.AL) SpatialColors.BullEmerald else SpatialColors.BearRose
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF080D16))
                                .border(0.7.dp, hc.copy(alpha = 0.42f), RoundedCornerShape(8.dp))
                                .clickable { onSelectOpportunity(hit.symbol) }
                                .padding(horizontal = 9.dp, vertical = 7.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text(hit.symbol, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 11.5.sp, color = SpatialColors.TextPrimary)
                                    Text(hit.direction.labelTr, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 9.5.sp, color = hc)
                                    StatusChip(text = hit.horizon.shortBadge, color = SpatialColors.WarnAmber)
                                }
                                if (!hit.topFormation.isNullOrBlank()) {
                                    Text(hit.topFormation, fontFamily = JetBrainsMonoFamily, fontSize = 9.sp, color = SpatialColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("S:${hit.score}", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 11.sp, color = hc)
                                Text("${"%+.2f".format(hit.netEvR)}R", fontFamily = JetBrainsMonoFamily, fontSize = 9.sp, color = SpatialColors.TextMuted)
                            }
                        }
                    }
                }
            }
        }

        Text(
            text = "Yatırım tavsiyesi değildir; kaldıraçlı işlem yüksek risk içerir.",
            fontFamily = JetBrainsMonoFamily,
            fontSize = 8.5.sp,
            color = SpatialColors.TextMuted,
            modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp)
        )
    }
}

@Composable
fun StatusChip(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(color.copy(alpha = 0.14f))
            .border(0.6.dp, color.copy(alpha = 0.5f), RoundedCornerShape(5.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 9.sp,
            color = color,
            maxLines = 1,
            softWrap = false
        )
    }
}
