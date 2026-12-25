package com.example.model

import androidx.compose.ui.graphics.Color
import com.example.ui.theme.SpatialColors

enum class MarketRegime(val labelTr: String, val description: String) {
    STRONG_TREND("GÜÇLÜ TREND", "H≥0.60, ER30≥0.35, ADX≥22 — P1 & P4 aktif"),
    TREND("TREND", "H≥0.55 — Yönlü trend devam rejimi"),
    RANGE_MR("YATAY / MR", "H≤0.45, ρ₁<0, CHOP≥55 — Ortalamaya dönüş"),
    COMPRESSION("SIKIŞMA", "BB⊂KC daralma koridoru — Boşalma bekleniyor"),
    CHAOS("KAOS / GÜRÜLTÜ", "Yüksek volatilite şoku — Yalnızca P3 küçük boyut")
}

data class RegimeState(
    val regime: MarketRegime,
    val regimeBars: Int,
    val hurstH: Double,
    val er10: Double,
    val er30: Double,
    val adx14: Double,
    val chop14: Double,
    val autocorrRho1: Double,
    val atrPercentile: Double,
    val squeezeActive: Boolean,
    val squeezeLevel: Int // 0=none, 1=weak, 2=mid, 3=tight
)

enum class IndicatorFamily(val code: String, val titleTr: String, val baseWeight: Double) {
    T("T", "Trend", 1.00),
    M("M", "Momentum", 0.90),
    F("F", "Akış (Flow)", 0.75),
    V("V", "Volatilite", 0.50),
    S("S", "Yapı (SMC)", 0.70),
    D("D", "Türev Durumu", 0.55),
    O("O", "Emir Defteri", 0.35),
    W("W", "Balina / OnChain", 0.30),
    X("X", "Makro", 0.40),
    K("K", "kNN Lorentzian", 0.45)
}

data class FamilyVote(
    val family: IndicatorFamily,
    val score: Double,    // [-1.0, +1.0]
    val quality: Double,  // [0.0, 1.0]
    val summary: String,
    val memberCount: Int
)

enum class DerivState(val labelTr: String) {
    LONG_BUILD("LONG BİRİKİMİ"),
    SHORT_BUILD("SHORT BİRİKİMİ"),
    SHORT_SQUEEZE("SHORT SIKIŞTIRMA"),
    LONG_LIQUIDATION("LONG TASFİYE"),
    ABSORPTION_BUY("ALIM ABSORPSİYONU"),
    ABSORPTION_SELL("SATIM ABSORPSİYONU"),
    EXHAUSTION_UP("YUKARI TÜKENME"),
    EXHAUSTION_DOWN("AŞAĞI TÜKENME"),
    NEUTRAL("NÖTR / GÜRÜLTÜ")
}

enum class PlaybookId(val titleTr: String) {
    P1("P1 · Trend Devam"),
    P2("P2 · Aralık Ortalamaya Dönüş"),
    P3("P3 · Tasfiye / Süpürme Dönüşü"),
    P4("P4 · Sıkışma Boşalması"),
    P5("P5 · Kalabalık Tersi")
}

enum class PlaybookStage(val labelTr: String) {
    IDLE("BEKLEME"),
    SETUP("KURULUM"),
    TRIGGER("TETİK"),
    CONFIRM("TEYİT"),
    EXEC("YÜRÜTME")
}

data class PlaybookState(
    val id: PlaybookId,
    val stage: PlaybookStage,
    val direction: SignalDirection,
    val barsInStage: Int,
    val expiresInBars: Int,
    val note: String
)

enum class SignalDirection(val labelTr: String) {
    AL("LONG"),
    SAT("SHORT"),
    YOK("BEKLE")
}

enum class SignalLabel(val labelTr: String) {
    GUCLU("YÜKSEK SKOR"),
    NORMAL("DENGELİ"),
    ERKEN("ERKEN SİNYAL"),
    ZAYIF("KARARSIZ")
}

// FAZ 2B Tek-Durum Karar Makinesi
enum class BotDecisionState(val labelTr: String, val isActionable: Boolean) {
    ONAYLI_AL("ONAYLI LONG", true),
    ONAYLI_SAT("ONAYLI SHORT", true),
    ERKEN_AL("ERKEN LONG", true),
    ERKEN_SAT("ERKEN SHORT", true),
    DIPTE_TOPARLANIYOR("DİPTE TOPARLANIYOR", false),
    HAZIRLIK_AL("HAZIRLIK ↑", false),
    HAZIRLIK_SAT("HAZIRLIK ↓", false),
    KOVALAMA_YOK("KOVALAMA YOK", false),
    TUZAK_RISKI("TUZAK RİSKİ", false),
    IPTAL("İPTAL", false),
    BEKLE("BEKLE", false)
}

