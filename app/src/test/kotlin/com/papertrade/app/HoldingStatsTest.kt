package com.papertrade.app

import com.papertrade.app.ui.screens.holdingStats
import com.papertrade.app.ui.screens.xirr
import com.papertrade.core.Fill
import com.papertrade.core.MarketHours
import com.papertrade.core.Position
import com.papertrade.core.QuoteSource
import com.papertrade.core.Side
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

class HoldingStatsTest {
    private val id = "NSE:ABC-EQ"
    private val today = LocalDate.parse("2026-12-12")
    private var n = 0
    private fun fill(day: String, side: Side, qty: Int, price: String, charges: String, realized: String = "0") =
        Fill("f${n++}", "o$n", id, side, qty, BigDecimal(price), BigDecimal(charges), BigDecimal(realized),
            LocalDate.parse(day).atTime(10, 0).atZone(MarketHours.IST).toInstant(), QuoteSource.DEMO)
    private fun bd(s: String) = BigDecimal(s)

    @Test fun `buy charges go into the average traded price and invested`() {
        val s = holdingStats(Position(id, 70, bd("1432")), listOf(fill("2026-12-01", Side.BUY, 70, "1432", "142.10")), today)
        assertEquals(bd("100382.10"), s.invested)
        assertEquals(0, bd("1434.03").compareTo(s.atp))
        assertEquals(0, bd("2.03").compareTo(s.chargesPerShare))
        assertEquals(70, s.shortQty); assertEquals(0, s.longQty); assertEquals(0, s.handAdded)
    }

    @Test fun `a sale takes its share of the charges and the oldest shares first`() {
        val fills = listOf(fill("2025-06-02", Side.BUY, 10, "100", "4"), fill("2026-11-02", Side.BUY, 10, "120", "6"), fill("2026-12-01", Side.SELL, 12, "130", "3", "300"))
        val s = holdingStats(Position(id, 8, bd("110")), fills, today)
        assertEquals(bd("4.00"), s.charges) // 10 of 20 charges' worth, less 12/20 of it
        assertEquals(0, s.longQty); assertEquals(8, s.shortQty)
        assertEquals(bd("0"), s.todayRealized.stripTrailingZeros())
    }

    @Test fun `shares bought more than a year ago are long term`() {
        val fills = listOf(fill("2025-06-02", Side.BUY, 10, "100", "4"), fill("2026-11-02", Side.BUY, 5, "120", "6"))
        val s = holdingStats(Position(id, 15, bd("106.666667")), fills, today)
        assertEquals(10, s.longQty); assertEquals(5, s.shortQty)
    }

    @Test fun `selling everything starts the holding afresh`() {
        val fills = listOf(fill("2026-01-05", Side.BUY, 10, "100", "4"), fill("2026-02-05", Side.SELL, 10, "110", "4", "100"), fill("2026-12-01", Side.BUY, 5, "90", "2"))
        val s = holdingStats(Position(id, 5, bd("90")), fills, today)
        assertEquals(bd("2.00"), s.charges); assertEquals(LocalDate.parse("2026-12-01"), s.since)
    }

    @Test fun `shares added by hand have no charges, count as short term and keep XIRR at NA`() {
        val s = holdingStats(Position(id, 15, bd("100")), listOf(fill("2024-01-02", Side.BUY, 10, "100", "5")), today)
        assertEquals(5, s.handAdded); assertEquals(10, s.longQty); assertEquals(5, s.shortQty)
        assertNull(s.xirrPct(bd("2000"), today))
    }

    @Test fun `today's realized counts only today's sales`() {
        val fills = listOf(fill("2026-12-01", Side.BUY, 20, "100", "0"), fill("2026-12-11", Side.SELL, 5, "110", "0", "50"), fill("2026-12-12", Side.SELL, 5, "120", "0", "100"))
        assertEquals(bd("100"), holdingStats(Position(id, 10, bd("100")), fills, today).todayRealized)
    }

    @Test fun `XIRR is NA under a year and the yearly rate after one`() {
        val young = holdingStats(Position(id, 10, bd("100")), listOf(fill("2026-06-01", Side.BUY, 10, "100", "0")), today)
        assertNull(young.xirrPct(bd("1100"), today))
        val old = holdingStats(Position(id, 10, bd("100")), listOf(fill("2025-12-12", Side.BUY, 10, "100", "0")), today)
        assertEquals(bd("10.00"), old.xirrPct(bd("1100"), today))
        assertEquals(0.21, xirr(listOf(LocalDate.parse("2024-12-12") to bd("-1000"), LocalDate.parse("2026-12-12") to bd("1464.1")), today)!!, 1e-3)
    }
}
