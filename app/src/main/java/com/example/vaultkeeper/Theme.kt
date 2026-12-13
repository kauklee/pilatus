package com.example.vaultkeeper

import androidx.compose.ui.graphics.Color

object Palette {
    val primary = Color(0xFF2D3A4F)
    val bg = Color(0xFFF4F5F7)
    val muted = Color(0xFF6B7280)
    val border = Color(0xFFD9DCE1)
    val danger = Color(0xFFB03A2E)

    /** Swatches offered when creating a category. All are dark enough for white text. */
    val categoryColors: List<Int> = listOf(
        0xFFD35400.toInt(), // orange
        0xFF2E86C1.toInt(), // blue
        0xFFC0392B.toInt(), // red
        0xFF1E8449.toInt(), // green
        0xFF8E44AD.toInt(), // purple
        0xFF148F77.toInt(), // teal
        0xFFC2185B.toInt(), // pink
        0xFF9A7D0A.toInt(), // gold
        0xFF5D6D7E.toInt(), // slate
        0xFF3F51B5.toInt(), // indigo
    )
}
