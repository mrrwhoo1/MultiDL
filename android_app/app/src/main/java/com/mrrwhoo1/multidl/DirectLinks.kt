package com.mrrwhoo1.multidl

import android.net.Uri

/**
 * Detects plain HTTP(S) file links handled by MultiDL's own stdlib Python
 * download engine instead of yt-dlp.
 *
 * Keep DIRECT_EXTENSIONS in sync with direct_downloader.py.
 */
internal object DirectLinks {

    private val DIRECT_EXTENSIONS = setOf(
        "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "tgz", "tbz2", "tbz",
        "z", "lzh", "arj", "cab", "iso", "img", "dmg", "vhd", "vmdk",
        "exe", "msi", "apk", "xapk", "aab", "deb", "rpm", "run",
        "mp4", "mkv", "webm", "mov", "avi", "flv", "m4v", "mpg", "mpeg",
        "ts", "wmv", "3gp",
        "mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "aiff", "mid", "midi",
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "svg", "heic", "avif", "tiff",
        "pdf", "epub", "mobi", "azw3", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
        "odt", "ods", "csv", "txt", "rtf",
        "torrent", "nzb", "sfv", "md5", "sha1", "sha256"
    )

    private fun hasDirectExtension(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        val clean = value.substringBefore('?').substringBefore('#')
        val dot = clean.lastIndexOf('.')
        if (dot < 0 || dot == clean.length - 1) return false
        return clean.substring(dot + 1).lowercase() in DIRECT_EXTENSIONS
    }

    /** True when [link] points directly at a downloadable file. */
    fun isDirectFileUrl(link: String): Boolean {
        val uri = try {
            Uri.parse(link.trim())
        } catch (_: Exception) {
            return false
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return false
        if (hasDirectExtension(uri.path)) return true
        return uri.queryParameterNames.any { name ->
            uri.getQueryParameters(name)?.any { hasDirectExtension(it) } == true
        }
    }

    /** Best-effort display name for a direct file link or its Content-Disposition header. */
    fun displayName(link: String, contentDisposition: String = ""): String {
        val fromHeader = contentDisposition.substringAfterLast("filename=", "")
            .trim('"', ' ', ';')
        if (fromHeader.isNotBlank()) return fromHeader
        val star = contentDisposition.substringAfterLast("filename*=", "")
        if (star.isNotBlank()) {
            val decoded = try {
                Uri.decode(star.substringAfter("''", star).trim('"', ' ', ';'))
            } catch (_: Exception) {
                ""
            }
            if (decoded.isNotBlank()) return decoded
        }
        val uri = try {
            Uri.parse(link.trim())
        } catch (_: Exception) {
            return link
        }
        val segments = uri.path?.split('/').orEmpty()
        for (segment in segments.asReversed()) {
            if (hasDirectExtension(segment)) {
                return try {
                    Uri.decode(segment)
                } catch (_: Exception) {
                    segment
                }
            }
        }
        for (name in uri.queryParameterNames) {
            val value = uri.getQueryParameter(name) ?: continue
            if (hasDirectExtension(value)) return value.substringAfterLast('/')
        }
        return uri.lastPathSegment ?: link
    }
}
