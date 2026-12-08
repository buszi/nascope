package io.buszi.nascope.domain.model.connection

data class ServerAddress(
    val protocol: ServerProtocol,
    val host: String,
    val port: Int,
) {
    companion object {
        /** The port Glances listens on unless told otherwise. */
        const val GlancesDefaultPort: Int = 61208
    }
}
