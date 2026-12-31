package com.kvt.jarvis.ai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger

/**
 * Strict sequential concurrency controller for AI inference.
 *
 * Ensures heavy prompts (and model loads) never execute simultaneously on-device,
 * preventing CPU throttling, memory spikes, and thermal latency degradation.
 * Bounds pending queue length so rapid taps/voice triggers never pile up endlessly.
 */
class InferenceQueue(private val maxPending: Int = 3) {

    private val mutex = Mutex()
    private val pendingCounter = AtomicInteger(0)
    private val _queuedCount = MutableStateFlow(0)
    val queuedCount: StateFlow<Int> = _queuedCount.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    fun currentPendingCount(): Int = pendingCounter.get()

    suspend fun <T> enqueue(block: suspend () -> T): Result<T> {
        val currentWaiting = pendingCounter.get()
        if (currentWaiting >= maxPending) {
            return Result.failure(
                IllegalStateException("Inference queue is busy ($maxPending pending). Please wait or tap Stop.")
            )
        }
        val queued = pendingCounter.incrementAndGet()
        _queuedCount.value = queued
        return try {
            mutex.withLock {
                // Decrement once this task acquires the sequential execution slot
                _queuedCount.value = (pendingCounter.decrementAndGet()).coerceAtLeast(0)
                _isRunning.value = true
                try {
                    Result.success(block())
                } catch (e: Throwable) {
                    Result.failure(e)
                } finally {
                    _isRunning.value = false
                }
            }
        } catch (e: Throwable) {
            // Cancelled while still waiting for the mutex lock
            _queuedCount.value = (pendingCounter.decrementAndGet()).coerceAtLeast(0)
            Result.failure(e)
        }
    }
}
