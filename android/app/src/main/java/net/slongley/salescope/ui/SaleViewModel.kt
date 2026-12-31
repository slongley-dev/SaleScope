package net.slongley.salescope.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.slongley.salescope.data.Cached
import net.slongley.salescope.data.CatalogRepository
import net.slongley.salescope.data.FavoritesRepository
import net.slongley.salescope.data.CatalogContinuation
import net.slongley.salescope.data.SavedPicker
import net.slongley.salescope.data.SettingsRepository
import net.slongley.salescope.domain.CatalogQuery
import net.slongley.salescope.domain.Category
import net.slongley.salescope.domain.City
import net.slongley.salescope.domain.Coordinates
import net.slongley.salescope.domain.Favorite
import net.slongley.salescope.domain.Product
import net.slongley.salescope.domain.ProductDetails
import net.slongley.salescope.domain.Sort
import net.slongley.salescope.domain.Store
import net.slongley.salescope.domain.ThemeMode
import net.slongley.salescope.domain.mergeProducts
import net.slongley.salescope.domain.RateLimited
import net.slongley.salescope.domain.RemoteFailure
import net.slongley.salescope.domain.Retailer
import net.slongley.salescope.domain.RetailerId

internal data class CatalogState(
    val query: CatalogQuery? = null,
    val products: List<Product> = emptyList(),
    val total: Int? = null,
    val next: CatalogContinuation? = null,
    val updatedAt: Long? = null,
    val fromCache: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
)

internal data class CategoryState(
    val items: List<Category> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)

internal data class DetailState(
    val product: Product,
    val store: Store,
    val data: Cached<ProductDetails>? = null,
    val loading: Boolean = true,
    val error: String? = null,
)

internal data class PickerState(
    val city: City? = null,
    val term: String = "",
    val cities: List<City> = emptyList(),
    val stores: List<Store> = emptyList(),
    val nearby: Coordinates? = null,
    val rememberedNearby: List<Store> = emptyList(),
    val locating: Boolean = false,
    val searched: Boolean = false,
    val loading: Boolean = false,
    val next: String? = null,
    val error: String? = null,
    val manual: Boolean = false,
)

