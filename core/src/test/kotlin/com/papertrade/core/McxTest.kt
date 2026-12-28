package com.papertrade.core

import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

class McxTest {
    private fun open(at: String, s: String) = MarketHours.isLikelyOpen(Instant.parse(at), s)

    @Test fun mcxTradesIntoTheNight() {
        val c = "MCX:CRUDEOIL27JANFUT"
        // Winter (US standard time): 09:00-23:55 IST. 2026-12-28 is a Monday.
        assertFalse(open("2026-12-28T03:29:59Z", c)); assertTrue(open("2026-12-28T03:30:00Z", c))
        assertTrue(open("2026-12-28T18:24:59Z", c)); assertFalse(open("2026-12-28T18:25:00Z", c))
        // Summer (US daylight saving): to 23:30. 2026-10-16 is a Friday, 2026-10-17 a Saturday.
        assertTrue(open("2026-10-16T17:59:59Z", "DEMO:MCX-GOLD261026FUT")); assertFalse(open("2026-10-16T18:00:00Z", c)); assertFalse(open("2026-10-17T06:00:00Z", c))
        // Stocks and indices keep their own hours.
        assertFalse(open("2026-12-28T12:00:00Z", "NSE:NIFTY50-INDEX")); assertFalse(open("2026-12-28T03:40:00Z", "NSE:SBIN-EQ"))
    }

    @Test fun aCrudeLotMovesByItsBarrelsAndPaysCommodityCharges() {
        val i = Instrument("MCX:CRUDEOIL27JANFUT", "CRUDEOIL", "Crude", Segment.FUTURES, 100, BigDecimal.ONE, LocalDate.of(2027, 1, 19))
        val t = Instant.parse("2026-12-28T13:00:00Z"); var n = 0
        val ex = PaperExchange(ExecutionConfig(), { i }, { "O${n++}" }, { LocalDate.of(2026, 12, 28) })
        fun q(p: String, sec: Long) = Quote(i.id, BigDecimal(p), timestamp = t.plusSeconds(sec), source = QuoteSource.LIVE)
        val a = ex.place(AccountState.initial(BigDecimal("1000000"), t), OrderRequest(i.id, Side.BUY, OrderType.MARKET, 2), q("6000", 0), t)
        assertEquals(0, BigDecimal("144000").compareTo(a.state.wallet.reservedMargin)) // 12% of 2 x 100 x 6000
        val b = ex.place(a.state, OrderRequest(i.id, Side.SELL, OrderType.MARKET, 2), q("6010", 1), t.plusSeconds(1))
        assertEquals(0, BigDecimal("2000").compareTo(b.state.positions.getValue(i.id).realizedGross))
        // Sell side, turnover 12,02,000: 20 brokerage + 120.20 CTT + 25.242 exchange + 1.202 SEBI + 18% GST on the fees.
        assertEquals(0, BigDecimal("175.00").compareTo(b.newFills.single().charges.setScale(0, java.math.RoundingMode.HALF_UP)))
    }
}
