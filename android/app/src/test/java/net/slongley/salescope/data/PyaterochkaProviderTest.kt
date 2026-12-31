package net.slongley.salescope.data

import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import net.slongley.salescope.data.provider.RequestGate
import net.slongley.salescope.data.provider.pyaterochka.PYATEROCHKA
import net.slongley.salescope.data.provider.pyaterochka.PyaterochkaProvider
import net.slongley.salescope.data.provider.pyaterochka.pyaterochkaApi
import net.slongley.salescope.domain.Availability
import net.slongley.salescope.domain.CatalogQuery
import net.slongley.salescope.domain.City
import net.slongley.salescope.domain.Coordinates
import net.slongley.salescope.domain.RemoteFailure
import net.slongley.salescope.domain.Sort
import net.slongley.salescope.domain.Store
import net.slongley.salescope.domain.rubles
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PyaterochkaProviderTest {
    private val point = Coordinates(54.7388, 55.9721)
    private val store = Store("36TL", null, "Уфа, Пархоменко 123", null, point, PYATEROCHKA)

    @Test fun searchesCitiesByGeocoderKeepingOnlyLocalityAndDedup() = runTest {
        MockWebServer().use { server ->
            server.enqueueJson(geocodeJson)
            val provider = server.provider { testScheduler.currentTime }
            val cities = provider.cities("Казан", null).items
            val geo = requireNotNull(server.takeRequest().requestUrl)
            assertEquals("/geo/geocode", geo.encodedPath)
            assertEquals("Казан", geo.queryParameter("geocode"))
            assertEquals("json", geo.queryParameter("format"))
            assertEquals("10", geo.queryParameter("results"))
            assertEquals("ru_RU", geo.queryParameter("lang"))
            assertEquals("19.638 41.185~-168.997 81.856", geo.queryParameter("bbox"))
            assertEquals("1", geo.queryParameter("rspn"))
            // улица и запись без координат отсечены, однофамилец с тем же центром схлопнут в один город
            assertEquals(
                listOf(City("49.106414,55.796127", "г Казань", "Республика Татарстан (Татарстан)")),
                cities,
            )
            assertTrue(provider.cities("Казан", "next").items.isEmpty())
            assertTrue(provider.cities("  ", null).items.isEmpty())
        }
    }

    @Test fun listsStoresInBoxAroundNearbyPointAndSelectedCity() = runTest {
        MockWebServer().use { server ->
            server.enqueueJson(shopsJson)
            server.enqueueJson(shopsJson)
            val provider = server.provider { testScheduler.currentTime }
            // без координат и без города рамку строить не из чего
            assertTrue(provider.stores(null, "", null, null).items.isEmpty())
            assertEquals(0, server.requestCount)

            // «рядом»: рамка ≈ ±3 км, без каталога и закрытые отсечены
            assertEquals(
                listOf(
                    Store("36TL", null, "Респ. Башкортостан, г. Уфа, ул. Пархоменко, д. 133/2",
                        "shop", point, PYATEROCHKA),
                    Store("R410", null, "Респ. Башкортостан, г. Уфа, ул. Ленина, д. 10",
                        "shop", Coordinates(54.75, 55.95), PYATEROCHKA),
                ),
                provider.stores(null, "", point, null).items,
            )
            val box = requireNotNull(server.takeRequest().requestUrl)
            assertEquals("/api/shops/v1/shops/", box.encodedPath)
            assertEquals("54.7688", box.queryParameter("top_latitude"))
            assertEquals("54.7088", box.queryParameter("bottom_latitude"))
            assertEquals("55.9421", box.queryParameter("left_longitude"))
            assertEquals("56.0021", box.queryParameter("right_longitude"))

            // поиск магазина по адресу внутри рамки — клиентская фильтрация
            server.enqueueJson(shopsJson)
            assertEquals(listOf("36TL"), provider.stores(null, "пархоменко", point, null).items.map(Store::code))
            server.takeRequest()
            server.enqueueJson(shopsJson)
            assertEquals(listOf("R410"), provider.stores(null, "ленина", point, null).items.map(Store::code))
            server.takeRequest()

            // выбранный город: рамка ≈ ±11 км вокруг центра из id города, cityId сохраняется в Store
            server.enqueueJson(shopsJson)
            val inCity = provider.stores("49.106414,55.796127", "", null, null).items
            val cityBox = requireNotNull(server.takeRequest().requestUrl)
            assertEquals("55.89613", cityBox.queryParameter("top_latitude"))
            assertEquals("55.69613", cityBox.queryParameter("bottom_latitude"))
            assertEquals("49.00641", cityBox.queryParameter("left_longitude"))
            assertEquals("49.20641", cityBox.queryParameter("right_longitude"))
            assertEquals(listOf("36TL", "R410"), inCity.map(Store::code))
            assertEquals("49.106414,55.796127", inCity.first().cityId)
        }
    }

    @Test fun dropsShopsWithoutCodeAddressOrCatalogAndKeepsOnWithoutCoordinates() = runTest {
        MockWebServer().use { server ->
            server.enqueueJson("""{"shops":[
                {"sap_code":"","address":"Уфа г, Тест ул, Дом 1"},
                {"sap_code":"X1","address":"  "},
                {"sap_code":"X2","address":"Уфа г, Тест ул, Дом 2","lat":"not-a-number","lon":"55.9"},
                {"sap_code":"X3","address":"Уфа г, Тест ул, Дом 3","lat":"91","lon":"55.9"}
            ]}""")
            server.enqueueJson("""{"shops":[]}""")
            val provider = server.provider { testScheduler.currentTime }
            // магазин без валидных координат остаётся — просто без расстояния на карте
            val stores = provider.stores(null, "", point, null).items
            assertEquals(listOf("X2", "X3"), stores.map(Store::code))
            assertTrue(stores.all { it.coordinates == null })
            assertTrue(provider.stores(null, "", point, "next").items.isEmpty())
            assertTrue(provider.stores(null, "", point, null).items.isEmpty())
        }
    }

    @Test fun mapsOffersForStoreAndCategoryWithExactPricesAndLocalSorting() = runTest {
        MockWebServer().use { server ->
            val offers = """
                {"products":[
                    {"plu":1,"name":"Чай","prices":{"regular":"229.99","discount":"69.99"},"stock_limit":"0.0",
                     "image_links":{"normal":["https://catalog-images.x5static.net/tea.webp",
                        "http://catalog-images.x5static.net/tea.webp","https://evilx5static.net/tea.webp"]}},
                    {"plu":2,"name":"Кофе","prices":{"regular":"200.00","discount":null,"cpd_promo_price":"150.01"},
                     "labels":[{"label":"% от 2 шт"}],"is_available":true},
                    {"plu":3,"name":"Вода","prices":{"regular":"10.00","discount":"9.00"}},
                    {"plu":3,"name":"Дубль","prices":{"regular":"10.00","discount":"9.00"}},
                    {"plu":4,"name":"Без акции","prices":{"regular":"10.00","discount":null}},
                    {"plu":5,"name":"Доли копейки","prices":{"regular":"10.00","discount":"6.001"}},
                    {"plu":6,"name":"Цена вне диапазона","prices":{"regular":"9999999999999999999","discount":"1"}},
                    {"plu":7,"name":"Товар 18+","prices":{"regular":"100","discount":"80"},"has_age_restriction":true},
                    {"plu":8,"name":"Некорректная цена","prices":{"regular":"1e2147483647","discount":"1"}}
                ]}
            """
            server.enqueueJson(offers)
            server.enqueueJson(offers)
            val provider = server.provider { testScheduler.currentTime }
            val all = provider.catalog(CatalogQuery(store), null)
            assertEquals(listOf("1", "3", "2"), all.items.map { it.listingId })
            assertEquals(3, all.total)
            assertNull(all.next)

            val (direct, regularDiscount, conditional) = all.items
            assertEquals(6_999L, direct.price)
            assertEquals(22_999L, direct.discount?.oldPrice)
            assertEquals(70, direct.discount?.percent)
            assertEquals(Availability.UNAVAILABLE, direct.availability)
            assertEquals(listOf("https://catalog-images.x5static.net/tea.webp"), direct.images)
            assertEquals(Availability.UNKNOWN, regularDiscount.availability)
            assertEquals(20_000L, conditional.price)
            assertNull(conditional.discount?.oldPrice)
            assertTrue(conditional.discount?.condition.orEmpty().contains(rubles(15_001L)))
            assertEquals(listOf("% от 2 шт"), conditional.badges)
            assertEquals(Availability.AVAILABLE, conditional.availability)

            val category = provider.catalog(CatalogQuery(store, category = "251C17046", sort = Sort.DISCOUNT_ASC), null)
            assertEquals(listOf("3", "1", "2"), category.items.map { it.listingId })
            val allQuery = requireNotNull(server.takeRequest().requestUrl)
            assertEquals("/api/catalog/v3/listing", allQuery.encodedPath)
            assertEquals("36TL", allQuery.queryParameter("store_id"))
            assertEquals("discounts", allQuery.queryParameter("type"))
            assertEquals("store", allQuery.queryParameter("mode"))
            assertNull(allQuery.queryParameter("only_promo"))

            val categoryQuery = requireNotNull(server.takeRequest().requestUrl)
            assertEquals("category", categoryQuery.queryParameter("type"))
            assertEquals("true", categoryQuery.queryParameter("only_promo"))
            assertEquals("251C17046", categoryQuery.queryParameter("category_id"))
            assertEquals("discount_desc", categoryQuery.queryParameter("order_by"))
        }
    }

    @Test fun loadsCategoryTreeAndProductDetailsForSelectedStore() = runTest {
        MockWebServer().use { server ->
            server.enqueueJson("""
                [{"id":"offers","name":"Акции","type":"category_list","categories":[
                    {"id":"251C17046","name":"Скидки недели","image_link":"https://catalog-images.x5static.net/week.webp"}
                ]},
                {"id":"empty","name":"Пустой раздел","type":"category_list","categories":null}]
            """)
            server.enqueueJson("""{"products":[{"plu":1,"name":"Чай","prices":{"regular":"15","discount":"10"}}]}""")
            server.enqueueJson("""
                {"plu":1,"name":"Чай","description":"Листовой чай","ingredients":"Чай чёрный","labels":[{"label":"Акция"}],
                 "main_v2_photo":"https://catalog-images.x5static.net/tea.webp"}
            """)
            server.enqueueJson("""{"plu":2,"name":"Другой товар"}""")
            val provider = server.provider { testScheduler.currentTime }
            val group = provider.categories(store).single()
            assertFalse(group.selectable)
            assertEquals("251C17046", group.children.single().id)
            assertTrue(group.children.single().selectable)
            assertEquals("https://catalog-images.x5static.net/week.webp", group.children.single().imageUrl)
            assertEquals("/api/catalog/v3/stores/36TL/categories?mode=store", server.takeRequest().path)
            val product = provider.catalog(CatalogQuery(store), null).items.single()
            server.takeRequest()
            val details = provider.details(store, product)
            assertEquals(listOf("Листовой чай", "Чай чёрный"), details.sections.map { it.value })
            assertEquals(listOf("Акция"), details.badges)
            assertEquals(listOf("https://catalog-images.x5static.net/tea.webp"), details.images)
            assertEquals("/api/catalog/v2/stores/36TL/products/1?mode=store", server.takeRequest().path)
            assertTrue(runCatching { provider.details(store, product) }.exceptionOrNull() is IOException)
        }
    }

    @Test fun propagatesForbiddenAndRedirectWithoutRetry() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(403))
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", server.url("/redirect")))
            val provider = server.provider { testScheduler.currentTime }
            for (status in listOf(403, 307)) {
                val error = runCatching { provider.catalog(CatalogQuery(store), null) }.exceptionOrNull()
                assertEquals(status, (error as RemoteFailure).status)
            }
            repeat(2) { assertEquals("/api/catalog/v3/listing", server.takeRequest().requestUrl?.encodedPath) }
            assertEquals(2, server.requestCount)
        }
    }

    private fun MockWebServer.enqueueJson(body: String) {
        enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(body.trimIndent()))
    }

    private fun MockWebServer.provider(clock: () -> Long) =
        PyaterochkaProvider(pyaterochkaApi(url("/api/").toString()), RequestGate(clock), url("/geo/").toString())

    private val geocodeJson = """
        {"response":{"GeoObjectCollection":{"featureMember":[
            {"GeoObject":{"name":"г Казань","Point":{"pos":"49.106414 55.796127"},
                "metaDataProperty":{"GeocoderMetaData":{"kind":"locality","Address":{
                    "formatted":"Республика Татарстан (Татарстан), Казань","Components":[
                        {"kind":"country","name":"Россия"},
                        {"kind":"province","name":"Республика Татарстан (Татарстан)"},
                        {"kind":"locality","name":"Казань"}]}}}}},
            {"GeoObject":{"name":"городской округ Казань","Point":{"pos":"49.106414 55.796127"},
                "metaDataProperty":{"GeocoderMetaData":{"kind":"district","Address":{"Components":[
                    {"kind":"province","name":"Республика Татарстан (Татарстан)"}]}}}}},
            {"GeoObject":{"name":"улица Казанская","Point":{"pos":"49.1 55.7"},
                "metaDataProperty":{"GeocoderMetaData":{"kind":"street"}}}},
            {"GeoObject":{"name":"без координат","metaDataProperty":{"GeocoderMetaData":{"kind":"locality"}}}}
        ]}}}
    """.trimIndent()

    private val shopsJson = """
        {"shops":[
            {"sap_code":"36TL","address":"Башкортостан Респ, Уфа г, Пархоменко ул, Дом 133/2",
             "lat":"54.7388","lon":"55.9721","state":"active","type":"shop","has_store_catalog":true},
            {"sap_code":"Q107","address":"Башкортостан Респ, Уфа г, Пархоменко ул, Дом 5",
             "lat":"54.70","lon":"55.90","state":"active","type":"shop","has_store_catalog":false},
            {"sap_code":"E205","address":"Башкортостан Респ, Уфа г, Ленина ул, Дом 1",
             "lat":"54.90","lon":"55.90","state":"closed","type":"shop","has_store_catalog":true},
            {"sap_code":"R410","address":"Башкортостан Респ, Уфа г, Ленина ул, Дом 10",
             "lat":"54.75","lon":"55.95","state":"active","type":"shop","has_store_catalog":true}
        ]}
    """.trimIndent()
}
