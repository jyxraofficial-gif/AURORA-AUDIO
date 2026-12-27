package com.aurora.audio

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.ContextWrapper
import android.app.Activity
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
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.common.Player
import com.aurora.audio.dsp.AuroraDspRuntime
import com.aurora.audio.metadata.ReplayGainMode
import com.aurora.audio.metadata.LrcLyricsParser
import com.aurora.audio.metadata.TtmlLyricsParser
import com.aurora.audio.metadata.TimedLyricLine
import com.aurora.audio.dsp.Aurora31BandEqPanel
import com.aurora.audio.dsp.ParametricEqPanel
import com.aurora.audio.dsp.AudioDiagnosticsPanel
import com.aurora.audio.bluetooth.BluetoothAudioRoutePanel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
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

@OptIn(markerClass = [UnstableApi::class])
class MainActivity : ComponentActivity() {
    private lateinit var walkmanSounds: WalkmanUiSoundEngine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        walkmanSounds = WalkmanUiSoundEngine(this)
        getSharedPreferences("aurora_audio", MODE_PRIVATE)
            .edit().putBoolean("force_player_open", true).apply()
        setContent {
            AuroraAudioScreen(walkmanSounds)
        }
    }

    override fun onResume() {
        super.onResume()
        walkmanSounds.setForeground(true)
    }

    override fun onPause() {
        walkmanSounds.setForeground(false)
        super.onPause()
    }

    override fun onDestroy() {
        walkmanSounds.release()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        getSharedPreferences("aurora_audio", MODE_PRIVATE)
            .edit().putBoolean("force_player_open", true).apply()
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
    var playlists by remember {
        mutableStateOf(loadPlaylists(context))
    }
    var selectedPlaylist by remember { mutableStateOf<String?>(null) }
    var showCreatePlaylist by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var songToAddToPlaylist by remember { mutableStateOf<Song?>(null) }
    var playlistToRename by remember { mutableStateOf<String?>(null) }
    var playlistToDelete by remember { mutableStateOf<String?>(null) }
    var playbackQueue by remember { mutableStateOf<List<Song>>(emptyList()) }
    val queueBookmarkStore = remember(context) { QueueBookmarkStore(context) }
    var queueBookmarks by remember(context) { mutableStateOf(queueBookmarkStore.all()) }
    var showSaveQueueDialog by remember { mutableStateOf(false) }
    var showQueueBookmarksDialog by remember { mutableStateOf(false) }
    var queueBookmarkName by remember { mutableStateOf("") }
    val exportM3uLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("audio/x-mpegurl")
    ) { uri ->
        if (uri != null) {
            val selected = playlists.firstOrNull { it.name == selectedPlaylist }
            val exportSongs = selected?.songUris?.mapNotNull { wanted -> songs.firstOrNull { it.uri == wanted } } ?: songs
            runCatching {
                context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                    it.write(M3uPlaylistCodec.encode(selected?.name ?: "Velora Library", exportSongs))
                } ?: error("Unable to open playlist export")
            }
        }
    }
    val importM3uLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val imported = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("Unable to read playlist")
            }.getOrNull()
            val resolved = imported?.let { M3uPlaylistCodec.resolve(M3uPlaylistCodec.parse(it), songs) }.orEmpty()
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
        }
    }


    LaunchedEffect(playlists) {
        savePlaylists(context, playlists)
    }

    var selectedAudioFolders by remember {
        mutableStateOf(preferences.getStringSet("saf_audio_folders", emptySet())?.toSet() ?: emptySet())
    }
    var pendingFolderScans by remember { mutableStateOf<List<Uri>>(emptyList()) }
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

    var loading by remember { mutableStateOf(false) }

    LaunchedEffect(pendingFolderScans) {
        val folders = pendingFolderScans
        if (folders.isEmpty()) return@LaunchedEffect
        loading = true
        val folderSongs = withContext(Dispatchers.IO) {
            folders.flatMap { SafAudioFolderScanner.scan(context, it) }
        }
        songs = (songs + folderSongs).distinctBy { it.uri }
        loading = false
        pendingFolderScans = emptyList()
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
    val activeLyricIndex = embeddedLyrics.indexOfLast { it.startMs <= position }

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

    LaunchedEffect(hasPermission) {
        if (hasPermission) {
            loading = true

            songs = withContext(Dispatchers.IO) {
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
                        val genreId = genreCursor.getLong(genreIdColumn)
                        val genreName = genreCursor.getString(genreNameColumn)?.takeIf { it.isNotBlank() } ?: continue
                        val membersUri = MediaStore.Audio.Genres.Members.getContentUri("external", genreId)
                        context.contentResolver.query(
                            membersUri, arrayOf(MediaStore.Audio.Genres.Members.AUDIO_ID), null, null, null
                        )?.use { memberCursor ->
                            val audioIdColumn = memberCursor.getColumnIndexOrThrow(MediaStore.Audio.Genres.Members.AUDIO_ID)
                            while (memberCursor.moveToNext()) {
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
                    val titleColumn = cursor.getColumnIndexOrThrow(
                        MediaStore.Audio.Media.TITLE
                    )
                    val artistColumn = cursor.getColumnIndexOrThrow(
                        MediaStore.Audio.Media.ARTIST
                    )
                    val albumColumn = cursor.getColumnIndexOrThrow(
                        MediaStore.Audio.Media.ALBUM
                    )
                    val albumIdColumn = cursor.getColumnIndexOrThrow(
                        MediaStore.Audio.Media.ALBUM_ID
                    )
                    val idColumn = cursor.getColumnIndexOrThrow(
                        MediaStore.Audio.Media._ID
                    )
                    val mimeColumn = cursor.getColumnIndexOrThrow(
                        MediaStore.Audio.Media.MIME_TYPE
                    )
                    val displayNameColumn = cursor.getColumnIndexOrThrow(
                        MediaStore.Audio.Media.DISPLAY_NAME
                    )

                    while (cursor.moveToNext()) {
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
                                title = cursor.getString(titleColumn)
                                    ?: "Unknown title",
                                artist = cursor.getString(artistColumn)
                                    ?: "Unknown artist",
                                album = cursor.getString(albumColumn)
                                    ?: "Unknown album",
                                uri = songUriString,
                                artworkUri = "content://media/external/audio/albumart/${cursor.getLong(albumIdColumn)}",
                                genre = genreByAudioId[audioId],
                                sampleRateHz = sourceSampleRate
                            )
                        )
                    }
                }
                result
            }

            loading = false
        }
    }

    DisposableEffect(player, songs) {
        shuffle = player.shuffleModeEnabled
        repeatMode = player.repeatMode
        isPlaying = player.isPlaying
        currentIndex = resolveCurrentMediaItemIndex(player.mediaItemCount, player.currentMediaItemIndex)
        // Rebuild the UI queue from the service-owned player after Activity recreation.
        // Playback can continue in the MediaSessionService while this screen is destroyed.
        val restoredQueue = (0 until player.mediaItemCount).map { index ->
            player.getMediaItemAt(index).toSong()
        }
        // The service owns the queue. Always mirror it, including an empty queue,
        // so a cleared or empty restored queue cannot leave stale UI entries behind.
        playbackQueue = restoredQueue
        if (restoredQueue.isNotEmpty()) {
            showPlayer = true
        }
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
                playbackQueue = (0 until player.mediaItemCount).map { index ->
                    player.getMediaItemAt(index).toSong()
                }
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
            player.removeListener(listener)
        }
    }

    LaunchedEffect(player) {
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

    fun playSong(index: Int) {
        if (songs.isEmpty()) return

        // Reuse the active library queue when it already matches. Replacing and
        // preparing the entire queue for every tap can interrupt audio during rapid
        // track selection; a seek is enough when the queue is unchanged.
        val queueMatchesLibrary = player.mediaItemCount == songs.size &&
            songs.indices.all { queueIndex ->
                player.getMediaItemAt(queueIndex).mediaId == songs[queueIndex].uri
            }
        if (!queueMatchesLibrary) {
            playbackQueue = songs
            // Set the target item and start position in the same timeline update.
            // Preparing the first item and seeking afterwards can race during rapid taps.
            player.setMediaItems(playbackQueue.map { it.toMediaItem() }, index, 0L)
            player.prepare()
        } else {
            playbackQueue = songs
            player.seekTo(index, 0L)
        }
        player.play()
        currentIndex = index
        returnToPlayerOnBack = false
        showPlayer = true
    }

    fun queueSongNext(song: Song) {
        val oldCount = player.mediaItemCount
        val oldQueue = if (playbackQueue.size == oldCount) {
            playbackQueue
        } else {
            (0 until oldCount).map { player.getMediaItemAt(it).toSong() }
        }
        val activeIndex = player.currentMediaItemIndex.takeIf { it in 0 until oldCount } ?: 0
        val insertAt = if (oldCount == 0) 0 else (activeIndex + 1).coerceIn(0, oldCount)
        if (oldCount == 0) {
            player.setMediaItem(song.toMediaItem())
            player.prepare()
            player.play()
        } else {
            player.addMediaItem(insertAt, song.toMediaItem())
        }
        playbackQueue = oldQueue.toMutableList().apply { add(insertAt, song) }
        if (oldCount == 0) currentIndex = 0
    }

    fun playPlaylist(playlist: Playlist, startIndex: Int = 0) {
        val tracks = playlist.songUris.mapNotNull { uri ->
            songs.firstOrNull { it.uri == uri }
        }
        if (tracks.isEmpty()) return

        playbackQueue = tracks
        val targetIndex = startIndex.coerceIn(0, tracks.lastIndex)
        // Set the target item in the same playlist update to avoid preparing
        // the first track before seeking during rapid playlist selection.
        player.setMediaItems(tracks.map { it.toMediaItem() }, targetIndex, 0L)
        player.prepare()
        player.play()
        currentIndex = startIndex.coerceIn(0, tracks.lastIndex)
        returnToPlayerOnBack = false
        showQueue = false
        showPlayer = true
    }

    fun saveCurrentQueueBookmark() {
        val tracks = (0 until player.mediaItemCount).mapNotNull { index ->
            val item = player.getMediaItemAt(index)
            val uri = item.localConfiguration?.uri?.toString().orEmpty()
            if (uri.isBlank()) return@mapNotNull null
            val metadata = item.mediaMetadata
            PersistedTrack(
                mediaId = item.mediaId, uri = uri,
                title = metadata.title?.toString() ?: "Unknown title",
                artist = metadata.artist?.toString() ?: "Unknown artist",
                album = metadata.albumTitle?.toString() ?: "Unknown album",
                artworkUri = metadata.artworkUri?.toString()
            )
        }
        if (tracks.isEmpty()) return
        val name = queueBookmarkName.trim().take(128)
        if (name.isEmpty()) return
        val bookmark = QueueBookmark(
            id = "${System.currentTimeMillis()}-${tracks.size}", name = name, tracks = tracks,
            currentIndex = player.currentMediaItemIndex,
            positionMs = player.currentPosition.coerceAtLeast(0L),
            shuffleEnabled = player.shuffleModeEnabled, repeatMode = player.repeatMode,
            savedAtEpochMs = System.currentTimeMillis()
        )
        if (queueBookmarkStore.save(bookmark)) {
            queueBookmarks = queueBookmarkStore.all()
            queueBookmarkName = ""
            showSaveQueueDialog = false
        }
    }

    fun restoreQueueBookmark(bookmark: QueueBookmark) {
        val mediaItems = bookmark.tracks.map { track ->
            MediaItem.Builder().setMediaId(track.mediaId).setUri(Uri.parse(track.uri))
                .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title)
                    .setArtist(track.artist).setAlbumTitle(track.album)
                    .apply { track.artworkUri?.let { setArtworkUri(Uri.parse(it)) } }.build())
                .build()
        }
        if (mediaItems.isEmpty()) return
        val index = bookmark.currentIndex.coerceIn(0, mediaItems.lastIndex)
        player.setMediaItems(mediaItems, index, bookmark.positionMs.coerceAtLeast(0L))
        player.shuffleModeEnabled = bookmark.shuffleEnabled
        player.repeatMode = bookmark.repeatMode.coerceIn(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ALL)
        player.prepare()
        player.play()
        playbackQueue = bookmark.tracks.map { Song(it.title, it.artist, it.album, it.uri, it.artworkUri) }
        currentIndex = index
        showQueue = false
        showPlayer = true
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
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                val raw = LyricsSidecarResolver.readText(context, uri).orEmpty()
                val parsed = if (raw.trimStart().startsWith("<")) {
                    TtmlLyricsParser.parse(raw, lyricOffsetMs)
                } else {
                    LrcLyricsParser.parse(raw, lyricOffsetMs)
                }
                withContext(Dispatchers.Main) {
                    embeddedLyrics = parsed
                    unsyncedLyrics = raw.takeIf { parsed.isEmpty() && it.isNotBlank() }?.take(16_000)
                }
            }
        }
    }

    LaunchedEffect(currentSong?.uri, lyricOffsetMs) {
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
        val parsed = if (raw.trimStart().startsWith("<")) {
            TtmlLyricsParser.parse(raw, lyricOffsetMs)
        } else {
            LrcLyricsParser.parse(raw, lyricOffsetMs)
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
                        .then(if (showQueue || showAudioStudio) Modifier else Modifier.verticalScroll(rememberScrollState()))
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .padding(bottom = 76.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(44.dp),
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
                            onClick = { showQueue = true; showAudioStudio = false },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) { Text("QUEUE", color = Color.White.copy(alpha = 0.82f)) }
                        TextButton(
                            onClick = { showAudioStudio = true; showQueue = false },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) { Text("SOUND", color = Color.White.copy(alpha = 0.82f)) }
                    }

                    if (showQueue) {
                        WalkmanSectionHeader(
                            eyebrow = "NOW PLAYING",
                            title = "Play queue",
                            detail = "${playbackQueue.size} TRACKS  ·  ${if (currentSong != null) "PLAYBACK ACTIVE" else "READY"}",
                            accent = activePalette.accent
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { showQueueBookmarksDialog = true }) {
                                    Text("SAVED  ${queueBookmarks.size}", color = Color.White.copy(alpha = 0.78f))
                                }
                                if (playbackQueue.isNotEmpty()) {
                                    TextButton(onClick = { queueBookmarkName = ""; showSaveQueueDialog = true }) {
                                        Text("SAVE", color = activePalette.accent)
                                    }
                                    TextButton(onClick = { player.play() }) {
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
                                    if (queueBookmarks.isEmpty()) Text("No saved queues yet.", color = Muted)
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
                                                    queueBookmarkStore.delete(bookmark.id)
                                                    queueBookmarks = queueBookmarkStore.all()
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
                        Spacer(Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                if (cassetteDeckMode) "CASSETTE DECK" else "NOW PLAYING",
                                color = activePalette.accent,
                                style = MaterialTheme.typography.labelSmall,
                                letterSpacing = 1.4.sp
                            )
                            Spacer(Modifier.weight(1f))
                            TextButton(
                                onClick = { cassetteDeckMode = !cassetteDeckMode },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    if (cassetteDeckMode) "ALBUM ART" else "CASSETTE",
                                    color = activePalette.accent,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }

                        if (cassetteDeckMode) {
                            VeloraCassetteDeck(
                                title = currentSong.title,
                                artist = currentSong.artist,
                                album = currentSong.album,
                                accent = activePalette.accent,
                                isPlaying = isPlaying,
                                modifier = Modifier.fillMaxWidth().widthIn(max = 344.dp).aspectRatio(1f)
                            )
                        } else {
                            AuroraPlayerArtwork(
                                artwork = albumArtwork,
                                title = currentSong.title,
                                artist = currentSong.artist,
                                accentColor = activePalette.accent,
                                secondaryColor = activePalette.secondary,
                                tertiaryColor = activePalette.tertiary,
                                modifier = Modifier.fillMaxWidth().widthIn(max = 344.dp).aspectRatio(1f),
                                onSwipe = { direction ->
                                    when (direction) {
                                        "up" -> { returnToPlayerOnBack = true; showPlayer = false; showQueue = false; showAudioStudio = false }
                                        "down" -> { showAudioStudio = true; showQueue = false }
                                        "left" -> { showQueue = true; showAudioStudio = false }
                                        "right" -> { returnToPlayerOnBack = true; showPlayer = false; showQueue = false; showAudioStudio = false; libraryTab = "Favourites"; selectedLibraryGroup = null }
                                    }
                                }
                            )
                        }

                        if (currentSong != null) {
                            Column(
                                modifier = Modifier.fillMaxWidth()
                                    .background(Color(0xFF151619), RoundedCornerShape(8.dp))
                                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("LYRICS", color = activePalette.accent, style = MaterialTheme.typography.labelSmall)
                                    Spacer(Modifier.weight(1f))
                                    TextButton(
                                        onClick = { lyricsPicker.launch(arrayOf("text/*", "application/xml", "application/ttml+xml")) },
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                    ) { Text("LOAD", color = activePalette.accent, style = MaterialTheme.typography.labelSmall) }
                                    TextButton(
                                        onClick = {
                                            lyricOffsetMs = (lyricOffsetMs + 250L).coerceIn(-10_000L, 10_000L)
                                            preferences.edit().putLong("lyrics_offset_ms", lyricOffsetMs).apply()
                                        },
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                    ) { Text("+0.25s", color = Muted, style = MaterialTheme.typography.labelSmall) }
                                    TextButton(
                                        onClick = {
                                            lyricOffsetMs = (lyricOffsetMs - 250L).coerceIn(-10_000L, 10_000L)
                                            preferences.edit().putLong("lyrics_offset_ms", lyricOffsetMs).apply()
                                        },
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                    ) { Text("−0.25s", color = Muted, style = MaterialTheme.typography.labelSmall) }
                                }
                                if (embeddedLyrics.isNotEmpty()) {
                                    Text(
                                        text = androidx.compose.ui.text.buildAnnotatedString {
                                            val lyric = embeddedLyrics.getOrNull(activeLyricIndex)
                                            val words = lyric?.words.orEmpty()
                                            if (words.isEmpty()) {
                                                append(lyric?.text ?: "♪")
                                            } else {
                                                val activeWord = words.indexOfLast { it.startMs <= position }
                                                words.forEachIndexed { index, word ->
                                                    if (index > 0) append(" ")
                                                    if (index == activeWord) {
                                                        withStyle(
                                                            androidx.compose.ui.text.SpanStyle(
                                                                color = activePalette.accent,
                                                                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                                                            )
                                                        ) { append(word.text) }
                                                    } else append(word.text)
                                                }
                                            }
                                        },
                                        modifier = Modifier.clickable {
                                            embeddedLyrics.getOrNull(activeLyricIndex)?.let { player.seekTo(it.startMs) }
                                        },
                                        color = Color.White,
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    embeddedLyrics.getOrNull(activeLyricIndex + 1)?.let { next ->
                                        Text(next.text, color = Muted, style = MaterialTheme.typography.bodySmall)
                                    }
                                } else {
                                    Text(unsyncedLyrics.orEmpty(), color = Color.White, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))

                        Text(
                            audioTechnicalInfo ?: "LOCAL AUDIO",
                            color = activePalette.accent,
                            style = MaterialTheme.typography.labelSmall,
                            letterSpacing = 1.1.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(7.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                currentSong.title,
                                modifier = Modifier.weight(1f),
                                color = Color.White,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Light,
                                letterSpacing = 0.1.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            IconButton(
                                onClick = {
                                    favouriteSongs = if (currentSong.uri in favouriteSongs) {
                                        favouriteSongs - currentSong.uri
                                    } else {
                                        favouriteSongs + currentSong.uri
                                    }
                                    preferences.edit()
                                        .putStringSet("favourite_songs", favouriteSongs.toSet())
                                        .apply()
                                },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Text(
                                    if (currentSong.uri in favouriteSongs) "♥" else "♡",
                                    color = if (currentSong.uri in favouriteSongs) activePalette.accent else Muted,
                                    style = MaterialTheme.typography.headlineSmall
                                )
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            currentSong.artist,
                            color = Color.White.copy(alpha = 0.78f),
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            currentSong.album,
                            color = Muted.copy(alpha = 0.78f),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(12.dp))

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
                                    soundEngine.play(WalkmanSfx.TRANSPORT)
                                    player.seekTo((fraction * duration).toLong())
                                }
                            },
                            onQueueClick = { showQueue = true; showAudioStudio = false }
                        )

                        Spacer(Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = {
                                    soundEngine.play(WalkmanSfx.UI_TAP)
                                    shuffle = !shuffle
                                    player.shuffleModeEnabled = shuffle
                                },
                                modifier = Modifier.size(44.dp)
                                    .background(Color(0xFF191A1D), RoundedCornerShape(50.dp))
                                    .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(50.dp))
                            ) {
                                Text(
                                    "⤨",
                                    color = if (shuffle) activePalette.accent else Muted,
                                    style = MaterialTheme.typography.titleLarge
                                )
                            }
                            IconButton(
                                onClick = { soundEngine.play(WalkmanSfx.TRANSPORT); player.seekToPreviousMediaItem() },
                                modifier = Modifier.size(44.dp)
                                    .background(Color(0xFF191A1D), RoundedCornerShape(50.dp))
                                    .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(50.dp))
                            ) {
                                Text("|◀", color = Color.White,
                                    style = MaterialTheme.typography.titleLarge)
                            }
                            Button(
                                onClick = {
                                    soundEngine.play(WalkmanSfx.DECK_LATCH)
                                    if (player.isPlaying) player.pause()
                                    else player.play()
                                },
                                modifier = Modifier.size(68.dp),
                                shape = RoundedCornerShape(50.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = activePalette.accent),
                                contentPadding = PaddingValues(0.dp)
                            ) {
                                Text(
                                    if (isPlaying) "Ⅱ" else "▶",
                                    color = activePalette.background,
                                    style = MaterialTheme.typography.headlineMedium
                                )
                            }
                            IconButton(
                                onClick = { soundEngine.play(WalkmanSfx.TRANSPORT); player.seekToNextMediaItem() },
                                modifier = Modifier.size(44.dp)
                                    .background(Color(0xFF191A1D), RoundedCornerShape(50.dp))
                                    .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(50.dp))
                            ) {
                                Text("▶|", color = Color.White,
                                    style = MaterialTheme.typography.titleLarge)
                            }
                            IconButton(
                                onClick = {
                                    soundEngine.play(WalkmanSfx.UI_TAP)
                                    repeatMode = when (repeatMode) {
                                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                                        else -> Player.REPEAT_MODE_OFF
                                    }
                                    player.repeatMode = repeatMode
                                },
                                modifier = Modifier.size(44.dp)
                                    .background(Color(0xFF191A1D), RoundedCornerShape(50.dp))
                                    .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(50.dp))
                            ) {
                                Text(
                                    when (repeatMode) {
                                        Player.REPEAT_MODE_ALL -> "↻"
                                        Player.REPEAT_MODE_ONE -> "↻₁"
                                        else -> "↻"
                                    },
                                    color = if (repeatMode == Player.REPEAT_MODE_OFF) Muted else activePalette.accent,
                                    style = MaterialTheme.typography.titleLarge
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = {
                                    sleepTimerMinutes = when (sleepTimerMinutes) {
                                        0 -> 15
                                        15 -> 30
                                        30 -> 60
                                        else -> 0
                                    }
                                    context.startService(
                                        Intent(context, AuroraPlaybackService::class.java)
                                            .setAction(AuroraPlaybackService.ACTION_SET_SLEEP_TIMER)
                                            .putExtra(
                                                AuroraPlaybackService.EXTRA_SLEEP_MINUTES,
                                                sleepTimerMinutes
                                            )
                                    )
                                }
                            ) {
                                Text(
                                    if (sleepTimerMinutes == 0) "Sleep timer: Off"
                                    else "Sleep: ${sleepTimerMinutes} min",
                                    color = if (sleepTimerMinutes == 0) Muted else activePalette.accent
                                )
                            }
                            TextButton(
                                onClick = {
                                    val speeds = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
                                    val current = player.playbackParameters.speed
                                    val next = speeds.firstOrNull { it > current + 0.01f } ?: speeds.first()
                                    player.setPlaybackSpeed(next)
                                    playbackSpeed = next
                                }
                            ) {
                                Text(
                                    "Speed ${"%.2gx".format(playbackSpeed)}",
                                    color = activePalette.accent
                                )
                            }
                        }

                        Spacer(Modifier.height(8.dp))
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
                        detail = "${songs.size} TRACKS  ·  ${songs.map { it.artist }.distinct().size} ARTISTS  ·  ${songs.map { it.album }.distinct().size} ALBUMS",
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
                    } else if (songs.isEmpty()) {
                        Text(
                            "No music files found on your device.",
                            color = Color.White
                        )
                    } else {
                        val filteredSongs = songs.withIndex().filter { (_, song) ->
                            (
                                LibrarySearch.matches(searchQuery, song.title, song.artist, song.album, song.genre.orEmpty())
                            ) && (
                                libraryTab != "Favourites" ||
                                song.uri in favouriteSongs
                            ) && (
                                libraryTab != "Lossless" ||
                                    LibraryCollections.collection(song.uri, song.sampleRateHz) == AudioCollection.LOSSLESS ||
                                    LibraryCollections.collection(song.uri, song.sampleRateHz) == AudioCollection.HI_RES
                            ) && (
                                libraryTab != "DSD" ||
                                    LibraryCollections.collection(song.uri, song.sampleRateHz) == AudioCollection.DSD
                            ) && (
                                libraryTab != "Compressed" ||
                                    LibraryCollections.collection(song.uri, song.sampleRateHz) == AudioCollection.COMPRESSED
                            )
                        }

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

                        Spacer(Modifier.height(12.dp))

                        val visibleSongs = when (libraryTab) {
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

                        val libraryGroups = when (libraryTab) {
                            "Albums" -> filteredSongs.map { it.value.album }
                                .filter { it.isNotBlank() }
                                .distinct()
                                .sortedWith(String.CASE_INSENSITIVE_ORDER)
                            "Artists" -> filteredSongs.map { it.value.artist }
                                .filter { it.isNotBlank() }
                                .distinct()
                                .sortedWith(String.CASE_INSENSITIVE_ORDER)
                            "Genres" -> filteredSongs.map { LibraryCollections.genreKey(it.value.genre) }
                                .distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
                            else -> emptyList()
                        }

                        val activePlaylist = playlists.firstOrNull {
                            it.name == selectedPlaylist
                        }
                        val activePlaylistSongs = activePlaylist?.songUris?.mapNotNull { uri ->
                            songs.firstOrNull { it.uri == uri }
                        } ?: emptyList()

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
                                itemsIndexed(libraryGroups) { _, group ->
                                    val groupSong = filteredSongs.firstOrNull { indexed ->
                                        when (libraryTab) {
                                            "Albums" -> indexed.value.album == group
                                            "Artists" -> indexed.value.artist == group
                                            else -> LibraryCollections.genreKey(indexed.value.genre) == group
                                        }
                                    }?.value
                                    val groupArtwork = rememberAlbumArtwork(groupSong?.uri, groupSong?.artworkUri)
                                    val trackCount = filteredSongs.count { indexed ->
                                        when (libraryTab) {
                                            "Albums" -> indexed.value.album == group
                                            "Artists" -> indexed.value.artist == group
                                            else -> LibraryCollections.genreKey(indexed.value.genre) == group
                                        }
                                    }
                                    WalkmanCollectionRow(
                                        title = group,
                                        subtitle = "${trackCount} ${if (trackCount == 1) "TRACK" else "TRACKS"}  ·  ${when (libraryTab) { "Albums" -> "ALBUM"; "Artists" -> "ARTIST"; else -> "GENRE" }}",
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
                                            onPlay = { visibleSongs.firstOrNull()?.index?.let { playSong(it) } },
                                            enabled = visibleSongs.isNotEmpty()
                                        )
                                    }
                                }
                                itemsIndexed(visibleSongs) { _, indexedSong ->
                                    val index = indexedSong.index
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
                                        onClick = { playSong(index) },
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
                                                if (miniDrag < -42f) player.seekToNextMediaItem()
                                                else if (miniDrag > 42f) player.seekToPreviousMediaItem()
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
                                IconButton(onClick = { soundEngine.play(WalkmanSfx.DECK_LATCH); if (player.isPlaying) player.pause() else player.play() }) {
                                    Text(if (isPlaying) "Ⅱ" else "▶", color = activePalette.accent)
                                }
                                IconButton(onClick = { soundEngine.play(WalkmanSfx.TRANSPORT); player.seekToNextMediaItem() }) { Text("⏭", color = Color.White) }
                            }
                        }
                    }
                }
            }
            if (currentSong != null || showPlayer) {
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

private fun artworkSampleSize(width: Int, height: Int, maxDimension: Int = 1200): Int {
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
