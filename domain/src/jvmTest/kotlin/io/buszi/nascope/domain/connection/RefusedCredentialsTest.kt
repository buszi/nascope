package io.buszi.nascope.domain.connection

import io.buszi.nascope.domain.model.connection.ConnectionFailure
import io.buszi.nascope.domain.model.connection.ServerCredentials
import io.buszi.nascope.domain.model.connection.ServerProfileId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class RefusedCredentialsTest {

    private val time = TestTimeSource()
    private val refused = RefusedCredentials(time)
    private val nas = ServerProfileId("nas")
    private val old = ServerCredentials("glances", "old")
    private val new = ServerCredentials("glances", "new")

    @Test
    fun refusedCredentialsAreAnsweredWithoutARequestUntilOneRetryAMinute() {
        assertNull(refused.refusal(nas, old))
        refused.record(nas, old, ConnectionFailure.Unauthorized)

        assertEquals(ConnectionFailure.Unauthorized, refused.refusal(nas, old))
        time += 59.seconds
        assertEquals(ConnectionFailure.Unauthorized, refused.refusal(nas, old))
        time += 1.seconds
        // One caller claims the retry; the others still get the refusal.
        assertNull(refused.refusal(nas, old))
        assertEquals(ConnectionFailure.Unauthorized, refused.refusal(nas, old))
    }

    @Test
    fun otherCredentialsAndOtherProfilesGoThroughAndASuccessForgets() {
        refused.record(nas, old, ConnectionFailure.TooManyRequests)

        assertNull(refused.refusal(nas, new))
        assertNull(refused.refusal(ServerProfileId("other"), old))
        // A success with other credentials does not forget the refusal of these.
        refused.record(nas, new, null)
        assertEquals(ConnectionFailure.TooManyRequests, refused.refusal(nas, old))
        refused.record(nas, old, null)
        assertNull(refused.refusal(nas, old))
    }

    @Test
    fun onlyRefusalsAreRemembered() {
        refused.record(nas, old, ConnectionFailure.Timeout)
        refused.record(nas, old, ConnectionFailure.HostNotAllowed)
        assertNull(refused.refusal(nas, old))
    }
}
