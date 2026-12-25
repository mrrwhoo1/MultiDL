package com.mrrwhoo1.multidl

import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

// In-app Android WebView for browsing to file links (ZIP, RAR, EXE, ISO, MP4, ...).
// Direct links and Content-Disposition downloads are handed to MultiDL's own
// stdlib Python download engine instead of being opened by WebView.

private fun resolveAddress(input: String): String {
    val trimmed = input.trim()
    if (trimmed.isBlank()) return "about:blank"
    if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
        return trimmed
    }
    if (Regex("^[\\w.-]+\\.[a-z]{2,}(/.*)?$", RegexOption.IGNORE_CASE).matches(trimmed)) {
        return "https://$trimmed"
    }
    return "https://duckduckgo.com/?q=" + Uri.encode(trimmed)
}

@Composable
internal fun WebScreen(
    initialUrl: String = "",
    onBack: () -> Unit,
    onDirectFile: (url: String, contentDisposition: String) -> String
) {
    val colors = LocalAppColors.current
    val focusManager = LocalFocusManager.current

    var address by rememberSaveable { mutableStateOf(resolveAddress(initialUrl)) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    val currentOnDirectFile by rememberUpdatedState(onDirectFile)

    fun load(url: String) {
        val resolved = resolveAddress(url)
        address = resolved
        focusManager.clearFocus()
        webViewRef?.loadUrl(resolved)
    }

    BackHandler {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onBack()
        }
    }

    LaunchedEffect(notice) {
        if (notice.isNotBlank()) {
            kotlinx.coroutines.delay(3500)
            notice = ""
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .background(colors.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back to MultiDL",
                    tint = colors.text
                )
            }

            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = {
                    Text("Enter a website or file link", color = colors.muted)
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go
                ),
                keyboardActions = KeyboardActions(onGo = { load(address) }),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = colors.text,
                    unfocusedTextColor = colors.text,
                    focusedBorderColor = colors.accent,
                    unfocusedBorderColor = colors.border,
                    cursorColor = colors.accent,
                    focusedContainerColor = colors.panel.copy(alpha = 0.95f),
                    unfocusedContainerColor = colors.panel.copy(alpha = 0.95f)
                )
            )

            IconButton(
                onClick = { webViewRef?.goForward() },
                enabled = canGoForward
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = "Forward",
                    tint = if (canGoForward) colors.text else colors.muted
                )
            }

            IconButton(onClick = { webViewRef?.reload() }) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "Reload",
                    tint = colors.text
                )
            }
        }

        if (notice.isNotBlank()) {
            Text(
                text = notice,
                color = colors.accent,
                fontSize = 13.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
            )
        }

        Text(
            text = "File links are detected automatically and sent to MultiDL's downloader.",
            color = colors.muted,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
        )

        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(14.dp)),
            factory = { context ->
                WebView(context).apply {
                    webViewRef = this

                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.setSupportZoom(true)
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.javaScriptCanOpenWindowsAutomatically = true
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    settings.allowFileAccess = false

                    val webView = this
                    CookieManager.getInstance().apply {
                        setAcceptCookie(true)
                        setAcceptThirdPartyCookies(webView, true)
                    }

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView,
                            request: android.webkit.WebResourceRequest
                        ): Boolean {
                            val link = request.url.toString()
                            if (DirectLinks.isDirectFileUrl(link)) {
                                notice = "Added " + currentOnDirectFile(link, "") + " to downloads"
                                return true
                            }
                            val scheme = request.url.scheme?.lowercase()
                            if (request.isForMainFrame && scheme != "http" && scheme != "https") {
                                return true
                            }
                            return false
                        }

                        override fun doUpdateVisitedHistory(
                            view: WebView,
                            url: String?,
                            isReload: Boolean
                        ) {
                            if (!url.isNullOrBlank()) address = url
                            canGoBack = view.canGoBack()
                            canGoForward = view.canGoForward()
                        }

                        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                            if (!url.isNullOrBlank()) address = url
                            canGoBack = view.canGoBack()
                            canGoForward = view.canGoForward()
                        }

                        override fun onPageFinished(view: WebView, url: String?) {
                            canGoBack = view.canGoBack()
                            canGoForward = view.canGoForward()
                        }
                    }

                    // Fires for Content-Disposition downloads and file links with no extension.
                    setDownloadListener { url, _, contentDisposition, _, _ ->
                        notice = "Added " + currentOnDirectFile(url, contentDisposition.orEmpty()) +
                            " to downloads"
                    }

                    loadUrl(resolveAddress(initialUrl))
                }
            },
            onRelease = { view ->
                webViewRef = null
                view.destroy()
            }
        )
    }
}
