package com.stockplugin.service

import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExpiringMemoryCacheTest {

    @Test
    fun `returns value before ttl expires`() {
        var now = Instant.parse("2026-06-08T01:00:00Z")
        val cache = ExpiringMemoryCache<String, String>(Duration.ofMinutes(5)) { now }

        cache.put("k", "v")
        now = now.plusSeconds(120)

        assertEquals("v", cache.get("k"))
    }

    @Test
    fun `evicts value after ttl expires`() {
        var now = Instant.parse("2026-06-08T01:00:00Z")
        val cache = ExpiringMemoryCache<String, String>(Duration.ofMinutes(5)) { now }

        cache.put("k", "v")
        now = now.plusSeconds(300)

        assertNull(cache.get("k"))
    }
}
