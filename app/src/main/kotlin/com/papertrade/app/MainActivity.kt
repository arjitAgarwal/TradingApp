package com.papertrade.app

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.papertrade.app.data.market.Underlying
import com.papertrade.app.ui.AppVM
import com.papertrade.app.ui.Factory
import com.papertrade.app.ui.screens.*
import com.papertrade.app.ui.theme.PaperTheme

class MainActivity : ComponentActivity() {
    private val hub get() = (application as PaperTradeApp).container.hub
    // Counted, not set: with two copies of this activity stacked, the old one stops after the new one has started.
    override fun onStart() { super.onStart(); started++; hub.foreground.value = true }
    override fun onStop() { super.onStop(); started--; hub.foreground.value = started > 0 }
    private companion object { var started = 0 }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge() // dark status-bar icons on the light theme, light ones on dark
        val container = (application as PaperTradeApp).container
        setContent {
            PaperTheme {
                val nav = rememberNavController()
                val vm: AppVM = viewModel(factory = Factory(container))
                val n = remember(nav) {
                    Nav(index = { nav.navigate("index/${it.name}") }, stock = { nav.navigate("stock/${Uri.encode(it)}") }, chain = { nav.navigate("chain/${it.name}") },
                        futures = { nav.navigate("futures/${it.name}") }, contract = { nav.navigate("contract/${Uri.encode(it)}") }, back = { nav.popBackStack() }, fyersLogin = { nav.navigate("fyers_login") }, upstoxLogin = { nav.navigate("upstox_login") },
                        order = { s, side -> nav.navigate("order/${Uri.encode(s)}/${side.name}") }, stockChain = { nav.navigate("stockchain/${Uri.encode(it)}") },
                        holding = { nav.navigate("holding/${Uri.encode(it)}") }, manageStocks = { nav.navigate("manage_stocks") }, manageFunds = { nav.navigate("manage_funds") },
                        orders = { tab -> vm.jumpToOrders.value = tab; nav.popBackStack("main", false) },
                        chart = { k, c -> nav.navigate("chart/${Uri.encode(k)}" + (c?.let { "?c=${Uri.encode(it)}" } ?: "")) })
                }
                val sym = navArgument("s") { type = NavType.StringType }; val und = navArgument("u") { type = NavType.StringType }
                NavHost(nav, startDestination = "main") {
                    composable("main") { MainScreen(vm, n) }
                    composable("index/{u}", listOf(und)) { MarketIndicesScreen(vm, Underlying.valueOf(it.arguments!!.getString("u")!!), n) }
                    composable("chart/{k}?c={c}", listOf(navArgument("k") { type = NavType.StringType }, navArgument("c") { type = NavType.StringType; nullable = true; defaultValue = null })) {
                        ChartScreen(vm, it.arguments!!.getString("k")!!, it.arguments?.getString("c"), n)
                    }
                    composable("chain/{u}", listOf(und)) { ChainScreen(container, vm, Underlying.valueOf(it.arguments!!.getString("u")!!).name, n) }
                    composable("stockchain/{s}", listOf(sym)) { ChainScreen(container, vm, it.arguments!!.getString("s")!!, n) }
                    composable("futures/{u}", listOf(und)) { FuturesScreen(container, vm, Underlying.valueOf(it.arguments!!.getString("u")!!), n) }
                    composable("stock/{s}", listOf(sym)) { StockScreen(container, vm, it.arguments!!.getString("s")!!, n) }
                    composable("holding/{s}", listOf(sym)) { HoldingScreen(container, vm, it.arguments!!.getString("s")!!, n) }
                    composable("manage_stocks") { ManageStocksScreen(vm, n) }
                    composable("manage_funds") { ManageFundsScreen(vm, n) }
                    composable("contract/{s}", listOf(sym)) { ContractScreen(vm, it.arguments!!.getString("s")!!, n) }
                    composable("fyers_login") { FyersLoginScreen(vm, n) }
                    composable("upstox_login") { UpstoxLoginScreen(vm, n) }
                    composable("order/{s}/{side}", listOf(sym, navArgument("side") { type = NavType.StringType })) {
                        OrderScreen(vm, it.arguments!!.getString("s")!!, com.papertrade.core.Side.valueOf(it.arguments!!.getString("side")!!), n)
                    }
                }
            }
        }
    }
}
