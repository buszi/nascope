package io.buszi.nascope.ui.dashboard.widgets

import io.buszi.nascope.domain.model.connection.CertificateFingerprint
import io.buszi.nascope.domain.model.connection.ConnectionFailure
import io.buszi.nascope.domain.model.connection.ServerCertificate
import io.buszi.nascope.domain.model.telemetry.TelemetryFailure
import io.buszi.nascope.domain.model.telemetry.TelemetryState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class WidgetStateMappingTest {

    @Test
    fun loadingMapsToLoading() {
        assertEquals(WidgetState.Loading, TelemetryState.Loading.toWidgetState {})
    }

    @Test
    fun freshReadyMapsToReadyAndStaleReadyToStale() {
        assertEquals(WidgetState.Ready, TelemetryState.Ready("x", isStale = false).toWidgetState {})
        assertEquals(WidgetState.Stale, TelemetryState.Ready("x", isStale = true).toWidgetState {})
    }

    @Test
    fun staleContentCountsAsReady() {
        assertTrue(WidgetState.Stale.isReady)
        assertTrue(WidgetState.Ready.isReady)
        assertEquals(false, WidgetState.Unavailable.isReady)
    }

    @Test
    fun pluginUnavailableMapsToUnavailable() {
        assertEquals(
            WidgetState.Unavailable,
            TelemetryState.Failed(TelemetryFailure.PluginUnavailable).toWidgetState {},
        )
    }

    @Test
    fun connectionFailureMapsToOfflineWithAReconnectCallback() {
        var retried = 0

        val state = TelemetryState.Failed(TelemetryFailure.Connection(ConnectionFailure.Timeout))
            .toWidgetState { retried++ }

        assertIs<WidgetState.Offline>(state)
        state.onReconnect!!.invoke()
        assertEquals(1, retried)
    }

    @Test
    fun connectionFailuresOfferTheActionThatFixesThem() {
        val certificate = ServerCertificate(
            CertificateFingerprint.parse("ab".repeat(32))!!, "CN=nas", "CN=nas", Instant.fromEpochSeconds(0),
        )
        fun actionFor(failure: ConnectionFailure) =
            assertIs<WidgetState.Offline>(TelemetryState.Failed(TelemetryFailure.Connection(failure)).toWidgetState {}).action

        assertEquals(OfflineActionUi.Reconnect, actionFor(ConnectionFailure.Timeout))
        assertEquals(OfflineActionUi.Reconnect, actionFor(ConnectionFailure.HostNotAllowed))
        // A refused password (one set under Glances 4, after an upgrade to Glances 5) is fixed in the editor.
        assertEquals(OfflineActionUi.EnterPassword, actionFor(ConnectionFailure.Unauthorized))
        assertEquals(OfflineActionUi.EnterPassword, actionFor(ConnectionFailure.TooManyRequests))
        assertEquals(OfflineActionUi.Reconnect, actionFor(ConnectionFailure.TlsError))
        assertEquals(OfflineActionUi.EnterPassword, actionFor(ConnectionFailure.PasswordMissing))
        assertEquals(OfflineActionUi.ReviewCertificate, actionFor(ConnectionFailure.UntrustedCertificate(certificate)))
        assertEquals(OfflineActionUi.ReviewCertificate, actionFor(ConnectionFailure.CertificateChanged(certificate)))
    }

    @Test
    fun invalidResponseMapsToErrorWithARetryCallback() {
        var retried = 0

        val state = TelemetryState.Failed(TelemetryFailure.InvalidResponse("bad")).toWidgetState { retried++ }

        assertIs<WidgetState.Error>(state)
        assertNotNull(state.onRetry).invoke()
        assertEquals(1, retried)
    }
}
