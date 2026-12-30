package net.slongley.salescope.data

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.slongley.salescope.data.provider.magnit.MAGNIT
import net.slongley.salescope.domain.Availability
import net.slongley.salescope.domain.RetailerId
import org.junit.Assert.*
import org.junit.Test

class FavoritesMigrationTest {
    @Test fun migratesFromBothVersionsAndSeparatesCollidingFavorites() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (version in 1..2) {
            val name = "migration-$version-${System.nanoTime()}.db"
            try {
                context.openOrCreateDatabase(name, android.content.Context.MODE_PRIVATE, null).use { db ->
                    db.execSQL("""
                        CREATE TABLE CacheRow (cacheKey TEXT NOT NULL, position INTEGER NOT NULL,
                        json TEXT NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(cacheKey, position))
                    """.trimIndent())
                    db.execSQL("INSERT INTO CacheRow VALUES ('existing', 0, 'old catalog', 123)")
                    if (version == 2) {
                        db.execSQL("""
                            CREATE TABLE FavoriteRow (storeCode TEXT NOT NULL, productId TEXT NOT NULL,
                            json TEXT NOT NULL, savedAt INTEGER NOT NULL, PRIMARY KEY(storeCode, productId))
                        """.trimIndent())
                        val favorite = """
                            {"store":{"code":"021711","cityId":"city","address":"Адрес","type":"1"},
                            "product":{"id":"1","productId":"1","name":"Молоко","price":6999,
                            "oldPrice":9999,"discount":30,"quantity":2,"images":[],"badges":[],"endDate":null}}
                        """.trimIndent()
                        db.execSQL("INSERT INTO FavoriteRow VALUES ('021711', '1', ?, 123)", arrayOf(favorite))
                    }
                    db.version = version
                }
                fun openDatabase() = Room.databaseBuilder(context, SaleDatabase::class.java, name)
                    .addMigrations(migrateRetailers).build()
                val database = openDatabase()
                try {
                    assertTrue(database.cache().read("existing").isEmpty())
                    val repository = FavoritesRepository(database.favorites())
                    val initial = repository.items.first()
                    if (version == 1) {
                        assertTrue(initial.isEmpty())
                    } else {
                        val legacy = initial.single()
                        assertEquals(MAGNIT, legacy.store.retailer)
                        assertEquals(Availability.AVAILABLE, legacy.product.availability)
                        assertEquals(30, legacy.product.discount?.percent)
                        val other = legacy.copy(store = legacy.store.copy(retailer = RetailerId("other")))
                        repository.toggle(other)
                        assertEquals(setOf(legacy, other), repository.items.first().toSet())
                        repository.toggle(other)
                    }
                } finally {
                    database.close()
                }
                val reopened = openDatabase()
                try {
                    val saved = FavoritesRepository(reopened.favorites()).items.first()
                    if (version == 1) assertTrue(saved.isEmpty())
                    else assertEquals(MAGNIT, saved.single().store.retailer)
                } finally {
                    reopened.close()
                }
            } finally {
                context.deleteDatabase(name)
            }
        }
    }
}
