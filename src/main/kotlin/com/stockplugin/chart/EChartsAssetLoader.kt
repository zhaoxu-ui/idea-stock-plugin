package com.stockplugin.chart

import java.util.Base64

object EChartsAssetLoader {
    private const val RESOURCE_PATH = "/charts/echarts.min.js"

    val scriptUrl: String by lazy {
        val bytes = EChartsAssetLoader::class.java.getResourceAsStream(RESOURCE_PATH)
            ?.use { it.readBytes() }
            ?: error("ECharts resource not found: $RESOURCE_PATH")
        "data:text/javascript;base64,${Base64.getEncoder().encodeToString(bytes)}"
    }
}
