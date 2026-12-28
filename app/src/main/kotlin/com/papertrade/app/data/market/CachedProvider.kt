package com.papertrade.app.data.market

import com.papertrade.core.OptionType
import com.papertrade.core.QuoteSource
import com.papertrade.core.Segment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.File
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/**
 * Wraps a live provider so a failed read never leaves a screen empty: every option chain, futures list, candle series, depth,
 * expiry list and futures search it returns is saved to [dir], and when the same read later fails (no login, offline, request
 * limit) the last saved copy is returned instead. Quotes in a saved copy come back as [QuoteSource.CACHED], so the engine
 * treats them as old prices. A read never made successfully still fails, except candles: those fall back to any saved span or
 * interval of the symbol, and at last to one candle from its last saved price ([lastQuote]), so a chart is never empty.
 */
class CachedProvider(private val live: MarketDataProvider, private val dir: File, private val lastQuote: suspend (String) -> MarketQuote? = { null }) : MarketDataProvider by live {
    override suspend fun optionChain(underlying: Underlying, expiry: LocalDate?, strikesEachSide: Int) =
        chain("chain_${underlying.name}", expiry, live.optionChain(underlying, expiry, strikesEachSide))
    override suspend fun stockOptionChain(symbol: String, expiry: LocalDate?, strikesEachSide: Int) =
        chain("stockchain_$symbol", expiry, live.stockOptionChain(symbol, expiry, strikesEachSide))
    override suspend fun commodityChain(commodity: Commodity, expiry: LocalDate?, strikesEachSide: Int) =
        chain("mcxchain_${commodity.name}", expiry, live.commodityChain(commodity, expiry, strikesEachSide))
    override suspend fun commodityFutures() = keep("mcxfutures", live.commodityFutures(), { l -> JsonArray(l.map(::info)) }) { j -> j.jsonArray.map(::infoOf) }
    override suspend fun optionExpiries(underlying: Underlying) =
        keep("expiries_${underlying.name}", live.optionExpiries(underlying), { l -> JsonArray(l.map { JsonPrimitive(it.toString()) }) }) { j -> j.jsonArray.map { LocalDate.parse(it.str) } }
    override suspend fun futures(underlying: Underlying) =
        keep("futures_${underlying.name}", live.futures(underlying), { l -> JsonArray(l.map { f -> buildJsonObject { put("i", info(f.info)); f.quote?.let { put("q", quote(it)) } } }) }) { j ->
            j.jsonArray.map { f -> FutureContract(infoOf(f.jsonObject["i"]!!), f.jsonObject["q"]?.let(::quoteOf)) } }
    override suspend fun searchFutures(query: String) =
        keep("searchfutures_$query", live.searchFutures(query), { l -> JsonArray(l.map(::info)) }) { j -> j.jsonArray.map(::infoOf) }
    override suspend fun candles(symbol: String, interval: CandleInterval, lookbackDays: Long): Result<List<Candle>> {
        val key = "candles_${symbol}_${interval.name}_$lookbackDays"
        val r = live.candles(symbol, interval, lookbackDays)
        // An empty answer (a holiday, a closed session) is never saved over real candles, and shows the saved ones instead.
        r.onSuccess { if (it.isNotEmpty()) runCatching { save(key, candlesJson(it)) } }
        if (r.getOrNull()?.isNotEmpty() == true) return r
        load(key)?.let { runCatching { candlesOf(it) }.getOrNull() }?.takeIf { it.isNotEmpty() }?.let { return Result.success(it) }
        pickCandles(savedCandles(symbol), interval)?.let { return Result.success(it) }
        runCatching { lastQuote(symbol) }.getOrNull()?.let { return Result.success(listOf(quoteCandle(it, interval))) }
        return r
    }
    private fun candlesJson(l: List<Candle>) = JsonArray(l.map { c -> JsonArray(listOf(JsonPrimitive(c.time.toEpochMilli()), num(c.open), num(c.high), num(c.low), num(c.close), JsonPrimitive(c.volume))) })
    private fun candlesOf(j: JsonElement) = j.jsonArray.map { r -> val a = r.jsonArray; Candle(Instant.ofEpochMilli(a[0].jsonPrimitive.long), a[1].dec, a[2].dec, a[3].dec, a[4].dec, a[5].jsonPrimitive.long) }
    /** Every saved candle series of [symbol], whatever its interval and span. */
    private suspend fun savedCandles(symbol: String): List<Pair<CandleInterval, List<Candle>>> = withContext(Dispatchers.IO) {
        val prefix = file("candles_${symbol}_").name.removeSuffix(".json")
        (dir.listFiles() ?: emptyArray()).filter { it.name.startsWith(prefix) && it.name.endsWith(".json") }.mapNotNull { f ->
            val iv = CandleInterval.values().firstOrNull { it.name == f.name.removePrefix(prefix).substringBefore('_') } ?: return@mapNotNull null
            runCatching { iv to candlesOf(Json.parseToJsonElement(f.readText())) }.getOrNull()
        }
    }
    override suspend fun depth(symbol: String) =
        keep("depth_$symbol", live.depth(symbol), { d -> buildJsonObject {
            put("s", d.symbol); put("b", levels(d.bids)); put("a", levels(d.asks)); d.totalBuyQty?.let { put("tb", it) }; d.totalSellQty?.let { put("ts", it) }
            d.open?.let { put("o", num(it)) }; d.high?.let { put("h", num(it)) }; d.low?.let { put("l", num(it)) }; d.prevClose?.let { put("pc", num(it)) }; put("t", d.asOf.toEpochMilli())
        } }) { j -> val o = j.jsonObject
            MarketDepth(o.s("s"), levelsOf(o["b"]!!), levelsOf(o["a"]!!), o["tb"]?.jsonPrimitive?.long, o["ts"]?.jsonPrimitive?.long, o["o"]?.dec, o["h"]?.dec, o["l"]?.dec, o["pc"]?.dec, Instant.ofEpochMilli(o["t"]!!.jsonPrimitive.long)) }

