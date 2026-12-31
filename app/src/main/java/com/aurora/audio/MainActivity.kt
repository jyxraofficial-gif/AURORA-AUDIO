package com.aurora.audio

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.ContextWrapper
import android.app.Activity
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.media.MediaMetadataRetriever
import android.media.audiofx.Equalizer
import android.media.audiofx.BassBoost
import android.media.audiofx.Virtualizer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media3.common.util.UnstableApi
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.common.Player
import com.aurora.audio.dsp.AuroraDspRuntime
import com.aurora.audio.ui.FoldmanPlayerSurface
import com.aurora.audio.metadata.ReplayGainMode
import com.aurora.audio.metadata.BoundedTextReader
import com.aurora.audio.metadata.LrcLyricsParser
import com.aurora.audio.metadata.TtmlLyricsParser
import com.aurora.audio.metadata.TimedLyricLine
import com.aurora.audio.dsp.Aurora31BandEqPanel
import com.aurora.audio.dsp.ParametricEqPanel
import com.aurora.audio.dsp.AudioDiagnosticsPanel
import com.aurora.audio.bluetooth.BluetoothAudioRoutePanel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

data class Song(
    val title: String,
    val artist: String,
    val album: String,
    val uri: String,
    val artworkUri: String? = null,
    val genre: String? = null,
    val sampleRateHz: Int? = null
)

data class Playlist(
    val name: String,
    val songUris: List<String>
)

private data class LibraryGroupSummary(val firstSong: Song, val trackCount: Int)

private data class LibraryContent(
    val filteredSongs: List<IndexedValue<Song>>,
    val groupSummaries: Map<String, LibraryGroupSummary>,
    val groups: List<String>
)

private fun findActiveLyricIndex(lines: List<TimedLyricLine>, positionMs: Long): Int {
    var low = 0
    var high = lines.lastIndex
    var activeIndex = -1
    while (low <= high) {
        val middle = (low + high) ushr 1
        if (lines[middle].startMs <= positionMs) {
            activeIndex = middle
            low = middle + 1
        } else {
            high = middle - 1
        }
    }
    return activeIndex
}

private data class LibraryIndex(
    val sourceSongs: List<Song>,
    val songsByUri: Map<String, Song>,
    val songIndicesByUri: Map<String, Int>,
    val mediaItems: List<MediaItem>,
    val artistCount: Int,
    val albumCount: Int
)

private suspend fun buildLibraryIndex(songs: List<Song>): LibraryIndex {
    val scanContext = currentCoroutineContext()
    val songsByUri = HashMap<String, Song>(songs.size)
    val songIndicesByUri = HashMap<String, Int>(songs.size)
    val mediaItems = ArrayList<MediaItem>(songs.size)
    val artists = HashSet<String>()
    val albums = HashSet<String>()
    songs.forEachIndexed { index, song ->
        if (index % 128 == 0) scanContext.ensureActive()
        songsByUri[song.uri] = song
        songIndicesByUri[song.uri] = index
        mediaItems.add(song.toMediaItem())
        artists.add(song.artist)
        albums.add(song.album)
    }
    return LibraryIndex(songs, songsByUri, songIndicesByUri, mediaItems, artists.size, albums.size)
}

private suspend fun buildLibraryContent(
    songs: List<Song>,
    searchQuery: String,
    libraryTab: String,
    favouriteSongs: Set<String>
): LibraryContent {
    val scanContext = currentCoroutineContext()
    val normalizedSearchQuery = LibrarySearch.normalize(searchQuery)
    val filteredSongs = buildList {
        for (index in songs.indices) {
            if (index % 128 == 0) scanContext.ensureActive()
            val song = songs[index]
            val collectionMatches = when (libraryTab) {
                "Lossless" -> {
                    val collection = LibraryCollections.collection(song.uri, song.sampleRateHz)
                    collection == AudioCollection.LOSSLESS || collection == AudioCollection.HI_RES
                }
                "DSD" -> LibraryCollections.collection(song.uri, song.sampleRateHz) == AudioCollection.DSD
                "Compressed" -> LibraryCollections.collection(song.uri, song.sampleRateHz) == AudioCollection.COMPRESSED
                else -> true
            }
            if (LibrarySearch.matchesNormalized(
                    normalizedSearchQuery,
                    arrayOf(song.title, song.artist, song.album, song.genre.orEmpty())
                ) &&
                (libraryTab != "Favourites" || song.uri in favouriteSongs) &&
                collectionMatches
            ) {
                add(IndexedValue(index, song))
            }
        }
    }
    val groups = linkedMapOf<String, LibraryGroupSummary>()
    if (libraryTab == "Albums" || libraryTab == "Artists" || libraryTab == "Genres") {
        filteredSongs.forEachIndexed { index, indexed ->
            if (index % 128 == 0) scanContext.ensureActive()
            val song = indexed.value
            val group = when (libraryTab) {
                "Albums" -> song.album.takeIf { it.isNotBlank() }
                "Artists" -> song.artist.takeIf { it.isNotBlank() }
                else -> LibraryCollections.genreKey(song.genre)
            } ?: return@forEachIndexed
            val previous = groups[group]
            groups[group] = if (previous == null) {
                LibraryGroupSummary(song, 1)
            } else {
                previous.copy(trackCount = previous.trackCount + 1)
            }
        }
    }
    scanContext.ensureActive()
    val sortedGroups = groups.keys.sortedWith(String.CASE_INSENSITIVE_ORDER)
    scanContext.ensureActive()
    return LibraryContent(filteredSongs, groups, sortedGroups)
}

private fun MediaItem.toSong(): Song {
    val metadata = mediaMetadata
    return Song(
        title = metadata.title?.toString()?.takeIf { it.isNotBlank() } ?: "Unknown title",
        artist = metadata.artist?.toString()?.takeIf { it.isNotBlank() } ?: "Unknown artist",
        album = metadata.albumTitle?.toString()?.takeIf { it.isNotBlank() } ?: "Unknown album",
        uri = localConfiguration?.uri?.toString() ?: mediaId,
        artworkUri = metadata.artworkUri?.toString(),
        genre = metadata.genre?.toString()?.takeIf { it.isNotBlank() }
    )
}

private fun readSourceSampleRateHz(context: Context, uri: Uri): Int? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)
            ?.toIntOrNull()?.takeIf { it > 0 }
    } catch (_: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

private suspend fun loadMediaStoreSongs(context: Context): List<Song> {
    val scanContext = currentCoroutineContext()
    val result = mutableListOf<Song>()
    val genreByAudioId = mutableMapOf<Long, String>()
    val genresUri = MediaStore.Audio.Genres.getContentUri("external")
    context.contentResolver.query(
        genresUri,
        arrayOf(MediaStore.Audio.Genres._ID, MediaStore.Audio.Genres.NAME),
        null, null, null
    )?.use { genreCursor ->
        val genreIdColumn = genreCursor.getColumnIndexOrThrow(MediaStore.Audio.Genres._ID)
        val genreNameColumn = genreCursor.getColumnIndexOrThrow(MediaStore.Audio.Genres.NAME)
        while (genreCursor.moveToNext()) {
            scanContext.ensureActive()
            val genreId = genreCursor.getLong(genreIdColumn)
            val genreName = genreCursor.getString(genreNameColumn)?.takeIf { it.isNotBlank() } ?: continue
            val membersUri = MediaStore.Audio.Genres.Members.getContentUri("external", genreId)
            context.contentResolver.query(
                membersUri, arrayOf(MediaStore.Audio.Genres.Members.AUDIO_ID), null, null, null
            )?.use { memberCursor ->
                val audioIdColumn = memberCursor.getColumnIndexOrThrow(MediaStore.Audio.Genres.Members.AUDIO_ID)
                while (memberCursor.moveToNext()) {
                    scanContext.ensureActive()
                    val audioId = memberCursor.getLong(audioIdColumn)
                    val previous = genreByAudioId[audioId]
                    genreByAudioId[audioId] = if (previous == null) genreName else "$previous / $genreName"
                }
            }
        }
    }

    val projection = arrayOf(
        MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.ALBUM,
        MediaStore.Audio.Media.ALBUM_ID,
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.MIME_TYPE,
        MediaStore.Audio.Media.DISPLAY_NAME
    )
    val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
    context.contentResolver.query(
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
        projection,
        selection,
        null,
        "${MediaStore.Audio.Media.TITLE} ASC"
    )?.use { cursor ->
        val titleColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
        val artistColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
        val albumColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
        val albumIdColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
        val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
        val mimeColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
        val displayNameColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)

        while (cursor.moveToNext()) {
            scanContext.ensureActive()
            if (!AudioFileEligibility.isPlayableAudio(
                    cursor.getString(mimeColumn),
                    cursor.getString(displayNameColumn)
                )
            ) continue

            val audioId = cursor.getLong(idColumn)
            val songUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, audioId)
            val songUriString = songUri.toString()
            val sourceSampleRate = if (LibraryCollections.collection(songUriString) == AudioCollection.LOSSLESS) {
                readSourceSampleRateHz(context, songUri)
            } else null
            result.add(
                Song(
                    title = cursor.getString(titleColumn) ?: "Unknown title",
                    artist = cursor.getString(artistColumn) ?: "Unknown artist",
                    album = cursor.getString(albumColumn) ?: "Unknown album",
                    uri = songUriString,
                    artworkUri = "content://media/external/audio/albumart/${cursor.getLong(albumIdColumn)}",
                    genre = genreByAudioId[audioId],
                    sampleRateHz = sourceSampleRate
                )
            )
        }
    }
    return result
}

private fun Song.toMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId(uri)
    .setUri(uri)
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(album)
            .apply { artworkUri?.let { setArtworkUri(Uri.parse(it)) } }
            .build()
    )
    .build()

private suspend fun buildMediaItems(songs: List<Song>): List<MediaItem> =
    withContext(Dispatchers.Default) {
        val conversionContext = currentCoroutineContext()
        buildList(songs.size) {
            songs.forEachIndexed { index, song ->
                if (index % 128 == 0) conversionContext.ensureActive()
                add(song.toMediaItem())
            }
        }
    }

private fun loadPlaylists(context: Context): List<Playlist> {
    val preferences = context.getSharedPreferences(
        "aurora_audio", Context.MODE_PRIVATE
    )
    val saved = preferences.getString("playlists", "[]") ?: "[]"

    return try {
        val array = JSONArray(saved)
        (0 until array.length()).mapNotNull { index ->
            val item = array.getJSONObject(index)
            val name = item.optString("name")
            val tracks = item.getJSONArray("songs")
            if (name.isBlank()) {
                null
            } else {
                Playlist(
                    name = name,
                    songUris = (0 until tracks.length()).map {
                        tracks.getString(it)
                    }
                )
            }
        }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun savePlaylists(context: Context, playlists: List<Playlist>) {
    val array = JSONArray()

    playlists.forEach { playlist ->
        val item = JSONObject()
        item.put("name", playlist.name)
        item.put("songs", JSONArray(playlist.songUris))
        array.put(item)
    }

    context.getSharedPreferences(
        "aurora_audio", Context.MODE_PRIVATE
    ).edit()
        .putString("playlists", array.toString())
        .apply()
}

private val Background = Color(0xFF090A0C)
private val Panel = Color(0xFF191A1D)
private val Accent = Color(0xFFF5CE79)
private val Muted = Color(0xFF96989D)

private val artworkBitmapCache = object : LruCache<String, Bitmap>(16 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
}

private object CrashDiagnostics {
    private const val LAST_ACTIVITY_START = "last_activity_start_ms"
    private const val ACTIVITY_IN_PROGRESS = "activity_launch_in_progress"
    private const val REPORT = "last_crash_report"
    private const val RECOVERY_PENDING = "crash_recovery_pending"

    fun inspectPreviousExit(context: Context): String? {
        val prefs = context.getSharedPreferences("aurora_audio", Context.MODE_PRIVATE)
        val previousStart = prefs.getLong(LAST_ACTIVITY_START, 0L)
        val previousLaunchUnclean = prefs.getBoolean(ACTIVITY_IN_PROGRESS, false)
        val exitReport = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val exit = context.getSystemService(ActivityManager::class.java)
                    ?.getHistoricalProcessExitReasons(context.packageName, 0, 1)
                    ?.firstOrNull()
                buildExitCrashReport(exit, previousStart)
            }.getOrNull()
        } else null
        val crashed = exitReport != null ||
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.R && previousLaunchUnclean)
        val report = exitReport ?: if (crashed) {
            "Velora detected an unclean previous launch. Detailed ApplicationExitInfo is unavailable on this Android version. Automatic queue restore was disabled."
        } else null
        val edit = prefs.edit()
            .putLong(LAST_ACTIVITY_START, System.currentTimeMillis())
            .putBoolean(ACTIVITY_IN_PROGRESS, true)
        if (report != null) edit.putString(REPORT, report).putBoolean(RECOVERY_PENDING, true)
            .remove("playback_queue_snapshot_v1")
        edit.apply()
        return report ?: prefs.getString(REPORT, null)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun buildExitCrashReport(
        exit: ApplicationExitInfo?,
        previousStart: Long
    ): String? {
        if (exit == null || previousStart <= 0L || exit.timestamp < previousStart) return null
        val isCrash = exit.reason == ApplicationExitInfo.REASON_CRASH ||
            exit.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
            exit.reason == ApplicationExitInfo.REASON_ANR
        if (!isCrash) return null

        return buildString {
            appendLine("Velora previous-process crash report")
            appendLine("Time: ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(exit.timestamp))}")
            appendLine("Reason: ${exit.reason}")
            appendLine("Status: ${exit.status}")
            appendLine("Description: ${exit.description ?: "Unavailable"}")
            appendLine("Importance: ${exit.importance}")
            appendLine("PSS: ${exit.pss} KB")
            appendLine("RSS: ${exit.rss} KB")
            appendLine("Process: ${exit.processName}")
        }
    }
}

