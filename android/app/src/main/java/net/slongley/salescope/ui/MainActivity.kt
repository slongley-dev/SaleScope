package net.slongley.salescope.ui

import android.Manifest
import android.app.Activity
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.slongley.salescope.domain.Store
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import android.os.CancellationSignal
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import net.slongley.salescope.BuildConfig
import net.slongley.salescope.R
import net.slongley.salescope.data.CatalogRepository
import net.slongley.salescope.data.FavoritesRepository
import net.slongley.salescope.data.SaleDatabase
import net.slongley.salescope.data.SettingsRepository
import net.slongley.salescope.data.migrateRetailers
import net.slongley.salescope.data.provider.magnit.MagnitProvider
import net.slongley.salescope.data.provider.pyaterochka.PyaterochkaProvider
import net.slongley.salescope.data.provider.pyaterochka.PyaterochkaWebViewTransport
import net.slongley.salescope.data.provider.pyaterochka.pyaterochkaApi
import net.slongley.salescope.domain.Coordinates
import net.slongley.salescope.domain.Favorite
import net.slongley.salescope.domain.ThemeMode
import net.slongley.salescope.update.AndroidUpdateInstaller
import net.slongley.salescope.update.GitHubUpdates
import net.slongley.salescope.update.UpdateStage
import net.slongley.salescope.update.UpdateViewModel
import kotlin.coroutines.resume

internal class MainActivity : ComponentActivity() {
    private val model by viewModels<SaleViewModel> {
        viewModelFactory {
            initializer {
                val context = applicationContext
                val database = Room.databaseBuilder(context, SaleDatabase::class.java, "catalog.db")
                    .addMigrations(migrateRetailers).build()
                val retailers = buildList {
                    add(MagnitProvider())
                    val url = BuildConfig.PYATEROCHKA_API_URL
                    if (url.isNotEmpty()) {
                        // WAF ServicePipe отвергает OkHttp-отпечаток, поэтому запросы ходят через WebView
                        add(PyaterochkaProvider(pyaterochkaApi(url, webFetch = PyaterochkaWebViewTransport(context)::fetch)))
                    }
                }
                SaleViewModel(
                    CatalogRepository(retailers, database.cache()),
                    SettingsRepository(context),
                    FavoritesRepository(database.favorites()),
                )
            }
        }
    }

    private val updates by viewModels<UpdateViewModel> {
        viewModelFactory {
            initializer {
                UpdateViewModel(SettingsRepository(applicationContext), GitHubUpdates(), AndroidUpdateInstaller(applicationContext))
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val connectivity = requireNotNull(getSystemService(ConnectivityManager::class.java))
        val internet = connectivity.internetChanges()
        setContent {
            val online by internet.collectAsStateWithLifecycle(initialValue = connectivity.hasInternet())
            val theme by model.theme.collectAsStateWithLifecycle()
            val dynamicColors by model.dynamicColors.collectAsStateWithLifecycle()
            val hideUnavailable by model.hideUnavailable.collectAsStateWithLifecycle()
            val updateState by updates.state.collectAsStateWithLifecycle()
            val updatePreferences by updates.preferences.collectAsStateWithLifecycle()
            val installer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                updates.finishInstall(if (it.resultCode == Activity.RESULT_OK) "Обновление установлено." else "Установка не завершена.")
            }
            val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                updates.requestInstall { intent -> installer.launch(intent) }
            }
            LaunchedEffect(updateState.stage) {
                if (updateState.stage == UpdateStage.READY) updates.requestInstall { installer.launch(it) }
            }
            val dark = when (theme) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            SideEffect {
                val bars = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(bars, bars)
            }
            val scheme = if (dynamicColors && android.os.Build.VERSION.SDK_INT >= 31) {
                if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
            } else if (dark) {
                darkColorScheme(primary = Color(0xFFB2DF90), secondary = Color(0xFFBECAB1),
                    background = Color(0xFF141811), surface = Color(0xFF141811))
            } else {
                lightColorScheme(primary = Color(0xFF3D691F), secondary = Color(0xFF56624A),
                    background = Color(0xFFF9FAF1), surface = Color(0xFFF9FAF1))
            }
            MaterialTheme(colorScheme = scheme) {
                SaleApp(model, online) {
                    SettingsScreen(
                        theme, dynamicColors, updatePreferences, updateState,
                        onTheme = model::setTheme,
                        onDynamicColors = model::setDynamicColors,
                        hideUnavailable = hideUnavailable,
                        onHideUnavailable = model::setHideUnavailable,
                        onAutomaticUpdates = { updates.setAutomatic(it) },
                        onCheck = { updates.check() },
                        onShowRelease = updates::showRelease,
                    )
                }
                UpdateDialogs(
                    updateState,
                    onDownload = updates::download,
                    onLater = updates::later,
                    onSkip = updates::skip,
                    onCancelDownload = updates::cancelDownload,
                    onGrant = { updates.openPermission { permission.launch(it) } },
                    onDiscard = { updates.finishInstall("Установка отменена.") },
                    onDismissFailure = updates::dismissFailure,
                )
            }
        }
    }
}

