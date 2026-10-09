package com.shilapi.xcertplay.update

import android.content.Context
import android.util.Log
import java.util.Locale
import org.json.JSONObject

internal data class EmbeddedReleaseNotes(
    val versionName: String,
    val releaseNotes: String,
)

internal object EmbeddedReleaseNotesCodec {
    fun decode(
        json: String,
        preferredLanguage: String,
    ): List<EmbeddedReleaseNotes> {
        require(json.toByteArray(Charsets.UTF_8).size <= MAX_DOCUMENT_BYTES) {
            "Embedded release notes are too large"
        }
        val root = JSONObject(json)
        require(root.getInt("schemaVersion") == SCHEMA_VERSION) {
            "Unsupported embedded release-notes schema"
        }
        val releases = root.getJSONArray("releases")
        require(releases.length() in 1..MAX_RELEASES) {
            "Embedded release notes must contain 1..$MAX_RELEASES releases"
        }
        val preferredNotesKey =
            if (preferredLanguage.lowercase(Locale.US).startsWith("zh")) "zh-CN" else "en"
        val versionNames = mutableSetOf<String>()
        return buildList(releases.length()) {
            for (index in 0 until releases.length()) {
                val release = releases.getJSONObject(index)
                val versionName = release.getString("versionName")
                require(VERSION_NAME.matches(versionName)) {
                    "Invalid embedded release version name"
                }
                require(versionNames.add(versionName)) {
                    "Duplicate embedded release version $versionName"
                }
                val notes = release.getJSONObject("releaseNotes")
                val english = notes.getString("en").trim()
                val simplifiedChinese = notes.getString("zh-CN").trim()
                require(english.isNotEmpty() && simplifiedChinese.isNotEmpty()) {
                    "Embedded release $versionName has empty release notes"
                }
                require(
                    english.length <= MAX_RELEASE_NOTES_LENGTH &&
                        simplifiedChinese.length <= MAX_RELEASE_NOTES_LENGTH,
                ) {
                    "Embedded release $versionName notes are too long"
                }
                add(
                    EmbeddedReleaseNotes(
                        versionName = versionName,
                        releaseNotes = if (preferredNotesKey == "zh-CN") {
                            simplifiedChinese
                        } else {
                            english
                        },
                    ),
                )
            }
        }
    }

    fun forVersion(
        json: String,
        versionName: String,
        preferredLanguage: String,
    ): EmbeddedReleaseNotes? =
        decode(json, preferredLanguage).singleOrNull { it.versionName == versionName }

    private val VERSION_NAME = Regex("""[0-9]+(?:\.[0-9]+){1,3}""")
    private const val SCHEMA_VERSION = 1
    private const val MAX_RELEASES = 100
    private const val MAX_DOCUMENT_BYTES = 128 * 1024
    private const val MAX_RELEASE_NOTES_LENGTH = 4_096
}

internal object EmbeddedReleaseNotesStore {
    fun load(
        context: Context,
        versionName: String,
        preferredLanguage: String,
    ): EmbeddedReleaseNotes? = runCatching {
        val json = context.assets.open(ASSET_NAME).bufferedReader(Charsets.UTF_8).use {
            it.readText()
        }
        EmbeddedReleaseNotesCodec.forVersion(json, versionName, preferredLanguage)
    }.onFailure { error ->
        Log.e(TAG, "Could not load embedded release notes for $versionName", error)
    }.getOrNull()

    internal const val ASSET_NAME = "geekplay-release-notes.json"
    private const val TAG = "GeekPlayReleaseNotes"
}
