package com.papertrade.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.papertrade.app.AppContainer
import com.papertrade.app.data.market.*
import com.papertrade.app.data.repo.AppSettings
import com.papertrade.app.data.repo.Watchlist
import com.papertrade.app.ui.components.UiState
import com.papertrade.core.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

fun Throwable.toUi(): UiState.Error {
    val k = (this as? ProviderException)?.kind
    return UiState.Error(message ?: "Unknown error", offline = k == ProviderException.Kind.NETWORK,
        title = if (k == ProviderException.Kind.RATE_LIMIT) "FYERS request limit reached" else null)
}

/** Activity-scoped: wallet, orders, positions, quotes, settings. Screens read these; none of them talk to a broker. */
@OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.FlowPreview::class)
class AppVM(private val c: AppContainer) : ViewModel() {
    val settings = c.settingsStore.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    val quotes: StateFlow<Map<String, MarketQuote>> = c.hub.latest
    val provider: StateFlow<MarketDataProvider> = c.hub.provider
    val feed: StateFlow<FeedStatus> = c.hub.provider.flatMapLatest { it.feedStatus }.stateIn(viewModelScope, SharingStarted.Eagerly, FeedStatus(FeedState.NOT_CONFIGURED))
    val now: StateFlow<Instant> = flow { while (true) { emit(Instant.now()); delay(1000) } }.stateIn(viewModelScope, SharingStarted.Eagerly, Instant.now())
    val account: StateFlow<AccountState?> = c.trading.account.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val watchlists: StateFlow<List<Watchlist>> = c.watchlists.watchlists.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val valuation: StateFlow<PortfolioValuation?> = combine(account, quotes, c.hub.provider) { a, q, _ ->
        a?.let { Portfolio.value(it, c.trading.instrumentsSnapshot()) { id -> q[id]?.ltp } }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val fyersAuth: StateFlow<com.papertrade.app.data.repo.LoginState> = c.fyersAuth.state
    fun fyersSetUp() = c.fyersAuth.isSetUp()
    fun fyersLoginUrl() = c.fyersAuth.loginUrl()
    fun fyersRedirectUri() = c.fyersAuth.redirectUri()
    fun fyersLoginValidUntil() = c.fyersAuth.loginValidUntil()
    val upstoxAuth: StateFlow<com.papertrade.app.data.repo.LoginState> = c.upstoxAuth.state
    fun upstoxSetUp() = c.upstoxAuth.isSetUp()
    fun upstoxLoginUrl() = c.upstoxAuth.loginUrl()
    fun upstoxRedirectUri() = c.upstoxAuth.redirectUri()
    fun upstoxLoginValidUntil() = c.upstoxAuth.loginValidUntil()
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** Set by a detail page (the option chain's Open Orders / Positions) to show that ORDERS tab when main comes back; 0 = Orders, 1 = Positions. */
    val jumpToOrders = MutableStateFlow<Int?>(null)

    fun register(i: InstrumentInfo) { c.contracts[i.symbol] = i; viewModelScope.launch { c.trading.registerInstrument(i) } }
    /** Session cache first, then metadata persisted by the repository (survives restarts). */
    fun info(symbol: String): InstrumentInfo? = c.contracts[symbol] ?: c.trading.instrument(symbol)?.let { i ->
        InstrumentInfo(i.symbol, i.name, i.segment, i.multiplier, i.tickSize, i.expiry, i.strike, i.optionType, i.underlyingId)
    }
    fun subscribe(owner: String, symbols: Set<String>) = c.hub.subscribe(owner, symbols)
    fun unsubscribe(owner: String) = c.hub.unsubscribe(owner)
    fun maxAgeSec() = settings.value.maxQuoteAgeSec.toLong()

    fun placeOrder(info: InstrumentInfo, side: Side, type: OrderType, qty: Int, limit: BigDecimal?, onDone: (EngineResult) -> Unit = {}) {
        viewModelScope.launch {
            c.contracts[info.symbol] = info
            val r = c.trading.place(info, OrderRequest(info.symbol, side, type, qty, limit), quotes.value[info.symbol])
            messages.tryEmit(r.error?.let { "Order rejected: $it" } ?: "${side.name} order ${r.order?.status?.name?.lowercase()?.replace('_', ' ')}")
            onDone(r)
        }
    }
    fun cancel(orderId: String) = viewModelScope.launch { val r = c.trading.cancel(orderId); messages.tryEmit(r.error ?: "Order cancelled") }
    fun closePosition(p: Position) {
        val inst = info(p.instrumentId) ?: return
        placeOrder(inst, if (p.quantity > 0) Side.SELL else Side.BUY, OrderType.MARKET, kotlin.math.abs(p.quantity), null)
    }
    /** Takes out a position that has no price to exit at, at its own buy price (no profit or loss). */
    fun removePosition(p: Position) = viewModelScope.launch {
        val r = c.trading.removeUnpriced(p.instrumentId, quotes.value[p.instrumentId])
        messages.tryEmit(r.error ?: "Position removed at its buy price")
    }
    fun saveSettings(s: AppSettings) = viewModelScope.launch { c.settingsStore.update(s) }
    fun setupFyers(appId: String, secret: String, redirectUri: String) { c.fyersAuth.setup(appId, secret, redirectUri); messages.tryEmit("FYERS app details saved on this device (encrypted)") }
    fun logoutFyers() { c.fyersAuth.logout(); messages.tryEmit("Logged out of FYERS") }
    fun completeFyersLogin(authCode: String, pin: String, onDone: (Result<Unit>) -> Unit) = viewModelScope.launch {
        val r = c.fyersAuth.completeLogin(authCode, pin)
        if (r.isSuccess) messages.tryEmit("Logged in to FYERS. It will renew itself daily.")
        onDone(r)
    }
    fun setupUpstox(apiKey: String, secret: String, redirectUri: String) { c.upstoxAuth.setup(apiKey, secret, redirectUri); messages.tryEmit("Upstox app details saved on this device (encrypted)") }
    fun logoutUpstox() { c.upstoxAuth.logout(); messages.tryEmit("Logged out of Upstox") }
    fun completeUpstoxLogin(code: String, onDone: (Result<Unit>) -> Unit) = viewModelScope.launch {
        val r = c.upstoxAuth.completeLogin(code)
        if (r.isSuccess) messages.tryEmit("Logged in to Upstox until 3:30 AM tomorrow.")
        onDone(r)
    }
    fun reset() = viewModelScope.launch { c.trading.resetSimulation(); messages.tryEmit("Simulation reset to ₹50,00,000") }
    fun export(onText: (String) -> Unit) { viewModelScope.launch { onText(c.trading.exportJson()) } }
    fun import(text: String) { viewModelScope.launch { runCatching { c.trading.importJson(text) }.onSuccess { messages.tryEmit("Import complete") }.onFailure { messages.tryEmit("Import failed: ${it.message}") } } }

    /** A stock bought outside the app, brought into Holdings at the user's buy price. No cash moves (see TradingRepository.addHolding). */
    fun addHolding(info: InstrumentInfo, qty: Int, price: BigDecimal, onDone: () -> Unit = {}) = viewModelScope.launch {
        c.contracts[info.symbol] = info
        runCatching { c.trading.addHolding(info, qty, price) }.onSuccess { messages.tryEmit("Added $qty ${info.name} to holdings"); onDone() }.onFailure { messages.tryEmit("Could not add: ${it.message}") }
    }
    /** Stocks holding shares added by hand, with how many and what they cost. */
    val addedStocks: StateFlow<List<com.papertrade.app.data.repo.AddedStock>> = c.trading.addedStocks.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    /** Changes the shares of [symbol] added by hand to [qty] at [price] (0 deletes them); shares bought in the app and cash stay as they are. */
    fun setAdded(symbol: String, qty: Int, price: BigDecimal, onDone: () -> Unit = {}) = viewModelScope.launch {
        val name = symbol.substringAfter(':').removeSuffix("-EQ")
        runCatching { c.trading.setAdded(symbol, qty, price) }.onSuccess { messages.tryEmit(if (qty == 0) "Deleted $name" else "Updated $name"); onDone() }
            .onFailure { messages.tryEmit("Could not save: ${it.message}") }
    }
    val mutualFunds: StateFlow<List<com.papertrade.app.data.repo.MutualFundHolding>> = c.mutualFunds.holdings.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    suspend fun searchFunds(q: String) = c.mutualFunds.search(q)
    fun addFund(code: String, name: String, units: BigDecimal, nav: BigDecimal, onDone: () -> Unit = {}) = viewModelScope.launch {
        runCatching { c.mutualFunds.add(code, name, units, nav) }.onSuccess { messages.tryEmit("Added $name"); onDone(); refreshFunds() }.onFailure { messages.tryEmit("Could not add: ${it.message}") }
    }
    fun removeFund(code: String) = viewModelScope.launch { c.mutualFunds.remove(code); messages.tryEmit("Mutual fund removed") }
    /** Corrects a fund's units and buy NAV. */
    fun editFund(code: String, units: BigDecimal, nav: BigDecimal, onDone: () -> Unit = {}) = viewModelScope.launch {
        runCatching { c.mutualFunds.update(code, units, nav) }.onSuccess { messages.tryEmit("Mutual fund updated"); onDone() }.onFailure { messages.tryEmit("Could not save: ${it.message}") }
    }
    fun refreshFunds(force: Boolean = false) = viewModelScope.launch { c.mutualFunds.refreshNavs(force) } // a failed refresh keeps the last saved NAVs, quietly
    init { refreshFunds() }

    fun addToWatchlist(listId: Long, symbol: String, name: String) = viewModelScope.launch { c.watchlists.add(listId, symbol, name) }
    fun removeFromWatchlist(listId: Long, symbol: String) = viewModelScope.launch { c.watchlists.remove(listId, symbol) }
    fun createWatchlist(name: String) = viewModelScope.launch { c.watchlists.create(name) }
    fun renameWatchlist(id: Long, name: String) = viewModelScope.launch { c.watchlists.rename(id, name) }
    fun deleteWatchlist(id: Long) = viewModelScope.launch { c.watchlists.delete(id) }
    /** Futures and options leave every watchlist the day after expiry (IST). Rechecked when the lists, the day or the account
     *  (which loads with the instrument metadata) change; a symbol with no known expiry stays. */
    init {
        viewModelScope.launch {
            combine(watchlists, now.map { it.atZone(MarketHours.IST).toLocalDate() }.distinctUntilChanged(), account) { l, today, _ -> l to today }.collect { (l, today) ->
                l.forEach { w -> w.items.filter { info(it.symbol)?.expiry?.isBefore(today) == true }.forEach { c.watchlists.remove(w.id, it.symbol) } }
            }
        }
    }
    /** Watchlist sparklines: 5-minute closes of each symbol's latest session, refetched at most every 5 minutes. */
    val sparks = MutableStateFlow<Map<String, List<BigDecimal>>>(emptyMap())
    private val sparkFetched = mutableMapOf<String, Instant>()
    private var sparkJob: Job? = null
    private var sparkProvider: String? = null
    fun loadSparks(symbols: Collection<String>) {
        if (sparkJob?.isActive == true) return
        // Demo and live prices must never share a chart.
        if (sparkProvider != provider.value.id) { sparkProvider = provider.value.id; sparkFetched.clear(); sparks.value = emptyMap() }
        sparkJob = viewModelScope.launch {
            // One at a time so a long watchlist never bursts the broker's request limit.
            symbols.filter { s -> sparkFetched[s]?.let { Instant.now().isAfter(it.plusSeconds(300)) } ?: true }.forEach { s ->
                provider.value.candles(s, CandleInterval.M5).onSuccess { candles ->
                    val day = candles.maxOfOrNull { it.time.atZone(MarketHours.IST).toLocalDate() } ?: return@onSuccess
                    sparkFetched[s] = Instant.now()
                    sparks.update { it + (s to candles.filter { c -> c.time.atZone(MarketHours.IST).toLocalDate() == day }.map { c -> c.close }) }
                }
            }
        }
    }
    // The hub starts on the demo default until settings load; waiting for it to match them keeps demo dates off a live screen.
    private val expiryLoader = IndexExpiries(
        provider = combine(c.hub.provider, c.settingsStore.settings) { p, s -> p.takeIf { (s.dataMode == DataMode.DEMO) == (p is DemoProvider) } }.filterNotNull().distinctUntilChanged(),
        day = now.map { it.atZone(MarketHours.IST).toLocalDate() }.distinctUntilChanged(),
        login = combine(fyersAuth, upstoxAuth) { f, u -> f to u },
        active = c.hub.foreground.debounce { if (it) 0L else 10_000L }.distinctUntilChanged(), // same grace period as polling
        cache = c.expiryCache, log = { android.util.Log.w("IndexExpiries", it) })
    /** Option expiries per index, for the "Expiry Tue" chips. */
    val indexExpiries = expiryLoader.dates
    init { viewModelScope.launch { expiryLoader.run() } }
    /** One chain read for the WATCHLIST "Options" tab; its contracts become tradable and their quotes seed the hub. */
    suspend fun optionChain(u: Underlying, expiry: LocalDate?, strikesEachSide: Int = 10) = provider.value.optionChain(u, expiry, strikesEachSide).onSuccess { ch ->
        ch.rows.forEach { r -> listOfNotNull(r.call, r.put).forEach { s -> s.info?.let { c.contracts[s.symbol] = it }; c.hub.seed(s.quote) } }
    }
    // Each index's nearest chain, then crude oil's and natural gas's, is read once a live provider answers, so there is a saved copy to show later even for a chain
    // never opened (no login, offline). A failed read is retried a minute later; no network is used without a login.
    init {
        viewModelScope.launch {
            c.hub.provider.collectLatest { p ->
                val saver = p as? CachedProvider ?: return@collectLatest
                Underlying.values().forEach { u -> while (true) { c.hub.foreground.first { it }; if (saver.saveNearestChain(u)) break; delay(60_000) } }
                listOf(Commodity.CRUDEOIL, Commodity.NATURALGAS).forEach { m -> while (true) { c.hub.foreground.first { it }; if (saver.saveNearestChain(m)) break; delay(60_000) } }
            }
        }
    }
    suspend fun depth(symbol: String) = provider.value.depth(symbol)
    suspend fun search(q: String) = provider.value.searchEquities(q)
    suspend fun searchFutures(q: String) = provider.value.searchFutures(q)
    /** Commodity futures, nearest first per commodity; listed ones become tradable. */
    suspend fun commodityFutures() = provider.value.commodityFutures().onSuccess { l -> l.forEach { c.contracts[it.symbol] = it } }
    suspend fun equityInfo(symbol: String) = provider.value.equityInfo(symbol).onSuccess { c.contracts[symbol] = it }
}

class CandlesVM(private val c: AppContainer, private val symbol: String) : ViewModel() {
    val interval = MutableStateFlow(CandleInterval.M5)
    val state = MutableStateFlow<UiState<List<Candle>>>(UiState.Loading)
    private var job: Job? = null
    init { load() }
    fun select(i: CandleInterval) { interval.value = i; load() }
    fun load() {
        job?.cancel(); state.value = UiState.Loading
        job = viewModelScope.launch {
            state.value = c.hub.provider.value.candles(symbol, interval.value).fold({ if (it.isEmpty()) UiState.Error("The provider returned no candles for this interval") else UiState.Success(it) }, { it.toUi() })
        }
    }
}

data class ChainUi(val chain: OptionChain? = null, val error: String? = null, val loading: Boolean = true, val offline: Boolean = false)

/** Option chain of [key]: an index name ("NIFTY"), a stock symbol ("NSE:RELIANCE-EQ") or a [Commodity.key] ("MCX:CRUDEOIL"). */
class ChainVM(private val c: AppContainer, private val key: String) : ViewModel() {
    private val u = Underlying.values().firstOrNull { it.name == key }
    private val commodity = Commodity.ofKey(key)
    val ui = MutableStateFlow(ChainUi())
    private var expiry: LocalDate? = null
    /** Strikes asked for on each side of the money (the chain's settings button). */
    val strikes = MutableStateFlow(15)
    private var job: Job? = null
    init { start() }
    fun selectExpiry(e: LocalDate) { expiry = e; ui.update { it.copy(loading = true) }; start() }
    fun selectStrikes(n: Int) { if (n != strikes.value) { strikes.value = n; start() } }
    fun start() {
        job?.cancel()
        job = viewModelScope.launch {
            while (true) {
                c.hub.foreground.first { it } // no refreshes while the app is in the background
                val p = c.hub.provider.value
                (if (u != null) p.optionChain(u, expiry, strikes.value) else if (commodity != null) p.commodityChain(commodity, expiry, strikes.value) else p.stockOptionChain(key, expiry, strikes.value)).fold({ ch ->
                    ch.rows.forEach { r -> listOfNotNull(r.call, r.put).forEach { s -> s.info?.let { c.contracts[s.symbol] = it }; c.hub.seed(s.quote) } }
                    ch.future?.let { c.contracts[it.symbol] = it }
                    expiry = ch.selectedExpiry
                    ui.value = ChainUi(ch)
                }, { e ->
                    val k = (e as? ProviderException)?.kind
                    ui.update { it.copy(error = e.message, loading = false, offline = k == ProviderException.Kind.NETWORK) }
                })
                // Market closed: the loaded chain won't change, so stop instead of re-reading it. Live data only.
                if (ui.value.chain != null && ui.value.chain?.source != com.papertrade.core.QuoteSource.DEMO && !com.papertrade.core.MarketHours.isLikelyOpen(Instant.now(), key)) break
                // 1 request / 15 s = ~480 per 2-hour session, inside FYERS's free 5,000/day. A commodity chain takes three, so it is
                // re-read each minute; its prices tick through the quote feed meanwhile.
                delay(if (commodity != null) 60_000 else 15_000)
            }
        }
    }
}

class FuturesVM(private val c: AppContainer, private val u: Underlying) : ViewModel() {
    val state = MutableStateFlow<UiState<List<FutureContract>>>(UiState.Loading)
    init { load() }
    fun load() = viewModelScope.launch {
        state.value = UiState.Loading
        state.value = c.hub.provider.value.futures(u).fold({ list ->
            list.forEach { f -> c.contracts[f.info.symbol] = f.info; f.quote?.let(c.hub::seed) }
            UiState.Success(list)
        }, { it.toUi() })
    }
}

class Factory(private val c: AppContainer) : ViewModelProvider.Factory {
    var arg: String = ""
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = when (modelClass) {
        AppVM::class.java -> AppVM(c)
        CandlesVM::class.java -> CandlesVM(c, arg)
        ChainVM::class.java -> ChainVM(c, arg)
        FuturesVM::class.java -> FuturesVM(c, Underlying.valueOf(arg))
        else -> error("Unknown VM $modelClass")
    } as T
}
