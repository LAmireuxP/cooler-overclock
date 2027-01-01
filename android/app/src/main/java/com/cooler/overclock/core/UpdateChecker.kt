package com.cooler.overclock.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/** Current app version: single source of truth is `versionName` in build.gradle.kts. */
val APP_VERSION: String
    get() = com.cooler.overclock.BuildConfig.VERSION_NAME

/** Public project page (shown in the About screen). */
const val PROJECT_URL = "https://github.com/LAmireuxP/cooler-overclock"

/** Public GitHub repository API base used by the update checker. */
const val GITHUB_API_BASE = "https://api.github.com/repos/LAmireuxP/cooler-overclock"

/** Public issue tracker page (shown in the About screen). */
const val PROJECT_ISSUES_URL = "$PROJECT_URL/issues"

private const val HTTP_TIMEOUT_MS = 8000

/** Update channel persisted in SharedPreferences (`stable` / `beta`). */
enum class UpdateChannel(val prefValue: String, val label: String) {
    STABLE("stable", "正式版"),
    BETA("beta", "测试版");

    companion object {
        fun fromPref(raw: String?): UpdateChannel =
            entries.firstOrNull {
                it.prefValue.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true)
            } ?: STABLE
    }
}

/** Result of one update check. `error == null` means the check succeeded. */
data class UpdateCheckResult(
    val currentVersion: String,
    val latestVersion: String = "",
    val hasUpdate: Boolean = false,
    val releaseNotes: String = "",
    val releaseUrl: String = "",
    val releaseName: String = "",
    val prerelease: Boolean = false,
    val channel: UpdateChannel = UpdateChannel.STABLE,
    val error: String? = null,
    val checkedAt: Long = System.currentTimeMillis(),
) {
    val ok: Boolean get() = error == null

    /** Latest version guaranteed to carry a single leading `v`, ready for display. */
    val latestDisplay: String
        get() = if (latestVersion.startsWith("v", ignoreCase = true)) latestVersion else "v$latestVersion"
}

/** UI-facing update state exposed by the repository / view model. */
data class UpdateState(
    val checking: Boolean = false,
    val result: UpdateCheckResult? = null,
) {
    val hasUpdate: Boolean get() = result?.hasUpdate == true
    val latestVersion: String get() = result?.latestVersion.orEmpty()
}

private data class SemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val pre: List<String>,
)

private fun parseSemVer(raw: String): SemVer? {
    var text = raw.trim()
    if (text.isEmpty()) return null
    if (text[0] == 'v' || text[0] == 'V') text = text.substring(1)
    text = text.substringBefore('+')
    val dash = text.indexOf('-')
    val core = if (dash >= 0) text.substring(0, dash) else text
    val pre = if (dash >= 0) {
        text.substring(dash + 1).split('.').filter { it.isNotEmpty() }
    } else {
        emptyList()
    }
    val parts = core.split('.')
    if (parts.isEmpty() || parts.size > 3) return null
    val nums = parts.map { part ->
        if (part.isEmpty() || !part.all { it.isDigit() }) return null
        part.toIntOrNull() ?: return null
    }
    return SemVer(
        major = nums.getOrElse(0) { 0 },
        minor = nums.getOrElse(1) { 0 },
        patch = nums.getOrElse(2) { 0 },
        pre = pre,
    )
}

/**
 * Semantic version comparison. Returns > 0 when [a] is newer than [b], 0 when
 * equal and < 0 when older. Unparseable versions compare as equal.
 */
