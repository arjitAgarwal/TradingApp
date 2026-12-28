package com.papertrade.app.data.market

import com.papertrade.core.OptionType
import com.papertrade.core.QuoteSource
import com.papertrade.core.Segment
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/**
 * DEVELOPMENT / DEMONSTRATION ONLY. Prices are synthetic and are NOT real market data.
 * Every quote carries QuoteSource.DEMO and the UI shows a permanent banner while this provider is active.
 * Deterministic: price is a pure function of (symbol, time), no stored RNG state.
 */
class DemoProvider(private val clock: () -> Instant = { Instant.now() }, private val zone: java.time.ZoneId = com.papertrade.core.MarketHours.IST) : MarketDataProvider {
    override val id = "demo"
    override val displayName = "DEMO DATA (synthetic, not real prices)"
    override val mode = DataMode.DEMO
    override val feedStatus: StateFlow<FeedStatus> = MutableStateFlow(FeedStatus(FeedState.CONNECTED, "Demo feed", null))

    private val equities = mapOf(
        "NSE:RELIANCE-EQ" to ("Reliance Industries" to 2900.0), "NSE:TCS-EQ" to ("Tata Consultancy Services" to 4100.0),
        "NSE:INFY-EQ" to ("Infosys" to 1800.0), "NSE:HDFCBANK-EQ" to ("HDFC Bank" to 1700.0), "NSE:SBIN-EQ" to ("State Bank of India" to 800.0),
    )
    /** Index stocks and ETFs the Market Indices page lists: demo prices only, no demo options or futures on them. */
    private val listed = mapOf(
        "NSE:ADANIENT-EQ" to ("Adani Enterprises Limited" to 2385.0), "NSE:ADANIPORTS-EQ" to ("Adani Port & Sez Ltd" to 1825.0),
        "NSE:APOLLOHOSP-EQ" to ("Apollo Hospitals Enter. L" to 9628.0), "NSE:ASIANPAINT-EQ" to ("Asian Paints Limited" to 2450.0),
        "NSE:AXISBANK-EQ" to ("Axis Bank Limited" to 1180.0), "NSE:AONENIFTY-EQ" to ("Angel One Nifty 50 ETF" to 27.0),
        "NSE:BSLNIFTY-EQ" to ("Aditya Birla Sun Life Nifty 50 ETF" to 28.5), "NSE:ENIFTY-EQ" to ("Edelweiss Nifty 50 ETF" to 280.0),
        "NSE:BSLSENETFG-EQ" to ("Aditya Birla Sun Life BSE Sensex ETF" to 90.0), "NSE:ESENSEX-EQ" to ("Edelweiss BSE Sensex ETF" to 85.0),
        "NSE:HDFCSENSEX-EQ" to ("HDFC BSE Sensex ETF" to 92.0),
    )
    private class DemoCommodity(val base: Double, val lot: Int, val step: Int, val tick: String, val optTick: String = "0.05")
    /** Demo commodities: made-up prices per barrel, mmBtu, 10 g or kg. */
    private val commodities = mapOf(
        Commodity.CRUDEOIL to DemoCommodity(6000.0, 100, 50, "1", "0.1"), Commodity.CRUDEOILM to DemoCommodity(6000.0, 10, 50, "1"),
        Commodity.NATURALGAS to DemoCommodity(320.0, 1250, 5, "0.1"), Commodity.NATGASMINI to DemoCommodity(320.0, 250, 5, "0.1"),
        Commodity.GOLD to DemoCommodity(140000.0, 100, 500, "1", "0.5"), Commodity.GOLDM to DemoCommodity(140000.0, 10, 500, "1", "0.5"),
        Commodity.SILVER to DemoCommodity(220000.0, 30, 1000, "1", "0.5"), Commodity.SILVERM to DemoCommodity(220000.0, 5, 1000, "1", "0.5"),
        Commodity.COPPER to DemoCommodity(1200.0, 2500, 10, "0.05"), Commodity.ZINC to DemoCommodity(300.0, 5000, 5, "0.05"))
    private val bases = mapOf("NSE:NIFTY50-INDEX" to 25000.0, "BSE:SENSEX-INDEX" to 82000.0) + commodities.map { (c, d) -> c.key to d.base } + equities.mapValues { it.value.second } + listed.mapValues { it.value.second }
    private val lot = mapOf(Underlying.NIFTY to 75, Underlying.SENSEX to 20)
    private val step = mapOf(Underlying.NIFTY to 50, Underlying.SENSEX to 100)
    private val stockLot = mapOf("RELIANCE" to 500, "TCS" to 175, "INFY" to 400, "HDFCBANK" to 550, "SBIN" to 750)
    private val ymd = DateTimeFormatter.ofPattern("yyMMdd")

