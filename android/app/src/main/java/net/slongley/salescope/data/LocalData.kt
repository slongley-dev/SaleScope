package net.slongley.salescope.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import net.slongley.salescope.data.provider.magnit.MAGNIT
import net.slongley.salescope.data.provider.magnit.magnitFormat
import net.slongley.salescope.domain.Coordinates
import net.slongley.salescope.domain.RetailerId
import net.slongley.salescope.domain.City
import net.slongley.salescope.domain.Store
import net.slongley.salescope.domain.ThemeMode

@Entity(primaryKeys = ["cacheKey", "position"])
internal data class CacheRow(
    val cacheKey: String,
    val position: Int,
    val json: String,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "''") val snapshot: String = "",
)

@Dao
internal abstract class CacheDao {
    @Query("SELECT * FROM CacheRow WHERE cacheKey = :key ORDER BY position")
    abstract suspend fun read(key: String): List<CacheRow>

    @Query("DELETE FROM CacheRow WHERE cacheKey = :key")
    abstract suspend fun clear(key: String)

    @Upsert
    abstract suspend fun put(row: CacheRow)

    @Query("""
        INSERT OR REPLACE INTO CacheRow (cacheKey, position, json, updatedAt, snapshot)
        SELECT :key, :position, :json, :updatedAt, :snapshot
        WHERE EXISTS (
            SELECT 1 FROM CacheRow WHERE cacheKey = :key AND position = 0 AND snapshot = :snapshot
        )
    """)
    abstract suspend fun append(key: String, position: Int, json: String, updatedAt: Long, snapshot: String)

    @Transaction
    open suspend fun replace(row: CacheRow) {
        clear(row.cacheKey)
        put(row)
    }
}

@Entity(primaryKeys = ["retailer", "storeCode", "productId"])
internal data class FavoriteRow(
    val retailer: String,
    val storeCode: String,
    val productId: String,
    val json: String,
    val savedAt: Long,
)

@Dao
internal abstract class FavoriteDao {
    @Query("SELECT * FROM FavoriteRow ORDER BY savedAt DESC, retailer, storeCode, productId")
    abstract fun observe(): Flow<List<FavoriteRow>>

    @Query("DELETE FROM FavoriteRow WHERE retailer = :retailer AND storeCode = :storeCode AND productId = :productId")
    abstract suspend fun delete(retailer: String, storeCode: String, productId: String): Int

    @Upsert
    abstract suspend fun put(row: FavoriteRow)

    @Transaction
    open suspend fun toggle(row: FavoriteRow) {
        if (delete(row.retailer, row.storeCode, row.productId) == 0) put(row)
    }
}

@Database(
    entities = [CacheRow::class, FavoriteRow::class],
    version = 3,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
internal abstract class SaleDatabase : RoomDatabase() {
    abstract fun cache(): CacheDao
    abstract fun favorites(): FavoriteDao
}

internal val migrateRetailers = object : Migration(2, 3) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE CacheRow ADD COLUMN snapshot TEXT NOT NULL DEFAULT ''")
        connection.execSQL("DELETE FROM CacheRow")
        connection.execSQL("""
            CREATE TABLE NewFavoriteRow (
                retailer TEXT NOT NULL, storeCode TEXT NOT NULL, productId TEXT NOT NULL,
                json TEXT NOT NULL, savedAt INTEGER NOT NULL, PRIMARY KEY (retailer, storeCode, productId)
            )
        """.trimIndent())
        connection.execSQL("""
            INSERT INTO NewFavoriteRow (retailer, storeCode, productId, json, savedAt)
            SELECT 'magnit', storeCode, productId, json, savedAt FROM FavoriteRow
        """.trimIndent())
        connection.execSQL("DROP TABLE FavoriteRow")
        connection.execSQL("ALTER TABLE NewFavoriteRow RENAME TO FavoriteRow")
    }
}

private val Context.settingsStore by preferencesDataStore("settings")

@Serializable
internal data class SavedPicker(
    val city: City? = null,
    val nearbyStores: List<Store> = emptyList(),
)

@Serializable
internal data class LegacyStore(
    val code: String,
    val cityId: String,
    val address: String,
    val type: String,
    val coordinates: Coordinates? = null,
) {
    fun toStore() = Store(code, cityId, address, type, coordinates, MAGNIT, magnitFormat(type))
}

@Serializable
private data class LegacyCity(val cityFiasId: String, val city: String, val region: String? = null) {
    fun toCity() = City(cityFiasId, city, region)
}

@Serializable
private data class LegacyPicker(val city: LegacyCity? = null, val nearbyStores: List<LegacyStore> = emptyList()) {
    fun toPicker() = SavedPicker(city?.toCity(), nearbyStores.map(LegacyStore::toStore))
}

internal data class UpdatePreferences(
    val automatic: Boolean = true,
    val lastAttempt: Long? = null,
    val lastSuccess: Long? = null,
    val skippedVersion: String? = null,
)

