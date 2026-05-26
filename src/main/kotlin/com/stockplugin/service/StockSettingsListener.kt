package com.stockplugin.service

import com.intellij.util.messages.Topic

interface StockSettingsListener {
    fun settingsChanged()

    companion object {
        val TOPIC: Topic<StockSettingsListener> = Topic.create(
            "Stock settings changes",
            StockSettingsListener::class.java
        )
    }
}
