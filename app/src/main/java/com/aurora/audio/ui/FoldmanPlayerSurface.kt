package com.aurora.audio.ui

import android.graphics.Bitmap
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlinx.coroutines.flow.collect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val DeckBg = Color(0xFF151311)
private val DeckMetal = Color(0xFFC8C9C7)
private val DeckInk = Color(0xFF242321)
private val DeckOrange = Color(0xFFE87932)

/**
 * Foldman deck presentation. Width classes model the reference's folded, half-open and unfolded
 * compositions while retaining one set of transport and tape state.
 */
@Composable
fun FoldmanPlayerSurface(
    state: FoldmanDeckState,
    artwork: Bitmap?,
    accent: Color,
    levels: FoldmanAudioLevelSource = FoldmanAudioLevelSource.Silent,
    hasTrack: Boolean = true,
    onOpenLibrary: () -> Unit = {},
    onStop: () -> Unit,
    onRewind: () -> Unit,
    onPlayPause: () -> Unit,
    onFastForward: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var foldPosture by remember { mutableStateOf(FoldPosture.UNKNOWN) }
    val context = LocalContext.current
    val activity = remember(context) { context.findFoldmanActivity() }
    LaunchedEffect(activity) {
        if (activity != null) {
            WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).collect { layout ->
                val folding = layout.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
                foldPosture = when {
                    folding == null -> FoldPosture.UNKNOWN
                    folding.state == FoldingFeature.State.HALF_OPENED -> FoldPosture.HALF_OPENED
                    folding.state == FoldingFeature.State.FLAT -> FoldPosture.UNFOLDED
                    else -> FoldPosture.FOLDED
                }
            }
        }
    }
    var leftVu by remember { mutableFloatStateOf(0f) }
    var rightVu by remember { mutableFloatStateOf(0f) }
    // Integrate tape travel against changing pack radius. The supply reel slows as its
    // pack shrinks; the take-up reel slows as its pack grows. Position is sourced from Media3.
    val tapeProgress = if (hasTrack) state.progress else 0f
    val supplyTarget = cassetteReelAngle(tapeProgress, takeUp = false)
    val takeUpTarget = cassetteReelAngle(tapeProgress, takeUp = true)
    val supplyPhase by androidx.compose.animation.core.animateFloatAsState(
        targetValue = supplyTarget,
        animationSpec = tween(durationMillis = 240, easing = LinearEasing),
        label = "supply-reel-position"
    )
    val takeUpPhase by androidx.compose.animation.core.animateFloatAsState(
        targetValue = takeUpTarget,
        animationSpec = tween(durationMillis = 240, easing = LinearEasing),
        label = "take-up-reel-position"
    )
    LaunchedEffect(state.isPlaying, levels) {
        while (isActive) {
            val (l, r) = runCatching { levels.levels() }.getOrDefault(0f to 0f)
            leftVu += ((l.coerceIn(0f, 1f) - leftVu) * 0.32f)
            rightVu += ((r.coerceIn(0f, 1f) - rightVu) * 0.32f)
            withFrameNanos { }
        }
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val wide = foldPosture == FoldPosture.UNFOLDED || (foldPosture == FoldPosture.UNKNOWN && maxWidth >= 840.dp)
        val half = foldPosture == FoldPosture.HALF_OPENED ||
            (foldPosture == FoldPosture.UNKNOWN && maxWidth in 600.dp..<840.dp)
        val shellRatio = when { wide -> 1.88f; half -> 1.48f; else -> 0.78f }
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                .background(DeckBg).padding(if (wide) 18.dp else 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("VELORA  /  FOLDMAN DECK", color = accent, fontSize = 10.sp,
                    fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Spacer(Modifier.weight(1f))
                Text(if (!hasTrack) "EJECTED" else if (state.isPlaying) "PLAY" else "PAUSE",
                    color = if (state.isPlaying) accent else Color.LightGray, fontSize = 10.sp, letterSpacing = 1.5.sp)
            }
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier.fillMaxWidth().aspectRatio(shellRatio).shadow(12.dp, RoundedCornerShape(16.dp))
                    .clip(RoundedCornerShape(16.dp))
                    .background(Brush.verticalGradient(listOf(Color(0xFFE7E8E7), Color(0xFF9A9DA0), Color(0xFF66696D))))
                    .border(2.dp, Color.White.copy(alpha=.55f), RoundedCornerShape(16.dp)).padding(10.dp)
            ) {
                if (wide) {
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CassetteLabel(state, artwork, Modifier.weight(1.1f).fillMaxHeight(), accent, supplyPhase, takeUpPhase)
                        Column(Modifier.weight(.9f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                            CounterAndMeters(state.counter, leftVu, rightVu, Modifier.fillMaxWidth().weight(1f))
                            TransportRow(state, accent, onStop, onRewind, onPlayPause, onFastForward, onPrevious, onNext,
                                Modifier.fillMaxWidth().weight(1f))
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        CassetteLabel(state, artwork, Modifier.fillMaxWidth().weight(1f), accent, supplyPhase, takeUpPhase)
                        if (half) CounterAndMeters(state.counter, leftVu, rightVu, Modifier.fillMaxWidth().weight(.34f))
                        else CounterStrip(state.counter, state.progress)
                    }
                }
            }
            if (!wide) {
                Spacer(Modifier.height(9.dp))
                TransportRow(state, accent, onStop, onRewind, onPlayPause, onFastForward, onPrevious, onNext,
                    Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(state.title, color = Color(0xFFF4F0E8), fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(state.counter, color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Text(state.artist + "  ·  " + state.album, color = Color(0xFFAAA69E), fontSize = 10.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!hasTrack) {
                Spacer(Modifier.height(8.dp))
                MechanicalKey("LOAD TAPE", true, onOpenLibrary, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun CassetteLabel(state: FoldmanDeckState, artwork: Bitmap?, modifier: Modifier, accent: Color, supplyPhase: Float, takeUpPhase: Float) {
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xFF17191B))
        .border(1.dp, Color(0xFF5A5D60), RoundedCornerShape(10.dp)).padding(8.dp)) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("VELORA  ·  CHROME", color = Color(0xFFE9DCC0), fontSize = 9.sp,
                        letterSpacing = 1.4.sp, fontWeight = FontWeight.Black)
                    Text(state.title, color = Color.White, fontSize = 12.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    Text(state.artist, color = Color(0xFFB8B4AC), fontSize = 9.sp, maxLines = 1)
                }
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xFF343638))
                    .border(1.dp, Color.White.copy(alpha=.4f), RoundedCornerShape(5.dp))) {
                    if (artwork != null) Image(artwork.asImageBitmap(), "Artwork printed on cassette label",
                        Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Text("V", color = accent, fontSize = 30.sp, modifier = Modifier.align(Alignment.Center))
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f).padding(vertical = 5.dp)
                .clip(RoundedCornerShape(7.dp)).background(Brush.verticalGradient(listOf(Color(0xFF08090A), Color(0xFF303235), Color(0xFF090A0B))))
                .border(1.dp, Color(0xFF777A7D), RoundedCornerShape(7.dp))) {
                Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Reel(supplyPhase, Modifier.weight(1f).fillMaxHeight())
                    Box(Modifier.weight(.8f).height(5.dp).background(Color(0xFFB49B70)))
                    Reel(takeUpPhase, Modifier.weight(1f).fillMaxHeight())
                }
                Text("SIDE A  ·  VELORA", color = Color(0xFFC6C2B8), fontSize = 8.sp, letterSpacing = 1.5.sp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("TYPE II  ·  CrO₂", color = Color(0xFFBDB9B0), fontSize = 7.sp)
                Text("PLAY  •  RECORD", color = accent, fontSize = 7.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun Reel(phase: Float, modifier: Modifier) {
    Canvas(modifier.aspectRatio(1f)) {
        val r = size.minDimension * .46f
        drawCircle(Color(0xFFB9BBBC), r)
        drawCircle(Color(0xFF4B4E50), r*.84f)
        drawCircle(Color(0xFF111315), r*.66f)
        rotate(phase, center) {
            repeat(3) { i ->
                val a = i * 120f * (PI.toFloat()/180f)
                val start = Offset(center.x + cos(a)*r*.16f, center.y + sin(a)*r*.16f)
                val end = Offset(center.x + cos(a)*r*.58f, center.y + sin(a)*r*.58f)
                drawLine(Color(0xFFDADBD7), start, end, r*.12f)
            }
        }
        drawCircle(Color(0xFFC9CBC9), r*.19f)
        drawCircle(Color(0xFF343638), r*.09f)
        drawCircle(Color.White.copy(alpha=.55f), r, style=Stroke(1.dp.toPx()))
    }
}

@Composable
private fun CounterAndMeters(counter: String, left: Float, right: Float, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        CounterStrip(counter, 0f, Modifier.weight(.55f))
        VuGauge(left, "L", Modifier.weight(1f))
        VuGauge(right, "R", Modifier.weight(1f))
    }
}

@Composable
private fun CounterStrip(counter: String, progress: Float, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xFF08090A)).padding(8.dp),
        verticalArrangement = Arrangement.Center) {
        Text("TAPE COUNTER", color = Color(0xFF8F938E), fontSize = 7.sp, letterSpacing = 1.sp)
        Text(counter, color = Color(0xFFFFA34D), fontSize = 20.sp, fontWeight = FontWeight.Bold,
            letterSpacing = 2.sp)
        Box(Modifier.fillMaxWidth().height(3.dp).background(Color(0xFF363636))) {
            Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(DeckOrange))
        }
    }
}

