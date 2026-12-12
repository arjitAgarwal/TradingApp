package com.papertrade.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Spa
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.papertrade.app.AppContainer
import com.papertrade.app.data.market.Candle
import com.papertrade.app.data.market.CandleInterval
import com.papertrade.app.data.market.DataMode
import com.papertrade.app.ui.AppVM
import com.papertrade.app.ui.Fmt
import com.papertrade.app.ui.components.DemoBanner
import com.papertrade.app.ui.components.NavIcons
import com.papertrade.app.ui.theme.Accent
import com.papertrade.app.ui.theme.Demo
import com.papertrade.core.Dec
import com.papertrade.core.Fill
import com.papertrade.core.MarketHours
import com.papertrade.core.Position
import com.papertrade.core.Side
import java.math.BigDecimal
import java.time.Duration
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * One stock held, as the holding page shows it. Buy charges are spread over the shares still held (a sale takes its share of them
 * away), so the average traded price is the buy price plus charges per share, and Invested is what the shares cost with charges.
 * Shares added by hand have no trade, so no charges and no buy date: they count as short term and keep XIRR at NA.
 */
internal data class HoldingStats(
    val qty: Int, val avgNoCharges: BigDecimal, val charges: BigDecimal, val shortQty: Int, val longQty: Int, val handAdded: Int,
    val todayRealized: BigDecimal, val since: LocalDate?, val flows: List<Pair<LocalDate, BigDecimal>>,
) {
    val invested: BigDecimal get() = Dec.money(avgNoCharges * BigDecimal(qty) + charges)
    val atp: BigDecimal get() = if (qty == 0) BigDecimal.ZERO else Dec.div(invested, BigDecimal(qty))
    val chargesPerShare: BigDecimal get() = if (qty == 0) BigDecimal.ZERO else Dec.div(charges, BigDecimal(qty))
    /** XIRR in percent once the holding is a year old (NA before, as in the reference), from its trades and today's [value]. */
    fun xirrPct(value: BigDecimal, today: LocalDate): BigDecimal? {
        if (handAdded > 0 || since == null || since.isAfter(today.minusYears(1)) || qty == 0) return null
        return xirr(flows + (today to value), today)?.let { BigDecimal(it * 100).setScale(2, java.math.RoundingMode.HALF_UP) }
    }
}

/** [HoldingStats] of position [p] from its fills (any order; other instruments are ignored). [today] is the IST date. */
internal fun holdingStats(p: Position, fills: List<Fill>, today: LocalDate): HoldingStats {
    var held = 0; var chg = BigDecimal.ZERO; var realized = BigDecimal.ZERO
    val lots = ArrayDeque<Pair<LocalDate, Int>>(); val flows = ArrayList<Pair<LocalDate, BigDecimal>>()
    fills.filter { it.instrumentId == p.instrumentId }.sortedBy { it.time }.forEach { f ->
        val day = f.time.atZone(MarketHours.IST).toLocalDate()
        if (f.side == Side.BUY) {
            held += f.quantity; chg += f.charges; lots.addLast(day to f.quantity); flows += day to (f.price * BigDecimal(f.quantity) + f.charges).negate()
        } else {
            if (day == today) realized += f.realizedGross
            flows += day to (f.price * BigDecimal(f.quantity) - f.charges)
            val q = minOf(f.quantity, held)
            if (held > 0) chg -= Dec.div(chg * BigDecimal(q), BigDecimal(held))
            held -= q; var left = q
            while (left > 0 && lots.isNotEmpty()) { val (d, n) = lots.removeFirst(); if (n > left) { lots.addFirst(d to n - left); left = 0 } else left -= n }
            if (held == 0) { chg = BigDecimal.ZERO; lots.clear(); flows.clear() }
        }
    }
    val qty = p.quantity.coerceAtLeast(0)
    while (lots.sumOf { it.second } > qty) { val (d, n) = lots.removeFirst(); val over = lots.sumOf { it.second } + n - qty; if (n > over) lots.addFirst(d to n - over) }
    val fromFills = lots.sumOf { it.second }; val cutoff = today.minusYears(1)
    val long = lots.filter { it.first.isBefore(cutoff) }.sumOf { it.second }
    return HoldingStats(qty, p.avgPrice, if (qty == 0) BigDecimal.ZERO else Dec.money(chg), qty - long, long, qty - fromFills, realized,
        flows.firstOrNull()?.first, flows.toList())
}

