package io.github.geofree.korusync.sample

import io.github.geofree.korusync.DeltaPage
import io.github.geofree.korusync.DeltaTransport
import io.github.geofree.korusync.CursorExpiredException
import io.github.geofree.korusync.RecordChange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Demo adapter. Production backends must authenticate the account server-side. */
class HttpDeltaTransport(private val baseUrl: String, private val account: String) : DeltaTransport {
    override suspend fun fetchChanges(collection: String, cursor: String?): DeltaPage = withContext(Dispatchers.IO) {
        val query = "?account=" + URLEncoder.encode(account, "UTF-8") +
            (cursor?.let { "&cursor=" + URLEncoder.encode(it, "UTF-8") } ?: "")
        val url = URL(baseUrl + "/delta/" + URLEncoder.encode(collection, "UTF-8") + query)
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            if (connection.responseCode == 410) throw CursorExpiredException()
            if (connection.responseCode !in 200..299) throw java.io.IOException("HTTP ${connection.responseCode}")
            val response = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val array = response.getJSONArray("changes")
            val changes = (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                if (item.getString("kind") == "DELETE") RecordChange.Delete(item.getString("id"))
                else RecordChange.Upsert(item.getString("id"), item.getJSONObject("record").toString(), item.optString("version"))
            }
            DeltaPage(changes, response.getString("next_cursor"), response.getBoolean("has_more"))
        } finally { connection.disconnect() }
    }
}