@Composable
private fun VuGauge(level: Float, channel: String, modifier: Modifier) {
    Canvas(modifier.aspectRatio(1.65f)) {
        drawRoundRect(Color(0xFF08090A), cornerRadius = androidx.compose.ui.geometry.CornerRadius(5.dp.toPx()))
        val p = level.coerceIn(0f, 1f)
        val x = size.width*.12f
        val y = size.height*.78f
        drawArc(Color(0xFFE7D5A8), 180f, 180f, false, Offset(x,y-size.height*.9f),
            androidx.compose.ui.geometry.Size(size.width*.76f,size.height*1.4f), style=Stroke(2.dp.toPx()))
        val angle = (180f - p*180f) * PI.toFloat()/180f
        val tip = Offset(size.width*.5f + cos(angle)*size.width*.35f, y - sin(angle)*size.height*.55f)
        drawLine(Color(0xFFFF5B3A), Offset(size.width*.5f,y), tip, 2.dp.toPx())
        drawCircle(Color(0xFFFF5B3A), 3.dp.toPx(), Offset(size.width*.5f,y))
        drawContext.canvas.nativeCanvas.drawText(channel, size.width*.1f, size.height*.25f,
            android.graphics.Paint().apply { color = android.graphics.Color.LTGRAY; textSize = 10.sp.toPx() })
    }
}

