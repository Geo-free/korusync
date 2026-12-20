package io.github.geofree.korusync_flutter

import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.MethodChannel.MethodCallHandler
import io.flutter.plugin.common.MethodChannel.Result
import io.github.geofree.korusync.CachedRecord
import io.github.geofree.korusync.KoruSyncAndroidBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** KorusyncFlutterPlugin */
class KorusyncFlutterPlugin : FlutterPlugin, MethodCallHandler {
    private lateinit var channel: MethodChannel
    private lateinit var bridge: KoruSyncAndroidBridge
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onAttachedToEngine(flutterPluginBinding: FlutterPlugin.FlutterPluginBinding) {
        bridge = KoruSyncAndroidBridge(flutterPluginBinding.applicationContext)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        channel = MethodChannel(flutterPluginBinding.binaryMessenger, "korusync_flutter")
        channel.setMethodCallHandler(this)
    }

    override fun onMethodCall(
        call: MethodCall,
        result: Result
    ) {
        if (call.method !in setOf("open", "all", "get", "refresh", "refreshAll", "invalidate", "close", "clearAccount")) {
            result.notImplemented()
            return
        }
        scope.launch(Dispatchers.IO) {
            try {
                val account = requireNotNull(call.argument<String>("accountId"))
                val value: Any? = when (call.method) {
                    "open" -> {
                        bridge.open(account, requireNotNull(call.argument("baseUrl")), call.argument<String>("bearerToken") ?: "")
                        null
                    }
                    "all" -> bridge.all(account, requireNotNull(call.argument("collection"))).map { it.asMap() }
                    "get" -> bridge.get(account, requireNotNull(call.argument("collection")), requireNotNull(call.argument("id")))?.asMap()
                    "refresh" -> bridge.refresh(account, requireNotNull(call.argument("collection"))).let {
                        mapOf("changedRecords" to it.changedRecords, "cursor" to it.cursor)
                    }
                    "refreshAll" -> { bridge.refreshAll(account); null }
                    "invalidate" -> { bridge.invalidate(account, requireNotNull(call.argument("collection"))); null }
                    "close" -> { bridge.close(account); null }
                    "clearAccount" -> { bridge.clearAccount(account); null }
                    else -> null
                }
                withContext(Dispatchers.Main) { result.success(value) }
            } catch (error: Exception) {
                withContext(Dispatchers.Main) { result.error("KORUSYNC", error.message, null) }
            }
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel.setMethodCallHandler(null)
        scope.launch(Dispatchers.IO) {
            bridge.closeAll()
            scope.cancel()
        }
    }

    private fun CachedRecord.asMap() = mapOf("id" to id, "json" to json, "serverVersion" to serverVersion)
}
