package com.hmx.assistant.settings.ui.models

import com.hmx.assistant.core.model.ListFailure
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.i18n.ChineseTexts
import com.hmx.assistant.settings.AesGcmKeyCipher
import com.hmx.assistant.settings.ProviderConfig
import com.hmx.assistant.settings.ProviderPresets
import com.hmx.assistant.settings.ProviderStore
import com.hmx.assistant.settings.configFor
import com.hmx.assistant.settings.connect
import javax.crypto.KeyGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Verify directory requests against local services and model test calls individually confirmed by the user. */
class ModelSetupNetworkTest {
    @get:Rule val texts = ChineseTexts()
    @get:Rule val tmp = TemporaryFolder()

    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val server = MockWebServer().also { it.start() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun stop() {
        scope.cancel()
        server.shutdown()
    }

    private fun modelList(vararg ids: String): MockResponse {
        val models = ids.joinToString(",") { """{"id":"$it"}""" }
        return MockResponse().setHeader("Content-Type", "application/json")
            .setBody("""{"object":"list","data":[$models]}""")
    }

    private fun setUp(kind: ProviderConfig.Kind = ProviderConfig.Kind.OpenAiCompat): Pair<ProviderStore, ModelSetupViewModel> {
        val store = ProviderStore(tmp.root, AesGcmKeyCipher { key }, userAgent = "Mika/1.2.3")
        val vm = ModelSetupViewModel(store, scope, io = Dispatchers.IO)
        vm.selectPreset(ProviderPresets.custom.label)
        vm.setKind(kind)
        vm.setBaseUrl(server.url("/").toString().trimEnd('/'))
        vm.setApiKey("sk")
        return store to vm
    }

    private fun ModelSetupViewModel.testAndWait() = runBlocking {
        testAndSave()
        withTimeout(15_000) { state.first { it.form.test != ListState.Running } }
    }

    @Test fun missingCatalogNeverFallsBackToAChatRequest() {
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(404))
        val (store, vm) = setUp()
        vm.testAndWait()
        assertTrue(vm.state.value.form.noList)
        assertTrue(store.providers.value.isEmpty())
        vm.setModel("manual-model")
        vm.testAndWait()
        assertTrue(vm.state.value.form.noList)
        assertTrue(store.providers.value.isEmpty())
        assertTrue(store.list().isEmpty())

        runBlocking {
            vm.saveWithoutTest()
            // The form may be hidden as soon as the first provider appears; save the hand-filled model and reset the form before returning to Idle.
            withTimeout(15_000) { vm.state.first { !it.showForm && it.form.test == ListState.Idle } }
        }
        val saved = store.providers.value.single()
        assertEquals(setOf("manual-model"), saved.typedModels)
        assertTrue(saved.verifiedModels.isEmpty())
        assertNull(store.roles.value.main)
        assertEquals(listOf("/models", "/models"), List(server.requestCount) { server.takeRequest().path })
    }

