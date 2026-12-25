package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import com.example.model.AgentOperatingMode
import com.example.model.ExchangeVenue
import com.example.model.GeminiConnectionStatus
import com.example.model.MarketBundle
import com.example.model.ParameterRegistry
import com.example.model.RiskSettings
import com.example.ui.components.GlassDepth
import com.example.ui.components.SpatialGlassChip
import com.example.ui.components.SpatialGlassPanel
import com.example.ui.components.SpatialMetricBadge
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.SpatialColors

/**
 * §9 & §11.8 Ayarlar, Risk Yöneticisi, Mod Seçimi, Kill Switch ve Firebase AI Logic Durumu
 */
@Composable
fun SettingsScreen(
    riskSettings: RiskSettings,
    params: ParameterRegistry,
    bundle: MarketBundle,
    geminiStatus: GeminiConnectionStatus,
    isTestingGemini: Boolean,
    onSelectOperatingMode: (AgentOperatingMode) -> Unit,
    onSelectPreferredVenue: (ExchangeVenue) -> Unit,
    onUpdateRiskSettings: (Double, Double, Double) -> Unit,
    onTriggerKillSwitch: () -> Unit,
    onTestGeminiConnection: () -> Unit,
    onToggleAdaptiveSupertrend: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 1. FIREBASE AI LOGIC + APP CHECK HEALTH & FAILOVER STATUS
        SpatialGlassPanel(
            depth = GlassDepth.FOREGROUND,
            accentGlow = if (geminiStatus.isOnline) SpatialColors.BullEmerald else SpatialColors.VectorViolet,
            cornerRadius = 12.dp,
            contentPadding = PaddingValues(11.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = SpatialColors.VectorViolet, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("FİREBASE AI & APP CHECK", style = MaterialTheme.typography.titleSmall, color = SpatialColors.TextPrimary)
                }
                StatusChip(
                    text = if (geminiStatus.isOnline) "ÇEVRİMİÇİ" else if (geminiStatus.keyConfigured) "HAZIR" else "KAPALI",
                    color = if (geminiStatus.isOnline) SpatialColors.BullEmerald else SpatialColors.WarnAmber
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(geminiStatus.statusMessage, style = MaterialTheme.typography.bodySmall, color = SpatialColors.TextSecondary)
            Spacer(Modifier.height(7.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                SpatialMetricBadge("Aktif Model", geminiStatus.activeModel, SpatialColors.SpatialCyan, Modifier.weight(1.35f))
                SpatialMetricBadge(
                    label = "Gecikme",
                    value = geminiStatus.lastLatencyMs?.let { "$it ms" } ?: "—",
                    valueColor = SpatialColors.BullEmerald,
                    modifier = Modifier.weight(0.65f)
                )
            }
            Spacer(Modifier.height(5.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                SpatialMetricBadge("Yedek Model", geminiStatus.fallbackModel, SpatialColors.VectorViolet, Modifier.weight(1.25f))
                SpatialMetricBadge("İstek / Yedek", "${geminiStatus.totalRequests} / ${geminiStatus.fallbackUses}", SpatialColors.TextPrimary, Modifier.weight(0.75f))
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onTestGeminiConnection,
                enabled = !isTestingGemini,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
            ) {
                if (isTestingGemini) {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = SpatialColors.SpatialCyan)
                    Spacer(Modifier.width(8.dp))
                    Text("Bağlantı Doğrulanıyor…", fontFamily = JetBrainsMonoFamily, fontSize = 10.5.sp, color = SpatialColors.SpatialCyan)
                } else {
                    Text("AI Altyapısını & Yedeği Test Et", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 10.5.sp, color = SpatialColors.SpatialCyan)
                }
            }
            Spacer(Modifier.height(5.dp))
            Text(
                text = "${geminiStatus.appCheckMode} · Devre kesici ve otomatik yedekleme aktif.",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 9.sp,
                color = SpatialColors.TextMuted
            )
        }

        // 2. OPERATING MODE & KILL SWITCH (§9)
        SpatialGlassPanel(
            depth = GlassDepth.MID,
            accentGlow = SpatialColors.BearRose,
            cornerRadius = 12.dp,
            contentPadding = PaddingValues(11.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Security, contentDescription = null, tint = SpatialColors.SpatialCyan, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(7.dp))
                Text("ÇALIŞMA MODU & ACİL DURDURMA", style = MaterialTheme.typography.titleSmall, color = SpatialColors.TextPrimary)
            }
            Spacer(Modifier.height(8.dp))
            Text("TERCİH EDİLEN YÜRÜTME BORSASI", style = MaterialTheme.typography.labelSmall, color = SpatialColors.SpatialCyan)
            Spacer(Modifier.height(5.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                ExchangeVenue.entries.forEach { venue ->
                    SpatialGlassChip(
                        text = venue.code,
                        selected = riskSettings.preferredVenue == venue,
                        onClick = { onSelectPreferredVenue(venue) },
                        accentColor = SpatialColors.SpatialCyan
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            AgentOperatingMode.entries.forEach { mode ->
                val isLocked = mode == AgentOperatingMode.SEMI_AUTO || mode == AgentOperatingMode.AUTO
                val selected = riskSettings.operatingMode == mode && !isLocked
                val c = if (isLocked) SpatialColors.TextMuted else SpatialColors.SpatialCyan
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp)
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) c.copy(alpha = 0.16f) else Color(0x440A1120))
                        .border(0.75.dp, if (selected) c else SpatialColors.RimMid, RoundedCornerShape(12.dp))
                        .clickable(enabled = !isLocked) { onSelectOperatingMode(mode) }
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = mode.labelTr,
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.5.sp,
                            color = if (selected) c else if (isLocked) SpatialColors.TextMuted else SpatialColors.TextPrimary
                        )
                        Text(
                            text = mode.descriptionTr,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 9.5.sp,
                            color = if (isLocked) SpatialColors.TextMuted else SpatialColors.TextSecondary
                        )
                    }
                    when {
                        isLocked -> StatusChip("KİLİTLİ", SpatialColors.WarnAmber)
                        selected -> StatusChip("AKTİF", c)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Button(
                onClick = onTriggerKillSwitch,
                colors = ButtonDefaults.buttonColors(containerColor = SpatialColors.BearRose, contentColor = Color.White),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("kill_switch_button")
            ) {
                Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("KILL SWITCH (TÜM POZİSYONLARI KAPAT)", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
            }
        }

        // 3. RISK GOVERNOR SETTINGS (§7)
        SpatialGlassPanel(
            depth = GlassDepth.BACK,
            cornerRadius = 12.dp,
            contentPadding = PaddingValues(11.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("RİSK YÖNETİCİSİ PARAMETRELERİ", style = MaterialTheme.typography.titleSmall, color = SpatialColors.TextPrimary)
            Spacer(Modifier.height(8.dp))

            Text("İşlem Başına Risk: %${"%.2f".format(riskSettings.riskPerTradePct)} (Tavan %1.0)", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = SpatialColors.SpatialCyan)
            Slider(
                value = riskSettings.riskPerTradePct.toFloat(),
                onValueChange = { onUpdateRiskSettings(riskSettings.capitalUsd, it.toDouble(), riskSettings.dailyLossLimitPct) },
                valueRange = 0.25f..1.0f,
                colors = SliderDefaults.colors(thumbColor = SpatialColors.SpatialCyan, activeTrackColor = SpatialColors.SpatialCyan)
            )

            Text("Günlük Maks. Zarar Limiti: %${"%.1f".format(riskSettings.dailyLossLimitPct)}", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = SpatialColors.WarnAmber)
            Slider(
                value = riskSettings.dailyLossLimitPct.toFloat(),
                onValueChange = { onUpdateRiskSettings(riskSettings.capitalUsd, riskSettings.riskPerTradePct, it.toDouble()) },
                valueRange = 1.0f..5.0f,
                colors = SliderDefaults.colors(thumbColor = SpatialColors.WarnAmber, activeTrackColor = SpatialColors.WarnAmber)
            )

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(1_000.0, 5_000.0, 10_000.0, 25_000.0).forEach { cap ->
                    val sel = riskSettings.capitalUsd.toInt() == cap.toInt()
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (sel) SpatialColors.SpatialCyan.copy(alpha = 0.2f) else Color(0x550A1120))
                            .border(0.75.dp, if (sel) SpatialColors.SpatialCyan else SpatialColors.RimMid, RoundedCornerShape(10.dp))
                            .clickable { onUpdateRiskSettings(cap, riskSettings.riskPerTradePct, riskSettings.dailyLossLimitPct) }
                            .padding(vertical = 6.dp)
                    ) {
                        Text("$${(cap / 1000).toInt()}K", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 11.sp, color = SpatialColors.TextPrimary)
                    }
                }
            }
        }

        // 4. ENGINE & DATA HEALTH
        SpatialGlassPanel(
            depth = GlassDepth.BACK,
            cornerRadius = 12.dp,
            contentPadding = PaddingValues(11.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Tune, contentDescription = null, tint = SpatialColors.SpatialCyan, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Column {
                        Text("Adaptive Supertrend (ER30)", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = SpatialColors.TextPrimary)
                        Text(if (params.supertrendAdaptiveMult) "Aktif" else "Sabit 3.0", fontFamily = JetBrainsMonoFamily, fontSize = 9.5.sp, color = SpatialColors.TextMuted)
                    }
                }
                Switch(
                    checked = params.supertrendAdaptiveMult,
                    onCheckedChange = { onToggleAdaptiveSupertrend() },
                    colors = SwitchDefaults.colors(checkedThumbColor = SpatialColors.SpatialCyan)
                )
            }

            Spacer(Modifier.height(8.dp))
            Text("VERİ KATMANI SAĞLIĞI", style = MaterialTheme.typography.labelSmall, color = SpatialColors.TextMuted)
            Spacer(Modifier.height(4.dp))
            bundle.qualities.values.forEach { q ->
                val qc = if (q.isDegraded) SpatialColors.WarnAmber else SpatialColors.BullEmerald
                Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(q.layer, fontFamily = JetBrainsMonoFamily, fontSize = 10.sp, color = SpatialColors.TextSecondary)
                    Text("${q.statusTextTr} · %${(q.quality * 100).toInt()}", fontFamily = JetBrainsMonoFamily, fontSize = 10.sp, color = qc)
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
