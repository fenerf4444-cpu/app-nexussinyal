# NEXUS QE v2.1 — KANTİTATİF KRİPTO ANALİZ, GRAFİK VE SİNYAL MOTORU MEGA PROMPT (GELİŞTİRİLMİŞ + UYGULAMA ŞARTNAMESİ BİRLEŞİMİ)

> **v2.1 notu:** Bu sürüm, v2 motoruna ek olarak yüklenen *"Grafik Veri Pipeline'ı, İndikatörler, Mum Formasyonları, Canvas Primitive ve Al/Sat/Tepe/Dip Sinyal Motoru Teknik Spesifikasyonu"* belgesindeki yeteneklerin **karşılaştırılıp birleştirilmesiyle** oluşturulmuştur. Karşılaştırma §16'da, birleştirilen ek bölümler §17–§25'tedir. Çelişen parametrelerde §24 (Parametre Kayıt Defteri) geçerlidir.
>
> **Sürüm notu (v2):** Bu belge mevcut NEXUS QE promptunun (v1) üzerine; TradingView açık kaynak indikatörleri (Lorentzian Classification, LazyBear/TTM Squeeze Pro, LuxAlgo Nadaraya-Watson, Hurst/Kaufman rejim filtreleri), türev piyasa (OI × Fiyat × CVD × Funding) literatürü ve finansal ML doğrulama yöntemleri (purged CV, triple-barrier, meta-labeling, Deflated Sharpe, PBO) incelenerek hazırlanmıştır.
> **Dürüst çerçeve:** Hiçbir sinyal motoru "garantili doğruluk" veremez. Bu sürümün hedefi kazanma oranını şişirmek değil; **yanlış pozitifleri azaltmak, bağlam-uyumsuz sinyalleri elemek, aşırı uyumu (overfit) ölçmek ve beklenti (expectancy) odaklı çalışmaktır.** Aşağıdaki tüm sayısal değerler **başlangıç değeridir**; §11'deki doğrulama hattından geçmeden "kilitlenmez".

---

## 0. ARAŞTIRMA BULGULARI VE v1 DENETİMİ (ÖNCE OKU)

### 0.1 v1'de tespit edilen teknik hatalar / riskler (düzeltilecek)

| # | v1'deki durum | Sorun | v2 Düzeltmesi |
|---|---|---|---|
| 1 | `/fapi/v1/openInterestHist`, `globalLongShortAccountRatio`, `topLongShortPositionRatio`, `takerlongshortRatio` yolları `/fapi/v1/` altında yazılmış | Bu istatistik uçları `/futures/data/…` altındadır ve **yalnızca son ~30 günü** döndürür (periyot `5m…1d`, `limit` ≤ 500). Yanlış yol → 404 / boş veri → sessiz nötr skor | Yolları `/futures/data/…` yap; 30 gün sınırını bilerek `fundingZScore` ve `OI delta` pencerelerini buna göre kısıtla; boş yanıtta katmanı **"VERİ YOK"** işaretle, nötr 0 sayma (§10) |
| 2 | `@forceOrder` akışı "gerçek zamanlı tüm likidasyonlar" varsayılmış | Binance bu akışta aynı sembol için saniyede **en fazla 1 anlık görüntü** (snapshot) iletir; yoğun cascade'de olayların bir kısmı görünmez | Likidasyon hacmini **alt sınır (lower bound)** olarak ele al; cascade tespitini tek başına bu akışa bağlama, OI düşüşü + fiyat hızıyla çapraz doğrula (§6) |
| 3 | Nadaraya-Watson Envelope "non-repainting" iddiası | LuxAlgo'nun orijinal zarfı iki taraflı (non-causal) çekirdek kullanır; **son barlarda yeniden boyanır**. Gerçek non-repaint için yalnızca geçmiş barlarla hesaplanan *tek taraflı (causal)* çekirdek gerekir | §3.2: Causal Gaussian kernel + son bar için sabit kapalı-bar değeri; sinyal yalnızca `isClosed` bar |
| 4 | Aynı bilgiyi ölçen çok sayıda indikatör toplanıp ağırlıklandırılıyor (Supertrend + UT Bot + EMA + Hull + SSL + McGinley; RSI + WT + StochRSI + QQE + STC + TDI…) | **Çoklu doğrusallık / çifte sayım**: 6 trend indikatörü "6 bağımsız onay" değil, 1 onayın 6 kopyasıdır → güven puanı şişer | §4: İndikatörler **ailelere (cluster)** bölünür; her aile en fazla 1 oy; "etkin bağımsız oy sayısı" (N_eff) hesaplanır |
| 5 | Kalibrasyon amaç fonksiyonunda `OOS WinRate*0.44 + Pooled WinRate*0.36 + ... (>=%70 Ödülleri)` | **Kazanma oranı ödüllendirmek, TP'yi yakın / SL'yi geniş seçmeye iter** (TP1 0.6R, SL 2×ATR ⇒ yüksek isabet, düşük getiri). ">=%70 ödülü" doğrudan overfit teşviki | §11: Amaç fonksiyonu **beklenti (E[R]), PF, Deflated Sharpe, MaxDD, istikrar** üzerine kurulur; WinRate yalnızca bilgi amaçlı |
| 6 | 240 kombinasyonluk grid + 20 token + tek %65/%35 bölme | Çoklu test yanılgısı; tek OOS parçası; zaman sızıntısı (etiketler üst üste biner) | Purged walk-forward + embargo, triple-barrier etiketleri, PBO ve Deflated Sharpe (§11) |
| 7 | Katman ağırlık toplamı 143, sütunlar 25/26 + 32 + 28 + 16; "CHOP ≤ 55.8 (ve ≤ 61.8)" iki eşik | Ölçek tutarsızlığı, belirsiz eşik | Tüm skorlar `[-1,+1]` normalize + log-odds birleştirme (§8); tek eşik, tek tanım |
| 8 | `gemini-4-hydrogen` model adı | Doğrulanamayan/kırılgan model kimliği; bir kaynak değişirse tüm AI sentezi çöker | Model adını **yapılandırma değişkenine** al; AI çıktısı yalnızca açıklama için, **sinyal kararında kullanılmaz** (§12) |
| 9 | `deepbluealpha.io`, `bitcoin-data.com` gibi ücretsiz/limitli kaynaklar tek noktada | Hız limiti / kesinti → G ve I katmanı sessizce 0 | Her harici kaynağa `stale_after`, `quality` ve yedek tanımı; kaynak yoksa katman **ağırlığı yeniden dağıtılmaz**, güven tavanı düşürülür (§10) |

