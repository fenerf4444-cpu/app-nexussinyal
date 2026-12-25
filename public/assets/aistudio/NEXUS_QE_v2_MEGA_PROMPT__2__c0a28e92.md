# NEXUS QE v2 — MEGA PROMPT (Google AI Studio · Build Mode)

> **Kullanım:** Bu dosyanın tamamını AI Studio'ya yükle ve şunu yaz:
> `Bu spesifikasyonu oku. Kod yazmadan önce mevcut projeyi denetle, sonra yalnızca FAZ 0'ı uygula ve faz raporunu ver.`
> Her faz doğrulandıktan sonra `FAZ N'e geç` de. Tek seferde tamamını yaptırma.

---

## 0. ROL VE DEĞİŞMEZ KURALLAR

Sen kıdemli bir kantitatif geliştirici, piyasa mikro yapısı uzmanı ve TypeScript mimarısın. Mevcut **NEXUS QE** uygulamasını (Dashboard, Grafik, Tarayıcı, Kalibrasyon, Makro, Analiz, AI Analiz, Ayar) sıfırdan yazmadan geliştir.

1. **Sahte veri yok.** Mock, rastgele sayı, sabit yedek değer, "varsayılan 50" yok. Veri yoksa `null` taşı, ekranda `VERİ YOK · kaynak · son başarılı zaman` göster ve o bileşeni skordan çıkarıp ağırlıkları yeniden normalize et.
2. **Geleceğe bakış (look-ahead) ve repaint yok.** Sinyal yalnız kapanmış mumda üretilir. Üst zaman diliminin yalnız kapanmış mumu kullanılır. Pivot, sağdaki `k` mum kapandıktan sonra bilinir ve işareti o anda doğar.
3. **Tek motor.** Grafik, backtest, tarayıcı, canlı defter ve AI özeti aynı saf fonksiyonu çağırır: `evaluate(closedBars, context, params) => Signal`. Kopya mantık bırakma.
4. **Dürüst raporlama.** Hedef tutmazsa tutmadı de. Hiçbir metriği güzelleştirmek için filtre, sembol, tarih aralığı veya kazanç tanımı gizlice değiştirilmez.
5. **LLM karar vermez.** Gemini yalnız motorun ürettiği JSON'u Türkçe açıklar; sayı, seviye, yön üretmez.
6. Çalışan özellikleri bozma. Eksik fonksiyon, `TODO`, `...kalan kod aynı` bırakma.
7. TypeScript `strict`, `any` yok. Hesaplar UTC; gösterim Europe/Istanbul, **yıl dahil**.
8. API anahtarları yalnız sunucu tarafında (AI Studio Secrets). Tarayıcıya anahtar sızdırma.

---

## 1. FAZ 0 — MEVCUT HATALARI DENETLE VE DÜZELT (ÖNCELİK P0)

Ekranlarda gözlenen belirtiler. Her biri için kök nedeni kodda bul, düzelt, test ekle. Neden farklı çıkarsa raporda belirt.

| # | Belirti | Beklenen düzeltme |
|---|---|---|
| 1 | BTCUSDT 1d backtest: **2 işlem**, %100 başarı, PF 9.99, DD %0, Sharpe 2.88 | `n < 30` ise tüm oranlar gri ve `YETERSİZ ÖRNEKLEM`; PF'de yapay tavan yok (kayıp yoksa `—`); Sharpe gizli |
| 2 | In-Sample %100 ve OOS %100 (toplam 2 işlem) | IS/OOS ayrımı tarih bazlı; her dilimin `n` değeri görünür |
| 3 | Sabitlenmiş ayar: havuz %68.4, **OOS %38.9**, 19 işlem / 17 token | OOS kapısını geçmeyen ayar **sabitlenemez**; mevcut kilidi `GEÇERSİZ` işaretle |
| 4 | Sonuçlar yalnız `TP1` | İşlem sonucu tüm pozisyonun maliyet sonrası net PnL'i ile belirlenir; TP1 dokunuşu tek başına kazanç sayılmaz |
| 5 | "Makro Rejim Etkisi: **-100%**" | Formülü incele; etki sınırlı ve açıklamalı olsun (bkz. §5) |
| 6 | 1d grafikte "Son: DİP AL %90 **(5m)**" | Zaman dilimi/sembol önbellek anahtarı sızıntısını gider: `symbol:tf:paramsHash` |
| 7 | "Güven %60", "SAT %96", "DİP AL %90" | Kalibre edilmemiş skorları `%` olarak gösterme; `Skor 90/100` yaz. `%` yalnız §6'daki kalibre olasılık ve ölçülmüş oranlar için |
| 8 | BTC.D = **5801.00** | BTCDOMUSDT bir vadeli endeks fiyatıdır, dominans yüzdesi değildir. Gerçek BTC.D'yi §2'den al; endeksi ayrı adla göster |
| 9 | OTHERS.D = %32.15 | TradingView tanımı "ilk 10 hariç toplam / TOTAL"dır. Hesabı doğrula ve düzelt |
| 10 | 1W ve 1M: RSI 50, D:— R:—, "senkronize edilirken" ama **KESİN AŞAĞI %55** | Veri yoksa karar yok. Haftalık/aylık mumları gerçekten çek |
| 11 | "KESİN YUKARI %66" | "KESİN" kelimesini tamamen kaldır: `Yukarı eğilim / Aşağı eğilim / Kararsız` |
| 12 | DXY 7g negatif iken "YÜKSELİŞ"; BTC 7g -%3.55 iken "YATAY" | Trend etiketi için tek, belgeli kural (EMA eğimi + ATR normalize getiri); pencere etikette yazsın |
| 13 | Korelasyonlar | Fiyat seviyesi yerine **log getiri** üzerinden Pearson + Spearman; `n` ve pencere görünür; `n<30` ise "zayıf kanıt" |
| 14 | `GECİKMELİ` / `REST` | WebSocket + otomatik yeniden bağlanma + REST boşluk doldurma; veri yaşı saniye olarak görünür; bayat veride yeni sinyal üretme |

