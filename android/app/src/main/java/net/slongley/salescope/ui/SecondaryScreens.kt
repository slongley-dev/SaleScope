package net.slongley.salescope.ui

import android.location.Location
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import net.slongley.salescope.R
import net.slongley.salescope.domain.City
import net.slongley.salescope.domain.Coordinates
import net.slongley.salescope.domain.Favorite
import net.slongley.salescope.domain.Retailer
import net.slongley.salescope.domain.RetailerId
import net.slongley.salescope.domain.Store
import kotlin.math.roundToInt

@Composable
internal fun OfflineScreen(onNetworkSettings: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 360.dp).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Box(Modifier.size(80.dp), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_wifi_off), null, Modifier.size(36.dp))
                }
            }
            Text(
                "Нет интернета",
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            Text(
                "Подключитесь к Wi‑Fi или включите мобильный интернет.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Button(onClick = onNetworkSettings) { Text("Настройки сети") }
        }
    }
}

@Composable
internal fun StorePicker(
    state: PickerState,
    retailer: Retailer?,
    retailers: List<Retailer>,
    onRetailer: (RetailerId) -> Unit = {},
    onSearch: (String) -> Unit,
    onCity: (City) -> Unit,
    onReset: () -> Unit,
    onLocate: () -> Unit,
    onMore: () -> Unit,
    onRetry: () -> Unit,
    onStore: (Store) -> Unit,
    onFavoriteStores: () -> Unit,
) {
    val showNearby = state.nearby != null || state.rememberedNearby.isNotEmpty()
    val stores = remember(state.nearby, state.stores) {
        state.stores.map { it to distance(state.nearby, it.coordinates) }
            .let { rows -> if (state.nearby == null) rows else rows.sortedBy { it.second ?: Float.MAX_VALUE } }
    }
    NarrowPage {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Торговая сеть", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        retailers.forEach { option ->
                            FilterChip(
                                selected = option.id == retailer?.id,
                                onClick = { onRetailer(option.id) },
                                label = { Text(option.name) },
                            )
                        }
                    }
                    OutlinedButton(onClick = onFavoriteStores, modifier = Modifier.fillMaxWidth()) {
                        Text("Избранные магазины")
                    }
                    if (retailer == null) return@Column
                    if (retailer.storeSearch) {
                        FilledTonalButton(onClick = onReset, modifier = Modifier.fillMaxWidth()) {
                            Text(if (retailer.citySearch) "Поиск по городу" else "Поиск по адресу")
                        }
                    }
                    if (retailer.nearbySearch) {
                        FilledTonalButton(
                            onClick = onLocate, enabled = !state.locating, modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (state.locating) "Определяем геопозицию…" else "Поиск по геолокации")
                        }
                    }
                    when {
                        state.city != null -> {
                            Text(state.city.name.ifBlank { "Магазины в вашем городе" },
                                style = MaterialTheme.typography.headlineSmall)
                            state.city.region?.let { Text(it) }
                        }
                        showNearby -> {
                            Text(if (state.nearby != null) "Магазины рядом" else "Недавние магазины рядом",
                                style = MaterialTheme.typography.headlineSmall)
                        }
                    }
                    if (retailer.storeSearch && (state.manual || state.city != null || showNearby)) OutlinedTextField(
                        value = state.term,
                        onValueChange = onSearch,
                        label = { Text(if (state.city != null || showNearby || !retailer.citySearch) "Улица или адрес" else "Название города") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        trailingIcon = if (state.term.isNotEmpty()) {
                            { TextButton(onClick = { onSearch("") }) { Text("Очистить") } }
                        } else null,
                    )
                }
            }
            if (state.locating || state.loading) item {
                ProgressRow(Modifier.semantics {
                    contentDescription = if (state.locating) "Определяем геопозицию" else "Ищем города и магазины"
                })
            }
            items(state.cities, key = City::id) { city ->
                PickerCard(city.name, city.region) { onCity(city) }
            }
            items(stores, key = { it.first.code }) { (store, meters) ->
                val summary = listOfNotNull(store.formatLabel, meters?.let(::distanceLabel)).joinToString(" · ")
                PickerCard(store.address, summary) { onStore(store) }
            }
            item {
                when {
                    state.locating || state.loading -> Unit
                    state.error != null -> MessagePanel(
                        state.error,
                        if (state.searched && state.rememberedNearby.isEmpty()) "Повторить" else null,
                        if (state.next != null) onMore else onRetry,
                    )
                    state.next != null -> Button(onClick = onMore) { Text("Показать ещё") }
                    state.searched && state.cities.isEmpty() && state.stores.isEmpty() -> MessagePanel(
                        if (state.city != null || showNearby || retailer?.citySearch != true) "Магазины не найдены" else "Города не найдены",
                    )
                }
            }
        }
    }
}

