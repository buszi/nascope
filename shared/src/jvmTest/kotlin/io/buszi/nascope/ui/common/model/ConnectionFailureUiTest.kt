package io.buszi.nascope.ui.common.model

import io.buszi.nascope.domain.model.connection.ConnectionFailure
import kotlin.test.Test
import kotlin.test.assertEquals

class ConnectionFailureUiTest {

    @Test
    fun everyConnectionFailureMapsToItsOwnUiFailure() {
        assertEquals(ConnectionFailureUi.UnknownHost, ConnectionFailureUi.from(ConnectionFailure.UnknownHost))
        assertEquals(ConnectionFailureUi.ConnectionRefused, ConnectionFailureUi.from(ConnectionFailure.ConnectionRefused))
        assertEquals(ConnectionFailureUi.Timeout, ConnectionFailureUi.from(ConnectionFailure.Timeout))
        assertEquals(ConnectionFailureUi.TlsError, ConnectionFailureUi.from(ConnectionFailure.TlsError))
        assertEquals(ConnectionFailureUi.NotGlances, ConnectionFailureUi.from(ConnectionFailure.NotGlances))
        assertEquals(ConnectionFailureUi.Unauthorized, ConnectionFailureUi.from(ConnectionFailure.Unauthorized))
        assertEquals(ConnectionFailureUi.PasswordMissing, ConnectionFailureUi.from(ConnectionFailure.PasswordMissing))
    }

    @Test
    fun glances5RefusalsMapToMessagesThatNameTheSettingToChange() {
        assertEquals(ConnectionFailureUi.HostNotAllowed, ConnectionFailureUi.from(ConnectionFailure.HostNotAllowed))
        assertEquals(ConnectionFailureUi.TooManyRequests, ConnectionFailureUi.from(ConnectionFailure.TooManyRequests))
        // Refused on Glances' default port: Glances 5 may still listen on 127.0.0.1 only.
        assertEquals(
            ConnectionFailureUi.ConnectionRefusedDefaultPort,
            ConnectionFailureUi.from(ConnectionFailure.ConnectionRefused, port = 61208),
        )
        assertEquals(
            ConnectionFailureUi.ConnectionRefused,
            ConnectionFailureUi.from(ConnectionFailure.ConnectionRefused, port = 8443),
        )
        // Only refusals depend on the port.
        assertEquals(ConnectionFailureUi.Timeout, ConnectionFailureUi.from(ConnectionFailure.Timeout, port = 61208))
    }

    @Test
    fun unexpectedFailureDropsTheTechnicalDetail() {
        assertEquals(ConnectionFailureUi.Unexpected, ConnectionFailureUi.from(ConnectionFailure.Unexpected("HTTP 500")))
    }
}
