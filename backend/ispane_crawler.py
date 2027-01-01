#!/usr/bin/env python3
"""
Crawler for https://ispanechannel.it.com/persianmoviesbox-3/ and its subpages.

Extracts:
- Movies: title, url, poster, genres, description, movie_link, links (all mirrors/embeds)
- Series (TV Shows): title, url, poster, genres, description, and all seasons/episodes
  with each episode's title, number, url, poster, movie_link, and links.

Supports:
- Full site discovery via Yoast XML sitemaps (movie-sitemap*.xml, tv_show-sitemap*.xml)
- Targeted crawling of specific URLs (--url) or homepage discovery (--from-home)
- All 3 player formats used on the site:
    1. Elite Video Player (div.Elite_video_player[data-options])
    2. BZPlayer / Video.js (<video><source src=...>)
    3. Embedded iframes (<iframe src=...>)
- Concurrent fetching, retries, and resumable JSON output.
"""

from __future__ import annotations

import argparse
import html as html_lib
import json
import re
import sys
import threading
import time
import xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor, as_completed
from dataclasses import dataclass, field
from html.parser import HTMLParser
from pathlib import Path
from typing import Any
from urllib.parse import urljoin, urlparse

import requests

BASE_URL = "https://ispanechannel.it.com"
HOME_URL = f"{BASE_URL}/persianmoviesbox-3/"
SITEMAP_INDEX_URL = f"{BASE_URL}/sitemap_index.xml"
USER_AGENT = (
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
)
DEFAULT_OUTPUT = Path(__file__).resolve().parent / "data" / "ispane_catalog.json"

VOID_TAGS = frozenset(
    {
        "area", "base", "br", "col", "embed", "hr", "img", "input",
        "link", "meta", "param", "source", "track", "wbr",
    }
)


# ---------------------------------------------------------------------------
# Lightweight DOM tree built with stdlib html.parser (zero extra deps)
# ---------------------------------------------------------------------------

@dataclass
class Node:
    tag: str
    attrs: dict[str, str] = field(default_factory=dict)
    children: list[Node] = field(default_factory=list)
    text_parts: list[str] = field(default_factory=list)

    def classes(self) -> set[str]:
        return set(self.attrs.get("class", "").split())

    def has_class(self, cls: str) -> bool:
        return cls in self.classes()

    def text(self) -> str:
        parts: list[str] = []

        def _walk(n: Node) -> None:
            if n.tag in ("script", "style"):
                return
            parts.extend(n.text_parts)
            for c in n.children:
                _walk(c)

        _walk(self)
        return " ".join(" ".join(parts).split())

    def iter_all(self):
        yield self
        for c in self.children:
            yield from c.iter_all()

    def find_all(self, tag: str | None = None, cls: str | None = None, id_: str | None = None) -> list[Node]:
        out: list[Node] = []
        for n in self.iter_all():
            if tag and n.tag != tag:
                continue
            if cls and not n.has_class(cls):
                continue
            if id_ and n.attrs.get("id") != id_:
                continue
            out.append(n)
        return out

    def find_first(self, tag: str | None = None, cls: str | None = None, id_: str | None = None) -> Node | None:
        for n in self.iter_all():
            if tag and n.tag != tag:
                continue
            if cls and not n.has_class(cls):
                continue
            if id_ and n.attrs.get("id") != id_:
                continue
            return n
        return None


class _TreeBuilder(HTMLParser):
    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.root = Node("document")
        self.stack: list[Node] = [self.root]

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        tag = tag.lower()
        attr_map = {k.lower(): (v or "") for k, v in attrs}
        node = Node(tag=tag, attrs=attr_map)
        self.stack[-1].children.append(node)
        if tag not in VOID_TAGS:
            self.stack.append(node)

    def handle_startendtag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        tag = tag.lower()
        attr_map = {k.lower(): (v or "") for k, v in attrs}
        self.stack[-1].children.append(Node(tag=tag, attrs=attr_map))

    def handle_endtag(self, tag: str) -> None:
        tag = tag.lower()
        for i in range(len(self.stack) - 1, 0, -1):
            if self.stack[i].tag == tag:
                del self.stack[i:]
                break

    def handle_data(self, data: str) -> None:
        if data:
            self.stack[-1].text_parts.append(data)


