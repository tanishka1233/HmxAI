package com.hmx.assistant.chat

import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.GroupMember
import com.hmx.assistant.core.model.ListedModel
import com.hmx.assistant.core.model.ModelGroup
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.settings.AesGcmKeyCipher
import com.hmx.assistant.settings.ModelChoice
import com.hmx.assistant.settings.Provider
import com.hmx.assistant.settings.ProviderConfig
import com.hmx.assistant.settings.ProviderStore
import com.hmx.assistant.settings.RoleChoices
import com.hmx.assistant.settings.connect
import com.hmx.assistant.settings.ensureConfig
import com.hmx.assistant.settings.saveGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

/** Analysis of the "Current Model" area of ​​the usage panel: which path should be taken by specific models, model groups, and unselected main models; follow the dialogue when specifying the main model alone in this dialog. */
class CurrentModelAllowanceTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun caps(tools: Boolean = true) = Capabilities(toolCalls = tools, vision = false, contextTokens = 64_000, reasoning = false)
    private fun provider(id: String, name: String = id) = Provider(id = id, name = name, kind = ProviderConfig.Kind.OpenAiCompat, baseUrl = "https://$id.example.com")
    private fun config(id: String, providerId: String, name: String = "", model: String = "$id-model") =
        ProviderConfig(id = id, kind = ProviderConfig.Kind.OpenAiCompat, baseUrl = "https://$providerId.example.com", model = model, capabilities = caps(), name = name, providerId = providerId)

    private val providers = listOf(provider("p1", "DeepSeek"), provider("p2", "Kimi"), provider("p3", "智谱"))

    @Test fun concreteModelShowsItsModelIdAndOnlyItsProvider() {
        // The display caliber is the same as the model row in the settings: use model identification; name does not look (use() The built configuration name is the service provider name)
        val info = currentModelAllowance(
            RoleChoices(main = "c1"), listOf(config("c1", "p1", name = "服务商起的名字")), emptyList(), providers,
        )
        assertEquals(CurrentModelAllowance("c1-model", listOf(providers[0])), info)
    }

    @Test fun groupShowsItsNameAndDistinctProvidersOfEnabledMembers() {
        val group = ModelGroup(
            id = "g1", name = "备份组", strategy = com.hmx.assistant.core.model.GroupStrategy.Failover,
            members = listOf(
                GroupMember("c1", enabled = true),
                GroupMember("c2", enabled = true),
                GroupMember("c3", enabled = true),
                GroupMember("c4", enabled = false),
                GroupMember("missing", enabled = true),
            ),
        )
        // c1, c2 belong to the same p1, and they will be reunited as a family; c3 is p2; disabled c4(p3) and members whose configuration cannot be found are not counted
        val info = currentModelAllowance(
            RoleChoices(mainGroup = "g1"),
            listOf(config("c1", "p1"), config("c2", "p1"), config("c3", "p2"), config("c4", "p3")),
            listOf(group), providers,
        )
        assertEquals(CurrentModelAllowance("备份组", listOf(providers[0], providers[1])), info)
    }

    @Test fun noMainModelHidesTheSection() {
        assertNull(currentModelAllowance(RoleChoices(), emptyList(), emptyList(), providers))
        assertNull(currentModelAllowance(RoleChoices(), listOf(config("c1", "p1")), emptyList(), providers))
    }

    @Test fun staleReferencesFallBackToNothing() {
        // If the configuration has been deleted (not in configs) or the service provider no longer exists (prune), it will not be displayed, and the old balance will not be used to mislead.
        assertNull(currentModelAllowance(RoleChoices(main = "gone"), emptyList(), emptyList(), providers))
        val info = currentModelAllowance(
            RoleChoices(main = "c1"), listOf(config("c1", "gone-provider")), emptyList(), providers,
        )
        assertNull(info)
        assertNull(currentModelAllowance(RoleChoices(mainGroup = "gone"), emptyList(), emptyList(), providers))
    }

    // ---- Main model selection for this dialog (main model entrance above the input box) ----

    private fun store() = ProviderStore(tmp.root, AesGcmKeyCipher { key })

    /** Connect to a service provider and list its models without selecting any usage. */
    private fun connected(s: ProviderStore, name: String, host: String, vararg models: String): Provider =
        s.connect(name, ProviderConfig.Kind.OpenAiCompat, "https://$host.test/v1", "key", models.map { ListedModel(it) })

    /** A service provider that only hangs one model easily builds the model configuration; return (service provider, configuration id). */
    private fun ownModel(s: ProviderStore, name: String, host: String, model: String, tools: Boolean = true): Pair<Provider, String> {
        val p = connected(s, name, host, model)
        return p to s.ensureConfig(p.id, model, caps(tools))!!
    }

    @Test fun conversationOverrideReplacesTheGlobalMainModel() {
        val s = store()
        val global = connected(s, "全局服务商", "global", "m-a")
        assertTrue(s.use(ModelRole.Main, global.id, "m-a", caps()))
        val (own, ownConfig) = ownModel(s, "本对话服务商", "own", "m-b")

        // Follow the global: still display the global main model and its service providers
        assertEquals(CurrentModelAllowance("m-a", listOf(global)), currentModelAllowance(s))
        assertEquals(CurrentModelAllowance("m-a", listOf(global)), currentModelAllowance(s, null))
        // This dialog specifies another model separately: it and its service provider are displayed, and the global one does not appear.
        assertEquals(CurrentModelAllowance("m-b", listOf(own)), currentModelAllowance(s, ModelChoice.Model(ownConfig)))
    }

    @Test fun conversationGroupOverrideShowsTheGroupAndItsProviders() {
        val s = store()
        val global = connected(s, "全局服务商", "global", "m-a")
        assertTrue(s.use(ModelRole.Main, global.id, "m-a", caps()))
        val kimi = connected(s, "Kimi", "kimi", "k1", "k2")
        val deepseek = connected(s, "DeepSeek", "deepseek", "d1")
        val k1 = s.ensureConfig(kimi.id, "k1", caps())!!
        val k2 = s.ensureConfig(kimi.id, "k2", caps())!!
        val d1 = s.ensureConfig(deepseek.id, "d1", caps())!!
        assertTrue(s.saveGroup(ModelGroup("g", "本对话的组", members = listOf(GroupMember(k1), GroupMember(k2), GroupMember(d1)))))

        // Group name + enable member service provider deduplication: two members of Kimi are considered one family
        assertEquals(CurrentModelAllowance("本对话的组", listOf(kimi, deepseek)), currentModelAllowance(s, ModelChoice.Group("g")))
    }

    @Test fun invalidConversationOverrideFallsBackToTheGlobalMainModel() {
        val s = store()
        val global = connected(s, "全局服务商", "global", "m-a")
        assertTrue(s.use(ModelRole.Main, global.id, "m-a", caps()))
        val (_, noTools) = ownModel(s, "不支持工具的", "notools", "m-c", tools = false)

        // The pointed configuration no longer exists (Key was deleted, the configuration was cleared), the group no longer exists, or that model cannot be the main model:
        // The next task of this dialogue will actually use the global main model, and it must also be displayed on the panel.
        val expected = CurrentModelAllowance("m-a", listOf(global))
        assertEquals(expected, currentModelAllowance(s, ModelChoice.Model("gone")))
        assertEquals(expected, currentModelAllowance(s, ModelChoice.Group("gone")))
        assertEquals(expected, currentModelAllowance(s, ModelChoice.Model(noTools)))
    }

    @Test fun conversationOverrideCountsEvenWithoutAGlobalMainModel() {
        val s = store()
        val (own, ownConfig) = ownModel(s, "本对话服务商", "own", "m-b")

        // This area is not originally displayed when no main model is selected globally; this dialog specifies a usable one, which is the model to be used in this dialog.
        assertNull(currentModelAllowance(s))
        assertEquals(CurrentModelAllowance("m-b", listOf(own)), currentModelAllowance(s, ModelChoice.Model(ownConfig)))
    }
}