    /** Reads [underlying]'s nearest chain from the live provider only and saves it; true if that worked (a saved copy doesn't count). */
    suspend fun saveNearestChain(underlying: Underlying, strikesEachSide: Int = 15) = live.optionChain(underlying, null, strikesEachSide).also { chain("chain_${underlying.name}", null, it) }.isSuccess

    suspend fun saveNearestChain(commodity: Commodity, strikesEachSide: Int = 15) = live.commodityChain(commodity, null, strikesEachSide).also { chain("mcxchain_${commodity.name}", null, it) }.isSuccess

    /** A chain read for the nearest expiry is saved as "nearest" and under its own date, so either kind of read finds it later. */
    private suspend fun chain(base: String, expiry: LocalDate?, r: Result<OptionChain>): Result<OptionChain> {
        r.onSuccess { ch -> if (expiry == null) save("${base}_near", chainJson(ch)); save("${base}_${ch.selectedExpiry}", chainJson(ch)) }
        return if (r.isSuccess) r else load("${base}_${expiry ?: "near"}")?.let { runCatching { chainOf(it) }.getOrNull() }?.let { Result.success(it) } ?: r
    }

    private suspend fun <T> keep(key: String, r: Result<T>, enc: (T) -> JsonElement, dec: (JsonElement) -> T): Result<T> {
        r.onSuccess { runCatching { save(key, enc(it)) } }
        return if (r.isSuccess) r else load(key)?.let { runCatching { dec(it) }.getOrNull() }?.let { Result.success(it) } ?: r
    }