def parse_html(html_text: str) -> Node:
    builder = _TreeBuilder()
    builder.feed(html_text)
    builder.close()
    return builder.root


# ---------------------------------------------------------------------------
# HTTP client with thread-local session and retries
# ---------------------------------------------------------------------------

_thread_local = threading.local()


def _get_session() -> requests.Session:
    sess = getattr(_thread_local, "session", None)
    if sess is None:
        sess = requests.Session()
        sess.headers.update({"User-Agent": USER_AGENT})
        _thread_local.session = sess
    return sess


def fetch_json(url: str, timeout: int = 20, retries: int = 3) -> tuple[Any, dict[str, str]]:
    last_err: Exception | None = None
    for attempt in range(1, retries + 1):
        try:
            resp = _get_session().get(url, timeout=timeout)
            resp.raise_for_status()
            return resp.json(), dict(resp.headers)
        except requests.RequestException as exc:
            last_err = exc
            if attempt < retries:
                time.sleep(0.8 * attempt)
    raise RuntimeError(f"Failed to fetch {url}: {last_err}")


def fetch_text(url: str, timeout: int = 20, retries: int = 3) -> str:
    last_err: Exception | None = None
    for attempt in range(1, retries + 1):
        try:
            resp = _get_session().get(url, timeout=timeout)
            resp.raise_for_status()
            if not resp.encoding or resp.encoding.lower() == "iso-8859-1":
                resp.encoding = "utf-8"
            return resp.text
        except requests.RequestException as exc:
            last_err = exc
            if attempt < retries:
                time.sleep(0.8 * attempt)
    raise RuntimeError(f"Failed to fetch {url}: {last_err}")


# ---------------------------------------------------------------------------
# Metadata & video link extraction
# ---------------------------------------------------------------------------

def _clean_title(raw: str) -> str:
    t = " ".join(raw.split())
    t = re.sub(r"\s*[-–|]\s*PersianMovieBox\s*$", "", t, flags=re.I)
    return t.strip()


def _extract_meta(root: Node, url: str) -> dict[str, Any]:
    og: dict[str, str] = {}
    for m in root.find_all("meta"):
        prop = m.attrs.get("property") or m.attrs.get("name") or ""
        content = m.attrs.get("content", "").strip()
        if prop in ("og:title", "og:image", "og:description", "description") and content:
            og[prop] = content

    title = ""
    h1 = root.find_first("h1")
    if h1 and h1.text():
        title = _clean_title(h1.text())
    if not title and og.get("og:title"):
        title = _clean_title(og["og:title"])
    if not title:
        title_node = root.find_first("title")
        if title_node:
            title = _clean_title(title_node.text())

    genres: list[str] = []
    seen_genres: set[str] = set()
    for a in root.find_all("a"):
        href = a.attrs.get("href", "")
        if "/movie-genre/" in href or "/tv-show-genre/" in href:
            if a.attrs.get("rel") == "tag":
                g = a.text()
                if g and g not in seen_genres:
                    seen_genres.add(g)
                    genres.append(g)

    slug = urlparse(url).path.strip("/").split("/")[-1]
    return {
        "title": title,
        "slug": slug,
        "url": url,
        "poster": og.get("og:image"),
        "genres": genres,
        "description": og.get("og:description") or og.get("description") or None,
    }


def _classify_url(u: str) -> str:
    low = u.lower()
    if ".m3u8" in low:
        return "hls"
    if ".mp4" in low:
        return "mp4"
    if ".mkv" in low:
        return "mkv"
    if "youtube.com" in low or "youtu.be" in low:
        return "youtube"
    if "vimeo.com" in low:
        return "vimeo"
    return "embed"