**Faz 0 kabulü:** her satır için `kök neden → değişen dosya → test`.

---

## 2. FAZ 1 — VERİ KATMANI

Her seri şu şemayı taşır: `{ts, value, source, fetchedAt, availableAt, quality}`. Backtest yalnız `availableAt <= karar zamanı` olan kaydı görür. Sunucu tarafında proxy, önbellek, istek ağırlığı sınırlayıcı, 429'da üstel geri çekilme kur. Uygulamadan önce her uç noktayı güncel resmi dokümandan doğrula.

### 2.1 Binance USDⓈ-M (`https://fapi.binance.com`)
- `GET /fapi/v1/klines` (istek başına en çok 1500; sayfalayarak geçmiş indir). **Taker buy base volume** alanını sakla.
- `GET /fapi/v1/fundingRate`, `GET /fapi/v1/premiumIndex`, `GET /fapi/v1/depth`
- `GET /futures/data/openInterestHist`, `/futures/data/globalLongShortAccountRatio`, `/futures/data/takerlongshortRatio`, `/futures/data/basis`
- **Kritik:** `/futures/data/*` uçları yalnız yaklaşık son 30 günü verir. Bugünden itibaren kalıcı depola. Geçmişi olmayan katman uzun backtestte **kullanılamaz**; "yalnız canlı" etiketiyle ayrı ölç. Uzun geçmiş için `data.binance.vision` arşivinde hangi dosyaların bulunduğunu kontrol et.
- Likidasyon: WebSocket zorunlu emir akışı; yalnız ileriye dönük biriktirilir.

### 2.2 Makro ve piyasa geneli
| Veri | Kaynak | Not |
|---|---|---|
| BTC.D, ETH.D, USDT.D, toplam piyasa değeri | CoinGecko `GET /api/v3/global` (demo anahtar) | Anlık veri; kendi saatlik/günlük anlık görüntü geçmişini tut. TradingView ile küçük fark normaldir, kaynağı yaz |
| OTHERS.D | CoinGecko global + piyasa değeri ilk 10 | `(TOTAL - ilk10) / TOTAL` |
| Stablecoin arzı ve 7g/30g değişimi | DefiLlama `stablecoins.llama.fi` | Likidite girişi/çıkışı |
| Fed bilançosu, TGA, ters repo | FRED `WALCL`, `WTREGEN`, `RRPONTSYD` | `NetLikidite = WALCL - TGA - RRP`; **birimleri seri metaverisinden okuyup eşitle** |
| Reel faiz, 2Y, eğri, VIX, HY spread, Nasdaq, geniş dolar | FRED `DFII10`, `DGS2`, `T10Y2Y`, `VIXCLS`, `BAMLH0A0HYM2`, `NASDAQCOM`, `DTWEXBGS` | `DTWEXBGS` DXY **değildir**; adını doğru yaz. Yayın gecikmesini `availableAt` ile uygula, revizyon için ALFRED vintage tercih et |
| Korku & Açgözlülük | `api.alternative.me/fng/?limit=0` | Günlük |
| Kripto oynaklık endeksi | Deribit `public/get_volatility_index_data` (BTC, ETH; `www.deribit.com/api/v2`) | `continuation` ile sayfala |
| Spot ETF akışı | Lisansı uygun bir API (anahtar gerektirebilir) veya kullanıcı CSV içe aktarımı | İzinsiz kazıma yok; yoksa `VERİ YOK` |
| Coinbase primi | Coinbase BTC-USD ile Binance spot BTCUSDT, USDT/USD düzeltmeli | ABD spot talebi |
| Olay takvimi | FOMC, CPI, PCE, NFP (resmi takvimler / FRED release dates) | Olay penceresi filtresi |

