package com.papertrade.app

import com.papertrade.app.data.market.*
import com.papertrade.core.QuoteSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.zip.GZIPOutputStream

/** MCX commodities. Rows are copied from the real FYERS and Upstox instrument files (28 Dec 2026). */
class CommodityTest {
    private val now = Instant.parse("2026-12-28T13:00:00Z") // Monday 18:30 IST: NSE shut, MCX open

    private val fyersMcx = """
1120270119580377,CRUDEOIL 19 Jan 27 FUT,30,1,1.0,,0900-2355|1815-1915:,2026-12-25,1800383100,MCX:CRUDEOIL27JANFUT,11,20,580377,CRUDEOIL,294,-1.0,XX,1120000000294,1800383100,0,0.0
1120270219582828,CRUDEOIL 19 Feb 27 FUT,30,1,1.0,,0900-2355|1815-1915:,2026-12-25,1803061500,MCX:CRUDEOIL27FEBFUT,11,20,582828,CRUDEOIL,294,-1.0,XX,1120000000294,1803061500,0,0.0
1120270125581135,NATURALGAS 25 Jan 27 FUT,30,1,0.1,,0900-2355|1815-1915:,2026-12-25,1800901500,MCX:NATURALGAS27JANFUT,11,20,581135,NATURALGAS,401,-1.0,XX,1120000000401,1800901500,0,0.0
1120270223583829,NATURALGAS 23 Feb 27 FUT,30,1,0.1,,0900-2355|1815-1915:,2026-12-25,1803407100,MCX:NATURALGAS27FEBFUT,11,20,583829,NATURALGAS,401,-1.0,XX,1120000000401,1803407100,0,0.0
1120270115588647,CRUDEOIL 15 Jan 27 9150 CE,31,1,0.1,,0900-2355|1815-1915:,2026-12-25,1800037500,MCX:CRUDEOIL27JAN9150CE,11,20,588647,CRUDEOIL,580377,9150.0,CE,1120000000580377,1800037500,0,0.0
1120270115588648,CRUDEOIL 15 Jan 27 9150 PE,31,1,0.1,,0900-2355|1815-1915:,2026-12-25,1800037500,MCX:CRUDEOIL27JAN9150PE,11,20,588648,CRUDEOIL,580377,9150.0,PE,1120000000580377,1800037500,0,0.0
1120270115588656,CRUDEOIL 15 Jan 27 9100 CE,31,1,0.1,,0900-2355|1815-1915:,2026-12-25,1800037500,MCX:CRUDEOIL27JAN9100CE,11,20,588656,CRUDEOIL,580377,9100.0,CE,1120000000580377,1800037500,0,0.0
""".trim()
    // NATURALGAS FEB is left out: a contract whose lot size is unknown must not be offered.
    private val upstoxMcx = """[
{"segment":"MCX_FO","name":"CRUDE OIL","exchange":"MCX","expiry":1800383399000,"instrument_type":"FUT","underlying_symbol":"CRUDEOIL","instrument_key":"MCX_FO|580377","lot_size":100,"exchange_token":"580377","tick_size":100.0,"qty_multiplier":100.0},
{"segment":"MCX_FO","name":"CRUDE OIL","exchange":"MCX","expiry":1803061799000,"instrument_type":"FUT","underlying_symbol":"CRUDEOIL","instrument_key":"MCX_FO|582828","lot_size":100,"exchange_token":"582828","tick_size":100.0,"qty_multiplier":100.0},
{"segment":"MCX_FO","name":"NATURALGAS","exchange":"MCX","expiry":1800901799000,"instrument_type":"FUT","underlying_symbol":"NATURALGAS","instrument_key":"MCX_FO|581135","lot_size":1250,"exchange_token":"581135","tick_size":10.0,"qty_multiplier":1250.0},
{"segment":"MCX_FO","name":"ZINC","exchange":"MCX","expiry":1800901799000,"instrument_type":"FUT","underlying_symbol":"ZINC","instrument_key":"MCX_FO|1","lot_size":5,"exchange_token":"1","tick_size":5.0,"qty_multiplier":5000.0},
{"segment":"MCX_FO","name":"CRUDE OIL","exchange":"MCX","expiry":1800037799000,"instrument_type":"CE","underlying_symbol":"CRUDEOIL","instrument_key":"MCX_FO|588647","lot_size":100,"exchange_token":"588647","tick_size":10.0,"strike_price":9150.0,"qty_multiplier":100.0},
{"segment":"MCX_FO","name":"CRUDE OIL","exchange":"MCX","expiry":1800037799000,"instrument_type":"PE","underlying_symbol":"CRUDEOIL","instrument_key":"MCX_FO|588648","lot_size":100,"exchange_token":"588648","tick_size":10.0,"strike_price":9150.0,"qty_multiplier":100.0},
{"segment":"MCX_FO","name":"CRUDE OIL","exchange":"MCX","expiry":1800037799000,"instrument_type":"CE","underlying_symbol":"CRUDEOIL","instrument_key":"MCX_FO|588656","lot_size":100,"exchange_token":"588656","tick_size":10.0,"strike_price":9100.0,"qty_multiplier":100.0}]"""

