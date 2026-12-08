package io.buszi.nascope.domain.connection.impl

import app.cash.turbine.turbineScope
import io.buszi.nascope.domain.connection.TestConnectionUseCase.Event
import io.buszi.nascope.domain.connection.TestConnectionUseCase.Step
import io.buszi.nascope.domain.model.connection.CertificateFingerprint
import io.buszi.nascope.domain.model.connection.ConnectionFailure
import io.buszi.nascope.domain.model.connection.GlancesApiVersion
import io.buszi.nascope.domain.model.connection.ServerAddress
import io.buszi.nascope.domain.model.connection.ServerCertificate
import io.buszi.nascope.domain.model.connection.ServerCredentials
import io.buszi.nascope.domain.model.connection.ServerProfileId
import io.buszi.nascope.domain.model.connection.ServerProtocol
import io.buszi.nascope.network.GlancesConnectionClient
import io.buszi.nascope.storage.SecretStore
import io.buszi.nascope.test.TestCoroutineRule
import io.buszi.nascope.test.awaitItemsUntilComplete
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifySequence
import io.mockk.mockk
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule

@OptIn(ExperimentalCoroutinesApi::class)
class TestConnectionUseCaseImplTest {

    @get:Rule
    val coroutineRule = TestCoroutineRule()

    private val client = mockk<GlancesConnectionClient>()
    private val secretStore = mockk<SecretStore>()

    private val useCase by lazy {
        TestConnectionUseCaseImpl(
            client = client,
            secretStore = secretStore,
            dispatcher = coroutineRule.dispatcher,
        )
    }

    /** Every test talks to a server older than Glances 5 unless it says otherwise. */
    @BeforeTest
    fun stubNoGlances5() {
        coEvery { client.fetchStatus(any(), GlancesApiVersion.V5, any()) } returns ConnectionFailure.NotGlances
    }

    @Test
    fun testConnectionUseCaseSucceedsForGlances5WithoutProbingOlderVersions() = runTest {
        turbineScope {
            coEvery { client.fetchStatus(address, GlancesApiVersion.V5, null) } returns null
            coEvery { client.verifyAccess(address, GlancesApiVersion.V5, null, null) } returns null

            val eventTurbine = useCase(address, credentials = null, existingProfileId = null, trustedCertificate = null).testIn(this)
            runCurrent()

            assertEquals(
                reachHostPassed + detectGlancesPassed + authenticatePassed + Event.Succeeded(GlancesApiVersion.V5),
                eventTurbine.awaitItemsUntilComplete(),
            )
            coVerifySequence {
                client.fetchStatus(address, GlancesApiVersion.V5, null)
                client.verifyAccess(address, GlancesApiVersion.V5, null, null)
            }
        }
    }

    @Test
    fun testConnectionUseCaseSucceedsForGlances4() = runTest {
        turbineScope {
            coEvery { client.fetchStatus(address, GlancesApiVersion.V4, null) } returns null
            coEvery { client.verifyAccess(address, GlancesApiVersion.V4, null, null) } returns null

            val eventTurbine = useCase(address, credentials = null, existingProfileId = null, trustedCertificate = null).testIn(this)
            runCurrent()

            assertEquals(
                reachHostPassed + detectGlancesPassed + authenticatePassed + Event.Succeeded(GlancesApiVersion.V4),
                eventTurbine.awaitItemsUntilComplete(),
            )
            coVerifySequence {
                client.fetchStatus(address, GlancesApiVersion.V5, null)
                client.fetchStatus(address, GlancesApiVersion.V4, null)
                client.verifyAccess(address, GlancesApiVersion.V4, null, null)
            }
        }
    }

    @Test
    fun testConnectionUseCaseFallsBackToGlances3() = runTest {
        turbineScope {
            coEvery { client.fetchStatus(address, GlancesApiVersion.V4, null) } returns ConnectionFailure.NotGlances
            coEvery { client.fetchStatus(address, GlancesApiVersion.V3, null) } returns null
            coEvery { client.verifyAccess(address, GlancesApiVersion.V3, null, null) } returns null

            val eventTurbine = useCase(address, credentials = null, existingProfileId = null, trustedCertificate = null).testIn(this)
            runCurrent()

            assertEquals(
                reachHostPassed + detectGlancesPassed + authenticatePassed + Event.Succeeded(GlancesApiVersion.V3),
                eventTurbine.awaitItemsUntilComplete(),
            )
            coVerifySequence {
                client.fetchStatus(address, GlancesApiVersion.V5, null)
                client.fetchStatus(address, GlancesApiVersion.V4, null)
                client.fetchStatus(address, GlancesApiVersion.V3, null)
                client.verifyAccess(address, GlancesApiVersion.V3, null, null)
            }
        }
    }

