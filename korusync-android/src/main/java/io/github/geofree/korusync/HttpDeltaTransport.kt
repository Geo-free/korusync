package io.github.geofree.korusync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

/** HTTP adapter for the documented /delta/{collection} protocol. The server authenticates the request. */
class HttpDeltaTransport(
    baseUrl: String,
    private val bearerToken: String,
) : DeltaTransport {
    private val endpoint = baseUrl.trimEnd('/')

    init {
        val uri = URI(endpoint)
        require(uri.scheme in setOf("https", "http") && uri.host != null && uri.userInfo == null && uri.query == null && uri.fragment == null) {
            "baseUrl must be an HTTP(S) origin or path without credentials or query"
        }
        require(!bearerToken.contains('\r') && !bearerToken.contains('\n')) { "Invalid bearer token" }
    }

    override suspend fun fetchChanges(collection: String, cursor: String?): DeltaPage = withContext(Dispatchers.IO) {
        val url = URL(endpoint + "/delta/" + URLEncoder.encode(collection, "UTF-8") +
            (cursor?.let { "?cursor=" + URLEncoder.encode(it, "UTF-8") } ?: ""))
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Accept", "application/json")
            if (bearerToken.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $bearerToken")
            if (connection.responseCode == 410) throw CursorExpiredException()
            if (connection.responseCode !in 200..299) throw IOException("Delta request failed: HTTP ${connection.responseCode}")
            val response = JSONObject(readLimited(connection))
            val changes = response.getJSONArray("changes")
            val parsed = (0 until changes.length()).map { index ->
                val item = changes.getJSONObject(index)
                when (item.getString("kind")) {
                    "UPSERT" -> RecordChange.Upsert(
                        item.getString("id"), item.getJSONObject("record").toString(),
                        if (!item.has("version") || item.isNull("version")) null else item.getString("version")
                    )
                    "DELETE" -> RecordChange.Delete(item.getString("id"))
                    else -> throw IOException("Unknown delta change kind")
                }
            }
            DeltaPage(parsed, response.getString("next_cursor"), response.getBoolean("has_more"))
        } finally {
            connection.disconnect()
        }
    }

    private fun readLimited(connection: HttpURLConnection): String {
        val bytes = ByteArrayOutputStream()
        connection.inputStream.use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (bytes.size() + count > 16 * 1024 * 1024) throw IOException("Delta page exceeds 16 MiB")
                bytes.write(buffer, 0, count)
            }
        }
        return bytes.toString(Charsets.UTF_8.name())
    }
}
