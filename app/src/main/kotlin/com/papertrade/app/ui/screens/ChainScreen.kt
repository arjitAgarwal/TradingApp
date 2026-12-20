package com.papertrade.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.papertrade.app.AppContainer
import com.papertrade.app.data.market.*
import com.papertrade.app.ui.*
import com.papertrade.app.ui.components.DemoBanner
import com.papertrade.app.ui.theme.Accent
import com.papertrade.app.ui.theme.Demo
import com.papertrade.core.MarketHours
import com.papertrade.core.QuoteSource
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/** What the outer columns show: volume, open interest, or delta with IV. */
private enum class ChainMode(val label: String, val column: String) { LTP("LTP", "Volume"), OI("OI", "OI"), GREEKS("Greeks", "Delta") }

private val ChainInk = Color(0xFF1A1E27); private val StrikeInk = Color(0xFF262F3B); private val ToolInk = Color(0xFF474F59); private val CardGrey = Color(0xFF454E5A)
private val ChainLine = Color(0xFFE9EBF1); private val Itm = Color(0xFFFFF7EA); private val StrikeBg = Color(0xFFF5F6FA); private val SpotBg = Color(0xFFF5F6FB)
private val CardBorder = Color(0xFF4F5EA0); private val CardPill = Color(0xFFE8EBFA); private val WeekPill = Color(0xFFFEF7ED); private val Outline = Color(0xFFEAEBF0)

/**
 * Option chain of [key]: an index name ("NIFTY") or a stock symbol ("NSE:RELIANCE-EQ"). The index cards on top switch
 * between the indices in place; a stock's chain shows only its own card.
 */
@Composable
fun ChainScreen(c: AppContainer, vm: AppVM, key: String, nav: Nav) {
    var cur by rememberSaveable(key) { mutableStateOf(key) }
    val cv = scoped(c, "chain", cur, ChainVM::class.java)
    ChainBody(vm, cur, cv, nav) { cur = it }
}