@Composable
private fun CrashReportCard(report: String?) {
    if (report.isNullOrBlank()) return
    val context = androidx.compose.ui.platform.LocalContext.current
    var expanded by remember(report) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().padding(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF38251F))) {
        Column(Modifier.padding(14.dp)) {
            Text("Previous crash detected", color = Color.White, style = MaterialTheme.typography.titleMedium)
            Text("Automatic queue restore was disabled to prevent a repeat crash.", color = Color.White)
            if (expanded) Text(report, color = Color.White, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "HIDE DETAILS" else "VIEW REPORT", color = Color(0xFFFFD4A8))
                }
                TextButton(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Velora crash report", report))
                }) { Text("COPY", color = Color(0xFFFFD4A8)) }
            }
        }
    }
}

@OptIn(markerClass = [UnstableApi::class])
class MainActivity : ComponentActivity() {
    private var walkmanSounds: WalkmanUiSoundEngine? = null
    private var isForeground = true
    private val preferenceIoExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Velora-Activity-Preferences")
    }
    private val soundEngineState = mutableStateOf<WalkmanUiSoundEngine?>(null)
    private val crashReportState = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val soundEngine by soundEngineState
            val activeSoundEngine = soundEngine
            val crashReport by crashReportState
            Box(Modifier.fillMaxSize()) {
                if (activeSoundEngine == null) {
                    Column(
                        Modifier.fillMaxSize().background(Background),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(color = Accent)
                        Spacer(Modifier.height(16.dp))
                        Text("Starting Velora…", color = Color.White)
                    }
                } else {
                    AuroraAudioScreen(activeSoundEngine)
                    if (!crashReport.isNullOrBlank()) {
                        CrashReportCard(crashReport)
                    }
                }
            }
        }
        preferenceIoExecutor.execute {
            getSharedPreferences("aurora_audio", MODE_PRIVATE).all
            val report = CrashDiagnostics.inspectPreviousExit(this)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                getSharedPreferences("aurora_audio", MODE_PRIVATE)
                    .edit().putBoolean("force_player_open", true).apply()
                WalkmanUiSoundEngine(this).also {
                    it.setForeground(isForeground)
                    walkmanSounds = it
                    crashReportState.value = report
                    soundEngineState.value = it
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        isForeground = true
        walkmanSounds?.setForeground(true)
    }

    override fun onPause() {
        isForeground = false
        walkmanSounds?.setForeground(false)
        super.onPause()
    }

    override fun onDestroy() {
        if (soundEngineState.value != null) {
            getSharedPreferences("aurora_audio", MODE_PRIVATE).edit()
                .putBoolean("activity_launch_in_progress", false).apply()
        } else {
            preferenceIoExecutor.execute {
                getSharedPreferences("aurora_audio", MODE_PRIVATE).edit()
                    .putBoolean("activity_launch_in_progress", false).apply()
            }
        }
        preferenceIoExecutor.shutdown()
        walkmanSounds?.release()
        walkmanSounds = null
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val update = {
            getSharedPreferences("aurora_audio", MODE_PRIVATE)
                .edit().putBoolean("force_player_open", true).apply()
        }
        if (soundEngineState.value != null) update() else preferenceIoExecutor.execute { update() }
    }
}

private data class AuroraControllerConnection(
    val controller: MediaController? = null,
    val error: String? = null
)

@OptIn(markerClass = [UnstableApi::class])
@Composable
fun AuroraAudioScreen(soundEngine: WalkmanUiSoundEngine) {
    var retryKey by remember { mutableIntStateOf(0) }
    val context = androidx.compose.ui.platform.LocalContext.current
    var connection by remember { mutableStateOf(AuroraControllerConnection()) }
    val controllerFuture = remember(context, retryKey) {
        val appContext = context.applicationContext
        MediaController.Builder(
            appContext,
            SessionToken(appContext, ComponentName(appContext, AuroraPlaybackService::class.java))
        ).buildAsync()
    }

    DisposableEffect(controllerFuture) {
        var disposed = false
        controllerFuture.addListener(
            {
                if (!disposed) {
                    connection = try {
                        AuroraControllerConnection(controller = controllerFuture.get())
                    } catch (error: Exception) {
                        AuroraControllerConnection(
                            error = error.cause?.message ?: error.message ?: "Could not connect to the playback service."
                        )
                    }
                }
            },
            ContextCompat.getMainExecutor(context)
        )
        onDispose {
            disposed = true
            MediaController.releaseFuture(controllerFuture)
        }
    }

    val controller = connection.controller
    if (controller == null) {
        Box(
            Modifier.fillMaxSize().background(Background).padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (connection.error == null) {
                    CircularProgressIndicator(color = Accent)
                    Spacer(Modifier.height(16.dp))
                    Text("Connecting to Velora playback…", color = Color.White)
                } else {
                    Text("Playback service unavailable", color = Color.White,
                        style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(8.dp))
                    Text(connection.error ?: "Connection failed", color = Muted)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = {
                        connection = AuroraControllerConnection()
                        retryKey++
                    }) {
                        Text("Retry connection")
                    }
                }
            }
        }
        return
    }
    AuroraAudioContent(player = controller, soundEngine = soundEngine)
}

