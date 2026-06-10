package com.stockplugin.ui

import javax.swing.JLabel
import javax.swing.JComponent
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JTextField
import com.intellij.openapi.options.ConfigurationException
import com.stockplugin.service.AiSecretStore
import com.stockplugin.service.StockSettingsService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StockSettingsConfigurableTest {

    @Test
    fun `settings page exposes cloud ai configuration controls`() {
        val component = StockSettingsConfigurable(StockSettingsService()).createComponent()
        val labels = labelsIn(component)

        assertTrue(labels.any { it.contains("AI 解读") })
        assertTrue(labels.any { it.contains("AI 站点") })
        assertTrue(labels.any { it.contains("AI Key") })
        assertTrue(labels.any { it.contains("AI 模型") })
    }

    @Test
    fun `cloud ai model control is an editable chooser`() {
        val configurable = StockSettingsConfigurable(StockSettingsService())
        configurable.createComponent()
        val modelBox = configurable.comboBox("aiModelBox")

        modelBox.editor.item = "gpt-5.4-mini"

        assertTrue(modelBox.isEditable)
        assertTrue(configurable.isModified())
    }

    @Test
    fun `apply stores cloud ai settings and reset reflects saved values`() {
        val settings = StockSettingsService(FakeAiSecretStore())
        val configurable = StockSettingsConfigurable(settings, publishSettingsChanged = {})
        configurable.createComponent()

        configurable.checkBox("aiAnalysisCheck").isSelected = true
        configurable.textField("aiBaseUrlField").text = "  https://api.example.com/v1/  "
        configurable.textField("aiApiKeyField").text = "  sk-test  "
        configurable.comboBox("aiModelBox").editor.item = "  gpt-5.4-mini  "

        assertTrue(configurable.isModified())

        configurable.apply()

        assertTrue(settings.aiAnalysisEnabled)
        assertEquals("https://api.example.com/v1", settings.aiBaseUrl)
        assertEquals("sk-test", settings.aiApiKey)
        assertEquals("gpt-5.4-mini", settings.aiModel)
        assertFalse(configurable.isModified())

        configurable.checkBox("aiAnalysisCheck").isSelected = false
        configurable.textField("aiBaseUrlField").text = ""
        configurable.textField("aiApiKeyField").text = ""
        configurable.comboBox("aiModelBox").editor.item = ""

        configurable.reset()

        assertTrue(configurable.checkBox("aiAnalysisCheck").isSelected)
        assertEquals("https://api.example.com/v1", configurable.textField("aiBaseUrlField").text)
        assertEquals("sk-test", configurable.textField("aiApiKeyField").text)
        assertEquals("gpt-5.4-mini", configurable.comboBox("aiModelBox").editor.item)
    }

    @Test
    fun `invalid numeric settings keep apply enabled and fail validation`() {
        val settings = StockSettingsService().apply {
            refreshIntervalSeconds = StockSettingsService.MIN_REFRESH_INTERVAL_SECONDS
            requestTimeoutSeconds = StockSettingsService.MIN_REQUEST_TIMEOUT_SECONDS
            proxyPort = 0
        }
        val configurable = StockSettingsConfigurable(settings)
        configurable.createComponent()

        configurable.textField("refreshIntervalField").text = "abc"

        assertTrue(configurable.isModified())
        assertFailsWith<ConfigurationException> {
            configurable.apply()
        }
    }

    @Test
    fun `enabled cloud ai rejects remote plaintext endpoint`() {
        val configurable = StockSettingsConfigurable(StockSettingsService())
        configurable.createComponent()

        configurable.checkBox("aiAnalysisCheck").isSelected = true
        configurable.textField("aiBaseUrlField").text = "http://api.example.com/v1"
        configurable.textField("aiApiKeyField").text = "sk-test"
        configurable.comboBox("aiModelBox").editor.item = "deepseek-chat"

        assertTrue(configurable.isModified())
        assertFailsWith<ConfigurationException> {
            configurable.apply()
        }
    }

    private fun labelsIn(component: JComponent): List<String> {
        val labels = mutableListOf<String>()
        fun visit(node: java.awt.Component) {
            if (node is JLabel) labels.add(node.text.orEmpty())
            if (node is java.awt.Container) node.components.forEach(::visit)
        }
        visit(component)
        return labels
    }

    private fun StockSettingsConfigurable.textField(name: String): JTextField {
        val field = StockSettingsConfigurable::class.java.getDeclaredField(name)
        field.isAccessible = true
        return field.get(this) as JTextField
    }

    private fun StockSettingsConfigurable.checkBox(name: String): JCheckBox {
        val field = StockSettingsConfigurable::class.java.getDeclaredField(name)
        field.isAccessible = true
        return field.get(this) as JCheckBox
    }

    private fun StockSettingsConfigurable.comboBox(name: String): JComboBox<*> {
        val field = StockSettingsConfigurable::class.java.getDeclaredField(name)
        field.isAccessible = true
        return field.get(this) as JComboBox<*>
    }

    private class FakeAiSecretStore : AiSecretStore {
        private var password: String = ""

        override fun read(): String {
            return password
        }

        override fun write(value: String): Boolean {
            password = value
            return true
        }
    }
}
