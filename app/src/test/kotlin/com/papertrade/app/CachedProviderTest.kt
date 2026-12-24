package com.papertrade.app

import com.papertrade.app.data.market.*
import com.papertrade.core.QuoteSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

/** A failed read returns the last saved copy (quotes marked CACHED); a read never made successfully still fails. */
class CachedProviderTest {
    private class Flaky(private val demo: MarketDataProvider = DemoProvider()) : MarketDataProvider by demo {
        var down = false
        private fun <T> gate(r: Result<T>) = if (down) Result.failure(ProviderException("FYERS credentials not configured", ProviderException.Kind.NOT_CONFIGURED)) else r
        override suspend fun optionChain(underlying: Underlying, expiry: java.time.LocalDate?, strikesEachSide: Int) = gate(demo.optionChain(underlying, expiry, strikesEachSide))
        override suspend fun candles(symbol: String, interval: CandleInterval, lookbackDays: Long) = gate(demo.candles(symbol, interval, lookbackDays))
        override suspend fun futures(underlying: Underlying) = gate(demo.futures(underlying))
    }

    @Test fun failedReadsReturnTheLastSavedCopy() = runBlocking {
        val live = Flaky(); val p = CachedProvider(live, Files.createTempDirectory("mc").toFile())
        val chain = p.optionChain(Underlying.NIFTY, null, 5).getOrThrow()
        val candles = p.candles("NSE:NIFTY50-INDEX", CandleInterval.M5).getOrThrow()
        val futs = p.futures(Underlying.NIFTY).getOrThrow()
        live.down = true
        val c2 = p.optionChain(Underlying.NIFTY, null, 5).getOrThrow()
        assertEquals(chain.rows.map { it.strike }, c2.rows.map { it.strike })
        assertEquals(chain.rows.first().call!!.quote.ltp, c2.rows.first().call!!.quote.ltp)
        assertEquals(chain.rows.first().call!!.info, c2.rows.first().call!!.info)
        assertEquals(QuoteSource.CACHED, c2.rows.first().call!!.quote.source)
        // The nearest-expiry read was also saved under its own date.
        assertEquals(chain.selectedExpiry, p.optionChain(Underlying.NIFTY, chain.selectedExpiry, 5).getOrThrow().selectedExpiry)
        assertEquals(candles, p.candles("NSE:NIFTY50-INDEX", CandleInterval.M5).getOrThrow())
        assertEquals(futs.map { it.info }, p.futures(Underlying.NIFTY).getOrThrow().map { it.info })
        // Never read while up: still fails, except candles, which fall back to the saved 5-minute ones grouped into days.
        assertTrue(p.optionChain(Underlying.SENSEX, null, 5).isFailure)
        val days = p.candles("NSE:NIFTY50-INDEX", CandleInterval.D1).getOrThrow()
        assertEquals(regroup(candles, CandleInterval.D1), days)
        assertEquals(candles.last().close, days.last().close)
        assertTrue(p.candles("BSE:SENSEX-INDEX", CandleInterval.D1).isFailure)
    }

    @Test fun aChartIsNeverEmptyWhileAPriceIsSaved() = runBlocking {
        val live = Flaky().apply { down = true }
        val q = MarketQuote("NSE:NIFTY50-INDEX", java.math.BigDecimal("25728.55"), open = java.math.BigDecimal("25709.60"), high = java.math.BigDecimal("25819.60"),
            low = java.math.BigDecimal("25543.30"), timestamp = java.time.Instant.parse("2026-12-19T10:00:00Z"), source = QuoteSource.CACHED)
        val p = CachedProvider(live, Files.createTempDirectory("mc").toFile()) { s -> q.takeIf { s == q.symbol } }
        val c = p.candles(q.symbol, CandleInterval.D1).getOrThrow().single()
        assertEquals(listOf(q.open, q.high, q.low, q.ltp), listOf(c.open, c.high, c.low, c.close))
        assertEquals(java.time.Instant.parse("2026-12-18T18:30:00Z"), c.time) // 19 Dec, midnight IST
        assertEquals(q.ltp, p.candles(q.symbol, CandleInterval.M5).getOrThrow().single().high)
    }

    @Test fun savedCandlesArePickedByInterval() {
        fun c(t: String, o: Int, h: Int, l: Int, cl: Int) = Candle(java.time.Instant.parse(t), o.toBigDecimal(), h.toBigDecimal(), l.toBigDecimal(), cl.toBigDecimal(), 10)
        // 09:15, 09:20 and 10:15 IST five-minute candles: the first two make the 09:15 hour, the third the 10:15 one.
        val m5 = listOf(c("2026-12-21T03:45:00Z", 100, 105, 99, 104), c("2026-12-21T03:50:00Z", 104, 110, 103, 108), c("2026-12-21T04:45:00Z", 108, 109, 101, 102))
        val d1 = listOf(c("2026-12-20T18:30:00Z", 90, 120, 80, 102))
        val h = pickCandles(listOf(CandleInterval.M5 to m5, CandleInterval.D1 to d1), CandleInterval.H1)!!
        assertEquals(listOf(java.time.Instant.parse("2026-12-21T03:45:00Z"), java.time.Instant.parse("2026-12-21T04:45:00Z")), h.map { it.time })
        assertEquals(listOf(100, 110, 99, 108, 20), h[0].let { listOf(it.open.toInt(), it.high.toInt(), it.low.toInt(), it.close.toInt(), it.volume.toInt()) })
        // The same interval wins; with only coarser candles saved, those are shown as they are.
        assertEquals(d1, pickCandles(listOf(CandleInterval.M5 to m5, CandleInterval.D1 to d1), CandleInterval.D1))
        assertEquals(d1, pickCandles(listOf(CandleInterval.D1 to d1), CandleInterval.M1))
        assertNull(pickCandles(emptyList(), CandleInterval.D1))
    }
}