### 0.2 Piyasa bağlamı (yalnızca doğrulama örneği)
Kasım 2026 sonu haberlerinde BTC'nin yaklaşık **60 bin $ bölgesinde**, duyarlılığın **aşırı korku (extreme fear)** tarafında, ETH'nin ise sert düştüğü raporlandı. Bu tür ortamlarda (düşük likidite + yüksek volatilite + korku) v1'in **Kapı 3 (volatilite şoku)**, **Kapı 5 (CHOP)** ve karşı-trend "ERKEN" izinleri sık devreye girer. v2'nin **rejim yönlendirmesi (§2)** ve **likidasyon/absorpsiyon durumları (§6)** bu rejimler için özel tasarlanmıştır. *(Canlı grafikleri doğrudan göremediğim için değer doğrulaması kaynak/dokümantasyon + test vektörleri üzerinden yapılmıştır; §13'teki "Grafik Üzerinde Doğrulama Protokolü" bunu sizin uygulamanızda birebir yapmanız içindir.)*

### 0.3 İncelenen kaynak aileleri ve alınan fikirler
- **Lorentzian Classification (kNN, jdehorty tarzı):** Öklid yerine Lorentzian mesafe (`ln(1+|x−y|)`) aykırı değerlere dayanıklı; **kronolojik aralıklı komşu seçimi** (son komşular birbirine yapışmasın), 5 öznitelik (RSI, WT, CCI, ADX + ek), ileriye 4 bar etiket, k=8, filtreler (volatilite, rejim, ADX, EMA/SMA).
- **Squeeze (LazyBear / TTM Squeeze Pro):** BB ⊂ KC sıkışması; **Pro sürümde 3 KC genişliği (1.0 / 1.5 / 2.0 ATR)** ile sıkışma şiddeti kademelenir; momentum = lineer regresyon sapması; sinyal **boşalma (release)** anında.
- **Nadaraya-Watson (LuxAlgo):** Gauss çekirdek regresyonu + MAE bandı; repaint uyarısı; causal varyant gerekli.
- **Rejim filtreleri (Hurst R/S, Kaufman ER, otokorelasyon, RelVol):** `H>0.55` trend, `H<0.45` ortalamaya dönüş, arası rastgele; **onay-bar filtresi (3 bar)** ile rejim titremesi (flicker) bastırılır; trend sinyalleri rejime göre ölçeklenir (trend rejimde ×1.5, karşı-trend ×0.5 benzeri).
- **Türev piyasa:** Fiyat × OI × CVD × Funding dörtlüsü pozisyon birikimi / tasfiyesi / short squeeze / absorpsiyon durumlarını ayırır; OI düşerken fiyat sert hareket ediyorsa bu **yeni pozisyon değil, tasfiye**dir.
- **Finansal ML:** Triple-barrier etiketleme, meta-labeling (birincil sinyal + ikincil "al/alma" modeli), purged/embargo CV, Deflated Sharpe, PBO.

---

## 1. VERİ KAYNAKLARI VE BESLEME MİMARİSİ (GÜNCELLENMİŞ)

v1'deki tüm kaynaklar korunur; aşağıdaki **değişiklikler zorunludur**:

1. **Uç yolları düzeltmesi:**
   - `/futures/data/openInterestHist`, `/futures/data/globalLongShortAccountRatio`, `/futures/data/topLongShortPositionRatio`, `/futures/data/takerlongshortRatio` → `period ∈ {5m,15m,30m,1h,2h,4h,6h,12h,1d}`, **son 30 gün** sınırı.
   - `/fapi/v1/fundingRate`, `/fapi/v1/premiumIndex`, `/fapi/v1/openInterest`, `/fapi/v1/depth`, `/fapi/v1/klines`, `/fapi/v1/ticker/24hr` aynen.
2. **Veri kalitesi (`DataQuality`) zorunlu alanları:** her kaynak için `{value, ts, ageSec, staleAfterSec, source, fallbackUsed, quality: 0..1}`.
   - `ageSec > staleAfterSec` → `quality = 0` (katman devre dışı), `0` skoru **verilmez**.
3. **Zaman hizalama:** Tüm mum, OI, funding ve CVD verileri **kapanış zaman damgasına** hizalanır; MTF verisi için **yalnızca kapanmış HTF barı** kullanılır (`lookahead = off` eşdeğeri). Açık HTF barı sinyal üretmez.
4. **WebSocket sağlık kontrolü:** `depth20@500ms` için `lastUpdateId` kopukluğu veya >3 sn sessizlik → emir defteri katmanı `quality=0`. `forceOrder` **alt sınır** olarak etiketlenir.
5. **Hız limiti:** Proxy'de endpoint başına **ağırlık bütçesi** (dakikalık IP ağırlığı) tutulur; Top-200 tarayıcı çalışırken kalibrasyon indirmeleri kuyruğa alınır; `429/418` → üstel geri çekilme + `Retry-After`.
6. **AI sentezi:** Model kimliği yapılandırmadan okunur (`AI_MODEL_PRIMARY`, `AI_MODEL_FALLBACK`). AI yalnızca **gerekçe metni** üretir; **sayısal karar vermez** (§12).

---

## 2. REJİM MOTORU (YENİ — TÜM SİNYALLERİN ÖNCÜ KAPISI)

Amaç: Trend stratejisini range'de, ortalamaya-dönüş stratejisini trendde çalıştırmamak. Rejim, sinyal üretiminden **önce** belirlenir ve hangi **oyun kitabının (playbook, §7)** açılacağını seçer.

### 2.1 Rejim girdileri (hepsi kapalı barlarda, `[0,1]` normalize)
| Girdi | Hesap | Yorum |
|---|---|---|
| **Kaufman ER(10) ve ER(30)** | `|P_t − P_{t−n}| / Σ|ΔP|` | Yön verimi; yüksek = trend |
| **Hurst H (R/S, log getiri, 100–200 bar)** | R/S → `H` | `H>0.55` kalıcı (trend), `H<0.45` anti-kalıcı (MR), arası rastgele |
| **ADX(14)** | v1 gibi | Trend gücü |
| **CHOP(14)** | v1 gibi | Yatay/dalgalı |
| **Otokorelasyon (lag 1, 50 bar getiri)** | `ρ₁` | `>0` takip, `<0` geri dönüş |
| **Volatilite yüzdeliği** | `ATR% / medyan(ATR%, 200)` ve Parkinson | Sıkışma / genişleme |

### 2.2 Rejim sınıfları (5 durum) ve histerezis
- `STRONG_TREND`: `H≥0.60` **ve** `ER30≥0.35` **ve** `ADX≥22`
- `TREND`: `H≥0.55` **ve** (`ER10≥0.28` **veya** `ADX≥19`)
- `RANGE_MR` (ortalamaya dönüş): `H≤0.45` **ve** `ρ₁<0` **ve** `CHOP≥55`
- `COMPRESSION` (sıkışma): `BB genişlik yüzdeliği ≤ 20` **ve** squeeze aktif (§3.3)
- `CHAOS/NOISE`: geri kalan, ya da `ATR% > μ+3σ`
- **Histerezis:** Yeni rejim, **≥3 ardışık kapalı bar** korunmadan commit edilmez (flicker bastırma). Rejim değişiminde açık sinyal bekleme süresi sıfırlanır.

### 2.3 Rejim → strateji yönlendirmesi
| Rejim | İzinli playbook'lar (§7) | Yasak |
|---|---|---|
| STRONG_TREND / TREND | P1 Trend Devam, P4 Sıkışma Boşalması | Karşı-trend dip/tepe avı (yalnızca P3 + güçlü kanıt) |
| RANGE_MR | P2 Aralık Ortalamaya Dönüş, P3 Tasfiye/Süpürme Dönüşü | Trend kırılımı takibi (hacim onayı olmadan) |
| COMPRESSION | P4 (boşalma gelene dek **bekle**) | Sıkışma içinde yön tahmini |
| CHAOS | Yalnızca P3 (küçültülmüş boyut) veya **İŞLEM YOK** | Diğerleri |

---

## 3. İNDİKATÖR MOTORU — KORUNAN VE GÜÇLENDİRİLEN BİLEŞENLER

v1'deki tüm ana grafik/alt panel hesapları (Supertrend 10/3, UT Bot 1.8/10, EMA 9/21/50/200, Hull 55, SSL 60, AVWAP, BB 20/2, ADX 14, CHOP 14, ER 10, Parkinson dinamik ATR, Hacim Profili, SMC OB/FVG, COMPOSITE_REVERSAL, QQE Mod, STC, TDI Pro, EarlyPulse, BUB3, Smart Flow, Quantum Trend, DivergenceEngine) **aynen kalır**. Aşağıdakiler eklenir/değiştirilir:

### 3.1 Lorentzian Score → kronolojik aralıklı kNN (v2)
- Mesafe: `d(x,y) = Σᵢ wᵢ · ln(1 + |xᵢ − yᵢ|)` (öznitelikler `[0,1]` veya z-skor normalize).
- Öznitelikler (başlangıç): `RSI(14)`, `WT1`, `CCI(20)`, `ADX(14)`, **+ ER(10)**, **+ ATR% yüzdeliği** (rejim farkındalığı için).
- **Kronolojik aralık kuralı:** komşu aday her 4. barda bir alınır (bitişik barlar aynı örüntüyü kopyalamasın); `k = 8`.
- **Etiket:** ileriye 4 bar sabit-getiri yerine **triple-barrier** (§11.2): `+1.0×dynamicATR / −1.0×dynamicATR / 12 bar zaman bariyeri`.
- **Güvenilirlik göstergesi:** komşu oyları arasındaki `|up−down| / k`; `< 0.25` ise Lorentzian skoru **oy kullanmaz** (belirsiz).
- **Filtre:** rejim = CHAOS ise kNN oy ağırlığı ×0.5.

### 3.2 Nadaraya-Watson → Causal (repaint'siz) varyant
- **Tek taraflı Gauss çekirdek:** `ŷ_t = Σ_{i=0..N−1} K(i;h)·P_{t−i} / Σ K(i;h)`, `K(i;h)=exp(−i²/(2h²))`, `N=64`, `h=8` (başlangıç).
- Band: `ŷ ± 2.3 × MAE_{causal}`; MAE yalnızca **kapanmış barlar** üzerinden.
- **Sinyal yalnızca** kapanışta zarf dışı → içe dönüş (`close` zarf dışından içeri) veya zarf içi eğim dönüşü ile üretilir.
- **Rejim kuralı:** NW dönüş sinyalleri **yalnızca RANGE_MR / CHAOS(küçük boyut)** rejimlerinde oy kullanır; TREND'de yalnızca "geri çekilme bölgesi" olarak kullanılır.

### 3.3 Squeeze Pro (3 seviyeli) — `TTM_SQUEEZE_PRO`
- BB(20, 2.0) ile KC(20, ATR×{1.0, 1.5, 2.0}) karşılaştırması:
  - `BB ⊂ KC(2.0)` → **zayıf sıkışma** (sarı)
  - `BB ⊂ KC(1.5)` → **orta sıkışma** (turuncu)
  - `BB ⊂ KC(1.0)` → **sıkı sıkışma** (kırmızı)
- **Momentum:** `linreg(close − avg(avg(highest(high,20), lowest(low,20)), SMA(close,20)), 20, 0)`.
- **Boşalma (release):** önceki bar sıkışma, bu bar değil → `releaseBar = true`; **yön = momentumun işareti + eğimi**; `sıkışma süresi ≥ 6 bar` ve en az `orta` seviye ister (kısa/zayıf sıkışmalar elenir).
- **Boşalma kalitesi:** `RVOL(release) ≥ 1.2`, kapanış BB dışında, ADX yükseliyor → `releaseQuality ∈ {A,B,C}`.

### 3.4 Volatilite-uyarlamalı Supertrend (ATR çarpanı rejime bağlı)
- Çarpan: `mult = clamp(2.2 + 1.6 × volPercentile, 2.2, 3.8)` (düşük vol'de sıkı, yüksek vol'de gevşek) — whipsaw'ı azaltmak için. Çıktı yine v1 Supertrend ile **karşılaştırmalı** loglanır; kalibrasyon hangisinin üstün olduğuna karar verir.

### 3.5 Yeni yardımcı özellikler
- **Efficiency-Ratio ağırlıklı EMA (KAMA):** `KAMA(10,2,30)` — trend filtresi olarak EMA21 yerine/yanında test edilir.
- **Volume-Weighted Momentum (VWM):** `ROC(10) × clamp(RVOL,0.5,2)`.
- **Mum gövde/fitil kalitesi:** `bodyRatio = |C−O|/(H−L)`; `closeLocation = (C−L)/(H−L)` — kırılım barlarında `closeLocation ≥ 0.70 (AL) / ≤ 0.30 (SAT)` onay şartı.
- **Likidite süpürme (sweep) tespiti:** `high > swingHigh(20)` **ve** `close < swingHigh` (veya tersi) **ve** süpürme barında `RVOL ≥ 1.3` → `SWEEP_UP / SWEEP_DOWN` olayı (P3 tetik ailesi).
- **Piyasa yapısı:** `BOS` (yapı kırılımı, kapanışla) ve `CHoCH` (karakter değişimi) yalnızca `radius=4` yapısal pivotlardan; **kapanışla** teyit.

### 3.6 Trend çizgisi motoru (v1 korunur) — iyileştirme
- Çizgi toleransları `ATR` yerine `dynamicAtr` ile ölçeklenir (düşük volda yanlış kesme sayımı azalır).
- Her çizgiye **kalite skoru:** `quality = touches×2 + span/10 − |slope|/maxSlope×2 − staleness` ; yalnızca en yüksek 2 destek + 2 direnç çizilir; sinyale katkısı `quality ≥ 7` ise.

---

## 4. KORELASYON AZALTILMIŞ OY SİSTEMİ (v1'in ağırlıklı toplamının yerine)

### 4.1 İndikatör aileleri (her aile ≤ 1 bağımsız oy)
| Aile | Üyeler | Aile oyu |
|---|---|---|
| **T — Trend** | Supertrend, UT Bot, EMA ağı, KAMA, Hull, SSL, McGinley, AVWAP konumu | Üyelerin ER-ağırlıklı medyan yönü, `[-1,+1]` |
| **M — Momentum** | RSI, QQE, STC, TDI, MACD-ATR, EarlyPulse, BUB3, COMPOSITE | Aile içi **medyan** + ivme işareti |
| **F — Akış (Flow)** | OBV, CVD(3/12), CMF, MFI, Smart Flow, VWM | Medyan; CVD ayrı etiketlenir |
| **V — Volatilite/Sıkışma** | Squeeze Pro, BB genişlik, VixFix, Parkinson | Yön vermez; **zamanlama** (boşalma) ve risk boyutu verir |
| **S — Yapı (Structure)** | BOS/CHoCH, sweep, OB/FVG, S/R, AutoFib, Hacim Profili (POC/VAH/VAL) | Konum + olay oyu |
| **D — Türev Durumu** | §6 durum makinesi (OI×Fiyat×CVD×Funding), OI delta, taker, L/S, basis | Durum etiketi + `[-1,+1]` |
| **O — Emir Defteri** | imbalance, duvarlar, spread, cascade olasılığı | `[-1,+1]` + kalite |
| **W — Balina/On-chain** | whaleIndex, netflow, MVRV-Z, SOPR, NUPL | Yavaş (HTF) bağlam |
| **X — Makro** | BTC.D, USDT.D, DXY, F&G, OTHERS.D, korelasyon | Çarpan (§8) |
| **K — kNN/ML** | Lorentzian skoru | `[-1,+1]` × güvenilirlik |

### 4.2 Etkin bağımsız oy sayısı
`N_eff = (Σ|oy_f|)² / Σ(oy_f²)` (aile oyları üzerinden). `N_eff < 3` → sinyal **ZAYIF**; `N_eff ≥ 4.5` → güven bonusu `+3`. Aynı aileden ikinci indikatörün onayı **güven eklemez**.

### 4.3 Katman ağırlıkları (başlangıç; kalibrasyonla `[%50…%150]` bandında oynar)
`T 1.00, M 0.90, F 0.75, V (zamanlama) 0.50, S 0.70, D 0.55, O 0.35, W 0.30, K 0.45` — v1'deki ağırlık oranları (`trendB 28, momentumC 30, volumeD 22, derivativesE 15, contextF 18, whaleG 12, orderFlowH 10, onChainI 8`) **göreli olarak korunarak** aile bazına taşınmıştır. Ağırlıkların **toplamı 1'e normalize edilir** (v1 tutarsızlığı giderildi).

---

## 5. ÇOK ZAMAN DİLİMLİ (MTF) HİYERARŞİ — "YÜKSEK ZAMAN KURALI"

1. **Zaman merdiveni:** `LTF (işlem TF) → MTF (×4) → HTF (×16)`. Örn. 15m için 1h ve 4h/1d; 1h için 4h ve 1d/1w.
2. **Üç düzey doğrulama:**
   - **HTF = yön filtresi** (v1 Kapı 1 ile aynı; kapalı HTF barı),
   - **MTF = kurulum (setup)** bölgesi (geri çekilme / sıkışma / destek-direnç),
   - **LTF = tetik (trigger)** (kapanışlı onay).
3. **Uyum skoru:** `mtfAlign = (Σ sign(aile_T_tf) × wtf) / Σwtf`, `wtf = {LTF 0.25, MTF 0.35, HTF 0.40}`; `|mtfAlign| < 0.2` → "Çelişki" → boyut ×0.5 veya VETO.
4. **Rejim MTF:** HTF rejimi `CHAOS` ise LTF'de yalnızca P3 + küçük boyut.

---

## 6. TÜREV DURUM MAKİNESİ (YENİ) — OI × FİYAT × CVD × FUNDING

Durumlar kapalı bar (veya 1h) üzerinde; `ΔP`, `ΔOI`, `ΔCVD` son `n` bar (TF'ye göre 3–6 bar), `fundingZ` ve `basisMomentum` ek bağlam.

| Durum | Koşul (özet) | Anlam | Sinyal eğilimi |
|---|---|---|---|
| **LONG_BUILD** | `ΔP↑`, `ΔOI↑`, `ΔCVD↑`, `fundingZ < 1.5` | Sağlıklı yeni long birikimi | AL devamı (+) |
| **SHORT_BUILD** | `ΔP↓`, `ΔOI↑`, `ΔCVD↓`, `fundingZ > −1.5` | Yeni short birikimi | SAT devamı (+) |
| **SHORT_SQUEEZE** | `ΔP↑↑`, `ΔOI↓`, `ΔCVD↑`, `fundingZ < 0` (negatif) | Short tasfiyesi; **sürdürülebilirlik düşük** | Kısa vadeli AL; **takip etme**, zirve/tepe uyarısı |
| **LONG_LIQUIDATION** | `ΔP↓↓`, `ΔOI↓`, `liqLong ↑`, `ΔCVD↓` | Long tasfiyesi (cascade) | Düşüş sonu yakınsa P3 DİP adayı |
| **ABSORPTION_BUY** | `ΔP≈0 veya ↓`, `ΔCVD↓` ama fiyat dip tutuyor, `ΔOI↑` hafif, destek duvarı | Agresif satışı pasif alıcı emiyor | AL adayı (onay şartlı) |
| **ABSORPTION_SELL** | `ΔP≈0 veya ↑`, `ΔCVD↑` ama fiyat tepe geçemiyor, direnç duvarı | Agresif alımı pasif satıcı emiyor | SAT adayı |
| **EXHAUSTION_UP** | `ΔP↑`, `ΔOI↑↑`, `fundingZ ≥ 1.8`, `basisMomentum ↑↑`, CVD ivme düşüyor | Kalabalık long, öfori | AL **veto/azalt**; SAT adayı (onay şartlı) |
| **EXHAUSTION_DOWN** | `ΔP↓`, `ΔOI↑↑`, `fundingZ ≤ −1.8`, kalabalık short | Kalabalık short | SAT **veto/azalt**; AL adayı (squeeze riski) |
| **NEUTRAL/NOISE** | Eşiklerin altında | — | Oy yok |

**Eşik kuralları:** `ΔOI` "↑↑" = son 12 bar OI değişim z-skoru ≥ +1.5; `ΔP↑↑` = hareket ≥ 1.5×dynamicATR; `ΔCVD` işareti `takerBuyBaseVolume − (volume − takerBuyBaseVolume)` toplamının z-skoruna göre.

**Cascade olasılığı (`cascadeProb`) çok-kanıtlı:**
`cascadeProb = clamp( 35·[forceOrder hızı z>2] + 25·[OI hızlı düşüş] + 20·[spread genişliyor] + 20·[tek yönlü sert mum + RVOL≥2] , 0, 100)`.
`forceOrder` alt sınırdır; tek başına ≤ 35 puan sağlar.

---

## 7. BAĞLAMSAL ZİNCİR TETİKLEYİCİLER (PLAYBOOK'LAR) — SETUP → TETİK → TEYİT → YÜRÜTME

Her playbook **zaman pencereli bir sıra (state machine)**'dir: koşullar aynı barda değil, **belirli sırayla ve belirli pencerede** gerçekleşmelidir. Sıra bozulursa veya pencere dolarsa durum `IDLE`'a döner.

### P1 — TREND DEVAM (Pullback Continuation)
- **Rejim:** TREND / STRONG_TREND. **HTF yönü:** işlem yönüyle aynı.
- **SETUP (≤ 12 bar):** Fiyat `EMA21/KAMA` veya `AVWAP/NW orta` bölgesine geri çekildi; derinlik `≤ 1.55 ATR`; pullback hacmi azalıyor (`RVOL_pb < 0.9`); türev durumu `LONG_BUILD` veya `NEUTRAL` (EXHAUSTION değil).
- **TETİK (setup sonrası ≤ 6 bar):** Aşağıdakilerden **≥ 2 farklı aileden** biri: M ailesi dönüşü (StochRSI/QQE/STC yukarı kanca), V ailesi (mini-squeeze boşalması), S ailesi (`CHoCH/BOS` küçük yapı kırılımı), F ailesi (CVD pozitif dönüş).
- **TEYİT (tetik barı kapanışı):** `closeLocation ≥ 0.70`, `RVOL ≥ 1.0`, fitil tuzağı yok (`karşı fitil ≤ 0.39`), `ADX` düşmüyor.
- **YÜRÜTME:** Giriş = teyit barı kapanışı veya sonraki bar açılışı; SL = pullback dip/swing − `0.35×ATR` (aralık `[1.5, 2.6]×ATR`).

### P2 — ARALIK ORTALAMAYA DÖNÜŞ (Range Mean-Reversion)
- **Rejim:** RANGE_MR (H ≤ 0.45, CHOP ≥ 55).
- **SETUP:** Fiyat NW alt/üst zarf dışında veya `VAL/VAH` dışında; `COMPOSITE_REVERSAL` ekstremde (`≤ −42` / `≥ +42`).
- **TETİK:** Zarf içine **kapanışla dönüş** + `DivergenceEngine` (regular) veya `TDI DİP/TEPE` + `Smart Flow` kancası.
- **TEYİT:** `ABSORPTION_*` durumu veya CVD'nin fiyat dibine karşı yükselmesi; karşı yönde güçlü trend yok (`ADX < 22`).
- **YÜRÜTME:** Hedef = orta çizgi (NW orta/POC); TP2 karşı bant; boyut ×0.75.

### P3 — TASFİYE / SÜPÜRME DÖNÜŞÜ (Liquidation Sweep Reversal) — *en yüksek koşullu playbook*
- **Rejim:** Her rejim (CHAOS'ta boyut ×0.5).
- **SETUP:** `LONG_LIQUIDATION` (veya short için tersi) **ve** fiyat bilinen likidite seviyesine (swing dip/tepe, önceki gün H/L, VAL/VAH, OB) süpürdü; `cascadeProb ≥ 55`.
- **TETİK (≤ 4 bar):** Süpürme barı geri **kapandı** (fitil alımı: `lowerWick ≥ 0.45` ve `close > seviye`) + `RVOL ≥ 1.5` + `OI` düşüşü yavaşlıyor.
- **TEYİT:** Sonraki barda seviye **üstünde tutunma** + CVD pozitife dönüş + (tercihen) `fundingZ` normalleşiyor.
- **YÜRÜTME:** SL = süpürme fitil ucu − `0.25×ATR` (dar, mantıksal); TP1 hızlı (0.8R), TP2 = süpürme öncesi yapı.
- **Karşı-trend izni:** P3, HTF çelişkisinde **yalnızca** ERKEN etiketi ve güven tavanı 68 ile çalışır (v1 Kapı 1 ile uyumlu).

### P4 — SIKIŞMA BOŞALMASI (Squeeze Release Breakout)
- **Rejim:** COMPRESSION → TREND geçişi.
- **SETUP:** Squeeze Pro `orta/sıkı` ≥ 6 bar; HTF eğilimi yön veriyor; hacim kuruyor (`RVOL < 0.8`).
- **TETİK:** `releaseBar`, yön = momentum işareti & eğimi, kapanış BB dışında, `releaseQuality ∈ {A,B}`.
- **TEYİT:** Boşalma sonrası 1–2 bar içinde **geri dönüş yok** (kırılım seviyesi tutuyor); türev durumu `LONG_BUILD/SHORT_BUILD` (squeeze değil) veya OI artıyor; sahte kırılım filtresi: ilk bar `closeLocation ≥ 0.70`.
- **YÜRÜTME:** SL = sıkışma bandının karşı ucu (veya `2×ATR`'nin küçüğü); trailing Chandelier (§9).

### P5 — KALABALIK TERSİ (Crowding Fade) — *yalnızca düşük boyutlu, opsiyonel*
- **SETUP:** `EXHAUSTION_UP/DOWN` + `whaleIndex` öfori (≥ 78/84) veya `MVRV-Z ≥ 3.5` + F&G uç.
- **TETİK:** Yapısal `CHoCH` + momentum diverjansı (regular) + CVD kırılması.
- **TEYİT:** Fiyat sweep sonrası kapanışla içeri.
- **YÜRÜTME:** Boyut ×0.5; hedef orta vadeli ortalama; sıkı zaman durdurması (24 bar).

### 7.1 Zincir kuralları
- Aynı yönde iki playbook aktifse **daha yüksek kaliteli olan** seçilir; çelişen yönde ikisi aktifse **İŞLEM YOK**.
- Her playbook `playbookId`, `stage (SETUP/TRIGGER/CONFIRM/EXEC)`, `barsInStage`, `expiresInBars` alanlarını çıktıya yazar (açıklanabilirlik).
- Bir playbook'un `TETİK`i için "en az 2 farklı aile" zorunluluğu **§4 çifte sayımı** engeller.

---

## 8. GÜVEN PUANI — LOG-ODDS BİRLEŞTİRME VE KALİBRASYON (v1 ADDİTİF PUAN YERİNE)

1. **Aile skorları:** `s_f ∈ [-1,+1]`, **kalite** `q_f ∈ [0,1]` (veri tazeliği, rejim uyumu).
2. **Birleşik logit:** `z = b + Σ_f (w_f · q_f · s_f)` (yön AL için pozitif). `b` bias = playbook/rejim bazlı öncül (prior).
3. **Çarpanlar (v1 Kapı 7/8 korunur, logit ofseti olarak uygulanır):**
   - Makro (`BTC.D + USDT.D + DXY` triad `−18..+18`) → `z += 0.035 × triad` (≈ `0.72×..1.26×` etkisi), `triad ≤ −11` → VETO (diverjans kurtarması yoksa).
   - Balina/On-chain uyumsuz → `z −= 0.9` (≈ `0.25–0.30×`), uyumlu → `z += 0.35..0.6`.
4. **Olasılık:** `p = 1/(1+e^{−z})` → **kalibrasyon katmanı:** *isotonic regression veya Platt scaling* (OOS verisiyle). Çıktı `p_cal` = **"kalibre edilmiş başarı olasılığı"**, `confidence = round(98 × p_cal)`.
5. **Meta-label kapısı (ikincil model):** Birincil sinyal oluştuktan sonra basit bir lojistik/küçük GBM, `{rejim, N_eff, mtfAlign, RVOL, spread, funding, cascadeProb, playbookId}` ile *"bu sinyal TP bariyerine SL'den önce ulaşır mı?"* olasılığını verir. `metaProb < 0.52` → sinyal bastırılır. (Eğitim yalnızca purged CV ile, §11.)
6. **Karar eşikleri (baz `72` korunur):** `BALANCED ≥ max(76,e)`, `CONSERVATIVE ≥ min(92, max(85, e+6))`, `AGGRESSIVE ≥ e`, `GÜÇLÜ ≥ 88` — **ek şart:** `N_eff ≥ 3`, en az **3 farklı aile** aynı yönde, `metaProb ≥ 0.52`.

---

## 9. İŞLEM PLANI VE RİSK (GÜNCELLENMİŞ)

1. **Stop:** `dynamicAtr` bazlı, S/R veya yapı ucunun `0.35×ATR` dışı; aralık `[1.5, 2.6]×ATR`. P3'te süpürme fitil ucu.
2. **Hedefler (R çokluları, playbook'a göre):**
   - P1/P4: `TP1 1.0R (%40)`, `TP2 2.0R (%35)`, `TP3 3.0R+ (%25 trailing)`
   - P2: `TP1 orta çizgi`, `TP2 karşı bant`
   - P3: `TP1 0.8R (%50)`, `TP2 yapı`
   - v1'deki `TP1 0.6–0.7R (%55)` isabet yanlılığı yarattığı için **varsayılan olarak değiştirilmiştir**; kalibrasyon E[R] ile seçer.
3. **Trailing:** `Chandelier Exit`: `trail = highestHigh(22) − 3.0×ATR(22)` (long), TP1 sonrası breakeven + `0.2R`; ya da v1 `1.0R'de +0.4R kilit` seçeneği paralel test edilir.
4. **Zaman durdurması:** TF'ye göre `max 48 bar`; `12 bar` içinde `+0.3R` görülmezse yarı pozisyonu kapat (ölü sinyal).
5. **Pozisyon boyutu:** `risk% = base × clamp(p_cal−0.5, 0, 0.25)×4 × volTarget` ; **kesirli Kelly ≤ %25**, işlem başına maksimum risk tavanı (örn. %1.0 sermaye), eşzamanlı **korele pozisyon limiti** (BTC/ETH/ALT korelasyonu ≥ 0.8 ise toplam risk tek pozisyon sayılır).
6. **Maliyet modeli:** komisyon (maker/taker) + **spread/slipaj (spreadBps ve derinlikten)** + **funding maliyeti** (pozisyon tutma süresi × funding); backtest'te zorunlu.
7. **Risk kapısı:** `R:R ≥ 1.5` (kümülatif beklenen), aksi halde VETO. `RVOL < 0.40`, `ATR% > μ+3σ` vb. v1 kapıları **korunur**.

---

## 10. SERT VETO KAPILARI (v1'in 8 KAPISI + YENİ KAPILAR)

v1'in Kapı 1–8 ve Risk Kapısı **aynen** geçerlidir. Eklenenler:

- **Kapı 9 — Veri Kalitesi:** Kritik katmanların (OHLCV, HTF mumları, türev) `quality < 0.6` olması → VETO; yardımcı katmanlar (balina, on-chain, makro) eksikse **güven tavanı −8** ve çıktıda `degradedLayers` listesi.
- **Kapı 10 — Rejim-Strateji Uyumsuzluğu:** Playbook, rejim tablosuna (§2.3) uymuyorsa VETO.
- **Kapı 11 — Çifte Sayım Kontrolü:** `N_eff < 3` veya tek aileden gelen onay → **ZAYIF** (işlem yok).
- **Kapı 12 — Olay/Likidite Penceresi:** Funding saati ±1 bar, haftalık/aylık mum açılışı, bilinen makro olay penceresi (kullanıcı takvimi varsa) → boyut ×0.5 veya bekle.
- **Kapı 13 — Zincir Süresi Dolmuş:** Playbook zinciri pencere dışında → IDLE.
- **Kapı 14 — Tasfiye Kuyruğu Koruması:** `cascadeProb ≥ 70` iken yön *cascade yönündeyse* giriş yok (yalnızca P3 dönüş teyidiyle).

---

## 11. DOĞRULAMA VE KALİBRASYON HATTI (OVERFIT'E KARŞI)

### 11.1 Amaç fonksiyonu (v1'in yerine)
`Score = 0.30·z(E[R]) + 0.20·z(PF_cap4) + 0.20·z(DeflatedSharpe) + 0.15·z(Stabilite) + 0.15·z(−MaxDD) − 0.40·OverfitPenalty − 0.20·Turnover`
- **WinRate** yalnızca raporlanır; **`≥%70` ödülleri kaldırılır.**
- `OverfitPenalty = max(0, (IS_Sharpe − OOS_Sharpe)/IS_Sharpe) + PBO`.
- Minimum işlem sayısı: token başına ≥ 30, havuz toplamı ≥ 300; altında skor **geçersiz**.

### 11.2 Etiketleme ve bölme
- **Triple-barrier:** `üst = +kTP×ATR`, `alt = −kSL×ATR`, `dikey = h bar`; etiket = ilk dokunulan bariyer.
- **Purged K-fold / Walk-forward + embargo:** Test bloğundan önce/sonra etiket ufku (`h`) kadar bar **purge**, ek `%1` **embargo**. En az **5 ardışık walk-forward penceresi**.
- **Ayrık rejimlerde test:** Boğa / ayı / yatay / yüksek-volatilite pencereleri ayrı raporlanır; tek rejimde iyi olan parametre **kilitlenmez**.

### 11.3 Evren ve sağlamlık
- 20 rastgele token yerine **60 likit havuzdan tabakalı 30–40 token** (büyük/orta/küçük hacim, farklı korelasyon kümesi); **sabit tohumlu (seeded) karıştırma** (tekrarlanabilirlik).
- **Parametre platosu testi:** En iyi nokta değil, **komşu noktaların ortalama skoru** en yüksek olan bölge seçilir (±1 adım). Tek tepeli (spiky) optimumlar reddedilir.
- **Çoklu test düzeltmesi:** Denenen kombinasyon sayısı `N_trials` kaydedilir; **Deflated Sharpe** ve **PBO (CSCV)** hesaplanır; `PBO > 0.4` → ayar kilitlenmez.
- **Grid küçültme:** 240 yerine önce kaba grid (≈ 40), sonra yalnızca plato bölgesinde ince grid. Aile ağırlıkları **±%25** bandında; ATR SL çarpanı `[1.8, 2.4]`.
- **Monte Carlo (işlem sırası karıştırma):** MaxDD %95 güven aralığı raporlanır; işlem karıştırmada `Sharpe` negatif olasılığı > %20 ise ret.

### 11.4 Canlıda izleme (drift)
- Rolling 100 işlem: `E[R]`, `p_cal` kalibrasyon eğrisi (güven %80 → gerçekte ~%80 mi?). **Brier skoru** ve **güvenilirlik diyagramı** tutulur.
- Eğer kalibrasyon sapması `> 0.08` veya rolling `E[R] < 0` → motor **"GÖZLEM MODU"**na geçer (sinyal üretir, "işlem önerisi" vermez) ve yeniden kalibrasyon önerir.

---

## 12. ÇIKTI ŞEMASI VE AÇIKLANABİLİRLİK

Her sinyal için JSON (ve UI kartı):

```json
{
  "symbol": "BTCUSDT", "tf": "1h", "closedBarTime": 0,
  "regime": "TREND", "regimeBars": 5,
  "playbook": {"id": "P1", "stage": "CONFIRM", "barsInStage": 2, "expiresInBars": 4},
  "direction": "AL|SAT|YOK", "label": "GÜÇLÜ|NORMAL|ERKEN|ZAYIF",
  "confidence": 0, "pCal": 0.0, "metaProb": 0.0, "nEff": 0.0,
  "families": {"T":0,"M":0,"F":0,"V":0,"S":0,"D":0,"O":0,"W":0,"X":0,"K":0},
  "derivState": "LONG_BUILD", "cascadeProb": 0,
  "mtfAlign": 0.0, "vetoes": [], "degradedLayers": [],
  "plan": {"entry":0,"sl":0,"tp1":0,"tp2":0,"tp3":0,"trail":"chandelier","rr":0,"sizeRiskPct":0},
  "why": ["kısa, sayısal gerekçe 1", "gerekçe 2", "gerekçe 3"],
  "invalidation": "hangi koşulda fikir geçersiz"
}
```
- `why` ve `invalidation` metinleri **şablondan** üretilir (deterministik). AI (Gemini vb.) yalnızca bu alanları **sadeleştirir**; sayıları değiştiremez.
- Kullanıcıya her zaman **"neden işlem YOK"** açıklaması da gösterilir (hangi kapı, hangi aile eksik).

---

## 13. GRAFİK ÜZERİNDE DOĞRULAMA PROTOKOLÜ (UYGULAMADA YAPILACAK)

Değerleri TradingView ile **birebir** karşılaştırmak için:

1. **Aynı veri:** TradingView'de `BINANCE:BTCUSDT.P` (perpetual), aynı TF, UTC saat dilimi; hafta/ay mumları Binance ile aynı kapanış kuralı.
2. **Çapraz kontrol tablosu (son 5 kapalı bar):** Supertrend, UT Bot, EMA21, ADX/DI, CHOP, RSI, MACD, BB, ATR(14) (Wilder) → farklar `< %0.5` olmalı; ATR/ADX farkı çıkarsa **Wilder RMA (alpha=1/n)** kullanıldığını doğrula (EMA ile karıştırılmaması).
3. **Squeeze:** TradingView `TTM Squeeze Pro` / LazyBear ile boşalma barı **aynı bar mı?** (KC ATR çarpanları ve `linreg` uzunluğu eşit olmalı).
4. **NW:** LuxAlgo zarfı ile karşılaştırırken **son 8 barı yok say** (orijinal repaint eder); geçmiş barlarda causal varyant ile sapma < `0.1×MAE`.
5. **Lorentzian:** Aynı öznitelik/k/etiket ufku ile TradingView Lorentzian Classification yön oylarının **geçmiş barlarda** uyumu (≥ %85 beklenir; komşu seçimi farklarından fark olabilir).
6. **Türev:** `openInterestHist` (1h) ile Coinglass/Binance arayüzü OI grafiği yön uyumu; `fundingRate` son 30 kayıt toplamı ile arayüz değeri.
7. **Birim testler:** (a) repaint testi: son bar kapanmadan sinyal **yok**; (b) HTF lookahead testi; (c) zaman damgası hizası; (d) boş/eksik veri → katman `quality=0`; (e) rejim histerezisi (3 bar).
8. **Replay testi:** Son 500 barı bar bar oynat; sinyallerin **canlı = replay** (aynı bar, aynı karar) olduğunu doğrula (repaint/lookahead denetimi).

---

## 14. v1 → v2 DEĞİŞİKLİK ÖZETİ

| Alan | v1 | v2 |
|---|---|---|
| Birleştirme | Ağırlıklı toplam (çift sayım riski) | Aile-bazlı oy + `N_eff` + log-odds + kalibrasyon |
| Rejim | CHOP/ADX/ER kapısı | 5 durumlu rejim (Hurst+ER+ADX+CHOP+ρ₁) + histerezis + playbook yönlendirmesi |
| Tetikleyici | 5 tetik ailesi (en az 1) | 5 playbook, **sıralı zincir** (SETUP→TETİK→TEYİT→YÜRÜTME), ≥2 aile şartı |
| Türev | Skor toplamı | **Durum makinesi** (OI×Fiyat×CVD×Funding) + çok kanıtlı cascade |
| Squeeze | TTM + WT kesişimi | 3 seviyeli Squeeze Pro + süre/şiddet/boşalma kalitesi |
| NW | Repaint'siz iddiası | **Causal çekirdek**, rejim-şartlı kullanım |
| kNN | Lorentzian skoru | Kronolojik aralık, güvenilirlik, triple-barrier etiket |
| Kalibrasyon | WinRate ağırlıklı, 240 grid | E[R]/PF/DSR/PBO, purged WF + embargo, plato seçimi |
| TP/SL | TP1 0.6–0.7R %55 | Playbook'a özgü R çokluları, Chandelier trailing, maliyet+funding modeli |
| API | `/fapi/v1/…` istatistik uçları | `/futures/data/…`, 30 gün sınırı, veri kalitesi, forceOrder alt sınırı |
| AI | Model adı sabit, sentezde yer alır | Yapılandırılabilir, yalnızca açıklama |

---

## 15. UYGULAMA SIRASI (ÖNERİLEN YOL HARİTASI)

1. **Düzeltmeler (1 gün):** API yolları, veri kalitesi nesnesi, repaint/lookahead testleri.
2. **Rejim motoru + histerezis (1–2 gün).**
3. **Aile-bazlı oy + N_eff (1 gün)** — mevcut sinyal motoruna "gölge mod"da ekle, v1 ile karşılaştır.
4. **Türev durum makinesi + cascade (2 gün).**
5. **Squeeze Pro + causal NW + sweep/BOS (2 gün).**
6. **Playbook state machine (2–3 gün).**
7. **Triple-barrier + purged WF + DSR/PBO kalibrasyon (3–4 gün).**
8. **Meta-label + kalibrasyon eğrisi + canlı drift izleme (2 gün).**
9. **Kâğıt (paper) trading ≥ 4 hafta**, ardından küçük boyutla canlı.

---

## 16. YETENEK KARŞILAŞTIRMASI — YÜKLENEN ŞARTNAME × v2 MOTORU

Yüklenen şartname **uygulama/grafik katmanını** (veri şeması, 23 overlay, 47 formasyon, canvas çizimi, 24 alt panel, `%XX` etiketleri) çok güçlü tanımlıyor. v2 ise **karar/doğrulama katmanını** (rejim, aile oyu, türev durum makinesi, playbook zinciri, kalibrasyon, risk) güçlü tanımlıyordu. İkisi birbirini tamamlıyor; aşağıdaki matris neyin nereden alındığını gösterir.

| Yetenek | Yüklenen şartname | v2 | v2.1 kararı |
|---|---|---|---|
| `Candle` şeması, `isClosed` zaman kuralı, `hasRealTakerFlow` bayrağı | Var | `isClosed` var, taker bayrağı yok | **Ekle** (§17) |
| L2 sıra doğrulama + REST resync, 120 ms throttle, 5 sn polling yedeği | Var | Yalnızca "kopukluk → quality=0" | **Ekle** (§17) |
| `forceOrder` yön eşlemesi | Ham `BUY/SELL` iletiliyor | Alt sınır uyarısı | **Düzelt** (§17.3) |
| `1M` zaman dilimi | `Timeframe` tipinde yok | v1'de makro için var | **Ekle** (§17.1) |
| Ichimoku Fusion (TK + Kumo + Squeeze + QQE + FlowPulse) | Var | Yok | **Ekle** (§18.1) |
| UT Fusion X (hızlı/yavaş ATR stop + Chandelier) | Var | Chandelier trailing var, çift stop yok | **Ekle** (§18.2) |
| KernelFusion PRO (RQ kernel + KAMA, Q90/Q97 artık zarfları) | Var | Causal NW (σ/MAE bandı) | **Birleştir**: NW yerine artık-yüzdelik zarf (§18.3) |
| Compression Corridor (Donchian + BB⊂KC yüzdeliği, `KIRILIM/TUZAK`) | Var | 3 seviyeli Squeeze Pro | **Birleştir** (§18.4) |
| Structure Atlas (nedensel pivot S/R, VP, AVWAP, sweep, BOS/CHoCH) | Var | BOS/CHoCH/sweep var | **Birleştir** (§18.5) |
| Winsorize Supertrend + %6 ATR histerezis, UT Bot oran-uyarlamalı `nLoss` | Var | Vol-uyarlamalı çarpan | **Birleştir** (§18.6) |
| VWAP(96), Keltner(20,1.5)+McGinley, VectorTrend | Var | Yok / kısmen | **Ekle** (§18.7) |
| 47 formasyon (15 makro + 18 klasik + 14 mum/price-action) | Var | Yalnızca OB/FVG | **Ekle**, kaliteli skorlamayla (§19) |
| 15 sistemli TEYİT/ÇELİŞKİ kanıt matrisi | Var | `why[]` şablonu | **Ekle**, aile eşlemesiyle (§20) |
| 24 alt panel + `%XX` rozetleri + canlı karar şeridi | Var | Aile oyu (panel yok) | **Ekle**, `%` kalibre edilerek (§21) |
| Pressure Radar (funding bps, premium, OI Δ log, `crowdingZ ±1.3`) | Var | Türev durum makinesi | **Birleştir** (§21.3) |
| Probability Compass (benzer geçmişten `P(NetWin)`) | Var | Meta-label + kalibrasyon | **Birleştir** (§21.4) |
| DİP/TEPE konsensüsü (`fallingKnife`, `verticalBreakout` korumaları) | Var | Playbook P3 | **Ekle**, aile-tekilleştirmeyle (§22) |
| Marker öncelik ladder'ı + çakışma önleyici filtre | Var | Yok | **Ekle** — yalnızca *görsel sadeleştirme* (§22.3) |
| Canvas2D iki geçişli primitive, `reserveLabelY`, `hitTest`, O(1) fast-path, senkronizasyon | Var | Yok | **Ek**: UX sözleşmesi (§23) |
| Rejim motoru (Hurst/ER/ADX/CHOP/ρ₁) + histerezis | **Yok** | Var | v2 korunur |
| Aile bazlı oy + `N_eff`, log-odds, kalibrasyon | **Yok** | Var | v2 korunur |
| Türev durum makinesi, cascade olasılığı | **Yok** | Var | v2 korunur |
| 5 zincir playbook (SETUP→TETİK→TEYİT→YÜRÜTME) | **Yok** | Var | v2 korunur |
| Triple-barrier, purged WF, DSR/PBO, meta-label, drift izleme | **Yok** | Var | v2 korunur |
| Risk planı (Kelly tavanı, funding/slipaj maliyeti, korele limit) | Yalnızca SL/TP çizgileri | Var | v2 korunur |

### 16.1 Yüklenen şartnamede tespit edilen zayıflıklar (düzeltilecek)

1. **`%XX` güven etiketleri kalibre olasılık değil.** `clampPct` toplamsal el-yapımı puanlardır (`58 + 12 + 7 + …`) ve taban `52`'dir; yani hiçbir işaret `%52` altında görünmez. Kullanıcı bunu "kazanma olasılığı" sanır. → §21.2: etiket **SKOR** (ham) ve **P (kalibre)** olarak ayrılır, yapay taban kaldırılır.
2. **DİP/TEPE "≥2 bağımsız onay" aslında bağımsız değil.** `GÜÇLÜ DİP` (bileşik), `compPt.composite ≤ −28`, `wt1 ≤ −38` ve `tdiPt.rsi ≤ 36` hepsi **aynı momentum ailesini** ölçer; tek bir RSI/WT düşüşü 3–4 "onay" üretebilir. → §22.1: onaylar **aile bazında** sayılır.
3. **Parametre tutarsızlıkları** (v1 ↔ şartname): UT Bot `key 1.8` ↔ `1.45`; NW `mult 2.3` ↔ `2.5` (+ `lookback 60`); Squeeze (TTM) ↔ LazyBear; Supertrend sabit ↔ winsorize+histerezis. → §24: tek **Parametre Kayıt Defteri**, kalibrasyonla seçim.
4. **`forceOrder` yönü ham aktarılıyor.** Zorunlu emirde `S = SELL` **long tasfiyesi**, `S = BUY` **short tasfiyesi** demektir; bunu `liqLong/liqShort` olarak ayırmadan cascade skoru yön hatası üretir. Ayrıca ortalama fiyat (`ap`) ve gerçekleşen miktar tercih edilmeli.
5. **Yedek borsalarda gerçek taker akışı yok** (`hasRealTakerFlow=false`) ama CVD hâlâ aynı ağırlıkla oy kullanıyor. → F ailesi kalite katsayısı düşer (§17.2).
6. **Statik öncelik ladder'ı** (`100, 96, 87…`) sinyal kalitesini rejim/bağlamdan bağımsız sıralıyor. → Karar motorun (§7–§8) kararıdır; ladder yalnızca ekran kalabalığını azaltır.
7. **Formasyonlar yön oyu olarak ele alınırsa** düşük kenar (edge) nedeniyle gürültü üretir. → §19: formasyon **olay ve hedef sağlayıcısı**, tek başına yön oyu değil.

---

## 17. VERİ VE PIPELINE SÖZLEŞMESİ (ŞARTNAMEDEN ALINAN + v2 ile BİRLEŞTİRİLEN)

### 17.1 Veri modeli
```ts
type Timeframe = '1m'|'5m'|'15m'|'30m'|'1h'|'4h'|'1d'|'1w'|'1M';   // 1M v2.1'de eklendi (makro teşhis için)
interface Candle {
  time: number;                // saniye, kesin artan
  open: number; high: number; low: number; close: number;
  volume: number; quoteVolume?: number;
  takerBuyBaseVolume?: number; hasRealTakerFlow?: boolean;  // yedek borsa → false
  isClosed?: boolean;          // anti-repaint kilidi
}
```
- Kapanış kuralı: REST mumları için `time + intervalSec <= nowSec`; WS mumları için `k.x`. `1w` ve `1M` mumlarında aralık **takvime göre** hesaplanır (sabit saniye değil); kapanış zamanı borsanın `closeTime` alanı varsa ondan alınır.
- Normalizasyon: `NaN/Infinity/≤0` fiyatlı mumlar düşer; aynı `time` tekrarında son geçerli kayıt kazanır; sıralama artan. Hacim `0` olan geçerli mumlar korunur.
- **Sanitizasyon (grafik girişi):** `null/NaN` yerine **whitespace noktası** (`{time}` — `value` yok); geriye giden zaman damgası atılır; marker'lar `time`'a göre sıralanır.

### 17.2 Veri kalitesi katsayısı (`q_f`) — v2 §1/§8 ile entegrasyon
| Durum | Etki |
|---|---|
| `hasRealTakerFlow=false` (Bybit/OKX yedeği) | F ailesi `q_f ≤ 0.5`, CVD tabanlı playbook tetikleri **yalnızca yardımcı** (tek başına tetik olamaz) |
| Derinlik `sequenceHealthy=false` | O ailesi `q_f = 0` (REST `depth?limit=50` resync tamamlanana dek) |
| WS sessizliği > 3 sn | O ve D(anlık) aileleri `q_f = 0`, REST polling (`5 sn`) devralır |
| Kaynak = yedek borsa | Çıktıda `source` ve `degradedLayers` zorunlu; güven tavanı −5 |

### 17.3 Canlı akış kuralları
- Akışlar: `{sym}@kline_{tf}`, `{sym}@depth20@500ms`, `{sym}@forceOrder`.
- **Intra-bar throttle:** açık mum tikleri UI'ya `≤ 120 ms` aralıkla; mum kapandığında **gecikmesiz** işlenir (sinyal motoru yalnızca bu andan sonra çalışır).
- **L2 sıra doğrulama:** `pu !== önceki u` veya `U` atlaması → `sequenceHealthy=false`, REST resync, resync bitene dek O ailesi kapalı.
- **`forceOrder` eşlemesi (düzeltme):**
```ts
// o.S = SELL → LONG tasfiyesi ; o.S = BUY → SHORT tasfiyesi
const px  = Number(o.ap) > 0 ? Number(o.ap) : Number(o.p);     // ortalama fiyat tercih edilir
const qty = Number(o.z)  > 0 ? Number(o.z)  : Number(o.q);     // gerçekleşen miktar tercih edilir
const usd = px * qty;
if (o.S === 'SELL') liqLongUsd  += usd; else liqShortUsd += usd;   // alt sınır (saniyede ≤1 snapshot)
```
- `liqLongUsd/liqShortUsd` kayan pencerelerde (1 dk / 5 dk / 15 dk) tutulur ve **z-skoru** olarak §6 cascade/durum makinesine girer.

### 17.4 Sinyal motoru tetik koşulu
Motor yalnızca `isClosed === true` mumlarda çalışır; intra-bar yalnızca fiyat/hacim **görsel** güncellemesi yapılır (O(1) fast path, §23). Hiçbir marker açık mumda üretilmez veya değiştirilmez.

---

## 18. EK OVERLAY KATMANLARI (ŞARTNAMEDEN ALINAN, v2 AİLELERİNE EŞLENMİŞ)

Her katman **tek bir aileye** bağlanır (§4); aynı ailede ikinci katman onay olarak sayılmaz.

### 18.1 `NQ-Ichimoku-Fusion` → T ailesi + V ailesi (erken uyarı)
- Ichimoku: Tenkan 9, Kijun 26, SpanB 52, Kumo 26-bar gölgesi.
- **5 erken uyarı çapası:** (1) TK çaprazı, (2) Kumo kırılımı, (3) Squeeze momentum (4 renkli ivme), (4) QQE Mod sıfır çizgisi, (5) Taker FlowPulse.
- **v2.1 kuralı:** 5 çapa **tek bir oy değildir**; çapalar kendi ailelerine yazılır (1–2 → T, 3 → V, 4 → M, 5 → F). Fusion etiketi (`ENTRY_LONG/SHORT`, `EXIT_LONG/SHORT`) yalnızca **≥3 farklı aileden** çapa varsa üretilir; `cooldown` TF'ye göre (v2 §5 tablosu).
- Kumo kalınlığı `< 0.5×ATR` → "ince bulut" = zayıf direnç/destek, oy ağırlığı ×0.5.

### 18.2 `NQ-UT Fusion X` → T ailesi
- **Yavaş** ATR trailing stop (`a=2.5, period=20`) ana yönü tutar; **Hızlı** stop (`a=1.15, period=10`) pullback dönüşünü yakalar; `Chandelier(22, 3.0)` çıkış çizgisi.
- `UTX AL/SAT`: hızlı yön yavaş yönle hizalı + momentum (M ailesi) destekli.
- v2 entegrasyonu: Yavaş stop **P1 SL referansı**, Chandelier **trailing** (§9) ile aynıdır — tek hesap, iki kullanım.

### 18.3 `NQ-KernelFusion PRO` → S ailesi (Konum/Bant) — NW zarfının yerine/üstüne
- `base = 0.65·RQ + 0.35·KAMA(14)`; RQ çekirdeği nedensel (`h=12, α=2.5`).
- **Artık-yüzdelik zarf:** son 120 barda `|close − base|` dağılımının **Q90** ve **Q97**'si → bantlar `base ± Q90`, `base ± Q97`. σ veya sabit-ATR bandından farkı: dağılım **kalın kuyruklu** olduğunda bile bant kalibre kalır.
- `KF DİP / KF TEPE`: Q90/Q97 dışından **içeri kapanışla dönüş** + kapanış konumu uyumu (`closeLocation ≥ 0.6/≤ 0.4`).
- **v2.1 kuralı:** NW (v2 §3.2) ve KernelFusion **aynı ailede** (S) olduğundan çift oy sayılmaz; kalibrasyon hangisinin kalacağını seçer (§24). Rejim kısıtı değişmez: dönüş sinyalleri yalnızca `RANGE_MR/CHAOS`.

### 18.4 `NQ-Compression Corridor` → V ailesi
- Donchian High/Mid/Low + `BB⊂KC` sıkışma **yüzdeliği** (kaç bardır sıkışık / tarihsel yüzdelik).
- `KIRILIM↑/↓` ve `TUZAK` (kırılım sonrası koridora geri dönüş = **sahte kırılım**).
- v2 entegrasyonu: `TUZAK` = **P4 ters tetiği** (başarısız boşalma → ters yönde P3 benzeri giriş adayı, boyut ×0.5); Squeeze Pro seviyeleri (§3.3) ile **birlikte** raporlanır, çifte oy sayılmaz.

### 18.5 `NQ-Structure Atlas` → S ailesi
- Nedensel pivot S/R, 120-bar Hacim Profili (POC/VAH/VAL), pivot-AVWAP, `SWEEP`, `BOS`, `CHoCH`.
- v2 entegrasyonu: `SWEEP` doğrudan **P3 SETUP/TETİK** girdisidir; `BOS/CHoCH` **P1 küçük yapı kırılımı** tetiğidir; POC/VAH/VAL **P2 hedef/konum** referansıdır.

### 18.6 Trend çekirdeği iyileştirmeleri → T ailesi
```ts
// Winsorize edilmiş ATR (fitil spike'ı bastırır) + %6 histerezis (whipsaw önler)
stabilizedAtr = min(atrRaw, base*1.65)*0.75 + base*0.25;      // base = EMA(atrRaw, max(2*period,20))
flipBuffer    = stabilizedAtr * 0.06;
// UT Bot: oran-uyarlamalı kayıp
ratio = atr / atrLong;  nLoss = keyValue * clamp(ratio, 0.88, 1.26) * atr;
// UT sinyali: CHOP ≤ 60.5 ve closePos ≥ 0.42 (AL) / ≤ 0.58 (SAT), cooldown ≥ 3 bar
```
- v2 §3.4'teki `mult = clamp(2.2 + 1.6·volPercentile, 2.2, 3.8)` **ve** winsorize+histerezis birlikte uygulanır; kalibrasyon "sabit 3.0" ile "uyarlamalı" arasında seçer.

### 18.7 Yardımcı katmanlar
- **VWAP (kayan 96 bar, tipik fiyat)** → S ailesi konum referansı (P1 geri çekilme bölgesi).
- **Keltner(20, 1.5) + McGinley(14)** → T/V yardımcı (Squeeze Pro KC'siyle aynı hesap paylaşılır, çift hesap yok).
- **`NQ-VectorTrend`**: 6 özellik (KAMA eğimi, EMA21−50 farkı, Supertrend, Hull farkı, Kijun mesafesi, Lorentzian/ADX rejimi) **medyanı** `vectorScore ∈ [−1,+1]`; `pullbackMid ± 0.85×ATR` koridoru → **T ailesi oyu** olarak v2 §4.1'in "ER-ağırlıklı medyan"ının uygulamasıdır (iki ayrı oy değil, tek).

---

## 19. FORMASYON MOTORU (47 FORMASYON) — KALİTE SKORLAMALI, OLAY/HEDEF SAĞLAYICI

### 19.1 Kapsam (şartnameden)
- **Makro (60–150+ mum):** Çanak & Kulp, Ters Çanak, Wyckoff Birikim/Dağıtım, TOBO/OBO, Çift Dip/Tepe, Yükselen/Alçalan Üçgen, Düşen/Yükselen Takoz, Boğa/Ayı Kanalı, Genişleyen.
- **Klasik (15–105 mum):** OBO, TOBO, Takozlar, Üçgenler (simetrik dâhil), Genişleyen Takoz, Boğa/Ayı Bayrağı, Çanak-Kulp, M/W, Üçlü Tepe/Dip, Kanallar, Elmas.
- **2–3 mum + sweep:** Üç Beyaz Asker/Kara Karga, Sabah/Akşam Yıldızı, Yutan Boğa/Ayı, Cımbız, Delici/Kara Bulut, `SPRING_SWEEP`, `UPTHRUST_SWEEP`, Harami, Inside-Bar kırılımı.
- Tespit yalnızca `closedGeoCandles` imzası değişince çalışır; çok ölçekli pivot: `radius=4` (majör), `radius=2` (mikro).

### 19.2 Kalite skoru (formasyon `Q ∈ [0,100]`) — **yeni**
`Q = 25·geometri + 20·dokunuş + 20·hacim + 20·kırılım + 15·bağlam`
- **Geometri:** simetri/paralellik, eğim sınırı (`≤ 1.15 ATR/bar`), oran uyumu.
- **Dokunuş:** ≥3 bar aralıklı temas; fitil kesme toleransı v1 `wickCutTol` kuralı.
- **Hacim:** oluşum boyunca hacim daralması (üçgen/bayrak/takoz), kırılımda `RVOL ≥ 1.2`.
- **Kırılım:** boyun çizgisi **kapanışla**, `≥ 0.3×ATR` dışarıda; yeniden test (retest) tutuyorsa +.
- **Bağlam:** HTF yönü ve rejim uyumu (devam formasyonları trend rejiminde, dönüş formasyonları aşırı bölgelerde).
- **`Q < 55` → formasyon çizilir ama oy kullanmaz.**

### 19.3 v2 ile bağlantı
- Formasyon **S ailesi olayı**dır; tek başına yön oyu değildir. Oy yalnızca `Q ≥ 70` **ve** boyun çizgisi kapanışla kırıldığında verilir (P1/P4 TEYİT'ine katkı, P2/P3'te yardımcı).
- **Hedef sağlayıcı:** ölçülmüş hareket (`measured move`) → TP2/TP3 adayı; **geçersizlik seviyesi** → `invalidation` alanı (§12).
- Mum formasyonları (Yutan, Cımbız, Yıldız vb.) yalnızca **S ailesi seviyesinde** (OB/FVG/sweep/destek) ve `closeLocation` ile birlikte anlamlıdır; seviye dışında oy yok.
- Aynı bölgede çakışan formasyonlar **en yüksek `Q`** olana indirgenir.

---

## 20. 15 SİSTEMLİ TEYİT / ÇELİŞKİ KANIT MATRİSİ — AİLE EŞLEMESİYLE

Şartnamedeki 15 kanıt, v2 ailelerine eşlenerek **gösterim (explainability)** katmanı olur; karar sayımı aile bazında kalır.

| # | Kanıt | Aile |
|---|---|---|
| 1 | Trend geometrisi | T |
| 2 | Yapı kırılımı (BOS/CHoCH) | S |
| 3 | Çok ölçekli MTF | MTF (§5) |
| 4 | Mum formasyonu | S |
| 5 | Para hafızası (OB/likidite) | S |
| 6 | Fibonacci | S |
| 7 | Alt panel bağlamı | M/F (panel kaynağına göre) |
| 8 | Makro rüzgâr | X |
| 9 | TDI Pro (VB) | M |
| 10 | Öncü Motor (EarlyPulse) | M |
| 11 | OBV/CVD akışı | F |
| 12 | BUB3 dip/tepe | M |
| 13 | ADX & CHOP rejimi | Rejim (§2) |
| 14 | MACD ivmesi | M |
| 15 | 5P RSI diverjansı | M |

- Gösterim: her kanıt `TEYİT (yeşil) / ÇELİŞKİ (kırmızı-kehribar) / NÖTR`.
- **Özet satırı zorunlu:** `"M ailesinde 5 kanıt aynı yönde (tek oy sayıldı)"` — kullanıcıya çifte sayımın engellendiği görünür kılınır.
- `ÇELİŞKİ` sayısı ≥ 3 aile → boyut ×0.5 veya VETO (Kapı 11).

---

## 21. ALT PANEL PAKETİ (24 PANEL) VE GÜVEN ETİKETLERİ

### 21.1 Panel listesi (şartnameden) ve aile eşlemesi
- **Klasik (8):** `RSI` (RSI14 + EMA9 + RSI-BB(20,1.8) + nedensel diverjans) → M; `STOCHRSI` → M; `MACD` (4 renkli ivme) → M; `OBV_CVD` (+CMF, MFI, fitil emilimi) → F; `WAVETREND` (±53) → M; `SQUEEZE` (PATLAMA/KIRILIM) → V; `VOLUME` (RVOL zirvesi, taker oranı) → F; `MARKET_REGIME` (ADX/DI/CHOP) → Rejim.
- **Quant/Osilatör Pro (9):** `COMPOSITE_REVERSAL`, `QQE_MOD`, `STC`, `TDI_PRO`, `EARLY_PULSE`, `BUB3/NEXUS_POWER` → M; `SMART_FLOW` → F; `QUANTUM_TREND` → V/M.
- **NQ-Suite (7):** `NQ_REVERSAL_MATRIX` (Bottom/Top/NetBias, 65/82 eşik) → M+S; `NQ_FLOW_PULSE` (24-bar FlowScore) → F; `NQ_MOMENTUM_VECTOR` (5 osilatör yüzdelik medyanı) → M; `NQ_DIVERGENCE_GRAPH` (momentum vs CVD diverjansı) → M/F **çapraz** (tek özel durum: iki ailenin birleşik diverjansı **2 oy sayılabilir**); `NQ_PRESSURE_RADAR` → D; `NQ_IMPULSE_COMPRESSION` → V; `NQ_PROBABILITY_COMPASS` → K/meta (§21.4).
- Tüm panellerde: kapanmış mumda marker, sağ eksen `minimumWidth: 68`, ana grafikle aynı X ekseni.

### 21.2 `%XX` etiketleri — **ham skor ile kalibre olasılığın ayrılması (düzeltme)**
Şartnamedeki `clampPct = clamp(52..97)` ve toplamsal puanlar **korunur ama "SKOR" olarak adlandırılır**:

| Alan | Anlamı | Gösterim |
|---|---|---|
| `strengthRaw ∈ [0,100]` | Panelin el-yapımı koşul puanı (taban yok; `52` alt sınırı **kaldırılır**) | `DİP AL · SKOR 74` |
| `pCal ∈ [0,1]` | `strengthRaw`'ın, **o panel/etiket/rejim kovası** için geçmiş triple-barrier sonuçlarından isotonic eşlemesi | `DİP AL · P≈%58 (n=412)` |

- **Kural:** Bir kovada `n < 200` gözlem varsa `P` gösterilmez, yalnızca **SKOR** gösterilir ("kalibrasyon yetersiz").
- Canlı karar rozeti (`resolveSubPanelLiveVerdict`) çıktısı: `{verdict, tone, strengthRaw, pCal|null, detail, barsAgo}`; tonlar `BULL #10b981`, `BEAR #f43f5e`, `WARN #f59e0b`, `NEUTRAL #94a3b8`.
- Soğuma (cooldown) `5–7` bar (TF'ye göre v2 §5 ile hizalı); art arda aynı yön marker'ı **birleştirilir**.
- Son 5 kapalı mumda taze işaret yoksa rozet, anlık değerden **"CANLI YÖN"** gösterir ama **marker basmaz**.

### 21.3 `NQ_PRESSURE_RADAR` ↔ türev durum makinesi (D ailesi)
- Girdiler: funding (bps), premium %, **OI Δ log**; `crowdingZ = z(OIΔlog)·0.5 + z(funding)·0.3 + z(premium)·0.2`.
- Eşik birleştirme: şartnamedeki `crowdingZ ±1.3` **"UYARI"**, v2'deki `fundingZ ±1.8` **"EXHAUSTION"** durumunu tetikler. Yani: `|crowdingZ| ≥ 1.3` → rozet uyarısı; `|crowdingZ| ≥ 1.3` **ve** `|fundingZ| ≥ 1.8` **ve** CVD ivmesi kırılıyor → `EXHAUSTION_*` (P5 SETUP).

### 21.4 `NQ_PROBABILITY_COMPASS` ↔ meta-label
- Benzer geçmiş durumlardan (özellik uzayında kNN/analog) **ileri `P(NetWin)`** hesaplanır; maliyet sonrası ("Net").
- v2 bağlantısı: Compass çıktısı **meta-modelin (§8.5) bir girdisidir**, nihai `confidence`'ın yerine geçmez. Analog arama **yalnızca geçmiş** barlardan; son `h` bar (etiket ufku) **purge** edilir (lookahead yok).
- `P(NetWin) ≥ 0.60` → "güçlü"; `0.50–0.60` → "nötr-pozitif"; `< 0.50` → bastır (yeşil/kırmızı eşikler şartnameyle aynı: `50%` / `60%`).

---

## 22. DİP/TEPE KONSENSÜSÜ VE MARKER YÖNETİMİ (v2.1)

### 22.1 Aile-tekilleştirilmiş DİP/TEPE oylaması
Şartnamedeki mantık (≥2 onay + `fallingKnife` / `verticalBreakout` koruması) korunur; **onaylar aile bazında** sayılır:
```ts
const fam = new Set<'M'|'F'|'S'|'V'>();
// M: revPt GÜÇLÜ DİP | composite ≤ −28 | wt1 ≤ −38 | TDI DİP/RSI ≤ 36   → hepsi tek 'M' oyu
// F: absorptionTag === 'BULL_ABSORB' | flowScore ≥ 8 | CVD yukarı dönüş   → 'F'
// S: c.low ≤ localMin*1.006 && (close ≥ open || lowerWick ≥ 0.85*body)   → 'S' (yerel dip + red)
// S: kfPt.reentry === 'BULL' (Q90/Q97 içeri dönüş) veya sweep geri alındı → 'S' (tek S oyu)
const dipFamilies = fam.size;
const fallingKnife = c.close < c.open && body > range*0.65 && lowerWick < body*0.30;
if (dipFamilies >= 2 && !fallingKnife) mark(dipFamilies >= 3 ? 'DİP ★' : 'DİP');
// TEPE simetrik; verticalBreakout = close>open && body>range*0.65 && upperWick<body*0.30
```
- `★` artık **≥3 farklı aile** demektir (şartnamedeki "≥4 onay"ın aile-gerçeği).
- Bu işaretler **P3 SETUP kanıtıdır**; tek başına işlem sinyali değildir. İşlem yalnızca ilgili playbook TEYİT'e ulaşınca üretilir.

### 22.2 Rejim bağlamı
- `STRONG_TREND`'te karşı yönlü `DİP/TEPE` işaretleri **soluk** (alpha 0.35) ve `★` almaz; yalnızca P3 + HTF çelişki izniyle (güven tavanı 68) görünür.

### 22.3 Marker sadeleştirme (yalnızca görsel)
Şartnamenin öncelik ladder'ı ve çakışma filtresi **ekran sadeleştirme** için korunur, karar için kullanılmaz:
- Öncelik: motorun nihai `AL/SAT` işareti (`100`) > playbook TEYİT'i (`96`) > Ichimoku Fusion `ENTRY` (`95`) > `DİP ★/TEPE ★` (`87`) > `DİP/TEPE` (`83`) > `EXIT` (`82`) > `Ichimoku Early` (`81`) > `UTX` (`75`) > aday (`74`) > `TUZAK` (`68`) > `KF` (`66`) > `UT` (`64/58`) > `FlowPulse` (`62`) > `Impulse` (`60`) > `KIRILIM` (`59`) > `Structure Atlas` (`55`).
- Çakışma: `<5 bar` aralıkta yalnızca en yüksek öncelik; aynı konumda `<10 bar`; zıt kutuplarda `<6 bar` (şartname değerleri).
- **İstisna:** Nihai motor işareti (`100`) hiçbir zaman filtrelenmez; filtre yalnızca alt öncelikleri bastırır.

---

## 23. GRAFİK / UX SÖZLEŞMESİ (`lightweight-charts` v4 + CANVAS2D)

- **Tema:** koyu `#0b101b` / açık `#ffffff`; ızgara `rgba(148,163,184,0.06)`; font `JetBrains Mono 11px`; sağ eksen `minimumWidth: 68`; mum `scaleMargins {top:0.08, bottom:0.16}`; hacim overlay `{top:0.85, bottom:0}`; varsayılan görünüm son ~120 mum (`to = total+4`).
- **Senkronizasyon:** ana grafik + alt panel 1/2 için `setVisibleLogicalRange` ve crosshair, `syncLockRef` re-entry kilidiyle çift yönlü.
- **Lazy history:** `range.from < 12` → `onLoadMoreHistory()` (`endTime` ile önceki mumlar birleştirilir; çift kayıt `time` ile tekilleştirilir).
- **Mobil:** sağ eksen dokunuşunda geçici `vertTouchDrag: true`, bırakınca kapanır.
- **O(1) fast-path:** yalnızca son açık mumun fiyat/hacmi değiştiyse `candle.update` ve `volume.update`; yapısal anahtar (`renderStructKey`, ilk mum zamanı, son mum zamanı) değişmediyse tüm `setData` atlanır.
- **İki geçişli primitive:** `zOrder 'bottom'` → S/R bantları, Golden Pocket (0.618–0.65), Kumo bulutu (`spanA ≥ spanB` yeşil / aksi kırmızı), formasyon arka dolgusu; `'normal'` → trend çizgileri, AutoFib çizgileri, boyun çizgisi, hedef okları, etiketler.
- **Etiket çakışması:** `reserveLabelY(minGap=15px)`; **hit-test** (`hitTestPatternOverlay`) tıklama/dokunmada formasyon detayı açar.
- **Bitmask cache (`activeMask`):** yalnızca açık katmanlar hesaplanır; kapanmış mum imzası değişmedikçe ağır hesaplar (`geometri`, `formasyon`, `kNN`) yeniden çalışmaz.
- **Renk dili:** Boğa `#10b981`, Ayı `#f43f5e`, Nötr/Uyarı `#f59e0b`, Bilgi `#38bdf8`.

---

## 24. PARAMETRE KAYIT DEFTERİ (TEK DOĞRULUK KAYNAĞI)

Çelişen/alternatif değerler tek tabloda; **kalibrasyon (§11) hangisinin kalacağına karar verir**, elle değiştirilmez.

| Parametre | v1 prompt | Şartname | v2.1 varsayılan | Kalibrasyon aralığı |
|---|---|---|---|---|
| Supertrend | (10, 3.0) | (10, 3) + winsorize + %6 histerezis | (10, uyarlamalı 2.2–3.8) + winsorize + histerezis | mult ∈ {sabit 3.0, uyarlamalı} |
| UT Bot | key 1.8, atr 10 | key 1.45, atr 10, CHOP ≤ 60.5, oran-uyarlamalı | key 1.45, oran-uyarlamalı | key ∈ {1.3, 1.45, 1.6, 1.8} |
| NW / Kernel | bw 8, mult 2.3 | bw 8, mult 2.5, lookback 60; KernelFusion h 12, α 2.5, Q90/Q97 | Q90/Q97 artık zarfı (bw 8 / h 12) | `bandMode ∈ {ATR×mult, Q90/97}` |
| Squeeze | TTM + WT | LazyBear (KC 1.5) + Compression Corridor | Squeeze Pro 3 seviye + Corridor yüzdeliği | KC ∈ {1.0, 1.5, 2.0} |
| UT Fusion X | — | slow (2.5, 20) / fast (1.15, 10) / Chandelier (22, 3.0) | aynı | slow a ∈ {2.2…2.8} |
| Rejim eşikleri | CHOP 61.8 / ADX 19 / ER 0.22 | CHOP 25/61.8 çizgisi | v2 §2.2 (H, ER, ADX, CHOP, ρ₁) | H ∈ {0.52…0.58} |
| RSI diverjans | 5 sol/5 sağ (gecikme 5 bar) | `p=i−2`, radius 2, `5–36` bar, ΔRSI 2.2 | **İki kademe:** hızlı (radius 2, "ERKEN") + yavaş (radius 5, "ONAYLI") | Hızlı yalnızca **P3 ERKEN**; yavaş playbook TEYİT'i |
| Marker soğuma | TF'ye göre 2–6 bar | 5–7 bar (panel) | TF'ye göre (§5), panelde aynı değer | ±1 bar |
| `%` tabanı | — | 52 | **Kaldırıldı** | — |
| Zaman dilimleri | 5m…1w + 1M | 1m…1w | 1m, 5m, 15m, 30m, 1h, 4h, 1d, 1w, **1M** | — |

> **Kural:** Parametre değişikliği → sürüm numarası + kalibrasyon raporu (§11) olmadan canlıya alınmaz. Kayıt defteri JSON olarak tutulur, UI'daki ayarlar bu dosyadan okunur (sabit kodlanmış sayı yasak).

---

## 25. GÜNCELLENMİŞ UYGULAMA SIRASI (v2.1)

1. **Pipeline düzeltmeleri:** `forceOrder` eşlemesi, `hasRealTakerFlow` kalite katsayısı, `1M` desteği, `/futures/data/…` yolları, sıra doğrulama + resync (**1 gün**).
2. **Parametre Kayıt Defteri** (JSON) ve UI bağlama (**0.5 gün**).
3. **Rejim motoru + aile oyu + `N_eff`** (gölge mod, v1 ile karşılaştırmalı) (**2 gün**).
4. **DİP/TEPE konsensüsünü aile-tekilleştirmeye** çevir; `%` etiketlerini **SKOR/P** ayrımına taşı (**1 gün**).
5. **Türev durum makinesi** + Pressure Radar birleşimi + çok kanıtlı cascade (**2 gün**).
6. **Ek overlay'ler** (Ichimoku Fusion, UT Fusion X, KernelFusion Q90/97, Corridor, Atlas) — her biri aileye bağlı (**3 gün**).
7. **Formasyon kalite skoru `Q`** + boyun çizgisi kapanış kuralı + hedef/geçersizlik çıktısı (**2 gün**).
8. **Playbook state machine** (P1–P5) (**2–3 gün**).
9. **Triple-barrier + purged WF + DSR/PBO kalibrasyon**; panel/etiket kovaları için isotonic eşleme (**3–4 gün**).
10. **Meta-label + Probability Compass entegrasyonu**, drift izleme (**2 gün**).
11. **Replay + repaint/lookahead testleri** (§13) ve **≥ 4 hafta kâğıt işlem**.

---

> **Önemli sorumluluk notu:** Bu motor karar-destek amaçlıdır; yatırım tavsiyesi değildir. Vadeli işlemler kaldıraç nedeniyle sermayenin tamamının kaybına yol açabilir. Backtest sonuçları gelecek performansı garanti etmez; §11'deki doğrulama geçilmeden gerçek sermaye kullanılmamalıdır.
