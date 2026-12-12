package io.github.whudsontosh.ava

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import okio.BufferedSink
import okio.source
import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

val JSON = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }
private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
private val OCTET = "application/octet-stream".toMediaType()

// ---- lenient JSON reading (the PC's answers grow new fields; missing ones get defaults) -------------------------
operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)
operator fun JsonElement?.get(i: Int): JsonElement? = (this as? JsonArray)?.getOrNull(i)
val JsonElement?.str: String get() = (this as? JsonPrimitive)?.contentOrNull ?: ""
val JsonElement?.num: Double get() = (this as? JsonPrimitive)?.doubleOrNull ?: 0.0
val JsonElement?.long: Long get() = (this as? JsonPrimitive)?.longOrNull ?: num.toLong()
val JsonElement?.bool: Boolean get() = (this as? JsonPrimitive)?.booleanOrNull ?: false
val JsonElement?.list: List<JsonElement> get() = (this as? JsonArray) ?: emptyList()
val JsonElement?.isNull: Boolean get() = this == null || this is JsonNull
fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

/** Builds a JSON object: obj("a" to 1, "b" to "x", "c" to listOf(...)). */
fun obj(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { it.first to toJson(it.second) })
fun toJson(v: Any?): JsonElement = when (v) {
    null -> JsonNull
    is JsonElement -> v
    is String -> JsonPrimitive(v)
    is Number -> JsonPrimitive(v)
    is Boolean -> JsonPrimitive(v)
    is Map<*, *> -> JsonObject(v.entries.associate { it.key.toString() to toJson(it.value) })
    is Iterable<*> -> JsonArray(v.map { toJson(it) })
    is Array<*> -> JsonArray(v.map { toJson(it) })
    else -> JsonPrimitive(v.toString())
}

class ApiError(val status: Int, message: String) : IOException(message)

/** Ava on your PC: the same API the phone web app uses. */
class Pc(private val prefs: Prefs) {
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()
    private val sseHttp = http.newBuilder().readTimeout(0, TimeUnit.SECONDS).retryOnConnectionFailure(true).build()

    /** Fired when the PC no longer knows this phone (unpaired there). */
    val unpaired = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    fun url(path: String) = prefs.base + path

    private fun request(path: String, method: String, body: RequestBody?): Request =
        Request.Builder().url(url(path)).header("Authorization", "Bearer ${prefs.token}").method(method, body).build()

    suspend fun get(path: String): JsonElement = call(request(path, "GET", null))
    suspend fun post(path: String, body: JsonElement = JsonObject(emptyMap())): JsonElement =
        call(request(path, "POST", body.toString().toRequestBody(JSON_TYPE)))
    suspend fun send(path: String, method: String, body: JsonElement?): Pair<Int, JsonElement> {
        val req = request(path, method, body?.toString()?.toRequestBody(JSON_TYPE))
        return withContext(Dispatchers.IO) {
            http.newCall(req).await().use { r ->
                if (r.code == 401) { unpaired.tryEmit(Unit); throw ApiError(401, "This phone isn't paired any more.") }
                r.code to parse(r.body?.string())
            }
        }
    }

    suspend fun bytes(path: String): ByteArray = withContext(Dispatchers.IO) {
        http.newCall(request(path, "GET", null)).await().use { r ->
            if (!r.isSuccessful) throw ApiError(r.code, parse(r.body?.string())["error"].str.ifEmpty { "Your PC answered ${r.code}" })
            r.body!!.bytes()
        }
    }

    /** A streaming download (files from the PC or the Pi). */
    suspend fun open(path: String): Response = withContext(Dispatchers.IO) {
        val r = http.newCall(request(path, "GET", null)).await()
        if (!r.isSuccessful) { val e = parse(r.body?.string())["error"].str; r.close(); throw ApiError(r.code, e.ifEmpty { "Your PC answered ${r.code}" }) }
        r
    }

    /** Uploads a stream with progress (0..1). */
    suspend fun upload(path: String, length: Long, input: () -> InputStream, progress: (Float) -> Unit): JsonElement {
        val body = object : RequestBody() {
            override fun contentType(): MediaType = OCTET
            override fun contentLength() = length
            override fun writeTo(sink: BufferedSink) {
                input().source().use { src ->
                    var sent = 0L
                    val buf = okio.Buffer()
                    while (true) {
                        val n = src.read(buf, 64 * 1024)
                        if (n < 0) break
                        sink.write(buf, n); sent += n
                        if (length > 0) progress(sent.toFloat() / length)
                    }
                }
            }
        }
        return call(request(path, "POST", body), http.newBuilder().readTimeout(10, TimeUnit.MINUTES).build())
    }

