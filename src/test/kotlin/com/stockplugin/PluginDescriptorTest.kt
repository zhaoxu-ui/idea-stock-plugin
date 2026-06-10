package com.stockplugin

import java.nio.file.Path
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertTrue

class PluginDescriptorTest {

    @Test
    fun `plugin descriptor registers ai service and settings entrypoint`() {
        val document = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(Path.of("src/main/resources/META-INF/plugin.xml").toFile())

        val applicationServices = document.getElementsByTagName("applicationService")
        val serviceImplementations = (0 until applicationServices.length)
            .mapNotNull { index ->
                applicationServices.item(index).attributes?.getNamedItem("serviceImplementation")?.nodeValue
            }
        val configurables = document.getElementsByTagName("applicationConfigurable")
        val configurableInstances = (0 until configurables.length)
            .mapNotNull { index ->
                configurables.item(index).attributes?.getNamedItem("instance")?.nodeValue
            }

        assertTrue(serviceImplementations.contains("com.stockplugin.service.StockAiAnalysisService"))
        assertTrue(configurableInstances.contains("com.stockplugin.ui.StockSettingsConfigurable"))
    }
}
