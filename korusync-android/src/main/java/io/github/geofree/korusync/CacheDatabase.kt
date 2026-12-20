package io.github.geofree.korusync

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "cached_records", primaryKeys = ["accountId", "collection", "id"])
internal data class RecordRow(
    val accountId: String,
    val collection: String,
    val id: String,
    val json: String,
    val serverVersion: String?,
)

@Entity(tableName = "cache_cursors", primaryKeys = ["accountId", "collection"])
internal data class CursorRow(val accountId: String, val collection: String, val cursor: String)

@Entity(tableName = "cache_subscriptions", primaryKeys = ["accountId", "collection"])
internal data class SubscriptionRow(val accountId: String, val collection: String)

@Entity(tableName = "staged_records", primaryKeys = ["accountId", "collection", "id"])
internal data class StagedRow(
    val accountId: String,
    val collection: String,
    val id: String,
    val json: String,
    val serverVersion: String?,
)

@Dao
internal interface CacheDao {
    @Query("SELECT * FROM cached_records WHERE accountId = :accountId AND collection = :collection ORDER BY id")
    fun observe(accountId: String, collection: String): Flow<List<RecordRow>>

    @Query("SELECT * FROM cached_records WHERE accountId = :accountId AND collection = :collection ORDER BY id")
    suspend fun all(accountId: String, collection: String): List<RecordRow>

    @Query("SELECT * FROM cached_records WHERE accountId = :accountId AND collection = :collection AND id = :id")
    suspend fun get(accountId: String, collection: String, id: String): RecordRow?

    @Query("SELECT cursor FROM cache_cursors WHERE accountId = :accountId AND collection = :collection")
    suspend fun cursor(accountId: String, collection: String): String?
    @Query("DELETE FROM cache_cursors WHERE accountId = :accountId AND collection = :collection")
    suspend fun deleteCursor(accountId: String, collection: String)

    @Query("SELECT collection FROM cache_subscriptions WHERE accountId = :accountId")
    suspend fun subscriptions(accountId: String): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(row: RecordRow)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveCursor(row: CursorRow)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun subscribe(row: SubscriptionRow)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun stage(row: StagedRow)

    @Query("DELETE FROM cached_records WHERE accountId = :accountId AND collection = :collection AND id = :id")
    suspend fun delete(accountId: String, collection: String, id: String)
    @Query("DELETE FROM staged_records WHERE accountId = :accountId AND collection = :collection AND id = :id")
    suspend fun deleteStaged(accountId: String, collection: String, id: String)
    @Query("DELETE FROM staged_records WHERE accountId = :accountId AND collection = :collection")
    suspend fun clearStaged(accountId: String, collection: String)
    @Query("SELECT count(*) FROM staged_records WHERE accountId = :accountId AND collection = :collection")
    suspend fun stagedCount(accountId: String, collection: String): Int
    @Query("SELECT COALESCE(SUM(LENGTH(CAST(json AS BLOB))), 0) FROM staged_records WHERE accountId = :accountId AND collection = :collection")
    suspend fun stagedBytes(accountId: String, collection: String): Long
    @Query("SELECT count(*) FROM cached_records WHERE accountId = :accountId AND collection = :collection")
    suspend fun recordCount(accountId: String, collection: String): Int
    @Query("SELECT COALESCE(SUM(LENGTH(CAST(json AS BLOB))), 0) FROM cached_records WHERE accountId = :accountId AND collection = :collection")
    suspend fun recordBytes(accountId: String, collection: String): Long
    @Query("DELETE FROM cached_records WHERE accountId = :accountId AND collection = :collection")
    suspend fun deleteCollection(accountId: String, collection: String)
    @Query("INSERT INTO cached_records(accountId, collection, id, json, serverVersion) SELECT accountId, collection, id, json, serverVersion FROM staged_records WHERE accountId = :accountId AND collection = :collection")
    suspend fun activateStaged(accountId: String, collection: String)

    @Query("DELETE FROM cached_records WHERE accountId = :accountId")
    suspend fun deleteAccountRecords(accountId: String)
    @Query("DELETE FROM cache_cursors WHERE accountId = :accountId")
    suspend fun deleteAccountCursors(accountId: String)
    @Query("DELETE FROM cache_subscriptions WHERE accountId = :accountId")
    suspend fun deleteAccountSubscriptions(accountId: String)
    @Query("DELETE FROM staged_records WHERE accountId = :accountId")
    suspend fun deleteAccountStaged(accountId: String)
}

@Database(entities = [RecordRow::class, CursorRow::class, SubscriptionRow::class, StagedRow::class], version = 3, exportSchema = true)
internal abstract class CacheDatabase : RoomDatabase() {
    abstract fun dao(): CacheDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `staged_records` (`accountId` TEXT NOT NULL, `collection` TEXT NOT NULL, `id` TEXT NOT NULL, `json` TEXT NOT NULL, `serverVersion` TEXT, PRIMARY KEY(`accountId`, `collection`, `id`))")
            }
        }

        fun migration2To3(cipher: PayloadCipher) = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                encryptTable(db, "cached_records", cipher)
                encryptTable(db, "staged_records", cipher)
            }
        }

        private fun encryptTable(db: SupportSQLiteDatabase, table: String, cipher: PayloadCipher) {
            var lastRowId = 0L
            while (true) {
                val batch = mutableListOf<LegacyRow>()
                db.query("SELECT rowid, accountId, collection, id, json FROM `$table` WHERE rowid > $lastRowId ORDER BY rowid LIMIT 128").use { cursor ->
                    while (cursor.moveToNext()) {
                        batch += LegacyRow(cursor.getLong(0), cursor.getString(1), cursor.getString(2), cursor.getString(3), cursor.getString(4))
                    }
                }
                if (batch.isEmpty()) break
                val statement = db.compileStatement("UPDATE `$table` SET json = ? WHERE rowid = ?")
                batch.forEach { row ->
                    statement.clearBindings()
                    statement.bindString(1, cipher.encrypt(row.accountId, row.collection, row.id, row.json))
                    statement.bindLong(2, row.rowId)
                    check(statement.executeUpdateDelete() == 1)
                }
                lastRowId = batch.last().rowId
            }
        }

        private data class LegacyRow(val rowId: Long, val accountId: String, val collection: String, val id: String, val json: String)
    }
}
