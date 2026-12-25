"""
MultiDL Android download handler.

Called from Kotlin through Chaquopy. It downloads media with yt-dlp and uses
the Android FFmpeg bridge (FfmpegBridge.executeArguments) for MP3 conversion
and video/audio merging.

    download(f, url, progress_hook=None, output_path=None, download_id="", cookie_file="", js_runtime_path="", cookie_header="", content_disposition="") -> {
        "success":   True / False,
        "title":     video title (or the error text when success is False),
        "file_path": path of the finished file ("" on failure),
        "stopped":   "pause" / "cancel" when interrupted on purpose,
    }

`progress_hook` may be a Kotlin listener object with onProgress(percent, status)
or a plain Python callable progress_hook(percent, status).
`f` is "HD", "Data Saver", "Audio", "Photos", "PhotosWithAudio" or "Files".
Direct file links (ZIP, RAR, EXE, ISO, MP4, ...) are routed to our own stdlib
engine in direct_downloader.py before yt-dlp is ever called.
"""

"""
Date [24th-Nov-2026]
-Adding playlist support now.

"""

import os
import json
import glob  # Used to find patterns in file names like *.mp3..
import shutil
import re
import subprocess
import urllib.request
import yt_dlp
from urllib.parse import urlparse, urlunparse, parse_qsl, urlencode
from yt_dlp import version as ytdlp_version
from yt_dlp.utils import sanitize_filename


DOWNLOAD_DIR = os.path.join(os.path.expanduser("~"), "Downloads", "multidl")
FFMPEG_MISSING = (
    "FFmpeg is not installed or not on PATH. Install it (e.g. sudo apt install ffmpeg) and try again."
)


def _js_runtime_diagnostics(js_runtime_path="", ydl=None):
    """Compact status of the JS runtime/EJS setup for failure messages."""
    parts = []
    try:
        import yt_dlp_ejs

        parts.append("ejs=" + str(getattr(yt_dlp_ejs, "version", "?")))
        try:
            from yt_dlp_ejs.yt import solver

            parts.append(
                "scripts=%d/%d" % (len(solver.core()), len(solver.lib()))
            )
        except Exception as e:
            parts.append("scripts_err=" + type(e).__name__)
    except Exception as e:
        parts.append("ejs_err=" + type(e).__name__)

    if js_runtime_path:
        parts.append(
            "qjs=%s file=%s exec=%s"
            % (
                os.path.basename(js_runtime_path),
                os.path.isfile(js_runtime_path),
                os.access(js_runtime_path, os.X_OK),
            )
        )
        if os.path.isfile(js_runtime_path):
            try:
                proc = subprocess.run(
                    [js_runtime_path, "--help"],
                    stdout=subprocess.PIPE,
                    stderr=subprocess.STDOUT,
                    text=True,
                    timeout=15,
                )
                first = (proc.stdout or "").strip().splitlines()[:2]
                parts.append("qjs_help=%s:%s" % (proc.returncode, first))
            except Exception as e:
                parts.append("qjs_run_err=%s:%s" % (type(e).__name__, str(e)[:80]))
    else:
        parts.append("qjs=none")

    if ydl is not None:
        try:
            registered = []
            for name, runtime in (getattr(ydl, "_js_runtimes", {}) or {}).items():
                info = getattr(runtime, "info", None)
                registered.append(
                    "%s:%s/%s"
                    % (name, getattr(info, "version", "?"), getattr(info, "supported", "?"))
                )
            parts.append("runtime=" + ("|".join(registered) or "none"))
        except Exception as e:
            parts.append("runtime_err=" + type(e).__name__)

    return "diag[" + "; ".join(parts) + "]"


def _cookie_diagnostics(cookie_file=""):
    """Report whether saved YouTube cookies exist, without exposing their values."""
    if not cookie_file:
        return "cookies=none"
    if not os.path.isfile(cookie_file):
        return "cookies=missing"
    try:
        with open(cookie_file, encoding="utf-8") as handle:
            names = []
            for line in handle:
                if not line or line.startswith("#"):
                    continue
                columns = line.rstrip("\n").split("\t")
                if len(columns) >= 7:
                    names.append(columns[5])
        return "cookies=file:%d names=%s" % (len(names), ",".join(sorted(set(names))))
    except Exception as e:
        return "cookies_err=" + type(e).__name__


# ---- Pause / Cancel support -------------------------------------------------
# A caller (Kotlin on Android, or desktop code) can write "pause" or "cancel"
# into _stop_requests for a download id. yt-dlp calls our progress hook many
# times a second, and the hook checks this dictionary. If it finds a request it
# raises DownloadStopped, which interrupts the download. A paused download keeps
# its .part file so it can continue later.
_stop_requests = {}
_partial_files = {}  # download id -> the .part files yt-dlp is writing for it


class DownloadStopped(Exception):
    """Raised on purpose to interrupt yt-dlp when the user pauses or cancels."""


def request_stop(download_id, reason):
    """Called from the UI layer. reason is "pause" or "cancel"."""
    _stop_requests[download_id] = reason


def register_partial_files(download_id, output_path):
    """Called from Kotlin to restore pause/cancel tracking for a resumed download."""
    if not download_id or not output_path or not os.path.isdir(output_path):
        return
    known = _partial_files.setdefault(download_id, set())
    for pattern in ("*.part", "*.ytdl", "*.part-Frag*"):
        for path in glob.glob(os.path.join(output_path, pattern)):
            if os.path.isfile(path):
                known.add(path)


