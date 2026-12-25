package com.example.ui.screens

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.engine.NexusDecisionEngine
import com.example.model.BotDecisionState
import com.example.model.MarketBundle
import com.example.model.ScannerHit
import com.example.model.SignalDirection
import com.example.model.TickerSummary
import com.example.model.TradeHorizon
import com.example.ui.components.GlassDepth
import com.example.ui.components.SpatialGlassChip
import com.example.ui.components.SpatialGlassPanel
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.SpatialColors

private enum class ScannerFilter(val labelTr: String) {
    ALL("Tümü (200)"),
    ACTIONABLE("Aktif Sinyal"),
    LONG("LONG"),
    SHORT("SHORT"),
    SCALP("SCALP"),
    SWING("UZUN VADELİ"),
    FORMATIONS("Formasyonlu")
}

@Composable
fun ScannerValidationScreen(
    bundle: MarketBundle,
    topTickers: List<TickerSummary>,
    scannerHits: List<ScannerHit>,
    isScanning: Boolean,
    scanScannedCount: Int,
    scanTotalCount: Int,
    onSelectSymbol: (String) -> Unit,
    onRefreshTickers: () -> Unit,
    onScanTop200: () -> Unit,
    modifier: Modifier = Modifier
) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(ScannerFilter.ALL) }

    val hitMap = remember(scannerHits) { scannerHits.associateBy { it.symbol } }

    val rows = remember(topTickers, hitMap, query, filter) {
        val base = topTickers.map { t ->
            t to hitMap[t.symbol]
        }
        val filteredByQuery = if (query.isBlank()) base else {
            val q = query.trim()
            base.filter { it.first.symbol.contains(q, ignoreCase = true) }
        }
        val filtered = when (filter) {
            ScannerFilter.ALL -> filteredByQuery
            ScannerFilter.ACTIONABLE -> filteredByQuery.filter { it.second?.botState?.isActionable == true }
            ScannerFilter.LONG -> filteredByQuery.filter { it.second?.direction == SignalDirection.AL }
            ScannerFilter.SHORT -> filteredByQuery.filter { it.second?.direction == SignalDirection.SAT }
            ScannerFilter.SCALP -> filteredByQuery.filter { it.second?.horizon == TradeHorizon.SCALP }
            ScannerFilter.SWING -> filteredByQuery.filter { it.second?.horizon == TradeHorizon.SWING }
            ScannerFilter.FORMATIONS -> filteredByQuery.filter { !it.second?.topFormation.isNullOrBlank() }
        }
        if (filter == ScannerFilter.ALL && query.isBlank()) {
            filtered.sortedWith(
                compareByDescending<Pair<TickerSummary, ScannerHit?>> { it.second?.botState?.isActionable == true }
                    .thenByDescending { it.second?.score ?: 0 }
                    .thenByDescending { it.first.quoteVolume24h }
            )
        } else filtered
    }

    val actionableCount = scannerHits.count { it.botState.isActionable }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        // Header Control Card
        SpatialGlassPanel(
            depth = GlassDepth.FOREGROUND,
            accentGlow = SpatialColors.SpatialCyan,
            cornerRadius = 12.dp,
            contentPadding = PaddingValues(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Radar, contentDescription = null, tint = SpatialColors.SpatialCyan, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(7.dp))
                    Column {
                        Text("VADELİ EN HACİMLİ 200 TARAYICI", style = MaterialTheme.typography.titleSmall, color = SpatialColors.TextPrimary)
                        Text(
                            text = "${topTickers.size} parite · ${scannerHits.size} tarandı · $actionableCount aktif sinyal (${bundle.tf.apiCode})",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            color = SpatialColors.TextSecondary
                        )
                    }
                }
                IconButton(onClick = onRefreshTickers, modifier = Modifier.minimumInteractiveComponentSize()) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Listeyi Yenile", tint = SpatialColors.SpatialCyan)
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("200 token içinde ara (BTC, SOL, SUI…)", fontSize = 11.5.sp, color = SpatialColors.TextMuted) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = SpatialColors.TextSecondary, modifier = Modifier.size(17.dp)) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = SpatialColors.SpatialCyan,
                        unfocusedBorderColor = SpatialColors.RimMid,
                        focusedTextColor = SpatialColors.TextPrimary,
                        unfocusedTextColor = SpatialColors.TextPrimary
                    ),
                    modifier = Modifier.weight(1f)
                )

                Button(
                    onClick = onScanTop200,
                    enabled = !isScanning && topTickers.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SpatialColors.SpatialCyan,
                        contentColor = SpatialColors.VoidObsidian
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("scan_200_button")
                ) {
                    Text(
                        text = if (isScanning) "$scanScannedCount/$scanTotalCount" else "200 Tara",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp
                    )
                }
            }

            if (isScanning && scanTotalCount > 0) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { (scanScannedCount.toFloat() / scanTotalCount.toFloat()).coerceIn(0f, 1f) },
                    color = SpatialColors.SpatialCyan,
                    trackColor = Color(0x3394A3B8),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                )
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ScannerFilter.entries.forEach { f ->
                    SpatialGlassChip(
                        text = f.labelTr,
                        selected = filter == f,
                        onClick = { filter = f },
                        accentColor = SpatialColors.SpatialCyan
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Scrollable 200-token list
        if (topTickers.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("En hacimli 200 vadeli parite yükleniyor…", style = MaterialTheme.typography.bodySmall, color = SpatialColors.TextSecondary)
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 20.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(rows, key = { it.first.symbol }) { (ticker, hit) ->
                    ScannerTokenRow(
                        ticker = ticker,
                        hit = hit,
                        isCurrent = ticker.symbol == bundle.symbol,
                        onClick = { onSelectSymbol(ticker.symbol) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ScannerTokenRow(
    ticker: TickerSummary,
    hit: ScannerHit?,
    isCurrent: Boolean,
    onClick: () -> Unit
) {
    val chgColor = if (ticker.priceChangePct24h >= 0) SpatialColors.BullEmerald else SpatialColors.BearRose
    val stateColor = when {
        hit == null -> SpatialColors.TextMuted
        hit.botState == BotDecisionState.TUZAK_RISKI -> SpatialColors.WarnAmber
        hit.direction == SignalDirection.AL -> SpatialColors.BullEmerald
        hit.direction == SignalDirection.SAT -> SpatialColors.BearRose
        else -> SpatialColors.TextSecondary
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(14.dp))
            .background(if (isCurrent) SpatialColors.SpatialCyan.copy(alpha = 0.16f) else Color(0x660B1221))
            .border(
                0.75.dp,
                if (isCurrent) SpatialColors.SpatialCyan.copy(alpha = 0.7f) else if (hit?.botState?.isActionable == true) stateColor.copy(alpha = 0.45f) else SpatialColors.RimMid,
                RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(ticker.symbol, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 12.5.sp, color = SpatialColors.TextPrimary)
                    if (hit != null) {
                        Spacer(Modifier.width(7.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(stateColor.copy(alpha = 0.18f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "${hit.botState.labelTr} · ${hit.score}",
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 9.5.sp,
                                color = stateColor
                            )
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "24s Hacim: $${formatVolBillions(ticker.quoteVolume24h)}" +
                        (hit?.let { " · ${it.horizon.shortBadge} · ${it.regimeLabel}" } ?: ""),
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 9.5.sp,
                    color = SpatialColors.TextMuted
                )
            }

            if (hit != null && hit.sparkline.size >= 4) {
                MiniSparkline(
                    points = hit.sparkline,
                    color = chgColor,
                    modifier = Modifier
                        .width(56.dp)
                        .height(24.dp)
                        .padding(horizontal = 6.dp)
                )
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(NexusDecisionEngine.formatPx(ticker.lastPrice), fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = SpatialColors.TextPrimary)
                Text("${"%+.2f".format(ticker.priceChangePct24h)}%", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.SemiBold, fontSize = 10.5.sp, color = chgColor)
            }
        }

        if (hit != null && (hit.topFormation != null || (hit.entry != null && hit.sl != null && hit.tp1 != null))) {
            Spacer(Modifier.height(5.dp))
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = hit.topFormation?.let { "Formasyon: $it" } ?: "ERKEN ${hit.erkenScore} · TUZAK ${hit.tuzakScore}",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 9.5.sp,
                    color = SpatialColors.SpatialCyan
                )
                if (hit.sl != null && hit.tp1 != null) {
                    Text(
                        text = "SL ${NexusDecisionEngine.formatPx(hit.sl)} · TP1 ${NexusDecisionEngine.formatPx(hit.tp1)}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 9.5.sp,
                        color = SpatialColors.TextSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniSparkline(points: List<Double>, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        if (points.size < 2) return@Canvas
        val minV = points.minOrNull() ?: return@Canvas
        val maxV = points.maxOrNull() ?: return@Canvas
        val span = (maxV - minV).coerceAtLeast(1e-9)
        val path = Path()
        points.forEachIndexed { idx, v ->
            val x = (idx.toFloat() / (points.size - 1)) * size.width
            val y = size.height - (((v - minV) / span).toFloat() * size.height)
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path = path, color = color, style = Stroke(width = 2.5f))
        val lastY = size.height - (((points.last() - minV) / span).toFloat() * size.height)
        drawCircle(color = color, radius = 3.5f, center = Offset(size.width, lastY))
    }
}

private fun formatVolBillions(v: Double): String {
    return when {
        v >= 1_000_000_000.0 -> "${"%.2f".format(v / 1_000_000_000.0)}B"
        v >= 1_000_000.0 -> "${"%.1f".format(v / 1_000_000.0)}M"
        else -> "${"%.0f".format(v)}"
    }
}
