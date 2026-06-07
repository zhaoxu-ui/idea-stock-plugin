package com.stockplugin.service

import java.time.Duration
import java.time.Instant

internal class ExpiringMemoryCache<K, V>(
    private val ttl: Duration,
    private val now: () -> Instant = { Instant.now() }
) {
    private data class Entry<V>(val value: V, val savedAt: Instant)

    private val values = mutableMapOf<K, Entry<V>>()

    fun get(key: K): V? {
        val entry = values[key] ?: return null
        if (Duration.between(entry.savedAt, now()) >= ttl) {
            values.remove(key)
            return null
        }
        return entry.value
    }

    fun put(key: K, value: V) {
        values[key] = Entry(value, now())
    }

    fun clear() {
        values.clear()
    }
}
