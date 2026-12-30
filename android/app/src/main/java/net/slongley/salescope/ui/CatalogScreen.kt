package net.slongley.salescope.ui

import androidx.compose.animation.animateColor
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import net.slongley.salescope.domain.Availability
import net.slongley.salescope.domain.Product
import net.slongley.salescope.domain.Retailer
import net.slongley.salescope.domain.Sort
import net.slongley.salescope.domain.rubles
import net.slongley.salescope.domain.visibleProducts

@Composable
internal fun CatalogScreen(
    state: CatalogState,
    categories: CategoryState,
    retailer: Retailer,
    hideUnavailable: Boolean,
    onStore: () -> Unit,
    onSearch: (String) -> Unit,
    onSort: (Sort) -> Unit,
    onCategory: (String?) -> Unit,
    onCategories: () -> Unit,
    onHideUnavailable: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onMore: () -> Unit,
    onProduct: (Product) -> Unit,
    grid: LazyGridState = rememberLazyGridState(),
    favoriteIds: Set<String> = emptySet(),
    onFavorite: ((Product) -> Unit)? = null,
) {
    val query = state.query
    if (query == null) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier.widthIn(max = 440.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("Скидки в вашем магазине", style = MaterialTheme.typography.displaySmall)
                Text("Выберите магазин, чтобы увидеть его цены и акции.",
                    style = MaterialTheme.typography.bodyLarge)
                Button(onClick = onStore) { Text("Выбрать магазин") }
            }
        }
        return
    }

    val focus = LocalFocusManager.current
    var sortOpen by rememberSaveable { mutableStateOf(false) }
    var categoriesOpen by rememberSaveable { mutableStateOf(false) }
    val products = visibleProducts(state.products, hideUnavailable)
    LaunchedEffect(grid, products.size, state.next, state.loading, state.error, state.fromCache) {
        if (!state.loading && !state.fromCache && state.error == null && state.next != null) {
            snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }.collect { index ->
                if (index >= 1 && products.isNotEmpty() && index >= products.size - 2) onMore()
            }
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(158.dp),
        state = grid,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    modifier = Modifier.semantics { contentDescription = "Сменить магазин" },
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = RoundedCornerShape(26.dp),
                    onClick = onStore,
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(18.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Скидки · ${retailer.name}", style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.SemiBold)
                            Text(query.store.address, style = MaterialTheme.typography.bodyMedium)
                        }
                        Surface(color = MaterialTheme.colorScheme.surface, shape = CircleShape) {
                            Text("›", Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                                .clearAndSetSemantics {}, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
                if (retailer.productSearch) OutlinedTextField(
                    value = query.term,
                    onValueChange = onSearch,
                    label = { Text("Поиск по названию") },
                    shape = RoundedCornerShape(18.dp),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = if (query.term.isNotEmpty()) {
                        { TextButton(onClick = { onSearch("") }) { Text("Очистить") } }
                    } else null,
                )
                val category = categories.items.findCategory(query.category)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (retailer.sorts.isNotEmpty()) Box(Modifier.weight(1f)) {
                        CatalogFilter("Сортировка", query.sort?.label ?: "По умолчанию", Modifier.fillMaxWidth()) {
                            focus.clearFocus()
                            sortOpen = true
                        }
                        DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                            retailer.sorts.forEach { sort ->
                                DropdownMenuItem(
                                    text = { Text(sort.label) },
                                    trailingIcon = if (sort == query.sort) {
                                        { Text("✓", Modifier.semantics { contentDescription = "Выбрано" }) }
                                    } else null,
                                    onClick = { sortOpen = false; onSort(sort) },
                                )
                            }
                        }
                    }
                    if (retailer.categories) CatalogFilter(
                        "Категория",
                        category?.name ?: if (query.category == null) "Все категории" else "Выбрана категория",
                        Modifier.weight(1f),
                        active = query.category != null,
                    ) {
                        focus.clearFocus()
                        categoriesOpen = true
                        onCategories()
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (query.category != null) {
                        FilterChip(selected = true, onClick = { onCategory(null) },
                            label = { Text("Сбросить категорию") })
                    }
                    FilterChip(selected = hideUnavailable, onClick = { onHideUnavailable(!hideUnavailable) },
                        label = { Text("Скрыть отсутствующие") })
                }
                if (state.updatedAt != null) {
                    val total = state.total
                    val text = when {
                        hideUnavailable -> buildString {
                            append("В наличии или без данных: ${products.size} из загруженных ${state.products.size}")
                            if (total != null) append(" · найдено API: $total")
                        }
                        total != null -> "Найдено: $total"
                        else -> "Загружено: ${products.size}"
                    }
                    Text(text, style = MaterialTheme.typography.bodyMedium)
                }
                state.updatedAt?.let { time ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${if (state.fromCache) "Кэш от" else "Обновлено"} ${updateTime(time)}",
                            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = onRefresh, enabled = !state.loading) { Text("Обновить") }
                    }
                }
            }
        }

        if (state.loading && state.updatedAt == null) {
            items(6) { Skeleton() }
        }
        items(products, key = Product::listingId) { product ->
            ProductCard(
                product, Modifier.animateItem(),
                isFavorite = product.productId in favoriteIds,
                onFavorite = onFavorite?.let { toggle -> { toggle(product) } },
                onClick = { onProduct(product) },
            )
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            when {
                state.error != null -> MessagePanel(state.error, "Повторить") {
                    if (state.next != null && !state.fromCache) onMore()
                    else onRefresh()
                }
                state.loading && state.updatedAt != null -> ProgressRow()
                state.loading -> Unit
                products.isEmpty() && state.updatedAt != null -> MessagePanel(
                    if (state.next != null || hideUnavailable && state.products.isNotEmpty()) {
                        "Среди загруженных нет подходящих товаров"
                    } else "По этому запросу скидок нет",
                    if (state.next != null && !state.fromCache) "Загрузить ещё" else null,
                    onMore,
                )
                products.isNotEmpty() && state.next != null && !state.fromCache ->
                    TextButton(onClick = onMore) { Text("Загрузить ещё") }
            }
        }
    }

    if (categoriesOpen) {
        CategorySheet(categories, query.category, onClose = { categoriesOpen = false },
            onRetry = onCategories, onSelect = { categoriesOpen = false; onCategory(it) })
    }
}

