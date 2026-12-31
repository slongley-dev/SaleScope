package net.slongley.salescope.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import net.slongley.salescope.R
import net.slongley.salescope.domain.Category

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CategorySheet(
    state: CategoryState,
    selected: String?,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    onSelect: (String?) -> Unit,
) {
    var path by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val parent = state.items.findCategory(path.lastOrNull())
    val categories = parent?.children ?: state.items
    val rootGrid = rememberLazyGridState()
    val childGrid = rememberLazyGridState()

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(124.dp),
            state = if (parent == null) rootGrid else childGrid,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (parent != null) {
                        TextButton(onClick = { path = path.dropLast(1) }) { Text("‹ Категории") }
                    }
                    Text(parent?.name ?: "Категории товаров", style = MaterialTheme.typography.headlineSmall)
                    if (parent?.selectable != false) FilledTonalButton(onClick = { onSelect(parent?.id) }) {
                        Text(if (parent != null) "Все товары раздела" else "Все категории")
                    }
                }
            }
            items(categories, key = Category::id) { category ->
                CategoryTile(
                    category = category,
                    active = category.id == selected || category.children.findCategory(selected) != null,
                    hasSections = category.children.isNotEmpty(),
                ) {
                    if (category.children.isNotEmpty()) {
                        childGrid.requestScrollToItem(0)
                        path = path + category.id
                    } else onSelect(category.id)
                }
            }
            if (state.loading) item(span = { GridItemSpan(maxLineSpan) }) { ProgressRow() }
            if (state.error != null) item(span = { GridItemSpan(maxLineSpan) }) {
                MessagePanel(state.error, "Повторить", onRetry)
            }
            if (!state.loading && state.error == null && state.items.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    MessagePanel("У магазина нет доступных категорий")
                }
            }
        }
    }
}

@Composable
private fun CategoryTile(category: Category, active: Boolean, hasSections: Boolean, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().semantics { selected = active },
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = if (active) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Box(Modifier.fillMaxWidth().padding(6.dp)) {
            CategoryImage(category, Modifier.fillMaxWidth().aspectRatio(1.32f))
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 10.dp, top = 3.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(category.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            if (hasSections) Text("›", Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
private fun CategoryImage(category: Category, modifier: Modifier) {
    val context = LocalContext.current
    val url = category.imageUrl
    var loaded by remember(url) { mutableStateOf(false) }
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(14.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (!loaded) Icon(
                painter = painterResource(R.drawable.ic_category_placeholder),
                contentDescription = null,
                modifier = Modifier.size(32.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (url != null) {
                val request = remember(context, url) { ImageRequest.Builder(context).data(url).crossfade(true).build() }
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize().padding(5.dp),
                    contentScale = ContentScale.Fit,
                    onSuccess = { loaded = true },
                )
            }
        }
    }
}

internal fun List<Category>.findCategory(id: String?): Category? =
    id?.let { target ->
        firstNotNullOfOrNull { category ->
            if (category.id == target) category else category.children.findCategory(target)
        }
    }