    @Test
    fun testConnectionUseCaseTreatsUnauthorizedStatusAsProtectedGlances3() = runTest {
        turbineScope {
            coEvery { client.fetchStatus(address, GlancesApiVersion.V4, null) } returns ConnectionFailure.Unauthorized
            coEvery { client.fetchStatus(address, GlancesApiVersion.V3, null) } returns ConnectionFailure.Unauthorized
            coEvery { client.verifyAccess(address, GlancesApiVersion.V3, credentials, null) } returns null

            val eventTurbine = useCase(address, credentials, existingProfileId = null, trustedCertificate = null).testIn(this)
            runCurrent()

            assertEquals(
                reachHostPassed + detectGlancesPassed + authenticatePassed + Event.Succeeded(GlancesApiVersion.V3),
                eventTurbine.awaitItemsUntilComplete(),
            )
        }
    }

    @Test
    fun testConnectionUseCaseFailsReachHostOnEveryTransportFailure() = runTest {
        turbineScope {
            transportFailures.forEach { failure ->
                coEvery { client.fetchStatus(address, GlancesApiVersion.V5, null) } returns failure

                val eventTurbine = useCase(address, credentials = null, existingProfileId = null, trustedCertificate = null).testIn(this)
                runCurrent()

                assertEquals(
                    listOf(
                        Event.StepStarted(Step.ReachHost),
                        Event.Failed(Step.ReachHost, failure),
                    ),
                    eventTurbine.awaitItemsUntilComplete(),
                )
            }
            coVerify(exactly = transportFailures.size) { client.fetchStatus(address, GlancesApiVersion.V5, null) }
            coVerify(exactly = 0) { client.fetchStatus(address, GlancesApiVersion.V4, any()) }
            coVerify(exactly = 0) { client.verifyAccess(any(), any(), any(), any()) }
        }
    }

    @Test
    fun testConnectionUseCaseTrustsTheGivenCertificateOnEveryRequest() = runTest {
        turbineScope {
            coEvery { client.fetchStatus(address, GlancesApiVersion.V4, fingerprint) } returns ConnectionFailure.NotGlances
            coEvery { client.fetchStatus(address, GlancesApiVersion.V3, fingerprint) } returns null
            coEvery { client.verifyAccess(address, GlancesApiVersion.V3, credentials, fingerprint) } returns null

            val eventTurbine = useCase(address, credentials, existingProfileId = null, fingerprint).testIn(this)
            runCurrent()

            assertEquals(Event.Succeeded(GlancesApiVersion.V3), eventTurbine.awaitItemsUntilComplete().last())
            coVerifySequence {
                client.fetchStatus(address, GlancesApiVersion.V5, fingerprint)
                client.fetchStatus(address, GlancesApiVersion.V4, fingerprint)
                client.fetchStatus(address, GlancesApiVersion.V3, fingerprint)
                client.verifyAccess(address, GlancesApiVersion.V3, credentials, fingerprint)
            }
        }
    }

    @Test
    fun testConnectionUseCaseFailsDetectGlancesWhenNeitherVersionAnswers() = runTest {
        turbineScope {
            coEvery { client.fetchStatus(address, GlancesApiVersion.V4, null) } returns ConnectionFailure.NotGlances
            coEvery { client.fetchStatus(address, GlancesApiVersion.V3, null) } returns ConnectionFailure.NotGlances

            val eventTurbine = useCase(address, credentials = null, existingProfileId = null, trustedCertificate = null).testIn(this)
            runCurrent()

            assertEquals(
                reachHostPassed + listOf(
                    Event.StepStarted(Step.DetectGlances),
                    Event.Failed(Step.DetectGlances, ConnectionFailure.NotGlances),
                ),
                eventTurbine.awaitItemsUntilComplete(),
            )
        }
    }

    @Test
    fun testConnectionUseCaseReportsTransportFailureOfTheGlances3FallbackAsDetectFailure() = runTest {
        turbineScope {
            coEvery { client.fetchStatus(address, GlancesApiVersion.V4, null) } returns ConnectionFailure.NotGlances
            coEvery { client.fetchStatus(address, GlancesApiVersion.V3, null) } returns ConnectionFailure.Timeout

            val eventTurbine = useCase(address, credentials = null, existingProfileId = null, trustedCertificate = null).testIn(this)
            runCurrent()

            assertEquals(
                reachHostPassed + listOf(
                    Event.StepStarted(Step.DetectGlances),
                    Event.Failed(Step.DetectGlances, ConnectionFailure.Timeout),
                ),
                eventTurbine.awaitItemsUntilComplete(),
            )
        }
    }

    @Test
    fun testConnectionUseCaseFailsAuthenticateWhenCredentialsAreRejected() = runTest {
        turbineScope {
            coEvery { client.fetchStatus(address, GlancesApiVersion.V4, null) } returns null
            coEvery { client.verifyAccess(address, GlancesApiVersion.V4, credentials, null) } returns
                ConnectionFailure.Unauthorized

            val eventTurbine = useCase(address, credentials, existingProfileId = null, trustedCertificate = null).testIn(this)
            runCurrent()

            assertEquals(
                reachHostPassed + detectGlancesPassed + listOf(
                    Event.StepStarted(Step.Authenticate),
                    Event.Failed(Step.Authenticate, ConnectionFailure.Unauthorized),
                ),
                eventTurbine.awaitItemsUntilComplete(),
            )
        }
    }