def extract_media_links(root: Node, raw_html: str) -> list[dict[str, str]]:
    """
    Extract all playable movie/episode links from the page's player container.
    Supports Elite Video Player, Video.js/BZPlayer, and iframe embeds.
    """
    player_node = (
        root.find_first("div", cls="movie__player")
        or root.find_first("div", cls="episode__player")
        or root.find_first("div", cls="video__player")
        or root
    )

    found: list[dict[str, str]] = []
    seen: set[str] = set()

    def _add(url: str, source: str, kind: str | None = None) -> None:
        url = url.strip()
        if not url or url in seen:
            return
        if url.startswith("//"):
            url = "https:" + url
        if not url.startswith(("http://", "https://")):
            return
        # Skip ad/tracker/theme assets
        low = url.lower()
        if any(
            skip in low
            for skip in (
                "googlesyndication",
                "doubleclick",
                "googletagmanager",
                "wp-content/plugins",
                "wp-content/themes",
                ".jpg",
                ".jpeg",
                ".png",
                ".webp",
                ".gif",
                ".svg",
            )
        ):
            return
        seen.add(url)
        found.append({"url": url, "type": kind or _classify_url(url), "source": source})

    # 1. Elite Video Player: <div class="Elite_video_player" data-options="{...}">
    for div in player_node.find_all("div", cls="Elite_video_player"):
        opts_raw = div.attrs.get("data-options", "")
        if not opts_raw:
            continue
        try:
            opts = json.loads(html_lib.unescape(opts_raw))
        except json.JSONDecodeError:
            continue
        for v in opts.get("videos", []):
            if not isinstance(v, dict):
                continue
            for key in ("mp4HD", "mp4SD", "mp4", "hls", "hlsUrl", "m3u8", "videoUrl", "url"):
                val = v.get(key)
                if isinstance(val, str) and val.strip():
                    _add(val, "elite_player")
            yt_id = v.get("youtubeID") or v.get("youtubeID1")
            if isinstance(yt_id, str) and yt_id.strip():
                if yt_id.startswith("http"):
                    _add(yt_id, "elite_player", "youtube")
                else:
                    _add(f"https://www.youtube.com/watch?v={yt_id.strip()}", "elite_player", "youtube")
            vm_id = v.get("vimeoID")
            if isinstance(vm_id, str) and vm_id.strip():
                if vm_id.startswith("http"):
                    _add(vm_id, "elite_player", "vimeo")
                else:
                    _add(f"https://vimeo.com/{vm_id.strip()}", "elite_player", "vimeo")

    # 2. Video.js / HTML5 <video><source src="...">
    for video in player_node.find_all("video"):
        v_src = video.attrs.get("src") or video.attrs.get("data-src")
        if v_src:
            _add(v_src, "video_tag")
        for src_node in video.find_all("source"):
            s_url = src_node.attrs.get("src") or src_node.attrs.get("data-src")
            if s_url:
                _add(s_url, "videojs")

    # 3. Iframes inside the player container
    for iframe in player_node.find_all("iframe"):
        i_url = (
            iframe.attrs.get("src")
            or iframe.attrs.get("data-lazy-src")
            or iframe.attrs.get("data-src")
        )
        if i_url:
            _add(i_url, "iframe")

    # 4. Fallback regex scan for direct .mp4 / .m3u8 URLs if player extraction found nothing
    if not found:
        for m in re.findall(r"https?://[^\s\"'<>\\]+\.(?:mp4|m3u8|mkv)(?:\?[^\s\"'<>\\]*)?", raw_html, re.I):
            _add(m, "regex_fallback")

    return found


# ---------------------------------------------------------------------------
# Page parsers
# ---------------------------------------------------------------------------

def parse_movie_page(url: str, html_text: str) -> dict[str, Any]:
    root = parse_html(html_text)
    meta = _extract_meta(root, url)
    links = extract_media_links(root, html_text)
    return {
        **meta,
        "type": "movie",
        "movie_link": links[0]["url"] if links else None,
        "links": links,
    }


def parse_episode_page(url: str, html_text: str) -> dict[str, Any]:
    root = parse_html(html_text)
    meta = _extract_meta(root, url)
    links = extract_media_links(root, html_text)
    return {
        "title": meta["title"],
        "slug": meta["slug"],
        "url": url,
        "poster": meta["poster"],
        "movie_link": links[0]["url"] if links else None,
        "links": links,
    }


