package com.example.ui.screens

import com.example.ui.Toast
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import coil.compose.AsyncImage
import coil.request.videoFrameMillis
import com.example.R
import com.example.data.model.HomePostItem
import com.example.data.model.ReelEntity
import com.example.ui.Screen
import com.example.ui.StoryModel
import com.example.ui.YouSnapViewModel
import com.example.ui.components.CommentBottomSheet
import com.example.ui.components.ReportPostBottomSheet
import com.example.ui.components.FullScreenPhotoData
import com.example.ui.components.FullScreenPhotoViewer
import com.example.ui.components.CdnVideoPlayer
import com.example.ui.components.HomeFeedEntry
import com.example.ui.components.HomeFeedNativeVideoAdCard
import com.example.ui.components.buildHomeFeedWithAds
import com.example.ui.components.FullScreenStoryNativeAd
import com.example.ui.components.StoryFeedEntry
import com.example.ui.components.buildStoryQueueWithAds
import com.example.ui.theme.WarmCreamBackground
import com.example.ui.theme.WarmCreamTextPrimary
import com.example.ui.theme.WarmCreamTextSecondary
import kotlinx.coroutines.delay
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: YouSnapViewModel,
    reels: List<ReelEntity>,
    onNavigateTo: (Screen) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    var selectedReelForComments by remember { mutableStateOf<ReelEntity?>(null) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // State to manage story playback dialog
    var activeStory by remember { mutableStateOf<StoryModel?>(null) }

    // User Story Cards - All active stories from Firestore
    val currentProfile by viewModel.profileState.collectAsState()
    val personalPhotos by viewModel.personalPhotosState.collectAsState()
    val allStories by viewModel.allStories.collectAsState()

    // Observe active post opened on Home Screen (e.g. from user profiles)
    val selectedHomePost by viewModel.selectedHomePost.collectAsState()
    val homePostCommentsMap by viewModel.homePostComments.collectAsState()
    val homePostLikedState by viewModel.homePostLikedState.collectAsState()
    val homePostLikesCount by viewModel.homePostLikesCount.collectAsState()
    val homePostSharesCount by viewModel.homePostSharesCount.collectAsState()
    val homePostBookmarked by viewModel.homePostBookmarked.collectAsState()
    val isHomeRefreshing by viewModel.isHomeRefreshing.collectAsState()
    val userPrivacyMap by viewModel.userPrivacyMap.collectAsState()
    val otherUserIsFollowing by viewModel.otherUserIsFollowing.collectAsState()
    val followedTargetUids by viewModel.followedTargetUids.collectAsState()
    val dataSaverEnabled by viewModel.dataSaverMode.collectAsState()
    val currentUid = viewModel.activeUserUid().orEmpty()

    val visiblePersonalPhotos = remember(personalPhotos, userPrivacyMap, otherUserIsFollowing, followedTargetUids, currentProfile, currentUid) {
        personalPhotos.filter { photo ->
            val creator = photo.creatorUsername.lowercase()
            val isOwner = viewModel.isOwnedByCurrentUser(photo.creatorUsername, photo.creatorUid)
            val isPrivate = userPrivacyMap[creator] ?: false
            val isFollowing = viewModel.isFollowingUser(photo.creatorUsername, photo.creatorUid)
            !isPrivate || isOwner || isFollowing
        }.distinctBy { if (it.imageUrl.isNotEmpty()) it.imageUrl else "${it.id}" }
    }

    val visibleReels = remember(reels, userPrivacyMap, otherUserIsFollowing, followedTargetUids, currentProfile, currentUid) {
        reels.filter { reel ->
            val creator = reel.creatorUsername.lowercase()
            val isOwner = viewModel.isOwnedByCurrentUser(reel.creatorUsername, reel.creatorUid)
            val isPrivate = userPrivacyMap[creator] ?: false
            val isFollowing = viewModel.isFollowingUser(reel.creatorUsername, reel.creatorUid)
            !isPrivate || isOwner || isFollowing
        }.distinctBy { if (it.mediaUrl.isNotEmpty()) it.mediaUrl else "${it.creatorUsername}_${it.timestamp}" }
    }

    val homeFeedEntries = remember(visiblePersonalPhotos, visibleReels) {
        buildHomeFeedWithAds(
            photos = visiblePersonalPhotos,
            reels = visibleReels,
            adInterval = 5
        )
    }

    var activePostForComments by remember { mutableStateOf<HomePostItem?>(null) }
    var activePostCommentInput by remember { mutableStateOf("") }
    var selectedPhotoForViewer by remember { mutableStateOf<FullScreenPhotoData?>(null) }
    var postToReport by remember { mutableStateOf<HomePostItem?>(null) }
    var reelToReport by remember { mutableStateOf<ReelEntity?>(null) }
    var isFeedMuted by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    var isLifecycleResumed by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isLifecycleResumed = true
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                isLifecycleResumed = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val isAnyOverlayOpen = activeStory != null ||
        selectedPhotoForViewer != null ||
        activePostForComments != null ||
        selectedReelForComments != null ||
        postToReport != null ||
        reelToReport != null
    val canAutoPlayFeed = isLifecycleResumed && !isAnyOverlayOpen

    val activePlayingFeedKey by remember(dataSaverEnabled) {
        derivedStateOf {
            if (!canAutoPlayFeed) return@derivedStateOf null
            val minVisibleFraction = if (dataSaverEnabled) 0.60f else 0.30f
            val layoutInfo = listState.layoutInfo
            val viewportStart = layoutInfo.viewportStartOffset
            val viewportEnd = layoutInfo.viewportEndOffset
            layoutInfo.visibleItemsInfo
                .filter {
                    val k = it.key as? String
                    k?.startsWith("reel_") == true || k?.startsWith("home_ad_") == true
                }
                .mapNotNull { info ->
                    val itemStart = info.offset
                    val itemEnd = info.offset + info.size
                    val visiblePx = (minOf(itemEnd, viewportEnd) - maxOf(itemStart, viewportStart)).coerceAtLeast(0)
                    if (info.size > 0 && visiblePx >= (info.size * minVisibleFraction).toInt()) {
                        (info.key as String) to visiblePx
                    } else null
                }
                .maxByOrNull { it.second }
                ?.first
        }
    }

    var debouncedPlayingFeedKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(activePlayingFeedKey, dataSaverEnabled) {
        if (!dataSaverEnabled || activePlayingFeedKey == null) {
            debouncedPlayingFeedKey = activePlayingFeedKey
        } else {
            delay(200L)
            debouncedPlayingFeedKey = activePlayingFeedKey
        }
    }

    LaunchedEffect(debouncedPlayingFeedKey, visibleReels) {
        val activeKey = debouncedPlayingFeedKey ?: return@LaunchedEffect
        if (!activeKey.startsWith("reel_")) return@LaunchedEffect
        val activeReel = visibleReels.firstOrNull { reel ->
            "reel_${reel.id}_${reel.timestamp}_${reel.mediaUrl.hashCode()}" == activeKey
        }
        if (activeReel != null) {
            viewModel.recordReelViewOnce(activeReel.id)
        }
    }

    // Scroll to top when a photo is opened from a user's profile
    LaunchedEffect(selectedHomePost) {
        if (selectedHomePost != null) {
            listState.animateScrollToItem(0)
        }
    }


    // Sync with Supabase Storage when Home is displayed
    LaunchedEffect(Unit) {
        viewModel.refreshHomeFeed(showIndicator = false)
    }

    // Trigger loading comments when a reel is selected
    LaunchedEffect(selectedReelForComments) {
        selectedReelForComments?.let {
            viewModel.loadCommentsForReel(it.id)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(WarmCreamBackground) // Warm Beige / Light Cream Theme
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. TOP BAR: Large 'YouSnap' title on left & Search and Profile icons on right
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(WarmCreamBackground)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (selectedHomePost != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                viewModel.clearOpenedHomePost()
                                val popped = viewModel.navigateBack()
                                if (!popped) {
                                    viewModel.clearAndNavigateTo(Screen.Home)
                                }
                            }
                            .padding(vertical = 4.dp, horizontal = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = WarmCreamTextPrimary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Posts",
                            color = WarmCreamTextPrimary,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    Text(
                        text = "YouSnap",
                        color = WarmCreamTextPrimary,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("yousnap_header_title")
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { onNavigateTo(Screen.Search) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Search",
                            tint = WarmCreamTextPrimary,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    IconButton(
                        onClick = {
                            onNavigateTo(Screen.Settings)
                        },
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("home_top_menu_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Menu,
                            contentDescription = "Menu",
                            tint = WarmCreamTextPrimary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            // 2. CORE FEED SCROLLY (With Pull-To-Refresh)
            PullToRefreshBox(
                isRefreshing = isHomeRefreshing,
                onRefresh = { viewModel.refreshHomeFeed() },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("home_feed_list")
                ) {
                    // Item A: Horizontal Stories Tray (Instagram Style Compact Circle)
                    val activeStoriesList = allStories.filterNot {
                        com.example.ui.utils.FeedRankingAlgorithm.isStoryExpired(it)
                    }
                    val myStory = activeStoriesList.find {
                        viewModel.isOwnedByCurrentUser(it.ownerUsername, it.userId.ifBlank { it.creatorUid })
                    }
                    val otherStories = activeStoriesList.filter {
                        !viewModel.isOwnedByCurrentUser(it.ownerUsername, it.userId.ifBlank { it.creatorUid })
                    }

                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                        ) {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                // 1. MY STORY / ADD STORY
                                item(key = "my_story_slot") {
                                    if (myStory != null) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center,
                                            modifier = Modifier
                                                .clickable { activeStory = myStory }
                                                .testTag("my_uploaded_story_item")
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(68.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        Brush.linearGradient(
                                                            colors = listOf(Color(0xFFE59424), Color(0xFFF56040), Color(0xFFC48B5E))
                                                        )
                                                    )
                                                    .padding(2.5.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .clip(CircleShape)
                                                        .background(Color.White)
                                                        .padding(2.dp)
                                                ) {
                                                    if (myStory.mediaType == "text") {
                                                        val gStart = remember(myStory.bgGradientStart) {
                                                            try { Color(android.graphics.Color.parseColor(myStory.bgGradientStart.ifBlank { "#E59424" })) }
                                                            catch (_: Exception) { Color(0xFFE59424) }
                                                        }
                                                        val gEnd = remember(myStory.bgGradientEnd) {
                                                            try { Color(android.graphics.Color.parseColor(myStory.bgGradientEnd.ifBlank { "#C48B5E" })) }
                                                            catch (_: Exception) { Color(0xFFC48B5E) }
                                                        }
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxSize()
                                                                .clip(CircleShape)
                                                                .background(Brush.verticalGradient(listOf(gStart, gEnd))),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Text(
                                                                text = myStory.caption.take(12).ifBlank { "Aa" },
                                                                color = Color.White,
                                                                fontSize = 10.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                textAlign = TextAlign.Center,
                                                                maxLines = 2,
                                                                overflow = TextOverflow.Ellipsis,
                                                                modifier = Modifier.padding(4.dp)
                                                            )
                                                        }
                                                    } else {
                                                        val myStoryThumbModel = remember(myStory.mediaUrl, myStory.mediaType) {
                                                            if (myStory.mediaType == "video" || myStory.mediaUrl.lowercase().let {
                                                                    it.endsWith(".mp4") || it.endsWith(".mov") || it.endsWith(".mkv") || it.endsWith(".webm")
                                                                }
                                                            ) {
                                                                coil.request.ImageRequest.Builder(context)
                                                                    .data(myStory.mediaUrl)
                                                                    .videoFrameMillis(500L)
                                                                    .crossfade(true)
                                                                    .build()
                                                            } else {
                                                                myStory.mediaUrl
                                                            }
                                                        }
                                                        AsyncImage(
                                                            model = myStoryThumbModel,
                                                            contentDescription = "My Story",
                                                            contentScale = ContentScale.Crop,
                                                            modifier = Modifier.fillMaxSize().clip(CircleShape)
                                                        )
                                                    }
                                                }
                                            }
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = "Your story",
                                                color = WarmCreamTextPrimary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    } else {
                                        // Add Story Button
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center,
                                            modifier = Modifier
                                                .clickable { onNavigateTo(Screen.Create) }
                                                .testTag("add_story_button")
                                        ) {
                                            Box(
                                                modifier = Modifier.size(68.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(64.dp)
                                                        .clip(CircleShape)
                                                        .background(Color(0xFFE8DFC8))
                                                        .border(1.5.dp, Color(0xFFC48B5E).copy(alpha = 0.4f), CircleShape),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    if (currentProfile.profilePic.isNotEmpty() && (currentProfile.profilePic.startsWith("content://") || currentProfile.profilePic.startsWith("http"))) {
                                                        AsyncImage(
                                                            model = currentProfile.profilePic,
                                                            contentDescription = "Profile Photo",
                                                            contentScale = ContentScale.Crop,
                                                            modifier = Modifier.fillMaxSize()
                                                        )
                                                    } else {
                                                        Text(
                                                            text = currentProfile.name.take(1).uppercase().ifEmpty { "U" },
                                                            color = WarmCreamTextPrimary,
                                                            fontWeight = FontWeight.Bold,
                                                            fontSize = 20.sp
                                                        )
                                                    }
                                                }
                                                Box(
                                                    modifier = Modifier
                                                        .size(22.dp)
                                                        .align(Alignment.BottomEnd)
                                                        .clip(CircleShape)
                                                        .background(Color(0xFF0095F6))
                                                        .border(2.dp, Color.White, CircleShape),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Add,
                                                        contentDescription = "Add Story",
                                                        tint = Color.White,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                }
                                            }
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = "Your story",
                                                color = WarmCreamTextPrimary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }
                                }

                                // 2. OTHER STORIES
                                items(
                                    items = otherStories,
                                    key = { it.firestoreDocId.ifBlank { "${it.userId.ifBlank { it.ownerUsername }}_${it.storyId}" } }
                                ) { story ->
                                    val hasViewed = story.viewerIds.any { viewer ->
                                        (currentUid.isNotBlank() && viewer == currentUid) ||
                                            (currentProfile.username.isNotBlank() && viewer.equals(currentProfile.username, ignoreCase = true))
                                    }
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                        modifier = Modifier.clickable { activeStory = story }
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(68.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (hasViewed) {
                                                        Brush.linearGradient(listOf(Color.LightGray, Color.Gray))
                                                    } else {
                                                        Brush.linearGradient(listOf(Color(0xFFE59424), Color(0xFFF56040), Color(0xFFC48B5E)))
                                                    }
                                                )
                                                .padding(2.5.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .clip(CircleShape)
                                                    .background(Color.White)
                                                    .padding(2.dp)
                                            ) {
                                                if (story.mediaType == "text") {
                                                    val gStart = remember(story.bgGradientStart) {
                                                        try { Color(android.graphics.Color.parseColor(story.bgGradientStart.ifBlank { "#E59424" })) }
                                                        catch (_: Exception) { Color(0xFFE59424) }
                                                    }
                                                    val gEnd = remember(story.bgGradientEnd) {
                                                        try { Color(android.graphics.Color.parseColor(story.bgGradientEnd.ifBlank { "#C48B5E" })) }
                                                        catch (_: Exception) { Color(0xFFC48B5E) }
                                                    }
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .clip(CircleShape)
                                                            .background(Brush.verticalGradient(listOf(gStart, gEnd))),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Text(
                                                            text = story.caption.take(12).ifBlank { "Aa" },
                                                            color = Color.White,
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            textAlign = TextAlign.Center,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis,
                                                            modifier = Modifier.padding(4.dp)
                                                        )
                                                    }
                                                } else {
                                                    val storyThumbModel = remember(story.mediaUrl, story.mediaType) {
                                                        if (story.mediaType == "video" || story.mediaUrl.lowercase().let {
                                                                it.endsWith(".mp4") || it.endsWith(".mov") || it.endsWith(".mkv") || it.endsWith(".webm")
                                                            }
                                                        ) {
                                                            coil.request.ImageRequest.Builder(context)
                                                                .data(story.mediaUrl)
                                                                .videoFrameMillis(500L)
                                                                .crossfade(true)
                                                                .build()
                                                        } else {
                                                            story.mediaUrl
                                                        }
                                                    }
                                                    AsyncImage(
                                                        model = storyThumbModel,
                                                        contentDescription = "Story from ${story.ownerUsername}",
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize().clip(CircleShape)
                                                    )
                                                }
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = story.ownerUsername,
                                            color = WarmCreamTextPrimary,
                                            fontSize = 11.sp,
                                            fontWeight = if (hasViewed) FontWeight.Normal else FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 64.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                // Item B1: Dynamic Profile-Opened Post (if user clicked a photo from any user's profile)
                selectedHomePost?.let { profilePost ->
                    item(key = "profile_opened_post_${profilePost.id}") {
                        LaunchedEffect(profilePost.firestoreDocId, profilePost.id) {
                            viewModel.recordPhotoViewOnce(profilePost)
                            viewModel.loadCommentsForHomePost(profilePost.id, profilePost.firestoreDocId)
                        }
                        val cleanProfilePostId = profilePost.id.removePrefix("photo_")
                        val photoKey = "photo_$cleanProfilePostId"
                        val isLiked = homePostLikedState[photoKey] ?: homePostLikedState[profilePost.id] ?: profilePost.initialIsLiked
                        val likesCount = homePostLikesCount[photoKey] ?: homePostLikesCount[profilePost.id] ?: profilePost.initialLikes
                        val sharesCount = homePostSharesCount[photoKey] ?: homePostSharesCount[profilePost.id] ?: profilePost.sharesCount
                        val commentsForPost = homePostCommentsMap[photoKey]
                            ?: homePostCommentsMap[profilePost.id]
                            ?: profilePost.firestoreDocId?.takeIf { it.isNotBlank() }?.let { homePostCommentsMap[it] }
                            ?: homePostCommentsMap[cleanProfilePostId]
                            ?: emptyList()
                        val displayCommentsCount = maxOf(profilePost.initialComments, commentsForPost.size)
                        val isBookmarked = homePostBookmarked[photoKey] ?: homePostBookmarked[profilePost.id] ?: false

                        val isOwner = viewModel.isOwnedByCurrentUser(profilePost.creatorUsername, profilePost.creatorUid)

                        val postItem = HomePostItem(
                            id = profilePost.id,
                            username = profilePost.creatorUsername,
                            userDisplayName = profilePost.creatorName,
                            userAvatarUrl = profilePost.creatorAvatar,
                            creatorUid = profilePost.creatorUid,
                            imageUrl = profilePost.imageUrl,
                            caption = profilePost.title,
                            likesCount = likesCount,
                            commentsCount = displayCommentsCount,
                            sharesCount = sharesCount,
                            isLiked = isLiked,
                            isBookmarked = isBookmarked,
                            timeAgo = profilePost.timeAgo,
                            firestoreDocId = profilePost.firestoreDocId
                        )

                        FeedPhotoPostCard(
                            post = postItem,
                            shareUrl = viewModel.getPhotoShareUrl(profilePost),
                            isLiked = isLiked,
                            likesCount = likesCount,
                            commentsCount = postItem.commentsCount,
                            isBookmarked = isBookmarked,
                            onLikeToggle = { viewModel.toggleLikeHomePost(profilePost.id) },
                            onCommentClick = {
                                viewModel.loadCommentsForHomePost(postItem.id, profilePost.firestoreDocId)
                                activePostForComments = postItem
                            },
                            onShareClick = {
                                val postUrl = viewModel.getPhotoShareUrl(profilePost)
                                val shared = com.example.ui.utils.DeepLinkHelper.shareLinkSheet(
                                    context = context,
                                    subject = "YouSnap Post",
                                    text = postUrl,
                                    chooserTitle = "Share via"
                                )
                                if (!shared) {
                                    com.example.ui.utils.DeepLinkHelper.copyLinkToClipboard(
                                        context = context,
                                        label = "Post Link",
                                        url = postUrl,
                                        toastMessage = "Link copied! 🔗"
                                    )
                                }
                                viewModel.incrementPostShares(profilePost)
                            },
                            onBookmarkToggle = {
                                val saved = viewModel.toggleBookmarkHomePost(profilePost.id)
                                Toast.makeText(
                                    context,
                                    if (saved) "Post saved to bookmarks! 📌" else "Post removed from bookmarks!",
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            onProfileClick = {
                                viewModel.openUserProfile(profilePost.creatorUsername, profilePost.creatorUid)
                            },
                            onPhotoClick = {
                                selectedPhotoForViewer = profilePost
                            },
                            onDismissBanner = {
                                viewModel.clearOpenedHomePost()
                            },
                            isOwner = isOwner,
                            onDeleteClick = if (isOwner) {
                                {
                                    viewModel.deletePhotoPost(
                                        postId = profilePost.firestoreDocId?.takeIf { it.isNotBlank() } ?: profilePost.id,
                                        imageUrl = profilePost.imageUrl,
                                        creatorUsername = profilePost.creatorUsername,
                                        creatorUid = profilePost.creatorUid
                                    ) {
                                        viewModel.clearOpenedHomePost()
                                    }
                                }
                            } else null,
                            onRequestReport = {
                                postToReport = postItem
                            }
                        )
                    }
                }

                // Empty State when no real posts or reels exist yet
                if (visibleReels.isEmpty() && selectedHomePost == null && visiblePersonalPhotos.isEmpty()) {
                    item(key = "home_empty_state") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp, horizontal = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text("📸", fontSize = 56.sp)
                                Spacer(modifier = Modifier.height(16.dp))
                                Text(
                                    text = "No Posts Available",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 20.sp,
                                    color = WarmCreamTextPrimary
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Be the first creator to share a photo or video on YouSnap!",
                                    fontSize = 14.sp,
                                    color = WarmCreamTextSecondary,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(24.dp))
                                Button(
                                    onClick = { onNavigateTo(Screen.Create) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFF0095F6)
                                    ),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Create Post / Reel",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp
                                    )
                                }
                            }
                        }
                    }
                }

                // Unified Home Feed: Photos, Auto-Playing Video Reels, and Native Video Ads every 5 posts
                if (homeFeedEntries.isNotEmpty()) {
                    items(
                        items = homeFeedEntries,
                        key = { entry ->
                            when (entry) {
                                is HomeFeedEntry.Photo -> "personal_photo_${entry.photo.id}"
                                is HomeFeedEntry.Video -> "reel_${entry.reel.id}_${entry.reel.timestamp}_${entry.reel.mediaUrl.hashCode()}"
                                is HomeFeedEntry.NativeAd -> "home_ad_${entry.adSlotId}"
                            }
                        }
                    ) { entry ->
                        when (entry) {
                            is HomeFeedEntry.Photo -> {
                                val photo = entry.photo
                                LaunchedEffect(photo.firestoreDocId, photo.id) {
                                    viewModel.recordPhotoViewOnce(photo)
                                }
                                val postId = "photo_${photo.id}"
                                val isLiked = homePostLikedState[postId] ?: homePostLikedState[photo.id] ?: photo.initialIsLiked
                                val currentLikes = homePostLikesCount[postId] ?: homePostLikesCount[photo.id] ?: photo.initialLikes
                                val currentShares = homePostSharesCount[postId] ?: homePostSharesCount[photo.id] ?: photo.sharesCount
                                val loadedCommentsSize = (homePostCommentsMap[postId]
                                    ?: homePostCommentsMap[photo.id]
                                    ?: photo.firestoreDocId?.takeIf { it.isNotBlank() }?.let { homePostCommentsMap[it] })?.size ?: 0
                                val currentCommentsCount = maxOf(photo.initialComments, loadedCommentsSize)
                                val isPhotoOwner = viewModel.isOwnedByCurrentUser(photo.creatorUsername, photo.creatorUid)

                                val postItem = HomePostItem(
                                    id = postId,
                                    username = photo.creatorUsername,
                                    userDisplayName = photo.creatorName,
                                    userAvatarUrl = photo.creatorAvatar,
                                    userInitials = photo.creatorName.take(2).uppercase().ifEmpty { "ME" },
                                    creatorUid = photo.creatorUid,
                                    location = "YouSnap",
                                    imageUrl = photo.imageUrl,
                                    caption = photo.title,
                                    hashtags = "",
                                    likesCount = currentLikes,
                                    commentsCount = currentCommentsCount,
                                    sharesCount = currentShares,
                                    isLiked = isLiked,
                                    timeAgo = photo.timeAgo,
                                    isFromUserProfile = true,
                                    firestoreDocId = photo.firestoreDocId
                                )

                                FeedPhotoPostCard(
                                    post = postItem,
                                    shareUrl = viewModel.getPhotoShareUrl(photo),
                                    isLiked = isLiked,
                                    likesCount = currentLikes,
                                    commentsCount = currentCommentsCount,
                                    isBookmarked = false,
                                    onLikeToggle = { viewModel.toggleLikeHomePost(postId) },
                                    onCommentClick = {
                                        viewModel.loadCommentsForHomePost(postItem.id, photo.firestoreDocId)
                                        activePostForComments = postItem
                                    },
                                    onShareClick = {
                                        val postUrl = viewModel.getPhotoShareUrl(photo)
                                        val shared = com.example.ui.utils.DeepLinkHelper.shareLinkSheet(
                                            context = context,
                                            subject = "YouSnap Post",
                                            text = postUrl,
                                            chooserTitle = "Share via"
                                        )
                                        if (!shared) {
                                            com.example.ui.utils.DeepLinkHelper.copyLinkToClipboard(
                                                context = context,
                                                label = "Post Link",
                                                url = postUrl,
                                                toastMessage = "Link copied! 🔗"
                                            )
                                        }
                                        viewModel.incrementPostShares(photo)
                                    },
                                    onBookmarkToggle = {
                                        Toast.makeText(context, "Post saved to bookmarks! 📌", Toast.LENGTH_SHORT).show()
                                    },
                                    onProfileClick = {
                                        viewModel.openUserProfile(photo.creatorUsername, photo.creatorUid)
                                    },
                                    onPhotoClick = {
                                        selectedPhotoForViewer = photo.copy(
                                            initialIsLiked = isLiked,
                                            initialLikes = currentLikes,
                                            initialComments = currentCommentsCount,
                                            sharesCount = currentShares
                                        )
                                    },
                                    onDismissBanner = null,
                                    isOwner = isPhotoOwner,
                                    onDeleteClick = if (isPhotoOwner) {
                                        {
                                            viewModel.deletePhotoPost(photo.firestoreDocId?.takeIf { it.isNotBlank() } ?: photo.id, photo.imageUrl, photo.creatorUsername, photo.creatorUid) {}
                                        }
                                    } else null,
                                    onRequestReport = {
                                        postToReport = postItem
                                    }
                                )
                            }

                            is HomeFeedEntry.Video -> {
                                val reel = entry.reel
                                val itemKey = "reel_${reel.id}_${reel.timestamp}_${reel.mediaUrl.hashCode()}"
                                val isReelOwner = viewModel.isOwnedByCurrentUser(reel.creatorUsername, reel.creatorUid)
                                InstagramFeedPost(
                                    reel = reel,
                                    shareUrl = viewModel.getReelShareUrl(reel),
                                    isOwner = isReelOwner,
                                    isAutoPlayActive = canAutoPlayFeed && debouncedPlayingFeedKey == itemKey,
                                    dataSaverMode = dataSaverEnabled,
                                    isMuted = isFeedMuted,
                                    onToggleMute = { isFeedMuted = !isFeedMuted },
                                    onDeleteClick = if (isReelOwner) {
                                        { viewModel.deleteReelVideo(reel) {} }
                                    } else null,
                                    onRequestReport = {
                                        reelToReport = reel
                                    },
                                    onLikeToggle = { viewModel.toggleLikeReel(reel) },
                                    onCommentClick = {
                                        viewModel.loadCommentsForReel(reel.id)
                                        selectedReelForComments = reel
                                    },
                                    onFollowToggle = { viewModel.toggleFollowCreator(reel) },
                                    onShareClick = {
                                        val reelUrl = viewModel.getReelShareUrl(reel)
                                        val shared = com.example.ui.utils.DeepLinkHelper.shareLinkSheet(
                                            context = viewModel.app,
                                            subject = "YouSnap Reel",
                                            text = reelUrl,
                                            chooserTitle = "Share via"
                                        )
                                        if (!shared) {
                                            com.example.ui.utils.DeepLinkHelper.copyLinkToClipboard(
                                                context = viewModel.app,
                                                label = "Reel Link",
                                                url = reelUrl,
                                                toastMessage = "Link copied!"
                                            )
                                        }
                                        viewModel.incrementReelShares(reel)
                                    },
                                    onProfileClick = {
                                        viewModel.openUserProfile(reel.creatorUsername, reel.creatorUid)
                                    },
                                    onReelClick = {
                                        onNavigateTo(
                                            Screen.Reels(
                                                startReelId = reel.id,
                                                startMediaUrl = reel.mediaUrl
                                            )
                                        )
                                    }
                                )
                            }

                            is HomeFeedEntry.NativeAd -> {
                                val adKey = "home_ad_${entry.adSlotId}"
                                HomeFeedNativeVideoAdCard(
                                    adSlotId = entry.adSlotId,
                                    isAutoPlayActive = canAutoPlayFeed && debouncedPlayingFeedKey == adKey,
                                    adUnitId = entry.adUnitId
                                )
                            }
                        }
                    }
                }
            }
        }
        }

        // 3. COMMENTS BOTTOM SHEET (Home Feed Posts)
        activePostForComments?.let { post ->
            val cleanActiveId = post.id.removePrefix("photo_")
            val commentsForPost = homePostCommentsMap["photo_$cleanActiveId"]
                ?: homePostCommentsMap[post.id]
                ?: post.firestoreDocId?.takeIf { it.isNotBlank() }?.let { homePostCommentsMap[it] }
                ?: homePostCommentsMap[cleanActiveId]
                ?: emptyList()
            CommentBottomSheet(
                comments = commentsForPost,
                commentText = activePostCommentInput,
                onCommentTextChange = { activePostCommentInput = it },
                onPostComment = {
                    if (activePostCommentInput.trim().isNotEmpty()) {
                        viewModel.addCommentToHomePost(post.id, activePostCommentInput)
                        activePostCommentInput = ""
                    }
                },
                onDismissRequest = { activePostForComments = null },
                sheetState = sheetState
            )
        }

        // FULLSCREEN VIEWER (from Home Feed Photo clicks)
        selectedPhotoForViewer?.let { photo ->
            val isPhotoOwner = viewModel.isOwnedByCurrentUser(photo.creatorUsername, photo.creatorUid)
            val cleanViewerId = photo.id.removePrefix("photo_")
            val viewerKey = "photo_$cleanViewerId"
            val viewerLikes = homePostLikesCount[viewerKey] ?: homePostLikesCount[photo.id] ?: photo.initialLikes
            val viewerIsLiked = homePostLikedState[viewerKey] ?: homePostLikedState[photo.id] ?: photo.initialIsLiked
            val viewerShares = homePostSharesCount[viewerKey] ?: homePostSharesCount[photo.id] ?: photo.sharesCount
            val viewerCommentsCount = maxOf(
                photo.initialComments,
                (homePostCommentsMap[viewerKey] ?: homePostCommentsMap[photo.id] ?: emptyList()).size
            )
            DisposableEffect(photo.id, photo.firestoreDocId) {
                viewModel.setAdCreatorContextForPhoto(photo)
                onDispose { viewModel.clearAdCreatorContext() }
            }
            FullScreenPhotoViewer(
                photoData = photo.copy(
                    initialLikes = viewerLikes,
                    initialIsLiked = viewerIsLiked,
                    initialComments = viewerCommentsCount,
                    sharesCount = viewerShares
                ),
                currentUsername = currentProfile?.username ?: "",
                isOwner = isPhotoOwner,
                commentsByPostId = homePostCommentsMap,
                onDismiss = { selectedPhotoForViewer = null },
                onLikeChanged = { _, liked, count ->
                    viewModel.notifyPhotoLikedFromViewer(photo, liked, count)
                },
                onLoadComments = { p ->
                    viewModel.loadCommentsForHomePost(p.id, p.firestoreDocId)
                },
                onAddComment = { p, text ->
                    viewModel.addCommentToHomePost("photo_${p.id.removePrefix("photo_")}", text)
                },
                onShareChanged = { p ->
                    viewModel.incrementPostShares(p)
                },
                onDeletePhoto = if (isPhotoOwner) {
                    { photoToDelete ->
                        viewModel.deletePhotoPost(
                            postId = photoToDelete.firestoreDocId?.takeIf { it.isNotBlank() } ?: photoToDelete.id,
                            imageUrl = photoToDelete.imageUrl,
                            creatorUsername = photoToDelete.creatorUsername,
                            creatorUid = photoToDelete.creatorUid
                        ) {
                            selectedPhotoForViewer = null
                        }
                    }
                } else null,
                onReportPhoto = { photoData, reason, details ->
                    viewModel.reportPost(
                        postId = photoData.id,
                        username = photoData.creatorUsername,
                        reason = reason,
                        details = details,
                        creatorUid = photoData.creatorUid,
                        firestoreDocId = photoData.firestoreDocId.orEmpty()
                    )
                },
                onPhotoViewed = { viewedPhoto ->
                    viewModel.recordPhotoViewOnce(viewedPhoto)
                }
            )
        }

        // REPORT POST BOTTOM SHEET
        postToReport?.let { post ->
            ReportPostBottomSheet(
                postUsername = post.username,
                onReportSubmit = { reason, details ->
                    viewModel.reportPost(
                        postId = post.id,
                        username = post.username,
                        reason = reason,
                        details = details,
                        creatorUid = post.creatorUid,
                        firestoreDocId = post.firestoreDocId.orEmpty()
                    )
                    postToReport = null
                },
                onDismissRequest = { postToReport = null }
            )
        }

        // REPORT VIDEO / REEL BOTTOM SHEET (Home Feed)
        reelToReport?.let { reel ->
            ReportPostBottomSheet(
                postUsername = reel.creatorUsername,
                title = "Report Video",
                subtitle = "Help us understand the issue with @${reel.creatorUsername}'s video. Your report is anonymous and confidential.",
                onReportSubmit = { reason, details ->
                    viewModel.reportReel(reel.id, reason, details)
                    reelToReport = null
                },
                onDismissRequest = { reelToReport = null }
            )
        }

        // 4. COMMENTS BOTTOM SHEET (Dynamic SQLite Reels)
        selectedReelForComments?.let { activeReel ->
            val commentsState by viewModel.activeReelComments.collectAsState()
            CommentBottomSheet(
                comments = commentsState,
                commentText = viewModel.currentCommentText.value,
                onCommentTextChange = { viewModel.currentCommentText.value = it },
                onPostComment = { viewModel.addCommentToActiveReel() },
                onDismissRequest = { selectedReelForComments = null },
                sheetState = sheetState
            )
        }

        // 5. STORY VIEWER OVERLAY DIALOG
        activeStory?.let { clickedStory ->
            val orderedStories = remember(allStories, currentProfile.username, currentUid) {
                val activeOnly = allStories.filterNot {
                    com.example.ui.utils.FeedRankingAlgorithm.isStoryExpired(it)
                }
                val myItem = activeOnly.firstOrNull {
                    viewModel.isOwnedByCurrentUser(it.ownerUsername, it.userId.ifBlank { it.creatorUid })
                }
                val others = activeOnly.filterNot {
                    viewModel.isOwnedByCurrentUser(it.ownerUsername, it.userId.ifBlank { it.creatorUid })
                }
                buildList {
                    if (myItem != null) add(myItem)
                    addAll(others)
                }
            }
            StoryPlaybackDialog(
                initialStory = clickedStory,
                orderedStories = orderedStories,
                viewModel = viewModel,
                onNavigateTo = onNavigateTo,
                onDismiss = { activeStory = null }
            )
        }
    }
}

