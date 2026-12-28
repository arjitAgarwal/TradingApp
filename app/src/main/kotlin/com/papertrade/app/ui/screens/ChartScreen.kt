package com.papertrade.app.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.papertrade.app.AppContainer
import com.papertrade.app.data.market.*
import com.papertrade.app.ui.*
import com.papertrade.app.ui.components.DemoBanner
import com.papertrade.app.ui.theme.Demo
import com.papertrade.core.MarketHours
import com.papertrade.core.Side
import kotlinx.serialization.json.JsonPrimitive
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

// Measured from the reference (720 px wide, 2 px per dp). The chart's own colours are TradingView's, in assets/chart/chart.js.
private val TvInk = Color(0xFF131722); private val TvBlue = Color(0xFF2962FF); private val CardInk = Color(0xFF1A1E27); private val CardGrey = Color(0xFF454E5A)
private val Band = Color(0xFFE2E2EA); private val Sep = Color(0xFFE2E3E8); private val CardBg = Color(0xFFE8EBFA); private val CardRim = Color(0xFF485CBB)
private val ChipBg = Color(0xFFF4F6FC); private val PillRim = Color(0xFFEAEBF0); private val BuyGreen = Color(0xFF008E74); private val SellRed = Color(0xFFD54D4D)

/** Chart intervals. W is built here from daily candles; each asks for its own span of history. */
private enum class ChartIv(val label: String, val menu: String, val interval: CandleInterval, val days: Long, val weekly: Boolean = false) {
    M1("1m", "1 minute", CandleInterval.M1, 1), M5("5m", "5 minutes", CandleInterval.M5, 5), M15("15m", "15 minutes", CandleInterval.M15, 10),
    H1("1h", "1 hour", CandleInterval.H1, 30), D("D", "1 day", CandleInterval.D1, 365), W("W", "1 week", CandleInterval.D1, 1825, weekly = true)
}

private data class Indicators(val vol: Boolean = true, val bb: Boolean = true, val ma: Boolean = true, val rsi: Boolean = true)

/** Chart choices kept while the app runs, so the next chart opens the same way. */
private object ChartPrefs {
    var iv by mutableStateOf(ChartIv.W); var candles by mutableStateOf(true); var ind by mutableStateOf(Indicators()); var magnet by mutableStateOf(true); var log by mutableStateOf(false)
}

/** Drawing tools on the left; only [CROSS], [TREND] and [HLINE] are states, the rest act on tap or are drawn only. */
private enum class Tool(val js: String) { CROSS("cross"), TREND("trend"), HLINE("hline") }

/** One chart bar; times are seconds shifted to IST, as the chart shows them. */
private data class Bar(val t: Long, val o: Double, val h: Double, val l: Double, val c: Double, val v: Long)
private const val IST = 19_800L

/** Weekly bars from daily ones, each starting on the week's Monday. */
private fun weekly(c: List<Candle>): List<Bar> = c.sortedBy { it.time }.groupBy { it.time.atZone(MarketHours.IST).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }
    .map { (monday, w) -> Bar(monday.atStartOfDay(ZoneOffset.UTC).toEpochSecond(), w.first().open.toDouble(), w.maxOf { it.high.toDouble() }, w.minOf { it.low.toDouble() }, w.last().close.toDouble(), w.sumOf { it.volume }) }

private fun toBars(c: List<Candle>, iv: ChartIv): List<Bar> = if (iv.weekly) weekly(c) else c.sortedBy { it.time }.map {
    // Daily bars sit on their date's midnight, so the axis shows dates rather than times.
    val t = if (iv == ChartIv.D) it.time.atZone(MarketHours.IST).toLocalDate().atStartOfDay(ZoneOffset.UTC).toEpochSecond() else it.time.epochSecond + IST
    Bar(t, it.open.toDouble(), it.high.toDouble(), it.low.toDouble(), it.close.toDouble(), it.volume)
}.distinctBy { it.t }

