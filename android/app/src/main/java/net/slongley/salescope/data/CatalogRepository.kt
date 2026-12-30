package net.slongley.salescope.data

import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import net.slongley.salescope.domain.CatalogQuery
import net.slongley.salescope.domain.Category
import net.slongley.salescope.domain.Coordinates
import net.slongley.salescope.domain.Page
import net.slongley.salescope.domain.Product
import net.slongley.salescope.domain.ProductDetails
import net.slongley.salescope.domain.RetailerId
import net.slongley.salescope.domain.RetailerProvider
import net.slongley.salescope.domain.Store
import net.slongley.salescope.domain.mergeProducts

internal val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
internal data class Cached<T>(val value: T, val updatedAt: Long)
internal data class CatalogContinuation(val token: String, val position: Int, val snapshot: String, val queryKey: String)
internal data class CatalogResult(
    val products: List<Product>, val total: Int?, val next: CatalogContinuation?, val updatedAt: Long,
)

internal class CatalogRepository(providers: List<RetailerProvider>, private val cache: CacheDao) {
    private val providersById = providers.associateBy { it.retailer.id }
    val retailers = providers.map { it.retailer }

    init {
        require(retailers.isNotEmpty() && providersById.size == retailers.size)
    }

    private fun provider(id: RetailerId) =
        providersById[id] ?: throw IOException("Unavailable retailer")

    suspend fun cities(id: RetailerId, term: String, next: String?) = provider(id).cities(term, next)

    suspend fun stores(id: RetailerId, cityId: String?, term: String, coordinates: Coordinates?, next: String?): Page<Store> {
        val page = provider(id).stores(cityId, term, coordinates, next)
        if (page.items.any { it.retailer != id }) throw IOException("Unexpected store retailer")
        return page
    }

    suspend fun catalog(query: CatalogQuery, continuation: CatalogContinuation? = null): CatalogResult {
        val key = catalogKey(query)
        require(continuation == null || continuation.queryKey == key)
        val response = provider(query.store.retailer).catalog(query, continuation?.token)
        currentCoroutineContext().ensureActive()
        if (response.next != null && response.next == continuation?.token) throw IOException("Catalog pagination stalled")
        val page = response.copy(items = response.items.distinctBy(Product::listingId))
        val time = System.currentTimeMillis()
        val position = continuation?.position ?: 0
        val snapshot = continuation?.snapshot ?: UUID.randomUUID().toString()
        val row = CacheRow(key, position, json.encodeToString(page), time, snapshot)
        if (continuation == null) cache.replace(row)
        else cache.append(key, position, row.json, time, snapshot)
        return CatalogResult(
            page.items, page.total, page.next?.let { CatalogContinuation(it, position + 1, snapshot, key) }, time,
        )
    }

    suspend fun cachedCatalog(query: CatalogQuery): CatalogResult? {
        val rows = cache.read(catalogKey(query))
        val first = rows.firstOrNull() ?: return null
        var products = emptyList<Product>()
        var total: Int? = null
        var count = 0
        for (row in rows) {
            if (row.position != count || row.snapshot != first.snapshot) break
            val page = decode<Page<Product>>(row.json) ?: break
            products = mergeProducts(products, page.items)
            total = page.total ?: total
            count++
            if (page.next == null) break
        }
        if (count == 0) return null
        return CatalogResult(products, total, null, first.updatedAt)
    }

    suspend fun categories(store: Store): List<Category> {
        val categories = provider(store.retailer).categories(store)
        currentCoroutineContext().ensureActive()
        save(categoryKey(store), json.encodeToString(categories))
        return categories
    }

    suspend fun cachedCategories(store: Store) =
        cached<List<Category>>(categoryKey(store))?.value.orEmpty()

    suspend fun details(store: Store, product: Product): Cached<ProductDetails>? {
        val details = provider(store.retailer).details(store, product) ?: return null
        currentCoroutineContext().ensureActive()
        return Cached(details, save(detailKey(store, product), json.encodeToString(details)))
    }

    suspend fun cachedDetails(store: Store, product: Product) = cached<ProductDetails>(detailKey(store, product))

    private suspend fun save(key: String, value: String): Long {
        val now = System.currentTimeMillis()
        cache.put(CacheRow(key, 0, value, now))
        return now
    }

    private suspend inline fun <reified T> cached(key: String): Cached<T>? =
        cache.read(key).firstOrNull()?.let { row -> decode<T>(row.json)?.let { Cached(it, row.updatedAt) } }

    private inline fun <reified T> decode(raw: String): T? =
        try { json.decodeFromString<T>(raw) } catch (_: SerializationException) { null }

    private fun storeKey(store: Store) = listOf(store.retailer.value, store.code, store.cityId, store.type)

    private fun catalogKey(query: CatalogQuery) = "catalog:" + json.encodeToString(
        storeKey(query.store) + listOf(query.term.trim(), query.sort?.name, query.category),
    )

    private fun categoryKey(store: Store) = "categories:" + json.encodeToString(storeKey(store))
    private fun detailKey(store: Store, product: Product) =
        "product:" + json.encodeToString(storeKey(store) + product.productId)
}
