package com.papertrade.core

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Commodity (MCX) contracts, told apart by symbol: "MCX:CRUDEOIL27JANFUT", or "DEMO:MCX-CRUDEOIL270119FUT" on demo prices. */
object Mcx {
    fun isMcx(symbol: String) = symbol.startsWith("MCX:") || symbol.startsWith("DEMO:MCX-")
}

/**
 * Regular sessions, Mon-Fri IST. NSE/BSE cash + F&O: 09:15-15:30. MCX (non-agri): 09:00-23:30, or to 23:55 while the US is
 * off daylight saving time.
 * LIMITATION: exchange holidays and special sessions are NOT known here; a weekday holiday is reported as open.
 * Quotes received while this says closed are tagged CACHED so market orders are refused.
 */
object MarketHours {
    val IST: ZoneId = ZoneId.of("Asia/Kolkata")
    private val NEW_YORK = ZoneId.of("America/New_York")
    private val OPEN = LocalTime.of(9, 15)
    private val CLOSE = LocalTime.of(15, 30)
    private val MCX_OPEN = LocalTime.of(9, 0)
    /** NSE/BSE hours. */
    fun isLikelyOpen(at: Instant): Boolean = within(at, OPEN, CLOSE)
    /** Hours of the exchange [symbol] trades on. */
    fun isLikelyOpen(at: Instant, symbol: String): Boolean =
        if (Mcx.isMcx(symbol)) within(at, MCX_OPEN, closeTime(symbol, at.atZone(IST).toLocalDate())) else isLikelyOpen(at)
    /** When [symbol]'s session ends on [day]. */
    fun closeTime(symbol: String, day: LocalDate): LocalTime = when {
        !Mcx.isMcx(symbol) -> CLOSE
        NEW_YORK.rules.isDaylightSavings(day.atTime(12, 0).atZone(NEW_YORK).toInstant()) -> LocalTime.of(23, 30)
        else -> LocalTime.of(23, 55)
    }
    private fun within(at: Instant, open: LocalTime, close: LocalTime): Boolean {
        val z = at.atZone(IST)
        if (z.dayOfWeek == DayOfWeek.SATURDAY || z.dayOfWeek == DayOfWeek.SUNDAY) return false
        val t = z.toLocalTime()
        return !t.isBefore(open) && t.isBefore(close)
    }
}