def parse_tvshow_page(url: str, html_text: str) -> dict[str, Any]:
    root = parse_html(html_text)
    meta = _extract_meta(root, url)

    episodes: list[dict[str, Any]] = []
    seen_ep_urls: set[str] = set()

    seasons_wrap = root.find_first("div", cls="tv_show__season-tabs-wrap")
    if seasons_wrap:
        # Map tab pane id -> season name (e.g. "tab-6b3691fc8f2380" -> "Season 1")
        tab_names: dict[str, str] = {}
        for a in seasons_wrap.find_all("a", cls="nav-link"):
            href = a.attrs.get("href", "")
            if href.startswith("#"):
                tab_names[href[1:]] = a.text() or "Season 1"

        panes = seasons_wrap.find_all("div", cls="tab-pane")
        if not panes:
            panes = [seasons_wrap]

        for pane in panes:
            pane_id = pane.attrs.get("id", "")
            season_name = tab_names.get(pane_id, "Season 1")
            for ep_card in pane.find_all("div", cls="type-episode"):
                ep_url = None
                ep_title = ""
                ep_num = None
                ep_poster = None

                for a in ep_card.find_all("a", cls="episode__link"):
                    href = a.attrs.get("href", "").strip()
                    if href:
                        ep_url = urljoin(BASE_URL, href)
                    h3 = a.find_first("h3", cls="episode__title")
                    if h3 and h3.text():
                        ep_title = h3.text()
                    num_span = a.find_first("span", cls="episode__number")
                    if num_span and num_span.text():
                        ep_num = num_span.text()

                img = ep_card.find_first("img")
                if img:
                    ep_poster = img.attrs.get("data-lazy-src") or img.attrs.get("src")

                if ep_url and ep_url not in seen_ep_urls:
                    seen_ep_urls.add(ep_url)
                    episodes.append(
                        {
                            "season": season_name,
                            "episode_number": ep_num,
                            "title": ep_title or urlparse(ep_url).path.strip("/").split("/")[-1],
                            "url": ep_url,
                            "poster": ep_poster,
                            "movie_link": None,
                            "links": [],
                        }
                    )

    return {
        **meta,
        "type": "series",
        "episode_count": len(episodes),
        "episodes": episodes,
    }


# ---------------------------------------------------------------------------
# URL Discovery (Sitemaps + Homepage)
# ---------------------------------------------------------------------------

def _parse_sitemap_locs(xml_text: str) -> list[str]:
    root = ET.fromstring(xml_text)
    locs: list[str] = []
    for elem in root.iter():
        if elem.tag.endswith("loc") and elem.text:
            locs.append(elem.text.strip())
    return locs


def discover_from_sitemaps() -> tuple[list[str], list[str]]:
    """Return (movie_urls, tvshow_urls) from Yoast XML sitemaps."""
    index_xml = fetch_text(SITEMAP_INDEX_URL)
    sitemaps = _parse_sitemap_locs(index_xml)

    movie_urls: list[str] = []
    tvshow_urls: list[str] = []

    for sm_url in sitemaps:
        name = urlparse(sm_url).path.lower()
        if "movie-sitemap" in name:
            for loc in _parse_sitemap_locs(fetch_text(sm_url)):
                if "/movie/" in loc:
                    movie_urls.append(loc)
        elif "tv_show-sitemap" in name:
            for loc in _parse_sitemap_locs(fetch_text(sm_url)):
                if "/tv-show/" in loc:
                    tvshow_urls.append(loc)

    return list(dict.fromkeys(movie_urls)), list(dict.fromkeys(tvshow_urls))


def _discover_wp_endpoint(endpoint: str) -> list[str]:
    links: list[str] = []
    page = 1
    while True:
        url = f"{BASE_URL}/wp-json/wp/v2/{endpoint}?per_page=100&page={page}&_fields=link"
        try:
            items, headers = fetch_json(url)
        except RuntimeError as exc:
            # WordPress returns 400 when requesting past the last page
            if "400" in str(exc) and page > 1:
                break
            raise
        if not isinstance(items, list) or not items:
            break
        for item in items:
            if isinstance(item, dict) and isinstance(item.get("link"), str):
                links.append(item["link"].strip())
        total_pages = int(headers.get("X-WP-TotalPages") or headers.get("x-wp-totalpages") or "1")
        if page >= total_pages:
            break
        page += 1
    return list(dict.fromkeys(links))


def discover_from_wp_api() -> tuple[list[str], list[str]]:
    """Return (movie_urls, tvshow_urls) from the WordPress REST API.

    Catches published movies/series excluded from Yoast XML sitemaps (e.g. noindex).
    """
    return _discover_wp_endpoint("movie"), _discover_wp_endpoint("tv_show")


