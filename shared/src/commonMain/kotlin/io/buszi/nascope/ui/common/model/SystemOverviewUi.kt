package io.buszi.nascope.ui.common.model

import androidx.compose.runtime.Immutable
import io.buszi.nascope.domain.model.telemetry.ServerLevel
import io.buszi.nascope.domain.telemetry.ObserveSystemOverviewUseCase
import io.buszi.nascope.ui.common.components.badges.StatusLevel
import io.buszi.nascope.ui.dashboard.widgets.system.HostPlatform
import kotlin.time.Duration

/** UI representation of the host identity, uptime and load shown by the system overview brick. */
@Immutable
data class SystemOverviewUi(
    val hostname: String = "",
    /** Distribution when Glances reports one, else the OS name. */
    val osName: String = "",
    /** OS, kernel release and architecture on one line; parts the host does not provide are left out. */
    val kernelRelease: String = "",
    /** `null` when the uptime plugin has no data: the tag is not shown. */
    val uptime: String? = null,
    /** `null` when the load plugin has no data: the load section is not shown. */
    val load: LoadAverageUi? = null,
    val platform: HostPlatform = HostPlatform.Generic,
) {
    companion object {
        fun from(data: ObserveSystemOverviewUseCase.Data): SystemOverviewUi {
            val system = data.system
            val kernel = listOfNotNull(system.osName, system.osVersion).joinToString(" ")
            return SystemOverviewUi(
                hostname = system.hostname,
                osName = system.distribution ?: system.osName,
                kernelRelease = listOfNotNull(kernel, system.architecture).joinToString(" · "),
                uptime = data.uptime?.let(::formatUptime),
                load = data.load?.let {
                    LoadAverageUi(it.min1, it.min5, it.min15, it.logicalCores ?: 0, it.min5Level, it.min15Level)
                },
                platform = HostPlatform.fromIdentifier(system.distribution ?: system.osName),
            )
        }

        /** `14d 06h 32m`; days and hours are left out while they are zero. */
        fun formatUptime(uptime: Duration): String = uptime.toComponents { days, hours, minutes, _, _ ->
            val mm = minutes.toString().padStart(2, '0')
            val hh = hours.toString().padStart(2, '0')
            when {
                days > 0 -> "${days}d ${hh}h ${mm}m"
                hours > 0 -> "${hours}h ${mm}m"
                else -> "${minutes}m"
            }
        }
    }
}

/**
 * Load averages with the core count they are normalized against (0 when the host does not report it), and Glances
 * 5's verdicts on the 5- and 15-minute loads (it judges neither the 1-minute load nor anything on Glances 3 / 4).
 */
@Immutable
data class LoadAverageUi(
    val load1m: Float,
    val load5m: Float,
    val load15m: Float,
    val cpuCores: Int,
    val min5Level: ServerLevel? = null,
    val min15Level: ServerLevel? = null,
) {
    val period1m: LoadPeriodUi
        get() = period(load1m, level = null)

    val period5m: LoadPeriodUi
        get() = period(load5m, min5Level)

    val period15m: LoadPeriodUi
        get() = period(load15m, min15Level)

    /**
     * The brick's status: the server's worst verdict when it gave one, else the 1-minute load against the cores
     * (critical once it exceeds them).
     */
    val overallStatus: StatusLevel
        get() {
            val levels = listOfNotNull(min5Level, min15Level)
            if (levels.isNotEmpty()) return levels.max().status
            val normalized1m = if (cpuCores > 0) load1m / cpuCores else 0f
            return when {
                normalized1m >= OverallCriticalRatio -> StatusLevel.Critical
                normalized1m >= PeriodWarningRatio -> StatusLevel.Degraded
                else -> StatusLevel.Operational
            }
        }

    val isNearLimit: Boolean
        get() = overallStatus == StatusLevel.Operational && (min5Level.isNearLimit || min15Level.isNearLimit)

    private fun period(load: Float, level: ServerLevel?): LoadPeriodUi {
        val ratio = if (cpuCores > 0) (load / cpuCores).coerceIn(0f, 1f) else 0f
        return LoadPeriodUi(
            load = load,
            ratio = ratio,
            status = level.statusOr {
                when {
                    ratio >= PeriodCriticalRatio -> StatusLevel.Critical
                    ratio >= PeriodWarningRatio -> StatusLevel.Degraded
                    else -> StatusLevel.Operational
                }
            },
            isNearLimit = level.isNearLimit,
        )
    }

    private companion object {
        const val PeriodWarningRatio = 0.75f
        const val PeriodCriticalRatio = 0.90f
        const val OverallCriticalRatio = 1.0f
    }
}

/** One load average: the load, its share of the cores in `[0.0, 1.0]` and its status. */
@Immutable
data class LoadPeriodUi(
    val load: Float,
    val ratio: Float,
    val status: StatusLevel,
    val isNearLimit: Boolean = false,
)
