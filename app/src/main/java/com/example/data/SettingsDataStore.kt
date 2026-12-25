package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.OverlayLayer
import com.example.model.SubPanelType
import com.example.model.Timeframe
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.nexusDataStore: DataStore<Preferences> by preferencesDataStore(name = "nexus_qe_prefs")

data class UserChartPreferences(
    val symbol: String = "BTCUSDT",
    val timeframe: Timeframe = Timeframe.H1,
    val activeOverlays: Set<OverlayLayer> = OverlayLayer.entries.filter { it.defaultEnabled }.toSet(),
    val subPanel1: SubPanelType? = SubPanelType.RSI,
    val subPanel2: SubPanelType? = SubPanelType.NQ_REVERSAL_MATRIX,
    val adaptiveSupertrend: Boolean = true
)

class SettingsDataStore(private val context: Context) {
    private object Keys {
        val SYMBOL = stringPreferencesKey("symbol")
        val TIMEFRAME = stringPreferencesKey("timeframe")
        val OVERLAYS = stringSetPreferencesKey("overlays")
        val SUB_PANEL_1 = stringPreferencesKey("sub_panel_1")
        val SUB_PANEL_2 = stringPreferencesKey("sub_panel_2")
        val ADAPTIVE_ST = booleanPreferencesKey("adaptive_supertrend")
    }

    val preferencesFlow: Flow<UserChartPreferences> = context.nexusDataStore.data.map { prefs ->
        val symbol = prefs[Keys.SYMBOL] ?: "BTCUSDT"
        val tf = Timeframe.fromCode(prefs[Keys.TIMEFRAME] ?: "1h")
        val overlaySet = prefs[Keys.OVERLAYS]?.mapNotNull { name ->
            OverlayLayer.entries.firstOrNull { it.name == name }
        }?.toSet() ?: OverlayLayer.entries.filter { it.defaultEnabled }.toSet()

        val sp1Name = prefs[Keys.SUB_PANEL_1]
        val sp1 = when (sp1Name) {
            null -> SubPanelType.RSI
            "NONE" -> null
            else -> SubPanelType.entries.firstOrNull { it.name == sp1Name } ?: SubPanelType.RSI
        }
        val sp2Name = prefs[Keys.SUB_PANEL_2]
        val sp2 = when (sp2Name) {
            null -> SubPanelType.NQ_REVERSAL_MATRIX
            "NONE" -> null
            else -> SubPanelType.entries.firstOrNull { it.name == sp2Name } ?: SubPanelType.NQ_REVERSAL_MATRIX
        }
        val adaptiveSt = prefs[Keys.ADAPTIVE_ST] ?: true
        UserChartPreferences(symbol, tf, overlaySet, sp1, sp2, adaptiveSt)
    }

    suspend fun setSymbol(symbol: String) {
        context.nexusDataStore.edit { it[Keys.SYMBOL] = symbol }
    }

    suspend fun setTimeframe(tf: Timeframe) {
        context.nexusDataStore.edit { it[Keys.TIMEFRAME] = tf.apiCode }
    }

    suspend fun setOverlays(overlays: Set<OverlayLayer>) {
        context.nexusDataStore.edit { it[Keys.OVERLAYS] = overlays.map { o -> o.name }.toSet() }
    }

    suspend fun setSubPanel1(panel: SubPanelType?) {
        context.nexusDataStore.edit { it[Keys.SUB_PANEL_1] = panel?.name ?: "NONE" }
    }

    suspend fun setSubPanel2(panel: SubPanelType?) {
        context.nexusDataStore.edit { it[Keys.SUB_PANEL_2] = panel?.name ?: "NONE" }
    }

    suspend fun setAdaptiveSupertrend(enabled: Boolean) {
        context.nexusDataStore.edit { it[Keys.ADAPTIVE_ST] = enabled }
    }
}
