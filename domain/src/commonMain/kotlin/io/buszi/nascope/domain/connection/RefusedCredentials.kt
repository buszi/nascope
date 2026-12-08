package io.buszi.nascope.domain.connection

import io.buszi.nascope.domain.model.connection.ConnectionFailure
import io.buszi.nascope.domain.model.connection.ServerCredentials
import io.buszi.nascope.domain.model.connection.ServerProfileId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.koin.core.annotation.Single
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Credentials a server refused, per profile, so that they are not sent again and again.
 *
 * Glances 5 turns an address away (`429`) after 10 failed logins a minute (`[outputs] auth_fail_per_minute`); the
 * status loop and every brick's polling would use that up within seconds, and the address would then be refused
 * even the right password typed into the editor. So once a server refuses a profile's credentials, the same
 * credentials are tried again by a single caller once per [RetryAfter]; everyone else gets the refusal without a
 * request. Other credentials (a new password saved) go through at once, and a success forgets the refusal.
 */
@Single
internal class RefusedCredentials(private val timeSource: TimeSource) {

    private data class Refusal(val credentials: ServerCredentials?, val failure: ConnectionFailure, val since: TimeMark)

    private val refusals = MutableStateFlow<Map<ServerProfileId, Refusal>>(emptyMap())

    /**
     * The failure to answer without a request while [credentials] stand refused for [profileId]; `null` when the
     * caller may send them. When the wait is over, only the first caller gets `null`: it claims the retry.
     */
    fun refusal(profileId: ServerProfileId, credentials: ServerCredentials?): ConnectionFailure? {
        var answer: ConnectionFailure? = null
        refusals.update { current ->
            val refusal = current[profileId]
            answer = null
            when {
                refusal == null || refusal.credentials != credentials -> current
                refusal.since.elapsedNow() < RetryAfter -> current.also { answer = refusal.failure }
                else -> current + (profileId to refusal.copy(since = timeSource.markNow()))
            }
        }
        return answer
    }

    /** Remembers [failure] when it is a refusal of [credentials]; an answer that got through forgets it. */
    fun record(profileId: ServerProfileId, credentials: ServerCredentials?, failure: ConnectionFailure?) {
        when (failure) {
            ConnectionFailure.Unauthorized, ConnectionFailure.TooManyRequests ->
                refusals.update { it + (profileId to Refusal(credentials, failure, timeSource.markNow())) }
            null -> refusals.update { current ->
                if (current[profileId]?.credentials == credentials) current - profileId else current
            }
            else -> Unit
        }
    }

    companion object {
        /** Below Glances 5's default of 10 failed logins a minute, whatever else shares the address. */
        val RetryAfter = 1.minutes
    }
}
