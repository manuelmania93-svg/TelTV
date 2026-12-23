package com.velastudio.teltv

import androidx.compose.ui.Alignment

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*

import android.os.Bundle
import kotlinx.coroutines.ensureActive
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.velastudio.teltv.data.local.VideoIndexEntity
import com.velastudio.teltv.data.local.WatchStateEntity
import com.velastudio.teltv.data.local.PlaylistEntity
import com.velastudio.teltv.data.local.PlaylistItemEntity
import com.velastudio.teltv.data.model.MediaItem
import com.velastudio.teltv.data.repository.TelegramEpisodeKey
import com.velastudio.teltv.telegram.ThumbnailLoader
import com.velastudio.teltv.ui.browse.BrowseScreen
import com.velastudio.teltv.ui.home.ContinueWatchingEntry
import com.velastudio.teltv.ui.home.HomeEntry
import com.velastudio.teltv.ui.home.HomeRow
import com.velastudio.teltv.ui.home.HomeScreen
import com.velastudio.teltv.ui.login.LoginScreen
import com.velastudio.teltv.ui.player.PlayerScreen
import com.velastudio.teltv.ui.player.PlayerNextEpisode
import com.velastudio.teltv.ui.player.resolvePlayerNextEpisode
import com.velastudio.teltv.ui.search.SearchScreen
import com.velastudio.teltv.ui.settings.AppUpdateSection
import com.velastudio.teltv.ui.settings.CacheSettingsSection
import com.velastudio.teltv.ui.settings.AppInfoSection
import com.velastudio.teltv.ui.settings.PerformanceSettingsSection
import com.velastudio.teltv.ui.settings.PlaybackSettingsSection
import com.velastudio.teltv.ui.settings.PlaylistSettingsSection
import com.velastudio.teltv.ui.player.PlaybackPrefs
import com.velastudio.teltv.ui.theme.TelTvTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import timber.log.Timber
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Single-activity Compose app. Screens:
 *   login    -> QR code (default) or phone number / code / 2FA, via TdApi.AuthorizationState
 *               (see LoginScreen). This is the start destination: it's also what actually starts
 *               the TDLib client (TelegramClient.authorizationFlow()), so it always runs,
 *               whether or not there's already a saved session -- a returning user just sees it
 *               flash by briefly.
 *   home     -> continue watching + pinned channels + folder rows + other sources
 *   browse   -> paged video grid for a chosen channel (see BrowseScreen)
 *   player   -> ExoPlayer full-screen playback via TdLibDataSource
 *   search   -> instant local + debounced cross-channel search
 *   settings -> cache management (see CacheSettingsSection) + playback + account
 */