TradingView'den veri kazıma yapma; TradingView yalnız görsel karşılaştırma referansıdır.

---

## 3. FAZ 2 — BİRLEŞİK İNDİKATÖR AİLESİ

**Çift sayım yasağı:** RSI, StochRSI, WaveTrend, MACD, STC, Fisher aynı fiyat momentumunun türevleridir. Her aile skora **tek** oy verir. Aileler: `UZAMA, MOMENTUM, AKIŞ, POZİSYONLANMA, YAPI, TREND, REJİM, MAKRO`.

Tüm normalizasyonlar nedenseldir: `pct(x, N)` = x'in yalnız geçmiş N mum içindeki yüzdelik sırası (0–1). `clip(x)` = 0–1'e kırpma.

### 3.1 NX-KERNEL (repaintsiz Nadaraya-Watson)
```
w_i   = (1 + i² / (2·α·h²))^(-α),  i = 0..L        // yalnız geçmiş
ŷ_t   = Σ w_i·x_(t-i) / Σ w_i
mae_t = SMA(|x - ŷ|, n)
üst/alt = ŷ_t ± m·mae_t
z_t   = (close_t - ŷ_t) / max(mae_t, ε)
eğim  = (ŷ_t - ŷ_(t-3)) / ATR_t
```
Gauss ve rasyonel kuadratik seçilebilir. Tüm seriyi iki yönlü yumuşatan (repaint eden) sürüm sinyalde **yasak**.

### 3.2 NX-TRAIL (uyarlanabilir UT Bot + SuperTrend)
```
vp     = pct(ATR/close, 200)
a      = a_min + (a_max - a_min)·vp               // oynaklıkta genişler
nLoss  = a·ATR(c)
eğer src > T[-1] ve src[-1] > T[-1]:  T = max(T[-1], src - nLoss)
yoksa src < T[-1] ve src[-1] < T[-1]: T = min(T[-1], src + nLoss)
yoksa src > T[-1]:                    T = src - nLoss
aksi halde:                           T = src + nLoss
```
SuperTrend katsayısı: `1.0–5.0` aralığındaki adayların yalnız geçmiş performansını k-means (3 küme, sabit tohum) ile grupla, en iyi kümenin ortalamasını kullan.
Trend skoru: `NX-TRAIL yönü, SuperTrend yönü, kernel eğimi, Kaufman Efficiency Ratio` → `[-100, +100]`.

### 3.3 NX-REGIME
Girdiler: ADX, Choppiness, Efficiency Ratio, Bollinger genişliği yüzdeliği, gerçekleşen oynaklık yüzdeliği.
Çıktı: `TREND_YUKARI | TREND_AŞAĞI | YATAY | SIKIŞMA | KAPİTÜLASYON/ÖFORİ`. Histerezis kullan (rejim en az 3 mum teyitle değişir).

### 3.4 NX-MOM
`osc = medyan(pct(RSI), pct(WT1), pct(StochRSI_K), pct(Fisher))`
Uyumsuzluk: yalnız teyitli fiyat pivotu ile osc pivotu arasında; normal ve gizli ayrı; şiddet = ATR normalize fiyat farkı × osc farkı.

### 3.5 NX-FLOW
```
delta   = 2·takerBuyBase - volume
CVD     = Σ delta  (pencere/oturum çapalı)
rvol    = volume / SMA(volume, 20)
emilim  = rvol yüksek ∧ |close-open|/ATR düşük ∧ |delta|/volume yüksek
```
CVD-fiyat uyumsuzluğu, hacim klimaksı, swing çapalı AVWAP ±1σ/2σ/3σ.

### 3.6 NX-POS (vadeli pozisyonlanma)
Funding z-skoru; `ΔOI` + fiyat yönü dörtlüsü (yeni long, yeni short, long kapanışı, short kapanışı); OI süpürülmesi; likidasyon yoğunluğu; long/short oranı aşırılığı; basis.

### 3.7 NX-STRUCT
Teyitli swing, BOS/CHoCH, **likidite süpürmesi + geri kazanım** (fitil önceki dip/tepeyi aşar, kapanış içeride), FVG, order block, HVN/POC, AutoFib. Seviye yakınlığı ATR cinsinden; üst üste binen seviyeler tek kümedir.

