package net.slongley.salescope.data.provider.pyaterochka

import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode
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
import net.slongley.salescope.domain.rubles
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlin.math.round

internal val PYATEROCHKA = RetailerId("pyaterochka")

// Радиусы рамок bbox: город ≈ ±11 км, «рядом» ≈ ±3 км
private const val CITY_SPAN = 0.1
private const val NEARBY_SPAN = 0.03
// Окно РФ для гео-адаптера (то же, что зашито в приложении X5), чтобы не ловить одноимённые города за рубежом
private const val GEO_BBOX = "19.638 41.185~-168.997 81.856"

internal class PyaterochkaProvider(
    private val api: PyaterochkaApi,
    private val requests: RequestGate = RequestGate(),
    private val geoBaseUrl: String = PYATEROCHKA_GEO_URL,
) : RetailerProvider {
    override val retailer = Retailer(
        PYATEROCHKA, "Пятёрочка", citySearch = true, nearbySearch = true, storeSearch = true,
        categories = true, details = true, sorts = Sort.entries,
    )

    override suspend fun cities(term: String, next: String?): Page<City> {
        if (next != null || term.isBlank()) return Page(emptyList())
        val response = requests.read {
            api.geoGeocode("${geoBaseUrl}geocode", term, "json", 10, "ru_RU", GEO_BBOX, 1)
        }
        val cities = response.response?.collection?.members.orEmpty()
            .mapNotNull(::toCity).distinctBy(City::id)
        return Page(cities)
    }

    override suspend fun stores(cityId: String?, term: String, coordinates: Coordinates?, next: String?): Page<Store> {
        if (next != null) return Page(emptyList())
        // выбранный город приоритетнее геопозиции: пользователь явно сузил поиск
        val cityCenter = cityCenter(cityId)
        val center = cityCenter ?: coordinates ?: return Page(emptyList())
        val span = if (cityCenter != null) CITY_SPAN else NEARBY_SPAN
        val shops = requests.read {
            api.shopsInBox(
                center.latitude.shift(span), center.latitude.shift(-span),
                center.longitude.shift(-span), center.longitude.shift(span),
            )
        }.shops.orEmpty()
        val query = term.trim()
        // имени у магазина нет — ищем по адресу внутри уже выбранной рамки
        val stores = shops.mapNotNull { it.toStore(cityId) }
            .filter { query.isEmpty() || it.address.contains(query, ignoreCase = true) }
            .distinctBy(Store::code)
        return Page(stores)
    }

    override suspend fun catalog(query: CatalogQuery, next: String?): Page<Product> {
        if (next != null) return Page(emptyList())
        val sort = query.sort ?: Sort.DISCOUNT_DESC
        val order = when (sort) {
            Sort.DISCOUNT_ASC, Sort.DISCOUNT_DESC -> "discount_desc"
            Sort.PRICE_ASC -> "price_asc"
            Sort.PRICE_DESC -> "price_desc"
        }
        val listing = requests.read {
            api.listing(
                query.store.code, if (query.category == null) "discounts" else "category",
                query.category, order, true.takeIf { query.category != null },
            )
        }
        // shortcut: the server caps this listing at 1000, use pagination if the source adds it.
        val products = listing.products.mapNotNull(ProductDto::toOffer).distinctBy(Product::listingId)
        val sorted = when (sort) {
            Sort.DISCOUNT_ASC -> products.sortedBy { it.discount?.percent ?: Int.MAX_VALUE }
            Sort.DISCOUNT_DESC -> products.sortedByDescending { it.discount?.percent ?: -1 }
            Sort.PRICE_ASC -> products.sortedBy { it.price }
            Sort.PRICE_DESC -> products.sortedByDescending { it.price }
        }
        return Page(sorted, total = sorted.size)
    }

    override suspend fun categories(store: Store): List<Category> =
        requests.read { api.categories(store.code) }.toCategories()

    override suspend fun details(store: Store, product: Product): ProductDetails {
        val response = requests.read { api.product(store.code, product.productId) }
        if (response.plu.toString() != product.productId) throw IOException("Unexpected product identity")
        return ProductDetails(
            response.imageUrls(), response.badgeTexts(), null,
            listOf("Описание" to response.description, "Состав" to response.ingredients).mapNotNull { (name, value) ->
                value?.takeIf(String::isNotBlank)?.let { DetailSection(name, it, emptyList()) }
            },
        )
    }
}

private fun List<CategoryDto>.toCategories(): List<Category> = mapNotNull { row ->
    val children = row.categories.orEmpty().toCategories()
    val selectable = row.type != "category_list"
    if (row.id.isBlank() || row.name.isBlank() || (!selectable && children.isEmpty())) return@mapNotNull null
    Category(row.id, row.name, children, row.image?.takeIf(String::isCatalogImage), selectable)
}.distinctBy(Category::id)

