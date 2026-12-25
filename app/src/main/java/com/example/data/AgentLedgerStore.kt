package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.ActivePosition
import com.example.model.AgentOperatingMode
import com.example.model.ExchangeVenue
import com.example.model.JournalEntry
import com.example.model.JournalOutcome
import com.example.model.RiskSettings
import com.example.model.SignalDirection
import com.example.model.Timeframe
import com.example.model.TradeHorizon
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.agentLedgerStore: DataStore<Preferences> by preferencesDataStore(name = "nexus_agent_ledger")

data class PersistedAgentLedger(
    val positions: List<ActivePosition> = emptyList(),
    val journal: List<JournalEntry> = emptyList(),
    val riskSettings: RiskSettings = RiskSettings()
)

class AgentLedgerStore(private val context: Context) {
    private object Keys {
        val POSITIONS_JSON = stringPreferencesKey("positions_json")
        val JOURNAL_JSON = stringPreferencesKey("journal_json")
        val SETTINGS_JSON = stringPreferencesKey("risk_settings_json")
    }

    val ledgerFlow: Flow<PersistedAgentLedger> = context.agentLedgerStore.data.map { prefs ->
        PersistedAgentLedger(
            positions = parsePositions(prefs[Keys.POSITIONS_JSON]),
            journal = parseJournal(prefs[Keys.JOURNAL_JSON]),
            riskSettings = parseSettings(prefs[Keys.SETTINGS_JSON])
        )
    }