internal class SaleViewModel(
    private val repository: CatalogRepository,
    private val settings: SettingsRepository,
    private val favoritesRepository: FavoritesRepository,
) : ViewModel() {
    val retailers = repository.retailers
    private val _retailer = MutableStateFlow(retailers.first())
    val retailer = _retailer.asStateFlow()
    private val _ready = MutableStateFlow(false)
    val ready = _ready.asStateFlow()
    private val _theme = MutableStateFlow(ThemeMode.SYSTEM)
    val theme = _theme.asStateFlow()
    private val _dynamicColors = MutableStateFlow(true)
    val dynamicColors = _dynamicColors.asStateFlow()
    private val _hideUnavailable = MutableStateFlow(false)
    val hideUnavailable = _hideUnavailable.asStateFlow()
    private val _catalog = MutableStateFlow(CatalogState())
    val catalog = _catalog.asStateFlow()
    private val _categories = MutableStateFlow(CategoryState())
    val categories = _categories.asStateFlow()
    private val _picker = MutableStateFlow(PickerState())
    val picker = _picker.asStateFlow()
    private val _pickerRetailer = MutableStateFlow<Retailer?>(null)
    val pickerRetailer = _pickerRetailer.asStateFlow()
    private val _favoriteStores = MutableStateFlow<List<Store>>(emptyList())
    val favoriteStores = _favoriteStores.asStateFlow()
    private val _detail = MutableStateFlow<DetailState?>(null)
    val detail = _detail.asStateFlow()
    private val _notice = MutableStateFlow<String?>(null)
    val notice = _notice.asStateFlow()
    val favorites = favoritesRepository.items
        .catch { _notice.value = "Не удалось открыть избранное" }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private var catalogJob: Job? = null
    private var categoryJob: Job? = null
    private var pickerJob: Job? = null
    private var detailJob: Job? = null
    private var savedPicker = SavedPicker()

    init {
        viewModelScope.launch {
            settings.settings.collect { saved ->
                _theme.value = saved.theme
                _dynamicColors.value = saved.dynamicColors
                _hideUnavailable.value = saved.hideUnavailable
                _favoriteStores.value = saved.favoriteStores
                val active = retailers.firstOrNull { it.id == saved.retailer } ?: retailers.first()
                savedPicker = if (active.id == saved.retailer) saved.picker else SavedPicker()
                val changed = active != _retailer.value
                _retailer.value = active
                val store = saved.store?.takeIf { it.retailer == active.id }
                if (changed || store != _catalog.value.query?.store) {
                    catalogJob?.cancel()
                    categoryJob?.cancel()
                    _categories.value = CategoryState()
                    if (store == null) _catalog.value = CatalogState()
                    else openCatalog(CatalogQuery(store, sort = active.sorts.firstOrNull()))
                }
                _ready.value = true
            }
        }
    }

    fun selectRetailer(id: RetailerId) {
        if (retailers.none { it.id == id } || id == _retailer.value.id) return
        viewModelScope.launch {
            attempt({ _notice.value = "Не удалось сохранить сеть" }) { settings.activate(id) }
        }
    }

    fun selectStore(store: Store) {
        viewModelScope.launch {
            attempt({ _notice.value = "Не удалось сохранить магазин" }) { settings.select(store, activate = true) }
        }
    }

    fun toggleFavoriteStore(store: Store) {
        viewModelScope.launch {
            attempt({ _notice.value = "Не удалось изменить избранные магазины" }) {
                settings.toggleFavoriteStore(store)
            }
        }
    }

    fun setTheme(theme: ThemeMode) {
        viewModelScope.launch {
            attempt({ _notice.value = "Не удалось сохранить тему" }) { settings.setTheme(theme) }
        }
    }

    fun setDynamicColors(enabled: Boolean) {
        viewModelScope.launch {
            attempt({ _notice.value = "Не удалось сохранить настройку оформления" }) {
                settings.setDynamicColors(enabled)
            }
        }
    }

    fun setHideUnavailable(enabled: Boolean) {
        viewModelScope.launch {
            attempt({ _notice.value = "Не удалось сохранить настройку каталога" }) {
                settings.setHideUnavailable(enabled)
            }
        }
    }

    fun clearNotice() { _notice.value = null }

    fun search(term: String) {
        val query = _catalog.value.query ?: return
        if (!_retailer.value.productSearch || query.term == term) return
        if (query.term.trim() == term.trim()) {
            _catalog.update { it.copy(query = query.copy(term = term)) }
        } else {
            openCatalog(query.copy(term = term), debounce = true)
        }
    }

    fun sort(sort: Sort) {
        val query = _catalog.value.query ?: return
        if (sort in _retailer.value.sorts && query.sort != sort) openCatalog(query.copy(sort = sort))
    }

    fun category(id: String?) {
        val query = _catalog.value.query ?: return
        if (_retailer.value.categories && query.category != id) openCatalog(query.copy(category = id))
    }

    fun refresh() { _catalog.value.query?.let { openCatalog(it, keepVisible = true) } }

    private fun openCatalog(query: CatalogQuery, debounce: Boolean = false, keepVisible: Boolean = false) {
        catalogJob?.cancel()
        _catalog.value = if (keepVisible) _catalog.value.copy(loading = true, next = null, error = null)
            else CatalogState(query = query, loading = true)
        catalogJob = viewModelScope.launch {
            if (debounce) delay(350)
            attempt({ error -> _catalog.update { it.copy(loading = false, error = error) } }) {
                if (!keepVisible) repository.cachedCatalog(query)?.let { cached ->
                    _catalog.update {
                        it.copy(
                            products = cached.products, total = cached.total,
                            updatedAt = cached.updatedAt, fromCache = true,
                        )
                    }
                }
                loadPage(query, null)
            }
        }
    }

    fun loadMore() {
        val state = _catalog.value
        val next = state.next ?: return
        val query = state.query ?: return
        if (state.loading || state.fromCache) return
        _catalog.update { it.copy(loading = true, error = null) }
        catalogJob = viewModelScope.launch {
            attempt({ error -> _catalog.update { it.copy(loading = false, error = error) } }) {
                loadPage(query, next)
            }
        }
    }

    private suspend fun loadPage(query: CatalogQuery, next: CatalogContinuation?) {
        val page = repository.catalog(query, next)
        _catalog.update { state ->
            state.copy(
                products = if (next == null) page.products else mergeProducts(state.products, page.products),
                total = if (next == null) page.total else page.total ?: state.total,
                next = page.next, updatedAt = if (next == null) page.updatedAt else state.updatedAt,
                loading = false, fromCache = false,
            )
        }
    }

    fun loadCategories() {
        val store = _catalog.value.query?.store ?: return
        if (!_retailer.value.categories) return
        if (_categories.value.loading || _categories.value.items.isNotEmpty() && _categories.value.error == null) return
        _categories.update { it.copy(loading = true, error = null) }
        categoryJob = viewModelScope.launch {
            attempt({ error -> _categories.update { it.copy(loading = false, error = error) } }) {
                val cached = repository.cachedCategories(store)
                _categories.update { it.copy(items = cached) }
                _categories.value = CategoryState(items = repository.categories(store))
            }
        }
    }

    fun openDetail(product: Product) {
        val store = _catalog.value.query?.store ?: return
        openFavorite(Favorite(store, product))
    }

    fun retryDetail() {
        val state = _detail.value ?: return
        openFavorite(Favorite(state.store, state.product))
    }

    fun openFavorite(item: Favorite) {
        val (store, product) = item
        detailJob?.cancel()
        _detail.value = DetailState(product, store)
        detailJob = viewModelScope.launch {
            attempt({ error -> _detail.update { it?.copy(loading = false, error = error) } }) {
                val cached = repository.cachedDetails(store, product)
                _detail.update { it?.copy(data = cached) }
                val loaded = repository.details(store, product)
                _detail.update { it?.copy(data = loaded ?: cached, loading = false) }
            }
        }
    }

    fun toggleFavorite(product: Product) {
        val store = _catalog.value.query?.store ?: return
        toggleFavorite(Favorite(store, product))
    }

    fun toggleFavorite(item: Favorite) {
        viewModelScope.launch {
            attempt({ _notice.value = "Не удалось изменить избранное" }) { favoritesRepository.toggle(item) }
        }
    }

    fun closeDetail() {
        detailJob?.cancel()
        _detail.value = null
    }

    fun pickRetailer(id: RetailerId) {
        val selected = retailers.firstOrNull { it.id == id } ?: return
        if (_pickerRetailer.value == selected) return
        pickerJob?.cancel()
        _picker.value = PickerState()
        _pickerRetailer.value = selected
    }

    fun closePicker() {
        pickerJob?.cancel()
        _picker.value = PickerState()
        _pickerRetailer.value = null
    }

    fun resetPicker() {
        pickerJob?.cancel()
        val previousCity = savedPicker.city.takeIf { _pickerRetailer.value?.id == _retailer.value.id }
        _picker.value = PickerState(cities = listOfNotNull(previousCity), manual = true)
    }

    fun pickerSearch(term: String) {
        val state = _picker.value
        if (state.term == term) return
        if (state.rememberedNearby.isNotEmpty()) {
            _picker.value = state.copy(
                term = term,
                locating = false,
                stores = state.rememberedNearby.filter { it.address.contains(term.trim(), ignoreCase = true) },
            )
            return
        }
        val next = state.copy(term = term, cities = emptyList(), stores = emptyList(), next = null)
        if (next.city == null && next.nearby == null && term.isBlank()) resetPicker()
        else startPicker(next, debounce = true)
    }

    fun chooseCity(city: City) {
        val id = _pickerRetailer.value?.id ?: return
        viewModelScope.launch { rememberPicker(id, SavedPicker(city = city)) }
        startPicker(PickerState(city = city))
    }

    private suspend fun rememberPicker(id: RetailerId, picker: SavedPicker) {
        attempt({ _notice.value = "Не удалось запомнить выбор магазина" }) { settings.rememberPicker(id, picker) }
    }

    fun locating() {
        val active = _pickerRetailer.value ?: return
        if (!active.nearbySearch) return
        pickerJob?.cancel()
        val remembered = savedPicker.nearbyStores.takeIf { active.id == _retailer.value.id }.orEmpty()
        _picker.value = PickerState(locating = true, rememberedNearby = remembered, stores = remembered)
    }

    fun locationFailed(error: String) {
        pickerJob?.cancel()
        _picker.update { it.copy(locating = false, loading = false, error = error) }
    }
    fun nearby(coordinates: Coordinates) {
        if (_pickerRetailer.value?.nearbySearch == true) startPicker(PickerState(nearby = coordinates))
    }

    fun retryPicker() {
        val state = _picker.value
        if (state.city != null || state.nearby != null || state.term.isNotBlank()) {
            startPicker(state.copy(cities = emptyList(), stores = emptyList(), next = null))
        }
    }

    fun morePicker() {
        val state = _picker.value
        val next = state.next ?: return
        if (state.loading) return
        startPicker(state, next)
    }

    private fun startPicker(state: PickerState, next: String? = null, debounce: Boolean = false) {
        val active = _pickerRetailer.value ?: return
        pickerJob?.cancel()
        _picker.value = state.copy(locating = false, loading = true, searched = true, error = null)
        pickerJob = viewModelScope.launch {
            if (debounce) delay(350)
            attempt({ error -> _picker.update { it.copy(loading = false, error = error) } }) {
                if (active.citySearch && state.city == null && state.nearby == null) {
                    val response = repository.cities(active.id, state.term.trim(), next)
                    currentCoroutineContext().ensureActive()
                    _picker.update {
                        it.copy(
                            cities = (state.cities + response.items).distinctBy(City::id),
                            next = response.next?.takeIf { it != next },
                            loading = false,
                        )
                    }
                } else {
                    val response = repository.stores(active.id, state.city?.id, state.term.trim(), state.nearby, next)
                    currentCoroutineContext().ensureActive()
                    val stores = (state.stores + response.items).distinctBy(Store::code)
                    if (state.nearby != null && state.term.isBlank() && stores.isNotEmpty()) {
                        val nearest = stores.sortedBy { distance(state.nearby, it.coordinates) ?: Float.MAX_VALUE }
                        rememberPicker(active.id, SavedPicker(nearbyStores = nearest.take(60)))
                    }
                    _picker.update { it.copy(stores = stores, next = response.next?.takeIf { it != next }, loading = false) }
                }
            }
        }
    }
}

private suspend fun attempt(onError: (String) -> Unit, block: suspend () -> Unit) {
    try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        onError(when (error) {
            is RateLimited -> "Слишком много запросов. Повторите через ${error.seconds} с."
            is SocketTimeoutException -> "Сервер долго отвечает. Попробуйте ещё раз."
            is RemoteFailure -> when (error.status) {
                401, 403 -> "API ограничил доступ (HTTP ${error.status})."
                else -> "Сервер вернул ошибку HTTP ${error.status}."
            }
            is IOException -> "Не удалось получить данные. Проверьте подключение и повторите."
            else -> "Не удалось обработать данные. Попробуйте ещё раз."
        })
    }
}
