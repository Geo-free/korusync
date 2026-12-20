package io.github.geofree.korusync

import java.io.IOException

/** JSON is opaque to the SDK; applications can decode it with their preferred serializer. */
data class CachedRecord(val id: String, val json: String, val serverVersion: String? = null)

sealed interface RecordChange {
    val id: String
    data class Upsert(override val id: String, val json: String, val serverVersion: String? = null) : RecordChange
    data class Delete(override val id: String) : RecordChange
}

/** A server page contains only changes after [cursor], including deletion tombstones. */
data class DeltaPage(val changes: List<RecordChange>, val nextCursor: String, val hasMore: Boolean)

/** Implement this for REST, GraphQL, Firebase, or another backend. */
fun interface DeltaTransport {
    suspend fun fetchChanges(collection: String, cursor: String?): DeltaPage
}

/** Throw when the server can no longer honor a saved cursor. The SDK rebuilds from a full feed. */
class CursorExpiredException(message: String = "Delta cursor expired") : IOException(message)

enum class CachePhase { IDLE, REFRESHING, ERROR }
data class CacheStatus(val phase: CachePhase, val collection: String? = null, val message: String? = null)
data class RefreshResult(val changedRecords: Int, val cursor: String)