@Composable
private fun ChainBody(vm: AppVM, key: String, cv: ChainVM, nav: Nav, onIndex: (String) -> Unit) {
    val ui by cv.ui.collectAsState(); val strikes by cv.strikes.collectAsState(); val now by vm.now.collectAsState()
    val quotes by vm.quotes.collectAsState(); val lists by vm.watchlists.collectAsState(); val settings by vm.settings.collectAsState()
    val u = Underlying.values().firstOrNull { it.name == key }
    val chain = ui.chain
    var mode by rememberSaveable { mutableStateOf(ChainMode.LTP) }
    var action by remember { mutableStateOf<String?>(null) }; var searching by remember { mutableStateOf(false) }; var tuning by remember { mutableStateOf(false) }
    val spotSymbol = u?.indexSymbol ?: key
    val symbols = chain?.rows.orEmpty().flatMap { listOfNotNull(it.call?.symbol, it.put?.symbol) } + spotSymbol
    DisposableEffect(symbols) { vm.subscribe("chain", symbols.toSet()); onDispose { vm.unsubscribe("chain") } }
    val spot = quotes[spotSymbol]?.ltp ?: chain?.underlyingLtp
    val listState = rememberLazyListState()
    val density = LocalDensity.current; val scope = rememberCoroutineScope()
    // The spot line goes before the first strike above the price.
    val spotAt = chain?.let { ch -> spot?.let { s -> ch.rows.indexOfFirst { it.strike > s }.let { if (it < 0) ch.rows.size else it } } }
    suspend fun centre(i: Int) { listState.scrollToItem(i); val vh = listState.layoutInfo.viewportSize.height; listState.scrollBy(-(vh / 2f - with(density) { 26.dp.toPx() })) }
    // Open with the spot line in the middle, again after another expiry or index.
    LaunchedEffect(key, chain?.selectedExpiry, spotAt != null) { spotAt?.let { centre(it) } }

    Column(Modifier.fillMaxSize().background(Color.White)) {
        Spacer(Modifier.fillMaxWidth().background(if (settings.dataMode == DataMode.DEMO) Demo else Color.White).windowInsetsTopHeight(WindowInsets.statusBars))
        if (settings.dataMode == DataMode.DEMO) DemoBanner()
        CardStrip(vm, key, chain, nav.back, onIndex)
        Spacer(Modifier.height(18.dp))
        Toolbar(mode, { mode = it }, chain, { searching = true }) { cv.selectExpiry(it) }
        // Only a failed refresh is told here; old prices carry no tag.
        if (chain != null && ui.error != null) Text("Update failed: ${ui.error}", fontSize = 11.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.error, maxLines = 2,
            modifier = Modifier.padding(start = 19.dp, end = 16.dp, top = 6.dp).testTag("chain_error"))
        Spacer(Modifier.height(13.dp))
        HorizontalDivider(color = Outline)
        Row(Modifier.fillMaxWidth().height(30.dp)) {
            listOf(mode.column, "Call LTP").forEach { HeadCell(it, Modifier.weight(1f)) }
            HeadCell("Strike Price", Modifier.width(85.dp))
            listOf("Put LTP", mode.column).forEach { HeadCell(it, Modifier.weight(1f)) }
        }
        HorizontalDivider(color = Outline)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                chain == null && ui.error != null -> com.papertrade.app.ui.components.CenterMessage(if (ui.offline) "You're offline" else "Option chain unavailable", ui.error, cv::start)
                chain == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                else -> {
                    // Live ticks for the price; volume, OI and IV from the chain read when a tick lacks them.
                    fun live(s: OptionSide?) = s?.let { quotes[it.symbol]?.let { q -> q.copy(volume = q.volume ?: it.quote.volume, openInterest = q.openInterest ?: it.quote.openInterest, impliedVol = q.impliedVol ?: it.quote.impliedVol) } ?: it.quote }
                    val maxOi = chain.rows.maxOfOrNull { r -> maxOf(live(r.call)?.openInterest ?: 0L, live(r.put)?.openInterest ?: 0L) } ?: 0L
                    val expiryAt = chain.selectedExpiry.atTime(15, 30).atZone(MarketHours.IST).toInstant()
                    val years = maxOf(60L, java.time.Duration.between(now, expiryAt).seconds) / 31_536_000.0
                    LazyColumn(Modifier.fillMaxSize().testTag("chain_table"), state = listState, contentPadding = PaddingValues(bottom = 80.dp)) {
                        chain.rows.forEachIndexed { i, r ->
                            if (i == spotAt) item(key = "spot") { SpotLine(quotes[spotSymbol] ?: chain.underlyingLtp?.let { MarketQuote(spotSymbol, it, timestamp = chain.asOf, source = chain.source) }) }
                            item(key = r.strike.toPlainString()) {
                                StrikeLine(r.strike, live(r.call), live(r.put), spot, mode, maxOi, years) { call -> (if (call) r.call else r.put)?.let { action = it.symbol } }
                            }
                        }
                        if (spotAt == chain.rows.size) item(key = "spot") { SpotLine(quotes[spotSymbol]) }
                    }
                }
            }
            // Settings: how many strikes to show around the money.
            Box(Modifier.align(Alignment.BottomEnd).padding(end = 15.dp, bottom = 35.5.dp).size(48.dp).clip(CircleShape).background(Accent).clickable { tuning = true }.testTag("chain_settings"), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Tune, "Chain settings", Modifier.size(24.dp), tint = Color.White)
            }
        }
        BasketRow()
        BottomPills(nav, u, key)
    }
    if (searching && chain != null) StrikeSearch({ searching = false }) { target ->
        searching = false
        chain.rows.indices.minByOrNull { (chain.rows[it].strike - target).abs() }?.let { i -> val at = i + (if (spotAt != null && spotAt <= i) 1 else 0)
            scope.launch { centre(at) } }
    }
    if (tuning) StrikesDialog(strikes, { tuning = false }) { tuning = false; cv.selectStrikes(it) }
    action?.let { sym -> val holder = lists.firstOrNull { w -> w.items.any { it.symbol == sym } }
        QuickActionSheet(vm, nav, sym, quotes[sym], inList = holder != null, onClose = { action = null }, onOpen = { action = null; nav.contract(sym) },
            onTrade = { side -> action = null; nav.order(sym, side) },
            // ☆ adds the strike to the first watchlist, or takes it out of the one that holds it.
            onStar = { if (holder != null) vm.removeFromWatchlist(holder.id, sym) else lists.firstOrNull()?.let { w -> vm.info(sym)?.let(vm::register); vm.addToWatchlist(w.id, sym, vm.info(sym)?.name ?: sym) } }) }
}

