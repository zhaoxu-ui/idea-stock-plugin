package com.stockplugin.ui

import java.awt.Color
import java.awt.Container
import javax.swing.JLabel
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals

class StockDetailPanelTest {

    @Test
    fun `clearing quote resets gain loss colors`() = runInEdt {
        val panel = StockDetailPanel()
        val (priceLabel, changeLabel) = panel.findLabels().take(2)
        priceLabel.foreground = Color.RED
        changeLabel.foreground = Color.GREEN

        panel.updateQuote(null)

        assertEquals(Color.GRAY, priceLabel.foreground)
        assertEquals(Color.GRAY, changeLabel.foreground)
    }

    private fun runInEdt(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) {
            block()
        } else {
            SwingUtilities.invokeAndWait(block)
        }
    }

    private fun Container.findLabels(): List<JLabel> {
        return components.flatMap { component ->
            when (component) {
                is JLabel -> listOf(component)
                is Container -> component.findLabels()
                else -> emptyList()
            }
        }
    }
}
