package net.slongley.salescope.data

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import net.slongley.salescope.data.provider.pyaterochka.PyaterochkaProvider
import net.slongley.salescope.data.provider.pyaterochka.PyaterochkaWebViewTransport
import net.slongley.salescope.data.provider.pyaterochka.pyaterochkaApi
import net.slongley.salescope.domain.Coordinates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Полный сценарий против реального 5d.5ka.ru и x5m.x5.ru на устройстве через WebView-транспорт:
 * челлендж ServicePipe решается скрытым WebView, дальше fetch'и идут его же отпечатком.
 * Куки не нужны: WAF привязан к отпечатку Chromium, а не к cookies (RESEARCH.md §8.5).
 * Заодно проверяется cross-origin fetch на x5m (гео-адаптер) — поиск города по тексту.
 */
class PyaterochkaDeviceTest {
    @Test fun realServerScenarioOnDevice() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val transport = PyaterochkaWebViewTransport(context)
        val api = pyaterochkaApi("https://5d.5ka.ru/api/", webFetch = transport::fetch)
        val provider = PyaterochkaProvider(api)

        val city = requireNotNull(provider.cities("Казан", null).items.firstOrNull()) { "города не найдены" }
        assertEquals(2, city.id.split(',').size)

        val nearby = provider.stores(null, "", Coordinates(54.7388, 55.9721), null).items
        assertTrue("магазинов рядом нет", nearby.isNotEmpty())
        val shop = requireNotNull(nearby.firstOrNull { it.coordinates != null }) { "магазин без координат" }
        assertTrue("адрес пуст", shop.address.isNotBlank())

        assertTrue("в городе нет магазинов", provider.stores(city.id, "", null, null).items.isNotEmpty())

        val listing = api.listing(shop.code, "discounts", null, "discount_desc", null)
        assertTrue("скидок нет", listing.products.isNotEmpty())
        val withPrice = requireNotNull(listing.products.firstOrNull { it.prices?.discount != null }) {
            "нет товаров со скидкой"
        }

        val categories = api.categories(shop.code)
        assertTrue("категорий нет", categories.isNotEmpty())

        val details = api.product(shop.code, withPrice.plu.toString())
        assertEquals(withPrice.plu, details.plu)
        assertTrue("имя пустое", details.name.isNotBlank())

        println("[device] OK: city=${city.name} store=${shop.code} «${shop.address.take(40)}» " +
            "nearby=${nearby.size} discounts=${listing.products.size} categories=${categories.size} " +
            "top=${withPrice.name.take(30)} ${withPrice.prices?.regular}->${withPrice.prices?.discount}")
    }
}
