package com.hmx.assistant.chat.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hmx.assistant.ChineseUi
import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.ListedModel
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.settings.AesGcmKeyCipher
import com.hmx.assistant.settings.ModelChoice
import com.hmx.assistant.settings.Provider
import com.hmx.assistant.settings.ProviderConfig
import com.hmx.assistant.settings.ProviderStore
import com.hmx.assistant.settings.connect
import com.hmx.assistant.settings.ensureConfig
import com.hmx.assistant.ui.theme.MaxTheme
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.KeyGenerator
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/**
 * Usage panel text: When the main model is selected, the balance of the current model and its service provider is displayed. Click "View Token Usage" to close the panel and jump;
 * When this dialog specifies the main model separately, the dialog's own model is displayed.
 */
@RunWith(AndroidJUnit4::class)
class ConversationUsageContentDeviceTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val caps = Capabilities(toolCalls = true, vision = false, contextTokens = 64_000, reasoning = false)
    private val dismissed = AtomicBoolean(false)
    private val opened = AtomicBoolean(false)

    private fun store(): ProviderStore {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        return ProviderStore(tmp.root, AesGcmKeyCipher { key })
    }

    /** Connect to a service provider that only hangs one model; return (service provider, model configuration id). */
    private fun ProviderStore.oneModel(name: String, host: String, model: String): Pair<Provider, String> {
        val p = connect(name, ProviderConfig.Kind.OpenAiCompat, "https://$host.test/v1", "key", listOf(ListedModel(model)))
        return p to ensureConfig(p.id, model, caps)!!
    }

    private fun show(store: ProviderStore?) {
        compose.setContent {
            MaxTheme(dark = false) {
                ConversationUsageContent(null, onDismiss = { dismissed.set(true) }, onOpenUsage = { opened.set(true) }, store = store)
            }
        }
    }

    @Test
    fun selectedMainModelShowsItsProviderAllowanceAndTheLinkJumpsToUsage() {
        val s = store()
        val provider = s.connect("测试服务商", ProviderConfig.Kind.OpenAiCompat, "https://example.test/v1", "key-1",
            listOf(ListedModel("m-x")))
        assertTrue(s.use(ModelRole.Main, provider.id, "m-x", caps))
        show(s)
        compose.onNodeWithText("当前模型").assertIsDisplayed()
        compose.onNodeWithText("测试服务商").assertIsDisplayed()
        // The service provider address in the temporary directory cannot be connected to the balance query: mark "Not connected to the balance query" as it is, and do not guess a number.
        compose.onNodeWithText("未接入额度查询").assertIsDisplayed()
        compose.onNodeWithTag("conversation-usage-open-detail").assertIsDisplayed().performClick()
        assertTrue(dismissed.get())
        assertTrue(opened.get())
    }

    @Test
    fun conversationOverrideShowsTheConversationsOwnModelNotTheGlobalOne() {
        val s = store()
        val global = s.oneModel("全局服务商", "global", "m-x").first
        assertTrue(s.use(ModelRole.Main, global.id, "m-x", caps))
        val ownConfig = s.oneModel("本对话服务商", "own", "m-y").second
        val override = mutableStateOf<ModelChoice?>(null)
        compose.setContent {
            MaxTheme(dark = false) {
                ConversationUsageContent(null, onDismiss = {}, onOpenUsage = {}, store = s, mainOverride = override.value)
            }
        }

        // Follow the global: Display the global main model and its service providers
        compose.onNodeWithText("m-x").assertIsDisplayed()
        compose.onNodeWithText("全局服务商").assertIsDisplayed()
        // This dialogue is separately specified in the main model entrance. The m-y: panel is then replaced with it and its service provider, and the global one no longer appears.
        compose.runOnIdle { override.value = ModelChoice.Model(ownConfig) }
        compose.onNodeWithText("m-y").assertIsDisplayed()
        compose.onNodeWithText("本对话服务商").assertIsDisplayed()
        compose.onNodeWithText("m-x").assertDoesNotExist()
        compose.onNodeWithText("全局服务商").assertDoesNotExist()
    }

    @Test
    fun withoutAMainModelTheSectionHidesButTheUsageLinkStays() {
        show(store())
        compose.onNodeWithText("当前模型").assertDoesNotExist()
        compose.onNodeWithTag("conversation-usage-open-detail").assertIsDisplayed()
    }
}