/** Yearly rate r with sum(amount / (1 + r)^(days / 365)) = 0, by bisection; null when the flows have no root in -99.99% .. +10,000%. */
internal fun xirr(flows: List<Pair<LocalDate, BigDecimal>>, today: LocalDate): Double? {
    if (flows.size < 2) return null
    val t0 = flows.minOf { it.first }
    fun npv(r: Double) = flows.sumOf { (d, a) -> a.toDouble() / Math.pow(1 + r, ChronoUnit.DAYS.between(t0, d) / 365.0) }
    var lo = -0.9999; var hi = 100.0; var flo = npv(lo); val fhi = npv(hi)
    if (flo.isNaN() || fhi.isNaN() || flo * fhi > 0) return null
    repeat(200) { val mid = (lo + hi) / 2; val fm = npv(mid); if (fm * flo > 0) { lo = mid; flo = fm } else hi = mid }
    return (lo + hi) / 2
}

/** The chart's ranges: the candle interval behind each, the days to ask for, and how to cut the answer down to the range. */
private enum class ChartRange(val label: String, val interval: CandleInterval, val days: Long) {
    D1("1D", CandleInterval.M5, 5), W1("1W", CandleInterval.M15, 7), M1("1M", CandleInterval.H1, 30), Y1("1Y", CandleInterval.D1, 365), Y3("3Y", CandleInterval.D1, 1095);
    /** 1D is the latest session only; the rest are what the provider returned for the span. */
    fun trim(c: List<Candle>): List<Candle> {
        val last = c.maxByOrNull { it.time } ?: return c
        return when (this) {
            D1 -> last.time.atZone(MarketHours.IST).toLocalDate().let { d -> c.filter { it.time.atZone(MarketHours.IST).toLocalDate() == d } }
            W1 -> c.filter { !it.time.isBefore(last.time.minus(Duration.ofDays(7))) }
            else -> c
        }.sortedBy { it.time }
    }
}

// Light-theme inks measured from the reference; the dark theme falls back to the scheme.
@Composable private fun hInk() = if (isSystemInDarkTheme()) MaterialTheme.colorScheme.onSurface else Color(0xFF1B212A)
@Composable private fun hSlate() = if (isSystemInDarkTheme()) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF414E5F)
@Composable private fun hSub() = if (isSystemInDarkTheme()) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF535F6A)
@Composable private fun hPale() = if (isSystemInDarkTheme()) MaterialTheme.colorScheme.surfaceVariant else Color(0xFFF5F6FB)
@Composable private fun hLine() = if (isSystemInDarkTheme()) MaterialTheme.colorScheme.outlineVariant else Color(0xFFEAEBEF)
private val RangeGrey = Color(0xFFB2B7BF)
private val NoteInk = Color(0xFF2D3C4B)
private val InfoGrey = Color(0xFFAAB1BB)
private val RingInk = Color(0xFF2C3651)
private val BuyGreen = Color(0xFF008E74)
private val SellRed = Color(0xFFD54D4D)
private val LossRed = Color(0xFFD24B4A)
private val GainGreen = Color(0xFF009175)
private fun pnlColor(v: BigDecimal?, neutral: Color) = when { v == null || v.signum() == 0 -> neutral; v.signum() > 0 -> GainGreen; else -> LossRed }

/**
 * Portfolio > Equity > a stock held: a pinned header (symbol, name, live price), then the chart with its ranges, overall and today's
 * P&L, average price and charges, capital gains by holding period, quantities, Start SIP and dividends; pinned at the bottom the
 * watchlist / Stock Details / Charts / Start SIP pills over BUY and SELL. Look-only parts say "Coming soon".
 */