enum class TradeHorizon(val labelTr: String, val shortBadge: String, val holdingNote: String) {
    SCALP("SCALP · KISA VADE", "SCALP", "Hızlı giriş-çıkış · 1–8 bar hedef · Sıkı stop"),
    INTRADAY("ORTA VADE · MOMENTUM", "ORTA VADE", "Seans içi momentum · 6–18 bar hedef"),
    SWING("SWING · POZİSYON", "SWING", "Çoklu gün trend / yapısal kırılım hedefi")
}

enum class EntryLocationState(val labelTr: String) {
    FAR_FROM_LEVEL("SEVİYEDEN UZAK"),
    APPROACHING("BÖLGEYE YAKLAŞIYOR"),
    IN_ZONE("GİRİŞ BÖLGESİNDE"),
    TRIGGERED("TETİK OLUŞTU"),
    CONFIRMED("TEYİT EDİLDİ"),
    MISSED("KAÇIRILDI (KOVALAMA YOK)"),
    INVALIDATED("GEÇERSİZLEŞTİ")
}

enum class WaitReasonCode(val code: String, val labelTr: String) {
    WAIT_FOR_LEVEL("WAIT_FOR_LEVEL", "Fiyat izlenen giriş bölgesine henüz gelmedi"),
    WAIT_FOR_CLOSE("WAIT_FOR_CLOSE", "Kapanmış mum teyidi bekleniyor"),
    WAIT_FOR_RETEST("WAIT_FOR_RETEST", "Kırılım sonrası retest tutunması bekleniyor"),
    WAIT_FOR_RECLAIM("WAIT_FOR_RECLAIM", "Likidite süpürme sonrası seviye geri alınmadı"),
    WAIT_FOR_FLOW("WAIT_FOR_FLOW", "Order-flow / hacim teyidi yetersiz"),
    WAIT_FOR_HTF("WAIT_FOR_HTF", "Üst zaman dilimi (HTF) yön/konum çelişkisi"),
    WAIT_FOR_COST("WAIT_FOR_COST", "Spread/komisyon/slipaj sonrası net R:R yetersiz"),
    WAIT_FOR_EVENT("WAIT_FOR_EVENT", "Yüksek etkili makro/borsa olayı penceresi"),
    WAIT_FOR_DATA("WAIT_FOR_DATA", "Kritik veri eksik, gecikmeli veya sequence sağlıksız"),
    WAIT_FOR_SAMPLE("WAIT_FOR_SAMPLE", "Kurulum örneklemi/kalibrasyon yetersiz"),
    NO_EDGE("NO_EDGE", "Ölçülebilir istatistiksel avantaj bulunamadı")
}

enum class OrderExecutionStyle(val code: String, val labelTr: String) {
    PASSIVE_LIMIT("PASSIVE_LIMIT", "Pasif Limit (Zone İçi)"),
    MARKETABLE_LIMIT("MARKETABLE_LIMIT", "Agresif Limit (Max Slipaj Korumalı)"),
    MARKET("MARKET", "Piyasa (Yüksek Likiditede)"),
    SCALE_IN_PLANNED("SCALE_IN_PLANNED", "Planlı Kademeli Limit")
}

data class EntryLocationAnalysis(
    val zoneKind: String,
    val zoneLow: Double,
    val zoneHigh: Double,
    val zoneCenter: Double,
    val locationState: EntryLocationState,
    val distanceAtr: Double,
    val zoneQuality: Int, // 0..100
    val breakoutCloseThrough: Boolean,
    val retestConfirmed: Boolean,
    val sweepReclaimConfirmed: Boolean,
    val noChaseBlocked: Boolean,
    val summary: String
)

data class MicrostructureState(
    val venue: ExchangeVenue,
    val spreadBps: Double?,
    val queueImbalanceL1: Double?,
    val queueImbalanceL5: Double?,
    val weightedImbalance: Double?,
    val microPrice: Double?,
    val ofiProxy: Double?,
    val depthBidUsd: Double?,
    val depthAskUsd: Double?,
    val feedHealthy: Boolean,
    val sequenceHealthy: Boolean,
    val quality: Double?,
    val summary: String,
    val limitationNote: String
)

