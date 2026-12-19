package com.hmx.assistant.opencode

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OpenCodeCredentialSyncTest {
    private lateinit var server: MockWebServer
    private lateinit var endpoint: OpenCodeEndpoint
    private lateinit var client: OpenCodeClient
    private lateinit var sync: OpenCodeCredentialSync

    private val key = "sk-zen-test-secret-1234567890"
    private val oldKey = "sk-zen-old-secret-0987654321"

    @Before fun setUp() {
        server = MockWebServer().also { it.start() }
        endpoint = OpenCodeEndpoint(server.url("/").toString().trimEnd('/'), "loop-pass")
        client = OpenCodeClient(null, OkHttpClient(), fixed = endpoint)
        sync = OpenCodeCredentialSync(client)
    }

    @After fun tearDown() { server.shutdown() }

    private fun credential(
        id: String,
        integrationID: String = "opencode",
        label: String = OpenCodeCredentialSync.CREDENTIAL_LABEL,
        active: Boolean,
        valueType: String = "key",
        secret: String? = null,
    ): String {
        val value = when (valueType) {
            "key" -> """{"type":"key","key":"$secret"}"""
            else -> """{"type":"$valueType","methodID":"m","access":"server-secret"}"""
        }
        return """{"id":"$id","integrationID":"$integrationID","label":"$label","active":$active,"value":$value}"""
    }

    private fun credentialsBody(vararg entries: String): String = """{"data":[${entries.joinToString(",")}]}"""

    private fun assertBasic(requestPathRequest: okhttp3.mockwebserver.RecordedRequest) {
        assertEquals(Credentials.basic("opencode", "loop-pass"), requestPathRequest.getHeader("Authorization"))
    }

    @Test fun forwardsKeyThroughOfficialEndpointAndReusesSyncedState() = runBlocking {
        server.enqueue(MockResponse().setBody(credentialsBody()))
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setBody(credentialsBody(credential("cred_1", active = true, secret = key))))

        sync.sync(endpoint, key)

        val status = sync.status.value
        assertEquals(OpenCodeCredentialStateKind.SYNCED, status.kind)
        assertNull(status.failure)
        assertNull(status.message)
        assertFalse(status.toString().contains(key))

        val list = server.takeRequest()
        assertEquals("GET", list.method)
        assertEquals("/api/credential", list.path)
        assertBasic(list)

        val connect = server.takeRequest()
        assertEquals("POST", connect.method)
        assertEquals("/api/integration/opencode/connect/key", connect.path)
        assertBasic(connect)
        val body = Json.parseToJsonElement(connect.body.readUtf8()) as JsonObject
        assertEquals(key, body["key"]?.jsonPrimitive?.content)
        assertEquals(OpenCodeCredentialSync.CREDENTIAL_LABEL, body["label"]?.jsonPrimitive?.content)
        assertNull(body["answer"])

        val verify = server.takeRequest()
        assertEquals("GET", verify.method)
        assertEquals("/api/credential", verify.path)

        // Repeated requests for the same server and key are a local no-op: no duplicate credential or extra HTTP.
        sync.sync(endpoint, key)
        assertEquals(3, server.requestCount)
    }

    @Test fun credentialParserReducesSecretToFingerprint() {
        val parsed = OpenCodeJson.credential(
            OpenCodeJson.parseObject(credential("cred_1", active = true, secret = key))!!,
        )!!
        assertEquals("cred_1", parsed.id)
        assertEquals("opencode", parsed.integrationID)
        assertEquals(OpenCodeCredentialSync.CREDENTIAL_LABEL, parsed.label)
        assertTrue(parsed.active)
        assertEquals("key", parsed.type)
        assertEquals(OpenCodeSecret.fingerprint(key), parsed.keyFingerprint)
        assertEquals(64, parsed.keyFingerprint!!.length)
        assertFalse(parsed.toString().contains(key))

        val oauth = OpenCodeJson.credential(
            OpenCodeJson.parseObject(credential("cred_2", active = false, valueType = "oauth"))!!,
        )!!
        assertEquals("oauth", oauth.type)
        assertNull(oauth.keyFingerprint)
        assertFalse(oauth.toString().contains("server-secret"))
    }

    @Test fun reusesActiveMatchingCredentialAndRemovesOnlyMaxLabeledStaleEntry() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                credentialsBody(
                    credential("cred_active", active = true, secret = key),
                    credential("cred_stale", active = false, secret = oldKey),
                    credential("cred_user", label = "My own key", active = false, secret = "user-key"),
                    credential("cred_other", integrationID = "other", active = false, secret = key),
                ),
            ),
        )
        server.enqueue(MockResponse().setResponseCode(204))

        sync.sync(endpoint, key)

        assertEquals(OpenCodeCredentialStateKind.SYNCED, sync.status.value.kind)
        assertEquals(2, server.requestCount)
        assertEquals("GET", server.takeRequest().method)
        val delete = server.takeRequest()
        assertEquals("DELETE", delete.method)
        assertEquals("/api/credential/cred_stale", delete.path)
    }

    @Test fun activatesExistingMatchingCredentialOnRotationWithoutCreatingDuplicate() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                credentialsBody(
                    credential("cred_old", active = true, secret = oldKey),
                    credential("cred_new", active = false, secret = key),
                ),
            ),
        )
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setResponseCode(204))

        sync.sync(endpoint, key)

        assertEquals(OpenCodeCredentialStateKind.SYNCED, sync.status.value.kind)
        assertEquals(3, server.requestCount)
        val list = server.takeRequest()
        assertEquals("GET", list.method)
        val activate = server.takeRequest()
        assertEquals("POST", activate.method)
        assertEquals("/api/credential/cred_new/activate", activate.path)
        val stale = server.takeRequest()
        assertEquals("DELETE", stale.method)
        assertEquals("/api/credential/cred_old", stale.path)
    }

    @Test fun connectsRotatedKeyAndRemovesOldManagedCredentialOnly() = runBlocking {
        server.enqueue(MockResponse().setBody(credentialsBody(credential("cred_old", active = true, secret = oldKey))))
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(
            MockResponse().setBody(
                credentialsBody(
                    credential("cred_old", active = false, secret = oldKey),
                    credential("cred_new", active = true, secret = key),
                    credential("cred_user", label = "My own key", active = false, secret = "user-key"),
                ),
            ),
        )
        server.enqueue(MockResponse().setResponseCode(204))

        sync.sync(endpoint, key)

        assertEquals(OpenCodeCredentialStateKind.SYNCED, sync.status.value.kind)
        assertEquals(4, server.requestCount)
        assertEquals("/api/credential", server.takeRequest().path)
        val connect = server.takeRequest()
        assertEquals("/api/integration/opencode/connect/key", connect.path)
        val body = Json.parseToJsonElement(connect.body.readUtf8()) as JsonObject
        assertEquals(key, body["key"]?.jsonPrimitive?.content)
        assertEquals("/api/credential", server.takeRequest().path)
        val stale = server.takeRequest()
        assertEquals("DELETE", stale.method)
        assertEquals("/api/credential/cred_old", stale.path)
    }

    @Test fun restartedServerOnDifferentPasswordRechecksCredentialWithoutDuplicate() = runBlocking {
        server.enqueue(MockResponse().setBody(credentialsBody()))
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setBody(credentialsBody(credential("cred_1", active = true, secret = key))))
        sync.sync(endpoint, key)
        assertEquals(3, server.requestCount)

        // Same endpoint + key is cached.
        sync.sync(endpoint, key)
        assertEquals(3, server.requestCount)

        // A restarted server on the same base URL with a new loopback password must be rechecked, and it already
        // stores the matching active credential, so MAX must not create a duplicate.
        server.enqueue(MockResponse().setBody(credentialsBody(credential("cred_1", active = true, secret = key))))
        sync.sync(OpenCodeEndpoint(endpoint.baseUrl, "new-loop-pass"), key)
        assertEquals(4, server.requestCount)
        val recheck = server.takeRequest()
        assertEquals("GET", recheck.method)
        assertEquals("/api/credential", recheck.path)
        assertEquals(OpenCodeCredentialStateKind.SYNCED, sync.status.value.kind)
    }

    @Test fun missingKeyRemovesOnlyMaxManagedStaleCredentialAndReportsMissing() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                credentialsBody(
                    credential("cred_old", active = true, secret = oldKey),
                    credential("cred_user", label = "My own key", active = false, secret = "user-key"),
                ),
            ),
        )
        server.enqueue(MockResponse().setResponseCode(204))

        sync.sync(endpoint, null)

        val status = sync.status.value
        assertEquals(OpenCodeCredentialStateKind.MISSING, status.kind)
        assertEquals(OpenCodeDiagnosticCategory.MISSING_CREDENTIAL, status.failure)
        assertNull(status.message)
        assertEquals(2, server.requestCount)
        assertEquals("GET", server.takeRequest().method)
        val delete = server.takeRequest()
        assertEquals("DELETE", delete.method)
        assertEquals("/api/credential/cred_old", delete.path)

        sync.sync(endpoint, "   ")
        assertEquals(2, server.requestCount)
    }

    @Test fun missingKeyWithNoStoredCredentialReportsMissingWithoutDelete() = runBlocking {
        server.enqueue(MockResponse().setBody(credentialsBody()))

        sync.sync(endpoint, null)

        assertEquals(OpenCodeCredentialStateKind.MISSING, sync.status.value.kind)
        assertEquals(OpenCodeDiagnosticCategory.MISSING_CREDENTIAL, sync.status.value.failure)
        assertEquals(1, server.requestCount)
        assertEquals("GET", server.takeRequest().method)
    }

    @Test fun missingKeyOnOlderCliWithoutCredentialEndpointDoesNotBlockAnonymousAccess() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}"""))

        sync.sync(endpoint, null)

        assertEquals(OpenCodeCredentialStateKind.MISSING, sync.status.value.kind)
        assertEquals(OpenCodeDiagnosticCategory.MISSING_CREDENTIAL, sync.status.value.failure)
        assertEquals(1, server.requestCount)
    }

    @Test fun registrationFailureIsSafeRetriedAndStatusIsNotCached() = runBlocking {
        server.enqueue(MockResponse().setBody(credentialsBody()))
        server.enqueue(
            MockResponse().setResponseCode(500)
                .setBody("""{"message":"Could not store key $key"}"""),
        )

        val first = runCatching { sync.sync(endpoint, key) }.exceptionOrNull()
        assertTrue(first is OpenCodeCredentialException)
        val failure = first as OpenCodeCredentialException
        assertEquals(OpenCodeDiagnosticCategory.REGISTRATION_FAILED, failure.category)
        assertFalse(failure.message.orEmpty().contains(key))
        assertTrue(failure.message.orEmpty().contains("***"))
        val status = sync.status.value
        assertEquals(OpenCodeCredentialStateKind.REGISTRATION_FAILED, status.kind)
        assertEquals(OpenCodeDiagnosticCategory.REGISTRATION_FAILED, status.failure)
        assertFalse(status.toString().contains(key))
        assertTrue(status.message.orEmpty().contains("HTTP 500"))
        assertTrue(status.message.orEmpty().contains("***"))
        assertEquals(2, server.requestCount)

        // The failure is not cached: the next request retries and succeeds.
        server.enqueue(MockResponse().setBody(credentialsBody()))
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setBody(credentialsBody(credential("cred_1", active = true, secret = key))))
        sync.sync(endpoint, key)
        assertEquals(OpenCodeCredentialStateKind.SYNCED, sync.status.value.kind)
        assertNull(sync.status.value.failure)
        assertEquals(5, server.requestCount)
    }

    @Test fun keyOnCliWithoutCredentialEndpointReportsInvalidEndpoint() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}"""))

        val error = runCatching { sync.sync(endpoint, key) }.exceptionOrNull()
        assertTrue(error is OpenCodeCredentialException)
        assertEquals(OpenCodeDiagnosticCategory.INVALID_ENDPOINT, (error as OpenCodeCredentialException).category)
        assertTrue(error.message.orEmpty().contains("does not support the credential endpoint"))
        assertFalse(error.message.orEmpty().contains(key))
        assertEquals(OpenCodeCredentialStateKind.INVALID_ENDPOINT, sync.status.value.kind)
        assertEquals(OpenCodeDiagnosticCategory.INVALID_ENDPOINT, sync.status.value.failure)
        assertFalse(sync.status.value.toString().contains(key))
        assertEquals(1, server.requestCount)
    }

    @Test fun invalidLoopbackAuthReportsInvalidAuthWithoutEchoingKey() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"message":"Unauthorized $key"}"""))

        val error = runCatching { sync.sync(endpoint, key) }.exceptionOrNull()
        assertTrue(error is OpenCodeCredentialException)
        assertEquals(OpenCodeDiagnosticCategory.INVALID_AUTH, (error as OpenCodeCredentialException).category)
        assertFalse(error.message.orEmpty().contains(key))
        assertTrue(error.message.orEmpty().contains("HTTP 401"))
        assertEquals(OpenCodeCredentialStateKind.INVALID_AUTH, sync.status.value.kind)
        assertEquals(OpenCodeDiagnosticCategory.INVALID_AUTH, sync.status.value.failure)
        assertFalse(sync.status.value.toString().contains(key))
        assertEquals(1, server.requestCount)
    }

    @Test fun unreachableLocalServerReportsLocalServerFailure() = runBlocking {
        val dead = MockWebServer().also { it.start() }
        val deadEndpoint = OpenCodeEndpoint(dead.url("/").toString().trimEnd('/'), "pass")
        dead.shutdown()
        val deadClient = OpenCodeClient(
            null,
            OkHttpClient.Builder().retryOnConnectionFailure(false).build(),
            fixed = deadEndpoint,
        )
        val deadSync = OpenCodeCredentialSync(deadClient)

        val error = runCatching { deadSync.sync(deadEndpoint, key) }.exceptionOrNull()
        assertTrue(error is OpenCodeCredentialException)
        assertEquals(OpenCodeDiagnosticCategory.LOCAL_SERVER_FAILURE, (error as OpenCodeCredentialException).category)
        assertFalse(error.message.orEmpty().contains(key))
        assertEquals(OpenCodeCredentialStateKind.LOCAL_SERVER_FAILURE, deadSync.status.value.kind)
        assertEquals(OpenCodeDiagnosticCategory.LOCAL_SERVER_FAILURE, deadSync.status.value.failure)
        assertFalse(deadSync.status.value.toString().contains(key))
    }
}
