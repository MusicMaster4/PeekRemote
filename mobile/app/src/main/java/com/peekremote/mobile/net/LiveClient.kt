package com.peekremote.mobile.net

import android.graphics.Bitmap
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

data class LiveFrameState(
    val bitmap: Bitmap? = null,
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
    private data class IncomingFrame(val source: WebSocket, val bytes: ByteString)
    private val frameQueue = Channel<IncomingFrame>(capacity = 4)

    private val _frame = MutableStateFlow(LiveFrameState())
    val frame: StateFlow<LiveFrameState> = _frame.asStateFlow()

    private val _telemetry = MutableStateFlow(LiveTelemetry())
    val telemetry: StateFlow<LiveTelemetry> = _telemetry.asStateFlow()

    private val _clipboard = MutableSharedFlow<ClipboardPush>(extraBufferCapacity = 4)
    val clipboard: SharedFlow<ClipboardPush> = _clipboard.asSharedFlow()

    private val _privacy = MutableStateFlow(false)
    val privacy: StateFlow<Boolean> = _privacy.asStateFlow()

    private val _holdFeedback = MutableSharedFlow<Boolean>(extraBufferCapacity = 1)
    val holdFeedback: SharedFlow<Boolean> = _holdFeedback.asSharedFlow()
    private var holdId: Int? = null
    private var holdKeepAlive: Job? = null

    private val _authExpired = MutableSharedFlow<Unit>(replay = 1)
    val authExpired: SharedFlow<Unit> = _authExpired.asSharedFlow()

    @Volatile
    private var socket: WebSocket? = null
    @Volatile
    private var monitorId: Int = initialMonitor
    @Volatile
    private var resolution: String = initialResolution
    @Volatile
    private var fps: Int = initialFps

    @Volatile
    private var active = false
    private val inputId = AtomicInteger(1)
    private var reconnectJob: Job? = null
    private var backoffMs = 450L

    private var framesInWindow = 0
    private var bytesInWindow = 0L
    private var windowStartMs = System.currentTimeMillis()

    init {
        scope.launch {
            try {
                for ((source, bytes) in frameQueue) {
                    if (socket !== source) continue
                    try {
                        processBinaryFrame(source, bytes.toByteArray())
                    } catch (_: RuntimeException) {
                        // A decoder failure must not kill the sole consumer or crash the app.
                        buffer.release()
                        source.cancel()
                    }
                }
            } finally {
                buffer.release()
            }
        }
    }

    @Synchronized
    fun start() {
        if (active || !scope.isActive) return
        active = true
        backoffMs = 450L
        openSocket()
    }

    @Synchronized
    fun pause() {
        if (!active) return
        endLeftHold()
        active = false
        reconnectJob?.cancel()
        reconnectJob = null
        val old = socket
        socket = null
        old?.close(1000, "paused")
        _telemetry.value = _telemetry.value.copy(connected = false, statusText = "Paused")
    }

    @Synchronized
    fun forceReconnect() {
        if (!active) {
            start()
            return
        }
        endLeftHold()
        reconnectJob?.cancel()
        val old = socket
        socket = null
        old?.cancel()
        backoffMs = 450L
        openSocket()
    }

    @Synchronized
    fun close() {
        pause()
        scope.cancel()
        frameQueue.cancel()
        _frame.value = LiveFrameState()
    }

    fun updateConfig(newMonitor: Int = monitorId, newResolution: String = resolution, newFps: Int = fps) {
        if (newMonitor != monitorId) endLeftHold()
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
        if (!sent && active) {
            forceReconnect()
        }
    }

    fun requestKeyframe() {
        if (!sendJson(JSONObject().put("t", "keyframe")) && active) {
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

    @Synchronized
    fun beginLeftHold(x: Int, y: Int): Boolean {
        val ws = socket ?: return false
        if (holdId != null) return false
        val id = inputId.getAndIncrement()
        val down = JSONObject().put("t", "in").put("id", id).put("action", "mouse_down")
            .put("monitor_id", monitorId).put("x", x).put("y", y)
        if (!ws.send(down.toString())) return false
        holdId = id
        holdKeepAlive = scope.launch {
            while (isActive) {
                delay(1000)
                if (!ws.send("""{"t":"hold_alive"}""")) break
            }
        }
        return true
    }

    @Synchronized
    fun endLeftHold() {
        if (holdId == null) return
        holdId = null
        holdKeepAlive?.cancel()
        holdKeepAlive = null
        sendJson(JSONObject().put("t", "in").put("action", "mouse_up"))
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

    // Called under the lifecycle lock. OkHttp accepts HTTP(S) URLs for WebSocket handshakes.
    private fun openSocket() {
        if (!active) return
        _telemetry.value = _telemetry.value.copy(
            connected = false,
            statusText = "Connecting…",
            isError = false,
        )
        val req = try {
            val url = baseUrl.trimEnd('/').toHttpUrl().newBuilder()
                .addPathSegments("api/live")
                .addQueryParameter("monitor", monitorId.toString())
                .addQueryParameter("resolution", resolution)
                .addQueryParameter("fps", fps.toString())
                .addQueryParameter("level", "2")
                .addQueryParameter("proto", "2")
                .build()
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $deviceToken")
                .header("User-Agent", PeekApiClient.userAgent())
                .build()
        } catch (_: IllegalArgumentException) {
            active = false
            _telemetry.value = LiveTelemetry(statusText = "Invalid saved computer. Pair again.", isError = true)
            return
        }

        socket = PeekApiClient.httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                synchronized(this@LiveClient) {
                    if (socket !== webSocket) return
                    backoffMs = 450L
                    _telemetry.value = _telemetry.value.copy(
                        connected = true,
                        statusText = "Live",
                        isError = false,
                    )
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (socket !== webSocket) return
                // Frames are deltas. Dropping any one would corrupt subsequent images
                // and leave an unacknowledged frame in the server's send window.
                if (!frameQueue.trySend(IncomingFrame(webSocket, bytes)).isSuccess) webSocket.cancel()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (socket !== webSocket) return
                try {
                    val obj = JSONObject(text)
                    when (obj.optString("t")) {
                        "in_ok", "in_err" -> synchronized(this@LiveClient) {
                            // A late reply from an earlier gesture must not vibrate the phone.
                            if (socket === webSocket && holdId == obj.optInt("id")) {
                                val accepted = obj.optString("t") == "in_ok"
                                if (!accepted) endLeftHold()
                                _holdFeedback.tryEmit(accepted)
                            }
                        }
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
                disconnected(webSocket, code == 4401, "Reconnecting…")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                disconnected(webSocket, response?.code == 401 || response?.code == 403, "Connection lost · retrying…")
            }
        })
    }

    @Synchronized
    private fun disconnected(source: WebSocket, unauthorized: Boolean, status: String) {
        // Late close/error callbacks from a replaced socket must not start a second
        // stream, drop the current session, or overwrite its connection status.
        if (socket !== source) return
        socket = null
        endLeftHold()
        if (unauthorized) {
            active = false
            _telemetry.value = LiveTelemetry(statusText = "Device removed or unauthorized", isError = true)
            _authExpired.tryEmit(Unit)
            return
        }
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
            synchronized(this@LiveClient) {
                if (isActive && active && socket == null) openSocket()
            }
        }
    }

    private fun processBinaryFrame(source: WebSocket, bytes: ByteArray) {
        val packet = LiveProtocol.parseV2(bytes)
        if (packet == null) {
            buffer.release()
            source.send("""{"t":"keyframe"}""")
            source.send("ack")
            return
        }
        val h = packet.header
        if (h.isHeartbeat || packet.patches.isEmpty()) {
            source.send("a${h.seq}")
            return
        }

        val bitmap = buffer.applyPacket(bytes, packet)
        if (bitmap == null) {
            buffer.release()
            source.send("""{"t":"keyframe"}""")
        }
        source.send("a${h.seq}")
        if (bitmap != null) publish(source, bitmap, h, bytes.size)
    }

    @Synchronized
    private fun publish(source: WebSocket, bitmap: Bitmap, h: FrameHeaderV2, size: Int) {
        if (socket !== source) return
        _frame.value = LiveFrameState(
            bitmap = bitmap,
            width = h.width,
            height = h.height,
            monitorWidth = h.monitorWidth,
            monitorHeight = h.monitorHeight,
            monitorId = h.monitorId,
            isCrisp = h.isCrisp,
        )

        framesInWindow += 1
        bytesInWindow += size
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
