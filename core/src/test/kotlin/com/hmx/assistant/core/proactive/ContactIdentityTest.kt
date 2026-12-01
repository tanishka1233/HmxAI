package com.hmx.assistant.core.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactIdentityTest {
    private val pkg = "com.chat"
    private fun id(key: String, title: String, s: ContactIdStrategy) = ContactIdentity.of(pkg, key, title, s)!!.id

    // Now only look at the session name: the notification key is not one for each session (some App notifications id are added upwards), the same group still has the same contact if the key is changed
    @Test fun defaultLooksAtTheConversationNameOnly() {
        assertEquals(ContactIdStrategy.Title, LearnTuning.CONTACT_ID)
        val ids = (512..521).map { ContactIdentity.of(pkg, "0|com.chat|$it|null|10234", "三年2班家长群(${it - 500}条新消息)")!!.id }
        assertEquals(1, ids.toSet().size)
        assertTrue(ids.first().startsWith("t"))
        // Different sessions, different App can still be separated
        assertNotEquals(ids.first(), ContactIdentity.of(pkg, "0|com.chat|512|null|10234", "三年3班家长群")!!.id)
        assertNotEquals(ids.first(), ContactIdentity.of("com.other", "0|com.chat|512|null|10234", "三年2班家长群")!!.id)
    }

    // The identity and display name come from the same string: the saved contact only has the display name, and the identity calculated from it must be the same as the new notification (the same applies to very long names)
    @Test fun aStoredNameGivesTheSameIdentityAsTheLiveTitle() {
        for (title in listOf("三年2班家长群", "三年2班家长群(12条新消息)", "三年2班家长群（99+条新消息）", "  Alice\u0000  Bob  ", "很长的群名".repeat(30), "x".repeat(300) + "(3条新消息)")) {
            val live = ContactIdentity.of(pkg, "k1", title)!!
            val stored = ContactIdentity.conversationName(title)
            assertTrue(title, stored.length <= LearnTuning.CONTACT_NAME_MAX)
            assertEquals(title, live.id, ContactIdentity.ofStored(pkg, stored))
            assertEquals(title, live.id, ContactIdentity.ofStored(pkg, live.name!!))
        }
        // The previous algorithm only had the display name but could not calculate it.
        assertNull(ContactIdentity.ofStored(pkg, "Alice", ContactIdStrategy.KeyAndTitle))
    }

    // What you see on the real machine: The number in brackets at the end of the session name will change ("Group Name (1,234)" will become "Group Name (1,236)" after a while). Don't look at it when identifying the session; leave it in the display name
    @Test fun aTrailingBracketedNumberDoesNotSplitTheConversation() {
        val s = ContactIdStrategy.Title
        val ids = listOf("周末爬山群（1,234）", "周末爬山群（1,236）", "周末爬山群 (987)", "周末爬山群(99+)", "周末爬山群").map { id("k", it, s) }
        assertEquals(1, ids.toSet().size)
        assertEquals("周末爬山群（1,234）", ContactIdentity.displayName("周末爬山群（1,234）"))
        // The same is true when the name plus that number just exceeds the upper limit of the display name (the brackets are cut in half).
        val long = "群".repeat(LearnTuning.CONTACT_NAME_MAX - 4)
        assertEquals(id("k", long, s), id("k", "$long（1,234）", s))
        assertEquals(id("k", long, s), id("k", "$long（1,301）", s))
        // The name itself is longer than the upper limit: just look at the beginning paragraph, it doesn’t matter whether it has a number or not.
        val longer = "群".repeat(LearnTuning.CONTACT_NAME_MAX + 10)
        assertEquals(id("k", longer, s), id("k", "$longer（7）", s))
        // The saved display name (with that number) is also calculated as the same
        assertEquals(ids.first(), ContactIdentity.ofStored(pkg, "周末爬山群（1,236）"))
        // Parentheses that are not at the end and are not pure numbers are still part of the name
        for (title in listOf("周末爬山群(第3期)", "(3)周末爬山群", "周末爬山群(3)二队")) assertNotEquals(title, ids.first(), id("k", title, s))
        // After removing it, nothing remains: no identity.
        assertNull(ContactIdentity.of(pkg, "k", "(12)", s))
    }

    // The previous algorithm (key + title) remains as it is: id calculated according to it still exists in the "no longer recorded" list, you must recognize it
    @Test fun theOldKeyAndTitleIdsAreStillComputedTheSameWay() {
        val old = ContactIdStrategy.KeyAndTitle
        assertEquals("b" + NoticeDedup.idOf("contact\u0000com.chat\u0000k1\n" + TopicPool.normalize("三年2班家长群")), id("k1", "三年2班家长群(2条新消息)", old))
        // I didn’t recognize the way “99+” was written before: according to the previous algorithm, it was still part of the name.
        assertNotEquals(id("k1", "三年2班家长群", old), id("k1", "三年2班家长群(99+条新消息)", old))
        assertNotEquals(id("k1", "Alice", old), id("k2", "Alice", old))
    }

    @Test fun keyStrategyIgnoresTheTitle() {
        val s = ContactIdStrategy.Key
        // Same key, changed title: still the same contact, with new display name
        assertEquals(id("k1", "Alice", s), id("k1", "Alice 🌸", s))
        assertEquals("Alice 🌸", ContactIdentity.of(pkg, "k1", "Alice 🌸", s)!!.name)
        // Different keys, same title: different contacts (strangers who use the same nickname will not be included)
        assertNotEquals(id("k1", "妈妈", s), id("k2", "妈妈", s))
        // The title is empty and there is an identity, but the display name cannot be given.
        assertNull(ContactIdentity.of(pkg, "k1", "  ", s)!!.name)
    }

    @Test fun titleStrategyIgnoresTheKey() {
        val s = ContactIdStrategy.Title
        assertEquals(id("k1", "Alice", s), id("k2", "ａｌｉｃｅ ", s))
        assertNotEquals(id("k1", "Alice", s), id("k1", "Bob", s))
        assertNull(ContactIdentity.of(pkg, "k1", " ", s))
    }

    @Test fun keyAndTitleNeedsBoth() {
        val s = ContactIdStrategy.KeyAndTitle
        assertEquals(id("k1", "Alice", s), id("k1", "Alice", s))
        assertNotEquals(id("k1", "Alice", s), id("k1", "Bob", s))
        assertNotEquals(id("k1", "Alice", s), id("k2", "Alice", s))
        assertNull(ContactIdentity.of(pkg, "k1", "", s))
    }

    @Test fun idsAreHashesPrefixedByStrategyAndScopedToTheApp() {
        val ids = ContactIdStrategy.entries.map { id("k1", "Alice", it) }
        assertEquals(3, ids.toSet().size)
        ids.forEach { assertFalse(it.contains("Alice") || it.contains("k1")) }
        assertTrue(ids[0].startsWith("k") && ids[1].startsWith("t") && ids[2].startsWith("b"))
        assertNotEquals(id("k1", "Alice", ContactIdStrategy.Title), ContactIdentity.of("com.other", "k1", "Alice", ContactIdStrategy.Title)!!.id)
    }

    @Test fun displayNameIsCleanedCappedAndFiltered() {
        assertEquals("Alice Bob", ContactIdentity.displayName(" Alice\u0000‮  Bob "))
        assertEquals(LearnTuning.CONTACT_NAME_MAX, ContactIdentity.displayName("x".repeat(100))!!.length)
        assertNull(ContactIdentity.displayName(" "))
        assertNull(ContactIdentity.displayName("验证码 482913"))
        assertNull(ContactIdentity.displayName("登录码 4829"))
    }

    // The title is the sender of the number, the push with the tracking number or URL: the wrong name is saved (the same as the new topic name); the identity can still be calculated
    @Test fun displayNameIsNotAPhoneNumberAnOrderNumberOrAUrl() {
        assertNull(ContactIdentity.displayName("13812345678"))
        assertNull(ContactIdentity.displayName("+86 138-1234-5678".replace("-", "")))
        assertNull(ContactIdentity.displayName("１３８１２３４５６７８")) // full-width digits behave the same
        assertNull(ContactIdentity.displayName("订单 2026111012345 已发货"))
        assertNull(ContactIdentity.displayName("领券 example.com/x"))
        assertNull(ContactIdentity.displayName("https://t.cn/abc"))
        // Short numbers, normal names as usual
        assertEquals("10086", ContactIdentity.displayName("10086"))
        assertEquals("三年2班家长群", ContactIdentity.displayName("三年2班家长群"))
        assertEquals("Node.js 交流", ContactIdentity.displayName("Node.js 交流"))
        val id = ContactIdentity.of(pkg, "k1", "13812345678", ContactIdStrategy.KeyAndTitle)!!
        assertNull(id.name)
    }

    // Seen on the real machine: QQ Write the number of unread messages after the title ("Group name (2 new messages)"). If you don't delete it, each additional message in the same conversation will become another contact.
    // You can never save enough days, and the ones you delete will come back again in a different form.
    @Test fun unreadCountSuffixIsNotPartOfTheIdentityOrTheName() {
        val s = ContactIdStrategy.KeyAndTitle
        val base = ContactIdentity.of(pkg, "k1", "三年2班家长群", s)!!
        for (title in listOf("三年2班家长群(2条新消息)", "三年2班家长群 (12条新消息)", "三年2班家长群（3条新消息）", "三年2班家长群(99条以上新消息)")) {
            val v = ContactIdentity.of(pkg, "k1", title, s)!!
            assertEquals(title, base.id, v.id)
            assertEquals(title, "三年2班家长群", v.name)
        }
        // Writing methods with too many items ("99+"): The current algorithm also recognizes
        for (title in listOf("三年2班家长群(99+条新消息)", "三年2班家长群（99+ 条新消息）")) {
            assertEquals(title, id("k1", "三年2班家长群", ContactIdStrategy.Title), id("k7", title, ContactIdStrategy.Title))
            assertEquals(title, "三年2班家长群", ContactIdentity.displayName(title))
        }
        assertEquals(id("k9", "Alice", ContactIdStrategy.Title), id("k1", "Alice(5条新消息)", ContactIdStrategy.Title))
        // Just remove the ending: the parentheses and numbers that are already in the name remain unchanged
        for (title in listOf("项目群(2)", "(2条新消息)通知", "读书会(第3期)", "3条新消息")) {
            assertNotEquals(title, base.id, ContactIdentity.of(pkg, "k1", title, s)!!.id)
            assertEquals(title, ContactIdentity.displayName(title))
        }
        // After removing it, nothing is left: no name, and no identity based on the title.
        assertNull(ContactIdentity.displayName("(2条新消息)"))
        assertNull(ContactIdentity.of(pkg, "k1", "(2条新消息)", s))
    }
}
