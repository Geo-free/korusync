package io.github.geofree.korusync

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/** Small, framework-neutral Android API used by Flutter and React Native adapters. */
class KoruSyncAndroidBridge(private val context: Context) {
    private val clients = ConcurrentHashMap<String, KoruSync>()

    @Synchronized fun open(accountId: String, baseUrl: String, bearerToken: String = "") {
        require(accountId.isNotBlank()) { "accountId is required" }
        check(!clients.containsKey(accountId)) { "Account is already open" }
        val client = KoruSync.Builder(context).accountId(accountId)
            .transport(HttpDeltaTransport(baseUrl, bearerToken)).build()
        clients[accountId] = client
    }

    suspend fun all(accountId: String, collection: String) = client(accountId).all(collection)
    suspend fun get(accountId: String, collection: String, id: String) = client(accountId).get(collection, id)
    suspend fun refresh(accountId: String, collection: String) = client(accountId).refresh(collection)
    suspend fun refreshAll(accountId: String) = client(accountId).refreshAll()
    suspend fun invalidate(accountId: String, collection: String) = client(accountId).invalidate(collection)

    suspend fun close(accountId: String) {
        clients.remove(accountId)?.close()
    }

    suspend fun clearAccount(accountId: String) {
        clients.remove(accountId)?.clearAccount()
    }

    suspend fun closeAll() {
        clients.keys.toList().forEach { close(it) }
    }

    private fun client(accountId: String): KoruSync =
        clients[accountId] ?: error("Account is not open")
}