/** Column title, 12 sp Medium, centred. */
@Composable
private fun HeadCell(t: String, m: Modifier) = Box(m.fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
    Text(t, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = ChainInk, maxLines = 1, modifier = Modifier.paddingFromBaseline(top = 19.dp))
}

/**
 * The back arrow on a white panel, with the index cards sliding under it: name and "Expiry Tue" over the level, ▲/▼ and
 * the change. The open one is tinted and outlined in blue; tapping another switches the chain.
 */
@Composable
private fun CardStrip(vm: AppVM, key: String, chain: OptionChain?, onBack: () -> Unit, onIndex: (String) -> Unit) {
    val quotes by vm.quotes.collectAsState(); val now by vm.now.collectAsState(); val expiries by vm.indexExpiries.collectAsState()
    val today = now.atZone(MarketHours.IST).toLocalDate()
    val keys = if (Underlying.values().any { it.name == key }) Underlying.values().map { it.name } else listOf(key)
    val scroll = rememberScrollState()
    val sel = keys.indexOf(key)
    LaunchedEffect(sel, scroll.maxValue) { scroll.animateScrollTo(if (sel == keys.lastIndex && sel > 0) scroll.maxValue else 0) }
    Box(Modifier.fillMaxWidth().height(53.dp)) {
        Row(Modifier.fillMaxSize().horizontalScroll(scroll).padding(start = 58.dp, end = 3.5.dp)) {
            keys.forEachIndexed { i, k -> val u = Underlying.values().firstOrNull { it.name == k }; val on = k == key
                if (i > 0) Box(Modifier.fillMaxHeight().padding(horizontal = 4.dp), contentAlignment = Alignment.Center) { VerticalDivider(Modifier.height(36.dp), color = Color(0xFFEAEBEF)) }
                val q = quotes[u?.indexSymbol ?: k] ?: chain?.underlyingLtp?.takeIf { on }?.let { MarketQuote(k, it, timestamp = chain.asOf, source = chain.source) }
                val exp = (if (u != null) expiries[u] else chain?.expiries)?.let { nextIndexExpiry(it, now) }
                val shape = RoundedCornerShape(4.dp)
                Column(Modifier.widthIn(min = 183.dp).width(IntrinsicSize.Max).height(52.dp).clip(shape).then(if (on) Modifier.background(SpotBg).border(1.dp, CardBorder, shape) else Modifier)
                    .clickable(enabled = !on) { onIndex(k) }.padding(start = 8.5.dp, end = 9.5.dp).testTag("chain_card_$k")) {
                    Row(Modifier.fillMaxWidth().height(29.dp), verticalAlignment = Alignment.Bottom) {
                        Text(u?.name ?: k.substringAfter(':').removeSuffix("-EQ"), fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = ChainInk, maxLines = 1,
                            modifier = Modifier.weight(1f).paddingFromBaseline(top = 21.dp, bottom = 8.dp))
                        exp?.let { Box(Modifier.padding(bottom = 3.dp).height(18.dp).background(CardPill, RoundedCornerShape(2.dp)).padding(horizontal = 4.5.dp), contentAlignment = Alignment.Center) {
                            Text(expiryChip(it, today), fontSize = 10.sp, lineHeight = 14.sp, color = ChainInk, maxLines = 1) } }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val ink = pnlInk(q?.change, ChainInk)
                        Text(Fmt.inr(q?.ltp), fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = ink, maxLines = 1, modifier = Modifier.paddingFromBaseline(top = 14.5.dp))
                        q?.change?.takeIf { it.signum() != 0 }?.let { Triangle(it.signum() > 0, ink, Modifier.padding(start = 5.dp).size(9.dp, 5.5.dp)) }
                        Text("${Fmt.signed(q?.change)} (${Fmt.pct(q?.changePct)})", fontSize = 12.sp, lineHeight = 16.sp, color = CardGrey, maxLines = 1, softWrap = false,
                            modifier = Modifier.padding(start = 10.dp).paddingFromBaseline(top = 14.5.dp))
                    }
                }
            }
        }
        // The arrow's panel covers cards that slide under it.
        Box(Modifier.width(50.dp).fillMaxHeight().background(Color.White).clickable(onClick = onBack).testTag("chain_back"), contentAlignment = Alignment.CenterStart) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", Modifier.padding(start = 12.dp).size(24.dp), tint = Color(0xFF181F29))
        }
        HorizontalDivider(Modifier.align(Alignment.BottomStart).padding(start = 50.dp), color = Color(0xFFEAEBEF))
    }
}

