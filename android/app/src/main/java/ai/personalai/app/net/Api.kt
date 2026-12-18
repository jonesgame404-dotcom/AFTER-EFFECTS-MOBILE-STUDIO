package ai.personalai.app.net

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.TimeZone

class ApiError(message: String) : Exception(message)

/**
 * Minimal HTTP + SSE client for the Personal AI server.
 * Plain HttpURLConnection — no extra dependencies. All functions are
 * suspend (run them inside runBlocking on a worker thread); callbacks are
 * posted to the main thread.
 */
object Api {

    @Volatile
    var baseUrl: String = "http://10.0.2.2:8000"

    /** IANA timezone id sent with every chat request. */
    val timezone: String = TimeZone.getDefault().id

    /** Invoked (main thread) whenever a request fails at the transport/HTTP layer. */
    @Volatile
    var ErrorHandler: ((String) -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())

    private fun url(path: String) = baseUrl.trimEnd('/') + path

    private fun notifyError(message: String) {
        main.post { ErrorHandler?.invoke(message) }
    }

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

    private fun request(method: String, path: String, body: JSONObject?): JSONObject {
        val conn = open(method, path, body)
        try {
            if (conn.responseCode !in 200..299) {
                val msg = readError(conn)
                notifyError(msg)
                throw ApiError(msg)
            }
            return JSONObject(conn.inputStream.bufferedReader().readText())
        } catch (e: ApiError) {
            throw e
        } catch (e: Exception) {
            val msg = e.message ?: "network error"
            notifyError(msg)
            throw ApiError(msg)
        } finally {
            conn.disconnect()
        }
    }

    suspend fun getObj(path: String): JSONObject =
        withContext(Dispatchers.IO) { request("GET", path, null) }

    suspend fun getArr(path: String): JSONArray =
        withContext(Dispatchers.IO) {
            val conn = open("GET", path, null)
            try {
                if (conn.responseCode !in 200..299) {
                    val msg = readError(conn)
                    notifyError(msg)
                    throw ApiError(msg)
                }
                JSONArray(conn.inputStream.bufferedReader().readText())
            } finally {
                conn.disconnect()
            }
        }

    suspend fun post(path: String, body: JSONObject): JSONObject =
        withContext(Dispatchers.IO) { request("POST", path, body) }

    suspend fun delete(path: String, body: JSONObject): JSONObject =
        withContext(Dispatchers.IO) { request("DELETE", path, body) }

    /**
     * POST /api/chat and consume the SSE stream.
     *
     * [onMeta] / [onToken] / [onDone] all fire on the main thread and
     * [onDone] fires exactly once — with `error` on failure, or `message`
     * when the stream completes without tokens.
     */
    suspend fun chat(
        message: String,
        sessionId: String?,
        timezone: String,
        images: List<String>,
        onMeta: (JSONObject) -> Unit,
        onToken: (String) -> Unit,
        onDone: (JSONObject) -> Unit,
    ): Unit = withContext(Dispatchers.IO) {
        var donePosted = false
        fun done(payload: JSONObject) {
            if (!donePosted) {
                donePosted = true
                main.post { onDone(payload) }
            }
        }

        var conn: HttpURLConnection? = null
        try {
            val body = JSONObject()
                .put("message", message)
                .put("timezone", timezone)
                .put("images", JSONArray(images))
            if (sessionId != null) body.put("session_id", sessionId)

            conn = open("POST", "/api/chat", body)
            if (conn.responseCode !in 200..299) {
                val msg = readError(conn)
                notifyError(msg)
                done(JSONObject().put("error", msg))
                return@withContext
            }

            val reply = StringBuilder()
            var streamError: String? = null
            conn.inputStream.bufferedReader().use { reader ->
                var event = "message"
                val data = StringBuilder()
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
                                        "done" -> done(payload)
                                    }
                                }
                            }
                            event = "message"
                            data.setLength(0)
                        }
                    }
                }
            }

            if (streamError != null) {
                done(JSONObject().put("error", streamError))
            } else if (!donePosted) {
                done(
                    JSONObject()
                        .put("ok", true)
                        .put("message", reply.toString().ifBlank { "" }),
                )
            }
        } catch (e: Exception) {
            val msg = e.message ?: "network error"
            if (e !is ApiError) notifyError(msg)
            done(JSONObject().put("error", msg))
        } finally {
            try {
                conn?.disconnect()
            } catch (ignored: Exception) {
            }
        }
    }
}
