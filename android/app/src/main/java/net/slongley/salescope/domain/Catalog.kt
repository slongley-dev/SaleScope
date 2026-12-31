package net.slongley.salescope.domain

import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Locale
import kotlinx.serialization.Serializable

@Serializable
@JvmInline
value class RetailerId(val value: String)

@Serializable
data class Coordinates(val latitude: Double, val longitude: Double)

@Serializable
data class Store(
    val code: String,
    val cityId: String?,
    val address: String,
    val type: String?,
    val coordinates: Coordinates? = null,
    val retailer: RetailerId,
    val formatLabel: String? = null,
)

@Serializable
data class City(
    val id: String,
    val name: String,
    val region: String? = null,
)

@Serializable
data class Category(
    val id: String,
    val name: String,
    val children: List<Category> = emptyList(),
    val imageUrl: String? = null,
    val selectable: Boolean = true,
)

@Serializable
enum class Sort { DISCOUNT_DESC, DISCOUNT_ASC, PRICE_ASC, PRICE_DESC }

enum class ThemeMode(val label: String) {
    SYSTEM("Как в системе"),
    LIGHT("Светлая"),
    DARK("Тёмная"),
}

data class CatalogQuery(
    val store: Store,
    val term: String = "",
    val sort: Sort? = null,
    val category: String? = null,
)

@Serializable
enum class Availability { AVAILABLE, UNAVAILABLE, UNKNOWN }

@Serializable
data class Discount(
    val oldPrice: Long? = null,
    val percent: Int? = null,
    val endDate: String? = null,
    val condition: String? = null,
)

@Serializable
data class Product(
    val listingId: String,
    val productId: String,
    val name: String,
    val price: Long?,
    val availability: Availability,
    val images: List<String>,
    val badges: List<String>,
    val discount: Discount? = null,
)

@Serializable
data class Favorite(val store: Store, val product: Product)

@Serializable
data class ProductDetails(
    val images: List<String>,
    val badges: List<String>,
    val endDate: String?,
    val sections: List<DetailSection>,
)

@Serializable
data class DetailSection(val name: String, val value: String?, val parameters: List<DetailParameter>)

@Serializable
data class DetailParameter(val name: String? = null, val value: String? = null)

@Serializable
internal data class Page<T>(val items: List<T>, val next: String? = null, val total: Int? = null)

fun mergeProducts(previous: List<Product>, next: List<Product>) =
    (previous + next).distinctBy(Product::listingId)

fun visibleProducts(products: List<Product>, hideUnavailable: Boolean): List<Product> =
    if (hideUnavailable) products.filter { it.availability != Availability.UNAVAILABLE } else products

fun rubles(kopecks: Long): String =
    NumberFormat.getCurrencyInstance(Locale.forLanguageTag("ru-RU"))
        .format(BigDecimal.valueOf(kopecks, 2))
