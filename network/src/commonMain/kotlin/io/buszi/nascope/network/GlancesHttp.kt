package io.buszi.nascope.network

import io.buszi.nascope.domain.model.connection.ConnectionFailure
import io.buszi.nascope.domain.model.connection.ServerCredentials
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.basicAuth
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException

internal sealed interface GlancesHttpResult {
    /**
     * [body] is only read for a 200, a 404 (Glances 5 says there which plugin is missing) and a 400 (to tell
     * Glances 5's Host-header refusal apart); empty otherwise.
     */
    data class Response(val status: HttpStatusCode, val body: String) : GlancesHttpResult
    data class Failed(val failure: ConnectionFailure) : GlancesHttpResult
}

/**
 * One GET shared by the Glances clients: timeouts, Basic auth, exception mapping and cancellation handling.
 * Ktor's request timeout is a [CancellationException]; any other cancellation propagates.
 */
internal suspend fun HttpClient.glancesGet(url: String, credentials: ServerCredentials?): GlancesHttpResult {
    val response = try {
        get(url) {
            timeout {
                connectTimeoutMillis = GLANCES_TIMEOUT_MILLIS
                requestTimeoutMillis = GLANCES_TIMEOUT_MILLIS
                socketTimeoutMillis = GLANCES_TIMEOUT_MILLIS
            }
            if (credentials != null) basicAuth(credentials.username, credentials.password)
        }
    } catch (e: CancellationException) {
        if (e.toConnectionFailureOrNull() == null) throw e
        return GlancesHttpResult.Failed(e.toConnectionFailure())
    } catch (e: Exception) {
        return GlancesHttpResult.Failed(e.toConnectionFailure())
    }
    if (response.status !in BodyStatuses) return GlancesHttpResult.Response(response.status, "")
    val body = try {
        response.bodyAsText()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return GlancesHttpResult.Failed(e.toConnectionFailure())
    }
    if (response.status == HttpStatusCode.BadRequest && isHostRefusal(body)) {
        return GlancesHttpResult.Failed(ConnectionFailure.HostNotAllowed)
    }
    return GlancesHttpResult.Response(response.status, body)
}

private const val GLANCES_TIMEOUT_MILLIS = 5_000L

private val BodyStatuses = setOf(HttpStatusCode.OK, HttpStatusCode.NotFound, HttpStatusCode.BadRequest)

/**
 * Glances 5 answers `400 Invalid host header` (plain text, Starlette's `TrustedHostMiddleware`) to every request
 * whose `Host` it does not accept: the default loopback bind behind a proxy, or a name missing from
 * `[outputs] webui_allowed_hosts`. Verified against Glances 5.0.0.
 */
private fun isHostRefusal(body: String): Boolean = body.trim().equals("Invalid host header", ignoreCase = true)

private fun CancellationException.toConnectionFailureOrNull(): ConnectionFailure? =
    toConnectionFailure().takeUnless { it is ConnectionFailure.Unexpected }