@Composable
private fun TransportRow(
    state: FoldmanDeckState, accent: Color, stop: () -> Unit, rewind: () -> Unit,
    playPause: () -> Unit, fastForward: () -> Unit, previous: () -> Unit, next: () -> Unit, modifier: Modifier
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        MechanicalKey("PREV", false, previous, Modifier.weight(1f), active = state.hasPrevious)
        MechanicalKey("STOP", false, stop, Modifier.weight(1f))
        MechanicalKey("REW", false, rewind, Modifier.weight(1f))
        MechanicalKey(
            if (state.isPlaying) "PAUSE" else "PLAY",
            true,
            playPause,
            Modifier.weight(1.2f),
            active = state.isPlaying
        )
        MechanicalKey("FF", false, fastForward, Modifier.weight(1f))
        MechanicalKey("NEXT", false, next, Modifier.weight(1f), active = state.hasNext)
    }
}

@Composable
private fun MechanicalKey(label: String, primary: Boolean, onClick: () -> Unit, modifier: Modifier, active: Boolean = false) {
    val interaction = remember { MutableInteractionSource() }
    val down by interaction.collectIsPressedAsState()
    val depth by androidx.compose.animation.core.animateFloatAsState(if (down || active) 1f else 0f, label = "key-depth")
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(48.dp).clickable(interactionSource = interaction, indication = null, onClick = onClick).shadow(3.dp, RoundedCornerShape(5.dp))
            .clip(RoundedCornerShape(5.dp))
            .background(Brush.verticalGradient(if (primary) listOf(Color(0xFFFFD28A), Color(0xFFB85C27)) else listOf(Color(0xFFE8E9E8), Color(0xFF85898C))))
            .border(1.dp, Color.White.copy(alpha=.45f), RoundedCornerShape(5.dp))
            .padding(top = (3.dp * (1f-depth))), contentAlignment = Alignment.Center) {
            Text(label, color = Color(0xFF191A1B), fontSize = 8.sp, fontWeight = FontWeight.Black, letterSpacing = .4.sp)
        }
        Text(if (active) "●" else " ", color = DeckOrange, fontSize = 6.sp)
    }
}

/**
 * Approximate cassette pack geometry. Radii and tape thickness are representative dimensions,
 * not hardware calibration. Returns accumulated spool rotation in degrees for the given
 * fraction of tape transferred, with separate supply/take-up pack-radius curves.
 */
private fun cassetteReelAngle(progress: Float, takeUp: Boolean): Float {
    val coreRadiusMm = 7f
    val fullRadiusMm = 14f
    val tapeThicknessMm = 0.018f
    val fraction = progress.coerceIn(0f, 1f)
    val radiusSquaredSpan = fullRadiusMm * fullRadiusMm - coreRadiusMm * coreRadiusMm
    val currentRadius = if (takeUp) {
        kotlin.math.sqrt(coreRadiusMm * coreRadiusMm + fraction * radiusSquaredSpan)
    } else {
        kotlin.math.sqrt(fullRadiusMm * fullRadiusMm - fraction * radiusSquaredSpan)
    }
    val radialTravel = if (takeUp) currentRadius - coreRadiusMm else fullRadiusMm - currentRadius
    return 360f * radialTravel / tapeThicknessMm
}

private enum class FoldPosture { UNKNOWN, FOLDED, HALF_OPENED, UNFOLDED }

private tailrec fun Context.findFoldmanActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findFoldmanActivity()
    else -> null
}