    private fun bd(v: Double, scale: Int = 2) = BigDecimal(v).setScale(scale, RoundingMode.HALF_EVEN)
    private val nickel = BigDecimal("0.05")
    private fun tick(v: Double, size: BigDecimal = nickel) = (BigDecimal(v).divide(size, 0, RoundingMode.HALF_EVEN) * size).setScale(2)

    private fun spot(base: Double, key: String, at: Instant): Double {
        val t = at.epochSecond.toDouble(); val ph = (key.hashCode() % 628) / 100.0
        return base * (1 + 0.006 * sin(t / 300.0 + ph) + 0.002 * sin(t / 37.0 + ph * 2))
    }

    private fun quoteFor(symbol: String, p: Double, base: Double, at: Instant, size: BigDecimal = nickel): MarketQuote {
        val ltp = tick(p, size); val prev = tick(base, size)
        return MarketQuote(symbol, ltp, open = prev, high = tick(max(p, base) * 1.001, size), low = tick(minOf(p, base) * 0.999, size), prevClose = prev,
            change = ltp - prev, changePct = ((ltp - prev) * BigDecimal(100)).divide(prev, 2, RoundingMode.HALF_EVEN),
            bid = ltp - size, ask = ltp + size,
            timestamp = at, source = QuoteSource.DEMO)
    }

    /** The next [n] weekly expiries, today included: NIFTY expires on Tuesdays, SENSEX on Thursdays (holidays ignored). */
    private fun nextExpiries(u: Underlying, n: Int): List<LocalDate> {
        val day = when (u) { Underlying.NIFTY -> DayOfWeek.TUESDAY; Underlying.SENSEX -> DayOfWeek.THURSDAY }
        var d = clock().atZone(zone).toLocalDate(); val out = mutableListOf<LocalDate>()
        while (out.size < n) { if (d.dayOfWeek == day) out += d; d = d.plusDays(1) }
        return out
    }

    /** Stock options expire monthly on the last Tuesday; the next [n] such dates, this month's included if not past. */
    private fun monthlyExpiries(n: Int): List<LocalDate> {
        val today = clock().atZone(zone).toLocalDate()
        return generateSequence(today.withDayOfMonth(1)) { it.plusMonths(1) }.map { it.with(TemporalAdjusters.lastInMonth(DayOfWeek.TUESDAY)) }
            .filter { !it.isBefore(today) }.take(n).toList()
    }

    /** Demo commodity futures: the 19th of each month for crude oil, the 26th for the rest, or the Friday before a weekend. */
    private fun commodityExpiries(c: Commodity, n: Int): List<LocalDate> {
        val today = clock().atZone(zone).toLocalDate(); val day = if (c.name.startsWith("CRUDE")) 19 else 26
        return generateSequence(today.withDayOfMonth(day)) { it.plusMonths(1) }.map(::weekday).filter { !it.isBefore(today) }.take(n).toList()
    }
    private fun weekday(d: LocalDate) = when (d.dayOfWeek) { DayOfWeek.SATURDAY -> d.minusDays(1); DayOfWeek.SUNDAY -> d.minusDays(2); else -> d }

