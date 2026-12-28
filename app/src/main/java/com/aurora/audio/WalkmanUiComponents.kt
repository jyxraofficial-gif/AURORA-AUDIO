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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Compact Walkman-style section heading: small tracked eyebrow, quiet title and optional action.
 * Adapted as a native Compose component for Velora; visual hierarchy follows OpenWalkman's
 * restrained, information-first interface.
 */
private fun highlightedLibraryText(
    value: String,
    query: String,
    accent: Color
): androidx.compose.ui.text.AnnotatedString {
    return buildAnnotatedString {
        append(value)
        val needle = query.trim()
        if (needle.isEmpty()) return@buildAnnotatedString

        var cursor = 0
        while (cursor < value.length) {
            val start = value.indexOf(needle, cursor, ignoreCase = true)
            if (start < 0) break
            addStyle(
                SpanStyle(color = accent, fontWeight = FontWeight.Bold),
                start,
                start + needle.length
            )
            cursor = start + needle.length
        }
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
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                eyebrow.uppercase(),
                color = accent,
                fontSize = 9.sp,
                letterSpacing = 1.8.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Text(
                title,
                color = Color.White,
                fontSize = 25.sp,
                lineHeight = 29.sp,
                fontWeight = FontWeight.Light,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!detail.isNullOrBlank()) {
                Text(detail, color = Color(0xFF92959B), fontSize = 11.sp, maxLines = 1)
            }
        }
        trailing()
    }
}

/**
 * Reusable compact track row for both the queue and library. Square artwork, two-level metadata,
 * restrained current-track treatment and a real trailing-action slot.
 */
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
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .background(if (current) accent.copy(alpha = 0.075f) else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(50.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color(0xFF1B1D20))
                .border(1.dp, Color.White.copy(alpha = 0.055f), RoundedCornerShape(2.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (artwork != null) {
                Image(
                    bitmap = artwork.asImageBitmap(),
                    contentDescription = "$album artwork",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Text(
                    indexLabel ?: "♫",
                    color = if (current) accent else Color(0xFF777B82),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = highlightedLibraryText(title, highlightQuery, accent),
                color = if (current) Color.White else Color(0xFFE7E8EA),
                fontSize = 14.sp,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = highlightedLibraryText(artist, highlightQuery, accent),
                color = Color(0xFFA0A3A8),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = highlightedLibraryText(album, highlightQuery, accent),
                color = Color(0xFF777B82),
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        trailing()
    }
}

/** Flat, four-destination navigation inspired by the Walkman's simple source selector. */
internal data class WalkmanDestination(
    val id: String,
    val label: String,
    val glyph: String
)

@Composable
internal fun WalkmanBottomNavigation(
    destinations: List<WalkmanDestination>,
    selectedId: String,
    accent: Color,
    onSelect: (String) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .background(Color(0xFF08090B))
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.065f),
                shape = RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)
            )
            .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        destinations.forEach { destination ->
            val selected = destination.id == selectedId
            Column(
                modifier = Modifier.weight(1f)
                    .clip(RoundedCornerShape(3.dp))
                    .heightIn(min = 48.dp)
                    .background(if (selected) accent.copy(alpha = 0.09f) else Color.Transparent)
                    .clickable(role = Role.Tab) { onSelect(destination.id) }
                    .padding(vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    destination.glyph,
                    color = if (selected) accent else Color(0xFF858990),
                    fontSize = 17.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                )
                Text(
                    destination.label,
                    color = if (selected) accent else Color(0xFF858990),
                    fontSize = 9.sp,
                    letterSpacing = 0.7.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1
                )
                Box(
                    Modifier.width(if (selected) 14.dp else 0.dp)
                        .height(2.dp)
                        .background(accent, RoundedCornerShape(1.dp))
                )
            }
        }
    }
}

