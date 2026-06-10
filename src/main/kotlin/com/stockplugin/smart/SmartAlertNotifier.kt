package com.stockplugin.smart

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import java.time.Duration
import java.time.Instant

fun interface SmartNotificationSink {
    fun notify(event: SmartRadarEvent)
}

class SmartAlertNotifier(
    private val sink: SmartNotificationSink,
    private val now: () -> Instant = { Instant.now() },
    private val dedupeWindow: Duration = Duration.ofMinutes(10)
) {
    private val sentAtByKey = mutableMapOf<NotificationKey, Instant>()

    @Synchronized
    fun notify(events: List<SmartRadarEvent>) {
        val currentTime = now()
        events
            .filter { it.severity == SmartSignalSeverity.HIGH }
            .forEach { event ->
                val key = NotificationKey(event.symbol, event.type)
                val lastSentAt = sentAtByKey[key]
                if (lastSentAt == null || Duration.between(lastSentAt, currentTime) >= dedupeWindow) {
                    sink.notify(event)
                    sentAtByKey[key] = currentTime
                }
            }
    }

    @Synchronized
    fun clear() {
        sentAtByKey.clear()
    }

    private data class NotificationKey(
        val symbol: String,
        val type: SmartRadarEventType
    )
}

class IdeaSmartNotificationSink(
    private val project: Project?
) : SmartNotificationSink {
    private val logger = Logger.getInstance(IdeaSmartNotificationSink::class.java)

    override fun notify(event: SmartRadarEvent) {
        try {
            val content = buildString {
                append(event.description)
                if (event.evidence.isNotEmpty()) {
                    append("<br/>")
                    append(event.evidence.take(3).joinToString("<br/>") { "- ${escapeHtml(it)}" })
                }
            }
            NotificationGroupManager.getInstance()
                .getNotificationGroup(GROUP_ID)
                .createNotification("${event.name} ${event.title}", content, NotificationType.INFORMATION)
                .notify(project)
        } catch (e: Exception) {
            logger.warn("Smart alert notification failed for ${event.symbol}", e)
        }
    }

    private fun escapeHtml(value: String): String {
        return value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }

    companion object {
        const val GROUP_ID = "Stock Quote Alerts"
    }
}