    /** What a demo derivative is written on: an index, an F&O stock or a commodity. [name] heads its symbols, e.g. "DEMO:RELIANCE261124 2900CE". */
    private data class Root(val name: String, val displayName: String, val spotSymbol: String, val lot: Int, val step: Int,
                            val underlying: String = name, val futTick: BigDecimal = BigDecimal("0.05"), val optTick: BigDecimal = futTick) {
        fun tickOf(symbol: String) = if (symbol.endsWith("FUT")) futTick else optTick
    }
    private val roots: List<Root> = Underlying.values().map { Root(it.name, it.displayName, it.indexSymbol, lot.getValue(it), step.getValue(it)) } +
        equities.map { (s, v) -> val n = s.removePrefix("NSE:").removeSuffix("-EQ")
            Root(n, n, s, stockLot.getValue(n), when { v.second >= 3000 -> 50; v.second >= 1000 -> 20; else -> 10 }) } +
        commodities.map { (c, d) -> Root("MCX-${c.name}", c.name, c.key, d.lot, d.step, c.name, BigDecimal(d.tick), BigDecimal(d.optTick)) }
    private fun root(c: Commodity) = roots.first { it.spotSymbol == c.key }
    private fun futureInfo(r: Root, e: LocalDate) = InstrumentInfo("DEMO:${r.name}${e.format(ymd)}FUT", "${r.displayName} FUT $e (demo)", Segment.FUTURES, r.lot, r.futTick, e, underlying = r.underlying)
    private fun root(u: Underlying) = roots.first { it.name == u.name }
    /** The root of a demo derivative symbol: its name is followed straight away by the yyMMdd expiry. */
    private fun rootOf(s: String): Root? = s.removePrefix("DEMO:").let { b -> roots.firstOrNull { b.startsWith(it.name) && b.getOrNull(it.name.length)?.isDigit() == true } }

    private fun optSymbol(r: Root, e: LocalDate, strike: Int, t: OptionType) = "DEMO:${r.name}${e.format(ymd)}$strike${t.name}"
    private fun futSymbol(u: Underlying, e: LocalDate) = "DEMO:${u.name}${e.format(ymd)}FUT"

    private fun optionPrice(spot: Double, strike: Int, t: OptionType): Double {
        val intrinsic = if (t == OptionType.CE) max(0.0, spot - strike) else max(0.0, strike - spot)
        return max(0.5, intrinsic + spot * 0.004 * exp(-abs(spot - strike) / (spot * 0.02)))
    }

    private fun optionInfo(r: Root, e: LocalDate, strike: Int, t: OptionType) = InstrumentInfo(
        optSymbol(r, e, strike, t), "${r.displayName} $strike ${t.name} $e (demo)", Segment.OPTION, r.lot, r.optTick, e, BigDecimal(strike), t, r.underlying)

    override suspend fun quotes(symbols: List<String>): Result<List<MarketQuote>> = runCatching {
        val now = clock()
        symbols.mapNotNull { s ->
            when {
                bases.containsKey(s) -> quoteFor(s, spot(bases.getValue(s), s, now), bases.getValue(s), now)
                s.startsWith("DEMO:") -> demoDerivativeQuote(s, now)
                else -> null
            }
        }
    }

    private fun demoDerivativeQuote(s: String, now: Instant): MarketQuote? {
        val r = rootOf(s) ?: return null
        return quoteFor(s, derivativePrice(s, r, spot(bases.getValue(r.spotSymbol), r.spotSymbol, now)), derivativePrice(s, r, bases.getValue(r.spotSymbol)), now, r.tickOf(s))
    }

    /** A demo future or option priced off the given index or stock price. */
    private fun derivativePrice(s: String, r: Root, spot: Double): Double {
        if (s.endsWith("FUT")) return if (com.papertrade.core.Mcx.isMcx(s)) spot else spot * 1.002 // a commodity has no spot price of its own
        val body = s.removePrefix("DEMO:${r.name}"); val strike = body.substring(6, body.length - 2).toInt()
        return optionPrice(spot, strike, if (s.endsWith("CE")) OptionType.CE else OptionType.PE)
    }

