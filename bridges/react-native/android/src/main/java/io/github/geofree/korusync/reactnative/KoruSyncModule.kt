package io.github.geofree.korusync.reactnative

import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.WritableMap
import io.github.geofree.korusync.CachedRecord
import io.github.geofree.korusync.KoruSyncAndroidBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class KoruSyncModule(context: ReactApplicationContext) : ReactContextBaseJavaModule(context) {
    private val bridge = KoruSyncAndroidBridge(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun getName() = "KoruSync"

    @ReactMethod fun open(accountId: String, baseUrl: String, bearerToken: String, promise: Promise) = run(promise) {
        bridge.open(accountId, baseUrl, bearerToken)
        null
    }

    @ReactMethod fun all(accountId: String, collection: String, promise: Promise) = run(promise) {
        Arguments.createArray().also { array ->
            bridge.all(accountId, collection).forEach { array.pushMap(it.asMap()) }
        }
    }

    @ReactMethod fun get(accountId: String, collection: String, id: String, promise: Promise) = run(promise) {
        bridge.get(accountId, collection, id)?.asMap()
    }

    @ReactMethod fun refresh(accountId: String, collection: String, promise: Promise) = run(promise) {
        bridge.refresh(accountId, collection).let {
            Arguments.createMap().apply {
                putInt("changedRecords", it.changedRecords)
                putString("cursor", it.cursor)
            }
        }
    }

    @ReactMethod fun refreshAll(accountId: String, promise: Promise) = run(promise) { bridge.refreshAll(accountId); null }
    @ReactMethod fun invalidate(accountId: String, collection: String, promise: Promise) = run(promise) { bridge.invalidate(accountId, collection); null }
    @ReactMethod fun close(accountId: String, promise: Promise) = run(promise) { bridge.close(accountId); null }
    @ReactMethod fun clearAccount(accountId: String, promise: Promise) = run(promise) { bridge.clearAccount(accountId); null }

    override fun invalidate() {
        super.invalidate()
        scope.launch { try { bridge.closeAll() } finally { scope.cancel() } }
    }

    private fun run(promise: Promise, action: suspend () -> Any?) {
        scope.launch {
            try { promise.resolve(action()) }
            catch (error: Exception) { promise.reject("KORUSYNC", error) }
        }
    }

    private fun CachedRecord.asMap(): WritableMap = Arguments.createMap().apply {
        putString("id", id)
        putString("json", json)
        putString("serverVersion", serverVersion)
    }
}
