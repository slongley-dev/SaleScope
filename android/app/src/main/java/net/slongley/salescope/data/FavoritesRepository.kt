package net.slongley.salescope.data

import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import net.slongley.salescope.data.provider.magnit.MAGNIT
import net.slongley.salescope.data.provider.magnit.magnitAvailability
import net.slongley.salescope.domain.Discount
import net.slongley.salescope.domain.Product
import net.slongley.salescope.domain.Favorite

internal class FavoritesRepository(private val dao: FavoriteDao) {
    val items = dao.observe().map { rows ->
        rows.mapNotNull { row ->
            decode<Favorite>(row.json)?.takeIf { it.store.retailer.value == row.retailer }
                ?: if (row.retailer == MAGNIT.value) decode<LegacyFavorite>(row.json)?.toFavorite() else null
        }
    }

    suspend fun toggle(item: Favorite) {
        dao.toggle(FavoriteRow(
            item.store.retailer.value, item.store.code, item.product.productId,
            json.encodeToString(item), System.currentTimeMillis(),
        ))
    }
}

private inline fun <reified T> decode(raw: String): T? =
    try { json.decodeFromString<T>(raw) } catch (_: SerializationException) { null }

@Serializable
private data class LegacyFavorite(val store: LegacyStore, val product: LegacyProduct) {
    fun toFavorite() = Favorite(store.toStore(), product.toProduct())
}

@Serializable
private data class LegacyProduct(
    val id: String,
    val productId: String,
    val name: String,
    val price: Long?,
    val oldPrice: Long?,
    val discount: Int?,
    val quantity: Long?,
    val images: List<String>,
    val badges: List<String>,
    val endDate: String?,
) {
    fun toProduct() = Product(
        id, productId, name, price, magnitAvailability(quantity), images, badges,
        Discount(oldPrice, discount, endDate).takeIf { oldPrice != null || discount != null || endDate != null },
    )
}
