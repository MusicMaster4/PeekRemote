package com.peekremote.mobile.ui.live

import android.content.ClipData
import android.content.ClipboardManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.peekremote.mobile.data.LivePreferences
import com.peekremote.mobile.data.SavedHost
import com.peekremote.mobile.net.LiveClient
import com.peekremote.mobile.net.MonitorInfo
import com.peekremote.mobile.net.PeekApiClient
import com.peekremote.mobile.net.SessionItem
import com.peekremote.mobile.ui.theme.PeekColors
import com.peekremote.mobile.updater.UpdateState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

private const val MIN_ZOOM = 1f
private const val MAX_ZOOM = 6f

private data class ClickRipple(val x: Float, val y: Float, val id: Long)

@Composable
fun LiveScreen(
    host: SavedHost,
    allHosts: List<SavedHost>,
    initialMonitors: List<MonitorInfo>,
    prefs: LivePreferences,
    updateState: UpdateState,
    onPrefsChange: (LivePreferences) -> Unit,
    onSelectHost: (SavedHost) -> Unit,
    onRemoveHost: (SavedHost) -> Unit,
    onAddComputer: () -> Unit,
    onAuthExpired: () -> Unit,
    onCheckUpdates: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onInstallUpdate: () -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var monitors by remember(host.id) { mutableStateOf(initialMonitors) }
    var monitorId by remember(host.id) { mutableIntStateOf(initialMonitors.firstOrNull()?.id ?: 1) }
    var liveEnabled by remember(host.id) { mutableStateOf(true) }
    var dockVisible by remember { mutableStateOf(false) }
    var showOptions by remember { mutableStateOf(false) }
    var showSessions by remember { mutableStateOf(false) }
    var sessions by remember { mutableStateOf<List<SessionItem>?>(null) }
    var sessionsError by remember { mutableStateOf<String?>(null) }

    // Mouse control state
    var tab by remember { mutableStateOf("mouse") }
    var mouseAction by remember { mutableStateOf("click") }
    var mouseButton by remember { mutableStateOf("left") }
    var doubleClick by remember { mutableStateOf(false) }
    var dragStart by remember { mutableStateOf<Offset?>(null) }

    val touchpad = dockVisible && tab == "mouse" && mouseAction == "touchpad"
    val compactPad = touchpad && windowHeightDp() < 480
    val direct = prefs.directTap && !touchpad
    val showAim = dockVisible && !direct && tab == "mouse"

    // Viewport transform & crosshair fractional state [0..1]
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var aimFx by remember { mutableFloatStateOf(0.5f) }
    var aimFy by remember { mutableFloatStateOf(0.5f) }

    // Toast / transient status & click ripple
    var toastText by remember { mutableStateOf<String?>(null) }
    var ripple by remember { mutableStateOf<ClickRipple?>(null) }
    val rippleProgress = remember { Animatable(0f) }

    val client = remember(host.id) {
        LiveClient(
            baseUrl = host.baseUrl,
            deviceToken = host.deviceToken,
            initialMonitor = monitorId,
            initialResolution = prefs.resolution,
            initialFps = prefs.fps,
        )
    }

    val frameState by client.frame.collectAsState()
    val telemetry by client.telemetry.collectAsState()
    val privacyOn by client.privacy.collectAsState()

    fun showToast(msg: String) {
        toastText = msg
        scope.launch {
            delay(2200)
            if (toastText == msg) toastText = null
        }
    }

    fun emitRipple(sx: Float, sy: Float) {
        val next = ClickRipple(sx, sy, System.nanoTime())
        ripple = next
        scope.launch {
            rippleProgress.snapTo(0f)
            rippleProgress.animateTo(1f, animationSpec = tween(360))
            if (ripple?.id == next.id) ripple = null
        }
    }

    // Refresh host session metadata (monitors, OS, owner) on mount
    LaunchedEffect(host.id) {
        try {
            val resumed = PeekApiClient.resumeSession(host.baseUrl, host.deviceToken)
            if (resumed.monitors.isNotEmpty()) {
                monitors = resumed.monitors
            }
        } catch (_: Exception) {
        }
    }

    // Lifecycle observers immediately receive ON_RESUME when mounted in a resumed activity.
    // Starting separately here used to open several competing streams at launch.
    DisposableEffect(lifecycleOwner, client) {
        val lifecycle = lifecycleOwner.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> if (liveEnabled) client.start()
                Lifecycle.Event.ON_PAUSE -> client.pause()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        val cm = context.getSystemService(ConnectivityManager::class.java)
        var network = cm?.activeNetwork
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(next: Network) {
                if (network == next) return
                network = next
                if (liveEnabled && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    client.forceReconnect()
                }
            }
        }
        runCatching { cm?.registerDefaultNetworkCallback(cb, Handler(Looper.getMainLooper())) }
        onDispose {
            runCatching { cm?.unregisterNetworkCallback(cb) }
            lifecycle.removeObserver(observer)
            client.close()
        }
    }

    // Collect real-time clipboard pushes -> write directly to Android ClipboardManager
    LaunchedEffect(client) {
        client.clipboard.collect { clip ->
            try {
                val cm = context.getSystemService(ClipboardManager::class.java) ?: return@collect
                cm.setPrimaryClip(ClipData.newPlainText("Peek Remote", clip.text))
                showToast("Copied from PC")
            } catch (_: RuntimeException) {
                showToast("Clipboard unavailable")
            }
        }
    }

    LaunchedEffect(client) {
        client.holdFeedback.collect { accepted ->
            if (accepted) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            else showToast("Cannot hold. Check the PC app is up to date.")
        }
    }

    // Collect auth expiration
    LaunchedEffect(client) {
        client.authExpired.collect { onAuthExpired() }
    }

    // Compute fitted image rectangle inside viewport (before pan/zoom)
    fun imageRect(): Pair<Offset, Offset>? {
        val vw = viewportSize.width.toFloat()
        val vh = viewportSize.height.toFloat()
        val iw = frameState.width.toFloat()
        val ih = frameState.height.toFloat()
        if (vw <= 0f || vh <= 0f || iw <= 0f || ih <= 0f) return null
        val fit = min(vw / iw, vh / ih)
        val drawW = iw * fit * scale
        val drawH = ih * fit * scale
        val left = (vw - drawW) / 2f + panX
        val top = (vh - drawH) / 2f + panY
        return Offset(left, top) to Offset(drawW, drawH)
    }

    fun clampPan(s: Float, x: Float, y: Float): Pair<Float, Float> {
        val vw = viewportSize.width.toFloat()
        val vh = viewportSize.height.toFloat()
        val iw = frameState.width.toFloat()
        val ih = frameState.height.toFloat()
        if (vw <= 0f || vh <= 0f || iw <= 0f || ih <= 0f) return 0f to 0f
        val fit = min(vw / iw, vh / ih)
        val maxX = ((iw * fit * s - vw) / 2f).coerceAtLeast(0f)
        val maxY = ((ih * fit * s - vh) / 2f).coerceAtLeast(0f)
        return x.coerceIn(-maxX, maxX) to y.coerceIn(-maxY, maxY)
    }

    fun resetZoom() {
        scale = 1f
        panX = 0f
        panY = 0f
    }

    fun fractionToMonitorXY(fx: Float, fy: Float): Pair<Int, Int>? {
        if (frameState.monitorId != monitorId || frameState.bitmap == null) return null
        val mw = if (frameState.monitorWidth > 0) frameState.monitorWidth else frameState.width
        val mh = if (frameState.monitorHeight > 0) frameState.monitorHeight else frameState.height
        if (mw <= 0 || mh <= 0) return null
        return ((fx * (mw - 1)).roundToInt().coerceIn(0, mw - 1)) to
            ((fy * (mh - 1)).roundToInt().coerceIn(0, mh - 1))
    }

    fun dispatchInput(payload: JSONObject, feedback: String? = null) {
        payload.put("monitor_id", monitorId)
        val sentOverWs = client.sendInput(payload)
        if (!sentOverWs) {
            scope.launch {
                try {
                    PeekApiClient.sendHttpInput(host.baseUrl, host.deviceToken, payload)
                } catch (_: Exception) {
                    showToast("Command failed")
                }
            }
        }
        if (!feedback.isNullOrBlank()) showToast(feedback)
    }

    fun sendClickAt(fx: Float, fy: Float, btn: String = mouseButton, dbl: Boolean = doubleClick) {
        val xy = fractionToMonitorXY(fx, fy) ?: return
        imageRect()?.let { (origin, size) ->
            emitRipple(origin.x + fx * size.x, origin.y + fy * size.y)
        }
        dispatchInput(
            JSONObject().apply {
                put("action", "click")
                put("x", xy.first)
                put("y", xy.second)
                put("button", btn)
                put("double", dbl)
            }
        )
    }

    fun moveTouchpad(delta: Offset, send: Boolean) {
        val (_, extent) = imageRect() ?: return
        aimFx = (aimFx + delta.x / extent.x).coerceIn(0f, 1f)
        aimFy = (aimFy + delta.y / extent.y).coerceIn(0f, 1f)
        // Follow the aim through a zoomed desktop, including its edges.
        val (x, y) = clampPan(scale, (.5f - aimFx) * extent.x, (.5f - aimFy) * extent.y)
        panX = x
        panY = y
        if (!send || !telemetry.connected) return
        val xy = fractionToMonitorXY(aimFx, aimFy) ?: return
        // Never queue stale pointer positions as asynchronous HTTP retries.
        client.sendInput(JSONObject().apply {
            put("action", "move")
            put("monitor_id", monitorId)
            put("x", xy.first)
            put("y", xy.second)
        })
    }

    fun sendPrimaryMouseAction() {
        if (mouseAction == "drag") {
            val start = dragStart
            if (start == null) {
                dragStart = Offset(aimFx, aimFy)
                showToast("Start marked · move aim to drop")
                return
            }
            val from = fractionToMonitorXY(start.x, start.y) ?: return
            val to = fractionToMonitorXY(aimFx, aimFy) ?: return
            dragStart = null
            dispatchInput(
                JSONObject().apply {
                    put("action", "drag")
                    put("x", from.first)
                    put("y", from.second)
                    put("x2", to.first)
                    put("y2", to.second)
                    put("button", mouseButton)
                    put("duration_ms", 380)
                },
                feedback = "Dragged",
            )
            return
        }
        sendClickAt(aimFx, aimFy, mouseButton, doubleClick)
    }

    fun loadSessions() {
        scope.launch {
            sessionsError = null
            try {
                sessions = PeekApiClient.listSessions(host.baseUrl, host.deviceToken)
            } catch (e: Exception) {
                sessionsError = e.message ?: "Failed to load sessions"
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PeekColors.Mount),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            val viewport =
                Modifier
                    .fillMaxSize()
                    .then(when {
                        compactPad -> Modifier.statusBarsPadding()
                            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))
                        touchpad -> Modifier.statusBarsPadding().padding(top = 52.dp)
                        else -> Modifier
                    })
                    .clipToBounds()
                    .onSizeChanged { viewportSize = it }
                    .pointerInput(dockVisible, direct, showAim, touchpad, monitorId, mouseButton) {
                        var lastTapTime = 0L
                        var lastTapOffset = Offset.Zero
                        awaitEachGesture {
                            val firstDown = awaitFirstDown()
                            val downPos = firstDown.position
                            var totalMove = 0f
                            var multiTouch = false
                            var lastSingle = downPos
                            val downAt = firstDown.uptimeMillis

                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.changes.any { it.isConsumed }) return@awaitEachGesture
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break

                                if (pressed.size >= 2) {
                                    multiTouch = true
                                    val z = event.calculateZoom()
                                    val p = event.calculatePan()
                                    val c = event.calculateCentroid()
                                    if (!c.x.isFinite() || !c.y.isFinite() || !z.isFinite()) continue
                                    val nextScale = (scale * z).coerceIn(MIN_ZOOM, MAX_ZOOM)
                                    val ratio = nextScale / scale
                                    val cx = c.x - viewportSize.width / 2f
                                    val cy = c.y - viewportSize.height / 2f
                                    val nextPanX = panX * ratio + cx * (1f - ratio) + p.x
                                    val nextPanY = panY * ratio + cy * (1f - ratio) + p.y
                                    val (clampedX, clampedY) = clampPan(nextScale, nextPanX, nextPanY)
                                    scale = nextScale
                                    panX = clampedX
                                    panY = clampedY
                                    pressed.forEach { if (it.positionChanged()) it.consume() }
                                } else if (!multiTouch) {
                                    val cur = pressed.first().position
                                    val dx = cur.x - lastSingle.x
                                    val dy = cur.y - lastSingle.y
                                    lastSingle = cur
                                    totalMove += hypot(dx, dy)

                                    if (showAim && !touchpad) {
                                        // Precision relative aim joystick
                                        imageRect()?.let { (_, sz) ->
                                            if (sz.x > 0f && sz.y > 0f) {
                                                aimFx = (aimFx + dx / sz.x).coerceIn(0f, 1f)
                                                aimFy = (aimFy + dy / sz.y).coerceIn(0f, 1f)
                                            }
                                        }
                                        pressed.first().consume()
                                    } else if (scale > 1.01f) {
                                        // Pan zoomed screen
                                        val (cx, cy) = clampPan(scale, panX + dx, panY + dy)
                                        panX = cx
                                        panY = cy
                                        pressed.first().consume()
                                    }
                                }
                            }

                            // Handle tap release
                            if (!multiTouch && totalMove < viewConfiguration.touchSlop) {
                                val now = currentEvent.changes.first().uptimeMillis
                                val isDoubleTap = (now - lastTapTime < 280L) &&
                                    hypot(downPos.x - lastTapOffset.x, downPos.y - lastTapOffset.y) < 42f

                                if (direct) {
                                    imageRect()?.let { (orig, sz) ->
                                        val fx = (downPos.x - orig.x) / sz.x
                                        val fy = (downPos.y - orig.y) / sz.y
                                        if (fx !in 0f..1f || fy !in 0f..1f) return@let
                                        aimFx = fx
                                        aimFy = fy
                                        val held = now - downAt >= viewConfiguration.longPressTimeoutMillis
                                        haptic.performHapticFeedback(if (held) HapticFeedbackType.LongPress else HapticFeedbackType.TextHandleMove)
                                        // Each tap sends one click. The OS combines consecutive clicks.
                                        sendClickAt(fx, fy, btn = if (held) "right" else mouseButton, dbl = false)
                                    }
                                    lastTapTime = if (isDoubleTap) 0L else now
                                    lastTapOffset = downPos
                                } else if (!dockVisible && isDoubleTap) {
                                    // Double-tap toggles 100% <-> 240% zoom at tap point
                                    if (scale > 1.08f) {
                                        resetZoom()
                                    } else {
                                        val target = 2.4f
                                        val cx = downPos.x - viewportSize.width / 2f
                                        val cy = downPos.y - viewportSize.height / 2f
                                        val (px, py) = clampPan(target, cx * (1f - target), cy * (1f - target))
                                        scale = target
                                        panX = px
                                        panY = py
                                    }
                                    lastTapTime = 0L
                                } else {
                                    lastTapTime = now
                                    lastTapOffset = downPos
                                }
                            }
                        }
                    }

            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                Box(viewport) {
                    val bmp = frameState.bitmap
                    if (bmp != null && frameState.monitorId == monitorId) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val rect = imageRect() ?: return@Canvas
                            val (origin, sz) = rect
                            val image = bmp.asImageBitmap()
                            drawImage(
                                image = image,
                                dstOffset = IntOffset(origin.x.roundToInt(), origin.y.roundToInt()),
                                dstSize = IntSize(sz.x.roundToInt().coerceAtLeast(1), sz.y.roundToInt().coerceAtLeast(1)),
                            )

                            // Optical precision crosshair (when dock is open and in Aim mode)
                            if (showAim) {
                                val cx = origin.x + aimFx * sz.x
                                val cy = origin.y + aimFy * sz.y
                                drawLine(
                                    color = PeekColors.Ink.copy(alpha = 0.45f),
                                    start = Offset(0f, cy),
                                    end = Offset(size.width, cy),
                                    strokeWidth = 1.dp.toPx(),
                                )
                                drawLine(
                                    color = PeekColors.Ink.copy(alpha = 0.45f),
                                    start = Offset(cx, 0f),
                                    end = Offset(cx, size.height),
                                    strokeWidth = 1.dp.toPx(),
                                )
                                drawCircle(
                                    color = PeekColors.Ink.copy(alpha = 0.25f),
                                    radius = 7.dp.toPx(),
                                    center = Offset(cx, cy),
                                    style = Stroke(width = 1.5.dp.toPx()),
                                )

                                if (touchpad) {
                                    drawClickPreview(image, Offset(aimFx, aimFy), Offset(cx, cy), sz.x)
                                }

                                dragStart?.let { ds ->
                                    val sx = origin.x + ds.x * sz.x
                                    val sy = origin.y + ds.y * sz.y
                                    drawLine(
                                        color = PeekColors.Ink.copy(alpha = 0.72f),
                                        start = Offset(sx, sy),
                                        end = Offset(cx, cy),
                                        strokeWidth = 1.5.dp.toPx(),
                                    )
                                    drawCircle(
                                        color = PeekColors.Ink,
                                        radius = 9.dp.toPx(),
                                        center = Offset(sx, sy),
                                        style = Stroke(width = 1.8.dp.toPx()),
                                    )
                                }
                            }

                            // Click shockwave ripple
                            ripple?.let { r ->
                                val p = rippleProgress.value
                                drawCircle(
                                    color = PeekColors.Ink.copy(alpha = (1f - p) * 0.9f),
                                    radius = (6f + p * 26f).dp.toPx(),
                                    center = Offset(r.x, r.y),
                                    style = Stroke(width = (2f * (1f - p * 0.6f)).dp.toPx()),
                                )
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                color = PeekColors.Ink,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(28.dp),
                            )
                            Text(
                                text = telemetry.statusText.uppercase(),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                letterSpacing = 1.6.sp,
                                color = PeekColors.Muted,
                            )
                        }
                    }
                }

                // Leave the remote desktop and magnifier clear on small screens.
                if (!compactPad) Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = 0.88f), Color.Black.copy(alpha = 0.42f), Color.Transparent)
                            )
                        )
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Host title + live dot
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            modifier = Modifier
                                .weight(1f)
                                .clickable { showOptions = true },
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            telemetry.isError -> PeekColors.Danger
                                            telemetry.connected -> PeekColors.Ok
                                            else -> PeekColors.Faint
                                        }
                                    )
                            )
                            Text(
                                text = host.name.uppercase(),
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp,
                                letterSpacing = 1.3.sp,
                                color = PeekColors.Ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        // Compact action buttons
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (host.isOwner) {
                                HudIconBtn(Icons.Rounded.People, "Sessions", false) {
                                    showSessions = true
                                    loadSessions()
                                }
                            }
                            HudIconBtn(Icons.Rounded.Settings, "Options", showOptions) {
                                showOptions = true
                            }
                            Box(
                                modifier = Modifier
                                    .height(36.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(Color.Black.copy(alpha = 0.55f))
                                    .border(1.dp, PeekColors.Line, RoundedCornerShape(3.dp))
                                    .clickable { resetZoom() }
                                    .padding(horizontal = 9.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "${(scale * 100).roundToInt()}%",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    color = PeekColors.Silver,
                                )
                            }
                            HudIconBtn(Icons.Rounded.Refresh, "Refresh crisp frame", false) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                client.requestKeyframe()
                            }
                            HudIconBtn(
                                icon = if (liveEnabled) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                desc = if (liveEnabled) "Pause live" else "Resume live",
                                active = liveEnabled,
                            ) {
                                liveEnabled = !liveEnabled
                                if (liveEnabled) client.start() else client.pause()
                            }
                            if (host.isOwner) {
                                HudIconBtn(Icons.Rounded.Lock, "Privacy mode", privacyOn) {
                                    client.setPrivacy(!privacyOn)
                                }
                            }
                        }
                    }

                    if (!touchpad || telemetry.isError || toastText != null) Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val metrics = if (telemetry.connected) {
                            buildString {
                                append(telemetry.statusText)
                                if (telemetry.fps > 0) append(" · ${telemetry.fps} FPS")
                                if (telemetry.kbps > 0) append(" · ${telemetry.kbps} KB/s")
                                if (telemetry.isCrisp) append(" · HD")
                                if (direct) append(" · DIRECT")
                            }
                        } else {
                            telemetry.statusText
                        }
                        Text(
                            text = toastText ?: metrics,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            letterSpacing = 0.8.sp,
                            color = if (toastText != null) PeekColors.Ink else PeekColors.Silver,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (showAim && !touchpad) {
                            val xy = fractionToMonitorXY(aimFx, aimFy)
                            if (xy != null) {
                                Text(
                                    text = "${xy.first}, ${xy.second}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = PeekColors.Muted,
                                )
                            }
                        }
                    }

                    // Non-intrusive update banner when a newer APK is available on this branch channel
                    if (!touchpad && (updateState is UpdateState.Available || updateState is UpdateState.Ready)) {
                        val label = when (updateState) {
                            is UpdateState.Ready -> "Update v${updateState.info.version} ready · Tap to install"
                            is UpdateState.Available -> "Update v${updateState.info.version} (${updateState.info.channel}) available"
                            else -> ""
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .background(PeekColors.PanelSolid)
                                .border(1.dp, PeekColors.Ink.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                                .clickable {
                                    if (updateState is UpdateState.Ready) onInstallUpdate() else onDownloadUpdate()
                                }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = PeekColors.Ink, modifier = Modifier.size(16.dp))
                            Text(label, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp, color = PeekColors.Ink, modifier = Modifier.weight(1f))
                            Text(
                                text = if (updateState is UpdateState.Ready) "INSTALL" else "UPDATE",
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp,
                                color = PeekColors.OnInk,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(PeekColors.Ink)
                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                            )
                        }
                    }
                }

                // Floating "Controls" pill when dock is hidden
                androidx.compose.animation.AnimatedVisibility(
                    visible = !dockVisible,
                    enter = fadeIn(tween(180)) + slideInVertically(spring(dampingRatio = 0.78f)) { it / 2 },
                    exit = fadeOut(tween(120)) + slideOutVertically { it / 2 },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 14.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(PeekColors.PanelSolid)
                            .border(1.dp, PeekColors.LineStrong, CircleShape)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                dockVisible = true
                            }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = null, tint = PeekColors.Ink, modifier = Modifier.size(17.dp))
                        Text(
                            text = "CONTROLS",
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.sp,
                            letterSpacing = 1.8.sp,
                            color = PeekColors.Ink,
                        )
                    }
                }
            }

            // Collapsible Spring Control Dock
            AnimatedVisibility(
                visible = dockVisible,
                enter = slideInVertically(
                    animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)
                ) { it } + fadeIn(tween(150)),
                exit = slideOutVertically(tween(190)) { it } + fadeOut(tween(130)),
            ) {
                ControlDock(
                    hostOs = host.hostOs,
                    tab = tab,
                    onTabChange = { tab = it },
                    padEnabled = touchpad && !showOptions && !showSessions &&
                        liveEnabled && telemetry.connected && frameState.bitmap != null &&
                        frameState.monitorId == monitorId,
                    onPadMove = ::moveTouchpad,
                    onPadHold = {
                        val xy = fractionToMonitorXY(aimFx, aimFy)
                        xy != null && client.beginLeftHold(xy.first, xy.second)
                    },
                    onPadRelease = client::endLeftHold,
                    onPadClick = { button -> sendClickAt(aimFx, aimFy, button, false) },
                    mouseAction = mouseAction,
                    onMouseActionChange = { mouseAction = it },
                    mouseButton = mouseButton,
                    onMouseButtonChange = { mouseButton = it },
                    doubleClick = doubleClick,
                    onDoubleClickChange = { doubleClick = it },
                    directTap = prefs.directTap,
                    onDirectTapChange = { onPrefsChange(prefs.copy(directTap = it)) },
                    hasDragStart = dragStart != null,
                    onClearDragStart = { dragStart = null },
                    onPrimaryMouseAction = ::sendPrimaryMouseAction,
                    onScroll = { dy ->
                        val xy = fractionToMonitorXY(aimFx, aimFy) ?: return@ControlDock
                        dispatchInput(
                            JSONObject().apply {
                                put("action", "scroll")
                                put("x", xy.first)
                                put("y", xy.second)
                                put("dy", dy)
                            }
                        )
                    },
                    onHotkey = { keys, label ->
                        val isCopy = keys.size == 2 && keys[1] == "c" && (keys[0] == "ctrl" || keys[0] == "cmd")
                        dispatchInput(
                            JSONObject().apply {
                                put("action", "hotkey")
                                put("keys", JSONArray(keys))
                            },
                            feedback = label,
                        )
                        if (isCopy) {
                            scope.launch {
                                delay(220)
                                client.readClipboardNow()
                            }
                        }
                    },
                    onKey = { key, label ->
                        dispatchInput(
                            JSONObject().apply {
                                put("action", "key")
                                put("key", key)
                            },
                            feedback = label,
                        )
                    },
                    onSendText = { text ->
                        dispatchInput(
                            JSONObject().apply {
                                put("action", "text")
                                put("text", text)
                            },
                            feedback = "Text sent",
                        )
                    },
                    onPastePhoneClipboard = {
                        val text = try {
                            context.getSystemService(ClipboardManager::class.java)?.primaryClip
                                ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        } catch (_: RuntimeException) {
                            showToast("Clipboard unavailable")
                            return@ControlDock
                        }
                        if (text.isBlank()) {
                            showToast("Phone clipboard is empty")
                        } else {
                            dispatchInput(
                                JSONObject().apply {
                                    put("action", "text")
                                    put("text", text)
                                },
                                feedback = "Sent phone clipboard",
                            )
                        }
                    },
                    onHide = { dockVisible = false },
                )
            }
        }
    }

    if (showOptions) {
        OptionsSheet(
            prefs = prefs,
            monitors = monitors,
            activeMonitorId = monitorId,
            hosts = allHosts,
            activeHost = host,
            updateState = updateState,
            onPrefsChange = { next ->
                onPrefsChange(next)
                client.updateConfig(
                    newMonitor = monitorId,
                    newResolution = next.resolution,
                    newFps = next.fps,
                )
            },
            onSelectMonitor = { nextMon ->
                dragStart = null
                aimFx = .5f
                aimFy = .5f
                monitorId = nextMon
                resetZoom()
                client.updateConfig(
                    newMonitor = nextMon,
                    newResolution = prefs.resolution,
                    newFps = prefs.fps,
                )
            },
            onSelectHost = {
                showOptions = false
                onSelectHost(it)
            },
            onRemoveHost = {
                showOptions = false
                onRemoveHost(it)
            },
            onAddComputer = {
                showOptions = false
                onAddComputer()
            },
            onCheckUpdates = onCheckUpdates,
            onDownloadUpdate = onDownloadUpdate,
            onInstallUpdate = onInstallUpdate,
            onDismiss = { showOptions = false },
        )
    }

    if (showSessions) {
        SessionsSheet(
            sessions = sessions,
            error = sessionsError,
            onRefresh = ::loadSessions,
            onRevoke = { item ->
                scope.launch {
                    try {
                        val self = PeekApiClient.revokeSession(host.baseUrl, host.deviceToken, item.id)
                        if (self) {
                            showSessions = false
                            onAuthExpired()
                        } else {
                            loadSessions()
                        }
                    } catch (e: Exception) {
                        sessionsError = e.message ?: "Revoke failed"
                    }
                }
            },
            onDismiss = { showSessions = false },
        )
    }
}

@Composable
private fun HudIconBtn(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(if (active) PeekColors.Ink else Color.Black.copy(alpha = 0.55f))
            .border(1.dp, if (active) PeekColors.Ink else PeekColors.Line, RoundedCornerShape(3.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = desc,
            tint = if (active) PeekColors.OnInk else PeekColors.Silver,
            modifier = Modifier.size(18.dp),
        )
    }
}
