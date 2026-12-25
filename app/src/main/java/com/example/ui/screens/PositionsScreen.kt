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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.WarningAmber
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.engine.NexusDecisionEngine
import com.example.model.ActivePosition
import com.example.model.AlertUrgency
import com.example.model.GuardianAction
import com.example.model.PositionAdvice
import com.example.model.SignalDirection
import com.example.ui.components.GlassDepth
import com.example.ui.components.SpatialGlassPanel
import com.example.ui.components.SpatialMetricBadge
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.SpatialColors

/**
 * §11.3 Pozisyonlarım Ekranı + §6 Position Guardian
 */
@Composable
fun PositionsScreen(
    positions: List<ActivePosition>,
    advices: Map<String, PositionAdvice>,
    onOpenNewEntry: () -> Unit,
    onApplyStop: (String, Double) -> Unit,
    onPartialClose: (String, Int) -> Unit,
    onTogglePauseAlerts: (String) -> Unit,
    onClosePosition: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        SpatialGlassPanel(
            depth = GlassDepth.MID,
            accentGlow = SpatialColors.SpatialCyan,
            cornerRadius = 12.dp,
            contentPadding = PaddingValues(11.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Shield, contentDescription = null, tint = SpatialColors.SpatialCyan, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(7.dp))
                    Column {
                        Text("POSITION GUARDIAN", style = MaterialTheme.typography.titleSmall, color = SpatialColors.TextPrimary)
                        Text(
                            text = "${positions.size}/3 aktif pozisyon izleniyor",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            color = SpatialColors.TextSecondary
                        )
                    }
                }
                Button(
                    onClick = onOpenNewEntry,
                    colors = ButtonDefaults.buttonColors(containerColor = SpatialColors.SpatialCyan, contentColor = SpatialColors.VoidObsidian),
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("İŞLEMİ ALDIM", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 10.5.sp)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Not: Uyarılar aktif oturum / ön plan fiyat akışına (LAST/MARK) dayanır; uygulama tamamen kapalıyken kesintisiz bildirim için sunucu işçisi gerekir. Borsa emir dolumları MANUAL_UNVERIFIED olarak kullanıcı tarafından teyit edilir.",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 9.sp,
                color = SpatialColors.TextMuted
            )
        }

        Spacer(Modifier.height(10.dp))

        if (positions.isEmpty()) {
            SpatialGlassPanel(
                depth = GlassDepth.BACK,
                cornerRadius = 12.dp,
                contentPadding = PaddingValues(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Henüz takip edilen açık pozisyon yok.", style = MaterialTheme.typography.titleSmall, color = SpatialColors.TextPrimary)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Ajan sekmesinde bir fırsata 'Girdim' dediğinizde veya yukarıdan manuel girdiğinizde Position Guardian stop güvenliği, TP1 başabaş ve tepe tükenme uyarılarını otomatik izler.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SpatialColors.TextSecondary
                )
            }
        } else {
            positions.forEach { pos ->
                val advice = advices[pos.id]
                val sideColor = if (pos.side == SignalDirection.AL) SpatialColors.BullEmerald else SpatialColors.BearRose
                val adviceColor = when (advice?.action) {
                    GuardianAction.CIK -> SpatialColors.BearRose
                    GuardianAction.STOP_SIKI, GuardianAction.KISMI_KAR, GuardianAction.TERS_DONUS -> SpatialColors.WarnAmber
                    else -> SpatialColors.BullEmerald
                }
                val pnlR = advice?.pnlR ?: 0.0
                val pnlColor = if (pnlR >= 0) SpatialColors.BullEmerald else SpatialColors.BearRose

                SpatialGlassPanel(
                    depth = GlassDepth.FOREGROUND,
                    accentGlow = adviceColor,
                    cornerRadius = 22.dp,
                    contentPadding = PaddingValues(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(pos.symbol, fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = SpatialColors.TextPrimary)
                            Spacer(Modifier.width(5.dp))
                            StatusChip(text = "${pos.side.labelTr} ${pos.leverage}x", color = sideColor)
                            Spacer(Modifier.width(5.dp))
                            StatusChip(text = pos.venue.code, color = SpatialColors.SpatialCyan)
                            Spacer(Modifier.width(5.dp))
                            StatusChip(text = pos.verificationStatus, color = SpatialColors.WarnAmber)
                        }
                        StatusChip(text = if (pos.alertsPaused) "DURAKLATILDI" else (advice?.action?.labelTr ?: "TUT"), color = adviceColor)
                    }

                    Spacer(Modifier.height(8.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        SpatialMetricBadge(
                            label = "Canlı PnL",
                            value = "${"%+.2f".format(pnlR)}R (${"%+.1f".format(advice?.pnlPct ?: 0.0)}%)",
                            valueColor = pnlColor,
                            modifier = Modifier.weight(1.2f)
                        )
                        SpatialMetricBadge(
                            label = "Giriş",
                            value = NexusDecisionEngine.formatPx(pos.entryPrice),
                            valueColor = SpatialColors.TextPrimary,
                            modifier = Modifier.weight(0.9f)
                        )
                        SpatialMetricBadge(
                            label = "Stop",
                            value = NexusDecisionEngine.formatPx(pos.stopLoss),
                            valueColor = SpatialColors.BearRose,
                            modifier = Modifier.weight(0.9f)
                        )
                    }

                    Spacer(Modifier.height(6.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        SpatialMetricBadge(
                            label = "TP1",
                            value = NexusDecisionEngine.formatPx(pos.tp1),
                            valueColor = SpatialColors.BullEmerald,
                            modifier = Modifier.weight(1f)
                        )
                        SpatialMetricBadge(
                            label = "Liq Mesafe",
                            value = "%${"%.1f".format(advice?.liqDistancePct ?: 0.0)}",
                            valueColor = if ((advice?.liqDistancePct ?: 10.0) < 5.0) SpatialColors.BearRose else SpatialColors.WarnAmber,
                            modifier = Modifier.weight(1f)
                        )
                        SpatialMetricBadge(
                            label = "Bar / Boyut",
                            value = "${pos.barsHeld}b · $${"%.0f".format(pos.quantityUsd)}",
                            valueColor = SpatialColors.TextSecondary,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (advice != null) {
                        Spacer(Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(adviceColor.copy(alpha = 0.12f))
                                .border(0.75.dp, adviceColor.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                .padding(10.dp)
                        ) {
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (advice.urgency != AlertUrgency.BILGI) {
                                        Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = adviceColor, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(5.dp))
                                    }
                                    Text(
                                        text = "${advice.urgency.labelTr} · ${advice.alertCode} · ${advice.priceSourceTag}",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 9.5.sp,
                                        color = adviceColor
                                    )
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(advice.explanation, style = MaterialTheme.typography.bodySmall, color = SpatialColors.TextPrimary)
                                if (pnlR < 0) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = "Plan geçerli mi?: ${if (advice.planStillValid) "EVET (Stop korunuyor, ortalama düşürme yok)" else "HAYIR (Rejim/yapı bozuldu)"}",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 9.5.sp,
                                        color = if (advice.planStillValid) SpatialColors.SpatialCyan else SpatialColors.BearRose
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        advice?.newStop?.let { ns ->
                            Button(
                                onClick = { onApplyStop(pos.id, ns) },
                                colors = ButtonDefaults.buttonColors(containerColor = SpatialColors.SpatialCyan, contentColor = SpatialColors.VoidObsidian),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                modifier = Modifier.weight(1f).minimumInteractiveComponentSize()
                            ) {
                                Text("Stop Taşı", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                            }
                        }
                        OutlinedButton(
                            onClick = { onTogglePauseAlerts(pos.id) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f).minimumInteractiveComponentSize()
                        ) {
                            Text(
                                text = if (pos.alertsPaused) "SÜRDÜR" else "DURAKLAT",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 9.5.sp,
                                color = SpatialColors.SpatialCyan
                            )
                        }
                        OutlinedButton(
                            onClick = { onPartialClose(pos.id, advice?.closePct ?: 50) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                            modifier = Modifier.weight(0.9f).minimumInteractiveComponentSize()
                        ) {
                            Text("%${advice?.closePct ?: 50} Çık", fontFamily = JetBrainsMonoFamily, fontSize = 9.5.sp, color = SpatialColors.WarnAmber)
                        }
                        OutlinedButton(
                            onClick = { onClosePosition(pos.id) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1.1f).minimumInteractiveComponentSize()
                        ) {
                            Text("İŞLEMDEN ÇIKTIM", fontFamily = JetBrainsMonoFamily, fontSize = 9.sp, color = SpatialColors.BearRose, maxLines = 1)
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
