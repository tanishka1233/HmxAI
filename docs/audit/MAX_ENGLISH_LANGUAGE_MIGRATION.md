# MAX English Language Migration — Audit

Branch: `feature/max-english-ai`
Scope: translate first-party AI instructions and AI-generated default content into English; translate first-party source comments into English; preserve Android localization resources and multilingual recognition.

## 1. AI prompt files inspected
- `core/src/main/resources/prompts/**/*.md` (system, principles, capabilities, tools, feedback, roles, persona)
- `core/src/main/resources/skills/skill-authoring/SKILL.md`
- `core/src/main/resources/skills/content-transcribe/references/transcript-output-formats.md`
- `core/src/main/kotlin/.../core/agent/SystemPrompt.kt` (`languageDirective`)
- `core/src/main/kotlin/.../core/personal/PersonalAgent.kt`
- `core/src/main/kotlin/.../core/learn/teach/Teach.kt`, `TeachRoute.kt`
- `core/src/main/kotlin/.../core/learn/skills/SkillDrafter.kt`, `SkillOutcomes.kt`
- `core/src/main/kotlin/.../core/learn/memory/MemoryExtractor.kt`, `TaskMemoryRecorder.kt`
- `core/src/main/kotlin/.../core/model/*` provider error messages

## 2. AI instructions translated
- Prompt markdown Chinese fragments (README, feedback comments, route_match example, skill_draft bullet, task_stages labels, verifier example, run_command example, sandbox placeholders)
- Skill authoring example values and bullet
- Transcript output format examples
- Model provider error messages (Anthropic/Gemini/OpenAI/Responses/HttpSupport/DecisionModel/VisionService/ModelJson)
- ModelPool member errors
- PersonalAgent default assistant messages, prompt labels, tool specs
- Teach generated skill content and demonstrated-skill caveats
- SkillDrafter generated action lines
- MemoryExtractor generated notes
- TaskMemoryRecorder generated lines and status labels
- ScreenMapRender, EvidenceLog, RootGroup, ConditionOutcome, SpawnAgent, UserScreen, ActionRecorder, DeskTools, Channel title, RouteReplay note, SelfCheckReport, Scoring classification

## 3. Skills inspected
- `skill-authoring` (translated example + bullet)
- `content-transcribe` (translated example transcript)
- demonstrated skill generation in `Teach.kt` (English headings + prose)

## 4. Memory instructions inspected
- `MemoryExtractor` (notes + prompt labels)
- `TaskMemoryRecorder` (status maps, tags, prefixes; backward-compatible site prefix)

## 5. Assistant response configuration inspected
- `SystemPrompt.languageDirective` (per-language directives preserved; English default when app language is English)
- `PersonalAgent` summary instruction

## 6. Source files with non-English comments
- 638 Chinese/Japanese comment lines across 372 files (app + core, main + tests + testFixtures + chatgptCheck)

## 7. Comments translated
- All 638 comment lines translated to English (verified: `REMAINING COMMENT LINES: 0`)

## 8. Files intentionally preserved
- Android localization resources (`res/values*`)
- Multilingual recognition dictionaries and matching logic (IrreversibleDetector, MemoryRequests, LimitNotice, Grounding, TaskStages, SiteCommands keywords, click-fallback, splash scan, login probe, etc.)
- `ListFailure.text` source wording (localized via `ModelsCopy`)
- `StopSummary` localization table
- Knowledge content (`core/src/main/resources/knowledge/**`)
- Voice model display names, provider preset names
- Test input strings and fixtures
- `WEB_CHANNEL_PREFIX` / `CHANNEL_PREFIX` markers
- `CANCELLED_OUTCOME` marker
- `AttachmentLines` prefix (protocol)
- Internal data labels used by verifier/evidence parsing (`当前 App:`, `网页标题`, `网页正文`, `退出码`, `生效`, `画面没变化`, `依据`)
- KnowledgeIndex/SiteCommands build-time validation messages (internal build tooling)

## 9. Recognition dictionaries verified unchanged
- Chinese/Japanese/Korean/Hindi recognition keywords untouched
- Recognition tests intact

## 10. Localization resources verified unchanged
- All `res/values*` directories unchanged; default resources remain English except intentional language-native labels
