package com.shilapi.xcertplay.update

import java.net.URL
import org.json.JSONObject

internal object GiteeReleaseCodec {
    data class LatestManifest(
        val tag: String,
        val url: URL,
    )

    fun latestManifest(
        json: String,
        releaseApiUrl: URL,
    ): LatestManifest {
        val repository = repositoryFromApiUrl(releaseApiUrl)
        val root = JSONObject(json)
        require(!root.optBoolean("prerelease", false)) {
            "Gitee latest release must not be a prerelease"
        }
        val tag = root.getString("tag_name")
        require(RELEASE_TAG.matches(tag)) { "Invalid Gitee release tag" }
        val assets = root.getJSONArray("assets")
        val manifestUrls = buildList {
            for (index in 0 until assets.length()) {
                val asset = assets.optJSONObject(index) ?: continue
                if (asset.optString("name") == MANIFEST_FILE_NAME) {
                    add(asset.getString("browser_download_url"))
                }
            }
        }
        require(manifestUrls.size == 1) {
            "Gitee release must contain exactly one $MANIFEST_FILE_NAME asset"
        }
        val manifestUrl = URL(manifestUrls.single())
        val expectedPath =
            "/${repository.owner}/${repository.name}/releases/download/$tag/$MANIFEST_FILE_NAME"
        require(
            manifestUrl.protocol.equals("https", ignoreCase = true) &&
                manifestUrl.host.equals(GITEE_HOST, ignoreCase = true) &&
                manifestUrl.port == -1 &&
                manifestUrl.userInfo == null &&
                manifestUrl.query == null &&
                manifestUrl.ref == null &&
                manifestUrl.path == expectedPath,
        ) {
            "Invalid Gitee release manifest URL"
        }
        return LatestManifest(
            tag = tag,
            url = manifestUrl,
        )
    }

    private fun repositoryFromApiUrl(apiUrl: URL): Repository {
        val segments = apiUrl.path.split('/').filter(String::isNotBlank)
        require(
            apiUrl.protocol.equals("https", ignoreCase = true) &&
                apiUrl.host.equals(GITEE_HOST, ignoreCase = true) &&
                apiUrl.port == -1 &&
                apiUrl.userInfo == null &&
                apiUrl.query == null &&
                apiUrl.ref == null &&
                segments.size == 7 &&
                segments[0] == "api" &&
                segments[1] == "v5" &&
                segments[2] == "repos" &&
                segments[5] == "releases" &&
                segments[6] == "latest",
        ) {
            "Invalid Gitee latest-release API URL"
        }
        return Repository(
            owner = segments[3],
            name = segments[4],
        )
    }

    private data class Repository(
        val owner: String,
        val name: String,
    )

    private const val GITEE_HOST = "gitee.com"
    private const val MANIFEST_FILE_NAME = "latest.json"
    private val RELEASE_TAG = Regex("""v[0-9]+(?:\.[0-9]+){2}""")
}
