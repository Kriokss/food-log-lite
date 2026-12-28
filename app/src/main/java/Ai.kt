package app.foodlog

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread

/** Sends requests to the Gemini API. Rust builds them and reads the replies. */
object Ai {
    /** Wait before starting the 2nd (also fast) and the 3rd (slow) model alongside the others. */
    private val HEAD_START_MS = listOf(8_000L, 8_000L)
    private const val OFFLINE = 0
    private const val LOOKUP_MS = 6_000L

    private data class Reply(val status: Int, val body: String)

    // Private to the app and left out of backups (see res/xml/backup.xml).
    private fun prefs(c: Context) = c.getSharedPreferences("secret", Context.MODE_PRIVATE)
    fun hasKey(c: Context) = prefs(c).contains("gemini_key")
    fun setKey(c: Context, key: String) = prefs(c).edit().putString("gemini_key", key.trim()).apply()

    /** Opens the connection while the user is still typing or taking the photo. Sends nothing personal. */
    fun warmUp() {
        thread {
            runCatching {
                val http = URL("https://generativelanguage.googleapis.com/").openConnection() as HttpURLConnection
                http.connectTimeout = 5_000
                http.readTimeout = 5_000
                (if (http.responseCode < 400) http.inputStream else http.errorStream)?.use { it.readBytes() }
            }
        }
    }

    suspend fun ask(c: Context, request: AiRequest): AiResult {
        val key = prefs(c).getString("gemini_key", null) ?: error(c.getString(R.string.no_key))
        val reply = race(request, key)
        if (reply.status == OFFLINE) error(c.getString(R.string.offline))
        return withContext(Dispatchers.IO) {
            if (!productsLoaded) {
                Core.loadProducts(c.assets.open("products.tsv").bufferedReader().use { it.readText() })
                productsLoaded = true
            }
            val result = Core.readReply(reply.status, reply.body)
            if (result.lookups.isEmpty()) result
            else Core.readReply(reply.status, reply.body, lookUp(result.lookups))
        }
    }

    @Volatile private var productsLoaded = false

    /** Asks Open Food Facts about brands the app doesn't know. Its website is often busy, so this never holds up the result for long. */
    private suspend fun lookUp(lookups: List<Lookup>): Collection<Pair<Int, String>> {
        val found = ConcurrentLinkedQueue<Pair<Int, String>>()
        withTimeoutOrNull(LOOKUP_MS) {
            // The website allows 10 searches a minute.
            lookups.take(8).forEach { launch { get(it.url)?.let { page -> found.add(it.item to page) } } }
        }
        return found
    }

    private suspend fun get(url: String): String? = suspendCancellableCoroutine { cont ->
        val http = URL(url).openConnection() as HttpURLConnection
        cont.invokeOnCancellation { thread { http.disconnect() } }
        thread {
            cont.resumeWith(Result.success(runCatching {
                http.connectTimeout = LOOKUP_MS.toInt()
                http.readTimeout = LOOKUP_MS.toInt()
                http.setRequestProperty("User-Agent", "FoodLog/1.0 (Android)")
                if (http.responseCode == 200) http.inputStream.use { it.readBytes().decodeToString() } else null
            }.getOrNull()))
        }
    }

    /** Starts the fastest model, adds the others when it is slow or fails, and takes the first answer. */
    private suspend fun race(request: AiRequest, key: String): Reply = coroutineScope {
        val replies = Channel<Reply>(Channel.UNLIMITED)
        var started = 0
        var running = 0
        fun startNext() {
            val url = request.urls[started++]
            running++
            launch {
                val from = System.nanoTime()
                val reply = try {
                    post(url, request.body, key)
                } catch (e: SocketTimeoutException) {
                    Reply(504, "")
                } catch (e: IOException) {
                    Reply(OFFLINE, "")
                }
                Log.i("FoodLog", "${url.substringAfterLast('/')} ${reply.status} in ${(System.nanoTime() - from) / 1_000_000} ms")
                replies.send(reply)
            }
        }
        startNext()
        var best = Reply(OFFLINE, "")
        while (running > 0) {
            val more = started < request.urls.size
            val reply = if (more) withTimeoutOrNull(HEAD_START_MS[started - 1]) { replies.receive() } else replies.receive()
            if (reply == null) {
                startNext()
                continue
            }
            running--
            if (reply.status != OFFLINE) best = reply
            // Done on an answer, or on an error every model would give (such as a bad key).
            if (reply.status == 200 || reply.status in listOf(400, 401, 403)) break
            if (more) startNext()
        }
        coroutineContext.cancelChildren()
        best
    }

    private suspend fun post(url: String, body: String, key: String): Reply = suspendCancellableCoroutine { cont ->
        val http = URL(url).openConnection() as HttpURLConnection
        cont.invokeOnCancellation { thread { http.disconnect() } }
        thread {
            cont.resumeWith(runCatching {
                http.requestMethod = "POST"
                http.connectTimeout = 10_000
                http.readTimeout = 60_000
                http.doOutput = true
                http.setRequestProperty("Content-Type", "application/json")
                http.setRequestProperty("x-goog-api-key", key)
                http.outputStream.use { it.write(body.toByteArray()) }
                val status = http.responseCode
                val stream = if (status < 400) http.inputStream else http.errorStream
                // Reading to the end without disconnecting keeps the connection ready for next time.
                Reply(status, stream?.use { it.readBytes().decodeToString() } ?: "")
            })
        }
    }
}
