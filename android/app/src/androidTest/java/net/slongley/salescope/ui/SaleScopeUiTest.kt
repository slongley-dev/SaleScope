package net.slongley.salescope.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import net.slongley.salescope.data.Cached
import net.slongley.salescope.data.UpdatePreferences
import net.slongley.salescope.update.UpdateState
import net.slongley.salescope.BuildConfig
import net.slongley.salescope.data.provider.magnit.MagnitProvider
import net.slongley.salescope.data.provider.pyaterochka.PyaterochkaProvider
import net.slongley.salescope.data.provider.pyaterochka.pyaterochkaApi
import net.slongley.salescope.domain.Availability
import net.slongley.salescope.domain.Discount
import net.slongley.salescope.domain.CatalogQuery
import net.slongley.salescope.domain.Category
import net.slongley.salescope.domain.City
import net.slongley.salescope.domain.Coordinates
import net.slongley.salescope.domain.DetailSection
import net.slongley.salescope.domain.Product
import net.slongley.salescope.domain.ProductDetails
import net.slongley.salescope.domain.Sort
import net.slongley.salescope.domain.Store
import net.slongley.salescope.domain.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SaleScopeUiTest {
    @get:Rule val compose = createComposeRule()

    private val retailer = MagnitProvider().retailer
    private val city = City("city", "Казань", "Республика Татарстан")
    private val store = Store("021711", city.id, "ул. Академическая, 10", "1", retailer = retailer.id)
    private val product = Product("1", "1", "Молоко 2,5%", 6999, Availability.AVAILABLE,
        emptyList(), listOf("По карте"), Discount(9999, 30))

    @Test fun firstLaunchOffersStoreSelection() {
        var opened = false
        compose.setContent {
            MaterialTheme {
                CatalogScreen(CatalogState(), CategoryState(), retailer, false, { opened = true },
                    {}, {}, {}, {}, {}, {}, {})
            }
        }
        compose.onNodeWithText("Выбрать магазин").performClick()
        compose.runOnIdle { assertEquals(true, opened) }
    }

    @Test fun manualSearchWorksAfterLocationDenial() {
        var selected: Store? = null
        compose.setContent {
            var state by remember { mutableStateOf(PickerState(error = "Доступ к геопозиции закрыт")) }
            MaterialTheme {
                StorePicker(
                    state, retailer, listOf(retailer),
                    onSearch = { state = state.copy(term = it, cities = listOf(city)) },
                    onCity = { state = PickerState(city = it, stores = listOf(store)) },
                    onReset = { state = PickerState(manual = true) }, onLocate = {}, onMore = {}, onRetry = {},
                    onStore = { selected = it }, onFavoriteStores = {},
                )
            }
        }
        compose.onNodeWithText("Доступ к геопозиции закрыт").assertIsDisplayed()
        compose.onNodeWithText("Поиск по городу").performClick()
        compose.onNodeWithText("Название города").performTextInput("Казань")
        compose.onNodeWithText("Республика Татарстан").performClick()
        compose.onNodeWithText(store.address).performClick()
        compose.runOnIdle { assertEquals(store, selected) }
    }

    @Test fun pickingPyaterochkaOffersNearbyStoreSelection() {
        val pyaterochka = PyaterochkaProvider(pyaterochkaApi("https://example.test/api/")).retailer
        val coordinates = Coordinates(54.7388, 55.9721)
        val nearbyStore = Store("36TL", null, "Уфа, Пархоменко 123", null, coordinates, pyaterochka.id)
        var selected: Store? = null
        compose.setContent {
            var active by remember { mutableStateOf<net.slongley.salescope.domain.Retailer?>(null) }
            var state by remember { mutableStateOf(PickerState()) }
            MaterialTheme {
                StorePicker(
                    state, active, listOf(retailer, pyaterochka),
                    onRetailer = { active = if (it == pyaterochka.id) pyaterochka else retailer },
                    onSearch = {}, onCity = {}, onReset = {},
                    onLocate = { state = PickerState(nearby = coordinates, stores = listOf(nearbyStore)) },
                    onMore = {}, onRetry = {}, onStore = { selected = it }, onFavoriteStores = {},
                )
            }
        }
        compose.onNodeWithText("Избранные магазины").assertIsDisplayed()
        compose.onNodeWithText("Поиск по городу").assertDoesNotExist()
        compose.onNodeWithText("Пятёрочка").performClick()
        compose.onNodeWithText("Пятёрочка").assertIsSelected()
        compose.onNodeWithText("Название города").assertDoesNotExist()
        compose.onNodeWithText("Улица или адрес").assertDoesNotExist()
        compose.onNodeWithText("Поиск по городу").assertIsDisplayed()
        compose.onNodeWithText("Поиск по геолокации").performClick()
        compose.onNodeWithText(nearbyStore.address).performClick()
        compose.runOnIdle { assertEquals(nearbyStore, selected) }
    }

    @Test fun catalogSearchAndCategoryRetainSortWithStockFilterEnabled() {
        var selected = CatalogQuery(store)
        var hide by mutableStateOf(false)
        compose.setContent {
            var query by remember { mutableStateOf(selected) }
            MaterialTheme {
                CatalogScreen(
                    CatalogState(query, listOf(product, product.copy(listingId = "2", name = "Кефир", availability = Availability.UNAVAILABLE)), total = 2),
                    CategoryState(listOf(Category("1", "Молочный прилавок", listOf(Category("2", "Молоко"))))),
                    retailer,
                    hide, {}, { query = query.copy(term = it); selected = query },
                    { query = query.copy(sort = it); selected = query },
                    { query = query.copy(category = it); selected = query },
                    {}, {}, {}, {},
                )
            }
        }
        compose.onNodeWithText("Поиск по названию").performTextInput("мол")
        compose.onNodeWithText("Сортировка").performClick()
        compose.onNodeWithText("Сначала дешевле").performClick()
        compose.onNodeWithText("Категория").performClick()
        compose.onNodeWithText("Молочный прилавок").performClick()
        compose.onNodeWithText("Молоко").performClick()
        compose.runOnIdle { hide = true }
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(product.name))
        compose.onNodeWithText(product.name).assertIsDisplayed()
        compose.onNodeWithText("Кефир").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals("мол", selected.term)
            assertEquals("2", selected.category)
            assertEquals(Sort.PRICE_ASC, selected.sort)
        }
    }

    @Test fun productOpensDetailWithConfirmedComposition() {
        compose.setContent {
            var selected by remember { mutableStateOf(false) }
            MaterialTheme {
                if (selected) {
                    DetailScreen(DetailState(product, store, Cached(ProductDetails(
                        emptyList(), emptyList(), null, listOf(DetailSection("Состав", "Цельное молоко", emptyList())),
                    ), 0), loading = false), onRetry = {})
                } else {
                    CatalogScreen(CatalogState(CatalogQuery(store), listOf(product), total = 1),
                        CategoryState(), retailer, false, {}, {}, {}, {}, {}, {}, {}, { selected = true })
                }
            }
        }
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(product.name))
        compose.onNodeWithText(product.name).performClick()
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Цельное молоко"))
        compose.onNodeWithText("Цельное молоко").assertIsDisplayed()
        compose.onNodeWithText("Акция до", substring = true).assertDoesNotExist()
    }

    @Test fun settingsShowBuildVersionAndChangeAppearanceAndUpdates() {
        var checked = false
        compose.setContent {
            var theme by remember { mutableStateOf(ThemeMode.SYSTEM) }
            var dynamic by remember { mutableStateOf(true) }
            var hideUnavailable by remember { mutableStateOf(false) }
            var updates by remember { mutableStateOf(UpdatePreferences()) }
            MaterialTheme {
                SettingsScreen(
                    theme, dynamic, updates, UpdateState(message = "Установлена актуальная версия."),
                    onTheme = { theme = it },
                    onDynamicColors = { dynamic = it },
                    onAutomaticUpdates = { updates = updates.copy(automatic = it) },
                    onCheck = { checked = true },
                    onShowRelease = {},
                    hideUnavailable = hideUnavailable,
                    onHideUnavailable = { hideUnavailable = it },
                )
            }
        }
        compose.onNodeWithText("Тёмная").performClick().assertIsSelected()
        compose.onNodeWithText("Динамические цвета").assertIsOn().performClick().assertIsOff()
        fun scrollTo(text: String) {
            compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(text))
        }
        scrollTo("Скрывать товары не в наличии")
        compose.onNodeWithText("Скрывать товары не в наличии").assertIsOff().performClick().assertIsOn()
        scrollTo("Проверять автоматически")
        compose.onNodeWithText("Проверять автоматически").assertIsOn().performClick().assertIsOff()
        scrollTo("Проверить обновления")
        compose.onNodeWithText("Проверить обновления").performClick()
        compose.runOnIdle { assertEquals(true, checked) }
        val version = "Версия ${BuildConfig.VERSION_NAME} · slongley-dev"
        scrollTo(version)
        compose.onNodeWithText(version).assertIsDisplayed()
    }
}
