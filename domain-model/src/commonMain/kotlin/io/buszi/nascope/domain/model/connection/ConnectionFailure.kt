package io.buszi.nascope.domain.model.connection

sealed interface ConnectionFailure {
    data object UnknownHost : ConnectionFailure
    data object ConnectionRefused : ConnectionFailure
    data object Timeout : ConnectionFailure
    data object TlsError : ConnectionFailure

    /**
     * The server's certificate is not trusted by the platform (self-signed, private CA, expired) and the profile
     * trusts no certificate yet. The user can choose to trust [certificate].
     */
    data class UntrustedCertificate(val certificate: ServerCertificate) : ConnectionFailure

    /**
     * The profile trusts a certificate, but the server now presents another one the platform does not trust
     * either. It may be a renewal or someone in between: never accepted without asking.
     */
    data class CertificateChanged(val certificate: ServerCertificate) : ConnectionFailure

    /** The host answers HTTP but not as a Glances API. */
    data object NotGlances : ConnectionFailure

    /**
     * Glances 5 refused the name the app reached it by (`400 Invalid host header`): it listens on its default
     * loopback address behind a proxy, or `[outputs] webui_allowed_hosts` does not list the name. Every request
     * gets this answer, so it is told apart from the rest.
     */
    data object HostNotAllowed : ConnectionFailure

    /** Missing or wrong credentials. */
    data object Unauthorized : ConnectionFailure

    /**
     * `429 Too many requests`: Glances 5 turns an address away for a while after too many failed logins from it
     * (`[outputs] auth_fail_per_minute`, 10 a minute by default), whatever credentials come next.
     */
    data object TooManyRequests : ConnectionFailure

    /**
     * The profile uses a password, but none is stored for it (restored or moved to another device, cleared
     * keyring). Found before any request is sent.
     */
    data object PasswordMissing : ConnectionFailure

    data class Unexpected(val detail: String) : ConnectionFailure
}
