package io.github.geofree.korusync.sample

import android.app.Application
import io.github.geofree.korusync.KoruSync
import java.util.concurrent.ConcurrentHashMap

class SampleApp : Application() {
    private val caches = ConcurrentHashMap<String, KoruSync>()
    override fun onCreate() {
        super.onCreate()
        cacheFor("demo-user")
    }

    @Synchronized fun cacheFor(userId: String): KoruSync = caches[userId] ?: KoruSync.Builder(this)
        .accountId(userId)
        .transport(HttpDeltaTransport("http://10.0.2.2:8000", userId))
        .build()
        .also { caches[userId] = it }
}
