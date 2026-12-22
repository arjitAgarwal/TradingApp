'use strict';
// The chart of the chart page, drawn with TradingView Lightweight Charts™. The app sends candles and settings through the
// functions at the bottom (window.*); taps on drawing tools come back through the Android bridge (ready, toolDone, about).
// Times arrive already shifted to IST, so the library's UTC labels read as Indian time.
const LW = LightweightCharts;
const UP = '#089981', DOWN = '#F23645', BLUE = '#2962FF';
const app = window.Android || { ready() {}, toolDone() {}, about() {} };

const chart = LW.createChart(document.getElementById('chart'), {
  autoSize: true,
  layout: { background: { type: 'solid', color: '#FFFFFF' }, textColor: '#131722', fontSize: 12, fontFamily: 'Roboto, sans-serif',
    attributionLogo: true, panes: { separatorColor: '#E2E2EA', separatorHoverColor: 'rgba(41,98,255,0.15)', enableResize: false } },
  grid: { vertLines: { color: '#F2F4F3' }, horzLines: { color: '#F2F4F3' } },
  rightPriceScale: { borderVisible: false, scaleMargins: { top: 0.12, bottom: 0.08 } },
  timeScale: { borderVisible: false, rightOffset: 10, barSpacing: 6, timeVisible: false, secondsVisible: false },
  crosshair: { mode: LW.CrosshairMode.Magnet },
});

const lineOpts = (color, lineWidth) => ({ color, lineWidth, priceLineVisible: false, lastValueVisible: true, crosshairMarkerVisible: false });
const candle = chart.addSeries(LW.CandlestickSeries, { upColor: UP, downColor: DOWN, borderVisible: false, wickUpColor: UP, wickDownColor: DOWN,
  priceLineStyle: LW.LineStyle.Dotted });
const line = chart.addSeries(LW.LineSeries, { color: BLUE, lineWidth: 2, visible: false, priceLineStyle: LW.LineStyle.Dotted });
const vol = chart.addSeries(LW.HistogramSeries, { priceScaleId: 'vol', priceFormat: { type: 'volume' }, priceLineVisible: false, lastValueVisible: true });
chart.priceScale('vol').applyOptions({ scaleMargins: { top: 0.8, bottom: 0 } });
const bbU = chart.addSeries(LW.LineSeries, lineOpts('#2196F3', 1));
const bbM = chart.addSeries(LW.LineSeries, lineOpts('#FF6D00', 1));
const bbL = chart.addSeries(LW.LineSeries, lineOpts('#2196F3', 1));
const ma = chart.addSeries(LW.LineSeries, lineOpts('#4CAF50', 3));
let rsi = null, rsiBand = null;

/** A filled area between two lines (the Bollinger band, the RSI's 30-70 zone), drawn under the series. */
class Band {
  constructor(color) { this.color = color; this.pts = []; this.views = [{ zOrder: () => 'bottom', renderer: () => ({ draw() {}, drawBackground: t => this.paint(t) }) }]; }
  attached(p) { this.chart = p.chart; this.series = p.series; this.req = p.requestUpdate; }
  detached() { this.series = null; }
  set(pts) { this.pts = pts; if (this.req) this.req(); }
  updateAllViews() {}
  paneViews() { return this.views; }
  paint(target) {
    if (!this.series || this.pts.length < 2) return;
    const ts = this.chart.timeScale(), s = this.series, top = [], bot = [];
    for (const p of this.pts) {
      const x = ts.timeToCoordinate(p.time), a = s.priceToCoordinate(p.hi), b = s.priceToCoordinate(p.lo);
      if (x === null || a === null || b === null) continue;
      top.push([x, a]); bot.push([x, b]);
    }
    if (top.length < 2) return;
    target.useMediaCoordinateSpace(({ context: c }) => {
      c.beginPath(); top.forEach(([x, y], i) => i ? c.lineTo(x, y) : c.moveTo(x, y));
      for (let i = bot.length - 1; i >= 0; i--) c.lineTo(bot[i][0], bot[i][1]);
      c.closePath(); c.fillStyle = this.color; c.fill();
    });
  }
}

