package io.buszi.nascope.ui.connection

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.buszi.nascope.domain.connection.GetServerProfileUseCase
import io.buszi.nascope.domain.connection.IsPasswordMissingUseCase
import io.buszi.nascope.domain.connection.SaveServerProfileUseCase
import io.buszi.nascope.domain.connection.TestConnectionUseCase
import io.buszi.nascope.domain.connection.TestConnectionUseCase.Event
import io.buszi.nascope.domain.connection.ValidateServerInputUseCase
import io.buszi.nascope.domain.model.connection.CertificateFingerprint
import io.buszi.nascope.domain.model.connection.ConnectionFailure
import io.buszi.nascope.domain.model.connection.GlancesApiVersion
import io.buszi.nascope.domain.model.connection.ServerAddress
import io.buszi.nascope.domain.model.connection.ServerAuth
import io.buszi.nascope.domain.model.connection.ServerCertificate
import io.buszi.nascope.domain.model.connection.ServerCredentials
import io.buszi.nascope.domain.model.connection.ServerProfile
import io.buszi.nascope.domain.model.connection.ServerProfileId
import io.buszi.nascope.ui.common.model.CertificatePromptUi
import io.buszi.nascope.ui.common.model.ConnectionCheckStatusUi
import io.buszi.nascope.ui.common.model.ConnectionCheckStepUi
import io.buszi.nascope.ui.common.model.ConnectionCheckUi
import io.buszi.nascope.ui.common.model.ConnectionFailureUi
import io.buszi.nascope.ui.common.model.FormErrorUi
import io.buszi.nascope.ui.common.model.ServerCertificateUi
import io.buszi.nascope.ui.common.model.ServerProtocolUi
import io.buszi.nascope.ui.connection.ConnectionEditorViewModel.ViewAction.OnAliasChange
import io.buszi.nascope.ui.connection.ConnectionEditorViewModel.ViewAction.OnAuthToggle
import io.buszi.nascope.ui.connection.ConnectionEditorViewModel.ViewAction.OnDismissCertificate
import io.buszi.nascope.ui.connection.ConnectionEditorViewModel.ViewAction.OnHostChange
import io.buszi.nascope.ui.connection.ConnectionEditorViewModel.ViewAction.OnPasswordChange
import io.buszi.nascope.ui.connection.ConnectionEditorViewModel.ViewAction.OnPathChange
import io.buszi.nascope.ui.connection.ConnectionEditorViewModel.ViewAction.OnPortChange
import io.buszi.nascope.ui.connection.ConnectionEditorViewModel.ViewAction.OnProtocolSelect
import io.buszi.nascope.ui.connection.ConnectionEditorViewModel.ViewAction.OnSubmit
import io.buszi.nascope.ui.connection.ConnectionEditorViewModel.ViewAction.OnTrustCertificate
import io.buszi.nascope.ui.connection.ConnectionEditorViewModel.ViewAction.OnUsernameChange
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@KoinViewModel
class ConnectionEditorViewModel(
    @InjectedParam profileId: String?,
    private val validateServerInput: ValidateServerInputUseCase,
    private val testConnection: TestConnectionUseCase,
    private val saveServerProfile: SaveServerProfileUseCase,
    private val getServerProfile: GetServerProfileUseCase,
    private val isPasswordMissing: IsPasswordMissingUseCase,
) : ViewModel() {

    private val mutableViewState = MutableStateFlow(ViewState(isLoading = profileId != null, isEditMode = profileId != null))
    val viewState: StateFlow<ViewState> = mutableViewState.asStateFlow()

    private var editedProfileId: ServerProfileId? = profileId?.let(::ServerProfileId)

    /** The certificate the profile trusts, valid only for the address it was trusted for. */
    private var trustedCertificate: TrustedCertificate? = null

    /** The certificate the last test was refused with, which [ViewAction.OnTrustCertificate] trusts. */
    private var offeredCertificate: TrustedCertificate? = null
    private var testJob: Job? = null
    private val editedFields = mutableSetOf<Field>()
    private var submitted = false

    init {
        editedProfileId?.let(::loadProfile)
    }

    fun onViewAction(action: ViewAction) {
        when (action) {
            is OnAliasChange -> edit(Field.Alias) { copy(alias = action.value) }
            is OnProtocolSelect -> edit(Field.Protocol) { copy(protocol = action.protocol) }
            is OnHostChange -> edit(Field.Host) { copy(host = action.value) }
            is OnPortChange -> edit(Field.Port) { copy(port = action.value) }
            is OnPathChange -> edit(Field.Path) { copy(path = action.value) }
            is OnAuthToggle -> edit(Field.Auth) { copy(authEnabled = action.enabled) }
            is OnUsernameChange -> edit(Field.Username) { copy(username = action.value) }
            is OnPasswordChange -> edit(Field.Password) { copy(password = action.value) }
            OnSubmit -> submit()
            OnTrustCertificate -> trustOfferedCertificate()
            OnDismissCertificate -> dismissOfferedCertificate()
        }
    }

    private fun loadProfile(id: ServerProfileId) {
        viewModelScope.launch {
            val profile = getServerProfile(id)
            if (profile == null) {
                // Nothing to edit: behave like a new server.
                editedProfileId = null
                mutableViewState.update { it.copy(isLoading = false, isEditMode = false) }
                return@launch
            }
            val auth = profile.auth
            val passwordMissing = isPasswordMissing(profile)
            trustedCertificate = profile.trustedCertificate?.let { TrustedCertificate(profile.address.origin(), it) }
            mutableViewState.update {
                it.copy(
                    isLoading = false,
                    alias = profile.alias,
                    protocol = ServerProtocolUi.from(profile.address.protocol),
                    host = profile.address.host,
                    port = profile.address.port.toString(),
                    path = profile.address.basePath,
                    authEnabled = auth is ServerAuth.Basic,
                    username = (auth as? ServerAuth.Basic)?.username ?: DefaultUsername,
                    passwordMissing = passwordMissing,
                    passwordFocusRequest = if (passwordMissing) it.passwordFocusRequest + 1 else it.passwordFocusRequest,
                ).withTrustedCertificate()
            }
        }
    }

    /** Applies a field change, drops any running test and its results, and refreshes the errors. */
    private fun edit(field: Field, change: ViewState.() -> ViewState) {
        if (!mutableViewState.value.isEditable) return
        testJob?.cancel()
        testJob = null
        editedFields += field
        offeredCertificate = null
        mutableViewState.update {
            it.change()
                .copy(
                    phase = Phase.Idle,
                    checks = ConnectionCheckUi.initial,
                    showSecretNotPersistedNotice = false,
                    certificatePrompt = null,
                )
                .withErrors()
                .withTrustedCertificate()
        }
    }

    private fun submit() {
        if (!mutableViewState.value.canSubmit) return
        submitted = true
        mutableViewState.update { it.withErrors() }
        val state = mutableViewState.value
        if (state.hasErrors) return

        offeredCertificate = null
        mutableViewState.update {
            it.copy(phase = Phase.Testing, checks = ConnectionCheckUi.initial, certificatePrompt = null)
        }
        testJob = viewModelScope.launch {
            val address = state.address() ?: return@launch
            val credentials = if (state.authEnabled) ServerCredentials(state.username.trim(), state.password) else null
            testConnection(address, credentials, editedProfileId, trustedCertificateFor(address))
                .collect { onTestEvent(it, address) }
        }
    }

    private suspend fun onTestEvent(event: Event, address: ServerAddress) {
        when (event) {
            is Event.StepStarted -> updateCheck(event.step) { it.copy(status = ConnectionCheckStatusUi.Running) }
            is Event.StepPassed -> updateCheck(event.step) { it.copy(status = ConnectionCheckStatusUi.Passed) }
            is Event.Failed -> onTestFailed(event, address)
            is Event.Succeeded -> save(event.apiVersion)
        }
    }

    private fun onTestFailed(event: Event.Failed, address: ServerAddress) {
        val failure = ConnectionFailureUi.from(event.failure, address.port)
        updateCheck(event.step) { it.copy(status = ConnectionCheckStatusUi.Failed, failure = failure) }
        offeredCertificate = event.failure.refusedCertificate()
            ?.let { TrustedCertificate(address.origin(), it.fingerprint) }
        mutableViewState.update { state ->
            val needsCredentials = failure == ConnectionFailureUi.Unauthorized && !state.authEnabled
            val passwordMissing = failure == ConnectionFailureUi.PasswordMissing
            state.copy(
                phase = Phase.Idle,
                authEnabled = state.authEnabled || needsCredentials,
                usernameFocusRequest = if (needsCredentials) state.usernameFocusRequest + 1 else state.usernameFocusRequest,
                passwordMissing = state.passwordMissing || passwordMissing,
                passwordFocusRequest = if (passwordMissing) state.passwordFocusRequest + 1 else state.passwordFocusRequest,
                certificatePrompt = CertificatePromptUi.from(event.failure),
            )
        }
    }

    /** Trusts the certificate the last test was refused with, for the address it was tested at, and tests again. */
    private fun trustOfferedCertificate() {
        val offered = offeredCertificate ?: return
        if (!mutableViewState.value.canAnswerCertificatePrompt) return
        trustedCertificate = offered
        offeredCertificate = null
        mutableViewState.update { it.copy(certificatePrompt = null).withTrustedCertificate() }
        submit()
    }

    /** Declines the offered certificate: nothing is trusted, and the user can test again or change the address. */
    private fun dismissOfferedCertificate() {
        if (!mutableViewState.value.canAnswerCertificatePrompt) return
        offeredCertificate = null
        mutableViewState.update { it.copy(certificatePrompt = null) }
    }

    private fun ConnectionFailure.refusedCertificate(): ServerCertificate? = when (this) {
        is ConnectionFailure.UntrustedCertificate -> certificate
        is ConnectionFailure.CertificateChanged -> certificate
        else -> null
    }

    private suspend fun save(apiVersion: GlancesApiVersion) {
        val state = mutableViewState.value
        mutableViewState.update { it.copy(phase = Phase.Saving) }

        val id = editedProfileId ?: ServerProfileId(Uuid.random().toString())
        val address = checkNotNull(state.address()) { "Saving needs a valid address" }
        val profile = ServerProfile(
            id = id,
            alias = state.alias.trim(),
            address = address,
            apiVersion = apiVersion,
            auth = if (state.authEnabled) ServerAuth.Basic(state.username.trim()) else ServerAuth.None,
            trustedCertificate = trustedCertificateFor(address),
        )
        // On an existing profile an empty password keeps the stored secret, a typed one replaces it. A new profile
        // stores even an empty one, so that "no secret stored" always means the password is missing.
        val password = state.password.takeIf { state.authEnabled && (it.isNotEmpty() || editedProfileId == null) }

        // Saving must not be torn apart by a cancellation: the secret and the profile are written together.
        val result = withContext(NonCancellable) { saveServerProfile(profile, password) }

        editedProfileId = id
        mutableViewState.update {
            it.copy(
                phase = Phase.Saved,
                showSecretNotPersistedNotice = state.authEnabled && !result.secretPersisted,
            )
        }
    }

    /**
     * The trusted certificate belongs to one protocol, host and port: once any of them is edited it no longer
     * applies (and applies again when the edit is undone). The path does not count: one host serves one
     * certificate whatever the path.
     */
    private fun trustedCertificateFor(address: ServerAddress): CertificateFingerprint? =
        trustedCertificate?.takeIf { it.origin == address.origin() }?.fingerprint

    /** [origin] is the address it was trusted for, without its path. */
    private data class TrustedCertificate(val origin: ServerAddress, val fingerprint: CertificateFingerprint)

    private fun ServerAddress.origin(): ServerAddress = copy(basePath = "")

    /** The address in the fields; `null` while the port is not a number. The path is normalised. */
    private fun ViewState.address(): ServerAddress? = port.trim().toIntOrNull()?.let {
        ServerAddress(protocol.toDomain(), host.trim(), it, ServerAddress.normalizeBasePath(path))
    }

    /** Shows the certificate trusted for the address in the fields, if any. */
    private fun ViewState.withTrustedCertificate(): ViewState {
        val fingerprint = address()?.let(::trustedCertificateFor)
        return copy(trustedCertificate = fingerprint?.let(ServerCertificateUi::formatFingerprint))
    }

    private fun updateCheck(step: TestConnectionUseCase.Step, change: (ConnectionCheckUi) -> ConnectionCheckUi) {
        val stepUi = ConnectionCheckStepUi.from(step)
        mutableViewState.update { state ->
            state.copy(checks = state.checks.map { if (it.step == stepUi) change(it) else it })
        }
    }

    /** Recomputes the field errors; those of fields that were not edited yet stay hidden until a submit. */
    private fun ViewState.withErrors(): ViewState {
        val result = validateServerInput(alias.trim(), host.trim(), port.trim(), path.trim())
        return copy(
            aliasError = result.alias?.let(FormErrorUi::from).shownFor(Field.Alias),
            hostError = result.host?.let(FormErrorUi::from).shownFor(Field.Host),
            portError = result.port?.let(FormErrorUi::from).shownFor(Field.Port),
            pathError = result.path?.let(FormErrorUi::from).shownFor(Field.Path),
            usernameError = FormErrorUi.UsernameBlank
                .takeIf { authEnabled && username.isBlank() }
                .shownFor(Field.Username),
        )
    }

    private fun FormErrorUi?.shownFor(field: Field): FormErrorUi? =
        takeIf { submitted || field in editedFields }

    private enum class Field { Alias, Protocol, Host, Port, Path, Auth, Username, Password }

    @Stable
    data class ViewState(
        val alias: String = "",
        val protocol: ServerProtocolUi = ServerProtocolUi.Http,
        val host: String = "",
        val port: String = DefaultPort,
        /** Optional base path, as typed; normalised when the address is built. */
        val path: String = "",
        val authEnabled: Boolean = false,
        val username: String = DefaultUsername,
        val password: String = "",
        val aliasError: FormErrorUi? = null,
        val hostError: FormErrorUi? = null,
        val portError: FormErrorUi? = null,
        val pathError: FormErrorUi? = null,
        val usernameError: FormErrorUi? = null,
        val checks: List<ConnectionCheckUi> = ConnectionCheckUi.initial,
        val phase: Phase = Phase.Idle,
        val isEditMode: Boolean = false,
        val isLoading: Boolean = false,
        /** Increments whenever the username field should take focus, e.g. after the server asked for credentials. */
        val usernameFocusRequest: Int = 0,
        /** No password is stored on this device for the edited profile (restored or moved, cleared keyring). */
        val passwordMissing: Boolean = false,
        /** Increments whenever the password field should take focus, e.g. when the stored password is missing. */
        val passwordFocusRequest: Int = 0,
        val showSecretNotPersistedNotice: Boolean = false,
        /** Shown after a test was refused with a certificate the user could trust. */
        val certificatePrompt: CertificatePromptUi? = null,
        /** Fingerprint of the certificate trusted for the address in the fields, for display. */
        val trustedCertificate: String? = null,
    ) {
        /** Whether the fields accept input. Editing while a test runs is allowed and cancels that test. */
        val isEditable: Boolean
            get() = !isLoading && (phase == Phase.Idle || phase == Phase.Testing)

        /**
         * Whether the submit action can start a new test. Not while a certificate prompt is open: the user answers
         * it deliberately (trust, or don't), and a plain re-test would only be refused again.
         */
        val canSubmit: Boolean
            get() = !isLoading && phase == Phase.Idle && certificatePrompt == null

        /** Whether the certificate prompt's answers are available. */
        val canAnswerCertificatePrompt: Boolean
            get() = !isLoading && phase == Phase.Idle && certificatePrompt != null

        /** The missing-password hint, until a password is typed or password protection is turned off. */
        val showPasswordMissing: Boolean
            get() = passwordMissing && authEnabled && password.isEmpty()

        val hasErrors: Boolean
            get() = aliasError != null || hostError != null || portError != null || pathError != null ||
                usernameError != null
    }

    /** Where the submit flow currently is. */
    enum class Phase {
        Idle,
        Testing,
        Saving,
        Saved,
    }

    sealed interface ViewAction {
        data class OnAliasChange(val value: String) : ViewAction
        data class OnProtocolSelect(val protocol: ServerProtocolUi) : ViewAction
        data class OnHostChange(val value: String) : ViewAction
        data class OnPortChange(val value: String) : ViewAction
        data class OnPathChange(val value: String) : ViewAction
        data class OnAuthToggle(val enabled: Boolean) : ViewAction
        data class OnUsernameChange(val value: String) : ViewAction
        data class OnPasswordChange(val value: String) : ViewAction
        data object OnSubmit : ViewAction

        /** Trust the certificate of [ViewState.certificatePrompt] and test again. */
        data object OnTrustCertificate : ViewAction

        /** Close [ViewState.certificatePrompt] without trusting anything. */
        data object OnDismissCertificate : ViewAction
    }

    companion object {
        const val DefaultPort: String = "61208"
        const val DefaultUsername: String = "glances"
    }
}
