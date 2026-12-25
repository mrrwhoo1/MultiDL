"""Stdlib-only direct-file downloader for ZIP, RAR, EXE, ISO, MP4 and other files.

This is MultiDL's own download engine for plain HTTP(S) file links. It does not
use yt-dlp or any third-party Python package: just urllib from the standard
library. Supports Content-Disposition filenames, HTTP Range resume, retries,
and MultiDL's pause/cancel stop requests via callbacks supplied by
android_download_handler.
"""

import os
import re
import time
import urllib.error
import urllib.parse
import urllib.request

USER_AGENT = (
    "Mozilla/5.0 (Linux; Android 13; Mobile) "
    "AppleWebKit/537.36 (KHTML, like Gecko) "
    "Chrome/124.0.0.0 Mobile Safari/537.36"
)

# Keep this list in sync with DirectLinks.kt.
DIRECT_EXTENSIONS = frozenset(
    """
    zip rar 7z tar gz bz2 xz tgz tbz2 tbz z lzh arj cab iso img dmg vhd vmdk
    exe msi apk xapk aab deb rpm run
    mp4 mkv webm mov avi flv m4v mpg mpeg ts wmv 3gp
    mp3 m4a aac flac ogg opus wav aiff mid midi
    jpg jpeg png webp gif bmp svg heic avif tiff
    pdf epub mobi azw3 doc docx xls xlsx ppt pptx odt ods csv txt rtf
    torrent nzb sfv md5 sha1 sha256
    """.split()
)

_UNSAFE_NAME = re.compile(r'[\\/:*?"<>|\x00-\x1f]')
_FILENAME_STAR = re.compile(
    r"filename\*\s*=\s*(?:UTF-8''|utf-8'')?([^;]+)", re.IGNORECASE
)
_FILENAME = re.compile(r'filename\s*=\s*"([^"]+)"|filename\s*=\s*([^;]+)', re.IGNORECASE)


def _extension_of(name):
    return os.path.splitext((name or "").lower())[1].lstrip(".")


def is_direct_file_url(url):
    """Return True when the URL points straight at a downloadable file."""
    try:
        parsed = urllib.parse.urlparse(url)
    except Exception:
        return False
    if _extension_of(urllib.parse.unquote(parsed.path)) in DIRECT_EXTENSIONS:
        return True
    # Some hosts put the real name in a query parameter, e.g. ?filename=file.rar
    for values in urllib.parse.parse_qs(parsed.query).values():
        for value in values:
            if _extension_of(value) in DIRECT_EXTENSIONS:
                return True
    return False


def parse_content_disposition(header):
    """Extract filename= / filename*= from a Content-Disposition header."""
    if not header:
        return ""
    star = _FILENAME_STAR.search(header)
    if star:
        return urllib.parse.unquote(star.group(1).strip().strip('"'))
    plain = _FILENAME.search(header)
    if plain:
        return (plain.group(1) or plain.group(2) or "").strip()
    return ""


def safe_name(raw, fallback="download"):
    """Sanitize a server-supplied or URL-derived file name."""
    name = (raw or "").strip().strip('"').strip()
    name = _UNSAFE_NAME.sub("_", name)
    name = re.sub(r"\s+", " ", name).strip(" .")
    name = name[:120].rstrip(" .")
    return name or fallback


def filename_from_url(url):
    try:
        path = urllib.parse.urlparse(url).path
    except Exception:
        return ""
    return os.path.basename(urllib.parse.unquote(path))


def _unique_path(output_dir, name):
    base, ext = os.path.splitext(name)
    candidate = os.path.join(output_dir, name)
    counter = 1
    while os.path.exists(candidate) or os.path.exists(candidate + ".part"):
        candidate = os.path.join(output_dir, f"{base} ({counter}){ext}")
        counter += 1
    return candidate


def _sleep_or_stop(seconds, check_stop):
    steps = max(1, int(seconds / 0.1))
    for _ in range(steps):
        check_stop()
        time.sleep(0.1)


