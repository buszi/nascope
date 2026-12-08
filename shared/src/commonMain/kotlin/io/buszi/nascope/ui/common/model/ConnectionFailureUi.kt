package io.buszi.nascope.ui.common.model

import androidx.compose.runtime.Immutable
import io.buszi.nascope.domain.model.connection.ConnectionFailure
import io.buszi.nascope.domain.model.connection.ServerAddress
import io.buszi.nascope.resources.Res
import io.buszi.nascope.resources.connection_failure_certificate_changed
import io.buszi.nascope.resources.connection_failure_connection_refused
import io.buszi.nascope.resources.connection_failure_connection_refused_default_port
import io.buszi.nascope.resources.connection_failure_host_not_allowed
import io.buszi.nascope.resources.connection_failure_not_glances
import io.buszi.nascope.resources.connection_failure_password_missing
import io.buszi.nascope.resources.connection_failure_timeout
import io.buszi.nascope.resources.connection_failure_tls_error
import io.buszi.nascope.resources.connection_failure_too_many_requests
import io.buszi.nascope.resources.connection_failure_unauthorized
import io.buszi.nascope.resources.connection_failure_unexpected
import io.buszi.nascope.resources.connection_failure_unknown_host
import io.buszi.nascope.resources.connection_failure_untrusted_certificate
import org.jetbrains.compose.resources.StringResource

/** UI representation of why a connection test failed, with the message shown to the user. */
@Immutable
enum class ConnectionFailureUi(val messageRes: StringResource) {
    UnknownHost(Res.string.connection_failure_unknown_host),
    ConnectionRefused(Res.string.connection_failure_connection_refused),

    /** Refused on Glances' default port: adds that Glances 5 listens on `127.0.0.1` unless told otherwise. */
    ConnectionRefusedDefaultPort(Res.string.connection_failure_connection_refused_default_port),
    Timeout(Res.string.connection_failure_timeout),
    TlsError(Res.string.connection_failure_tls_error),
    UntrustedCertificate(Res.string.connection_failure_untrusted_certificate),
    CertificateChanged(Res.string.connection_failure_certificate_changed),
    NotGlances(Res.string.connection_failure_not_glances),
    HostNotAllowed(Res.string.connection_failure_host_not_allowed),
    Unauthorized(Res.string.connection_failure_unauthorized),

    /** Glances 5 locked this address out after failed logins: the password is the likely cause. */
    TooManyRequests(Res.string.connection_failure_too_many_requests),
    PasswordMissing(Res.string.connection_failure_password_missing),
    Unexpected(Res.string.connection_failure_unexpected),
    ;

    companion object {
        /** [port] is the port the server was reached at, `null` where it is not known. */
        fun from(data: ConnectionFailure, port: Int? = null): ConnectionFailureUi = when (data) {
            ConnectionFailure.UnknownHost -> UnknownHost
            ConnectionFailure.ConnectionRefused ->
                if (port == ServerAddress.GlancesDefaultPort) ConnectionRefusedDefaultPort else ConnectionRefused
            ConnectionFailure.Timeout -> Timeout
            ConnectionFailure.TlsError -> TlsError
            is ConnectionFailure.UntrustedCertificate -> UntrustedCertificate
            is ConnectionFailure.CertificateChanged -> CertificateChanged
            ConnectionFailure.NotGlances -> NotGlances
            ConnectionFailure.HostNotAllowed -> HostNotAllowed
            ConnectionFailure.Unauthorized -> Unauthorized
            ConnectionFailure.TooManyRequests -> TooManyRequests
            ConnectionFailure.PasswordMissing -> PasswordMissing
            is ConnectionFailure.Unexpected -> Unexpected
        }
    }
}
