package io.buszi.nascope.ui.common.model

import androidx.compose.runtime.Immutable
import io.buszi.nascope.domain.telemetry.ObserveServerHistoryUseCase
import kotlin.math.ceil
import kotlin.math.roundToInt

/** One series of the server's history, ready for the details' long-range chart. */
@Immutable
data class HistoryChartUi(
    /** At most [MaxPoints] values, oldest first: the highest of each run of points, so a short spike stays visible. */
    val values: List<Float>,
    /** How far back the chart reaches, measured on the server's own timestamps. */
    val spanMinutes: Int,
    val peak: Float,
    val average: Float,
) {
    /** The time axis, in minutes before the newest point: the start, the middle and now (`0`). */
    val axisMinutesAgo: List<Int>
        get() = listOf(spanMinutes, spanMinutes / 2, 0)

    companion object {
        const val MaxPoints = 240

        /** `null` with fewer than two values. Points without a value are left out. */
        fun from(timestampsEpochSeconds: List<Double>, values: List<Float?>): HistoryChartUi? {
            val points = timestampsEpochSeconds.zip(values).mapNotNull { (time, value) -> value?.let { time to it } }
            if (points.size < 2) return null
            val series = points.map { it.second }
            val perPoint = ceil(series.size / MaxPoints.toDouble()).toInt()
            return HistoryChartUi(
                values = series.chunked(perPoint) { it.max() },
                spanMinutes = ((points.last().first - points.first().first) / 60).roundToInt(),
                peak = series.max(),
                average = series.average().toFloat(),
            )
        }
    }
}

/** The two series of one thing over the server's history: received / sent, read / written. */
@Immutable
data class HistoryChartPairUi(
    val first: HistoryChartUi?,
    val second: HistoryChartUi?,
) {
    companion object {
        /** The [item]'s two series; `null` when neither has two values. */
        fun from(
            data: ObserveServerHistoryUseCase.Data,
            item: String? = null,
        ): HistoryChartPairUi? {
            val first = data.first[item]?.let { HistoryChartUi.from(data.timestampsEpochSeconds, it) }
            val second = data.second[item]?.let { HistoryChartUi.from(data.timestampsEpochSeconds, it) }
            return if (first == null && second == null) null else HistoryChartPairUi(first, second)
        }

        /** One pair per item that has one, for the per-interface charts. */
        fun perItem(data: ObserveServerHistoryUseCase.Data): Map<String, HistoryChartPairUi> =
            (data.first.keys + data.second.keys)
                .filterNotNull()
                .mapNotNull { item -> from(data, item)?.let { item to it } }
                .toMap()
    }
}