data class ExecutionQualityReport(
    val venue: ExchangeVenue,
    val orderStyle: OrderExecutionStyle,
    val expectedFillLow: Double,
    val expectedFillHigh: Double,
    val allInEntryCostBps: Double,
    val allInExitCostBps: Double,
    val fundingCostBps: Double,
    val totalCostBps: Double,
    val maxSlippageBps: Double,
    val feeAssumptionLabel: String,
    val executionQualityScore: Int, // 0..100
    val feasible: Boolean,
    val reasonIfInfeasible: String?
)

data class TradePlan(
    val entry: Double,
    val sl: Double,
    val tp1: Double,
    val tp2: Double,
    val tp3: Double,
    val chandelierStop: Double,
    val trailMode: String,
    val rr: Double,
    val sizeRiskPct: Double,
    val kellyFractionPct: Double,
    val estimatedCostBps: Double
)

data class NexusSignalOutput(
    val symbol: String,
    val tf: Timeframe,
    val closedBarTime: Long,
    val regime: RegimeState,
    val playbook: PlaybookState,
    val direction: SignalDirection,
    val biasLabel: String, // "Yukarı eğilim" | "Aşağı eğilim" | "Kararsız"
    val botState: BotDecisionState,
    val horizon: TradeHorizon,
    val horizonReason: String,
    val label: SignalLabel,
    val confidence: Int,       // Heuristic score 0..100 (displayed as Skor XX/100)
    val erkenScore: Int,       // 0..100
    val tuzakScore: Int,       // 0..100
    val pCal: Double?,         // Calibrated probability ONLY if n >= 200, else null
    val metaProb: Double,
    val nEff: Double,
    val families: Map<IndicatorFamily, FamilyVote>,
    val derivState: DerivState,
    val cascadeProb: Int,
    val mtfAlign: Double,
    val vetoes: List<String>,
    val degradedLayers: List<String>,
    val plan: TradePlan?,
    val why: List<String>,
    val invalidation: String,
    val observationMode: Boolean,
    val signalStrength: Int = confidence,
    val setupQuality: Int = 50,
    val entryQuality: Int = 50,
    val waitReason: WaitReasonCode? = null,
    val entryLocation: EntryLocationAnalysis? = null,
    val microstructure: MicrostructureState? = null,
    val executionQuality: ExecutionQualityReport? = null,
    val closedBarCount: Int = 0,
    val insufficientHistory500: Boolean = false
)

enum class ChartPreset(val labelTr: String) {
    CLEAN("Temiz"),
    AI_SADE("Ajan"),
    SCALP("Scalp"),
    SWING("Swing"),
    STRUCTURE("Yapı / SMC"),
    TREND("Trend / Kumo"),
    FULL("Pro")
}

enum class OverlayGroup(val titleTr: String) {
    COMBO("COMBO"),
    STRUCTURE("YAPI"),
    TREND("TREND")
}