fun compareSemver(a: String, b: String): Int {
    val pa = parseSemVer(a) ?: return 0
    val pb = parseSemVer(b) ?: return 0
    if (pa.major != pb.major) return pa.major.compareTo(pb.major)
    if (pa.minor != pb.minor) return pa.minor.compareTo(pb.minor)
    if (pa.patch != pb.patch) return pa.patch.compareTo(pb.patch)
    if (pa.pre.isEmpty() && pb.pre.isEmpty()) return 0
    if (pa.pre.isEmpty()) return 1
    if (pb.pre.isEmpty()) return -1
    val n = minOf(pa.pre.size, pb.pre.size)
    for (i in 0 until n) {
        val x = pa.pre[i]
        val y = pb.pre[i]
        val xn = x.toIntOrNull()
        val yn = y.toIntOrNull()
        val cmp = when {
            xn != null && yn != null -> xn.compareTo(yn)
            xn != null -> -1
            yn != null -> 1
            else -> x.compareTo(y)
        }
        if (cmp != 0) return cmp
    }
    return pa.pre.size.compareTo(pb.pre.size)
}

private fun isPrereleaseVersion(version: String): Boolean {
    val clean = version.trim().removePrefix("v").removePrefix("V")
    return clean.substringBefore('+').contains('-')
}

private data class ReleaseCandidate(
    val tag: String,
    val name: String,
    val notes: String,
    val url: String,
    val prerelease: Boolean,
)

/**
 * Zero-dependency GitHub release/tag checker (HttpURLConnection + org.json).
 *
 * * Stable channel: `/releases/latest`; on 404 falls back to `/tags?per_page=20`
 *   keeping only non-prerelease semantic versions.
 * * Beta channel: `/releases?per_page=10` (includes prereleases); if empty
 *   falls back to `/tags?per_page=20`.
 *
 * Every failure is returned as a friendly Chinese `error` — this function never
 * throws (except coroutine cancellation).
 */
object UpdateChecker {

    suspend fun checkForUpdate(
        channel: UpdateChannel,
        currentVersion: String = APP_VERSION,
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        try {
            checkInternal(channel, currentVersion)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SocketTimeoutException) {
            failure(channel, currentVersion, "请求超时，请检查网络连接后重试")
        } catch (e: UnknownHostException) {
            failure(channel, currentVersion, "无法连接 GitHub，请检查网络连接后重试")
        } catch (e: IOException) {
            val detail = e.message?.take(48)?.trim().orEmpty()
            failure(
                channel,
                currentVersion,
                if (detail.isEmpty()) "网络连接失败，请稍后重试" else "网络连接失败：$detail",
            )
        } catch (_: Throwable) {
            failure(channel, currentVersion, "检查更新失败，请稍后重试")
        }
    }

    private fun failure(channel: UpdateChannel, currentVersion: String, message: String) =
        UpdateCheckResult(
            currentVersion = currentVersion,
            channel = channel,
            error = message,
        )

    private fun checkInternal(channel: UpdateChannel, currentVersion: String): UpdateCheckResult {
        val candidate = when (channel) {
            UpdateChannel.STABLE -> fetchStable()
            UpdateChannel.BETA -> fetchBeta()
        } ?: return failure(
            channel,
            currentVersion,
            if (channel == UpdateChannel.STABLE) "暂未找到可用的正式版发布" else "暂未找到可用的发布版本",
        )

        val latest = candidate.tag.trim().removePrefix("v").removePrefix("V")
        val hasUpdate = compareSemver(latest, currentVersion) > 0
        val notes = candidate.notes.trim().ifEmpty {
            if (candidate.url.isNotBlank()) "查看 GitHub 发布页了解此版本详情。" else ""
        }
        val url = candidate.url.ifBlank { "$PROJECT_URL/releases" }
        return UpdateCheckResult(
            currentVersion = currentVersion,
            latestVersion = latest,
            hasUpdate = hasUpdate,
            releaseNotes = notes,
            releaseUrl = url,
            releaseName = candidate.name.ifBlank { candidate.tag },
            prerelease = candidate.prerelease || isPrereleaseVersion(latest),
            channel = channel,
        )
    }

