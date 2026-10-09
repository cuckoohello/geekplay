package com.shilapi.xcertplay.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class EmbeddedReleaseNotesTest {
    @Test
    fun packagedAssetContainsCurrentVersionNotes() {
        val release = EmbeddedReleaseNotesStore.load(
            context = RuntimeEnvironment.getApplication(),
            versionName = "0.2.94",
            preferredLanguage = "zh-CN",
        )

        assertNotNull(release)
        assertEquals("0.2.94", release?.versionName)
        assertEquals(true, release?.releaseNotes?.contains("CarLife"))
    }

    @Test
    fun selectsRequestedVersionAndLanguage() {
        val json = releaseNotesJson()

        assertEquals(
            EmbeddedReleaseNotes("0.2.94", "中文变更"),
            EmbeddedReleaseNotesCodec.forVersion(json, "0.2.94", "zh-CN"),
        )
        assertEquals(
            EmbeddedReleaseNotes("0.2.93", "Previous changes"),
            EmbeddedReleaseNotesCodec.forVersion(json, "0.2.93", "en-US"),
        )
        assertNull(EmbeddedReleaseNotesCodec.forVersion(json, "0.2.92", "en"))
    }

    @Test
    fun rejectsDuplicateVersions() {
        val duplicate = """
            {
              "schemaVersion": 1,
              "releases": [
                {
                  "versionName": "0.2.94",
                  "releaseNotes": {"en": "First", "zh-CN": "第一项"}
                },
                {
                  "versionName": "0.2.94",
                  "releaseNotes": {"en": "Second", "zh-CN": "第二项"}
                }
              ]
            }
        """.trimIndent()

        val error = assertThrows(IllegalArgumentException::class.java) {
            EmbeddedReleaseNotesCodec.decode(duplicate, "en")
        }

        assertEquals("Duplicate embedded release version 0.2.94", error.message)
    }

    @Test
    fun rejectsMissingLocalizedNotes() {
        val missingChinese = """
            {
              "schemaVersion": 1,
              "releases": [
                {
                  "versionName": "0.2.94",
                  "releaseNotes": {"en": "Changes", "zh-CN": ""}
                }
              ]
            }
        """.trimIndent()

        val error = assertThrows(IllegalArgumentException::class.java) {
            EmbeddedReleaseNotesCodec.decode(missingChinese, "en")
        }

        assertEquals("Embedded release 0.2.94 has empty release notes", error.message)
    }

    private fun releaseNotesJson(): String =
        """
        {
          "schemaVersion": 1,
          "releases": [
            {
              "versionName": "0.2.94",
              "releaseNotes": {
                "en": "Current changes",
                "zh-CN": "中文变更"
              }
            },
            {
              "versionName": "0.2.93",
              "releaseNotes": {
                "en": "Previous changes",
                "zh-CN": "历史变更"
              }
            }
          ]
        }
        """.trimIndent()
}
