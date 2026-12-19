package com.mrrwhoo1.multidl

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Settings screen.

@Composable
internal fun SettingsScreen(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    accentTheme: AccentTheme,
    onAccentThemeChange: (AccentTheme) -> Unit,
                           youtubeSignedIn: Boolean,
                           onOpenYouTubeLogin: () -> Unit,
                           onOpenAbout: () -> Unit,
                           onOpenLicences: () -> Unit,
                           onSendFeedback: () -> Unit,
                           onBack: () -> Unit
) {
    val colors = LocalAppColors.current

    Column(
        modifier = Modifier
        .fillMaxSize()
        .statusBarsPadding()
        .navigationBarsPadding()
        .padding(horizontal = 20.dp)
    ) {
        ScreenHeader(title = "Settings", onBack = onBack)

        Spacer(modifier = Modifier.height(20.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = colors.panel.copy(alpha = 0.93f)
        ) {
            Column {
                // Theme selector: System (follow the phone), Light or Dark.
                Column(
                    modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                ) {
                    Text(
                        text = "Theme",
                         color = colors.text,
                         fontWeight = FontWeight.SemiBold,
                         fontSize = 16.sp
                    )

                    Text(
                        text = when (themeMode) {
                            ThemeMode.SYSTEM -> "Follows your phone's light or dark setting"
                            ThemeMode.LIGHT -> "Always light"
                            ThemeMode.DARK -> "Always dark"
                        },
                         color = colors.muted,
                         fontSize = 13.sp
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            ThemeMode.SYSTEM to "System",
                            ThemeMode.LIGHT to "Light",
                            ThemeMode.DARK to "Dark"
                        ).forEach { (mode, label) ->
                            FilterChip(
                                selected = themeMode == mode,
                                onClick = { onThemeModeChange(mode) },
                                label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = colors.accent.copy(alpha = 0.22f),
                                    selectedLabelColor = colors.text,
                                    labelColor = colors.muted
                                )
                            )
                        }
                    }
                }

                // Thin divider
                Box(
                    modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(1.dp)
                    .background(colors.border.copy(alpha = 0.4f))
                )

                // Colour theme: changes the accent and the tint of the whole app.
                // It works with Light, Dark and System, so any colour can be used with any of them.
                Column(
                    modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                ) {
                    Text(
                        text = "Colour theme",
                        color = colors.text,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp
                    )

                    Text(
                        text = "${accentTheme.label} · works in light and dark mode",
                        color = colors.muted,
                        fontSize = 13.sp
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AccentTheme.values().forEach { theme ->
                            val selected = theme == accentTheme

                            Column(
                                modifier = Modifier.clickable { onAccentThemeChange(theme) },
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(theme.swatch)
                                    .border(
                                        width = if (selected) 3.dp else 1.dp,
                                        color = if (selected) colors.text else colors.border,
                                        shape = CircleShape
                                    ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (selected) {
                                        Text(
                                            text = "✓",
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 18.sp
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(4.dp))

                                Text(
                                    text = theme.label,
                                    color = if (selected) colors.text else colors.muted,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }

                // Thin divider
                Box(
                    modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(1.dp)
                    .background(colors.border.copy(alpha = 0.4f))
                )

                // YouTube sign-in row. Saves cookies so YouTube's bot check can be skipped.
                Row(
                    modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenYouTubeLogin() }
                    .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "YouTube sign-in",
                            color = colors.text,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp
                        )
                        Text(
                            text = if (youtubeSignedIn)
                                "Signed in — cookies are used for YouTube downloads"
                            else
                                "Sign in once — cookies save automatically",
                            color = colors.muted,
                            fontSize = 13.sp
                        )
                    }

                    Text("›", color = colors.muted, fontSize = 22.sp)
                }

                // Divider between YouTube sign-in and About.
                Box(
                    modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(1.dp)
                    .background(colors.border.copy(alpha = 0.4f))
                )

                // About row
                Row(
                    modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenAbout() }
                    .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "About",
                         color = colors.text,
                         fontWeight = FontWeight.SemiBold,
                         fontSize = 16.sp,
                         modifier = Modifier.weight(1f)
                    )

                    Text("›", color = colors.muted, fontSize = 22.sp)
                }

                // Divider between About and Licences.
                Box(
                    modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(1.dp)
                    .background(colors.border.copy(alpha = 0.4f))
                )

                // Open-source licences row.
                Row(
                    modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenLicences() }
                    .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Open-source licences",
                             color = colors.text,
                             fontWeight = FontWeight.SemiBold,
                             fontSize = 16.sp
                        )
                        Text(
                            text = "View MultiDL's licence",
                             color = colors.muted,
                             fontSize = 13.sp
                        )
                    }

                    Text("›", color = colors.muted, fontSize = 22.sp)
                }

                // Divider between Licences and Feedback.
                Box(
                    modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(1.dp)
                    .background(colors.border.copy(alpha = 0.4f))
                )

                // Feedback row: opens the person's email app, addressed to the developer.
                Row(
                    modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSendFeedback() }
                    .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Send feedback",
                             color = colors.text,
                             fontWeight = FontWeight.SemiBold,
                             fontSize = 16.sp
                        )
                        Text(
                            text = "Opens your email app to message the developer",
                             color = colors.muted,
                             fontSize = 13.sp
                        )
                    }

                    Text("›", color = colors.muted, fontSize = 22.sp)
                }
            }
        }
    }
}
