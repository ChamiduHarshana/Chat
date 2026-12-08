package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sos
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.bluetooth.ConnectionState
import com.example.bluetooth.DiscoveredPeer
import com.example.data.entity.GroupEntity
import com.example.data.entity.PeerEntity
import com.example.ui.components.AnimatedRadarBadge
import com.example.ui.components.BluetoothAlertBanner
import com.example.ui.components.CircularRadarMap
import com.example.ui.components.ConnectionStatusBadge
import com.example.ui.components.PeerAvatar
import com.example.ui.components.RssiSignalIndicator
import com.example.ui.components.UserProfileAvatar
import com.example.viewmodel.BlueChatUiState
import com.example.viewmodel.HomeTab
import com.example.viewmodel.NearbyViewMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.text.style.TextAlign
import com.example.ui.theme.StatusErrorRed

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    uiState: BlueChatUiState,
    selectedTab: HomeTab,
    onSelectTab: (HomeTab) -> Unit,
    onToggleVisibility: (Boolean) -> Unit,
    onToggleGhostMode: (Boolean) -> Unit = {},
    onToggleScan: () -> Unit,
    onConnectPeer: (DiscoveredPeer) -> Unit,
    onOpenChat: (address: String, name: String) -> Unit,
    onOpenGroup: (groupId: String) -> Unit,
    onCreateGroup: (name: String, members: List<Pair<String, String>>) -> Unit,
    onEnableBluetooth: () -> Unit,
    onRequestPermissions: () -> Unit,
    onQuickDrop: () -> Unit = {},
    onNavigateToQrConnect: () -> Unit = {},
    onNavigateToWalkieTalkie: () -> Unit = {},
    onNavigateToTransferHistory: () -> Unit = {},
    onNavigateToMeshSos: () -> Unit = {},
    onQuickSosClick: () -> Unit = {},
    onNavigateToEditProfile: () -> Unit,
    onNavigateToSettings: () -> Unit
) {
    var viewMode by rememberSaveable { mutableStateOf(NearbyViewMode.RADAR) }
    var showCreateGroupDialog by remember { mutableStateOf(false) }

    val candidatePeers = remember(uiState.nearbyPeers, uiState.allKnownPeers) {
        val merged = linkedMapOf<String, String>()
        uiState.nearbyPeers.forEach { peer ->
            merged[peer.address] = peer.name
        }
        uiState.allKnownPeers.forEach { peer ->
            merged.putIfAbsent(peer.address, peer.name)
        }
        merged.entries.map { it.key to it.value }
    }

    if (showCreateGroupDialog) {
        CreateGroupDialog(
            candidatePeers = candidatePeers,
            onDismiss = { showCreateGroupDialog = false },
            onConfirm = { name, members ->
                showCreateGroupDialog = false
                onCreateGroup(name, members)
            }
        )
    }

    val totalChatUnread = remember(uiState.recentConversations) {
        uiState.recentConversations.sumOf { it.unreadCount }
    }
    val totalGroupUnread = remember(uiState.groups) {
        uiState.groups.sumOf { it.unreadCount }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(onClick = onNavigateToEditProfile)
                            .padding(end = 8.dp, top = 4.dp, bottom = 4.dp)
                            .testTag("home_profile_button")
                    ) {
                        UserProfileAvatar(
                            avatarLocalPath = uiState.userPreferences.avatarLocalPath,
                            displayName = uiState.userPreferences.displayName,
                            size = 40.dp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            val prefs = uiState.userPreferences
                            val subParts = buildList {
                                if (prefs.displayName.isNotBlank()) add(prefs.displayName)
                                if (prefs.ghostMode) add(stringResource(R.string.ghost_mode_active_pill))
                                if (prefs.hidePhoneNumber) add("Phone Hidden")
                                else if (prefs.phoneNumber.isNotBlank()) add(prefs.phoneNumber)
                            }
                            if (subParts.isNotEmpty()) {
                                Text(
                                    text = subParts.joinToString(" • "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (prefs.ghostMode) {
                                        MaterialTheme.colorScheme.secondary
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = onQuickSosClick,
                        modifier = Modifier.testTag("home_quick_sos_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Sos,
                            contentDescription = stringResource(R.string.sos_send_button),
                            tint = StatusErrorRed
                        )
                    }
                    IconButton(
                        onClick = onNavigateToSettings,
                        modifier = Modifier.testTag("home_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = stringResource(R.string.settings_title)
                        )
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface
            ) {
                NavigationBarItem(
                    selected = selectedTab == HomeTab.CHATS,
                    onClick = { onSelectTab(HomeTab.CHATS) },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (totalChatUnread > 0) {
                                    Badge { Text("$totalChatUnread") }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Chat,
                                contentDescription = stringResource(R.string.home_tab_chats)
                            )
                        }
                    },
                    label = { Text(stringResource(R.string.home_tab_chats)) },
                    modifier = Modifier.testTag("home_tab_chats")
                )

                NavigationBarItem(
                    selected = selectedTab == HomeTab.GROUPS,
                    onClick = { onSelectTab(HomeTab.GROUPS) },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (totalGroupUnread > 0) {
                                    Badge { Text("$totalGroupUnread") }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Groups,
                                contentDescription = stringResource(R.string.home_tab_groups)
                            )
                        }
                    },
                    label = { Text(stringResource(R.string.home_tab_groups)) },
                    modifier = Modifier.testTag("home_tab_groups")
                )
            }
        },
        floatingActionButton = {
            if (selectedTab == HomeTab.GROUPS) {
                ExtendedFloatingActionButton(
                    onClick = { showCreateGroupDialog = true },
                    icon = { Icon(Icons.Rounded.GroupAdd, contentDescription = null) },
                    text = { Text(stringResource(R.string.create_group_button)) },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.testTag("create_group_fab")
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            if (selectedTab == HomeTab.CHATS) {
                ChatsHomeContent(
                    uiState = uiState,
                    viewMode = viewMode,
                    onChangeViewMode = { viewMode = it },
                    onToggleVisibility = onToggleVisibility,
                    onToggleGhostMode = onToggleGhostMode,
                    onToggleScan = onToggleScan,
                    onConnectPeer = onConnectPeer,
                    onOpenChat = onOpenChat,
                    onEnableBluetooth = onEnableBluetooth,
                    onRequestPermissions = onRequestPermissions,
                    onQuickDrop = onQuickDrop,
                    onNavigateToQrConnect = onNavigateToQrConnect,
                    onNavigateToWalkieTalkie = onNavigateToWalkieTalkie,
                    onNavigateToTransferHistory = onNavigateToTransferHistory,
                    onNavigateToMeshSos = onNavigateToMeshSos
                )
            } else {
                GroupsHomeContent(
                    groups = uiState.groups,
                    onOpenGroup = onOpenGroup,
                    onCreateGroupClick = { showCreateGroupDialog = true }
                )
            }
        }
    }
}

@Composable
private fun ChatsHomeContent(
    uiState: BlueChatUiState,
    viewMode: NearbyViewMode,
    onChangeViewMode: (NearbyViewMode) -> Unit,
    onToggleVisibility: (Boolean) -> Unit,
    onToggleGhostMode: (Boolean) -> Unit,
    onToggleScan: () -> Unit,
    onConnectPeer: (DiscoveredPeer) -> Unit,
    onOpenChat: (address: String, name: String) -> Unit,
    onEnableBluetooth: () -> Unit,
    onRequestPermissions: () -> Unit,
    onQuickDrop: () -> Unit,
    onNavigateToQrConnect: () -> Unit,
    onNavigateToWalkieTalkie: () -> Unit,
    onNavigateToTransferHistory: () -> Unit,
    onNavigateToMeshSos: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 600.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (!uiState.hasPermissions || !uiState.isBluetoothEnabled) {
            item(key = "bt_alert_banner") {
                BluetoothAlertBanner(
                    isBluetoothOff = !uiState.isBluetoothEnabled,
                    isPermissionMissing = !uiState.hasPermissions,
                    onEnableBluetooth = onEnableBluetooth,
                    onRequestPermissions = onRequestPermissions
                )
            }
        }

        item(key = "control_panel") {
            VisibilityAndScanCard(
                isVisible = uiState.isVisible,
                isGhostMode = uiState.userPreferences.ghostMode,
                isScanning = uiState.isScanning,
                canUseBluetooth = uiState.hasPermissions && uiState.isBluetoothEnabled,
                onToggleVisibility = onToggleVisibility,
                onToggleGhostMode = onToggleGhostMode,
                onToggleScan = onToggleScan,
                onQuickDrop = onQuickDrop
            )
        }

        item(key = "quick_actions_row") {
            QuickToolsActionRow(
                onNavigateToQrConnect = onNavigateToQrConnect,
                onNavigateToWalkieTalkie = onNavigateToWalkieTalkie,
                onNavigateToTransferHistory = onNavigateToTransferHistory,
                onNavigateToMeshSos = onNavigateToMeshSos
            )
        }

        item(key = "nearby_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.section_nearby_users),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = "${uiState.nearbyPeers.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier.testTag("home_view_mode_toggle")
                ) {
                    SegmentedButton(
                        selected = viewMode == NearbyViewMode.RADAR,
                        onClick = { onChangeViewMode(NearbyViewMode.RADAR) },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        icon = {
                            Icon(
                                imageVector = Icons.Rounded.Radar,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        modifier = Modifier.testTag("view_mode_radar_button")
                    ) {
                        Text(
                            text = stringResource(R.string.view_mode_radar),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    SegmentedButton(
                        selected = viewMode == NearbyViewMode.LIST,
                        onClick = { onChangeViewMode(NearbyViewMode.LIST) },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        icon = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ViewList,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        modifier = Modifier.testTag("view_mode_list_button")
                    ) {
                        Text(
                            text = stringResource(R.string.view_mode_list),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
        }

        if (viewMode == NearbyViewMode.RADAR) {
            item(key = "nearby_radar_map") {
                AnimatedContent(targetState = viewMode, label = "radar_content") { _ ->
                    CircularRadarMap(
                        peers = uiState.nearbyPeers,
                        activePeerAddress = uiState.activePeerAddress,
                        connectionState = uiState.connectionState,
                        isScanning = uiState.isScanning,
                        radarTransfers = uiState.radarPeerTransfers,
                        onPeerClick = { peer ->
                            if (uiState.activePeerAddress == peer.address &&
                                uiState.connectionState == ConnectionState.Connected
                            ) {
                                onOpenChat(peer.address, peer.name)
                            } else {
                                onConnectPeer(peer)
                            }
                        }
                    )
                }
            }
        } else {
            if (uiState.nearbyPeers.isEmpty()) {
                item(key = "nearby_empty") {
                    EmptySectionCard(
                        icon = Icons.AutoMirrored.Rounded.BluetoothSearching,
                        title = if (uiState.isScanning) {
                            stringResource(R.string.scanning_active)
                        } else {
                            stringResource(R.string.empty_nearby_title)
                        },
                        subtitle = stringResource(R.string.empty_nearby_subtitle)
                    )
                }
            } else {
                items(
                    items = uiState.nearbyPeers,
                    key = { "nearby_${it.address}" }
                ) { peer ->
                    val isActivePeer = uiState.activePeerAddress == peer.address
                    val peerConnState =
                        if (isActivePeer) uiState.connectionState else ConnectionState.Disconnected
                    NearbyPeerCard(
                        peer = peer,
                        connectionState = peerConnState,
                        onConnectClick = { onConnectPeer(peer) },
                        onOpenChatClick = { onOpenChat(peer.address, peer.name) }
                    )
                }
            }
        }

        item(key = "recent_header") {
            Text(
                text = stringResource(R.string.section_recent_chats),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(top = 8.dp)
            )
        }

        if (uiState.recentConversations.isEmpty()) {
            item(key = "recent_empty") {
                EmptySectionCard(
                    icon = Icons.Rounded.Forum,
                    title = stringResource(R.string.empty_recent_title),
                    subtitle = stringResource(R.string.empty_recent_subtitle)
                )
            }
        } else {
            items(
                items = uiState.recentConversations,
                key = { "recent_${it.address}" }
            ) { peer ->
                val isConnected = uiState.activePeerAddress == peer.address &&
                    uiState.connectionState == ConnectionState.Connected
                RecentConversationCard(
                    peer = peer,
                    isOnline = isConnected,
                    onClick = { onOpenChat(peer.address, peer.name) }
                )
            }
        }

        item(key = "bottom_spacer") {
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun GroupsHomeContent(
    groups: List<GroupEntity>,
    onOpenGroup: (String) -> Unit,
    onCreateGroupClick: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 600.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "groups_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.groups_section_title),
                    style = MaterialTheme.typography.titleLarge
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = "${groups.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }

        if (groups.isEmpty()) {
            item(key = "groups_empty") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Groups,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = stringResource(R.string.empty_groups_title),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.empty_groups_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = onCreateGroupClick,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("empty_create_group_button")
                        ) {
                            Icon(Icons.Rounded.GroupAdd, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.create_group_button))
                        }
                    }
                }
            }
        } else {
            items(
                items = groups,
                key = { it.groupId }
            ) { group ->
                GroupCard(
                    group = group,
                    onClick = { onOpenGroup(group.groupId) }
                )
            }
        }

        item(key = "groups_bottom_spacer") {
            Spacer(modifier = Modifier.height(76.dp))
        }
    }
}

@Composable
private fun GroupCard(
    group: GroupEntity,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag("group_card_${group.groupId}"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Groups,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = group.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (group.lastMessageTimestamp > 0L) {
                        Text(
                            text = formatShortTime(group.lastMessageTimestamp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = group.lastMessage?.takeIf { it.isNotBlank() }
                            ?: stringResource(
                                R.string.group_members_count,
                                group.memberNames.size.coerceAtLeast(group.memberAddresses.size)
                            ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (group.unreadCount > 0) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Badge(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ) {
                            Text(
                                text = group.unreadCount.toString(),
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CreateGroupDialog(
    candidatePeers: List<Pair<String, String>>,
    onDismiss: () -> Unit,
    onConfirm: (name: String, members: List<Pair<String, String>>) -> Unit
) {
    var groupName by remember { mutableStateOf("") }
    val selectedMap = remember { mutableStateMapOf<String, Boolean>() }
    val selectedMembers = candidatePeers.filter { selectedMap[it.first] == true }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.create_group_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = groupName,
                    onValueChange = { if (it.length <= 28) groupName = it },
                    label = { Text(stringResource(R.string.group_name_label)) },
                    placeholder = { Text(stringResource(R.string.group_name_hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("create_group_name_input")
                )

                Text(
                    text = stringResource(R.string.select_members_label, selectedMembers.size),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )

                if (candidatePeers.isEmpty()) {
                    Text(
                        text = stringResource(R.string.no_peers_for_group),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(candidatePeers, key = { it.first }) { (address, name) ->
                            val isChecked = selectedMap[address] == true
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { selectedMap[address] = !isChecked }
                                    .padding(horizontal = 4.dp, vertical = 4.dp)
                                    .testTag("create_group_member_$address"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = { checked -> selectedMap[address] = checked }
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = address,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(groupName.trim(), selectedMembers) },
                enabled = groupName.trim().length >= 2,
                modifier = Modifier.testTag("create_group_confirm_button")
            ) {
                Text(stringResource(R.string.create_group_button))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel_button))
            }
        }
    )
}

@Composable
private fun QuickToolsActionRow(
    onNavigateToQrConnect: () -> Unit,
    onNavigateToWalkieTalkie: () -> Unit,
    onNavigateToTransferHistory: () -> Unit,
    onNavigateToMeshSos: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        QuickActionTile(
            icon = Icons.Rounded.QrCode2,
            label = stringResource(R.string.quick_action_qr),
            onClick = onNavigateToQrConnect,
            testTag = "quick_action_qr",
            modifier = Modifier.weight(1f)
        )
        QuickActionTile(
            icon = Icons.Rounded.Radio,
            label = stringResource(R.string.quick_action_walkie),
            onClick = onNavigateToWalkieTalkie,
            testTag = "quick_action_walkie",
            modifier = Modifier.weight(1f)
        )
        QuickActionTile(
            icon = Icons.Rounded.History,
            label = stringResource(R.string.quick_action_history),
            onClick = onNavigateToTransferHistory,
            testTag = "quick_action_history",
            modifier = Modifier.weight(1f)
        )
        QuickActionTile(
            icon = Icons.Rounded.Sos,
            label = stringResource(R.string.quick_action_sos),
            onClick = onNavigateToMeshSos,
            testTag = "quick_action_sos",
            isAlert = true,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun QuickActionTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    testTag: String,
    isAlert: Boolean = false,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (isAlert) {
            StatusErrorRed.copy(alpha = 0.12f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        tonalElevation = 1.dp,
        modifier = modifier
            .height(68.dp)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (isAlert) StatusErrorRed else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                color = if (isAlert) StatusErrorRed else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun VisibilityAndScanCard(
    isVisible: Boolean,
    isGhostMode: Boolean,
    isScanning: Boolean,
    canUseBluetooth: Boolean,
    onToggleVisibility: (Boolean) -> Unit,
    onToggleGhostMode: (Boolean) -> Unit,
    onToggleScan: () -> Unit,
    onQuickDrop: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            if (isVisible && !isGhostMode) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isVisible && !isGhostMode) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                        contentDescription = null,
                        tint = if (isVisible && !isGhostMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isGhostMode) {
                            stringResource(R.string.ghost_mode_active_pill)
                        } else if (isVisible) {
                            stringResource(R.string.home_visible_label)
                        } else {
                            stringResource(R.string.home_hidden_label)
                        },
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = if (isGhostMode) {
                            stringResource(R.string.ghost_mode_subtitle)
                        } else if (isVisible) {
                            "Advertising BLE + RFCOMM channel"
                        } else {
                            "Toggle on so nearby peers can find you"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = isVisible && !isGhostMode,
                    onCheckedChange = onToggleVisibility,
                    enabled = canUseBluetooth,
                    modifier = Modifier.testTag("home_visibility_switch")
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.ghost_mode_title),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = stringResource(R.string.ghost_mode_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = isGhostMode,
                    onCheckedChange = onToggleGhostMode,
                    modifier = Modifier.testTag("home_ghost_mode_switch")
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AnimatedRadarBadge(isScanning = isScanning)
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isScanning) stringResource(R.string.scanning_active) else "Peer Radar",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = if (isScanning) "Listening for 0000ffe0" else "Tap Scan to discover nearby phones",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = onToggleScan,
                    enabled = canUseBluetooth,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isScanning) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    ),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("home_scan_button")
                ) {
                    if (isScanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onSecondary
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Radar,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isScanning) {
                            stringResource(R.string.scan_button_stop)
                        } else {
                            stringResource(R.string.scan_button_start)
                        }
                    )
                }
            }

            FilledTonalButton(
                onClick = onQuickDrop,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("home_quick_drop_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "${stringResource(R.string.airdrop_quick_drop_button)} • Photos, Videos & Files",
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

@Composable
private fun NearbyPeerCard(
    peer: DiscoveredPeer,
    connectionState: ConnectionState,
    onConnectClick: () -> Unit,
    onOpenChatClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("nearby_peer_card_${peer.address}"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PeerAvatar(
                name = peer.name,
                isOnline = connectionState == ConnectionState.Connected
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = peer.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = peer.address,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RssiSignalIndicator(rssi = peer.rssi)
                    if (connectionState != ConnectionState.Disconnected) {
                        ConnectionStatusBadge(state = connectionState)
                    }
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            when (connectionState) {
                ConnectionState.Connected -> {
                    FilledTonalButton(
                        onClick = onOpenChatClick,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("open_chat_button_${peer.address}")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Chat,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.open_chat_button))
                    }
                }
                ConnectionState.Connecting, is ConnectionState.Reconnecting -> {
                    FilledTonalButton(
                        onClick = onOpenChatClick,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text(stringResource(R.string.connecting_button))
                    }
                }
                ConnectionState.Disconnected -> {
                    Button(
                        onClick = onConnectClick,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("connect_peer_button_${peer.address}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Link,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.connect_button))
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentConversationCard(
    peer: PeerEntity,
    isOnline: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag("recent_chat_card_${peer.address}"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PeerAvatar(name = peer.name, isOnline = isOnline)
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = peer.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (peer.lastMessageTimestamp > 0L) {
                        Text(
                            text = formatShortTime(peer.lastMessageTimestamp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (!peer.phoneNumber.isNullOrBlank()) {
                    Text(
                        text = peer.phoneNumber,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = peer.lastMessage ?: "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (peer.unreadCount > 0) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Badge(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ) {
                            Text(
                                text = peer.unreadCount.toString(),
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptySectionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(30.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun formatShortTime(timestamp: Long): String {
    val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    return fmt.format(Date(timestamp))
}