@OptIn(markerClass = [UnstableApi::class])
@Composable
private fun AuroraAudioContent(player: MediaController, soundEngine: WalkmanUiSoundEngine) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var uiSfxEnabled by remember { mutableStateOf(soundEngine.isEnabled()) }
    var uiSfxVolume by remember { mutableFloatStateOf(soundEngine.volume()) }

    val audioPermission = if (Build.VERSION.SDK_INT >= 33) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

    var hasPermission by remember {
        mutableStateOf(
            context.checkSelfPermission(audioPermission) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val preferences = remember {
        context.getSharedPreferences("aurora_audio", Context.MODE_PRIVATE)
    }
    var replayGainMode by remember {
        mutableStateOf(runCatching {
            ReplayGainMode.valueOf(preferences.getString("replay_gain_mode", "OFF") ?: "OFF")
        }.getOrDefault(ReplayGainMode.OFF))
    }

    var songs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var playlists by remember { mutableStateOf(emptyList<Playlist>()) }
    var playlistsLoaded by remember { mutableStateOf(false) }
    var selectedPlaylist by remember { mutableStateOf<String?>(null) }
    var showCreatePlaylist by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var songToAddToPlaylist by remember { mutableStateOf<Song?>(null) }
    var playlistToRename by remember { mutableStateOf<String?>(null) }
    var playlistToDelete by remember { mutableStateOf<String?>(null) }
    var playbackQueue by remember { mutableStateOf<List<Song>>(emptyList()) }
    var libraryQueueSource by remember { mutableStateOf<List<Song>?>(null) }
    var queueBuildRequest by remember { mutableIntStateOf(0) }
    var queueBuildJob by remember { mutableStateOf<Job?>(null) }
    var queueTimelineRevision by remember { mutableIntStateOf(0) }
    val queueBookmarkStore = remember(context) { QueueBookmarkStore(context) }
    var queueBookmarks by remember(context) { mutableStateOf(emptyList<QueueBookmark>()) }
    var queueBookmarksLoaded by remember(context) { mutableStateOf(false) }
    var queueBookmarkError by remember { mutableStateOf<String?>(null) }
    var playlistOperationError by remember { mutableStateOf<String?>(null) }
    val coroutineScope = rememberCoroutineScope()
    val libraryIndex by produceState(
        initialValue = LibraryIndex(emptyList(), emptyMap(), emptyMap(), emptyList(), 0, 0),
        songs
    ) {
        value = withContext(Dispatchers.Default) { buildLibraryIndex(songs) }
    }
    val songByUri = libraryIndex.songsByUri
    val artistCount = libraryIndex.artistCount
    val albumCount = libraryIndex.albumCount
    var showSaveQueueDialog by remember { mutableStateOf(false) }
    var showQueueBookmarksDialog by remember { mutableStateOf(false) }
    var queueBookmarkName by remember { mutableStateOf("") }
    val exportM3uLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("audio/x-mpegurl")
    ) { uri ->
        if (uri != null) {
            val selected = playlists.firstOrNull { it.name == selectedPlaylist }
            val exportSongs = selected?.songUris?.mapNotNull(songByUri::get) ?: songs
            coroutineScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                            it.write(M3uPlaylistCodec.encode(selected?.name ?: "Velora Library", exportSongs))
                        } ?: error("Unable to open playlist export")
                    }
                    playlistOperationError = null
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    playlistOperationError = "Playlist export failed: ${error.message ?: "unknown error"}"
                }
            }
        }
    }
    val importM3uLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                try {
                    val resolved = withContext(Dispatchers.IO) {
                        val imported = context.contentResolver.openInputStream(uri)
                            ?.bufferedReader()?.use {
                                BoundedTextReader.read(it, 8 * 1024 * 1024)
                            }
                            ?: error("Unable to read playlist")
                        M3uPlaylistCodec.resolve(M3uPlaylistCodec.parse(imported), songs)
                    }
                    if (resolved.isNotEmpty()) {
                        val baseName = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')?.take(40)
                            ?.takeIf { it.isNotBlank() } ?: "Imported playlist"
                        var name = baseName
                        var suffix = 2
                        while (playlists.any { it.name.equals(name, true) }) {
                            name = "$baseName ($suffix)"
                            suffix++
                        }
                        playlists = playlists + Playlist(name, resolved.map { it.uri })
                    }
                    playlistOperationError = null
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    playlistOperationError = "Playlist import failed: ${error.message ?: "unknown error"}"
                }
            }
        }
    }


    LaunchedEffect(context) {
        playlists = withContext(Dispatchers.IO) { loadPlaylists(context) }
        playlistsLoaded = true
    }

    LaunchedEffect(playlists, playlistsLoaded) {
        if (playlistsLoaded) withContext(Dispatchers.IO) { savePlaylists(context, playlists) }
    }

    LaunchedEffect(queueBookmarkStore) {
        queueBookmarks = withContext(Dispatchers.IO) { queueBookmarkStore.all() }
        queueBookmarksLoaded = true
    }

    var selectedAudioFolders by remember {
        mutableStateOf(preferences.getStringSet("saf_audio_folders", emptySet())?.toSet() ?: emptySet())
    }
    var pendingFolderScans by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var folderScanLoading by remember { mutableStateOf(false) }
    var mediaLibraryLoading by remember { mutableStateOf(false) }
    var folderScanError by remember { mutableStateOf<String?>(null) }
    var libraryLoadError by remember { mutableStateOf<String?>(null) }
    var libraryScanRetry by remember { mutableIntStateOf(0) }
    val loading = folderScanLoading || mediaLibraryLoading
    val audioFolderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            selectedAudioFolders = selectedAudioFolders + uri.toString()
            pendingFolderScans = listOf(uri)
        }
    }

    LaunchedEffect(pendingFolderScans) {
        val folders = pendingFolderScans
        if (folders.isEmpty()) return@LaunchedEffect
        folderScanLoading = true
        folderScanError = null
        try {
            val folderSongs = withContext(Dispatchers.IO) {
                folders.flatMap { SafAudioFolderScanner.scan(context, it) }
            }
            songs = (songs + folderSongs).distinctBy { it.uri }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            folderScanError = "Could not scan the selected audio folder: ${error.message?.take(160) ?: "unknown error"}"
        } finally {
            folderScanLoading = false
            if (pendingFolderScans == folders) pendingFolderScans = emptyList()
        }
    }

    LaunchedEffect(Unit) {
        if (selectedAudioFolders.isNotEmpty()) {
            pendingFolderScans = selectedAudioFolders.mapNotNull {
                runCatching { Uri.parse(it) }.getOrNull()
            }
        }
    }

    LaunchedEffect(selectedAudioFolders) {
        preferences.edit().putStringSet("saf_audio_folders", selectedAudioFolders).apply()
    }

    var searchQuery by remember { mutableStateOf("") }
    var libraryTab by remember { mutableStateOf("Songs") }
    var favouriteSongs by remember {
        mutableStateOf(
            preferences.getStringSet("favourite_songs", emptySet())?.toSet()
                ?: emptySet()
        )
    }
    var selectedLibraryGroup by remember { mutableStateOf<String?>(null) }
    val libraryContent by produceState(
        initialValue = LibraryContent(emptyList(), emptyMap(), emptyList()),
        songs, searchQuery, libraryTab, favouriteSongs
    ) {
        value = withContext(Dispatchers.Default) {
            buildLibraryContent(songs, searchQuery, libraryTab, favouriteSongs)
        }
    }
    var currentIndex by remember { mutableIntStateOf(-1) }
    var isPlaying by remember { mutableStateOf(false) }
    var showPlayer by remember(player) { mutableStateOf(true) }
    var showQueue by remember { mutableStateOf(false) }
    var showAudioStudio by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var cassetteDeckMode by remember { mutableStateOf(false) }
    var paletteId by remember {
        mutableStateOf(preferences.getString("aurora_palette", "walkman") ?: "aurora")
    }
    val activePalette = AuroraPalettes.find(paletteId)

    LaunchedEffect(paletteId) {
        preferences.edit().putString("aurora_palette", paletteId).apply()
    }


    var audioSessionId by remember { mutableIntStateOf(0) }
    var directSourceEnabled by remember {
        mutableStateOf(
            preferences.getBoolean("direct_source_enabled", !preferences.getBoolean("dsp_enabled", true))
        )
    }
    var graphicEqEnabled by remember {
        mutableStateOf(preferences.getBoolean("dsp_eq_enabled", false))
    }
    var equalizerEnabled by remember {
        mutableStateOf(
            preferences.getBoolean("eq_enabled", false) && !graphicEqEnabled
        )
    }
    var bassBoostEnabled by remember {
        mutableStateOf(preferences.getBoolean("bass_enabled", false))
    }
    var virtualizerEnabled by remember {
        mutableStateOf(preferences.getBoolean("virtualizer_enabled", false))
    }
    var bassBoostStrength by remember {
        mutableFloatStateOf(preferences.getInt("bass_strength", 500).toFloat())
    }
    var virtualizerStrength by remember {
        mutableFloatStateOf(preferences.getInt("virtualizer_strength", 500).toFloat())
    }
    var equalizerBandLevels by remember {
        mutableStateOf<List<Float>>(emptyList())
    }
    var equalizerBandFrequencies by remember {
        mutableStateOf<List<Int>>(emptyList())
    }
    var equalizerMinLevel by remember { mutableFloatStateOf(-15f) }
    var equalizerMaxLevel by remember { mutableFloatStateOf(15f) }
    var equalizerPresetNames by remember { mutableStateOf<List<String>>(emptyList()) }
    var equalizerEffect by remember { mutableStateOf<Equalizer?>(null) }
    var bassBoostEffect by remember { mutableStateOf<BassBoost?>(null) }
    var virtualizerEffect by remember { mutableStateOf<Virtualizer?>(null) }
    var audioEffectsAvailable by remember { mutableStateOf(false) }
    var audioEffectMessage by remember {
        mutableStateOf("Play a song to initialize audio effects.")
    }
    var returnToPlayerOnBack by remember { mutableStateOf(false) }
    var shuffle by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(Player.REPEAT_MODE_OFF) }
    var sleepTimerMinutes by remember {
        mutableIntStateOf(
            SleepTimerDeadline.remainingMinutes(
                preferences.getLong("sleep_timer_deadline_ms", 0L),
                System.currentTimeMillis()
            )
        )
    }
    var playbackSpeed by remember { mutableFloatStateOf(player.playbackParameters.speed) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var sliderPosition by remember { mutableFloatStateOf(0f) }
    var embeddedLyrics by remember { mutableStateOf<List<TimedLyricLine>>(emptyList()) }
    var unsyncedLyrics by remember { mutableStateOf<String?>(null) }
    var lyricOffsetMs by remember {
        mutableLongStateOf(preferences.getLong("lyrics_offset_ms", 0L))
    }
    var lyricsReloadKey by remember { mutableIntStateOf(0) }
    val activeLyricIndex = findActiveLyricIndex(embeddedLyrics, position)

    LaunchedEffect(player, isPlaying, currentIndex) {
        if (currentIndex >= 0) {
            delay(300)
            audioSessionId = AuroraDspRuntime.audioSessionId
        }
    }

    DisposableEffect(player, audioSessionId) {
        var eq: Equalizer? = null
        var bass: BassBoost? = null
        var virtual: Virtualizer? = null

        if (audioSessionId > 0) {
            try {
                eq = Equalizer(0, audioSessionId)
                eq.enabled = equalizerEnabled && !directSourceEnabled

                val range = eq.bandLevelRange
                equalizerMinLevel = range[0] / 100f
                equalizerMaxLevel = range[1] / 100f

                val bands = eq.numberOfBands.toInt()
                equalizerBandLevels = (0 until bands).map {
                    eq.getBandLevel(it.toShort()) / 100f
                }
                equalizerBandFrequencies = (0 until bands).map {
                    eq.getCenterFreq(it.toShort())
                }

                equalizerPresetNames = (0 until eq.numberOfPresets.toInt()).map {
                    eq.getPresetName(it.toShort()).toString()
                }

                bass = BassBoost(0, audioSessionId)
                bass.enabled = bassBoostEnabled && !directSourceEnabled
                bass.setStrength(bassBoostStrength.toInt().coerceIn(0, 1000).toShort())

                virtual = Virtualizer(0, audioSessionId)
                virtual.enabled = virtualizerEnabled && !directSourceEnabled
                virtual.setStrength(virtualizerStrength.toInt().coerceIn(0, 1000).toShort())

                equalizerEffect = eq
                bassBoostEffect = bass
                virtualizerEffect = virtual
                audioEffectsAvailable = true
                audioEffectMessage = "Audio effects connected to the active player session."
            } catch (error: Exception) {
                try { eq?.release() } catch (_: Exception) {}
                try { bass?.release() } catch (_: Exception) {}
                try { virtual?.release() } catch (_: Exception) {}
                equalizerEffect = null
                bassBoostEffect = null
                virtualizerEffect = null
                audioEffectsAvailable = false
                audioEffectMessage = "Some audio effects are unavailable on this device."
            }
        } else {
            equalizerEffect = null
            bassBoostEffect = null
            virtualizerEffect = null
            audioEffectsAvailable = false
            audioEffectMessage = "Play a song to initialize audio effects."
        }

        onDispose {
            try { eq?.release() } catch (_: Exception) {}
            try { bass?.release() } catch (_: Exception) {}
            try { virtual?.release() } catch (_: Exception) {}
            equalizerEffect = null
            bassBoostEffect = null
            virtualizerEffect = null
        }
    }

    LaunchedEffect(audioSessionId, equalizerEffect) {
        val effect = equalizerEffect ?: return@LaunchedEffect

        try {
            val saved = preferences.getString("eq_band_levels", null)
            if (!saved.isNullOrBlank()) {
                val values = saved.split(",").mapNotNull { it.toFloatOrNull() }
                val range = effect.bandLevelRange

                if (values.size == effect.numberOfBands.toInt()) {
                    values.forEachIndexed { index, value ->
                        val level = (value * 100).toInt()
                            .coerceIn(range[0].toInt(), range[1].toInt())
                        effect.setBandLevel(index.toShort(), level.toShort())
                    }
                    equalizerBandLevels = values.map {
                        it.coerceIn(range[0] / 100f, range[1] / 100f)
                    }
                }
            }
        } catch (_: Exception) {}
    }

    LaunchedEffect(equalizerEnabled, directSourceEnabled) {
        try { equalizerEffect?.enabled = equalizerEnabled && !directSourceEnabled } catch (_: Exception) {}
        preferences.edit().putBoolean("eq_enabled", equalizerEnabled).apply()
    }

    LaunchedEffect(bassBoostEnabled, directSourceEnabled) {
        try { bassBoostEffect?.enabled = bassBoostEnabled && !directSourceEnabled } catch (_: Exception) {}
        preferences.edit().putBoolean("bass_enabled", bassBoostEnabled).apply()
    }

    LaunchedEffect(virtualizerEnabled, directSourceEnabled) {
        try { virtualizerEffect?.enabled = virtualizerEnabled && !directSourceEnabled } catch (_: Exception) {}
        preferences.edit().putBoolean("virtualizer_enabled", virtualizerEnabled).apply()
    }

    LaunchedEffect(bassBoostStrength) {
        try {
            bassBoostEffect?.setStrength(
                bassBoostStrength.toInt().coerceIn(0, 1000).toShort()
            )
        } catch (_: Exception) {}
        preferences.edit().putInt("bass_strength", bassBoostStrength.toInt()).apply()
    }

    LaunchedEffect(virtualizerStrength) {
        try {
            virtualizerEffect?.setStrength(
                virtualizerStrength.toInt().coerceIn(0, 1000).toShort()
            )
        } catch (_: Exception) {}
        preferences.edit().putInt("virtualizer_strength", virtualizerStrength.toInt()).apply()
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            hasPermission = granted
        }

    LaunchedEffect(context, lifecycleOwner, audioPermission) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            hasPermission = context.checkSelfPermission(audioPermission) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    LaunchedEffect(hasPermission, libraryScanRetry) {
        if (hasPermission) {
            mediaLibraryLoading = true
            libraryLoadError = null
            try {
                songs = withContext(Dispatchers.IO) { loadMediaStoreSongs(context) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                libraryLoadError = "Could not load the music library: ${error.message?.take(160) ?: "unknown error"}"
            } finally {
                mediaLibraryLoading = false
            }
        }
    }

    DisposableEffect(player) {
        var queueSnapshotJob: Job? = null

        fun refreshPlaybackQueue() {
            queueSnapshotJob?.cancel()
            val revision = ++queueTimelineRevision
            val itemCount = player.mediaItemCount
            val mediaItems = (0 until itemCount).map(player::getMediaItemAt)
            queueSnapshotJob = coroutineScope.launch {
                val restoredQueue = withContext(Dispatchers.Default) {
                    val conversionContext = currentCoroutineContext()
                    mediaItems.mapIndexed { index, item ->
                        if (index % 128 == 0) conversionContext.ensureActive()
                        item.toSong()
                    }
                }
                if (revision != queueTimelineRevision) return@launch
                playbackQueue = restoredQueue
                if (restoredQueue.isNotEmpty()) showPlayer = true
            }
        }

        shuffle = player.shuffleModeEnabled
        repeatMode = player.repeatMode
        isPlaying = player.isPlaying
        currentIndex = resolveCurrentMediaItemIndex(player.mediaItemCount, player.currentMediaItemIndex)
        // Playback can continue in the MediaSessionService while this screen is destroyed.
        refreshPlaybackQueue()
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                shuffle = shuffleModeEnabled
            }

            override fun onRepeatModeChanged(repeatModeValue: Int) {
                repeatMode = repeatModeValue
            }

            override fun onTimelineChanged(
                timeline: androidx.media3.common.Timeline,
                reason: Int
            ) {
                queueBuildRequest++
                queueBuildJob?.cancel()
                queueBuildJob = null
                libraryQueueSource = null
                refreshPlaybackQueue()
                currentIndex = resolveCurrentMediaItemIndex(player.mediaItemCount, player.currentMediaItemIndex)
                if (player.mediaItemCount > 0) showPlayer = true
            }

            override fun onMediaItemTransition(
                mediaItem: MediaItem?,
                reason: Int
            ) {
                currentIndex = resolveCurrentMediaItemIndex(player.mediaItemCount, player.currentMediaItemIndex)
                if (player.mediaItemCount > 0) showPlayer = true
            }
        }

        player.addListener(listener)

        onDispose {
            queueSnapshotJob?.cancel()
            queueBuildJob?.cancel()
            queueBuildJob = null
            queueTimelineRevision++
            player.removeListener(listener)
        }
    }

    LaunchedEffect(player, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                // Notification/media-card launches and cold starts both request the Player.
                // Wait for the service-owned queue to finish restoring before consuming the request.
                if (preferences.getBoolean("force_player_open", false) && player.mediaItemCount > 0) {
                    showPlayer = true
                    showQueue = false
                    showAudioStudio = false
                    returnToPlayerOnBack = false
                    preferences.edit().putBoolean("force_player_open", false).apply()
                }
                if (!dragging) {
                    position = player.currentPosition.coerceAtLeast(0L)
                    duration = player.duration.coerceAtLeast(0L)

                    sliderPosition = if (duration > 0L) {
                        (position.toFloat() / duration).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                }
                delay(250)
            }
        }
    }

    BackHandler(
        enabled = showPlayer || player.mediaItemCount > 0 || returnToPlayerOnBack || showQueue || showAudioStudio
    ) {
        when {
            showQueue -> showQueue = false
            showAudioStudio && showDiagnostics -> showDiagnostics = false
            showAudioStudio -> showAudioStudio = false
            !showPlayer && player.mediaItemCount > 0 -> {
                showPlayer = true
                returnToPlayerOnBack = false
            }
            !showPlayer && returnToPlayerOnBack -> {
                showPlayer = true
                returnToPlayerOnBack = false
            }
            else -> context.findActivity()?.moveTaskToBack(true)
        }
    }

    fun invalidateQueueBuild() {
        queueBuildRequest++
        queueBuildJob?.cancel()
        queueBuildJob = null
    }

    fun playSongAtIndex(index: Int) {
        if (index !in songs.indices) return
        val selectedSongs = songs
        invalidateQueueBuild()
        val request = queueBuildRequest
        returnToPlayerOnBack = false
        showPlayer = true

        if (libraryQueueSource === selectedSongs) {
            playbackQueue = selectedSongs
            player.seekTo(index, 0L)
            player.play()
            currentIndex = index
            return
        }

        val currentLibraryIndex = libraryIndex
        queueBuildJob = coroutineScope.launch {
            val mediaItems = if (currentLibraryIndex.sourceSongs === selectedSongs) {
                currentLibraryIndex.mediaItems
            } else {
                buildMediaItems(selectedSongs)
            }
            if (request != queueBuildRequest || songs !== selectedSongs) return@launch
            playbackQueue = selectedSongs
            player.setMediaItems(mediaItems, index, 0L)
            libraryQueueSource = selectedSongs
            player.prepare()
            player.play()
            currentIndex = index
        }
    }

    fun playSong(song: Song) {
        val index = libraryIndex.songIndicesByUri[song.uri]
            ?.takeIf { songs.getOrNull(it)?.uri == song.uri }
            ?: songs.indexOfFirst { it.uri == song.uri }
        if (index >= 0) playSongAtIndex(index)
    }

    fun queueSongNext(song: Song) {
        invalidateQueueBuild()
        libraryQueueSource = null
        val oldCount = player.mediaItemCount
        val activeIndex = player.currentMediaItemIndex.takeIf { it in 0 until oldCount } ?: 0
        val insertAt = if (oldCount == 0) 0 else (activeIndex + 1).coerceIn(0, oldCount)
        if (oldCount == 0) {
            player.setMediaItem(song.toMediaItem())
            player.prepare()
            player.play()
            playbackQueue = listOf(song)
            currentIndex = 0
        } else {
            player.addMediaItem(insertAt, song.toMediaItem())
        }
    }

    fun playPlaylist(playlist: Playlist, startIndex: Int = 0) {
        invalidateQueueBuild()
        val request = queueBuildRequest
        val songsByUri = songByUri
        libraryQueueSource = null
        queueBuildJob = coroutineScope.launch {
            val tracks = withContext(Dispatchers.Default) {
                val resolutionContext = currentCoroutineContext()
                buildList {
                    playlist.songUris.forEachIndexed { index, uri ->
                        if (index % 128 == 0) resolutionContext.ensureActive()
                        songsByUri[uri]?.let(::add)
                    }
                }
            }
            if (request != queueBuildRequest || tracks.isEmpty()) return@launch
            val mediaItems = buildMediaItems(tracks)
            if (request != queueBuildRequest) return@launch
            val targetIndex = startIndex.coerceIn(0, tracks.lastIndex)
            playbackQueue = tracks
            player.setMediaItems(mediaItems, targetIndex, 0L)
            player.prepare()
            player.play()
            currentIndex = targetIndex
            returnToPlayerOnBack = false
            showQueue = false
            showPlayer = true
        }
    }

    fun saveCurrentQueueBookmark() {
        val mediaItems = (0 until player.mediaItemCount).map(player::getMediaItemAt)
        if (mediaItems.isEmpty()) return
        val name = queueBookmarkName.trim().take(128)
        if (name.isEmpty()) return
        val currentIndexSnapshot = player.currentMediaItemIndex
        val positionSnapshot = player.currentPosition.coerceAtLeast(0L)
        val shuffleSnapshot = player.shuffleModeEnabled
        val repeatSnapshot = player.repeatMode
        val savedAt = System.currentTimeMillis()
        queueBookmarkError = null
        coroutineScope.launch {
            val result = withContext(Dispatchers.IO) {
                val snapshotContext = currentCoroutineContext()
                val tracks = buildList {
                    mediaItems.forEachIndexed { index, item ->
                        if (index % 128 == 0) snapshotContext.ensureActive()
                        val uri = item.localConfiguration?.uri?.toString().orEmpty()
                        if (uri.isBlank()) return@forEachIndexed
                        val metadata = item.mediaMetadata
                        add(
                            PersistedTrack(
                                mediaId = item.mediaId, uri = uri,
                                title = metadata.title?.toString() ?: "Unknown title",
                                artist = metadata.artist?.toString() ?: "Unknown artist",
                                album = metadata.albumTitle?.toString() ?: "Unknown album",
                                artworkUri = metadata.artworkUri?.toString()
                            )
                        )
                    }
                }
                if (tracks.isEmpty()) return@withContext false to emptyList()
                val bookmark = QueueBookmark(
                    id = "$savedAt-${tracks.size}",
                    name = name,
                    tracks = tracks,
                    currentIndex = currentIndexSnapshot,
                    positionMs = positionSnapshot,
                    shuffleEnabled = shuffleSnapshot,
                    repeatMode = repeatSnapshot,
                    savedAtEpochMs = savedAt
                )
                val saved = queueBookmarkStore.save(bookmark)
                saved to if (saved) queueBookmarkStore.all() else emptyList()
            }
            if (result.first) {
                queueBookmarks = result.second
                queueBookmarkName = ""
                showSaveQueueDialog = false
            } else {
                queueBookmarkError = "Could not save bookmark. Check available storage and the bookmark limit."
            }
        }
    }

    fun restoreQueueBookmark(bookmark: QueueBookmark) {
        if (bookmark.tracks.isEmpty()) return
        invalidateQueueBuild()
        val request = queueBuildRequest
        libraryQueueSource = null
        queueBuildJob = coroutineScope.launch {
            val (restoredSongs, mediaItems) = withContext(Dispatchers.Default) {
                val conversionContext = currentCoroutineContext()
                val restoredSongs = ArrayList<Song>(bookmark.tracks.size)
                val mediaItems = ArrayList<MediaItem>(bookmark.tracks.size)
                bookmark.tracks.forEachIndexed { index, track ->
                    if (index % 128 == 0) conversionContext.ensureActive()
                    val song = Song(track.title, track.artist, track.album, track.uri, track.artworkUri)
                    restoredSongs.add(song)
                    mediaItems.add(song.toMediaItem())
                }
                restoredSongs to mediaItems
            }
            if (request != queueBuildRequest) return@launch
            val index = bookmark.currentIndex.coerceIn(0, mediaItems.lastIndex)
            player.setMediaItems(mediaItems, index, bookmark.positionMs.coerceAtLeast(0L))
            player.shuffleModeEnabled = bookmark.shuffleEnabled
            player.repeatMode = bookmark.repeatMode.coerceIn(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ALL)
            player.prepare()
            player.play()
            playbackQueue = restoredSongs
            currentIndex = index
            showQueue = false
            showPlayer = true
        }
    }

    val currentSong = playbackQueue.getOrNull(currentIndex)
    val lyricsPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val trackUri = currentSong?.uri
        if (uri != null && trackUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            preferences.edit().putString("lyrics_uri_${trackUri.hashCode()}", uri.toString()).apply()
            lyricsReloadKey++
        }
    }

    LaunchedEffect(currentSong?.uri, lyricOffsetMs, lyricsReloadKey) {
        embeddedLyrics = emptyList()
        unsyncedLyrics = null
        val source = currentSong?.uri ?: return@LaunchedEffect
        val savedSidecarUri = preferences.getString("lyrics_uri_${source.hashCode()}", null)?.let(Uri::parse)
        val sidecarUri = withContext(Dispatchers.IO) {
            savedSidecarUri ?: LyricsSidecarResolver.find(context, Uri.parse(source))
        }
        if (savedSidecarUri == null && sidecarUri != null) {
            preferences.edit().putString("lyrics_uri_${source.hashCode()}", sidecarUri.toString()).apply()
        }
        val raw = withContext(Dispatchers.IO) {
            sidecarUri?.let { uri -> LyricsSidecarResolver.readText(context, uri) }
        } ?: return@LaunchedEffect
        val parsed = withContext(Dispatchers.Default) {
            if (raw.trimStart().startsWith("<")) {
                TtmlLyricsParser.parse(raw, lyricOffsetMs)
            } else {
                LrcLyricsParser.parse(raw, lyricOffsetMs)
            }
        }
        if (parsed.isNotEmpty()) embeddedLyrics = parsed
        else unsyncedLyrics = raw.take(16_000).trim().takeIf { it.isNotEmpty() }
    }
    val albumArtwork = rememberAlbumArtwork(currentSong?.uri, currentSong?.artworkUri)
    fun openHub(destination: String) {
        when (destination) {
            "player" -> { returnToPlayerOnBack = false; showPlayer = true; showQueue = false; showAudioStudio = false }
            "library" -> { returnToPlayerOnBack = true; showPlayer = false; showQueue = false; showAudioStudio = false }
            "queue" -> { showPlayer = true; showQueue = true; showAudioStudio = false }
            "sound" -> { showPlayer = true; showAudioStudio = true; showDiagnostics = false; showQueue = false }
        }
    }
    var audioTechnicalInfo by remember(currentSong?.uri) { mutableStateOf<String?>(null) }
    LaunchedEffect(currentSong?.uri) {
        audioTechnicalInfo = currentSong?.uri?.let { source ->
            withContext(Dispatchers.IO) { readAudioTechnicalInfo(context, source) }
        }
    }

    MaterialTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = activePalette.background
        ) {
            Box(Modifier.fillMaxSize()) {
            if (showPlayer && currentSong == null) {
                Column(
                    modifier = Modifier.fillMaxSize()
                        .background(Color(0xFF090A0C))
                        .padding(horizontal = 26.dp, vertical = 22.dp)
                        .padding(bottom = 78.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(42.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "WALKMAN  ·  MUSIC PLAYER",
                            color = activePalette.accent,
                            style = MaterialTheme.typography.labelSmall,
                            letterSpacing = 1.3.sp
                        )
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            onClick = { returnToPlayerOnBack = true; showPlayer = false; showQueue = false; showAudioStudio = false },
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) { Text("LIBRARY", color = Color.White.copy(alpha = 0.82f)) }
                    }
                    Spacer(Modifier.weight(1f))
                    AuroraPlayerArtwork(
                        artwork = null,
                        title = "No track selected",
                        artist = "Open your library",
                        modifier = Modifier.size(252.dp),
                        accentColor = activePalette.accent,
                        secondaryColor = activePalette.secondary,
                        tertiaryColor = activePalette.tertiary
                    )
                    Spacer(Modifier.height(38.dp))
                    Text(
                        "WALKMAN  ·  READY",
                        color = activePalette.accent,
                        style = MaterialTheme.typography.labelSmall,
                        letterSpacing = 1.6.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        if (!hasPermission) "Music library access" else "No track selected",
                        color = Color.White,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Light
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (!hasPermission)
                            "Allow access to your local audio files to browse your collection."
                        else
                            "Choose an album, artist or track from your library to begin playback.",
                        color = Muted,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Spacer(Modifier.height(24.dp))
                    Button(
                        onClick = {
                            if (!hasPermission) permissionLauncher.launch(audioPermission)
                            else { returnToPlayerOnBack = true; showPlayer = false; showQueue = false; showAudioStudio = false }
                        },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(4.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = activePalette.accent,
                            contentColor = Color(0xFF080808)
                        )
                    ) {
                        Text(
                            if (!hasPermission) "ALLOW MUSIC LIBRARY ACCESS" else "OPEN MUSIC LIBRARY",
                            style = MaterialTheme.typography.labelLarge,
                            letterSpacing = 0.7.sp
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }
            } else if (showPlayer && currentSong != null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (showQueue || showAudioStudio) Modifier else Modifier)
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .padding(bottom = if (showQueue || showAudioStudio) 76.dp else 0.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (showQueue || showAudioStudio) {
                        Row(
                            modifier = Modifier.fillMaxWidth().height(34.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "WALKMAN  ·  NOW PLAYING",
                                color = activePalette.accent,
                                style = MaterialTheme.typography.labelSmall,
                                letterSpacing = 1.2.sp
                            )
                            Spacer(Modifier.weight(1f))
                            TextButton(
                                onClick = { lyricsPicker.launch(arrayOf("text/*", "application/xml", "application/ttml+xml")) },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                            ) { Text("LYRICS", color = Color.White.copy(alpha = 0.82f)) }
                            TextButton(
                                onClick = { showQueue = true; showAudioStudio = false },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) { Text("QUEUE", color = Color.White.copy(alpha = 0.82f)) }
                            TextButton(
                                onClick = { showAudioStudio = true; showQueue = false },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) { Text("SOUND", color = Color.White.copy(alpha = 0.82f)) }
                        }
                    }

                    if (showQueue) {
                        WalkmanSectionHeader(
                            eyebrow = "NOW PLAYING",
                            title = "Play queue",
                            detail = "${playbackQueue.size} TRACKS  ·  ${if (currentSong != null) "PLAYBACK ACTIVE" else "READY"}",
                            accent = activePalette.accent
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = {
                                    queueBookmarkError = null
                                    showQueueBookmarksDialog = true
                                }) {
                                    Text("SAVED  ${queueBookmarks.size}", color = Color.White.copy(alpha = 0.78f))
                                }
                                if (playbackQueue.isNotEmpty()) {
                                    TextButton(onClick = { queueBookmarkName = ""; showSaveQueueDialog = true }) {
                                        Text("SAVE", color = activePalette.accent)
                                    }
                                    TextButton(onClick = { invalidateQueueBuild(); player.play() }) {
                                        Text("PLAY ALL", color = activePalette.accent)
                                    }
                                }
                            }
                        }

                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(0.dp),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            itemsIndexed(playbackQueue) { index, song ->
                                val isCurrentTrack = index == currentIndex
                                val queueArtwork = rememberAlbumArtwork(song.uri, song.artworkUri)
                                WalkmanTrackRow(
                                    title = song.title,
                                    artist = song.artist,
                                    album = song.album,
                                    artwork = queueArtwork,
                                    accent = activePalette.accent,
                                    current = isCurrentTrack,
                                    indexLabel = (index + 1).toString(),
                                    onClick = {
                                        invalidateQueueBuild()
                                        player.seekTo(index, 0L)
                                        player.play()
                                    },
                                    trailing = {
                                        if (isCurrentTrack) {
                                            Text(
                                                "PLAYING",
                                                color = activePalette.accent,
                                                fontSize = 8.sp,
                                                letterSpacing = 0.8.sp,
                                                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
                                            )
                                        }
                                        TextButton(
                                            onClick = {
                                                if (index > 0 && player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) {
                                                    player.moveMediaItem(index, index - 1)
                                                }
                                            },
                                            enabled = index > 0 && player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS),
                                            contentPadding = PaddingValues(horizontal = 3.dp, vertical = 2.dp)
                                        ) { Text("↑", color = if (index > 0) Muted else Muted.copy(alpha = 0.25f)) }
                                        TextButton(
                                            onClick = {
                                                if (index < player.mediaItemCount - 1 && player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) {
                                                    player.moveMediaItem(index, index + 1)
                                                }
                                            },
                                            enabled = index < player.mediaItemCount - 1 && player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS),
                                            contentPadding = PaddingValues(horizontal = 3.dp, vertical = 2.dp)
                                        ) { Text("↓", color = if (index < player.mediaItemCount - 1) Muted else Muted.copy(alpha = 0.25f)) }
                                        TextButton(
                                            onClick = {
                                                if (player.mediaItemCount > 1 && player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) {
                                                    player.removeMediaItem(index)
                                                }
                                            },
                                            enabled = player.mediaItemCount > 1 && player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS),
                                            contentPadding = PaddingValues(horizontal = 3.dp, vertical = 2.dp)
                                        ) { Text("×", color = Color(0xFFB87B75)) }
                                    }
                                )
                                HorizontalDivider(color = Color.White.copy(alpha = 0.055f), modifier = Modifier.padding(start = 71.dp))
                            }
                        }
                        if (showSaveQueueDialog) {
                            AlertDialog(
                                onDismissRequest = { showSaveQueueDialog = false },
                                title = { Text("Save queue") },
                                text = {
                                    OutlinedTextField(
                                        value = queueBookmarkName,
                                        onValueChange = { queueBookmarkName = it.take(128) },
                                        label = { Text("Bookmark name") }, singleLine = true
                                    )
                                },
                                confirmButton = {
                                    TextButton(onClick = ::saveCurrentQueueBookmark,
                                        enabled = queueBookmarkName.isNotBlank() && player.mediaItemCount > 0) { Text("SAVE") }
                                },
                                dismissButton = { TextButton(onClick = { showSaveQueueDialog = false }) { Text("CANCEL") } }
                            )
                        }
                        if (showQueueBookmarksDialog) {
                            AlertDialog(
                                onDismissRequest = { showQueueBookmarksDialog = false },
                                title = { Text("Saved queues") },
                                text = {
                                    if (queueBookmarkError != null) {
                                        Text(queueBookmarkError.orEmpty(), color = Color(0xFFFF7777))
                                    }
                                    if (!queueBookmarksLoaded) Text("Loading saved queues…", color = Muted)
                                    else if (queueBookmarks.isEmpty()) Text("No saved queues yet.", color = Muted)
                                    else Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                                        queueBookmarks.forEach { bookmark ->
                                            Row(Modifier.fillMaxWidth().clickable {
                                                restoreQueueBookmark(bookmark)
                                                showQueueBookmarksDialog = false
                                            }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Column(Modifier.weight(1f)) {
                                                    Text(bookmark.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text("${bookmark.tracks.size} TRACKS  ·  ${formatTime(bookmark.positionMs)}", color = Muted, style = MaterialTheme.typography.labelSmall)
                                                }
                                                TextButton(onClick = {
                                                    coroutineScope.launch {
                                                        val deleted = withContext(Dispatchers.IO) {
                                                            queueBookmarkStore.delete(bookmark.id)
                                                        }
                                                        if (deleted) {
                                                            queueBookmarks = withContext(Dispatchers.IO) {
                                                                queueBookmarkStore.all()
                                                            }
                                                            queueBookmarkError = null
                                                        } else {
                                                            queueBookmarkError = "Could not delete bookmark."
                                                        }
                                                    }
                                                }) { Text("DELETE", color = Color(0xFFB87B75)) }
                                            }
                                            HorizontalDivider(color = Color.White.copy(alpha = 0.06f))
                                        }
                                    }
                                },
                                confirmButton = { TextButton(onClick = { showQueueBookmarksDialog = false }) { Text("CLOSE") } }
                            )
                        }
                    } else if (showAudioStudio && showDiagnostics) {
                        Column(modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 2.dp)) {
                            AudioDiagnosticsPanel(isPlaying = isPlaying, accentColor = activePalette.accent)
                            Spacer(Modifier.height(12.dp))
                            TextButton(onClick = { showDiagnostics = false }) { Text("← BACK TO SOUND", color = activePalette.accent) }
                        }
                    } else if (showAudioStudio) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                        ) {
                        Text(
                            "EQUALIZER & AUDIO STUDIO",
                            color = activePalette.accent,
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            audioEffectMessage,
                            color = Muted,
                            style = MaterialTheme.typography.bodySmall
                        )

                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = { showDiagnostics = true }) { Text("SIGNAL DIAGNOSTICS  →", color = activePalette.accent) }
                        Spacer(Modifier.height(8.dp))

                        Text("APPEARANCE PALETTE", color = activePalette.accent,
                            style = MaterialTheme.typography.titleMedium)
                        Text("Choose a restrained accent for the player and EQ graph.",
                            color = Muted, style = MaterialTheme.typography.bodySmall)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            AuroraPalettes.all.forEach { palette ->
                                FilterChip(
                                    selected = paletteId == palette.id,
                                    onClick = { paletteId = palette.id },
                                    label = { Text(palette.name, maxLines = 1,
                                        style = MaterialTheme.typography.labelSmall) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = palette.accent.copy(alpha = 0.20f),
                                        selectedLabelColor = palette.accent,
                                        labelColor = Muted
                                    )
                                )
                            }
                        }

                        Aurora31BandEqPanel(
                            settings = AuroraDspRuntime.settings,
                            preferences = preferences,
                            eqEnabled = graphicEqEnabled,
                            accentColor = activePalette.accent,
                            onEqEnabledChange = { enabled ->
                                graphicEqEnabled = enabled
                                if (enabled) equalizerEnabled = false
                                AuroraDspRuntime.settings.update {
                                    it.copy(graphicEqEnabled = enabled)
                                }
                                preferences.edit()
                                    .putBoolean("dsp_eq_enabled", enabled)
                                    .apply()
                            },
                            onDirectSourceChange = { enabled ->
                                directSourceEnabled = enabled
                                AuroraDspRuntime.settings.update { it.copy(enabled = !enabled) }
                                preferences.edit().putBoolean("direct_source_enabled", enabled)
                                    .putBoolean("dsp_enabled", !enabled).apply()
                            }
                        )

                        Spacer(Modifier.height(12.dp))

                        ParametricEqPanel(
                            settings = AuroraDspRuntime.settings,
                            preferences = preferences,
                            accentColor = activePalette.accent
                        )

                        Spacer(Modifier.height(16.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("DEVICE EQUALIZER", color = Color.White)
                            Switch(
                                checked = equalizerEnabled,
                                enabled = !directSourceEnabled,
                                onCheckedChange = { enabled ->
                                    equalizerEnabled = enabled
                                    if (enabled) {
                                        graphicEqEnabled = false
                                        AuroraDspRuntime.settings.update {
                                            it.copy(graphicEqEnabled = false)
                                        }
                                        preferences.edit()
                                            .putBoolean("dsp_eq_enabled", false)
                                            .apply()
                                    }
                                }
                            )
                        }

                        if (equalizerBandLevels.isEmpty()) {
                            Text(
                                "Equalizer bands will appear when your device provides an active audio session.",
                                color = Muted
                            )
                        } else {
                            Column(Modifier.fillMaxWidth()) {
                                equalizerBandLevels.forEachIndexed { index, level ->
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)
                                    ) {
                                        val frequency = equalizerBandFrequencies.getOrNull(index) ?: 0
                                        val frequencyLabel = if (frequency >= 1000000) {
                                            "%.1f kHz".format(frequency / 1000000f)
                                        } else {
                                            "${frequency / 1000} Hz"
                                        }

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(frequencyLabel, color = Color.White)
                                            Text("%.1f dB".format(level), color = activePalette.accent)
                                        }

                                        Slider(
                                            value = level.coerceIn(equalizerMinLevel, equalizerMaxLevel),
                                            onValueChange = { newValue ->
                                                val updated = equalizerBandLevels.toMutableList()
                                                updated[index] = newValue
                                                equalizerBandLevels = updated
                                                try {
                                                    equalizerEffect?.setBandLevel(
                                                        index.toShort(),
                                                        (newValue * 100).toInt().toShort()
                                                    )
                                                } catch (_: Exception) {}
                                                preferences.edit()
                                                    .putString(
                                                        "eq_band_levels",
                                                        updated.joinToString(",")
                                                    ).apply()
                                            },
                                            valueRange = equalizerMinLevel..equalizerMaxLevel,
                                            enabled = equalizerEnabled && !directSourceEnabled,
                                            colors = SliderDefaults.colors(
                                                thumbColor = activePalette.accent,
                                                activeTrackColor = activePalette.accent
                                            )
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = activePalette.panel)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("BASS BOOST", color = Color.White)
                            Switch(
                                checked = bassBoostEnabled,
                                enabled = !directSourceEnabled,
                                onCheckedChange = { bassBoostEnabled = it }
                            )
                        }
                        Slider(
                            value = bassBoostStrength,
                            onValueChange = { bassBoostStrength = it },
                            valueRange = 0f..1000f,
                            enabled = bassBoostEnabled && !directSourceEnabled
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("VIRTUALIZER", color = Color.White)
                            Switch(
                                checked = virtualizerEnabled,
                                enabled = !directSourceEnabled,
                                onCheckedChange = { virtualizerEnabled = it }
                            )
                        }
                        Slider(
                            value = virtualizerStrength,
                            onValueChange = { virtualizerStrength = it },
                            valueRange = 0f..1000f,
                            enabled = virtualizerEnabled && !directSourceEnabled
                        )

                        Text("DEVICE EQ PRESETS", color = activePalette.accent)
                        if (equalizerPresetNames.isEmpty()) {
                            Text("No system presets reported by this device.", color = Muted)
                        } else {
                            equalizerPresetNames.forEachIndexed { index, name ->
                                TextButton(
                                    enabled = !directSourceEnabled,
                                    onClick = {
                                        try {
                                            equalizerEffect?.usePreset(index.toShort())
                                            equalizerBandLevels = equalizerBandLevels.indices.map { band ->
                                                (equalizerEffect?.getBandLevel(band.toShort()) ?: 0) / 100f
                                            }
                                        } catch (_: Exception) {}
                                    }
                                ) {
                                    Text(name, color = Color.White)
                                }
                            }
                        }

                        TextButton(
                            enabled = !directSourceEnabled,
                            onClick = {
                                equalizerBandLevels = equalizerBandLevels.map { 0f }
                                equalizerBandLevels.forEachIndexed { index, _ ->
                                    try {
                                        equalizerEffect?.setBandLevel(index.toShort(), 0)
                                    } catch (_: Exception) {}
                                }
                                try { equalizerEffect?.usePreset(0) } catch (_: Exception) {}
                            }
                        ) {
                            Text("RESET EQUALIZER", color = activePalette.accent)
                        }

                        HorizontalDivider(color = activePalette.panel)
                        Text("REPLAYGAIN NORMALIZATION", color = activePalette.accent)
                        Text(
                            "Match track or album loudness with peak protection. Direct Source bypasses all Velora processing.",
                            color = Muted,
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ReplayGainMode.values().forEach { mode ->
                                FilterChip(
                                    selected = replayGainMode == mode,
                                    onClick = {
                                        replayGainMode = mode
                                        preferences.edit().putString("replay_gain_mode", mode.name).apply()
                                        context.startService(
                                            Intent(context, AuroraPlaybackService::class.java)
                                                .setAction(AuroraPlaybackService.ACTION_SET_REPLAY_GAIN)
                                                .putExtra(AuroraPlaybackService.EXTRA_REPLAY_GAIN_MODE, mode.name)
                                        )
                                    },
                                    label = { Text(mode.name) }
                                )
                            }
                        }
                        HorizontalDivider(color = activePalette.panel)
                        Text("WALKMAN DECK SOUNDS", color = activePalette.accent)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Tactile transport feedback", color = Color.White)
                                Text("Soft cassette and button sounds; separate from music.", color = Muted, style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(checked = uiSfxEnabled, onCheckedChange = {
                                uiSfxEnabled = it
                                soundEngine.setEnabled(it)
                            })
                        }
                        Text("SOUND LEVEL", color = Muted, style = MaterialTheme.typography.labelSmall)
                        Slider(
                            value = uiSfxVolume,
                            onValueChange = {
                                uiSfxVolume = it
                                soundEngine.setVolume(it)
                            },
                            valueRange = 0.05f..0.55f,
                            enabled = uiSfxEnabled
                        )

                        BluetoothAudioRoutePanel(
                            accentColor = activePalette.accent
                        )

                        Spacer(Modifier.height(12.dp))

                        TextButton(onClick = { showAudioStudio = false }) {
                            Text("← BACK TO PLAYER", color = activePalette.accent)
                        }
                        }
                    } else {
                        com.aurora.audio.ui.FoldmanPlayerSurface(
                            title = currentSong.title,
                            artist = currentSong.artist,
                            album = currentSong.album,
                            artwork = albumArtwork,
                            isPlaying = isPlaying,
                            accent = activePalette.accent,
                            onStop = { invalidateQueueBuild(); soundEngine.play(WalkmanSfx.DECK_LATCH); player.pause(); player.seekTo(0L) },
                            onRewind = { invalidateQueueBuild(); soundEngine.play(WalkmanSfx.TRANSPORT); player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L)) },
                            onPlayPause = {
                                invalidateQueueBuild()
                                soundEngine.play(WalkmanSfx.DECK_LATCH)
                                if (player.isPlaying) player.pause() else player.play()
                            },
                            onFastForward = { invalidateQueueBuild(); soundEngine.play(WalkmanSfx.TRANSPORT); player.seekTo((player.currentPosition + 10_000L).coerceAtMost(player.duration.coerceAtLeast(0L))) },
                            onPrevious = { invalidateQueueBuild(); soundEngine.play(WalkmanSfx.TRANSPORT); player.seekToPreviousMediaItem() },
                            onNext = { invalidateQueueBuild(); soundEngine.play(WalkmanSfx.TRANSPORT); player.seekToNextMediaItem() }
                        )

                        Spacer(Modifier.height(8.dp))
                        OpenWalkmanSeekTimeline(
                            positionFraction = sliderPosition,
                            elapsedLabel = formatTime(position),
                            queueLabel = "${(currentIndex + 1).coerceAtLeast(1)} / ${playbackQueue.size.coerceAtLeast(1)}",
                            durationLabel = formatTime(duration),
                            accent = activePalette.accent,
                            muted = Muted,
                            onProgressChange = { sliderPosition = it },
                            onDraggingChange = { dragging = it },
                            onSeek = { fraction ->
                                if (duration > 0L) {
                                    invalidateQueueBuild()
                                    soundEngine.play(WalkmanSfx.TRANSPORT)
                                    player.seekTo((fraction * duration).toLong())
                                }
                            },
                            onQueueClick = { showQueue = true; showAudioStudio = false }
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { lyricsPicker.launch(arrayOf("text/*", "application/xml", "application/ttml+xml")) }) {
                                Text("LYRICS", color = activePalette.accent)
                            }
                            TextButton(onClick = { showQueue = true; showAudioStudio = false }) {
                                Text("PLAY QUEUE", color = activePalette.accent)
                            }
                            TextButton(onClick = { showAudioStudio = true; showQueue = false }) {
                                Text("SOUND", color = activePalette.accent)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = {
                                shuffle = !shuffle
                                player.shuffleModeEnabled = shuffle
                            }) { Text(if (shuffle) "SHUFFLE ON" else "SHUFFLE", color = if (shuffle) activePalette.accent else Muted) }
                            TextButton(onClick = {
                                repeatMode = when (repeatMode) {
                                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                                    else -> Player.REPEAT_MODE_OFF
                                }
                                player.repeatMode = repeatMode
                            }) {
                                Text(
                                    when (repeatMode) {
                                        Player.REPEAT_MODE_ALL -> "REPEAT ALL"
                                        Player.REPEAT_MODE_ONE -> "REPEAT ONE"
                                        else -> "REPEAT OFF"
                                    },
                                    color = if (repeatMode == Player.REPEAT_MODE_OFF) Muted else activePalette.accent
                                )
                            }
                            IconButton(onClick = {
                                favouriteSongs = if (currentSong.uri in favouriteSongs) favouriteSongs - currentSong.uri else favouriteSongs + currentSong.uri
                                preferences.edit().putStringSet("favourite_songs", favouriteSongs.toSet()).apply()
                            }) {
                                Text(if (currentSong.uri in favouriteSongs) "♥" else "♡", color = activePalette.accent)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = {
                                sleepTimerMinutes = when (sleepTimerMinutes) {
                                    0 -> 15
                                    15 -> 30
                                    30 -> 60
                                    else -> 0
                                }
                                context.startService(
                                    Intent(context, AuroraPlaybackService::class.java)
                                        .setAction(AuroraPlaybackService.ACTION_SET_SLEEP_TIMER)
                                        .putExtra(AuroraPlaybackService.EXTRA_SLEEP_MINUTES, sleepTimerMinutes)
                                )
                            }) {
                                Text(
                                    if (sleepTimerMinutes == 0) "SLEEP OFF" else "SLEEP ${sleepTimerMinutes} MIN",
                                    color = if (sleepTimerMinutes == 0) Muted else activePalette.accent
                                )
                            }
                            TextButton(onClick = {
                                val speeds = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
                                val current = player.playbackParameters.speed
                                val next = speeds.firstOrNull { it > current + 0.01f } ?: speeds.first()
                                player.setPlaybackSpeed(next)
                                playbackSpeed = next
                            }) {
                                Text("SPEED ${"%.2gx".format(playbackSpeed)}", color = activePalette.accent)
                            }
                        }
                        Text(
                            audioTechnicalInfo ?: "LOCAL AUDIO",
                            modifier = Modifier.fillMaxWidth(),
                            color = Muted,
                            fontSize = 9.sp,
                            letterSpacing = 1.1.sp
                        )

                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 20.dp, vertical = 16.dp)
                        .padding(bottom = 76.dp)
                ) {
                    WalkmanSectionHeader(
                        eyebrow = "WALKMAN  ·  MUSIC LIBRARY",
                        title = "Your collection",
                        detail = "${songs.size} TRACKS  ·  $artistCount ARTISTS  ·  $albumCount ALBUMS",
                        accent = activePalette.accent
                    ) {
                        if (currentSong != null) {
                            TextButton(
                                onClick = {
                                    showPlayer = true
                                    returnToPlayerOnBack = false
                                    showQueue = false
                                    showAudioStudio = false
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp)
                            ) { Text("PLAYER  ‹", color = activePalette.accent, maxLines = 1) }
                        }
                    }

                    Spacer(Modifier.height(20.dp))

                    if (!hasPermission) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp)
                                .background(Color(0xFF151619), RoundedCornerShape(6.dp))
                                .border(
                                    1.dp,
                                    Brush.linearGradient(
                                        listOf(
                                            Color.White.copy(alpha = 0.28f),
                                            activePalette.accent.copy(alpha = 0.36f),
                                            Color.White.copy(alpha = 0.07f)
                                        )
                                    ),
                                    RoundedCornerShape(3.dp)
                                )
                                .padding(20.dp),
                            horizontalAlignment = Alignment.Start
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(58.dp)
                                    .background(
                                        Brush.linearGradient(
                                            listOf(
                                                activePalette.accent.copy(alpha = 0.30f),
                                                activePalette.secondary.copy(alpha = 0.14f)
                                            )
                                        ),
                                        RoundedCornerShape(3.dp)
                                    )
                                    .border(
                                        1.dp,
                                        Color.White.copy(alpha = 0.18f),
                                        RoundedCornerShape(20.dp)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "♫",
                                    color = Color.White,
                                    style = MaterialTheme.typography.headlineLarge
                                )
                            }
                            Spacer(Modifier.height(20.dp))
                            Text(
                                "Your music, organised.",
                                color = Color.White,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Light
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Give Velora access to your audio library so it can organise your songs, show album artwork and build your playback queue.",
                                color = Color(0xFFD1DCF0),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Spacer(Modifier.height(18.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("✓", color = activePalette.secondary)
                                Spacer(Modifier.width(9.dp))
                                Text("Local music library only", color = Color.White,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("✓", color = activePalette.secondary)
                                Spacer(Modifier.width(9.dp))
                                Text("Your files stay on your device", color = Color.White,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            Spacer(Modifier.height(22.dp))
                            Button(
                                onClick = {
                                    permissionLauncher.launch(audioPermission)
                                },
                                modifier = Modifier.fillMaxWidth().height(54.dp),
                                shape = RoundedCornerShape(3.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = activePalette.accent,
                                    contentColor = Color(0xFF09111F)
                                )
                            ) {
                                Text(
                                    "Continue to music library",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "You can change this permission anytime in Android Settings.",
                                color = Muted,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    } else if (loading) {
                        CircularProgressIndicator(color = activePalette.accent)
                    } else if (libraryIndex.sourceSongs !== songs) {
                        CircularProgressIndicator(color = activePalette.accent)
                    } else if (libraryLoadError != null && songs.isEmpty()) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(libraryLoadError.orEmpty(), color = Color(0xFFFF7777))
                            TextButton(onClick = { libraryScanRetry++ }) {
                                Text("RETRY LIBRARY SCAN", color = activePalette.accent)
                            }
                        }
                    } else if (folderScanError != null && songs.isEmpty()) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(folderScanError.orEmpty(), color = Color(0xFFFF7777))
                            TextButton(onClick = {
                                pendingFolderScans = selectedAudioFolders.mapNotNull {
                                    runCatching { Uri.parse(it) }.getOrNull()
                                }
                            }) {
                                Text("RETRY FOLDER SCAN", color = activePalette.accent)
                            }
                            OutlinedButton(onClick = { audioFolderPicker.launch(null) }) {
                                Text("ADD AUDIO FOLDER")
                            }
                        }
                    } else if (songs.isEmpty()) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("No music files found on your device.", color = Color.White)
                            OutlinedButton(onClick = { audioFolderPicker.launch(null) }) {
                                Text("ADD AUDIO FOLDER")
                            }
                            if (selectedAudioFolders.isNotEmpty()) {
                                TextButton(onClick = {
                                    pendingFolderScans = selectedAudioFolders.mapNotNull {
                                        runCatching { Uri.parse(it) }.getOrNull()
                                    }
                                }) {
                                    Text("RESCAN FOLDERS", color = activePalette.accent)
                                }
                            }
                        }
                    } else {
                        val filteredSongs = libraryContent.filteredSongs

                        Text("${filteredSongs.size} OF ${songs.size} TRACKS", color = Muted, style = MaterialTheme.typography.labelSmall, letterSpacing = 1.sp)

                        Spacer(Modifier.height(12.dp))

                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(58.dp),
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = Color.White
                            ),
                            placeholder = {
                                Text(
                                    "Search songs, artists, albums",
                                    color = Muted.copy(alpha = 0.95f)
                                )
                            },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Text(
                                            "×",
                                            color = activePalette.accent,
                                            style = MaterialTheme.typography.titleLarge
                                        )
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(6.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                cursorColor = activePalette.accent,
                                focusedBorderColor = activePalette.accent,
                                unfocusedBorderColor = Color.White.copy(alpha = 0.28f),
                                focusedContainerColor = Panel,
                                unfocusedContainerColor = Panel,
                                focusedPlaceholderColor = Muted,
                                unfocusedPlaceholderColor = Muted.copy(alpha = 0.9f),
                                selectionColors = androidx.compose.foundation.text.selection.TextSelectionColors(
                                    handleColor = activePalette.accent,
                                    backgroundColor = activePalette.accent.copy(alpha = 0.32f)
                                )
                            )
                        )

                        Spacer(Modifier.height(12.dp))

                        WalkmanCategorySelector(
                            categories = listOf("Songs", "Albums", "Artists", "Genres", "Favourites", "Playlists", "Lossless", "DSD", "Compressed"),
                            selected = libraryTab,
                            accent = activePalette.accent,
                            onSelect = { tab ->
                                libraryTab = tab
                                selectedLibraryGroup = null
                                searchQuery = ""
                            }
                        )
                        playlistOperationError?.let {
                            Text(it, color = Color(0xFFFF7777), style = MaterialTheme.typography.bodySmall)
                        }
                        libraryLoadError?.let {
                            Text(it, color = Color(0xFFFF7777), style = MaterialTheme.typography.bodySmall)
                        }

                        Spacer(Modifier.height(12.dp))

                        val visibleSongs = remember(filteredSongs, libraryTab, selectedLibraryGroup) {
                            when (libraryTab) {
                                "Albums" -> filteredSongs.filter {
                                    selectedLibraryGroup == null ||
                                        it.value.album == selectedLibraryGroup
                                }
                                "Artists" -> filteredSongs.filter {
                                    selectedLibraryGroup == null ||
                                        it.value.artist == selectedLibraryGroup
                                }
                                "Genres" -> filteredSongs.filter {
                                    selectedLibraryGroup == null ||
                                        LibraryCollections.genreKey(it.value.genre) == selectedLibraryGroup
                                }
                                "Playlists" -> emptyList()
                                else -> filteredSongs
                            }
                        }

                        val libraryGroupSummaries = libraryContent.groupSummaries
                        val libraryGroups = libraryContent.groups

                        val activePlaylist = playlists.firstOrNull {
                            it.name == selectedPlaylist
                        }
                        val activePlaylistSongs = remember(activePlaylist, songByUri) {
                            activePlaylist?.songUris?.mapNotNull(songByUri::get) ?: emptyList()
                        }

                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentPadding = PaddingValues(bottom = 12.dp)
                        ) {
                            item {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { audioFolderPicker.launch(null) },
                                        modifier = Modifier.weight(1f)
                                    ) { Text("ADD AUDIO FOLDER", maxLines = 1) }
                                    OutlinedButton(
                                        onClick = {
                                            pendingFolderScans = selectedAudioFolders.mapNotNull {
                                                runCatching { Uri.parse(it) }.getOrNull()
                                            }
                                        },
                                        enabled = selectedAudioFolders.isNotEmpty() && !loading,
                                        modifier = Modifier.weight(1f)
                                    ) { Text("RESCAN FOLDERS", maxLines = 1) }
                                }
                                folderScanError?.let {
                                    Text(
                                        it,
                                        modifier = Modifier.padding(top = 6.dp),
                                        color = Color(0xFFFF7777),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                            if (libraryTab == "Playlists") {
                                item {
                                    Button(
                                        onClick = {
                                            newPlaylistName = ""
                                            showCreatePlaylist = true
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("+ CREATE PLAYLIST")
                                    }
                                }
                                item {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = { exportM3uLauncher.launch("Velora-Playlist.m3u8") },
                                            modifier = Modifier.weight(1f)
                                        ) { Text("EXPORT M3U8", maxLines = 1) }
                                        OutlinedButton(
                                            onClick = { importM3uLauncher.launch(arrayOf("audio/x-mpegurl", "application/vnd.apple.mpegurl", "text/plain", "*/*")) },
                                            modifier = Modifier.weight(1f)
                                        ) { Text("IMPORT M3U8", maxLines = 1) }
                                    }
                                }

                                if (selectedPlaylist == null) {
                                    if (playlists.isEmpty()) {
                                        item {
                                            WalkmanEmptyLibraryState(
                                                title = "No playlists yet",
                                                detail = "Create a playlist to keep your favourite tracks together.",
                                                accent = activePalette.accent,
                                                glyph = "▤"
                                            )
                                        }
                                    }
                                    itemsIndexed(playlists) { _, playlist ->
                                        WalkmanCollectionRow(
                                            title = playlist.name,
                                            subtitle = "${playlist.songUris.size} TRACKS  ·  LOCAL PLAYLIST",
                                            artwork = null,
                                            accent = activePalette.accent,
                                            glyph = "▤",
                                            onClick = { selectedPlaylist = playlist.name },
                                            trailing = {
                                                TextButton(
                                                    onClick = {
                                                        playlistToRename = playlist.name
                                                        newPlaylistName = playlist.name
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 5.dp, vertical = 3.dp)
                                                ) { Text("EDIT", color = activePalette.accent, fontSize = 10.sp) }
                                                TextButton(
                                                    onClick = { playlistToDelete = playlist.name },
                                                    contentPadding = PaddingValues(horizontal = 5.dp, vertical = 3.dp)
                                                ) { Text("×", color = Color(0xFFB87B75), fontSize = 17.sp) }
                                            }
                                        )
                                    }
                                } else {
                                    item {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            TextButton(
                                                onClick = { selectedPlaylist = null }
                                            ) {
                                                Text("← PLAYLISTS", color = activePalette.accent)
                                            }
                                            Spacer(Modifier.weight(1f))
                                            Button(
                                                onClick = {
                                                    activePlaylist?.let {
                                                        playPlaylist(it)
                                                    }
                                                },
                                                enabled = activePlaylistSongs.isNotEmpty()
                                            ) {
                                                Text("PLAY ALL")
                                            }
                                        }
                                    }

                                    item {
                                        val playlistFirst = activePlaylistSongs.firstOrNull()
                                        val playlistArtwork = rememberAlbumArtwork(playlistFirst?.uri, playlistFirst?.artworkUri)
                                        WalkmanCollectionHero(
                                            title = activePlaylist?.name ?: "Playlist",
                                            subtitle = "${activePlaylistSongs.size} TRACKS  ·  PLAYLIST",
                                            artwork = playlistArtwork,
                                            accent = activePalette.accent,
                                            glyph = "▤",
                                            onPlay = { activePlaylist?.let { playPlaylist(it) } },
                                            enabled = activePlaylistSongs.isNotEmpty()
                                        )
                                    }
                                    itemsIndexed(activePlaylistSongs) { index, song ->
                                        val artwork = rememberAlbumArtwork(song.uri, song.artworkUri)
                                        WalkmanTrackRow(
                                            title = song.title,
                                            artist = song.artist,
                                            album = song.album,
                                            artwork = artwork,
                                            accent = activePalette.accent,
                                            current = song.uri == currentSong?.uri,
                                            indexLabel = (index + 1).toString(),
                                            onClick = { activePlaylist?.let { playPlaylist(it, index) } },
                                            trailing = {
                                                TextButton(
                                                    onClick = {
                                                        playlists = playlists.map { playlist ->
                                                            if (playlist.name == selectedPlaylist) {
                                                                playlist.copy(songUris = playlist.songUris.filterNot { it == song.uri })
                                                            } else playlist
                                                        }
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 3.dp)
                                                ) { Text("×", color = Color(0xFFB87B75), fontSize = 17.sp) }
                                            }
                                        )
                                        HorizontalDivider(color = activePalette.panel.copy(alpha = 0.72f))
                                    }
                                }
                            } else if ((libraryTab == "Albums" || libraryTab == "Artists" || libraryTab == "Genres") && selectedLibraryGroup == null) {
                                itemsIndexed(libraryGroups, key = { _, group -> group }) { _, group ->
                                    val summary = libraryGroupSummaries[group]
                                    val groupSong = summary?.firstSong
                                    val groupArtwork = rememberAlbumArtwork(groupSong?.uri, groupSong?.artworkUri)
                                    WalkmanCollectionRow(
                                        title = group,
                                        subtitle = "${summary?.trackCount ?: 0} ${if (summary?.trackCount == 1) "TRACK" else "TRACKS"}  ·  ${when (libraryTab) { "Albums" -> "ALBUM"; "Artists" -> "ARTIST"; else -> "GENRE" }}",
                                        artwork = groupArtwork,
                                        accent = activePalette.accent,
                                        glyph = if (libraryTab == "Artists") group.take(1).uppercase() else "♫",
                                        circularArtwork = libraryTab == "Artists",
                                        onClick = { selectedLibraryGroup = group }
                                    )
                                }
                            } else {
                                if (selectedLibraryGroup != null) {
                                    item {
                                        TextButton(
                                            onClick = { selectedLibraryGroup = null }
                                        ) {
                                            Text("← Back to ${libraryTab}")
                                        }
                                    }
                                }

                                if (selectedLibraryGroup != null) {
                                    item {
                                        val detailSong = visibleSongs.firstOrNull()?.value
                                        val detailArtwork = rememberAlbumArtwork(detailSong?.uri, detailSong?.artworkUri)
                                        WalkmanCollectionHero(
                                            title = selectedLibraryGroup ?: "",
                                            subtitle = "${visibleSongs.size} TRACKS  ·  ${libraryTab.removeSuffix("s").uppercase()} COLLECTION",
                                            artwork = detailArtwork,
                                            accent = activePalette.accent,
                                            glyph = if (libraryTab == "Artists") selectedLibraryGroup?.take(1)?.uppercase() ?: "♪" else "♫",
                                            onPlay = { visibleSongs.firstOrNull()?.value?.let { playSong(it) } },
                                            enabled = visibleSongs.isNotEmpty()
                                        )
                                    }
                                }
                                itemsIndexed(visibleSongs, key = { _, indexedSong -> indexedSong.value.uri }) { _, indexedSong ->
                                    val song = indexedSong.value
                                    val songArtwork = rememberAlbumArtwork(song.uri, song.artworkUri)

                                    WalkmanTrackRow(
                                        title = song.title,
                                        artist = song.artist,
                                        album = song.album,
                                        artwork = songArtwork,
                                        accent = activePalette.accent,
                                        current = song.uri == currentSong?.uri,
                                        highlightQuery = searchQuery,
                                        onClick = { playSong(song) },
                                        trailing = {
                                            TextButton(
                                                onClick = { queueSongNext(song) },
                                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                                            ) { Text("NEXT", color = activePalette.accent, fontSize = 9.sp) }
                                            TextButton(
                                                onClick = { songToAddToPlaylist = song },
                                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                                            ) { Text("+", color = Muted) }
                                            TextButton(
                                                onClick = {
                                                    favouriteSongs = if (song.uri in favouriteSongs) favouriteSongs - song.uri else favouriteSongs + song.uri
                                                    preferences.edit().putStringSet("favourite_songs", favouriteSongs.toSet()).apply()
                                                },
                                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                                            ) {
                                                Text(
                                                    if (song.uri in favouriteSongs) "♥" else "♡",
                                                    color = if (song.uri in favouriteSongs) activePalette.accent else Muted
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                        }
                        if (currentSong != null) {
                            var miniDrag by remember { mutableFloatStateOf(0f) }
                            Row(
                                Modifier.fillMaxWidth()
                                    .background(Brush.linearGradient(listOf(activePalette.panel, activePalette.panel)), RoundedCornerShape(3.dp))
                                    .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(3.dp))
                                    .pointerInput(currentIndex, playbackQueue.size) {
                                        detectHorizontalDragGestures(
                                            onDragEnd = {
                                                if (miniDrag < -42f) {
                                                    invalidateQueueBuild()
                                                    player.seekToNextMediaItem()
                                                } else if (miniDrag > 42f) {
                                                    invalidateQueueBuild()
                                                    player.seekToPreviousMediaItem()
                                                }
                                                miniDrag = 0f
                                            },
                                            onHorizontalDrag = { change, amount -> change.consume(); miniDrag += amount }
                                        )
                                    }
                                    .clickable { showPlayer = true; showQueue = false; showAudioStudio = false }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val miniArtwork = rememberAlbumArtwork(currentSong.uri, currentSong.artworkUri)
                                Box(
                                    Modifier.size(42.dp).background(Color(0xFF090A0C), RoundedCornerShape(2.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (miniArtwork != null) {
                                        Image(
                                            bitmap = miniArtwork.asImageBitmap(),
                                            contentDescription = "Current track artwork",
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop
                                        )
                                    } else Text("♫", color = activePalette.accent)
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(currentSong.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(currentSong.artist, color = Muted, maxLines = 1, style = MaterialTheme.typography.labelSmall)
                                    Spacer(Modifier.height(5.dp))
                                    Box(Modifier.fillMaxWidth().height(2.dp).background(Color.White.copy(alpha = 0.10f))) {
                                        Box(
                                            Modifier.fillMaxWidth(sliderPosition.coerceIn(0f, 1f))
                                                .height(2.dp).background(activePalette.accent)
                                        )
                                    }
                                }
                                IconButton(onClick = {
                                    invalidateQueueBuild()
                                    soundEngine.play(WalkmanSfx.DECK_LATCH)
                                    if (player.isPlaying) player.pause() else player.play()
                                }) {
                                    Text(if (isPlaying) "Ⅱ" else "▶", color = activePalette.accent)
                                }
                                IconButton(onClick = {
                                    invalidateQueueBuild()
                                    soundEngine.play(WalkmanSfx.TRANSPORT)
                                    player.seekToNextMediaItem()
                                }) { Text("⏭", color = Color.White) }
                            }
                        }
                    }
                }
            }
            if ((currentSong != null || showPlayer) && (!showPlayer || showQueue || showAudioStudio)) {
                WalkmanBottomNavigation(
                    destinations = listOf(
                        WalkmanDestination("player", "PLAYER", "◖"),
                        WalkmanDestination("library", "LIBRARY", "▤"),
                        WalkmanDestination("queue", "QUEUE", "≡"),
                        WalkmanDestination("sound", "SOUND", "◉")
                    ),
                    selectedId = when {
                        showQueue -> "queue"
                        showAudioStudio -> "sound"
                        showPlayer -> "player"
                        else -> "library"
                    },
                    accent = activePalette.accent,
                    onSelect = ::openHub
                )
            }
            }

            if (showCreatePlaylist) {
                AlertDialog(
                    onDismissRequest = {
                        showCreatePlaylist = false
                        newPlaylistName = ""
                    },
                    title = { Text("Create playlist") },
                    text = {
                        OutlinedTextField(
                            value = newPlaylistName,
                            onValueChange = { newPlaylistName = it },
                            label = { Text("Playlist name") },
                            singleLine = true
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                val name = newPlaylistName.trim()
                                if (name.isNotEmpty() &&
                                    playlists.none { it.name.equals(name, true) }
                                ) {
                                    val song = songToAddToPlaylist
                                    playlists = playlists + Playlist(
                                        name,
                                        song?.let { listOf(it.uri) } ?: emptyList()
                                    )
                                }
                                showCreatePlaylist = false
                                newPlaylistName = ""
                                songToAddToPlaylist = null
                            }
                        ) {
                            Text("CREATE")
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = {
                                showCreatePlaylist = false
                                newPlaylistName = ""
                            }
                        ) {
                            Text("CANCEL")
                        }
                    }
                )
            }

            if (songToAddToPlaylist != null && !showCreatePlaylist) {
                AlertDialog(
                    onDismissRequest = { songToAddToPlaylist = null },
                    title = { Text("Add to playlist") },
                    text = {
                        Column {
                            if (playlists.isEmpty()) {
                                Text("Create your first playlist to add this song.")
                            } else {
                                playlists.forEach { playlist ->
                                    TextButton(
                                        onClick = {
                                            val song = songToAddToPlaylist
                                            if (song != null) {
                                                playlists = playlists.map { existing ->
                                                    if (existing.name == playlist.name) {
                                                        existing.copy(
                                                            songUris = (
                                                                existing.songUris + song.uri
                                                            ).distinct()
                                                        )
                                                    } else existing
                                                }
                                            }
                                            songToAddToPlaylist = null
                                        }
                                    ) {
                                        Text(playlist.name)
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                newPlaylistName = ""
                                showCreatePlaylist = true
                            }
                        ) {
                            Text("CREATE NEW")
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = { songToAddToPlaylist = null }
                        ) {
                            Text("CANCEL")
                        }
                    }
                )
            }

            if (playlistToRename != null) {
                AlertDialog(
                    onDismissRequest = { playlistToRename = null },
                    title = { Text("Rename playlist") },
                    text = {
                        OutlinedTextField(
                            value = newPlaylistName,
                            onValueChange = { newPlaylistName = it },
                            label = { Text("New name") },
                            singleLine = true
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                val oldName = playlistToRename
                                val newName = newPlaylistName.trim()
                                if (oldName != null && newName.isNotEmpty() &&
                                    playlists.none {
                                        it.name.equals(newName, true) && it.name != oldName
                                    }
                                ) {
                                    playlists = playlists.map {
                                        if (it.name == oldName) it.copy(name = newName)
                                        else it
                                    }
                                    if (selectedPlaylist == oldName) {
                                        selectedPlaylist = newName
                                    }
                                }
                                playlistToRename = null
                                newPlaylistName = ""
                            }
                        ) {
                            Text("SAVE")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { playlistToRename = null }) {
                            Text("CANCEL")
                        }
                    }
                )
            }

            if (playlistToDelete != null) {
                AlertDialog(
                    onDismissRequest = { playlistToDelete = null },
                    title = { Text("Delete playlist?") },
                    text = { Text("This will delete the playlist, not the music files.") },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                val name = playlistToDelete
                                playlists = playlists.filterNot { it.name == name }
                                if (selectedPlaylist == name) selectedPlaylist = null
                                playlistToDelete = null
                            }
                        ) {
                            Text("DELETE", color = Color(0xFFFF7777))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { playlistToDelete = null }) {
                            Text("CANCEL")
                        }
                    }
                )
            }
        }
    }
}


