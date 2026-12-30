package net.slongley.salescope.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import net.slongley.salescope.BuildConfig
import net.slongley.salescope.R
import net.slongley.salescope.data.UpdatePreferences
import net.slongley.salescope.domain.ThemeMode
import net.slongley.salescope.update.GITHUB_REPOSITORY
import net.slongley.salescope.update.UpdateStage
import net.slongley.salescope.update.UpdateState

@Composable
internal fun SettingsScreen(
    theme: ThemeMode,
    dynamicColors: Boolean,
    updates: UpdatePreferences,
    state: UpdateState,
    onTheme: (ThemeMode) -> Unit,
    onDynamicColors: (Boolean) -> Unit,
    onAutomaticUpdates: (Boolean) -> Unit,
    onCheck: () -> Unit,
    onShowRelease: () -> Unit,
    hideUnavailable: Boolean,
    onHideUnavailable: (Boolean) -> Unit,
) {
    val links = LocalUriHandler.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 680.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Внешний вид", style = MaterialTheme.typography.titleLarge)
            Column(Modifier.selectableGroup()) {
                ThemeMode.entries.forEach { option ->
                    Row(
                        Modifier.fillMaxWidth().selectable(option == theme, role = Role.RadioButton) { onTheme(option) }
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = option == theme, onClick = null)
                        Text(option.label)
                    }
                }
            }
            SettingSwitch("Динамические цвета", dynamicColors, onDynamicColors)
            if (android.os.Build.VERSION.SDK_INT < 31) Text("Цвета обоев поддерживаются с Android 12.")

            HorizontalDivider()
            Text("Каталог", style = MaterialTheme.typography.titleLarge)
            SettingSwitch("Скрывать товары не в наличии", hideUnavailable, onHideUnavailable)

            HorizontalDivider()
            Text("Обновления", style = MaterialTheme.typography.titleLarge)
            SettingSwitch("Проверять автоматически", updates.automatic, onAutomaticUpdates)
            Text("Последняя успешная проверка · ${updates.lastSuccess?.let(::updateTime) ?: "ещё не выполнялась"}")
            if (state.stage == UpdateStage.CHECKING) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("Проверяем GitHub Releases…")
            }
            state.message?.let { Text(it) }
            Button(onClick = onCheck, enabled = state.stage == UpdateStage.IDLE) { Text("Проверить обновления") }
            if (state.release != null && state.stage == UpdateStage.IDLE) {
                TextButton(onClick = onShowRelease) { Text("Обновление ${state.release.version.core}") }
            }

            HorizontalDivider()
            Text("О приложении", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.salescope_icon), null, Modifier.size(56.dp))
                Column {
                    Text("SaleScope", style = MaterialTheme.typography.titleMedium)
                    Text("Версия ${BuildConfig.VERSION_NAME} · slongley-dev")
                }
            }
            Text("Независимое неофициальное приложение, не связанное с торговыми сетями. Цены, скидки и остатки могут отличаться от магазинных.")
            TextButton(onClick = { links.openUri(GITHUB_REPOSITORY) }) { Text("Репозиторий GitHub") }
            TextButton(onClick = { links.openUri("$GITHUB_REPOSITORY/issues") }) { Text("Сообщить о проблеме · GitHub Issues") }
            TextButton(onClick = { links.openUri("$GITHUB_REPOSITORY/blob/v${BuildConfig.VERSION_NAME}/LICENSE") }) { Text("Лицензия GPL-3.0") }
        }
    }
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
internal fun UpdateDialogs(
    state: UpdateState,
    onDownload: () -> Unit,
    onLater: () -> Unit,
    onSkip: () -> Unit,
    onCancelDownload: () -> Unit,
    onGrant: () -> Unit,
    onDiscard: () -> Unit,
    onDismissFailure: () -> Unit,
) {
    val release = state.release
    when {
        state.stage == UpdateStage.DOWNLOADING -> AlertDialog(
            onDismissRequest = onCancelDownload,
            title = { Text("Загрузка обновления") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    LinearProgressIndicator(progress = { state.progress / 100f }, modifier = Modifier.fillMaxWidth())
                    Text(if (state.progress == 100) "Проверка APK…" else "${state.progress} %")
                }
            },
            confirmButton = { TextButton(onClick = onCancelDownload) { Text("Отмена") } },
        )
        state.stage == UpdateStage.PERMISSION -> AlertDialog(
            onDismissRequest = onDiscard,
            title = { Text("Разрешение на установку") },
            text = { Text("Разрешите установку из этого источника в настройках Android. Затем Android предложит подтвердить установку.") },
            confirmButton = { TextButton(onClick = onGrant) { Text("Открыть настройки") } },
            dismissButton = { TextButton(onClick = onDiscard) { Text("Отмена") } },
        )
        state.showFailure -> AlertDialog(
            onDismissRequest = onDismissFailure,
            title = { Text("Не удалось обновить приложение") },
            text = { Text(state.message.orEmpty()) },
            confirmButton = { TextButton(onClick = onDismissFailure) { Text("Закрыть") } },
        )
        state.showRelease && release != null -> AlertDialog(
            onDismissRequest = onLater,
            title = { Text("Доступна версия ${release.version.core}") },
            text = {
                Text(
                    release.notes.ifBlank { "Описание изменений отсутствует." },
                    Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = { TextButton(onClick = onDownload) { Text("Обновить") } },
            dismissButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = onLater) { Text("Позже") }
                    TextButton(onClick = onSkip) { Text("Пропустить версию") }
                }
            },
        )
    }
}
