package com.peekremote.mobile.ui.live

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.peekremote.mobile.ui.theme.PeekColors
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
internal fun windowHeightDp(): Int {
    val pixels = LocalWindowInfo.current.containerSize.height
    return with(LocalDensity.current) { pixels.toDp().value.roundToInt() }
}

@Composable
internal fun Touchpad(
    enabled: Boolean,
    onMove: (Offset, Boolean) -> Unit,
    onClick: (String) -> Unit,
    onScroll: (Int) -> Unit,
    onHold: () -> Boolean,
    onRelease: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val height = windowHeightDp()
    val compact = height < 480
    val padHeight = if (compact) (height * .25f).dp else (height * .26f).dp.coerceIn(112.dp, 252.dp)
    val hold by rememberUpdatedState(onHold)
    val release by rememberUpdatedState(onRelease)
    val move by rememberUpdatedState(onMove)
    val scroll by rememberUpdatedState(onScroll)
    val click by rememberUpdatedState<(String) -> Unit> {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onClick(it)
    }
    val shape = RoundedCornerShape(7.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(PeekColors.BgSoft).border(1.dp, PeekColors.LineStrong, shape)) {
        Canvas(
            Modifier.fillMaxWidth().height(padHeight)
                .semantics { contentDescription = "Touchpad" }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    val step = 16.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        var fingers = 1
                        var moving = false
                        var delta = Offset.Zero
                        var wheel = 0f
                        var pending = false
                        var lastSent = 0L
                        val deadline = SystemClock.uptimeMillis() + 500L
                        var holding = false
                        try {
                            while (true) {
                                val event = if (!moving && fingers == 1) {
                                    // Keep one deadline across small finger tremors. A stationary
                                    // touch may deliver no further events before the timeout.
                                    val remaining = deadline - SystemClock.uptimeMillis()
                                    withTimeoutOrNull(remaining) { awaitPointerEvent() }
                                } else {
                                    awaitPointerEvent()
                                }
                                if (event == null) {
                                    if (!hold()) break
                                    holding = true
                                    moving = true
                                    delta = Offset.Zero
                                    continue
                                }
                                if (event.changes.any { it.isConsumed }) break
                                val count = event.changes.count { it.pressed }
                                val now = event.changes.first().uptimeMillis
                                val pan = event.calculatePan()
                                event.changes.forEach { it.consume() }
                                if (holding && (count > 1 || count == 0)) {
                                    val pointer = event.changes.firstOrNull { it.id == down.id }
                                    val last = if (pointer != null) pointer.position - pointer.previousPosition else Offset.Zero
                                    if (pending || last != Offset.Zero) move(last, true)
                                    break
                                }
                                if (count == 0) {
                                    if (pending) move(Offset.Zero, true)
                                    if (!moving && fingers <= 2) {
                                        click(if (fingers == 2) "right" else "left")
                                    }
                                    break
                                }
                                // Lifting one finger after scrolling must never move the cursor or click.
                                if (count > fingers) {
                                    if (pending) move(Offset.Zero, true)
                                    pending = false
                                    fingers = count
                                    delta = Offset.Zero
                                    continue
                                }
                                if (count != fingers || count > 2) continue
                                delta += pan
                                if (!moving && delta.getDistance() <= viewConfiguration.touchSlop) continue
                                moving = true
                                if (count == 1) {
                                    // Update the local preview at touch rate. Bound network traffic to ~30 Hz.
                                    val send = now - lastSent >= 33L
                                    move(delta, send)
                                    pending = !send
                                    if (send) lastSent = now
                                } else {
                                    wheel += delta.y
                                    val ticks = (wheel / step).toInt().coerceIn(-100, 100)
                                    if (ticks != 0) {
                                        scroll(ticks)
                                        wheel -= ticks * step
                                    }
                                }
                                delta = Offset.Zero
                            }
                        } finally {
                            // Includes cancellation, leaving the pad and interrupted gestures.
                            if (holding) release()
                        }
                    }
                }
        ) {
            val spacing = 12.dp.toPx()
            val cols = (size.width / spacing).toInt() / 2
            val rows = (size.height / spacing).toInt() / 2
            for (x in 1 - cols until cols) for (y in 1 - rows until rows) {
                drawCircle(PeekColors.LineStrong, .75.dp.toPx(), center + Offset(x * spacing, y * spacing))
            }
        }
        if (!compact) Row(Modifier.fillMaxWidth()) {
            listOf("left", "right").forEach { button ->
                Box(
                    Modifier.weight(1f).height(48.dp)
                        .background(PeekColors.PanelRaised)
                        .border(.5.dp, PeekColors.Line)
                        .clickable(enabled = enabled, role = Role.Button) { click(button) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(button.uppercase(), fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                        color = if (enabled) PeekColors.Text else PeekColors.Faint)
                }
            }
        }
    }
}

// Reuse the decoded frame. Clipping leaves a dark margin at monitor edges, keeping
// the targeted pixel under the reticle even at the four extreme corners.
internal fun DrawScope.drawClickPreview(image: ImageBitmap, aim: Offset, cursor: Offset, displayWidth: Float) {
    val w = min(148.dp.toPx(), size.width * .42f)
    val h = min(w * .56f, size.height * .48f)
    if (h < 20.dp.toPx()) return
    val gap = 8.dp.toPx()
    val left = if (cursor.x < center.x) size.width - w - gap else gap
    val top = size.height - h - gap
    val target = Offset(left + w / 2, top + h / 2)
    val zoom = maxOf(displayWidth * 2f / image.width, w / 110f)
    val scaled = IntSize((image.width * zoom).roundToInt(), (image.height * zoom).roundToInt())
    val origin = IntOffset(
        (target.x - aim.x * scaled.width).roundToInt(),
        (target.y - aim.y * scaled.height).roundToInt(),
    )
    clipRect(left, top, left + w, top + h) {
        drawRect(PeekColors.Mount)
        drawImage(image, dstOffset = origin, dstSize = scaled)
    }
    drawRect(PeekColors.Silver, Offset(left, top), Size(w, h), style = Stroke(1.dp.toPx()))
    for (axis in listOf(Offset(1f, 0f), Offset(0f, 1f))) {
        for (sign in listOf(-1f, 1f)) {
            val start = target + axis * (sign * 2.dp.toPx())
            val end = target + axis * (sign * 10.dp.toPx())
            drawLine(PeekColors.Mount, start, end, 3.dp.toPx())
            drawLine(PeekColors.Ink, start, end, 1.dp.toPx())
        }
    }
}
