package com.example.ui.screens

import com.example.ui.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.example.data.model.ProfileEntity
import com.example.data.model.ReelEntity
import com.example.ui.Screen
import com.example.ui.YouSnapViewModel
import com.example.ui.components.CommentBottomSheet
import com.example.ui.components.ReelItem
import com.example.ui.utils.FeedRankingAlgorithm

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    viewModel: YouSnapViewModel,
    reels: List<ReelEntity>,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val searchQuery by viewModel.searchQuery.collectAsState()
    val searchResultUsers by viewModel.searchResultUsers.collectAsState()
    val searchResultPosts by viewModel.searchResultPosts.collectAsState()
    var selectedReelForPreview by remember { mutableStateOf<ReelEntity?>(null) }

    // Filter and rank reels (Active Viral priority boost first, then views/likes/createdAt)
    val filteredReels = remember(searchQuery, reels) {
        val base = if (searchQuery.trim().isEmpty()) {
            reels
        } else {
            reels.filter {
                it.caption.contains(searchQuery, ignoreCase = true) ||
                it.creatorUsername.contains(searchQuery, ignoreCase = true) ||
                it.creatorName.contains(searchQuery, ignoreCase = true)
            }
        }
        FeedRankingAlgorithm.rankReels(base, System.currentTimeMillis())
    }
    val rankedSearchPosts = remember(searchResultPosts) {
        FeedRankingAlgorithm.rankReels(searchResultPosts, System.currentTimeMillis())
    }

    Scaffold(
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                // Search Input Field
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { viewModel.updateSearchQuery(it) },
                    placeholder = { Text("Search hashtags, creators, or topics...", fontSize = 14.sp) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Search",
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f),
                        unfocusedBorderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f),
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                    ),
                    shape = RoundedCornerShape(24.dp),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("explore_search_bar")
                )
            }
        },
        modifier = modifier.fillMaxSize()
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            if (searchQuery.trim().isEmpty()) {
                if (filteredReels.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(24.dp)
                        ) {
                            Text("🔍", fontSize = 48.sp)
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "No results",
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("explore_grid"),
                        contentPadding = PaddingValues(1.dp),
                        horizontalArrangement = Arrangement.spacedBy(1.dp),
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        items(filteredReels) { reel ->
                            SearchGridItem(reel = reel, onPreview = { selectedReelForPreview = it })
                        }
                    }
                }
            } else {
                Column {
                    if (searchResultUsers.isNotEmpty()) {
                        Text("Users", modifier = Modifier.padding(16.dp), fontWeight = FontWeight.Bold)
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(searchResultUsers) { user ->
                                Card(
                                    modifier = Modifier
                                        .padding(4.dp)
                                        .clickable {
                                            val uid = viewModel.resolveUidForUsername(user.username).orEmpty()
                                            viewModel.openUserProfile(user.username, uid)
                                        },
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Column(modifier = Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(user.username, fontWeight = FontWeight.Bold)
                                        Text(user.name, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                    
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("search_grid"),
                        contentPadding = PaddingValues(1.dp),
                        horizontalArrangement = Arrangement.spacedBy(1.dp),
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        items(rankedSearchPosts) { reel ->
                            SearchGridItem(reel = reel, onPreview = { selectedReelForPreview = it })
                        }
                    }
                }
            }
        }

        // Expanded Video Preview Dialog when clicked on Search/Explore Grid!
        selectedReelForPreview?.let { previewReel ->
            var activePreviewReel by remember { mutableStateOf(previewReel) }
            // Observe the real database updates for likes/following in preview
            val currentReels by viewModel.reelsState.collectAsState()
            LaunchedEffect(currentReels) {
                currentReels.firstOrNull { it.id == previewReel.id }?.let {
                    activePreviewReel = it
                }
            }
            LaunchedEffect(activePreviewReel.id) {
                viewModel.recordReelViewOnce(activePreviewReel.id)
            }
            LaunchedEffect(activePreviewReel.id) {
                viewModel.recordReelViewOnce(activePreviewReel.id)
            }

            Dialog(
                onDismissRequest = { selectedReelForPreview = null },
                properties = DialogProperties(
                    usePlatformDefaultWidth = false,
                    dismissOnBackPress = true,
                    dismissOnClickOutside = true
                )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                ) {
                    var showPreviewComments by remember { mutableStateOf(false) }
                    val dataSaverEnabled by viewModel.dataSaverMode.collectAsState()

                    ReelItem(
                        reel = activePreviewReel,
                        onLikeToggle = { viewModel.toggleLikeReel(activePreviewReel) },
                        onCommentClick = { showPreviewComments = true },
                        onFollowToggle = { viewModel.toggleFollowCreator(activePreviewReel) },
                        onShareClick = {
                            val reelUrl = viewModel.getReelShareUrl(activePreviewReel)
                            val shared = com.example.ui.utils.DeepLinkHelper.shareLinkSheet(
                                context = context,
                                subject = "YouSnap Reel",
                                text = reelUrl,
                                chooserTitle = "Share Reel via"
                            )
                            if (!shared) {
                                com.example.ui.utils.DeepLinkHelper.copyLinkToClipboard(
                                    context = context,
                                    label = "Reel Link",
                                    url = reelUrl,
                                    toastMessage = "Reel link copied! 🔗"
                                )
                            }
                            viewModel.incrementReelShares(activePreviewReel)
                        },
                        modifier = Modifier.fillMaxSize(),
                        dataSaverMode = dataSaverEnabled
                    )

                    // Close Button
                    IconButton(
                        onClick = { selectedReelForPreview = null },
                        modifier = Modifier
                            .padding(16.dp)
                            .windowInsetsPadding(WindowInsets.statusBars)
                            .size(48.dp)
                            .align(Alignment.TopEnd)
                            .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(24.dp))
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = Color.White
                        )
                    }

                    // Bottom Sheet inside the Dialog for Comments
                    if (showPreviewComments) {
                        val commentsState by viewModel.activeReelComments.collectAsState()
                        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                        
                        LaunchedEffect(Unit) {
                            viewModel.loadCommentsForReel(activePreviewReel.id)
                        }

                        CommentBottomSheet(
                            comments = commentsState,
                            commentText = viewModel.currentCommentText.value,
                            onCommentTextChange = { viewModel.currentCommentText.value = it },
                            onPostComment = { viewModel.addCommentToActiveReel() },
                            onDismissRequest = { showPreviewComments = false },
                            sheetState = sheetState
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SearchGridItem(reel: ReelEntity, onPreview: (ReelEntity) -> Unit) {
    val context = LocalContext.current
    val localThumbExists = remember(reel.thumbnailUrl) {
        reel.thumbnailUrl.isNotBlank() && (
            (!reel.thumbnailUrl.startsWith("/") && !reel.thumbnailUrl.startsWith("file:")) ||
                java.io.File(reel.thumbnailUrl.removePrefix("file://")).exists()
        )
    }
    val thumbnailToLoad = if (localThumbExists) reel.thumbnailUrl else reel.mediaUrl
    val thumbModel = remember(thumbnailToLoad) {
        if (thumbnailToLoad.isBlank()) {
            null
        } else if (thumbnailToLoad.startsWith("/")) {
            java.io.File(thumbnailToLoad)
        } else {
            ImageRequest.Builder(context)
                .data(thumbnailToLoad)
                .videoFrameMillis(500L)
                .crossfade(true)
                .build()
        }
    }

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(0.dp))
            .background(Color(0xFF161616))
            .clickable { onPreview(reel) },
        contentAlignment = Alignment.Center
    ) {
        if (thumbModel != null) {
            AsyncImage(
                model = thumbModel,
                contentDescription = reel.caption,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.2f))
        )
        Icon(
            imageVector = Icons.Default.PlayArrow,
            contentDescription = "Play Reel",
            tint = Color.White.copy(alpha = 0.85f),
            modifier = Modifier.size(28.dp)
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(6.dp),
            contentAlignment = Alignment.BottomStart
        ) {
            Text(
                text = "@${reel.creatorUsername}",
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}
