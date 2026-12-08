package io.buszi.nascope.domain.connection.impl

import com.github.michaelbull.result.get
import com.github.michaelbull.result.mapBoth
import io.buszi.nascope.domain.connection.ObserveConnectionStatusUseCase
import io.buszi.nascope.domain.connection.ObserveConnectionStatusUseCase.Status
import io.buszi.nascope.domain.connection.ObserveSessionUseCase
import io.buszi.nascope.domain.connection.ObserveSessionUseCase.Session
import io.buszi.nascope.domain.connection.RefusedCredentials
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
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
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
 * is saved to the profile; the profile change restarts the loop (and the telemetry) on that version. When none
 * accepts them but one answers as Glances and refuses them, that one is saved instead, so the next check reports
 * `Unauthorized` and the user is asked for the password (a server upgraded to Glances 5 needs it set again), not
 * `NotGlances`. Until one answers, the server stays offline with `NotGlances`.
 *
 * A check refused as `Unauthorized` probes the newer versions the same way: Glances 5 refuses a Glances 4 path
 * before routing it, so an upgraded server first looks like one that only changed its password. Refused
 * credentials are then sent again only once a minute ([RefusedCredentials]), so the app never locks itself out.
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
    private val refusedCredentials: RefusedCredentials,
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
                success = { verifyAccess(profile, it) },
                failure = { it },
            )
            val probed = when (failure) {
                ConnectionFailure.NotGlances -> GlancesApiVersion.entries.filter { it != profile.apiVersion }
                ConnectionFailure.Unauthorized -> GlancesApiVersion.entries.filter { it > profile.apiVersion }
                else -> emptyList()
            }
            if (probed.isNotEmpty()) {
                val detected = connection.get()?.let { detectApiVersion(it, probed) }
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

    /** A refusal of the same credentials stands for a while without a request (see [RefusedCredentials]). */
    private suspend fun verifyAccess(profile: ServerProfile, connection: ServerConnection): ConnectionFailure? {
        refusedCredentials.refusal(profile.id, connection.credentials)?.let { return it }
        return client.verifyAccess(
            connection.address,
            connection.apiVersion,
            connection.credentials,
            connection.trustedCertificate,
        ).also { refusedCredentials.record(profile.id, connection.credentials, it) }
    }

    /**
     * The newest of [versions] that answers as Glances and grants access; else the newest that answers and refuses
     * the credentials; `null` when none answers.
     */
    private suspend fun detectApiVersion(
        connection: ServerConnection,
        versions: List<GlancesApiVersion>,
    ): GlancesApiVersion? {
        var refusing: GlancesApiVersion? = null
        for (version in versions.sortedDescending()) {
            val status = client.fetchStatus(connection.address, version, connection.trustedCertificate)
            // A password-protected Glances 3 also protects its status endpoint (see TestConnectionUseCaseImpl).
            val answers = status == null ||
                (version == GlancesApiVersion.V3 && status == ConnectionFailure.Unauthorized)
            if (!answers) continue
            val access = client.verifyAccess(
                connection.address,
                version,
                connection.credentials,
                connection.trustedCertificate,
            )
            when (access) {
                null -> return version
                ConnectionFailure.Unauthorized -> if (refusing == null) refusing = version
                else -> Unit
            }
        }
        return refusing
    }

    private companion object {
        const val PollIntervalMillis = 5_000L
    }
}
