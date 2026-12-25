package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Assessment
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CandlestickChart
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.engine.NexusDecisionEngine
import com.example.model.SignalDirection
import com.example.model.Timeframe
import com.example.ui.NexusViewModel
import com.example.ui.WorkspaceTab
import com.example.ui.components.GlassDepth
import com.example.ui.components.SpatialBackdrop
import com.example.ui.components.SpatialGlassPanel
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.SpatialColors

@Composable
fun MainWorkspaceScreen(viewModel: NexusViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    if (state.activeTab != WorkspaceTab.AGENT) {
        BackHandler { viewModel.selectTab(WorkspaceTab.AGENT) }
    }

    val accentColor = when (state.snapshot?.signal?.direction) {
        SignalDirection.AL -> SpatialColors.BullEmerald
        SignalDirection.SAT -> SpatialColors.BearRose
        else -> SpatialColors.SpatialCyan
    }

    SpatialBackdrop(accentColor = accentColor) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // Pro Quant Zero-Waste Top Header + Edge-to-Edge Timeframe Segmented Strip
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF070B13))
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 2.dp, top = 4.dp, bottom = 2.dp)
                ) {
                    // Symbol Selector
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF0F1726))
                            .border(0.8.dp, SpatialColors.RimHighlight, RoundedCornerShape(8.dp))
                            .clickable { viewModel.setShowSymbolSheet(true) }
                            .padding(horizontal = 9.dp, vertical = 6.dp)
                            .testTag("symbol_picker_button")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (state.wsConnected) SpatialColors.BullEmerald else SpatialColors.WarnAmber)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = state.symbol,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = SpatialColors.TextPrimary,
                            maxLines = 1,
                            softWrap = false
                        )
                        Spacer(Modifier.width(2.dp))
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Sembol Değiştir",
                            tint = SpatialColors.TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    // Price + 24h delta + source compact inline cluster
                    val ticker = state.bundle?.ticker
                    val chg = ticker?.priceChangePct24h
                    val chgColor = when {
                        chg == null -> SpatialColors.TextSecondary
                        chg >= 0 -> SpatialColors.BullEmerald
                        else -> SpatialColors.BearRose
                    }
                    Column(
                        horizontalAlignment = Alignment.End,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = ticker?.let { NexusDecisionEngine.formatPx(it.lastPrice) } ?: "—",
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = SpatialColors.TextPrimary,
                                maxLines = 1,
                                softWrap = false
                            )
                            if (chg != null) {
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "${"%+.2f".format(chg)}%",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp,
                                    color = chgColor,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(chgColor.copy(alpha = 0.14f))
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                        Text(
                            text = state.bundle?.primarySource ?: state.wsStatusText,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 8.5.sp,
                            color = SpatialColors.TextMuted,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    IconButton(
                        onClick = { viewModel.refreshNow() },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Yenile",
                            tint = SpatialColors.SpatialCyan,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Segmented full-width Timeframe Bar (zero horizontal waste)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .padding(bottom = 5.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF0A101B))
                        .border(0.7.dp, SpatialColors.RimMid, RoundedCornerShape(8.dp))
                        .padding(2.dp)
                ) {
                    Timeframe.entries.forEach { tf ->
                        val selected = state.timeframe == tf
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (selected) SpatialColors.SpatialCyan.copy(alpha = 0.18f)
                                    else Color.Transparent
                                )
                                .border(
                                    width = if (selected) 0.8.dp else 0.dp,
                                    color = if (selected) SpatialColors.SpatialCyan.copy(alpha = 0.72f) else Color.Transparent,
                                    shape = RoundedCornerShape(6.dp)
                                )
                                .clickable { viewModel.selectTimeframe(tf) }
                                .padding(vertical = 5.dp)
                        ) {
                            Text(
                                text = tf.apiCode,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 10.5.sp,
                                color = if (selected) SpatialColors.SpatialCyan else SpatialColors.TextSecondary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = 0.75.dp, color = SpatialColors.RimMid)
            }

            state.killSwitchBanner?.let { msg ->
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SpatialColors.BearRose.copy(alpha = 0.22f))
                        .border(0.75.dp, SpatialColors.BearRose)
                        .clickable { viewModel.dismissKillSwitchBanner() }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(msg, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp, color = Color.White, modifier = Modifier.weight(1f))
                    Text("TAMAM", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 10.sp, color = SpatialColors.WarnAmber)
                }
            }

            // Main Content Area (edge-to-edge proportional fill)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                val bundle = state.bundle
                val snapshot = state.snapshot

                when {
                    state.isLoading && snapshot == null -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            CircularProgressIndicator(
                                color = SpatialColors.SpatialCyan,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(32.dp)
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "NEXUS QUANT · Veri akışı ve analiz hazırlanıyor…",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = SpatialColors.TextSecondary
                            )
                        }
                    }

                    state.errorMessage != null && snapshot == null -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(16.dp)
                        ) {
                            SpatialGlassPanel(
                                depth = GlassDepth.FOREGROUND,
                                accentGlow = SpatialColors.BearRose,
                                cornerRadius = 14.dp
                            ) {
                                Text("Veri Akışı Hatası", style = MaterialTheme.typography.titleMedium, color = SpatialColors.BearRose)
                                Spacer(Modifier.height(4.dp))
                                Text(state.errorMessage ?: "Bağlantı kurulamadı", style = MaterialTheme.typography.bodySmall, color = SpatialColors.TextSecondary)
                                Spacer(Modifier.height(10.dp))
                                Button(
                                    onClick = { viewModel.refreshNow() },
                                    colors = ButtonDefaults.buttonColors(containerColor = SpatialColors.SpatialCyan, contentColor = SpatialColors.VoidObsidian)
                                ) {
                                    Text("Tekrar Dene", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    bundle != null && snapshot != null -> {
                        when (state.activeTab) {
                            WorkspaceTab.AGENT -> AiAgentCockpitScreen(
                                bundle = bundle,
                                snapshot = snapshot,
                                tradeCall = state.tradeCall,
                                operatingMode = state.riskSettings.operatingMode,
                                geminiStatus = state.geminiStatus,
                                aiBriefing = state.aiBriefing,
                                scannerHits = state.scannerHits,
                                skippedCallIds = state.skippedCallIds,
                                onEnterPosition = { viewModel.setShowEntrySheet(true) },
                                onSkipCall = viewModel::skipCurrentCall,
                                onOpenWhyDrawer = { viewModel.setShowWhySheet(true) },
                                onOpenChart = { viewModel.selectTab(WorkspaceTab.CHART) },
                                onOpenScanner = { viewModel.selectTab(WorkspaceTab.SCANNER) },
                                onSelectOpportunity = { sym -> viewModel.selectSymbol(sym) },
                                onOpenSettings = { viewModel.selectTab(WorkspaceTab.SETTINGS) }
                            )
                            WorkspaceTab.POSITIONS -> PositionsScreen(
                                positions = state.openPositions,
                                advices = state.positionAdvices,
                                onOpenNewEntry = { viewModel.setShowEntrySheet(true) },
                                onApplyStop = viewModel::applyGuardianStop,
                                onPartialClose = viewModel::partialClosePosition,
                                onTogglePauseAlerts = viewModel::togglePositionAlertsPaused,
                                onClosePosition = { id -> viewModel.closePosition(id) }
                            )
                            WorkspaceTab.CHART -> TerminalScreen(
                                bundle = bundle,
                                snapshot = snapshot,
                                activeOverlays = state.activeOverlays,
                                activePreset = state.activePreset,
                                subPanel1 = state.subPanel1,
                                subPanel2 = state.subPanel2,
                                startIdx = state.chartStartIdx,
                                endIdx = state.chartEndIdx,
                                crosshairIdx = state.crosshairIdx,
                                isLoadingHistory = state.isLoadingHistory,
                                onRangeChange = viewModel::updateChartRange,
                                onCrosshairChange = viewModel::setCrosshair,
                                onFormationTap = viewModel::setSelectedFormation,
                                onToggleCleanChart = viewModel::toggleCleanChart,
                                onApplyPreset = viewModel::applyChartPreset,
                                onToggleOverlay = viewModel::toggleOverlay,
                                onToggleSubPanel = viewModel::toggleSubPanelQuick,
                                onResetZoom = viewModel::resetChartZoom,
                                onOpenLayerSheet = { viewModel.setShowLayerSheet(true) },
                                onOpenAgentTab = { viewModel.selectTab(WorkspaceTab.AGENT) },
                                activePosition = state.openPositions.firstOrNull { it.symbol == bundle.symbol }
                            )
                            WorkspaceTab.SCANNER -> ScannerValidationScreen(
                                bundle = bundle,
                                topTickers = state.topTickers,
                                scannerHits = state.scannerHits,
                                isScanning = state.isScanningUniverse,
                                scanScannedCount = state.scanScannedCount,
                                scanTotalCount = state.scanTotalCount,
                                onSelectSymbol = { sym ->
                                    viewModel.selectSymbol(sym)
                                    viewModel.selectTab(WorkspaceTab.AGENT)
                                },
                                onRefreshTickers = viewModel::loadTopTickers,
                                onScanTop200 = { viewModel.scanFuturesUniverse(200) }
                            )
                            WorkspaceTab.PERFORMANCE -> PerformanceScreen(
                                summary = state.performanceSummary,
                                journal = state.journal,
                                snapshot = snapshot
                            )
                            WorkspaceTab.SETTINGS -> SettingsScreen(
                                riskSettings = state.riskSettings,
                                params = state.params,
                                bundle = bundle,
                                geminiStatus = state.geminiStatus,
                                isTestingGemini = state.isTestingGemini,
                                onSelectOperatingMode = viewModel::setOperatingMode,
                                onSelectPreferredVenue = viewModel::setPreferredVenue,
                                onUpdateRiskSettings = viewModel::updateRiskSettings,
                                onTriggerKillSwitch = viewModel::triggerKillSwitch,
                                onTestGeminiConnection = viewModel::testGeminiConnection,
                                onToggleAdaptiveSupertrend = viewModel::toggleAdaptiveSupertrend
                            )
                        }
                    }
                }
            }

            ProQuantBottomNavBar(
                activeTab = state.activeTab,
                openPositionCount = state.openPositions.size,
                onSelectTab = viewModel::selectTab,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF070B13))
                    .navigationBarsPadding()
            )
        }

        if (state.showLayerSheet) {
            LayersAndSubPanelsModal(
                activeOverlays = state.activeOverlays,
                subPanel1 = state.subPanel1,
                subPanel2 = state.subPanel2,
                onToggleOverlay = viewModel::toggleOverlay,
                onSelectSubPanel1 = viewModel::setSubPanel1,
                onSelectSubPanel2 = viewModel::setSubPanel2,
                onToggleCleanChart = viewModel::toggleCleanChart,
                onDismiss = { viewModel.setShowLayerSheet(false) }
            )
        }

        if (state.showSymbolSheet) {
            SymbolPickerModal(
                currentSymbol = state.symbol,
                topTickers = state.topTickers,
                onSelectSymbol = viewModel::selectSymbol,
                onDismiss = { viewModel.setShowSymbolSheet(false) }
            )
        }

        if (state.showEntrySheet) {
            val defaultPx = state.bundle?.ticker?.lastPrice
                ?: state.bundle?.ltfCandles?.lastOrNull()?.close
                ?: 1.0
            EnterPositionModal(
                symbol = state.symbol,
                defaultPrice = defaultPx,
                defaultVenue = state.riskSettings.preferredVenue,
                tradeCall = state.tradeCall,
                onConfirm = viewModel::enterPosition,
                onDismiss = { viewModel.setShowEntrySheet(false) }
            )
        }

        if (state.showWhySheet && state.bundle != null && state.snapshot != null) {
            WhyDrawerModal(
                bundle = state.bundle!!,
                snapshot = state.snapshot!!,
                tradeCall = state.tradeCall,
                aiBriefing = state.aiBriefing,
                chatMessages = state.chatMessages,
                isAgentStreaming = state.isAgentStreaming,
                onRefreshBriefing = viewModel::refreshAiBriefing,
                onSendChat = viewModel::sendAgentChat,
                onClearChat = viewModel::clearAgentChat,
                onDismiss = { viewModel.setShowWhySheet(false) }
            )
        }

        state.selectedFormation?.let { form ->
            FormationInspectorModal(
                formation = form,
                onDismiss = { viewModel.setSelectedFormation(null) }
            )
        }
    }
}

