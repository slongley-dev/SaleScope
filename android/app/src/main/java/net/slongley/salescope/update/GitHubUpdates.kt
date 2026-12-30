package net.slongley.salescope.update

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import net.slongley.salescope.data.json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal const val GITHUB_REPOSITORY = "https://github.com/slongley-dev/SaleScope"
private const val RELEASES_API = "https://api.github.com/repos/slongley-dev/SaleScope/releases/latest"
private const val MAX_METADATA = 512 * 1024L
private const val MAX_APK = 128 * 1024 * 1024L

internal class UpdateFailure(message: String) : IOException(message)

internal data class UpdateRelease(
    val version: SemVer,
    val notes: String,
    val apk: HttpUrl,
    val size: Long,
    val sha256: String,
)

internal sealed interface ReleaseCheck {
    data class Available(val release: UpdateRelease) : ReleaseCheck
    data object Current : ReleaseCheck
    data object NoRelease : ReleaseCheck
}

@Serializable
private data class ReleaseDto(
    @SerialName("tag_name") val tag: String,
    val draft: Boolean,
    val prerelease: Boolean,
    val body: String? = null,
    val assets: List<AssetDto> = emptyList(),
)

@Serializable
private data class AssetDto(
    val name: String,
    val size: Long,
    val digest: String? = null,
    val state: String,
    @SerialName("browser_download_url") val url: String,
)

internal class GitHubUpdates(
    private val endpoint: HttpUrl = RELEASES_API.toHttpUrl(),
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.MINUTES)
        .build(),
) {
    suspend fun latest(installed: SemVer): ReleaseCheck {
        val request = Request.Builder().url(endpoint)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .build()
        return execute(request) { response ->
            if (response.code == 404) return@execute ReleaseCheck.NoRelease
            requireSuccess(response)
            val source = response.body?.source() ?: throw UpdateFailure("GitHub вернул пустой ответ.")
            if (source.request(MAX_METADATA + 1)) throw UpdateFailure("Ответ GitHub слишком большой.")
            val release = try {
                json.decodeFromString<ReleaseDto>(source.readUtf8())
            } catch (_: SerializationException) {
                throw UpdateFailure("Не удалось прочитать данные релиза GitHub.")
            }
            if (release.draft || release.prerelease) return@execute ReleaseCheck.NoRelease
            val version = SemVer.parse(release.tag) ?: throw UpdateFailure("У релиза GitHub некорректная версия.")
            if (version.prerelease.isNotEmpty()) return@execute ReleaseCheck.NoRelease
            if (version <= installed) return@execute ReleaseCheck.Current
            val name = "SaleScope-${version.core}.apk"
            val asset = release.assets.singleOrNull { it.state == "uploaded" && it.name == name }
                ?: throw UpdateFailure("В релизе ${version.core} нет APK для SaleScope.")
            val expected = GITHUB_REPOSITORY.toHttpUrl().newBuilder()
                .addPathSegments("releases/download").addPathSegment(release.tag).addPathSegment(name).build()
            if (asset.url.toHttpUrlOrNull() != expected || asset.size !in 1..MAX_APK) {
                throw UpdateFailure("GitHub вернул некорректные данные APK.")
            }
            val hash = asset.digest?.removePrefix("sha256:")?.takeIf {
                asset.digest.startsWith("sha256:") && it.matches(Regex("[a-fA-F0-9]{64}"))
            } ?: throw UpdateFailure("GitHub не предоставил контрольную сумму APK.")
            ReleaseCheck.Available(UpdateRelease(version, release.body.orEmpty(), expected, asset.size, hash.lowercase()))
        }
    }

    suspend fun download(release: UpdateRelease, destination: File, progress: (Float) -> Unit) {
        try {
            save(release.apk, release, destination, progress, redirects = 0)
            currentCoroutineContext().ensureActive()
        } catch (error: Exception) {
            destination.delete()
            currentCoroutineContext().ensureActive()
            throw error
        }
    }

    private suspend fun save(
        url: HttpUrl, release: UpdateRelease, destination: File, progress: (Float) -> Unit, redirects: Int,
    ) {
        require(redirects in 0..4)
        val next = execute(Request.Builder().url(url).build()) { response ->
            if (response.code in setOf(301, 302, 303, 307, 308)) {
                val target = response.header("Location")?.let(url::resolve)
                if (redirects == 4 || target == null || !target.isHttps || target.port != 443 ||
                    target.username.isNotEmpty() || target.password.isNotEmpty() ||
                    target.host !in setOf("release-assets.githubusercontent.com", "objects.githubusercontent.com")
                ) throw UpdateFailure("GitHub перенаправил загрузку APK на недопустимый адрес.")
                return@execute target
            }
            requireSuccess(response)
            val source = response.body?.byteStream() ?: throw UpdateFailure("GitHub вернул пустой APK.")
            val digest = MessageDigest.getInstance("SHA-256")
            var count = 0L
            destination.outputStream().buffered().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    ensureActive()
                    val length = source.read(buffer)
                    if (length == -1) break
                    count += length
                    if (count > release.size) throw UpdateFailure("Размер APK отличается от указанного в релизе.")
                    digest.update(buffer, 0, length)
                    output.write(buffer, 0, length)
                    progress(count.toFloat() / release.size)
                }
            }
            if (count != release.size) throw UpdateFailure("APK загружен не полностью.")
            if (digest.digest().toHex() != release.sha256) throw UpdateFailure("Контрольная сумма APK не совпала.")
            null
        }
        if (next != null) save(next, release, destination, progress, redirects + 1)
    }

    private suspend fun <T> execute(
        request: Request,
        read: suspend kotlinx.coroutines.CoroutineScope.(Response) -> T,
    ): T = coroutineScope {
        val call = client.newCall(request)
        val cancel = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            withContext(Dispatchers.IO) {
                try {
                    call.execute().use { read(it) }
                } catch (error: IOException) {
                    ensureActive()
                    throw error
                }
            }
        } finally {
            cancel.cancel()
        }
    }

    private fun requireSuccess(response: Response) {
        if (response.isSuccessful) return
        if (response.code == 429 || response.code == 403 &&
            (response.header("X-RateLimit-Remaining") == "0" || response.header("Retry-After") != null)
        ) throw UpdateFailure("GitHub ограничил число запросов. Повторите проверку позже.")
        throw UpdateFailure("GitHub недоступен для этой операции (HTTP ${response.code}).")
    }
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
