package com.papertrade.app.data.repo

import com.papertrade.app.data.db.MarketCacheDao
import com.papertrade.app.data.db.toCacheEntity
import com.papertrade.app.data.db.toCachedQuote
import com.papertrade.app.data.market.DataMode
import com.papertrade.app.data.market.LiveSource
import com.papertrade.app.data.market.MarketDataProvider
import com.papertrade.app.data.market.MarketQuote
import com.papertrade.app.data.market.Underlying
import com.papertrade.core.QuoteSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

/**
 * Single app-wide quote pipeline: provider stream -> latest-quote map (UI) + cache (offline) + paper engine (limit-order matching).
 * Screens call [subscribe]/[unsubscribe]; open orders and positions are always subscribed so they keep valuing/matching.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QuoteHub(
    scope: CoroutineScope,
    private val providerFor: (DataMode, LiveSource) -> MarketDataProvider,
    private val settings: Flow<AppSettings>,
    private val repo: TradingRepository,
    private val cache: MarketCacheDao,
) {
    private val subs = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    private val _latest = MutableStateFlow<Map<String, MarketQuote>>(emptyMap())
    /** Latest quote per symbol. Offline/restart: cached quotes with their ORIGINAL timestamps and source=CACHED. */
    val latest: StateFlow<Map<String, MarketQuote>> = _latest
    private val _provider = MutableStateFlow(AppSettings().let { providerFor(it.dataMode, it.liveSource) })
    val provider: StateFlow<MarketDataProvider> = _provider

    /** Seeds a quote that arrived with a REST response (e.g. option chain) unless a newer one is already known. */
    fun seed(q: MarketQuote) = _latest.update { m -> val cur = m[q.symbol]; if (cur == null || cur.timestamp < q.timestamp) m + (q.symbol to q) else m }
    /** False while no screen is visible: polling stops so the provider's request quota isn't spent in the background. */
    val foreground = MutableStateFlow(true)
    fun subscribe(owner: String, symbols: Set<String>) = subs.update { it + (owner to symbols) }
    fun unsubscribe(owner: String) = subs.update { it - owner }
    /** Live prices waiting to be saved: the newest per symbol, written to the cache every [CACHE_EVERY_MS] instead of on each tick. */
    private val saver = QuoteSaver { q -> runCatching { cache.upsertQuotes(q.map { it.toCacheEntity() }) } }

    init {
        scope.launch {
            settings.map { it.dataMode to it.liveSource }.distinctUntilChanged().collect { (mode, source) ->
                _provider.value = providerFor(mode, source)
                saver.flush() // so the reload below has the prices of the last few seconds too
                _latest.value = if (mode == DataMode.LIVE_PROVIDER) cache.quotesNow().associate { it.symbol to it.toCachedQuote() } else emptyMap()
            }
        }
        scope.launch { saver.run(CACHE_EVERY_MS) }
        scope.launch {
            // Short grace period before pausing, so a rotation or quick app switch doesn't restart polling.
            val visible = foreground.debounce { if (it) 0L else 10_000L }.distinctUntilChanged()
            // Priority order: positions and open orders first, then indices, then screen subscriptions. A provider that can
            // stream only some symbols keeps the first ones, so held positions never lose the live feed to a long option chain.
            combine(_provider, subs, repo.activeSymbols, visible) { p, s, a, v -> Triple(p, (a + Underlying.values().map { it.indexSymbol } + s.values.flatten()).toList(), v) }
                .distinctUntilChanged()
                .flatMapLatest { (p, symbols, v) -> if (v) p.quoteStream(symbols.toSet()).map { p to it } else emptyFlow() }
                .collect { (p, q) ->
                    // A quote still in flight from the provider just switched away from (the demo one at start-up, before the
                    // settings load) is dropped; otherwise a demo price could sit among live ones until the next live tick.
                    if (p !== _provider.value) return@collect
                    _latest.update { it + (q.symbol to q) }
                    if (q.source != QuoteSource.DEMO) saver.offer(q)
                    runCatching { repo.onQuote(q) }
                }
        }
    }
}

/** How often live prices are saved for offline use and restarts (a failed broker login keeps showing them). */
const val CACHE_EVERY_MS = 10_000L

/**
 * Keeps the newest quote per symbol and hands them to [save] in one batch per [flush], so a fast feed costs one database
 * write every few seconds instead of one per tick. A quote offered during a flush waits for the next one.
 */
class QuoteSaver(private val save: suspend (List<MarketQuote>) -> Unit) {
    private val pending = java.util.concurrent.ConcurrentHashMap<String, MarketQuote>()
    fun offer(q: MarketQuote) { pending[q.symbol] = q }
    suspend fun flush() { val batch = pending.keys.mapNotNull { pending.remove(it) }; if (batch.isNotEmpty()) save(batch) }
    /** Flushes every [everyMs] until cancelled. */
    suspend fun run(everyMs: Long) { while (true) { kotlinx.coroutines.delay(everyMs); flush() } }
}