enum class OverlayLayer(
    val titleTr: String,
    val shortCode: String,
    val group: OverlayGroup,
    val defaultEnabled: Boolean,
    val accentColor: Color
) {
    // New High-Craft Combined Institutional Overlays
    APEX_CONFLUENCE("Apex Confluence (HMA×KAMA×VWAP)", "APEX", OverlayGroup.COMBO, true, SpatialColors.SpatialCyan),
    LIQUIDITY_VWAP_CLOUD("VWAP ±σ Cloud", "VWAP±", OverlayGroup.COMBO, false, SpatialColors.WarnAmber),
    DUAL_ALPHA_TREND("Dual AlphaTrend (MFI)", "ALPHA", OverlayGroup.COMBO, false, SpatialColors.BullEmerald),
    KALMAN_RIBBON("Kalman Velocity Ribbon", "KLMN", OverlayGroup.TREND, false, SpatialColors.VectorViolet),

    NQ_ICHIMOKU_FUSION("NQ-Ichimoku-Fusion", "ICH-F", OverlayGroup.COMBO, false, SpatialColors.BullBright),
    NQ_UT_FUSION_X("NQ-UT Fusion X", "UT-X", OverlayGroup.COMBO, false, SpatialColors.BullEmerald),
    NQ_KERNEL_FUSION_PRO("NQ-KernelFusion PRO", "KRNL", OverlayGroup.COMBO, true, SpatialColors.SpatialCyan),
    COMBO_SIGNALS("AI Bot Sinyal Etiketleri", "SİNYAL", OverlayGroup.COMBO, true, SpatialColors.BullBright),
    TRADE_PLAN_LINES("İşlem Planı (SL/TP)", "SL/TP", OverlayGroup.COMBO, true, SpatialColors.BearBright),

    NQ_STRUCTURE_ATLAS("NQ-Structure Atlas", "VPROF", OverlayGroup.STRUCTURE, false, SpatialColors.SpatialCyan),
    NQ_COMPRESSION_CORRIDOR("NQ-Compression Corridor", "DONCH", OverlayGroup.STRUCTURE, false, SpatialColors.SpatialCyan),
    FORMATIONS("Formasyon Çizimi", "FORM", OverlayGroup.STRUCTURE, true, SpatialColors.SpatialCyan),
    SR_MEMORY("Destek/Direnç & Hafıza", "S/R", OverlayGroup.STRUCTURE, true, SpatialColors.BullEmerald),
    OB_FVG("Order Block / FVG", "OB/FVG", OverlayGroup.STRUCTURE, false, SpatialColors.BullEmerald),
    AUTO_TRENDLINES("Oto Trend Çizgileri", "TRND", OverlayGroup.STRUCTURE, false, SpatialColors.BearRose),
    AUTO_FIB("AutoFib (Golden Pocket)", "FIB", OverlayGroup.STRUCTURE, false, SpatialColors.WarnAmber),

    UT_BOT("UT Bot", "UT", OverlayGroup.TREND, false, SpatialColors.SpatialCyan),
    SUPERTREND("Supertrend", "ST", OverlayGroup.TREND, true, SpatialColors.BullEmerald),
    NQ_VECTOR_TREND("NQ-VectorTrend", "VEC", OverlayGroup.TREND, false, SpatialColors.VectorViolet),
    ICHIMOKU_KUMO("Ichimoku Kumo", "KUMO", OverlayGroup.TREND, false, SpatialColors.BullEmerald),
    NADARAYA_WATSON("Nadaraya-Watson (NR)", "NW", OverlayGroup.TREND, false, SpatialColors.SpatialCyan),
    HULL_SUITE("Hull Suite (HMA 55)", "HULL", OverlayGroup.TREND, false, SpatialColors.BullBright),
    SSL_HYBRID("SSL Hybrid", "SSL", OverlayGroup.TREND, false, SpatialColors.BullEmerald),
    EMA_SET("EMA Seti (9/21/50/200)", "EMA", OverlayGroup.TREND, true, SpatialColors.WarnAmber),
    SWING_AVWAP("Oto Swing AVWAP", "AVWAP", OverlayGroup.TREND, false, SpatialColors.BearBright),
    VWAP_96("VWAP (96)", "VWAP", OverlayGroup.TREND, false, SpatialColors.WarnAmber),
    KELTNER_MCGINLEY("Keltner + McGinley", "KC", OverlayGroup.TREND, false, SpatialColors.VectorViolet),
    BOLLINGER("Bollinger (20, 2)", "BOLL", OverlayGroup.TREND, false, SpatialColors.IndigoBand)
}

enum class SubPanelGroup(val titleTr: String) {
    CLASSIC("Klasik (8)"),
    QUANT("Quant Pro (10)"),
    NQ_SUITE("NQ-Suite (9)")
}

