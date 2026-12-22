package com.papertrade.app.ui.screens

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.CandlestickChart
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.foundation.background
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Receipt
import androidx.compose.material.icons.outlined.Spa
import androidx.compose.foundation.border
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import com.papertrade.app.ui.theme.Accent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.papertrade.app.data.market.DataMode
import com.papertrade.app.data.market.LiveSource
import com.papertrade.app.data.repo.AppSettings
import com.papertrade.app.data.repo.LoginState
import com.papertrade.app.ui.AppVM
import com.papertrade.app.ui.Fmt
import com.papertrade.app.ui.components.*
import com.papertrade.app.ui.theme.Gain
import com.papertrade.app.ui.theme.Loss
import com.papertrade.app.ui.theme.Warn
import com.papertrade.core.*
import java.math.BigDecimal

private fun name(vm: AppVM, id: String) = vm.info(id)?.let { it.name.takeIf { n -> it.segment != Segment.EQUITY } ?: id.substringAfter(':').removeSuffix("-EQ") } ?: id

/** The Orders page's chips. Every order sits under exactly one: a cancelled order that got some fills counts as executed. */
private enum class OrderTab(val label: String, val hint: String) {
    PENDING("Pending", "Please place a new order"), EXECUTED("Executed", "Please place a new order"),
    REJECTED("Rejected", "Rejected orders show up here"), CANCELLED("Cancelled", "Cancelled orders show up here");
    companion object {
        fun of(o: Order) = when {
            o.status.isActive || o.status == OrderStatus.CREATED -> PENDING
            o.filledQuantity > 0 -> EXECUTED
            o.status == OrderStatus.REJECTED -> REJECTED
            else -> CANCELLED
        }
    }
}

/**
 * Orders by status (every day's): a row of chips (Pending first), then a filter (buy / sell) and a search over that chip's orders. A chip with no
 * orders shows a drawing, "View order history" (every order, newest first) and "View trading ideas".
 */
@Composable
fun OrdersScreen(vm: AppVM) {
    val acc by vm.account.collectAsState(); val quotes by vm.quotes.collectAsState(); var sel by remember { mutableStateOf<Order?>(null) }
    var tab by rememberSaveable { mutableStateOf(OrderTab.PENDING) }; var history by rememberSaveable { mutableStateOf(false) }
    var side by rememberSaveable { mutableStateOf<Side?>(null) }; var searching by rememberSaveable { mutableStateOf(false) }; var query by rememberSaveable { mutableStateOf("") }
    val all = (acc?.orders?.values ?: emptyList()).sortedByDescending { it.createdAt }
    androidx.activity.compose.BackHandler(history) { history = false }
    if (history) Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ history = false }, Modifier.testTag("history_back")) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to orders", tint = titleInk()) }
            Text("Order History", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = titleInk())
        }
        if (all.isEmpty()) Box(Modifier.weight(1f)) { EmptyState(Icons.Outlined.Inventory2, "You have no orders", "Orders you place show up here.") }
        else LazyColumn(Modifier.weight(1f)) { items(all, key = { it.id }) { o -> OrderRow(vm, o, quotes[o.instrumentId]) { sel = o } } }
    } else Column(Modifier.fillMaxSize()) {
        // The chips scroll sideways and are cut off 12 dp from the right edge.
        Row(Modifier.fillMaxWidth().padding(end = 12.dp, top = 15.dp).horizontalScroll(rememberScrollState()).padding(start = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OrderTab.values().forEach { t -> OrderChip(t.label, t == tab) { tab = t } }
        }
        val mine = all.filter { OrderTab.of(it) == tab }
        // Nothing here: the drawing starts level with the two icons, which scroll along with it.
        if (mine.isEmpty() && !searching) Box(Modifier.weight(1f).fillMaxWidth()) {
            NoOrders(tab, onHistory = { history = true }, onIdeas = { vm.messages.tryEmit("Trading ideas are coming soon") }) { OrdersToolbar(side, { side = it }) { searching = true } }
        } else {
            OrdersToolbar(side, { side = it }) { searching = !searching; if (!searching) query = "" }
            if (searching) OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("Search orders") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("orders_query"))
            val shown = mine.filter { (side == null || it.side == side) && (query.isBlank() || name(vm, it.instrumentId).contains(query.trim(), ignoreCase = true)) }
            LazyColumn(Modifier.weight(1f)) {
                items(shown, key = { it.id }) { o -> OrderRow(vm, o, quotes[o.instrumentId]) { sel = o } }
                if (shown.isEmpty()) item { Text("No orders match", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
            }
        }
    }
    sel?.let { o0 -> val o = acc?.orders?.get(o0.id) ?: o0; val fills = acc?.fills?.filter { it.orderId == o.id } ?: emptyList()
        AlertDialog(onDismissRequest = { sel = null }, title = { Text("Order ${o.id}") }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            StatRow("Instrument", o.instrumentId); StatRow("Side / type", "${o.side} ${o.type}"); StatRow("Quantity", "${o.filledQuantity} of ${o.quantity}"); StatRow("Limit price", Fmt.inr(o.limitPrice))
            StatRow("Average fill", Fmt.inr(o.avgFillPrice)); StatRow("Status", o.status.name); StatRow("Placed", Fmt.time(o.createdAt)); StatRow("Executed", Fmt.time(o.executedAt))
            fills.forEach { StatRow("Fill ${it.quantity} @ ${Fmt.inr(it.price)}", "charges ${Fmt.rupee(it.charges)}") }
            o.rejectReason?.let { Text(it, color = MaterialTheme.colorScheme.error) } } },
            confirmButton = { if (o.status.isActive || o.status == OrderStatus.CREATED) TextButton({ vm.cancel(o.id); sel = null }, modifier = Modifier.testTag("cancel_order")) { Text("Cancel order") } else TextButton({ sel = null }) { Text("Close") } },
            dismissButton = { if (o.status.isActive) TextButton({ sel = null }) { Text("Close") } })
    }
}

/** A status chip, 32.5 dp tall: blue outline and label when selected, else a pale outline and dark label. */
@Composable
private fun OrderChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val dark = androidx.compose.foundation.isSystemInDarkTheme(); val shape = RoundedCornerShape(4.dp)
    Box(Modifier.height(32.5.dp).clip(shape).border(1.dp, if (selected) Accent else if (dark) MaterialTheme.colorScheme.outlineVariant else Color(0xFFE9EBF0), shape)
        .clickable(onClick = onClick).padding(horizontal = 16.dp).testTag("orders_$text"), contentAlignment = Alignment.Center) {
        Text(text, fontSize = 14.sp, lineHeight = 20.sp, color = if (selected) Accent else titleInk(), maxLines = 1, softWrap = false)
    }
}

/** The filter (all / buy / sell) and search icons, 40 dp apart, over a 52 dp row. */
@Composable
private fun OrdersToolbar(side: Side?, onSide: (Side?) -> Unit, onSearch: () -> Unit) {
    var menu by remember { mutableStateOf(false) }; fun label(s: Side?) = when (s) { null -> "All orders"; Side.BUY -> "Buy"; Side.SELL -> "Sell" }
    Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 8.25.dp, top = 11.8.dp), verticalAlignment = Alignment.Top) {
        Box {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(50)).clickable { menu = true }.testTag("orders_filter"), contentAlignment = Alignment.Center) { Icon(NavIcons.sliders, "Filter orders", tint = Accent) }
            DropdownMenu(menu, { menu = false }) {
                listOf(null, Side.BUY, Side.SELL).forEach { s -> DropdownMenuItem({ Text(label(s), fontWeight = if (s == side) FontWeight.SemiBold else FontWeight.Normal) }, { onSide(s); menu = false }) }
            }
        }
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(50)).clickable(onClick = onSearch).testTag("orders_find"), contentAlignment = Alignment.Center) { Icon(NavIcons.search, "Search orders", tint = Accent) }
        if (side != null) Text(label(side), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp).align(Alignment.CenterVertically))
    }
}

/** A chip with no orders: the parcel drawing, "No Pending Orders", a hint and two links. */
@Composable
private fun NoOrders(tab: OrderTab, onHistory: () -> Unit, onIdeas: () -> Unit, toolbar: @Composable () -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("empty_state"), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth()) { Box(Modifier.align(Alignment.TopCenter).padding(top = 17.dp)) { NoOrdersArt() }; toolbar() }
        Text("No ${tab.label} Orders", fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, color = titleInk(), modifier = Modifier.paddingFromBaseline(top = 56.5.dp, bottom = 10.dp))
        Text(tab.hint, fontSize = 14.sp, lineHeight = 20.sp, color = subInk(), modifier = Modifier.paddingFromBaseline(top = 26.4.dp, bottom = 8.dp))
        Spacer(Modifier.height(20.dp)); val shape = RoundedCornerShape(4.dp)
        Box(Modifier.size(219.dp, 51.dp).clip(shape).border(1.dp, Accent, shape).clickable(onClick = onHistory).testTag("order_history"), contentAlignment = Alignment.Center) {
            Text("VIEW ORDER HISTORY", fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, color = Accent)
        }
        Spacer(Modifier.height(18.dp))
        // Trading ideas aren't built yet.
        Box(Modifier.height(40.dp).clip(shape).clickable(onClick = onIdeas).padding(horizontal = 12.dp).testTag("trading_ideas"), contentAlignment = Alignment.Center) {
            Text("VIEW TRADING IDEAS", fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, color = Accent)
        }
        Spacer(Modifier.height(16.dp))
    }

/** Inks of the empty-orders drawing: the parcel's outline (and the paper plane), its lid, the pale parts and the dashed trail. */
private val ParcelLine = Color(0xFF97A9FD); private val ParcelLid = Color(0xFFE0E6FE); private val ParcelPale = Color(0xFFE3E7FF); private val ParcelTrail = Color(0xFFD5DAF5)

/**
 * The empty Orders drawing, 160 x 134 dp: a parcel with a tape strip, a green tick and a label, and a paper plane that left it along a
 * dashed, looping trail; two rings and two dots around. Drawn on a 320 x 268 grid, one unit per screen pixel at 2 px/dp.
 */
@Composable
private fun NoOrdersArt() = androidx.compose.foundation.Canvas(Modifier.size(160.dp, 134.dp)) {
    val k = size.width / 320f; val round = androidx.compose.ui.graphics.StrokeCap.Round
    fun o(x: Float, y: Float) = androidx.compose.ui.geometry.Offset(x * k, y * k)
    fun stroke(w: Float) = androidx.compose.ui.graphics.drawscope.Stroke(w * k, cap = round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
    fun poly(vararg p: Float, close: Boolean = true) = androidx.compose.ui.graphics.Path().apply { moveTo(p[0] * k, p[1] * k); for (i in 2 until p.size step 2) lineTo(p[i] * k, p[i + 1] * k); if (close) close() }
    fun box(c: Color, x0: Float, y0: Float, x1: Float, y1: Float, r: Float, w: Float? = null) = drawRoundRect(c, o(x0, y0), androidx.compose.ui.geometry.Size((x1 - x0) * k, (y1 - y0) * k),
        androidx.compose.ui.geometry.CornerRadius(r * k), style = w?.let(::stroke) ?: androidx.compose.ui.graphics.drawscope.Fill)
    // The lid, then the front: square at the top, rounded at the bottom.
    val lid = poly(36f, 130.5f, 70.5f, 121f, 258.5f, 121f, 292.6f, 130.5f); drawPath(lid, ParcelLid); drawPath(lid, ParcelLine, style = stroke(1.75f))
    drawPath(androidx.compose.ui.graphics.Path().apply {
        moveTo(36f * k, 130.5f * k); lineTo(36f * k, 254.2f * k); quadraticTo(36f * k, 264.2f * k, 46f * k, 264.2f * k)
        lineTo(282.6f * k, 264.2f * k); quadraticTo(292.6f * k, 264.2f * k, 292.6f * k, 254.2f * k); lineTo(292.6f * k, 130.5f * k)
    }, ParcelLine, style = stroke(1.75f))
    // The tape hanging down the front, its end cut at a slant.
    drawPath(poly(146f, 131.8f, 160f, 131.8f, 160f, 211f, 147f, 245f), ParcelPale.copy(alpha = 0.3f))
    box(ParcelPale, 144.6f, 131.8f, 146.8f, 251f, 0f); box(ParcelPale, 159f, 131.8f, 160.9f, 208f, 0f)
    // Tick, three text lines, the small frame and the label.
    drawCircle(Color(0xFF68E09B), 8.5f * k, o(60.2f, 160.2f)); drawPath(poly(55.5f, 160.4f, 59.2f, 163.4f, 64.6f, 158.1f, close = false), Color.White, style = stroke(1.9f))
    box(ParcelPale, 49.8f, 181.2f, 73.2f, 184f, 1.4f); box(ParcelPale, 49.2f, 192.1f, 112.8f, 194.9f, 1.4f); box(ParcelPale, 49.2f, 203f, 102.4f, 205.8f, 1.4f)
    box(Color(0xFFEBEDF7), 228.5f, 151.5f, 260f, 167.7f, 2f, 1f); box(ParcelPale, 193.7f, 224f, 259.3f, 250.7f, 2f)
    // The trail: a smooth curve through points read off the reference, from the lid round the loop to the plane.
    val t = floatArrayOf(95f, 130f, 103f, 116.5f, 106.9f, 94.5f, 105.4f, 79.7f, 99.4f, 66.1f, 87.5f, 57.3f, 73.4f, 58.9f, 66.1f, 71.5f, 71f, 84.7f, 83.9f, 91.5f, 98.8f, 92.5f, 113.3f, 88.7f, 124.3f, 79.3f, 134.5f, 59.5f,
        143.9f, 38.6f, 157.4f, 21f, 177.6f, 13.2f, 199.6f, 16.1f, 213f, 24f)
    val n = t.size / 2
    fun x(i: Int) = t[2 * i.coerceIn(0, n - 1)] * k
    fun y(i: Int) = t[2 * i.coerceIn(0, n - 1) + 1] * k
    drawPath(androidx.compose.ui.graphics.Path().apply {
        moveTo(x(0), y(0)); for (i in 0 until n - 1) cubicTo(x(i) + (x(i + 1) - x(i - 1)) / 6, y(i) + (y(i + 1) - y(i - 1)) / 6, x(i + 1) - (x(i + 2) - x(i)) / 6, y(i + 1) - (y(i + 2) - y(i)) / 6, x(i + 1), y(i + 1))
    }, ParcelTrail, style = androidx.compose.ui.graphics.drawscope.Stroke(1.1f * k, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(3.8f * k, 3.7f * k))))
    // The plane: a solid wing and an open one.
    drawPath(poly(213.7f, 25f, 202.8f, 32.8f, 234.6f, 40.6f), ParcelLine, style = stroke(1.5f)); drawPath(poly(218.3f, 12.2f, 234.8f, 40.8f, 213.7f, 25f), ParcelLine); drawPath(poly(218.3f, 12.2f, 234.8f, 40.8f, 213.7f, 25f), ParcelLine, style = stroke(0.8f))
    drawCircle(Color(0xFF6A83E6), 3.9f * k, o(4.9f, 34.2f), style = stroke(1.4f)); drawCircle(Color(0xFFE59468), 3.9f * k, o(316.4f, 6.8f), style = stroke(1.4f))
    drawCircle(Color(0xFF5B7AF7), 3.1f * k, o(310.5f, 164f)); drawCircle(Color(0xFF5B7AF7), 3.1f * k, o(5.4f, 250.9f))
}