/** Horizontal source selector styled as a Walkman library filter rail. */
@Composable
internal fun WalkmanCategorySelector(
    categories: List<String>,
    selected: String,
    accent: Color,
    onSelect: (String) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .background(Color(0xFF0D0E10))
            .padding(horizontal = 2.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        categories.forEach { category ->
            val active = category == selected
            Column(
                modifier = Modifier.heightIn(min = 48.dp).clickable(role = Role.Tab) { onSelect(category) },
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    category.uppercase(),
                    color = if (active) Color.White else Color(0xFF858990),
                    fontSize = 10.sp,
                    letterSpacing = 0.9.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                )
                Box(
                    Modifier.width(if (active) 22.dp else 0.dp)
                        .height(2.dp)
                        .background(accent, RoundedCornerShape(1.dp))
                )
            }
        }
    }
}


/** Artwork-forward album, artist and playlist row using the restrained Walkman collection hierarchy. */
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
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(Color(0xFF111316))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(56.dp)
                .clip(if (circularArtwork) RoundedCornerShape(50) else RoundedCornerShape(2.dp))
                .background(Color(0xFF202328))
                .border(1.dp, Color.White.copy(alpha = 0.07f),
                    if (circularArtwork) RoundedCornerShape(50) else RoundedCornerShape(2.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (artwork != null) {
                Image(
                    bitmap = artwork.asImageBitmap(),
                    contentDescription = "$title artwork",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Text(glyph, color = accent, fontSize = 27.sp, fontWeight = FontWeight.Light)
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = Color(0xFFF2F2F0), fontSize = 14.sp,
                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = Color(0xFF92969D), fontSize = 9.sp,
                letterSpacing = 0.8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.width(28.dp).height(2.dp).background(accent.copy(alpha = 0.75f)))
        }
        trailing()
    }
    Spacer(Modifier.height(5.dp))
}

/** Compact collection detail banner shared by album, artist and playlist screens. */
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
            .background(Color(0xFF141619), RoundedCornerShape(3.dp))
            .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(3.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(104.dp).clip(RoundedCornerShape(2.dp))
                .background(Color(0xFF202328)),
            contentAlignment = Alignment.Center
        ) {
            if (artwork != null) {
                Image(bitmap = artwork.asImageBitmap(), contentDescription = "$title artwork",
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text(glyph, color = accent, fontSize = 34.sp, fontWeight = FontWeight.Light)
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("COLLECTION", color = accent, fontSize = 9.sp, letterSpacing = 1.4.sp)
            Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Medium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = Color(0xFF96999F), fontSize = 9.sp, letterSpacing = 0.7.sp)
            Text(
                "▶  PLAY",
                modifier = Modifier.clip(RoundedCornerShape(2.dp))
                    .background(if (enabled) accent else accent.copy(alpha = 0.22f))
                    .clickable(enabled = enabled, onClick = onPlay)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                color = if (enabled) Color(0xFF101113) else Color(0xFF777777),
                fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp
            )
        }
    }
}

/** Deliberate empty state for a library category with no user-created content. */
@Composable
internal fun WalkmanEmptyLibraryState(
    title: String,
    detail: String,
    accent: Color,
    glyph: String
) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 34.dp, horizontal = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Text(glyph, color = accent.copy(alpha = 0.8f), fontSize = 34.sp)
        Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        Text(detail, color = Color(0xFF92969D), fontSize = 12.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}


/** Quiet, tracked label used to group controls on Walkman internal screens. */
@Composable
internal fun WalkmanSectionLabel(
    title: String,
    accent: Color,
    detail: String? = null
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 7.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            title.uppercase(),
            color = accent,
            fontSize = 10.sp,
            letterSpacing = 1.45.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!detail.isNullOrBlank()) {
            Text(
                detail,
                color = Color(0xFF92969D),
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }
        Box(
            Modifier.fillMaxWidth().height(1.dp)
                .background(Color.White.copy(alpha = 0.07f))
        )
    }
}
