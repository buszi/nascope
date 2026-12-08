package io.buszi.nascope.domain.model.connection

data class ServerAddress(
    val protocol: ServerProtocol,
    val host: String,
    val port: Int,
    /**
     * Where Glances is served on the host, normalised by [normalizeBasePath]: `""` at the root (the default), else
     * one leading `/` and no trailing one (`/glances`). For Glances 5 with `[outputs] url_prefix`, or a reverse proxy
     * that serves it under a path.
     */
    val basePath: String = "",
) {
    companion object {
        /** The port Glances listens on unless told otherwise. */
        const val GlancesDefaultPort: Int = 61208

        /**
         * [raw] as a [basePath]: trimmed, empty segments dropped, one leading `/` and no trailing one; `""` when
         * nothing is left. `glances`, `/glances` and `/glances/` all become `/glances` (as Glances 5 reads
         * `url_prefix`).
         */
        fun normalizeBasePath(raw: String): String {
            val segments = raw.trim().split('/').filter { it.isNotEmpty() }
            return if (segments.isEmpty()) "" else segments.joinToString(separator = "/", prefix = "/")
        }
    }
}
