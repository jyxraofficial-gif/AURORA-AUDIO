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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.common.Player
import com.aurora.audio.dsp.AuroraDspRuntime
import com.aurora.audio.dsp.Aurora31BandEqPanel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class Song(
    val title: String,
    val artist: String,
    val album: String,
    val uri: String,
    val artworkUri: String? = null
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
        artworkUri = metadata.artworkUri?.toString()
    )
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

private val Background = Color(0xFF080B14)
private val Panel = Color(0xFF151B2B)
private val Accent = Color(0xFF8DAEFF)
private val Muted = Color(0xFF9BA8C7)

private val artworkBitmapCache = object : LruCache<String, Bitmap>(16 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
}

@OptIn(markerClass = [UnstableApi::class])
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        getSharedPreferences("aurora_audio", MODE_PRIVATE)
            .edit().putBoolean("force_player_open", true).apply()
        setContent {
            AuroraAudioScreen()
        }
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
fun AuroraAudioScreen() {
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
    AuroraAudioContent(player = controller)
}

@OptIn(markerClass = [UnstableApi::class])
@Composable
private fun AuroraAudioContent(player: MediaController) {
    val context = androidx.compose.ui.platform.LocalContext.current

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

    LaunchedEffect(playlists) {
        savePlaylists(context, playlists)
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
    var loading by remember { mutableStateOf(false) }
    var currentIndex by remember { mutableIntStateOf(-1) }
    var isPlaying by remember { mutableStateOf(false) }
    var showPlayer by remember(player) { mutableStateOf(true) }
    var showQueue by remember { mutableStateOf(false) }
    var showAudioStudio by remember { mutableStateOf(false) }
    var visualizerEnabled by remember {
        mutableStateOf(preferences.getBoolean("visualizer_enabled", true))
    }
    var visualizerMode by remember {
        mutableStateOf(preferences.getString("visualizer_mode", "BARS") ?: "BARS")
    }
    var paletteId by remember {
        mutableStateOf(preferences.getString("aurora_palette", "aurora") ?: "aurora")
    }
    val activePalette = AuroraPalettes.find(paletteId)

    LaunchedEffect(paletteId) {
        preferences.edit().putString("aurora_palette", paletteId).apply()
    }

    LaunchedEffect(visualizerEnabled) {
        preferences.edit().putBoolean("visualizer_enabled", visualizerEnabled).apply()
    }
    LaunchedEffect(visualizerMode) {
        preferences.edit().putString("visualizer_mode", visualizerMode).apply()
    }

    var audioSessionId by remember { mutableIntStateOf(0) }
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
    val liveSignalLevels = remember { mutableStateOf(FloatArray(32)) }

    val dspProcessor = AuroraDspRuntime.processor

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
                eq.enabled = equalizerEnabled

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
                bass.enabled = bassBoostEnabled
                bass.setStrength(bassBoostStrength.toInt().coerceIn(0, 1000).toShort())

                virtual = Virtualizer(0, audioSessionId)
                virtual.enabled = virtualizerEnabled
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

    LaunchedEffect(equalizerEnabled) {
        try { equalizerEffect?.enabled = equalizerEnabled } catch (_: Exception) {}
        preferences.edit().putBoolean("eq_enabled", equalizerEnabled).apply()
    }

    LaunchedEffect(bassBoostEnabled) {
        try { bassBoostEffect?.enabled = bassBoostEnabled } catch (_: Exception) {}
        preferences.edit().putBoolean("bass_enabled", bassBoostEnabled).apply()
    }

    LaunchedEffect(virtualizerEnabled) {
        try { virtualizerEffect?.enabled = virtualizerEnabled } catch (_: Exception) {}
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

                        result.add(
                            Song(
                                title = cursor.getString(titleColumn)
                                    ?: "Unknown title",
                                artist = cursor.getString(artistColumn)
                                    ?: "Unknown artist",
                                album = cursor.getString(albumColumn)
                                    ?: "Unknown album",
                                uri = ContentUris.withAppendedId(
                                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                                    cursor.getLong(idColumn)
                                ).toString(),
                                artworkUri = "content://media/external/audio/albumart/${cursor.getLong(albumIdColumn)}"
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

    LaunchedEffect(player, isPlaying, visualizerEnabled, showPlayer) {
        while (true) {
            if (showPlayer && visualizerEnabled && isPlaying) {
                // A 50 ms UI snapshot stays fluid while reducing needless UI work.
                liveSignalLevels.value = dspProcessor.visualizerSnapshot()
                delay(50)
            } else {
                if (!isPlaying || !visualizerEnabled) {
                    if (liveSignalLevels.value.any { it > 0.01f }) {
                        liveSignalLevels.value = FloatArray(32)
                    }
                }
                // Freeze visualizer UI updates while the Player is not visible.
                delay(250)
            }
        }
    }

    BackHandler(
        enabled = showPlayer || player.mediaItemCount > 0 || returnToPlayerOnBack || showQueue || showAudioStudio
    ) {
        when {
            showQueue -> showQueue = false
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

    val currentSong = playbackQueue.getOrNull(currentIndex)
    val albumArtwork = rememberAlbumArtwork(currentSong?.uri, currentSong?.artworkUri)
    fun openHub(destination: String) {
        when (destination) {
            "player" -> { returnToPlayerOnBack = false; showPlayer = true; showQueue = false; showAudioStudio = false }
            "library" -> { returnToPlayerOnBack = true; showPlayer = false; showQueue = false; showAudioStudio = false }
            "queue" -> { showPlayer = true; showQueue = true; showAudioStudio = false }
            "sound" -> { showPlayer = true; showAudioStudio = true; showQueue = false }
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
                        .background(Color(0xFF080808))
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
                    Box(
                        modifier = Modifier.size(252.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val radius = size.minDimension * 0.47f
                            drawCircle(Color(0xFF17191D), radius, center)
                            for (i in 1..18) {
                                drawCircle(
                                    color = Color.White.copy(alpha = if (i % 3 == 0) 0.055f else 0.025f),
                                    radius = radius * (i / 19f),
                                    center = center,
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx())
                                )
                            }
                            drawCircle(
                                color = activePalette.accent.copy(alpha = 0.72f),
                                radius = radius * 0.17f,
                                center = center
                            )
                            drawCircle(
                                color = Color(0xFF080808),
                                radius = radius * 0.045f,
                                center = center
                            )
                        }
                        Text(
                            "V",
                            color = Color.White.copy(alpha = 0.78f),
                            style = MaterialTheme.typography.headlineLarge
                        )
                    }
                    Spacer(Modifier.height(38.dp))
                    Text(
                        "YOUR MUSIC. YOUR WALKMAN.",
                        color = activePalette.accent,
                        style = MaterialTheme.typography.labelSmall,
                        letterSpacing = 1.6.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        if (!hasPermission) "Ready when you are" else "Choose your first track",
                        color = Color.White,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Light
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (!hasPermission)
                            "Allow access to your music library to bring your collection into Velora."
                        else
                            "Your player is ready. Open your library and start listening.",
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
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 16.dp)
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("UP NEXT", color = Color.White,
                                    style = MaterialTheme.typography.titleLarge)
                                Text(
                                    "${playbackQueue.size} tracks  ·  ${if (currentSong != null) "Playing now" else "Ready to play"}",
                                    color = Muted, style = MaterialTheme.typography.labelSmall
                                )
                            }
                            if (playbackQueue.isNotEmpty()) {
                                TextButton(onClick = { player.play() }) {
                                    Text("PLAY QUEUE", color = activePalette.accent)
                                }
                            }
                        }

                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(vertical = 10.dp)
                        ) {
                            itemsIndexed(playbackQueue) { index, song ->
                                val isCurrentTrack = index == currentIndex
                                val queueArtwork = rememberAlbumArtwork(song.uri, song.artworkUri)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            if (isCurrentTrack) activePalette.accent.copy(alpha = 0.14f)
                                            else activePalette.panel.copy(alpha = 0.42f),
                                            RoundedCornerShape(12.dp)
                                        )
                                        .border(
                                            1.dp,
                                            if (isCurrentTrack) activePalette.accent.copy(alpha = 0.42f)
                                            else Color.White.copy(alpha = 0.07f),
                                            RoundedCornerShape(12.dp)
                                        )
                                        .clickable {
                                            player.seekTo(index, 0L)
                                            player.play()
                                        }
                                        .padding(horizontal = 12.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(52.dp)
                                            .background(activePalette.panel, RoundedCornerShape(8.dp)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (queueArtwork != null) {
                                            Image(
                                                bitmap = queueArtwork.asImageBitmap(),
                                                contentDescription = "Queue album artwork",
                                                modifier = Modifier.fillMaxSize(),
                                                contentScale = ContentScale.Crop
                                            )
                                        } else {
                                            Text(
                                                if (isCurrentTrack) "▶" else (index + 1).toString(),
                                                color = if (isCurrentTrack) activePalette.accent else Muted,
                                                style = MaterialTheme.typography.labelLarge
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            song.title,
                                            color = Color.White,
                                            fontWeight = if (isCurrentTrack) androidx.compose.ui.text.font.FontWeight.SemiBold
                                                else androidx.compose.ui.text.font.FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(song.artist, color = Muted, maxLines = 1)
                                    }
                                    if (isCurrentTrack) {
                                        Text(
                                            "NOW PLAYING",
                                            color = activePalette.accent,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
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

                        Spacer(Modifier.height(12.dp))

                        Text("APPEARANCE PALETTE", color = activePalette.accent,
                            style = MaterialTheme.typography.titleMedium)
                        Text("Choose a coordinated accent for the visualizer, timeline and EQ graph.",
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
                            }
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
                                            enabled = equalizerEnabled,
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
                                onCheckedChange = { bassBoostEnabled = it }
                            )
                        }
                        Slider(
                            value = bassBoostStrength,
                            onValueChange = { bassBoostStrength = it },
                            valueRange = 0f..1000f,
                            enabled = bassBoostEnabled
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("VIRTUALIZER", color = Color.White)
                            Switch(
                                checked = virtualizerEnabled,
                                onCheckedChange = { virtualizerEnabled = it }
                            )
                        }
                        Slider(
                            value = virtualizerStrength,
                            onValueChange = { virtualizerStrength = it },
                            valueRange = 0f..1000f,
                            enabled = virtualizerEnabled
                        )

                        Text("DEVICE EQ PRESETS", color = activePalette.accent)
                        if (equalizerPresetNames.isEmpty()) {
                            Text("No system presets reported by this device.", color = Muted)
                        } else {
                            equalizerPresetNames.forEachIndexed { index, name ->
                                TextButton(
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

                        TextButton(onClick = { showAudioStudio = false }) {
                            Text("← BACK TO PLAYER", color = activePalette.accent)
                        }
                        }
                    } else {
                        Spacer(Modifier.height(18.dp))

                        AuroraPlayerArtwork(
                            artwork = albumArtwork,
                            title = currentSong.title,
                            artist = currentSong.artist,
                            levels = liveSignalLevels,
                            visualizerEnabled = visualizerEnabled,
                            visualizerMode = visualizerMode,
                            accentColor = activePalette.accent,
                            secondaryColor = activePalette.secondary,
                            tertiaryColor = activePalette.tertiary,
                            modifier = Modifier.fillMaxWidth().widthIn(max = 320.dp).aspectRatio(1f),
                            onSwipe = { direction ->
                                when (direction) {
                                    "up" -> { returnToPlayerOnBack = true; showPlayer = false; showQueue = false; showAudioStudio = false }
                                    "down" -> { showAudioStudio = true; showQueue = false }
                                    "left" -> { showQueue = true; showAudioStudio = false }
                                    "right" -> { returnToPlayerOnBack = true; showPlayer = false; showQueue = false; showAudioStudio = false; libraryTab = "Favourites"; selectedLibraryGroup = null }
                                }
                            }
                        )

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
                        Text(
                            currentSong.title,
                            color = Color.White,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Light,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            currentSong.artist,
                            color = Color.White.copy(alpha = 0.78f),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            currentSong.album,
                            color = Muted,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(12.dp))

                        Column(
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(formatTime(position), color = Color.White,
                                    style = MaterialTheme.typography.labelMedium)
                                Spacer(Modifier.weight(1f))
                                Text(
                                    "${(currentIndex + 1).coerceAtLeast(1)} / ${playbackQueue.size.coerceAtLeast(1)}",
                                    color = Muted,
                                    style = MaterialTheme.typography.labelSmall
                                )
                                Spacer(Modifier.weight(1f))
                                Text(formatTime(duration), color = Color.White.copy(alpha = 0.78f),
                                    style = MaterialTheme.typography.labelMedium)
                            }
                            if (visualizerEnabled) {
                                AuroraSignalTimeline(
                                    progress = sliderPosition,
                                    levels = liveSignalLevels,
                                    isPlaying = isPlaying,
                                    accentColor = activePalette.accent,
                                    secondaryColor = activePalette.secondary,
                                    tertiaryColor = activePalette.tertiary,
                                    modifier = Modifier.fillMaxWidth().height(24.dp)
                                )
                            }
                            Slider(
                                value = sliderPosition,
                                onValueChange = {
                                    dragging = true
                                    sliderPosition = it
                                },
                                onValueChangeFinished = {
                                    if (duration > 0L) {
                                        player.seekTo((sliderPosition * duration).toLong())
                                    }
                                    dragging = false
                                },
                                colors = SliderDefaults.colors(
                                    thumbColor = activePalette.accent,
                                    activeTrackColor = activePalette.accent,
                                    inactiveTrackColor = Color(0xFF414141)
                                )
                            )
                        }

                        Spacer(Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = {
                                    shuffle = !shuffle
                                    player.shuffleModeEnabled = shuffle
                                },
                                modifier = Modifier.size(48.dp)
                                    .background(activePalette.panel.copy(alpha = 0.78f), RoundedCornerShape(50.dp))
                                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(50.dp))
                            ) {
                                Text(
                                    "⤨",
                                    color = if (shuffle) activePalette.accent else Muted,
                                    style = MaterialTheme.typography.titleLarge
                                )
                            }
                            IconButton(
                                onClick = { player.seekToPreviousMediaItem() },
                                modifier = Modifier.size(48.dp)
                                    .background(activePalette.panel.copy(alpha = 0.78f), RoundedCornerShape(50.dp))
                                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(50.dp))
                            ) {
                                Text("Ⅱ◀", color = Color.White,
                                    style = MaterialTheme.typography.titleLarge)
                            }
                            Button(
                                onClick = {
                                    if (player.isPlaying) player.pause()
                                    else player.play()
                                },
                                modifier = Modifier.size(64.dp),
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
                                onClick = { player.seekToNextMediaItem() },
                                modifier = Modifier.size(48.dp)
                                    .background(activePalette.panel.copy(alpha = 0.78f), RoundedCornerShape(50.dp))
                                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(50.dp))
                            ) {
                                Text("▶Ⅱ", color = Color.White,
                                    style = MaterialTheme.typography.titleLarge)
                            }
                            IconButton(
                                onClick = {
                                    repeatMode = when (repeatMode) {
                                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                                        else -> Player.REPEAT_MODE_OFF
                                    }
                                    player.repeatMode = repeatMode
                                },
                                modifier = Modifier.size(48.dp)
                                    .background(activePalette.panel.copy(alpha = 0.78f), RoundedCornerShape(50.dp))
                                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(50.dp))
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                "MUSIC LIBRARY",
                                color = activePalette.accent,
                                style = MaterialTheme.typography.labelSmall,
                                letterSpacing = 1.8.sp
                            )
                            Text(
                                "Your collection",
                                color = Color.White,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Light
                            )
                        }
                        if (currentSong != null) {
                            TextButton(
                                onClick = {
                                    showPlayer = true
                                    returnToPlayerOnBack = false
                                    showQueue = false
                                    showAudioStudio = false
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text("‹ PLAYER", color = activePalette.accent, maxLines = 1)
                            }
                        }
                    }

                    Text(
                        "${songs.size} TRACKS  ·  ${songs.map { it.artist }.distinct().size} ARTISTS  ·  ${songs.map { it.album }.distinct().size} ALBUMS",
                        color = Muted,
                        style = MaterialTheme.typography.labelSmall,
                        letterSpacing = 0.8.sp
                    )

                    Spacer(Modifier.height(20.dp))

                    if (!hasPermission) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp)
                                .background(
                                    Brush.linearGradient(
                                        listOf(
                                            Color(0xCC203B5D),
                                            Color(0xB51A2945),
                                            Color(0xCC111A2D)
                                        )
                                    ),
                                    RoundedCornerShape(30.dp)
                                )
                                .border(
                                    1.dp,
                                    Brush.linearGradient(
                                        listOf(
                                            Color.White.copy(alpha = 0.28f),
                                            activePalette.accent.copy(alpha = 0.36f),
                                            Color.White.copy(alpha = 0.07f)
                                        )
                                    ),
                                    RoundedCornerShape(30.dp)
                                )
                                .padding(22.dp),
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
                                        RoundedCornerShape(20.dp)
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
                                "Your music. Your space.",
                                color = Color.White,
                                style = MaterialTheme.typography.headlineSmall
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
                                shape = RoundedCornerShape(18.dp),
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
                                song.title.contains(searchQuery, ignoreCase = true) ||
                                song.artist.contains(searchQuery, ignoreCase = true) ||
                                song.album.contains(searchQuery, ignoreCase = true)
                            ) && (
                                libraryTab != "Favourites" ||
                                song.uri in favouriteSongs
                            )
                        }

                        Text("${filteredSongs.size} of ${songs.size} songs", color = activePalette.accent)

                        Spacer(Modifier.height(12.dp))

                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Search songs, artists, albums") },
                            singleLine = true
                        )

                        Spacer(Modifier.height(12.dp))

                        ScrollableTabRow(
                            selectedTabIndex = listOf("Songs", "Albums", "Artists", "Favourites", "Playlists")
                                .indexOf(libraryTab),
                            edgePadding = 8.dp
                        ) {
                            listOf("Songs", "Albums", "Artists", "Favourites", "Playlists").forEach { tab ->
                                Tab(
                                    selected = libraryTab == tab,
                                    onClick = {
                                        libraryTab = tab
                                        selectedLibraryGroup = null
                                        searchQuery = ""
                                    },
                                    text = { Text(tab) }
                                )
                            }
                        }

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
                            "Playlists" -> emptyList()
                            else -> filteredSongs
                        }

                        val libraryGroups = when (libraryTab) {
                            "Albums" -> filteredSongs.map { it.value.album }
                                .filter { it.isNotBlank() }.distinct().sorted()
                            "Artists" -> filteredSongs.map { it.value.artist }
                                .filter { it.isNotBlank() }.distinct().sorted()
                            else -> emptyList()
                        }

                        val activePlaylist = playlists.firstOrNull {
                            it.name == selectedPlaylist
                        }
                        val activePlaylistSongs = activePlaylist?.songUris?.mapNotNull { uri ->
                            songs.firstOrNull { it.uri == uri }
                        } ?: emptyList()

                        LazyColumn {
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

                                if (selectedPlaylist == null) {
                                    itemsIndexed(playlists) { _, playlist ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clickable {
                                                        selectedPlaylist = playlist.name
                                                    }
                                            ) {
                                                Text(
                                                    playlist.name,
                                                    color = Color.White,
                                                    style = MaterialTheme.typography.titleMedium
                                                )
                                                Text(
                                                    "${playlist.songUris.size} tracks",
                                                    color = Muted
                                                )
                                            }
                                            TextButton(
                                                onClick = {
                                                    playlistToRename = playlist.name
                                                    newPlaylistName = playlist.name
                                                },
                                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                                            ) {
                                                Text("EDIT", color = activePalette.accent, maxLines = 1)
                                            }
                                            TextButton(
                                                onClick = {
                                                    playlistToDelete = playlist.name
                                                },
                                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                                            ) {
                                                Text("DELETE", color = Color(0xFFFF7777), maxLines = 1)
                                            }
                                        }
                                        HorizontalDivider(color = activePalette.panel)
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

                                    itemsIndexed(activePlaylistSongs) { index, song ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clickable {
                                                        activePlaylist?.let {
                                                            playPlaylist(it, index)
                                                        }
                                                    }
                                            ) {
                                                Text(song.title, color = Color.White)
                                                Text(song.artist, color = Muted)
                                            }
                                            TextButton(
                                                onClick = {
                                                    playlists = playlists.map { playlist ->
                                                        if (playlist.name == selectedPlaylist) {
                                                            playlist.copy(
                                                                songUris = playlist.songUris.filterNot {
                                                                    it == song.uri
                                                                }
                                                            )
                                                        } else playlist
                                                    }
                                                }
                                            ) {
                                                Text("REMOVE", color = Color(0xFFFF7777))
                                            }
                                        }
                                        HorizontalDivider(color = activePalette.panel)
                                    }
                                }
                            } else if ((libraryTab == "Albums" || libraryTab == "Artists") && selectedLibraryGroup == null) {
                                itemsIndexed(libraryGroups) { _, group ->
                                    val groupSong = filteredSongs.firstOrNull { indexed ->
                                        if (libraryTab == "Albums") indexed.value.album == group
                                        else indexed.value.artist == group
                                    }?.value
                                    val groupArtwork = rememberAlbumArtwork(groupSong?.uri, groupSong?.artworkUri)
                                    val trackCount = filteredSongs.count { indexed ->
                                        if (libraryTab == "Albums") indexed.value.album == group
                                        else indexed.value.artist == group
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { selectedLibraryGroup = group }
                                            .padding(vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(64.dp)
                                                .background(activePalette.panel, RoundedCornerShape(8.dp)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (groupArtwork != null) {
                                                Image(
                                                    bitmap = groupArtwork.asImageBitmap(),
                                                    contentDescription = "$group artwork",
                                                    modifier = Modifier.fillMaxSize(),
                                                    contentScale = ContentScale.Crop
                                                )
                                            } else {
                                                Text(
                                                    if (libraryTab == "Albums") "♫" else group.take(1).uppercase(),
                                                    color = activePalette.accent,
                                                    style = MaterialTheme.typography.headlineMedium
                                                )
                                            }
                                        }
                                        Spacer(Modifier.width(14.dp))
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(
                                                group,
                                                color = Color.White,
                                                style = MaterialTheme.typography.titleMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                "$trackCount ${if (trackCount == 1) "track" else "tracks"}",
                                                color = Muted,
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        }
                                        Text("›", color = activePalette.accent,
                                            style = MaterialTheme.typography.headlineSmall)
                                    }
                                    HorizontalDivider(color = activePalette.panel.copy(alpha = 0.72f))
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

                                itemsIndexed(visibleSongs) { _, indexedSong ->
                                    val index = indexedSong.index
                                    val song = indexedSong.value
                                    val songArtwork = rememberAlbumArtwork(song.uri, song.artworkUri)

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(activePalette.panel.copy(alpha = 0.38f), RoundedCornerShape(18.dp))
                                            .border(1.dp, Color.White.copy(alpha = 0.045f), RoundedCornerShape(18.dp))
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier.size(48.dp)
                                                .background(activePalette.panel, RoundedCornerShape(12.dp))
                                                .clickable { playSong(index) },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (songArtwork != null) {
                                                Image(
                                                    bitmap = songArtwork.asImageBitmap(),
                                                    contentDescription = "Album artwork",
                                                    modifier = Modifier.fillMaxSize(),
                                                    contentScale = ContentScale.Crop
                                                )
                                            } else {
                                                Text("♫", color = activePalette.accent,
                                                    style = MaterialTheme.typography.titleMedium)
                                            }
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable { playSong(index) }
                                                .padding(vertical = 4.dp)
                                        ) {
                                            Text(
                                                song.title,
                                                color = Color.White,
                                                style = MaterialTheme.typography.titleMedium
                                            )
                                            Text(song.artist, color = Muted)
                                        }

                                        TextButton(
                                            onClick = {
                                                songToAddToPlaylist = song
                                            }
                                        ) {
                                            Text("+", color = activePalette.accent)
                                        }

                                        TextButton(
                                            onClick = {
                                                favouriteSongs = if (song.uri in favouriteSongs) {
                                                    favouriteSongs - song.uri
                                                } else {
                                                    favouriteSongs + song.uri
                                                }
                                                preferences.edit()
                                                    .putStringSet("favourite_songs", favouriteSongs.toSet())
                                                    .apply()
                                            }
                                        ) {
                                            Text(
                                                if (song.uri in favouriteSongs) "♥" else "♡",
                                                color = activePalette.accent
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (currentSong != null) {
                            var miniDrag by remember { mutableFloatStateOf(0f) }
                            Row(
                                Modifier.fillMaxWidth()
                                    .background(Brush.linearGradient(listOf(activePalette.panel.copy(alpha = 0.96f), activePalette.glow.copy(alpha = 0.24f))), RoundedCornerShape(18.dp))
                                    .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(18.dp))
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
                                Column(Modifier.weight(1f)) {
                                    Text(currentSong.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(currentSong.artist, color = Muted, maxLines = 1, style = MaterialTheme.typography.labelSmall)
                                }
                                IconButton(onClick = { if (player.isPlaying) player.pause() else player.play() }) {
                                    Text(if (isPlaying) "Ⅱ" else "▶", color = activePalette.accent)
                                }
                                IconButton(onClick = { player.seekToNextMediaItem() }) { Text("⏭", color = Color.White) }
                            }
                        }
                    }
                }
            }
            if (currentSong != null || showPlayer) {
                Row(
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color(0xFF080808))
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(
                        Triple("♫", "PLAYER", "player"),
                        Triple("▤", "LIBRARY", "library"),
                        Triple("≡", "QUEUE", "queue"),
                        Triple("◉", "SOUND", "sound")
                    ).forEach { (symbol, label, destination) ->
                        val selected = when (destination) {
                            "player" -> showPlayer && !showQueue && !showAudioStudio
                            "library" -> !showPlayer
                            "queue" -> showQueue
                            else -> showAudioStudio
                        }
                        TextButton(
                            onClick = { openHub(destination) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 3.dp)
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(symbol,
                                    color = if (selected) activePalette.accent else Muted,
                                    style = MaterialTheme.typography.titleMedium)
                                Text(label,
                                    color = if (selected) activePalette.accent else Muted,
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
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
                val squareArtwork = decoded?.let(::cropSquareArtwork)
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


@Composable
private fun AuroraVisualizer(isPlaying: Boolean, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "aurora_visualizer")
    val animatedPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 6.28318f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "visualizer_phase"
    )
    val phase = if (isPlaying) animatedPhase else 0.65f

    Canvas(modifier = modifier) {
        val barCount = 44
        val slot = size.width / barCount
        val centerY = size.height / 2f
        for (index in 0 until barCount) {
            val wave = kotlin.math.abs(kotlin.math.sin(index * 0.31f + phase))
            val secondary = kotlin.math.abs(kotlin.math.cos(index * 0.17f - phase * 0.7f))
            val height = size.height * (0.08f + 0.30f * wave + 0.16f * secondary)
            val x = slot * (index + 0.5f)
            drawLine(
                color = Accent.copy(alpha = if (isPlaying) 0.82f else 0.48f),
                start = Offset(x, centerY - height),
                end = Offset(x, centerY + height),
                strokeWidth = (slot * 0.42f).coerceAtLeast(2f),
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
private fun AuroraWaveformTimeline(
    progress: Float,
    isPlaying: Boolean,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "aurora_timeline")
    val animatedPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 6.28318f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "timeline_phase"
    )
    val phase = if (isPlaying) animatedPhase else 0.8f
    val safeProgress = progress.coerceIn(0f, 1f)

    Canvas(modifier = modifier) {
        val barCount = 76
        val slot = size.width / barCount
        val centerY = size.height / 2f
        for (index in 0 until barCount) {
            val wave = kotlin.math.abs(kotlin.math.sin(index * 0.29f + phase))
            val detail = kotlin.math.abs(kotlin.math.cos(index * 0.13f + phase * 0.6f))
            val height = size.height * (0.12f + 0.34f * wave + 0.18f * detail)
            val x = slot * (index + 0.5f)
            val played = index.toFloat() / barCount <= safeProgress
            drawLine(
                color = if (played) Accent else Muted.copy(alpha = 0.38f),
                start = Offset(x, centerY - height),
                end = Offset(x, centerY + height),
                strokeWidth = (slot * 0.52f).coerceAtLeast(1.5f),
                cap = StrokeCap.Round
            )
        }
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}
