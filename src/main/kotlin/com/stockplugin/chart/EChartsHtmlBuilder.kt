package com.stockplugin.chart

import com.stockplugin.data.*

object EChartsHtmlBuilder {

    private fun formatJsArray(items: List<String>): String = "[" + items.joinToString(",") + "]"

    fun buildChartHtml(
        symbol: String,
        name: String,
        intraday: List<IntradayPoint>,
        klineDay: List<KLinePoint>,
        klineWeek: List<KLinePoint>,
        klineMonth: List<KLinePoint>,
        redUpGreenDown: Boolean
    ): String {
        val upColor = if (redUpGreenDown) "#ef5350" else "#26a69a"
        val downColor = if (redUpGreenDown) "#26a69a" else "#ef5350"

        return """
<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8"/>
<style>
  html, body { margin: 0; padding: 0; height: 100%; background: #2b2b2b; color: #bbb; font-family: -apple-system, sans-serif; }
  .tab-bar { display: flex; background: #3c3f41; border-bottom: 1px solid #555; }
  .tab { padding: 6px 16px; cursor: pointer; font-size: 13px; color: #aaa; border-bottom: 2px solid transparent; }
  .tab.active { color: #fff; border-bottom-color: #4a9eff; }
  .chart-container { width: 100%; height: calc(100% - 36px); }
  #chart { width: 100%; height: 100%; }
  #error { display: none; position: absolute; top: 50%; left: 50%; transform: translate(-50%, -50%); color: #ef5350; font-size: 14px; }
</style>
<script src="https://cdn.jsdelivr.net/npm/echarts@5.5.0/dist/echarts.min.js" onerror="document.getElementById('error').style.display='block'; document.getElementById('chart').style.display='none';"></script>
</head>
<body>
<div class="tab-bar">
  <div class="tab active" onclick="switchTab(this, 'intraday')">分时</div>
  <div class="tab" onclick="switchTab(this, 'day')">日K</div>
  <div class="tab" onclick="switchTab(this, 'week')">周K</div>
  <div class="tab" onclick="switchTab(this, 'month')">月K</div>
</div>
<div class="chart-container"><div id="chart"></div><div id="error">图表库加载失败，请检查网络连接</div></div>
<script>
  if (typeof echarts === 'undefined') { document.getElementById('error').style.display = 'block'; document.getElementById('chart').style.display = 'none'; }
  var chart = echarts ? echarts.init(document.getElementById('chart'), 'dark') : null;
  var upColor = '$upColor';
  var downColor = '$downColor';

  var intradayData = ${formatJsArray(intraday.map { """{"time":"${it.time}","price":${it.price},"volume":${it.volume}}""" })};
  var klineDay = ${formatJsArray(klineDay.map { """{"time":"${it.time}","open":${it.open},"close":${it.close},"low":${it.low},"high":${it.high},"volume":${it.volume}}""" })};
  var klineWeek = ${formatJsArray(klineWeek.map { """{"time":"${it.time}","open":${it.open},"close":${it.close},"low":${it.low},"high":${it.high},"volume":${it.volume}}""" })};
  var klineMonth = ${formatJsArray(klineMonth.map { """{"time":"${it.time}","open":${it.open},"close":${it.close},"low":${it.low},"high":${it.high},"volume":${it.volume}}""" })};

  function switchTab(el, type) {
    document.querySelectorAll('.tab').forEach(function(t) { t.classList.remove('active'); });
    el.classList.add('active');
    if (!chart) return;
    if (type === 'intraday') renderIntraday();
    else if (type === 'day') renderKLine(klineDay);
    else if (type === 'week') renderKLine(klineWeek);
    else if (type === 'month') renderKLine(klineMonth);
  }

  function renderIntraday() {
    var times = intradayData.map(function(d) { return d.time; });
    var prices = intradayData.map(function(d) { return d.price; });
    var volumes = intradayData.map(function(d) { return d.volume; });
    chart.setOption({
      tooltip: { trigger: 'axis' },
      grid: [{ left: 60, right: 20, top: 30, height: '55%' }, { left: 60, right: 20, top: '72%', height: '18%' }],
      xAxis: [{ type: 'category', data: times, gridIndex: 0, axisLabel: { fontSize: 10 } },
              { type: 'category', data: times, gridIndex: 1, axisLabel: { show: false } }],
      yAxis: [{ scale: true, gridIndex: 0, splitLine: { lineStyle: { color: '#444' } } },
              { scale: true, gridIndex: 1, splitNumber: 2 }],
      series: [
        { name: '价格', type: 'line', data: prices, smooth: true, lineStyle: { width: 1.5, color: '#4a9eff' },
          itemStyle: { color: '#4a9eff' }, areaStyle: { color: { type: 'linear', x: 0, y: 0, x2: 0, y2: 1,
            colorStops: [{ offset: 0, color: 'rgba(74,158,255,0.3)' }, { offset: 1, color: 'rgba(74,158,255,0.02)' }] } } },
        { name: '成交量', type: 'bar', data: volumes, xAxisIndex: 1, yAxisIndex: 1, itemStyle: { color: '#555' } }
      ]
    }, true);
  }

  function renderKLine(data) {
    var times = data.map(function(d) { return d.time; });
    var ohlc = data.map(function(d) { return [d.open, d.close, d.low, d.high]; });
    var volumes = data.map(function(d, i) {
      return { value: d.volume, itemStyle: { color: d.close >= d.open ? upColor : downColor } };
    });
    chart.setOption({
      tooltip: { trigger: 'axis', axisPointer: { type: 'cross' } },
      legend: { data: ['K线', '成交量'], top: 0 },
      grid: [{ left: 60, right: 20, top: 30, height: '55%' }, { left: 60, right: 20, top: '72%', height: '18%' }],
      xAxis: [{ type: 'category', data: times, gridIndex: 0, axisLabel: { fontSize: 10 } },
              { type: 'category', data: times, gridIndex: 1, axisLabel: { show: false } }],
      yAxis: [{ scale: true, gridIndex: 0, splitLine: { lineStyle: { color: '#444' } } },
              { scale: true, gridIndex: 1, splitNumber: 2 }],
      dataZoom: [{ type: 'inside', xAxisIndex: [0, 1], start: 60, end: 100 }],
      series: [
        { name: 'K线', type: 'candlestick', data: ohlc, xAxisIndex: 0, yAxisIndex: 0,
          itemStyle: { color: upColor, color0: downColor, borderColor: upColor, borderColor0: downColor } },
        { name: '成交量', type: 'bar', data: volumes, xAxisIndex: 1, yAxisIndex: 1 }
      ]
    }, true);
  }

  if (chart) renderIntraday();
  window.addEventListener('resize', function() { if (chart) chart.resize(); });
</script>
</body>
</html>"""
    }
}
