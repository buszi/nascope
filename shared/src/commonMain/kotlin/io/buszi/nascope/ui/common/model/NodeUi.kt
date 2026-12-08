package io.buszi.nascope.ui.common.model

import androidx.compose.runtime.Immutable
import io.buszi.nascope.domain.model.connection.ConnectionFailure
import io.buszi.nascope.domain.model.connection.ServerProfile
import io.buszi.nascope.domain.model.connection.ServerProfileId

/**
 * UI representation of a stored server.
 *
 * @param isActive Whether the app currently shows this server's data.
 * @param connectionStatus Live status; only known for the active server.
 * @param failure Why the active server is offline; `null` while it is not.
 */
@Immutable
data class NodeUi(
    val id: String,
    val alias: String,
    val host: String,
    val port: Int,
    val protocol: ServerProtocolUi,
    /** The server's base path: `""` or e.g. `/glances`. */
    val path: String = "",
    val isActive: Boolean = false,
    val connectionStatus: ConnectionStatusUi? = null,
    val failure: ConnectionFailureUi? = null,
) {
    /** `host:port` and the path, if any, with IPv6 literals in brackets. */
    val address: String
        get() = (if (':' in host && !host.startsWith("[")) "[$host]:$port" else "$host:$port") + path

    /** The server needs a password that is not stored on this device; the card offers to enter it. */
    val isPasswordMissing: Boolean
        get() = connectionStatus == ConnectionStatusUi.PasswordMissing

    /** The server's certificate is not trusted; the card offers to review it in the editor. */
    val isCertificateUntrusted: Boolean
        get() = connectionStatus == ConnectionStatusUi.CertificateUntrusted

    /**
     * The server refused the saved credentials (after an upgrade to Glances 5, too), or locked the device out after
     * failed logins; the card offers to enter them.
     */
    val isPasswordRejected: Boolean
        get() = failure == ConnectionFailureUi.Unauthorized || failure == ConnectionFailureUi.TooManyRequests

    /** Something only the editor can fix: the card leads there with a primary action instead of "Edit". */
    val needsAttention: Boolean
        get() = isPasswordMissing || isPasswordRejected || isCertificateUntrusted

    /**
     * The failure the card explains in words, with what to change; `null` when there is none or when the card
     * already names it (missing password, untrusted certificate).
     */
    val failureMessage: ConnectionFailureUi?
        get() = failure.takeUnless { isPasswordMissing || isCertificateUntrusted }

    companion object {
        fun from(
            data: ServerProfile,
            isActive: Boolean = false,
            connectionStatus: ConnectionStatusUi? = null,
            failure: ConnectionFailure? = null,
        ) = NodeUi(
            id = data.id.value,
            alias = data.alias,
            host = data.address.host,
            port = data.address.port,
            protocol = ServerProtocolUi.from(data.address.protocol),
            path = data.address.basePath,
            isActive = isActive,
            connectionStatus = connectionStatus.takeIf { isActive },
            failure = failure?.takeIf { isActive }?.let { ConnectionFailureUi.from(it, data.address.port) },
        )

        /**
         * Maps the stored profiles; only the one with [activeId] is marked active and carries [activeStatus] and
         * [activeFailure].
         */
        fun from(
            data: List<ServerProfile>,
            activeId: ServerProfileId?,
            activeStatus: ConnectionStatusUi?,
            activeFailure: ConnectionFailure? = null,
        ): List<NodeUi> = data.map {
            from(it, isActive = it.id == activeId, connectionStatus = activeStatus, failure = activeFailure)
        }
    }
}
