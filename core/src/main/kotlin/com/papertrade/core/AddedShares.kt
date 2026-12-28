package com.papertrade.core

import java.math.BigDecimal

/** Shares of one stock that were added by hand, as last recorded: [qty] of them at a total cost of [cost] (what starting capital rose by). */
data class AddedRecord(val qty: Int, val cost: BigDecimal)

/**
 * Delivery shares bought outside the app and added by hand. They have no order or fill; starting capital rose by their cost instead
 * (see docs/RULES.md). Sales use traded shares first, oldest first, then added ones, so how many added shares are left always follows
 * from the position and its fills. Their cost does not once the stock is also traded (the position keeps one blended average), so it is
 * kept beside the account as an [AddedRecord].
 */
object AddedShares {
    /** The traded shares of [p] still held, as (shares, fill price) oldest first: buys queue up, sales take the oldest. */
    private fun tradedLots(p: Position, fills: List<Fill>): List<Pair<Int, BigDecimal>> {
        val lots = ArrayDeque<Pair<Int, BigDecimal>>()
        fills.filter { it.instrumentId == p.instrumentId }.sortedBy { it.time }.forEach { f ->
            if (f.side == Side.BUY) lots.addLast(f.quantity to f.price)
            else { var left = f.quantity; while (left > 0 && lots.isNotEmpty()) { val (n, px) = lots.removeFirst(); if (n > left) { lots.addFirst(n - left to px); left = 0 } else left -= n } }
        }
        var over = lots.sumOf { it.first } - p.quantity.coerceAtLeast(0)
        while (over > 0 && lots.isNotEmpty()) { val (n, px) = lots.removeFirst(); if (n > over) { lots.addFirst(n - over to px); over = 0 } else over -= n }
        return lots.toList()
    }

    /** How many of [p]'s shares were added by hand: the part its fills do not account for. */
    fun count(p: Position, fills: List<Fill>): Int = p.quantity.coerceAtLeast(0) - tradedLots(p, fills).sumOf { it.first }

    /**
     * What the added shares of [p] still held cost: their share of [record]. Without one (stocks added before records were kept) it is
     * the position's cost less what its traded shares cost at their fill prices, which is exact while none have been sold since.
     */
    fun costOf(p: Position, fills: List<Fill>, record: AddedRecord?): BigDecimal {
        val had = count(p, fills)
        return when {
            had == 0 -> Dec.money(Dec.ZERO)
            record != null && record.qty > 0 -> if (had == record.qty) Dec.money(record.cost) else Dec.money(Dec.div(record.cost * BigDecimal(had), BigDecimal(record.qty)))
            else -> {
                val left = p.avgPrice * BigDecimal(p.quantity) - tradedLots(p, fills).fold(BigDecimal.ZERO) { a, (n, px) -> a + px * BigDecimal(n) }
                Dec.money(if (left.signum() > 0) left else p.avgPrice * BigDecimal(had))
            }
        }
    }

    /** The record after adding [qty] more at [price], with the position as it was before the add. */
    fun afterAdd(before: Position, fills: List<Fill>, record: AddedRecord?, qty: Int, price: BigDecimal): AddedRecord =
        AddedRecord(count(before, fills) + qty, costOf(before, fills, record) + Dec.money(price * BigDecimal(qty)))

    /**
     * Sets the added shares of [symbol] to [qty] at [price] each; 0 deletes them. Traded shares, cash and realized P&L are untouched;
     * starting capital moves by the change in cost, so net P&L does not move. Returns the new state and record (null once none are left).
     */
    fun set(state: AccountState, symbol: String, record: AddedRecord?, qty: Int, price: BigDecimal): Pair<AccountState, AddedRecord?> {
        require(qty >= 0) { "Shares cannot be negative" }
        require(qty == 0 || price.signum() > 0) { "Price must be more than zero" }
        val pos = state.positions[symbol] ?: Position(symbol)
        require(pos.quantity >= 0) { "$symbol is held short" }
        val had = count(pos, state.fills); val oldCost = costOf(pos, state.fills, record); val newCost = Dec.money(price * BigDecimal(qty))
        val newQty = pos.quantity - had + qty
        val selling = state.orders.values.filter { it.instrumentId == symbol && it.side == Side.SELL && it.status.isActive }.sumOf { it.quantity - it.filledQuantity }
        require(newQty >= selling) { "Open sell orders need $selling shares; cancel them first" }
        val avg = when {
            newQty == 0 -> Dec.ZERO
            had == pos.quantity -> Dec.price(price)  // all added: no traded shares to blend with
            else -> Dec.price(Dec.div(pos.avgPrice * BigDecimal(pos.quantity) - oldCost + newCost, BigDecimal(newQty)))
        }
        require(newQty == 0 || avg.signum() > 0) { "That would leave $symbol with no cost" }
        val wallet = state.wallet.copy(startingCapital = state.wallet.startingCapital - oldCost + newCost)
        return state.copy(wallet = wallet, positions = state.positions + (symbol to pos.copy(quantity = newQty, avgPrice = avg))) to
            (if (qty == 0) null else AddedRecord(qty, newCost))
    }
}