def _delete_partial_files(download_id, keep_partials=False):
    for path in _partial_files.pop(download_id, set()):
        # On pause we keep yt-dlp/browser partials (.part/.ytdl) so resume can continue,
        # but remove completed temp photo files to avoid orphan leaks (photo resumes restart).
        if keep_partials and (path.endswith(".part") or path.endswith(".ytdl") or ".part-Frag" in path):
            continue
        for leftover in (path, path + ".ytdl"):
            if os.path.isfile(leftover):
                os.remove(leftover)


def discard_partial(download_id):
    """Called when a PAUSED download is cancelled (nothing is running)."""
    _stop_requests.pop(download_id, None)
    _delete_partial_files(download_id)


# Tracking/analytics parameters to strip from URLs. Keeping other params avoids
# breaking links that need tokens/signatures (e.g. TikTok, Instagram, X, Twitch).
_TRACKING_KEYS = {"fbclid", "gclid", "igshid", "mc_cid", "mc_eid", "si", "ref", "source"}


def _is_tracking_key(key):
    lower = key.lower()
    return lower.startswith("utm_") or lower in _TRACKING_KEYS


def clean_url(url):
    parsed = urlparse(url.strip())  # removes surrounding whitespace
    host = (parsed.hostname or "").lower()

    filtered_params = []
    for k, v in parse_qsl(parsed.query):
        # Keep real params; drop known tracking/analytics noise.
        if not _is_tracking_key(k):
            filtered_params.append((k, v))

    query = urlencode(filtered_params)

    # urlparse parts: (scheme, netloc, path, params, query, fragment)
    return urlunparse((parsed.scheme, parsed.netloc, parsed.path, "", query, ""))


def safe_filename(title, fallback):
    """Turn a video title into a safe file name (removes / : * ? etc.)."""
    name = sanitize_filename(title or "", restricted=False)
    name = name.strip(" .")[:120].rstrip(" .")
    return name or fallback


def _unique_path(output_path, base, extension):
    """Return a free path by adding " (2)", " (3)", ... when needed."""
    candidate = os.path.join(output_path, base + extension)
    if not os.path.exists(candidate):
        return candidate
    n = 2
    while True:
        candidate = os.path.join(output_path, f"{base} ({n}){extension}")
        if not os.path.exists(candidate):
            return candidate
        n += 1


# ---- TikTok photo fallback engine ------------------------------------------
# yt-dlp (bundled) does not support TikTok /photo/ slideshow posts, so this
# small stdlib-only extractor handles them. No external deps / no gallery-dl.


def _is_tiktok_url(url):
    host = (urlparse(url).hostname or "").lower()
    return (
        host == "tiktok.com"
        or host.endswith(".tiktok.com")
    )


def _is_tiktok_photo_url(url):
    if not _is_tiktok_url(url):
        return False
    return "/photo/" in (urlparse(url).path or "").lower()


def _resolve_tiktok_short_url(url, timeout=30):
    """Follow TikTok short links (vm/vt.tiktok.com) to the real post URL."""
    parsed = urlparse(url)
    host = (parsed.hostname or "").lower()
    if host not in ("vm.tiktok.com", "vt.tiktok.com"):
        return url
    try:
        req = urllib.request.Request(
            url,
            headers={
                # TikTok's desktop WAF often challenges scripted clients; the
                # mobile/iPhone UA reliably returns post rehydration data.
                "User-Agent": (
                    "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) "
                    "AppleWebKit/605.1.15 (KHTML, like Gecko) "
                    "Version/17.0 Mobile/15E148 Safari/604.1"
                ),
                "Accept-Language": "en-US,en;q=0.9",
            },
            method="HEAD",
        )
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            resolved = resp.geturl()
        return resolved or url
    except Exception:
        return url


def _http_get_text(url, timeout=30):
    req = urllib.request.Request(
        url,
        headers={
            "User-Agent": (
                "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) "
                "AppleWebKit/605.1.15 (KHTML, like Gecko) "
                "Version/17.0 Mobile/15E148 Safari/604.1"
            ),
            "Accept-Language": "en-US,en;q=0.9",
        },
    )
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        final_url = resp.geturl()
        charset = resp.headers.get_content_charset() or "utf-8"
        body = resp.read().decode(charset, errors="replace")
    return final_url, body


def _find_tiktok_image_post(obj):
    # Walk parsed JSON looking for an itemStruct-like dict containing imagePost.images.
    stack = [obj]
    while stack:
        cur = stack.pop()
        if isinstance(cur, dict):
            image_post = cur.get("imagePost")
            if isinstance(image_post, dict) and isinstance(image_post.get("images"), list):
                return cur
            stack.extend(cur.values())
        elif isinstance(cur, list):
            stack.extend(cur)
    return None


def _is_tiktok_media_url(url):
    """Only allow HTTPS URLs on TikTok-owned media hosts found in post JSON."""
    if not isinstance(url, str) or not url.lower().startswith("https://"):
        return False
    host = (urlparse(url).hostname or "").lower()
    return host == "tiktok.com" or host.endswith((
        ".tiktok.com",
        ".tiktokcdn.com",
        ".tiktokcdn-us.com",
        ".byteimg.com",
        ".musicalcdn.com",
        ".snssdk.com",
    ))


