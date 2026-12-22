package com.example.engine

import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe token bucket bandwidth limiter shared across all parallel HTTP threads.
 * A limit of 0 means unlimited speed.
 */
class SpeedLimiter {
    private val limitBytesPerSec = AtomicLong(0L)
    private val availableBytes = AtomicLong(0L)
    private val lastRefillNanos = AtomicLong(System.nanoTime())
    private val lock = Any()

    fun setLimitKbps(kbps: Int) {
        val bps = if (kbps <= 0) 0L else kbps.toLong() * 1024L
        limitBytesPerSec.set(bps)
        if (bps > 0L) {
            synchronized(lock) {
                availableBytes.set(bps.coerceAtMost(256L * 1024L))
                lastRefillNanos.set(System.nanoTime())
            }
        }
    }

    fun getLimitKbps(): Int = (limitBytesPerSec.get() / 1024L).toInt()

    suspend fun acquire(bytes: Int) {
        val limit = limitBytesPerSec.get()
        if (limit <= 0L || bytes <= 0) return

        while (true) {
            val sleepMs: Long
            synchronized(lock) {
                val now = System.nanoTime()
                val elapsedNanos = (now - lastRefillNanos.get()).coerceAtLeast(0L)
                if (elapsedNanos > 0L) {
                    val refill = (elapsedNanos * limit) / 1_000_000_000L
                    if (refill > 0L) {
                        val maxBurst = (limit / 2L).coerceAtLeast(32L * 1024L)
                        availableBytes.set((availableBytes.get() + refill).coerceAtMost(maxBurst))
                        lastRefillNanos.set(now)
                    }
                }
                val current = availableBytes.get()
                if (current >= bytes) {
                    availableBytes.addAndGet(-bytes.toLong())
                    return
                }
                val needed = bytes - current
                sleepMs = ((needed * 1000L) / limit).coerceIn(5L, 250L)
            }
            delay(sleepMs)
        }
    }
}

class ActiveCounter {
    private val count = AtomicInteger(0)
    fun increment(): Int = count.incrementAndGet()
    fun decrement(): Int = count.decrementAndGet().coerceAtLeast(0)
    fun get(): Int = count.get()
}