/** Flat row: name and "BUY · 65 qty · 18 Oct, 10:42" on the left; price and status on the right. */
/**
 * NIFTY 22-Dec-26 25300 PE ................... ₹0.55     The contract (as on a position card) and the average fill price (the limit
 * 1 /1 Lot (1 Lot = 65) ...... LTP ₹0.65 (-92.07%)     price while nothing has filled); filled / ordered lots (shares for a stock)
 * [SELL] [CF] [NSE FO]                                  and the day's move; side, product and exchange chips.
 * 110.5 dp a row: baselines 33 and 28.5 dp down (the right side's second line 3 dp higher), chips 11 dp under, 19 dp below them.
 * (Each line's padding below counts from the bottom of the line above, which ends 6.5 dp under its baseline.)
 */
@Composable
private fun OrderRow(vm: AppVM, o: Order, q: com.papertrade.app.data.market.MarketQuote?, onClick: () -> Unit) {
    val info = vm.info(o.instrumentId); val ink = titleInk(); val sub = subInk(); val label = SpanStyle(fontSize = 12.sp); val fo = info?.expiry != null
    // Demo symbols are "DEMO:…": tag the exchange the real contract trades on.
    val exchange = o.instrumentId.substringBefore(':').takeIf { it != "DEMO" } ?: if (info?.underlying == "SENSEX") "BSE" else "NSE"
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp).testTag("order_${o.id}")) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(posTitle(o.instrumentId, info), fontSize = 16.sp, lineHeight = 22.sp, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).paddingFromBaseline(top = 33.dp))
            Spacer(Modifier.width(8.dp))
            Text((o.avgFillPrice ?: o.limitPrice)?.let { Fmt.rupee(it) } ?: "Market", fontSize = 16.sp, lineHeight = 22.sp, color = ink, maxLines = 1, softWrap = false,
                modifier = Modifier.paddingFromBaseline(top = 33.dp))
        }
        Row {
            val unit = if (fo) (if (o.quantity == 1) "Lot" else "Lots") else "Qty"
            Text(buildAnnotatedString {
                append("${o.filledQuantity} /${o.quantity}"); withStyle(label) { append(" $unit"); if (fo) append(" (1 Lot = ${info?.lotSize ?: "—"})") }
            }, fontSize = 14.sp, lineHeight = 20.sp, color = sub, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 8.dp).paddingFromBaseline(top = 22.dp))
            Text(buildAnnotatedString {
                withStyle(label) { append("LTP") }; append(" ${Fmt.rupee(q?.ltp)} ")
                withStyle(SpanStyle(color = pnlInk(q?.changePct, sub))) { append("(${Fmt.pct(q?.changePct)})") }
            }, fontSize = 14.sp, lineHeight = 20.sp, color = sub, maxLines = 1, softWrap = false, modifier = Modifier.paddingFromBaseline(top = 19.5.dp))
        }
        Row(Modifier.padding(top = 6.5.dp, bottom = 19.dp), horizontalArrangement = Arrangement.spacedBy(4.5.dp)) {
            if (o.side == Side.BUY) Chip("BUY", AssetGain, gainTint()) else Chip("SELL", AssetLoss, lossTint())
            Chip(if (fo) "CF" else "Delivery", ChipInk, cfTint()); Chip(if (fo) "$exchange FO" else exchange, ChipInk, cfTint())
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

private enum class PosFilter(val label: String) { ALL("All positions"), OPEN("Open"), CLOSED("Closed") }

/**
 * Today's positions: a toolbar (filter, search, Secure Exit, Exit all), one card per F&O position with One Tap Exit,
 * closed positions greyed below with their average buy and sell (carried-in lots included), and a Total bar pinned to the bottom (tap it for
 * realised/unrealised). Tapping a card opens the same quote sheet as a watchlist row.
 */
@Composable
fun PositionsScreen(vm: AppVM, nav: Nav) {
    val acc by vm.account.collectAsState(); val val_ by vm.valuation.collectAsState(); val quotes by vm.quotes.collectAsState()
    val now by vm.now.collectAsState(); val today = now.atZone(MarketHours.IST).toLocalDate()
    // Each contract's fills; the last one's day tells when a closed position was booked.
    val fillsOf = acc?.fills?.groupBy { it.instrumentId } ?: emptyMap()
    val lastFill = fillsOf.mapValues { (_, f) -> f.maxOf { it.time }.atZone(MarketHours.IST).toLocalDate() }
    // Only today's book: expired contracts drop off, and closed positions show only on the day they were closed.
    val all = acc?.positions?.values?.filter { p -> vm.info(p.instrumentId)?.segment != Segment.EQUITY && !p.instrumentId.endsWith("-EQ") }
        ?.filter { p -> vm.info(p.instrumentId)?.expiry?.let { !it.isBefore(today) } ?: true }
        ?.filter { p -> p.isOpen || lastFill[p.instrumentId] == today } ?: emptyList()
    var sel by remember { mutableStateOf<Position?>(null) }; var confirmExitAll by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(PosFilter.ALL) }; var filterMenu by remember { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }; var query by rememberSaveable { mutableStateOf("") }
    var breakdown by rememberSaveable { mutableStateOf(false) }
    // No positions today: the report drawing 71 dp under the index strip (fixed, not centred), two lines, and the Total bar at ₹0.00.
    if (all.isEmpty()) {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxWidth().testTag("empty_state"), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(71.dp)); NoPositionsArt()
                Text("No open positions right now", fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, color = titleInk(), modifier = Modifier.padding(top = 17.3.dp))
                Text("Place an order to create a position.", fontSize = 14.sp, lineHeight = 20.sp, color = subInk(), modifier = Modifier.padding(top = 3.3.dp))
            }
            PositionsTotalBar(BigDecimal.ZERO, BigDecimal.ZERO, breakdown) { breakdown = !breakdown }
        }
        return
    }
    // A position row keeps its realised P&L and charges across days; today's book leaves out what earlier days booked,
    // so re-entering a contract closed yesterday doesn't bring back yesterday's profit.
    val earlier = acc?.fills?.filter { it.time.atZone(MarketHours.IST).toLocalDate().isBefore(today) }?.groupBy { it.instrumentId }
        ?.mapValues { (_, f) -> f.fold(BigDecimal.ZERO) { s, x -> s + x.realizedGross } to f.fold(BigDecimal.ZERO) { s, x -> s + x.charges } } ?: emptyMap()
    val pnl = all.associate { p -> p.instrumentId to ((val_?.positions?.firstOrNull { it.instrumentId == p.instrumentId }?.netPnl ?: p.realizedNet)
        - (earlier[p.instrumentId]?.let { (g, c) -> g - c } ?: BigDecimal.ZERO)) }
    val open = all.filter { it.isOpen }; val closed = all.filterNot { it.isOpen }
    // Open positions are always streamed; closed ones are not, so keep their LTP live while they are listed here.
    val closedSyms = closed.map { it.instrumentId }.toSet()
    DisposableEffect(closedSyms) { vm.subscribe("positions_closed", closedSyms); onDispose { vm.unsubscribe("positions_closed") } }
    fun matches(p: Position) = query.isBlank() || posTitle(p.instrumentId, vm.info(p.instrumentId)).text.contains(query.trim(), ignoreCase = true)
    val shownOpen = (if (filter == PosFilter.CLOSED) emptyList() else open).filter(::matches)
    val shownClosed = (if (filter == PosFilter.OPEN) emptyList() else closed).filter(::matches)
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxSize()) {
        // 55.8 dp, its content centred 4 dp below the middle. The two icons sit 32 dp apart from 12 dp in; the last label ends 16 dp from the edge.
        Row(Modifier.fillMaxWidth().height(55.8.dp).padding(start = 12.dp, top = 8.dp, end = 11.5.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                Box(Modifier.size(32.dp, 40.dp).clip(RoundedCornerShape(50)).clickable { filterMenu = true }.testTag("pos_filter"), contentAlignment = Alignment.Center) { Icon(NavIcons.sliders, "Filter positions", Modifier.offset(y = (-0.5).dp), tint = Accent) }
                DropdownMenu(filterMenu, { filterMenu = false }) {
                    PosFilter.values().forEach { f -> DropdownMenuItem({ Text(f.label, fontWeight = if (f == filter) FontWeight.SemiBold else FontWeight.Normal) }, { filter = f; filterMenu = false }) }
                }
            }
            Box(Modifier.size(32.dp, 40.dp).clip(RoundedCornerShape(50)).clickable { searching = !searching; if (!searching) query = "" }.testTag("pos_search"), contentAlignment = Alignment.Center) { Icon(NavIcons.search, "Search positions", tint = Accent) }
            if (filter != PosFilter.ALL) Text(filter.label, fontSize = 12.sp, color = dim, maxLines = 1)
            Spacer(Modifier.weight(1f))
            // Secure Exit (auto-exit at a total profit/loss limit) isn't built yet.
            Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.messages.tryEmit("Secure Exit is coming soon") }.padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(NavIcons.secureExit, null, Modifier.offset(y = (-0.3).dp).size(19.5.dp), tint = Accent); Spacer(Modifier.width(6.dp)); Text("SECURE EXIT", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = Accent, maxLines = 1)
            }
            Spacer(Modifier.width(1.5.dp))
            val exitInk = if (open.isNotEmpty()) Accent else dim
            Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = open.isNotEmpty()) { confirmExitAll = true }.padding(horizontal = 4.dp, vertical = 8.dp).testTag("exit_all"), verticalAlignment = Alignment.CenterVertically) {
                Icon(NavIcons.exitAll, null, Modifier.size(22.5.dp), tint = exitInk); Spacer(Modifier.width(5.5.dp))
                Text("EXIT ALL", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = exitInk, maxLines = 1)
            }
        }
        if (searching) OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("Search positions") },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("pos_query"))
        LazyColumn(Modifier.weight(1f)) {
            items(shownOpen, key = { it.instrumentId }) { p ->
                PositionCard(vm, p, pnl.getValue(p.instrumentId), quotes[p.instrumentId], null, onExit = { vm.closePosition(p) }) { sel = p }
            }
            items(shownClosed, key = { it.instrumentId }) { p ->
                PositionCard(vm, p, pnl.getValue(p.instrumentId), quotes[p.instrumentId], closedBook(fillsOf[p.instrumentId].orEmpty(), today), onExit = {}) { sel = p }
            }
            if (shownOpen.isEmpty() && shownClosed.isEmpty()) item { Text("No positions match", color = dim, modifier = Modifier.padding(16.dp)) }
        }
        // Total of today's book (all visible rows, whatever the filter), pinned above the bottom bar.
        val total = pnl.values.fold(BigDecimal.ZERO, BigDecimal::add)
        val unrealised = open.mapNotNull { p -> val_?.positions?.firstOrNull { it.instrumentId == p.instrumentId }?.unrealized }.fold(BigDecimal.ZERO, BigDecimal::add)
        PositionsTotalBar(total, unrealised, breakdown) { breakdown = !breakdown }
    }
    sel?.let { p -> val sym = p.instrumentId; val lists by vm.watchlists.collectAsState(); val holder = lists.firstOrNull { w -> w.items.any { it.symbol == sym } }
        DisposableEffect(sym) { vm.subscribe("position_sheet", setOf(sym)); onDispose { vm.unsubscribe("position_sheet") } } // a closed position isn't otherwise streamed
        QuickActionSheet(vm, nav, sym, quotes[sym], inList = holder != null, onClose = { sel = null },
            onOpen = { sel = null; if (sym.endsWith("-EQ")) nav.stock(sym) else nav.contract(sym) },
            onTrade = { side -> sel = null; nav.order(sym, side) },
            onStar = { if (holder != null) vm.removeFromWatchlist(holder.id, sym) else lists.firstOrNull()?.let { w -> vm.info(sym)?.let(vm::register); vm.addToWatchlist(w.id, sym, vm.info(sym)?.name ?: sym) } })
    }
    if (confirmExitAll) AlertDialog(onDismissRequest = { confirmExitAll = false }, title = { Text("Exit all positions?") },
        text = { Text("${open.size} open ${if (open.size == 1) "position" else "positions"} will be closed at market price.") },
        confirmButton = { TextButton({ confirmExitAll = false; open.forEach(vm::closePosition) }, Modifier.testTag("confirm_exit_all")) { Text("Exit all") } },
        dismissButton = { TextButton({ confirmExitAll = false }) { Text("Cancel") } })
}

/**
 * Today's Total, pinned above the bottom bar: pale green on a profit, pale red on a loss, cream with an amber tick at ₹0.00
 * (no positions, or a flat book). Tapping it shows realised and unrealised.
 */
@Composable
private fun PositionsTotalBar(total: BigDecimal, unrealised: BigDecimal, breakdown: Boolean, onToggle: () -> Unit) {
    val tint = when (total.signum()) { 1 -> gainTint(); -1 -> lossTint(); else -> flatTint() }
    Column(Modifier.fillMaxWidth().background(tint).clickable(onClick = onToggle).padding(start = 10.25.dp, end = 14.dp).testTag("positions_total_bar")) {
        if (breakdown) Column(Modifier.padding(start = 6.dp, end = 2.dp, top = 8.dp)) { StatRow("Realised today", Fmt.signed(total - unrealised)); StatRow("Unrealised", Fmt.signed(unrealised)) }
        Row(Modifier.height(40.5.dp), verticalAlignment = Alignment.CenterVertically) {
            // The tick: green, red on a loss (like the card P&L), amber at ₹0.00. A 15.86 dp disc 0.25 dp below the row's middle with a
            // small white check, fitted to the reference's pixels (narrower and thinner than Material's CheckCircle).
            val tickInk = when (total.signum()) { -1 -> AssetLoss; 0 -> FlatTick; else -> AssetGain }
            androidx.compose.foundation.Canvas(Modifier.size(19.5.dp).testTag("positions_total_tick")) {
                val c = center.copy(y = center.y + 0.25.dp.toPx()); fun p(x: Float, y: Float) = androidx.compose.ui.geometry.Offset(c.x + x.dp.toPx(), c.y + y.dp.toPx())
                drawCircle(tickInk, 7.93.dp.toPx(), c)
                drawPath(androidx.compose.ui.graphics.Path().apply { p(-3.44f, -0.06f).let { moveTo(it.x, it.y) }; p(-1.19f, 1.93f).let { lineTo(it.x, it.y) }; p(3.44f, -2.36f).let { lineTo(it.x, it.y) } },
                    Color.White, style = androidx.compose.ui.graphics.drawscope.Stroke(1.45.dp.toPx(), join = androidx.compose.ui.graphics.StrokeJoin.Round))
            }
            Spacer(Modifier.width(1.75.dp))
            Text("Total", fontSize = 14.sp, lineHeight = 20.sp, color = titleInk(), modifier = Modifier.weight(1f).offset(y = (-0.2).dp))
            // "+ ₹10,63,365.00": a space after the sign here, unlike the cards. The bar's tint shows profit or loss.
            Text((when (total.signum()) { 1 -> "+ "; -1 -> "- "; else -> "" }) + Fmt.rupee(total.abs()), fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, color = titleInk(), modifier = Modifier.offset(y = (-0.2).dp).testTag("positions_total"))
            Spacer(Modifier.width(6.dp))
            Icon(if (breakdown) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp, if (breakdown) "Hide breakdown" else "Show breakdown", Modifier.size(20.dp), tint = titleInk())
        }
    }
}

/** The amber tick of a ₹0.00 Total. */
private val FlatTick = Color(0xFFF8BA4D)
/** The light inks of the empty-positions drawing: outlines, lines and button; the tilted sheet's rim and face; the faint block. */
private val ArtLine = Color(0xFFD1D8F5); private val ArtSheetRim = Color(0xFFE8EBFA); private val ArtSheet = Color(0xFFEEF0FF); private val ArtFaint = Color(0xFFFAFBFF)
/** Its colours: the bars' orange and yellow, and the small ring, triangle and plus ([Accent] at 81%). */
private val ArtOrange = Color(0xFFF58752); private val ArtYellow = Color(0xFFF8BE50); private val ArtDeco = Color(0xFF647AE0)

