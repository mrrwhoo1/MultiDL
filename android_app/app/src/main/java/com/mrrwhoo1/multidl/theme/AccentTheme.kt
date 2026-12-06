package com.mrrwhoo1.multidl

import androidx.compose.ui.graphics.Color

// Colour themes: an accent colour plus a matching tint for the whole app.
//
// This is separate from Light / Dark / System (see ThemeMode). The person picks one of each,
// so every colour theme has a dark version and a light version.
//
// To add a theme: add a line to the enum below, add its two palettes underneath, and add
// a branch to palette(). Nothing else needs to change.

// The key under which the choice is saved (same prefs file as KEY_THEME_MODE).
internal const val KEY_ACCENT_THEME = "accent_theme"

internal enum class AccentTheme(
    val saved: String,
    val label: String,
    // The colour of the circle shown in Settings.
    val swatch: Color
) {
    INDIGO("indigo", "Indigo", Color(0xFF7C83FF)),   // the original MultiDL look
    ORANGE("orange", "Orange", Color(0xFFE5651A)),
    GREEN("green", "Green", Color(0xFF2EA862)),
    RED("red", "Red", Color(0xFFEA5565)),
    TEAL("teal", "Teal", Color(0xFF1FA195));

    /** The full set of colours for this theme, in light or dark mode. */
    fun palette(isDark: Boolean): AppColors = when (this) {
        INDIGO -> if (isDark) DarkPalette else LightPalette
        ORANGE -> if (isDark) OrangeDark else OrangeLight
        GREEN -> if (isDark) GreenDark else GreenLight
        RED -> if (isDark) RedDark else RedLight
        TEAL -> if (isDark) TealDark else TealLight
    }

    companion object {
        /** Turns the saved text back into a theme. Anything unknown means INDIGO. */
        fun fromSaved(text: String?): AccentTheme =
            values().firstOrNull { it.saved == text } ?: INDIGO
    }
}

// Rules in every palette (the same ones the original palettes follow):
//  - file rows are LIGHTER than the panel they sit on,
//  - the accent keeps white text readable on buttons,
//  - the background, panel, row and border all lean towards the theme's colour.

// ---------- Orange ----------
private val OrangeDark = AppColors(
    background = Color(0xFF1A1310),
    panel = Color(0xFF2B201A),
    row = Color(0xFF3A2C23),
    accent = Color(0xFFE5651A),
    text = Color.White,
    muted = Color(0xFFD2C1B6),
    overlay = Color(0xBB1A1310),
    border = Color(0xFF70594B),
    message = Color(0xFFFFC1C1)
)

private val OrangeLight = AppColors(
    background = Color(0xFFFBF5F0),
    panel = Color(0xFFF1E4DA),
    row = Color(0xFFFFFFFF),
    accent = Color(0xFFB84E06),
    text = Color(0xFF2A1D14),
    muted = Color(0xFF6B5546),
    overlay = Color(0xCCFBF5F0),
    border = Color(0xFFB59A88),
    message = Color(0xFFB3261E)
)

// ---------- Green ----------
private val GreenDark = AppColors(
    background = Color(0xFF0F1A13),
    panel = Color(0xFF1B2B21),
    row = Color(0xFF253A2C),
    accent = Color(0xFF2EA862),
    text = Color.White,
    muted = Color(0xFFB8CFBF),
    overlay = Color(0xBB0F1A13),
    border = Color(0xFF4F6B58),
    message = Color(0xFFFFC1C1)
)

private val GreenLight = AppColors(
    background = Color(0xFFF3F8F4),
    panel = Color(0xFFDDEBE1),
    row = Color(0xFFFFFFFF),
    accent = Color(0xFF1C7C45),
    text = Color(0xFF14231A),
    muted = Color(0xFF4C6455),
    overlay = Color(0xCCF3F8F4),
    border = Color(0xFF93AD9B),
    message = Color(0xFFB3261E)
)

// ---------- Red ----------
private val RedDark = AppColors(
    background = Color(0xFF1A1011),
    panel = Color(0xFF2D1A1C),
    row = Color(0xFF3C2427),
    accent = Color(0xFFEA5565),
    text = Color.White,
    muted = Color(0xFFD4BDC0),
    overlay = Color(0xBB1A1011),
    border = Color(0xFF755559),
    message = Color(0xFFFFC1C1)
)

private val RedLight = AppColors(
    background = Color(0xFFFBF3F3),
    panel = Color(0xFFF3DEDF),
    row = Color(0xFFFFFFFF),
    accent = Color(0xFFCC2F3F),
    text = Color(0xFF2A1618),
    muted = Color(0xFF6B4D50),
    overlay = Color(0xCCFBF3F3),
    border = Color(0xFFB89396),
    message = Color(0xFFB3261E)
)

// ---------- Teal ----------
private val TealDark = AppColors(
    background = Color(0xFF0F1A1C),
    panel = Color(0xFF1A2C2F),
    row = Color(0xFF243A3E),
    accent = Color(0xFF1FA195),
    text = Color.White,
    muted = Color(0xFFB5CDD0),
    overlay = Color(0xBB0F1A1C),
    border = Color(0xFF4E6E73),
    message = Color(0xFFFFC1C1)
)

private val TealLight = AppColors(
    background = Color(0xFFF2F8F8),
    panel = Color(0xFFD9EBEA),
    row = Color(0xFFFFFFFF),
    accent = Color(0xFF117A70),
    text = Color(0xFF132527),
    muted = Color(0xFF4A6568),
    overlay = Color(0xCCF2F8F8),
    border = Color(0xFF8FB0B3),
    message = Color(0xFFB3261E)
)