def download_direct(
    url,
    output_dir,
    download_id,
    report,
    check_stop,
    register_partial,
    content_disposition="",
    cookie_header="",
    max_retries=4,
):
    """Download one direct file to output_dir, returning the standard result dict."""
    os.makedirs(output_dir, exist_ok=True)

    parsed_url = urllib.parse.urlparse(url)
    base_headers = {
        "User-Agent": USER_AGENT,
        "Accept": "*/*",
        "Referer": f"{parsed_url.scheme}://{parsed_url.netloc}/",
    }
    if cookie_header:
        base_headers["Cookie"] = cookie_header

    name = safe_name(
        parse_content_disposition(content_disposition) or filename_from_url(url),
        "download",
    )
    dest = _unique_path(output_dir, name)
    part = dest + ".part"
    resume_from = os.path.getsize(part) if os.path.isfile(part) else 0

    for attempt in range(max_retries):
        check_stop()

        headers = dict(base_headers)
        if resume_from > 0:
            headers["Range"] = f"bytes={resume_from}-"
        req = urllib.request.Request(url, headers=headers)

        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                status = getattr(resp, "status", None) or resp.getcode()
                cd = resp.headers.get("Content-Disposition", "") or content_disposition
                resolved_name = safe_name(
                    parse_content_disposition(cd)
                    or filename_from_url(resp.geturl())
                    or name,
                    "download",
                )

                if resolved_name != name:
                    # Server gave a better name (or a redirect changed it):
                    # switch targets and start cleanly rather than mixing bytes.
                    name = resolved_name
                    dest = _unique_path(output_dir, name)
                    part = dest + ".part"
                    resume_from = os.path.getsize(part) if os.path.isfile(part) else 0

                supports_range = status == 206
                if resume_from > 0 and not supports_range:
                    # Server ignored Range: restart from byte 0.
                    resume_from = 0

                mode = "ab" if resume_from > 0 and supports_range else "wb"
                downloaded = resume_from if mode == "ab" else 0

                length_header = resp.headers.get("Content-Length")
                try:
                    response_length = int(length_header) if length_header else 0
                except ValueError:
                    response_length = 0
                total = downloaded + response_length

                register_partial(part)
                last_report = 0.0
                chunk_size = 64 * 1024
                with open(part, mode) as out:
                    while True:
                        check_stop()
                        chunk = resp.read(chunk_size)
                        if not chunk:
                            break
                        out.write(chunk)
                        downloaded += len(chunk)
                        now = time.monotonic()
                        if total > 0 and (now - last_report) >= 0.2:
                            report(min(99, int(downloaded * 100 / total)), f"Downloading {name}")
                            last_report = now
                        elif total <= 0 and (now - last_report) >= 0.5:
                            report(0, f"Downloading {name} · {downloaded // (1024 * 1024)} MB")
                            last_report = now

                if downloaded == 0:
                    raise RuntimeError("The server returned an empty file.")

                os.replace(part, dest)
                report(100, "Completed")
                return {
                    "success": True,
                    "title": name,
                    "file_path": dest,
                    "file_paths": [dest],
                }

        except urllib.error.HTTPError as e:
            if e.code == 416:
                # Range no longer valid (or file already complete): try from scratch.
                try:
                    os.remove(part)
                except OSError:
                    pass
                resume_from = 0
                continue
            if e.code in (401, 403):
                raise RuntimeError(
                    f"HTTP {e.code}: this link needs a browser session or has expired. "
                    "Try opening it in the Web tab first."
                )
            if e.code == 404:
                raise RuntimeError("HTTP 404: this file link is no longer available.")
            if attempt == max_retries - 1:
                raise RuntimeError(f"Download failed (HTTP {e.code}).")
        except (urllib.error.URLError, TimeoutError, OSError) as e:
            if attempt == max_retries - 1:
                raise RuntimeError(f"Connection problem: {e}")

        # Retry with a short backoff; Pause/Cancel still aborts immediately.
        _sleep_or_stop(min(4, 1 + attempt), check_stop)

    raise RuntimeError("Download failed after retries.")
