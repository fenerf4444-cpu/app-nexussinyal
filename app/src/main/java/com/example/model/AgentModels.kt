package com.example.model

enum class AgentOperatingMode(val labelTr: String, val badgeTr: String, val descriptionTr: String) {
    ADVISOR("DANIŞMAN (ADVISOR)", "DANIŞMAN", "Varsayılan · Yalnızca analiz, manuel işlem ve manuel pozisyon kaydı (Otomatik emir kapalı)"),
    PAPER("PAPER SİMÜLASYON", "PAPER", "Sanal takip · Gerçek piyasa verisi + tahmini komisyon/slipaj/funding"),
    SEMI_AUTO("YARI-OTO (DEVRE DIŞI)", "KİLİTLİ", "Canlı emir yetkisi ilk sürüm profilinde kapalıdır"),
    AUTO("OTO (DEVRE DIŞI)", "KİLİTLİ", "Canlı otonom emir yetkisi ilk sürüm profilinde kapalıdır")
}

enum class AgentLifecycleState(val labelTr: String, val descriptionTr: String) {
    IZLE("İZLE", "Aday izleniyor, kapanmış bar tetiği bekleniyor"),
    HAZIR("HAZIR", "Kurulum ve rejim uyumlu, tetik yakın"),
    GIRIS("GİRİŞ", "Kapanmış mumda onaylı tetik geldi"),
    AKTIF("AKTİF", "Pozisyon açık · Position Guardian devrede"),
    CIKIS("ÇIKIŞ", "Kısmi/tam çıkış veya stop sıkılaştırma önerisi"),
    SOGUMA("SOĞUMA", "Aynı yön tekrarını önlemek için minimum bekleme")
}

enum class GuardianAction(val labelTr: String) {
    TUT("TUT"),
    STOP_SIKI("STOP'U SIKILAŞTIR"),
    KISMI_KAR("KISMİ KAR AL"),
    CIK("ÇIK · ACİL"),
    TERS_DONUS("TERS DÖNÜŞ UYARISI")
}

enum class AlertUrgency(val labelTr: String) {
    BILGI("BİLGİ"),
    DIKKAT("DİKKAT"),
    ACIL("ACİL")
}

data class TradeTarget(
    val price: Double,
    val pct: Int
)

data class LastChangeInfo(
    val agoMin: Int,
    val why: String
)

data class TradeCall(
    val id: String,
    val asOfUtc: String,
    val symbol: String,
    val side: SignalDirection,
    val mode: TradeHorizon,
    val state: AgentLifecycleState,
    val entryZone: Pair<Double, Double>,
    val entryType: String, // LIMIT | MARKET | LADDER
    val stop: Double,
    val targets: List<TradeTarget>,
    val leverage: Int,
    val liqPrice: Double,
    val riskPct: Double,
    val sizeHint: String,
    val sizeUsd: Double,
    val maxLossUsd: Double,
    val score: Int,
    val smoothedScore: Int,
    val scoreJumpUncertain: Boolean,
    val calibratedP: Double?,
    val ciP: Pair<Double?, Double?>,
    val netEvR: Double,
    val netRr: Double,
    val validUntilUtc: String,
    val validUntilMs: Long,
    val invalidation: String,
    val expectedDuration: String,
    val reasons: List<String>,
    val risks: List<String>,
    val conflicts: List<String>,
    val playbookId: String,
    val patterns: List<Pair<String, Int>>,
    val regime: String,
    val htfBias: String,
    val dataQuality: Double,
    val degradedLayers: List<String>,
    val lastChange: LastChangeInfo,
    val strategyVersion: String,
    val configHash: String,
    val inputHash: String,
    val vetoed: Boolean,
    val vetoReasons: List<String>,
    val flipRate24h: Int,
    val aiOnline: Boolean = false,
    val aiApproved: Boolean = false,
    val validatorNote: String? = null,
    val venue: ExchangeVenue = ExchangeVenue.BINANCE,
    val signalStrength: Int = smoothedScore,
    val setupQuality: Int = 50,
    val entryQuality: Int = 50,
    val waitReason: WaitReasonCode? = null,
    val entryLocationState: EntryLocationState = EntryLocationState.FAR_FROM_LEVEL,
    val orderStyle: OrderExecutionStyle = OrderExecutionStyle.PASSIVE_LIMIT,
    val expectedFillRange: Pair<Double, Double>? = null,
    val maxSlippageBps: Double = 12.0,
    val feeAssumptionLabel: String = "ASSUMED_FEE (Taker ~5bps / Maker ~2bps)",
    val nextConditionTr: String = "",
    val crossVenueSummary: String = "",
    val closedBarCount: Int = 0,
    val insufficientHistory500: Boolean = false,
    val priceBasisTag: String = "LAST/MARK (BINANCE)"
)

