package com.mrrwhoo1.multidl

import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File

// YouTube sign-in screen. YouTube can block anonymous downloads with
// "Sign in to confirm you're not a bot". Signing in here lets MultiDL save the
// session cookies and pass them to yt-dlp for every download.

internal fun youtubeCookieFile(context: android.content.Context): File =
    File(context.filesDir, "youtube_cookies.txt")

private fun buildNetscapeCookies(cookieHeader: String): String {
    val pairs = linkedMapOf<String, String>()
    cookieHeader.split(";").forEach { part ->
        val trimmed = part.trim()
        val name = trimmed.substringBefore("=", "")
        val value = trimmed.substringAfter("=", "")
        if (name.isNotBlank() && !pairs.containsKey(name)) pairs[name] = value
    }
    val lines = mutableListOf("# Netscape HTTP Cookie File")
    pairs.forEach { (name, value) ->
        lines.add(".youtube.com\tTRUE\t/\tTRUE\t2147483647\t$name\t$value")
    }
    return lines.joinToString("\n", postfix = "\n")
}

@Composable
internal fun YouTubeLoginScreen(
    onBack: () -> Unit,
    onSaved: () -> Unit
) {
    val context = LocalContext.current
    var status by remember {
        mutableStateOf(
            if (youtubeCookieFile(context).isFile)
                "You are signed in. Cookies will be used for YouTube downloads."
            else
                "Sign in below, then tap Save. YouTube may still ask you to confirm you are not a bot."
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(16.dp)
    ) {
        ScreenHeader(title = "YouTube sign-in", onBack = onBack)

        Text(
            text = status,
            color = LocalAppColors.current.muted,
            modifier = Modifier.padding(vertical = 12.dp)
        )

        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.loadWithOverviewMode = true
                    webViewClient = WebViewClient()
                    loadUrl("https://www.youtube.com/")
                }
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(12.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                modifier = Modifier.weight(1f),
                onClick = {
                    val manager = CookieManager.getInstance()
                    manager.flush()
                    val header = listOf(
                        manager.getCookie("https://www.youtube.com").orEmpty(),
                        manager.getCookie("https://youtube.com").orEmpty()
                    ).joinToString("; ").trim(' ', ';')

                    if (!header.contains("=")) {
                        status = "No cookies found yet. Open YouTube and sign in first."
                    } else {
                        youtubeCookieFile(context).writeText(buildNetscapeCookies(header))
                        Toast.makeText(context, "YouTube cookies saved", Toast.LENGTH_SHORT).show()
                        onSaved()
                        onBack()
                    }
                }
            ) {
                Text("Save cookies")
            }

            OutlinedButton(
                modifier = Modifier.weight(1f),
                onClick = {
                    CookieManager.getInstance().removeAllCookies(null)
                    youtubeCookieFile(context).delete()
                    status = "Signed out. Sign in again to restore YouTube downloads."
                    Toast.makeText(context, "YouTube cookies cleared", Toast.LENGTH_SHORT).show()
                }
            ) {
                Text("Sign out")
            }
        }
    }
}
