package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.bluetooth.BluetoothPermissionHelper
import com.example.ui.components.UserProfileAvatar
import com.example.ui.theme.StatusConnectedGreen
import com.example.ui.theme.StatusErrorRed
import com.example.ui.theme.StatusWarningAmber
import com.example.walkietalkie.WalkieChannelOption
import com.example.walkietalkie.WalkieMemberStatus
import com.example.walkietalkie.WalkieTalkieUiState
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WalkieTalkieScreen(
    uiState: WalkieTalkieUiState,
    channels: List<WalkieChannelOption>,
    memberStatuses: List<WalkieMemberStatus> = emptyList(),
    onSelectChannel: (WalkieChannelOption) -> Unit,
    onPressToTalkStart: () -> Unit,
    onPressToTalkStop: () -> Unit,
    onToggleHandsFree: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleRogerBeep: () -> Unit,
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var hasAudioPerm by remember {
        mutableStateOf(BluetoothPermissionHelper.hasAudioPermission(context))
    }
    val audioPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasAudioPerm = granted
        if (granted) onPressToTalkStart()
    }

    val pttScale by animateFloatAsState(
        targetValue = if (uiState.isTransmitting) 1.07f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "ptt_scale"
    )
    val stateColor = when {
        uiState.isTransmitting -> StatusErrorRed
        uiState.isReceiving -> StatusConnectedGreen
        else -> MaterialTheme.colorScheme.primary
    }

    val infiniteTransition = rememberInfiniteTransition(label = "speaker_pulse")
    val pulseFraction by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse_ring"
    )

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.walkie_title))
                        if (memberStatuses.isNotEmpty()) {
                            val onlineCount = memberStatuses.count { it.isOnline }
                            Text(
                                text = stringResource(R.string.walkie_members_online, onlineCount),
                                style = MaterialTheme.typography.labelSmall,
                                color = StatusConnectedGreen
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("walkie_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Channel Selector Chips (Nearby Open, Groups, 1-on-1 Peers)
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(channels, key = { it.id }) { channel ->
                        FilterChip(
                            selected = uiState.activeChannelId == channel.id,
                            onClick = { onSelectChannel(channel) },
                            label = { Text(channel.label, maxLines = 1) },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("walkie_channel_${channel.id}")
                        )
                    }
                }

                // Online / Connected Members Strip for Selected Channel
                AnimatedVisibility(visible = memberStatuses.isNotEmpty()) {
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("walkie_members_row"),
                        contentPadding = PaddingValues(horizontal = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(memberStatuses, key = { it.address }) { member ->
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (member.isOnline) {
                                    StatusConnectedGreen.copy(alpha = 0.14f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (member.isOnline) {
                                        StatusConnectedGreen.copy(alpha = 0.4f)
                                    } else {
                                        MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                                    }
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 6.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    UserProfileAvatar(
                                        avatarLocalPath = member.avatarPath,
                                        displayName = member.name,
                                        size = 24.dp
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (member.isOnline) StatusConnectedGreen
                                                else MaterialTheme.colorScheme.outline
                                            )
                                    )
                                    Text(
                                        text = member.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                // Active Speaker Spotlight Card with DP Avatar & Waveform
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f)
                    ),
                    border = BorderStroke(1.3.dp, stateColor.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("walkie_spotlight_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = stateColor.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = when {
                                        uiState.isTransmitting -> stringResource(R.string.walkie_transmitting)
                                        uiState.isReceiving -> stringResource(R.string.walkie_receiving)
                                        else -> stringResource(R.string.walkie_standby)
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = stateColor,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                            Text(
                                text = String.format(Locale.US, "%.0f dBFS", uiState.decibels),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        // Speaker Avatar Spotlight with animated acoustic halo
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Box(
                                modifier = Modifier.size(72.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                if (uiState.isSomeoneSpeaking) {
                                    Canvas(modifier = Modifier.matchParentSize()) {
                                        val r = (size.minDimension / 2f) * (0.72f + 0.28f * pulseFraction)
                                        drawCircle(
                                            color = stateColor.copy(alpha = (1f - pulseFraction) * 0.55f),
                                            radius = r,
                                            style = Stroke(width = 3.dp.toPx())
                                        )
                                    }
                                }
                                UserProfileAvatar(
                                    avatarLocalPath = uiState.activeSpeakerDp,
                                    displayName = uiState.activeSpeakerName ?: uiState.activeChannelLabel,
                                    size = 56.dp
                                )
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (uiState.isSomeoneSpeaking) {
                                        uiState.activeSpeakerName ?: "On Air"
                                    } else {
                                        uiState.activeChannelLabel
                                    },
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = when {
                                        uiState.isTransmitting -> "Broadcasting low-latency PCM audio"
                                        uiState.isReceiving -> "Speaking live on ${uiState.activeChannelLabel}"
                                        else -> "Ready — hold PTT button to speak"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                val meterLevel = ((uiState.decibels + 60f) / 60f).coerceIn(0.03f, 1f)
                                LinearProgressIndicator(
                                    progress = { meterLevel },
                                    color = stateColor,
                                    trackColor = stateColor.copy(alpha = 0.16f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(CircleShape)
                                )
                            }
                        }

                        // Live Canvas Audio Waveform
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(58.dp)
                        ) {
                            val bars = uiState.liveWaveform
                            if (bars.isNotEmpty()) {
                                val slotWidth = size.width / bars.size
                                val barWidth = (slotWidth * 0.56f).coerceAtLeast(4f)
                                bars.forEachIndexed { idx, amp ->
                                    val barHeight = (size.height * amp.coerceIn(0.08f, 1f))
                                    val x = idx * slotWidth + (slotWidth - barWidth) / 2f
                                    val y = (size.height - barHeight) / 2f
                                    drawRoundRect(
                                        color = stateColor,
                                        topLeft = Offset(x, y),
                                        size = Size(barWidth, barHeight),
                                        cornerRadius = CornerRadius(6f, 6f)
                                    )
                                }
                            }
                        }

                        uiState.talkClashWarning?.let { warning ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = StatusWarningAmber.copy(alpha = 0.22f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Rounded.Warning, contentDescription = null, tint = StatusWarningAmber)
                                    Text(
                                        text = warning,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                // Tactile Big Hold-to-Talk Button with Haptic & Radial Ring
                val ringBrush = Brush.radialGradient(
                    colors = listOf(
                        stateColor.copy(alpha = 0.30f),
                        stateColor.copy(alpha = 0.04f)
                    )
                )
                Box(
                    modifier = Modifier
                        .size(196.dp)
                        .scale(pttScale)
                        .clip(CircleShape)
                        .background(ringBrush)
                        .padding(18.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                            .background(stateColor)
                            .pointerInput(hasAudioPerm, uiState.handsFreeLocked) {
                                detectTapGestures(
                                    onPress = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        if (!hasAudioPerm) {
                                            audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            return@detectTapGestures
                                        }
                                        if (uiState.handsFreeLocked) {
                                            onToggleHandsFree()
                                        } else {
                                            onPressToTalkStart()
                                            tryAwaitRelease()
                                            onPressToTalkStop()
                                        }
                                    }
                                )
                            }
                            .testTag("walkie_ptt_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (uiState.isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                                contentDescription = "Push to talk",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(44.dp)
                            )
                            Text(
                                text = when {
                                    uiState.handsFreeLocked -> "LOCKED ON AIR"
                                    uiState.isTransmitting -> stringResource(R.string.walkie_transmitting)
                                    else -> stringResource(R.string.walkie_hold_to_talk)
                                },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                // Control Toggles Row
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = uiState.handsFreeLocked,
                        onClick = {
                            if (!hasAudioPerm) {
                                audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else {
                                onToggleHandsFree()
                            }
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (uiState.handsFreeLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        label = { Text(stringResource(R.string.walkie_hands_free)) },
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("walkie_hands_free_chip")
                    )
                    FilterChip(
                        selected = uiState.speakerphoneOn,
                        onClick = onToggleSpeaker,
                        leadingIcon = {
                            Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        label = { Text(stringResource(R.string.walkie_speaker)) },
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("walkie_speaker_chip")
                    )
                    FilterChip(
                        selected = uiState.isMuted,
                        onClick = onToggleMute,
                        leadingIcon = {
                            Icon(
                                if (uiState.isMuted) Icons.Rounded.MicOff else Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        label = { Text(stringResource(R.string.walkie_mute)) },
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("walkie_mute_chip")
                    )
                    FilterChip(
                        selected = uiState.rogerBeepEnabled,
                        onClick = onToggleRogerBeep,
                        leadingIcon = {
                            Icon(
                                imageVector = if (uiState.rogerBeepEnabled) {
                                    Icons.Rounded.NotificationsActive
                                } else {
                                    Icons.Rounded.NotificationsOff
                                },
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        label = {
                            Text(
                                if (uiState.rogerBeepEnabled) {
                                    stringResource(R.string.walkie_roger_beep)
                                } else {
                                    stringResource(R.string.walkie_tones_muted)
                                }
                            )
                        },
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("walkie_sound_cues_chip")
                    )
                }
            }
        }
    }
}