@Composable
fun FeedPhotoPostCard(
    post: HomePostItem,
    shareUrl: String = "",
    isLiked: Boolean,
    likesCount: Int,
    commentsCount: Int,
    isBookmarked: Boolean,
    onLikeToggle: () -> Unit,
    onCommentClick: () -> Unit,
    onShareClick: () -> Unit,
    onBookmarkToggle: () -> Unit,
    onProfileClick: () -> Unit,
    onPhotoClick: () -> Unit,
    onDismissBanner: (() -> Unit)? = null,
    isOwner: Boolean = false,
    onDeleteClick: (() -> Unit)? = null,
    onRequestReport: (() -> Unit)? = null
) {
    var showHeartOverlay by remember { mutableStateOf(false) }
    var showPostMenu by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val resolvedShareUrl = remember(shareUrl, post.id, post.firestoreDocId) {
        shareUrl.ifBlank {
            com.example.ui.utils.DeepLinkHelper.buildPostUrl(
                post.firestoreDocId?.takeIf { it.isNotBlank() } ?: post.id
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp)
            .background(WarmCreamBackground)
    ) {
        // Post Header with User Profile Navigation
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onProfileClick() }
                    .padding(4.dp)
            ) {
                if (post.userAvatarUrl.isNotEmpty()) {
                    AsyncImage(
                        model = post.userAvatarUrl,
                        contentDescription = post.username,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .border(1.dp, Color(0xFFC48B5E), CircleShape)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFE8DFC8))
                            .border(1.dp, Color(0xFFC48B5E), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = post.userInitials,
                            color = WarmCreamTextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column {
                    Text(
                        text = post.username,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = WarmCreamTextPrimary
                    )
                    Text(
                        text = post.location,
                        fontSize = 11.sp,
                        color = WarmCreamTextSecondary
                    )
                }
            }

            Box {
                IconButton(onClick = { showPostMenu = true }) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Options",
                        tint = WarmCreamTextSecondary
                    )
                }

                DropdownMenu(
                    expanded = showPostMenu,
                    onDismissRequest = { showPostMenu = false },
                    modifier = Modifier.background(Color(0xFFFFF8F2))
                ) {
                    if (isOwner && post.isFromUserProfile) {
                        DropdownMenuItem(
                            text = { Text("Copy Link", color = Color(0xFF2A1810), fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Link,
                                    contentDescription = "Copy Link",
                                    tint = Color(0xFF2A1810)
                                )
                            },
                            onClick = {
                                showPostMenu = false
                                com.example.ui.utils.DeepLinkHelper.copyLinkToClipboard(
                                    context = context,
                                    label = "Post Link",
                                    url = resolvedShareUrl,
                                    toastMessage = "Link copied to clipboard! 🔗"
                                )
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete Post", color = Color(0xFFB3261E), fontSize = 14.sp, fontWeight = FontWeight.Bold) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Delete,
                                    contentDescription = "Delete",
                                    tint = Color(0xFFB3261E)
                                )
                            },
                            onClick = {
                                showPostMenu = false
                                onDeleteClick?.invoke()
                            }
                        )
                    } else {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (isBookmarked) "Remove Bookmark" else "Save Post",
                                    color = Color(0xFF2A1810),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (isBookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                                    contentDescription = "Save",
                                    tint = if (isBookmarked) Color(0xFFE59424) else Color(0xFF2A1810)
                                )
                            },
                            onClick = {
                                showPostMenu = false
                                onBookmarkToggle()
                            }
                        )

                        DropdownMenuItem(
                            text = { Text("Copy Link", color = Color(0xFF2A1810), fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Link,
                                    contentDescription = "Copy Link",
                                    tint = Color(0xFF2A1810)
                                )
                            },
                            onClick = {
                                showPostMenu = false
                                com.example.ui.utils.DeepLinkHelper.copyLinkToClipboard(
                                    context = context,
                                    label = "Post Link",
                                    url = resolvedShareUrl,
                                    toastMessage = "Link copied to clipboard! 🔗"
                                )
                            }
                        )

                        DropdownMenuItem(
                            text = { Text("View Fullscreen", color = Color(0xFF2A1810), fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Fullscreen,
                                    contentDescription = "Fullscreen",
                                    tint = Color(0xFF2A1810)
                                )
                            },
                            onClick = {
                                showPostMenu = false
                                onPhotoClick()
                            }
                        )

                        HorizontalDivider(color = Color(0xFFE8DFC8), thickness = 1.dp)

                        DropdownMenuItem(
                            text = { Text("Report Post", color = Color(0xFFB3261E), fontSize = 14.sp, fontWeight = FontWeight.Bold) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Report,
                                    contentDescription = "Report",
                                    tint = Color(0xFFB3261E)
                                )
                            },
                            onClick = {
                                showPostMenu = false
                                if (onRequestReport != null) {
                                    onRequestReport()
                                } else {
                                    Toast.makeText(context, "Post reported. Thank you!", Toast.LENGTH_SHORT).show()
                                }
                            }
                        )

                        if (isOwner) {
                            HorizontalDivider(color = Color(0xFFE8DFC8), thickness = 1.dp)
                            DropdownMenuItem(
                                text = { Text("Delete Post", color = Color(0xFFB3261E), fontSize = 14.sp, fontWeight = FontWeight.Bold) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Delete,
                                        contentDescription = "Delete",
                                        tint = Color(0xFFB3261E)
                                    )
                                },
                                onClick = {
                                    showPostMenu = false
                                    onDeleteClick?.invoke()
                                }
                            )
                        }
                    }
                }
            }
        }

        // Post Media Image with double-tap like gesture and single-tap to view
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(390.dp)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (!isLiked) {
                                onLikeToggle()
                            }
                            showHeartOverlay = true
                        },
                        onTap = {
                            if (!post.isFromUserProfile) {
                                onPhotoClick()
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            if (post.imageRes != null) {
                Image(
                    painter = painterResource(id = post.imageRes),
                    contentDescription = post.caption,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else if (post.imageUrl.isNotEmpty()) {
                AsyncImage(
                    model = post.imageUrl,
                    contentDescription = post.caption,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // If default hills post, show title overlay
            if (post.id == "default_alex_hills") {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    Text(
                        text = "Mystical",
                        color = Color.White,
                        fontSize = 42.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(
                            shadow = Shadow(
                                color = Color.Black.copy(alpha = 0.6f),
                                offset = Offset(2f, 2f),
                                blurRadius = 12f
                            )
                        )
                    )
                    Text(
                        text = "Assam",
                        color = Color.White,
                        fontSize = 42.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(
                            shadow = Shadow(
                                color = Color.Black.copy(alpha = 0.6f),
                                offset = Offset(2f, 2f),
                                blurRadius = 12f
                            )
                        )
                    )
                }
            }

            // Fullscreen badge button in top right corner
            IconButton(
                onClick = onPhotoClick,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(32.dp)
                    .background(Color.Black.copy(alpha = 0.45f), CircleShape)
            ) {
                Icon(
                    imageVector = Icons.Default.Fullscreen,
                    contentDescription = "Fullscreen",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }

            // Animated Heart on double tap
            androidx.compose.animation.AnimatedVisibility(
                visible = showHeartOverlay,
                enter = fadeIn(animationSpec = tween(150)) + scaleIn(initialScale = 0.4f),
                exit = fadeOut(animationSpec = tween(150)) + scaleOut()
            ) {
                LaunchedEffect(showHeartOverlay) {
                    if (showHeartOverlay) {
                        delay(600)
                        showHeartOverlay = false
                    }
                }
                Icon(
                    imageVector = Icons.Default.Favorite,
                    contentDescription = "Liked",
                    tint = Color(0xFFE54B3C),
                    modifier = Modifier.size(84.dp)
                )
            }
        }

        // Action Buttons
        HorizontalDivider(color = Color(0xFFE8DFC8), thickness = 1.dp, modifier = Modifier.padding(top = 6.dp, bottom = 2.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Like Button
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onLikeToggle() }
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (isLiked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUpAlt,
                    contentDescription = "Like",
                    tint = if (isLiked) Color(0xFF1877F2) else WarmCreamTextSecondary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Like (${formatEngCount(likesCount)})",
                    fontSize = 13.sp,
                    fontWeight = if (isLiked) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (isLiked) Color(0xFF1877F2) else WarmCreamTextSecondary
                )
            }

            // Comment Button
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onCommentClick() }
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.ModeComment,
                    contentDescription = "Comment",
                    tint = WarmCreamTextSecondary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Comment ($commentsCount)",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = WarmCreamTextSecondary
                )
            }

            // Share Button
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onShareClick() }
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Reply,
                    contentDescription = "Share",
                    tint = WarmCreamTextSecondary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (post.sharesCount > 0) "Share (${formatEngCount(post.sharesCount)})" else "Share",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = WarmCreamTextSecondary
                )
            }
        }

        HorizontalDivider(color = Color(0xFFE8DFC8), thickness = 1.dp, modifier = Modifier.padding(bottom = 6.dp))

        // Post Details
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Text(
                text = "Liked by ${formatEngCount(likesCount)} people",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = WarmCreamTextPrimary
            )

            Spacer(modifier = Modifier.height(4.dp))

            Row(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "${post.username}: ",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = WarmCreamTextPrimary,
                    modifier = Modifier.clickable { onProfileClick() }
                )
                Text(
                    text = post.caption,
                    fontSize = 13.sp,
                    color = WarmCreamTextPrimary.copy(alpha = 0.9f)
                )
            }

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = post.hashtags,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = WarmCreamTextPrimary
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = "View all $commentsCount comments",
                fontSize = 12.sp,
                color = WarmCreamTextSecondary,
                modifier = Modifier
                    .clickable { onCommentClick() }
                    .padding(vertical = 2.dp)
            )
        }
    }
}