def _collect_audio_urls(value):
    """Pull usable media URLs out of the different shapes TikTok uses for music."""
    found = []

    if isinstance(value, str):
        if _is_tiktok_media_url(value):
            found.append(value)
        return found

    if isinstance(value, dict):
        for key in ("playAddr", "playUrl", "url", "src", "downloadUrl", "uri"):
            if key in value:
                found.extend(_collect_audio_urls(value[key]))
        for key in ("urlList", "urls", "sources", "bitrateInfo"):
            if key in value:
                found.extend(_collect_audio_urls(value[key]))
        return found

    if isinstance(value, list):
        for item in value:
            found.extend(_collect_audio_urls(item))

    # De-duplicate without losing order.
    seen = set()
    unique = []
    for item in found:
        if item not in seen:
            seen.add(item)
            unique.append(item)
    return unique


def _find_tiktok_audio_url(post):
    image_post = post.get("imagePost") if isinstance(post.get("imagePost"), dict) else {}
    containers = (
        post.get("music"),
        post.get("musicInfo"),
        image_post.get("music"),
        image_post.get("musicInfo"),
        (post.get("musicInfo") or {}).get("music") if isinstance(post.get("musicInfo"), dict) else None,
    )
    for container in containers:
        urls = _collect_audio_urls(container)
        if urls:
            return urls[0]
    return ""


def _extract_tiktok_photo_post(url):
    """Return (title, image_urls, final_url, audio_url) for a public TikTok photo post."""
    # TikTok only serves post data on /video/ links; /photo/ pages are SEO shells.
    parsed = urlparse(url)
    path = parsed.path or ""
    if "/photo/" in path.lower():
        path = path.replace("/photo/", "/video/", 1)
    # _r / _t are short-link redirect tokens; TikTok serves a login shell when
    # they are present, so drop them before requesting the post page.
    query = urlencode(
        [(k, v) for k, v in parse_qsl(parsed.query) if k not in ("_r", "_t")]
    )
    url = urlunparse(parsed._replace(path=path, query=query))

    final_url, body = _http_get_text(url)

    data = None
    m = re.search(
        r'<script[^>]*id="__UNIVERSAL_DATA_FOR_REHYDRATION__"[^>]*>(.*?)</script>',
        body,
        re.DOTALL,
    )
    if m:
        try:
            data = json.loads(m.group(1))
        except Exception:
            data = None

    post = _find_tiktok_image_post(data) if data is not None else None

    if post is None:
        # Newer TikTok pages put the post in <script id="api-data">.
        m_api = re.search(
            r'<script[^>]*id="api-data"[^>]*>(.*?)</script>', body, re.DOTALL
        )
        if m_api:
            try:
                api = json.loads(m_api.group(1))
                detail = api.get("videoDetail") if isinstance(api, dict) else None
                item = ((detail.get("itemInfo") or {}).get("itemStruct")) if isinstance(detail, dict) else None
                if isinstance(item, dict):
                    post = item
            except Exception:
                post = None

    if post is None:
        m2 = re.search(r'<script[^>]*id="SIGI_STATE"[^>]*>(.*?)</script>', body, re.DOTALL)
        if m2:
            try:
                sigi = json.loads(m2.group(1))
                items = (sigi.get("ItemModule") or {}) if isinstance(sigi, dict) else {}
                if isinstance(items, dict) and items:
                    post = next(iter(items.values()))
            except Exception:
                post = None

    if not isinstance(post, dict):
        raise RuntimeError(
            "Couldn't read this TikTok post. Make sure the link is a public TikTok photo post."
        )

    image_post = post.get("imagePost")
    images = image_post.get("images") if isinstance(image_post, dict) else None
    if not isinstance(images, list) or not images:
        raise RuntimeError(
            "This TikTok link doesn't look like a photo post (or TikTok changed the page format). "
            "Video links still work in HD/Data Saver/Audio modes."
        )

    image_urls = []
    for img in images:
        if not isinstance(img, dict):
            continue
        image_url = img.get("imageURL") or {}
        url_list = image_url.get("urlList") if isinstance(image_url, dict) else None
        chosen = None
        if isinstance(url_list, list):
            for candidate in url_list:
                if isinstance(candidate, str) and candidate.startswith("http"):
                    chosen = candidate
                    # Prefer normal image formats over webp/heic variants when possible.
                    lower = candidate.lower()
                    if ".jpeg" in lower or ".jpg" in lower or ".png" in lower:
                        break
        if chosen:
            image_urls.append(chosen)

    # De-duplicate while preserving order.
    seen = set()
    deduped = []
    for u in image_urls:
        if u not in seen:
            seen.add(u)
            deduped.append(u)
    image_urls = deduped

    if not image_urls:
        raise RuntimeError("Couldn't find photo URLs in this TikTok post.")

    title = (post.get("desc") or post.get("title") or "").strip()
    if not title:
        title = f"TikTok photos {post.get('id', '')}".strip()

    audio_url = _find_tiktok_audio_url(post)
    return title, image_urls, final_url, audio_url