@Composable
internal fun FavoriteStoresScreen(
    stores: List<Store>,
    retailerNames: Map<RetailerId, String>,
    onStore: (Store) -> Unit,
) {
    NarrowPage {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (stores.isEmpty()) item { MessagePanel("Нет избранных магазинов") }
            items(stores) { store ->
                PickerCard(store.address, retailerNames[store.retailer]) { onStore(store) }
            }
        }
    }
}

@Composable
private fun PickerCard(title: String, subtitle: String?, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

internal fun distance(from: Coordinates?, to: Coordinates?): Float? {
    if (from == null || to == null) return null
    val result = FloatArray(1)
    Location.distanceBetween(from.latitude, from.longitude, to.latitude, to.longitude, result)
    return result[0]
}

private fun distanceLabel(meters: Float): String = if (meters < 1000) "${meters.roundToInt()} м"
    else String.format(Locale.forLanguageTag("ru-RU"), "%.1f км", meters / 1000)

@Composable
internal fun DetailScreen(
    state: DetailState,
    onRetry: () -> Unit,
    isFavorite: Boolean = false,
    onFavorite: (() -> Unit)? = null,
) {
    val product = state.product
    val details = state.data?.value
    val pictures = details?.images?.takeIf(List<String>::isNotEmpty) ?: product.images
    val promotionEnd = (details?.endDate ?: product.discount?.endDate)?.let(::promotionDate)
    NarrowPage {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                val imageModifier = Modifier.fillMaxWidth().heightIn(max = 400.dp).aspectRatio(1.3f)
                if (pictures.size > 1) {
                    val pager = rememberPagerState { pictures.size }
                    HorizontalPager(state = pager, pageSpacing = 10.dp) { index ->
                        ProductImage(pictures.getOrNull(index), imageModifier)
                    }
                    Text("Фото ${pager.currentPage + 1} из ${pictures.size}", Modifier.padding(top = 8.dp),
                        style = MaterialTheme.typography.bodySmall)
                } else {
                    ProductImage(pictures.firstOrNull(), imageModifier)
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(product.name, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                        if (onFavorite != null) FavoriteButton(isFavorite, onFavorite)
                    }
                    PriceLine(product)
                    AvailabilityAndBadges(product, (product.badges + details?.badges.orEmpty()).distinct())
                    promotionEnd?.let { Text("Акция до $it") }
                }
            }
            if (state.loading) item { ProgressRow() }
            if (state.error != null) item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MessagePanel(state.error, "Повторить", onRetry)
                    state.data?.let { Text("Подробности из кэша от ${updateTime(it.updatedAt)}") }
                }
            }
            items(details?.sections.orEmpty()) { section ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(section.name, style = MaterialTheme.typography.titleMedium)
                        section.value?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                        section.parameters.forEach { parameter ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(parameter.name.orEmpty(), Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(parameter.value.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun promotionDate(raw: String): String? =
    runCatching { updateTime(Instant.parse(raw).toEpochMilli()) }.getOrNull()
        ?: runCatching { LocalDate.parse(raw).format(DateTimeFormatter.ofPattern("dd.MM.yyyy")) }.getOrNull()

@Composable
internal fun FavoritesScreen(
    items: List<Favorite>,
    retailerNames: Map<RetailerId, String>,
    term: String,
    grid: LazyGridState,
    onSearch: (String) -> Unit,
    onProduct: (Favorite) -> Unit,
    onFavorite: (Favorite) -> Unit,
) {
    val visible = remember(items, term) {
        items.filter { it.product.name.contains(term.trim(), ignoreCase = true) }
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(158.dp),
        state = grid,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            OutlinedTextField(
                value = term,
                onValueChange = onSearch,
                label = { Text("Поиск по избранному") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                trailingIcon = if (term.isNotEmpty()) {
                    { TextButton(onClick = { onSearch("") }) { Text("Очистить") } }
                } else null,
            )
        }
        if (visible.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                MessagePanel(if (items.isEmpty()) "Сохраните товары сердечком в каталоге или карточке"
                    else "В избранном ничего не найдено")
            }
        } else {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text("Цены и наличие на момент сохранения", style = MaterialTheme.typography.bodySmall)
            }
        }
        items(visible, key = {
            val retailer = it.store.retailer.value
            val store = it.store.code
            "${retailer.length}:$retailer${store.length}:$store${it.product.productId}"
        }) { item ->
            ProductCard(
                product = item.product,
                modifier = Modifier.animateItem(),
                isFavorite = true,
                onFavorite = { onFavorite(item) },
                subtitle = listOfNotNull(retailerNames[item.store.retailer], item.store.address).joinToString(" · "),
                onClick = { onProduct(item) },
            )
        }
    }
}

@Composable
private fun NarrowPage(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 680.dp).fillMaxWidth()) { content() }
    }
}
