package io.buszi.nascope.ui.common.model

import io.buszi.nascope.domain.model.telemetry.FileSystemUsage
import io.buszi.nascope.domain.model.telemetry.ServerLevel
import io.buszi.nascope.ui.common.components.badges.StatusLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Glances 5's levels win over the app's thresholds; without them (Glances 3 / 4) nothing changes. */
class ServerLevelUiTest {

    @Test
    fun carefulStaysOperationalAndIsNearLimit() {
        assertEquals(
            listOf(StatusLevel.Operational, StatusLevel.Operational, StatusLevel.Degraded, StatusLevel.Critical),
            ServerLevel.entries.map { it.status },
        )
        assertEquals(listOf(false, true, false, false), ServerLevel.entries.map { it.isNearLimit })
        assertFalse((null as ServerLevel?).isNearLimit)
    }

    @Test
    fun mountsFollowTheServerAndFallBackOnTheirThresholds() {
        fun mount(used: Long, level: ServerLevel?) =
            StorageMountUi("/", "", "", 100L, used, 100L - used, serverLevel = level)

        // Below the app's 80 % but past the server's warning: amber.
        assertEquals(StatusLevel.Degraded, mount(used = 70L, level = ServerLevel.Warning).status)
        // Past the app's 90 % but the server is fine with it.
        assertEquals(StatusLevel.Operational, mount(used = 95L, level = ServerLevel.Ok).status)
        assertEquals(StatusLevel.Critical, mount(used = 95L, level = null).status)
        assertEquals(StatusLevel.Degraded, mount(used = 80L, level = null).status)

        val careful = mount(used = 66L, level = ServerLevel.Careful)
        assertEquals(StatusLevel.Operational to true, careful.status to careful.isNearLimit)
        assertTrue(listOf(careful, mount(used = 10L, level = ServerLevel.Ok)).isNearLimit)
        // A raised mount outranks the hint.
        assertFalse(listOf(careful, mount(used = 85L, level = ServerLevel.Warning)).isNearLimit)
        assertFalse(listOf(mount(used = 66L, level = null)).isNearLimit)

        val mapped = StorageMountUi.from(FileSystemUsage("/", null, null, 100L, 66L, 34L, null, ServerLevel.Careful))
        assertEquals(ServerLevel.Careful, mapped.serverLevel)
    }

    @Test
    fun memoryAndSwapFollowTheServer() {
        fun memory(used: Long, memory: ServerLevel?, swap: ServerLevel? = null) = MemorySwapUi(
            totalBytes = 100L,
            usedBytes = used,
            totalSwapBytes = 100L,
            usedSwapBytes = 10L,
            memoryLevel = memory,
            swapLevel = swap,
        )
        assertEquals(StatusLevel.Operational, memory(used = 59L, memory = null).overallStatus)
        assertEquals(StatusLevel.Degraded, memory(used = 75L, memory = null).overallStatus)
        assertEquals(StatusLevel.Operational, memory(used = 75L, memory = ServerLevel.Ok).overallStatus)
        val swapping = memory(used = 20L, memory = ServerLevel.Ok, swap = ServerLevel.Critical)
        assertEquals(StatusLevel.Critical to StatusLevel.Critical, swapping.swapStatus to swapping.overallStatus)
        assertTrue(memory(used = 59L, memory = ServerLevel.Careful).isNearLimit)
        assertFalse(memory(used = 59L, memory = ServerLevel.Careful, swap = ServerLevel.Warning).isNearLimit)
        assertFalse(memory(used = 59L, memory = null).isNearLimit)
    }

    @Test
    fun loadFollowsTheServerOnFiveAndFifteenMinutes() {
        val glances4 = LoadAverageUi(load1m = 3.9f, load5m = 3.7f, load15m = 1f, cpuCores = 4)
        assertEquals(StatusLevel.Critical, glances4.period5m.status)
        assertEquals(StatusLevel.Degraded, glances4.overallStatus)

        val glances5 = glances4.copy(min5Level = ServerLevel.Careful, min15Level = ServerLevel.Ok)
        // The 1-minute load has no level: the app judges it as before.
        assertEquals(StatusLevel.Critical, glances5.period1m.status)
        assertEquals(StatusLevel.Operational to true, glances5.period5m.status to glances5.period5m.isNearLimit)
        assertEquals(StatusLevel.Operational to false, glances5.period15m.status to glances5.period15m.isNearLimit)
        // The brick follows the server's verdicts, the 1-minute peak aside.
        assertEquals(StatusLevel.Operational, glances5.overallStatus)
        assertTrue(glances5.isNearLimit)
        assertEquals(StatusLevel.Degraded, glances5.copy(min15Level = ServerLevel.Warning).overallStatus)
        assertFalse(glances4.isNearLimit)
    }