/** The live price folded into the bars: the last bar grows, or a new one starts at the next slot of the bars' own spacing. */
private fun merge(b: List<Bar>, q: MarketQuote, iv: ChartIv): List<Bar> {
    val last = b.lastOrNull() ?: return b; val p = q.ltp.toDouble()
    val day = q.timestamp.atZone(MarketHours.IST).toLocalDate()
    val slot = when {
        iv.weekly -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay(ZoneOffset.UTC).toEpochSecond()
        iv == ChartIv.D -> day.atStartOfDay(ZoneOffset.UTC).toEpochSecond()
        else -> { val t = q.timestamp.epochSecond + IST
            val gap = b.takeLast(6).zipWithNext { x, y -> y.t - x.t }.sorted().let { if (it.isEmpty()) 60L else it[it.size / 2] }.coerceAtLeast(60)
            if (t < last.t + gap) last.t else last.t + (t - last.t) / gap * gap }
    }
    return when {
        slot < last.t -> b
        slot == last.t -> b.dropLast(1) + last.copy(h = maxOf(last.h, p), l = minOf(last.l, p), c = p)
        else -> b + Bar(slot, p, p, p, p, 0)
    }
}

private fun Bar.json() = "[$t,$o,$h,$l,$c,$v]"

/** The WebView that draws the chart, with calls queued until its page has loaded. */
@SuppressLint("SetJavaScriptEnabled")
private class ChartWeb(ctx: Context, onToolDone: () -> Unit, onAbout: () -> Unit) {
    val view = WebView(ctx)
    private var ready = false; private val queue = ArrayList<String>()
    fun js(s: String) { if (ready) view.evaluateJavascript(s, null) else queue += s }
    init {
        // Without a fixed size the page's height comes out as 0 inside Compose, and nothing is drawn.
        view.layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
        view.settings.javaScriptEnabled = true; view.settings.domStorageEnabled = true
        view.setBackgroundColor(android.graphics.Color.WHITE); view.isVerticalScrollBarEnabled = false; view.isHorizontalScrollBarEnabled = false
        view.addJavascriptInterface(object {
            @JavascriptInterface fun ready() { view.post { ready = true; queue.forEach { view.evaluateJavascript(it, null) }; queue.clear() } }
            @JavascriptInterface fun toolDone() { view.post(onToolDone) }
            @JavascriptInterface fun about() { view.post(onAbout) }
        }, "Android")
        // The TradingView logo links out; it opens in the browser, never inside the chart.
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                if (r.url.scheme == "file") return false
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, r.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }; return true
            }
        }
        view.webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean { android.util.Log.d("ChartWeb", "${m.message()} @${m.sourceId()}:${m.lineNumber()}"); return true }
        }
        view.loadUrl("file:///android_asset/chart/index.html")
    }
}

private fun contractLabel(i: InstrumentInfo?, symbol: String) = when {
    i?.optionType != null && i.strike != null -> "${i.underlying ?: ""} ${i.strike.stripTrailingZeros().toPlainString()} ${i.optionType}".trim()
    i?.expiry != null && i.underlying != null -> "${i.underlying} FUT${if (com.papertrade.core.Mcx.isMcx(symbol)) i.expiry.format(java.time.format.DateTimeFormatter.ofPattern(" d MMM", java.util.Locale.ENGLISH)) else ""}"
    else -> symbol.substringAfter(':').removeSuffix("-EQ").removeSuffix("-INDEX")
}

/**
 * The chart page, opened from Charts: ← with the cards (the index or stock, and a contract: the one it was opened from, or the
 * at-the-money call), a toolbar (interval, chart type, indicators, reload), drawing tools on the left, the TradingView chart,
 * Date Range / clock / log / auto, and a bottom sheet with Trade · Open Orders · Positions · Option Chain over BUY CALL / BUY PUT
 * (BUY / SELL for a stock). [key] is an index name ("NIFTY") or a stock symbol; [contract] an option or future symbol.
 */
