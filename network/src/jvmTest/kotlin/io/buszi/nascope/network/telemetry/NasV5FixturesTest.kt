package io.buszi.nascope.network.telemetry

import io.buszi.nascope.domain.model.telemetry.ContainerHealth
import io.buszi.nascope.domain.model.telemetry.ContainerStatus
import io.buszi.nascope.domain.model.telemetry.MetricHistory
import io.buszi.nascope.domain.model.telemetry.SensorKind
import io.buszi.nascope.network.telemetry.v4.parsePrograms
import io.buszi.nascope.network.telemetry.v4.parseV4Processes
import io.buszi.nascope.network.telemetry.v5.parseV5Alerts
import io.buszi.nascope.network.telemetry.v5.parseV5Containers
import io.buszi.nascope.network.telemetry.v5.combineHistories
import io.buszi.nascope.network.telemetry.v5.parseV5DiskIo
import io.buszi.nascope.network.telemetry.v5.parseV5History
import io.buszi.nascope.network.telemetry.v5.parseV5Network
import io.buszi.nascope.network.telemetry.v5.parseV5Plugins
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days

/** Glances 5.0.0 on real hardware (the same Intel N100 NAS as `v4-nas`), anonymised. */
class NasV5FixturesTest {

    private fun read(plugin: String) = Fixtures.read("v5-nas", plugin)

    @Test
    fun systemAndUptime() {
        val system = parseSystem(read("system")).ok()
        assertEquals("nas-host", system.hostname)
        assertEquals("Debian GNU/Linux 12", system.distribution)
        assertTrue(parseUptime(read("uptime")).ok() > 19.days)
    }

    @Test
    fun singleValuePluginsKeptTheirGlances4Fields() {
        val info = parseCpuInfo(read("quicklook")).ok()
        assertEquals("Intel(R) N100", info.name)
        assertEquals(3_400_000_000, info.maxFrequencyHz)
        assertEquals(4, parseCpu(read("cpu")).ok().logicalCores)
        assertEquals(4, parseLoad(read("load")).ok().logicalCores)
        assertEquals(8059043840, parseMemory(read("mem")).ok().totalBytes)
        parseSwap(read("memswap")).ok()
        assertTrue(parseProcessCount(read("processcount")).ok().total > 0)
        parseServerTime(read("now")).ok()
    }

    @Test
    fun wrappedListsAreRead() {
        assertEquals(listOf(0, 1, 2, 3), parseCpuCores(read("percpu")).ok().map { it.index })
        assertEquals(3, parseFileSystems(read("fs")).ok().size)
        val sensors = parseSensors(read("sensors")).ok()
        assertEquals(5, sensors.size)
        assertTrue(sensors.all { it.kind == SensorKind.CpuTemperature })
        assertEquals(105f, sensors.first { it.label == "Package id 0" }.warning)
        assertNull(sensors.first { it.label == "acpitz 0" }.warning)
        assertEquals("Intel GPU", parseGpus(read("gpu")).ok().single().name)
    }

    @Test
    fun diskIoAndNetwork() {
        val disks = parseV5DiskIo(read("diskio")).ok()
        assertEquals(31, disks.size)
        assertTrue(disks.any { it.diskName == "nvme0n1" })
        val network = parseV5Network(read("network")).ok()
        assertEquals(listOf("lo", "eth0"), network.map { it.name })
        assertEquals(10_000_000_000, network.last().speedBitsPerSec)
        assertTrue(network.last().totalRxBytes > 0)
    }

    @Test
    fun containersHaveAStartTimeAndHealth() {
        val containers = parseV5Containers(read("containers")).ok()
        assertEquals(23, containers.size)
        assertTrue(containers.all { it.status == ContainerStatus.Running })
        assertTrue(containers.all { it.memoryUsageBytes != null && it.cpuPercent != null })
        // Glances 5 sends `started_at` instead of a formatted uptime.
        assertTrue(containers.all { it.uptimeText == null })
        assertEquals(1796518962, containers.first().startedAtEpochSeconds)
        // Every container started before the capture (`now`: 2026-12-07T07:13:40Z).
        assertTrue(containers.all { it.startedAtEpochSeconds!! in 1_700_000_000..1_796_627_620 })
        assertEquals(18, containers.count { it.health == ContainerHealth.Healthy })
        assertEquals(5, containers.count { it.health == null })
    }

    @Test
    fun processesAndProgramsReuseTheGlances4Parsers() {
        val processes = parseV4Processes(read("processlist")).ok()
        assertEquals(60, processes.size)
        assertTrue(processes.all { it.memoryRssBytes != null })
        assertEquals(25, parsePrograms(read("programlist")).ok().size)
    }

    @Test
    fun pluginsAndAlerts() {
        assertTrue("alert" in parseV5Plugins(read("pluginslist")).ok())
        val alerts = parseV5Alerts(read("alert")).ok()
        assertTrue(alerts.isNotEmpty())
        assertTrue(alerts.any { it.type == "CPU" } && alerts.any { it.type.startsWith("SENSORS ") })
        assertTrue(alerts.all { it.endEpochSeconds == null || it.endEpochSeconds!! >= it.beginEpochSeconds })
        // One metric is in at most one active alert at a time.
        val active = alerts.filter { it.isActive }.map { it.type }
        assertEquals(active.distinct(), active)
    }

    @Test
    fun cpuHistoryIsOneSeriesAlignedWithAscendingTimestamps() {
        val history = parseV5History(read("history-cpu-total")).ok()

        assertEquals(60, history.timestampsEpochSeconds.size)
        assertEquals(history.timestampsEpochSeconds.sorted(), history.timestampsEpochSeconds)
        val total = history.series.getValue("total").getValue(null)
        assertEquals(60, total.size)
        assertTrue(total.all { it != null && it in 0f..100f })
    }

    @Test
    fun cpuFieldsFetchedApartCombine() {
        val history = combineHistories(
            listOf(parseV5History(read("history-cpu-total")).ok(), parseV5History(read("history-cpu-user")).ok()),
        )

        assertEquals(setOf("total", "user"), history.series.keys)
        assertEquals(60, history.timestampsEpochSeconds.size)
        assertTrue(history.series.values.all { items -> items.values.all { it.size == 60 } })
    }

    @Test
    fun networkHistoryIsPerInterface() {
        val received = parseV5History(read("history-network-bytes_recv")).ok()
        val sent = parseV5History(read("history-network-bytes_sent")).ok()

        assertEquals(setOf("lo", "eth0"), received.series.getValue("bytes_recv").keys)
        assertEquals(setOf("lo", "eth0"), sent.series.getValue("bytes_sent").keys)
        assertEquals(30, received.series.getValue("bytes_recv").getValue("eth0").size)
        assertTrue(received.series.getValue("bytes_recv").getValue("eth0").all { it != null && it >= 0f })
    }

    @Test
    fun sensorsKeepNoHistory() {
        assertEquals(MetricHistory.Empty, parseV5History(read("history-sensors")).ok())
    }
}