    private fun gz(s: String) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(s.toByteArray()) } }.toByteArray()
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val u = chain.request().url
        val (code, body) = when {
            u.encodedPath.endsWith("MCX_COM.csv") -> 200 to fyersMcx.toByteArray()
            u.encodedPath.endsWith("MCX.json.gz") -> 200 to gz(upstoxMcx)
            u.encodedPath.endsWith("NSE_FO.csv") -> 200 to "".toByteArray()
            u.encodedPath.endsWith(".json.gz") -> 200 to gz("[]")
            u.encodedPath == "/data/quotes" -> 200 to u.queryParameter("symbols")!!.split(",").joinToString(",", """{"s":"ok","d":[""", "]}") {
                """{"n":"$it","s":"ok","v":{"lp":${if (it.endsWith("FUT")) 9110 else 200},"ch":1,"chp":0.1}}""" }.toByteArray()
            else -> 404 to ByteArray(0)
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x").body(body.toResponseBody(null)).build()
    }.build()
    private fun dir() = kotlin.io.path.createTempDirectory("mcx").toFile()
    private fun fyers() = FyersProvider(object : FyersCredentials { override suspend fun appId() = "A"; override suspend fun accessToken() = "T" }, dir(), http,
        clock = { now }, dataBase = "https://fyers.test/data", masterBase = "https://fyers.test/sym")

    @Test fun fyersLotsAreTheRealUnitsNotOne() = runBlocking {
        val f = fyers().commodityFutures().getOrThrow()
        assertEquals(listOf("MCX:CRUDEOIL27JANFUT" to 100, "MCX:CRUDEOIL27FEBFUT" to 100, "MCX:NATURALGAS27JANFUT" to 1250), f.map { it.symbol to it.lotSize })
        assertEquals(LocalDate.of(2027, 1, 19), f[0].expiry)
        assertEquals(2, fyers().searchFutures("crude oil").getOrThrow().size)
    }

    @Test fun chainIsPricedOffItsFutureAndLiveInTheEvening() = runBlocking {
        val p = fyers(); val c = p.commodityChain(Commodity.CRUDEOIL, null, 5).getOrThrow()
        assertEquals("MCX:CRUDEOIL27JANFUT", c.future!!.symbol); assertEquals(LocalDate.of(2027, 1, 15), c.selectedExpiry); assertEquals(QuoteSource.LIVE, c.source)
        assertEquals(listOf("9100", "9150"), c.rows.map { it.strike.toPlainString() }); assertNull(c.rows[0].put); assertEquals(100, c.rows[1].call!!.info!!.lotSize)
        assertEquals(listOf(QuoteSource.LIVE, QuoteSource.CACHED), p.quotes(listOf("MCX:CRUDEOIL27JANFUT", "NSE:SBIN-EQ")).getOrThrow().map { it.source })
        assertTrue(p.commodityChain(Commodity.NATURALGAS, null, 5).isFailure) // no options listed here
        // The saved copy keeps the future, so an offline chain still has its price line.
        val d = dir(); CachedProvider(p, d).commodityChain(Commodity.CRUDEOIL, null, 5)
        assertEquals("MCX:CRUDEOIL27JANFUT", CachedProvider(DemoOff, d).commodityChain(Commodity.CRUDEOIL, null, 5).getOrThrow().future!!.symbol)
    }
    private object DemoOff : MarketDataProvider by DemoProvider() { override suspend fun commodityChain(commodity: Commodity, expiry: LocalDate?, strikesEachSide: Int) = Result.failure<OptionChain>(ProviderException("off")) }

    @Test fun upstoxUsesTheMultiplierAndFyersSymbols() = runBlocking {
        val u = UpstoxProvider(object : UpstoxCredentials { override suspend fun accessToken() = "T" }, dir(), http, clock = { now })
        assertEquals(listOf("MCX:CRUDEOIL27JANFUT" to 100, "MCX:CRUDEOIL27FEBFUT" to 100, "MCX:NATURALGAS27JANFUT" to 1250, "MCX:ZINC27JANFUT" to 5000),
            u.commodityFutures().getOrThrow().map { it.symbol to it.lotSize })
        assertEquals(0, BigDecimal.ONE.compareTo(u.commodityFutures().getOrThrow()[0].tickSize))
    }

    @Test fun demoCommoditiesTradeOnTheirTicks() = runBlocking {
        val demo = DemoProvider(clock = { now }); val f = demo.commodityFutures().getOrThrow()
        assertEquals(Commodity.values().size * 3, f.size)
        demo.quotes(f.map { it.symbol }).getOrThrow().forEachIndexed { i, q -> assertEquals(f[i].symbol, 0, q.ltp.remainder(f[i].tickSize).signum()) }
        Commodity.values().forEach { c -> val ch = demo.commodityChain(c, null, 4).getOrThrow()
            assertEquals(9, ch.rows.size); assertFalse(ch.future!!.expiry!!.isBefore(ch.selectedExpiry))
            ch.rows.flatMap { listOf(it.call!!, it.put!!) }.forEach { assertEquals(0, it.quote.ltp.remainder(it.info!!.tickSize).signum()); assertEquals(c.name, it.info!!.underlying) } }
        assertEquals("CRUDEOIL", demo.searchFutures("crude oil").getOrThrow().first().underlying)
    }

    @Test fun eveningStreamStaysOnForCommoditiesOnly() = runBlocking {
        val status = MutableStateFlow(FeedStatus(FeedState.CONNECTED)); val nse = "NSE:SBIN-EQ"; val mcx = "MCX:CRUDEOIL27JANFUT"
        fun stream(s: Set<String>) = streamingQuoteStream(s, { 1L }, { now }, status, { Result.success(listOf(q("rest"))) }) { kotlinx.coroutines.flow.flowOf(q("socket")) }
        assertEquals("rest", stream(setOf(nse)).first().symbol); assertEquals("socket", stream(setOf(nse, mcx)).first().symbol)
    }
    private fun q(s: String) = MarketQuote(s, BigDecimal.ONE, timestamp = now, source = QuoteSource.LIVE)
}
