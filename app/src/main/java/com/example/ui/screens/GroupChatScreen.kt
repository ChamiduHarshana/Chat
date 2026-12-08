package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.TextButton
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.bluetooth.BluetoothConstants
import com.example.bluetooth.ConnectionState
import com.example.data.entity.DeliveryStatus
import com.example.data.entity.GroupEntity
import com.example.data.entity.GroupMessageEntity
import com.example.data.entity.TransferState
import com.example.transfer.ActiveTransferInfo
import com.example.transfer.FileStorageHelper
import com.example.transfer.P2pConnectionState
import com.example.transfer.VoicePlaybackState
import com.example.transfer.VoiceRecordingState
import com.example.ui.components.ConnectionStatusBadge
import com.example.ui.components.VoiceMessagePlayerBubble
import com.example.ui.components.VoiceRecordingBar
import com.example.ui.theme.StatusConnectedGreen
import com.example.ui.theme.StatusErrorRed
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun GroupChatScreen(
    group: GroupEntity,
    connectionState: ConnectionState,
    p2pConnectionState: P2pConnectionState,
    activeTransfers: Map<Long, ActiveTransferInfo>,
    messages: List<GroupMessageEntity>,
    recordingState: VoiceRecordingState,
    playbackState: VoicePlaybackState,
    persistedDraft: String = "",
    onDraftChanged: (String) -> Unit = {},
    onBack: () -> Unit,
    onOpenWalkieTalkie: () -> Unit = {},
    onToggleReaction: (GroupMessageEntity, String) -> Unit = { _, _ -> },
    onTogglePin: (GroupMessageEntity) -> Unit = {},
    onSendMessage: (String) -> Unit,
    onPickPhotosVideos: () -> Unit,
    onPickDocuments: () -> Unit,
    onCancelTransfer: (Long) -> Unit,
    onStartVoiceRecording: () -> Unit,
    onCancelVoiceRecording: () -> Unit,
    onStopAndSendVoice: () -> Unit,
    onToggleVoicePlayback: (messageKey: String, uriString: String, durationMs: Long) -> Unit,
    onSeekVoicePlayback: (messageKey: String, fraction: Float) -> Unit
) {
    var draft by rememberSaveable(group.groupId) { mutableStateOf(persistedDraft) }
    var showAttachmentSheet by remember { mutableStateOf(false) }
    var actionTargetMessage by remember { mutableStateOf<GroupMessageEntity?>(null) }
    val listState = rememberLazyListState()
    val context = LocalContext.current
    val pinnedMessage = remember(messages) { messages.lastOrNull { it.isPinned } }

    LaunchedEffect(group.groupId, persistedDraft) {
        if (draft.isEmpty() && persistedDraft.isNotEmpty()) {
            draft = persistedDraft
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    val selectedActionMsg = actionTargetMessage
    if (selectedActionMsg != null) {
        ModalBottomSheet(
            onDismissRequest = { actionTargetMessage = null },
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "Quick Reactions",
                    style = MaterialTheme.typography.titleMedium
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    listOf("👍", "❤️", "😂", "🔥", "✅").forEach { emoji ->
                        val isActive = selectedActionMsg.reaction == emoji
                        Surface(
                            onClick = {
                                onToggleReaction(selectedActionMsg, emoji)
                                actionTargetMessage = null
                            },
                            shape = CircleShape,
                            color = if (isActive) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("group_react_emoji_$emoji")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(text = emoji, style = MaterialTheme.typography.titleLarge)
                            }
                        }
                    }
                }
                FilledTonalButton(
                    onClick = {
                        onTogglePin(selectedActionMsg)
                        actionTargetMessage = null
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("group_toggle_pin_button")
                ) {
                    Icon(Icons.Rounded.PushPin, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        if (selectedActionMsg.isPinned) {
                            stringResource(R.string.unpin_button)
                        } else {
                            "Pin Message"
                        }
                    )
                }
            }
        }
    }

    if (showAttachmentSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAttachmentSheet = false },
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Wifi,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.attachment_sheet_title),
                        style = MaterialTheme.typography.titleLarge
                    )
                }

                val p2pLabel = when (p2pConnectionState) {
                    is P2pConnectionState.Connected -> "Wi-Fi Direct linked (${p2pConnectionState.groupOwnerAddress})"
                    P2pConnectionState.Connecting -> "Negotiating Wi-Fi Direct group…"
                    P2pConnectionState.Discovering -> "Searching Wi-Fi Direct peer…"
                    is P2pConnectionState.Error -> p2pConnectionState.reason
                    P2pConnectionState.Idle -> stringResource(R.string.wifi_direct_ready_label)
                }
                Text(
                    text = p2pLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                GroupAttachmentOptionCard(
                    icon = Icons.Rounded.PhotoLibrary,
                    title = stringResource(R.string.attach_photo_video_title),
                    subtitle = stringResource(R.string.attach_photo_video_subtitle),
                    testTag = "group_attach_photos_videos_button",
                    onClick = {
                        showAttachmentSheet = false
                        onPickPhotosVideos()
                    }
                )

                GroupAttachmentOptionCard(
                    icon = Icons.Rounded.Description,
                    title = stringResource(R.string.attach_document_zip_title),
                    subtitle = stringResource(R.string.attach_document_zip_subtitle),
                    testTag = "group_attach_documents_button",
                    onClick = {
                        showAttachmentSheet = false
                        onPickDocuments()
                    }
                )
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("group_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = group.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.group_members_count,
                                    group.memberNames.size.coerceAtLeast(group.memberAddresses.size)
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            ConnectionStatusBadge(state = connectionState)
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = onOpenWalkieTalkie,
                        modifier = Modifier.testTag("group_walkie_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Radio,
                            contentDescription = stringResource(R.string.walkie_title)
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
                .imePadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 600.dp)
            ) {
                if (group.memberNames.isNotEmpty()) {
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(group.memberNames) { memberName ->
                            AssistChip(
                                onClick = {},
                                label = {
                                    Text(
                                        text = memberName,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            )
                        }
                    }
                }

                if (pinnedMessage != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("group_pinned_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PushPin,
                                contentDescription = stringResource(R.string.pinned_banner_label),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.pinned_banner_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = pinnedMessage.text.ifBlank {
                                        pinnedMessage.fileName ?: "Voice message"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            TextButton(
                                onClick = { onTogglePin(pinnedMessage) },
                                modifier = Modifier.testTag("group_unpin_banner_button")
                            ) {
                                Text(stringResource(R.string.unpin_button))
                            }
                        }
                    }
                }

                if (messages.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Card(
                            shape = RoundedCornerShape(22.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primaryContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Groups,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                                Text(
                                    text = group.name,
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "Send offline messages, photos, files, or voice notes to everyone in this group.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(
                            items = messages,
                            key = { it.id }
                        ) { msg ->
                            val liveTransfer = activeTransfers[msg.id]
                            AnimatedVisibility(
                                visible = true,
                                enter = fadeIn() + slideInVertically { it / 4 }
                            ) {
                                when {
                                    msg.isVoiceMessage -> {
                                        GroupVoiceBubbleItem(
                                            message = msg,
                                            liveTransfer = liveTransfer,
                                            playbackState = playbackState,
                                            onCancelTransfer = { onCancelTransfer(msg.id) },
                                            onTogglePlay = onToggleVoicePlayback,
                                            onSeek = onSeekVoicePlayback,
                                            onLongClick = { actionTargetMessage = msg }
                                        )
                                    }
                                    msg.isFileAttachment -> {
                                        GroupFileAttachmentBubble(
                                            message = msg,
                                            liveTransfer = liveTransfer,
                                            onCancelTransfer = { onCancelTransfer(msg.id) },
                                            onOpenFile = {
                                                msg.localUri?.let { uri ->
                                                    FileStorageHelper.openFileIntent(context, uri, msg.mimeType)
                                                }
                                            },
                                            onLongClick = { actionTargetMessage = msg }
                                        )
                                    }
                                    else -> {
                                        GroupTextBubbleItem(
                                            message = msg,
                                            onLongClick = { actionTargetMessage = msg }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                ) {
                    if (recordingState.isRecording) {
                        VoiceRecordingBar(
                            recordingState = recordingState,
                            onCancel = onCancelVoiceRecording,
                            onSend = onStopAndSendVoice
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilledTonalIconButton(
                                    onClick = { showAttachmentSheet = true },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("group_attach_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AttachFile,
                                        contentDescription = stringResource(R.string.attach_cd)
                                    )
                                }

                                OutlinedTextField(
                                    value = draft,
                                    onValueChange = {
                                        if (it.length <= BluetoothConstants.MAX_MESSAGE_LENGTH) {
                                            draft = it
                                            onDraftChanged(it)
                                        }
                                    },
                                    placeholder = {
                                        Text(stringResource(R.string.message_input_hint))
                                    },
                                    maxLines = 4,
                                    shape = RoundedCornerShape(20.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("group_message_input")
                                )

                                if (draft.isNotBlank()) {
                                    FilledIconButton(
                                        onClick = {
                                            onSendMessage(draft)
                                            draft = ""
                                        },
                                        colors = IconButtonDefaults.filledIconButtonColors(
                                            containerColor = MaterialTheme.colorScheme.primary
                                        ),
                                        modifier = Modifier
                                            .size(52.dp)
                                            .testTag("group_send_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.Send,
                                            contentDescription = stringResource(R.string.send_cd)
                                        )
                                    }
                                } else {
                                    FilledIconButton(
                                        onClick = onStartVoiceRecording,
                                        colors = IconButtonDefaults.filledIconButtonColors(
                                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                        ),
                                        modifier = Modifier
                                            .size(52.dp)
                                            .testTag("group_mic_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Mic,
                                            contentDescription = stringResource(R.string.record_voice_cd)
                                        )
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupVoiceBubbleItem(
    message: GroupMessageEntity,
    liveTransfer: ActiveTransferInfo?,
    playbackState: VoicePlaybackState,
    onCancelTransfer: () -> Unit,
    onTogglePlay: (String, String, Long) -> Unit,
    onSeek: (String, Float) -> Unit,
    onLongClick: () -> Unit
) {
    val isMe = message.isSentByMe
    val state = liveTransfer?.state ?: message.transferState
    val progress = liveTransfer?.progress ?: message.transferProgress
    val bubbleShape = if (isMe) {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 4.dp)
    } else {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 4.dp, bottomEnd = 18.dp)
    }
    val containerColor = if (isMe) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val textColor = if (isMe) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isMe) Arrangement.End else Arrangement.Start
    ) {
        Column(horizontalAlignment = if (isMe) Alignment.End else Alignment.Start) {
            Surface(
                shape = bubbleShape,
                color = containerColor,
                modifier = Modifier
                    .widthIn(min = 250.dp, max = 310.dp)
                    .combinedClickable(onClick = {}, onLongClick = onLongClick)
                    .testTag("group_voice_bubble_${message.id}")
            ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (!isMe) {
                    Text(
                        text = message.senderName,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                VoiceMessagePlayerBubble(
                    messageKey = "grp_${message.id}",
                    uriString = message.localUri,
                    durationMs = message.voiceDurationMs,
                    isSentByMe = isMe,
                    playbackState = playbackState,
                    onTogglePlay = onTogglePlay,
                    onSeek = onSeek
                )

                if (state == TransferState.TRANSFERRING || state == TransferState.CONNECTING_P2P) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LinearProgressIndicator(
                            progress = { progress.coerceIn(0f, 1f) },
                            modifier = Modifier.weight(1f),
                            color = textColor,
                            trackColor = textColor.copy(alpha = 0.25f)
                        )
                        IconButton(
                            onClick = onCancelTransfer,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.cancel_transfer_cd),
                                tint = textColor,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.align(Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = formatGroupTime(message.timestamp),
                        style = MaterialTheme.typography.labelSmall,
                        color = textColor.copy(alpha = 0.78f)
                    )
                    if (message.isPinned) {
                        Icon(
                            imageVector = Icons.Rounded.PushPin,
                            contentDescription = "Pinned",
                            tint = textColor.copy(alpha = 0.85f),
                            modifier = Modifier.size(12.dp)
                        )
                    }
                    if (isMe) {
                        val icon = when (message.deliveryStatus) {
                            DeliveryStatus.DELIVERED -> Icons.Rounded.DoneAll
                            DeliveryStatus.FAILED -> Icons.Rounded.ErrorOutline
                            DeliveryStatus.QUEUED, DeliveryStatus.SENDING -> Icons.Rounded.Schedule
                            DeliveryStatus.SENT -> Icons.Rounded.Check
                        }
                        Icon(
                            imageVector = icon,
                            contentDescription = message.deliveryStatus.name,
                            tint = textColor.copy(alpha = 0.85f),
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
            if (!message.reaction.isNullOrBlank()) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    tonalElevation = 1.dp,
                    modifier = Modifier.padding(top = 2.dp, start = 4.dp, end = 4.dp)
                ) {
                    Text(
                        text = message.reaction,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupFileAttachmentBubble(
    message: GroupMessageEntity,
    liveTransfer: ActiveTransferInfo?,
    onCancelTransfer: () -> Unit,
    onOpenFile: () -> Unit,
    onLongClick: () -> Unit
) {
    val isMe = message.isSentByMe
    val state = liveTransfer?.state ?: message.transferState
    val progress = liveTransfer?.progress ?: message.transferProgress
    val speedMbps = liveTransfer?.speedMbps ?: 0.0
    val isImage = message.mimeType?.startsWith("image/") == true

    val bubbleShape = if (isMe) {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 4.dp)
    } else {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 4.dp, bottomEnd = 18.dp)
    }
    val containerColor = if (isMe) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = if (isMe) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isMe) Arrangement.End else Arrangement.Start
    ) {
        Column(horizontalAlignment = if (isMe) Alignment.End else Alignment.Start) {
            Surface(
                shape = bubbleShape,
                color = containerColor,
                modifier = Modifier
                    .widthIn(min = 220.dp, max = 300.dp)
                    .combinedClickable(onClick = {}, onLongClick = onLongClick)
                    .testTag("group_file_bubble_${message.id}")
            ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!isMe) {
                    Text(
                        text = message.senderName,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                if (isImage && !message.localUri.isNullOrBlank()) {
                    AsyncImage(
                        model = message.localUri,
                        contentDescription = message.fileName ?: "Group image",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(155.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = state == TransferState.COMPLETED, onClick = onOpenFile)
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val fileIcon = when {
                        message.mimeType?.startsWith("video/") == true -> Icons.Rounded.VideoFile
                        message.mimeType?.contains("pdf") == true -> Icons.Rounded.PictureAsPdf
                        message.mimeType?.contains("zip") == true -> Icons.Rounded.FolderZip
                        else -> Icons.Rounded.Description
                    }
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = fileIcon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = message.fileName ?: "Attachment",
                            style = MaterialTheme.typography.titleSmall,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = FileStorageHelper.formatBytes(message.fileSize),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentColor.copy(alpha = 0.8f)
                        )
                    }
                }

                if (state == TransferState.TRANSFERRING || state == TransferState.CONNECTING_P2P) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            progress = { progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            val pct = (progress * 100).toInt()
                            Text(
                                text = "$pct% • ${String.format(Locale.US, "%.2f", speedMbps)} MB/s",
                                style = MaterialTheme.typography.labelSmall,
                                color = contentColor
                            )
                            IconButton(
                                onClick = onCancelTransfer,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.cancel_transfer_cd),
                                    tint = StatusErrorRed,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = when (state) {
                                TransferState.COMPLETED -> "Wi-Fi Direct • Done"
                                TransferState.CANCELLED -> "Cancelled"
                                TransferState.FAILED -> "Failed"
                                else -> ""
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = contentColor.copy(alpha = 0.8f)
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (state == TransferState.COMPLETED && !message.localUri.isNullOrBlank()) {
                                FilledTonalButton(
                                    onClick = onOpenFile,
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    modifier = Modifier.height(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = stringResource(R.string.open_file_button),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                            Text(
                                text = formatGroupTime(message.timestamp),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentColor.copy(alpha = 0.75f)
                            )
                        }
                    }
                }
            }
        }
            if (!message.reaction.isNullOrBlank()) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    tonalElevation = 1.dp,
                    modifier = Modifier.padding(top = 2.dp, start = 4.dp, end = 4.dp)
                ) {
                    Text(
                        text = message.reaction,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupTextBubbleItem(
    message: GroupMessageEntity,
    onLongClick: () -> Unit
) {
    val isMe = message.isSentByMe
    val bubbleShape = if (isMe) {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 4.dp)
    } else {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 4.dp, bottomEnd = 18.dp)
    }
    val containerColor = if (isMe) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val textColor = if (isMe) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isMe) Arrangement.End else Arrangement.Start
    ) {
        Column(horizontalAlignment = if (isMe) Alignment.End else Alignment.Start) {
            Surface(
                shape = bubbleShape,
                color = containerColor,
                modifier = Modifier
                    .widthIn(max = 310.dp)
                    .combinedClickable(onClick = {}, onLongClick = onLongClick)
                    .testTag("group_bubble_${message.id}")
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    if (!isMe) {
                        Text(
                            text = message.senderName,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = textColor
                    )
                    Row(
                        modifier = Modifier.align(Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = formatGroupTime(message.timestamp),
                            style = MaterialTheme.typography.labelSmall,
                            color = textColor.copy(alpha = 0.78f)
                        )
                        if (message.isPinned) {
                            Icon(
                                imageVector = Icons.Rounded.PushPin,
                                contentDescription = "Pinned",
                                tint = textColor.copy(alpha = 0.85f),
                                modifier = Modifier.size(12.dp)
                            )
                        }
                        if (isMe) {
                            val (icon, tint) = when (message.deliveryStatus) {
                                DeliveryStatus.QUEUED -> Icons.Rounded.Schedule to textColor.copy(alpha = 0.75f)
                                DeliveryStatus.SENDING -> Icons.Rounded.Schedule to textColor.copy(alpha = 0.85f)
                                DeliveryStatus.SENT -> Icons.Rounded.Check to textColor.copy(alpha = 0.9f)
                                DeliveryStatus.DELIVERED -> Icons.Rounded.DoneAll to StatusConnectedGreen
                                DeliveryStatus.FAILED -> Icons.Rounded.ErrorOutline to StatusErrorRed
                            }
                            Icon(
                                imageVector = icon,
                                contentDescription = message.deliveryStatus.name,
                                tint = tint,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }
            if (!message.reaction.isNullOrBlank()) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    tonalElevation = 1.dp,
                    modifier = Modifier.padding(top = 2.dp, start = 4.dp, end = 4.dp)
                ) {
                    Text(
                        text = message.reaction,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun GroupAttachmentOptionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private fun formatGroupTime(timestamp: Long): String {
    val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    return fmt.format(Date(timestamp))
}
