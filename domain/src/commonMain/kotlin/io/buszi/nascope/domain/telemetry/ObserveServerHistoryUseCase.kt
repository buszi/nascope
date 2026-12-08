package io.buszi.nascope.domain.telemetry

import io.buszi.nascope.domain.model.telemetry.TelemetryState
import kotlinx.coroutines.flow.Flow

/**
 * The server's whole history of one [Metric] (Glances 5), for the details' long range. Fetched when collected and
 * again every slow period while the app is in the foreground, so collect it only while it is shown. Starts over from
 * `Loading` with the metric's own plugin (a new server, a long pause); `Failed(PluginUnavailable)` where the server
 * keeps no history.
 */
fun interface ObserveServerHistoryUseCase {
    operator fun invoke(metric: Metric): Flow<TelemetryState<Data>>

    enum class Metric {
        /** [Data.first]: total usage in percent (item `null`). */
        CpuTotal,

        /** [Data.first] / [Data.second]: received / sent bytes per second, per interface name. */
        NetworkRates,

        /** [Data.first] / [Data.second]: read / written bytes per second summed over the disks (item `null`). */
        DiskRates,
    }

    /**
     * Series aligned with [timestampsEpochSeconds] (the server's clock, oldest first), keyed by item; `null` where the
     * server recorded no value. What [first] and [second] hold depends on the [Metric].
     */
    data class Data(
        val timestampsEpochSeconds: List<Double>,
        val first: Map<String?, List<Float?>>,
        val second: Map<String?, List<Float?>> = emptyMap(),
    )
}
