package com.mrrwhoo1.multidl

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * The one place where the download queue lives.
 *
 * Before, the queue and the code that runs downloads lived inside MultiDLScreen. When
 * Android rebuilt that screen (leaving the app for a while is enough), a brand new empty
 * queue was created, even though the old downloads were still running underneath.
 *
 * An `object` exists once for the whole life of the app's process, no matter how many
 * times the screen is rebuilt. The screen now only READS the queue from here, so it always
 * shows what is really happening.
 */
object DownloadCenter {

    private var started = false
    private lateinit var appContext: Context

        private val mainHandler = Handler(Looper.getMainLooper())

        // One download at a time: this thread runs the Python downloader.
        private val executor = Executors.newSingleThreadExecutor()

        // Saving the queue to disk, and cleaning up, happen on this thread so the screen
        // never waits for them. One thread means saves happen in order: the last one wins.
        private val saveExecutor = Executors.newSingleThreadExecutor()

        // The saved queue lives in SharedPreferences (a small key/value file on the phone).
        private const val QUEUE_PREFS = "multidl_queue_store"
        private const val KEY_QUEUE = "unfinished_downloads"
        private const val STOP_TIMEOUT_MS = 15_000L

        // Internet: onlineNow is read by the download manager from any thread.
        @Volatile private var onlineNow = true

        // Pending stop reasons (pause/cancel/network/connection). Used to route late failures
        // and to force-stop if Python never reports back.
        private val pendingStops = ConcurrentHashMap<String, String>()

        // ---- What the screen reads. Compose redraws whenever these change. ----

        /** Every download in the queue (waiting, running, paused, finished, failed). */
        var queue by mutableStateOf<List<DownloadItem>>(emptyList())
        private set

        /** The latest "Completed" / "Download failed: …" text for the message line. */
        var lastMessage by mutableStateOf("")
        private set

        /** Goes up by one every time lastMessage changes, so the screen can notice. */
        var messageVersion by mutableIntStateOf(0)
        private set

        /** Goes up by one every time a file is saved, so the screen reloads its file list. */
        var filesVersion by mutableIntStateOf(0)
        private set

        /** True while the phone has working internet. The Downloads screen shows a notice when false. */
        var isOnline by mutableStateOf(true)
        private set

        // UI state that must survive rotation (MultiDLScreen can be recomposed/recreated).
        var uiMessage by mutableStateOf("")
        private set
        var playlistChoiceUrl by mutableStateOf<String?>(null)
        private set
        var playlistPreview by mutableStateOf<PlaylistPreview?>(null)
        private set

        /** Add, pause, resume and cancel downloads through this. */
        lateinit var manager: MultiDLDownloadManager
        private set

        /** Call once at app start. Calling it again does nothing. */
        fun init(context: Context) {
            if (started) return
                started = true
                appContext = context.applicationContext

                manager = MultiDLDownloadManager(
                    onQueueChanged = { updatedQueue -> handleQueueChanged(updatedQueue) },
                    onStartDownload = { item, onProgress, onComplete, onStopped ->
                        runDownload(item, onProgress, onComplete, onStopped)
                    },
                    onStopRequest = { id, reason -> sendStopRequest(id, reason) },
                    onDiscardPartial = { id -> discardPartialFiles(id) },
                    isOnline = { onlineNow },
                    onPersist = { unfinished -> saveQueue(unfinished) },
                    onStopIssued = { id, reason -> noteStopIssued(id, reason) },
                    onStopResolved = { id -> clearPendingStop(id) }
                )

                // Find out if there is internet now, and keep watching it.
                onlineNow = checkOnlineNow()
                isOnline = onlineNow
                startNetworkMonitor()

                // Bring back what was unfinished the last time the app was open.
                restoreQueue()
        }

