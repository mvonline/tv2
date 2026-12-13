"""Reject broken scraped playlists before replacing or publishing the catalog."""
import json
import re
import sys
from pathlib import Path
from urllib.parse import urlsplit


def validate_channels(payload: dict) -> None:
    channels = payload["channels"]
    if not channels or not any(c.get("stream_url") for c in channels):
        raise ValueError("No streams found. Keeping the previous catalog.")
    if payload["count"] != len(channels):
        raise ValueError("Channel count does not match the catalog")
    for channel in channels:
        url = channel.get("stream_url")
        if not url and not channel.get("stream_type"):
            continue  # Some directory entries have no published stream.
        parsed = urlsplit(url or "")
        if (not url or parsed.scheme not in ("http", "https") or not parsed.hostname
                or re.search(r"""[\s`"'<>]|\$\{""", url)
                or re.search(r"\.m3u8(?!$|[?#])", parsed.path, re.I)):
            raise ValueError(f"Invalid stream URL for {channel.get('page_url')}")


if __name__ == "__main__":
    validate_channels(json.loads(Path(sys.argv[1]).read_text(encoding="utf-8")))
