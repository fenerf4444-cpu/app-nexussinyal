package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.Assessment
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import com.example.model.EngineSnapshot
import com.example.model.JournalEntry
import com.example.model.PerformanceSummary
import com.example.model.SignalDirection
import com.example.ui.components.GlassDepth
import com.example.ui.components.SpatialGlassPanel
import com.example.ui.components.SpatialMetricBadge
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.SpatialColors

/**
 * §11.7 Performans & Öğrenme Döngüsü Ekranı
 */
@Composable
fun PerformanceScreen(
    summary: PerformanceSummary,
    journal: List<JournalEntry>,
    snapshot: EngineSnapshot,
    modifier: Modifier = Modifier
) {
    val valM = snapshot.validation
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        // 1. LIVE AGENT SCOREBOARD
        SpatialGlassPanel(
            depth = GlassDepth.FOREGROUND,
            accentGlow = if (summary.totalR >= 0) SpatialColors.BullEmerald else SpatialColors.BearRose,
            cornerRadius = 12.dp,
            contentPadding = PaddingValues(11.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Assessment, contentDescription = null, tint = SpatialColors.SpatialCyan, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(7.dp))
                Text("AJAN PERFORMANS & GÜNLÜK", style = MaterialTheme.typography.titleSmall, color = SpatialColors.TextPrimary)
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                SpatialMetricBadge(
                    label = "Toplam R",
                    value = "%+.2fR".format(summary.totalR),
                    valueColor = if (summary.totalR >= 0) SpatialColors.BullEmerald else SpatialColors.BearRose,
                    modifier = Modifier.weight(1f)
                )
                SpatialMetricBadge(
                    label = "İsabet",
                    value = if (summary.totalTrades > 0) "%${"%.0f".format(summary.winRatePct)} (${summary.wins}/${summary.totalTrades})" else "0/0",
                    valueColor = SpatialColors.SpatialCyan,
                    modifier = Modifier.weight(1.2f)
                )
                SpatialMetricBadge(
                    label = "Ort. R",
                    value = "%+.2fR".format(summary.avgR),
                    valueColor = if (summary.avgR >= 0) SpatialColors.BullEmerald else SpatialColors.BearRose,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                SpatialMetricBadge("Maks. DD", "%${"%.2f".format(summary.maxDrawdownPct)}", SpatialColors.WarnAmber, Modifier.weight(1f))
                SpatialMetricBadge("FlipRate/24s", "${summary.flipRate24h} / 2", if (summary.flipRate24h <= 2) SpatialColors.BullEmerald else SpatialColors.BearRose, Modifier.weight(1f))
                SpatialMetricBadge(
                    label = "Brier Skoru",
                    value = summary.brierScore?.let { "%.3f".format(it) } ?: "n<20",
                    valueColor = SpatialColors.VectorViolet,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (summary.calibrationReady) {
                    "Kalibrasyon hazır (n≥200) · Olasılıklar güven aralığı ile gösteriliyor."
                } else {
                    "Kalibre olasılık için n≥200 örneklem gerekli (${summary.totalTrades}/200). Şu an dürüst skor gösteriliyor."
                },
                style = MaterialTheme.typography.bodySmall,
                color = SpatialColors.TextSecondary
            )
        }

        Spacer(Modifier.height(10.dp))

        // 2. WALK-FORWARD OOS BACKTEST CARD (FAZ 0)
        SpatialGlassPanel(
            depth = GlassDepth.MID,
            accentGlow = if (valM.insufficientSample) SpatialColors.WarnAmber else SpatialColors.BullEmerald,
            cornerRadius = 12.dp,
            contentPadding = PaddingValues(11.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Verified, contentDescription = null, tint = SpatialColors.SpatialCyan, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("WALK-FORWARD OOS DOĞRULAMA (${snapshot.signal.symbol})", style = MaterialTheme.typography.titleSmall, color = SpatialColors.TextPrimary)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                SpatialMetricBadge("OOS İşlem", "${valM.sampleTrades}", if (valM.insufficientSample) SpatialColors.WarnAmber else SpatialColors.SpatialCyan, Modifier.weight(1f))
                SpatialMetricBadge("Wilson %95 Alt", "%${"%.0f".format(valM.wilsonLowerBoundPct)}", SpatialColors.BullEmerald, Modifier.weight(1f))
                SpatialMetricBadge("Net Expect.", "%+.2fR".format(valM.expectancyR), if (valM.expectancyR >= 0) SpatialColors.BullEmerald else SpatialColors.BearRose, Modifier.weight(1f))
                SpatialMetricBadge("PF", "%.2f".format(valM.profitFactor), SpatialColors.TextPrimary, Modifier.weight(0.8f))
            }
            if (valM.insufficientSample) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "YETERSİZ ÖRNEKLEM (n=${valM.sampleTrades} < 30): Daha fazla mum geçmişi yüklenmeden istatistiksel kesinlik çıkarılamaz.",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 9.5.sp,
                    color = SpatialColors.WarnAmber
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // 3. PLAYBOOK BREAKDOWN
        if (summary.playbookStats.isNotEmpty()) {
            SpatialGlassPanel(
                depth = GlassDepth.BACK,
                cornerRadius = 20.dp,
                contentPadding = PaddingValues(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("PLAYBOOK PERFORMANSI & BOZULMA İZLEYİCİ", style = MaterialTheme.typography.titleSmall, color = SpatialColors.TextPrimary)
                Spacer(Modifier.height(8.dp))
                summary.playbookStats.forEach { pb ->
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0x550A1120))
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Column {
                            Text("${pb.playbookId}${if (pb.inObservation) " [GÖZLEM]" else ""}", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 11.sp, color = if (pb.inObservation) SpatialColors.WarnAmber else SpatialColors.TextPrimary)
                            Text("${pb.trades} işlem · İsabet %${"%.0f".format(pb.winRatePct)}", fontFamily = JetBrainsMonoFamily, fontSize = 9.5.sp, color = SpatialColors.TextSecondary)
                        }
                        Text("%+.2fR".format(pb.totalR), fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = if (pb.totalR >= 0) SpatialColors.BullEmerald else SpatialColors.BearRose)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        // 4. JOURNAL HISTORY ("Karar vs Sonuç")
        SpatialGlassPanel(
            depth = GlassDepth.BACK,
            cornerRadius = 20.dp,
            contentPadding = PaddingValues(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("KARAR vs SONUÇ GÜNLÜĞÜ", style = MaterialTheme.typography.titleSmall, color = SpatialColors.TextPrimary)
            Spacer(Modifier.height(8.dp))
            if (journal.isEmpty()) {
                Text(
                    text = "Henüz kapanmış işlem kaydı yok. Pozisyon açıp kapattıkça triple-barrier (TP/SL/Zaman) günlüğü burada birikir.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SpatialColors.TextMuted
                )
            } else {
                journal.sortedByDescending { it.closedAtMs }.take(25).forEach { entry ->
                    val c = if (entry.realizedR >= 0) SpatialColors.BullEmerald else SpatialColors.BearRose
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0x550A1120))
                            .border(0.6.dp, c.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${entry.symbol} · ${if (entry.side == SignalDirection.AL) "LONG" else "SHORT"} · ${entry.outcome.labelTr}",
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.5.sp,
                                color = SpatialColors.TextPrimary
                            )
                            Text(
                                text = "Giriş ${NexusDecisionEngine.formatPx(entry.entryPrice)} → Çıkış ${NexusDecisionEngine.formatPx(entry.exitPrice)} · ${entry.playbookId}",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 9.5.sp,
                                color = SpatialColors.TextSecondary
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("%+.2fR".format(entry.realizedR), fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 11.5.sp, color = c)
                            Text("%+.2f$".format(entry.realizedUsd), fontFamily = JetBrainsMonoFamily, fontSize = 9.5.sp, color = c)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(
            text = "Yatırım tavsiyesi değildir; kaldıraçlı işlem sermayenin tamamını kaybettirebilir.",
            style = MaterialTheme.typography.labelSmall,
            color = SpatialColors.TextMuted,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Spacer(Modifier.height(20.dp))
    }
}