private enum class Screen { LOADING, CATALOG, FAVORITES, PICKER, FAVORITE_STORES, PRODUCT, SETTINGS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SaleApp(model: SaleViewModel, online: Boolean = true, settingsContent: @Composable () -> Unit) {
    val ready by model.ready.collectAsStateWithLifecycle()
    val retailer by model.retailer.collectAsStateWithLifecycle()
    val catalog by model.catalog.collectAsStateWithLifecycle()
    val categories by model.categories.collectAsStateWithLifecycle()
    val picker by model.picker.collectAsStateWithLifecycle()
    val pickerRetailer by model.pickerRetailer.collectAsStateWithLifecycle()
    val favoriteStores by model.favoriteStores.collectAsStateWithLifecycle()
    val detail by model.detail.collectAsStateWithLifecycle()
    val notice by model.notice.collectAsStateWithLifecycle()
    val favorites by model.favorites.collectAsStateWithLifecycle()
    var showFavorites by rememberSaveable { mutableStateOf(false) }
    var favoriteTerm by rememberSaveable { mutableStateOf("") }
    val catalogGrid = rememberLazyGridState()
    val favoriteGrid = rememberLazyGridState()
    val scrollScope = rememberCoroutineScope()
    val catalogScrolled by remember(catalogGrid) {
        derivedStateOf { catalogGrid.firstVisibleItemIndex > 0 || catalogGrid.firstVisibleItemScrollOffset > 0 }
    }
    val openCatalogTop = {
        if (showFavorites) catalogGrid.requestScrollToItem(0)
        else if (catalogScrolled) scrollScope.launch { catalogGrid.animateScrollToItem(0) }
        showFavorites = false
    }
    val catalogStore = catalog.query?.store
    val storeFavorites = remember(favorites, catalogStore) {
        favorites.asSequence().filter {
            catalogStore != null && it.store.retailer == catalogStore.retailer && it.store.code == catalogStore.code
        }
            .map { it.product.productId }.toSet()
    }
    var picking by rememberSaveable { mutableStateOf(false) }
    var showingFavoriteStores by rememberSaveable { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf(false) }
    val hideUnavailable by model.hideUnavailable.collectAsStateWithLifecycle()
    var wasOffline by rememberSaveable { mutableStateOf(false) }
    val catalogUnavailable = !online && catalog.updatedAt == null
    val context = LocalContext.current
    val openNetworkSettings = {
        context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
    }
    val snackbars = remember { SnackbarHostState() }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (context.canLocate()) model.locating()
        else model.locationFailed("Доступ к геопозиции закрыт. Воспользуйтесь ручным поиском.")
    }
    val screen = when {
        !ready -> Screen.LOADING
        settings -> Screen.SETTINGS
        showingFavoriteStores -> Screen.FAVORITE_STORES
        picking -> Screen.PICKER
        detail != null -> Screen.PRODUCT
        showFavorites -> Screen.FAVORITES
        catalogStore == null -> Screen.PICKER
        else -> Screen.CATALOG
    }
    val openPicker = {
        model.closeDetail()
        model.closePicker()
        picking = true
    }
    val chooseStore: (Store) -> Unit = { store ->
        model.selectStore(store)
        showFavorites = false
        showingFavoriteStores = false
        picking = false
        model.closePicker()
    }
    val goBack = {
        when (screen) {
            Screen.SETTINGS -> settings = false
            Screen.PRODUCT -> model.closeDetail()
            Screen.FAVORITES -> showFavorites = false
            Screen.FAVORITE_STORES -> showingFavoriteStores = false
            Screen.PICKER -> { picking = false; model.closePicker() }
            else -> Unit
        }
    }