/**
 * The empty Positions drawing, 76 x 63 dp: a report card (a framed bar chart with a rising arrow, a few lines and a button) with a
 * pale sheet tilted behind it, and four specks around. Drawn on a 152 x 126 grid, one unit per screen pixel at 2 px/dp, so the hairlines
 * fall on the same pixels as in the reference.
 */
@Composable
private fun NoPositionsArt() = androidx.compose.foundation.Canvas(Modifier.size(76.dp, 63.dp)) {
    val k = size.width / 152f
    fun o(x: Float, y: Float) = androidx.compose.ui.geometry.Offset(x * k, y * k)
    fun sz(w: Float, h: Float) = androidx.compose.ui.geometry.Size(w * k, h * k)
    fun box(c: Color, x0: Float, y0: Float, x1: Float, y1: Float, r: Float = 0f) = drawRoundRect(c, o(x0, y0), sz(x1 - x0, y1 - y0), androidx.compose.ui.geometry.CornerRadius(r * k))
    fun line(c: Color, w: Float, vararg p: Float) = drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(p[0] * k, p[1] * k); for (i in 2 until p.size step 2) lineTo(p[i] * k, p[i + 1] * k) },
        c, style = androidx.compose.ui.graphics.drawscope.Stroke(w * k, join = androidx.compose.ui.graphics.StrokeJoin.Round))
    // The sheet behind, turned 23° clockwise about its top-right corner; only the wedge right of the card shows.
    val corner = o(140.2f, 33.9f)
    rotate(23f, corner) { box(ArtSheetRim, 74.2f, 33.9f, 140.2f, 123.9f); box(ArtSheet, 74.2f, 38.5f, 135.6f, 123.9f) }
    // The card: white, with a hairline rim; the chart frame inside it.
    box(Color.White, 28.6f, 5.24f, 119.55f, 124.76f, 1.5f)
    drawRoundRect(ArtLine, o(29.1f, 5.74f), sz(89.94f, 118.52f), androidx.compose.ui.geometry.CornerRadius(k), style = androidx.compose.ui.graphics.drawscope.Stroke(k))
    drawRoundRect(ArtLine, o(35.26f, 12.76f), sz(77.69f, 54f), androidx.compose.ui.geometry.CornerRadius(0.5f * k), style = androidx.compose.ui.graphics.drawscope.Stroke(k))
    box(Accent, 54f, 45f, 59f, 59f); box(ArtOrange, 64.9f, 37.93f, 71.1f, 59.1f); box(ArtYellow, 76.9f, 39.93f, 82.07f, 59.1f); box(Accent, 88f, 31f, 93f, 59f)
    line(Accent, 1.6f, 54f, 38.6f, 73.5f, 26.5f, 77f, 29.8f, 89.6f, 21.4f); line(Accent, 1.6f, 85f, 21f, 90f, 21f, 90f, 26f)
    // Text lines and the button under the chart.
    box(ArtFaint, 35f, 71f, 64f, 77f); box(ArtLine, 90f, 73f, 113f, 74f); box(ArtLine, 36f, 81f, 47f, 83f)
    box(ArtLine, 36f, 85f, 65f, 86f); box(ArtLine, 36f, 89f, 60f, 90f); box(ArtLine, 35f, 97f, 113f, 117f, 1.5f)
    // Specks: a ring top left, a triangle top right, a plus on the left, a yellow diamond bottom left.
    drawCircle(ArtDeco, 1.75f * k, o(7.1f, 4.9f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.28f * k))
    line(ArtDeco, 1.25f, 147.5f, 12.3f, 149.9f, 15.6f, 145.3f, 15.6f, 147.5f, 12.3f)
    box(ArtDeco, 22f, 57f, 25f, 58f); box(ArtDeco, 23f, 56f, 24f, 59f)
    rotate(30f, o(4.67f, 98f)) { drawRect(ArtYellow, o(3.17f, 96.5f), sz(3f, 3f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.1f * k)) }
}

private fun signedRupee(v: BigDecimal) = (if (v.signum() > 0) "+" else "") + Fmt.rupee(v)
private val posDate = java.time.format.DateTimeFormatter.ofPattern("dd-MMM-yy", java.util.Locale.ENGLISH)

/** "NIFTY 29-Sep-26 22450 PE", or "RELIANCE 24-Nov-26" for a future (no FUT tag): the name at full size, the contract a step smaller; a stock is just its ticker. */
/**
 * A closed position's book for its card: lots, then the average buy and sell prices. It is today's trades plus what the position
 * carried into today, counted as bought (sold, for a short) at its average cost when the day began, so lots bought on an earlier
 * day and sold today show the same average buy the P&L was booked against. [fills] are one contract's, in any order.
 */
internal fun closedBook(fills: List<Fill>, today: java.time.LocalDate): Triple<Int, BigDecimal?, BigDecimal?> {
    val (before, todays) = fills.sortedBy { it.time }.partition { it.time.atZone(MarketHours.IST).toLocalDate().isBefore(today) }
    // Replays the earlier fills with the engine's own average-cost rules (multiplier and charges don't change the average).
    val carried = before.fold(Position(fills.firstOrNull()?.instrumentId ?: "")) { p, f -> PositionMath.apply(p, f.side, f.quantity, f.price, 1, BigDecimal.ZERO).position }
    val legs = todays.map { Triple(it.side, it.quantity, it.price) } +
        listOfNotNull(carried.takeIf { it.isOpen }?.let { Triple(if (it.quantity > 0) Side.BUY else Side.SELL, kotlin.math.abs(it.quantity), it.avgPrice) })
    fun qty(side: Side) = legs.filter { it.first == side }.sumOf { it.second }
    fun avg(side: Side) = legs.filter { it.first == side }.takeIf { it.isNotEmpty() }
        ?.let { l -> Dec.div(l.fold(BigDecimal.ZERO) { s, x -> s + x.third * BigDecimal(x.second) }, BigDecimal(qty(side))) }
    return Triple(maxOf(qty(Side.BUY), qty(Side.SELL)), avg(Side.BUY), avg(Side.SELL))
}

private fun posTitle(id: String, info: com.papertrade.app.data.market.InstrumentInfo?) = buildAnnotatedString {
    val e = info?.expiry
    if (e == null) { append(id.substringAfter(':').removeSuffix("-EQ")); return@buildAnnotatedString }
    append((info.underlying ?: id.substringAfter(':')) + " ")
    withStyle(SpanStyle(fontSize = 14.sp)) { append(e.format(posDate) + (info.optionType?.let { " ${info.strike?.stripTrailingZeros()?.toPlainString() ?: ""} ${it.name}" } ?: "")) }
}

@Composable
private fun Chip(text: String, color: Color, bg: Color) = Box(Modifier.height(19.dp).background(bg, RoundedCornerShape(3.dp)).padding(horizontal = 4.dp),
    contentAlignment = Alignment.Center) { Text(text, fontSize = 11.sp, lineHeight = 14.sp, color = color) }

/**
 * Open:   NIFTY 29-Sep-26 22450 PE ......... +₹191.10      Closed (greyed):  NIFTY 06-Oct-26 22300 PE ... +₹572.00
 *         1 Lot • Avg. ₹8.18 ..... LTP ₹9.10 (+133.33%)                      1 Lot • CF ...... LTP ₹46.10 (231.65%)
 *         [BUY] [CF] (1 Lot = 65) ...... EXIT AT MARKET                      Buy ₹37.45 ............... Sell ₹46.25
 * [booked] is (lots, average buy, average sell) of a closed position's book (see [closedBook]), null for an open one.
 */
