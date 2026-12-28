package com.papertrade.app.data.market

import com.papertrade.core.MarketHours
import com.papertrade.core.OptionType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeToSequence
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.zip.GZIPInputStream

/** MCX commodities the app trades, named by their exchange symbol. A lot of n is n x [perPrice] [unit]s: gold is priced per 10 g. */
enum class Commodity(val displayName: String, val unit: String, val energy: Boolean = false, val perPrice: Int = 1) {
    CRUDEOIL("Crude Oil", "barrels", true), CRUDEOILM("Crude Oil Mini", "barrels", true),
    NATURALGAS("Natural Gas", "mmBtu", true), NATGASMINI("Natural Gas Mini", "mmBtu", true),
    GOLD("Gold", "g", perPrice = 10), GOLDM("Gold Mini", "g", perPrice = 10), SILVER("Silver", "kg"), SILVERM("Silver Mini", "kg"),
    COPPER("Copper", "kg"), ZINC("Zinc", "kg");

    /** Key of its option chain page. It names no contract: there is no spot price, only futures. */
    val key get() = "MCX:$name"

    companion object {
        val NAMES = values().map { it.name }.toSet()
        fun of(name: String?) = values().firstOrNull { it.name == name }
        fun ofKey(key: String) = values().firstOrNull { it.key == key }
        /** "crude oil", "CRUDEOIL" and "natural" all match. */
        fun matches(name: String, query: String) = name.contains(query.filterNot { it.isWhitespace() }, true) || of(name)?.displayName?.contains(query, true) == true
    }
}

/** Unexpired futures of every [Commodity], in its order, nearest first, at most three months each. */
internal fun nearCommodityFutures(all: List<InstrumentInfo>, today: LocalDate): List<InstrumentInfo> = Commodity.values().flatMap { c ->
    all.filter { it.underlying == c.name && it.optionType == null && it.expiry?.isBefore(today) == false }.sortedBy { it.expiry }.take(3) }

/**
 * Option chain of [c] put together from its contract list and plain quotes (the brokers' chain APIs are for indices and
 * stocks). MCX options are written on a future, the first one that outlives them, so its price stands in for the spot.
 */
internal suspend fun commodityChainFrom(c: Commodity, contracts: List<InstrumentInfo>, expiry: LocalDate?, strikesEachSide: Int, now: Instant,
                                        quotes: suspend (List<String>) -> Result<List<MarketQuote>>): OptionChain {
    val today = now.atZone(MarketHours.IST).toLocalDate(); val own = contracts.filter { it.underlying == c.name && it.expiry?.isBefore(today) == false }
    val options = own.filter { it.optionType != null && it.strike != null }
    val expiries = options.mapNotNull { it.expiry }.distinct().sorted()
    val selected = expiry ?: expiries.firstOrNull() ?: throw ProviderException("No options are traded on ${c.displayName}", ProviderException.Kind.UNSUPPORTED)
    val future = own.filter { it.optionType == null && !it.expiry!!.isBefore(selected) }.minByOrNull { it.expiry!! }
        ?: throw ProviderException("No ${c.displayName} future is listed for these options", ProviderException.Kind.UNSUPPORTED)
    val spot = quotes(listOf(future.symbol)).getOrThrow().firstOrNull() ?: throw ProviderException("No price for ${future.name}")
    val byStrike = options.filter { it.expiry == selected }.groupBy { it.strike!!.stripTrailingZeros() }.toSortedMap()
    val strikes = byStrike.keys.toList(); val atm = strikes.indices.minByOrNull { (strikes[it] - spot.ltp).abs() } ?: 0
    val shown = if (strikes.isEmpty()) emptyList() else strikes.subList((atm - strikesEachSide).coerceAtLeast(0), (atm + strikesEachSide + 1).coerceAtMost(strikes.size))
    val q = quotes(shown.flatMap { k -> byStrike.getValue(k).map { it.symbol } }).getOrThrow().filter { it.ltp.signum() > 0 }.associateBy { it.symbol }
    fun side(k: BigDecimal, t: OptionType) = byStrike.getValue(k).firstOrNull { it.optionType == t }?.let { i -> q[i.symbol]?.let { OptionSide(i, i.symbol, it) } }
    val rows = shown.map { OptionRow(it, side(it, OptionType.CE), side(it, OptionType.PE)) }.filter { it.call != null || it.put != null }
    return OptionChain(null, spot.ltp, expiries, selected, rows, now, spot.source, future)
}

/**
 * Units in one lot of each MCX contract, by exchange token. FYERS' symbol file doesn't carry them (it says 1 for every
 * contract), so they are read from Upstox's public daily instrument file, which needs no login and uses the same tokens.
 */
internal class McxLots(private val http: OkHttpClient, private val cacheDir: File, private val url: String = "https://assets.upstox.com/market-quote/instruments/exchange/MCX.json.gz") {
    @Serializable private class Row(val exchange_token: String = "", val qty_multiplier: Double? = null)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

    @OptIn(ExperimentalSerializationApi::class)
    suspend fun load(today: LocalDate): Map<String, Int> = withContext(Dispatchers.IO) {
        val file = File(cacheDir, "mcx_lots_$today.json.gz") // one download a day
        if (!file.exists()) try {
            http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                cacheDir.mkdirs(); val tmp = File(cacheDir, "${file.name}.part")
                r.body!!.byteStream().use { i -> tmp.outputStream().use { i.copyTo(it) } }
                old().forEach { it.delete() }; tmp.renameTo(file)
            }
        } catch (e: IOException) { if (old().isEmpty()) throw ProviderException("Cannot download commodity lot sizes: ${e.message}", ProviderException.Kind.NETWORK, e) }
        // After a failed download an earlier day's list still holds for the contracts it has.
        GZIPInputStream((file.takeIf { it.exists() } ?: old().max()).inputStream().buffered()).use { input ->
            json.decodeToSequence(input, Row.serializer(), DecodeSequenceMode.ARRAY_WRAPPED).mapNotNull { r -> r.qty_multiplier?.toInt()?.takeIf { it > 0 }?.let { r.exchange_token to it } }.toMap()
        }
    }
    private fun old() = cacheDir.listFiles { f -> f.name.startsWith("mcx_lots_") && f.name.endsWith(".gz") }.orEmpty().toList()
}
