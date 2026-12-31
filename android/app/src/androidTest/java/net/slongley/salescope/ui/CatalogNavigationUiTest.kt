package net.slongley.salescope.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import net.slongley.salescope.data.CatalogRepository
import net.slongley.salescope.data.provider.magnit.CategoryResponse
import net.slongley.salescope.data.provider.magnit.CityResponse
import net.slongley.salescope.data.provider.magnit.ExternalId
import net.slongley.salescope.data.FavoritesRepository
import net.slongley.salescope.data.provider.magnit.GoodsPageDto
import net.slongley.salescope.data.provider.magnit.GoodsRequest
import net.slongley.salescope.data.provider.magnit.GoodsResponse
import net.slongley.salescope.data.provider.magnit.MagnitApi
import net.slongley.salescope.data.provider.magnit.ProductDto
import net.slongley.salescope.data.SaleDatabase
import net.slongley.salescope.data.SettingsRepository
import net.slongley.salescope.data.provider.magnit.StoreDto
import net.slongley.salescope.data.provider.magnit.StoreRequest
import net.slongley.salescope.data.provider.magnit.StoreResponse
import net.slongley.salescope.data.provider.magnit.MAGNIT
import net.slongley.salescope.data.provider.magnit.MagnitProvider
import net.slongley.salescope.domain.Store
import org.junit.Rule
import org.junit.Test

class CatalogNavigationUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun backKeepsPositionBothControlsScrollToTopAndFavoritesCanBeSearched() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, SaleDatabase::class.java).build()
        val preferencesScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val preferences = File(context.cacheDir, "navigation-${System.nanoTime()}.preferences_pb")
        val settings = SettingsRepository(PreferenceDataStoreFactory.create(scope = preferencesScope) { preferences })
        val store = Store("021711", "city", "ул. Социалистическая, 10", "1", retailer = MAGNIT)
        val products = (1..36).map {
            ProductDto(id = it.toString(), storeCode = store.code, name = "Лимонад №$it", price = 9999, quantity = 7)
        }
        val connected = AtomicBoolean(false)
        val model = SaleViewModel(
            CatalogRepository(listOf(MagnitProvider(fixtureApi(store, products, connected))), database.cache()),
            settings, FavoritesRepository(database.favorites()),
        )
        val target = "Лимонад №28"
        var online by mutableStateOf(false)
        try {
            compose.setContent { MaterialTheme { SaleApp(model, online) {} } }
            compose.waitUntil(20_000) { model.ready.value }
            compose.onNodeWithText("Избранные магазины").performClick()
            compose.onNodeWithText("Нет избранных магазинов").assertIsDisplayed()
            compose.onNodeWithText("Назад").performClick()
            compose.runOnIdle { online = true }
            compose.onNodeWithText("Магнит").assertIsDisplayed()
            compose.runOnIdle { online = false }
            compose.runOnIdle { model.selectStore(store) }
            compose.waitUntil(20_000) { model.catalog.value.error != null }
            compose.runOnIdle {
                connected.set(true)
                online = true
            }
            compose.waitUntil(20_000) { model.catalog.value.products.size == 36 }
            compose.runOnIdle { online = false }
            val updatedAt = requireNotNull(model.catalog.value.updatedAt)
            compose.onNodeWithText("Нет интернета. Данные на ${updateTime(updatedAt)}").assertIsDisplayed()
            compose.runOnIdle { online = true }
            compose.onNodeWithContentDescription("Добавить магазин в избранное").performClick()
            compose.waitUntil(20_000) { model.favoriteStores.value == listOf(store) }
            compose.onNodeWithText("Магазин").performClick()
            compose.onNodeWithText("Избранные магазины").performClick()
            compose.onNodeWithText(store.address).assertIsDisplayed()
            compose.onNodeWithText(store.address).performClick()
            compose.onNodeWithContentDescription("Убрать магазин из избранного").assertIsDisplayed()
            compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(target))
            compose.onNodeWithText(target).performClick()
            compose.onNodeWithText("О товаре").assertIsDisplayed()

            compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasContentDescription("В избранное"))
            compose.onNodeWithContentDescription("В избранное").performClick()
            compose.waitUntil(20_000) { model.favorites.value.size == 1 }
            compose.onNodeWithText("Назад").performClick()
            compose.onNodeWithText(target).assertIsDisplayed()

            compose.onNodeWithContentDescription("Наверх").performClick()
            compose.onNodeWithText("Поиск по названию").assertIsDisplayed()
            compose.onNodeWithContentDescription("Наверх").assertDoesNotExist()
            compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(target))
            compose.onNodeWithText("Каталог").performClick()
            compose.onNodeWithText("Поиск по названию").assertIsDisplayed()

            compose.onNodeWithText("Избранное").performClick()
            compose.onNodeWithText("Поиск по избранному").performTextInput("чай")
            compose.onNodeWithText("В избранном ничего не найдено").assertIsDisplayed()
            compose.onNodeWithText(target).assertDoesNotExist()
            compose.onNodeWithText("Поиск по избранному").performTextClearance()
            compose.onNodeWithText("Поиск по избранному").performTextInput("№28")
            compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(target))
            compose.onNodeWithText(target).performClick()
            compose.onNodeWithText("О товаре").assertIsDisplayed()
            compose.onNodeWithText("Назад").performClick()
            compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasContentDescription("Убрать из избранного"))
            compose.onNodeWithContentDescription("Убрать из избранного").performClick()
            compose.waitUntil(20_000) { model.favorites.value.isEmpty() }
            compose.onNodeWithText("Сохраните товары сердечком в каталоге или карточке").assertIsDisplayed()
        } finally {
            model.viewModelScope.cancel()
            preferencesScope.cancel()
            database.close()
            preferences.delete()
        }
    }

    private fun fixtureApi(store: Store, products: List<ProductDto>, connected: AtomicBoolean): MagnitApi = object : MagnitApi {
        override suspend fun catalog(request: GoodsRequest): GoodsResponse {
            if (!connected.get()) throw IOException("Offline")
            return GoodsResponse(products, GoodsPageDto(0, false, null, products.size))
        }

        override suspend fun product(product: String, store: String, storeType: String, cityId: String, catalogType: String) =
            products.single { it.id == product }

        override suspend fun cities(query: String, page: Int, size: Int, type: String): CityResponse =
            error("The fixture uses a selected store")

        override suspend fun stores(request: StoreRequest): StoreResponse {
            check(request.filters.cityFiasId == store.cityId)
            return StoreResponse(listOf(StoreDto(
                address = store.address,
                cityFiasId = store.cityId,
                externalId = ExternalId("OWNER_MAGNIT", store.code),
                storeTypeV2 = "MM",
            )), totalCount = 1)
        }

        override suspend fun categories(store: String, storeType: String, catalogType: String, depth: Int) =
            CategoryResponse()
    }
}
