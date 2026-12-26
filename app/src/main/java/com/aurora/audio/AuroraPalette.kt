package com.aurora.audio

import androidx.compose.ui.graphics.Color

internal data class AuroraPalette(
    val id: String,
    val name: String,
    val accent: Color,
    val glow: Color,
    val secondary: Color,
    val tertiary: Color,
    val background: Color = Color(0xFF080B14),
    val panel: Color = Color(0xFF151B2B)
)

internal object AuroraPalettes {
    val all = listOf(
        // OpenWalkman-inspired obsidian and warm-metal accent, implemented with native Compose.
        AuroraPalette("walkman", "Walkman Gold", Color(0xFFF5CE79), Color(0xFF9A7738), Color(0xFFE6B85C), Color(0xFFFFE7A8), Color(0xFF090A0C), Color(0xFF191A1D)),
        AuroraPalette("aurora", "Velora Blue", Color(0xFF8DAEFF), Color(0xFF315FA8), Color(0xFF65DCEB), Color(0xFFB6A0FF)),
        AuroraPalette("arctic", "Arctic Cyan", Color(0xFF62DDF5), Color(0xFF167D9D), Color(0xFF8EBBFF), Color(0xFFC1F5F3)),
        AuroraPalette("violet", "Nebula Violet", Color(0xFFB69CFF), Color(0xFF6848B8), Color(0xFF78C9FF), Color(0xFFFFA8D5)),
        AuroraPalette("emerald", "Emerald", Color(0xFF62D6B0), Color(0xFF187E65), Color(0xFF77D9E8), Color(0xFFB6E6A0)),
        AuroraPalette("rose", "Rose Quartz", Color(0xFFFF91B8), Color(0xFF9D456C), Color(0xFFFFC1A1), Color(0xFFB6A7FF)),
        AuroraPalette("amber", "Solar Amber", Color(0xFFFFBE70), Color(0xFF9D632A), Color(0xFFFFE29A), Color(0xFFFF9B9B)),
        AuroraPalette("nocturne", "Premium Nocturne", Color(0xFFB78AF4), Color(0xFF592E95), Color(0xFFAA1631), Color(0xFF9864C6), Color(0xFF0A0510), Color(0xFF1A1028))
    )

    fun find(id: String): AuroraPalette = all.firstOrNull { it.id == id } ?: all.first()
}