@Composable
fun HoldingScreen(c: AppContainer, vm: AppVM, symbol: String, nav: Nav) {
    val acc by vm.account.collectAsState(); val q = vm.quotes.collectAsState().value[symbol]; val lists by vm.watchlists.collectAsState()
    val settings by vm.settings.collectAsState(); val provider by vm.provider.collectAsState()
    var info by remember { mutableStateOf(vm.info(symbol)) }
    DisposableEffect(symbol) { vm.subscribe("holding", setOf(symbol)); onDispose { vm.unsubscribe("holding") } }
    LaunchedEffect(symbol) { if (info == null) vm.equityInfo(symbol).onSuccess { info = it; vm.register(it) } }
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snack.showSnackbar(it) } }
    val today = LocalDate.now(MarketHours.IST)
    val p = acc?.positions?.get(symbol) ?: Position(symbol)
    val st = remember(p, acc?.fills, today) { holdingStats(p, acc?.fills.orEmpty(), today) }
    var hidden by rememberSaveable { mutableStateOf(false) }; var showTrades by remember { mutableStateOf(false) }
    val soon = { vm.messages.tryEmit("Coming soon"); Unit }
    val name = symbol.substringAfter(':').removeSuffix("-EQ")
    val first = lists.firstOrNull(); val inList = first?.items?.any { it.symbol == symbol } == true
    val toggleWatch = {
        when {
            first == null -> vm.messages.tryEmit("Create a watchlist first")
            inList -> { vm.removeFromWatchlist(first.id, symbol); vm.messages.tryEmit("Removed from ${first.name}") }
            else -> { vm.addToWatchlist(first.id, symbol, info?.name ?: name); vm.messages.tryEmit("Added to ${first.name}") }
        }; Unit
    }
    if (showTrades) TradesDialog(acc?.fills.orEmpty().filter { it.instrumentId == symbol }, st) { showTrades = false }
    Scaffold(snackbarHost = { SnackbarHost(snack) }, containerColor = MaterialTheme.colorScheme.surface, topBar = {
        Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
            Spacer(Modifier.fillMaxWidth().background(if (settings.dataMode == DataMode.DEMO) Demo else MaterialTheme.colorScheme.surface).windowInsetsTopHeight(WindowInsets.statusBars))
            if (settings.dataMode == DataMode.DEMO) DemoBanner()
            HoldingHeader(name, info?.name, symbol.substringBefore(':', "NSE"), q, nav.back)
        }
    }, bottomBar = { HoldingBottomBar(inList, toggleWatch, { nav.stock(symbol) }, soon, { nav.order(symbol, Side.BUY) }, { nav.order(symbol, Side.SELL) }) }) { pad ->
        val ltp = q?.ltp ?: st.atp
        val mv = Dec.money(ltp * BigDecimal(st.qty)); val overall = mv - st.invested
        val overallPct = if (st.invested.signum() == 0) null else Dec.div(overall * BigDecimal(100), st.invested)
        val todayAmt = q?.prevClose?.let { pc -> Dec.money((ltp - pc) * BigDecimal(st.qty)) }
        val todayPct = q?.prevClose?.takeIf { it.signum() != 0 && st.qty != 0 }?.let { pc -> Dec.div(todayAmt!! * BigDecimal(100), pc * BigDecimal(st.qty)) }
        fun amt(v: BigDecimal, d: Int = 2) = if (hidden) "₹ ••••" else Fmt.rupee(v, d)
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).testTag("holding_page")) {
            Spacer(Modifier.height(7.5.dp))
            HoldingChart(provider, symbol)
            Spacer(Modifier.height(13.5.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp)) {
                Text("Overall " + if (overall.signum() < 0) "Loss" else "Gain", fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = hSlate())
                Spacer(Modifier.width(8.dp))
                Icon(if (hidden) NavIcons.eyeOff else NavIcons.eye, if (hidden) "Show amounts" else "Hide amounts", Modifier.size(17.5.dp).clip(CircleShape).clickable { hidden = !hidden }.testTag("holding_eye"), tint = hSlate())
            }
            Spacer(Modifier.height(4.dp))
            Text(buildAnnotatedString {
                withStyle(SpanStyle(color = pnlColor(overall, hInk()))) { append(if (hidden) "₹ ••••" else Fmt.rupee(overall.abs())) }
                overallPct?.let { append(" "); withStyle(SpanStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal, color = hSlate())) { append("(" + Fmt.pct(it) + ")") } }
            }, fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.padding(start = 16.dp).testTag("holding_overall"))
            Spacer(Modifier.height(17.5.dp))
            val ink = hInk()
            StatPair("Total Quantity", plain(st.qty.toString(), ink), "Avg Traded Price", plain(Fmt.rupee(st.atp), ink))
            Spacer(Modifier.height(17.dp))
            StatPair("Invested", plain(amt(st.invested, 0), ink), "Market Value", plain(amt(mv, 0), ink))
            Spacer(Modifier.height(17.dp))
            val slate = hSlate()
            StatPair("Today's " + if ((todayAmt ?: BigDecimal.ZERO).signum() < 0) "Loss" else "Gain",
                buildAnnotatedString {
                    withStyle(SpanStyle(color = pnlColor(todayAmt, ink))) { append(todayAmt?.let { amt(it) } ?: "—") }
                    todayPct?.let { append(" "); withStyle(SpanStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal, color = slate)) { append("(" + Fmt.pct(it) + ")") } }
                },
                "Today's Realized " + if (st.todayRealized.signum() < 0) "Loss" else "Gain", plain(amt(st.todayRealized), pnlColor(st.todayRealized, ink)))
            Spacer(Modifier.height(15.5.dp))
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), thickness = 1.dp, color = hLine())
            XirrRow(st.xirrPct(mv, today)) { vm.messages.tryEmit("XIRR is this stock's yearly return from its trades. It shows once you have held it for a year.") }
            Gap(8.dp)
            AvgPriceSection(st, hidden)
            Gap(8.dp)
            CapitalGains(st, overall, hidden) { showTrades = true }
            Gap(8.dp)
            QuantitySection(st.qty, soon)
            Gap(6.dp)
            Box(Modifier.clip(RoundedCornerShape(3.dp))) { PromoRow({ SipIcon() }, "Start SIP", "Invest regularly, grow steadily", "START NOW", soon, "holding_sip", textBottom = 2.5.dp, buttonDy = 0.5.dp) }
            Gap(8.dp)
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 17.5.dp, bottom = 15.5.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Dividend Earned", fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = hSlate())
                    Spacer(Modifier.height(4.5.dp))
                    Text("Check dividend received on $name", fontSize = 12.sp, lineHeight = 16.sp, color = hSlate(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text("VIEW", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = Accent, modifier = Modifier.offset(y = 1.5.dp).clickable(onClick = soon).testTag("dividend_view"))
            }
            Gap(8.dp)
        }
    }
}

