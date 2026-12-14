package com.hmx.assistant.core.cap.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The model may name an app by its label; only an installed label that fits exactly one app may be opened. */
class AppLookupTest {
    private val apps = listOf(
        "com.instagram.android" to "Instagram",
        "com.amazon.mShop.android.shopping" to "Amazon",
        "com.amazon.business" to "Amazon Business",
        "com.android.phone" to "Phone",
        "com.phonepe.app" to "PhonePe",
        "com.google.android.googlequicksearchbox" to "Google",
    )

    private fun found(q: String, list: List<Pair<String, String>> = apps) =
        (AppLookup.resolve(q, list) as AppLookup.Result.Found).match

    private fun ambiguous(q: String, list: List<Pair<String, String>> = apps) =
        AppLookup.resolve(q, list) as AppLookup.Result.Ambiguous

    private fun none(q: String, list: List<Pair<String, String>> = apps) =
        AppLookup.resolve(q, list) as AppLookup.Result.None

    @Test fun labelIsMatchedIgnoringCaseAndSpacing() {
        val m = found("  insta GRAM ")
        assertEquals("com.instagram.android", m.packageName)
        assertEquals("Instagram", m.label)
        assertTrue(m.exact)
    }

    @Test fun exactPackageAlsoWorksAsName() {
        assertEquals("com.amazon.mShop.android.shopping", found("COM.AMAZON.mshop.android.shopping").packageName)
    }

    @Test fun theWholeLabelBeatsLongerLabels() {
        // "Phone" is installed: it must not resolve to PhonePe or Amazon.
        assertEquals("com.android.phone", found("Phone").packageName)
        assertEquals("com.phonepe.app", found("PhonePe").packageName)
    }

    @Test fun oneLabelSharedByTwoPackagesIsAmbiguous() {
        val twins = listOf("com.a.gallery" to "Gallery", "com.b.gallery" to "Gallery")
        val m = ambiguous("Gallery", twins)
        assertEquals(listOf("com.a.gallery", "com.b.gallery"), m.candidates.map { it.packageName })
        assertEquals(2, m.total)
    }

    @Test fun aPrefixThatFitsOneAppIsFoundButNotExact() {
        val m = found("insta")
        assertEquals("com.instagram.android", m.packageName)
        assertFalse(m.exact)
    }

    @Test fun aPrefixThatFitsSeveralAppsIsAmbiguous() {
        val noExact = listOf("com.a" to "Amazon Prime", "com.b" to "Amazon Business")
        val m = ambiguous("Amazon", noExact)
        assertEquals(listOf("com.a", "com.b"), m.candidates.map { it.packageName })
    }

    @Test fun aShortQueryNeverWandersToALongerLabel() {
        assertEquals("com.google.android.googlequicksearchbox", found("Goo").packageName)
        val short = none("Go")
        assertTrue(short.closest.any { it.packageName == "com.google.android.googlequicksearchbox" })
    }

    @Test fun containmentIsTheLastResort() {
        assertEquals("com.amazon.business", found("Business").packageName)
    }

    @Test fun nothingMatchesAndClosestNamesAreOffered() {
        assertTrue(none("Amazn").closest.isEmpty())
        val near = none("Amazon Business store")
        // The most specific installed name comes first.
        assertEquals("com.amazon.business", near.closest.first().packageName)
    }

    @Test fun blankLabelsFallBackToThePackageAndInstalledPackagesAreNeverInvented() {
        assertTrue(none("com.example.missing").closest.isEmpty())
        val built = found("com.x", listOf("com.x" to ""))
        assertEquals("com.x", built.label)
    }
}
