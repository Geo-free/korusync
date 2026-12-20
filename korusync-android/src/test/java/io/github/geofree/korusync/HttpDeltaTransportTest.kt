package io.github.geofree.korusync

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
class HttpDeltaTransportTest {
    @Test fun sendsBearerAndCursorAndParsesTombstones(): Unit = runBlocking {
        var authorization: String? = null
        var query: String? = null
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val worker = thread {
            server.accept().use { socket ->
                val reader = socket.getInputStream().bufferedReader()
                query = reader.readLine().split(' ')[1].substringAfter('?', "")
                while (true) {
                    val line = reader.readLine()
                    if (line.isNullOrEmpty()) break
                    if (line.startsWith("Authorization:", ignoreCase = true)) authorization = line.substringAfter(':').trim()
                }
                val body = """{"changes":[{"id":"a","kind":"UPSERT","record":{"title":"Changed"},"version":"2"},{"id":"b","kind":"DELETE"}],"next_cursor":"9","has_more":false}""".toByteArray()
                socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray() + body)
            }
        }
        try {
            val page = HttpDeltaTransport("http://127.0.0.1:${server.localPort}", "secret")
                .fetchChanges("notes", "old/cursor")
            assertEquals("Bearer secret", authorization)
            assertEquals("cursor=old%2Fcursor", query)
            assertEquals("9", page.nextCursor)
            assertEquals(2, page.changes.size)
            assertTrue(page.changes[0] is RecordChange.Upsert)
            assertTrue(page.changes[1] is RecordChange.Delete)
        } finally { server.close(); worker.join() }
    }

    @Test(expected = CursorExpiredException::class) fun mapsExpiredCursor(): Unit = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val worker = thread {
            server.accept().use { socket ->
                val reader = socket.getInputStream().bufferedReader()
                while (!reader.readLine().isNullOrEmpty()) { }
                socket.getOutputStream().write("HTTP/1.1 410 Gone\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            }
        }
        try {
            HttpDeltaTransport("http://127.0.0.1:${server.localPort}", "")
                .fetchChanges("notes", "expired")
        } finally { server.close(); worker.join() }
    }
}
