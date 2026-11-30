package com.hmx.assistant.cap.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SiteRegistryTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_000L

    private fun registry() = SiteRegistry(tmp.root, clock = { now })

    @Test
    fun orderAndPersistence() {
        val r = registry()
        r.visited("a.example.com"); now += 10
        r.visited("WWW.B.example.org"); now += 10
        r.visited("c.example.net"); now += 10
        r.markLoggedIn("a.example.com")
        val hosts = r.list().map { it.host }
        // Those who have logged in first, then click Recent Visits
        assertEquals(listOf("a.example.com", "c.example.net", "b.example.org"), hosts)
        val again = registry().list()
        assertEquals(hosts, again.map { it.host })
        assertTrue(again.first().loggedInByUser)
        assertEquals(1_000L, again.first().lastVisitMs)
    }

    @Test
    fun revisitUpdatesTimeAndRemoveForgets() {
        val r = registry()
        r.visited("a.example.com"); now += 10
        r.visited("b.example.com"); now += 10
        r.visited("a.example.com")
        assertEquals(listOf("a.example.com", "b.example.com"), r.list().map { it.host })
        r.remove("a.example.com")
        assertEquals(listOf("b.example.com"), registry().list().map { it.host })
    }

    @Test
    fun markLoggedInSurvivesRestart() {
        registry().markLoggedIn("shop.example.com")
        val e = registry().list().single()
        assertEquals("shop.example.com", e.host)
        assertTrue(e.loggedInByUser)
    }

    @Test
    fun ignoresBlankAndNonHosts() {
        val r = registry()
        r.visited("")
        r.visited("not a host")
        r.visited("https://x.example.com/path")
        assertEquals(listOf("x.example.com"), r.list().map { it.host })
    }

    @Test
    fun corruptFileMovedAsideNotOverwritten() {
        val f = tmp.root.resolve("sites.json")
        f.writeText("{ not json")
        val r = registry()
        assertTrue(r.list().isEmpty())
        r.visited("a.example.com")
        val aside = tmp.root.listFiles()!!.filter { it.name.startsWith("sites.json.corrupt-") }
        assertEquals(1, aside.size)
        assertEquals("{ not json", aside.single().readText())
        assertEquals(listOf("a.example.com"), registry().list().map { it.host })
    }

    @Test
    fun clearForgetsEverything() {
        val r = registry()
        r.visited("a.example.com")
        r.markLoggedIn("b.example.com")
        r.clear()
        assertTrue(registry().list().isEmpty())
    }

    @Test
    fun loginObservationsFollowThePage() {
        val r = registry()
        assertTrue(r.loginObserved("a.example.com", LoginState.SignedIn))
        assertTrue(registry().list().single().loggedInByUser)
        // What cannot be seen does not move, and the same result will not be rewritten.
        assertFalse(r.loginObserved("a.example.com", LoginState.Unknown))
        assertFalse(r.loginObserved("a.example.com", LoginState.SignedIn))
        // Session expiration: Remove it when you see it has exited.
        assertTrue(r.loginObserved("a.example.com", LoginState.SignedOut))
        assertFalse(registry().list().single().loggedInByUser)
        // Sites that have not been registered will show that they have been exited and will not be created.
        assertFalse(r.loginObserved("b.example.com", LoginState.SignedOut))
        assertEquals(listOf("a.example.com"), r.list().map { it.host })
    }

    @Test
    fun challengeLifecycle() {
        val r = registry()
        r.markLoggedIn("shop.example.com")
        r.challenged("shop.example.com", "access_blocked")
        // Preserved across reboots, login status and access time are not affected
        val e = registry().list().single()
        assertTrue(e.challenged(now))
        assertEquals("access_blocked", e.challenge)
        assertTrue(e.loggedInByUser)
        now += 10
        r.visited("shop.example.com")
        assertEquals(setOf("shop.example.com"), registry().challengedSites())
        // Can't clear it after logging in to verify
        r.markLoggedIn("shop.example.com")
        assertEquals(setOf("shop.example.com"), r.challengedSites())
        // No longer counted after expiration
        now += SiteRegistry.CHALLENGE_TTL_MS
        assertTrue(r.challengedSites().isEmpty())
        assertFalse(r.list().single().challenged(now))
        // If encountered again, recalculate; after clearing the site data (removing it from the registration list), it will no longer exist.
        r.challenged("shop.example.com", "captcha")
        assertEquals(setOf("shop.example.com"), r.challengedSites())
        r.remove("shop.example.com")
        assertTrue(registry().challengedSites().isEmpty())
    }

    @Test
    fun repeatedChallengeWithinTheRefreshWindowIsNotRewritten() {
        val r = registry()
        r.challenged("shop.example.com", "captcha")
        val file = tmp.root.resolve("sites.json")
        val first = file.readText()
        now += SiteRegistry.CHALLENGE_REFRESH_MS - 1
        r.challenged("shop.example.com", "captcha")
        assertEquals(first, file.readText())
        // Rewrite after changing the type or after the refresh time.
        r.challenged("shop.example.com", "access_blocked")
        assertEquals("access_blocked", registry().list().single().challenge)
        now += SiteRegistry.CHALLENGE_REFRESH_MS
        r.challenged("shop.example.com", "access_blocked")
        assertEquals(now, registry().list().single().challengedAtMs)
        assertEquals(setOf("captcha", "access_blocked"), SiteRegistry.CHALLENGE_KINDS)
    }
}