    suspend fun savePositions(positions: List<ActivePosition>) {
        val arr = JSONArray()
        positions.forEach { p ->
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("tradeCallId", p.tradeCallId)
                put("symbol", p.symbol)
                put("timeframe", p.timeframe.apiCode)
                put("side", p.side.name)
                put("mode", p.mode.name)
                put("horizon", p.horizon.name)
                put("entryPrice", p.entryPrice)
                put("quantityUsd", p.quantityUsd)
                put("leverage", p.leverage)
                put("stopLoss", p.stopLoss)
                put("initialStopLoss", p.initialStopLoss)
                put("tp1", p.tp1)
                put("tp2", p.tp2)
                put("tp3", p.tp3)
                put("liqPrice", p.liqPrice)
                put("openedAtMs", p.openedAtMs)
                put("lastEvaluatedBarTime", p.lastEvaluatedBarTime)
                put("barsHeld", p.barsHeld)
                put("partialClosedPct", p.partialClosedPct)
                put("maxFavorableR", p.maxFavorableR)
                put("playbookId", p.playbookId)
                put("inputHash", p.inputHash)
                put("venue", p.venue.name)
                put("verificationStatus", p.verificationStatus)
                put("alertsPaused", p.alertsPaused)
                put("entryPriceBasis", p.entryPriceBasis)
            })
        }
        context.agentLedgerStore.edit { it[Keys.POSITIONS_JSON] = arr.toString() }
    }

    suspend fun saveJournal(journal: List<JournalEntry>) {
        val arr = JSONArray()
        journal.takeLast(300).forEach { j ->
            arr.put(JSONObject().apply {
                put("id", j.id)
                put("tradeCallId", j.tradeCallId)
                put("symbol", j.symbol)
                put("side", j.side.name)
                put("mode", j.mode.name)
                put("horizon", j.horizon.name)
                put("playbookId", j.playbookId)
                put("strategyVersion", j.strategyVersion)
                put("configHash", j.configHash)
                put("inputHash", j.inputHash)
                put("entryPrice", j.entryPrice)
                put("exitPrice", j.exitPrice)
                put("stopPrice", j.stopPrice)
                put("outcome", j.outcome.name)
                put("realizedR", j.realizedR)
                put("realizedUsd", j.realizedUsd)
                put("scoreAtEntry", j.scoreAtEntry)
                put("openedAtMs", j.openedAtMs)
                put("closedAtMs", j.closedAtMs)
            })
        }
        context.agentLedgerStore.edit { it[Keys.JOURNAL_JSON] = arr.toString() }
    }

    suspend fun saveRiskSettings(settings: RiskSettings) {
        val safeMode = if (settings.operatingMode == AgentOperatingMode.SEMI_AUTO || settings.operatingMode == AgentOperatingMode.AUTO) {
            AgentOperatingMode.ADVISOR
        } else settings.operatingMode
        val obj = JSONObject().apply {
            put("capitalUsd", settings.capitalUsd)
            put("riskPerTradePct", settings.riskPerTradePct.coerceIn(0.1, 1.0))
            put("dailyLossLimitPct", settings.dailyLossLimitPct)
            put("operatingMode", safeMode.name)
            put("autoKillSwitchArmed", settings.autoKillSwitchArmed)
            put("preferredVenue", settings.preferredVenue.name)
        }
        context.agentLedgerStore.edit { it[Keys.SETTINGS_JSON] = obj.toString() }
    }

    private fun parsePositions(raw: String?): List<ActivePosition> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                ActivePosition(
                    id = o.getString("id"),
                    tradeCallId = o.optString("tradeCallId", ""),
                    symbol = o.getString("symbol"),
                    timeframe = Timeframe.fromCode(o.optString("timeframe", "1h")),
                    side = SignalDirection.valueOf(o.optString("side", "AL")),
                    mode = runCatching { AgentOperatingMode.valueOf(o.optString("mode", "ADVISOR")) }.getOrDefault(AgentOperatingMode.ADVISOR),
                    horizon = runCatching { TradeHorizon.valueOf(o.optString("horizon", "SCALP")) }.getOrDefault(TradeHorizon.SCALP),
                    entryPrice = o.getDouble("entryPrice"),
                    quantityUsd = o.getDouble("quantityUsd"),
                    leverage = o.optInt("leverage", 3),
                    stopLoss = o.getDouble("stopLoss"),
                    initialStopLoss = o.optDouble("initialStopLoss", o.getDouble("stopLoss")),
                    tp1 = o.optDouble("tp1", 0.0),
                    tp2 = o.optDouble("tp2", 0.0),
                    tp3 = o.optDouble("tp3", 0.0),
                    liqPrice = o.optDouble("liqPrice", 0.0),
                    openedAtMs = o.optLong("openedAtMs", System.currentTimeMillis()),
                    lastEvaluatedBarTime = o.optLong("lastEvaluatedBarTime", 0L),
                    barsHeld = o.optInt("barsHeld", 0),
                    partialClosedPct = o.optInt("partialClosedPct", 0),
                    maxFavorableR = o.optDouble("maxFavorableR", 0.0),
                    playbookId = o.optString("playbookId", "P1"),
                    inputHash = o.optString("inputHash", ""),
                    venue = runCatching { ExchangeVenue.valueOf(o.optString("venue", "BINANCE")) }.getOrDefault(ExchangeVenue.BINANCE),
                    verificationStatus = o.optString("verificationStatus", "MANUAL_UNVERIFIED"),
                    alertsPaused = o.optBoolean("alertsPaused", false),
                    entryPriceBasis = o.optString("entryPriceBasis", "USER_REPORTED")
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun parseJournal(raw: String?): List<JournalEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                JournalEntry(
                    id = o.getString("id"),
                    tradeCallId = o.optString("tradeCallId", ""),
                    symbol = o.getString("symbol"),
                    side = SignalDirection.valueOf(o.optString("side", "AL")),
                    mode = runCatching { AgentOperatingMode.valueOf(o.optString("mode", "ADVISOR")) }.getOrDefault(AgentOperatingMode.ADVISOR),
                    horizon = runCatching { TradeHorizon.valueOf(o.optString("horizon", "SCALP")) }.getOrDefault(TradeHorizon.SCALP),
                    playbookId = o.optString("playbookId", "P1"),
                    strategyVersion = o.optString("strategyVersion", "nexus_agent_v1"),
                    configHash = o.optString("configHash", ""),
                    inputHash = o.optString("inputHash", ""),
                    entryPrice = o.getDouble("entryPrice"),
                    exitPrice = o.getDouble("exitPrice"),
                    stopPrice = o.getDouble("stopPrice"),
                    outcome = runCatching { JournalOutcome.valueOf(o.optString("outcome", "MANUAL")) }.getOrDefault(JournalOutcome.MANUAL),
                    realizedR = o.optDouble("realizedR", 0.0),
                    realizedUsd = o.optDouble("realizedUsd", 0.0),
                    scoreAtEntry = o.optInt("scoreAtEntry", 50),
                    openedAtMs = o.optLong("openedAtMs", 0L),
                    closedAtMs = o.optLong("closedAtMs", 0L)
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun parseSettings(raw: String?): RiskSettings {
        if (raw.isNullOrBlank()) return RiskSettings()
        return runCatching {
            val o = JSONObject(raw)
            val parsedMode = runCatching { AgentOperatingMode.valueOf(o.optString("operatingMode", "ADVISOR")) }
                .getOrDefault(AgentOperatingMode.ADVISOR)
            val safeMode = if (parsedMode == AgentOperatingMode.SEMI_AUTO || parsedMode == AgentOperatingMode.AUTO) {
                AgentOperatingMode.ADVISOR
            } else parsedMode
            RiskSettings(
                capitalUsd = o.optDouble("capitalUsd", 10_000.0),
                riskPerTradePct = o.optDouble("riskPerTradePct", 0.50).coerceIn(0.1, 1.0),
                dailyLossLimitPct = o.optDouble("dailyLossLimitPct", 2.0),
                operatingMode = safeMode,
                autoKillSwitchArmed = o.optBoolean("autoKillSwitchArmed", true),
                preferredVenue = runCatching { ExchangeVenue.valueOf(o.optString("preferredVenue", "BINANCE")) }
                    .getOrDefault(ExchangeVenue.BINANCE)
            )
        }.getOrDefault(RiskSettings())
    }
}
