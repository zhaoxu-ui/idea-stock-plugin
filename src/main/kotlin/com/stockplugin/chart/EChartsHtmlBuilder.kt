package com.stockplugin.chart

import com.stockplugin.data.*

object EChartsHtmlBuilder {

    private fun formatJsArray(items: List<String>): String = "[" + items.joinToString(",") + "]"
    private fun jsString(value: String): String {
        return buildString {
            append('"')
            value.forEach { ch ->
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\'' -> append("\\u0027")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    '<' -> append("\\u003C")
                    '>' -> append("\\u003E")
                    '&' -> append("\\u0026")
                    '\u2028' -> append("\\u2028")
                    '\u2029' -> append("\\u2029")
                    else -> {
                        if (ch.code < 0x20) {
                            append("\\u")
                            append(ch.code.toString(16).padStart(4, '0'))
                        } else {
                            append(ch)
                        }
                    }
                }
            }
            append('"')
        }
    }

    private fun jsAttr(value: String): String {
        return value
            .replace("&", "&amp;")
            .replace("\"", "&quot;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
    }

    private fun continuousIntradayOrOriginal(intraday: List<IntradayPoint>): List<IntradayPoint> {
        val continuous = intraday.filter { EastMoneyParsers.isContinuousIntradayTime(it.time) }
        return continuous.ifEmpty { intraday }
    }

    private fun formatNullableJsArray(items: List<Double?>): String {
        return formatJsArray(items.map { it?.toString() ?: "null" })
    }

    private fun movingAverage(kline: List<KLinePoint>, window: Int): List<Double?> {
        if (window <= 0) return List(kline.size) { null }
        var sum = 0.0
        return kline.mapIndexed { index, point ->
            sum += point.close
            if (index >= window) {
                sum -= kline[index - window].close
            }
            if (index >= window - 1) {
                kotlin.math.round(sum / window * 1000.0) / 1000.0
            } else {
                null
            }
        }
    }

    fun buildRealtimeUpdateScript(
        intraday: List<IntradayPoint>,
        tradeDetails: List<TradeDetail>,
        previousClose: Double = 0.0
    ): String {
        return "window.updateRealtimeData && window.updateRealtimeData(${buildRealtimePayload(intraday, tradeDetails, previousClose)});"
    }

    private fun buildRealtimePayload(
        intraday: List<IntradayPoint>,
        tradeDetails: List<TradeDetail>,
        previousClose: Double
    ): String {
        val displayIntraday = continuousIntradayOrOriginal(intraday)
        val intradayMacd = MacdCalculator.calculateIntraday(displayIntraday)
        val intradaySignalReport = IntradaySignalAnalyzer.analyze(displayIntraday, tradeDetails)
        return """
{
  "previousClose": $previousClose,
  "intradayData": ${formatJsArray(displayIntraday.map { """{"time":${jsString(it.time)},"price":${it.price},"volume":${it.volume}}""" })},
  "intradayMacd": ${formatJsArray(intradayMacd.map { """{"time":${jsString(it.time)},"dif":${it.dif},"dea":${it.dea},"macd":${it.macd}}""" })},
  "tradeDetails": ${formatJsArray(tradeDetails.map { """{"time":${jsString(it.time)},"price":${it.price},"volume":${it.volume},"amount":${it.amount},"side":${jsString(it.side)}}""" })},
  "intradaySignalReport": {"label":${jsString(intradaySignalReport.label)},"confidence":${jsString(intradaySignalReport.confidence)},"reasons":${formatJsArray(intradaySignalReport.reasons.map { jsString(it) })},"markers":${formatJsArray(intradaySignalReport.markers.map { """{"time":${jsString(it.time)},"price":${it.price},"label":${jsString(it.label)},"type":${jsString(it.type)}}""" })}}
}
""".trimIndent()
    }

    fun buildChartHtml(
        symbol: String,
        name: String,
        intraday: List<IntradayPoint>,
        klineDay: List<KLinePoint>,
        klineWeek: List<KLinePoint>,
        klineMonth: List<KLinePoint>,
        auctionDetails: List<TradeDetail>,
        tradeDetails: List<TradeDetail>,
        previousClose: Double = 0.0,
        redUpGreenDown: Boolean,
        echartsScriptUrl: String = EChartsAssetLoader.scriptUrl,
        warnings: List<String> = emptyList()
    ): String {
        val upColor = if (redUpGreenDown) "#ef5350" else "#26a69a"
        val downColor = if (redUpGreenDown) "#26a69a" else "#ef5350"
        val macdDay = MacdCalculator.calculate(klineDay)
        val macdWeek = MacdCalculator.calculate(klineWeek)
        val macdMonth = MacdCalculator.calculate(klineMonth)
        val maDay5 = movingAverage(klineDay, 5)
        val maDay10 = movingAverage(klineDay, 10)
        val maDay20 = movingAverage(klineDay, 20)
        val maWeek5 = movingAverage(klineWeek, 5)
        val maWeek10 = movingAverage(klineWeek, 10)
        val maWeek20 = movingAverage(klineWeek, 20)
        val maMonth5 = movingAverage(klineMonth, 5)
        val maMonth10 = movingAverage(klineMonth, 10)
        val maMonth20 = movingAverage(klineMonth, 20)
        val displayIntraday = continuousIntradayOrOriginal(intraday)
        val intradayMacd = MacdCalculator.calculateIntraday(displayIntraday)
        val signalReport = TechnicalSignalAnalyzer.analyze(klineDay)
        val intradaySignalReport = IntradaySignalAnalyzer.analyze(displayIntraday, tradeDetails)

        return """
<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8"/>
<style>
  html, body { margin: 0; padding: 0; height: 100%; background: #2b2b2b; color: #bbb; font-family: -apple-system, sans-serif; }
  body { display: flex; flex-direction: column; min-height: 0; }
  .tab-bar { display: flex; flex: 0 0 auto; background: #3c3f41; border-bottom: 1px solid #555; }
  .tab { padding: 6px 16px; cursor: pointer; font-size: 13px; color: #aaa; border-bottom: 2px solid transparent; }
  .tab.active { color: #fff; border-bottom-color: #4a9eff; }
  .chart-container { width: 100%; flex: 1 1 auto; min-height: 0; position: relative; }
  #chart { width: 100%; height: 100%; }
  #tablePanel { display: none; height: 100%; overflow: auto; padding: 8px; box-sizing: border-box; }
  table { width: 100%; border-collapse: collapse; font-size: 12px; }
  th, td { padding: 6px 8px; border-bottom: 1px solid #444; text-align: right; }
  th:first-child, td:first-child, th:last-child, td:last-child { text-align: left; }
  th { color: #ddd; background: #343638; position: sticky; top: 0; }
  .buy { color: $upColor; }
  .sell { color: $downColor; }
  .neutral { color: #aaa; }
  .empty { height: 100%; display: flex; align-items: center; justify-content: center; color: #888; }
  .signal-panel { padding: 14px; }
  .signal-head { display: flex; align-items: baseline; gap: 12px; margin-bottom: 12px; }
  .signal-label { font-size: 24px; font-weight: 700; }
  .signal-score { color: #aaa; font-size: 13px; }
  .signal-note { color: #888; font-size: 12px; margin-bottom: 12px; }
  .signal-section { margin-bottom: 18px; }
  .signal-section-title { color: #ddd; font-size: 14px; margin-bottom: 8px; }
  .signal-reason { padding: 8px 10px; margin-bottom: 7px; background: #333638; border-left: 3px solid #4a9eff; }
  .warning-bar { display: none; padding: 6px 10px; background: #4a3f24; color: #f5d27a; font-size: 12px; border-bottom: 1px solid #66552b; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .warning-bar.visible { display: block; }
  #error { display: none; position: absolute; top: 50%; left: 50%; transform: translate(-50%, -50%); color: #ef5350; font-size: 14px; }
</style>
<script src="${jsAttr(echartsScriptUrl)}" onerror="document.getElementById('error').style.display='block'; document.getElementById('chart').style.display='none';"></script>
</head>
<body>
<div id="warningBar" class="warning-bar"></div>
<div class="tab-bar">
  <div class="tab active" onclick="switchTab(this, 'intraday')">分时</div>
  <div class="tab" onclick="switchTab(this, 'day')">日K</div>
  <div class="tab" onclick="switchTab(this, 'week')">周K</div>
  <div class="tab" onclick="switchTab(this, 'month')">月K</div>
  <div class="tab" onclick="switchTab(this, 'signals')">技术信号</div>
  <div class="tab" onclick="switchTab(this, 'auction')">集合竞价</div>
  <div class="tab" onclick="switchTab(this, 'trades')">成交明细</div>
</div>
<div class="chart-container"><div id="chart"></div><div id="tablePanel"></div><div id="error">图表库加载失败，请检查网络连接</div></div>
<script>
  if (typeof echarts === 'undefined') { document.getElementById('error').style.display = 'block'; document.getElementById('chart').style.display = 'none'; }
  var chart = echarts ? echarts.init(document.getElementById('chart'), 'dark') : null;
  var upColor = '$upColor';
  var downColor = '$downColor';

  var currentTab = 'intraday';
  var previousClose = $previousClose;
  var intradayData = ${formatJsArray(displayIntraday.map { """{"time":${jsString(it.time)},"price":${it.price},"volume":${it.volume}}""" })};
  var klineDay = ${formatJsArray(klineDay.map { """{"time":${jsString(it.time)},"open":${it.open},"close":${it.close},"low":${it.low},"high":${it.high},"volume":${it.volume}}""" })};
  var klineWeek = ${formatJsArray(klineWeek.map { """{"time":${jsString(it.time)},"open":${it.open},"close":${it.close},"low":${it.low},"high":${it.high},"volume":${it.volume}}""" })};
  var klineMonth = ${formatJsArray(klineMonth.map { """{"time":${jsString(it.time)},"open":${it.open},"close":${it.close},"low":${it.low},"high":${it.high},"volume":${it.volume}}""" })};
  var intradayMacd = ${formatJsArray(intradayMacd.map { """{"time":${jsString(it.time)},"dif":${it.dif},"dea":${it.dea},"macd":${it.macd}}""" })};
  var macdDay = ${formatJsArray(macdDay.map { """{"time":${jsString(it.time)},"dif":${it.dif},"dea":${it.dea},"macd":${it.macd}}""" })};
  var macdWeek = ${formatJsArray(macdWeek.map { """{"time":${jsString(it.time)},"dif":${it.dif},"dea":${it.dea},"macd":${it.macd}}""" })};
  var macdMonth = ${formatJsArray(macdMonth.map { """{"time":${jsString(it.time)},"dif":${it.dif},"dea":${it.dea},"macd":${it.macd}}""" })};
  var maDay5 = ${formatNullableJsArray(maDay5)};
  var maDay10 = ${formatNullableJsArray(maDay10)};
  var maDay20 = ${formatNullableJsArray(maDay20)};
  var maWeek5 = ${formatNullableJsArray(maWeek5)};
  var maWeek10 = ${formatNullableJsArray(maWeek10)};
  var maWeek20 = ${formatNullableJsArray(maWeek20)};
  var maMonth5 = ${formatNullableJsArray(maMonth5)};
  var maMonth10 = ${formatNullableJsArray(maMonth10)};
  var maMonth20 = ${formatNullableJsArray(maMonth20)};
  var auctionDetails = ${formatJsArray(auctionDetails.map { """{"time":${jsString(it.time)},"price":${it.price},"volume":${it.volume},"amount":${it.amount},"side":${jsString(it.side)}}""" })};
  var tradeDetails = ${formatJsArray(tradeDetails.map { """{"time":${jsString(it.time)},"price":${it.price},"volume":${it.volume},"amount":${it.amount},"side":${jsString(it.side)}}""" })};
  var chartWarnings = ${formatJsArray(warnings.map { jsString(it) })};
  var signalReport = {"label":${jsString(signalReport.label)},"score":${signalReport.score},"maxScore":${signalReport.maxScore},"reasons":${formatJsArray(signalReport.reasons.map { jsString(it) })}};
  var intradaySignalReport = {"label":${jsString(intradaySignalReport.label)},"confidence":${jsString(intradaySignalReport.confidence)},"reasons":${formatJsArray(intradaySignalReport.reasons.map { jsString(it) })},"markers":${formatJsArray(intradaySignalReport.markers.map { """{"time":${jsString(it.time)},"price":${it.price},"label":${jsString(it.label)},"type":${jsString(it.type)}}""" })}};

  function switchTab(el, type) {
    currentTab = type;
    document.querySelectorAll('.tab').forEach(function(t) { t.classList.remove('active'); });
    el.classList.add('active');
    if (type === 'signals') { renderSignals(); return; }
    if (type === 'auction') { renderDetailsTable(auctionDetails, '集合竞价'); return; }
    if (type === 'trades') { renderDetailsTable(tradeDetails, '成交明细'); return; }
    showChart();
    if (!chart) return;
    if (type === 'intraday') renderIntraday();
    else if (type === 'day') renderKLine(klineDay, macdDay, maDay5, maDay10, maDay20);
    else if (type === 'week') renderKLine(klineWeek, macdWeek, maWeek5, maWeek10, maWeek20);
    else if (type === 'month') renderKLine(klineMonth, macdMonth, maMonth5, maMonth10, maMonth20);
  }

  function renderWarnings() {
    var bar = document.getElementById('warningBar');
    if (!bar) return;
    if (!chartWarnings || chartWarnings.length === 0) {
      bar.classList.remove('visible');
      bar.textContent = '';
      return;
    }
    bar.textContent = chartWarnings.join('；');
    bar.classList.add('visible');
  }

  function showChart() {
    document.getElementById('tablePanel').style.display = 'none';
    document.getElementById('chart').style.display = 'block';
    if (chart) chart.resize();
  }

  function renderIntraday() {
    showChart();
    var displayIntradayData = intradayData.filter(function(d) { return isContinuousIntradayTime(d.time); });
    if (displayIntradayData.length === 0) displayIntradayData = intradayData;
    var displayIntradayMacd = intradayMacd.filter(function(d) { return isContinuousIntradayTime(d.time); });
    if (displayIntradayMacd.length !== displayIntradayData.length) displayIntradayMacd = intradayMacd.slice(-displayIntradayData.length);
    var times = displayIntradayData.map(function(d) { return d.time; });
    var prices = displayIntradayData.map(function(d) { return d.price; });
    var volumes = displayIntradayData.map(function(d) { return d.volume; });
    var priceMin = prices.length ? Math.min.apply(null, prices) : previousClose;
    var priceMax = prices.length ? Math.max.apply(null, prices) : previousClose;
    var priceRange = previousClose > 0 ? Math.max(Math.abs(priceMax - previousClose), Math.abs(priceMin - previousClose), previousClose * 0.002) : Math.max(priceMax - priceMin, 0.01);
    var axisMin = previousClose > 0 ? previousClose - priceRange : priceMin - priceRange * 0.1;
    var axisMax = previousClose > 0 ? previousClose + priceRange : priceMax + priceRange * 0.1;
    var macdBars = displayIntradayMacd.map(function(d) {
      return { value: d.macd, itemStyle: { color: d.macd >= 0 ? upColor : downColor } };
    });
    var signalMarkers = intradaySignalReport.markers.map(function(m) {
      var color = m.type === 'low' ? upColor : (m.type === 'high' ? downColor : '#ffca28');
      return {
        name: m.label,
        coord: [m.time, m.price],
        value: m.label,
        itemStyle: { color: color },
        label: { color: '#fff', formatter: m.label }
      };
    });
    chart.setOption({
      animation: false,
      tooltip: { trigger: 'axis', formatter: formatIntradayTooltip },
      legend: { data: ['价格', '成交量', 'DIF', 'DEA', 'MACD'], top: 0 },
      grid: [
        { left: 60, right: 62, top: 32, height: '43%' },
        { left: 60, right: 20, top: '60%', height: '13%' },
        { left: 60, right: 20, top: '80%', height: '15%' }
      ],
      xAxis: [{ type: 'category', data: times, gridIndex: 0, axisLabel: { fontSize: 10 } },
              { type: 'category', data: times, gridIndex: 1, axisLabel: { show: false } },
              { type: 'category', data: times, gridIndex: 2, axisLabel: { show: false } }],
      yAxis: [{ scale: true, min: axisMin, max: axisMax, gridIndex: 0, splitLine: { lineStyle: { color: '#444' } } },
              { scale: true, min: axisMin, max: axisMax, gridIndex: 0, position: 'right', axisLabel: { formatter: formatPercentByPrice }, splitLine: { show: false } },
              { scale: true, gridIndex: 1, splitNumber: 2 },
              { scale: true, gridIndex: 2, splitNumber: 2 }],
      dataZoom: [{ type: 'inside', xAxisIndex: [0, 1, 2], start: 0, end: 100 }],
      series: [
        { name: '价格', type: 'line', data: prices, smooth: true, lineStyle: { width: 1.5, color: '#4a9eff' },
          itemStyle: { color: '#4a9eff' }, areaStyle: { color: { type: 'linear', x: 0, y: 0, x2: 0, y2: 1,
            colorStops: [{ offset: 0, color: 'rgba(74,158,255,0.3)' }, { offset: 1, color: 'rgba(74,158,255,0.02)' }] } },
          markLine: previousClose > 0 ? { animation: false, symbol: 'none', silent: true, label: { formatter: '昨收', position: 'end' }, lineStyle: { color: '#777', type: 'dashed', width: 1 }, data: [{ yAxis: previousClose }] } : undefined,
          markPoint: { symbolSize: 46, data: signalMarkers } },
        { name: '成交量', type: 'bar', data: volumes, xAxisIndex: 1, yAxisIndex: 2, itemStyle: { color: '#555' } },
        { name: 'MACD', type: 'bar', data: macdBars, xAxisIndex: 2, yAxisIndex: 3 },
        { name: 'DIF', type: 'line', data: displayIntradayMacd.map(function(d) { return d.dif; }), xAxisIndex: 2, yAxisIndex: 3, symbol: 'none', lineStyle: { width: 1, color: '#ffca28' } },
        { name: 'DEA', type: 'line', data: displayIntradayMacd.map(function(d) { return d.dea; }), xAxisIndex: 2, yAxisIndex: 3, symbol: 'none', lineStyle: { width: 1, color: '#42a5f5' } }
      ]
    }, true);
  }

  function isContinuousIntradayTime(time) {
    return time >= '09:30' && time <= '15:00';
  }

  function formatPercentByPrice(value) {
    if (!previousClose || previousClose <= 0) return '--';
    var pct = (value - previousClose) / previousClose * 100;
    return (pct > 0 ? '+' : '') + pct.toFixed(2) + '%';
  }

  function formatIntradayTooltip(params) {
    var index = params && params.length ? params[0].dataIndex : -1;
    var displayIntradayData = intradayData.filter(function(d) { return isContinuousIntradayTime(d.time); });
    if (displayIntradayData.length === 0) displayIntradayData = intradayData;
    var point = index >= 0 ? displayIntradayData[index] : null;
    if (!point) return '';
    var colorClass = point.price >= previousClose ? 'buy' : 'sell';
    var html = '<div>' + escapeHtml(point.time) + '</div>';
    html += '<div>价格：<span class="' + colorClass + '">' + point.price.toFixed(2) + '</span></div>';
    html += '<div>涨跌幅：<span class="' + colorClass + '">' + formatPercentByPrice(point.price) + '</span></div>';
    html += '<div>成交量：' + point.volume + '</div>';
    return html;
  }

  function renderKLine(data, macdData, ma5Data, ma10Data, ma20Data) {
    showChart();
    var times = data.map(function(d) { return d.time; });
    var ohlc = data.map(function(d) { return [d.open, d.close, d.low, d.high]; });
    var volumes = data.map(function(d, i) {
      return { value: d.volume, itemStyle: { color: d.close >= d.open ? upColor : downColor } };
    });
    var macdBars = macdData.map(function(d) {
      return { value: d.macd, itemStyle: { color: d.macd >= 0 ? upColor : downColor } };
    });
    chart.setOption({
      tooltip: { trigger: 'axis', axisPointer: { type: 'cross' } },
      legend: { data: ['K线', 'MA5', 'MA10', 'MA20', '成交量', 'DIF', 'DEA', 'MACD'], top: 0 },
      grid: [
        { left: 60, right: 20, top: 32, height: '43%' },
        { left: 60, right: 20, top: '60%', height: '13%' },
        { left: 60, right: 20, top: '79%', height: '16%' }
      ],
      xAxis: [{ type: 'category', data: times, gridIndex: 0, axisLabel: { fontSize: 10 } },
              { type: 'category', data: times, gridIndex: 1, axisLabel: { show: false } },
              { type: 'category', data: times, gridIndex: 2, axisLabel: { show: false } }],
      yAxis: [{ scale: true, gridIndex: 0, splitLine: { lineStyle: { color: '#444' } } },
              { scale: true, gridIndex: 1, splitNumber: 2 },
              { scale: true, gridIndex: 2, splitNumber: 2 }],
      dataZoom: [{ type: 'inside', xAxisIndex: [0, 1, 2], start: 60, end: 100 }],
      series: [
        { name: 'K线', type: 'candlestick', data: ohlc, xAxisIndex: 0, yAxisIndex: 0,
          itemStyle: { color: upColor, color0: downColor, borderColor: upColor, borderColor0: downColor } },
        { name: 'MA5', type: 'line', data: ma5Data, xAxisIndex: 0, yAxisIndex: 0, symbol: 'none', smooth: true,
          lineStyle: { width: 1, color: '#ffca28' } },
        { name: 'MA10', type: 'line', data: ma10Data, xAxisIndex: 0, yAxisIndex: 0, symbol: 'none', smooth: true,
          lineStyle: { width: 1, color: '#42a5f5' } },
        { name: 'MA20', type: 'line', data: ma20Data, xAxisIndex: 0, yAxisIndex: 0, symbol: 'none', smooth: true,
          lineStyle: { width: 1, color: '#ab47bc' } },
        { name: '成交量', type: 'bar', data: volumes, xAxisIndex: 1, yAxisIndex: 1 },
        { name: 'MACD', type: 'bar', data: macdBars, xAxisIndex: 2, yAxisIndex: 2 },
        { name: 'DIF', type: 'line', data: macdData.map(function(d) { return d.dif; }), xAxisIndex: 2, yAxisIndex: 2, symbol: 'none', lineStyle: { width: 1, color: '#ffca28' } },
        { name: 'DEA', type: 'line', data: macdData.map(function(d) { return d.dea; }), xAxisIndex: 2, yAxisIndex: 2, symbol: 'none', lineStyle: { width: 1, color: '#42a5f5' } }
      ]
    }, true);
  }

  function renderSignals() {
    document.getElementById('chart').style.display = 'none';
    var panel = document.getElementById('tablePanel');
    panel.style.display = 'block';
    var labelClass = signalReport.score > 0 ? 'buy' : (signalReport.score < 0 ? 'sell' : 'neutral');
    var intradayClass = intradaySignalReport.label === '关注低吸' ? 'buy' : (intradaySignalReport.label === '观察止盈' || intradaySignalReport.label === '风险升高' ? 'sell' : 'neutral');
    var html = '<div class="signal-panel">';
    html += '<div class="signal-section">';
    html += '<div class="signal-section-title">日K技术信号</div>';
    html += '<div class="signal-head"><span class="signal-label ' + labelClass + '">' + signalReport.label + '</span><span class="signal-score">评分 ' + signalReport.score + ' / ' + signalReport.maxScore + '</span></div>';
    html += '<div class="signal-note">仅基于技术指标的观察信号，不构成投资建议。</div>';
    signalReport.reasons.forEach(function(reason) {
      html += '<div class="signal-reason">' + escapeHtml(reason) + '</div>';
    });
    html += '</div>';
    html += '<div class="signal-section">';
    html += '<div class="signal-section-title">分时综合判断</div>';
    html += '<div class="signal-head"><span class="signal-label ' + intradayClass + '">' + intradaySignalReport.label + '</span><span class="signal-score">置信度 ' + intradaySignalReport.confidence + '</span></div>';
    html += '<div class="signal-note">综合当前成交、内外盘、分时成交量、价格位置与MACD动能。</div>';
    intradaySignalReport.reasons.forEach(function(reason) {
      html += '<div class="signal-reason">' + escapeHtml(reason) + '</div>';
    });
    html += '</div>';
    html += '</div>';
    panel.innerHTML = html;
  }

  function renderDetailsTable(rows, title) {
    document.getElementById('chart').style.display = 'none';
    var panel = document.getElementById('tablePanel');
    panel.style.display = 'block';
    if (!rows || rows.length === 0) {
      panel.innerHTML = '<div class="empty">' + title + '暂无数据</div>';
      return;
    }
    var html = '<table><thead><tr><th>时间</th><th>价格</th><th>手数</th><th>金额</th><th>方向</th></tr></thead><tbody>';
    rows.slice().reverse().forEach(function(row) {
      var cls = row.side === '买盘' ? 'buy' : (row.side === '卖盘' ? 'sell' : 'neutral');
      html += '<tr><td>' + escapeHtml(row.time) + '</td><td>' + row.price.toFixed(2) + '</td><td>' + row.volume + '</td><td>' + formatAmount(row.amount) + '</td><td class="' + cls + '">' + escapeHtml(row.side) + '</td></tr>';
    });
    html += '</tbody></table>';
    panel.innerHTML = html;
  }

  window.updateRealtimeData = function(payload) {
    if (!payload) return;
    previousClose = payload.previousClose || previousClose;
    intradayData = payload.intradayData || intradayData;
    intradayMacd = payload.intradayMacd || intradayMacd;
    tradeDetails = payload.tradeDetails || tradeDetails;
    intradaySignalReport = payload.intradaySignalReport || intradaySignalReport;
    if (currentTab === 'intraday') renderIntraday();
    else if (currentTab === 'trades') renderDetailsTable(tradeDetails, '成交明细');
    else if (currentTab === 'signals') renderSignals();
  };

  function formatAmount(value) {
    if (value >= 100000000) return (value / 100000000).toFixed(2) + '亿';
    if (value >= 10000) return (value / 10000).toFixed(2) + '万';
    return value.toFixed(0);
  }

  function escapeHtml(value) {
    return String(value == null ? '' : value).replace(/[&<>"']/g, function(ch) {
      return ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[ch];
    });
  }

  renderWarnings();
  if (chart) renderIntraday();
  window.addEventListener('resize', function() { if (chart) chart.resize(); });
</script>
</body>
</html>"""
    }
}