    @Test
    fun cpuTotalFollowsTheServerAndTheTemperatureStillCounts() {
        assertEquals(StatusLevel.Degraded, CpuUi(usagePercent = 80f).overallStatus)
        val careful = CpuUi(usagePercent = 80f, usageLevel = ServerLevel.Careful)
        assertEquals(StatusLevel.Operational, careful.overallStatus)
        assertTrue(careful.isNearLimit)
        assertEquals(StatusLevel.Critical, CpuUi(usagePercent = 20f, usageLevel = ServerLevel.Critical).usageStatus)
        val hot = CpuUi(usagePercent = 20f, temperatureC = 80f, usageLevel = ServerLevel.Careful)
        assertEquals(StatusLevel.Degraded to false, hot.overallStatus to hot.isNearLimit)
    }

    @Test
    fun sensorsFollowTheServer() {
        fun sensor(temp: Float, level: ServerLevel?) = TemperatureSensorUi("Core", temp, 70f, 85f, serverLevel = level)

        assertEquals(StatusLevel.Degraded, sensor(72f, null).status)
        assertEquals(StatusLevel.Operational, sensor(72f, ServerLevel.Careful).status)
        assertEquals(StatusLevel.Critical, sensor(40f, ServerLevel.Critical).status)
        val sensors = SensorsUi(
            cpu = listOf(sensor(58f, ServerLevel.Careful)),
            drives = listOf(sensor(30f, ServerLevel.Ok)),
        )
        assertTrue(sensors.isNearLimit)
        assertEquals(0, sensors.atRiskCount)
        assertFalse(SensorsUi(cpu = listOf(sensor(58f, null))).isNearLimit)
    }

    @Test
    fun gpuFiguresFollowTheServerOneByOne() {
        val gpu = GpuUi(
            id = "intel0",
            name = "Intel GPU",
            utilizationPercent = 80f,
            memoryPercent = 10f,
            temperatureC = 80f,
            fanSpeedPercent = null,
        )
        assertEquals(StatusLevel.Degraded, gpu.status)
        // The server judges utilization and memory; the temperature still uses the app's thresholds.
        val judged = gpu.copy(utilizationLevel = ServerLevel.Careful, memoryLevel = ServerLevel.Ok)
        assertEquals(StatusLevel.Degraded, judged.status)
        val cool = judged.copy(temperatureC = 40f)
        assertEquals(StatusLevel.Operational to true, cool.status to cool.isNearLimit)
        assertTrue(listOf(cool).isNearLimit)
        assertEquals(StatusLevel.Critical, cool.copy(temperatureLevel = ServerLevel.Critical).temperatureStatus)
    }

    @Test
    fun networkStatusFollowsTheServerWhileAnInterfaceIsUp() {
        fun iface(up: Boolean, level: ServerLevel?) =
            NetworkInterfaceUi("eth0", up, 0L, 0L, 0L, 0L, serverLevel = level)

        assertEquals(StatusLevel.Operational, NetworkInterfaceUi.overallStatus(listOf(iface(true, null))))
        assertEquals(null, iface(true, null).trafficStatus)
        assertEquals(StatusLevel.Degraded, NetworkInterfaceUi.overallStatus(listOf(iface(true, ServerLevel.Warning))))
        // A down interface's verdict does not count; nothing up is still offline.
        assertEquals(
            StatusLevel.Operational,
            NetworkInterfaceUi.overallStatus(listOf(iface(true, ServerLevel.Ok), iface(false, ServerLevel.Critical))),
        )
        assertEquals(StatusLevel.Critical, NetworkInterfaceUi.overallStatus(listOf(iface(false, ServerLevel.Ok))))
        assertTrue(NetworkInterfaceUi.isNearLimit(listOf(iface(true, ServerLevel.Careful))))
        assertFalse(NetworkInterfaceUi.isNearLimit(listOf(iface(false, ServerLevel.Careful))))
    }
}
