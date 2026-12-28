package com.papertrade.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.papertrade.app.data.market.Commodity
import com.papertrade.app.data.market.InstrumentInfo
import com.papertrade.app.data.market.MarketQuote
import com.papertrade.app.data.market.ProviderException
import com.papertrade.app.ui.AppVM
import com.papertrade.app.ui.Fmt
import com.papertrade.app.ui.theme.Accent
import com.papertrade.core.MarketHours
import kotlinx.coroutines.delay
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ContractDate = DateTimeFormatter.ofPattern("dd MMM", Locale.ENGLISH)

/**
 * HOME's Commodity page: MCX futures under Energy (crude oil, natural gas) and Metals. Each commodity shows its nearest
 * contract; "Option chain" opens its chain and "All expiries" unfolds the later months. Tap a contract for its quote sheet,
 * to buy or sell it.
 */
@Composable
internal fun CommodityHome(vm: AppVM, nav: Nav) {
    val quotes by vm.quotes.collectAsState(); val provider by vm.provider.collectAsState(); val lists by vm.watchlists.collectAsState(); val now by vm.now.collectAsState()
    val fyers by vm.fyersAuth.collectAsState(); val upstox by vm.upstoxAuth.collectAsState()
    var all by remember(provider) { mutableStateOf<List<InstrumentInfo>?>(null) }; var failed by remember(provider) { mutableStateOf(false) }
    LaunchedEffect(provider, fyers, upstox) {
        while (all == null) {
            val r = vm.commodityFutures(); r.onSuccess { all = it }.onFailure { failed = true }
            if ((r.exceptionOrNull() as? ProviderException)?.kind == ProviderException.Kind.UNSUPPORTED) break
            if (all == null) delay(30_000)
        }
    }
    val today = now.atZone(MarketHours.IST).toLocalDate()
    val byName = remember(all, today) { all.orEmpty().filter { it.expiry?.isBefore(today) == false }.groupBy { it.underlying } }
    DisposableEffect(byName) { vm.subscribe("commodity", byName.values.flatten().map { it.symbol }.toSet()); onDispose { vm.unsubscribe("commodity") } }
    var open by rememberSaveable { mutableStateOf<String?>(null) }; var action by remember { mutableStateOf<String?>(null) }
    // Nothing read or saved yet and the read failed: the commodities' names without prices, never an error message.
    if (all == null && !failed) Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.TopCenter) { CircularProgressIndicator() }
    else Column(Modifier.fillMaxSize().background(bandColor()).verticalScroll(rememberScrollState()).testTag("home_commodity")) {
        listOf("Energy" to true, "Metals" to false).forEachIndexed { i, (title, energy) ->
            if (i > 0) Spacer(Modifier.height(8.dp))
            HomeSection(title, onViewAll = null) {
                Commodity.values().filter { it.energy == energy }.mapNotNull { c -> (byName[c.name] ?: emptyList<InstrumentInfo>().takeIf { all == null })?.let { c to it } }.forEachIndexed { n, (c, contracts) ->
                    if (n > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = lineColor())
                    CommodityRow(c, contracts, quotes, open == c.name, { open = if (open == c.name) null else c.name }, { nav.stockChain(c.key) }) { action = it }
                }
            }
        }
    }
    action?.let { sym -> val holder = lists.firstOrNull { w -> w.items.any { it.symbol == sym } }
        QuickActionSheet(vm, nav, sym, quotes[sym], inList = holder != null, onClose = { action = null }, onOpen = { action = null; nav.contract(sym) },
            onTrade = { side -> action = null; nav.order(sym, side) },
            onStar = { if (holder != null) vm.removeFromWatchlist(holder.id, sym) else lists.firstOrNull()?.let { w -> vm.info(sym)?.let(vm::register); vm.addToWatchlist(w.id, sym, vm.info(sym)?.name ?: sym) } }) }
}

/** "Crude Oil" over "19 Jan FUT · 1 lot = 100 barrels" with the price and day's change, then the two links and, unfolded, the later months. */
@Composable
private fun CommodityRow(c: Commodity, contracts: List<InstrumentInfo>, quotes: Map<String, MarketQuote>, open: Boolean, onToggle: () -> Unit, onChain: () -> Unit, onPick: (String) -> Unit) {
    val near = contracts.firstOrNull()
    if (near == null) ContractLine(c.displayName, "MCX", null, true, "commodity_${c.name}") {} else Column(Modifier.fillMaxWidth().testTag("commodity_${c.name}")) {
        ContractLine(c.displayName, "${near.expiry!!.format(ContractDate)} FUT · 1 lot = ${Fmt.num(near.lotSize.toLong() * c.perPrice)} ${c.unit}", quotes[near.symbol], true, "commodity_near_${c.name}") { onPick(near.symbol) }
        Row(Modifier.padding(start = 8.dp, bottom = 6.dp)) {
            Text("Option chain", fontSize = 12.sp, lineHeight = 16.sp, color = Accent, modifier = Modifier.clickable(onClick = onChain).padding(8.dp).testTag("commodity_chain_${c.name}"))
            if (contracts.size > 1) Text(if (open) "Hide expiries" else "All expiries", fontSize = 12.sp, lineHeight = 16.sp, color = Accent, modifier = Modifier.clickable(onClick = onToggle).padding(8.dp).testTag("commodity_expiries_${c.name}"))
        }
        if (open) contracts.drop(1).forEach { i -> ContractLine("${i.expiry!!.format(ContractDate)} FUT", null, quotes[i.symbol], false, "commodity_${i.symbol}") { onPick(i.symbol) } }
    }
}

@Composable
private fun ContractLine(title: String, sub: String?, q: MarketQuote?, main: Boolean, tag: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = if (main) 16.sp else 14.sp, lineHeight = 20.sp, fontWeight = if (main) FontWeight.Medium else FontWeight.Normal, color = ink(HomeText), maxLines = 1, overflow = TextOverflow.Ellipsis)
            sub?.let { Text(it, fontSize = 12.sp, lineHeight = 16.sp, color = subInk(), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp)) }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(Fmt.rupee(q?.ltp), fontSize = if (main) 16.sp else 14.sp, lineHeight = 20.sp, color = pnlInk(q?.change, ink(HomeText)), maxLines = 1, softWrap = false)
            Text("${Fmt.signed(q?.change)} (${Fmt.pct(q?.changePct)})", fontSize = 12.sp, lineHeight = 16.sp, color = subInk(), maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 4.dp))
        }
    }
}
