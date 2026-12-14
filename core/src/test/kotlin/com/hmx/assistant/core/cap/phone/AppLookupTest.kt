package com.hmx.assistant.core.cap.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The model may name an app by its label; only an installed package or whole label may be opened. */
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

    @Test fun aPartialNameOpensNothingAndSuggestsTheWholeLabel() {
        val m = none("insta")
        assertEquals("com.instagram.android", m.closest.single().packageName)
    }

    @Test fun severalPartialNamesAreSuggestedNotGuessed() {
        val noExact = listOf("com.a" to "Amazon Prime", "com.b" to "Amazon Business")
        val m = none("Amazon", noExact)
        // The most specific label first; neither is opened.
        assertEquals(listOf("com.b", "com.a"), m.closest.map { it.packageName })
    }

    @Test fun aShortQueryNeverWandersToALongerLabel() {
        assertEquals("com.google.android.googlequicksearchbox", none("Goo").closest.single().packageName)
        assertEquals("com.google.android.googlequicksearchbox", none("Go").closest.single().packageName)
    }

    @Test fun containmentOnlySuggestsNeverOpens() {
        assertEquals("com.amazon.business", none("Business").closest.single().packageName)
        assertEquals("com.instagram.android", none("Instagram app").closest.single().packageName)
    }

    @Test fun nothingMatchesAndNoNamesAreInvented() {
        assertTrue(none("Amazn").closest.isEmpty())
        assertTrue(none("com.example.missing").closest.isEmpty())
    }

    @Test fun blankLabelsFallBackToThePackage() {
        val built = found("com.x", listOf("com.x" to ""))
        assertEquals("com.x", built.label)
    }
}
