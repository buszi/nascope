package io.buszi.nascope.domain.model.telemetry

/**
 * History a Glances 5 server keeps for one plugin (`/api/5/<plugin>/history`), oldest first.
 *
 * [series] is field -> item -> values, every list aligned with [timestampsEpochSeconds]. The item is the list
 * plugin's key (an interface, a disk, a GPU id) and `null` for single-value plugins (`cpu`, `mem`). A value is
 * `null` where the server recorded none. Timestamps are the server's clock: compare them with each other or with
 * the `now` plugin, never with the device clock. The spacing is the server's refresh, which changes while it runs
 * (2 s while a client watches, longer while idle).
 */
data class MetricHistory(
    val timestampsEpochSeconds: List<Double>,
    val series: Map<String, Map<String?, List<Float?>>>,
) {
    companion object {
        val Empty = MetricHistory(emptyList(), emptyMap())
    }
}
