package com.papertrade.app.data.market

import com.papertrade.core.MarketHours
import java.time.Instant

/**
 * Saved candles to show when a candle read fails and nothing was saved for that exact read: the same interval over any span
 * first, else a finer interval regrouped to [want] (the closest one), else the closest coarser interval as it is. Null when
 * nothing is saved for the symbol.
 */
internal fun pickCandles(saved: List<Pair<CandleInterval, List<Candle>>>, want: CandleInterval): List<Candle>? {
    val usable = saved.filter { it.second.isNotEmpty() }
    usable.filter { it.first == want }.maxByOrNull { it.second.size }?.let { return it.second.sortedBy { c -> c.time } }
    usable.filter { it.first < want }.maxWithOrNull(compareBy({ it.first.ordinal }, { it.second.size }))?.let { return regroup(it.second, want) }
    usable.filter { it.first > want }.minWithOrNull(compareBy({ it.first.ordinal }, { -it.second.size }))?.let { return it.second.sortedBy { c -> c.time } }
    return null
}

/** Candles merged into [to]-sized ones. */
internal fun regroup(c: List<Candle>, to: CandleInterval): List<Candle> = c.sortedBy { it.time }.groupBy { bucketStart(it.time, to) }
    .map { (t, g) -> Candle(t, g.first().open, g.maxOf { it.high }, g.minOf { it.low }, g.last().close, g.sumOf { it.volume }) }

/** Start of the [iv] candle holding [t]: the IST day for D1, else slots counted from the 09:15 IST open (03:45 UTC). */
internal fun bucketStart(t: Instant, iv: CandleInterval): Instant {
    if (iv == CandleInterval.D1) return t.atZone(MarketHours.IST).toLocalDate().atStartOfDay(MarketHours.IST).toInstant()
    val s = when (iv) { CandleInterval.M1 -> 60L; CandleInterval.M5 -> 300L; CandleInterval.M15 -> 900L; else -> 3600L }
    return Instant.ofEpochSecond(Math.floorDiv(t.epochSecond - OPEN_UTC, s) * s + OPEN_UTC)
}
private const val OPEN_UTC = 13_500L

/** One candle from the last saved price, for a symbol with no saved candles at all: the day's range for D1, the price alone otherwise. */
internal fun quoteCandle(q: MarketQuote, iv: CandleInterval): Candle = if (iv == CandleInterval.D1)
    Candle(bucketStart(q.timestamp, iv), q.open ?: q.ltp, maxOf(q.high ?: q.ltp, q.ltp), minOf(q.low ?: q.ltp, q.ltp), q.ltp, q.volume ?: 0)
    else Candle(bucketStart(q.timestamp, iv), q.ltp, q.ltp, q.ltp, q.ltp, 0)