### 3.8 NX-REV — Tepe/Dip Motoru (ana indikatör)
İki aşamalıdır. Dip için (tepe simetriktir, parametreleri **ayrı** optimize edilir):
```
S_uzama = clip((-z - z0) / (z1 - z0))
S_mom   = 0.6·clip((q - osc)/q) + 0.4·uyumsuzlukŞiddeti
S_akış  = max(klimaks, emilim, cvdUyumsuzluk)
S_poz   = funding/OI/likidasyon aşırılığı (0–1)
S_yapı  = süpürme ve seviye kümesi (0–1)
REV     = 100·Σ(w_k·S_k) / Σ(w_k mevcut)
```
- Başlangıç değerleri (optimize edilecek): `z0=1.0, z1=2.5, q=0.25, θ1=60`; `w`: uzama .25, momentum .25, akış .20, pozisyon .15, yapı .15.
- **KURULUM:** `REV >= θ1` ve en az **3 farklı aile** `>= 0.5`.
- **TETİK** (kurulumdan sonraki `K` mum içinde, kapanışla, en az biri): alt zarfa geri dönüş; süpürülen seviyenin geri kazanımı; CHoCH; NX-TRAIL dönüşü.
- Tetik yoksa kurulum düşer. Yalnız aşırı satım **asla** AL değildir.
- Güçlü karşı trendde ek olarak `S_yapı >= 0.5` ve `S_akış >= 0.5` şart.
- Grafik: `○ Kurulum`, `▲ Onaylı Dip`, `▼ Onaylı Tepe`; ipucunda aile puanları.

### 3.9 NX-CONT — Trend Devam Motoru
Trend rejiminde, trend yönünde: AVWAP/kernel/Fib 0.5–0.618 geri çekilmesi + momentum yeniden dönüşü + akış teyidi.

### 3.10 NX-ANALOG (opsiyonel)
Lorentzian mesafe `d = Σ ln(1 + |a_j - b_j|)` ile k-NN (özellikler: RSI, WT, CCI, ADX). Komşu etiketleri karar anında **tamamlanmış** olmalı (purge). Tek başına sinyal üretmez; §6'ya özelliktir. Özgün kod yaz; üçüncü taraf betik kopyalanacaksa lisansına uy.

### 3.11 Zaman dilimine duyarlılık
Parametreler her TF için ayrı profil olur (başlangıç değerleri; optimize edilecek):

| TF | Üst teyit | ATR | Kernel h / L | Pivot k | Tetik K | Zaman stopu |
|---|---|---|---|---|---|---|
| 5m | 1h | 10 | 8 / 120 | 3 | 4 | 36 mum |
| 15m | 1h, 4h | 10 | 8 / 150 | 3 | 4 | 32 |
| 1h | 4h, 1d | 14 | 8 / 200 | 4 | 4 | 36 |
| 4h | 1d | 14 | 8 / 200 | 4 | 3 | 30 |
| 1d | 1w | 14 | 6 / 150 | 3 | 3 | 20 |

---

## 4. FAZ 3 — İŞLEM PLANI

- Giriş: sinyal mumundan **sonraki mumun açılışı**.
- Stop: süpürme/swing dışı `+0.3 ATR`; mesafe `0.8–2.5 ATR` dışındaysa işlem yok.
- Varsayılan: `TP1 = 1.0R` (%50) → stop = giriş + tüm maliyetler; kalan `TP2 = 2.2R` veya Chandelier takip; zaman stopu.
- TP1 öncesinde yapısal engel `< 1R` ise işlem yok.
- Aynı mumda stop ve hedef: alt zaman dilimi verisiyle sırayı çöz; veri yoksa **stop** say.
- Portföy riski: işlem başına %0.5–1.5 (ayarlanabilir), toplam açık risk ve korele pozisyon sınırı, günlük kayıp kesicisi.

---

## 5. FAZ 4 — MAKRO REJİM MOTORU

Beş alt skor, her biri `[-1, +1]`, nedensel z-skorlarıyla (`tanh(z/2)`):

| Alt skor | Bileşenler | Başlangıç ağırlığı |
|---|---|---|
| Likidite | Net likidite 4h/13h (hafta) değişimi, stablecoin arzı 7g/30g | 0.30 |
| Faiz & dolar | Reel faiz, 2Y, geniş dolar / DXY değişimi (ters işaret) | 0.20 |
| Risk iştahı | VIX, HY spread (ters), Nasdaq trendi | 0.20 |
| Kripto rotasyonu | BTC.D, USDT.D, OTHERS.D, ETH/BTC | 0.20 |
| Duygu & akış | DVOL, Korku-Açgözlülük, ETF akışı, Coinbase primi | 0.10 |

