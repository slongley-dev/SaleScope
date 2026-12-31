package net.slongley.salescope.domain

import java.io.IOException

internal data class Retailer(
    val id: RetailerId,
    val name: String,
    val citySearch: Boolean = false,
    val nearbySearch: Boolean = false,
    val productSearch: Boolean = false,
    val categories: Boolean = false,
    val details: Boolean = false,
    val sorts: List<Sort> = emptyList(),
    val storeSearch: Boolean = true,
)

internal interface RetailerProvider {
    val retailer: Retailer

    suspend fun cities(term: String, next: String?): Page<City> = Page(emptyList())
    suspend fun stores(cityId: String?, term: String, coordinates: Coordinates?, next: String?): Page<Store>
    // Catalog pages contain promotional offers in the requested store.
    suspend fun catalog(query: CatalogQuery, next: String?): Page<Product>
    suspend fun categories(store: Store): List<Category> = emptyList()
    suspend fun details(store: Store, product: Product): ProductDetails? = null
}

internal class RateLimited(val seconds: Long) : IOException()
internal class RemoteFailure(val status: Int) : IOException()