def _guess_image_extension(url, content_type):
    ctype = (content_type or "").lower().split(";", 1)[0].strip()
    if ctype in ("image/jpeg", "image/jpg"):
        return ".jpg"
    if ctype == "image/png":
        return ".png"
    if ctype == "image/webp":
        return ".webp"
    if ctype == "image/gif":
        return ".gif"

    path = (urlparse(url).path or "").lower()
    for ext in (".jpg", ".jpeg", ".png", ".webp", ".gif"):
        if path.endswith(ext):
            return ".jpg" if ext == ".jpeg" else ext
    # TikTok image URLs often have no extension; JPEG is the safest default.
    return ".jpg"


def _download_file(
    url, dest_path, download_id, report, check_stop, start_pct, end_pct, label,
    accept="image/avif,image/webp,image/apng,image/*,*/*;q=0.8"
):
    req = urllib.request.Request(
        url,
        headers={
            "User-Agent": (
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                "AppleWebKit/537.36 (KHTML, like Gecko) "
                "Chrome/124.0.0.0 Safari/537.36"
            ),
            "Referer": "https://www.tiktok.com/",
            "Accept": accept,
        },
    )
    part_path = dest_path + ".part"
    _partial_files.setdefault(download_id, set()).add(part_path)
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            total = int(resp.headers.get("Content-Length") or 0)
            content_type = resp.headers.get("Content-Type", "")
            downloaded = 0
            chunk_size = 64 * 1024
            with open(part_path, "wb") as out:
                while True:
                    check_stop()
                    chunk = resp.read(chunk_size)
                    if not chunk:
                        break
                    out.write(chunk)
                    downloaded += len(chunk)
                    if total > 0:
                        frac = min(1.0, downloaded / total)
                        pct = start_pct + (end_pct - start_pct) * frac
                        report(pct, label)
                    else:
                        report(start_pct, label)
        os.replace(part_path, dest_path)
        try:
            _partial_files.get(download_id, set()).discard(part_path)
        except Exception:
            pass
        return content_type
    except Exception:
        # Keep .part on pause/stop; cancel cleanup removes tracked partials.
        raise


def _guess_audio_extension(url, content_type):
    ctype = (content_type or "").lower().split(";", 1)[0].strip()
    if ctype in ("audio/mpeg", "audio/mp3"):
        return ".mp3"
    if ctype in ("audio/mp4", "audio/x-m4a", "audio/aac"):
        return ".m4a"
    if ctype in ("audio/ogg", "audio/webm"):
        return ".ogg"

    path = (urlparse(url).path or "").lower()
    for ext in (".m4a", ".mp3", ".aac", ".ogg", ".wav"):
        if path.endswith(ext):
            return ext
    return ".m4a"


def _run_ffmpeg(args):
    """Run the bundled Android FFmpeg with a split argument list."""
    from com.mrrwhoo1.multidl import FfmpegBridge

    return str(FfmpegBridge.executeArguments(args))


def _ffmpeg_error(result):
    """Pull the real error out of an FFmpeg log instead of its build banner."""
    lines = [line.strip() for line in result.splitlines() if line.strip()]
    markers = (
        "error", "invalid", "unrecognized", "no such", "failed",
        "cannot", "could not", "not found", "unknown", "unable",
    )
    banner = ("configuration:", "ffmpeg version", "libav", "built with gcc", "copyright (c)")
    errors = [
        line for line in lines
        if not any(b in line.lower() for b in banner)
        and any(marker in line.lower() for marker in markers)
    ]
    if errors:
        return " | ".join(errors[-4:])[:700]
    # No obvious error text: show the last few real lines, skipping the banner.
    useful = [line for line in lines if not any(b in line.lower() for b in banner)]
    return " | ".join((useful or lines)[-6:])[:700]


def _mux_photo_with_audio(image_path, audio_path, output_path, base_name):
    """Turn one still image plus its TikTok music into a widely playable MP4."""
    final_path = _unique_path(output_path, base_name, ".mp4")
    # A 1 fps "stillimage" encode has a single keyframe at frame 0, so gallery
    # apps that seek to the middle of the video show a black frame. A low frame
    # rate with -g 1 makes every frame a keyframe, so the still is visible
    # wherever playback starts. Keeping the frame rate low also makes the mux
    # much faster on a phone (30 fps of a static image is a lot of needless
    # encoding and can look like it is stuck at 90%).
    # Only standard FFmpeg options are used: the bundled FFmpegKit build has no
    # libx264, so encoder-private flags like -preset make the whole command fail.
    inputs = [
        "-y",
        "-loop", "1",
        "-framerate", "2",
        "-i", image_path,
        "-i", audio_path,
    ]
    common = [
        # Even dimensions are needed by most H.264 encoders with yuv420p;
        # TikTok images are often odd-sized. Limited range is what phone
        # hardware decoders expect.
        "-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2,format=yuv420p",
        "-pix_fmt", "yuv420p",
        "-color_range", "tv",
        "-g", "2",
        "-c:a", "aac",
        "-b:a", "192k",
        "-shortest",
    ]

    # Try the H.264 encoders this FFmpegKit build might expose, then mpeg4 as a
    # last resort. h264_mediacodec is skipped because it can hang mid-encode on
    # Android. Encoder-specific private options are deliberately avoided.
    last_error = ""
    for video_encoder in ("libx264", "libopenh264", "mpeg4"):
        args = list(inputs) + ["-c:v", video_encoder] + common + [final_path]
        result = _run_ffmpeg(args)
        if result.startswith("SUCCESS"):
            return final_path
        last_error = result

    raise RuntimeError("Could not save the photo with audio: " + _ffmpeg_error(last_error))