@Composable
private fun PositionCard(vm: AppVM, p: Position, pnl: BigDecimal, q: com.papertrade.app.data.market.MarketQuote?, booked: Triple<Int, BigDecimal?, BigDecimal?>?,
                         onExit: () -> Unit, onClick: () -> Unit) {
    val info = vm.info(p.instrumentId); val ink = titleInk(); val sub = subInk(); val slate = slateInk(); val label = SpanStyle(fontSize = 12.sp)
    val unpriced = p.isOpen && (q == null || q.ltp.signum() <= 0); var confirmRemove by remember { mutableStateOf(false) }
    if (confirmRemove) AlertDialog(onDismissRequest = { confirmRemove = false }, title = { Text("Remove position?") },
        text = { Text("This contract has no price, so it cannot be exited. It will be closed at its buy price of ${Fmt.rupee(p.avgPrice)} with no profit or loss, and the money it holds comes back.") },
        confirmButton = { TextButton({ confirmRemove = false; vm.removePosition(p) }, Modifier.testTag("confirm_pos_remove")) { Text("Remove") } },
        dismissButton = { TextButton({ confirmRemove = false }) { Text("Cancel") } })
    // 106.6 dp a card: lines of 22, 20 and 20 dp, 3 and 7.4 dp apart, 16.5 dp above and 17.7 dp below.
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).alpha(if (p.isOpen) 1f else 0.5f).padding(start = 16.dp, end = 16.dp, top = 16.5.dp, bottom = 17.7.dp)
        .testTag("pos_${p.instrumentId}")) {
        Row(Modifier.height(22.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(posTitle(p.instrumentId, info), fontSize = 16.sp, lineHeight = 22.sp, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text(signedRupee(pnl), fontSize = 16.sp, lineHeight = 22.sp, color = pnlInk(pnl, sub), maxLines = 1, softWrap = false)
        }
        // Numbers at 14sp with their labels ("Lots", "Avg.", "LTP") at 12sp on the same baseline. The left side gives way first on a narrow screen.
        Row(Modifier.padding(top = 3.dp).height(20.dp), verticalAlignment = Alignment.CenterVertically) {
            val n = booked?.first ?: kotlin.math.abs(p.quantity)
            val left = buildAnnotatedString {
                append("$n"); withStyle(label) { append(if (n == 1) " Lot" else " Lots") }; append("  •  ")
                if (booked == null) { withStyle(label) { append("Avg.") }; append(" ${Fmt.rupee(p.avgPrice)}") }
            }
            if (booked == null) Text(left, fontSize = 14.sp, lineHeight = 20.sp, color = sub, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 8.dp))
            else { Text(left, fontSize = 14.sp, lineHeight = 20.sp, color = sub, maxLines = 1); Chip("CF", ChipInk, cfTint()); Spacer(Modifier.weight(1f)) }
            Text(buildAnnotatedString {
                withStyle(label) { append("LTP") }; append(" ${Fmt.rupee(q?.ltp)}  ")
                withStyle(SpanStyle(color = pnlInk(q?.changePct, sub))) { append("(${Fmt.pct(q?.changePct)})") } // the day's move, not the P&L
            }, fontSize = 14.sp, lineHeight = 20.sp, color = sub, maxLines = 1, softWrap = false)
        }
        Row(Modifier.padding(top = 7.4.dp).height(20.dp), verticalAlignment = Alignment.CenterVertically) {
            if (booked == null) {
                if (p.quantity > 0) Chip("BUY", AssetGain, gainTint()) else Chip("SELL", AssetLoss, lossTint()); Spacer(Modifier.width(4.dp)); Chip("CF", ChipInk, cfTint())
                Text("(1 Lot = ${info?.lotSize ?: "—"})", fontSize = 11.sp, lineHeight = 14.sp, color = slate, maxLines = 1, modifier = Modifier.padding(start = 8.dp).weight(1f))
                // Closes the whole position at market straight away (paper money, so no confirmation step). Flush with the card's right edge, a little below the chips' line.
                // A contract with no price at all can never be exited, so it offers removal at its buy price instead (after a confirmation).
                Text(if (unpriced) "REMOVE POSITION" else "EXIT AT MARKET", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = Accent, maxLines = 1, softWrap = false,
                    modifier = Modifier.offset(y = 2.dp).clip(RoundedCornerShape(6.dp)).clickable { if (unpriced) confirmRemove = true else onExit() }.padding(start = 6.dp, top = 2.dp, bottom = 2.dp).testTag(if (unpriced) "pos_remove_${p.instrumentId}" else "one_tap_exit_${p.instrumentId}"))
            } else {
                Text(buildAnnotatedString { withStyle(label) { append("Buy") }; append(" ${Fmt.rupee(booked.second)}") }, fontSize = 14.sp, lineHeight = 20.sp, color = slate, maxLines = 1, modifier = Modifier.weight(1f))
                Text(buildAnnotatedString { withStyle(label) { append("Sell") }; append(" ${Fmt.rupee(booked.third)}") }, fontSize = 14.sp, lineHeight = 20.sp, color = slate, maxLines = 1)
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

/** The dark slate of a position card's third line (the lot size, a closed card's Buy / Sell) and of the CF chip's text. */
private val ChipInk = Color(0xFF1E2630)
@Composable private fun slateInk() = if (androidx.compose.foundation.isSystemInDarkTheme()) MaterialTheme.colorScheme.onSurface else ChipInk
/** Chip and Total-bar tints in the light theme: the gain green and loss red at 12.5% on white, and the pale page grey behind CF. */
@Composable private fun gainTint() = if (androidx.compose.foundation.isSystemInDarkTheme()) AssetGain.copy(alpha = 0.22f) else Color(0xFFDFF2EE)
@Composable private fun lossTint() = if (androidx.compose.foundation.isSystemInDarkTheme()) AssetLoss.copy(alpha = 0.22f) else Color(0xFFF9E8E8)
/** The Total bar's cream at ₹0.00 (the amber tick's tint in the dark theme). */
@Composable private fun flatTint() = if (androidx.compose.foundation.isSystemInDarkTheme()) FlatTick.copy(alpha = 0.22f) else Color(0xFFFFF7EA)
@Composable private fun cfTint() = if (androidx.compose.foundation.isSystemInDarkTheme()) Color(0xFFD5D9E2) else Color(0xFFF5F6FB)

private enum class HoldTab(val label: String) { OVERVIEW("Overview"), EQUITY("Equity"), FUNDS("Mutual Funds"), PICKS("Investment Picks") }
private val WealthTop = androidx.compose.ui.graphics.Color(0xFF2F3E52)
private val WealthBottom = androidx.compose.ui.graphics.Color(0xFF1E2A39)
private val WealthBody = androidx.compose.ui.graphics.Color(0xFF2A394E)
private val WealthStrip = androidx.compose.ui.graphics.Color(0xFF202B3F)
private val WealthGain = androidx.compose.ui.graphics.Color(0xFF45B5A0)
private val WealthLoss = androidx.compose.ui.graphics.Color(0xFFF16564)
/** The reference's loss red and gain green on white: Portfolio (Overview's Assets rows, Equity cards), position cards and the index strip. */
internal val AssetLoss = androidx.compose.ui.graphics.Color(0xFFD24B4A)
internal val AssetGain = androidx.compose.ui.graphics.Color(0xFF009175)
/** [AssetGain], [AssetLoss], or [neutral] for zero and unknown. */
internal fun pnlInk(v: BigDecimal?, neutral: androidx.compose.ui.graphics.Color) = when { v == null || v.signum() == 0 -> neutral; v.signum() > 0 -> AssetGain; else -> AssetLoss }

/** The warm, faint tint of the summary card's diagonal band. */
private val BandTint = androidx.compose.ui.graphics.Color(0xFFF8DEAE)

/** Text inks in the light theme (Portfolio, position cards, index strip): near-black titles, blue-slate second lines and tab labels. Dark theme falls back to the scheme. */
@Composable internal fun titleInk() = if (androidx.compose.foundation.isSystemInDarkTheme()) MaterialTheme.colorScheme.onSurface else androidx.compose.ui.graphics.Color(0xFF182028)
@Composable internal fun subInk() = if (androidx.compose.foundation.isSystemInDarkTheme()) MaterialTheme.colorScheme.onSurfaceVariant else androidx.compose.ui.graphics.Color(0xFF46535D)
@Composable private fun tabInk() = if (androidx.compose.foundation.isSystemInDarkTheme()) MaterialTheme.colorScheme.onSurface else androidx.compose.ui.graphics.Color(0xFF414E5F)
/** Equity card inks in the light theme: dark slate values and grey ATP / LTP labels. */
@Composable private fun cardInk() = if (androidx.compose.foundation.isSystemInDarkTheme()) MaterialTheme.colorScheme.onSurface else androidx.compose.ui.graphics.Color(0xFF2E3940)
@Composable private fun labelInk() = if (androidx.compose.foundation.isSystemInDarkTheme()) MaterialTheme.colorScheme.onSurfaceVariant else androidx.compose.ui.graphics.Color(0xFF69737A)
/** The pale page colour behind the Equity list and between the Overview's white blocks. */
@Composable private fun paleBg() = if (androidx.compose.foundation.isSystemInDarkTheme()) MaterialTheme.colorScheme.surfaceVariant else androidx.compose.ui.graphics.Color(0xFFF5F6FB)
/** The thin pale strip between the white blocks of the Overview page. */
@Composable private fun BlockGap() = Spacer(Modifier.fillMaxWidth().height(6.dp).background(paleBg()))
private val PageGrey = androidx.compose.ui.graphics.Color(0xFFF2F4F8)

/** Totals for one asset class: what was paid, what it is worth now, and today's move (null when no previous close is known). */
private data class AssetSum(val invested: BigDecimal, val current: BigDecimal, val today: BigDecimal?) {
    val pnl get() = current - invested
    fun pct(v: BigDecimal) = if (invested.signum() == 0) BigDecimal.ZERO else Dec.div(v * BigDecimal(100), invested)
}

/**
 * Portfolio, Holdings page: Overview / Equity / Mutual Funds tabs. Overview is a dark summary card (current value, overall and
 * today's gain, invested value; the eye hides amounts) over an Assets list. Equity and Mutual Funds list the rows.
 */
@Composable
fun HoldingsScreen(vm: AppVM, nav: Nav) {
    val acc by vm.account.collectAsState(); val v by vm.valuation.collectAsState(); val quotes by vm.quotes.collectAsState()
    val holdings = acc?.positions?.values?.filter { vm.info(it.instrumentId)?.segment == Segment.EQUITY || vm.info(it.instrumentId) == null && it.instrumentId.endsWith("-EQ") }?.filter { it.isOpen || it.realizedGross.signum() != 0 } ?: emptyList()
    val funds by vm.mutualFunds.collectAsState(); var fundSel by remember { mutableStateOf<com.papertrade.app.data.repo.MutualFundHolding?>(null) }
    var tab by rememberSaveable { mutableStateOf(HoldTab.OVERVIEW) }; var adding by remember { mutableStateOf<AddKind?>(null) }
    var hidden by rememberSaveable { mutableStateOf(false) }; val soon = { vm.messages.tryEmit("Coming soon"); Unit }
    adding?.let { k -> AddHoldingDialog(vm, k) { adding = null } }
    LaunchedEffect(Unit) { vm.refreshFunds() }
    // Open stocks at the live price (the average traded price until one arrives); today's move needs the previous close. Funds have one NAV a day, no day change.
    // Invested and the average traded price include the buy charges, as on the holding page.
    val held = holdings.filter { it.isOpen }; val today = java.time.LocalDate.now(com.papertrade.core.MarketHours.IST)
    val stats = remember(held, acc?.fills, today) { held.associate { it.instrumentId to holdingStats(it, acc?.fills.orEmpty(), today) } }
    val eq = AssetSum(held.fold(BigDecimal.ZERO) { s, p -> s + stats.getValue(p.instrumentId).invested },
        held.fold(BigDecimal.ZERO) { s, p -> s + Dec.money((quotes[p.instrumentId]?.ltp ?: stats.getValue(p.instrumentId).atp) * BigDecimal(p.quantity)) },
        held.mapNotNull { p -> quotes[p.instrumentId]?.let { q -> q.prevClose?.let { pc -> Dec.money((q.ltp - pc) * BigDecimal(p.quantity)) } } }.takeIf { it.isNotEmpty() }?.fold(BigDecimal.ZERO, BigDecimal::add))
    val mf = AssetSum(funds.fold(BigDecimal.ZERO) { s, f -> s + f.invested }, funds.fold(BigDecimal.ZERO) { s, f -> s + f.current }, null)
    Column(Modifier.fillMaxSize()) {
        // Scrolls sideways: each tab is at least 72 dp wide with 12 dp side padding, and its underline is as wide as its label.
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            HoldTab.values().forEach { t -> val on = t == tab
                Box(Modifier.clickable { tab = t }.widthIn(min = 72.dp).height(48.dp).padding(horizontal = 12.dp).testTag("hold_tab_${t.name}"), contentAlignment = Alignment.Center) {
                    Column(Modifier.width(IntrinsicSize.Max).fillMaxHeight()) {
                        // The label sits a little below the middle of the row, as in the reference.
                        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 4.5.dp), contentAlignment = Alignment.Center) { Text(t.label, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false, color = if (on) Accent else tabInk()) }
                        Box(Modifier.fillMaxWidth().height(2.dp).background(if (on) Accent else Color.Transparent))
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        when (tab) {
            HoldTab.OVERVIEW -> HoldingsOverview(eq, mf, held.isNotEmpty(), funds.isNotEmpty(), held.map { p -> p.instrumentId.substringAfter(":").removeSuffix("-EQ") to quotes[p.instrumentId]?.changePct },
                onEquity = { tab = HoldTab.EQUITY }, onFunds = { tab = HoldTab.FUNDS }, onAdd = { adding = it }, onSoon = soon, hidden = hidden, onEye = { hidden = !hidden })
            HoldTab.EQUITY -> if (holdings.isEmpty()) EmptyState(Icons.Outlined.Inventory2, "No stocks", "Stocks you buy for delivery show up here.") { TextButton({ adding = AddKind.STOCK }) { Text("+ Add a stock you already own") } }
                else EquityTab(holdings, stats, eq, quotes, v, hidden, { hidden = !hidden }, nav, soon)
            HoldTab.FUNDS -> if (funds.isEmpty()) EmptyState(Icons.Outlined.Savings, "No mutual funds", "Add funds you already hold to track them at the latest NAV.") { TextButton({ adding = AddKind.FUND }) { Text("+ Add a mutual fund") } }
                else FundRows(funds, { fundSel = it }) { adding = AddKind.FUND }
            HoldTab.PICKS -> EmptyState(Icons.Outlined.Insights, "Investment Picks", "Coming soon")
        }
    }
    fundSel?.let { f -> AlertDialog(onDismissRequest = { fundSel = null }, title = { Text(f.name, fontSize = 16.sp) }, text = { Column {
        StatRow("Units", f.units.toPlainString()); StatRow("Avg NAV", Fmt.rupee(f.avgNav, 4)); StatRow("Latest NAV", Fmt.rupee(f.latestNav, 4) + (f.navDate?.let { " (${it.format(java.time.format.DateTimeFormatter.ofPattern("d MMM"))})" } ?: ""))
        StatRow("Invested", Fmt.rupee(f.invested)); StatRow("Current", Fmt.rupee(f.current)); StatRow("P&L", Fmt.signed(f.pnl), Fmt.color(f.pnl, MaterialTheme.colorScheme.onSurface))
    } }, confirmButton = { TextButton({ fundSel = null }) { Text("Close") } },
        dismissButton = { TextButton({ vm.removeFund(f.schemeCode); fundSel = null }, Modifier.testTag("fund_remove")) { Text("Remove", color = MaterialTheme.colorScheme.error) } }) }
}

/**
 * Overview tab: the dark summary card (with the look-only VERIFY TO SELL strip), the Assets list (Equity, Mutual Funds; ◀ ▶ flips the rows
 * between overall and today's gain), then the look-only MTF Borrowing and Start SIP rows, Tools grid and News strip.
 */
@Composable
private fun HoldingsOverview(eq: AssetSum, mf: AssetSum, hasEq: Boolean, hasMf: Boolean, movers: List<Pair<String, BigDecimal?>>, onEquity: () -> Unit, onFunds: () -> Unit, onAdd: (AddKind) -> Unit, onSoon: () -> Unit, hidden: Boolean, onEye: () -> Unit) {
    var todayView by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).verticalScroll(rememberScrollState())) {
        WealthCard(eq.current + mf.current, eq.invested + mf.invested, eq.today, hidden, onEye, onAnalyze = null, onVerify = onSoon, todayOn = eq.current)
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 11.5.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Assets", fontSize = 12.sp, lineHeight = 16.sp, color = subInk(), modifier = Modifier.weight(1f))
            // The switch rides 2 dp above the "Assets" line.
            Row(Modifier.offset(y = (-2).dp).clip(RoundedCornerShape(4.dp)).clickable { todayView = !todayView }.padding(vertical = 1.dp).testTag("assets_switch"), verticalAlignment = Alignment.CenterVertically) {
                SwitchArrows(); Spacer(Modifier.width(7.dp))
                Text(if (todayView) "Today's Gain/Loss" else "Overall Gain/Loss", fontSize = 10.sp, lineHeight = 14.sp, color = subInk())
            }
        }
        AssetRow({ EquityIcon() }, "EQUITY", eq, hasEq, todayView, hidden, "Buy stocks for delivery, or add ones you own", "ADD STOCK", { onAdd(AddKind.STOCK) }, onEquity, "asset_equity")
        HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
        AssetRow({ FundIcon() }, "MUTUAL FUNDS", mf, hasMf, todayView, hidden, "Start SIPs with just ", "ADD FUND", { onAdd(AddKind.FUND) }, onFunds, "asset_funds", emptyStrong = "₹500")
        BlockGap()
        PromoRow({ MtfIcon() }, "MTF Borrowing", "Maximize your gains by 4x", "GET STARTED", onSoon, "promo_mtf")
        BlockGap()
        PromoRow({ SipIcon() }, "Start SIP", "Invest regularly, grow steadily", "START A SIP", onSoon, "promo_sip")
        BlockGap()
        ToolsGrid(onSoon)
        BlockGap()
        NewsStrip(movers, onSoon)
        Spacer(Modifier.height(16.dp))
    }
}

/** The ◀ ▶ pair beside "Overall Gain/Loss": two solid triangles. */
@Composable
private fun SwitchArrows() { val c = subInk()
    androidx.compose.foundation.Canvas(Modifier.offset(y = (-0.5).dp).size(width = 18.7.dp, height = 10.5.dp)) {
        val w = size.width; val h = size.height; val t = 6.2.dp.toPx()
        drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(t, 0f); lineTo(t, h); lineTo(0f, h / 2); close() }, c)
        drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(w - t, 0f); lineTo(w - t, h); lineTo(w, h / 2); close() }, c)
    }
}

/** The small outlined button of the Overview rows: 93 x 24 dp, blue outline and label, a faint shadow under it. */
@Composable
private fun SmallOutlined(label: String, onClick: () -> Unit) { val shape = RoundedCornerShape(4.dp)
    Box(Modifier.shadow(1.5.dp, shape).size(width = 93.dp, height = 24.dp).clip(shape).background(MaterialTheme.colorScheme.surface).border(1.dp, Accent, shape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, color = Accent, maxLines = 1, softWrap = false)
    }
}

/**
 * The dark summary card shared by Overview and Equity: current value with the eye (hides amounts), overall gain or loss, invested value
 * and today's gain or loss, arrows in green or red. A darker strip at the bottom holds ANALYZE (Equity only) and VERIFY TO SELL, both look only.
 * On the Equity card a gain today is written "+ ₹…", as in the reference.
 */
@Composable
private fun WealthCard(current: BigDecimal, invested: BigDecimal, today: BigDecimal?, hidden: Boolean, onEye: () -> Unit, onAnalyze: (() -> Unit)?, onVerify: () -> Unit, todayOn: BigDecimal = current) {
    val overall = current - invested
    val overallPct = if (invested.signum() == 0) BigDecimal.ZERO else Dec.div(overall * BigDecimal(100), invested)
    val todayBase = todayOn - (today ?: BigDecimal.ZERO) // today's % is on what moved today (stocks), not on funds
    val todayPct = if (today == null || todayBase.signum() == 0) null else Dec.div(today * BigDecimal(100), todayBase)
    fun amt(v: BigDecimal, d: Int = 2) = if (hidden) "₹ ••••" else Fmt.rupee(v, d)
    fun pctText(v: BigDecimal) = "(" + Fmt.pct(v) + ")"
    val white = Color.White; val loss = overall.signum() < 0; val down = (today ?: BigDecimal.ZERO).signum() < 0
    val oc = if (loss) WealthLoss else WealthGain; val tc = if (down) WealthLoss else WealthGain
    // An amount in its colour with its white percentage after it, as one line so the two share a baseline.
    fun withPct(amount: String, ink: Color, pct: BigDecimal?) = buildAnnotatedString {
        withStyle(SpanStyle(color = ink)) { append(amount) }
        pct?.let { withStyle(SpanStyle(letterSpacing = 1.25.sp)) { append(" ") }; withStyle(SpanStyle(fontSize = 12.sp)) { append(pctText(it)) } }
    }
    Column(Modifier.padding(8.dp).fillMaxWidth().clip(RoundedCornerShape(7.dp)).background(WealthBody).testTag("wealth_card")) {
        Column(Modifier.fillMaxWidth()
            .drawBehind { // the faint warm diagonal band: strongest at the top, almost gone where the strip starts
                val w = size.width; val h = size.height
                drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(0.36f * w, 0f); lineTo(0.62f * w, 0f); lineTo(0.835f * w, h); lineTo(0.575f * w, h); close() },
                    androidx.compose.ui.graphics.Brush.verticalGradient(listOf(BandTint.copy(alpha = 0.078f), Color.Transparent), 0f, 1.19f * h))
            }.padding(start = 14.dp, end = 12.dp, top = 15.dp, bottom = 15.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(amt(current, 0), fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium, color = white, modifier = Modifier.testTag("wealth_current"))
                Spacer(Modifier.width(4.dp))
                Icon(if (hidden) NavIcons.eyeOff else NavIcons.eye, if (hidden) "Show amounts" else "Hide amounts", Modifier.size(18.dp).clip(RoundedCornerShape(50)).clickable(onClick = onEye).testTag("wealth_eye"), tint = white)
            }
            // The arrow's ink starts where the text's ink does (1 dp in); amount and percent sit 1 dp below the label's line.
            Row(Modifier.height(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(1.dp)); Icon(if (loss) NavIcons.arrowDown else NavIcons.arrowUp, null, Modifier.offset(y = 0.5.dp).size(width = 7.5.dp, height = 8.75.dp), tint = oc); Spacer(Modifier.width(3.5.dp))
                Text("Overall " + (if (loss) "Loss" else "Gain"), fontSize = 12.sp, lineHeight = 16.sp, color = white); Spacer(Modifier.width(3.5.dp))
                Text(withPct(amt(overall), oc, overallPct), fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = white, maxLines = 1, softWrap = false, modifier = Modifier.offset(y = 1.dp))
            }
            Row(Modifier.padding(top = 10.dp)) {
                Column(Modifier.weight(1f)) { Text("Invested Value", fontSize = 12.sp, lineHeight = 16.sp, color = white); Text(amt(invested, 0), fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = white, modifier = Modifier.padding(top = 1.dp)) }
                Column(horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Icon(if (down) NavIcons.arrowDown else NavIcons.arrowUp, null, Modifier.size(width = 8.1.dp, height = 9.4.dp), tint = tc); Spacer(Modifier.width(3.dp)); Text("Today's " + (if (down) "Loss" else "Gain"), fontSize = 12.sp, lineHeight = 16.sp, color = white) }
                    Text(withPct(today?.let { (if (onAnalyze != null && !hidden && it.signum() > 0) "+ " else "") + amt(it) } ?: "—", tc, todayPct), fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = white, maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 1.dp).testTag("wealth_today"))
                }
            }
        }
        Row(Modifier.fillMaxWidth().background(WealthStrip).padding(start = 14.dp, end = 20.dp, top = 8.dp, bottom = 11.5.dp), verticalAlignment = Alignment.CenterVertically) {
            onAnalyze?.let { a -> Row(Modifier.clickable(onClick = a).testTag("analyze"), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(1.dp)); PulseIcon(); Spacer(Modifier.width(4.5.dp))
                Text("ANALYZE", fontSize = 12.sp, lineHeight = 16.sp, color = VerifyCyan)
            } }
            Spacer(Modifier.weight(1f))
            Row(Modifier.clickable(onClick = onVerify).testTag("verify_to_sell"), verticalAlignment = Alignment.CenterVertically) {
                Text("VERIFY TO SELL", fontSize = 12.sp, lineHeight = 16.sp, color = VerifyCyan)
                Spacer(Modifier.width(2.dp)); Icon(NavIcons.lock, null, Modifier.size(12.dp), tint = VerifyCyan)
            }
        }
    }
}