    @Test
    fun testConnectionUseCaseUsesTypedPasswordAsIs() = runTest {
        turbineScope {
            coEvery { client.fetchStatus(address, GlancesApiVersion.V4, null) } returns null
            coEvery { client.verifyAccess(address, GlancesApiVersion.V4, credentials, null) } returns null

            val eventTurbine = useCase(address, credentials, existingProfileId, trustedCertificate = null).testIn(this)
            runCurrent()

            eventTurbine.awaitItemsUntilComplete()
            coVerify(exactly = 0) { secretStore.get(any()) }
            coVerify { client.verifyAccess(address, GlancesApiVersion.V4, credentials, null) }
        }
    }

    @Test
    fun testConnectionUseCaseUsesStoredSecretWhenPasswordIsEmptyForExistingProfile() = runTest {
        turbineScope {
            coEvery { client.fetchStatus(address, GlancesApiVersion.V4, null) } returns null
            coEvery { secretStore.get(existingProfileId) } returns "stored"
            coEvery { client.verifyAccess(address, GlancesApiVersion.V4, credentials.copy(password = "stored"), null) } returns null

            val eventTurbine = useCase(address, credentials.copy(password = ""), existingProfileId, trustedCertificate = null).testIn(this)
            runCurrent()

            assertEquals(
                reachHostPassed + detectGlancesPassed + authenticatePassed + Event.Succeeded(GlancesApiVersion.V4),
                eventTurbine.awaitItemsUntilComplete(),
            )
            coVerify { secretStore.get(existingProfileId) }
        }
    }

    @Test
    fun testConnectionUseCaseFailsAuthenticateWithPasswordMissingWhenExistingProfileHasNoStoredSecret() = runTest {
        turbineScope {
            coEvery { client.fetchStatus(address, GlancesApiVersion.V4, null) } returns null
            coEvery { secretStore.get(existingProfileId) } returns null

            val eventTurbine = useCase(address, credentials.copy(password = ""), existingProfileId, trustedCertificate = null).testIn(this)
            runCurrent()

            assertEquals(
                reachHostPassed + detectGlancesPassed + listOf(
                    Event.StepStarted(Step.Authenticate),
                    Event.Failed(Step.Authenticate, ConnectionFailure.PasswordMissing),
                ),
                eventTurbine.awaitItemsUntilComplete(),
            )
            coVerify(exactly = 0) { client.verifyAccess(any(), any(), any(), any()) }
        }
    }

    @Test
    fun testConnectionUseCaseUsesAStoredEmptyPasswordForExistingProfile() = runTest {
        turbineScope {
            val emptyPassword = credentials.copy(password = "")
            coEvery { client.fetchStatus(address, GlancesApiVersion.V4, null) } returns null
            coEvery { secretStore.get(existingProfileId) } returns ""
            coEvery { client.verifyAccess(address, GlancesApiVersion.V4, emptyPassword, null) } returns null

            val eventTurbine = useCase(address, emptyPassword, existingProfileId, trustedCertificate = null).testIn(this)
            runCurrent()

            assertEquals(Event.Succeeded(GlancesApiVersion.V4), eventTurbine.awaitItemsUntilComplete().last())
        }
    }

    @Test
    fun testConnectionUseCaseDoesNotLookUpSecretForNewProfile() = runTest {
        turbineScope {
            val emptyPassword = credentials.copy(password = "")
            coEvery { client.fetchStatus(address, GlancesApiVersion.V4, null) } returns null
            coEvery { client.verifyAccess(address, GlancesApiVersion.V4, emptyPassword, null) } returns null

            val eventTurbine = useCase(address, emptyPassword, existingProfileId = null, trustedCertificate = null).testIn(this)
            runCurrent()

            eventTurbine.awaitItemsUntilComplete()
            coVerify(exactly = 0) { secretStore.get(any()) }
        }
    }

    companion object {
        private val address = ServerAddress(ServerProtocol.Http, "nas.local", 61208)
        private val fingerprint = CertificateFingerprint.parse("ab".repeat(32))!!
        private val certificate = ServerCertificate(fingerprint, "CN=nas.local", "CN=nas.local", Instant.fromEpochSeconds(0))
        private val credentials = ServerCredentials(username = "glances", password = "typed")
        private val existingProfileId = ServerProfileId("existing")

        private val transportFailures = listOf(
            ConnectionFailure.UnknownHost,
            ConnectionFailure.ConnectionRefused,
            ConnectionFailure.Timeout,
            ConnectionFailure.TlsError,
            ConnectionFailure.UntrustedCertificate(certificate),
            ConnectionFailure.CertificateChanged(certificate),
            // Glances 5 refusing the host name refuses the older versions' status checks as well.
            ConnectionFailure.HostNotAllowed,
        )

        private val reachHostPassed = listOf(
            Event.StepStarted(Step.ReachHost),
            Event.StepPassed(Step.ReachHost),
        )
        private val detectGlancesPassed = listOf(
            Event.StepStarted(Step.DetectGlances),
            Event.StepPassed(Step.DetectGlances),
        )
        private val authenticatePassed = listOf(
            Event.StepStarted(Step.Authenticate),
            Event.StepPassed(Step.Authenticate),
        )
    }
}
