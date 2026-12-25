package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ai.AgentChatMessage
import com.example.ai.AiBriefingState
import com.example.engine.NexusDecisionEngine
import com.example.model.EngineSnapshot
import com.example.model.EvidenceStatus
import com.example.model.ExchangeVenue
import com.example.model.FormationPattern
import com.example.model.MarketBundle
import com.example.model.MarkerPolarity
import com.example.model.OverlayGroup
import com.example.model.OverlayLayer
import com.example.model.SignalDirection
import com.example.model.SubPanelGroup
import com.example.model.SubPanelType
import com.example.model.TickerSummary
import com.example.model.TradeCall
import com.example.ui.components.GlassDepth
import com.example.ui.components.SpatialGlassChip
import com.example.ui.components.SpatialGlassPanel
import com.example.ui.components.SpatialMetricBadge
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.SpatialColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LayersAndSubPanelsModal(
    activeOverlays: Set<OverlayLayer>,
    subPanel1: SubPanelType?,
    subPanel2: SubPanelType?,
    onToggleOverlay: (OverlayLayer) -> Unit,
    onSelectSubPanel1: (SubPanelType?) -> Unit,
    onSelectSubPanel2: (SubPanelType?) -> Unit,
    onToggleCleanChart: () -> Unit,
    onDismiss: () -> Unit
) {
    BackHandler(onBack = onDismiss)
    var editingSlot by remember { mutableIntStateOf(1) }
    var search by remember { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xB304070F))
            .clickable(onClick = onDismiss)
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        SpatialGlassPanel(
            depth = GlassDepth.FOREGROUND,
            accentGlow = SpatialColors.SpatialCyan,
            cornerRadius = 24.dp,
            contentPadding = PaddingValues(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = false) {}
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("KATMANLAR & 27 ALT PANEL", style = MaterialTheme.typography.titleMedium, color = SpatialColors.TextPrimary)
                IconButton(onClick = onDismiss, modifier = Modifier.minimumInteractiveComponentSize()) {
                    Icon(Icons.Rounded.Close, contentDescription = "Kapat", tint = SpatialColors.TextSecondary)
                }
            }

            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Katman veya panel ara…", fontSize = 11.5.sp, color = SpatialColors.TextMuted) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = SpatialColors.TextSecondary, modifier = Modifier.size(16.dp)) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = SpatialColors.SpatialCyan,
                    unfocusedBorderColor = SpatialColors.RimMid,
                    focusedTextColor = SpatialColors.TextPrimary,
                    unfocusedTextColor = SpatialColors.TextPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                SpatialGlassChip(
                    text = "Tüm Katmanları Temizle",
                    selected = activeOverlays.isEmpty() && subPanel1 == null && subPanel2 == null,
                    onClick = {
                        onToggleCleanChart()
                        onDismiss()
                    },
                    accentColor = SpatialColors.WarnAmber
                )
            }

            val q = search.trim()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(410.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                OverlayGroup.entries.forEach { group ->
                    val filtered = OverlayLayer.entries.filter {
                        it.group == group && (q.isEmpty() || it.titleTr.contains(q, ignoreCase = true))
                    }
                    if (filtered.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text(group.titleTr, style = MaterialTheme.typography.labelSmall, color = SpatialColors.SpatialCyan)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            filtered.forEach { layer ->
                                SpatialGlassChip(
                                    text = "${layer.shortCode} · ${layer.titleTr}",
                                    selected = layer in activeOverlays,
                                    onClick = { onToggleOverlay(layer) },
                                    accentColor = layer.accentColor,
                                    leadingDotColor = if (layer in activeOverlays) layer.accentColor else null
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("ALT PANEL:", style = MaterialTheme.typography.labelSmall, color = SpatialColors.WarnAmber)
                    SpatialGlassChip("Slot 1 (${subPanel1?.shortCode ?: "Kapalı"})", editingSlot == 1, { editingSlot = 1 }, accentColor = SpatialColors.WarnAmber)
                    SpatialGlassChip("Slot 2 (${subPanel2?.shortCode ?: "Kapalı"})", editingSlot == 2, { editingSlot = 2 }, accentColor = SpatialColors.WarnAmber)
                }
                Spacer(Modifier.height(8.dp))
                SpatialGlassChip(
                    text = "Paneli Kapat (Gizle)",
                    selected = (editingSlot == 1 && subPanel1 == null) || (editingSlot == 2 && subPanel2 == null),
                    onClick = { if (editingSlot == 1) onSelectSubPanel1(null) else onSelectSubPanel2(null) },
                    accentColor = SpatialColors.BearRose
                )

                SubPanelGroup.entries.forEach { grp ->
                    val filteredSp = SubPanelType.entries.filter {
                        it.group == grp && (q.isEmpty() || it.titleTr.contains(q, ignoreCase = true) || it.shortCode.contains(q, ignoreCase = true))
                    }
                    if (filteredSp.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text(grp.titleTr, style = MaterialTheme.typography.labelSmall, color = SpatialColors.VectorViolet)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            filteredSp.forEach { sp ->
                                val selected = if (editingSlot == 1) subPanel1 == sp else subPanel2 == sp
                                SpatialGlassChip(
                                    text = "${sp.shortCode} · ${sp.titleTr} [${sp.family.code}]",
                                    selected = selected,
                                    onClick = { if (editingSlot == 1) onSelectSubPanel1(sp) else onSelectSubPanel2(sp) },
                                    accentColor = sp.accentColor,
                                    leadingDotColor = if (selected) sp.accentColor else null
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * §11.3 "Girdim" Modal — 4 alan: Yön, Giriş Fiyatı, Miktar(USD)/Kaldıraç, Stop
 */
@Composable
fun EnterPositionModal(
    symbol: String,
    defaultPrice: Double,
    defaultVenue: ExchangeVenue,
    tradeCall: TradeCall?,
    onConfirm: (SignalDirection, Double, Double, Int, Double, ExchangeVenue) -> Unit,
    onDismiss: () -> Unit
) {
    BackHandler(onBack = onDismiss)
    var side by remember {
        mutableStateOf(
            if (tradeCall?.side == SignalDirection.SAT) SignalDirection.SAT else SignalDirection.AL
        )
    }
    var selectedVenue by remember { mutableStateOf(tradeCall?.venue ?: defaultVenue) }
    var entryText by remember { mutableStateOf(NexusDecisionEngine.formatPx(tradeCall?.entryZone?.let { (it.first + it.second) * 0.5 } ?: defaultPrice)) }
    var sizeText by remember { mutableStateOf((tradeCall?.sizeUsd?.toInt() ?: 500).toString()) }
    var leverage by remember { mutableIntStateOf(tradeCall?.leverage?.coerceIn(2, 10) ?: 3) }
    val defaultSl = tradeCall?.stop ?: if (side == SignalDirection.AL) defaultPrice * 0.985 else defaultPrice * 1.015
    var stopText by remember { mutableStateOf(NexusDecisionEngine.formatPx(defaultSl)) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xB304070F))
            .clickable(onClick = onDismiss)
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        SpatialGlassPanel(
            depth = GlassDepth.FOREGROUND,
            accentGlow = if (side == SignalDirection.AL) SpatialColors.BullEmerald else SpatialColors.BearRose,
            cornerRadius = 24.dp,
            contentPadding = PaddingValues(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = false) {}
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("İŞLEMİ ALDIM · $symbol MANUEL TAKİP", style = MaterialTheme.typography.titleMedium, color = SpatialColors.TextPrimary)
                    Text(
                        text = "MANUAL_UNVERIFIED · Borsa API bağlı değildir, kullanıcı beyanına dayalı izleme başlatılır.",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 9.sp,
                        color = SpatialColors.WarnAmber
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.minimumInteractiveComponentSize()) {
                    Icon(Icons.Rounded.Close, contentDescription = "Kapat", tint = SpatialColors.TextSecondary)
                }
            }
            Spacer(Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                ExchangeVenue.entries.forEach { venue ->
                    SpatialGlassChip(
                        text = venue.code,
                        selected = selectedVenue == venue,
                        onClick = { selectedVenue = venue },
                        accentColor = SpatialColors.SpatialCyan
                    )
                }
            }
            Spacer(Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                SpatialGlassChip(
                    text = "LONG",
                    selected = side == SignalDirection.AL,
                    onClick = { side = SignalDirection.AL },
                    accentColor = SpatialColors.BullEmerald
                )
                SpatialGlassChip(
                    text = "SHORT",
                    selected = side == SignalDirection.SAT,
                    onClick = { side = SignalDirection.SAT },
                    accentColor = SpatialColors.BearRose
                )
            }

            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = entryText,
                onValueChange = { entryText = it },
                label = { Text("Giriş Fiyatı") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = SpatialColors.SpatialCyan,
                    unfocusedBorderColor = SpatialColors.RimMid,
                    focusedTextColor = SpatialColors.TextPrimary,
                    unfocusedTextColor = SpatialColors.TextPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = sizeText,
                    onValueChange = { sizeText = it },
                    label = { Text("Miktar (USDT)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SpatialColors.SpatialCyan,
                        unfocusedBorderColor = SpatialColors.RimMid,
                        focusedTextColor = SpatialColors.TextPrimary,
                        unfocusedTextColor = SpatialColors.TextPrimary
                    ),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = stopText,
                    onValueChange = { stopText = it },
                    label = { Text("Stop Loss") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SpatialColors.BearRose,
                        unfocusedBorderColor = SpatialColors.RimMid,
                        focusedTextColor = SpatialColors.TextPrimary,
                        unfocusedTextColor = SpatialColors.TextPrimary
                    ),
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Kaldıraç:", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = SpatialColors.TextSecondary)
                listOf(2, 3, 5, 10).forEach { lev ->
                    SpatialGlassChip(
                        text = "${lev}x",
                        selected = leverage == lev,
                        onClick = { leverage = lev },
                        accentColor = if (lev == 10) SpatialColors.WarnAmber else SpatialColors.SpatialCyan
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    val e = entryText.replace(",", ".").toDoubleOrNull() ?: defaultPrice
                    val s = sizeText.replace(",", ".").toDoubleOrNull() ?: 500.0
                    val sl = stopText.replace(",", ".").toDoubleOrNull() ?: defaultSl
                    onConfirm(side, e, s, leverage, sl, selectedVenue)
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (side == SignalDirection.AL) SpatialColors.BullEmerald else SpatialColors.BearRose,
                    contentColor = SpatialColors.VoidObsidian
                ),
                modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize()
            ) {
                Text("Manuel Pozisyon Takibini Başlat", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/**
 * §11.6 "Neden?" Çekmecesi (5 Kademeli Açıklama + Gemini AI Sentez + Sohbet)
 */
@Composable
fun WhyDrawerModal(
    bundle: MarketBundle,
    snapshot: EngineSnapshot,
    tradeCall: TradeCall?,
    aiBriefing: AiBriefingState,
    chatMessages: List<AgentChatMessage>,
    isAgentStreaming: Boolean,
    onRefreshBriefing: () -> Unit,
    onSendChat: (String) -> Unit,
    onClearChat: () -> Unit,
    onDismiss: () -> Unit
) {
    BackHandler(onBack = onDismiss)
    var chatInput by remember { mutableStateOf("") }
    var showRaw by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xC004070F))
            .clickable(onClick = onDismiss)
            .padding(12.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        SpatialGlassPanel(
            depth = GlassDepth.FOREGROUND,
            accentGlow = SpatialColors.SpatialCyan,
            cornerRadius = 24.dp,
            contentPadding = PaddingValues(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = false) {}
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text("NEDEN? · KADEMELİ AJAN RAPORU", style = MaterialTheme.typography.titleSmall, color = SpatialColors.SpatialCyan)
                Row {
                    IconButton(onClick = onRefreshBriefing, modifier = Modifier.minimumInteractiveComponentSize()) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "AI Yenile", tint = SpatialColors.SpatialCyan)
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.minimumInteractiveComponentSize()) {
                        Icon(Icons.Rounded.Close, contentDescription = "Kapat", tint = SpatialColors.TextSecondary)
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(470.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // Stage 1: 3 Reasons + 2 Risks
                Text("1. 3 GEREKÇE & 2 RİSK", style = MaterialTheme.typography.labelSmall, color = SpatialColors.BullEmerald)
                Spacer(Modifier.height(4.dp))
                (tradeCall?.reasons ?: snapshot.signal.why).take(3).forEach { r ->
                    Text("✓ $r", style = MaterialTheme.typography.bodySmall, color = SpatialColors.TextPrimary, modifier = Modifier.padding(vertical = 2.dp))
                }
                tradeCall?.risks?.take(2)?.forEach { rk ->
                    Text("⚠ $rk", style = MaterialTheme.typography.bodySmall, color = SpatialColors.WarnAmber, modifier = Modifier.padding(vertical = 2.dp))
                }

                Spacer(Modifier.height(10.dp))

                // Stage 2: Family Votes & N_eff
                Text("2. AİLE OYLARI (N_eff=${"%.1f".format(snapshot.signal.nEff)})", style = MaterialTheme.typography.labelSmall, color = SpatialColors.SpatialCyan)
                Spacer(Modifier.height(4.dp))
                snapshot.signal.families.values.forEach { fv ->
                    val fc = if (fv.score > 0.12) SpatialColors.BullEmerald else if (fv.score < -0.12) SpatialColors.BearRose else SpatialColors.TextSecondary
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                        Text("${fv.family.code} · ${fv.family.titleTr}", fontFamily = JetBrainsMonoFamily, fontSize = 10.sp, color = SpatialColors.TextPrimary)
                        Text("${"%+.2f".format(fv.score)} (${fv.summary})", fontFamily = JetBrainsMonoFamily, fontSize = 10.sp, color = fc)
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Stage 3: Formations, Regime, MTF, Macro Context
                Text("3. FORMASYON, REJİM, MTF & MAKRO", style = MaterialTheme.typography.labelSmall, color = SpatialColors.VectorViolet)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Rejim: ${snapshot.signal.regime.regime.labelTr} | MTF: ${"%+.2f".format(snapshot.signal.mtfAlign)} | Türev: ${snapshot.signal.derivState.labelTr}",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = SpatialColors.TextPrimary
                )
                snapshot.geometry.formations.forEach { f ->
                    Text("• Formasyon: ${f.nameTr} (Q=${f.qualityQ}${if (f.isBreakoutConfirmed) ", Onaylı" else ""})", fontFamily = JetBrainsMonoFamily, fontSize = 10.sp, color = SpatialColors.SpatialCyan)
                }
                bundle.macro?.let { m ->
                    Text(
                        text = "Makro: ${m.macroRegimeLabel} · BTC.D=${m.btcDominancePct?.let { "%.1f%%".format(it) } ?: "VERİ YOK"} · USDT.D=${m.usdtDominancePct?.let { "%.2f%%".format(it) } ?: "VERİ YOK"} · Kapsam %${m.coveragePct}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = SpatialColors.TextSecondary
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Kapanmış Bar: ${snapshot.signal.closedBarCount}/500${if (snapshot.signal.insufficientHistory500) " (INSUFFICIENT_HISTORY)" else ""}",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = if (snapshot.signal.insufficientHistory500) SpatialColors.WarnAmber else SpatialColors.BullEmerald
                )
                bundle.crossVenue?.let { cv ->
                    Text(
                        text = "Çoklu Borsa: ${cv.summaryText}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 9.5.sp,
                        color = if (cv.divergenceWarning) SpatialColors.WarnAmber else SpatialColors.SpatialCyan
                    )
                }
                snapshot.signal.entryLocation?.let { loc ->
                    Text(
                        text = "Konum & Tetik: ${loc.summary}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 9.5.sp,
                        color = SpatialColors.TextPrimary
                    )
                }
                snapshot.signal.microstructure?.let { ms ->
                    Text(
                        text = "Mikroyapı: ${ms.summary}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 9.5.sp,
                        color = SpatialColors.TextSecondary
                    )
                    Text(
                        text = "Kısıt: ${ms.limitationNote}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 8.5.sp,
                        color = SpatialColors.TextMuted
                    )
                }
                snapshot.signal.executionQuality?.let { eq ->
                    Text(
                        text = "Yürütme (${eq.orderStyle.code}): Dolum ${NexusDecisionEngine.formatPx(eq.expectedFillLow)}–${NexusDecisionEngine.formatPx(eq.expectedFillHigh)} · Toplam Maliyet ${"%.1f".format(eq.totalCostBps)} bps · Maks Slipaj ${"%.1f".format(eq.maxSlippageBps)} bps (${eq.feeAssumptionLabel})",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 9.5.sp,
                        color = if (eq.feasible) SpatialColors.BullEmerald else SpatialColors.BearRose
                    )
                }

                Spacer(Modifier.height(10.dp))

                // Stage 4: Conflicting Evidence (Red Badges)
                val conflicts = snapshot.evidenceMatrix.filter { it.status == EvidenceStatus.CELISKI }
                Text("4. ÇELİŞEN KANITLAR (${conflicts.size})", style = MaterialTheme.typography.labelSmall, color = SpatialColors.BearRose)
                Spacer(Modifier.height(4.dp))
                if (conflicts.isEmpty()) {
                    Text("Belirgin çelişen indikatör/yapı kanıtı yok.", style = MaterialTheme.typography.bodySmall, color = SpatialColors.TextMuted)
                } else {
                    conflicts.forEach { c ->
                        Text("✕ ${c.name}: ${c.detail}", fontFamily = JetBrainsMonoFamily, fontSize = 10.sp, color = SpatialColors.BearBright, modifier = Modifier.padding(vertical = 1.dp))
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Stage 5: Live Gemini AI Strategist Synthesis & Chat
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = SpatialColors.VectorViolet, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("5. GEMİNİ AJAN SENTEZİ & SOHBET", style = MaterialTheme.typography.labelSmall, color = SpatialColors.VectorViolet)
                }
                Spacer(Modifier.height(4.dp))
                when (aiBriefing) {
                    is AiBriefingState.Ready -> {
                        val r = aiBriefing.result
                        Text("${r.headline} (${r.modelName})", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 10.5.sp, color = SpatialColors.SpatialCyan)
                        Text(r.macroAndFlowRead, style = MaterialTheme.typography.bodySmall, color = SpatialColors.TextPrimary)
                        Text(r.formationAndIndicators, style = MaterialTheme.typography.bodySmall, color = SpatialColors.TextSecondary)
                        r.validatorNote?.let { vn ->
                            Text("Doğrulayıcı: $vn", fontFamily = JetBrainsMonoFamily, fontSize = 9.5.sp, color = SpatialColors.WarnAmber)
                        }
                    }
                    is AiBriefingState.KeyRequired -> Text(aiBriefing.message, style = MaterialTheme.typography.bodySmall, color = SpatialColors.WarnAmber)
                    is AiBriefingState.Error -> Text(aiBriefing.message, style = MaterialTheme.typography.bodySmall, color = SpatialColors.BearBright)
                    is AiBriefingState.Loading, is AiBriefingState.Idle -> Text("Gemini sentezi hazırlanıyor…", style = MaterialTheme.typography.bodySmall, color = SpatialColors.TextSecondary)
                }

                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Scalp mı uzun vade mi?", "Çelişki var mı?", "Stop güvenli mi?").forEach { qp ->
                        SpatialGlassChip(text = qp, selected = false, onClick = { onSendChat(qp) })
                    }
                    if (chatMessages.isNotEmpty()) {
                        IconButton(onClick = onClearChat) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = "Temizle", tint = SpatialColors.TextMuted, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                chatMessages.forEach { msg ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (msg.isUser) SpatialColors.SpatialCyan.copy(alpha = 0.14f) else Color(0x660A1120))
                            .padding(8.dp)
                    ) {
                        Text(
                            text = "${if (msg.isUser) "SİZ" else "AJAN"}: ${msg.text.ifBlank { "…" }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = SpatialColors.TextPrimary
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = chatInput,
                        onValueChange = { chatInput = it },
                        placeholder = { Text("Ajana soru sor…", fontSize = 11.5.sp, color = SpatialColors.TextMuted) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = {
                            if (chatInput.isNotBlank() && !isAgentStreaming) {
                                onSendChat(chatInput)
                                chatInput = ""
                            }
                        }),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = SpatialColors.SpatialCyan,
                            unfocusedBorderColor = SpatialColors.RimMid,
                            focusedTextColor = SpatialColors.TextPrimary,
                            unfocusedTextColor = SpatialColors.TextPrimary
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(6.dp))
                    IconButton(
                        onClick = {
                            if (chatInput.isNotBlank() && !isAgentStreaming) {
                                onSendChat(chatInput)
                                chatInput = ""
                            }
                        },
                        enabled = !isAgentStreaming,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(CircleShape)
                            .background(SpatialColors.SpatialCyan.copy(alpha = 0.2f))
                    ) {
                        if (isAgentStreaming) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = SpatialColors.SpatialCyan)
                        } else {
                            Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Gönder", tint = SpatialColors.SpatialCyan)
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                SpatialGlassChip(
                    text = if (showRaw) "Ham Değerleri Gizle" else "Ham Değerleri Göster",
                    selected = showRaw,
                    onClick = { showRaw = !showRaw }
                )
                if (showRaw) {
                    Spacer(Modifier.height(6.dp))
                    snapshot.evidenceMatrix.forEach { ev ->
                        Text("${ev.index}. ${ev.name} [${ev.family.code}] = ${ev.status.name} · ${ev.detail}", fontFamily = JetBrainsMonoFamily, fontSize = 9.sp, color = SpatialColors.TextMuted)
                    }
                }
            }
        }
    }
}

@Composable
fun SymbolPickerModal(
    currentSymbol: String,
    topTickers: List<TickerSummary>,
    onSelectSymbol: (String) -> Unit,
    onDismiss: () -> Unit
) {
    BackHandler(onBack = onDismiss)
    var query by remember { mutableStateOf("") }
    val defaults = listOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "XRPUSDT", "DOGEUSDT", "AVAXUSDT", "SUIUSDT", "LINKUSDT", "ADAUSDT")
    val items = remember(topTickers, query) {
        val base = if (topTickers.isNotEmpty()) topTickers.map { it.symbol } else defaults
        if (query.isBlank()) base else base.filter { it.contains(query.trim(), ignoreCase = true) }
    }
    val tickerMap = remember(topTickers) { topTickers.associateBy { it.symbol } }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xB304070F))
            .clickable(onClick = onDismiss)
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        SpatialGlassPanel(
            depth = GlassDepth.FOREGROUND,
            accentGlow = SpatialColors.SpatialCyan,
            cornerRadius = 24.dp,
            contentPadding = PaddingValues(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = false) {}
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("EN HACİMLİ ${items.size} VADELİ PARİTE", style = MaterialTheme.typography.titleMedium, color = SpatialColors.TextPrimary)
                IconButton(onClick = onDismiss, modifier = Modifier.minimumInteractiveComponentSize()) {
                    Icon(Icons.Rounded.Close, contentDescription = "Kapat", tint = SpatialColors.TextSecondary)
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("200 token içinde ara (Örn: BTC, SOL)…", color = SpatialColors.TextMuted) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = SpatialColors.SpatialCyan,
                    unfocusedBorderColor = SpatialColors.RimMid,
                    focusedTextColor = SpatialColors.TextPrimary,
                    unfocusedTextColor = SpatialColors.TextPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp)
            ) {
                if (query.isNotBlank() && items.none { it.equals(query.trim(), ignoreCase = true) }) {
                    val customSym = query.trim().uppercase().let { if (it.endsWith("USDT")) it else "${it}USDT" }
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(SpatialColors.SpatialCyan.copy(alpha = 0.16f))
                                .clickable { onSelectSymbol(customSym) }
                                .padding(12.dp)
                        ) {
                            Text("$customSym (Özel Pariteyi Aç)", fontFamily = JetBrainsMonoFamily, color = SpatialColors.SpatialCyan)
                        }
                    }
                }
                items(items, key = { it }) { sym ->
                    val ticker = tickerMap[sym]
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (sym == currentSymbol) SpatialColors.SpatialCyan.copy(alpha = 0.16f) else Color(0x440A101E))
                            .border(0.75.dp, SpatialColors.RimMid, RoundedCornerShape(12.dp))
                            .clickable { onSelectSymbol(sym) }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text(sym, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = SpatialColors.TextPrimary)
                        if (ticker != null) {
                            Text(
                                text = "${NexusDecisionEngine.formatPx(ticker.lastPrice)} (${"%+.2f".format(ticker.priceChangePct24h)}%)",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = if (ticker.priceChangePct24h >= 0) SpatialColors.BullEmerald else SpatialColors.BearRose
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FormationInspectorModal(
    formation: FormationPattern,
    onDismiss: () -> Unit
) {
    BackHandler(onBack = onDismiss)
    val accent = when (formation.bias) {
        MarkerPolarity.BULL -> SpatialColors.BullEmerald
        MarkerPolarity.BEAR -> SpatialColors.BearRose
        MarkerPolarity.NEUTRAL -> SpatialColors.SpatialCyan
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x9904070F))
            .clickable(onClick = onDismiss)
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        SpatialGlassPanel(
            depth = GlassDepth.FOREGROUND,
            accentGlow = accent,
            cornerRadius = 24.dp,
            contentPadding = PaddingValues(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = false) {}
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Text("${formation.category} FORMASYONU", style = MaterialTheme.typography.labelSmall, color = SpatialColors.TextMuted)
                    Text(formation.nameTr, style = MaterialTheme.typography.headlineSmall, color = accent)
                }
                IconButton(onClick = onDismiss, modifier = Modifier.minimumInteractiveComponentSize()) {
                    Icon(Icons.Rounded.Close, contentDescription = "Kapat", tint = SpatialColors.TextSecondary)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                SpatialMetricBadge("Kalite (Q)", "${formation.qualityQ}/100", if (formation.qualityQ >= 70) SpatialColors.BullEmerald else SpatialColors.WarnAmber, Modifier.weight(1f))
                SpatialMetricBadge("Kırılım", if (formation.isBreakoutConfirmed) "ONAYLI" else "BEKLENİYOR", accent, Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                SpatialMetricBadge("Boyun / Tetik", formation.necklinePrice?.let { NexusDecisionEngine.formatPx(it) } ?: "-", SpatialColors.TextPrimary, Modifier.weight(1f))
                SpatialMetricBadge("Ölçülü Hedef", formation.targetPrice?.let { NexusDecisionEngine.formatPx(it) } ?: "-", SpatialColors.BullEmerald, Modifier.weight(1f))
                SpatialMetricBadge("Geçersizlik", formation.invalidationPrice?.let { NexusDecisionEngine.formatPx(it) } ?: "-", SpatialColors.BearRose, Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = if (formation.qualityQ < 55) "Q < 55: Yalnızca görsel referans olarak çizilir, oylamaya katılmaz." else "Q ≥ 55: Yapı (S) ailesi ve AI Sinyal Botu tarafından aktif işlenir.",
                style = MaterialTheme.typography.bodySmall,
                color = SpatialColors.TextSecondary
            )
        }
    }
}