    private suspend fun call(req: Request, client: OkHttpClient = http): JsonElement = withContext(Dispatchers.IO) {
        client.newCall(req).await().use { r ->
            val j = parse(r.body?.string())
            if (r.code == 401) { unpaired.tryEmit(Unit); throw ApiError(401, "This phone isn't paired any more.") }
            if (!r.isSuccessful) throw ApiError(r.code, j["error"].str.ifEmpty { "Your PC answered ${r.code}" })
            j
        }
    }

    // ---- live events (answers as they're written, "Allow?" questions, notes Ava changed, notifications) ----------
    data class Event(val type: String, val data: JsonElement?)
    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 256)
    val events: SharedFlow<Event> = _events
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected
    private var es: EventSource? = null
    private var wanted = 0
    private var retry = 1000L
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    /** Keep the event stream open while anyone wants it (the app on screen, or "Stay connected"). */
    @Synchronized fun want() { wanted++; if (es == null) connect() }
    @Synchronized fun release() { wanted = (wanted - 1).coerceAtLeast(0); if (wanted == 0) { es?.cancel(); es = null; _connected.value = false } }
    @Synchronized fun reconnect() { es?.cancel(); es = null; retry = 1000; if (wanted > 0) connect() }

    @Synchronized private fun connect() {
        if (!prefs.paired) return
        val req = Request.Builder().url(url("/api/events")).header("Authorization", "Bearer ${prefs.token}").header("Accept", "text/event-stream").build()
        es = EventSources.createFactory(sseHttp).newEventSource(req, object : EventSourceListener() {
            override fun onOpen(eventSource: EventSource, response: Response) { _connected.value = true; retry = 1000 }
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                val j = parse(data)
                _events.tryEmit(Event(j["type"].str, j["data"]))
            }
            override fun onClosed(eventSource: EventSource) = again(eventSource)
            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                if (response?.code == 401) unpaired.tryEmit(Unit)
                Log.i("Ava", "events: ${t?.message ?: response?.code}")
                again(eventSource)
            }
        })
    }

    private fun again(source: EventSource) {
        synchronized(this) {
            if (es !== source) return
            es = null
            _connected.value = false
            if (wanted == 0 || !prefs.paired) return
        }
        handler.postDelayed({ synchronized(this) { if (es == null && wanted > 0) connect() } }, retry)
        retry = (retry * 2).coerceAtMost(30_000)
    }

    companion object {
        fun parse(s: String?): JsonElement = try { if (s.isNullOrBlank()) JsonObject(emptyMap()) else JSON.parseToJsonElement(s) } catch (e: Exception) { JsonObject(emptyMap()) }

        /** Pairs with the PC from a pairing link (https://host/#pair=CODE). */
        suspend fun pair(link: String, name: String): Triple<String, String, String> = withContext(Dispatchers.IO) {
            val u = java.net.URI(link.trim())
            if (u.scheme != "https" && !(u.scheme == "http" && BuildConfigHelper.debug)) throw ApiError(0, "That isn't a pairing link. It starts with https:// and comes from Ava → Settings → Phone on your PC.")
            val code = (u.rawFragment ?: "").split('&').firstOrNull { it.startsWith("pair=") }?.removePrefix("pair=")
                ?: throw ApiError(0, "That link has no pairing code. Make a new one in Ava → Settings → Phone.")
            val base = "${u.scheme}://${u.rawAuthority}"
            val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
            val req = Request.Builder().url("$base/api/pair").post(obj("code" to java.net.URLDecoder.decode(code, "UTF-8"), "name" to name).toString().toRequestBody(JSON_TYPE)).build()
            client.newCall(req).await().use { r ->
                val j = parse(r.body?.string())
                if (!r.isSuccessful || j["token"].str.isEmpty()) throw ApiError(r.code, j["error"].str.ifEmpty { "Pairing failed (your PC answered ${r.code})." })
                Triple(base, j["token"].str, j["pc"].str)
            }
        }
    }
}

object BuildConfigHelper { var debug = false }

suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (!cont.isCancelled) cont.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) { cont.resume(response) }
    })
    cont.invokeOnCancellation { try { cancel() } catch (_: Throwable) {} }
}