/** Trend lines (two time-price points each) and the first point of one being drawn. */
class Drawings {
  constructor() { this.trends = []; this.pending = null; this.views = [{ zOrder: () => 'top', renderer: () => ({ draw: t => this.paint(t) }) }]; }
  attached(p) { this.chart = p.chart; this.series = p.series; this.req = p.requestUpdate; }
  detached() { this.series = null; }
  update() { if (this.req) this.req(); }
  updateAllViews() {}
  paneViews() { return this.views; }
  xy(t, p) {
    const l = logicalOf(t); if (l === null) return null;
    const x = this.chart.timeScale().logicalToCoordinate(l), y = this.series.priceToCoordinate(p);
    return x === null || y === null ? null : [x, y];
  }
  paint(target) {
    if (!this.series) return;
    target.useMediaCoordinateSpace(({ context: c }) => {
      c.strokeStyle = BLUE; c.lineWidth = 2; c.lineCap = 'round';
      for (const [t1, p1, t2, p2] of this.trends) {
        const a = this.xy(t1, p1), b = this.xy(t2, p2); if (!a || !b) continue;
        c.beginPath(); c.moveTo(a[0], a[1]); c.lineTo(b[0], b[1]); c.stroke();
      }
      if (this.pending) { const a = this.xy(this.pending[0], this.pending[1]); if (a) {
        c.beginPath(); c.arc(a[0], a[1], 4, 0, Math.PI * 2); c.fillStyle = '#FFFFFF'; c.fill(); c.stroke(); } }
    });
  }
}

const bbBand = new Band('rgba(33,150,243,0.06)'); bbU.attachPrimitive(bbBand);
const draw = new Drawings(); candle.attachPrimitive(draw);

let bars = [], sym = '', style = 'candles', tool = 'cross', magnet = true, hlines = [], hPrices = [];
let ind = { vol: true, bb: true, ma: true, rsi: true };

function step() { const n = bars.length; return n >= 2 ? Math.max(60, bars[n - 1].time - bars[n - 2].time) : 86400; }
/** Bar position of a time, fractional between bars and beyond either end, so drawings survive a change of interval. */
function logicalOf(t) {
  const n = bars.length; if (!n) return null;
  if (t >= bars[n - 1].time) return n - 1 + (t - bars[n - 1].time) / step();
  if (t <= bars[0].time) return (t - bars[0].time) / step();
  let lo = 0, hi = n - 1;
  while (hi - lo > 1) { const m = (lo + hi) >> 1; if (bars[m].time <= t) lo = m; else hi = m; }
  return lo + (t - bars[lo].time) / (bars[hi].time - bars[lo].time);
}
function timeOfLogical(l) {
  const n = bars.length; if (!n || l === undefined || l === null) return null;
  if (l >= n - 1) return bars[n - 1].time + Math.round((l - (n - 1)) * step());
  if (l <= 0) return bars[0].time + Math.round(l * step());
  return bars[Math.round(l)].time;
}

function sma(v, n) { const out = new Array(v.length).fill(null); let s = 0;
  for (let i = 0; i < v.length; i++) { s += v[i]; if (i >= n) s -= v[i - n]; if (i >= n - 1) out[i] = s / n; } return out; }
function stdev(v, n, mean) { return v.map((_, i) => { if (mean[i] === null) return null; let q = 0;
  for (let j = i - n + 1; j <= i; j++) q += (v[j] - mean[i]) ** 2; return Math.sqrt(q / n); }); }
/** Wilder's RSI. */
function rsiOf(v, n) { const out = new Array(v.length).fill(null); if (v.length <= n) return out; let g = 0, l = 0;
  for (let i = 1; i <= n; i++) { const d = v[i] - v[i - 1]; if (d > 0) g += d; else l -= d; }
  g /= n; l /= n; out[n] = l === 0 ? 100 : 100 - 100 / (1 + g / l);
  for (let i = n + 1; i < v.length; i++) { const d = v[i] - v[i - 1]; g = (g * (n - 1) + Math.max(d, 0)) / n; l = (l * (n - 1) + Math.max(-d, 0)) / n;
    out[i] = l === 0 ? 100 : 100 - 100 / (1 + g / l); }
  return out; }
const pts = (a) => a.map((value, i) => value === null ? { time: bars[i].time } : { time: bars[i].time, value });

