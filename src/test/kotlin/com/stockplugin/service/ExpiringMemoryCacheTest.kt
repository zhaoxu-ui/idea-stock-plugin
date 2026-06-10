package com.stockplugin.service

import java.time.Duration
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExpiringMemoryCacheTest {

    @Test
    fun `returns value before ttl expires`() {
        var now = Instant.parse("2026-06-08T01:00:00Z")
        val cache = ExpiringMemoryCache<String, String>(Duration.ofMinutes(5), now = { now })

        cache.put("k", "v")
        now = now.plusSeconds(120)

        assertEquals("v", cache.get("k"))
    }

    @Test
    fun `evicts value after ttl expires`() {
        var now = Instant.parse("2026-06-08T01:00:00Z")
        val cache = ExpiringMemoryCache<String, String>(Duration.ofMinutes(5), now = { now })

        cache.put("k", "v")
        now = now.plusSeconds(300)

        assertNull(cache.get("k"))
    }

    @Test
    fun `prunes expired entries when adding new values`() {
        var now = Instant.parse("2026-06-08T01:00:00Z")
        val cache = ExpiringMemoryCache<String, String>(Duration.ofMinutes(5), now = { now })

        cache.put("old", "v")
        now = now.plusSeconds(301)
        cache.put("new", "v")

        assertNull(cache.get("old"))
        assertEquals("v", cache.get("new"))
    }

    @Test
    fun `evicts oldest values when maximum size is exceeded`() {
        var now = Instant.parse("2026-06-08T01:00:00Z")
        val cache = ExpiringMemoryCache<String, String>(
            ttl = Duration.ofMinutes(5),
            maxEntries = 2,
            now = { now }
        )

        cache.put("first", "1")
        now = now.plusSeconds(1)
        cache.put("second", "2")
        now = now.plusSeconds(1)
        cache.put("third", "3")

        assertNull(cache.get("first"))
        assertEquals("2", cache.get("second"))
        assertEquals("3", cache.get("third"))
    }

    @Test
    fun `handles concurrent access without throwing or corrupting the latest value`() {
        var now = Instant.parse("2026-06-08T01:00:00Z")
        val cache = ExpiringMemoryCache<String, String>(Duration.ofMinutes(5), now = { now })
        val executor = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val done = CountDownLatch(64)

        val futures = List(64) { worker ->
            executor.submit {
                try {
                    start.await()
                    repeat(500) { step ->
                        cache.put("k", "$worker-$step")
                        cache.get("k")
                        if (step % 17 == 0) {
                            cache.clear()
                        }
                    }
                } finally {
                    done.countDown()
                }
            }
        }

        try {
            start.countDown()
            assertTrue(done.await(5, TimeUnit.SECONDS), "cache workers did not finish")
            futures.forEach { it.get(0, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
        }

        cache.put("k", "final")
        assertEquals("final", cache.get("k"))
    }
}
