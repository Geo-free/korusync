package io.github.geofree.korusync

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.Data
import androidx.work.testing.TestListenableWorkerBuilder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class KoruSyncTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val keys = TestKeyProvider()

    @Test fun deltaUpdatesAndDeletesLocalRecords() = runBlocking {
        val seen = mutableListOf<String?>()
        val transport = DeltaTransport { _, cursor ->
            seen += cursor
            when (cursor) {
                null -> DeltaPage(listOf(RecordChange.Upsert("a", "{\"name\":\"one\"}")), "1", false)
                "1" -> DeltaPage(listOf(RecordChange.Upsert("a", "{\"name\":\"two\"}"), RecordChange.Upsert("b", "{}")), "2", false)
                else -> DeltaPage(listOf(RecordChange.Delete("a")), "3", false)
            }
        }
        val cache = newCache(transport)
        cache.refresh("people")
        assertEquals("{\"name\":\"one\"}", cache.get("people", "a")?.json)
        cache.refresh("people")
        assertEquals("{\"name\":\"two\"}", cache.get("people", "a")?.json)
        cache.refresh("people")
        assertNull(cache.get("people", "a"))
        assertEquals(listOf(null, "1", "2"), seen)
    }

    @Test fun failedPageKeepsPreviousCursorAndData() = runBlocking {
        var failed = false
        val seen = mutableListOf<String?>()
        val cache = newCache(DeltaTransport { _, cursor ->
            seen += cursor
            if (cursor == null) DeltaPage(listOf(RecordChange.Upsert("a", "{}")), "1", false)
            else if (!failed) { failed = true; throw IOException("offline") }
            else DeltaPage(listOf(RecordChange.Upsert("b", "{}")), "2", false)
        })
        cache.refresh("people")
        runCatching { cache.refresh("people") }
        assertNull(cache.get("people", "b"))
        cache.refresh("people")
        assertEquals(listOf(null, "1", "1"), seen)
        assertEquals(2, cache.all("people").size)
    }

    @Test fun accountDataIsIsolatedAndClearedOnSignOut() = runBlocking {
        val account = UUID.randomUUID().toString()
        val transport = DeltaTransport { _, _ -> DeltaPage(listOf(RecordChange.Upsert("a", "{}")), "1", false) }
        val alice = newCache(transport, account)
        alice.refresh("people")
        val bob = newCache(transport, UUID.randomUUID().toString())
        assertEquals(0, bob.all("people").size)
        bob.refresh("people")
        alice.clearAccount()
        assertEquals(0, newCache(transport, account).all("people").size)
        assertEquals("{}", bob.get("people", "a")?.json)
    }

    @Test fun expiredCursorRebuildsWithoutShowingPartialSnapshot() = runBlocking {
        var firstRefresh = true
        var snapshotPage = 0
        lateinit var cache: KoruSync
        val transport = DeltaTransport { _, cursor ->
            when {
                firstRefresh && cursor == null -> DeltaPage(listOf(RecordChange.Upsert("old", "{}")), "old-cursor", false)
                cursor == "old-cursor" -> throw CursorExpiredException()
                cursor == null -> {
                    snapshotPage++
                    assertEquals(1, cache.all("people").size)
                    DeltaPage(listOf(RecordChange.Upsert("new", "{}")), "snapshot-1", true)
                }
                else -> {
                    assertEquals(1, cache.all("people").size)
                    DeltaPage(emptyList(), "snapshot-2", false)
                }
            }
        }
        cache = newCache(transport)
        cache.refresh("people")
        firstRefresh = false
        cache.refresh("people")
        assertEquals(1, snapshotPage)
        assertNull(cache.get("people", "old"))
        assertEquals("{}", cache.get("people", "new")?.json)
    }

    @Test fun failedRebuildKeepsExistingRecordsAndCursor() = runBlocking {
        var first = true
        val seen = mutableListOf<String?>()
        val cache = newCache(DeltaTransport { _, cursor ->
            seen += cursor
            when {
                first && cursor == null -> DeltaPage(listOf(RecordChange.Upsert("old", "{}")), "1", false)
                cursor == "1" -> throw CursorExpiredException()
                else -> throw IOException("snapshot unavailable")
            }
        })
        cache.refresh("people")
        first = false
        runCatching { cache.refresh("people") }
        assertEquals("{}", cache.get("people", "old")?.json)
        assertEquals(listOf(null, "1", null), seen)
    }

    @Test fun recordLimitRejectsPageWithoutAdvancingCursor() = runBlocking {
        val seen = mutableListOf<String?>()
        val cache = KoruSync.Builder(context).accountId(UUID.randomUUID().toString())
            .transport(DeltaTransport { _, cursor ->
                seen += cursor
                if (cursor == null) DeltaPage(listOf(RecordChange.Upsert("a", "{}")), "1", false)
                else DeltaPage(listOf(RecordChange.Upsert("b", "{}")), "2", false)
            })
            .maxRecordsPerCollection(1).backgroundRefresh(false).keyProviderForTest(keys).build()
        cache.refresh("people")
        assertTrue(runCatching { cache.refresh("people") }.isFailure)
        assertNull(cache.get("people", "b"))
        assertTrue(runCatching { cache.refresh("people") }.isFailure)
        assertEquals(listOf(null, "1", "1"), seen)
    }

    @Test fun versionOneDatabaseMigratesWithoutLosingCachedData() = runBlocking {
        val name = "migration-${UUID.randomUUID()}.db"
        val account = UUID.randomUUID().toString()
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("CREATE TABLE cached_records (accountId TEXT NOT NULL, collection TEXT NOT NULL, id TEXT NOT NULL, json TEXT NOT NULL, serverVersion TEXT, PRIMARY KEY(accountId, collection, id))")
            db.execSQL("CREATE TABLE cache_cursors (accountId TEXT NOT NULL, collection TEXT NOT NULL, cursor TEXT NOT NULL, PRIMARY KEY(accountId, collection))")
            db.execSQL("CREATE TABLE cache_subscriptions (accountId TEXT NOT NULL, collection TEXT NOT NULL, PRIMARY KEY(accountId, collection))")
            db.execSQL("INSERT INTO cached_records VALUES (?, 'people', 'a', '{}', NULL)", arrayOf(account))
            db.version = 1
        }
        val cache = KoruSync.Builder(context).accountId(account)
            .transport(DeltaTransport { _, _ -> DeltaPage(emptyList(), "1", false) })
            .databaseName(name).backgroundRefresh(false).keyProviderForTest(keys).build()
        assertEquals("{}", cache.get("people", "a")?.json)
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
            db.rawQuery("SELECT json FROM cached_records WHERE accountId = ?", arrayOf(account)).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertTrue(cursor.getString(0).startsWith("gcm1:"))
                assertTrue(cursor.getString(0) != "{}")
            }
        }
    }

    @Test fun byteLimitKeepsSnapshotOutOfVisibleCache() = runBlocking {
        val cache = KoruSync.Builder(context).accountId(UUID.randomUUID().toString())
            .transport(DeltaTransport { _, _ ->
                DeltaPage(listOf(RecordChange.Upsert("a", "{\"large\":\"value\"}")), "1", false)
            })
            .maxCacheBytesPerCollection(5).backgroundRefresh(false).keyProviderForTest(keys).build()
        assertTrue(runCatching { cache.refresh("people") }.isFailure)
        assertEquals(0, cache.all("people").size)
    }

    @Test fun backgroundWorkerRefreshesRegisteredCollections() = runBlocking {
        var calls = 0
        val cache = newCache(DeltaTransport { collection, cursor ->
            assertEquals("people", collection)
            calls++
            if (cursor == null) DeltaPage(listOf(RecordChange.Upsert("a", "{\"v\":1}")), "1", false)
            else DeltaPage(listOf(RecordChange.Upsert("a", "{\"v\":2}")), "2", false)
        })
        cache.refresh("people")
        val worker = TestListenableWorkerBuilder<KoruCacheWorker>(context)
            .setInputData(Data.Builder().putString("korusync.worker-id", cache.workerId).build()).build()
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        assertEquals(2, calls)
        assertEquals("{\"v\":2}", cache.get("people", "a")?.json)
    }

    @Test fun backgroundWorkerSelectsTheCorrectUser() = runBlocking {
        val alice = newCache(DeltaTransport { _, cursor ->
            if (cursor == null) DeltaPage(listOf(RecordChange.Upsert("a", "{\"v\":1}")), "1", false)
            else DeltaPage(listOf(RecordChange.Upsert("a", "{\"v\":2}")), "2", false)
        })
        val bob = newCache(DeltaTransport { _, cursor ->
            if (cursor == null) DeltaPage(listOf(RecordChange.Upsert("b", "{\"v\":1}")), "1", false)
            else DeltaPage(listOf(RecordChange.Upsert("b", "{\"v\":2}")), "2", false)
        })
        alice.refresh("people"); bob.refresh("people")
        val worker = TestListenableWorkerBuilder<KoruCacheWorker>(context)
            .setInputData(Data.Builder().putString("korusync.worker-id", alice.workerId).build()).build()
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        assertEquals("{\"v\":2}", alice.get("people", "a")?.json)
        assertEquals("{\"v\":1}", bob.get("people", "b")?.json)
    }

    @Test fun aesGcmUsesFreshNoncesAndBindsRowsToUsers() {
        val cipher = PayloadCipher(keys)
        val first = cipher.encrypt("alice", "people", "a", "secret")
        val second = cipher.encrypt("alice", "people", "a", "secret")
        assertNotEquals(first, second)
        assertEquals("secret", cipher.decrypt("alice", "people", "a", first))
        assertTrue(runCatching { cipher.decrypt("bob", "people", "a", first) }.exceptionOrNull() is CacheDecryptionException)
        assertTrue(runCatching { cipher.decrypt("alice", "people", "b", first) }.exceptionOrNull() is CacheDecryptionException)
    }

    @Test fun versionTwoPlaintextAndStagingRowsAreEncryptedDuringMigration() = runBlocking {
        val name = "encrypt-${UUID.randomUUID()}.db"
        val account = UUID.randomUUID().toString()
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("CREATE TABLE cached_records (accountId TEXT NOT NULL, collection TEXT NOT NULL, id TEXT NOT NULL, json TEXT NOT NULL, serverVersion TEXT, PRIMARY KEY(accountId, collection, id))")
            db.execSQL("CREATE TABLE cache_cursors (accountId TEXT NOT NULL, collection TEXT NOT NULL, cursor TEXT NOT NULL, PRIMARY KEY(accountId, collection))")
            db.execSQL("CREATE TABLE cache_subscriptions (accountId TEXT NOT NULL, collection TEXT NOT NULL, PRIMARY KEY(accountId, collection))")
            db.execSQL("CREATE TABLE staged_records (accountId TEXT NOT NULL, collection TEXT NOT NULL, id TEXT NOT NULL, json TEXT NOT NULL, serverVersion TEXT, PRIMARY KEY(accountId, collection, id))")
            db.execSQL("INSERT INTO cached_records VALUES (?, 'people', 'a', 'private', NULL)", arrayOf(account))
            db.execSQL("INSERT INTO staged_records VALUES (?, 'people', 'b', 'staged', NULL)", arrayOf(account))
            db.version = 2
        }
        val cache = KoruSync.Builder(context).accountId(account).databaseName(name)
            .transport(DeltaTransport { _, _ -> DeltaPage(emptyList(), "1", false) })
            .backgroundRefresh(false).keyProviderForTest(keys).build()
        assertEquals("private", cache.get("people", "a")?.json)
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
            listOf("cached_records", "staged_records").forEach { table ->
                db.rawQuery("SELECT json FROM $table", null).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertTrue(cursor.getString(0).startsWith("gcm1:"))
                }
            }
        }
    }

    @Test fun newInstanceUsesPersistedCursorAndRecords() = runBlocking {
        val account = UUID.randomUUID().toString()
        val name = "restart-${UUID.randomUUID()}.db"
        val seen = mutableListOf<String?>()
        val transport = DeltaTransport { _, cursor ->
            seen += cursor
            if (cursor == null) DeltaPage(listOf(RecordChange.Upsert("a", "{}")), "1", false)
            else DeltaPage(emptyList(), "1", false)
        }
        val first = KoruSync.Builder(context).accountId(account).databaseName(name)
            .transport(transport).backgroundRefresh(false).keyProviderForTest(keys).build()
        first.refresh("people")
        first.close()
        val second = KoruSync.Builder(context).accountId(account).databaseName(name)
            .transport(transport).backgroundRefresh(false).keyProviderForTest(keys).build()
        assertEquals("{}", second.get("people", "a")?.json)
        second.refresh("people")
        assertEquals(listOf(null, "1"), seen)
    }

    private fun newCache(transport: DeltaTransport, account: String = UUID.randomUUID().toString()) =
        KoruSync.Builder(context).accountId(account).transport(transport).backgroundRefresh(false)
            .keyProviderForTest(keys).build()
}

private class TestKeyProvider : SecretKeyProvider {
    private val values = ConcurrentHashMap<String, SecretKey>()
    override fun getOrCreate(accountId: String): SecretKey = values.computeIfAbsent(accountId) {
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }
    override fun delete(accountId: String) { values.remove(accountId) }
}
