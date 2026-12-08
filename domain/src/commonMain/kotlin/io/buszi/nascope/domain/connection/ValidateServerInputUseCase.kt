package io.buszi.nascope.domain.connection

fun interface ValidateServerInputUseCase {
    /**
     * [path] is the optional [ServerAddress.basePath][io.buszi.nascope.domain.model.connection.ServerAddress.basePath]
     * as typed; empty is valid.
     */
    operator fun invoke(alias: String, host: String, port: String, path: String): Result

    data class Result(
        val alias: AliasError?,
        val host: HostError?,
        val port: PortError?,
        val path: PathError? = null,
    ) {
        val isValid: Boolean get() = alias == null && host == null && port == null && path == null
    }

    enum class AliasError { Blank }

    enum class HostError { Blank, ContainsScheme, ContainsPath, ContainsWhitespace, Invalid }

    enum class PortError { Blank, NotANumber, OutOfRange }

    /** `Invalid`: a character outside letters, digits, `-._~/`, or a `.` / `..` segment. */
    enum class PathError { ContainsQuery, ContainsWhitespace, Invalid }
}
