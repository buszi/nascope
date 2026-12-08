package io.buszi.nascope.network

import io.buszi.nascope.domain.model.connection.CertificateFingerprint
import io.buszi.nascope.domain.model.connection.ConnectionFailure
import io.buszi.nascope.domain.model.connection.GlancesApiVersion
import io.buszi.nascope.domain.model.connection.ServerAddress
import io.buszi.nascope.domain.model.connection.ServerCredentials
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.koin.core.annotation.Single

@Single
internal class KtorGlancesConnectionClient(
    private val clients: GlancesHttpClients,
) : GlancesConnectionClient {

    override suspend fun fetchStatus(
        address: ServerAddress,
        apiVersion: GlancesApiVersion,
        trustedCertificate: CertificateFingerprint?,
    ): ConnectionFailure? = call(
        url = address.statusUrl(apiVersion),
        credentials = null,
        trustedCertificate = trustedCertificate,
    ) { body ->
        when (apiVersion) {
            GlancesApiVersion.V3, GlancesApiVersion.V4 -> isGlancesStatus(body)
            GlancesApiVersion.V5 -> isGlances5Status(body)
        }
    }

    override suspend fun verifyAccess(
        address: ServerAddress,
        apiVersion: GlancesApiVersion,
        credentials: ServerCredentials?,
        trustedCertificate: CertificateFingerprint?,
    ): ConnectionFailure? = call(address.apiUrl(apiVersion, PROTECTED_ENDPOINT), credentials, trustedCertificate) { body ->
        body.trimStart().startsWith("[")
    }

    /** One GET. A 200 only counts when [isGlancesBody] accepts the body. */
    private suspend fun call(
        url: String,
        credentials: ServerCredentials?,
        trustedCertificate: CertificateFingerprint?,
        isGlancesBody: (String) -> Boolean,
    ): ConnectionFailure? = when (val result = clients.clientFor(trustedCertificate).glancesGet(url, credentials)) {
        is GlancesHttpResult.Failed -> result.failure
        is GlancesHttpResult.Response -> when (result.status) {
            HttpStatusCode.OK -> if (isGlancesBody(result.body)) null else ConnectionFailure.NotGlances
            HttpStatusCode.Unauthorized -> ConnectionFailure.Unauthorized
            HttpStatusCode.TooManyRequests -> ConnectionFailure.TooManyRequests
            HttpStatusCode.NotFound -> ConnectionFailure.NotGlances
            else -> ConnectionFailure.Unexpected("HTTP ${result.status.value}")
        }
    }

    private companion object {
        const val PROTECTED_ENDPOINT = "pluginslist"
    }
}

/**
 * Glances 4 answers `{"version": "..."}`, Glances 3 answers the text `Active`.
 */
private fun isGlancesStatus(body: String): Boolean {
    if (body.trim() == "Active") return true
    return "version" in (body.toJsonObjectOrNull() ?: return false)
}

/**
 * Glances 5 answers `{"status": "ok", "version": "5", "glances_version": "5.0.0", ...}`. Its status check sits at
 * the root (`/status`), where any service could answer, so it takes the Glances-specific key to count.
 */
private fun isGlances5Status(body: String): Boolean = "glances_version" in (body.toJsonObjectOrNull() ?: return false)

private fun String.toJsonObjectOrNull(): JsonObject? = try {
    Json.parseToJsonElement(this) as? JsonObject
} catch (_: Exception) {
    null
}