@Composable
private fun ProQuantBottomNavBar(
    activeTab: WorkspaceTab,
    openPositionCount: Int,
    onSelectTab: (WorkspaceTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        HorizontalDivider(thickness = 0.75.dp, color = SpatialColors.RimMid)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
        ) {
            val items: List<Triple<WorkspaceTab, ImageVector, String>> = listOf(
                Triple(WorkspaceTab.AGENT, Icons.Rounded.AutoAwesome, "Ajan"),
                Triple(WorkspaceTab.CHART, Icons.Rounded.CandlestickChart, "Grafik"),
                Triple(WorkspaceTab.SCANNER, Icons.Rounded.Radar, "Tara"),
                Triple(WorkspaceTab.POSITIONS, Icons.Rounded.Shield, "Poz."),
                Triple(WorkspaceTab.PERFORMANCE, Icons.Rounded.Assessment, "Perf"),
                Triple(WorkspaceTab.SETTINGS, Icons.Rounded.Settings, "Ayar")
            )
            items.forEach { (tab, icon, shortLabel) ->
                val selected = activeTab == tab
                val fg = if (selected) SpatialColors.SpatialCyan else SpatialColors.TextMuted
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .minimumInteractiveComponentSize()
                        .clickable { onSelectTab(tab) }
                        .testTag("nav_${tab.name.lowercase()}")
                ) {
                    if (selected) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth(0.55f)
                                .height(2.dp)
                                .clip(RoundedCornerShape(bottomStart = 2.dp, bottomEnd = 2.dp))
                                .background(SpatialColors.SpatialCyan)
                        )
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Box {
                            Icon(
                                imageVector = icon,
                                contentDescription = tab.titleTr,
                                tint = fg,
                                modifier = Modifier.size(19.dp)
                            )
                            if (tab == WorkspaceTab.POSITIONS && openPositionCount > 0) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(13.dp)
                                        .clip(CircleShape)
                                        .background(SpatialColors.BullEmerald)
                                ) {
                                    Text(
                                        text = "$openPositionCount",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 8.sp,
                                        color = SpatialColors.VoidObsidian
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = shortLabel,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 9.5.sp,
                            color = fg,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}
