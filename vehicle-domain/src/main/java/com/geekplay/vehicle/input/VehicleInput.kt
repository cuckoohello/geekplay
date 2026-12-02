package com.geekplay.vehicle.input

import java.io.Closeable
import java.util.ArrayDeque
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

enum class VehicleInputCommand {
    MEDIA_PREVIOUS,
    MEDIA_NEXT,
    MEDIA_PLAY_PAUSE,
    VOICE_ASSISTANT,
}

sealed interface VehicleInput {
    data object MediaPrevious : VehicleInput
    data object MediaNext : VehicleInput
    data object MediaPlayPause : VehicleInput
    data object VoiceAssistant : VehicleInput

    data class VoiceButton(
        val phase: VehicleButtonPhase,
    ) : VehicleInput

    data class Rotary(
        val detents: Int,
    ) : VehicleInput {
        init {
            require(detents != 0) { "Rotary input must contain at least one detent" }
        }
    }

    data class NavigationButton(
        val button: VehicleNavigationButton,
        val phase: VehicleButtonPhase,
    ) : VehicleInput
}

fun VehicleInput.isVoiceActivation(): Boolean =
    this == VehicleInput.VoiceAssistant ||
        this is VehicleInput.VoiceButton && phase == VehicleButtonPhase.PRESSED

fun VehicleInputCommand.pressedInput(): VehicleInput =
    when (this) {
        VehicleInputCommand.MEDIA_PREVIOUS -> VehicleInput.MediaPrevious
        VehicleInputCommand.MEDIA_NEXT -> VehicleInput.MediaNext
        VehicleInputCommand.MEDIA_PLAY_PAUSE -> VehicleInput.MediaPlayPause
        VehicleInputCommand.VOICE_ASSISTANT ->
            VehicleInput.VoiceButton(VehicleButtonPhase.PRESSED)
    }

enum class VehicleButtonPhase {
    PRESSED,
    RELEASED,
}

enum class VehicleNavigationButton {
    SELECT,
    BACK,
    HOME,
}

fun interface VehicleInputSink {
    /** Non-blocking ownership check before an asynchronous router consumes the OEM input. */
    fun accepts(input: VehicleInput): Boolean = true

    /**
     * Returns true only when this sink takes ownership of the input.
     */
    fun submit(input: VehicleInput): Boolean
}

interface VehicleInputSource : Closeable {
    /**
     * Starts delivery to [sink]. Implementations must be idempotent.
     *
     * Returns false when the platform source is unavailable.
     */
    fun start(sink: VehicleInputSink): Boolean
}

/**
 * Serializes vehicle input for one active Projection Session.
 *
 * A bound [Session] is a generation lease. Closing it invalidates every queued input from that
 * generation before another Session can bind.
 */
class VehicleInputRouter(
    private val capacity: Int = DEFAULT_CAPACITY,
    private val executor: Executor = newExecutor(),
    private val closeExecutor: () -> Unit = {
        (executor as? ExecutorService)?.shutdownNow()
    },
) : VehicleInputSink, Closeable {
    init {
        require(capacity > 0) { "Vehicle input capacity must be positive" }
    }

    class Session internal constructor(
        private val router: VehicleInputRouter,
        internal val generation: Long,
    ) : Closeable {
        override fun close() {
            router.unbind(generation)
        }
    }

    private data class Binding(
        val generation: Long,
        val sink: VehicleInputSink,
    )

    private data class QueuedInput(
        val generation: Long,
        val input: VehicleInput,
    )

    private val lock = Any()
    private val queue = ArrayDeque<QueuedInput>()
    private var nextGeneration = 0L
    private var binding: Binding? = null
    private var drainScheduled = false
    private var closed = false

    fun bind(sink: VehicleInputSink): Session = synchronized(lock) {
        check(!closed) { "Vehicle input router is closed" }
        check(binding == null) { "A Vehicle Input Session is already bound" }
        val generation = ++nextGeneration
        binding = Binding(generation, sink)
        Session(this, generation)
    }

    override fun submit(input: VehicleInput): Boolean = synchronized(lock) {
        if (closed) return@synchronized false
        val active = binding ?: return@synchronized false
        if (!active.sink.accepts(input)) return@synchronized false
        if (queue.size >= capacity) return@synchronized false

        val queued = QueuedInput(active.generation, input)
        queue.addLast(queued)
        if (!drainScheduled) {
            drainScheduled = true
            try {
                executor.execute(::drain)
            } catch (_: RuntimeException) {
                queue.removeLastOccurrence(queued)
                drainScheduled = false
                return@synchronized false
            }
        }
        true
    }

    override fun close() {
        val shouldCloseExecutor = synchronized(lock) {
            if (closed) {
                false
            } else {
                closed = true
                binding = null
                queue.clear()
                true
            }
        }
        if (shouldCloseExecutor) closeExecutor()
    }

    private fun unbind(generation: Long) {
        synchronized(lock) {
            if (binding?.generation != generation) return
            binding = null
            queue.clear()
        }
    }

    private fun drain() {
        while (true) {
            val hasMore = synchronized(lock) {
                val queued = queue.pollFirst()
                if (queued == null || closed) {
                    if (closed) queue.clear()
                    drainScheduled = false
                    false
                } else {
                    val active = binding
                    if (active?.generation == queued.generation) {
                        runCatching { active.sink.submit(queued.input) }
                    }
                    true
                }
            }
            if (!hasMore) return
        }
    }

    companion object {
        const val DEFAULT_CAPACITY = 256

        private fun newExecutor(): ExecutorService =
            Executors.newSingleThreadExecutor { task ->
                Thread(task, "vehicle-input-router").apply { isDaemon = true }
            }
    }
}
