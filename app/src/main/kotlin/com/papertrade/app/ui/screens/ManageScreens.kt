package com.papertrade.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.papertrade.app.data.market.DataMode
import com.papertrade.app.data.repo.AddedStock
import com.papertrade.app.data.repo.MutualFundHolding
import com.papertrade.app.ui.AppVM
import com.papertrade.app.ui.Fmt
import com.papertrade.app.ui.components.DemoBanner
import com.papertrade.app.ui.theme.Accent
import com.papertrade.app.ui.theme.Demo
import com.papertrade.core.Dec
import java.math.BigDecimal

@Composable private fun mInk() = if (isSystemInDarkTheme()) MaterialTheme.colorScheme.onSurface else Color(0xFF1B212A)
@Composable private fun mSub() = if (isSystemInDarkTheme()) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF535F6A)
@Composable private fun mPale() = if (isSystemInDarkTheme()) MaterialTheme.colorScheme.surfaceVariant else Color(0xFFF5F6FB)
@Composable private fun mLine() = if (isSystemInDarkTheme()) MaterialTheme.colorScheme.outlineVariant else Color(0xFFEAEBEF)
private val DeleteRed = Color(0xFFD54D4D)
private fun short(symbol: String) = symbol.substringAfter(':').removeSuffix("-EQ")
private fun plain(v: BigDecimal) = v.stripTrailingZeros().toPlainString()

/** Account > Manage Stocks: stocks held outside the app, added at your own buy price. Add more, edit the shares and price, or delete them. */
@Composable
fun ManageStocksScreen(vm: AppVM, nav: Nav) {
    val added by vm.addedStocks.collectAsState()
    var adding by remember { mutableStateOf(false) }; var editing by remember { mutableStateOf<AddedStock?>(null) }; var deleting by remember { mutableStateOf<AddedStock?>(null) }
    if (adding) AddHoldingDialog(vm, AddKind.STOCK) { adding = false }
    editing?.let { s ->
        EditHoldingDialog("Edit ${short(s.symbol)}", "Shares", "Buy price (₹)", s.qty.toString(), plain(Dec.money(s.price)), fractional = false,
            note = if (s.traded > 0) "The ${shares(s.traded)} bought in the app ${if (s.traded == 1) "stays as it is" else "stay as they are"}." else null, onDismiss = { editing = null }) { u, p -> vm.setAdded(s.symbol, u.toInt(), p) { editing = null } }
    }
    deleting?.let { s ->
        ConfirmDelete("Delete ${short(s.symbol)}?", "The ${shares(s.qty)} you added at ${Fmt.rupee(s.price)} ${if (s.qty == 1) "comes" else "come"} out of your holdings. Cash does not change." +
            (if (s.traded > 0) " The ${shares(s.traded)} bought in the app ${if (s.traded == 1) "stays" else "stay"}." else ""), onDismiss = { deleting = null }) { vm.setAdded(s.symbol, 0, BigDecimal.ZERO) { deleting = null } }
    }
    ManagePage(vm, "Manage Stocks", "Stocks you already hold outside the app, at your own buy price. Cash is not used.", "ADD STOCK", { adding = true }, nav.back, "manage_stocks_page") {
        if (added.isEmpty()) item { EmptyNote("No stocks added yet", "Tap ADD STOCK to bring in shares you hold.") }
        items(added, key = { it.symbol }) { s ->
            ManageRow(short(s.symbol), "${shares(s.qty)} × ${Fmt.rupee(s.price)}", "Invested ${Fmt.rupee(s.cost)}",
                if (s.traded > 0) "+ ${shares(s.traded)} bought in the app" else null, null, "stock_${short(s.symbol)}", { editing = s }, { deleting = s })
        }
    }
}

