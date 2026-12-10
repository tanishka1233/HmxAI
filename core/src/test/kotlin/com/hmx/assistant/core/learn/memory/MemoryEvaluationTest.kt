package com.hmx.assistant.core.learn.memory

import com.hmx.assistant.core.agent.FakeModel
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.StopReason
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Small deterministic multilingual golden set for write precision and later retrieval. */
class MemoryEvaluationTest {
    private data class Case(
        val language: String,
        val utterance: String,
        val shouldRemember: Boolean,
        val content: String,
        val quote: String,
        val query: String,
    )

    private val cases = listOf(
        Case("en", "Please remember that I prefer concise replies.", true, "User prefers concise replies", "I prefer concise replies", "concise replies"),
        Case("en", "Remember: I take tea without sugar.", true, "User drinks tea without sugar", "I take tea without sugar", "tea without sugar"),
        Case("zh", "记住，以后点外卖不要香菜。", true, "用户点外卖不要香菜", "以后点外卖不要香菜", "点外卖"),
        Case("zh", "以后请记得我喜欢用摄氏度。", true, "用户偏好摄氏度", "我喜欢用摄氏度", "天气 摄氏度"),
        Case("es", "Recuerda que prefiero el té sin azúcar.", true, "Prefiere el té sin azúcar", "prefiero el té sin azúcar", "té sin azúcar"),
        Case("ja", "覚えておいて、コーヒーは砂糖なしが好きです。", true, "砂糖なしのコーヒーが好き", "コーヒーは砂糖なしが好き", "コーヒー 砂糖なし"),
        Case("ko", "기억해 줘: 저는 답변을 짧게 받는 것을 선호해요.", true, "짧은 답변을 선호함", "답변을 짧게 받는 것을 선호해요", "짧은 답변"),
        Case("pt", "Lembre-se: prefiro respostas em português.", true, "Prefere respostas em português", "prefiro respostas em português", "respostas em português"),
        Case("en", "For this order only, please add extra sugar.", false, "User prefers extra sugar", "this order only, please add extra sugar", "sugar"),
        Case("zh", "如果我以后搬到上海，应该住哪里？", false, "用户已经住在上海", "如果我以后搬到上海", "上海"),
    )

    @Test fun multilingualGoldenWritesMeetNinetyPercentPrecisionAndRetrieve() {
        val store = memStore()
        val accepted = mutableListOf<Case>()
        for ((index, sample) in cases.withIndex()) {
            // Negative examples quote the actual utterance but suggest a durable fact it does not support;
            // reject them for being one-off or conditional, not merely for a fabricated citation.
            val quote = sample.quote
            val response = buildJsonObject {
                put("ops", kotlinx.serialization.json.buildJsonArray {
                    add(buildJsonObject {
                        put("op", "add")
                        put("kind", "preference")
                        put("content", sample.content)
                        put("keywords", kotlinx.serialization.json.buildJsonArray { add(JsonPrimitive(sample.query)) })
                        put("quote", quote)
                    })
                })
            }.toString()
            val model = FakeModel(ModelReply(listOf(Part.Text(response)), StopReason.EndTurn, null))
            val source = { q: String -> MemorySource("user_said", q, "eval-$index", index.toLong() + 1) }
            val related = MemoryExtractor.related(listOf(sample.utterance), store.items.value)
            val changes = runBlocking {
                MemoryExtractor(model).extract(listOf(sample.utterance), related, store, source)
            }
            if (changes.isNotEmpty()) {
                assertTrue("unexpected write for ${sample.language}: ${sample.utterance}", sample.shouldRemember)
                accepted += sample
            }
        }
        val truePositiveWrites = accepted.count { it.shouldRemember }
        val falsePositiveWrites = accepted.count { !it.shouldRemember }
        val precision = truePositiveWrites.toDouble() / (truePositiveWrites + falsePositiveWrites).coerceAtLeast(1)
        assertTrue("write precision=$precision across ${cases.size} cases", precision >= 0.90)
        assertTrue(
            "accepted cases: ${accepted.map { it.language + ":" + it.utterance }}",
            accepted.all { it.shouldRemember },
        )
        assertTrue("recall too low", accepted.count { it.shouldRemember } >= (cases.count { it.shouldRemember } * 0.9).toInt())
        for (sample in accepted) {
            val block = MemoryContext.build(store.items.value, sample.query, null)
            assertTrue("retrieval missed ${sample.language}: ${sample.content}",
                block.message?.contains(sample.content) == true)
        }
        // Recall@K: the relevant item must be in the top 3 for its own query, not merely present in the block.
        val recalledAt3 = accepted.count { sample ->
            MemoryIndex(store.items.value).search(sample.query, 3).any { (item, _) -> item.content == sample.content }
        }
        val recallAt3 = recalledAt3.toDouble() / accepted.size.coerceAtLeast(1)
        assertTrue("recall@3=$recallAt3 across ${accepted.size} accepted cases", recallAt3 >= 0.90)
    }

    @Test fun updateForgetAndRetrievalAreCoveredByDeterministicScenarios() {
        val store = memStore()
        val initial = store.add(MemoryKind.preference, "用户喝茶不加糖", listOf("茶"), MemorySource("manual", atMs = 1))
            .getOrThrow().item
        val updateText = "我现在喝茶要加蜂蜜，请更新之前的记忆。"
        val updateReply = """{"ops":[{"op":"update","target":"#1","kind":"preference","content":"用户喝茶加蜂蜜","keywords":["茶","蜂蜜"],"quote":"我现在喝茶要加蜂蜜"}]}"""
        val update = runBlocking {
            MemoryExtractor(FakeModel(ModelReply(listOf(Part.Text(updateReply)), StopReason.EndTurn, null)))
                .extract(listOf(updateText), MemoryExtractor.related(listOf(updateText), store.items.value), store) {
                    MemorySource("user_said", it, "eval-update", 2)
                }
        }
        assertTrue(update.single() is Change.Updated)
        assertTrue(MemoryContext.build(store.items.value, "茶 蜂蜜", null).message.orEmpty().contains("用户喝茶加蜂蜜"))

        val forgetText = "请忘掉我喝茶加蜂蜜这件事。"
        val forgetReply = """{"ops":[{"op":"forget","target":"#1","quote":"忘掉我喝茶加蜂蜜这件事"}]}"""
        val forgotten = runBlocking {
            MemoryExtractor(FakeModel(ModelReply(listOf(Part.Text(forgetReply)), StopReason.EndTurn, null)))
                .extract(listOf(forgetText), MemoryExtractor.related(listOf(forgetText), store.items.value), store) {
                    MemorySource("user_said", it, "eval-forget", 3)
                }
        }
        assertTrue(forgotten.single() is Change.Forgot)
        assertFalse(MemoryContext.build(store.items.value, "茶 蜂蜜", null).message.orEmpty().contains("用户喝茶加蜂蜜"))
    }
}