    LaunchedEffect(picker.locating, screen, pickerRetailer?.id) {
        if (picker.locating && screen == Screen.PICKER) {
            val location = currentCoordinates(context)
            if (location != null) model.nearby(location)
            else model.locationFailed("Геопозиция недоступна. Включите определение местоположения или воспользуйтесь ручным поиском.")
        }
    }
    LaunchedEffect(retailer.id, catalogStore) {
        catalogGrid.requestScrollToItem(0)
    }
    LaunchedEffect(online) {
        if (online && wasOffline && (catalog.loading || catalog.error != null)) model.refresh()
        wasOffline = !online
    }
    LaunchedEffect(notice) {
        notice?.let { snackbars.showSnackbar(it); model.clearNotice() }
    }
    val childScreen = screen in listOf(Screen.SETTINGS, Screen.PRODUCT, Screen.FAVORITE_STORES) ||
        (screen == Screen.PICKER && (picking || pickerRetailer != null))
    BackHandler(childScreen || screen == Screen.FAVORITES, goBack)

    Scaffold(
        floatingActionButton = {
            AnimatedVisibility(visible = screen == Screen.CATALOG && !catalogUnavailable && catalogScrolled) {
                SmallFloatingActionButton(
                    onClick = openCatalogTop,
                    modifier = Modifier.semantics { contentDescription = "Наверх" },
                ) {
                    Text("↑", Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge)
                }
            }
        },
        bottomBar = {
            if (screen == Screen.CATALOG || screen == Screen.FAVORITES ||
                (screen == Screen.PICKER && !picking && favorites.isNotEmpty())
            ) {
                NavigationBar {
                    NavigationBarItem(selected = screen != Screen.FAVORITES, onClick = openCatalogTop,
                        icon = { CatalogIcon(filled = screen != Screen.FAVORITES) }, label = { Text("Каталог") })
                    NavigationBarItem(selected = screen == Screen.FAVORITES, onClick = { showFavorites = true },
                        icon = { HeartIcon(filled = screen == Screen.FAVORITES) }, label = { Text("Избранное") })
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbars) },
        topBar = {
            TopAppBar(
                title = {
                    Text(when (screen) {
                        Screen.SETTINGS -> "Настройки"
                        Screen.PICKER -> "Выбор магазина"
                        Screen.PRODUCT -> "О товаре"
                        Screen.FAVORITES -> "Избранные товары"
                        Screen.FAVORITE_STORES -> "Избранные магазины"
                        else -> "SaleScope"
                    })
                },
                navigationIcon = {
                    if (childScreen) TextButton(onClick = goBack) { Text("Назад") }
                    else if (screen == Screen.CATALOG) StoreButton(openPicker)
                },
                actions = {
                    if (screen == Screen.PRODUCT) {
                        StoreButton(openPicker)
                    }
                    if (screen == Screen.CATALOG && catalogStore != null) {
                        val saved = favoriteStores.any {
                            it.retailer == catalogStore.retailer && it.code == catalogStore.code
                        }
                        IconButton(
                            onClick = { model.toggleFavoriteStore(catalogStore) },
                            modifier = Modifier.semantics {
                                contentDescription = if (saved) "Убрать магазин из избранного" else "Добавить магазин в избранное"
                            },
                        ) {
                            HeartIcon(filled = saved)
                        }
                    }
                    if (screen == Screen.CATALOG || screen == Screen.FAVORITES || (screen == Screen.PICKER && !picking)) {
                        IconButton(onClick = { settings = true }) {
                            Icon(painterResource(R.drawable.ic_settings), contentDescription = "Настройки")
                        }
                    }
                },
            )
        },
    ) { padding ->
        AnimatedContent(screen, modifier = Modifier.fillMaxSize().padding(padding), label = "Экраны") { page ->
            when (page) {
                Screen.LOADING -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                Screen.CATALOG -> if (catalogUnavailable) OfflineScreen(openNetworkSettings) else CatalogScreen(
                    state = catalog,
                    categories = categories,
                    retailer = retailer,
                    hideUnavailable = hideUnavailable,
                    onStore = openPicker,
                    onSearch = {
                        if (it.trim() != catalog.query?.term?.trim()) catalogGrid.requestScrollToItem(0)
                        model.search(it)
                    },
                    onSort = {
                        if (it != catalog.query?.sort) catalogGrid.requestScrollToItem(0)
                        model.sort(it)
                    },
                    onCategory = {
                        if (it != catalog.query?.category) catalogGrid.requestScrollToItem(0)
                        model.category(it)
                    },
                    onCategories = model::loadCategories,
                    online = online,
                    onRefresh = model::refresh,
                    onMore = model::loadMore,
                    onProduct = model::openDetail,
                    grid = catalogGrid,
                    favoriteIds = storeFavorites,
                    onFavorite = model::toggleFavorite,
                )
                Screen.FAVORITES -> FavoritesScreen(
                    items = favorites,
                    retailerNames = model.retailers.associate { it.id to it.name },
                    term = favoriteTerm,
                    grid = favoriteGrid,
                    onSearch = { favoriteTerm = it; favoriteGrid.requestScrollToItem(0) },
                    onProduct = model::openFavorite,
                    onFavorite = model::toggleFavorite,
                )
                Screen.PICKER -> StorePicker(
                    state = picker,
                    retailer = pickerRetailer,
                    retailers = model.retailers,
                    onRetailer = model::pickRetailer,
                    onSearch = model::pickerSearch,
                    onCity = model::chooseCity,
                    onReset = model::resetPicker,
                    onLocate = {
                        if (context.canLocate()) model.locating()
                        else permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION))
                    },
                    onMore = model::morePicker,
                    onRetry = model::retryPicker,
                    onStore = chooseStore,
                    onFavoriteStores = { showingFavoriteStores = true },
                )
                Screen.FAVORITE_STORES -> FavoriteStoresScreen(
                    favoriteStores, model.retailers.associate { it.id to it.name }, chooseStore,
                )
                Screen.PRODUCT -> detail?.let { state ->
                    DetailScreen(
                        state,
                        onRetry = model::retryDetail,
                        isFavorite = favorites.any { item ->
                            item.store.retailer == state.store.retailer && item.store.code == state.store.code &&
                                item.product.productId == state.product.productId
                        },
                        onFavorite = { model.toggleFavorite(Favorite(state.store, state.product)) },
                    )
                }
                Screen.SETTINGS -> settingsContent()
            }
        }
    }
}

