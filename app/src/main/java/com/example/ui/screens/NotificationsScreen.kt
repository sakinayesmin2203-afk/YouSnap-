package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.model.NotificationEntity
import com.example.ui.Screen
import com.example.ui.YouSnapViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(
    viewModel: YouSnapViewModel,
    modifier: Modifier = Modifier
) {
    val notifications by viewModel.notifications.collectAsState()
    val unreadCount by viewModel.unreadNotificationsCount.collectAsState()
    var selectedAnnouncement by remember { mutableStateOf<NotificationEntity?>(null) }

    val ringGradient = Brush.linearGradient(
        colors = listOf(Color(0xFFF58529), Color(0xFFDD2A7B), Color(0xFF8134AF))
    )

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Notifications",
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        )
                        if (unreadCount > 0) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFFE1306C))
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (unreadCount > 99) "99+" else unreadCount.toString(),
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                },
                actions = {
                    if (unreadCount > 0) {
                        TextButton(
                            onClick = { viewModel.markAllNotificationsAsRead() },
                            modifier = Modifier.testTag("mark_all_notifications_read")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DoneAll,
                                contentDescription = "Mark all read",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Mark read",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                ),
                modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars)
            )
        },
        modifier = modifier.fillMaxSize()
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            if (notifications.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Notifications,
                            contentDescription = "No Notifications",
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            "Activity & Announcements",
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "When someone interacts with your posts or YouSnap sends you a message, you'll see it here.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("notifications_list"),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(notifications, key = { it.docPath.ifBlank { it.id } }) { notif ->
                        val typeLower = notif.type.lowercase()
                        val isAdminOrBroadcast = typeLower == "admin_message" || typeLower == "broadcast"
                        InstagramNotificationRow(
                            notif = notif,
                            ringGradient = ringGradient,
                            onRowClick = {
                                viewModel.markNotificationAsRead(notif.id)
                                if (isAdminOrBroadcast || notif.username.isBlank()) {
                                    selectedAnnouncement = notif
                                } else {
                                    viewModel.navigateTo(Screen.OtherProfile(notif.username))
                                }
                            },
                            onFollowBack = {
                                viewModel.followBackUser(notif.id, notif.username)
                            },
                            onDismiss = {
                                viewModel.removeNotification(notif.id)
                            }
                        )
                    }
                }
            }
        }
    }

    selectedAnnouncement?.let { item ->
        val isBroadcast = item.type.equals("broadcast", ignoreCase = true)
        val dialogTitle = item.title.ifBlank {
            if (isBroadcast) "Announcement" else "Admin Message"
        }
        val dialogBody = item.message.ifBlank { item.detail }.ifBlank { "No additional details." }
        AlertDialog(
            onDismissRequest = { selectedAnnouncement = null },
            icon = {
                Icon(
                    imageVector = if (isBroadcast) Icons.Default.Campaign else Icons.Default.AdminPanelSettings,
                    contentDescription = dialogTitle,
                    tint = if (isBroadcast) Color(0xFFE1306C) else Color(0xFFFF6D00)
                )
            },
            title = {
                Text(
                    text = dialogTitle,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = dialogBody,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = item.time,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { selectedAnnouncement = null },
                    modifier = Modifier.testTag("close_admin_notif_dialog")
                ) {
                    Text("OK", fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }
}

@Composable
private fun InstagramNotificationRow(
    notif: NotificationEntity,
    ringGradient: Brush,
    onRowClick: () -> Unit,
    onFollowBack: () -> Unit,
    onDismiss: () -> Unit
) {
    val typeLower = notif.type.lowercase()
    val isAdminOrBroadcast = typeLower == "admin_message" || typeLower == "broadcast"
    val unreadBg = if (!notif.isRead) {
        Color(0xFFE59424).copy(alpha = 0.09f)
    } else {
        Color.Transparent
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(unreadBg)
            .clickable(onClick = onRowClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("notif_item_${notif.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isAdminOrBroadcast) {
            val isBroadcast = typeLower == "broadcast"
            val accentGradient = Brush.linearGradient(
                colors = if (isBroadcast) {
                    listOf(Color(0xFFE1306C), Color(0xFFF58529))
                } else {
                    listOf(Color(0xFFFF5722), Color(0xFFFF9800))
                }
            )
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(accentGradient),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isBroadcast) Icons.Default.Campaign else Icons.Default.AdminPanelSettings,
                    contentDescription = if (isBroadcast) "Broadcast" else "Admin Message",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
        } else {
            // Avatar with subtle ring & mini badge
            Box(modifier = Modifier.size(46.dp)) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, ringGradient, CircleShape)
                        .padding(2.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    if (notif.userAvatarUrl.isNotBlank() &&
                        (notif.userAvatarUrl.startsWith("http") || notif.userAvatarUrl.startsWith("content://"))
                    ) {
                        AsyncImage(
                            model = notif.userAvatarUrl,
                            contentDescription = notif.username,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Text(
                            text = notif.username.take(1).uppercase().ifBlank { "U" },
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                if (typeLower == "like" || typeLower == "comment") {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(if (typeLower == "like") Color(0xFFE1306C) else Color(0xFF0095F6))
                            .border(1.5.dp, Color.White, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (typeLower == "like") Icons.Default.Favorite else Icons.Default.ChatBubble,
                            contentDescription = typeLower,
                            tint = Color.White,
                            modifier = Modifier.size(10.dp)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        if (isAdminOrBroadcast) {
            val isBroadcast = typeLower == "broadcast"
            val displayTitle = notif.title.ifBlank {
                if (isBroadcast) "Announcement" else "Admin Message"
            }
            val displayMessage = notif.message.ifBlank { notif.detail }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                if (isBroadcast) Color(0xFFE1306C).copy(alpha = 0.14f)
                                else Color(0xFFFF6D00).copy(alpha = 0.14f)
                            )
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = if (isBroadcast) "BROADCAST" else "ADMIN",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isBroadcast) Color(0xFFE1306C) else Color(0xFFE65100)
                        )
                    }
                    Text(
                        text = notif.time,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                    )
                }
                Text(
                    text = displayTitle,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (displayMessage.isNotBlank()) {
                    Text(
                        text = displayMessage,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        } else {
            // Main Instagram-style rich text
            Column(modifier = Modifier.weight(1f)) {
                val annotatedText = buildAnnotatedString {
                    if (notif.username.isNotBlank()) {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)) {
                            append(notif.username)
                        }
                        append(" ")
                    } else if (notif.title.isNotBlank()) {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)) {
                            append(notif.title)
                        }
                        append(" ")
                    }
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f))) {
                        append(notif.detail.ifBlank {
                            when (typeLower) {
                                "follow" -> "started following you."
                                "like" -> "liked your post."
                                "comment" -> "commented on your post."
                                else -> "interacted with you."
                            }
                        })
                    }
                    append(" ")
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f), fontSize = 12.sp)) {
                        append(notif.time)
                    }
                }

                Text(
                    text = annotatedText,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        // Right-side action: Follow Back button, Post/Reel Thumbnail, or Unread dot
        when {
            typeLower == "follow" -> {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (notif.isFollowingBack) {
                        OutlinedButton(
                            onClick = onFollowBack,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier
                                .height(32.dp)
                                .testTag("notif_action_btn_${notif.id}")
                        ) {
                            Text(
                                text = "Following",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    } else {
                        Button(
                            onClick = onFollowBack,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0095F6)),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier
                                .height(32.dp)
                                .testTag("notif_action_btn_${notif.id}")
                        ) {
                            Text(
                                text = "Follow Back",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(28.dp)
                            .testTag("notif_cancel_btn_${notif.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Remove notification",
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            notif.postMediaUrl.isNotBlank() -> {
                val lowerUrl = notif.postMediaUrl.lowercase()
                val isVideo = lowerUrl.endsWith(".mp4") || lowerUrl.endsWith(".mov") ||
                    lowerUrl.endsWith(".mkv") || lowerUrl.endsWith(".webm")
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    AsyncImage(
                        model = notif.postMediaUrl,
                        contentDescription = "Post preview",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    if (isVideo) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Video",
                            tint = Color.White,
                            modifier = Modifier
                                .size(18.dp)
                                .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                                .padding(2.dp)
                        )
                    }
                }
            }

            !notif.isRead -> {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFFF3040))
                )
            }
        }
    }
}
