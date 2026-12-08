package io.buszi.nascope.ui.common.model

import androidx.compose.runtime.Immutable
import io.buszi.nascope.domain.model.telemetry.ServerLevel
import io.buszi.nascope.domain.telemetry.ObserveMemoryUseCase
import io.buszi.nascope.ui.common.components.badges.StatusLevel

/** UI representation of RAM and swap usage. */
@Immutable
data class MemorySwapUi(
    val totalBytes: Long = 0L,
    val usedBytes: Long = 0L,
    /** `null` when the host does not report it (shown as a placeholder). */
    val cachedBytes: Long? = null,
    /** `null` when the host does not report it (shown as a placeholder). */
    val buffersBytes: Long? = null,
    val freeBytes: Long = 0L,
    /** All three are 0 on a host without swap. */
    val totalSwapBytes: Long = 0L,
    val usedSwapBytes: Long = 0L,
    val freeSwapBytes: Long = 0L,
    /** Glances 5's verdicts on the memory and swap percentages; `null` uses the thresholds below. */
    val memoryLevel: ServerLevel? = null,
    val swapLevel: ServerLevel? = null,
) {
    /** Share of the RAM in use, in `[0.0, 1.0]`. */
    val usedRatio: Float
        get() = if (totalBytes > 0L) (usedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f

    /** Share of the swap in use, in `[0.0, 1.0]`; 0 without swap. */
    val swapRatio: Float
        get() = if (totalSwapBytes > 0L) (usedSwapBytes.toFloat() / totalSwapBytes).coerceIn(0f, 1f) else 0f

    val memoryStatus: StatusLevel
        get() = memoryLevel.statusOr {
            when {
                usedRatio >= MemoryCriticalThreshold -> StatusLevel.Critical
                usedRatio >= MemoryWarningThreshold -> StatusLevel.Degraded
                else -> StatusLevel.Operational
            }
        }

    val swapStatus: StatusLevel
        get() = swapLevel.statusOr {
            when {
                swapRatio >= SwapCriticalThreshold -> StatusLevel.Critical
                swapRatio >= SwapWarningThreshold -> StatusLevel.Degraded
                else -> StatusLevel.Operational
            }
        }

    /** Worst of [memoryStatus] and [swapStatus]. */
    val overallStatus: StatusLevel
        get() = maxOf(memoryStatus, swapStatus)

    /** Operational, but the server finds the memory or the swap close to its limit. */
    val isNearLimit: Boolean
        get() = overallStatus == StatusLevel.Operational && (memoryLevel.isNearLimit || swapLevel.isNearLimit)

    /**
     * [usedBytes] without the cache, for the breakdown next to cached, buffers and free.
     *
     * Depending on the host, Glances' `used` already includes the cache, so the four parts add up to more than
     * [totalBytes]. Only in that case the cache and buffers are taken out of it; otherwise it is [usedBytes].
     */
    val usedExcludingCacheBytes: Long
        get() {
            val cache = (cachedBytes ?: 0L) + (buffersBytes ?: 0L)
            val overlaps = usedBytes + cache + freeBytes > totalBytes
            return if (overlaps) (usedBytes - cache).coerceAtLeast(0L) else usedBytes
        }

    companion object {
        const val MemoryWarningThreshold: Float = 0.75f
        const val MemoryCriticalThreshold: Float = 0.90f
        const val SwapWarningThreshold: Float = 0.50f
        const val SwapCriticalThreshold: Float = 0.80f

        fun from(data: ObserveMemoryUseCase.Data): MemorySwapUi = MemorySwapUi(
            totalBytes = data.memory.totalBytes,
            usedBytes = data.memory.usedBytes,
            cachedBytes = data.memory.cachedBytes,
            buffersBytes = data.memory.buffersBytes,
            freeBytes = data.memory.freeBytes,
            totalSwapBytes = data.swap?.totalBytes ?: 0L,
            usedSwapBytes = data.swap?.usedBytes ?: 0L,
            freeSwapBytes = data.swap?.freeBytes ?: 0L,
            memoryLevel = data.memory.level,
            swapLevel = data.swap?.level,
        )
    }
}
