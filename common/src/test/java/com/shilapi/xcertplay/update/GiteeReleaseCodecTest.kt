package com.shilapi.xcertplay.update

import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GiteeReleaseCodecTest {
    private val apiUrl =
        URL("https://gitee.com/api/v5/repos/cuckoohello/geekplay-releases/releases/latest")

    @Test
    fun resolvesLatestManifestFromConfiguredRepositoryAndTag() {
        val release = GiteeReleaseCodec.latestManifest(
            releaseJson(),
            apiUrl,
        )

        assertEquals("v0.2.95", release.tag)
        assertEquals(
            "https://gitee.com/cuckoohello/geekplay-releases/" +
                "releases/download/v0.2.95/geekplay-0.2.95.json",
            release.url.toExternalForm(),
        )
    }

    @Test
    fun rejectsDuplicateLatestManifestAssets() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            GiteeReleaseCodec.latestManifest(
                releaseJson(
                    assets = """
                    [
                      {
                        "name": "geekplay-0.2.95.json",
                        "browser_download_url":
                          "https://gitee.com/cuckoohello/geekplay-releases/releases/download/v0.2.95/geekplay-0.2.95.json"
                      },
                      {
                        "name": "geekplay-0.2.95.json",
                        "browser_download_url":
                          "https://gitee.com/cuckoohello/geekplay-releases/releases/download/v0.2.95/geekplay-0.2.95.json"
                      }
                    ]
                    """.trimIndent(),
                ),
                apiUrl,
            )
        }

        assertEquals(
            "Gitee release must contain exactly one geekplay-0.2.95.json asset",
            error.message,
        )
    }

    @Test
    fun rejectsManifestFromAnotherRepository() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            GiteeReleaseCodec.latestManifest(
                releaseJson(
                    assets = """
                    [
                      {
                        "name": "geekplay-0.2.95.json",
                        "browser_download_url":
                          "https://gitee.com/attacker/repo/releases/download/v0.2.95/geekplay-0.2.95.json"
                      }
                    ]
                    """.trimIndent(),
                ),
                apiUrl,
            )
        }

        assertEquals("Invalid Gitee release manifest URL", error.message)
    }

    @Test
    fun rejectsPrereleaseAndUnexpectedApiHost() {
        val prereleaseError = assertThrows(IllegalArgumentException::class.java) {
            GiteeReleaseCodec.latestManifest(
                releaseJson(prerelease = true),
                apiUrl,
            )
        }
        assertEquals(
            "Gitee latest release must not be a prerelease",
            prereleaseError.message,
        )

        val hostError = assertThrows(IllegalArgumentException::class.java) {
            GiteeReleaseCodec.latestManifest(
                releaseJson(),
                URL(
                    "https://example.test/api/v5/repos/" +
                        "cuckoohello/geekplay-releases/releases/latest",
                ),
            )
        }
        assertEquals("Invalid Gitee latest-release API URL", hostError.message)
    }

    private fun releaseJson(
        prerelease: Boolean = false,
        assets: String = """
            [
              {
                "name": "geekplay-0.2.95.json",
                "browser_download_url":
                  "https://gitee.com/cuckoohello/geekplay-releases/releases/download/v0.2.95/geekplay-0.2.95.json"
              }
            ]
        """.trimIndent(),
    ): String =
        """
        {
          "id": 95,
          "tag_name": "v0.2.95",
          "prerelease": $prerelease,
          "assets": $assets
        }
        """.trimIndent()
}
