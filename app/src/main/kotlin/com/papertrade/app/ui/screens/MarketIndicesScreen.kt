package com.papertrade.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.papertrade.app.data.market.*
import com.papertrade.app.ui.*
import com.papertrade.app.ui.components.DemoBanner
import com.papertrade.app.ui.components.NavIcons
import com.papertrade.app.ui.theme.Accent
import com.papertrade.app.ui.theme.Demo
import com.papertrade.core.MarketHours
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.format.DateTimeFormatter
import java.util.Locale

// Measured from the reference (an iPhone shot scaled to 360 dp wide: 1.639 px per dp).
private val MiInk = Color(0xFF1A1E27); private val MiSub = Color(0xFF3D434C); private val MiRange = Color(0xFFA4A5A9); private val MiTab = Color(0xFF26303B)
private val MiLine = Color(0xFFEEEEEE); private val MiSel = Color(0xFFF4F7FE); private val MiBorder = Color(0xFF4A58B0); private val MiPale = Color(0xFFF6F6FA); private val MiBand = Color(0xFFF6F7FB)

/** One row of the Stocks / F&O / ETF list. [info] is set for a future, so it can be registered before the sheet opens. */
private data class MiItem(val symbol: String, val title: String, val sub: String, val info: InstrumentInfo? = null)

/** The first three alphabetically of each index's stocks, and of the ETFs that track it (symbols checked against the FYERS list, Dec 2026). */
private val IndexStocks = mapOf(
    Underlying.NIFTY to listOf("ADANIENT" to "Adani Enterprises Limited", "ADANIPORTS" to "Adani Port & Sez Ltd", "APOLLOHOSP" to "Apollo Hospitals Enter. L"),
    Underlying.SENSEX to listOf("ADANIPORTS" to "Adani Port & Sez Ltd", "ASIANPAINT" to "Asian Paints Limited", "AXISBANK" to "Axis Bank Limited"))
private val IndexEtfs = mapOf(
    Underlying.NIFTY to listOf("AONENIFTY" to "Angel One Nifty 50 ETF", "BSLNIFTY" to "Aditya Birla Sun Life Nifty 50 ETF", "ENIFTY" to "Edelweiss Nifty 50 ETF"),
    Underlying.SENSEX to listOf("BSLSENETFG" to "Aditya Birla Sun Life BSE Sensex ETF", "ESENSEX" to "Edelweiss BSE Sensex ETF", "HDFCSENSEX" to "HDFC BSE Sensex ETF"))

/** Chart ranges under the line: the candle interval and the days to ask for. 1D keeps the latest session only. */
private enum class MiRangeKind(val label: String, val interval: CandleInterval, val days: Long) {
    D1("1D", CandleInterval.M5, 5), W1("1W", CandleInterval.M15, 7), M1("1M", CandleInterval.H1, 30), Y1("1Y", CandleInterval.D1, 365),
    Y5("5Y", CandleInterval.D1, 1825), ALL("All", CandleInterval.D1, 3650);
    fun trim(c: List<Candle>): List<Candle> {
        val last = c.maxByOrNull { it.time } ?: return c
        return when (this) {
            D1 -> last.time.atZone(MarketHours.IST).toLocalDate().let { d -> c.filter { it.time.atZone(MarketHours.IST).toLocalDate() == d } }
            W1 -> c.filter { !it.time.isBefore(last.time.minus(Duration.ofDays(7))) }
            else -> c
        }.sortedBy { it.time }
    }
}

/**
 * Market Indices, opened from the index cards on top: ← and the title, the index cards (tap one to switch), the index's name,
 * level and change, its chart with 1D…All and a Charts pill, then Stocks / F&O / ETF (first three alphabetically) and, pinned
 * at the bottom, OPTION CHAIN | CHARTS.
 */