@Composable
private fun StoreButton(onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            StoreIcon()
            Text("Магазин")
        }
    }
}

private fun ConnectivityManager.hasInternet() =
    getNetworkCapabilities(activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true

private fun ConnectivityManager.internetChanges() = callbackFlow {
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            trySend(Unit)
        }

        override fun onLost(network: Network) {
            trySend(Unit)
        }
    }
    registerDefaultNetworkCallback(callback)
    trySend(Unit)
    awaitClose { unregisterNetworkCallback(callback) }
}.conflate().map { hasInternet() }

private fun Context.canLocate() = listOf(
    Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION,
).any { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }

@SuppressLint("MissingPermission")
private suspend fun currentCoordinates(context: Context): Coordinates? {
    if (!context.canLocate()) return null
    val manager = context.getSystemService(LocationManager::class.java) ?: return null
    val precise = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    for (provider in listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)) {
        if (provider == LocationManager.GPS_PROVIDER && !precise) continue
        if (!manager.isProviderEnabled(provider)) continue
        val location = withTimeoutOrNull(4500) {
            suspendCancellableCoroutine { continuation ->
                val signal = CancellationSignal()
                continuation.invokeOnCancellation { signal.cancel() }
                try {
                    LocationManagerCompat.getCurrentLocation(
                        manager, provider, signal, ContextCompat.getMainExecutor(context),
                    ) { result ->
                        continuation.resume(result?.let { Coordinates(it.latitude, it.longitude) })
                    }
                } catch (_: IllegalArgumentException) {
                    continuation.resume(null)
                } catch (_: SecurityException) {
                    continuation.resume(null)
                }
            }
        }
        if (location != null) return location
    }
    return null
}