enum class SubPanelType(
    val titleTr: String,
    val shortCode: String,
    val group: SubPanelGroup,
    val family: IndicatorFamily,
    val accentColor: Color
) {
    // New High-Craft Combined Oscillators
    NEXUS_TRIPLE_CONFLUENCE("Triple Confluence", "TRIPLE", SubPanelGroup.NQ_SUITE, IndicatorFamily.M, SpatialColors.SpatialCyan),
    VFLOW_OSCILLATOR("V-Flow Impulse", "VFLOW", SubPanelGroup.NQ_SUITE, IndicatorFamily.F, SpatialColors.BullEmerald),
    SMART_SQUEEZE_RSI("Squeeze × RSI", "SQZ×RSI", SubPanelGroup.QUANT, IndicatorFamily.V, SpatialColors.WarnAmber),

    RSI("RSI Pro", "RSI", SubPanelGroup.CLASSIC, IndicatorFamily.M, SpatialColors.SpatialCyan),
    STOCHRSI("StochRSI", "STOCH", SubPanelGroup.CLASSIC, IndicatorFamily.M, SpatialColors.VectorViolet),
    MACD("MACD 4-Renk", "MACD", SubPanelGroup.CLASSIC, IndicatorFamily.M, SpatialColors.WarnAmber),
    OBV_CVD("OBV / CVD", "CVD", SubPanelGroup.CLASSIC, IndicatorFamily.F, SpatialColors.BullEmerald),
    WAVETREND("WaveTrend", "WT", SubPanelGroup.CLASSIC, IndicatorFamily.M, SpatialColors.BullBright),
    SQUEEZE("Squeeze Pro", "SQZ", SubPanelGroup.CLASSIC, IndicatorFamily.V, SpatialColors.WarnAmber),
    VOLUME("Hacim / RVOL", "VOL", SubPanelGroup.CLASSIC, IndicatorFamily.F, SpatialColors.SpatialCyan),
    MARKET_REGIME("ADX & CHOP", "ADX", SubPanelGroup.CLASSIC, IndicatorFamily.T, SpatialColors.VectorViolet),

    COMPOSITE_REVERSAL("Composite Reversal", "COMP", SubPanelGroup.QUANT, IndicatorFamily.M, SpatialColors.SpatialCyan),
    QQE_MOD("QQE Mod", "QQE", SubPanelGroup.QUANT, IndicatorFamily.M, SpatialColors.BullBright),
    STC("Schaff Trend Cycle", "STC", SubPanelGroup.QUANT, IndicatorFamily.M, SpatialColors.VectorViolet),
    TDI_PRO("TDI Pro", "TDI", SubPanelGroup.QUANT, IndicatorFamily.M, SpatialColors.BullEmerald),
    EARLY_PULSE("EarlyPulse", "PULSE", SubPanelGroup.QUANT, IndicatorFamily.M, SpatialColors.WarnAmber),
    BUB3("BUB3 Güç", "BUB3", SubPanelGroup.QUANT, IndicatorFamily.M, SpatialColors.BearBright),
    NEXUS_POWER("Nexus Power", "PWR", SubPanelGroup.QUANT, IndicatorFamily.M, SpatialColors.SpatialCyan),
    SMART_FLOW("Smart Flow", "FLOW", SubPanelGroup.QUANT, IndicatorFamily.F, SpatialColors.BullEmerald),
    QUANTUM_TREND("Quantum Trend", "QT", SubPanelGroup.QUANT, IndicatorFamily.V, SpatialColors.IndigoBand),

    NQ_REVERSAL_MATRIX("NQ Reversal Matrix", "REV", SubPanelGroup.NQ_SUITE, IndicatorFamily.M, SpatialColors.BearBright),
    NQ_FLOW_PULSE("NQ Flow Pulse", "FLW+", SubPanelGroup.NQ_SUITE, IndicatorFamily.F, SpatialColors.BullEmerald),
    NQ_MOMENTUM_VECTOR("NQ Momentum Vector", "MVEC", SubPanelGroup.NQ_SUITE, IndicatorFamily.M, SpatialColors.SpatialCyan),
    NQ_DIVERGENCE_GRAPH("NQ Divergence Graph", "DIV", SubPanelGroup.NQ_SUITE, IndicatorFamily.M, SpatialColors.VectorViolet),
    NQ_PRESSURE_RADAR("NQ Pressure Radar", "PRSR", SubPanelGroup.NQ_SUITE, IndicatorFamily.D, SpatialColors.WarnAmber),
    NQ_IMPULSE_COMPRESSION("NQ Impulse Compression", "IMP", SubPanelGroup.NQ_SUITE, IndicatorFamily.V, SpatialColors.WarnAmber),
    NQ_PROBABILITY_COMPASS("NQ Probability Compass", "PROB", SubPanelGroup.NQ_SUITE, IndicatorFamily.K, SpatialColors.BullBright)
}

enum class VerdictTone(val color: Color) {
    BULL(SpatialColors.BullEmerald),
    BEAR(SpatialColors.BearRose),
    WARN(SpatialColors.WarnAmber),
    NEUTRAL(SpatialColors.TextSecondary)
}

data class SubPanelMarker(
    val barIndex: Int,
    val time: Long,
    val value: Double,
    val action: String,
    val strengthRaw: Int,
    val pCal: Double?,
    val isBull: Boolean
)