/** A solid ▲ (or ▼) filling its box. */
@Composable
private fun Triangle(up: Boolean, c: Color, m: Modifier) = Canvas(m) {
    val (base, tip) = if (up) size.height to 0f else 0f to size.height
    drawPath(Path().apply { moveTo(0f, base); lineTo(size.width, base); lineTo(size.width / 2, tip); close() }, c)
}

/** Search (go to a strike), LTP | OI | Greeks, and the expiry dropdown with W(eekly) / M(onthly). */
@Composable
private fun Toolbar(mode: ChainMode, onMode: (ChainMode) -> Unit, chain: OptionChain?, onSearch: () -> Unit, onExpiry: (LocalDate) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(29.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(52.dp).fillMaxHeight().clickable(enabled = chain != null, onClick = onSearch).testTag("chain_search"), contentAlignment = Alignment.CenterStart) {
            Icon(Icons.Default.Search, "Go to strike", Modifier.padding(start = 16.dp).size(24.dp), tint = Accent)
        }
        val shape = RoundedCornerShape(4.dp)
        Row(Modifier.width(163.5.dp).fillMaxHeight().border(1.dp, Outline, shape)) {
            ChainMode.values().forEach { m -> val on = m == mode
                Box(Modifier.width(if (m == ChainMode.GREEKS) 65.5.dp else 49.dp).fillMaxHeight().clip(shape).background(if (on) Accent else Color.Transparent).clickable { onMode(m) }.testTag("chain_mode_${m.name}"),
                    contentAlignment = Alignment.Center) { Text(m.label, fontSize = 11.sp, lineHeight = 14.sp, color = if (on) Color.White else ToolInk) }
            }
        }
        Spacer(Modifier.width(14.dp))
        Box {
            Row(Modifier.width(114.dp).fillMaxHeight().clip(shape).border(1.dp, Outline, shape).clickable(enabled = chain != null) { open = true }.padding(start = 8.dp, end = 6.dp).testTag("chain_expiry"),
                verticalAlignment = Alignment.CenterVertically) {
                chain?.let { ch ->
                    Text(ch.selectedExpiry.format(ExpiryFmt), fontSize = 11.sp, lineHeight = 14.sp, color = ChainInk, maxLines = 1)
                    Spacer(Modifier.weight(1f)); KindPill(ch.selectedExpiry, ch.expiries)
                }
                if (chain == null) Spacer(Modifier.weight(1f))
                Icon(Icons.Default.KeyboardArrowDown, null, Modifier.padding(start = 4.dp).size(16.dp), tint = Color(0xFF6C757C))
            }
            DropdownMenu(open, { open = false }, containerColor = Color.White) {
                chain?.expiries?.forEach { e ->
                    DropdownMenuItem({ Row(verticalAlignment = Alignment.CenterVertically) { Text(e.format(ExpiryFmt), fontSize = 14.sp, color = ChainInk, fontWeight = if (e == chain.selectedExpiry) FontWeight.Medium else FontWeight.Normal)
                        Spacer(Modifier.width(10.dp)); KindPill(e, chain.expiries) } }, { open = false; onExpiry(e) }, Modifier.testTag("chain_expiry_$e"))
                }
            }
        }
    }
}