def _download_tiktok_photos(url, output_path, download_id, report, check_stop, include_audio=False):
    report(0, "Reading TikTok photo post…")
    title, image_urls, _final, audio_url = _extract_tiktok_photo_post(url)
    total = len(image_urls)
    if total == 0:
        raise RuntimeError("No photos found in this TikTok post.")

    # Audio is only offered for single-photo posts. Carousels stay photo-only.
    use_audio = bool(include_audio and total == 1 and audio_url)
    photo_end = 65 if use_audio else 100
    safe_title = safe_filename(title, "tiktok_photos")
    saved_paths = []
    temp_paths = []
    video_path = ""

    try:
        for idx, image_url in enumerate(image_urls, start=1):
            check_stop()
            start_pct = ((idx - 1) / total) * photo_end
            end_pct = (idx / total) * photo_end
            report(start_pct, f"Downloading photo {idx}/{total}…")

            tmp_name = f"{download_id}_photo_{idx}.img"
            tmp_path = os.path.join(output_path, tmp_name)
            content_type = _download_file(
                image_url,
                tmp_path,
                download_id,
                report,
                check_stop,
                start_pct,
                end_pct,
                f"Downloading photo {idx}/{total}…",
            )
            ext = _guess_image_extension(image_url, content_type)
            base = safe_title if total == 1 else f"{safe_title} ({idx})"
            final_path = _unique_path(output_path, base, ext)
            if os.path.abspath(tmp_path) != os.path.abspath(final_path):
                os.replace(tmp_path, final_path)
            saved_paths.append(final_path)
            report(end_pct, f"Downloaded photo {idx}/{total}")

        if use_audio:
            check_stop()
            report(65, "Downloading background audio…")
            audio_tmp = os.path.join(output_path, f"{download_id}_audio.tmp")
            temp_paths.append(audio_tmp)
            audio_type = _download_file(
                audio_url,
                audio_tmp,
                download_id,
                report,
                check_stop,
                65,
                90,
                "Downloading background audio…",
                accept="audio/*,*/*;q=0.8",
            )
            audio_final = os.path.join(
                output_path,
                f"{download_id}_audio{_guess_audio_extension(audio_url, audio_type)}",
            )
            os.replace(audio_tmp, audio_final)
            temp_paths.append(audio_final)

            check_stop()
            report(90, "Saving photo with audio…")
            video_path = _mux_photo_with_audio(
                saved_paths[0], audio_final, output_path, f"{safe_title} (with audio)"
            )

            # The person asked for the video version, not the separate still image.
            for path in saved_paths:
                try:
                    if os.path.isfile(path):
                        os.remove(path)
                except Exception:
                    pass

            report(100, "Complete")
            return {
                "success": True,
                "title": title,
                "file_path": video_path,
                "file_paths": [video_path],
                "media_type": "video",
                "count": 1,
            }

        report(100, "Complete")
        return {
            "success": True,
            "title": title,
            "file_path": saved_paths[0] if saved_paths else "",
            "file_paths": saved_paths,
            "media_type": "image",
            "count": len(saved_paths),
        }
    except Exception:
        # Remove any completed files from a failed/cancelled download.
        for p in saved_paths + temp_paths:
            try:
                if os.path.isfile(p):
                    os.remove(p)
            except Exception:
                pass
        if video_path and os.path.isfile(video_path):
            try:
                os.remove(video_path)
            except Exception:
                pass
        # Also remove in-flight temp file for this download if present.
        for p in glob.glob(os.path.join(output_path, f"{download_id}_photo_*.img")):
            try:
                if os.path.isfile(p):
                    os.remove(p)
            except Exception:
                pass
        raise


def probe_tiktok_photo(url):
    """Read only the photo count and music availability, without downloading media."""
    try:
        resolved = clean_url(_resolve_tiktok_short_url(clean_url(url)))
        if not _is_tiktok_url(resolved):
            return {"success": False, "error": "Not a TikTok link."}

        title, image_urls, _final, audio_url = _extract_tiktok_photo_post(resolved)
        return {
            "success": True,
            "title": title,
            "count": len(image_urls),
            "has_audio": bool(audio_url),
        }
    except Exception as e:
        return {"success": False, "error": str(e)}


class _CollectLogger:
    """Collects yt-dlp warnings so failures can explain themselves. the method names are identified by ytdlp, changing them results in errors."""

    def __init__(self):
        self.warnings = []

    def debug(self, msg):
        pass

    def info(self, msg):
        pass

    def warning(self, msg):
        self.warnings.append(str(msg))

    def error(self, msg):
        pass


