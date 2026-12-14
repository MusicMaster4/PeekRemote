package com.peekremote.mobile.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.peekremote.mobile.BuildConfig
import com.peekremote.mobile.data.LivePreferences
import com.peekremote.mobile.data.SavedHost
import com.peekremote.mobile.net.MonitorInfo
import com.peekremote.mobile.net.SessionItem
import com.peekremote.mobile.ui.theme.PeekColors
import com.peekremote.mobile.updater.UpdateState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OptionsSheet(
    prefs: LivePreferences,
    monitors: List<MonitorInfo>,
    activeMonitorId: Int,
    hosts: List<SavedHost>,
    activeHost: SavedHost,
    updateState: UpdateState,
    onPrefsChange: (LivePreferences) -> Unit,
    onSelectMonitor: (Int) -> Unit,
    onSelectHost: (SavedHost) -> Unit,
    onRemoveHost: (SavedHost) -> Unit,
    onAddComputer: () -> Unit,
    onCheckUpdates: () -> Unit,
    onDownloadUpdate: () -> Unit,
    onInstallUpdate: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PeekColors.PanelSolid,
        contentColor = PeekColors.Text,
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                "LIVE OPTIONS",
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                letterSpacing = 2.sp,
                color = PeekColors.Ink,
            )

            // Resolution
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("RESOLUTION", fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.6.sp, color = PeekColors.Muted)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("auto" to "Auto", "480" to "480p", "720" to "720p", "1080" to "1080p").forEach { (id, label) ->
                        OptionChoice(
                            selected = prefs.resolution == id,
                            label = label,
                            onClick = { onPrefsChange(prefs.copy(resolution = id)) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // FPS
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("FRAME RATE", fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.6.sp, color = PeekColors.Muted)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(10, 24, 30).forEach { fps ->
                        OptionChoice(
                            selected = prefs.fps == fps,
                            label = "$fps FPS",
                            onClick = { onPrefsChange(prefs.copy(fps = fps)) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // Monitors (if > 1)
            if (monitors.size > 1) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("MONITOR", fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.6.sp, color = PeekColors.Muted)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        monitors.forEach { m ->
                            OptionChoice(
                                selected = m.id == activeMonitorId,
                                label = "M${m.id}",
                                onClick = { onSelectMonitor(m.id) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = PeekColors.Line)

            // Paired Computers
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("PAIRED COMPUTERS", fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.6.sp, color = PeekColors.Muted)
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .border(1.dp, PeekColors.LineStrong, RoundedCornerShape(3.dp))
                            .clickable(onClick = onAddComputer)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, tint = PeekColors.Ink, modifier = Modifier.size(14.dp))
                        Text("LINK NEW", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = PeekColors.Ink)
                    }
                }

                hosts.forEach { h ->
                    val current = h.id == activeHost.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (current) PeekColors.Ink.copy(alpha = 0.08f) else PeekColors.BgSoft)
                            .border(1.dp, if (current) PeekColors.Ink.copy(alpha = 0.55f) else PeekColors.Line, RoundedCornerShape(4.dp))
                            .clickable { if (!current) onSelectHost(h) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Computer, contentDescription = null, tint = if (current) PeekColors.Ink else PeekColors.Muted, modifier = Modifier.size(18.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(h.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = PeekColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(h.baseUrl, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = PeekColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Unpair",
                            tint = PeekColors.Danger,
                            modifier = Modifier
                                .size(20.dp)
                                .clickable { onRemoveHost(h) },
                        )
                    }
                }
            }

            HorizontalDivider(color = PeekColors.Line)

            // App Updates (Channel-aware: testing vs main)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("APP UPDATES", fontFamily = FontFamily.Monospace, fontSize = 10.sp, letterSpacing = 1.6.sp, color = PeekColors.Muted)
                    Text(
                        text = "v${BuildConfig.APP_VERSION_NAME} · ${BuildConfig.UPDATE_CHANNEL.uppercase()}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = PeekColors.Silver,
                    )
                }

                when (updateState) {
                    is UpdateState.Downloading -> {
                        Text(
                            "Downloading v${updateState.info.version}… ${updateState.percent}%",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = PeekColors.Ink,
                        )
                        LinearProgressIndicator(
                            progress = { updateState.percent / 100f },
                            color = PeekColors.Ink,
                            trackColor = PeekColors.Line,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    is UpdateState.Ready -> {
                        Button(
                            onClick = onInstallUpdate,
                            colors = ButtonDefaults.buttonColors(containerColor = PeekColors.Ink, contentColor = PeekColors.OnInk),
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("INSTALL v${updateState.info.version}", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        }
                    }
                    is UpdateState.Available -> {
                        Button(
                            onClick = onDownloadUpdate,
                            colors = ButtonDefaults.buttonColors(containerColor = PeekColors.Ink, contentColor = PeekColors.OnInk),
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(8.dp))
                            Text("DOWNLOAD v${updateState.info.version}", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        }
                    }
                    else -> {
                        val label = when (updateState) {
                            is UpdateState.Checking -> "Checking GitHub (${BuildConfig.UPDATE_CHANNEL})…"
                            is UpdateState.UpToDate -> "You're on the latest ${BuildConfig.UPDATE_CHANNEL} build."
                            is UpdateState.Error -> "Update check failed: ${updateState.message}"
                            else -> "Follows the ${BuildConfig.UPDATE_CHANNEL} release channel automatically."
                        }
                        Text(label, fontSize = 12.sp, color = if (updateState is UpdateState.Error) PeekColors.Danger else PeekColors.Muted)
                        OutlinedButton(
                            onClick = onCheckUpdates,
                            enabled = updateState !is UpdateState.Checking,
                            shape = RoundedCornerShape(4.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, PeekColors.LineStrong),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("CHECK FOR UPDATES", fontFamily = FontFamily.Monospace, fontSize = 11.sp, letterSpacing = 1.4.sp, color = PeekColors.Ink)
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionsSheet(
    sessions: List<SessionItem>?,
    error: String?,
    onRefresh: () -> Unit,
    onRevoke: (SessionItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PeekColors.PanelSolid,
        contentColor = PeekColors.Text,
        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("ACTIVE SESSIONS", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, letterSpacing = 2.sp, color = PeekColors.Ink)
                Text(
                    "REFRESH",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    color = PeekColors.Silver,
                    modifier = Modifier.clickable(onClick = onRefresh).padding(4.dp),
                )
            }

            if (!error.isNullOrBlank()) {
                Text(error, fontSize = 12.sp, color = PeekColors.Danger)
            }

            when {
                sessions == null -> Text("Loading…", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = PeekColors.Muted)
                sessions.isEmpty() -> Text("No active sessions.", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = PeekColors.Muted)
                else -> sessions.forEach { s ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(PeekColors.BgSoft)
                            .border(1.dp, PeekColors.Line, RoundedCornerShape(4.dp))
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = s.deviceName + if (s.isCurrent) " (You)" else "",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = PeekColors.Ink,
                            )
                            Text(
                                text = "${s.clientIp} · ${s.createdAt}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = PeekColors.Muted,
                            )
                        }
                        Text(
                            text = if (s.isCurrent) "SIGN OUT" else "REMOVE",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = PeekColors.Danger,
                            modifier = Modifier
                                .border(1.dp, PeekColors.Danger.copy(alpha = 0.5f), RoundedCornerShape(3.dp))
                                .clickable { onRevoke(s) }
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun OptionChoice(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .height(38.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(if (selected) PeekColors.Ink else PeekColors.BgSoft)
            .border(1.dp, if (selected) PeekColors.Ink else PeekColors.Line, RoundedCornerShape(3.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label.uppercase(),
            fontFamily = FontFamily.Monospace,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            fontSize = 10.5.sp,
            color = if (selected) PeekColors.OnInk else PeekColors.Silver,
        )
    }
}