def discover_all() -> tuple[list[str], list[str]]:
    """Combine XML sitemaps and WordPress REST API discovery."""
    movie_urls: list[str] = []
    tvshow_urls: list[str] = []
    errors: list[str] = []

    try:
        sm_movies, sm_shows = discover_from_sitemaps()
        movie_urls.extend(sm_movies)
        tvshow_urls.extend(sm_shows)
    except Exception as exc:
        errors.append(f"sitemaps: {exc}")
        print(f"[discover] WARNING sitemap discovery failed: {exc}", file=sys.stderr)

    try:
        wp_movies, wp_shows = discover_from_wp_api()
        movie_urls.extend(wp_movies)
        tvshow_urls.extend(wp_shows)
    except Exception as exc:
        errors.append(f"wp_api: {exc}")
        print(f"[discover] WARNING WP REST API discovery failed: {exc}", file=sys.stderr)

    if not movie_urls and not tvshow_urls and errors:
        raise RuntimeError("Discovery failed: " + "; ".join(errors))

    return list(dict.fromkeys(movie_urls)), list(dict.fromkeys(tvshow_urls))


def discover_from_page(url: str) -> tuple[list[str], list[str]]:
    """Discover /movie/ and /tv-show/ links from a single HTML page (e.g. homepage)."""
    html_text = fetch_text(url)
    root = parse_html(html_text)
    movie_urls: list[str] = []
    tvshow_urls: list[str] = []
    for a in root.find_all("a"):
        href = a.attrs.get("href", "").strip()
        if not href:
            continue
        full = urljoin(BASE_URL, href).split("#")[0].split("?")[0]
        if not full.startswith(BASE_URL):
            continue
        path = urlparse(full).path
        if re.match(r"^/movie/[^/]+/?$", path):
            movie_urls.append(full)
        elif re.match(r"^/tv-show/[^/]+/?$", path):
            tvshow_urls.append(full)
    return list(dict.fromkeys(movie_urls)), list(dict.fromkeys(tvshow_urls))


# ---------------------------------------------------------------------------
# Crawl orchestration
# ---------------------------------------------------------------------------

def crawl_movie(url: str) -> dict[str, Any]:
    return parse_movie_page(url, fetch_text(url))


def crawl_series(url: str, episode_workers: int = 4) -> dict[str, Any]:
    show = parse_tvshow_page(url, fetch_text(url))
    episodes = show["episodes"]
    if not episodes:
        return show

    def _fetch_ep(ep: dict[str, Any]) -> None:
        try:
            ep_data = parse_episode_page(ep["url"], fetch_text(ep["url"]))
            if not ep.get("title") and ep_data.get("title"):
                ep["title"] = ep_data["title"]
            if not ep.get("poster") and ep_data.get("poster"):
                ep["poster"] = ep_data["poster"]
            ep["movie_link"] = ep_data["movie_link"]
            ep["links"] = ep_data["links"]
        except Exception as exc:
            ep["error"] = str(exc)

    with ThreadPoolExecutor(max_workers=min(episode_workers, len(episodes))) as ex:
        list(ex.map(_fetch_ep, episodes))

    return show