@Composable
fun ChartScreen(vm: AppVM, key: String, contract: String?, nav: Nav) {
    val u = Underlying.values().firstOrNull { it.name == key }
    val base = u?.indexSymbol ?: key
    val quotes by vm.quotes.collectAsState(); val provider by vm.provider.collectAsState(); val settings by vm.settings.collectAsState(); val now by vm.now.collectAsState()
    // Kept across trips to the order ticket, so the contract card doesn't switch strikes under a chart of it.
    var atm by rememberSaveable(key, provider.id) { mutableStateOf<Pair<String?, String?>>(null to null) }
    LaunchedEffect(key, provider) {
        if (u != null) { if (atm.first == null) vm.optionChain(u, null, 2).onSuccess { ch -> val s = vm.quotes.value[base]?.ltp ?: ch.underlyingLtp
            ch.rows.minByOrNull { r -> s?.let { (r.strike - it).abs() } ?: r.strike }?.let { r -> atm = r.call?.symbol to r.put?.symbol } } }
        else if (!com.papertrade.core.Mcx.isMcx(key)) vm.equityInfo(key)
    }
    val card2 = contract ?: atm.first
    var sym by rememberSaveable(key) { mutableStateOf(base) }
    DisposableEffect(base, card2, sym) { vm.subscribe("chart", setOfNotNull(base, card2, sym)); onDispose { vm.unsubscribe("chart") } }

    val iv = ChartPrefs.iv; var tool by remember { mutableStateOf(Tool.CROSS) }; var tools by rememberSaveable { mutableStateOf(true) }
    var about by remember { mutableStateOf(false) }; var indicators by remember { mutableStateOf(false) }; var reload by remember { mutableIntStateOf(0) }
    val ctx = LocalContext.current
    val web = remember { ChartWeb(ctx, { tool = Tool.CROSS }, { about = true }) }
    DisposableEffect(Unit) { onDispose { web.view.destroy() } }

    // Candles for the charted symbol and interval; a failed read leaves the last bars (or none) on screen, without a message.
    var bars by remember { mutableStateOf<List<Bar>>(emptyList()) }
    val exch = Fmt.exchange(sym, u?.name, false)
    val name = (if (sym == base) (u?.name ?: contractLabel(vm.info(key), key)) else contractLabel(vm.info(sym), sym)) + " · " + exch
    LaunchedEffect(sym, iv, provider, reload) {
        provider.candles(sym, iv.interval, iv.days).onSuccess { c -> val b = toBars(c, iv)
            bars = quotes[sym]?.let { merge(b, it, iv) } ?: b
            // Drawings are kept per data source as well, so demo lines never show on a live chart.
            web.js("setData({sym:${JsonPrimitive(provider.id + "|" + sym)},name:${JsonPrimitive(name)},reset:true,bars:[${bars.joinToString(",") { it.json() }}]})")
        }
    }
    val q = quotes[sym]
    LaunchedEffect(q) { if (q != null && bars.isNotEmpty()) { val m = merge(bars, q, iv); if (m !== bars) { bars = m; web.js("upd(${m.last().json()})") } } }
    LaunchedEffect(Unit) { web.js("setLog(${ChartPrefs.log})") }
    LaunchedEffect(ChartPrefs.ind) { val i = ChartPrefs.ind; web.js("setInd({vol:${i.vol},bb:${i.bb},ma:${i.ma},rsi:${i.rsi}})") }
    LaunchedEffect(tool) { web.js("setTool('${tool.js}')") }

    Column(Modifier.fillMaxSize().background(Color.White)) {
        Spacer(Modifier.fillMaxWidth().background(if (settings.dataMode == DataMode.DEMO) Demo else Color.White).windowInsetsTopHeight(WindowInsets.statusBars))
        if (settings.dataMode == DataMode.DEMO) DemoBanner()
        Cards(vm, u, base, card2, sym, nav.back) { sym = it }
        TopTools(iv, { ChartPrefs.iv = it }, { indicators = true }) { reload++ }
        Box(Modifier.fillMaxWidth().height(4.dp).background(Band))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Row(Modifier.fillMaxSize()) {
                if (tools) {
                    LeftTools(tool, { tool = if (tool == it) Tool.CROSS else it }, { web.js("zoomIn()") }, { web.js("clearDrawings()") })
                    Box(Modifier.width(4.dp).fillMaxHeight().background(Band))
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    AndroidView({ web.view }, Modifier.weight(1f).fillMaxWidth().testTag("chart_web"))
                    HorizontalDivider(color = Band)
                    RangeBar(now, { web.js("range($it)") }, { web.js("autoScale()") }) { web.js("setLog($it)") }
                }
            }
            // The tab that folds the tools away, beside the magnet.
            Box(Modifier.padding(start = if (tools) 46.dp else 0.dp, top = 380.dp).size(20.dp, 40.dp).clip(RoundedCornerShape(topEnd = 8.dp, bottomEnd = 8.dp, topStart = if (tools) 8.dp else 0.dp, bottomStart = if (tools) 8.dp else 0.dp))
                .background(TvBlue).clickable { tools = !tools }.testTag("chart_tools_tab"), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(6.dp, 11.dp)) { val w = 1.6.dp.toPx(); val (a, b) = if (tools) size.width to 0f else 0f to size.width
                    drawLine(Color.White, Offset(a, 0f), Offset(b, size.height / 2), w, StrokeCap.Round); drawLine(Color.White, Offset(b, size.height / 2), Offset(a, size.height), w, StrokeCap.Round) }
            }
        }
        // A commodity contract's chain is its commodity's.
        val chainKey = vm.info(key)?.takeIf { com.papertrade.core.Mcx.isMcx(key) }?.let { Commodity.of(it.underlying)?.key } ?: key
        TradeSheet(nav, u, key, chainKey, sym, atm)
    }
    if (indicators) IndicatorsDialog(ChartPrefs.ind, { indicators = false }) { ChartPrefs.ind = it }
    if (about) AlertDialog(onDismissRequest = { about = false }, containerColor = Color.White, title = { Text("Charts") },
        text = { Text("Charts by TradingView Lightweight Charts™.\nCopyright (c) 2026 TradingView, Inc.\nhttps://www.tradingview.com/\nLicensed under the Apache License 2.0.", color = TvInk) },
        confirmButton = { TextButton({ about = false; runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.tradingview.com/"))) } }) { Text("tradingview.com") } },
        dismissButton = { TextButton({ about = false }) { Text("Close") } })
    // Toolbar choices that the chart applies at once.
    LaunchedEffect(ChartPrefs.candles) { web.js("setStyle('${if (ChartPrefs.candles) "candles" else "line"}')") }
    LaunchedEffect(ChartPrefs.magnet) { web.js("setMagnet(${ChartPrefs.magnet})") }
}

/** ← on a white panel, then the cards: name with "Expiry Tue", the price with ▲/▼ and the change. The charted one is outlined in blue. */
@Composable
private fun Cards(vm: AppVM, u: Underlying?, base: String, contract: String?, sym: String, onBack: () -> Unit, onPick: (String) -> Unit) {
    val quotes by vm.quotes.collectAsState(); val now by vm.now.collectAsState(); val expiries by vm.indexExpiries.collectAsState()
    val today = now.atZone(MarketHours.IST).toLocalDate()
    Box(Modifier.fillMaxWidth().height(46.dp)) {
        Row(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).padding(start = 47.5.dp, top = 4.5.dp, end = 8.dp)) {
            listOfNotNull(base, contract).forEach { s -> val on = s == sym; val q = quotes[s]; val shape = RoundedCornerShape(2.dp)
                val title = if (s == base) u?.name ?: contractLabel(vm.info(s), s) else contractLabel(vm.info(s), s)
                val exp = if (s == base) u?.let { expiries[it] }?.let { nextIndexExpiry(it, now) } else null
                Column(Modifier.widthIn(min = 187.5.dp).width(IntrinsicSize.Max).height(38.dp).clip(shape).then(if (on) Modifier.background(CardBg).border(1.dp, CardRim, shape) else Modifier)
                    .clickable(enabled = !on) { onPick(s) }.padding(start = 13.5.dp, end = 13.dp).testTag("chart_card_$s")) {
                    Row(Modifier.fillMaxWidth().height(20.dp), verticalAlignment = Alignment.Bottom) {
                        Text(title, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = CardInk, maxLines = 1, modifier = Modifier.paddingFromBaseline(top = 16.5.dp))
                        Spacer(Modifier.weight(1f).widthIn(min = 12.dp))
                        exp?.let { Box(Modifier.height(16.dp).background(ChipBg, RoundedCornerShape(2.dp)).padding(horizontal = 5.dp), contentAlignment = Alignment.Center) {
                            Text(expiryChip(it, today), fontSize = 10.sp, lineHeight = 14.sp, color = CardInk, maxLines = 1) } }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val ink = pnlInk(q?.change, CardInk)
                        Text(Fmt.inr(q?.ltp), fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, color = ink, maxLines = 1, modifier = Modifier.paddingFromBaseline(top = 13.5.dp))
                        q?.change?.takeIf { it.signum() != 0 }?.let { ch -> Canvas(Modifier.padding(start = 5.dp, top = 3.dp).size(9.dp, 5.5.dp)) {
                            val (b, t) = if (ch.signum() > 0) size.height to 0f else 0f to size.height
                            drawPath(Path().apply { moveTo(0f, b); lineTo(size.width, b); lineTo(size.width / 2, t); close() }, ink) } }
                        Text("${Fmt.signed(q?.change)} (${Fmt.pct(q?.changePct)})", fontSize = 12.sp, lineHeight = 16.sp, color = CardGrey, maxLines = 1, softWrap = false,
                            modifier = Modifier.padding(start = 10.dp).paddingFromBaseline(top = 13.5.dp))
                    }
                }
                Spacer(Modifier.width(13.dp))
            }
        }
        Box(Modifier.width(47.5.dp).fillMaxHeight().background(Color.White).clickable(onClick = onBack).testTag("chart_back"), contentAlignment = Alignment.CenterStart) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", Modifier.padding(start = 11.dp).size(24.dp), tint = CardInk)
        }
    }
}

