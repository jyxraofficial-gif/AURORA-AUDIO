package com.aurora.audio

import androidx.compose.ui.graphics.Color

internal data class AuroraPalette(
    val id: String,
    val name: String,
    val accent: Color,
    val glow: Color
)

internal object AuroraPalettes {
    val all = listOf(
        AuroraPalette("aurora", "Aurora Blue", Color(0xFF8DAEFF), Color(0xFF315FA8)),
        AuroraPalette("arctic", "Arctic Cyan", Color(0xFF62DDF5), Color(0xFF167D9D)),
        AuroraPalette("violet", "Nebula Violet", Color(0xFFB69CFF), Color(0xFF6848B8)),
        AuroraPalette("emerald", "Emerald", Color(0xFF62D6B0), Color(0xFF187E65)),
        AuroraPalette("rose", "Rose Quartz", Color(0xFFFF91B8), Color(0xFF9D456C)),
        AuroraPalette("amber", "Solar Amber", Color(0xFFFFBE70), Color(0xFF9D632A))
    )

    fun find(id: String): AuroraPalette = all.firstOrNull { it.id == id } ?: all.first()
}
