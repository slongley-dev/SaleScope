package net.slongley.salescope.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import net.slongley.salescope.domain.Availability
import net.slongley.salescope.domain.CatalogQuery
import net.slongley.salescope.domain.Category
import net.slongley.salescope.domain.Coordinates
import net.slongley.salescope.domain.Favorite
import net.slongley.salescope.domain.Page
import net.slongley.salescope.domain.Product
import net.slongley.salescope.domain.ProductDetails
import net.slongley.salescope.domain.Retailer
import net.slongley.salescope.domain.RetailerId
import net.slongley.salescope.domain.RetailerProvider
import net.slongley.salescope.domain.Sort
import net.slongley.salescope.domain.Store
import net.slongley.salescope.ui.SaleViewModel
import org.junit.Assert.*
import org.junit.Test

class CatalogRepositoryTest {
    @Test fun cursorSnapshotsAndDetailsAreIsolatedByRetailer() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, SaleDatabase::class.java).build()
        try {
            val first = Provider("first", paginated = true)
            val second = Provider("second", paginated = false)
            val repository = CatalogRepository(listOf(first, second), database.cache())
            val firstQuery = CatalogQuery(first.store, category = "dairy")
            val secondQuery = firstQuery.copy(store = second.store, sort = Sort.PRICE_ASC)
            val initial = repository.catalog(firstQuery)
            val cursor = requireNotNull(initial.next)
            assertEquals("ZW==/page:2", cursor.token)
            assertNull(initial.total)

            val other = repository.catalog(secondQuery)
            assertNull(other.next)
            assertEquals("second", repository.cachedCatalog(secondQuery)?.products?.single()?.name)
            assertEquals("first", repository.cachedCatalog(firstQuery)?.products?.single()?.name)

            repository.catalog(firstQuery, cursor)
            assertEquals(listOf("first", "first next"), repository.cachedCatalog(firstQuery)?.products?.map { it.name })
            repository.catalog(firstQuery)
            repository.catalog(firstQuery, cursor)
            assertEquals(listOf("first"), repository.cachedCatalog(firstQuery)?.products?.map { it.name })

            repository.categories(first.store)
            assertTrue(repository.cachedCategories(second.store).isEmpty())
            repository.categories(second.store)
            assertEquals("first", repository.cachedCategories(first.store).single().name)
            assertEquals("second", repository.cachedCategories(second.store).single().name)

            val product = initial.products.single()
            repository.details(first.store, product)
            assertNull(repository.cachedDetails(second.store, product))
            repository.details(second.store, product)
            assertEquals(listOf("first"), repository.cachedDetails(first.store, product)?.value?.badges)
            assertEquals(listOf("second"), repository.cachedDetails(second.store, product)?.value?.badges)
        } finally {
            database.close()
        }
    }

    @Test fun changingRetailerDiscardsLateCatalogAndUsesOriginalProviderForFavorites() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, SaleDatabase::class.java).build()
        val preferencesFile = File(context.cacheDir, "retailers-${System.nanoTime()}.preferences_pb")
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        val start = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<Unit>()
        val first = Provider("first", paginated = false) {
            start.complete(Unit)
            withContext(NonCancellable) {
                release.await()
                finished.complete(Unit)
            }
        }
        val second = Provider("second", paginated = false)
        val settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = scope) { preferencesFile })
        val favorites = FavoritesRepository(database.favorites())
        settings.select(first.store)
        settings.select(second.store)
        settings.activate(first.retailer.id)
        val repository = CatalogRepository(listOf(first, second), database.cache())
        val model = withContext(Dispatchers.Main) { SaleViewModel(repository, settings, favorites) }
        try {
            withTimeout(20_000) {
                start.await()
                withContext(Dispatchers.Main) { model.selectRetailer(second.retailer.id) }
                model.catalog.first { it.products.singleOrNull()?.name == "second" }
                release.complete(Unit)
                finished.await()
                withContext(Dispatchers.Main) {
                    assertEquals("second", model.catalog.value.products.single().name)
                    model.openFavorite(Favorite(first.store, model.catalog.value.products.single()))
                }
                val detail = model.detail.first { it?.loading == false }
                assertEquals(listOf("first"), detail?.data?.value?.badges)
                assertEquals(second.retailer.id, model.retailer.value.id)
            }
        } finally {
            release.complete(Unit)
            model.viewModelScope.coroutineContext.job.cancelAndJoin()
            job.cancelAndJoin()
            database.close()
            preferencesFile.delete()
        }
        Unit
    }

    private class Provider(
        name: String,
        private val paginated: Boolean,
        private val beforeCatalog: suspend () -> Unit = {},
    ) : RetailerProvider {
        override val retailer = Retailer(
            RetailerId(name), name, categories = true, details = true,
            sorts = if (paginated) emptyList() else listOf(Sort.PRICE_ASC),
        )
        val store = Store("same-store", null, "Один адрес", null, retailer = retailer.id)
        private val product = Product(
            "same-listing", "same-product", name, 100, Availability.UNKNOWN, emptyList(), emptyList(),
        )

        override suspend fun stores(cityId: String?, term: String, coordinates: Coordinates?, next: String?) =
            Page(listOf(store))

        override suspend fun catalog(query: CatalogQuery, next: String?): Page<Product> {
            beforeCatalog()
            return when {
                next == null -> Page(listOf(product, product), if (paginated) "ZW==/page:2" else null)
                next == "ZW==/page:2" -> Page(listOf(product.copy(listingId = "2", name = "${retailer.name} next")))
                else -> error("Unexpected cursor: $next")
            }
        }

        override suspend fun categories(store: Store) = listOf(Category("dairy", retailer.name))
        override suspend fun details(store: Store, product: Product) =
            ProductDetails(emptyList(), listOf(retailer.name), null, emptyList())
    }
}