private fun plain(s: String, c: Color) = buildAnnotatedString { withStyle(SpanStyle(color = c)) { append(s) } }

/** A pale strip between the white sections. */
@Composable private fun Gap(h: androidx.compose.ui.unit.Dp) = Spacer(Modifier.fillMaxWidth().height(h).background(hPale()))

/** Header, 72 dp: back arrow, symbol over "Name • NSE", and on the right the price with a ▲ / ▼ over the day's change. */
@Composable
private fun HoldingHeader(symbol: String, fullName: String?, exchange: String, q: com.papertrade.app.data.market.MarketQuote?, onBack: () -> Unit) {
    val up = (q?.change ?: BigDecimal.ZERO).signum() >= 0; val tint = if (q?.change == null) hInk() else if (up) GainGreen else LossRed
    Row(Modifier.fillMaxWidth().height(72.dp)) {
        Box(Modifier.padding(top = 11.75.dp).size(48.dp).clip(CircleShape).clickable(onClick = onBack).testTag("holding_back"), contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", Modifier.size(24.dp), tint = hSlate())
        }
        Spacer(Modifier.width(3.5.dp))
        Column(Modifier.weight(1f).padding(top = 17.5.dp)) {
            Text(symbol, fontSize = 16.sp, lineHeight = 20.sp, color = hInk(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.5.dp))
            Text("${fullName ?: symbol} • $exchange", fontSize = 10.sp, lineHeight = 14.sp, color = hSub(), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(Modifier.padding(top = 17.5.dp, end = 16.dp, start = 8.dp), horizontalAlignment = Alignment.End) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Fmt.rupee(q?.ltp), fontSize = 16.sp, lineHeight = 20.sp, color = tint, maxLines = 1, modifier = Modifier.testTag("holding_ltp"))
                if (q?.change != null) Canvas(Modifier.size(16.dp, 7.dp)) { // an 11 x 7 dp solid triangle in a 16 dp box
                    val x0 = (size.width - 11.dp.toPx()) / 2; val x1 = x0 + 11.dp.toPx(); val h = size.height
                    drawPath(Path().apply { if (up) { moveTo(x0, h); lineTo(x1, h); lineTo((x0 + x1) / 2, 0f) } else { moveTo(x0, 0f); lineTo(x1, 0f); lineTo((x0 + x1) / 2, h) }; close() }, tint)
                } else Spacer(Modifier.width(16.dp))
            }
            Spacer(Modifier.height(4.5.dp))
            Text("${Fmt.signed(q?.change)} (${Fmt.pct(q?.changePct)})", fontSize = 10.sp, lineHeight = 14.sp, color = hSub(), maxLines = 1)
        }
    }
}

/**
 * The chart card: a plain line through the closes, red when the range ends lower than it began, green otherwise, and the ranges under
 * it with the selected one blue and underlined. Each range is fetched once per provider (3Y takes three requests on FYERS).
 */
