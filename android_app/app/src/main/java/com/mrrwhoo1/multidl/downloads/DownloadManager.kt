package com.mrrwhoo1.multidl

import java.util.UUID

/**
 * Represents the current state of a download.
 */
enum class DownloadState {
    QUEUED,
    DOWNLOADING,
    COMPLETED,
    FAILED,
    // Stopped, either by the user or because the internet went away.
    // The partial file is kept so Resume can continue it.
    PAUSED
}

/**
 * Represents one download in the MultiDL queue.
 */
data class DownloadItem(
    val id: String = UUID.randomUUID().toString(),
                        val url: String,
                        val format: String,
                        var title: String = "",
                        var progress: Int = 0,
                        var status: String = "Queued",
                        var state: DownloadState = DownloadState.QUEUED,
                        var error: String? = null,
                        // True between pressing Pause/Cancel and Python actually stopping.
                        // The screen uses it to disable the buttons so they can't be pressed twice.
                        var stopping: Boolean = false,
                        // True when the download was paused only because the internet went away. These
                        // continue by themselves when the internet is back. A download the person paused
                        // with the Pause button never does.
                        var pausedByNetwork: Boolean = false,
                        // Session cookies from the in-app WebView for file links that need a site login.
                        val cookieHeader: String = "",
                        // Content-Disposition reported by WebView when the file link has no extension.
                        val contentDisposition: String = ""
)

/**
 * True while a download still needs work: waiting in the queue, running, or paused.
 * The Downloads badge and the Downloads screen both use this, so they always agree.
 */
fun DownloadItem.isUnfinished(): Boolean =
state == DownloadState.QUEUED ||
state == DownloadState.DOWNLOADING ||
state == DownloadState.PAUSED

/**
 * Manages the MultiDL download queue.
 *
 * Only one download runs at a time for now. When a download finishes,
 * is paused or is cancelled, the next queued download starts automatically.
 *
 * Pause / Resume / Cancel work like this:
 *  - Pause: ask Python to stop. Python keeps the partial file. State becomes PAUSED.
 *  - Resume: put the item back in the queue. When its turn comes it is started again
 *    and yt-dlp continues from the partial file.
 *  - Cancel: ask Python to stop and delete the partial file, then remove the item.
 *
 * Internet:
 *  - When the internet goes away the running download is paused (pausedByNetwork) and
 *    nothing new starts. When it comes back, those downloads are queued again.
 *
 * Saving:
 *  - Every time the list of unfinished downloads changes, onPersist is called so it can
 *    be saved to disk and restored if the app is closed.
 */