data class ActivePosition(
    val id: String,
    val tradeCallId: String,
    val symbol: String,
    val timeframe: Timeframe,
    val side: SignalDirection, // AL = LONG, SAT = SHORT
    val mode: AgentOperatingMode,
    val horizon: TradeHorizon,
    val entryPrice: Double,
    val quantityUsd: Double,
    val leverage: Int,
    val stopLoss: Double,
    val initialStopLoss: Double,
    val tp1: Double,
    val tp2: Double,
    val tp3: Double,
    val liqPrice: Double,
    val openedAtMs: Long,
    val lastEvaluatedBarTime: Long = 0L,
    val barsHeld: Int = 0,
    val partialClosedPct: Int = 0,
    val maxFavorableR: Double = 0.0,
    val playbookId: String = "P1",
    val inputHash: String = "",
    val venue: ExchangeVenue = ExchangeVenue.BINANCE,
    val verificationStatus: String = "MANUAL_UNVERIFIED",
    val alertsPaused: Boolean = false,
    val entryPriceBasis: String = "USER_REPORTED"
)

data class PositionAdvice(
    val positionId: String,
    val symbol: String,
    val action: GuardianAction,
    val urgency: AlertUrgency,
    val newStop: Double?,
    val closePct: Int?,
    val reasonCodes: List<String>,
    val explanation: String,
    val planStillValid: Boolean,
    val pnlR: Double,
    val pnlPct: Double,
    val pnlUsd: Double,
    val liqDistancePct: Double,
    val exhaustionFamilies: Int,
    val nextCheck: String,
    val alertCode: String = "PRICE_MONITORING",
    val priceSourceTag: String = "LAST/MARK"
)

enum class JournalOutcome(val labelTr: String) {
    TP("HEDEF (TP)"),
    SL("STOP (SL)"),
    TIME("ZAMAN/KISMİ"),
    MANUAL("MANUEL KAPAMA"),
    EXPIRED("SÜRESİ DOLDU")
}

data class JournalEntry(
    val id: String,
    val tradeCallId: String,
    val symbol: String,
    val side: SignalDirection,
    val mode: AgentOperatingMode,
    val horizon: TradeHorizon,
    val playbookId: String,
    val strategyVersion: String,
    val configHash: String,
    val inputHash: String,
    val entryPrice: Double,
    val exitPrice: Double,
    val stopPrice: Double,
    val outcome: JournalOutcome,
    val realizedR: Double,
    val realizedUsd: Double,
    val scoreAtEntry: Int,
    val openedAtMs: Long,
    val closedAtMs: Long
)

data class RiskSettings(
    val capitalUsd: Double = 10_000.0,
    val riskPerTradePct: Double = 0.50,
    val dailyLossLimitPct: Double = 2.0,
    val operatingMode: AgentOperatingMode = AgentOperatingMode.ADVISOR,
    val autoKillSwitchArmed: Boolean = true,
    val preferredVenue: ExchangeVenue = ExchangeVenue.BINANCE
)

data class PlaybookPerformance(
    val playbookId: String,
    val trades: Int,
    val winRatePct: Double,
    val avgR: Double,
    val totalR: Double,
    val inObservation: Boolean
)

data class PerformanceSummary(
    val totalTrades: Int,
    val wins: Int,
    val losses: Int,
    val winRatePct: Double,
    val totalR: Double,
    val avgR: Double,
    val maxDrawdownPct: Double,
    val flipRate24h: Int,
    val brierScore: Double?,
    val calibrationReady: Boolean,
    val dailyLossUsedPct: Double,
    val consecutiveSlCount: Int,
    val playbookStats: List<PlaybookPerformance>
)

data class GeminiConnectionStatus(
    val keyConfigured: Boolean,
    val activeModel: String,
    val isOnline: Boolean,
    val lastLatencyMs: Long?,
    val statusMessage: String,
    val fallbackModel: String = "gemini-3.5-flash-lite",
    val fallbackUses: Int = 0,
    val totalRequests: Int = 0,
    val consecutiveFailures: Int = 0,
    val appCheckMode: String = "Firebase App Check"
)

data class MarketStatePacket(
    val symbol: String,
    val tf: String,
    val closedBarTime: Long,
    val lastPrice: Double,
    val regime: String,
    val htfBias: String,
    val mtfAlign: Double,
    val nEff: Double,
    val dataQuality: Double,
    val degradedLayers: List<String>,
    val familySummary: Map<String, String>,
    val derivSummary: String,
    val macroSummary: String,
    val formationsSummary: List<String>,
    val levelsSummary: String,
    val signalEventsSummary: List<String>,
    val similarSetupsNote: String,
    val inputHash: String,
    val venueContextSummary: String = "",
    val entryLocationSummary: String = "",
    val microstructureSummary: String = "",
    val executionCostSummary: String = "",
    val waitReasonCode: String? = null,
    val closedBarCount: Int = 0
)
