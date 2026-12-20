package com.example.ui.components

import android.content.Context
import android.content.Intent
import com.example.ui.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.VolumeMute
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Report
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.ui.components.ReportPostBottomSheet
import com.example.ui.theme.LightSurfaceVariant
import com.example.ui.theme.WarmCreamBackground
import com.example.ui.theme.WarmCreamButtonBg
import com.example.ui.theme.WarmCreamTextPrimary
import com.example.ui.theme.WarmCreamTextSecondary

data class FullScreenPhotoData(
    val id: String,
    val title: String,
    val imageUrl: String,
    val creatorName: String,
    val creatorUsername: String,
    val creatorAvatar: String,
    val creatorUid: String = "",
    val initialLikes: Int,
    val initialComments: Int,
    val initialIsLiked: Boolean = false,
    val timeAgo: String = "Just now",
    val firestoreDocId: String? = null,
    val shareLink: String = "",
    val sharesCount: Int = 0,
    val viewsCount: Int = 0,
    val isViral: Boolean = false,
    val viralDurationDays: Int = 0,
    val viralDurationHours: Int = 0,
    val viralExpiresAt: String? = null,
    val createdAtMillis: Long = 0L
)

data class PhotoCommentItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    val authorName: String,
    val authorUsername: String,
    val text: String,
    val timeAgo: String = "Just now",
    val isLiked: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullScreenPhotoViewer(
    photoData: FullScreenPhotoData,
    currentUsername: String = "",
    isOwner: Boolean? = null,
    commentsByPostId: Map<String, List<com.example.data.model.CommentEntity>> = emptyMap(),
    onDismiss: () -> Unit,
    onLikeChanged: ((photoId: String, isLiked: Boolean, newCount: Int) -> Unit)? = null,
    onLoadComments: ((photoData: FullScreenPhotoData) -> Unit)? = null,
    onAddComment: ((photoData: FullScreenPhotoData, text: String) -> Unit)? = null,
    onShareChanged: ((photoData: FullScreenPhotoData) -> Unit)? = null,
    onDeletePhoto: ((photoData: FullScreenPhotoData) -> Unit)? = null,
    onReportPhoto: ((photoData: FullScreenPhotoData, reason: String, details: String) -> Unit)? = null,
    onPhotoViewed: ((photoData: FullScreenPhotoData) -> Unit)? = null
) {
    FullScreenPhotoViewer(
        photos = listOf(photoData),
        initialIndex = 0,
        currentUsername = currentUsername,
        isOwner = isOwner,
        commentsByPostId = commentsByPostId,
        onDismiss = onDismiss,
        onLikeChanged = onLikeChanged,
        onLoadComments = onLoadComments,
        onAddComment = onAddComment,
        onShareChanged = onShareChanged,
        onDeletePhoto = onDeletePhoto,
        onReportPhoto = onReportPhoto,
        onPhotoViewed = onPhotoViewed
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullScreenPhotoViewer(
    photos: List<FullScreenPhotoData>,
    initialIndex: Int = 0,
    currentUsername: String = "",
    isOwner: Boolean? = null,
    commentsByPostId: Map<String, List<com.example.data.model.CommentEntity>> = emptyMap(),
    onDismiss: () -> Unit,
    onLikeChanged: ((photoId: String, isLiked: Boolean, newCount: Int) -> Unit)? = null,
    onLoadComments: ((photoData: FullScreenPhotoData) -> Unit)? = null,
    onAddComment: ((photoData: FullScreenPhotoData, text: String) -> Unit)? = null,
    onShareChanged: ((photoData: FullScreenPhotoData) -> Unit)? = null,
    onDeletePhoto: ((photoData: FullScreenPhotoData) -> Unit)? = null,
    onReportPhoto: ((photoData: FullScreenPhotoData, reason: String, details: String) -> Unit)? = null,
    onPhotoViewed: ((photoData: FullScreenPhotoData) -> Unit)? = null
) {
    if (photos.isEmpty()) return

    val displayedPhotos = remember(photos) { mutableStateListOf(*photos.toTypedArray()) }
    if (displayedPhotos.isEmpty()) {
        onDismiss()
        return
    }

    val validIndex = initialIndex.coerceIn(0, displayedPhotos.size - 1)
    val lazyListState = rememberLazyListState(initialFirstVisibleItemIndex = validIndex)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = WarmCreamBackground
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(WarmCreamBackground)
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // 1. TOP APP BAR (Posts Detail Header matching app white theme)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .background(WarmCreamBackground)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("instagram_posts_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = WarmCreamTextPrimary,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Text(
                        text = "Posts",
                        color = WarmCreamTextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        modifier = Modifier.weight(1f)
                    )
                }

                HorizontalDivider(color = Color(0xFFEEEEEE), thickness = 0.5.dp)

                // 2. SCROLLABLE POSTS FEED (LazyColumn allowing vertical scrolling through profile photos/videos)
                LazyColumn(
                    state = lazyListState,
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f),
                    contentPadding = PaddingValues(bottom = 32.dp)
                ) {
                    itemsIndexed(displayedPhotos, key = { index, photo -> "${photo.id}_$index" }) { index, photo ->
                        InstagramPostCard(
                            photoData = photo,
                            photoIndex = index,
                            totalCount = displayedPhotos.size,
                            currentUsername = currentUsername,
                            isOwner = isOwner,
                            commentsByPostId = commentsByPostId,
                            onLikeChanged = onLikeChanged,
                            onLoadComments = onLoadComments,
                            onAddComment = onAddComment,
                            onShareChanged = onShareChanged,
                            onDeletePhoto = { deletedPhoto ->
                                displayedPhotos.remove(deletedPhoto)
                                onDeletePhoto?.invoke(deletedPhoto)
                                if (displayedPhotos.isEmpty()) {
                                    onDismiss()
                                }
                            },
                            onReportPhoto = onReportPhoto,
                            onPhotoViewed = onPhotoViewed
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InstagramPostCard(
    photoData: FullScreenPhotoData,
    photoIndex: Int,
    totalCount: Int,
    currentUsername: String = "",
    isOwner: Boolean? = null,
    commentsByPostId: Map<String, List<com.example.data.model.CommentEntity>> = emptyMap(),
    onLikeChanged: ((photoId: String, isLiked: Boolean, newCount: Int) -> Unit)? = null,
    onLoadComments: ((photoData: FullScreenPhotoData) -> Unit)? = null,
    onAddComment: ((photoData: FullScreenPhotoData, text: String) -> Unit)? = null,
    onShareChanged: ((photoData: FullScreenPhotoData) -> Unit)? = null,
    onDeletePhoto: ((photoData: FullScreenPhotoData) -> Unit)? = null,
    onReportPhoto: ((photoData: FullScreenPhotoData, reason: String, details: String) -> Unit)? = null,
    onPhotoViewed: ((photoData: FullScreenPhotoData) -> Unit)? = null
) {
    LaunchedEffect(photoData.id, photoData.firestoreDocId) {
        onPhotoViewed?.invoke(photoData)
        onLoadComments?.invoke(photoData)
    }
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    var isLiked by remember(photoData.id, photoData.initialIsLiked) { mutableStateOf(photoData.initialIsLiked) }
    var likesCount by remember(photoData.id, photoData.initialLikes) { mutableStateOf(photoData.initialLikes) }
    var sharesCount by remember(photoData.id, photoData.sharesCount) { mutableStateOf(photoData.sharesCount) }
    var showBigHeartAnim by remember { mutableStateOf(false) }
    var isSaved by remember(photoData.id) { mutableStateOf(false) }
    var isMuted by remember { mutableStateOf(false) }

    // Options Menu & Dialog States
    var showOptionsMenu by remember { mutableStateOf(false) }
    var showReportDialog by remember { mutableStateOf(false) }
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }

    val displayUsername = remember(photoData) {
        photoData.creatorUsername.ifEmpty {
            photoData.creatorName.lowercase().replace(" ", "_").ifEmpty { "yousnap_user" }
        }
    }

    val isAccountOwner = remember(photoData, isOwner, currentUsername) {
        if (isOwner != null) {
            isOwner
        } else {
            val cleanCurrent = currentUsername.trim().removePrefix("@")
            val cleanCreator = photoData.creatorUsername.trim().removePrefix("@")
            cleanCurrent.isNotEmpty() && !cleanCurrent.equals("user", ignoreCase = true) && cleanCurrent.equals(cleanCreator, ignoreCase = true)
        }
    }

    // Dynamic Comments State synced with Firestore / ViewModel
    val cleanPhotoId = remember(photoData.id) { photoData.id.removePrefix("photo_") }
    val persistedComments = remember(commentsByPostId, photoData.id, photoData.firestoreDocId, cleanPhotoId) {
        val rawList = commentsByPostId["photo_$cleanPhotoId"]
            ?: commentsByPostId[photoData.id]
            ?: photoData.firestoreDocId?.takeIf { it.isNotBlank() }?.let { commentsByPostId[it] }
            ?: commentsByPostId[cleanPhotoId]
            ?: emptyList()
        rawList.map { c ->
            PhotoCommentItem(
                id = "${c.id}_${c.timestamp}_${c.username}",
                authorName = c.username,
                authorUsername = c.username,
                text = c.text,
                timeAgo = android.text.format.DateUtils.getRelativeTimeSpanString(
                    c.timestamp,
                    System.currentTimeMillis(),
                    android.text.format.DateUtils.MINUTE_IN_MILLIS
                ).toString()
            )
        }
    }
    val localComments = remember(photoData.id) { mutableStateListOf<PhotoCommentItem>() }
    val likedCommentIds = remember(photoData.id) { mutableStateMapOf<String, Boolean>() }
    val commentsList = remember(persistedComments, localComments.size, onAddComment) {
        if (onAddComment != null) persistedComments.reversed() else localComments.toList()
    }
    val displayCommentsCount = maxOf(commentsList.size, photoData.initialComments)
    var showCommentSheet by remember { mutableStateOf(false) }
    var newCommentText by remember { mutableStateOf("") }

    val likeScale by animateFloatAsState(
        targetValue = if (isLiked) 1.25f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "likeScale"
    )

    fun toggleLike() {
        if (!isLiked) {
            isLiked = true
            likesCount += 1
            showBigHeartAnim = true
            onLikeChanged?.invoke(photoData.id, true, likesCount)
        } else {
            isLiked = false
            likesCount = (likesCount - 1).coerceAtLeast(0)
            onLikeChanged?.invoke(photoData.id, false, likesCount)
        }
    }

    val postShareUrl = remember(photoData.id, photoData.firestoreDocId, photoData.shareLink) {
        photoData.shareLink.ifBlank {
            com.example.ui.utils.DeepLinkHelper.buildPostUrl(
                photoData.firestoreDocId?.takeIf { it.isNotBlank() } ?: photoData.id
            )
        }
    }

    val profileShareUrl = remember(photoData.creatorUid, displayUsername) {
        com.example.ui.utils.DeepLinkHelper.buildProfileUrl(
            photoData.creatorUid.ifBlank { displayUsername }
        )
    }

    fun sharePost() {
        val shared = com.example.ui.utils.DeepLinkHelper.shareLinkSheet(
            context = context,
            subject = "YouSnap Photo",
            text = postShareUrl,
            chooserTitle = "Share post via"
        )
        if (!shared) {
            com.example.ui.utils.DeepLinkHelper.copyLinkToClipboard(
                context = context,
                label = "Post Link",
                url = postShareUrl,
                toastMessage = "Post link copied! 🔗"
            )
        }
        sharesCount += 1
        onShareChanged?.invoke(photoData)
    }

    fun toggleSave() {
        isSaved = !isSaved
        val msg = if (isSaved) "Saved to your collection" else "Removed from saved items"
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    // Instagram Gradient Brush for Profile Avatar Ring
    val instagramGradient = remember {
        Brush.sweepGradient(
            listOf(
                Color(0xFFF9CE34),
                Color(0xFFEE2A7B),
                Color(0xFF6228D7),
                Color(0xFFF9CE34)
            )
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(WarmCreamBackground)
            .padding(bottom = 16.dp)
    ) {
        // A) HEADER: Creator Profile Ring + Dynamic Username + Audio Title + 3-dots Menu
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Profile Avatar with Instagram Gradient Ring
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .border(2.dp, instagramGradient, CircleShape)
                    .padding(2.5.dp)
                    .clip(CircleShape)
                    .background(WarmCreamButtonBg),
                contentAlignment = Alignment.Center
            ) {
                if (photoData.creatorAvatar.isNotEmpty() && (photoData.creatorAvatar.startsWith("http") || photoData.creatorAvatar.startsWith("content://"))) {
                    AsyncImage(
                        model = photoData.creatorAvatar,
                        contentDescription = photoData.creatorName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    val initials = if (photoData.creatorName.length >= 2) photoData.creatorName.take(2).uppercase()
                                   else if (photoData.creatorName.isNotEmpty()) photoData.creatorName.take(1).uppercase()
                                   else "Y"
                    Text(
                        text = initials,
                        color = WarmCreamTextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            // Dynamic Username + Audio Track Subtitle
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayUsername,
                    color = WarmCreamTextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = WarmCreamTextSecondary,
                        modifier = Modifier.size(11.dp)
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = "Original Audio - @$displayUsername",
                        color = WarmCreamTextSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Options 3-dots Menu Icon
            Box {
                IconButton(
                    onClick = { showOptionsMenu = true },
                    modifier = Modifier
                        .size(32.dp)
                        .testTag("post_3dot_menu_button_${photoData.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Options",
                        tint = WarmCreamTextPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                DropdownMenu(
                    expanded = showOptionsMenu,
                    onDismissRequest = { showOptionsMenu = false },
                    modifier = Modifier.background(WarmCreamBackground)
                ) {
                    if (isAccountOwner) {
                        // 1. ACCOUNT OWNER OPTIONS: Share Post, Copy Link, Delete
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Share Post",
                                    color = WarmCreamTextPrimary,
                                    fontSize = 14.sp
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Share,
                                    contentDescription = "Share Post",
                                    tint = WarmCreamTextPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            },
                            onClick = {
                                showOptionsMenu = false
                                sharePost()
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Copy Link",
                                    color = WarmCreamTextPrimary,
                                    fontSize = 14.sp
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Link,
                                    contentDescription = "Copy Link",
                                    tint = WarmCreamTextPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            },
                            onClick = {
                                showOptionsMenu = false
                                com.example.ui.utils.DeepLinkHelper.copyLinkToClipboard(
                                    context = context,
                                    label = "Post Link",
                                    url = postShareUrl,
                                    toastMessage = "Post link copied! 🔗"
                                )
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Delete",
                                    color = Color(0xFFFF4D4D),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Delete,
                                    contentDescription = "Delete",
                                    tint = Color(0xFFFF4D4D),
                                    modifier = Modifier.size(20.dp)
                                )
                            },
                            onClick = {
                                showOptionsMenu = false
                                showDeleteConfirmDialog = true
                            }
                        )
                    } else {
                        // 2. OTHER USER OPTIONS: Save photo, Copy Link, Share profile, Report account
                        // Option 1: Save photo
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Save photo",
                                    color = WarmCreamTextPrimary,
                                    fontSize = 14.sp
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.FileDownload,
                                    contentDescription = "Save photo",
                                    tint = WarmCreamTextPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            },
                            onClick = {
                                showOptionsMenu = false
                                Toast.makeText(context, "Photo saved to gallery 📥", Toast.LENGTH_SHORT).show()
                            }
                        )

                        // Option 2: Copy Post Link
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Copy Link",
                                    color = WarmCreamTextPrimary,
                                    fontSize = 14.sp
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Link,
                                    contentDescription = "Copy Link",
                                    tint = WarmCreamTextPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            },
                            onClick = {
                                showOptionsMenu = false
                                com.example.ui.utils.DeepLinkHelper.copyLinkToClipboard(
                                    context = context,
                                    label = "Post Link",
                                    url = postShareUrl,
                                    toastMessage = "Post link copied! 🔗"
                                )
                            }
                        )

                        // Option 3: Share profile
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Share profile",
                                    color = WarmCreamTextPrimary,
                                    fontSize = 14.sp
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Share,
                                    contentDescription = "Share profile",
                                    tint = WarmCreamTextPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            },
                            onClick = {
                                showOptionsMenu = false
                                com.example.ui.utils.DeepLinkHelper.shareLinkSheet(
                                    context = context,
                                    subject = "YouSnap Profile",
                                    text = profileShareUrl,
                                    chooserTitle = "Share profile via"
                                )
                            }
                        )

                        // Option 3: Report Post
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Report Post",
                                    color = Color(0xFFFF4D4D),
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Report,
                                    contentDescription = "Report Post",
                                    tint = Color(0xFFFF4D4D),
                                    modifier = Modifier.size(20.dp)
                                )
                            },
                            onClick = {
                                showOptionsMenu = false
                                showReportDialog = true
                            }
                        )
                    }
                }
            }
        }

        // B) MEDIA CONTENT VIEW (Full-Width with Double-Tap Heart Animation)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f) // Square/Full-Width Instagram ratio
                .background(LightSurfaceVariant)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (!isLiked) {
                                toggleLike()
                            } else {
                                showBigHeartAnim = true
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = photoData.imageUrl,
                contentDescription = photoData.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("instagram_post_image_${photoData.id}")
            )

            // NOTE: "1/2" carousel indicator chip overlay REMOVED per user instructions.

            // Bottom-Right Mute/Unmute Icon Button for media
            Surface(
                color = Color.Black.copy(alpha = 0.65f),
                shape = CircleShape,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp)
                    .clickable { isMuted = !isMuted }
            ) {
                Icon(
                    imageVector = if (isMuted) Icons.Default.VolumeMute else Icons.Default.VolumeUp,
                    contentDescription = "Audio toggle",
                    tint = Color.White,
                    modifier = Modifier
                        .padding(6.dp)
                        .size(16.dp)
                )
            }

            // Big Double-Tap Heart Pop Animation
            LaunchedEffect(showBigHeartAnim) {
                if (showBigHeartAnim) {
                    kotlinx.coroutines.delay(800)
                    showBigHeartAnim = false
                }
            }

            this@Column.AnimatedVisibility(
                visible = showBigHeartAnim,
                enter = scaleIn(spring(dampingRatio = Spring.DampingRatioMediumBouncy)) + fadeIn(),
                exit = scaleOut() + fadeOut()
            ) {
                Icon(
                    imageVector = Icons.Default.Favorite,
                    contentDescription = null,
                    tint = Color(0xFFFF2A6D),
                    modifier = Modifier.size(90.dp)
                )
            }
        }

        // C) ACTION BAR: Like (Heart), Comment, Share, Bookmark (Save)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left Group: Like, Comment, Share
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // 1. LIKE HEART BUTTON
                IconButton(
                    onClick = { toggleLike() },
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("post_like_button_${photoData.id}")
                ) {
                    Icon(
                        imageVector = if (isLiked) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = "Like",
                        tint = if (isLiked) Color(0xFFFF2A6D) else WarmCreamTextPrimary,
                        modifier = Modifier
                            .size(26.dp)
                            .scale(likeScale)
                    )
                }

                // 2. COMMENT BUBBLE BUTTON
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clickable {
                            onLoadComments?.invoke(photoData)
                            showCommentSheet = true
                        }
                        .testTag("post_comment_button_${photoData.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ChatBubbleOutline,
                        contentDescription = "Comment",
                        tint = WarmCreamTextPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                    if (displayCommentsCount > 0) {
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "$displayCommentsCount",
                            color = WarmCreamTextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.5.sp
                        )
                    }
                }

                // 3. SHARE PAPERPLANE BUTTON
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clickable { sharePost() }
                        .testTag("post_share_button_${photoData.id}")
                ) {
                    IconButton(
                        onClick = { sharePost() },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.Send,
                            contentDescription = "Share",
                            tint = WarmCreamTextPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    if (sharesCount > 0) {
                        Text(
                            text = "$sharesCount",
                            color = WarmCreamTextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.5.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            // Right Group: 4. BOOKMARK / SAVE BUTTON
            IconButton(
                onClick = { toggleSave() },
                modifier = Modifier
                    .size(36.dp)
                    .testTag("post_save_button_${photoData.id}")
            ) {
                Icon(
                    imageVector = if (isSaved) Icons.Default.Bookmark else Icons.Outlined.BookmarkBorder,
                    contentDescription = "Save",
                    tint = WarmCreamTextPrimary,
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        // D) LIKES COUNT & LIKED BY SECTION
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
        ) {
            if (likesCount > 0) {
                Text(
                    text = "%,d likes".format(likesCount),
                    color = WarmCreamTextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp
                )
            } else {
                Text(
                    text = "Be the first to like this",
                    color = WarmCreamTextSecondary,
                    fontSize = 12.5.sp
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            // E) CAPTION: Dynamic Username + Real Caption
            if (photoData.title.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = buildAnnotatedString {
                            append(displayUsername)
                            append(" ")
                        },
                        color = WarmCreamTextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp
                    )
                    Text(
                        text = photoData.title,
                        color = WarmCreamTextPrimary,
                        fontSize = 13.5.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
            }

            // F) COMMENTS PREVIEW SECTION
            if (commentsList.isNotEmpty()) {
                commentsList.take(2).forEach { comment ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = comment.authorUsername,
                                color = WarmCreamTextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = comment.text,
                                color = WarmCreamTextPrimary,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Icon(
                            imageVector = if (comment.isLiked) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = "Comment like",
                            tint = if (comment.isLiked) Color(0xFFFF2A6D) else WarmCreamTextSecondary,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }

                if (displayCommentsCount > commentsList.size || commentsList.size > 2) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "View all $displayCommentsCount comments",
                        color = WarmCreamTextSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.clickable {
                            onLoadComments?.invoke(photoData)
                            showCommentSheet = true
                        }
                    )
                }
            } else {
                Text(
                    text = if (displayCommentsCount > 0) "View all $displayCommentsCount comments" else "Add a comment...",
                    color = WarmCreamTextSecondary,
                    fontSize = 12.5.sp,
                    modifier = Modifier.clickable {
                        onLoadComments?.invoke(photoData)
                        showCommentSheet = true
                    }
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            // G) DYNAMIC TIMESTAMP
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = photoData.timeAgo,
                    color = WarmCreamTextSecondary,
                    fontSize = 11.5.sp
                )
            }
        }
    }

    // Delete Confirmation Dialog for Account Owner
    if (showDeleteConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmDialog = false },
            title = { Text("Delete Photo", color = WarmCreamTextPrimary, fontWeight = FontWeight.Bold) },
            text = { Text("Are you sure you want to delete this photo? This action cannot be undone.", color = WarmCreamTextSecondary) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirmDialog = false
                        onDeletePhoto?.invoke(photoData)
                        Toast.makeText(context, "Photo deleted", Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Text("Delete", color = Color(0xFFFF4D4D), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmDialog = false }) {
                    Text("Cancel", color = WarmCreamTextPrimary)
                }
            },
            containerColor = WarmCreamBackground
        )
    }

    // Report Sheet for other user's post
    if (showReportDialog) {
        ReportPostBottomSheet(
            postUsername = displayUsername,
            onReportSubmit = { reason, details ->
                showReportDialog = false
                if (onReportPhoto != null) {
                    onReportPhoto.invoke(photoData, reason, details)
                } else {
                    Toast.makeText(context, "Report submitted for @$displayUsername. Thank you.", Toast.LENGTH_SHORT).show()
                }
            },
            onDismissRequest = { showReportDialog = false }
        )
    }

    // COMMENT MODAL BOTTOM SHEET
    if (showCommentSheet) {
        ModalBottomSheet(
            onDismissRequest = {
                keyboardController?.hide()
                focusManager.clearFocus()
                showCommentSheet = false
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color.White,
            contentColor = Color.Black,
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
            dragHandle = {
                Box(
                    modifier = Modifier
                        .padding(vertical = 12.dp)
                        .width(36.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFFE0E0E0))
                )
            },
            contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.85f)
                    .background(Color.White)
            ) {
                // Comments Title Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Comments ($displayCommentsCount)",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = Color.Black
                    )
                    IconButton(
                        onClick = {
                            keyboardController?.hide()
                            focusManager.clearFocus()
                            showCommentSheet = false
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = Color.Black,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                HorizontalDivider(color = Color(0xFFEEEEEE), thickness = 0.5.dp)

                // Comments List
                if (commentsList.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Outlined.ChatBubbleOutline,
                                contentDescription = null,
                                tint = Color(0xFFBDBDBD),
                                modifier = Modifier.size(48.dp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "No comments yet",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = Color.Black
                            )
                            Text(
                                text = "Start the conversation.",
                                fontSize = 12.5.sp,
                                color = Color(0xFF757575)
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp),
                        contentPadding = PaddingValues(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(commentsList.size, key = { commentsList[it].id }) { idx ->
                            val comment = commentsList[idx]
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFFEE2A7B)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = comment.authorName.take(1).uppercase(),
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp
                                    )
                                }

                                Spacer(modifier = Modifier.width(10.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = comment.authorUsername,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = Color.Black
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = comment.timeAgo,
                                            fontSize = 11.5.sp,
                                            color = Color(0xFF757575)
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = comment.text,
                                        fontSize = 13.sp,
                                        color = Color.Black
                                    )
                                }

                                val isCommentLiked = likedCommentIds[comment.id] ?: comment.isLiked
                                IconButton(
                                    onClick = {
                                        likedCommentIds[comment.id] = !isCommentLiked
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isCommentLiked) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                                        contentDescription = "Like comment",
                                        tint = if (isCommentLiked) Color(0xFFFF2A6D) else Color(0xFF757575),
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Comment Input Box - pinned directly above keyboard or navigation bar
                Surface(
                    color = Color.White,
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.navigationBars.exclude(WindowInsets.ime))
                ) {
                    Column {
                        HorizontalDivider(color = Color(0xFFEEEEEE), thickness = 0.5.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF3897F0)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Y",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            val postCommentAction = {
                                val trimmed = newCommentText.trim()
                                if (trimmed.isNotEmpty()) {
                                    if (onAddComment != null) {
                                        onAddComment.invoke(photoData, trimmed)
                                    } else {
                                        localComments.add(
                                            0,
                                            PhotoCommentItem(
                                                authorName = currentUsername.ifBlank { "You" },
                                                authorUsername = currentUsername.ifBlank { "you" },
                                                text = trimmed,
                                                timeAgo = "Just now"
                                            )
                                        )
                                    }
                                    newCommentText = ""
                                    keyboardController?.hide()
                                    focusManager.clearFocus()
                                    Toast.makeText(context, "Comment posted!", Toast.LENGTH_SHORT).show()
                                }
                            }

                            OutlinedTextField(
                                value = newCommentText,
                                onValueChange = { newCommentText = it },
                                placeholder = {
                                    Text("Add a comment...", color = Color(0xFF757575), fontSize = 13.sp)
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(24.dp),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(onSend = { postCommentAction() }),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = Color(0xFFF5F5F5),
                                    unfocusedContainerColor = Color(0xFFF5F5F5),
                                    focusedBorderColor = Color(0xFF3897F0),
                                    unfocusedBorderColor = Color.Transparent,
                                    focusedTextColor = Color.Black,
                                    unfocusedTextColor = Color.Black
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 46.dp)
                                    .testTag("instagram_comment_input_field")
                            )

                            Spacer(modifier = Modifier.width(8.dp))

                            val hasText = newCommentText.trim().isNotEmpty()

                            IconButton(
                                onClick = postCommentAction,
                                enabled = hasText,
                                modifier = Modifier
                                    .size(38.dp)
                                    .background(
                                        if (hasText) Color(0xFF3897F0) else Color(0xFFEEEEEE),
                                        CircleShape
                                    )
                                    .testTag("instagram_comment_submit_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Send,
                                    contentDescription = "Post",
                                    tint = if (hasText) Color.White else Color(0xFF757575),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
