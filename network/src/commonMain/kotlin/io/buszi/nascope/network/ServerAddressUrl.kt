package io.buszi.nascope.network

import io.buszi.nascope.domain.model.connection.GlancesApiVersion
import io.buszi.nascope.domain.model.connection.ServerAddress
import io.buszi.nascope.domain.model.connection.ServerProtocol

internal fun ServerAddress.apiUrl(apiVersion: GlancesApiVersion, endpoint: String): String =
    "${baseUrl()}/api/${apiVersion.pathSegment}/$endpoint"

/**
 * Glances 5 serves its status check at its root (`/status`, under the base path like everything else), outside
 * `/api/5`; older versions under the API.
 */
internal fun ServerAddress.statusUrl(apiVersion: GlancesApiVersion): String = when (apiVersion) {
    GlancesApiVersion.V3, GlancesApiVersion.V4 -> apiUrl(apiVersion, "status")
    GlancesApiVersion.V5 -> "${baseUrl()}/status"
}

/** Scheme, host, port and [ServerAddress.basePath]; never ends in `/`. */
private fun ServerAddress.baseUrl(): String {
    val scheme = when (protocol) {
        ServerProtocol.Http -> "http"
        ServerProtocol.Https -> "https"
    }
    val authority = if (':' in host && !host.startsWith("[")) "[$host]" else host
    return "$scheme://$authority:$port$basePath"
}