@Composable
private fun CatalogFilter(title: String, value: String, modifier: Modifier, active: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = if (active) colors.secondaryContainer else colors.surfaceContainerHigh,
        contentColor = if (active) colors.onSecondaryContainer else colors.onSurface,
        onClick = onClick,
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.labelMedium)
                Text(value, style = MaterialTheme.typography.titleSmall, minLines = 2,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text("▾", Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
internal fun ProductCard(
    product: Product,
    modifier: Modifier,
    isFavorite: Boolean = false,
    onFavorite: (() -> Unit)? = null,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Box(Modifier.fillMaxWidth().padding(6.dp)) {
            ProductImage(product.images.firstOrNull(),
                Modifier.fillMaxWidth().aspectRatio(1.14f).clip(RoundedCornerShape(18.dp)))
            if (onFavorite != null) {
                Surface(
                    modifier = Modifier.align(Alignment.TopEnd).padding(5.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    FavoriteButton(isFavorite, onFavorite)
                }
            }
        }
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PriceLine(product)
            Text(product.name, style = MaterialTheme.typography.titleSmall)
            AvailabilityAndBadges(product, product.badges)
            subtitle?.let {
                Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun FavoriteButton(active: Boolean, onClick: () -> Unit) {
    val label = if (active) "Убрать из избранного" else "В избранное"
    IconButton(onClick = onClick, modifier = Modifier.semantics {
        contentDescription = label
        selected = active
    }) {
        HeartIcon(filled = active, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
internal fun PriceLine(product: Product) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(product.price?.let(::rubles) ?: "Цена неизвестна",
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        val discount = product.discount
        if (discount?.oldPrice != null || discount?.percent != null) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                discount.oldPrice?.let {
                    Text(rubles(it), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, textDecoration = TextDecoration.LineThrough,
                        modifier = Modifier.weight(1f, fill = false))
                }
                discount.percent?.let {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        shape = CircleShape,
                    ) {
                        Text("−$it%", Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
internal fun AvailabilityAndBadges(product: Product, badges: List<String>) {
    (badges + listOfNotNull(product.discount?.condition)).distinct().forEach { Text(it, color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelMedium) }
    val availability = when (product.availability) {
        Availability.AVAILABLE -> "В наличии"
        Availability.UNAVAILABLE -> "Нет в наличии"
        Availability.UNKNOWN -> "Наличие неизвестно"
    }
    Text(availability, color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun ProductImage(url: String?, modifier: Modifier) {
    var loaded by androidx.compose.runtime.remember(url) { mutableStateOf(false) }
    var failed by androidx.compose.runtime.remember(url) { mutableStateOf(false) }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        if (!loaded) Text(if (url == null || failed) "Нет фото" else "Загрузка фото",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (url != null) AsyncImage(
            model = ImageRequest.Builder(LocalContext.current).data(url).crossfade(true).build(),
            contentDescription = "Фотография товара",
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
            onSuccess = { loaded = true },
            onError = { failed = true },
        )
    }
}

@Composable
private fun Skeleton() {
    val transition = rememberInfiniteTransition(label = "Загрузка")
    val color by transition.animateColor(
        MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.colorScheme.surfaceContainerHighest,
        infiniteRepeatable(tween(720), RepeatMode.Reverse), label = "Цвет",
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.14f).background(color, RoundedCornerShape(18.dp)))
        Box(Modifier.fillMaxWidth(.65f).height(18.dp).background(color, RoundedCornerShape(6.dp)))
        Box(Modifier.fillMaxWidth(.88f).height(14.dp).background(color, RoundedCornerShape(6.dp)))
    }
}

@Composable
internal fun ProgressRow() {
    Box(Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

@Composable
internal fun MessagePanel(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            if (action != null) TextButton(onClick = onAction) { Text(action) }
        }
    }
}

internal fun updateTime(milliseconds: Long): String =
    DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
        .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(milliseconds))

internal val Sort.label: String
    get() = when (this) {
        Sort.DISCOUNT_DESC -> "Сначала большие скидки"
        Sort.DISCOUNT_ASC -> "Сначала небольшие скидки"
        Sort.PRICE_ASC -> "Сначала дешевле"
        Sort.PRICE_DESC -> "Сначала дороже"
    }