internal data class Settings(
    val retailer: RetailerId,
    val store: Store? = null,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val picker: SavedPicker = SavedPicker(),
    val dynamicColors: Boolean = true,
    val updates: UpdatePreferences = UpdatePreferences(),
    val hideUnavailable: Boolean = false,
    val favoriteStores: List<Store> = emptyList(),
)

internal class SettingsRepository(private val data: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.settingsStore)

    private val activeKey = stringPreferencesKey("retailer")
    private val themeKey = stringPreferencesKey("theme")
    private val dynamicColorsKey = booleanPreferencesKey("dynamic_colors")
    private val hideUnavailableKey = booleanPreferencesKey("hide_unavailable")
    private val automaticUpdatesKey = booleanPreferencesKey("update_automatic")
    private val updateAttemptKey = longPreferencesKey("update_attempt")
    private val updateSuccessKey = longPreferencesKey("update_success")
    private val skippedVersionKey = stringPreferencesKey("update_skipped_version")
    private val oldStoreKey = stringPreferencesKey("store")
    private val oldPickerKey = stringPreferencesKey("store_picker")
    private val favoriteStoresKey = stringPreferencesKey("favorite_stores")
    private fun storeKey(retailer: RetailerId) = stringPreferencesKey("store:${retailer.value}")
    private fun pickerKey(retailer: RetailerId) = stringPreferencesKey("store_picker:${retailer.value}")

    val settings = data.data.catch { error ->
        if (error is IOException) emit(emptyPreferences()) else throw error
    }.map { prefs ->
        val retailer = prefs[activeKey]?.let(::RetailerId) ?: MAGNIT
        val store = decode<Store>(prefs[storeKey(retailer)])
            ?: if (retailer == MAGNIT) decode<LegacyStore>(prefs[oldStoreKey])?.toStore() else null
        val picker = decode<SavedPicker>(prefs[pickerKey(retailer)])
            ?: if (retailer == MAGNIT) decode<LegacyPicker>(prefs[oldPickerKey])?.toPicker() else null
        Settings(
            retailer,
            store?.takeIf { it.retailer == retailer },
            ThemeMode.entries.firstOrNull { it.name == prefs[themeKey] } ?: ThemeMode.SYSTEM,
            picker ?: SavedPicker(),
            prefs[dynamicColorsKey] ?: true,
            UpdatePreferences(
                prefs[automaticUpdatesKey] ?: true, prefs[updateAttemptKey],
                prefs[updateSuccessKey], prefs[skippedVersionKey],
            ),
            hideUnavailable = prefs[hideUnavailableKey] ?: false,
            favoriteStores = decode<List<Store>>(prefs[favoriteStoresKey]).orEmpty(),
        )
    }

    private inline fun <reified T> decode(raw: String?): T? =
        raw?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() }

    suspend fun activate(retailer: RetailerId) {
        data.edit { it[activeKey] = retailer.value }
    }

    suspend fun select(store: Store, activate: Boolean = false) {
        data.edit {
            it[storeKey(store.retailer)] = json.encodeToString(store)
            if (activate) it[activeKey] = store.retailer.value
        }
    }

    suspend fun toggleFavoriteStore(store: Store) {
        data.edit { prefs ->
            val stores = decode<List<Store>>(prefs[favoriteStoresKey]).orEmpty()
            val others = stores.filterNot { it.retailer == store.retailer && it.code == store.code }
            prefs[favoriteStoresKey] = json.encodeToString(if (others.size == stores.size) stores + store else others)
        }
    }

    suspend fun rememberPicker(retailer: RetailerId, picker: SavedPicker) {
        data.edit { it[pickerKey(retailer)] = json.encodeToString(picker) }
    }

    suspend fun setTheme(theme: ThemeMode) {
        data.edit { it[themeKey] = theme.name }
    }

    suspend fun setDynamicColors(enabled: Boolean) {
        data.edit { it[dynamicColorsKey] = enabled }
    }

    suspend fun setHideUnavailable(enabled: Boolean) {
        data.edit { it[hideUnavailableKey] = enabled }
    }

    suspend fun setAutomaticUpdates(enabled: Boolean) {
        data.edit { it[automaticUpdatesKey] = enabled }
    }

    suspend fun markUpdateAttempt(now: Long, automatic: Boolean): Boolean {
        var started = false
        data.edit { prefs ->
            val previous = prefs[updateAttemptKey]
            if (!automatic || (prefs[automaticUpdatesKey] != false &&
                    (previous == null || now - previous >= 24 * 60 * 60 * 1000L))
            ) {
                prefs[updateAttemptKey] = now
                started = true
            }
        }
        return started
    }

    suspend fun markUpdateSuccess(now: Long) {
        data.edit { it[updateSuccessKey] = now }
    }

    suspend fun skipUpdate(version: String) {
        data.edit { it[skippedVersionKey] = version }
    }
}