/**
 * Equity tab: the summary card for stocks alone (with ANALYZE) on white, then on a pale page a search box with a filter button, one
 * raised card per stock held ("qty X ATP avg", P&L with %, LTP with the day's %), closed stocks faded under INACTIVE STOCKS, and the
 * look-only TPIN strip pinned at the bottom. The filter button opens the Sort By / Filter By sheet; its choices last until the app closes.
 */
@Composable
private fun EquityTab(holdings: List<Position>, stats: Map<String, HoldingStats>, eq: AssetSum, quotes: Map<String, com.papertrade.app.data.market.MarketQuote>, v: PortfolioValuation?, hidden: Boolean, onEye: () -> Unit,
                      nav: Nav, onSoon: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }; var sheet by remember { mutableStateOf(false) }; val view = equityView
    val rows = holdings.map { p -> eqRow(p, quotes[p.instrumentId], stats[p.instrumentId]) }
    val shown = rows.filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) }
    // Filters pick among the stocks held; closed stocks are hidden while any filter is on.
    val active = sortRows(shown.filter { it.p.isOpen && passes(it, view.filters) }, view.sort)
    val inactive = if (view.filters.isEmpty()) sortRows(shown.filter { !it.p.isOpen }, view.sort) else emptyList()
    val ink = cardInk(); val label = labelInk()
    // One stock: 72.5 dp tall, the two lines sitting below the middle as in the reference. Detailed view adds an Invested / Current line.
    val stockCard: @Composable (EqRow) -> Unit = { r -> val p = r.p
        Card(Modifier.padding(horizontal = 8.dp, vertical = 4.5.dp).fillMaxWidth().alpha(if (p.isOpen) 1f else 0.5f).clickable { if (p.isOpen) nav.holding(p.instrumentId) else nav.stock(p.instrumentId) }.testTag("holding_${p.instrumentId}"),
            shape = RoundedCornerShape(6.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 19.dp, bottom = 10.5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(r.name, fontSize = 16.sp, lineHeight = 20.sp, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(if (hidden) "₹ ••••" else Fmt.rupee(r.pnl), fontSize = 16.sp, lineHeight = 20.sp, color = pnlInk(r.pnl, ink), maxLines = 1)
                    r.pnlPct?.let { Text(" (" + Fmt.pct(it) + ")", fontSize = 12.sp, lineHeight = 16.sp, color = ink, maxLines = 1, modifier = Modifier.padding(start = 1.dp)) }
                }
                Row(Modifier.padding(top = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${p.quantity} X ", fontSize = 12.sp, lineHeight = 16.sp, color = ink); Text("ATP ", fontSize = 12.sp, lineHeight = 16.sp, color = label)
                    Text(Fmt.rupee(r.atp), fontSize = 12.sp, lineHeight = 16.sp, color = ink, maxLines = 1, modifier = Modifier.weight(1f))
                    Text("LTP ", fontSize = 12.sp, lineHeight = 16.sp, color = label)
                    Text(Fmt.rupee(r.ltp), fontSize = 12.sp, lineHeight = 16.sp, color = pnlInk(r.day, ink))
                    r.day?.let { Text(" (" + Fmt.pct(it) + ")", fontSize = 12.sp, lineHeight = 16.sp, color = ink) }
                }
                if (view.detailed && p.isOpen) Row(Modifier.padding(top = 6.dp).testTag("detail_${p.instrumentId}"), verticalAlignment = Alignment.CenterVertically) {
                    Text("Invested ", fontSize = 12.sp, lineHeight = 16.sp, color = label); Text(if (hidden) "₹ ••••" else Fmt.rupee(r.cost), fontSize = 12.sp, lineHeight = 16.sp, color = ink, maxLines = 1, modifier = Modifier.weight(1f))
                    Text("Current ", fontSize = 12.sp, lineHeight = 16.sp, color = label); Text(if (hidden) "₹ ••••" else Fmt.rupee(r.value), fontSize = 12.sp, lineHeight = 16.sp, color = ink, maxLines = 1)
                }
            }
        }
    }
    Column(Modifier.fillMaxSize().background(paleBg())) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
            item(key = "card") { Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) { WealthCard(eq.current, eq.invested, eq.today, hidden, onEye, onAnalyze = onSoon, onVerify = onSoon) } }
            item(key = "search") {
                // 48 dp: thin ring icon, 14 sp text, a square filter cell.
                Row(Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 7.5.dp).fillMaxWidth().height(48.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp)), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.width(13.dp)); SearchRing(); Spacer(Modifier.width(6.5.dp))
                    Box(Modifier.weight(1f).padding(end = 10.dp), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) Text("Search stocks by company", fontSize = 14.sp, lineHeight = 18.sp, color = subInk(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        androidx.compose.foundation.text.BasicTextField(query, { query = it }, singleLine = true, textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurface),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(Accent), modifier = Modifier.fillMaxWidth().testTag("equity_search"))
                    }
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Box(Modifier.size(48.dp).clickable { sheet = true }.testTag("equity_filter"), contentAlignment = Alignment.Center) { FilterIcon() }
                }
            }
            items(active, key = { it.p.instrumentId }) { r -> stockCard(r) }
            if (inactive.isNotEmpty()) {
                item(key = "inactive_header") { Text("INACTIVE STOCKS", fontSize = 14.sp, lineHeight = 18.sp, color = label, modifier = Modifier.padding(start = 14.dp, top = 15.dp, bottom = 7.5.dp).testTag("inactive_header")) }
                items(inactive, key = { it.p.instrumentId }) { r -> stockCard(r) }
            }
            if (active.isEmpty() && inactive.isEmpty()) item(key = "none") { Text("No stocks match", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
        }
        // Pinned reminder strip, as in the reference. Look only for now.
        Row(Modifier.fillMaxWidth().height(39.5.dp).background(TpinBg).clickable(onClick = onSoon).padding(start = 17.dp, end = 21.5.dp, top = 2.dp).testTag("tpin_strip"), verticalAlignment = Alignment.CenterVertically) {
            TpinMark(); Spacer(Modifier.width(8.5.dp))
            Text("Sell stocks without entering TPIN every time", fontSize = 12.sp, lineHeight = 16.sp, color = TpinInk, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Chevron()
        }
    }
    if (sheet) EquitySortSheet(view, rows.filter { it.p.isOpen }, { equityView = it; sheet = false }) { sheet = false }
}

/** One Equity row's numbers, worked out once for its card, the sort and the filters. A closed stock's P&L is what it realised. */
private class EqRow(val p: Position, val name: String, val atp: BigDecimal, val cost: BigDecimal, val value: BigDecimal, val pnl: BigDecimal, val pnlPct: BigDecimal?, val day: BigDecimal?, val ltp: BigDecimal?)

private fun eqRow(p: Position, q: com.papertrade.app.data.market.MarketQuote?, st: HoldingStats?): EqRow {
    val atp = st?.atp ?: p.avgPrice; val cost = st?.invested ?: Dec.money(p.avgPrice * BigDecimal(p.quantity)); val value = Dec.money((q?.ltp ?: atp) * BigDecimal(p.quantity))
    val pnl = if (p.isOpen) value - cost else p.realizedGross
    val pnlPct = if (p.isOpen && cost.signum() != 0) Dec.div(pnl * BigDecimal(100), cost) else null
    val day = q?.changePct ?: q?.prevClose?.takeIf { it.signum() != 0 }?.let { pc -> Dec.div((q.ltp - pc) * BigDecimal(100), pc) }
    return EqRow(p, p.instrumentId.substringAfter(':').removeSuffix("-EQ"), atp, cost, value, pnl, pnlPct, day, q?.ltp)
}

/** Sort choices in the sheet's order, two per group: A to Z / Z to A, then High to Low / Low to High for each number. */
private enum class EqSort(val group: Int, val desc: Boolean) { AZ(0, false), ZA(0, true), LTP_HL(1, true), LTP_LH(1, false), VAL_HL(2, true), VAL_LH(2, false), PCT_HL(3, true), PCT_LH(3, false),
    ATP_HL(4, true), ATP_LH(4, false), INV_HL(5, true), INV_LH(5, false), MV_HL(6, true), MV_LH(6, false) }

/** Filter choices; [cat] is the left-rail section. Choices in one section widen the list (any of them), sections narrow it (all of them). */
private enum class EqFilter(val cat: Int, val label: String, val test: (EqRow) -> Boolean) {
    GAINERS(0, "Gainers", { (it.day ?: BigDecimal.ZERO).signum() > 0 }), LOSERS(0, "Losers", { (it.day ?: BigDecimal.ZERO).signum() < 0 }),
    GAIN(1, "Gain", { it.pnl.signum() > 0 }), LOSS(1, "Loss", { it.pnl.signum() < 0 }), DELIVERY(2, "Delivery", { true })
}

private data class EquityView(val sort: EqSort = EqSort.AZ, val detailed: Boolean = false, val filters: Set<EqFilter> = emptySet())

/** The Equity tab's sort, filters and Detailed view: kept while the app runs, not saved. */
private var equityView by mutableStateOf(EquityView())

private fun passes(r: EqRow, f: Set<EqFilter>) = f.groupBy { it.cat }.values.all { g -> g.any { it.test(r) } }

/** Sorts by the chosen number, ties by name; rows without that number (no quote yet) go last either way. */
private fun sortRows(rows: List<EqRow>, s: EqSort): List<EqRow> {
    val byName = compareBy<EqRow, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
    if (s.group == 0) return rows.sortedWith(if (s.desc) byName.reversed() else byName)
    val key: (EqRow) -> BigDecimal? = when (s.group) { 1 -> { r -> r.day }; 2 -> { r -> r.pnl }; 3 -> { r -> r.pnlPct }; 4 -> { r -> r.atp }; 5 -> { r -> r.cost }; else -> { r -> r.value } }
    val (has, none) = rows.partition { key(it) != null }
    val num = Comparator<EqRow> { a, b -> key(a)!!.compareTo(key(b)!!) }
    return has.sortedWith((if (s.desc) num.reversed() else num).then(byName)) + none.sortedWith(byName)
}

private val SortGroups = listOf("Alphabetical Order", "LTP Change (%)", "Overall Gain & Loss (Value)", "Overall Gain & Loss (Percent)", "Average Traded Price (ATP)", "Invested Value", "Market Value")
private val FilterCats = listOf("Price Movement", "Unrealised Gain/\nLoss", "Product Type", "Market Cap", "Sector")
private val SheetLine = Color(0xFFEAEBF0)
private val ToggleTrack = Color(0xFFF5F6FA)
private val ToggleRing = Color(0xFFC2C5CC)
private val BoxInk = Color(0xFF46505C)
@Composable private fun sheetLine() = if (androidx.compose.foundation.isSystemInDarkTheme()) MaterialTheme.colorScheme.outlineVariant else SheetLine
@Composable private fun sortIconInk() = if (androidx.compose.foundation.isSystemInDarkTheme()) MaterialTheme.colorScheme.onSurface else Color(0xFF25313F)
@Composable private fun sheetStrongInk() = if (androidx.compose.foundation.isSystemInDarkTheme()) MaterialTheme.colorScheme.onSurface else Color(0xFF121A24)
@Composable private fun railInk() = if (androidx.compose.foundation.isSystemInDarkTheme()) MaterialTheme.colorScheme.onSurface else Color(0xFF293445)

