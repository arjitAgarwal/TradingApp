package com.papertrade.core

import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant

class AddedSharesTest {
    private val t0 = Instant.parse("2026-12-01T05:00:00Z")
    private fun d(s: String) = BigDecimal(s)
    private fun fill(side: Side, qty: Int, price: String, day: Long) = Fill("f$day$side", "o$day", "NSE:HAL-EQ", side, qty, d(price), d("0"), d("0"), t0.plusSeconds(day * 86400), QuoteSource.TEST)
    /** 280 HAL added at 1,600 (starting capital already raised by 4,48,000), plus whatever [fills] traded. */
    private fun state(qty: Int, avg: String, fills: List<Fill> = emptyList(), capital: String = "1802510") =
        AccountState(Wallet(d(capital), d("1354510")), positions = mapOf("NSE:HAL-EQ" to Position("NSE:HAL-EQ", qty, d(avg))), fills = fills)
    private val rec = AddedRecord(280, d("448000.00"))

    @Test fun countIsWhatTheFillsDoNotExplain() {
        assertEquals(280, AddedShares.count(Position("NSE:HAL-EQ", 280, d("1600")), emptyList()))
        // 10 bought in the app: 280 still added
        assertEquals(280, AddedShares.count(Position("NSE:HAL-EQ", 290, d("1700")), listOf(fill(Side.BUY, 10, "5000", 1))))
        // sold 15 when only 10 were traded: the 10 go first, then 5 added ones
        assertEquals(275, AddedShares.count(Position("NSE:HAL-EQ", 275, d("1700")), listOf(fill(Side.BUY, 10, "5000", 1), fill(Side.SELL, 15, "5100", 2))))
    }

    @Test fun editingAnAllAddedHoldingRepricesItAndMovesOnlyStartingCapital() {
        val (s, r) = AddedShares.set(state(280, "1600"), "NSE:HAL-EQ", rec, 300, d("1580"))
        assertEquals(300, s.positions["NSE:HAL-EQ"]!!.quantity); assertEquals(0, d("1580").compareTo(s.positions["NSE:HAL-EQ"]!!.avgPrice))
        assertEquals(0, d("1828510.00").compareTo(s.wallet.startingCapital))  // 1802510 - 448000 + 474000
        assertEquals(0, d("1354510").compareTo(s.wallet.cash)); assertEquals(AddedRecord(300, d("474000.00")), r)
    }

    @Test fun deletingGivesBackExactlyWhatAddingTook() {
        val (s, r) = AddedShares.set(state(280, "1600"), "NSE:HAL-EQ", rec, 0, d("0"))
        assertEquals(0, s.positions["NSE:HAL-EQ"]!!.quantity); assertEquals(0, s.positions["NSE:HAL-EQ"]!!.avgPrice.signum())
        assertEquals(0, d("1354510.00").compareTo(s.wallet.startingCapital)); assertNull(r)
    }

    @Test fun tradedSharesKeepTheirCostWhenAddedOnesChange() {
        // 280 added at 1,600 plus 10 bought at 5,000: blended average (448000 + 50000) / 290
        val avg = Dec.price(Dec.div(d("498000"), d("290")))
        val (s, _) = AddedShares.set(state(290, avg.toPlainString(), listOf(fill(Side.BUY, 10, "5000", 1))), "NSE:HAL-EQ", rec, 0, d("0"))
        val p = s.positions["NSE:HAL-EQ"]!!
        assertEquals(10, p.quantity); assertEquals("5000.00", Dec.money(p.avgPrice).toPlainString())
    }

    @Test fun withoutARecordTheAverageStandsInForTheCost() {
        val (s, r) = AddedShares.set(state(280, "1600"), "NSE:HAL-EQ", null, 0, d("0"))
        assertEquals(0, d("1354510.00").compareTo(s.wallet.startingCapital)); assertNull(r)
    }

    @Test fun afterSellingSomeAddedSharesOnlyTheirShareOfTheCostComesBack() {
        // 280 added, then 80 sold (no traded shares, so all 80 were added ones): 200 left at 1,600 each
        val sold = listOf(fill(Side.SELL, 80, "5400", 3))
        assertEquals(0, d("320000.00").compareTo(AddedShares.costOf(Position("NSE:HAL-EQ", 200, d("1600")), sold, rec)))
        val (s, _) = AddedShares.set(state(200, "1600", sold), "NSE:HAL-EQ", rec, 0, d("0"))
        assertEquals(0, d("1482510.00").compareTo(s.wallet.startingCapital))  // the sold 80 stay paid for: their sale already booked the gain
    }

    @Test fun withoutARecordTradedSharesAreTakenOutAtTheirFillPrices() {
        // 70 added at 1,434.03 before records existed, then 1 bought at 2,912.65: the position averages both
        val avg = Dec.price(Dec.div(d("100382.10") + d("2912.65"), d("71")))
        val p = Position("NSE:HAL-EQ", 71, avg); val fills = listOf(fill(Side.BUY, 1, "2912.65", 1))
        assertEquals(70, AddedShares.count(p, fills)); assertEquals("100382.10", AddedShares.costOf(p, fills, null).toPlainString())
    }

    @Test fun addingKeepsTheRecordInStep() {
        assertEquals(AddedRecord(300, d("480000.00")), AddedShares.afterAdd(Position("NSE:HAL-EQ", 280, d("1600")), emptyList(), rec, 20, d("1600")))
        assertEquals(AddedRecord(20, d("32000.00")), AddedShares.afterAdd(Position("NSE:HAL-EQ"), emptyList(), null, 20, d("1600")))
    }

    @Test fun refusesToLeaveLessThanOpenSellOrdersNeed() {
        val sell = Order("s1", "NSE:HAL-EQ", Side.SELL, OrderType.LIMIT, 100, d("6000"), status = OrderStatus.OPEN, createdAt = t0, updatedAt = t0)
        val st = state(280, "1600").copy(orders = mapOf("s1" to sell))
        assertThrows(IllegalArgumentException::class.java) { AddedShares.set(st, "NSE:HAL-EQ", rec, 50, d("1600")) }
        assertEquals(100, AddedShares.set(st, "NSE:HAL-EQ", rec, 100, d("1600")).first.positions["NSE:HAL-EQ"]!!.quantity)
    }
}
