package io.github.geofree.korusync

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.security.MessageDigest

/** Local-first cache with cursor-based delta refresh. Initialize in Application.onCreate. */
class KoruSync private constructor(
    private val context: Context,
    private val accountId: String,
    private val database: CacheDatabase,
    private val transport: DeltaTransport,
    private val cipher: PayloadCipher,
    private val databaseName: String,
    private val backgroundRefresh: Boolean,
    private val maxRecordsPerCollection: Int,
    private val maxPayloadBytes: Int,
    private val maxCacheBytesPerCollection: Long,
) {
    private val dao = database.dao()
    internal val workerId: String = scopeId(databaseName, accountId)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val accountMutationLock = Mutex()
    @Volatile private var active = true
    private val mutableStatus = MutableStateFlow(CacheStatus(CachePhase.IDLE))
    val status: StateFlow<CacheStatus> = mutableStatus

    /** Emits local data immediately; requests a delta refresh when collection begins. */
    fun observe(collection: String): Flow<List<CachedRecord>> {
        validateCollection(collection)
        check(active) { "Cache is closed" }
        return dao.observe(accountId, collection)
            .map { rows -> rows.map { it.toPublic() } }
            .onStart {
                subscribe(collection)
                scope.launch {
                    try { refresh(collection) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { /* status exposes the error; local data remains readable */ }
                }
            }
            .flowOn(Dispatchers.Default)
    }

    /** Reads only local storage. */
    suspend fun all(collection: String): List<CachedRecord> {
        validateCollection(collection)
        check(active) { "Cache is closed" }
        return dao.all(accountId, collection).map { it.toPublic() }
    }

    /** Reads only local storage. */
    suspend fun get(collection: String, id: String): CachedRecord? {
        validateCollection(collection)
        check(active) { "Cache is closed" }
        return dao.get(accountId, collection, id)?.toPublic()
    }

    /** Fetches changed records and tombstones since the saved cursor, page by page. */
    suspend fun refresh(collection: String): RefreshResult {
        validateCollection(collection)
        subscribe(collection)
        return locks.getOrPut(collection) { Mutex() }.withLock {
            mutableStatus.value = CacheStatus(CachePhase.REFRESHING, collection)
            try {
                var cursor = dao.cursor(accountId, collection)
                if (cursor == null) {
                    val rebuilt = rebuild(collection)
                    mutableStatus.value = CacheStatus(CachePhase.IDLE)
                    return@withLock rebuilt
                }
                var changed = 0
                var result: RefreshResult? = null
                for (pageIndex in 0 until 10_000) {
                    val page = try {
                        transport.fetchChanges(collection, cursor)
                    } catch (_: CursorExpiredException) {
                        val rebuilt = rebuild(collection)
                        mutableStatus.value = CacheStatus(CachePhase.IDLE)
                        return@withLock rebuilt
                    }
                    require(!page.hasMore || page.nextCursor != cursor) { "Server returned a non-advancing cursor" }
                    accountMutationLock.withLock {
                        check(active) { "Cache was cleared on sign-out" }
                        database.withTransaction {
                            page.changes.forEach { change ->
                                require(change.id.isNotBlank()) { "Change ID is blank" }
                                when (change) {
                                    is RecordChange.Upsert -> {
                                        validatePayload(change.json)
                                        dao.upsert(RecordRow(accountId, collection, change.id, cipher.encrypt(accountId, collection, change.id, change.json), change.serverVersion))
                                    }
                                    is RecordChange.Delete -> dao.delete(accountId, collection, change.id)
                                }
                            }
                            check(dao.recordCount(accountId, collection) <= maxRecordsPerCollection) { "Collection exceeds record limit" }
                            check(dao.recordBytes(accountId, collection) <= maxCacheBytesPerCollection) { "Collection exceeds byte limit" }
                            dao.saveCursor(CursorRow(accountId, collection, page.nextCursor))
                        }
                    }
                    changed += page.changes.size
                    cursor = page.nextCursor
                    if (!page.hasMore) {
                        result = RefreshResult(changed, page.nextCursor)
                        break
                    }
                    if (pageIndex == 9_999) error("Delta feed exceeded 10,000 pages")
                }
                mutableStatus.value = CacheStatus(CachePhase.IDLE)
                checkNotNull(result)
            } catch (cancelled: CancellationException) {
                mutableStatus.value = CacheStatus(CachePhase.IDLE)
                throw cancelled
            } catch (error: Exception) {
                mutableStatus.value = CacheStatus(CachePhase.ERROR, collection, error.message)
                throw error
            }
        }
    }

    /** Force the next refresh to rebuild this collection from a full server feed. */
    suspend fun invalidate(collection: String) {
        validateCollection(collection)
        locks.getOrPut(collection) { Mutex() }.withLock {
            accountMutationLock.withLock {
                check(active)
                database.withTransaction { dao.deleteCursor(accountId, collection) }
            }
        }
    }

    private suspend fun rebuild(collection: String): RefreshResult {
        accountMutationLock.withLock {
            check(active)
            database.withTransaction { dao.clearStaged(accountId, collection) }
        }
        var cursor: String? = null
        var changed = 0
        for (pageIndex in 0 until 10_000) {
            val page = transport.fetchChanges(collection, cursor)
            require(!page.hasMore || page.nextCursor != cursor) { "Server returned a non-advancing cursor" }
            accountMutationLock.withLock {
                check(active)
                database.withTransaction {
                    page.changes.forEach { change ->
                        require(change.id.isNotBlank()) { "Change ID is blank" }
                        when (change) {
                            is RecordChange.Upsert -> {
                                validatePayload(change.json)
                                dao.stage(StagedRow(accountId, collection, change.id, cipher.encrypt(accountId, collection, change.id, change.json), change.serverVersion))
                            }
                            is RecordChange.Delete -> dao.deleteStaged(accountId, collection, change.id)
                        }
                    }
                    check(dao.stagedCount(accountId, collection) <= maxRecordsPerCollection) { "Collection exceeds record limit" }
                    check(dao.stagedBytes(accountId, collection) <= maxCacheBytesPerCollection) { "Collection exceeds byte limit" }
                }
            }
            changed += page.changes.size
            cursor = page.nextCursor
            if (!page.hasMore) {
                accountMutationLock.withLock {
                    check(active)
                    database.withTransaction {
                        dao.deleteCollection(accountId, collection)
                        dao.activateStaged(accountId, collection)
                        dao.saveCursor(CursorRow(accountId, collection, page.nextCursor))
                        dao.clearStaged(accountId, collection)
                    }
                }
                return RefreshResult(changed, page.nextCursor)
            }
            if (pageIndex == 9_999) error("Full feed exceeded 10,000 pages")
        }
        error("Full feed was empty")
    }

    private fun validatePayload(json: String) {
        require(json.toByteArray(Charsets.UTF_8).size <= maxPayloadBytes) { "Record exceeds payload limit" }
    }

    private fun RecordRow.toPublic() = CachedRecord(id, cipher.decrypt(accountId, collection, id, json), serverVersion)

    /** Refreshes every collection previously observed or refreshed for this account. */
    suspend fun refreshAll() {
        dao.subscriptions(accountId).forEach { refresh(it) }
    }

    /** Call on sign-out to remove cached data and cursors for this account, then close this instance. */
    suspend fun clearAccount() {
        active = false
        accountMutationLock.withLock {
            database.withTransaction {
                dao.deleteAccountRecords(accountId)
                dao.deleteAccountCursors(accountId)
                dao.deleteAccountSubscriptions(accountId)
                dao.deleteAccountStaged(accountId)
            }
        }
        try { cipher.deleteKey(accountId) } finally { close() }
    }

    /** Stop this instance while keeping its cached data for the next app start. */
    suspend fun close() {
        active = false
        scope.cancel()
        accountMutationLock.withLock { database.close() }
        if (instances.remove(workerId, this) && backgroundRefresh) {
            WorkManager.getInstance(context).cancelUniqueWork(workName(workerId))
        }
    }

    private suspend fun subscribe(collection: String) {
        accountMutationLock.withLock {
            check(active) { "Cache was cleared on sign-out" }
            dao.subscribe(SubscriptionRow(accountId, collection))
        }
    }

    private fun schedulePeriodicRefresh() {
        if (!backgroundRefresh) return
        val request = PeriodicWorkRequestBuilder<KoruCacheWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(Data.Builder().putString(WORKER_ID, workerId).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            workName(workerId), ExistingPeriodicWorkPolicy.UPDATE, request
        )
    }

    class Builder(context: Context) {
        private val context = context.applicationContext
        private var accountId: String? = null
        private var transport: DeltaTransport? = null
        private var backgroundRefresh = true
        private var maxRecordsPerCollection = 100_000
        private var maxPayloadBytes = 1_048_576
        private var maxCacheBytesPerCollection = 67_108_864L
        private var databaseName = "korusync-cache.db"
        private var keyProvider: SecretKeyProvider? = null
        fun accountId(value: String) = apply { require(value.isNotBlank()); accountId = value }
        fun transport(value: DeltaTransport) = apply { transport = value }
        fun backgroundRefresh(enabled: Boolean) = apply { backgroundRefresh = enabled }
        fun maxRecordsPerCollection(value: Int) = apply { require(value > 0); maxRecordsPerCollection = value }
        fun maxPayloadBytes(value: Int) = apply { require(value > 0); maxPayloadBytes = value }
        fun maxCacheBytesPerCollection(value: Long) = apply { require(value > 0); maxCacheBytesPerCollection = value }
        fun databaseName(value: String) = apply {
            require(Regex("[A-Za-z0-9_.-]{1,128}").matches(value)) { "Invalid database name" }
            databaseName = value
        }
        internal fun keyProviderForTest(value: SecretKeyProvider) = apply { keyProvider = value }
        fun build(): KoruSync {
            val account = requireNotNull(accountId) { "accountId is required" }
            val name = databaseName
            val payloadCipher = PayloadCipher(keyProvider ?: AndroidKeystoreKeyProvider(name))
            val client = KoruSync(
                context,
                account,
                Room.databaseBuilder(context, CacheDatabase::class.java, name)
                    .addMigrations(CacheDatabase.MIGRATION_1_2, CacheDatabase.migration2To3(payloadCipher)).build(),
                requireNotNull(transport) { "transport is required" },
                payloadCipher,
                name,
                backgroundRefresh,
                maxRecordsPerCollection,
                maxPayloadBytes,
                maxCacheBytesPerCollection,
            )
            if (instances.putIfAbsent(client.workerId, client) != null) {
                client.database.close()
                error("A KoruSync client already exists for this account and database")
            }
            client.schedulePeriodicRefresh()
            return client
        }
    }

    companion object {
        private const val WORKER_ID = "korusync.worker-id"
        private val instances = ConcurrentHashMap<String, KoruSync>()
        private val validCollection = Regex("[A-Za-z0-9_.-]{1,128}")
        private fun scopeId(databaseName: String, accountId: String): String {
            val hash = MessageDigest.getInstance("SHA-256").digest("$databaseName\u0000$accountId".toByteArray(Charsets.UTF_8))
            return hash.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
        private fun workName(workerId: String) = "korusync-cache-$workerId"
        internal fun clientFor(workerId: String): KoruSync? = instances[workerId]
        internal fun workerIdFrom(data: Data): String? = data.getString(WORKER_ID)
        private fun validateCollection(value: String) {
            require(validCollection.matches(value)) { "Invalid collection name" }
        }
    }
}

class KoruCacheWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = KoruSync.workerIdFrom(inputData) ?: return Result.failure()
        val cache = KoruSync.clientFor(id) ?: return Result.success()
        return try { cache.refreshAll(); Result.success() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { Result.retry() }
    }
}
