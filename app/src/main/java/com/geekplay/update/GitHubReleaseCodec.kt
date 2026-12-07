// SPDX-License-Identifier: GPL-3.0-or-later
package com.geekplay.update

import java.net.URL
import org.json.JSONArray

/**
 * Resolves the newest published GeekPlay manifest from the GitHub releases list.
 *
 * The list endpoint is used instead of `/releases/latest` because pre-1.0 releases are published
 * as prereleases, which the latest endpoint hides.
 */
internal object GitHubReleaseCodec {
    data class LatestManifest(
        val tag: String,
        val url: URL,
    )

    fun latestManifest(
        json: String,
        releasesApiUrl: URL,
    ): LatestManifest {
        val repository = repositoryFromApiUrl(releasesApiUrl)
        val releases = JSONArray(json)
        for (index in 0 until releases.length()) {
            val release = releases.optJSONObject(index) ?: continue
            if (release.optBoolean("draft", false)) continue
            val tag = release.optString("tag_name")
            if (!RELEASE_TAG.matches(tag)) continue
            val manifestFileName = "geekplay-${tag.removePrefix("v")}.json"
            val assets = release.optJSONArray("assets") ?: continue
            val manifestUrls = buildList {
                for (assetIndex in 0 until assets.length()) {
                    val asset = assets.optJSONObject(assetIndex) ?: continue
                    if (asset.optString("name") == manifestFileName) {
                        add(asset.optString("browser_download_url"))
                    }
                }
            }
            if (manifestUrls.size != 1) continue
            val manifestUrl = runCatching { URL(manifestUrls.single()) }.getOrNull() ?: continue
            val expectedPath =
                "/${repository.owner}/${repository.name}/releases/download/$tag/$manifestFileName"
            if (
                manifestUrl.protocol.equals("https", ignoreCase = true) &&
                manifestUrl.host.equals(GITHUB_HOST, ignoreCase = true) &&
                manifestUrl.port == -1 &&
                manifestUrl.userInfo == null &&
                manifestUrl.query == null &&
                manifestUrl.ref == null &&
                manifestUrl.path == expectedPath
            ) {
                return LatestManifest(tag = tag, url = manifestUrl)
            }
        }
        throw IllegalArgumentException("GitHub releases contain no usable GeekPlay manifest")
    }

    private fun repositoryFromApiUrl(apiUrl: URL): Repository {
        val segments = apiUrl.path.split('/').filter(String::isNotBlank)
        val query = apiUrl.query
        require(
            apiUrl.protocol.equals("https", ignoreCase = true) &&
                apiUrl.host.equals(API_HOST, ignoreCase = true) &&
                apiUrl.port == -1 &&
                apiUrl.userInfo == null &&
                apiUrl.ref == null &&
                (query == null || PER_PAGE_QUERY.matches(query)) &&
                segments.size == 4 &&
                segments[0] == "repos" &&
                segments[3] == "releases",
        ) {
            "Invalid GitHub releases API URL"
        }
        return Repository(
            owner = segments[1],
            name = segments[2],
        )
    }

    private data class Repository(
        val owner: String,
        val name: String,
    )

    private const val API_HOST = "api.github.com"
    private const val GITHUB_HOST = "github.com"
    private val PER_PAGE_QUERY = Regex("""per_page=[0-9]{1,3}""")
    private val RELEASE_TAG = Regex("""v[0-9]+(?:\.[0-9]+){2}""")
}
