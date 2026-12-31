package net.slongley.salescope.data

import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import net.slongley.salescope.data.provider.pyaterochka.PyaterochkaCookieJar
import net.slongley.salescope.data.provider.pyaterochka.pyaterochkaApi
import net.slongley.salescope.data.provider.pyaterochka.seed
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Live-прогон против реального 5d.5ka.ru. По умолчанию пропускается; включается
 * окружением PYATEROCHKA_LIVE=1 (опционально PYATEROCHKA_CHALLENGE — путь к sp_challenge.js,
 * PYATEROCHKA_COOKIES — путь к sp_cookies.txt).
 *
 * Стартует с ПУСТОЙ cookie-банки и настоящим решателем (node sp_challenge.js),
 * т.е. проверяет полный цикл WAF: 403 -> решатель -> повтор -> 200, дальше сценарий.
 */
class PyaterochkaLiveTest {
    private val API_URL = "https://5d.5ka.ru/".toHttpUrl()
    @Test fun solvesRealWafChallengeAndRunsTheScenario() = runBlocking {
        org.junit.Assume.assumeTrue(System.getenv("PYATEROCHKA_LIVE") == "1")
        val challenge = System.getenv("PYATEROCHKA_CHALLENGE")
            ?: "/home/longley/Projects/apk_test/pyaterochka-integration/sp_challenge.js"
        val cookieFile = System.getenv("PYATEROCHKA_COOKIES")
            ?: File(challenge).parentFile.resolve("sp_cookies.txt").path
        val jar = PyaterochkaCookieJar()
        val api = pyaterochkaApi("https://5d.5ka.ru/api/", jar) {
            val process = ProcessBuilder("node", challenge).redirectErrorStream(true).start()
            val done = process.inputStream.bufferedReader().readText()
            val ok = process.waitFor(90, TimeUnit.SECONDS) && process.exitValue() == 0
            if (ok) {
                val parsed = File(cookieFile).readLines().mapNotNull { line ->
                    val parts = line.split('\t')
                    parts.getOrNull(5)?.takeIf { it in setOf("spid", "spsc", "spjser") }
                        ?.let { it to parts.getOrNull(6).orEmpty() }
                }.toMap()
                jar.seed(parsed)
            }
            ok
        }

        println("[diag] jar до первого запроса: ready=${jar.ready(API_URL)}")
        val shops = api.shopsInBox(54.7688, 54.7088, 55.9421, 56.0021)
        val shop = requireNotNull(shops.shops?.firstOrNull { it.code.isNotBlank() }) { "магазинов рядом нет" }
        println("[diag] shops ok: ${shop.code}; jar ready=${jar.ready(API_URL)}")
        assertTrue("адрес пуст", shop.address.isNotBlank())

        val listing = api.listing(shop.code, "discounts", null, "discount_desc", null)
        assertTrue("скидок нет", listing.products.isNotEmpty())
        val withPrice = requireNotNull(listing.products.firstOrNull { it.prices?.discount != null }) {
            "нет товаров со скидкой"
        }

        val categories = api.categories(shop.code)
        assertTrue("категорий нет", categories.isNotEmpty())
        val leaf = categories.firstNotNullOfOrNull { group ->
            group.categories?.firstOrNull { !it.id.isBlank() }
        } ?: categories.first { !it.id.isBlank() }

        val inCategory = api.listing(shop.code, "category", leaf.id, "discount_desc", true)
        assertTrue("скидок в категории нет", inCategory.products.isNotEmpty())

        val details = api.product(shop.code, withPrice.plu.toString())
        assertEquals(withPrice.plu, details.plu)
        assertTrue("имя товара пустое", details.name.isNotBlank())
    }
}