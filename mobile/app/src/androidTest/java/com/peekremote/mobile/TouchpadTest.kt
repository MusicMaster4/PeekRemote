package com.peekremote.mobile

import android.graphics.Color
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.peekremote.mobile.data.LivePreferences
import com.peekremote.mobile.data.SavedHost
import com.peekremote.mobile.ui.live.LiveScreen
import com.peekremote.mobile.updater.UpdateState
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

class TouchpadTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun touchpadSendsClicksScrollAndHeldDragInOrder() {
        val haptics = CopyOnWriteArrayList<HapticFeedbackType>()
        val feedback = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                haptics.add(hapticFeedbackType)
            }
        }
        val inputs = CopyOnWriteArrayList<JSONObject>()
        val acknowledged = AtomicBoolean()
        val frame = framePacket(320, 180, Color.BLUE).toByteString()
        val stream = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(frame)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text == "a1") acknowledged.set(true)
                if (text.startsWith("{")) {
                    val message = JSONObject(text)
                    if (message.optString("t") == "in") inputs.add(message)
                    if (message.optString("action") == "mouse_down") {
                        webSocket.send(JSONObject().put("t", "in_ok").put("id", message.getInt("id")).toString())
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }
        }

        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = when (request.requestUrl?.encodedPath) {
                    "/api/pair/resume" -> MockResponse().setBody("""{"ok":true,"monitors":[{"id":1}]}""")
                    "/api/live" -> MockResponse().withWebSocketUpgrade(stream)
                    else -> MockResponse().setResponseCode(404)
                }
            }
            server.start()
            val host = SavedHost("demo", "Computer", server.url("/").toString().trimEnd('/'), "token", "phone")
            val visible = mutableStateOf(true)
            compose.setContent {
                if (visible.value) {
                    CompositionLocalProvider(LocalHapticFeedback provides feedback) {
                        LiveScreen(
                            host = host, allHosts = listOf(host), initialMonitors = emptyList(),
                            prefs = LivePreferences(), updateState = UpdateState.Idle,
                            onPrefsChange = {}, onSelectHost = {}, onRemoveHost = {},
                            onAddComputer = {}, onAuthExpired = { error("Unexpected auth failure") },
                            onCheckUpdates = {}, onDownloadUpdate = {}, onInstallUpdate = {},
                        )
                    }
                }
            }
            try {
                compose.waitUntil(10_000) { acknowledged.get() }
                compose.onNodeWithText("CONTROLS").performClick()
                compose.onNodeWithText("TOUCHPAD", ignoreCase = true).performClick()
                val pad = compose.onNodeWithContentDescription("Touchpad").assertIsDisplayed()
                pad.performTouchInput {
                    swipe(center, center + Offset(width * 0.2f, 0f), durationMillis = 300)
                }
                compose.waitUntil(5_000) { inputs.any { it.optString("action") == "move" } }
                assertTrue(inputs.none { it.optString("action") == "click" })
                pad.performTouchInput { click(center) }
                compose.waitUntil(5_000) { inputs.any { it.optString("action") == "click" } }
                val move = inputs.last { it.getString("action") == "move" }
                val click = inputs.single { it.getString("action") == "click" }
                assertTrue(move.getInt("x") in 961..1919)
                assertEquals(move.getInt("x"), click.getInt("x"))
                assertEquals(move.getInt("y"), click.getInt("y"))
                assertEquals("left", click.getString("button"))

                inputs.clear()
                pad.performTouchInput {
                    down(0, centerLeft + Offset(width * .25f, 0f))
                    down(1, center)
                    up(1)
                    up(0)
                }
                compose.waitUntil(5_000) { inputs.isNotEmpty() }
                assertEquals("right", inputs.single().getString("button"))

                inputs.clear()
                pad.performTouchInput {
                    down(0, center)
                    down(1, center + Offset(width * .2f, 0f))
                    moveTo(0, center + Offset(0f, height * .36f))
                    moveTo(1, center + Offset(width * .2f, height * .36f))
                    up(0)
                    up(1)
                }
                // A following tap is a barrier for any spurious click on scroll release.
                pad.performTouchInput { click(center) }
                compose.waitUntil(5_000) { inputs.any { it.optString("action") == "click" } }
                assertTrue(inputs.any { it.getString("action") == "scroll" && it.getInt("dy") > 0 })
                assertEquals(1, inputs.count { it.getString("action") == "click" })
                assertTrue(inputs.none { it.getString("action") == "move" })

                inputs.clear()
                haptics.clear()
                pad.performTouchInput { down(center) }
                compose.mainClock.advanceTimeBy(300)
                assertTrue(inputs.isEmpty())
                compose.mainClock.advanceTimeBy(250)
                compose.waitUntil(3_000) { haptics.isNotEmpty() }
                assertEquals(listOf(HapticFeedbackType.LongPress), haptics.toList())
                assertEquals("mouse_down", inputs.single().getString("action"))
                pad.performTouchInput {
                    moveTo(center - Offset(width * .12f, 0f))
                    moveTo(center - Offset(width * .20f, 0f), delayMillis = 5)
                    up()
                }
                compose.waitUntil(3_000) { inputs.last().optString("action") == "mouse_up" }
                assertTrue(inputs.size >= 3)
                assertTrue(inputs.drop(1).dropLast(1).all { it.getString("action") == "move" })
                assertTrue(inputs[inputs.lastIndex - 1].getInt("x") < inputs.first().getInt("x"))
                assertEquals(1, haptics.size)

                // Cancellation (e.g. the OS takes over the gesture) must release too.
                inputs.clear()
                pad.performTouchInput { down(center) }
                compose.mainClock.advanceTimeBy(550)
                compose.waitUntil(3_000) { inputs.isNotEmpty() }
                pad.performTouchInput { cancel() }
                compose.waitUntil(3_000) { inputs.size >= 2 }
                assertEquals(listOf("mouse_down", "mouse_up"), inputs.map { it.getString("action") })

                // A second finger during a hold must not turn the release into a right click.
                inputs.clear()
                pad.performTouchInput { down(0, center) }
                compose.mainClock.advanceTimeBy(550)
                compose.waitUntil(3_000) { inputs.isNotEmpty() }
                pad.performTouchInput {
                    down(1, center + Offset(width * .2f, 0f))
                    up(1)
                    up(0)
                }
                compose.waitUntil(3_000) { inputs.size >= 2 }
                assertEquals(listOf("mouse_down", "mouse_up"), inputs.map { it.getString("action") })
            } finally {
                compose.runOnIdle { visible.value = false }
                compose.waitForIdle()
            }
        }
    }
}
