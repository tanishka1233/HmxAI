package com.hmx.assistant.settings

import com.hmx.assistant.i18n.ChineseTexts
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.settings.ui.models.AddForm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ProviderPresetsTest {
    @get:Rule val texts = ChineseTexts()

    private fun preset(label: String) = ProviderPresets.all.single { it.label == label }

    /** The addresses and names are not repeated (according to the address to identify the default); all in the cloud are https, and the plain text http is only for running on your own machine. */
    @Test fun urlsAreUniqueAndOnlySelfHostedUsePlainHttp() {
        val withUrl = ProviderPresets.all.filter { it.baseUrl.isNotEmpty() }
        assertEquals(withUrl.size, withUrl.map { it.baseUrl }.distinct().size)
        assertEquals(ProviderPresets.all.size, ProviderPresets.all.map { it.label }.distinct().size)
        withUrl.forEach { p ->
            if (p.selfHosted) assertTrue(p.label, p.baseUrl.startsWith("http://127.0.0.1:"))
            else assertTrue(p.label, p.baseUrl.startsWith("https://"))
            assertEquals(p, ProviderPresets.forBaseUrl(p.baseUrl))
        }
    }

    /** Services run by yourself: the address can be changed, Key can be left blank, and the name will still be the default name; the default cloud address cannot be changed, Key is required. */
    @Test fun selfHostedPresetsHaveEditableUrlAndOptionalKey() {
        val ollama = AddForm.of(preset("Ollama")).copy(baseUrl = "http://192.168.1.20:11434/v1")
        assertTrue(ollama.urlEditable)
        assertFalse(ollama.keyRequired)
        assertTrue("不填 Key 也能测试", ollama.canTest)
        assertEquals("Ollama", ollama.providerName)
        val openAi = AddForm.of(preset("OpenAI"))
        assertFalse(openAi.urlEditable)
        assertTrue(openAi.keyRequired)
        assertFalse(openAi.canTest)
        assertTrue(openAi.copy(apiKey = "sk").canTest)
    }

    /** If the host name matches, you can identify it (regardless of the path); services you run yourself and unrecognized addresses are not counted. */
    @Test fun presetByHost() {
        assertEquals("Gemini", ProviderPresets.forHost("https://generativelanguage.googleapis.com")?.label)
        assertEquals("Gemini", ProviderPresets.forHost(" https://generativelanguage.googleapis.com/v1beta/openai/ ")?.label)
        assertEquals("Anthropic", ProviderPresets.forHost("https://api.anthropic.com/v1")?.label)
        assertEquals("OpenAI", ProviderPresets.forHost("https://api.openai.com")?.label)
        assertEquals("DeepSeek", ProviderPresets.forHost("https://api.deepseek.com/v1")?.label)
        assertEquals("智谱", ProviderPresets.forHost("https://open.bigmodel.cn/api/paas/v4")?.label)
        assertEquals("智谱 Coding Plan", ProviderPresets.forHost("https://open.bigmodel.cn/api/coding/paas/v4")?.label)
        assertNull(ProviderPresets.forHost("https://models.example.com/v1"))
        assertNull(ProviderPresets.forHost("http://127.0.0.1:11434/v1"))
        assertNull(ProviderPresets.forHost("not a url"))
        // Every default that has an address and is not running by itself will recognize itself.
        ProviderPresets.all.filter { it.baseUrl.isNotEmpty() && !it.selfHosted }.forEach {
            assertEquals(it.label, ProviderPresets.forHost(it.baseUrl)?.label)
        }
    }

    /** Both model contexts of DeepSeek and V4 are 1M: when the window is compressed according to the old default 64k, the prefix is frequently rewritten, and the entire prefix cache is invalidated. */
    @Test fun deepSeekPresetUsesTheFullWindow() {
        val deepseek = preset("DeepSeek")
        assertEquals(1_000_000, deepseek.capabilities.contextTokens)
        assertFalse(deepseek.capabilities.vision)
    }

    /** The preset thinking gears only come from the official documentation: DeepSeek's reasoning_effort possible values ​​are none/low/high/max (none related to thinking), and the alias is not preset. */
    @Test fun reasoningLevelsAreCuratedAndOfficialOnly() {
        assertEquals(listOf("none", "low", "high", "max"), preset("DeepSeek").reasoningLevels)
        // Stores that have not been verified will not be preset, and the stalls will still not appear on the interface (see ReasoningOptions)
        ProviderPresets.all.filter { it.label != "DeepSeek" }.forEach { p ->
            assertEquals(p.label, emptyList<String>(), p.reasoningLevels)
        }
    }

    @Test fun openCodeZenAndGoUseDistinctEndpointsAndOnlyGoRequiresSessionHeader() {
        val zen = preset("OpenCode Zen")
        val go = preset("OpenCode Go")
        assertEquals(ProviderConfig.Kind.OpenAiCompat, zen.kind)
        assertEquals("https://opencode.ai/inference/openai/v1", zen.baseUrl)
        assertNull(zen.sessionHeader)
        assertTrue(zen.familyTokens.isEmpty())
        assertEquals("x-opencode-session", go.sessionHeader)
        assertEquals(zen, ProviderPresets.forHost("https://opencode.ai/inference/openai/v1/models"))
        assertEquals(go, ProviderPresets.forHost("https://opencode.ai/zen/go/v1/models"))
    }

    @Test fun openDesignGoUsesTheCompatibleEndpointAndRequiresTheUsersKey() {
        val go = preset("OpenDesign Go")
        assertEquals(ProviderConfig.Kind.OpenAiCompat, go.kind)
        assertEquals("https://amr-link.open-design.ai/v1", go.baseUrl)
        assertTrue(go.familyTokens.isEmpty())
        assertEquals(go, ProviderPresets.forHost("https://amr-link.open-design.ai/v1/models"))
        val form = AddForm.of(go)
        assertTrue(form.keyRequired)
        assertFalse(form.canTest)
        assertTrue(form.copy(apiKey = "test-key").canTest)
    }

    /** The Coding Plan of Key and the standard API are not universal; the address must fall on the official separate OpenAI compatible endpoint. */
    @Test fun codingPlanUsesItsOwnDocumentedEndpoint() {
        val standard = preset("智谱")
        val coding = preset("智谱 Coding Plan")
        assertEquals("https://open.bigmodel.cn/api/coding/paas/v4", coding.baseUrl)
        assertEquals(ProviderConfig.Kind.OpenAiCompat, coding.kind)
        assertNotEquals(standard.baseUrl, coding.baseUrl)
    }

    /** Cloudflare Workers AI The default requires the user to replace {account_id}, the address is editable, and the actual endpoint can be matched according to the template. */
    @Test fun cloudflarePresetRequiresAccountIdAndHasEditableUrl() {
        val cf = preset("Cloudflare Workers AI")
        assertEquals(ProviderConfig.Kind.OpenAiCompat, cf.kind)
        assertTrue(cf.capabilities.vision)
        assertTrue(cf.familyTokens.contains("llama-3.3"))
        assertTrue(cf.urlEditable)

        val form = AddForm.of(cf)
        assertTrue(cf.urlEditable)
        assertTrue(form.isCloudflare)
        assertFalse("Cloudflare 单独展示 Account ID 输入项，隐藏原始 URL 输入框", form.urlEditable)
        assertTrue(form.keyRequired)
        assertEquals(tr(com.hmx.assistant.R.string.model_url_account_id), form.urlProblem)
        assertFalse(form.canTest)

        val filledForm = form.copy(
            baseUrl = "https://api.cloudflare.com/client/v4/accounts/test_account_id_123/ai/v1",
            apiKey = "test_key",
        )
        assertNull(filledForm.urlProblem)
        assertTrue(filledForm.canTest)

        assertEquals(cf, ProviderPresets.forBaseUrl("https://api.cloudflare.com/client/v4/accounts/test_account_id_123/ai/v1"))
        assertEquals(cf, ProviderPresets.forHost("https://api.cloudflare.com/client/v4/accounts/test_account_id_123/ai/v1"))
    }
}
