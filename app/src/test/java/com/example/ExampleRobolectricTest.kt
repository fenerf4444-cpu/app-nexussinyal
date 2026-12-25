package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.model.Candle
import com.example.model.ExchangeVenue
import com.example.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("Nexus QE", appName)
  }

  @Test
  fun dataFlowFixes_orderBookMultiplier_asymmetricRows_and_candleNormalization() {
    // Asymmetric depth: 3 bid rows, 1 ask row, OKX ctVal = 0.01
    val bids = org.json.JSONArray("""[["100.0","50","0","2"],["99.5","20","0","1"],["99.0","10","0","1"]]""")
    val asks = org.json.JSONArray("""[["100.5","40","0","1"]]""")
    val ob = com.example.data.BinanceFuturesApi.parseOrderBook(
      symbol = "BTCUSDT",
      bidsArr = bids,
      asksArr = asks,
      seqId = 77L,
      sequenceHealthy = true,
      nowMs = 1_700_000_000_000L,
      venue = ExchangeVenue.OKX,
      qtyMultiplier = 0.01
    )
    assertNotNull(ob)
    // Bid USD = (100*0.5) + (99.5*0.2) + (99*0.1) = 50 + 19.9 + 9.9 = 79.8
    assertEquals(79.8, ob!!.depthBidUsd, 1e-4)
    // Ask USD = 100.5 * 0.4 = 40.2
    assertEquals(40.2, ob.depthAskUsd, 1e-4)
    assertEquals(ExchangeVenue.OKX, ob.venue)

    // normalizeCandles drops invalid high<low and NaN/zero candles, deduplicates & sorts
    val messy = listOf(
      Candle(1700003600L, 100.0, 102.0, 99.0, 101.0, 5.0, isClosed = true),
      Candle(1700000000L, 98.0, 99.0, 97.0, 98.5, 4.0, isClosed = true),
      Candle(1700007200L, 100.0, 95.0, 105.0, 100.0, 3.0, isClosed = true), // invalid high < low
      Candle(1700010800L, Double.NaN, 101.0, 99.0, 100.0, 1.0, isClosed = true) // NaN
    )
    val clean = com.example.data.BinanceFuturesApi.normalizeCandles(messy, Timeframe.H1)
    assertEquals(2, clean.size)
    assertTrue(clean[0].time < clean[1].time)

    // Venue ID mappings & cooldown tracking
    assertEquals("BTC-USDT-SWAP", com.example.data.MultiVenueApi.toOkxSwapInstId("btcusdt"))
    assertEquals("BTC_USDT", com.example.data.MultiVenueApi.toGateContract("btcusdt"))
    com.example.data.MultiVenueApi.clearCooldowns()
    com.example.data.MultiVenueApi.markHostBlocked("fapi.binance.com", 451)
    assertTrue(com.example.data.MultiVenueApi.isHostCoolingDown("fapi.binance.com"))
    com.example.data.MultiVenueApi.clearCooldowns()
    assertFalse(com.example.data.MultiVenueApi.isHostCoolingDown("fapi.binance.com"))
  }
}
