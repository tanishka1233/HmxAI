package com.hmx.assistant.core.cap.sandbox

/**
 * Packages installed in the running environment: Python and Node, plus those required by `apk:` in the skill script list
 * (py3-pypdf:PDF to get words; py3-pillow There is no built-in skill to use now, the package itself is reserved for now), and tzdata required to follow the mobile phone time zone.
 * They are all in Alpine main/community of 3.22, and the built-in running environment is loaded when building.
 * (tools/sandbox/build-runtime.py of WANT is consistent with this, BundledRuntimeTest checks).
 */
val SANDBOX_PACKAGES: List<String> = listOf(
    "python3", "nodejs", "npm", "py3-pillow", "py3-pypdf", "tzdata",
    "py3-pip", "py3-setuptools", "py3-wheel", "py3-packaging",
    "poppler-utils", "font-wqy-zenhei", "fontconfig",
    "curl", "unzip", "zip", "git", "jq",
)