private fun readAudioTechnicalInfo(context: Context, source: String): String? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, Uri.parse(source))
        val mime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
        val bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull()
        val sampleRate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull()
        val details = mutableListOf<String>()
        if (!mime.isNullOrBlank()) details.add(mime.substringAfter("/").uppercase())
        if (bitrate != null && bitrate > 0) details.add("${bitrate / 1000} kbps")
        if (sampleRate != null && sampleRate > 0) details.add(String.format(java.util.Locale.US, "%.1f kHz", sampleRate / 1000f))
        details.takeIf { it.isNotEmpty() }?.joinToString("  •  ")
    } catch (_: Exception) {
        null
    } finally {
        try { retriever.release() } catch (_: Exception) { }
    }
}

/**
 * Adapts OpenWalkman's MIT-licensed square-cover crop strategy for Android Bitmaps.
 * Center-crops non-square artwork without stretching it, and detects symmetric
 * dark letterboxing on common 4:3 video thumbnails before choosing the square.
 * Source reference: https://github.com/ExelecAKL/OpenWalkman (native/src/library.rs).
 */
private fun cropSquareArtwork(bitmap: Bitmap): Bitmap {
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 0 || height <= 0 || width == height) return bitmap

    var topTrim = 0
    var bottomTrim = 0
    val aspect = width.toFloat() / height.toFloat()
    if (width > height && aspect in 1.20f..1.48f && height >= 80) {
        val maxBar = height / 4
        fun rowIsBlack(y: Int): Boolean {
            val step = (width / 32).coerceAtLeast(1)
            var dark = 0
            var total = 0
            var x = 0
            while (x < width) {
                val pixel = bitmap.getPixel(x, y)
                val red = android.graphics.Color.red(pixel)
                val green = android.graphics.Color.green(pixel)
                val blue = android.graphics.Color.blue(pixel)
                if (red <= 18 && green <= 18 && blue <= 18) dark++
                total++
                x += step
            }
            return total > 0 && dark * 100 >= total * 92
        }
        while (topTrim < maxBar && rowIsBlack(topTrim)) topTrim++
        while (bottomTrim < maxBar && rowIsBlack(height - 1 - bottomTrim)) bottomTrim++
        val symmetricTrim = minOf(topTrim, bottomTrim)
        if (symmetricTrim * 100 >= height * 6 && height > symmetricTrim * 2 + 16) {
            topTrim = symmetricTrim
            bottomTrim = symmetricTrim
        } else {
            topTrim = 0
            bottomTrim = 0
        }
    }

    val effectiveHeight = height - topTrim - bottomTrim
    val side = minOf(width, effectiveHeight)
    val left = (width - side) / 2
    val top = topTrim + (effectiveHeight - side) / 2
    return Bitmap.createBitmap(bitmap, left, top, side, side)
}