let last = { bb: null, ma: null, rsi: null, vol: null };
function recompute() {
  const c = bars.map(b => b.close);
  const hasVol = bars.some(b => b.volume > 0);
  vol.setData(ind.vol && hasVol ? bars.map(b => ({ time: b.time, value: b.volume, color: b.close >= b.open ? 'rgba(8,153,129,0.5)' : 'rgba(242,54,69,0.5)' })) : []);
  last.vol = ind.vol && hasVol ? bars[bars.length - 1].volume : null;
  vol.applyOptions({ lastValueVisible: last.vol > 0 }); // a bar just started from a live price has no volume yet
  if (ind.bb) {
    const m = sma(c, 20), sd = stdev(c, 20, m), u = m.map((x, i) => x === null ? null : x + 2 * sd[i]), d = m.map((x, i) => x === null ? null : x - 2 * sd[i]);
    bbU.setData(pts(u)); bbM.setData(pts(m)); bbL.setData(pts(d));
    bbBand.set(bars.map((b, i) => ({ time: b.time, hi: u[i], lo: d[i] })).filter(p => p.hi !== null));
    const k = c.length - 1; last.bb = k >= 0 && m[k] !== null ? [u[k], m[k], d[k]] : null;
  } else { [bbU, bbM, bbL].forEach(s => s.setData([])); bbBand.set([]); last.bb = null; }
  if (ind.ma) { const m = sma(c, 9); ma.setData(pts(m)); last.ma = m.length ? m[m.length - 1] : null; } else { ma.setData([]); last.ma = null; }
  if (ind.rsi) {
    if (!rsi) {
      rsi = chart.addSeries(LW.LineSeries, { ...lineOpts('#7E57C2', 1), priceFormat: { type: 'price', precision: 2, minMove: 0.01 },
        autoscaleInfoProvider: f => { const r = f(); const lo = Math.min(30, r ? r.priceRange.minValue : 30), hi = Math.max(70, r ? r.priceRange.maxValue : 70);
          return { priceRange: { minValue: lo, maxValue: hi }, margins: { above: 6, below: 6 } }; } }, 1);
      [70, 50, 30].forEach(p => rsi.createPriceLine({ price: p, color: '#787B86', lineWidth: 1, lineStyle: LW.LineStyle.Dashed, axisLabelVisible: false }));
      rsiBand = new Band('rgba(126,87,194,0.1)'); rsi.attachPrimitive(rsiBand);
      const panes = chart.panes(); if (panes[1]) panes[1].setHeight(72);
    }
    const r = rsiOf(c, 14); rsi.setData(pts(r)); rsiBand.set(bars.map(b => ({ time: b.time, hi: 70, lo: 30 })));
    last.rsi = r.length ? r[r.length - 1] : null;
  } else if (rsi) { chart.removeSeries(rsi); rsi = null; rsiBand = null; last.rsi = null; }
  legend();
}

const fmt = (x) => x === null || x === undefined ? '—' : x.toFixed(2);
const fmtVol = (v) => v >= 1e9 ? (v / 1e9).toFixed(3) + 'B' : v >= 1e6 ? (v / 1e6).toFixed(3) + 'M' : v >= 1e3 ? (v / 1e3).toFixed(3) + 'K' : String(v);
let hover = null, listOpen = false, valsOpen = true;
function legend() {
  const n = bars.length, i = hover !== null ? hover : n - 1;
  const b = bars[i], prev = i > 0 ? bars[i - 1] : null;
  const el = document.getElementById('ohlc');
  if (!b) { el.textContent = ''; } else {
    const ch = prev ? b.close - prev.close : 0, pct = prev && prev.close ? ch / prev.close * 100 : 0;
    el.style.color = ch < 0 ? DOWN : UP;
    el.textContent = `${fmt(b.close)} ${ch > 0 ? '+' : ''}${fmt(ch)} (${pct > 0 ? '+' : ''}${fmt(pct)}%)`;
  }
  const rows = [];
  if (ind.bb && last.bb) rows.push(`BB 20 2 <span style="color:#2196F3">${fmt(last.bb[0])}</span> <span style="color:#FF6D00">${fmt(last.bb[1])}</span> <span style="color:#2196F3">${fmt(last.bb[2])}</span>`);
  if (ind.ma && last.ma !== null) rows.push(`MA 9 <span style="color:#4CAF50">${fmt(last.ma)}</span>`);
  if (ind.rsi && last.rsi !== null) rows.push(`RSI 14 <span style="color:#7E57C2">${fmt(last.rsi)}</span>`);
  if (ind.vol && last.vol !== null) rows.push(`Vol <span style="color:${UP}">${fmtVol(last.vol)}</span>`);
  document.getElementById('indn').textContent = String([ind.bb, ind.ma, ind.rsi].filter(Boolean).length);
  document.getElementById('indlist').innerHTML = rows.map(r => `<div>${r}</div>`).join('');
  document.getElementById('indlist').style.display = listOpen ? 'block' : 'none';
  document.getElementById('vals').style.display = valsOpen ? 'block' : 'none';
}
document.getElementById('ind').addEventListener('click', () => { listOpen = !listOpen; legend(); });
document.getElementById('min').addEventListener('click', () => { valsOpen = !valsOpen; legend(); });
document.getElementById('gear').addEventListener('click', () => app.about());
chart.subscribeCrosshairMove(p => { const l = p.logical; hover = p.point && l !== undefined && l >= 0 && l < bars.length ? Math.round(l) : null; legend(); });

