package com.hmx.assistant.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.hmx.assistant.ui.components.MaxTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.core.search.WebSearchProvider
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.settings.GroundingStatus
import com.hmx.assistant.settings.WebSearchConfig
import com.hmx.assistant.settings.WebSearchEntry
import com.hmx.assistant.ui.components.GroupLabel
import com.hmx.assistant.ui.components.MaxDialog
import com.hmx.assistant.ui.components.MaxSwitch
import com.hmx.assistant.ui.components.SelectChip
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType

/** Search the text required in the web page settings; do not touch the interface, just test directly. */
internal object WebSearchCopy {
    /** The name of the service provider on the interface: brand name, not translated. */
    fun name(p: WebSearchProvider): String = when (p) {
        WebSearchProvider.Google -> "Google Search"
        WebSearchProvider.You -> "You.com"
        WebSearchProvider.Jina -> "Jina"
        WebSearchProvider.Exa -> "Exa"
        WebSearchProvider.DeepSeek -> "DeepSeek"
        WebSearchProvider.SearXNG -> "SearXNG"
    }

    /** When selecting this one, look at the line below the service provider: how to use it and what to fill in. */
    fun note(p: WebSearchProvider): String = tr(
        when (p) {
            WebSearchProvider.Google -> R.string.web_search_note_google
            WebSearchProvider.You -> R.string.web_search_note_you
            WebSearchProvider.Jina -> R.string.web_search_note_jina
            WebSearchProvider.Exa -> R.string.web_search_note_exa
            WebSearchProvider.DeepSeek -> R.string.web_search_note_deepseek
            WebSearchProvider.SearXNG -> R.string.web_search_note_searxng
        },
    )

    fun groundingUnavailableMessage(grounding: GroundingStatus): String =
        if (grounding.providerName.isNullOrBlank()) {
            tr(R.string.web_search_google_unavailable_none)
        } else {
            tr(R.string.web_search_google_unavailable_provider, grounding.providerName)
        }

    fun keyLabel(p: WebSearchProvider): String = tr(if (p.keyRequired) R.string.web_search_api_key_required else R.string.web_search_api_key)

    /** The only address to be filled in is the instance address of SearXNG:. */
    fun endpointLabel(): String = tr(R.string.web_search_searxng_url)

    const val ENDPOINT_PLACEHOLDER = "https://searx.example.org"

    fun problem(
        p: WebSearchProvider,
        why: WebSearchProvider.Problem,
        grounding: GroundingStatus = GroundingStatus(),
    ): String = when (why) {
        WebSearchProvider.Problem.Endpoint -> tr(R.string.web_search_invalid_endpoint)
        WebSearchProvider.Problem.Key -> tr(R.string.web_search_missing_key, name(p))
        WebSearchProvider.Problem.UnsupportedProvider -> groundingUnavailableMessage(grounding)
    }

    /** Where can I get the key from those stores with key boxes (official key page); You.com It can be used without filling it in, but the amount will be higher if it is filled in. */
    fun keyPage(p: WebSearchProvider): String? = when (p) {
        WebSearchProvider.You -> "https://you.com/platform/api-keys"
        WebSearchProvider.Jina -> "https://jina.ai/?sui=apikey"
        WebSearchProvider.Exa -> "https://dashboard.exa.ai/api-keys"
        WebSearchProvider.DeepSeek -> "https://platform.deepseek.com/api_keys"
        else -> null
    }

    /** On the right side of the line between Advanced and Others: write which one you are using when it is open, and "close" when it is closed. */
    fun value(config: WebSearchConfig): String = when {
        !config.enabled -> tr(R.string.state_off)
        config.provider == WebSearchProvider.Google && !config.grounding.available ->
            tr(R.string.web_search_google_unavailable_value)
        else -> name(config.provider)
    }
}

