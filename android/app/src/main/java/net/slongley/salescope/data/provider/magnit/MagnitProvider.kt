package net.slongley.salescope.data.provider.magnit

import java.io.IOException
import net.slongley.salescope.data.provider.RequestGate
import net.slongley.salescope.domain.Availability
import net.slongley.salescope.domain.CatalogQuery
import net.slongley.salescope.domain.Category
import net.slongley.salescope.domain.City
import net.slongley.salescope.domain.Coordinates
import net.slongley.salescope.domain.DetailSection
import net.slongley.salescope.domain.Discount
import net.slongley.salescope.domain.Page
import net.slongley.salescope.domain.Product
import net.slongley.salescope.domain.ProductDetails
import net.slongley.salescope.domain.Retailer
import net.slongley.salescope.domain.RetailerId
import net.slongley.salescope.domain.RetailerProvider
import net.slongley.salescope.domain.Sort
import net.slongley.salescope.domain.Store
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal val MAGNIT = RetailerId("magnit")

internal fun magnitFormat(type: String?) = when (type) {
    "1" -> "Магнит у дома"
    "2" -> "Магнит Семейный / Экстра"
    else -> null
}

internal fun magnitAvailability(quantity: Long?) = when {
    quantity == null || quantity < 0 -> Availability.UNKNOWN
    quantity == 0L -> Availability.UNAVAILABLE
    else -> Availability.AVAILABLE
}

internal class MagnitProvider(
    private val api: MagnitApi = magnitApi(),
    private val requests: RequestGate = RequestGate(),
) : RetailerProvider {
    override val retailer = Retailer(
        MAGNIT, "Магнит", citySearch = true, nearbySearch = true, productSearch = true,
        categories = true, details = true, sorts = Sort.entries,
    )

    override suspend fun cities(term: String, next: String?): Page<City> {
        val page = next?.toInt() ?: 1
        val response = requests.read { api.cities(term, page) }
        return Page(
            response.cities.map { City(it.cityFiasId, it.city, it.region) },
            (page + 1).toString().takeIf { response.pagination.hasMore && response.cities.isNotEmpty() },
        )
    }

    override suspend fun stores(cityId: String?, term: String, coordinates: Coordinates?, next: String?): Page<Store> {
        val offset = next?.toInt() ?: 0
        val pagination = StorePagination(offset, 20)
        val filters = StoreFilters(
            cityFiasId = cityId,
            query = term.trim().ifEmpty { null },
            geo = coordinates?.let { Geo("circle", it, 5000) },
            deliveryTypeList = listOf("DELIVERY_TYPE_OFFLINE"),
            storeTypeListV2 = listOf("MM", "GM"),
        )
        val response = requests.read { api.stores(StoreRequest(filters, pagination)) }
        val stores = response.data.mapNotNull { row ->
            val type = when (row.storeTypeV2) {
                "MM" -> "1"
                "GM" -> "2"
                else -> return@mapNotNull null
            }
            val address = row.address?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val storeCity = row.cityFiasId?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            if (row.externalId.owner != "OWNER_MAGNIT" || row.externalId.storeCode.isBlank()
                || row.isActive == false || cityId != null && cityId != storeCity) return@mapNotNull null
            Store(row.externalId.storeCode, storeCity, address, type, row.coordinates, MAGNIT, magnitFormat(type))
        }
        val next = offset + response.data.size
        return Page(stores, next.takeIf { it > offset && it < response.totalCount }?.toString())
    }

    override suspend fun catalog(query: CatalogQuery, next: String?): Page<Product> {
        val offset = next?.toInt() ?: 0
        return requests.read { api.catalog(goodsRequest(query, offset)) }.toPage(query.store.code, offset)
    }

    override suspend fun categories(store: Store): List<Category> =
        requests.read { api.categories(store.code, requireNotNull(store.type)) }.items.map(CategoryDto::toCategory)

    override suspend fun details(store: Store, product: Product): ProductDetails {
        val response = requests.read {
            api.product(product.productId, store.code, requireNotNull(store.type), requireNotNull(store.cityId))
        }
        if (response.storeCode != store.code || response.id != product.productId) {
            throw IOException("Unexpected product identity")
        }
        return response.toDetails()
    }
}