class MultiDLDownloadManager(
    private val onQueueChanged: (List<DownloadItem>) -> Unit,
        private val onStartDownload: (
            item: DownloadItem,
            onProgress: (Int, String) -> Unit,
                                      onComplete: (success: Boolean, title: String, error: String?) -> Unit,
                                      onStopped: (reason: String) -> Unit
        ) -> Unit,
        // Tells the Python downloader to stop a RUNNING download. reason = "pause", "cancel" or "network".
        private val onStopRequest: (id: String, reason: String) -> Unit,
            // Deletes the partial files of a download that is paused (so nothing is running).
            private val onDiscardPartial: (id: String) -> Unit,
                // Is there working internet right now?
                private val isOnline: () -> Boolean,
                    // Called with the unfinished downloads whenever they should be saved to disk.
                    private val onPersist: (List<DownloadItem>) -> Unit,
                    // Notifies the owner that a stop request was issued (used for timeout tracking).
                    private val onStopIssued: (id: String, reason: String) -> Unit = { _, _ -> },
                    // Notifies the owner that a stop was applied or is no longer pending.
                    private val onStopResolved: (id: String) -> Unit = { _ -> }
) {

    private val downloads = mutableListOf<DownloadItem>()

    private var currentDownload: DownloadItem? = null

        // Progress changes many times a second, so saving for progress is limited to every 5 seconds.
        private var lastSavedAt = 0L

        /**
         * Adds a new download to the queue.
         */
        @Synchronized
        fun addDownload(
            url: String,
            format: String,
            cookieHeader: String = "",
            contentDisposition: String = ""
        ) {
            val item = DownloadItem(
                url = url,
                format = format,
                cookieHeader = cookieHeader,
                contentDisposition = contentDisposition
            )

            downloads.add(item)
            notifyQueueChanged()
            persist()

            startNextDownload()
        }

        /**
         * Adds many downloads at once, for example every video in a playlist.
         * Each pair is (url, title). They are all added first and the queue is announced
         * once, instead of once per video. The first one starts right away, the others
         * wait their turn, so the playlist downloads one video at a time.
         */
        @Synchronized
        fun addDownloads(videos: List<Pair<String, String>>, format: String) {
            videos.forEach { (videoUrl, videoTitle) ->
                downloads.add(
                    DownloadItem(
                        url = videoUrl,
                        format = format,
                            title = videoTitle
                    )
                )
            }

            notifyQueueChanged()
            persist()

            startNextDownload()
        }

        /**
         * Puts back the downloads that were saved when the app was last open.
         * They continue where they stopped: each one starts again from its partial file.
         */
        @Synchronized
        fun restore(items: List<DownloadItem>) {
            downloads.addAll(items)
            notifyQueueChanged()

            startNextDownload()
        }

        /**
         * Pauses a download.
         * A queued download is simply marked paused. A running one is asked to stop.
         */
        @Synchronized
        fun pause(id: String) {
            val item = downloads.find { it.id == id } ?: return

            when (item.state) {
                DownloadState.QUEUED -> {
                    item.state = DownloadState.PAUSED
                    item.status = "Paused"
                    notifyQueueChanged()
                    persist()
                }

                DownloadState.DOWNLOADING -> {
                    if (item.stopping) return
                        item.stopping = true
                        item.status = "Pausing…"
                        notifyQueueChanged()
                        onStopIssued(id, "pause")
                        onStopRequest(id, "pause")
                }

                else -> {
                    // Completed, failed or already paused: nothing to do.
                }
            }
        }

        /**
         * Puts a paused download back in the queue.
         */
        @Synchronized
        fun resume(id: String) {
            val item = downloads.find { it.id == id } ?: return

            if (item.state != DownloadState.PAUSED) return

                item.state = DownloadState.QUEUED
                item.pausedByNetwork = false
                item.status = "Queued"
                notifyQueueChanged()
                persist()

                startNextDownload()
        }

        /**
         * Cancels a download and removes it from the queue.
         */
        @Synchronized
        fun cancel(id: String) {
            val item = downloads.find { it.id == id } ?: return

            when (item.state) {
                DownloadState.QUEUED -> {
                    downloads.remove(item)
                    notifyQueueChanged()
                    persist()
                }

                DownloadState.PAUSED -> {
                    // Nothing is running, but its partial file is still on disk.
                    downloads.remove(item)
                    notifyQueueChanged()
                    persist()
                    onDiscardPartial(id)
                }

                DownloadState.DOWNLOADING -> {
                    if (item.stopping) return
                        item.stopping = true
                        item.status = "Cancelling…"
                        notifyQueueChanged()
                        onStopIssued(id, "cancel")
                        onStopRequest(id, "cancel")
                }

                else -> {
                    // Completed or failed: nothing to cancel.
                }
            }
        }

        /**
         * The internet went away. Pause the running download (keeping what it already
         * downloaded). Nothing new starts until the internet is back.
         */
        @Synchronized
        fun onNetworkLost() {
            val item = currentDownload ?: return

            if (item.stopping) return

                item.stopping = true
                item.status = "Waiting for internet…"
                notifyQueueChanged()
                onStopIssued(item.id, "network")
                onStopRequest(item.id, "network")
        }

        /**
         * The internet is back. Downloads that were paused only because of the internet
         * go back in the queue and continue. Downloads the person paused stay paused.
         */
        @Synchronized
        fun onNetworkBack() {
            var changed = false

            downloads
            .filter { it.state == DownloadState.PAUSED && it.pausedByNetwork }
            .forEach {
                it.state = DownloadState.QUEUED
                it.pausedByNetwork = false
                it.status = "Queued"
                changed = true
            }

            if (changed) {
                notifyQueueChanged()
                persist()
            }

            startNextDownload()
        }

        /**
         * Returns a copy of all downloads.
         */
        @Synchronized
        fun getDownloads(): List<DownloadItem> {
            return downloads.map { it.copy() }
        }

        /**
         * Returns the currently active download, if there is one.
         */
        @Synchronized
        fun getCurrentDownload(): DownloadItem? {
            return currentDownload
        }

        /**
         * Starts the next queued download if nothing is currently downloading
         * and there is internet.
         */
        @Synchronized
        private fun startNextDownload() {
            if (currentDownload != null) {
                return
            }

            // Without internet a download would only fail. They wait in the queue instead,
            // and onNetworkBack() starts them.
            if (!isOnline()) {
                return
            }

            val nextDownload = downloads.firstOrNull {
                it.state == DownloadState.QUEUED
            } ?: return

            currentDownload = nextDownload
            nextDownload.state = DownloadState.DOWNLOADING
            nextDownload.status = "Preparing download…"
            nextDownload.stopping = false
            // Progress is not reset here, so a resumed download keeps its bar position.

            notifyQueueChanged()
            persist()

            onStartDownload(
                nextDownload,

                { percent, status ->
                    updateProgress(nextDownload.id, percent, status)
                },

                { success, title, error ->
                    completeDownload(
                        id = nextDownload.id,
                        success = success,
                        title = title,
                        error = error
                    )
                },

                { reason ->
                    stopDownload(nextDownload.id, reason)
                }
            )
        }

        /**
         * Updates the progress of a download.
         */
        @Synchronized
        private fun updateProgress(
            id: String,
            percent: Int,
            status: String
        ) {
            val item = downloads.find { it.id == id } ?: return

            item.progress = percent.coerceIn(0, 100)

            // While a stop is in progress, keep showing "Pausing…" / "Cancelling…".
            if (!item.stopping) {
                item.status = status
            }

            notifyQueueChanged()

            // Keep the saved progress roughly up to date, without saving on every tick.
            val now = System.currentTimeMillis()
            if (now - lastSavedAt > 5000) {
                persist()
            }
        }

        /**
         * Marks a download as completed or failed.
         * The next queued download will then start automatically.
         */
        @Synchronized
        private fun completeDownload(
            id: String,
            success: Boolean,
            title: String,
            error: String?
        ) {
            val item = downloads.find { it.id == id } ?: return

            // If a stop was requested, let the stop path handle the final state.
            if (item.stopping) {
                return
            }

            // Late completion after a forced stop/timeout should not override pause/cancel.
            if (item.state != DownloadState.DOWNLOADING || currentDownload?.id != id) {
                return
            }

            if (success) {
                // Only a finished download gives us a real title. On failure "title" holds
                // the error text, and we do not want it to replace the video's name.
                if (title.isNotBlank()) {
                    item.title = title
                }

                item.state = DownloadState.COMPLETED
                item.progress = 100
                item.status = "Completed"
                item.error = null
            } else {
                item.state = DownloadState.FAILED
                item.status = "Download failed"
                item.error = error
            }

            currentDownload = null

            notifyQueueChanged()
            persist()

            // Automatically move to the next item in the queue.
            startNextDownload()
        }

        /**
         * Called when Python confirms that a running download was stopped.
         * Why it stopped decides what happens to it:
         *  "cancel"     removes it.
         *  "network"    pauses it until the internet is back (then it continues by itself).
         *  "connection" pauses it after a connection problem. The person taps Resume.
         *  anything else ("pause") pauses it until the person taps Resume.
         * Either way the next queued download can start.
         */
        @Synchronized
        fun stopDownload(id: String, reason: String) {
            val item = downloads.find { it.id == id }

            // Late/duplicate callback: if we no longer have a stopping item for this ID, ignore.
            if (item == null) {
                onStopResolved(id)
                return
            }
            if (!item.stopping && reason != "connection") {
                // A connection stop can be reported by runDownload after a failure path;
                // only ignore when there is no stop in flight.
                onStopResolved(id)
                return
            }

            item.stopping = false

            when (reason) {
                "cancel" -> {
                    downloads.remove(item)
                }

                "network" -> {
                    if (isOnline()) {
                        // The internet came back while the download was stopping.
                        item.state = DownloadState.QUEUED
                        item.pausedByNetwork = false
                        item.status = "Queued"
                    } else {
                        item.state = DownloadState.PAUSED
                        item.pausedByNetwork = true
                        item.status = "Waiting for internet…"
                    }
                }

                "connection" -> {
                    item.state = DownloadState.PAUSED
                    item.pausedByNetwork = false
                    item.status = "Connection problem · tap Resume"
                }

                else -> {
                    item.state = DownloadState.PAUSED
                    item.pausedByNetwork = false
                    item.status = "Paused"
                }
            }

            if (currentDownload?.id == id) {
                currentDownload = null
            }

            onStopResolved(id)
            notifyQueueChanged()
            persist()

            startNextDownload()
        }

        /**
         * Sends a snapshot of the current queue to the UI.
         * The items are copied so Compose sees a real change whenever one of them changes.
         */
        private fun notifyQueueChanged() {
            onQueueChanged(downloads.map { it.copy() })
        }

        /**
         * Asks for the unfinished downloads to be saved to disk.
         */
        private fun persist() {
            lastSavedAt = System.currentTimeMillis()
            onPersist(downloads.filter { it.isUnfinished() }.map { it.copy() })
        }
}
