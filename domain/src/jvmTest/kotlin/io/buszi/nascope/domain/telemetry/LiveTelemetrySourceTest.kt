package io.buszi.nascope.domain.telemetry

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import io.buszi.nascope.domain.connection.RefusedCredentials
import io.buszi.nascope.domain.model.connection.CertificateFingerprint
import io.buszi.nascope.domain.model.connection.ConnectionFailure
import io.buszi.nascope.domain.model.connection.GlancesApiVersion
import io.buszi.nascope.domain.model.connection.ServerAddress
import io.buszi.nascope.domain.model.connection.ServerAuth
import io.buszi.nascope.domain.model.connection.ServerConnection
import io.buszi.nascope.domain.model.connection.ServerCredentials
import io.buszi.nascope.domain.model.connection.ServerProfile
import io.buszi.nascope.domain.model.connection.ServerProfileId
import io.buszi.nascope.domain.model.connection.ServerProtocol
import io.buszi.nascope.domain.model.telemetry.LoadAverage
import io.buszi.nascope.domain.model.telemetry.MetricHistory
import io.buszi.nascope.domain.model.telemetry.TelemetryFailure
import io.buszi.nascope.network.GlancesTelemetryClient
import io.buszi.nascope.storage.SecretStore
import io.buszi.nascope.test.TestCoroutineRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.TestTimeSource

class LiveTelemetrySourceTest {

    @get:Rule
    val coroutineRule = TestCoroutineRule()

    private val client = mockk<GlancesTelemetryClient>()
    private val secretStore = mockk<SecretStore>()
    private val address = ServerAddress(ServerProtocol.Https, "nas.local", 61208)
    private val id = ServerProfileId("p1")

    private fun source(auth: ServerAuth) = LiveTelemetrySource(
        ServerProfile(id, "nas", address, GlancesApiVersion.V3, auth),
        client, secretStore, coroutineRule.dispatcher,
    )

    @Test
    fun passesAddressVersionAndStoredSecret() = runTest {
        val captured = slot<ServerConnection>()
        coEvery { secretStore.get(id) } returns "pw"
        coEvery { client.fetchLoad(capture(captured)) } returns Ok(LoadAverage(1f, 1f, 1f, 4))

        source(ServerAuth.Basic("glances")).fetchLoad()

        assertEquals(address, captured.captured.address)
        assertEquals(GlancesApiVersion.V3, captured.captured.apiVersion)
        assertEquals(ServerCredentials("glances", "pw"), captured.captured.credentials)
    }

    @Test
    fun passesTheTrustedCertificate() = runTest {
        val captured = slot<ServerConnection>()
        val fingerprint = CertificateFingerprint.parse("ab".repeat(32))!!
        coEvery { client.fetchLoad(capture(captured)) } returns Ok(LoadAverage(1f, 1f, 1f, 4))
        val source = LiveTelemetrySource(
            ServerProfile(id, "nas", address, GlancesApiVersion.V3, ServerAuth.None, trustedCertificate = fingerprint),
            client, secretStore, coroutineRule.dispatcher,
        )

        source.fetchLoad()

        assertEquals(fingerprint, captured.captured.trustedCertificate)
    }

    @Test
    fun refusedCredentialsAreNotSentAgainButANewPasswordIs() = runTest {
        val refused = RefusedCredentials(TestTimeSource())
        val source = LiveTelemetrySource(
            ServerProfile(id, "nas", address, GlancesApiVersion.V5, ServerAuth.Basic("glances")),
            client, secretStore, coroutineRule.dispatcher, refused,
        )
        coEvery { secretStore.get(id) } returnsMany listOf("old", "old", "old", "new")
        coEvery { client.fetchLoad(any()) } returns Err(TelemetryFailure.Connection(ConnectionFailure.Unauthorized))
        coEvery { client.fetchCpu(any()) } returns Err(TelemetryFailure.Connection(ConnectionFailure.Unauthorized))

        val unauthorized = Err(TelemetryFailure.Connection(ConnectionFailure.Unauthorized))
        assertEquals(unauthorized, source.fetchLoad())
        // Every other brick gets the refusal without a request (Glances 5 would lock the address out).
        assertEquals(unauthorized, source.fetchCpu())
        assertEquals(unauthorized, source.fetchLoad())
        coVerify(exactly = 1) { client.fetchLoad(any()) }
        coVerify(exactly = 0) { client.fetchCpu(any()) }

        // A new password saved goes through at once.
        source.fetchCpu()
        coVerify(exactly = 1) { client.fetchCpu(any()) }
    }

    @Test
    fun rereadsTheSecretOnEveryCall() = runTest {
        val captured = mutableListOf<ServerConnection>()
        coEvery { secretStore.get(id) } returnsMany listOf("old", "new")
        coEvery { client.fetchLoad(capture(captured)) } returns Ok(LoadAverage(1f, 1f, 1f, 4))
        val source = source(ServerAuth.Basic("glances"))

        source.fetchLoad()
        source.fetchLoad()

        assertEquals(listOf("old", "new"), captured.map { it.credentials?.password })
    }

    @Test
    fun sendsNoCredentialsWithoutAuth() = runTest {
        val captured = slot<ServerConnection>()
        coEvery { client.fetchLoad(capture(captured)) } returns Ok(LoadAverage(1f, 1f, 1f, 4))

        source(ServerAuth.None).fetchLoad()

        assertNull(captured.captured.credentials)
        coVerifyOrder(inverse = true) { secretStore.get(any()) }
    }

    @Test
    fun failsWithAMissingPasswordWithoutARequestWhenTheSecretIsGone() = runTest {
        coEvery { secretStore.get(id) } returns null

        assertEquals(
            Err(TelemetryFailure.Connection(ConnectionFailure.PasswordMissing)),
            source(ServerAuth.Basic("glances")).fetchLoad(),
        )
        coVerify(exactly = 0) { client.fetchLoad(any()) }
    }

    @Test
    fun sendsAStoredEmptyPassword() = runTest {
        val captured = slot<ServerConnection>()
        coEvery { secretStore.get(id) } returns ""
        coEvery { client.fetchLoad(capture(captured)) } returns Ok(LoadAverage(1f, 1f, 1f, 4))

        source(ServerAuth.Basic("glances")).fetchLoad()

        assertEquals(ServerCredentials("glances", ""), captured.captured.credentials)
    }

    @Test
    fun passesFailuresThrough() = runTest {
        coEvery { client.fetchSensors(any()) } returns Err(TelemetryFailure.PluginUnavailable)
        assertEquals(Err(TelemetryFailure.PluginUnavailable), source(ServerAuth.None).fetchSensors())
    }

    @Test
    fun historyPassesItsArgumentsThrough() = runTest {
        val history = MetricHistory(listOf(1.0), mapOf("bytes_recv" to mapOf("eth0" to listOf(2f))))
        coEvery { client.fetchHistory(any(), "network", listOf("bytes_recv"), "eth0", 60) } returns Ok(history)

        assertEquals(Ok(history), source(ServerAuth.None).fetchHistory("network", listOf("bytes_recv"), "eth0", 60))
    }
}
