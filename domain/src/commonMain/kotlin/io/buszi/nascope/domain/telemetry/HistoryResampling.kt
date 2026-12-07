package io.buszi.nascope.domain.telemetry

import io.buszi.nascope.domain.model.telemetry.MetricHistory
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Puts server history onto the app's sampling grid: [slotCount] slots [slotPeriod] apart, oldest first, the last
 * one at the newest server point (server clock only). Each slot takes the latest point at or before it; the server
 * usually samples more often than the app, and the points between two slots are skipped, not averaged, so a value
 * looks the same as a live sample would have. A slot is `null` when no point lies within [maxPointAge] before it:
 * before the history starts and across a gap in it.
 *
 * [timestampsEpochSeconds] must be ascending and as long as [values], as in [MetricHistory].
 */
internal fun resampleHistory(
    timestampsEpochSeconds: List<Double>,
    values: List<Float?>,
    slotPeriod: Duration,
    slotCount: Int,
    maxPointAge: Duration = maxOf(slotPeriod, MaxServerPointSpacing),
): List<Float?> {
    require(slotPeriod.isPositive()) { "slotPeriod must be positive, was $slotPeriod" }
    require(slotCount > 0) { "slotCount must be positive, was $slotCount" }
    require(timestampsEpochSeconds.size == values.size) { "Timestamps and values differ in length" }
    val last = timestampsEpochSeconds.lastOrNull() ?: return List(slotCount) { null }
    val period = slotPeriod.inWholeMilliseconds / 1000.0
    val maxAge = maxPointAge.inWholeMilliseconds / 1000.0

    var point = -1 // the latest point at or before the current slot
    return List(slotCount) { slot ->
        val slotTime = last - (slotCount - 1 - slot) * period
        while (point + 1 < timestampsEpochSeconds.size && timestampsEpochSeconds[point + 1] <= slotTime) point++
        if (point >= 0 && slotTime - timestampsEpochSeconds[point] <= maxAge) values[point] else null
    }
}

/** [resampleHistory] for one series of this history; `null` when the history has no such field or item. */
internal fun MetricHistory.resample(
    field: String,
    item: String? = null,
    slotPeriod: Duration,
    slotCount: Int,
): List<Float?>? = series[field]?.get(item)?.let { resampleHistory(timestampsEpochSeconds, it, slotPeriod, slotCount) }

/**
 * The longest spacing between two points a recording server leaves. Glances 5 records every 2 s while a client
 * watches and every 10 s while idle (measured on 5.0.0); a longer silence is a gap.
 */
internal val MaxServerPointSpacing: Duration = 30.seconds

/** Server history resampled onto the app's slots: field -> item (`null` for single-value plugins) -> slot values. */
internal typealias SlotHistory = Map<String, Map<String?, List<Float?>>>

/**
 * The newest unbroken run of slots, oldest first: what can go into a [MetricRingBuffer]. Slots before the history
 * starts and before a gap are left out, so a sparkline never spans a gap.
 */
internal fun List<Float?>.trailingRun(): List<Float> = takeLastWhile { it != null }.map { it!! }

/** Per slot, the sum of the items that have a value (`null` when none has): a total like the live one. */
internal fun Map<String?, List<Float?>>.sumPerSlot(): List<Float?> {
    val slots = values.maxOfOrNull { it.size } ?: return emptyList()
    return List(slots) { slot ->
        val present = values.mapNotNull { it.getOrNull(slot) }
        if (present.isEmpty()) null else present.sum()
    }
}

/** Prefills [history] with each item's [trailingRun]; single-value series (`null` item) and empty runs are skipped. */
internal fun Map<String?, List<Float?>>.prefillInto(history: KeyedMetricHistory<String>) {
    for ((item, slots) in this) {
        val run = slots.trailingRun()
        if (item != null && run.isNotEmpty()) history.prefill(item, run)
    }
}