/**
 * The web search settings in Advanced and Others are still a dialog box in the original settings level, and no new pages are added.
 * There is a row of service providers on the top (capsules with the same recognition language), and only the ones you choose to fill in are listed below: the ones hosted only have keys (Jina, Exa are required),
 * SearXNG Only instance address.
 * The items filled out by each family are recorded separately so that they will not be lost or transferred to other families when switching back and forth.
 * You can still click "Save" even if you haven't filled it out yet: If you click "Don't Save", mark the column to be filled in red, write down what is missing, and put the cursor over it;
 * It will not be marked red once it is opened, it will be marked only when you click save or when that column is filled in and then cleared. Those that require a key are marked "required"; those with a key box provide a link to get the key.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WebSearchDialog(initial: WebSearchConfig, onDismiss: () -> Unit, onSave: (WebSearchConfig) -> Unit) {
    var enabled by remember(initial) { mutableStateOf(initial.enabled) }
    var provider by remember(initial) { mutableStateOf(initial.provider) }
    val entries = remember(initial) { mutableStateMapOf<WebSearchProvider, WebSearchEntry>().apply { putAll(initial.entries) } }
    val grounding = initial.grounding
    val entry = entries[provider] ?: WebSearchEntry()
    val config = WebSearchConfig(enabled, provider, entries.toMap(), grounding)
    val problem = config.problem
    // Click Save (recalculate if you switch to another company) and fill in the columns: Only then will the missing ones be marked in red
    var tried by remember(initial) { mutableStateOf(false) }
    val touched = remember(initial) { mutableStateMapOf<Pair<WebSearchProvider, WebSearchProvider.Problem>, Boolean>() }
    fun shows(why: WebSearchProvider.Problem) = problem == why && (tried || touched[provider to why] == true)
    val endpointFocus = remember { FocusRequester() }
    val keyFocus = remember { FocusRequester() }
    val context = androidx.compose.ui.platform.LocalContext.current
    MaxDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.web_search_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.web_search_enabled), Modifier.weight(1f))
                    MaxSwitch(
                        enabled,
                        { next ->
                            if (!enabled && next && grounding.available &&
                                (provider == WebSearchProvider.Google ||
                                    (provider == WebSearchProvider.You && entries[WebSearchProvider.You]?.apiKey.isNullOrBlank()))
                            ) {
                                provider = WebSearchProvider.Google
                                tried = false
                            }
                            enabled = next
                        },
                        Modifier.testTag("web-search-enabled"),
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(stringResource(R.string.web_search_google_grounding_toggle))
                        if (grounding.available) {
                            if (provider != WebSearchProvider.Google) {
                                Text(
                                    stringResource(R.string.web_search_note_google),
                                    modifier = Modifier.padding(top = 2.dp),
                                    style = MaxType.Hint,
                                    color = MaxTheme.colors.ink3,
                                )
                            }
                        } else {
                            Text(
                                WebSearchCopy.groundingUnavailableMessage(grounding),
                                modifier = Modifier.padding(top = 2.dp).testTag("web-search-grounding-unavailable"),
                                style = MaxType.Hint,
                                color = MaxTheme.colors.ink3,
                            )
                        }
                    }
                    MaxSwitch(
                        checked = enabled && provider == WebSearchProvider.Google,
                        onCheckedChange = { next ->
                            if (next && grounding.available) {
                                enabled = true
                                provider = WebSearchProvider.Google
                                tried = false
                            } else if (!next && provider == WebSearchProvider.Google) {
                                enabled = false
                            }
                        },
                        modifier = Modifier.testTag("web-search-grounding-toggle"),
                        enabled = grounding.available,
                    )
                }
                GroupLabel(stringResource(R.string.web_search_provider), Modifier.padding(top = 8.dp))
                FlowRow(
                    Modifier.fillMaxWidth().testTag("web-search-provider"),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    WebSearchProvider.entries.forEach { p ->
                        val chipEnabled = p != WebSearchProvider.Google || grounding.available
                        SelectChip(
                            WebSearchCopy.name(p),
                            p == provider,
                            { if (chipEnabled) { provider = p; tried = false } },
                            Modifier.testTag("web-search-provider-${p.wire}"),
                            enabled = chipEnabled,
                        )
                    }
                }
                Text(
                    WebSearchCopy.note(provider), Modifier.padding(top = 8.dp).testTag("web-search-note"),
                    style = MaxType.Hint, color = MaxTheme.colors.ink3,
                )
                if (shows(WebSearchProvider.Problem.UnsupportedProvider)) {
                    Text(
                        WebSearchCopy.problem(provider, WebSearchProvider.Problem.UnsupportedProvider, grounding),
                        modifier = Modifier.padding(top = 4.dp).testTag("web-search-error"),
                        style = MaxType.Hint,
                        color = MaxTheme.colors.bad,
                    )
                }
                if (provider.needsEndpoint) {
                    val error = shows(WebSearchProvider.Problem.Endpoint)
                    MaxTextField(
                        entry.endpoint, { entries[provider] = entry.copy(endpoint = it); touched[provider to WebSearchProvider.Problem.Endpoint] = true },
                        Modifier.fillMaxWidth().padding(top = 8.dp).focusRequester(endpointFocus).testTag("web-search-endpoint"),
                        singleLine = true, isError = error,
                        label = { Text(WebSearchCopy.endpointLabel()) }, placeholder = { Text(WebSearchCopy.ENDPOINT_PLACEHOLDER) },
                        supportingText = if (error) ({ Text(WebSearchCopy.problem(provider, WebSearchProvider.Problem.Endpoint, grounding)) }) else null,
                    )
                }
                if (provider.takesKey) {
                    val error = shows(WebSearchProvider.Problem.Key)
                    MaxTextField(
                        entry.apiKey, { entries[provider] = entry.copy(apiKey = it); touched[provider to WebSearchProvider.Problem.Key] = true },
                        Modifier.fillMaxWidth().padding(top = 8.dp).focusRequester(keyFocus).testTag("web-search-key"),
                        singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        isError = error,
                        label = { Text(WebSearchCopy.keyLabel(provider)) },
                        supportingText = if (error) ({ Text(WebSearchCopy.problem(provider, WebSearchProvider.Problem.Key, grounding)) }) else null,
                    )
                    WebSearchCopy.keyPage(provider)?.let { page ->
                        // When there is no application that can open the web page openUri will throw an error: Do nothing at this time
                        TextButton({ runCatching { com.hmx.assistant.ui.openInBrowser(context, page) } }, Modifier.testTag("web-search-get-key")) { Text(stringResource(R.string.web_search_get_key)) }
                    }
                }
                // It turns out that there are two important points in that description: the key encryption is stored on the machine, and the result is treated as untrusted content.
                Text(
                    stringResource(R.string.web_search_privacy), Modifier.padding(top = 8.dp).testTag("web-search-privacy"),
                    style = MaxType.Hint, color = MaxTheme.colors.ink3,
                )
            }
        },
        confirmButton = {
            TextButton({
                when (problem) {
                    null -> onSave(config)
                    else -> {
                        tried = true
                        runCatching {
                            when (problem) {
                                WebSearchProvider.Problem.Key -> keyFocus.requestFocus()
                                WebSearchProvider.Problem.Endpoint -> endpointFocus.requestFocus()
                                WebSearchProvider.Problem.UnsupportedProvider -> Unit
                            }
                        }
                    }
                }
            }, Modifier.testTag("web-search-save")) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
