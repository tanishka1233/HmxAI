package com.hmx.assistant.core.agent

import com.hmx.assistant.core.capability.PromptEnv
import com.hmx.assistant.core.capability.PromptSections
import com.hmx.assistant.core.prompt.PersonaPrompt
import com.hmx.assistant.core.prompt.Prompts

/**
 * System prompt words: P0 Identity (prompts/system/identity.md), P1 General Criteria (system/principles.md, no naming tool),
 * Connect the general rules for general tools (capabilities/general.md, general tools are always there), and then connect the paragraphs about the core self and each ability.
 * The paragraph only exists if that set of tools appears in the tool list sent to the model for this task: the instructions and tools come from the same judgment.
 * Spell it once at the beginning of the task, and keep every word in the task unchanged.
 */
object SystemPrompt {
    /**
     * [assistant] is the assistant's self-proclaimed name (the "title" in the human form), which defaults to MAX; it is cleaned here by [PersonaPrompt.nickname] before entering the prompt word.
     * When it is not MAX, use it in the identity sentence, and follow it with a description: MAX is the name of App, and MAX in the following text and tool description refers to this App and itself.
     * When it is MAX, it is the same byte by byte as before without this parameter.
     */
    fun identity(assistant: String = PersonaPrompt.DEFAULT_NICKNAME): String {
        // The title falls outside the fence. Clean it here yourself. Don’t expect the caller to clean it.
        val name = PersonaPrompt.nickname(assistant)
        return listOfNotNull(
            Prompts.fill(Prompts.system("identity"), mapOf("assistant" to name)),
            if (name == PersonaPrompt.DEFAULT_NICKNAME) null else Prompts.fill(Prompts.read("persona/renamed.md"), mapOf("assistant" to name)),
            Prompts.system("principles"),
            read(GENERAL),
        ).joinToString("\n\n")
    }

    /** After identity, principles, and general rules, continue the personality layer; if there is no personality, return to the original state. */
    fun withPersona(base: String, layer: String?): String = if (layer == null) base else "$base\n\n$layer"

    /**
     * Generate paragraphs of language instructions based on language preferences.
     * When a specific language is selected (e.g. English, Chinese), it is instructed that the model thinking, step descriptions, tool intent, and final responses are all in that language.
     * When empty or the system is adaptive, instructs the model to strictly follow the language of the user's prompt words.
     */
    fun languageDirective(languageTag: String?): String {
        val tag = languageTag?.trim()?.lowercase()
        return when {
            tag == null || tag.isEmpty() || tag == "system" ->
                "## Communication & Reasoning Language\nAlways mirror the language of the user's prompt for all internal thinking, progress notes, tool call reasons, and final replies."
            tag.startsWith("en") ->
                "## Communication & Reasoning Language\nYou must think, formulate all progress notes, tool call reasons, and final replies in English."
            tag.startsWith("zh") ->
                "## 语言设定\n所有思考过程、动作用意、执行进度与最终回复均使用中文。"
            tag.startsWith("ja") ->
                "## 言語設定\nすべての思考、進捗メモ、ツールの理由、および回答は日本語で行ってください。"
            tag.startsWith("es") ->
                "## Directiva de idioma\nDebes pensar, formular todas las notas de progreso, motivos de llamadas a herramientas y respuestas finales en español."
            tag.startsWith("ko") ->
                "## 언어 설정\n모든 생각, 진행 상황 메모, 도구 호출 이유 및 최종 답변은 한국어로 작성해야 합니다."
            tag.startsWith("ar") ->
                "## توجيه اللغة\nيجب عليك التفكير وكتابة جميع ملاحظات التقدم وأسباب استخدام الأدوات والردود النهائية باللغة العربية."
            tag.startsWith("fa") ->
                "## راهنمای زبان\nباید تمام افکار، یادداشت‌های پیشرفت، دلایل فراخوانی ابزارها و پاسخ‌های نهایی را به فارسی بنویسید."
            tag.startsWith("pt") ->
                "## Diretriz de idioma\nVocê deve pensar, formular todas as notas de progresso, motivos de chamada de ferramentas e respostas finais em português."
            tag.startsWith("id") || tag.startsWith("in") ->
                "## Arahan Bahasa\nAnda harus berpikir, menulis semua catatan kemajuan, alasan pemanggilan alat, dan balasan akhir dalam bahasa Indonesia."
            tag.startsWith("ru") ->
                "## Языковая директива\nВы должны думать, формулировать все заметки о ходе выполнения, причины вызова инструментов и окончательные ответы на русском языке."
            tag.startsWith("tr") ->
                "## Dil Yönergesi\nTüm düşünceleri, ilerleme notlarını, araç çağrı nedenlerini ve nihai yanıtları Türkçe olarak oluşturmalısınız."
            else ->
                "## Communication & Reasoning Language\nAlways mirror the language of the user's prompt for all internal thinking, progress notes, tool call reasons, and final replies."
        }
    }

    /** The base prompt word is followed by the language command layer. */
    fun withLanguage(base: String, languageTag: String?): String {
        val directive = languageDirective(languageTag)
        return if (directive.isBlank()) base else "$base\n\n$directive"
    }

    fun assemble(identity: String, sections: List<String>): String = (listOf(identity) + sections).joinToString("\n\n")

    private const val GENERAL = "general"

    /** A description of your abilities. */
    internal fun read(name: String): String = Prompts.capability(name)
}

/**
 * The core own paragraphs are ranked before each ability: which entrance is used to enter the groups that are expanded before use (groups, only the entrances given by this task are listed; they will be kept after expansion, and the system prompt words will change less);
 * When there are more than two screens, how to choose and how to coordinate between the two screens (channels); after unfolding the screen, hand it over to the user and check before placing the order and sending it (handover);
 * How to read the action result when it comes with the screen (inline-screen); multiple steps at a time (batch).
 */
internal object CoreSections : PromptSections {
    override fun sections(env: PromptEnv): List<String> = listOfNotNull(
        env.gate(SystemPrompt.read("groups")).takeIf { it.lines().size > 1 },
        // The channel comparison only matters once two screen surfaces are actually open; a folded group keeps its entrance text.
        SystemPrompt.read("channels").takeIf { env.openScreens >= 2 },
        SystemPrompt.read("handover").takeIf { env.openScreens >= 1 },
        SystemPrompt.read("inline-screen").takeIf { env.inlineScreen && env.openScreens >= 1 },
        SystemPrompt.read("batch").takeIf { DO_STEPS_TOOL in env.offered },
    ).map(env::gate)
}