- `Makro = 100·Σ(w·s)/Σ(w mevcut)`; kapsama < %60 ise `YETERSİZ VERİ`.
- Altcoin, BTC ve ETH için ayrı etki; altcoinde BTC rejimi ve BTC'ye beta de hesaba katılır.
- Etki sınırlıdır: ters yönlü sinyalde eşik en çok `+10` puan, risk çarpanı en az `0.5`. Yalnız önceden tanımlı kriz koşulunda veto; nedeni yazılır. Dip tepkisi sinyallerinde aşırı korku tek başına veto değildir.
- Olay penceresi: yüksek etkili açıklamadan önce/sonra yeni giriş engeli (ayarlanabilir).
- **Ablasyon zorunlu:** makrosuz ve makrolu sonuçlar yan yana. OOS beklentiyi iyileştirmeyen alt skorun ağırlığı 0 olur.
- 1D/1W/1M yön teşhisi aynı motoru ilgili kapanmış mumlarla çalıştırır; çelişki açıkça gösterilir.
- Makro ekranı: skor geçmişi, alt skor katkı çubukları, her kartta kaynak + veri yaşı, getiri korelasyon ısı haritası, gecikmeli (lead-lag) korelasyon, olay takvimi.

---

## 6. FAZ 5 — SİNYAL KALİTESİ VE OLASILIK (META-ETİKETLEME)

1. NX-REV / NX-CONT aday ve yönü üretir.
2. Her aday üçlü bariyerle etiketlenir (§4 işlem planı; sonuç = net PnL > 0).
3. L2 düzenlileştirmeli lojistik regresyon (TypeScript, sabit tohum) adayın kazanma olasılığını `p` tahmin eder. Özellikler: aile skorları, rejim, makro alt skorları, TF uyumu, ATR yüzdeliği, seviye uzaklığı, oturum saati. En fazla ~15 özellik; olay sayısı özellik sayısının en az 20 katı.
4. Olasılığı yalnız eğitim dışı tahminlerle Platt veya isotonic kalibre et; Brier skoru ve güvenilirlik diyagramı göster.
5. Sinyal koşulu: `p >= p_eşik` **ve** `EV = p·ortKazançR - (1-p)·ortKayıpR >= 0.15R` (R değerleri maliyet sonrası).
6. Sınıflar: `A` (kilitli eşik üstü), `B` (izle), `BEKLE`. Sinyal kartı: `p`, güven aralığı, benzer geçmiş işlem sayısı, EV, destekleyen ve karşıt 3'er neden, geçersizlik seviyesi.
7. "6 teyit · 7 çelişki" yerine aile bazlı katkı grafiği.

---

## 7. FAZ 6 — BACKTEST VE KALİBRASYON

### 7.1 Kazanma tanımı ve %70 hedefi
- Kazanç = işlemin **tamamı** komisyon, kayma ve funding sonrası `net PnL > 0`.
- Rapor her zaman şunları birlikte gösterir: kazanma oranı, %95 Wilson alt sınırı, başabaş oranı, **rastgele giriş kıyası** (aynı sembol, rejim, yön sayısı ve çıkış planıyla ≥1000 tekrar), beklenti, PF, DD.
- Basit sürüklenmesiz, maliyetsiz tek hedefli modelde rastgele kazanma oranı `SL/(TP+SL)`'dir; `TP=0.5R, SL=1R` tek başına yaklaşık %67 verir. Bu yüzden hedefi küçültüp stopu büyüterek %70 elde etmek **yasaktır**: `TP1 >= 1.0R`, `stop <= 2.5 ATR` sabit alt/üst sınırlardır, optimizatör aşamaz.
- Maliyetli başabaş: `p* = (L + c)/(W + L)` (W, L, c: R cinsinden kazanç, kayıp, maliyet).

### 7.2 Kabul kapıları (yalnız OOS, A sınıfı)
| Ölçüt | Kapı |
|---|---|
| Kazanma oranı | **>= %70** |
| Wilson %95 alt sınırı | >= %62 |
| İşlem sayısı (TF havuzu) | >= 200 |
| Rastgele kıyasa üstünlük | >= 10 puan |
| Net beklenti | >= +0.20R |
| Profit factor | >= 1.6 |
| Max DD (%1 risk) | <= %15 |
| Walk-forward pencereleri | >= %70'i pozitif |
| IS–OOS kazanma farkı | <= 8 puan |
| Maliyet 2 katında beklenti | > 0 |
| Parametre ±%15 oynatma | beklenti pozitif kalır |
| Tek sembolün kâr payı | <= %25 |
| PBO (CSCV) | < 0.2 |
| Deflated Sharpe olasılığı | >= 0.95 |