@Composable
fun MarketIndicesScreen(vm: AppVM, start: Underlying, nav: Nav) {
    var u by rememberSaveable { mutableStateOf(start) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var action by remember { mutableStateOf<String?>(null) }
    val quotes by vm.quotes.collectAsState(); val provider by vm.provider.collectAsState(); val settings by vm.settings.collectAsState(); val lists by vm.watchlists.collectAsState()
    // Each stock's nearest future, looked up once per index and provider.
    var futures by remember(u, provider) { mutableStateOf<Map<String, InstrumentInfo?>>(emptyMap()) }
    LaunchedEffect(u, provider) {
        futures = IndexStocks.getValue(u).associate { (s, _) -> s to vm.searchFutures(s).getOrNull()?.filter { it.underlying == s }?.minByOrNull { it.expiry ?: java.time.LocalDate.MAX } }
    }
    val items = when (tab) {
        0 -> IndexStocks.getValue(u).map { (s, n) -> MiItem("NSE:$s-EQ", s, n) }
        1 -> IndexStocks.getValue(u).map { (s, n) -> futures[s]?.let { f -> MiItem(f.symbol, "$s ${f.expiry?.format(FutFmt)?.uppercase() ?: ""} FUT", n, f) } ?: MiItem("", "$s FUT", n) }
        else -> IndexEtfs.getValue(u).map { (s, n) -> MiItem("NSE:$s-EQ", s, n) }
    }
    val symbols = Underlying.values().map { it.indexSymbol } + IndexStocks.getValue(u).map { "NSE:${it.first}-EQ" } + IndexEtfs.getValue(u).map { "NSE:${it.first}-EQ" } + futures.values.mapNotNull { it?.symbol }
    DisposableEffect(symbols) { vm.subscribe("indices", symbols.toSet()); onDispose { vm.unsubscribe("indices") } }

    Column(Modifier.fillMaxSize().background(Color.White)) {
        Spacer(Modifier.fillMaxWidth().background(if (settings.dataMode == DataMode.DEMO) Demo else Color.White).windowInsetsTopHeight(WindowInsets.statusBars))
        if (settings.dataMode == DataMode.DEMO) DemoBanner()
        // ← Market Indices, 52 dp.
        Box(Modifier.fillMaxWidth().height(52.dp)) {
            Box(Modifier.size(44.dp, 52.dp).clickable(onClick = nav.back).testTag("mi_back"), contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", Modifier.offset(x = (-1.5).dp).size(19.2.dp), tint = MiInk)
            }
            Text("Market Indices", fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = MiInk, modifier = Modifier.padding(start = 41.dp).paddingFromBaseline(top = 29.5.dp))
        }
        IndexStrip(vm, u) { u = it }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            IndexHeader(u, quotes[u.indexSymbol])
            IndexChart(provider, u.indexSymbol) { nav.indexChart(u) }
            Spacer(Modifier.height(14.dp))
            Box(Modifier.fillMaxWidth().height(6.7.dp).background(MiBand))
            // Stocks | F&O | ETF, each a third; the open one blue with a 1.8 dp bar under it.
            Row(Modifier.fillMaxWidth().height(37.7.dp)) {
                listOf("Stocks", "F&O", "ETF").forEachIndexed { i, t -> val on = i == tab
                    Box(Modifier.weight(1f).fillMaxHeight().clickable { tab = i }.testTag("mi_tab_$i"), contentAlignment = Alignment.TopCenter) {
                        Text(t, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = if (on) Accent else MiTab, modifier = Modifier
                            .drawBehind { if (on) { val w = size.width + 10.dp.toPx(); drawRect(Accent, Offset((size.width - w) / 2, (37.7 - 1.8).dp.toPx()), Size(w, 1.8.dp.toPx())) } }.paddingFromBaseline(top = 24.4.dp))
                    }
                }
            }
            HorizontalDivider(color = Color(0xFFECECEC))
            items.forEachIndexed { i, it ->
                if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 13.4.dp), color = MiLine)
                ListRow(it, it.symbol.takeIf { s -> s.isNotEmpty() }?.let { s -> quotes[s] }) { if (it.symbol.isNotEmpty()) { it.info?.let(vm::register); action = it.symbol } }
            }
            Spacer(Modifier.height(16.dp))
        }
        // Pinned: OPTION CHAIN | CHARTS.
        Box(Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().height(46.dp)) {
            Row(Modifier.padding(start = 66.5.dp).fillMaxHeight().clickable { nav.chain(u) }.testTag("mi_chain"), verticalAlignment = Alignment.CenterVertically) {
                Icon(NavIcons.chainLink, null, Modifier.size(10.dp), tint = Accent); Spacer(Modifier.width(9.dp))
                Text("OPTION CHAIN", fontSize = 10.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, color = Accent)
            }
            VerticalDivider(Modifier.padding(start = 201.dp).height(14.dp).align(Alignment.CenterStart), color = Color(0xFFEBEBEB))
            Row(Modifier.padding(start = 246.5.dp).fillMaxHeight().clickable { nav.indexChart(u) }.testTag("mi_charts"), verticalAlignment = Alignment.CenterVertically) {
                Icon(NavIcons.candles, null, Modifier.size(10.4.dp), tint = Accent); Spacer(Modifier.width(8.5.dp))
                Text("CHARTS", fontSize = 10.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, color = Accent)
            }
        }
    }
    action?.let { sym -> val holder = lists.firstOrNull { w -> w.items.any { it.symbol == sym } }
        QuickActionSheet(vm, nav, sym, quotes[sym], inList = holder != null, onClose = { action = null }, onOpen = { action = null; if (sym.endsWith("-EQ")) nav.stock(sym) else nav.contract(sym) },
            onTrade = { side -> action = null; nav.order(sym, side) },
            onStar = { if (holder != null) vm.removeFromWatchlist(holder.id, sym) else lists.firstOrNull()?.let { w -> vm.info(sym)?.let(vm::register); vm.addToWatchlist(w.id, sym, vm.info(sym)?.name ?: sym) } }) }
}

