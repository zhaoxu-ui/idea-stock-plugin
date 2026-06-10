package com.stockplugin.service

import java.time.Duration
import java.time.Instant

internal class ExpiringMemoryCache<K, V>(
    private val ttl: Duration,
    private val maxEntries: Int = 256,
    private val now: () -> Instant = { Instant.now() }
) {
    private data class Entry<V>(val value: V, val savedAt: Instant)

    private val lock = Any()
    private val values = mutableMapOf<K, Entry<V>>()

    fun get(key: K): V? {
        synchronized(lock) {
            val entry = values[key] ?: return null
            if (Duration.between(entry.savedAt, now()) >= ttl) {
                values.remove(key)
                return null
            }
            return entry.value
        }
    }

    fun put(key: K, value: V) {
        synchronized(lock) {
            val savedAt = now()
            pruneExpired(savedAt)
            values[key] = Entry(value, savedAt)
            pruneOldest()
        }
    }

    fun clear() {
        synchronized(lock) {
            values.clear()
        }
    }

    private fun pruneExpired(currentTime: Instant) {
        values.entries.removeIf { (_, entry) -> Duration.between(entry.savedAt, currentTime) >= ttl }
    }

    private fun pruneOldest() {
        if (maxEntries <= 0) {
            values.clear()
            return
        }
        while (values.size > maxEntries) {
            val oldestKey = values.minByOrNull { it.value.savedAt }?.key ?: return
            values.remove(oldestKey)
        }
    }
}
