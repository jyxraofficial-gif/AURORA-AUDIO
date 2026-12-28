package com.aurora.audio

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val WalkmanInk = Color(0xFF080A0D)
private val WalkmanPanel = Color(0xFF12161B)
private val WalkmanLine = Color(0xFF30363D)
private val WalkmanText = Color(0xFFE9EDF0)
private val WalkmanMuted = Color(0xFF8E969F)

private fun highlightedLibraryText(
    value: String,
    query: String,
    accent: Color
): androidx.compose.ui.text.AnnotatedString = buildAnnotatedString {
    append(value)
    val needle = query.trim()
    if (needle.isEmpty()) return@buildAnnotatedString
    var cursor = 0
    while (cursor < value.length) {
        val start = value.indexOf(needle, cursor, ignoreCase = true)
        if (start < 0) break
        addStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold), start, start + needle.length)
        cursor = start + needle.length
    }
}

@Composable
internal fun WalkmanSectionHeader(
    eyebrow: String,
    title: String,
    detail: String? = null,
    accent: Color,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    Column(
        Modifier.fillMaxWidth().padding(bottom = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(22.dp).height(2.dp).background(accent))
            Spacer(Modifier.width(8.dp))
            Text(eyebrow.uppercase(), color = accent, fontSize = 9.sp,
                letterSpacing = 2.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Spacer(Modifier.weight(1f))
            trailing()
        }
        Spacer(Modifier.height(7.dp))
        Text(title, color = WalkmanText, fontSize = 30.sp, lineHeight = 34.sp,
            fontWeight = FontWeight.Light, letterSpacing = (-0.7).sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!detail.isNullOrBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(detail, color = WalkmanMuted, fontSize = 11.sp,
                letterSpacing = 0.25.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(WalkmanLine))
    }
}

@Composable
internal fun WalkmanTrackRow(
    title: String,
    artist: String,
    album: String,
    artwork: Bitmap?,
    accent: Color,
    modifier: Modifier = Modifier,
    current: Boolean = false,
    indexLabel: String? = null,
    highlightQuery: String = "",
    onClick: () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 76.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(if (current) accent.copy(alpha = 0.105f) else WalkmanPanel.copy(alpha = 0.58f))
            .border(1.dp, if (current) accent.copy(alpha = 0.42f) else Color.White.copy(alpha = 0.035f),
                RoundedCornerShape(5.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(54.dp).clip(RoundedCornerShape(3.dp))
            .background(Color(0xFF20262D)), contentAlignment = Alignment.Center) {
            if (artwork != null) {
                Image(artwork.asImageBitmap(), "$album artwork", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text(if (current) "▶" else (indexLabel ?: "♪"),
                    color = if (current) accent else WalkmanMuted, fontSize = 13.sp)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(highlightedLibraryText(title, highlightQuery, accent),
                color = WalkmanText, fontSize = 14.sp,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(highlightedLibraryText(artist, highlightQuery, accent),
                color = if (current) accent else WalkmanMuted, fontSize = 11.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(highlightedLibraryText(album, highlightQuery, accent),
                color = Color(0xFF747E88), fontSize = 10.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (current) {
            Box(Modifier.padding(end = 8.dp).size(5.dp).background(accent, CircleShape))
        }
        trailing()
    }
}

internal data class WalkmanDestination(val id: String, val label: String, val glyph: String)

@Composable
internal fun WalkmanBottomNavigation(
    destinations: List<WalkmanDestination>,
    selectedId: String,
    accent: Color,
    onSelect: (String) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().background(WalkmanInk)
            .border(1.dp, WalkmanLine, RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
            .padding(horizontal = 7.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        destinations.forEach { destination ->
            val selected = destination.id == selectedId
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(5.dp)).heightIn(min = 52.dp)
                    .background(if (selected) accent.copy(alpha = 0.12f) else Color.Transparent)
                    .clickable(role = Role.Tab) { onSelect(destination.id) }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(destination.glyph, color = if (selected) accent else WalkmanMuted,
                    fontSize = 17.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                Text(destination.label.uppercase(), color = if (selected) accent else WalkmanMuted,
                    fontSize = 8.sp, letterSpacing = 0.8.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
                Box(Modifier.width(if (selected) 18.dp else 0.dp).height(2.dp)
                    .background(accent, RoundedCornerShape(1.dp)))
            }
        }
    }
}

@Composable
internal fun WalkmanCategorySelector(
    categories: List<String>,
    selected: String,
    accent: Color,
    onSelect: (String) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .background(WalkmanInk).padding(vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        categories.forEach { category ->
            val active = category == selected
            Column(
                Modifier.clip(RoundedCornerShape(4.dp)).heightIn(min = 40.dp)
                    .background(if (active) accent.copy(alpha = 0.12f) else WalkmanPanel)
                    .clickable(role = Role.Tab) { onSelect(category) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(category.uppercase(), color = if (active) accent else WalkmanMuted,
                    fontSize = 9.sp, letterSpacing = 0.8.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                Box(Modifier.fillMaxWidth().height(1.dp)
                    .background(if (active) accent else Color.Transparent))
            }
        }
    }
}

@Composable
internal fun WalkmanCollectionRow(
    title: String,
    subtitle: String,
    artwork: Bitmap?,
    accent: Color,
    glyph: String,
    circularArtwork: Boolean = false,
    onClick: () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 78.dp).clip(RoundedCornerShape(5.dp))
            .background(WalkmanPanel.copy(alpha = 0.72f))
            .border(1.dp, Color.White.copy(alpha = 0.045f), RoundedCornerShape(5.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(58.dp)
            .clip(if (circularArtwork) CircleShape else RoundedCornerShape(3.dp))
            .background(Color(0xFF20262D)), contentAlignment = Alignment.Center) {
            if (artwork != null) {
                Image(artwork.asImageBitmap(), "$title artwork", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text(glyph, color = accent, fontSize = 26.sp, fontWeight = FontWeight.Light)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = WalkmanText, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = WalkmanMuted, fontSize = 10.sp,
                letterSpacing = 0.35.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.width(24.dp).height(2.dp).background(accent.copy(alpha = 0.8f)))
        }
        trailing()
    }
    Spacer(Modifier.height(6.dp))
}

@Composable
internal fun WalkmanCollectionHero(
    title: String,
    subtitle: String,
    artwork: Bitmap?,
    accent: Color,
    glyph: String,
    onPlay: () -> Unit,
    enabled: Boolean
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp)
            .clip(RoundedCornerShape(7.dp)).background(WalkmanPanel)
            .border(1.dp, accent.copy(alpha = 0.22f), RoundedCornerShape(7.dp))
            .padding(13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(112.dp).clip(RoundedCornerShape(4.dp))
            .background(Color(0xFF20262D)), contentAlignment = Alignment.Center) {
            if (artwork != null) {
                Image(artwork.asImageBitmap(), "$title artwork", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text(glyph, color = accent, fontSize = 36.sp, fontWeight = FontWeight.Light)
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("NOW BROWSING", color = accent, fontSize = 9.sp,
                letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold)
            Text(title, color = WalkmanText, fontSize = 18.sp, fontWeight = FontWeight.Medium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = WalkmanMuted, fontSize = 10.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("▶   PLAY COLLECTION",
                Modifier.clip(RoundedCornerShape(4.dp))
                    .background(if (enabled) accent else accent.copy(alpha = 0.2f))
                    .clickable(enabled = enabled, onClick = onPlay)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                color = if (enabled) WalkmanInk else WalkmanMuted,
                fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
        }
    }
}

@Composable
internal fun WalkmanEmptyLibraryState(title: String, detail: String, accent: Color, glyph: String) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 42.dp, horizontal = 20.dp)
            .clip(RoundedCornerShape(7.dp)).background(WalkmanPanel.copy(alpha = 0.65f))
            .border(1.dp, WalkmanLine, RoundedCornerShape(7.dp)).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(glyph, color = accent, fontSize = 36.sp, fontWeight = FontWeight.Light)
        Text(title, color = WalkmanText, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Text(detail, color = WalkmanMuted, fontSize = 12.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
internal fun WalkmanSectionLabel(title: String, accent: Color, detail: String? = null) {
    Column(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(3.dp).height(13.dp).background(accent, RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(8.dp))
            Text(title.uppercase(), color = accent, fontSize = 10.sp,
                letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!detail.isNullOrBlank()) {
            Text(detail, color = WalkmanMuted, fontSize = 11.sp, lineHeight = 15.sp)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(WalkmanLine))
    }
}
