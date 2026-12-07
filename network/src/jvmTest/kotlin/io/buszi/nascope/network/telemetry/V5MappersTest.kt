package io.buszi.nascope.network.telemetry

import io.buszi.nascope.domain.model.telemetry.AlertState
import io.buszi.nascope.domain.model.telemetry.ContainerHealth
import io.buszi.nascope.domain.model.telemetry.ContainerStatus
import io.buszi.nascope.network.telemetry.v5.parseV5Alerts
import io.buszi.nascope.network.telemetry.v5.parseV5Containers
import io.buszi.nascope.network.telemetry.v5.parseV5DiskIo
import io.buszi.nascope.network.telemetry.v5.parseV5Network
import io.buszi.nascope.network.telemetry.v5.parseV5Plugins
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class V5MappersTest {

    @Test
    fun listsAreReadFromTheDataWrapper() {
        val cores = parseCpuCores("""{"data":[{"cpu_number":0,"total":14.5}],"_key":"cpu_number"}""").ok()
        assertEquals(14.5f, cores.single().totalPercent)
        parseCpuCores("""{"_key":"cpu_number"}""").assertInvalid()
        parseCpuCores("""{"data":{}}""").assertInvalid()
    }

    @Test
    fun uptimeIsReadFromSeconds() {
        assertEquals(1_687_430.seconds, parseUptime("""{"seconds":1687430,"time_since_update":2.0}""").ok())
        parseUptime("""{"seconds":-1}""").assertInvalid()
        parseUptime("""{"time_since_update":2.0}""").assertInvalid()
    }

    @Test
    fun pluginsAlwaysIncludeTheAlertRoute() {
        assertEquals(setOf("cpu", "mem", "alert"), parseV5Plugins("""["cpu","mem"]""").ok())
    }

    @Test
    fun containersReadStartedAtAndHealth() {
        val containers = parseV5Containers(
            """{"data":[""" +
                """{"id":"1","name":"a","status":"healthy","image":["img:1"],"engine":"docker","cpu_percent":1.5,""" +
                """"memory_usage":100,"memory_limit":1000,"started_at":1796518962,"created":"2026-12-06T01:02:37Z"},""" +
                """{"id":"2","name":"b","status":"unhealthy","started_at":1796518962.75},""" +
                """{"id":"3","name":"c","status":"starting"},""" +
                """{"id":"4","name":"d","status":"running","started_at":null},""" +
                """{"id":"5","name":"e","status":"exited","started_at":-62135596800},""" +
                """{"name":"noid"}]}""",
        ).ok()
        assertEquals(listOf("a", "b", "c", "d", "e"), containers.map { it.name })
        assertEquals(
            listOf(ContainerHealth.Healthy, ContainerHealth.Unhealthy, ContainerHealth.Starting, null, null),
            containers.map { it.health },
        )
        assertEquals(
            listOf(ContainerStatus.Running, ContainerStatus.Running, ContainerStatus.Running, ContainerStatus.Running, ContainerStatus.Exited),
            containers.map { it.status },
        )
        // A fraction is cut; a missing or pre-epoch `started_at` (Docker's "never started") is no start time.
        assertEquals(listOf(1796518962L, 1796518962L, null, null, null), containers.map { it.startedAtEpochSeconds })
        assertTrue(containers.all { it.uptimeText == null })
        val first = containers.first()
        assertEquals("img:1", first.image)
        assertEquals(1.5f, first.cpuPercent)
        assertEquals(1000, first.memoryLimitBytes)
        parseV5Containers("{}").assertInvalid()
    }

    @Test
    fun diskIoPlainFieldsAreRates() {
        val disk = parseV5DiskIo(
            """{"data":[{"disk_name":"sda","read_bytes":110405.1,"write_bytes":0.0,"read_count":6.5,"write_count":0.0,""" +
                """"read_bytes_cumul":3529915584000,"read_latency":2,"write_latency":0},{"read_bytes":1}]}""",
        ).ok().single()
        assertEquals(110405, disk.readBytesPerSec)
        assertEquals(0, disk.writeBytesPerSec)
        assertEquals(6, disk.readIops)
        assertEquals(2, disk.readLatencyMs)
    }

    @Test
    fun networkSpeedIsConvertedFromBytesToBits() {
        val interfaces = parseV5Network(
            """{"data":[{"interface_name":"eth0","bytes_recv":630.98,"bytes_sent":529.5,"bytes_recv_cumul":34108571,""" +
                """"bytes_sent_cumul":1465172,"bytes_speed_rate_per_sec":1250000000.0,"is_up":true},""" +
                """{"interface_name":"lo","bytes_speed_rate_per_sec":0.0}]}""",
        ).ok()
        val eth0 = interfaces.first()
        assertEquals(10_000_000_000, eth0.speedBitsPerSec)
        assertEquals(630, eth0.rxBytesPerSec)
        assertEquals(529, eth0.txBytesPerSec)
        assertEquals(34108571, eth0.totalRxBytes)
        assertEquals(true, eth0.isUp)
        assertNull(interfaces.last().speedBitsPerSec)
    }

    @Test
    fun alertEventsBetweenOkMakeOneEndedAlertAtItsWorstLevel() {
        val alert = parseV5Alerts(
            events(
                event("02:00:39", "cpu", "total", "warning", top = """["ffmpeg"]"""),
                event("02:01:19", "cpu", "total", "critical", top = """["ffmpeg","python3"]"""),
                event("02:01:39", "cpu", "total", "warning"),
                event("02:03:30", "cpu", "total", "ok"),
            ),
        ).ok().single()
        assertEquals("CPU", alert.type)
        assertEquals(AlertState.Critical, alert.state)
        assertEquals(epoch("02:00:39"), alert.beginEpochSeconds)
        assertEquals(epoch("02:03:30"), alert.endEpochSeconds)
        assertEquals(listOf("ffmpeg", "python3"), alert.topProcesses)
        assertNull(alert.message)
        assertNull(alert.avg)
    }

    @Test
    fun alertsArePairedPerMetricAndAnOpenOneIsActive() {
        val alerts = parseV5Alerts(
            events(
                event("02:13:28", "sensors", "value", "warning", key = "Package id 0"),
                event("02:13:28", "sensors", "value", "warning", key = "Core (mean)"),
                event("02:18:00", "load", "min5", "careful"),
                event("02:20:00", "sensors", "value", "ok", key = "Core (mean)"),
                event("02:21:00", "load", "min5", "ok"),
                event("02:22:00", "load", "min5", "warning"),
            ),
        ).ok()
        assertEquals(
            listOf("SENSORS Core (mean)", "LOAD 5M", "SENSORS Package id 0", "LOAD 5M"),
            alerts.map { it.type },
        )
        assertEquals(listOf(false, false, true, true), alerts.map { it.isActive })
        assertEquals(AlertState.Careful, alerts[1].state)
        assertEquals(epoch("02:22:00"), alerts.last().beginEpochSeconds)
    }

    @Test
    fun alertLogWithoutItsStartSkipsTheLeadingOkAndToleratesBrokenEvents() {
        val alerts = parseV5Alerts(
            events(
                event("01:00:00", "mem", "percent", "ok"),
                """{"ts":"not a time","plugin":"mem","field":"percent","level":"warning"}""",
                """{"ts":"2026-12-06T01:30:00+00:00","field":"percent","level":"warning"}""",
                event("02:00:00", "mem", "percent", "warning"),
                event("02:05:00", "memswap", "percent", "loud"),
            ),
        ).ok()
        assertEquals(listOf("MEM", "MEMSWAP"), alerts.map { it.type })
        assertEquals(epoch("02:00:00"), alerts.first().beginEpochSeconds)
        assertEquals(AlertState.Unknown, alerts.last().state)
        assertTrue(alerts.all { it.isActive })
        assertEquals(emptyList(), parseV5Alerts("[]").ok())
        parseV5Alerts("{}").assertInvalid()
    }

    private fun events(vararg events: String) = events.joinToString(prefix = "[", postfix = "]")

    private fun event(time: String, plugin: String, field: String, level: String, key: String? = null, top: String = "[]") =
        """{"ts":"2026-12-06T$time.902023+00:00","plugin":"$plugin","key":${key?.let { "\"$it\"" } ?: "null"},""" +
            """"field":"$field","level":"$level","previous_level":"ok","value":1.0,"top":$top}"""

    private fun epoch(time: String) = Instant.parse("2026-12-06T${time}Z").epochSeconds
}
