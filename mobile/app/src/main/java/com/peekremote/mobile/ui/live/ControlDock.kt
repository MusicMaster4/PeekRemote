package com.peekremote.mobile.ui.live

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.KeyboardCommandKey
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.peekremote.mobile.ui.theme.PeekColors

data class KeyPreset(val label: String, val keys: List<String>)
data class KeyItem(val label: String, val key: String)

private val PRESETS_WIN = listOf(
    KeyPreset("Copy", listOf("ctrl", "c")),
    KeyPreset("Paste", listOf("ctrl", "v")),
    KeyPreset("Cut", listOf("ctrl", "x")),
    KeyPreset("All", listOf("ctrl", "a")),
    KeyPreset("Undo", listOf("ctrl", "z")),
    KeyPreset("Redo", listOf("ctrl", "y")),
    KeyPreset("Save", listOf("ctrl", "s")),
    KeyPreset("Alt+Tab", listOf("alt", "tab")),
    KeyPreset("Alt+F4", listOf("alt", "f4")),
    KeyPreset("Task Mgr", listOf("ctrl", "shift", "esc")),
    KeyPreset("Win", listOf("win")),
    KeyPreset("Win+D", listOf("win", "d")),
)

private val PRESETS_MAC = listOf(
    KeyPreset("Copy", listOf("cmd", "c")),
    KeyPreset("Paste", listOf("cmd", "v")),
    KeyPreset("Cut", listOf("cmd", "x")),
    KeyPreset("All", listOf("cmd", "a")),
    KeyPreset("Undo", listOf("cmd", "z")),
    KeyPreset("Redo", listOf("cmd", "shift", "z")),
    KeyPreset("Save", listOf("cmd", "s")),
    KeyPreset("⌘+Tab", listOf("cmd", "tab")),
    KeyPreset("Close", listOf("cmd", "w")),
    KeyPreset("Quit", listOf("cmd", "q")),
    KeyPreset("Spotlight", listOf("cmd", "space")),
)

private val MODS_WIN = listOf("ctrl" to "Ctrl", "alt" to "Alt", "shift" to "Shift", "win" to "Win")
private val MODS_MAC = listOf("ctrl" to "⌃", "alt" to "⌥", "shift" to "⇧", "cmd" to "⌘")

private val SPECIALS_BASE = listOf(
    KeyItem("Esc", "esc"),
    KeyItem("Tab", "tab"),
    KeyItem("Enter", "enter"),
    KeyItem("⌫", "backspace"),
    KeyItem("Del", "delete"),
    KeyItem("Space", "space"),
    KeyItem("↑", "up"),
    KeyItem("↓", "down"),
    KeyItem("←", "left"),
    KeyItem("→", "right"),
    KeyItem("Home", "home"),
    KeyItem("End", "end"),
    KeyItem("PgUp", "page_up"),
    KeyItem("PgDn", "page_down"),
)

