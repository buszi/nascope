package io.buszi.nascope.ui.common.model

import androidx.compose.runtime.Immutable
import io.buszi.nascope.domain.model.telemetry.ContainerHealth
import io.buszi.nascope.domain.model.telemetry.ContainerStatus
import io.buszi.nascope.domain.telemetry.ObserveContainersUseCase
import io.buszi.nascope.ui.common.components.badges.StatusLevel

/**
 * UI representation of a container lifecycle state.
 */
@Immutable
enum class ContainerStateUi {
    Running,
    Paused,
    Restarting,
    Exited,
    Created,
    Dead,
    Unknown,
    ;

    /** Health implied by the state: running is nominal, restarting or dead is critical, everything else needs attention. */
    val status: StatusLevel
        get() = when (this) {
            Running -> StatusLevel.Operational
            Restarting, Dead -> StatusLevel.Critical
            Paused, Exited, Created, Unknown -> StatusLevel.Degraded
        }

    companion object {
        fun from(data: ContainerStatus): ContainerStateUi = when (data) {
            ContainerStatus.Running -> Running
            ContainerStatus.Paused -> Paused
            ContainerStatus.Restarting -> Restarting
            ContainerStatus.Exited -> Exited
            ContainerStatus.Created -> Created
            ContainerStatus.Dead -> Dead
            ContainerStatus.Unknown -> Unknown
        }
    }
}

/** UI representation of a running container's healthcheck result. */
@Immutable
enum class ContainerHealthUi {
    Healthy,
    Unhealthy,
    Starting,
    ;

    companion object {
        fun from(data: ContainerHealth): ContainerHealthUi = when (data) {
            ContainerHealth.Healthy -> Healthy
            ContainerHealth.Unhealthy -> Unhealthy
            ContainerHealth.Starting -> Starting
        }
    }
}

/**
 * UI representation of a single container instance.
 *
 * [cpuPercent], [memoryUsageBytes] and [uptime] are `null` when Glances does not report them (stopped containers,
 * Podman): the UI shows a dash.
 */
@Immutable
data class ContainerUi(
    val id: String,
    val name: String,
    /** Empty when unknown: the image is left out. */
    val image: String,
    val state: ContainerStateUi,
    val cpuPercent: Float?,
    val memoryUsageBytes: Long?,
    val memoryLimitBytes: Long? = null,
    val uptime: String? = null,
    /** `null` when the container has no healthcheck. */
    val health: ContainerHealthUi? = null,
) {
    val isUnhealthy: Boolean
        get() = health == ContainerHealthUi.Unhealthy

    /** The status of [state]; a failing healthcheck makes a running container need attention. */
    val status: StatusLevel
        get() = if (isUnhealthy) maxOf(state.status, StatusLevel.Degraded) else state.status

    /** The id as Docker abbreviates it: the first 12 characters, so a 64-character id never crowds out the name. */
    val shortId: String
        get() = id.take(SHORT_ID_LENGTH)

    /** Memory usage relative to the configured limit in `[0.0, 1.0]`, or `null` when unlimited or unknown. */
    val memoryRatio: Float?
        get() = if (memoryUsageBytes == null) {
            null
        } else {
            memoryLimitBytes
                ?.takeIf { it > 0L }
                ?.let { (memoryUsageBytes.toFloat() / it).coerceIn(0f, 1f) }
        }

    companion object {
        private const val SHORT_ID_LENGTH = 12

        /** The uptime is measured from the start time on Glances 5, and passed through as Glances formats it before. */
        fun from(data: ObserveContainersUseCase.Container): ContainerUi {
            val usage = data.usage
            return ContainerUi(
                id = usage.id,
                name = usage.name,
                image = usage.image.orEmpty(),
                state = ContainerStateUi.from(usage.status),
                cpuPercent = usage.cpuPercent,
                memoryUsageBytes = usage.memoryUsageBytes,
                memoryLimitBytes = usage.memoryLimitBytes,
                uptime = data.uptime?.let { AlertUi.formatDuration(it.inWholeSeconds) } ?: usage.uptimeText,
                health = usage.health?.let(ContainerHealthUi::from),
            )
        }
    }
}

/** The containers of the host and the engine(s) they run on. */
@Immutable
data class ContainersUi(
    /** `Docker`, `Podman` or both; empty when Glances reports no engine: the engine tag is left out. */
    val engine: String = "",
    /** Unhealthy containers first; otherwise in the order Glances reports them. */
    val containers: List<ContainerUi> = emptyList(),
) {
    companion object {
        fun from(data: ObserveContainersUseCase.Data): ContainersUi = ContainersUi(
            engine = data.containers
                .mapNotNull { it.usage.engine?.takeIf(String::isNotBlank) }
                .distinct()
                .joinToString(" / ") { engine -> engine.replaceFirstChar(Char::uppercase) },
            containers = data.containers.map(ContainerUi::from).sortedByDescending { it.isUnhealthy },
        )
    }
}
