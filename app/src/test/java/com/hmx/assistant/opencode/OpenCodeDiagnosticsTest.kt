package com.hmx.assistant.opencode

import com.hmx.assistant.core.model.ModelError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenCodeDiagnosticsTest {
    @Test fun diagnosticCategoryDistinguishesEveryRequiredFailure() {
        assertEquals(
            OpenCodeDiagnosticCategory.MISSING_CREDENTIAL,
            diagnosticCategoryFor(ModelError.OpenCodeCredentialFailed(OpenCodeDiagnosticCategory.MISSING_CREDENTIAL.wire)),
        )
        assertEquals(
            OpenCodeDiagnosticCategory.REGISTRATION_FAILED,
            diagnosticCategoryFor(ModelError.OpenCodeCredentialFailed("registration_failed", "HTTP 500")),
        )
        assertEquals(
            OpenCodeDiagnosticCategory.INVALID_AUTH,
            diagnosticCategoryFor(ModelError.Auth()),
        )
        assertEquals(
            OpenCodeDiagnosticCategory.ANONYMOUS_FREE_LIMIT,
            diagnosticCategoryFor(ModelError.FreeUsageLimit(503, "Free usage limit reached.")),
        )
        assertEquals(
            OpenCodeDiagnosticCategory.AUTHENTICATED_QUOTA_EXHAUSTED,
            diagnosticCategoryFor(ModelError.QuotaExceeded(402, "Insufficient balance")),
        )
        assertEquals(
            OpenCodeDiagnosticCategory.UNSUPPORTED_MODEL,
            diagnosticCategoryFor(ModelError.ModelNotAvailable("m", "not enabled")),
        )
        assertEquals(
            OpenCodeDiagnosticCategory.UNSUPPORTED_MODEL,
            diagnosticCategoryFor(ModelError.ModelNotFound("m", "missing")),
        )
        assertEquals(
            OpenCodeDiagnosticCategory.INVALID_ENDPOINT,
            diagnosticCategoryFor(ModelError.OpenCodeCredentialFailed(OpenCodeDiagnosticCategory.INVALID_ENDPOINT.wire)),
        )
        assertEquals(
            OpenCodeDiagnosticCategory.PROVIDER_UNAVAILABLE,
            diagnosticCategoryFor(ModelError.Server(503, "upstream unavailable")),
        )
        assertEquals(
            OpenCodeDiagnosticCategory.LOCAL_SERVER_FAILURE,
            diagnosticCategoryFor(ModelError.OpenCodeServerFailed("could not start")),
        )
        assertEquals(
            OpenCodeDiagnosticCategory.LOCAL_SERVER_FAILURE,
            diagnosticCategoryFor(ModelError.Network()),
        )
    }

    @Test fun secretHelpersNeverRetainRawKeyMaterial() {
        val secret = "sk-zen-test-secret-1234567890"
        val fingerprint = OpenCodeSecret.fingerprint(secret)
        assertEquals(64, fingerprint.length)
        assertEquals(fingerprint, OpenCodeSecret.fingerprint(secret))
        assertNotEquals(secret, fingerprint)
        assertTrue(OpenCodeSecret.fingerprint("another").isNotBlank())
        assertFalse(fingerprint.contains(secret))

        val echoed = OpenCodeSecret.safeText(
            """Authorization: Bearer secret-token-1234567890 api_key="$secret" key=$secret raw=$secret""",
            secret,
        )
        assertFalse(echoed.contains(secret))
        assertFalse(echoed.contains("secret-token-1234567890"))
        assertTrue(echoed.contains("***"))
    }

    @Test fun safeTextFallsBackWhenInputIsBlank() {
        assertEquals("", OpenCodeSecret.safeText(null))
        assertEquals("", OpenCodeSecret.safeText("   "))
    }
}