private val FKEYS = (1..12).map { KeyItem("F$it", "f$it") }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControlDock(
    hostOs: String,
    mouseAction: String,
    onMouseActionChange: (String) -> Unit,
    mouseButton: String,
    onMouseButtonChange: (String) -> Unit,
    doubleClick: Boolean,
    onDoubleClickChange: (Boolean) -> Unit,
    directTap: Boolean,
    onDirectTapChange: (Boolean) -> Unit,
    hasDragStart: Boolean,
    onClearDragStart: () -> Unit,
    onPrimaryMouseAction: () -> Unit,
    onScroll: (Int) -> Unit,
    onPadMove: (Offset, Boolean) -> Unit,
    onPadClick: (String) -> Unit,
    onPadHold: () -> Boolean,
    onPadRelease: () -> Unit,
    padEnabled: Boolean,
    tab: String,
    onTabChange: (String) -> Unit,
    onHotkey: (List<String>, String) -> Unit,
    onKey: (String, String) -> Unit,
    onSendText: (String) -> Unit,
    onPastePhoneClipboard: () -> Unit,
    onHide: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val isMac = hostOs.equals("mac", ignoreCase = true)
    val presets = if (isMac) PRESETS_MAC else PRESETS_WIN
    val mods = if (isMac) MODS_MAC else MODS_WIN
    val specials = remember(isMac) {
        SPECIALS_BASE + if (isMac) listOf(KeyItem("⌘", "cmd")) else listOf(KeyItem("PrtSc", "print_screen"), KeyItem("Win", "win"))
    }

    val compact = windowHeightDp() < 480
    var kbMode by remember { mutableStateOf("command") }
    var scrollAmount by remember { mutableIntStateOf(3) }
    val activeMods = remember { mutableStateListOf<String>() }
    var comboKey by remember { mutableStateOf("") }
    var textValue by remember { mutableStateOf("") }
    var enterAfter by remember { mutableStateOf(false) }
    var showFkeys by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(PeekColors.PanelSolid)
            .border(width = 1.dp, color = PeekColors.LineStrong)
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        // Move the collapse affordance into the tab row on short screens.
        if (!compact) Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onHide)
                .padding(vertical = 5.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(36.dp)
                    .height(3.5.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(PeekColors.LineStrong)
            )
            Spacer(Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = "Hide controls",
                tint = PeekColors.Muted,
                modifier = Modifier.size(16.dp),
            )
        }

        // Primary Tabs: Mouse | Keyboard | Special
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (compact) MiniActionButton(Icons.Rounded.KeyboardArrowDown, "Hide controls", onHide)
            DockTab(tab == "mouse", "MOUSE", Icons.Rounded.Mouse, { onTabChange("mouse") }, Modifier.weight(1f))
            DockTab(tab == "keyboard", "KEYS", Icons.Rounded.Keyboard, {
                onClearDragStart()
                onTabChange("keyboard")
            }, Modifier.weight(1f))
            DockTab(tab == "special", "SPECIAL", Icons.Rounded.KeyboardCommandKey, {
                onClearDragStart()
                onTabChange("special")
            }, Modifier.weight(1f))
        }

        AnimatedContent(
            targetState = tab,
            transitionSpec = {
                (fadeIn(tween(150)) + slideInVertically(
                    spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMedium)
                ) { it / 12 }) togetherWith fadeOut(tween(100))
            },
            label = "dockTab",
        ) { currentTab ->
            when (currentTab) {
                "mouse" -> {
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        // Touchpad sends relative motion independently of the Direct preference.
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SegmentedRow(
                                options = listOf("click" to "Click", "drag" to "Drag", "touchpad" to "Touchpad"),
                                selected = mouseAction,
                                onSelect = {
                                    onMouseActionChange(it)
                                    if (it != "drag") onClearDragStart()
                                },
                                modifier = Modifier.weight(1f),
                            )
                            if (mouseAction != "touchpad") ToggleChip(
                                active = directTap,
                                label = "Direct",
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onDirectTapChange(!directTap)
                                },
                            )
                        }

                        if (mouseAction == "touchpad") {
                            Touchpad(padEnabled, onPadMove, onPadClick, onScroll, onPadHold, onPadRelease)
                            return@Column
                        }

                        // Button row + Double chip
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "BTN",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                letterSpacing = 1.4.sp,
                                color = PeekColors.Muted,
                            )
                            SegmentedRow(
                                options = listOf("left" to "Left", "right" to "Right", "middle" to "Mid"),
                                selected = mouseButton,
                                onSelect = onMouseButtonChange,
                                modifier = Modifier.weight(1f),
                            )
                            if (mouseAction == "click") {
                                ToggleChip(
                                    active = doubleClick,
                                    label = "2x",
                                    onClick = { onDoubleClickChange(!doubleClick) },
                                )
                            }
                        }

                        // Scroll row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "SCROLL",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                letterSpacing = 1.4.sp,
                                color = PeekColors.Muted,
                            )
                            Row(
                                modifier = Modifier
                                    .height(36.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(PeekColors.BgSoft)
                                    .border(1.dp, PeekColors.Line, RoundedCornerShape(3.dp)),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp, 36.dp)
                                        .clickable { scrollAmount = (scrollAmount - 1).coerceAtLeast(1) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("−", color = PeekColors.Silver, fontSize = 16.sp)
                                }
                                Text(
                                    text = scrollAmount.toString(),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    color = PeekColors.Ink,
                                    modifier = Modifier.padding(horizontal = 6.dp),
                                )
                                Box(
                                    modifier = Modifier
                                        .size(34.dp, 36.dp)
                                        .clickable { scrollAmount = (scrollAmount + 1).coerceAtMost(30) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("+", color = PeekColors.Silver, fontSize = 16.sp)
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            MiniActionButton(
                                icon = Icons.Rounded.KeyboardArrowUp,
                                description = "Scroll up",
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onScroll(scrollAmount)
                                },
                            )
                            MiniActionButton(
                                icon = Icons.Rounded.KeyboardArrowDown,
                                description = "Scroll down",
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onScroll(-scrollAmount)
                                },
                            )
                        }

                        if (mouseAction == "drag") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (hasDragStart) "Start marked · move aim to drop target" else "Aim at drag start point",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = PeekColors.Muted,
                                )
                                if (hasDragStart) {
                                    Text(
                                        text = "CLEAR",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        color = PeekColors.Ink,
                                        modifier = Modifier.clickable(onClick = onClearDragStart),
                                    )
                                }
                            }
                        }

                        // Shutter-release primary button
                        Button(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onPrimaryMouseAction()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = PeekColors.Ink,
                                contentColor = PeekColors.OnInk,
                            ),
                            shape = RoundedCornerShape(3.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                        ) {
                            Text(
                                text = when {
                                    mouseAction == "drag" && hasDragStart -> "DRAG TO AIM"
                                    mouseAction == "drag" -> "MARK DRAG START"
                                    doubleClick -> "SEND DOUBLE-CLICK"
                                    else -> "SEND CLICK"
                                },
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                letterSpacing = 1.8.sp,
                            )
                        }
                    }
                }

                "keyboard" -> {
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        SegmentedRow(
                            options = listOf("command" to "Shortcuts", "type" to "Type / Paste"),
                            selected = kbMode,
                            onSelect = { kbMode = it },
                            modifier = Modifier.fillMaxWidth(),
                        )

                        if (kbMode == "command") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                presets.forEach { preset ->
                                    Box(
                                        modifier = Modifier
                                            .height(36.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(PeekColors.BgSoft)
                                            .border(1.dp, PeekColors.Line, RoundedCornerShape(3.dp))
                                            .clickable {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onHotkey(preset.keys, preset.label)
                                            }
                                            .padding(horizontal = 12.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = preset.label.uppercase(),
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 10.5.sp,
                                            letterSpacing = 1.2.sp,
                                            color = PeekColors.Silver,
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                mods.forEach { (id, label) ->
                                    val on = activeMods.contains(id)
                                    ToggleChip(
                                        active = on,
                                        label = label,
                                        onClick = {
                                            if (on) activeMods.remove(id) else activeMods.add(id)
                                        },
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    value = comboKey,
                                    onValueChange = { comboKey = it.take(24) },
                                    placeholder = { Text("Key (e.g. t, f5)", fontSize = 12.sp, color = PeekColors.Faint) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(onSend = {
                                        val keys = buildList {
                                            addAll(activeMods)
                                            val k = comboKey.trim()
                                            if (k.isNotEmpty()) add(k)
                                        }
                                        if (keys.isNotEmpty()) {
                                            onHotkey(keys, keys.joinToString("+"))
                                            comboKey = ""
                                        }
                                    }),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = PeekColors.Ink,
                                        unfocusedBorderColor = PeekColors.Line,
                                        focusedTextColor = PeekColors.Ink,
                                        unfocusedTextColor = PeekColors.Text,
                                    ),
                                    modifier = Modifier.weight(1f),
                                )
                                Button(
                                    onClick = {
                                        val keys = buildList {
                                            addAll(activeMods)
                                            val k = comboKey.trim()
                                            if (k.isNotEmpty()) add(k)
                                        }
                                        if (keys.isNotEmpty()) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onHotkey(keys, keys.joinToString("+"))
                                            comboKey = ""
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = PeekColors.Ink,
                                        contentColor = PeekColors.OnInk,
                                    ),
                                    shape = RoundedCornerShape(3.dp),
                                    modifier = Modifier.height(50.dp),
                                ) {
                                    Text("SEND", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                }
                            }
                        } else {
                            OutlinedTextField(
                                value = textValue,
                                onValueChange = { textValue = it },
                                placeholder = { Text("Type or paste text to send to PC…", color = PeekColors.Faint, fontSize = 13.sp) },
                                maxLines = 3,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = PeekColors.Ink,
                                    unfocusedBorderColor = PeekColors.Line,
                                    focusedTextColor = PeekColors.Ink,
                                    unfocusedTextColor = PeekColors.Text,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ToggleChip(
                                    active = enterAfter,
                                    label = "+Enter",
                                    onClick = { enterAfter = !enterAfter },
                                )
                                Box(
                                    modifier = Modifier
                                        .height(36.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(PeekColors.BgSoft)
                                        .border(1.dp, PeekColors.Line, RoundedCornerShape(3.dp))
                                        .clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onPastePhoneClipboard()
                                        }
                                        .padding(horizontal = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Icon(Icons.Rounded.ContentPaste, contentDescription = "Send phone clipboard", tint = PeekColors.Silver, modifier = Modifier.size(14.dp))
                                        Text("CLIP", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = PeekColors.Silver)
                                    }
                                }
                                Button(
                                    onClick = {
                                        if (textValue.isNotEmpty()) {
                                            val payload = if (enterAfter) "$textValue\n" else textValue
                                            onSendText(payload)
                                            textValue = ""
                                        }
                                    },
                                    enabled = textValue.isNotEmpty(),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = PeekColors.Ink,
                                        contentColor = PeekColors.OnInk,
                                    ),
                                    shape = RoundedCornerShape(3.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(38.dp),
                                ) {
                                    Text("SEND TEXT", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }

                else -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                            maxItemsInEachRow = 4,
                        ) {
                            specials.forEach { item ->
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(38.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(PeekColors.BgSoft)
                                        .border(1.dp, PeekColors.Line, RoundedCornerShape(3.dp))
                                        .clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onKey(item.key, item.label)
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = item.label,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        color = PeekColors.Text,
                                    )
                                }
                            }
                        }

                        Text(
                            text = if (showFkeys) "− HIDE F1–F12" else "+ F1–F12 KEYS",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            letterSpacing = 1.4.sp,
                            color = PeekColors.Muted,
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .clickable { showFkeys = !showFkeys }
                                .padding(vertical = 4.dp),
                        )

                        AnimatedVisibility(
                            visible = showFkeys,
                            enter = expandVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                maxItemsInEachRow = 6,
                            ) {
                                FKEYS.forEach { fk ->
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(34.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(PeekColors.BgSoft)
                                            .border(1.dp, PeekColors.Line, RoundedCornerShape(3.dp))
                                            .clickable {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onKey(fk.key, fk.label)
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(fk.label, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp, color = PeekColors.Text)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DockTab(
    active: Boolean,
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .height(38.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(if (active) PeekColors.Ink.copy(alpha = 0.12f) else PeekColors.BgSoft)
            .border(1.dp, if (active) PeekColors.Ink.copy(alpha = 0.65f) else PeekColors.Line, RoundedCornerShape(3.dp))
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = if (active) PeekColors.Ink else PeekColors.Muted, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            letterSpacing = 1.2.sp,
            color = if (active) PeekColors.Ink else PeekColors.Muted,
        )
    }
}

@Composable
private fun SegmentedRow(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .height(36.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(PeekColors.BgSoft)
            .border(1.dp, PeekColors.Line, RoundedCornerShape(3.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEach { (id, label) ->
            val on = selected == id
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(30.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (on) PeekColors.Ink else Color.Transparent)
                    .clickable { onSelect(id) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label.uppercase(),
                    maxLines = 1,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 10.sp,
                    letterSpacing = 0.4.sp,
                    color = if (on) PeekColors.OnInk else PeekColors.Muted,
                )
            }
        }
    }
}

@Composable
private fun ToggleChip(
    active: Boolean,
    label: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(if (active) PeekColors.Ink.copy(alpha = 0.16f) else PeekColors.BgSoft)
            .border(1.dp, if (active) PeekColors.Ink else PeekColors.Line, RoundedCornerShape(3.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label.uppercase(),
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            letterSpacing = 1.1.sp,
            color = if (active) PeekColors.Ink else PeekColors.Muted,
        )
    }
}

@Composable
private fun MiniActionButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(38.dp, 36.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(PeekColors.BgSoft)
            .border(1.dp, PeekColors.Line, RoundedCornerShape(3.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = PeekColors.Ink, modifier = Modifier.size(18.dp))
    }
}
