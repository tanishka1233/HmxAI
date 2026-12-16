package com.hmx.assistant.opencode

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class OpenCodeReleaseTest {
    @Test
    fun parsesTheLatestRelease() {
        val release = OpenCodeReleases.parseLatest(
            """{"version":"2.5.1","metadata":{"package":"@opencode/cli","targets":["linux-arm64-musl"]}}""",
        )
        assertEquals("2.5.1", release.version)
        assertEquals("@opencode/cli", release.packageName)
    }

    @Test
    fun latestWithoutPackageFallsBackToTheCliName() {
        assertEquals("@opencode/cli", OpenCodeReleases.parseLatest("""{"version":"v2.6.0"}""").packageName)
        assertEquals("2.6.0", OpenCodeReleases.parseLatest("""{"version":"v2.6.0"}""").version)
    }

    @Test
    fun parsesTheRegistryArtifact() {
        val artifact = OpenCodeReleases.parseArtifact(
            """{"name":"@opencode/cli-linux-arm64-musl","version":"2.5.1","dist":{"tarball":"https://registry.npmjs.org/@opencode/cli-linux-arm64-musl/-/cli-linux-arm64-musl-2.5.1.tgz","integrity":"sha512-abc","unpackedSize":263134312}}""",
            "2.5.1",
        )
        assertEquals(
            "https://registry.npmjs.org/@opencode/cli-linux-arm64-musl/-/cli-linux-arm64-musl-2.5.1.tgz",
            artifact.url,
        )
        assertEquals("sha512-abc", artifact.integrity)
        assertEquals(263134312L, artifact.size)
        assertEquals("2.5.1", artifact.version)
    }

    @Test
    fun rejectsNonHttpsOrUnverifiedArtifacts() {
        assertThrows(OpenCodeMetadataException::class.java) {
            OpenCodeReleases.parseArtifact(
                """{"dist":{"tarball":"http://example.test/x.tgz","integrity":"sha512-abc"}}""", "1",
            )
        }
        assertThrows(OpenCodeMetadataException::class.java) {
            OpenCodeReleases.parseArtifact(
                """{"dist":{"tarball":"https://example.test/x.tgz","integrity":"sha1-abc"}}""", "1",
            )
        }
        assertThrows(OpenCodeMetadataException::class.java) {
            OpenCodeReleases.parseArtifact("""{"dist":{}}""", "1")
        }
        assertThrows(OpenCodeMetadataException::class.java) {
            OpenCodeReleases.parseLatest("not json")
        }
    }

    @Test
    fun picksTheMuslTargetForThePhonesWeSupport() {
        assertEquals("linux-arm64-musl", OpenCodeReleases.target(listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals("linux-x64-musl", OpenCodeReleases.target(listOf("x86_64")))
        assertNull(OpenCodeReleases.target(listOf("armeabi-v7a")))
    }

    @Test
    fun buildsThePlatformPackageAndRegistryUrl() {
        assertEquals(
            "@opencode/cli-linux-arm64-musl",
            OpenCodeReleases.platformPackage("@opencode/cli", "linux-arm64-musl"),
        )
        assertEquals("cli-linux-arm64-musl", OpenCodeReleases.platformPackage("cli", "linux-arm64-musl"))
        assertEquals(
            "https://registry.npmjs.org/@opencode/cli-linux-arm64-musl/2.5.1",
            OpenCodeReleases.registryUrl("@opencode/cli", "linux-arm64-musl", "2.5.1"),
        )
    }
}
