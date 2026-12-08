package io.buszi.nascope.ui.common.model

import androidx.compose.runtime.Immutable
import io.buszi.nascope.domain.model.telemetry.ServerLevel
import io.buszi.nascope.domain.telemetry.ObserveNetworkUseCase
import io.buszi.nascope.ui.common.components.badges.StatusLevel

/**
 * UI representation of a network interface and its throughput. Rates and history samples are in bytes per second.
 */
@Immutable
data class NetworkInterfaceUi(
    val name: String,
    val isUp: Boolean,
    val rxBytesPerSec: Long,
    val txBytesPerSec: Long,
    val totalRxBytes: Long,
    val totalTxBytes: Long,
    val rxHistory: List<Float> = emptyList(),
    val txHistory: List<Float> = emptyList(),
    /** `null` when Glances does not know the link speed: link utilization is not shown. */
    val linkSpeedMbps: Int? = null,
    /** Glances 5's worst verdict on the interface (its rates against the link speed, its errors). */
    val serverLevel: ServerLevel? = null,
) {
    /** The server's verdict on the traffic; `null` without one: the app has no network thresholds of its own. */
    val trafficStatus: StatusLevel?
        get() = serverLevel?.status

    val isNearLimit: Boolean
        get() = serverLevel.isNearLimit

    /** Peak of [rxHistory] in bytes per second. */
    val peakRxBytesPerSec: Long
        get() = (rxHistory.maxOrNull() ?: 0f).toLong()

    /** Peak of [txHistory] in bytes per second. */
    val peakTxBytesPerSec: Long
        get() = (txHistory.maxOrNull() ?: 0f).toLong()

    /** Share of the link capacity used by the busier direction in `[0.0, 1.0]`, or `null` when the speed is unknown. */
    val linkUtilization: Float?
        get() = linkSpeedMbps
            ?.takeIf { it > 0 }
            ?.let { (maxOf(rxBytesPerSec, txBytesPerSec) * BitsPerByte / (it * BitsPerMegabit)).coerceIn(0f, 1f) }

    companion object {
        private const val BitsPerByte: Float = 8f
        private const val BitsPerMegabit: Float = 1_000_000f
        private const val LoopbackName = "lo"

        /**
         * Network is offline (critical) without an interface up; otherwise the server's worst verdict on the
         * interfaces that are up, operational without one.
         */
        fun overallStatus(interfaces: List<NetworkInterfaceUi>): StatusLevel {
            val up = interfaces.filter { it.isUp }
            if (up.isEmpty()) return StatusLevel.Critical
            return up.mapNotNull { it.trafficStatus }.maxOrNull() ?: StatusLevel.Operational
        }

        /** Operational, but the server finds an interface that is up close to its limit. */
        fun isNearLimit(interfaces: List<NetworkInterfaceUi>): Boolean =
            overallStatus(interfaces) == StatusLevel.Operational && interfaces.any { it.isUp && it.isNearLimit }

        /** `isUp == null` (Glances 4) counts as up. */
        fun from(data: ObserveNetworkUseCase.Interface) = NetworkInterfaceUi(
            name = data.usage.name,
            isUp = data.usage.isUp ?: true,
            rxBytesPerSec = data.usage.rxBytesPerSec,
            txBytesPerSec = data.usage.txBytesPerSec,
            totalRxBytes = data.usage.totalRxBytes,
            totalTxBytes = data.usage.totalTxBytes,
            rxHistory = data.rxHistory,
            txHistory = data.txHistory,
            linkSpeedMbps = data.usage.speedBitsPerSec?.let { (it / 1_000_000L).toInt() },
            serverLevel = data.usage.level,
        )

        /** The interfaces to show: the loopback interface is left out. */
        fun fromAll(data: ObserveNetworkUseCase.Data): List<NetworkInterfaceUi> =
            data.interfaces.filter { it.usage.name != LoopbackName }.map(::from)
    }
}
