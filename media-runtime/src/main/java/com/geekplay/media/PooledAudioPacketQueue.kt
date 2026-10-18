package com.geekplay.media

import com.geekplay.media.AudioPayload
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Fixed-capacity SPSC handoff for decrypted audio packets.
 *
 * Slots are allocated once. The payload itself remains owned by the caller and is retained only
 * until [release] returns the slot after synchronous packet handling or codec-pump submission.
 */
internal class PooledAudioPacketQueue(capacity: Int) {
    internal class Slot {
        var payload: AudioPayload? = null
            private set
        var sample: Int = 0
            private set

        internal fun fill(payload: AudioPayload, sample: Int) {
            check(this.payload == null)
            this.payload = payload
            this.sample = sample
        }

        internal fun clear() {
            payload = null
            sample = 0
        }
    }

    private val free = ArrayBlockingQueue<Slot>(capacity)
    private val ready = ArrayBlockingQueue<Slot>(capacity)

    init {
        require(capacity > 0)
        repeat(capacity) { free.add(Slot()) }
    }

    fun offer(payload: AudioPayload, sample: Int): Boolean {
        val slot = free.poll() ?: return false
        slot.fill(payload, sample)
        if (ready.offer(slot)) return true
        slot.clear()
        check(free.offer(slot))
        return false
    }

    fun poll(timeoutMillis: Long): Slot? {
        require(timeoutMillis >= 0)
        return if (timeoutMillis == 0L) {
            ready.poll()
        } else {
            ready.poll(timeoutMillis, TimeUnit.MILLISECONDS)
        }
    }

    fun release(slot: Slot) {
        slot.clear()
        check(free.offer(slot)) { "Audio packet slot released twice" }
    }

    fun clear() {
        while (true) {
            val slot = ready.poll() ?: return
            slot.payload?.close()
            release(slot)
        }
    }

    fun isEmpty(): Boolean = ready.isEmpty()
}
