package net.slongley.salescope.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.slongley.salescope.data.provider.magnit.MAGNIT
import net.slongley.salescope.domain.RetailerId
import net.slongley.salescope.domain.City
import net.slongley.salescope.domain.Store
import net.slongley.salescope.domain.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StorePickerSettingsTest {
    @get:Rule val folder = TemporaryFolder()
    @Test fun favoriteStoresSurviveReopenAndAreDistinguishedByRetailer() = runBlocking {
        val file = File(folder.root, "favorite-stores.preferences_pb")
        val magnit = Store("same-code", null, "Первый адрес", null, retailer = MAGNIT)
        val other = magnit.copy(address = "Второй адрес", retailer = RetailerId("alternate"))
        usingSettings(file) { settings ->
            settings.toggleFavoriteStore(magnit)
            settings.toggleFavoriteStore(other)
            settings.select(other, activate = true)
        }
        usingSettings(file) { settings ->
            val saved = settings.settings.first()
            assertEquals(other.retailer, saved.retailer)
            assertEquals(other, saved.store)
            assertEquals(listOf(magnit, other), saved.favoriteStores)
            settings.toggleFavoriteStore(magnit.copy(address = "Новый адрес"))
            assertEquals(listOf(other), settings.settings.first().favoriteStores)
        }
    }

    @Test fun rememberedCityAndNearbyListSurviveReopeningSettings() = runBlocking {
        val file = File(folder.root, "picker.preferences_pb")
        val city = City("city", "Октябрьский", "Республика Башкортостан")
        val store = Store("021711", city.id, "ул. Социалистическая, 10", "1", retailer = MAGNIT)
        try {
            for (selection in listOf(SavedPicker(city = city), SavedPicker(nearbyStores = listOf(store)))) {
                usingSettings(file) { settings ->
                    settings.select(store)
                    settings.rememberPicker(MAGNIT, selection)
                }
                usingSettings(file) { settings ->
                    val saved = settings.settings.first()
                    assertEquals(selection, saved.picker)
                    assertEquals(store, saved.store)
                }
            }
        } finally {
            file.delete()
        }
        Unit
    }

    @Test fun legacySelectionAndSeparateRetailerSettingsSurviveRestart() = runBlocking {
        val file = File(folder.root, "legacy.preferences_pb")
        val alternate = RetailerId("alternate")
        val store = Store("021711", null, "Другой адрес", null, retailer = alternate)
        val picker = SavedPicker(nearbyStores = listOf(store))
        val seedJob = SupervisorJob()
        val scope = CoroutineScope(seedJob + Dispatchers.IO)
        try {
            val preferences = PreferenceDataStoreFactory.create(scope = scope) { file }
            preferences.edit {
                it[stringPreferencesKey("store")] =
                    """{"code":"021711","cityId":"city","address":"Старый адрес","type":"1"}"""
                it[stringPreferencesKey("store_picker")] =
                    """{"city":{"cityFiasId":"city","city":"Старый город"}}"""
                it[stringPreferencesKey("theme")] = "DARK"
            }
        } finally {
            seedJob.cancelAndJoin()
        }
        usingSettings(file) { settings ->
            assertEquals(MAGNIT, settings.settings.first().store?.retailer)
            assertEquals("Старый город", settings.settings.first().picker.city?.name)
            settings.activate(alternate)
            assertEquals(null, settings.settings.first().store)
            assertEquals(SavedPicker(), settings.settings.first().picker)
            settings.select(store)
            settings.rememberPicker(alternate, picker)
        }
        usingSettings(file) { settings ->
            val saved = settings.settings.first()
            assertEquals(alternate, saved.retailer)
            assertEquals(store, saved.store)
            assertEquals(picker, saved.picker)
            assertEquals(ThemeMode.DARK, saved.theme)
            settings.activate(MAGNIT)
            assertEquals("Старый адрес", settings.settings.first().store?.address)
            assertEquals("Старый город", settings.settings.first().picker.city?.name)
        }
    }

    @Test fun appearanceCatalogAndUpdateSettingsSurviveReopen() = runBlocking {
        val file = File(folder.root, "updates.preferences_pb")
        val today = 1_767_000_000_000L
        val day = 86_400_000L
        usingSettings(file) { settings ->
            assertFalse(settings.settings.first().hideUnavailable)
            assertTrue(settings.markUpdateAttempt(today, automatic = true))
            settings.markUpdateSuccess(today + 500)
            settings.skipUpdate("0.2.0")
            settings.setDynamicColors(false)
            settings.setTheme(ThemeMode.LIGHT)
            settings.setHideUnavailable(true)
        }
        usingSettings(file) { settings ->
            val saved = settings.settings.first()
            assertFalse(saved.dynamicColors)
            assertTrue(saved.hideUnavailable)
            assertEquals(ThemeMode.LIGHT, saved.theme)
            assertTrue(saved.updates.automatic)
            assertEquals(today + 500, saved.updates.lastSuccess)
            assertEquals("0.2.0", saved.updates.skippedVersion)
            assertFalse(settings.markUpdateAttempt(today + day - 1, automatic = true))
            assertTrue(settings.markUpdateAttempt(today + day, automatic = true))
            settings.setAutomaticUpdates(false)
        }
        usingSettings(file) { settings ->
            assertFalse(settings.settings.first().updates.automatic)
            assertFalse(settings.markUpdateAttempt(today + 2 * day, automatic = true))
            assertTrue(settings.markUpdateAttempt(today + day, automatic = false))
            assertEquals(today + 500, settings.settings.first().updates.lastSuccess)
        }
    }

    private suspend fun usingSettings(file: File, block: suspend (SettingsRepository) -> Unit) {
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        try {
            block(SettingsRepository(PreferenceDataStoreFactory.create(scope = scope) { file }))
        } finally {
            job.cancelAndJoin()
        }
    }
}
