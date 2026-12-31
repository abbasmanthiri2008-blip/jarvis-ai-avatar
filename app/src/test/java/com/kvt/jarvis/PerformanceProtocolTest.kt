package com.kvt.jarvis

import com.kvt.jarvis.ai.InferenceQueue
import com.kvt.jarvis.ai.ModelCatalog
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class PerformanceProtocolTest {

    @Test
    fun `model catalog prioritizes smaller 4-bit quantized models for 8GB and 4GB devices`() {
        val ranked8 = ModelCatalog.prioritizeForDevice(8.0)
        assertTrue(ranked8.first().isCompactFast)
        assertTrue(ranked8.first().quantization.contains("4-bit"))
        assertTrue(ranked8.first().sizeBytes < ranked8.last().sizeBytes)

        val ranked4 = ModelCatalog.prioritizeForDevice(4.0)
        assertTrue(ranked4.first().sizeBytes <= 820_000_000L)
        assertTrue(ranked4.take(4).all { it.isCompactFast })
    }

    @Test
    fun `inference queue executes prompts strictly sequentially in FIFO order`() = runBlocking {
        val queue = InferenceQueue(maxPending = 4)
        val activeNow = AtomicInteger(0)
        val maxConcurrent = AtomicInteger(0)
        val order = mutableListOf<Int>()

        val d1 = async {
            queue.enqueue {
                val c = activeNow.incrementAndGet()
                maxConcurrent.updateAndGet { maxOf(it, c) }
                order.add(1)
                delay(40L)
                activeNow.decrementAndGet()
                "one"
            }
        }
        delay(5L)
        val d2 = async {
            queue.enqueue {
                val c = activeNow.incrementAndGet()
                maxConcurrent.updateAndGet { maxOf(it, c) }
                order.add(2)
                delay(25L)
                activeNow.decrementAndGet()
                "two"
            }
        }
        delay(5L)
        val d3 = async {
            queue.enqueue {
                val c = activeNow.incrementAndGet()
                maxConcurrent.updateAndGet { maxOf(it, c) }
                order.add(3)
                delay(10L)
                activeNow.decrementAndGet()
                "three"
            }
        }

        assertEquals("one", d1.await().getOrThrow())
        assertEquals("two", d2.await().getOrThrow())
        assertEquals("three", d3.await().getOrThrow())
        assertEquals(1, maxConcurrent.get())
        assertEquals(listOf(1, 2, 3), order)
    }

    @Test
    fun `inference queue rejects overflow beyond maxPending`() = runBlocking {
        val queue = InferenceQueue(maxPending = 1)
        val first = async {
            queue.enqueue {
                delay(120L)
                "first"
            }
        }
        delay(15L)
        val second = async {
            queue.enqueue {
                delay(20L)
                "second"
            }
        }
        delay(15L)
        val overflow = queue.enqueue { "should-reject" }
        assertTrue(overflow.isFailure)
        assertEquals("first", first.await().getOrThrow())
        assertEquals("second", second.await().getOrThrow())
    }
}
