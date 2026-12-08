package io.buszi.nascope.domain.telemetry.impl

import io.buszi.nascope.domain.connection.ObserveSessionUseCase
import io.buszi.nascope.domain.connection.ObserveSessionUseCase.Session
import io.buszi.nascope.domain.model.connection.GlancesApiVersion
import io.buszi.nascope.domain.telemetry.ObserveServerHistoryAvailableUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.koin.core.annotation.Factory

@Factory
internal class ObserveServerHistoryAvailableUseCaseImpl(
    private val observeSession: ObserveSessionUseCase,
) : ObserveServerHistoryAvailableUseCase {

    override fun invoke(): Flow<Boolean> = observeSession()
        .map { session ->
            when (session) {
                Session.Demo -> true
                is Session.Connected -> session.profile.apiVersion == GlancesApiVersion.V5
                Session.NotConfigured -> false
            }
        }
        .distinctUntilChanged()
}
