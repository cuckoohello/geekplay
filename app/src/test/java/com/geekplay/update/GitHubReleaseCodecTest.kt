package com.geekplay.update

import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GitHubReleaseCodecTest {
    private val apiUrl = URL("https://api.github.com/repos/cuckoohello/geekplay/releases?per_page=30")

    @Test
    fun resolvesNewestPrereleaseBecausePreOnePointZeroVersionsArePrereleases() {
        val release = GitHubReleaseCodec.latestManifest(
            releasesJson(
                release(tag = "v0.9.7", prerelease = true),
                release(tag = "v0.9.6", prerelease = true),
            ),
            apiUrl,
        )

        assertEquals("v0.9.7", release.tag)
        assertEquals(
            "https://github.com/cuckoohello/geekplay/releases/download/v0.9.7/geekplay-0.9.7.json",
            release.url.toExternalForm(),
        )
    }

    @Test
    fun skipsDraftsAndReleasesWithoutAMatchingManifest() {
        val release = GitHubReleaseCodec.latestManifest(
            releasesJson(
                release(tag = "v0.9.9", draft = true),
                release(tag = "v0.9.8", assets = "[]"),
                release(tag = "v0.9.7"),
            ),
            apiUrl,
        )

        assertEquals("v0.9.7", release.tag)
    }

    @Test
    fun rejectsManifestsOutsideTheConfiguredRepository() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            GitHubReleaseCodec.latestManifest(
                releasesJson(
                    release(
                        tag = "v0.9.7",
                        assetUrl = "https://github.com/someone/else/releases/download/v0.9.7/geekplay-0.9.7.json",
                    ),
                ),
                apiUrl,
            )
        }

        assertEquals("GitHub releases contain no usable GeekPlay manifest", error.message)
    }

    @Test
    fun rejectsNonGitHubApiUrls() {
        assertThrows(IllegalArgumentException::class.java) {
            GitHubReleaseCodec.latestManifest(
                releasesJson(release(tag = "v0.9.7")),
                URL("https://example.test/repos/cuckoohello/geekplay/releases"),
            )
        }
    }

    private fun releasesJson(vararg releases: String): String = releases.joinToString(",", "[", "]")

    private fun release(
        tag: String,
        draft: Boolean = false,
        prerelease: Boolean = false,
        assets: String? = null,
        assetUrl: String =
            "https://github.com/cuckoohello/geekplay/releases/download/$tag/geekplay-${tag.removePrefix("v")}.json",
    ): String {
        val assetsJson = assets ?: """
            [
              {
                "name": "geekplay-${tag.removePrefix("v")}.json",
                "browser_download_url": "$assetUrl"
              }
            ]
        """.trimIndent()
        return """
            {
              "tag_name": "$tag",
              "draft": $draft,
              "prerelease": $prerelease,
              "assets": $assetsJson
            }
        """.trimIndent()
    }
}