@Composable
private fun HoldingChart(provider: com.papertrade.app.data.market.MarketDataProvider, symbol: String) {
    var range by rememberSaveable { mutableStateOf(ChartRange.W1) }
    val cache = remember(provider, symbol) { mutableStateMapOf<ChartRange, List<Candle>>() }; var failed by remember(provider, symbol) { mutableStateOf<String?>(null) }
    LaunchedEffect(provider, symbol, range) {
        if (cache[range] == null) { failed = null; provider.candles(symbol, range.interval, range.days).fold({ cache[range] = range.trim(it) }, { failed = it.message ?: "Chart unavailable" }) }
    }
    val shape = RoundedCornerShape(8.dp)
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(256.dp).clip(shape).border(1.dp, hLine(), shape).testTag("holding_chart")) {
        Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 41.5.dp).fillMaxWidth().height(153.5.dp), contentAlignment = Alignment.Center) {
            val closes = cache[range]?.map { it.close.toDouble() }
            when {
                closes != null && closes.size >= 2 -> {
                    val color = if (closes.last() < closes.first()) SellRed else GainGreen
                    Canvas(Modifier.fillMaxSize()) {
                        val lo = closes.min(); val span = (closes.max() - lo).takeIf { it > 0 } ?: 1.0; val step = size.width / (closes.size - 1)
                        val path = Path(); closes.forEachIndexed { i, v -> val x = i * step; val y = ((1 - (v - lo) / span) * size.height).toFloat(); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
                        drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
                closes != null -> Text("No prices for this range", fontSize = 12.sp, color = RangeGrey)
                failed != null -> Text("Chart unavailable", fontSize = 12.sp, color = RangeGrey)
            }
        }
        Spacer(Modifier.height(25.dp))
        Row(Modifier.padding(horizontal = 15.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ChartRange.values().forEach { r -> val on = r == range; val line = Accent
                Text(r.label, fontSize = 12.sp, lineHeight = 16.sp, color = if (on) Accent else RangeGrey, modifier = Modifier
                    .drawBehind { if (on) { val w = 40.dp.toPx(); drawRect(line, Offset((size.width - w) / 2, 18.25.dp.toPx()), Size(w, 1.25.dp.toPx())) } }
                    .clickable { range = r }.testTag("range_${r.label}"))
            }
        }
    }
}

/** Two label-over-value cells; the second column starts at 196 dp. */
@Composable
private fun StatPair(l1: String, v1: androidx.compose.ui.text.AnnotatedString, l2: String, v2: androidx.compose.ui.text.AnnotatedString) {
    Row(Modifier.padding(horizontal = 16.dp)) {
        listOf(l1 to v1, l2 to v2).forEachIndexed { i, (l, v) ->
            Column(if (i == 0) Modifier.width(180.dp) else Modifier.weight(1f)) {
                Text(l, fontSize = 14.sp, lineHeight = 18.sp, color = hSlate(), maxLines = 1)
                Spacer(Modifier.height(3.dp))
                Text(v, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
        }
    }
}

/** XIRR row, 65 dp: the dashed ring with a blue %, the title with a grey info dot, and the rate (NA under a year) in blue on the right. */
@Composable
private fun XirrRow(rate: BigDecimal?, onInfo: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(65.dp).padding(start = 20.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(24.dp)) {
            val sw = 1.25.dp.toPx(); val r = size.minDimension / 2 - sw / 2; val tl = Offset(size.width / 2 - r, size.height / 2 - r); val sz = Size(2 * r, 2 * r)
            drawArc(RingInk, -80f, 260f, false, tl, sz, style = Stroke(sw)) // solid from the top round to the left
            listOf(188f, 214f, 240f).forEach { a -> drawArc(RingInk, a, 14f, false, tl, sz, style = Stroke(sw)) } // three dashes on the upper left
            val c = center; val d = 3.2.dp.toPx(); val dot = 1.6.dp.toPx(); val pw = 1.2.dp.toPx()
            drawCircle(Accent, dot, Offset(c.x - d * 0.75f, c.y - d * 0.75f), style = Stroke(pw)); drawCircle(Accent, dot, Offset(c.x + d * 0.75f, c.y + d * 0.75f), style = Stroke(pw))
            drawLine(Accent, Offset(c.x + d, c.y - d), Offset(c.x - d, c.y + d), pw, cap = StrokeCap.Round)
        }
        Spacer(Modifier.width(12.dp))
        Text("XIRR for This Stock", fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = hInk(), modifier = Modifier.offset(y = 1.dp))
        Spacer(Modifier.width(4.dp))
        Box(Modifier.size(14.dp).clip(CircleShape).background(InfoGrey).clickable(onClick = onInfo).testTag("xirr_info"), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) { val w = 1.6.dp.toPx(); val cx = size.width / 2
                drawCircle(Color.White, w * 0.6f, Offset(cx, 3.9.dp.toPx())); drawLine(Color.White, Offset(cx, 6.2.dp.toPx()), Offset(cx, 10.4.dp.toPx()), w, cap = StrokeCap.Round) }
        }
        Spacer(Modifier.weight(1f))
        Text(rate?.let { Fmt.pct(it) } ?: "NA", fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, color = Accent, modifier = Modifier.offset(y = 1.dp).testTag("xirr_value"))
    }
}

/** Average Traded Price (with charges) and its two parts, with the charges note under them. */
@Composable
private fun AvgPriceSection(st: HoldingStats, hidden: Boolean) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 13.5.dp, bottom = 15.5.dp)) {
        Text("Average Traded Price", fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = hSlate())
        Spacer(Modifier.height(4.dp))
        Text(Fmt.rupee(st.atp), fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, color = hInk(), modifier = Modifier.testTag("holding_atp"))
        Spacer(Modifier.height(21.dp))
        Row {
            listOf("Avg. Price Without Charges" to Fmt.rupee(st.avgNoCharges), "Charges Per Share" to (if (hidden) "₹ ••••" else Fmt.rupee(st.chargesPerShare))).forEachIndexed { i, (l, v) ->
                Column(if (i == 0) Modifier.width(180.dp) else Modifier.weight(1f)) {
                    Text(l, fontSize = 12.sp, lineHeight = 16.sp, color = hSlate(), maxLines = 1)
                    Spacer(Modifier.height(5.dp))
                    Text(v, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = hInk(), maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(12.5.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val noteInk = if (isSystemInDarkTheme()) hInk() else NoteInk
            Icon(Icons.Outlined.Info, null, Modifier.offset(x = (-1).dp).size(12.6.dp), tint = noteInk); Spacer(Modifier.width(2.5.dp))
            Text("Charges do not reflect for today’s buy quantity", fontSize = 12.sp, lineHeight = 16.sp, color = noteInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Capital Gains: short-term (held a year or less) and long-term cards that scroll sideways; Value is that part of the overall P&L. */
@Composable
private fun CapitalGains(st: HoldingStats, overall: BigDecimal, hidden: Boolean, onAll: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 13.5.dp, bottom = 16.dp)) {
        Row(Modifier.padding(horizontal = 16.dp)) {
            Text("Capital Gains", fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = hSlate(), modifier = Modifier.weight(1f))
            Text("VIEW ALL TRANSACTIONS", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = Accent, modifier = Modifier.offset(x = 1.dp, y = (-0.4).dp).clickable(onClick = onAll).testTag("view_all_transactions"))
        }
        Spacer(Modifier.height(11.5.dp))
        Row(Modifier.padding(horizontal = 16.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf("Short Term" to st.shortQty, "Long Term" to st.longQty).forEach { (title, n) ->
                val v = if (st.qty == 0) BigDecimal.ZERO else Dec.money(Dec.div(overall * BigDecimal(n), BigDecimal(st.qty)))
                GainCard(title, n, if (hidden) "₹ ••••" else Fmt.rupee(v), pnlColor(v, hInk()))
            }
        }
    }
}

/** One 220 dp card: a white head with the term over a pale foot with Quantity and Value. */
@Composable
private fun GainCard(title: String, qty: Int, value: String, valueColor: Color) {
    val shape = RoundedCornerShape(8.dp); val line = Color(0xFFE9EBF0).takeUnless { isSystemInDarkTheme() } ?: MaterialTheme.colorScheme.outlineVariant
    // The outline goes round the white head only; the pale foot has none.
    Column(Modifier.width(220.dp).clip(shape).testTag("gain_card_$title")) {
        Box(Modifier.fillMaxWidth().height(40.5.dp).border(1.dp, line, RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)).padding(start = 8.dp, top = 13.dp)) { Text(title, fontSize = 12.sp, lineHeight = 16.sp, color = hInk()) }
        Column(Modifier.fillMaxWidth().background(hPale()).padding(start = 8.dp, end = 7.5.dp, top = 9.dp, bottom = 7.5.dp)) {
            Row { Text("Quantity", fontSize = 12.sp, lineHeight = 16.sp, color = hInk(), modifier = Modifier.weight(1f)); Text("Value", fontSize = 12.sp, lineHeight = 16.sp, color = hInk()) }
            Spacer(Modifier.height(5.dp))
            Row { Text(qty.toString(), fontSize = 14.sp, lineHeight = 18.sp, color = hInk(), modifier = Modifier.weight(1f)); Text(value, fontSize = 14.sp, lineHeight = 18.sp, color = valueColor, maxLines = 1) }
        }
    }
}

/** Total Quantity with the open Settled Quantity row (tap folds it): every share is free, as nothing settles in paper trading. */
@Composable
private fun QuantitySection(qty: Int, onPledge: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(true) }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 13.5.dp, bottom = 15.5.dp)) {
        Text("Total Quantity", fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = hSlate())
        Spacer(Modifier.height(4.dp))
        Text(qty.toString(), fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, color = hInk())
        Spacer(Modifier.height(19.dp))
        Row(Modifier.fillMaxWidth().clickable { open = !open }.testTag("settled_row"), verticalAlignment = Alignment.CenterVertically) {
            Text("Settled Quantity", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = hInk(), modifier = Modifier.weight(1f))
            val c = hInk()
            Canvas(Modifier.offset(y = (-0.8).dp).size(16.dp, 6.dp)) { // a 10 x 6 dp chevron, up when open
                val x0 = 3.75.dp.toPx(); val x1 = 12.25.dp.toPx(); val h = size.height; val sw = 1.5.dp.toPx()
                val path = Path().apply { if (open) { moveTo(x0, h - sw / 2); lineTo((x0 + x1) / 2, sw / 2); lineTo(x1, h - sw / 2) } else { moveTo(x0, sw / 2); lineTo((x0 + x1) / 2, h - sw / 2); lineTo(x1, sw / 2) } }
                drawPath(path, c, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        if (open) {
            Spacer(Modifier.height(14.5.dp))
            Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val slate = hSlate()
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(color = slate)) { append("Free Quantity ") }
                    withStyle(SpanStyle(color = Accent, fontWeight = FontWeight.Normal, textDecoration = TextDecoration.Underline)) { append("Pledge") }
                }, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.width(206.dp).clickable(onClick = onPledge))
                Text(":", fontSize = 12.sp, lineHeight = 16.sp, color = hSlate())
                Spacer(Modifier.weight(1f))
                Text(qty.toString(), fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = hInk())
            }
        }
    }
}

/** Pinned bottom: a hairline, the sideways pills (watchlist star, Stock Details, Charts, Start SIP), then BUY and SELL. */
@Composable
private fun HoldingBottomBar(inList: Boolean, onWatch: () -> Unit, onDetails: () -> Unit, onSoon: () -> Unit, onBuy: () -> Unit, onSell: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).navigationBarsPadding()) {
        HorizontalDivider(thickness = 1.dp, color = hLine())
        Spacer(Modifier.height(12.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(48.dp, 36.dp).clip(RoundedCornerShape(50)).background(hPale()).clickable(onClick = onWatch).testTag("pill_watch"), contentAlignment = Alignment.Center) { StarPlus(inList) }
            Pill({ DocIcon() }, "Stock Details", onDetails, "pill_details")
            Pill({ ChartsIcon() }, "Charts", onSoon, "pill_charts")
            Pill({ Icon(Icons.Outlined.Spa, null, Modifier.size(16.dp), tint = Accent) }, "Start SIP", onSoon, "pill_sip")
        }
        Spacer(Modifier.height(12.5.dp))
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Triple("BUY", BuyGreen, onBuy), Triple("SELL", SellRed, onSell)).forEach { (label, color, go) ->
                Box(Modifier.weight(1f).height(51.dp).clip(RoundedCornerShape(4.dp)).background(color).clickable(onClick = go).testTag("holding_${label.lowercase()}"), contentAlignment = Alignment.Center) {
                    Text(label, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = Color.White, modifier = Modifier.offset(y = 1.dp))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun Pill(icon: @Composable () -> Unit, label: String, onClick: () -> Unit, tag: String) {
    Row(Modifier.height(36.dp).clip(RoundedCornerShape(50)).background(hPale()).clickable(onClick = onClick).padding(start = 16.dp, end = 22.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(16.dp).offset(y = 0.5.dp), contentAlignment = Alignment.Center) { icon() }; Spacer(Modifier.width(8.dp))
        Text(label, fontSize = 12.sp, lineHeight = 16.sp, color = Accent, maxLines = 1, modifier = Modifier.offset(y = 1.dp))
    }
}

/** The watchlist mark from the reference, fitted to it at 2 px/dp: a rounded outline star left open at its lower right, where a small plus sits.
 *  Once the stock is in the watchlist the same star is drawn whole and solid, without the plus. */
@Composable
private fun StarPlus(filled: Boolean) = Canvas(Modifier.size(16.dp)) {
    val u = 1.dp.toPx(); val sw = 1.1f * u
    fun o(x: Float, y: Float) = Offset(x * u, y * u)
    val apex = o(8f, 1.25f); val uli = o(5.68f, 4.97f); val uri = o(10.32f, 4.97f); val lt = o(1.33f, 6.07f); val rt = o(14.67f, 6.07f)
    val lli = o(4.18f, 9.5f); val lri = o(11.82f, 9.5f); val bl = o(3.9f, 13.94f); val br = o(12.1f, 13.94f); val ib = o(8f, 12.1f)
    // A rounded point: run to 1.5 dp before the corner, then curve round it to 1.5 dp after.
    fun Path.tip(from: Offset, v: Offset, to: Offset) {
        val d = 1.5f * u; val a = v + (from - v) * (d / (from - v).getDistance()); val b = v + (to - v) * (d / (to - v).getDistance()); lineTo(a.x, a.y); quadraticTo(v.x, v.y, b.x, b.y)
    }
    if (filled) {
        val star = Path().apply { moveTo(uli.x, uli.y); tip(uli, apex, uri); lineTo(uri.x, uri.y); tip(uri, rt, lri); lineTo(lri.x, lri.y); tip(lri, br, ib); lineTo(ib.x, ib.y); tip(ib, bl, lli); lineTo(lli.x, lli.y); tip(lli, lt, uli); close() }
        drawPath(star, Accent); drawPath(star, Accent, style = Stroke(sw, join = StrokeJoin.Round))
    } else {
        val start = bl + (ib - bl) * 0.856f; val end = rt + (lri - rt) * 0.43f
        drawPath(Path().apply { moveTo(start.x, start.y); tip(start, bl, lli); lineTo(lli.x, lli.y); tip(lli, lt, uli); lineTo(uli.x, uli.y); tip(uli, apex, uri); lineTo(uri.x, uri.y); tip(uri, rt, end); lineTo(end.x, end.y) },
            Accent, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        val c = o(11.35f, 11.1f); val h = 1.8f * u
        drawLine(Accent, Offset(c.x - h, c.y), Offset(c.x + h, c.y), sw, cap = StrokeCap.Round); drawLine(Accent, Offset(c.x, c.y - h), Offset(c.x, c.y + h), sw, cap = StrokeCap.Round)
    }
}

/** A page outline, 11 x 13 dp, with three lines (the last one short). */
@Composable
private fun DocIcon() = Canvas(Modifier.size(11.dp, 13.dp)) {
    val sw = 1.2.dp.toPx(); drawRoundRect(Accent, Offset(sw / 2, sw / 2), Size(size.width - sw, size.height - sw), CornerRadius(1.5.dp.toPx()), style = Stroke(sw))
    listOf(0.32f to 0.72f, 0.5f to 0.72f, 0.68f to 0.5f).forEach { (y, x1) -> drawLine(Accent, Offset(size.width * 0.28f, size.height * y), Offset(size.width * x1, size.height * y), sw, cap = StrokeCap.Round) }
}

/** Three short bars with a small ring above each at different heights (a slider mark), 11 x 11.5 dp. */
@Composable
private fun ChartsIcon() = Canvas(Modifier.size(11.dp, 11.5.dp)) {
    val sw = 1.2.dp.toPx(); val r = 1.3.dp.toPx()
    listOf(0.12f to 0.30f, 0.5f to 0.48f, 0.88f to 0.16f).forEach { (x, ring) ->
        val cx = size.width * x; val cy = size.height * ring
        drawCircle(Accent, r, Offset(cx, cy), style = Stroke(sw)); drawLine(Accent, Offset(cx, cy + r + 1.6.dp.toPx()), Offset(cx, size.height - sw / 2), sw, cap = StrokeCap.Round)
    }
}

private val TradeDate = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** VIEW ALL TRANSACTIONS: this stock's trades, newest first, and the shares added by hand (no trade behind them). */
@Composable
private fun TradesDialog(fills: List<Fill>, st: HoldingStats, onClose: () -> Unit) {
    AlertDialog(onDismissRequest = onClose, confirmButton = { TextButton(onClose) { Text("Close") } }, title = { Text("Transactions", fontSize = 16.sp) }, text = {
        LazyColumn(Modifier.heightIn(max = 360.dp).testTag("trades_list")) {
            if (fills.isEmpty() && st.handAdded == 0) item { Text("No trades in this stock yet.", fontSize = 14.sp) }
            items(fills.sortedByDescending { it.time }, key = { it.id }) { f ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(TradeDate.format(f.time.atZone(MarketHours.IST)), fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text(if (f.side == Side.BUY) "BUY" else "SELL", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = if (f.side == Side.BUY) BuyGreen else SellRed, modifier = Modifier.width(44.dp))
                    Text("${f.quantity} × ${Fmt.rupee(f.price)}", fontSize = 13.sp)
                }
            }
            if (st.handAdded > 0) item { Text("${st.handAdded} shares added by hand, with no trade behind them.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp)) }
        }
    })
}