/** Search · interval · chart type | fx · layouts · templates · reload · sparkle, split by thin rules. Search, layouts, templates and the sparkle are drawn only. */
@Composable
private fun TopTools(iv: ChartIv, onIv: (ChartIv) -> Unit, onIndicators: () -> Unit, onReload: () -> Unit) {
    var ivMenu by remember { mutableStateOf(false) }; var typeMenu by remember { mutableStateOf(false) }
    // Item widths from the reference: the rules fall between items, except between fx and layouts.
    Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) {
        ToolSlot(42.dp, "chart_search") { Icon(Icons.Outlined.Search, "Search", Modifier.size(24.dp), tint = TvInk) }
        Rule()
        Box { ToolSlot(45.dp, "chart_interval", { ivMenu = true }) { Text(iv.label, fontSize = 16.sp, lineHeight = 20.sp, color = TvInk) }
            DropdownMenu(ivMenu, { ivMenu = false }, containerColor = Color.White) { ChartIv.values().forEach { i ->
                DropdownMenuItem({ Text(i.menu, color = if (i == iv) TvBlue else TvInk, fontSize = 14.sp) }, { ivMenu = false; onIv(i) }, Modifier.testTag("chart_iv_${i.label}")) } } }
        Rule()
        Box { ToolSlot(46.dp, "chart_type", { typeMenu = true }) { Icon(Icons.Outlined.CandlestickChart, "Chart type", Modifier.size(24.dp), tint = TvInk) }
            DropdownMenu(typeMenu, { typeMenu = false }, containerColor = Color.White) {
                listOf(true to "Candles", false to "Line").forEach { (c, t) -> DropdownMenuItem({ Text(t, color = if (ChartPrefs.candles == c) TvBlue else TvInk, fontSize = 14.sp) }, { typeMenu = false; ChartPrefs.candles = c }) } } }
        Rule()
        ToolSlot(42.dp, "chart_fx", onIndicators) { Text("ƒx", fontSize = 18.sp, lineHeight = 20.sp, color = TvInk, fontWeight = FontWeight.Light) }
        ToolSlot(42.dp, "chart_layouts") { Icon(Icons.Outlined.GridView, null, Modifier.size(24.dp), tint = TvInk) }
        Rule()
        ToolSlot(45.dp, "chart_templates") { Icon(Icons.Outlined.DesignServices, null, Modifier.size(24.dp), tint = TvInk) }
        Rule()
        ToolSlot(48.dp, "chart_reload", onReload) { Icon(Icons.Outlined.Refresh, "Reload", Modifier.size(24.dp), tint = TvInk) }
        Rule()
        ToolSlot(44.dp, "chart_spark") { Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(22.dp), tint = TvInk) }
    }
}

