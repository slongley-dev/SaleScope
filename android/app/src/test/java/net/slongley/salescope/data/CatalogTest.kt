package net.slongley.salescope.data

import java.io.IOException
import kotlinx.coroutines.test.runTest
import net.slongley.salescope.data.provider.magnit.CategoryResponse
import net.slongley.salescope.data.provider.magnit.GoodsFilter
import net.slongley.salescope.data.provider.magnit.GoodsPageDto
import net.slongley.salescope.data.provider.magnit.GoodsPagination
import net.slongley.salescope.data.provider.magnit.GoodsRequest
import net.slongley.salescope.data.provider.magnit.GoodsResponse
import net.slongley.salescope.data.provider.magnit.GoodsSort
import net.slongley.salescope.data.provider.magnit.MAGNIT
import net.slongley.salescope.data.provider.magnit.Media
import net.slongley.salescope.data.provider.magnit.Badge
import net.slongley.salescope.data.provider.magnit.ProductDto
import net.slongley.salescope.data.provider.magnit.Promotion
import net.slongley.salescope.data.provider.magnit.RequestGate
import net.slongley.salescope.data.provider.magnit.StoreFilters
import net.slongley.salescope.data.provider.magnit.StorePagination
import net.slongley.salescope.data.provider.magnit.StoreRequest
import net.slongley.salescope.data.provider.magnit.goodsRequest
import net.slongley.salescope.data.provider.magnit.magnitApi
import net.slongley.salescope.data.provider.magnit.retryDelaySeconds
import net.slongley.salescope.data.provider.magnit.toCategory
import net.slongley.salescope.data.provider.magnit.toDetails
import net.slongley.salescope.data.provider.magnit.toPage
import net.slongley.salescope.data.provider.magnit.toProduct
import net.slongley.salescope.domain.Availability
import net.slongley.salescope.domain.RateLimited
import net.slongley.salescope.domain.CatalogQuery
import net.slongley.salescope.domain.Sort
import net.slongley.salescope.domain.Store
import net.slongley.salescope.domain.mergeProducts
import net.slongley.salescope.domain.rubles
import net.slongley.salescope.domain.visibleProducts
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class CatalogTest {
    private val store = Store("021711", "city", "Адрес", "1", retailer = MAGNIT)

    @Test
    fun catalogUsesDiscountFilterAndSortWithoutBlankSearch() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"items":[],"pagination":{"offset":0,"hasMore":false,"nextOffset":null,"totalCount":0}}"""
            ))
            val api = magnitApi(server.url("/").toString())
            val query = CatalogQuery(store, term = "  ", sort = Sort.PRICE_ASC, category = "63963")
            assertEquals(0, api.catalog(goodsRequest(query, 0)).toPage(store.code, 0).total)
            val call = server.takeRequest()
            assertEquals("POST", call.method)
            assertEquals("/v2/goods/search", call.path)
            assertNull(call.getHeader("Authorization"))
            val body = json.decodeFromString<GoodsRequest>(call.body.readUtf8())
            assertEquals("021711", body.storeCode)
            assertEquals("city", body.cityId)
            assertFalse(body.includeAdultGoods)
            assertEquals(GoodsPagination(50, 0), body.pagination)
            assertEquals(GoodsSort("price", "asc"), body.sort)
            assertEquals(listOf(63963L), body.categories)
            assertEquals(listOf(GoodsFilter("onlyDiscount", "checkBox", "true")), body.filters)
            assertNull(body.term)
            assertEquals("молоко", goodsRequest(query.copy(term = " молоко "), 50).term)
        }
    }

    @Test
    fun confirmedStoreAndDetailRoutesDecodeRealResponseShapes() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(
                """{"totalCount":21,"data":[{"address":"Улица","cityFiasId":"city","coordinates":{"latitude":54.48,"longitude":53.46},"externalId":{"owner":"OWNER_MAGNIT","storeCode":"021711"},"storeTypeV2":"MM"}]}"""
            ))
            server.enqueue(MockResponse().setBody(
                """{"id":"7","storeCode":"021711","name":"Сливки","price":6999,"promotion":{"isPromotion":true,"endDate":"2027-01-07T23:59:59Z"},"details":[{"name":"Описание","value":"Коровье молоко","isHidden":true},{"name":"Характеристики","parameters":[{"name":"Производитель","value":"Тандер"}]}]}"""
            ))
            val api = magnitApi(server.url("/").toString())
            val result = api.stores(StoreRequest(
                StoreFilters(cityFiasId = "city", deliveryTypeList = listOf("DELIVERY_TYPE_OFFLINE"),
                    storeTypeListV2 = listOf("MM", "GM")),
                StorePagination(20, 20),
            ))
            assertEquals(21, result.totalCount)
            assertEquals(54.48, result.data.single().coordinates?.latitude ?: 0.0, 0.001)
            val call = server.takeRequest()
            assertEquals("/v1/stores-facade/search/detail", call.path)
            val body = json.decodeFromString<StoreRequest>(call.body.readUtf8())
            assertEquals(StorePagination(20, 20), body.pagination)
            val detail = api.product("7", store.code, "1", "city").toDetails()
            val url = server.takeRequest().requestUrl!!
            assertEquals("/v2/goods/7/stores/021711", url.encodedPath)
            assertEquals("1", url.queryParameter("catalogtype"))
            assertEquals("city", url.queryParameter("cityid"))
            assertEquals("2027-01-07T23:59:59Z", detail.endDate)
            assertEquals("Коровье молоко", detail.sections.first().value)
            assertEquals("Тандер", detail.sections.last().parameters.single().value)
        }
    }

    @Test
    fun categoriesPreferCardImagesAndPreserveChildren() {
        val response = json.decodeFromString<CategoryResponse>(
            """{"items":[{"id":1,"name":"Молочный прилавок","image":"https://images-foodtech.magnit.ru/main.webp",
                "images":[{"type":"banner","url":"https://images-foodtech.magnit.ru/banner.webp"},
                    {"type":"card","url":"https://images-foodtech.magnit.ru/card.webp"}],
                "children":[{"id":2,"name":"Молоко","image":"https://images-foodtech.magnit.ru/milk.webp","images":null},
                    {"id":3,"name":"Сыр","image":"https://example.com/cheese.webp"}]}]}"""
        )
        val category = response.items.single().toCategory()
        assertEquals("https://images-foodtech.magnit.ru/card.webp", category.imageUrl)
        assertEquals("https://images-foodtech.magnit.ru/milk.webp", category.children.first().imageUrl)
        assertNull(category.children.last().imageUrl)
        assertEquals("2", category.children.first().id)
    }

    @Test
    fun throttlingHonorsRetryAfterWithoutIssuingAnotherCall() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "90"))
            val api = magnitApi(server.url("/").toString())
            var now = 5L
            val gate = RequestGate { now }
            val first = runCatching { gate.read { api.cities("Уфа", 1) } }.exceptionOrNull()
            assertEquals(90L, (first as RateLimited).seconds)
            now += 10_000
            val second = runCatching { gate.read { api.cities("Уфа", 1) } }.exceptionOrNull()
            assertEquals(80L, (second as RateLimited).seconds)
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun parsesRetryAfterDateAndFallsBackForInvalidHeaders() {
        assertEquals(60L, retryDelaySeconds("invalid", 0))
        assertEquals(62L, retryDelaySeconds("Thu, 1 Jan 1970 00:01:02 GMT", 0))
        assertEquals(1L, retryDelaySeconds("0", 0))
    }

    @Test
    fun paginationChecksIdentityAndProgressAndDeduplicatesAcrossPages() {
        val a = product("a", 0)
        val b = product("b", 1)
        val c = product("c", null)
        val first = GoodsResponse(listOf(a, b), GoodsPageDto(0, true, 2, 3)).toPage(store.code, 0)
        val second = GoodsResponse(listOf(b, c), GoodsPageDto(2, false, null, 3)).toPage(store.code, 2)
        assertEquals("2", first.next)
        assertNull(second.next)
        assertEquals(listOf("a", "b", "c"), mergeProducts(first.items, second.items).map { it.listingId })
        assertThrows(IOException::class.java) {
            GoodsResponse(listOf(a), GoodsPageDto(0, true, 0, 3)).toPage(store.code, 0)
        }
        assertThrows(IOException::class.java) {
            GoodsResponse(listOf(a.copy(storeCode = "000001")), GoodsPageDto(0, false, null, 1)).toPage(store.code, 0)
        }
    }

    @Test
    fun preservesExactMoneyAndExplicitDiscountAndOnlyHidesZeroInventory() {
        val discounted = product("a", 7).copy(
            price = 14999, promotion = Promotion(16999, 11),
            badges = listOf(Badge("от 2 шт по карте")),
            gallery = listOf(Media("IMAGE", "http://images-foodtech.magnit.ru/path"),
                Media("IMAGE", "https://images-foodtech.magnit.ru/path")),
        ).toProduct()
        assertTrue(rubles(discounted.price!!).startsWith("149,99"))
        assertTrue(rubles(1).startsWith("0,01"))
        assertEquals(16999L, discounted.discount?.oldPrice)
        assertEquals(11, discounted.discount?.percent)
        assertEquals(listOf("от 2 шт по карте"), discounted.badges)
        assertEquals(listOf("https://images-foodtech.magnit.ru/path"), discounted.images)
        assertEquals(Availability.AVAILABLE, discounted.availability)
        val unavailable = product("b", 0).toProduct()
        val unknown = product("c", null).toProduct()
        val products = listOf(discounted, unavailable, unknown)
        assertEquals(products, visibleProducts(products, false))
        assertEquals(listOf(discounted, unknown), visibleProducts(products, true))
        assertEquals(Availability.UNKNOWN, unknown.availability)
        assertNull(product("d", 3).copy(price = 200, promotion = Promotion(100, 0)).toProduct().discount?.oldPrice)
    }

    private fun product(id: String, quantity: Long?) = ProductDto(id, storeCode = store.code, name = id, quantity = quantity)
}
