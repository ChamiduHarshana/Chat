package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.bluetooth.ConnectionState
import com.example.bluetooth.DiscoveredPeer
import com.example.data.entity.TransferState
import com.example.transfer.FileStorageHelper
import com.example.transfer.RadarPeerTransferState
import com.example.transfer.VoicePlaybackState
import com.example.transfer.VoiceRecordingState
import com.example.ui.theme.StatusConnectedBgDark
import com.example.ui.theme.StatusConnectedBgLight
import com.example.ui.theme.StatusConnectedGreen
import com.example.ui.theme.StatusErrorBgDark
import com.example.ui.theme.StatusErrorBgLight
import com.example.ui.theme.StatusErrorRed
import com.example.ui.theme.StatusWarningAmber
import com.example.ui.theme.StatusWarningBgDark
import com.example.ui.theme.StatusWarningBgLight
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun CircularRadarMap(
    peers: List<DiscoveredPeer>,
    activePeerAddress: String?,
    connectionState: ConnectionState,
    isScanning: Boolean,
    radarTransfers: Map<String, RadarPeerTransferState> = emptyMap(),
    onPeerClick: (DiscoveredPeer) -> Unit,
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val ringColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    val surfaceGlow = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.18f)
    val haptic = LocalHapticFeedback.current
    val notifiedCompletions = remember { mutableStateMapOf<String, Long>() }

    LaunchedEffect(radarTransfers) {
        radarTransfers.forEach { (addr, state) ->
            if (state.state == TransferState.COMPLETED &&
                notifiedCompletions[addr] != state.updatedAtMs
            ) {
                notifiedCompletions[addr] = state.updatedAtMs
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "radar_sweep")
    val sweepAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sweep_angle"
    )
    val spinnerAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "transfer_spinner"
    )

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.06f)
                .padding(16.dp)
        ) {
            val density = LocalDensity.current
            val widthPx = with(density) { maxWidth.toPx() }
            val heightPx = with(density) { maxHeight.toPx() }
            val centerPx = Offset(widthPx / 2f, heightPx / 2f)
            val maxRadiusPx = minOf(widthPx, heightPx) / 2f * 0.88f

            Canvas(modifier = Modifier.fillMaxSize()) {
                // Soft radar dish backdrop
                drawCircle(
                    color = surfaceGlow,
                    radius = maxRadiusPx,
                    center = centerPx
                )

                // Three concentric distance rings
                val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f), 0f)
                listOf(0.35f, 0.67f, 1.0f).forEachIndexed { idx, fraction ->
                    drawCircle(
                        color = ringColor,
                        radius = maxRadiusPx * fraction,
                        center = centerPx,
                        style = Stroke(
                            width = if (idx == 2) 1.5.dp.toPx() else 1.dp.toPx(),
                            pathEffect = if (idx < 2) dashEffect else null
                        )
                    )
                }

                // Crosshairs
                drawLine(
                    color = ringColor.copy(alpha = 0.25f),
                    start = Offset(centerPx.x - maxRadiusPx, centerPx.y),
                    end = Offset(centerPx.x + maxRadiusPx, centerPx.y),
                    strokeWidth = 1.dp.toPx()
                )
                drawLine(
                    color = ringColor.copy(alpha = 0.25f),
                    start = Offset(centerPx.x, centerPx.y - maxRadiusPx),
                    end = Offset(centerPx.x, centerPx.y + maxRadiusPx),
                    strokeWidth = 1.dp.toPx()
                )

                // Sweeping scan beam when scanning is active
                if (isScanning) {
                    rotate(degrees = sweepAngle, pivot = centerPx) {
                        val sweepBrush = Brush.sweepGradient(
                            0.0f to Color.Transparent,
                            0.75f to Color.Transparent,
                            0.94f to secondaryColor.copy(alpha = 0.24f),
                            1.0f to primaryColor.copy(alpha = 0.48f),
                            center = centerPx
                        )
                        drawCircle(
                            brush = sweepBrush,
                            radius = maxRadiusPx,
                            center = centerPx
                        )
                        drawLine(
                            color = primaryColor.copy(alpha = 0.85f),
                            start = centerPx,
                            end = Offset(centerPx.x + maxRadiusPx, centerPx.y),
                            strokeWidth = 2.dp.toPx()
                        )
                    }
                }
            }

            // Center user marker
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .border(2.5.dp, MaterialTheme.colorScheme.surface, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "YOU",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimary
                )
            }

            // Plot nearby peers radially by RSSI signal strength
            val nodeWidthPx = with(density) { 64.dp.toPx() }
            val nodeRingCenterYOffsetPx = with(density) { 29.dp.toPx() }
            peers.forEachIndexed { index, peer ->
                val clampedRssi = peer.rssi.coerceIn(-100, -35)
                // Stronger RSSI (-35) -> closer (0.28f), weaker (-100) -> outer (0.90f)
                val normalizedDistance = ((-35f - clampedRssi) / 65f).coerceIn(0f, 1f)
                val radiusFactor = 0.28f + normalizedDistance * 0.62f
                val angleSeed = abs(peer.address.hashCode() + index * 73) % 360
                val angleRad = angleSeed * (PI / 180.0)

                val peerX = centerPx.x + (maxRadiusPx * radiusFactor * cos(angleRad)).toFloat()
                val peerY = centerPx.y + (maxRadiusPx * radiusFactor * sin(angleRad)).toFloat()

                val isConnected = activePeerAddress == peer.address &&
                    connectionState == ConnectionState.Connected
                val peerTransfer = radarTransfers[peer.address]
                val isCompleted = peerTransfer?.state == TransferState.COMPLETED
                val pulseScale by animateFloatAsState(
                    targetValue = if (isCompleted) 1.09f else 1f,
                    animationSpec = spring(dampingRatio = 0.45f, stiffness = 320f),
                    label = "peer_complete_scale"
                )
                val animatedProgress by animateFloatAsState(
                    targetValue = peerTransfer?.progress?.coerceIn(0f, 1f) ?: 0f,
                    animationSpec = tween(durationMillis = 180),
                    label = "peer_transfer_progress"
                )
                val avatarFile = peer.avatarLocalPath?.let { File(it) }?.takeIf { it.exists() }
                val ringTrackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .width(64.dp)
                        .offset {
                            IntOffset(
                                x = (peerX - nodeWidthPx / 2f).roundToInt(),
                                y = (peerY - nodeRingCenterYOffsetPx).roundToInt()
                            )
                        }
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onPeerClick(peer) }
                        .padding(2.dp)
                        .testTag("radar_peer_node_${peer.address}")
                ) {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .scale(pulseScale),
                        contentAlignment = Alignment.Center
                    ) {
                        // Live circular progress / pulse ring
                        if (peerTransfer != null) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val strokePx = 3.5.dp.toPx()
                                val inset = strokePx / 2f
                                val arcSize = Size(size.width - strokePx, size.height - strokePx)
                                val topLeft = Offset(inset, inset)

                                drawArc(
                                    color = ringTrackColor,
                                    startAngle = 0f,
                                    sweepAngle = 360f,
                                    useCenter = false,
                                    topLeft = topLeft,
                                    size = arcSize,
                                    style = Stroke(width = strokePx)
                                )

                                when (peerTransfer.state) {
                                    TransferState.CONNECTING_P2P -> {
                                        drawArc(
                                            color = primaryColor,
                                            startAngle = spinnerAngle,
                                            sweepAngle = 110f,
                                            useCenter = false,
                                            topLeft = topLeft,
                                            size = arcSize,
                                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                                        )
                                    }
                                    TransferState.TRANSFERRING -> {
                                        drawArc(
                                            color = primaryColor,
                                            startAngle = -90f,
                                            sweepAngle = 360f * animatedProgress.coerceAtLeast(0.05f),
                                            useCenter = false,
                                            topLeft = topLeft,
                                            size = arcSize,
                                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                                        )
                                    }
                                    TransferState.COMPLETED -> {
                                        drawCircle(
                                            color = StatusConnectedGreen.copy(alpha = 0.22f),
                                            radius = size.minDimension / 2f
                                        )
                                        drawArc(
                                            color = StatusConnectedGreen,
                                            startAngle = 0f,
                                            sweepAngle = 360f,
                                            useCenter = false,
                                            topLeft = topLeft,
                                            size = arcSize,
                                            style = Stroke(width = strokePx)
                                        )
                                    }
                                    TransferState.CANCELLED, TransferState.FAILED -> {
                                        drawArc(
                                            color = StatusErrorRed,
                                            startAngle = 0f,
                                            sweepAngle = 360f,
                                            useCenter = false,
                                            topLeft = topLeft,
                                            size = arcSize,
                                            style = Stroke(width = strokePx)
                                        )
                                    }
                                    TransferState.NONE -> Unit
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isConnected || isCompleted) StatusConnectedGreen
                                    else MaterialTheme.colorScheme.secondaryContainer
                                )
                                .border(
                                    width = if (peerTransfer != null) 1.5.dp else 2.dp,
                                    color = if (isConnected || isCompleted) MaterialTheme.colorScheme.surface else primaryColor,
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (avatarFile != null) {
                                AsyncImage(
                                    model = avatarFile,
                                    contentDescription = "${peer.name} photo",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Text(
                                    text = peer.name.firstOrNull()?.uppercaseChar()?.toString() ?: "P",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isConnected || isCompleted) Color.White else MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        }

                        if (isCompleted) {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .align(Alignment.BottomEnd)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surface),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = "Drop completed",
                                    tint = StatusConnectedGreen,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        tonalElevation = 2.dp
                    ) {
                        Text(
                            text = peer.name,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }

                    if (peerTransfer != null) {
                        val badgeLabel = when (peerTransfer.state) {
                            TransferState.CONNECTING_P2P -> peerTransfer.statusLabel.ifBlank { "Waiting" }
                            TransferState.TRANSFERRING -> "${(peerTransfer.progress * 100).toInt()}%"
                            TransferState.COMPLETED -> "Sent"
                            TransferState.CANCELLED -> "Declined"
                            TransferState.FAILED -> "Failed"
                            TransferState.NONE -> ""
                        }
                        if (badgeLabel.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (isCompleted) StatusConnectedGreen else primaryColor,
                                modifier = Modifier.padding(top = 1.dp)
                            ) {
                                Text(
                                    text = badgeLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (peers.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 4.dp)
                ) {
                    Text(
                        text = if (isScanning) stringResource(R.string.scanning_active) else "Tap Scan to plot nearby peers",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun AnimatedRadarBadge(
    isScanning: Boolean,
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val infiniteTransition = rememberInfiniteTransition(label = "radar_pulse")
    val pulse by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "radar_ring"
    )

    Box(
        modifier = modifier.size(44.dp),
        contentAlignment = Alignment.Center
    ) {
        if (isScanning) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val maxRadius = size.minDimension / 2f
                val ring1Radius = maxRadius * pulse
                val ring2Radius = maxRadius * ((pulse + 0.5f) % 1f)
                drawCircle(
                    color = primaryColor.copy(alpha = (1f - pulse) * 0.45f),
                    radius = ring1Radius,
                    style = Stroke(width = 2.5.dp.toPx())
                )
                drawCircle(
                    color = secondaryColor.copy(alpha = (1f - ((pulse + 0.5f) % 1f)) * 0.35f),
                    radius = ring2Radius,
                    style = Stroke(width = 2.dp.toPx())
                )
            }
        }
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(
                    if (isScanning) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Radar,
                contentDescription = null,
                tint = if (isScanning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
fun RssiSignalIndicator(
    rssi: Int,
    modifier: Modifier = Modifier
) {
    val activeBars = when {
        rssi >= -60 -> 4
        rssi >= -72 -> 3
        rssi >= -84 -> 2
        else -> 1
    }
    val activeColor = when (activeBars) {
        4 -> StatusConnectedGreen
        3 -> MaterialTheme.colorScheme.primary
        2 -> StatusWarningAmber
        else -> StatusErrorRed
    }
    val inactiveColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Canvas(modifier = Modifier.size(width = 20.dp, height = 14.dp)) {
            val barWidth = size.width / 5.5f
            val gap = barWidth * 0.5f
            for (i in 0 until 4) {
                val barHeight = size.height * ((i + 1) / 4f)
                val x = i * (barWidth + gap)
                val y = size.height - barHeight
                drawRoundRect(
                    color = if (i < activeBars) activeColor else inactiveColor,
                    topLeft = Offset(x, y),
                    size = Size(barWidth, barHeight),
                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                )
            }
        }
        Text(
            text = "$rssi dBm",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun ConnectionStatusBadge(
    state: ConnectionState,
    modifier: Modifier = Modifier
) {
    val isDark = isSystemInDarkTheme()
    val (label, dotColor, bgColor, textColor) = when (state) {
        ConnectionState.Connected -> Quadruple(
            stringResource(R.string.status_connected),
            StatusConnectedGreen,
            if (isDark) StatusConnectedBgDark else StatusConnectedBgLight,
            if (isDark) StatusConnectedGreen else Color(0xFF0A6E47)
        )
        ConnectionState.Connecting -> Quadruple(
            stringResource(R.string.status_connecting),
            StatusWarningAmber,
            if (isDark) StatusWarningBgDark else StatusWarningBgLight,
            if (isDark) StatusWarningAmber else Color(0xFF8A5800)
        )
        is ConnectionState.Reconnecting -> Quadruple(
            stringResource(R.string.status_reconnecting, state.attempt, state.maxAttempts),
            StatusWarningAmber,
            if (isDark) StatusWarningBgDark else StatusWarningBgLight,
            if (isDark) StatusWarningAmber else Color(0xFF8A5800)
        )
        ConnectionState.Disconnected -> Quadruple(
            stringResource(R.string.status_offline),
            MaterialTheme.colorScheme.onSurfaceVariant,
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = bgColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = textColor
            )
        }
    }
}

@Composable
fun BluetoothAlertBanner(
    isBluetoothOff: Boolean,
    isPermissionMissing: Boolean,
    onEnableBluetooth: () -> Unit,
    onRequestPermissions: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!isBluetoothOff && !isPermissionMissing) return

    val isDark = isSystemInDarkTheme()
    val containerColor = if (isDark) StatusErrorBgDark else StatusErrorBgLight
    val accentColor = StatusErrorRed

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isPermissionMissing) Icons.Rounded.Security else Icons.Rounded.BluetoothDisabled,
                    contentDescription = null,
                    tint = accentColor
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isPermissionMissing) {
                        stringResource(R.string.permission_missing_title)
                    } else {
                        stringResource(R.string.bluetooth_off_title)
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (isPermissionMissing) {
                        stringResource(R.string.permission_missing_subtitle)
                    } else {
                        stringResource(R.string.bluetooth_off_subtitle)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = if (isPermissionMissing) onRequestPermissions else onEnableBluetooth,
                colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    text = if (isPermissionMissing) {
                        stringResource(R.string.grant_permissions_button)
                    } else {
                        stringResource(R.string.enable_bluetooth_button)
                    },
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}

@Composable
fun PeerAvatar(
    name: String,
    isOnline: Boolean = false,
    modifier: Modifier = Modifier
) {
    val initial = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "B"
    Box(modifier = modifier.size(46.dp)) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initial,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
        if (isOnline) {
            Box(
                modifier = Modifier
                    .size(13.dp)
                    .align(Alignment.BottomEnd)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(StatusConnectedGreen)
            )
        }
    }
}

@Composable
fun UserProfileAvatar(
    avatarLocalPath: String?,
    displayName: String,
    size: Dp = 40.dp,
    modifier: Modifier = Modifier
) {
    val avatarFile = avatarLocalPath?.let { File(it) }?.takeIf { it.exists() }
    val initial = displayName.trim().firstOrNull()?.uppercaseChar()?.toString()

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (avatarFile != null) {
            AsyncImage(
                model = avatarFile,
                contentDescription = "Profile photo",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else if (!initial.isNullOrBlank()) {
            Text(
                text = initial,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Person,
                contentDescription = "Profile avatar",
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(size * 0.55f)
            )
        }
    }
}

@Composable
fun VoiceRecordingBar(
    recordingState: VoiceRecordingState,
    onCancel: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilledTonalIconButton(
            onClick = onCancel,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer
            ),
            modifier = Modifier
                .size(48.dp)
                .testTag("voice_cancel_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Delete,
                contentDescription = stringResource(R.string.cancel_voice_cd)
            )
        }

        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier.weight(1f)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(StatusErrorRed)
                    )
                    Text(
                        text = FileStorageHelper.formatDurationMs(recordingState.elapsedMs),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                // Live amplitude bars
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    val base = recordingState.amplitudeNormalized.coerceIn(0.15f, 1f)
                    val weights = listOf(0.45f, 0.8f, 1.0f, 0.7f, 0.5f, 0.9f, 0.6f)
                    weights.forEach { w ->
                        val barH = (8f + 16f * (base * w)).dp
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(barH)
                                .clip(RoundedCornerShape(2.dp))
                                .background(MaterialTheme.colorScheme.primary)
                        )
                    }
                }
            }
        }

        FilledIconButton(
            onClick = onSend,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = MaterialTheme.colorScheme.primary
            ),
            modifier = Modifier
                .size(52.dp)
                .testTag("voice_send_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Send,
                contentDescription = stringResource(R.string.stop_voice_cd)
            )
        }
    }
}

