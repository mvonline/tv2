"""HLS gateway for provider playlists and media, with bounded segment caching."""

from __future__ import annotations

import asyncio
import gzip
import os
import re
import time
from collections import OrderedDict
from contextlib import asynccontextmanager
from urllib.parse import urlencode, urljoin, urlparse

import httpx
import aparatchii
from bein_streams import is_bein_url
from fastapi import APIRouter, FastAPI, Request, Response
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import StreamingResponse

# Segments are streamed in 64 KB chunks — large enough to reduce syscall overhead,
# small enough that the browser starts receiving data well before the full segment arrives.
SEGMENT_CHUNK = 64 * 1024

# Keep sockets to the CDN warm well past one segment interval (TARGETDURATION is
# 10 s upstream) so a steady viewer never pays for a new TLS handshake.
_LIMITS = httpx.Limits(
    max_connections=100,
    max_keepalive_connections=40,
    keepalive_expiry=120.0,
)
# Split timeouts: a dead host must fail fast on connect instead of occupying the
# request for the old flat 60 s.
_TIMEOUT = httpx.Timeout(connect=5.0, read=20.0, write=10.0, pool=5.0)

# Media playlists change once per target duration; anything below that is safe to
# reuse and collapses N concurrent viewers of one channel into one upstream fetch.
MANIFEST_TTL_S = 1.5
# Past that, keep serving the old body while refreshing behind the request, so a
# viewer never waits on an upstream round trip for a playlist. Well under the
# upstream TARGETDURATION of 10 s.
MANIFEST_STALE_S = 5.0
# Segments are immutable, so they only leave the cache by age or LRU pressure.
SEGMENT_TTL_S = 60.0
SEGMENT_MAX_BYTES = 8 * 1024 * 1024


def _nonnegative_env_int(name: str, default: int) -> int:
    try:
        return max(0, int(os.environ.get(name, str(default))))
    except ValueError:
        return default


# Render's smaller instances have little headroom beyond the Python process and
# socket buffers.  A 192 MiB cache can therefore OOM a 512 MiB instance once a
# few concurrent streams are also accumulating segments.  Keep the default
# deliberately modest and let larger instances opt in to a bigger cache.
SEGMENT_CACHE_MAX_BYTES = (
    _nonnegative_env_int("HLS_SEGMENT_CACHE_MB", 32) * 1024 * 1024
)
# Each cacheable in-flight segment can use up to SEGMENT_MAX_BYTES and briefly
# needs a second copy while its chunks are joined.  Bound those accumulators;
# streams that cannot reserve a slot are still proxied, just not cached.
MAX_ACTIVE_SEGMENT_BUFFERS = _nonnegative_env_int("HLS_MAX_SEGMENT_BUFFERS", 2)


def cache_key(url: str) -> str:
    # Provider signatures and session IDs are part of the resource identity.
    return url


