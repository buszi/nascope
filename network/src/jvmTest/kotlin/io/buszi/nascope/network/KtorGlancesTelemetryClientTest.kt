package io.buszi.nascope.network

import com.github.michaelbull.result.getError
import com.github.michaelbull.result.getOrElse
import io.buszi.nascope.domain.model.connection.ConnectionFailure
import io.buszi.nascope.domain.model.connection.GlancesApiVersion
import io.buszi.nascope.domain.model.connection.ServerAddress
import io.buszi.nascope.domain.model.connection.ServerConnection
import io.buszi.nascope.domain.model.connection.ServerCredentials
import io.buszi.nascope.domain.model.connection.ServerProtocol
import io.buszi.nascope.domain.model.telemetry.AlertState
import io.buszi.nascope.domain.model.telemetry.GpuUsage
import io.buszi.nascope.domain.model.telemetry.MetricHistory
import io.buszi.nascope.domain.model.telemetry.ServerLevel
import io.buszi.nascope.domain.model.telemetry.TelemetryFailure
import io.buszi.nascope.network.telemetry.Fixtures
import io.buszi.nascope.network.telemetry.assertInvalid
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.net.ConnectException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class KtorGlancesTelemetryClientTest {

    private class Call(
        val plugin: String,
        val fixture: String,
        val invoke: suspend (GlancesTelemetryClient, ServerConnection) -> com.github.michaelbull.result.Result<*, TelemetryFailure>,
    )

    private val calls = listOf(
        Call("pluginslist", "pluginslist") { c, s -> c.fetchPlugins(s) },
        Call("system", "system") { c, s -> c.fetchSystem(s) },
        Call("uptime", "uptime") { c, s -> c.fetchUptime(s) },
        Call("load", "load") { c, s -> c.fetchLoad(s) },
        Call("cpu", "cpu") { c, s -> c.fetchCpu(s) },
        Call("percpu", "percpu") { c, s -> c.fetchCpuCores(s) },
        Call("quicklook", "quicklook") { c, s -> c.fetchCpuInfo(s) },
        Call("mem", "mem") { c, s -> c.fetchMemory(s) },
        Call("memswap", "memswap") { c, s -> c.fetchSwap(s) },
        Call("fs", "fs") { c, s -> c.fetchFileSystems(s) },
        Call("diskio", "diskio") { c, s -> c.fetchDiskIo(s) },
        Call("network", "network") { c, s -> c.fetchNetworkInterfaces(s) },
        Call("sensors", "sensors-synthetic") { c, s -> c.fetchSensors(s) },
        Call("containers", "containers") { c, s -> c.fetchContainers(s) },
        Call("alert", "alert") { c, s -> c.fetchAlerts(s) },
        Call("now", "now") { c, s -> c.fetchServerTime(s) },
        Call("processcount", "processcount") { c, s -> c.fetchProcessCount(s) },
        Call("processlist", "processlist") { c, s -> c.fetchProcesses(s) },
    )

    private fun versions() = listOf(
        GlancesApiVersion.V3 to "v3-docker",
        GlancesApiVersion.V4 to "v4-docker",
        GlancesApiVersion.V5 to "v5-nas",
    )

    private fun fixtureFor(dir: String, call: Call): String = when {
        call.plugin == "sensors" && dir == "v4-docker" -> "sensors-docker"
        call.plugin == "sensors" && dir == "v5-nas" -> "sensors"
        else -> call.fixture
    }

    private class Harness(handler: suspend io.ktor.client.engine.mock.MockRequestHandleScope.(HttpRequestData) -> io.ktor.client.request.HttpResponseData) {
        val requests = mutableListOf<HttpRequestData>()
        val logLines = mutableListOf<String>()
        private val httpClient = HttpClient(MockEngine { r -> requests += r; handler(r) }) { configureGlancesClient(
            object : io.ktor.client.plugins.logging.Logger {
                override fun log(message: String) { logLines += message }
            },
        ) }
        val client: GlancesTelemetryClient = KtorGlancesTelemetryClient { httpClient }
    }

    private fun connection(version: GlancesApiVersion, credentials: ServerCredentials? = null) = ServerConnection(
        ServerAddress(ServerProtocol.Http, "nas.local", 61208),
        version,
        credentials,
    )

    private fun responding(status: HttpStatusCode, body: String = "") = Harness {
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
    }

    @Test
    fun everyFunctionCallsItsPluginPathAndParsesTheFixture() = runTest {
        for ((version, dir) in versions()) for (call in calls) {
            val harness = Harness { request ->
                respond(
                    Fixtures.read(dir, fixtureFor(dir, call)),
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
            val result = call.invoke(harness.client, connection(version))
            result.getError()?.let { fail("${call.plugin} $dir failed: $it") }
            assertEquals(
                "http://nas.local:61208/api/${version.pathSegment}/${call.plugin}",
                harness.requests.single().url.toString(),
            )
        }
    }

    @Test
    fun basicAuthIsSentOnlyWithCredentials() = runTest {
        val anonymous = responding(HttpStatusCode.OK, Fixtures.read("v4-docker", "load"))
        anonymous.client.fetchLoad(connection(GlancesApiVersion.V4))
        assertNull(anonymous.requests.single().headers[HttpHeaders.Authorization])

        val authed = responding(HttpStatusCode.OK, Fixtures.read("v4-docker", "load"))
        authed.client.fetchLoad(connection(GlancesApiVersion.V4, ServerCredentials("glances", "secret")))
        // base64("glances:secret")
        assertEquals("Basic Z2xhbmNlczpzZWNyZXQ=", authed.requests.single().headers[HttpHeaders.Authorization])
        assertTrue(authed.logLines.none { "secret" in it || "Z2xhbmNlczpzZWNyZXQ" in it })
    }

    @Test
    fun unauthorizedMapsToConnectionUnauthorized() = runTest {
        val result = responding(HttpStatusCode.Unauthorized).client.fetchCpu(connection(GlancesApiVersion.V4))
        assertEquals(TelemetryFailure.Connection(ConnectionFailure.Unauthorized), result.getError())
    }

    @Test
    fun badRequestMapsToPluginUnavailable() = runTest {
        for ((version, _) in versions()) {
            val result = responding(HttpStatusCode.BadRequest).client.fetchSensors(connection(version))
            assertEquals(TelemetryFailure.PluginUnavailable, result.getError())
        }
    }

    @Test
    fun glances5HostHeaderRefusalIsAConnectionFailureNotAMissingPlugin() = runTest {
        val result = responding(HttpStatusCode.BadRequest, "Invalid host header")
            .client.fetchCpu(connection(GlancesApiVersion.V5))
        assertEquals(TelemetryFailure.Connection(ConnectionFailure.HostNotAllowed), result.getError())
        val lockedOut = responding(HttpStatusCode.TooManyRequests).client.fetchCpu(connection(GlancesApiVersion.V5))
        assertEquals(TelemetryFailure.Connection(ConnectionFailure.TooManyRequests), lockedOut.getError())
    }

    @Test
    fun notFoundMapsToNotGlancesAsTheApiVersionDoesNotExist() = runTest {
        for ((version, _) in versions()) {
            val result = responding(HttpStatusCode.NotFound).client.fetchCpu(connection(version))
            assertEquals(TelemetryFailure.Connection(ConnectionFailure.NotGlances), result.getError())
        }
    }

    @Test
    fun notFoundNamingThePluginMapsToPluginUnavailableOnGlances5() = runTest {
        val missing = responding(HttpStatusCode.NotFound, """{"detail":"Plugin 'raid' not found"}""")
            .client.fetchSensors(connection(GlancesApiVersion.V5))
        assertEquals(TelemetryFailure.PluginUnavailable, missing.getError())
        val wrongPath = responding(HttpStatusCode.NotFound, """{"detail":"Not Found"}""")
            .client.fetchSensors(connection(GlancesApiVersion.V5))
        assertEquals(TelemetryFailure.Connection(ConnectionFailure.NotGlances), wrongPath.getError())
    }

    @Test
    fun pluginsOfGlances5IncludeTheAlertRouteItNoLongerLists() = runTest {
        val plugins = responding(HttpStatusCode.OK, Fixtures.read("v5-nas", "pluginslist"))
            .client.fetchPlugins(connection(GlancesApiVersion.V5)).getOrElse { fail("$it") }
        assertTrue("alert" in plugins && "cpu" in plugins && "programlist" in plugins)
        val v4 = responding(HttpStatusCode.OK, """["cpu"]""")
            .client.fetchPlugins(connection(GlancesApiVersion.V4)).getOrElse { fail("$it") }
        assertEquals(setOf("cpu"), v4)
    }

    @Test
    fun pluginsAreTheNamesInTheArray() = runTest {
        for ((version, dir) in versions() + (GlancesApiVersion.V4 to "v4-nas")) {
            val plugins = responding(HttpStatusCode.OK, Fixtures.read(dir, "pluginslist"))
                .client.fetchPlugins(connection(version)).getOrElse { fail("$dir: $it") }
            assertTrue("cpu" in plugins && "processlist" in plugins && "gpu" in plugins, dir)
        }
    }

    @Test
    fun pluginsSkipNonStringAndBlankElementsAndAnEmptyArrayIsAnEmptySet() = runTest {
        val skipped = responding(HttpStatusCode.OK, """["cpu", 3, null, "", "mem", {"a": 1}, "cpu"]""")
            .client.fetchPlugins(connection(GlancesApiVersion.V4)).getOrElse { fail("$it") }
        assertEquals(setOf("cpu", "mem"), skipped)
        val none = responding(HttpStatusCode.OK, "[]").client.fetchPlugins(connection(GlancesApiVersion.V4))
            .getOrElse { fail("$it") }
        assertTrue(none.isEmpty())
    }

    @Test
    fun pluginsRejectABodyThatIsNotAnArray() = runTest {
        for (body in listOf("""{"cpu": true}""", "not json", "")) {
            responding(HttpStatusCode.OK, body).client.fetchPlugins(connection(GlancesApiVersion.V3)).assertInvalid()
        }
    }

    @Test
    fun pluginsNotFoundMapsToNotGlancesAndUnauthorizedToUnauthorized() = runTest {
        assertEquals(
            TelemetryFailure.Connection(ConnectionFailure.NotGlances),
            responding(HttpStatusCode.NotFound).client.fetchPlugins(connection(GlancesApiVersion.V3)).getError(),
        )
        assertEquals(
            TelemetryFailure.Connection(ConnectionFailure.Unauthorized),
            responding(HttpStatusCode.Unauthorized).client.fetchPlugins(connection(GlancesApiVersion.V4)).getError(),
        )
    }

    private fun alertsOf(body: String) =
        responding(HttpStatusCode.OK, body).let { kotlinx.coroutines.runBlocking { it.client.fetchAlerts(connection(GlancesApiVersion.V4)) } }
            .getOrElse { fail("$it") }

    @Test
    fun alertsParseTheNasPayloadWithTwoActiveWarnings() {
        val alerts = alertsOf(Fixtures.read("v4-nas", "alert"))
        assertEquals(listOf("MEMSWAP", "MEM"), alerts.map { it.type })
        assertTrue(alerts.all { it.isActive && it.state == AlertState.Warning })
        val first = alerts.first()
        assertEquals(1794475982L, first.beginEpochSeconds)
        assertEquals("High swap (paging) usage", first.message)
        assertEquals(emptyList(), first.topProcesses)
        assertEquals(72.79, first.min!!, 0.01)
    }

    @Test
    fun alertsParseEndedUnknownAndIncompleteEntries() {
        val alerts = alertsOf(
            """[
              {"begin": 10, "end": 20, "state": "CRITICAL", "type": "CPU_USER", "top": ["ffmpeg", 5, null], "global_msg": ""},
              {"begin": 30, "end": -1, "state": "SOMETHING", "type": "NEW_METRIC"},
              {"begin": 40, "state": "WARNING"},
              {"state": "WARNING", "type": "LOAD"},
              "junk"
            ]""",
        )
        assertEquals(2, alerts.size)
        assertEquals(20L, alerts[0].endEpochSeconds)
        assertEquals(AlertState.Critical, alerts[0].state)
        assertEquals(listOf("ffmpeg"), alerts[0].topProcesses)
        assertEquals(null, alerts[0].message)
        assertEquals(AlertState.Unknown, alerts[1].state)
        assertEquals(null, alerts[1].endEpochSeconds)
        assertEquals("NEW_METRIC", alerts[1].type)
    }

    @Test
    fun alertsAnEmptyListIsNoAlerts() {
        assertEquals(emptyList(), alertsOf("[]"))
    }

    @Test
    fun alertsAnObjectIsInvalid() = runTest {
        responding(HttpStatusCode.OK, "{}").client.fetchAlerts(connection(GlancesApiVersion.V4)).assertInvalid()
    }

    private fun disksOf(version: GlancesApiVersion, dir: String) = kotlinx.coroutines.runBlocking {
        responding(HttpStatusCode.OK, Fixtures.read(dir, "diskio")).client.fetchDiskIo(connection(version))
    }.getOrElse { fail("$it") }

    @Test
    fun diskIoV4CarriesIopsAndLatency() {
        val nvme = disksOf(GlancesApiVersion.V4, "v4-nas").first { it.diskName == "nvme0n1" }
        assertEquals(73_470L, nvme.readBytesPerSec)
        assertEquals(5L, nvme.readIops)
        assertEquals(3L, nvme.writeIops)
        assertEquals(2L, nvme.readLatencyMs)
        assertEquals(1L, nvme.writeLatencyMs)
    }

    @Test
    fun diskIoV3DerivesIopsFromTheCountsAndHasNoLatency() {
        val body = """[{"time_since_update": 2.0, "disk_name": "sda", "read_count": 10, "write_count": 7, "read_bytes": 4096, "write_bytes": 0}]"""
        val disk = responding(HttpStatusCode.OK, body).let {
            kotlinx.coroutines.runBlocking { it.client.fetchDiskIo(connection(GlancesApiVersion.V3)) }
        }.getOrElse { fail("$it") }.single()
        assertEquals(5L, disk.readIops)
        assertEquals(3L, disk.writeIops)
        assertEquals(null, disk.readLatencyMs)
        assertEquals(2048L, disk.readBytesPerSec)
        // The real v3 NAS capture parses too, without latency.
        assertTrue(disksOf(GlancesApiVersion.V3, "v3-nas").all { it.readLatencyMs == null && it.readIops != null })
    }

    @Test
    fun diskIoV4WithoutTheExtraFieldsLeavesThemNull() {
        val body = """[{"disk_name": "sda", "read_bytes_rate_per_sec": 5.0, "write_bytes_rate_per_sec": 6.0}]"""
        val disk = kotlinx.coroutines.runBlocking {
            responding(HttpStatusCode.OK, body).client.fetchDiskIo(connection(GlancesApiVersion.V4))
        }.getOrElse { fail("$it") }.single()
        assertEquals(null, disk.readIops)
        assertEquals(null, disk.writeLatencyMs)
    }

    private fun programsOf(body: String) = kotlinx.coroutines.runBlocking {
        responding(HttpStatusCode.OK, body).client.fetchPrograms(connection(GlancesApiVersion.V4))
    }.getOrElse { fail("$it") }

    @Test
    fun programsParseTheNasPayloadWithGroupedWorkers() {
        val programs = programsOf(Fixtures.read("v4-nas", "programlist"))
        val postgres = programs.first { it.name == "postgres" }
        assertEquals(32, postgres.processCount)
        assertTrue(postgres.memoryRssBytes!! > 0)
        assertTrue(postgres.threads!! >= 32)
        // Glances sends "_" for the user when the workers run as several users; that is no user.
        assertTrue(programs.none { it.user == "_" })
        assertTrue(programs.all { it.processCount >= 1 })
    }

    @Test
    fun programsWithMissingOptionalFieldsGetDefaultsAndNamelessOnesAreSkipped() {
        val programs = programsOf("""[{"name": "a"}, {"nprocs": 3}, {"name": ""}, {"name": "b", "nprocs": 2, "cpu_percent": 1.5}]""")
        assertEquals(listOf("a", "b"), programs.map { it.name })
        assertEquals(1, programs[0].processCount)
        assertEquals(0f, programs[0].cpuPercent)
        assertEquals(null, programs[0].memoryRssBytes)
        assertEquals(null, programs[0].user)
        assertEquals(1.5f, programs[1].cpuPercent)
        assertEquals(emptyList(), programsOf("[]"))
    }

    @Test
    fun programsAreUnavailableWhereThePluginIsUnknown() = runTest {
        assertEquals(
            TelemetryFailure.PluginUnavailable,
            responding(HttpStatusCode.BadRequest).client.fetchPrograms(connection(GlancesApiVersion.V3)).getError(),
        )
    }

    @Test
    fun serverTimeIsReadFromTheIsoField() = runTest {
        val time = responding(HttpStatusCode.OK, Fixtures.read("v4-nas", "now"))
            .client.fetchServerTime(connection(GlancesApiVersion.V4)).getOrElse { fail("$it") }
        assertEquals(1794511447L, time.epochSeconds) // 2026-11-12T19:24:07Z of the capture
        responding(HttpStatusCode.OK, """{"iso": "nope"}""").client.fetchServerTime(connection(GlancesApiVersion.V4)).assertInvalid()
        responding(HttpStatusCode.OK, """{"custom": "x"}""").client.fetchServerTime(connection(GlancesApiVersion.V4)).assertInvalid()
    }

    @Test
    fun gpuParsesWhatAnIntegratedGpuReportsAndLeavesTheRestNull() = runTest {
        val body = """[{"key": "gpu_id", "gpu_id": "intel0", "name": "Intel GPU", "mem": null, "proc": 12.5,""" +
            """ "temperature": null, "fan_speed": null}]"""
        for ((version, _) in versions()) {
            val gpus = responding(HttpStatusCode.OK, body).client.fetchGpus(connection(version)).getOrElse { fail("$it") }

            assertEquals(
                listOf(GpuUsage("intel0", "Intel GPU", 12.5f, null, null, null)),
                gpus,
            )
        }
    }

    @Test
    fun gpuParsesADiscreteGpuAndFallsBackToTheIdWithoutAName() = runTest {
        val body = """[{"gpu_id": "nvidia0", "name": "RTX 3060", "mem": 40.0, "proc": 7, "temperature": 51, "fan_speed": 30},""" +
            """ {"gpu_id": "amd1", "proc": 1}, {"name": ""}, 5]"""
        val gpus = responding(HttpStatusCode.OK, body).client.fetchGpus(connection(GlancesApiVersion.V4))
            .getOrElse { fail("$it") }

        assertEquals(
            listOf(
                GpuUsage("nvidia0", "RTX 3060", 7f, 40f, 51f, 30f),
                GpuUsage("amd1", "amd1", 1f, null, null, null),
            ),
            gpus,
        )
    }

    @Test
    fun gpuIsAnEmptyListWhenTheHostHasNoGpu() = runTest {
        for (body in listOf("[]", "{}")) {
            val gpus = responding(HttpStatusCode.OK, body).client.fetchGpus(connection(GlancesApiVersion.V4))
                .getOrElse { fail("$it") }
            assertEquals(emptyList(), gpus)
        }
    }

    @Test
    fun gpuIsUnavailableWhenTheHostDoesNotKnowThePlugin() = runTest {
        val result = responding(HttpStatusCode.BadRequest).client.fetchGpus(connection(GlancesApiVersion.V4))

        assertEquals(TelemetryFailure.PluginUnavailable, result.getError())
    }

    @Test
    fun otherStatusesMapToUnexpected() = runTest {
        val result = responding(HttpStatusCode.InternalServerError).client.fetchCpu(connection(GlancesApiVersion.V4))
        assertEquals(TelemetryFailure.Connection(ConnectionFailure.Unexpected("HTTP 500")), result.getError())
    }

    @Test
    fun unreadableBodyIsInvalidResponse() = runTest {
        val result = responding(HttpStatusCode.OK, "<html>nope</html>").client.fetchCpu(connection(GlancesApiVersion.V4))
        assertIs<TelemetryFailure.InvalidResponse>(result.getError())
    }

    @Test
    fun transportFailuresAreMapped() = runTest {
        suspend fun failureOf(error: Throwable): TelemetryFailure? =
            Harness { throw error }.client.fetchCpu(connection(GlancesApiVersion.V4)).getError()

        assertEquals(
            TelemetryFailure.Connection(ConnectionFailure.UnknownHost),
            failureOf(UnknownHostException("nas.local")),
        )
        assertEquals(
            TelemetryFailure.Connection(ConnectionFailure.ConnectionRefused),
            failureOf(ConnectException("refused")),
        )
        assertEquals(
            TelemetryFailure.Connection(ConnectionFailure.TlsError),
            failureOf(SSLHandshakeException("bad cert")),
        )
        assertIs<TelemetryFailure.Connection>(failureOf(IllegalStateException("boom")))
    }

    @Test
    fun cancellationPropagates() = runTest {
        assertFailsWith<CancellationException> {
            Harness { throw CancellationException("cancelled") }.client.fetchCpu(connection(GlancesApiVersion.V4))
        }
    }

    @Test
    fun glances5LevelsAreReadFromTheNasPayloadsAndNeverOnOlderVersions() = runTest {
        val harness = Harness { request ->
            val plugin = request.url.encodedPath.substringAfterLast('/')
            respond(Fixtures.read("v5-nas", plugin), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val v5 = connection(GlancesApiVersion.V5)
        assertEquals(ServerLevel.Ok, harness.client.fetchCpu(v5).getOrElse { fail("$it") }.totalLevel)
        assertEquals(ServerLevel.Careful, harness.client.fetchMemory(v5).getOrElse { fail("$it") }.level)
        assertEquals(ServerLevel.Ok, harness.client.fetchSwap(v5).getOrElse { fail("$it") }.level)
        val load = harness.client.fetchLoad(v5).getOrElse { fail("$it") }
        assertEquals(ServerLevel.Ok to ServerLevel.Ok, load.min5Level to load.min15Level)
        assertEquals(
            listOf(ServerLevel.Careful),
            harness.client.fetchFileSystems(v5).getOrElse { fail("$it") }.map { it.level }.distinct(),
        )
        assertEquals(
            ServerLevel.Ok,
            harness.client.fetchNetworkInterfaces(v5).getOrElse { fail("$it") }.single { it.name == "eth0" }.level,
        )
        val sensors = harness.client.fetchSensors(v5).getOrElse { fail("$it") }.associate { it.label to it.level }
        assertEquals(ServerLevel.Careful, sensors["Core (mean)"])
        assertEquals(ServerLevel.Ok, sensors["Composite"])
        val gpu = harness.client.fetchGpus(v5).getOrElse { fail("$it") }.single()
        assertEquals(
            listOf(ServerLevel.Ok, ServerLevel.Ok, null),
            listOf(gpu.utilizationLevel, gpu.memoryLevel, gpu.temperatureLevel),
        )

        // The same payloads asked as Glances 4: the shared parsers ignore `_levels`.
        val v4 = connection(GlancesApiVersion.V4)
        assertNull(harness.client.fetchMemory(v4).getOrElse { fail("$it") }.level)
        assertNull(harness.client.fetchCpu(v4).getOrElse { fail("$it") }.totalLevel)
        assertTrue(harness.client.fetchFileSystems(v4).getOrElse { fail("$it") }.all { it.level == null })
        assertTrue(harness.client.fetchSensors(v4).getOrElse { fail("$it") }.all { it.level == null })
    }

    @Test
    fun requestTimeoutIsMappedNotPropagated() = runTest {
        val result = Harness { throw HttpRequestTimeoutException("url", 5_000) }.client.fetchCpu(connection(GlancesApiVersion.V4))
        assertEquals(TelemetryFailure.Connection(ConnectionFailure.Timeout), result.getError())
    }

    @Test
    fun historyAsksOneRequestPerFieldAndCombinesThem() = runTest {
        val harness = Harness { request ->
            val fixture = when (request.url.parameters["field"]) {
                "total" -> "history-cpu-total"
                else -> "history-cpu-user"
            }
            respond(Fixtures.read("v5-nas", fixture), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }

        val history = harness.client.fetchHistory(connection(GlancesApiVersion.V5), "cpu", listOf("total", "user"), points = 60)
            .getOrElse { fail("$it") }

        assertEquals(
            listOf(
                "http://nas.local:61208/api/5/cpu/history?nb=60&field=total",
                "http://nas.local:61208/api/5/cpu/history?nb=60&field=user",
            ),
            harness.requests.map { it.url.toString() },
        )
        assertEquals(setOf("total", "user"), history.series.keys)
        assertEquals(60, history.timestampsEpochSeconds.size)
    }

    @Test
    fun historyOfOneItemSendsTheItemEncoded() = runTest {
        val harness = responding(HttpStatusCode.OK, Fixtures.read("v5-nas", "history-network-bytes_recv"))

        harness.client.fetchHistory(connection(GlancesApiVersion.V5), "network", listOf("bytes_recv"), "br 0&x", 30)

        val url = harness.requests.single().url
        assertEquals("/api/5/network/history", url.encodedPath)
        assertEquals("br 0&x", url.parameters["item"])
        assertEquals("bytes_recv", url.parameters["field"])
        assertEquals("30", url.parameters["nb"])
    }

    @Test
    fun historyIsUnavailableWithoutARequestBeforeGlances5() = runTest {
        for (version in listOf(GlancesApiVersion.V3, GlancesApiVersion.V4)) {
            val harness = responding(HttpStatusCode.OK, Fixtures.read("v5-nas", "history-cpu-total"))

            val result = harness.client.fetchHistory(connection(version), "cpu", listOf("total"), points = 10)

            assertEquals(TelemetryFailure.PluginUnavailable, result.getError())
            assertTrue(harness.requests.isEmpty())
        }
    }

    @Test
    fun historyMissingForAFieldItemOrPluginIsUnavailable() = runTest {
        val bodies = listOf(
            Fixtures.read("v5-nas", "history-cpu-unknown-field"),
            Fixtures.read("v5-nas", "history-network-unknown-item"),
            Fixtures.read("v5-nas", "history-sensors-item"),
            """{"detail":"Plugin 'nope' not found"}""",
        )
        for (body in bodies) {
            val result = responding(HttpStatusCode.NotFound, body)
                .client.fetchHistory(connection(GlancesApiVersion.V5), "cpu", listOf("total"), points = 10)
            assertEquals(TelemetryFailure.PluginUnavailable, result.getError(), body)
        }
        val wrongPath = responding(HttpStatusCode.NotFound, """{"detail":"Not Found"}""")
            .client.fetchHistory(connection(GlancesApiVersion.V5), "cpu", listOf("total"), points = 10)
        assertEquals(TelemetryFailure.Connection(ConnectionFailure.NotGlances), wrongPath.getError())
    }

    @Test
    fun historyStopsAtTheFirstFailedField() = runTest {
        val harness = Harness { respond("", HttpStatusCode.Unauthorized) }

        val result = harness.client.fetchHistory(connection(GlancesApiVersion.V5), "cpu", listOf("total", "user"), points = 10)

        assertEquals(TelemetryFailure.Connection(ConnectionFailure.Unauthorized), result.getError())
        assertEquals(1, harness.requests.size)
    }

    @Test
    fun historyOfAPluginWithoutHistoryIsEmpty() = runTest {
        val history = responding(HttpStatusCode.OK, Fixtures.read("v5-nas", "history-sensors"))
            .client.fetchHistory(connection(GlancesApiVersion.V5), "sensors", listOf("value"), points = 10)
            .getOrElse { fail("$it") }

        assertEquals(MetricHistory.Empty, history)
    }
}