/** Account > Manage Mutual Funds: funds held outside the app, with their totals. Add more, edit the units and buy NAV, or delete them. */
@Composable
fun ManageFundsScreen(vm: AppVM, nav: Nav) {
    val funds by vm.mutualFunds.collectAsState()
    var adding by remember { mutableStateOf(false) }; var editing by remember { mutableStateOf<MutualFundHolding?>(null) }; var deleting by remember { mutableStateOf<MutualFundHolding?>(null) }
    if (adding) AddHoldingDialog(vm, AddKind.FUND) { adding = false }
    editing?.let { f ->
        EditHoldingDialog("Edit fund", "Units", "Buy NAV (₹)", plain(f.units), plain(f.avgNav), fractional = true, note = f.name, onDismiss = { editing = null }) { u, p -> vm.editFund(f.schemeCode, u, p) { editing = null } }
    }
    deleting?.let { f -> ConfirmDelete("Delete this fund?", "${f.name} comes out of your mutual funds.", onDismiss = { deleting = null }) { vm.removeFund(f.schemeCode); deleting = null } }
    ManagePage(vm, "Manage Mutual Funds", "Funds you already hold, at your own buy NAV. They are valued at the latest NAV and use no cash.", "ADD MUTUAL FUND", { adding = true }, nav.back, "manage_funds_page") {
        if (funds.isEmpty()) item { EmptyNote("No mutual funds added yet", "Tap ADD MUTUAL FUND to bring in funds you hold.") }
        else item {
            val inv = funds.fold(BigDecimal.ZERO) { a, f -> a + f.invested }; val cur = funds.fold(BigDecimal.ZERO) { a, f -> a + f.current }; val pnl = cur - inv
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(mPale()).padding(12.dp).testTag("funds_totals")) {
                Total("Invested", Fmt.rupee(inv), mInk(), Modifier.weight(1f)); Total("Current", Fmt.rupee(cur), mInk(), Modifier.weight(1f))
                Total("P&L", (if (pnl.signum() > 0) "+" else "") + Fmt.rupee(pnl), pnlInk(pnl, mInk()), Modifier.weight(1f))
            }
        }
        items(funds, key = { it.schemeCode }) { f ->
            ManageRow(f.name, "${plain(f.units)} units × ${Fmt.rupee(f.avgNav, 4)}", "Invested ${Fmt.rupee(f.invested)} · Current ${Fmt.rupee(f.current)}", null,
                f.pnl, "fund_${f.schemeCode}", { editing = f }, { deleting = f })
        }
    }
}

private fun shares(n: Int) = if (n == 1) "1 share" else "$n shares"

/** The shared frame: status bar (purple in demo), DEMO banner, back arrow and title; a scrolling list; a pinned add button. */
@Composable
private fun ManagePage(vm: AppVM, title: String, intro: String, addLabel: String, onAdd: () -> Unit, onBack: () -> Unit, tag: String, content: LazyListScope.() -> Unit) {
    val settings by vm.settings.collectAsState(); val snack = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snack.showSnackbar(it) } }
    Scaffold(Modifier.testTag(tag), snackbarHost = { SnackbarHost(snack) }, containerColor = MaterialTheme.colorScheme.surface, topBar = {
        Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
            Spacer(Modifier.fillMaxWidth().background(if (settings.dataMode == DataMode.DEMO) Demo else MaterialTheme.colorScheme.surface).windowInsetsTopHeight(WindowInsets.statusBars))
            if (settings.dataMode == DataMode.DEMO) DemoBanner()
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.padding(start = 4.dp).size(48.dp).clip(CircleShape).clickable(onClick = onBack).testTag("manage_back"), contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", Modifier.size(24.dp), tint = mSub())
                }
                Spacer(Modifier.width(4.dp)); Text(title, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium, color = mInk())
            }
            HorizontalDivider(color = mLine())
        }
    }, bottomBar = {
        Column(Modifier.background(MaterialTheme.colorScheme.surface).navigationBarsPadding()) {
            HorizontalDivider(color = mLine())
            Box(Modifier.padding(16.dp, 12.dp).fillMaxWidth().height(48.dp).clip(RoundedCornerShape(4.dp)).background(Accent).clickable(onClick = onAdd).testTag("manage_add"), contentAlignment = Alignment.Center) {
                Text(addLabel, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = Color.White)
            }
        }
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(bottom = 8.dp)) {
            item { Text(intro, fontSize = 12.sp, lineHeight = 16.sp, color = mSub(), modifier = Modifier.padding(16.dp, 12.dp, 16.dp, 8.dp)) }
            content()
        }
    }
}