@Composable private fun Rule() = Box(Modifier.width(1.dp).height(22.dp).background(Sep))

@Composable
private fun ToolSlot(w: Dp, tag: String, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) =
    Box(Modifier.width(w).fillMaxHeight().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).testTag(tag), contentAlignment = Alignment.Center) { content() }

/**
 * Drawing tools, 52 dp wide and scrolling: crosshair, trend line, horizontal line, then pattern, prediction, brush, text and
 * emoji (drawn only); ruler (drawn only) and zoom in; the magnet (snaps the crosshair and drawings to prices), lock (drawn only)
 * and the bin, which removes this symbol's drawings. The chosen tool is blue.
 */
@Composable
private fun LeftTools(tool: Tool, onTool: (Tool) -> Unit, onZoom: () -> Unit, onClear: () -> Unit) {
    Column(Modifier.width(52.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = 6.25.dp)) {
        LeftSlot("tool_cross", { onTool(Tool.CROSS) }) { Line(tool == Tool.CROSS) { c, w -> crosshair(c, w) } }
        LeftSlot("tool_trend", { onTool(Tool.TREND) }) { Line(tool == Tool.TREND) { c, w -> trend(c, w) } }
        LeftSlot("tool_hline", { onTool(Tool.HLINE) }) { Line(tool == Tool.HLINE) { c, w -> hlines(c, w) } }
        LeftSlot("tool_pattern") { Line(false) { c, w -> pattern(c, w) } }
        LeftSlot("tool_predict") { Line(false) { c, w -> predict(c, w) } }
        LeftSlot("tool_brush") { Glyph(Icons.Outlined.Brush) }
        LeftSlot("tool_text") { Glyph(Icons.Outlined.Title) }
        LeftSlot("tool_emoji") { Glyph(Icons.Outlined.SentimentSatisfied) }
        LeftRule()
        LeftSlot("tool_ruler") { Icon(Icons.Outlined.Straighten, null, Modifier.size(26.dp).rotate(-45f), tint = TvInk) }
        LeftSlot("tool_zoom", onZoom) { Glyph(Icons.Outlined.ZoomIn) }
        LeftRule()
        LeftSlot("tool_magnet", { ChartPrefs.magnet = !ChartPrefs.magnet }) {
            val on = ChartPrefs.magnet
            Box(Modifier.size(26.5.dp).background(if (on) TvBlue else Color.Transparent, RoundedCornerShape(4.dp)), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(18.dp)) { magnet(if (on) Color.White else TvInk, 1.3.dp.toPx()) }
            }
        }
        LeftSlot("tool_lock") { Glyph(Icons.Outlined.EditOff) }
        LeftSlot("tool_clear", onClear) { Glyph(Icons.Outlined.DeleteOutline) }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable private fun LeftRule() = Box(Modifier.fillMaxWidth().height(16.dp), contentAlignment = Alignment.Center) { HorizontalDivider(Modifier.padding(horizontal = 8.dp), color = Band) }

@Composable
private fun LeftSlot(tag: String, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) =
    Box(Modifier.fillMaxWidth().height(35.5.dp).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).testTag(tag), contentAlignment = Alignment.Center) { content() }