private val FutFmt = DateTimeFormatter.ofPattern("dd MMM", Locale.ENGLISH)

/** NIFTY | SENSEX cards, 155 dp each and 41.5 dp tall; the open one is pale blue with a blue rim. */
@Composable
private fun IndexStrip(vm: AppVM, sel: Underlying, onPick: (Underlying) -> Unit) {
    val quotes by vm.quotes.collectAsState(); val now by vm.now.collectAsState(); val expiries by vm.indexExpiries.collectAsState()
    val today = now.atZone(MarketHours.IST).toLocalDate()
    Box(Modifier.fillMaxWidth().height(41.5.dp)) {
        HorizontalDivider(Modifier.align(Alignment.TopStart), color = Color(0xFFECECEC)); HorizontalDivider(Modifier.align(Alignment.BottomStart), color = MiLine)
        Row(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
            Underlying.values().forEachIndexed { i, x -> val on = x == sel; val q = quotes[x.indexSymbol]
                if (i > 0 && !on && Underlying.values()[i - 1] != sel) VerticalDivider(Modifier.padding(vertical = 8.dp), color = MiLine)
                Column(Modifier.widthIn(min = 155.dp).width(IntrinsicSize.Max).fillMaxHeight().then(if (on) Modifier.background(MiSel).border(1.dp, MiBorder) else Modifier)
                    .clickable(enabled = !on) { onPick(x) }.padding(start = 10.4.dp, end = 8.dp).testTag("mi_card_${x.name}")) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                        Text(x.name, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = MiInk, maxLines = 1, modifier = Modifier.weight(1f).paddingFromBaseline(top = 17.1.dp))
                        expiries[x]?.let { nextIndexExpiry(it, now) }?.let { e ->
                            Box(Modifier.padding(start = 8.dp, bottom = 1.dp).background(Color(0xFFF5F6FB), RoundedCornerShape(2.dp)).padding(horizontal = 4.dp)) {
                                Text(expiryChip(e, today), fontSize = 10.sp, lineHeight = 14.sp, color = MiInk, maxLines = 1) }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val ink = pnlInk(q?.change, MiInk)
                        Text(Fmt.inr(q?.ltp), fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = ink, maxLines = 1, modifier = Modifier.paddingFromBaseline(top = 15.8.dp))
                        q?.change?.takeIf { it.signum() != 0 }?.let { MiTriangle(it.signum() > 0, ink, Modifier.padding(start = 4.dp, top = 4.dp).size(7.dp, 5.dp)) }
                        Text("${Fmt.signed(q?.change)} (${Fmt.pct(q?.changePct)})", fontSize = 12.sp, lineHeight = 16.sp, color = MiSub, maxLines = 1, softWrap = false,
                            modifier = Modifier.padding(start = 8.dp).paddingFromBaseline(top = 15.8.dp))
                    }
                }
            }
        }
    }
}