internal fun goodsRequest(query: CatalogQuery, offset: Int) = GoodsRequest(
    catalogType = "1",
    storeType = requireNotNull(query.store.type),
    storeCode = query.store.code,
    cityId = requireNotNull(query.store.cityId),
    pagination = GoodsPagination(PAGE_SIZE, offset),
    sort = when (query.sort ?: Sort.DISCOUNT_DESC) {
        Sort.DISCOUNT_DESC -> GoodsSort("discount", "desc")
        Sort.DISCOUNT_ASC -> GoodsSort("discount", "asc")
        Sort.PRICE_ASC -> GoodsSort("price", "asc")
        Sort.PRICE_DESC -> GoodsSort("price", "desc")
    },
    includeAdultGoods = false,
    filters = listOf(GoodsFilter("onlyDiscount", "checkBox", "true")),
    categories = query.category?.let { listOf(it.toLong()) },
    term = query.term.trim().ifEmpty { null },
)

internal fun GoodsResponse.toPage(store: String, offset: Int): Page<Product> {
    val page = pagination
    if (page.offset != offset || page.totalCount < 0 || items.size > PAGE_SIZE
        || page.hasMore && (items.isEmpty() || page.nextOffset != offset + items.size)
        || !page.hasMore && page.nextOffset != null
        || items.any { it.storeCode != store || it.id.isBlank() }) {
        throw IOException("Unexpected catalog page")
    }
    return Page(items.map(ProductDto::toProduct).distinctBy(Product::listingId), page.nextOffset?.toString(), page.totalCount)
}

internal fun ProductDto.toProduct(): Product {
    val current = price?.takeIf { it >= 0 }
    val old = promotion?.oldPrice?.takeIf { current != null && it > current }
    return Product(
        id, productId?.takeIf(String::isNotBlank) ?: id, name, current,
        magnitAvailability(quantity), imageUrls(), badgeTexts(),
        promotion?.let { Discount(old, it.discountPercent?.takeIf { percent -> percent in 1..100 }, it.endDate) },
    )
}

internal fun ProductDto.toDetails() = ProductDetails(
    imageUrls(), badgeTexts(), promotion?.endDate?.takeIf { promotion.isPromotion == true },
    details.filterNot { it.type == "fsaCertificateType" }.mapNotNull { section ->
        val heading = section.name?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        val value = section.value?.takeIf(String::isNotBlank)
        val parameters = section.parameters.filter { !it.name.isNullOrBlank() && !it.value.isNullOrBlank() }
        if (value == null && parameters.isEmpty()) null else DetailSection(heading, value, parameters)
    },
)

private fun ProductDto.badgeTexts() = badges.mapNotNull { it.text?.takeIf(String::isNotBlank) }.distinct()

internal fun CategoryDto.toCategory(): Category = Category(
    id = id.toString(),
    name = name,
    children = children.map(CategoryDto::toCategory),
    imageUrl = images.firstNotNullOfOrNull { media ->
        media.url?.takeIf { media.type == "card" && it.isMagnitImage() }
    } ?: image?.takeIf(String::isMagnitImage),
)

private fun ProductDto.imageUrls() = gallery.mapNotNull { item ->
    item.url?.takeIf { item.type == "IMAGE" && it.isMagnitImage() }
}.distinct()

private fun String.isMagnitImage(): Boolean {
    val parsed = toHttpUrlOrNull() ?: return false
    return parsed.isHttps && parsed.host == "images-foodtech.magnit.ru"
        && parsed.username.isEmpty() && parsed.password.isEmpty()
}
