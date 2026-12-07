package io.buszi.nascope.domain.telemetry.impl

import io.buszi.nascope.domain.model.telemetry.ContainerStatus
import io.buszi.nascope.domain.model.telemetry.ContainerUsage
import io.buszi.nascope.domain.model.telemetry.TelemetryState
import io.buszi.nascope.domain.telemetry.ObserveContainersUseCase
import io.buszi.nascope.domain.telemetry.ObserveContainersUseCase.Container
import io.buszi.nascope.domain.telemetry.ObserveContainersUseCase.Data
import io.buszi.nascope.domain.telemetry.TelemetryPoller
import io.buszi.nascope.domain.telemetry.toTelemetryState
import kotlinx.coroutines.flow.Flow
import org.koin.core.annotation.Factory
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@Factory
internal class ObserveContainersUseCaseImpl(
    private val poller: TelemetryPoller,
) : ObserveContainersUseCase {

    override fun invoke(): Flow<TelemetryState<Data>> =
        poller.containers.toTelemetryState(poller.serverTime) { containers, serverTime ->
            Data(containers = containers.map { Container(usage = it, uptime = it.uptimeAt(serverTime)) })
        }

    /** Docker keeps the last start time of a stopped container too, so only a live one has an uptime. */
    private fun ContainerUsage.uptimeAt(serverTime: Instant?): Duration? {
        if (status != ContainerStatus.Running && status != ContainerStatus.Paused) return null
        val startedAt = startedAtEpochSeconds ?: return null
        val now = serverTime?.epochSeconds ?: return null
        return (now - startedAt).coerceAtLeast(0).seconds
    }
}
