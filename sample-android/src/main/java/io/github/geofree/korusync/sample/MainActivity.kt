package io.github.geofree.korusync.sample

import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import io.github.geofree.korusync.KoruSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as SampleApp
        var userId = intent.getStringExtra("userId")?.takeIf { it.isNotBlank() } ?: "demo-user"
        var cache: KoruSync = app.cacheFor(userId)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 24) }
        val userInput = EditText(this).apply { hint = "Demo user ID"; setText(userId) }
        val switchUser = Button(this).apply { text = "Switch user" }
        val input = EditText(this).apply { hint = "New server note" }
        val add = Button(this).apply { text = "Add note to demo server" }
        val refresh = Button(this).apply { text = "Refresh changed data" }
        val status = TextView(this)
        val notes = TextView(this)
        root.addView(userInput); root.addView(switchUser); root.addView(input)
        root.addView(add); root.addView(refresh); root.addView(status); root.addView(notes)
        setContentView(root)

        var recordsJob: Job? = null
        var statusJob: Job? = null
        fun bindUser() {
            recordsJob?.cancel()
            statusJob?.cancel()
            notes.text = ""
            cache = app.cacheFor(userId)
            recordsJob = lifecycleScope.launch {
                cache.observe("notes").collect { records ->
                    notes.text = records.joinToString("\n") { JSONObject(it.json).optString("title") }
                }
            }
            statusJob = lifecycleScope.launch { cache.status.collect { status.text = "User: $userId · Cache: ${it.phase} ${it.message ?: ""}" } }
        }
        bindUser()
        switchUser.setOnClickListener {
            val selected = userInput.text.toString().trim()
            if (selected.isNotEmpty()) { userId = selected; bindUser() }
        }
        refresh.setOnClickListener { lifecycleScope.launch { try { cache.refresh("notes") } catch (_: Exception) { /* status shows error */ } } }
        add.setOnClickListener {
            val title = input.text.toString().trim()
            if (title.isNotEmpty()) lifecycleScope.launch {
                try {
                    addServerNote(userId, title)
                    cache.refresh("notes")
                    input.text.clear()
                } catch (error: Exception) { status.text = error.message ?: "Request failed" }
            }
        }
    }

    private suspend fun addServerNote(userId: String, title: String) = withContext(Dispatchers.IO) {
        val connection = URL("http://10.0.2.2:8000/demo/put").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            val body = JSONObject().put("account", userId).put("collection", "notes")
                .put("id", UUID.randomUUID().toString()).put("record", JSONObject().put("title", title))
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            if (connection.responseCode !in 200..299) throw java.io.IOException("HTTP ${connection.responseCode}")
        } finally { connection.disconnect() }
    }
}
