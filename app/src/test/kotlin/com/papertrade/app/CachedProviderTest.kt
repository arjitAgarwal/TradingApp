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
        // Never read while up: still fails.
        assertTrue(p.optionChain(Underlying.SENSEX, null, 5).isFailure)
        assertTrue(p.candles("NSE:NIFTY50-INDEX", CandleInterval.D1).isFailure)
    }
}