    private fun fetchStable(): ReleaseCandidate? {
        val (code, body) = httpGet("$GITHUB_API_BASE/releases/latest")
        when {
            code == HttpURLConnection.HTTP_OK -> {
                val obj = runCatching { JSONObject(body) }.getOrNull()
                if (obj != null && !obj.optBoolean("draft", false) && !obj.optBoolean("prerelease", false)) {
                    val tag = obj.optString("tag_name", "").trim()
                    if (tag.isNotEmpty() && parseSemVer(tag) != null) {
                        return ReleaseCandidate(
                            tag = tag,
                            name = obj.optString("name", ""),
                            notes = obj.optString("body", ""),
                            url = obj.optString("html_url", ""),
                            prerelease = false,
                        )
                    }
                }
                // Unexpected payload: fall through to tag fallback.
                return fetchFromTags(includePrerelease = false)
            }
            code == HttpURLConnection.HTTP_NOT_FOUND -> return fetchFromTags(includePrerelease = false)
            else -> throw IOException(httpMessage(code))
        }
    }

    private fun fetchBeta(): ReleaseCandidate? {
        val (code, body) = httpGet("$GITHUB_API_BASE/releases?per_page=10")
        when (code) {
            HttpURLConnection.HTTP_OK -> {
                val array = runCatching { JSONArray(body) }.getOrNull()
                var best: ReleaseCandidate? = null
                if (array != null) {
                    for (i in 0 until array.length()) {
                        val obj = array.optJSONObject(i) ?: continue
                        if (obj.optBoolean("draft", false)) continue
                        val tag = obj.optString("tag_name", "").trim()
                        if (tag.isEmpty() || parseSemVer(tag) == null) continue
                        val candidate = ReleaseCandidate(
                            tag = tag,
                            name = obj.optString("name", ""),
                            notes = obj.optString("body", ""),
                            url = obj.optString("html_url", ""),
                            prerelease = obj.optBoolean("prerelease", false),
                        )
                        if (best == null || compareSemver(candidate.tag, best.tag) > 0) best = candidate
                    }
                }
                return best ?: fetchFromTags(includePrerelease = true)
            }
            HttpURLConnection.HTTP_NOT_FOUND -> return fetchFromTags(includePrerelease = true)
            else -> throw IOException(httpMessage(code))
        }
    }

    /** Shared `/tags` fallback; [includePrerelease] decides whether `-rc` tags count. */
    private fun fetchFromTags(includePrerelease: Boolean): ReleaseCandidate? {
        val (code, body) = httpGet("$GITHUB_API_BASE/tags?per_page=20")
        if (code != HttpURLConnection.HTTP_OK) throw IOException(httpMessage(code))
        val array = runCatching { JSONArray(body) }.getOrNull() ?: return null
        var best: ReleaseCandidate? = null
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val tag = obj.optString("name", "").trim()
            val parsed = parseSemVer(tag) ?: continue
            if (!includePrerelease && parsed.pre.isNotEmpty()) continue
            val url = obj.optString("html_url", "").ifBlank {
                "$PROJECT_URL/releases/tag/$tag"
            }
            val candidate = ReleaseCandidate(
                tag = tag,
                name = tag,
                notes = "",
                url = url,
                prerelease = includePrerelease && isPrereleaseVersion(tag),
            )
            if (best == null || compareSemver(candidate.tag, best.tag) > 0) best = candidate
        }
        return best
    }

    private fun httpMessage(code: Int): String = when (code) {
        HttpURLConnection.HTTP_FORBIDDEN ->
            "GitHub API 请求受限（HTTP 403，可能触发限流），请稍后重试"
        HttpURLConnection.HTTP_NOT_FOUND -> "未找到发布信息（HTTP 404）"
        in 500..599 -> "GitHub 服务暂时不可用（HTTP $code），请稍后重试"
        else -> "检查更新失败（HTTP $code），请稍后重试"
    }

    private fun httpGet(url: String): Pair<Int, String> {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "GET"
            connection.connectTimeout = HTTP_TIMEOUT_MS
            connection.readTimeout = HTTP_TIMEOUT_MS
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            connection.setRequestProperty("User-Agent", "CoolerOverclock/$APP_VERSION (Android)")
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            code to text
        } finally {
            connection.disconnect()
        }
    }
}