def _save_catalog(path: Path, movies: list[dict[str, Any]], series: list[dict[str, Any]]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    payload = {
        "source": HOME_URL,
        "scraped_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "stats": {
            "movies": len(movies),
            "series": len(series),
            "episodes": sum(len(s.get("episodes", [])) for s in series),
        },
        "movies": movies,
        "series": series,
    }
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
    tmp.replace(path)


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Crawl ispanechannel.it.com (PersianMovieBox) movies, series, episodes, and video links."
    )
    parser.add_argument(
        "--only",
        choices=("all", "movies", "series"),
        default="all",
        help="What to crawl (default: all)",
    )
    parser.add_argument(
        "--from-home",
        action="store_true",
        help="Discover links only from the homepage (/persianmoviesbox-3/) instead of full sitemaps",
    )
    parser.add_argument(
        "--url",
        help="Crawl a single specific URL (/movie/..., /tv-show/..., /episode/..., or a listing page)",
    )
    parser.add_argument("--limit-movies", type=int, default=0, help="Max movies to crawl (0 = no limit)")
    parser.add_argument("--limit-series", type=int, default=0, help="Max series to crawl (0 = no limit)")
    parser.add_argument("--workers", type=int, default=8, help="Concurrent worker threads (default: 8)")
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT, help=f"Output JSON path (default: {DEFAULT_OUTPUT})")
    parser.add_argument("--resume", action="store_true", help="Skip URLs already present in --output")
    args = parser.parse_args()

    # Single-URL mode
    if args.url:
        path = urlparse(args.url).path
        if "/movie/" in path:
            result = crawl_movie(args.url)
        elif "/tv-show/" in path:
            result = crawl_series(args.url, episode_workers=args.workers)
        elif "/episode/" in path:
            result = parse_episode_page(args.url, fetch_text(args.url))
        else:
            m_urls, s_urls = discover_from_page(args.url)
            print(f"Discovered {len(m_urls)} movies and {len(s_urls)} series on {args.url}", file=sys.stderr)
            result = {"movies": m_urls, "series": s_urls}
        print(json.dumps(result, ensure_ascii=False, indent=2))
        return 0

    existing_movies: dict[str, dict[str, Any]] = {}
    existing_series: dict[str, dict[str, Any]] = {}
    if args.resume and args.output.exists():
        prev = json.loads(args.output.read_text(encoding="utf-8"))
        for m in prev.get("movies", []):
            existing_movies[m["url"]] = m
        for s in prev.get("series", []):
            existing_series[s["url"]] = s
        print(
            f"[resume] Loaded {len(existing_movies)} movies and {len(existing_series)} series",
            file=sys.stderr,
        )

    if args.from_home:
        movie_urls, tvshow_urls = discover_from_page(HOME_URL)
    else:
        movie_urls, tvshow_urls = discover_all()

    if args.only == "series":
        movie_urls = []
    elif args.only == "movies":
        tvshow_urls = []

    if args.limit_movies > 0:
        movie_urls = movie_urls[: args.limit_movies]
    if args.limit_series > 0:
        tvshow_urls = tvshow_urls[: args.limit_series]

    print(
        f"[discover] {len(movie_urls)} movies, {len(tvshow_urls)} series to process",
        file=sys.stderr,
    )

    movies_out: list[dict[str, Any]] = list(existing_movies.values())
    series_out: list[dict[str, Any]] = list(existing_series.values())

    todo_movies = [u for u in movie_urls if u not in existing_movies]
    if todo_movies:
        with ThreadPoolExecutor(max_workers=args.workers) as ex:
            futs = {ex.submit(crawl_movie, u): u for u in todo_movies}
            for i, fut in enumerate(as_completed(futs), 1):
                u = futs[fut]
                try:
                    item = fut.result()
                    movies_out.append(item)
                    if i % 25 == 0 or i == len(todo_movies):
                        print(f"[movies] {i}/{len(todo_movies)} ({item['title']})", file=sys.stderr)
                        _save_catalog(args.output, movies_out, series_out)
                except Exception as exc:
                    print(f"[movies] ERROR {u}: {exc}", file=sys.stderr)

    todo_series = [u for u in tvshow_urls if u not in existing_series]
    if todo_series:
        with ThreadPoolExecutor(max_workers=max(2, args.workers // 2)) as ex:
            futs = {ex.submit(crawl_series, u, 4): u for u in todo_series}
            for i, fut in enumerate(as_completed(futs), 1):
                u = futs[fut]
                try:
                    item = fut.result()
                    series_out.append(item)
                    print(
                        f"[series] {i}/{len(todo_series)} {item['title']} ({item['episode_count']} episodes)",
                        file=sys.stderr,
                    )
                    if i % 10 == 0 or i == len(todo_series):
                        _save_catalog(args.output, movies_out, series_out)
                except Exception as exc:
                    print(f"[series] ERROR {u}: {exc}", file=sys.stderr)

    _save_catalog(args.output, movies_out, series_out)
    print(
        f"[done] Saved {len(movies_out)} movies and {len(series_out)} series "
        f"({sum(len(s.get('episodes', [])) for s in series_out)} episodes) -> {args.output}",
        file=sys.stderr,
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
