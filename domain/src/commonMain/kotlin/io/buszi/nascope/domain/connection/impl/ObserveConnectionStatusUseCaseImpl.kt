package io.buszi.nascope.domain.connection.impl

import com.github.michaelbull.result.get
import com.github.michaelbull.result.mapBoth
import io.buszi.nascope.domain.connection.ObserveConnectionStatusUseCase
import io.buszi.nascope.domain.connection.ObserveConnectionStatusUseCase.Status
import io.buszi.nascope.domain.connection.ObserveSessionUseCase
import io.buszi.nascope.domain.connection.ObserveSessionUseCase.Session
import io.buszi.nascope.domain.connection.toServerConnection
import io.buszi.nascope.domain.foreground.AppForegroundState
import io.buszi.nascope.domain.model.connection.ConnectionFailure
import io.buszi.nascope.domain.model.connection.GlancesApiVersion
import io.buszi.nascope.domain.model.connection.ServerConnection
import io.buszi.nascope.domain.model.connection.ServerProfile
import io.buszi.nascope.network.GlancesConnectionClient
import io.buszi.nascope.storage.SecretStore
import io.buszi.nascope.storage.ServerProfileStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn
import org.koin.core.annotation.Single
import kotlin.time.Duration.Companion.milliseconds

/**
 * Follows the session and, while a server is connected and the app is in the foreground, checks it every
 * [PollIntervalMillis] ms. Returning to the foreground checks immediately; no request is made in the background.
 *
 * When a check finds no Glances API at the stored version (the server was upgraded or downgraded), the other
 * versions are probed, newest first. The first one that answers as Glances **and** accepts the stored credentials
 * is saved to the profile; the profile change restarts the loop (and the telemetry) on that version. Until one
 * answers, the server stays offline with `NotGlances`.
 *
 * A single polling loop serves all collectors. It starts with the first collector, stops when the last
 * one leaves, and restarts from `Connecting` when the connected profile changes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Single
internal class ObserveConnectionStatusUseCaseImpl(
    observeSession: ObserveSessionUseCase,
    private val client: GlancesConnectionClient,
    private val secretStore: SecretStore,
    private val profileStore: ServerProfileStore,
    private val appForegroundState: AppForegroundState,
    applicationScope: CoroutineScope,
    dispatcher: CoroutineDispatcher,
) : ObserveConnectionStatusUseCase {

    private val status: Flow<Status> = observeSession()
        .flatMapLatest { session ->
            when (session) {
                is Session.Connected -> poll(session.profile)
                Session.NotConfigured, Session.Demo -> flowOf(Status.Idle)
            }
        }
        .distinctUntilChanged()
        .flowOn(dispatcher)
        .shareIn(
            scope = applicationScope,
            // The replayed status is dropped when the loop stops, so a new collector never sees a stale one.
            started = SharingStarted.WhileSubscribed(replayExpirationMillis = 0),
            replay = 1,
        )

    override fun invoke(): Flow<Status> = status

    private fun poll(profile: ServerProfile): Flow<Status> = flow {
        emit(Status.Connecting)
        emitAll(
            appForegroundState.isForeground
                .distinctUntilChanged()
                .flatMapLatest { foreground -> if (foreground) check(profile) else emptyFlow() },
        )
    }

    private fun check(profile: ServerProfile): Flow<Status> = flow {
        while (true) {
            val connection = profile.toServerConnection(secretStore)
            val failure = connection.mapBoth(
                success = { client.verifyAccess(it.address, it.apiVersion, it.credentials, it.trustedCertificate) },
                failure = { it },
            )
            if (failure == ConnectionFailure.NotGlances) {
                val detected = connection.get()?.let { detectOtherApiVersion(it) }
                if (detected != null) {
                    // The session follows the saved profile and restarts this loop; nothing more to emit here.
                    profileStore.upsert(profile.copy(apiVersion = detected))
                    return@flow
                }
            }
            emit(if (failure == null) Status.Online else Status.Offline(failure))
            delay(PollIntervalMillis.milliseconds)
        }
    }

    /** The newest other API version that answers as Glances and grants access; `null` when none does. */
    private suspend fun detectOtherApiVersion(connection: ServerConnection): GlancesApiVersion? =
        GlancesApiVersion.entries.reversed().filter { it != connection.apiVersion }.firstOrNull { version ->
            val status = client.fetchStatus(connection.address, version, connection.trustedCertificate)
            // A password-protected Glances 3 also protects its status endpoint (see TestConnectionUseCaseImpl).
            val answers = status == null ||
                (version == GlancesApiVersion.V3 && status == ConnectionFailure.Unauthorized)
            answers && client.verifyAccess(
                connection.address,
                version,
                connection.credentials,
                connection.trustedCertificate,
            ) == null
        }

    private companion object {
        const val PollIntervalMillis = 5_000L
    }
}