    /** Synthetic price of any demo symbol at [at]; null for symbols this provider doesn't know. */
    private fun priceAt(s: String, at: Instant): Double? = bases[s]?.let { spot(it, s, at) }
        ?: rootOf(s)?.let { r -> derivativePrice(s, r, spot(bases.getValue(r.spotSymbol), r.spotSymbol, at)) }

    /** Five made-up levels each side, a tick apart from the demo bid/ask; quantities are whole lots and fixed per symbol. */
    override suspend fun depth(symbol: String) = runCatching {
        val q = quotes(listOf(symbol)).getOrThrow().singleOrNull() ?: throw ProviderException("No demo price for $symbol", ProviderException.Kind.UNSUPPORTED)
        val lotSize = rootOf(symbol)?.lot ?: 1; val tickSize = rootOf(symbol)?.tickOf(symbol) ?: nickel
        fun qty(i: Int, side: Int) = lotSize.toLong() * (1 + abs((symbol.hashCode() + i * 31 + side * 7) % 9))
        val bids = (0 until 5).map { i -> DepthLevel(q.bid!! - tickSize * BigDecimal(i), qty(i, 1)) }
        val asks = (0 until 5).map { i -> DepthLevel(q.ask!! + tickSize * BigDecimal(i), qty(i, 2)) }
        MarketDepth(symbol, bids, asks, bids.sumOf { it.qty } * 20, asks.sumOf { it.qty } * 20, q.open, q.high, q.low, q.prevClose, q.timestamp)
    }

    override suspend fun searchEquities(query: String) = runCatching {
        equities.filter { it.key.contains(query, true) || it.value.first.contains(query, true) }.map { (s, v) -> info(s, v.first) }
    }
    private fun info(s: String, name: String) = InstrumentInfo(s, name, Segment.EQUITY, 1, BigDecimal("0.05"))
    override suspend fun equityInfo(symbol: String) = runCatching { info(symbol, (equities[symbol] ?: listed.getValue(symbol)).first) }

    override suspend fun futures(underlying: Underlying) = runCatching {
        val now = clock()
        nextExpiries(underlying, 3).map { e ->
            val i = InstrumentInfo(futSymbol(underlying, e), "${underlying.displayName} FUT $e (demo)", Segment.FUTURES, lot.getValue(underlying), BigDecimal("0.05"), e, underlying = underlying.name)
            FutureContract(i, demoDerivativeQuote(i.symbol, now))
        }
    }

    /** Index futures on the weekly expiries [futures] uses; stock futures monthly, on the last Tuesday. */
    override suspend fun searchFutures(query: String) = runCatching {
        val q = query.trim(); if (q.length < 2) return@runCatching emptyList()
        roots.filter { r -> r.name.contains(q, true) || r.displayName.contains(q, true) || equities[r.spotSymbol]?.first?.contains(q, true) == true || Commodity.of(r.underlying) != null && Commodity.matches(r.underlying, q) }
            .sortedWith(compareBy({ !it.name.equals(q, true) }, { !it.name.startsWith(q, true) }, { it.name }))
            .flatMap { r ->
                val u = Underlying.values().firstOrNull { it.name == r.name }
                val c = Commodity.of(r.underlying)
                (if (u != null) nextExpiries(u, 3) else if (c != null) commodityExpiries(c, 3) else monthlyExpiries(3)).map { e -> futureInfo(r, e) }
            }
    }

    override suspend fun optionChain(underlying: Underlying, expiry: LocalDate?, strikesEachSide: Int) = runCatching {
        chain(root(underlying), underlying, nextExpiries(underlying, 3), expiry, strikesEachSide)
    }

    override suspend fun stockOptionChain(symbol: String, expiry: LocalDate?, strikesEachSide: Int) = runCatching {
        val r = roots.firstOrNull { it.spotSymbol == symbol && Underlying.values().none { u -> u.name == it.name } }
            ?: throw ProviderException("No options are traded on ${symbol.substringAfter(':').removeSuffix("-EQ")}", ProviderException.Kind.UNSUPPORTED)
        chain(r, null, monthlyExpiries(3), expiry, strikesEachSide)
    }