Bu kapılar **hedeftir, garanti değildir**. Geçilemezse büyük kırmızı `HEDEF SAĞLANMADI` rozeti, geçilemeyen ölçütler, ulaşılan en iyi dürüst sonuç ve kazanma-oranı / işlem-sayısı eğrisi gösterilir; ayar kilitlenmez, sinyaller `DENEYSEL` etiketlenir.

### 7.3 Protokol
- Veri: mümkünse 15m/1h için >= 3 yıl, 4h/1d için tüm geçmiş. 1000 mum sınırını kaldır.
- Evren: >= 30 likit sembol, **tarih bazlı** likidite filtresi (bugünün popülerleriyle geçmişi test etme); delist olanlar mümkünse dahil, değilse sağkalım yanlılığı uyarısı. "Rastgele 20 token" yerine sabit tohumlu, kayıtlı evren.
- Maliyet: taraf başına komisyon (ayarlanabilir; varsayılan taker %0.05), likiditeye göre kayma, gerçek funding.
- Walk-forward: eğitim → doğrulama → test, zamanda ileri; bariyer süresi kadar **purge** + **embargo**; tüm semboller aynı tarih sınırıyla bölünür.
- Son 6 ay **kilitli holdout**: yalnız son adayda bir kez açılır; sonuca göre tekrar ayar yapılırsa holdout "kirlendi" olarak kaydedilir.
- Optimizasyon: önce kaba rastgele arama, sonra dar arama; serbest parametre <= 12; tüm denemeler kaydedilir. Amaç: `alt-sınır beklenti × sqrt(n) − DD cezası − kararsızlık cezası`. Kapılar kısıttır. Tek tepe yerine kararlı plato seç.
- Sağlamlık: blok bootstrap Monte Carlo (>= 2000), rejim/yıl/sembol/yön kırılımı, aile bazlı ablasyon; katkısı olmayan bileşeni çıkar.
- Hesaplar Web Worker / sunucuda; ilerleme çubuğu, iptal, tekrarlanabilirlik için `dataHash + paramsHash + seed + engineVersion`.
- Canlı doğrulama: değiştirilemez sinyal defteri; her ayar için en az 50 kapanmış canlı işlem. Canlı sonuç beklenen aralığın altına inerse ayar otomatik `DENEYSEL`e düşer.

---

## 8. FAZ 7 — ARAYÜZ (premium, sade, profesyonel)

- **Kalibrasyon:** kapı kontrol listesi; IS / OOS / Holdout / Canlı sütunları; walk-forward zaman çizelgesi; sermaye ve DD eğrisi; olasılık güvenilirlik diyagramı; parametre ısı haritası; aile katkısı; CSV/JSON dışa aktarım. Elle ağırlık değiştirilince "doğrulanmamış" uyarısı.
- **Grafik:** hazır görünümler `Sade · Tepe/Dip · Trend · Akış`; varsayılanda en çok 4 fiyat katmanı; etiket çakışmasını önle; alt panelde NX-REV (0–100, iki yönlü) ve NX-FLOW.
- **Tarayıcı:** `p`, EV, sınıf, rejim, veri yaşı, tetiklenmeyi bekleyen kurulumlar.
- Açık/koyu tema, 1366 px ve mobil uyum, klavye erişimi, yükleniyor/boş/hata durumları, renge ek olarak ikon/metin.
- Sabit uyarı: "Yatırım tavsiyesi değildir. Geçmiş performans geleceği garanti etmez."

---

## 9. MİMARİ VE TESTLER

```
src/engine/{indicators,composite,regime,macro,signal,risk}
src/backtest/{simulator,walkforward,optimizer,statistics,workers}
src/data/{adapters,cache,quality}
server/{proxy,jobs,storage}
src/ui/...
```
- Kalıcı depo: Firestore veya benzeri; geçici önbellek: IndexedDB. Arka planda sürekli toplama AI Studio ortamında garanti edilemiyorsa bunu söyle, zamanlanmış harici iş öner ve boşlukları işaretle.