private data class UserStoryItem(
    val initials: String,
    val name: String,
    val imageRes: Int
)

// Custom Composable rendering feed items as a sleek inline Video Player card
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun InstagramFeedPost(
    reel: ReelEntity,
    shareUrl: String = "",
    isOwner: Boolean = false,
    isAutoPlayActive: Boolean = false,
    dataSaverMode: Boolean = false,
    isMuted: Boolean = false,
    onToggleMute: () -> Unit = {},
    onDeleteClick: (() -> Unit)? = null,
    onRequestReport: (() -> Unit)? = null,
    onLikeToggle: () -> Unit,
    onCommentClick: () -> Unit,
    onFollowToggle: () -> Unit,
    onShareClick: () -> Unit,
    onProfileClick: () -> Unit,
    onReelClick: () -> Unit
) {
    var showBigHeartOverlay by remember { mutableStateOf(false) }
    var isBookmarked by remember { mutableStateOf(false) }
    var showPostMenu by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val resolvedShareUrl = remember(shareUrl, reel.id) {
        shareUrl.ifBlank { com.example.ui.utils.DeepLinkHelper.buildReelUrl(reel.id.toString()) }
    }

    var localIsLiked by remember(reel.id, reel.isLiked) { mutableStateOf(reel.isLiked) }
    var localLikesCount by remember(reel.id, reel.likesCount) { mutableStateOf(reel.likesCount) }
    var localCommentsCount by remember(reel.id, reel.commentsCount) { mutableStateOf(reel.commentsCount) }
    var localShareCount by remember(reel.id, reel.sharesCount) { mutableStateOf(reel.sharesCount) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("home_video_post_card_${reel.id}"),
        shape = RoundedCornerShape(20.dp),
        color = WarmCreamBackground,
        tonalElevation = 1.dp,
        shadowElevation = 2.dp,
        border = BorderStroke(1.dp, Color(0xFFE8DFC8))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp)
        ) {
            // Post Header Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onProfileClick() }
                    .padding(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFE8DFC8))
                        .border(1.dp, Color(0xFFC48B5E), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (reel.creatorProfilePic.isNotBlank() &&
                        (reel.creatorProfilePic.startsWith("http") || reel.creatorProfilePic.startsWith("content://"))
                    ) {
                        AsyncImage(
                            model = reel.creatorProfilePic,
                            contentDescription = reel.creatorUsername,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Text(
                            text = reel.creatorUsername.take(2).uppercase().ifBlank { "U" },
                            color = WarmCreamTextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = reel.creatorUsername,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = WarmCreamTextPrimary
                        )
                        if (!isOwner) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (reel.isFollowingCreator) "• Following" else "• Follow",
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = if (reel.isFollowingCreator) WarmCreamTextSecondary else Color(0xFFE1306C),
                                modifier = Modifier.clickable { onFollowToggle() }
                            )
                        }
                    }
                    Text(
                        text = reel.audioTitle,
                        fontSize = 10.sp,
                        color = WarmCreamTextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(150.dp)
                    )
                }
            }

            Box {
                IconButton(onClick = { showPostMenu = true }) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Options",
                        tint = WarmCreamTextSecondary
                    )
                }

                DropdownMenu(
                    expanded = showPostMenu,
                    onDismissRequest = { showPostMenu = false },
                    modifier = Modifier.background(Color(0xFFFFF8F2))
                ) {
                    if (isOwner && onDeleteClick != null) {
                        DropdownMenuItem(
                            text = { Text("Delete Reel", color = Color(0xFFB3261E), fontSize = 14.sp, fontWeight = FontWeight.Bold) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Delete,
                                    contentDescription = "Delete Reel",
                                    tint = Color(0xFFB3261E)
                                )
                            },
                            onClick = {
                                showPostMenu = false
                                onDeleteClick()
                            }
                        )
                        HorizontalDivider(color = Color(0xFFE8DFC8), thickness = 1.dp)
                    }

                    DropdownMenuItem(
                        text = {
                            Text(
                                text = if (isBookmarked) "Remove Bookmark" else "Save Post",
                                color = Color(0xFF2A1810),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (isBookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                                contentDescription = "Save",
                                tint = if (isBookmarked) Color(0xFFE59424) else Color(0xFF2A1810)
                            )
                        },
                        onClick = {
                            showPostMenu = false
                            isBookmarked = !isBookmarked
                            val msg = if (isBookmarked) "Post saved to bookmarks!" else "Post removed from bookmarks!"
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    )

                    DropdownMenuItem(
                        text = { Text("Copy Link", color = Color(0xFF2A1810), fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Link,
                                contentDescription = "Copy Link",
                                tint = Color(0xFF2A1810)
                            )
                        },
                        onClick = {
                            showPostMenu = false
                            com.example.ui.utils.DeepLinkHelper.copyLinkToClipboard(
                                context = context,
                                label = "Reel Link",
                                url = resolvedShareUrl,
                                toastMessage = "Link copied to clipboard! 🔗"
                            )
                        }
                    )

                    if (!isOwner) {
                        DropdownMenuItem(
                            text = { Text("Unfollow User", color = Color(0xFF2A1810), fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.PersonRemove,
                                    contentDescription = "Unfollow",
                                    tint = Color(0xFF2A1810)
                                )
                            },
                            onClick = {
                                showPostMenu = false
                                onFollowToggle()
                                Toast.makeText(context, "Unfollowed @${reel.creatorUsername}!", Toast.LENGTH_SHORT).show()
                            }
                        )

                        HorizontalDivider(color = Color(0xFFE8DFC8), thickness = 1.dp)

                        DropdownMenuItem(
                            text = { Text("Report Post", color = Color(0xFFB3261E), fontSize = 14.sp, fontWeight = FontWeight.Bold) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Report,
                                    contentDescription = "Report",
                                    tint = Color(0xFFB3261E)
                                )
                            },
                            onClick = {
                                showPostMenu = false
                                if (onRequestReport != null) {
                                    onRequestReport()
                                } else {
                                    Toast.makeText(context, "Post reported. Thank you!", Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                    }
                }
            }
        }

        // Inline Video Player View with true aspect ratio, Mute/Unmute, progress strip & tap-to-Reels
        val mediaToDisplay = reel.thumbnailUrl.takeIf {
            it.isNotBlank() && ((!it.startsWith("/") && !it.startsWith("file:")) || java.io.File(it.removePrefix("file://")).exists())
        } ?: reel.mediaUrl
        val mediaRequestModel = remember(mediaToDisplay) {
            if (mediaToDisplay.isBlank()) {
                null
            } else if (mediaToDisplay.startsWith("/")) {
                java.io.File(mediaToDisplay)
            } else {
                coil.request.ImageRequest.Builder(context)
                    .data(mediaToDisplay)
                    .videoFrameMillis(500L)
                    .crossfade(true)
                    .build()
            }
        }
        var isFirstFrameRendered by remember(reel.mediaUrl, isAutoPlayActive) { mutableStateOf(false) }
        var isBuffering by remember(reel.mediaUrl, isAutoPlayActive) { mutableStateOf(false) }
        var detectedAspectRatio by remember(reel.mediaUrl) { mutableStateOf<Float?>(null) }
        var playbackProgress by remember(reel.mediaUrl, isAutoPlayActive) { mutableStateOf(0f) }

        val targetAspectRatio = (detectedAspectRatio ?: (16f / 9f)).coerceIn(0.75f, 1.78f)
        val animatedAspectRatio by animateFloatAsState(
            targetValue = targetAspectRatio,
            animationSpec = tween(durationMillis = 220),
            label = "inline_video_aspect_ratio"
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .clip(RoundedCornerShape(14.dp))
                .aspectRatio(animatedAspectRatio)
                .background(Color(0xFF0E0E12))
                .pointerInput(reel.id, reel.mediaUrl) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (!localIsLiked) {
                                localIsLiked = true
                                localLikesCount++
                                onLikeToggle()
                            }
                            showBigHeartOverlay = true
                        },
                        onTap = {
                            onReelClick()
                        }
                    )
                }
                .testTag("home_video_player_view_${reel.id}"),
            contentAlignment = Alignment.Center
        ) {
            if (isAutoPlayActive && reel.mediaUrl.isNotBlank()) {
                CdnVideoPlayer(
                    videoUrl = reel.mediaUrl,
                    lowQualityVideoUrl = reel.mediaUrl360p,
                    dataSaverMode = dataSaverMode,
                    modifier = Modifier.fillMaxSize(),
                    autoPlay = true,
                    isLooping = true,
                    isMuted = isMuted,
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT,
                    trackProgress = true,
                    onFirstFrameRendered = {
                        isFirstFrameRendered = true
                        isBuffering = false
                    },
                    onBufferingChanged = { buffering ->
                        isBuffering = buffering
                    },
                    onVideoSizeChanged = { width, height ->
                        if (width > 0 && height > 0) {
                            detectedAspectRatio = width.toFloat() / height.toFloat()
                        }
                    },
                    onProgressChanged = { positionMs, durationMs ->
                        if (durationMs > 0L) {
                            playbackProgress = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                        }
                    }
                )
            }

            // Poster thumbnail stays visible until ExoPlayer renders its first video frame
            if (mediaRequestModel != null && (!isAutoPlayActive || !isFirstFrameRendered)) {
                AsyncImage(
                    model = mediaRequestModel,
                    contentDescription = reel.caption,
                    contentScale = ContentScale.Fit,
                    onSuccess = { state ->
                        if (detectedAspectRatio == null) {
                            val intrinsic = state.painter.intrinsicSize
                            if (intrinsic.width > 0f && intrinsic.height > 0f) {
                                detectedAspectRatio = intrinsic.width / intrinsic.height
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            // Top-left subtle Reels badge hinting tap-to-open Reels screen
            Surface(
                color = Color.Black.copy(alpha = 0.55f),
                shape = RoundedCornerShape(50.dp),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = if (isAutoPlayActive) "Playing • Tap for Reels" else "Reels",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // Center buffering or paused play badge
            if (isAutoPlayActive && isBuffering && !isFirstFrameRendered) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(34.dp)
                )
            } else if (!isAutoPlayActive && reel.mediaUrl.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.52f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Play Video",
                        tint = Color.White,
                        modifier = Modifier.size(30.dp)
                    )
                }
            }

            // Mute / Unmute Button directly on the Video Player View
            if (reel.mediaUrl.isNotBlank()) {
                IconButton(
                    onClick = onToggleMute,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 6.dp, bottom = 8.dp)
                        .size(48.dp)
                        .testTag("home_video_mute_button_${reel.id}")
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.65f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                            contentDescription = if (isMuted) "Unmute video" else "Mute video",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // Subtle playback progress strip along bottom of the inline player
            if (isAutoPlayActive && reel.mediaUrl.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color.White.copy(alpha = 0.22f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(playbackProgress)
                            .background(Color(0xFFE1306C))
                    )
                }
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = showBigHeartOverlay,
                enter = fadeIn(animationSpec = tween(150)) + scaleIn(initialScale = 0.4f),
                exit = fadeOut(animationSpec = tween(150)) + scaleOut()
            ) {
                LaunchedEffect(showBigHeartOverlay) {
                    if (showBigHeartOverlay) {
                        delay(600)
                        showBigHeartOverlay = false
                    }
                }
                Icon(
                    imageVector = Icons.Default.Favorite,
                    contentDescription = "Liked",
                    tint = Color(0xFFE54B3C),
                    modifier = Modifier.size(80.dp)
                )
            }
        }

        // Inbuilt Bottom Action Bar directly beneath the Video Player View
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                // Like Button
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            localIsLiked = !localIsLiked
                            if (localIsLiked) localLikesCount++ else localLikesCount--
                            onLikeToggle()
                        }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = if (localIsLiked) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = "Like",
                        tint = if (localIsLiked) Color(0xFFE1306C) else WarmCreamTextPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = formatEngCount(localLikesCount),
                        fontSize = 13.sp,
                        fontWeight = if (localIsLiked) FontWeight.Bold else FontWeight.SemiBold,
                        color = if (localIsLiked) Color(0xFFE1306C) else WarmCreamTextPrimary
                    )
                }

                // Comment Button
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onCommentClick() }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ModeComment,
                        contentDescription = "Comment",
                        tint = WarmCreamTextPrimary,
                        modifier = Modifier.size(21.dp)
                    )
                    Text(
                        text = localCommentsCount.toString(),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = WarmCreamTextPrimary
                    )
                }

                // Share Button
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            onShareClick()
                        }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Reply,
                        contentDescription = "Share",
                        tint = WarmCreamTextPrimary,
                        modifier = Modifier.size(21.dp)
                    )
                    if (localShareCount > 0) {
                        Text(
                            text = localShareCount.toString(),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = WarmCreamTextPrimary
                        )
                    }
                }
            }

            // Open in Full Reels Screen shortcut
            IconButton(
                onClick = onReelClick,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("home_video_open_reels_${reel.id}")
            ) {
                Icon(
                    imageVector = Icons.Default.Fullscreen,
                    contentDescription = "Watch in Reels",
                    tint = WarmCreamTextSecondary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        HorizontalDivider(
            color = Color(0xFFE8DFC8).copy(alpha = 0.7f),
            thickness = 1.dp,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
        )

        // Caption block
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp)
        ) {
            if (reel.caption.isNotBlank()) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "${reel.creatorUsername} ",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = WarmCreamTextPrimary,
                        modifier = Modifier.clickable { onProfileClick() }
                    )
                    Text(
                        text = reel.caption,
                        fontSize = 13.sp,
                        color = WarmCreamTextPrimary.copy(alpha = 0.85f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
            }

            Text(
                text = if (localCommentsCount > 0) "View all $localCommentsCount comments" else "Add a comment...",
                fontSize = 12.sp,
                color = WarmCreamTextSecondary,
                modifier = Modifier
                    .clickable { onCommentClick() }
                    .padding(vertical = 2.dp)
            )
        }
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoryPlaybackDialog(
    initialStory: StoryModel,
    orderedStories: List<StoryModel> = emptyList(),
    viewModel: YouSnapViewModel,
    onNavigateTo: (Screen) -> Unit,
    onDismiss: () -> Unit
) {
    val initialUid = initialStory.userId.ifBlank { initialStory.creatorUid }.trim()
    val initialDocId = initialStory.firestoreDocId.trim()
    if (initialStory.ownerUsername.trim().isEmpty() && initialUid.isEmpty() && initialDocId.isEmpty()) {
        LaunchedEffect(Unit) {
            onDismiss()
        }
        return
    }

    val storyQueue = remember(initialStory, orderedStories) {
        buildStoryQueueWithAds(
            orderedStories = orderedStories,
            fallbackStory = initialStory,
            adInterval = 3
        )
    }
    val initialQueueIndex = remember(storyQueue, initialDocId, initialUid, initialStory.ownerUsername) {
        storyQueue.indexOfFirst { entry ->
            entry is StoryFeedEntry.UserStory && (
                (initialDocId.isNotBlank() && entry.firestoreDocId == initialDocId) ||
                    (initialUid.isNotBlank() && entry.userId == initialUid) ||
                    entry.username.equals(initialStory.ownerUsername, ignoreCase = true)
                )
        }.coerceAtLeast(0)
    }

    var currentQueueIndex by remember(storyQueue) { mutableIntStateOf(initialQueueIndex) }
    val currentEntry = storyQueue.getOrNull(currentQueueIndex)
    if (currentEntry == null) {
        LaunchedEffect(Unit) {
            onDismiss()
        }
        return
    }

    val activeStoryEntry = currentEntry as? StoryFeedEntry.UserStory
    val activeUsername = activeStoryEntry?.username.orEmpty()
    val activeStoryUid = activeStoryEntry?.userId.orEmpty()
    val activeStoryDocId = activeStoryEntry?.firestoreDocId.orEmpty()
    val isAdSlide = currentEntry is StoryFeedEntry.Ad

    var progress by remember { mutableStateOf(0f) }
    var isPaused by remember { mutableStateOf(false) }
    var isHoldingToPause by remember { mutableStateOf(false) }
    var showViewerSheet by remember { mutableStateOf(false) }
    var showLikeNotificationIndicator by remember { mutableStateOf<String?>(null) }
    var showMenu by remember { mutableStateOf(false) }
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }
    var showReportDialog by remember { mutableStateOf(false) }
    var selectedReportReason by remember { mutableStateOf("Inappropriate Content") }
    var reportDetails by remember { mutableStateOf("") }

    val lifecycleOwner = LocalLifecycleOwner.current
    var isLifecycleResumed by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isLifecycleResumed = true
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                isLifecycleResumed = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val currentProfile by viewModel.profileState.collectAsState()
    val loggedInUsername = currentProfile.username.orEmpty()
    val currentUid = viewModel.activeUserUid().orEmpty()

    fun navigateToNextStory() {
        if (currentQueueIndex < storyQueue.lastIndex) {
            progress = 0f
            isHoldingToPause = false
            showMenu = false
            showViewerSheet = false
            currentQueueIndex++
        } else {
            onDismiss()
        }
    }

    fun navigateToPrevStory() {
        if (currentQueueIndex > 0) {
            progress = 0f
            isHoldingToPause = false
            showMenu = false
            showViewerSheet = false
            currentQueueIndex--
        } else {
            progress = 0f
        }
    }

    LaunchedEffect(showLikeNotificationIndicator) {
        if (showLikeNotificationIndicator != null) {
            delay(2500)
            showLikeNotificationIndicator = null
        }
    }

    // Start listening to real-time updates and record story view only for user story slides
    LaunchedEffect(currentQueueIndex, activeUsername, activeStoryDocId, activeStoryUid, isAdSlide) {
        try {
            if (!isAdSlide && (activeUsername.isNotBlank() || activeStoryDocId.isNotBlank() || activeStoryUid.isNotBlank())) {
                viewModel.startListeningToStory(
                    username = activeUsername,
                    storyDocId = activeStoryDocId,
                    ownerUid = activeStoryUid
                )
                viewModel.recordStoryView(
                    username = activeUsername,
                    storyDocId = activeStoryDocId,
                    ownerUid = activeStoryUid
                )
            } else {
                viewModel.stopListeningToStory()
                viewModel.clearAdCreatorContext()
            }
        } catch (e: Exception) {
            android.util.Log.e("StoryPlaybackDialog", "Error starting story listener: ${e.message}")
        }
    }

    DisposableEffect(currentQueueIndex, activeUsername, activeStoryDocId) {
        onDispose {
            try {
                viewModel.stopListeningToStory()
                viewModel.clearAdCreatorContext()
            } catch (e: Exception) {
                android.util.Log.e("StoryPlaybackDialog", "Error stopping story listener: ${e.message}")
            }
        }
    }

    // Story data from real-time Firebase Firestore + immediate local allStories fallback
    val storyState by viewModel.currentStoryState.collectAsState()
    val allStoriesList by viewModel.allStories.collectAsState()
    val dataSaverEnabled by viewModel.dataSaverMode.collectAsState()
    val resolvedStory = remember(storyState, allStoriesList, activeUsername, activeStoryDocId, activeStoryUid, isAdSlide) {
        if (isAdSlide) {
            null
        } else {
            val stateMatches = storyState?.takeIf { s ->
                val sUid = s.userId.ifBlank { s.creatorUid }.trim()
                !com.example.ui.utils.FeedRankingAlgorithm.isStoryExpired(s) && (
                    (activeStoryDocId.isNotBlank() && s.firestoreDocId == activeStoryDocId) ||
                        (activeStoryUid.isNotBlank() && sUid == activeStoryUid) ||
                        (activeStoryUid.isBlank() && s.ownerUsername.equals(activeUsername, ignoreCase = true))
                    )
            }
            stateMatches ?: allStoriesList.firstOrNull { candidate ->
                val cUid = candidate.userId.ifBlank { candidate.creatorUid }.trim()
                !com.example.ui.utils.FeedRankingAlgorithm.isStoryExpired(candidate) && (
                    (activeStoryDocId.isNotBlank() && candidate.firestoreDocId == activeStoryDocId) ||
                        (activeStoryUid.isNotBlank() && cUid == activeStoryUid) ||
                        (activeStoryUid.isBlank() && candidate.ownerUsername.equals(activeUsername, ignoreCase = true))
                    )
            }
        }
    }
    val resolvedDocId = resolvedStory?.firestoreDocId?.ifBlank { activeStoryDocId } ?: activeStoryDocId
    val resolvedOwnerUsername = resolvedStory?.ownerUsername?.ifBlank { activeUsername } ?: activeUsername
    val storyOwnerUid = if (!isAdSlide) {
        activeStoryUid
            .ifBlank { resolvedStory?.userId?.ifBlank { resolvedStory.creatorUid }.orEmpty() }
            .ifBlank { viewModel.resolveUidForUsername(resolvedOwnerUsername).orEmpty() }
    } else ""

    LaunchedEffect(resolvedOwnerUsername, resolvedStory?.firestoreDocId, isAdSlide) {
        if (!isAdSlide && resolvedOwnerUsername.isNotBlank()) {
            viewModel.setAdCreatorContextForStory(resolvedOwnerUsername, resolvedStory)
        } else {
            viewModel.clearAdCreatorContext()
        }
    }
    var hadLoadedActiveStory by remember(currentQueueIndex, activeStoryDocId, activeStoryUid, activeUsername) { mutableStateOf(false) }
    LaunchedEffect(resolvedStory, isAdSlide) {
        if (!isAdSlide) {
            if (resolvedStory != null) {
                hadLoadedActiveStory = true
            } else if (hadLoadedActiveStory) {
                navigateToNextStory()
            }
        }
    }
    val isOwner = !isAdSlide && viewModel.isOwnedByCurrentUser(resolvedOwnerUsername, storyOwnerUid)

    val viewsCount = resolvedStory?.viewsCount ?: 0
    val likesList = resolvedStory?.likes ?: emptyList()
    val isLiked = likesList.any {
        (currentUid.isNotBlank() && it == currentUid) ||
            (loggedInUsername.isNotBlank() && it.equals(loggedInUsername, ignoreCase = true)) ||
            (it.equals("me", ignoreCase = true) && loggedInUsername.isEmpty())
    }

    val mediaModel: String? = resolvedStory?.mediaUrl?.takeIf { it.isNotBlank() }
    val resolvedMediaType = remember(resolvedStory, mediaModel, isAdSlide) {
        when {
            isAdSlide -> "ad"
            resolvedStory == null -> "loading"
            resolvedStory.mediaType.equals("text", ignoreCase = true) -> "text"
            resolvedStory.mediaType.equals("video", ignoreCase = true) -> "video"
            resolvedStory.mediaType.equals("image", ignoreCase = true) -> "image"
            mediaModel.isNullOrBlank() && resolvedStory.caption.isNotBlank() -> "text"
            !mediaModel.isNullOrBlank() && mediaModel.lowercase().let {
                it.endsWith(".mp4") || it.endsWith(".mov") || it.endsWith(".mkv") || it.endsWith(".webm")
            } -> "video"
            !mediaModel.isNullOrBlank() -> "image"
            else -> "text"
        }
    }

    // Media Loading Safety states keyed by active mediaUrl so state resets cleanly when story loads
    var imageLoading by remember(mediaModel, resolvedMediaType) {
        mutableStateOf(resolvedMediaType == "image" && !mediaModel.isNullOrEmpty())
    }
    var imageError by remember(mediaModel, resolvedMediaType) { mutableStateOf(false) }
    var videoReady by remember(mediaModel, resolvedMediaType) { mutableStateOf(false) }

    // Story progress animation with pause/resume support (pauses while story or media loads/buffers)
    val isMediaPreparing = resolvedMediaType == "loading" ||
        (resolvedMediaType == "image" && imageLoading) ||
        (resolvedMediaType == "video" && !videoReady)
    val shouldPauseTimer = isAdSlide || isPaused || isHoldingToPause || showViewerSheet || showMenu || showDeleteConfirmDialog || showReportDialog || !isLifecycleResumed
    val effectivePauseTimer = shouldPauseTimer || isMediaPreparing
    LaunchedEffect(effectivePauseTimer, currentQueueIndex, activeUsername, resolvedMediaType) {
        if (isAdSlide) return@LaunchedEffect
        try {
            if (!effectivePauseTimer) {
                val duration = if (resolvedMediaType == "video") 30000 else 6000
                val interval = 40
                val steps = duration / interval
                var currentStep = (progress * steps).toInt()
                while (currentStep <= steps) {
                    if (effectivePauseTimer) break
                    progress = currentStep.toFloat() / steps
                    delay(interval.toLong())
                    currentStep++
                }
                if (currentStep > steps && !effectivePauseTimer) {
                    navigateToNextStory()
                }
            }
        } catch (e: Exception) {
            if (e !is kotlinx.coroutines.CancellationException) {
                android.util.Log.e("StoryPlaybackDialog", "Progress timer interrupted: ${e.message}")
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        if (currentEntry is StoryFeedEntry.Ad) {
            FullScreenStoryNativeAd(
                adSlotId = currentEntry.adSlotId,
                adUnitId = currentEntry.adUnitId,
                isLifecycleResumed = isLifecycleResumed,
                onPrevious = { navigateToPrevStory() },
                onNext = { navigateToNextStory() },
                onDismiss = onDismiss
            )
            return@Dialog
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .systemBarsPadding()
                .pointerInput(currentQueueIndex, activeUsername) {
                    // Horizontal swipe navigation across stories and story ads
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val startX = down.position.x
                        val startY = down.position.y
                        while (true) {
                            val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val dx = change.position.x - startX
                            val dy = change.position.y - startY
                            if (abs(dx) > 90f && abs(dx) > abs(dy) * 1.4f) {
                                change.consume()
                                if (dx < 0f) navigateToNextStory() else navigateToPrevStory()
                                break
                            }
                        }
                    }
                }
        ) {

            // Real Media Display
            var layoutWidth by remember { mutableStateOf(0) }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { layoutWidth = it.width }
                    .pointerInput(currentQueueIndex, activeUsername) {
                        detectTapGestures(
                            onPress = {
                                isHoldingToPause = true
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    isHoldingToPause = false
                                }
                            },
                            onTap = { offset ->
                                if (layoutWidth > 0) {
                                    if (offset.x < layoutWidth * 0.35f) {
                                        navigateToPrevStory()
                                    } else {
                                        navigateToNextStory()
                                    }
                                }
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                when {
                    resolvedMediaType == "loading" -> {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 3.dp
                        )
                    }
                    resolvedMediaType == "text" -> {
                        // TEXT-ONLY STORY DISPLAY
                        val gStart = remember(resolvedStory?.bgGradientStart) {
                            try { Color(android.graphics.Color.parseColor(resolvedStory?.bgGradientStart?.ifBlank { "#FF512F" } ?: "#FF512F")) } catch (_: Exception) { Color(0xFFFF512F) }
                        }
                        val gEnd = remember(resolvedStory?.bgGradientEnd) {
                            try { Color(android.graphics.Color.parseColor(resolvedStory?.bgGradientEnd?.ifBlank { "#DD2476" } ?: "#DD2476")) } catch (_: Exception) { Color(0xFFDD2476) }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Brush.verticalGradient(listOf(gStart, gEnd))),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 32.dp, vertical = 48.dp)
                            ) {
                                Text(
                                    text = resolvedStory?.caption.orEmpty(),
                                    color = Color.White,
                                    fontSize = 26.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    textAlign = TextAlign.Center,
                                    lineHeight = 36.sp,
                                    style = TextStyle(
                                        shadow = Shadow(
                                            color = Color.Black.copy(alpha = 0.5f),
                                            offset = Offset(2f, 4f),
                                            blurRadius = 8f
                                        )
                                    )
                                )
                            }
                        }
                    }
                    resolvedMediaType == "video" && !mediaModel.isNullOrEmpty() -> {
                        // VIDEO PLAYER FOR STORIES
                        CdnVideoPlayer(
                            videoUrl = mediaModel,
                            lowQualityVideoUrl = resolvedStory?.mediaUrl360p.orEmpty(),
                            dataSaverMode = dataSaverEnabled,
                            modifier = Modifier.fillMaxSize(),
                            autoPlay = !shouldPauseTimer,
                            isLooping = false,
                            isMuted = false,
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT,
                            onFirstFrameRendered = { videoReady = true },
                            onVideoCompleted = { navigateToNextStory() }
                        )
                        if (!videoReady) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 3.dp
                            )
                        }
                    }
                    !mediaModel.isNullOrEmpty() -> {
                        // PHOTO DISPLAY
                        AsyncImage(
                            model = mediaModel,
                            contentDescription = "Story Media",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit,
                            onLoading = {
                                imageLoading = true
                                imageError = false
                            },
                            onSuccess = {
                                imageLoading = false
                                imageError = false
                            },
                            onError = {
                                imageLoading = false
                                imageError = true
                            }
                        )
                    }
                    else -> {
                        imageError = true
                    }
                }

                // If media has a text overlay, display stylish overlay banner
                val storyCaption = resolvedStory?.caption ?: ""
                if (resolvedMediaType != "text" && resolvedMediaType != "loading" && storyCaption.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 120.dp, start = 20.dp, end = 20.dp)
                            .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
                            .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = storyCaption,
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                // Error Fallback UI (only shown if media actually failed to load)
                if (imageError && resolvedMediaType == "image") {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = if (isOwner) {
                                        listOf(Color(0xFF2E0854), Color(0xFF8E2DE2), Color(0xFF4A00E0))
                                    } else {
                                        listOf(Color(0xFF833AB4), Color(0xFFFD1D1D), Color(0xFFFCAF45))
                                    }
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = if (isOwner) "🎬" else "✨",
                                fontSize = 64.sp
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = if (isOwner) "Unable to load your story" else "Unable to load $activeUsername's story",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp
                            )
                        }
                    }
                }

                // Loading State Indicator for image stories
                if (imageLoading && resolvedMediaType == "image") {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.4f)),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 3.dp
                        )
                    }
                }
            }

            // Animated Like Notification Indicator Banner Overlay
            androidx.compose.animation.AnimatedVisibility(
                visible = showLikeNotificationIndicator != null,
                enter = fadeIn() + slideInVertically { -it },
                exit = fadeOut() + slideOutVertically { -it },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .zIndex(20f)
                    .padding(top = 100.dp)
                    .padding(horizontal = 24.dp)
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFE59424))
                        .border(1.dp, Color.White, RoundedCornerShape(12.dp))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Notifications,
                        contentDescription = "Notification",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = showLikeNotificationIndicator ?: "",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Top Progress bar and User info
            AnimatedVisibility(
                visible = !isHoldingToPause,
                enter = fadeIn(animationSpec = tween(150)),
                exit = fadeOut(animationSpec = tween(150)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .zIndex(10f)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                        .windowInsetsPadding(WindowInsets.statusBars)
                ) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp)),
                        color = Color.White,
                        trackColor = Color.White.copy(alpha = 0.3f)
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    onDismiss()
                                    viewModel.openUserProfile(resolvedOwnerUsername, storyOwnerUid)
                                }
                                .padding(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.2f))
                                    .border(1.dp, Color.White, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                val ownerAvatarUrl = if (isOwner) {
                                    currentProfile.profilePic.ifBlank { resolvedStory?.ownerAvatar.orEmpty() }
                                } else {
                                    resolvedStory?.ownerAvatar.orEmpty()
                                }
                                if (ownerAvatarUrl.isNotBlank() &&
                                    (ownerAvatarUrl.startsWith("http") || ownerAvatarUrl.startsWith("content://"))
                                ) {
                                    AsyncImage(
                                        model = ownerAvatarUrl,
                                        contentDescription = resolvedOwnerUsername,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    val displayInitials = if (isOwner) "ME" else resolvedOwnerUsername.take(2).uppercase().ifEmpty { "US" }
                                    Text(
                                        text = displayInitials,
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (isOwner) "My Story" else resolvedOwnerUsername,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                        }

                        IconButton(onClick = onDismiss) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close Story",
                                tint = Color.White
                            )
                        }
                    }
                }
            }

            // BOTTOM LAYER: Semi-transparent Dark Bottom Action Bar Overlay
            AnimatedVisibility(
                visible = !isHoldingToPause,
                enter = fadeIn(animationSpec = tween(150)),
                exit = fadeOut(animationSpec = tween(150)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .zIndex(10f)
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 48.dp)
                        .windowInsetsPadding(WindowInsets.navigationBars),
                    shape = RoundedCornerShape(32.dp),
                    color = Color.Black.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                    shadowElevation = 8.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Left: Views Counter ("Seen by X" / Eye Icon)
                        Surface(
                            onClick = {
                                if (isOwner) {
                                    showViewerSheet = true
                                }
                            },
                            shape = RoundedCornerShape(20.dp),
                            color = if (isOwner) Color.White.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.08f),
                            modifier = Modifier.testTag("story_seen_counter")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Visibility,
                                    contentDescription = "Views Counter",
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Seen by $viewsCount",
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        // Right: Action Buttons Row -> 3-Dot (More Options) is to the LEFT of Like (Heart) Icon
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // 1. 3-Dot (More Options) Button (Left of Like Icon)
                            Box {
                                IconButton(
                                    onClick = { showMenu = true },
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.15f))
                                        .testTag("story_more_options_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.MoreVert,
                                        contentDescription = "More Story Options",
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }

                                DropdownMenu(
                                    expanded = showMenu,
                                    onDismissRequest = { showMenu = false },
                                    modifier = Modifier.background(Color(0xFF262626))
                                ) {
                                    if (isOwner) {
                                        // [A] Owner's Story: ONLY "Delete Story" option
                                        DropdownMenuItem(
                                            text = {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Icon(
                                                        imageVector = Icons.Outlined.Delete,
                                                        contentDescription = "Delete",
                                                        tint = Color(0xFFFF5252),
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(10.dp))
                                                    Text("Delete Story", color = Color(0xFFFF5252), fontWeight = FontWeight.Bold)
                                                }
                                            },
                                            onClick = {
                                                showMenu = false
                                                showDeleteConfirmDialog = true
                                            }
                                        )
                                    } else {
                                        // [B] Other User's Story: ONLY "Report Story" option
                                        DropdownMenuItem(
                                            text = {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Icon(
                                                        imageVector = Icons.Outlined.Flag,
                                                        contentDescription = "Report",
                                                        tint = Color.White,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(10.dp))
                                                    Text("Report Story", color = Color.White, fontWeight = FontWeight.SemiBold)
                                                }
                                            },
                                            onClick = {
                                                showMenu = false
                                                showReportDialog = true
                                            }
                                        )
                                    }
                                }
                            }

                            // 2. Like (Heart) Icon (Positioned to the right of 3-Dot)
                            if (!isOwner) {
                                val heartScale by animateFloatAsState(
                                    targetValue = if (isLiked) 1.35f else 1.0f,
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioHighBouncy,
                                        stiffness = Spring.StiffnessMedium
                                    ),
                                    label = "heart_scale"
                                )

                                IconButton(
                                    onClick = {
                                        try {
                                            viewModel.toggleStoryLike(
                                                username = resolvedOwnerUsername,
                                                storyDocId = resolvedDocId,
                                                ownerUid = storyOwnerUid
                                            )
                                            if (!isLiked) {
                                                viewModel.triggerStoryLikeNotification(resolvedOwnerUsername)
                                            }
                                        } catch (e: Exception) {
                                            android.util.Log.e("StoryPlaybackDialog", "Error toggling like: ${e.message}")
                                        }
                                    },
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (isLiked) Color(0x33FF2D55) else Color.White.copy(alpha = 0.15f)
                                        )
                                        .testTag("story_like_button")
                                ) {
                                    Icon(
                                        imageVector = if (isLiked) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                                        contentDescription = "Like Story",
                                        tint = if (isLiked) Color(0xFFFF2D55) else Color.White,
                                        modifier = Modifier
                                            .size(24.dp)
                                            .scale(heartScale)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // INSTAGRAM-STYLE BOTTOM SHEET (Only shown when owner clicks "Seen by")
            if (showViewerSheet && resolvedStory != null) {
                ModalBottomSheet(
                    onDismissRequest = { showViewerSheet = false },
                    containerColor = Color(0xFF1E1E1E),
                    contentColor = Color.White
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "Story Views (${resolvedStory.viewsCount})",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(bottom = 16.dp)
                        )
                        
                        // Safe and crash-free retrieval of viewer profiles
                        val viewersList = try {
                            viewModel.getViewerProfilesForStory(resolvedStory)
                        } catch (e: Exception) {
                            android.util.Log.e("StoryPlaybackDialog", "Error getting viewers: ${e.message}")
                            emptyList()
                        }
                        
                        if (viewersList.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(150.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "No viewers yet",
                                    color = Color.Gray,
                                    fontSize = 14.sp
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 400.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                items(viewersList) { viewer ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Box(
                                                modifier = Modifier
                                                    .size(40.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        Brush.linearGradient(
                                                            colors = listOf(Color(0xFFE59424), Color(0xFFC48B5E))
                                                        )
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (viewer.avatar.isNotBlank() &&
                                                    (viewer.avatar.startsWith("http") || viewer.avatar.startsWith("content://"))
                                                ) {
                                                    AsyncImage(
                                                        model = viewer.avatar,
                                                        contentDescription = viewer.username,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                } else {
                                                    val initialsSafe = viewer.initials.orEmpty().ifEmpty { "US" }
                                                    Text(
                                                        text = initialsSafe,
                                                        color = Color.White,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 13.sp
                                                    )
                                                }
                                            }
                                            
                                            Spacer(modifier = Modifier.width(12.dp))
                                            
                                            Column {
                                                Text(
                                                    text = viewer.name.orEmpty().ifEmpty { viewer.username.orEmpty() },
                                                    color = Color.White,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 14.sp
                                                )
                                                Text(
                                                    text = "@${viewer.username.orEmpty()}",
                                                    color = Color.Gray,
                                                    fontSize = 12.sp
                                                )
                                            }
                                        }
                                        
                                        if (viewer.hasLiked) {
                                            Icon(
                                                imageVector = Icons.Default.Favorite,
                                                contentDescription = "Liked",
                                                tint = Color.Red,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(32.dp))
                    }
                }
            }

            // DELETE STORY CONFIRMATION DIALOG
            if (showDeleteConfirmDialog) {
                AlertDialog(
                    onDismissRequest = { showDeleteConfirmDialog = false },
                    title = {
                        Text(
                            text = "Delete Story?",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    text = {
                        Text(
                            text = "Are you sure you want to delete this story? This action cannot be undone.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                showDeleteConfirmDialog = false
                                viewModel.deleteStory(
                                    username = resolvedOwnerUsername,
                                    storyDocId = resolvedDocId,
                                    ownerUid = storyOwnerUid
                                ) {
                                    onDismiss()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error
                            )
                        ) {
                            Text("Delete", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = { showDeleteConfirmDialog = false }
                        ) {
                            Text("Cancel")
                        }
                    },
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    textContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // REPORT STORY DIALOG
            if (showReportDialog) {
                val reportReasons = listOf(
                    "Inappropriate Content",
                    "Spam or Misleading",
                    "Harassment or Hate Speech",
                    "Violence or Dangerous Acts",
                    "Intellectual Property Violation",
                    "Other"
                )

                Dialog(
                    onDismissRequest = { showReportDialog = false },
                    properties = DialogProperties(usePlatformDefaultWidth = false)
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .wrapContentHeight(),
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 6.dp
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "Report Story",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Help us understand the issue with @$activeUsername's story. Your report is confidential.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Spacer(modifier = Modifier.height(4.dp))

                            reportReasons.forEach { reason ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { selectedReportReason = reason }
                                        .padding(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    RadioButton(
                                        selected = selectedReportReason == reason,
                                        onClick = { selectedReportReason = reason }
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = reason,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(4.dp))

                            OutlinedTextField(
                                value = reportDetails,
                                onValueChange = { reportDetails = it },
                                label = { Text("Additional details (optional)") },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(100.dp),
                                shape = RoundedCornerShape(12.dp)
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        showReportDialog = false
                                        reportDetails = ""
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Cancel")
                                }
                                Button(
                                    onClick = {
                                        showReportDialog = false
                                        viewModel.reportStory(
                                            storyOwner = resolvedOwnerUsername,
                                            reason = selectedReportReason,
                                            details = reportDetails,
                                            storyDocId = resolvedDocId,
                                            ownerUid = storyOwnerUid
                                        )
                                        reportDetails = ""
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error
                                    )
                                ) {
                                    Text("Submit Report")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

fun formatEngCount(count: Int): String {
    return if (count >= 1000) {
        String.format("%.1fK", count / 1000.0).replace(".0", "")
    } else {
        count.toString()
    }
}