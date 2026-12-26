package com.aurora.audio

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Compact Walkman-style section heading: small tracked eyebrow, quiet title and optional action.
 * Adapted as a native Compose component for Velora; visual hierarchy follows OpenWalkman's
 * restrained, information-first interface.
 */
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
    onClick: () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(if (current) accent.copy(alpha = 0.075f) else Color.Transparent)
            .clickable(onClick = onClick)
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
                title,
                color = if (current) Color.White else Color(0xFFE7E8EA),
                fontSize = 14.sp,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                artist,
                color = Color(0xFFA0A3A8),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                album,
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
                    .background(if (selected) accent.copy(alpha = 0.09f) else Color.Transparent)
                    .clickable { onSelect(destination.id) }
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
            .background(Color(0xFF0D0E10))
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        categories.forEach { category ->
            val active = category == selected
            Column(
                modifier = Modifier.clickable { onSelect(category) },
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