UPSTREAM_HEADERS = {
    # Nimble/CDN expects the embedder site (same as a browser on aparatchii.com).
    "Referer": "https://www.aparatchii.com/",
    "Origin": "https://www.aparatchii.com",
    "Accept": "*/*",
    "Accept-Language": "en-GB,en-US;q=0.9,en;q=0.8",
    "User-Agent": (
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
        "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    ),
    "Sec-Fetch-Site": "cross-site",
    "Sec-Fetch-Mode": "cors",
    "Sec-Fetch-Dest": "empty",
    "DNT": "1",
}


TELEWEBION_HEADERS = {
    **UPSTREAM_HEADERS,
    "Referer": "https://www.telewebion.com/",
    "Origin": "https://www.telewebion.com",
}


_ALLOWED_SUFFIXES = (".hls2.xyz", ".presstv.ir", ".telewebion.ir")

# Upstream said the resource is simply not there — retrying cannot help, so the
# client is told once and left alone.
_PERMANENT_STATUSES = frozenset({400, 401, 403, 404, 410, 451})


def allowed_host(hostname: str) -> bool:
    h = hostname.lower()
    return any(h == s or h.endswith("." + s) if not s.startswith(".") else h.endswith(s) for s in _ALLOWED_SUFFIXES)


def allowed_url(url: str) -> bool:
    parsed = urlparse(url)
    return is_bein_url(url) or (parsed.scheme in ("http", "https") and allowed_host(parsed.netloc))


def upstream_headers(hostname: str) -> dict[str, str]:
    h = hostname.lower()
    if h == "telewebion.ir" or h.endswith(".telewebion.ir"):
        return dict(TELEWEBION_HEADERS)
    return dict(UPSTREAM_HEADERS)


# ── Shared upstream client ────────────────────────────────────────────────────

_client: httpx.AsyncClient | None = None
_client_lock = asyncio.Lock()


async def get_client() -> httpx.AsyncClient:
    """One pooled client per process. Created lazily so import stays cheap."""
    global _client
    if _client is not None and not _client.is_closed:
        return _client
    async with _client_lock:
        if _client is None or _client.is_closed:
            _client = httpx.AsyncClient(
                limits=_LIMITS,
                timeout=_TIMEOUT,
                follow_redirects=True,
                # Ignore HTTP(S)_PROXY from the environment — a corporate proxy
                # often returns 403 for gg.*.
                trust_env=False,
                http2=True,
            )
    return _client


async def aclose_client() -> None:
    global _client
    if _client is not None and not _client.is_closed:
        await _client.aclose()
    _client = None


# ── Caches ───────────────────────────────────────────────────────────────────

# url -> (expires_at, content type, body); ordered oldest-first for LRU eviction
_segment_cache: "OrderedDict[str, tuple[float, str, bytes]]" = OrderedDict()
_segment_cache_bytes = 0

_active_segment_buffers = 0
# key -> completion of the one upstream download currently filling this segment.
# Followers wait briefly for that shared result instead of stampeding the CDN.
_segment_inflight: dict[str, asyncio.Future[bool]] = {}
_active_upstream_segments = 0
_segment_cache_hits = 0
_segment_cache_misses = 0
_segment_coalesced_requests = 0
_segment_upstream_requests = 0

# Only the *upstream* body is cached: rewriting is a few regexes over ~250 bytes,
# so it is cheaper to redo per request than to key the cache by proxy origin too.
# key -> (fresh_until, stale_until, body, resolved url)
_manifest_cache: dict[str, tuple[float, float, str, str]] = {}
# key -> in-flight fetch shared by every concurrent requester of that playlist
_manifest_inflight: dict[str, asyncio.Task[tuple[str, str]]] = {}


def _manifest_cached(key: str) -> tuple[str, str, bool] | None:
    """Returns (body, resolved url, is_fresh) or None. A stale body is worth
    serving while a refresh runs behind it — the alternative is a viewer waiting
    on an upstream round trip for a 250-byte playlist."""
    hit = _manifest_cache.get(key)
    if hit is None:
        return None
    fresh_until, stale_until, body, resolved = hit
    now = time.monotonic()
    if now <= fresh_until:
        return body, resolved, True
    if now <= stale_until:
        return body, resolved, False
    _manifest_cache.pop(key, None)
    return None


def _manifest_store(url: str, body: str, resolved: str) -> None:
    now = time.monotonic()
    _manifest_cache[cache_key(url)] = (
        now + MANIFEST_TTL_S,
        now + MANIFEST_STALE_S,
        body,
        resolved,
    )
    if len(_manifest_cache) > 512:
        for k, (_f, stale_until, _b, _r) in list(_manifest_cache.items()):
            if stale_until < now:
                _manifest_cache.pop(k, None)


def _invalidate_manifests_for(segment_url: str) -> None:
    """
    A segment 404 usually means the session id baked into the playlist we served
    has aged out. Drop the playlists for that directory so the next request
    re-fetches and mints a fresh one instead of serving the same dead URLs.
    """
    prefix = cache_key(segment_url).rsplit("/", 1)[0]
    for key in [k for k in _manifest_cache if k.startswith(prefix)]:
        _manifest_cache.pop(key, None)


async def _fetch_upstream_manifest(url: str) -> tuple[str, str]:
    client = await get_client()
    target = urlparse(url)
    upstream = url
    if target.netloc == aparatchii.HOST and target.path.endswith("/playlist.m3u8") and not target.query:
        upstream = await aparatchii.resolve_master(client, url)
    if is_bein_url(upstream):
        r = await client.get(upstream, follow_redirects=False)
    else:
        r = await client.get(upstream, headers=upstream_headers(target.netloc))
    r.raise_for_status()
    body = r.text
    resolved = str(r.url) or url
    _manifest_store(url, body, resolved)
    return body, resolved


def _segment_cached(url: str) -> tuple[str, bytes] | None:
    url = cache_key(url)
    hit = _segment_cache.get(url)
    if hit is None:
        return None
    expires, ctype, body = hit
    if expires < time.monotonic():
        _segment_drop(url)
        return None
    _segment_cache.move_to_end(url)
    return ctype, body


def _segment_drop(url: str) -> None:
    global _segment_cache_bytes
    hit = _segment_cache.pop(cache_key(url), None)
    if hit is not None:
        _segment_cache_bytes -= len(hit[2])


def _segment_store(url: str, ctype: str, body: bytes) -> bool:
    global _segment_cache_bytes
    if len(body) > SEGMENT_MAX_BYTES or len(body) > SEGMENT_CACHE_MAX_BYTES:
        return False
    _segment_drop(url)
    key = cache_key(url)
    _segment_cache[key] = (time.monotonic() + SEGMENT_TTL_S, ctype, body)
    _segment_cache_bytes += len(body)
    while _segment_cache_bytes > SEGMENT_CACHE_MAX_BYTES and _segment_cache:
        oldest = next(iter(_segment_cache))
        _segment_drop(oldest)
    return key in _segment_cache


def _reserve_segment_buffer() -> bool:
    """Reserve bounded memory for one segment accumulator without waiting."""
    global _active_segment_buffers
    if (
        SEGMENT_CACHE_MAX_BYTES <= 0
        or _active_segment_buffers >= MAX_ACTIVE_SEGMENT_BUFFERS
    ):
        return False
    _active_segment_buffers += 1
    return True


def _release_segment_buffer() -> None:
    global _active_segment_buffers
    _active_segment_buffers = max(0, _active_segment_buffers - 1)


def _finish_segment_inflight(
    key: str,
    future: asyncio.Future[bool] | None,
    cached: bool,
) -> None:
    if future is None:
        return
    if not future.done():
        future.set_result(cached)
    if _segment_inflight.get(key) is future:
        _segment_inflight.pop(key, None)


def runtime_stats() -> dict[str, int]:
    """Small, JSON-safe snapshot for the authenticated runtime endpoint."""
    return {
        "segment_cache_bytes": _segment_cache_bytes,
        "segment_cache_limit_bytes": SEGMENT_CACHE_MAX_BYTES,
        "segment_cache_entries": len(_segment_cache),
        "active_segment_buffers": _active_segment_buffers,
        "segment_buffer_limit": MAX_ACTIVE_SEGMENT_BUFFERS,
        "active_upstream_segments": _active_upstream_segments,
        "inflight_segment_keys": len(_segment_inflight),
        "segment_cache_hits": _segment_cache_hits,
        "segment_cache_misses": _segment_cache_misses,
        "segment_coalesced_requests": _segment_coalesced_requests,
        "segment_upstream_requests": _segment_upstream_requests,
        "manifest_cache_entries": len(_manifest_cache),
    }


# ── Playlist rewriting ───────────────────────────────────────────────────────

def proxy_base_url(request: Request) -> str:
    """Public URL of this proxy endpoint (for m3u8 rewrite). Must match the browser origin."""
    u = request.url
    path = u.path
    if not path.endswith("/proxy/hls"):
        path = "/proxy/hls"
    # Behind nginx/docker: Host may be wrong if only $host was forwarded (port stripped).
    forwarded_host = (request.headers.get("x-forwarded-host") or "").strip()
    host_header = (request.headers.get("host") or "").strip()
    netloc = forwarded_host or host_header or u.netloc
    scheme = (request.headers.get("x-forwarded-proto") or "").strip() or u.scheme
    return f"{scheme}://{netloc}{path}"


def proxy_link(base: str, url: str) -> str:
    if urlparse(url).netloc == aparatchii.HOST:
        return f"{base}?ref={aparatchii.remember(url)}"
    return f"{base}?{urlencode({'url': url})}"


def rewrite_line(line: str, playlist_base: str, proxy_self: str) -> str:
    trimmed = line.strip()
    if not trimmed:
        return line

    m = re.search(r'URI="([^"]+)"', trimmed)
    if m:
        inner = m.group(1)
        try:
            abs_u = urljoin(playlist_base, inner)
            if allowed_url(abs_u):
                prox = proxy_link(proxy_self, abs_u)
                return trimmed.replace(m.group(0), f'URI="{prox}"')
        except Exception:
            pass

    if trimmed.startswith("#"):
        return line

    try:
        abs_u = urljoin(playlist_base, trimmed)
        if allowed_url(abs_u):
            return proxy_link(proxy_self, abs_u)
    except Exception:
        pass

    return line


def rewrite_playlist(body: str, playlist_url: str, proxy_self: str) -> str:
    lines = []
    for line in body.splitlines():
        lines.append(rewrite_line(line, playlist_url, proxy_self))
    return "\n".join(lines)


_refresh_tasks: set[asyncio.Task] = set()


def _spawn(coro) -> None:
    """Run a background task, holding a reference so it is not GC'd mid-flight."""
    task = asyncio.create_task(coro)
    _refresh_tasks.add(task)
    task.add_done_callback(_refresh_tasks.discard)


# ── Routes ───────────────────────────────────────────────────────────────────

router = APIRouter(tags=["hls-proxy"])

_MANIFEST_HEADERS = {
    "Access-Control-Allow-Origin": "*",
    "Cache-Control": "no-cache",
}

# Playlists are text and compress ~2:1 (measured: a 317 B media playlist gzips to
# 156 B). Segments are NOT compressed and must not be: they are already-encoded
# H.264/AAC in MPEG-TS, where gzip measured a 1.9% saving (3,068,912 -> 3,011,868 B)
# for ~50 ms of CPU per segment, and compressing them would also mean buffering
# each one whole instead of streaming it through.
#
# Below this size gzip's own header costs more than it saves — a 162 B master
# playlist grew to 168 B in measurement.
GZIP_MIN_BYTES = 256


def _maybe_gzip(body: str, accept_encoding: str) -> tuple[bytes, dict[str, str]]:
    """Returns (payload, extra headers). Falls back to plain bytes."""
    raw = body.encode("utf-8")
    if len(raw) < GZIP_MIN_BYTES or "gzip" not in accept_encoding.lower():
        return raw, {}
    packed = gzip.compress(raw, 1)
    if len(packed) >= len(raw):
        return raw, {}
    return packed, {"Content-Encoding": "gzip"}


def _manifest_body_response(body: str, resolved: str, proxy_self: str, accept_encoding: str) -> Response:
    payload, extra = _maybe_gzip(
        rewrite_playlist(body, resolved, proxy_self), accept_encoding
    )
    return Response(
        content=payload,
        media_type="application/vnd.apple.mpegurl",
        headers={**_MANIFEST_HEADERS, **extra, "Vary": "Accept-Encoding"},
    )
_SEGMENT_HEADERS = {
    "Access-Control-Allow-Origin": "*",
    "Cache-Control": "public, max-age=30",
}


async def _manifest_response(url: str, proxy_self: str, accept_encoding: str) -> Response:
    key = cache_key(url)
    hit = _manifest_cached(key)

    if hit is not None:
        body, resolved, fresh = hit
        if not fresh:
            # Serve now, refresh behind the response.
            if key not in _manifest_inflight:
                _spawn(_refresh_manifest(url))
        return _manifest_body_response(body, resolved, proxy_self, accept_encoding)

    # Single-flight: concurrent viewers of one channel share one upstream fetch.
    task = _manifest_inflight.get(key)
    if task is None:
        task = asyncio.create_task(_fetch_upstream_manifest(url))
        _manifest_inflight[key] = task
        task.add_done_callback(lambda _t, k=key: _manifest_inflight.pop(k, None))
    try:
        body, resolved = await asyncio.shield(task)
    except httpx.HTTPStatusError as exc:
        return _upstream_error(exc.response.status_code)
    except httpx.HTTPError:
        return Response("Upstream unreachable", status_code=504, media_type="text/plain")

    return _manifest_body_response(body, resolved, proxy_self, accept_encoding)


async def _refresh_manifest(url: str) -> None:
    key = cache_key(url)
    if key in _manifest_inflight:
        return
    task = asyncio.create_task(_fetch_upstream_manifest(url))
    _manifest_inflight[key] = task
    task.add_done_callback(lambda _t, k=key: _manifest_inflight.pop(k, None))
    try:
        body, resolved = await task
    except Exception:
        return


@router.get("/proxy/hls")
async def proxy_hls(request: Request, url: str | None = None, ref: str | None = None):
    if ref:
        url = aparatchii.lookup(ref)
        if not url:
            return Response("Playback reference expired", status_code=410)
    if not url:
        return Response("Missing playback URL", status_code=400)
    global _active_upstream_segments
    global _segment_cache_hits, _segment_cache_misses
    global _segment_coalesced_requests, _segment_upstream_requests

    try:
        target = urlparse(url)
    except Exception:
        return Response("Invalid url", status_code=400)

    if not allowed_url(url):
        return Response("Host not allowed", status_code=403)

    lower = url.lower()
    looks_like_manifest = ".m3u8" in lower or ".m3u" in lower

    # Segment cache hit: no upstream round trip at all.
    if not looks_like_manifest:
        cached = _segment_cached(url)
        if cached is not None:
            _segment_cache_hits += 1
            ctype, body = cached
            return Response(content=body, media_type=ctype, headers=_SEGMENT_HEADERS)
        _segment_cache_misses += 1

    proxy_self = proxy_base_url(request)

    if looks_like_manifest:
        return await _manifest_response(
            url, proxy_self, request.headers.get("accept-encoding", "")
        )

    # If another request is already downloading this exact
    # immutable segment, wait for its cache fill instead of opening another CDN
    # connection. A timeout/failure falls back to an independent streamed fetch.
    key = cache_key(url)
    inflight = _segment_inflight.get(key)
    if inflight is not None:
        _segment_coalesced_requests += 1
        try:
            await asyncio.wait_for(asyncio.shield(inflight), timeout=25.0)
        except TimeoutError:
            pass
        cached = _segment_cached(url)
        if cached is not None:
            _segment_cache_hits += 1
            ctype, body = cached
            return Response(content=body, media_type=ctype, headers=_SEGMENT_HEADERS)

    # Reserve accumulation memory before opening the upstream response. When no
    # slot is available, the segment still streams normally but is not retained.
    reserved = key not in _segment_inflight and _reserve_segment_buffer()
    segment_future: asyncio.Future[bool] | None = None
    if reserved:
        segment_future = asyncio.get_running_loop().create_future()
        _segment_inflight[key] = segment_future

    # Segments (.ts, AAC, etc.): stream in fixed-size chunks so the browser starts
    # receiving data before the full segment has been fetched from upstream, while
    # accumulating a bounded copy so following viewers use the shared cache.
    client = await get_client()
    bein = is_bein_url(url)
    req = client.build_request("GET", url, headers={} if bein else upstream_headers(target.netloc))
    _active_upstream_segments += 1
    _segment_upstream_requests += 1
    try:
        if bein:
            r = await client.send(req, stream=True, follow_redirects=False)
        else:
            r = await client.send(req, stream=True)
    except httpx.HTTPError:
        _active_upstream_segments -= 1
        if reserved:
            _release_segment_buffer()
        _finish_segment_inflight(key, segment_future, False)
        return Response("Upstream unreachable", status_code=504, media_type="text/plain")

    if r.status_code != 200:
        status = r.status_code
        await r.aclose()
        _active_upstream_segments -= 1
        if reserved:
            _release_segment_buffer()
        _finish_segment_inflight(key, segment_future, False)
        if status in _PERMANENT_STATUSES:
            _invalidate_manifests_for(url)
        return _upstream_error(status)

    ctype = r.headers.get("content-type") or "application/octet-stream"
    content_length = r.headers.get("content-length")

    async def _stream():
        global _active_upstream_segments
        chunks: list[bytes] = []
        total = 0
        cacheable = reserved
        stored = False
        if content_length:
            try:
                cacheable = cacheable and int(content_length) <= SEGMENT_MAX_BYTES
            except ValueError:
                pass
        try:
            async for chunk in r.aiter_bytes(SEGMENT_CHUNK):
                if cacheable:
                    total += len(chunk)
                    if total > SEGMENT_MAX_BYTES:
                        cacheable = False
                        chunks.clear()
                    else:
                        chunks.append(chunk)
                yield chunk
        except (httpx.HTTPError, asyncio.CancelledError):
            cacheable = False  # Partial body must never be cached.
            raise
        else:
            if cacheable and chunks:
                stored = _segment_store(url, ctype, b"".join(chunks))
        finally:
            _active_upstream_segments -= 1
            _finish_segment_inflight(key, segment_future, stored)
            if reserved:
                _release_segment_buffer()
            await r.aclose()

    return StreamingResponse(_stream(), media_type=ctype, headers=_SEGMENT_HEADERS)


def _upstream_error(status: int) -> Response:
    """
    Relay the upstream status with a short plain-text body. Upstream 404 pages are
    HTML, which only produces confusing parse errors in the player.
    """
    if status in _PERMANENT_STATUSES:
        detail = "Channel unavailable upstream"
    else:
        detail = "Upstream error"
    return Response(f"{detail} ({status})", status_code=status, media_type="text/plain")


@asynccontextmanager
async def _lifespan(_app: FastAPI):
    yield
    await aclose_client()


# Legacy entrypoint: `uvicorn hls_proxy:app` — HLS proxy only (use `main:app` for categories + admin).
app = FastAPI(title="HLS embedder proxy", lifespan=_lifespan)
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["GET", "OPTIONS"],
    allow_headers=["*"],
)
app.include_router(router)