private fun ProductDto.toOffer(): Product? {
    if (plu <= 0 || name.isBlank() || ageRestricted == true) return null
    val regular = prices?.regular.toKopecks() ?: return null
    val direct = prices?.discount.toKopecks()?.takeIf { it < regular }
    val quantity = prices?.quantityPrice.toKopecks()?.takeIf { it < regular }
    if (direct == null && quantity == null) return null

    val badges = badgeTexts()
    val percent = direct?.let {
        BigDecimal.valueOf(regular - it).movePointRight(2)
            .divide(BigDecimal.valueOf(regular), 0, RoundingMode.HALF_UP).toInt().takeIf { it > 0 }
    }
    val stockSign = stock?.toBigDecimalOrNull()?.signum()
    val availability = when {
        available == false || availableStatus == "not_available" -> Availability.UNAVAILABLE
        available == true || availableStatus == "available" -> Availability.AVAILABLE
        stockSign == 0 -> Availability.UNAVAILABLE
        stockSign == 1 -> Availability.AVAILABLE
        else -> Availability.UNKNOWN
    }
    val condition = quantity?.takeIf { direct == null }?.let { "Цена по акции при выполнении условий: ${rubles(it)}" }
    val id = plu.toString()
    return Product(
        id, id, name, direct ?: regular, availability, imageUrls(), badges,
        Discount(oldPrice = regular.takeIf { direct != null }, percent = percent, condition = condition),
    )
}

private fun String?.toKopecks(): Long? = try {
    this?.toBigDecimalOrNull()?.takeIf { it.scale() in 0..2 && it.precision() <= 19 }
        ?.movePointRight(2)?.longValueExact()?.takeIf { it >= 0 }
} catch (_: ArithmeticException) {
    null
}

private fun ProductDto.badgeTexts(): List<String> =
    (labels.orEmpty() + cpdLabels.orEmpty()).mapNotNull { it.label?.takeIf(String::isNotBlank) }.distinct()

private fun ProductDto.imageUrls(): List<String> =
    (listOfNotNull(mainPhoto) + images?.get("normal").orEmpty() + images?.get("small").orEmpty())
        .filter(String::isCatalogImage).distinct()

private fun String.isCatalogImage(): Boolean {
    val parsed = toHttpUrlOrNull() ?: return false
    return parsed.isHttps && parsed.host.endsWith(".x5static.net")
        && parsed.username.isEmpty() && parsed.password.isEmpty()
}

/** Город в провайдере «оцифрован» координатами центра: id = «долгота,широта» — по ним stores() строит рамку. */
private fun cityCenter(cityId: String?): Coordinates? {
    val parts = cityId?.split(',')?.mapNotNull { it.trim().toDoubleOrNull() }.orEmpty()
    if (parts.size != 2) return null
    val (lon, lat) = parts
    return Coordinates(lat, lon).takeIf { it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 }
}

/** Из geocode-выдачи оставляем только города/районы: у них есть координата центра, по ней работает stores(). */
private fun toCity(member: GeoFeatureDto?): City? {
    val obj = member?.geoObject ?: return null
    val meta = obj.meta?.metadata ?: return null
    if (meta.kind != "locality" && meta.kind != "district") return null
    val pos = obj.point?.pos?.trim()?.split(' ')?.mapNotNull { it.toDoubleOrNull() }.orEmpty()
    if (pos.size != 2) return null
    val (lon, lat) = pos
    if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
    val name = obj.name?.trim().orEmpty()
    if (name.isEmpty()) return null
    val region = meta.address?.components?.firstOrNull { it.kind == "province" }?.name?.trim()
        ?.takeIf(String::isNotBlank)
    return City("$lon,$lat", name, region)
}

private fun ShopDto.toStore(cityId: String?): Store? {
    if (code.isBlank() || address.isBlank()) return null
    if (hasStoreCatalog == false) return null
    if (state != null && state != "active") return null
    val lat = lat?.toDoubleOrNull()
    val lon = lon?.toDoubleOrNull()
    val point = if (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0) {
        Coordinates(lat, lon)
    } else null
    return Store(code, cityId, formatAddress(address), type, point, PYATEROCHKA)
}

/** Сдвиг границы рамки с округлением до ~1 м (5 знаков): иначе в query улетают «хвосты» double. */
private fun Double.shift(delta: Double): Double = round((this + delta) * 100_000) / 100_000.0

// Адреса из bbox-выдачи — в порядке компонентов геокодера («Башкортостан Респ, Уфа г, Пархоменко ул, Дом 133/2»);
// сворачиваем тип к названию и сокращаем: «Респ. Башкортостан, г. Уфа, ул. Пархоменко, д. 133/2»
private val ADDRESS_SUFFIX = mapOf(
    "г" to "г.", "респ" to "Респ.", "обл" to "обл.", "ул" to "ул.", "пер" to "пер.",
    "пр-т" to "пр-т", "просп" to "пр-т", "наб" to "наб.", "ш" to "ш.", "туп" to "туп.",
)
private val ADDRESS_PREFIX = mapOf("дом" to "д.", "корпус" to "к.")

private fun formatAddress(raw: String): String = raw.split(',').joinToString(", ") { part ->
    val words = part.trim().split(' ').filter(String::isNotBlank)
    if (words.size < 2) return@joinToString words.joinToString(" ")
    val last = words.last().lowercase()
    val first = words.first().lowercase()
    when {
        last in ADDRESS_SUFFIX -> "${ADDRESS_SUFFIX[last]} ${words.dropLast(1).joinToString(" ")}"
        first in ADDRESS_PREFIX -> "${ADDRESS_PREFIX[first]} ${words.drop(1).joinToString(" ")}"
        else -> words.joinToString(" ")
    }
}