@Composable private fun Glyph(i: ImageVector) = Icon(i, null, Modifier.size(24.dp), tint = TvInk)

/** A line icon on a 24 dp square, blue when its tool is on. */
@Composable
private fun Line(on: Boolean, d: DrawScope.(Color, Float) -> Unit) = Canvas(Modifier.size(24.dp)) { d(if (on) TvBlue else TvInk, 1.2.dp.toPx()) }

private fun DrawScope.p(x: Float, y: Float) = Offset(x.dp.toPx(), y.dp.toPx())
private fun DrawScope.crosshair(c: Color, w: Float) {
    listOf(p(1f, 12f) to p(8f, 12f), p(16f, 12f) to p(23f, 12f), p(12f, 1f) to p(12f, 8f), p(12f, 16f) to p(12f, 23f)).forEach { (a, b) -> drawLine(c, a, b, w) }
}
private fun DrawScope.ring(c: Color, w: Float, x: Float, y: Float) = drawCircle(c, 2.dp.toPx(), p(x, y), style = Stroke(w))
private fun DrawScope.trend(c: Color, w: Float) { drawLine(c, p(5.4f, 18.6f), p(18.6f, 5.4f), w); ring(c, w, 4f, 20f); ring(c, w, 20f, 4f) }
private fun DrawScope.hlines(c: Color, w: Float) {
    listOf(4f, 9.3f, 14.6f, 20f).forEachIndexed { i, y -> val x = if (i % 2 == 0) 17f else 7f
        drawLine(c, p(1f, y), p(x - 2f, y), w); drawLine(c, p(x + 2f, y), p(23f, y), w); ring(c, w, x, y) }
}
private fun DrawScope.pattern(c: Color, w: Float) {
    val pts = listOf(p(3f, 20f), p(8f, 6f), p(13f, 15f), p(17f, 4f), p(21f, 18f))
    drawPath(Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }, c, style = Stroke(w, join = StrokeJoin.Round))
    drawLine(c, pts[0], pts[2], w); drawLine(c, pts[2], pts[4], w)
    pts.forEach { drawCircle(Color.White, 2.dp.toPx(), it); drawCircle(c, 2.dp.toPx(), it, style = Stroke(w)) }
}
private fun DrawScope.predict(c: Color, w: Float) {
    ring(c, w, 4f, 6f); ring(c, w, 4f, 18f); ring(c, w, 20f, 12f)
    drawLine(c, p(6f, 6f), p(23f, 6f), w); drawLine(c, p(6f, 18f), p(23f, 18f), w)
    drawLine(c, p(5.5f, 7.5f), p(18.3f, 10.8f), w, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 2.dp.toPx())))
}
private fun DrawScope.magnet(c: Color, w: Float) {
    // A U magnet with its poles up: two bars joined by a half ring, a band across each pole.
    val s = size.width / 18f; fun q(x: Float, y: Float) = Offset(x * s, y * s)
    val path = Path().apply { moveTo(q(3f, 1.5f).x, q(3f, 1.5f).y); lineTo(q(3f, 10f).x, q(3f, 10f).y)
        arcTo(androidx.compose.ui.geometry.Rect(q(3f, 4f), q(15f, 16f)), 180f, -180f, false); lineTo(q(15f, 1.5f).x, q(15f, 1.5f).y) }
    drawPath(path, c, style = Stroke(w, join = StrokeJoin.Round))
    val inner = Path().apply { moveTo(q(7f, 1.5f).x, q(7f, 1.5f).y); lineTo(q(7f, 10f).x, q(7f, 10f).y)
        arcTo(androidx.compose.ui.geometry.Rect(q(7f, 8f), q(11f, 12f)), 180f, -180f, false); lineTo(q(11f, 1.5f).x, q(11f, 1.5f).y) }
    drawPath(inner, c, style = Stroke(w, join = StrokeJoin.Round))
    drawLine(c, q(3f, 1.5f), q(7f, 1.5f), w); drawLine(c, q(11f, 1.5f), q(15f, 1.5f), w)
    drawLine(c, q(3f, 5f), q(7f, 5f), w); drawLine(c, q(11f, 5f), q(15f, 5f), w)
}

