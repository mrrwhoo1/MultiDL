package com.mrrwhoo1.multidl

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import androidx.activity.result.IntentSenderRequest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import android.webkit.CookieManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import com.chaquo.python.Python
import org.json.JSONObject

// App state, download logic and screen switching. The screens it shows live in their own files.

/**
 * Holds all app state and the download logic, and decides which screen to show.
 * The screens below are "dumb": they only draw what they are given.
 */
@Composable
internal fun MultiDLScreen(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    accentTheme: AccentTheme,
    onAccentThemeChange: (AccentTheme) -> Unit,
    sharedUrl: String? = null,
    shareRequestId: Int = 0,
    onSharedUrlConsumed: () -> Unit = {}
) {
    var url by rememberSaveable { mutableStateOf("") }
    var selectedFormat by rememberSaveable { mutableStateOf("HD") }
    var screen by rememberSaveable { mutableStateOf(Screen.Home) }

    // A link shared from another app lands in the URL box on the Home screen.
    // The id makes sharing the same link twice still refill the box.
    LaunchedEffect(shareRequestId) {
        if (shareRequestId > 0 && !sharedUrl.isNullOrBlank()) {
            url = sharedUrl
            screen = Screen.Home
            onSharedUrlConsumed()
        }
    }

    // UI state that must survive rotation lives in DownloadCenter.
    val message = DownloadCenter.uiMessage
    val playlistChoice = DownloadCenter.playlistChoiceUrl
    val playlistPreview = DownloadCenter.playlistPreview

    // The queue lives in DownloadCenter, not in this screen, so it survives this screen
    // being rebuilt. Everything below is just read from it.
    val downloadQueue = DownloadCenter.queue
    val activeDownload = downloadQueue.firstOrNull { it.state == DownloadState.DOWNLOADING }
    val isDownloading = activeDownload != null
    val downloadProgress = activeDownload?.progress ?: 100
    val downloadStatus = activeDownload?.status ?: "Preparing download…"
    var downloadedFiles by remember {
        mutableStateOf<List<DownloadedMedia>>(emptyList())
    }

    val activityContext = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var youtubeCookiesReady by remember {
        mutableStateOf(youtubeCookieFile(activityContext).isFile)
    }

    // "What's new" is tied to the installed version so it appears on a fresh install or
    // an upgrade, and stays dismissed once the person has seen or cancelled it.
    val whatsNewPrefs = remember {
        activityContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    val appVersionInfo = remember {
        try {
            activityContext.packageManager.getPackageInfo(activityContext.packageName, 0)
        } catch (e: Exception) {
            null
        }
    }
    val appVersionCode = appVersionInfo?.let {
        PackageInfoCompat.getLongVersionCode(it).toInt()
    } ?: 0
    val appVersionName = appVersionInfo?.versionName ?: "MultiDL"

    var showWhatsNew by rememberSaveable {
        mutableStateOf(
            appVersionCode > 0 &&
                whatsNewPrefs.getInt(KEY_LAST_SEEN_WHATS_NEW_VERSION, 0) < appVersionCode
        )
    }

    // The bot-check prompt is driven by the failure text, but only once per failure.
    var showYouTubeSignInPrompt by rememberSaveable { mutableStateOf(false) }
    var handledYouTubeSignInError by rememberSaveable { mutableStateOf("") }

    // Set only after a single-photo TikTok post is found to have background audio.
    var photoAudioChoiceUrl by rememberSaveable { mutableStateOf<String?>(null) }

    // yt-dlp puts its real error in the message, prefixed by diagnostics such as
    // "cookies=missing". Match YouTube bot/session failures without firing on unrelated errors.
    fun isYouTubeSignInRequiredError(text: String): Boolean {
        val lower = text.lowercase()
        if (!lower.contains("youtube") && !lower.contains("youtu.be")) return false

        // Python prefixes failures as "diag[...] | cookies=... | <real reason>".
        // Only the real reason should trigger the prompt; saved-cookie diagnostics
        // are present on ordinary errors too.
        val parts = text.split(" | ", limit = 3)
        val reason = parts.getOrNull(2)?.lowercase() ?: lower
        val diagnostics = parts.getOrNull(1)?.lowercase().orEmpty()

        val asksForSignIn = reason.contains("sign in") ||
            reason.contains("not a bot") ||
            reason.contains("bot check") ||
            reason.contains("login required") ||
            reason.contains("cookie") ||
            reason.contains("session")

        val looksLikeMissingCookieGate =
            (diagnostics.contains("cookies=none") || diagnostics.contains("cookies=missing")) &&
                (reason.contains("403") || reason.contains("forbidden") || reason.contains("bot"))

        return asksForSignIn || looksLikeMissingCookieGate
    }

    fun dismissWhatsNew(openSettings: Boolean) {
        whatsNewPrefs.edit()
            .putInt(KEY_LAST_SEEN_WHATS_NEW_VERSION, appVersionCode)
            .apply()
        showWhatsNew = false
        if (openSettings) screen = Screen.Settings

        // If a YouTube failure arrived while the dialog was open, show it afterwards.
        if (message.isNotBlank() &&
            handledYouTubeSignInError != message &&
            isYouTubeSignInRequiredError(message)
        ) {
            showYouTubeSignInPrompt = true
        }
    }

    fun handleYouTubeSignInPrompt(goToLogin: Boolean) {
        handledYouTubeSignInError = message
        showYouTubeSignInPrompt = false
        if (goToLogin) {
            DownloadCenter.setMessage("")
            screen = Screen.YouTubeLogin
        }
    }

    LaunchedEffect(message) {
        if (!showWhatsNew &&
            message.isNotBlank() &&
            handledYouTubeSignInError != message &&
            isYouTubeSignInRequiredError(message)
        ) {
            showYouTubeSignInPrompt = true
        }
    }

    fun refreshDownloads() {
        val resolver = activityContext.contentResolver

        // Diagnostics: filter Logcat by "MultiDL". Permission value 0 = granted, -1 = denied.
        Log.d(
            "MultiDL",
            "SDK=${Build.VERSION.SDK_INT}, " +
            "video=${ContextCompat.checkSelfPermission(activityContext, Manifest.permission.READ_MEDIA_VIDEO)}, " +
            "audio=${ContextCompat.checkSelfPermission(activityContext, Manifest.permission.READ_MEDIA_AUDIO)}, " +
            "readExt=${ContextCompat.checkSelfPermission(activityContext, Manifest.permission.READ_EXTERNAL_STORAGE)}, " +
            "writeExt=${ContextCompat.checkSelfPermission(activityContext, Manifest.permission.WRITE_EXTERNAL_STORAGE)}"
        )

        val projection = arrayOf(
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED
        )

        // On Android 10+ we can scope to the app's public folder via RELATIVE_PATH.
        // On Android 7-9 RELATIVE_PATH does not exist, so we query by DATA path and
        // use the file collections (Downloads collection is API 29+).
        val sortOrder = "${MediaStore.MediaColumns.DATE_ADDED} DESC"

        val files = mutableListOf<DownloadedMedia>()
        val seenKeys = mutableSetOf<String>()

        data class QuerySpec(val uri: Uri, val selection: String, val args: Array<String>)

        val specs: List<QuerySpec> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relSelection = "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
            val relArgs = arrayOf("Download/MultiDL%")
            listOf(
                QuerySpec(MediaStore.Downloads.EXTERNAL_CONTENT_URI, relSelection, relArgs),
                QuerySpec(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, relSelection, relArgs),
                QuerySpec(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, relSelection, relArgs),
                QuerySpec(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, relSelection, relArgs)
            )
        } else {
            @Suppress("DEPRECATION")
            val base = android.os.Environment.getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_DOWNLOADS
            ).absolutePath
            val dataSelection = "${MediaStore.MediaColumns.DATA} LIKE ?"
            val dataArgs = arrayOf("$base/MultiDL/%")
            listOf(
                QuerySpec(MediaStore.Files.getContentUri("external"), dataSelection, dataArgs),
                QuerySpec(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, dataSelection, dataArgs),
                QuerySpec(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, dataSelection, dataArgs),
                QuerySpec(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, dataSelection, dataArgs)
            )
        }

        for (spec in specs) {
            val before = files.size
            try {
                resolver.query(spec.uri, projection, spec.selection, spec.args, sortOrder)?.use { cursor ->
                    val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                    val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val mimeColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                    val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                    val dateColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)

                    while (cursor.moveToNext()) {
                        val name = cursor.getString(nameColumn) ?: continue
                        val id = cursor.getLong(idColumn)
                        val mimeType = cursor.getString(mimeColumn) ?: "application/octet-stream"
                        val size = cursor.getLong(sizeColumn)
                        val dateAdded = cursor.getLong(dateColumn)

                        // Dedupe across collections with a stable key (not just _ID).
                        val dedupeKey = "${name.lowercase()}|$size|$dateAdded"
                        if (!seenKeys.add(dedupeKey)) continue

                        // Keep every file saved into Download/MultiDL, including ZIP, RAR,
                        // EXE, ISO and other direct downloads (not just video/audio/images).
                        files.add(
                            DownloadedMedia(
                                name = name,
                                uri = android.content.ContentUris.withAppendedId(spec.uri, id),
                                mimeType = mimeType,
                                size = size,
                                dateAdded = dateAdded
                            )
                        )
                    }
                }
            } catch (e: SecurityException) {
                // Media/storage permission not granted (yet): skip this collection.
                Log.w("MultiDL", "Scan blocked for ${spec.uri}: ${e.message}")
            } catch (e: Exception) {
                Log.w("MultiDL", "Scan failed for ${spec.uri}: ${e.message}")
            }
            Log.d("MultiDL", "Scan ${spec.uri} found ${files.size - before} new files")
        }

        downloadedFiles = files.sortedByDescending { it.dateAdded }
    }

    // Needed to see files saved by a previous install of the app (see Android scoped storage rules).
    // On Android 9 and below we also need WRITE_EXTERNAL_STORAGE to copy finished files into public Downloads.
    val storagePermissions = remember {
        if (Build.VERSION.SDK_INT >= 33) {
            arrayOf(
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_AUDIO,
                Manifest.permission.READ_MEDIA_IMAGES
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        } else {
            arrayOf(
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            )
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        // Runs after the user taps Allow or Deny: reload the list either way.
        refreshDownloads()
    }

    LaunchedEffect(Unit) {
        refreshDownloads()

        val missing = storagePermissions.any {
            ContextCompat.checkSelfPermission(activityContext, it) !=
            PackageManager.PERMISSION_GRANTED
        }

        if (missing) {
            permissionLauncher.launch(storagePermissions)
        }
    }

    fun openDownloadedFile(file: DownloadedMedia) {
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(file.uri, file.mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activityContext.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(activityContext, "No compatible app found to open this file.", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(activityContext, "Could not open this file.", Toast.LENGTH_LONG).show()
        }
    }

    // Files saved by an earlier install of the app no longer belong to this install, so
    // Android will not let the app delete them silently. It shows its own pop-up asking the
    // person to allow it, and this launcher receives their answer.
    val deleteConfirmLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            refreshDownloads()
            DownloadCenter.setMessage("")
        }
    }

    // Shows Android's "Allow MultiDL to delete this file?" pop-up.
    //  Android 11 and newer: MediaStore.createDeleteRequest builds it.
    //  Android 10: the SecurityException itself carries it (RecoverableSecurityException).
    fun askAndroidToDelete(file: DownloadedMedia, error: SecurityException?) {
        try {
            val intentSender = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                MediaStore.createDeleteRequest(
                    activityContext.contentResolver,
                    listOf(file.uri)
                ).intentSender

                Build.VERSION.SDK_INT == Build.VERSION_CODES.Q &&
                error is RecoverableSecurityException ->
                error.userAction.actionIntent.intentSender

                else -> null
            }

            if (intentSender != null) {
                deleteConfirmLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
            } else {
                DownloadCenter.setMessage("Could not delete file: ${error?.message ?: "permission denied"}")
            }
        } catch (e: Exception) {
            DownloadCenter.setMessage("Could not delete file: ${e.message ?: "unknown error"}")
        }
    }

    fun deleteDownloadedFile(file: DownloadedMedia) {
        try {
            val rowsDeleted = activityContext.contentResolver.delete(file.uri, null, null)

            if (rowsDeleted > 0) {
                refreshDownloads()
                DownloadCenter.setMessage("")
            } else {
                // Some phones delete nothing and raise no error for files this install
                // does not own. Treat that the same as being refused.
                askAndroidToDelete(file, null)
            }
        } catch (e: SecurityException) {
            askAndroidToDelete(file, e)
        } catch (e: Exception) {
            DownloadCenter.setMessage("Could not delete file: ${e.message ?: "unknown error"}")
        }
    }

    fun renameDownloadedFile(file: DownloadedMedia, requestedName: String) {
        val trimmed = requestedName.trim()
        if (trimmed.isBlank()) {
            DownloadCenter.setMessage("File name cannot be empty.")
            return
        }
        val extension = file.name.substringAfterLast('.', "")
        val safeName = trimmed.replace(Regex("[/\\\\]"), "_")
        val finalName = if (extension.isNotBlank() && !safeName.endsWith(".$extension", ignoreCase = true)) {
            "$safeName.$extension"
        } else safeName
            try {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, finalName)
                }
                val changed = activityContext.contentResolver.update(file.uri, values, null, null)
                if (changed > 0) {
                    refreshDownloads()
                    DownloadCenter.setMessage("Renamed to $finalName")
                } else {
                    DownloadCenter.setMessage("Could not rename this file.")
                }
            } catch (e: Exception) {
                DownloadCenter.setMessage("Could not rename file: ${e.message ?: "unknown error"}")
            }
    }

    // The download manager, and the code that actually runs downloads, live in
    // DownloadCenter (set up in MainActivity).
    val downloadManager = DownloadCenter.manager

    val seenFilesVersion = remember { DownloadCenter.filesVersion }
    LaunchedEffect(DownloadCenter.filesVersion) {
        if (DownloadCenter.filesVersion != seenFilesVersion) {
            refreshDownloads()
        }
    }

    // Opens the person's email app with a message to the developer ready to write.
    // Their email address is only shared if they choose to send the message.
    fun sendFeedbackEmail() {
        val feedbackEmail = "mrrwhoo3@gmail.com"

        val versionName = try {
            activityContext.packageManager
            .getPackageInfo(activityContext.packageName, 0)
            .versionName
        } catch (e: Exception) {
            "unknown"
        }

        // Blank space at the top to type in, details underneath that help with bug reports.
        val body = "\n\n\n---\n" +
        "App: MultiDL $versionName\n" +
        "Android: ${Build.VERSION.RELEASE}\n" +
        "Phone: ${Build.MANUFACTURER} ${Build.MODEL}\n"

        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:")
            putExtra(Intent.EXTRA_EMAIL, arrayOf(feedbackEmail))
            putExtra(Intent.EXTRA_SUBJECT, "MultiDL feedback")
            putExtra(Intent.EXTRA_TEXT, body)
        }

        try {
            activityContext.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            // No email app on this phone: copy the address so they can send it from anywhere.
            val clipboard = activityContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Feedback email", feedbackEmail))
            Toast.makeText(
                activityContext,
                "No email app found. Address copied: $feedbackEmail",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    // True for a YouTube link that has a list= part, e.g. watch?v=abc&list=xyz
    fun hasPlaylistParameter(link: String): Boolean {
        val uri = Uri.parse(link)
        val host = uri.host?.lowercase() ?: return false

        val isYouTube = host == "youtu.be" ||
        host == "youtube.com" ||
        host.endsWith(".youtube.com")

        return isYouTube && !uri.getQueryParameter("list").isNullOrBlank()
    }

    // youtube.com/playlist?list=xyz is only a playlist, there is no single video to pick.
    fun isPurePlaylistLink(link: String): Boolean {
        return Uri.parse(link).path?.startsWith("/playlist") == true
    }

    // Reads the playlist in Python (off the main thread, it needs the internet), then
    // shows the picker. State is stored in DownloadCenter so it survives rotation.
    fun queuePlaylist(link: String, format: String) {
        DownloadCenter.setMessage("Reading playlist…")

        Thread {
            try {
                val raw = Python.getInstance()
                .getModule("android_download_handler")
                .callAttr("list_playlist", link)
                .toString()

                val result = JSONObject(raw)

                if (!result.optBoolean("success")) {
                    val error = result.optString("error", "Unknown error")
                    val shown = if (DownloadCenter.looksLikeNetworkProblem(error)) {
                        "No internet connection. Check it and try again."
                    } else {
                        "Couldn't read the playlist: $error"
                    }
                    DownloadCenter.setMessage(shown)
                    return@Thread
                }

                val entries = result.getJSONArray("entries")
                val videos = (0 until entries.length()).map { i ->
                    val entry = entries.getJSONObject(i)
                    Pair(entry.getString("url"), entry.optString("title", ""))
                }
                val truncated = result.optBoolean("truncated")
                val playlistTitle = result.optString("title", "")

                if (videos.isEmpty()) {
                    DownloadCenter.setMessage("No downloadable videos found in that playlist.")
                } else {
                    // Do not queue anything yet: show the list so the person can choose.
                    DownloadCenter.setMessage("")
                    DownloadCenter.updatePlaylistPreview(
                        PlaylistPreview(
                            title = playlistTitle,
                            videos = videos.map { PlaylistVideo(url = it.first, title = it.second) },
                            truncated = truncated,
                            format = format
                        )
                    )
                }
            } catch (e: Exception) {
                DownloadCenter.setMessage("Couldn't read the playlist: ${e.message}")
            }
        }.start()
    }

    fun isSafeHttpUrl(link: String): Boolean {
        // Stricter than a prefix check: require http/https, a real host, no credentials,
        // and block obvious local/private targets to reduce SSRF-style misuse.
        if (link.length > 2048) return false
        val uri = try { Uri.parse(link.trim()) } catch (_: Exception) { return false }
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        if (!uri.userInfo.isNullOrBlank()) return false
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
        if (host.isBlank()) return false
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) return false

        // Literal IP checks (IPv4 / IPv6 loopback + common private/link-local ranges).
        val ipv4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
        if (ipv4.matches(host)) {
            val parts = host.split(".").mapNotNull { it.toIntOrNull() }
            if (parts.size != 4 || parts.any { it !in 0..255 }) return false
            val (a, b, _, _) = parts
            val privateV4 = a == 10 ||
                a == 127 ||
                (a == 169 && b == 254) ||
                (a == 192 && b == 168) ||
                (a == 172 && b in 16..31) ||
                a == 0
            if (privateV4) return false
        } else if (host.contains(":")) {
            // IPv6 literal (Uri host may be without brackets).
            val h = host.trim('[', ']')
            if (h == "::1" || h.startsWith("fe80:", true) || h.startsWith("fc", true) || h.startsWith("fd", true)) {
                return false
            }
        }

        return true
    }

    fun isTikTokPhotoCandidate(link: String): Boolean {
        val uri = try { Uri.parse(link) } catch (_: Exception) { return false }
        val host = uri.host?.lowercase() ?: return false
        val isTikTok = host == "tiktok.com" || host.endsWith(".tiktok.com")
        val isShortLink = host == "vm.tiktok.com" || host == "vt.tiktok.com"
        if (!isTikTok && !isShortLink) return false

        // Explicit /photo/ links and short links are checked even in video modes,
        // because the app auto-detects TikTok photo posts in those cases too.
        return selectedFormat == "Photos" ||
            isShortLink ||
            (uri.path ?: "").contains("/photo/", ignoreCase = true)
    }

    fun finishAddDownload(link: String, format: String) {
        DownloadCenter.setMessage("")
        downloadManager.addDownload(link, format)
        BatteryOptimization.askOnce(activityContext)
        url = ""
    }

    // Called by WebScreen when a direct file link or Content-Disposition download
    // is picked up while browsing. Uses MultiDL's own stdlib Python engine ("Files").
    fun queueWebFile(link: String, contentDisposition: String): String {
        if (!isSafeHttpUrl(link)) {
            DownloadCenter.setMessage("Blocked an unsafe download link.")
            return "blocked link"
        }
        val cookie = try {
            CookieManager.getInstance().getCookie(link).orEmpty().take(4096)
        } catch (_: Exception) {
            ""
        }
        downloadManager.addDownload(link, "Files", cookie, contentDisposition)
        BatteryOptimization.askOnce(activityContext)
        return DirectLinks.displayName(link, contentDisposition)
    }

    // Asks Python to read the post metadata first. No media is downloaded here.
    fun probeTikTokPhoto(link: String, format: String) {
        DownloadCenter.setMessage("Checking this photo post…")
        Thread {
            try {
                val raw = Python.getInstance()
                    .getModule("android_download_handler")
                    .callAttr("probe_tiktok_photo", link)
                    .toString()
                val result = JSONObject(raw)
                val count = result.optInt("count", 0)
                val hasAudio = result.optBoolean("has_audio", false)

                mainHandler.post {
                    if (result.optBoolean("success", false) && count == 1 && hasAudio) {
                        DownloadCenter.setMessage("")
                        photoAudioChoiceUrl = link
                    } else {
                        finishAddDownload(link, format)
                    }
                }
            } catch (e: Exception) {
                // Probing is best-effort: queue normally and let the downloader report errors.
                mainHandler.post { finishAddDownload(link, format) }
            }
        }.start()
    }

    fun startDownload() {
        val submittedUrl = url.trim()

        // A new attempt can show the sign-in prompt again, even for the same error text.
        handledYouTubeSignInError = ""

        when {
            submittedUrl.isBlank() -> {
                DownloadCenter.setMessage("Enter a link first.")
            }

            !isSafeHttpUrl(submittedUrl) -> {
                DownloadCenter.setMessage("Enter a valid URL starting with http:// or https://.")
            }

            // A link with list= in it: it is a playlist, or a video inside one.
            hasPlaylistParameter(submittedUrl) && selectedFormat != "Photos" -> {
                DownloadCenter.setMessage("")

                if (isPurePlaylistLink(submittedUrl)) {
                    queuePlaylist(submittedUrl, selectedFormat)
                } else {
                    DownloadCenter.setPlaylistChoice(submittedUrl)   // ask: just this video, or all of it?
                }
            }

            else -> {
                val format = selectedFormat
                if (isTikTokPhotoCandidate(submittedUrl)) {
                    probeTikTokPhoto(submittedUrl, format)
                } else {
                    finishAddDownload(submittedUrl, format)
                }
            }
        }
    }

    // System back gesture: About and Licences return to Settings.
    // WebScreen handles its own back gesture (WebView history first).
    BackHandler(enabled = screen != Screen.Home && screen != Screen.Web) {
        screen = when (screen) {
            Screen.About, Screen.Licences, Screen.YouTubeLogin -> Screen.Settings
            else -> Screen.Home
        }
    }
    // The list of videos in a playlist, shown after "Whole playlist" (or a /playlist link).
    playlistPreview?.let { preview ->
        PlaylistPickerDialog(
            preview = preview,
            onDownload = { chosen ->
                DownloadCenter.updatePlaylistPreview(null)
                downloadManager.addDownloads(
                    chosen.map { Pair(it.url, it.title) },
                    preview.format
                )
                BatteryOptimization.askOnce(activityContext)
                url = ""
                DownloadCenter.setMessage(
                    if (chosen.size == 1) "Added 1 video to the queue."
                    else "Added ${chosen.size} videos to the queue."
                )
            },
            onCancel = { DownloadCenter.updatePlaylistPreview(null) }
        )
    }

    // Asked only for links that have list= in them (see startDownload).
    playlistChoice?.let { link ->
        AlertDialog(
            onDismissRequest = { DownloadCenter.setPlaylistChoice(null) },
            title = { Text("Download the playlist?") },
            text = {
                Text("This link is part of a playlist. Download just this video, or every video in the playlist?")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        DownloadCenter.setPlaylistChoice(null)
                        queuePlaylist(link, selectedFormat)
                    }
                ) {
                    Text("Whole playlist")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        DownloadCenter.setPlaylistChoice(null)
                        downloadManager.addDownload(link, selectedFormat)
                        BatteryOptimization.askOnce(activityContext)
                        url = ""
                    }
                ) {
                    Text("Just this video")
                }
            }
        )
    }

    val dialogColors = LocalAppColors.current

    photoAudioChoiceUrl?.let { link ->
        AlertDialog(
            onDismissRequest = { photoAudioChoiceUrl = null },
            title = { Text("This photo has audio") },
            text = {
                Text(
                    "This TikTok post has one photo with background audio. " +
                        "Save just the image, or save the image and audio together as a video?"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        photoAudioChoiceUrl = null
                        finishAddDownload(link, "PhotosWithAudio")
                    }
                ) {
                    Text("Photo + audio")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        photoAudioChoiceUrl = null
                        finishAddDownload(link, "Photos")
                    }
                ) {
                    Text("Photo only")
                }
            }
        )
    }

    if (showWhatsNew) {
        AlertDialog(
            onDismissRequest = { dismissWhatsNew(false) },
            title = { Text("What's new in MultiDL $appVersionName") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "New Web tab: browse inside MultiDL and file links (ZIP, RAR, EXE, ISO, MP4 and more) are picked up automatically.",
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Direct file links now use MultiDL's own download engine with resume and support for browser login cookies.",
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "TikTok photo posts now save as separate images. Single photos with music can be saved as a video.",
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "New themes: System, Light and Dark, plus colour themes in Settings.",
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Optional YouTube sign-in saves cookies automatically and stays on this device.",
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "YouTube downloads are more reliable again. Unfinished downloads return after a restart, and downloads wait when your connection drops.",
                        color = dialogColors.muted
                    )
                    Text(
                        text = "Fixed saving images into Downloads/MultiDL and video/audio merging. The APK is now about 42 MB.",
                        color = dialogColors.muted
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { dismissWhatsNew(true) }) {
                    Text("Try them now")
                }
            },
            dismissButton = {
                TextButton(onClick = { dismissWhatsNew(false) }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showYouTubeSignInPrompt) {
        AlertDialog(
            onDismissRequest = { handleYouTubeSignInPrompt(false) },
            title = { Text("YouTube needs a sign-in") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "This download failed because YouTube wants confirmation that you're not a bot. Sign in once inside MultiDL and we'll use the session cookie only for downloads."
                    )
                    Text(
                        text = "Privacy: you sign in directly with YouTube. MultiDL does not log, upload or share your account details.",
                        color = dialogColors.muted
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { handleYouTubeSignInPrompt(true) }) {
                    Text("Sign in")
                }
            },
            dismissButton = {
                TextButton(onClick = { handleYouTubeSignInPrompt(false) }) {
                    Text("Cancel")
                }
            }
        )
    }

    AppBackground {
        when (screen) {
            Screen.Home -> HomeScreen(
                url = url,
                onUrlChange = {
                    url = it
                    DownloadCenter.setMessage("")
                },
                selectedFormat = selectedFormat,
                onFormatSelected = { selectedFormat = it },
                files = downloadedFiles,
                isDownloading = isDownloading,
                queuedDownloads = downloadQueue.count {
                    it.state == DownloadState.QUEUED
                },
                downloadProgress = downloadProgress,
                downloadStatus = downloadStatus,
                message = message,
                onOpenFile = { openDownloadedFile(it) },
                                      onDeleteFile = { deleteDownloadedFile(it) },
                                      onRenameFile = { file, newName -> renameDownloadedFile(file, newName) },
                                      onViewAll = { screen = Screen.AllDownloads },
                                      unfinishedDownloads = downloadQueue.count { it.isUnfinished() },
                                      onOpenDownloads = { screen = Screen.ActiveDownloads },
                                      onOpenWeb = { screen = Screen.Web },
                                      onOpenSettings = { screen = Screen.Settings },
                                      onDownload = { startDownload() }
            )

            Screen.Web -> WebScreen(
                initialUrl = url,
                onBack = { screen = Screen.Home },
                onDirectFile = { link, contentDisposition ->
                    queueWebFile(link, contentDisposition)
                }
            )

            Screen.AllDownloads -> AllDownloadsScreen(
                files = downloadedFiles,
                onOpenFile = { openDownloadedFile(it) },
                                                      onDeleteFile = { deleteDownloadedFile(it) },
                                                      onRenameFile = { file, newName -> renameDownloadedFile(file, newName) },
                                                      onBack = { screen = Screen.Home }
            )

            Screen.ActiveDownloads -> ActiveDownloadsScreen(
                downloads = downloadQueue,
                onBack = { screen = Screen.Home },
                isOnline = DownloadCenter.isOnline,
                onPause = { downloadManager.pause(it.id) },
                                                            onResume = { downloadManager.resume(it.id) },
                                                            onCancel = { downloadManager.cancel(it.id) }
            )

            Screen.Settings -> SettingsScreen(
                themeMode = themeMode,
                onThemeModeChange = onThemeModeChange,
                accentTheme = accentTheme,
                onAccentThemeChange = onAccentThemeChange,
                youtubeSignedIn = youtubeCookiesReady,
                onOpenYouTubeLogin = { screen = Screen.YouTubeLogin },
                onOpenAbout = { screen = Screen.About },
                onOpenLicences = { screen = Screen.Licences },
                onSendFeedback = { sendFeedbackEmail() },
                                              onBack = { screen = Screen.Home }
            )

            Screen.YouTubeLogin -> YouTubeLoginScreen(
                onBack = { screen = Screen.Settings },
                onSaved = { youtubeCookiesReady = true },
                onSignedOut = { youtubeCookiesReady = false }
            )

            Screen.About -> AboutScreen(
                onBack = { screen = Screen.Settings }
            )

            Screen.Licences -> LicencesScreen(
                onBack = { screen = Screen.Settings }
            )
        }
    }
}