/**
 * Sort By / Filter By sheet from the Equity filter button, 567 dp tall (less on short screens), white with 16 dp top corners over a dark
 * slate scrim. Sort By: a pinned Detailed view switch, then seven groups of two choices. Filter By: sections on a pale left rail, their
 * choices with a count of matching stocks on the right. RESET puts every choice back to its default; APPLY uses them and closes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EquitySortSheet(start: EquityView, held: List<EqRow>, onApply: (EquityView) -> Unit, onClose: () -> Unit) {
    var pend by remember { mutableStateOf(start) }; var tab by remember { mutableIntStateOf(0) }; var cat by remember { mutableIntStateOf(0) }
    val ink = slateInk(); val strong = sheetStrongInk(); val line = sheetLine()
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Color.Transparent,
        shape = androidx.compose.ui.graphics.RectangleShape, tonalElevation = 0.dp, dragHandle = null, scrimColor = Color(0xF5222C3A), contentWindowInsets = { WindowInsets(0) }) {
        // Light status bar icons over the dark scrim, as in the reference (the sheet's window would keep them dark in the light theme).
        val view = androidx.compose.ui.platform.LocalView.current
        SideEffect { (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.let { androidx.core.view.WindowCompat.getInsetsController(it, it.decorView).isAppearanceLightStatusBars = false } }
        BoxWithConstraints {
            val bars = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val h = if (maxHeight == androidx.compose.ui.unit.Dp.Infinity) 567.dp else minOf(567.dp, maxHeight - bars - 56.dp)
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)).navigationBarsPadding().height(h).testTag("equity_sheet")) {
                // Two tabs over the inner 328 dp; the selected one is blue with a 120 x 3 dp bar under it. As in the reference, "Sort By" stays semibold when not selected.
                Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 16.dp)) {
                    listOf("Sort By", "Filter By").forEachIndexed { i, t -> val on = tab == i
                        Box(Modifier.weight(1f).fillMaxHeight().clickable { tab = i }.testTag("sheet_tab_$i")) {
                            Text(t, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = if (on || i == 0) FontWeight.SemiBold else FontWeight.Normal, color = if (on) Accent else tabInk(), modifier = Modifier.align(Alignment.TopCenter).paddingFromBaseline(top = 29.5.dp))
                            if (on) Box(Modifier.align(Alignment.BottomCenter).size(120.dp, 3.dp).background(Accent))
                        }
                    }
                }
                HorizontalDivider(thickness = 2.dp, color = line)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (tab == 0) Column(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxWidth().height(48.dp).clickable { pend = pend.copy(detailed = !pend.detailed) }.testTag("detailed_view")) {
                            SortIcon(0, Modifier.offset(x = 16.dp, y = 9.47.dp))
                            Text("Detailed view", fontSize = 16.sp, lineHeight = 20.sp, color = strong, modifier = Modifier.padding(start = 56.dp).paddingFromBaseline(top = 29.47.dp))
                            SheetSwitch(pend.detailed, Modifier.align(Alignment.TopEnd).padding(top = 14.5.dp, end = 17.dp))
                        }
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp), thickness = 1.dp, color = line)
                        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
                            SortGroups.forEachIndexed { g, title ->
                                Box(Modifier.fillMaxWidth().height(96.5.dp)) {
                                    SortIcon(g + 1, Modifier.offset(x = 16.dp, y = 21.dp))
                                    Text(title, fontSize = 16.sp, lineHeight = 20.sp, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 56.dp, end = 16.dp).paddingFromBaseline(top = 41.dp))
                                    Row(Modifier.padding(start = 56.dp, end = 16.dp, top = 57.25.dp).height(39.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                        listOf(EqSort.values()[2 * g], EqSort.values()[2 * g + 1]).forEach { s ->
                                            val on = pend.sort == s; val shape = RoundedCornerShape(4.dp)
                                            Box(Modifier.weight(1f).fillMaxHeight().clip(shape).border(1.dp, if (on) Accent else line, shape).clickable { pend = pend.copy(sort = s) }.testTag("sort_${s.name}")) {
                                                Text(if (g == 0) (if (s.desc) "Z to A" else "A to Z") else if (s.desc) "High to Low" else "Low to High", fontSize = 14.sp, lineHeight = 18.sp, color = if (on) Accent else strong,
                                                    modifier = Modifier.align(Alignment.TopCenter).paddingFromBaseline(top = 24.8.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else Row(Modifier.fillMaxSize()) {
                        // Sections 43 dp apart, baseline to baseline; the selected one is blue with a 2 x 16 dp bar on the rail's right edge.
                        Column(Modifier.width(144.dp).fillMaxHeight().background(paleBg()).verticalScroll(rememberScrollState())) {
                            Spacer(Modifier.height(21.43.dp))
                            FilterCats.forEachIndexed { i, t -> val on = cat == i
                                Box(Modifier.fillMaxWidth().clickable { cat = i }.testTag("filter_cat_$i")) {
                                    Text(t, fontSize = 14.sp, lineHeight = 18.5.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = if (on) Accent else railInk(),
                                        modifier = Modifier.padding(start = 16.dp, end = 8.dp).paddingFromBaseline(top = 21.5.dp, bottom = 21.5.dp))
                                    if (on) Box(Modifier.align(Alignment.TopEnd).padding(top = 8.07.dp).size(2.dp, 16.dp).background(Accent, RoundedCornerShape(1.dp)))
                                }
                            }
                        }
                        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = 17.dp)) {
                            val opts = EqFilter.values().filter { it.cat == cat }
                            if (opts.isEmpty()) Text((if (cat == 3) "Market cap" else "Sector") + " details aren't available yet.", fontSize = 14.sp, lineHeight = 20.sp, color = subInk(),
                                modifier = Modifier.padding(start = 19.dp, end = 16.dp, top = 6.dp).testTag("filter_none"))
                            opts.forEach { f -> val on = f in pend.filters; val n = held.count(f.test)
                                Box(Modifier.fillMaxWidth().height(40.dp).clickable { pend = pend.copy(filters = if (on) pend.filters - f else pend.filters + f) }.testTag("filter_${f.name}")) {
                                    SheetCheck(on, Modifier.padding(start = 19.dp, top = 6.dp))
                                    Text(f.label, fontSize = 14.sp, lineHeight = 18.sp, color = strong, modifier = Modifier.padding(start = 47.5.dp).paddingFromBaseline(top = 20.49.dp))
                                    Box(Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 16.dp).height(22.dp).clip(RoundedCornerShape(1.5.dp)).background(ToggleTrack.takeUnless { androidx.compose.foundation.isSystemInDarkTheme() } ?: MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 4.dp)) {
                                        Text("$n " + (if (n == 1) "Stock" else "Stocks"), fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Medium, color = tabInk(), modifier = Modifier.paddingFromBaseline(top = 14.99.dp))
                                    }
                                }
                            }
                        }
                    }
                }
                // RESET and APPLY, 51.5 dp tall with 7.75 dp above and below.
                Row(Modifier.fillMaxWidth().height(67.dp).background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 7.75.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    listOf("RESET" to false, "APPLY" to true).forEach { (t, solid) -> val shape = RoundedCornerShape(4.dp)
                        Box(Modifier.weight(1f).fillMaxHeight().clip(shape).background(if (solid) Accent else Color.Transparent).border(1.dp, Accent, shape)
                            .clickable { if (solid) onApply(pend) else pend = EquityView() }.testTag("sheet_${t.lowercase()}")) {
                            Text(t, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = if (solid) Color.White else Accent, modifier = Modifier.align(Alignment.TopCenter).paddingFromBaseline(top = 31.22.dp))
                        }
                    }
                }
            }
        }
    }
}

/** Detailed view switch: a pale 35 x 19 dp pill with a grey ring knob at the left when off; blue with the knob at the right when on. */
@Composable
private fun SheetSwitch(on: Boolean, modifier: Modifier) = androidx.compose.foundation.Canvas(modifier.size(35.dp, 19.dp)) {
    drawRoundRect(if (on) Accent.copy(alpha = 0.3f) else ToggleTrack, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
    val r = 7.5.dp.toPx(); val c = androidx.compose.ui.geometry.Offset(if (on) size.width - 2.dp.toPx() - r else 2.dp.toPx() + r, size.height / 2)
    drawCircle(if (on) Accent else ToggleRing, r, c); drawCircle(if (on) Color.White else Color(0xFFF5F6FB), r - 4.dp.toPx(), c)
}

/** Filter choice box: 18 dp, a 2 dp dark rim; checked, it fills blue with a white tick. */
@Composable
private fun SheetCheck(on: Boolean, modifier: Modifier) { val rim = if (androidx.compose.foundation.isSystemInDarkTheme()) MaterialTheme.colorScheme.onSurfaceVariant else BoxInk
    androidx.compose.foundation.Canvas(modifier.size(18.dp)) {
        val w = 2.dp.toPx(); val rad = androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx())
        if (on) {
            drawRoundRect(Accent, cornerRadius = rad); fun p(x: Float, y: Float) = androidx.compose.ui.geometry.Offset(x * size.width, y * size.height)
            drawPath(androidx.compose.ui.graphics.Path().apply { p(0.22f, 0.52f).let { moveTo(it.x, it.y) }; p(0.42f, 0.71f).let { lineTo(it.x, it.y) }; p(0.78f, 0.32f).let { lineTo(it.x, it.y) } }, Color.White,
                style = androidx.compose.ui.graphics.drawscope.Stroke(w, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        } else drawRoundRect(rim, androidx.compose.ui.geometry.Offset(w / 2, w / 2), androidx.compose.ui.geometry.Size(size.width - w, size.height - w), rad, style = androidx.compose.ui.graphics.drawscope.Stroke(w))
    }
}

/**
 * The sheet's line icons, traced from the reference at 2 px per dp (numbers below are in those px): each sits on a 24 dp box whose top is
 * 20 dp above its label's baseline. 0 layers (Detailed view), 1 A-Z, 2 calendar with %, 3 down and up arrows, 4 %, 5 bell curve,
 * 6 calendar with ₹, 7 board with ₹.
 */
@Composable
private fun SortIcon(kind: Int, modifier: Modifier) { val ink = sortIconInk()
    androidx.compose.foundation.Canvas(modifier.size(24.dp)) {
        val s = size.width / 48f; fun o(x: Float, y: Float) = androidx.compose.ui.geometry.Offset(x * s, y * s)
        fun stroke(w: Float, round: Boolean) = androidx.compose.ui.graphics.drawscope.Stroke(w * s, cap = if (round) androidx.compose.ui.graphics.StrokeCap.Round else androidx.compose.ui.graphics.StrokeCap.Butt, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        fun line(w: Float, round: Boolean, vararg p: Float) = drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(p[0] * s, p[1] * s); var i = 2; while (i < p.size) { lineTo(p[i] * s, p[i + 1] * s); i += 2 } }, ink, style = stroke(w, round))
        fun ring(x: Float, y: Float, r: Float, w: Float) = drawCircle(ink, r * s, o(x, y), style = androidx.compose.ui.graphics.drawscope.Stroke(w * s))
        fun frame(l: Float, t: Float, r: Float, b: Float, rad: Float, w: Float) = drawRoundRect(ink, o(l, t), androidx.compose.ui.geometry.Size((r - l) * s, (b - t) * s), androidx.compose.ui.geometry.CornerRadius(rad * s), style = androidx.compose.ui.graphics.drawscope.Stroke(w * s))
        fun bar(l: Float, t: Float, r: Float, b: Float) = drawRect(ink, o(l, t), androidx.compose.ui.geometry.Size((r - l) * s, (b - t) * s))
        // ₹: two bars, the bowl coming down from the top bar and turning left, and the leg.
        fun rupee(l: Float, r: Float, b1: Float, b2: Float, bw: Float, bx: Float, bt: Float, bb: Float, bl: Float, kw: Float, lx0: Float, ly0: Float, lx1: Float, ly1: Float, lw: Float) {
            line(bw, false, l, b1, r, b1); line(bw, false, l, b2, r, b2)
            line(kw, false, bx, bt, bx, bb - 2.2f, bx - 0.9f, bb - 0.6f, bx - 2.6f, bb, bl, bb); line(lw, false, lx0, ly0, lx1, ly1)
        }
        when (kind) {
            0 -> { line(2.98f, true, 25f, 13.06f, 42f, 23.06f, 25f, 33.06f, 8f, 23.06f, 25f, 13.06f); line(2.98f, true, 8f, 30.06f, 25f, 40.06f, 42f, 30.06f); line(2.98f, true, 8f, 37.06f, 25f, 47.06f, 42f, 37.06f) }
            1 -> { line(3.05f, false, 5.83f, 41.52f, 13.25f, 18.95f); line(3.05f, false, 13.25f, 18.95f, 21.3f, 41.52f); line(3f, false, 8.46f, 33.52f, 18.45f, 33.52f); bar(22.5f, 27.02f, 27.25f, 30.02f)
                bar(28f, 18.64f, 43.7f, 21.66f); bar(28f, 37.81f, 43.7f, 40.83f); line(3f, false, 42.56f, 20.15f, 29.3f, 39.32f) }
            2 -> { frame(6f, 16.02f, 42f, 50.08f, 4.25f, 3f); line(2.9f, true, 16f, 12.02f, 16f, 18.02f); line(2.9f, true, 32f, 12.02f, 32f, 18.02f)
                ring(17f, 27.02f, 3.1f, 3.2f); ring(31f, 41.02f, 3.1f, 3.2f); line(3.3f, true, 32.17f, 26.02f, 15.89f, 42.22f) }
            3 -> { line(3f, true, 15f, 19.02f, 15f, 42.19f); line(3f, true, 9.01f, 35.97f, 15f, 42.19f, 20.99f, 35.97f); line(3f, true, 33f, 43.02f, 33f, 19.96f); line(3f, true, 27.01f, 26.04f, 33f, 19.96f, 38.99f, 26.04f) }
            4 -> { ring(14.36f, 20.42f, 4.38f, 3.47f); ring(33.6f, 39.62f, 4.38f, 3.47f); line(3.38f, false, 36.85f, 17.17f, 10.71f, 43.37f) }
            5 -> { drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(10.84f * s, 45.06f * s); cubicTo(13.46f * s, 29.94f * s, 17.31f * s, 15.02f * s, 24.17f * s, 15.02f * s); cubicTo(30.72f * s, 15.02f * s, 35.86f * s, 29.94f * s, 37.86f * s, 45.06f * s) }, ink, style = stroke(3f, false))
                line(3f, true, 2.85f, 44.94f, 45.16f, 44.94f); line(3f, true, 2.3f, 39.68f, 4.45f, 43.73f); line(3f, true, 44.7f, 39.68f, 43.23f, 43.73f)
                for (i in 0..5) { val x = 4f + 8f * i; line(3.1f, true, x - 1f, 29.04f, x + 1f, 29.04f) } }
            6 -> { frame(3.7f, 12.66f, 44.3f, 52.21f, 3.4f, 3.6f); line(3.52f, true, 15.02f, 7.81f, 15.02f, 14.33f); line(3.52f, true, 32.94f, 7.81f, 32.94f, 14.33f)
                rupee(17.3f, 30.7f, 24.46f, 28.96f, 2.3f, 25.59f, 25.06f, 32.85f, 17.5f, 2.55f, 18.2f, 32.86f, 28.31f, 41.96f, 2.38f) }
            else -> { frame(3.5f, 13.44f, 43.05f, 45.18f, 2.32f, 3.55f); line(3.6f, true, 23.43f, 8.34f, 23.43f, 13.44f); line(3.5f, true, 12.19f, 47.54f, 9.38f, 51.79f); line(3.5f, true, 34.19f, 47.54f, 37.06f, 51.79f)
                rupee(16.3f, 29.5f, 22.16f, 26.29f, 2.1f, 24.95f, 22.54f, 30.1f, 16.75f, 2.45f, 16.67f, 30.12f, 26.93f, 39.29f, 2.4f) }
        }
    }
}

private val TpinBg = androidx.compose.ui.graphics.Color(0xFFEAE4F7)
private val TpinPurple = androidx.compose.ui.graphics.Color(0xFF581EBC)
private val TpinInk = androidx.compose.ui.graphics.Color(0xFF2A2E3C)
private val VerifyCyan = androidx.compose.ui.graphics.Color(0xFF2FC3D6)
private val IconInk = androidx.compose.ui.graphics.Color(0xFF2F3A52)
private val CandleRed = androidx.compose.ui.graphics.Color(0xFFD0504F)
private val CandleGreen = androidx.compose.ui.graphics.Color(0xFF2EB67D)
private val CandleTeal = androidx.compose.ui.graphics.Color(0xFF3FA896)

/** Equity asset icon: four plain rounded bars, red and teal, under a thin rising arrow. */
@Composable
private fun EquityIcon() = androidx.compose.foundation.Canvas(Modifier.size(width = 26.dp, height = 28.dp)) {
    val w = size.width; val h = size.height; val sw = 1.25.dp.toPx(); val round = androidx.compose.ui.graphics.StrokeCap.Round
    listOf(Triple(0.14f, 0.60f, CandleRed), Triple(0.38f, 0.52f, CandleTeal), Triple(0.62f, 0.60f, CandleRed), Triple(0.86f, 0.42f, CandleTeal)).forEach { (x, top, c) ->
        drawLine(c, androidx.compose.ui.geometry.Offset(x * w, top * h), androidx.compose.ui.geometry.Offset(x * w, (top + 0.34f) * h), 0.12f * w, cap = round)
    }
    val pts = listOf(0.02f to 0.44f, 0.32f to 0.20f, 0.54f to 0.34f, 0.96f to 0.04f).map { (x, y) -> androidx.compose.ui.geometry.Offset(x * w, y * h) }
    pts.zipWithNext().forEach { (a, b) -> drawLine(IconInk, a, b, sw, cap = round) }
    val tip = pts.last()
    drawLine(IconInk, tip, androidx.compose.ui.geometry.Offset(tip.x - 0.22f * w, tip.y), sw, cap = round)
    drawLine(IconInk, tip, androidx.compose.ui.geometry.Offset(tip.x, tip.y + 0.20f * h), sw, cap = round)
}