class MainActivity : ComponentActivity() {
    override fun onResume() {
        super.onResume()
        val app = application as? TelTvApp ?: return
        if (app.startupError == null) app.telegramClient.refreshNetworkState()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as TelTvApp

        setContent {
            TelTvTheme {
                if (app.startupError != null) {
                    StartupErrorScreen(app.startupError!!)
                    return@TelTvTheme
                }

                val navController = rememberNavController()
                val scope = rememberCoroutineScope()
                val playerPrefs = remember { PlaybackPrefs(app) }
                // Load before choosing a successor. A restored ON setting must not briefly offer
                // an ordered next episode. Keep the live value across in-player transitions.
                var shuffleEnabled by remember { mutableStateOf<Boolean?>(null) }
                LaunchedEffect(playerPrefs) {
                    shuffleEnabled = try {
                        playerPrefs.shuffleEnabled.first()
                    } catch (error: java.io.IOException) {
                        Timber.w(error, "Could not read shuffle preference")
                        false
                    }
                }
                val isClearingCache by app.manualCacheClear.isClearing.collectAsState()
                
                var crashReport by remember { mutableStateOf(com.velastudio.teltv.util.CrashLogger.lastCrashReport(app)) }
                if (crashReport != null) {
                    androidx.compose.foundation.layout.Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.9f)),
                        contentAlignment = androidx.compose.ui.Alignment.Center
                    ) {
                        androidx.tv.material3.Card(onClick = {}) {
                            androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(24.dp)) {
                                androidx.tv.material3.Text("Previous Crash Detected", style = androidx.tv.material3.MaterialTheme.typography.titleLarge)
                                androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(8.dp))
                                androidx.tv.material3.Text(
                                    text = crashReport!!.take(400),
                                    style = androidx.tv.material3.MaterialTheme.typography.bodySmall
                                )
                                androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(16.dp))
                                androidx.tv.material3.Button(onClick = {
                                    com.velastudio.teltv.util.CrashLogger.clear(app)
                                    crashReport = null
                                }) {
                                    androidx.tv.material3.Text("Dismiss")
                                }
                            }
                        }
                    }
                    return@TelTvTheme
                }

                val thumbnailLoader = remember { ThumbnailLoader(app.telegramClient, scope, app.deviceProfile) }

                // Shared across Home/Search for this session so Search doesn't need to re-fetch
                // the pinned-channel list from Telegram just to know what to search across.
                var pinnedChatIds by remember { mutableStateOf<List<Long>>(emptyList()) }

                NavHost(navController = navController, startDestination = "login") {
                    composable("login") {
                        LoginScreen(
                            telegramClient = app.telegramClient,
                            onReady = {
                                navController.navigate("home") {
                                    popUpTo("login") { inclusive = true }
                                }
                            }
                        )
                    }

                    composable("home") {
                        var continueWatching by remember { mutableStateOf<List<ContinueWatchingEntry>>(emptyList()) }
                        var recentlyWatched by remember { mutableStateOf<List<ContinueWatchingEntry>>(emptyList()) }
                        var favorites by remember { mutableStateOf<List<ContinueWatchingEntry>>(emptyList()) }
                        var pinnedRow by remember { mutableStateOf(HomeRow("Pinned Channels", emptyList())) }
                        var allChannelsRow by remember { mutableStateOf(HomeRow("Channels", emptyList())) }
                        var folderRowsState by remember { mutableStateOf<List<HomeRow>>(emptyList()) }
                        var isLoadingChannels by remember { mutableStateOf(true) }
                        var hasObservedHomeResume by remember { mutableStateOf(false) }
                        val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current

                        val refreshWatchShelves: suspend () -> Unit = {
                            runCatching {
                                val watchDao = app.database.watchStateDao()
                                val continueRows = watchDao.continueWatching()
                                val recentRows = watchDao.recentlyWatched(limit = 20)
                                // watch_state rows predate thumbnail persistence (and the playback
                                // save path does not rewrite it), so without this backfill a
                                // rejected poster match left history cards with no image at all.
                                val missingThumbIds = (continueRows + recentRows)
                                    .filter { it.thumbnailFileId == null }
                                    .map { it.mediaId }
                                    .distinct()
                                val backfilledThumbs = if (missingThumbIds.isEmpty()) {
                                    emptyMap()
                                } else {
                                    app.database.videoIndexDao().thumbnailsFor(missingThumbIds)
                                        .mapNotNull { row -> row.thumbnailFileId?.let { row.mediaId to it } }
                                        .toMap()
                                }
                                fun com.velastudio.teltv.data.local.WatchStateEntity.toShelfEntry() =
                                    ContinueWatchingEntry(
                                        mediaId = mediaId,
                                        title = title,
                                        progressFraction = if (durationMs > 0) positionMs.toFloat() / durationMs else 0f,
                                        thumbnailFileId = thumbnailFileId ?: backfilledThumbs[mediaId],
                                        showName = showName
                                    )
                                continueWatching = continueRows.map { it.toShelfEntry() }
                                recentlyWatched = recentRows.map { it.toShelfEntry() }
                                favorites = app.database.watchlistDao().getAll().mapNotNull { saved ->
                                    app.database.videoIndexDao().getByMediaId(saved.mediaId)?.let { video ->
                                        ContinueWatchingEntry(
                                            mediaId = video.mediaId,
                                            title = video.title,
                                            progressFraction = 0f,
                                            thumbnailFileId = video.thumbnailFileId
                                        )
                                    }
                                }
                            }.onFailure { Timber.e(it, "Failed to refresh local watch shelves") }
                        }

                        LaunchedEffect(Unit) {
                            runCatching {
                                val autoClearEnabled =
                                    com.velastudio.teltv.worker.CachePrefs(app).autoClearEnabled.first()
                                if (autoClearEnabled) {
                                    com.velastudio.teltv.telegram.CacheManager(app.telegramClient::execute, app)
                                        .maybeEmergencyClear(app.filesDir.usableSpace)
                                }
                            }.onFailure { Timber.w(it, "Foreground cache trim skipped") }

                            refreshWatchShelves()

                            // Pins and folders are independent TDLib requests; load them together
                            // so Home is not blocked by two sequential chat-list walks.
                            val discovery = kotlinx.coroutines.coroutineScope {
                                val pinnedDeferred = async {
                                    runCatching { app.telegramClient.getPinnedChannels() }
                                        .getOrDefault(emptyList())
                                }
                                val foldersDeferred = async {
                                    runCatching { app.telegramClient.getChannelsInFolders() }
                                        .getOrDefault(emptyMap())
                                }
                                pinnedDeferred.await() to foldersDeferred.await()
                            }
                            val pinned = discovery.first
                            if (pinned.isNotEmpty()) {
                                pinnedRow = HomeRow(
                                    "Pinned Channels",
                                    pinned.map { chat ->
                                        HomeEntry(
                                            id = chat.id.toString(),
                                            name = chat.title,
                                            thumbnailFileId = chat.photo?.small?.id
                                        )
                                    }
                                )
                            }

                            // Chat folders are the organized media libraries from Telegram.
                            val folderMap = discovery.second
                            val dynamicFolderRows = folderMap.mapNotNull { (folderInfo, chatList) ->
                                if (chatList.isEmpty()) null
                                else HomeRow(
                                    (folderInfo.name?.text?.text ?: "Folder"),
                                    chatList.map { chat ->
                                        HomeEntry(
                                            id = chat.id.toString(),
                                            name = chat.title,
                                            thumbnailFileId = chat.photo?.small?.id
                                        )
                                    }
                                )
                            }

                            pinned.forEach { app.telegramClient.recordForumChat(it.id, it.viewAsTopics) }
                            folderMap.values.forEach { list -> list.forEach { app.telegramClient.recordForumChat(it.id, it.viewAsTopics) } }
                            folderRowsState = dynamicFolderRows
                            pinnedChatIds = (pinned.map { it.id } + folderMap.values.flatten().map { it.id }).distinct()
                            isLoadingChannels = false
                        }

                        DisposableEffect(lifecycleOwner) {
                            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                                if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                                    if (hasObservedHomeResume) {
                                        scope.launch { refreshWatchShelves() }
                                    } else {
                                        hasObservedHomeResume = true
                                    }
                                }
                            }
                            lifecycleOwner.lifecycle.addObserver(observer)
                            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                        }

                        HomeScreen(
                            thumbnailLoader = thumbnailLoader,
                            continueWatching = continueWatching,
                            recentlyWatched = recentlyWatched,
                            favorites = favorites,
                            pinned = pinnedRow,
                            allChannels = allChannelsRow,
                            folderRows = folderRowsState,
                            otherSources = HomeRow("Other sources", emptyList()),
                            isLoading = isLoadingChannels,
                            onOpenEntry = { entry ->
                                scope.launch {
                                    val chatId = entry.id.toLongOrNull() ?: 0L
                                    val isForum = if (chatId != 0L) runCatching { app.telegramClient.isForumChat(chatId) }.getOrDefault(false) else false
                                    val encodedTitle = URLEncoder.encode(entry.name, "UTF-8")
                                    if (isForum) {
                                        navController.navigate("topics/${entry.id}/$encodedTitle")
                                    } else {
                                        navController.navigate("browse/${entry.id}/$encodedTitle")
                                    }
                                }
                            },
                            onResumeWatching = { mediaId ->
                                navController.navigate("player/${URLEncoder.encode(mediaId, "UTF-8")}")
                            },
                            onRemoveFromHistory = { mediaId ->
                                scope.launch {
                                    app.database.watchStateDao().remove(mediaId)
                                    refreshWatchShelves()
                                }
                            },
                            onRemoveFavorite = { mediaId ->
                                scope.launch {
                                    app.database.watchlistDao().remove(mediaId)
                                    favorites = favorites.filterNot { it.mediaId == mediaId }
                                }
                            },
                            onOpenSearch = { navController.navigate("search") },
                            onOpenSettings = { navController.navigate("settings") },
                            isClearingCache = isClearingCache,
                            onQuickClearCache = {
                                app.manualCacheClear.tryLaunch(scope) {
                                    runCatching {
                                        com.velastudio.teltv.telegram.CacheManager(app.telegramClient::execute, app).clearAllNow()
                                    }.onFailure { Timber.e(it, "Quick cache clear failed") }
                                        .onSuccess {
                                            val remaining = runCatching {
                                                com.velastudio.teltv.telegram.CacheManager(app.telegramClient::execute, app).getCurrentSizeBytes()
                                            }.onFailure { Timber.w(it, "Could not read cache size after quick clear") }
                                                .getOrDefault(-1L)
                                            Timber.i("Quick cache clear done; remaining bytes=%d", remaining)
                                        }
                                }
                            }
                        )
                    }

                                        composable(
                        "topics/{chatId}/{title}",
                        arguments = listOf(
                            navArgument("chatId") { type = NavType.LongType },
                            navArgument("title") { type = NavType.StringType }
                        )
                    ) { backStackEntry ->
                        val chatId = backStackEntry.arguments?.getLong("chatId") ?: return@composable
                        val title = URLDecoder.decode(backStackEntry.arguments?.getString("title") ?: "", "UTF-8")
                        val cachedTopics = remember(chatId) { app.telegramClient.getCachedForumTopics(chatId) }
                        var topics by remember(chatId) { mutableStateOf<List<com.velastudio.teltv.telegram.TelegramClient.ForumTopicDetail>>(cachedTopics ?: emptyList()) }
                        var isLoading by remember(chatId) { mutableStateOf(cachedTopics == null) }

                        LaunchedEffect(chatId) {
                            val fresh = app.telegramClient.getForumTopics(chatId)
                            if (fresh.isNotEmpty() || topics.isEmpty()) {
                                topics = fresh
                            }
                            isLoading = false
                        }

                        androidx.compose.foundation.layout.Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 40.dp, vertical = 28.dp)
                        ) {
                            androidx.tv.material3.Text(title, style = androidx.tv.material3.MaterialTheme.typography.headlineMedium, color = androidx.compose.ui.graphics.Color.White)
                            androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
                            androidx.tv.material3.Text("Choose a Series / Topic", style = androidx.tv.material3.MaterialTheme.typography.bodyMedium, color = androidx.compose.ui.graphics.Color.Gray)
                            androidx.compose.foundation.layout.Spacer(Modifier.height(24.dp))

                            if (isLoading) {
                                androidx.compose.foundation.layout.Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                    androidx.compose.material3.CircularProgressIndicator(color = androidx.compose.ui.graphics.Color(0xFFFFC107))
                                }
                            } else if (topics.isEmpty()) {
                                androidx.compose.foundation.layout.Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                    androidx.tv.material3.Text("No topics found in this group.", color = androidx.compose.ui.graphics.Color.LightGray)
                                }
                            } else {
                                androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                                    columns = androidx.compose.foundation.lazy.grid.GridCells.Adaptive(minSize = 220.dp),
                                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(20.dp),
                                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(20.dp),
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    items(topics.size) { idx ->
                                        val topic = topics[idx]
                                        androidx.tv.material3.Card(
                                            onClick = {
                                                val virtualId = app.telegramClient.virtualChatIdForTopic(chatId, topic.info.forumTopicId)
                                                val encodedTopicTitle = URLEncoder.encode(topic.info.name, "UTF-8")
                                                navController.navigate("browse/$virtualId/$encodedTopicTitle")
                                            },
                                            shape = androidx.tv.material3.CardDefaults.shape(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)),
                                            colors = androidx.tv.material3.CardDefaults.colors(
                                                containerColor = androidx.compose.ui.graphics.Color(0xFF151515),
                                                focusedContainerColor = androidx.compose.ui.graphics.Color(0xFF292929)
                                            ),
                                            scale = androidx.tv.material3.CardDefaults.scale(focusedScale = 1.05f),
                                            modifier = Modifier
                                                .height(130.dp)
                                                .fillMaxWidth()
                                        ) {
                                            androidx.compose.foundation.layout.Box(
                                                modifier = Modifier.fillMaxSize().padding(16.dp),
                                                contentAlignment = androidx.compose.ui.Alignment.CenterStart
                                            ) {
                                                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                                    androidx.tv.material3.Icon(
                                                        imageVector = androidx.compose.material.icons.Icons.Filled.PlayArrow,
                                                        contentDescription = null,
                                                        tint = androidx.compose.ui.graphics.Color(0xFFFFC107),
                                                        modifier = Modifier.size(36.dp)
                                                    )
                                                    androidx.compose.foundation.layout.Spacer(Modifier.width(16.dp))
                                                    androidx.compose.foundation.layout.Column {
                                                        androidx.tv.material3.Text(
                                                            text = topic.info.name,
                                                            style = androidx.tv.material3.MaterialTheme.typography.titleMedium,
                                                            color = androidx.compose.ui.graphics.Color.White,
                                                            maxLines = 2
                                                        )
                                                        androidx.tv.material3.Text(
                                                            text = if (topic.videoCount > 0) "🎬 ${topic.videoCount} Videos" else "Topic #${topic.info.forumTopicId}",
                                                            style = androidx.tv.material3.MaterialTheme.typography.bodySmall,
                                                            color = androidx.compose.ui.graphics.Color(0xFFFFC107)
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

                    composable(
                        "browse/{chatId}/{title}",
                        arguments = listOf(
                            navArgument("chatId") { type = NavType.LongType },
                            navArgument("title") { type = NavType.StringType }
                        )
                    ) { backStackEntry ->
                        val chatId = backStackEntry.arguments?.getLong("chatId") ?: return@composable
                        val title = URLDecoder.decode(backStackEntry.arguments?.getString("title") ?: "", "UTF-8")

                        var resumeFractions by remember { mutableStateOf<Map<String, Float>>(emptyMap()) }
                        var pinnedVideo by remember { mutableStateOf<MediaItem?>(null) }
                        var isInitialLoading by remember { mutableStateOf(true) }
                        var isShufflePreparing by remember { mutableStateOf(false) }
                        var preloadJob by remember(chatId) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
                        LaunchedEffect(chatId) {
                            isInitialLoading = true
                            // refreshNewest runs first: corrects stale titles on already-cached rows
                            // (e.g. after the caption-title fix) and prepends any new videos posted
                            // since the last visit. ensureNextPage then fills the first page if the
                            // cache was empty. Both are no-ops if nothing has changed.
                            runCatching {
                                app.channelVideoRepository.refreshNewest(chatId)
                                app.channelVideoRepository.ensureNextPage(chatId)
                            }.onFailure { Timber.w(it, "Failed to load channel videos for chatId=%d", chatId) }
                            isInitialLoading = false

                            // Silently pre-load up to thousands of remaining videos into Room in the background
                            preloadJob = scope.launch {
                                runCatching { app.channelVideoRepository.preloadRemaining(chatId) }
                            }
                            pinnedVideo = if (chatId <= -100_000_000_000_000_000L) null else {
                                runCatching { app.telegramClient.getPinnedVideo(chatId) }
                                    .onFailure { Timber.w(it, "Failed to load pinned video for chat %d", chatId) }
                                    .getOrNull()
                            }
                            resumeFractions = app.database.watchStateDao().getForChat(chatId)
                                .associate { state ->
                                    val fraction = when {
                                        state.finished -> 1.0f
                                        state.durationMs > 0 -> (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
                                        else -> 0f
                                    }
                                    state.mediaId to fraction
                                }
                        }

                        var isAscending by remember { mutableStateOf(true) } // Default to Newest First
                        val marathonName = "$title Marathon"
                        var activeMarathon by remember { mutableStateOf<com.velastudio.teltv.data.local.PlaylistEntity?>(null) }

                        LaunchedEffect(chatId) {
                            activeMarathon = app.database.playlistDao().getByName(marathonName)
                        }

                        val browsePlaybackPrefs = remember { com.velastudio.teltv.ui.player.PlaybackPrefs(app) }
                        val fastModeActive by browsePlaybackPrefs.fastModeEnabled.collectAsState(initial = false)

                        BrowseScreen(
                            channelTitle = title,
                            fastModeEnabled = fastModeActive,
                            pinnedVideo = pinnedVideo,
                            isAscending = isAscending,
                            onToggleSort = { isAscending = !isAscending },
                            pagingFlow = remember(chatId, isAscending) { app.channelVideoRepository.videoPager(chatId, isAscending) },
                            isInitialLoading = isInitialLoading,
                            activeMarathonName = activeMarathon?.name,
                            isShufflePreparing = isShufflePreparing,
                            onShuffleEpisodes = {
                                scope.launch {
                                    if (isShufflePreparing) return@launch
                                    isShufflePreparing = true
                                    try {
                                        preloadJob?.join()
                                        val videos = app.database.videoIndexDao().getAllForChat(chatId).shuffled()
                                        if (videos.isEmpty()) {
                                            Timber.w("Shuffle requested for empty chatId=%d", chatId)
                                            return@launch
                                        }

                                        val playlistDao = app.database.playlistDao()
                                        val shuffleName = "$title Shuffle"
                                        playlistDao.getByName(shuffleName)?.let { existing ->
                                            playlistDao.clearItems(existing.id)
                                            playlistDao.delete(existing.id)
                                        }
                                        val playlist = PlaylistEntity(
                                            name = shuffleName,
                                            createdEpochSec = System.currentTimeMillis() / 1000
                                        ).let { it.copy(id = playlistDao.insert(it)) }

                                        videos.forEachIndexed { index, video ->
                                            playlistDao.addItem(
                                                PlaylistItemEntity(
                                                    playlistId = playlist.id,
                                                    mediaId = video.mediaId,
                                                    position = index,
                                                    title = video.title,
                                                    addedEpochSec = System.currentTimeMillis() / 1000
                                                )
                                            )
                                        }
                                        navController.navigate(
                                            "player/${URLEncoder.encode(videos.first().mediaId, "UTF-8")}?playlistId=${playlist.id}&showName=${URLEncoder.encode(title, "UTF-8")}"
                                        )
                                    } catch (error: Exception) {
                                        Timber.e(error, "Failed to prepare shuffled playback for chatId=%d", chatId)
                                    } finally {
                                        isShufflePreparing = false
                                    }
                                }
                            },
                            onResumeMarathon = {
                                activeMarathon?.let { playlist ->
                                    scope.launch {
                                        val items = app.database.playlistDao().getItems(playlist.id)
                                        // Resume from first unwatched episode, or first episode
                                        val resumeItem = items.firstOrNull { item ->
                                            val state = app.database.watchStateDao().get(item.mediaId)
                                            state == null || !state.finished
                                        } ?: items.firstOrNull()

                                        if (resumeItem != null) {
                                            navController.navigate("player/${URLEncoder.encode(resumeItem.mediaId, "UTF-8")}?playlistId=${playlist.id}")
                                        }
                                    }
                                }
                            },
                            onDeleteMarathon = {
                                activeMarathon?.let { playlist ->
                                    scope.launch {
                                        app.database.playlistDao().clearItems(playlist.id)
                                        app.database.playlistDao().delete(playlist.id)
                                        activeMarathon = null
                                    }
                                }
                            },
                            onStartMarathonFrom = { startMedia ->
                                scope.launch {
                                    val dao = app.database.playlistDao()
                                    // Remove any existing marathon for this title
                                    val existing = dao.getByName(marathonName)
                                    if (existing != null) {
                                        dao.clearItems(existing.id)
                                        dao.delete(existing.id)
                                    }

                                    val playlist = com.velastudio.teltv.data.local.PlaylistEntity(
                                        name = marathonName,
                                        createdEpochSec = System.currentTimeMillis() / 1000
                                    ).let { it.copy(id = dao.insert(it)) }

                                    preloadJob?.join()
                                    // Sort all videos in chronological order (oldest to newest)
                                    val allVideos = app.database.videoIndexDao().getAllForChat(chatId).sortedBy { it.messageId }
                                    val startIndex = allVideos.indexOfFirst { it.mediaId == startMedia.id }.coerceAtLeast(0)
                                    val marathonVideos = allVideos.drop(startIndex)

                                    marathonVideos.forEachIndexed { index, video ->
                                        dao.addItem(
                                            com.velastudio.teltv.data.local.PlaylistItemEntity(
                                                playlistId = playlist.id,
                                                mediaId = video.mediaId,
                                                position = index,
                                                title = video.title,
                                                addedEpochSec = System.currentTimeMillis() / 1000
                                            )
                                        )
                                    }
                                    activeMarathon = playlist
                                    navController.navigate("player/${URLEncoder.encode(startMedia.id, "UTF-8")}?playlistId=${playlist.id}&showName=${URLEncoder.encode(title, "UTF-8")}")
                                }
                            },
                            thumbnailLoader = thumbnailLoader,
                            deviceProfile = app.deviceProfile,
                            resumeFractionFor = { mediaId -> resumeFractions[mediaId] },
                            onLoadMore = { scope.launch { app.channelVideoRepository.ensureNextPage(chatId) } },
                            onOpenItem = { media ->
                                navController.navigate("player/${URLEncoder.encode(media.id, "UTF-8")}?showName=${URLEncoder.encode(title, "UTF-8")}")
                            },
                            onPlayFromBeginning = { media ->
                                scope.launch {
                                    val state = app.database.watchStateDao().get(media.id)
                                    if (state != null) {
                                        app.database.watchStateDao().upsert(state.copy(positionMs = 0L, finished = false))
                                    }
                                    navController.navigate("player/${URLEncoder.encode(media.id, "UTF-8")}?showName=${URLEncoder.encode(title, "UTF-8")}")
                                }
                            },
                            onToggleWatched = { media ->
                                scope.launch {
                                    val existing = app.database.watchStateDao().get(media.id)
                                    val isCurrentlyWatched = existing?.finished == true || (existing != null && existing.durationMs > 0 && existing.positionMs >= existing.durationMs * 0.90)
                                    if (isCurrentlyWatched) {
                                        app.database.watchStateDao().remove(media.id)
                                        resumeFractions = resumeFractions - media.id
                                    } else {
                                        val now = System.currentTimeMillis() / 1000
                                        val duration = existing?.durationMs?.takeIf { it > 0 } ?: 1800_000L
                                        app.database.watchStateDao().upsert(
                                            com.velastudio.teltv.data.local.WatchStateEntity(
                                                mediaId = media.id,
                                                positionMs = duration,
                                                durationMs = duration,
                                                lastWatchedEpochSec = now,
                                                title = media.title,
                                                subtitle = media.subtitle,
                                                thumbnailFileId = com.velastudio.teltv.ui.common.parseThumbnailFileId(media.thumbnailUrl),
                                                showName = title,
                                                finished = true
                                            )
                                        )
                                        resumeFractions = resumeFractions + (media.id to 1.0f)
                                    }
                                }
                            },
                            onPinVideo = { media ->
                                scope.launch {
                                    val messageId = media.id.substringAfterLast(':').toLongOrNull() ?: return@launch
                                    runCatching { app.telegramClient.pinVideo(chatId, messageId) }
                                        .onSuccess { pinnedVideo = media }
                                        .onFailure { Timber.e(it, "Failed to pin video %s", media.id) }
                                }
                            },
                            onUnpinVideo = { media ->
                                scope.launch {
                                    val messageId = media.id.substringAfterLast(':').toLongOrNull() ?: return@launch
                                    runCatching { app.telegramClient.unpinVideo(chatId, messageId) }
                                        .onSuccess { pinnedVideo = null }
                                        .onFailure { Timber.e(it, "Failed to unpin video %s", media.id) }
                                }
                            },
                            onAddToPlaylist = { media ->
                                scope.launch {
                                    val dao = app.database.playlistDao()
                                    val playlist = dao.getAll().firstOrNull()
                                        ?: PlaylistEntity(name = "My Marathon", createdEpochSec = System.currentTimeMillis() / 1000)
                                            .let { it.copy(id = dao.insert(it)) }
                                    dao.addItem(
                                        PlaylistItemEntity(
                                            playlistId = playlist.id,
                                            mediaId = media.id,
                                            position = dao.nextPosition(playlist.id),
                                            title = media.title,
                                            addedEpochSec = System.currentTimeMillis() / 1000
                                        )
                                    )
                                }
                            },
                            onAddToFavorites = { media ->
                                scope.launch {
                                    app.database.watchlistDao().add(
                                        com.velastudio.teltv.data.local.WatchlistEntity(
                                            mediaId = media.id,
                                            addedEpochSec = System.currentTimeMillis() / 1000
                                        )
                                    )
                                }
                            },
                            onCreateMarathon = {
                                scope.launch {
                                    val dao = app.database.playlistDao()
                                    val existing = dao.getByName(marathonName)
                                    if (existing != null) {
                                        dao.clearItems(existing.id)
                                        dao.delete(existing.id)
                                    }

                                    val playlist = com.velastudio.teltv.data.local.PlaylistEntity(
                                        name = marathonName,
                                        createdEpochSec = System.currentTimeMillis() / 1000
                                    ).let { it.copy(id = dao.insert(it)) }

                                    preloadJob?.join()
                                    val allVideos = app.database.videoIndexDao().getAllForChat(chatId).sortedBy { it.messageId }
                                    allVideos.forEachIndexed { index, video ->
                                        dao.addItem(
                                            com.velastudio.teltv.data.local.PlaylistItemEntity(
                                                playlistId = playlist.id,
                                                mediaId = video.mediaId,
                                                position = index,
                                                title = video.title,
                                                addedEpochSec = System.currentTimeMillis() / 1000
                                            )
                                        )
                                    }
                                    activeMarathon = playlist
                                    allVideos.firstOrNull()?.let { first ->
                                        navController.navigate("player/${URLEncoder.encode(first.mediaId, "UTF-8")}?playlistId=${playlist.id}")
                                    }
                                }
                            }
                        )
                    }

                    composable("search") {
                        var recentQueries by remember { mutableStateOf<List<String>>(emptyList()) }
                        var localResults by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
                        var remoteResults by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
                        var isSearchingRemote by remember { mutableStateOf(false) }
                        var localSearchJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
                        var remoteSearchJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
                        var localGeneration by remember { mutableStateOf(0) }
                        var remoteGeneration by remember { mutableStateOf(0) }
                        DisposableEffect(Unit) {
                            onDispose { localSearchJob?.cancel(); remoteSearchJob?.cancel() }
                        }

                        LaunchedEffect(Unit) {
                            recentQueries = app.database.searchHistoryDao().recent().map { it.query }
                        }

                        SearchScreen(
                            deviceProfile = app.deviceProfile,
                            thumbnailLoader = thumbnailLoader,
                            recentQueries = recentQueries,
                            localResults = localResults,
                            remoteResults = remoteResults,
                            isSearchingRemote = isSearchingRemote,
                            onLocalQueryChanged = { q ->
                                localSearchJob?.cancel()
                                remoteSearchJob?.cancel()
                                remoteGeneration++
                                remoteResults = emptyList()
                                isSearchingRemote = false
                                val generation = ++localGeneration
                                localSearchJob = scope.launch {
                                    val results = if (q.isBlank()) emptyList()
                                    else app.database.videoIndexDao().searchLocal(q).map {
                                        MediaItem(
                                            id = it.mediaId,
                                            sourceType = com.velastudio.teltv.data.model.SourceType.TELEGRAM,
                                            title = it.title,
                                            subtitle = it.subtitle,
                                            thumbnailUrl = it.thumbnailFileId?.let { fileId -> "tdlib://thumb/$fileId" },
                                            streamUrl = it.streamUrl,
                                            addedAtEpochSec = it.addedAtEpochSec
                                        )
                                    }
                                    if (generation == localGeneration) localResults = results
                                }
                            },
                            onRemoteQueryChanged = { q ->
                                remoteSearchJob?.cancel()
                                val generation = ++remoteGeneration
                                if (q.length < 2 || pinnedChatIds.isEmpty()) {
                                    remoteResults = emptyList()
                                    isSearchingRemote = false
                                    return@SearchScreen
                                }
                                remoteSearchJob = scope.launch {
                                    isSearchingRemote = true
                                    val results = runCatching {
                                        app.telegramClient.searchAcrossChannels(pinnedChatIds, q)
                                    }.onFailure { Timber.w(it, "Remote search failed for query=%s", q) }
                                        .getOrDefault(emptyList())
                                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                    if (generation != remoteGeneration) return@launch
                                    remoteResults = results
                                    isSearchingRemote = false
                                    app.database.searchHistoryDao().upsert(
                                        com.velastudio.teltv.data.local.SearchHistoryEntity(
                                            query = q, lastUsedEpochSec = System.currentTimeMillis() / 1000
                                        )
                                    )
                                }
                            },
                            onRecentQueryPicked = { },
                            onOpenItem = { media ->
                                navController.navigate("player/${URLEncoder.encode(media.id, "UTF-8")}")
                            }
                        )
                    }

                    composable(
                        "player/{mediaId}?playlistId={playlistId}&showName={showName}",
                        arguments = listOf(
                            navArgument("mediaId") { type = NavType.StringType },
                            navArgument("playlistId") { type = NavType.StringType; nullable = true; defaultValue = null },
                            navArgument("showName") { type = NavType.StringType; nullable = true; defaultValue = null }
                        )
                    ) { backStackEntry ->
                        val initialMediaId = URLDecoder.decode(backStackEntry.arguments?.getString("mediaId") ?: "", "UTF-8")
                        // Saveable so a process-death back-stack restore comes back with the episode
                        // the chain actually reached, not the route's original argument.
                        var currentMediaId by rememberSaveable(initialMediaId) { mutableStateOf(initialMediaId) }
                        // True only after an episode transition inside a live session (plain remember on purpose:
                        // a process-death restore must NOT count as a transition, so the restored
                        // episode resumes at its stored position).
                        var arrivedViaTransition by remember { mutableStateOf(false) }
                        val initialPlaylistId = backStackEntry.arguments?.getString("playlistId")?.toLongOrNull()
                        // A shuffle outside the playlist continues from the selected video's Telegram folder.
                        var shuffledIntoFolder by rememberSaveable(initialMediaId, initialPlaylistId) { mutableStateOf(false) }
                        val playlistId = initialPlaylistId.takeUnless { shuffledIntoFolder }
                        val passedShowName = backStackEntry.arguments
                            ?.takeIf { it.containsKey("showName") }
                            ?.getString("showName")
                            ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
                        var resolved by remember { mutableStateOf<WatchStateEntity?>(null) }
                        var fileId by remember { mutableStateOf<Int?>(null) }
                        var title by remember { mutableStateOf(currentMediaId) }
                        var resumeMs by remember { mutableStateOf(0L) }
                        var isResolving by remember { mutableStateOf(true) }
                        var resolvedPlaybackId by remember { mutableStateOf(currentMediaId) }
                        var resolvedPlaybackTitle by remember { mutableStateOf(title) }

                        LaunchedEffect(currentMediaId) {
                            isResolving = true
                            fileId = null // Clear stale fileId so previous episode is not passed downstream
                            val existingState = app.database.watchStateDao().get(currentMediaId)
                            resumeMs = if (arrivedViaTransition) 0L else (existingState?.positionMs ?: 0L)
                            val cachedEntity = app.database.videoIndexDao().getByMediaId(currentMediaId)
                            title = cachedEntity?.title ?: existingState?.title?.ifBlank { null } ?: currentMediaId

                            // Parse chatId and msgId to get the LIVE session fileId from Telegram
                            val parts = currentMediaId.removePrefix("tg:").split(":")
                            val cId = parts.getOrNull(0)?.toLongOrNull()
                            val mId = parts.getOrNull(1)?.toLongOrNull()
                            val resolvedChatId = cId ?: cachedEntity?.chatId
                            val resolvedMsgId = mId ?: cachedEntity?.messageId

                            if (resolvedChatId != null && resolvedMsgId != null) {
                                val fresh = app.telegramClient.getFreshFileId(resolvedChatId, resolvedMsgId)
                                if (fresh != null) {
                                    fileId = fresh
                                    // Auto-heal Room cache with the active session fileId
                                    if (cachedEntity != null) {
                                        app.database.videoIndexDao().insertAll(
                                            listOf(cachedEntity.copy(streamUrl = "tdlib://file/$fresh"))
                                        )
                                    }
                                } else {
                                    // Fallback to cached streamUrl
                                    fileId = cachedEntity?.streamUrl?.removePrefix("tdlib://file/")?.toIntOrNull()
                                }
                            } else {
                                fileId = cachedEntity?.streamUrl?.removePrefix("tdlib://file/")?.toIntOrNull()
                            }
                            resolvedPlaybackId = currentMediaId
                            resolvedPlaybackTitle = title
                            isResolving = false
                        }

                        val adjacencyMediaId = currentMediaId
                        val telegramFolder = remember(adjacencyMediaId) { TelegramEpisodeKey.parse(adjacencyMediaId) }
                        val shuffleForEpisode = if (telegramFolder == null) false else shuffleEnabled
                        val nextLookup = remember(adjacencyMediaId, playlistId, shuffleForEpisode) {
                            mutableStateOf<NextEpisodeLookup>(NextEpisodeLookup.Pending)
                        }
                        LaunchedEffect(nextLookup) {
                            val shuffle = shuffleForEpisode ?: return@LaunchedEffect
                            val candidate = try {
                                resolvePlayerNextEpisode(
                                    mediaId = adjacencyMediaId,
                                    playlistId = playlistId,
                                    shuffleSource = telegramFolder.takeIf { shuffle },
                                    videos = app.database.videoIndexDao(),
                                    playlists = app.database.playlistDao(),
                                    findRandom = app.channelVideoRepository::findRandomFolderEpisode,
                                    refreshNewest = app.channelVideoRepository::refreshNewest,
                                )
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                Timber.w(error, "Could not find next episode")
                                null
                            }
                            ensureActive()
                            nextLookup.value = NextEpisodeLookup.Ready(candidate)
                        }

                        var prevEntity by remember(adjacencyMediaId, playlistId) { mutableStateOf<VideoIndexEntity?>(null) }
                        LaunchedEffect(adjacencyMediaId, playlistId) {
                            val dao = app.database.videoIndexDao()
                            if (playlistId != null) {
                                val playlistDao = app.database.playlistDao()
                                val curPos = playlistDao.getItemPosition(playlistId, adjacencyMediaId) ?: -1
                                prevEntity = playlistDao.previousItem(playlistId, curPos)?.let { dao.getByMediaId(it.mediaId) }
                            } else {
                                val cur = dao.getByMediaId(adjacencyMediaId) ?: return@LaunchedEffect
                                prevEntity = app.channelVideoRepository.findPreviousFolderEpisode(cur)
                            }
                        }

                        var finalShowName by remember(passedShowName, playlistId) { mutableStateOf(passedShowName) }
                        LaunchedEffect(playlistId, passedShowName) {
                            if (passedShowName == null && playlistId != null) {
                                finalShowName = app.database.playlistDao().getById(playlistId)?.name
                            }
                        }
                        val playbackMediaId = resolvedPlaybackId
                        val playbackTitle = resolvedPlaybackTitle
                        val matchesPlayback = playbackMediaId == adjacencyMediaId
                        val nextForPlayback = (nextLookup.value as? NextEpisodeLookup.Ready)?.target.takeIf { matchesPlayback }
                        val previousForPlayback = prevEntity.takeIf { playbackMediaId == adjacencyMediaId }
                        val searchTitle = if (finalShowName != null && !title.contains(finalShowName ?: "", ignoreCase = true)) "$finalShowName $title" else title

                        if (isResolving) {
                            Box(
                                modifier = Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF0F172A)),
                                contentAlignment = Alignment.Center
                            ) {
                                androidx.compose.material3.CircularProgressIndicator(
                                    color = androidx.compose.ui.graphics.Color(0xFF29B6F6)
                                )
                            }
                        } else {
                            key(playbackMediaId) {
                                fun isActivePlayback() = currentMediaId == playbackMediaId &&
                                    navController.currentBackStackEntry == backStackEntry &&
                                    backStackEntry.lifecycle.currentState == androidx.lifecycle.Lifecycle.State.RESUMED

                            PlayerScreen(
                            fileId = fileId,
                            directUri = null,
                            title = searchTitle,
                            showName = finalShowName,
                            resumePositionMs = resumeMs,
                            nextTitle = nextForPlayback?.video?.title,
                            nextEpisodePending = matchesPlayback && nextLookup.value is NextEpisodeLookup.Pending &&
                                shuffleForEpisode != false,
                            autoPlayByDefault = false,
                            syncKey = playbackMediaId,
                            favoriteMediaId = playbackMediaId,
                            onPlayPrevious = previousForPlayback?.let { prev ->
                                {
                                    if (currentMediaId == adjacencyMediaId) {
                                        arrivedViaTransition = true
                                        currentMediaId = prev.mediaId
                                    }
                                }
                            },
                            onPlayNext = nextForPlayback?.let { next ->
                                {
                                    // Button and Autoplay share this target. Reject callbacks from
                                    // an old episode or the mode that was just switched off.
                                    if (isActivePlayback() && (telegramFolder == null || shuffleEnabled == shuffleForEpisode)) {
                                        if (next.leavesPlaylist) shuffledIntoFolder = true
                                        arrivedViaTransition = true
                                        currentMediaId = next.video.mediaId
                                    }
                                }
                            },
                            shuffleEnabled = shuffleForEpisode == true,
                            onToggleShuffle = if (matchesPlayback && telegramFolder != null && shuffleEnabled != null) {
                                {
                                    if (isActivePlayback()) {
                                        val enabled = shuffleEnabled != true
                                        shuffleEnabled = enabled
                                        scope.launch { playerPrefs.setShuffleEnabled(enabled) }
                                    }
                                }
                            } else null,
                            onPositionUpdate = { positionMs, durationMs ->
                                val savedMediaId = playbackMediaId
                                val savedTitle = playbackTitle
                                scope.launch {
                                    app.database.watchStateDao().upsert(
                                        WatchStateEntity(
                                            mediaId = savedMediaId,
                                            positionMs = positionMs,
                                            durationMs = durationMs,
                                            lastWatchedEpochSec = System.currentTimeMillis() / 1000,
                                            title = savedTitle,
                                            showName = finalShowName,
                                            finished = durationMs > 0 && positionMs >= durationMs * 0.95
                                        )
                                    )
                                }
                            },
                            onPlaybackEnded = { 
                                if (navController.currentBackStackEntry?.lifecycle?.currentState == androidx.lifecycle.Lifecycle.State.RESUMED) {
                                    navController.popBackStack()
                                }
                            },
                            onBack = { 
                                if (navController.currentBackStackEntry?.lifecycle?.currentState == androidx.lifecycle.Lifecycle.State.RESUMED) {
                                    navController.popBackStack()
                                }
                            }
                        )
                            }
                        }
                    }

                    composable("settings") {
                        var cacheSize by remember { mutableStateOf(0L) }
                        var cacheSizeAvailable by remember { mutableStateOf(false) }
                        var freeStorage by remember { mutableStateOf(app.filesDir.usableSpace) }
                        var totalStorage by remember { mutableStateOf(app.filesDir.totalSpace) }
                        var playlists by remember { mutableStateOf<List<PlaylistEntity>>(emptyList()) }
                        val cachePrefs = remember { com.velastudio.teltv.worker.CachePrefs(app) }
                        // Both now read from (and, via the callbacks below, write to) the same
                        // DataStore that CacheTrimWorker reads in the background -- previously
                        // this was local `remember` state that the worker never saw.
                        val autoClearEnabled by cachePrefs.autoClearEnabled.collectAsState(initial = true)
                        val cacheLimitBytes by cachePrefs.limitBytes.collectAsState(initial = com.velastudio.teltv.telegram.CacheManager.DEFAULT_LIMIT_BYTES)
                        val lastCleanupFreedBytes by cachePrefs.lastCleanupFreedBytes.collectAsState(initial = null)
                        val lastCleanupAtMs by cachePrefs.lastCleanupAtMs.collectAsState(initial = null)
                        val playbackPrefs = remember { PlaybackPrefs(app) }
                        val skipMs by playbackPrefs.skipIncrementMs.collectAsState(initial = PlaybackPrefs.DEFAULT_SKIP_MS)
                        val fastModeEnabled by playbackPrefs.fastModeEnabled.collectAsState(initial = false)

                        LaunchedEffect(Unit) {
                            runCatching {
                                com.velastudio.teltv.telegram.CacheManager(app.telegramClient::execute, app).getCurrentSizeBytes()
                            }.onSuccess {
                                cacheSize = it
                                cacheSizeAvailable = true
                            }.onFailure { Timber.e(it, "Failed to read cache size") }
                            freeStorage = app.filesDir.usableSpace
                            totalStorage = app.filesDir.totalSpace
                            playlists = app.database.playlistDao().getAll()
                        }

                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 32.dp, vertical = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(20.dp)
                        ) {
                            item {
                                AppUpdateSection()
                            }
                            item {
                            CacheSettingsSection(
                                currentSizeBytes = cacheSize,
                                isClearing = isClearingCache,
                                cacheSizeAvailable = cacheSizeAvailable,
                                freeStorageBytes = freeStorage,
                                totalStorageBytes = totalStorage,
                                cacheLimitBytes = cacheLimitBytes,
                                autoClearEnabled = autoClearEnabled,
                                lastCleanupFreedBytes = lastCleanupFreedBytes,
                                lastCleanupAtMs = lastCleanupAtMs,
                                onToggleAutoClear = { scope.launch { cachePrefs.setAutoClearEnabled(it) } },
                                onSelectLimit = { scope.launch { cachePrefs.setLimitBytes(it) } },
                                onClearNow = {
                                    app.manualCacheClear.tryLaunch(scope) {
                                        runCatching {
                                            com.velastudio.teltv.telegram.CacheManager(app.telegramClient::execute, app).clearAllNow()
                                            cacheSize = com.velastudio.teltv.telegram.CacheManager(app.telegramClient::execute, app)
                                                .getCurrentSizeBytes()
                                            cacheSizeAvailable = true
                                            freeStorage = app.filesDir.usableSpace
                                            totalStorage = app.filesDir.totalSpace
                                        }.onFailure {
                                            cacheSizeAvailable = false
                                            Timber.e(it, "Manual cache clear failed")
                                            android.widget.Toast.makeText(app, "Could not clear cache", android.widget.Toast.LENGTH_LONG).show()
                                        }
                                    }
                                }
                            )
                            }
                            item {
                            PlaylistSettingsSection(
                                playlists = playlists,
                                onCreate = { name ->
                                    scope.launch {
                                        val dao = app.database.playlistDao()
                                        dao.insert(PlaylistEntity(name = name, createdEpochSec = System.currentTimeMillis() / 1000))
                                        playlists = dao.getAll()
                                    }
                                },
                                onPlay = { playlist ->
                                    scope.launch {
                                        val first = app.database.playlistDao().getItems(playlist.id).firstOrNull()
                                        if (first != null) {
                                            navController.navigate("player/${URLEncoder.encode(first.mediaId, "UTF-8")}?playlistId=${playlist.id}")
                                        }
                                    }
                                },
                                onDelete = { playlist ->
                                    scope.launch {
                                        app.database.playlistDao().clearItems(playlist.id)
                                        app.database.playlistDao().delete(playlist.id)
                                        playlists = app.database.playlistDao().getAll()
                                    }
                                }
                            )
                            }
                            item {
                            PlaybackSettingsSection(
                                skipIncrementMs = skipMs,
                                onSkipIncrementChanged = { scope.launch { playbackPrefs.setSkipIncrementMs(it) } }
                            )
                            }
                            item {
                                com.velastudio.teltv.ui.settings.SubDlSettingsSection()
                            }
                            item {
                            PerformanceSettingsSection(
                                fastModeEnabled = fastModeEnabled,
                                onToggleFastMode = { enabled -> scope.launch { playbackPrefs.setFastModeEnabled(enabled) } }
                            )
                            }
                            item {
                            AppInfoSection()
                            }
                        }
                    }
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun StartupErrorScreen(report: String) {
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .fillMaxSize()
            .background(androidx.compose.ui.graphics.Color(0xFF090B10))
            .padding(40.dp),
        contentAlignment = androidx.compose.ui.Alignment.Center
    ) {
        androidx.compose.foundation.layout.Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(androidx.compose.ui.graphics.Color(0xFF1E1E1E), androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                .padding(28.dp)
        ) {
            androidx.tv.material3.Text(
                text = "TelTV Startup Error",
                style = androidx.tv.material3.MaterialTheme.typography.titleLarge,
                color = androidx.compose.ui.graphics.Color(0xFFFFC107)
            )
            androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(12.dp))
            androidx.tv.material3.Text(
                text = report.take(3000),
                style = androidx.tv.material3.MaterialTheme.typography.bodyMedium,
                color = androidx.compose.ui.graphics.Color.White
            )
        }
    }
}

private sealed interface NextEpisodeLookup {
    data object Pending : NextEpisodeLookup
    data class Ready(val target: PlayerNextEpisode?) : NextEpisodeLookup
}