/** Date Range ⌄ (shows the last day … everything), the IST clock, then log and auto. */
@Composable
private fun RangeBar(now: Instant, onRange: (Int) -> Unit, onAuto: () -> Unit, onLog: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            Row(Modifier.fillMaxHeight().clickable { open = true }.padding(start = 15.dp, end = 8.dp).testTag("chart_range"), verticalAlignment = Alignment.CenterVertically) {
                Text("Date Range", fontSize = 14.sp, lineHeight = 18.sp, color = TvInk); Icon(Icons.Default.KeyboardArrowDown, null, Modifier.padding(start = 2.dp).size(18.dp), tint = TvInk)
            }
            DropdownMenu(open, { open = false }, containerColor = Color.White) {
                listOf("1 day" to 1, "5 days" to 5, "1 month" to 30, "3 months" to 91, "6 months" to 182, "1 year" to 365, "5 years" to 1826, "All" to 0).forEach { (t, d) ->
                    DropdownMenuItem({ Text(t, fontSize = 14.sp, color = TvInk) }, { open = false; onRange(d) }) }
            }
        }
        Spacer(Modifier.weight(1f))
        Text(now.atZone(MarketHours.IST).format(Clock) + " IST", fontSize = 14.sp, lineHeight = 18.sp, color = TvInk, maxLines = 1)
        Box(Modifier.padding(start = 10.dp).width(1.dp).height(22.dp).background(Sep))
        Text("log", fontSize = 14.sp, lineHeight = 18.sp, color = if (ChartPrefs.log) TvBlue else TvInk,
            modifier = Modifier.clickable { ChartPrefs.log = !ChartPrefs.log; onLog(ChartPrefs.log) }.padding(horizontal = 11.dp, vertical = 8.dp).testTag("chart_log"))
        Text("auto", fontSize = 14.sp, lineHeight = 18.sp, color = TvBlue, modifier = Modifier.clickable(onClick = onAuto).padding(start = 2.dp, end = 10.dp, top = 8.dp, bottom = 8.dp).testTag("chart_auto"))
    }
}

private val Clock = DateTimeFormatter.ofPattern("HH:mm:ss")