def download(
    f,
    url,
    progress_hook=None,
    output_path=None,
    download_id="",
    cookie_file="",
    js_runtime_path="",
    cookie_header="",
    content_disposition="",
):
    logger = _CollectLogger()
    ydl_ref = {}

    # A fresh start or a resume: forget any old stop request.
    # setdefault (not "= set()") so a resume keeps the .part files it already knows about.
    _stop_requests.pop(download_id, None)
    _partial_files.setdefault(download_id, set())

    try:
        if not output_path:
            output_path = DOWNLOAD_DIR

        os.makedirs(output_path, exist_ok=True)
        url = clean_url(url)

        # Short links hide the post type; resolve them first so a /photo/ post is detected.
        if _is_tiktok_url(url):
            url = clean_url(_resolve_tiktok_short_url(url))

        def report(percent, status):
            if progress_hook is None:
                return
            try:
                pct = int(max(0, min(100, round(percent))))
                msg = str(status)
                # Support both a plain Python callable and a Kotlin/Java listener
                # object with onProgress(percent, status).
                if callable(progress_hook):
                    progress_hook(pct, msg)
                elif hasattr(progress_hook, "onProgress"):
                    progress_hook.onProgress(pct, msg)
            except Exception:
                # A UI callback failure must not cancel the download.
                pass

        def check_stop():
            if _stop_requests.get(download_id):
                raise DownloadStopped()

        # Direct file links (ZIP, RAR, EXE, ISO, MP4, ...): MultiDL's own
        # stdlib engine, with Range resume, Content-Disposition filenames and
        # WebView session cookies. Also handles download links picked up by
        # the in-app Web screen.
        from direct_downloader import download_direct, is_direct_file_url

        if is_direct_file_url(url):
            def register_partial(path):
                _partial_files.setdefault(download_id, set()).add(path)

            try:
                return download_direct(
                    url,
                    output_path,
                    download_id,
                    report,
                    check_stop,
                    register_partial,
                    content_disposition=content_disposition,
                    cookie_header=cookie_header,
                )
            except Exception as direct_error:
                stop_reason = _stop_requests.pop(download_id, None)
                if stop_reason:
                    if stop_reason == "cancel":
                        _delete_partial_files(download_id)
                    else:
                        _delete_partial_files(download_id, keep_partials=True)
                    return {
                        "success": False,
                        "stopped": stop_reason,
                        "title": "",
                        "file_path": "",
                    }
                return {
                    "success": False,
                    "title": (str(direct_error).strip() or direct_error.__class__.__name__)[:1000],
                    "file_path": "",
                }

        # TikTok photo/slideshow downloads (no yt-dlp, no FFmpeg).
        # This is the fallback engine path for media yt-dlp doesn't support.
        if f in ("Photos", "PhotosWithAudio"):
            if not _is_tiktok_url(url):
                raise RuntimeError(
                    "Photo downloads currently support TikTok photo posts only. "
                    "For other sites, use HD/Data Saver/Audio for video/audio links."
                )
            return _download_tiktok_photos(
                url,
                output_path,
                download_id,
                report,
                check_stop,
                include_audio=(f == "PhotosWithAudio"),
            )

        # Auto-handle TikTok /photo/ links even when a video/audio mode is selected.
        if _is_tiktok_photo_url(url):
            return _download_tiktok_photos(url, output_path, download_id, report, check_stop)

        common_options = {
            "noplaylist": True,
            "quiet": True,
            "no_warnings": True,
            "overwrites": True,
            "logger": logger,  # This is where the above class is used to provide warnings.
            # Social sites drop connections now and then; retry instead of failing.
            "retries": 5,
            "fragment_retries": 5,
            "extractor_retries": 3,
            "socket_timeout": 30,
        }

        # Cookies saved by the in-app YouTube sign-in screen. These let yt-dlp
        # get past "Sign in to confirm you're not a bot" on signed-in sessions.
        if cookie_file and os.path.isfile(cookie_file):
            common_options["cookiefile"] = cookie_file

        # yt-dlp's EJS solver needs a real JavaScript runtime for YouTube's
        # n/sig challenges. Point it at the bundled QuickJS binary.
        if js_runtime_path and os.path.isfile(js_runtime_path):
            common_options["js_runtimes"] = {
                "quickjs": {"path": js_runtime_path}
            }

        def run_ffmpeg(args):
            from com.mrrwhoo1.multidl import FfmpegBridge

            result = str(FfmpegBridge.executeArguments(args))
            return result

        def download_stream(
            format_selector, suffix, start_percent, end_percent, label, sort=None
        ):
            # Also check between the video and audio streams, not only inside the hook.
            check_stop()

            options = common_options.copy()
            options["format"] = format_selector
            if sort:
                options["format_sort"] = sort
            options["outtmpl"] = os.path.join(output_path, f"%(id)s_{suffix}.%(ext)s")

            def on_yt_dlp_progress(data):
                # Remember the .part file so Cancel can delete it later.
                if data.get("tmpfilename"):
                    _partial_files[download_id].add(data["tmpfilename"])

                # Pause / Cancel: stop yt-dlp right here.
                check_stop()

                status = data.get("status")

                if status == "downloading":
                    downloaded = data.get("downloaded_bytes") or 0
                    total = (
                        data.get("total_bytes") or data.get("total_bytes_estimate") or 0
                    )

                    if total > 0:
                        fraction = min(1.0, downloaded / total)
                        percent = (
                            start_percent + (end_percent - start_percent) * fraction
                        )
                        report(percent, label)
                    else:
                        report(start_percent, f"{label}…")

                elif status == "finished":
                    report(end_percent, f"{label} complete")

            options["progress_hooks"] = [on_yt_dlp_progress]

            with yt_dlp.YoutubeDL(options) as ydl:
                ydl_ref["ydl"] = ydl
                info = ydl.extract_info(url, download=True)

                downloads = info.get("requested_downloads") or []
                fmt = downloads[0] if downloads else {}

                paths = [
                    item.get("filepath") or item.get("filename") for item in downloads
                ]
                paths = [path for path in paths if path and os.path.isfile(path)]

                if paths:
                    return paths[0], info, fmt

                expected = ydl.prepare_filename(info)
                if os.path.isfile(expected):
                    return expected, info, fmt

                pattern = os.path.join(output_path, f"{info['id']}_{suffix}.*")
                matches = [
                    path
                    for path in glob.glob(pattern)
                    if os.path.isfile(path) and not path.endswith((".part", ".ytdl"))
                ]

                if matches:
                    return max(matches, key=os.path.getmtime), info, fmt

                raise FileNotFoundError(f"Downloaded {suffix} stream was not found.")

        # Audio mode: preserve the working MP3 conversion.
        if f == "Audio":
            report(0, "Starting audio download")
            audio_path, info, _ = download_stream(
                "bestaudio/best", "audio", 0, 88, "Downloading audio"
            )

            report(90, "Converting to MP3…")
            mp3_path = os.path.splitext(audio_path)[0] + ".mp3"
            result = run_ffmpeg([
                "-y",
                "-i", audio_path,
                "-vn",
                "-codec:a", "libmp3lame",
                "-b:a", "192k",
                mp3_path,
            ])

            if (
                not result.startswith("SUCCESS")
                or not os.path.isfile(mp3_path)
                or os.path.getsize(mp3_path) == 0
            ):
                raise RuntimeError(f"MP3 conversion failed: {result[-700:]}")

            if os.path.abspath(audio_path) != os.path.abspath(mp3_path):
                os.remove(audio_path)

            # Rename the finished MP3 to a unique "<title>.mp3" (never overwrite).
            final_path = _unique_path(
                output_path,
                safe_filename(info.get("title"), info.get("id", "audio")),
                ".mp3",
            )
            if os.path.abspath(mp3_path) != os.path.abspath(final_path):
                os.replace(mp3_path, final_path)

            report(100, "Complete")
            return {
                "success": True,
                "title": info.get("title", "Unknown audio"),
                "file_path": final_path,
            }

        # Download separate video and audio streams.
        label = " (Data Saver)" if f == "Data Saver" else ""

        if f == "Data Saver":
            # "/worst" fallback: some sites (often Facebook) only offer one
            # combined video+audio file, which the video-only selectors miss
            video_format = "worstvideo/worst"
            # NOT "worstaudio": yt-dlp always ranks language first, so the
            # LAST item is the least-preferred language (a dubbed track).
            # bestaudio + "+abr" = original language, lowest bitrate.
            # The previous code especially for youtube would end up giving me the low res video in a different language. apparently this should solve it, thanks claude :)
            audio_format = "bestaudio/best"
            audio_sort = ["+abr"]
        else:
            video_format = "bestvideo/best"
            audio_format = "bestaudio/best"
            audio_sort = None

        report(0, "Starting video download")
        video_path, info, video_fmt = download_stream(
            video_format, "video", 0, 44, "Downloading video"
        )

        title_name = safe_filename(info.get("title"), info.get("id", "video"))

        """
        TO BE HONEST I MYSELF CAN BARELY UNDERSTAND MOST OF THE CODE BELOW, AUDIO HAS NEVER BEEN MY STRONG SUIT. TRIED TO EXPLAIN AS BEST AS I COULD.
        """

        # If the "video" file already contains sound, there is nothing to merge.
        # Only skip when yt-dlp reports REAL codecs for both streams; if the
        # codecs are unknown we merge as before so we never save a silent video.
        vcodec = video_fmt.get("vcodec")
        acodec = video_fmt.get("acodec")
        already_has_audio = vcodec not in (None, "none") and acodec not in (
            None,
            "none",
        )

        if already_has_audio:
            report(95, "Finishing…")
            extension = os.path.splitext(video_path)[1] or ".mp4"
            final_path = _unique_path(output_path, title_name + label, extension)
            if os.path.abspath(video_path) != os.path.abspath(final_path):
                os.replace(video_path, final_path)

            report(100, "Complete")
            return {
                "success": True,
                "title": info.get("title", "Unknown video"),
                "file_path": final_path,
            }

        audio_path, _, _ = download_stream(
            audio_format, "audio", 45, 88, "Downloading audio", sort=audio_sort
        )

        report(90, "Merging video and audio…")
        # MKV can contain a wider range of video/audio codecs without
        # requiring a potentially slow video re-encode. BUT this will probably affect most older android phones.
        # until then i will keep it.
        suffix = "data_saver" if f == "Data Saver" else "hd"
        merged_path = os.path.join(
            output_path, f"{info.get('id', 'video')}_{suffix}.mkv"
        )

        result = run_ffmpeg([
            "-y",
            "-i", video_path,
            "-i", audio_path,
            "-map", "0:v:0",
            "-map", "1:a:0",
            "-c", "copy",
            merged_path,
        ])

        if (
            not result.startswith("SUCCESS")
            or not os.path.isfile(merged_path)
            or os.path.getsize(merged_path) == 0
        ):
            raise RuntimeError(f"Video/audio merge failed: {result[-700:]}")

        # Delete the separate streams only after a successful merge, did this obviosuly to save storage.
        for path in (video_path, audio_path):
            if os.path.abspath(path) != os.path.abspath(merged_path):
                if os.path.isfile(path):
                    os.remove(path)

        # Rename to a unique "<title>.mkv" (Data Saver gets a label so it never
        # overwrites an HD copy of the same video).
        final_path = _unique_path(output_path, title_name + label, ".mkv")
        if os.path.abspath(merged_path) != os.path.abspath(final_path):
            os.replace(merged_path, final_path)

        report(100, "Complete")
        return {
            "success": True,
            "title": info.get("title", "Unknown video"),
            "file_path": final_path,
        }

    except Exception as e:
        # Was this a deliberate Pause / Cancel? Check the flag instead of the exception
        # type, because yt-dlp sometimes re-wraps errors raised inside hooks.
        stop_reason = _stop_requests.pop(download_id, None)
        if stop_reason:
            if stop_reason == "cancel":
                _delete_partial_files(download_id)
            else:
                # pause/network: keep resumable partials, clean up completed temp files.
                _delete_partial_files(download_id, keep_partials=True)
            return {
                "success": False,
                "stopped": stop_reason,
                "title": "",
                "file_path": "",
            }

        # Last-resort fallback: yt-dlp can't read TikTok /photo/ posts, but our
        # stdlib engine can. Cover resolved links and short links that redirect late.
        if (
            f != "Photos"
            and _is_tiktok_url(url)
            and ("Unsupported URL" in str(e) or "photo/" in str(e).lower())
        ):
            try:
                return _download_tiktok_photos(url, output_path, download_id, report, check_stop)
            except Exception as photo_error:
                e = photo_error

        # Put the real reason on screen: error text, any yt-dlp warnings
        # (e.g. "login required"), and diagnostics for the JS runtime/EJS setup.
        message = str(e).strip() or e.__class__.__name__
        notes = " | ".join(logger.warnings[-3:])
        if notes:
            message = f"{message} [{notes}]"
        diag = _js_runtime_diagnostics(js_runtime_path, ydl_ref.get("ydl"))
        cookies = _cookie_diagnostics(cookie_file)
        message = f"{diag} | {cookies} | {message[:600]}"

        return {
            "success": False,
            "title": f"{message[:1000]} (yt-dlp {ytdlp_version.__version__})",
            "file_path": "",
        }