private val ExpiryFmt = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH)

/** "W" for a weekly expiry, "M" for the month's last one, on a cream pill. */
@Composable
private fun KindPill(e: LocalDate, all: List<LocalDate>) = Box(Modifier.height(16.5.dp).background(WeekPill, RoundedCornerShape(2.dp)).padding(horizontal = 3.dp), contentAlignment = Alignment.Center) {
    Text(if (isMonthly(e, all)) "M" else "W", fontSize = 11.sp, lineHeight = 14.sp, color = ChainInk)
}

/** The last listed expiry of its month, when a later month is listed too or it falls in the month's last week. */
private fun isMonthly(e: LocalDate, all: List<LocalDate>) = all.none { it.isAfter(e) && YearMonth.from(it) == YearMonth.from(e) } &&
    (all.any { YearMonth.from(it) > YearMonth.from(e) } || e.plusDays(7).month != e.month)

/** One strike: [outer | LTP] for the call, the strike, [LTP | outer] for the put. ITM sides are cream; OI bars run along the bottom. */
@Composable
private fun StrikeLine(strike: BigDecimal, call: MarketQuote?, put: MarketQuote?, spot: BigDecimal?, mode: ChainMode, maxOi: Long, years: Double, onTap: (Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().height(52.dp)) {
            Side(true, strike, call, spot?.let { strike < it } == true, mode, maxOi, years, spot, Modifier.weight(1f)) { onTap(true) }
            Box(Modifier.width(85.dp).fillMaxHeight().background(StrikeBg), contentAlignment = Alignment.TopCenter) {
                Text(strike.stripTrailingZeros().toPlainString(), fontSize = 16.sp, lineHeight = 20.sp, color = StrikeInk, modifier = Modifier.paddingFromBaseline(top = 32.dp))
            }
            Side(false, strike, put, spot?.let { strike > it } == true, mode, maxOi, years, spot, Modifier.weight(1f)) { onTap(false) }
        }
        HorizontalDivider(color = ChainLine)
    }
}

@Composable
private fun Side(call: Boolean, strike: BigDecimal, q: MarketQuote?, itm: Boolean, mode: ChainMode, maxOi: Long, years: Double, spot: BigDecimal?, m: Modifier, onTap: () -> Unit) {
    Box(m.fillMaxHeight().background(if (itm) Itm else Color.White).clickable(enabled = q != null, onClick = onTap).testTag("chain_${if (call) "call" else "put"}_${strike.toPlainString()}")) {
        Row(Modifier.fillMaxSize()) {
            val outer: @Composable RowScope.() -> Unit = { Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) { Outer(call, strike, q, mode, years, spot) } }
            val ltp: @Composable RowScope.() -> Unit = {
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(Fmt.rupee(q?.ltp), fontSize = 14.sp, lineHeight = 18.sp, color = if (q == null) ChainInk else if (call) AssetGain else AssetLoss, maxLines = 1, modifier = Modifier.paddingFromBaseline(top = 21.5.dp))
                    Text(Fmt.pct(q?.changePct), fontSize = 12.sp, lineHeight = 16.sp, color = ChainInk, maxLines = 1, modifier = Modifier.paddingFromBaseline(top = 17.5.dp))
                }
            }
            if (call) { outer(); ltp() } else { ltp(); outer() }
        }
        val oi = q?.openInterest ?: 0L
        if (maxOi > 0 && oi > 0) Box(Modifier.align(if (call) Alignment.BottomStart else Alignment.BottomEnd).width(MaxBar * (oi.toFloat() / maxOi)).height(2.dp).background(Accent))
    }
}