/**
 * The sheet under the chart: a handle, Trade (on) · Open Orders · Positions · Option Chain and ⋮ (drawn only), then BUY CALL /
 * BUY PUT on the nearest expiry's at-the-money strike, or BUY / SELL for a stock. Each opens the order ticket.
 */
@Composable
private fun TradeSheet(nav: Nav, u: Underlying?, key: String, chainKey: String, sym: String, atm: Pair<String?, String?>) {
    Column(Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding()) {
        HorizontalDivider(color = PillRim)
        Box(Modifier.fillMaxWidth().height(22.dp), contentAlignment = Alignment.Center) { Box(Modifier.size(40.dp, 4.dp).background(PillRim, CircleShape)) }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.5.dp), verticalAlignment = Alignment.CenterVertically) {
            SheetPill("Trade", true, "chart_trade") {}
            SheetPill("Open Orders", false, "chart_open_orders") { nav.orders(0) }
            SheetPill("Positions", false, "chart_positions") { nav.orders(1) }
            SheetPill("Option Chain", false, "chart_chain") { if (u != null) nav.chain(u) else nav.stockChain(chainKey) }
            Box(Modifier.size(44.dp, 30.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(4.dp, 18.dp)) { listOf(2f, 9f, 16f).forEach { drawCircle(TvInk, 2.dp.toPx(), Offset(size.width / 2, it.dp.toPx())) } }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // A stock chart trades the stock; an index chart trades its at-the-money options, or the contract being charted.
            val contractOpen = u != null && sym != u.indexSymbol
            val (buy, sell) = when {
                u == null -> (key to Side.BUY) to (key to Side.SELL)
                contractOpen -> (sym to Side.BUY) to (sym to Side.SELL)
                else -> atm.first?.let { it to Side.BUY } to atm.second?.let { it to Side.BUY }
            }
            val (l1, l2) = if (u == null || contractOpen) "BUY" to "SELL" else "BUY CALL" to "BUY PUT"
            BigButton(l1, true, BuyGreen, buy, Modifier.weight(1f), "chart_buy") { nav.order(it.first, it.second) }
            BigButton(l2, false, SellRed, sell, Modifier.weight(1f), "chart_sell") { nav.order(it.first, it.second) }
        }
    }
}

@Composable
private fun SheetPill(t: String, on: Boolean, tag: String, onClick: () -> Unit) =
    Box(Modifier.height(30.dp).clip(CircleShape).border(1.dp, if (on) CardRim else PillRim, CircleShape).clickable(onClick = onClick).padding(horizontal = 13.dp).testTag(tag), contentAlignment = Alignment.Center) {
        Text(t, fontSize = 14.sp, lineHeight = 18.sp, color = if (on) CardRim else TvInk, maxLines = 1)
    }

@Composable
private fun BigButton(t: String, up: Boolean, bg: Color, target: Pair<String, Side>?, m: Modifier, tag: String, onClick: (Pair<String, Side>) -> Unit) =
    Row(m.height(48.dp).clip(RoundedCornerShape(4.dp)).background(if (target != null) bg else bg.copy(alpha = 0.5f)).clickable(enabled = target != null) { target?.let(onClick) }.testTag(tag),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(if (up) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward, null, Modifier.size(22.dp), tint = Color.White)
        Spacer(Modifier.width(12.dp))
        Text(t, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1)
    }

/** Indicators shown on the chart. */
@Composable
private fun IndicatorsDialog(cur: Indicators, onDismiss: () -> Unit, onChange: (Indicators) -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, containerColor = Color.White, title = { Text("Indicators") }, text = {
        Column {
            listOf(Triple("Volume", cur.vol) { v: Boolean -> cur.copy(vol = v) }, Triple("Bollinger Bands (20, 2)", cur.bb) { v: Boolean -> cur.copy(bb = v) },
                Triple("Moving Average (9)", cur.ma) { v: Boolean -> cur.copy(ma = v) }, Triple("RSI (14)", cur.rsi) { v: Boolean -> cur.copy(rsi = v) }).forEach { (t, on, f) ->
                Row(Modifier.fillMaxWidth().clickable { onChange(f(!on)) }.testTag("ind_$t"), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(on, { onChange(f(it)) }, colors = CheckboxDefaults.colors(checkedColor = TvBlue)); Text(t, color = TvInk)
                }
            }
        }
    }, confirmButton = { TextButton(onDismiss) { Text("Done") } })
}
