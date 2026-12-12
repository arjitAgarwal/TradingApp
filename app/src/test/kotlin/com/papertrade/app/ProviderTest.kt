package com.papertrade.app

import com.papertrade.app.data.market.*
import com.papertrade.core.QuoteSource
import com.papertrade.core.Segment
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

/** NOT yet executed: the :app module needs the Android Gradle Plugin to compile (see README "Verification status"). */
class ProviderTest {
    private val fixed = Instant.parse("2026-10-16T05:00:00Z")
    private val demo = DemoProvider(clock = { fixed })

    @Test fun demoQuotesAreAlwaysLabelledDemo() = runBlocking {
        val q = demo.quotes(listOf("NSE:NIFTY50-INDEX", "BSE:SENSEX-INDEX")).getOrThrow()
        assertEquals(2, q.size); assertTrue(q.all { it.source == QuoteSource.DEMO })
        assertEquals(DataMode.DEMO, demo.mode); assertTrue(demo.displayName.contains("DEMO"))
    }
    @Test fun demoIsDeterministicForSameInstant() = runBlocking {
        assertEquals(demo.quotes(listOf("NSE:SBIN-EQ")).getOrThrow()[0].ltp, DemoProvider(clock = { fixed }).quotes(listOf("NSE:SBIN-EQ")).getOrThrow()[0].ltp)
    }
    @Test fun demoChainHasMetadataAndSymmetricStrikes() = runBlocking {
        val c = demo.optionChain(Underlying.NIFTY, null, 5).getOrThrow()
        assertEquals(11, c.rows.size); assertTrue(c.expiries.isNotEmpty())
        c.rows.forEach { r -> assertEquals(Segment.OPTION, r.call!!.info!!.segment); assertTrue(r.call!!.info!!.lotSize > 0) }
    }
    @Test fun demoExpiriesFollowEachIndexsWeekday() = runBlocking {
        // `fixed` is Friday 16 Oct 2026: NIFTY expires on Tuesdays, SENSEX on Thursdays.
        assertEquals(java.time.LocalDate.of(2026, 10, 20), demo.optionChain(Underlying.NIFTY, null, 1).getOrThrow().expiries.first())
        assertEquals(java.time.LocalDate.of(2026, 10, 22), demo.optionChain(Underlying.SENSEX, null, 1).getOrThrow().expiries.first())
        assertEquals(java.time.LocalDate.of(2026, 10, 20), demo.futures(Underlying.NIFTY).getOrThrow().first().info.expiry)
    }

    @Test fun fyersDailyLimitStopsFurtherRequestsUntilTomorrow() = runBlocking {
        var sent = 0
        val http = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            sent++
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(429).message("Too Many Requests")
                .body(okhttp3.ResponseBody.create(null, """{"code":-360,"message":"You've reached the Standard plan limit of 5,000 requests/day.","s":"error"}""")).build()
        }.build()
        var now = fixed
        val creds = object : FyersCredentials { override suspend fun appId() = "APP"; override suspend fun accessToken() = "TOKEN" }
        val fyers = FyersProvider(creds, java.io.File("build/tmp"), http, clock = { now })
        val first = fyers.quotes(listOf("NSE:SBIN-EQ")).exceptionOrNull() as ProviderException
        assertEquals(ProviderException.Kind.RATE_LIMIT, first.kind); assertTrue(first.message!!.contains("daily limit"))
        now = fixed.plusSeconds(3600)
        assertEquals(ProviderException.Kind.RATE_LIMIT, (fyers.quotes(listOf("NSE:SBIN-EQ")).exceptionOrNull() as ProviderException).kind)
        assertEquals("blocked call must not reach FYERS", 1, sent)
        now = fixed.plusSeconds(86_400)
        fyers.quotes(listOf("NSE:SBIN-EQ"))
        assertEquals("next day it tries again", 2, sent)
    }

    @Test fun fyersFetchesThreeYearsOfDailyCandlesAYearAtATime() = runBlocking {
        val ranges = ArrayList<Pair<Long, Long>>()
        val http = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            val u = chain.request().url; val from = u.queryParameter("range_from")!!.toLong(); val to = u.queryParameter("range_to")!!.toLong(); ranges += from to to
            // one candle at each end of the piece, so neighbouring pieces share a day that must not be doubled
            val body = """{"s":"ok","candles":[[$from,1,2,0.5,1.5,10],[$to,1,2,0.5,1.5,10]]}"""
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK").body(okhttp3.ResponseBody.create(null, body)).build()
        }.build()
        val creds = object : FyersCredentials { override suspend fun appId() = "APP"; override suspend fun accessToken() = "TOKEN" }
        val candles = FyersProvider(creds, java.io.File("build/tmp"), http, clock = { fixed }).candles("NSE:SBIN-EQ", CandleInterval.D1, 1095).getOrThrow()
        assertEquals(3, ranges.size); assertTrue(ranges.all { (a, b) -> b - a <= 366L * 86400 })
        assertEquals(fixed.epochSecond - 1095L * 86400, ranges.first().first); assertEquals(fixed.epochSecond, ranges.last().second)
        assertEquals(4, candles.size); assertEquals(candles.sortedBy { it.time }, candles)
    }

    @Test fun demoCandlesCoverTheAskedSpan() = runBlocking {
        val c = demo.candles("NSE:SBIN-EQ", CandleInterval.D1, 1095).getOrThrow()
        assertTrue(c.size <= 400); assertTrue(java.time.Duration.between(c.first().time, c.last().time).toDays() >= 1090)
    }
}