/** Mutual funds asset icon: a thin outlined money bag with a rounded loop on top and a gold rupee coin. */
@Composable
private fun FundIcon() = Box(Modifier.size(width = 27.dp, height = 28.dp), contentAlignment = Alignment.Center) {
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val w = size.width; val h = size.height; val st = androidx.compose.ui.graphics.drawscope.Stroke(1.25.dp.toPx(), join = androidx.compose.ui.graphics.StrokeJoin.Round)
        val bag = androidx.compose.ui.graphics.Path().apply {
            moveTo(0.36f * w, 0.30f * h); cubicTo(0.10f * w, 0.42f * h, -0.02f * w, 0.70f * h, 0.06f * w, 0.86f * h); cubicTo(0.10f * w, 0.96f * h, 0.20f * w, 0.98f * h, 0.30f * w, 0.98f * h)
            lineTo(0.70f * w, 0.98f * h); cubicTo(0.80f * w, 0.98f * h, 0.90f * w, 0.96f * h, 0.94f * w, 0.86f * h); cubicTo(1.02f * w, 0.70f * h, 0.90f * w, 0.42f * h, 0.64f * w, 0.30f * h)
        }
        drawPath(bag, IconInk, style = st)
        drawRoundRect(IconInk, androidx.compose.ui.geometry.Offset(0.30f * w, 0.03f * h), androidx.compose.ui.geometry.Size(0.40f * w, 0.27f * h), androidx.compose.ui.geometry.CornerRadius(0.12f * w), style = st)
        drawCircle(androidx.compose.ui.graphics.Color(0xFFF2A93B), 0.21f * w, androidx.compose.ui.geometry.Offset(0.5f * w, 0.66f * h))
    }
    Text("₹", fontSize = 8.sp, lineHeight = 8.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.offset(y = 4.5.dp))
}

/** MTF icon: two thin rings with a purple segment between them at the top right, and a percent sign. */
@Composable
private fun MtfIcon() = Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val r = size.minDimension / 2; val sw = 1.25.dp.toPx()
        drawCircle(IconInk, r - sw / 2, style = androidx.compose.ui.graphics.drawscope.Stroke(sw))
        drawCircle(IconInk, r * 0.60f, style = androidx.compose.ui.graphics.drawscope.Stroke(sw))
        val mid = r * 0.79f
        drawArc(androidx.compose.ui.graphics.Color(0xFF6A3FE0), -72f, 68f, false, androidx.compose.ui.geometry.Offset(r - mid, r - mid), androidx.compose.ui.geometry.Size(mid * 2, mid * 2), style = androidx.compose.ui.graphics.drawscope.Stroke(r * 0.36f))
    }
    Text("%", fontSize = 8.sp, lineHeight = 8.sp, fontWeight = FontWeight.Bold, color = IconInk)
}

/** Start SIP icon: an outlined calendar with a solid blue top bar, two rings and six dots. */
@Composable
internal fun SipIcon() = androidx.compose.foundation.Canvas(Modifier.size(width = 20.dp, height = 23.dp)) {
    val w = size.width; val h = size.height; val sw = 1.25.dp.toPx(); val rad = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx())
    val top = 0.13f * h; val bar = 0.30f * h
    drawRoundRect(Accent, androidx.compose.ui.geometry.Offset(sw / 2, top), androidx.compose.ui.geometry.Size(w - sw, bar), rad)
    drawRect(Accent, androidx.compose.ui.geometry.Offset(sw / 2, top + bar / 2), androidx.compose.ui.geometry.Size(w - sw, bar / 2))
    drawRoundRect(IconInk, androidx.compose.ui.geometry.Offset(sw / 2, top), androidx.compose.ui.geometry.Size(w - sw, h - top - sw / 2), rad, style = androidx.compose.ui.graphics.drawscope.Stroke(sw))
    listOf(0.30f, 0.70f).forEach { x -> drawLine(IconInk, androidx.compose.ui.geometry.Offset(x * w, 0.02f * h), androidx.compose.ui.geometry.Offset(x * w, 0.20f * h), sw, cap = androidx.compose.ui.graphics.StrokeCap.Round) }
    listOf(0.62f, 0.80f).forEach { y -> listOf(0.27f, 0.50f, 0.73f).forEach { x -> drawCircle(IconInk, 0.05f * w, androidx.compose.ui.geometry.Offset(x * w, y * h)) } }
}

/** A white block with an icon, title and line on the left and an outlined button on the right (MTF Borrowing, Start SIP). Look only for now. */
@Composable
internal fun PromoRow(icon: @Composable () -> Unit, title: String, line: String, button: String, onClick: () -> Unit, tag: String, textBottom: androidx.compose.ui.unit.Dp = 3.5.dp, buttonDy: androidx.compose.ui.unit.Dp = (-0.5).dp) {
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).height(64.dp).padding(horizontal = 12.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(40.dp), contentAlignment = Alignment.Center) { icon() }; Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f).padding(bottom = textBottom)) {
            Text(title, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = titleInk(), maxLines = 1)
            Text(line, fontSize = 12.sp, lineHeight = 16.sp, color = subInk(), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 0.5.dp))
        }
        Box(Modifier.offset(y = buttonDy)) { SmallOutlined(button, onClick) }
    }
}

/** Tools: a 3 x 2 grid of tiles with page dots under it. Look only for now. */
@Composable
private fun ToolsGrid(onClick: () -> Unit) {
    val tiles = listOf("Buy Back" to Icons.Outlined.Autorenew, "Edit Buy Price" to Icons.Outlined.InsertDriveFile, "Profit & Loss" to Icons.Outlined.BarChart,
        "Tax Report" to Icons.Outlined.Description, "Trades and Charges" to Icons.Outlined.Receipt, "Stock SIP" to Icons.Outlined.Spa)
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(start = 12.dp, end = 12.dp, top = 11.5.dp, bottom = 16.dp).testTag("tools")) {
        Text("AngelOne Tools", fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, color = titleInk(), modifier = Modifier.padding(start = 4.dp, bottom = 16.dp))
        tiles.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(bottom = 11.dp), horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                row.forEach { (label, icon) ->
                    Column(Modifier.weight(1f).height(84.dp).clip(RoundedCornerShape(10.dp)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Box(contentAlignment = Alignment.Center) { // rupee marks on Buy Back and Edit Buy Price
                            Icon(icon, null, Modifier.size(30.dp), tint = if (label == "Profit & Loss") Accent else IconInk)
                            if (label == "Buy Back" || label == "Edit Buy Price") Text("₹", fontSize = 11.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, color = IconInk, modifier = Modifier.offset(y = if (label == "Buy Back") 0.dp else 2.dp))
                        }
                        Text(label, fontSize = 13.sp, lineHeight = 16.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.Center) {
            Box(Modifier.size(16.dp, 5.dp).clip(RoundedCornerShape(3.dp)).background(Accent)); Spacer(Modifier.width(5.dp))
            Box(Modifier.size(5.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.outline))
        }
    }
}

/**
 * News: a sideways row of cards, one per held stock with its day change. The app has no news source yet, so each card says that
 * headlines will show there; nothing is made up.
 */
@Composable
private fun NewsStrip(movers: List<Pair<String, BigDecimal?>>, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(vertical = 16.dp).testTag("news")) {
        Row(Modifier.padding(horizontal = 16.dp).clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
            Text("News", fontSize = 18.sp, fontWeight = FontWeight.Medium); Spacer(Modifier.width(6.dp))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(24.dp), tint = Accent)
        }
        val cards = movers.ifEmpty { listOf("" to null) }
        androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 12.dp)) {
            items(cards.size) { i -> val (sym, chg) = cards[i]
                Column(Modifier.width(300.dp).clip(RoundedCornerShape(10.dp)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Market news", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        Text("COMING SOON", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = CandleGreen, modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(CandleGreen.copy(alpha = 0.12f)).padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (sym.isEmpty()) "News for your stocks" else "News for $sym", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(22.dp))
                    }
                    Text("Headlines about the stocks you hold will show here.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, modifier = Modifier.padding(top = 6.dp))
                    if (sym.isNotEmpty()) Row(Modifier.padding(top = 10.dp)) {
                        val c = if ((chg ?: BigDecimal.ZERO).signum() < 0) CandleRed else CandleGreen
                        Text("$sym  " + (chg?.let { Fmt.pct(it) } ?: "—"), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = c,
                            modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(c.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }
            }
        }
    }
}

/**
 * One Assets row: invested value and gain on the right, or a short dark line ([emptyText], then [emptyStrong] in Medium) and an
 * outlined button when nothing is held yet.
 */
@Composable
private fun AssetRow(icon: @Composable () -> Unit, title: String, s: AssetSum, has: Boolean, todayView: Boolean, hidden: Boolean,
                     emptyText: String, button: String, onButton: () -> Unit, onOpen: () -> Unit, tag: String, emptyStrong: String = "") {
    // 66 dp either way. With holdings the second line sits 4.5 dp under the title; the empty line sits 2.5 dp under it and the whole
    // block rides a little higher. The icon sits above the middle in both.
    Row(Modifier.fillMaxWidth().clickable(enabled = has, onClick = onOpen).padding(start = 12.dp, end = 12.dp, top = if (has) 16.dp else 15.5.dp, bottom = if (has) 11.5.dp else 14.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.offset(y = if (has) (-3).dp else (-2).dp).size(width = 40.dp, height = 36.dp), contentAlignment = Alignment.Center) { icon() }; Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = titleInk(), maxLines = 1)
            val ink = titleInk()
            Text(if (has) buildAnnotatedString { append("Invested Value "); withStyle(SpanStyle(color = ink)) { append(if (hidden) "₹ ••••" else Fmt.rupee(s.invested, 0)) } }
                else buildAnnotatedString { append(emptyText); withStyle(SpanStyle(fontWeight = FontWeight.Medium)) { append(emptyStrong) } },
                fontSize = 12.sp, lineHeight = 16.sp, color = if (has) subInk() else ink, maxLines = if (has) 1 else 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = if (has) 4.5.dp else 2.5.dp))
        }
        if (has) Column(horizontalAlignment = Alignment.End) {
            val v = if (todayView) s.today else s.pnl
            val pnlInk = pnlInk(v, MaterialTheme.colorScheme.onSurface)
            Text(v?.let { if (hidden) "₹ ••••" else signedRupee(it) } ?: "—", fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = pnlInk)
            if (v != null && !todayView) Text(Fmt.pct(s.pct(v)), fontSize = 12.sp, lineHeight = 16.sp, color = pnlInk, modifier = Modifier.padding(top = 4.5.dp).offset(y = 0.5.dp))
        } else { Spacer(Modifier.width(8.dp)); Box(Modifier.offset(y = (-1).dp)) { SmallOutlined(button, onButton) } }
    }
}