# ---- Playlist support -------------------------------------------------------
# Kotlin calls list_playlist() with the link exactly as it was pasted. It must NOT go
# through clean_url(), which would throw away the list= part. Nothing is downloaded
# here: this only reads the playlist's contents. Kotlin then queues every entry as a
# normal single-video download, so the rest of this file works exactly as before.

MAX_PLAYLIST_ITEMS = 200


def _playlist_url(url):
    """Turns watch?v=abc&list=xyz into https://www.youtube.com/playlist?list=xyz."""
    parsed = urlparse(url)
    host = (parsed.hostname or "").lower()

    is_youtube = (
        host == "youtu.be" or host == "youtube.com" or host.endswith(".youtube.com")
    )
    if is_youtube:
        list_id = dict(parse_qsl(parsed.query)).get("list")
        if list_id:
            return "https://www.youtube.com/playlist?" + urlencode({"list": list_id})

    return url


def list_playlist(url):
    """
    Returns a JSON string (easy for Kotlin to read):
    {"success": true, "title": "...", "truncated": false,
     "entries": [{"title": "...", "url": "https://..."}, ...]}
    or {"success": false, "error": "..."} when something went wrong.
    """
    logger = _CollectLogger()

    try:
        options = {
            "quiet": True,
            "no_warnings": True,
            "skip_download": True,
            # "in_playlist" = only read the list of videos, do not open every video page.
            "extract_flat": "in_playlist",
            "noplaylist": False,
            "playlistend": MAX_PLAYLIST_ITEMS
            + 1,  # +1 so we can tell if there were more
            "retries": 3,
            "extractor_retries": 3,
            "socket_timeout": 30,
            "logger": logger,
        }

        with yt_dlp.YoutubeDL(options) as ydl:
            info = ydl.extract_info(_playlist_url(url.strip()), download=False)

        raw_entries = list(info.get("entries") or [])
        # Compute truncation from the raw entry count before filtering, so
        # private/deleted entries don't hide that the list was capped.
        truncated = len(raw_entries) > MAX_PLAYLIST_ITEMS
        raw_entries = raw_entries[:MAX_PLAYLIST_ITEMS]

        entries = []
        for entry in raw_entries:
            if not entry:
                continue

            title = (entry.get("title") or "").strip()

            # Videos that were removed or made private cannot be downloaded.
            if title in ("[Private video]", "[Deleted video]"):
                continue

            link = entry.get("url") or entry.get("webpage_url") or ""
            if not link.startswith("http") and entry.get("id"):
                link = f"https://www.youtube.com/watch?v={entry['id']}"
            if not link.startswith("http"):
                continue

            entries.append({"title": title, "url": link})

        return json.dumps(
            {
                "success": True,
                "title": info.get("title") or "",
                "truncated": truncated,
                "entries": entries,
            }
        )

    except Exception as e:
        message = str(e).strip() or e.__class__.__name__
        notes = " | ".join(logger.warnings[-3:])
        if notes:
            message = f"{message} [{notes}]"

        return json.dumps(
            {
                "success": False,
                "error": f"{message[:500]} (yt-dlp {ytdlp_version.__version__})",
            }
        )