Zorunlu testler:
1. **Nedensellik:** veri `t`'de kesildiğinde `<= t` tüm sinyaller tam veriyle birebir aynı (her TF, >= 500 kesim).
2. **Eşlik:** grafik, tarayıcı, backtest, canlı motor aynı girdide aynı çıktı.
3. İndikatörler: elle hesaplanmış referanslar + TradingView'den kullanıcının dışa aktardığı CSV ile tolerans karşılaştırması (aynı borsa, sembol, TF).
4. Simülatör: boşluklu açılış, aynı mum SL/TP, kısmi çıkış, funding, maliyet.
5. İstatistik: bilinen örnekler (140/200 için Wilson %95 alt sınır ≈ %63.3).
6. Negatif kontrol: karıştırılmış getiriler ve rastgele sinyalde sistem "üstünlük yok" demeli.

---

## 10. FAZ RAPORU FORMATI (her faz sonunda zorunlu)

1. Değişen / eklenen dosyalar
2. Çalıştırılan testler ve gerçek sonuçları (çalıştıramadığını "çalıştırılmadı" diye yaz)
3. Gerçek veriyle ölçülen sayılar (`n`, tarih aralığı, maliyet varsayımı)
4. Tamamlanmayanlar, varsayımlar, veri kısıtları
5. Sonraki faz

**Faz sırası:** FAZ 0 (§1) → FAZ 1 (§2) → FAZ 2 (§3) → FAZ 3 (§4) → FAZ 2B (§11) → **FAZ 6a** (§7.1, §7.3: simülatör ve temel ölçüm) → FAZ 4 (§5) → FAZ 5 (§6) → **FAZ 6b** (§7.2: kalibrasyon ve kapılar) → FAZ 7 (§8). §9 testleri ilgili fazla birlikte yazılır.

Şimdi mevcut kodu denetle, bulgularını listele ve **yalnız FAZ 0'ı** uygula.

---

## 11. FAZ 2B — ERKEN UYARI, TUZAK FİLTRESİ VE TEK KARAR ETİKETİ

**Sıra:** FAZ 3 (§4) tamamlandıktan sonra, FAZ 6a'dan önce uygulanır; ölçümü FAZ 6a/6b içinde yapılır.
**Amaç:** büyük mum kapandıktan sonra kovalamak yerine hazırlığı önceden göstermek; sahte yükseliş/düşüş ve yatay piyasada işlemi engellemek. Büyük mumun geleceği **bilinemez**; sistem olasılık ve geçersizlik seviyesi verir. Aşağıdaki sayılar başlangıç değeridir, OOS ile optimize edilir.

### 11.1 Tek durum makinesi (long; short simetrik)
Grafikte aynı anda **tek** ana etiket bulunur. UT Bot, SuperTrend ve diğerleri girdi olur; ham AL/SAT okları varsayılanda gizlidir.

| Durum | Koşul | Eylem |
|---|---|---|
| `BEKLE` | Kurulum yok | İşlem yok |
| `HAZIRLIK ↑` | ERKEN >= 55 | İzle; tetik ve iptal seviyesi çiz |
| `DİPTE TOPARLANIYOR` | NX-REV kurulumu + yeni dip yapamama + akış dönüşü | Alarm; henüz AL değil |
| `ERKEN AL` | Alt TF tetiği + ERKEN >= 65 + TUZAK < 40 + kovalama yok | Planlanan pozisyonun %30'u |
| `ONAYLI AL` | Ana TF kapanış tetiği veya başarılı yeniden test + TUZAK < 40 | Kalan %70 (toplam risk sabit) |
| `KOVALAMA YOK` | Hareket uzamış (11.4) | Piyasadan giriş yasak; yeniden test bekle |
| `TUZAK RİSKİ` | TUZAK >= 60 | Giriş engeli; nedenleri yaz |
| `İPTAL` | Geçersizlik seviyesi aşıldı veya süre doldu | Erken pozisyondan çık |

Üst durumlar öncelik sırası: `İPTAL > TUZAK RİSKİ > KOVALAMA YOK > ONAYLI > ERKEN > TOPARLANIYOR > HAZIRLIK > BEKLE`.

### 11.2 ERKEN skoru (büyük mumdan önceki izler, 0–100)
| İz | Tanım (nedensel) | Ağırlık |
|---|---|---|
| Sıkışma | BB genişliği yüzdeliği < 0.20 veya BB, Keltner içinde | 15 |
| Gizli birikim | Fiyat yatay/aşağı iken CVD eğimi yukarı | 20 |
| Emilim | Yüksek satış deltası, fiyat ilerlemiyor | 15 |
| Süpürme + geri kazanım | Önceki dip fitille alınmış, kapanış üstünde | 20 |
| Mikro yapı | Alt TF'de yükselen dip + CHoCH | 20 |
| Pozisyonlanma | Fiyat tutunurken short birikimi (OI artışı, negatifleşen funding); yalnız veri varsa | 10 |

