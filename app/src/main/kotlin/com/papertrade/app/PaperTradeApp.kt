package com.papertrade.app

import com.papertrade.app.data.db.toCachedQuote
import android.app.Application
import com.papertrade.app.data.db.AppDatabase
import com.papertrade.app.data.market.CachedProvider
import com.papertrade.app.data.market.DataMode
import com.papertrade.app.data.market.DemoProvider
import com.papertrade.app.data.market.FyersProvider
import com.papertrade.app.data.market.LiveSource
import com.papertrade.app.data.market.UpstoxProvider
import com.papertrade.app.data.repo.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Manual dependency container (no DI framework: fewer moving parts, easy to fake in tests). */
class AppContainer(app: Application, providerOverride: ((DataMode, LiveSource) -> com.papertrade.app.data.market.MarketDataProvider)? = null, dbName: String = "papertrade.db") {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db = AppDatabase.build(app, dbName)
    val settingsStore = SettingsStore(app)
    val expiryCache = com.papertrade.app.ui.PrefsExpiryCache(app)
    val fyersAuth = FyersAuth(app)
    val upstoxAuth = UpstoxAuth(app)
    private val demo = DemoProvider()
    private val fyersLive = FyersProvider(fyersAuth, app.cacheDir)
    // Live reads are saved, and a failed read shows the last saved copy instead of an error.
    // With no candles saved at all, a chart still gets one candle from the symbol's last saved price.
    private val lastQuote: suspend (String) -> com.papertrade.app.data.market.MarketQuote? = { s -> db.marketCache().quotesNow().firstOrNull { it.symbol == s }?.toCachedQuote() }
    private val fyers = CachedProvider(fyersLive, java.io.File(app.filesDir, "market_cache/fyers"), lastQuote)
    private val upstox = CachedProvider(UpstoxProvider(upstoxAuth, app.cacheDir), java.io.File(app.filesDir, "market_cache/upstox"), lastQuote)
    val trading = TradingRepository(db, settings = { settingsStore.settings.first() })
    val watchlists = WatchlistRepository(db)
    val mutualFunds = MutualFundRepository(db, com.papertrade.app.data.market.MfApi())
    /** Contract metadata seen in chains/futures lists, so order tickets never need to guess lot size or tick. */
    val contracts = java.util.concurrent.ConcurrentHashMap<String, com.papertrade.app.data.market.InstrumentInfo>()
    val hub = QuoteHub(scope, providerOverride ?: { mode, source -> if (mode == DataMode.DEMO) demo else if (source == LiveSource.UPSTOX) upstox else fyers }, settingsStore.settings, trading, db.marketCache())
    init {
        scope.launch { trading.init(); watchlists.ensureDefault() }
        scope.launch { runCatching { fyersAuth.accessToken() } } // renew at launch so the login prompt (if any) shows straight away
        scope.launch { settingsStore.settings.collect { fyersLive.prime = it.fyersPrime } }
    }
}

class PaperTradeApp : Application() {
    lateinit var container: AppContainer
    override fun onCreate() { super.onCreate(); container = AppContainer(this) }
}