function applyStyle() {
  const on = style === 'candles';
  candle.applyOptions(on ? { upColor: UP, downColor: DOWN, wickUpColor: UP, wickDownColor: DOWN, lastValueVisible: true, priceLineVisible: true }
    : { upColor: 'rgba(0,0,0,0)', downColor: 'rgba(0,0,0,0)', wickUpColor: 'rgba(0,0,0,0)', wickDownColor: 'rgba(0,0,0,0)', lastValueVisible: false, priceLineVisible: false });
  line.applyOptions({ visible: !on });
}

// Drawings are kept per symbol on the phone.
function save() { try { localStorage.setItem('draw:' + sym, JSON.stringify({ h: hPrices, t: draw.trends })); } catch (e) {} }
function addH(p) { hPrices.push(p); hlines.push(candle.createPriceLine({ price: p, color: BLUE, lineWidth: 2, lineStyle: LW.LineStyle.Solid, axisLabelVisible: true })); }
function loadDrawings() {
  hlines.forEach(l => candle.removePriceLine(l)); hlines = []; hPrices = []; draw.trends = []; draw.pending = null;
  let d = null; try { d = JSON.parse(localStorage.getItem('draw:' + sym) || 'null'); } catch (e) {}
  if (d) { (d.h || []).forEach(addH); draw.trends = d.t || []; }
  draw.update();
}
function done() { tool = 'cross'; app.toolDone(); }
chart.subscribeClick(p => {
  if (tool === 'cross' || !p.point || (p.paneIndex !== undefined && p.paneIndex > 0)) return;
  let price = candle.coordinateToPrice(p.point.y); if (price === null) return;
  const t = p.time !== undefined ? p.time : timeOfLogical(p.logical); if (t === null) return;
  if (magnet && p.time !== undefined) { const b = bars[Math.round(p.logical)];
    if (b) price = [b.open, b.high, b.low, b.close].reduce((a, x) => Math.abs(x - price) < Math.abs(a - price) ? x : a); }
  if (tool === 'hline') { addH(price); save(); done(); }
  else if (tool === 'trend') {
    if (!draw.pending) { draw.pending = [t, price]; draw.update(); }
    else { draw.trends.push([draw.pending[0], draw.pending[1], t, price]); draw.pending = null; draw.update(); save(); done(); }
  }
});

// ---- Called by the app ----
/** {sym, name, bars: [[time, o, h, l, c, v]...]}; a new symbol or interval resets the view to the latest bars. */
window.setData = (d) => {
  const fresh = d.sym !== sym || d.reset;
  bars = d.bars.map(([time, open, high, low, close, volume]) => ({ time, open, high, low, close, volume }));
  candle.setData(bars.map(({ time, open, high, low, close }) => ({ time, open, high, low, close })));
  line.setData(bars.map(b => ({ time: b.time, value: b.close })));
  document.getElementById('name').textContent = d.name;
  if (d.sym !== sym) { sym = d.sym; loadDrawings(); }
  recompute();
  if (fresh) { chart.timeScale().applyOptions({ barSpacing: 6, rightOffset: 10 }); chart.timeScale().scrollToRealTime(); }
};
/** The latest bar from a live price: replaces the last bar, or starts a new one. */
window.upd = ([time, open, high, low, close, volume]) => {
  const b = { time, open, high, low, close, volume }, n = bars.length;
  if (n && time < bars[n - 1].time) return;
  if (n && time === bars[n - 1].time) bars[n - 1] = b; else bars.push(b);
  candle.update({ time, open, high, low, close }); line.update({ time, value: close });
  recompute();
};
window.setStyle = (s) => { style = s; applyStyle(); };
window.setInd = (o) => { ind = o; recompute(); };
window.setTool = (t) => { tool = t; draw.pending = null; draw.update(); };
window.setMagnet = (m) => { magnet = m; chart.applyOptions({ crosshair: { mode: m ? LW.CrosshairMode.Magnet : LW.CrosshairMode.Normal } }); };
window.clearDrawings = () => { hlines.forEach(l => candle.removePriceLine(l)); hlines = []; hPrices = []; draw.trends = []; draw.pending = null; draw.update(); save(); };
window.setLog = (on) => chart.priceScale('right').applyOptions({ mode: on ? LW.PriceScaleMode.Logarithmic : LW.PriceScaleMode.Normal });
window.autoScale = () => chart.priceScale('right').applyOptions({ autoScale: true });
window.zoomIn = () => { const ts = chart.timeScale(); ts.applyOptions({ barSpacing: Math.min(50, ts.options().barSpacing * 1.5) }); };
/** Shows the last [days] days; 0 shows everything loaded. */
window.range = (days) => {
  const n = bars.length; if (!n) return;
  if (!days) { chart.timeScale().fitContent(); return; }
  const to = bars[n - 1].time; chart.timeScale().setVisibleRange({ from: Math.max(bars[0].time, to - days * 86400), to });
};
app.ready();