Sıkışma tek başına **yön vermez**; yön en az iki yönlü izden gelir. Emir defteri dengesizliği sahte emirlere açıktır: yalnız canlı ve ek bilgi, skora girmez.

### 11.3 TUZAK skoru ("iki yeşil mum, sonra sert düşüş"; düşüşte tersi)
| Belirti | Tanım | Puan |
|---|---|---|
| Üst TF ters | 1h ve 4h kapanmış trend karşı yönde | 20 |
| Dirence koşu | Direnç/AVWAP/Fib kümesine uzaklık < 0.5 ATR | 15 |
| Zayıf hacim | Yükselen mumlarda RVOL < 1 veya azalan hacim | 15 |
| Delta uyumsuzluğu | Fiyat yükselirken CVD teyit etmiyor | 20 |
| Kısa kapatma | Fiyat yukarı, OI belirgin aşağı | 10 |
| Fitil reddi | Üst fitil / mum boyu > 0.5 | 10 |
| Zayıf geri alma | Yükseliş önceki düşüş dalgasının < %50'si | 10 |

Veri olmayan satır çıkarılır, skor yeniden normalize edilir.

**İki yeşil mum kuralı:** ardışık yeşil mum tek başına hiçbir puan veya AL üretmez.
**Kırılım kuralı:** seviye üstünde kapanış + RVOL >= 1.5 + pozitif delta; ardından seviye `K` mum içinde kaybedilirse `SAHTE KIRILIM` yaz ve iptal et. Başarısız kırılım, ters yön için NX-REV girdisidir.

### 11.4 Kovalama yasağı
Şunlardan biri varsa `KOVALAMA YOK`:
- sinyal mumu boyu > 1.8 ATR,
- fiyatın geçersizlik seviyesine uzaklığı > 1.5 ATR,
- NX-KERNEL `|z| > 2` (hareket yönünde),
- TP1 öncesi engel < 1R.

Bu durumda kırılan seviye / AVWAP / mumun %50'si bölgesine **bekleyen yeniden test** planı ver; `K` mumda gelmezse iptal. Backtest dolmayan emirleri de "kaçan işlem" olarak sayar.

### 11.5 Yatay ve testere piyasa
- `CHOP > 61.8` ve `Efficiency Ratio < 0.25` → rejim `YATAY`.
- Aralığın orta %60'ında sinyal yok.
- Yalnız aralık kenarında süpürme + geri kazanım ile işlem; hedef aralık ortası/karşı kenar. `TP1 >= 1R` sağlanmıyorsa işlem yok.
- Aynı bölgede 2 ardışık stop → o sembol/TF için `M` mum soğuma. Yön, histerezis olmadan değiştirilemez.

### 11.6 15m ve 30m için çoklu zaman dilimi
| İşlem TF | Yön filtresi (kapanmış) | Erken tetik (kapanmış) |
|---|---|---|
| 15m | 1h + 4h | 3m / 5m |
| 30m | 1h + 4h | 5m |

- Karar yalnız **kapanmış** mumlarla: erkenlik, kapanmamış mumdan değil alt zaman diliminden gelir.
- Oluşan mum için soluk `oluşuyor` göstergesi olabilir; alarm, defter ve istatistiğe girmez.
- BTC süpürme/sert ters hareket riskindeyse altcoin AL eşiği yükselir.
- Olay penceresi ve funding saati çevresi filtrelenebilir (ablasyonla doğrula).

### 11.7 Kart örneği (değerler motordan gelir)
`DURUM · tetik seviyesi · iptal seviyesi · ERKEN skoru · TUZAK skoru · destekleyen 3 / karşıt 3 neden · geçerlilik (kalan mum)`

### 11.8 Ölçüm ve kabul (OOS, UT Bot ve SuperTrend ile aynı plan ve maliyetle kıyas)
- **Büyük hareket:** `K` mumda >= 2 ATR yönlü ilerleme (etiket yalnız değerlendirmede kullanılır).
- Raporla: öncülük süresi (mum), yakalanan büyük hareket oranı, boşa çıkan erken uyarı oranı, ortalama ters gidiş (MAE, R), geç giriş oranı, tuzak filtresinin elediği kayıp **ve** kazanç sayısı, işlem sayısı.
- ERKEN AL ve ONAYLI AL ayrı ölçülür; §7.2 kapıları her biri için ayrı uygulanır.
- Erken giriş OOS beklentiyi düşürüyorsa yalnız alarm olarak kalır, işlem sinyali olmaz.
- TUZAK ve ERKEN ağırlıkları ablasyonla sınanır; fayda sağlamayan satır silinir.
- Görsel örnek seçerek doğrulama yok; kaçırılan ve yanlış örnekler de listelenir.