/** A solid ▲ or ▼ filling its box. */
@Composable
private fun MiTriangle(up: Boolean, c: Color, m: Modifier) = Canvas(m) {
    val (base, tip) = if (up) size.height to 0f else 0f to size.height
    drawPath(Path().apply { moveTo(0f, base); lineTo(size.width, base); lineTo(size.width / 2, tip); close() }, c)
}

/** "NIFTY" over "NIFTY50 [NSE]" on the left; the level with ▲/▼ over the change on the right. */
@Composable
private fun IndexHeader(u: Underlying, q: MarketQuote?) {
    val ink = pnlInk(q?.change, MiInk)
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.6.dp)) {
        Column(Modifier.weight(1f)) {
            Text(u.name, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = MiInk, modifier = Modifier.paddingFromBaseline(top = 32.3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(u.indexSymbol.substringAfter(':').removeSuffix("-INDEX"), fontSize = 10.sp, lineHeight = 14.sp, color = MiSub, modifier = Modifier.paddingFromBaseline(top = 17.1.dp))
                Box(Modifier.padding(start = 4.3.dp, top = 5.dp).background(MiBand, RoundedCornerShape(2.dp)).padding(horizontal = 3.dp)) {
                    Text(u.indexSymbol.substringBefore(':'), fontSize = 8.5.sp, lineHeight = 12.sp, color = MiInk)
                }
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(q?.ltp?.setScale(2, RoundingMode.HALF_UP)?.toPlainString() ?: "—", fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = ink, modifier = Modifier.paddingFromBaseline(top = 32.3.dp))
                q?.change?.takeIf { it.signum() != 0 }?.let { MiTriangle(it.signum() > 0, ink, Modifier.padding(start = 5.5.dp, top = 14.dp).size(6.7.dp, 5.5.dp)) } ?: Spacer(Modifier.width(12.2.dp))
                Spacer(Modifier.width(2.4.dp))
            }
            Text("${Fmt.signed(q?.change)} (${Fmt.pct(q?.changePct)})", fontSize = 10.sp, lineHeight = 14.sp, color = MiSub, modifier = Modifier.paddingFromBaseline(top = 17.1.dp))
        }
    }
}

/**
 * The index line, green when the range ends higher than it began and red otherwise, edge to edge; under it 1D…All (the open
 * one blue and underlined) and the Charts pill against the right edge. Each range is fetched once per provider.
 */
