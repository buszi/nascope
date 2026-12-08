package io.buszi.nascope.ui.common.model

import androidx.compose.runtime.Immutable
import io.buszi.nascope.domain.model.telemetry.ServerLevel
import io.buszi.nascope.domain.telemetry.ObserveGpuUseCase
import io.buszi.nascope.ui.common.components.badges.StatusLevel

/**
 * UI representation of one GPU shown by the GPU brick.
 *
 * Every figure but the name is `null` when the driver does not report it (integrated GPUs rarely report memory,
 * temperature or a fan): the brick leaves such figures out.
 */
@Immutable
data class GpuUi(
    val id: String,
    val name: String,
    val utilizationPercent: Float?,
    val memoryPercent: Float?,
    val temperatureC: Float?,
    val fanSpeedPercent: Float?,
    /** Utilization in percent, oldest first. */
    val utilizationHistory: List<Float> = emptyList(),
    /** Glances 5's verdicts per figure; each `null` falls back on the CPU thresholds ([CpuCoreUi]). */
    val utilizationLevel: ServerLevel? = null,
    val memoryLevel: ServerLevel? = null,
    val temperatureLevel: ServerLevel? = null,
) {
    val temperatureStatus: StatusLevel
        get() = temperatureLevel.statusOr {
            temperatureC?.let(CpuCoreUi::temperatureStatus) ?: StatusLevel.Operational
        }

    /** Worst of the utilization, memory and temperature statuses; nominal when nothing is reported. */
    val status: StatusLevel
        get() = maxOf(
            utilizationLevel.statusOr { utilizationPercent?.let(CpuCoreUi::usageStatus) ?: StatusLevel.Operational },
            memoryLevel.statusOr { memoryPercent?.let(CpuCoreUi::usageStatus) ?: StatusLevel.Operational },
            temperatureStatus,
        )

    /** Operational, but the server finds a figure close to its limit. */
    val isNearLimit: Boolean
        get() = status == StatusLevel.Operational &&
            (utilizationLevel.isNearLimit || memoryLevel.isNearLimit || temperatureLevel.isNearLimit)

    companion object {
        fun from(data: ObserveGpuUseCase.Gpu) = GpuUi(
            id = data.usage.id,
            name = data.usage.name,
            utilizationPercent = data.usage.utilizationPercent,
            memoryPercent = data.usage.memoryPercent,
            temperatureC = data.usage.temperatureC,
            fanSpeedPercent = data.usage.fanSpeedPercent,
            utilizationHistory = data.utilizationHistory,
            utilizationLevel = data.usage.utilizationLevel,
            memoryLevel = data.usage.memoryLevel,
            temperatureLevel = data.usage.temperatureLevel,
        )

        fun from(data: ObserveGpuUseCase.Data): List<GpuUi> = data.gpus.map(::from)
    }
}

/** Worst [GpuUi.status] across the GPUs, [StatusLevel.Operational] when there are none. */
val List<GpuUi>.overallStatus: StatusLevel
    get() = maxOfOrNull { it.status } ?: StatusLevel.Operational

/** Operational, but the server finds a GPU close to its limit. */
val List<GpuUi>.isNearLimit: Boolean
    get() = overallStatus == StatusLevel.Operational && any { it.isNearLimit }