/** One holding: name, "units × price", invested (and current), an optional extra line, the P&L when given, then edit and delete. */
@Composable
private fun ManageRow(name: String, line1: String, line2: String, extra: String?, pnl: BigDecimal?, tag: String, onEdit: () -> Unit, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(name, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = mInk(), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(line1, fontSize = 12.sp, lineHeight = 16.sp, color = mSub())
            Text(line2, fontSize = 12.sp, lineHeight = 16.sp, color = mSub())
            pnl?.let { Text("P&L " + (if (it.signum() > 0) "+" else "") + Fmt.rupee(it), fontSize = 12.sp, lineHeight = 16.sp, color = pnlInk(it, mSub())) }
            extra?.let { Text(it, fontSize = 12.sp, lineHeight = 16.sp, color = mSub()) }
        }
        IconButton(onEdit, Modifier.testTag("${tag}_edit")) { Icon(Icons.Outlined.Edit, "Edit", Modifier.size(20.dp), tint = Accent) }
        IconButton(onDelete, Modifier.testTag("${tag}_delete")) { Icon(Icons.Outlined.Delete, "Delete", Modifier.size(20.dp), tint = DeleteRed) }
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = mLine())
}

@Composable
private fun Total(label: String, value: String, ink: Color, m: Modifier) = Column(m) {
    Text(label, fontSize = 12.sp, lineHeight = 16.sp, color = mSub()); Spacer(Modifier.height(2.dp))
    Text(value, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun EmptyNote(title: String, hint: String) = Column(Modifier.fillMaxWidth().padding(16.dp, 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Text(title, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, color = mInk()); Spacer(Modifier.height(4.dp))
    Text(hint, fontSize = 12.sp, lineHeight = 16.sp, color = mSub())
}

/** Units (whole shares, or fractional fund units) and a buy price, filled in with the current values; Save sends both. */
@Composable
private fun EditHoldingDialog(title: String, unitsLabel: String, priceLabel: String, units0: String, price0: String, fractional: Boolean, note: String?,
                              onDismiss: () -> Unit, onSave: (BigDecimal, BigDecimal) -> Unit) {
    var units by remember { mutableStateOf(units0) }; var price by remember { mutableStateOf(price0) }
    val p = price.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
    val u = if (fractional) units.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } else units.toIntOrNull()?.takeIf { it > 0 }?.let(::BigDecimal)
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            note?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            OutlinedTextField(units, { s -> units = s.filter { it.isDigit() || fractional && it == '.' } }, label = { Text(unitsLabel) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = if (fractional) KeyboardType.Decimal else KeyboardType.Number), modifier = Modifier.fillMaxWidth().testTag("edit_units"))
            OutlinedTextField(price, { s -> price = s.filter { it.isDigit() || it == '.' } }, label = { Text(priceLabel) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth().testTag("edit_price"))
            Text("Invested ${Fmt.rupee(if (p != null && u != null) Dec.money(p * u) else null)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }, confirmButton = { TextButton({ if (p != null && u != null) onSave(u, p) }, enabled = p != null && u != null, modifier = Modifier.testTag("edit_save")) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

@Composable
private fun ConfirmDelete(title: String, text: String, onDismiss: () -> Unit, onDelete: () -> Unit) = AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) },
    confirmButton = { TextButton(onDelete, Modifier.testTag("delete_confirm")) { Text("Delete", color = DeleteRed) } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
