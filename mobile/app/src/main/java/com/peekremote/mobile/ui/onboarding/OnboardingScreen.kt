package com.peekremote.mobile.ui.onboarding

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.peekremote.mobile.BuildConfig
import com.peekremote.mobile.data.SavedHost
import com.peekremote.mobile.data.TailscaleHelper
import com.peekremote.mobile.net.PairResult
import com.peekremote.mobile.net.PeekApiClient
import com.peekremote.mobile.ui.theme.PeekColors
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun OnboardingScreen(
    canCancel: Boolean,
    initialQrUrl: String? = null,
    onCancel: () -> Unit = {},
    onPaired: (SavedHost, PairResult) -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    // Steps: 0 = Welcome, 1 = Tailscale Check, 2 = Link Computer (QR or PIN)
    var step by remember { mutableIntStateOf(if (canCancel || initialQrUrl != null) 2 else 0) }
    var tailscale by remember { mutableStateOf(TailscaleHelper.check(context)) }
    var linkMode by remember { mutableStateOf("qr") } // "qr" | "manual"
    var manualUrl by remember { mutableStateOf("") }
    var manualPin by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    // Re-check Tailscale status automatically whenever returning from the Tailscale app
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                tailscale = TailscaleHelper.check(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun finishPair(result: PairResult) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val saved = SavedHost(
            id = result.deviceId.ifBlank { UUID.randomUUID().toString() },
            name = result.hostName,
            baseUrl = result.baseUrl,
            deviceToken = result.deviceToken,
            deviceId = result.deviceId,
            hostOs = result.hostOs,
            isOwner = result.isOwner,
        )
        onPaired(saved, result)
    }

    fun handleQrPayload(raw: String) {
        if (busy) return
        val parsed = PeekApiClient.parseQrContent(raw)
        if (parsed == null) {
            errorMessage = "Not a Peek Remote QR code. Scan the QR shown in the desktop app."
            return
        }
        if (parsed.qrToken.isNullOrBlank()) {
            manualUrl = parsed.baseUrl
            linkMode = "manual"
            statusMessage = "Computer address detected. Enter your 6-digit PIN."
            errorMessage = null
            return
        }
        busy = true
        errorMessage = null
        statusMessage = "Linking with computer…"
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        scope.launch {
            try {
                val res = PeekApiClient.pairWithQr(parsed.baseUrl, parsed.qrToken)
                finishPair(res)
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not pair. Make sure Tailscale is connected on both devices."
                statusMessage = null
            } finally {
                busy = false
            }
        }
    }

    fun handleManualPair() {
        if (busy) return
        val baseUrl = PeekApiClient.normalizeManualBaseUrl(manualUrl)
        val pin = manualPin.filter { it.isDigit() }
        if (baseUrl.isBlank()) {
            errorMessage = "Enter your computer's Tailscale address."
            return
        }
        if (pin.length != 6) {
            errorMessage = "PIN must be 6 digits."
            return
        }
        busy = true
        errorMessage = null
        statusMessage = "Connecting…"
        scope.launch {
            try {
                val res = PeekApiClient.pairWithPin(baseUrl, pin)
                finishPair(res)
            } catch (e: Exception) {
                errorMessage = e.message ?: "Connection failed. Check Tailscale and PIN."
                statusMessage = null
            } finally {
                busy = false
            }
        }
    }

    var openingLink by remember { mutableStateOf(!initialQrUrl.isNullOrBlank()) }
    LaunchedEffect(initialQrUrl) {
        if (!initialQrUrl.isNullOrBlank()) {
            handleQrPayload(initialQrUrl)
        }
        openingLink = false
    }
    // A link already contains the pairing payload. Avoid opening the camera
    // or asking for its permission while that connection is being made.
    if (openingLink) return

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PeekColors.Bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 18.dp),
    ) {
        // Top header: step indicator + version/channel badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(3) { idx ->
                    val active = idx <= step
                    val widthFactor by animateFloatAsState(
                        targetValue = if (idx == step) 1f else 0.35f,
                        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
                        label = "stepDot",
                    )
                    Box(
                        modifier = Modifier
                            .height(4.dp)
                            .width((28 * widthFactor).dp)
                            .clip(CircleShape)
                            .background(if (active) PeekColors.Ink else PeekColors.LineStrong)
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (BuildConfig.UPDATE_CHANNEL == "testing") "TESTING" else "v${BuildConfig.APP_VERSION_NAME}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    letterSpacing = 1.5.sp,
                    color = PeekColors.Muted,
                    modifier = Modifier
                        .border(1.dp, PeekColors.Line, RoundedCornerShape(3.dp))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                )
                if (canCancel) {
                    Text(
                        text = "CANCEL",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        letterSpacing = 1.4.sp,
                        color = PeekColors.Silver,
                        modifier = Modifier
                            .clickable(onClick = onCancel)
                            .padding(vertical = 4.dp, horizontal = 4.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(22.dp))

        // Animated step transitions
        AnimatedContent(
            targetState = step,
            modifier = Modifier.weight(1f),
            transitionSpec = {
                val forward = targetState >= initialState
                (slideInHorizontally(
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
                ) { if (forward) it / 4 else -it / 4 } + fadeIn(tween(240))) togetherWith
                    (slideOutHorizontally(tween(180)) { if (forward) -it / 6 else it / 6 } + fadeOut(tween(160)))
            },
            label = "onboardStep",
        ) { currentStep ->
            when (currentStep) {
                0 -> WelcomeStep()
                1 -> TailscaleStep(
                    installed = tailscale.installed,
                    vpnActive = tailscale.vpnActive,
                    onOpenTailscale = {
                        if (!TailscaleHelper.openTailscaleOrStore(context)) {
                            Toast.makeText(context, "Open Tailscale manually or install it from Google Play.", Toast.LENGTH_LONG).show()
                        }
                    },
                    onRecheck = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        tailscale = TailscaleHelper.check(context)
                    },
                )
                else -> LinkComputerStep(
                    mode = linkMode,
                    onModeChange = {
                        linkMode = it
                        errorMessage = null
                    },
                    manualUrl = manualUrl,
                    onManualUrlChange = { manualUrl = it },
                    manualPin = manualPin,
                    onManualPinChange = { manualPin = it.filter(Char::isDigit).take(6) },
                    busy = busy,
                    statusMessage = statusMessage,
                    errorMessage = errorMessage,
                    onQrDetected = { if (step == 2 && linkMode == "qr") handleQrPayload(it) },
                    onSubmitManual = ::handleManualPair,
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // Navigation footer
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (step > 0 && !canCancel) {
                OutlinedButton(
                    onClick = { step -= 1 },
                    shape = RoundedCornerShape(4.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, PeekColors.LineStrong),
                    modifier = Modifier.height(52.dp),
                ) {
                    Text(
                        "BACK",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        letterSpacing = 1.6.sp,
                        color = PeekColors.Silver,
                    )
                }
            }

            if (step < 2) {
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        step += 1
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PeekColors.Ink,
                        contentColor = PeekColors.OnInk,
                    ),
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                ) {
                    Text(
                        text = if (step == 0) "GET STARTED" else if (tailscale.vpnActive) "CONTINUE" else "SKIP FOR NOW",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        letterSpacing = 1.8.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun WelcomeStep() {
    val intro = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        intro.animateTo(1f, animationSpec = tween(720, easing = FastOutSlowInEasing))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Center,
    ) {
        // Signature darkroom optical iris mark
        Box(
            modifier = Modifier
                .size(92.dp)
                .scale(0.75f + 0.25f * intro.value)
                .alpha(intro.value),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                drawCircle(PeekColors.LineStrong, radius = r, style = Stroke(width = 1.5.dp.toPx()))
                drawCircle(PeekColors.Line, radius = r * 0.72f, style = Stroke(width = 1.dp.toPx()))
                drawCircle(PeekColors.Ink.copy(alpha = 0.85f), radius = r * 0.22f)
            }
        }

        Spacer(Modifier.height(28.dp))

        Text(
            text = "PEEK REMOTE",
            fontWeight = FontWeight.Black,
            fontSize = 34.sp,
            lineHeight = 36.sp,
            letterSpacing = (-0.8).sp,
            color = PeekColors.Ink,
            modifier = Modifier.alpha(intro.value),
        )

        Spacer(Modifier.height(12.dp))

        Text(
            text = "Ultra-fast native remote control for your computer over your private Tailscale network — built for instant touch response on any connection.",
            fontSize = 15.sp,
            lineHeight = 23.sp,
            color = PeekColors.Silver,
            modifier = Modifier.alpha(intro.value),
        )

        Spacer(Modifier.height(26.dp))

        val highlights = listOf(
            "Multi-region delta streaming + crisp-on-settle",
            "Zero-latency WebSocket mouse & keyboard",
            "Permanent one-scan pairing & auto-updates",
        )
        highlights.forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(PeekColors.Ink)
                )
                Text(
                    text = item,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp,
                    color = PeekColors.Text,
                )
            }
        }
    }
}

@Composable
private fun TailscaleStep(
    installed: Boolean,
    vpnActive: Boolean,
    onOpenTailscale: () -> Unit,
    onRecheck: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "PRIVATE TUNNEL",
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            letterSpacing = 2.sp,
            color = PeekColors.Muted,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "CONNECT TAILSCALE",
            fontWeight = FontWeight.Black,
            fontSize = 28.sp,
            color = PeekColors.Ink,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "Keep Tailscale active on this phone with the same account as your computer so your traffic stays private and encrypted.",
            fontSize = 14.sp,
            lineHeight = 21.sp,
            color = PeekColors.Silver,
        )

        Spacer(Modifier.height(24.dp))

        val dotColor = when {
            vpnActive -> PeekColors.Ok
            installed -> PeekColors.Ink
            else -> PeekColors.Danger
        }
        val statusLabel = when {
            vpnActive -> "VPN tunnel active — ready to pair"
            installed -> "Tailscale installed — open it and toggle ON"
            else -> "Tailscale app not detected on this phone"
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(PeekColors.PanelSolid)
                .border(1.dp, PeekColors.LineStrong, RoundedCornerShape(6.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Text(
                    text = statusLabel,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = PeekColors.Ink,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onOpenTailscale,
                    shape = RoundedCornerShape(4.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, PeekColors.LineStrong),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = if (installed) "OPEN TAILSCALE" else "GET TAILSCALE",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        letterSpacing = 1.3.sp,
                        color = PeekColors.Ink,
                    )
                }

                OutlinedButton(
                    onClick = onRecheck,
                    shape = RoundedCornerShape(4.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, PeekColors.Line),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Re-check",
                        tint = PeekColors.Silver,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }

        if (vpnActive) {
            Spacer(Modifier.height(14.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.Check, contentDescription = null, tint = PeekColors.Ok, modifier = Modifier.size(16.dp))
                Text(
                    text = "Looks great — tap Continue to link your PC.",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = PeekColors.Ok,
                )
            }
        }
    }
}

@Composable
private fun LinkComputerStep(
    mode: String,
    onModeChange: (String) -> Unit,
    manualUrl: String,
    onManualUrlChange: (String) -> Unit,
    manualPin: String,
    onManualPinChange: (String) -> Unit,
    busy: Boolean,
    statusMessage: String?,
    errorMessage: String?,
    onQrDetected: (String) -> Unit,
    onSubmitManual: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        Text(
            text = "PAIR WITH PC",
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            letterSpacing = 2.sp,
            color = PeekColors.Muted,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "LINK YOUR COMPUTER",
            fontWeight = FontWeight.Black,
            fontSize = 26.sp,
            color = PeekColors.Ink,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Open Peek Remote on your computer and scan its QR code — you only need to pair once.",
            fontSize = 13.5.sp,
            color = PeekColors.Silver,
        )

        Spacer(Modifier.height(16.dp))

        // Segmented switcher: Scan QR | Manual PIN
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .background(PeekColors.BgSoft)
                .border(1.dp, PeekColors.Line, RoundedCornerShape(4.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ModeTab(
                active = mode == "qr",
                label = "SCAN QR",
                icon = Icons.Rounded.QrCodeScanner,
                onClick = { onModeChange("qr") },
                modifier = Modifier.weight(1f),
            )
            ModeTab(
                active = mode == "manual",
                label = "URL + PIN",
                icon = Icons.Rounded.VpnKey,
                onClick = { onModeChange("manual") },
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(16.dp))

        if (mode == "qr") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.05f),
            ) {
                if (!busy) QrScannerView(
                    onQrDetected = onQrDetected,
                    modifier = Modifier.fillMaxSize(),
                )
                if (busy) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.72f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(
                                color = PeekColors.Ink,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(30.dp),
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = statusMessage ?: "Pairing…",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                letterSpacing = 1.4.sp,
                                color = PeekColors.Ink,
                            )
                        }
                    }
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = manualUrl,
                    onValueChange = onManualUrlChange,
                    label = {
                        Text(
                            "COMPUTER TAILSCALE URL",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            letterSpacing = 1.4.sp,
                        )
                    },
                    placeholder = { Text("https://my-pc.tailnet.ts.net/peekremote", color = PeekColors.Faint) },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Next,
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = PeekColors.Ink,
                        unfocusedBorderColor = PeekColors.LineStrong,
                        focusedTextColor = PeekColors.Ink,
                        unfocusedTextColor = PeekColors.Text,
                        cursorColor = PeekColors.Ink,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = manualPin,
                    onValueChange = onManualPinChange,
                    label = {
                        Text(
                            "6-DIGIT PIN",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            letterSpacing = 1.4.sp,
                        )
                    },
                    placeholder = { Text("••••••", color = PeekColors.Faint) },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { onSubmitManual() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = PeekColors.Ink,
                        unfocusedBorderColor = PeekColors.LineStrong,
                        focusedTextColor = PeekColors.Ink,
                        unfocusedTextColor = PeekColors.Text,
                        cursorColor = PeekColors.Ink,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                Button(
                    onClick = onSubmitManual,
                    enabled = !busy && manualUrl.isNotBlank() && manualPin.length == 6,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PeekColors.Ink,
                        contentColor = PeekColors.OnInk,
                    ),
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            color = PeekColors.OnInk,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp),
                        )
                    } else {
                        Text(
                            "LINK COMPUTER",
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            letterSpacing = 1.8.sp,
                        )
                    }
                }
            }
        }

        if (!statusMessage.isNullOrBlank() && errorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = statusMessage,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = PeekColors.Silver,
            )
        }

        if (!errorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = errorMessage,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.5.sp,
                color = PeekColors.Danger,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(4.dp))
                    .background(PeekColors.Danger.copy(alpha = 0.12f))
                    .border(1.dp, PeekColors.Danger.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
                    .padding(12.dp),
            )
        }
    }
}

@Composable
private fun ModeTab(
    active: Boolean,
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(3.dp))
            .background(if (active) PeekColors.Ink else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (active) PeekColors.OnInk else PeekColors.Muted,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
            letterSpacing = 1.3.sp,
            color = if (active) PeekColors.OnInk else PeekColors.Muted,
        )
    }
}
