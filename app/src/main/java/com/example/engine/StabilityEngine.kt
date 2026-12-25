package com.example.engine

import com.example.model.ActivePosition
import com.example.model.AgentLifecycleState
import com.example.model.BotDecisionState
import com.example.model.EngineSnapshot
import com.example.model.LastChangeInfo
import com.example.model.SignalDirection
import com.example.model.TradeHorizon
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

data class StabilityResult(
    val lifecycleState: AgentLifecycleState,
    val stableDirection: SignalDirection,
    val smoothedScore: Int,
    val scoreJumpUncertain: Boolean,
    val lastChange: LastChangeInfo,
    val flipRate24h: Int,
    val effectiveEntryThreshold: Int,
    val validUntilMs: Long
)

/**
 * §4 Kararlılık Motoru ("Sinyal Sürekli Değişiyor" Çözümü)
 * Manages per-symbol hysteresis, EMA(3) score smoothing, closed-bar stability,
 * cooldown bars, TTL expiry, and 24h flipRate tracking.
 */
object StabilityEngine {

    private data class SymbolMemory(
        var state: AgentLifecycleState = AgentLifecycleState.IZLE,
        var direction: SignalDirection = SignalDirection.YOK,
        var lastClosedBarTime: Long = 0L,
        var lastChangeAtMs: Long = System.currentTimeMillis(),
        var lastChangeWhy: String = "İlk kapanmış bar değerlendirmesi",
        var smoothedScore: Double = 50.0,
        var prevRawScore: Int = 50,
        var cooldownRemainingBars: Int = 0,
        var oppositeConfirmStreak: Int = 0,
        var pendingOppositeDir: SignalDirection = SignalDirection.YOK,
        var validUntilMs: Long = 0L,
        val flipTimestampsMs: MutableList<Long> = mutableListOf()
    )

    private val memoryMap = ConcurrentHashMap<String, SymbolMemory>()

    fun clearForTests() {
        memoryMap.clear()
    }

