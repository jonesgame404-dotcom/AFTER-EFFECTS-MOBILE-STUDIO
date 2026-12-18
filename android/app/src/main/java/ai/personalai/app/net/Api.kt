package ai.personalai.app.net

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class ApiError(message: String) : Exception(message)

/**
 * Minimal HTTP + SSE client for the Personal AI server.
 * Plain HttpURLConnection — no extra dependencies; blocking calls are meant
 * to run on Dispatchers.IO; callbacks are posted to the main thread.
 */
object Api {

    @Volatile
    var baseUrl: String = "http://10.0.2.2:8000"

    private val main = Handler(Looper.getMainLooper())

    private fun url(path: String) = baseUrl.trimEnd('/') + path

    private fun open(method: String, path: String, body: JSONObject?): HttpURLConnection {
        val conn = (URL(url(path))).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 8000
        conn.readTimeout = 180_000
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        }
        return conn
    }

    private fun readError(conn: HttpURLConnection): String {
        val stream = conn.errorStream ?: return "HTTP ${conn.responseCode}"
        return try {
            val text = stream.bufferedReader().readText()
            val detail = try {
                JSONObject(text).optString("detail", "")
            } catch (e: Exception) {
                ""
            }
            if (detail.isNotEmpty()) detail else text.take(300)
        } catch (e: Exception) {
            "HTTP ${conn.responseCode}"
        }
    }

    suspend fun getObj(path: String): JSONObject = withContext(Dispatchers.IO) {
        val conn = open("GET", path, null)
        try {
            if (conn.responseCode !in 200..299) throw ApiError(readError(conn))
            JSONObject(conn.inputStream.bufferedReader().readText())
        } finally {
            conn.disconnect()
        }
    }

    suspend fun getArr(path: String): JSONArray = withContext(Dispatchers.IO) {
        val conn = open("GET", path, null)
        try {
            if (conn.responseCode !in 200..299) throw ApiError(readError(conn))
            JSONArray(conn.inputStream.bufferedReader().readText())
        } finally {
            conn.disconnect()
        }
    }

    suspend fun send(method: String, path: String, body: JSONObject?): JSONObject =
        withContext(Dispatchers.IO) {
            val conn = open(method, path, body)
            try {
                if (conn.responseCode !in 200..299) throw ApiError(readError(conn))
                JSONObject(conn.inputStream.bufferedReader().readText())
            } finally {
                conn.disconnect()
            }
        }

    /**
     * POST /api/chat and consume the SSE stream. Returns the full reply;
     * callbacks fire on the main thread as tokens arrive.
     */
    suspend fun chat(
        message: String,
        sessionId: String?,
        timezone: String,
        images: List<String>,
        onMeta: (JSONObject) -> Unit,
        onToken: (String) -> Unit,
        onDone: (JSONObject) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("message", message)
            .put("timezone", timezone)
            .put("images", JSONArray(images))
        if (sessionId != null) body.put("session_id", sessionId)

        val conn = open("POST", "/api/chat", body)
        val reply = StringBuilder()
        try {
            if (conn.responseCode !in 200..299) throw ApiError(readError(conn))
            conn.inputStream.bufferedReader().use { reader ->
                var event = "message"
                val data = StringBuilder()
                var streamError: String? = null
                while (true) {
                    val line = reader.readLine() ?: break
                    when {
                        line.startsWith("event: ") -> event = line.substring(7)
                        line.startsWith("data: ") -> data.append(line.substring(6))
                        line.isEmpty() -> {
                            if (data.isNotEmpty()) {
                                val payload = try {
                                    JSONObject(data.toString())
                                } catch (e: Exception) {
                                    null
                                }
                                if (payload != null) {
                                    when (event) {
                                        "meta" -> main.post { onMeta(payload) }
                                        "token" -> {
                                            val t = payload.optString("t", "")
                                            if (t.isNotEmpty()) {
                                                reply.append(t)
                                                main.post { onToken(t) }
                                            }
                                        }
                                        "error" -> streamError =
                                            payload.optString("message", "stream error")
                                        "done" -> main.post { onDone(payload) }
                                    }
                                }
                            }
                            event = "message"
                            data.setLength(0)
                        }
                    }
                }
                if (streamError != null) throw ApiError(streamError!!)
            }
            reply.toString()
        } finally {
            conn.disconnect()
        }
    }
}
