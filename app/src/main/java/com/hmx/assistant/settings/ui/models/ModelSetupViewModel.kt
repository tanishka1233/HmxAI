package com.hmx.assistant.settings.ui.models

import com.hmx.assistant.settings.ChatGptSignIns
import com.hmx.assistant.settings.ProviderPresets
import com.hmx.assistant.settings.ProviderStore
import com.hmx.assistant.settings.SignInTarget
import com.hmx.assistant.settings.accountSession
import com.hmx.assistant.settings.chatGptProvider
import com.hmx.assistant.settings.chatGptSession
import com.hmx.assistant.settings.hasKey
import com.hmx.assistant.settings.openRouterAccount
import com.hmx.assistant.settings.providerKeys
import com.hmx.assistant.settings.xaiProvider
import com.hmx.assistant.voice.SpeechChoice
import com.hmx.assistant.voice.SpeechSettings
import com.hmx.assistant.voice.SystemCapability
import com.hmx.assistant.voice.model.SttSelectionController
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Configure the state and actions of the model. When adding a service provider, "Test and Save" lists the models and save this one; if there is no main model yet, let the recommended one be tried and called, and it will become the main model after it succeeds.
 * If the service provider, address or Key is changed, the ongoing test will be invalidated. Purpose: Select from the models remembered by all connected service providers; the main model must be tried and passed first
 * (Those who have passed the test will not try again). When viewing pictures, lightweight, and backup are selected, they will take effect immediately. You can also "use the main model" or "not use" for viewing pictures, and you can "use the main model" for lightweight.
 * Getting started and setting up › Model sharing.
 */
class ModelSetupViewModel(
    internal val store: ProviderStore,
    internal val scope: CoroutineScope,
    internal val io: CoroutineDispatcher = Dispatchers.IO,
    internal val browser: SignInBrowser? = null,
    /** Where to log in: The interface gives you the App share (it goes back to the background and the interface is rebuilt continuously, and the front-end service is turned on during this period); use [scope] in the test. */
    internal val signIns: ChatGptSignIns = ChatGptSignIns(scope),
    /** Speech-to-text option; if the testing and getting started process is not transmitted, the card will not appear. */
    internal val speech: SpeechSettings? = null,
    internal val systemSpeech: () -> SystemCapability = { SystemCapability(available = false, onDevice = false) },
    internal val stt: SttSelectionController? = null,
    /** Unified voice directory account management: When deleting a service provider, clear the voice models that rely on it as well; the testing and start-up process does not need to be uploaded. */
    internal val voiceAccounts: com.hmx.assistant.voice.model.VoiceAccountManager? = null,
) {
    internal val _state = MutableStateFlow(snapshot(ModelSetupUi(AddForm.of(ProviderPresets.all.first()))))
    val state: StateFlow<ModelSetupUi> = _state.asStateFlow()

    internal val _speechProbe = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Service provider id -> The reason why the trial transfer failed when selecting its voice model (using the current term); it is cleared when it is selected or re-selected. */
    val speechProbe: StateFlow<Map<String, String>> = _speechProbe.asStateFlow()

    internal var testJob: Job? = null
    internal val refreshJobs = mutableMapOf<String, Job>()

    init {
        // Update when storage is changed elsewhere (developer options, etc.)
        scope.launch { merge(store.providers, store.configs, store.roles, store.groups).collect { sync() } }
        speech?.let { s -> scope.launch { s.choice.collect { sync() } } }
        stt?.let { controller -> scope.launch { controller.catalog.state.collect { sync() } } }
        // Login ended elsewhere (cancelled on notification) or started before the interface was rebuilt: follow its progress
        scope.launch {
            signIns.running.collect { running ->
                val prompt = signIns.devicePrompt
                val target = signIns.target
                _state.update {
                    when {
                        running && target == SignInTarget.ChatGpt && it.chatGptSignIn == ListState.Idle ->
                            it.copy(chatGptSignIn = ListState.Running)
                        !running && it.chatGptSignIn == ListState.Running -> snapshot(it.copy(chatGptSignIn = ListState.Idle))
                        running && AccountProvider.of(target) != null -> it.copy(
                            accountSignIn = it.accountSignIn.copy(
                                provider = AccountProvider.of(target),
                                running = true,
                                userCode = prompt?.userCode ?: it.accountSignIn.userCode,
                                openUrl = prompt?.openUrl ?: it.accountSignIn.openUrl,
                                expiresAtMs = prompt?.expiresAtMs ?: it.accountSignIn.expiresAtMs,
                            ),
                        )
                        !running && it.accountSignIn.running -> snapshot(it.copy(accountSignIn = AccountSignInUi()))
                        else -> it
                    }
                }
            }
        }
        // The short code of the device code may come after the interface is rebuilt.
        scope.launch {
            signIns.device.collect { prompt ->
                if (prompt == null) return@collect
                val provider = AccountProvider.of(signIns.target) ?: return@collect
                _state.update {
                    it.copy(accountSignIn = it.accountSignIn.copy(
                        provider = provider, running = true,
                        userCode = prompt.userCode, openUrl = prompt.openUrl, expiresAtMs = prompt.expiresAtMs,
                    ))
                }
            }
        }
        // The result of account login is handed over to the current interface (the login may be started from the interface before reconstruction)
        scope.launch {
            signIns.outcome.collect { o ->
                if (o == null) return@collect
                val provider = AccountProvider.of(o.target) ?: return@collect
                _state.update {
                    if (o.providerId != null) snapshot(it.copy(accountSignIn = AccountSignInUi(), formOpen = false, signedInProvider = o.providerId))
                    else it.copy(accountSignIn = AccountSignInUi(provider = provider, failure = o.failure))
                }
                signIns.consumeOutcome(o)
            }
        }
    }

    internal fun snapshot(ui: ModelSetupUi): ModelSetupUi {
        val providers = store.providers.value
        return ui.copy(
            providers = providers, configs = store.configs.value, roles = store.roles.value, groups = store.groups.value,
            keyed = providers.filter { store.hasKey(it.id) }.map { it.id }.toSet(),
            providerKeyMap = providers.associate { it.id to store.providerKeys(it.id) },
            chatGptAccount = store.chatGptProvider()?.let { p ->
                store.chatGptSession(p.id).let { ChatGptAccount(it?.email.orEmpty(), it?.signedIn == true) }
            },
            xaiAccount = store.xaiProvider()?.let { p ->
                store.accountSession(p.id).let { SubscriptionAccount(it?.label.orEmpty(), it?.signedIn == true) }
            },
            openRouterAccount = store.openRouterAccount()?.let { p -> SubscriptionAccount("", store.hasKey(p.id)) },
            speech = speech?.choice?.value ?: SpeechChoice.Auto,
            systemSpeech = systemSpeech(),
            sttCatalog = stt?.takeIf { it.migrated }?.catalog?.state?.value,
        )
    }

    internal fun sync() = _state.update(::snapshot)

    // ---------- Add service provider ----------

    /**
     * The conclusion of the trial call: passed, [model] did not call the tool, failed ([message] is the reason for people to see).
     */
    internal sealed interface ProbeOutcome {
        data object Passed : ProbeOutcome
        data class NoToolCall(val model: String) : ProbeOutcome
        data class Failed(val message: String) : ProbeOutcome
    }

    companion object {
        /** The user specifies how long to wait for a trial call of the model. */
        const val PROBE_TIMEOUT_MS = 20_000L

        /** The name of the customized service provider can be up to a few words (the service provider list can fit in one line). */
        const val MAX_NAME = 32
    }
}
