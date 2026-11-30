package com.hmx.assistant.core.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeShapesTest {
    private fun rec(pkg: String, title: String, text: String) = NoticeRecord("k", pkg, 1, title, text)
    private fun shaped(pkg: String, title: String, text: String) = NoticeShapes.apply(rec(pkg, title, text))

    // The QQ group notification seen on the real machine: title "Group name (13 new messages)", text "Someone: That sentence"
    @Test fun qqGroup() {
        for (title in listOf("三年2班家长群(13条新消息)", "三年2班家长群", "三年2班家长群 (99条以上新消息)")) {
            val r = shaped("com.tencent.mobileqq", title, "王老师: 明天下午三点开家长会")
            assertEquals("三年2班家长群", r.title)
            assertEquals("王老师", r.sender)
            assertEquals("明天下午三点开家长会", r.text)
            assertEquals(true, r.group)
            assertEquals("王老师: 明天下午三点开家长会", r.said)
        }
        assertEquals("王老师", shaped("com.tencent.tim", "家长群(2条新消息)", "王老师: 好的").sender)
    }

    // QQ Private chat: There is no "someone:" in the text, and the title is the other party
    @Test fun qqPrivate() {
        val r = shaped("com.tencent.mobileqq", "张三(2条新消息)", "明天来吗")
        assertEquals("张三", r.title)
        assertNull(r.sender)
        assertEquals("明天来吗", r.text)
        assertEquals(false, r.group)
        assertEquals("明天来吗", r.said)
        // The name in the text is the title, and it is also the private chat
        val same = shaped("com.tencent.mobileqq", "张三", "张三: 明天来吗")
        assertNull(same.sender)
        assertEquals("明天来吗", same.text)
        assertEquals(false, same.group)
    }

    // WeChat: Text "[3 items] Someone: That sentence"; if the person is the title, it is a private chat, if not, it is a group chat
    @Test fun wechat() {
        val private = shaped("com.tencent.mm", "张三", "[3条]张三: 明天来吗")
        assertEquals("张三", private.title)
        assertNull(private.sender)
        assertEquals("明天来吗", private.text)
        assertEquals(false, private.group)
        val group = shaped("com.tencent.mm", "家长群", "[12条]王老师: 明天开会")
        assertEquals("王老师", group.sender)
        assertEquals("明天开会", group.text)
        assertEquals(true, group.group)
        // The first one without a number, without "someone:" (can't tell if it's a group): only remove the number, and leave nothing else unchanged.
        assertEquals("王老师", shaped("com.tencent.mm", "家长群", "王老师: 明天开会").sender)
        val plain = shaped("com.tencent.mm", "微信支付", "[2条]你有一笔新的收款")
        assertEquals("你有一笔新的收款", plain.text)
        assertNull(plain.sender)
        assertNull(plain.group)
    }

    // If you cannot remove it, leave it as it is: the name is too long, there is a colon in the name, there is no space after the colon, and there is an empty space after the colon.
    @Test fun textThatIsNotSomeoneSayingSomethingIsLeftAlone() {
        val pkg = "com.tencent.mobileqq"
        for (text in listOf("x".repeat(41) + ": 你好", "网址 http://a.b: 看看", "时间:明天", "王老师: ", "只有一句话")) {
            val r = shaped(pkg, "家长群", text)
            assertEquals(text, text.trim(), r.text.trim())
            assertNull(text, r.sender)
        }
    }

    // Other App notifications will not move; notifications with conversation style and no conversation name (private chat) will also not move.
    @Test fun otherAppsAndMessagingStyleAreUntouched() {
        val other = rec("com.shop", "订单(2条新消息)", "客服: 已发货")
        assertSame(other, NoticeShapes.apply(other))
        val styled = NoticeRecord("k", "com.tencent.mobileqq", 1, "群(2条新消息)", "甲: 乙", listOf(NoticeMessage("甲", "乙", 1)), conversation = true)
        assertSame(styled, NoticeShapes.apply(styled))
    }

    // Conversation style group chat (any App): The system writes the title as "Conversation Name: Speaker" and gives a separate conversation name. Change the title to the conversation name - otherwise everyone in the same group will be talking in another conversation.
    @Test fun messagingStyleGroupsUseTheSystemsConversationName() {
        fun styled(title: String, conv: String?, group: Boolean?, sender: String) = NoticeShapes.apply(NoticeFilter.sanitize(NoticeRecord(
            "k", "org.chat.any", 1, title, "那句话", listOf(NoticeMessage(sender, "那句话", 1)), conversation = true, group = group, conversationTitle = conv)))
        val a = styled("周末爬山群: 张三", "周末爬山群", true, "张三")
        val b = styled("周末爬山群：李四", "周末爬山群", true, "李四")
        assertEquals("周末爬山群", a.title)
        assertEquals(a.title, b.title)
        assertEquals(true, a.group)
        assertEquals("张三", a.messages.single().sender)
        // The system does not say whether it is a group: if there is a session name, it will be considered a group.
        assertEquals(true, styled("周末爬山群: 张三", "周末爬山群", null, "张三").group)
        // Keep the spokesperson in the title, and take him with the sentence that is meant for people and models.
        assertEquals("张三", a.sender)
        assertEquals("李四", b.sender)
        assertEquals("张三: 那句话", a.said)
        assertNull(styled("周末爬山群", "周末爬山群", true, "张三").sender)
        // The speaker is the conversation name (private chat using the other party’s name as the conversation name): don’t remember anything else
        assertNull(styled("张三: 张三", "张三", false, "张三").sender)
        // The system says it's not a group, but it has a session name: I can't tell (the old way of writing only sets the session name and doesn't say it's a group, the new way of writing can also give a session name to a private chat), it doesn't mean it's a private chat
        val unsure = styled("备注名: 张三", "备注名", false, "张三")
        assertNull(unsure.group)
        assertEquals("备注名", unsure.title)
        assertEquals(false, unsure.titleIsSpeaker)
        // There is no conversation name in the group chat: the title is the speaker, if you can’t recognize the conversation, write it down; the title does not change
        val nameless = styled("张三", null, true, "张三")
        assertEquals("张三", nameless.title)
        assertTrue(nameless.titleIsSpeaker)
        assertEquals(true, nameless.group)
        // Private chat: There is no conversation name, the title is the other party
        val p = styled("张三", null, false, "张三")
        assertEquals("张三", p.title)
        assertEquals(false, p.group)
        // If the session name contains only blank spaces and no control characters, then
        assertEquals("周末爬山群: 张三", styled("周末爬山群: 张三", " \u200B ", true, "张三").title)
    }

    // Known misjudgments (written in the description): QQ If the other party sends "time: tomorrow" in a private chat, it will be regarded as being said by the person named "time" in the group; the conversation will still be counted on the other party.
    @Test fun knownMisreadKeepsTheConversation() {
        val r = shaped("com.tencent.mobileqq", "张三", "时间: 明天")
        assertEquals("张三", r.title)
        assertEquals("时间", r.sender)
    }

    // After disassembling it, I can see it everywhere: judged input, reminders, summarized events, several paragraphs in the inbox, and those in the group all have the name of who said it, and the title is a clean conversation name.
    @Test fun shapedRecordIsWhatEveryConsumerSees() {
        val r = NoticeShapes.apply(NoticeRecord("k", "com.tencent.mobileqq", 10, "家长群(3条新消息)", "王老师: 明天开会"))
        val input = NoticeTriage.buildInput(listOf(TriageItem(r)), "English")
        assertTrue(input, "家长群" in input && "王老师: 明天开会" in input && "条新消息" !in input)
        // Group chat or private chat to write to the model, outside of the untrustworthy area
        assertTrue(input, input.lines().contains("chat: group"))
        val hints = NoticeHints()
        hints.sync(listOf(r), mapOf("k" to TriageMark.Done(10, TriageVerdict(TriageDecision.Surface, "why"))), true)
        assertEquals("家长群" to "王老师: 明天开会", hints.state.value.list.single().let { it.title to it.text })
        val buffer = LearnBuffer()
        buffer.capture(r)
        val event = buffer.begin("com.tencent.mobileqq").single()
        assertEquals("家长群" to "王老师: 明天开会", event.title to event.text)
        assertEquals(true, event.group)
        assertTrue(NoticeLearn.buildInput("com.tencent.mobileqq", listOf(event), emptyList(), "English").lines().contains("chat: group"))
        val inbox = NoticeInbox()
        inbox.add(r)
        inbox.add(NoticeShapes.apply(NoticeRecord("k", "com.tencent.mobileqq", 20, "家长群(4条新消息)", "李老师: 收到")))
        assertEquals(listOf("王老师: 明天开会", "李老师: 收到"), inbox.snapshot().history.getValue("k").map { it.text })
        assertEquals(listOf("家长群", "家长群"), inbox.snapshot().history.getValue("k").map { it.title })
        // Different numbers of titles in the same group can be used to calculate the same contact.
        assertEquals(
            ContactIdentity.of("com.tencent.mobileqq", "k", "家长群(3条新消息)")!!.id,
            ContactIdentity.of(r.packageName, r.key, r.title)!!.id,
        )
    }
}