    private fun toolCall(): MockResponse = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
        "data: {\"type\":\"response.output_item.done\",\"item\":{\"type\":\"function_call\",\"call_id\":\"c1\",\"name\":\"get_time\",\"arguments\":\"{}\"}}\n\n" +
            "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}\n\n",
    )

    private fun rejected(): MockResponse = MockResponse().setResponseCode(400)
        .setHeader("Content-Type", "application/json").setBody("""{"error":{"message":"bad request"}}""")

    private fun ModelSetupViewModel.pickAndWait(role: ModelRole, providerId: String, model: String) = runBlocking {
        pick(role, providerId, model)
        withTimeout(15_000) { state.first { it.manualPick[providerId] != ListState.Running } }
    }

    /**
     * When there is already a main model, the saving service provider will only send GET once; after that, each time the main model is changed, only one request will be sent to that model, and the original main model will not change if it is not passed;
     * No more requests will be made for verified models.
     */
    @Test fun savingWithAMainSendsOnlyTheCatalogRequestAndEachMainChoiceProbesOnce() {
        server.enqueue(modelList("gpt-x", "gpt-y", "tts-z"))
        server.enqueue(toolCall())
        server.enqueue(rejected())
        val (store, vm) = setUp(ProviderConfig.Kind.OpenAiResponses)
        val other = store.connect("Other", ProviderConfig.Kind.OpenAiCompat, "https://other.test/v1", "k", emptyList())
        assertTrue(store.use(ModelRole.Main, other.id, "old-main", ProviderPresets.custom.capabilities))
        vm.testAndWait()
        val saved = store.providers.value.first { it.id != other.id }
        assertEquals(listOf("gpt-x", "gpt-y", "tts-z"), saved.models.orEmpty().map { it.id })
        assertEquals("old-main", store.configFor(ModelRole.Main)?.model)
        assertEquals(1, server.requestCount)

        vm.pickAndWait(ModelRole.Main, saved.id, "gpt-y")
        assertEquals("gpt-y", store.configFor(ModelRole.Main)?.model)
        assertEquals(setOf("gpt-y"), store.provider(saved.id)?.verifiedModels)
        vm.pickAndWait(ModelRole.Main, saved.id, "gpt-x")
        assertTrue(vm.state.value.manualPick[saved.id] is ListState.Failed)
        assertEquals("没通过不换", "gpt-y", store.configFor(ModelRole.Main)?.model)

        val requests = List(server.requestCount) { server.takeRequest() }
        assertEquals(listOf("GET /models", "POST /responses", "POST /responses"), requests.map { "${it.method} ${it.path}" })
        assertTrue(requests.all { it.getHeader("Authorization") == "Bearer sk" })
        assertTrue(requests[1].body.readUtf8().contains("\"model\":\"gpt-y\""))
        assertTrue(requests[2].body.readUtf8().contains("\"model\":\"gpt-x\""))
    }

    /** The hand-filled lightweight model sends a test call to that model; if it fails, the original lightweight model does not move. */
    @Test fun typedLightModelIsProbedOnceAndRejectedOnFailure() {
        server.enqueue(modelList("gpt-x"))
        server.enqueue(rejected())
        val (store, vm) = setUp(ProviderConfig.Kind.OpenAiResponses)
        val other = store.connect("Other", ProviderConfig.Kind.OpenAiCompat, "https://other.test/v1", "k", emptyList())
        assertTrue(store.use(ModelRole.Main, other.id, "old-main", ProviderPresets.custom.capabilities))
        assertTrue(store.use(ModelRole.Light, other.id, "old-light", ProviderPresets.custom.capabilities))
        vm.testAndWait()
        val saved = store.providers.value.first { it.id != other.id }
        runBlocking {
            vm.pickManual(ModelRole.Light, saved.id, "gpt-typo")
            withTimeout(15_000) { vm.state.first { it.manualPick[saved.id] is ListState.Failed } }
        }
        assertEquals("old-light", store.configFor(ModelRole.Light)?.model)
        val requests = List(server.requestCount) { server.takeRequest() }
        assertEquals(listOf("GET /models", "POST /responses"), requests.map { "${it.method} ${it.path}" })
        assertTrue(requests.last().body.readUtf8().contains("\"model\":\"gpt-typo\""))
    }

    /** The first company does not have a main model yet: when the recommended model fails, the service provider still saves the main model and only issues a trial call. */
    @Test fun failedFirstProbeKeepsTheProviderWithoutAMain() {
        server.enqueue(modelList("gpt-x", "gpt-y"))
        server.enqueue(rejected())
        val (store, vm) = setUp(ProviderConfig.Kind.OpenAiResponses)
        vm.testAndWait()
        val saved = store.providers.value.single()
        assertNull(store.roles.value.main)
        assertTrue(saved.verifiedModels.isEmpty())
        assertEquals(saved.id, vm.state.value.pickToProbe)
        assertTrue(vm.state.value.probeNote.orEmpty().isNotEmpty())
        val requests = List(server.requestCount) { server.takeRequest() }
        assertEquals(listOf("GET /models", "POST /responses"), requests.map { "${it.method} ${it.path}" })
        assertTrue(requests.last().body.readUtf8().contains("\"model\":\"gpt-x\""))
    }

    @Test fun badKeyIsAKeyErrorAndNothingIsSaved() {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"invalid api key"}}"""))
        val (store, vm) = setUp()
        vm.testAndWait()
        assertEquals(ListState.Failed(ListFailure.Auth.text), vm.state.value.form.test)
        assertFalse(vm.state.value.form.noList)
        assertTrue(store.providers.value.isEmpty())
        assertEquals(listOf("/models"), List(server.requestCount) { server.takeRequest().path })
    }

    /** The first company does not have a main model yet: it only sends a test call to the recommended model (using its own interface), and it becomes the main model; then it tests only the confirmed one. */
    @Test fun firstProviderProbesOnlyTheRecommendedResponsesModel() {
        server.enqueue(modelList("gpt-x", "gpt-y"))
        server.enqueue(toolCall())
        server.enqueue(toolCall())
        val (store, vm) = setUp(ProviderConfig.Kind.OpenAiResponses)
        vm.testAndWait()
        val saved = store.providers.value.single()
        assertEquals("gpt-x", store.configFor(ModelRole.Main)?.model)
        assertEquals(ProviderConfig.Kind.OpenAiResponses, store.configFor(ModelRole.Main)?.kind)
        assertEquals(setOf("gpt-x"), saved.verifiedModels)
        assertEquals(2, server.requestCount)
        runBlocking {
            vm.retestModel(saved.id, "gpt-x")
            withTimeout(15_000) { vm.state.first { it.retest.isEmpty() && server.requestCount == 3 } }
        }

        val requests = List(server.requestCount) { server.takeRequest() }
        assertEquals(listOf("/models", "/responses", "/responses"), requests.map { it.path })
        assertTrue(requests.all { it.getHeader("Authorization") == "Bearer sk" })
        val bodies = requests.drop(1).map { it.body.readUtf8() }
        assertTrue(bodies.all { it.contains("\"model\":\"gpt-x\"") && it.contains("\"name\":\"get_time\"") })
    }
}
