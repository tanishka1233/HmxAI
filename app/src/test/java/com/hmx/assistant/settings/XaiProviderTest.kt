package com.hmx.assistant.settings

import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.ListedModel
import com.hmx.assistant.core.model.ModelListResult
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.core.model.oauth.AccountSession
import com.hmx.assistant.core.model.oauth.XaiAuth
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.KeyGenerator

/** The subscription login is stored in the same encrypted file as API Key. When using the column model, an access token is used and the token is not written into the configuration. */
class XaiProviderTest {
    @get:Rule val tmp = TemporaryFolder()

    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val caps = Capabilities(toolCalls = true, vision = false, contextTokens = 128_000, reasoning = true)

    private fun store(lister: suspend (ProviderConfig.Kind, String, String?, Map<String, String>) -> ModelListResult = { _, _, _, _ ->
        ModelListResult.Ok(emptyList())
    }) = ProviderStore(tmp.root, AesGcmKeyCipher { key }, modelLister = lister)

    @Test fun xaiSessionIsEncryptedAndListingUsesTheAccessToken() = runTest {
        val calls = mutableListOf<Triple<ProviderConfig.Kind, String, String?>>()
        val s = store { kind, url, token, _ ->
            calls += Triple(kind, url, token)
            ModelListResult.Ok(listOf(ListedModel("grok-4")))
        }
        val session = AccountSession(
            provider = XaiAuth.PROVIDER, accountId = "u", label = "a@b.test",
            accessToken = "xai-access-SECRET", refreshToken = "xai-refresh-SECRET",
            expiresAtMs = System.currentTimeMillis() + 3_600_000, apiBase = XaiAuth.API_BASE, clientId = XaiAuth.CLIENT_ID,
            issuer = XaiAuth.ISSUER,
        )
        val p = s.connectAccount(session, listOf(ListedModel("grok-4")))
        assertEquals(ProviderConfig.Kind.Xai, p.kind)
        assertEquals(ProviderStore.XAI_NAME, p.name)
        assertEquals(XaiAuth.API_BASE, p.baseUrl)
        assertEquals(session, s.accountSession(p.id))
        tmp.root.walk().filter(File::isFile).forEach { f ->
            assertFalse(f.name, f.readText().contains("SECRET"))
        }
        s.listModels(p)
        assertEquals(Triple(ProviderConfig.Kind.Xai, XaiAuth.API_BASE, "xai-access-SECRET"), calls.single())
        assertTrue(s.use(ModelRole.Main, p.id, "grok-4", caps))
        // Log in again to update the same company
        s.connectAccount(session.copy(accessToken = "xai-access-2"), listOf(ListedModel("grok-4")))
        assertEquals(1, s.providers.value.count { it.kind == ProviderConfig.Kind.Xai })
        s.signOutAccount(p.id)
        assertFalse(s.accountSession(p.id)!!.signedIn)
        assertEquals("a@b.test", s.accountSession(p.id)!!.label)
    }
}
