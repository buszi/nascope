package io.buszi.nascope.domain.telemetry

/** Fixed-capacity history of one metric: O(1) append that allocates nothing, oldest sample dropped when full. */
internal class MetricRingBuffer(val capacity: Int = DefaultCapacity) {

    private val values = FloatArray(capacity)
    private var start = 0

    var size: Int = 0
        private set

    fun add(value: Float) {
        if (size < capacity) {
            values[(start + size) % capacity] = value
            size++
        } else {
            values[start] = value
            start = (start + 1) % capacity
        }
    }

    fun clear() {
        start = 0
        size = 0
    }

    /**
     * Puts [values] (oldest first, from the server's history) before the samples already held, keeping the newest
     * [capacity] in all: the live samples taken while the history was on its way stay the newest.
     */
    fun prefill(values: List<Float>) {
        val live = snapshot()
        clear()
        values.takeLast(capacity - live.size).forEach(::add)
        live.forEach(::add)
    }

    /** The samples, oldest first. A copy, so later appends do not change it. */
    fun snapshot(): List<Float> = List(size) { values[(start + it) % capacity] }

    companion object {
        const val DefaultCapacity = 60
    }
}

/** One [MetricRingBuffer] per key (interface name, sensor label); a key that vanishes loses its buffer. */
internal class KeyedMetricHistory<K> {

    private val buffers = mutableMapOf<K, MetricRingBuffer>()

    /** Appends [value] for [key] and returns the key's snapshot. */
    fun add(key: K, value: Float): List<Float> {
        val buffer = buffers.getOrPut(key) { MetricRingBuffer() }
        buffer.add(value)
        return buffer.snapshot()
    }

    /** [MetricRingBuffer.prefill] for [key]. A key the next fresh value lacks loses its buffer as any other. */
    fun prefill(key: K, values: List<Float>) {
        buffers.getOrPut(key) { MetricRingBuffer() }.prefill(values)
    }

    /** The current samples of [key], oldest first; empty for an unknown key. */
    fun snapshot(key: K): List<Float> = buffers[key]?.snapshot().orEmpty()

    /** Drops the buffers of every key not in [present]. */
    fun retainOnly(present: Set<K>) {
        buffers.keys.retainAll(present)
    }

    fun clear() = buffers.clear()
}
