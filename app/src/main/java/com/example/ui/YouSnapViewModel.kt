package com.example.ui

import android.app.Application
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.annotation.Keep
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ads.AdMobRevenueTracker
import com.example.data.model.*
import com.example.ui.components.FullScreenPhotoData
import com.example.ui.utils.CompressionState
import com.example.ui.utils.DeepLinkHelper
import com.example.ui.utils.FeedRankingAlgorithm
import com.example.ui.utils.ProfilePhotoUtils
import com.example.ui.utils.SecurityUtils
import com.example.ui.utils.VideoCompressor
import com.example.ui.utils.YouSnapDeepLink
import android.widget.Toast
import com.example.data.YouSnapDatabase
import com.example.data.repository.DeleteResult
import com.example.data.repository.SupabaseRepository
import com.example.data.repository.UploadResult
import com.example.data.repository.UploadTransferState
import com.example.notifications.YouSnapNotificationHelper
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.StorageMetadata
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.util.Stack
import java.io.File
import java.io.FileOutputStream
import org.json.JSONArray
import org.json.JSONObject

sealed class Screen {
    object Splash : Screen()
    object Login : Screen()
    object ForgotPassword : Screen()
    object Home : Screen()
    data class Reels(val startReelId: Int? = null, val startMediaUrl: String? = null) : Screen()
    object Search : Screen()
    object Create : Screen()
    object Notifications : Screen()
    object Profile : Screen()
    data class OtherProfile(val username: String, val uid: String = "") : Screen()
    object Settings : Screen()
    object EditProfile : Screen()
    object PrivacySecurity : Screen()
    object BlockedAccounts : Screen()
    object WatchHistory : Screen()
    object LoginActivity : Screen()
    object ContentPreferences : Screen()
    object CreatorTools : Screen()
    object BoostReel : Screen()
    object InsightsScreen : Screen()
    object MonetizationScreen : Screen()
    object MonetizationRules : Screen()
    object MonetizationForm : Screen()
    object NotificationSettings : Screen()
    object AppPreferences : Screen()
    object DataStorage : Screen()
    object SupportHelp : Screen()
    object StoryLivePrivacy : Screen()
    object ClearSearchData : Screen()
    object PinLock : Screen()
}

class YouSnapViewModel(application: Application) : AndroidViewModel(application) {

    val app = application
    private val supabaseRepository = SupabaseRepository()
    private val auth: FirebaseAuth by lazy { FirebaseAuth.getInstance() }
    private val db: FirebaseFirestore by lazy { FirebaseFirestore.getInstance() }
    private val prefs = application.getSharedPreferences("yousnap_prefs", android.content.Context.MODE_PRIVATE)

    private val _settingsState = MutableStateFlow(SettingsEntity())
    val settingsState: StateFlow<SettingsEntity> = _settingsState.asStateFlow()

    private val _profileState = MutableStateFlow(ProfileEntity(name = "User", username = "user"))
    val profileState: StateFlow<ProfileEntity> = _profileState.asStateFlow()

    private val _reelsState = MutableStateFlow<List<ReelEntity>>(emptyList())
    val reelsState: StateFlow<List<ReelEntity>> = _reelsState.asStateFlow()

    private val _currentScreen = MutableStateFlow<Screen>(Screen.Splash)
    val currentScreen: StateFlow<Screen> = _currentScreen.asStateFlow()

    private val _fontScaleFlow = MutableStateFlow(1.0f)
    val fontScaleFlow: StateFlow<Float> = _fontScaleFlow.asStateFlow()

    val personalPhotosState = MutableStateFlow<List<FullScreenPhotoData>>(emptyList())
    val allStories = MutableStateFlow<List<StoryModel>>(emptyList())
    val selectedHomePost = MutableStateFlow<FullScreenPhotoData?>(null)
    val homePostComments = MutableStateFlow<Map<String, List<CommentEntity>>>(emptyMap())
    val homePostLikedState = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val homePostLikesCount = MutableStateFlow<Map<String, Int>>(emptyMap())
    val homePostSharesCount = MutableStateFlow<Map<String, Int>>(emptyMap())
    val homePostBookmarked = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val isHomeRefreshing = MutableStateFlow(false)
    val userPrivacyMap = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val otherUserIsFollowing = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val isB2Uploading = MutableStateFlow(false)
    val b2UploadProgress = MutableStateFlow(0f)
    val uploadStatusMessage = MutableStateFlow("Preparing media...")
    val uploadErrorMessage = MutableStateFlow<String?>(null)
    val activeReelComments = MutableStateFlow<List<CommentEntity>>(emptyList())
    val reelCommentsByReelId = MutableStateFlow<Map<Int, List<CommentEntity>>>(emptyMap())
    val currentCommentText = MutableStateFlow("")
    private val recentlyUploadedUrls = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val inFlightUploadDocKeys = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val inFlightPostLikeMutations = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val inFlightPostCommentMutations = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val inFlightPostShareMutations = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val inFlightPostViewMutations = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val inFlightReelLikeMutations = java.util.concurrent.ConcurrentHashMap<Int, Long>()
    private val inFlightReelCommentMutations = java.util.concurrent.ConcurrentHashMap<Int, Long>()
    private val inFlightReelShareMutations = java.util.concurrent.ConcurrentHashMap<Int, Long>()
    private val inFlightReelViewMutations = java.util.concurrent.ConcurrentHashMap<Int, Long>()
    private var refreshFeedJob: kotlinx.coroutines.Job? = null
    private val pendingSyncLock = Any()
    private val reelFirestoreDocIdByMediaUrl = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val reelFirestoreDocIdByTimestamp = java.util.concurrent.ConcurrentHashMap<Long, String>()
    private val reelFirestoreDocIdById = java.util.concurrent.ConcurrentHashMap<Int, String>()
    private val reelCollectionByMediaUrl = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val reelCollectionById = java.util.concurrent.ConcurrentHashMap<Int, String>()
    private val userUidByUsername = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val usernameByUid = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val userProfileByUidMap = java.util.concurrent.ConcurrentHashMap<String, ProfileEntity>()
    val usersByUid = MutableStateFlow<Map<String, ProfileEntity>>(emptyMap())
    val followedTargetUids = MutableStateFlow<Set<String>>(emptySet())
    private val followDocRecordsLock = Any()
    private val cachedFollowRecords = mutableListOf<Triple<String, String, String>>() // (docId, targetUid, targetUsername)
    private val profileLinkByUid = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val photoShareLinkByKey = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val reelShareLinkByKey = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val sessionBackfilledProfileLinkUids = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val storyCreatorUidByDocId = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val storyCreatorUidByOwner = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val viewedStoryDocIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val sessionViewedReelKeys = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val sessionViewedPhotoKeys = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val sessionCleanedExpiredStoryDocIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val viewedKeysLock = Any()
    private val requestedUserUids = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val monetizedUserIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val nonMonetizedUserIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val sessionLoggedAdViewMediaKeys = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var cachedRemoteReels: List<ReelEntity> = emptyList()
    private var cachedRemoteVideos: List<ReelEntity> = emptyList()
    private var restrictedReelDocIds: Set<String> = emptySet()
    private var restrictedVideoDocIds: Set<String> = emptySet()
    private var storiesCollectionListener: ListenerRegistration? = null
    private var postsCollectionListener: ListenerRegistration? = null
    private var reelsCollectionListener: ListenerRegistration? = null
    private var videosCollectionListener: ListenerRegistration? = null
    private var usersCollectionListener: ListenerRegistration? = null
    private var targetUserListener: ListenerRegistration? = null
    private var targetUserListenedUid: String? = null
    private var followsListener: ListenerRegistration? = null
    private var commentsCollectionListener: ListenerRegistration? = null
    private var reelCommentsCollectionListener: ListenerRegistration? = null
    private var viralExpirationJob: kotlinx.coroutines.Job? = null

    fun clearUploadError() {
        uploadErrorMessage.value = null
    }

    val myFollowersCount = MutableStateFlow(0)
    val followersCount: StateFlow<Int> = myFollowersCount.asStateFlow()
    val myFollowingCount = MutableStateFlow(0)
    val currentUser = MutableStateFlow<com.google.firebase.auth.FirebaseUser?>(null)
    
    val allUsers = MutableStateFlow<List<ProfileEntity>>(emptyList())
    val blockedAccounts = MutableStateFlow<List<ProfileEntity>>(emptyList())
    val watchHistory = MutableStateFlow<List<ReelEntity>>(emptyList())
    val recentSearchesFlow = MutableStateFlow<List<String>>(emptyList())
    val bookmarkedReelIds = MutableStateFlow<Set<Int>>(emptySet())
    val isReelsRefreshing = MutableStateFlow(false)
    val notifications = MutableStateFlow<List<NotificationEntity>>(emptyList())
    val unreadNotificationsCount = MutableStateFlow(0)

    private val _accountRestrictionState = MutableStateFlow(AccountRestrictionState())
    val accountRestrictionState: StateFlow<AccountRestrictionState> = _accountRestrictionState.asStateFlow()
    private var accountStatusListener: ListenerRegistration? = null
    private var listenedAccountUid: String? = null
    private var accountDeletionPollingJob: kotlinx.coroutines.Job? = null
    private val isVerifyingAccountWithServer = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile
    private var isAccountCreationInProgress: Boolean = false
    @Volatile
    private var isHandlingAccountDeletion: Boolean = false
    @Volatile
    private var isManualLogoutInProgress: Boolean = false
    @Volatile
    private var isPasswordResetInProgress: Boolean = false
    @Volatile
    private var hadSignedInFirebaseUser: Boolean = false
    private var monetizationStatusListener: ListenerRegistration? = null
    private var monetizationRequestsListener: ListenerRegistration? = null
    private var listenedMonetizationUid: String? = null
    private var latestMonetizationUserDoc: DocumentSnapshot? = null
    private var latestMonetizationRequestDocs: List<DocumentSnapshot> = emptyList()

    private var notifUidListener: ListenerRegistration? = null
    private var notifUserIdListener: ListenerRegistration? = null
    private var notifRecipientIdListener: ListenerRegistration? = null
    private var notifBroadcastListener: ListenerRegistration? = null
    private var notifUserSubcolListener: ListenerRegistration? = null
    private var notifUsernameListener: ListenerRegistration? = null
    private val notifDocsByUid = java.util.concurrent.ConcurrentHashMap<String, NotificationEntity>()
    private val notifDocsByUserId = java.util.concurrent.ConcurrentHashMap<String, NotificationEntity>()
    private val notifDocsByRecipientId = java.util.concurrent.ConcurrentHashMap<String, NotificationEntity>()
    private val notifDocsByBroadcast = java.util.concurrent.ConcurrentHashMap<String, NotificationEntity>()
    private val notifDocsByUserSubcol = java.util.concurrent.ConcurrentHashMap<String, NotificationEntity>()
    private val notifDocsByUsername = java.util.concurrent.ConcurrentHashMap<String, NotificationEntity>()
    private val displayedSystemNotifIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val appLaunchTimestampMs = System.currentTimeMillis()

    val selectedReelForPreview = MutableStateFlow<ReelEntity?>(null)
    val loginDevices = MutableStateFlow<List<LoginDeviceItem>>(emptyList())
    private var loginSessionsListener: ListenerRegistration? = null
    private var listenedSessionsUid: String? = null
    @Volatile
    private var sawMySessionRegistered: Boolean = false
    @Volatile
    private var isRegisteringDeviceSession: Boolean = false
    @Volatile
    private var isHandlingRemoteSessionRevocation: Boolean = false
    private var lastDeviceDocSyncUid: String? = null
    private var lastDeviceDocSyncAtMs: Long = 0L
    private var pendingLogoutJob: kotlinx.coroutines.Job? = null

    @Volatile
    private var isPinUnlockedForSession: Boolean = false
    private val pendingPinWriteCount = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile
    private var lastLocalPinMutationAtMs: Long = 0L
    @Volatile
    private var pendingPinWriteTask: com.google.android.gms.tasks.Task<Void>? = null

    private fun isPinMutationInFlight(): Boolean {
        return pendingPinWriteCount.get() > 0 || (System.currentTimeMillis() - lastLocalPinMutationAtMs) < 3_000L
    }

    private fun requiresSecurityPinForProfile(profile: ProfileEntity = _profileState.value): Boolean {
        return profile.isPinEnabled && profile.appPin.trim().isNotBlank()
    }

    private fun pinUnlockPendingKey(uid: String): String {
        return "pin_unlock_pending_" + uid.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_")
    }

    private fun isPinUnlockPendingForUid(uid: String?): Boolean {
        val cleanUid = uid?.trim().orEmpty()
        if (cleanUid.isBlank()) return false
        return prefs.getBoolean(pinUnlockPendingKey(cleanUid), false)
    }

    private fun setPinUnlockPendingForUid(uid: String?, pending: Boolean) {
        val cleanUid = uid?.trim().orEmpty()
        if (cleanUid.isBlank()) return
        prefs.edit().apply {
            if (pending) {
                putBoolean(pinUnlockPendingKey(cleanUid), true)
            } else {
                remove(pinUnlockPendingKey(cleanUid))
            }
        }.apply()
    }

    val registeredEmailOrPhone = MutableStateFlow("")
    val registeredPassword = MutableStateFlow("")
    val adminPassword = MutableStateFlow("admin123")
    
    // Settings state
    val pushNotificationsEnabled = MutableStateFlow(true)
    val quietModeEnabled = MutableStateFlow(false)
    val captionsToggle = MutableStateFlow(false)
    val dataSaverMode = MutableStateFlow(false)
    val hapticFeedbackFlow = MutableStateFlow(true)
    val highQualityUploads = MutableStateFlow(true)
    val forceDarkMode = MutableStateFlow(false)
    
    // Monetization & Analytics state
    val monetizationStatus = MutableStateFlow("Not Eligible")
    val videoViewsCount = MutableStateFlow(0)
    val photoUploadsCount = MutableStateFlow(0)
    val storiesUploadedCount = MutableStateFlow(0)
    val profileVisitsCount = MutableStateFlow(0)

    private var activeCommentsReelId: Int? = null

    val currentStoryState = MutableStateFlow<StoryModel?>(null)
    private var storyListenerRegistration: ListenerRegistration? = null
    val searchQuery = MutableStateFlow("")
    val searchResultUsers = MutableStateFlow<List<ProfileEntity>>(emptyList())
    val searchResultPosts = MutableStateFlow<List<ReelEntity>>(emptyList())

    private val backstack = Stack<Screen>()

    init {
        backstack.push(Screen.Splash)
        try {
            val savedPush = prefs.getBoolean("push_notifications_enabled", true)
            val savedQuiet = prefs.getBoolean("quiet_mode_enabled", false)
            val savedDataSaver = prefs.getBoolean("data_saver_enabled", false)
            pushNotificationsEnabled.value = savedPush
            quietModeEnabled.value = savedQuiet
            dataSaverMode.value = savedDataSaver
            _settingsState.value = _settingsState.value.copy(
                pushNotifications = savedPush,
                quietMode = savedQuiet,
                dataSaver = savedDataSaver
            )
            YouSnapNotificationHelper.ensureChannel(app)
        } catch (_: Throwable) {}
        try {
            currentUser.value = auth.currentUser
        } catch (e: Throwable) {
            android.util.Log.e("YouSnapViewModel", "Safe init currentUser: ${e.message}")
        }
        try {
            restoreCachedProfileImmediate()
        } catch (_: Throwable) {}
        try { loadPersonalPhotosFromPrefs() } catch (e: Throwable) {}
        try { loadReelsFromPrefs() } catch (e: Throwable) {}
        try { loadStoriesFromPrefs() } catch (e: Throwable) {}
        try { loadHomeCommentsFromPrefs() } catch (e: Throwable) {}
        try { loadReelCommentsFromPrefs() } catch (e: Throwable) {}
        try { loadProfileVisitsFromPrefs() } catch (e: Throwable) {}
        try { recalculateCreatorStats() } catch (e: Throwable) {}
        try { listenToAuthChanges() } catch (e: Throwable) {}
        try { loadSearchHistory() } catch (e: Throwable) {}
        if (prefs.getBoolean("pending_logout_signout", false)) {
            try { auth.signOut() } catch (_: Throwable) {}
            prefs.edit().remove("pending_logout_signout").apply()
            currentUser.value = null
        } else if (auth.currentUser != null) {
            isPinUnlockedForSession = !isPinUnlockPendingForUid(auth.currentUser?.uid)
            try { fetchAndSyncUserProfile() } catch (e: Throwable) {}
            try { startListeningToFeedAndContent() } catch (e: Throwable) {}
            try { refreshHomeFeed() } catch (e: Throwable) {}
            try { loadFollowingFromFirestore() } catch (e: Throwable) {}
            try { startListeningToNotifications() } catch (e: Throwable) {}
            try { startListeningToAccountStatus() } catch (e: Throwable) {}
            try { registerCurrentDeviceSession(isFreshLogin = false) } catch (e: Throwable) {}
            try { startListeningToLoginSessions() } catch (e: Throwable) {}
            try { startListeningToMonetizationStatus() } catch (e: Throwable) {}
            try { syncFcmToken() } catch (e: Throwable) {}
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopListeningToNotifications()
        stopListeningToAccountStatus()
        stopListeningToLoginSessions()
        stopListeningToMonetizationStatus()
        stopListeningToFeedAndContent()
        stopListeningToTargetUserProfile()
        stopListeningToFollowing()
        viralExpirationJob?.cancel()
        viralExpirationJob = null
        storyListenerRegistration?.remove()
        storyListenerRegistration = null
    }

    private fun profileVisitsPrefsKey(): String {
        val identity = activeUserUid()?.takeIf { it.isNotBlank() }
            ?: _profileState.value.email.takeIf { it.isNotBlank() }?.lowercase()
            ?: _profileState.value.username.takeIf { it.isNotBlank() }?.lowercase()
            ?: "guest"
        return "profile_visits_" + identity.replace(Regex("[^a-zA-Z0-9_-]"), "_")
    }

    private fun loadProfileVisitsFromPrefs() {
        profileVisitsCount.value = prefs.getInt(profileVisitsPrefsKey(), 0).coerceAtLeast(0)
    }

    fun recordProfileVisit() {
        val next = profileVisitsCount.value + 1
        profileVisitsCount.value = next
        prefs.edit().putInt(profileVisitsPrefsKey(), next).apply()
    }

    fun isOwnedByCurrentUser(creatorUsername: String, creatorUid: String): Boolean {
        val myUid = activeUserUid()?.trim().orEmpty()
        val cleanCreatorUid = creatorUid.trim()
        if (myUid.isNotBlank() && cleanCreatorUid.isNotBlank()) {
            return myUid == cleanCreatorUid
        }
        val cleanCreatorUsername = creatorUsername.trim().removePrefix("@")
        if (cleanCreatorUsername.isBlank()) return false
        if (myUid.isNotBlank()) {
            val knownCreatorUid = userUidByUsername[cleanCreatorUsername.lowercase()]?.trim().orEmpty()
            if (knownCreatorUid.isNotBlank()) {
                return myUid == knownCreatorUid
            }
        }
        val myUsername = _profileState.value.username.trim().removePrefix("@")
        if (myUsername.isBlank() || myUsername.equals("user", ignoreCase = true)) {
            return false
        }
        return cleanCreatorUsername.equals(myUsername, ignoreCase = true)
    }

    fun recalculateCreatorStats() {
        val myPhotos = personalPhotosState.value
            .filter { isOwnedByCurrentUser(it.creatorUsername, it.creatorUid) }
            .distinctBy { if (it.imageUrl.isNotBlank()) it.imageUrl else it.id }

        val myReels = _reelsState.value
            .filter { isOwnedByCurrentUser(it.creatorUsername, it.creatorUid) }
            .distinctBy { if (it.mediaUrl.isNotBlank()) it.mediaUrl else "${it.id}_${it.timestamp}" }

        val myStories = allStories.value
            .filter { isOwnedByCurrentUser(it.ownerUsername, it.userId.ifBlank { it.creatorUid }) }
            .distinctBy {
                val uid = it.userId.ifBlank { it.creatorUid }.trim()
                it.firestoreDocId.ifBlank { uid.ifBlank { "${it.ownerUsername}_${it.storyId}" } }
            }

        photoUploadsCount.value = myPhotos.size
        storiesUploadedCount.value = myStories.size
        videoViewsCount.value = myReels.sumOf { it.viewsCount.coerceAtLeast(0) }
        val currentStatus = _profileState.value.monetizationStatus
        if (currentStatus.isNotBlank()) {
            monetizationStatus.value = normalizeMonetizationStatus(currentStatus)
        }
    }

    private fun normalizeMonetizationStatus(rawStatus: String?): String {
        val trimmed = rawStatus?.trim().orEmpty()
        return when {
            trimmed.equals("Approved", ignoreCase = true) ||
                trimmed.equals("Approve", ignoreCase = true) -> "Approved"
            trimmed.equals("Rejected", ignoreCase = true) ||
                trimmed.equals("Reject", ignoreCase = true) -> "Rejected"
            trimmed.equals("Pending", ignoreCase = true) -> "Pending"
            trimmed.equals("Not Applied", ignoreCase = true) -> "Not Applied"
            trimmed.equals("Not Eligible", ignoreCase = true) ||
                trimmed.equals("NOT_ELIGIBLE", ignoreCase = true) ||
                trimmed.equals("NONE", ignoreCase = true) ||
                trimmed.isBlank() -> "Not Eligible"
            else -> trimmed
        }
    }

    private fun loadSearchHistory() {
        try {
            val searches = prefs.getStringSet("recent_searches", emptySet())?.toList() ?: emptyList()
            recentSearchesFlow.value = searches
        } catch (e: Throwable) {}
    }

    private fun updateUserMonetizationStatusCache(doc: DocumentSnapshot, user: ProfileEntity? = null) {
        val isApproved = doc.getBoolean("isMonetized") == true ||
            doc.getString("monetizationStatus")?.trim().equals("Approved", ignoreCase = true)
        if (isApproved) {
            monetizedUserIds.add(doc.id)
            nonMonetizedUserIds.remove(doc.id)
        } else {
            monetizedUserIds.remove(doc.id)
            nonMonetizedUserIds.add(doc.id)
        }
        AdMobRevenueTracker.updateUserMonetizationCache(doc.id, isApproved)
        if (user != null && user.username.isNotBlank()) {
            userUidByUsername[user.username.trim().lowercase()] = doc.id
            usernameByUid[doc.id] = user.username.trim()
        }
        doc.getString("profileLink")?.takeIf { it.isNotBlank() }?.let {
            profileLinkByUid[doc.id] = it
        }
    }

    private fun extractUserProfileFromDoc(doc: DocumentSnapshot): ProfileEntity? {
        val raw = doc.toObject(ProfileEntity::class.java) ?: return null
        val resolvedPhoto = ProfilePhotoUtils.resolveAvatarFromFirestoreFields(
            photoURL = doc.getString("photoURL"),
            profilePic = doc.getString("profilePic") ?: raw.profilePic,
            avatar = doc.getString("avatar")
        )
        val resolvedPin = if (doc.contains("appPin")) {
            doc.getString("appPin")?.trim().orEmpty()
        } else {
            raw.appPin.trim()
        }
        val rawPinEnabled = when {
            doc.contains("isPinEnabled") -> doc.getBoolean("isPinEnabled") == true
            doc.contains("pinEnabled") -> doc.getBoolean("pinEnabled") == true
            else -> raw.isPinEnabled
        }
        val resolvedPinEnabled = rawPinEnabled && resolvedPin.isNotBlank()
        return raw.copy(
            profilePic = resolvedPhoto,
            appPin = if (resolvedPinEnabled) resolvedPin else "",
            isPinEnabled = resolvedPinEnabled
        )
    }

    private fun registerResolvedUser(
        uid: String,
        user: ProfileEntity,
        isPrivateAccount: Boolean? = null
    ) {
        val cleanUid = uid.trim()
        if (cleanUid.isBlank()) return
        val cleanUsername = user.username.trim().removePrefix("@").trim()
        val normalizedUser = user.copy(username = cleanUsername.ifBlank { user.username.trim() })
        userProfileByUidMap[cleanUid] = normalizedUser
        val newLower = normalizedUser.username.trim().lowercase()
        val staleKeys = userUidByUsername.entries
            .filter { it.value == cleanUid && it.key != newLower }
            .map { it.key }
        staleKeys.forEach { userUidByUsername.remove(it) }
        if (newLower.isNotBlank()) {
            userUidByUsername[newLower] = cleanUid
            usernameByUid[cleanUid] = normalizedUser.username.trim()
        }
        if (isPrivateAccount != null && newLower.isNotBlank()) {
            userPrivacyMap.value = userPrivacyMap.value + (newLower to isPrivateAccount)
        }
    }

    private fun resolveMatchedUser(uid: String, username: String): ProfileEntity? {
        val cleanUid = uid.trim()
        val cleanUsername = username.trim().removePrefix("@").trim()
        val myUid = activeUserUid()?.trim().orEmpty()
        if (cleanUid.isNotBlank()) {
            if (myUid.isNotBlank() && cleanUid == myUid && _profileState.value.username.isNotBlank() && _profileState.value.username != "user") {
                return userProfileByUidMap[cleanUid] ?: _profileState.value
            }
            userProfileByUidMap[cleanUid]?.let { return it }
        }
        if (cleanUsername.isNotBlank()) {
            val lower = cleanUsername.lowercase()
            userUidByUsername[lower]?.let { mappedUid ->
                userProfileByUidMap[mappedUid]?.let { return it }
            }
            userProfileByUidMap.values.firstOrNull {
                it.username.trim().removePrefix("@").equals(cleanUsername, ignoreCase = true)
            }?.let { return it }
            allUsers.value.firstOrNull {
                it.username.trim().removePrefix("@").equals(cleanUsername, ignoreCase = true)
            }?.let { return it }
            if (myUid.isNotBlank() && _profileState.value.username.trim().removePrefix("@").equals(cleanUsername, ignoreCase = true)) {
                return _profileState.value
            }
        }
        return null
    }

    fun isFollowingUser(username: String, uid: String = ""): Boolean {
        val cleanUid = uid.trim()
        val cleanUsername = username.trim().removePrefix("@").trim()
        if (cleanUid.isNotBlank()) {
            if (cleanUid in followedTargetUids.value) return true
            if (otherUserIsFollowing.value[cleanUid] == true) return true
            val resolvedName = usernameByUid[cleanUid]?.trim().orEmpty()
            if (resolvedName.isNotBlank() &&
                otherUserIsFollowing.value.entries.firstOrNull {
                    it.key.trim().removePrefix("@").equals(resolvedName, ignoreCase = true)
                }?.value == true
            ) {
                return true
            }
        }
        if (cleanUsername.isNotBlank()) {
            if (otherUserIsFollowing.value.entries.firstOrNull {
                    it.key.trim().removePrefix("@").equals(cleanUsername, ignoreCase = true)
                }?.value == true
            ) {
                return true
            }
            val mappedUid = userUidByUsername[cleanUsername.lowercase()]?.trim().orEmpty()
            if (mappedUid.isNotBlank() && mappedUid in followedTargetUids.value) {
                return true
            }
        }
        return false
    }

    private fun storyDocIdForUid(uid: String, timestamp: Long = 0L): String {
        val safeUid = uid.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_").take(80)
        return when {
            safeUid.isNotBlank() && timestamp > 0L -> "story_${safeUid}_${timestamp}"
            safeUid.isNotBlank() -> "story_${safeUid}"
            timestamp > 0L -> "story_user_${timestamp}"
            else -> "story_user"
        }
    }

    private fun storyOwnerKey(story: StoryModel): String {
        val uid = story.userId.ifBlank { story.creatorUid }.trim()
        return if (uid.isNotBlank()) {
            "uid:$uid"
        } else {
            "uname:${story.ownerUsername.trim().removePrefix("@").lowercase()}"
        }
    }

    private fun ensureUsersLoadedForUids(uids: Collection<String>) {
        val missing = uids.map { it.trim() }
            .filter { it.isNotBlank() && !userProfileByUidMap.containsKey(it) && requestedUserUids.add(it) }
            .distinct()
        if (missing.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            var anyLoaded = false
            for (uid in missing.take(30)) {
                try {
                    val doc = withTimeoutOrNull(4000L) {
                        awaitTask(db.collection("users").document(uid).get(Source.SERVER))
                    } ?: withTimeoutOrNull(4000L) {
                        awaitTask(db.collection("users").document(uid).get())
                    }
                    if (doc != null && doc.exists()) {
                        val docStatus = doc.getString("status")?.trim().orEmpty()
                        val isDeleted = doc.getBoolean("isDeleted") == true ||
                            doc.getBoolean("deleted") == true ||
                            docStatus.equals("Deleted", ignoreCase = true)
                        if (!isDeleted) {
                            val user = extractUserProfileFromDoc(doc)
                            updateUserMonetizationStatusCache(doc, user)
                            if (user != null) {
                                registerResolvedUser(doc.id, user, doc.getBoolean("isPrivateAccount"))
                                anyLoaded = true
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
            if (anyLoaded) {
                withContext(Dispatchers.Main) {
                    usersByUid.value = userProfileByUidMap.toMap()
                    reconcileContentWithUsers()
                }
            }
        }
    }

    private fun hasPersistedViewedKey(prefix: String, uid: String, key: String): Boolean {
        val cleanUid = uid.trim()
        val cleanKey = key.trim()
        if (cleanUid.isBlank() || cleanKey.isBlank()) return false
        synchronized(viewedKeysLock) {
            return prefs.getStringSet("${prefix}_${cleanUid}", emptySet())?.contains(cleanKey) == true
        }
    }

    private fun markPersistedViewedKey(prefix: String, uid: String, key: String) {
        val cleanUid = uid.trim()
        val cleanKey = key.trim()
        if (cleanUid.isBlank() || cleanKey.isBlank()) return
        val prefsKey = "${prefix}_${cleanUid}"
        synchronized(viewedKeysLock) {
            val next = prefs.getStringSet(prefsKey, emptySet())?.toMutableSet() ?: mutableSetOf()
            if (next.add(cleanKey)) {
                prefs.edit().putStringSet(prefsKey, next).apply()
            }
        }
    }

    private fun cleanupExpiredStoryDocsIfOwner(expiredDocs: List<DocumentSnapshot>) {
        if (expiredDocs.isEmpty()) return
        val myUid = activeUserUid()?.trim().orEmpty()
        if (myUid.isBlank()) return

        val ownedExpiredDocs = expiredDocs.filter { doc ->
            val docOwnerUid = doc.getString("userId")?.takeIf { it.isNotBlank() }
                ?: doc.getString("creatorUid")?.takeIf { it.isNotBlank() }
                ?: ""
            val docOwnerUsername = doc.getString("ownerUsername")?.ifBlank { null }
                ?: doc.getString("username").orEmpty()
            val isMine = if (docOwnerUid.isNotBlank()) {
                docOwnerUid == myUid
            } else {
                isOwnedByCurrentUser(docOwnerUsername, docOwnerUid)
            }
            isMine && sessionCleanedExpiredStoryDocIds.add(doc.id)
        }
        if (ownedExpiredDocs.isEmpty()) return

        viewModelScope.launch(Dispatchers.IO) {
            for (doc in ownedExpiredDocs) {
                try {
                    val mediaUrls = extractRemoteUrlsFromDoc(doc)
                    mediaUrls.forEach { markUrlDeleted(it) }
                    if (mediaUrls.isNotEmpty()) {
                        deleteSupabaseMediaUrls(mediaUrls)
                    }
                    deleteFirestoreDocRefDetailed(doc.reference)
                } catch (e: Exception) {
                    android.util.Log.w("YouSnapViewModel", "Expired story cleanup notice [${doc.id}]: ${e.message}")
                }
            }
        }
    }

    private fun cleanupExpiredLocalStoriesIfOwner(expiredStories: List<StoryModel>) {
        if (expiredStories.isEmpty()) return
        val myUid = activeUserUid()?.trim().orEmpty()
        if (myUid.isBlank()) return

        val ownedExpired = expiredStories.filter { story ->
            val ownerUid = story.userId.ifBlank { story.creatorUid }.trim()
            isOwnedByCurrentUser(story.ownerUsername, ownerUid)
        }
        if (ownedExpired.isEmpty()) return

        viewModelScope.launch(Dispatchers.IO) {
            for (story in ownedExpired) {
                val docId = story.firestoreDocId.trim()
                if (docId.isNotBlank() && !sessionCleanedExpiredStoryDocIds.add(docId)) continue
                try {
                    if (story.mediaUrl.isNotBlank()) {
                        markUrlDeleted(story.mediaUrl)
                        deleteSupabaseMediaUrls(listOf(story.mediaUrl))
                    }
                    if (docId.isNotBlank()) {
                        deleteFirestoreDocRefDetailed(db.collection("stories").document(docId))
                    }
                } catch (e: Exception) {
                    android.util.Log.w("YouSnapViewModel", "Expired local story cleanup notice: ${e.message}")
                }
            }
        }
    }

    private fun cleanupPreviousStoriesForUser(uid: String, keepDocId: String) {
        if (uid.isBlank() || keepDocId.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val refs = linkedMapOf<String, DocumentReference>()
                try {
                    val byUserId = awaitTask(db.collection("stories").whereEqualTo("userId", uid).get())
                    byUserId.documents.filter { it.id != keepDocId }.forEach { refs[it.reference.path] = it.reference }
                } catch (_: Exception) {}
                try {
                    val byCreatorUid = awaitTask(db.collection("stories").whereEqualTo("creatorUid", uid).get())
                    byCreatorUid.documents.filter { it.id != keepDocId }.forEach { refs[it.reference.path] = it.reference }
                } catch (_: Exception) {}
                refs.values.forEach { ref ->
                    try { awaitTask(ref.delete()) } catch (_: Exception) {}
                }
            } catch (_: Exception) {}
        }
    }

    private fun reconcileContentWithUsers() {
        var photosChanged = false
        val updatedPhotos = personalPhotosState.value.map { photo ->
            val matched = resolveMatchedUser(photo.creatorUid, photo.creatorUsername) ?: return@map photo
            val nextUsername = matched.username.takeIf { it.isNotBlank() && it != "user" } ?: photo.creatorUsername
            val nextName = matched.name.takeIf { it.isNotBlank() } ?: photo.creatorName.ifBlank { nextUsername }
            val nextAvatar = ProfilePhotoUtils.normalizeRemotePhotoUrl(matched.profilePic)
            if (nextUsername != photo.creatorUsername || nextName != photo.creatorName || nextAvatar != photo.creatorAvatar) {
                photosChanged = true
                photo.copy(
                    creatorUsername = nextUsername,
                    creatorName = nextName,
                    creatorAvatar = nextAvatar
                )
            } else {
                photo
            }
        }
        if (photosChanged) {
            personalPhotosState.value = updatedPhotos
            savePersonalPhotosToPrefs()
        }
        selectedHomePost.value?.let { opened ->
            val matched = resolveMatchedUser(opened.creatorUid, opened.creatorUsername)
            if (matched != null) {
                val nextUsername = matched.username.takeIf { it.isNotBlank() && it != "user" } ?: opened.creatorUsername
                val nextName = matched.name.takeIf { it.isNotBlank() } ?: opened.creatorName.ifBlank { nextUsername }
                val nextAvatar = ProfilePhotoUtils.normalizeRemotePhotoUrl(matched.profilePic)
                if (nextUsername != opened.creatorUsername || nextName != opened.creatorName || nextAvatar != opened.creatorAvatar) {
                    selectedHomePost.value = opened.copy(
                        creatorUsername = nextUsername,
                        creatorName = nextName,
                        creatorAvatar = nextAvatar
                    )
                }
            }
        }

        fun reconcileReel(reel: ReelEntity): ReelEntity {
            val matched = resolveMatchedUser(reel.creatorUid, reel.creatorUsername)
            val nextUsername = matched?.username?.takeIf { it.isNotBlank() && it != "user" } ?: reel.creatorUsername
            val nextName = matched?.name?.takeIf { it.isNotBlank() } ?: reel.creatorName.ifBlank { nextUsername }
            val nextAvatar = if (matched != null) {
                ProfilePhotoUtils.normalizeRemotePhotoUrl(matched.profilePic)
            } else {
                reel.creatorProfilePic
            }
            val nextFollowing = isFollowingUser(nextUsername, reel.creatorUid)
            return if (nextUsername != reel.creatorUsername ||
                nextName != reel.creatorName ||
                nextAvatar != reel.creatorProfilePic ||
                nextFollowing != reel.isFollowingCreator
            ) {
                reel.copy(
                    creatorUsername = nextUsername,
                    creatorName = nextName,
                    creatorProfilePic = nextAvatar,
                    isFollowingCreator = nextFollowing
                )
            } else {
                reel
            }
        }

        cachedRemoteReels = cachedRemoteReels.map(::reconcileReel)
        cachedRemoteVideos = cachedRemoteVideos.map(::reconcileReel)
        var reelsChanged = false
        val updatedReels = _reelsState.value.map { reel ->
            val reconciled = reconcileReel(reel)
            if (reconciled != reel) reelsChanged = true
            reconciled
        }
        if (reelsChanged) {
            _reelsState.value = updatedReels
            saveReelsToPrefs()
        }
        selectedReelForPreview.value?.let { preview ->
            val reconciled = reconcileReel(preview)
            if (reconciled != preview) selectedReelForPreview.value = reconciled
        }

        var storiesChanged = false
        val updatedStories = allStories.value.map { story ->
            val uid = story.userId.ifBlank { story.creatorUid }
            val matched = resolveMatchedUser(uid, story.ownerUsername) ?: return@map story
            val nextUsername = matched.username.takeIf { it.isNotBlank() && it != "user" } ?: story.ownerUsername
            val nextName = matched.name.takeIf { it.isNotBlank() } ?: story.ownerName.ifBlank { nextUsername }
            val nextAvatar = ProfilePhotoUtils.normalizeRemotePhotoUrl(matched.profilePic)
            if (nextUsername != story.ownerUsername || nextName != story.ownerName || nextAvatar != story.ownerAvatar) {
                storiesChanged = true
                story.copy(
                    ownerUsername = nextUsername,
                    ownerName = nextName,
                    ownerAvatar = nextAvatar
                )
            } else {
                story
            }
        }
        if (storiesChanged) {
            allStories.value = updatedStories
            saveStoriesToPrefs()
        }
        currentStoryState.value?.let { activeStory ->
            val uid = activeStory.userId.ifBlank { activeStory.creatorUid }
            val matched = resolveMatchedUser(uid, activeStory.ownerUsername)
            if (matched != null) {
                val nextUsername = matched.username.takeIf { it.isNotBlank() && it != "user" } ?: activeStory.ownerUsername
                val nextName = matched.name.takeIf { it.isNotBlank() } ?: activeStory.ownerName.ifBlank { nextUsername }
                val nextAvatar = ProfilePhotoUtils.normalizeRemotePhotoUrl(matched.profilePic)
                if (nextUsername != activeStory.ownerUsername || nextName != activeStory.ownerName || nextAvatar != activeStory.ownerAvatar) {
                    currentStoryState.value = activeStory.copy(
                        ownerUsername = nextUsername,
                        ownerName = nextName,
                        ownerAvatar = nextAvatar
                    )
                }
            }
        }

        var homeCommentsChanged = false
        val updatedHomeComments = homePostComments.value.mapValues { (_, list) ->
            list.map { c ->
                val matched = resolveMatchedUser(c.userUid, c.username) ?: return@map c
                val nextUsername = matched.username.takeIf { it.isNotBlank() && it != "user" } ?: c.username
                val nextName = matched.name.takeIf { it.isNotBlank() } ?: c.displayName
                val nextAvatar = ProfilePhotoUtils.normalizeRemotePhotoUrl(matched.profilePic)
                if (nextUsername != c.username || nextName != c.displayName || nextAvatar != c.userAvatar) {
                    homeCommentsChanged = true
                    c.copy(username = nextUsername, displayName = nextName, userAvatar = nextAvatar)
                } else c
            }
        }
        if (homeCommentsChanged) {
            homePostComments.value = updatedHomeComments
            saveHomeCommentsToPrefs()
        }

        var reelCommentsChanged = false
        val updatedReelComments = reelCommentsByReelId.value.mapValues { (_, list) ->
            list.map { c ->
                val matched = resolveMatchedUser(c.userUid, c.username) ?: return@map c
                val nextUsername = matched.username.takeIf { it.isNotBlank() && it != "user" } ?: c.username
                val nextName = matched.name.takeIf { it.isNotBlank() } ?: c.displayName
                val nextAvatar = ProfilePhotoUtils.normalizeRemotePhotoUrl(matched.profilePic)
                if (nextUsername != c.username || nextName != c.displayName || nextAvatar != c.userAvatar) {
                    reelCommentsChanged = true
                    c.copy(username = nextUsername, displayName = nextName, userAvatar = nextAvatar)
                } else c
            }
        }
        if (reelCommentsChanged) {
            reelCommentsByReelId.value = updatedReelComments
            activeCommentsReelId?.let { activeId ->
                activeReelComments.value = updatedReelComments[activeId].orEmpty()
            }
            saveReelCommentsToPrefs()
        }

        var notifsChanged = false
        val updatedNotifs = notifications.value.map { n ->
            if (n.type == "admin_message" || n.type == "broadcast") return@map n
            val matched = resolveMatchedUser(n.senderUid, n.username)
            val nextUsername = matched?.username?.takeIf { it.isNotBlank() && it != "user" } ?: n.username
            val nextName = matched?.name?.takeIf { it.isNotBlank() } ?: n.senderName.ifBlank { nextUsername }
            val nextAvatar = if (matched != null) ProfilePhotoUtils.normalizeRemotePhotoUrl(matched.profilePic) else n.userAvatarUrl
            val nextFollowBack = isFollowingUser(nextUsername, n.senderUid) || n.isFollowingBack
            if (nextUsername != n.username || nextName != n.senderName || nextAvatar != n.userAvatarUrl || nextFollowBack != n.isFollowingBack) {
                notifsChanged = true
                n.copy(
                    username = nextUsername,
                    senderName = nextName,
                    userAvatarUrl = nextAvatar,
                    isFollowingBack = nextFollowBack
                )
            } else n
        }
        if (notifsChanged) {
            notifications.value = updatedNotifs
        }

        val currentSearchQuery = searchQuery.value
        if (currentSearchQuery.isNotBlank()) {
            searchResultUsers.value = allUsers.value.filter {
                it.username.contains(currentSearchQuery, ignoreCase = true) ||
                    it.name.contains(currentSearchQuery, ignoreCase = true)
            }
        }
    }

    private fun resolveCurrentUserRemotePhotoUrl(): String {
        val currentProfilePic = _profileState.value.profilePic
        val authPhotoUrl = try {
            auth.currentUser?.photoUrl?.toString()
        } catch (_: Throwable) {
            null
        }
        return ProfilePhotoUtils.resolveAvatarFromFirestoreFields(
            photoURL = currentProfilePic,
            profilePic = authPhotoUrl,
            avatar = null
        )
    }

    private fun normalizeProfileImageToUprightJpegBytes(
        rawBytes: ByteArray,
        maxDim: Int = 1024
    ): ByteArray? {
        if (rawBytes.isEmpty()) return null
        return try {
            val exifOrientation = try {
                java.io.ByteArrayInputStream(rawBytes).use { exifIn ->
                    android.media.ExifInterface(exifIn).getAttributeInt(
                        android.media.ExifInterface.TAG_ORIENTATION,
                        android.media.ExifInterface.ORIENTATION_NORMAL
                    )
                }
            } catch (_: Throwable) {
                android.media.ExifInterface.ORIENTATION_NORMAL
            }

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)

            var uprightBitmap: Bitmap? = if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                var sampleSize = 1
                while (bounds.outWidth / sampleSize > maxDim * 2 || bounds.outHeight / sampleSize > maxDim * 2) {
                    sampleSize *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                val rawBmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                if (rawBmp != null) {
                    val matrix = android.graphics.Matrix()
                    when (exifOrientation) {
                        android.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                        android.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                        android.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                        android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
                        android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
                        android.media.ExifInterface.ORIENTATION_TRANSPOSE -> {
                            matrix.postRotate(90f)
                            matrix.postScale(-1f, 1f)
                        }
                        android.media.ExifInterface.ORIENTATION_TRANSVERSE -> {
                            matrix.postRotate(270f)
                            matrix.postScale(-1f, 1f)
                        }
                    }
                    if (!matrix.isIdentity) {
                        val transformed = Bitmap.createBitmap(
                            rawBmp,
                            0,
                            0,
                            rawBmp.width,
                            rawBmp.height,
                            matrix,
                            true
                        )
                        if (transformed !== rawBmp) rawBmp.recycle()
                        transformed
                    } else {
                        rawBmp
                    }
                } else {
                    null
                }
            } else {
                null
            }

            if (uprightBitmap == null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                uprightBitmap = try {
                    val source = android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(rawBytes))
                    android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                        val w = info.size.width
                        val h = info.size.height
                        val longest = maxOf(w, h)
                        if (longest > maxDim && longest > 0) {
                            val scale = maxDim.toFloat() / longest.toFloat()
                            decoder.setTargetSize(
                                (w * scale).toInt().coerceAtLeast(1),
                                (h * scale).toInt().coerceAtLeast(1)
                            )
                        }
                    }
                } catch (_: Throwable) {
                    null
                }
            }

            val decoded = uprightBitmap ?: return null
            val longestSide = maxOf(decoded.width, decoded.height)
            val sizedBitmap = if (longestSide > maxDim && longestSide > 0) {
                val scale = maxDim.toFloat() / longestSide.toFloat()
                val targetW = (decoded.width * scale).toInt().coerceAtLeast(1)
                val targetH = (decoded.height * scale).toInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
                if (scaled !== decoded) decoded.recycle()
                scaled
            } else {
                decoded
            }

            val bitmapToCompress = if (sizedBitmap.hasAlpha()) {
                val opaque = Bitmap.createBitmap(
                    sizedBitmap.width,
                    sizedBitmap.height,
                    Bitmap.Config.ARGB_8888
                )
                val canvas = android.graphics.Canvas(opaque)
                canvas.drawColor(android.graphics.Color.WHITE)
                canvas.drawBitmap(sizedBitmap, 0f, 0f, null)
                sizedBitmap.recycle()
                opaque
            } else {
                sizedBitmap
            }

            val out = ByteArrayOutputStream()
            bitmapToCompress.compress(Bitmap.CompressFormat.JPEG, 90, out)
            bitmapToCompress.recycle()
            out.toByteArray().takeIf { it.isNotEmpty() }
        } catch (t: Throwable) {
            android.util.Log.w("YouSnapViewModel", "normalizeProfileImageToUprightJpegBytes skipped: ${t.message}")
            null
        }
    }

    suspend fun prepareNormalizedProfilePhotoUri(sourceUri: Uri): String = withContext(Dispatchers.IO) {
        try {
            val rawBytes = if (sourceUri.scheme.equals("file", ignoreCase = true) && !sourceUri.path.isNullOrBlank()) {
                File(sourceUri.path!!).inputStream().use { it.readBytes() }
            } else {
                app.contentResolver.openInputStream(sourceUri)?.use { it.readBytes() }
            }
            if (rawBytes == null || rawBytes.isEmpty()) {
                return@withContext sourceUri.toString()
            }
            val normalizedBytes = normalizeProfileImageToUprightJpegBytes(rawBytes)
                ?: return@withContext sourceUri.toString()

            app.cacheDir.listFiles { file ->
                file.name.startsWith("profile_preview_") && file.name.endsWith(".jpg")
            }?.forEach { oldFile ->
                try { oldFile.delete() } catch (_: Throwable) {}
            }

            val previewFile = File(app.cacheDir, "profile_preview_${System.currentTimeMillis()}.jpg")
            previewFile.writeBytes(normalizedBytes)
            if (previewFile.exists() && previewFile.length() > 0L) {
                Uri.fromFile(previewFile).toString()
            } else {
                sourceUri.toString()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            sourceUri.toString()
        }
    }

    private suspend fun uploadProfileImageToFirebaseStorage(
        uid: String,
        rawUriString: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val currentUser = auth.currentUser
        if (uid.isBlank() || currentUser == null || currentUser.uid != uid) {
            return@withContext Result.failure(
                IllegalStateException("Please sign in with your account before uploading a profile photo.")
            )
        }
        val trimmedUri = rawUriString.trim()
        if (trimmedUri.isBlank()) {
            return@withContext Result.failure(
                IllegalArgumentException("No profile photo selected.")
            )
        }
        val uri = if (trimmedUri.startsWith("/")) {
            Uri.fromFile(File(trimmedUri))
        } else {
            Uri.parse(trimmedUri)
        }

        val rawBytes = try {
            val stream = if (uri.scheme.equals("file", ignoreCase = true) && !uri.path.isNullOrBlank()) {
                File(uri.path!!).inputStream()
            } else {
                app.contentResolver.openInputStream(uri)
            }
            stream?.use { it.readBytes() }
        } catch (e: Exception) {
            return@withContext Result.failure(
                Exception("Could not read selected image file: ${e.localizedMessage ?: "Access denied"}", e)
            )
        }

        if (rawBytes == null || rawBytes.isEmpty()) {
            return@withContext Result.failure(
                Exception("Selected image file is empty or unreadable. Please choose another photo.")
            )
        }

        val uploadBytes = normalizeProfileImageToUprightJpegBytes(rawBytes) ?: rawBytes

        val metadata = StorageMetadata.Builder()
            .setContentType("image/jpeg")
            .build()

        suspend fun tryFirebaseBucket(storage: FirebaseStorage): Result<String> {
            return try {
                val storageRef = storage.reference.child("profile_images/$uid/avatar.jpg")
                val downloadUrl = withTimeoutOrNull(30_000L) {
                    val uploadSnap = awaitTask(storageRef.putBytes(uploadBytes, metadata))
                    val targetRef = uploadSnap.metadata?.reference ?: storageRef
                    awaitTask(targetRef.downloadUrl).toString().trim()
                } ?: return Result.failure(
                    Exception("Profile photo upload timed out. Please check your internet connection and try again.")
                )
                val normalized = ProfilePhotoUtils.normalizeRemotePhotoUrl(downloadUrl)
                if (normalized.isBlank()) {
                    Result.failure(Exception("Firebase Storage did not return a valid https:// download URL."))
                } else {
                    Result.success(normalized)
                }
            } catch (e: StorageException) {
                Result.failure(e)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

        // 1. Try default Firebase Storage bucket (from google-services.json)
        val primaryResult = tryFirebaseBucket(FirebaseStorage.getInstance())
        if (primaryResult.isSuccess) return@withContext primaryResult

        val primaryErr = primaryResult.exceptionOrNull()
        val primaryStorageCode = (primaryErr as? StorageException)?.errorCode

        // 2. If default bucket (.firebasestorage.app) returned 404 / bucket missing, try .appspot.com
        if (primaryStorageCode == StorageException.ERROR_OBJECT_NOT_FOUND ||
            primaryStorageCode == StorageException.ERROR_BUCKET_NOT_FOUND ||
            primaryStorageCode == StorageException.ERROR_PROJECT_NOT_FOUND
        ) {
            val appspotBucket = try {
                val projectId = com.google.firebase.FirebaseApp.getInstance().options.projectId
                    ?.takeIf { it.isNotBlank() } ?: "yousnap-app"
                tryFirebaseBucket(FirebaseStorage.getInstance("gs://$projectId.appspot.com"))
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (appspotBucket.isSuccess) return@withContext appspotBucket
        }

        // 3. If Firebase Storage is not provisioned/enabled on the Firebase project (e.g. HTTP 404
        //    "Object does not exist at location." / bucket not found / unconfigured rules),
        //    upload the avatar through the authenticated Supabase Storage + Cloudflare Worker pipeline.
        val primaryMsg = primaryErr?.message.orEmpty()
        val shouldTrySupabaseFallback = (primaryErr is StorageException && (
            primaryStorageCode == StorageException.ERROR_OBJECT_NOT_FOUND ||
                primaryStorageCode == StorageException.ERROR_BUCKET_NOT_FOUND ||
                primaryStorageCode == StorageException.ERROR_PROJECT_NOT_FOUND ||
                primaryStorageCode == StorageException.ERROR_NOT_AUTHORIZED ||
                primaryStorageCode == StorageException.ERROR_NOT_AUTHENTICATED
            )) ||
            primaryMsg.contains("does not exist", ignoreCase = true) ||
            primaryMsg.contains("not found", ignoreCase = true) ||
            primaryMsg.contains("404", ignoreCase = true)

        if (shouldTrySupabaseFallback) {
            android.util.Log.w(
                "YouSnapViewModel",
                "Firebase Storage unavailable (code=$primaryStorageCode: ${primaryErr?.message}); uploading avatar via Supabase Storage fallback"
            )
            val safeUid = uid.replace(Regex("[^a-zA-Z0-9_-]"), "").ifEmpty { "user" }.take(32)
            val avatarFilename = "avatar__${safeUid}__${System.currentTimeMillis()}.jpg"
            val tempFile = File(app.cacheDir, avatarFilename)
            try {
                tempFile.writeBytes(uploadBytes)
                val supabaseResult = supabaseRepository.uploadFile(
                    file = tempFile,
                    filename = avatarFilename,
                    contentType = "image/jpeg"
                )
                val normalizedSupabaseUrl = ProfilePhotoUtils.normalizeRemotePhotoUrl(supabaseResult.fileUrl)
                if (supabaseResult.isSuccess && normalizedSupabaseUrl.isNotBlank()) {
                    return@withContext Result.success(normalizedSupabaseUrl)
                }
                val fallbackMsg = supabaseResult.errorMessage?.takeIf { it.isNotBlank() }
                    ?: primaryErr?.localizedMessage
                    ?: "Profile photo upload failed. Please try again."
                return@withContext Result.failure(Exception(fallbackMsg))
            } catch (e: Exception) {
                return@withContext Result.failure(
                    Exception(
                        "Profile photo upload failed: ${e.localizedMessage ?: primaryErr?.localizedMessage ?: "Please try again."}",
                        e
                    )
                )
            } finally {
                runCatching { tempFile.delete() }
            }
        }

        val finalDetail = when (primaryStorageCode) {
            StorageException.ERROR_NOT_AUTHENTICATED,
            StorageException.ERROR_NOT_AUTHORIZED ->
                "Storage permission denied. Please sign in again or check Firebase Storage rules."
            StorageException.ERROR_RETRY_LIMIT_EXCEEDED ->
                "Network timeout while uploading photo. Please try again."
            else -> primaryErr?.localizedMessage ?: "Firebase Storage upload failed."
        }
        return@withContext Result.failure(Exception(finalDetail, primaryErr))
    }

    fun fetchAllUsers() {
        try {
            if (usersCollectionListener == null) {
                startListeningToUsers()
            }
            db.collection("users").limit(500).get(com.google.firebase.firestore.Source.SERVER)
                .addOnSuccessListener { snapshot ->
                    val users = snapshot.documents.mapNotNull { doc ->
                        val docStatus = doc.getString("status")?.trim().orEmpty()
                        val isDeletedUser = doc.getBoolean("isDeleted") == true ||
                            doc.getBoolean("deleted") == true ||
                            docStatus.equals("Deleted", ignoreCase = true)
                        if (isDeletedUser) {
                            userProfileByUidMap.remove(doc.id)
                            return@mapNotNull null
                        }
                        val user = extractUserProfileFromDoc(doc)
                        updateUserMonetizationStatusCache(doc, user)
                        if (user != null) {
                            registerResolvedUser(doc.id, user, doc.getBoolean("isPrivateAccount"))
                        }
                        user
                    }
                    usersByUid.value = userProfileByUidMap.toMap()
                    allUsers.value = users
                    reconcileContentWithUsers()
                }
                .addOnFailureListener {
                    db.collection("users").limit(500).get().addOnSuccessListener { snapshot ->
                        val users = snapshot.documents.mapNotNull { doc ->
                            val docStatus = doc.getString("status")?.trim().orEmpty()
                            val isDeletedUser = doc.getBoolean("isDeleted") == true ||
                                doc.getBoolean("deleted") == true ||
                                docStatus.equals("Deleted", ignoreCase = true)
                            if (isDeletedUser) return@mapNotNull null
                            val user = extractUserProfileFromDoc(doc)
                            updateUserMonetizationStatusCache(doc, user)
                            if (user != null) {
                                registerResolvedUser(doc.id, user, doc.getBoolean("isPrivateAccount"))
                            }
                            user
                        }
                        usersByUid.value = userProfileByUidMap.toMap()
                        allUsers.value = users
                        reconcileContentWithUsers()
                    }
                }
        } catch (e: Throwable) {
            android.util.Log.e("YouSnapViewModel", "fetchAllUsers safe: ${e.message}")
        }
    }

    fun stopListeningToTargetUserProfile() {
        targetUserListener?.remove()
        targetUserListener = null
        targetUserListenedUid = null
    }

    fun startListeningToTargetUserProfile(username: String, knownUid: String = "") {
        val cleanUsername = username.trim().removePrefix("@").trim()
        val initialUid = knownUid.trim().ifBlank { resolveUserUid(cleanUsername) }
        try {
            fun applyTargetDoc(doc: DocumentSnapshot) {
                if (!doc.exists()) return
                val docStatus = doc.getString("status")?.trim().orEmpty()
                val isDeletedUser = doc.getBoolean("isDeleted") == true ||
                    doc.getBoolean("deleted") == true ||
                    docStatus.equals("Deleted", ignoreCase = true)
                if (isDeletedUser) return
                val user = extractUserProfileFromDoc(doc) ?: return
                updateUserMonetizationStatusCache(doc, user)
                registerResolvedUser(doc.id, user, doc.getBoolean("isPrivateAccount"))
                usersByUid.value = userProfileByUidMap.toMap()
                val updatedMap = userProfileByUidMap.values.toList()
                val existingOthers = allUsers.value.filterNot { existing ->
                    val existingUid = resolveUserUid(existing.username)
                    (existingUid.isNotBlank() && existingUid == doc.id) ||
                        existing.username.trim().equals(user.username.trim(), ignoreCase = true) ||
                        (cleanUsername.isNotBlank() && existing.username.trim().equals(cleanUsername, ignoreCase = true))
                }
                allUsers.value = (existingOthers + user).distinctBy {
                    resolveUserUid(it.username).ifBlank { it.username.lowercase() }
                }.ifEmpty { updatedMap }
                reconcileContentWithUsers()
            }

            fun attachDocListener(uid: String) {
                if (uid.isBlank()) return
                if (targetUserListenedUid != uid || targetUserListener == null) {
                    targetUserListener?.remove()
                    targetUserListenedUid = uid
                    targetUserListener = db.collection("users").document(uid)
                        .addSnapshotListener { snap, _ ->
                            if (snap != null && snap.exists()) {
                                applyTargetDoc(snap)
                            }
                        }
                }
                db.collection("users").document(uid).get(com.google.firebase.firestore.Source.SERVER)
                    .addOnSuccessListener { doc -> applyTargetDoc(doc) }
                    .addOnFailureListener {
                        db.collection("users").document(uid).get().addOnSuccessListener { doc -> applyTargetDoc(doc) }
                    }
            }

            if (initialUid.isNotBlank()) {
                attachDocListener(initialUid)
            } else if (cleanUsername.isNotBlank()) {
                viewModelScope.launch(Dispatchers.IO) {
                    var resolvedUid = ""
                    try {
                        val mapDoc = withTimeoutOrNull(4000L) {
                            awaitTask(db.collection("usernames").document(cleanUsername.lowercase()).get())
                        }
                        resolvedUid = mapDoc?.getString("uid")?.trim().orEmpty()
                    } catch (_: Exception) {}

                    if (resolvedUid.isBlank()) {
                        val queries = listOf(
                            db.collection("users").whereEqualTo("usernameLower", cleanUsername.lowercase()).limit(1),
                            db.collection("users").whereEqualTo("username", cleanUsername).limit(1),
                            db.collection("users").whereEqualTo("username", cleanUsername.lowercase()).limit(1)
                        )
                        for (q in queries) {
                            try {
                                val snap = withTimeoutOrNull(4000L) { awaitTask(q.get(com.google.firebase.firestore.Source.SERVER)) }
                                    ?: withTimeoutOrNull(4000L) { awaitTask(q.get()) }
                                val doc = snap?.documents?.firstOrNull()
                                if (doc != null) {
                                    resolvedUid = doc.id
                                    withContext(Dispatchers.Main) { applyTargetDoc(doc) }
                                    break
                                }
                            } catch (_: Exception) {}
                        }
                    }

                    if (resolvedUid.isBlank()) {
                        try {
                            val allSnap = withTimeoutOrNull(5000L) {
                                awaitTask(db.collection("users").limit(500).get(com.google.firebase.firestore.Source.SERVER))
                            }
                            val matchedDoc = allSnap?.documents?.firstOrNull { d ->
                                d.getString("username")?.trim()?.removePrefix("@")
                                    .equals(cleanUsername, ignoreCase = true)
                            }
                            if (matchedDoc != null) {
                                resolvedUid = matchedDoc.id
                                withContext(Dispatchers.Main) { applyTargetDoc(matchedDoc) }
                            }
                        } catch (_: Exception) {}
                    }

                    if (resolvedUid.isNotBlank()) {
                        withContext(Dispatchers.Main) { attachDocListener(resolvedUid) }
                    }
                }
            }
        } catch (e: Throwable) {
            android.util.Log.w("YouSnapViewModel", "startListeningToTargetUserProfile safe: ${e.message}")
        }
    }

    fun fetchTargetUserProfile(username: String, knownUid: String = "") {
        startListeningToTargetUserProfile(username, knownUid)
    }

    private fun listenToAuthChanges() {
        try {
            hadSignedInFirebaseUser = auth.currentUser != null
            auth.addAuthStateListener { firebaseAuth ->
                if (isPasswordResetInProgress) {
                    return@addAuthStateListener
                }
                val user = firebaseAuth.currentUser
                currentUser.value = user
                AdMobRevenueTracker.setFallbackViewerUid(activeUserUid())
                if (user != null) {
                    if (prefs.getBoolean("pending_logout_signout", false) ||
                        isAccountCreationInProgress ||
                        isManualLogoutInProgress ||
                        isHandlingAccountDeletion
                    ) {
                        return@addAuthStateListener
                    }
                    hadSignedInFirebaseUser = true
                    val hasGoogleProvider = user.providerData.any { it.providerId == GoogleAuthProvider.PROVIDER_ID }
                    val userEmail = user.email?.trim()?.lowercase().orEmpty()
                    if (hasGoogleProvider && userEmail.isNotBlank()) {
                        recordRegisteredGoogleEmail(userEmail)
                    }
                    fetchAndSyncUserProfile()
                    startListeningToFeedAndContent()
                    refreshHomeFeed(showIndicator = false)
                    loadFollowingFromFirestore()
                    startListeningToNotifications()
                    startListeningToAccountStatus()
                    registerCurrentDeviceSession(uidOverride = user.uid, isFreshLogin = false)
                    startListeningToLoginSessions()
                    startListeningToMonetizationStatus()
                    syncFcmToken()
                } else if (hadSignedInFirebaseUser &&
                    !isManualLogoutInProgress &&
                    !isAccountCreationInProgress &&
                    !isHandlingAccountDeletion &&
                    !isPasswordResetInProgress
                ) {
                    hadSignedInFirebaseUser = false
                    val screen = _currentScreen.value
                    val isAuthenticatedUi = screen !is Screen.Splash &&
                        screen !is Screen.Login &&
                        screen !is Screen.ForgotPassword
                    if (isAuthenticatedUi) {
                        val staleUid = prefs.getString("active_user_uid", null)
                        handleRemoteAccountDeleted(staleUid, "Your account has been deleted.")
                    }
                }
            }
        } catch (e: Throwable) {
            android.util.Log.e("YouSnapViewModel", "listenToAuthChanges safe: ${e.message}")
        }
    }

    fun activeUserUid(): String? {
        return auth.currentUser?.uid ?: prefs.getString("active_user_uid", null)?.takeIf { it.isNotBlank() }
    }

    private fun emailPrefsKey(email: String): String {
        return "profile_by_email_" + email.trim().lowercase().replace(Regex("[^a-z0-9]"), "_")
    }

    private fun uidPrefsKey(uid: String): String {
        return "profile_by_uid_" + uid.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_")
    }

    private fun saveProfileToPrefs(profile: ProfileEntity, uid: String? = null) {
        try {
            val cleanProfilePic = ProfilePhotoUtils.normalizeRemotePhotoUrl(profile.profilePic)
            val obj = JSONObject().apply {
                put("id", profile.id)
                put("name", profile.name)
                put("username", profile.username)
                put("bio", profile.bio)
                put("profilePic", cleanProfilePic)
                put("category", profile.category)
                put("hiddenStoryFrom", profile.hiddenStoryFrom)
                put("email", profile.email)
                put("isPinEnabled", profile.isPinEnabled)
                put("appPin", profile.appPin)
                put("followersCount", profile.followersCount)
                put("followingCount", profile.followingCount)
                put("postCount", profile.postCount)
                put("videoViewsCount", profile.videoViewsCount)
                put("photoUploadsCount", profile.photoUploadsCount)
                put("storiesUploadedCount", profile.storiesUploadedCount)
                put("monetizationStatus", profile.monetizationStatus)
            }
            val json = obj.toString()
            val editor = prefs.edit()
            if (profile.email.isNotBlank()) {
                editor.putString(emailPrefsKey(profile.email), json)
                editor.putString("active_user_email", profile.email.trim().lowercase())
            }
            if (!uid.isNullOrBlank()) {
                editor.putString(uidPrefsKey(uid), json)
                editor.putString("active_user_uid", uid)
            }
            editor.apply()
        } catch (e: Exception) {
            android.util.Log.w("YouSnapViewModel", "saveProfileToPrefs notice: ${e.message}")
        }
    }

    private fun loadProfileFromPrefs(uid: String?, email: String?): ProfileEntity? {
        val candidates = listOfNotNull(
            email?.takeIf { it.isNotBlank() }?.let { prefs.getString(emailPrefsKey(it), null) },
            uid?.takeIf { it.isNotBlank() }?.let { prefs.getString(uidPrefsKey(it), null) }
        )
        for (raw in candidates) {
            try {
                val obj = JSONObject(raw)
                return ProfileEntity(
                    id = obj.optInt("id", 1),
                    name = obj.optString("name", "User"),
                    username = obj.optString("username", "user"),
                    bio = obj.optString("bio", ""),
                    profilePic = ProfilePhotoUtils.normalizeRemotePhotoUrl(obj.optString("profilePic", "")),
                    category = obj.optString("category", "Digital Creator"),
                    hiddenStoryFrom = obj.optString("hiddenStoryFrom", ""),
                    email = obj.optString("email", ""),
                    isPinEnabled = obj.optBoolean("isPinEnabled", false),
                    appPin = obj.optString("appPin", ""),
                    followersCount = obj.optInt("followersCount", 0),
                    followingCount = obj.optInt("followingCount", 0),
                    postCount = obj.optInt("postCount", 0),
                    videoViewsCount = obj.optInt("videoViewsCount", 0),
                    photoUploadsCount = obj.optInt("photoUploadsCount", 0),
                    storiesUploadedCount = obj.optInt("storiesUploadedCount", 0),
                    monetizationStatus = normalizeMonetizationStatus(obj.optString("monetizationStatus", "Not Eligible"))
                )
            } catch (_: Exception) {}
        }
        return null
    }

    private fun restoreCachedProfileImmediate() {
        val uid = auth.currentUser?.uid ?: prefs.getString("active_user_uid", null)
        val email = auth.currentUser?.email ?: prefs.getString("active_user_email", null)
        if (!uid.isNullOrBlank()) {
            restoreCachedFollowingImmediate(uid)
        }
        val cached = loadProfileFromPrefs(uid, email)
        if (cached != null) {
            val migratedPin = if (cached.appPin.isNotBlank() && !SecurityUtils.isHashedPin(cached.appPin)) {
                SecurityUtils.hashPin(cached.appPin)
            } else cached.appPin
            val normalizedCached = if (migratedPin != cached.appPin) {
                cached.copy(appPin = migratedPin).also { saveProfileToPrefs(it, uid) }
            } else cached
            val normalizedPin = normalizedCached.appPin.trim()
            val normalizedPinEnabled = normalizedCached.isPinEnabled && normalizedPin.isNotBlank()
            val finalCached = normalizedCached.copy(
                appPin = if (normalizedPinEnabled) normalizedPin else "",
                isPinEnabled = normalizedPinEnabled
            )
            _profileState.value = finalCached
            if (!uid.isNullOrBlank()) {
                registerResolvedUser(uid, finalCached)
                usersByUid.value = userProfileByUidMap.toMap()
            }
            _settingsState.value = _settingsState.value.copy(
                appPin = finalCached.appPin,
                isPinEnabled = finalCached.isPinEnabled
            )
            myFollowersCount.value = finalCached.followersCount
            myFollowingCount.value = finalCached.followingCount
            monetizationStatus.value = normalizeMonetizationStatus(finalCached.monetizationStatus)
            loadProfileVisitsFromPrefs()
            recalculateCreatorStats()
        }
    }

    fun fetchAndSyncUserProfile() {
        try {
            if (isAccountCreationInProgress || isManualLogoutInProgress || isHandlingAccountDeletion || isPasswordResetInProgress) return
            val uid = activeUserUid() ?: return
            val email = auth.currentUser?.email ?: prefs.getString("active_user_email", null)
            loadProfileFromPrefs(uid, email)?.let { cached ->
                if (!isPinMutationInFlight()) {
                    _profileState.value = cached
                    _settingsState.value = _settingsState.value.copy(
                        appPin = cached.appPin,
                        isPinEnabled = cached.isPinEnabled && cached.appPin.isNotBlank()
                    )
                }
                myFollowersCount.value = cached.followersCount
                myFollowingCount.value = cached.followingCount
                monetizationStatus.value = normalizeMonetizationStatus(cached.monetizationStatus)
                loadProfileVisitsFromPrefs()
                recalculateCreatorStats()
            }
            val applySyncedDoc: (DocumentSnapshot) -> Unit = { doc ->
                if (doc.exists()) {
                    latestMonetizationUserDoc = doc
                    val profile = extractUserProfileFromDoc(doc)
                    val remoteLink = doc.getString("profileLink").orEmpty()
                    val expectedLink = DeepLinkHelper.buildProfileUrl(uid)
                    if (remoteLink.isBlank() && sessionBackfilledProfileLinkUids.add(uid)) {
                        db.collection("users").document(uid)
                            .set(mapOf("profileLink" to expectedLink), SetOptions.merge())
                    }
                    profileLinkByUid[uid] = remoteLink.ifBlank { expectedLink }
                    if (profile != null) {
                        val authPhotoUrl = ProfilePhotoUtils.normalizeRemotePhotoUrl(auth.currentUser?.photoUrl?.toString())
                        val resolvedPhoto = ProfilePhotoUtils.resolveAvatarFromFirestoreFields(
                            photoURL = doc.getString("photoURL"),
                            profilePic = doc.getString("profilePic"),
                            avatar = doc.getString("avatar"),
                            authPhotoUrl = authPhotoUrl
                        )
                        val docPhotoUrl = ProfilePhotoUtils.normalizeRemotePhotoUrl(doc.getString("photoURL"))
                        val docProfilePic = ProfilePhotoUtils.normalizeRemotePhotoUrl(doc.getString("profilePic"))
                        val docAvatar = ProfilePhotoUtils.normalizeRemotePhotoUrl(doc.getString("avatar"))
                        val hasLocalDirtyField =
                            ProfilePhotoUtils.isLocalImageReference(doc.getString("photoURL")) ||
                            ProfilePhotoUtils.isLocalImageReference(doc.getString("profilePic")) ||
                            ProfilePhotoUtils.isLocalImageReference(doc.getString("avatar")) ||
                            doc.getString("profilePic").equals("avatar_default", ignoreCase = true)

                        if (auth.currentUser?.uid == uid &&
                            ((resolvedPhoto.isNotBlank() && (docPhotoUrl != resolvedPhoto || docProfilePic != resolvedPhoto || docAvatar != resolvedPhoto)) || hasLocalDirtyField)
                        ) {
                            db.collection("users").document(uid)
                                .set(ProfilePhotoUtils.buildAvatarFieldsMap(resolvedPhoto), SetOptions.merge())
                        }

                        if (profile.username.isNotBlank()) {
                            userUidByUsername[profile.username.trim().lowercase()] = uid
                            usernameByUid[uid] = profile.username.trim()
                        }
                        val rawResolvedProfile = profile.copy(
                            profilePic = resolvedPhoto,
                            monetizationStatus = resolveMonetizationStatusFromDocs(doc, latestMonetizationRequestDocs)
                        )
                        val preserveLocalPin = isPinMutationInFlight()
                        val effectiveRawPin = if (preserveLocalPin) _profileState.value.appPin else rawResolvedProfile.appPin
                        val effectiveRawPinEnabled = if (preserveLocalPin) _profileState.value.isPinEnabled else rawResolvedProfile.isPinEnabled
                        val shouldMigratePin = !preserveLocalPin &&
                            effectiveRawPin.isNotBlank() &&
                            !SecurityUtils.isHashedPin(effectiveRawPin)
                        val finalPinHash = if (shouldMigratePin) {
                            SecurityUtils.hashPin(effectiveRawPin)
                        } else {
                            effectiveRawPin
                        }
                        if (shouldMigratePin && auth.currentUser?.uid == uid) {
                            db.collection("users").document(uid)
                                .set(mapOf("appPin" to finalPinHash, "isPinEnabled" to effectiveRawPinEnabled, "pinEnabled" to effectiveRawPinEnabled), SetOptions.merge())
                        }
                        val resolvedProfile = rawResolvedProfile.copy(
                            appPin = if (effectiveRawPinEnabled && finalPinHash.isNotBlank()) finalPinHash else "",
                            isPinEnabled = effectiveRawPinEnabled && finalPinHash.isNotBlank()
                        )

                        registerResolvedUser(uid, resolvedProfile, doc.getBoolean("isPrivateAccount"))
                        usersByUid.value = userProfileByUidMap.toMap()
                        _profileState.value = resolvedProfile
                        _settingsState.value = _settingsState.value.copy(
                            appPin = resolvedProfile.appPin,
                            isPinEnabled = resolvedProfile.isPinEnabled
                        )
                        myFollowersCount.value = resolvedProfile.followersCount
                        myFollowingCount.value = resolvedProfile.followingCount
                        monetizationStatus.value = resolvedProfile.monetizationStatus
                        saveProfileToPrefs(resolvedProfile, uid)
                        loadProfileVisitsFromPrefs()
                        recalculateCreatorStats()
                        reconcileContentWithUsers()

                        val activeScreen = _currentScreen.value
                        val isInAuthenticatedContent = activeScreen !is Screen.Splash &&
                            activeScreen !is Screen.Login &&
                            activeScreen !is Screen.ForgotPassword &&
                            activeScreen !is Screen.PinLock
                        if (!preserveLocalPin && !doc.metadata.isFromCache) {
                            if (requiresSecurityPinForProfile(resolvedProfile)) {
                                if (isPinUnlockPendingForUid(uid)) {
                                    if (!isPinUnlockedForSession && isInAuthenticatedContent) {
                                        clearAndNavigateTo(Screen.PinLock)
                                    }
                                } else {
                                    isPinUnlockedForSession = true
                                    if (activeScreen is Screen.PinLock) {
                                        clearAndNavigateTo(Screen.Home)
                                    }
                                }
                            } else {
                                setPinUnlockPendingForUid(uid, false)
                                isPinUnlockedForSession = true
                                if (activeScreen is Screen.PinLock) {
                                    clearAndNavigateTo(Screen.Home)
                                }
                            }
                        }

                        val currentAuthUid = auth.currentUser?.uid
                        val cleanLower = resolvedProfile.username.trim().lowercase()
                        if (currentAuthUid == uid) {
                            val backfillMap = mutableMapOf<String, Any>()
                            if (doc.getString("uid").isNullOrBlank()) backfillMap["uid"] = uid
                            if (doc.getString("userId").isNullOrBlank()) backfillMap["userId"] = uid
                            if (cleanLower.isNotBlank() && doc.getString("usernameLower").isNullOrBlank()) {
                                backfillMap["usernameLower"] = cleanLower
                            }
                            if (backfillMap.isNotEmpty()) {
                                db.collection("users").document(uid).set(backfillMap, SetOptions.merge())
                            }
                            if (cleanLower.isNotBlank()) {
                                viewModelScope.launch(Dispatchers.IO) {
                                    claimUsernameIndex(
                                        uid = uid,
                                        username = resolvedProfile.username.trim(),
                                        email = resolvedProfile.email
                                    )
                                }
                            }
                        }
                    }
                } else {
                    val currentAuthUid = auth.currentUser?.uid
                    if (currentAuthUid == uid &&
                        !isPasswordResetInProgress &&
                        !isHandlingAccountDeletion &&
                        !isAccountCreationInProgress &&
                        !prefs.getBoolean("pending_logout_signout", false)
                    ) {
                        viewModelScope.launch {
                            val current = _profileState.value
                            val authEmail = auth.currentUser?.email?.trim()?.lowercase().orEmpty()
                            val authName = auth.currentUser?.displayName?.trim().orEmpty()
                            val resolvedEmail = current.email.ifBlank { authEmail }
                            val fallbackBase = resolvedEmail.substringBefore("@").lowercase()
                                .replace(Regex("[^a-z0-9_]"), "")
                                .ifEmpty { "user" }
                                .take(40)
                            val desiredUsername = current.username.takeIf { it.isNotBlank() && it != "user" }
                                ?: fallbackBase
                            val uniqueUsername = resolveAvailableUsername(desiredUsername, uid)
                            val baseProfile = current.copy(
                                id = if (current.id == 0 || current.id == 1) uid.hashCode() else current.id,
                                name = current.name.takeIf { it.isNotBlank() && it != "User" }
                                    ?: authName.ifBlank { uniqueUsername },
                                username = uniqueUsername,
                                email = resolvedEmail,
                                isPinEnabled = false,
                                appPin = ""
                            )
                            try {
                                withContext(Dispatchers.IO) {
                                    awaitTask(db.collection("users").document(uid).set(buildUserDocMap(baseProfile, uid), SetOptions.merge()))
                                    claimUsernameIndex(uid, uniqueUsername, resolvedEmail)
                                }
                                registerResolvedUser(uid, baseProfile)
                                usersByUid.value = userProfileByUidMap.toMap()
                                _profileState.value = baseProfile
                                _settingsState.value = _settingsState.value.copy(appPin = "", isPinEnabled = false)
                                setPinUnlockPendingForUid(uid, false)
                                isPinUnlockedForSession = true
                                saveProfileToPrefs(baseProfile, uid)
                            } catch (e: Exception) {
                                android.util.Log.w("YouSnapViewModel", "Create users/{uid} notice: ${e.message}")
                            }
                        }
                    }
                }
            }
            db.collection("users").document(uid).get(Source.SERVER)
                .addOnSuccessListener { serverDoc -> applySyncedDoc(serverDoc) }
                .addOnFailureListener {
                    db.collection("users").document(uid).get()
                        .addOnSuccessListener { cacheOrDefaultDoc -> applySyncedDoc(cacheOrDefaultDoc) }
                }
        } catch (e: Throwable) {
            android.util.Log.e("YouSnapViewModel", "fetchAndSyncUserProfile safe: ${e.message}")
        }
    }

    fun proceedFromSplash() {
        try {
            if (prefs.getBoolean("pending_logout_signout", false)) {
                try { auth.signOut() } catch (_: Throwable) {}
                prefs.edit().remove("pending_logout_signout").remove("active_user_email").remove("active_user_uid").apply()
                isPinUnlockedForSession = false
                _settingsState.value = _settingsState.value.copy(appPin = "", isPinEnabled = false)
                _profileState.value = ProfileEntity(name = "User", username = "user")
                clearAndNavigateTo(Screen.Login)
                return
            }
            val firebaseUser = auth.currentUser
            if (firebaseUser != null) {
                restoreCachedProfileImmediate()
                startListeningToAccountStatus()
                registerCurrentDeviceSession(uidOverride = firebaseUser.uid, isFreshLogin = false)
                startListeningToLoginSessions()
                if (isPinUnlockPendingForUid(firebaseUser.uid)) {
                    if (requiresSecurityPinForProfile(_profileState.value)) {
                        isPinUnlockedForSession = false
                        clearAndNavigateTo(Screen.PinLock)
                    } else {
                        isPinUnlockedForSession = false
                        viewModelScope.launch {
                            val serverDoc = withTimeoutOrNull(2_000L) {
                                try {
                                    awaitTask(db.collection("users").document(firebaseUser.uid).get(Source.SERVER))
                                } catch (_: Throwable) {
                                    null
                                }
                            }
                            val remoteProfile = serverDoc?.takeIf { it.exists() }?.let { extractUserProfileFromDoc(it) }
                            if (remoteProfile != null) {
                                registerResolvedUser(firebaseUser.uid, remoteProfile, serverDoc.getBoolean("isPrivateAccount"))
                                usersByUid.value = userProfileByUidMap.toMap()
                                _profileState.value = remoteProfile
                                _settingsState.value = _settingsState.value.copy(
                                    appPin = remoteProfile.appPin,
                                    isPinEnabled = remoteProfile.isPinEnabled
                                )
                                saveProfileToPrefs(remoteProfile, firebaseUser.uid)
                            }
                            val effectiveProfile = remoteProfile ?: _profileState.value
                            if (requiresSecurityPinForProfile(effectiveProfile)) {
                                isPinUnlockedForSession = false
                                clearAndNavigateTo(Screen.PinLock)
                            } else {
                                setPinUnlockPendingForUid(firebaseUser.uid, false)
                                isPinUnlockedForSession = true
                                clearAndNavigateTo(Screen.Home)
                            }
                        }
                    }
                } else {
                    isPinUnlockedForSession = true
                    clearAndNavigateTo(Screen.Home)
                }
            } else {
                prefs.edit().remove("active_user_email").remove("active_user_uid").apply()
                isPinUnlockedForSession = false
                _settingsState.value = _settingsState.value.copy(appPin = "", isPinEnabled = false)
                _profileState.value = ProfileEntity(name = "User", username = "user")
                clearAndNavigateTo(Screen.Login)
            }
        } catch (e: Throwable) {
            isPinUnlockedForSession = false
            clearAndNavigateTo(Screen.Login)
        }
    }

    fun openUserProfile(username: String, creatorUid: String = "") {
        val cleanUsername = username.trim().removePrefix("@")
        val cleanUid = creatorUid.trim()
        if (cleanUsername.isBlank() && cleanUid.isBlank()) return
        clearOpenedHomePost()
        if (isOwnedByCurrentUser(cleanUsername, cleanUid)) {
            navigateTo(Screen.Profile)
        } else {
            val displayUsername = cleanUsername.ifBlank { usernameByUid[cleanUid].orEmpty() }.ifBlank { "user" }
            navigateTo(Screen.OtherProfile(displayUsername, cleanUid))
        }
    }

    fun navigateTo(screen: Screen) {
        val normalizedScreen = if (screen is Screen.OtherProfile && isOwnedByCurrentUser(screen.username, screen.uid)) {
            Screen.Profile
        } else {
            screen
        }
        if (normalizedScreen is Screen.Profile && _currentScreen.value != normalizedScreen) {
            recordProfileVisit()
        }
        backstack.push(normalizedScreen)
        _currentScreen.value = normalizedScreen
    }

    fun navigateBack(): Boolean {
        if (backstack.size > 1) {
            backstack.pop()
            _currentScreen.value = backstack.peek()
            return true
        }
        return false
    }

    fun clearAndNavigateTo(screen: Screen) {
        backstack.clear()
        backstack.push(screen)
        _currentScreen.value = screen
    }

    fun logout() {
        performLogout(deleteOwnRemoteSession = true)
    }

    private fun performLogout(deleteOwnRemoteSession: Boolean) {
        isManualLogoutInProgress = true
        try {
            val signingOutUser = auth.currentUser
            val signingOutUid = signingOutUser?.uid ?: prefs.getString("active_user_uid", null)
            val logoutStartedAtMs = System.currentTimeMillis()
            val mySessionId = getOrCreateDeviceSessionId()

            hadSignedInFirebaseUser = false
            // Clear active session markers ONLY (keep per-email profiles and cached media intact!)
            val editor = prefs.edit()
                .remove("active_user_email")
                .remove("active_user_uid")
            if (!signingOutUid.isNullOrBlank()) {
                editor.remove("session_login_ts_$signingOutUid")
                editor.remove(pinUnlockPendingKey(signingOutUid))
            }
            if (deleteOwnRemoteSession && signingOutUser != null && !signingOutUid.isNullOrBlank()) {
                editor.putBoolean("pending_logout_signout", true)
            } else {
                editor.remove("pending_logout_signout")
            }
            editor.apply()

            stopListeningToNotifications()
            stopListeningToAccountStatus()
            stopListeningToLoginSessions()
            stopListeningToMonetizationStatus()
            stopListeningToFeedAndContent()
            stopListeningToTargetUserProfile()
            stopListeningToFollowing()
            lastDeviceDocSyncUid = null
            lastDeviceDocSyncAtMs = 0L
            loginDevices.value = emptyList()
            sessionLoggedAdViewMediaKeys.clear()
            viewedStoryDocIds.clear()
            sessionViewedReelKeys.clear()
            sessionViewedPhotoKeys.clear()
            sessionCleanedExpiredStoryDocIds.clear()
            inFlightPostViewMutations.clear()
            inFlightReelViewMutations.clear()
            sessionViewedReelKeys.clear()
            sessionViewedPhotoKeys.clear()
            sessionCleanedExpiredStoryDocIds.clear()
            inFlightPostViewMutations.clear()
            inFlightReelViewMutations.clear()
            AdMobRevenueTracker.clearActiveMediaContext()
            AdMobRevenueTracker.setFallbackViewerUid(null)
            _accountRestrictionState.value = AccountRestrictionState()
            notifications.value = emptyList()
            unreadNotificationsCount.value = 0
            otherUserIsFollowing.value = emptyMap()
            followedTargetUids.value = emptySet()
            synchronized(followDocRecordsLock) { cachedFollowRecords.clear() }
            currentUser.value = null
            isPinUnlockedForSession = false
            _settingsState.value = _settingsState.value.copy(appPin = "", isPinEnabled = false)
            _profileState.value = ProfileEntity(name = "User", username = "user")
            myFollowersCount.value = 0
            myFollowingCount.value = 0
            monetizationStatus.value = "Not Eligible"
            profileVisitsCount.value = 0
            recalculateCreatorStats()
            clearAndNavigateTo(Screen.Login)

            if (deleteOwnRemoteSession && signingOutUser != null && !signingOutUid.isNullOrBlank()) {
                pendingLogoutJob?.cancel()
                val inFlightPinTask = pendingPinWriteTask
                pendingLogoutJob = viewModelScope.launch(Dispatchers.IO) {
                    if (inFlightPinTask != null && !inFlightPinTask.isComplete) {
                        try {
                            withTimeoutOrNull(2_000L) {
                                awaitTask(inFlightPinTask)
                            }
                        } catch (_: Throwable) {}
                    }
                    try {
                        withTimeoutOrNull(1_500L) {
                            awaitTask(
                                db.collection("users")
                                    .document(signingOutUid)
                                    .collection("sessions")
                                    .document(mySessionId)
                                    .delete()
                            )
                        }
                    } catch (_: Throwable) {}
                    withContext(Dispatchers.Main.immediate) {
                        val activeUserAfterDelete = auth.currentUser
                        val signedInRecently = (activeUserAfterDelete?.metadata?.lastSignInTimestamp ?: 0L) > logoutStartedAtMs
                        val onAuthScreen = _currentScreen.value is Screen.Login ||
                            _currentScreen.value is Screen.ForgotPassword
                        if (prefs.getBoolean("pending_logout_signout", false) &&
                            onAuthScreen &&
                            !isAccountCreationInProgress &&
                            !signedInRecently
                        ) {
                            isManualLogoutInProgress = true
                            try {
                                if (prefs.getBoolean("pending_logout_signout", false) && !isAccountCreationInProgress) {
                                    try { auth.signOut() } catch (_: Throwable) {}
                                }
                                if (prefs.getBoolean("pending_logout_signout", false) && !isAccountCreationInProgress) {
                                    try {
                                        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                                            androidx.credentials.CredentialManager.create(app)
                                                .clearCredentialState(androidx.credentials.ClearCredentialStateRequest())
                                        }
                                    } catch (e: Throwable) {
                                        android.util.Log.w("YouSnapViewModel", "CredentialManager clearCredentialState notice: ${e.message}")
                                    }
                                }
                                if (prefs.getBoolean("pending_logout_signout", false) && !isAccountCreationInProgress) {
                                    try {
                                        val gso = com.google.android.gms.auth.api.signin.GoogleSignInOptions.Builder(
                                            com.google.android.gms.auth.api.signin.GoogleSignInOptions.DEFAULT_SIGN_IN
                                        ).requestEmail().build()
                                        com.google.android.gms.auth.api.signin.GoogleSignIn.getClient(app, gso).signOut()
                                    } catch (e: Throwable) {
                                        android.util.Log.w("YouSnapViewModel", "GoogleSignIn signOut notice: ${e.message}")
                                    }
                                }
                            } finally {
                                prefs.edit().remove("pending_logout_signout").apply()
                                isManualLogoutInProgress = false
                            }
                        } else {
                            prefs.edit().remove("pending_logout_signout").apply()
                        }
                    }
                }
            } else {
                try {
                    auth.signOut()
                } catch (_: Throwable) {}
                viewModelScope.launch(kotlinx.coroutines.NonCancellable) {
                    try {
                        androidx.credentials.CredentialManager.create(app)
                            .clearCredentialState(androidx.credentials.ClearCredentialStateRequest())
                    } catch (e: Throwable) {
                        android.util.Log.w("YouSnapViewModel", "CredentialManager clearCredentialState notice: ${e.message}")
                    }
                }
                try {
                    val gso = com.google.android.gms.auth.api.signin.GoogleSignInOptions.Builder(
                        com.google.android.gms.auth.api.signin.GoogleSignInOptions.DEFAULT_SIGN_IN
                    ).requestEmail().build()
                    com.google.android.gms.auth.api.signin.GoogleSignIn.getClient(app, gso).signOut()
                } catch (e: Throwable) {
                    android.util.Log.w("YouSnapViewModel", "GoogleSignIn signOut notice: ${e.message}")
                }
            }
        } finally {
            isManualLogoutInProgress = false
        }
    }

    fun hasOpenedPostFromProfile(): Boolean = selectedHomePost.value != null
    fun clearOpenedHomePost() {
        selectedHomePost.value = null
    }

    private fun buildUserDocMap(profile: ProfileEntity, uid: String): Map<String, Any> {
        val safeName = profile.name.trim().take(80)
        val safeUsername = profile.username.trim().ifBlank { "user" }.take(50)
        val link = DeepLinkHelper.buildProfileUrl(uid)
        profileLinkByUid[uid] = link
        if (safeUsername.isNotBlank()) {
            userUidByUsername[safeUsername.lowercase()] = uid
            usernameByUid[uid] = safeUsername
        }
        val remotePhoto = ProfilePhotoUtils.normalizeRemotePhotoUrl(profile.profilePic)
        return mapOf(
            "id" to profile.id,
            "uid" to uid,
            "userId" to uid,
            "name" to safeName,
            "username" to safeUsername,
            "usernameLower" to safeUsername.lowercase(),
            "bio" to profile.bio.take(300),
            "photoURL" to remotePhoto,
            "profilePic" to remotePhoto,
            "avatar" to remotePhoto,
            "category" to profile.category.take(80),
            "hiddenStoryFrom" to profile.hiddenStoryFrom.take(5000),
            "email" to profile.email.take(254),
            "isPinEnabled" to profile.isPinEnabled,
            "pinEnabled" to profile.isPinEnabled,
            "appPin" to profile.appPin,
            "followersCount" to profile.followersCount,
            "followingCount" to profile.followingCount,
            "postCount" to profile.postCount,
            "videoViewsCount" to profile.videoViewsCount,
            "photoUploadsCount" to profile.photoUploadsCount,
            "storiesUploadedCount" to profile.storiesUploadedCount,
            "monetizationStatus" to profile.monetizationStatus,
            "profileLink" to link
        ) + buildCurrentDeviceMetadataMap()
    }

    fun resolveUidForUsername(username: String): String? {
        val clean = username.trim().removePrefix("@")
        if (clean.isBlank()) return null
        val key = clean.lowercase()
        if (key == _profileState.value.username.trim().lowercase()) {
            activeUserUid()?.takeIf { it.isNotBlank() }?.let { return it }
        }
        userUidByUsername[key]?.takeIf { it.isNotBlank() }?.let { return it }
        userProfileByUidMap.entries.firstOrNull {
            it.value.username.trim().removePrefix("@").equals(clean, ignoreCase = true)
        }?.key?.let { return it }
        personalPhotosState.value.firstOrNull {
            it.creatorUsername.equals(clean, ignoreCase = true) && it.creatorUid.isNotBlank()
        }?.creatorUid?.let { return it }
        _reelsState.value.firstOrNull {
            it.creatorUsername.equals(clean, ignoreCase = true) && it.creatorUid.isNotBlank()
        }?.creatorUid?.let { return it }
        allStories.value.firstOrNull {
            it.ownerUsername.equals(clean, ignoreCase = true) && it.userId.ifBlank { it.creatorUid }.isNotBlank()
        }?.let { return it.userId.ifBlank { it.creatorUid } }
        return null
    }

    fun getMyProfileShareUrl(): String {
        val uid = activeUserUid()?.takeIf { it.isNotBlank() }
        if (uid != null) {
            return profileLinkByUid[uid] ?: DeepLinkHelper.buildProfileUrl(uid)
        }
        return DeepLinkHelper.buildProfileUrl(_profileState.value.username.ifBlank { "user" })
    }

    fun getProfileShareUrl(username: String, knownUid: String = ""): String {
        val uid = knownUid.takeIf { it.isNotBlank() } ?: resolveUidForUsername(username).orEmpty()
        if (uid.isNotBlank()) {
            return profileLinkByUid[uid] ?: DeepLinkHelper.buildProfileUrl(uid)
        }
        return DeepLinkHelper.buildProfileUrl(username.ifBlank { "user" })
    }

    fun getPhotoShareUrl(photo: FullScreenPhotoData): String {
        if (photo.shareLink.isNotBlank()) return photo.shareLink
        val docId = photo.firestoreDocId?.takeIf { it.isNotBlank() } ?: photo.id
        return photoShareLinkByKey[docId]
            ?: photoShareLinkByKey[photo.id]
            ?: DeepLinkHelper.buildPostUrl(docId)
    }

    fun getPhotoShareUrl(post: HomePostItem): String {
        val rawId = post.id.removePrefix("photo_")
        val docId = post.firestoreDocId?.takeIf { it.isNotBlank() }
            ?: personalPhotosState.value.firstOrNull {
                it.id == rawId || it.id == post.id || it.firestoreDocId == post.firestoreDocId
            }?.firestoreDocId?.takeIf { it.isNotBlank() }
            ?: rawId
        return photoShareLinkByKey[docId]
            ?: photoShareLinkByKey[rawId]
            ?: DeepLinkHelper.buildPostUrl(docId)
    }

    fun getReelShareUrl(reel: ReelEntity): String {
        val docId = reelFirestoreDocIdByMediaUrl[reel.mediaUrl]
            ?: reelFirestoreDocIdByTimestamp[reel.timestamp]
            ?: reelFirestoreDocIdById[reel.id]
            ?: reel.id.toString()
        return reelShareLinkByKey[docId]
            ?: reelShareLinkByKey[reel.id.toString()]
            ?: DeepLinkHelper.buildReelUrl(docId)
    }

    fun handleIncomingDeepLink(deepLink: YouSnapDeepLink) {
        viewModelScope.launch {
            try {
                when (deepLink) {
                    is YouSnapDeepLink.UserProfile -> openProfileFromDeepLink(deepLink.identifier)
                    is YouSnapDeepLink.PhotoPost -> openPhotoPostFromDeepLink(deepLink.docId)
                    is YouSnapDeepLink.ReelVideo -> openReelFromDeepLink(deepLink.docId)
                }
            } catch (e: Throwable) {
                android.util.Log.e("YouSnapViewModel", "handleIncomingDeepLink error: ${e.message}")
            }
        }
    }

    private fun openProfileFromDeepLink(rawIdentifier: String) {
        val cleanId = rawIdentifier.trim().removePrefix("@")
        if (cleanId.isBlank()) return
        val myUid = activeUserUid().orEmpty()
        val myUsername = _profileState.value.username.trim()
        if ((myUid.isNotBlank() && cleanId == myUid) ||
            (myUsername.isNotBlank() && cleanId.equals(myUsername, ignoreCase = true))
        ) {
            clearOpenedHomePost()
            navigateTo(Screen.Profile)
            return
        }

        val cachedUsername = usernameByUid[cleanId]
            ?: allUsers.value.firstOrNull { it.username.equals(cleanId, ignoreCase = true) }?.username
            ?: personalPhotosState.value.firstOrNull { it.creatorUid == cleanId && it.creatorUsername.isNotBlank() }?.creatorUsername
            ?: _reelsState.value.firstOrNull { it.creatorUid == cleanId && it.creatorUsername.isNotBlank() }?.creatorUsername

        if (!cachedUsername.isNullOrBlank()) {
            val cachedUid = if (usernameByUid.containsKey(cleanId) || userProfileByUidMap.containsKey(cleanId)) {
                cleanId
            } else {
                resolveUidForUsername(cachedUsername).orEmpty()
            }
            clearOpenedHomePost()
            navigateTo(Screen.OtherProfile(cachedUsername, cachedUid))
            return
        }

        db.collection("users").document(cleanId).get()
            .addOnSuccessListener { doc ->
                if (doc.exists()) {
                    val user = extractUserProfileFromDoc(doc)
                    updateUserMonetizationStatusCache(doc, user)
                    if (user != null) {
                        registerResolvedUser(doc.id, user, doc.getBoolean("isPrivateAccount"))
                    }
                    val resolvedUsername = user?.username?.takeIf { it.isNotBlank() }
                        ?: doc.getString("username")?.takeIf { it.isNotBlank() }
                        ?: cleanId
                    clearOpenedHomePost()
                    if (doc.id == myUid || (myUsername.isNotBlank() && resolvedUsername.equals(myUsername, ignoreCase = true))) {
                        navigateTo(Screen.Profile)
                    } else {
                        navigateTo(Screen.OtherProfile(resolvedUsername, doc.id))
                    }
                } else {
                    db.collection("users").whereEqualTo("username", cleanId).limit(1).get()
                        .addOnSuccessListener { querySnap ->
                            val matchedDoc = querySnap.documents.firstOrNull()
                            if (matchedDoc != null) {
                                val user = extractUserProfileFromDoc(matchedDoc)
                                updateUserMonetizationStatusCache(matchedDoc, user)
                                if (user != null) {
                                    registerResolvedUser(matchedDoc.id, user, matchedDoc.getBoolean("isPrivateAccount"))
                                }
                                val resolvedUsername = user?.username?.takeIf { it.isNotBlank() } ?: cleanId
                                clearOpenedHomePost()
                                navigateTo(Screen.OtherProfile(resolvedUsername, matchedDoc.id))
                            } else {
                                clearOpenedHomePost()
                                navigateTo(Screen.OtherProfile(cleanId))
                            }
                        }
                        .addOnFailureListener {
                            clearOpenedHomePost()
                            navigateTo(Screen.OtherProfile(cleanId))
                        }
                }
            }
            .addOnFailureListener {
                clearOpenedHomePost()
                navigateTo(Screen.OtherProfile(cleanId))
            }
    }

    private fun openPhotoPostFromDeepLink(rawDocId: String) {
        val docId = rawDocId.trim().removePrefix("photo_")
        if (docId.isBlank()) return

        val localMatch = personalPhotosState.value.firstOrNull {
            it.firestoreDocId == docId ||
                it.id == docId ||
                it.firestoreDocId?.endsWith("_$docId") == true
        }
        if (localMatch != null) {
            selectedHomePost.value = localMatch
            if (_currentScreen.value !is Screen.Home) {
                clearAndNavigateTo(Screen.Home)
            }
            return
        }

        val showFetchedPhoto: (DocumentSnapshot) -> Unit = { doc ->
            if (!isDocumentRestricted(doc)) {
                val rawUrl = doc.getString("imageUrl") ?: doc.getString("mediaUrl") ?: ""
                val fixedUrl = com.example.data.CdnConfig.getFullMediaUrl(rawUrl)
                val ts = doc.getLong("timestamp") ?: doc.getString("id")?.toLongOrNull() ?: 0L
                val id = doc.getString("id") ?: ts.takeIf { it > 0L }?.toString() ?: doc.id
                val rawUname = doc.getString("username")?.takeIf { it.isNotBlank() && it != "user" } ?: "user"
                val creatorUid = doc.getString("creatorUid") ?: doc.getString("userId") ?: ""
                val matchedUser = resolveMatchedUser(creatorUid, rawUname)
                if (matchedUser == null && creatorUid.isNotBlank()) {
                    ensureUsersLoadedForUids(listOf(creatorUid))
                }
                val uname = matchedUser?.username?.takeIf { it.isNotBlank() && it != "user" } ?: rawUname
                val display = matchedUser?.name?.takeIf { it.isNotBlank() }
                    ?: doc.getString("name")?.takeIf { it.isNotBlank() }
                    ?: uname
                val avatar = if (matchedUser != null) {
                    ProfilePhotoUtils.normalizeRemotePhotoUrl(matchedUser.profilePic)
                } else {
                    ProfilePhotoUtils.resolveAvatarFromFirestoreFields(
                        photoURL = doc.getString("photoURL"),
                        profilePic = doc.getString("creatorAvatar"),
                        avatar = doc.getString("avatar")
                    )
                }
                val shareLink = doc.getString("shareLink")?.takeIf { it.isNotBlank() }
                    ?: DeepLinkHelper.buildPostUrl(doc.id)
                val photo = FullScreenPhotoData(
                    id = id,
                    title = doc.getString("caption") ?: doc.getString("title") ?: "",
                    imageUrl = fixedUrl,
                    creatorName = display,
                    creatorUsername = uname,
                    creatorAvatar = avatar,
                    creatorUid = creatorUid,
                    initialLikes = (doc.getLong("likesCount") ?: 0L).toInt().coerceAtLeast(0),
                    initialComments = (doc.getLong("commentsCount") ?: 0L).toInt().coerceAtLeast(0),
                    sharesCount = (doc.getLong("sharesCount") ?: 0L).toInt().coerceAtLeast(0),
                    viewsCount = (doc.getLong("viewsCount") ?: 0L).toInt().coerceAtLeast(0),
                    initialIsLiked = false,
                    timeAgo = if (ts > 0L) formatRelativeTime(ts) else "Just now",
                    firestoreDocId = doc.id,
                    shareLink = shareLink
                )
                photoShareLinkByKey[doc.id] = shareLink
                photoShareLinkByKey[id] = shareLink
                personalPhotosState.value = (listOf(photo) + personalPhotosState.value)
                    .distinctBy { it.firestoreDocId ?: it.id }
                selectedHomePost.value = photo
                if (_currentScreen.value !is Screen.Home) {
                    clearAndNavigateTo(Screen.Home)
                }
            }
        }

        db.collection("posts").document(docId).get()
            .addOnSuccessListener { doc ->
                if (doc.exists()) {
                    showFetchedPhoto(doc)
                } else {
                    db.collection("posts").whereEqualTo("id", docId).limit(1).get()
                        .addOnSuccessListener { snap ->
                            val matched = snap.documents.firstOrNull()
                            if (matched != null) {
                                showFetchedPhoto(matched)
                            } else {
                                Toast.makeText(app, "Post not found or unavailable", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .addOnFailureListener {
                            Toast.makeText(app, "Unable to open post link", Toast.LENGTH_SHORT).show()
                        }
                }
            }
            .addOnFailureListener {
                Toast.makeText(app, "Unable to open post link", Toast.LENGTH_SHORT).show()
            }
    }

    private fun openReelFromDeepLink(rawDocId: String) {
        val docId = rawDocId.trim()
        if (docId.isBlank()) return

        val localMatch = _reelsState.value.firstOrNull { reel ->
            reelFirestoreDocIdByMediaUrl[reel.mediaUrl] == docId ||
                reelFirestoreDocIdByTimestamp[reel.timestamp] == docId ||
                reelFirestoreDocIdById[reel.id] == docId ||
                reel.id.toString() == docId ||
                reel.timestamp.toString() == docId
        }
        if (localMatch != null) {
            clearOpenedHomePost()
            navigateTo(Screen.Reels(startReelId = localMatch.id, startMediaUrl = localMatch.mediaUrl))
            return
        }

        val handleFoundDocs: (List<DocumentSnapshot>, String) -> Boolean = { docs, sourceCollection ->
            val mapped = mapReelOrVideoDocuments(
                documents = docs,
                sourceCollection = sourceCollection,
                deletedUrls = emptySet(),
                pendingDeleteKeys = emptySet(),
                myUid = activeUserUid().orEmpty(),
                myUsername = _profileState.value.username.trim(),
                usersList = allUsers.value,
                followingMap = otherUserIsFollowing.value,
                existingThumbByUrl = emptyMap(),
                existingUidByUrl = emptyMap()
            )
            val reel = mapped.firstOrNull()
            if (reel != null) {
                _reelsState.value = (listOf(reel) + _reelsState.value)
                    .distinctBy { if (it.mediaUrl.isNotBlank()) it.mediaUrl else "${it.id}_${it.timestamp}" }
                clearOpenedHomePost()
                navigateTo(Screen.Reels(startReelId = reel.id, startMediaUrl = reel.mediaUrl))
                true
            } else {
                false
            }
        }

        db.collection("reels").document(docId).get()
            .addOnSuccessListener { doc ->
                if (doc.exists() && handleFoundDocs(listOf(doc), "reels")) return@addOnSuccessListener
                db.collection("videos").document(docId).get()
                    .addOnSuccessListener { vDoc ->
                        if (vDoc.exists() && handleFoundDocs(listOf(vDoc), "videos")) return@addOnSuccessListener
                        db.collection("reels").whereEqualTo("id", docId).limit(1).get()
                            .addOnSuccessListener { qSnap ->
                                if (!qSnap.isEmpty && handleFoundDocs(qSnap.documents, "reels")) return@addOnSuccessListener
                                val intId = docId.toIntOrNull()
                                if (intId != null) {
                                    db.collection("reels").whereEqualTo("reelIntId", intId).limit(1).get()
                                        .addOnSuccessListener { intSnap ->
                                            if (intSnap.isEmpty || !handleFoundDocs(intSnap.documents, "reels")) {
                                                Toast.makeText(app, "Video not found or unavailable", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                } else {
                                    Toast.makeText(app, "Video not found or unavailable", Toast.LENGTH_SHORT).show()
                                }
                            }
                    }
            }
            .addOnFailureListener {
                Toast.makeText(app, "Unable to open video link", Toast.LENGTH_SHORT).show()
            }
    }

    private suspend fun prepareUploadPhotoFile(mediaUri: Uri, destFile: File): File? = withContext(Dispatchers.IO) {
        try {
            val rawBytes = if (mediaUri.scheme.equals("file", ignoreCase = true) && !mediaUri.path.isNullOrBlank()) {
                File(mediaUri.path!!).takeIf { it.exists() }?.readBytes()
            } else {
                app.contentResolver.openInputStream(mediaUri)?.use { it.readBytes() }
            } ?: return@withContext null

            if (rawBytes.isEmpty()) return@withContext null

            val decodedBitmap: Bitmap? = try {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    val source = android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(rawBytes))
                    android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                        val w = info.size.width
                        val h = info.size.height
                        val maxSide = maxOf(w, h)
                        if (maxSide > 1920 && maxSide > 0) {
                            val scale = 1920f / maxSide.toFloat()
                            decoder.setTargetSize(
                                (w * scale).toInt().coerceAtLeast(1),
                                (h * scale).toInt().coerceAtLeast(1)
                            )
                        }
                    }
                } else {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
                    var sampleSize = 1
                    val maxDim = 1920
                    while (bounds.outWidth / sampleSize > maxDim || bounds.outHeight / sampleSize > maxDim) {
                        sampleSize *= 2
                    }
                    val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                    val rawBmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
                    if (rawBmp != null) {
                        val orientation = try {
                            java.io.ByteArrayInputStream(rawBytes).use { exifIn ->
                                android.media.ExifInterface(exifIn).getAttributeInt(
                                    android.media.ExifInterface.TAG_ORIENTATION,
                                    android.media.ExifInterface.ORIENTATION_NORMAL
                                )
                            }
                        } catch (_: Throwable) {
                            android.media.ExifInterface.ORIENTATION_NORMAL
                        }
                        val degrees = when (orientation) {
                            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                            else -> 0f
                        }
                        if (degrees != 0f) {
                            val matrix = android.graphics.Matrix().apply { postRotate(degrees) }
                            val rotated = Bitmap.createBitmap(rawBmp, 0, 0, rawBmp.width, rawBmp.height, matrix, true)
                            if (rotated !== rawBmp) rawBmp.recycle()
                            rotated
                        } else {
                            rawBmp
                        }
                    } else null
                }
            } catch (e: Throwable) {
                android.util.Log.w("YouSnapViewModel", "Photo bitmap normalize skipped: ${e.message}")
                null
            }

            if (decodedBitmap != null) {
                val opaqueBitmap = if (decodedBitmap.hasAlpha()) {
                    val bg = Bitmap.createBitmap(decodedBitmap.width, decodedBitmap.height, Bitmap.Config.ARGB_8888)
                    val canvas = android.graphics.Canvas(bg)
                    canvas.drawColor(android.graphics.Color.WHITE)
                    canvas.drawBitmap(decodedBitmap, 0f, 0f, null)
                    decodedBitmap.recycle()
                    bg
                } else {
                    decodedBitmap
                }
                FileOutputStream(destFile).use { out ->
                    opaqueBitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
                }
                opaqueBitmap.recycle()
            } else {
                destFile.writeBytes(rawBytes)
            }

            destFile.takeIf { it.exists() && it.length() > 0L }
        } catch (e: Exception) {
            android.util.Log.e("YouSnapViewModel", "prepareUploadPhotoFile error: ${e.message}")
            null
        }
    }

    private suspend fun uploadMediaFileToFirebaseStorage(
        file: File,
        uid: String,
        filename: String,
        contentType: String,
        isVideo: Boolean,
        isStory: Boolean,
        onProgress: (Float) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!file.exists() || file.length() <= 0L) {
            return@withContext Result.failure(IllegalArgumentException("Media file is missing or empty."))
        }
        val safeUid = uid.replace(Regex("[^a-zA-Z0-9_-]"), "").ifEmpty { "user" }.take(64)
        val folder = if (isStory) "stories" else "uploads"
        val metadata = StorageMetadata.Builder()
            .setContentType(contentType)
            .build()
        val timeoutMs = if (isVideo) 180_000L else 60_000L

        suspend fun tryBucket(storage: FirebaseStorage): Result<String> {
            return try {
                val storageRef = storage.reference.child("$folder/$safeUid/$filename")
                val uploadTask = storageRef.putFile(Uri.fromFile(file), metadata)
                uploadTask.addOnProgressListener { snap ->
                    val total = snap.totalByteCount
                    if (total > 0L) {
                        val frac = (snap.bytesTransferred.toDouble() / total.toDouble()).toFloat()
                        onProgress((frac * 0.92f).coerceIn(0f, 0.92f))
                    }
                }
                val downloadUrl = withTimeoutOrNull(timeoutMs) {
                    val snap = awaitTask(uploadTask)
                    val targetRef = snap.metadata?.reference ?: storageRef
                    awaitTask(targetRef.downloadUrl).toString().trim()
                } ?: return Result.failure(Exception("Cloud upload timed out. Please check your internet connection."))

                if (!downloadUrl.startsWith("https://", ignoreCase = true) &&
                    !downloadUrl.startsWith("http://", ignoreCase = true)
                ) {
                    Result.failure(Exception("Storage returned an invalid download URL."))
                } else {
                    onProgress(1.0f)
                    Result.success(downloadUrl)
                }
            } catch (e: StorageException) {
                Result.failure(e)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

        val primaryResult = tryBucket(FirebaseStorage.getInstance())
        if (primaryResult.isSuccess) return@withContext primaryResult

        val primaryErr = primaryResult.exceptionOrNull()
        val primaryCode = (primaryErr as? StorageException)?.errorCode
        if (primaryCode == StorageException.ERROR_OBJECT_NOT_FOUND ||
            primaryCode == StorageException.ERROR_BUCKET_NOT_FOUND ||
            primaryCode == StorageException.ERROR_PROJECT_NOT_FOUND
        ) {
            val appspotResult = try {
                val projectId = com.google.firebase.FirebaseApp.getInstance().options.projectId
                    ?.takeIf { it.isNotBlank() } ?: "yousnap-app"
                tryBucket(FirebaseStorage.getInstance("gs://$projectId.appspot.com"))
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (appspotResult.isSuccess) return@withContext appspotResult
        }

        Result.failure(primaryErr ?: Exception("Firebase Storage upload failed."))
    }

    fun uploadMedia(
        mediaUri: Uri,
        mediaType: String,
        caption: String,
        songTitle: String,
        category: String,
        gradientStart: String,
        gradientEnd: String,
        isStory: Boolean,
        onComplete: () -> Unit
    ) {
        if (isB2Uploading.value) return

        val currentFirebaseUser = try {
            auth.currentUser
        } catch (_: Throwable) {
            null
        }
        val verifiedAuthUid = currentFirebaseUser?.uid?.trim().orEmpty()
        if (verifiedAuthUid.isBlank()) {
            uploadErrorMessage.value = "Your session expired or you are not signed in. Please log in again before uploading."
            isB2Uploading.value = false
            b2UploadProgress.value = 0f
            return
        }

        isB2Uploading.value = true
        b2UploadProgress.value = 0f
        uploadErrorMessage.value = null
        val isVideo = mediaType == "reel" || mediaType == "video" || mediaType == "video_reel"
        uploadStatusMessage.value = if (isVideo) "Compressing video..." else "Preparing photo..."

        viewModelScope.launch {
            var fileToUpload: File? = null
            var dataSaverVideoFile: File? = null
            val timestamp = System.currentTimeMillis()
            val extension = if (isVideo) "mp4" else "jpg"
            val currentProfile = profileState.value
            val ownerUsername = currentProfile.username.ifEmpty { "user" }
            val safeOwner = ownerUsername.lowercase().replace(Regex("[^a-z0-9_]"), "").ifEmpty { "user" }.take(32)
            val prefix = if (isStory) "story" else "yousnap"
            val filename = "${prefix}__${safeOwner}__${timestamp}.$extension"
            val filename360p = "${prefix}__${safeOwner}__${timestamp}_360p.$extension"
            val contentType = if (isVideo) "video/mp4" else "image/jpeg"

            try {
                // Stage 1: Prepare / Compress Video (0% -> 42% for videos, 0% -> 8% for photos)
                if (isVideo) {
                    var compressionFailed = false
                    VideoCompressor.compressVideoFlow(
                        context = app,
                        inputUri = mediaUri,
                        maxShortSidePx = VideoCompressor.STANDARD_MAX_SHORT_SIDE_PX,
                        targetBitrateBps = VideoCompressor.STANDARD_TARGET_VIDEO_BITRATE_BPS,
                        fileTag = "480p"
                    ).collect { state ->
                        when (state) {
                            is CompressionState.Progress -> {
                                b2UploadProgress.value = (state.fraction * 0.28f).coerceIn(0f, 0.28f)
                            }
                            is CompressionState.Completed -> {
                                fileToUpload = state.file
                                b2UploadProgress.value = 0.28f
                            }
                            is CompressionState.Error -> {
                                android.util.Log.e("YouSnapViewModel", "Compression failed, using original: ${state.exception.message}")
                                compressionFailed = true
                            }
                        }
                    }

                    if (compressionFailed || fileToUpload == null || !fileToUpload!!.exists() || fileToUpload!!.length() <= 0L) {
                        uploadStatusMessage.value = "Preparing video..."
                        fileToUpload = withContext(Dispatchers.IO) {
                            val fallbackFile = File(app.cacheDir, filename)
                            val stream = if (mediaUri.scheme.equals("file", ignoreCase = true) && !mediaUri.path.isNullOrBlank()) {
                                File(mediaUri.path!!).takeIf { it.exists() }?.inputStream()
                            } else {
                                app.contentResolver.openInputStream(mediaUri)
                            }
                            stream?.use { input ->
                                fallbackFile.outputStream().use { output -> input.copyTo(output) }
                            }
                            fallbackFile
                        }
                        b2UploadProgress.value = 0.28f
                    }

                    // Generate a lightweight 360p version from the 480p file for Data Saver Mode (~50% data reduction)
                    val standardVideoFile = fileToUpload
                    if (standardVideoFile != null && standardVideoFile.exists() && standardVideoFile.length() > 0L) {
                        uploadStatusMessage.value = "Optimizing Data Saver version..."
                        var lowResCandidate: File? = null
                        VideoCompressor.compressVideoFlow(
                            context = app,
                            inputUri = Uri.fromFile(standardVideoFile),
                            maxShortSidePx = VideoCompressor.DATA_SAVER_MAX_SHORT_SIDE_PX,
                            targetBitrateBps = VideoCompressor.DATA_SAVER_TARGET_VIDEO_BITRATE_BPS,
                            fileTag = "360p"
                        ).collect { state ->
                            when (state) {
                                is CompressionState.Progress -> {
                                    b2UploadProgress.value = (0.28f + (state.fraction * 0.14f)).coerceIn(0.28f, 0.42f)
                                }
                                is CompressionState.Completed -> {
                                    lowResCandidate = state.file
                                    b2UploadProgress.value = 0.42f
                                }
                                is CompressionState.Error -> {
                                    android.util.Log.w("YouSnapViewModel", "360p Data Saver compression skipped: ${state.exception.message}")
                                }
                            }
                        }
                        if (lowResCandidate != null &&
                            lowResCandidate!!.exists() &&
                            lowResCandidate!!.length() in 1L until (standardVideoFile.length() * 88L / 100L)
                        ) {
                            dataSaverVideoFile = lowResCandidate
                        } else {
                            try { lowResCandidate?.delete() } catch (_: Exception) {}
                        }
                    }
                    b2UploadProgress.value = 0.42f
                } else {
                    fileToUpload = prepareUploadPhotoFile(mediaUri, File(app.cacheDir, filename))
                    b2UploadProgress.value = 0.08f
                }

                val targetFile = fileToUpload
                if (targetFile == null || !targetFile.exists() || targetFile.length() <= 0L) {
                    uploadErrorMessage.value = "Could not read selected media file."
                    isB2Uploading.value = false
                    b2UploadProgress.value = 0f
                    return@launch
                }

                // Extract a crisp local thumbnail frame for videos so profile/feed never falls back to blank color
                val localThumbPath = if (isVideo && !isStory) {
                    withContext(Dispatchers.IO) {
                        extractAndSaveVideoThumbnail(targetFile, timestamp)
                    }
                } else {
                    ""
                }

                suspend fun uploadSingleMediaFile(
                    fileToSend: File,
                    remoteName: String,
                    progressStart: Float,
                    progressEnd: Float
                ): Pair<String?, String?> {
                    val range = (progressEnd - progressStart).coerceAtLeast(0.01f)
                    var primaryResult: UploadResult? = null
                    supabaseRepository.uploadFileFlow(
                        file = fileToSend,
                        filename = remoteName,
                        contentType = contentType
                    ).collect { transferState ->
                        when (transferState) {
                            is UploadTransferState.Progress -> {
                                b2UploadProgress.value = (progressStart + (transferState.fraction * range))
                                    .coerceIn(progressStart, progressEnd)
                            }
                            is UploadTransferState.Completed -> {
                                primaryResult = transferState.result
                            }
                        }
                    }

                    var resolvedUrl = primaryResult?.takeIf { it.isSuccess && !it.fileUrl.isNullOrBlank() }?.fileUrl
                    var failureDetail = primaryResult?.errorMessage

                    if (resolvedUrl.isNullOrBlank()) {
                        android.util.Log.w(
                            "YouSnapViewModel",
                            "Primary media upload failed (${failureDetail ?: "unknown"}); attempting Firebase Storage fallback..."
                        )
                        uploadStatusMessage.value = "Uploading via cloud backup..."
                        b2UploadProgress.value = progressStart
                        val fbStorageResult = uploadMediaFileToFirebaseStorage(
                            file = fileToSend,
                            uid = verifiedAuthUid,
                            filename = remoteName,
                            contentType = contentType,
                            isVideo = isVideo,
                            isStory = isStory,
                            onProgress = { frac ->
                                b2UploadProgress.value = (progressStart + (frac * range))
                                    .coerceIn(progressStart, progressEnd)
                            }
                        )
                        if (fbStorageResult.isSuccess) {
                            resolvedUrl = fbStorageResult.getOrNull()
                        } else {
                            val fbMsg = fbStorageResult.exceptionOrNull()?.localizedMessage
                            failureDetail = listOfNotNull(
                                failureDetail?.takeIf { it.isNotBlank() && !it.contains("SUPABASE_API_KEY", ignoreCase = true) },
                                fbMsg?.takeIf { it.isNotBlank() }
                            ).firstOrNull()
                                ?: failureDetail
                                ?: "Media upload failed. Please check internet and retry."
                        }
                    }
                    return resolvedUrl to failureDetail
                }

                // Stage 2: Upload Media File(s) (Videos: 42% -> 90% | Photos: 8% -> 90%)
                val uploadStart = if (isVideo) 0.42f else 0.08f
                val hasLowResUpload = isVideo && dataSaverVideoFile != null && dataSaverVideoFile!!.exists()
                val primaryUploadEnd = if (hasLowResUpload) 0.78f else 0.90f
                uploadStatusMessage.value = when {
                    isStory && isVideo -> "Uploading story video..."
                    isStory -> "Uploading story photo..."
                    isVideo -> "Uploading reel video..."
                    else -> "Uploading photo..."
                }

                val (confirmedMediaUrl, storageFailureDetail) = uploadSingleMediaFile(
                    fileToSend = targetFile,
                    remoteName = filename,
                    progressStart = uploadStart,
                    progressEnd = primaryUploadEnd
                )

                if (confirmedMediaUrl.isNullOrBlank()) {
                    uploadErrorMessage.value = storageFailureDetail ?: "Media upload failed. Please check internet and retry."
                    isB2Uploading.value = false
                    b2UploadProgress.value = 0f
                    return@launch
                }

                var confirmed360pUrl = ""
                if (hasLowResUpload && dataSaverVideoFile != null) {
                    val (lowResUrl, lowResErr) = uploadSingleMediaFile(
                        fileToSend = dataSaverVideoFile!!,
                        remoteName = filename360p,
                        progressStart = primaryUploadEnd,
                        progressEnd = 0.90f
                    )
                    if (!lowResUrl.isNullOrBlank()) {
                        confirmed360pUrl = lowResUrl
                        recentlyUploadedUrls[lowResUrl] = System.currentTimeMillis()
                    } else {
                        android.util.Log.w("YouSnapViewModel", "Optional 360p upload notice: ${lowResErr ?: "skipped"}")
                    }
                }

                recentlyUploadedUrls[confirmedMediaUrl] = System.currentTimeMillis()
                b2UploadProgress.value = 0.92f

                // Stage 3: Sync Metadata to Firestore FIRST (92% -> 100%)
                val profile = profileState.value
                val creatorUid = verifiedAuthUid
                val displayName = profile.name.ifBlank { ownerUsername }
                val creatorAvatar = resolveCurrentUserRemotePhotoUrl()
                val resolvedCategory = if (isVideo) category.ifBlank { "Entertainment" } else category.ifBlank { "Photo" }
                val resolvedAudioTitle = songTitle.ifBlank { "Original Audio" }
                val firestoreDocId = when {
                    isStory -> storyDocIdForUid(creatorUid, timestamp)
                    !isVideo -> "post_${safeOwner}_${timestamp}"
                    else -> "reel_${safeOwner}_${timestamp}"
                }
                val targetCollection = when {
                    isStory -> "stories"
                    !isVideo -> "posts"
                    else -> "reels"
                }

                uploadStatusMessage.value = when {
                    isStory -> "Publishing story..."
                    isVideo -> "Publishing reel..."
                    else -> "Publishing post..."
                }
                b2UploadProgress.value = 0.95f

                val itemShareLink = when {
                    isStory -> ""
                    !isVideo -> DeepLinkHelper.buildPostUrl(firestoreDocId)
                    else -> DeepLinkHelper.buildReelUrl(firestoreDocId)
                }

                val storyExpiresAtMillis = timestamp + FeedRankingAlgorithm.STORY_TTL_MS
                val storyExpiresAtTimestamp = com.google.firebase.Timestamp(java.util.Date(storyExpiresAtMillis))

                fun buildFirestorePayload(docId: String, shareUrl: String): Map<String, Any> = when {
                    isStory -> buildMap {
                        put("storyId", timestamp.toString())
                        put("firestoreDocId", docId)
                        put("userId", creatorUid)
                        put("creatorUid", creatorUid)
                        put("username", ownerUsername)
                        put("ownerUsername", ownerUsername)
                        put("ownerName", displayName)
                        put("ownerAvatar", creatorAvatar)
                        put("name", displayName)
                        put("creatorAvatar", creatorAvatar)
                        put("photoURL", creatorAvatar)
                        put("mediaUrl", confirmedMediaUrl)
                        if (confirmed360pUrl.isNotBlank()) {
                            put("mediaUrl360p", confirmed360pUrl)
                            put("lowQualityMediaUrl", confirmed360pUrl)
                        }
                        put("mediaType", if (isVideo) "video" else "image")
                        put("caption", caption)
                        put("timestamp", timestamp)
                        put("viewerIds", emptyList<String>())
                        put("viewsCount", 0)
                        put("likes", emptyList<String>())
                        put("bgGradientStart", gradientStart)
                        put("bgGradientEnd", gradientEnd)
                        put("status", "Active")
                        put("isBanned", false)
                        put("isSuspended", false)
                        put("isBlocked", false)
                        put("isViral", false)
                        put("createdAt", FieldValue.serverTimestamp())
                        put("expiresAt", storyExpiresAtTimestamp)
                        put("expiresAtMillis", storyExpiresAtMillis)
                    }
                    !isVideo -> mapOf(
                        "id" to timestamp.toString(),
                        "firestoreDocId" to docId,
                        "shareLink" to shareUrl,
                        "type" to "photo",
                        "userId" to creatorUid,
                        "creatorUid" to creatorUid,
                        "username" to ownerUsername,
                        "name" to displayName,
                        "creatorAvatar" to creatorAvatar,
                        "photoURL" to creatorAvatar,
                        "imageUrl" to confirmedMediaUrl,
                        "mediaUrl" to confirmedMediaUrl,
                        "caption" to caption,
                        "title" to caption,
                        "category" to resolvedCategory,
                        "timestamp" to timestamp,
                        "likesCount" to 0,
                        "commentsCount" to 0,
                        "sharesCount" to 0,
                        "viewsCount" to 0,
                        "viewedBy" to emptyList<String>(),
                        "likedBy" to emptyList<String>(),
                        "status" to "Active",
                        "isBanned" to false,
                        "isSuspended" to false,
                        "isBlocked" to false,
                        "isViral" to false,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                    else -> buildMap {
                        put("id", timestamp.toString())
                        put("reelIntId", timestamp.toInt())
                        put("firestoreDocId", docId)
                        put("shareLink", shareUrl)
                        put("type", "reel")
                        put("userId", creatorUid)
                        put("creatorUid", creatorUid)
                        put("username", ownerUsername)
                        put("name", displayName)
                        put("creatorAvatar", creatorAvatar)
                        put("photoURL", creatorAvatar)
                        put("mediaUrl", confirmedMediaUrl)
                        if (confirmed360pUrl.isNotBlank()) {
                            put("mediaUrl360p", confirmed360pUrl)
                            put("lowQualityMediaUrl", confirmed360pUrl)
                        }
                        put("thumbnailUrl", "")
                        put("audioTitle", resolvedAudioTitle)
                        put("category", resolvedCategory)
                        put("caption", caption)
                        put("timestamp", timestamp)
                        put("likesCount", 0)
                        put("commentsCount", 0)
                        put("sharesCount", 0)
                        put("viewsCount", 0)
                        put("viewedBy", emptyList<String>())
                        put("likedBy", emptyList<String>())
                        put("bgGradientStart", gradientStart)
                        put("bgGradientEnd", gradientEnd)
                        put("status", "Active")
                        put("isBanned", false)
                        put("isSuspended", false)
                        put("isBlocked", false)
                        put("isViral", false)
                        put("createdAt", FieldValue.serverTimestamp())
                    }
                }

                val syncOutcome = syncDocumentToFirestoreDetailed(
                    collection = targetCollection,
                    docId = firestoreDocId,
                    data = buildFirestorePayload(firestoreDocId, itemShareLink)
                )

                if (!syncOutcome.synced) {
                    recentlyUploadedUrls.remove(confirmedMediaUrl)
                    if (confirmed360pUrl.isNotBlank()) recentlyUploadedUrls.remove(confirmed360pUrl)
                    uploadErrorMessage.value = syncOutcome.errorDetail
                        ?: "Upload failed while saving post to database. Please check your connection and try again."
                    isB2Uploading.value = false
                    b2UploadProgress.value = 0f
                    return@launch
                }

                // Confirmed saved on server -> Update local state & feeds
                if (isStory) {
                    storyCreatorUidByDocId[firestoreDocId] = creatorUid
                    storyCreatorUidByOwner[ownerUsername.trim().lowercase()] = creatorUid
                    val newStory = StoryModel(
                        storyId = timestamp.toString(),
                        userId = creatorUid,
                        creatorUid = creatorUid,
                        ownerUsername = ownerUsername,
                        ownerName = displayName,
                        ownerAvatar = creatorAvatar,
                        mediaUrl = confirmedMediaUrl,
                        mediaUrl360p = confirmed360pUrl,
                        mediaType = if (isVideo) "video" else "image",
                        caption = caption,
                        bgGradientStart = gradientStart,
                        bgGradientEnd = gradientEnd,
                        timestamp = timestamp,
                        firestoreDocId = firestoreDocId,
                        createdAtMillis = timestamp,
                        expiresAtMillis = storyExpiresAtMillis
                    )
                    allStories.value = listOf(newStory) + allStories.value.filterNot { existing ->
                        val existingUid = existing.userId.ifBlank { existing.creatorUid }.trim()
                        (existingUid.isNotBlank() && existingUid == creatorUid) ||
                            (existing.firestoreDocId.isNotBlank() && existing.firestoreDocId == firestoreDocId) ||
                            (existingUid.isBlank() && existing.ownerUsername.equals(ownerUsername, ignoreCase = true))
                    }
                    saveStoriesToPrefs()
                    scheduleNextViralExpirationCheck()
                    cleanupPreviousStoriesForUser(creatorUid, firestoreDocId)
                } else if (!isVideo) {
                    photoShareLinkByKey[firestoreDocId] = itemShareLink
                    photoShareLinkByKey[timestamp.toString()] = itemShareLink
                    val newPhoto = FullScreenPhotoData(
                        id = timestamp.toString(),
                        title = caption,
                        imageUrl = confirmedMediaUrl,
                        creatorName = displayName,
                        creatorUsername = ownerUsername,
                        creatorAvatar = creatorAvatar,
                        creatorUid = creatorUid,
                        initialLikes = 0,
                        initialComments = 0,
                        viewsCount = 0,
                        initialIsLiked = false,
                        timeAgo = "Just now",
                        firestoreDocId = firestoreDocId,
                        shareLink = itemShareLink,
                        createdAtMillis = timestamp
                    )
                    personalPhotosState.value = listOf(newPhoto) + personalPhotosState.value
                    savePersonalPhotosToPrefs()
                } else {
                    val newReel = ReelEntity(
                        id = timestamp.toInt(),
                        creatorName = displayName,
                        creatorUsername = ownerUsername,
                        creatorProfilePic = creatorAvatar,
                        creatorUid = creatorUid,
                        mediaUrl = confirmedMediaUrl,
                        mediaUrl360p = confirmed360pUrl,
                        thumbnailUrl = localThumbPath,
                        caption = caption,
                        audioTitle = resolvedAudioTitle,
                        likesCount = 0,
                        commentsCount = 0,
                        viewsCount = 0,
                        timestamp = timestamp,
                        bgGradientStart = gradientStart,
                        bgGradientEnd = gradientEnd
                    )
                    _reelsState.value = listOf(newReel) + _reelsState.value
                    reelFirestoreDocIdByMediaUrl[confirmedMediaUrl] = firestoreDocId
                    reelFirestoreDocIdByTimestamp[timestamp] = firestoreDocId
                    reelFirestoreDocIdById[newReel.id] = firestoreDocId
                    reelShareLinkByKey[firestoreDocId] = itemShareLink
                    reelShareLinkByKey[newReel.id.toString()] = itemShareLink
                    saveReelsToPrefs()
                }
                recalculateCreatorStats()

                b2UploadProgress.value = 1.0f
                uploadStatusMessage.value = "Upload complete!"
                delay(250L)

                isB2Uploading.value = false
                b2UploadProgress.value = 0f
                refreshHomeFeed(showIndicator = false)
                onComplete()
            } catch (e: Exception) {
                android.util.Log.e("YouSnapViewModel", "Upload pipeline error: ${e.message}")
                uploadErrorMessage.value = e.localizedMessage ?: "Upload failed"
                isB2Uploading.value = false
                b2UploadProgress.value = 0f
            } finally {
                try { fileToUpload?.delete() } catch (_: Exception) {}
                try { dataSaverVideoFile?.delete() } catch (_: Exception) {}
            }
        }
    }

    private data class FirestoreSyncOutcome(
        val synced: Boolean,
        val isPermanentError: Boolean = false,
        val errorDetail: String? = null
    )

    private suspend fun syncDocumentToFirestoreDetailed(
        collection: String,
        docId: String,
        data: Map<String, Any>,
        maxAttempts: Int = 3
    ): FirestoreSyncOutcome = withContext(Dispatchers.IO) {
        try {
            db.enableNetwork()
        } catch (_: Exception) {}

        var lastError: Throwable? = null
        var isPermanent = false
        for (attempt in 1..maxAttempts) {
            try {
                val writeConfirmed = withTimeoutOrNull(25_000L) {
                    awaitTask(db.collection(collection).document(docId).set(data))
                    true
                } ?: false

                if (writeConfirmed) {
                    removePendingFirestoreDoc(collection, docId)
                    android.util.Log.d("YouSnapViewModel", "Firestore sync confirmed: $collection/$docId (attempt $attempt)")
                    return@withContext FirestoreSyncOutcome(synced = true)
                } else {
                    android.util.Log.w("YouSnapViewModel", "Firestore write timed out waiting for server ack: $collection/$docId (attempt $attempt/$maxAttempts)")
                }
            } catch (e: com.google.firebase.firestore.FirebaseFirestoreException) {
                lastError = e
                android.util.Log.e(
                    "YouSnapViewModel",
                    "Firestore write rejected [$collection/$docId] code=${e.code} attempt=$attempt: ${e.message}"
                )
                if (e.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                    e.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED ||
                    e.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.INVALID_ARGUMENT
                ) {
                    isPermanent = true
                    break
                }
            } catch (e: Exception) {
                lastError = e
                android.util.Log.e(
                    "YouSnapViewModel",
                    "Firestore write error [$collection/$docId] attempt=$attempt: ${e.message}"
                )
            }
            if (attempt < maxAttempts) {
                delay(attempt * 800L)
            }
        }
        val readableDetail = when (val err = lastError) {
            is com.google.firebase.firestore.FirebaseFirestoreException -> when (err.code) {
                com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED ->
                    "Your login session expired. Please sign in again and retry."
                com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                    "Permission denied while saving post (${err.localizedMessage ?: docId}). Please check your account status or re-login."
                else -> err.localizedMessage ?: "Database error (${err.code.name})"
            }
            null -> "Connection timed out while saving post. Please check your internet and retry."
            else -> err.localizedMessage ?: "Failed to save post to server."
        }
        android.util.Log.e(
            "YouSnapViewModel",
            "Firestore write failed [$collection/$docId] permanent=$isPermanent: $readableDetail"
        )
        FirestoreSyncOutcome(synced = false, isPermanentError = isPermanent, errorDetail = readableDetail)
    }

    private suspend fun syncDocumentToFirestoreWithRetry(
        collection: String,
        docId: String,
        data: Map<String, Any>,
        maxAttempts: Int = 3
    ): Boolean = syncDocumentToFirestoreDetailed(collection, docId, data, maxAttempts).synced

    private fun savePendingFirestoreDoc(collection: String, docId: String, basePayload: Map<String, Any>) {
        synchronized(pendingSyncLock) {
            try {
                val currentRaw = prefs.getString("pending_firestore_docs", null)
                val currentArray = if (!currentRaw.isNullOrBlank()) JSONArray(currentRaw) else JSONArray()
                val updatedArray = JSONArray()
                for (i in 0 until currentArray.length()) {
                    val item = currentArray.optJSONObject(i) ?: continue
                    if (item.optString("collection") == collection && item.optString("docId") == docId) continue
                    updatedArray.put(item)
                }
                val dataJson = JSONObject()
                basePayload.forEach { (k, v) ->
                    when (v) {
                        is List<*> -> dataJson.put(k, JSONArray(v))
                        else -> dataJson.put(k, v)
                    }
                }
                val entry = JSONObject().apply {
                    put("collection", collection)
                    put("docId", docId)
                    put("data", dataJson)
                }
                updatedArray.put(entry)
                prefs.edit().putString("pending_firestore_docs", updatedArray.toString()).apply()
            } catch (e: Exception) {
                android.util.Log.w("YouSnapViewModel", "Failed to save pending Firestore sync item: ${e.message}")
            }
        }
    }

    private fun removePendingFirestoreDoc(collection: String, docId: String) {
        synchronized(pendingSyncLock) {
            try {
                val currentRaw = prefs.getString("pending_firestore_docs", null) ?: return
                val currentArray = JSONArray(currentRaw)
                if (currentArray.length() == 0) return
                val updatedArray = JSONArray()
                var changed = false
                for (i in 0 until currentArray.length()) {
                    val item = currentArray.optJSONObject(i) ?: continue
                    if (item.optString("collection") == collection && item.optString("docId") == docId) {
                        changed = true
                        continue
                    }
                    updatedArray.put(item)
                }
                if (changed) {
                    prefs.edit().putString("pending_firestore_docs", updatedArray.toString()).apply()
                }
            } catch (_: Exception) {}
        }
    }

    private fun resolveUploadUserId(fallback: String): String {
        val firebaseUid = try {
            auth.currentUser?.uid
        } catch (_: Throwable) {
            null
        }
        return firebaseUid?.takeIf { it.isNotBlank() }
            ?: activeUserUid()?.takeIf { it.isNotBlank() }
            ?: fallback
    }

    private fun savePendingFirestoreDelete(collection: String, docId: String) {
        synchronized(pendingSyncLock) {
            try {
                val currentRaw = prefs.getString("pending_firestore_deletes", null)
                val currentArray = if (!currentRaw.isNullOrBlank()) JSONArray(currentRaw) else JSONArray()
                for (i in 0 until currentArray.length()) {
                    val item = currentArray.optJSONObject(i) ?: continue
                    if (item.optString("collection") == collection && item.optString("docId") == docId) {
                        return
                    }
                }
                currentArray.put(JSONObject().apply {
                    put("collection", collection)
                    put("docId", docId)
                })
                prefs.edit().putString("pending_firestore_deletes", currentArray.toString()).apply()
            } catch (_: Exception) {}
        }
    }

    private fun removePendingFirestoreDelete(collection: String, docId: String) {
        synchronized(pendingSyncLock) {
            try {
                val currentRaw = prefs.getString("pending_firestore_deletes", null) ?: return
                val currentArray = JSONArray(currentRaw)
                if (currentArray.length() == 0) return
                val updatedArray = JSONArray()
                var changed = false
                for (i in 0 until currentArray.length()) {
                    val item = currentArray.optJSONObject(i) ?: continue
                    if (item.optString("collection") == collection && item.optString("docId") == docId) {
                        changed = true
                        continue
                    }
                    updatedArray.put(item)
                }
                if (changed) {
                    prefs.edit().putString("pending_firestore_deletes", updatedArray.toString()).apply()
                }
            } catch (_: Exception) {}
        }
    }

    private data class FirestoreDeleteOutcome(
        val success: Boolean,
        val permanentError: String? = null
    )

    private fun savePendingSupabaseDelete(urlOrKey: String) {
        val clean = urlOrKey.trim()
        if (clean.isBlank()) return
        synchronized(pendingSyncLock) {
            try {
                val current = prefs.getStringSet("pending_supabase_deletes", emptySet())?.toMutableSet() ?: mutableSetOf()
                current.add(clean)
                prefs.edit().putStringSet("pending_supabase_deletes", current).apply()
            } catch (_: Exception) {}
        }
    }

    private fun removePendingSupabaseDelete(urlOrKey: String) {
        val clean = urlOrKey.trim()
        val key = extractSupabaseFilename(clean)
        synchronized(pendingSyncLock) {
            try {
                val current = prefs.getStringSet("pending_supabase_deletes", emptySet())?.toMutableSet() ?: return
                val changed = current.removeAll { entry ->
                    entry == clean || (key != null && extractSupabaseFilename(entry) == key)
                }
                if (changed) {
                    prefs.edit().putStringSet("pending_supabase_deletes", current).apply()
                }
            } catch (_: Exception) {}
        }
    }

    private suspend fun flushPendingSupabaseDeletes() {
        val pendingUrls: List<String> = synchronized(pendingSyncLock) {
            prefs.getStringSet("pending_supabase_deletes", emptySet())?.toList().orEmpty()
        }
        for (urlOrKey in pendingUrls) {
            val res = supabaseRepository.deleteFileDetailed(urlOrKey)
            if (res.isSuccess) {
                removePendingSupabaseDelete(urlOrKey)
            }
        }
    }

    private suspend fun deleteSupabaseMediaUrls(urls: Iterable<String>): List<DeleteResult> {
        val seenKeys = mutableSetOf<String>()
        val firebaseUrls = mutableListOf<String>()
        val supabaseTargets = mutableListOf<String>()

        for (rawUrl in urls) {
            val trimmed = rawUrl.trim()
            if (trimmed.isBlank()) continue
            if (trimmed.startsWith("/") || trimmed.startsWith("file:", ignoreCase = true) || trimmed.startsWith("content:", ignoreCase = true)) {
                try { File(trimmed.removePrefix("file://")).delete() } catch (_: Exception) {}
                continue
            }
            if (trimmed.contains("firebasestorage.googleapis.com", ignoreCase = true) ||
                trimmed.startsWith("gs://", ignoreCase = true)
            ) {
                if (seenKeys.add(trimmed)) {
                    firebaseUrls.add(trimmed)
                }
                continue
            }
            val key = extractSupabaseFilename(trimmed) ?: continue
            if (!seenKeys.add(key.lowercase())) continue
            val target = if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
                trimmed
            } else {
                key
            }
            supabaseTargets.add(target)
        }

        if (firebaseUrls.isEmpty() && supabaseTargets.isEmpty()) return emptyList()

        return coroutineScope {
            val firebaseJobs = firebaseUrls.map { url ->
                async(Dispatchers.IO) {
                    try {
                        awaitTask(FirebaseStorage.getInstance().getReferenceFromUrl(url).delete())
                        DeleteResult(isSuccess = true, responseCode = 200)
                    } catch (e: StorageException) {
                        if (e.errorCode == StorageException.ERROR_OBJECT_NOT_FOUND) {
                            DeleteResult(isSuccess = true, responseCode = 200)
                        } else {
                            android.util.Log.w("YouSnapViewModel", "Firebase Storage media delete notice: ${e.message}")
                            null
                        }
                    } catch (e: Exception) {
                        android.util.Log.w("YouSnapViewModel", "Firebase Storage media delete notice: ${e.message}")
                        null
                    }
                }
            }
            val supabaseJobs = supabaseTargets.map { target ->
                async(Dispatchers.IO) {
                    val res = supabaseRepository.deleteFileDetailed(target)
                    if (res.isSuccess) {
                        removePendingSupabaseDelete(target)
                    } else if (res.responseCode !in listOf(401, 403, 405)) {
                        savePendingSupabaseDelete(target)
                    }
                    res
                }
            }
            (firebaseJobs.awaitAll() + supabaseJobs.awaitAll()).filterNotNull()
        }
    }

    private suspend fun fetchExistingDocSnapshot(docRef: DocumentReference): DocumentSnapshot? = withContext(Dispatchers.IO) {
        try {
            val serverSnap = withTimeoutOrNull(5_000L) {
                awaitTask(docRef.get(Source.SERVER))
            }
            if (serverSnap != null) {
                return@withContext if (serverSnap.exists()) serverSnap else null
            }
        } catch (_: Exception) {}
        try {
            val fallbackSnap = withTimeoutOrNull(4_000L) {
                awaitTask(docRef.get())
            }
            if (fallbackSnap?.exists() == true) fallbackSnap else null
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun docRefExists(docRef: DocumentReference): Boolean =
        fetchExistingDocSnapshot(docRef) != null

    private fun extractRemoteUrlsFromDoc(doc: DocumentSnapshot): List<String> {
        return listOfNotNull(
            doc.getString("imageUrl"),
            doc.getString("mediaUrl"),
            doc.getString("mediaUrl360p"),
            doc.getString("lowQualityMediaUrl"),
            doc.getString("videoUrl"),
            doc.getString("thumbnailUrl")
        ).map { it.trim() }.filter { it.isNotBlank() }
    }

    private suspend fun deleteFirestoreDocRefDetailed(
        docRef: DocumentReference,
        maxAttempts: Int = 3
    ): FirestoreDeleteOutcome = withContext(Dispatchers.IO) {
        try {
            db.enableNetwork()
        } catch (_: Exception) {}

        val col = docRef.parent.id
        val docId = docRef.id
        removePendingFirestoreDoc(col, docId)

        var lastError: Throwable? = null
        var permanentError: String? = null
        for (attempt in 1..maxAttempts) {
            try {
                val deleted = withTimeoutOrNull(20_000L) {
                    awaitTask(docRef.delete())
                    true
                } ?: false
                if (deleted) {
                    removePendingFirestoreDelete(col, docId)
                    android.util.Log.d("YouSnapViewModel", "Firestore delete confirmed: $col/$docId (attempt $attempt)")
                    return@withContext FirestoreDeleteOutcome(success = true)
                }
            } catch (e: com.google.firebase.firestore.FirebaseFirestoreException) {
                lastError = e
                android.util.Log.e(
                    "YouSnapViewModel",
                    "Firestore delete rejected [$col/$docId] code=${e.code} attempt=$attempt: ${e.message}"
                )
                if (e.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.NOT_FOUND) {
                    removePendingFirestoreDelete(col, docId)
                    return@withContext FirestoreDeleteOutcome(success = true)
                }
                if (e.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    // Firestore rules evaluating `resource.data` on a non-existent doc raise PERMISSION_DENIED.
                    // Verify whether the document actually exists before reporting a permission error.
                    val serverSnap = try {
                        withTimeoutOrNull(3_000L) {
                            awaitTask(docRef.get(Source.SERVER))
                        }
                    } catch (_: Exception) {
                        null
                    }
                    if (serverSnap != null && !serverSnap.exists()) {
                        removePendingFirestoreDelete(col, docId)
                        return@withContext FirestoreDeleteOutcome(success = true)
                    }
                    permanentError = "${e.code.name}: ${e.message ?: "Permission denied"}"
                    break
                }
                if (e.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED ||
                    e.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.INVALID_ARGUMENT
                ) {
                    permanentError = "${e.code.name}: ${e.message ?: "Permission denied"}"
                    break
                }
            } catch (e: Exception) {
                lastError = e
                android.util.Log.e("YouSnapViewModel", "Firestore delete error [$col/$docId] attempt=$attempt: ${e.message}")
            }
            if (attempt < maxAttempts) {
                delay(attempt * 700L)
            }
        }
        if (permanentError != null) {
            removePendingFirestoreDelete(col, docId)
            android.util.Log.e("YouSnapViewModel", "Firestore delete permanently rejected [$col/$docId]: $permanentError")
            return@withContext FirestoreDeleteOutcome(success = false, permanentError = permanentError)
        }
        android.util.Log.w("YouSnapViewModel", "Firestore delete queued for retry [$col/$docId]: ${lastError?.message ?: "timeout"}")
        savePendingFirestoreDelete(col, docId)
        FirestoreDeleteOutcome(success = false)
    }

    private suspend fun deleteFirestoreDocRefWithRetry(
        docRef: DocumentReference,
        maxAttempts: Int = 3
    ): Boolean = deleteFirestoreDocRefDetailed(docRef, maxAttempts).success

    private suspend fun flushPendingFirestoreDocs() {
        val pendingDeletes: List<Pair<String, String>> = synchronized(pendingSyncLock) {
            val raw = prefs.getString("pending_firestore_deletes", null)
            if (raw.isNullOrBlank()) {
                emptyList()
            } else {
                try {
                    val arr = JSONArray(raw)
                    val list = mutableListOf<Pair<String, String>>()
                    for (i in 0 until arr.length()) {
                        val entry = arr.optJSONObject(i) ?: continue
                        val col = entry.optString("collection", "")
                        val id = entry.optString("docId", "")
                        if (col.isNotBlank() && id.isNotBlank()) list.add(col to id)
                    }
                    list
                } catch (_: Exception) {
                    emptyList()
                }
            }
        }
        for ((col, id) in pendingDeletes) {
            deleteFirestoreDocRefWithRetry(db.collection(col).document(id), maxAttempts = 2)
        }

        flushPendingSupabaseDeletes()

        val snapshotEntries: List<Triple<String, String, Map<String, Any>>> = synchronized(pendingSyncLock) {
            val raw = prefs.getString("pending_firestore_docs", null)
            if (raw.isNullOrBlank()) return
            try {
                val arr = JSONArray(raw)
                val list = mutableListOf<Triple<String, String, Map<String, Any>>>()
                for (i in 0 until arr.length()) {
                    val entry = arr.optJSONObject(i) ?: continue
                    val col = entry.optString("collection", "")
                    val id = entry.optString("docId", "")
                    val dataObj = entry.optJSONObject("data") ?: continue
                    if (col.isBlank() || id.isBlank()) continue
                    val map = mutableMapOf<String, Any>()
                    val keys = dataObj.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        when (val value = dataObj.opt(key)) {
                            is JSONArray -> {
                                val strList = mutableListOf<String>()
                                for (j in 0 until value.length()) {
                                    strList.add(value.optString(j, ""))
                                }
                                map[key] = strList
                            }
                            JSONObject.NULL, null -> Unit
                            else -> map[key] = value
                        }
                    }
                    map["createdAt"] = FieldValue.serverTimestamp()
                    list.add(Triple(col, id, map))
                }
                list
            } catch (_: Exception) {
                emptyList()
            }
        }

        for ((col, id, payload) in snapshotEntries) {
            syncDocumentToFirestoreWithRetry(collection = col, docId = id, data = payload, maxAttempts = 2)
        }
    }

    private suspend fun <T> awaitTask(task: com.google.android.gms.tasks.Task<T>): T =
        suspendCancellableCoroutine { cont ->
            task.addOnSuccessListener { result ->
                if (cont.isActive) cont.resume(result)
            }.addOnFailureListener { exception ->
                if (cont.isActive) cont.resumeWithException(exception)
            }.addOnCanceledListener {
                if (cont.isActive) cont.cancel()
            }
        }

    private fun extractAndSaveVideoThumbnail(videoFile: File, timestamp: Long): String {
        return try {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(videoFile.absolutePath)
            val bitmap = retriever.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            retriever.release()
            if (bitmap != null) {
                val thumbsDir = File(app.filesDir, "reel_thumbs").apply { if (!exists()) mkdirs() }
                val thumbFile = File(thumbsDir, "thumb_${timestamp}.jpg")
                FileOutputStream(thumbFile).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
                }
                bitmap.recycle()
                thumbFile.absolutePath
            } else {
                ""
            }
        } catch (e: Throwable) {
            android.util.Log.w("YouSnapViewModel", "Thumbnail extract skipped: ${e.message}")
            ""
        }
    }

    private fun extractSupabaseFilename(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return null
        if (trimmed.startsWith("/") || trimmed.startsWith("file:", ignoreCase = true) || trimmed.startsWith("content:", ignoreCase = true)) {
            return null
        }
        val isHttp = trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)
        if (isHttp) {
            val isSupabaseUrl = trimmed.contains(com.example.data.CdnConfig.PROJECT_ID, ignoreCase = true) ||
                trimmed.contains("/storage/v1/object/", ignoreCase = true) ||
                trimmed.contains("/${com.example.data.CdnConfig.BUCKET_NAME}/", ignoreCase = true) ||
                trimmed.contains("yousnap-cdn.sakinayesmin2203.workers.dev", ignoreCase = true)
            if (!isSupabaseUrl) return null
        }
        val key = supabaseRepository.extractObjectKey(trimmed)
        return key.takeIf { it.isNotBlank() }
    }

    private fun isUrlOrKeyDeleted(url: String, deletedSet: Set<String>): Boolean {
        if (url.isBlank()) return false
        if (url in deletedSet || url.substringBefore("?") in deletedSet) return true
        val key = extractSupabaseFilename(url)
        return key != null && key in deletedSet
    }

    private fun getPendingDeleteKeys(): Set<String> = synchronized(pendingSyncLock) {
        val raw = prefs.getString("pending_firestore_deletes", null)
        if (raw.isNullOrBlank()) emptySet() else try {
            val arr = JSONArray(raw)
            buildSet {
                for (i in 0 until arr.length()) {
                    val entry = arr.optJSONObject(i) ?: continue
                    add("${entry.optString("collection")}/${entry.optString("docId")}")
                }
            }
        } catch (_: Exception) {
            emptySet()
        }
    }

    private fun getPendingUploadDocIds(collection: String): Set<String> {
        val now = System.currentTimeMillis()
        val ids = mutableSetOf<String>()
        inFlightUploadDocKeys.entries.removeIf { now - it.value > 120_000L }
        val prefix = "$collection/"
        inFlightUploadDocKeys.keys.forEach { key ->
            if (key.startsWith(prefix)) {
                ids.add(key.removePrefix(prefix))
            }
        }
        synchronized(pendingSyncLock) {
            val raw = prefs.getString("pending_firestore_docs", null)
            if (!raw.isNullOrBlank()) {
                try {
                    val arr = JSONArray(raw)
                    for (i in 0 until arr.length()) {
                        val entry = arr.optJSONObject(i) ?: continue
                        if (entry.optString("collection") == collection) {
                            val id = entry.optString("docId", "")
                            if (id.isNotBlank()) ids.add(id)
                        }
                    }
                } catch (_: Exception) {}
            }
        }
        return ids
    }

    private fun startListeningToUsers() {
        if (usersCollectionListener != null) return
        try {
            usersCollectionListener = db.collection("users")
                .limit(500)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        android.util.Log.w("YouSnapViewModel", "Users listener error: ${error.message}")
                        return@addSnapshotListener
                    }
                    if (snapshot == null) return@addSnapshotListener
                    val users = snapshot.documents.mapNotNull { doc ->
                        val docStatus = doc.getString("status")?.trim().orEmpty()
                        val isDeletedUser = doc.getBoolean("isDeleted") == true ||
                            doc.getBoolean("deleted") == true ||
                            docStatus.equals("Deleted", ignoreCase = true)
                        if (isDeletedUser) {
                            userProfileByUidMap.remove(doc.id)
                            return@mapNotNull null
                        }
                        val user = extractUserProfileFromDoc(doc)
                        updateUserMonetizationStatusCache(doc, user)
                        if (user != null) {
                            registerResolvedUser(doc.id, user, doc.getBoolean("isPrivateAccount"))
                        }
                        user
                    }
                    if (users.isNotEmpty() || !snapshot.metadata.isFromCache) {
                        usersByUid.value = userProfileByUidMap.toMap()
                        allUsers.value = users
                    }
                    val myUid = activeUserUid()
                    if (!myUid.isNullOrBlank()) {
                        snapshot.documents.firstOrNull { it.id == myUid }?.let { myDoc ->
                            latestMonetizationUserDoc = myDoc
                            val remoteLink = myDoc.getString("profileLink").orEmpty()
                            val expectedLink = DeepLinkHelper.buildProfileUrl(myUid)
                            if (remoteLink.isBlank() && sessionBackfilledProfileLinkUids.add(myUid)) {
                                db.collection("users").document(myUid)
                                    .set(mapOf("profileLink" to expectedLink), SetOptions.merge())
                            }
                            profileLinkByUid[myUid] = remoteLink.ifBlank { expectedLink }
                            extractUserProfileFromDoc(myDoc)?.let { freshProfile ->
                                val resolvedStatus = resolveMonetizationStatusFromDocs(myDoc, latestMonetizationRequestDocs)
                                val preserveLocalPin = isPinMutationInFlight() ||
                                    (myDoc.metadata.isFromCache && (System.currentTimeMillis() - lastLocalPinMutationAtMs) < 5_000L)
                                val resolvedProfile = if (preserveLocalPin) {
                                    freshProfile.copy(
                                        monetizationStatus = resolvedStatus,
                                        appPin = _profileState.value.appPin,
                                        isPinEnabled = _profileState.value.isPinEnabled
                                    )
                                } else {
                                    freshProfile.copy(monetizationStatus = resolvedStatus)
                                }
                                registerResolvedUser(myUid, resolvedProfile, myDoc.getBoolean("isPrivateAccount"))
                                usersByUid.value = userProfileByUidMap.toMap()
                                _profileState.value = resolvedProfile
                                _settingsState.value = _settingsState.value.copy(
                                    appPin = resolvedProfile.appPin,
                                    isPinEnabled = resolvedProfile.isPinEnabled
                                )
                                myFollowersCount.value = resolvedProfile.followersCount
                                myFollowingCount.value = resolvedProfile.followingCount
                                monetizationStatus.value = resolvedStatus
                                saveProfileToPrefs(resolvedProfile, myUid)

                                val activeScreen = _currentScreen.value
                                val isInAuthenticatedContent = activeScreen !is Screen.Splash &&
                                    activeScreen !is Screen.Login &&
                                    activeScreen !is Screen.ForgotPassword &&
                                    activeScreen !is Screen.PinLock
                                if (!preserveLocalPin && !myDoc.metadata.isFromCache) {
                                    if (requiresSecurityPinForProfile(resolvedProfile)) {
                                        if (isPinUnlockPendingForUid(myUid)) {
                                            if (!isPinUnlockedForSession && isInAuthenticatedContent) {
                                                clearAndNavigateTo(Screen.PinLock)
                                            }
                                        } else {
                                            isPinUnlockedForSession = true
                                            if (activeScreen is Screen.PinLock) {
                                                clearAndNavigateTo(Screen.Home)
                                            }
                                        }
                                    } else {
                                        setPinUnlockPendingForUid(myUid, false)
                                        isPinUnlockedForSession = true
                                        if (activeScreen is Screen.PinLock) {
                                            clearAndNavigateTo(Screen.Home)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    reconcileContentWithUsers()
                }
        } catch (t: Throwable) {
            android.util.Log.w("YouSnapViewModel", "Could not attach users listener: ${t.message}")
        }
    }

    fun startListeningToFeedAndContent() {
        startListeningToUsers()

        if (storiesCollectionListener == null) {
            try {
                storiesCollectionListener = db.collection("stories")
                    .limit(200)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            android.util.Log.w("YouSnapViewModel", "Stories listener error: ${error.message}")
                            return@addSnapshotListener
                        }
                        if (snapshot == null) return@addSnapshotListener
                        applyStoriesSnapshot(
                            documents = snapshot.documents,
                            isFromCache = snapshot.metadata.isFromCache
                        )
                    }
            } catch (t: Throwable) {
                android.util.Log.w("YouSnapViewModel", "Could not attach stories listener: ${t.message}")
            }
        }

        if (postsCollectionListener == null) {
            try {
                postsCollectionListener = db.collection("posts")
                    .limit(200)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            android.util.Log.w("YouSnapViewModel", "Posts listener error: ${error.message}")
                            return@addSnapshotListener
                        }
                        if (snapshot == null) return@addSnapshotListener
                        applyPostsSnapshot(
                            documents = snapshot.documents,
                            isFromCache = snapshot.metadata.isFromCache,
                            hasPendingWrites = snapshot.metadata.hasPendingWrites()
                        )
                    }
            } catch (t: Throwable) {
                android.util.Log.w("YouSnapViewModel", "Could not attach posts listener: ${t.message}")
            }
        }

        if (reelsCollectionListener == null) {
            try {
                reelsCollectionListener = db.collection("reels")
                    .limit(200)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            android.util.Log.w("YouSnapViewModel", "Reels listener error: ${error.message}")
                            return@addSnapshotListener
                        }
                        if (snapshot == null) return@addSnapshotListener
                        applyReelsSnapshot(
                            documents = snapshot.documents,
                            isFromCache = snapshot.metadata.isFromCache
                        )
                    }
            } catch (t: Throwable) {
                android.util.Log.w("YouSnapViewModel", "Could not attach reels listener: ${t.message}")
            }
        }

        if (videosCollectionListener == null) {
            try {
                videosCollectionListener = db.collection("videos")
                    .limit(200)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            android.util.Log.w("YouSnapViewModel", "Videos listener error: ${error.message}")
                            return@addSnapshotListener
                        }
                        if (snapshot == null) return@addSnapshotListener
                        applyVideosSnapshot(
                            documents = snapshot.documents,
                            isFromCache = snapshot.metadata.isFromCache
                        )
                    }
            } catch (t: Throwable) {
                android.util.Log.w("YouSnapViewModel", "Could not attach videos listener: ${t.message}")
            }
        }

        if (commentsCollectionListener == null) {
            try {
                commentsCollectionListener = db.collection("comments")
                    .limit(500)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            android.util.Log.w("YouSnapViewModel", "Comments listener error: ${error.message}")
                            return@addSnapshotListener
                        }
                        if (snapshot == null) return@addSnapshotListener
                        applyHomeCommentsSnapshot(
                            documents = snapshot.documents,
                            isFromCache = snapshot.metadata.isFromCache
                        )
                    }
            } catch (t: Throwable) {
                android.util.Log.w("YouSnapViewModel", "Could not attach comments listener: ${t.message}")
            }
        }

        if (reelCommentsCollectionListener == null) {
            try {
                reelCommentsCollectionListener = db.collection("reels_comments")
                    .limit(500)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            android.util.Log.w("YouSnapViewModel", "Reel comments listener error: ${error.message}")
                            return@addSnapshotListener
                        }
                        if (snapshot == null) return@addSnapshotListener
                        applyReelCommentsSnapshot(
                            documents = snapshot.documents,
                            isFromCache = snapshot.metadata.isFromCache
                        )
                    }
            } catch (t: Throwable) {
                android.util.Log.w("YouSnapViewModel", "Could not attach reel comments listener: ${t.message}")
            }
        }
    }

    fun stopListeningToFeedAndContent() {
        storiesCollectionListener?.remove()
        storiesCollectionListener = null
        postsCollectionListener?.remove()
        postsCollectionListener = null
        reelsCollectionListener?.remove()
        reelsCollectionListener = null
        videosCollectionListener?.remove()
        videosCollectionListener = null
        usersCollectionListener?.remove()
        usersCollectionListener = null
        commentsCollectionListener?.remove()
        commentsCollectionListener = null
        reelCommentsCollectionListener?.remove()
        reelCommentsCollectionListener = null
    }

    private fun isDocumentRestricted(doc: DocumentSnapshot): Boolean {
        if (doc.getBoolean("isBlocked") == true ||
            doc.getBoolean("isBanned") == true ||
            doc.getBoolean("isSuspended") == true
        ) {
            return true
        }
        val status = doc.getString("status")?.trim()?.lowercase().orEmpty()
        return status == "banned" || status == "suspended" || status == "blocked"
    }

    private fun applyStoriesSnapshot(
        documents: List<DocumentSnapshot>,
        isFromCache: Boolean
    ) {
        if (documents.isEmpty() && isFromCache && allStories.value.isNotEmpty()) {
            return
        }
        val deletedUrls = prefs.getStringSet("deleted_media_urls", emptySet()) ?: emptySet()
        val pendingDeleteKeys = getPendingDeleteKeys()
        val pendingStoryDocIds = getPendingUploadDocIds("stories")
        val restrictedDocIds = documents.filter { isDocumentRestricted(it) }.map { it.id }.toSet()

        val nowMs = System.currentTimeMillis()
        val missingStoryUids = mutableSetOf<String>()
        val expiredRemoteDocs = mutableListOf<DocumentSnapshot>()
        val remoteStories = documents.mapNotNull { doc ->
            if ("stories/${doc.id}" in pendingDeleteKeys) return@mapNotNull null
            if (isDocumentRestricted(doc)) return@mapNotNull null
            val story = doc.toObject(StoryModel::class.java) ?: return@mapNotNull null
            val createdAtMs = FeedRankingAlgorithm.extractCreatedAtMillis(doc, story.timestamp)
            val expiresAtMs = FeedRankingAlgorithm.extractStoryExpiryMillis(doc, createdAtMs)
            if (expiresAtMs > 0L && nowMs >= expiresAtMs) {
                expiredRemoteDocs.add(doc)
                return@mapNotNull null
            }
            val fixedUrl = com.example.data.CdnConfig.getFullMediaUrl(story.mediaUrl)
            if (fixedUrl.isNotBlank() && isUrlOrKeyDeleted(fixedUrl, deletedUrls)) {
                return@mapNotNull null
            }
            val ownerUid = doc.getString("userId")?.takeIf { it.isNotBlank() }
                ?: doc.getString("creatorUid")?.takeIf { it.isNotBlank() }
                ?: ""
            val rawOwnerUsername = story.ownerUsername.ifBlank { doc.getString("username").orEmpty() }
                .trim().removePrefix("@")
            val matchedUser = resolveMatchedUser(ownerUid, rawOwnerUsername)
            if (matchedUser == null && ownerUid.isNotBlank()) {
                missingStoryUids.add(ownerUid)
            }
            val liveOwnerUsername = matchedUser?.username?.takeIf { it.isNotBlank() && it != "user" }
                ?: rawOwnerUsername.ifBlank { "user" }
            val liveOwnerName = matchedUser?.name?.takeIf { it.isNotBlank() }
                ?: doc.getString("ownerName")?.takeIf { it.isNotBlank() }
                ?: doc.getString("name")?.takeIf { it.isNotBlank() }
                ?: liveOwnerUsername
            val liveOwnerAvatar = if (matchedUser != null) {
                ProfilePhotoUtils.normalizeRemotePhotoUrl(matchedUser.profilePic)
            } else {
                ProfilePhotoUtils.resolveAvatarFromFirestoreFields(
                    photoURL = doc.getString("photoURL"),
                    profilePic = doc.getString("creatorAvatar") ?: doc.getString("ownerAvatar"),
                    avatar = doc.getString("avatar")
                )
            }
            if (ownerUid.isNotBlank()) {
                storyCreatorUidByDocId[doc.id] = ownerUid
                if (liveOwnerUsername.isNotBlank()) {
                    storyCreatorUidByOwner[liveOwnerUsername.trim().lowercase()] = ownerUid
                }
            }
            val viral = FeedRankingAlgorithm.extractViralMetadata(doc)
            val rawLowUrl = doc.getString("mediaUrl360p")
                ?: doc.getString("lowQualityMediaUrl")
                ?: story.mediaUrl360p
            val fixedLowUrl = rawLowUrl.takeIf { it.isNotBlank() }?.let {
                com.example.data.CdnConfig.getFullMediaUrl(it)
            }.orEmpty()
            normalizeStoryMedia(
                story.copy(
                    userId = ownerUid,
                    creatorUid = ownerUid,
                    ownerUsername = liveOwnerUsername,
                    ownerName = liveOwnerName,
                    ownerAvatar = liveOwnerAvatar,
                    mediaUrl = fixedUrl,
                    mediaUrl360p = fixedLowUrl,
                    firestoreDocId = doc.id,
                    isViral = viral.isViral,
                    viralDurationDays = viral.viralDurationDays,
                    viralDurationHours = viral.viralDurationHours,
                    viralExpiresAt = viral.viralExpiresAt,
                    createdAtMillis = createdAtMs,
                    expiresAtMillis = expiresAtMs
                )
            )
        }
        if (expiredRemoteDocs.isNotEmpty()) {
            cleanupExpiredStoryDocsIfOwner(expiredRemoteDocs)
        }
        if (missingStoryUids.isNotEmpty()) {
            ensureUsersLoadedForUids(missingStoryUids)
        }

        val remoteDocIds = remoteStories.map { it.firestoreDocId }.filter { it.isNotBlank() }.toSet()
        val remoteOwnerKeys = remoteStories.map { storyOwnerKey(it) }.toSet()
        val protectedPendingStories = allStories.value.filter { local ->
            val docKey = local.firestoreDocId.ifBlank { local.ownerUsername }
            docKey in pendingStoryDocIds &&
                !FeedRankingAlgorithm.isStoryExpired(local, nowMs) &&
                local.firestoreDocId !in restrictedDocIds &&
                local.firestoreDocId !in remoteDocIds &&
                storyOwnerKey(local) !in remoteOwnerKeys &&
                (local.mediaUrl.isBlank() || !isUrlOrKeyDeleted(local.mediaUrl, deletedUrls))
        }.map { normalizeStoryMedia(it) }

        val dedupedStories = (remoteStories + protectedPendingStories)
            .filterNot { FeedRankingAlgorithm.isStoryExpired(it, nowMs) }
            .groupBy { storyOwnerKey(it) }
            .values
            .mapNotNull { group -> group.maxByOrNull { maxOf(it.createdAtMillis, it.timestamp) } }

        val mergedStories = FeedRankingAlgorithm.rankStories(
            stories = FeedRankingAlgorithm.filterActiveStories(dedupedStories, nowMs),
            nowMs = nowMs
        )

        allStories.value = mergedStories
        saveStoriesToPrefs()
        scheduleNextViralExpirationCheck()

        val activeViewerStory = currentStoryState.value
        if (activeViewerStory != null) {
            val activeUid = activeViewerStory.userId.ifBlank { activeViewerStory.creatorUid }.trim()
            val updatedMatch = mergedStories.firstOrNull { candidate ->
                (activeViewerStory.firestoreDocId.isNotBlank() && candidate.firestoreDocId == activeViewerStory.firestoreDocId) ||
                    (activeUid.isNotBlank() && (candidate.userId == activeUid || candidate.creatorUid == activeUid)) ||
                    (activeUid.isBlank() && candidate.ownerUsername.equals(activeViewerStory.ownerUsername, ignoreCase = true))
            }
            currentStoryState.value = updatedMatch
        }
        recalculateCreatorStats()
    }

    private fun applyPostsSnapshot(
        documents: List<DocumentSnapshot>,
        isFromCache: Boolean,
        hasPendingWrites: Boolean
    ) {
        if (documents.isEmpty() && isFromCache && personalPhotosState.value.isNotEmpty()) {
            return
        }
        val deletedUrls = prefs.getStringSet("deleted_media_urls", emptySet()) ?: emptySet()
        val pendingDeleteKeys = getPendingDeleteKeys()
        val pendingPostDocIds = getPendingUploadDocIds("posts")
        val restrictedDocIds = documents.filter { isDocumentRestricted(it) }.map { it.id }.toSet()
        val myUid = activeUserUid().orEmpty()
        val myUsername = _profileState.value.username.trim()
        val existingLikedSnapshot = homePostLikedState.value
        val existingLikesCountSnapshot = homePostLikesCount.value
        val existingSharesCountSnapshot = homePostSharesCount.value
        val existingPhotosByKey = personalPhotosState.value.associateBy { it.firestoreDocId?.takeIf { d -> d.isNotBlank() } ?: it.id }
        val nowMs = System.currentTimeMillis()
        val mutationWindowMs = 15_000L

        val remoteLikedByKey = mutableMapOf<String, Boolean>()
        val remoteLikesCountByKey = mutableMapOf<String, Int>()
        val remoteSharesCountByKey = mutableMapOf<String, Int>()
        val missingPhotoUids = mutableSetOf<String>()

        val remotePhotos = documents.mapNotNull { doc ->
            if ("posts/${doc.id}" in pendingDeleteKeys) return@mapNotNull null
            if (isDocumentRestricted(doc)) return@mapNotNull null
            val rawUrl = doc.getString("imageUrl") ?: doc.getString("mediaUrl") ?: ""
            val fixedUrl = com.example.data.CdnConfig.getFullMediaUrl(rawUrl)
            if (fixedUrl.isNotBlank() && isUrlOrKeyDeleted(fixedUrl, deletedUrls)) {
                return@mapNotNull null
            }
            val ts = doc.getLong("timestamp") ?: doc.getString("id")?.toLongOrNull() ?: 0L
            val id = doc.getString("id") ?: ts.takeIf { it > 0L }?.toString() ?: doc.id
            val creatorUid = doc.getString("creatorUid") ?: doc.getString("userId") ?: ""
            val rawUname = doc.getString("username")?.takeIf { it.isNotBlank() && it != "user" } ?: "user"
            val matchedUser = resolveMatchedUser(creatorUid, rawUname)
            if (matchedUser == null && creatorUid.isNotBlank()) {
                missingPhotoUids.add(creatorUid)
            }
            val uname = matchedUser?.username?.takeIf { it.isNotBlank() && it != "user" } ?: rawUname
            val display = matchedUser?.name?.takeIf { it.isNotBlank() }
                ?: doc.getString("name")?.takeIf { it.isNotBlank() }
                ?: uname
            val avatar = if (matchedUser != null) {
                ProfilePhotoUtils.normalizeRemotePhotoUrl(matchedUser.profilePic)
            } else {
                ProfilePhotoUtils.resolveAvatarFromFirestoreFields(
                    photoURL = doc.getString("photoURL"),
                    profilePic = doc.getString("creatorAvatar"),
                    avatar = doc.getString("avatar")
                )
            }
            val remoteLikesCount = (doc.getLong("likesCount") ?: 0L).toInt().coerceAtLeast(0)
            val remoteCommentsCount = (doc.getLong("commentsCount") ?: 0L).toInt().coerceAtLeast(0)
            val remoteSharesCount = (doc.getLong("sharesCount") ?: 0L).toInt().coerceAtLeast(0)
            val remoteViewsCount = (doc.getLong("viewsCount") ?: 0L).toInt().coerceAtLeast(0)
            val postKey = "photo_$id"
            val existingPhoto = existingPhotosByKey[doc.id]
                ?: personalPhotosState.value.firstOrNull { it.id == id || it.firestoreDocId == doc.id }

            val hasInFlightLike = listOf(id, postKey, doc.id).any { k ->
                nowMs - (inFlightPostLikeMutations[k] ?: 0L) < mutationWindowMs
            }
            val hasInFlightComment = listOf(id, postKey, doc.id).any { k ->
                nowMs - (inFlightPostCommentMutations[k] ?: 0L) < mutationWindowMs
            }
            val hasInFlightShare = listOf(id, postKey, doc.id).any { k ->
                nowMs - (inFlightPostShareMutations[k] ?: 0L) < mutationWindowMs
            }
            val hasInFlightView = listOf(id, postKey, doc.id).any { k ->
                nowMs - (inFlightPostViewMutations[k] ?: 0L) < mutationWindowMs
            }

            val hasLikedByField = doc.contains("likedBy")
            val likedByList = (doc.get("likedBy") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
            val remoteIsLiked = if (hasLikedByField) {
                (myUid.isNotBlank() && likedByList.contains(myUid)) ||
                    (myUsername.isNotBlank() && likedByList.any { it.equals(myUsername, ignoreCase = true) })
            } else {
                existingLikedSnapshot[postKey] ?: existingLikedSnapshot[id] ?: existingPhoto?.initialIsLiked ?: false
            }

            val resolvedIsLiked = if (hasInFlightLike) {
                existingLikedSnapshot[postKey] ?: existingLikedSnapshot[id] ?: existingPhoto?.initialIsLiked ?: remoteIsLiked
            } else {
                remoteIsLiked
            }
            val resolvedLikesCount = if (hasInFlightLike) {
                existingLikesCountSnapshot[postKey] ?: existingLikesCountSnapshot[id] ?: existingPhoto?.initialLikes ?: remoteLikesCount
            } else {
                remoteLikesCount
            }
            val loadedCommentsSize = maxOf(
                homePostComments.value[postKey]?.size ?: 0,
                homePostComments.value[id]?.size ?: 0,
                homePostComments.value[doc.id]?.size ?: 0
            )
            val resolvedCommentsCount = if (hasInFlightComment) {
                maxOf(remoteCommentsCount, loadedCommentsSize, existingPhoto?.initialComments ?: 0)
            } else {
                maxOf(remoteCommentsCount, loadedCommentsSize)
            }
            val resolvedSharesCount = if (hasInFlightShare) {
                maxOf(remoteSharesCount, existingSharesCountSnapshot[postKey] ?: existingSharesCountSnapshot[id] ?: existingPhoto?.sharesCount ?: 0)
            } else {
                remoteSharesCount
            }
            val resolvedViewsCount = if (hasInFlightView) {
                maxOf(remoteViewsCount, existingPhoto?.viewsCount ?: 0)
            } else {
                remoteViewsCount
            }

            remoteLikesCountByKey[id] = resolvedLikesCount
            remoteLikesCountByKey[postKey] = resolvedLikesCount
            remoteSharesCountByKey[id] = resolvedSharesCount
            remoteSharesCountByKey[postKey] = resolvedSharesCount
            if (hasLikedByField || hasInFlightLike) {
                remoteLikedByKey[id] = resolvedIsLiked
                remoteLikedByKey[postKey] = resolvedIsLiked
            }

            val resolvedShareLink = doc.getString("shareLink")?.takeIf { it.isNotBlank() }
                ?: DeepLinkHelper.buildPostUrl(doc.id)
            photoShareLinkByKey[doc.id] = resolvedShareLink
            photoShareLinkByKey[id] = resolvedShareLink
            val viral = FeedRankingAlgorithm.extractViralMetadata(doc)
            val createdAtMs = FeedRankingAlgorithm.extractCreatedAtMillis(doc, ts)

            FullScreenPhotoData(
                id = id,
                title = doc.getString("caption") ?: doc.getString("title") ?: "",
                imageUrl = fixedUrl,
                creatorName = display,
                creatorUsername = uname,
                creatorAvatar = avatar,
                creatorUid = creatorUid,
                initialLikes = resolvedLikesCount,
                initialComments = resolvedCommentsCount,
                sharesCount = resolvedSharesCount,
                viewsCount = resolvedViewsCount,
                initialIsLiked = resolvedIsLiked,
                timeAgo = if (ts > 0L) formatRelativeTime(ts) else "Just now",
                firestoreDocId = doc.id,
                shareLink = resolvedShareLink,
                isViral = viral.isViral,
                viralDurationDays = viral.viralDurationDays,
                viralDurationHours = viral.viralDurationHours,
                viralExpiresAt = viral.viralExpiresAt,
                createdAtMillis = createdAtMs
            )
        }
        if (missingPhotoUids.isNotEmpty()) {
            ensureUsersLoadedForUids(missingPhotoUids)
        }

        val remoteDocIds = remotePhotos.mapNotNull { it.firestoreDocId }.toSet()
        val remoteIds = remotePhotos.map { it.id }.toSet()
        val remoteUrls = remotePhotos.map { it.imageUrl }.filter { it.isNotBlank() }.toSet()

        val protectedPendingPhotos = personalPhotosState.value.filter { local ->
            val docKey = local.firestoreDocId.orEmpty().ifBlank { local.id }
            (docKey in pendingPostDocIds || local.id in pendingPostDocIds) &&
                local.firestoreDocId !in restrictedDocIds &&
                local.firestoreDocId !in remoteDocIds &&
                local.id !in remoteIds &&
                (local.imageUrl.isBlank() || local.imageUrl !in remoteUrls) &&
                (local.imageUrl.isBlank() || !isUrlOrKeyDeleted(local.imageUrl, deletedUrls))
        }

        val mergedPhotos = FeedRankingAlgorithm.rankPhotos(
            photos = (remotePhotos + protectedPendingPhotos)
                .distinctBy { if (it.imageUrl.isNotBlank()) it.imageUrl else it.id },
            nowMs = nowMs
        )

        personalPhotosState.value = mergedPhotos
        savePersonalPhotosToPrefs()
        scheduleNextViralExpirationCheck()

        val activeIds = mergedPhotos.flatMap {
            listOfNotNull(it.id, "photo_${it.id}", it.firestoreDocId?.takeIf { d -> d.isNotBlank() })
        }.toSet()
        val nextLikesCount = homePostLikesCount.value.filterKeys { it in activeIds }.toMutableMap()
        val nextLikedState = homePostLikedState.value.filterKeys { it in activeIds }.toMutableMap()
        val nextSharesCount = homePostSharesCount.value.filterKeys { it in activeIds }.toMutableMap()
        if (!hasPendingWrites) {
            nextLikesCount.putAll(remoteLikesCountByKey)
            nextLikedState.putAll(remoteLikedByKey)
            nextSharesCount.putAll(remoteSharesCountByKey)
        }
        homePostLikesCount.value = nextLikesCount
        homePostLikedState.value = nextLikedState
        homePostSharesCount.value = nextSharesCount
        homePostComments.value = homePostComments.value.filterKeys { it in activeIds }
        homePostBookmarked.value = homePostBookmarked.value.filterKeys { it in activeIds }

        val openedPost = selectedHomePost.value
        if (openedPost != null) {
            val stillExists = mergedPhotos.firstOrNull {
                (!openedPost.firestoreDocId.isNullOrBlank() && it.firestoreDocId == openedPost.firestoreDocId) ||
                    it.id == openedPost.id ||
                    (openedPost.imageUrl.isNotBlank() && it.imageUrl == openedPost.imageUrl)
            }
            selectedHomePost.value = stillExists
        }

        recalculateCreatorStats()
    }

    private fun mapReelOrVideoDocuments(
        documents: List<DocumentSnapshot>,
        sourceCollection: String,
        deletedUrls: Set<String>,
        pendingDeleteKeys: Set<String>,
        myUid: String,
        myUsername: String,
        usersList: List<ProfileEntity>,
        followingMap: Map<String, Boolean>,
        existingThumbByUrl: Map<String, String>,
        existingUidByUrl: Map<String, String>
    ): List<ReelEntity> {
        val nowMs = System.currentTimeMillis()
        val mutationWindowMs = 15_000L
        val existingById = _reelsState.value.associateBy { it.id }
        val existingByUrl = _reelsState.value.filter { it.mediaUrl.isNotBlank() }.associateBy { it.mediaUrl }
        val missingReelUids = mutableSetOf<String>()

        val mappedList = documents.mapNotNull { doc ->
            if ("$sourceCollection/${doc.id}" in pendingDeleteKeys) return@mapNotNull null
            if (isDocumentRestricted(doc)) return@mapNotNull null
            val rawUrl = doc.getString("mediaUrl") ?: doc.getString("videoUrl") ?: ""
            val fixedUrl = com.example.data.CdnConfig.getFullMediaUrl(rawUrl)
            if (fixedUrl.isNotBlank() && isUrlOrKeyDeleted(fixedUrl, deletedUrls)) {
                return@mapNotNull null
            }
            val ts = doc.getLong("timestamp") ?: doc.getString("id")?.toLongOrNull() ?: 0L
            val reelId = doc.getLong("reelIntId")?.toInt()
                ?: doc.getString("id")?.toLongOrNull()?.toInt()
                ?: ts.takeIf { it > 0L }?.toInt()
                ?: doc.id.hashCode()
            val creatorUid = doc.getString("creatorUid") ?: doc.getString("userId") ?: existingUidByUrl[fixedUrl] ?: ""
            val rawUname = doc.getString("username")?.takeIf { it.isNotBlank() && it != "user" } ?: "user"
            val matchedUser = resolveMatchedUser(creatorUid, rawUname)
            if (matchedUser == null && creatorUid.isNotBlank()) {
                missingReelUids.add(creatorUid)
            }
            val uname = matchedUser?.username?.takeIf { it.isNotBlank() && it != "user" } ?: rawUname
            val display = matchedUser?.name?.takeIf { it.isNotBlank() }
                ?: doc.getString("name")?.takeIf { it.isNotBlank() }
                ?: uname
            val avatar = if (matchedUser != null) {
                ProfilePhotoUtils.normalizeRemotePhotoUrl(matchedUser.profilePic)
            } else {
                ProfilePhotoUtils.resolveAvatarFromFirestoreFields(
                    photoURL = doc.getString("photoURL"),
                    profilePic = doc.getString("creatorAvatar"),
                    avatar = doc.getString("avatar")
                )
            }
            val audioTitle = doc.getString("audioTitle")?.takeIf { it.isNotBlank() } ?: "Original Audio"
            val likedByList = (doc.get("likedBy") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
            val remoteIsLiked = (myUid.isNotBlank() && likedByList.contains(myUid)) ||
                (myUsername.isNotBlank() && likedByList.any { it.equals(myUsername, ignoreCase = true) })
            val isFollowingCreator = isFollowingUser(uname, creatorUid) ||
                (followingMap.entries.firstOrNull { it.key.equals(uname, ignoreCase = true) }?.value == true)

            val existingReel = existingById[reelId] ?: existingByUrl[fixedUrl]
            val hasInFlightLike = nowMs - (inFlightReelLikeMutations[reelId] ?: 0L) < mutationWindowMs
            val hasInFlightComment = nowMs - (inFlightReelCommentMutations[reelId] ?: 0L) < mutationWindowMs
            val hasInFlightShare = nowMs - (inFlightReelShareMutations[reelId] ?: 0L) < mutationWindowMs
            val hasInFlightView = nowMs - (inFlightReelViewMutations[reelId] ?: 0L) < mutationWindowMs

            val remoteLikesCount = (doc.getLong("likesCount") ?: 0L).toInt().coerceAtLeast(0)
            val remoteCommentsCount = (doc.getLong("commentsCount") ?: 0L).toInt().coerceAtLeast(0)
            val remoteSharesCount = (doc.getLong("sharesCount") ?: 0L).toInt().coerceAtLeast(0)
            val remoteViewsCount = (doc.getLong("viewsCount") ?: 0L).toInt().coerceAtLeast(0)
            val loadedReelCommentsSize = reelCommentsByReelId.value[reelId]?.size ?: 0

            val resolvedIsLiked = if (hasInFlightLike && existingReel != null) existingReel.isLiked else remoteIsLiked
            val resolvedLikesCount = if (hasInFlightLike && existingReel != null) existingReel.likesCount else remoteLikesCount
            val resolvedCommentsCount = if (hasInFlightComment && existingReel != null) {
                maxOf(remoteCommentsCount, loadedReelCommentsSize, existingReel.commentsCount)
            } else {
                maxOf(remoteCommentsCount, loadedReelCommentsSize)
            }
            val resolvedSharesCount = if (hasInFlightShare && existingReel != null) {
                maxOf(remoteSharesCount, existingReel.sharesCount)
            } else {
                remoteSharesCount
            }
            val resolvedViewsCount = if (hasInFlightView && existingReel != null) {
                maxOf(remoteViewsCount, existingReel.viewsCount)
            } else {
                remoteViewsCount
            }

            if (fixedUrl.isNotBlank()) {
                reelFirestoreDocIdByMediaUrl[fixedUrl] = doc.id
                reelCollectionByMediaUrl[fixedUrl] = sourceCollection
            }
            if (rawUrl.isNotBlank()) {
                reelFirestoreDocIdByMediaUrl[rawUrl] = doc.id
                reelCollectionByMediaUrl[rawUrl] = sourceCollection
            }
            if (ts > 0L) reelFirestoreDocIdByTimestamp[ts] = doc.id
            reelFirestoreDocIdById[reelId] = doc.id
            reelCollectionById[reelId] = sourceCollection
            val resolvedShareLink = doc.getString("shareLink")?.takeIf { it.isNotBlank() }
                ?: DeepLinkHelper.buildReelUrl(doc.id)
            reelShareLinkByKey[doc.id] = resolvedShareLink
            reelShareLinkByKey[reelId.toString()] = resolvedShareLink
            val viral = FeedRankingAlgorithm.extractViralMetadata(doc)
            val createdAtMs = FeedRankingAlgorithm.extractCreatedAtMillis(doc, ts)

            val rawLowUrl = doc.getString("mediaUrl360p")
                ?: doc.getString("lowQualityMediaUrl")
                ?: ""
            val fixedLowUrl = rawLowUrl.takeIf { it.isNotBlank() }?.let {
                com.example.data.CdnConfig.getFullMediaUrl(it)
            }.orEmpty()

            ReelEntity(
                id = reelId,
                creatorName = display,
                creatorUsername = uname,
                creatorProfilePic = avatar,
                creatorUid = creatorUid,
                mediaUrl = fixedUrl,
                mediaUrl360p = fixedLowUrl,
                thumbnailUrl = doc.getString("thumbnailUrl").orEmpty().ifBlank { existingThumbByUrl[fixedUrl] ?: "" },
                caption = doc.getString("caption") ?: doc.getString("title") ?: "",
                audioTitle = audioTitle,
                likesCount = resolvedLikesCount,
                commentsCount = resolvedCommentsCount,
                sharesCount = resolvedSharesCount,
                viewsCount = resolvedViewsCount,
                isLiked = resolvedIsLiked,
                isFollowingCreator = isFollowingCreator,
                timestamp = ts,
                bgGradientStart = doc.getString("bgGradientStart") ?: "#161616",
                bgGradientEnd = doc.getString("bgGradientEnd") ?: "#161616",
                isViral = viral.isViral,
                viralDurationDays = viral.viralDurationDays,
                viralDurationHours = viral.viralDurationHours,
                viralExpiresAt = viral.viralExpiresAt,
                createdAtMillis = createdAtMs
            )
        }
        if (missingReelUids.isNotEmpty()) {
            ensureUsersLoadedForUids(missingReelUids)
        }
        return mappedList
    }

    private fun applyReelsSnapshot(
        documents: List<DocumentSnapshot>,
        isFromCache: Boolean
    ) {
        if (documents.isEmpty() && isFromCache && cachedRemoteReels.isNotEmpty()) {
            return
        }
        val deletedUrls = prefs.getStringSet("deleted_media_urls", emptySet()) ?: emptySet()
        val pendingDeleteKeys = getPendingDeleteKeys()
        restrictedReelDocIds = documents.filter { isDocumentRestricted(it) }.map { it.id }.toSet()

        val existingThumbByUrl = _reelsState.value
            .filter { it.mediaUrl.isNotBlank() && it.thumbnailUrl.isNotBlank() }
            .associate { it.mediaUrl to it.thumbnailUrl }
        val existingUidByUrl = _reelsState.value
            .filter { it.mediaUrl.isNotBlank() && it.creatorUid.isNotBlank() }
            .associate { it.mediaUrl to it.creatorUid }

        cachedRemoteReels = mapReelOrVideoDocuments(
            documents = documents,
            sourceCollection = "reels",
            deletedUrls = deletedUrls,
            pendingDeleteKeys = pendingDeleteKeys,
            myUid = activeUserUid().orEmpty(),
            myUsername = _profileState.value.username.trim(),
            usersList = allUsers.value,
            followingMap = otherUserIsFollowing.value,
            existingThumbByUrl = existingThumbByUrl,
            existingUidByUrl = existingUidByUrl
        )
        publishMergedReelsAndVideos()
    }

    private fun applyVideosSnapshot(
        documents: List<DocumentSnapshot>,
        isFromCache: Boolean
    ) {
        if (documents.isEmpty() && isFromCache && cachedRemoteVideos.isNotEmpty()) {
            return
        }
        val deletedUrls = prefs.getStringSet("deleted_media_urls", emptySet()) ?: emptySet()
        val pendingDeleteKeys = getPendingDeleteKeys()
        restrictedVideoDocIds = documents.filter { isDocumentRestricted(it) }.map { it.id }.toSet()

        val existingThumbByUrl = _reelsState.value
            .filter { it.mediaUrl.isNotBlank() && it.thumbnailUrl.isNotBlank() }
            .associate { it.mediaUrl to it.thumbnailUrl }
        val existingUidByUrl = _reelsState.value
            .filter { it.mediaUrl.isNotBlank() && it.creatorUid.isNotBlank() }
            .associate { it.mediaUrl to it.creatorUid }

        cachedRemoteVideos = mapReelOrVideoDocuments(
            documents = documents,
            sourceCollection = "videos",
            deletedUrls = deletedUrls,
            pendingDeleteKeys = pendingDeleteKeys,
            myUid = activeUserUid().orEmpty(),
            myUsername = _profileState.value.username.trim(),
            usersList = allUsers.value,
            followingMap = otherUserIsFollowing.value,
            existingThumbByUrl = existingThumbByUrl,
            existingUidByUrl = existingUidByUrl
        )
        publishMergedReelsAndVideos()
    }

    private fun publishMergedReelsAndVideos() {
        val deletedUrls = prefs.getStringSet("deleted_media_urls", emptySet()) ?: emptySet()
        val pendingReelDocIds = getPendingUploadDocIds("reels")
        val combinedRemote = cachedRemoteReels + cachedRemoteVideos
        val restrictedIds = restrictedReelDocIds + restrictedVideoDocIds

        val remoteIds = combinedRemote.map { it.id }.toSet()
        val remoteUrls = combinedRemote.map { it.mediaUrl }.filter { it.isNotBlank() }.toSet()
        val protectedPendingReels = _reelsState.value.filter { local ->
            val safeOwner = local.creatorUsername.lowercase().replace(Regex("[^a-z0-9_]"), "").ifEmpty { "user" }.take(32)
            val candidateDocId = if (local.timestamp > 0L) "reel_${safeOwner}_${local.timestamp}" else ""
            (candidateDocId in pendingReelDocIds || pendingReelDocIds.any { it.endsWith("_${local.timestamp}") }) &&
                candidateDocId !in restrictedIds &&
                local.id !in remoteIds &&
                (local.mediaUrl.isBlank() || local.mediaUrl !in remoteUrls) &&
                (local.mediaUrl.isBlank() || !isUrlOrKeyDeleted(local.mediaUrl, deletedUrls))
        }

        val nowMs = System.currentTimeMillis()
        val mergedReels = FeedRankingAlgorithm.rankReels(
            reels = (combinedRemote + protectedPendingReels)
                .distinctBy { if (it.mediaUrl.isNotBlank()) it.mediaUrl else "${it.id}_${it.timestamp}" },
            nowMs = nowMs
        )

        _reelsState.value = mergedReels
        saveReelsToPrefs()
        scheduleNextViralExpirationCheck()
        recalculateCreatorStats()

        val activeIds = mergedReels.map { it.id }.toSet()
        val activeUrls = mergedReels.map { it.mediaUrl }.filter { it.isNotBlank() }.toSet()
        watchHistory.value = watchHistory.value.filter { item ->
            item.id in activeIds || (item.mediaUrl.isNotBlank() && item.mediaUrl in activeUrls)
        }
        bookmarkedReelIds.value = bookmarkedReelIds.value.intersect(activeIds)
        selectedReelForPreview.value = selectedReelForPreview.value?.let { currentPreview ->
            mergedReels.firstOrNull {
                it.id == currentPreview.id || (currentPreview.mediaUrl.isNotBlank() && it.mediaUrl == currentPreview.mediaUrl)
            }
        }

        if (searchQuery.value.isNotBlank()) {
            searchResultPosts.value = mergedReels.filter {
                it.caption.contains(searchQuery.value, ignoreCase = true) ||
                    it.creatorUsername.contains(searchQuery.value, ignoreCase = true)
            }
        }
    }

    private fun scheduleNextViralExpirationCheck() {
        viralExpirationJob?.cancel()
        val nowMs = System.currentTimeMillis()
        val earliestExpiryMs = FeedRankingAlgorithm.findEarliestFutureExpiryMs(
            photos = personalPhotosState.value,
            reels = _reelsState.value,
            stories = allStories.value,
            nowMs = nowMs
        ) ?: return

        viralExpirationJob = viewModelScope.launch {
            while (isActive) {
                val currentMs = System.currentTimeMillis()
                val nextExpiry = FeedRankingAlgorithm.findEarliestFutureExpiryMs(
                    photos = personalPhotosState.value,
                    reels = _reelsState.value,
                    stories = allStories.value,
                    nowMs = currentMs
                ) ?: break
                val remainingMs = nextExpiry - currentMs
                if (remainingMs <= 0L) {
                    rerankFeedsForViralExpiration(currentMs)
                } else {
                    delay(minOf(remainingMs + 150L, 60_000L))
                    val afterWaitMs = System.currentTimeMillis()
                    if (afterWaitMs >= nextExpiry) {
                        rerankFeedsForViralExpiration(afterWaitMs)
                    }
                }
            }
        }
    }

    private fun rerankFeedsForViralExpiration(nowMs: Long = System.currentTimeMillis()) {
        val rankedPhotos = FeedRankingAlgorithm.rankPhotos(personalPhotosState.value, nowMs)
        if (rankedPhotos != personalPhotosState.value) {
            personalPhotosState.value = rankedPhotos
            savePersonalPhotosToPrefs()
        }

        val rankedReels = FeedRankingAlgorithm.rankReels(_reelsState.value, nowMs)
        if (rankedReels != _reelsState.value) {
            _reelsState.value = rankedReels
            saveReelsToPrefs()
        }

        val expiredLocalStories = allStories.value.filter { FeedRankingAlgorithm.isStoryExpired(it, nowMs) }
        if (expiredLocalStories.isNotEmpty()) {
            cleanupExpiredLocalStoriesIfOwner(expiredLocalStories)
        }
        val rankedStories = FeedRankingAlgorithm.rankStories(
            FeedRankingAlgorithm.filterActiveStories(allStories.value, nowMs),
            nowMs
        )
        if (rankedStories != allStories.value) {
            allStories.value = rankedStories
            saveStoriesToPrefs()
            recalculateCreatorStats()
        }
        currentStoryState.value?.let { active ->
            if (FeedRankingAlgorithm.isStoryExpired(active, nowMs)) {
                currentStoryState.value = null
            }
        }

        val q = searchQuery.value.trim()
        if (q.isNotEmpty()) {
            searchResultPosts.value = rankedReels.filter {
                it.caption.contains(q, ignoreCase = true) ||
                    it.creatorUsername.contains(q, ignoreCase = true)
            }
        }
    }

    fun refreshHomeFeed(showIndicator: Boolean = true, onComplete: () -> Unit = {}) {
        startListeningToFeedAndContent()
        refreshFeedJob?.cancel()
        val launchedJob = viewModelScope.launch {
            if (showIndicator) {
                isHomeRefreshing.value = true
            }
            try {
                flushPendingFirestoreDocs()

                suspend fun fetchLatest(collection: String): com.google.firebase.firestore.QuerySnapshot? =
                    withContext(Dispatchers.IO) {
                        try {
                            withTimeoutOrNull(8000L) {
                                awaitTask(
                                    db.collection(collection)
                                        .limit(200)
                                        .get(com.google.firebase.firestore.Source.SERVER)
                                )
                            }
                        } catch (_: Exception) {
                            try {
                                withTimeoutOrNull(8000L) {
                                    awaitTask(db.collection(collection).limit(200).get())
                                }
                            } catch (e: Exception) {
                                android.util.Log.w("YouSnapViewModel", "Firestore $collection fetch notice: ${e.message}")
                                null
                            }
                        }
                    }

                val storiesSnapshot = fetchLatest("stories")
                val postsSnapshot = fetchLatest("posts")
                val reelsSnapshot = fetchLatest("reels")
                val videosSnapshot = fetchLatest("videos")
                val commentsSnapshot = fetchLatest("comments")
                val reelCommentsSnapshot = fetchLatest("reels_comments")

                if (commentsSnapshot != null) {
                    applyHomeCommentsSnapshot(commentsSnapshot.documents, commentsSnapshot.metadata.isFromCache)
                }
                if (reelCommentsSnapshot != null) {
                    applyReelCommentsSnapshot(reelCommentsSnapshot.documents, reelCommentsSnapshot.metadata.isFromCache)
                }
                if (storiesSnapshot != null) {
                    applyStoriesSnapshot(storiesSnapshot.documents, storiesSnapshot.metadata.isFromCache)
                }
                if (postsSnapshot != null) {
                    applyPostsSnapshot(
                        postsSnapshot.documents,
                        postsSnapshot.metadata.isFromCache,
                        postsSnapshot.metadata.hasPendingWrites()
                    )
                }
                if (reelsSnapshot != null) {
                    applyReelsSnapshot(reelsSnapshot.documents, reelsSnapshot.metadata.isFromCache)
                }
                if (videosSnapshot != null) {
                    applyVideosSnapshot(videosSnapshot.documents, videosSnapshot.metadata.isFromCache)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("YouSnapViewModel", "refreshHomeFeed error: ${e.message}")
            } finally {
                if (refreshFeedJob === kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]) {
                    isHomeRefreshing.value = false
                }
                onComplete()
            }
        }
        refreshFeedJob = launchedJob
    }

    private fun applyHomeCommentsSnapshot(
        documents: List<DocumentSnapshot>,
        isFromCache: Boolean
    ) {
        if (documents.isEmpty() && isFromCache && homePostComments.value.isNotEmpty()) {
            return
        }
        val grouped = mutableMapOf<String, MutableList<CommentEntity>>()
        val seenSignatures = mutableSetOf<String>()

        fun addForKey(key: String, entity: CommentEntity) {
            if (key.isBlank()) return
            val sig = "$key|${entity.username}|${entity.text}|${entity.timestamp}"
            if (seenSignatures.add(sig)) {
                grouped.getOrPut(key) { mutableListOf() }.add(entity)
            }
        }

        val missingCommentUids = mutableSetOf<String>()
        for (doc in documents) {
            val rawPostId = doc.getString("postId")?.trim().orEmpty()
            val cleanPostId = doc.getString("cleanPostId")?.trim()?.takeIf { it.isNotBlank() }
                ?: rawPostId.removePrefix("photo_")
            val firestoreDocId = doc.getString("firestoreDocId")?.trim().orEmpty()
            if (rawPostId.isBlank() && cleanPostId.isBlank() && firestoreDocId.isBlank()) continue

            val rawUsername = doc.getString("username")?.takeIf { it.isNotBlank() } ?: "user"
            val userUid = doc.getString("userUid")?.trim().orEmpty()
            val matchedUser = resolveMatchedUser(userUid, rawUsername)
            if (matchedUser == null && userUid.isNotBlank()) {
                missingCommentUids.add(userUid)
            }
            val username = matchedUser?.username?.takeIf { it.isNotBlank() && it != "user" } ?: rawUsername
            val displayName = matchedUser?.name?.takeIf { it.isNotBlank() }
                ?: doc.getString("userName")?.takeIf { it.isNotBlank() }
                ?: username
            val userAvatar = if (matchedUser != null) {
                ProfilePhotoUtils.normalizeRemotePhotoUrl(matchedUser.profilePic)
            } else {
                ProfilePhotoUtils.normalizeRemotePhotoUrl(doc.getString("userAvatar"))
            }
            val text = doc.getString("text")?.trim().orEmpty()
            if (text.isBlank()) continue
            val ts = doc.getLong("timestamp") ?: System.currentTimeMillis()
            val intId = (doc.getLong("id")?.toInt()) ?: doc.id.hashCode()
            val entity = CommentEntity(
                id = intId,
                postId = rawPostId.ifBlank { "photo_$cleanPostId" },
                username = username,
                userUid = userUid,
                displayName = displayName,
                userAvatar = userAvatar,
                text = text,
                timestamp = ts
            )

            if (cleanPostId.isNotBlank()) {
                addForKey(cleanPostId, entity)
                addForKey("photo_$cleanPostId", entity)
            }
            if (rawPostId.isNotBlank()) {
                addForKey(rawPostId, entity)
            }
            if (firestoreDocId.isNotBlank()) {
                addForKey(firestoreDocId, entity)
            }
        }
        if (missingCommentUids.isNotEmpty()) {
            ensureUsersLoadedForUids(missingCommentUids)
        }

        // Preserve any very recent optimistic local comments not yet returned by server snapshot
        val recentCutoff = System.currentTimeMillis() - 15_000L
        homePostComments.value.forEach { (key, existingList) ->
            existingList.filter { it.timestamp >= recentCutoff }.forEach { recent ->
                addForKey(key, recent)
            }
        }

        val sortedMap = grouped.mapValues { (_, list) -> list.sortedBy { it.timestamp } }
        homePostComments.value = sortedMap
        saveHomeCommentsToPrefs()

        personalPhotosState.value = personalPhotosState.value.map { photo ->
            val countFromComments = maxOf(
                sortedMap["photo_${photo.id}"]?.size ?: 0,
                sortedMap[photo.id]?.size ?: 0,
                photo.firestoreDocId?.let { sortedMap[it]?.size ?: 0 } ?: 0
            )
            if (countFromComments > photo.initialComments) {
                photo.copy(initialComments = countFromComments)
            } else photo
        }
        selectedHomePost.value = selectedHomePost.value?.let { opened ->
            personalPhotosState.value.firstOrNull {
                it.id == opened.id || (!opened.firestoreDocId.isNullOrBlank() && it.firestoreDocId == opened.firestoreDocId)
            } ?: opened
        }
    }

    private fun applyReelCommentsSnapshot(
        documents: List<DocumentSnapshot>,
        isFromCache: Boolean
    ) {
        if (documents.isEmpty() && isFromCache && reelCommentsByReelId.value.isNotEmpty()) {
            return
        }
        val grouped = mutableMapOf<Int, MutableList<CommentEntity>>()
        val seenSignatures = mutableSetOf<String>()
        val missingCommentUids = mutableSetOf<String>()

        for (doc in documents) {
            val rawReelId = doc.getString("reelId")?.trim()
                ?: doc.getLong("reelId")?.toString()
                ?: ""
            val reelDocId = doc.getString("reelDocId")?.trim().orEmpty()
            val resolvedReelId = rawReelId.toIntOrNull()
                ?: reelFirestoreDocIdById.entries.firstOrNull { it.value == reelDocId }?.key
                ?: continue
            val rawUsername = doc.getString("username")?.takeIf { it.isNotBlank() } ?: "user"
            val userUid = doc.getString("userUid")?.trim().orEmpty()
            val matchedUser = resolveMatchedUser(userUid, rawUsername)
            if (matchedUser == null && userUid.isNotBlank()) {
                missingCommentUids.add(userUid)
            }
            val username = matchedUser?.username?.takeIf { it.isNotBlank() && it != "user" } ?: rawUsername
            val displayName = matchedUser?.name?.takeIf { it.isNotBlank() }
                ?: doc.getString("userName")?.takeIf { it.isNotBlank() }
                ?: username
            val userAvatar = if (matchedUser != null) {
                ProfilePhotoUtils.normalizeRemotePhotoUrl(matchedUser.profilePic)
            } else {
                ProfilePhotoUtils.normalizeRemotePhotoUrl(doc.getString("userAvatar"))
            }
            val text = doc.getString("text")?.trim().orEmpty()
            if (text.isBlank()) continue
            val ts = doc.getLong("timestamp") ?: System.currentTimeMillis()
            val intId = (doc.getLong("id")?.toInt()) ?: doc.id.hashCode()
            val sig = "$resolvedReelId|$username|$text|$ts"
            if (seenSignatures.add(sig)) {
                grouped.getOrPut(resolvedReelId) { mutableListOf() }.add(
                    CommentEntity(
                        id = intId,
                        reelId = resolvedReelId,
                        username = username,
                        userUid = userUid,
                        displayName = displayName,
                        userAvatar = userAvatar,
                        text = text,
                        timestamp = ts
                    )
                )
            }
        }
        if (missingCommentUids.isNotEmpty()) {
            ensureUsersLoadedForUids(missingCommentUids)
        }

        val recentCutoff = System.currentTimeMillis() - 15_000L
        reelCommentsByReelId.value.forEach { (rId, existingList) ->
            existingList.filter { it.timestamp >= recentCutoff }.forEach { recent ->
                val sig = "$rId|${recent.username}|${recent.text}|${recent.timestamp}"
                if (seenSignatures.add(sig)) {
                    grouped.getOrPut(rId) { mutableListOf() }.add(recent)
                }
            }
        }

        val sortedMap = grouped.mapValues { (_, list) -> list.sortedBy { it.timestamp } }
        reelCommentsByReelId.value = sortedMap
        saveReelCommentsToPrefs()

        val activeId = activeCommentsReelId
        if (activeId != null) {
            activeReelComments.value = sortedMap[activeId].orEmpty()
        }

        _reelsState.value = _reelsState.value.map { reel ->
            val countFromComments = sortedMap[reel.id]?.size ?: 0
            if (countFromComments > reel.commentsCount) {
                reel.copy(commentsCount = countFromComments)
            } else reel
        }
        selectedReelForPreview.value = selectedReelForPreview.value?.let { currentPreview ->
            _reelsState.value.firstOrNull { it.id == currentPreview.id } ?: currentPreview
        }
    }

    fun loadCommentsForHomePost(postId: String, firestoreDocId: String? = null) {
        val cleanId = postId.removePrefix("photo_")
        val photoKey = "photo_$cleanId"
        val docId = firestoreDocId?.takeIf { it.isNotBlank() }
            ?: personalPhotosState.value.firstOrNull { it.id == cleanId || it.id == postId }?.firestoreDocId

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val collectedDocs = LinkedHashMap<String, DocumentSnapshot>()
                val queries = buildList {
                    if (photoKey.isNotBlank()) add(db.collection("comments").whereEqualTo("postId", photoKey).get())
                    if (cleanId.isNotBlank()) {
                        add(db.collection("comments").whereEqualTo("postId", cleanId).get())
                        add(db.collection("comments").whereEqualTo("cleanPostId", cleanId).get())
                    }
                    if (!docId.isNullOrBlank()) {
                        add(db.collection("comments").whereEqualTo("firestoreDocId", docId).get())
                        add(db.collection("comments").whereEqualTo("postId", docId).get())
                    }
                }
                for (task in queries) {
                    val snap = withTimeoutOrNull(5000L) { awaitTask(task) } ?: continue
                    snap.documents.forEach { collectedDocs[it.id] = it }
                }
                if (collectedDocs.isNotEmpty()) {
                    val missingUids = mutableSetOf<String>()
                    val mergedList = collectedDocs.values.mapNotNull { doc ->
                        val text = doc.getString("text")?.trim().orEmpty()
                        if (text.isBlank()) return@mapNotNull null
                        val rawUname = doc.getString("username")?.takeIf { it.isNotBlank() } ?: "user"
                        val userUid = doc.getString("userUid")?.trim().orEmpty()
                        val matched = resolveMatchedUser(userUid, rawUname)
                        if (matched == null && userUid.isNotBlank()) missingUids.add(userUid)
                        val uname = matched?.username?.takeIf { it.isNotBlank() && it != "user" } ?: rawUname
                        val displayName = matched?.name?.takeIf { it.isNotBlank() }
                            ?: doc.getString("userName")?.takeIf { it.isNotBlank() }
                            ?: uname
                        val userAvatar = if (matched != null) {
                            ProfilePhotoUtils.normalizeRemotePhotoUrl(matched.profilePic)
                        } else {
                            ProfilePhotoUtils.normalizeRemotePhotoUrl(doc.getString("userAvatar"))
                        }
                        val ts = doc.getLong("timestamp") ?: System.currentTimeMillis()
                        CommentEntity(
                            id = doc.getLong("id")?.toInt() ?: doc.id.hashCode(),
                            postId = photoKey,
                            username = uname,
                            userUid = userUid,
                            displayName = displayName,
                            userAvatar = userAvatar,
                            text = text,
                            timestamp = ts
                        )
                    }.distinctBy { "${it.username}|${it.text}|${it.timestamp}" }
                        .sortedBy { it.timestamp }
                    if (missingUids.isNotEmpty()) ensureUsersLoadedForUids(missingUids)

                    withContext(Dispatchers.Main) {
                        val currentMap = homePostComments.value.toMutableMap()
                        val existing = (currentMap[photoKey].orEmpty() + currentMap[cleanId].orEmpty() + mergedList)
                            .distinctBy { "${it.username}|${it.text}|${it.timestamp}" }
                            .sortedBy { it.timestamp }
                        currentMap[photoKey] = existing
                        if (cleanId.isNotBlank()) currentMap[cleanId] = existing
                        if (!docId.isNullOrBlank()) currentMap[docId] = existing
                        homePostComments.value = currentMap
                        saveHomeCommentsToPrefs()
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("YouSnapViewModel", "loadCommentsForHomePost notice: ${e.message}")
            }
        }
    }

    fun loadCommentsForReel(id: Int) {
        activeCommentsReelId = id
        activeReelComments.value = reelCommentsByReelId.value[id].orEmpty()
        db.collection("reels_comments").whereEqualTo("reelId", id.toString()).get().addOnSuccessListener { snapshot ->
            val missingUids = mutableSetOf<String>()
            val list = snapshot.documents.mapNotNull { doc ->
                val text = doc.getString("text")?.trim().orEmpty()
                if (text.isBlank()) return@mapNotNull null
                val rawUname = doc.getString("username")?.takeIf { it.isNotBlank() } ?: "user"
                val userUid = doc.getString("userUid")?.trim().orEmpty()
                val matched = resolveMatchedUser(userUid, rawUname)
                if (matched == null && userUid.isNotBlank()) missingUids.add(userUid)
                val uname = matched?.username?.takeIf { it.isNotBlank() && it != "user" } ?: rawUname
                val displayName = matched?.name?.takeIf { it.isNotBlank() }
                    ?: doc.getString("userName")?.takeIf { it.isNotBlank() }
                    ?: uname
                val userAvatar = if (matched != null) {
                    ProfilePhotoUtils.normalizeRemotePhotoUrl(matched.profilePic)
                } else {
                    ProfilePhotoUtils.normalizeRemotePhotoUrl(doc.getString("userAvatar"))
                }
                CommentEntity(
                    id = doc.getLong("id")?.toInt() ?: doc.id.hashCode(),
                    reelId = id,
                    username = uname,
                    userUid = userUid,
                    displayName = displayName,
                    userAvatar = userAvatar,
                    text = text,
                    timestamp = doc.getLong("timestamp") ?: System.currentTimeMillis()
                )
            }
            if (missingUids.isNotEmpty()) ensureUsersLoadedForUids(missingUids)
            val merged = (reelCommentsByReelId.value[id].orEmpty() + list)
                .distinctBy { "${it.username}|${it.text}|${it.timestamp}" }
                .sortedBy { it.timestamp }
            reelCommentsByReelId.value = reelCommentsByReelId.value + (id to merged)
            if (activeCommentsReelId == id) {
                activeReelComments.value = merged
            }
            saveReelCommentsToPrefs()
        }
    }

    fun toggleLikeHomePost(postId: String) {
        val cleanId = postId.removePrefix("photo_")
        val photoKey = "photo_$cleanId"
        val isCurrentlyLiked = homePostLikedState.value[photoKey]
            ?: homePostLikedState.value[postId]
            ?: homePostLikedState.value[cleanId]
            ?: false
        val newLiked = !isCurrentlyLiked
        val targetPhoto = personalPhotosState.value.find { it.id == cleanId || it.id == postId }
            ?: selectedHomePost.value?.takeIf { it.id == cleanId || it.id == postId }
        val baseCount = homePostLikesCount.value[photoKey]
            ?: homePostLikesCount.value[postId]
            ?: homePostLikesCount.value[cleanId]
            ?: targetPhoto?.initialLikes
            ?: 0
        val newCount = if (newLiked) baseCount + 1 else (baseCount - 1).coerceAtLeast(0)

        val keys = listOfNotNull(postId, cleanId, photoKey, targetPhoto?.firestoreDocId?.takeIf { it.isNotBlank() }).distinct()
        val nowMs = System.currentTimeMillis()
        keys.forEach { inFlightPostLikeMutations[it] = nowMs }

        homePostLikedState.value = homePostLikedState.value + keys.associateWith { newLiked }
        homePostLikesCount.value = homePostLikesCount.value + keys.associateWith { newCount }
        personalPhotosState.value = personalPhotosState.value.map { p ->
            if (p.id == cleanId || p.id == postId || (targetPhoto != null && p.firestoreDocId == targetPhoto.firestoreDocId && !p.firestoreDocId.isNullOrBlank())) {
                p.copy(initialLikes = newCount, initialIsLiked = newLiked)
            } else p
        }
        selectedHomePost.value = selectedHomePost.value?.let { opened ->
            if (opened.id == cleanId || opened.id == postId) opened.copy(initialLikes = newCount, initialIsLiked = newLiked) else opened
        }
        savePersonalPhotosToPrefs()

        syncPostLikeToFirestore(targetPhoto, cleanId, newLiked, newCount)
    }

    fun notifyPhotoLikedFromViewer(photo: FullScreenPhotoData, isLiked: Boolean, newCount: Int) {
        val cleanId = photo.id.removePrefix("photo_")
        val keys = listOfNotNull(photo.id, cleanId, "photo_$cleanId", photo.firestoreDocId?.takeIf { it.isNotBlank() }).distinct()
        val nowMs = System.currentTimeMillis()
        keys.forEach { inFlightPostLikeMutations[it] = nowMs }

        homePostLikedState.value = homePostLikedState.value + keys.associateWith { isLiked }
        homePostLikesCount.value = homePostLikesCount.value + keys.associateWith { newCount }
        personalPhotosState.value = personalPhotosState.value.map { p ->
            if (p.id == photo.id || p.id == cleanId || (photo.imageUrl.isNotBlank() && p.imageUrl == photo.imageUrl)) {
                p.copy(initialLikes = newCount, initialIsLiked = isLiked)
            } else p
        }
        selectedHomePost.value = selectedHomePost.value?.let { opened ->
            if (opened.id == photo.id || opened.id == cleanId) opened.copy(initialLikes = newCount, initialIsLiked = isLiked) else opened
        }
        savePersonalPhotosToPrefs()

        syncPostLikeToFirestore(photo, cleanId, isLiked, newCount)
    }

    private suspend fun resolvePostDocRefs(
        targetPhoto: FullScreenPhotoData?,
        cleanId: String
    ): List<com.google.firebase.firestore.DocumentReference> {
        val refs = LinkedHashMap<String, com.google.firebase.firestore.DocumentReference>()
        val directDocId = targetPhoto?.firestoreDocId?.takeIf { it.isNotBlank() }
        if (directDocId != null) {
            val directRef = db.collection("posts").document(directDocId)
            val snap = try { withTimeoutOrNull(5000L) { awaitTask(directRef.get()) } } catch (_: Exception) { null }
            if (snap != null && snap.exists()) {
                refs[directRef.path] = directRef
            }
        }
        if (refs.isEmpty() && cleanId.isNotBlank()) {
            val snap = try {
                withTimeoutOrNull(5000L) {
                    awaitTask(db.collection("posts").whereEqualTo("id", cleanId).limit(3).get())
                }
            } catch (_: Exception) { null }
            snap?.documents?.forEach { refs[it.reference.path] = it.reference }
        }
        if (refs.isEmpty() && targetPhoto != null && targetPhoto.imageUrl.isNotBlank()) {
            val snap = try {
                withTimeoutOrNull(5000L) {
                    awaitTask(db.collection("posts").whereEqualTo("imageUrl", targetPhoto.imageUrl).limit(3).get())
                }
            } catch (_: Exception) { null }
            snap?.documents?.forEach { refs[it.reference.path] = it.reference }
        }
        if (refs.isEmpty() && directDocId != null) {
            refs["posts/$directDocId"] = db.collection("posts").document(directDocId)
        }
        return refs.values.toList()
    }

    private fun syncPostLikeToFirestore(
        targetPhoto: FullScreenPhotoData?,
        cleanId: String,
        newLiked: Boolean,
        expectedCount: Int
    ) {
        val myUid = activeUserUid().orEmpty().ifBlank { _profileState.value.username.ifBlank { "user" } }
        val myUsername = _profileState.value.username.trim()
        val mutationKeys = listOfNotNull(cleanId, "photo_$cleanId", targetPhoto?.id, targetPhoto?.firestoreDocId).distinct()

        viewModelScope.launch(Dispatchers.IO) {
            try {
                try { db.enableNetwork() } catch (_: Exception) {}
                flushPendingFirestoreDocs()
                val refs = resolvePostDocRefs(targetPhoto, cleanId)
                for (ref in refs) {
                    val snap = try { withTimeoutOrNull(5000L) { awaitTask(ref.get()) } } catch (_: Exception) { null }
                    val existingLikedBy = (snap?.get("likedBy") as? List<*>)?.mapNotNull { it?.toString() }?.toMutableList()
                        ?: mutableListOf()
                    val alreadyContainsMe = existingLikedBy.contains(myUid) ||
                        (myUsername.isNotBlank() && existingLikedBy.any { it.equals(myUsername, ignoreCase = true) })
                    val currentCount = (snap?.getLong("likesCount") ?: 0L).toInt().coerceAtLeast(0)
                    val nextCount = if (newLiked) {
                        if (alreadyContainsMe) maxOf(currentCount, expectedCount) else currentCount + 1
                    } else {
                        if (alreadyContainsMe) (currentCount - 1).coerceAtLeast(0) else expectedCount.coerceAtLeast(0)
                    }

                    if (newLiked) {
                        if (!existingLikedBy.contains(myUid)) existingLikedBy.add(myUid)
                    } else {
                        existingLikedBy.removeAll { it == myUid || (myUsername.isNotBlank() && it.equals(myUsername, ignoreCase = true)) }
                    }

                    val payload = mapOf(
                        "likesCount" to nextCount,
                        "likedBy" to existingLikedBy.distinct()
                    )
                    for (attempt in 1..3) {
                        try {
                            withTimeoutOrNull(10_000L) {
                                awaitTask(ref.set(payload, SetOptions.merge()))
                            }
                            break
                        } catch (_: Exception) {
                            if (attempt < 3) delay(attempt * 500L)
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("YouSnapViewModel", "Post like sync notice: ${e.message}")
            } finally {
                mutationKeys.forEach { inFlightPostLikeMutations.remove(it) }
            }
        }

        if (newLiked && targetPhoto != null) {
            val safeSender = _profileState.value.username.lowercase().replace(Regex("[^a-z0-9_]"), "").ifBlank { "user" }
            createAndPushFirestoreNotification(
                type = "like",
                recipientUsername = targetPhoto.creatorUsername,
                recipientUid = targetPhoto.creatorUid,
                detail = "liked your photo.",
                postId = targetPhoto.firestoreDocId ?: targetPhoto.id,
                postMediaUrl = targetPhoto.imageUrl,
                fixedDocId = "notif_like_${safeSender}_${targetPhoto.id}"
            )
        }
    }

    fun incrementPostShares(photo: FullScreenPhotoData) {
        val cleanId = photo.id.removePrefix("photo_")
        val photoKey = "photo_$cleanId"
        val currentShares = homePostSharesCount.value[photoKey]
            ?: homePostSharesCount.value[photo.id]
            ?: homePostSharesCount.value[cleanId]
            ?: photo.sharesCount
        val nextShares = currentShares + 1
        val keys = listOfNotNull(photo.id, cleanId, photoKey, photo.firestoreDocId?.takeIf { it.isNotBlank() }).distinct()
        val nowMs = System.currentTimeMillis()
        keys.forEach { inFlightPostShareMutations[it] = nowMs }

        homePostSharesCount.value = homePostSharesCount.value + keys.associateWith { nextShares }
        personalPhotosState.value = personalPhotosState.value.map { p ->
            if (p.id == photo.id || p.id == cleanId || (photo.imageUrl.isNotBlank() && p.imageUrl == photo.imageUrl)) {
                p.copy(sharesCount = nextShares)
            } else p
        }
        selectedHomePost.value = selectedHomePost.value?.let { opened ->
            if (opened.id == photo.id || opened.id == cleanId) opened.copy(sharesCount = nextShares) else opened
        }
        savePersonalPhotosToPrefs()

        viewModelScope.launch(Dispatchers.IO) {
            try {
                try { db.enableNetwork() } catch (_: Exception) {}
                flushPendingFirestoreDocs()
                val refs = resolvePostDocRefs(photo, cleanId)
                for (ref in refs) {
                    for (attempt in 1..3) {
                        try {
                            withTimeoutOrNull(10_000L) {
                                awaitTask(ref.set(mapOf("sharesCount" to FieldValue.increment(1)), SetOptions.merge()))
                            }
                            break
                        } catch (_: Exception) {
                            if (attempt < 3) delay(attempt * 500L)
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("YouSnapViewModel", "Post share sync notice: ${e.message}")
            } finally {
                keys.forEach { inFlightPostShareMutations.remove(it) }
            }
        }
    }

    fun toggleBookmarkHomePost(postId: String): Boolean {
        val current = homePostBookmarked.value[postId] ?: false
        val new = !current
        homePostBookmarked.value = homePostBookmarked.value + (postId to new)
        return new
    }

    fun deletePhotoPost(postId: String, imageUrl: String, creatorUsername: String, creatorUid: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            val trimmedPostId = postId.trim()
            val cleanId = trimmedPostId.removePrefix("photo_")
            val targetPhoto = personalPhotosState.value.find {
                (trimmedPostId.isNotEmpty() && (it.id == trimmedPostId || it.id == cleanId || it.firestoreDocId == trimmedPostId)) ||
                    (imageUrl.isNotBlank() && it.imageUrl == imageUrl)
            }
            val effectiveUrl = imageUrl.ifBlank { targetPhoto?.imageUrl.orEmpty() }
            val effectiveOwner = creatorUsername.ifBlank { targetPhoto?.creatorUsername.orEmpty() }
            val effectiveUid = creatorUid.ifBlank { targetPhoto?.creatorUid.orEmpty() }
            if (!isOwnedByCurrentUser(effectiveOwner, effectiveUid)) {
                android.util.Log.w("YouSnapViewModel", "Blocked unauthorized photo delete attempt for @$effectiveOwner")
                Toast.makeText(app, "You can only delete your own posts.", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val safeOwner = effectiveOwner.lowercase().replace(Regex("[^a-z0-9_]"), "").ifEmpty { "user" }.take(32)
            val targetKey = extractSupabaseFilename(effectiveUrl)
            val targetFullUrl = com.example.data.CdnConfig.getFullMediaUrl(effectiveUrl)

            // 1. Immediately remove from local state & mark deleted so UI & Insights update instantly
            if (effectiveUrl.isNotEmpty()) {
                markUrlDeleted(effectiveUrl)
                if (effectiveUrl.startsWith("/") || effectiveUrl.startsWith("file:", ignoreCase = true)) {
                    try { File(effectiveUrl.removePrefix("file://")).delete() } catch (_: Exception) {}
                }
            }
            personalPhotosState.value = personalPhotosState.value.filter { photo ->
                val photoKey = extractSupabaseFilename(photo.imageUrl)
                val matchesPostId = trimmedPostId.isNotEmpty() && (
                    photo.id == trimmedPostId ||
                        photo.id == cleanId ||
                        photo.firestoreDocId == trimmedPostId
                    )
                val matchesUrl = effectiveUrl.isNotEmpty() && (photo.imageUrl == effectiveUrl || photo.imageUrl == targetFullUrl)
                val matchesKey = targetKey != null && photoKey == targetKey
                !matchesPostId && !matchesUrl && !matchesKey
            }
            selectedHomePost.value?.let { opened ->
                val openedKey = extractSupabaseFilename(opened.imageUrl)
                val openedMatches = (trimmedPostId.isNotEmpty() && (opened.id == trimmedPostId || opened.id == cleanId || opened.firestoreDocId == trimmedPostId)) ||
                    (effectiveUrl.isNotEmpty() && (opened.imageUrl == effectiveUrl || opened.imageUrl == targetFullUrl)) ||
                    (targetKey != null && openedKey == targetKey)
                if (openedMatches) selectedHomePost.value = null
            }
            savePersonalPhotosToPrefs()
            recalculateCreatorStats()

            // 2. Immediately delete known Firestore doc & Storage media in parallel, while sweeping duplicates concurrently
            val initialMediaUrls = listOfNotNull(effectiveUrl.takeIf { it.isNotBlank() }).distinct()
            val primaryDocId = targetPhoto?.firestoreDocId?.takeIf { it.isNotBlank() }
                ?: trimmedPostId.takeIf { it.startsWith("post_") }
                ?: cleanId.toLongOrNull()?.let { "post_${safeOwner}_$it" }
                ?: targetPhoto?.id?.toLongOrNull()?.let { "post_${safeOwner}_$it" }
            if (!primaryDocId.isNullOrBlank()) {
                savePendingFirestoreDelete("posts", primaryDocId)
            }

            var firestoreErrorMsg: String? = null
            var supabaseResults: List<DeleteResult> = emptyList()

            withContext(Dispatchers.IO + NonCancellable) {
                try {
                    val primaryRef = primaryDocId?.let { db.collection("posts").document(it) }
                    val cachedPrimaryUrls = if (primaryRef != null) {
                        try {
                            val cachedSnap = awaitTask(primaryRef.get(Source.CACHE))
                            if (cachedSnap.exists()) extractRemoteUrlsFromDoc(cachedSnap) else emptyList()
                        } catch (_: Exception) {
                            emptyList()
                        }
                    } else {
                        emptyList()
                    }
                    val immediateMediaUrls = (initialMediaUrls + cachedPrimaryUrls).distinct()
                    immediateMediaUrls.forEach { markUrlDeleted(it) }

                    val secondaryRefs = linkedMapOf<String, DocumentReference>()
                    val discoveredExtraUrls = mutableListOf<String>()

                    coroutineScope {
                        val primaryDeleteJob = primaryRef?.let { ref ->
                            async { deleteFirestoreDocRefDetailed(ref) }
                        }
                        val immediateStorageJob = async {
                            if (immediateMediaUrls.isNotEmpty()) {
                                deleteSupabaseMediaUrls(immediateMediaUrls)
                            } else {
                                emptyList()
                            }
                        }

                        val explicitDocIds = listOfNotNull(
                            trimmedPostId.takeIf { it.isNotBlank() && it != primaryDocId },
                            cleanId.takeIf { it.isNotBlank() && it != primaryDocId }
                        ).distinct()
                        val explicitJobs = explicitDocIds.map { docId ->
                            async {
                                val ref = db.collection("posts").document(docId)
                                val snap = fetchExistingDocSnapshot(ref)
                                snap?.let { listOf(it) } ?: emptyList()
                            }
                        }

                        val idCandidates = listOfNotNull(
                            trimmedPostId.takeIf { it.isNotBlank() },
                            cleanId.takeIf { it.isNotBlank() },
                            targetPhoto?.id?.takeIf { it.isNotBlank() }
                        ).distinct().take(10)
                        val queryJobs = mutableListOf<kotlinx.coroutines.Deferred<List<DocumentSnapshot>>>()
                        if (idCandidates.isNotEmpty()) {
                            queryJobs += async {
                                try { awaitTask(db.collection("posts").whereIn("id", idCandidates).get()).documents } catch (_: Exception) { emptyList() }
                            }
                            queryJobs += async {
                                try { awaitTask(db.collection("posts").whereIn("firestoreDocId", idCandidates).get()).documents } catch (_: Exception) { emptyList() }
                            }
                        }

                        val directUrlQueries = listOf(effectiveUrl, targetFullUrl)
                            .map { it.trim() }
                            .filter { it.isNotBlank() }
                            .distinct()
                        for (url in directUrlQueries) {
                            queryJobs += async {
                                try { awaitTask(db.collection("posts").whereEqualTo("imageUrl", url).get()).documents } catch (_: Exception) { emptyList() }
                            }
                            queryJobs += async {
                                try { awaitTask(db.collection("posts").whereEqualTo("mediaUrl", url).get()).documents } catch (_: Exception) { emptyList() }
                            }
                        }

                        val uidCandidates = listOfNotNull(
                            auth.currentUser?.uid?.takeIf { it.isNotBlank() },
                            creatorUid.takeIf { it.isNotBlank() },
                            resolveUploadUserId(safeOwner).takeIf { it.isNotBlank() }
                        ).distinct()
                        val ownerQueryJobs = uidCandidates.flatMap { uid ->
                            listOf(
                                async { try { awaitTask(db.collection("posts").whereEqualTo("userId", uid).get()).documents } catch (_: Exception) { emptyList() } },
                                async { try { awaitTask(db.collection("posts").whereEqualTo("creatorUid", uid).get()).documents } catch (_: Exception) { emptyList() } }
                            )
                        }

                        val primaryOutcome = primaryDeleteJob?.await()
                        if (primaryOutcome != null && !primaryOutcome.success && firestoreErrorMsg == null) {
                            firestoreErrorMsg = primaryOutcome.permanentError
                                ?: "Failed to delete Firestore post (${primaryRef.id}). Please check your internet connection."
                        }

                        (explicitJobs.awaitAll().flatten() + queryJobs.awaitAll().flatten())
                            .distinctBy { it.reference.path }
                            .forEach { doc ->
                                if (doc.reference.path != primaryRef?.path) {
                                    secondaryRefs[doc.reference.path] = doc.reference
                                }
                                discoveredExtraUrls.addAll(extractRemoteUrlsFromDoc(doc))
                            }

                        ownerQueryJobs.awaitAll().flatten()
                            .distinctBy { it.reference.path }
                            .forEach { doc ->
                                val docUrl = doc.getString("imageUrl") ?: doc.getString("mediaUrl") ?: ""
                                val docFullUrl = com.example.data.CdnConfig.getFullMediaUrl(docUrl)
                                val docKey = extractSupabaseFilename(docUrl)
                                if ((targetKey != null && docKey == targetKey) ||
                                    (effectiveUrl.isNotBlank() && (docUrl == effectiveUrl || docFullUrl == targetFullUrl)) ||
                                    (cleanId.isNotBlank() && doc.getString("id") == cleanId) ||
                                    (!targetPhoto?.firestoreDocId.isNullOrBlank() && doc.id == targetPhoto?.firestoreDocId)
                                ) {
                                    if (doc.reference.path != primaryRef?.path) {
                                        secondaryRefs[doc.reference.path] = doc.reference
                                    }
                                    discoveredExtraUrls.addAll(extractRemoteUrlsFromDoc(doc))
                                }
                            }

                        val remainingUrls = discoveredExtraUrls
                            .map { it.trim() }
                            .filter { it.isNotBlank() && it !in immediateMediaUrls }
                            .distinct()
                        remainingUrls.forEach { markUrlDeleted(it) }

                        val secondaryDeleteJobs = secondaryRefs.values.map { ref ->
                            async { ref to deleteFirestoreDocRefDetailed(ref) }
                        }
                        val extraStorageJob = async {
                            if (remainingUrls.isNotEmpty()) deleteSupabaseMediaUrls(remainingUrls) else emptyList()
                        }

                        for ((ref, outcome) in secondaryDeleteJobs.awaitAll()) {
                            if (!outcome.success && firestoreErrorMsg == null) {
                                firestoreErrorMsg = outcome.permanentError
                                    ?: "Failed to delete Firestore post (${ref.id}). Please check your internet connection."
                            }
                        }
                        supabaseResults = immediateStorageJob.await() + extraStorageJob.await()
                    }
                } catch (e: Exception) {
                    android.util.Log.w("YouSnapViewModel", "Firestore photo delete notice: ${e.message}")
                    if (firestoreErrorMsg == null) {
                        firestoreErrorMsg = e.localizedMessage ?: "Failed to delete post from Firestore."
                    }
                }
            }

            val supabaseErrorMsg = supabaseResults.firstOrNull { !it.isSuccess }?.let { failed ->
                failed.errorMessage?.takeIf { it.isNotBlank() }
                    ?: "Supabase Storage delete failed (HTTP ${failed.responseCode})"
            }

            if (firestoreErrorMsg != null || supabaseErrorMsg != null) {
                val combinedMsg = listOfNotNull(
                    firestoreErrorMsg?.let { "Firestore delete failed: $it" },
                    supabaseErrorMsg?.let { "Supabase delete failed: $it" }
                ).joinToString("\n")
                Toast.makeText(app, combinedMsg, Toast.LENGTH_LONG).show()
            }

            refreshHomeFeed(showIndicator = false)
            onSuccess()
        }
    }

    fun deleteReelVideo(reel: ReelEntity, onComplete: () -> Unit) {
        viewModelScope.launch {
            if (!isOwnedByCurrentUser(reel.creatorUsername, reel.creatorUid)) {
                android.util.Log.w("YouSnapViewModel", "Blocked unauthorized reel delete attempt for @${reel.creatorUsername}")
                Toast.makeText(app, "You can only delete your own videos.", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val targetKey = extractSupabaseFilename(reel.mediaUrl)
            val safeOwner = reel.creatorUsername.lowercase().replace(Regex("[^a-z0-9_]"), "").ifEmpty { "user" }.take(32)
            val targetFullUrl = com.example.data.CdnConfig.getFullMediaUrl(reel.mediaUrl)
            val knownDocIds = listOfNotNull(
                reelFirestoreDocIdByMediaUrl[reel.mediaUrl],
                reelFirestoreDocIdByTimestamp[reel.timestamp],
                reelFirestoreDocIdById[reel.id]
            ).distinct().filter { it.isNotBlank() }
            val knownCollection = (reelCollectionByMediaUrl[reel.mediaUrl] ?: reelCollectionById[reel.id])
                ?.takeIf { it == "reels" || it == "videos" }
                ?: "reels"

            // 1. Remove immediately from local state, Room cache, & local files
            if (reel.mediaUrl.isNotEmpty()) {
                markUrlDeleted(reel.mediaUrl)
                if (reel.mediaUrl.startsWith("/") || reel.mediaUrl.startsWith("file:", ignoreCase = true)) {
                    try { File(reel.mediaUrl.removePrefix("file://")).delete() } catch (_: Exception) {}
                }
            }
            if (reel.mediaUrl360p.isNotBlank()) {
                markUrlDeleted(reel.mediaUrl360p)
            }
            if (reel.thumbnailUrl.isNotBlank()) {
                if (reel.thumbnailUrl.startsWith("/") || reel.thumbnailUrl.startsWith("file:", ignoreCase = true)) {
                    try { File(reel.thumbnailUrl.removePrefix("file://")).delete() } catch (_: Exception) {}
                } else {
                    markUrlDeleted(reel.thumbnailUrl)
                }
            }
            val filterOutDeleted: (ReelEntity) -> Boolean = { item ->
                val itemKey = extractSupabaseFilename(item.mediaUrl)
                item.id != reel.id &&
                    (reel.mediaUrl.isEmpty() || (item.mediaUrl != reel.mediaUrl && item.mediaUrl != targetFullUrl)) &&
                    (targetKey == null || itemKey != targetKey)
            }
            _reelsState.value = _reelsState.value.filter(filterOutDeleted)
            cachedRemoteReels = cachedRemoteReels.filter(filterOutDeleted)
            cachedRemoteVideos = cachedRemoteVideos.filter(filterOutDeleted)
            watchHistory.value = watchHistory.value.filter(filterOutDeleted)
            bookmarkedReelIds.value = bookmarkedReelIds.value - reel.id
            if (selectedReelForPreview.value?.id == reel.id) {
                selectedReelForPreview.value = null
            }
            saveReelsToPrefs()
            recalculateCreatorStats()

            // 2. Immediately delete known Firestore doc & Storage media in parallel, while sweeping duplicates concurrently
            val initialMediaUrls = listOfNotNull(
                reel.mediaUrl.takeIf { it.isNotBlank() },
                reel.mediaUrl360p.takeIf { it.isNotBlank() },
                reel.thumbnailUrl.takeIf { it.isNotBlank() }
            ).distinct()
            val primaryDocId = knownDocIds.firstOrNull()
                ?: reel.timestamp.takeIf { it > 0L }?.let { "reel_${safeOwner}_$it" }
            if (!primaryDocId.isNullOrBlank()) {
                savePendingFirestoreDelete(knownCollection, primaryDocId)
            }

            var firestoreErrorMsg: String? = null
            var supabaseResults: List<DeleteResult> = emptyList()

            withContext(Dispatchers.IO + NonCancellable) {
                try {
                    val primaryRef = primaryDocId?.let { db.collection(knownCollection).document(it) }
                    val cachedPrimaryUrls = if (primaryRef != null) {
                        try {
                            val cachedSnap = awaitTask(primaryRef.get(Source.CACHE))
                            if (cachedSnap.exists()) extractRemoteUrlsFromDoc(cachedSnap) else emptyList()
                        } catch (_: Exception) {
                            emptyList()
                        }
                    } else {
                        emptyList()
                    }
                    val immediateMediaUrls = (initialMediaUrls + cachedPrimaryUrls).distinct()
                    immediateMediaUrls.forEach { markUrlDeleted(it) }

                    val secondaryRefs = linkedMapOf<String, DocumentReference>()
                    val discoveredExtraUrls = mutableListOf<String>()

                    coroutineScope {
                        val roomDeleteJob = async {
                            try { YouSnapDatabase.getDatabase(app).youSnapDao().deleteReelById(reel.id) } catch (_: Exception) {}
                        }
                        val primaryDeleteJob = primaryRef?.let { ref ->
                            async { deleteFirestoreDocRefDetailed(ref) }
                        }
                        val immediateStorageJob = async {
                            if (immediateMediaUrls.isNotEmpty()) deleteSupabaseMediaUrls(immediateMediaUrls) else emptyList()
                        }

                        val explicitDocIds = (knownDocIds + listOfNotNull(
                            reel.timestamp.takeIf { it > 0L }?.let { "reel_${safeOwner}_$it" },
                            reel.timestamp.takeIf { it > 0L }?.let { "video_${safeOwner}_$it" },
                            reel.id.toString().takeIf { it != "0" },
                            reel.timestamp.takeIf { it > 0L }?.toString()
                        )).distinct().filter { it.isNotBlank() }

                        val directUrlQueries = listOf(reel.mediaUrl, targetFullUrl, reel.thumbnailUrl)
                            .map { it.trim() }
                            .filter { it.isNotBlank() && !it.startsWith("/") && !it.startsWith("file:", ignoreCase = true) }
                            .distinct()
                        val strIds = listOfNotNull(
                            reel.id.toString().takeIf { it != "0" },
                            reel.timestamp.takeIf { it > 0L }?.toString()
                        ).distinct()
                        val uidCandidates = listOfNotNull(
                            auth.currentUser?.uid?.takeIf { it.isNotBlank() },
                            reel.creatorUid.takeIf { it.isNotBlank() },
                            resolveUploadUserId(safeOwner).takeIf { it.isNotBlank() }
                        ).distinct()

                        val discoveryJobs = mutableListOf<kotlinx.coroutines.Deferred<List<DocumentSnapshot>>>()
                        val ownerQueryJobs = mutableListOf<kotlinx.coroutines.Deferred<List<DocumentSnapshot>>>()

                        for (collectionName in listOf("reels", "videos")) {
                            val colRef = db.collection(collectionName)
                            for (docId in explicitDocIds) {
                                val candidatePath = "$collectionName/$docId"
                                if (candidatePath != primaryRef?.path) {
                                    discoveryJobs += async {
                                        fetchExistingDocSnapshot(colRef.document(docId))?.let { listOf(it) } ?: emptyList()
                                    }
                                }
                            }
                            discoveryJobs += async {
                                try { awaitTask(colRef.whereEqualTo("reelIntId", reel.id).get()).documents } catch (_: Exception) { emptyList() }
                            }
                            for (sid in strIds) {
                                discoveryJobs += async {
                                    try { awaitTask(colRef.whereEqualTo("id", sid).get()).documents } catch (_: Exception) { emptyList() }
                                }
                            }
                            for (url in directUrlQueries) {
                                discoveryJobs += async {
                                    try { awaitTask(colRef.whereEqualTo("mediaUrl", url).get()).documents } catch (_: Exception) { emptyList() }
                                }
                                discoveryJobs += async {
                                    try { awaitTask(colRef.whereEqualTo("videoUrl", url).get()).documents } catch (_: Exception) { emptyList() }
                                }
                            }
                            if (targetKey != null || reel.timestamp > 0L) {
                                for (uid in uidCandidates) {
                                    ownerQueryJobs += async {
                                        try { awaitTask(colRef.whereEqualTo("userId", uid).get()).documents } catch (_: Exception) { emptyList() }
                                    }
                                    ownerQueryJobs += async {
                                        try { awaitTask(colRef.whereEqualTo("creatorUid", uid).get()).documents } catch (_: Exception) { emptyList() }
                                    }
                                }
                            }
                        }

                        roomDeleteJob.await()
                        val primaryOutcome = primaryDeleteJob?.await()
                        if (primaryOutcome != null && !primaryOutcome.success && firestoreErrorMsg == null) {
                            firestoreErrorMsg = primaryOutcome.permanentError
                                ?: "Failed to delete Firestore document (${primaryRef.parent.id}/${primaryRef.id}). Please check your internet connection."
                        }

                        discoveryJobs.awaitAll().flatten()
                            .distinctBy { it.reference.path }
                            .forEach { doc ->
                                if (doc.reference.path != primaryRef?.path) {
                                    secondaryRefs[doc.reference.path] = doc.reference
                                }
                                discoveredExtraUrls.addAll(extractRemoteUrlsFromDoc(doc))
                            }

                        ownerQueryJobs.awaitAll().flatten()
                            .distinctBy { it.reference.path }
                            .forEach { doc ->
                                val docUrl = doc.getString("mediaUrl") ?: doc.getString("videoUrl") ?: doc.getString("imageUrl") ?: ""
                                val docFullUrl = com.example.data.CdnConfig.getFullMediaUrl(docUrl)
                                val docTs = doc.getLong("timestamp") ?: 0L
                                val docIntId = doc.getLong("reelIntId")?.toInt()
                                if ((targetKey != null && extractSupabaseFilename(docUrl) == targetKey) ||
                                    (reel.mediaUrl.isNotBlank() && (docUrl == reel.mediaUrl || docFullUrl == targetFullUrl)) ||
                                    (reel.timestamp > 0L && docTs == reel.timestamp) ||
                                    (docIntId != null && docIntId == reel.id)
                                ) {
                                    if (doc.reference.path != primaryRef?.path) {
                                        secondaryRefs[doc.reference.path] = doc.reference
                                    }
                                    discoveredExtraUrls.addAll(extractRemoteUrlsFromDoc(doc))
                                }
                            }

                        val remainingUrls = discoveredExtraUrls
                            .map { it.trim() }
                            .filter { it.isNotBlank() && it !in immediateMediaUrls }
                            .distinct()
                        remainingUrls.forEach { markUrlDeleted(it) }

                        val secondaryDeleteJobs = secondaryRefs.values.map { ref ->
                            async { ref to deleteFirestoreDocRefDetailed(ref) }
                        }
                        val extraStorageJob = async {
                            if (remainingUrls.isNotEmpty()) deleteSupabaseMediaUrls(remainingUrls) else emptyList()
                        }

                        for ((ref, outcome) in secondaryDeleteJobs.awaitAll()) {
                            if (!outcome.success && firestoreErrorMsg == null) {
                                firestoreErrorMsg = outcome.permanentError
                                    ?: "Failed to delete Firestore document (${ref.parent.id}/${ref.id}). Please check your internet connection."
                            }
                        }
                        supabaseResults = immediateStorageJob.await() + extraStorageJob.await()
                    }
                } catch (e: Exception) {
                    android.util.Log.w("YouSnapViewModel", "Firestore reel delete notice: ${e.message}")
                    if (firestoreErrorMsg == null) {
                        firestoreErrorMsg = e.localizedMessage ?: "Failed to delete reel from Firestore."
                    }
                }
            }

            val supabaseErrorMsg = supabaseResults.firstOrNull { !it.isSuccess }?.let { failed ->
                failed.errorMessage?.takeIf { it.isNotBlank() }
                    ?: "Supabase Storage delete failed (HTTP ${failed.responseCode})"
            }

            if (firestoreErrorMsg != null || supabaseErrorMsg != null) {
                val combinedMsg = listOfNotNull(
                    firestoreErrorMsg?.let { "Firestore delete failed: $it" },
                    supabaseErrorMsg?.let { "Supabase delete failed: $it" }
                ).joinToString("\n")
                Toast.makeText(app, combinedMsg, Toast.LENGTH_LONG).show()
            }

            refreshHomeFeed(showIndicator = false)
            onComplete()
        }
    }

    fun addCommentToHomePost(postId: String, text: String) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return
        val user = profileState.value
        val myUid = activeUserUid().orEmpty().ifBlank { user.username.ifBlank { "user" } }
        val myAvatar = resolveCurrentUserRemotePhotoUrl()
        val myDisplayName = user.name.ifBlank { user.username.ifBlank { "User" } }
        val cleanId = postId.removePrefix("photo_")
        val photoKey = "photo_$cleanId"
        val targetPhoto = personalPhotosState.value.find {
            it.id == cleanId || it.id == postId || it.firestoreDocId == postId
        } ?: selectedHomePost.value?.takeIf {
            it.id == cleanId || it.id == postId || it.firestoreDocId == postId
        }
        val resolvedDocId = targetPhoto?.firestoreDocId?.takeIf { it.isNotBlank() }
        val nowMs = System.currentTimeMillis()
        val comment = CommentEntity(
            id = nowMs.toInt(),
            postId = photoKey,
            username = user.username.ifBlank { "user" },
            userUid = myUid,
            displayName = myDisplayName,
            userAvatar = myAvatar,
            text = cleanText,
            timestamp = nowMs
        )

        val keys = listOfNotNull(postId, cleanId, photoKey, resolvedDocId).distinct()
        keys.forEach { inFlightPostCommentMutations[it] = nowMs }

        val currentMap = homePostComments.value.toMutableMap()
        val mergedList = (currentMap[photoKey].orEmpty() + currentMap[cleanId].orEmpty() + comment)
            .distinctBy { "${it.username}|${it.text}|${it.timestamp}" }
            .sortedBy { it.timestamp }
        keys.forEach { key -> currentMap[key] = mergedList }
        homePostComments.value = currentMap
        saveHomeCommentsToPrefs()

        personalPhotosState.value = personalPhotosState.value.map { p ->
            if (p.id == cleanId || p.id == postId || (resolvedDocId != null && p.firestoreDocId == resolvedDocId)) {
                p.copy(initialComments = maxOf(p.initialComments + 1, mergedList.size))
            } else p
        }
        selectedHomePost.value = selectedHomePost.value?.let { opened ->
            if (opened.id == cleanId || opened.id == postId) {
                opened.copy(initialComments = maxOf(opened.initialComments + 1, mergedList.size))
            } else opened
        }
        savePersonalPhotosToPrefs()

        val commentDoc = mapOf(
            "postId" to photoKey,
            "cleanPostId" to cleanId,
            "firestoreDocId" to (resolvedDocId ?: ""),
            "username" to user.username.ifBlank { "user" },
            "userName" to myDisplayName,
            "userAvatar" to myAvatar,
            "userUid" to myUid,
            "text" to cleanText,
            "timestamp" to nowMs,
            "createdAt" to FieldValue.serverTimestamp()
        )

        viewModelScope.launch(Dispatchers.IO) {
            try {
                try { db.enableNetwork() } catch (_: Exception) {}
                flushPendingFirestoreDocs()
                for (attempt in 1..3) {
                    try {
                        withTimeoutOrNull(10_000L) {
                            awaitTask(db.collection("comments").add(commentDoc))
                        }
                        break
                    } catch (_: Exception) {
                        if (attempt < 3) delay(attempt * 500L)
                    }
                }
                val refs = resolvePostDocRefs(targetPhoto, cleanId)
                for (ref in refs) {
                    for (attempt in 1..3) {
                        try {
                            withTimeoutOrNull(10_000L) {
                                awaitTask(ref.set(mapOf("commentsCount" to FieldValue.increment(1)), SetOptions.merge()))
                            }
                            break
                        } catch (_: Exception) {
                            if (attempt < 3) delay(attempt * 500L)
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("YouSnapViewModel", "Home post comment sync notice: ${e.message}")
            } finally {
                keys.forEach { inFlightPostCommentMutations.remove(it) }
            }
        }

        if (targetPhoto != null) {
            val preview = cleanText.take(80)
            createAndPushFirestoreNotification(
                type = "comment",
                recipientUsername = targetPhoto.creatorUsername,
                recipientUid = targetPhoto.creatorUid,
                detail = "commented: \"$preview\"",
                postId = targetPhoto.firestoreDocId ?: targetPhoto.id,
                postMediaUrl = targetPhoto.imageUrl
            )
        }
    }

    fun uploadTextStory(text: String, gradientStart: String, gradientEnd: String, onComplete: () -> Unit) {
        if (isB2Uploading.value) return
        val verifiedAuthUid = try {
            auth.currentUser?.uid?.trim().orEmpty()
        } catch (_: Throwable) {
            ""
        }
        if (verifiedAuthUid.isBlank()) {
            uploadErrorMessage.value = "Your session expired or you are not signed in. Please log in again before publishing a story."
            return
        }

        val profile = profileState.value
        val ownerUsername = profile.username.ifBlank { "user" }
        val displayName = profile.name.ifBlank { ownerUsername }
        val creatorUid = verifiedAuthUid
        val timestamp = System.currentTimeMillis()
        val expiresAtMillis = timestamp + FeedRankingAlgorithm.STORY_TTL_MS
        val expiresAtTimestamp = com.google.firebase.Timestamp(java.util.Date(expiresAtMillis))
        val remoteAvatar = resolveCurrentUserRemotePhotoUrl()
        val storyDocId = storyDocIdForUid(creatorUid, timestamp)

        fun buildTextStoryPayload(docId: String): Map<String, Any> = mapOf(
            "storyId" to timestamp.toString(),
            "firestoreDocId" to docId,
            "userId" to creatorUid,
            "creatorUid" to creatorUid,
            "username" to ownerUsername,
            "ownerUsername" to ownerUsername,
            "ownerName" to displayName,
            "ownerAvatar" to remoteAvatar,
            "name" to displayName,
            "creatorAvatar" to remoteAvatar,
            "photoURL" to remoteAvatar,
            "mediaUrl" to "",
            "mediaType" to "text",
            "caption" to text,
            "timestamp" to timestamp,
            "bgGradientStart" to gradientStart,
            "bgGradientEnd" to gradientEnd,
            "viewerIds" to emptyList<String>(),
            "viewsCount" to 0,
            "likes" to emptyList<String>(),
            "status" to "Active",
            "isBanned" to false,
            "isSuspended" to false,
            "isBlocked" to false,
            "isViral" to false,
            "createdAt" to FieldValue.serverTimestamp(),
            "expiresAt" to expiresAtTimestamp,
            "expiresAtMillis" to expiresAtMillis
        )

        isB2Uploading.value = true
        b2UploadProgress.value = 0.45f
        uploadErrorMessage.value = null
        uploadStatusMessage.value = "Publishing story..."

        viewModelScope.launch {
            try {
                val outcome = syncDocumentToFirestoreDetailed(
                    collection = "stories",
                    docId = storyDocId,
                    data = buildTextStoryPayload(storyDocId)
                )

                if (!outcome.synced) {
                    uploadErrorMessage.value = outcome.errorDetail
                        ?: "Failed to publish story. Please check your internet connection and retry."
                    isB2Uploading.value = false
                    b2UploadProgress.value = 0f
                    return@launch
                }

                storyCreatorUidByDocId[storyDocId] = creatorUid
                storyCreatorUidByOwner[ownerUsername.trim().lowercase()] = creatorUid
                val newStory = StoryModel(
                    storyId = timestamp.toString(),
                    userId = creatorUid,
                    creatorUid = creatorUid,
                    ownerUsername = ownerUsername,
                    ownerName = displayName,
                    ownerAvatar = remoteAvatar,
                    mediaUrl = "",
                    mediaType = "text",
                    caption = text,
                    bgGradientStart = gradientStart,
                    bgGradientEnd = gradientEnd,
                    timestamp = timestamp,
                    firestoreDocId = storyDocId,
                    createdAtMillis = timestamp,
                    expiresAtMillis = expiresAtMillis
                )
                allStories.value = listOf(newStory) + allStories.value.filterNot { existing ->
                    val existingUid = existing.userId.ifBlank { existing.creatorUid }.trim()
                    (existingUid.isNotBlank() && existingUid == creatorUid) ||
                        (existing.firestoreDocId.isNotBlank() && existing.firestoreDocId == storyDocId) ||
                        (existingUid.isBlank() && existing.ownerUsername.equals(ownerUsername, ignoreCase = true))
                }
                saveStoriesToPrefs()
                scheduleNextViralExpirationCheck()
                cleanupPreviousStoriesForUser(creatorUid, storyDocId)
                recalculateCreatorStats()

                b2UploadProgress.value = 1.0f
                uploadStatusMessage.value = "Upload complete!"
                delay(200L)
                isB2Uploading.value = false
                b2UploadProgress.value = 0f
                refreshHomeFeed(showIndicator = false)
                onComplete()
            } catch (e: Exception) {
                uploadErrorMessage.value = e.localizedMessage ?: "Failed to publish story."
                isB2Uploading.value = false
                b2UploadProgress.value = 0f
            }
        }
    }

    fun resolveUserUid(username: String, knownUid: String = ""): String {
        if (knownUid.isNotBlank()) return knownUid.trim()
        val key = username.trim().lowercase()
        if (key.isBlank()) return ""
        userUidByUsername[key]?.takeIf { it.isNotBlank() }?.let { return it }
        personalPhotosState.value
            .firstOrNull { it.creatorUsername.equals(username, ignoreCase = true) && it.creatorUid.isNotBlank() }
            ?.creatorUid?.let { return it }
        _reelsState.value
            .firstOrNull { it.creatorUsername.equals(username, ignoreCase = true) && it.creatorUid.isNotBlank() }
            ?.creatorUid?.let { return it }
        storyCreatorUidByOwner[key]?.takeIf { it.isNotBlank() }?.let { return it }
        return ""
    }

    private fun formatReportReason(reason: String, details: String): String {
        val cleanReason = reason.trim()
        val cleanDetails = details.trim()
        return when {
            cleanReason.equals("Other", ignoreCase = true) && cleanDetails.isNotBlank() -> cleanDetails
            cleanDetails.isNotBlank() && cleanReason.isNotBlank() -> "$cleanReason: $cleanDetails"
            cleanDetails.isNotBlank() -> cleanDetails
            else -> cleanReason.ifBlank { "Inappropriate Content" }
        }
    }

    private fun submitViolationReport(
        reportedCollection: String,
        reportedMediaId: String = "",
        reportedUsername: String = "",
        knownReportedUserId: String = "",
        reason: String,
        details: String = ""
    ) {
        val reporterUid = (auth.currentUser?.uid ?: activeUserUid()).orEmpty().trim()
        val finalReason = formatReportReason(reason, details)

        viewModelScope.launch(Dispatchers.IO) {
            var resolvedReportedUid = resolveUserUid(reportedUsername, knownReportedUserId)
            if (resolvedReportedUid.isBlank() && reportedUsername.isNotBlank()) {
                try {
                    val snap = awaitTask(
                        db.collection("users")
                            .whereEqualTo("username", reportedUsername.trim())
                            .limit(1)
                            .get()
                    )
                    resolvedReportedUid = snap.documents.firstOrNull()?.id.orEmpty()
                } catch (_: Exception) {}
            }
            if (resolvedReportedUid.isBlank() && reportedMediaId.isNotBlank() &&
                reportedCollection in listOf("posts", "reels", "stories", "videos")
            ) {
                try {
                    val mediaDoc = awaitTask(db.collection(reportedCollection).document(reportedMediaId).get())
                    resolvedReportedUid = mediaDoc.getString("userId")
                        ?: mediaDoc.getString("creatorUid")
                        ?: ""
                } catch (_: Exception) {}
            }

            val ticketData = hashMapOf<String, Any>(
                "category" to "Reports & Violations",
                "reporterUserId" to reporterUid,
                "reportedUserId" to resolvedReportedUid,
                "reportedMediaId" to reportedMediaId,
                "reportedCollection" to reportedCollection,
                "reason" to finalReason,
                "status" to "Pending",
                "createdAt" to FieldValue.serverTimestamp()
            )
            if (reportedUsername.isNotBlank()) {
                ticketData["reportedUsername"] = reportedUsername.trim()
            }
            if (details.trim().isNotBlank()) {
                ticketData["details"] = details.trim()
            }

            try {
                awaitTask(db.collection("support_tickets").add(ticketData))
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(
                        app,
                        "Report submitted. Thank you!",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: Exception) {
                android.util.Log.e("YouSnapViewModel", "Error submitting violation report: ${e.message}")
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(
                        app,
                        "Could not submit report. Please try again.",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    fun reportAccount(
        username: String,
        reason: String,
        details: String,
        knownUid: String = ""
    ) {
        submitViolationReport(
            reportedCollection = "users",
            reportedMediaId = "",
            reportedUsername = username,
            knownReportedUserId = knownUid,
            reason = reason,
            details = details
        )
    }

    fun reportPost(
        postId: String,
        username: String,
        reason: String,
        details: String,
        creatorUid: String = "",
        firestoreDocId: String = ""
    ) {
        if (postId.startsWith("profile_")) {
            reportAccount(
                username = username.ifBlank { postId.removePrefix("profile_") },
                reason = reason,
                details = details,
                knownUid = creatorUid
            )
            return
        }
        val cleanId = postId.removePrefix("photo_")
        val matchedPhoto = personalPhotosState.value.firstOrNull {
            (firestoreDocId.isNotBlank() && it.firestoreDocId == firestoreDocId) ||
                it.firestoreDocId == postId ||
                it.firestoreDocId == cleanId ||
                it.id == postId ||
                it.id == cleanId
        }
        val resolvedDocId = firestoreDocId.takeIf { it.isNotBlank() }
            ?: matchedPhoto?.firestoreDocId?.takeIf { it.isNotBlank() }
            ?: cleanId
        val resolvedUid = creatorUid.ifBlank { matchedPhoto?.creatorUid.orEmpty() }
        val resolvedUsername = username.ifBlank { matchedPhoto?.creatorUsername.orEmpty() }

        submitViolationReport(
            reportedCollection = "posts",
            reportedMediaId = resolvedDocId,
            reportedUsername = resolvedUsername,
            knownReportedUserId = resolvedUid,
            reason = reason,
            details = details
        )
    }

    private suspend fun resolveReelDocRefs(reel: ReelEntity): List<com.google.firebase.firestore.DocumentReference> {
        val refs = LinkedHashMap<String, com.google.firebase.firestore.DocumentReference>()
        val mappedCol = reelCollectionById[reel.id]
            ?: reel.mediaUrl.takeIf { it.isNotBlank() }?.let { reelCollectionByMediaUrl[it] }
        val mappedDocId = reelFirestoreDocIdById[reel.id]
            ?: reel.mediaUrl.takeIf { it.isNotBlank() }?.let { reelFirestoreDocIdByMediaUrl[it] }
            ?: reel.timestamp.takeIf { it > 0L }?.let { reelFirestoreDocIdByTimestamp[it] }

        if (!mappedCol.isNullOrBlank() && !mappedDocId.isNullOrBlank()) {
            val directRef = db.collection(mappedCol).document(mappedDocId)
            val snap = try { withTimeoutOrNull(5000L) { awaitTask(directRef.get()) } } catch (_: Exception) { null }
            if (snap != null && snap.exists()) {
                refs[directRef.path] = directRef
            }
        }

        if (refs.isEmpty()) {
            val collections = listOfNotNull(mappedCol, "reels", "videos").distinct()
            for (col in collections) {
                if (reel.mediaUrl.isNotBlank()) {
                    val snap = try {
                        withTimeoutOrNull(5000L) {
                            awaitTask(db.collection(col).whereEqualTo("mediaUrl", reel.mediaUrl).limit(3).get())
                        }
                    } catch (_: Exception) { null }
                    snap?.documents?.forEach { refs[it.reference.path] = it.reference }
                }
                if (refs.isEmpty()) {
                    val snap = try {
                        withTimeoutOrNull(5000L) {
                            awaitTask(db.collection(col).whereEqualTo("reelIntId", reel.id).limit(3).get())
                        }
                    } catch (_: Exception) { null }
                    snap?.documents?.forEach { refs[it.reference.path] = it.reference }
                }
                if (refs.isEmpty()) {
                    val snap = try {
                        withTimeoutOrNull(5000L) {
                            awaitTask(db.collection(col).whereEqualTo("id", reel.id.toString()).limit(3).get())
                        }
                    } catch (_: Exception) { null }
                    snap?.documents?.forEach { refs[it.reference.path] = it.reference }
                }
                if (refs.isNotEmpty()) break
            }
        }
        return refs.values.toList()
    }

    fun toggleLikeReel(reel: ReelEntity) {
        val currentReel = _reelsState.value.firstOrNull { it.id == reel.id } ?: reel
        val newLiked = !currentReel.isLiked
        val newCount = if (newLiked) currentReel.likesCount + 1 else (currentReel.likesCount - 1).coerceAtLeast(0)
        inFlightReelLikeMutations[currentReel.id] = System.currentTimeMillis()

        _reelsState.value = _reelsState.value.map {
            if (it.id == currentReel.id) it.copy(isLiked = newLiked, likesCount = newCount) else it
        }
        selectedReelForPreview.value = selectedReelForPreview.value?.let {
            if (it.id == currentReel.id) it.copy(isLiked = newLiked, likesCount = newCount) else it
        }
        saveReelsToPrefs()

        val uid = activeUserUid().orEmpty().ifBlank { _profileState.value.username.ifBlank { "user" } }
        val myUsername = _profileState.value.username.trim()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                try { db.enableNetwork() } catch (_: Exception) {}
                flushPendingFirestoreDocs()
                val refs = resolveReelDocRefs(currentReel)
                for (ref in refs) {
                    val snap = try { withTimeoutOrNull(5000L) { awaitTask(ref.get()) } } catch (_: Exception) { null }
                    val existingLikedBy = (snap?.get("likedBy") as? List<*>)?.mapNotNull { it?.toString() }?.toMutableList()
                        ?: mutableListOf()
                    val alreadyContainsMe = existingLikedBy.contains(uid) ||
                        (myUsername.isNotBlank() && existingLikedBy.any { it.equals(myUsername, ignoreCase = true) })
                    val currentLikes = (snap?.getLong("likesCount") ?: 0L).toInt().coerceAtLeast(0)
                    val nextLikes = if (newLiked) {
                        if (alreadyContainsMe) maxOf(currentLikes, newCount) else currentLikes + 1
                    } else {
                        if (alreadyContainsMe) (currentLikes - 1).coerceAtLeast(0) else newCount.coerceAtLeast(0)
                    }

                    if (newLiked) {
                        if (!existingLikedBy.contains(uid)) existingLikedBy.add(uid)
                    } else {
                        existingLikedBy.removeAll { it == uid || (myUsername.isNotBlank() && it.equals(myUsername, ignoreCase = true)) }
                    }

                    val payload = mapOf(
                        "likesCount" to nextLikes,
                        "likedBy" to existingLikedBy.distinct()
                    )
                    for (attempt in 1..3) {
                        try {
                            withTimeoutOrNull(10_000L) {
                                awaitTask(ref.set(payload, SetOptions.merge()))
                            }
                            break
                        } catch (_: Exception) {
                            if (attempt < 3) delay(attempt * 500L)
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("YouSnapViewModel", "Reel like sync notice: ${e.message}")
            } finally {
                inFlightReelLikeMutations.remove(currentReel.id)
            }
        }

        if (newLiked) {
            val safeSender = _profileState.value.username.lowercase().replace(Regex("[^a-z0-9_]"), "").ifBlank { "user" }
            createAndPushFirestoreNotification(
                type = "like",
                recipientUsername = currentReel.creatorUsername,
                recipientUid = currentReel.creatorUid,
                detail = "liked your reel.",
                postId = currentReel.id.toString(),
                postMediaUrl = currentReel.mediaUrl,
                fixedDocId = "notif_like_reel_${safeSender}_${currentReel.id}"
            )
        }
    }

    fun toggleFollowCreator(reel: ReelEntity) {
        toggleFollowUser(targetUsername = reel.creatorUsername, targetUid = reel.creatorUid)
    }

    fun toggleFollowUser(targetUsername: String, targetUid: String = "") {
        val cleanTarget = targetUsername.trim().removePrefix("@").trim()
        val initialUid = targetUid.trim().ifBlank { resolveUidForUsername(cleanTarget).orEmpty() }
        if (cleanTarget.isBlank() && initialUid.isBlank()) return

        val myUid = (auth.currentUser?.uid ?: activeUserUid()).orEmpty().trim()
        if (myUid.isBlank()) {
            Toast.makeText(app, "Please sign in to follow users.", Toast.LENGTH_SHORT).show()
            return
        }
        val myProfile = _profileState.value
        val myUsername = myProfile.username.ifBlank { "user" }
        if ((initialUid.isNotBlank() && initialUid == myUid) ||
            (initialUid.isBlank() && cleanTarget.equals(myUsername, ignoreCase = true))
        ) {
            return
        }

        val currentFollowing = isFollowingUser(cleanTarget, initialUid)
        val newFollowing = !currentFollowing

        val prevFollowingMap = otherUserIsFollowing.value
        val prevFollowedUids = followedTargetUids.value
        val prevReels = _reelsState.value
        val prevNotifs = notifications.value
        val prevMyFollowingCount = myFollowingCount.value
        val prevMyProfile = _profileState.value
        val prevAllUsers = allUsers.value
        val prevProfileByUid = userProfileByUidMap.toMap()

        val updatedMap = prevFollowingMap.toMutableMap()
        if (cleanTarget.isNotBlank()) updatedMap[cleanTarget] = newFollowing
        if (initialUid.isNotBlank()) updatedMap[initialUid] = newFollowing
        otherUserIsFollowing.value = updatedMap

        if (initialUid.isNotBlank()) {
            followedTargetUids.value = if (newFollowing) {
                prevFollowedUids + initialUid
            } else {
                prevFollowedUids - initialUid
            }
        }

        _reelsState.value = prevReels.map { reel ->
            val matchesTarget = (initialUid.isNotBlank() && reel.creatorUid == initialUid) ||
                (cleanTarget.isNotBlank() && reel.creatorUsername.equals(cleanTarget, ignoreCase = true))
            if (matchesTarget) reel.copy(isFollowingCreator = newFollowing) else reel
        }
        saveReelsToPrefs()

        notifications.value = prevNotifs.map { notif ->
            val matchesTarget = (initialUid.isNotBlank() && notif.senderUid == initialUid) ||
                (cleanTarget.isNotBlank() && notif.username.equals(cleanTarget, ignoreCase = true))
            if (notif.type.equals("follow", ignoreCase = true) && matchesTarget) {
                notif.copy(isFollowingBack = newFollowing)
            } else notif
        }

        val nextFollowingCount = (prevMyFollowingCount + if (newFollowing) 1 else -1).coerceAtLeast(0)
        myFollowingCount.value = nextFollowingCount
        val updatedMyProfile = prevMyProfile.copy(followingCount = nextFollowingCount)
        _profileState.value = updatedMyProfile
        saveProfileToPrefs(updatedMyProfile, myUid)

        allUsers.value = prevAllUsers.map { user ->
            val uUid = resolveUserUid(user.username)
            val matchesTarget = (initialUid.isNotBlank() && uUid == initialUid) ||
                (cleanTarget.isNotBlank() && user.username.equals(cleanTarget, ignoreCase = true))
            if (matchesTarget) {
                user.copy(followersCount = (user.followersCount + if (newFollowing) 1 else -1).coerceAtLeast(0))
            } else user
        }
        if (initialUid.isNotBlank()) {
            userProfileByUidMap[initialUid]?.let { existingTarget ->
                val updatedTarget = existingTarget.copy(
                    followersCount = (existingTarget.followersCount + if (newFollowing) 1 else -1).coerceAtLeast(0)
                )
                userProfileByUidMap[initialUid] = updatedTarget
                usersByUid.value = userProfileByUidMap.toMap()
            }
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                try { db.enableNetwork() } catch (_: Exception) {}
                var resolvedTargetUid = initialUid
                var resolvedTargetUsername = cleanTarget

                if (resolvedTargetUid.isBlank() && cleanTarget.isNotBlank()) {
                    val mapDoc = try {
                        withTimeoutOrNull(4000L) {
                            awaitTask(db.collection("usernames").document(cleanTarget.lowercase()).get())
                        }
                    } catch (_: Exception) { null }
                    resolvedTargetUid = mapDoc?.getString("uid")?.trim().orEmpty()
                }
                if (resolvedTargetUid.isBlank() && cleanTarget.isNotBlank()) {
                    val queries = listOf(
                        db.collection("users").whereEqualTo("usernameLower", cleanTarget.lowercase()).limit(1),
                        db.collection("users").whereEqualTo("username", cleanTarget).limit(1),
                        db.collection("users").whereEqualTo("username", cleanTarget.lowercase()).limit(1)
                    )
                    for (q in queries) {
                        val snap = try {
                            withTimeoutOrNull(4000L) { awaitTask(q.get(Source.SERVER)) }
                                ?: withTimeoutOrNull(4000L) { awaitTask(q.get()) }
                        } catch (_: Exception) { null }
                        val doc = snap?.documents?.firstOrNull()
                        if (doc != null) {
                            resolvedTargetUid = doc.id
                            doc.getString("username")?.takeIf { it.isNotBlank() }?.let { resolvedTargetUsername = it }
                            break
                        }
                    }
                }
                if (resolvedTargetUid.isBlank() && cleanTarget.isNotBlank()) {
                    val allSnap = try {
                        withTimeoutOrNull(5000L) { awaitTask(db.collection("users").limit(500).get()) }
                    } catch (_: Exception) { null }
                    val doc = allSnap?.documents?.firstOrNull {
                        it.getString("username")?.trim()?.removePrefix("@").equals(cleanTarget, ignoreCase = true)
                    }
                    if (doc != null) {
                        resolvedTargetUid = doc.id
                        doc.getString("username")?.takeIf { it.isNotBlank() }?.let { resolvedTargetUsername = it }
                    }
                }

                if (resolvedTargetUid == myUid) {
                    withContext(Dispatchers.Main) {
                        otherUserIsFollowing.value = prevFollowingMap
                        followedTargetUids.value = prevFollowedUids
                        _reelsState.value = prevReels
                        notifications.value = prevNotifs
                        myFollowingCount.value = prevMyFollowingCount
                        _profileState.value = prevMyProfile
                        saveProfileToPrefs(prevMyProfile, myUid)
                        allUsers.value = prevAllUsers
                        userProfileByUidMap.clear()
                        userProfileByUidMap.putAll(prevProfileByUid)
                        usersByUid.value = prevProfileByUid
                    }
                    return@launch
                }

                val existingFollowsSnap = withTimeoutOrNull(6000L) {
                    awaitTask(db.collection("follows").whereEqualTo("followerUid", myUid).get(Source.SERVER))
                } ?: awaitTask(db.collection("follows").whereEqualTo("followerUid", myUid).get())

                val matchingDocs = existingFollowsSnap.documents.filter { doc ->
                    val docTargetUid = doc.getString("targetUid")?.trim().orEmpty()
                    val docTargetUsername = doc.getString("targetUsername")?.trim()?.removePrefix("@").orEmpty()
                    (resolvedTargetUid.isNotBlank() && docTargetUid == resolvedTargetUid) ||
                        (resolvedTargetUsername.isNotBlank() && docTargetUsername.equals(resolvedTargetUsername, ignoreCase = true)) ||
                        (cleanTarget.isNotBlank() && docTargetUsername.equals(cleanTarget, ignoreCase = true))
                }

                val safeMyKey = myUid.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "user" }.take(50)
                val targetKeySource = resolvedTargetUid.ifBlank { resolvedTargetUsername.ifBlank { cleanTarget } }
                val safeTargetKey = targetKeySource.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "target" }.take(50)
                val followDocId = "follow_${safeMyKey}_${safeTargetKey}"

                var followersDelta = 0L
                if (newFollowing) {
                    if (matchingDocs.isEmpty()) {
                        val directRef = db.collection("follows").document(followDocId)
                        val directExisting = try {
                            withTimeoutOrNull(4000L) { awaitTask(directRef.get(Source.SERVER)) }
                        } catch (_: Exception) { null }
                        if (directExisting == null || !directExisting.exists()) {
                            val followDoc = mapOf(
                                "id" to followDocId,
                                "followerUid" to myUid,
                                "followerUsername" to myUsername,
                                "targetUid" to resolvedTargetUid,
                                "targetUsername" to resolvedTargetUsername.ifBlank { cleanTarget },
                                "timestamp" to System.currentTimeMillis(),
                                "createdAt" to FieldValue.serverTimestamp()
                            )
                            awaitTask(directRef.set(followDoc))
                            followersDelta = 1L
                        }
                    }
                } else {
                    val refsToDelete = linkedMapOf<String, DocumentReference>()
                    matchingDocs.forEach { refsToDelete[it.reference.path] = it.reference }
                    val candidateDocIds = listOf(
                        followDocId,
                        "follow_${myUid.lowercase().replace(Regex("[^a-z0-9_-]"), "_")}_${cleanTarget.lowercase().replace(Regex("[^a-z0-9_-]"), "_")}"
                    ).distinct()
                    for (cid in candidateDocIds) {
                        val ref = db.collection("follows").document(cid)
                        if (!refsToDelete.containsKey(ref.path)) {
                            val snap = try {
                                withTimeoutOrNull(3000L) { awaitTask(ref.get()) }
                            } catch (_: Exception) { null }
                            if (snap != null && snap.exists() && snap.getString("followerUid") == myUid) {
                                refsToDelete[ref.path] = ref
                            }
                        }
                    }
                    var deletedCount = 0
                    for (ref in refsToDelete.values) {
                        awaitTask(ref.delete())
                        deletedCount++
                    }
                    if (deletedCount > 0) {
                        followersDelta = -1L
                    }
                }

                if (followersDelta != 0L && resolvedTargetUid.isNotBlank()) {
                    val targetUserRef = db.collection("users").document(resolvedTargetUid)
                    try {
                        awaitTask(
                            db.runTransaction { tx ->
                                val snap = tx.get(targetUserRef)
                                if (!snap.exists()) return@runTransaction null
                                val currentCount = (snap.getLong("followersCount") ?: 0L).coerceAtLeast(0L)
                                val nextCount = (currentCount + followersDelta).coerceAtLeast(0L)
                                if (nextCount != currentCount || snap.get("followersCount") == null) {
                                    tx.update(targetUserRef, "followersCount", nextCount)
                                }
                                nextCount
                            }
                        )
                    } catch (countErr: Exception) {
                        android.util.Log.w("YouSnapViewModel", "followersCount transaction notice: ${countErr.message}")
                    }
                }

                val refreshedFollows = try {
                    withTimeoutOrNull(4000L) {
                        awaitTask(db.collection("follows").whereEqualTo("followerUid", myUid).get(Source.SERVER))
                    }
                } catch (_: Exception) { null }
                val actualFollowingCount = refreshedFollows?.documents
                    ?.mapNotNull { d ->
                        val tUid = d.getString("targetUid")?.trim().orEmpty()
                        val tName = d.getString("targetUsername")?.trim()?.removePrefix("@")?.lowercase().orEmpty()
                        tUid.ifBlank { tName }.takeIf { it.isNotBlank() }
                    }
                    ?.distinct()
                    ?.size ?: nextFollowingCount

                try {
                    awaitTask(
                        db.collection("users").document(myUid)
                            .set(mapOf("followingCount" to actualFollowingCount), SetOptions.merge())
                    )
                } catch (_: Exception) {}

                withContext(Dispatchers.Main) {
                    myFollowingCount.value = actualFollowingCount
                    val syncedProfile = _profileState.value.copy(followingCount = actualFollowingCount)
                    _profileState.value = syncedProfile
                    saveProfileToPrefs(syncedProfile, myUid)
                }

                if (newFollowing && followersDelta > 0L) {
                    createAndPushFirestoreNotification(
                        type = "follow",
                        recipientUsername = resolvedTargetUsername.ifBlank { cleanTarget },
                        recipientUid = resolvedTargetUid,
                        detail = "started following you.",
                        fixedDocId = "notif_follow_${safeMyKey}_${safeTargetKey}"
                    )
                }
            } catch (e: Exception) {
                android.util.Log.e("YouSnapViewModel", "Follow sync failed: ${e.message}", e)
                withContext(Dispatchers.Main) {
                    otherUserIsFollowing.value = prevFollowingMap
                    followedTargetUids.value = prevFollowedUids
                    _reelsState.value = prevReels
                    notifications.value = prevNotifs
                    myFollowingCount.value = prevMyFollowingCount
                    _profileState.value = prevMyProfile
                    saveProfileToPrefs(prevMyProfile, myUid)
                    allUsers.value = prevAllUsers
                    userProfileByUidMap.clear()
                    userProfileByUidMap.putAll(prevProfileByUid)
                    usersByUid.value = prevProfileByUid
                    Toast.makeText(app, "Could not update follow status. Please try again.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun incrementReelShares(reel: ReelEntity) {
        val currentReel = _reelsState.value.firstOrNull { it.id == reel.id } ?: reel
        val nextShares = currentReel.sharesCount + 1
        inFlightReelShareMutations[currentReel.id] = System.currentTimeMillis()

        _reelsState.value = _reelsState.value.map {
            if (it.id == currentReel.id) it.copy(sharesCount = nextShares) else it
        }
        selectedReelForPreview.value = selectedReelForPreview.value?.let {
            if (it.id == currentReel.id) it.copy(sharesCount = nextShares) else it
        }
        saveReelsToPrefs()

        viewModelScope.launch(Dispatchers.IO) {
            try {
                try { db.enableNetwork() } catch (_: Exception) {}
                flushPendingFirestoreDocs()
                val refs = resolveReelDocRefs(currentReel)
                for (ref in refs) {
                    for (attempt in 1..3) {
                        try {
                            withTimeoutOrNull(10_000L) {
                                awaitTask(ref.set(mapOf("sharesCount" to FieldValue.increment(1)), SetOptions.merge()))
                            }
                            break
                        } catch (_: Exception) {
                            if (attempt < 3) delay(attempt * 500L)
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("YouSnapViewModel", "Reel share sync notice: ${e.message}")
            } finally {
                inFlightReelShareMutations.remove(currentReel.id)
            }
        }
    }

    fun addCommentToActiveReel() {
        val text = currentCommentText.value.trim()
        if (text.isEmpty()) return
        val user = profileState.value
        val myUid = (auth.currentUser?.uid ?: activeUserUid()).orEmpty()
        val myAvatar = resolveCurrentUserRemotePhotoUrl()
        val myDisplayName = user.name.ifBlank { user.username.ifBlank { "User" } }
        val reelId = activeCommentsReelId ?: selectedReelForPreview.value?.id ?: return
        val activeReel = _reelsState.value.find { it.id == reelId } ?: selectedReelForPreview.value
        val nowMs = System.currentTimeMillis()
        val newComment = CommentEntity(
            id = nowMs.toInt(),
            reelId = reelId,
            username = user.username.ifBlank { "user" },
            userUid = myUid,
            displayName = myDisplayName,
            userAvatar = myAvatar,
            text = text,
            timestamp = nowMs
        )
        inFlightReelCommentMutations[reelId] = nowMs

        val updatedComments = (reelCommentsByReelId.value[reelId].orEmpty() + newComment)
            .distinctBy { "${it.username}|${it.text}|${it.timestamp}" }
            .sortedBy { it.timestamp }
        reelCommentsByReelId.value = reelCommentsByReelId.value + (reelId to updatedComments)
        activeReelComments.value = updatedComments
        currentCommentText.value = ""
        saveReelCommentsToPrefs()

        _reelsState.value = _reelsState.value.map {
            if (it.id == reelId) it.copy(commentsCount = maxOf(it.commentsCount + 1, updatedComments.size)) else it
        }
        selectedReelForPreview.value = selectedReelForPreview.value?.let {
            if (it.id == reelId) it.copy(commentsCount = maxOf(it.commentsCount + 1, updatedComments.size)) else it
        }
        saveReelsToPrefs()

        val resolvedDocId = reelFirestoreDocIdById[reelId]
            ?: activeReel?.mediaUrl?.takeIf { it.isNotBlank() }?.let { reelFirestoreDocIdByMediaUrl[it] }
            ?: ""
        val commentDoc = mapOf(
            "reelId" to reelId.toString(),
            "reelDocId" to resolvedDocId,
            "userUid" to myUid,
            "username" to user.username.ifBlank { "user" },
            "userName" to myDisplayName,
            "userAvatar" to myAvatar,
            "text" to text,
            "timestamp" to nowMs,
            "createdAt" to FieldValue.serverTimestamp()
        )

        viewModelScope.launch(Dispatchers.IO) {
            try {
                try { db.enableNetwork() } catch (_: Exception) {}
                flushPendingFirestoreDocs()
                for (attempt in 1..3) {
                    try {
                        withTimeoutOrNull(10_000L) {
                            awaitTask(db.collection("reels_comments").add(commentDoc))
                        }
                        break
                    } catch (_: Exception) {
                        if (attempt < 3) delay(attempt * 500L)
                    }
                }
                if (activeReel != null) {
                    val refs = resolveReelDocRefs(activeReel)
                    for (ref in refs) {
                        for (attempt in 1..3) {
                            try {
                                withTimeoutOrNull(10_000L) {
                                    awaitTask(ref.set(mapOf("commentsCount" to FieldValue.increment(1)), SetOptions.merge()))
                                }
                                break
                            } catch (_: Exception) {
                                if (attempt < 3) delay(attempt * 500L)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("YouSnapViewModel", "Reel comment sync notice: ${e.message}")
            } finally {
                inFlightReelCommentMutations.remove(reelId)
            }
        }

        if (activeReel != null) {
            val preview = text.take(80)
            createAndPushFirestoreNotification(
                type = "comment",
                recipientUsername = activeReel.creatorUsername,
                recipientUid = activeReel.creatorUid,
                detail = "commented on your reel: \"$preview\"",
                postId = activeReel.id.toString(),
                postMediaUrl = activeReel.mediaUrl
            )
        }
    }

    private fun normalizeStoryMedia(story: StoryModel): StoryModel {
        val fixedUrl = com.example.data.CdnConfig.getFullMediaUrl(story.mediaUrl)
        val inferredType = when {
            story.mediaType.equals("text", ignoreCase = true) -> "text"
            story.mediaType.equals("video", ignoreCase = true) -> "video"
            story.mediaType.equals("image", ignoreCase = true) -> "image"
            fixedUrl.isBlank() && story.caption.isNotBlank() -> "text"
            fixedUrl.lowercase().let {
                it.endsWith(".mp4") || it.endsWith(".mov") || it.endsWith(".mkv") || it.endsWith(".webm")
            } -> "video"
            fixedUrl.isNotBlank() -> "image"
            else -> story.mediaType
        }
        return story.copy(mediaUrl = fixedUrl, mediaType = inferredType)
    }

    fun startListeningToStory(username: String, storyDocId: String = "", ownerUid: String = "") {
        storyListenerRegistration?.remove()
        storyListenerRegistration = null

        val cleanDocId = storyDocId.trim()
        val cleanOwnerUid = ownerUid.trim()
        val cleanUsername = username.trim()

        val cachedStory = allStories.value
            .firstOrNull { candidate ->
                val cUid = candidate.userId.ifBlank { candidate.creatorUid }.trim()
                !FeedRankingAlgorithm.isStoryExpired(candidate) && (
                    (cleanDocId.isNotBlank() && candidate.firestoreDocId == cleanDocId) ||
                        (cleanOwnerUid.isNotBlank() && cUid == cleanOwnerUid) ||
                        (cleanOwnerUid.isBlank() && candidate.ownerUsername.equals(cleanUsername, ignoreCase = true))
                    )
            }
            ?.let { normalizeStoryMedia(it) }
        if (cachedStory != null) {
            currentStoryState.value = cachedStory
        }

        val resolvedDocId = cleanDocId.ifBlank {
            cachedStory?.firestoreDocId.orEmpty()
        }.ifBlank {
            val uid = cleanOwnerUid.ifBlank { resolveUserUid(cleanUsername) }
            if (uid.isNotBlank()) storyDocIdForUid(uid) else cleanUsername
        }
        if (resolvedDocId.isBlank()) return

        storyListenerRegistration = db.collection("stories").document(resolvedDocId)
            .addSnapshotListener { snapshot, _ ->
                if (snapshot == null) return@addSnapshotListener
                if (snapshot.exists() && !isDocumentRestricted(snapshot)) {
                    val rawStory = snapshot.toObject(StoryModel::class.java)
                    if (rawStory != null) {
                        val nowMs = System.currentTimeMillis()
                        val createdAtMs = FeedRankingAlgorithm.extractCreatedAtMillis(snapshot, rawStory.timestamp)
                        val expiresAtMs = FeedRankingAlgorithm.extractStoryExpiryMillis(snapshot, createdAtMs)
                        val docOwnerUid = snapshot.getString("userId")?.takeIf { it.isNotBlank() }
                            ?: snapshot.getString("creatorUid")?.takeIf { it.isNotBlank() }
                            ?: cleanOwnerUid
                        val rawOwnerUname = rawStory.ownerUsername.ifBlank {
                            snapshot.getString("username").orEmpty()
                        }.ifBlank { cleanUsername }

                        if (expiresAtMs > 0L && nowMs >= expiresAtMs) {
                            cleanupExpiredStoryDocsIfOwner(listOf(snapshot))
                            if (currentStoryState.value?.firestoreDocId == snapshot.id ||
                                (docOwnerUid.isNotBlank() && (currentStoryState.value?.userId == docOwnerUid || currentStoryState.value?.creatorUid == docOwnerUid)) ||
                                (docOwnerUid.isBlank() && currentStoryState.value?.ownerUsername.equals(rawOwnerUname, ignoreCase = true))
                            ) {
                                currentStoryState.value = null
                            }
                            allStories.value = allStories.value.filterNot { candidate ->
                                val cUid = candidate.userId.ifBlank { candidate.creatorUid }.trim()
                                candidate.firestoreDocId == snapshot.id ||
                                    (docOwnerUid.isNotBlank() && cUid == docOwnerUid) ||
                                    (docOwnerUid.isBlank() && candidate.ownerUsername.equals(rawOwnerUname, ignoreCase = true))
                            }
                            saveStoriesToPrefs()
                            recalculateCreatorStats()
                            return@addSnapshotListener
                        }

                        val matchedUser = resolveMatchedUser(docOwnerUid, rawOwnerUname)
                        val liveUsername = matchedUser?.username?.takeIf { it.isNotBlank() && it != "user" } ?: rawOwnerUname
                        val liveName = matchedUser?.name?.takeIf { it.isNotBlank() }
                            ?: rawStory.ownerName.ifBlank { snapshot.getString("name").orEmpty() }
                            ?: liveUsername
                        val liveAvatar = if (matchedUser != null) {
                            ProfilePhotoUtils.normalizeRemotePhotoUrl(matchedUser.profilePic)
                        } else {
                            ProfilePhotoUtils.resolveAvatarFromFirestoreFields(
                                photoURL = snapshot.getString("photoURL"),
                                profilePic = snapshot.getString("creatorAvatar") ?: snapshot.getString("ownerAvatar"),
                                avatar = snapshot.getString("avatar")
                            )
                        }
                        if (docOwnerUid.isNotBlank()) {
                            storyCreatorUidByDocId[snapshot.id] = docOwnerUid
                            if (liveUsername.isNotBlank()) {
                                storyCreatorUidByOwner[liveUsername.trim().lowercase()] = docOwnerUid
                            }
                        }
                        val viral = FeedRankingAlgorithm.extractViralMetadata(snapshot)
                        val normalized = normalizeStoryMedia(
                            rawStory.copy(
                                userId = docOwnerUid,
                                creatorUid = docOwnerUid,
                                ownerUsername = liveUsername,
                                ownerName = liveName,
                                ownerAvatar = liveAvatar,
                                firestoreDocId = snapshot.id,
                                isViral = viral.isViral,
                                viralDurationDays = viral.viralDurationDays,
                                viralDurationHours = viral.viralDurationHours,
                                viralExpiresAt = viral.viralExpiresAt,
                                createdAtMillis = createdAtMs,
                                expiresAtMillis = expiresAtMs
                            )
                        )
                        val latestLocal = allStories.value
                            .firstOrNull { candidate ->
                                val cUid = candidate.userId.ifBlank { candidate.creatorUid }.trim()
                                candidate.firestoreDocId == snapshot.id ||
                                    (docOwnerUid.isNotBlank() && cUid == docOwnerUid) ||
                                    (docOwnerUid.isBlank() && candidate.ownerUsername.equals(liveUsername, ignoreCase = true))
                            }
                            ?.let { normalizeStoryMedia(it) }
                        val resolved = if (latestLocal != null &&
                            latestLocal.timestamp > normalized.timestamp &&
                            latestLocal.mediaUrl.isNotBlank() &&
                            (snapshot.id in getPendingUploadDocIds("stories"))
                        ) {
                            latestLocal.copy(
                                viewsCount = maxOf(latestLocal.viewsCount, normalized.viewsCount),
                                viewerIds = (latestLocal.viewerIds + normalized.viewerIds).distinct(),
                                likes = (latestLocal.likes + normalized.likes).distinct()
                            )
                        } else {
                            normalized
                        }
                        currentStoryState.value = resolved
                        allStories.value = FeedRankingAlgorithm.filterActiveStories(
                            allStories.value.filterNot { candidate ->
                                val cUid = candidate.userId.ifBlank { candidate.creatorUid }.trim()
                                candidate.firestoreDocId == snapshot.id ||
                                    (docOwnerUid.isNotBlank() && cUid == docOwnerUid) ||
                                    (docOwnerUid.isBlank() && candidate.ownerUsername.equals(liveUsername, ignoreCase = true))
                            } + resolved,
                            nowMs
                        )
                        saveStoriesToPrefs()
                        scheduleNextViralExpirationCheck()
                        recalculateCreatorStats()
                    }
                } else if (isDocumentRestricted(snapshot) || (!snapshot.metadata.isFromCache && resolvedDocId !in getPendingUploadDocIds("stories"))) {
                    if (currentStoryState.value?.firestoreDocId == resolvedDocId ||
                        (cleanOwnerUid.isNotBlank() && (currentStoryState.value?.userId == cleanOwnerUid || currentStoryState.value?.creatorUid == cleanOwnerUid)) ||
                        (cleanOwnerUid.isBlank() && currentStoryState.value?.ownerUsername.equals(cleanUsername, ignoreCase = true))
                    ) {
                        currentStoryState.value = null
                    }
                    allStories.value = allStories.value.filterNot { candidate ->
                        val cUid = candidate.userId.ifBlank { candidate.creatorUid }.trim()
                        candidate.firestoreDocId == resolvedDocId ||
                            (cleanOwnerUid.isNotBlank() && cUid == cleanOwnerUid) ||
                            (cleanOwnerUid.isBlank() && candidate.ownerUsername.equals(cleanUsername, ignoreCase = true))
                    }
                    saveStoriesToPrefs()
                    recalculateCreatorStats()
                }
            }
    }

    fun toggleStoryLike(username: String, storyDocId: String = "", ownerUid: String = "") {
        val myUid = auth.currentUser?.uid ?: activeUserUid()?.takeIf { it.isNotBlank() } ?: return
        val myUsername = _profileState.value.username.trim()
        val matchedStory = allStories.value.firstOrNull { candidate ->
            val cUid = candidate.userId.ifBlank { candidate.creatorUid }.trim()
            (storyDocId.isNotBlank() && candidate.firestoreDocId == storyDocId) ||
                (ownerUid.isNotBlank() && cUid == ownerUid) ||
                candidate.ownerUsername.equals(username, ignoreCase = true)
        } ?: currentStoryState.value
        val resolvedDocId = storyDocId.trim()
            .ifBlank { matchedStory?.firestoreDocId.orEmpty() }
            .ifBlank { username.trim() }
        if (resolvedDocId.isBlank()) return

        fun toggleLikesList(likes: List<String>): List<String> {
            val alreadyLiked = likes.any {
                it == myUid || (myUsername.isNotBlank() && it.equals(myUsername, ignoreCase = true))
            }
            return if (alreadyLiked) {
                likes.filterNot { it == myUid || (myUsername.isNotBlank() && it.equals(myUsername, ignoreCase = true)) }
            } else {
                (likes + myUid).distinct()
            }
        }

        allStories.value = allStories.value.map { story ->
            if (story.firestoreDocId == resolvedDocId ||
                (ownerUid.isNotBlank() && (story.userId == ownerUid || story.creatorUid == ownerUid))
            ) {
                story.copy(likes = toggleLikesList(story.likes))
            } else story
        }
        currentStoryState.value?.let { active ->
            if (active.firestoreDocId == resolvedDocId ||
                (ownerUid.isNotBlank() && (active.userId == ownerUid || active.creatorUid == ownerUid))
            ) {
                currentStoryState.value = active.copy(likes = toggleLikesList(active.likes))
            }
        }
        saveStoriesToPrefs()

        db.collection("stories").document(resolvedDocId).get().addOnSuccessListener { doc ->
            if (!doc.exists()) return@addOnSuccessListener
            val likes = (doc.get("likes") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
            val alreadyLiked = likes.any {
                it == myUid || (myUsername.isNotBlank() && it.equals(myUsername, ignoreCase = true))
            }
            val nextLikes = if (alreadyLiked) {
                likes.filterNot { it == myUid || (myUsername.isNotBlank() && it.equals(myUsername, ignoreCase = true)) }
            } else {
                (likes + myUid).distinct()
            }
            doc.reference.update("likes", nextLikes)
        }
    }

    fun deleteStory(
        username: String,
        storyDocId: String = "",
        ownerUid: String = "",
        onComplete: () -> Unit
    ) {
        viewModelScope.launch {
            val trimmedUsername = username.trim()
            val cleanStoryDocId = storyDocId.trim()
            val myUid = activeUserUid()?.trim().orEmpty()
            val resolvedOwnerUid = ownerUid.trim()
                .ifBlank { storyCreatorUidByDocId[cleanStoryDocId].orEmpty() }
                .ifBlank { resolveUserUid(trimmedUsername) }
            if (!isOwnedByCurrentUser(trimmedUsername, resolvedOwnerUid)) {
                android.util.Log.w("YouSnapViewModel", "Blocked unauthorized story delete attempt for @$trimmedUsername")
                Toast.makeText(app, "You can only delete your own stories.", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val safeOwner = trimmedUsername.lowercase().replace(Regex("[^a-z0-9_]"), "").ifEmpty { "user" }.take(32)
            fun matchesTargetStory(candidate: StoryModel): Boolean {
                val cUid = candidate.userId.ifBlank { candidate.creatorUid }.trim()
                return when {
                    cleanStoryDocId.isNotBlank() && candidate.firestoreDocId == cleanStoryDocId -> true
                    resolvedOwnerUid.isNotBlank() && cUid.isNotBlank() -> cUid == resolvedOwnerUid
                    else -> candidate.ownerUsername.equals(trimmedUsername, ignoreCase = true)
                }
            }
            val matchingStories = allStories.value.filter(::matchesTargetStory)
            val currentStory = currentStoryState.value?.takeIf(::matchesTargetStory)
            val storiesToDelete = (matchingStories + listOfNotNull(currentStory))
                .distinctBy { "${it.storyId}_${it.mediaUrl}_${it.firestoreDocId}" }

            // 1. Immediately remove locally so UI updates right away
            storiesToDelete.forEach { story ->
                if (story.mediaUrl.isNotBlank()) {
                    markUrlDeleted(story.mediaUrl)
                }
                if (story.mediaUrl360p.isNotBlank()) {
                    markUrlDeleted(story.mediaUrl360p)
                }
            }
            allStories.value = allStories.value.filterNot(::matchesTargetStory)
            if (currentStory != null) {
                currentStoryState.value = null
            }
            saveStoriesToPrefs()
            recalculateCreatorStats()

            // 2. Immediately delete known story doc(s) & Storage media in parallel, while sweeping older duplicates concurrently
            val immediateMediaUrls = storiesToDelete
                .flatMap { listOf(it.mediaUrl, it.mediaUrl360p) }
                .filter { it.isNotBlank() }
                .distinct()
            val primaryDocIds = (
                listOfNotNull(cleanStoryDocId.takeIf { it.isNotBlank() }) +
                    storiesToDelete.mapNotNull { it.firestoreDocId.takeIf { d -> d.isNotBlank() } }
                ).distinct()
            primaryDocIds.forEach { savePendingFirestoreDelete("stories", it) }

            var firestoreErrorMsg: String? = null
            var supabaseResults: List<DeleteResult> = emptyList()

            withContext(Dispatchers.IO + NonCancellable) {
                try {
                    fun belongsToCaller(snap: DocumentSnapshot): Boolean {
                        val docOwnerUid = snap.getString("userId")?.takeIf { it.isNotBlank() }
                            ?: snap.getString("creatorUid")?.takeIf { it.isNotBlank() }
                            ?: ""
                        return if (myUid.isNotBlank() && docOwnerUid.isNotBlank()) {
                            docOwnerUid == myUid
                        } else {
                            val docOwnerUname = snap.getString("ownerUsername")?.ifBlank { null }
                                ?: snap.getString("username")
                                ?: ""
                            isOwnedByCurrentUser(docOwnerUname, docOwnerUid)
                        }
                    }

                    val primaryRefs = primaryDocIds.map { db.collection("stories").document(it) }
                    val primaryPaths = primaryRefs.map { it.path }.toSet()
                    val discoveredExtraUrls = mutableListOf<String>()
                    val secondaryRefs = linkedMapOf<String, DocumentReference>()

                    coroutineScope {
                        val primaryDeleteJobs = primaryRefs.map { ref ->
                            async { ref to deleteFirestoreDocRefDetailed(ref) }
                        }
                        val immediateStorageJob = async {
                            if (immediateMediaUrls.isNotEmpty()) deleteSupabaseMediaUrls(immediateMediaUrls) else emptyList()
                        }

                        val explicitDocIds = listOfNotNull(
                            myUid.takeIf { it.isNotBlank() }?.let { storyDocIdForUid(it) },
                            trimmedUsername.takeIf { it.isNotBlank() },
                            trimmedUsername.lowercase().takeIf { it.isNotBlank() },
                            safeOwner.takeIf { it.isNotBlank() }
                        ).map { it.trim() }.filter { it.isNotBlank() && it !in primaryDocIds }.distinct()

                        val explicitJobs = explicitDocIds.map { docId ->
                            async {
                                val ref = db.collection("stories").document(docId)
                                val snap = fetchExistingDocSnapshot(ref)
                                if (snap != null && belongsToCaller(snap)) listOf(snap) else emptyList()
                            }
                        }

                        val uidCandidates = buildList {
                            auth.currentUser?.uid?.takeIf { it.isNotBlank() }?.let { add(it) }
                            if (myUid.isNotBlank()) add(myUid)
                            if (resolvedOwnerUid.isNotBlank() && resolvedOwnerUid == myUid) add(resolvedOwnerUid)
                        }.distinct()
                        val uidQueryJobs = uidCandidates.flatMap { uid ->
                            listOf(
                                async {
                                    try {
                                        awaitTask(db.collection("stories").whereEqualTo("userId", uid).get())
                                            .documents.filter(::belongsToCaller)
                                    } catch (_: Exception) { emptyList() }
                                },
                                async {
                                    try {
                                        awaitTask(db.collection("stories").whereEqualTo("creatorUid", uid).get())
                                            .documents.filter(::belongsToCaller)
                                    } catch (_: Exception) { emptyList() }
                                }
                            )
                        }

                        for ((ref, outcome) in primaryDeleteJobs.awaitAll()) {
                            if (!outcome.success && firestoreErrorMsg == null) {
                                firestoreErrorMsg = outcome.permanentError
                                    ?: "Failed to delete Firestore story (${ref.id}). Please check your internet connection."
                            }
                        }

                        (explicitJobs.awaitAll().flatten() + uidQueryJobs.awaitAll().flatten())
                            .distinctBy { it.reference.path }
                            .forEach { doc ->
                                if (doc.reference.path !in primaryPaths) {
                                    secondaryRefs[doc.reference.path] = doc.reference
                                }
                                discoveredExtraUrls.addAll(extractRemoteUrlsFromDoc(doc))
                            }

                        val remainingUrls = discoveredExtraUrls
                            .map { it.trim() }
                            .filter { it.isNotBlank() && it !in immediateMediaUrls }
                            .distinct()
                        remainingUrls.forEach { markUrlDeleted(it) }

                        val secondaryDeleteJobs = secondaryRefs.values.map { ref ->
                            async { ref to deleteFirestoreDocRefDetailed(ref) }
                        }
                        val extraStorageJob = async {
                            if (remainingUrls.isNotEmpty()) deleteSupabaseMediaUrls(remainingUrls) else emptyList()
                        }

                        for ((ref, outcome) in secondaryDeleteJobs.awaitAll()) {
                            if (!outcome.success && firestoreErrorMsg == null) {
                                firestoreErrorMsg = outcome.permanentError
                                    ?: "Failed to delete Firestore story (${ref.id}). Please check your internet connection."
                            }
                        }
                        supabaseResults = immediateStorageJob.await() + extraStorageJob.await()
                    }
                } catch (e: Exception) {
                    android.util.Log.w("YouSnapViewModel", "Firestore story delete notice: ${e.message}")
                    if (firestoreErrorMsg == null) {
                        firestoreErrorMsg = e.localizedMessage ?: "Failed to delete story from Firestore."
                    }
                }
            }

            val supabaseErrorMsg = supabaseResults.firstOrNull { !it.isSuccess }?.let { failed ->
                failed.errorMessage?.takeIf { it.isNotBlank() }
                    ?: "Supabase Storage delete failed (HTTP ${failed.responseCode})"
            }

            if (firestoreErrorMsg != null || supabaseErrorMsg != null) {
                val combinedMsg = listOfNotNull(
                    firestoreErrorMsg?.let { "Firestore delete failed: $it" },
                    supabaseErrorMsg?.let { "Supabase delete failed: $it" }
                ).joinToString("\n")
                Toast.makeText(app, combinedMsg, Toast.LENGTH_LONG).show()
            }

            refreshHomeFeed(showIndicator = false)
            onComplete()
        }
    }

    fun deleteStory(username: String, onComplete: () -> Unit) {
        deleteStory(username = username, storyDocId = "", ownerUid = "", onComplete = onComplete)
    }

    fun toggleHighQualityUploads() {
        val newVal = !highQualityUploads.value
        highQualityUploads.value = newVal
        _settingsState.value = _settingsState.value.copy(highQualityUploads = newVal)
    }
    fun toggleDarkMode() {
        val newVal = !forceDarkMode.value
        forceDarkMode.value = newVal
        _settingsState.value = _settingsState.value.copy(darkMode = newVal)
    }
    fun toggleCaptions() {
        val newVal = !captionsToggle.value
        captionsToggle.value = newVal
        _settingsState.value = _settingsState.value.copy(captionsEnabled = newVal)
    }
    fun setDataSaverEnabled(enabled: Boolean) {
        dataSaverMode.value = enabled
        _settingsState.value = _settingsState.value.copy(dataSaver = enabled)
        prefs.edit().putBoolean("data_saver_enabled", enabled).apply()
    }

    fun toggleDataSaver() {
        setDataSaverEnabled(!dataSaverMode.value)
    }
    fun toggleHapticFeedback() {
        val newVal = !hapticFeedbackFlow.value
        hapticFeedbackFlow.value = newVal
        _settingsState.value = _settingsState.value.copy(hapticFeedback = newVal)
    }
    fun togglePushNotifications() {
        val newVal = !pushNotificationsEnabled.value
        pushNotificationsEnabled.value = newVal
        _settingsState.value = _settingsState.value.copy(pushNotifications = newVal)
        prefs.edit().putBoolean("push_notifications_enabled", newVal).apply()
    }
    fun toggleQuietMode() {
        val newVal = !quietModeEnabled.value
        quietModeEnabled.value = newVal
        _settingsState.value = _settingsState.value.copy(quietMode = newVal)
        prefs.edit().putBoolean("quiet_mode_enabled", newVal).apply()
    }
    fun setFontScale(scale: Float) {
        _fontScaleFlow.value = scale
        _settingsState.value = _settingsState.value.copy(fontScale = scale)
    }

    fun updateSearchQuery(query: String) {
        searchQuery.value = query
        if (query.isEmpty()) {
            searchResultUsers.value = emptyList()
            searchResultPosts.value = emptyList()
        } else {
            searchResultUsers.value = allUsers.value.filter { it.username.contains(query, ignoreCase = true) || it.name.contains(query, ignoreCase = true) }
            val matching = reelsState.value.filter { it.caption.contains(query, ignoreCase = true) || it.creatorUsername.contains(query, ignoreCase = true) }
            searchResultPosts.value = FeedRankingAlgorithm.rankReels(matching, System.currentTimeMillis())
        }
    }

    fun removeSearchQuery(query: String) {
        val current = recentSearchesFlow.value.toMutableList()
        current.remove(query)
        recentSearchesFlow.value = current
        prefs.edit().putStringSet("recent_searches", current.toSet()).apply()
    }

    fun clearSearchHistory() {
        recentSearchesFlow.value = emptyList()
        prefs.edit().remove("recent_searches").apply()
    }

    fun clearAppCache() {
        viewModelScope.launch {
            try {
                app.cacheDir.deleteRecursively()
            } catch (e: Exception) {
                android.util.Log.e("YouSnapViewModel", "Failed to clear cache: ${e.message}")
            }
        }
    }

    fun unblockUser(username: String) {
        blockedAccounts.value = blockedAccounts.value.filter { it.username != username }
    }

    fun clearWatchHistory() { watchHistory.value = emptyList() }
    fun addToWatchHistory(reel: ReelEntity) { watchHistory.value = (listOf(reel) + watchHistory.value.filter { it.id != reel.id }).take(20) }
    fun setAdCreatorContextForPhoto(photo: FullScreenPhotoData?) {
        if (photo == null) {
            AdMobRevenueTracker.clearActiveMediaContext()
            return
        }
        val mediaId = photo.firestoreDocId?.takeIf { it.isNotBlank() } ?: photo.id.removePrefix("photo_")
        val creatorId = resolveUserUid(photo.creatorUsername, photo.creatorUid)
        AdMobRevenueTracker.setActiveMediaContext(creatorId, mediaId)
    }

    fun setAdCreatorContextForStory(username: String?, story: StoryModel?) {
        if (username.isNullOrBlank() && story == null) {
            AdMobRevenueTracker.clearActiveMediaContext()
            return
        }
        val docId = story?.firestoreDocId?.takeIf { it.isNotBlank() }
            ?: story?.storyId?.takeIf { it.isNotBlank() }
            ?: username.orEmpty()
        val knownUid = storyCreatorUidByDocId[docId]
            ?: username?.let { storyCreatorUidByOwner[it.trim().lowercase()] }
            ?: ""
        val creatorId = resolveUserUid(username.orEmpty(), knownUid)
        AdMobRevenueTracker.setActiveMediaContext(creatorId, docId)
    }

    fun clearAdCreatorContext() {
        AdMobRevenueTracker.clearActiveMediaContext()
    }

    private fun logMonetizedMediaViewOnce(
        mediaCollection: String,
        mediaId: String,
        creatorUsername: String,
        knownCreatorUid: String
    ) {
        val cleanMediaId = mediaId.trim()
        if (cleanMediaId.isBlank()) return
        val viewerUid = (auth.currentUser?.uid ?: activeUserUid()).orEmpty().trim()
        if (viewerUid.isBlank()) return
        AdMobRevenueTracker.setFallbackViewerUid(viewerUid)

        val sessionKey = "${mediaCollection.trim().lowercase()}:$cleanMediaId"
        if (!sessionLoggedAdViewMediaKeys.add(sessionKey)) return

        viewModelScope.launch(Dispatchers.IO) {
            try {
                var resolvedCreatorId = resolveUserUid(creatorUsername, knownCreatorUid)
                if (resolvedCreatorId.isBlank() && creatorUsername.isNotBlank()) {
                    try {
                        val userSnap = awaitTask(
                            db.collection("users")
                                .whereEqualTo("username", creatorUsername.trim())
                                .limit(1)
                                .get()
                        )
                        userSnap.documents.firstOrNull()?.let { doc ->
                            updateUserMonetizationStatusCache(doc, doc.toObject(ProfileEntity::class.java))
                            resolvedCreatorId = doc.id
                        }
                    } catch (_: Exception) {}
                }
                if (resolvedCreatorId.isBlank() && mediaCollection in listOf("posts", "reels", "stories", "videos")) {
                    try {
                        val mediaDoc = awaitTask(db.collection(mediaCollection).document(cleanMediaId).get())
                        resolvedCreatorId = mediaDoc.getString("userId")
                            ?: mediaDoc.getString("creatorUid")
                            ?: ""
                    } catch (_: Exception) {}
                }

                // Only log if creator exists and viewer is NOT the creator
                if (resolvedCreatorId.isBlank() || resolvedCreatorId == viewerUid) {
                    return@launch
                }

                val isCreatorApproved = when {
                    resolvedCreatorId in monetizedUserIds -> true
                    resolvedCreatorId in nonMonetizedUserIds -> false
                    else -> {
                        val creatorDoc = awaitTask(db.collection("users").document(resolvedCreatorId).get())
                        val approved = creatorDoc.exists() && (
                            creatorDoc.getBoolean("isMonetized") == true ||
                                creatorDoc.getString("monetizationStatus")?.trim().equals("Approved", ignoreCase = true)
                            )
                        updateUserMonetizationStatusCache(creatorDoc, creatorDoc.toObject(ProfileEntity::class.java))
                        approved
                    }
                }

                if (!isCreatorApproved) {
                    return@launch
                }

                val viewEvent = hashMapOf<String, Any>(
                    "eventType" to "view",
                    "creatorId" to resolvedCreatorId,
                    "mediaId" to cleanMediaId,
                    "viewerId" to viewerUid,
                    "createdAt" to FieldValue.serverTimestamp()
                )
                awaitTask(db.collection("ad_events").add(viewEvent))
            } catch (e: Exception) {
                android.util.Log.w("YouSnapViewModel", "Silent ad_events view log notice: ${e.message}")
            }
        }
    }

    fun logPhotoAdViewOnce(photo: FullScreenPhotoData) {
        if (isOwnedByCurrentUser(photo.creatorUsername, photo.creatorUid)) return
        val docId = photo.firestoreDocId?.takeIf { it.isNotBlank() } ?: photo.id.removePrefix("photo_")
        logMonetizedMediaViewOnce(
            mediaCollection = "posts",
            mediaId = docId,
            creatorUsername = photo.creatorUsername,
            knownCreatorUid = photo.creatorUid
        )
    }

    fun recordPhotoViewOnce(photo: FullScreenPhotoData) {
        val myUid = (auth.currentUser?.uid ?: activeUserUid()).orEmpty().trim()
        if (myUid.isBlank()) return
        if (isOwnedByCurrentUser(photo.creatorUsername, photo.creatorUid)) return

        logPhotoAdViewOnce(photo)

        val cleanPhotoId = photo.id.removePrefix("photo_").trim()
        val explicitDocId = photo.firestoreDocId?.trim().orEmpty()
        val viewKey = explicitDocId.ifBlank { cleanPhotoId.ifBlank { photo.imageUrl.trim() } }
        if (viewKey.isBlank()) return
        if (hasPersistedViewedKey("viewed_photo_keys", myUid, viewKey)) return
        val sessionKey = "$myUid:$viewKey"
        if (!sessionViewedPhotoKeys.add(sessionKey)) return

        val mutationKeys = listOfNotNull(
            cleanPhotoId.takeIf { it.isNotBlank() },
            cleanPhotoId.takeIf { it.isNotBlank() }?.let { "photo_$it" },
            explicitDocId.takeIf { it.isNotBlank() }
        )
        val nowMs = System.currentTimeMillis()
        mutationKeys.forEach { inFlightPostViewMutations[it] = nowMs }

        var optimisticallyIncremented = false
        personalPhotosState.value = personalPhotosState.value.map { existing ->
            val matches = (explicitDocId.isNotBlank() && existing.firestoreDocId == explicitDocId) ||
                (cleanPhotoId.isNotBlank() && existing.id.removePrefix("photo_") == cleanPhotoId)
            if (matches) {
                optimisticallyIncremented = true
                existing.copy(viewsCount = existing.viewsCount.coerceAtLeast(0) + 1)
            } else existing
        }
        if (optimisticallyIncremented) {
            savePersonalPhotosToPrefs()
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val targetRef: DocumentReference? = when {
                    explicitDocId.isNotBlank() -> {
                        val direct = db.collection("posts").document(explicitDocId)
                        if (docRefExists(direct)) direct else null
                    }
                    else -> null
                } ?: run {
                    val candidates = buildList {
                        if (cleanPhotoId.isNotBlank()) {
                            addAll(awaitTask(db.collection("posts").whereEqualTo("id", cleanPhotoId).limit(1).get()).documents)
                        }
                        if (isEmpty() && photo.imageUrl.isNotBlank()) {
                            addAll(awaitTask(db.collection("posts").whereEqualTo("imageUrl", photo.imageUrl).limit(1).get()).documents)
                        }
                    }
                    candidates.firstOrNull()?.reference
                }

                if (targetRef == null) {
                    sessionViewedPhotoKeys.remove(sessionKey)
                    return@launch
                }

                val txResult = awaitTask(
                    db.runTransaction { tx ->
                        val snap = tx.get(targetRef)
                        if (!snap.exists()) return@runTransaction Pair(false, -1L)
                        val docOwnerUid = snap.getString("creatorUid")?.takeIf { it.isNotBlank() }
                            ?: snap.getString("userId")?.takeIf { it.isNotBlank() }
                            ?: ""
                        val docOwnerUname = snap.getString("username").orEmpty()
                        val serverCount = (snap.getLong("viewsCount") ?: 0L).coerceAtLeast(0L)
                        if (docOwnerUid == myUid || (docOwnerUid.isBlank() && isOwnedByCurrentUser(docOwnerUname, docOwnerUid))) {
                            return@runTransaction Pair(false, serverCount)
                        }
                        val viewedBy = (snap.get("viewedBy") as? List<*>)?.mapNotNull { it?.toString()?.trim() }.orEmpty()
                        val viewerIds = (snap.get("viewerIds") as? List<*>)?.mapNotNull { it?.toString()?.trim() }.orEmpty()
                        if (myUid in viewedBy || myUid in viewerIds) {
                            return@runTransaction Pair(false, serverCount)
                        }
                        val nextCount = serverCount + 1L
                        tx.update(
                            targetRef,
                            mapOf(
                                "viewedBy" to FieldValue.arrayUnion(myUid),
                                "viewsCount" to nextCount
                            )
                        )
                        Pair(true, nextCount)
                    }
                )

                val authoritativeCount = txResult.second
                if (authoritativeCount >= 0L) {
                    markPersistedViewedKey("viewed_photo_keys", myUid, viewKey)
                    withContext(Dispatchers.Main) {
                        val finalViews = authoritativeCount.toInt().coerceAtLeast(0)
                        personalPhotosState.value = personalPhotosState.value.map { existing ->
                            val matches = existing.firestoreDocId == targetRef.id ||
                                (cleanPhotoId.isNotBlank() && existing.id.removePrefix("photo_") == cleanPhotoId)
                            if (matches && existing.viewsCount != finalViews) {
                                existing.copy(viewsCount = finalViews)
                            } else existing
                        }
                        savePersonalPhotosToPrefs()
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("YouSnapViewModel", "recordPhotoViewOnce notice: ${e.message}")
                sessionViewedPhotoKeys.remove(sessionKey)
                if (optimisticallyIncremented) {
                    withContext(Dispatchers.Main) {
                        personalPhotosState.value = personalPhotosState.value.map { existing ->
                            val matches = (explicitDocId.isNotBlank() && existing.firestoreDocId == explicitDocId) ||
                                (cleanPhotoId.isNotBlank() && existing.id.removePrefix("photo_") == cleanPhotoId)
                            if (matches) {
                                existing.copy(viewsCount = (existing.viewsCount - 1).coerceAtLeast(0))
                            } else existing
                        }
                        savePersonalPhotosToPrefs()
                    }
                }
            } finally {
                mutationKeys.forEach { inFlightPostViewMutations.remove(it) }
            }
        }
    }

    fun logReelAdViewOnce(reel: ReelEntity) {
        if (isOwnedByCurrentUser(reel.creatorUsername, reel.creatorUid)) return
        val docId = reelFirestoreDocIdByMediaUrl[reel.mediaUrl]
            ?: reelFirestoreDocIdByTimestamp[reel.timestamp]
            ?: reelFirestoreDocIdById[reel.id]
            ?: reel.id.toString()
        val col = reelCollectionByMediaUrl[reel.mediaUrl]
            ?: reelCollectionById[reel.id]
            ?: "reels"
        logMonetizedMediaViewOnce(
            mediaCollection = col,
            mediaId = docId,
            creatorUsername = reel.creatorUsername,
            knownCreatorUid = reel.creatorUid
        )
    }

    fun logStoryAdViewOnce(username: String, explicitStory: StoryModel? = null) {
        val matchedStory = explicitStory ?: allStories.value.firstOrNull {
            it.ownerUsername.equals(username, ignoreCase = true)
        }
        val docId = matchedStory?.firestoreDocId?.takeIf { it.isNotBlank() }
            ?: matchedStory?.storyId?.takeIf { it.isNotBlank() }
            ?: username
        val knownUid = matchedStory?.userId?.takeIf { it.isNotBlank() }
            ?: matchedStory?.creatorUid?.takeIf { it.isNotBlank() }
            ?: storyCreatorUidByDocId[docId]
            ?: storyCreatorUidByOwner[username.trim().lowercase()]
            ?: ""
        if (isOwnedByCurrentUser(username, knownUid)) return
        logMonetizedMediaViewOnce(
            mediaCollection = "stories",
            mediaId = docId,
            creatorUsername = username,
            knownCreatorUid = knownUid
        )
    }

    fun recordReelViewOnce(id: Int) {
        val myUid = (auth.currentUser?.uid ?: activeUserUid()).orEmpty().trim()
        if (myUid.isBlank()) return
        val matchedReel = _reelsState.value.find { it.id == id }
            ?: selectedReelForPreview.value?.takeIf { it.id == id }
            ?: return
        if (isOwnedByCurrentUser(matchedReel.creatorUsername, matchedReel.creatorUid)) return

        logReelAdViewOnce(matchedReel)

        val knownDocId = reelFirestoreDocIdByMediaUrl[matchedReel.mediaUrl]
            ?: reelFirestoreDocIdByTimestamp[matchedReel.timestamp]
            ?: reelFirestoreDocIdById[id]
        val viewKey = knownDocId?.takeIf { it.isNotBlank() }
            ?: matchedReel.mediaUrl.takeIf { it.isNotBlank() }
            ?: id.toString()
        if (hasPersistedViewedKey("viewed_reel_keys", myUid, viewKey)) return
        val sessionKey = "$myUid:$viewKey"
        if (!sessionViewedReelKeys.add(sessionKey)) return

        inFlightReelViewMutations[id] = System.currentTimeMillis()
        _reelsState.value = _reelsState.value.map { reel ->
            if (reel.id == id) reel.copy(viewsCount = reel.viewsCount.coerceAtLeast(0) + 1) else reel
        }
        selectedReelForPreview.value = selectedReelForPreview.value?.let { preview ->
            if (preview.id == id) preview.copy(viewsCount = preview.viewsCount.coerceAtLeast(0) + 1) else preview
        }
        saveReelsToPrefs()
        recalculateCreatorStats()

        val targetCollection = (reelCollectionByMediaUrl[matchedReel.mediaUrl]
            ?: reelCollectionById[id])
            ?.takeIf { it == "reels" || it == "videos" }
            ?: "reels"

        viewModelScope.launch(Dispatchers.IO) {
            try {
                suspend fun resolveDocInCollection(collectionName: String): DocumentReference? {
                    if (!knownDocId.isNullOrBlank()) {
                        val direct = db.collection(collectionName).document(knownDocId)
                        if (docRefExists(direct)) return direct
                    }
                    if (matchedReel.mediaUrl.isNotBlank()) {
                        val byUrl = awaitTask(
                            db.collection(collectionName).whereEqualTo("mediaUrl", matchedReel.mediaUrl).limit(1).get()
                        )
                        byUrl.documents.firstOrNull()?.reference?.let { return it }
                    }
                    val byIntId = awaitTask(
                        db.collection(collectionName).whereEqualTo("reelIntId", id).limit(1).get()
                    )
                    byIntId.documents.firstOrNull()?.reference?.let { return it }
                    val byStrId = awaitTask(
                        db.collection(collectionName).whereEqualTo("id", id.toString()).limit(1).get()
                    )
                    return byStrId.documents.firstOrNull()?.reference
                }

                val targetRef = resolveDocInCollection(targetCollection)
                    ?: resolveDocInCollection(if (targetCollection == "reels") "videos" else "reels")
                if (targetRef == null) {
                    sessionViewedReelKeys.remove(sessionKey)
                    return@launch
                }

                val txResult = awaitTask(
                    db.runTransaction { tx ->
                        val snap = tx.get(targetRef)
                        if (!snap.exists()) return@runTransaction Pair(false, -1L)
                        val docOwnerUid = snap.getString("creatorUid")?.takeIf { it.isNotBlank() }
                            ?: snap.getString("userId")?.takeIf { it.isNotBlank() }
                            ?: ""
                        val docOwnerUname = snap.getString("username").orEmpty()
                        val serverCount = (snap.getLong("viewsCount") ?: 0L).coerceAtLeast(0L)
                        if (docOwnerUid == myUid || (docOwnerUid.isBlank() && isOwnedByCurrentUser(docOwnerUname, docOwnerUid))) {
                            return@runTransaction Pair(false, serverCount)
                        }
                        val viewedBy = (snap.get("viewedBy") as? List<*>)?.mapNotNull { it?.toString()?.trim() }.orEmpty()
                        val viewerIds = (snap.get("viewerIds") as? List<*>)?.mapNotNull { it?.toString()?.trim() }.orEmpty()
                        if (myUid in viewedBy || myUid in viewerIds) {
                            return@runTransaction Pair(false, serverCount)
                        }
                        val nextCount = serverCount + 1L
                        tx.update(
                            targetRef,
                            mapOf(
                                "viewedBy" to FieldValue.arrayUnion(myUid),
                                "viewsCount" to nextCount
                            )
                        )
                        Pair(true, nextCount)
                    }
                )

                val authoritativeCount = txResult.second
                if (authoritativeCount >= 0L) {
                    markPersistedViewedKey("viewed_reel_keys", myUid, viewKey)
                    withContext(Dispatchers.Main) {
                        val finalViews = authoritativeCount.toInt().coerceAtLeast(0)
                        _reelsState.value = _reelsState.value.map { reel ->
                            if (reel.id == id && reel.viewsCount != finalViews) {
                                reel.copy(viewsCount = finalViews)
                            } else reel
                        }
                        selectedReelForPreview.value = selectedReelForPreview.value?.let { preview ->
                            if (preview.id == id && preview.viewsCount != finalViews) {
                                preview.copy(viewsCount = finalViews)
                            } else preview
                        }
                        saveReelsToPrefs()
                        recalculateCreatorStats()
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("YouSnapViewModel", "recordReelViewOnce notice: ${e.message}")
                sessionViewedReelKeys.remove(sessionKey)
                withContext(Dispatchers.Main) {
                    _reelsState.value = _reelsState.value.map { reel ->
                        if (reel.id == id) reel.copy(viewsCount = (reel.viewsCount - 1).coerceAtLeast(0)) else reel
                    }
                    selectedReelForPreview.value = selectedReelForPreview.value?.let { preview ->
                        if (preview.id == id) preview.copy(viewsCount = (preview.viewsCount - 1).coerceAtLeast(0)) else preview
                    }
                    saveReelsToPrefs()
                    recalculateCreatorStats()
                }
            } finally {
                inFlightReelViewMutations.remove(id)
            }
        }
    }
    fun updateReelWatchTime(id: Int, time: Long) {}
    fun updateReelWatchTime(reel: ReelEntity, time: Long = 1L) { updateReelWatchTime(reel.id, time) }

    fun refreshReelsFeed(onComplete: () -> Unit = {}) {
        isReelsRefreshing.value = true
        refreshHomeFeed {
            isReelsRefreshing.value = false
            onComplete()
        }
    }

    fun toggleBookmarkReel(id: Int) {
        val current = bookmarkedReelIds.value
        bookmarkedReelIds.value = if (current.contains(id)) current - id else current + id
    }

    fun reportReel(reelId: Int, reason: String, details: String) {
        val matchedReel = _reelsState.value.find { it.id == reelId }
            ?: selectedReelForPreview.value?.takeIf { it.id == reelId }
        val resolvedDocId = (matchedReel?.let {
            reelFirestoreDocIdByMediaUrl[it.mediaUrl]
                ?: reelFirestoreDocIdByTimestamp[it.timestamp]
        } ?: reelFirestoreDocIdById[reelId]).orEmpty().ifBlank { reelId.toString() }
        val resolvedCollection = (matchedReel?.let { reelCollectionByMediaUrl[it.mediaUrl] }
            ?: reelCollectionById[reelId])
            ?.takeIf { it == "reels" || it == "videos" }
            ?: "reels"

        submitViolationReport(
            reportedCollection = resolvedCollection,
            reportedMediaId = resolvedDocId,
            reportedUsername = matchedReel?.creatorUsername.orEmpty(),
            knownReportedUserId = matchedReel?.creatorUid.orEmpty(),
            reason = reason,
            details = details
        )
    }

    private fun getRegisteredGoogleEmails(): Set<String> {
        return prefs.getStringSet("registered_google_emails", emptySet())
            ?.map { it.trim().lowercase() }
            ?.filter { it.isNotBlank() }
            ?.toSet()
            ?: emptySet()
    }

    private fun recordRegisteredGoogleEmail(email: String) {
        val clean = email.trim().lowercase()
        if (clean.isBlank()) return
        val updated = getRegisteredGoogleEmails().toMutableSet()
        updated.add(clean)
        prefs.edit().putStringSet("registered_google_emails", updated).apply()
    }

    private fun removeRegisteredGoogleEmail(email: String) {
        val clean = email.trim().lowercase()
        if (clean.isBlank()) return
        val updated = getRegisteredGoogleEmails().toMutableSet()
        if (updated.remove(clean)) {
            prefs.edit().putStringSet("registered_google_emails", updated).apply()
        }
    }

    private suspend fun isRegisteredGoogleGmailAccount(enteredEmail: String): Boolean {
        val cleanEmail = enteredEmail.trim().lowercase()
        if (cleanEmail.isBlank() || !cleanEmail.contains("@")) return false

        val currentSignedInUser = auth.currentUser
        if (currentSignedInUser != null) {
            val activeAuthEmail = currentSignedInUser.email?.trim()?.lowercase().orEmpty()
            val activeProfileEmail = _profileState.value.email.trim().lowercase()
            val matchesActive = activeAuthEmail == cleanEmail || activeProfileEmail == cleanEmail
            if (matchesActive) {
                val hasGoogle = currentSignedInUser.providerData.any {
                    it.providerId == GoogleAuthProvider.PROVIDER_ID
                } || cleanEmail in getRegisteredGoogleEmails()
                if (hasGoogle) return true
            }
            // When signed in, only the signed-in user's own registered Gmail account may be changed/reset
            return false
        }

        if (cleanEmail in getRegisteredGoogleEmails()) return true

        val cachedMatch = loadProfileFromPrefs(null, cleanEmail)?.email?.trim()?.lowercase() == cleanEmail
        if (cachedMatch) return true

        if (allUsers.value.any { it.email.trim().lowercase() == cleanEmail }) return true

        return withContext(Dispatchers.IO) {
            try {
                val snap = withTimeoutOrNull(8_000L) {
                    awaitTask(db.collection("users").whereEqualTo("email", cleanEmail).limit(1).get())
                }
                snap != null && !snap.isEmpty
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun applyPasswordUpdateForSignedInUser(
        user: com.google.firebase.auth.FirebaseUser,
        registeredEmail: String,
        newPassword: String,
        onResult: (Boolean, String) -> Unit
    ) {
        val hasPasswordProvider = user.providerData.any {
            it.providerId == EmailAuthProvider.PROVIDER_ID
        }

        fun updateExistingPassword() {
            user.updatePassword(newPassword)
                .addOnSuccessListener {
                    registeredPassword.value = newPassword
                    onResult(true, "Password updated successfully!")
                }
                .addOnFailureListener { updateErr ->
                    val errorMessage = when (updateErr) {
                        is FirebaseAuthRecentLoginRequiredException ->
                            "Please sign in again using Continue with Google and retry updating your password."
                        is com.google.firebase.auth.FirebaseAuthWeakPasswordException ->
                            "Password is too weak. Please choose a stronger password (min 6 characters)."
                        is FirebaseTooManyRequestsException ->
                            "Too many attempts. Please try again later."
                        else ->
                            updateErr.localizedMessage ?: "Failed to update password. Please try again."
                    }
                    onResult(false, errorMessage)
                }
        }

        if (!hasPasswordProvider) {
            val emailCredential = EmailAuthProvider.getCredential(registeredEmail, newPassword)
            user.linkWithCredential(emailCredential)
                .addOnSuccessListener {
                    registeredPassword.value = newPassword
                    onResult(true, "Password updated successfully!")
                }
                .addOnFailureListener { linkErr ->
                    when (linkErr) {
                        is FirebaseAuthUserCollisionException -> updateExistingPassword()
                        is FirebaseAuthRecentLoginRequiredException ->
                            onResult(
                                false,
                                "Please sign in again using Continue with Google and retry updating your password."
                            )
                        is com.google.firebase.auth.FirebaseAuthWeakPasswordException ->
                            onResult(false, "Password is too weak. Please choose a stronger password (min 6 characters).")
                        is FirebaseTooManyRequestsException ->
                            onResult(false, "Too many attempts. Please try again later.")
                        else ->
                            onResult(false, linkErr.localizedMessage ?: "Failed to set password. Please try again.")
                    }
                }
        } else {
            updateExistingPassword()
        }
    }

    fun isCurrentUserMatchingEmail(email: String): Boolean {
        val cleanEmail = email.trim().lowercase()
        val signedInEmail = auth.currentUser?.email?.trim()?.lowercase().orEmpty()
        return cleanEmail.isNotBlank() && auth.currentUser != null && signedInEmail == cleanEmail
    }

    fun completeForgotPasswordWithGoogleToken(
        email: String,
        newPassword: String,
        idToken: String?,
        onSuccess: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        val cleanEmail = email.trim().lowercase()
        if (cleanEmail.isBlank() || !cleanEmail.contains("@")) {
            onError("Gmail account Register নাই")
            return
        }
        if (newPassword.length < 6) {
            onError("Password must be at least 6 characters!")
            return
        }
        if (idToken.isNullOrBlank()) {
            onError("Google verification token is missing. Please try again.")
            return
        }

        pendingLogoutJob?.cancel()
        isPasswordResetInProgress = true
        prefs.edit().remove("pending_logout_signout").apply()

        fun finishResetCleanup(deleteUnregisteredUser: com.google.firebase.auth.FirebaseUser? = null, onDone: () -> Unit) {
            val completeSignOut = {
                try {
                    auth.signOut()
                } catch (_: Throwable) {}
                prefs.edit()
                    .remove("active_user_email")
                    .remove("active_user_uid")
                    .remove("pending_logout_signout")
                    .apply()
                currentUser.value = null
                hadSignedInFirebaseUser = false
                isPasswordResetInProgress = false
                onDone()
            }

            if (deleteUnregisteredUser != null) {
                try {
                    deleteUnregisteredUser.delete().addOnCompleteListener {
                        completeSignOut()
                    }
                } catch (_: Throwable) {
                    completeSignOut()
                }
            } else {
                completeSignOut()
            }
        }

        try {
            val credential = GoogleAuthProvider.getCredential(idToken, null)
            auth.signInWithCredential(credential)
                .addOnSuccessListener { result ->
                    val user = result.user ?: auth.currentUser
                    val isNewFirebaseUser = result.additionalUserInfo?.isNewUser == true
                    val authEmail = user?.email?.trim()?.lowercase().orEmpty()

                    if (user == null || authEmail != cleanEmail) {
                        finishResetCleanup(if (isNewFirebaseUser) user else null) {
                            onError("Gmail account Register নাই")
                        }
                        return@addOnSuccessListener
                    }

                    if (isNewFirebaseUser) {
                        removeRegisteredGoogleEmail(cleanEmail)
                        finishResetCleanup(deleteUnregisteredUser = user) {
                            onError("Gmail account Register নাই")
                        }
                        return@addOnSuccessListener
                    }

                    db.collection("users").document(user.uid).get(Source.SERVER)
                        .addOnSuccessListener { doc ->
                            val status = doc.getString("status")?.trim().orEmpty()
                            val isDeletedFlag = doc.getBoolean("isDeleted") == true ||
                                doc.getBoolean("deleted") == true ||
                                status.equals("Deleted", ignoreCase = true)

                            if (!doc.exists() || isDeletedFlag) {
                                removeRegisteredGoogleEmail(cleanEmail)
                                finishResetCleanup {
                                    onError("Gmail account Register নাই")
                                }
                                return@addOnSuccessListener
                            }

                            val remoteProfile = extractUserProfileFromDoc(doc)?.let { extracted ->
                                extracted.copy(email = extracted.email.ifBlank { cleanEmail })
                            } ?: ProfileEntity(
                                id = user.uid.hashCode(),
                                name = cleanEmail.substringBefore("@"),
                                username = cleanEmail.substringBefore("@").lowercase()
                                    .replace(Regex("[^a-z0-9_]"), "")
                                    .ifEmpty { "user" }
                                    .take(50),
                                email = cleanEmail
                            )
                            saveProfileToPrefs(remoteProfile, user.uid)
                            recordRegisteredGoogleEmail(cleanEmail)

                            applyPasswordUpdateForSignedInUser(user, cleanEmail, newPassword) { success, message ->
                                finishResetCleanup {
                                    if (success) {
                                        val usernameLabel = remoteProfile.username.takeIf { it.isNotBlank() }?.let { " (@$it)" }.orEmpty()
                                        onSuccess("Password updated successfully! You can now log in with your username$usernameLabel and new password.")
                                    } else {
                                        onError(message)
                                    }
                                }
                            }
                        }
                        .addOnFailureListener { getErr ->
                            finishResetCleanup {
                                onError("Failed to verify registered account: ${getErr.localizedMessage ?: "Please check your internet connection and try again."}")
                            }
                        }
                }
                .addOnFailureListener { authErr ->
                    finishResetCleanup {
                        onError("Google verification failed: ${authErr.localizedMessage ?: "Please try again."}")
                    }
                }
        } catch (e: Throwable) {
            finishResetCleanup {
                onError("Google verification failed: ${e.localizedMessage ?: "Please try again."}")
            }
        }
    }

    fun resetPassword(
        email: String,
        newPassword: String,
        onSuccess: (String) -> Unit,
        onReauthRequired: () -> Unit = {},
        onError: (String) -> Unit
    ) {
        val cleanEmail = email.trim().lowercase()
        if (cleanEmail.isBlank()) {
            onError("Gmail account Register নাই")
            return
        }
        if (newPassword.length < 6) {
            onError("Password must be at least 6 characters!")
            return
        }

        val signedInUser = auth.currentUser
        val signedInEmail = signedInUser?.email?.trim()?.lowercase().orEmpty()
        if (signedInUser != null && signedInEmail == cleanEmail) {
            viewModelScope.launch {
                val isRegistered = isRegisteredGoogleGmailAccount(cleanEmail)
                if (!isRegistered) {
                    onError("Gmail account Register নাই")
                    return@launch
                }
                applyPasswordUpdateForSignedInUser(signedInUser, cleanEmail, newPassword) { success, message ->
                    if (success) {
                        onSuccess(message)
                    } else if (message.contains("sign in again", ignoreCase = true)) {
                        onReauthRequired()
                    } else {
                        onError(message)
                    }
                }
            }
            return
        }

        onReauthRequired()
    }

    fun loginAsDemoUser(onSuccess: () -> Unit) {
        val demoProfile = ProfileEntity(name = "Demo User", username = "demouser", email = "demo@yousnap.app")
        isPinUnlockedForSession = true
        _profileState.value = demoProfile
        _settingsState.value = _settingsState.value.copy(appPin = "", isPinEnabled = false)
        saveProfileToPrefs(demoProfile, "demouser")
        loadFollowingFromFirestore()
        startListeningToNotifications()
        startListeningToAccountStatus()
        syncFcmToken()
        onSuccess()
    }

    fun followBackUser(notifId: String, username: String, targetUid: String = "") {
        val targetItem = notifications.value.firstOrNull { it.id == notifId || it.docPath == notifId }
        val resolvedUid = targetUid.trim().ifBlank { targetItem?.senderUid.orEmpty() }
        if (!isFollowingUser(username, resolvedUid)) {
            toggleFollowUser(targetUsername = username, targetUid = resolvedUid)
        }
        notifications.value = notifications.value.map {
            if (it.id == notifId || it.docPath == notifId) {
                it.copy(isFollowingBack = true, isRead = true, read = true)
            } else it
        }
        unreadNotificationsCount.value = notifications.value.count { !it.isRead }
        if (notifId.isNotBlank()) {
            val docRef = if (targetItem?.docPath?.contains("/") == true) {
                db.document(targetItem.docPath)
            } else {
                db.collection("notifications").document(notifId)
            }
            docRef.update(mapOf("isFollowingBack" to true, "isRead" to true, "read" to true))
                .addOnFailureListener { e ->
                    android.util.Log.w("YouSnapViewModel", "Follow back update notice: ${e.message}")
                }
        }
    }
    fun followBackUser(notifId: Int, username: String) {
        followBackUser(notifId.toString(), username, "")
    }

    private fun markBroadcastReadLocally(uid: String, docId: String) {
        if (uid.isBlank() || docId.isBlank()) return
        val key = "read_broadcast_ids_$uid"
        val updated = prefs.getStringSet(key, emptySet())?.toMutableSet() ?: mutableSetOf()
        if (updated.add(docId)) {
            prefs.edit().putStringSet(key, updated).apply()
        }
    }

    private fun isBroadcastMarkedReadLocally(uid: String, docId: String): Boolean {
        if (uid.isBlank() || docId.isBlank()) return false
        return prefs.getStringSet("read_broadcast_ids_$uid", emptySet())?.contains(docId) == true
    }

    private fun markNotificationReadLocally(uid: String, docId: String, docPath: String) {
        val scopedUid = uid.ifBlank { "guest" }
        val key = "read_notif_ids_$scopedUid"
        val updated = prefs.getStringSet(key, emptySet())?.toMutableSet() ?: mutableSetOf()
        var changed = false
        if (docId.isNotBlank() && updated.add(docId)) changed = true
        if (docPath.isNotBlank() && updated.add(docPath)) changed = true
        if (changed) {
            prefs.edit().putStringSet(key, updated).apply()
        }
    }

    private fun isNotificationMarkedReadLocally(uid: String, docId: String, docPath: String): Boolean {
        val scopedUid = uid.ifBlank { "guest" }
        val readSet = prefs.getStringSet("read_notif_ids_$scopedUid", emptySet()) ?: return false
        return (docId.isNotBlank() && docId in readSet) || (docPath.isNotBlank() && docPath in readSet)
    }

    private fun updateBackingNotifMapsAsRead(targetIds: Set<String>) {
        if (targetIds.isEmpty()) return
        val maps = listOf(
            notifDocsByUid,
            notifDocsByUserId,
            notifDocsByRecipientId,
            notifDocsByBroadcast,
            notifDocsByUserSubcol,
            notifDocsByUsername
        )
        maps.forEach { map ->
            map.entries.forEach { (key, entity) ->
                if (key in targetIds || entity.id in targetIds || entity.docPath in targetIds) {
                    map[key] = entity.copy(isRead = true, read = true)
                }
            }
        }
    }

    private fun persistNotificationReadState(notif: NotificationEntity) {
        val myUid = (auth.currentUser?.uid ?: activeUserUid()).orEmpty().trim()
        markNotificationReadLocally(myUid, notif.id, notif.docPath)
        if (notif.isBroadcastGlobal) {
            markBroadcastReadLocally(myUid, notif.id)
            return
        }
        val docRef = if (notif.docPath.contains("/")) {
            db.document(notif.docPath)
        } else if (notif.id.isNotBlank()) {
            db.collection("notifications").document(notif.id)
        } else {
            return
        }
        docRef.update(mapOf("isRead" to true, "read" to true))
            .addOnFailureListener { e ->
                android.util.Log.w("YouSnapViewModel", "Mark notification read notice: ${e.message}")
            }
    }

    fun markNotificationAsRead(notifId: String) {
        if (notifId.isBlank()) return
        val targetNotif = notifications.value.firstOrNull { it.id == notifId || it.docPath == notifId }
        val keys = buildSet {
            add(notifId)
            targetNotif?.id?.takeIf { it.isNotBlank() }?.let(::add)
            targetNotif?.docPath?.takeIf { it.isNotBlank() }?.let(::add)
        }
        updateBackingNotifMapsAsRead(keys)
        notifications.value = notifications.value.map {
            if (it.id == notifId || it.docPath == notifId) {
                it.copy(isRead = true, read = true)
            } else it
        }
        unreadNotificationsCount.value = notifications.value.count { !it.isRead }
        if (targetNotif != null) {
            persistNotificationReadState(targetNotif)
        } else {
            val myUid = (auth.currentUser?.uid ?: activeUserUid()).orEmpty().trim()
            markNotificationReadLocally(myUid, notifId, "")
            db.collection("notifications").document(notifId)
                .update(mapOf("isRead" to true, "read" to true))
        }
    }

    fun markAllNotificationsAsRead() {
        val unreadItems = notifications.value.filter { !it.isRead || !it.read }
        if (unreadItems.isEmpty()) {
            unreadNotificationsCount.value = 0
            return
        }
        val keys = unreadItems.flatMap { listOfNotNull(it.id.takeIf(String::isNotBlank), it.docPath.takeIf(String::isNotBlank)) }.toSet()
        updateBackingNotifMapsAsRead(keys)
        notifications.value = notifications.value.map { it.copy(isRead = true, read = true) }
        unreadNotificationsCount.value = 0
        unreadItems.forEach { item ->
            persistNotificationReadState(item)
        }
    }

    fun removeNotification(notifId: String) {
        val targetItem = notifications.value.firstOrNull { it.id == notifId || it.docPath == notifId }
        val targetKey = targetItem?.docPath?.ifBlank { targetItem.id } ?: notifId
        val maps = listOf(
            notifDocsByUid,
            notifDocsByUserId,
            notifDocsByRecipientId,
            notifDocsByBroadcast,
            notifDocsByUserSubcol,
            notifDocsByUsername
        )
        maps.forEach { map ->
            map.remove(targetKey)
            map.remove(notifId)
        }
        notifications.value = notifications.value.filter { it.id != notifId && it.docPath != notifId }
        unreadNotificationsCount.value = notifications.value.count { !it.isRead }
        if (targetItem?.isBroadcastGlobal == true) {
            val myUid = (auth.currentUser?.uid ?: activeUserUid()).orEmpty().trim()
            markBroadcastReadLocally(myUid, targetItem.id)
            return
        }
        if (notifId.isNotBlank()) {
            val docRef = if (targetItem?.docPath?.contains("/") == true) {
                db.document(targetItem.docPath)
            } else {
                db.collection("notifications").document(notifId)
            }
            docRef.delete().addOnFailureListener { e ->
                android.util.Log.w("YouSnapViewModel", "Delete notification notice: ${e.message}")
            }
        }
    }
    fun removeNotification(notifId: Int) {
        removeNotification(notifId.toString())
    }

    fun syncFcmToken() {
        try {
            FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
                if (!token.isNullOrBlank()) {
                    prefs.edit().putString("fcm_token", token).apply()
                    val uid = auth.currentUser?.uid?.takeIf { it.isNotBlank() } ?: activeUserUid()
                    val profile = _profileState.value
                    if (!uid.isNullOrBlank() && auth.currentUser?.uid == uid) {
                        val link = DeepLinkHelper.buildProfileUrl(uid)
                        profileLinkByUid[uid] = link
                        db.collection("users").document(uid).set(
                            mapOf(
                                "uid" to uid,
                                "userId" to uid,
                                "fcmToken" to token,
                                "fcmUpdatedAt" to System.currentTimeMillis(),
                                "username" to profile.username,
                                "name" to profile.name,
                                "profileLink" to link
                            ),
                            SetOptions.merge()
                        )
                    }
                }
            }
        } catch (t: Throwable) {
            android.util.Log.w("YouSnapViewModel", "FCM token sync notice: ${t.message}")
        }
    }

    private fun followingPrefsKey(uid: String): String {
        return "following_records_" + uid.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_")
    }

    private fun saveFollowingToPrefs(uid: String) {
        if (uid.isBlank()) return
        try {
            val records = synchronized(followDocRecordsLock) { cachedFollowRecords.toList() }
            val arr = JSONArray()
            records.forEach { (docId, targetUid, targetUsername) ->
                arr.put(JSONObject().apply {
                    put("docId", docId)
                    put("targetUid", targetUid)
                    put("targetUsername", targetUsername)
                })
            }
            prefs.edit().putString(followingPrefsKey(uid), arr.toString()).apply()
        } catch (_: Exception) {}
    }

    private fun restoreCachedFollowingImmediate(uid: String) {
        if (uid.isBlank()) return
        try {
            val raw = prefs.getString(followingPrefsKey(uid), null) ?: return
            val arr = JSONArray(raw)
            val records = mutableListOf<Triple<String, String, String>>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                records.add(
                    Triple(
                        o.optString("docId", ""),
                        o.optString("targetUid", ""),
                        o.optString("targetUsername", "")
                    )
                )
            }
            synchronized(followDocRecordsLock) {
                cachedFollowRecords.clear()
                cachedFollowRecords.addAll(records)
            }
            applyFollowRecordsToState(records)
        } catch (_: Exception) {}
    }

    private fun applyFollowRecordsToState(records: List<Triple<String, String, String>>) {
        val nextUids = mutableSetOf<String>()
        val nextMap = mutableMapOf<String, Boolean>()
        records.forEach { (_, rawTargetUid, rawTargetUsername) ->
            val tUid = rawTargetUid.trim()
            val tUsername = rawTargetUsername.trim().removePrefix("@").trim()
            if (tUid.isNotBlank()) {
                nextUids.add(tUid)
                nextMap[tUid] = true
                userProfileByUidMap[tUid]?.username?.trim()?.takeIf { it.isNotBlank() }?.let { liveUname ->
                    nextMap[liveUname] = true
                }
            }
            if (tUsername.isNotBlank()) {
                nextMap[tUsername] = true
            }
        }
        followedTargetUids.value = nextUids
        otherUserIsFollowing.value = nextMap
        _reelsState.value = _reelsState.value.map { reel ->
            val following = isFollowingUser(reel.creatorUsername, reel.creatorUid)
            if (reel.isFollowingCreator != following) reel.copy(isFollowingCreator = following) else reel
        }
        notifications.value = notifications.value.map { notif ->
            if (notif.type.equals("follow", ignoreCase = true)) {
                val following = isFollowingUser(notif.username, notif.senderUid)
                if (following != notif.isFollowingBack) notif.copy(isFollowingBack = following) else notif
            } else notif
        }
    }

    private fun stopListeningToFollowing() {
        followsListener?.remove()
        followsListener = null
    }

    private fun startListeningToFollowing() {
        val myUid = (auth.currentUser?.uid ?: activeUserUid()).orEmpty().trim()
        if (myUid.isBlank()) return
        stopListeningToFollowing()
        followsListener = db.collection("follows")
            .whereEqualTo("followerUid", myUid)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    android.util.Log.w("YouSnapViewModel", "Follows listener error: ${error.message}")
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                val records = snapshot.documents.map { doc ->
                    Triple(
                        doc.id,
                        doc.getString("targetUid")?.trim().orEmpty(),
                        doc.getString("targetUsername")?.trim().orEmpty()
                    )
                }
                synchronized(followDocRecordsLock) {
                    cachedFollowRecords.clear()
                    cachedFollowRecords.addAll(records)
                }
                applyFollowRecordsToState(records)
                saveFollowingToPrefs(myUid)

                val distinctFollowingCount = records.mapNotNull { (_, tUid, tName) ->
                    tUid.ifBlank { tName.lowercase() }.takeIf { it.isNotBlank() }
                }.distinct().size
                if (!snapshot.metadata.isFromCache || distinctFollowingCount > 0) {
                    myFollowingCount.value = distinctFollowingCount
                    if (_profileState.value.followingCount != distinctFollowingCount) {
                        val updated = _profileState.value.copy(followingCount = distinctFollowingCount)
                        _profileState.value = updated
                        saveProfileToPrefs(updated, myUid)
                        if (auth.currentUser?.uid == myUid) {
                            db.collection("users").document(myUid)
                                .set(mapOf("followingCount" to distinctFollowingCount), SetOptions.merge())
                        }
                    }
                }
            }
    }

    private fun loadFollowingFromFirestore() {
        startListeningToFollowing()
    }

    private fun createAndPushFirestoreNotification(
        type: String,
        recipientUsername: String,
        recipientUid: String = "",
        detail: String,
        postId: String = "",
        postMediaUrl: String = "",
        fixedDocId: String? = null
    ) {
        val sender = _profileState.value
        val senderUsername = sender.username.ifBlank { "user" }
        val senderUid = activeUserUid().orEmpty().ifBlank { senderUsername }
        val cleanRecipient = recipientUsername.trim()

        if ((recipientUid.isNotBlank() && recipientUid == senderUid) ||
            (cleanRecipient.isNotBlank() && cleanRecipient.equals(senderUsername, ignoreCase = true))
        ) {
            return
        }
        if (cleanRecipient.isBlank() && recipientUid.isBlank()) return

        val nowMs = System.currentTimeMillis()
        val docId = fixedDocId ?: "notif_${type.lowercase()}_${senderUsername.lowercase().replace(Regex("[^a-z0-9_]"), "")}_$nowMs"

        viewModelScope.launch(Dispatchers.IO) {
            try {
                var resolvedRecipientUid = recipientUid.trim()
                if (resolvedRecipientUid.isBlank() && cleanRecipient.isNotBlank()) {
                    val userSnap = withTimeoutOrNull(4000L) {
                        awaitTask(db.collection("users").whereEqualTo("username", cleanRecipient).limit(1).get())
                    }
                    resolvedRecipientUid = userSnap?.documents?.firstOrNull()?.id.orEmpty()
                }

                val payload = mapOf(
                    "id" to docId,
                    "type" to type.lowercase(),
                    "senderUid" to senderUid,
                    "senderUsername" to senderUsername,
                    "senderName" to sender.name.ifBlank { senderUsername },
                    "senderAvatar" to resolveCurrentUserRemotePhotoUrl(),
                    "recipientUid" to resolvedRecipientUid,
                    "recipientUsername" to cleanRecipient,
                    "postId" to postId,
                    "postMediaUrl" to postMediaUrl,
                    "detail" to detail,
                    "isFollowingBack" to (otherUserIsFollowing.value.entries.firstOrNull {
                        it.key.equals(cleanRecipient, ignoreCase = true)
                    }?.value ?: false),
                    "isRead" to false,
                    "timestamp" to nowMs,
                    "createdAt" to FieldValue.serverTimestamp()
                )
                awaitTask(db.collection("notifications").document(docId).set(payload))
            } catch (e: Exception) {
                android.util.Log.w("YouSnapViewModel", "Notification write notice: ${e.message}")
            }
        }
    }

    private fun stopListeningToNotifications() {
        notifUidListener?.remove()
        notifUidListener = null
        notifUserIdListener?.remove()
        notifUserIdListener = null
        notifRecipientIdListener?.remove()
        notifRecipientIdListener = null
        notifBroadcastListener?.remove()
        notifBroadcastListener = null
        notifUserSubcolListener?.remove()
        notifUserSubcolListener = null
        notifUsernameListener?.remove()
        notifUsernameListener = null
        notifDocsByUid.clear()
        notifDocsByUserId.clear()
        notifDocsByRecipientId.clear()
        notifDocsByBroadcast.clear()
        notifDocsByUserSubcol.clear()
        notifDocsByUsername.clear()
    }

    private fun parseTimestampMillis(rawValue: Any?): Long {
        return when (rawValue) {
            is com.google.firebase.Timestamp -> rawValue.toDate().time
            is java.util.Date -> rawValue.time
            is Number -> {
                val n = rawValue.toLong()
                if (n in 1L..9_999_999_999L) n * 1000L else n
            }
            is String -> {
                val clean = rawValue.trim()
                if (clean.isBlank()) {
                    0L
                } else {
                    clean.toLongOrNull()?.let { n ->
                        if (n in 1L..9_999_999_999L) n * 1000L else n
                    } ?: try {
                        java.time.Instant.parse(clean).toEpochMilli()
                    } catch (_: Throwable) {
                        val patterns = listOf(
                            "yyyy-MM-dd'T'HH:mm:ss.SSSZ",
                            "yyyy-MM-dd'T'HH:mm:ssZ",
                            "yyyy-MM-dd HH:mm:ss",
                            "yyyy-MM-dd"
                        )
                        var parsed = 0L
                        for (pattern in patterns) {
                            try {
                                val sdf = java.text.SimpleDateFormat(pattern, java.util.Locale.US)
                                val date = sdf.parse(clean)
                                if (date != null) {
                                    parsed = date.time
                                    break
                                }
                            } catch (_: Throwable) {}
                        }
                        parsed
                    }
                }
            }
            else -> 0L
        }
    }

    private fun extractNotificationTimestampMillis(doc: com.google.firebase.firestore.DocumentSnapshot): Long {
        val createdAtEstimate = try {
            doc.get("createdAt", com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        } catch (_: Throwable) {
            doc.get("createdAt")
        }
        val candidates = listOf(
            createdAtEstimate,
            doc.get("timestamp"),
            doc.get("sentAt"),
            doc.get("updatedAt")
        )
        for (candidate in candidates) {
            val ms = parseTimestampMillis(candidate)
            if (ms > 0L) return ms
        }
        return if (doc.metadata.hasPendingWrites()) System.currentTimeMillis() else 0L
    }

    fun startListeningToNotifications() {
        stopListeningToNotifications()
        val authUid = auth.currentUser?.uid?.trim().orEmpty()
        val myUid = authUid.ifBlank { activeUserUid().orEmpty().trim() }
        val myUsername = _profileState.value.username.trim()
        if (myUid.isBlank() && (myUsername.isBlank() || myUsername == "user")) return

        fun parseNotif(doc: com.google.firebase.firestore.DocumentSnapshot): NotificationEntity? {
            val type = (doc.getString("type") ?: "activity").trim().lowercase().ifBlank { "activity" }
            val isAdminOrBroadcast = type == "admin_message" || type == "broadcast"
            val title = (doc.getString("title") ?: doc.getString("subject") ?: "").trim()
            val message = (doc.getString("message")
                ?: doc.getString("body")
                ?: doc.getString("detail")
                ?: doc.getString("text")
                ?: "").trim()
            val senderUsername = (doc.getString("senderUsername") ?: doc.getString("username") ?: "").trim()
            val userId = (doc.getString("userId") ?: doc.getString("uid") ?: "").trim()
            val recipientId = (doc.getString("recipientId") ?: "").trim()
            val recipientUid = (doc.getString("recipientUid") ?: "").trim()
            val recipientUsername = (doc.getString("recipientUsername") ?: "").trim()

            // For broadcast docs, make sure a broadcast targeted specifically to another user is never shown here
            if (type == "broadcast" && myUid.isNotBlank()) {
                val explicitTargets = listOf(userId, recipientId, recipientUid)
                    .filter { it.isNotBlank() && !it.equals("all", ignoreCase = true) && it != "*" }
                if (explicitTargets.isNotEmpty() && myUid !in explicitTargets) {
                    return null
                }
            }

            if (!isAdminOrBroadcast && senderUsername.isBlank() && title.isBlank() && message.isBlank()) {
                return null
            }

            val ts = extractNotificationTimestampMillis(doc)
            val displayTime = if (ts > 0L) formatRelativeTime(ts) else "Recently"

            val hasIsRead = doc.contains("isRead")
            val hasRead = doc.contains("read")
            val isReadField = doc.getBoolean("isRead")
            val readField = doc.getBoolean("read")
            val rawIsUnread = (isReadField == false) || (readField == false) || (!hasIsRead && !hasRead)

            val docPath = doc.reference.path
            val isOwnedByMe = myUid.isNotBlank() && (
                userId == myUid ||
                    recipientId == myUid ||
                    recipientUid == myUid ||
                    docPath.startsWith("users/$myUid/notifications/")
                )
            val isBroadcastGlobal = (type == "broadcast") && !isOwnedByMe
            val effectiveIsRead = isNotificationMarkedReadLocally(myUid, doc.id, docPath) ||
                (isBroadcastGlobal && isBroadcastMarkedReadLocally(myUid, doc.id)) ||
                !rawIsUnread
            val effectiveReadBool = if (effectiveIsRead) true else (readField ?: false)

            val rawSenderUid = doc.getString("senderUid").orEmpty().trim()
            val matchedSender = if (!isAdminOrBroadcast) {
                resolveMatchedUser(rawSenderUid, senderUsername)
            } else null
            if (!isAdminOrBroadcast && matchedSender == null && rawSenderUid.isNotBlank()) {
                ensureUsersLoadedForUids(listOf(rawSenderUid))
            }
            val liveSenderUsername = matchedSender?.username?.takeIf { it.isNotBlank() && it != "user" }
                ?: senderUsername
            val isFollowingBack = doc.getBoolean("isFollowingBack") == true ||
                isFollowingUser(liveSenderUsername, rawSenderUid)

            val resolvedTitle = when {
                title.isNotBlank() -> title
                type == "broadcast" -> "Announcement"
                type == "admin_message" -> "Admin Message"
                else -> ""
            }
            val resolvedSenderName = when {
                isAdminOrBroadcast -> doc.getString("senderName").orEmpty().ifBlank { resolvedTitle }
                matchedSender?.name?.isNotBlank() == true -> matchedSender.name
                else -> doc.getString("senderName").orEmpty().ifBlank { liveSenderUsername }
            }
            val resolvedSenderAvatar = if (matchedSender != null && !isAdminOrBroadcast) {
                ProfilePhotoUtils.normalizeRemotePhotoUrl(matchedSender.profilePic)
            } else {
                ProfilePhotoUtils.normalizeRemotePhotoUrl(doc.getString("senderAvatar").orEmpty())
            }

            return NotificationEntity(
                id = doc.id,
                type = type,
                title = resolvedTitle,
                message = message,
                username = liveSenderUsername,
                senderUid = rawSenderUid,
                senderName = resolvedSenderName,
                userAvatarUrl = resolvedSenderAvatar,
                userId = userId,
                recipientId = recipientId,
                recipientUid = recipientUid,
                recipientUsername = recipientUsername,
                postId = doc.getString("postId").orEmpty(),
                postMediaUrl = com.example.data.CdnConfig.getFullMediaUrl(doc.getString("postMediaUrl").orEmpty()),
                time = displayTime,
                detail = message,
                isFollowingBack = isFollowingBack,
                isRead = effectiveIsRead,
                read = effectiveReadBool,
                timestamp = ts,
                docPath = docPath,
                isBroadcastGlobal = isBroadcastGlobal
            )
        }

        fun publishMerged() {
            val combined = LinkedHashMap<String, NotificationEntity>()
            listOf(
                notifDocsByUid,
                notifDocsByUserId,
                notifDocsByRecipientId,
                notifDocsByBroadcast,
                notifDocsByUserSubcol,
                notifDocsByUsername
            ).forEach { sourceMap ->
                sourceMap.forEach { (key, item) ->
                    val existing = combined[key]
                    if (existing == null || item.timestamp >= existing.timestamp) {
                        combined[key] = item
                    }
                }
            }
            val sorted = combined.values.sortedByDescending { it.timestamp }
            notifications.value = sorted
            unreadNotificationsCount.value = sorted.count { !it.isRead }
        }

        fun handleSnapshot(
            targetMap: java.util.concurrent.ConcurrentHashMap<String, NotificationEntity>,
            snapshot: com.google.firebase.firestore.QuerySnapshot?
        ) {
            if (snapshot == null) return
            targetMap.clear()
            snapshot.documents.forEach { doc ->
                parseNotif(doc)?.let { entity ->
                    val key = entity.docPath.ifBlank { entity.id }
                    targetMap[key] = entity
                }
            }
            publishMerged()

            snapshot.documentChanges.forEach { change ->
                if (change.type == DocumentChange.Type.ADDED) {
                    val notif = parseNotif(change.document) ?: return@forEach
                    val typeLower = notif.type.lowercase()
                    val isAdminOrBroadcast = typeLower == "admin_message" || typeLower == "broadcast"
                    val isSelf = !isAdminOrBroadcast && (
                        (notif.senderUid.isNotBlank() && notif.senderUid == myUid) ||
                            (notif.username.isNotBlank() && notif.username.equals(myUsername, ignoreCase = true))
                        )
                    val isFresh = notif.timestamp >= (appLaunchTimestampMs - 5_000L)
                    if (!isSelf && !notif.isRead && isFresh && displayedSystemNotifIds.add(notif.id)) {
                        val pushTitle = when (typeLower) {
                            "admin_message" -> notif.title.ifBlank { "Admin Message" }
                            "broadcast" -> notif.title.ifBlank { "YouSnap Announcement" }
                            "follow" -> "New Follower"
                            "like" -> "New Like"
                            "comment" -> "New Comment"
                            else -> notif.title.ifBlank { "YouSnap" }
                        }
                        val pushBody = if (isAdminOrBroadcast) {
                            notif.message.ifBlank { notif.detail }.ifBlank { pushTitle }
                        } else {
                            "@${notif.username} ${notif.detail}".trim()
                        }
                        YouSnapNotificationHelper.showNotification(
                            context = app,
                            title = pushTitle,
                            body = pushBody,
                            type = notif.type,
                            senderUsername = notif.username,
                            postId = notif.postId,
                            notificationKey = notif.id
                        )
                    }
                }
            }
        }

        if (myUid.isNotBlank()) {
            // Query 1: notifications where userId == currentAuthUid (no orderBy to avoid composite index)
            notifUserIdListener = db.collection("notifications")
                .whereEqualTo("userId", myUid)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        android.util.Log.w("YouSnapViewModel", "Notif userId listener notice: ${error.message}")
                        return@addSnapshotListener
                    }
                    handleSnapshot(notifDocsByUserId, snapshot)
                }

            // Query 2: notifications where recipientId == currentAuthUid (no orderBy)
            notifRecipientIdListener = db.collection("notifications")
                .whereEqualTo("recipientId", myUid)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        android.util.Log.w("YouSnapViewModel", "Notif recipientId listener notice: ${error.message}")
                        return@addSnapshotListener
                    }
                    handleSnapshot(notifDocsByRecipientId, snapshot)
                }

            // Query 3: notifications where recipientUid == currentAuthUid (social activity)
            notifUidListener = db.collection("notifications")
                .whereEqualTo("recipientUid", myUid)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        android.util.Log.w("YouSnapViewModel", "Notif recipientUid listener notice: ${error.message}")
                        return@addSnapshotListener
                    }
                    handleSnapshot(notifDocsByUid, snapshot)
                }

            // Query 4: broadcast announcements (type == "broadcast", no orderBy)
            notifBroadcastListener = db.collection("notifications")
                .whereEqualTo("type", "broadcast")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        android.util.Log.w("YouSnapViewModel", "Notif broadcast listener notice: ${error.message}")
                        return@addSnapshotListener
                    }
                    handleSnapshot(notifDocsByBroadcast, snapshot)
                }

            // Query 5: users/{uid}/notifications subcollection (no orderBy)
            notifUserSubcolListener = db.collection("users")
                .document(myUid)
                .collection("notifications")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        android.util.Log.w("YouSnapViewModel", "Notif subcollection listener notice: ${error.message}")
                        return@addSnapshotListener
                    }
                    handleSnapshot(notifDocsByUserSubcol, snapshot)
                }
        } else if (myUsername.isNotBlank() && myUsername != "user") {
            notifUsernameListener = db.collection("notifications")
                .whereEqualTo("recipientUsername", myUsername)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        android.util.Log.w("YouSnapViewModel", "Notif username listener notice: ${error.message}")
                        return@addSnapshotListener
                    }
                    handleSnapshot(notifDocsByUsername, snapshot)
                }
        }
    }

    private fun formatRelativeTime(timestampMs: Long): String {
        if (timestampMs <= 0L) return "Recently"
        val diff = (System.currentTimeMillis() - timestampMs).coerceAtLeast(0L)
        val seconds = diff / 1000L
        val minutes = seconds / 60L
        val hours = minutes / 60L
        val days = hours / 24L
        return when {
            seconds < 60L -> "Just now"
            minutes < 60L -> "${minutes}m"
            hours < 24L -> "${hours}h"
            days < 7L -> "${days}d"
            else -> {
                val sdf = java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.US)
                sdf.format(java.util.Date(timestampMs))
            }
        }
    }

    private fun getOrCreateDeviceSessionId(): String {
        val existing = prefs.getString("device_session_id", null)?.trim().orEmpty()
        if (existing.matches(Regex("^[a-zA-Z0-9_-]{8,128}$"))) {
            return existing
        }
        val generated = java.util.UUID.randomUUID().toString()
        prefs.edit().putString("device_session_id", generated).apply()
        return generated
    }

    private fun getCurrentDeviceName(): String {
        val manufacturer = android.os.Build.MANUFACTURER.orEmpty().trim()
        val brand = android.os.Build.BRAND.orEmpty().trim()
        val model = android.os.Build.MODEL.orEmpty().trim()
        val vendor = when {
            brand.isNotBlank() && model.startsWith(brand, ignoreCase = true) -> brand
            manufacturer.isNotBlank() -> manufacturer
            else -> brand
        }.replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(java.util.Locale.getDefault()) else it.toString()
        }
        val raw = when {
            model.isBlank() && vendor.isNotBlank() -> "$vendor Phone"
            model.isBlank() -> "Android Phone"
            vendor.isNotBlank() && !model.startsWith(vendor, ignoreCase = true) ->
                "$vendor $model"
            else -> model
        }
        return raw.trim().take(120).ifBlank { "Android Phone" }
    }

    private fun getCurrentDeviceBrand(): String {
        val rawBrand = android.os.Build.MANUFACTURER.orEmpty().trim()
            .ifBlank { android.os.Build.BRAND.orEmpty().trim() }
        return rawBrand.replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(java.util.Locale.getDefault()) else it.toString()
        }.take(60).ifBlank { "Android" }
    }

    private fun getCurrentDeviceModel(): String {
        return android.os.Build.MODEL.orEmpty().trim().take(80).ifBlank { "Unknown" }
    }

    private fun getCurrentDeviceOsInfo(): String {
        val release = android.os.Build.VERSION.RELEASE.orEmpty().trim()
        return if (release.isNotBlank()) "Android $release".take(60) else "Android Mobile"
    }

    private fun buildCurrentDeviceMetadataMap(): Map<String, Any> {
        return mapOf(
            "deviceName" to getCurrentDeviceName(),
            "deviceBrand" to getCurrentDeviceBrand(),
            "deviceModel" to getCurrentDeviceModel(),
            "osVersion" to getCurrentDeviceOsInfo(),
            "platform" to "Android",
            "lastSeenAt" to FieldValue.serverTimestamp()
        )
    }

    fun syncDeviceMetadataToUserDoc(uidOverride: String? = null, force: Boolean = false) {
        val currentAuthUid = auth.currentUser?.uid?.trim().orEmpty()
        val uid = uidOverride?.trim()?.takeIf { it.isNotBlank() } ?: currentAuthUid
        if (uid.isBlank() || currentAuthUid != uid) return
        if (prefs.getBoolean("pending_logout_signout", false) ||
            isAccountCreationInProgress ||
            isPasswordResetInProgress ||
            isHandlingAccountDeletion ||
            isManualLogoutInProgress
        ) return

        val now = System.currentTimeMillis()
        if (!force && lastDeviceDocSyncUid == uid && (now - lastDeviceDocSyncAtMs) < 15_000L) {
            return
        }
        lastDeviceDocSyncUid = uid
        lastDeviceDocSyncAtMs = now

        val deviceFields = buildCurrentDeviceMetadataMap()
        db.collection("users")
            .document(uid)
            .update(deviceFields)
            .addOnFailureListener { e ->
                if (e is com.google.firebase.firestore.FirebaseFirestoreException &&
                    e.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.NOT_FOUND &&
                    auth.currentUser?.uid == uid
                ) {
                    db.collection("users")
                        .document(uid)
                        .set(buildUserDocMap(_profileState.value, uid), SetOptions.merge())
                        .addOnFailureListener { innerErr ->
                            android.util.Log.w("YouSnapViewModel", "Device metadata create notice: ${innerErr.message}")
                        }
                } else {
                    android.util.Log.w("YouSnapViewModel", "Device metadata sync notice: ${e.message}")
                }
            }
    }

    private fun formatDeviceSessionTimeAgo(timestampMs: Long): String {
        if (timestampMs <= 0L) return "Recently"
        val diffMs = (System.currentTimeMillis() - timestampMs).coerceAtLeast(0L)
        val seconds = diffMs / 1000L
        val minutes = seconds / 60L
        val hours = minutes / 60L
        val days = hours / 24L
        return when {
            seconds < 90L -> "Active now"
            minutes < 60L -> "${minutes}m ago"
            hours < 24L -> "${hours}h ago"
            days < 7L -> "${days}d ago"
            else -> "${days / 7L}w ago"
        }
    }

    fun registerCurrentDeviceSession(uidOverride: String? = null, isFreshLogin: Boolean = false) {
        val uid = uidOverride?.trim()?.takeIf { it.isNotBlank() } ?: auth.currentUser?.uid ?: return
        if (prefs.getBoolean("pending_logout_signout", false)) return
        syncDeviceMetadataToUserDoc(uidOverride = uid, force = isFreshLogin)
        val sessionId = getOrCreateDeviceSessionId()
        val deviceName = getCurrentDeviceName()
        val osInfo = getCurrentDeviceOsInfo()
        val now = System.currentTimeMillis()

        if (isFreshLogin || prefs.getLong("session_login_ts_$uid", 0L) == 0L) {
            prefs.edit().putLong("session_login_ts_$uid", now).apply()
        }

        if (loginDevices.value.none { it.id == sessionId }) {
            val localItem = LoginDeviceItem(
                id = sessionId,
                deviceName = "$deviceName (This Device)",
                location = osInfo,
                timeAgo = "Active now",
                isCurrentDevice = true,
                lastActiveAt = now
            )
            loginDevices.value = listOf(localItem) + loginDevices.value.filterNot { it.id == sessionId }
        }

        isRegisteringDeviceSession = true
        val payload = mapOf(
            "deviceId" to sessionId,
            "deviceName" to deviceName,
            "osInfo" to osInfo,
            "lastActiveAt" to now,
            "revokedAt" to 0L,
            "isActive" to true
        )
        db.collection("users")
            .document(uid)
            .collection("sessions")
            .document(sessionId)
            .set(payload, SetOptions.merge())
            .addOnSuccessListener {
                sawMySessionRegistered = true
                isRegisteringDeviceSession = false
            }
            .addOnFailureListener { e ->
                isRegisteringDeviceSession = false
                android.util.Log.w("YouSnapViewModel", "Failed to register device session: ${e.message}")
            }
    }

    fun startListeningToLoginSessions() {
        val uid = auth.currentUser?.uid?.trim().orEmpty()
        if (uid.isBlank() || prefs.getBoolean("pending_logout_signout", false)) return
        if (listenedSessionsUid == uid && loginSessionsListener != null) return

        stopListeningToLoginSessions()
        listenedSessionsUid = uid
        sawMySessionRegistered = false
        val mySessionId = getOrCreateDeviceSessionId()
        val localDeviceName = getCurrentDeviceName()
        val localOsInfo = getCurrentDeviceOsInfo()

        if (loginDevices.value.isEmpty()) {
            loginDevices.value = listOf(
                LoginDeviceItem(
                    id = mySessionId,
                    deviceName = "$localDeviceName (This Device)",
                    location = localOsInfo,
                    timeAgo = "Active now",
                    isCurrentDevice = true,
                    lastActiveAt = System.currentTimeMillis()
                )
            )
        }

        try {
            loginSessionsListener = db.collection("users")
                .document(uid)
                .collection("sessions")
                .addSnapshotListener(com.google.firebase.firestore.MetadataChanges.INCLUDE) { snapshot, error ->
                    if (error != null) {
                        android.util.Log.w("YouSnapViewModel", "Login sessions listener error: ${error.message}")
                        return@addSnapshotListener
                    }
                    if (snapshot == null) return@addSnapshotListener

                    val myDoc = snapshot.documents.firstOrNull { it.id == mySessionId }
                    val lastLoginTs = prefs.getLong("session_login_ts_$uid", 0L)
                    if (myDoc != null && myDoc.exists()) {
                        val isActive = myDoc.getBoolean("isActive") != false
                        val revokedAt = myDoc.getLong("revokedAt") ?: 0L
                        if (!isActive) {
                            if (!isRegisteringDeviceSession && (revokedAt == 0L || revokedAt >= lastLoginTs)) {
                                handleRemoteSessionRevoked(uid)
                                return@addSnapshotListener
                            }
                        } else {
                            sawMySessionRegistered = true
                        }
                    } else if (sawMySessionRegistered &&
                        !snapshot.metadata.isFromCache &&
                        !isRegisteringDeviceSession &&
                        !isManualLogoutInProgress &&
                        !isHandlingAccountDeletion
                    ) {
                        handleRemoteSessionRevoked(uid)
                        return@addSnapshotListener
                    }

                    val activeItems = snapshot.documents.mapNotNull { doc ->
                        val isActive = doc.getBoolean("isActive") != false
                        if (!isActive) return@mapNotNull null
                        val id = doc.getString("deviceId")?.takeIf { it.isNotBlank() } ?: doc.id
                        val isCurrent = id == mySessionId
                        val rawName = doc.getString("deviceName")?.trim().orEmpty()
                            .ifBlank { if (isCurrent) localDeviceName else "Android Phone" }
                        val osInfo = doc.getString("osInfo")?.trim().orEmpty()
                            .ifBlank { if (isCurrent) localOsInfo else "Android Mobile" }
                        val lastActiveAt = doc.getLong("lastActiveAt") ?: 0L
                        LoginDeviceItem(
                            id = id,
                            deviceName = if (isCurrent) "$rawName (This Device)" else rawName,
                            location = osInfo,
                            timeAgo = if (isCurrent) "Active now" else formatDeviceSessionTimeAgo(lastActiveAt),
                            isCurrentDevice = isCurrent,
                            lastActiveAt = lastActiveAt
                        )
                    }.toMutableList()

                    if (activeItems.none { it.isCurrentDevice }) {
                        activeItems.add(
                            0,
                            LoginDeviceItem(
                                id = mySessionId,
                                deviceName = "$localDeviceName (This Device)",
                                location = localOsInfo,
                                timeAgo = "Active now",
                                isCurrentDevice = true,
                                lastActiveAt = System.currentTimeMillis()
                            )
                        )
                    }

                    loginDevices.value = activeItems.sortedWith(
                        compareByDescending<LoginDeviceItem> { it.isCurrentDevice }
                            .thenByDescending { it.lastActiveAt }
                    )
                }
        } catch (t: Throwable) {
            android.util.Log.w("YouSnapViewModel", "Could not attach login sessions listener: ${t.message}")
        }
    }

    fun stopListeningToLoginSessions() {
        loginSessionsListener?.remove()
        loginSessionsListener = null
        listenedSessionsUid = null
        sawMySessionRegistered = false
    }

    fun refreshLoginDevices() {
        val uid = auth.currentUser?.uid ?: return
        registerCurrentDeviceSession(uidOverride = uid, isFreshLogin = false)
        startListeningToLoginSessions()
    }

    private fun handleRemoteSessionRevoked(uid: String) {
        if (isManualLogoutInProgress || isHandlingAccountDeletion || isAccountCreationInProgress || isHandlingRemoteSessionRevocation) {
            return
        }
        viewModelScope.launch(Dispatchers.Main.immediate) {
            if (isManualLogoutInProgress || isHandlingAccountDeletion || isAccountCreationInProgress || isHandlingRemoteSessionRevocation) {
                return@launch
            }
            isHandlingRemoteSessionRevocation = true
            try {
                prefs.edit().remove("session_login_ts_$uid").apply()
                performLogout(deleteOwnRemoteSession = false)
                Toast.makeText(app, "You have been logged out from another device.", Toast.LENGTH_LONG).show()
            } finally {
                isHandlingRemoteSessionRevocation = false
            }
        }
    }

    fun terminateSession(id: String, deviceName: String) {
        val mySessionId = getOrCreateDeviceSessionId()
        if (id == mySessionId) return
        val uid = auth.currentUser?.uid
        val previousDevices = loginDevices.value
        loginDevices.value = previousDevices.filter { it.id != id }

        if (uid.isNullOrBlank()) return
        val cleanName = deviceName.removeSuffix(" (This Device)").trim().ifBlank { "Android Phone" }.take(120)
        val revokePayload = mapOf(
            "deviceId" to id,
            "deviceName" to cleanName,
            "isActive" to false,
            "revokedAt" to System.currentTimeMillis()
        )
        db.collection("users")
            .document(uid)
            .collection("sessions")
            .document(id)
            .set(revokePayload, SetOptions.merge())
            .addOnSuccessListener {
                Toast.makeText(app, "Logged out $cleanName", Toast.LENGTH_SHORT).show()
            }
            .addOnFailureListener { e ->
                loginDevices.value = previousDevices
                Toast.makeText(app, "Failed to log out $cleanName: ${e.localizedMessage ?: "Try again"}", Toast.LENGTH_SHORT).show()
            }
    }

    fun recordStoryView(username: String, storyDocId: String = "", ownerUid: String = "") {
        val myUid = (auth.currentUser?.uid ?: activeUserUid()).orEmpty().trim()
        if (myUid.isBlank()) return

        val cleanDocId = storyDocId.trim()
        val cleanOwnerUid = ownerUid.trim()
        val targetStory = allStories.value.firstOrNull { candidate ->
            val cUid = candidate.userId.ifBlank { candidate.creatorUid }.trim()
            (cleanDocId.isNotBlank() && candidate.firestoreDocId == cleanDocId) ||
                (cleanOwnerUid.isNotBlank() && cUid == cleanOwnerUid) ||
                candidate.ownerUsername.equals(username, ignoreCase = true)
        } ?: currentStoryState.value

        if (targetStory != null && FeedRankingAlgorithm.isStoryExpired(targetStory)) return

        val resolvedDocId = cleanDocId.ifBlank { targetStory?.firestoreDocId.orEmpty() }.ifBlank { username.trim() }
        if (resolvedDocId.isBlank()) return

        val resolvedOwnerUsername = targetStory?.ownerUsername?.takeIf { it.isNotBlank() } ?: username.trim()
        val resolvedOwnerUid = cleanOwnerUid
            .ifBlank { targetStory?.userId?.ifBlank { targetStory.creatorUid }.orEmpty() }
            .ifBlank { storyCreatorUidByDocId[resolvedDocId].orEmpty() }
            .ifBlank { resolveUserUid(resolvedOwnerUsername) }

        if (isOwnedByCurrentUser(resolvedOwnerUsername, resolvedOwnerUid)) return

        logStoryAdViewOnce(resolvedOwnerUsername, targetStory)

        val myUser = profileState.value.username.trim()
        if (hasPersistedViewedKey("viewed_story_keys", myUid, resolvedDocId)) return
        val alreadyInViewers = targetStory?.viewerIds?.any {
            it == myUid || (myUser.isNotBlank() && it.equals(myUser, ignoreCase = true))
        } == true
        if (alreadyInViewers) {
            markPersistedViewedKey("viewed_story_keys", myUid, resolvedDocId)
            return
        }
        val sessionKey = "$myUid:$resolvedDocId"
        if (!viewedStoryDocIds.add(sessionKey)) return

        allStories.value = allStories.value.map { story ->
            val cUid = story.userId.ifBlank { story.creatorUid }.trim()
            val matches = story.firestoreDocId == resolvedDocId ||
                (resolvedOwnerUid.isNotBlank() && cUid == resolvedOwnerUid) ||
                (resolvedOwnerUid.isBlank() && story.ownerUsername.equals(resolvedOwnerUsername, ignoreCase = true))
            if (matches) {
                val updatedViewers = if (!story.viewerIds.contains(myUid)) {
                    story.viewerIds + myUid
                } else story.viewerIds
                story.copy(viewerIds = updatedViewers, viewsCount = story.viewsCount.coerceAtLeast(0) + 1)
            } else story
        }
        currentStoryState.value?.let { active ->
            val aUid = active.userId.ifBlank { active.creatorUid }.trim()
            val matches = active.firestoreDocId == resolvedDocId ||
                (resolvedOwnerUid.isNotBlank() && aUid == resolvedOwnerUid) ||
                (resolvedOwnerUid.isBlank() && active.ownerUsername.equals(resolvedOwnerUsername, ignoreCase = true))
            if (matches) {
                val updatedViewers = if (!active.viewerIds.contains(myUid)) active.viewerIds + myUid else active.viewerIds
                currentStoryState.value = active.copy(viewerIds = updatedViewers, viewsCount = active.viewsCount.coerceAtLeast(0) + 1)
            }
        }
        saveStoriesToPrefs()
        recalculateCreatorStats()

        val docRef = db.collection("stories").document(resolvedDocId)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val txResult = awaitTask(
                    db.runTransaction { tx ->
                        val snap = tx.get(docRef)
                        if (!snap.exists()) return@runTransaction Triple(false, -1L, emptyList<String>())
                        val docOwnerUid = snap.getString("userId")?.takeIf { it.isNotBlank() }
                            ?: snap.getString("creatorUid")?.takeIf { it.isNotBlank() }
                            ?: ""
                        val docOwnerUname = snap.getString("ownerUsername")?.ifBlank { null }
                            ?: snap.getString("username").orEmpty()
                        val serverCount = (snap.getLong("viewsCount") ?: 0L).coerceAtLeast(0L)
                        val existingViewers = (snap.get("viewerIds") as? List<*>)?.mapNotNull { it?.toString()?.trim() }.orEmpty()
                        if (docOwnerUid == myUid || (docOwnerUid.isBlank() && isOwnedByCurrentUser(docOwnerUname, docOwnerUid))) {
                            return@runTransaction Triple(false, serverCount, existingViewers)
                        }
                        val expiresAtMs = FeedRankingAlgorithm.extractStoryExpiryMillis(snap)
                        if (expiresAtMs > 0L && System.currentTimeMillis() >= expiresAtMs) {
                            return@runTransaction Triple(false, serverCount, existingViewers)
                        }
                        if (myUid in existingViewers || (myUser.isNotBlank() && existingViewers.any { it.equals(myUser, ignoreCase = true) })) {
                            return@runTransaction Triple(false, serverCount, existingViewers)
                        }
                        val nextCount = serverCount + 1L
                        val nextViewers = (existingViewers + myUid).distinct()
                        tx.update(
                            docRef,
                            mapOf(
                                "viewerIds" to FieldValue.arrayUnion(myUid),
                                "viewsCount" to nextCount
                            )
                        )
                        Triple(true, nextCount, nextViewers)
                    }
                )
                val authoritativeCount = txResult.second
                if (authoritativeCount >= 0L) {
                    markPersistedViewedKey("viewed_story_keys", myUid, resolvedDocId)
                    withContext(Dispatchers.Main) {
                        val finalViews = authoritativeCount.toInt().coerceAtLeast(0)
                        val finalViewers = txResult.third
                        allStories.value = allStories.value.map { story ->
                            if (story.firestoreDocId == resolvedDocId) {
                                story.copy(viewsCount = finalViews, viewerIds = finalViewers)
                            } else story
                        }
                        currentStoryState.value?.let { active ->
                            if (active.firestoreDocId == resolvedDocId) {
                                currentStoryState.value = active.copy(viewsCount = finalViews, viewerIds = finalViewers)
                            }
                        }
                        saveStoriesToPrefs()
                        recalculateCreatorStats()
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("YouSnapViewModel", "recordStoryView notice: ${e.message}")
                viewedStoryDocIds.remove(sessionKey)
            }
        }
    }

    fun stopListeningToStory() {
        storyListenerRegistration?.remove()
        storyListenerRegistration = null
        currentStoryState.value = null
    }
    
    fun getViewerProfilesForStory(story: StoryModel?): List<ViewerProfile> {
        if (story == null) return emptyList()
        val missingUids = mutableListOf<String>()
        val list = story.viewerIds.distinct().map { entry ->
            val matched = userProfileByUidMap[entry] ?: resolveMatchedUser(entry, entry)
            if (matched == null && !entry.contains(" ") && entry.length >= 20) {
                missingUids.add(entry)
            }
            val uname = matched?.username?.takeIf { it.isNotBlank() && it != "user" } ?: entry
            val displayName = matched?.name?.takeIf { it.isNotBlank() } ?: uname
            val avatar = matched?.profilePic.orEmpty()
            val mappedUid = userUidByUsername[uname.trim().lowercase()] ?: entry
            val hasLiked = story.likes.any {
                it == entry || it == mappedUid || it.equals(uname, ignoreCase = true)
            }
            ViewerProfile(
                username = uname,
                name = displayName,
                initials = displayName.ifBlank { uname }.take(2).uppercase(),
                avatar = avatar,
                hasLiked = hasLiked
            )
        }
        if (missingUids.isNotEmpty()) {
            ensureUsersLoadedForUids(missingUids)
        }
        return list
    }

    fun reportStory(
        storyOwner: String,
        reason: String,
        details: String,
        storyDocId: String = "",
        ownerUid: String = ""
    ) {
        val matchedStory = allStories.value.firstOrNull {
            (storyDocId.isNotBlank() && it.firestoreDocId == storyDocId) ||
                (ownerUid.isNotBlank() && (it.userId == ownerUid || it.creatorUid == ownerUid)) ||
                it.ownerUsername.equals(storyOwner, ignoreCase = true)
        }
        val resolvedDocId = storyDocId.ifBlank { matchedStory?.firestoreDocId.orEmpty() }
            .ifBlank { storyOwner }
        val knownUid = ownerUid.trim()
            .ifBlank { matchedStory?.userId?.ifBlank { matchedStory.creatorUid }.orEmpty() }
            .ifBlank { storyCreatorUidByDocId[resolvedDocId].orEmpty() }
            .ifBlank { storyCreatorUidByOwner[storyOwner.trim().lowercase()].orEmpty() }

        submitViolationReport(
            reportedCollection = "stories",
            reportedMediaId = resolvedDocId,
            reportedUsername = storyOwner,
            knownReportedUserId = knownUid,
            reason = reason,
            details = details
        )
    }

    fun triggerStoryLikeNotification(username: String) {}

    private fun extractMonetizationDocTimestampMs(doc: DocumentSnapshot): Long {
        val created = doc.getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.toDate()?.time ?: 0L
        val updated = doc.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)?.toDate()?.time ?: 0L
        val submitted = doc.getLong("submittedAt") ?: 0L
        val ts = doc.getLong("timestamp") ?: 0L
        return maxOf(created, updated, submitted, ts)
    }

    private fun resolveMonetizationStatusFromDocs(
        userDoc: DocumentSnapshot?,
        requestDocs: List<DocumentSnapshot>
    ): String {
        val userStatusRaw = userDoc?.getString("monetizationStatus")
        val userStatus = if (userStatusRaw != null) {
            normalizeMonetizationStatus(userStatusRaw)
        } else {
            normalizeMonetizationStatus(_profileState.value.monetizationStatus)
        }
        val userIsMonetized = userDoc?.getBoolean("isMonetized") == true
        val userRejectedFlag = userDoc?.getBoolean("monetizationRejected") == true
        val userSubmittedAtMs = userDoc?.getLong("monetizationSubmittedAt") ?: 0L

        val latestReqDoc = requestDocs.maxByOrNull { extractMonetizationDocTimestampMs(it) }
        val reqStatus = latestReqDoc?.getString("status")?.takeIf { it.isNotBlank() }?.let {
            normalizeMonetizationStatus(it)
        }
        val reqTimestampMs = latestReqDoc?.let { extractMonetizationDocTimestampMs(it) } ?: 0L

        // If user just re-applied at T2 > old doc timestamp T1 while the new request doc is still arriving,
        // avoid letting the stale older request doc briefly override the fresh "Pending" re-application.
        val isStaleRequestBeforeReapply = latestReqDoc != null &&
            userStatus == "Pending" &&
            !userRejectedFlag &&
            !userIsMonetized &&
            userSubmittedAtMs > 0L &&
            reqTimestampMs > 0L &&
            userSubmittedAtMs > reqTimestampMs

        return when {
            userIsMonetized || userStatus == "Approved" -> "Approved"
            !isStaleRequestBeforeReapply && reqStatus == "Approved" && userStatus != "Rejected" && !userRejectedFlag -> "Approved"
            userRejectedFlag || userStatus == "Rejected" -> "Rejected"
            !isStaleRequestBeforeReapply && reqStatus == "Rejected" -> "Rejected"
            userStatus == "Pending" || reqStatus == "Pending" -> "Pending"
            else -> userStatus
        }
    }

    private fun publishResolvedMonetizationState(uid: String) {
        val userDoc = latestMonetizationUserDoc
        val resolvedStatus = resolveMonetizationStatusFromDocs(userDoc, latestMonetizationRequestDocs)
        monetizationStatus.value = resolvedStatus

        val updatedFollowers = if (userDoc != null && userDoc.exists()) {
            (userDoc.getLong("followersCount") ?: _profileState.value.followersCount.toLong()).toInt()
        } else {
            _profileState.value.followersCount
        }
        val updatedFollowing = if (userDoc != null && userDoc.exists()) {
            (userDoc.getLong("followingCount") ?: _profileState.value.followingCount.toLong()).toInt()
        } else {
            _profileState.value.followingCount
        }
        val updatedProfile = _profileState.value.copy(
            followersCount = updatedFollowers,
            followingCount = updatedFollowing,
            monetizationStatus = resolvedStatus
        )
        _profileState.value = updatedProfile
        myFollowersCount.value = updatedFollowers
        myFollowingCount.value = updatedFollowing
        saveProfileToPrefs(updatedProfile, uid)
    }

    fun stopListeningToMonetizationStatus() {
        monetizationStatusListener?.remove()
        monetizationStatusListener = null
        monetizationRequestsListener?.remove()
        monetizationRequestsListener = null
        listenedMonetizationUid = null
        latestMonetizationUserDoc = null
        latestMonetizationRequestDocs = emptyList()
    }

    fun startListeningToMonetizationStatus() {
        val uid = (auth.currentUser?.uid ?: activeUserUid())?.trim().orEmpty()
        if (uid.isBlank()) return
        if (listenedMonetizationUid == uid &&
            monetizationStatusListener != null &&
            monetizationRequestsListener != null
        ) return

        stopListeningToMonetizationStatus()
        listenedMonetizationUid = uid
        try {
            monetizationStatusListener = db.collection("users")
                .document(uid)
                .addSnapshotListener { doc, error ->
                    if (error != null) {
                        android.util.Log.w("YouSnapViewModel", "Monetization user listener error: ${error.message}")
                        return@addSnapshotListener
                    }
                    if (doc != null && doc.exists()) {
                        latestMonetizationUserDoc = doc
                        publishResolvedMonetizationState(uid)
                    }
                }

            monetizationRequestsListener = db.collection("monetization_requests")
                .whereEqualTo("userId", uid)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        android.util.Log.w("YouSnapViewModel", "Monetization requests listener error: ${error.message}")
                        return@addSnapshotListener
                    }
                    if (snapshot != null) {
                        latestMonetizationRequestDocs = snapshot.documents
                        publishResolvedMonetizationState(uid)
                    }
                }
        } catch (t: Throwable) {
            android.util.Log.w("YouSnapViewModel", "Could not attach monetization listeners: ${t.message}")
        }
    }

    fun syncUnappliedMonetizationStatus(isRealEligible: Boolean) {
        val uid = (auth.currentUser?.uid ?: activeUserUid())?.trim().orEmpty()
        if (uid.isBlank()) return
        val currentNormalized = normalizeMonetizationStatus(monetizationStatus.value)
        if (currentNormalized == "Pending" || currentNormalized == "Approved" || currentNormalized == "Rejected") {
            return
        }
        val cachedDoc = latestMonetizationUserDoc
        if (cachedDoc != null && (cachedDoc.getBoolean("isMonetized") == true || cachedDoc.getBoolean("monetizationRejected") == true)) {
            publishResolvedMonetizationState(uid)
            return
        }
        val hasExistingDecisionInRequests = latestMonetizationRequestDocs.any { reqDoc ->
            val st = normalizeMonetizationStatus(reqDoc.getString("status"))
            st == "Pending" || st == "Approved" || st == "Rejected"
        }
        if (hasExistingDecisionInRequests) {
            publishResolvedMonetizationState(uid)
            return
        }

        val targetStatus = if (isRealEligible) "Not Applied" else "Not Eligible"
        if (currentNormalized != targetStatus) {
            monetizationStatus.value = targetStatus
            val updated = _profileState.value.copy(monetizationStatus = targetStatus)
            _profileState.value = updated
            saveProfileToPrefs(updated, uid)
        }
        db.collection("users").document(uid).get().addOnSuccessListener { doc ->
            if (!doc.exists()) return@addOnSuccessListener
            val remoteRaw = doc.getString("monetizationStatus")?.trim().orEmpty()
            val alreadyApplied = doc.getBoolean("monetizationApplied") == true
            val isMonetized = doc.getBoolean("isMonetized") == true
            val isRejected = doc.getBoolean("monetizationRejected") == true
            val isAlreadyDecided = isMonetized ||
                isRejected ||
                remoteRaw.equals("Pending", ignoreCase = true) ||
                remoteRaw.equals("Approved", ignoreCase = true) ||
                remoteRaw.equals("Rejected", ignoreCase = true)
            if (!alreadyApplied && !isAlreadyDecided && remoteRaw != targetStatus && latestMonetizationRequestDocs.isEmpty()) {
                db.collection("users").document(uid).set(
                    mapOf("monetizationStatus" to targetStatus),
                    SetOptions.merge()
                )
            }
        }
    }

    fun submitMonetizationApplication(
        fullName: String = "",
        age: String = "",
        fatherName: String = "",
        villageAddress: String = "",
        payoutMethod: String = "",
        upiId: String = "",
        bankName: String = "",
        accountHolderName: String = "",
        accountNumber: String = "",
        ifscCode: String = "",
        name: String = "",
        email: String = "",
        country: String = ""
    ) {
        val uid = (auth.currentUser?.uid ?: activeUserUid())?.trim().orEmpty()
        if (uid.isBlank()) return
        val currentStatus = normalizeMonetizationStatus(monetizationStatus.value)
        if (currentStatus == "Pending" || currentStatus == "Approved") return

        val submittedAtMs = System.currentTimeMillis()
        val currentProfile = _profileState.value
        val totalFollowers = maxOf(myFollowersCount.value, currentProfile.followersCount).coerceAtLeast(0)
        val totalViews = maxOf(videoViewsCount.value, currentProfile.videoViewsCount).coerceAtLeast(0)

        monetizationStatus.value = "Pending"
        val updatedProfile = currentProfile.copy(monetizationStatus = "Pending")
        _profileState.value = updatedProfile
        saveProfileToPrefs(updatedProfile, uid)

        val requestData = hashMapOf<String, Any>(
            "userId" to uid,
            "creatorName" to currentProfile.name,
            "creatorUsername" to currentProfile.username,
            "creatorAvatar" to resolveCurrentUserRemotePhotoUrl(),
            "followersCount" to totalFollowers,
            "totalViews" to totalViews,
            "earnings" to 0,
            "status" to "Pending",
            "fullName" to fullName.ifEmpty { name },
            "age" to age,
            "fatherName" to fatherName,
            "villageAddress" to villageAddress,
            "payoutMethod" to payoutMethod,
            "upiId" to upiId,
            "bankName" to bankName,
            "accountHolderName" to accountHolderName,
            "accountNumber" to accountNumber,
            "ifscCode" to ifscCode,
            "email" to email.ifBlank { currentProfile.email },
            "country" to country,
            "submittedAt" to submittedAtMs,
            "createdAt" to FieldValue.serverTimestamp()
        )
        db.collection("monetization_requests").add(requestData)

        db.collection("users").document(uid).set(
            mapOf(
                "monetizationStatus" to "Pending",
                "monetizationApplied" to true,
                "monetizationRejected" to false,
                "isMonetized" to false,
                "monetizationSubmittedAt" to submittedAtMs
            ),
            SetOptions.merge()
        )
    }

    fun updateMonetizationStatus(status: String) {
        val normalized = normalizeMonetizationStatus(status)
        monetizationStatus.value = normalized
        val updated = _profileState.value.copy(monetizationStatus = normalized)
        _profileState.value = updated
        val uid = activeUserUid()
        saveProfileToPrefs(updated, uid)
        if (!uid.isNullOrBlank()) {
            db.collection("users").document(uid).set(
                mapOf("monetizationStatus" to normalized),
                SetOptions.merge()
            )
        }
    }

    fun stopListeningToAccountStatus() {
        accountStatusListener?.remove()
        accountStatusListener = null
        listenedAccountUid = null
        accountDeletionPollingJob?.cancel()
        accountDeletionPollingJob = null
    }

    private fun handleRemoteAccountDeleted(uid: String?, message: String = "Your account has been deleted.") {
        if (isAccountCreationInProgress || isHandlingAccountDeletion) return
        viewModelScope.launch(Dispatchers.Main.immediate) {
            if (isAccountCreationInProgress || isHandlingAccountDeletion) return@launch
            isHandlingAccountDeletion = true
            try {
                val targetUid = uid?.takeIf { it.isNotBlank() }
                    ?: auth.currentUser?.uid
                    ?: prefs.getString("active_user_uid", null)
                    ?: ""
                val targetEmail = _profileState.value.email
                    .ifBlank { auth.currentUser?.email ?: prefs.getString("active_user_email", "").orEmpty() }
                    .trim()
                    .lowercase()
                val targetUsername = _profileState.value.username.trim()

                val editor = prefs.edit()
                    .remove("active_user_email")
                    .remove("active_user_uid")
                if (targetUid.isNotBlank()) {
                    val sanitizedUid = targetUid.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                    editor.remove(uidPrefsKey(targetUid))
                    editor.remove("last_account_status_$targetUid")
                    editor.remove("appeal_submitted_$targetUid")
                    editor.remove("profile_visits_$sanitizedUid")
                }
                if (targetEmail.isNotBlank()) {
                    editor.remove(emailPrefsKey(targetEmail))
                }
                editor.apply()
                if (targetEmail.isNotBlank()) {
                    removeRegisteredGoogleEmail(targetEmail)
                }

                if (targetUid.isNotBlank() || targetUsername.isNotBlank() || targetEmail.isNotBlank()) {
                    allUsers.value = allUsers.value.filterNot { user ->
                        (targetEmail.isNotBlank() && user.email.equals(targetEmail, ignoreCase = true)) ||
                            (targetUsername.isNotBlank() && user.username.equals(targetUsername, ignoreCase = true))
                    }
                    if (targetUid.isNotBlank()) {
                        personalPhotosState.value = personalPhotosState.value.filterNot { it.creatorUid == targetUid }
                        _reelsState.value = _reelsState.value.filterNot { it.creatorUid == targetUid }
                        cachedRemoteReels = cachedRemoteReels.filterNot { it.creatorUid == targetUid }
                        cachedRemoteVideos = cachedRemoteVideos.filterNot { it.creatorUid == targetUid }
                        allStories.value = allStories.value.filterNot { story ->
                            (targetUsername.isNotBlank() && story.ownerUsername.equals(targetUsername, ignoreCase = true)) ||
                                storyCreatorUidByDocId[story.firestoreDocId] == targetUid
                        }
                        savePersonalPhotosToPrefs()
                        saveReelsToPrefs()
                        saveStoriesToPrefs()
                    }
                }

                logout()
                Toast.makeText(app, message, Toast.LENGTH_LONG).show()
            } finally {
                isHandlingAccountDeletion = false
            }
        }
    }

    fun verifyCurrentAccountWithServer() {
        if (isAccountCreationInProgress || isHandlingAccountDeletion || isManualLogoutInProgress || isPasswordResetInProgress) return
        val screen = _currentScreen.value
        if (screen is Screen.Login || screen is Screen.ForgotPassword) return
        if (!isVerifyingAccountWithServer.compareAndSet(false, true)) return

        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (isAccountCreationInProgress || isHandlingAccountDeletion || isManualLogoutInProgress || isPasswordResetInProgress) return@launch
                val user = auth.currentUser
                if (user == null) {
                    val staleUid = prefs.getString("active_user_uid", null)
                    val staleEmail = prefs.getString("active_user_email", null)
                    if (!staleUid.isNullOrBlank() || !staleEmail.isNullOrBlank()) {
                        handleRemoteAccountDeleted(staleUid, "Your account has been deleted.")
                    }
                    return@launch
                }

                val uid = user.uid

                // 1. Verify against Firebase Authentication server (catches deletions in Firebase Auth Console)
                try {
                    withTimeoutOrNull(10_000L) {
                        awaitTask(user.reload())
                    }
                } catch (e: com.google.firebase.auth.FirebaseAuthInvalidUserException) {
                    android.util.Log.w("YouSnapViewModel", "Firebase Auth account deleted/disabled (${e.errorCode}): ${e.message}")
                    handleRemoteAccountDeleted(uid, "Your account has been deleted.")
                    return@launch
                } catch (e: Exception) {
                    val msg = e.message.orEmpty()
                    if (msg.contains("ERROR_USER_NOT_FOUND", ignoreCase = true) ||
                        msg.contains("USER_NOT_FOUND", ignoreCase = true) ||
                        msg.contains("no user record", ignoreCase = true) ||
                        msg.contains("USER_DISABLED", ignoreCase = true) ||
                        msg.contains("has been disabled", ignoreCase = true)
                    ) {
                        android.util.Log.w("YouSnapViewModel", "Firebase Auth user missing on server: $msg")
                        handleRemoteAccountDeleted(uid, "Your account has been deleted.")
                        return@launch
                    }
                }

                if (auth.currentUser == null) {
                    handleRemoteAccountDeleted(uid, "Your account has been deleted.")
                    return@launch
                }

                // 2. Verify against Cloud Firestore server (catches deletions from Admin Panel / Firestore)
                try {
                    val serverDoc = withTimeoutOrNull(8_000L) {
                        awaitTask(db.collection("users").document(uid).get(Source.SERVER))
                    }
                    if (serverDoc != null && !isAccountCreationInProgress) {
                        val docStatus = serverDoc.getString("status")?.trim().orEmpty()
                        val isDeletedFlag = serverDoc.getBoolean("isDeleted") == true ||
                            serverDoc.getBoolean("deleted") == true ||
                            docStatus.equals("Deleted", ignoreCase = true)
                        if (!serverDoc.exists() || isDeletedFlag) {
                            android.util.Log.w("YouSnapViewModel", "Firestore users/$uid missing or marked deleted")
                            handleRemoteAccountDeleted(uid, "Your account has been deleted.")
                            return@launch
                        }
                    }

                    // 3. Verify this device's login session was not remotely logged out while backgrounded
                    val mySessionId = getOrCreateDeviceSessionId()
                    val sessionDoc = withTimeoutOrNull(6_000L) {
                        awaitTask(
                            db.collection("users")
                                .document(uid)
                                .collection("sessions")
                                .document(mySessionId)
                                .get(Source.SERVER)
                        )
                    }
                    if (sessionDoc != null && sessionDoc.exists()) {
                        val isActive = sessionDoc.getBoolean("isActive") != false
                        val revokedAt = sessionDoc.getLong("revokedAt") ?: 0L
                        val lastLoginTs = prefs.getLong("session_login_ts_$uid", 0L)
                        if (!isActive && !isRegisteringDeviceSession && (revokedAt == 0L || revokedAt >= lastLoginTs)) {
                            handleRemoteSessionRevoked(uid)
                            return@launch
                        }
                    }

                    if (serverDoc != null && serverDoc.exists()) {
                        syncDeviceMetadataToUserDoc(uidOverride = uid, force = true)
                    }
                } catch (e: com.google.firebase.firestore.FirebaseFirestoreException) {
                    if (e.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED) {
                        try {
                            withTimeoutOrNull(6_000L) {
                                awaitTask(user.getIdToken(true))
                            }
                        } catch (_: com.google.firebase.auth.FirebaseAuthInvalidUserException) {
                            handleRemoteAccountDeleted(uid, "Your account session is no longer valid.")
                            return@launch
                        } catch (_: Throwable) {}
                        if (auth.currentUser == null) {
                            handleRemoteAccountDeleted(uid, "Your account session is no longer valid.")
                            return@launch
                        }
                    }
                } catch (_: Exception) {}
            } finally {
                isVerifyingAccountWithServer.set(false)
            }
        }
    }

    fun startListeningToAccountStatus() {
        val uid = activeUserUid()?.trim().orEmpty()
        if (uid.isBlank()) return
        if (listenedAccountUid == uid && accountStatusListener != null) return

        stopListeningToAccountStatus()
        listenedAccountUid = uid
        var sawExistingDocForUid = false
        try {
            accountStatusListener = db.collection("users")
                .document(uid)
                .addSnapshotListener(com.google.firebase.firestore.MetadataChanges.INCLUDE) { doc, error ->
                    if (error != null) {
                        android.util.Log.w("YouSnapViewModel", "Account status listener error: ${error.message}")
                        if (error.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED) {
                            verifyCurrentAccountWithServer()
                        }
                        return@addSnapshotListener
                    }
                    if (doc == null || !doc.exists()) {
                        val confirmedDeletedFromServer = doc != null && !doc.metadata.isFromCache
                        if ((sawExistingDocForUid || confirmedDeletedFromServer) && !isAccountCreationInProgress) {
                            android.util.Log.w("YouSnapViewModel", "users/$uid deleted in Firestore; logging out to Login")
                            handleRemoteAccountDeleted(uid, "Your account has been deleted.")
                        }
                        return@addSnapshotListener
                    }

                    sawExistingDocForUid = true
                    val status = doc.getString("status")?.trim().orEmpty()
                    val isDeletedFlag = doc.getBoolean("isDeleted") == true ||
                        doc.getBoolean("deleted") == true ||
                        status.equals("Deleted", ignoreCase = true)
                    if (isDeletedFlag) {
                        android.util.Log.w("YouSnapViewModel", "users/$uid marked deleted; logging out to Login")
                        handleRemoteAccountDeleted(uid, "Your account has been deleted.")
                        return@addSnapshotListener
                    }

                    val isSuspendedFlag = doc.getBoolean("isSuspended") == true
                    val isBannedFlag = doc.getBoolean("isBanned") == true
                    val isRestrictedFlag = doc.getBoolean("isRestricted") == true

                    val isStatusBanned = status.equals("Banned", ignoreCase = true)
                    val isStatusSuspended = status.equals("Suspended", ignoreCase = true)
                    val isStatusActive = status.equals("Active", ignoreCase = true)
                    val hasExplicitRestrictedFalse = doc.contains("isRestricted") && doc.getBoolean("isRestricted") == false

                    val lastKnownStatus = prefs.getString("last_account_status_$uid", "").orEmpty()
                    val statusRestoredToActive = isStatusActive && hasExplicitRestrictedFalse &&
                        (lastKnownStatus.equals("Suspended", ignoreCase = true) ||
                            lastKnownStatus.equals("Banned", ignoreCase = true))

                    val shouldLock = when {
                        isStatusBanned || isStatusSuspended || isRestrictedFlag -> true
                        statusRestoredToActive -> false
                        isBannedFlag || isSuspendedFlag -> true
                        else -> false
                    }

                    if (status.isNotBlank()) {
                        prefs.edit().putString("last_account_status_$uid", status).apply()
                    }

                    if (shouldLock) {
                        val restrictionType = if (isStatusBanned || isBannedFlag) "Banned" else "Suspended"
                        val reason = listOfNotNull(
                            doc.getString("suspendReason"),
                            doc.getString("restrictionReason"),
                            doc.getString("banReason")
                        ).firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                        val alreadySubmitted = _accountRestrictionState.value.appealSubmitted ||
                            prefs.getBoolean("appeal_submitted_$uid", false)

                        _accountRestrictionState.value = _accountRestrictionState.value.copy(
                            isLocked = true,
                            restrictionType = restrictionType,
                            reason = reason,
                            appealSubmitted = alreadySubmitted
                        )
                    } else {
                        if (prefs.contains("appeal_submitted_$uid")) {
                            prefs.edit().remove("appeal_submitted_$uid").apply()
                        }
                        _accountRestrictionState.value = AccountRestrictionState(isLocked = false)
                    }
                }
        } catch (t: Throwable) {
            android.util.Log.w("YouSnapViewModel", "Could not attach account status listener: ${t.message}")
        }

        // Immediately verify against Firebase Auth & Firestore server, and keep polling periodically
        // so Firebase Auth Console deletions (which don't always emit Firestore snapshots) are caught fast.
        verifyCurrentAccountWithServer()
        accountDeletionPollingJob = viewModelScope.launch {
            while (true) {
                delay(20_000L)
                if (activeUserUid().isNullOrBlank()) break
                verifyCurrentAccountWithServer()
            }
        }
    }

    fun submitAccountAppeal(message: String) {
        val cleanMessage = message.trim()
        if (cleanMessage.isEmpty()) {
            _accountRestrictionState.value = _accountRestrictionState.value.copy(
                appealError = "Please explain why your account should be restored."
            )
            return
        }
        val uid = activeUserUid()?.trim().orEmpty()
        if (uid.isBlank()) {
            _accountRestrictionState.value = _accountRestrictionState.value.copy(
                appealError = "Unable to identify your account. Please sign out and log in again."
            )
            return
        }
        if (_accountRestrictionState.value.isSubmittingAppeal) return

        _accountRestrictionState.value = _accountRestrictionState.value.copy(
            isSubmittingAppeal = true,
            appealError = null
        )

        val profile = _profileState.value
        val email = profile.email.ifBlank { auth.currentUser?.email.orEmpty() }
        val ticketData = hashMapOf(
            "userId" to uid,
            "creatorName" to profile.name,
            "creatorUsername" to profile.username,
            "creatorAvatar" to resolveCurrentUserRemotePhotoUrl(),
            "email" to email,
            "category" to "Suspension Appeal",
            "subject" to "Account Restore Request",
            "message" to cleanMessage,
            "status" to "Open",
            "createdAt" to FieldValue.serverTimestamp()
        )

        db.collection("support_tickets")
            .add(ticketData)
            .addOnSuccessListener {
                prefs.edit().putBoolean("appeal_submitted_$uid", true).apply()
                _accountRestrictionState.value = _accountRestrictionState.value.copy(
                    isSubmittingAppeal = false,
                    appealSubmitted = true,
                    appealError = null
                )
            }
            .addOnFailureListener { e ->
                _accountRestrictionState.value = _accountRestrictionState.value.copy(
                    isSubmittingAppeal = false,
                    appealError = e.localizedMessage ?: "Failed to submit appeal. Please try again."
                )
            }
    }

    fun submitSupportTicket(
        subject: String,
        description: String,
        onResult: (Boolean, String?) -> Unit = { _, _ -> }
    ) {
        val currentFirebaseUser = auth.currentUser
        val uid = currentFirebaseUser?.uid ?: activeUserUid().orEmpty()
        if (uid.isBlank() || currentFirebaseUser == null) {
            onResult(false, "Please sign in with your account before submitting a support ticket.")
            return
        }
        val cleanDescription = description.trim()
        if (cleanDescription.isEmpty()) {
            onResult(false, "Please describe the problem first.")
            return
        }
        val cleanCategory = subject.trim().ifBlank { "General Support" }
        val profile = _profileState.value
        val email = profile.email.ifBlank { currentFirebaseUser.email.orEmpty() }
        val creatorName = profile.name.ifBlank { currentFirebaseUser.displayName.orEmpty() }
        val creatorUsername = profile.username
        val creatorAvatar = resolveCurrentUserRemotePhotoUrl()

        val ticketData = hashMapOf<String, Any>(
            "userId" to uid,
            "reporterUserId" to uid,
            "creatorName" to creatorName,
            "name" to creatorName,
            "creatorUsername" to creatorUsername,
            "username" to creatorUsername,
            "creatorAvatar" to creatorAvatar,
            "email" to email,
            "category" to cleanCategory,
            "subject" to cleanCategory,
            "message" to cleanDescription,
            "description" to cleanDescription,
            "details" to cleanDescription,
            "source" to "support_about",
            "status" to "Open",
            "timestamp" to System.currentTimeMillis(),
            "createdAt" to FieldValue.serverTimestamp()
        )

        db.collection("support_tickets")
            .add(ticketData)
            .addOnSuccessListener {
                onResult(true, null)
            }
            .addOnFailureListener { e ->
                android.util.Log.e("YouSnapViewModel", "Error submitting support ticket: ${e.message}", e)
                onResult(false, e.localizedMessage ?: "Failed to submit ticket. Please try again.")
            }
    }

    fun resetFeedAlgorithm() {}

    fun togglePrivateAccount() {
        val newVal = !settingsState.value.isPrivateAccount
        togglePrivateAccount(newVal)
    }

    fun togglePrivateAccount(isPrivate: Boolean) {
        val uid = auth.currentUser?.uid ?: return
        db.collection("users").document(uid).update("isPrivateAccount", isPrivate)
        _settingsState.value = _settingsState.value.copy(isPrivateAccount = isPrivate)
    }
    
    fun toggleUserPrivacy(isPrivate: Boolean) { togglePrivateAccount(isPrivate) }

    private suspend fun isUsernameTakenByAnotherUser(cleanUsername: String, currentUid: String): Boolean = withContext(Dispatchers.IO) {
        val clean = cleanUsername.trim().removePrefix("@").trim()
        val lower = clean.lowercase()
        if (lower.isBlank()) return@withContext false

        if (userProfileByUidMap.entries.any { (uid, profile) ->
                uid != currentUid && profile.username.trim().removePrefix("@").equals(clean, ignoreCase = true)
            }
        ) {
            return@withContext true
        }

        coroutineScope {
            val usernameDocDeferred = async {
                try {
                    val mapSnap = withTimeoutOrNull(3_500L) {
                        awaitTask(db.collection("usernames").document(lower).get(Source.SERVER))
                    } ?: withTimeoutOrNull(2_000L) {
                        awaitTask(db.collection("usernames").document(lower).get())
                    }
                    if (mapSnap != null && mapSnap.exists()) {
                        val ownerUid = mapSnap.getString("uid")?.trim().orEmpty()
                        ownerUid.isNotBlank() && ownerUid != currentUid
                    } else {
                        false
                    }
                } catch (_: Exception) {
                    false
                }
            }

            val queries = listOf(
                db.collection("users").whereEqualTo("usernameLower", lower).limit(5),
                db.collection("users").whereEqualTo("username", clean).limit(5),
                db.collection("users").whereEqualTo("username", lower).limit(5)
            ).distinct()

            val queryDeferreds = queries.map { q ->
                async {
                    try {
                        val snap = withTimeoutOrNull(3_500L) { awaitTask(q.get(Source.SERVER)) }
                            ?: withTimeoutOrNull(2_000L) { awaitTask(q.get()) }
                        snap?.documents?.any { doc ->
                            val status = doc.getString("status")?.trim().orEmpty()
                            val isDeleted = doc.getBoolean("isDeleted") == true ||
                                doc.getBoolean("deleted") == true ||
                                status.equals("Deleted", ignoreCase = true)
                            !isDeleted && doc.id != currentUid
                        } == true
                    } catch (_: Exception) {
                        false
                    }
                }
            }

            usernameDocDeferred.await() || queryDeferreds.awaitAll().any { it }
        }
    }

    private suspend fun claimUsernameIndex(
        uid: String,
        username: String,
        email: String,
        oldUsername: String = ""
    ) {
        val clean = username.trim().removePrefix("@").trim()
        val lower = clean.lowercase().take(64)
        if (uid.isBlank() || lower.isBlank()) return
        try {
            val data = mapOf(
                "uid" to uid,
                "username" to clean,
                "usernameLower" to lower,
                "email" to email.trim().lowercase(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            awaitTask(db.collection("usernames").document(lower).set(data, SetOptions.merge()))
            val oldLower = oldUsername.trim().removePrefix("@").lowercase().take(64)
            if (oldLower.isNotBlank() && oldLower != lower) {
                val oldDoc = try {
                    withTimeoutOrNull(3000L) { awaitTask(db.collection("usernames").document(oldLower).get()) }
                } catch (_: Exception) { null }
                if (oldDoc != null && oldDoc.exists() && oldDoc.getString("uid") == uid) {
                    try { awaitTask(oldDoc.reference.delete()) } catch (_: Exception) {}
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("YouSnapViewModel", "claimUsernameIndex notice: ${e.message}")
        }
    }

    private suspend fun resolveAvailableUsername(baseRaw: String, currentUid: String): String {
        val base = baseRaw.trim().removePrefix("@")
            .lowercase()
            .replace(Regex("[^a-z0-9_.]"), "")
            .ifEmpty { "user" }
            .take(40)
        if (!isUsernameTakenByAnotherUser(base, currentUid)) {
            return base
        }
        for (i in 1..20) {
            val candidate = "${base}$i"
            if (!isUsernameTakenByAnotherUser(candidate, currentUid)) {
                return candidate
            }
        }
        val uidSuffix = currentUid.replace(Regex("[^a-zA-Z0-9]"), "").lowercase().take(5).ifBlank { "1" }
        return "${base}_${uidSuffix}"
    }

    private fun propagateProfileUpdatesToContent(
        uid: String,
        cleanName: String,
        cleanUsername: String,
        remotePhotoUrl: String
    ) {
        if (uid.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val mediaUpdates = mapOf(
                "name" to cleanName,
                "username" to cleanUsername,
                "creatorAvatar" to remotePhotoUrl,
                "photoURL" to remotePhotoUrl
            )
            val storyUpdates = mapOf(
                "name" to cleanName,
                "ownerName" to cleanName,
                "username" to cleanUsername,
                "ownerUsername" to cleanUsername,
                "ownerAvatar" to remotePhotoUrl,
                "creatorAvatar" to remotePhotoUrl,
                "photoURL" to remotePhotoUrl
            )
            val commentUpdates = mapOf(
                "username" to cleanUsername,
                "userName" to cleanName,
                "userAvatar" to remotePhotoUrl
            )

            suspend fun updateDocsInCollection(collection: String, uidFields: List<String>, payload: Map<String, Any>) {
                val refs = linkedMapOf<String, DocumentReference>()
                for (field in uidFields) {
                    try {
                        val snap = awaitTask(db.collection(collection).whereEqualTo(field, uid).get())
                        snap.documents.forEach { refs[it.reference.path] = it.reference }
                    } catch (_: Exception) {}
                }
                refs.values.forEach { ref ->
                    try { awaitTask(ref.update(payload)) } catch (_: Exception) {}
                }
            }

            updateDocsInCollection("posts", listOf("userId", "creatorUid"), mediaUpdates)
            updateDocsInCollection("reels", listOf("userId", "creatorUid"), mediaUpdates)
            updateDocsInCollection("videos", listOf("userId", "creatorUid"), mediaUpdates)
            updateDocsInCollection("stories", listOf("userId", "creatorUid"), storyUpdates)
            updateDocsInCollection("comments", listOf("userUid"), commentUpdates)
            updateDocsInCollection("reels_comments", listOf("userUid"), commentUpdates)
        }
    }

    fun updateProfile(
        name: String,
        username: String,
        bio: String,
        category: String,
        profilePic: String,
        onComplete: (Boolean, String?) -> Unit
    ) {
        val currentFirebaseUser = auth.currentUser
        val uid = currentFirebaseUser?.uid ?: activeUserUid()
        if (uid.isNullOrBlank() || currentFirebaseUser == null) {
            onComplete(false, "Please sign in with your account to save profile changes.")
            return
        }

        val oldProfile = _profileState.value
        val oldUsername = oldProfile.username
        val cleanUsername = username.trim().removePrefix("@").trim().ifEmpty { oldUsername }
        val cleanName = name.trim().ifEmpty { oldProfile.name }
        if (cleanUsername.isBlank() || cleanName.isBlank()) {
            onComplete(false, "Name and username cannot be empty.")
            return
        }

        viewModelScope.launch {
            try {
                if (isUsernameTakenByAnotherUser(cleanUsername, uid)) {
                    onComplete(false, "This username is already taken")
                    return@launch
                }

                // 1. If a local image (content://, file://, or file path) was selected, upload to
                // Firebase Storage first and retrieve the real https:// download URL.
                val finalRemotePhotoUrl = if (ProfilePhotoUtils.isLocalImageReference(profilePic)) {
                    val uploadResult = uploadProfileImageToFirebaseStorage(uid, profilePic)
                    if (uploadResult.isFailure) {
                        val errMsg = uploadResult.exceptionOrNull()?.localizedMessage
                            ?: "Failed to upload profile photo. Please try again."
                        onComplete(false, errMsg)
                        return@launch
                    }
                    uploadResult.getOrThrow()
                } else {
                    ProfilePhotoUtils.normalizeRemotePhotoUrl(profilePic)
                }

                // 2. Immediately update Cloud Firestore users/{uid} with photoURL, profilePic, avatar, and usernameLower.
                val profileLink = DeepLinkHelper.buildProfileUrl(uid)
                profileLinkByUid[uid] = profileLink
                val updates = mutableMapOf<String, Any>(
                    "name" to cleanName,
                    "username" to cleanUsername,
                    "usernameLower" to cleanUsername.lowercase(),
                    "bio" to bio.trim(),
                    "category" to category.trim(),
                    "photoURL" to finalRemotePhotoUrl,
                    "profilePic" to finalRemotePhotoUrl,
                    "avatar" to finalRemotePhotoUrl,
                    "email" to oldProfile.email,
                    "profileLink" to profileLink
                )

                withContext(Dispatchers.IO) {
                    val synced = withTimeoutOrNull(25_000L) {
                        awaitTask(db.collection("users").document(uid).set(updates, SetOptions.merge()))
                        true
                    } ?: false
                    if (!synced) {
                        throw Exception("Timed out while updating profile in Firestore. Please check your internet connection.")
                    }
                    claimUsernameIndex(
                        uid = uid,
                        username = cleanUsername,
                        email = oldProfile.email,
                        oldUsername = oldUsername
                    )
                }

                // 3. Keep Firebase Auth user profile synced with displayName and https:// photoUrl.
                try {
                    val reqBuilder = UserProfileChangeRequest.Builder()
                        .setDisplayName(cleanName)
                    if (finalRemotePhotoUrl.isNotBlank()) {
                        reqBuilder.setPhotoUri(Uri.parse(finalRemotePhotoUrl))
                    }
                    awaitTask(currentFirebaseUser.updateProfile(reqBuilder.build()))
                } catch (_: Exception) {}

                // 4. Only after remote upload + Firestore write succeed, update local state & cached media.
                val updatedProfile = oldProfile.copy(
                    name = cleanName,
                    username = cleanUsername,
                    bio = bio.trim(),
                    category = category.trim(),
                    profilePic = finalRemotePhotoUrl
                )
                registerResolvedUser(uid, updatedProfile)
                usersByUid.value = userProfileByUidMap.toMap()
                _profileState.value = updatedProfile
                saveProfileToPrefs(updatedProfile, uid)

                allUsers.value = allUsers.value.map { user ->
                    val existingUid = resolveUserUid(user.username)
                    if (existingUid == uid ||
                        (user.email.isNotBlank() && user.email.equals(updatedProfile.email, ignoreCase = true)) ||
                        user.username.equals(oldUsername, ignoreCase = true) ||
                        user.username.equals(cleanUsername, ignoreCase = true)
                    ) {
                        updatedProfile
                    } else user
                }

                val hasNameOrAvatarOrUsernameChange = !oldUsername.equals(cleanUsername, ignoreCase = true) ||
                    oldProfile.name != cleanName ||
                    oldProfile.profilePic != finalRemotePhotoUrl

                reconcileContentWithUsers()
                if (hasNameOrAvatarOrUsernameChange) {
                    propagateProfileUpdatesToContent(uid, cleanName, cleanUsername, finalRemotePhotoUrl)
                }
                recalculateCreatorStats()
                fetchAndSyncUserProfile()
                startListeningToNotifications()
                syncFcmToken()
                onComplete(true, null)
            } catch (e: Exception) {
                android.util.Log.e("YouSnapViewModel", "updateProfile failed: ${e.message}", e)
                val msg = e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Failed to save profile changes in Firestore. Please try again."
                onComplete(false, msg)
            }
        }
    }
    
    fun setAppPin(pin: String, isEnabled: Boolean) {
        val cleanPin = pin.trim()
        if (isEnabled && cleanPin.length != 6 && !SecurityUtils.isHashedPin(cleanPin)) {
            Toast.makeText(app, "PIN must be 6 digits", Toast.LENGTH_SHORT).show()
            return
        }
        val hashedPin = if (isEnabled && cleanPin.isNotEmpty()) {
            if (SecurityUtils.isHashedPin(cleanPin)) cleanPin else SecurityUtils.hashPin(cleanPin)
        } else {
            ""
        }
        val effectiveEnabled = isEnabled && hashedPin.isNotBlank()
        val uid = auth.currentUser?.uid ?: activeUserUid()
        isPinUnlockedForSession = true
        setPinUnlockPendingForUid(uid, false)
        _settingsState.value = _settingsState.value.copy(appPin = hashedPin, isPinEnabled = effectiveEnabled)
        val updatedProfile = _profileState.value.copy(appPin = hashedPin, isPinEnabled = effectiveEnabled)
        _profileState.value = updatedProfile
        if (!uid.isNullOrBlank()) {
            registerResolvedUser(uid, updatedProfile)
            usersByUid.value = userProfileByUidMap.toMap()
            saveProfileToPrefs(updatedProfile, uid)

            lastLocalPinMutationAtMs = System.currentTimeMillis()
            pendingPinWriteCount.incrementAndGet()
            val task = db.collection("users").document(uid).set(
                mapOf(
                    "appPin" to hashedPin,
                    "isPinEnabled" to effectiveEnabled,
                    "pinEnabled" to effectiveEnabled
                ),
                SetOptions.merge()
            )
            pendingPinWriteTask = task
            task.addOnCompleteListener { result ->
                pendingPinWriteCount.decrementAndGet()
                if (!result.isSuccessful) {
                    android.util.Log.e(
                        "YouSnapViewModel",
                        "Failed to persist Security PIN in Firestore: ${result.exception?.message}",
                        result.exception
                    )
                    Toast.makeText(
                        app,
                        "Could not sync Security PIN to your account. Please check your internet connection.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        } else {
            saveProfileToPrefs(updatedProfile, activeUserUid())
        }
    }

    fun setAppPin(pin: String) {
        setAppPin(pin, pin.isNotEmpty())
    }

    fun verifyAppPin(enteredPin: String): Boolean {
        val cleanEntered = enteredPin.trim()
        if (cleanEntered.length != 6 || !cleanEntered.all { it.isDigit() }) return false
        val storedPin = _profileState.value.appPin.trim().ifBlank { _settingsState.value.appPin.trim() }
        if (storedPin.isBlank()) return false
        val matched = SecurityUtils.verifyPin(cleanEntered, storedPin)
        if (matched) {
            isPinUnlockedForSession = true
            setPinUnlockPendingForUid(activeUserUid(), false)
            if (!SecurityUtils.isHashedPin(storedPin)) {
                setAppPin(cleanEntered, true)
            }
        }
        return matched
    }

    fun navigateAfterAuthentication() {
        val uid = activeUserUid()
        if (requiresSecurityPinForProfile() && isPinUnlockPendingForUid(uid) && !isPinUnlockedForSession) {
            clearAndNavigateTo(Screen.PinLock)
        } else {
            setPinUnlockPendingForUid(uid, false)
            isPinUnlockedForSession = true
            clearAndNavigateTo(Screen.Home)
        }
    }

    fun unlockPinAndContinue() {
        setPinUnlockPendingForUid(activeUserUid(), false)
        isPinUnlockedForSession = true
        clearAndNavigateTo(Screen.Home)
    }

    fun changePassword(
        registeredEmail: String,
        newPassword: String,
        onResult: (Boolean, String) -> Unit
    ) {
        val cleanEmail = registeredEmail.trim().lowercase()
        val user = auth.currentUser
        if (user == null) {
            onResult(false, "Please sign in with Continue with Google first.")
            return
        }
        if (cleanEmail.isBlank()) {
            onResult(false, "Gmail account Register নাই")
            return
        }
        if (newPassword.length < 6) {
            onResult(false, "New password must be at least 6 characters.")
            return
        }

        val activeAuthEmail = user.email?.trim()?.lowercase().orEmpty()
        val activeProfileEmail = _profileState.value.email.trim().lowercase()
        val effectiveRegisteredEmail = activeAuthEmail.ifBlank { activeProfileEmail }
        val isGoogleRegistered = user.providerData.any {
            it.providerId == GoogleAuthProvider.PROVIDER_ID
        } || effectiveRegisteredEmail in getRegisteredGoogleEmails()

        if (effectiveRegisteredEmail.isBlank() || cleanEmail != effectiveRegisteredEmail || !isGoogleRegistered) {
            onResult(false, "Gmail account Register নাই")
            return
        }

        applyPasswordUpdateForSignedInUser(user, cleanEmail, newPassword, onResult)
    }

    fun unblockUser(id: Int, username: String) {
        unblockUser(username)
    }

    fun updateStoryPrivacy(hiddenUsernames: List<String>) {
        val uid = auth.currentUser?.uid ?: return
        val hiddenStr = hiddenUsernames.joinToString(",")
        db.collection("users").document(uid).update("hiddenStoryFrom", hiddenStr).addOnSuccessListener {
            fetchAndSyncUserProfile()
        }
    }

    fun prepareExternalGoogleSignIn() {
        pendingLogoutJob?.cancel()
        prefs.edit().remove("pending_logout_signout").apply()
        isManualLogoutInProgress = false
        isHandlingAccountDeletion = false
        isHandlingRemoteSessionRevocation = false
        isPasswordResetInProgress = false
        isAccountCreationInProgress = true
        _accountRestrictionState.value = AccountRestrictionState()
    }

    private fun completeGoogleFirebaseSignIn(
        uid: String,
        initialInputEmail: String,
        requestedName: String,
        requestedPhotoUrl: String,
        authEmail: String = "",
        authDisplayName: String = "",
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        fun dispatchSuccess() {
            viewModelScope.launch(Dispatchers.Main.immediate) {
                onSuccess()
            }
        }

        fun dispatchError(message: String) {
            viewModelScope.launch(Dispatchers.Main.immediate) {
                onError(message)
            }
        }

        isPinUnlockedForSession = false
        val normalizedEmail = authEmail.trim().lowercase().ifBlank { initialInputEmail }
        val defaultUsername = normalizedEmail.substringBefore("@").lowercase()
            .replace(Regex("[^a-z0-9_]"), "")
            .ifEmpty { "user" }
            .take(50)
        val resolvedName = requestedName.trim().ifBlank { authDisplayName.trim() }.ifBlank { defaultUsername }
        val googleAuthPhotoUrl = ProfilePhotoUtils.resolveAvatarFromFirestoreFields(
            photoURL = auth.currentUser?.photoUrl?.toString(),
            profilePic = requestedPhotoUrl,
            avatar = null
        )
        val cachedProfile = loadProfileFromPrefs(uid, normalizedEmail)
        val initialProfile = (cachedProfile ?: ProfileEntity(
            id = uid.hashCode(),
            name = resolvedName,
            username = defaultUsername,
            email = normalizedEmail,
            profilePic = googleAuthPhotoUrl
        )).let { base ->
            val resolvedCachedPhoto = ProfilePhotoUtils.normalizeRemotePhotoUrl(base.profilePic)
                .ifBlank { googleAuthPhotoUrl }
            base.copy(
                name = base.name.ifBlank { resolvedName },
                username = base.username.ifBlank { defaultUsername },
                email = base.email.ifBlank { normalizedEmail },
                profilePic = resolvedCachedPhoto
            )
        }

        try {
            val userDocRef = db.collection("users").document(uid)
            val handleUserDoc: (DocumentSnapshot) -> Unit = { doc ->
                if (!doc.exists()) {
                    viewModelScope.launch {
                        try {
                            val uniqueUsername = resolveAvailableUsername(initialProfile.username, uid)
                            val uniqueInitialProfile = initialProfile.copy(
                                username = uniqueUsername,
                                isPinEnabled = false,
                                appPin = "",
                                monetizationStatus = "Not Eligible"
                            )
                            val saved = withContext(Dispatchers.IO) {
                                val writeRes = withTimeoutOrNull(12_000L) {
                                    awaitTask(userDocRef.set(buildUserDocMap(uniqueInitialProfile, uid), SetOptions.merge()))
                                    true
                                }
                                if (writeRes != true) return@withContext false
                                withTimeoutOrNull(3_000L) {
                                    claimUsernameIndex(uid, uniqueUsername, normalizedEmail)
                                }
                                true
                            }
                            if (!saved) {
                                isAccountCreationInProgress = false
                                dispatchError("Timed out saving your Google profile to Firestore. Please check your internet connection and try again.")
                                return@launch
                            }
                            isAccountCreationInProgress = false
                            hadSignedInFirebaseUser = true
                            setPinUnlockPendingForUid(uid, false)
                            isPinUnlockedForSession = true
                            prefs.edit().remove("pending_logout_signout").apply()
                            registerResolvedUser(uid, uniqueInitialProfile)
                            usersByUid.value = userProfileByUidMap.toMap()
                            _profileState.value = uniqueInitialProfile
                            _settingsState.value = _settingsState.value.copy(appPin = "", isPinEnabled = false)
                            myFollowersCount.value = uniqueInitialProfile.followersCount
                            myFollowingCount.value = uniqueInitialProfile.followingCount
                            monetizationStatus.value = normalizeMonetizationStatus(uniqueInitialProfile.monetizationStatus)
                            saveProfileToPrefs(uniqueInitialProfile, uid)
                            if (normalizedEmail.isNotBlank()) {
                                recordRegisteredGoogleEmail(normalizedEmail)
                            }
                            try { loadProfileVisitsFromPrefs() } catch (_: Throwable) {}
                            try { recalculateCreatorStats() } catch (_: Throwable) {}
                            try { startListeningToFollowing() } catch (_: Throwable) {}
                            try { startListeningToNotifications() } catch (_: Throwable) {}
                            try { startListeningToAccountStatus() } catch (_: Throwable) {}
                            try { registerCurrentDeviceSession(uidOverride = uid, isFreshLogin = true) } catch (_: Throwable) {}
                            try { startListeningToLoginSessions() } catch (_: Throwable) {}
                            try { startListeningToMonetizationStatus() } catch (_: Throwable) {}
                            try { syncFcmToken() } catch (_: Throwable) {}
                            try { refreshHomeFeed() } catch (_: Throwable) {}
                            dispatchSuccess()
                        } catch (cancelErr: kotlinx.coroutines.CancellationException) {
                            isAccountCreationInProgress = false
                            throw cancelErr
                        } catch (writeErr: Throwable) {
                            isAccountCreationInProgress = false
                            android.util.Log.e("YouSnapViewModel", "Google Sign-In create user doc failed: ${writeErr.message}", writeErr)
                            dispatchError("Failed to save your Google profile to Firestore: ${writeErr.localizedMessage ?: "Please try again."}")
                        }
                    }
                } else {
                    latestMonetizationUserDoc = doc
                    val remoteLink = doc.getString("profileLink").orEmpty()
                    val expectedLink = DeepLinkHelper.buildProfileUrl(uid)
                    profileLinkByUid[uid] = remoteLink.ifBlank { expectedLink }

                    val remoteProfile = extractUserProfileFromDoc(doc)
                    val existingRemotePhoto = ProfilePhotoUtils.resolveAvatarFromFirestoreFields(
                        photoURL = doc.getString("photoURL"),
                        profilePic = doc.getString("profilePic"),
                        avatar = doc.getString("avatar")
                    )
                    val finalPhotoUrl = existingRemotePhoto.ifBlank { googleAuthPhotoUrl }

                    val docPhotoUrl = ProfilePhotoUtils.normalizeRemotePhotoUrl(doc.getString("photoURL"))
                    val docProfilePic = ProfilePhotoUtils.normalizeRemotePhotoUrl(doc.getString("profilePic"))
                    val docAvatar = ProfilePhotoUtils.normalizeRemotePhotoUrl(doc.getString("avatar"))
                    val hasDirtyLocalAvatar =
                        ProfilePhotoUtils.isLocalImageReference(doc.getString("photoURL")) ||
                        ProfilePhotoUtils.isLocalImageReference(doc.getString("profilePic")) ||
                        ProfilePhotoUtils.isLocalImageReference(doc.getString("avatar")) ||
                        doc.getString("profilePic").equals("avatar_default", ignoreCase = true)

                    val needsAvatarSync =
                        (finalPhotoUrl.isNotBlank() && (docPhotoUrl != finalPhotoUrl || docProfilePic != finalPhotoUrl || docAvatar != finalPhotoUrl)) ||
                        hasDirtyLocalAvatar

                    val pendingSyncMap = mutableMapOf<String, Any>()
                    if (doc.getString("uid").isNullOrBlank()) {
                        pendingSyncMap["uid"] = uid
                    }
                    if (doc.getString("userId").isNullOrBlank()) {
                        pendingSyncMap["userId"] = uid
                    }
                    if (doc.getString("email").isNullOrBlank() && normalizedEmail.isNotBlank()) {
                        pendingSyncMap["email"] = normalizedEmail
                    }
                    if (remoteLink.isBlank()) {
                        pendingSyncMap["profileLink"] = expectedLink
                    }
                    if (needsAvatarSync) {
                        pendingSyncMap.putAll(ProfilePhotoUtils.buildAvatarFieldsMap(finalPhotoUrl))
                    }

                    val resolvedMonetization = resolveMonetizationStatusFromDocs(doc, latestMonetizationRequestDocs)
                    val baseResolved = if (remoteProfile != null) {
                        remoteProfile.copy(
                            email = remoteProfile.email.ifBlank { normalizedEmail },
                            profilePic = finalPhotoUrl,
                            monetizationStatus = resolvedMonetization
                        )
                    } else {
                        initialProfile.copy(
                            profilePic = finalPhotoUrl,
                            monetizationStatus = resolvedMonetization,
                            isPinEnabled = false,
                            appPin = ""
                        )
                    }
                    val shouldMigratePin = baseResolved.appPin.isNotBlank() && !SecurityUtils.isHashedPin(baseResolved.appPin)
                    val finalPinHash = if (shouldMigratePin) SecurityUtils.hashPin(baseResolved.appPin) else baseResolved.appPin
                    if (shouldMigratePin) {
                        pendingSyncMap["appPin"] = finalPinHash
                        pendingSyncMap["isPinEnabled"] = baseResolved.isPinEnabled
                        pendingSyncMap["pinEnabled"] = baseResolved.isPinEnabled
                    }
                    val resolvedProfile = baseResolved.copy(
                        appPin = if (baseResolved.isPinEnabled && finalPinHash.isNotBlank()) finalPinHash else "",
                        isPinEnabled = baseResolved.isPinEnabled && finalPinHash.isNotBlank()
                    )
                    val cleanLower = resolvedProfile.username.trim().lowercase()
                    if (cleanLower.isNotBlank() && doc.getString("usernameLower").isNullOrBlank()) {
                        pendingSyncMap["usernameLower"] = cleanLower
                    }

                    val finishLoginState = {
                        isAccountCreationInProgress = false
                        hadSignedInFirebaseUser = true
                        val needsPinUnlock = requiresSecurityPinForProfile(resolvedProfile)
                        setPinUnlockPendingForUid(uid, needsPinUnlock)
                        isPinUnlockedForSession = !needsPinUnlock
                        prefs.edit().remove("pending_logout_signout").apply()
                        registerResolvedUser(uid, resolvedProfile, doc.getBoolean("isPrivateAccount"))
                        usersByUid.value = userProfileByUidMap.toMap()
                        _profileState.value = resolvedProfile
                        _settingsState.value = _settingsState.value.copy(
                            appPin = resolvedProfile.appPin,
                            isPinEnabled = resolvedProfile.isPinEnabled
                        )
                        myFollowersCount.value = resolvedProfile.followersCount
                        myFollowingCount.value = resolvedProfile.followingCount
                        monetizationStatus.value = resolvedMonetization
                        saveProfileToPrefs(resolvedProfile, uid)
                        if (normalizedEmail.isNotBlank()) {
                            recordRegisteredGoogleEmail(normalizedEmail)
                        }
                        if (cleanLower.isNotBlank()) {
                            viewModelScope.launch(Dispatchers.IO) {
                                claimUsernameIndex(uid, resolvedProfile.username.trim(), resolvedProfile.email)
                            }
                        }
                        try { loadProfileVisitsFromPrefs() } catch (_: Throwable) {}
                        try { recalculateCreatorStats() } catch (_: Throwable) {}
                        try { reconcileContentWithUsers() } catch (_: Throwable) {}
                        try { startListeningToFollowing() } catch (_: Throwable) {}
                        try { startListeningToNotifications() } catch (_: Throwable) {}
                        try { startListeningToAccountStatus() } catch (_: Throwable) {}
                        try { registerCurrentDeviceSession(uidOverride = uid, isFreshLogin = true) } catch (_: Throwable) {}
                        try { startListeningToLoginSessions() } catch (_: Throwable) {}
                        try { startListeningToMonetizationStatus() } catch (_: Throwable) {}
                        try { syncFcmToken() } catch (_: Throwable) {}
                        try { refreshHomeFeed() } catch (_: Throwable) {}
                        dispatchSuccess()
                    }

                    if (pendingSyncMap.isNotEmpty()) {
                        viewModelScope.launch {
                            try {
                                withTimeoutOrNull(4_000L) {
                                    awaitTask(userDocRef.set(pendingSyncMap, SetOptions.merge()))
                                }
                            } catch (syncErr: Throwable) {
                                android.util.Log.w("YouSnapViewModel", "Google Sign-In metadata sync notice: ${syncErr.message}")
                            }
                            finishLoginState()
                        }
                    } else {
                        finishLoginState()
                    }
                }
            }
            viewModelScope.launch {
                try {
                    var lastFirestoreError: Throwable? = null
                    val doc = withTimeoutOrNull(8_000L) {
                        try {
                            awaitTask(userDocRef.get(Source.SERVER))
                        } catch (err: Throwable) {
                            lastFirestoreError = err
                            null
                        }
                    } ?: withTimeoutOrNull(5_000L) {
                        try {
                            awaitTask(userDocRef.get())
                        } catch (err: Throwable) {
                            if (lastFirestoreError == null) lastFirestoreError = err
                            null
                        }
                    } ?: withTimeoutOrNull(3_000L) {
                        try {
                            awaitTask(userDocRef.get(Source.CACHE))
                        } catch (err: Throwable) {
                            if (lastFirestoreError == null) lastFirestoreError = err
                            null
                        }
                    }

                    if (doc != null) {
                        handleUserDoc(doc)
                    } else {
                        isAccountCreationInProgress = false
                        val detail = lastFirestoreError?.localizedMessage?.takeIf { it.isNotBlank() }
                            ?: "Please check your internet connection and try again."
                        dispatchError("Failed to connect to Firestore: $detail")
                    }
                } catch (e: Throwable) {
                    isAccountCreationInProgress = false
                    android.util.Log.e("YouSnapViewModel", "Google Sign-In Firestore fetch failed: ${e.message}", e)
                    dispatchError("Failed to connect to Firestore: ${e.localizedMessage ?: "Please check your internet connection and try again."}")
                }
            }
        } catch (e: Throwable) {
            isAccountCreationInProgress = false
            android.util.Log.e("YouSnapViewModel", "Google Sign-In unexpected error: ${e.message}", e)
            dispatchError("Google Sign-In failed: ${e.localizedMessage ?: "Please try again."}")
        }
    }

    fun handleGoogleSignInSuccess(
        email: String,
        name: String,
        idToken: String?,
        photoUrl: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        val initialInputEmail = email.trim().lowercase()
        prepareExternalGoogleSignIn()

        fun dispatchError(message: String) {
            viewModelScope.launch(Dispatchers.Main.immediate) {
                onError(message)
            }
        }

        if (!idToken.isNullOrBlank()) {
            viewModelScope.launch {
                try {
                    val credential = com.google.firebase.auth.GoogleAuthProvider.getCredential(idToken, null)
                    val authResult = withTimeoutOrNull(20_000L) {
                        awaitTask(auth.signInWithCredential(credential))
                    }
                    if (authResult == null) {
                        val existingUser = auth.currentUser?.takeIf {
                            initialInputEmail.isNotBlank() && it.email.equals(initialInputEmail, ignoreCase = true)
                        }
                        if (existingUser != null && existingUser.uid.isNotBlank()) {
                            completeGoogleFirebaseSignIn(
                                uid = existingUser.uid,
                                initialInputEmail = initialInputEmail,
                                requestedName = name,
                                requestedPhotoUrl = photoUrl,
                                authEmail = existingUser.email.orEmpty(),
                                authDisplayName = existingUser.displayName.orEmpty(),
                                onSuccess = onSuccess,
                                onError = onError
                            )
                        } else {
                            isAccountCreationInProgress = false
                            dispatchError("Firebase Google authentication timed out. Please check your internet connection and try again.")
                        }
                        return@launch
                    }

                    val signedInUser = authResult.user ?: auth.currentUser
                    val uid = signedInUser?.uid
                    if (uid.isNullOrBlank()) {
                        isAccountCreationInProgress = false
                        dispatchError("Could not obtain your Firebase account ID. Please try again.")
                    } else {
                        completeGoogleFirebaseSignIn(
                            uid = uid,
                            initialInputEmail = initialInputEmail,
                            requestedName = name,
                            requestedPhotoUrl = photoUrl,
                            authEmail = signedInUser?.email.orEmpty(),
                            authDisplayName = signedInUser?.displayName.orEmpty(),
                            onSuccess = onSuccess,
                            onError = onError
                        )
                    }
                } catch (cancelErr: kotlinx.coroutines.CancellationException) {
                    isAccountCreationInProgress = false
                    android.util.Log.w("YouSnapViewModel", "Firebase Google auth cancelled: ${cancelErr.message}")
                    dispatchError("Firebase Google authentication was cancelled. Please try again.")
                } catch (authErr: Throwable) {
                    val existingUser = auth.currentUser?.takeIf {
                        initialInputEmail.isNotBlank() && it.email.equals(initialInputEmail, ignoreCase = true)
                    }
                    if (existingUser != null && existingUser.uid.isNotBlank()) {
                        completeGoogleFirebaseSignIn(
                            uid = existingUser.uid,
                            initialInputEmail = initialInputEmail,
                            requestedName = name,
                            requestedPhotoUrl = photoUrl,
                            authEmail = existingUser.email.orEmpty(),
                            authDisplayName = existingUser.displayName.orEmpty(),
                            onSuccess = onSuccess,
                            onError = onError
                        )
                    } else {
                        isAccountCreationInProgress = false
                        android.util.Log.e("YouSnapViewModel", "Firebase Google auth failed: ${authErr.message}", authErr)
                        dispatchError("Firebase Google authentication failed: ${authErr.localizedMessage ?: "Please try again."}")
                    }
                }
            }
        } else {
            val existingUser = auth.currentUser?.takeIf {
                initialInputEmail.isNotBlank() && it.email.equals(initialInputEmail, ignoreCase = true)
            }
            if (existingUser != null && existingUser.uid.isNotBlank()) {
                completeGoogleFirebaseSignIn(
                    uid = existingUser.uid,
                    initialInputEmail = initialInputEmail,
                    requestedName = name,
                    requestedPhotoUrl = photoUrl,
                    authEmail = existingUser.email.orEmpty(),
                    authDisplayName = existingUser.displayName.orEmpty(),
                    onSuccess = onSuccess,
                    onError = onError
                )
            } else {
                isAccountCreationInProgress = false
                dispatchError("Google Sign-In token is missing. Please try signing in again.")
            }
        }
    }

    private fun findCachedEmailByUsername(cleanUsername: String): String? {
        allUsers.value.firstOrNull {
            it.username.equals(cleanUsername, ignoreCase = true) && it.email.isNotBlank()
        }?.email?.trim()?.lowercase()?.let { return it }

        for ((key, value) in prefs.all) {
            if (!key.startsWith("profile_by_") || value !is String) continue
            try {
                val obj = JSONObject(value)
                val cachedUsername = obj.optString("username", "").trim()
                val cachedEmail = obj.optString("email", "").trim().lowercase()
                if (cachedUsername.equals(cleanUsername, ignoreCase = true) && cachedEmail.isNotBlank()) {
                    return cachedEmail
                }
            } catch (_: Exception) {}
        }
        return null
    }

    private suspend fun resolveEmailForLoginInput(rawInput: String): Result<String> {
        val trimmed = rawInput.trim()
        if (trimmed.contains("@") && trimmed.substringAfter("@").contains(".")) {
            return Result.success(trimmed.lowercase())
        }

        val cleanUsername = trimmed.removePrefix("@").trim()
        if (cleanUsername.isBlank()) {
            return Result.failure(Exception("Please enter a valid username."))
        }

        findCachedEmailByUsername(cleanUsername)?.let { return Result.success(it) }

        return withContext(Dispatchers.IO) {
            var permissionBlocked = false
            val candidates = listOf(cleanUsername, cleanUsername.lowercase()).distinct()

            for (candidate in candidates) {
                try {
                    val mapDoc = withTimeoutOrNull(6_000L) {
                        awaitTask(db.collection("usernames").document(candidate.lowercase()).get())
                    }
                    val mappedEmail = mapDoc?.getString("email")?.trim()?.lowercase().orEmpty()
                    if (mappedEmail.isNotBlank()) {
                        return@withContext Result.success(mappedEmail)
                    }
                } catch (e: com.google.firebase.firestore.FirebaseFirestoreException) {
                    if (e.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        permissionBlocked = true
                    }
                } catch (_: Exception) {}
            }

            for (candidate in candidates) {
                try {
                    val snap = withTimeoutOrNull(8_000L) {
                        awaitTask(db.collection("users").whereEqualTo("username", candidate).limit(1).get())
                    }
                    val matchedEmail = snap?.documents?.firstOrNull()?.getString("email")?.trim()?.lowercase().orEmpty()
                    if (matchedEmail.isNotBlank()) {
                        return@withContext Result.success(matchedEmail)
                    }
                } catch (e: com.google.firebase.firestore.FirebaseFirestoreException) {
                    if (e.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        permissionBlocked = true
                    }
                } catch (_: Exception) {}
            }

            if (permissionBlocked) {
                Result.failure(
                    Exception("Unable to look up username @$cleanUsername before sign-in. Please check Firestore username lookup permissions or use Continue with Google.")
                )
            } else {
                Result.failure(Exception("No account found for username @$cleanUsername."))
            }
        }
    }

    fun loginWithFirebase(usernameOrEmail: String, pass: String, onSuccess: () -> Unit, onError: (String) -> Unit) {
        pendingLogoutJob?.cancel()
        prefs.edit().remove("pending_logout_signout").apply()

        viewModelScope.launch {
            val emailResult = resolveEmailForLoginInput(usernameOrEmail)
            val normalizedEmail = emailResult.getOrElse { err ->
                onError(err.localizedMessage ?: "Account not found. Please check your username.")
                return@launch
            }

            auth.signInWithEmailAndPassword(normalizedEmail, pass).addOnSuccessListener { result ->
                isPinUnlockedForSession = false
                val uid = auth.currentUser?.uid ?: result.user?.uid
                val cached = loadProfileFromPrefs(uid, normalizedEmail)
                val fallbackProfile = if (cached != null) {
                    cached
                } else if (uid != null) {
                    ProfileEntity(
                        id = uid.hashCode(),
                        name = normalizedEmail.substringBefore("@"),
                        username = usernameOrEmail.trim().removePrefix("@").takeIf {
                            it.isNotBlank() && !it.contains("@")
                        }?.take(50) ?: normalizedEmail.substringBefore("@").lowercase().replace(Regex("[^a-z0-9_]"), "").ifEmpty { "user" }.take(50),
                        email = normalizedEmail,
                        isPinEnabled = false,
                        appPin = ""
                    )
                } else {
                    _profileState.value.copy(isPinEnabled = false, appPin = "")
                }

                fun finalizeEmailLogin(resolvedProfile: ProfileEntity) {
                    val activeProfile = resolvedProfile.copy(
                        appPin = if (resolvedProfile.isPinEnabled && resolvedProfile.appPin.isNotBlank()) resolvedProfile.appPin else "",
                        isPinEnabled = resolvedProfile.isPinEnabled && resolvedProfile.appPin.isNotBlank()
                    )
                    val needsPinUnlock = requiresSecurityPinForProfile(activeProfile)
                    setPinUnlockPendingForUid(uid, needsPinUnlock)
                    isPinUnlockedForSession = !needsPinUnlock
                    _profileState.value = activeProfile
                    _settingsState.value = _settingsState.value.copy(
                        appPin = activeProfile.appPin,
                        isPinEnabled = activeProfile.isPinEnabled
                    )
                    if (!uid.isNullOrBlank()) {
                        registerResolvedUser(uid, activeProfile)
                        usersByUid.value = userProfileByUidMap.toMap()
                    }
                    saveProfileToPrefs(activeProfile, uid)
                    prefs.edit().remove("pending_logout_signout").apply()
                    loadProfileVisitsFromPrefs()
                    recalculateCreatorStats()
                    fetchAndSyncUserProfile()
                    loadFollowingFromFirestore()
                    startListeningToNotifications()
                    startListeningToAccountStatus()
                    registerCurrentDeviceSession(uidOverride = uid, isFreshLogin = true)
                    startListeningToLoginSessions()
                    syncFcmToken()
                    refreshHomeFeed()
                    onSuccess()
                }

                if (!uid.isNullOrBlank()) {
                    val handleDoc: (DocumentSnapshot) -> Unit = { userDoc ->
                        if (!userDoc.exists()) {
                            val cleanNewProfile = fallbackProfile.copy(isPinEnabled = false, appPin = "")
                            if (auth.currentUser?.uid == uid) {
                                db.collection("users").document(uid)
                                    .set(buildUserDocMap(cleanNewProfile, uid), SetOptions.merge())
                            }
                            finalizeEmailLogin(cleanNewProfile)
                        } else {
                            val remoteProfile = extractUserProfileFromDoc(userDoc) ?: fallbackProfile
                            val shouldMigratePin = remoteProfile.appPin.isNotBlank() &&
                                !SecurityUtils.isHashedPin(remoteProfile.appPin)
                            val finalPinHash = if (shouldMigratePin) {
                                SecurityUtils.hashPin(remoteProfile.appPin)
                            } else {
                                remoteProfile.appPin
                            }
                            if (shouldMigratePin && auth.currentUser?.uid == uid) {
                                db.collection("users").document(uid)
                                    .set(
                                        mapOf(
                                            "appPin" to finalPinHash,
                                            "isPinEnabled" to remoteProfile.isPinEnabled,
                                            "pinEnabled" to remoteProfile.isPinEnabled
                                        ),
                                        SetOptions.merge()
                                    )
                            }
                            finalizeEmailLogin(
                                remoteProfile.copy(
                                    appPin = if (remoteProfile.isPinEnabled && finalPinHash.isNotBlank()) finalPinHash else "",
                                    isPinEnabled = remoteProfile.isPinEnabled && finalPinHash.isNotBlank()
                                )
                            )
                        }
                    }
                    db.collection("users").document(uid).get(Source.SERVER)
                        .addOnSuccessListener { userDoc -> handleDoc(userDoc) }
                        .addOnFailureListener {
                            db.collection("users").document(uid).get()
                                .addOnSuccessListener { userDoc -> handleDoc(userDoc) }
                                .addOnFailureListener {
                                    finalizeEmailLogin(fallbackProfile)
                                }
                        }
                } else {
                    finalizeEmailLogin(fallbackProfile)
                }
            }.addOnFailureListener { onError(it.message ?: "Login failed") }
        }
    }

    private fun markUrlDeleted(url: String) {
        if (url.isBlank()) return
        val current = prefs.getStringSet("deleted_media_urls", emptySet())?.toMutableSet() ?: mutableSetOf()
        current.add(url)
        val cleanUrl = url.substringBefore("?")
        if (cleanUrl.isNotBlank()) current.add(cleanUrl)
        extractSupabaseFilename(url)?.let { if (it.isNotBlank()) current.add(it) }
        prefs.edit().putStringSet("deleted_media_urls", current).apply()
    }

    fun savePersonalPhotosToPrefs() {
        val list = personalPhotosState.value
        val array = JSONArray()
        list.forEach { photo ->
            val obj = JSONObject()
            obj.put("id", photo.id)
            obj.put("title", photo.title)
            obj.put("imageUrl", photo.imageUrl)
            obj.put("creatorName", photo.creatorName)
            obj.put("creatorUsername", photo.creatorUsername)
            obj.put("creatorAvatar", photo.creatorAvatar)
            obj.put("creatorUid", photo.creatorUid)
            obj.put("initialLikes", photo.initialLikes)
            obj.put("initialComments", photo.initialComments)
            obj.put("sharesCount", photo.sharesCount)
            obj.put("viewsCount", photo.viewsCount)
            obj.put("initialIsLiked", photo.initialIsLiked)
            obj.put("timeAgo", photo.timeAgo)
            obj.put("firestoreDocId", photo.firestoreDocId ?: "")
            obj.put("shareLink", photo.shareLink)
            obj.put("isViral", photo.isViral)
            obj.put("viralDurationDays", photo.viralDurationDays)
            obj.put("viralDurationHours", photo.viralDurationHours)
            if (!photo.viralExpiresAt.isNullOrBlank()) {
                obj.put("viralExpiresAt", photo.viralExpiresAt)
            }
            obj.put("createdAtMillis", photo.createdAtMillis)
            array.put(obj)
        }
        prefs.edit().putString("personal_photos", array.toString()).apply()
    }

    fun loadPersonalPhotosFromPrefs() {
        val json = prefs.getString("personal_photos", null) ?: return
        try {
            val array = JSONArray(json)
            val list = mutableListOf<FullScreenPhotoData>()
            val likedMap = mutableMapOf<String, Boolean>()
            val likesMap = mutableMapOf<String, Int>()
            val sharesMap = mutableMapOf<String, Int>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val docId = obj.optString("firestoreDocId", "").takeIf { it.isNotBlank() }
                val id = obj.getString("id")
                val shareLink = obj.optString("shareLink", "").ifBlank {
                    DeepLinkHelper.buildPostUrl(docId ?: id)
                }
                val initialLikes = obj.optInt("initialLikes", 0)
                val initialIsLiked = obj.optBoolean("initialIsLiked", false)
                val sharesCount = obj.optInt("sharesCount", 0)
                val viewsCount = obj.optInt("viewsCount", 0)
                likedMap[id] = initialIsLiked
                likedMap["photo_$id"] = initialIsLiked
                likesMap[id] = initialLikes
                likesMap["photo_$id"] = initialLikes
                sharesMap[id] = sharesCount
                sharesMap["photo_$id"] = sharesCount
                list.add(FullScreenPhotoData(
                    id = id,
                    title = obj.optString("title", ""),
                    imageUrl = obj.optString("imageUrl", ""),
                    creatorName = obj.optString("creatorName", "User"),
                    creatorUsername = obj.optString("creatorUsername", "user"),
                    creatorAvatar = obj.optString("creatorAvatar", ""),
                    creatorUid = obj.optString("creatorUid", ""),
                    initialLikes = initialLikes,
                    initialComments = obj.optInt("initialComments", 0),
                    sharesCount = sharesCount,
                    viewsCount = viewsCount,
                    initialIsLiked = initialIsLiked,
                    timeAgo = obj.optString("timeAgo", "Recently"),
                    firestoreDocId = docId,
                    shareLink = shareLink,
                    isViral = obj.optBoolean("isViral", false),
                    viralDurationDays = obj.optInt("viralDurationDays", 0),
                    viralDurationHours = obj.optInt("viralDurationHours", 0),
                    viralExpiresAt = obj.optString("viralExpiresAt", "").takeIf { it.isNotBlank() },
                    createdAtMillis = obj.optLong("createdAtMillis", 0L)
                ))
            }
            personalPhotosState.value = FeedRankingAlgorithm.rankPhotos(list, System.currentTimeMillis())
            homePostLikedState.value = likedMap
            homePostLikesCount.value = likesMap
            homePostSharesCount.value = sharesMap
            scheduleNextViralExpirationCheck()
        } catch (e: Exception) {
            android.util.Log.e("YouSnapViewModel", "Error loading photos: ${e.message}")
        }
    }

    fun saveReelsToPrefs() {
        val list = _reelsState.value
        val array = JSONArray()
        list.forEach { reel ->
            val obj = JSONObject()
            obj.put("id", reel.id)
            obj.put("creatorName", reel.creatorName)
            obj.put("creatorUsername", reel.creatorUsername)
            obj.put("creatorProfilePic", reel.creatorProfilePic)
            obj.put("creatorUid", reel.creatorUid)
            obj.put("mediaUrl", reel.mediaUrl)
            if (reel.mediaUrl360p.isNotBlank()) {
                obj.put("mediaUrl360p", reel.mediaUrl360p)
            }
            obj.put("thumbnailUrl", reel.thumbnailUrl)
            obj.put("caption", reel.caption)
            obj.put("audioTitle", reel.audioTitle)
            obj.put("likesCount", reel.likesCount)
            obj.put("commentsCount", reel.commentsCount)
            obj.put("sharesCount", reel.sharesCount)
            obj.put("isLiked", reel.isLiked)
            obj.put("isFollowingCreator", reel.isFollowingCreator)
            obj.put("viewsCount", reel.viewsCount)
            obj.put("timestamp", reel.timestamp)
            obj.put("bgGradientStart", reel.bgGradientStart)
            obj.put("bgGradientEnd", reel.bgGradientEnd)
            obj.put("isViral", reel.isViral)
            obj.put("viralDurationDays", reel.viralDurationDays)
            obj.put("viralDurationHours", reel.viralDurationHours)
            if (!reel.viralExpiresAt.isNullOrBlank()) {
                obj.put("viralExpiresAt", reel.viralExpiresAt)
            }
            obj.put("createdAtMillis", reel.createdAtMillis)
            array.put(obj)
        }
        prefs.edit().putString("cached_reels", array.toString()).apply()
    }

    fun loadReelsFromPrefs() {
        val json = prefs.getString("cached_reels", null) ?: return
        try {
            val array = JSONArray(json)
            val list = mutableListOf<ReelEntity>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                list.add(ReelEntity(
                    id = obj.optInt("id", i),
                    creatorName = obj.optString("creatorName", "User"),
                    creatorUsername = obj.optString("creatorUsername", "user"),
                    creatorProfilePic = obj.optString("creatorProfilePic", ""),
                    creatorUid = obj.optString("creatorUid", ""),
                    mediaUrl = obj.optString("mediaUrl", ""),
                    mediaUrl360p = obj.optString("mediaUrl360p", ""),
                    thumbnailUrl = obj.optString("thumbnailUrl", ""),
                    caption = obj.optString("caption", ""),
                    audioTitle = obj.optString("audioTitle", "Original Audio"),
                    likesCount = obj.optInt("likesCount", 0),
                    commentsCount = obj.optInt("commentsCount", 0),
                    sharesCount = obj.optInt("sharesCount", 0),
                    isLiked = obj.optBoolean("isLiked", false),
                    isFollowingCreator = obj.optBoolean("isFollowingCreator", false),
                    viewsCount = obj.optInt("viewsCount", 0),
                    timestamp = obj.optLong("timestamp", 0L),
                    bgGradientStart = obj.optString("bgGradientStart", "#161616"),
                    bgGradientEnd = obj.optString("bgGradientEnd", "#161616"),
                    isViral = obj.optBoolean("isViral", false),
                    viralDurationDays = obj.optInt("viralDurationDays", 0),
                    viralDurationHours = obj.optInt("viralDurationHours", 0),
                    viralExpiresAt = obj.optString("viralExpiresAt", "").takeIf { it.isNotBlank() },
                    createdAtMillis = obj.optLong("createdAtMillis", 0L)
                ))
            }
            _reelsState.value = FeedRankingAlgorithm.rankReels(list, System.currentTimeMillis())
            scheduleNextViralExpirationCheck()
        } catch (e: Exception) {
            android.util.Log.e("YouSnapViewModel", "Error loading reels: ${e.message}")
        }
    }

    private fun saveHomeCommentsToPrefs() {
        try {
            val root = JSONObject()
            homePostComments.value.forEach { (postKey, list) ->
                val arr = JSONArray()
                list.forEach { c ->
                    arr.put(JSONObject().apply {
                        put("id", c.id)
                        put("postId", c.postId)
                        put("username", c.username)
                        put("userUid", c.userUid)
                        put("displayName", c.displayName)
                        put("userAvatar", c.userAvatar)
                        put("text", c.text)
                        put("timestamp", c.timestamp)
                    })
                }
                root.put(postKey, arr)
            }
            prefs.edit().putString("cached_home_comments", root.toString()).apply()
        } catch (e: Exception) {
            android.util.Log.w("YouSnapViewModel", "saveHomeCommentsToPrefs notice: ${e.message}")
        }
    }

    private fun loadHomeCommentsFromPrefs() {
        val raw = prefs.getString("cached_home_comments", null) ?: return
        try {
            val root = JSONObject(raw)
            val map = mutableMapOf<String, List<CommentEntity>>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val postKey = keys.next()
                val arr = root.optJSONArray(postKey) ?: continue
                val list = mutableListOf<CommentEntity>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    list.add(
                        CommentEntity(
                            id = o.optInt("id", i),
                            postId = o.optString("postId", postKey),
                            username = o.optString("username", "user"),
                            userUid = o.optString("userUid", ""),
                            displayName = o.optString("displayName", ""),
                            userAvatar = o.optString("userAvatar", ""),
                            text = o.optString("text", ""),
                            timestamp = o.optLong("timestamp", 0L)
                        )
                    )
                }
                map[postKey] = list
            }
            homePostComments.value = map
        } catch (e: Exception) {
            android.util.Log.w("YouSnapViewModel", "loadHomeCommentsFromPrefs notice: ${e.message}")
        }
    }

    private fun saveReelCommentsToPrefs() {
        try {
            val root = JSONObject()
            reelCommentsByReelId.value.forEach { (reelId, list) ->
                val arr = JSONArray()
                list.forEach { c ->
                    arr.put(JSONObject().apply {
                        put("id", c.id)
                        put("reelId", c.reelId)
                        put("username", c.username)
                        put("userUid", c.userUid)
                        put("displayName", c.displayName)
                        put("userAvatar", c.userAvatar)
                        put("text", c.text)
                        put("timestamp", c.timestamp)
                    })
                }
                root.put(reelId.toString(), arr)
            }
            prefs.edit().putString("cached_reel_comments", root.toString()).apply()
        } catch (e: Exception) {
            android.util.Log.w("YouSnapViewModel", "saveReelCommentsToPrefs notice: ${e.message}")
        }
    }

    private fun loadReelCommentsFromPrefs() {
        val raw = prefs.getString("cached_reel_comments", null) ?: return
        try {
            val root = JSONObject(raw)
            val map = mutableMapOf<Int, List<CommentEntity>>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val keyStr = keys.next()
                val reelId = keyStr.toIntOrNull() ?: continue
                val arr = root.optJSONArray(keyStr) ?: continue
                val list = mutableListOf<CommentEntity>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    list.add(
                        CommentEntity(
                            id = o.optInt("id", i),
                            reelId = o.optInt("reelId", reelId),
                            username = o.optString("username", "user"),
                            userUid = o.optString("userUid", ""),
                            displayName = o.optString("displayName", ""),
                            userAvatar = o.optString("userAvatar", ""),
                            text = o.optString("text", ""),
                            timestamp = o.optLong("timestamp", 0L)
                        )
                    )
                }
                map[reelId] = list
            }
            reelCommentsByReelId.value = map
        } catch (e: Exception) {
            android.util.Log.w("YouSnapViewModel", "loadReelCommentsFromPrefs notice: ${e.message}")
        }
    }

    fun saveStoriesToPrefs() {
        val list = allStories.value
        val array = JSONArray()
        list.forEach { story ->
            val obj = JSONObject()
            obj.put("storyId", story.storyId)
            obj.put("userId", story.userId)
            obj.put("creatorUid", story.creatorUid)
            obj.put("ownerUsername", story.ownerUsername)
            obj.put("ownerName", story.ownerName)
            obj.put("ownerAvatar", story.ownerAvatar)
            obj.put("mediaUrl", story.mediaUrl)
            if (story.mediaUrl360p.isNotBlank()) {
                obj.put("mediaUrl360p", story.mediaUrl360p)
            }
            obj.put("mediaType", story.mediaType)
            obj.put("caption", story.caption)
            obj.put("bgGradientStart", story.bgGradientStart)
            obj.put("bgGradientEnd", story.bgGradientEnd)
            obj.put("timestamp", story.timestamp)
            obj.put("firestoreDocId", story.firestoreDocId)
            obj.put("isViral", story.isViral)
            obj.put("viralDurationDays", story.viralDurationDays)
            obj.put("viralDurationHours", story.viralDurationHours)
            if (!story.viralExpiresAt.isNullOrBlank()) {
                obj.put("viralExpiresAt", story.viralExpiresAt)
            }
            obj.put("createdAtMillis", story.createdAtMillis)
            obj.put("expiresAtMillis", story.expiresAtMillis)
            array.put(obj)
        }
        prefs.edit().putString("cached_stories", array.toString()).apply()
    }

    fun loadStoriesFromPrefs() {
        val json = prefs.getString("cached_stories", null) ?: return
        try {
            val array = JSONArray(json)
            val list = mutableListOf<StoryModel>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val uid = obj.optString("userId", "").ifBlank { obj.optString("creatorUid", "") }
                list.add(StoryModel(
                    storyId = obj.optString("storyId", ""),
                    userId = uid,
                    creatorUid = obj.optString("creatorUid", uid),
                    ownerUsername = obj.optString("ownerUsername", "user"),
                    ownerName = obj.optString("ownerName", ""),
                    ownerAvatar = obj.optString("ownerAvatar", ""),
                    mediaUrl = obj.optString("mediaUrl", ""),
                    mediaUrl360p = obj.optString("mediaUrl360p", ""),
                    mediaType = obj.optString("mediaType", "image"),
                    caption = obj.optString("caption", ""),
                    bgGradientStart = obj.optString("bgGradientStart", "#E59424"),
                    bgGradientEnd = obj.optString("bgGradientEnd", "#C48B5E"),
                    timestamp = obj.optLong("timestamp", 0L),
                    firestoreDocId = obj.optString("firestoreDocId", ""),
                    isViral = obj.optBoolean("isViral", false),
                    viralDurationDays = obj.optInt("viralDurationDays", 0),
                    viralDurationHours = obj.optInt("viralDurationHours", 0),
                    viralExpiresAt = obj.optString("viralExpiresAt", "").takeIf { it.isNotBlank() },
                    createdAtMillis = obj.optLong("createdAtMillis", 0L),
                    expiresAtMillis = obj.optLong("expiresAtMillis", 0L)
                ))
            }
            val nowMs = System.currentTimeMillis()
            val expiredCached = list.filter { FeedRankingAlgorithm.isStoryExpired(it, nowMs) }
            val activeCached = FeedRankingAlgorithm.filterActiveStories(list, nowMs)
            allStories.value = FeedRankingAlgorithm.rankStories(activeCached, nowMs)
            if (expiredCached.isNotEmpty()) {
                saveStoriesToPrefs()
                cleanupExpiredLocalStoriesIfOwner(expiredCached)
            }
            scheduleNextViralExpirationCheck()
        } catch (e: Exception) {
            android.util.Log.e("YouSnapViewModel", "Error loading stories: ${e.message}")
        }
    }
}

@Keep
data class StoryModel(
    val storyId: String = "",
    val userId: String = "",
    val creatorUid: String = "",
    val ownerUsername: String = "",
    val ownerName: String = "",
    val ownerAvatar: String = "",
    val viewerIds: List<String> = emptyList(),
    val viewsCount: Int = 0,
    val likes: List<String> = emptyList(),
    val mediaUrl: String = "",
    val mediaUrl360p: String = "",
    val mediaType: String = "",
    val caption: String = "",
    val bgGradientStart: String = "",
    val bgGradientEnd: String = "",
    val timestamp: Long = 0L,
    val firestoreDocId: String = "",
    @get:com.google.firebase.firestore.PropertyName("isViral")
    @com.google.firebase.firestore.PropertyName("isViral")
    val isViral: Boolean = false,
    val viralDurationDays: Int = 0,
    val viralDurationHours: Int = 0,
    val viralExpiresAt: String? = null,
    val createdAtMillis: Long = 0L,
    val expiresAtMillis: Long = 0L
)

data class ViewerProfile(
    val username: String = "",
    val name: String = "",
    val initials: String = "",
    val avatar: String = "",
    val hasLiked: Boolean = false
)

data class LoginDeviceItem(
    val id: String = "",
    val deviceName: String = "",
    val location: String = "",
    val timeAgo: String = "",
    val isCurrentDevice: Boolean = false,
    val lastActiveAt: Long = 0L
)

data class AccountRestrictionState(
    val isLocked: Boolean = false,
    val restrictionType: String = "Suspended",
    val reason: String = "",
    val appealSubmitted: Boolean = false,
    val isSubmittingAppeal: Boolean = false,
    val appealError: String? = null
)