@Composable
fun VoiceMessagePlayerBubble(
    messageKey: String,
    uriString: String?,
    durationMs: Long,
    isSentByMe: Boolean,
    playbackState: VoicePlaybackState,
    onTogglePlay: (messageKey: String, uriString: String, durationMs: Long) -> Unit,
    onSeek: (messageKey: String, fraction: Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val isActive = playbackState.activeMessageKey == messageKey
    val isPlaying = isActive && playbackState.isPlaying
    val effectiveDuration = if (isActive && playbackState.durationMs > 0L) {
        playbackState.durationMs
    } else {
        durationMs.coerceAtLeast(1000L)
    }
    val currentPos = if (isActive) playbackState.positionMs else 0L
    val sliderFraction = (currentPos.toFloat() / effectiveDuration.toFloat()).coerceIn(0f, 1f)

    val fgColor = if (isSentByMe) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
    val buttonBg = if (isSentByMe) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.primaryContainer
    val buttonTint = if (isSentByMe) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilledIconButton(
            onClick = {
                if (!uriString.isNullOrBlank()) {
                    onTogglePlay(messageKey, uriString, durationMs)
                }
            },
            enabled = !uriString.isNullOrBlank(),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = buttonBg,
                contentColor = buttonTint
            ),
            modifier = Modifier
                .size(48.dp)
                .testTag("voice_play_button_$messageKey")
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (isPlaying) "Pause voice note" else "Play voice note"
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = null,
                    tint = fgColor.copy(alpha = 0.85f),
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = if (isActive && (isPlaying || currentPos > 0L)) {
                        "${FileStorageHelper.formatDurationMs(currentPos)} / ${FileStorageHelper.formatDurationMs(effectiveDuration)}"
                    } else {
                        "Voice • ${FileStorageHelper.formatDurationMs(effectiveDuration)}"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = fgColor.copy(alpha = 0.9f)
                )
            }
            Slider(
                value = sliderFraction,
                onValueChange = { frac -> onSeek(messageKey, frac) },
                enabled = isActive,
                colors = SliderDefaults.colors(
                    thumbColor = fgColor,
                    activeTrackColor = fgColor,
                    inactiveTrackColor = fgColor.copy(alpha = 0.28f),
                    disabledThumbColor = fgColor.copy(alpha = 0.7f),
                    disabledActiveTrackColor = fgColor.copy(alpha = 0.7f),
                    disabledInactiveTrackColor = fgColor.copy(alpha = 0.28f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .testTag("voice_seek_slider_$messageKey")
            )
        }
    }
}

private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
