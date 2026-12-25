package com.aurora.audio

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

data class Song(
    val title: String,
    val artist: String,
    val album: String,
    val uri: String
)

private val Background = Color(0xFF080B14)
private val Panel = Color(0xFF151B2B)
private val Accent = Color(0xFF8DAEFF)
private val Muted = Color(0xFF9BA8C7)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AuroraAudioScreen()
        }
    }
}

@Composable
fun AuroraAudioScreen() {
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
    var showPlayer by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var returnToPlayerOnBack by remember { mutableStateOf(false) }
    var shuffle by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(Player.REPEAT_MODE_OFF) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var sliderPosition by remember { mutableFloatStateOf(0f) }

    val player = remember {
        ExoPlayer.Builder(context).build()
    }

    DisposableEffect(player) {
        onDispose {
            player.release()
        }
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
                    MediaStore.Audio.Media._ID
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
                    val idColumn = cursor.getColumnIndexOrThrow(
                        MediaStore.Audio.Media._ID
                    )

                    while (cursor.moveToNext()) {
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
                                ).toString()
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
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onMediaItemTransition(
                mediaItem: MediaItem?,
                reason: Int
            ) {
                currentIndex = player.currentMediaItemIndex
            }
        }

        player.addListener(listener)

        onDispose {
            player.removeListener(listener)
        }
    }

    LaunchedEffect(player) {
        while (true) {
            if (!dragging) {
                position = player.currentPosition.coerceAtLeast(0L)
                duration = player.duration.coerceAtLeast(0L)

                sliderPosition = if (duration > 0L) {
                    (position.toFloat() / duration).coerceIn(0f, 1f)
                } else {
                    0f
                }
            }
            delay(500)
        }
    }

    BackHandler(enabled = showPlayer || returnToPlayerOnBack) {
        if (showQueue) {
            showQueue = false
        } else if (showPlayer) {
            showPlayer = false
        } else {
            showPlayer = true
            returnToPlayerOnBack = false
        }
    }

    fun playSong(index: Int) {
        if (songs.isEmpty()) return

        player.setMediaItems(
            songs.map { MediaItem.fromUri(it.uri) }
        )
        player.prepare()
        player.seekTo(index, 0L)
        player.play()
        currentIndex = index
        returnToPlayerOnBack = false
        showPlayer = true
    }

    val currentSong = songs.getOrNull(currentIndex)
    val albumArtwork = rememberAlbumArtwork(currentSong?.uri)

    MaterialTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Background
        ) {
            if (showPlayer && currentSong != null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { returnToPlayerOnBack = true; showPlayer = false }) {
                            Text("⌄  LIBRARY", color = Accent)
                        }

                        Spacer(Modifier.weight(1f))

                        TextButton(onClick = { showQueue = !showQueue }) {
                            Text("QUEUE", color = Accent)
                        }
                    }

                    if (showQueue) {
                        Text(
                            "PLAYBACK QUEUE",
                            color = Color.White,
                            style = MaterialTheme.typography.titleLarge
                        )

                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth()
                        ) {
                            itemsIndexed(songs) { index, song ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { playSong(index) }
                                        .padding(vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        if (index == currentIndex) "▶" else "${index + 1}",
                                        color = Accent,
                                        modifier = Modifier.width(36.dp)
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            song.title,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(song.artist, color = Muted)
                                    }
                                }
                                HorizontalDivider(color = Panel)
                            }
                        }
                    } else {
                        Spacer(Modifier.height(18.dp))

                        Text(
                            "NOW PLAYING",
                            color = Accent,
                            style = MaterialTheme.typography.labelLarge
                        )

                        Spacer(Modifier.height(22.dp))

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .aspectRatio(1f)
                                .background(
                                    Panel,
                                    RoundedCornerShape(28.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (albumArtwork != null) {
                                Image(
                                    bitmap = albumArtwork.asImageBitmap(),
                                    contentDescription = "Album artwork",
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                            } else {
                                Text(
                                    "A U R O R A\nA U D I O",
                                    color = Accent,
                                    style = MaterialTheme.typography.headlineMedium
                                )
                            }
                        }

                        Spacer(Modifier.height(28.dp))

                        Text(
                            currentSong.title,
                            color = Color.White,
                            style = MaterialTheme.typography.headlineSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        Spacer(Modifier.height(6.dp))

                        Text(
                            currentSong.artist,
                            color = Muted,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1
                        )

                        Spacer(Modifier.height(4.dp))

                        Text(
                            currentSong.album,
                            color = Muted.copy(alpha = 0.75f),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        Spacer(Modifier.height(24.dp))

                        Slider(
                            value = sliderPosition,
                            onValueChange = {
                                dragging = true
                                sliderPosition = it
                            },
                            onValueChangeFinished = {
                                if (duration > 0L) {
                                    player.seekTo(
                                        (sliderPosition * duration).toLong()
                                    )
                                }
                                dragging = false
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = Accent,
                                activeTrackColor = Accent,
                                inactiveTrackColor = Panel
                            )
                        )

                        Row(Modifier.fillMaxWidth()) {
                            Text(formatTime(position), color = Muted)
                            Spacer(Modifier.weight(1f))
                            Text(
                                "-${formatTime((duration - position).coerceAtLeast(0L))}",
                                color = Muted
                            )
                        }

                        Spacer(Modifier.height(22.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = {
                                    shuffle = !shuffle
                                    player.shuffleModeEnabled = shuffle
                                }
                            ) {
                                Text(
                                    if (shuffle) "🔀 ON" else "🔀",
                                    color = if (shuffle) Accent else Muted
                                )
                            }

                            TextButton(
                                onClick = { player.seekToPreviousMediaItem() }
                            ) {
                                Text("⏮", color = Color.White,
                                    style = MaterialTheme.typography.headlineMedium)
                            }

                            Button(
                                onClick = {
                                    if (player.isPlaying) player.pause()
                                    else player.play()
                                },
                                modifier = Modifier.size(76.dp),
                                shape = RoundedCornerShape(50.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Accent
                                ),
                                contentPadding = PaddingValues(0.dp)
                            ) {
                                Text(
                                    if (isPlaying) "Ⅱ" else "▶",
                                    color = Background,
                                    style = MaterialTheme.typography.headlineLarge
                                )
                            }

                            TextButton(
                                onClick = { player.seekToNextMediaItem() }
                            ) {
                                Text("⏭", color = Color.White,
                                    style = MaterialTheme.typography.headlineMedium)
                            }

                            TextButton(
                                onClick = {
                                    repeatMode = when (repeatMode) {
                                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                                        else -> Player.REPEAT_MODE_OFF
                                    }
                                    player.repeatMode = repeatMode
                                }
                            ) {
                                Text(
                                    when (repeatMode) {
                                        Player.REPEAT_MODE_ALL -> "🔁"
                                        Player.REPEAT_MODE_ONE -> "🔂"
                                        else -> "↻"
                                    },
                                    color = if (repeatMode == Player.REPEAT_MODE_OFF)
                                        Muted else Accent
                                )
                            }
                        }

                        Spacer(Modifier.height(24.dp))

                        Text(
                            "AURORA AUDIO  •  MUSIC PLAYER",
                            color = Muted,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp)
                ) {
                    Text(
                        "AURORA AUDIO",
                        color = Color.White,
                        style = MaterialTheme.typography.headlineLarge
                    )

                    Text("YOUR MUSIC LIBRARY", color = Muted)

                    Spacer(Modifier.height(24.dp))

                    if (!hasPermission) {
                        Button(
                            onClick = {
                                permissionLauncher.launch(audioPermission)
                            }
                        ) {
                            Text("Allow music access")
                        }
                    } else if (loading) {
                        CircularProgressIndicator(color = Accent)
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

                        Text("${filteredSongs.size} of ${songs.size} songs", color = Accent)

                        Spacer(Modifier.height(12.dp))

                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Search songs, artists, albums") },
                            singleLine = true
                        )

                        Spacer(Modifier.height(12.dp))

                        TabRow(
                            selectedTabIndex = listOf("Songs", "Albums", "Artists", "Favourites")
                                .indexOf(libraryTab)
                        ) {
                            listOf("Songs", "Albums", "Artists", "Favourites").forEach { tab ->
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
                            else -> filteredSongs
                        }

                        val libraryGroups = when (libraryTab) {
                            "Albums" -> filteredSongs.map { it.value.album }
                                .filter { it.isNotBlank() }.distinct().sorted()
                            "Artists" -> filteredSongs.map { it.value.artist }
                                .filter { it.isNotBlank() }.distinct().sorted()
                            else -> emptyList()
                        }

                        LazyColumn {
                            if ((libraryTab == "Albums" || libraryTab == "Artists") && selectedLibraryGroup == null) {
                                itemsIndexed(libraryGroups) { _, group ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { selectedLibraryGroup = group }
                                            .padding(vertical = 14.dp)
                                    ) {
                                        Text(group, color = Color.White,
                                            style = MaterialTheme.typography.titleMedium)
                                        val trackCount = filteredSongs.count { indexed ->
                                            if (libraryTab == "Albums") {
                                                indexed.value.album == group
                                            } else {
                                                indexed.value.artist == group
                                            }
                                        }

                                        Text(
                                            "$trackCount ${if (trackCount == 1) "track" else "tracks"}",
                                            color = Muted
                                        )
                                        HorizontalDivider(color = Panel)
                                    }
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

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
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
                                                color = Accent
                                            )
                                        }
                                    }
                                    HorizontalDivider(color = Panel)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}


@Composable
fun rememberAlbumArtwork(uri: String?): Bitmap? {
    val context = androidx.compose.ui.platform.LocalContext.current
    var artwork by remember(uri) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(uri) {
        artwork = null

        if (uri != null) {
            artwork = withContext(Dispatchers.IO) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, Uri.parse(uri))
                    val picture = retriever.embeddedPicture
                    if (picture != null) {
                        BitmapFactory.decodeByteArray(
                            picture, 0, picture.size
                        )
                    } else {
                        null
                    }
                } catch (_: Exception) {
                    null
                } finally {
                    retriever.release()
                }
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