private val MaxBar: Dp = 102.dp

/** The outer column: volume or OI in Cr / L / K, or delta over "IV 12.3". */
@Composable
private fun Outer(call: Boolean, strike: BigDecimal, q: MarketQuote?, mode: ChainMode, years: Double, spot: BigDecimal?) {
    when (mode) {
        ChainMode.LTP, ChainMode.OI -> Text(big(if (mode == ChainMode.LTP) q?.volume else q?.openInterest), fontSize = 14.sp, lineHeight = 18.sp, color = ChainInk, maxLines = 1, modifier = Modifier.paddingFromBaseline(top = 30.5.dp))
        ChainMode.GREEKS -> {
            val iv = q?.let { quote -> quote.impliedVol?.toDouble()?.takeIf { it > 0 }?.div(100) ?: spot?.let { impliedVol(call, quote.ltp.toDouble(), it.toDouble(), strike.toDouble(), years) } }
            val d = iv?.let { v -> spot?.let { delta(call, it.toDouble(), strike.toDouble(), years, v) } }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(d?.let { "%.2f".format(Locale.US, it) } ?: "—", fontSize = 14.sp, lineHeight = 18.sp, color = ChainInk, maxLines = 1, modifier = Modifier.paddingFromBaseline(top = 21.5.dp))
                Text(iv?.let { "IV %.1f".format(Locale.US, it * 100) } ?: "IV —", fontSize = 12.sp, lineHeight = 16.sp, color = CardGrey, maxLines = 1, modifier = Modifier.paddingFromBaseline(top = 17.5.dp))
            }
        }
    }
}

/** 6.40Cr, 12.5L, 8.2K, or the plain number. */
private fun big(v: Long?): String = when {
    v == null -> "—"
    v >= 10_000_000 -> BigDecimal(v).divide(BigDecimal(10_000_000), 2, RoundingMode.HALF_UP).toPlainString() + "Cr"
    v >= 100_000 -> BigDecimal(v).divide(BigDecimal(100_000), 2, RoundingMode.HALF_UP).toPlainString() + "L"
    v >= 1_000 -> BigDecimal(v).divide(BigDecimal(1_000), 2, RoundingMode.HALF_UP).toPlainString() + "K"
    else -> v.toString()
}

// Black-Scholes with no interest rate, for the Greeks view when the provider gives no IV.
private fun ncdf(x: Double): Double { val t = 1 / (1 + 0.2316419 * abs(x)); val d = 0.3989423 * exp(-x * x / 2)
    val p = d * t * (0.3193815 + t * (-0.3565638 + t * (1.781478 + t * (-1.821256 + t * 1.330274)))); return if (x >= 0) 1 - p else p }
private fun d1(s: Double, k: Double, t: Double, v: Double) = (ln(s / k) + v * v * t / 2) / (v * sqrt(t))
private fun bs(call: Boolean, s: Double, k: Double, t: Double, v: Double): Double { val a = d1(s, k, t, v); val b = a - v * sqrt(t)
    return if (call) s * ncdf(a) - k * ncdf(b) else k * ncdf(-b) - s * ncdf(-a) }