    private fun file(key: String) = File(dir, key.replace(Regex("[^A-Za-z0-9_.-]"), "_") + ".json")
    private suspend fun save(key: String, j: JsonElement) = withContext(Dispatchers.IO) {
        runCatching { dir.mkdirs(); val f = file(key); val tmp = File(dir, f.name + ".part"); tmp.writeText(j.toString()); if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) } }
    }
    private suspend fun load(key: String): JsonElement? = withContext(Dispatchers.IO) { runCatching { file(key).takeIf { it.exists() }?.readText()?.let(Json::parseToJsonElement) }.getOrNull() }

    private fun chainJson(c: OptionChain) = buildJsonObject {
        c.underlying?.let { put("u", it.name) }; c.underlyingLtp?.let { put("ltp", num(it)) }; c.future?.let { put("fut", info(it)) }
        put("ex", JsonArray(c.expiries.map { JsonPrimitive(it.toString()) })); put("sel", c.selectedExpiry.toString()); put("t", c.asOf.toEpochMilli())
        put("rows", JsonArray(c.rows.map { r -> buildJsonObject { put("k", num(r.strike)); r.call?.let { put("c", side(it)) }; r.put?.let { put("p", side(it)) } } }))
    }
    private fun chainOf(j: JsonElement): OptionChain { val o = j.jsonObject
        return OptionChain(o["u"]?.str?.let(Underlying::valueOf), o["ltp"]?.dec, o["ex"]!!.jsonArray.map { LocalDate.parse(it.str) }, LocalDate.parse(o.s("sel")),
            o["rows"]!!.jsonArray.map { r -> val x = r.jsonObject; OptionRow(x["k"]!!.dec, x["c"]?.let(::sideOf), x["p"]?.let(::sideOf)) }, Instant.ofEpochMilli(o["t"]!!.jsonPrimitive.long), QuoteSource.CACHED, o["fut"]?.let(::infoOf))
    }
    private fun side(s: OptionSide) = buildJsonObject { s.info?.let { put("i", info(it)) }; put("s", s.symbol); put("q", quote(s.quote)) }
    private fun sideOf(j: JsonElement) = j.jsonObject.let { OptionSide(it["i"]?.let(::infoOf), it.s("s"), quoteOf(it["q"]!!)) }

    private fun info(i: InstrumentInfo) = buildJsonObject {
        put("s", i.symbol); put("n", i.name); put("seg", i.segment.name); put("lot", i.lotSize); put("tick", num(i.tickSize))
        i.expiry?.let { put("ex", it.toString()) }; i.strike?.let { put("k", num(it)) }; i.optionType?.let { put("ot", it.name) }; i.underlying?.let { put("u", it) }
    }
    private fun infoOf(j: JsonElement) = j.jsonObject.let { o ->
        InstrumentInfo(o.s("s"), o.s("n"), Segment.valueOf(o.s("seg")), o["lot"]!!.jsonPrimitive.int, o["tick"]!!.dec, o["ex"]?.str?.let(LocalDate::parse), o["k"]?.dec, o["ot"]?.str?.let(OptionType::valueOf), o["u"]?.str)
    }
    private fun quote(q: MarketQuote) = buildJsonObject {
        put("s", q.symbol); put("ltp", num(q.ltp)); put("t", q.timestamp.toEpochMilli())
        listOf("o" to q.open, "h" to q.high, "l" to q.low, "pc" to q.prevClose, "ch" to q.change, "cp" to q.changePct, "b" to q.bid, "a" to q.ask, "iv" to q.impliedVol).forEach { (k, v) -> v?.let { put(k, num(it)) } }
        q.volume?.let { put("v", it) }; q.openInterest?.let { put("oi", it) }
    }
    private fun quoteOf(j: JsonElement) = j.jsonObject.let { o ->
        MarketQuote(o.s("s"), o["ltp"]!!.dec, o["o"]?.dec, o["h"]?.dec, o["l"]?.dec, o["pc"]?.dec, o["ch"]?.dec, o["cp"]?.dec, o["b"]?.dec, o["a"]?.dec,
            o["v"]?.jsonPrimitive?.long, o["oi"]?.jsonPrimitive?.long, o["iv"]?.dec, Instant.ofEpochMilli(o["t"]!!.jsonPrimitive.long), QuoteSource.CACHED)
    }
    private fun levels(l: List<DepthLevel>) = JsonArray(l.map { JsonArray(listOf(num(it.price), JsonPrimitive(it.qty))) })
    private fun levelsOf(j: JsonElement) = j.jsonArray.map { val a = it.jsonArray; DepthLevel(a[0].dec, a[1].jsonPrimitive.long) }

    private fun num(b: BigDecimal) = JsonPrimitive(b.toPlainString())
    private val JsonElement.str get() = jsonPrimitive.content
    private val JsonElement.dec get() = BigDecimal(jsonPrimitive.content)
    private fun JsonObject.s(k: String) = this[k]!!.str
}