/** Mutual Funds tab: one row per fund (name, "units · Avg", P&L, NAV); tapping opens its details. */
@Composable
private fun FundRows(funds: List<com.papertrade.app.data.repo.MutualFundHolding>, onOpen: (com.papertrade.app.data.repo.MutualFundHolding) -> Unit, onAdd: () -> Unit) {
    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp)) {
        items(funds, key = { "mf_" + it.schemeCode }) { f ->
            Column(Modifier.fillMaxWidth().clickable { onOpen(f) }.testTag("fund_${f.schemeCode}")) {
                Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(f.name, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text("${f.units.toPlainString()} units · Avg ${Fmt.rupee(f.avgNav)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text((if (f.pnl.signum() > 0) "+" else "") + Fmt.rupee(f.pnl), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Fmt.color(f.pnl, MaterialTheme.colorScheme.onSurface))
                        Text("NAV ${Fmt.rupee(f.nav)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        item(key = "add_fund") { TextButton(onAdd, Modifier.testTag("holdings_add_fund")) { Text("+ Add a mutual fund") } }
    }
}

/**
 * Portfolio, My Wealth page: everything in the app added up. Cash and F&O come from the virtual account (F&O = open futures' unrealised
 * P&L plus options at market), stocks at market value, and mutual funds at the latest NAV.
 */
@Composable
fun MyWealthScreen(vm: AppVM) {
    val acc by vm.account.collectAsState(); val v by vm.valuation.collectAsState(); val funds by vm.mutualFunds.collectAsState()
    val isStock = { id: String -> vm.info(id)?.segment == Segment.EQUITY || vm.info(id) == null && id.endsWith("-EQ") }
    val stocks = v?.positions?.filter { isStock(it.instrumentId) && acc?.positions?.get(it.instrumentId)?.isOpen == true }?.fold(BigDecimal.ZERO) { s, p -> s + p.marketValue } ?: BigDecimal.ZERO
    val fno = (v?.positionsValue ?: BigDecimal.ZERO) - stocks
    val mf = funds.fold(BigDecimal.ZERO) { s, f -> s + f.current }; val cash = v?.cash ?: BigDecimal.ZERO
    val total = cash + stocks + fno + mf
    Column(Modifier.fillMaxSize().background(PageGrey).verticalScroll(rememberScrollState())) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 10.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(WealthTop, WealthBottom))).padding(horizontal = 16.dp, vertical = 18.dp).testTag("my_wealth_card")) {
            Text("Total wealth", fontSize = 14.sp, color = Color(0xFFC9D2DE))
            Text(Fmt.rupee(total, 0), fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Medium, color = Color.White, modifier = Modifier.padding(top = 2.dp))
        }
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 8.dp)) {
            listOf("Cash" to cash, "Stocks" to stocks, "Futures & options" to fno, "Mutual funds" to mf).forEach { (label, amt) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Text(Fmt.rupee(amt), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

/**
 * Every account setting, as white cards 8 dp apart for the grey ACCOUNT page (which scrolls them): the virtual wallet, Add
 * to portfolio, market data, the FYERS and Upstox logins, simulation rules and backup / reset.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccountSettings(vm: AppVM, nav: Nav) {
    val acc by vm.account.collectAsState(); val v by vm.valuation.collectAsState(); val settings by vm.settings.collectAsState(); val ctx: Context = LocalContext.current
    val auth by vm.fyersAuth.collectAsState(); val upstoxAuth by vm.upstoxAuth.collectAsState()
    var confirmReset by remember { mutableStateOf(false) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        uri?.let { vm.export { text -> ctx.contentResolver.openOutputStream(it)?.use { o -> o.write(text.toByteArray()) } } } }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let { vm.import(ctx.contentResolver.openInputStream(it)?.bufferedReader()?.readText() ?: "") } }
    @Composable fun Card(modifier: Modifier, content: @Composable () -> Unit) =
        Box(modifier.clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surface).padding(4.dp)) { content() }
    // The broker in use whose login failed says so here, above its card, rather than over the trading screens.
    fun loginFailed(s: LiveSource, a: LoginState) = settings.dataMode == DataMode.LIVE_PROVIDER && settings.liveSource == s && a != LoginState.READY
    @Composable fun LoginError(s: LiveSource, a: LoginState, onLogin: () -> Unit) =
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.errorContainer).clickable(enabled = a == LoginState.NEEDS_LOGIN, onClick = onLogin)
            .padding(16.dp).testTag("${s.name.lowercase()}_login_error"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (a == LoginState.NEEDS_LOGIN) "${s.displayName} login needed for live prices. Tap here to log in." else "${s.displayName} is not set up yet, so there are no live prices. See Setup below.",
                color = MaterialTheme.colorScheme.onErrorContainer, fontWeight = FontWeight.SemiBold)
            Text("Until then, the app shows the last saved prices.", color = MaterialTheme.colorScheme.onErrorContainer, fontSize = 12.sp)
        }
    Column(Modifier.fillMaxWidth().testTag("account_settings"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                Text("Virtual wallet (simulation only)", fontWeight = FontWeight.SemiBold)
                StatRow("Starting capital", Fmt.rupee(acc?.wallet?.startingCapital)); StatRow("Available cash", Fmt.rupee(v?.availableCash)); StatRow("Reserved margin", Fmt.rupee(v?.reservedMargin))
                StatRow("Realized P&L", Fmt.signed(v?.realizedGross)); StatRow("Unrealized P&L", Fmt.signed(v?.unrealized)); StatRow("Charges", Fmt.rupee(v?.totalCharges))
                StatRow("Net P&L", Fmt.signed(v?.netPnl), Fmt.color(v?.netPnl, MaterialTheme.colorScheme.onSurface)); StatRow("Total equity", Fmt.rupee(v?.equity), Color.Unspecified)
            } }
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Your portfolio", fontWeight = FontWeight.SemiBold)
                Text("Add, edit or delete the stocks and mutual funds you already hold outside the app, at your own buy price. Cash is not used.", fontSize = 12.sp)
                OutlinedButton(nav.manageStocks, Modifier.fillMaxWidth().testTag("manage_stocks")) { Text("Manage Stocks") }
                OutlinedButton(nav.manageFunds, Modifier.fillMaxWidth().testTag("manage_funds")) { Text("Manage Mutual Funds") }
            } }
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Market data", fontWeight = FontWeight.SemiBold)
                // One toggle: synthetic demo prices, or real prices from FYERS or Upstox. Saved symbols work with either broker.
                val choice = if (settings.dataMode == DataMode.DEMO) null else settings.liveSource
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(choice == null, { vm.saveSettings(settings.copy(dataMode = DataMode.DEMO)) }, { Text("Demo") }, modifier = Modifier.testTag("mode_DEMO"))
                    LiveSource.values().forEach { s ->
                        FilterChip(choice == s, { vm.saveSettings(settings.copy(dataMode = DataMode.LIVE_PROVIDER, liveSource = s)) }, { Text(s.displayName) }, modifier = Modifier.testTag("mode_${s.name}"))
                    }
                }
                Text(if (choice == null) "Synthetic prices, no login needed." else "Real prices from ${choice.displayName}. Trades are still simulated.", fontSize = 12.sp)
            } }
            if (loginFailed(LiveSource.FYERS, auth)) LoginError(LiveSource.FYERS, auth, nav.fyersLogin)
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BrokerLogin("FYERS", auth, when (auth) {
                    LoginState.READY -> "Logged in. Renews itself every day" + (vm.fyersLoginValidUntil()?.let { "; next login needed around ${Fmt.time(it)}" } ?: "") + "."
                    LoginState.NEEDS_LOGIN -> "Not logged in (or the 15-day login ran out). Tap Log in."
                    LoginState.NOT_SET_UP -> "App details not set up yet (one time, see Setup below)."
                }, "fyers", nav.fyersLogin, vm::logoutFyers,
                    "From https://myapi.fyers.in/dashboard/. Only a hash of the secret is stored. The redirect URI must exactly match the one registered for the FYERS app.",
                    "FYERS app id", vm::setupFyers)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(settings.fyersPrime, { vm.saveSettings(settings.copy(fyersPrime = it)) }, Modifier.testTag("fyers_prime"))
                    Text("  Premium (Prime) plan")
                }
                Text(if (settings.fyersPrime) "Higher FYERS limits: updates every second if the live stream drops, up to 5,000 contracts streamed."
                    else "Free Standard plan: 5,000 requests a day, so the app streams prices and only falls back to updates every 3 seconds. Turn on only if the account has Prime.",
                    fontSize = 12.sp)
            } }
            if (loginFailed(LiveSource.UPSTOX, upstoxAuth)) LoginError(LiveSource.UPSTOX, upstoxAuth, nav.upstoxLogin)
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BrokerLogin("Upstox", upstoxAuth, when (upstoxAuth) {
                    LoginState.READY -> "Logged in until ${vm.upstoxLoginValidUntil()?.let { Fmt.time(it) } ?: "3:30 AM"}. Upstox needs a fresh login every day."
                    LoginState.NEEDS_LOGIN -> "Not logged in. Upstox logins end at 3:30 AM every day. Tap Log in."
                    LoginState.NOT_SET_UP -> "App details not set up yet (one time, see Setup below)."
                }, "upstox", nav.upstoxLogin, vm::logoutUpstox,
                    "From https://account.upstox.com/developer/apps. The API secret is stored encrypted on this phone. The redirect URI must exactly match the one registered for the Upstox app.",
                    "Upstox API key", vm::setupUpstox)
            } }
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Simulation rules", fontWeight = FontWeight.SemiBold)
                IntField("Max quote age (seconds)", settings.maxQuoteAgeSec) { vm.saveSettings(settings.copy(maxQuoteAgeSec = it.coerceIn(1, 3600))) }
                IntField("LTP-only slippage (bps)", settings.slippageBps) { vm.saveSettings(settings.copy(slippageBps = it.coerceIn(0, 1000))) }
                IntField("Partial-fill cap per tick (0 = off)", settings.partialFillCap) { vm.saveSettings(settings.copy(partialFillCap = it.coerceAtLeast(0))) }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Switch(settings.chargesEnabled, { vm.saveSettings(settings.copy(chargesEnabled = it)) }); Text("  Apply illustrative charges") }
                Text("Charge rates and margin percentages are illustrative assumptions, not official broker/exchange figures.", fontSize = 11.sp)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Switch(settings.testClosedMarket, { vm.saveSettings(settings.copy(testClosedMarket = it)) }, Modifier.testTag("test_closed_market")); Text("  Test trading when the market is closed")
                }
                Text(if (settings.testClosedMarket) "On: orders fill at the last available price, even after hours. Turn off for normal trading."
                    else "Off: market orders need a live price, as in the real market.", fontSize = 11.sp)
            } }
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Backup", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedButton({ exportLauncher.launch("papertrade-export.json") }) { Text("Export") }; OutlinedButton({ importLauncher.launch(arrayOf("application/json", "text/plain")) }) { Text("Import") } }
                Button({ confirmReset = true }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("Reset simulation to ₹13,54,510") }
            } }
    }
    if (confirmReset) AlertDialog(onDismissRequest = { confirmReset = false }, title = { Text("Reset simulation?") }, text = { Text("All orders, trades, positions, holdings and added mutual funds will be deleted. Export first if you want a backup.") },
        confirmButton = { TextButton({ vm.reset(); confirmReset = false }) { Text("Reset") } }, dismissButton = { TextButton({ confirmReset = false }) { Text("Cancel") } })
}

enum class AddKind { STOCK, FUND }

/**
 * Search a stock (from the market data provider) or a mutual fund (AMFI), then enter the buy price and units. Stock units are
 * whole shares; fund units may have decimals.
 */
@Composable
internal fun AddHoldingDialog(vm: AppVM, kind: AddKind, onDismiss: () -> Unit) {
    val fund = kind == AddKind.FUND
    var query by remember { mutableStateOf("") }; var results by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var stocks by remember { mutableStateOf<Map<String, com.papertrade.app.data.market.InstrumentInfo>>(emptyMap()) }
    var picked by remember { mutableStateOf<Pair<String, String>?>(null) }; var error by remember { mutableStateOf<String?>(null) }; var searching by remember { mutableStateOf(false) }
    var price by remember { mutableStateOf("") }; var units by remember { mutableStateOf("") }
    LaunchedEffect(query, picked) {
        if (picked != null || query.trim().length < 2) { results = emptyList(); error = null; return@LaunchedEffect }
        kotlinx.coroutines.delay(350); searching = true
        if (fund) vm.searchFunds(query).onSuccess { l -> results = l.take(8).map { it.code to it.name }; error = if (l.isEmpty()) "No fund found" else null }.onFailure { error = null }
        else vm.search(query).onSuccess { l -> val eq = l.filter { it.segment == Segment.EQUITY }.take(8); stocks = eq.associateBy { it.symbol }
            results = eq.map { it.symbol to it.name }; error = if (eq.isEmpty()) "No stock found" else null }.onFailure { error = null }
        searching = false
    }
    val p = price.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
    val u = if (fund) units.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } else units.toIntOrNull()?.takeIf { it > 0 }?.let(::BigDecimal)
    val total = if (p != null && u != null) Dec.money(p * u) else null
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (fund) "Add mutual fund" else "Add stock") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val sel = picked
            if (sel == null) {
                OutlinedTextField(query, { query = it }, label = { Text(if (fund) "Fund name" else "Stock name") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("add_query"))
                if (searching) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
                Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                    results.forEach { r ->
                        Column(Modifier.fillMaxWidth().clickable { picked = r }.padding(vertical = 8.dp).testTag("add_result_${r.first}")) {
                            Text(if (fund) r.second else r.first.substringAfter(':').removeSuffix("-EQ"), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            if (!fund) Text(r.second, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (fund) sel.second else sel.first.substringAfter(':').removeSuffix("-EQ"), Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    TextButton({ picked = null }) { Text("Change") }
                }
                OutlinedTextField(price, { s -> price = s.filter { it.isDigit() || it == '.' } }, label = { Text(if (fund) "Buy NAV (₹)" else "Buy price (₹)") }, singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal), modifier = Modifier.fillMaxWidth().testTag("add_price"))
                OutlinedTextField(units, { s -> units = s.filter { it.isDigit() || fund && it == '.' } }, label = { Text(if (fund) "Units" else "Shares") }, singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = if (fund) androidx.compose.ui.text.input.KeyboardType.Decimal else androidx.compose.ui.text.input.KeyboardType.Number), modifier = Modifier.fillMaxWidth().testTag("add_units"))
                Text("Invested ${Fmt.rupee(total)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }, confirmButton = {
        TextButton({
            val s = picked ?: return@TextButton; if (p == null || u == null) return@TextButton
            if (fund) vm.addFund(s.first, s.second, u, p, onDismiss) else stocks[s.first]?.let { vm.addHolding(it, u.toInt(), p, onDismiss) }
        }, enabled = picked != null && p != null && u != null, modifier = Modifier.testTag("add_confirm")) { Text("Add") }
    }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

/** Login status, Log in / Log out, and the one-time app setup (key, secret, redirect URI) for one broker. */
@Composable
private fun BrokerLogin(broker: String, auth: LoginState, statusText: String, tag: String, onLogin: () -> Unit, onLogout: () -> Unit,
                        setupHelp: String, keyLabel: String, onSetup: (String, String, String) -> Unit) {
    var showSetup by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf("") }; var secret by remember { mutableStateOf("") }; var redirect by remember { mutableStateOf("") }
    Text(broker, fontWeight = FontWeight.SemiBold)
    Text(statusText, fontSize = 12.sp, modifier = Modifier.testTag("${tag}_status"))
    Row { Button(onLogin, enabled = auth != LoginState.NOT_SET_UP, modifier = Modifier.testTag("${tag}_login")) { Text("Log in to $broker") }; Spacer(Modifier.width(8.dp)); OutlinedButton(onLogout, enabled = auth == LoginState.READY) { Text("Log out") } }
    TextButton({ showSetup = !showSetup }) { Text(if (showSetup) "Hide setup" else "Setup (app owner, one time)") }
    if (showSetup) {
        Text(setupHelp, fontSize = 12.sp)
        OutlinedTextField(key, { key = it }, label = { Text(keyLabel) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(secret, { secret = it }, label = { Text("App secret") }, singleLine = true, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(redirect, { redirect = it }, label = { Text("Redirect URI") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button({ onSetup(key, secret, redirect); secret = ""; showSetup = false }, enabled = key.isNotBlank() && secret.isNotBlank() && redirect.isNotBlank()) { Text("Save setup") }
    }
}

@Composable
private fun IntField(label: String, value: Int, onChange: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(text, { text = it.filter(Char::isDigit); text.toIntOrNull()?.let(onChange) }, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
}
private typealias Color = androidx.compose.ui.graphics.Color

/** ANALYZE mark: a small bare pulse line (flat, a dip, a spike, flat), as in the reference. */
@Composable
private fun PulseIcon() = androidx.compose.foundation.Canvas(Modifier.size(width = 13.75.dp, height = 12.dp)) {
    val w = size.width; val h = size.height; val sw = 1.6.dp.toPx()
    val pts = listOf(0f to 0.52f, 0.24f to 0.52f, 0.38f to 0.93f, 0.61f to 0.07f, 0.77f to 0.52f, 1f to 0.52f).map { (x, y) -> androidx.compose.ui.geometry.Offset(x * w, y * h) }
    drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }, VerifyCyan,
        style = androidx.compose.ui.graphics.drawscope.Stroke(sw, join = androidx.compose.ui.graphics.StrokeJoin.Round))
}

/** Search mark of the Equity box: a thin pale ring with a short handle. */
@Composable
private fun SearchRing() { val c = if (androidx.compose.foundation.isSystemInDarkTheme()) MaterialTheme.colorScheme.onSurfaceVariant else androidx.compose.ui.graphics.Color(0xFFA3A9AE)
    androidx.compose.foundation.Canvas(Modifier.size(width = 14.5.dp, height = 17.dp)) {
        val sw = 1.3.dp.toPx()
        drawCircle(c, 6.55.dp.toPx(), androidx.compose.ui.geometry.Offset(7.2.dp.toPx(), 7.2.dp.toPx()), style = androidx.compose.ui.graphics.drawscope.Stroke(sw))
        drawLine(c, androidx.compose.ui.geometry.Offset(11.7.dp.toPx(), 12.1.dp.toPx()), androidx.compose.ui.geometry.Offset(13.9.dp.toPx(), 16.3.dp.toPx()), sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
    }
}

/** TPIN mark: a small purple octagon with a white exclamation mark. */
@Composable
private fun TpinMark() = androidx.compose.foundation.Canvas(Modifier.size(14.5.dp)) {
    val s = size.minDimension; val e = 0.6.dp.toPx(); val a = e + (s - 2 * e) * 0.293f; val f = s - e
    val oct = androidx.compose.ui.graphics.Path().apply { moveTo(a, e); lineTo(s - a, e); lineTo(f, a); lineTo(f, s - a); lineTo(s - a, f); lineTo(a, f); lineTo(e, s - a); lineTo(e, a); close() }
    drawPath(oct, TpinPurple); drawPath(oct, TpinPurple, style = androidx.compose.ui.graphics.drawscope.Stroke(2 * e, join = androidx.compose.ui.graphics.StrokeJoin.Round))
    drawLine(androidx.compose.ui.graphics.Color.White, androidx.compose.ui.geometry.Offset(s / 2, 0.27f * s), androidx.compose.ui.geometry.Offset(s / 2, 0.56f * s), 1.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
    drawCircle(androidx.compose.ui.graphics.Color.White, 0.85.dp.toPx(), androidx.compose.ui.geometry.Offset(s / 2, 0.735f * s))
}

/** The thin dark chevron at the end of the TPIN strip. */
@Composable
private fun Chevron() = androidx.compose.foundation.Canvas(Modifier.offset(y = (-1).dp).size(width = 5.6.dp, height = 10.dp)) {
    val w = size.width; val h = size.height; val sw = 1.4.dp.toPx(); val i = sw / 2
    drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(i, i); lineTo(w - i, h / 2); lineTo(i, h - i) }, androidx.compose.ui.graphics.Color(0xFF1C1828),
        style = androidx.compose.ui.graphics.drawscope.Stroke(sw, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
}

/** Filter mark: three small dark sliders with flat knobs (outer two low, middle high); each line breaks around its knob. */
@Composable
private fun FilterIcon() = androidx.compose.foundation.Canvas(Modifier.size(width = 15.dp, height = 12.5.dp)) {
    val h = size.height; val c = androidx.compose.ui.graphics.Color(0xFF50565C); val lw = 1.2.dp.toPx(); val kw = 3.75.dp.toPx(); val kh = 1.6.dp.toPx(); val gap = 0.9.dp.toPx()
    listOf(1.9.dp.toPx() to 0.68f, 7.5.dp.toPx() to 0.32f, 13.1.dp.toPx() to 0.68f).forEach { (cx, k) ->
        val ky = k * h
        drawLine(c, androidx.compose.ui.geometry.Offset(cx, 0f), androidx.compose.ui.geometry.Offset(cx, ky - kh / 2 - gap), lw)
        drawLine(c, androidx.compose.ui.geometry.Offset(cx, ky + kh / 2 + gap), androidx.compose.ui.geometry.Offset(cx, h), lw)
        drawRect(c, androidx.compose.ui.geometry.Offset(cx - kw / 2, ky - kh / 2), androidx.compose.ui.geometry.Size(kw, kh))
    }
}
