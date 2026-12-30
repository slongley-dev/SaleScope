package net.slongley.salescope.update

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.slongley.salescope.BuildConfig
import net.slongley.salescope.data.SettingsRepository
import net.slongley.salescope.data.UpdatePreferences

internal enum class UpdateStage { IDLE, CHECKING, DOWNLOADING, READY, PERMISSION, INSTALLING }

internal data class UpdateState(
    val stage: UpdateStage = UpdateStage.IDLE,
    val release: UpdateRelease? = null,
    val showRelease: Boolean = false,
    val progress: Int = 0,
    val message: String? = null,
    val showFailure: Boolean = false,
)

internal class UpdateViewModel(
    private val settings: SettingsRepository,
    private val github: GitHubUpdates,
    private val installer: AndroidUpdateInstaller,
) : ViewModel() {
    private val _state = MutableStateFlow(UpdateState())
    val state = _state.asStateFlow()
    val preferences = settings.settings.map { it.updates }
        .stateIn(viewModelScope, SharingStarted.Eagerly, UpdatePreferences())
    private var downloadJob: Job? = null
    private var checkJob: Job? = null
    private val cacheCleanup = viewModelScope.launch(Dispatchers.IO) { installer.clear() }

    init {
        viewModelScope.launch {
            cacheCleanup.join()
            check(automatic = true)
        }
    }

    fun check(automatic: Boolean = false) {
        if (checkJob?.isActive == true || _state.value.stage != UpdateStage.IDLE) return
        if (!automatic) _state.update { it.copy(stage = UpdateStage.CHECKING, showRelease = false, message = null) }
        checkJob = viewModelScope.launch {
            try {
                if (!settings.markUpdateAttempt(System.currentTimeMillis(), automatic)) return@launch
                _state.update { it.copy(stage = UpdateStage.CHECKING, showRelease = false, message = null) }
                val installed = SemVer.parse(BuildConfig.VERSION_NAME) ?: throw UpdateFailure("Версия сборки не соответствует SemVer.")
                when (val result = github.latest(installed)) {
                    is ReleaseCheck.Available -> {
                        settings.markUpdateSuccess(System.currentTimeMillis())
                        val skipped = automatic && settings.settings.first().updates.skippedVersion == result.release.version.core
                        val version = result.release.version.core
                        _state.value = UpdateState(
                            release = result.release.takeUnless { skipped },
                            showRelease = !skipped,
                            message = if (skipped) "Версия $version пропущена." else "Доступно обновление $version.",
                        )
                    }
                    ReleaseCheck.Current -> completeCheck("Установлена актуальная версия.")
                    ReleaseCheck.NoRelease -> {
                        _state.value = UpdateState(message = "Публичных релизов GitHub пока нет или репозиторий недоступен.")
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: IOException) {
                _state.update { it.copy(stage = UpdateStage.IDLE, message = updateMessage(error)) }
            }
        }
    }

    private suspend fun completeCheck(message: String) {
        settings.markUpdateSuccess(System.currentTimeMillis())
        _state.value = UpdateState(message = message)
    }

    fun setAutomatic(enabled: Boolean) = save { settings.setAutomaticUpdates(enabled) }
    fun later() { _state.update { it.copy(showRelease = false) } }
    fun showRelease() {
        _state.update { it.copy(showRelease = it.release != null && it.stage == UpdateStage.IDLE) }
    }

    fun skip() {
        val version = _state.value.release?.version?.core ?: return
        later()
        save {
            settings.skipUpdate(version)
            _state.value = UpdateState(message = "Версия $version пропущена.")
        }
    }

    private fun save(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (_: IOException) {
                _state.update { it.copy(message = "Не удалось сохранить настройку обновлений.") }
            }
        }
    }

    fun download() {
        val release = _state.value.release ?: return
        if (_state.value.stage != UpdateStage.IDLE || downloadJob?.isActive == true) return
        _state.update { it.copy(stage = UpdateStage.DOWNLOADING, showRelease = false, progress = 0, message = null, showFailure = false) }
        downloadJob = viewModelScope.launch {
            try {
                cacheCleanup.join()
                val file = withContext(Dispatchers.IO) { installer.prepare() }
                github.download(release, file) { fraction ->
                    _state.update { it.copy(progress = (fraction * 100).toInt()) }
                }
                withContext(Dispatchers.IO) { installer.verify(file, release) }
                _state.update { it.copy(stage = UpdateStage.READY) }
            } catch (error: CancellationException) {
                _state.update { it.copy(stage = UpdateStage.IDLE, message = "Загрузка отменена.") }
                throw error
            } catch (error: IOException) {
                _state.update { it.copy(stage = UpdateStage.IDLE, message = updateMessage(error), showFailure = true) }
            } catch (_: SecurityException) {
                _state.update { it.copy(stage = UpdateStage.IDLE, message = "Android не смог проверить APK.", showFailure = true) }
            } finally {
                if (_state.value.stage == UpdateStage.IDLE) installer.clear()
            }
        }
    }

    fun cancelDownload() { downloadJob?.cancel() }
    fun dismissFailure() { _state.update { it.copy(showFailure = false) } }

    fun requestInstall(launch: (Intent) -> Unit) {
        if (_state.value.stage != UpdateStage.READY && _state.value.stage != UpdateStage.PERMISSION) return
        try {
            if (!installer.isAllowed()) {
                _state.update { it.copy(stage = UpdateStage.PERMISSION) }
                return
            }
            val intent = installer.installIntent()
            _state.update { it.copy(stage = UpdateStage.INSTALLING) }
            launch(intent)
        } catch (_: ActivityNotFoundException) {
            finishInstall("Системный установщик Android недоступен.", showFailure = true)
        } catch (_: SecurityException) {
            finishInstall("Android заблокировал запуск установки.", showFailure = true)
        } catch (error: IOException) {
            finishInstall(updateMessage(error), showFailure = true)
        }
    }

    fun openPermission(launch: (Intent) -> Unit) {
        try {
            launch(installer.permissionIntent())
        } catch (_: ActivityNotFoundException) {
            finishInstall("Настройка разрешения установки недоступна на этом устройстве.", showFailure = true)
        } catch (_: SecurityException) {
            finishInstall("Политика устройства не разрешает менять настройку установки.", showFailure = true)
        }
    }

    fun finishInstall(message: String, showFailure: Boolean = false) {
        installer.clear()
        _state.update { it.copy(stage = UpdateStage.IDLE, message = message, showFailure = showFailure) }
    }
}

private fun updateMessage(error: IOException): String =
    if (error is UpdateFailure) error.message.orEmpty()
    else "Не удалось получить или сохранить обновление. Проверьте подключение и свободное место."
