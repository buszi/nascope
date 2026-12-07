package io.buszi.nascope.domain.telemetry

import io.buszi.nascope.domain.model.telemetry.ContainerUsage
import io.buszi.nascope.domain.model.telemetry.TelemetryState
import kotlinx.coroutines.flow.Flow
import kotlin.time.Duration

/**
 * Primary: `containers`. Secondary: `now`.
 *
 * Glances 5 gives a container's start time instead of a formatted uptime; the uptime is that time measured on the
 * server's clock (the `now` plugin), never the device's.
 */
fun interface ObserveContainersUseCase {
    operator fun invoke(): Flow<TelemetryState<Data>>

    data class Data(
        val containers: List<Container>,
    )

    data class Container(
        val usage: ContainerUsage,
        /**
         * Since [ContainerUsage.startedAtEpochSeconds], for a running or paused container; `null` without a start
         * time (Glances 3 / 4: see [ContainerUsage.uptimeText]), without server time, or for a stopped container.
         */
        val uptime: Duration? = null,
    )
}