        fun setMessage(text: String) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                uiMessage = text
            } else {
                mainHandler.post { uiMessage = text }
            }
        }

        fun setPlaylistChoice(url: String?) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                playlistChoiceUrl = url
            } else {
                mainHandler.post { playlistChoiceUrl = url }
            }
        }

        /** Renamed to avoid clashing with the generated setter for [playlistPreview]. */
        fun updatePlaylistPreview(preview: PlaylistPreview?) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                playlistPreview = preview
            } else {
                mainHandler.post { playlistPreview = preview }
            }
        }

        private fun postMessage(text: String) {
            mainHandler.post {
                lastMessage = text
                messageVersion++
                uiMessage = text
            }
        }

        private fun noteStopIssued(id: String, reason: String) {
            pendingStops[id] = reason

            // If Python never reports back, force the manager to finish the stop so the
            // item does not remain stuck in "Pausing…/Cancelling…/Waiting for internet…".
            mainHandler.postDelayed({
                val stillPending = pendingStops[id] ?: return@postDelayed
                val current = queue.firstOrNull { it.id == id } ?: run {
                    pendingStops.remove(id)
                    return@postDelayed
                }
                if (current.stopping) {
                    Log.w("MultiDL", "Stop timed out for $id ($stillPending); forcing local stop")
                    manager.stopDownload(id, stillPending)
                } else {
                    pendingStops.remove(id)
                }
            }, STOP_TIMEOUT_MS)
        }

        private fun clearPendingStop(id: String) {
            pendingStops.remove(id)
        }

        private fun handleQueueChanged(updatedQueue: List<DownloadItem>) {
            mainHandler.post {
                queue = updatedQueue

                val activeDownload = updatedQueue.firstOrNull {
                    it.state == DownloadState.DOWNLOADING
                }

                // Keep Android from freezing the app while there is work to do.
                val hasWork = updatedQueue.any {
                    it.state == DownloadState.QUEUED || it.state == DownloadState.DOWNLOADING
                }

                if (hasWork) {
                    val waiting = updatedQueue.count { it.state == DownloadState.QUEUED }
                    val text = when {
                        activeDownload == null -> "Starting next download…"
                        waiting > 0 -> "Downloading ${activeDownload.progress}% · $waiting waiting"
                        else -> "Downloading ${activeDownload.progress}%"
                    }
                    DownloadService.show(appContext, text, activeDownload?.progress ?: -1)
                } else {
                    DownloadService.stop(appContext)
                }

                // Nothing unfinished left: remove any partial files that no download needs.
                if (updatedQueue.none { it.isUnfinished() }) {
                    cleanupLeftoverPartials()
                }
            }
        }

        /**
         * Returns the path of the bundled QuickJS binary.
         *
         * Android refuses to execute files from filesDir (noexec/SELinux), so the
         * binary is shipped as a native library and unpacked by the system into
         * nativeLibraryDir at install time. That directory is executable.
         */
        private fun ensureQuickJs(): String {
            val name = System.mapLibraryName("multidl_qjs") // libmultidl_qjs.so
            val target = File(appContext.applicationInfo.nativeLibraryDir, name)
            check(target.isFile) { "Bundled QuickJS runtime is missing: ${target.absolutePath}" }
            Log.d(
                "MultiDL",
                "QuickJS runtime: ${target.absolutePath}, ${target.length()} bytes, " +
                    "executable=${target.canExecute()}"
            )
            return target.absolutePath
        }

        /** Runs one download on the executor: Python downloads it, then it is saved to Downloads/MultiDL. */
        private fun runDownload(
            item: DownloadItem,
            onProgress: (Int, String) -> Unit,
            onComplete: (success: Boolean, title: String, error: String?) -> Unit,
            onStopped: (reason: String) -> Unit
        ) {
            executor.execute {
                try {
                    val python = Python.getInstance()
                    val downloader = python.getModule("android_download_handler")

                    val downloadDir = File(
                        appContext.getExternalFilesDir(null),
                        "MultiDL"
                    ).apply { mkdirs() }

                    val result: PyObject = downloader.callAttr(
                        "download",
                        item.format,
                        item.url,
                        object : DownloadProgressListener {
                            override fun onProgress(percent: Int, status: String) {
                                onProgress(percent, status)
                            }
                        },
                        downloadDir.absolutePath,
                        item.id,
                        youtubeCookieFile(appContext).absolutePath,
                        try {
                            ensureQuickJs()
                        } catch (e: Exception) {
                            Log.e("MultiDL", "Could not prepare QuickJS runtime", e)
                            ""
                        },
                        item.cookieHeader,
                        item.contentDisposition
                    )

                    // Python reports "pause" or "cancel" here when the user stopped it.
                    val stopped = result.callAttr("get", "stopped", "")?.toString() ?: ""
                    if (stopped.isNotEmpty()) {
                        clearPendingStop(item.id)
                        onStopped(stopped)
                        return@execute
                    }

                    val success = result.callAttr("get", "success").toBoolean()
                    val title = result.callAttr("get", "title").toString()
                    val filePath = result.callAttr("get", "file_path")?.toString().orEmpty()

                    val paths = mutableListOf<String>()
                    val filePathsObj = result.callAttr("get", "file_paths")
                    if (filePathsObj != null && filePathsObj.toString() != "None") {
                        try {
                            for (p in filePathsObj.asList()) {
                                val s = p?.toString().orEmpty()
                                if (s.isNotBlank()) paths.add(s)
                            }
                        } catch (_: Exception) {
                            // fall back to single file_path
                        }
                    }
                    if (paths.isEmpty() && filePath.isNotBlank()) paths.add(filePath)

                    var savedToPublicDownloads = false

                    if (success) {
                        val sourceFiles = paths.map { File(it) }.filter { it.isFile }
                        if (sourceFiles.isNotEmpty()) {
                            savedToPublicDownloads = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                saveFilesToPublicDownloadsQ(sourceFiles)
                            } else {
                                saveFilesToPublicDownloadsLegacy(sourceFiles)
                            }
                        }
                    }

                    if (savedToPublicDownloads) {
                        mainHandler.post { filesVersion++ }
                        postMessage("Completed")
                        onComplete(true, title, null)
                    } else if (!success && looksLikeNetworkProblem(title)) {
                        // Not a real failure: the connection dropped. The partial file is kept
                        // and the download is paused instead of showing a scary error.
                        if (onlineNow) {
                            postMessage("Connection problem. Open Downloads and tap Resume to try again.")
                            clearPendingStop(item.id)
                            onStopped("connection")
                        } else {
                            postMessage("No internet. Downloads will continue by themselves when it is back.")
                            clearPendingStop(item.id)
                            onStopped("network")
                        }
                    } else {
                        // When Python fails it puts the real reason in "title".
                        val error = if (!success && title.isNotBlank()) {
                            title
                        } else {
                            "Couldn't save the downloaded file to Downloads/MultiDL."
                        }
                        postMessage("Download failed: $error")
                        onComplete(false, title, error)
                    }
                } catch (e: Exception) {
                    // If a stop was requested (or forced), a late exception should not become a failure.
                    val pendingStop = pendingStops[item.id]
                    if (pendingStop != null) {
                        clearPendingStop(item.id)
                        onStopped(pendingStop)
                        return@execute
                    }

                    val error = e.message ?: "Could not start Python downloader."
                    postMessage("Download failed: $error")
                    onComplete(false, "", error)
                }
            }
        }

        private fun mimeTypeFor(file: File): String {
            return when (file.extension.lowercase()) {
                "mp3" -> "audio/mpeg"
                "mp4", "m4v" -> "video/mp4"
                "mkv" -> "video/x-matroska"
                "webm" -> "video/webm"
                "m4a" -> "audio/mp4"
                "aac" -> "audio/aac"
                "opus", "ogg" -> "audio/ogg"
                "wav" -> "audio/wav"
                "flac" -> "audio/flac"
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                "zip" -> "application/zip"
                "rar" -> "application/x-rar-compressed"
                "7z" -> "application/x-7z-compressed"
                "tar" -> "application/x-tar"
                "gz", "tgz" -> "application/gzip"
                "iso" -> "application/x-iso9660-image"
                "exe", "msi" -> "application/vnd.microsoft.portable-executable"
                "apk" -> "application/vnd.android.package-archive"
                "pdf" -> "application/pdf"
                "txt", "csv" -> "text/plain"
                else -> "application/octet-stream"
            }
        }

        private fun saveFilesToPublicDownloadsQ(sourceFiles: List<File>): Boolean {
            var allSaved = true
            for (sourceFile in sourceFiles) {
                val ok = saveToPublicDownloadsQ(sourceFile)
                if (!ok) allSaved = false
            }
            return allSaved
        }

        private fun saveFilesToPublicDownloadsLegacy(sourceFiles: List<File>): Boolean {
            var allSaved = true
            for (sourceFile in sourceFiles) {
                val ok = saveToPublicDownloadsLegacy(sourceFile)
                if (!ok) allSaved = false
            }
            return allSaved
        }

        private fun saveToPublicDownloadsQ(sourceFile: File): Boolean {
            val mimeType = mimeTypeFor(sourceFile)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, sourceFile.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/MultiDL")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val resolver = appContext.contentResolver
            // The Downloads collection accepts Download/MultiDL for every MIME type.
            // Images/Videos/Audio collections only allow their own roots (DCIM, Pictures,
            // Movies, Music), so they cannot be used with a Download RELATIVE_PATH.
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val uri = resolver.insert(collection, values) ?: return false

            return try {
                val output = resolver.openOutputStream(uri)
                    ?: throw java.io.IOException("Could not open destination file.")

                output.use { destination ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(destination)
                    }
                }

                val completedValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(uri, completedValues, null, null)
                true
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            } finally {
                // Temp source is owned by the app; remove it after copy attempt.
                if (sourceFile.exists()) {
                    sourceFile.delete()
                }
            }
        }

        @Suppress("DEPRECATION")
        private fun saveToPublicDownloadsLegacy(sourceFile: File): Boolean {
            // Android 7-9 has no scoped storage/RELATIVE_PATH APIs. Save directly into the
            // public Downloads/MultiDL folder, then trigger a media scan so it appears.
            val publicDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "MultiDL"
            )
            if (!publicDir.exists() && !publicDir.mkdirs()) {
                throw java.io.IOException("Could not create Downloads/MultiDL folder.")
            }

            val destination = uniqueDestination(publicDir, sourceFile.name)
            sourceFile.inputStream().use { input ->
                destination.outputStream().use { output ->
                    input.copyTo(output)
                }
            }

            // Best-effort scan/index; the file is already in public Downloads.
            try {
                MediaScannerConnection.scanFile(
                    appContext,
                    arrayOf(destination.absolutePath),
                    arrayOf(mimeTypeFor(destination)),
                    null
                )
                appContext.sendBroadcast(
                    Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, android.net.Uri.fromFile(destination))
                )
            } catch (e: Exception) {
                Log.w("MultiDL", "Media scan failed for ${destination.name}: ${e.message}")
            }

            if (sourceFile.exists()) sourceFile.delete()
            return true
        }

        private fun uniqueDestination(dir: File, name: String): File {
            var candidate = File(dir, name)
            if (!candidate.exists()) return candidate

            val dot = name.lastIndexOf('.')
            val base = if (dot > 0) name.substring(0, dot) else name
            val ext = if (dot > 0) name.substring(dot) else ""
            var index = 1
            while (candidate.exists()) {
                candidate = File(dir, "$base ($index)$ext")
                index++
            }
            return candidate
        }

        /**
         * True if an error message looks like a connection problem (no internet, timeout,
         * connection reset…) rather than something wrong with the video itself.
         */
        fun looksLikeNetworkProblem(text: String): Boolean {
            val lower = text.lowercase()

            return listOf(
                "urlopen error",
                "name resolution",
                "name or service not known",
                "no address associated",
                "failed to resolve",
                "getaddrinfo",
                "network is unreachable",
                "timed out",
                "timeout",
                "connection reset",
                "connection aborted",
                "connection refused",
                "connection broken",
                "remote end closed",
                "incompleteread",
                "transporterror",
                "software caused connection abort",
                "errno 101",
                "errno 104",
                "errno 110",
                "errno 111"
            ).any { lower.contains(it) }
        }

        // ---- Internet watching ----

        private fun checkOnlineNow(): Boolean {
            val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = manager.activeNetwork ?: return false
            val capabilities = manager.getNetworkCapabilities(network) ?: return false

            // VALIDATED means Android checked that the internet really works, not only that
            // Wi-Fi or mobile data is switched on (so a Wi-Fi with no internet counts as offline).
            return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }

        // When the phone switches from Wi-Fi to mobile data there is a split second with no
        // network. Waiting 3 seconds before calling it "offline" avoids pausing for that.
        private val declareOffline = Runnable {
            onlineNow = false
            isOnline = false
            manager.onNetworkLost()
        }

        private fun handleOnlineChanged(online: Boolean) {
            mainHandler.post {
                if (online) {
                    mainHandler.removeCallbacks(declareOffline)

                    if (!onlineNow) {
                        onlineNow = true
                        isOnline = true
                        manager.onNetworkBack()
                    }
                } else if (onlineNow) {
                    mainHandler.removeCallbacks(declareOffline)
                    mainHandler.postDelayed(declareOffline, 3000)
                }
            }
        }

        private fun startNetworkMonitor() {
            try {
                val connectivity = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

                connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                        handleOnlineChanged(
                            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                        )
                    }

                    override fun onLost(network: Network) {
                        handleOnlineChanged(false)
                    }
                })
            } catch (e: Exception) {
                Log.w("MultiDL", "Could not watch the internet connection: ${e.message}")
            }
        }

        // ---- Saving and restoring the queue ----

        /** Saves the unfinished downloads, so they come back if the app is closed. */
        private fun saveQueue(unfinished: List<DownloadItem>) {
            saveExecutor.execute {
                try {
                    val array = JSONArray()

                    unfinished.forEach { item ->
                        // A download that was running, waiting or stopped by the internet is
                        // saved as "waiting". Only one the person paused stays paused.
                        val pausedByPerson = item.state == DownloadState.PAUSED && !item.pausedByNetwork

                        array.put(
                            JSONObject().apply {
                                put("id", item.id)
                                put("url", item.url)
                                put("format", item.format)
                                put("title", item.title)
                                put("progress", item.progress)
                                put("paused", pausedByPerson)
                                if (item.cookieHeader.isNotEmpty()) {
                                    put("cookie", item.cookieHeader)
                                }
                                if (item.contentDisposition.isNotEmpty()) {
                                    put("contentDisposition", item.contentDisposition)
                                }
                            }
                        )
                    }

                    appContext.getSharedPreferences(QUEUE_PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_QUEUE, array.toString())
                    .apply()
                } catch (e: Exception) {
                    Log.w("MultiDL", "Could not save the download queue: ${e.message}")
                }
            }
        }

        /** Puts back the downloads saved by saveQueue(). Called once when the app starts. */
        private fun restoreQueue() {
            val restored = mutableListOf<DownloadItem>()

            try {
                val raw = appContext.getSharedPreferences(QUEUE_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_QUEUE, null)

                if (!raw.isNullOrBlank()) {
                    val array = JSONArray(raw)

                    for (i in 0 until array.length()) {
                        val saved = array.getJSONObject(i)
                        val pausedByPerson = saved.optBoolean("paused")

                        restored.add(
                            DownloadItem(
                                id = saved.getString("id"),
                                url = saved.getString("url"),
                                format = saved.getString("format"),
                                title = saved.optString("title", ""),
                                progress = saved.optInt("progress", 0),
                                status = if (pausedByPerson) "Paused" else "Queued",
                                state = if (pausedByPerson) DownloadState.PAUSED else DownloadState.QUEUED,
                                cookieHeader = saved.optString("cookie", ""),
                                contentDisposition = saved.optString("contentDisposition", "")
                            )
                        )
                    }
                }
            } catch (e: Exception) {
                Log.w("MultiDL", "Could not read the saved download queue: ${e.message}")
            }

            if (restored.isEmpty()) {
                cleanupLeftoverPartials()
            } else {
                // Re-register partial files in the Python module so resume/stop knows the temp paths.
                registerPartialFiles(restored)
                manager.restore(restored)
            }
        }

        private fun registerPartialFiles(items: List<DownloadItem>) {
            val outputDir = File(appContext.getExternalFilesDir(null), "MultiDL").absolutePath
            Thread {
                try {
                    val module = Python.getInstance().getModule("android_download_handler")
                    items.forEach { item ->
                        try {
                            module.callAttr("register_partial_files", item.id, outputDir)
                        } catch (e: Exception) {
                            Log.w("MultiDL", "Could not register partial for ${item.id}: ${e.message}")
                        }
                    }
                } catch (e: Exception) {
                    Log.w("MultiDL", "Could not register restored partial files: ${e.message}")
                }
            }.start()
        }

        /**
         * Deletes partial download files that nothing needs any more (for example, after a
         * paused download from before the app was closed was cancelled). Only runs when no
         * download is unfinished, and only touches files older than a minute.
         */
        private fun cleanupLeftoverPartials() {
            saveExecutor.execute {
                try {
                    val folder = File(appContext.getExternalFilesDir(null), "MultiDL")
                    val cutoff = System.currentTimeMillis() - 60_000

                    folder.listFiles()?.forEach { file ->
                        val isPartial = file.name.endsWith(".part") ||
                        file.name.contains(".part-Frag") ||
                        file.name.endsWith(".ytdl")

                        if (file.isFile && isPartial && file.lastModified() < cutoff) {
                            file.delete()
                        }
                    }
                } catch (e: Exception) {
                    Log.w("MultiDL", "Could not clean up partial files: ${e.message}")
                }
            }
        }

        // The executor is busy downloading, so stop requests are sent to Python
        // from their own short-lived thread.
        private fun sendStopRequest(id: String, reason: String) {
            Thread {
                try {
                    Python.getInstance()
                    .getModule("android_download_handler")
                    .callAttr("request_stop", id, reason)
                } catch (e: Exception) {
                    Log.w("MultiDL", "Could not send stop request: ${e.message}")
                }
            }.start()
        }

        private fun discardPartialFiles(id: String) {
            Thread {
                try {
                    Python.getInstance()
                    .getModule("android_download_handler")
                    .callAttr("discard_partial", id)
                } catch (e: Exception) {
                    Log.w("MultiDL", "Could not discard partial files: ${e.message}")
                }
            }.start()
        }
}
