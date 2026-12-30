package net.slongley.salescope.update

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun semanticPrecedenceAndSyntax() {
        val versions = listOf(
            "1.0.0-alpha", "1.0.0-alpha.1", "1.0.0-alpha.beta", "1.0.0-beta", "1.0.0-beta.2",
            "1.0.0-beta.11", "1.0.0-rc.1", "1.0.0", "1.9.9", "1.10.0", "2.0.0",
        )
        versions.zipWithNext().forEach { (left, right) -> assertTrue(version(left) < version(right)) }
        assertTrue(version("1.0.0-1") < version("1.0.0--1"))
        assertEquals(0, version("v1.0.0+build.2").compareTo(version("1.0.0+different")))
        listOf("1.2", "01.2.3", "1.2.3-00", "1.2.3+two..dots", "1.2.3-").forEach {
            assertNull(SemVer.parse(it))
        }
    }

    @Test fun handlesLatestReleaseAndMissingDraftOrPrerelease() = runTest {
        MockWebServer().use { server ->
            val api = GitHubUpdates(server.url("/latest"))
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(MockResponse().setBody(releaseJson(draft = true)))
            server.enqueue(MockResponse().setBody(releaseJson(prerelease = true)))
            server.enqueue(MockResponse().setBody(releaseJson(tag = "v0.2.0-rc.1")))
            repeat(4) { assertEquals(ReleaseCheck.NoRelease, api.latest(version("0.1.0"))) }
            server.enqueue(MockResponse().setBody(releaseJson()))
            assertEquals(ReleaseCheck.Current, api.latest(version("0.2.0")))
            server.enqueue(MockResponse().setBody(releaseJson()))
            val available = api.latest(version("0.1.0")) as ReleaseCheck.Available
            assertEquals("0.2.0", available.release.version.core)
            assertEquals("Изменения", available.release.notes)
            assertEquals(null, server.takeRequest().getHeader("Authorization"))
        }
    }

    @Test fun rejectsBadAssetAndHandlesRateLimitAndNetworkFailures() = runTest {
        MockWebServer().use { server ->
            val client = OkHttpClient.Builder().retryOnConnectionFailure(false).build()
            val api = GitHubUpdates(server.url("/latest"), client)
            server.enqueue(MockResponse().setResponseCode(403).setHeader("X-RateLimit-Remaining", "0"))
            assertTrue(failure { api.latest(version("0.1.0")) }.message.orEmpty().contains("число запросов"))
            server.enqueue(MockResponse().setResponseCode(503))
            assertTrue(failure { api.latest(version("0.1.0")) }.message.orEmpty().contains("503"))
            server.enqueue(MockResponse().setBody(releaseJson().replace("https://github.com/", "https://example.com/")))
            assertTrue(failure { api.latest(version("0.1.0")) }.message.orEmpty().contains("данные APK"))
            server.enqueue(MockResponse().setBody(releaseJson().replace("sha256:", "sha1:")))
            assertTrue(failure { api.latest(version("0.1.0")) }.message.orEmpty().contains("контрольную сумму"))
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
            assertNotNull(failure { api.latest(version("0.1.0")) })
        }
    }

    @Test fun verifiesDownloadAndRemovesRejectedFile() = runTest {
        MockWebServer().use { server ->
            val bytes = "apk-content"
            val progress = mutableListOf<Float>()
            val checksum = MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()).toHex()
            val apk = UpdateRelease(version("0.2.0"), "", server.url("/apk"), bytes.length.toLong(), checksum)
            val file = File(folder.root, "update.apk")
            val api = GitHubUpdates(server.url("/latest"))
            server.enqueue(MockResponse().setBody(bytes))
            api.download(apk, file, progress::add)
            assertEquals(bytes, file.readText())
            assertEquals(1f, progress.last(), 0f)
            server.enqueue(MockResponse().setBody(bytes))
            assertTrue(failure { api.download(apk.copy(sha256 = "0".repeat(64)), file) {} }
                .message.orEmpty().contains("Контрольная сумма"))
            assertFalse(file.exists())
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://example.com/file.apk"))
            assertTrue(failure { api.download(apk, file) {} }.message.orEmpty().contains("недопустимый адрес"))
            assertFalse(file.exists())
        }
    }

    @Test fun cancelledDownloadRemovesPartialFile() = runBlocking {
        MockWebServer().use { server ->
            val bytes = "a".repeat(32_768)
            val checksum = MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()).toHex()
            val apk = UpdateRelease(version("0.2.0"), "", server.url("/apk"), bytes.length.toLong(), checksum)
            val file = File(folder.root, "partial.apk")
            server.enqueue(MockResponse().setBody(bytes).throttleBody(1024, 500, TimeUnit.MILLISECONDS))
            val started = CompletableDeferred<Unit>()
            val job = launch {
                GitHubUpdates(server.url("/latest")).download(apk, file) { started.complete(Unit) }
            }
            withTimeout(5_000) { started.await() }
            job.cancelAndJoin()
            assertFalse(file.exists())
        }
    }

    @Test fun apkMustMatchPackageVersionAndCurrentCertificate() {
        val installed = ApkIdentity("net.slongley.salescope", 6, "0.1.0", setOf("permanent"))
        val candidate = installed.copy(versionCode = 7, versionName = "0.2.0")
        verifyIdentity(installed, candidate, version("0.2.0"))
        listOf(
            candidate.copy(packageName = "another.app"),
            candidate.copy(versionCode = 6),
            candidate.copy(versionName = "0.3.0"),
            candidate.copy(signers = setOf("other")),
            candidate.copy(signers = emptySet()),
            candidate.copy(signers = setOf("permanent", "other")),
        ).forEach { assertThrows(UpdateFailure::class.java) { verifyIdentity(installed, it, version("0.2.0")) } }
    }

    private fun version(text: String) = requireNotNull(SemVer.parse(text))

    private suspend fun failure(block: suspend () -> Unit): IOException {
        try {
            block()
        } catch (error: IOException) {
            return error
        }
        throw AssertionError("Expected IOException")
    }

    private fun releaseJson(tag: String = "v0.2.0", draft: Boolean = false, prerelease: Boolean = false) = """
        {"tag_name":"$tag","draft":$draft,"prerelease":$prerelease,"body":"Изменения",
        "assets":[{"name":"SaleScope-0.2.0.apk","size":1000,"state":"uploaded","digest":"sha256:${"f".repeat(64)}",
        "browser_download_url":"$GITHUB_REPOSITORY/releases/download/$tag/SaleScope-0.2.0.apk"}]}
    """.trimIndent()
}
