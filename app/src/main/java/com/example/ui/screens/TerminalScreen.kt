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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.engine.NexusDecisionEngine
import com.example.model.ActivePosition
import com.example.model.BotDecisionState
import com.example.model.ChartPreset
import com.example.model.EngineSnapshot
import com.example.model.FormationPattern
import com.example.model.MarketBundle
import com.example.model.MarketRegime
import com.example.model.OverlayLayer
import com.example.model.SignalDirection
import com.example.model.SubPanelType
import com.example.ui.chart.SpatialChartCanvas
import com.example.ui.chart.SpatialSubPanelCanvas
import com.example.ui.components.GlassDepth
import com.example.ui.components.SpatialGlassChip
import com.example.ui.components.SpatialGlassPanel
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.SpatialColors

@Composable
fun TerminalScreen(
    bundle: MarketBundle,
    snapshot: EngineSnapshot,
    activeOverlays: Set<OverlayLayer>,
    activePreset: ChartPreset,
    subPanel1: SubPanelType?,
    subPanel2: SubPanelType?,
    startIdx: Int,
    endIdx: Int,
    crosshairIdx: Int?,
    isLoadingHistory: Boolean,
    onRangeChange: (Int, Int) -> Unit,
    onCrosshairChange: (Int?) -> Unit,
    onFormationTap: (FormationPattern?) -> Unit,
    onToggleCleanChart: () -> Unit,
    onApplyPreset: (ChartPreset) -> Unit,
    onToggleOverlay: (OverlayLayer) -> Unit,
    onToggleSubPanel: (SubPanelType) -> Unit,
    onResetZoom: () -> Unit,
    onOpenLayerSheet: () -> Unit,
    onOpenAgentTab: () -> Unit,
    activePosition: ActivePosition? = null,
    modifier: Modifier = Modifier
) {
    val signal = snapshot.signal
    val isClean = activePreset == ChartPreset.CLEAN
    val signalColor = when {
        signal.botState == BotDecisionState.TUZAK_RISKI -> SpatialColors.WarnAmber
        signal.direction == SignalDirection.AL -> SpatialColors.BullEmerald
        signal.direction == SignalDirection.SAT -> SpatialColors.BearRose
        else -> SpatialColors.SpatialCyan
    }
    val regimeColor = when (signal.regime.regime) {
        MarketRegime.STRONG_TREND, MarketRegime.TREND -> SpatialColors.SpatialCyan
        MarketRegime.COMPRESSION -> SpatialColors.WarnAmber
        MarketRegime.RANGE_MR -> SpatialColors.VectorViolet
        MarketRegime.CHAOS -> SpatialColors.BearRose
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 6.dp, vertical = 4.dp)
    ) {
        // Floating Telemetry Strip + Clean Chart ("Temizle") Quick Action
        SpatialGlassPanel(
            depth = GlassDepth.MID,
            accentGlow = signalColor,
            cornerRadius = 10.dp,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState())
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(regimeColor.copy(alpha = 0.16f))
                            .border(0.75.dp, regimeColor.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "${signal.regime.regime.labelTr} · ${signal.horizon.shortBadge}",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 10.sp,
                            color = regimeColor
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "ERKEN ${signal.erkenScore} · TUZAK ${signal.tuzakScore}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = SpatialColors.TextSecondary
                    )
                }

                Spacer(Modifier.width(6.dp))

                // Prominent "Temizle" (Clean Chart) button directly on toolbar
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isClean) SpatialColors.WarnAmber.copy(alpha = 0.22f) else Color(0x66121C33))
                        .border(
                            0.75.dp,
                            if (isClean) SpatialColors.WarnAmber else SpatialColors.RimMid,
                            RoundedCornerShape(10.dp)
                        )
                        .clickable(onClick = onToggleCleanChart)
                        .padding(horizontal = 9.dp, vertical = 5.dp)
                        .testTag("clean_chart_button")
                ) {
                    Icon(
                        imageVector = if (isClean) Icons.Rounded.Restore else Icons.Rounded.CleaningServices,
                        contentDescription = if (isClean) "Önceki Görünüme Geri Al" else "Grafiği Temizle",
                        tint = if (isClean) SpatialColors.WarnAmber else SpatialColors.SpatialCyan,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (isClean) "Geri Al" else "Temizle",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 10.5.sp,
                        color = if (isClean) SpatialColors.WarnAmber else SpatialColors.TextPrimary
                    )
                }

                Spacer(Modifier.width(6.dp))

                // Clickable AI Bot Decision Pill -> opens AI Ajan tab
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(signalColor.copy(alpha = 0.22f))
                        .border(1.dp, signalColor.copy(alpha = 0.75f), RoundedCornerShape(10.dp))
                        .clickable(onClick = onOpenAgentTab)
                        .padding(horizontal = 9.dp, vertical = 5.dp)
                        .testTag("terminal_signal_pill")
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(signalColor)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "${signal.botState.labelTr} ${signal.confidence}",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.5.sp,
                        color = signalColor
                    )
                }
            }
        }

        Spacer(Modifier.height(4.dp))

        // Main High-Craft Candlestick Chart
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(if (subPanel1 != null && subPanel2 != null) 0.54f else if (subPanel1 != null || subPanel2 != null) 0.74f else 1f)
        ) {
            SpatialChartCanvas(
                candles = bundle.ltfCandles,
                snapshot = snapshot,
                activeOverlays = activeOverlays,
                startIdx = startIdx,
                endIdx = endIdx,
                crosshairIdx = crosshairIdx,
                onRangeChange = onRangeChange,
                onCrosshairChange = onCrosshairChange,
                onFormationTap = onFormationTap,
                onResetZoom = onResetZoom,
                activePosition = activePosition,
                modifier = Modifier.fillMaxSize()
            )

            // Active Formation & Fibonacci Status Pills (bottom-left above time axis)
            val topFormation = snapshot.geometry.formations.firstOrNull()
            val showFormationPill = topFormation != null && OverlayLayer.FORMATIONS in activeOverlays
            val activeFib = snapshot.geometry.autoFib
            val showFibPill = activeFib?.activeZoneLabel != null && OverlayLayer.AUTO_FIB in activeOverlays
            if (showFormationPill || showFibPill) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 8.dp, bottom = 26.dp)
                ) {
                    if (showFibPill && activeFib != null) {
                        val isGolden = activeFib.activeZoneLabel?.contains("ALTIN") == true
                        val fibAccent = if (isGolden) SpatialColors.WarnAmber else SpatialColors.SpatialCyan
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xD90E172A))
                                .border(0.75.dp, fibAccent.copy(alpha = 0.72f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .testTag("active_fib_pill")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(fibAccent)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "Fib ${activeFib.activeZoneLabel} · %${"%.1f".format(activeFib.impulseRangePct)} · Q${activeFib.swingQuality}",
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = if (isGolden) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 10.sp,
                                color = if (isGolden) SpatialColors.WarnAmber else SpatialColors.TextPrimary
                            )
                        }
                    }
                    if (showFormationPill && topFormation != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xD90E172A))
                                .border(0.75.dp, SpatialColors.RimCyan, RoundedCornerShape(10.dp))
                                .clickable { onFormationTap(topFormation) }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Timeline,
                                contentDescription = "Formasyon Detayı",
                                tint = SpatialColors.SpatialCyan,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "${topFormation.nameTr} · Q${topFormation.qualityQ}",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                color = SpatialColors.TextPrimary
                            )
                        }
                    }
                }
            }

            if (isLoadingHistory) {
                Text(
                    text = "Geçmiş yükleniyor…",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = SpatialColors.SpatialCyan,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 78.dp, top = 8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xCC0E172A))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        Spacer(Modifier.height(4.dp))

        // Binance-Style Horizontally Scrollable Indicator Strip directly beneath the chart
        BinanceStyleIndicatorStrip(
            activeOverlays = activeOverlays,
            subPanel1 = subPanel1,
            subPanel2 = subPanel2,
            onToggleOverlay = onToggleOverlay,
            onToggleSubPanel = onToggleSubPanel,
            onOpenLayerSheet = onOpenLayerSheet
        )

        // Sub-panel 1
        val sp1Data = subPanel1?.let { snapshot.subPanels[it] }
        if (sp1Data != null) {
            Spacer(Modifier.height(4.dp))
            SpatialSubPanelCanvas(
                data = sp1Data,
                startIdx = startIdx,
                endIdx = endIdx,
                crosshairIdx = crosshairIdx,
                onHeaderClick = onOpenLayerSheet,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.23f)
            )
        }

        // Sub-panel 2
        val sp2Data = subPanel2?.let { snapshot.subPanels[it] }
        if (sp2Data != null) {
            Spacer(Modifier.height(4.dp))
            SpatialSubPanelCanvas(
                data = sp2Data,
                startIdx = startIdx,
                endIdx = endIdx,
                crosshairIdx = crosshairIdx,
                onHeaderClick = onOpenLayerSheet,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.23f)
            )
        }

        Spacer(Modifier.height(4.dp))

        // Compact Preset Bar (Temiz / Ajan / Scalp / Swing / Yapı / Trend / Pro)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
        ) {
            ChartPreset.entries.forEach { preset ->
                SpatialGlassChip(
                    text = preset.labelTr,
                    selected = activePreset == preset,
                    onClick = { onApplyPreset(preset) },
                    accentColor = if (preset == ChartPreset.CLEAN) SpatialColors.WarnAmber else SpatialColors.SpatialCyan
                )
                Spacer(Modifier.width(5.dp))
            }

            signal.plan?.let { p ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0x66121C33))
                        .border(1.dp, SpatialColors.RimMid, RoundedCornerShape(14.dp))
                        .clickable(onClick = onOpenAgentTab)
                        .padding(horizontal = 10.dp, vertical = 7.dp)
                ) {
                    Icon(Icons.Rounded.Tune, contentDescription = null, tint = SpatialColors.WarnAmber, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "SL ${NexusDecisionEngine.formatPx(p.sl)} · TP1 ${NexusDecisionEngine.formatPx(p.tp1)}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = SpatialColors.TextSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun BinanceStyleIndicatorStrip(
    activeOverlays: Set<OverlayLayer>,
    subPanel1: SubPanelType?,
    subPanel2: SubPanelType?,
    onToggleOverlay: (OverlayLayer) -> Unit,
    onToggleSubPanel: (SubPanelType) -> Unit,
    onOpenLayerSheet: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF090E17))
            .border(0.75.dp, SpatialColors.RimMid, RoundedCornerShape(8.dp))
            .padding(start = 2.dp, end = 2.dp)
            .testTag("binance_indicator_strip")
    ) {
        // Scrollable single-line ribbon: Overlays | Sub-Panels
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState())
        ) {
            OverlayLayer.entries.forEach { layer ->
                val selected = layer in activeOverlays
                BinanceIndicatorTab(
                    code = layer.shortCode,
                    selected = selected,
                    accentColor = layer.accentColor,
                    slotBadge = null,
                    onClick = { onToggleOverlay(layer) },
                    modifier = Modifier.testTag("ind_chip_${layer.name}")
                )
            }

            // Visual divider separating main chart overlays from bottom sub-panels (Binance style)
            Box(
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .width(1.dp)
                    .height(18.dp)
                    .background(SpatialColors.RimHighlight)
            )

            SubPanelType.entries.forEach { panel ->
                val slotNum = when {
                    subPanel1 == panel -> 1
                    subPanel2 == panel -> 2
                    else -> null
                }
                BinanceIndicatorTab(
                    code = panel.shortCode,
                    selected = slotNum != null,
                    accentColor = panel.accentColor,
                    slotBadge = slotNum,
                    onClick = { onToggleSubPanel(panel) },
                    modifier = Modifier.testTag("sub_chip_${panel.name}")
                )
            }
        }

        // Subtle divider + pinned modal button for search/categorized layers
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(20.dp)
                .background(SpatialColors.RimMid)
        )
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onOpenLayerSheet)
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .testTag("open_layers_button")
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Layers,
                    contentDescription = "Tüm Katmanlar ve Arama",
                    tint = SpatialColors.SpatialCyan,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(3.dp))
                Text(
                    text = "${activeOverlays.size}",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.5.sp,
                    color = SpatialColors.TextPrimary
                )
            }
        }
    }
}

@Composable
private fun BinanceIndicatorTab(
    code: String,
    selected: Boolean,
    accentColor: Color,
    slotBadge: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick)
            .padding(horizontal = 2.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(if (selected) accentColor.copy(alpha = 0.20f) else Color.Transparent)
                .border(
                    width = if (selected) 0.9.dp else 0.dp,
                    color = if (selected) accentColor.copy(alpha = 0.72f) else Color.Transparent,
                    shape = RoundedCornerShape(8.dp)
                )
                .padding(horizontal = 8.dp, vertical = 5.dp)
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(
                text = code,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                fontSize = 10.sp,
                color = if (selected) SpatialColors.TextPrimary else SpatialColors.TextSecondary,
                maxLines = 1
            )
            if (slotBadge != null) {
                Spacer(Modifier.width(3.dp))
                Text(
                    text = "$slotBadge",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 8.5.sp,
                    color = accentColor,
                    maxLines = 1
                )
            }
        }
    }
}
