package net.slongley.salescope.data

import kotlinx.coroutines.test.runTest
import net.slongley.salescope.data.provider.pyaterochka.PyaterochkaCookieJar
import net.slongley.salescope.data.provider.pyaterochka.pyaterochkaApi
import net.slongley.salescope.data.provider.pyaterochka.seed
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException

class PyaterochkaWafTest {
    private fun MockWebServer.json(body: String) =
        enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(body))

    @Test fun addsWafHeadersAndRetriesSpscRotation() = runTest {
        MockWebServer().use { server ->
            val host = server.url("/").host
            server.enqueue(
                MockResponse().setResponseCode(307).setHeader("Location", server.url("/x"))
                    .setHeader("Set-Cookie", "spsc=ROTATED; Domain=$host; Path=/")
            )
            server.json("""{"shops":[{"sap_code":"36TL"}]}""")
            var solved = 0
            val api = pyaterochkaApi(server.url("/api/").toString()) { solved++; true }
            assertEquals("36TL", api.shopsInBox(2.0, 0.0, 1.0, 3.0).shops?.single()?.code)
            assertEquals(2, server.requestCount)
            val first = server.takeRequest()
            assertTrue(first.getHeader("User-Agent")!!.startsWith("Mozilla/5.0 (Linux; Android 14)"))
            assertEquals("https://5ka.ru/", first.getHeader("Referer"))
            assertEquals("ротация не дёргает решатель", 0, solved)
            assertTrue(server.takeRequest().getHeader("Cookie")!!.contains("spsc=ROTATED"))
        }
    }

    @Test fun solvesChallengeOnWaf403AndRetriesWithFreshCookies() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(403).setBody("<html>Проблемы со связью…</html>"))
            server.json("""{"shops":[{"sap_code":"36TL"}]}""")
            var solved = 0
            val jar = PyaterochkaCookieJar()
            val api = pyaterochkaApi(server.url("/api/").toString(), jar) {
                solved++
                jar.seed(mapOf("spid" to "S", "spsc" to "C", "spjser" to "J"), server.url("/").host)
                true
            }
            assertEquals("36TL", api.shopsInBox(2.0, 0.0, 1.0, 3.0).shops?.single()?.code)
            assertEquals(1, solved)
            assertEquals(2, server.requestCount)
            val cookie = server.takeRequest().let { server.takeRequest() }.getHeader("Cookie")!!
            assertTrue(cookie.contains("spid=S") && cookie.contains("spsc=C") && cookie.contains("spjser=J"))
        }
    }

    @Test fun plainForbiddenWithoutWafMarkerIsNotRetried() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(403).setBody("nope"))
            var solved = 0
            val api = pyaterochkaApi(server.url("/api/").toString()) { solved++; true }
            val error = runCatching { api.shopsInBox(2.0, 0.0, 1.0, 3.0) }.exceptionOrNull()
            assertTrue("ожидался HttpException 403, а был: $error", error is HttpException && (error as HttpException).code() == 403)
            assertEquals(0, solved)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun failedChallengeLeavesOriginal403() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(403).setBody("Проблемы со связью"))
            val api = pyaterochkaApi(server.url("/api/").toString()) { false }
            val error = runCatching { api.shopsInBox(2.0, 0.0, 1.0, 3.0) }.exceptionOrNull()
            assertTrue("ожидался HttpException 403, а был: $error", error is HttpException && (error as HttpException).code() == 403)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun cookieJarDropsPoisonSpjs() = runTest {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse()
                    .setHeader("Set-Cookie", "spjs=POISON; Domain=${server.url("/").host}; Path=/")
                    .setHeader("Set-Cookie", "spsc=FRESH; Domain=${server.url("/").host}; Path=/")
                    .setHeader("Content-Type", "application/json").setBody("""{"shops":[{"sap_code":"36TL"}]}""")
            )
            val jar = PyaterochkaCookieJar()
            val api = pyaterochkaApi(server.url("/api/").toString(), jar)
            assertEquals("36TL", api.shopsInBox(2.0, 0.0, 1.0, 3.0).shops?.single()?.code)
            assertNull("первый запрос идёт без cookies", server.takeRequest().getHeader("Cookie"))
            val second = MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"shops":[{"sap_code":"36TL"}]}""")
            server.enqueue(second)
            assertEquals("36TL", api.shopsInBox(2.0, 0.0, 1.0, 3.0).shops?.single()?.code)
            val cookie = server.takeRequest().getHeader("Cookie")!!
            assertTrue(cookie.contains("spsc=FRESH"))
            assertTrue("spjs не должен улетать на WAF", !cookie.contains("spjs"))
        }
    }
}