private fun artworkSampleSize(width: Int, height: Int, maxDimension: Int = 720): Int {
    if (width <= 0 || height <= 0) return 1
    var sample = 1
    while (width / sample > maxDimension || height / sample > maxDimension) sample *= 2
    return sample
}

private fun decodeArtworkStream(context: Context, source: String): Bitmap? {
    val uri = Uri.parse(source)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        ?: return null
    val options = BitmapFactory.Options().apply {
        inSampleSize = artworkSampleSize(bounds.outWidth, bounds.outHeight)
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
}

private fun decodeArtworkBytes(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val options = BitmapFactory.Options().apply {
        inSampleSize = artworkSampleSize(bounds.outWidth, bounds.outHeight)
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

@Composable
fun rememberAlbumArtwork(uri: String?, artworkUri: String? = null): Bitmap? {
    val context = androidx.compose.ui.platform.LocalContext.current
    var artwork by remember(uri, artworkUri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(uri, artworkUri) {
        artwork = null
        if (uri != null) {
            val cacheKey = "$uri|${artworkUri.orEmpty()}"
            artwork = artworkBitmapCache.get(cacheKey) ?: withContext(Dispatchers.IO) {
                val cached = ArtworkDiskCache.read(context, cacheKey)
                val squareArtwork = cached ?: run {
                    val fromStore = runCatching {
                        artworkUri?.let { decodeArtworkStream(context, it) }
                    }.getOrNull()
                    val decoded = fromStore ?: run {
                        val retriever = MediaMetadataRetriever()
                        try {
                            retriever.setDataSource(context, Uri.parse(uri))
                            retriever.embeddedPicture?.let(::decodeArtworkBytes)
                        } catch (_: Exception) { null }
                        finally { runCatching { retriever.release() } }
                    }
                    decoded?.let(::cropSquareArtwork)?.also {
                        ArtworkDiskCache.write(context, cacheKey, it)
                    }
                }
                squareArtwork?.let { artworkBitmapCache.put(cacheKey, it) }
                squareArtwork
            }
        }
    }
    return artwork
}

fun formatTime(milliseconds: Long): String {
    val totalSeconds = milliseconds / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}


private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}