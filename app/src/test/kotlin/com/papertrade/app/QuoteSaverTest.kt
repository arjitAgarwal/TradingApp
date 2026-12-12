package com.papertrade.app

import com.papertrade.app.data.market.MarketQuote
import com.papertrade.app.data.repo.CACHE_EVERY_MS
import com.papertrade.app.data.repo.QuoteSaver
import com.papertrade.core.QuoteSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class QuoteSaverTest {
    private fun q(symbol: String, ltp: String, sec: Long) = MarketQuote(symbol, BigDecimal(ltp), timestamp = Instant.ofEpochSecond(sec), source = QuoteSource.LIVE)

    @Test fun `prices are saved every 10 seconds, the newest per symbol, in one batch`() = runTest {
        val saved = mutableListOf<List<MarketQuote>>()
        val saver = QuoteSaver { saved += it }
        val job = launch { saver.run(CACHE_EVERY_MS) }
        saver.offer(q("NSE:NIFTY50-INDEX", "25700", 1)); saver.offer(q("NSE:NIFTY50-INDEX", "25701.5", 2)); saver.offer(q("BSE:SENSEX-INDEX", "83640", 2))
        advanceTimeBy(CACHE_EVERY_MS - 1); runCurrent()
        assertEquals("nothing is written between saves", 0, saved.size)
        advanceTimeBy(1); runCurrent()
        assertEquals(1, saved.size)
        assertEquals(mapOf("NSE:NIFTY50-INDEX" to BigDecimal("25701.5"), "BSE:SENSEX-INDEX" to BigDecimal("83640")), saved[0].associate { it.symbol to it.ltp })
        advanceTimeBy(CACHE_EVERY_MS); runCurrent()
        assertEquals("no new prices, no write", 1, saved.size)
        saver.offer(q("NSE:NIFTY50-INDEX", "25690", 15))
        advanceTimeBy(CACHE_EVERY_MS); runCurrent()
        assertEquals(listOf(BigDecimal("25690")), saved[1].map { it.ltp })
        job.cancel()
    }

    @Test fun `flush saves at once and leaves nothing behind`() = runTest {
        val saved = mutableListOf<List<MarketQuote>>()
        val saver = QuoteSaver { saved += it }
        saver.flush(); assertEquals(0, saved.size)
        saver.offer(q("NSE:SBIN-EQ", "812.4", 1)); saver.flush(); saver.flush()
        assertEquals(listOf(listOf("NSE:SBIN-EQ")), saved.map { b -> b.map { it.symbol } })
    }
}
