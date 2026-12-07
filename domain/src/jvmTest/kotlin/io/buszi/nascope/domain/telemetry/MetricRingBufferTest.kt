package io.buszi.nascope.domain.telemetry

import kotlin.test.Test
import kotlin.test.assertEquals

class MetricRingBufferTest {

    @Test
    fun ringBufferKeepsSamplesInOrderBelowCapacity() {
        val buffer = MetricRingBuffer(capacity = 3)

        buffer.add(1f)
        buffer.add(2f)

        assertEquals(listOf(1f, 2f), buffer.snapshot())
    }

    @Test
    fun ringBufferHoldsExactlyCapacitySamples() {
        val buffer = MetricRingBuffer(capacity = 3)

        listOf(1f, 2f, 3f).forEach(buffer::add)

        assertEquals(listOf(1f, 2f, 3f), buffer.snapshot())
    }

    @Test
    fun ringBufferDropsTheOldestSamplesInOrderWhenItWrapsAround() {
        val buffer = MetricRingBuffer(capacity = 3)

        (1..8).forEach { buffer.add(it.toFloat()) }

        assertEquals(listOf(6f, 7f, 8f), buffer.snapshot())
        assertEquals(3, buffer.size)
    }

    @Test
    fun ringBufferSnapshotIsNotChangedByLaterAppends() {
        val buffer = MetricRingBuffer(capacity = 2)
        buffer.add(1f)
        val snapshot = buffer.snapshot()

        buffer.add(2f)

        assertEquals(listOf(1f), snapshot)
    }

    @Test
    fun ringBufferStartsOverAfterClear() {
        val buffer = MetricRingBuffer(capacity = 3)
        (1..5).forEach { buffer.add(it.toFloat()) }

        buffer.clear()
        buffer.add(9f)

        assertEquals(listOf(9f), buffer.snapshot())
    }

    @Test
    fun ringBufferDefaultsToSixtySamples() {
        val buffer = MetricRingBuffer()

        repeat(61) { buffer.add(it.toFloat()) }

        assertEquals(60, buffer.snapshot().size)
        assertEquals(1f, buffer.snapshot().first())
    }

    @Test
    fun keyedHistoryKeepsOneBufferPerKeyAndDropsVanishedKeys() {
        val history = KeyedMetricHistory<String>()

        history.add("a", 1f)
        history.add("b", 10f)
        history.add("a", 2f)
        history.retainOnly(setOf("a"))

        assertEquals(listOf(1f, 2f), history.snapshot("a"))
        assertEquals(emptyList(), history.snapshot("b"))
        assertEquals(listOf(5f), history.add("b", 5f))
    }

    @Test
    fun prefillGoesBeforeTheSamplesHeldAndKeepsTheNewestCapacity() {
        val buffer = MetricRingBuffer(capacity = 4)
        buffer.add(10f)
        buffer.add(11f)

        buffer.prefill(listOf(1f, 2f, 3f))
        assertEquals(listOf(2f, 3f, 10f, 11f), buffer.snapshot())

        buffer.add(12f)
        assertEquals(listOf(3f, 10f, 11f, 12f), buffer.snapshot())
    }

    @Test
    fun prefillOfAFullBufferChangesNothingAndOfAnEmptyOneTakesTheNewest() {
        val full = MetricRingBuffer(capacity = 2)
        full.add(1f)
        full.add(2f)
        full.prefill(listOf(7f))
        assertEquals(listOf(1f, 2f), full.snapshot())

        val empty = MetricRingBuffer(capacity = 2)
        empty.prefill(listOf(7f, 8f, 9f))
        assertEquals(listOf(8f, 9f), empty.snapshot())
    }

    @Test
    fun keyedPrefillCreatesTheBufferAndAVanishedKeyStillLosesIt() {
        val history = KeyedMetricHistory<String>()
        history.prefill("eth0", listOf(1f, 2f))
        history.prefill("eth9", listOf(3f))
        history.retainOnly(setOf("eth0"))

        assertEquals(listOf(1f, 2f, 5f), history.add("eth0", 5f))
        assertEquals(emptyList(), history.snapshot("eth9"))
    }
}