@Composable
private fun IndexChart(provider: MarketDataProvider, symbol: String, onCharts: () -> Unit) {
    var range by rememberSaveable { mutableStateOf(MiRangeKind.D1) }
    val cache = remember(provider, symbol) { mutableStateMapOf<MiRangeKind, List<Candle>>() }; var failed by remember(provider, symbol, range) { mutableStateOf(false) }
    LaunchedEffect(provider, symbol, range) { if (cache[range] == null) provider.candles(symbol, range.interval, range.days).fold({ cache[range] = range.trim(it) }, { failed = true }) }
    Box(Modifier.padding(start = 8.5.dp, end = 8.5.dp, top = 52.4.dp).fillMaxWidth().height(136.dp).testTag("mi_chart"), contentAlignment = Alignment.Center) {
        val closes = cache[range]?.map { it.close.toDouble() }
        when {
            closes != null && closes.size >= 2 -> Canvas(Modifier.fillMaxSize()) {
                val lo = closes.min(); val span = (closes.max() - lo).takeIf { it > 0 } ?: 1.0; val step = size.width / (closes.size - 1)
                val path = Path(); closes.forEachIndexed { i, v -> val x = i * step; val y = ((1 - (v - lo) / span) * size.height).toFloat(); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
                drawPath(path, if (closes.last() < closes.first()) AssetLoss else AssetGain, style = Stroke(1.3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            closes != null -> Text("No prices for this range", fontSize = 12.sp, color = MiRange)
            failed -> Text("Chart unavailable", fontSize = 12.sp, color = MiRange)
        }
    }
    Box(Modifier.fillMaxWidth().padding(top = 26.dp).height(26.dp)) {
        MiRangeKind.values().forEachIndexed { i, r -> val on = r == range
            // 50 dp apart, the first centred 17.7 dp in; the open one gets a 35.4 dp blue line 6 dp under its baseline.
            Box(Modifier.offset(x = (17.7f + 50f * i - 25f).dp).width(50.dp).fillMaxHeight().clickable { range = r }.testTag("mi_range_${r.label}"), contentAlignment = Alignment.TopCenter) {
                Text(r.label, fontSize = 10.sp, lineHeight = 14.sp, color = if (on) Accent else MiRange, fontWeight = if (on) FontWeight.Medium else FontWeight.Normal, modifier = Modifier.paddingFromBaseline(top = 12.6.dp))
                if (on) Box(Modifier.padding(top = 18.7.dp).size(35.4.dp, 1.2.dp).background(Accent))
            }
        }
        Row(Modifier.align(Alignment.TopEnd).padding(top = 2.dp).height(20.dp).clip(RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp)).background(MiPale).clickable(onClick = onCharts)
            .padding(start = 8.dp, end = 7.3.dp).testTag("mi_charts_pill"), verticalAlignment = Alignment.CenterVertically) {
            // Four corner brackets, as a "full screen" mark.
            Canvas(Modifier.size(10.4.dp)) { val w = 1.2.dp.toPx(); val a = 3.dp.toPx(); val s = size.width
                listOf(Offset(0f, 0f) to (1 to 1), Offset(s, 0f) to (-1 to 1), Offset(0f, s) to (1 to -1), Offset(s, s) to (-1 to -1)).forEach { (o, d) ->
                    drawLine(Accent, o, Offset(o.x + d.first * a, o.y), w, StrokeCap.Square); drawLine(Accent, o, Offset(o.x, o.y + d.second * a), w, StrokeCap.Square) }
            }
            Spacer(Modifier.width(5.dp))
            Text("Charts", fontSize = 10.sp, lineHeight = 14.sp, color = Accent)
        }
    }
}

/** Symbol over the name on the left; price with ▲/▼ over "-₹15.90 (-0.66%)" on the right. 55 dp. */
@Composable
private fun ListRow(it: MiItem, q: MarketQuote?, onClick: () -> Unit) {
    val ink = pnlInk(q?.change, MiInk)
    Row(Modifier.fillMaxWidth().height(54.9.dp).clickable(enabled = it.symbol.isNotEmpty(), onClick = onClick).padding(start = 13.4.dp, end = 14.6.dp).testTag("mi_row_${it.title}")) {
        Column(Modifier.weight(1f)) {
            Text(it.title, fontSize = 14.sp, lineHeight = 18.sp, color = MiInk, maxLines = 1, modifier = Modifier.paddingFromBaseline(top = 23.2.dp))
            Text(it.sub, fontSize = 10.sp, lineHeight = 14.sp, color = MiSub, maxLines = 1, modifier = Modifier.paddingFromBaseline(top = 20.8.dp))
        }
        Column(horizontalAlignment = Alignment.End) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Fmt.rupee(q?.ltp), fontSize = 14.sp, lineHeight = 18.sp, color = ink, maxLines = 1, modifier = Modifier.paddingFromBaseline(top = 23.2.dp))
                q?.change?.takeIf { c -> c.signum() != 0 }?.let { c -> MiTriangle(c.signum() > 0, ink, Modifier.padding(start = 5.dp, top = 11.dp).size(6.7.dp, 5.5.dp)) }
            }
            Text(q?.let { "${Fmt.rupee(it.change)} (${Fmt.pct(it.changePct)})" } ?: "—", fontSize = 10.sp, lineHeight = 14.sp, color = MiSub, maxLines = 1, modifier = Modifier.paddingFromBaseline(top = 20.8.dp))
        }
    }
}
