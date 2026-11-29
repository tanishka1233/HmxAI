# HMX-AI Identity Transformation Report

Branch feature/hmx-identity-migration. No merge to main, no force-push, main preserved, GitHub repo tanishka1233/HmxAI not renamed. **No local APK builds.** Verification = Git, file inspection, static checks, XML/YAML/shell validation, python3 tools/i18n/translations.py check, GitHub API/CLI + **GitHub Actions** (workflow_dispatch).

## Final identity

- App display name **MAX** (app_name; MAX Dev; MAX Logs).
- Android applicationId = **com.hmx.assistant**; namespace = **com.hmx.assistant**; Kotlin/Java package com.hmx.assistant.
- Product / project / legal / CLI branding **HMXPANEL**; root project HMXAI; repo unchanged.
- **English-only** first-party user-facing text. (see audits below.)

## Audit deliverables (committed separately from migration)

docs/audit/:
- HMX_AI_FULL_SOURCE_AUDIT.md, HMX_AI_ARCHITECTURE.md, HMX_AI_FEATURE_INVENTORY.md, HMX_AI_SECURITY_AUDIT.md, HMX_AI_CODE_QUALITY_AUDIT.md, HMX_AI_BUILD_SYSTEM_AUDIT.md, HMX_AI_DEPENDENCY_INVENTORY.md, HMX_AI_CI_CD_AUDIT.md (retained), HMX_AI_IDENTITY_MIGRATION_REPORT.md, HMX_AI_ENGLISH_LOCALIZATION_AUDIT.md, **HMX_AI_ENGLISH_ONLY_AUDIT.md** (new second exhaustive scan), plus docs/HMX_AI_RELEASE_BUILD_REPORT.md.
- Audit docs committed separately from identity migration.

## Package / namespace migration summary

com.wangzan101.mika → com.hmx.assistant everywhere: declarations, imports, source roots, R, manifests, providers/FileProvider, custom action …SCHEDULE, deep links, <queries>, meta-data, AIDL, ProGuard/R8, Gradle, KSP/Dagger/Room, CI, tests. Preserve com.wangzan101.mika only in upstream URLs/attribution/history/license + docs/audit/openspec/licenses. See docs/audit/HMX_AI_IDENTITY_MIGRATION_REPORT.md.

## Branding summary

Mika→MAX (assistant/user-facing); Mika→HMXPANEL (project/legal/CLI); preserve Mika* internal ids, mika, mika-phone-cli, mika@…, Download/Mika, Pictures/Mika, Music/Mika, Movies/Mika, Download/Mika Browser, Theme.Mika, Mika-$tag.apk, wangzan101, @wangzan101, upstream github.com/wangzan101/Mika|mika, x.com/wangzan101, NOTICE, LICENSE, Apache-2.0, licenses/. ADB mika@${Build.MODEL}→hmx@${Build.MODEL}.

## English-only scope & retained exceptions

User-facing UI + first-party hardcoded + prompts + comments + docs + config translated where possible; values-* locale dirs retained + key/placeholder parity; default values/ English and branded MAX; localized values-* keep their upstream translations (asserted by tests) and are documented as intentional localization, not untranslated first-party text. Retained (documented in HMX_AI_ENGLISH_ONLY_AUDIT.md + HMX_AI_ENGLISH_LOCALIZATION_AUDIT.md): machine-readable matching keywords/protocol tokens; core model-facing Chinese + PersonaPrompt.DEFAULT_NICKNAME + core snapshots; test data/fixtures/snapshots; third-party; legal; proper nouns; historical; mika*; language autonyms. **Unresolved: none newly introduced.** Honestly: a repo-wide Unicode scan still lists ~55k retained matching lines (not user-facing); no false “zero” claim.

## Constraints honored

No new features, no redesign, no unrelated refactor, no dependency/Gradle upgrade, no AI-provider architecture change, no DB schema change, no signing-credential change, gradlew 100755 preserved, applicationIdSuffix .dev/.logs unchanged, no secrets exposed, no local builds, no force-push, main untouched.

## Remaining external configuration needs (not in repo)

Re-register **com.hmx.assistant** (+ .com.hmx.assistant.dev/.com.hmx.assistant.logs if used) in Firebase Console / Google Cloud OAuth / Play / Android package lists tied to old com.wangzan101.mika; replace google-services.json, OAuth client IDs, intent-filter/deep-link registration; third-party SDK package registration (Volcengine, WeChat, Shizuku, MCP clientName, OAuth redirect http://127.0.0.1); Play Store app id + signing continuity (KEYSTORE_BASE64,KEYSTORE_PASSWORD,KEY_ALIAS,KEY_PASSWORD,GITHUB_TOKEN in repo CI unchanged); mika-phone-cli CLI name retained; re-pair mika@…→hmx@… ADB once; mika@sandbox, Download/Mika*, mika, mika@, Theme.Mika, Mika* retained; upstream wangzan101/Mika, NOTICE/LICENSE intact. mcp_usb_client_instructions → HMXPANEL; mika-phone-cli command preserved.

## CI / verification

- python3 tools/i18n/translations.py check → **4437 resources / 13 UI languages PASS**.
- XML well-formed; YAML (.github/workflows, ISSUE_TEMPLATE) valid; git diff --check; old-package + branding scans clean (exceptions above); resource-key consistency.
- GitHub Actions workflow_dispatch run **46277254497** on commit **a81723f** → **SUCCESS** (all jobs green): core (JVM) unit tests; cli (Python) contract/tool tests + translation checks; relay (Go); app (Android) unit tests + assembleDebug + compileDebugAndroidTestKotlin + signed assembleRelease. Both APKs built, signature-verified and uploaded:
  - debug APK artifact **HMX-AI-debug-a81723f93f59b51a80db844784876e1779300b54** (167,617,629 bytes).
  - signed release APK artifact **HMX-AI-release-a81723f93f59b51a80db844784876e1779300b54** (286,951,021 bytes).
- Earlier runs 46257467252 / 46259837869 / 46261213266 / 46263171180 / 46274299034 failed on migration-side test/doc assertions; each was fixed (stale package paths, translated expectations, prompt-length trim, licenses headings, docs class spans). Signing secrets unchanged; release-only on non-PR.
- **Git commit:** identity migration + audit/docs + CI-fix commits; final green commit a81723f on feature/hmx-identity-migration. No local APK built.