data class SubPanelSeriesData(
    val type: SubPanelType,
    val primary: DoubleArray,
    val aux1: DoubleArray? = null,
    val aux2: DoubleArray? = null,
    val aux3: DoubleArray? = null,
    val histogram: DoubleArray? = null,
    val dots: IntArray? = null, // optional zero-line dots (0=none, 1=weak/yellow, 2=mid/orange, 3=tight/red)
    val refLines: List<Double> = emptyList(),
    val markers: List<SubPanelMarker> = emptyList(),
    val verdict: SubPanelLiveVerdict
)

data class SubPanelLiveVerdict(
    val verdict: String,
    val tone: VerdictTone,
    val strengthRaw: Int,
    val pCal: Double?,
    val observationCount: Int,
    val detail: String,
    val lastSignalText: String?,
    val barsAgo: Int?
)

enum class MarkerPolarity { BULL, BEAR, NEUTRAL }

data class ChartMarker(
    val barIdx: Int,
    val time: Long,
    val price: Double,
    val priority: Int,
    val polarity: MarkerPolarity,
    val isBelowBar: Boolean,
    val color: Color,
    val isCircle: Boolean,
    val text: String
)

enum class EvidenceStatus { TEYIT, CELISKI, NOTR }

data class EvidenceItem(
    val index: Int,
    val name: String,
    val family: IndicatorFamily,
    val status: EvidenceStatus,
    val detail: String
)

data class TrendLineGeo(
    val isResistance: Boolean,
    val startIdx: Int,
    val endIdx: Int,
    val startPrice: Double,
    val endPrice: Double,
    val touches: Int,
    val quality: Double,
    val touchIndices: List<Int> = emptyList(),
    val breakState: String = "ACTIVE", // ACTIVE | BREAK_UP | BREAK_DN | RETEST
    val horizonLabel: String = "ANA"   // ANA (macro multi-bar) | ARA (intermediate)
)

data class SrZoneGeo(
    val isResistance: Boolean,
    val top: Double,
    val bottom: Double,
    val mid: Double,
    val touches: Int,
    val label: String
)

enum class FibLevelRole(val shortTag: String) {
    SUPPORT("D"),
    RESISTANCE("R"),
    PIVOT("PVT"),
    GOLDEN_POCKET("ALTIN"),
    EXTENSION("EXT")
}

data class FibLevelDetail(
    val label: String,
    val ratio: Double,
    val price: Double,
    val role: FibLevelRole,
    val touchCount: Int,
    val rejectionCount: Int,
    val hasConfluence: Boolean,
    val confluenceNote: String?,
    val strengthScore: Int
)

data class AutoFibGeo(
    val swingHighIdx: Int,
    val swingLowIdx: Int,
    val highPrice: Double,
    val lowPrice: Double,
    val isUptrend: Boolean,
    val levels: List<Pair<String, Double>>,
    val detailedLevels: List<FibLevelDetail> = emptyList(),
    val activeZoneLabel: String? = null,
    val impulseRangePct: Double = 0.0,
    val swingQuality: Int = 0
)

data class VolumeProfileGeo(
    val poc: Double,
    val vah: Double,
    val valPrice: Double,
    val bins: List<Pair<Double, Double>>
)

data class SmcZoneGeo(
    val label: String,
    val isBull: Boolean,
    val top: Double,
    val bottom: Double,
    val startIdx: Int
)

data class FormationPattern(
    val id: String,
    val nameTr: String,
    val category: String,
    val bias: MarkerPolarity,
    val points: List<Pair<Int, Double>>,
    val necklinePrice: Double?,
    val targetPrice: Double?,
    val invalidationPrice: Double?,
    val qualityQ: Int,
    val isBreakoutConfirmed: Boolean
)

