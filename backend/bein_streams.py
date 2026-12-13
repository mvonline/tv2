"""Only the verified public beIN playlists and their relative media paths."""
import re

MENA = "http://edge01.cdn.omxx.net/live/ar/qa/bein/bein_sport_hd/"
XTRA = "https://bein-xtra-bein.amagi.tv/"
MASTERS = {
    "beINSports.qa@MENA": MENA + "index.m3u8",
    "beINSPORTSXTRA.us@SD": XTRA + "playlist.m3u8",
}


def is_bein_url(url: str) -> bool:
    if url in MASTERS.values():
        return True
    if url.startswith(MENA):
        return bool(re.fullmatch(
            r"tracks-v[0-9]+a[0-9]+/(?:mono\.ts\.m3u8|[0-9]{4}/(?:[0-9]{2}/){4}[0-9]{2}-[0-9]+\.ts)",
            url[len(MENA):]))
    if url.startswith(XTRA):
        return bool(re.fullmatch(r"playlistR[0-9]+[pP](?:\.m3u8|_[0-9]+\.ts)", url[len(XTRA):]))
    return False
