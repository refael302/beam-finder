package io.github.refael302.beamfinder.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Checks GitHub Releases for a newer build and lists installable releases for manual
 * upgrade/downgrade. Uses `/releases/latest` for the quick check and `/releases` for the catalog.
 */
class GitHubReleaseChecker(
    private val client: OkHttpClient,
    private val repo: String = "refael302/beam-finder",
) : UpdateChecker {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun check(currentVersion: String): UpdateResult = withContext(Dispatchers.IO) {
        try {
            fetchLatest(currentVersion)
        } catch (e: IOException) {
            UpdateResult.Error(e.message ?: "network error")
        } catch (e: SerializationException) {
            UpdateResult.Error(e.message ?: "invalid response")
        }
    }

    override suspend fun listReleases(currentVersion: String): ReleaseListResult =
        withContext(Dispatchers.IO) {
            try {
                fetchCatalog(currentVersion)
            } catch (e: IOException) {
                ReleaseListResult.Error(e.message ?: "network error")
            } catch (e: SerializationException) {
                ReleaseListResult.Error(e.message ?: "invalid response")
            }
        }

    private fun fetchLatest(currentVersion: String): UpdateResult {
        val release = getRelease("https://api.github.com/repos/$repo/releases/latest")
            ?: return UpdateResult.Error("no releases yet")
        val latest = SemVer.parse(release.tagName)
            ?: return UpdateResult.Error("bad version tag: ${release.tagName}")
        val current = SemVer.parse(currentVersion)
            ?: return UpdateResult.Error("bad current version: $currentVersion")

        if (latest <= current) return UpdateResult.UpToDate

        val info = toUpdateInfo(release, latest) ?: return UpdateResult.Error("no APK asset")
        return UpdateResult.Available(info)
    }

    private fun fetchCatalog(currentVersion: String): ReleaseListResult {
        val current = SemVer.parse(currentVersion)
            ?: return ReleaseListResult.Error("bad current version: $currentVersion")

        val request = Request.Builder()
            .url("https://api.github.com/repos/$repo/releases?per_page=$CATALOG_PAGE_SIZE")
            .header("Accept", "application/vnd.github+json")
            .build()

        client.newCall(request).execute().use { response ->
            if (response.code == 404) return ReleaseListResult.Error("no releases yet")
            if (!response.isSuccessful) return ReleaseListResult.Error("HTTP ${response.code}")
            val body = response.body?.string() ?: return ReleaseListResult.Error("empty response")
            val releases = json.decodeFromString<List<GitHubRelease>>(body)
            val entries = releases.mapNotNull { release ->
                if (release.draft || release.prerelease) return@mapNotNull null
                val version = SemVer.parse(release.tagName) ?: return@mapNotNull null
                val info = toUpdateInfo(release, version) ?: return@mapNotNull null
                ReleaseEntry(info, versionRelation(current, version))
            }
            if (entries.isEmpty()) return ReleaseListResult.Error("no releases yet")
            return ReleaseListResult.Ok(entries)
        }
    }

    /** GET one release JSON object; 404 → null (no releases published yet). */
    private fun getRelease(url: String): GitHubRelease? {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .build()
        client.newCall(request).execute().use { response ->
            if (response.code == 404) return null
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body?.string() ?: throw IOException("empty response")
            return json.decodeFromString(body)
        }
    }

    private fun toUpdateInfo(release: GitHubRelease, version: SemVer): UpdateInfo? {
        val apks = release.assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        val apk = apks.firstOrNull { PREFERRED_ASSET.matches(it.name) } ?: apks.firstOrNull()
        return UpdateInfo(
            versionName = version.toString(),
            releaseNotes = release.body,
            pageUrl = release.htmlUrl,
            downloadUrl = apk?.downloadUrl,
        )
    }

    private companion object {
        const val CATALOG_PAGE_SIZE = 30

        /** beam-finder-github-*.apk */
        val PREFERRED_ASSET = Regex("^beam-finder-github-.*\\.apk$", RegexOption.IGNORE_CASE)
    }

    @Serializable
    private data class GitHubRelease(
        @SerialName("tag_name") val tagName: String,
        @SerialName("html_url") val htmlUrl: String? = null,
        val body: String? = null,
        val draft: Boolean = false,
        val prerelease: Boolean = false,
        val assets: List<GitHubAsset> = emptyList(),
    )

    @Serializable
    private data class GitHubAsset(
        val name: String,
        @SerialName("browser_download_url") val downloadUrl: String,
    )
}