private fun delta(call: Boolean, s: Double, k: Double, t: Double, v: Double) = ncdf(d1(s, k, t, v)).let { if (call) it else it - 1 }
/** Volatility that prices the option at [price], by bisection; null when the price is below intrinsic value or out of reach. */
private fun impliedVol(call: Boolean, price: Double, s: Double, k: Double, t: Double): Double? {
    if (price <= 0 || price <= (if (call) s - k else k - s)) return null
    var lo = 0.001; var hi = 5.0
    if (bs(call, s, k, t, hi) < price) return null
    repeat(60) { val mid = (lo + hi) / 2; if (bs(call, s, k, t, mid) < price) lo = mid else hi = mid }
    return (lo + hi) / 2
}

/** The money line between strikes: "Long Unwinding" and a bar, the level in the day's colour with ▲/▼, then the change. */
@Composable
private fun SpotLine(q: MarketQuote?) {
    Column(Modifier.fillMaxWidth().testTag("chain_spot")) {
        Row(Modifier.fillMaxWidth().height(47.dp).background(SpotBg), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.Top) {
            val ink = pnlInk(q?.change, ChainInk)
            // Fixed text as in the design (the user's choice); it is not worked out from the market.
            Text("Long Unwinding", fontSize = 14.sp, lineHeight = 18.sp, color = ChainInk, modifier = Modifier.paddingFromBaseline(top = 29.dp).testTag("chain_buildup"))
            Box(Modifier.padding(start = 10.dp, end = 9.5.dp, top = 19.5.dp).size(1.dp, 10.dp).background(Color(0xFF4A5662)))
            Text(q?.ltp?.setScale(2, RoundingMode.HALF_UP)?.toPlainString() ?: "—", fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = ink, modifier = Modifier.paddingFromBaseline(top = 29.dp))
            q?.change?.takeIf { it.signum() != 0 }?.let { Triangle(it.signum() > 0, ink, Modifier.padding(start = 9.5.dp, top = 21.dp).size(10.dp, 5.dp)) }
            Text("${Fmt.signed(q?.change)} (${Fmt.pct(q?.changePct)})", fontSize = 12.sp, lineHeight = 16.sp, color = ChainInk, modifier = Modifier.padding(start = 9.5.dp).paddingFromBaseline(top = 29.dp))
        }
        HorizontalDivider(color = ChainLine)
    }
}

