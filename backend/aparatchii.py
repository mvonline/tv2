"""Resolve catalog streams through the provider's public player endpoint."""
import hashlib
import json
import secrets
import time
from collections import OrderedDict
from urllib.parse import unquote, urlparse

import httpx

from channels_fetch import channels_json_path

ORIGIN = "https://www.aparatchii.com"
HOST = "gg.hls2.xyz"


async def resolve_master(client: httpx.AsyncClient, url: str) -> str:
    """Only request playback for an exact match from our channel directory."""
    try:
        catalog = json.loads(channels_json_path().read_bytes())
        page = next(c["page_url"] for c in catalog["channels"] if c.get("stream_url") == url)
        if not page.startswith(ORIGIN + "/"):
            raise ValueError("Unexpected provider")
    except (OSError, ValueError, KeyError, StopIteration, TypeError) as exc:
        raise httpx.RequestError("Unknown provider channel") from exc
    response = await client.post(
        ORIGIN + "/token.php",
        headers={"Origin": ORIGIN, "Referer": page},
        data={"video_url": url},
        follow_redirects=False,
    )
    response.raise_for_status()
    try:
        data = response.json()
    except ValueError:
        data = response.text.strip()
    signed = (data.get("url") or data.get("signed_url")) if isinstance(data, dict) else data
    if not isinstance(signed, str) or not signed.startswith("https://" + HOST + "/"):
        raise httpx.RequestError("Provider did not return a playback URL")
    if unquote(urlparse(signed).path) != unquote(urlparse(url).path):
        raise httpx.RequestError("Unexpected playback path")
    return signed


# Keep signed URLs out of browser history and proxy access logs. The local
# Docker API uses one worker. References expire after 15 minutes of inactivity.
_secret = secrets.token_bytes(32)
_links: OrderedDict[str, tuple[float, str]] = OrderedDict()


def remember(url: str) -> str:
    ref = hashlib.blake2s(url.encode(), key=_secret, digest_size=16).hexdigest()
    _links[ref] = (time.monotonic() + 900, url)
    _links.move_to_end(ref)
    if len(_links) > 8192:
        _links.popitem(last=False)
    return ref


def lookup(ref: str) -> str | None:
    item = _links.get(ref)
    if not item or item[0] <= time.monotonic():
        return None
    remember(item[1])
    return item[1]
