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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File

// YouTube sign-in screen. YouTube can block anonymous downloads with
// "Sign in to confirm you're not a bot". Signing in here lets MultiDL save the
// session cookies and pass them to yt-dlp for every download.

internal fun youtubeCookieFile(context: android.content.Context): File =
    File(context.filesDir, "youtube_cookies.txt")

@Suppress("DEPRECATION")
private fun youtubeCookieHeader(): String {
    val manager = CookieManager.getInstance()
    manager.flush()
    return listOf(
        manager.getCookie("https://www.youtube.com").orEmpty(),
        manager.getCookie("https://youtube.com").orEmpty()
    ).joinToString("; ").trim(' ', ';')
}

private fun hasYouTubeSessionCookies(header: String): Boolean {
    val names = header.split(";")
        .map { it.substringBefore("=").trim().lowercase() }
        .toSet()

    // These are set once the person is actually in a Google/YouTube account,
    // not for anonymous visitors.
    return setOf("sid", "hsid", "ssid", "login_info").any { it in names }
}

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
    onSaved: () -> Unit,
    onSignedOut: () -> Unit
) {
    val context = LocalContext.current
    val colors = LocalAppColors.current
    val alreadySaved = remember { youtubeCookieFile(context).isFile }

    var status by remember {
        mutableStateOf(
            if (alreadySaved)
                "You are signed in. Cookies are ready for YouTube downloads."
            else
                "Sign in below. Cookies are saved automatically once YouTube recognizes your account."
        )
    }
    var autoSaved by remember { mutableStateOf(alreadySaved) }

    fun persistCookies(header: String, automatic: Boolean): Boolean {
        if (!header.contains("=")) {
            status = "No cookies found yet. Open YouTube and sign in first."
            return false
        }

        youtubeCookieFile(context).writeText(buildNetscapeCookies(header))
        status = if (automatic)
            "Signed in — cookies saved automatically. You can close this screen."
        else
            "Cookies saved. You can close this screen."
        Toast.makeText(
            context,
            if (automatic) "YouTube cookies saved automatically" else "YouTube cookies saved",
            Toast.LENGTH_SHORT
        ).show()
        onSaved()
        return true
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
            color = colors.muted,
            modifier = Modifier.padding(vertical = 10.dp)
        )

        Text(
            text = "Privacy: you sign in directly with YouTube. MultiDL does not log or upload your account details; it only keeps the session cookie on this device so YouTube allows downloads.",
            color = colors.muted,
            fontSize = 12.sp
        )

        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.loadWithOverviewMode = true
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            if (autoSaved) return

                            val header = youtubeCookieHeader()
                            if (hasYouTubeSessionCookies(header) &&
                                persistCookies(header, automatic = true)
                            ) {
                                autoSaved = true
                            }
                        }
                    }
                    loadUrl("https://www.youtube.com/")
                }
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(vertical = 10.dp)
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                modifier = Modifier.weight(1f),
                onClick = { persistCookies(youtubeCookieHeader(), automatic = false) }
            ) {
                Text("Save again")
            }

            OutlinedButton(
                modifier = Modifier.weight(1f),
                onClick = {
                    CookieManager.getInstance().removeAllCookies(null)
                    youtubeCookieFile(context).delete()
                    autoSaved = false
                    status = "Signed out. Sign in again to restore YouTube downloads."
                    onSignedOut()
                    Toast.makeText(context, "YouTube cookies cleared", Toast.LENGTH_SHORT).show()
                }
            ) {
                Text("Sign out")
            }
        }
    }
}