/** "Basket Mode" with its basket and a switch that stays off: drawn only, it does nothing yet. */
@Composable
private fun BasketRow() {
    Box(Modifier.fillMaxWidth().height(48.dp).background(Color.White).testTag("chain_basket")) {
        // The basket, traced from the reference: a round handle over a rim, a tapering body and a coin.
        Canvas(Modifier.padding(start = 17.dp, top = 13.5.dp).size(22.dp, 19.5.dp)) {
            val w = 1.5.dp.toPx(); fun p(x: Float, y: Float) = Offset(x.dp.toPx(), y.dp.toPx())
            drawArc(Accent, 180f, 180f, false, p(5.75f, 1f), androidx.compose.ui.geometry.Size(10.dp.toPx(), 10.dp.toPx()), style = androidx.compose.ui.graphics.drawscope.Stroke(w))
            drawLine(Accent, p(0.75f, 6.75f), p(21.25f, 6.75f), w, StrokeCap.Round)
            drawPath(Path().apply { moveTo(p(1f, 6.75f).x, p(1f, 6.75f).y); lineTo(p(3.25f, 18.75f).x, p(3.25f, 18.75f).y); lineTo(p(18.75f, 18.75f).x, p(18.75f, 18.75f).y); lineTo(p(20.75f, 6.75f).x, p(20.75f, 6.75f).y) },
                Accent, style = androidx.compose.ui.graphics.drawscope.Stroke(w, join = androidx.compose.ui.graphics.StrokeJoin.Round))
            drawCircle(Accent, 1.75.dp.toPx(), p(10.75f, 12f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.25.dp.toPx()))
        }
        Text("Basket Mode", fontSize = 14.sp, lineHeight = 18.sp, color = ChainInk, modifier = Modifier.padding(start = 49.dp).paddingFromBaseline(top = 29.5.dp))
        // Off: a grey track with a white knob that has a grey dot.
        Box(Modifier.align(Alignment.TopEnd).padding(top = 14.dp, end = 15.dp).size(36.dp, 20.dp).background(Outline, CircleShape), contentAlignment = Alignment.CenterStart) {
            Box(Modifier.padding(start = 2.dp).size(16.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) { Box(Modifier.size(6.dp).background(Outline, CircleShape)) }
        }
    }
}

/** Pinned bottom: a grey lip with a handle, then Open Orders · Positions · Charts ↗ and ⋮. */
@Composable
private fun BottomPills(nav: Nav, u: Underlying?, key: String) {
    Column(Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding()) {
        HorizontalDivider(color = Color(0xFFE9EAEF))
        Box(Modifier.fillMaxWidth().height(10.5.dp).background(Color(0xFFF6F6F6)), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.size(12.dp, 3.5.dp).background(Color(0xFFE4E5E9), RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)))
        }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 13.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Pill("Open Orders", "chain_open_orders") { nav.orders(0) }
            Pill("Positions", "chain_positions") { nav.orders(1) }
            Pill("Charts", "chain_charts", arrow = true) { if (u != null) nav.indexChart(u) else nav.stock(key) }
            // ⋮ is drawn only; it has no menu yet.
            Box(Modifier.weight(1f).height(36.dp), contentAlignment = Alignment.CenterEnd) {
                Canvas(Modifier.padding(end = 26.dp).size(4.dp, 18.dp)) { listOf(2f, 9f, 16f).forEach { drawCircle(ChainInk, 2.dp.toPx(), Offset(size.width / 2, it.dp.toPx())) } }
            }
        }
    }
}

@Composable
private fun Pill(t: String, tag: String, arrow: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.height(36.dp).clip(CircleShape).border(1.dp, Outline, CircleShape).clickable(onClick = onClick).padding(horizontal = 12.5.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Text(t, fontSize = 14.sp, lineHeight = 18.sp, color = ChainInk)
        if (arrow) Canvas(Modifier.padding(start = 12.dp).size(9.dp)) { val w = 1.5.dp.toPx()
            drawLine(ChainInk, Offset(0f, size.height), Offset(size.width, 0f), w, StrokeCap.Round)
            drawLine(ChainInk, Offset(size.width * 0.3f, 0f), Offset(size.width, 0f), w, StrokeCap.Round)
            drawLine(ChainInk, Offset(size.width, 0f), Offset(size.width, size.height * 0.7f), w, StrokeCap.Round)
        }
    }
}

/** Asks for a strike and jumps the list to the nearest one. */
@Composable
private fun StrikeSearch(onDismiss: () -> Unit, onGo: (BigDecimal) -> Unit) {
    var text by remember { mutableStateOf("") }
    val v = text.toBigDecimalOrNull()
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Go to strike") }, containerColor = Color.White,
        text = { OutlinedTextField(text, { text = it.filter { c -> c.isDigit() || c == '.' } }, singleLine = true, placeholder = { Text("e.g. 25700") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.testTag("chain_search_field")) },
        confirmButton = { TextButton({ v?.let(onGo) }, enabled = v != null) { Text("Go") } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

/** How many strikes on each side of the money. */
@Composable
private fun StrikesDialog(cur: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Strikes around the money") }, containerColor = Color.White, text = {
        Column { listOf(5, 10, 15, 20, 30).forEach { n ->
            Row(Modifier.fillMaxWidth().clickable { onPick(n) }.testTag("chain_strikes_$n"), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(n == cur, { onPick(n) }, colors = RadioButtonDefaults.colors(selectedColor = Accent)); Text("$n each side", color = ChainInk)
            } } }
    }, confirmButton = { TextButton(onDismiss) { Text("Close") } })
}