    fun evaluate(
        snapshot: EngineSnapshot,
        riskApproved: Boolean,
        openPositions: List<ActivePosition>,
        nowMs: Long = System.currentTimeMillis()
    ): StabilityResult {
        val sig = snapshot.signal
        val key = "${sig.symbol}:${sig.tf.apiCode}"
        val mem = memoryMap.getOrPut(key) {
            SymbolMemory(
                smoothedScore = sig.confidence.toDouble(),
                prevRawScore = sig.confidence,
                lastChangeAtMs = nowMs
            )
        }

        val hasOpenPos = openPositions.any { it.symbol == sig.symbol }
        val isNewClosedBar = sig.closedBarTime > mem.lastClosedBarTime && sig.closedBarTime > 0L

        // Purge flips older than 24h
        val dayCutoff = nowMs - 86_400_000L
        mem.flipTimestampsMs.removeAll { it < dayCutoff }
        val flipRate = mem.flipTimestampsMs.size
        // Auto-tighten threshold if flipRate exceeds 2/24h (§4.8)
        val entryThreshold = if (flipRate > 2) 78 else 74

        var jumpUncertain = abs(sig.confidence - mem.prevRawScore) > 12

        if (isNewClosedBar) {
            mem.lastClosedBarTime = sig.closedBarTime
            // EMA(3) smoothing: alpha = 2/(3+1) = 0.5
            mem.smoothedScore = mem.smoothedScore * 0.5 + sig.confidence * 0.5
            jumpUncertain = abs(sig.confidence - mem.prevRawScore) > 12
            mem.prevRawScore = sig.confidence

            if (mem.cooldownRemainingBars > 0) {
                mem.cooldownRemainingBars -= 1
            }

            if (hasOpenPos) {
                mem.state = AgentLifecycleState.AKTIF
                mem.lastChangeWhy = "Açık pozisyon aktif izleniyor"
            } else if (mem.cooldownRemainingBars > 0) {
                mem.state = AgentLifecycleState.SOGUMA
            } else {
                val rawDir = if (riskApproved) sig.direction else SignalDirection.YOK
                val smoothedInt = mem.smoothedScore.roundToInt()

                if (mem.state == AgentLifecycleState.GIRIS && mem.direction != SignalDirection.YOK) {
                    // §4.3: After GIRIS, no immediate direction flip; only invalidation/expiry
                    val stillValidTime = mem.validUntilMs > nowMs
                    val sameDirStillHolding = rawDir == mem.direction && smoothedInt >= 62 && riskApproved
                    if (!stillValidTime || !sameDirStillHolding) {
                        val cooldownBars = if (sig.horizon == TradeHorizon.SCALP) 6 else 4
                        mem.state = AgentLifecycleState.SOGUMA
                        mem.cooldownRemainingBars = cooldownBars
                        mem.direction = SignalDirection.YOK
                        mem.lastChangeAtMs = nowMs
                        mem.lastChangeWhy = if (!stillValidTime) "TradeCall TTL süresi doldu → Soğuma" else "Tetik koşulu düştü → Soğuma"
                    }
                } else {
                    // Evaluate transition on closed bar with hysteresis (§4.2)
                    val flipRequiredScore = entryThreshold + 8 // E + 8 = 82
                    if (mem.direction != SignalDirection.YOK &&
                        rawDir != SignalDirection.YOK &&
                        rawDir != mem.direction
                    ) {
                        if (smoothedInt >= flipRequiredScore) {
                            if (mem.pendingOppositeDir == rawDir) {
                                mem.oppositeConfirmStreak += 1
                            } else {
                                mem.pendingOppositeDir = rawDir
                                mem.oppositeConfirmStreak = 1
                            }
                            if (mem.oppositeConfirmStreak >= 2) {
                                mem.direction = rawDir
                                mem.flipTimestampsMs.add(nowMs)
                                mem.oppositeConfirmStreak = 0
                                mem.pendingOppositeDir = SignalDirection.YOK
                                mem.state = if (sig.botState.isActionable && riskApproved) AgentLifecycleState.GIRIS else AgentLifecycleState.HAZIR
                                mem.lastChangeAtMs = nowMs
                                mem.lastChangeWhy = "2 ardışık kapanmış barda güçlü karşı dönüş (${rawDir.labelTr})"
                                mem.validUntilMs = nowMs + ttlMsFor(sig.horizon)
                            }
                        } else {
                            mem.oppositeConfirmStreak = 0
                        }
                    } else {
                        mem.oppositeConfirmStreak = 0
                        val nextState = when {
                            hasOpenPos -> AgentLifecycleState.AKTIF
                            riskApproved &&
                                rawDir != SignalDirection.YOK &&
                                (sig.botState == BotDecisionState.ONAYLI_AL || sig.botState == BotDecisionState.ONAYLI_SAT) &&
                                smoothedInt >= entryThreshold -> AgentLifecycleState.GIRIS
                            riskApproved &&
                                rawDir != SignalDirection.YOK &&
                                smoothedInt >= 64 -> AgentLifecycleState.HAZIR
                            else -> AgentLifecycleState.IZLE
                        }
                        if (nextState != mem.state || (rawDir != SignalDirection.YOK && rawDir != mem.direction)) {
                            if (mem.direction != SignalDirection.YOK && rawDir != SignalDirection.YOK && rawDir != mem.direction) {
                                mem.flipTimestampsMs.add(nowMs)
                            }
                            mem.state = nextState
                            mem.direction = if (nextState == AgentLifecycleState.IZLE) SignalDirection.YOK else rawDir
                            mem.lastChangeAtMs = nowMs
                            mem.lastChangeWhy = when (nextState) {
                                AgentLifecycleState.GIRIS -> "Kapanmış mumda ${rawDir.labelTr} tetik onayı (Skor $smoothedInt)"
                                AgentLifecycleState.HAZIR -> "${sig.playbook.id.titleTr} kurulumu hazır"
                                AgentLifecycleState.IZLE -> if (sig.vetoes.isNotEmpty()) sig.vetoes.first() else "Yeterli tetik bekleniyor"
                                else -> mem.lastChangeWhy
                            }
                            if (nextState == AgentLifecycleState.GIRIS || nextState == AgentLifecycleState.HAZIR) {
                                mem.validUntilMs = nowMs + ttlMsFor(sig.horizon)
                            }
                        }
                    }
                }
            }
        } else if (hasOpenPos && mem.state != AgentLifecycleState.AKTIF) {
            mem.state = AgentLifecycleState.AKTIF
        }

        if (mem.validUntilMs <= nowMs) {
            mem.validUntilMs = nowMs + ttlMsFor(sig.horizon)
        }

        val agoMin = ((nowMs - mem.lastChangeAtMs).coerceAtLeast(0L) / 60_000L).toInt()
        return StabilityResult(
            lifecycleState = mem.state,
            stableDirection = if (mem.state == AgentLifecycleState.IZLE || mem.state == AgentLifecycleState.SOGUMA) {
                SignalDirection.YOK
            } else {
                mem.direction.takeIf { it != SignalDirection.YOK } ?: sig.direction
            },
            smoothedScore = mem.smoothedScore.roundToInt().coerceIn(0, 100),
            scoreJumpUncertain = jumpUncertain,
            lastChange = LastChangeInfo(agoMin = agoMin, why = mem.lastChangeWhy),
            flipRate24h = mem.flipTimestampsMs.size,
            effectiveEntryThreshold = entryThreshold,
            validUntilMs = mem.validUntilMs
        )
    }

    private fun ttlMsFor(horizon: TradeHorizon): Long = when (horizon) {
        TradeHorizon.SCALP -> 90 * 60_000L
        TradeHorizon.INTRADAY -> 4 * 3_600_000L
        TradeHorizon.SWING -> 24 * 3_600_000L
    }
}
