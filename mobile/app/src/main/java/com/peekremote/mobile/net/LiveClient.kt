package com.peekremote.mobile.net

import android.graphics.Bitmap
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class LiveFrameState(
    val bitmap: Bitmap? = null,
    val frameTick: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val monitorWidth: Int = 0,
    val monitorHeight: Int = 0,
    val monitorId: Int = 1,
    val isCrisp: Boolean = false,
)

data class LiveTelemetry(
    val connected: Boolean = false,
    val statusText: String = "Connecting…",
    val isError: Boolean = false,
    val fps: Int = 0,
    val kbps: Int = 0,
    val quality: Int = 0,
    val isCrisp: Boolean = false,
)

data class ClipboardPush(
    val text: String,
    val hash: String,
)

class LiveClient(
    private val baseUrl: String,
    private val deviceToken: String,
    initialMonitor: Int = 1,
    initialResolution: String = "auto",
    initialFps: Int = 24,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val buffer = ScreenBuffer()
    private val frameQueue = Channel<ByteArray>(capacity = 4)

    private val _frame = MutableStateFlow(LiveFrameState())
    val frame: StateFlow<LiveFrameState> = _frame.asStateFlow()

    private val _telemetry = MutableStateFlow(LiveTelemetry())
    val telemetry: StateFlow<LiveTelemetry> = _telemetry.asStateFlow()

    private val _clipboard = MutableSharedFlow<ClipboardPush>(extraBufferCapacity = 4)
    val clipboard: SharedFlow<ClipboardPush> = _clipboard.asSharedFlow()

    private val _privacy = MutableStateFlow(false)
    val privacy: StateFlow<Boolean> = _privacy.asStateFlow()

    private val _authExpired = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val authExpired: SharedFlow<Unit> = _authExpired.asSharedFlow()

    @Volatile
    private var socket: WebSocket? = null
    @Volatile
    private var monitorId: Int = initialMonitor
    @Volatile
    private var resolution: String = initialResolution
    @Volatile
    private var fps: Int = initialFps

    private val active = AtomicBoolean(false)
    private val inputId = AtomicInteger(1)
    private var reconnectJob: Job? = null
    private var backoffMs = 450L

    private var framesInWindow = 0
    private var bytesInWindow = 0L
    private var windowStartMs = System.currentTimeMillis()
    private var tick = 0L

    init {
        scope.launch {
            for (raw in frameQueue) {
                processBinaryFrame(raw)
            }
        }
    }

    fun start() {
        if (active.getAndSet(true)) return
        backoffMs = 450L
        openSocket()
    }

    fun pause() {
        if (!active.getAndSet(false)) return
        reconnectJob?.cancel()
        reconnectJob = null
        socket?.close(1000, "paused")
        socket = null
        _telemetry.value = _telemetry.value.copy(connected = false, statusText = "Paused")
    }

    fun forceReconnect() {
        if (!active.get()) {
            start()
            return
        }
        reconnectJob?.cancel()
        socket?.cancel()
        socket = null
        backoffMs = 450L
        openSocket()
    }

    fun close() {
        active.set(false)
        reconnectJob?.cancel()
        socket?.close(1000, "closed")
        socket = null
        frameQueue.close()
        buffer.release()
        scope.cancel()
    }

    fun updateConfig(newMonitor: Int = monitorId, newResolution: String = resolution, newFps: Int = fps) {
        monitorId = newMonitor
        resolution = newResolution
        fps = newFps
        val sent = sendJson(
            JSONObject().apply {
                put("t", "cfg")
                put("monitor", newMonitor)
                put("resolution", newResolution)
                put("fps", newFps)
            }
        )
        if (!sent && active.get()) {
            forceReconnect()
        }
    }

    fun requestKeyframe() {
        if (!sendJson(JSONObject().put("t", "keyframe")) && active.get()) {
            forceReconnect()
        }
    }

    fun setPrivacy(enabled: Boolean) {
        sendJson(JSONObject().apply {
            put("t", "privacy")
            put("enabled", enabled)
        })
    }

    fun readClipboardNow() {
        sendJson(JSONObject().put("t", "clip_read"))
    }

    fun sendInput(payload: JSONObject): Boolean {
        val msg = JSONObject(payload.toString()).apply {
            put("t", "in")
            put("id", inputId.getAndIncrement())
            if (!has("monitor_id")) put("monitor_id", monitorId)
        }
        return sendJson(msg)
    }

    private fun sendJson(obj: JSONObject): Boolean {
        val ws = socket ?: return false
        return try {
            ws.send(obj.toString())
        } catch (_: Exception) {
            false
        }
    }

    private fun buildWsUrl(): String {
        val clean = baseUrl.trimEnd('/')
        val wsBase = when {
            clean.startsWith("https://") -> "wss://" + clean.removePrefix("https://")
            clean.startsWith("http://") -> "ws://" + clean.removePrefix("http://")
            else -> "wss://$clean"
        }
        return Uri.parse("$wsBase/api/live").buildUpon()
            .appendQueryParameter("monitor", monitorId.toString())
            .appendQueryParameter("resolution", resolution)
            .appendQueryParameter("fps", fps.toString())
            .appendQueryParameter("level", "2")
            .appendQueryParameter("proto", "2")
            .build()
            .toString()
    }

    private fun openSocket() {
        if (!active.get()) return
        _telemetry.value = _telemetry.value.copy(
            connected = false,
            statusText = "Connecting…",
            isError = false,
        )
        val req = Request.Builder()
            .url(buildWsUrl())
            .header("Authorization", "Bearer $deviceToken")
            .header("User-Agent", PeekApiClient.userAgent())
            .build()

        socket = PeekApiClient.httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                backoffMs = 450L
                _telemetry.value = _telemetry.value.copy(
                    connected = true,
                    statusText = "Live",
                    isError = false,
                )
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val arr = bytes.toByteArray()
                if (!frameQueue.trySend(arr).isSuccess) {
                    // Backpressure fallback: drop oldest queued undecoded frame if overwhelmed
                    frameQueue.tryReceive()
                    frameQueue.trySend(arr)
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val obj = JSONObject(text)
                    when (obj.optString("t")) {
                        "clip" -> {
                            if (obj.optBoolean("enabled", false)) {
                                val clipText = obj.optString("text", "")
                                val hash = obj.optString("hash", "")
                                if (clipText.isNotBlank()) {
                                    _clipboard.tryEmit(ClipboardPush(clipText, hash))
                                }
                            }
                        }
                        "privacy" -> {
                            _privacy.value = obj.optBoolean("enabled", false)
                        }
                    }
                } catch (_: Exception) {
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (socket === webSocket) socket = null
                if (code == 4401) {
                    active.set(false)
                    _telemetry.value = LiveTelemetry(
                        connected = false,
                        statusText = "Device removed or unauthorized",
                        isError = true,
                    )
                    _authExpired.tryEmit(Unit)
                    return
                }
                scheduleReconnect("Reconnecting…")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (socket === webSocket) socket = null
                if (response?.code == 401 || response?.code == 403) {
                    active.set(false)
                    _authExpired.tryEmit(Unit)
                    return
                }
                scheduleReconnect("Connection lost · retrying…")
            }
        })
    }

    private fun scheduleReconnect(status: String) {
        if (!active.get()) return
        _telemetry.value = _telemetry.value.copy(
            connected = false,
            statusText = status,
            isError = true,
        )
        reconnectJob?.cancel()
        val wait = backoffMs
        backoffMs = (backoffMs * 1.7).toLong().coerceAtMost(5000L)
        reconnectJob = scope.launch {
            delay(wait)
            if (active.get()) openSocket()
        }
    }

    private fun processBinaryFrame(bytes: ByteArray) {
        val packet = LiveProtocol.parseV2(bytes) ?: return
        val h = packet.header

        if (h.isHeartbeat || packet.patches.isEmpty()) {
            socket?.send("a${h.seq}")
            return
        }

        val bitmap = buffer.applyPacket(bytes, packet)
        if (bitmap == null) {
            // Geometry changed without a full frame; ask server for keyframe
            sendJson(JSONObject().put("t", "keyframe"))
            socket?.send("a${h.seq}")
            return
        }

        // Send compact 4-byte ACK immediately after compositing so pipeline runs at full speed
        socket?.send("a${h.seq}")

        tick += 1
        _frame.value = LiveFrameState(
            bitmap = bitmap,
            frameTick = tick,
            width = h.width,
            height = h.height,
            monitorWidth = h.monitorWidth,
            monitorHeight = h.monitorHeight,
            monitorId = h.monitorId,
            isCrisp = h.isCrisp,
        )

        framesInWindow += 1
        bytesInWindow += bytes.size
        val now = System.currentTimeMillis()
        if (now - windowStartMs >= 850L) {
            val dtSec = ((now - windowStartMs).coerceAtLeast(1L)) / 1000.0
            _telemetry.value = _telemetry.value.copy(
                connected = true,
                statusText = "Live",
                isError = false,
                fps = (framesInWindow / dtSec).toInt(),
                kbps = (bytesInWindow / 1024.0 / dtSec).toInt(),
                quality = h.quality,
                isCrisp = h.isCrisp,
            )
            framesInWindow = 0
            bytesInWindow = 0L
            windowStartMs = now
        }
    }
}
