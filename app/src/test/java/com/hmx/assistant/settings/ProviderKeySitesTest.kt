package com.hmx.assistant.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProviderKeySitesTest {

    @Test
    fun `已知服务商按主机名给出官方 Key 申请页`() {
        assertEquals("https://platform.deepseek.com/api_keys", ProviderKeySites.forBaseUrl("https://api.deepseek.com"))
        assertEquals("https://platform.openai.com/api-keys", ProviderKeySites.forBaseUrl("https://api.openai.com/v1"))
        assertEquals("https://aistudio.google.com/app/apikey", ProviderKeySites.forBaseUrl("https://generativelanguage.googleapis.com"))
        assertEquals("https://console.anthropic.com/settings/keys", ProviderKeySites.forBaseUrl("https://api.anthropic.com"))
        assertEquals("https://opencode.ai/console", ProviderKeySites.forBaseUrl("https://opencode.ai/inference/openai/v1"))
        assertEquals("https://opencode.ai/console", ProviderKeySites.forBaseUrl("https://opencode.ai/zen/go/v1"))
        assertEquals("https://console.groq.com/keys", ProviderKeySites.forBaseUrl("https://api.groq.com/openai/v1"))
    }

    @Test
    fun `同一主机路径不同也认`() {
        // The official address and path filled in in the custom form are different from the default, and they are also recognized by the host.
        assertEquals("https://platform.deepseek.com/api_keys", ProviderKeySites.forBaseUrl("https://api.deepseek.com/v1"))
    }

    @Test
    fun `认不出的地址不给链接`() {
        assertNull(ProviderKeySites.forBaseUrl("https://llm.example.com/v1"))
        assertNull(ProviderKeySites.forBaseUrl("http://127.0.0.1:11434/v1"))
        assertNull(ProviderKeySites.forBaseUrl(""))
        assertNull(ProviderKeySites.forBaseUrl("not a url"))
    }

    @Test
    fun `每个云服务商预设都能认出申请页`() {
        // Official Key The application page has not yet confirmed the default: explicit exemption. Once confirmed, the mapping will be added and removed from here.
        val unmapped = setOf("OpenDesign Go", "OpenCode Go")
        // Self-built (local address) and customized (empty address) are not included; the mapping table follows the preset list, if it is missing, it will fail.
        val missing = ProviderPresets.all
            .filter { !it.selfHosted && it.baseUrl.isNotEmpty() }
            .filter { it.label !in unmapped }
            .filter { ProviderKeySites.forBaseUrl(it.baseUrl) == null }
            .map { it.label }
        assertEquals("以下预设缺官方 Key 申请页映射: $missing", emptyList<String>(), missing)
    }
}