data class ChartOverlayBundle(
    val supertrendLine: DoubleArray,
    val supertrendDir: IntArray,
    val utStop: DoubleArray,
    val utDir: IntArray,
    val utxSlow: DoubleArray,
    val utxFast: DoubleArray,
    val chandelier: DoubleArray,
    val kernelBase: DoubleArray,
    val kernelQ90Up: DoubleArray,
    val kernelQ90Dn: DoubleArray,
    val kernelQ97Up: DoubleArray,
    val kernelQ97Dn: DoubleArray,
    val nwMid: DoubleArray,
    val nwUpper: DoubleArray,
    val nwLower: DoubleArray,
    val ema9: DoubleArray,
    val ema21: DoubleArray,
    val ema50: DoubleArray,
    val ema200: DoubleArray,
    val hull55: DoubleArray,
    val sslUp: DoubleArray,
    val sslDown: DoubleArray,
    val ichiTenkan: DoubleArray,
    val ichiKijun: DoubleArray,
    val ichiSpanA: DoubleArray,
    val ichiSpanB: DoubleArray,
    val bbUpper: DoubleArray,
    val bbLower: DoubleArray,
    val kcUpper: DoubleArray,
    val kcLower: DoubleArray,
    val donchianUpper: DoubleArray,
    val donchianLower: DoubleArray,
    val vwap96: DoubleArray,
    val avwapHigh: DoubleArray,
    val avwapLow: DoubleArray,
    val mcg14: DoubleArray,
    val vectorUpper: DoubleArray,
    val vectorLower: DoubleArray,
    // New Combined Overlays
    val apexMid: DoubleArray,
    val apexUpper: DoubleArray,
    val apexLower: DoubleArray,
    val apexDir: IntArray, // +1 bull aligned, -1 bear aligned, 0 mixed
    val vwapCloudUp15: DoubleArray,
    val vwapCloudDn15: DoubleArray,
    val vwapCloudUp25: DoubleArray,
    val vwapCloudDn25: DoubleArray,
    val alphaTrend: DoubleArray,
    val alphaTrendSig: DoubleArray,
    val alphaTrendDir: IntArray,
    val kalmanLine: DoubleArray,
    val kalmanUpper: DoubleArray,
    val kalmanLower: DoubleArray
)

data class GeometryBundle(
    val trendLines: List<TrendLineGeo>,
    val srZones: List<SrZoneGeo>,
    val autoFib: AutoFibGeo?,
    val volumeProfile: VolumeProfileGeo?,
    val smcZones: List<SmcZoneGeo>,
    val formations: List<FormationPattern>,
    val latestBosChoch: String?
)

data class ValidationMetrics(
    val sampleTrades: Int,
    val insufficientSample: Boolean,
    val expectancyR: Double,
    val profitFactor: Double,
    val winRatePct: Double,
    val wilsonLowerBoundPct: Double,
    val deflatedSharpe: Double,
    val pbo: Double,
    val maxDrawdownPct: Double,
    val brierScore: Double,
    val calibrationDrift: Double,
    val observationMode: Boolean,
    val walkForwardWindows: Int
)

data class ScannerHit(
    val symbol: String,
    val lastPrice: Double,
    val priceChangePct24h: Double,
    val quoteVolume24h: Double,
    val direction: SignalDirection,
    val botState: BotDecisionState,
    val horizon: TradeHorizon,
    val score: Int,
    val erkenScore: Int,
    val tuzakScore: Int,
    val topFormation: String?,
    val regimeLabel: String,
    val entry: Double?,
    val sl: Double?,
    val tp1: Double?,
    val netEvR: Double = 0.0,
    val sparkline: List<Double> = emptyList()
)

data class ParameterRegistry(
    val version: String = "4.0.0-quant-exec",
    val supertrendPeriod: Int = 10,
    val supertrendAdaptiveMult: Boolean = true,
    val supertrendFixedMult: Double = 3.0,
    val utBotKey: Double = 1.45,
    val utBotAtrPeriod: Int = 10,
    val utBotMaxChop: Double = 60.5,
    val kernelBandMode: String = "Q90/Q97",
    val kernelBandwidth: Double = 8.0,
    val squeezeKcMultMid: Double = 1.5,
    val utxSlowKey: Double = 2.5,
    val utxFastKey: Double = 1.15,
    val chandelierPeriod: Int = 22,
    val chandelierMult: Double = 3.0,
    val hurstTrendMin: Double = 0.55,
    val hurstMrMax: Double = 0.45,
    val rsiDivFastRadius: Int = 2,
    val rsiDivSlowRadius: Int = 5,
    val baseConfidenceThreshold: Int = 68
)

data class EngineSnapshot(
    val cacheKey: String,
    val signal: NexusSignalOutput,
    val overlays: ChartOverlayBundle,
    val geometry: GeometryBundle,
    val markers: List<ChartMarker>,
    val evidenceMatrix: List<EvidenceItem>,
    val subPanels: Map<SubPanelType, SubPanelSeriesData>,
    val validation: ValidationMetrics
)