    override suspend fun commodityFutures() = runCatching { Commodity.values().flatMap { c -> commodityExpiries(c, 3).map { futureInfo(root(c), it) } } }

    /** Commodity options expire three days before the future they are written on (the Friday before, over a weekend). */
    override suspend fun commodityChain(commodity: Commodity, expiry: LocalDate?, strikesEachSide: Int) = runCatching {
        val today = clock().atZone(zone).toLocalDate()
        val futureOf = commodityExpiries(commodity, 4).associateBy { weekday(it.minusDays(3)) }.filterKeys { !it.isBefore(today) }.entries.take(3).associate { it.key to it.value }
        val e = expiry ?: futureOf.keys.first(); val r = root(commodity)
        chain(r, null, futureOf.keys.toList(), e, strikesEachSide).copy(future = futureOf[e]?.let { futureInfo(r, it) })
    }

    private fun chain(r: Root, underlying: Underlying?, expiries: List<LocalDate>, expiry: LocalDate?, strikesEachSide: Int): OptionChain {
        val now = clock(); val e = expiry ?: expiries.first()
        val spot = spot(bases.getValue(r.spotSymbol), r.spotSymbol, now)
        val atm = (Math.round(spot / r.step) * r.step).toInt()
        val rows = (-strikesEachSide..strikesEachSide).map { k ->
            val strike = atm + k * r.step
            fun side(t: OptionType): OptionSide {
                val sym = optSymbol(r, e, strike, t)
                // Index-sized volume and OI (crores of units near the money, fewer away from it), fixed for the day per contract.
                val rnd = java.util.Random(sym.hashCode() * 31L + now.atZone(com.papertrade.core.MarketHours.IST).toLocalDate().toEpochDay())
                val scale = if (underlying != null) 1.0 else 0.02
                return OptionSide(optionInfo(r, e, strike, t), sym, demoDerivativeQuote(sym, now)!!.copy(volume = (scale * 3.5e8 / (1 + 0.35 * abs(k)) * (0.6 + 0.8 * rnd.nextDouble())).toLong(),
                    openInterest = (scale * 1.2e7 / (1 + 0.25 * abs(k)) * (0.6 + 0.8 * rnd.nextDouble())).toLong()))
            }
            OptionRow(BigDecimal(strike), side(OptionType.CE), side(OptionType.PE))
        }
        return OptionChain(underlying, tick(spot, r.futTick), expiries, e, rows, now, QuoteSource.DEMO)
    }

    override suspend fun candles(symbol: String, interval: CandleInterval, lookbackDays: Long) = runCatching {
        val price: (Instant) -> Double = if (priceAt(symbol, clock()) != null) { t -> priceAt(symbol, t)!! }
            else { t -> spot(bases.getValue(Underlying.NIFTY.indexSymbol), symbol, t) }
        val base = when (interval) { CandleInterval.M1 -> 60L; CandleInterval.M5 -> 300; CandleInterval.M15 -> 900; CandleInterval.H1 -> 3600; CandleInterval.D1 -> 86400 }
        // The whole span in at most 400 candles: a long span takes wider steps than the interval.
        val span = lookbackDays * 86400; val stepSec = maxOf(base, span / 400); val n = (span / stepSec).toInt().coerceAtLeast(1)
        val end = clock().epochSecond / stepSec * stepSec
        (n downTo 1).map { i ->
            val t0 = Instant.ofEpochSecond(end - i * stepSec); val t1 = Instant.ofEpochSecond(end - (i - 1) * stepSec)
            val o = price(t0); val c = price(t1)
            Candle(t0, tick(o), tick(max(o, c) * 1.0005), tick(minOf(o, c) * 0.9995), tick(c), 1000)
        }
    }

    override fun quoteStream(symbols: Set<String>): Flow<MarketQuote> = flow {
        while (true) { quotes(symbols.toList()).getOrNull()?.forEach { emit(it) }; delay(1000) }
    }
}
